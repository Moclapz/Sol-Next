/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.personal

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Real persistent Task Center backend (`任务中心`) supporting:
 * - Planned / Queued tasks (`PENDING`) that can be started immediately via the circular `▷` play button
 * - Running tasks (`RUNNING`) merged live with `SolSessionHub.liveTurn`
 * - Completed tasks (`DONE`) merged with completed `SolConversationStore` & `SolTaskReportStore` records
 * - User-created tasks via `+` in the Task Center header
 */
class SolTaskCenterStore internal constructor(
    private val file: File,
) {
    constructor(context: Context) : this(
        file = File(File(context.applicationContext.filesDir, "personal"), "task_center_v1.json"),
    )

    @Serializable
    enum class TaskStatus {
        RUNNING,
        PENDING,
        DONE,
    }

    @Serializable
    enum class TaskIconKind {
        COFFEE,
        DOC,
        FLIGHT,
        CALENDAR,
        SPARK,
    }

    @Serializable
    data class CenterTask(
        val id: String,
        val title: String,
        val subtitle: String,
        val prompt: String,
        val status: TaskStatus = TaskStatus.PENDING,
        val progressPct: Int = 0,
        val iconKind: TaskIconKind = TaskIconKind.SPARK,
        val createdAtMs: Long = System.currentTimeMillis(),
        val updatedAtMs: Long = System.currentTimeMillis(),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val lock = Any()

    private val _tasks = MutableStateFlow<List<CenterTask>>(loadOrSeed())
    val tasks: StateFlow<List<CenterTask>> = _tasks.asStateFlow()

    fun addTask(
        title: String,
        subtitle: String,
        prompt: String,
        iconKind: TaskIconKind = inferIconKind("$title $prompt"),
        status: TaskStatus = TaskStatus.PENDING,
    ): CenterTask {
        val cleanTitle = title.trim().take(36).ifBlank { prompt.trim().take(18).ifBlank { "New task" } }
        val cleanPrompt = prompt.trim().take(400).ifBlank { cleanTitle }
        val cleanSub = subtitle.trim().take(64).ifBlank { cleanPrompt.take(36) }
        val now = System.currentTimeMillis()
        val item = CenterTask(
            id = "task_${UUID.randomUUID().toString().take(8)}",
            title = cleanTitle,
            subtitle = cleanSub,
            prompt = cleanPrompt,
            status = status,
            progressPct = if (status == TaskStatus.DONE) 100 else 0,
            iconKind = iconKind,
            createdAtMs = now,
            updatedAtMs = now,
        )
        synchronized(lock) {
            val updated = (listOf(item) + _tasks.value).take(MAX_TASKS)
            persist(updated)
            _tasks.value = updated
        }
        return item
    }

    fun updateStatus(id: String, status: TaskStatus, progressPct: Int? = null, subtitle: String? = null) {
        synchronized(lock) {
            val cur = _tasks.value
            val idx = cur.indexOfFirst { it.id == id }
            if (idx < 0) return
            val old = cur[idx]
            val next = old.copy(
                status = status,
                progressPct = progressPct ?: when (status) {
                    TaskStatus.DONE -> 100
                    TaskStatus.RUNNING -> old.progressPct.coerceAtLeast(15)
                    TaskStatus.PENDING -> 0
                },
                subtitle = subtitle?.takeIf { it.isNotBlank() } ?: old.subtitle,
                updatedAtMs = System.currentTimeMillis(),
            )
            val updated = cur.toMutableList().apply { this[idx] = next }
            persist(updated)
            _tasks.value = updated
        }
    }

    fun deleteTask(id: String): Boolean = synchronized(lock) {
        val cur = _tasks.value
        val updated = cur.filterNot { it.id == id }
        if (updated.size == cur.size) return@synchronized false
        persist(updated)
        _tasks.value = updated
        true
    }

    private fun loadOrSeed(): List<CenterTask> = synchronized(lock) {
        if (!file.isFile) {
            val seeds = starterTasks()
            persist(seeds)
            return@synchronized seeds
        }
        runCatching {
            json.decodeFromString<List<CenterTask>>(file.readText(Charsets.UTF_8))
        }.getOrElse { starterTasks() }
    }

    private fun persist(items: List<CenterTask>) {
        runCatching {
            SolLocalCipher.writeBytesAtomically(file, json.encodeToString(items).toByteArray(Charsets.UTF_8))
        }
    }

    companion object {
        private const val MAX_TASKS = 80

        fun inferIconKind(text: String): TaskIconKind {
            val t = text.lowercase()
            return when {
                t.contains("咖啡") || t.contains("外卖") || t.contains("点餐") || t.contains("奶茶") || t.contains("美团") -> TaskIconKind.COFFEE
                t.contains("机票") || t.contains("航班") || t.contains("出行") || t.contains("酒店") || t.contains("高铁") || t.contains("携程") -> TaskIconKind.FLIGHT
                t.contains("会议") || t.contains("日程") || t.contains("闹钟") || t.contains("预约") || t.contains("日历") -> TaskIconKind.CALENDAR
                t.contains("周报") || t.contains("报告") || t.contains("汇总") || t.contains("订单") || t.contains("账单") || t.contains("文档") -> TaskIconKind.DOC
                else -> TaskIconKind.SPARK
            }
        }

        private fun starterTasks(): List<CenterTask> {
            val now = System.currentTimeMillis()
            return listOf(
                CenterTask(
                    id = "seed_flight",
                    title = "Business-trip flights",
                    subtitle = "Find suitable flights and compare prices",
                    prompt = "Open Ctrip or Qunar and search return flights for next week's business trip, compare prices and departure/arrival times, then put together a recommendation for me",
                    status = TaskStatus.PENDING,
                    progressPct = 0,
                    iconKind = TaskIconKind.FLIGHT,
                    createdAtMs = now - 3_600_000L,
                    updatedAtMs = now - 3_600_000L,
                ),
                CenterTask(
                    id = "seed_weekly",
                    title = "Generate weekly report",
                    subtitle = "Analyse this week's key progress and generate a structured report",
                    prompt = "Call task_report_query to summarise my recently completed work records and organise a clear, well-highlighted weekly work report for me",
                    status = TaskStatus.PENDING,
                    progressPct = 0,
                    iconKind = TaskIconKind.DOC,
                    createdAtMs = now - 7_200_000L,
                    updatedAtMs = now - 7_200_000L,
                ),
                CenterTask(
                    id = "seed_coffee",
                    title = "Coffee delivery",
                    subtitle = "One-tap order of a popular large hot latte nearby",
                    prompt = "Open Meituan or Luckin Coffee, find the fastest-delivering shop nearby, and pick a large hot latte up to the order confirmation page (remind me to confirm before paying)",
                    status = TaskStatus.PENDING,
                    progressPct = 0,
                    iconKind = TaskIconKind.COFFEE,
                    createdAtMs = now - 10_800_000L,
                    updatedAtMs = now - 10_800_000L,
                ),
                CenterTask(
                    id = "seed_meeting",
                    title = "Book a meeting room",
                    subtitle = "Check the schedule and book a meeting for next Tuesday 10:00–12:00",
                    prompt = "Check my calendar for a free slot next Tuesday 10:00–12:00 and prepare to book the project review meeting room",
                    status = TaskStatus.PENDING,
                    progressPct = 0,
                    iconKind = TaskIconKind.CALENDAR,
                    createdAtMs = now - 14_400_000L,
                    updatedAtMs = now - 14_400_000L,
                ),
            )
        }
    }
}
