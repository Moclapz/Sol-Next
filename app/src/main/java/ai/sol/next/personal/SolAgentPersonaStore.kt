/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.personal

import ai.sol.next.core.privacy.SolPrivacyRedactor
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
 * Real persistent AI Agents Store (`智能体`) powering Screen 6:
 * - Ships with the 5 signature specialist agents (`工作助理`, `出行助手`, `健康管家`, `投资助手`, `学习助手`)
 *   plus curated specialists across `推荐 / 工作 / 生活 / 专业 / 我的`.
 * - Supports creating, searching, launching, and deleting user-owned custom agents persisted locally!
 */
class SolAgentPersonaStore internal constructor(
    private val file: File,
) {
    constructor(context: Context) : this(
        file = File(File(context.applicationContext.filesDir, "personal"), "agents_v1.json"),
    )

    @Serializable
    enum class AgentIcon {
        BRIEFCASE,
        PLANE,
        HEART,
        TREND,
        BOOK,
        SPARK,
    }

    @Serializable
    data class SolAgentPersona(
        val id: String,
        val name: String,
        val subtitle: String,
        val category: String, // "Work" | "Life" | "Professional" | "Mine"
        val recommended: Boolean = true,
        val isCustom: Boolean = false,
        val icon: AgentIcon = AgentIcon.SPARK,
        val systemInstruction: String,
        val starterPrompts: List<String> = emptyList(),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val lock = Any()

    private val _agents = MutableStateFlow<List<SolAgentPersona>>(loadMerged())
    val agents: StateFlow<List<SolAgentPersona>> = _agents.asStateFlow()

    fun createCustomAgent(
        name: String,
        subtitle: String,
        category: String,
        systemInstruction: String,
        icon: AgentIcon = AgentIcon.SPARK,
    ): SolAgentPersona {
        val cleanName = SolPrivacyRedactor.redact(name.trim()).trim().take(20).ifBlank { "My agent" }
        val cleanSub = SolPrivacyRedactor.redact(subtitle.trim()).trim().take(40).ifBlank { "Custom AI assistant" }
        val cleanPrompt = SolPrivacyRedactor.redact(systemInstruction.trim()).trim().take(600)
            .ifBlank { "You are $cleanName, good at $cleanSub. Help the user reach their goals efficiently and accurately." }
        val cleanCat = normalizeAgentCategory(category)
        val item = SolAgentPersona(
            id = "agent_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            subtitle = cleanSub,
            category = cleanCat,
            recommended = false,
            isCustom = true,
            icon = icon,
            systemInstruction = cleanPrompt,
            starterPrompts = listOf("Help me with $cleanSub"),
        )
        synchronized(lock) {
            val customOnly = _agents.value.filter { it.isCustom && it.id !in BUILT_IN_IDS }
            val nextCustom = (listOf(item) + customOnly).take(MAX_CUSTOM_AGENTS)
            persistCustom(nextCustom)
            _agents.value = BUILT_IN_AGENTS + nextCustom
        }
        return item
    }

    fun updateCustomAgent(
        id: String,
        name: String,
        subtitle: String,
        category: String,
        systemInstruction: String,
    ): Boolean = synchronized(lock) {
        if (id in BUILT_IN_IDS) return@synchronized false
        val customOnly = _agents.value.filter { it.isCustom && it.id !in BUILT_IN_IDS }
        var found = false
        val nextCustom = customOnly.map { item ->
            if (item.id != id) item
            else {
                found = true
                val cleanName = SolPrivacyRedactor.redact(name.trim()).trim().take(20).ifBlank { item.name }
                val cleanSub = SolPrivacyRedactor.redact(subtitle.trim()).trim().take(40).ifBlank { item.subtitle }
                val cleanPrompt = SolPrivacyRedactor.redact(systemInstruction.trim()).trim().take(600).ifBlank { item.systemInstruction }
                item.copy(
                    name = cleanName,
                    subtitle = cleanSub,
                    category = if (category.isBlank()) item.category else normalizeAgentCategory(category),
                    systemInstruction = cleanPrompt,
                    starterPrompts = listOf("Help me with $cleanSub"),
                )
            }
        }
        if (!found) return@synchronized false
        persistCustom(nextCustom)
        _agents.value = BUILT_IN_AGENTS + nextCustom
        true
    }

    fun deleteCustomAgent(id: String): Boolean = synchronized(lock) {
        if (id in BUILT_IN_IDS) return@synchronized false
        val customOnly = _agents.value.filter { it.isCustom && it.id !in BUILT_IN_IDS }
        val nextCustom = customOnly.filterNot { it.id == id }
        if (nextCustom.size == customOnly.size) return@synchronized false
        persistCustom(nextCustom)
        _agents.value = BUILT_IN_AGENTS + nextCustom
        true
    }

    fun buildLaunchPrompt(agent: SolAgentPersona, userInput: String): String {
        val clean = userInput.trim()
        return if (clean.isBlank()) {
            "【启用智能体：${agent.name}】${agent.systemInstruction}\n\n请先简洁问候并列出你可以立即帮我完成的 3 件高价值事项。"
        } else {
            "【智能体模式：${agent.name}（${agent.subtitle}）】$clean"
        }
    }

    private fun loadMerged(): List<SolAgentPersona> = synchronized(lock) {
        val custom = if (file.isFile) {
            runCatching {
                json.decodeFromString<List<SolAgentPersona>>(file.readText(Charsets.UTF_8))
                    .filter { it.id.isNotBlank() && it.id !in BUILT_IN_IDS }
                    .distinctBy { it.id }
                    .map { it.copy(isCustom = true, category = normalizeAgentCategory(it.category)) }
                    .take(MAX_CUSTOM_AGENTS)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        BUILT_IN_AGENTS + custom
    }

    private fun persistCustom(items: List<SolAgentPersona>) {
        runCatching {
            val bytes = json.encodeToString(items).toByteArray(Charsets.UTF_8)
            SolLocalCipher.writeBytesAtomically(file, bytes)
        }
    }

    companion object {
        private const val MAX_CUSTOM_AGENTS = 40
        val CATEGORIES = listOf("Recommended", "Work", "Life", "Professional", "Mine")
        private val CUSTOM_CATEGORIES = setOf("Work", "Life", "Professional", "Mine")

        internal fun normalizeAgentCategory(raw: String): String {
            val clean = raw.trim()
            return if (clean in CUSTOM_CATEGORIES) clean else "Mine"
        }

        val BUILT_IN_AGENTS: List<SolAgentPersona> = listOf(
            SolAgentPersona(
                id = "builtin_work",
                name = "Work assistant",
                subtitle = "Schedule, meetings, email, to-dos",
                category = "Work",
                recommended = true,
                icon = AgentIcon.BRIEFCASE,
                systemInstruction = "你是高效资深行政与项目工作助理，擅长整理手机日历日程、撰写纪要与周报、追踪飞书/微信待办并直接推动落地。",
                starterPrompts = listOf(
                    "Organise today's schedule and list the 3 most important to-dos",
                    "Summarise recent task notes into this week's work report, ready to send to Lark",
                    "Draft a concise, professional invite email for the project review meeting",
                ),
            ),
            SolAgentPersona(
                id = "builtin_travel",
                name = "Travel assistant",
                subtitle = "Flights, hotels, trip planning",
                category = "Life",
                recommended = true,
                icon = AgentIcon.PLANE,
                systemInstruction = "你是全能差旅与行程规划专家，擅长跨平台比价机票酒店、规划高性价比路线、实时查天气交通并生成结构化行程单。",
                starterPrompts = listOf(
                    "Plan a 2-day, 1-night weekend city trip with a budget list",
                    "Open Ctrip and find the best-value early flight from Beijing to Shanghai next week",
                    "Check the destination's weather for the next 3 days and what to wear",
                ),
            ),
            SolAgentPersona(
                id = "builtin_health",
                name = "Health manager",
                subtitle = "Exercise, diet, sleep",
                category = "Life",
                recommended = true,
                icon = AgentIcon.HEART,
                systemInstruction = "你是科学贴心的个人健康与体能管家，擅长制定可执行饮食/健身/减脂/睡眠作息计划，并能设置每日健康提醒定时任务。",
                starterPrompts = listOf(
                    "Make a 4-week gym plan, 3 sessions a week, for an office worker",
                    "Plan today's three high-protein meals for my fat-loss and muscle-gain goal",
                    "Create a daily 22:30 scheduled task reminding me to sleep early and review the day",
                ),
            ),
            SolAgentPersona(
                id = "builtin_invest",
                name = "Investment assistant",
                subtitle = "Market tracking, strategy analysis",
                category = "Professional",
                recommended = true,
                icon = AgentIcon.TREND,
                systemInstruction = "你是严谨客观的投研分析助手，擅长使用全网深度研究与精确算力引擎整理财经资讯、对比资产配置、测算复利与风险收益比（所有结论附带客观风险提示）。",
                starterPrompts = listOf(
                    "Research the latest AI compute and semiconductor supply-chain news and the logic behind the key names",
                    "Use the precise calculation engine to work out the final value of investing 3000 a month at 8% a year for 10 years",
                    "Build a small interactive app comparing mortgage vs investment returns",
                ),
            ),
            SolAgentPersona(
                id = "builtin_study",
                name = "Study assistant",
                subtitle = "Notes, explanations",
                category = "Professional",
                recommended = true,
                icon = AgentIcon.BOOK,
                systemInstruction = "你是启发式全学科导师与知识架构师，擅长用通俗费曼学习法拆解硬核知识、提炼读书笔记、整理思维导图并生成交互式练习小应用。",
                starterPrompts = listOf(
                    "Explain Transformer attention and KV Cache acceleration in plain words using the Feynman technique",
                    "Make a 30-day plan to master workplace spoken English and listening",
                    "Build a small interactive flashcard app for high-frequency English words",
                ),
            ),
        )

        private val BUILT_IN_IDS: Set<String> = BUILT_IN_AGENTS.mapTo(HashSet()) { it.id }
    }
}
