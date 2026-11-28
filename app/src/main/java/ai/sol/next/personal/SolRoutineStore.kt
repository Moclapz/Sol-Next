/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.personal

import ai.sol.next.core.privacy.SolPrivacyRedactor
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import java.util.UUID

data class SolRoutine(
    val id: String,
    val title: String,
    val prompt: String,
    val hour: Int,
    val minute: Int,
    val repeatDaily: Boolean = true,
    val enabled: Boolean = true,
    val lastRunMs: Long = 0L,
    val lastSummary: String = "",
) {
    fun formattedTime(): String =
        String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
}

/**
 * Encrypted on-device store for user-defined Smart Routines (`定时/循环自动任务`).
 *
 * Persisted as hardware-backed Android KeyStore AES-256-GCM ciphertext in
 * `<filesDir>/personal/routines_v1.enc`, ships with 3 tasteful disabled starter templates,
 * and rejects destructive / financial prompts at creation time.
 */
class SolRoutineStore internal constructor(
    private val file: File,
    cipherAlias: String = DEFAULT_CIPHER_ALIAS,
) {
    constructor(context: Context) : this(
        file = File(File(context.applicationContext.filesDir, "personal"), FILE_NAME),
    )

    sealed class UpsertResult {
        data class Saved(val routine: SolRoutine) : UpsertResult()
        data class Rejected(val reason: String) : UpsertResult()
    }

    data class ParsedScheduleRequest(
        val title: String,
        val prompt: String,
        val hour: Int,
        val minute: Int,
        val repeatDaily: Boolean,
    )

    private val cipher = SolLocalCipher(cipherAlias)
    private val lock = Any()

    private val _routines = MutableStateFlow<List<SolRoutine>>(loadOrSeedInternal())
    val routines: StateFlow<List<SolRoutine>> = _routines.asStateFlow()

    fun getById(id: String): SolRoutine? = _routines.value.firstOrNull { it.id == id }

    fun upsert(routine: SolRoutine): UpsertResult {
        val cleanTitle = SolPrivacyRedactor.redact(routine.title.trim()).take(48)
        val cleanPrompt = SolPrivacyRedactor.redact(routine.prompt.trim()).take(320)
        if (cleanPrompt.isEmpty()) {
            return UpsertResult.Rejected("请填写定时任务要执行的内容")
        }
        val riskReason = validateSafePrompt(cleanPrompt) ?: validateSafePrompt(cleanTitle)
        if (riskReason != null) {
            return UpsertResult.Rejected(riskReason)
        }
        if (routine.hour !in 0..23 || routine.minute !in 0..59) {
            return UpsertResult.Rejected("执行时间无效，请选择 00:00 至 23:59")
        }

        val resolvedTitle = cleanTitle.ifBlank {
            cleanPrompt.take(18)
        }
        val normalized = routine.copy(
            id = routine.id.trim().ifBlank { "rt_${UUID.randomUUID().toString().take(8)}" },
            title = resolvedTitle,
            prompt = cleanPrompt,
            hour = routine.hour,
            minute = routine.minute,
            lastSummary = SolPrivacyRedactor.redact(routine.lastSummary.trim()).take(160),
        )

        val saved = synchronized(lock) {
            val current = _routines.value
            val idx = current.indexOfFirst { it.id == normalized.id }
            val updated = if (idx >= 0) {
                current.toMutableList().apply { this[idx] = normalized }
            } else {
                (listOf(normalized) + current).take(MAX_ROUTINES)
            }
            persistInternal(updated)
            _routines.value = updated
            normalized
        }
        return UpsertResult.Saved(saved)
    }

    fun toggle(id: String, enabled: Boolean): SolRoutine? = synchronized(lock) {
        val current = _routines.value
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return@synchronized null
        val target = current[idx]
        if (enabled && (validateSafePrompt(target.prompt) != null || validateSafePrompt(target.title) != null)) {
            return@synchronized null
        }
        val updatedItem = target.copy(enabled = enabled)
        val updated = current.toMutableList().apply { this[idx] = updatedItem }
        persistInternal(updated)
        _routines.value = updated
        updatedItem
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val current = _routines.value
        val updated = current.filterNot { it.id == id }
        if (updated.size == current.size) return@synchronized false
        persistInternal(updated)
        _routines.value = updated
        true
    }

    fun markRan(
        id: String,
        summary: String,
        ranAtMs: Long = System.currentTimeMillis(),
        disableIfOneShot: Boolean = false,
    ): SolRoutine? = synchronized(lock) {
        val current = _routines.value
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return@synchronized null
        val target = current[idx]
        val nextEnabled = if (disableIfOneShot && !target.repeatDaily) false else target.enabled
        val updatedItem = target.copy(
            enabled = nextEnabled,
            lastRunMs = ranAtMs,
            lastSummary = SolPrivacyRedactor.redact(summary.trim()).take(160),
        )
        val updated = current.toMutableList().apply { this[idx] = updatedItem }
        persistInternal(updated)
        _routines.value = updated
        updatedItem
    }

    private fun loadOrSeedInternal(): List<SolRoutine> = synchronized(lock) {
        if (!file.isFile) {
            val templates = defaultStarterTemplates()
            persistInternal(templates)
            return@synchronized templates
        }
        runCatching {
            val plain = cipher.decrypt(file.readBytes()).toString(Charsets.UTF_8)
            val arr: JsonArray = routineJson.parseToJsonElement(plain).jsonArray
            buildList(arr.size) {
                for (i in arr.indices) {
                    val obj: JsonObject = runCatching { arr[i].jsonObject }.getOrNull() ?: continue
                    val prompt = (obj["prompt"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (prompt.isEmpty()) continue
                    add(
                        SolRoutine(
                            id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.ifBlank { null } ?: "rt_$i",
                            title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.ifBlank { null } ?: prompt.take(18),
                            prompt = prompt,
                            hour = ((obj["hour"] as? JsonPrimitive)?.intOrNull ?: 8).coerceIn(0, 23),
                            minute = ((obj["minute"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 59),
                            repeatDaily = (obj["repeatDaily"] as? JsonPrimitive)?.booleanOrNull ?: true,
                            enabled = (obj["enabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
                            lastRunMs = (obj["lastRunMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
                            lastSummary = (obj["lastSummary"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        ),
                    )
                }
            }
        }.getOrElse {
            defaultStarterTemplates()
        }
    }

    private fun persistInternal(items: List<SolRoutine>) {
        runCatching {
            val arr = buildJsonArray {
                for (item in items) {
                    add(
                        buildJsonObject {
                            put("id", item.id)
                            put("title", item.title)
                            put("prompt", item.prompt)
                            put("hour", item.hour)
                            put("minute", item.minute)
                            put("repeatDaily", item.repeatDaily)
                            put("enabled", item.enabled)
                            put("lastRunMs", item.lastRunMs)
                            put("lastSummary", item.lastSummary)
                        },
                    )
                }
            }
            val enc = cipher.encrypt(arr.toString().toByteArray(Charsets.UTF_8))
            SolLocalCipher.writeBytesAtomically(file, enc)
        }
    }

    companion object {
        private val routineJson = Json { ignoreUnknownKeys = true; isLenient = true }
        private const val FILE_NAME = "routines_v1.enc"
        private const val DEFAULT_CIPHER_ALIAS = "sol-next-routines-aes"
        private const val MAX_ROUTINES = 40

        private val HIGH_RISK_ROUTINE_REGEX = Regex(
            """(支付|付款|转账|汇款|打款|发红包|扣款|结账|买单|删库|删除|清空|卸载|格式化|恢复出厂|重置手机|抹掉数据|刷机|销户|注销账号|pay|transfer|delete|uninstall|format|factory\s*reset)""",
            RegexOption.IGNORE_CASE,
        )

        /** Rejects high-risk destructive or financial prompts so unattended routines stay strictly safe. */
        fun isHighRiskPrompt(text: String): Boolean = HIGH_RISK_ROUTINE_REGEX.containsMatchIn(text)

        fun validateSafePrompt(text: String): String? {
            if (text.isBlank()) return null
            val hit = HIGH_RISK_ROUTINE_REGEX.find(text)?.value ?: return null
            return "出于安全保护，定时自动任务不支持包含「$hit」的支付或破坏性操作"
        }

        fun defaultStarterTemplates(): List<SolRoutine> = listOf(
            SolRoutine(
                id = "tpl_morning_brief",
                title = "早安播报 · 电量日程与待办",
                prompt = "帮我查一下当前电量、网络和今日日程待办，生成简洁早安简报",
                hour = 8,
                minute = 0,
                repeatDaily = true,
                enabled = false,
            ),
            SolRoutine(
                id = "tpl_jcc_daily",
                title = "金铲铲每日自动领取",
                prompt = "帮我打开金铲铲之战并领取每日登录与活动奖励",
                hour = 12,
                minute = 30,
                repeatDaily = true,
                enabled = false,
            ),
            SolRoutine(
                id = "tpl_evening_power",
                title = "晚间省电与清理检查",
                prompt = "帮我检查当前电量、剩余存储空间和运行内存，给出晚间省电建议",
                hour = 22,
                minute = 0,
                repeatDaily = true,
                enabled = false,
            ),
        )

        private val PLAIN_ALARM_REGEX = Regex("""^(?:帮我|给我|请)?(?:设|定|新建|创建|添加)?(?:一个)?.*闹钟[。！!]?$""")

        private val SCHEDULE_TRIGGER_REGEX = Regex(
            """(?<freq>每天|每日|定时|明天|今晚|今天)?\s*(?<period>凌晨|清晨|早上|早晨|上午|中午|下午|傍晚|晚上|晚间|夜里)?\s*(?<hour>\d{1,2}|[零一二两三四五六七八九十]{1,3})\s*(?:(?::|：)\s*(?<colonMin>\d{1,2})|(?:点|时)(?:\s*(?<half>半)|(?:\s*(?<zhMin>\d{1,2}|[零一二两三四五六七八九十]{1,3})\s*分?))?)\s*(?<verb>帮我|给我|替我|请帮我|提醒我|自动帮我|自动|准时|定时)(?<task>.+)""",
        )

        /**
         * Parses natural Chinese scheduled-routine voice requests such as:
         * - `"每天早上8点帮我查电量"`
         * - `"每天21点30分提醒我打开金铲铲"`
         * - `"每天晚上九点半自动检查电量"`
         *
         * Returns `null` for plain clock alarms or non-scheduled requests.
         */
        fun parseNaturalScheduleRequest(utterance: String): ParsedScheduleRequest? {
            val clean = utterance.trim().trimEnd('。', '！', '!', '.', '？', '?')
            if (clean.length < 6) return null
            if (PLAIN_ALARM_REGEX.matches(clean)) return null
            val hasScheduleCue = clean.contains("每天") ||
                clean.contains("每日") ||
                clean.contains("定时") ||
                (clean.contains("提醒我") && (clean.contains("点") || clean.contains(":") || clean.contains("：")))
            if (!hasScheduleCue) return null

            val m = SCHEDULE_TRIGGER_REGEX.find(clean) ?: return null
            val freq = m.groups["freq"]?.value.orEmpty()
            val period = m.groups["period"]?.value.orEmpty()
            val rawHour = parseCnOrArabicInt(m.groups["hour"]?.value.orEmpty()) ?: return null
            val rawMin = when {
                !m.groups["colonMin"]?.value.isNullOrBlank() -> m.groups["colonMin"]!!.value.toIntOrNull()
                !m.groups["half"]?.value.isNullOrBlank() -> 30
                !m.groups["zhMin"]?.value.isNullOrBlank() -> parseCnOrArabicInt(m.groups["zhMin"]!!.value)
                else -> 0
            } ?: return null
            if (rawMin !in 0..59) return null

            val hour = adjustHourForPeriod(rawHour, period) ?: return null
            val verb = m.groups["verb"]?.value.orEmpty()
            val rawTask = m.groups["task"]?.value.orEmpty().trim()
            if (rawTask.length < 2) return null

            val prompt = when {
                verb.startsWith("提醒") -> "帮我$rawTask"
                verb.startsWith("帮") || verb.startsWith("给") || verb.startsWith("替") || verb.startsWith("请") -> "帮我$rawTask"
                else -> rawTask
            }.trim()
            val repeatDaily = freq == "每天" || freq == "每日" || (freq.isEmpty() && clean.contains("每天"))
            val prefix = if (repeatDaily) "每日" else "定时"
            val timeStr = String.format(Locale.US, "%02d:%02d", hour, rawMin)
            val title = "$prefix $timeStr · ${rawTask.take(14)}"
            return ParsedScheduleRequest(
                title = title,
                prompt = prompt,
                hour = hour,
                minute = rawMin,
                repeatDaily = repeatDaily,
            )
        }

        private fun adjustHourForPeriod(rawHour: Int, period: String): Int? {
            if (rawHour !in 0..23) return null
            return when (period) {
                "下午", "傍晚", "晚上", "晚间", "夜里" -> if (rawHour in 1..11) rawHour + 12 else rawHour
                "中午" -> if (rawHour in 1..4) rawHour + 12 else rawHour
                "凌晨" -> if (rawHour == 12) 0 else rawHour
                else -> rawHour
            }
        }

        internal fun parseCnOrArabicInt(token: String): Int? {
            val t = token.trim()
            if (t.isEmpty()) return null
            t.toIntOrNull()?.let { return it }
            val digits = mapOf(
                '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
                '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
            )
            if (t == "十") return 10
            val tenIdx = t.indexOf('十')
            if (tenIdx >= 0) {
                val tens = if (tenIdx == 0) 1 else (digits[t[0]] ?: return null)
                val ones = if (tenIdx == t.lastIndex) 0 else (digits[t[tenIdx + 1]] ?: return null)
                return tens * 10 + ones
            }
            if (t.length == 1) return digits[t[0]]
            return null
        }
    }
}
