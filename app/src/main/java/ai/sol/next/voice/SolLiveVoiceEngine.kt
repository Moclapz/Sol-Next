/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.voice

import ai.sol.next.SolNextApp
import ai.sol.next.calls.CallVoiceProtocol
import ai.sol.next.calls.OpenAiCallProtocol
import ai.sol.next.calls.SolCallPolicy
import ai.sol.next.calls.VolcRealtimeClient
import ai.sol.next.calls.VolcRealtimeConfig
import ai.sol.next.calls.VolcRealtimeCredentials
import ai.sol.next.calls.VolcRealtimeEvent
import ai.sol.next.calls.VolcRealtimeException
import ai.sol.next.calls.VolcRealtimeProtocol
import ai.sol.next.calls.VolcRealtimeSession
import ai.sol.next.core.graph.SolInstantIntentLauncher
import ai.sol.next.core.graph.SolSystemReadIntent
import ai.sol.next.core.net.SolMeshClient
import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sin

/**
 * Sol Next Universal Voice Engine — works on EVERY Android phone (China & global), with or without
 * bundled voice keys, with or without Google services, with any BYOK model (even text-only ones).
 *
 * 4-tier automatic cascade (with instant Zero-Key preflight so unconfigured Public APK users never
 * stall for 4s or get a delayed Google modal):
 *  1. **Full-duplex S2S realtime** — Volcengine Seeduplex 3.0 (bundled on the Private APK or custom
 *     creds) or OpenAI Realtime (custom creds, or auto-detected from an `api.openai.com` BYOK key).
 *  2. **Universal cloud ASR** — native 16 kHz `AudioRecord` (with NS + AGC) + adaptive energy VAD
 *     -> WAV -> `/audio/transcriptions` or multimodal `input_audio` chat. Uses an explicit dedicated
 *     ASR key or allowlisted audio-capable BYOK host.
 *  3. **On-device streaming neural ASR (`sherpa-onnx` X-ASR 160ms Zipformer2 Transducer)** — 100% local, zero voice API
 *     key, zero Google services, bilingual ZH+EN+Punctuation streaming ASR + 24 kHz Kokoro v1.1 HD TTS
 *     (primary engine for DeepSeek / Claude / Kimi / GLM / any text-only LLM).
 *  4. **System recognizers** — ultimate fallback if neural assets are absent or unavailable.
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
        val statusPrompt: String = "说出你的指令",
        val engineTag: String = "内置端侧实时语音 · 免配 API",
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

    /** Resolved cloud speech-to-text target (dedicated ASR key, or an allowlisted audio-capable BYOK key). */
    private data class CloudAsrTarget(
        val baseUrl: String,
        val apiKey: String,
        val chatModel: String,
        val preferredModel: String,
        val label: String,
    ) {
        val fingerprint: String get() = "$baseUrl#${apiKey.hashCode()}"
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
        if (next) _micAmplitude.value = 0f
        return next
    }

    fun setMicMuted(muted: Boolean) {
        _micMuted.value = muted
        if (muted) _micAmplitude.value = 0f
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
        if (!st.active || currentTier == SolVoiceTier.REALTIME_S2S) {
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
                statusPrompt = "试听音色中 · 轻点光球可打断",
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
    private val localNeuralAsr by lazy { SolLocalNeuralAsr(app) }
    private val localNeuralTts by lazy { SolLocalNeuralTts(app) }
    private val localNeuralVad by lazy { SolLocalNeuralVad(app) }
    private val localNeuralDenoiser by lazy { SolLocalNeuralDenoiser(app) }
    private val tts by lazy { SolVoiceTts(app, cloudSynth = { text -> cloudSynthesize(text) }, localNeuralTts = localNeuralTts) }
    private val realtimeHttp by lazy {
        SolCloudAsrClient.sharedVoiceHttp.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }

    private val activeSession = AtomicReference<VolcRealtimeSession?>(null)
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
    @Volatile private var dropAiAudio = false
    @Volatile private var lastSpokenAiText = ""
    @Volatile private var lastTtsEndedAtMs = 0L
    @Volatile private var cascade: List<SolVoiceTier> = emptyList()
    @Volatile private var currentTier: SolVoiceTier? = null
    @Volatile private var cloudTarget: CloudAsrTarget? = null
    @Volatile private var lastCascadeFailure: SolVoiceTiers.Failure? = null
    @Volatile private var lastCascadeDetail: String = ""
    @Volatile private var realtimeBlockedUntil = 0L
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
     * Lazily prewarms ALL 4 on-device neural voice stages (GTCRN denoiser + Silero VAD v5 +
     * X-ASR 160ms Zipformer2 Transducer + Kokoro v1.1 24kHz HD TTS) in parallel off the Main thread so Turn 1 has 0ms cold-load!
     */
    fun prewarmLocalNeuralIfEligible() {
        scope.launch(Dispatchers.Default) {
            delay(PREWARM_DELAY_MS)
            if (SolLocalNeuralDenoiser.isAvailable(app)) {
                launch { runCatching { localNeuralDenoiser.warmUp() } }
            }
            if (SolLocalNeuralVad.isAvailable(app)) {
                launch { runCatching { localNeuralVad.warmUp() } }
            }
            if (SolLocalNeuralAsr.isAvailable(app)) {
                launch { runCatching { localNeuralAsr.warmUp() } }
            }
            if (SolLocalNeuralTts.isAvailable(app)) {
                launch { runCatching { localNeuralTts.warmUp() } }
            }
        }
    }

    /**
     * End-to-end on-device self-test for QA scripts:
     * - Synthesizes a bilingual ZH+EN test sentence via 24 kHz Kokoro v1.1 (`SolLocalNeuralTts`).
     * - Transcribes [wavPath] (or the freshly synthesized Kokoro WAV for full closed-loop QA when [wavPath] is blank)
     *   via 160ms streaming X-ASR (`SolLocalNeuralAsr`) and reports sample rate, RTF, latency & transcript!
     */
    fun runLocalNeuralSelfTest(wavPath: String): String = runBlocking(Dispatchers.Default) {
        val asrAvail = SolLocalNeuralAsr.isAvailable(app)
        val ttsAvail = SolLocalNeuralTts.isAvailable(app)
        val sampleText = "你好，我是 Sol Next 端侧高清语音引擎，支持 WeChat 和中文实时对话。"
        var effectiveWavPath = wavPath.trim()
        val closedLoop = effectiveWavPath.isBlank() ||
            effectiveWavPath.equals("auto", ignoreCase = true) ||
            effectiveWavPath.equals("closed_loop", ignoreCase = true)
        if (closedLoop) effectiveWavPath = ""

        var ttsSamples = 0
        var ttsChunks = 0
        var ttsSr = 0
        var ttsMs = -1L
        var ttsRtf = ""
        var ttsErr = ""
        if (ttsAvail) {
            val t0 = SystemClock.elapsedRealtime()
            runCatching {
                if (closedLoop) {
                    val tmpWav = java.io.File(app.cacheDir, "sol_sota_voice_selftest.wav")
                    val report = localNeuralTts.synthesizeToWavFileForTest(sampleText, tmpWav.absolutePath)
                    effectiveWavPath = tmpWav.absolutePath
                    val kv = report.split('|').mapNotNull { part ->
                        val eq = part.indexOf('=')
                        if (eq > 0) part.substring(0, eq) to part.substring(eq + 1) else null
                    }.toMap()
                    ttsSr = kv["sr"]?.toIntOrNull() ?: SolLocalNeuralTts.DEFAULT_SAMPLE_RATE
                    ttsSamples = kv["samples"]?.toIntOrNull() ?: 0
                    ttsChunks = kv["chunks"]?.toIntOrNull() ?: 1
                    ttsRtf = kv["rtf"].orEmpty()
                    true
                } else {
                    localNeuralTts.synthesizeStream(sampleText) { samples, sr ->
                        ttsSr = sr
                        ttsChunks++
                        ttsSamples += samples.size
                        true
                    }
                }
            }.onSuccess { ok ->
                ttsMs = SystemClock.elapsedRealtime() - t0
                if (!ok || ttsSamples <= 0) ttsErr = "tts_empty_audio"
                if (ttsRtf.isEmpty() && ttsSr > 0 && ttsSamples > 0) {
                    val durSec = ttsSamples.toDouble() / ttsSr.toDouble()
                    ttsRtf = String.format(Locale.US, "%.3f", (ttsMs.coerceAtLeast(1L) / 1000.0) / durSec)
                }
            }.onFailure { err ->
                ttsErr = err.message ?: err.javaClass.simpleName
                ttsMs = SystemClock.elapsedRealtime() - t0
            }
        } else {
            ttsErr = "tts_assets_unavailable"
        }

        var asrRaw = ""
        var asrText = ""
        var asrMs = -1L
        var asrErr = ""
        if (asrAvail && effectiveWavPath.isNotBlank()) {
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
        } else if (!asrAvail) {
            asrErr = "asr_assets_unavailable"
        }

        val ok = asrAvail && ttsAvail && asrErr.isEmpty() && ttsErr.isEmpty() && ttsSamples > 0 &&
            (effectiveWavPath.isBlank() || asrText.isNotBlank())
        val status = if (ok) "OK" else "FAIL"
        buildString {
            append("$status|asr_avail=$asrAvail|tts_avail=$ttsAvail")
            append("|asr_provider=${localNeuralAsr.activeProvider}|tts_provider=${localNeuralTts.activeProvider}|qnn_htp=${SolNeuralExecutionProvider.isQnnHtpAvailable()}")
            append("|asr_ms=$asrMs|asr_text=$asrText|asr_raw=$asrRaw")
            if (asrErr.isNotEmpty()) append("|asr_err=$asrErr")
            append("|tts_ms=$ttsMs|tts_sr=$ttsSr|tts_speakers=${localNeuralTts.numSpeakers}|tts_samples=$ttsSamples|tts_chunks=$ttsChunks")
            if (ttsRtf.isNotEmpty()) append("|tts_rtf=$ttsRtf")
            if (ttsErr.isNotEmpty()) append("|tts_err=$ttsErr")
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
            _state.update { it.copy(continuousDuplex = true, statusPrompt = "实时语音对话中 · 随时可打断") }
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
                _state.update { it.copy(statusPrompt = "正在聆听 · 直接说出下一步指令") }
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
                statusPrompt = "说出你的指令",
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
        val spoken = normalizeVoiceUtterance(text.orEmpty())
        _state.update { it.copy(systemVoiceSheetRequest = 0L) }
        if (spoken.isEmpty()) {
            enterIdle("已取消 · 轻点光球再说一次")
            return
        }
        val token = runToken.incrementAndGet()
        currentTier = SolVoiceTier.SYSTEM_RECOGNIZER
        _state.update { it.copy(active = true, tier = SolVoiceTier.SYSTEM_RECOGNIZER.level, engineTag = "系统语音输入") }
        observeCompletedTasksForVoiceReport()
        handleRecognizedUtterance(spoken, token)
    }

    fun start(continuous: Boolean = true) {
        if (!hasRecordAudioPermission()) {
            _state.update {
                it.copy(
                    phase = VoicePhase.ERROR,
                    active = false,
                    statusPrompt = "请先授予麦克风权限",
                    errorMessage = "缺少麦克风录音权限，请在系统设置中允许 Sol Next 使用麦克风。",
                    needsApiKeyConfig = false,
                    systemVoiceSheetRequest = 0L,
                )
            }
            return
        }

        val callCfg = runCatching { app.calls.settings.state.value }.getOrNull()
        val hasExplicitCustomRealtime = callCfg != null && callCfg.credentialsConfigured && !callCfg.usingBundledCredentials
        val realtime = if (hasExplicitCustomRealtime) resolveRealtimeTarget() else null
        val hasModelApi = runCatching { app.hasConfiguredModelApi() }.getOrDefault(false)
        val hasBuiltInNeuralVoice = SolLocalNeuralAsr.isAvailable(app) || SolLocalNeuralTts.isAvailable(app)
        // Built-in 4-Stage On-Device Realtime Neural Voice System (GTCRN + Silero VAD v5 + X-ASR 160ms + Kokoro v1.1 24kHz HD):
        // Primary default for BOTH Live Voice & AI Phone Calls — ZERO cloud voice API setup required!
        if (!hasBuiltInNeuralVoice && SolVoiceTiers.shouldBlockZeroKeyPreflight(realtime != null, hasModelApi)) {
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
        if (hasModelApi) {
            runCatching { app.session.onWakeupPrewarm("dawn_orbit_voice", warmKv = false) }
        }

        sessionStartedAtMs = SystemClock.elapsedRealtime()
        lastCascadeFailure = null
        lastCascadeDetail = ""
        silentTurns = 0
        val cloud = if (!hasBuiltInNeuralVoice && hasModelApi) resolveCloudAsrTarget() else null
        cloudTarget = cloud
        cascade = SolVoiceTiers.plan(
            hasRealtimeCredentials = realtime != null,
            openAiRealtimeEligible = false,
            hasCloudApiKey = cloud != null,
            hasLocalNeuralAsr = SolLocalNeuralAsr.isAvailable(app),
        )
        _state.value = VoiceState(
            continuousDuplex = continuous,
            active = true,
            phase = VoicePhase.CONNECTING,
            engineTag = if (realtime != null) "自定义云端实时语音" else "内置端侧实时语音 · 免配 API",
            statusPrompt = if (realtime != null) "正在连接实时语音…" else "正在启动端侧实时语音…",
            systemVoiceSheetRequest = 0L,
        )
        observeCompletedTasksForVoiceReport()
        runTier(cascade.first(), continuous, realtime)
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
        activeSession.getAndSet(null)?.let { runCatching { it.close() } }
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
                statusPrompt = "说出你的指令",
                engineTag = it.engineTag,
                lastUserText = it.lastUserText,
                liveAiText = it.liveAiText,
                systemVoiceSheetRequest = 0L,
            )
        }
    }

    /** Releases all native ONNX handles, TTS engines, and coroutines when the host tears down. */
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
            if (_state.value.active && currentTier != SolVoiceTier.REALTIME_S2S) afterTurnFinished(runToken.get())
            return
        }
        val clean = formatConciseTaskReport(rawText, verified = verified)
        if (clean.isEmpty()) {
            if (_state.value.active && currentTier != SolVoiceTier.REALTIME_S2S) afterTurnFinished(runToken.get())
            return
        }
        val live = activeSession.get()
        val st = _state.value
        when {
            live != null && st.active && currentTier == SolVoiceTier.REALTIME_S2S -> {
                runCatching { live.sendGreeting(clean) }
                _state.update {
                    it.copy(phase = VoicePhase.SPEAKING, liveAiText = clean, statusPrompt = "Sol 正在播报结果 · 说话可打断")
                }
            }
            st.active -> speakThenContinue(clean, runToken.get())
            else -> tts.speak(clean)
        }
    }

    private fun onAudioFocusLost(transient: Boolean) {
        mainHandler.post {
            if (!_state.value.active) return@post
            Log.i(TAG, "Audio focus lost (transient=$transient) -> stopping voice cleanly")
            stop()
            _state.update {
                it.copy(
                    statusPrompt = if (transient) "语音已暂停 · 其他音频占用中" else "说出你的指令",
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

    private class RealtimeTarget(
        val creds: VolcRealtimeCredentials,
        val protocol: CallVoiceProtocol,
        val speaker: String,
        val model: String,
    )

    private fun resolveRealtimeTarget(): RealtimeTarget? {
        if (SystemClock.elapsedRealtime() < realtimeBlockedUntil) return null
        val cfg = runCatching { app.calls.settings.state.value }.getOrNull()
        val creds = runCatching { app.calls.settings.resolveCredentials() }.getOrNull()
        if (cfg != null && creds != null && creds.valid) {
            val protocol = cfg.voiceProtocol
            val speaker = when (protocol) {
                CallVoiceProtocol.OPENAI_REALTIME ->
                    cfg.speaker.takeIf { s -> SolCallPolicy.OPENAI_SPEAKERS.any { it.first == s } } ?: OpenAiCallProtocol.VOICE
                else -> cfg.speaker.takeIf { it.isNotBlank() && !SolCallPolicy.OPENAI_SPEAKERS.any { p -> p.first == it } }
                    ?: VolcRealtimeConfig.DEFAULT_SPEAKER
            }
            return RealtimeTarget(creds, protocol, speaker, cfg.model)
        }
        val key = app.settings.customApiKey.value.trim()
        val base = app.settings.customApiBaseUrl.value
        if (SolVoiceTiers.isOpenAiRealtimeEligible(base, key)) {
            val openAiCreds = VolcRealtimeCredentials(apiKey = key)
            if (openAiCreds.valid) {
                return RealtimeTarget(openAiCreds, CallVoiceProtocol.OPENAI_REALTIME, OpenAiCallProtocol.VOICE, OpenAiCallProtocol.MODEL)
            }
        }
        return null
    }

    private fun resolveCloudAsrTarget(): CloudAsrTarget? {
        val dedicated = asrPrefs.state.value
        if (dedicated.configured && SolCloudAsrClient.supportsCloudAsr(dedicated.baseUrl, dedicated.model, isDedicatedAsr = true)) {
            val t = CloudAsrTarget(
                baseUrl = dedicated.baseUrl,
                apiKey = dedicated.apiKey,
                chatModel = dedicated.model,
                preferredModel = dedicated.model,
                label = SolCloudAsrClient.hostOf(dedicated.baseUrl).ifBlank { "语音识别" },
            )
            if (t.fingerprint !in unsupportedCloudTargets) return t
        }
        val key = app.settings.customApiKey.value.trim()
        if (key.isEmpty()) return null
        val base = app.settings.customApiBaseUrl.value
        val model = app.settings.customModelId.value
        if (!SolCloudAsrClient.supportsCloudAsr(base, model, isDedicatedAsr = false)) return null
        val t = CloudAsrTarget(base, key, model, "", SolCloudAsrClient.hostOf(base).ifBlank { "云端" })
        return t.takeIf { it.fingerprint !in unsupportedCloudTargets }
    }

    private fun hasAnyCloudKey(): Boolean =
        app.settings.customApiKey.value.isNotBlank() || asrPrefs.state.value.configured

    private fun runTier(tier: SolVoiceTier, continuous: Boolean, realtime: RealtimeTarget? = null) {
        currentTier = tier
        when (tier) {
            SolVoiceTier.REALTIME_S2S -> {
                val target = realtime ?: resolveRealtimeTarget()
                if (target == null) fallbackFrom(tier, continuous, null, "") else startFullDuplexRealtime(target, continuous)
            }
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
            SolVoiceTier.CLOUD_ASR -> "实时语音暂不可用，已切换云端识别"
            SolVoiceTier.LOCAL_NEURAL_ASR -> "已切换端侧流式语音"
            SolVoiceTier.SYSTEM_RECOGNIZER -> "已切换系统语音识别"
            SolVoiceTier.REALTIME_S2S -> "正在接通实时语音…"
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

    // ---------------------------------------------------------------------------------------------
    // Tier 1 — Full-duplex S2S realtime
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startFullDuplexRealtime(target: RealtimeTarget, continuous: Boolean) {
        val token = runToken.incrementAndGet()
        val protocol = target.protocol
        val engineName = if (protocol == CallVoiceProtocol.OPENAI_REALTIME) "OpenAI Realtime 全双工" else "Seeduplex 3.0 全双工"
        _state.update {
            it.copy(
                phase = VoicePhase.CONNECTING,
                active = true,
                continuousDuplex = continuous,
                statusPrompt = "正在接通实时语音…",
                engineTag = engineName,
                tier = 1,
                canCommitRecording = false,
                errorMessage = null,
                needsApiKeyConfig = false,
                systemVoiceSheetRequest = 0L,
            )
        }
        dropAiAudio = false

        voiceJob = scope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            var player: AudioTrack? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var session: VolcRealtimeSession? = null
            var failure: Throwable? = null

            try {
                val endpoint = if (protocol == CallVoiceProtocol.OPENAI_REALTIME) OpenAiCallProtocol.ENDPOINT else VolcRealtimeProtocol.ENDPOINT
                session = VolcRealtimeClient(realtimeHttp, endpoint, connectTimeoutMs = 8_000L).connect(
                    credentials = target.creds,
                    config = VolcRealtimeConfig(
                        systemPrompt = REALTIME_VOICE_SYSTEM_PROMPT,
                        speaker = target.speaker,
                        model = target.model,
                        enablePhoneDtmf = false,
                        protocol = protocol,
                    ),
                )
                if (token != runToken.get()) return@launch
                activeSession.set(session)
                session.setMuted(false)

                // Call-style routing: MODE_IN_COMMUNICATION + loudspeaker (or BT/wired headset) + focus.
                val route = audioRouter.engageCommunication()
                _speakerOn.value = route == "speaker" || route == "speaker_legacy"
                Log.i(TAG, "Realtime voice audio route: $route")

                // 1. Hardware-DSP 16 kHz PCM16 mono capture with source fallback.
                recorder = openRecorder(
                    VolcRealtimeProtocol.INPUT_RATE,
                    VolcRealtimeProtocol.CHUNK_BYTES * 6,
                    listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC),
                )
                val recSessionId = recorder.audioSessionId
                if (AcousticEchoCanceler.isAvailable()) aec = runCatching { AcousticEchoCanceler.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                if (NoiseSuppressor.isAvailable()) ns = runCatching { NoiseSuppressor.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                if (AutomaticGainControl.isAvailable()) agc = runCatching { AutomaticGainControl.create(recSessionId)?.apply { enabled = true } }.getOrNull()

                // 2. 24 kHz PCM16 playback paired to recSessionId for OEM hardware AEC reference.
                player = openRealtimePlayer(recSessionId)

                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicUnavailableException("麦克风被占用")
                player.play()

                _state.update {
                    it.copy(
                        phase = VoicePhase.LISTENING,
                        statusPrompt = if (it.continuousDuplex) "正在聆听 · 随时说话或打断" else "正在聆听…",
                    )
                }

                val liveRec = recorder
                val livePlay = player
                val liveSession = session
                val playLock = Any()
                val playedFrames = AtomicLong(0L)
                // Bounded queue (64 chunks ~1.5-2.5s) prevents unbounded heap growth under slow audio output.
                val playQueue = Channel<ByteArray>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
                val flushNow = {
                    while (playQueue.tryReceive().isSuccess) Unit
                    val heardFrames = playedFrames.getAndSet(0L)
                    synchronized(playLock) {
                        runCatching {
                            livePlay.pause()
                            livePlay.flush()
                            livePlay.play()
                        }
                    }
                    runCatching {
                        val trunc = liveSession.playbackTruncation
                        if (trunc != null && trunc.hasAudio) trunc.interrupt(heardFrames)
                    }
                    Unit
                }
                activeBargeInFlush.set(flushNow)

                // Playback pump: AudioTrack.write blocks, so it must never run on the event collector
                // (a blocked collector overflows the session's 32-event buffer -> BACKPRESSURE abort).
                val playJob = launch(Dispatchers.IO) {
                    for (pcm in playQueue) {
                        if (dropAiAudio) continue
                        val written = synchronized(playLock) {
                            runCatching { livePlay.write(pcm, 0, pcm.size) }.getOrDefault(0)
                        }
                        if (written > 0) playedFrames.addAndGet((written / 2).toLong())
                    }
                }

                // Uplink mic pump (20 ms frames -> WebSocket + 50 Hz waveform). A rejected frame (muted /
                // transient) is skipped, never fatal: session death is reported via the event stream.
                val micJob = launch(Dispatchers.IO) {
                    val frame = ByteArray(VolcRealtimeProtocol.CHUNK_BYTES)
                    var smoothedMic = 0f
                    var zeroFrames = 0
                    var warnedSilent = false
                    while (isActive) {
                        var off = 0
                        while (off < frame.size && isActive) {
                            val n = liveRec.read(frame, off, frame.size - off)
                            if (n < 0) throw MicUnavailableException("麦克风音频流中断 ($n)")
                            if (n == 0) {
                                delay(4L)
                                continue
                            }
                            off += n
                        }
                        if (!isActive) break
                        if (_micMuted.value) {
                            frame.fill(0, 0, off)
                            smoothedMic = 0f
                            publishMicAmplitude(0f)
                            liveSession.sendPcm16(frame, off)
                            continue
                        }
                        val rms = pcm16Rms(frame, off)
                        if (rms == 0f) zeroFrames++ else zeroFrames = 0
                        if (zeroFrames >= 150 && !warnedSilent) {
                            warnedSilent = true
                            _state.update { it.copy(statusPrompt = "麦克风没有声音 · 可能被其他应用占用") }
                        }
                        smoothedMic = smoothedMic * 0.62f + rmsToAmplitude(rms) * 0.38f
                        publishMicAmplitude(smoothedMic)
                        liveSession.sendPcm16(frame, off)
                    }
                }

                val aiBuf = StringBuilder()
                val dispatchLock = Any()
                var lastPartial = ""
                var lastDispatchedText = ""
                var lastDispatchedAt = 0L
                var partialFallbackJob: Job? = null

                fun dispatchFinal(text: String) {
                    val now = SystemClock.elapsedRealtime()
                    val go = synchronized(dispatchLock) {
                        lastPartial = ""
                        val dup = text == lastDispatchedText && (now - lastDispatchedAt) < 6_000L
                        if (!dup) {
                            lastDispatchedText = text
                            lastDispatchedAt = now
                        }
                        !dup
                    }
                    _state.update { it.copy(partialUserText = "", lastUserText = text) }
                    if (go) routeRealtimeUtterance(text)
                }

                try {
                    liveSession.events.collect { ev ->
                        if (token != runToken.get()) throw CancellationException("voice_superseded")
                        when (ev) {
                            is VolcRealtimeEvent.Audio -> {
                                if (dropAiAudio) return@collect
                                val aiRms = rmsToAmplitude(pcm16Rms(ev.pcm, ev.pcm.size))
                                val nextAiAmp = (_aiAmplitude.value * 0.5f + aiRms * 0.5f).coerceIn(0f, 1f)
                                if (_state.value.phase != VoicePhase.SPEAKING) {
                                    _state.update {
                                        it.copy(
                                            phase = VoicePhase.SPEAKING,
                                            aiAmplitude = nextAiAmp,
                                            statusPrompt = "Sol 正在回复 · 说话可随时打断",
                                        )
                                    }
                                    _aiAmplitude.value = nextAiAmp
                                } else {
                                    publishAiAmplitude(nextAiAmp)
                                }
                                playQueue.trySend(ev.pcm)
                            }
                            VolcRealtimeEvent.AssistantAudioStarted -> {
                                dropAiAudio = false
                                playedFrames.set(0L)
                            }
                            VolcRealtimeEvent.UserSpeaking, VolcRealtimeEvent.AssistantInterrupted -> {
                                // Instant barge-in flush.
                                flushNow()
                                dropAiAudio = false
                                aiBuf.clear()
                                publishAiAmplitude(0f, force = true)
                                _state.update { it.copy(phase = VoicePhase.LISTENING, aiAmplitude = 0f, statusPrompt = "正在聆听…") }
                            }
                            is VolcRealtimeEvent.UserTranscript -> {
                                val cleaned = normalizeVoiceUtterance(ev.text)
                                if (cleaned.isEmpty()) return@collect
                                if (!ev.isFinal) {
                                    synchronized(dispatchLock) { lastPartial = cleaned }
                                    _state.update {
                                        it.copy(phase = VoicePhase.LISTENING, partialUserText = cleaned, statusPrompt = "正在识别：${cleaned.take(24)}")
                                    }
                                    // If the provider delays / drops the final transcript, promote a stable partial.
                                    partialFallbackJob?.cancel()
                                    partialFallbackJob = launch {
                                        delay(PARTIAL_PROMOTE_MS)
                                        val still = synchronized(dispatchLock) { lastPartial == cleaned }
                                        if (still) dispatchFinal(cleaned)
                                    }
                                } else {
                                    partialFallbackJob?.cancel()
                                    dispatchFinal(cleaned)
                                }
                            }
                            VolcRealtimeEvent.UserSpeechEnded, VolcRealtimeEvent.UserTranscriptionFailed -> {
                                val pending = synchronized(dispatchLock) { lastPartial }
                                if (pending.isNotEmpty()) {
                                    partialFallbackJob?.cancel()
                                    partialFallbackJob = launch {
                                        delay(SPEECH_END_GRACE_MS)
                                        val still = synchronized(dispatchLock) { lastPartial == pending }
                                        if (still) dispatchFinal(pending)
                                    }
                                }
                            }
                            is VolcRealtimeEvent.AssistantTranscript -> {
                                aiBuf.append(ev.delta)
                                _state.update { it.copy(liveAiText = aiBuf.toString().take(260)) }
                            }
                            VolcRealtimeEvent.AssistantTextEnded -> {
                                val finalSpoken = aiBuf.toString().trim()
                                aiBuf.clear()
                                if (finalSpoken.isNotEmpty()) _state.update { it.copy(liveAiText = finalSpoken.take(260)) }
                            }
                            VolcRealtimeEvent.AssistantAudioEnded -> {
                                val taskActive = app.session.liveTurn.value?.active == true
                                publishAiAmplitude(0f, force = true)
                                _state.update {
                                    it.copy(
                                        phase = if (taskActive) VoicePhase.EXECUTING else VoicePhase.LISTENING,
                                        aiAmplitude = 0f,
                                        statusPrompt = when {
                                            taskActive -> "正在为你执行 · 说话可随时引导"
                                            it.continuousDuplex -> "实时语音对话中 · 随时说话"
                                            else -> "正在聆听…"
                                        },
                                    )
                                }
                                if (!_state.value.continuousDuplex && !taskActive) {
                                    mainHandler.post { if (token == runToken.get()) stop() }
                                }
                            }
                            is VolcRealtimeEvent.Failed -> throw ev.error
                            VolcRealtimeEvent.Closed -> throw CancellationException("voice_session_closed")
                            else -> Unit
                        }
                    }
                } finally {
                    activeBargeInFlush.compareAndSet(flushNow, null)
                    partialFallbackJob?.cancel()
                    micJob.cancel()
                    playQueue.close()
                    playJob.cancel()
                }
            } catch (ce: CancellationException) {
                if (token == runToken.get() && ce.message == "voice_session_closed") {
                    mainHandler.post { if (token == runToken.get()) enterIdle("实时语音已结束 · 轻点光球继续") }
                }
                if (ce.message != "voice_session_closed") throw ce
            } catch (t: Throwable) {
                failure = t
            } finally {
                activeSession.compareAndSet(session, null)
                runCatching { session?.close() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { agc?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { player?.stop() }
                runCatching { player?.release() }
                runCatching { audioRouter.release() }
            }

            val err = failure ?: return@launch
            if (token != runToken.get()) return@launch
            val (kind, blockMs) = when {
                err is MicUnavailableException -> SolVoiceTiers.Failure.MIC_UNAVAILABLE to 0L
                err is VolcRealtimeException && err.kind == VolcRealtimeException.Kind.AUTH -> SolVoiceTiers.Failure.ASR_AUTH to 30 * 60_000L
                err is VolcRealtimeException && err.kind == VolcRealtimeException.Kind.RATE_LIMITED -> SolVoiceTiers.Failure.ASR_RATE_LIMITED to 2 * 60_000L
                else -> SolVoiceTiers.Failure.NETWORK to 90_000L
            }
            if (blockMs > 0) realtimeBlockedUntil = SystemClock.elapsedRealtime() + blockMs
            Log.w(TAG, "Realtime voice failed (${err.javaClass.simpleName}: ${err.message}) -> cascading")
            publishMicAmplitude(0f, force = true)
            publishAiAmplitude(0f, force = true)
            // Realtime auth failures are about the voice provider, not the user's LLM key: keep cascading.
            fallbackFrom(
                SolVoiceTier.REALTIME_S2S,
                continuous,
                if (kind == SolVoiceTiers.Failure.ASR_AUTH) SolVoiceTiers.Failure.NETWORK else kind,
                err.message.orEmpty().take(60),
            )
        }
    }

    private fun openRealtimePlayer(recSessionId: Int): AudioTrack {
        val minPlay = AudioTrack.getMinBufferSize(
            VolcRealtimeProtocol.OUTPUT_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4800 * 2)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val fmt = AudioFormat.Builder()
            .setSampleRate(VolcRealtimeProtocol.OUTPUT_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()

        // Pair AudioTrack to the AudioRecord session ID for OEM hardware AEC; fall back if rejected.
        if (recSessionId > 0 && recSessionId != AudioManager.AUDIO_SESSION_ID_GENERATE) {
            val paired = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setSessionId(recSessionId)
                    .setBufferSizeInBytes(minPlay * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()
            if (paired != null && paired.state == AudioTrack.STATE_INITIALIZED) return paired
            runCatching { paired?.release() }
        }
        val fallback = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(minPlay * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (fallback.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { fallback.release() }
            throw IllegalStateException("扬声器初始化失败")
        }
        return fallback
    }

    private fun bargeIn() {
        when (currentTier) {
            SolVoiceTier.REALTIME_S2S -> {
                dropAiAudio = true
                // Instant hardware flush: drain bounded queue + pause/flush/play AudioTrack + server truncate.
                activeBargeInFlush.get()?.invoke()
                publishAiAmplitude(0f, force = true)
                _state.update { it.copy(phase = VoicePhase.LISTENING, aiAmplitude = 0f, statusPrompt = "正在聆听…") }
            }
            else -> {
                runToken.incrementAndGet()
                tts.stop()
                ttsPulseJob?.cancel()
                publishAiAmplitude(0f, force = true)
                rearmListening(immediate = true)
            }
        }
    }

    private fun routeRealtimeUtterance(utterance: String) {
        val clean = utterance.trim()
        if (clean.length < 2) return
        val taskRunning = app.session.liveTurn.value?.active == true && app.session.liveTurn.value?.conversational != true
        val route = if (chatOnlyMode && !taskRunning) {
            UtteranceRoute.CHAT
        } else {
            classifyUtterance(clean, taskRunning, onTaskScreen = hasActiveAppTaskContext())
        }
        when (route) {
            UtteranceRoute.STOP_TASK -> {
                app.session.stopCurrent()
                pendingSpokenTurnId = null
                _state.update { it.copy(phase = VoicePhase.LISTENING, statusPrompt = "已停止执行 · 随时说出新指令") }
            }
            UtteranceRoute.STEER_TASK -> {
                app.session.steerCurrent(clean, laneAlias = SolMeshClient.DEFAULT_MODEL)
                pendingSpokenTurnId = app.session.liveTurn.value?.id ?: pendingSpokenTurnId
                _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "已实时引导：${clean.take(18)}") }
            }
            UtteranceRoute.DEVICE_TASK -> {
                _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "正在执行：${clean.take(20)}") }
                app.session.submitIntent(
                    text = clean,
                    laneAlias = SolMeshClient.DEFAULT_MODEL,
                    speakReply = false, // Concise verified result is spoken once through the live duplex channel.
                    onTurnAssigned = { turnId -> pendingSpokenTurnId = turnId },
                )
            }
            UtteranceRoute.CHAT, UtteranceRoute.IGNORE -> Unit
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tier 2 — Universal cloud ASR (record -> NS/AGC -> adaptive VAD -> WAV -> transcribe)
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
                statusPrompt = if (continuous) "连续对话中 · 说完自动回复，轻点取消" else "正在聆听 · 说完自动发送",
                engineTag = "云端语音识别 · ${target.label}",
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
                    VolcRealtimeProtocol.INPUT_RATE,
                    FRAME_BYTES * 8,
                    listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_COMMUNICATION),
                )
                val recSessionId = recorder.audioSessionId
                if (NoiseSuppressor.isAvailable()) ns = runCatching { NoiseSuppressor.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                if (AutomaticGainControl.isAvailable()) agc = runCatching { AutomaticGainControl.create(recSessionId)?.apply { enabled = true } }.getOrNull()

                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicUnavailableException("麦克风被占用")

                val vad = SolEnergyVad(frameMs = FRAME_MS, silenceCommitMs = SILENCE_COMMIT_MS)
                val pcm = ByteArrayOutputStream(VolcRealtimeProtocol.INPUT_RATE * 2 * 8)
                val frame = ByteArray(FRAME_BYTES)
                var smoothed = 0f
                var zeroFrames = 0
                var lastSecs = -1
                var announcedSpeech = false
                while (isActive && token == runToken.get()) {
                    var off = 0
                    while (off < frame.size && isActive) {
                        val n = recorder.read(frame, off, frame.size - off)
                        if (n < 0) throw MicUnavailableException("麦克风音频流中断 ($n)")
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
                    pcm.write(frame, 0, off)
                    val rms = pcm16Rms(frame, off)
                    if (rms == 0f) zeroFrames++ else zeroFrames = 0
                    vad.accept(rms)
                    smoothed = smoothed * 0.6f + rmsToAmplitude(rms) * 0.4f
                    publishMicAmplitude(smoothed)
                    val secs = vad.elapsedMs / 1000
                    val speechNow = vad.speechDetected
                    if (speechNow) heardSpeechInTurn = true
                    if (secs != lastSecs || (speechNow && !announcedSpeech)) {
                        val prompt = if (speechNow) "正在聆听 · 停顿后自动发送，轻点立即发送" else null
                        announcedSpeech = announcedSpeech || speechNow
                        lastSecs = secs
                        _state.update {
                            it.copy(recordingSeconds = secs, statusPrompt = prompt ?: it.statusPrompt)
                        }
                    }
                    if (commitRequested) {
                        manual = true
                        break
                    }
                    if (vad.shouldCommit) break
                    if (vad.elapsedMs >= MAX_RECORD_MS) break
                    if (!vad.speechDetected && vad.elapsedMs >= NO_SPEECH_TIMEOUT_MS) break
                    if (!vad.speechDetected && zeroFrames >= 150) throw MicUnavailableException("麦克风没有声音")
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
                if (vad.speechDetected || manual) {
                    val start = if (vad.speechDetected) (vad.speechStartFrame - PRE_ROLL_FRAMES).coerceAtLeast(0) * FRAME_BYTES else 0
                    val trailingDrop = if (vad.shouldCommit) ((vad.trailingSilenceMs - 300) / FRAME_MS).coerceAtLeast(0) * FRAME_BYTES else 0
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
                // The system recognizer uses its own capture path — still worth a try.
                fallbackFrom(SolVoiceTier.CLOUD_ASR, continuous, SolVoiceTiers.Failure.MIC_UNAVAILABLE, micError.message.orEmpty())
                return@launch
            }
            val audio = captured
            if (audio == null || audio.size < FRAME_BYTES * MIN_SPEECH_FRAMES) {
                onNoSpeech(continuous, token)
                return@launch
            }

            _state.update {
                it.copy(phase = VoicePhase.CONNECTING, statusPrompt = "正在识别…", recordingSeconds = 0, canCommitRecording = false)
            }
            val result = asrClient.transcribe(
                wav = encodePcm16ToWav(audio, VolcRealtimeProtocol.INPUT_RATE),
                baseUrl = target.baseUrl,
                apiKey = target.apiKey,
                chatModel = target.chatModel,
                preferredModel = target.preferredModel,
            )
            if (token != runToken.get()) return@launch
            when (result) {
                is SolAsrResult.Text -> {
                    val spoken = normalizeVoiceUtterance(result.text)
                    if (spoken.isEmpty()) onNoSpeech(continuous, token) else handleRecognizedUtterance(spoken, token)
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
    // Tier 3 — On-device real-time streaming neural ASR (sherpa-onnx Zipformer-CTC, 0 voice key)
    // ---------------------------------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startLocalNeuralAsr(continuous: Boolean) {
        val token = runToken.incrementAndGet()
        currentTier = SolVoiceTier.LOCAL_NEURAL_ASR
        commitRequested = false
        heardSpeechInTurn = false
        _state.update {
            it.copy(
                phase = VoicePhase.CONNECTING,
                active = true,
                continuousDuplex = continuous,
                micAmplitude = 0f,
                aiAmplitude = 0f,
                partialUserText = "",
                statusPrompt = if (localNeuralAsr.isReady) {
                    if (continuous) "连续对话中 · 直接说话" else "正在聆听 · 实时转写中"
                } else {
                    "正在加载端侧流式语音…"
                },
                engineTag = "内置端侧实时语音 · 免配 API",
                errorMessage = null,
                needsApiKeyConfig = false,
                canCommitRecording = false,
                recordingSeconds = 0,
                tier = SolVoiceTier.LOCAL_NEURAL_ASR.level,
                systemVoiceSheetRequest = 0L,
            )
        }

        voiceJob = scope.launch(Dispatchers.Default) {
            var session: SolLocalNeuralAsr.StreamSession? = null
            var neuralVad: SolLocalNeuralVad.Session? = null
            var neuralDenoiser: SolLocalNeuralDenoiser.Session? = null
            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var focusAcquired = false
            var micError: Throwable? = null
            var lastPartial = ""
            var finalRaw = ""

            try {
                session = localNeuralAsr.openSession()
                neuralVad = runCatching { localNeuralVad.openSession() }.getOrNull()
                neuralDenoiser = runCatching { localNeuralDenoiser.openSession() }.getOrNull()
                if (token != runToken.get() || !isActive) return@launch
                if (session == null) {
                    fallbackFrom(
                        SolVoiceTier.LOCAL_NEURAL_ASR,
                        continuous,
                        SolVoiceTiers.Failure.NO_RECOGNIZER,
                        "local_neural_unavailable",
                    )
                    return@launch
                }

                audioRouter.acquireFocus()
                focusAcquired = true
                recorder = openRecorder(
                    SolLocalNeuralAsr.SAMPLE_RATE,
                    NEURAL_CHUNK_BYTES * 8,
                    listOf(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        MediaRecorder.AudioSource.MIC,
                    ),
                )
                val recSessionId = recorder.audioSessionId
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = runCatching { AcousticEchoCanceler.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = runCatching { NoiseSuppressor.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                }
                if (AutomaticGainControl.isAvailable()) {
                    agc = runCatching { AutomaticGainControl.create(recSessionId)?.apply { enabled = true } }.getOrNull()
                }

                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    throw MicUnavailableException("麦克风被占用")
                }

                _state.update {
                    it.copy(
                        phase = VoicePhase.LISTENING,
                        statusPrompt = if (continuous) "连续对话中 · 直接说话，停顿自动回复" else "正在聆听 · 实时转写中",
                        canCommitRecording = true,
                        recordingSeconds = 0,
                    )
                }

                // Ultra-responsive decoupled mic capture (40ms batched frames) + smart adaptive endpointing:
                // - Dedicated high-priority AudioRecord reader prevents audio buffer stalls while ONNX decodes.
                // - 4+ chars: crisp 360ms silence commit; 2..3 chars: gentle 560ms grace so pauses aren't clipped.
                val vad = SolEnergyVad(
                    frameMs = NEURAL_CHUNK_MS,
                    silenceCommitMs = NEURAL_SILENCE_COMMIT_MS,
                    calibrationFrames = 3,
                )
                val activeRecorder = recorder
                val hwNsEnabled = ns != null
                val micFrames = Channel<Pair<ShortArray, Int>>(capacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
                val readerJob = launch(Dispatchers.IO) {
                    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
                    try {
                        while (isActive && token == runToken.get()) {
                            val buf = ShortArray(NEURAL_CHUNK_SAMPLES)
                            var off = 0
                            while (off < buf.size && isActive && token == runToken.get()) {
                                val n = activeRecorder.read(buf, off, buf.size - off)
                                if (n < 0) throw MicUnavailableException("麦克风音频流中断 ($n)")
                                if (n == 0) {
                                    delay(3L)
                                    continue
                                }
                                off += n
                            }
                            if (!isActive || token != runToken.get()) break
                            micFrames.trySend(buf to off)
                        }
                    } catch (t: Throwable) {
                        if (t !is CancellationException) micError = t
                    } finally {
                        micFrames.close()
                    }
                }
                var smoothed = 0f
                var zeroFrames = 0
                var lastSecs = -1
                var speechHeardByAsr = false
                var announcedSpeech = false
                var lastTextChangeMs = 0

                try {
                    for ((chunk, off) in micFrames) {
                        if (!isActive || token != runToken.get()) break
                        if (_micMuted.value) {
                            publishMicAmplitude(0f)
                            continue
                        }

                        // Stage 1: Skip redundant CPU GTCRN when Android hardware NoiseSuppressor is already active!
                        val cleanChunk = if (hwNsEnabled) chunk else (neuralDenoiser?.denoisePcm16(chunk, off) ?: chunk)
                        val cleanLen = minOf(off, cleanChunk.size)
                        val rms = pcm16Rms(cleanChunk, cleanLen)
                        if (rms == 0f) zeroFrames++ else zeroFrames = 0
                        vad.accept(rms)
                        // Stage 2: Silero VAD v5 neural speech probability detector (<0.5ms)
                        val sileroStep = neuralVad?.acceptPcm16(cleanChunk, cleanLen)
                        smoothed = smoothed * 0.55f + rmsToAmplitude(rms) * 0.45f
                        publishMicAmplitude(smoothed)

                        // Stage 3: Streaming X-ASR 160ms Zipformer2 Transducer (MLAS INT8 CPU)
                        val step = session.feedPcm16(cleanChunk, cleanLen)
                        val normalized = normalizeVoiceUtterance(step.text)
                        if (step.text.isNotBlank()) {
                            speechHeardByAsr = true
                            heardSpeechInTurn = true
                        }

                        val secs = vad.elapsedMs / 1000
                        val partialChanged = normalized.isNotEmpty() && normalized != lastPartial
                        if (partialChanged) {
                            lastPartial = normalized
                            lastTextChangeMs = vad.elapsedMs
                        }
                        val speechNow = (sileroStep?.speechDetected == true) || vad.speechDetected
                        val sileroCommitted = sileroStep?.endpointCommitted == true
                        if (speechNow) heardSpeechInTurn = true
                        if (secs != lastSecs || partialChanged || (speechNow && !announcedSpeech)) {
                            lastSecs = secs
                            announcedSpeech = announcedSpeech || speechNow
                            _state.update {
                                it.copy(
                                    recordingSeconds = secs,
                                    partialUserText = if (normalized.isNotEmpty()) normalized else it.partialUserText,
                                    statusPrompt = when {
                                        normalized.isNotEmpty() -> normalized.take(26)
                                        speechNow -> "正在聆听 · 说完自动响应"
                                        else -> it.statusPrompt
                                    },
                                )
                            }
                        }

                        val quietSinceLastCharMs = vad.elapsedMs - lastTextChangeMs
                        if (commitRequested) break
                        if (sileroCommitted && normalized.length >= 2 && quietSinceLastCharMs >= 90) break
                        if (step.isEndpoint && normalized.length >= 4 && quietSinceLastCharMs >= 110) {
                            finalRaw = step.text
                            break
                        }
                        if (step.isEndpoint && normalized.length in 2..3 && vad.trailingSilenceMs >= 320 && quietSinceLastCharMs >= 130) {
                            finalRaw = step.text
                            break
                        }
                        if (vad.shouldCommit && quietSinceLastCharMs >= 130) {
                            val enoughText = normalized.length >= 4 ||
                                (normalized.length in 2..3 && vad.trailingSilenceMs >= 420) ||
                                vad.trailingSilenceMs >= 580
                            if (enoughText) break
                        }
                        if (vad.elapsedMs >= MAX_RECORD_MS) break
                        if (!vad.speechDetected && !speechHeardByAsr && vad.elapsedMs >= NO_SPEECH_TIMEOUT_MS) break
                        if (!vad.speechDetected && !speechHeardByAsr && zeroFrames >= 70) {
                            throw MicUnavailableException("麦克风没有声音")
                        }
                    }
                } finally {
                    readerJob.cancel()
                    micFrames.close()
                }
                if (micError != null) throw micError!!

                runCatching { aec?.release() }
                aec = null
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
                // Skip redundant 180ms tail decode when Zipformer2 already fired a crisp endpoint!
                if (finalRaw.isBlank()) {
                    finalRaw = session.finish(trailingSilenceMs = SolLocalNeuralAsr.LIVE_TAIL_SILENCE_MS)
                } else {
                    runCatching { session.close() }
                }
                session = null
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                micError = t
            } finally {
                runCatching { session?.close() }
                runCatching { neuralVad?.close() }
                runCatching { neuralDenoiser?.close() }
                runCatching { aec?.release() }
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
                Log.w(TAG, "Local neural ASR mic failed: ${micError.message}")
                fallbackFrom(
                    SolVoiceTier.LOCAL_NEURAL_ASR,
                    continuous,
                    SolVoiceTiers.Failure.MIC_UNAVAILABLE,
                    micError.message.orEmpty(),
                )
                return@launch
            }

            val spoken = normalizeVoiceUtterance(finalRaw).ifEmpty { lastPartial }
            val msSinceTts = (SystemClock.elapsedRealtime() - lastTtsEndedAtMs).coerceAtLeast(0L)
            if (spoken.isEmpty() || isLikelyTtsEcho(spoken, lastSpokenAiText, msSinceTts)) {
                onNoSpeech(continuous, token)
            } else {
                handleRecognizedUtterance(spoken, token)
            }
        }
    }

    private fun commitRecording() {
        when (currentTier) {
            SolVoiceTier.CLOUD_ASR, SolVoiceTier.LOCAL_NEURAL_ASR -> {
                commitRequested = true
                _state.update { it.copy(canCommitRecording = false, statusPrompt = "正在发送…") }
            }
            SolVoiceTier.SYSTEM_RECOGNIZER -> {
                tier3TimerJob?.cancel()
                tier3TimerJob = null
                _state.update { it.copy(canCommitRecording = false, statusPrompt = "正在精准转写…") }
                mainHandler.post { runCatching { fallbackRecognizer?.stopListening() } }
            }
            else -> stop()
        }
    }

    private fun onNoSpeech(continuous: Boolean, token: Int) {
        if (token != runToken.get()) return
        silentTurns++
        if (continuous && silentTurns <= MAX_SILENT_REARMS) {
            _state.update { it.copy(statusPrompt = "没听清，请再说一次") }
            rearmListening(immediate = false)
        } else {
            mainHandler.post { if (token == runToken.get()) enterIdle("没有听到声音 · 轻点光球再说一次") }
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
                statusPrompt = "已识别：${spoken.take(20)}",
            )
        }
        mainHandler.post { dispatchUtterance(spoken, token) }
    }

    private fun dispatchUtterance(spoken: String, token: Int) {
        if (token != runToken.get()) return
        val liveTurn = app.session.liveTurn.value
        val taskRunning = liveTurn?.active == true && liveTurn.conversational != true

        // 0. Ultra-fast <30ms Built-In On-Device Instant Voice Brain (0 cloud API calls!)
        if (!taskRunning) {
            val local = SolOnDeviceVoiceBrain.tryHandleInstantLocal(
                app = app,
                rawUtterance = spoken,
                allowDeviceControl = !chatOnlyMode,
            )
            if (local.handled && local.replyText.isNotBlank()) {
                _state.update { it.copy(liveAiText = local.replyText, engineTag = "内置端侧实时语音 · 免配 API") }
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
                speakThenContinue("好的，已停止。", token)
            }
            UtteranceRoute.STEER_TASK -> {
                app.session.steerCurrent(spoken, laneAlias = SolMeshClient.DEFAULT_MODEL)
                pendingSpokenTurnId = liveTurn?.id ?: pendingSpokenTurnId
                _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "已实时引导：${spoken.take(18)}") }
            }
            UtteranceRoute.DEVICE_TASK -> {
                val hasCloud = runCatching { app.hasConfiguredModelApi() }.getOrDefault(false)
                if (hasCloud) {
                    submitVoiceTask(spoken)
                } else {
                    val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = true)
                    _state.update { it.copy(liveAiText = localReply, engineTag = "内置端侧实时语音 · 免配 API") }
                    speakThenContinue(localReply, token)
                }
            }
            UtteranceRoute.CHAT -> answerConversationally(spoken, token)
            UtteranceRoute.IGNORE -> onNoSpeech(_state.value.continuousDuplex, token)
        }
    }

    private fun submitVoiceTask(spoken: String) {
        _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "正在执行：${spoken.take(20)}") }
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
        // Built-in Compact On-Device Realtime Voice Mode: if NO cloud API key is configured,
        // respond IMMEDIATELY locally via SolOnDeviceVoiceBrain + bundled 29MB neural VITS TTS!
        val hasCloudModel = runCatching { app.hasConfiguredModelApi() }.getOrDefault(false)
        if (!hasCloudModel) {
            val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = !chatOnlyMode)
            _state.update { it.copy(liveAiText = localReply, engineTag = "内置端侧实时语音 · 免配 API") }
            speakThenContinue(localReply, token)
            return
        }

        _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = "Sol 正在思考…") }
        // Stream clause-by-clause directly into on-device neural TTS as tokens arrive from DeepSeek/Claude/etc.,
        // cutting time-to-first-audio from ~3s down to ~0.7s (rivaling native full-duplex S2S!).
        val useStreamingTts = SolLocalNeuralTts.isAvailable(app)
        val clauseLock = Any()
        val clauseBuf = StringBuilder()
        val fullLive = StringBuilder()
        var streamHandle: SolVoiceTts.StreamHandle? = null
        var streamedAnyClause = false

        fun ensureStreamStarted() {
            if (streamHandle != null) return
            publishMicAmplitude(0f, force = true)
            _state.update {
                it.copy(
                    phase = VoicePhase.SPEAKING,
                    statusPrompt = "Sol 正在回答 · 轻点光球可打断",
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
            streamHandle = tts.startStreamingSession {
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
                            activeHandle.finish()
                            if (!hadStreamed && !enqueuedTail) speakThenContinue(reply, token)
                        } else {
                            speakThenContinue(reply, token)
                        }
                    }
                    error == SolMeshClient.MISSING_API_KEY_MESSAGE -> {
                        val activeHandle = synchronized(clauseLock) { streamHandle }
                        if (activeHandle != null) {
                            activeHandle.finish()
                            tts.stop()
                        }
                        val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = !chatOnlyMode)
                        _state.update { it.copy(liveAiText = localReply, engineTag = "内置端侧实时语音 · 免配 API") }
                        speakThenContinue(localReply, token)
                    }
                    else -> {
                        val activeHandle = synchronized(clauseLock) { streamHandle }
                        if (activeHandle != null) {
                            activeHandle.finish()
                            tts.stop()
                        }
                        val localReply = SolOnDeviceVoiceBrain.converseLocally(app, spoken, inTaskMode = !chatOnlyMode)
                        _state.update { it.copy(liveAiText = localReply, engineTag = "内置端侧实时语音 · 离线接管") }
                        speakThenContinue(localReply, token)
                    }
                }
            }
        }.isSuccess
        if (!started) {
            synchronized(clauseLock) { streamHandle }?.finish()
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
            val useStreamingTts = SolLocalNeuralTts.isAvailable(app)
            var streamHandle: SolVoiceTts.StreamHandle? = null
            var streamedAnyClause = false

            fun ensureDirectStreamStarted() {
                if (streamHandle != null) return
                publishMicAmplitude(0f, force = true)
                _state.update {
                    it.copy(
                        phase = VoicePhase.SPEAKING,
                        statusPrompt = "Sol 正在回答 · 轻点光球可打断",
                        micAmplitude = 0f,
                    )
                }
                streamHandle = tts.startStreamingSession {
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
                synchronized(clauseLock) { streamHandle }?.finish()
                return@launch
            }
            if (reply.isEmpty()) {
                synchronized(clauseLock) { streamHandle }?.finish()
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
                activeHandle.finish()
                if (!hadStreamed && !enq) speakThenContinue(reply, token)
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
                statusPrompt = "Sol 正在回答 · 轻点光球可打断",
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
            _state.update { it.copy(phase = VoicePhase.EXECUTING, aiAmplitude = 0f, statusPrompt = "正在为你执行 · 轻点光球可语音引导") }
            return
        }
        if (st.continuousDuplex) rearmListening(immediate = false, postTts = postTts)
        else enterIdle("说出你的指令")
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
                        when {
                            target != null -> startCloudAsrTurn(target, continuous)
                            SolLocalNeuralAsr.isAvailable(app) -> startLocalNeuralAsr(continuous)
                            else -> startSystemRecognizer(continuous)
                        }
                    }
                    SolVoiceTier.LOCAL_NEURAL_ASR -> startLocalNeuralAsr(continuous)
                    SolVoiceTier.SYSTEM_RECOGNIZER -> startSystemRecognizer(continuous)
                    SolVoiceTier.REALTIME_S2S -> _state.update { it.copy(phase = VoicePhase.LISTENING, statusPrompt = "正在聆听…") }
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
                    val overridable = if (currentTier == SolVoiceTier.REALTIME_S2S) st.phase != VoicePhase.SPEAKING
                    else st.phase == VoicePhase.EXECUTING
                    if (st.active && overridable) {
                        _state.update { it.copy(phase = VoicePhase.EXECUTING, statusPrompt = turn.statusHint.ifBlank { "正在为你执行…" }.take(28)) }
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
                    (outcome.turnId == lastActiveTurnId && st.active && st.phase == VoicePhase.EXECUTING && currentTier != SolVoiceTier.REALTIME_S2S)
                if (!ours) return@collect
                pendingSpokenTurnId = null
                if (outcome.needsApiKeyConfig) {
                    mainHandler.post {
                        showVoiceError("请先配置 API Key · 才能执行任务", outcome.error ?: SolMeshClient.MISSING_API_KEY_MESSAGE, needsApiKeyConfig = true)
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
                statusPrompt = if (it.statusPrompt.startsWith("已切换")) "${it.statusPrompt} · 请说话" else "正在聆听…",
                engineTag = if (kind == RecognizerKind.ON_DEVICE) "端侧语音识别" else "系统语音识别",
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
                if (token == runToken.get()) _state.update { it.copy(statusPrompt = "正在聆听 · 说完稍停即可") }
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
                    _state.update { it.copy(micAmplitude = 0f, canCommitRecording = false, statusPrompt = "正在精准转写…") }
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
                if (partial.isNotEmpty()) _state.update { it.copy(partialUserText = partial, statusPrompt = "正在识别：${partial.take(24)}") }
            }
            override fun onResults(results: Bundle?) {
                if (token != runToken.get()) return
                tier3TimerJob?.cancel()
                tier3TimerJob = null
                val raw = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    ?: _state.value.partialUserText
                destroyRecognizer()
                val spoken = normalizeVoiceUtterance(raw.orEmpty())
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
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_300L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_000L)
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
            enterIdle("说出你的指令")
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
                    engineTag = "系统语音输入",
                    statusPrompt = "正在打开系统语音输入…",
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
        for (source in sources) {
            val rec = runCatching {
                AudioRecord(source, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
            }.onFailure { lastError = it }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
            Log.w(TAG, "AudioRecord source $source uninitialized, trying next")
            runCatching { rec.release() }
        }
        throw MicUnavailableException("麦克风初始化失败${lastError?.message?.let { "：$it" }.orEmpty()}")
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

        private const val FRAME_MS = 20
        private const val FRAME_BYTES = VolcRealtimeProtocol.INPUT_RATE * 2 * FRAME_MS / 1000 // 640
        private const val NEURAL_CHUNK_MS = 40
        private const val NEURAL_CHUNK_SAMPLES = SolLocalNeuralAsr.SAMPLE_RATE * NEURAL_CHUNK_MS / 1000 // 640 (40ms -> 2x fewer JNI/ONNX calls)
        private const val NEURAL_CHUNK_BYTES = NEURAL_CHUNK_SAMPLES * 2 // 1280
        private const val SILENCE_COMMIT_MS = 1_100
        private const val NEURAL_SILENCE_COMMIT_MS = 280
        private const val PRE_ROLL_FRAMES = 15 // 300 ms before detected speech onset
        private const val MIN_SPEECH_FRAMES = 10 // 200 ms
        private const val MAX_RECORD_MS = 30_000
        private const val NO_SPEECH_TIMEOUT_MS = 12_000
        private const val MAX_SILENT_REARMS = 5
        private const val REARM_DELAY_MS = 60L
        private const val BARGE_IN_REARM_MS = 60L
        private const val POST_TTS_MIC_GATE_MS = 120L
        private const val TTS_ECHO_WINDOW_MS = 1_500L
        private const val PREWARM_DELAY_MS = 350L
        private const val PARTIAL_PROMOTE_MS = 2_200L
        private const val SPEECH_END_GRACE_MS = 450L
        private const val CHAT_TIMEOUT_MS = 25_000L
        private const val MAX_CHAT_HISTORY = 8
        private const val AMPLITUDE_STATE_INTERVAL_MS = 66L // ~15 Hz state updates; Canvas uses dedicated 50Hz/30Hz flows

        private const val REALTIME_VOICE_SYSTEM_PROMPT =
            "你是 Sol Next，用户的全双工实时语音 AI 行动伙伴。风格干练、极简、自然。" +
                "当用户要求你操作手机、打开 App、在应用内找商品/商家、搜索、点按滑动、查电量/存储、发微信、设闹钟、拨打电话、读屏翻译或玩游戏，或在任务执行页下达后续操作时，" +
                "只回复 4~8 个字极简确认（例如「好的，马上找」「收到，正在打开」「明白，马上处理」），绝不啰嗦、不展开科普、不重复指令，实际操控会由 Sol Next 行动引擎同步执行并汇报简洁结果；" +
                "只有纯闲聊或知识问答时，才用 1~2 句简洁自然地回答。"

        internal const val VOICE_CHAT_SYSTEM_PROMPT =
            "你是 Sol Next，用户的语音 AI 伙伴，你的回答会被直接朗读出来。用自然口语化的简体中文回答，" +
                "简洁有温度（通常 1~2 句，不超过 60 字），不要使用 Markdown、列表、表情符号、代码或链接。" +
                "如果用户的问题需要操作手机，就简短告诉他你可以帮他去做。"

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
            // Convert spoken digit sequences (e.g. "五零九零" -> "5090", "一零零八六" -> "10086") cleanly!
            s = SPOKEN_DIGIT_SEQ.replace(s) { m ->
                m.value.map { ch -> SPOKEN_DIGITS[ch] ?: ch }.joinToString("")
            }
            // Whisper often hallucinates sign-offs on near-silent clips.
            if (WHISPER_HALLUCINATION.matches(s)) return ""
            return s.trim().trimEnd('。', '.').trim()
        }

        private val SPOKEN_DIGITS = mapOf(
            '零' to '0', '〇' to '0', '洞' to '0',
            '一' to '1', '幺' to '1',
            '二' to '2', '两' to '2',
            '三' to '3', '四' to '4', '五' to '5',
            '六' to '6', '七' to '7', '八' to '8', '九' to '9',
        )
        private val SPOKEN_DIGIT_SEQ = Regex("""[零〇一幺二三四五六七八九]{3,15}""")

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
            .replace(Regex("""```[\s\S]*?```"""), "，详细内容已显示在屏幕上。")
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
                return if (verified) "已处理完成。" else "操作未完成，请看屏幕。"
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
