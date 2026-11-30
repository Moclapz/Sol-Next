/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.os

import ai.sol.next.SolNextApp
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager

/**
 * Restores user-enabled background perception / proactive assistant & standby checks on device boot
 * (after credential-encrypted storage is unlocked) or in-place app upgrade (`MY_PACKAGE_REPLACED`).
 */
class SolBootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }
        val um = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
        if (um != null && !um.isUserUnlocked) return
        val app = context.applicationContext as? SolNextApp ?: return
        runCatching { app.personalPerception.refreshLivePerceptionAsync() }
        runCatching {
            val routines = app.routineStore.routines.value
            ai.sol.next.personal.SolRoutineScheduler.rescheduleAll(app, routines)
        }
        // SOLOMON FORK (2026-11-29): AI-call standby start removed with the deleted calls module.
    }
}
