/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */

package ai.sol.next.core.net

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Built-in API Hedged Racing Token Cost Accounting Ledger (`三路并发竞速 2~3x 输入成本显式记账`).
 *
 * Tracks winning prompt tokens, hedged extra prompt tokens sent on losing/cancelled parallel
 * branches, completion tokens, hedged wins, and 1.5s TTFT timeout circuit trips so real token
 * amplification (typically 2.0x–3.0x under 3-way hedging) is always observable and auditable!
 */
class SolTokenCostLedger(
    private val backingFile: File? = null,
) {
    @Serializable
    data class Snapshot(
        val totalRequests: Long = 0L,
        val hedgedRaceCount: Long = 0L,
        val hedgedWins: Long = 0L,
        val ttftTimeoutTrips: Long = 0L,
        val primaryPromptTokens: Long = 0L,
        val hedgedExtraPromptTokens: Long = 0L,
        val completionTokens: Long = 0L,
        val lastReplyPromptTokens: Long = 0L,
        val lastReplyCompletionTokens: Long = 0L,
        val sessionRequests: Long = 0L,
        val sessionPromptTokens: Long = 0L,
        val sessionCompletionTokens: Long = 0L,
        val dayKey: String = "",
        val dayRequests: Long = 0L,
        val dayPromptTokens: Long = 0L,
        val dayCompletionTokens: Long = 0L,
    ) {
        val totalInputTokensBilled: Long get() = primaryPromptTokens + hedgedExtraPromptTokens
        val totalTokensBilled: Long get() = totalInputTokensBilled + completionTokens
        val inputCostMultiplier: Double
            get() = if (primaryPromptTokens <= 0L) 1.0
            else totalInputTokensBilled.toDouble() / primaryPromptTokens.toDouble()

        /** Per-reply token count (latest reply if recorded, otherwise average across total requests). */
        val perReplyPromptTokens: Long
            get() = when {
                lastReplyPromptTokens > 0L || lastReplyCompletionTokens > 0L -> lastReplyPromptTokens
                totalRequests > 0L -> totalInputTokensBilled / totalRequests
                else -> 0L
            }

        val perReplyCompletionTokens: Long
            get() = when {
                lastReplyPromptTokens > 0L || lastReplyCompletionTokens > 0L -> lastReplyCompletionTokens
                totalRequests > 0L -> completionTokens / totalRequests
                else -> 0L
            }

        val perReplyTotalTokens: Long
            get() = perReplyPromptTokens + perReplyCompletionTokens

        val perReplyEstimatedCostUsd: Double
            get() = estimateCostUsd(perReplyPromptTokens, perReplyCompletionTokens)

        /** Current app-process session totals. */
        val sessionTotalTokens: Long
            get() = sessionPromptTokens + sessionCompletionTokens

        val sessionEstimatedCostUsd: Double
            get() = estimateCostUsd(sessionPromptTokens, sessionCompletionTokens)

        /** Current calendar-day totals (persisted across app restarts on the same day). */
        val effectiveDayPromptTokens: Long
            get() = if (dayPromptTokens > 0L || dayCompletionTokens > 0L || dayKey.isNotBlank()) dayPromptTokens else totalInputTokensBilled

        val effectiveDayCompletionTokens: Long
            get() = if (dayPromptTokens > 0L || dayCompletionTokens > 0L || dayKey.isNotBlank()) dayCompletionTokens else completionTokens

        val dayTotalTokens: Long
            get() = effectiveDayPromptTokens + effectiveDayCompletionTokens

        val dayEstimatedCostUsd: Double
            get() = estimateCostUsd(effectiveDayPromptTokens, effectiveDayCompletionTokens)

        val totalEstimatedCostUsd: Double
            get() = estimateCostUsd(totalInputTokensBilled, completionTokens)
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val totalRequests = AtomicLong(0L)
    private val hedgedRaceCount = AtomicLong(0L)
    private val hedgedWins = AtomicLong(0L)
    private val ttftTimeoutTrips = AtomicLong(0L)
    private val primaryPromptTokens = AtomicLong(0L)
    private val hedgedExtraPromptTokens = AtomicLong(0L)
    private val completionTokens = AtomicLong(0L)

    // Per-reply (most recent call) counters
    private val lastReplyPromptTokens = AtomicLong(0L)
    private val lastReplyCompletionTokens = AtomicLong(0L)

    // In-memory current-session counters (starts at 0 on each process launch)
    private val sessionRequests = AtomicLong(0L)
    private val sessionPromptTokens = AtomicLong(0L)
    private val sessionCompletionTokens = AtomicLong(0L)

    // Persisted calendar-day counters (rolls over automatically at local midnight)
    @Volatile
    private var dayKey: String = todayKey()
    private val dayRequests = AtomicLong(0L)
    private val dayPromptTokens = AtomicLong(0L)
    private val dayCompletionTokens = AtomicLong(0L)

    private val _snapshotFlow = MutableStateFlow(Snapshot())
    val snapshotFlow: StateFlow<Snapshot> = _snapshotFlow.asStateFlow()

    init {
        load()
        _snapshotFlow.value = snapshot()
    }

    private fun ensureCurrentDayLocked(nowDay: String = todayKey()) {
        if (dayKey != nowDay) {
            dayKey = nowDay
            dayRequests.set(0L)
            dayPromptTokens.set(0L)
            dayCompletionTokens.set(0L)
        }
    }

    fun recordCall(
        promptTokens: Long,
        completionTokens: Long,
        parallelBranchesLaunched: Int = 1,
        wonBySecondaryBranch: Boolean = false,
        ttftTripsInCall: Int = 0,
    ) {
        val safePrompt = promptTokens.coerceAtLeast(1L)
        val safeComp = completionTokens.coerceAtLeast(0L)
        val branches = parallelBranchesLaunched.coerceAtLeast(1)
        val extraBranches = (branches - 1).coerceAtLeast(0)
        val billedPromptForCall = safePrompt * branches.toLong()

        synchronized(lock) {
            ensureCurrentDayLocked()
            totalRequests.incrementAndGet()
            if (branches >= 2) hedgedRaceCount.incrementAndGet()
            if (wonBySecondaryBranch) hedgedWins.incrementAndGet()
            if (ttftTripsInCall > 0) ttftTimeoutTrips.addAndGet(ttftTripsInCall.toLong())
            primaryPromptTokens.addAndGet(safePrompt)
            if (extraBranches > 0) {
                hedgedExtraPromptTokens.addAndGet(safePrompt * extraBranches)
            }
            this.completionTokens.addAndGet(safeComp)

            lastReplyPromptTokens.set(billedPromptForCall)
            lastReplyCompletionTokens.set(safeComp)

            sessionRequests.incrementAndGet()
            sessionPromptTokens.addAndGet(billedPromptForCall)
            sessionCompletionTokens.addAndGet(safeComp)

            dayRequests.incrementAndGet()
            dayPromptTokens.addAndGet(billedPromptForCall)
            dayCompletionTokens.addAndGet(safeComp)
        }
        _snapshotFlow.value = snapshot()
        persist()
    }

    fun recordTimeoutTrip() {
        ttftTimeoutTrips.incrementAndGet()
        _snapshotFlow.value = snapshot()
        persist()
    }

    fun snapshot(): Snapshot {
        synchronized(lock) {
            ensureCurrentDayLocked()
            return Snapshot(
                totalRequests = totalRequests.get(),
                hedgedRaceCount = hedgedRaceCount.get(),
                hedgedWins = hedgedWins.get(),
                ttftTimeoutTrips = ttftTimeoutTrips.get(),
                primaryPromptTokens = primaryPromptTokens.get(),
                hedgedExtraPromptTokens = hedgedExtraPromptTokens.get(),
                completionTokens = completionTokens.get(),
                lastReplyPromptTokens = lastReplyPromptTokens.get(),
                lastReplyCompletionTokens = lastReplyCompletionTokens.get(),
                sessionRequests = sessionRequests.get(),
                sessionPromptTokens = sessionPromptTokens.get(),
                sessionCompletionTokens = sessionCompletionTokens.get(),
                dayKey = dayKey,
                dayRequests = dayRequests.get(),
                dayPromptTokens = dayPromptTokens.get(),
                dayCompletionTokens = dayCompletionTokens.get(),
            )
        }
    }

    fun formatTelemetryLine(): String {
        val s = snapshot()
        val mult = "%.2f".format(java.util.Locale.US, s.inputCostMultiplier)
        return "Hedged=${s.hedgedRaceCount} (backup wins ${s.hedgedWins}) · 1.5s trips=${s.ttftTimeoutTrips} · Input=${s.totalInputTokensBilled} (${mult}x, +${s.hedgedExtraPromptTokens} hedged) · Output=${s.completionTokens} · Est. ${formatUsd(s.totalEstimatedCostUsd)}"
    }

    private fun load() {
        val f = backingFile ?: return
        if (!f.isFile) return
        val s = runCatching { json.decodeFromString<Snapshot>(f.readText(Charsets.UTF_8)) }.getOrNull() ?: return
        synchronized(lock) {
            totalRequests.set(s.totalRequests)
            hedgedRaceCount.set(s.hedgedRaceCount)
            hedgedWins.set(s.hedgedWins)
            ttftTimeoutTrips.set(s.ttftTimeoutTrips)
            primaryPromptTokens.set(s.primaryPromptTokens)
            hedgedExtraPromptTokens.set(s.hedgedExtraPromptTokens)
            completionTokens.set(s.completionTokens)
            lastReplyPromptTokens.set(s.lastReplyPromptTokens)
            lastReplyCompletionTokens.set(s.lastReplyCompletionTokens)

            val nowDay = todayKey()
            dayKey = nowDay
            if (s.dayKey == nowDay) {
                dayRequests.set(s.dayRequests)
                dayPromptTokens.set(s.dayPromptTokens)
                dayCompletionTokens.set(s.dayCompletionTokens)
            } else if (s.dayKey.isBlank() && s.totalRequests > 0L) {
                // Upgrade path for legacy v1 ledger files before dayKey existed: seed today's counter from existing totals.
                dayRequests.set(s.totalRequests)
                dayPromptTokens.set(s.totalInputTokensBilled)
                dayCompletionTokens.set(s.completionTokens)
            } else {
                dayRequests.set(0L)
                dayPromptTokens.set(0L)
                dayCompletionTokens.set(0L)
            }
        }
    }

    private fun persist() {
        val f = backingFile ?: return
        synchronized(lock) {
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, "${f.name}.tmp")
                tmp.writeText(json.encodeToString(snapshot()), Charsets.UTF_8)
                if (!tmp.renameTo(f)) {
                    f.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        // Default blended BYOK/Flash token pricing (USD per 1M tokens: $0.30/1M input, $1.20/1M output)
        private const val INPUT_USD_PER_MILLION = 0.30
        private const val OUTPUT_USD_PER_MILLION = 1.20

        /** Conservative UTF-8 byte-to-token estimate when a provider omits `usage` on SSE or cancelled legs. */
        fun estimatePromptTokens(bodyUtf8Bytes: Int): Long = (bodyUtf8Bytes / 3L).coerceAtLeast(16L)

        fun estimateCostUsd(promptTokens: Long, completionTokens: Long): Double {
            val inCost = (promptTokens.coerceAtLeast(0L).toDouble() / 1_000_000.0) * INPUT_USD_PER_MILLION
            val outCost = (completionTokens.coerceAtLeast(0L).toDouble() / 1_000_000.0) * OUTPUT_USD_PER_MILLION
            return inCost + outCost
        }

        fun formatTokens(tokens: Long): String {
            val safe = tokens.coerceAtLeast(0L)
            return when {
                safe >= 1_000_000L -> String.format(java.util.Locale.US, "%.2fM tok", safe / 1_000_000.0)
                safe >= 10_000L -> String.format(java.util.Locale.US, "%.1fk tok", safe / 1_000.0)
                safe >= 1_000L -> String.format(java.util.Locale.US, "%,d tok", safe)
                else -> "$safe tok"
            }
        }

        fun formatUsd(costUsd: Double): String {
            val safe = costUsd.coerceAtLeast(0.0)
            return when {
                safe <= 0.0 -> "$0.00"
                safe < 0.0001 -> "<$0.0001"
                safe < 0.01 -> String.format(java.util.Locale.US, "$%.4f", safe)
                else -> String.format(java.util.Locale.US, "$%.3f", safe)
            }
        }

        private fun todayKey(): String =
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
    }
}
