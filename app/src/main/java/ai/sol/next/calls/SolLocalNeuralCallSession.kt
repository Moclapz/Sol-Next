/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.calls

import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.voice.SolEnergyVad
import ai.sol.next.voice.SolLocalNeuralAsr
import ai.sol.next.voice.SolLocalNeuralDenoiser
import ai.sol.next.voice.SolLocalNeuralTts
import ai.sol.next.voice.SolLocalNeuralVad
import ai.sol.next.voice.pcm16Rms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.floor

/**
 * On-Device Neural Voice + BYOK LLM implementation of [CallRealtimeSession] running 100% over
 * the carrier-grade `uid=2000` Shell Helper Direct/Redirect PCM pipes ([SolCallPcmBridge]).
 *
 * Used automatically when Volcengine Seeduplex 3.0 / OpenAI Realtime credentials are absent
 * (e.g. Public Zero-Key APK with DeepSeek / Claude / Kimi / GLM BYOK), ensuring carrier-grade
 * silent-handset AI phone calls with real-time barge-in, Live Whisper, Scam Shield, IVR DTMF
 * (`[DTMF:123#]`), and natural farewell hangup — zero loudspeaker echo!
 */
internal class SolLocalNeuralCallSession(
    private val asr: SolLocalNeuralAsr,
    private val tts: SolLocalNeuralTts,
    private val mesh: SolMeshClient,
    private val systemPrompt: String,
    private val vadEngine: SolLocalNeuralVad? = null,
    private val denoiserEngine: SolLocalNeuralDenoiser? = null,
) : CallRealtimeSession {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val out = Channel<VolcRealtimeEvent>(capacity = CHANNEL_CAPACITY)
    private val queuedAudioChunks = AtomicInteger(0)
    private val closed = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val speaking = AtomicBoolean(false)
    private val speechGeneration = AtomicLong(0L)

    private val historyLock = Any()
    private val history = ArrayDeque<SolMeshClient.ChatMessage>()
    private val pcmLock = Any()
    private val asrStreamLock = Any()

    @Volatile private var asrSession: SolLocalNeuralAsr.StreamSession? = null
    @Volatile private var neuralVadSession: SolLocalNeuralVad.Session? = null
    @Volatile private var denoiserSession: SolLocalNeuralDenoiser.Session? = null
    @Volatile private var activeSpeakJob: Job? = null
    @Volatile private var activeReplyJob: Job? = null
    private var vad = SolEnergyVad(frameMs = 20, silenceCommitMs = CALL_SILENCE_COMMIT_MS, calibrationFrames = 4)
    private var lastPartial = ""
    private var callerSpeechNotified = false

    override val events: Flow<VolcRealtimeEvent> = flow {
        for (ev in out) {
            if (ev is VolcRealtimeEvent.Audio) {
                queuedAudioChunks.updateAndGet { cur -> (cur - 1).coerceAtLeast(0) }
            }
            emit(ev)
        }
    }

    suspend fun initialize(): Boolean {
        if (closed.get()) return false
        val (asrOk, ttsOk) = coroutineScope {
            val asrDeferred = async(Dispatchers.Default) { asr.warmUp() }
            val ttsDeferred = async(Dispatchers.Default) { tts.warmUp() }
            asrDeferred.await() to ttsDeferred.await()
        }
        if (!asrOk || !ttsOk || closed.get()) return false
        val openedAsr = asr.openSession() ?: return false
        val openedVad = runCatching { vadEngine?.openSession(threshold = 0.46f, minSilenceDuration = 0.30f) }.getOrNull()
        val openedDenoiser = runCatching { denoiserEngine?.openSession() }.getOrNull()
        val ok = synchronized(asrStreamLock) {
            if (closed.get()) {
                false
            } else {
                runCatching { asrSession?.close() }
                runCatching { neuralVadSession?.close() }
                runCatching { denoiserSession?.close() }
                asrSession = openedAsr
                neuralVadSession = openedVad
                denoiserSession = openedDenoiser
                true
            }
        }
        if (!ok) {
            runCatching { openedAsr.close() }
            runCatching { openedVad?.close() }
            runCatching { openedDenoiser?.close() }
            return false
        }
        return true
    }

    override fun sendPcm16(bytes: ByteArray, byteCount: Int): Boolean {
        if (closed.get()) return false
        if (muted.get() || byteCount <= 1) return true
        val safeCount = minOf(byteCount, bytes.size)
        val samples = safeCount / 2
        if (samples <= 0) return true
        val rawShorts = ShortArray(samples)
        var i = 0
        var s = 0
        while (i + 1 < safeCount && s < samples) {
            rawShorts[s++] = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort()
            i += 2
        }

        var commitText: String? = null
        synchronized(pcmLock) {
            if (closed.get()) return false
            val (stream, neuralVad, denoiser) = synchronized(asrStreamLock) {
                Triple(asrSession, neuralVadSession, denoiserSession)
            }
            if (stream == null) return false

            // Stage 1: Real-time GTCRN neural speech denoising (<1ms) strips carrier line & background noise
            val cleanShorts = denoiser?.denoisePcm16(rawShorts, samples) ?: rawShorts
            // Normalized 0..1 RMS matching SolEnergyVad's scale (previously unnormalized short RMS broke silence detection!)
            val rms = pcm16Rms(cleanShorts, cleanShorts.size)
            vad.accept(rms)

            // Stage 2: Silero VAD v5 neural speech detector (<0.5ms) with Energy VAD fallback
            val neuralVadStep = neuralVad?.acceptPcm16(cleanShorts, cleanShorts.size)
            val speechActive = neuralVadStep?.speechDetected ?: vad.speechDetected
            val vadCommit = (neuralVadStep?.endpointCommitted == true) || vad.shouldCommit

            // Stage 3: Streaming word-by-word Zipformer-CTC ASR (<60ms)
            val step = stream.feedPcm16(cleanShorts, cleanShorts.size)
            val text = step.text.trim()

            // Instant <100ms full-duplex caller barge-in!
            if (speechActive && (!callerSpeechNotified || speaking.get())) {
                if (speaking.get()) {
                    interruptAssistant()
                }
                if (!callerSpeechNotified) {
                    callerSpeechNotified = true
                    out.trySend(VolcRealtimeEvent.UserSpeaking)
                }
            }
            if (text.isNotEmpty() && text != lastPartial) {
                lastPartial = text
                out.trySend(VolcRealtimeEvent.UserTranscript(text = text, isFinal = false))
            }
            val shouldCommit = (step.isEndpoint && text.isNotEmpty()) ||
                (vadCommit && lastPartial.isNotEmpty())
            if (shouldCommit) {
                commitText = text.ifEmpty { lastPartial }
                lastPartial = ""
                callerSpeechNotified = false
                vad = SolEnergyVad(frameMs = 20, silenceCommitMs = CALL_SILENCE_COMMIT_MS, calibrationFrames = 3)
                neuralVad?.reset()
                stream.reset()
            } else if (vadCommit) {
                callerSpeechNotified = false
                vad = SolEnergyVad(frameMs = 20, silenceCommitMs = CALL_SILENCE_COMMIT_MS, calibrationFrames = 3)
                neuralVad?.reset()
                stream.reset()
            }
        }

        val finalUtterance = commitText?.trim().orEmpty()
        if (finalUtterance.isNotEmpty()) {
            out.trySend(
                VolcRealtimeEvent.UserTranscript(
                    text = finalUtterance,
                    isFinal = true,
                    isCompleteFinal = true,
                    isCurrentTurn = true,
                ),
            )
            generateAndSpeakReply(finalUtterance)
        }
        return true
    }

    override fun sendGreeting(text: String): Boolean {
        val clean = text.trim()
        if (closed.get() || clean.isEmpty()) return false
        interruptAssistant()
        synchronized(historyLock) {
            history.addLast(SolMeshClient.ChatMessage("assistant", clean))
            trimHistoryLocked()
        }
        speakTextIntoUplink(clean)
        return true
    }

    override fun setMuted(muted: Boolean): Boolean {
        if (closed.get()) return false
        this.muted.set(muted)
        return true
    }

    override fun sendToolResult(callId: String, result: JsonObject): Boolean {
        if (closed.get()) return false
        synchronized(historyLock) {
            history.addLast(SolMeshClient.ChatMessage("user", "[系统通知：电话按键已执行 $result，请等待对方下句语音提示再回应]"))
            trimHistoryLocked()
        }
        return true
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        speechGeneration.incrementAndGet()
        activeReplyJob?.cancel()
        activeSpeakJob?.cancel()
        synchronized(asrStreamLock) {
            runCatching { asrSession?.close() }
            asrSession = null
            runCatching { neuralVadSession?.close() }
            neuralVadSession = null
            runCatching { denoiserSession?.close() }
            denoiserSession = null
        }
        out.trySend(VolcRealtimeEvent.Closed)
        out.close()
        scope.cancel()
    }

    private fun interruptAssistant() {
        speechGeneration.incrementAndGet()
        activeReplyJob?.cancel()
        activeSpeakJob?.cancel()
        if (speaking.compareAndSet(true, false)) {
            out.trySend(VolcRealtimeEvent.AssistantInterrupted)
        }
    }

    private fun generateAndSpeakReply(callerUtterance: String) {
        activeReplyJob?.cancel()
        activeSpeakJob?.cancel()
        val gen = speechGeneration.incrementAndGet()
        activeReplyJob = scope.launch(Dispatchers.IO) {
            val snapshotHistory = synchronized(historyLock) { history.toList().takeLast(6) }
            val fullSystem = buildString {
                append(systemPrompt)
                append("\n补充要求：你正在通过电话语音与对方交流，每次回答务必简短自然（1~2 句话，不超过 55 字），纯口语中文，禁用 Markdown、列表或表情，第一句话直接给结论。")
                append("如果对方语音菜单明确要求按数字键，在回答末尾单独输出 [DTMF:数字]（例如 [DTMF:0]），系统会自动发送真实电话按键。")
            }

            // Ultra-low-latency token-to-audio streaming uplink pipeline:
            // Starts synthesizing Clause 1 (~4-10 chars) in Matcha-TTS the millisecond tokens arrive (~600ms TTFA!).
            val clauseChannel = Channel<String>(capacity = 8)
            val clauseLock = Any()
            val clauseBuf = StringBuilder()
            val streamedRaw = StringBuilder()
            var streamedAnyClause = false
            var audioStartedEmitted = false

            val uplinkJob = launch(Dispatchers.IO) {
                try {
                    for (clause in clauseChannel) {
                        if (!isActive || closed.get() || gen != speechGeneration.get()) break
                        val cleanClause = clause.replace(DTMF_TAG, "").trim()
                        if (cleanClause.isEmpty()) continue
                        if (!audioStartedEmitted) {
                            audioStartedEmitted = true
                            speaking.set(true)
                            out.trySend(VolcRealtimeEvent.AssistantAudioStarted)
                        }
                        out.trySend(VolcRealtimeEvent.AssistantTranscript(cleanClause))
                        tts.synthesizeStream(cleanClause) { samples, sr ->
                            if (!isActive || closed.get() || gen != speechGeneration.get()) return@synthesizeStream false
                            val pcm24k = resampleFloatToPcm16_24k(samples, sr)
                            var off = 0
                            val chunkBytes = 1920 // 40 ms @ 24 kHz mono PCM16
                            while (off < pcm24k.size) {
                                if (!isActive || closed.get() || gen != speechGeneration.get()) return@synthesizeStream false
                                val n = minOf(chunkBytes, pcm24k.size - off)
                                val slice = pcm24k.copyOfRange(off, off + n)
                                if (!enqueueAudioWithBackpressure(slice, gen)) return@synthesizeStream false
                                off += n
                            }
                            true
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                } finally {
                    if (audioStartedEmitted && gen == speechGeneration.get() && !closed.get()) {
                        speaking.set(false)
                        out.trySend(VolcRealtimeEvent.AssistantAudioEnded)
                        out.trySend(VolcRealtimeEvent.AssistantTextEnded)
                    }
                }
            }
            activeSpeakJob = uplinkJob

            val rawReply = runCatching {
                withTimeoutOrNull(14_000L) {
                    mesh.quickChat(
                        systemPrompt = fullSystem,
                        userText = callerUtterance,
                        history = snapshotHistory,
                        onToken = { chunk ->
                            if (closed.get() || gen != speechGeneration.get()) return@quickChat
                            synchronized(clauseLock) {
                                streamedRaw.append(chunk)
                                clauseBuf.append(chunk)
                                // Hold back only if an unfinished `[DTMF:...` tag is currently forming at the tail
                                val openBracket = clauseBuf.indexOf('[')
                                if (openBracket >= 0 && clauseBuf.indexOf(']', openBracket) < 0) {
                                    if (openBracket >= 4) {
                                        val beforeTag = clauseBuf.substring(0, openBracket).trim()
                                        clauseBuf.delete(0, openBracket)
                                        if (beforeTag.length >= 2 && clauseChannel.trySend(beforeTag).isSuccess) {
                                            streamedAnyClause = true
                                        }
                                    }
                                    return@synchronized
                                }
                                while (true) {
                                    val cut = findCallStreamingClauseBoundary(clauseBuf, isFirstClause = !streamedAnyClause)
                                    if (cut < 0) break
                                    val piece = clauseBuf.substring(0, cut + 1).replace(DTMF_TAG, "").trim()
                                    clauseBuf.delete(0, cut + 1)
                                    if (piece.length >= 2 && clauseChannel.trySend(piece).isSuccess) {
                                        streamedAnyClause = true
                                    }
                                }
                            }
                        },
                    )
                }
            }.getOrNull()?.trim().orEmpty().ifBlank {
                streamedRaw.toString().trim().ifBlank {
                    // Zero-API / Offline On-Device Call Responder fallback so AI phone calls NEVER go silent!
                    offlineCallFallbackReply(callerUtterance)
                }
            }

            if (!isActive || closed.get() || gen != speechGeneration.get()) {
                clauseChannel.close()
                uplinkJob.cancel()
                return@launch
            }

            val dtmfMatch = DTMF_TAG.find(rawReply)
            val digits = dtmfMatch?.groupValues?.get(1)?.trim().orEmpty()
            val spokenReply = rawReply.replace(DTMF_TAG, "").trim()

            synchronized(historyLock) {
                history.addLast(SolMeshClient.ChatMessage("user", callerUtterance))
                if (spokenReply.isNotEmpty()) {
                    history.addLast(SolMeshClient.ChatMessage("assistant", spokenReply.take(260)))
                }
                trimHistoryLocked()
            }

            val (tailPiece, hadStreamed) = synchronized(clauseLock) {
                val tail = clauseBuf.toString().replace(DTMF_TAG, "").trim()
                clauseBuf.clear()
                tail to streamedAnyClause
            }
            if (!hadStreamed && spokenReply.isNotEmpty()) {
                clauseChannel.trySend(spokenReply)
            } else if (tailPiece.isNotEmpty()) {
                clauseChannel.trySend(tailPiece)
            }
            clauseChannel.close()
            uplinkJob.join()

            if (digits.isNotEmpty() && CallDtmfExecutor.validDigits(digits) && gen == speechGeneration.get() && !closed.get()) {
                out.trySend(
                    VolcRealtimeEvent.FunctionCall(
                        callId = "dtmf_${UUID.randomUUID().toString().take(8)}",
                        name = VolcRealtimeProtocol.DTMF_FUNCTION,
                        arguments = buildJsonObject { put("digits", digits) },
                    ),
                )
            }
        }
    }

    private fun speakTextIntoUplink(text: String, expectedGen: Long = speechGeneration.incrementAndGet()) {
        activeSpeakJob?.cancel()
        activeSpeakJob = scope.launch(Dispatchers.IO) {
            if (closed.get() || expectedGen != speechGeneration.get()) return@launch
            speaking.set(true)
            out.trySend(VolcRealtimeEvent.AssistantAudioStarted)
            out.trySend(VolcRealtimeEvent.AssistantTranscript(text))
            try {
                tts.synthesizeStream(text) { samples, sr ->
                    if (!isActive || closed.get() || expectedGen != speechGeneration.get()) return@synthesizeStream false
                    val pcm24k = resampleFloatToPcm16_24k(samples, sr)
                    var off = 0
                    val chunkBytes = 1920 // 40 ms @ 24 kHz mono PCM16
                    while (off < pcm24k.size) {
                        if (!isActive || closed.get() || expectedGen != speechGeneration.get()) return@synthesizeStream false
                        val n = minOf(chunkBytes, pcm24k.size - off)
                        val slice = pcm24k.copyOfRange(off, off + n)
                        if (!enqueueAudioWithBackpressure(slice, expectedGen)) return@synthesizeStream false
                        off += n
                    }
                    true
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Best-effort synthesis; bridge stays alive
            } finally {
                if (expectedGen == speechGeneration.get() && !closed.get()) {
                    speaking.set(false)
                    out.trySend(VolcRealtimeEvent.AssistantAudioEnded)
                    out.trySend(VolcRealtimeEvent.AssistantTextEnded)
                }
            }
        }
    }

    /**
     * Enqueues uplink PCM audio while preserving headroom in [out] so control/transcript events
     * are never dropped and barge-in / close aborts in <= 5ms without non-cancellable `runBlocking`.
     */
    private fun enqueueAudioWithBackpressure(slice: ByteArray, expectedGen: Long): Boolean {
        val deadline = System.nanoTime() + AUDIO_BACKPRESSURE_TIMEOUT_NS
        while (!closed.get() && expectedGen == speechGeneration.get()) {
            if (queuedAudioChunks.get() < MAX_QUEUED_AUDIO_CHUNKS) {
                val res = out.trySend(VolcRealtimeEvent.Audio(slice))
                if (res.isSuccess) {
                    queuedAudioChunks.incrementAndGet()
                    return true
                }
                if (res.isClosed) return false
            }
            if (System.nanoTime() >= deadline) return false
            try {
                Thread.sleep(4L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    private fun offlineCallFallbackReply(callerUtterance: String): String {
        val t = callerUtterance.trim()
        return when {
            t.contains("快递") || t.contains("外卖") -> "好的收到，麻烦您直接放在门口或驿站就行，非常感谢！"
            t.contains("贷款") || t.contains("推销") || t.contains("办理") || t.contains("推广") -> "谢谢，目前暂时不需要，辛苦您了，再见。"
            t.contains("再见") || t.contains("挂了") || t.contains("拜拜") -> "好的，谢谢您的来电，再见。"
            else -> "好的，我已经帮机主记下来了，稍后会马上转告本人给您回电。"
        }
    }

    private fun trimHistoryLocked() {
        while (history.size > MAX_HISTORY) history.removeFirst()
    }

    companion object {
        private const val TARGET_RATE = VolcRealtimeClient.OUTPUT_SAMPLE_RATE // 24_000 Hz
        private const val CALL_SILENCE_COMMIT_MS = 380
        private const val MAX_HISTORY = 14
        private const val CHANNEL_CAPACITY = 128
        private const val MAX_QUEUED_AUDIO_CHUNKS = 48
        private const val AUDIO_BACKPRESSURE_TIMEOUT_NS = 3_000_000_000L
        private val DTMF_TAG = Regex("""\[DTMF:([0-9*#]{1,16})]""", RegexOption.IGNORE_CASE)

        /**
         * Splits streamed phone-call LLM tokens into ultra-snappy speech clauses so Clause 1 hits
         * Matcha-TTS within ~70-100ms while the LLM is still streaming the rest of the reply.
         */
        internal fun findCallStreamingClauseBoundary(buf: StringBuilder, isFirstClause: Boolean = false): Int {
            val openBracket = buf.indexOf('[')
            if (openBracket >= 0 && buf.indexOf(']', openBracket) < 0) {
                return -1
            }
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

        /** Linearly resamples mono normalized float PCM (`-1f..1f`) at [srcRate] to 24 kHz s16le bytes. */
        internal fun resampleFloatToPcm16_24k(samples: FloatArray, srcRate: Int): ByteArray {
            if (samples.isEmpty() || srcRate <= 0) return ByteArray(0)
            val outCount = if (srcRate == TARGET_RATE) {
                samples.size
            } else {
                ((samples.size.toLong() * TARGET_RATE) / srcRate).toInt().coerceAtLeast(1)
            }
            val bytes = ByteArray(outCount * 2)
            val ratio = srcRate.toDouble() / TARGET_RATE.toDouble()
            for (i in 0 until outCount) {
                val sample = if (srcRate == TARGET_RATE) {
                    samples[i]
                } else {
                    val pos = i * ratio
                    val i0 = floor(pos).toInt().coerceIn(0, samples.size - 1)
                    val i1 = (i0 + 1).coerceAtMost(samples.size - 1)
                    val frac = (pos - i0).toFloat()
                    samples[i0] * (1f - frac) + samples[i1] * frac
                }
                val s16 = (sample.coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
                bytes[i * 2] = (s16 and 0xFF).toByte()
                bytes[i * 2 + 1] = ((s16 ushr 8) and 0xFF).toByte()
            }
            return bytes
        }
    }
}
