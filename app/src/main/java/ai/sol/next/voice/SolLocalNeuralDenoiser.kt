/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.voice

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiserConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 100% On-Device Real-Time Neural Speech Denoiser powered by `sherpa-onnx` + **GTCRN** (`523 KB`).
 *
 * Runs at `<1ms` per 16 kHz audio chunk on ARM64 mobile CPUs, stripping wind, fan, traffic, cafe,
 * and telephone carrier line noise BEFORE Silero VAD v5 and Zipformer-CTC Streaming ASR!
 *
 * Pools one prewarmed native `OnlineSpeechDenoiser` instance across consecutive voice turns via
 * `reset()` for 0ms turn-to-turn cold start and zero native handle leaks.
 */
class SolLocalNeuralDenoiser(context: Context) {

    private val appContext = context.applicationContext

    /** Preloads one GTCRN ONNX instance into the process-wide pool on `Dispatchers.Default` (never Main thread). */
    suspend fun warmUp(): Boolean = withContext(Dispatchers.Default) {
        if (sharedShutdownRequested) return@withContext false
        synchronized(poolLock) {
            if (sharedPooled != null) return@withContext true
        }
        val created = createNativeDenoiser() ?: return@withContext false
        val excess = synchronized(poolLock) {
            if (sharedShutdownRequested || sharedPooled != null) {
                created
            } else {
                sharedPooled = created
                null
            }
        }
        if (excess != null) runCatching { excess.release() }
        true
    }

    fun openSession(): Session? {
        if (isMainThread()) {
            Log.w(TAG, "Refusing to create GTCRN denoiser on Main thread")
            return null
        }
        if (sharedShutdownRequested) return null
        val reused = synchronized(poolLock) { sharedPooled.also { sharedPooled = null } }
        if (reused != null) {
            runCatching { reused.reset() }
            return Session(reused, ::returnToPoolOrRelease)
        }
        val created = createNativeDenoiser() ?: return null
        return Session(created, ::returnToPoolOrRelease)
    }

    fun shutdown() {
        sharedShutdownRequested = true
        val toRelease = synchronized(poolLock) { sharedPooled.also { sharedPooled = null } }
        if (toRelease != null) runCatching { toRelease.release() }
    }

    private fun returnToPoolOrRelease(denoiser: OnlineSpeechDenoiser) {
        val shouldKeep = synchronized(poolLock) {
            if (!sharedShutdownRequested && sharedPooled == null) {
                runCatching { denoiser.reset() }
                sharedPooled = denoiser
                true
            } else {
                false
            }
        }
        if (!shouldKeep) {
            runCatching { denoiser.release() }
        }
    }

    private fun createNativeDenoiser(): OnlineSpeechDenoiser? {
        val now = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        if (now > 0L && now < sharedInitFailedUntilMs) return null
        if (!isAvailable(appContext)) return null
        var lastError: Throwable? = null
        for (provider in SolNeuralExecutionProvider.int8ProviderCascade()) {
            val cfg = OnlineSpeechDenoiserConfig(
                model = OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(
                        model = "$DENOISER_ASSET_DIR/$MODEL_FILE",
                    ),
                    numThreads = 1,
                    debug = false,
                    provider = provider,
                ),
            )
            val created = runCatching {
                val denoiser = OnlineSpeechDenoiser(assetManager = appContext.assets, config = cfg)
                sharedActiveProvider = provider
                Log.i(TAG, "Initialized on-device GTCRN neural speech denoiser (provider=$provider, sr=${denoiser.sampleRate})")
                denoiser
            }.onFailure { err ->
                lastError = err
                Log.w(TAG, "GTCRN denoiser init failed on provider=$provider (${err.message}); trying fallback")
            }.getOrNull()
            if (created != null) return created
        }
        sharedInitFailedUntilMs = now + INIT_RETRY_COOLDOWN_MS
        Log.w(TAG, "Failed to initialize GTCRN denoiser across all providers: ${lastError?.message}")
        return null
    }

    class Session internal constructor(
        private val denoiser: OnlineSpeechDenoiser,
        private val onRelease: (OnlineSpeechDenoiser) -> Unit = { runCatching { it.release() } },
    ) : AutoCloseable {
        private val lock = Any()
        private val closed = AtomicBoolean(false)
        private var scratchFloats = FloatArray(512)

        /** Denoises 16-bit mono 16 kHz PCM shorts in-place-compatible form, falling back to raw input on error. */
        fun denoisePcm16(pcm: ShortArray, count: Int = pcm.size): ShortArray {
            val n = count.coerceIn(0, pcm.size)
            if (n == 0 || closed.get()) return pcm.copyOf(n)
            return synchronized(lock) {
                if (closed.get()) return@synchronized pcm.copyOf(n)
                val floats = if (scratchFloats.size == n) scratchFloats else FloatArray(n).also { scratchFloats = it }
                for (i in 0 until n) {
                    floats[i] = pcm[i] / 32768f
                }
                val clean = runCatching { denoiser.run(floats, SAMPLE_RATE).samples }.getOrNull()
                if (clean == null || clean.isEmpty()) {
                    pcm.copyOf(n)
                } else {
                    ShortArray(clean.size) { i ->
                        (clean[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    }
                }
            }
        }

        fun reset() {
            synchronized(lock) {
                if (closed.get()) return
                runCatching { denoiser.reset() }
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            synchronized(lock) {
                onRelease(denoiser)
            }
        }
    }

    companion object {
        private const val TAG = "SolLocalNeuralDenoiser"
        const val SAMPLE_RATE = 16_000
        private const val INIT_RETRY_COOLDOWN_MS = 30_000L
        private const val DENOISER_ASSET_DIR = "sol_neural_voice/denoiser"
        private const val MODEL_FILE = "gtcrn_simple.onnx"

        private val poolLock = Any()
        private var sharedPooled: OnlineSpeechDenoiser? = null
        @Volatile var sharedActiveProvider: String = "cpu"
            private set
        @Volatile private var sharedShutdownRequested = false
        @Volatile private var sharedInitFailedUntilMs = 0L

        private val runtimeClassLoadable: Boolean by lazy {
            runCatching {
                Class.forName("com.k2fsa.sherpa.onnx.OnlineSpeechDenoiser", false, SolLocalNeuralDenoiser::class.java.classLoader)
                true
            }.getOrDefault(false)
        }

        private fun isMainThread(): Boolean = runCatching {
            val main = Looper.getMainLooper()
            main != null && Looper.myLooper() == main
        }.getOrDefault(false)

        fun isAvailable(context: Context): Boolean {
            if (!runtimeClassLoadable) return false
            return runCatching {
                val list = context.applicationContext.assets.list(DENOISER_ASSET_DIR) ?: return false
                MODEL_FILE in list
            }.getOrDefault(false)
        }
    }
}
