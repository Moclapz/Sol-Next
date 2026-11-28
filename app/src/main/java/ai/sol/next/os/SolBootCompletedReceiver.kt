/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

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
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val um = runCatching { context.getSystemService(UserManager::class.java) }.getOrNull()
        if (um != null && !um.isUserUnlocked) return
        val app = context.applicationContext as? SolNextApp ?: return
        runCatching { app.personalPerception.refreshLivePerceptionAsync() }
        runCatching {
            ai.sol.next.personal.SolRoutineScheduler.rescheduleAll(app, app.routineStore.routines.value)
        }
        runCatching {
            val callCfg = app.calls.settings.state.value
            if (callCfg.enabled && callCfg.autoAnswer && callCfg.backgroundStandbyEnabled) {
                ai.sol.next.calls.SolCallStandbyService.start(app)
            }
        }
    }
}
