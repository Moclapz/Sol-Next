/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Private Hyper-Agent)
 */

package ai.sol.next.core.hyper

import java.util.Locale

/**
 * **Sol Next v9.5.0 — Fast/Slow Adaptive Model Tier Router**
 *
 * Replicates Antigravity's dual-tier speed architecture:
 *  - High-frequency step execution & subagent workers default to `FAST_FLASH` (`effort = "low"`)
 *    for minimum TTFT and minimal cloud Token consumption.
 *  - Dynamically escalates to `DEEP_PRO` (`effort = "high"`, and optional `strongModelAlias` if
 *    configured) ONLY when stalled, oscillating, recovering from a blocker, or synthesizing multi-agent results.
 *  - Auto-deescalates straight back to `FAST_FLASH` the instant forward progress resumes.
 */
object SolModelTierRouter {
    enum class Tier { FAST_FLASH, DEEP_PRO }

    data class RoutingDecision(
        val tier: Tier,
        val modelAlias: String,
        val reasoningEffort: String,
        val reason: String,
    )

    fun selectForStep(
        primaryModelAlias: String,
        strongModelAlias: String = "",
        baseEffort: String = "low",
        noChangeStreak: Int = 0,
        stallFuseStreak: Int = 0,
        oscillationDetected: Boolean = false,
        verifyNudges: Int = 0,
        isMultiAgentSynthesis: Boolean = false,
    ): RoutingDecision {
        val cleanBase = baseEffort.trim().lowercase(Locale.ROOT).ifEmpty { "low" }
        val needsDeep = isMultiAgentSynthesis ||
            noChangeStreak >= 1 ||
            stallFuseStreak >= 2 ||
            oscillationDetected ||
            verifyNudges > 0

        if (needsDeep) {
            val chosenModel = strongModelAlias.trim().ifEmpty { primaryModelAlias }
            val chosenEffort = if (cleanBase == "low" || cleanBase == "minimal") "high" else cleanBase
            val reason = when {
                isMultiAgentSynthesis -> "multi_agent_synthesis"
                oscillationDetected -> "oscillation_recovery"
                noChangeStreak >= 1 -> "no_change_recovery"
                stallFuseStreak >= 2 -> "stall_escalation"
                else -> "goal_verification"
            }
            return RoutingDecision(Tier.DEEP_PRO, chosenModel, chosenEffort, reason)
        }

        return RoutingDecision(
            tier = Tier.FAST_FLASH,
            modelAlias = primaryModelAlias,
            reasoningEffort = cleanBase,
            reason = "fast_progress_lane",
        )
    }

    fun selectForSubagentWorker(primaryModelAlias: String): RoutingDecision =
        RoutingDecision(
            tier = Tier.FAST_FLASH,
            modelAlias = primaryModelAlias,
            reasoningEffort = "low",
            reason = "subagent_fast_worker",
        )
}
