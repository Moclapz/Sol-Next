/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Offline Wake-Word FGS)
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.voice

import ai.sol.next.R
import ai.sol.next.SolNextApp
import ai.sol.next.canvas.SolCanvasActivity
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Low-power Foreground Service (`FOREGROUND_SERVICE_TYPE_MICROPHONE`) keeping offline
 * `Hi, 阿比比` voice wake-word standby active cleanly on Android 14/15/16.
 */
class SolWakeWordService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? SolNextApp
        if (intent?.action == ACTION_STOP) {
            app?.realtimeVoicePrefs?.setWakeWordEnabled(false)
            app?.wakeWord?.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // Prevent START_STICKY restarts from creating a zombie FGS when wake word is disabled!
        if (app?.realtimeVoicePrefs?.state?.value?.wakeWordEnabled != true) {
            app?.wakeWord?.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return START_NOT_STICKY
        }

        val phrase = app.realtimeVoicePrefs.state.value.wakePhrase
        val notification = buildNotification(phrase)
        runCatching {
            // FOREGROUND_SERVICE_TYPE_MICROPHONE requires Android 11 (API 30 / Build.VERSION_CODES.R)+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        }.onFailure {
            stopSelf()
            return START_NOT_STICKY
        }

        activeInstance = this
        runningPhrase = phrase
        app.wakeWord.start()
        return START_STICKY
    }

    /** Updates the live foreground notification cleanly when the user edits the wake phrase. */
    fun updateNotification(phrase: String) {
        val clean = phrase.trim().ifBlank { SolRealtimeVoiceConfig.DEFAULT_WAKE_PHRASE }
        if (clean == runningPhrase) return
        runningPhrase = clean
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, buildNotification(clean))
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
            runningPhrase = null
        }
        (application as? SolNextApp)?.wakeWord?.stop()
        super.onDestroy()
    }

    private fun buildNotification(phrase: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm?.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Offline voice wake-up (Hi, Sol)",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Staying in low-power on-device voice wake-up standby — say \"$phrase\" to wake Sol Next"
                setShowBadge(false)
            }
            nm?.createNotificationChannel(ch)
        }
        val openIntent = Intent(this, SolCanvasActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPi = PendingIntent.getActivity(
            this, 9501, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, SolWakeWordService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 9502, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sol_next)
            .setContentTitle("Sol voice wake-up on standby")
            .setContentText("Say \"$phrase\" anytime to wake · 100% local offline low-power")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Pause wake-up", stopPi).build())
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "sol_wake_word_standby_v1"
        private const val NOTIF_ID = 9509
        const val ACTION_STOP = "ai.sol.next.action.STOP_WAKE_WORD"

        @Volatile private var activeInstance: SolWakeWordService? = null
        @Volatile private var runningPhrase: String? = null

        fun updateNotification(phrase: String) {
            activeInstance?.updateNotification(phrase)
        }

        fun sync(context: Context, enabled: Boolean) {
            val appCtx = context.applicationContext
            if (!enabled) {
                runningPhrase = null
                runCatching { appCtx.stopService(Intent(appCtx, SolWakeWordService::class.java)) }
                return
            }
            if (ContextCompat.checkSelfPermission(appCtx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            val solApp = appCtx as? SolNextApp
            val phrase = solApp?.realtimeVoicePrefs?.state?.value?.wakePhrase
                ?: SolRealtimeVoiceConfig.DEFAULT_WAKE_PHRASE
            val existing = activeInstance
            if (existing != null) {
                if (runningPhrase != phrase) {
                    existing.updateNotification(phrase)
                }
                solApp?.wakeWord?.start()
                return
            }
            val i = Intent(appCtx, SolWakeWordService::class.java)
            runCatching {
                ContextCompat.startForegroundService(appCtx, i)
            }
        }
    }
}
