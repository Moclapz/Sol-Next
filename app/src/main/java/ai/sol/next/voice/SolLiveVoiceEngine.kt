/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.voice

import ai.sol.next.SolNextApp
import ai.sol.next.core.graph.SolInstantIntentLauncher
import ai.sol.next.core.graph.SolSystemReadIntent
import ai.sol.next.core.net.SolMeshClient
import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sin

/**
 * Sol Next Universal Voice Engine — Supercharged On-Device SenseVoice-Small Pro + Cloud BYOK ASR + Android Built-In TTS + Acoustic VAD.
 *
 * Works on EVERY Android phone (China & global), with automatic priority cascade:
 *  1. **Supercharged On-Device SenseVoice-Small Pro (`SolSenseVoiceOnDeviceEngine` via `SolLocalNeuralAsr`)** —
 *     When installed on demand, runs 100% locally with Rust 2024 Kaldi 80-bin Log-Mel + LFR(m=7,n=6) + CMVN,
 *     live pseudo-streaming partials (~650 ms cadence), post-CTC hotword boosting ([SolAsrHotwordCorrector]),
 *     (zero cloud ASR cost, works offline!).
 *  2. **Full-duplex S2S realtime** — Custom Realtime WebSocket API (OpenAI Realtime, Qwen-Omni-Realtime,
 *     Volcengine Duplex, or any compatible relay) when explicitly configured.
 *  3. **SOTA Cloud BYOK ASR (`SolCloudAsrEngine`)** — Native 16 kHz `AudioRecord` + pure-Kotlin
 *     [SolAcousticVad] DSP VAD / spectral noise gate -> lossless WAV -> Groq Whisper v3 Turbo,
 *     OpenAI GPT-4o Transcribe, Aliyun FunASR, Deepgram Nova-3, Doubao Streaming, or Custom OpenAI-Compat
 *     (SiliconFlow SenseVoice / self-hosted Whisper / audio-capable BYOK LLM keys) + [SolAsrHotwordCorrector].
 *  4. **Zero-Config Android Built-In `SpeechRecognizer` (`SYSTEM_NATIVE`)** — Always works out of the box
 *     with zero API key and automatic fallback whenever neither on-device SenseVoice nor a cloud key is active.
 *  5. **Android Built-In `TextToSpeech` (Default) + Optional BYOK Cloud TTS** — Smart sentence-chunked
 *     `QUEUE_ADD` streaming (`< 200ms` first-sentence latency) with optional `/v1/audio/speech` upgrade.
 */
class SolLiveVoiceEngine(private val app: SolNextApp) {

    enum class VoicePhase {
        IDLE,
        CONNECTING,
        LISTENING,
        SPEAKING,
        EXECUTING,
        ERROR,
    }

    data class VoiceState(
        val phase: VoicePhase = VoicePhase.IDLE,
        val active: Boolean = false,
        val continuousDuplex: Boolean = false,
        val micAmplitude: Float = 0f,
        val aiAmplitude: Float = 0f,
        val partialUserText: String = "",
        val lastUserText: String = "",
        val liveAiText: String = "",
        val statusPrompt: String = "Speak your command",
        val engineTag: String = "System voice · no API setup",
        val errorMessage: String? = null,
        /** True when voice cannot work until the user configures a cloud API key (Screen 4 Settings). */
        val needsApiKeyConfig: Boolean = false,
        /** True while capturing audio: tapping the orb sends it immediately. */
        val canCommitRecording: Boolean = false,
        /** Seconds of audio captured so far in the current recording (Tier 2 & Tier 3). */
        val recordingSeconds: Int = 0,
        /** Active pipeline tier: 0 = none, 1 = realtime S2S, 2 = cloud ASR, 3 = local neural ASR, 4 = system recognizer. */
        val tier: Int = 0,
        /** Changes to a new non-zero token when the UI should launch the OEM RecognizerIntent voice sheet. */
        val systemVoiceSheetRequest: Long = 0L,
    )

    /** Resolved cloud speech-to-text target (BYOK SolAsrProvider, dedicated ASR key, or allowlisted audio BYOK key). */
    private data class CloudAsrTarget(
        val baseUrl: String,
        val apiKey: String,
        val chatModel: String,
        val preferredModel: String,
        val label: String,
        val provider: SolAsrProvider = SolAsrProvider.CUSTOM_OPENAI_COMPAT,
        val language: String = "zh",
    ) {
        val fingerprint: String get() = "${provider.id}#$baseUrl#${apiKey.hashCode()}"

        fun toVoiceAsrConfig(): VoiceAsrConfig = VoiceAsrConfig(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = preferredModel.ifBlank { provider.defaultModel },
            provider = provider,
            language = language,
        )
    }

    private enum class RecognizerKind { ON_DEVICE, SYSTEM }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(VoiceState())
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    /** High-rate (50Hz) mic amplitude flow for Draw-phase Canvas animations without recomposing full VoiceState. */
    private val _micAmplitude = MutableStateFlow(0f)
    val micAmplitudeFlow: StateFlow<Float> = _micAmplitude.asStateFlow()
    val voiceAmplitudeFlow: StateFlow<Float> get() = micAmplitudeFlow

    /** High-rate (30Hz) AI playback amplitude flow for Draw-phase Canvas animations. */
    private val _aiAmplitude = MutableStateFlow(0f)
    val aiAmplitudeFlow: StateFlow<Float> = _aiAmplitude.asStateFlow()

    /** Live hardware microphone mute & loudspeaker routing state for Screen 3 Real-Time Voice Call. */
    private val _micMuted = MutableStateFlow(false)
    val micMutedFlow: StateFlow<Boolean> = _micMuted.asStateFlow()

    private val _speakerOn = MutableStateFlow(true)
    val speakerOnFlow: StateFlow<Boolean> = _speakerOn.asStateFlow()

    fun toggleMicMuted(): Boolean {
        val next = !_micMuted.value
        _micMuted.value = next
        if (next) {
            _micAmplitude.value = 0f
        }
        return next
    }

    fun setMicMuted(muted: Boolean) {
        _micMuted.value = muted
        if (muted) {
            _micAmplitude.value = 0f
        }
    }

    fun toggleSpeakerphone(): Boolean {
        val next = !_speakerOn.value
        _speakerOn.value = next
        audioRouter.setSpeakerphone(next)
        return next
    }

    /** Returns the active 24 kHz Kokoro v1.1 neural voice speaker ID from [ai.sol.next.settings.SolSettingsStore]. */
    fun activeNeuralVoiceSid(): Int = SolLocalNeuralTts.resolvePreferredSid(app)

    /**
     * Switches the active 24 kHz Kokoro v1.1 HD voice timbre (`3` 自然女声 / `5` 温柔女声 / `58` 沉稳男声 / `1` 英文 Sol)
     * in [ai.sol.next.settings.SolSettingsStore] so it takes effect immediately on the next clause/reply.
     * When [preview] is true, plays a short non-overlapping audition phrase in the new timbre.
     */
    fun setNeuralVoiceSid(sid: Int, preview: Boolean = false) {
        val targetSid = SolLocalNeuralTts.normalizeVoiceSid(sid)
        app.settings.setNeuralVoiceSid(targetSid)
        if (preview) previewVoice(targetSid)
    }

    /**
     * Plays a crisp short audition phrase in the requested 24 kHz Kokoro v1.1 HD voice ([sid]).
     * Safe both while idle and during an active continuous-duplex Live Voice session (pauses capture
     * during playback and re-arms cleanly afterward so the open mic never echoes the preview).
     */
    fun previewVoice(sid: Int, onDone: () -> Unit = {}) {
        val targetSid = SolLocalNeuralTts.normalizeVoiceSid(sid)
        val sample = SolLocalNeuralTts.previewSampleText(targetSid)
        val st = _state.value
        if (!st.active) {
            tts.previewVoice(targetSid, onDone)
            return
        }
        val token = runToken.incrementAndGet()
        rearmJob?.cancel()
        rearmJob = null
        voiceJob?.cancel()
        voiceJob = null
        tier3TimerJob?.cancel()
        tier3TimerJob = null
        destroyRecognizer()
        lastSpokenAiText = sample
        publishMicAmplitude(0f, force = true)
        _state.update {
            it.copy(
                phase = VoicePhase.SPEAKING,
                statusPrompt = "Previewing voice · tap the orb to stop",
                micAmplitude = 0f,
                canCommitRecording = false,
            )
        }
        ttsPulseJob?.cancel()
        ttsPulseJob = scope.launch {
            var t = 0f
            while (isActive && token == runToken.get() && _state.value.phase == VoicePhase.SPEAKING) {
                t += 0.35f
                val amp = 0.35f + 0.3f * ((sin(t) + 1f) * 0.5f) + 0.15f * ((sin(t * 2.3f) + 1f) * 0.5f)
                publishAiAmplitude(amp)
                delay(33L)
            }
            if (token == runToken.get()) publishAiAmplitude(0f, force = true)
        }
        tts.previewVoice(targetSid) {
            lastTtsEndedAtMs = SystemClock.elapsedRealtime()
            ttsPulseJob?.cancel()
            publishAiAmplitude(0f, force = true)
            if (token == runToken.get()) afterTurnFinished(token, postTts = true)
            onDone()
        }
    }

    /** Optional independent ASR key (BYOK) used alongside text-only LLMs. */
    val asrPrefs: SolVoiceAsrPrefs by lazy { SolVoiceAsrPrefs(app) }

    private val audioRouter by lazy {
        SolVoiceAudioRouter(app) { transient -> onAudioFocusLost(transient) }
    }
    private val asrClient by lazy { SolCloudAsrClient() }
    private val cloudAsrEngine by lazy { SolCloudAsrEngine() }
    private val localNeuralAsr by lazy { SolLocalNeuralAsr(app) }
    private val localNeuralTts by lazy { SolLocalNeuralTts(app) }
    private val localNeuralVad by lazy { SolLocalNeuralVad(app) }
    private val localNeuralDenoiser by lazy { SolLocalNeuralDenoiser(app) }
    private val tts by lazy { SolVoiceTts(app, cloudSynth = { text -> cloudSynthesize(text) }, localNeuralTts = localNeuralTts) }
    private val activeBargeInFlush = AtomicReference<(() -> Unit)?>(null)
    private var voiceJob: Job? = null
    private var rearmJob: Job? = null
    private var taskReportJob: Job? = null
    private var chatJob: Job? = null
    private var ttsPulseJob: Job? = null
    private var tier3TimerJob: Job? = null
    private var fallbackRecognizer: SpeechRecognizer? = null

    /** Incremented on every tier start / re-arm / stop; async callbacks only act while their token is current. */
    private val runToken = AtomicInteger(0)

    @Volatile private var pendingSpokenTurnId: String? = null
    @Volatile private var commitRequested = false
    @Volatile private var heardSpeechInTurn = false
    @Volatile private var lastSpokenAiText = ""
    @Volatile private var lastTtsEndedAtMs = 0L
    @Volatile private var cascade: List<SolVoiceTier> = emptyList()
    @Volatile private var currentTier: SolVoiceTier? = null
    @Volatile private var cloudTarget: CloudAsrTarget? = null
    @Volatile private var lastCascadeFailure: SolVoiceTiers.Failure? = null
    @Volatile private var lastCascadeDetail: String = ""
    @Volatile private var sessionStartedAtMs = 0L
    @Volatile private var silentTurns = 0
    @Volatile private var lastMicStateEmitMs = 0L
    @Volatile private var lastAiStateEmitMs = 0L
    @Volatile private var lastActiveTurnId = ""
    @Volatile private var taskScreenFocused = false
    @Volatile private var chatOnlyMode = false
    private val unsupportedCloudTargets = java.util.Collections.synchronizedSet(HashSet<String>())
    private val chatHistory = ArrayDeque<SolMeshClient.ChatMessage>()

    /** Lets UI inform voice routing when the user is actively in Task Mode vs Chat Mode. */
    fun setTaskScreenActive(active: Boolean) {
        taskScreenFocused = active
    }

    /** When true (user selected explicit Chat Mode), voice stays pure conversational chat and never launches phone apps. */
    fun setChatOnlyMode(chatOnly: Boolean) {
        chatOnlyMode = chatOnly
    }

    /** True when the user recently opened/used an app in the current task thread or virtual screen. */
    private fun hasActiveAppTaskContext(): Boolean {
        if (taskScreenFocused) return true
        val vs = runCatching { app.session.virtualScreenStatus.value }.getOrNull()
        if (vs != null && vs.active && vs.topAppLabel.isNotBlank() && vs.topPackage != app.packageName) return true
        val latest = app.session.liveTurn.value
        return latest != null && !latest.conversational && latest.intentText.isNotBlank()
    }

    init {
        prewarmLocalNeuralIfEligible()
    }

    /**
     * Lazily warms up Android built-in `TextToSpeech`, pure-Kotlin `SolAcousticVad` DSP,
     * and — when installed on demand — the Supercharged On-Device SenseVoice-Small Pro ONNX session
     * off the Main thread so Turn 1 responds instantaneously!
     */
    fun prewarmLocalNeuralIfEligible() {
        scope.launch(Dispatchers.Default) {
            delay(PREWARM_DELAY_MS)
            launch { runCatching { tts.warmUp() } }
            launch { runCatching { localNeuralDenoiser.warmUp() } }
            launch { runCatching { localNeuralVad.warmUp(minSilenceDuration = LIVE_VAD_MIN_SILENCE_SEC) } }
            if (SolSenseVoiceModelManager.isReady(app)) {
                launch { runCatching { localNeuralAsr.warmUp() } }
            }
        }
    }

    /**
     * End-to-end voice self-test for QA scripts:
     * - Verifies pure-Kotlin [SolAcousticVad] DSP + `pcm16ToWavBytes` WAV builder.
     * - Verifies On-Device SenseVoice-Small Pro (when installed), BYOK Cloud ASR, and Android built-in `TextToSpeech`.
     */
    fun runLocalNeuralSelfTest(wavPath: String): String = runBlocking(Dispatchers.Default) {
        val onDeviceAsrReady = SolSenseVoiceModelManager.isReady(app)
        val cloudAsrReady = SolCloudAsrEngine.hasCloudAsrConfigured(app)
        val asrAvail = onDeviceAsrReady || SolCloudAsrEngine.isAvailable(app)
        val ttsAvail = SolLocalNeuralTts.isAvailable(app)
        if (onDeviceAsrReady) {
            runCatching { localNeuralAsr.warmUp() }
        }
        val vad = SolAcousticVad()
        val testTone = ShortArray(SolAcousticVad.DEFAULT_FRAME_SAMPLES) { i ->
            (sin(2.0 * kotlin.math.PI * 600.0 * i / SolAcousticVad.DEFAULT_SAMPLE_RATE) * 10_000.0).toInt().toShort()
        }
        val wavOk = pcm16ToWavBytes(testTone).size == 44 + testTone.size * 2
        val vadRes = vad.processFrame(testTone)

        var asrRaw = ""
        var asrText = ""
        var asrMs = -1L
        var asrErr = ""
        val effectiveWavPath = wavPath.trim()
        val isExplicitWav = effectiveWavPath.isNotBlank() &&
            !effectiveWavPath.equals("auto", ignoreCase = true) &&
            !effectiveWavPath.equals("closed_loop", ignoreCase = true)
        if (isExplicitWav && (onDeviceAsrReady || cloudAsrReady)) {
            val t0 = SystemClock.elapsedRealtime()
            runCatching {
                localNeuralAsr.transcribeWavFileForTest(effectiveWavPath)
            }.onSuccess {
                asrRaw = it.trim()
                asrText = normalizeVoiceUtterance(it).ifBlank { asrRaw }
                asrMs = SystemClock.elapsedRealtime() - t0
            }.onFailure { err ->
                asrErr = err.message ?: err.javaClass.simpleName
                asrMs = SystemClock.elapsedRealtime() - t0
            }
        }

        val sv = if (onDeviceAsrReady) localNeuralAsr.lastSenseVoiceResult else null
        val mode = if (onDeviceAsrReady) SolLocalNeuralAsr.PROVIDER_SENSEVOICE_ONDEVICE_PRO else "zero_onnx_sota"
        val ok = wavOk && ttsAvail && asrErr.isEmpty()
        val status = if (ok) "OK" else "FAIL"
        buildString {
            append("$status|mode=$mode|ondevice_asr=$onDeviceAsrReady|asr_avail=$asrAvail|cloud_asr=$cloudAsrReady|tts_avail=$ttsAvail")
            append("|asr_provider=${localNeuralAsr.activeProvider}|tts_provider=${localNeuralTts.activeProvider}")
            append("|vad_dsp_ok=$wavOk|vad_rms=${String.format(Locale.US, "%.3f", vadRes.rawRms)}")
            if (asrMs >= 0L) append("|asr_ms=$asrMs|asr_text=$asrText|asr_raw=$asrRaw")
            if (sv != null) {
                append("|sv_lang=${sv.language}|sv_emotion=${sv.emotion}|sv_event=${sv.audioEvent}")
                append("|sv_rtf=${String.format(Locale.US, "%.3f", sv.rtf)}")
            }
            if (asrErr.isNotEmpty()) append("|asr_err=$asrErr")
        }
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------------------------------------
    // Public controls
    // ---------------------------------------------------------------------------------------------

    /** Toggles continuous hands-free voice conversation (`∞` icon). */
    fun toggleContinuousDuplex() {
        val cur = _state.value
        if (cur.active && cur.continuousDuplex) {
            stop()
        } else if (cur.active) {
            _state.update { it.copy(continuousDuplex = true, statusPrompt = "Live voice chat · tap anytime to interrupt") }
        } else {
            start(continuous = true)
        }
    }

    /** Primary orb tap: start / send recording / graceful cancel / barge-in / steer / stop. */
    fun toggleOrbVoice() {
        val cur = _state.value
        when {
            cur.phase == VoicePhase.ERROR -> retry()
            cur.active && cur.canCommitRecording -> {
                if (heardSpeechInTurn || cur.partialUserText.isNotBlank()) {
                    commitRecording()
                } else {
                    // Accidental tap before speaking -> stop cleanly without a nagging "没听清" error.
                    stop()
                }
            }
            cur.active && cur.phase == VoicePhase.SPEAKING -> bargeIn()
            cur.active && cur.tier >= 2 && cur.phase == VoicePhase.EXECUTING -> {
                // Hands-free steering or immediate follow-up right from Screen 2!
                tts.stop()
                rearmListening(immediate = true)
            }
            cur.active && taskScreenFocused && cur.phase == VoicePhase.LISTENING -> {
                // Already listening on Screen 2 -> keep listening rather than silently killing the session!
                _state.update { it.copy(statusPrompt = "Listening · just say your next command") }
            }
            cur.active -> stop()
            else -> start(continuous = true)
        }
    }

    /** Clears visible voice transcript bubbles on Screen 1 without interrupting idle state. */
    fun clearTranscript() {
        _state.update { it.copy(partialUserText = "", lastUserText = "", liveAiText = "") }
    }

    /** Clears an error and starts a fresh voice session. */
    fun retry() {
        _state.update { it.copy(errorMessage = null, needsApiKeyConfig = false) }
        start(continuous = true)
    }

    /** Dismisses the error card without starting voice. */
    fun dismissError() {
        _state.update {
            if (it.phase != VoicePhase.ERROR) it
            else it.copy(
                phase = VoicePhase.IDLE,
                errorMessage = null,
                needsApiKeyConfig = false,
                systemVoiceSheetRequest = 0L,
                statusPrompt = "Speak your command",
            )
        }
    }

    /** Builds the OEM voice sheet intent (Tier 3c) — `null` if no activity on this phone handles it. */
    fun buildSystemVoiceSheetIntent(): Intent? {
        val activeLang = ai.sol.next.i18n.SolI18n.resolveForContext(app, app.settings.appLanguage.value)
        val i18n = ai.sol.next.i18n.SolI18n.stringsFor(activeLang)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeLang.toLocale().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, i18n.voicePromptIdle)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        return intent.takeIf { canResolveVoiceSheet(it) }
    }

    /** Result of the OEM voice sheet launched by the UI; `null`/blank = cancelled. */
    fun onSystemVoiceSheetResult(text: String?) {
        val raw = text.orEmpty()
        val boosted = runCatching {
            SolAsrHotwordCorrector.correct(text = raw, context = app)
        }.getOrDefault(raw)
        val spoken = normalizeVoiceUtterance(boosted)
        _state.update { it.copy(systemVoiceSheetRequest = 0L) }
        if (spoken.isEmpty()) {
            enterIdle("Cancelled · tap the orb to speak again")
            return
        }
        val token = runToken.incrementAndGet()
        currentTier = SolVoiceTier.SYSTEM_RECOGNIZER
        _state.update { it.copy(active = true, tier = SolVoiceTier.SYSTEM_RECOGNIZER.level, engineTag = "System voice input") }
        observeCompletedTasksForVoiceReport()
        handleRecognizedUtterance(spoken, token)
    }

    fun start(continuous: Boolean = true) {
        if (!hasRecordAudioPermission()) {
            _state.update {
                it.copy(
                    phase = VoicePhase.ERROR,
                    active = false,
                    statusPrompt = "Please grant microphone permission first",
                    errorMessage = "Microphone permission is missing. Please allow Sol Next to use the microphone in system settings.",
                    needsApiKeyConfig = false,
                    systemVoiceSheetRequest = 0L,
                )
            }
            return
        }

        val voiceCfg = app.realtimeVoicePrefs.state.value
        val forceLocalOnly = voiceCfg.engineMode == SolVoiceEngineMode.LOCAL_ONLY
        val onDeviceProReady = SolSenseVoiceModelManager.isReady(app)
        // SOLOMON FORK (2026-11-29): realtime S2S tier removed with the deleted calls module;
        // the cascade starts at local-neural / cloud-ASR / system recognizer.
        val hasModelApi = runCatching { app.hasConfiguredModelApi() }.getOrDefault(false)
        val hasBuiltInVoice = onDeviceProReady || SolCloudAsrEngine.isAvailable(app) || SolLocalNeuralTts.isAvailable(app)
        if (!hasBuiltInVoice && SolVoiceTiers.shouldBlockZeroKeyPreflight(false, hasModelApi)) {
            stop()
            showVoiceError(
                prompt = SolVoiceTiers.ZERO_KEY_PROMPT,
                message = SolVoiceTiers.ZERO_KEY_MESSAGE,
                needsApiKeyConfig = true,
            )
            return
        }

        stop()
        SolLocalNeuralTts.stopActivePreview()
        _micMuted.value = false
        app.voiceSpeaker.stop()
        tts.warmUp()
        if (onDeviceProReady) {
            scope.launch(Dispatchers.Default) { runCatching { localNeuralAsr.warmUp() } }
        }
        if (hasModelApi) {
            runCatching { app.session.onWakeupPrewarm("dawn_orbit_voice", warmKv = false) }
        }

        sessionStartedAtMs = SystemClock.elapsedRealtime()
        lastCascadeFailure = null
        lastCascadeDetail = ""
        silentTurns = 0
        val cloud = if (!forceLocalOnly) resolveCloudAsrTarget() else null
        cloudTarget = cloud
        // When Supercharged On-Device SenseVoice-Small Pro is installed, live voice immediately prefers
        // SolLocalNeuralAsr (Rust 2024 Fbank + live pseudo-streaming partials + Hotwords + Emotion sync)
        // before falling back to Cloud BYOK ASR or Android System SpeechRecognizer!
        cascade = when {
            forceLocalOnly && onDeviceProReady -> listOf(
                SolVoiceTier.LOCAL_NEURAL_ASR,
                SolVoiceTier.SYSTEM_RECOGNIZER,
            )
            forceLocalOnly -> listOf(SolVoiceTier.SYSTEM_RECOGNIZER)
            onDeviceProReady -> buildList {
                add(SolVoiceTier.LOCAL_NEURAL_ASR)
                if (cloud != null) add(SolVoiceTier.CLOUD_ASR)
                add(SolVoiceTier.SYSTEM_RECOGNIZER)
            }
            else -> SolVoiceTiers.plan(
                hasRealtimeCredentials = false,
                openAiRealtimeEligible = false,
                hasCloudApiKey = cloud != null,
                hasLocalNeuralAsr = false,
            )
        }
        val firstTier = cascade.first()
        val tagLabel = when (firstTier) {
            SolVoiceTier.LOCAL_NEURAL_ASR -> "On-device SenseVoice Pro · Rust audio engine"
            SolVoiceTier.CLOUD_ASR -> "Cloud SOTA voice · ${cloud?.label.orEmpty()}"
            SolVoiceTier.SYSTEM_RECOGNIZER -> "System voice · no API setup"
            else -> "Voice"
        }
        _state.value = VoiceState(
            continuousDuplex = continuous,
            active = true,
            phase = VoicePhase.CONNECTING,
            engineTag = tagLabel,
            statusPrompt = when (firstTier) {
                SolVoiceTier.LOCAL_NEURAL_ASR -> "Starting on-device SenseVoice Pro…"
                SolVoiceTier.CLOUD_ASR -> "Starting cloud speech recognition…"
                SolVoiceTier.SYSTEM_RECOGNIZER -> "Starting system speech recognition…"
                else -> "Starting voice…"
            },
            systemVoiceSheetRequest = 0L,
        )
        observeCompletedTasksForVoiceReport()
        runTier(firstTier, continuous)
    }

    fun stop() {
        runToken.incrementAndGet()
        rearmJob?.cancel()
        rearmJob = null
        voiceJob?.cancel()
        voiceJob = null
        taskReportJob?.cancel()
        taskReportJob = null
        chatJob?.cancel()
        chatJob = null
        ttsPulseJob?.cancel()
        ttsPulseJob = null
        tier3TimerJob?.cancel()
        tier3TimerJob = null
        commitRequested = false
        currentTier = null
        activeBargeInFlush.set(null)
        destroyRecognizer()
        runCatching { tts.stop() }
        runCatching { audioRouter.release() }
        _micMuted.value = false
        _micAmplitude.value = 0f
        _aiAmplitude.value = 0f
        _state.update {
            VoiceState(
                phase = VoicePhase.IDLE,
                active = false,
                continuousDuplex = false,
                statusPrompt = "Speak your command",
                engineTag = it.engineTag,
                lastUserText = it.lastUserText,
                liveAiText = it.liveAiText,
                systemVoiceSheetRequest = 0L,
            )
        }
    }

    /** Releases all TTS engines, audio sessions, and coroutines when the host tears down. */
    fun shutdown() {
        stop()
        runCatching { tts.shutdown() }
        runCatching { localNeuralAsr.shutdown() }
        runCatching { localNeuralTts.shutdown() }
        runCatching { localNeuralVad.shutdown() }
        runCatching { localNeuralDenoiser.shutdown() }
        scope.cancel()
    }

    /** Speaks a concise verbal update/completion inside the active voice session (or TTS), respecting task voice broadcast policy. */
    fun speakTaskOutcome(rawText: String, verified: Boolean = true) {
        val allowTaskVoice = ai.sol.next.os.SolAudioDeviceDetector.shouldAutoSpeakTask(
            context = app,
            mode = app.settings.taskVoiceBroadcastMode.value,
        )
        if (!allowTaskVoice) {
            if (_state.value.active) afterTurnFinished(runToken.get())
            return
        }
        val clean = formatConciseTaskReport(rawText, verified = verified)
        if (clean.isEmpty()) {
            if (_state.value.active) afterTurnFinished(runToken.get())
            return
        }
        // SOLOMON FORK (2026-11-29): realtime S2S live-session branch removed with the deleted calls module.
        val st = _state.value
        if (st.active) speakThenContinue(clean, runToken.get()) else tts.speak(clean)
    }

    private fun onAudioFocusLost(transient: Boolean) {
        mainHandler.post {
            if (!_state.value.active) return@post
            Log.i(TAG, "Audio focus lost (transient=$transient) -> stopping voice cleanly")
            stop()
            _state.update {
                it.copy(
                    statusPrompt = if (transient) "Voice paused · another audio app is using sound" else "Speak your command",
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Amplitude emission (high-rate dedicated flows + throttled VoiceState sync)
    // ---------------------------------------------------------------------------------------------

    private fun publishMicAmplitude(value: Float, force: Boolean = false) {
        val clamped = value.coerceIn(0f, 1f)
        _micAmplitude.value = clamped
        val now = SystemClock.elapsedRealtime()
        val cur = _state.value.micAmplitude
        val shouldEmitState = force ||
            (clamped == 0f && cur != 0f) ||
            (now - lastMicStateEmitMs >= AMPLITUDE_STATE_INTERVAL_MS && abs(clamped - cur) >= 0.02f)
        if (shouldEmitState) {
            lastMicStateEmitMs = now
            _state.update { it.copy(micAmplitude = clamped) }
        }
    }

    private fun publishAiAmplitude(value: Float, force: Boolean = false) {
        val clamped = value.coerceIn(0f, 1f)
        _aiAmplitude.value = clamped
        val now = SystemClock.elapsedRealtime()
        val cur = _state.value.aiAmplitude
        val shouldEmitState = force ||
            (clamped == 0f && cur != 0f) ||
            (now - lastAiStateEmitMs >= AMPLITUDE_STATE_INTERVAL_MS && abs(clamped - cur) >= 0.02f)
        if (shouldEmitState) {
            lastAiStateEmitMs = now
            _state.update { it.copy(aiAmplitude = clamped) }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Cascade
    // ---------------------------------------------------------------------------------------------

    private fun resolveCloudAsrTarget(): CloudAsrTarget? {
        // 1. User's SOTA BYOK Cloud ASR provider from SolRealtimeVoicePrefs
        val rtAsr = app.realtimeVoicePrefs.getCloudAsrConfig()
        if (rtAsr.configured && rtAsr.provider != SolAsrProvider.SYSTEM_NATIVE) {
            val t = CloudAsrTarget(
                baseUrl = rtAsr.effectiveEndpoint,
                apiKey = rtAsr.apiKey,
                chatModel = rtAsr.effectiveModel,
                preferredModel = rtAsr.effectiveModel,
                label = rtAsr.provider.labelZh,
                provider = rtAsr.provider,
                language = rtAsr.language,
            )
            if (t.fingerprint !in unsupportedCloudTargets) return t
        }
        // 2. Dedicated SolVoiceAsrPrefs (backwards-compatible)
        val dedicated = asrPrefs.state.value
        if (dedicated.configured && dedicated.provider != SolAsrProvider.SYSTEM_NATIVE) {
            val t = CloudAsrTarget(
                baseUrl = dedicated.effectiveEndpoint,
                apiKey = dedicated.apiKey,
                chatModel = dedicated.effectiveModel,
                preferredModel = dedicated.effectiveModel,
                label = if (dedicated.provider == SolAsrProvider.CUSTOM_OPENAI_COMPAT) {
                    SolCloudAsrClient.hostOf(dedicated.effectiveEndpoint).ifBlank { "Cloud speech recognition" }
                } else {
                    dedicated.provider.labelZh
                },
                provider = dedicated.provider,
                language = dedicated.language,
            )
            if (t.fingerprint !in unsupportedCloudTargets) return t
        }
        // 3. Auto-reuse allowlisted audio-capable BYOK LLM key (OpenAI / Groq / SiliconFlow / Gemini / DashScope)
        val key = app.settings.customApiKey.value.trim()
        if (key.isEmpty()) return null
        val base = app.settings.customApiBaseUrl.value
        val model = app.settings.customModelId.value
        if (!SolCloudAsrClient.supportsCloudAsr(base, model, isDedicatedAsr = false)) return null
        val inferred = SolAsrProvider.inferFromUrl(base)
        val t = CloudAsrTarget(
            baseUrl = base,
            apiKey = key,
            chatModel = model,
            preferredModel = "",
            label = SolCloudAsrClient.hostOf(base).ifBlank { "Cloud" },
            provider = inferred,
            language = app.realtimeVoicePrefs.state.value.asrLanguage,
        )
        return t.takeIf { it.fingerprint !in unsupportedCloudTargets }
    }

    private fun hasAnyCloudKey(): Boolean =
        app.settings.customApiKey.value.isNotBlank() ||
            asrPrefs.state.value.configured ||
            app.realtimeVoicePrefs.state.value.hasCloudAsrConfigured

    private fun runTier(tier: SolVoiceTier, continuous: Boolean) {
        currentTier = tier
        when (tier) {
            // SOLOMON FORK (2026-11-29): REALTIME_S2S tier removed with the deleted calls module;
            // if it is ever requested, fall through to the next tier in the cascade.
            SolVoiceTier.REALTIME_S2S -> fallbackFrom(tier, continuous, null, "")
            SolVoiceTier.CLOUD_ASR -> {
                val target = cloudTarget ?: resolveCloudAsrTarget()
                if (target == null) fallbackFrom(tier, continuous, null, "") else startCloudAsrTurn(target, continuous)
            }
            SolVoiceTier.LOCAL_NEURAL_ASR -> startLocalNeuralAsr(continuous)
            SolVoiceTier.SYSTEM_RECOGNIZER -> startSystemRecognizer(continuous)
        }
    }

    /** Moves to the next tier of the cascade after [failed] could not run. */
    private fun fallbackFrom(failed: SolVoiceTier, continuous: Boolean, failure: SolVoiceTiers.Failure?, detail: String) {
        if (failure != null) {
            lastCascadeFailure = failure
            lastCascadeDetail = detail
        }
        val idx = cascade.indexOf(failed)
        val next = cascade.getOrNull(idx + 1)
        Log.i(TAG, "Voice tier $failed unavailable (${failure ?: "skip"} $detail) -> ${next ?: "error"}")
        if (next == null) {
            showCascadeError(failure ?: SolVoiceTiers.Failure.NO_RECOGNIZER, detail)
            return
        }
        val hint = when (next) {
            SolVoiceTier.CLOUD_ASR -> "Realtime voice unavailable, switched to cloud recognition"
            SolVoiceTier.LOCAL_NEURAL_ASR -> if (SolSenseVoiceModelManager.isReady(app)) "Switched to on-device SenseVoice Pro" else "Switched to on-device streaming voice"
            SolVoiceTier.SYSTEM_RECOGNIZER -> "Switched to system speech recognition"
            SolVoiceTier.REALTIME_S2S -> "Connecting realtime voice…"
        }
        _state.update { it.copy(statusPrompt = hint) }
        if (Looper.myLooper() == Looper.getMainLooper()) runTier(next, continuous) else mainHandler.post { runTier(next, continuous) }
    }

    private fun showCascadeError(failure: SolVoiceTiers.Failure, detail: String) {
        val providerHost = SolCloudAsrClient.hostOf(app.settings.customApiBaseUrl.value)
        val effective = if (failure == SolVoiceTiers.Failure.NO_RECOGNIZER) {
            // Prefer the more specific earlier failure (bad key / network) over the generic one.
            lastCascadeFailure?.takeIf { it != SolVoiceTiers.Failure.NO_RECOGNIZER } ?: failure
        } else failure
        val copy = SolVoiceTiers.errorCopy(
            failure = effective,
            hasCloudApiKey = hasAnyCloudKey(),
            providerHost = providerHost,
            detail = if (effective == failure) detail else lastCascadeDetail,
        )
        showVoiceError(copy.statusPrompt, copy.errorMessage, copy.needsApiKeyConfig)
    }

    private fun showVoiceError(prompt: String, message: String, needsApiKeyConfig: Boolean) {
        runToken.incrementAndGet()
        rearmJob?.cancel()
        rearmJob = null
        tier3TimerJob?.cancel()
        tier3TimerJob = null
        currentTier = null
        commitRequested = false
        activeBargeInFlush.set(null)
        destroyRecognizer()
        runCatching { audioRouter.release() }
        _micAmplitude.value = 0f
        _aiAmplitude.value = 0f
        _state.update {
            it.copy(
                phase = VoicePhase.ERROR,
                active = false,
                continuousDuplex = false,
                micAmplitude = 0f,
                aiAmplitude = 0f,
                partialUserText = "",
                canCommitRecording = false,
                recordingSeconds = 0,
                statusPrompt = prompt,
                errorMessage = message,
                needsApiKeyConfig = needsApiKeyConfig,
                tier = 0,
                systemVoiceSheetRequest = 0L,
            )
        }
    }

    private fun enterIdle(prompt: String) {
        runToken.incrementAndGet()
        rearmJob?.cancel()
        rearmJob = null
        tier3TimerJob?.cancel()
        tier3TimerJob = null
        currentTier = null
        commitRequested = false
        activeBargeInFlush.set(null)
        destroyRecognizer()
        runCatching { audioRouter.release() }
        _micAmplitude.value = 0f
        _aiAmplitude.value = 0f
        _state.update {
            it.copy(
                phase = VoicePhase.IDLE,
                active = false,
                continuousDuplex = false,
                micAmplitude = 0f,
                aiAmplitude = 0f,
                partialUserText = "",
                canCommitRecording = false,
                recordingSeconds = 0,
                statusPrompt = prompt,
                errorMessage = null,
                needsApiKeyConfig = false,
                tier = 0,
                systemVoiceSheetRequest = 0L,
            )
        }
    }

    // SOLOMON FORK (2026-11-29): realtime S2S tier removed with the deleted calls module;
    // barge-in now always stops local TTS and re-arms listening.
    private fun bargeIn() {
        runToken.incrementAndGet()
        tts.stop()
        ttsPulseJob?.cancel()
        publishAiAmplitude(0f, force = true)
        rearmListening(immediate = true)
    }

    // ---------------------------------------------------------------------------------------------
    // Tier 2 — SOTA Cloud BYOK ASR (16 kHz AudioRecord -> Acoustic DSP VAD/NoiseGate -> WAV -> Cloud ASR)
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startCloudAsrTurn(target: CloudAsrTarget, continuous: Boolean) {
        val token = runToken.incrementAndGet()
        currentTier = SolVoiceTier.CLOUD_ASR
        commitRequested = false
        heardSpeechInTurn = false
        _state.update {
            it.copy(
                phase = VoicePhase.LISTENING,
                active = true,
                continuousDuplex = continuous,
                micAmplitude = 0f,
                aiAmplitude = 0f,
                partialUserText = "",
                statusPrompt = if (continuous) "Continuous chat · replies automatically when you finish, tap to cancel" else "Listening · sends automatically when you finish",
                engineTag = "Cloud SOTA voice · ${target.label}",
                errorMessage = null,
                needsApiKeyConfig = false,
                canCommitRecording = true,
                recordingSeconds = 0,
                tier = 2,
                systemVoiceSheetRequest = 0L,
            )
        }

        voiceJob = scope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var focusAcquired = false
            var micError: Throwable? = null
            var captured: ByteArray? = null
            var manual = false
            try {
                audioRouter.acquireFocus()
                focusAcquired = true
                recorder = openRecorder(
                    ASR_INPUT_RATE_HZ,
                    FRAME_BYTES * 8,
                    listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_COMMUNICATION),
                )
                val recSessionId = recorder.audioSessionId
                if (NoiseSuppressor.isAvailable()) ns = runCatching { NoiseSuppressor.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                if (AutomaticGainControl.isAvailable()) agc = runCatching { AutomaticGainControl.create(recSessionId)?.apply { enabled = true } }.getOrNull()

                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicUnavailableException("Microphone is busy")

                // Pure zero-dependency Acoustic DSP VAD + spectral noise gate (20 ms frames @ 16 kHz)
                val acousticVad = SolAcousticVad(
                    sampleRate = ASR_INPUT_RATE_HZ,
                    frameMs = FRAME_MS,
                    silenceHangoverMs = SILENCE_COMMIT_MS,
                )
                val pcm = ByteArrayOutputStream(ASR_INPUT_RATE_HZ * 2 * 8)
                val frame = ByteArray(FRAME_BYTES)
                val frameShorts = ShortArray(FRAME_BYTES / 2)
                var smoothed = 0f
                var zeroFrames = 0
                var lastSecs = -1
                var announcedSpeech = false
                var sawSpeech = false
                var speechStartFrame = 0
                var committedByVad = false
                val hwNsEnabled = ns != null

                while (isActive && token == runToken.get()) {
                    var off = 0
                    while (off < frame.size && isActive) {
                        val n = recorder.read(frame, off, frame.size - off)
                        if (n < 0) throw MicUnavailableException("Microphone audio stream interrupted ($n)")
                        if (n == 0) {
                            delay(4L)
                            continue
                        }
                        off += n
                    }
                    if (!isActive) break
                    if (_micMuted.value) {
                        publishMicAmplitude(0f)
                        continue
                    }

                    val samplesRead = off / 2
                    for (i in 0 until samplesRead) {
                        frameShorts[i] = ((frame[i * 2 + 1].toInt() shl 8) or (frame[i * 2].toInt() and 0xFF)).toShort()
                    }
                    val activeShorts = if (hwNsEnabled) frameShorts else acousticVad.denoisePcm16(frameShorts, samplesRead)
                    if (activeShorts === frameShorts) {
                        pcm.write(frame, 0, off)
                    } else {
                        for (i in 0 until activeShorts.size) {
                            val v = activeShorts[i].toInt()
                            pcm.write(v and 0xFF)
                            pcm.write((v ushr 8) and 0xFF)
                        }
                    }

                    val vadRes = acousticVad.processFrame(activeShorts, samplesRead)
                    if (vadRes.rawRms == 0f) zeroFrames++ else zeroFrames = 0
                    smoothed = smoothed * 0.55f + vadRes.normalizedRms * 0.45f
                    publishMicAmplitude(smoothed)

                    val secs = acousticVad.elapsedMs / 1000
                    if (vadRes.event == SolAcousticVad.VadEvent.SPEECH_START && !sawSpeech) {
                        sawSpeech = true
                        speechStartFrame = acousticVad.speechStartFrame.coerceAtLeast(0)
                    } else if (vadRes.isSpeech && !sawSpeech) {
                        sawSpeech = true
                        speechStartFrame = acousticVad.speechStartFrame.coerceAtLeast(0)
                    }
                    if (sawSpeech) heardSpeechInTurn = true
                    if (secs != lastSecs || (sawSpeech && !announcedSpeech)) {
                        val prompt = if (sawSpeech) "Listening · sends after a pause, tap to send now" else null
                        announcedSpeech = announcedSpeech || sawSpeech
                        lastSecs = secs
                        _state.update {
                            it.copy(recordingSeconds = secs, statusPrompt = prompt ?: it.statusPrompt)
                        }
                    }
                    if (commitRequested) {
                        manual = true
                        break
                    }
                    if (vadRes.endpointCommitted && sawSpeech) {
                        committedByVad = true
                        break
                    }
                    if (acousticVad.elapsedMs >= MAX_RECORD_MS) break
                    if (!sawSpeech && acousticVad.elapsedMs >= NO_SPEECH_TIMEOUT_MS) break
                    if (!sawSpeech && zeroFrames >= 150) throw MicUnavailableException("No sound from microphone")
                }
                runCatching { ns?.release() }
                ns = null
                runCatching { agc?.release() }
                agc = null
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                recorder = null
                if (focusAcquired) {
                    focusAcquired = false
                    runCatching { audioRouter.release() }
                }
                if (!isActive || token != runToken.get()) return@launch

                val all = pcm.toByteArray()
                if (sawSpeech || manual) {
                    val start = if (sawSpeech) (speechStartFrame - PRE_ROLL_FRAMES).coerceAtLeast(0) * FRAME_BYTES else 0
                    val trailingDrop = if (committedByVad) ((acousticVad.trailingSilenceMs - 260) / FRAME_MS).coerceAtLeast(0) * FRAME_BYTES else 0
                    val end = (all.size - trailingDrop).coerceAtLeast(start)
                    captured = all.copyOfRange(start.coerceAtMost(all.size), end)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                micError = t
            } finally {
                runCatching { ns?.release() }
                runCatching { agc?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                if (focusAcquired) {
                    focusAcquired = false
                    runCatching { audioRouter.release() }
                }
                if (token == runToken.get()) {
                    publishMicAmplitude(0f, force = true)
                    _state.update { it.copy(micAmplitude = 0f, canCommitRecording = false) }
                }
            }
            if (token != runToken.get()) return@launch

            if (micError != null) {
                runCatching { audioRouter.release() }
                Log.w(TAG, "Cloud ASR mic failed: ${micError.message}")
                fallbackFrom(SolVoiceTier.CLOUD_ASR, continuous, SolVoiceTiers.Failure.MIC_UNAVAILABLE, micError.message.orEmpty())
                return@launch
            }
            val audio = captured
            if (audio == null || audio.size < FRAME_BYTES * MIN_SPEECH_FRAMES) {
                onNoSpeech(continuous, token)
                return@launch
            }

            _state.update {
                it.copy(phase = VoicePhase.CONNECTING, statusPrompt = "Transcribing precisely…", recordingSeconds = 0, canCommitRecording = false)
            }
            val wav = encodePcm16ToWav(audio, ASR_INPUT_RATE_HZ)
            val result = if (target.provider != SolAsrProvider.SYSTEM_NATIVE && target.preferredModel.isNotBlank()) {
                cloudAsrEngine.transcribeWithProvider(wav, target.toVoiceAsrConfig())
            } else {
                // Allowlisted BYOK LLM audio host or custom relay -> try provider engine, falling back to legacy multi-path client
                val primary = if (target.provider != SolAsrProvider.SYSTEM_NATIVE) {
                    cloudAsrEngine.transcribeWithProvider(wav, target.toVoiceAsrConfig())
                } else {
                    SolAsrResult.Failure(SolAsrResult.Kind.UNSUPPORTED)
                }
                if (primary is SolAsrResult.Text ||
                    (primary is SolAsrResult.Failure && (primary.kind == SolAsrResult.Kind.AUTH || primary.kind == SolAsrResult.Kind.RATE_LIMITED || primary.kind == SolAsrResult.Kind.EMPTY))
                ) {
                    primary
                } else {
                    asrClient.transcribe(
                        wav = wav,
                        baseUrl = target.baseUrl,
                        apiKey = target.apiKey,
                        chatModel = target.chatModel,
                        preferredModel = target.preferredModel,
                    )
                }
            }
            if (token != runToken.get()) return@launch
            when (result) {
                is SolAsrResult.Text -> {
                    val boosted = runCatching {
                        SolAsrHotwordCorrector.correct(text = result.text, context = app)
                    }.getOrDefault(result.text)
                    val spoken = normalizeVoiceUtterance(boosted)
                    val msSinceTts = (SystemClock.elapsedRealtime() - lastTtsEndedAtMs).coerceAtLeast(0L)
                    if (spoken.isEmpty() || isLikelyTtsEcho(spoken, lastSpokenAiText, msSinceTts)) {
                        onNoSpeech(continuous, token)
                    } else {
                        handleRecognizedUtterance(spoken, token)
                    }
                }
                is SolAsrResult.Failure -> when (result.kind) {
                    SolAsrResult.Kind.EMPTY -> onNoSpeech(continuous, token)
                    SolAsrResult.Kind.UNSUPPORTED -> {
                        unsupportedCloudTargets += target.fingerprint
                        cloudTarget = null
                        fallbackFrom(SolVoiceTier.CLOUD_ASR, continuous, SolVoiceTiers.Failure.NO_RECOGNIZER, result.detail)
                    }
                    SolAsrResult.Kind.AUTH ->
                        fallbackFrom(SolVoiceTier.CLOUD_ASR, continuous, SolVoiceTiers.Failure.ASR_AUTH, result.detail)
                    SolAsrResult.Kind.RATE_LIMITED ->
                        fallbackFrom(SolVoiceTier.CLOUD_ASR, continuous, SolVoiceTiers.Failure.ASR_RATE_LIMITED, result.detail)
                    SolAsrResult.Kind.NETWORK ->
                        fallbackFrom(SolVoiceTier.CLOUD_ASR, continuous, SolVoiceTiers.Failure.NETWORK, result.detail)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tier 3 — Supercharged On-Device SenseVoice-Small Pro (Rust 2024 Fbank + Live Partials + Hotwords + Emotion)
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startLocalNeuralAsr(continuous: Boolean) {
        if (!SolSenseVoiceModelManager.isReady(app)) {
            val target = cloudTarget ?: resolveCloudAsrTarget()
            if (target != null) {
                startCloudAsrTurn(target, continuous)
            } else {
                startSystemRecognizer(continuous)
            }
            return
        }

        val token = runToken.incrementAndGet()
        currentTier = SolVoiceTier.LOCAL_NEURAL_ASR
        commitRequested = false
        heardSpeechInTurn = false
        _state.update {
            it.copy(
                phase = VoicePhase.LISTENING,
                active = true,
                continuousDuplex = continuous,
                micAmplitude = 0f,
                aiAmplitude = 0f,
                partialUserText = "",
                statusPrompt = if (continuous) "On-device live listening · replies automatically when you finish, tap to cancel" else "Listening · sends automatically when you finish",
                engineTag = "On-device SenseVoice Pro · Rust audio engine",
                errorMessage = null,
                needsApiKeyConfig = false,
                canCommitRecording = true,
                recordingSeconds = 0,
                tier = SolVoiceTier.LOCAL_NEURAL_ASR.level,
                systemVoiceSheetRequest = 0L,
            )
        }

        voiceJob = scope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var focusAcquired = false
            var micError: Throwable? = null
            var capturedShorts: ShortArray? = null
            var manual = false
            val latestPartialText = AtomicReference("")

            val warmJob = launch(Dispatchers.Default) {
                runCatching { localNeuralAsr.warmUp() }
            }
            val streamSession = runCatching { localNeuralAsr.openSession(autoTranscribeOnEndpoint = false) }.getOrNull()
            val partialChannel = Channel<ShortArray>(capacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
            val partialJob = if (streamSession != null) {
                launch(Dispatchers.Default) {
                    for (chunk in partialChannel) {
                        if (!isActive || token != runToken.get()) break
                        val step = runCatching { streamSession.feedPcm16(chunk) }.getOrNull() ?: continue
                        val candidate = step.text.trim()
                        if (candidate.isNotEmpty() && candidate != latestPartialText.get() && token == runToken.get()) {
                            latestPartialText.set(candidate)
                            _state.update { cur ->
                                if (cur.active && cur.phase == VoicePhase.LISTENING && cur.tier == SolVoiceTier.LOCAL_NEURAL_ASR.level) {
                                    cur.copy(
                                        partialUserText = candidate,
                                        statusPrompt = "Recognizing: ${candidate.take(24)}",
                                    )
                                } else {
                                    cur
                                }
                            }
                        }
                    }
                }
            } else {
                null
            }

            try {
                audioRouter.acquireFocus()
                focusAcquired = true
                recorder = openRecorder(
                    ASR_INPUT_RATE_HZ,
                    FRAME_BYTES * 16,
                    listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_COMMUNICATION),
                )
                val recSessionId = recorder.audioSessionId
                if (NoiseSuppressor.isAvailable()) ns = runCatching { NoiseSuppressor.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                if (AutomaticGainControl.isAvailable()) agc = runCatching { AutomaticGainControl.create(recSessionId)?.apply { enabled = true } }.getOrNull()

                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicUnavailableException("Microphone is busy")

                // Pure zero-dependency Acoustic DSP VAD + spectral noise gate (20 ms frames @ 16 kHz)
                val acousticVad = SolAcousticVad(
                    sampleRate = ASR_INPUT_RATE_HZ,
                    frameMs = FRAME_MS,
                    silenceHangoverMs = SILENCE_COMMIT_MS,
                )
                var pcmBuf = ShortArray(ASR_INPUT_RATE_HZ * 6)
                var pcmCount = 0
                val frame = ByteArray(FRAME_BYTES)
                val frameShorts = ShortArray(FRAME_SAMPLES)
                var smoothed = 0f
                var zeroFrames = 0
                var lastSecs = -1
                var announcedSpeech = false
                var sawSpeech = false
                var speechStartFrame = 0
                var committedByVad = false
                val hwNsEnabled = ns != null

                while (isActive && token == runToken.get()) {
                    var off = 0
                    while (off < frame.size && isActive) {
                        val n = recorder.read(frame, off, frame.size - off)
                        if (n < 0) throw MicUnavailableException("Microphone audio stream interrupted ($n)")
                        if (n == 0) {
                            delay(4L)
                            continue
                        }
                        off += n
                    }
                    if (!isActive) break
                    if (_micMuted.value) {
                        publishMicAmplitude(0f)
                        continue
                    }

                    val samplesRead = off / 2
                    for (i in 0 until samplesRead) {
                        frameShorts[i] = ((frame[i * 2 + 1].toInt() shl 8) or (frame[i * 2].toInt() and 0xFF)).toShort()
                    }
                    val activeShorts = if (hwNsEnabled) frameShorts else acousticVad.denoisePcm16(frameShorts, samplesRead)
                    val remainingCap = MAX_RECORD_SAMPLES - pcmCount
                    if (remainingCap > 0) {
                        val take = minOf(samplesRead, remainingCap)
                        val needed = pcmCount + take
                        if (needed > pcmBuf.size) {
                            val nextCap = maxOf(pcmBuf.size * 2, needed).coerceAtMost(MAX_RECORD_SAMPLES)
                            pcmBuf = pcmBuf.copyOf(nextCap)
                        }
                        System.arraycopy(activeShorts, 0, pcmBuf, pcmCount, take)
                        pcmCount += take
                    }
                    if (streamSession != null && samplesRead > 0) {
                        partialChannel.trySend(activeShorts.copyOf(samplesRead))
                    }

                    val vadRes = acousticVad.processFrame(activeShorts, samplesRead)
                    if (vadRes.rawRms == 0f) zeroFrames++ else zeroFrames = 0
                    smoothed = smoothed * 0.55f + vadRes.normalizedRms * 0.45f
                    publishMicAmplitude(smoothed)

                    val secs = acousticVad.elapsedMs / 1000
                    if ((vadRes.event == SolAcousticVad.VadEvent.SPEECH_START || vadRes.isSpeech) && !sawSpeech) {
                        sawSpeech = true
                        speechStartFrame = acousticVad.speechStartFrame.coerceAtLeast(0)
                    }
                    if (sawSpeech) heardSpeechInTurn = true
                    if (secs != lastSecs || (sawSpeech && !announcedSpeech)) {
                        val hasPartial = latestPartialText.get().isNotEmpty()
                        val prompt = if (sawSpeech && !hasPartial) "On-device live listening · sends after a pause, tap to send now" else null
                        announcedSpeech = announcedSpeech || sawSpeech
                        lastSecs = secs
                        _state.update {
                            it.copy(recordingSeconds = secs, statusPrompt = prompt ?: it.statusPrompt)
                        }
                    }
                    if (commitRequested) {
                        manual = true
                        break
                    }
                    if (vadRes.endpointCommitted && sawSpeech) {
                        committedByVad = true
                        break
                    }
                    if (acousticVad.elapsedMs >= MAX_RECORD_MS) break
                    if (!sawSpeech && acousticVad.elapsedMs >= NO_SPEECH_TIMEOUT_MS) break
                    if (!sawSpeech && zeroFrames >= 150) throw MicUnavailableException("No sound from microphone")
                }

                runCatching { ns?.release() }
                ns = null
                runCatching { agc?.release() }
                agc = null
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                recorder = null
                if (focusAcquired) {
                    focusAcquired = false
                    runCatching { audioRouter.release() }
                }
                if (!isActive || token != runToken.get()) return@launch

                if ((sawSpeech || manual) && pcmCount > 0) {
                    val startSample = if (sawSpeech) (speechStartFrame - PRE_ROLL_FRAMES).coerceAtLeast(0) * FRAME_SAMPLES else 0
                    val trailingDrop = if (committedByVad) ((acousticVad.trailingSilenceMs - 260) / FRAME_MS).coerceAtLeast(0) * FRAME_SAMPLES else 0
                    val endSample = (pcmCount - trailingDrop).coerceAtLeast(startSample)
                    capturedShorts = pcmBuf.copyOfRange(startSample.coerceAtMost(pcmCount), endSample.coerceAtMost(pcmCount))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                micError = t
            } finally {
                partialChannel.close()
                partialJob?.cancel()
                runCatching { streamSession?.close() }
                runCatching { ns?.release() }
                runCatching { agc?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                if (focusAcquired) {
                    focusAcquired = false
                    runCatching { audioRouter.release() }
                }
                if (token == runToken.get()) {
                    publishMicAmplitude(0f, force = true)
                    _state.update { it.copy(micAmplitude = 0f, canCommitRecording = false) }
                }
            }
            if (token != runToken.get()) return@launch

            if (micError != null) {
                runCatching { audioRouter.release() }
                Log.w(TAG, "On-device SenseVoice Pro mic failed: ${micError.message}")
                fallbackFrom(SolVoiceTier.LOCAL_NEURAL_ASR, continuous, SolVoiceTiers.Failure.MIC_UNAVAILABLE, micError.message.orEmpty())
                return@launch
            }
            val audioShorts = capturedShorts
            if (audioShorts == null || audioShorts.size < FRAME_SAMPLES * MIN_SPEECH_FRAMES) {
                onNoSpeech(continuous, token)
                return@launch
            }

            _state.update {
                it.copy(phase = VoicePhase.CONNECTING, statusPrompt = "On-device SenseVoice transcribing…", recordingSeconds = 0, canCommitRecording = false)
            }
            warmJob.join()
            if (token != runToken.get()) return@launch

            // Full-context ITN pass via Supercharged SenseVoice-Small Pro (with Hotwords + Real-Time Emotion -> 3D Pet Empathy Sync)
            val decoded = runCatching { localNeuralAsr.transcribePcm16(audioShorts) }.getOrDefault("")
            if (token != runToken.get()) return@launch

            val partialFallback = latestPartialText.get()
            if (decoded.isBlank() && partialFallback.isBlank() && !localNeuralAsr.isOnDeviceProLoaded) {
                Log.w(TAG, "On-device SenseVoice Pro session unavailable -> cascading to fallback tier")
                fallbackFrom(SolVoiceTier.LOCAL_NEURAL_ASR, continuous, SolVoiceTiers.Failure.RECOGNIZER_ERROR, "On-device model failed to load")
                return@launch
            }

            val spoken = normalizeVoiceUtterance(decoded.ifBlank { partialFallback })
            val msSinceTts = (SystemClock.elapsedRealtime() - lastTtsEndedAtMs).coerceAtLeast(0L)
            if (spoken.isEmpty() || isLikelyTtsEcho(spoken, lastSpokenAiText, msSinceTts)) {
                onNoSpeech(continuous, token)
            } else {
                handleRecognizedUtterance(spoken, token)
            }
        }
    }

    /** Commits the current in-progress voice recording immediately (for Live Voice UI's "立即执行" button). */
    fun commitCurrentRecording() {
        val cur = _state.value
        if (!cur.active || !cur.canCommitRecording) return
        commitRecording()
    }

    private fun commitRecording() {
        when (currentTier) {
            SolVoiceTier.CLOUD_ASR, SolVoiceTier.LOCAL_NEURAL_ASR -> {
                commitRequested = true
                _state.update { it.copy(canCommitRecording = false, statusPrompt = "Sending…") }
            }
            SolVoiceTier.SYSTEM_RECOGNIZER -> {
                tier3TimerJob?.cancel()
                tier3TimerJob = null
                _state.update { it.copy(canCommitRecording = false, statusPrompt = "Transcribing precisely…") }
                mainHandler.post { runCatching { fallbackRecognizer?.stopListening() } }
            }
            else -> stop()
        }
    }

    private fun onNoSpeech(continuous: Boolean, token: Int) {
        if (token != runToken.get()) return
        silentTurns++
        if (continuous && silentTurns <= MAX_SILENT_REARMS) {
            _state.update { it.copy(statusPrompt = "Didn't catch that, please say it again") }
            rearmListening(immediate = false)
        } else {
            mainHandler.post { if (token == runToken.get()) enterIdle("No sound heard · tap the orb to speak again") }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Shared post-transcription routing (Tiers 2 & 3)
    // ---------------------------------------------------------------------------------------------

    private fun handleRecognizedUtterance(spoken: String, token: Int) {
        if (token != runToken.get()) return
        silentTurns = 0
        tier3TimerJob?.cancel()
        tier3TimerJob = null
        publishMicAmplitude(0f, force = true)
        _state.update {
            it.copy(
                phase = VoicePhase.EXECUTING,
                lastUserText = spoken,
                partialUserText = "",
                micAmplitude = 0f,
                canCommitRecording = false,
                recordingSeconds = 0,
                liveAiText = "",
                statusPrompt = "Recognized: ${spoken.take(20)}",
            )
        }
        mainHandler.post { dispatchUtterance(spoken, token) }
    }

    private fun dispatchUtterance(spoken: String, token: Int) {
        if (token != runToken.get()) return
        // Handle pending background task approvals ("yes / no") and voice answers first!
        val approvalOrAnswerReply = runCatching {
            app.backgroundTasks.tryHandleVoiceResponse(spoken)
        }.getOrNull()
        if (!approvalOrAnswerReply.isNullOrBlank()) {
            _state.update {
                it.copy(
                    liveAiText = approvalOrAnswerReply,
                    statusPrompt = approvalOrAnswerReply.take(36),
                    engineTag = "Background voice task approval / answer",
                )
            }
            speakThenContinue(approvalOrAnswerReply, token)
            return
        }

        val liveTurn = app.session.liveTurn.value
        val taskRunning = liveTurn?.active == true && liveTurn.conversational != true

        // 0. Ultra-fast <30ms Built-In On-Device Instant Voice Brain + Zero-Token Utils (0 cloud API calls!)
        // SOLOMON FORK (2026-11-29): StarPet command hook removed with the deleted pet module.
        if (!taskRunning) {
            val zeroTokUtility = runCatching {
                app.superHub.tryQuickCaptureNote(spoken) ?: app.tokenSaver.tryZeroTokenAnswer(spoken)
            }.getOrNull()
            if (!zeroTokUtility.isNullOrBlank()) {
                _state.update { it.copy(liveAiText = zeroTokUtility, engineTag = "Zero-token local instant answer") }
                speakThenContinue(zeroTokUtility, token)
                return
            }
            val local = SolOnDeviceVoiceBrain.tryHandleInstantLocal(
                app = app,
                rawUtterance = spoken,
                allowDeviceControl = !chatOnlyMode,
            )
            if (local.handled && local.replyText.isNotBlank()) {
                app.tokenSaver.recordExternalZeroTokenSave(840L)
                _state.update { it.copy(liveAiText = local.replyText, engineTag = "Built-in on-device realtime voice · no API setup") }
                speakThenContinue(local.replyText, token)
                return
            }
        }

        val route = if (chatOnlyMode && !taskRunning) {
            UtteranceRoute.CHAT
        } else {
            classifyUtterance(spoken, taskRunning, onTaskScreen = hasActiveAppTaskContext())
        }
        when (route) {
            UtteranceRoute.STOP_TASK -> {
                app.session.stopCurrent()
                pendingSpokenTurnId = null
                speakThenContinue("OK, stopped.", token)
            }
            UtteranceRoute.STEER_TASK -> {
                app.session.steerCurrent(spoken, laneAlias = SolMeshClient.DEFAULT_MODEL)
                pendingSpokenTurnId = liveTurn?.id ?: pendingSpokenTurnId
                _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "Steering live: ${spoken.take(18)}") }
            }
            UtteranceRoute.DEVICE_TASK -> {
                val hasCloud = runCatching { app.hasConfiguredModelApi() }.getOrDefault(false)
                if (hasCloud) {
                    submitVoiceTask(spoken)
                } else {
                    val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = true)
                    _state.update { it.copy(liveAiText = localReply, engineTag = "Built-in on-device realtime voice · no API setup") }
                    speakThenContinue(localReply, token)
                }
            }
            UtteranceRoute.CHAT -> answerConversationally(spoken, token)
            UtteranceRoute.IGNORE -> onNoSpeech(_state.value.continuousDuplex, token)
        }
    }

    private fun submitVoiceTask(spoken: String) {
        _state.update {
            it.copy(
                phase = VoicePhase.EXECUTING,
                statusPrompt = "Got it, working on it in parallel…",
            )
        }
        app.session.submitIntent(
            text = spoken,
            laneAlias = SolMeshClient.DEFAULT_MODEL,
            // Verified outcome is spoken by this engine (SolVoiceTts) so it is always audible and the mic
            // re-opens only afterwards; avoids SolVoiceSpeaker's auto-speak gate and double speech.
            speakReply = false,
            onTurnAssigned = { turnId -> pendingSpokenTurnId = turnId },
        )
    }

    private fun answerConversationally(spoken: String, token: Int) {
        // Built-in Compact On-Device Voice Mode: if NO cloud API key is configured,
        // respond IMMEDIATELY locally via SolOnDeviceVoiceBrain + Android built-in TextToSpeech!
        val hasCloudModel = runCatching { app.hasConfiguredModelApi() }.getOrDefault(false)
        if (!hasCloudModel) {
            val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = !chatOnlyMode)
            _state.update { it.copy(liveAiText = localReply, engineTag = "System voice · no API setup") }
            speakThenContinue(localReply, token)
            return
        }

        _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "Sol is thinking…") }
        // Stream sentence-by-sentence directly into Android built-in TextToSpeech (QUEUE_ADD) or optional Cloud TTS
        // as tokens arrive from the LLM -> < 200ms first-sentence latency!
        val useStreamingTts = true
        val clauseLock = Any()
        val clauseBuf = StringBuilder()
        val fullLive = StringBuilder()
        val streamGen = AtomicInteger(0)
        var streamHandle: SolVoiceTts.StreamHandle? = null
        var streamedAnyClause = false

        fun abortActiveStream() {
            streamGen.incrementAndGet()
            val activeHandle = synchronized(clauseLock) { streamHandle.also { streamHandle = null } }
            if (activeHandle != null) {
                activeHandle.finish()
                tts.stop()
            }
        }

        fun ensureStreamStarted() {
            if (streamHandle != null) return
            publishMicAmplitude(0f, force = true)
            _state.update {
                it.copy(
                    phase = VoicePhase.SPEAKING,
                    statusPrompt = "Sol is answering · tap the orb to interrupt",
                    micAmplitude = 0f,
                )
            }
            ttsPulseJob?.cancel()
            ttsPulseJob = scope.launch {
                var t = 0f
                while (isActive && token == runToken.get() && _state.value.phase == VoicePhase.SPEAKING) {
                    t += 0.35f
                    val amp = 0.35f + 0.3f * ((sin(t) + 1f) * 0.5f) + 0.15f * ((sin(t * 2.3f) + 1f) * 0.5f)
                    publishAiAmplitude(amp)
                    delay(33L)
                }
                if (token == runToken.get()) publishAiAmplitude(0f, force = true)
            }
            val myStreamGen = streamGen.incrementAndGet()
            streamHandle = tts.startStreamingSession {
                if (streamGen.get() != myStreamGen) return@startStreamingSession
                lastTtsEndedAtMs = SystemClock.elapsedRealtime()
                ttsPulseJob?.cancel()
                publishAiAmplitude(0f, force = true)
                if (token == runToken.get()) afterTurnFinished(token, postTts = true)
            }
        }

        val started = runCatching {
            app.session.converse(
                text = spoken,
                speakReply = false,
                voiceMode = true,
                onToken = if (!useStreamingTts) null else { chunk ->
                    if (token != runToken.get()) return@converse
                    synchronized(clauseLock) {
                        fullLive.append(chunk)
                        clauseBuf.append(chunk)
                        val livePreview = fullLive.toString().take(260)
                        _state.update { it.copy(liveAiText = livePreview) }
                        while (true) {
                            val cutIdx = findStreamingClauseBoundary(clauseBuf, isFirstClause = !streamedAnyClause)
                            if (cutIdx < 0) break
                            val piece = clauseBuf.substring(0, cutIdx + 1).trim()
                            clauseBuf.delete(0, cutIdx + 1)
                            if (piece.length >= 2) {
                                ensureStreamStarted()
                                if (streamHandle?.enqueue(piece) == true) streamedAnyClause = true
                            }
                        }
                    }
                },
            ) { reply, error ->
                if (token != runToken.get()) {
                    streamGen.incrementAndGet()
                    synchronized(clauseLock) { streamHandle }?.finish()
                    return@converse
                }
                when {
                    error == null -> {
                        lastSpokenAiText = sanitizeForSpeech(reply, 400)
                        synchronized(chatHistory) {
                            chatHistory.addLast(SolMeshClient.ChatMessage(role = "user", content = spoken))
                            chatHistory.addLast(SolMeshClient.ChatMessage(role = "assistant", content = reply.take(600)))
                            while (chatHistory.size > MAX_CHAT_HISTORY) chatHistory.removeFirst()
                        }
                        val (activeHandle, tail, hadStreamed) = synchronized(clauseLock) {
                            val t = clauseBuf.toString().trim()
                            clauseBuf.clear()
                            Triple(streamHandle, t, streamedAnyClause)
                        }
                        if (useStreamingTts && activeHandle != null) {
                            val enqueuedTail = tail.isNotEmpty() && activeHandle.enqueue(tail)
                            if (!hadStreamed && !enqueuedTail) {
                                abortActiveStream()
                                speakThenContinue(reply, token)
                            } else {
                                activeHandle.finish()
                            }
                        } else {
                            speakThenContinue(reply, token)
                        }
                    }
                    error == SolMeshClient.MISSING_API_KEY_MESSAGE -> {
                        abortActiveStream()
                        val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = !chatOnlyMode)
                        _state.update { it.copy(liveAiText = localReply, engineTag = "Built-in on-device realtime voice · no API setup") }
                        speakThenContinue(localReply, token)
                    }
                    else -> {
                        abortActiveStream()
                        val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = !chatOnlyMode)
                        _state.update { it.copy(liveAiText = localReply, engineTag = "Built-in on-device realtime voice · offline mode") }
                        speakThenContinue(localReply, token)
                    }
                }
            }
        }.isSuccess
        if (!started) {
            abortActiveStream()
            answerViaMeshDirect(spoken, token)
        }
    }

    private fun findStreamingClauseBoundary(buf: StringBuilder, isFirstClause: Boolean = false): Int {
        val softMin = if (isFirstClause) 3 else 7
        val maxLen = if (isFirstClause) 10 else 22
        for (i in 0 until buf.length) {
            val ch = buf[i]
            val hard = ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '\n'
            val soft = (ch == '，' || ch == ',' || ch == '；' || ch == ';' || ch == '：' || ch == ':') && i >= softMin
            if (hard || soft || i >= maxLen) return i
        }
        return -1
    }

    /** Fallback when the session hub can't start a chat turn: direct streamed mesh completion straight into TTS. */
    private fun answerViaMeshDirect(spoken: String, token: Int) {
        chatJob?.cancel()
        chatJob = scope.launch(Dispatchers.IO) {
            val history = synchronized(chatHistory) { chatHistory.toList().takeLast(4) }
            val streamed = StringBuilder()
            val clauseLock = Any()
            val clauseBuf = StringBuilder()
            val useStreamingTts = true
            val streamGen = AtomicInteger(0)
            var streamHandle: SolVoiceTts.StreamHandle? = null
            var streamedAnyClause = false

            fun abortDirectStream() {
                streamGen.incrementAndGet()
                val activeHandle = synchronized(clauseLock) { streamHandle.also { streamHandle = null } }
                if (activeHandle != null) {
                    activeHandle.finish()
                    tts.stop()
                }
            }

            fun ensureDirectStreamStarted() {
                if (streamHandle != null) return
                publishMicAmplitude(0f, force = true)
                _state.update {
                    it.copy(
                        phase = VoicePhase.SPEAKING,
                        statusPrompt = "Sol is answering · tap the orb to interrupt",
                        micAmplitude = 0f,
                    )
                }
                val myStreamGen = streamGen.incrementAndGet()
                streamHandle = tts.startStreamingSession {
                    if (streamGen.get() != myStreamGen) return@startStreamingSession
                    lastTtsEndedAtMs = SystemClock.elapsedRealtime()
                    publishAiAmplitude(0f, force = true)
                    if (token == runToken.get()) afterTurnFinished(token, postTts = true)
                }
            }

            val reply = runCatching {
                withTimeoutOrNull(CHAT_TIMEOUT_MS) {
                    app.mesh.quickChat(
                        systemPrompt = VOICE_CHAT_SYSTEM_PROMPT,
                        userText = spoken,
                        history = history,
                        onToken = { tok ->
                            if (token != runToken.get()) return@quickChat
                            synchronized(clauseLock) {
                                streamed.append(tok)
                                _state.update { it.copy(liveAiText = streamed.toString().take(260)) }
                                if (useStreamingTts) {
                                    clauseBuf.append(tok)
                                    while (true) {
                                        val cut = findStreamingClauseBoundary(clauseBuf, isFirstClause = !streamedAnyClause)
                                        if (cut < 0) break
                                        val piece = clauseBuf.substring(0, cut + 1).trim()
                                        clauseBuf.delete(0, cut + 1)
                                        if (piece.length >= 2) {
                                            ensureDirectStreamStarted()
                                            if (streamHandle?.enqueue(piece) == true) streamedAnyClause = true
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
            }.getOrNull()?.trim().orEmpty().ifEmpty { streamed.toString().trim() }
            if (token != runToken.get()) {
                streamGen.incrementAndGet()
                synchronized(clauseLock) { streamHandle }?.finish()
                return@launch
            }
            if (reply.isEmpty()) {
                abortDirectStream()
                mainHandler.post { if (token == runToken.get()) submitVoiceTask(spoken) }
                return@launch
            }
            val (activeHandle, tail, hadStreamed) = synchronized(clauseLock) {
                val t = clauseBuf.toString().trim()
                clauseBuf.clear()
                Triple(streamHandle, t, streamedAnyClause)
            }
            if (useStreamingTts && activeHandle != null) {
                val enq = tail.isNotEmpty() && activeHandle.enqueue(tail)
                if (!hadStreamed && !enq) {
                    abortDirectStream()
                    speakThenContinue(reply, token)
                } else {
                    activeHandle.finish()
                }
            } else {
                speakThenContinue(reply, token)
            }
        }
    }

    /** Speaks [text] on the loudspeaker, then re-opens the mic (continuous) or goes idle. */
    private fun speakThenContinue(text: String, token: Int) {
        if (token != runToken.get()) return
        val clean = sanitizeForSpeech(text, 400)
        lastSpokenAiText = clean
        publishMicAmplitude(0f, force = true)
        _state.update {
            it.copy(
                phase = VoicePhase.SPEAKING,
                liveAiText = clean.take(260),
                statusPrompt = "Sol is answering · tap the orb to interrupt",
                micAmplitude = 0f,
            )
        }
        ttsPulseJob?.cancel()
        ttsPulseJob = scope.launch {
            var t = 0f
            while (isActive && token == runToken.get() && _state.value.phase == VoicePhase.SPEAKING) {
                t += 0.35f
                val amp = 0.35f + 0.3f * ((sin(t) + 1f) * 0.5f) + 0.15f * ((sin(t * 2.3f) + 1f) * 0.5f)
                publishAiAmplitude(amp)
                delay(33L)
            }
            if (token == runToken.get()) publishAiAmplitude(0f, force = true)
        }
        tts.speak(clean) {
            lastTtsEndedAtMs = SystemClock.elapsedRealtime()
            ttsPulseJob?.cancel()
            publishAiAmplitude(0f, force = true)
            if (token == runToken.get()) afterTurnFinished(token, postTts = true)
        }
    }

    /** End of a Tier-2/3/4 turn: re-open the mic in continuous mode (after echo gate), or idle. */
    private fun afterTurnFinished(token: Int, postTts: Boolean = false) {
        if (token != runToken.get()) return
        val st = _state.value
        if (!st.active) return
        if (app.session.liveTurn.value?.active == true) {
            _state.update { it.copy(phase = VoicePhase.EXECUTING, aiAmplitude = 0f, statusPrompt = "Working for you · tap the orb to steer by voice") }
            return
        }
        if (st.continuousDuplex) rearmListening(immediate = false, postTts = postTts)
        else enterIdle("Speak your command")
    }

    private fun rearmListening(immediate: Boolean, postTts: Boolean = false) {
        val tier = currentTier ?: return
        val continuous = _state.value.continuousDuplex || immediate
        val token = runToken.incrementAndGet()
        rearmJob?.cancel()
        voiceJob?.cancel()
        voiceJob = null
        publishAiAmplitude(0f, force = true)
        val delayMs = when {
            immediate -> BARGE_IN_REARM_MS
            postTts -> POST_TTS_MIC_GATE_MS
            else -> REARM_DELAY_MS
        }
        rearmJob = scope.launch {
            delay(delayMs)
            if (!isActive || token != runToken.get()) return@launch
            mainHandler.post {
                if (token != runToken.get()) return@post
                sessionStartedAtMs = SystemClock.elapsedRealtime()
                when (tier) {
                    SolVoiceTier.CLOUD_ASR -> {
                        val target = cloudTarget ?: resolveCloudAsrTarget()
                        if (target != null) startCloudAsrTurn(target, continuous) else startSystemRecognizer(continuous)
                    }
                    SolVoiceTier.LOCAL_NEURAL_ASR -> startLocalNeuralAsr(continuous)
                    SolVoiceTier.SYSTEM_RECOGNIZER -> startSystemRecognizer(continuous)
                    SolVoiceTier.REALTIME_S2S -> _state.update { it.copy(phase = VoicePhase.LISTENING, statusPrompt = "Listening…") }
                }
            }
        }
    }

    private fun observeCompletedTasksForVoiceReport() {
        taskReportJob?.cancel()
        taskReportJob = scope.launch {
            // Live status while a phone task executes.
            launch {
                app.session.liveTurn.collect { turn ->
                    if (turn == null || !turn.active || turn.conversational) return@collect
                    lastActiveTurnId = turn.id
                    val st = _state.value
                    val overridable = st.phase == VoicePhase.EXECUTING
                    if (st.active && overridable) {
                        _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = turn.statusHint.ifBlank { "Working for you…" }.take(28)) }
                    }
                }
            }
            // Exactly-once terminal outcome of every task turn -> spoken read-back / actionable error.
            app.session.turnOutcomes.collect { outcome ->
                if (outcome.conversational) return@collect // chat replies are spoken via converse(onFinished)
                val st = _state.value
                // Our own voice task, or any task that ran while the voice session was waiting on it
                // (e.g. a steering correction that spawned a fresh turn id).
                val ours = outcome.turnId == pendingSpokenTurnId ||
                    (outcome.turnId == lastActiveTurnId && st.active && st.phase == VoicePhase.EXECUTING)
                if (!ours) return@collect
                pendingSpokenTurnId = null
                if (outcome.needsApiKeyConfig) {
                    mainHandler.post {
                        showVoiceError("Please configure an API key first to run tasks", outcome.error ?: SolMeshClient.MISSING_API_KEY_MESSAGE, needsApiKeyConfig = true)
                    }
                    return@collect
                }
                val text = outcome.reply.ifBlank { outcome.error.orEmpty() }
                mainHandler.post { speakTaskOutcome(text, verified = outcome.verified) }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tier 3 — System recognizers (on-device -> system/OEM -> locale cascade -> foreground-guarded sheet)
    // ---------------------------------------------------------------------------------------------

    private fun availableRecognizers(): List<RecognizerKind> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(app) }.getOrDefault(false)
        ) add(RecognizerKind.ON_DEVICE)
        if (runCatching { SpeechRecognizer.isRecognitionAvailable(app) }.getOrDefault(false)) add(RecognizerKind.SYSTEM)
    }

    private fun startSystemRecognizer(continuous: Boolean) {
        val kinds = availableRecognizers()
        val locales = SolVoiceTiers.recognizerLocaleCascade()
        mainHandler.post { startRecognizerAttempt(kinds, 0, locales, 0, continuous, retriedBusy = false) }
    }

    private fun startTier3Timer(token: Int) {
        tier3TimerJob?.cancel()
        _state.update { it.copy(recordingSeconds = 0) }
        tier3TimerJob = scope.launch {
            var secs = 0
            while (isActive && token == runToken.get() && _state.value.phase == VoicePhase.LISTENING && currentTier == SolVoiceTier.SYSTEM_RECOGNIZER) {
                delay(1_000L)
                if (token != runToken.get() || _state.value.phase != VoicePhase.LISTENING) break
                secs += 1
                _state.update { it.copy(recordingSeconds = secs) }
            }
        }
    }

    private fun startRecognizerAttempt(
        kinds: List<RecognizerKind>,
        kindIndex: Int,
        locales: List<String?>,
        localeIndex: Int,
        continuous: Boolean,
        retriedBusy: Boolean,
    ) {
        val token = runToken.incrementAndGet()
        currentTier = SolVoiceTier.SYSTEM_RECOGNIZER
        destroyRecognizer()
        val kind = kinds.getOrNull(kindIndex)
        if (kind == null) {
            requestVoiceSheetOrFail(continuous, token)
            return
        }
        val sr = runCatching {
            if (kind == RecognizerKind.ON_DEVICE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
            } else {
                SpeechRecognizer.createSpeechRecognizer(app)
            }
        }.getOrNull()
        if (sr == null) {
            startRecognizerAttempt(kinds, kindIndex + 1, locales, 0, continuous, retriedBusy = false)
            return
        }
        fallbackRecognizer = sr
        val localeTag = locales.getOrNull(localeIndex)
        _state.update {
            it.copy(
                phase = VoicePhase.LISTENING,
                active = true,
                continuousDuplex = continuous,
                micAmplitude = 0f,
                aiAmplitude = 0f,
                partialUserText = "",
                statusPrompt = if (it.statusPrompt.startsWith("Switched")) "${it.statusPrompt} · please speak" else "Listening…",
                engineTag = if (kind == RecognizerKind.ON_DEVICE) "On-device speech recognition" else "System speech recognition",
                errorMessage = null,
                needsApiKeyConfig = false,
                canCommitRecording = true,
                recordingSeconds = 0,
                tier = SolVoiceTier.SYSTEM_RECOGNIZER.level,
                systemVoiceSheetRequest = 0L,
            )
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (token == runToken.get()) {
                    _state.update { it.copy(phase = VoicePhase.LISTENING, active = true) }
                    startTier3Timer(token)
                }
            }
            override fun onBeginningOfSpeech() {
                if (token == runToken.get()) _state.update { it.copy(statusPrompt = "Listening · pause briefly when done") }
            }
            override fun onRmsChanged(rmsdB: Float) {
                if (token != runToken.get()) return
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                publishMicAmplitude(_micAmplitude.value * 0.5f + norm * 0.5f)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (token == runToken.get()) {
                    tier3TimerJob?.cancel()
                    tier3TimerJob = null
                    publishMicAmplitude(0f, force = true)
                    _state.update { it.copy(micAmplitude = 0f, canCommitRecording = false, statusPrompt = "Transcribing precisely…") }
                }
            }
            override fun onError(error: Int) {
                if (token != runToken.get()) return
                tier3TimerJob?.cancel()
                tier3TimerJob = null
                destroyRecognizer()
                Log.w(TAG, "SpeechRecognizer($kind, locale=${localeTag ?: "default"}) error $error")
                when {
                    SolVoiceTiers.isBenignRecognizerError(error) -> onNoSpeech(continuous, token)
                    SolVoiceTiers.isLocaleRecognizerError(error) && localeIndex + 1 < locales.size ->
                        startRecognizerAttempt(kinds, kindIndex, locales, localeIndex + 1, continuous, retriedBusy = false)
                    (error == 8 || error == 5) && !retriedBusy -> mainHandler.postDelayed({
                        if (token == runToken.get()) {
                            startRecognizerAttempt(kinds, kindIndex, locales, localeIndex, continuous, retriedBusy = true)
                        }
                    }, 350L)
                    kindIndex + 1 < kinds.size ->
                        startRecognizerAttempt(kinds, kindIndex + 1, locales, 0, continuous, retriedBusy = false)
                    else -> {
                        lastCascadeFailure = SolVoiceTiers.Failure.RECOGNIZER_ERROR
                        lastCascadeDetail = SolVoiceTiers.describeRecognizerError(error)
                        requestVoiceSheetOrFail(continuous, token)
                    }
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (token != runToken.get()) return
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (partial.isNotEmpty()) _state.update { it.copy(partialUserText = partial, statusPrompt = "Recognizing: ${partial.take(24)}") }
            }
            override fun onResults(results: Bundle?) {
                if (token != runToken.get()) return
                tier3TimerJob?.cancel()
                tier3TimerJob = null
                val raw = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?: _state.value.partialUserText
                destroyRecognizer()
                val rawText = raw.orEmpty()
                val boosted = runCatching {
                    SolAsrHotwordCorrector.correct(text = rawText, context = app)
                }.getOrDefault(rawText)
                val spoken = normalizeVoiceUtterance(boosted)
                if (spoken.isEmpty()) onNoSpeech(continuous, token) else handleRecognizedUtterance(spoken, token)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val req = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if (localeTag != null) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            }
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_300L)
        }
        runCatching {
            sr.startListening(req)
            startTier3Timer(token)
        }.onFailure {
            Log.w(TAG, "startListening($kind) failed: ${it.message}")
            if (token == runToken.get()) startRecognizerAttempt(kinds, kindIndex + 1, locales, 0, continuous, retriedBusy = false)
        }
    }

    private fun requestVoiceSheetOrFail(continuous: Boolean, expectedToken: Int) {
        if (expectedToken != runToken.get()) return
        val inForeground = runCatching { app.session.appInForeground.value }.getOrDefault(false)
        val active = _state.value.active
        val elapsedMs = SystemClock.elapsedRealtime() - sessionStartedAtMs
        if (!active || !inForeground) {
            Log.i(TAG, "Suppressed delayed voice sheet (active=$active, inForeground=$inForeground)")
            enterIdle("Speak your command")
            return
        }
        if (SolVoiceTiers.canAutoLaunchVoiceSheet(active, inForeground, elapsedMs) && canResolveVoiceSheet(null)) {
            runToken.incrementAndGet()
            tier3TimerJob?.cancel()
            tier3TimerJob = null
            currentTier = SolVoiceTier.SYSTEM_RECOGNIZER
            _state.update {
                it.copy(
                    phase = VoicePhase.LISTENING,
                    active = true,
                    continuousDuplex = continuous,
                    tier = SolVoiceTier.SYSTEM_RECOGNIZER.level,
                    canCommitRecording = false,
                    recordingSeconds = 0,
                    engineTag = "System voice input",
                    statusPrompt = "Opening system voice input…",
                    systemVoiceSheetRequest = SystemClock.elapsedRealtimeNanos(),
                )
            }
        } else {
            showCascadeError(lastCascadeFailure ?: SolVoiceTiers.Failure.NO_RECOGNIZER, lastCascadeDetail)
        }
    }

    private fun canResolveVoiceSheet(intent: Intent?): Boolean {
        val i = intent ?: Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        return runCatching { app.packageManager.queryIntentActivities(i, 0).isNotEmpty() }.getOrDefault(false)
    }

    private fun destroyRecognizer() {
        tier3TimerJob?.cancel()
        tier3TimerJob = null
        val sr = fallbackRecognizer ?: return
        fallbackRecognizer = null
        val kill = {
            runCatching { sr.cancel() }
            runCatching { sr.destroy() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) kill() else mainHandler.post { kill() }
    }

    // ---------------------------------------------------------------------------------------------
    // Audio helpers
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun openRecorder(sampleRate: Int, minBytes: Int, sources: List<Int>): AudioRecord {
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val size = if (minBuf > 0) minBuf.coerceAtLeast(minBytes) else minBytes
        var lastError: Throwable? = null
        val preferredInput = findPreferredHeadsetInput()
        for (source in sources) {
            val rec = runCatching {
                AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
            }.onFailure { lastError = it }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                if (preferredInput != null) {
                    runCatching { rec.setPreferredDevice(preferredInput) }
                }
                return rec
            }
            Log.w(TAG, "AudioRecord source $source uninitialized, trying next")
            runCatching { rec.release() }
        }
        throw MicUnavailableException("Microphone init failed${lastError?.message?.let { ": $it" }.orEmpty()}")
    }

    private fun findPreferredHeadsetInput(): AudioDeviceInfo? {
        val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull() ?: return null
        val inputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_INPUTS) }.getOrNull() ?: return null
        val priority = intArrayOf(
            26, // AudioDeviceInfo.TYPE_BLE_HEADSET (API 31+)
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        for (type in priority) {
            inputs.firstOrNull { it.type == type }?.let { return it }
        }
        return null
    }

    private fun cloudSynthesize(text: String): ByteArray? {
        val dedicated = asrPrefs.state.value
        val candidates = buildList {
            if (dedicated.configured) add(dedicated.baseUrl to dedicated.apiKey)
            val key = app.settings.customApiKey.value
            if (key.isNotBlank()) add(app.settings.customApiBaseUrl.value to key)
        }
        for ((base, key) in candidates) {
            asrClient.synthesizePcm24k(text, base, key)?.let { return it }
        }
        return null
    }

    private class MicUnavailableException(message: String) : IllegalStateException(message)

    enum class UtteranceRoute { STOP_TASK, STEER_TASK, DEVICE_TASK, CHAT, IGNORE }

    companion object {
        private const val TAG = "SolLiveVoice"

        // SOLOMON FORK (2026-11-29): was VolcRealtimeProtocol.INPUT_RATE from the deleted calls
        // module; 16 kHz mono PCM, per this file's own FRAME_BYTES comment (16000*2*20/1000 = 640).
        private const val ASR_INPUT_RATE_HZ = 16000
        private const val FRAME_MS = 20
        private const val FRAME_BYTES = ASR_INPUT_RATE_HZ * 2 * FRAME_MS / 1000 // 640
        private const val FRAME_SAMPLES = FRAME_BYTES / 2 // 320
        private const val SILENCE_COMMIT_MS = 900
        private const val LIVE_VAD_MIN_SILENCE_SEC = 0.45f
        private const val PRE_ROLL_FRAMES = 15 // 300 ms before detected speech onset
        private const val MIN_SPEECH_FRAMES = 10 // 200 ms
        private const val MAX_RECORD_MS = 45_000
        private const val MAX_RECORD_SAMPLES = ASR_INPUT_RATE_HZ * (MAX_RECORD_MS / 1000)
        private const val NO_SPEECH_TIMEOUT_MS = 12_000
        private const val MAX_SILENT_REARMS = 5
        private const val REARM_DELAY_MS = 60L
        private const val BARGE_IN_REARM_MS = 60L
        private const val POST_TTS_MIC_GATE_MS = 120L
        private const val TTS_ECHO_WINDOW_MS = 1_500L
        private const val PREWARM_DELAY_MS = 350L
        private const val PARTIAL_PROMOTE_MS = 2_400L
        private const val SPEECH_END_GRACE_MS = 650L
        private const val CHAT_TIMEOUT_MS = 25_000L
        private const val MAX_CHAT_HISTORY = 8
        private const val AMPLITUDE_STATE_INTERVAL_MS = 66L // ~15 Hz state updates; Canvas uses dedicated 50Hz/30Hz flows

        private const val REALTIME_VOICE_SYSTEM_PROMPT =
            "You are Sol Next, the user's full-duplex realtime voice AI action companion. Style: crisp, minimal, natural." +
                "If the user only says half a prompt (for example \"open TikTok\", \"open the store for me\", \"um…\"), listen patiently until they say the follow-up action." +
                "When the user asks you to operate the phone, open an app, find products or sellers in an app, search, tap or swipe, check battery or storage, send a message, set an alarm, make a call, translate the screen, or play a game, or gives a follow-up order on the task screen, " +
                "Reply with a minimal 4-8 word confirmation (for example \"On it, looking now\", \"Got it, opening\", \"Understood, handling it\"), never wordy, never lecturing, never repeating the order; the Sol Next action engine runs the operation and reports a short result; " +
                "Only for pure chat or knowledge questions, answer in 1-2 short natural sentences."

        internal const val VOICE_CHAT_SYSTEM_PROMPT =
            "You are Sol Next, the user's voice AI companion. Your replies are read aloud. Answer in natural spoken English, " +
                "Short and warm (usually 1-2 sentences, under 60 words). No Markdown, lists, emoji, code, or links." +
                "If the user's question needs a phone operation, briefly tell them you can do it for them."

        private val STOP_VOICE_REGEX = Regex("""^(?:停|停下|停止|别点了|先别动|取消任务|中止|暂停|别弄了|不用了)[。！!，,]?$""")

        /** Explicit user commands asking Sol to act on the phone (overrides casual-question detection). */
        private val EXPLICIT_ACTION_REQUEST_REGEX = Regex(
            """(?:(?:帮我|请帮我|给我|替我|现在|立刻|马上|顺便|再去|接着|然后|继续)(?:打开|启动|进入|切到|切换|关闭|关掉|开启|查|看|搜|找|买|下单|加购|收藏|比价|筛选|排序|发|回复|打|拨|点|选|翻|滑|返回|设|定|调|截|翻译|玩|代打|推图|刷本|清|导航|自动战斗|通关|下棋|搜牌|选秀))|^(?:打开|启动|进入|切到|切换|关闭|关掉|开启|拨打|拨号|截屏|截图|翻译屏幕|玩一局|打一局|打一把|搜牌|选秀|找(?:个|一下|一个|一家|几家|找|出)|搜(?:个|一下|索)?|买(?:个|一下|一个)|点(?:击|一下|开|第一个|第二个|进去)|选(?:择|一下|一个)|(?:往|向)?[上下左右]滑|返回|按.{1,4}排序|看看(?:评价|评论|详情|价格|商家|店铺))""",
            RegexOption.IGNORE_CASE,
        )

        /** Conceptual / troubleshooting / guide questions that belong in CHAT rather than launching apps. */
        private val CASUAL_QUESTION_REGEX = Regex(
            """^(?:什么是|什么叫|啥是|为什么|为啥|为何|解释一下|介绍一下|科普一下|讲一下|讲讲|聊聊|告诉我为什么|怎么理解|请问什么)|(?:为什么.{1,12}|为啥.{1,12}|为何.{1,12}|是什么|有什么用|有什么区别|怎么回事|怎么办|怎么出装|怎么玩|怎么选|攻略|原理|好不好玩|怎么样)[？?]?$""",
            RegexOption.IGNORE_CASE,
        )

        private val ACTION_COMMAND_REGEX = Regex(
            """(打开|启动|进入|切到|切换|关闭|开启|打开一下|帮我查|查一下|查看|找(?:个|一下|一个|一家|几家|出|找)|帮我找|搜(?:个|一下|索)?|买(?:个|一下|一个)?|卖.{1,12}的?(?:商家|店|店铺|链接)|商家|店铺|旗舰店|加购物车|加入购物车|加购|下单|收藏|比价|筛选|排序|领券|优惠券|评价|评论|商品详情|订单|物流|客服|点(?:击|一下|开|第一个|第二个|第三个|进去)|选(?:择|一下|一个)|翻(?:页|一下)|(?:往|向)?[上下左右]滑|下滑|上滑|返回(?:上一页)?|电量|存储|内存|亮度|音量|静音|手电筒|勿扰|闹钟|计时器|倒计时|发.{0,2}微信|发.{0,2}消息|发给|回复|打.{0,2}电话|拨打|拨号|接听|挂断|导航|高德|百度地图|淘宝|京东|拼多多|拼夕夕|美团|饿了么|小红书|哔哩哔哩|b站|点.{0,2}外卖|打.{0,2}车|订(?:票|酒店|高铁|机票|外卖|餐)|买票|挂号|预约|听歌|播放|下一首|点赞|关注|转发|拍照|录屏|抖音|微信|设置|深色|蓝牙|wifi|截屏|截图|看屏|屏幕|翻译.*屏|斗地主|打.{0,2}牌|玩.*游戏|代打|连点|拖动|长按|缩放|日程|日历|联系人|通讯录|验证码|体检|巡检|清弹窗|金铲铲|铲铲|云顶|下棋|搜牌|选秀|海克斯|强化符文|王者|荣耀|和平精英|吃鸡|原神|崩铁|英雄联盟|手游|推图|刷本|打怪|开黑|自动战斗|通关|跑酷|赛车|纸牌|肉鸽|地牢|玩.{0,4}局|打.{0,4}把)""",
            RegexOption.IGNORE_CASE,
        )

        internal fun isActionableDeviceCommand(utterance: String): Boolean {
            val clean = utterance.trim()
            if (clean.length < 2) return false
            // Casual questions ("微信为什么打不开", "什么是蓝牙", "金铲铲怎么出装") route to CHAT unless
            // the user explicitly asked Sol to act ("帮我玩金铲铲", "打开金铲铲", "帮我查电量").
            if (CASUAL_QUESTION_REGEX.containsMatchIn(clean) && !EXPLICIT_ACTION_REQUEST_REGEX.containsMatchIn(clean)) {
                return false
            }
            if (runCatching { SolSystemReadIntent.parse(clean) != null }.getOrDefault(false)) return true
            if (runCatching { SolInstantIntentLauncher.plan(clean) != null }.getOrDefault(false)) return true
            return ACTION_COMMAND_REGEX.containsMatchIn(clean)
        }

        /** Pure routing decision for a final transcript (unit-testable). */
        internal fun classifyUtterance(
            utterance: String,
            taskRunning: Boolean,
            onTaskScreen: Boolean = false,
        ): UtteranceRoute {
            val clean = utterance.trim()
            if (clean.isEmpty()) return UtteranceRoute.IGNORE
            if (taskRunning && STOP_VOICE_REGEX.containsMatchIn(clean)) return UtteranceRoute.STOP_TASK
            if (taskRunning && clean.length >= 2) return UtteranceRoute.STEER_TASK
            if (clean.length < 2) return UtteranceRoute.IGNORE
            if (isActionableDeviceCommand(clean)) return UtteranceRoute.DEVICE_TASK
            // When standing on Screen 2 (Task Execution) right after an app/task ran (e.g. "打开淘宝" -> "找个卖5090的商家"),
            // treat follow-up directives as DEVICE_TASK unless clearly a pure conceptual question.
            if (onTaskScreen && !CASUAL_QUESTION_REGEX.containsMatchIn(clean)) {
                return UtteranceRoute.DEVICE_TASK
            }
            return UtteranceRoute.CHAT
        }

        internal fun normalizeVoiceUtterance(raw: String): String {
            var s = raw.trim()
            if (s.isEmpty()) return ""
            // SenseVoice / Whisper artefacts: event tags and bracketed noise markers.
            s = s.replace(Regex("""<\|[^|>]*\|>"""), "")
                .replace(Regex("""^[\[(（【](?:音乐|噪音|笑声|掌声|music|noise|laughter|applause)[\])）】]\s*""", RegexOption.IGNORE_CASE), "")
                .trim()
            // Clean leading ASR hesitation fillers without altering meaningful intent
            s = s.replaceFirst(Regex("""^(?:嗯+|呃+|啊+|额+|那个|就是说)[，,。\s]*"""), "")
            // Fix high-frequency Mandarin CTC/ASR homophones for core apps, shopping, GPUs, games & actions
            s = s.replace("卫信", "微信")
                .replace("微兴", "微信")
                .replace("威信", "微信")
                .replace("微星", "微信")
                .replace("豆音", "抖音")
                .replace("斗音", "抖音")
                .replace("抖阴", "抖音")
                .replace("兜音", "抖音")
                .replace("快守", "快手")
                .replace("知呼", "知乎")
                .replace("微薄", "微博")
                .replace("支负宝", "支付宝")
                .replace("之付宝", "支付宝")
                .replace("鹅了么", "饿了么")
                .replace("饿了吗", "饿了么")
                .replace("咸鱼", "闲鱼")
                .replace("得屋", "得物")
                .replace("携成", "携程")
                .replace("低滴", "滴滴")
                .replace("嘀嘀", "滴滴")
                .replace("哔站", "B站")
                .replace("逼站", "B站")
                .replace("飞数", "飞书")
                .replace("定钉", "钉钉")
                .replace("陶宝", "淘宝")
                .replace("逃宝", "淘宝")
                .replace("淘包", "淘宝")
                .replace("金东", "京东")
                .replace("惊东", "京东")
                .replace("美段", "美团")
                .replace("拼多朵", "拼多多")
                .replace("高得", "高德")
                .replace("小洪书", "小红书")
                .replace("小宏书", "小红书")
                .replace("壁哩壁哩", "哔哩哔哩")
                .replace("设制", "设置")
                .replace("设值", "设置")
                .replace("深色魔式", "深色模式")
                .replace("斗地主实站", "斗地主实战")
                .replace("蓝芽", "蓝牙")
                .replace("支付包", "支付宝")
                .replace("抖因", "抖音")
                .replace("手电桶", "手电筒")
                .replace("闹中", "闹钟")
                .replace("打电画", "打电话")
                .replace("拨好", "拨号")
                .replace("无仙调试", "无线调试")
                .replace("无线条试", "无线调试")
                .replace("找哥", "找个")
                .replace("照个", "找个")
                .replace("商加", "商家")
                .replace("查一夏", "查一下")
                .replace("开起", "开启")
                .replace("帮俄", "帮我")
                .replace("看一夏", "看一下")
                .replace("发威信", "发微信")
                .replace("拍昭", "拍照")
                .replace("录平", "录屏")
                .replace("高德地土", "高德地图")
                .replace("美团外买", "美团外卖")
                .replace("饿了嘛", "饿了么")
                .replace("原申", "原神")
                .replace("和瓶精英", "和平精英")
                .replace("金产产", "金铲铲")
                .replace("金蝉蝉", "金铲铲")
                .replace("金铲产", "金铲铲")
                .replace("王着荣耀", "王者荣耀")
            // Protect Chinese numeric idioms (一五一十, 七七八八, 九九八十一, 三心二意, 十全十美, 一举两得...)
            // before converting structured Mandarin numbers & spoken digit sequences!
            val savedIdioms = ArrayList<String>()
            s = PRESERVED_NUMBER_IDIOMS.replace(s) { m ->
                val idx = savedIdioms.size
                savedIdioms.add(m.value)
                "\uE000$idx\uE001"
            }
            // 1) Structured Mandarin compound numbers ("五千零九十" -> "5090", "四千零九十" -> "4090", "三百二十五" -> "325")
            s = MANDARIN_COMPOUND_NUM_REGEX.replace(s) { m ->
                parseMandarinNumber(m.value)?.toString() ?: m.value
            }
            // 2) Unit-attached natural Mandarin numbers ("五分钟" -> "5分钟", "十五分钟" -> "15分钟", "两小时" -> "2小时", "八点半" -> "8点半")
            s = MANDARIN_UNIT_NUM_REGEX.replace(s) { m ->
                val numPart = m.groupValues[1]
                val unitPart = m.groupValues[2]
                val parsed = parseMandarinNumber(numPart)
                if (parsed != null) "$parsed$unitPart" else m.value
            }
            // 3) Spoken digit sequences (e.g. "五零九零" -> "5090", "五○九○" -> "5090", "一洞洞八六" -> "10086")
            s = SPOKEN_DIGIT_SEQ.replace(s) { m ->
                m.value.map { ch -> SPOKEN_DIGITS[ch] ?: ch }.joinToString("")
            }
            if (savedIdioms.isNotEmpty()) {
                for (idx in savedIdioms.indices) {
                    s = s.replace("\uE000$idx\uE001", savedIdioms[idx])
                }
            }
            // Whisper often hallucinates sign-offs on near-silent clips.
            if (WHISPER_HALLUCINATION.matches(s)) return ""
            return s.trim().trimEnd('。', '.').trim()
        }

        private val SPOKEN_DIGITS = mapOf(
            '零' to '0', '〇' to '0', '○' to '0', '洞' to '0',
            '一' to '1', '幺' to '1',
            '二' to '2', '两' to '2',
            '三' to '3', '四' to '4', '五' to '5',
            '六' to '6', '七' to '7', '八' to '8', '九' to '9',
        )
        private val SPOKEN_DIGIT_SEQ = Regex("""[零〇○洞一幺二两三四五六七八九]{3,15}""")

        private val PRESERVED_NUMBER_IDIOMS = Regex(
            """(?:一五一十|七七八八|九九八十一|三心二意|十全十美|一举两得|三三两两|七上八下|五花八门|七零八落|一清二楚|一心一意|三言两语|三番两次|独一无二|说一不二|乱七八糟|接二连三|不三不四|朝三暮四|丢三落四|横七竖八|四面八方|五湖四海|五颜六色|五光十色|十拿九稳|九死一生|九牛一毛|一干二净|一石二鸟|半斤八两|一模一样|万无一失|百发百中|千篇一律|一言九鼎|一分为二|一箭双雕|一千零一夜)""",
        )

        private val MANDARIN_COMPOUND_NUM_REGEX = Regex(
            """[一二两三四五六七八九][千百][零〇○一二两三四五六七八九十百]*""",
        )

        private val MANDARIN_UNIT_NUM_REGEX = Regex(
            """([一二两三四五六七八九]?十[一二三四五六七八九]?|[一二两三四五六七八九])(分钟|分(?=后|之后|的?(?:闹钟|倒计时|提醒))|小时|个小时|秒钟|秒|毫秒|点(?=钟|半|整|一刻|[零一二三四五六七八九十0-9]+分)|千瓦|公里|千米|厘米|毫米|公斤|摄氏度|GB|MB|KB|TB|Hz|%|折)""",
            RegexOption.IGNORE_CASE,
        )

        internal fun parseMandarinNumber(raw: String): Int? {
            if (raw.isEmpty()) return null
            var total = 0
            var currentDigit = -1
            var lastUnit = 0
            var sawZero = false
            for (ch in raw) {
                when (ch) {
                    '零', '〇', '○', '洞' -> {
                        sawZero = true
                        currentDigit = -1
                    }
                    '一', '幺' -> currentDigit = 1
                    '二', '两' -> currentDigit = 2
                    '三' -> currentDigit = 3
                    '四' -> currentDigit = 4
                    '五' -> currentDigit = 5
                    '六' -> currentDigit = 6
                    '七' -> currentDigit = 7
                    '八' -> currentDigit = 8
                    '九' -> currentDigit = 9
                    '十' -> {
                        val d = if (currentDigit >= 0) currentDigit else 1
                        total += d * 10
                        currentDigit = -1
                        lastUnit = 10
                        sawZero = false
                    }
                    '百' -> {
                        val d = if (currentDigit >= 0) currentDigit else return null
                        total += d * 100
                        currentDigit = -1
                        lastUnit = 100
                        sawZero = false
                    }
                    '千' -> {
                        val d = if (currentDigit >= 0) currentDigit else return null
                        total += d * 1000
                        currentDigit = -1
                        lastUnit = 1000
                        sawZero = false
                    }
                    else -> return null
                }
            }
            if (currentDigit >= 0) {
                total += if (!sawZero && lastUnit >= 100) currentDigit * (lastUnit / 10) else currentDigit
            }
            return total
        }

        private val WHISPER_HALLUCINATION = Regex(
            """^(?:谢谢(?:大家)?(?:观看|收看|收听)?[。！!]?|请不吝点赞.*|字幕(?:由|提供).*|Thank you(?: for watching)?[.!]?|you)$""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Detects loudspeaker tail-echo self-trigger right after TTS playback stops:
         * rejects long (>= 8 normalized chars) verbatim tails of Sol's own last spoken reply
         * captured within [TTS_ECHO_WINDOW_MS] of TTS ending, while never blocking short user commands.
         */
        internal fun isLikelyTtsEcho(utterance: String, lastAiText: String, msSinceTtsEnd: Long): Boolean {
            if (msSinceTtsEnd !in 0L..TTS_ECHO_WINDOW_MS) return false
            val u = utterance.replace(Regex("""[\s，,。！!？?；;：:、“”"'「」]"""), "")
            val ai = lastAiText.replace(Regex("""[\s，,。！!？?；;：:、“”"'「」]"""), "")
            if (u.length < 8 || ai.length < 8) return false
            val tailWindow = ai.takeLast(minOf(ai.length, maxOf(24, u.length + 8)))
            return tailWindow.contains(u, ignoreCase = true)
        }

        internal fun sanitizeForSpeech(raw: String, maxChars: Int = 180): String = raw
            .replace(Regex("""```[\s\S]*?```"""), ", details are shown on screen.")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""[*#`_>\[\]()⚡⚔🧬👁🔊🔇✓✕⚠✦▶⟳🧭•]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(maxChars)

        /**
         * Compresses verbose agent task summaries into a natural spoken Chinese conclusion
         * (<= 68 chars) — zero markdown, zero step logs, zero latencies or package IDs.
         */
        internal fun formatConciseTaskReport(raw: String, verified: Boolean = true, maxChars: Int = 68): String {
            var cleaned = raw
                .replace(Regex("""```[\s\S]*?```"""), "")
                .replace(Regex("""https?://\S+"""), "")
                .replace(Regex("""\b[a-z][a-z0-9_]*(?:\.[a-z0-9_]+){2,}\b""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""[（(][^）)]{0,28}(?:ms|毫秒|秒|元素|步骤|System-0|直达|缓存)[^）)]{0,12}[）)]""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\[[^\]]{1,24}]"""), "")
                .replace(Regex("""^[\s✓✕✗⚡▶⟳🧭•\-*\d.、]+"""), "")
            val lines = cleaned.lineSequence()
                .map { it.trim().replaceFirst(Regex("""^[\s✓✕✗⚡▶⟳🧭•\-*#>\d.、]+"""), "").trim() }
                .filter { it.length >= 2 }
                .toList()
            val candidate = lines.firstOrNull { line ->
                line !in setOf("已完成", "任务已完成", "执行完成", "执行结果", "总结")
            } ?: lines.firstOrNull().orEmpty()
            var spoken = candidate
                .replace(Regex("""[*#`_>⚡⚔🧬👁🔊🔇✓✕⚠✦▶⟳🧭•]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (spoken.isEmpty()) {
                return if (verified) "Done." else "Not finished — please check the screen."
            }
            // Take only the first complete sentence so voice reports stay brisk and never ramble.
            val firstStop = spoken.indexOfFirst { it == '。' || it == '！' || it == '？' || it == '!' || it == '?' }
            if (firstStop in 4 until maxChars) {
                spoken = spoken.substring(0, firstStop + 1)
            } else if (spoken.length > maxChars) {
                val head = spoken.take(maxChars)
                val softCut = head.indexOfLast { it == '，' || it == ',' || it == '；' || it == ';' || it == ' ' }
                spoken = (if (softCut >= 10) head.substring(0, softCut) else head).trimEnd('，', ',', '；', ';', '：', ':') + "。"
            }
            return spoken
        }
    }
}
