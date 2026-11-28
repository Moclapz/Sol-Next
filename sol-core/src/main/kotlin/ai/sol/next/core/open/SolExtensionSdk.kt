/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.open

import ai.sol.next.core.SolNextAuthorship
import java.util.concurrent.CopyOnWriteArrayList

/**
 * **Sol Next Secondary Development & Plugin Extension SDK**
 *
 * Designed so developers and AI coding assistants can inspect the codebase, plug in custom
 * action planners, enrich screen context, and register custom tools cleanly.
 */
data class SolBuildProfile(
    val project: String = SolNextAuthorship.PROJECT_NAME,
    val author: String = SolNextAuthorship.AUTHOR_FULL,
    val license: String = SolNextAuthorship.LICENSE,
    val secondaryDevReady: Boolean = true,
    val runtimeShieldActive: Boolean = true,
)

/** Context passed to community-registered custom action planners. */
data class SolPlannerContext(
    val userIntent: String,
    val foregroundPackage: String,
    val uiSummary: String,
    val stepIndex: Int,
)

/** Decision returned by a custom planner extension. */
sealed interface SolPlannerDecision {
    data object DelegateToDefault : SolPlannerDecision
    data class ExecuteTool(val toolName: String, val argsJson: String) : SolPlannerDecision
    data class Finish(val summary: String) : SolPlannerDecision
}

/** Public SPI: register custom planning heuristics or workflows in secondary developments. */
interface SolActionPlannerSpi {
    val id: String
    val priority: Int get() = 0
    suspend fun planNext(context: SolPlannerContext): SolPlannerDecision
}

/** Public SPI: enrich or transform screen context before model calls. */
interface SolPerceptionAdapterSpi {
    val id: String
    suspend fun enrichContext(rawUiSummary: String, foregroundPackage: String): String
}

/** Public SPI: expose custom tools to the agent runtime. */
interface SolToolExtensionSpi {
    val name: String
    val description: String
    suspend fun invoke(argsJson: String): String
}

/** Thread-safe registry for community plugins and secondary development extensions. */
object SolExtensionRegistry {
    private val planners = CopyOnWriteArrayList<SolActionPlannerSpi>()
    private val perceptionAdapters = CopyOnWriteArrayList<SolPerceptionAdapterSpi>()
    private val customTools = CopyOnWriteArrayList<SolToolExtensionSpi>()

    fun registerPlanner(spi: SolActionPlannerSpi) {
        planners.removeIf { it.id == spi.id }
        planners.add(spi)
        planners.sortByDescending { it.priority }
    }

    fun unregisterPlanner(id: String) {
        planners.removeIf { it.id == id }
    }

    fun registerPerceptionAdapter(spi: SolPerceptionAdapterSpi) {
        perceptionAdapters.removeIf { it.id == spi.id }
        perceptionAdapters.add(spi)
    }

    fun registerTool(spi: SolToolExtensionSpi) {
        customTools.removeIf { it.name == spi.name }
        customTools.add(spi)
    }

    fun planners(): List<SolActionPlannerSpi> = planners.toList()
    fun perceptionAdapters(): List<SolPerceptionAdapterSpi> = perceptionAdapters.toList()
    fun tools(): List<SolToolExtensionSpi> = customTools.toList()
    fun findTool(name: String): SolToolExtensionSpi? = customTools.firstOrNull { it.name == name }

    fun clearAll() {
        planners.clear()
        perceptionAdapters.clear()
        customTools.clear()
    }

    fun buildProfile(): SolBuildProfile = SolBuildProfile()
}
