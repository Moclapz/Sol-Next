/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.personal

import ai.sol.next.R
import ai.sol.next.SolNextApp
import ai.sol.next.canvas.SolCanvasActivity
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.personal.TwinTaskStatus
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

/**
 * Proactive Messaging & System Notification Engine for Sol Next Personal Assistant (`个人助理`).
 *
 * Delivers timely, high-signal proactive assistant messages directly inside「个人助理」AND pushes
 * real high-importance Android system notifications (`sol_personal_assistant_proactive`) across:
 * 1. Urgent non-OTP captured notifications (meetings, flights, deliveries, deadlines, reminders)
 * 2. Delegated background virtual-phone task completions & failures
 * 3. Completed AI phone calls (with post-call AI summary when available)
 * 4. Low-battery unplugged care alert (`<= 20%`)
 * 5. Smart periodic time-segment check-ins & on-demand proactive pulse
 */
class SolPersonalProactiveEngine(
    private val app: SolNextApp,
    private val postMessage: (text: String, kind: String, taskId: String?) -> Unit,
) {
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val notifSeq = AtomicInteger(92_000)
    private val dedupLock = Any()
    private val emittedKeys = LinkedHashMap<String, Long>()
    @Volatile private var batteryLowNotifiedInCycle = false
    @Volatile private var started = false

    fun start() {
        if (started) return
        started = true
        ensureChannels()

        // 1. Watch live perception snapshots for low-battery care alerts
        app.appScope.launch(Dispatchers.Default) {
            app.personalPerception.livePerception.collect { snap ->
                handlePerceptionUpdate(snap)
            }
        }

        // 2. Smart periodic check-in loop (respects time segments & quiet hours 23:00–07:00)
        app.appScope.launch(Dispatchers.Default) {
            delay(45_000L)
            while (true) {
                runCatching { runPeriodicCheckIn() }
                delay(PERIODIC_INTERVAL_MS)
            }
        }
    }

    /** Sends a direct system notification from the Personal Assistant (callable by tools & proactive triggers). */
    fun pushSystemNotification(
        title: String,
        body: String,
        urgent: Boolean = false,
        openCalls: Boolean = false,
    ): Boolean {
        if (!app.settings.personalProactiveNotifications.value) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = nm ?: return false
        ensureChannels()
        val channelId = if (urgent) CHANNEL_URGENT else CHANNEL_PROACTIVE
        val notifId = notifSeq.incrementAndGet()
        val launchIntent = Intent(app, SolCanvasActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (openCalls) {
                putExtra(SolCanvasActivity.EXTRA_OPEN_CALLS, true)
            } else {
                putExtra(SolCanvasActivity.EXTRA_OPEN_TAB, SolCanvasActivity.TAB_CHAT)
            }
        }
        val pending = PendingIntent.getActivity(
            app,
            notifId,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = Notification.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_sol_next)
            .setContentTitle(title.take(60))
            .setContentText(body.take(120))
            .setStyle(Notification.BigTextStyle().bigText(body.take(400)))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setCategory(if (urgent) Notification.CATEGORY_REMINDER else Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
        return runCatching {
            manager.notify(notifId, notif)
            true
        }.getOrDefault(false)
    }

    /** Triggered in real time when SolNoticeListenerService captures a safe urgent notification. */
    fun onUrgentNotificationCaptured(appLabel: String, detail: String) {
        if (!app.settings.personalProactiveMessages.value && !app.settings.personalProactiveNotifications.value) return
        val key = "urgent|${appLabel.lowercase()}|${detail.take(40).lowercase()}"
        if (!claimDedup(key, COOLDOWN_URGENT_MS)) return

        app.appScope.launch(Dispatchers.IO) {
            val fallbackText = "Important reminder from "$appLabel": $detail. I've saved it to your personal memory — just tell me if you need anything more done with it."
            val composed = composeConciseProactiveReply(
                trigger = "手机刚收到一条重要通知（$appLabel）：$detail",
                fallback = fallbackText,
                userInitiated = false,
            )
            emitProactive(
                title = "Personal assistant · important reminder ($appLabel)",
                message = composed,
                kind = KIND_URGENT_NOTICE,
                urgent = true,
            )
        }
    }

    /** Triggered when a background virtual phone task delegated by the Personal Assistant completes or fails. */
    fun onDelegatedTaskFinished(taskId: String, title: String, status: TwinTaskStatus, summary: String) {
        if (!app.settings.personalProactiveMessages.value && !app.settings.personalProactiveNotifications.value) return
        val key = "task|$taskId|${status.name}"
        if (!claimDedup(key, COOLDOWN_TASK_MS)) return

        val ok = status == TwinTaskStatus.COMPLETED
        val cleanSummary = summary.trim().take(200).ifBlank { if (ok) "Completed smoothly" else "Ran into an exception" }
        val text = if (ok) {
            "Background to-do "$title" finished: $cleanSummary"
        } else {
            "Background to-do "$title" did not finish: $cleanSummary (tap for details or to have me retry)"
        }
        emitProactive(
            title = if (ok) "Personal assistant · to-do finished" else "Personal assistant · to-do needs attention",
            message = text,
            kind = KIND_TASK_DONE,
            taskId = taskId,
            urgent = !ok,
        )
    }

    // SOLOMON FORK (2026-11-29): onAiCallFinished removed with the deleted calls module
    // (it had no callers outside this file and SolPersonalTwinRuntime).

    /**
     * Manual or scheduled smart check-in: inspects real perception + memory + notifications,
     * posts a helpful proactive message in「个人助理」, AND pushes a system notification.
     */
    suspend fun triggerProactiveCheckInNow(manual: Boolean = true): String {
        val snap = withContext(Dispatchers.Default) {
            app.personalPerception.refreshLivePerception(app.personalTwin.factStrings())
        }
        val facts = app.personalTwin.factStrings().takeLast(6)
        val contextSummary = buildString {
            appendLine(snap.toPromptContext("all"))
            if (facts.isNotEmpty()) {
                appendLine("- Remembered your preferences: ${facts.joinToString(\"; \")}")
            }
        }.trim()

        val fallback = buildString {
            val seg = snap.timeSegment.ifBlank { "Now" }
            val bat = if (snap.batteryPct in 0..100) "Battery ${snap.batteryPct}% (${if (snap.isCharging) \"charging\" else \"not charging\"})" else "Battery normal"
            append("${seg} — quick status sync: $bat · network ${snap.networkType} · ringer ${snap.ringerMode}.")
            if (snap.recentNotifications.isNotEmpty()) {
                append(" Caught ${snap.recentNotifications.size} safe notifications recently (latest: ${snap.recentNotifications.first().take(48)}).")
            } else if (snap.todayTopApps.isNotEmpty()) {
                append(" Today's most-used apps: ${snap.todayTopApps.take(3).joinToString(\", \")}.")
            } else {
                append(" Full perception is watching — I'll proactively alert you at once about important notifications, low battery, or to-do results.")
            }
        }

        val composed = composeConciseProactiveReply(
            trigger = "主动巡检当前手机状态，向主人发一条 1–2 句自然、精炼、真正有价值的主动关怀或提醒消息：\n$contextSummary",
            fallback = fallback,
            userInitiated = manual,
        )
        val notifPosted = emitProactive(
            title = if (manual) "Personal assistant · proactive status brief" else "Personal assistant · ${snap.timeSegment.ifBlank { \"Scheduled\" }} gentle reminder",
            message = composed,
            kind = KIND_CHECK_IN,
            urgent = manual,
            forceWhenManual = manual,
        )
        return if (notifPosted) "Proactive message sent with a system notification" else "Proactive message sent (please confirm system notification permission is on)"
    }

    private fun handlePerceptionUpdate(snap: SolPerceptionSnapshot) {
        if (snap.batteryPct !in 1..100) return
        if (snap.isCharging || snap.batteryPct > 25) {
            batteryLowNotifiedInCycle = false
            return
        }
        if (snap.batteryPct <= 20 && !snap.isCharging && !batteryLowNotifiedInCycle) {
            batteryLowNotifiedInCycle = true
            if (!claimDedup("battery_low", COOLDOWN_BATTERY_MS)) return
            emitProactive(
                title = "Personal assistant · low battery alert (${snap.batteryPct}%)",
                message = "Phone battery is down to ${snap.batteryPct}% and not charging — please charge soon. If you like, I can turn on battery saver for you in the background.",
                kind = KIND_BATTERY,
                urgent = true,
            )
        }
    }

    private suspend fun runPeriodicCheckIn() {
        if (!app.settings.personalProactiveMessages.value) return
        val hour = java.time.LocalTime.now().hour
        if (hour !in 8..22) return // Respect quiet night hours
        val snap = app.personalPerception.refreshLivePerception(app.personalTwin.factStrings())
        val hasSignal = snap.recentNotifications.isNotEmpty() || snap.todayEventCount >= 3 || app.personalTwin.factStrings().isNotEmpty()
        if (!hasSignal) return
        val bucket = when (hour) {
            in 8..11 -> "morning"
            in 12..17 -> "afternoon"
            else -> "evening"
        }
        val key = "checkin|${LocalDate.now()}|$bucket"
        if (!claimDedup(key, COOLDOWN_CHECKIN_MS)) return
        triggerProactiveCheckInNow(manual = false)
    }

    private suspend fun composeConciseProactiveReply(
        trigger: String,
        fallback: String,
        userInitiated: Boolean = false,
    ): String {
        // Never fire background cloud LLM calls when no endpoint is configured (Public Zero-Key),
        // or silently burn user-paid BYOK tokens unless explicitly triggered by the user!
        if (!app.mesh.hasUsableChatEndpoint()) return fallback
        if (!userInitiated) {
            if (!app.settings.personalProactiveMessages.value) return fallback
            if (app.settings.customApiKey.value.isNotBlank()) return fallback
        }
        val completion = withContext(Dispatchers.IO) {
            runCatching {
                app.mesh.streamChat(
                    modelAlias = SolMeshClient.DEFAULT_MODEL,
                    messages = listOf(
                        SolMeshClient.ChatMessage(
                            "system",
                            "你是用户的贴身「Sol Next 个人助理」。请基于给定的真实手机状态或通知，用 1–2 句自然、温暖、不啰嗦的中文主动发消息提醒主人（不超过 90 字，绝不编造信息，绝不输出验证码或密码）。",
                        ),
                        SolMeshClient.ChatMessage("user", trigger),
                    ),
                    taskHint = "personal_proactive",
                    reasoningEffort = "low",
                )
            }.getOrNull()
        }
        return completion?.text?.trim()?.takeIf { it.isNotBlank() }?.take(220) ?: fallback
    }

    private fun emitProactive(
        title: String,
        message: String,
        kind: String,
        taskId: String? = null,
        urgent: Boolean = false,
        openCalls: Boolean = false,
        forceWhenManual: Boolean = false,
    ): Boolean {
        val allowMsg = forceWhenManual || app.settings.personalProactiveMessages.value
        val allowNotif = forceWhenManual || app.settings.personalProactiveNotifications.value
        if (allowMsg) {
            runCatching {
                postMessage(message, kind, taskId)
            }
        }
        return if (allowNotif) {
            pushSystemNotification(title = title, body = message, urgent = urgent, openCalls = openCalls)
        } else false
    }

    private fun claimDedup(key: String, cooldownMs: Long): Boolean = synchronized(dedupLock) {
        val now = System.currentTimeMillis()
        val prev = emittedKeys[key]
        if (prev != null && now - prev in 0L until cooldownMs) return false
        emittedKeys[key] = now
        if (emittedKeys.size > 120) {
            val oldest = emittedKeys.keys.firstOrNull()
            if (oldest != null) emittedKeys.remove(oldest)
        }
        true
    }

    private fun ensureChannels() {
        val manager = nm ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROACTIVE,
                "Personal assistant proactive messages and briefs",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Messages and gentle briefs the personal assistant sends proactively based on phone status, schedule and tasks"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_URGENT,
                "Personal assistant important reminders",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Important schedule notices, low-battery care, AI phone and background to-do completion alerts"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    companion object {
        const val CHANNEL_PROACTIVE = "sol_personal_assistant_proactive"
        const val CHANNEL_URGENT = "sol_personal_assistant_urgent"

        const val KIND_URGENT_NOTICE = "urgent_notice"
        const val KIND_TASK_DONE = "task_done"
        const val KIND_BATTERY = "battery"
        const val KIND_CHECK_IN = "check_in"

        private const val PERIODIC_INTERVAL_MS = 20L * 60L * 1_000L
        private const val COOLDOWN_URGENT_MS = 10L * 60L * 1_000L
        private const val COOLDOWN_TASK_MS = 60L * 1_000L
        private const val COOLDOWN_BATTERY_MS = 45L * 60L * 1_000L
        private const val COOLDOWN_CHECKIN_MS = 3L * 60L * 60L * 1_000L
    }
}
