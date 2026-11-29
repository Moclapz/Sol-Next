/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Private Hyper-Agent)
 */

package ai.sol.next.core.hyper

/**
 * **Sol Next v9.5.0 — Deterministic Blocker & Anti-Loop State Machine**
 *
 * Detects hard human-required gates (`CAPTCHA`, `LOGIN`, `PAYMENT`), platform rate limits (`429`),
 * and dead-loop retries in `< 1ms` so the agent NEVER wastes 5+ LLM turns blindly clicking a broken
 * button or CAPTCHA slider.
 */
object SolBlockerStateMachine {
    enum class BlockerKind {
        NONE,
        CAPTCHA_OR_SLIDER,
        LOGIN_OR_AUTH,
        PAYMENT_OR_PASSWORD,
        RATE_LIMITED,
        DEAD_LOOP,
    }

    enum class RecoveryAction {
        CONTINUE,
        HANDOFF_TO_USER,
        GRACEFUL_BACKOFF,
        ESCALATE_AND_REGROUND,
    }

    data class Assessment(
        val kind: BlockerKind,
        val action: RecoveryAction,
        val message: String = "",
    )

    private val CAPTCHA_RE = Regex(
        "(请进行安全验证|拖动滑块|滑块验证|拼图验证|请按顺序点击|点选验证|人机验证|verify you are human|recaptcha|hcaptcha|turnstile|security verification)",
        RegexOption.IGNORE_CASE,
    )
    private val LOGIN_RE = Regex(
        "(请先登录|登录已过期|手机号验证码登录|短信验证码登录|扫码登录|一键登录|sign in to continue|log in required)",
        RegexOption.IGNORE_CASE,
    )
    private val PAYMENT_RE = Regex(
        "(请输入支付密码|验证指纹支付|刷脸支付|确认支付\\s*[¥￥$]|输入交易密码)",
        RegexOption.IGNORE_CASE,
    )
    private val RATE_LIMIT_RE = Regex(
        "(操作过于频繁|请求过于频繁|账户目前受到限制|http\\s*429|rate limit reached|too many requests|请稍后再试)",
        RegexOption.IGNORE_CASE,
    )

    fun assess(
        screenOrDomText: String,
        recentActionSignatures: List<String> = emptyList(),
        noChangeStreak: Int = 0,
    ): Assessment {
        val sample = screenOrDomText.take(2_500)
        CAPTCHA_RE.find(sample)?.let { m ->
            return Assessment(
                kind = BlockerKind.CAPTCHA_OR_SLIDER,
                action = RecoveryAction.HANDOFF_TO_USER,
                message = "检测到安全验证/滑块门禁（${m.value}），已暂停并交由你手动完成，完成后说「继续」即可。",
            )
        }
        PAYMENT_RE.find(sample)?.let { m ->
            return Assessment(
                kind = BlockerKind.PAYMENT_OR_PASSWORD,
                action = RecoveryAction.HANDOFF_TO_USER,
                message = "检测到支付/密码确认界面（${m.value}），已按安全策略暂停交由你亲自操作。",
            )
        }
        RATE_LIMIT_RE.find(sample)?.let { m ->
            return Assessment(
                kind = BlockerKind.RATE_LIMITED,
                action = RecoveryAction.GRACEFUL_BACKOFF,
                message = "目标服务触发频率限制（${m.value}），已自动停止盲目重试并切换替代路径。",
            )
        }
        if (noChangeStreak >= 2 && recentActionSignatures.size >= 2) {
            val last = recentActionSignatures.last()
            val prev = recentActionSignatures[recentActionSignatures.lastIndex - 1]
            if (last == prev) {
                return Assessment(
                    kind = BlockerKind.DEAD_LOOP,
                    action = RecoveryAction.ESCALATE_AND_REGROUND,
                    message = "检测到连续重复动作（$last）且界面无变化，已自动升级强推理模型并触发视觉重定位。",
                )
            }
        }
        LOGIN_RE.find(sample)?.let { m ->
            return Assessment(
                kind = BlockerKind.LOGIN_OR_AUTH,
                action = RecoveryAction.HANDOFF_TO_USER,
                message = "检测到需要登录鉴权（${m.value}），请先在设备上完成登录后继续。",
            )
        }
        return Assessment(BlockerKind.NONE, RecoveryAction.CONTINUE)
    }
}
