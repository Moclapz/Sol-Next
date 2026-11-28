/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.personal

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar
import java.util.TimeZone

/**
 * AlarmManager scheduler for persisted [SolRoutine] tasks.
 *
 * Uses `setExactAndAllowWhileIdle` ONLY when `Build.VERSION.SDK_INT < 31` or
 * `AlarmManager.canScheduleExactAlarms()` is true; otherwise falls back cleanly to
 * `setAndAllowWhileIdle` so it NEVER throws `SecurityException` on Android 12–16!
 */
object SolRoutineScheduler {
    const val ACTION_RUN_ROUTINE = "ai.sol.next.action.RUN_ROUTINE"
    const val EXTRA_ROUTINE_ID = "sol_routine_id"

    /**
     * Computes the next wall-clock epoch millisecond at `hour:minute:00.000` strictly after [nowMs].
     * Pure & deterministic for unit tests with explicit [nowMs] and [timeZone].
     */
    fun computeNextTriggerAtMs(
        hour: Int,
        minute: Int,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, m)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun requestCodeFor(routineId: String): Int =
        (routineId.hashCode() and 0x0FFF_FFFF) or 0x1000_0000

    fun schedule(
        context: Context,
        routine: SolRoutine,
        nowMs: Long = System.currentTimeMillis(),
    ): Long? {
        val appCtx = context.applicationContext
        if (!routine.enabled || SolRoutineStore.isHighRiskPrompt(routine.prompt)) {
            cancel(appCtx, routine.id)
            return null
        }
        val am = appCtx.getSystemService(AlarmManager::class.java) ?: return null
        val triggerAtMs = computeNextTriggerAtMs(routine.hour, routine.minute, nowMs)
        val pending = buildPendingIntent(appCtx, routine.id)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)

        val exactOk = if (canExact) {
            runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pending)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        if (!exactOk) {
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pending)
            }
        }
        return triggerAtMs
    }

    fun cancel(context: Context, routineId: String) {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(appCtx, SolRoutineReceiver::class.java).apply {
            action = ACTION_RUN_ROUTINE
            putExtra(EXTRA_ROUTINE_ID, routineId)
        }
        val existing = PendingIntent.getBroadcast(
            appCtx,
            requestCodeFor(routineId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existing != null) {
            runCatching { am.cancel(existing) }
            runCatching { existing.cancel() }
        }
    }

    fun rescheduleAll(context: Context, routines: List<SolRoutine>) {
        val appCtx = context.applicationContext
        for (r in routines) {
            if (r.enabled) {
                schedule(appCtx, r)
            } else {
                cancel(appCtx, r.id)
            }
        }
    }

    private fun buildPendingIntent(context: Context, routineId: String): PendingIntent {
        val intent = Intent(context, SolRoutineReceiver::class.java).apply {
            action = ACTION_RUN_ROUTINE
            putExtra(EXTRA_ROUTINE_ID, routineId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(routineId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
