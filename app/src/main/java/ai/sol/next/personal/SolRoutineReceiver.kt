/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.personal

import ai.sol.next.R
import ai.sol.next.SolNextApp
import ai.sol.next.canvas.SolCanvasActivity
import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Receives scheduled [SolRoutine] alarms (`exported="false"` in `AndroidManifest.xml`).
 *
 * Safety-first lockscreen handling:
 * - Checks [KeyguardManager.isKeyguardLocked]. If the phone is locked and no Background Virtual
 *   Display is connected, NEVER attempts blind Display-0 taps — posts a clean Dawn Orbit
 *   notification with a 1-tap launch CTA instead.
 * - If unlocked OR Background Virtual Display is connected, dispatches cleanly via [SolSessionHub].
 */
class SolRoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SolRoutineScheduler.ACTION_RUN_ROUTINE) return
        val routineId = intent.getStringExtra(SolRoutineScheduler.EXTRA_ROUTINE_ID)?.trim().orEmpty()
        if (routineId.isEmpty()) return
        val app = context.applicationContext as? SolNextApp ?: return

        val routine = app.routineStore.getById(routineId) ?: return
        if (!routine.enabled) return
        if (SolRoutineStore.isHighRiskPrompt(routine.prompt)) {
            app.routineStore.toggle(routine.id, false)
            SolRoutineScheduler.cancel(app, routine.id)
            return
        }

        // Reschedule tomorrow's trigger immediately for daily routines; disable one-shots.
        if (routine.repeatDaily) {
            SolRoutineScheduler.schedule(
                app,
                routine,
                nowMs = System.currentTimeMillis() + 60_000L,
            )
        } else {
            app.routineStore.toggle(routine.id, false)
        }

        val km = runCatching { app.getSystemService(KeyguardManager::class.java) }.getOrNull()
        val isLocked = km?.isKeyguardLocked == true
        val vdReady = app.bgHelper.connected.value && app.settings.backgroundVirtualDisplay.value

        if (!app.hasConfiguredModelApi()) {
            postRoutineNotification(
                app = app,
                routine = routine,
                body = "定时任务「${routine.title}」已到点，请先配置模型 API Key 后点击执行。",
                openSettings = true,
            )
            app.routineStore.markRan(routine.id, "待配置模型 API Key", disableIfOneShot = true)
            return
        }

        if (isLocked && !vdReady) {
            postRoutineNotification(
                app = app,
                routine = routine,
                body = "锁屏保护中 · 轻点立即执行：${routine.prompt.take(64)}",
                openSettings = false,
            )
            app.routineStore.markRan(routine.id, "锁屏保护 · 已发送一键执行通知", disableIfOneShot = true)
            return
        }

        runCatching {
            app.session.submitIntent(
                text = routine.prompt,
                speakReply = false,
                cancelRunning = false,
            )
            app.routineStore.markRan(
                id = routine.id,
                summary = if (vdReady) "已在后台虚拟屏触发执行" else "已按时触发执行",
                disableIfOneShot = true,
            )
            if (!app.session.appInForeground.value) {
                postRoutineNotification(
                    app = app,
                    routine = routine,
                    body = if (vdReady) "已在后台虚拟屏开始执行，轻点查看实时进度" else "已开始执行，轻点查看进度",
                    openSettings = false,
                    autoLaunchPrompt = false,
                )
            }
        }.onFailure { err ->
            app.routineStore.markRan(routine.id, "触发异常：${err.message?.take(48) ?: "unknown"}", disableIfOneShot = true)
        }
    }

    private fun postRoutineNotification(
        app: SolNextApp,
        routine: SolRoutine,
        body: String,
        openSettings: Boolean,
        autoLaunchPrompt: Boolean = true,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ROUTINES,
                "定时自动任务提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "定时任务到点提醒及锁屏一键执行入口"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        val launchIntent = Intent(app, SolCanvasActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (openSettings) {
                putExtra(SolCanvasActivity.EXTRA_OPEN_TAB, SolCanvasActivity.TAB_SETTINGS)
            } else {
                putExtra(SolCanvasActivity.EXTRA_OPEN_TAB, SolCanvasActivity.TAB_TASKS)
                if (autoLaunchPrompt) {
                    putExtra(SolCanvasActivity.EXTRA_INITIAL_INTENT, routine.prompt)
                }
            }
        }
        val notifId = SolRoutineScheduler.requestCodeFor(routine.id)
        val pending = PendingIntent.getActivity(
            app,
            notifId,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = Notification.Builder(app, CHANNEL_ROUTINES)
            .setSmallIcon(R.drawable.ic_sol_next)
            .setContentTitle("定时任务 · ${routine.title.take(40)}")
            .setContentText(body.take(120))
            .setStyle(Notification.BigTextStyle().bigText(body.take(320)))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        runCatching { nm.notify(notifId, notif) }
    }

    companion object {
        const val CHANNEL_ROUTINES = "sol_smart_routines"
    }
}
