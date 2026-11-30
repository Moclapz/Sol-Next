/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 System Assist Trampoline Activity)
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.os

import ai.sol.next.SolNextApp
import ai.sol.next.canvas.SolCanvasActivity
import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Zero-flash translucent Activity answering Android `ACTION_ASSIST`, `ACTION_VOICE_COMMAND`,
 * and hardware assistant button triggers, routing cleanly to the user's chosen [SolDefaultAssistAction].
 */
class SolAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as? SolNextApp
        val action = app?.defaultAssistant?.preferredAction?.value ?: SolDefaultAssistAction.LIVE_VOICE
        val launch = Intent(this, SolCanvasActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            when (action) {
                SolDefaultAssistAction.LIVE_VOICE -> putExtra(SolCanvasActivity.EXTRA_OPEN_VOICE_LIVE, true)
                SolDefaultAssistAction.SCREEN_RADAR -> putExtra(SolCanvasActivity.EXTRA_SCREEN_RADAR, true)
                SolDefaultAssistAction.CHAT_HOME -> putExtra(SolCanvasActivity.EXTRA_OPEN_TAB, SolCanvasActivity.TAB_CHAT)
            }
        }
        runCatching { startActivity(launch) }
        finish()
    }
}
