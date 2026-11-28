/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.os

import ai.sol.next.voice.SolLocalNeuralTts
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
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
 * Full-Duplex Voice Speaker (`TextToSpeech` with instant barge-in `stop()`).
 *
 * - [speakConcise] honours the global "auto speak" toggle (`voiceAutoSpeak`, default OFF so Sol never talks
 *   unexpectedly in public).
 * - [speak] with `force = true` is used for explicit per-turn voice requests (`submitIntent(speakReply = true)`):
 *   it atomically queues the utterance while TTS initializes (zero init-vs-speak race), plays through the
 *   loudspeaker (`USAGE_ASSISTANT` / `CONTENT_TYPE_SPEECH`) with transient ducking audio focus, and reports
 *   completion via `onDone` so a duplex mic can re-open only after playback ends.
 */
class SolVoiceSpeaker(
    context: Context,
    initialEnabled: Boolean = false,
    private val onEnabledChanged: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val audioManager: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ttsLock = Any()
    private val focusLock = Any()
    private val neuralTrackLock = Any()
    private val localNeuralTts by lazy { SolLocalNeuralTts(appContext) }
    private val neuralExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-speaker-neural-tts").apply { isDaemon = true }
    }
    private val neuralScope = CoroutineScope(SupervisorJob() + neuralExecutor.asCoroutineDispatcher())

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _enabled = MutableStateFlow(initialEnabled)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _previewingSid = MutableStateFlow<Int?>(null)
    val previewingSid: StateFlow<Int?> = _previewingSid.asStateFlow()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var neuralJob: Job? = null
    @Volatile
    private var neuralTrack: AudioTrack? = null
    @Volatile
    private var isShutdown = false
    private val neuralGen = AtomicInteger(0)
    private val previewTokenGen = AtomicInteger(0)
    private var initStarted = false
    private val bindGeneration = AtomicInteger(0)
    private var duckFocusRequest: AudioFocusRequest? = null

    private data class PendingUtterance(
        val text: String,
        val onDone: (() -> Unit)?,
        val preferEnglish: Boolean = false,
    )

    /** Utterance queued while TTS was still initialising (guarded by [ttsLock]). */
    private var pending: PendingUtterance? = null

    private val doneCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val watchdogRunnables = ConcurrentHashMap<String, Runnable>()

    init {
        if (SolLocalNeuralTts.isAvailable(appContext)) {
            _ready.value = true
        }
        if (initialEnabled) {
            ensureInitialized()
        }
    }

    private fun ensureInitialized() {
        if (SolLocalNeuralTts.isAvailable(appContext)) {
            _ready.value = true
            neuralScope.launch(Dispatchers.Default) { runCatching { localNeuralTts.warmUp() } }
            return
        }
        val genToStart = synchronized(ttsLock) {
            if (initStarted) -1
            else {
                initStarted = true
                bindGeneration.incrementAndGet()
            }
        }
        if (genToStart >= 0) startTtsBind(genToStart)
    }

    private fun startTtsBind(gen: Int) {
        mainHandler.post {
            if (bindGeneration.get() != gen) return@post
            val created = runCatching {
                TextToSpeech(appContext) { status -> mainHandler.post { onTtsInit(gen, status) } }
            }.getOrNull()
            if (created == null) {
                val stale = synchronized(ttsLock) {
                    if (bindGeneration.get() != gen) return@synchronized null
                    initStarted = false
                    tts = null
                    _ready.value = false
                    pending.also { pending = null }
                }
                stale?.onDone?.let { runCatching { it() } }
                return@post
            }
            val orphaned = synchronized(ttsLock) {
                if (bindGeneration.get() != gen) {
                    true
                } else {
                    tts = created
                    false
                }
            }
            if (orphaned) {
                runCatching { created.shutdown() }
                return@post
            }
            // Guard against OEM ROMs that never invoke OnInitListener when no TTS engine is installed.
            mainHandler.postDelayed({
                if (bindGeneration.get() == gen && !_ready.value) {
                    onTtsInit(gen, TextToSpeech.ERROR)
                }
            }, INIT_TIMEOUT_MS)
        }
    }

    private fun onTtsInit(gen: Int, status: Int) {
        if (bindGeneration.get() != gen) return
        val engine = synchronized(ttsLock) {
            if (bindGeneration.get() != gen || _ready.value) return
            tts
        }
        val usable = status == TextToSpeech.SUCCESS && engine != null && runCatching { configureEngine(engine) }.getOrDefault(false)
        val queued: PendingUtterance?
        synchronized(ttsLock) {
            if (bindGeneration.get() != gen) {
                runCatching { engine?.shutdown() }
                return
            }
            if (usable) {
                _ready.value = true
                queued = pending
                pending = null
            } else {
                initStarted = false
                runCatching { engine?.shutdown() }
                tts = null
                _ready.value = false
                queued = pending
                pending = null
            }
        }
        if (usable) {
            queued?.let { item -> speakNow(item.text, item.onDone, preferEnglish = item.preferEnglish) }
        } else {
            queued?.onDone?.let { cb -> runCatching { cb() } }
        }
    }

    private fun configureEngine(engine: TextToSpeech): Boolean {
        val zhCn = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        val zh = if (isLanguageUsable(zhCn)) zhCn else engine.setLanguage(Locale.CHINESE)
        val def = if (isLanguageUsable(zh)) zh else engine.setLanguage(Locale.getDefault())
        if (!isLanguageUsable(zhCn) && !isLanguageUsable(zh) && !isLanguageUsable(def)) {
            return false
        }
        engine.setSpeechRate(1.08f)
        engine.setPitch(1.0f)
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _speaking.value = true
            }

            override fun onDone(utteranceId: String?) = finish(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish(utteranceId)

            override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)

            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        })
        return true
    }

    private fun finish(utteranceId: String?) {
        utteranceId?.let { id ->
            watchdogRunnables.remove(id)?.let { mainHandler.removeCallbacks(it) }
        }
        val cb = utteranceId?.let { doneCallbacks.remove(it) }
        if (doneCallbacks.isEmpty()) {
            _speaking.value = false
            abandonDuckFocus()
            notifyStopGuard(speaking = false)
        }
        cb?.let { runCatching { it() } }
    }

    private fun notifyStopGuard(speaking: Boolean) {
        val solApp = appContext as? ai.sol.next.SolNextApp ?: return
        runCatching {
            if (speaking) {
                solApp.playbackStopGuard.onBroadcastStarted("voice_speaker", showStopNotification = false)
            } else {
                solApp.playbackStopGuard.onBroadcastStopped("voice_speaker", clearStopNotification = false)
            }
        }
    }

    private fun onceCallback(cb: (() -> Unit)?): (() -> Unit)? {
        if (cb == null) return null
        val fired = AtomicBoolean(false)
        return {
            if (fired.compareAndSet(false, true)) {
                runCatching { cb() }
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        _enabled.value = enabled
        onEnabledChanged(enabled)
        if (enabled) ensureInitialized() else stop()
    }

    fun toggleEnabled(): Boolean {
        val next = !_enabled.value
        setEnabled(next)
        return next
    }

    /** Speaks only when the global auto-speak toggle is ON (legacy behaviour). */
    fun speakConcise(rawMarkdown: String) {
        speak(rawMarkdown, force = false)
    }

    /**
     * Speaks [rawMarkdown] (Markdown stripped, trimmed to a natural sentence boundary).
     * Uses the live `SolSettingsStore.neuralVoiceSid` immediately via 24 kHz Kokoro v1.1 HD TTS.
     * @param force bypass the global auto-speak toggle (explicit voice-initiated turns).
     * @param onDone invoked once playback finishes, errors, is interrupted, or is skipped.
     */
    fun speak(rawMarkdown: String, force: Boolean = false, onDone: (() -> Unit)? = null) {
        val safeDone = onceCallback(onDone)
        if (isShutdown || (!force && !_enabled.value)) {
            safeDone?.invoke()
            return
        }
        val clean = sanitizeForSpeech(rawMarkdown)
        if (clean.isEmpty()) {
            safeDone?.invoke()
            return
        }
        SolLocalNeuralTts.stopActivePreview()
        _previewingSid.value = null
        // Prefer 24 kHz Studio HD Kokoro v1.1 Neural TTS over robotic system Android TTS!
        if (SolLocalNeuralTts.isAvailable(appContext)) {
            speakWithLocalNeural(clean, safeDone, sidOverride = SolLocalNeuralTts.USE_PREFERRED_SID)
            return
        }
        speakViaSystemTts(clean, safeDone, preferEnglish = false)
    }

    /**
     * Plays a crisp short audition phrase in the requested 24 kHz Kokoro v1.1 HD voice ([sid]:
     * `3` 自然女声 / `5` 温柔女声 / `58` 沉稳男声 / `1` 英文 Sol).
     *
     * Immediately preempts any in-flight utterance or prior preview (both within [SolVoiceSpeaker]
     * and across [ai.sol.next.voice.SolVoiceTts]) so rapid taps never cause overlapping audio, and
     * bypasses the `voiceAutoSpeak` mute toggle so Settings/Live Voice auditions are always audible.
     */
    fun previewVoice(sid: Int, onDone: (() -> Unit)? = null) {
        val safeDone = onceCallback(onDone)
        if (isShutdown) {
            safeDone?.invoke()
            return
        }
        val targetSid = SolLocalNeuralTts.normalizeVoiceSid(sid)
        val sample = SolLocalNeuralTts.previewSampleText(targetSid)
        val preferEnglish = SolLocalNeuralTts.isEnglishVoiceSid(targetSid)
        val previewToken = previewTokenGen.incrementAndGet()
        val slotStopper: () -> Unit = {
            if (previewTokenGen.get() == previewToken) {
                stop()
            }
        }
        SolLocalNeuralTts.claimPreviewSlot(slotStopper)
        _previewingSid.value = targetSid
        val wrappedDone: () -> Unit = {
            if (previewTokenGen.get() == previewToken) _previewingSid.value = null
            SolLocalNeuralTts.releasePreviewSlot(slotStopper)
            safeDone?.invoke()
        }
        if (SolLocalNeuralTts.isAvailable(appContext)) {
            speakWithLocalNeural(sample, wrappedDone, sidOverride = targetSid)
        } else {
            speakViaSystemTts(sample, wrappedDone, preferEnglish = preferEnglish)
        }
    }

    private fun speakViaSystemTts(clean: String, safeDone: (() -> Unit)?, preferEnglish: Boolean = false) {
        var staleCallback: (() -> Unit)? = null
        var readyNow = false
        var startBindGen = -1
        synchronized(ttsLock) {
            if (_ready.value && tts != null) {
                readyNow = true
            } else {
                staleCallback = pending?.onDone
                pending = PendingUtterance(clean, safeDone, preferEnglish)
                if (!initStarted) {
                    initStarted = true
                    startBindGen = bindGeneration.incrementAndGet()
                }
            }
        }
        staleCallback?.let { runCatching { it() } }
        when {
            readyNow -> speakNow(clean, safeDone, preferEnglish = preferEnglish)
            startBindGen >= 0 -> startTtsBind(startBindGen)
        }
    }

    private fun speakWithLocalNeural(
        text: String,
        onDone: (() -> Unit)?,
        sidOverride: Int = SolLocalNeuralTts.USE_PREFERRED_SID,
    ) {
        stopSystemOnly()
        stopNeuralOnly()
        val gen = neuralGen.incrementAndGet()
        _speaking.value = true
        notifyStopGuard(speaking = true)
        neuralJob = neuralScope.launch {
            var track: AudioTrack? = null
            var activeSr = SolLocalNeuralTts.DEFAULT_SAMPLE_RATE
            var activeMinBuf = 0
            var scratchShorts = ShortArray(0)
            var producedAny = false
            var handedOffToSystem = false
            try {
                acquireDuckFocus()
                val effectiveSid = if (sidOverride >= 0) sidOverride else localNeuralTts.currentPreferredSid()
                producedAny = localNeuralTts.synthesizeStream(text, sid = effectiveSid) { samples, sampleRate ->
                    if (!isActive || neuralGen.get() != gen) return@synthesizeStream false
                    if (samples.isEmpty()) return@synthesizeStream true
                    val currentTrack = track ?: run {
                        val minBuf = AudioTrack.getMinBufferSize(
                            sampleRate,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                        ).coerceAtLeast((sampleRate * 2) / 5)
                        val created = createSpeakerAudioTrack(sampleRate, minBuf * 2) ?: return@synthesizeStream false
                        synchronized(neuralTrackLock) {
                            if (neuralGen.get() != gen) {
                                runCatching { created.release() }
                                return@synthesizeStream false
                            }
                            neuralTrack = created
                        }
                        activeSr = sampleRate
                        activeMinBuf = minBuf
                        created.play()
                        track = created
                        created
                    }
                    if (scratchShorts.size < samples.size) scratchShorts = ShortArray(samples.size)
                    SolLocalNeuralTts.floatPcmToPcm16(samples, scratchShorts)
                    var off = 0
                    while (off < samples.size && neuralGen.get() == gen) {
                        val count = minOf(NEURAL_WRITE_SHORTS, samples.size - off)
                        val written = runCatching { currentTrack.write(scratchShorts, off, count) }.getOrDefault(-1)
                        if (written <= 0) return@synthesizeStream false
                        off += written
                    }
                    neuralGen.get() == gen
                }
                if (producedAny && track != null && neuralGen.get() == gen && currentCoroutineContext().isActive) {
                    val tailMs = if (activeSr > 0) (activeMinBuf * 1000L) / (activeSr * 2) else 90L
                    delay(tailMs.coerceIn(50L, 160L))
                } else if (!producedAny && neuralGen.get() == gen && !isShutdown) {
                    handedOffToSystem = true
                    val preferEn = sidOverride >= 0 && SolLocalNeuralTts.isEnglishVoiceSid(sidOverride)
                    mainHandler.post {
                        if (neuralGen.get() == gen && !isShutdown) {
                            speakViaSystemTts(text, onDone, preferEnglish = preferEn)
                        } else {
                            onDone?.invoke()
                        }
                    }
                }
            } catch (_: CancellationException) {
            } finally {
                track?.let { t ->
                    synchronized(neuralTrackLock) {
                        if (neuralTrack === t) neuralTrack = null
                        runCatching { t.stop() }
                        runCatching { t.release() }
                    }
                }
                if (!handedOffToSystem) {
                    if (doneCallbacks.isEmpty() && neuralGen.get() == gen) {
                        _speaking.value = false
                        abandonDuckFocus()
                        notifyStopGuard(speaking = false)
                    }
                    onDone?.invoke()
                }
            }
        }
    }

    private fun createSpeakerAudioTrack(sampleRate: Int, bufferBytes: Int): AudioTrack? {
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
            if (!SolAudioDeviceDetector.isHeadsetOrCarBluetoothConnected(appContext)) {
                val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList().orEmpty()
                outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { speaker ->
                    track.setPreferredDevice(speaker)
                }
            }
        }
        return track
    }

    private fun stopNeuralOnly() {
        neuralGen.incrementAndGet()
        neuralJob?.cancel()
        neuralJob = null
        synchronized(neuralTrackLock) {
            neuralTrack?.let { t ->
                runCatching {
                    t.pause()
                    t.flush()
                    t.stop()
                }
            }
        }
    }

    private fun stopSystemOnly() {
        val queued = synchronized(ttsLock) { pending.also { pending = null } }
        queued?.onDone?.let { cb -> runCatching { cb() } }
        runCatching { tts?.stop() }
        watchdogRunnables.keys.toList().forEach { id ->
            watchdogRunnables.remove(id)?.let { mainHandler.removeCallbacks(it) }
        }
        val waiters = doneCallbacks.keys.toList().mapNotNull { doneCallbacks.remove(it) }
        waiters.forEach { runCatching { it() } }
    }

    private fun speakNow(text: String, onDone: (() -> Unit)?, preferEnglish: Boolean = false) {
        stopNeuralOnly()
        val engine = synchronized(ttsLock) { tts }
        if (engine == null) {
            onDone?.invoke()
            return
        }
        runCatching {
            if (preferEnglish) {
                val us = engine.setLanguage(Locale.US)
                if (!isLanguageUsable(us)) engine.setLanguage(Locale.ENGLISH)
            } else {
                val zhCn = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                if (!isLanguageUsable(zhCn)) engine.setLanguage(Locale.CHINESE)
            }
        }
        // QUEUE_FLUSH immediately preempts prior utterances; release superseded waiters so focus/speaking never leak.
        val priorIds = doneCallbacks.keys.toList()
        priorIds.forEach { oldId ->
            watchdogRunnables.remove(oldId)?.let { mainHandler.removeCallbacks(it) }
            doneCallbacks.remove(oldId)?.let { runCatching { it() } }
        }
        acquireDuckFocus()
        val id = "sol_reply_${System.nanoTime()}"
        doneCallbacks[id] = onDone ?: {}
        val watchdog = Runnable { if (doneCallbacks.containsKey(id)) finish(id) }
        watchdogRunnables[id] = watchdog
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f) }
        val result = runCatching { engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id) }
            .getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            finish(id)
        } else {
            _speaking.value = true
            notifyStopGuard(speaking = true)
            mainHandler.postDelayed(watchdog, estimateMaxSpeechMs(text))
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

    /** Instant barge-in cancellation when user starts speaking or sends a new command. */
    fun stop() {
        previewTokenGen.incrementAndGet()
        _previewingSid.value = null
        stopNeuralOnly()
        stopSystemOnly()
        _speaking.value = false
        abandonDuckFocus()
        notifyStopGuard(speaking = false)
    }

    fun shutdown() {
        isShutdown = true
        bindGeneration.incrementAndGet()
        stop()
        val engine = synchronized(ttsLock) {
            initStarted = false
            _ready.value = false
            tts.also { tts = null }
        }
        runCatching { engine?.shutdown() }
        runCatching { neuralScope.cancel() }
        runCatching { neuralExecutor.shutdownNow() }
    }

    companion object {
        private const val MAX_SPOKEN_CHARS = 360
        private const val INIT_TIMEOUT_MS = 5_000L
        private const val NEURAL_WRITE_SHORTS = 1_024

        internal fun estimateMaxSpeechMs(text: String): Long = 4_000L + text.length * 260L

        private fun isLanguageUsable(code: Int): Boolean =
            code != TextToSpeech.LANG_MISSING_DATA && code != TextToSpeech.LANG_NOT_SUPPORTED && code >= 0

        internal fun sanitizeForSpeech(rawMarkdown: String): String {
            val clean = rawMarkdown
                .replace(Regex("""```[\s\S]*?```"""), "，代码片段已显示在屏幕上。")
                .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
                .replace(Regex("""[*#`_>\[\]()⚡⚔🧬👁🔊🔇✓✕▶⟳🧭•]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (clean.length <= MAX_SPOKEN_CHARS) return clean
            val head = clean.take(MAX_SPOKEN_CHARS)
            val cut = head.indexOfLast { it == '。' || it == '！' || it == '？' || it == '；' || it == '.' || it == '!' || it == '?' }
            return if (cut >= MAX_SPOKEN_CHARS / 3) head.substring(0, cut + 1) else head
        }
    }
}
