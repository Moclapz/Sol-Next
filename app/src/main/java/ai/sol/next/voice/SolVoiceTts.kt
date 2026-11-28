/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JVM atomic state gate that coordinates concurrent `speak()` calls against async TTS engine
 * initialization so an utterance queued during `INITIALIZING` can NEVER be orphaned after `onInit()`.
 */
internal class TtsInitGate {
    enum class State { IDLE, INITIALIZING, READY, UNAVAILABLE }

    sealed interface SpeakDecision {
        data class StartWarmUp(val stalePendingDone: (() -> Unit)?) : SpeakDecision
        data class Queued(val stalePendingDone: (() -> Unit)?) : SpeakDecision
        data object SpeakSystem : SpeakDecision
        data object SpeakCloud : SpeakDecision
    }

    private val lock = Any()
    private var state = State.IDLE
    private var pending: Pair<String, () -> Unit>? = null

    val currentState: State get() = synchronized(lock) { state }

    /** Transitions IDLE -> INITIALIZING; returns true only for the caller that should construct TTS. */
    fun beginWarmUp(): Boolean = synchronized(lock) {
        if (state != State.IDLE) return false
        state = State.INITIALIZING
        true
    }

    /** Atomically checks state and enqueues [text]/[onDone] when not yet ready. */
    fun enqueueOrDispatch(text: String, onDone: () -> Unit): SpeakDecision = synchronized(lock) {
        when (state) {
            State.IDLE -> {
                val stale = pending?.second
                pending = text to onDone
                state = State.INITIALIZING
                SpeakDecision.StartWarmUp(stale)
            }
            State.INITIALIZING -> {
                val stale = pending?.second
                pending = text to onDone
                SpeakDecision.Queued(stale)
            }
            State.READY -> SpeakDecision.SpeakSystem
            State.UNAVAILABLE -> SpeakDecision.SpeakCloud
        }
    }

    /** Completes initialization atomically and returns any pending utterance to dispatch immediately. */
    fun completeInit(ready: Boolean): Pair<String, () -> Unit>? = synchronized(lock) {
        if (state != State.INITIALIZING) return null
        state = if (ready) State.READY else State.UNAVAILABLE
        pending.also { pending = null }
    }

    fun takePending(): Pair<String, () -> Unit>? = synchronized(lock) {
        pending.also { pending = null }
    }

    fun reset(): Pair<String, () -> Unit>? = synchronized(lock) {
        state = State.IDLE
        pending.also { pending = null }
    }
}

/**
 * Voice-engine-owned text-to-speech that ALWAYS reports completion, so continuous hands-free mode
 * re-opens the mic only after Sol finished talking (zero echo self-trigger).
 *
 * - Atomic [TtsInitGate] eliminates the init-vs-speak race (no deadlocked continuous duplex).
 * - Checks whether `zh-CN`, `zh`, or the device default locale actually has usable TTS voice data;
 *   if none is installed, marks the system engine unavailable and falls back cleanly to [cloudSynth].
 * - Serializes Cloud TTS [AudioTrack] playback on a single-threaded coroutine dispatcher + track lock
 *   (no raw thread races, no blocking `Thread.sleep`).
 * - Acquires transient ducking audio focus (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) while speaking.
 */
class SolVoiceTts(
    context: Context,
    private val cloudSynth: (String) -> ByteArray? = { null },
    private val localNeuralTts: SolLocalNeuralTts = SolLocalNeuralTts(context),
) {
    private val appContext = context.applicationContext
    private val audioManager: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val gate = TtsInitGate()
    private val focusLock = Any()
    private val cloudTrackLock = Any()

    private val cloudExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-voice-cloud-tts").apply { isDaemon = true }
    }
    private val cloudScope = CoroutineScope(SupervisorJob() + cloudExecutor.asCoroutineDispatcher())
    private val neuralWarmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var chineseLocaleAvailable = false
    @Volatile private var cloudJob: Job? = null
    @Volatile private var cloudTrack: AudioTrack? = null
    @Volatile private var streamChannel: Channel<String>? = null
    @Volatile private var isShutdown = false
    private val playbackGen = AtomicInteger(0)
    private var duckFocusRequest: AudioFocusRequest? = null
    private val callbacks = ConcurrentHashMap<String, () -> Unit>()
    private val watchdogRunnables = ConcurrentHashMap<String, Runnable>()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    val isSystemEngineAvailable: Boolean get() = gate.currentState == TtsInitGate.State.READY

    private fun activeVoiceSid(): Int = localNeuralTts.currentPreferredSid()

    /** Starts async engine bind & 24kHz Kokoro v1.1 HD neural TTS warm-up early (call when a voice session starts). */
    fun warmUp() {
        if (SolLocalNeuralTts.isAvailable(appContext)) {
            neuralWarmScope.launch { runCatching { localNeuralTts.warmUp() } }
        }
        if (gate.beginWarmUp()) beginEngineBind()
    }

    private fun beginEngineBind() {
        main.post {
            runCatching {
                tts = TextToSpeech(appContext) { status -> main.post { onInit(status) } }
            }.onFailure {
                Log.w(TAG, "TextToSpeech construction failed: ${it.message}")
                onInit(TextToSpeech.ERROR)
            }
        }
        // Some ROMs never call back when no engine is installed: give up after 5 s.
        main.postDelayed({
            if (gate.currentState == TtsInitGate.State.INITIALIZING) onInit(TextToSpeech.ERROR)
        }, INIT_TIMEOUT_MS)
    }

    private fun onInit(status: Int) {
        if (gate.currentState != TtsInitGate.State.INITIALIZING) return
        val engine = tts
        var usable = false
        var hasChinese = false
        if (status == TextToSpeech.SUCCESS && engine != null) {
            runCatching {
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                val zhCn = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                val zh = if (isLanguageUsable(zhCn)) zhCn else engine.setLanguage(Locale.CHINESE)
                val def = if (isLanguageUsable(zh)) zh else engine.setLanguage(Locale.getDefault())
                val support = evaluateLocaleSupport(zhCn, zh, def)
                usable = support.usable
                hasChinese = support.hasChinese
                if (usable) {
                    engine.setSpeechRate(1.08f)
                    engine.setOnUtteranceProgressListener(progressListener)
                }
            }.onFailure {
                Log.w(TAG, "TTS locale configuration failed: ${it.message}")
                usable = false
            }
        }
        if (!usable) {
            runCatching { engine?.shutdown() }
            tts = null
        }
        chineseLocaleAvailable = hasChinese
        if ((!usable || !hasChinese) && SolLocalNeuralTts.isAvailable(appContext)) {
            neuralWarmScope.launch { localNeuralTts.warmUp() }
        }
        val queued = gate.completeInit(ready = usable)
        queued?.let { (text, done) ->
            if (usable) dispatchSystemOrCloud(text, done) else speakWithCloud(text, done)
        }
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            _speaking.value = true
        }

        override fun onDone(utteranceId: String?) = finish(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finish(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
    }

    private fun finish(utteranceId: String?) {
        utteranceId?.let { id ->
            watchdogRunnables.remove(id)?.let { main.removeCallbacks(it) }
        }
        val cb = utteranceId?.let { callbacks.remove(it) }
        if (callbacks.isEmpty() && cloudJob?.isActive != true) {
            _speaking.value = false
            abandonDuckFocus()
        }
        cb?.let { main.post(it) }
    }

    private fun cancelSystemSpeechCallbacks() {
        runCatching { tts?.stop() }
        val ids = callbacks.keys.toList()
        ids.forEach { id ->
            watchdogRunnables.remove(id)?.let { main.removeCallbacks(it) }
            callbacks.remove(id)?.let { main.post(it) }
        }
    }

    /**
     * Speaks [rawText] on the loudspeaker or connected headset; [onDone] fires exactly once on the main thread.
     *
     * Voice priority (2026 SOTA):
     * 1. Explicit Cloud TTS (only if configured and succeeds)
     * 2. 24 kHz Studio HD Bilingual Kokoro v1.1 Neural TTS (`SolLocalNeuralTts`, superior to robotic Android TTS!)
     * 3. Android System `TextToSpeech` fallback (only when Kokoro is unavailable or fails)
     */
    fun speak(rawText: String, onDone: () -> Unit = {}) {
        val text = sanitize(rawText)
        val once = onceOnMain(onDone)
        if (isShutdown || text.isEmpty()) {
            once()
            return
        }
        SolLocalNeuralTts.stopActivePreview()
        if (SolLocalNeuralTts.isAvailable(appContext)) {
            speakWithCloud(text, once, fallbackToSystem = true)
            return
        }
        enqueueSystemFallback(text, once, allowCloud = true)
    }

    /**
     * Plays a crisp short audition phrase in the chosen 24 kHz Kokoro v1.1 HD voice ([sid]:
     * `3` 自然女声 / `5` 温柔女声 / `58` 沉稳男声 / `1` 英文 Sol).
     *
     * Immediately preempts any in-flight utterance or prior preview across [SolVoiceTts] and
     * [ai.sol.next.os.SolVoiceSpeaker] so rapid clicks never overlap, and always exercises local
     * Kokoro TTS (bypassing `cloudSynth`) so the user auditions the exact on-device timbre selected.
     */
    fun previewVoice(sid: Int, onDone: () -> Unit = {}) {
        val once = onceOnMain(onDone)
        if (isShutdown) {
            once()
            return
        }
        val targetSid = SolLocalNeuralTts.normalizeVoiceSid(sid)
        val sample = SolLocalNeuralTts.previewSampleText(targetSid)
        cancelSystemSpeechCallbacks()
        stopCloud()
        val gen = playbackGen.incrementAndGet()
        val slotStopper: () -> Unit = {
            if (playbackGen.get() == gen) stop()
        }
        SolLocalNeuralTts.claimPreviewSlot(slotStopper)
        _speaking.value = true
        cloudJob = cloudScope.launch {
            var handedOffToSystem = false
            try {
                val spokeNeural = if (SolLocalNeuralTts.isAvailable(appContext)) {
                    playLocalNeural(sample, gen, sid = targetSid)
                } else {
                    false
                }
                if (!spokeNeural && playbackGen.get() == gen && !isShutdown) {
                    handedOffToSystem = true
                    main.post {
                        if (playbackGen.get() == gen && !isShutdown) {
                            val finishPreview = {
                                SolLocalNeuralTts.releasePreviewSlot(slotStopper)
                                once()
                            }
                            if (tts != null) dispatchSystemOrCloud(sample, finishPreview)
                            else enqueueSystemFallback(sample, finishPreview, allowCloud = false)
                        } else {
                            SolLocalNeuralTts.releasePreviewSlot(slotStopper)
                            once()
                        }
                    }
                }
            } catch (_: CancellationException) {
            } finally {
                if (!handedOffToSystem) {
                    SolLocalNeuralTts.releasePreviewSlot(slotStopper)
                    if (callbacks.isEmpty() && playbackGen.get() == gen) {
                        _speaking.value = false
                        abandonDuckFocus()
                    }
                    once()
                }
            }
        }
    }

    private fun enqueueSystemFallback(text: String, once: () -> Unit, allowCloud: Boolean) {
        when (val decision = gate.enqueueOrDispatch(text, once)) {
            is TtsInitGate.SpeakDecision.StartWarmUp -> {
                decision.stalePendingDone?.invoke()
                beginEngineBind()
            }
            is TtsInitGate.SpeakDecision.Queued -> {
                decision.stalePendingDone?.invoke()
            }
            TtsInitGate.SpeakDecision.SpeakSystem -> dispatchSystemOrCloud(text, once)
            TtsInitGate.SpeakDecision.SpeakCloud -> if (allowCloud) speakWithCloud(text, once, fallbackToSystem = false) else once()
        }
    }

    private fun dispatchSystemOrCloud(text: String, onDone: () -> Unit) {
        // Dynamically align Android TTS voice with either Chinese or the active app/device language!
        val needsChinese = text.any { it in '\u4E00'..'\u9FFF' }
        val engine = tts
        if (engine != null) {
            if (needsChinese && chineseLocaleAvailable) {
                runCatching { engine.setLanguage(Locale.SIMPLIFIED_CHINESE) }
            } else if (!needsChinese) {
                val appLang = (appContext as? ai.sol.next.SolNextApp)?.settings?.appLanguage?.value
                val targetLoc = ai.sol.next.i18n.SolI18n.resolveForContext(appContext, appLang).toLocale()
                runCatching {
                    val rc = engine.setLanguage(targetLoc)
                    if (!isLanguageUsable(rc)) engine.setLanguage(Locale.ENGLISH)
                }
            }
        }
        if (needsChinese && !chineseLocaleAvailable) {
            speakWithCloud(text, onDone, fallbackToSystem = true)
        } else {
            speakWithSystemEngine(text, onDone)
        }
    }

    private fun speakWithSystemEngine(text: String, onDone: () -> Unit) {
        if (isShutdown) {
            onDone()
            return
        }
        val engine = tts ?: return speakWithCloud(text, onDone)
        stopCloud()
        // QUEUE_FLUSH immediately preempts any prior system utterance; drain stale callbacks first.
        cancelSystemSpeechCallbacks()
        acquireDuckFocus()
        val id = "sol_voice_${System.nanoTime()}"
        callbacks[id] = onDone
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f) }
        val rc = runCatching { engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id) }.getOrDefault(TextToSpeech.ERROR)
        if (rc != TextToSpeech.SUCCESS) {
            callbacks.remove(id)
            speakWithCloud(text, onDone)
            return
        }
        _speaking.value = true
        // Safety net: never leave the conversation hanging if the engine forgets to call back.
        val watchdog = Runnable { if (callbacks.containsKey(id)) finish(id) }
        watchdogRunnables[id] = watchdog
        main.postDelayed(watchdog, estimateMaxSpeechMs(text))
    }

    private fun speakWithCloud(text: String, onDone: () -> Unit, fallbackToSystem: Boolean = false) {
        if (isShutdown) {
            onDone()
            return
        }
        cancelSystemSpeechCallbacks()
        stopCloud()
        val gen = playbackGen.incrementAndGet()
        _speaking.value = true
        cloudJob = cloudScope.launch {
            var handedOffToSystem = false
            try {
                val pcm = runCatching { cloudSynth(text) }.getOrNull()
                if (!isActive || playbackGen.get() != gen) return@launch
                if (pcm != null && pcm.size >= 2) {
                    acquireDuckFocus()
                    playPcm24k(pcm, gen)
                } else if (SolLocalNeuralTts.isAvailable(appContext)) {
                    val spokeNeural = playLocalNeural(text, gen)
                    if (!spokeNeural && playbackGen.get() == gen && fallbackToSystem) {
                        handedOffToSystem = true
                        main.post {
                            if (playbackGen.get() == gen && !isShutdown) {
                                if (tts != null) speakWithSystemEngine(text, onDone)
                                else enqueueSystemFallback(text, onDone, allowCloud = false)
                            } else {
                                onDone()
                            }
                        }
                    }
                } else if (fallbackToSystem && tts != null) {
                    handedOffToSystem = true
                    main.post {
                        if (playbackGen.get() == gen && !isShutdown) {
                            speakWithSystemEngine(text, onDone)
                        } else {
                            onDone()
                        }
                    }
                }
            } catch (_: CancellationException) {
            } finally {
                if (!handedOffToSystem) {
                    if (callbacks.isEmpty() && playbackGen.get() == gen) {
                        _speaking.value = false
                        abandonDuckFocus()
                    }
                    onDone()
                }
            }
        }
    }

    private suspend fun playLocalNeural(
        text: String,
        gen: Int,
        sid: Int = SolLocalNeuralTts.USE_PREFERRED_SID,
    ): Boolean {
        var track: AudioTrack? = null
        var activeSampleRate = 0
        var activeMinBuf = 0
        var scratchShorts = ShortArray(0)
        var producedAny = false

        acquireDuckFocus()
        try {
            val effectiveSid = if (sid >= 0) sid else activeVoiceSid()
            producedAny = localNeuralTts.synthesizeStream(text, sid = effectiveSid) { samples, sampleRate ->
                if (playbackGen.get() != gen) return@synthesizeStream false
                if (samples.isEmpty()) return@synthesizeStream true

                val currentTrack = track ?: run {
                    val minBuf = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast((sampleRate * 2) / 10) // ~100ms ultra-low-latency start buffer
                    val created = createSpeechAudioTrack(sampleRate, minBuf) ?: return@synthesizeStream false
                    synchronized(cloudTrackLock) {
                        if (playbackGen.get() != gen) {
                            runCatching { created.release() }
                            return@synthesizeStream false
                        }
                        cloudTrack = created
                    }
                    activeSampleRate = sampleRate
                    activeMinBuf = minBuf
                    created.play()
                    track = created
                    created
                }

                if (scratchShorts.size < samples.size) scratchShorts = ShortArray(samples.size)
                SolLocalNeuralTts.floatPcmToPcm16(samples, scratchShorts)

                var off = 0
                while (off < samples.size && playbackGen.get() == gen) {
                    val count = minOf(NEURAL_WRITE_SHORTS, samples.size - off)
                    val written = runCatching { currentTrack.write(scratchShorts, off, count) }.getOrDefault(-1)
                    if (written <= 0) return@synthesizeStream false
                    off += written
                }
                playbackGen.get() == gen
            }

            if (track != null && playbackGen.get() == gen && currentCoroutineContext().isActive) {
                val tailMs = if (activeSampleRate > 0) (activeMinBuf * 1000L) / (activeSampleRate * 2) else 90L
                delay(tailMs.coerceIn(50L, 160L))
            }
        } finally {
            track?.let { t ->
                synchronized(cloudTrackLock) {
                    if (cloudTrack === t) cloudTrack = null
                    runCatching { t.stop() }
                    runCatching { t.release() }
                }
            }
        }
        return producedAny
    }

    private suspend fun playPcm24k(pcm: ByteArray, gen: Int) {
        val minBuf = AudioTrack.getMinBufferSize(24_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(9_600)
        val track = createSpeechAudioTrack(24_000, minBuf * 2) ?: return
        synchronized(cloudTrackLock) {
            if (playbackGen.get() != gen) {
                runCatching { track.release() }
                return
            }
            cloudTrack = track
        }
        try {
            track.play()
            var off = 0
            while (off < pcm.size && playbackGen.get() == gen && currentCoroutineContext().isActive) {
                val n = track.write(pcm, off, minOf(4_800, pcm.size - off))
                if (n <= 0) break
                off += n
            }
            // Cancellable drain wait so hardware finishes playing the tail without blocking a thread.
            if (playbackGen.get() == gen) {
                val tailMs = (minBuf * 1000L) / (24_000 * 2)
                delay(tailMs.coerceIn(80L, 600L))
            }
        } finally {
            synchronized(cloudTrackLock) {
                if (cloudTrack === track) cloudTrack = null
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    /** Creates a speech AudioTrack routed to loudspeaker whenever no wired/BT/USB headset is attached. */
    private fun createSpeechAudioTrack(sampleRate: Int, bufferBytes: Int): AudioTrack? {
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return null
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return null
        }
        runCatching {
            val hasHeadset = ai.sol.next.os.SolAudioDeviceDetector.isHeadsetOrCarBluetoothConnected(appContext)
            if (!hasHeadset) {
                val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList().orEmpty()
                outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { speaker ->
                    track.setPreferredDevice(speaker)
                }
            }
        }
        return track
    }

    /** Starts a zero-gap real-time clause-streaming TTS session so playback begins on Clause 1 while the LLM is still generating! */
    fun startStreamingSession(onAllDone: () -> Unit): StreamHandle {
        SolLocalNeuralTts.stopActivePreview()
        cancelSystemSpeechCallbacks()
        stopCloud()
        val gen = playbackGen.incrementAndGet()
        val ch = Channel<String>(capacity = Channel.UNLIMITED)
        if (isShutdown) {
            ch.close()
            onceOnMain(onAllDone)()
            return StreamHandle(ch, gen)
        }
        streamChannel = ch
        val onceDone = onceOnMain(onAllDone)
        _speaking.value = true
        cloudJob = cloudScope.launch {
            var track: AudioTrack? = null
            var activeSampleRate = 0
            var activeMinBuf = 0
            var scratchShorts = ShortArray(0)
            var spokeAny = false
            val audioQueue = Channel<Pair<FloatArray, Int>>(capacity = 4)
            // True 2-stage concurrent producer-consumer pipeline:
            // Clause N+1 & N+2 synthesize in parallel on Dispatchers.Default while AudioTrack plays Clause N -> 0ms gap!
            val producerJob = neuralWarmScope.launch {
                try {
                    for (rawClause in ch) {
                        if (!isActive || playbackGen.get() != gen) break
                        val clause = sanitize(rawClause)
                        if (clause.isEmpty()) continue
                        val clauseSid = activeVoiceSid()
                        val neuralOk = if (SolLocalNeuralTts.isAvailable(appContext)) {
                            localNeuralTts.synthesizeStream(clause, sid = clauseSid) { samples, sampleRate ->
                                if (!isActive || playbackGen.get() != gen) return@synthesizeStream false
                                if (samples.isEmpty()) return@synthesizeStream true
                                audioQueue.trySend(samples to sampleRate).isSuccess || run {
                                    while (isActive && playbackGen.get() == gen) {
                                        if (audioQueue.trySend(samples to sampleRate).isSuccess) return@run true
                                        try {
                                            Thread.sleep(8L)
                                        } catch (_: InterruptedException) {
                                            return@run false
                                        }
                                    }
                                    false
                                }
                            }
                        } else false
                        if (!neuralOk && isActive && playbackGen.get() == gen) {
                            val pcm = runCatching { cloudSynth(clause) }.getOrNull()
                            if (pcm != null && pcm.size >= 2 && playbackGen.get() == gen) {
                                val count = pcm.size / 2
                                val floats = FloatArray(count) { i ->
                                    val lo = pcm[i * 2].toInt() and 0xFF
                                    val hi = pcm[i * 2 + 1].toInt() shl 8
                                    ((hi or lo).toShort()) / 32768f
                                }
                                audioQueue.send(floats to 24_000)
                            }
                        }
                    }
                } catch (_: CancellationException) {
                } finally {
                    audioQueue.close()
                }
            }
            try {
                acquireDuckFocus()
                for ((samples, sampleRate) in audioQueue) {
                    if (!isActive || playbackGen.get() != gen) break
                    if (samples.isEmpty()) continue
                    val currentTrack = track ?: run {
                        val minBuf = AudioTrack.getMinBufferSize(
                            sampleRate,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                        ).coerceAtLeast((sampleRate * 2) / 10) // ~100ms ultra-low-latency start buffer
                        val created = createSpeechAudioTrack(sampleRate, minBuf) ?: return@run null
                        synchronized(cloudTrackLock) {
                            if (playbackGen.get() != gen) {
                                runCatching { created.release() }
                                return@run null
                            }
                            cloudTrack = created
                        }
                        activeSampleRate = sampleRate
                        activeMinBuf = minBuf
                        created.play()
                        track = created
                        created
                    } ?: break
                    if (scratchShorts.size < samples.size) scratchShorts = ShortArray(samples.size)
                    SolLocalNeuralTts.floatPcmToPcm16(samples, scratchShorts)
                    var off = 0
                    while (off < samples.size && playbackGen.get() == gen) {
                        val count = minOf(NEURAL_WRITE_SHORTS, samples.size - off)
                        val written = runCatching { currentTrack.write(scratchShorts, off, count) }.getOrDefault(-1)
                        if (written <= 0) break
                        off += written
                    }
                    spokeAny = true
                }
                if (spokeAny && track != null && playbackGen.get() == gen && currentCoroutineContext().isActive) {
                    val tailMs = if (activeSampleRate > 0) (activeMinBuf * 1000L) / (activeSampleRate * 2) else 90L
                    delay(tailMs.coerceIn(50L, 160L))
                }
            } catch (_: CancellationException) {
            } finally {
                producerJob.cancel()
                audioQueue.close()
                if (streamChannel === ch) streamChannel = null
                ch.close()
                track?.let { t ->
                    synchronized(cloudTrackLock) {
                        if (cloudTrack === t) cloudTrack = null
                        runCatching { t.stop() }
                        runCatching { t.release() }
                    }
                }
                if (callbacks.isEmpty() && playbackGen.get() == gen) {
                    _speaking.value = false
                    abandonDuckFocus()
                }
                onceDone()
            }
        }
        return StreamHandle(ch, gen)
    }

    inner class StreamHandle internal constructor(
        private val channel: Channel<String>,
        private val gen: Int,
    ) {
        fun enqueue(clause: String): Boolean {
            if (playbackGen.get() != gen) return false
            val clean = sanitize(clause)
            if (clean.isEmpty()) return false
            return channel.trySend(clean).isSuccess
        }

        fun finish() {
            channel.close()
        }
    }

    private fun stopCloud() {
        playbackGen.incrementAndGet()
        streamChannel?.close()
        streamChannel = null
        cloudJob?.cancel()
        cloudJob = null
        synchronized(cloudTrackLock) {
            cloudTrack?.let { track ->
                runCatching {
                    track.pause()
                    track.flush()
                    track.stop()
                }
            }
        }
    }

    private fun acquireDuckFocus() {
        synchronized(focusLock) {
            val mgr = audioManager ?: return
            if (duckFocusRequest != null) return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAcceptsDelayedFocusGain(false)
                .build()
            val rc = runCatching { mgr.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            if (rc == AudioManager.AUDIOFOCUS_REQUEST_GRANTED || rc == AudioManager.AUDIOFOCUS_REQUEST_DELAYED) {
                duckFocusRequest = req
            }
        }
    }

    private fun abandonDuckFocus() {
        synchronized(focusLock) {
            val req = duckFocusRequest ?: return
            duckFocusRequest = null
            runCatching { audioManager?.abandonAudioFocusRequest(req) }
        }
    }

    /** Instant barge-in: stops speech; pending `onDone` callbacks fire (callers guard with run tokens). */
    fun stop() {
        val queued = gate.takePending()
        queued?.second?.invoke()
        cancelSystemSpeechCallbacks()
        stopCloud()
        _speaking.value = false
        abandonDuckFocus()
    }

    fun shutdown() {
        isShutdown = true
        stop()
        gate.reset()?.second?.invoke()
        runCatching { tts?.shutdown() }
        tts = null
        chineseLocaleAvailable = false
        runCatching { localNeuralTts.shutdown() }
        runCatching { cloudScope.cancel() }
        runCatching { neuralWarmScope.cancel() }
        runCatching { cloudExecutor.shutdownNow() }
    }

    private fun onceOnMain(block: () -> Unit): () -> Unit {
        val fired = AtomicBoolean(false)
        return {
            if (fired.compareAndSet(false, true)) {
                if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
            }
        }
    }

    internal data class LocaleSupport(val usable: Boolean, val hasChinese: Boolean)

    companion object {
        private const val TAG = "SolVoiceTts"
        private const val INIT_TIMEOUT_MS = 5_000L
        private const val NEURAL_WRITE_SHORTS = 1_024

        internal fun isLanguageUsable(code: Int): Boolean =
            code != TextToSpeech.LANG_MISSING_DATA && code != TextToSpeech.LANG_NOT_SUPPORTED && code >= 0

        /** Evaluates whether TTS has usable voice data for Chinese or at least the system default locale. */
        internal fun evaluateLocaleSupport(zhCnResult: Int, zhResult: Int, defaultResult: Int): LocaleSupport {
            val hasZh = isLanguageUsable(zhCnResult) || isLanguageUsable(zhResult)
            val usable = hasZh || isLanguageUsable(defaultResult)
            return LocaleSupport(usable = usable, hasChinese = hasZh)
        }

        /** Upper bound for an utterance (~4 Chinese chars/s + 4 s slack) used as a watchdog. */
        internal fun estimateMaxSpeechMs(text: String): Long = 4_000L + text.length * 260L

        internal fun sanitize(raw: String): String = raw
            .replace(Regex("""```[\s\S]*?```"""), "，详细内容已显示在屏幕上。")
            .replace(Regex("""!?\[([^\]]*)]\([^)]*\)"""), "$1")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""[*#`_>\[\]()⚡⚔🧬👁🔊🔇✓✕⚠✦•·|~]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(400)
    }
}
