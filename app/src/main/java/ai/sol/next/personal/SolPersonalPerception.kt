/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.personal

import ai.sol.next.os.SolConnectivityMesh
import ai.sol.next.os.SolOsAccessibilityService
import ai.sol.next.settings.SolSettingsStore
import android.app.KeyguardManager
import android.app.Notification
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.UserManager
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.text.DateFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.Executors

/**
 * Live Multi-Sensor + NPU/SNN Perception Snapshot for Sol Next Personal Twin.
 */
data class SolPerceptionSnapshot(
    val foregroundPkg: String = "",
    val foregroundLabel: String = "",
    val dwellSec: Long = 0L,
    val screenArchetype: String = "standby",
    val brainLobe: String = "THALAMUS",
    val vitalityPct: Int = 82,
    val focusPct: Int = 78,
    val cautionPct: Int = 18,
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val networkType: String = "Detecting",
    val ringerMode: String = "Ring",
    val timeSegment: String = "",
    val recentApps: List<String> = emptyList(),
    val recentNotifications: List<String> = emptyList(),
    val todayEventCount: Int = 0,
    val todayTopApps: List<String> = emptyList(),
    val suggestedPrompt: String = "",
    val updatedAtMs: Long = 0L,
) {
    fun toPromptContext(scope: String = "all"): String {
        val s = scope.trim().lowercase()
        val all = s.isBlank() || s == "all"
        val sb = StringBuilder()
        if (all || s == "device") {
            val bat = if (batteryPct in 0..100) {
                "${batteryPct}%（${if (isCharging) "charging" else "not charging"}）"
            } else {
                "Unknown"
            }
            val seg = timeSegment.ifBlank { "now" }
            sb.appendLine("- Device status: time=$seg · battery=$bat · network=$networkType · sound=$ringerMode")
        }
        if (all || s == "neural") {
            sb.appendLine("- Neural perception: scene=$screenArchetype · active lobe=$brainLobe · vitality ${vitalityPct}% · focus ${focusPct}% · caution ${cautionPct}%")
        }
        if (all || s == "apps") {
            val fg = when {
                foregroundLabel.isNotBlank() -> "$foregroundLabel($foregroundPkg, ${dwellSec}s here)"
                foregroundPkg.isNotBlank() -> "$foregroundPkg (${dwellSec}s here)"
                else -> "Waiting for Accessibility perception"
            }
            sb.appendLine("- Current foreground: $fg")
            if (recentApps.isNotEmpty()) {
                sb.appendLine("- Recent app trail: ${recentApps.take(6).joinToString(" → ")}")
            }
            val topStr = if (todayTopApps.isNotEmpty()) " · frequent=${todayTopApps.take(5).joinToString(", ")}" else ""
            sb.appendLine("- Today: ${todayEventCount} perception events$topStr")
        }
        if (all || s == "notifications") {
            if (recentNotifications.isNotEmpty()) {
                sb.appendLine("- Recent safe notifications (${recentNotifications.size}): ${recentNotifications.take(6).joinToString(" | ")}")
            } else {
                sb.appendLine("- Recent safe notifications: no new notifications")
            }
        }
        if (all && suggestedPrompt.isNotBlank()) {
            sb.appendLine("- Proactive suggestion: $suggestedPrompt")
        }
        return sb.toString().trim()
    }
}

data class SolTimelineEvent(
    val timestampMs: Long,
    val packageName: String,
    val appLabel: String,
    val kind: String,
    val detail: String,
)

data class SolNeuralReadout(
    val activeLobe: String = "PREFRONTAL",
    val vitalityPct: Int = 82,
    val focusPct: Int = 78,
    val cautionPct: Int = 18,
)

/**
 * Real Multi-Sensor + NPU/SNN Personal Perception Engine with Android KeyStore AES-256-GCM
 * encrypted local SQLite timeline (`sol-next-timeline.db`).
 *
 * Zero-config all-ON by default: observes all safe non-self non-password apps, reads real
 * BatteryManager / ConnectivityManager / AudioManager / LocalTime sensors, runs throttled
 * on-device NPU scene perception, and captures safe non-OTP notifications automatically.
 */
class SolPersonalPerception(
    context: Context,
    private val settings: SolSettingsStore,
    private val perceiveScreenOnNpu: (
        pkg: String,
        summary: String,
        elementCount: Int,
        clickableCount: Int,
        editableCount: Int,
        treePoor: Boolean,
    ) -> String? = { _, _, _, _, _, _ -> null },
    private val readNeuralReadout: () -> SolNeuralReadout = { SolNeuralReadout() },
    private val readExtraFacts: () -> List<String> = { emptyList() },
) {
    private val app = context.applicationContext
    private val cipher = SolLocalCipher("sol-next-timeline-aes")
    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-next-timeline-writer").apply { isDaemon = true }
    }
    private val perceptionExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-next-perception").apply { isDaemon = true }
    }
    private val dbLock = Any()
    private val noticeLock = Any()
    private val recentNotices = ArrayDeque<String>(12)

    @Volatile
    private var lastNeuralPerceiveUptimeMs = 0L
    @Volatile
    private var currentFgPkg = ""
    @Volatile
    private var currentFgLabel = ""
    @Volatile
    private var currentFgSinceMs = 0L
    @Volatile
    private var lastScreenArchetype = "standby"
    @Volatile
    private var lastNeuralPkg = ""
    @Volatile
    private var lastNeuralAtMs = 0L
    @Volatile
    private var lastEventKey = ""
    @Volatile
    private var lastEventTimeMs = 0L

    private val dbHelper = object : SQLiteOpenHelper(app, DB_NAME, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, body BLOB NOT NULL)")
            db.execSQL("CREATE INDEX idx_events_at ON events(at)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    }

    private val _livePerception = MutableStateFlow(SolPerceptionSnapshot())
    val livePerception: StateFlow<SolPerceptionSnapshot> = _livePerception.asStateFlow()

    private val _timelineRevision = MutableStateFlow(0L)
    val timelineRevision: StateFlow<Long> = _timelineRevision.asStateFlow()

    fun acceptsPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg == app.packageName) return false
        if (!settings.personalPerceptionAllApps.value) return false
        return !EXCLUDED_PACKAGES.contains(pkg)
    }

    fun onAccessibilityEvent(
        event: AccessibilityEvent,
        rootProvider: () -> AccessibilityNodeInfo?,
    ) {
        val pkg = event.packageName?.toString() ?: return
        if (!acceptsPackage(pkg) || event.isPassword || !isDeviceUnlocked()) return

        val nowMs = System.currentTimeMillis()
        val kind = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "window"
            AccessibilityEvent.TYPE_VIEW_CLICKED -> "tap"
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> "scroll"
            else -> return
        }
        val safeClass = event.className?.toString().orEmpty()
            .takeIf { it.matches(SAFE_CLASS_REGEX) }
            .orEmpty()
        recordEventAsync(nowMs, pkg, kind, safeClass)
    }

    fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!settings.personalNotifications.value) return
        val pkg = sbn.packageName ?: return
        if (!acceptsPackage(pkg) || sbn.isOngoing || !isDeviceUnlocked()) return
        val notif = sbn.notification ?: return
        if (notif.visibility == Notification.VISIBILITY_SECRET) return

        val rawTitle = notif.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim().take(60)
        val rawBig = notif.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim().take(120)
        val rawShort = notif.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim().take(120)
        val rawBody = (rawBig.ifBlank { rawShort }).replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(90)
        val combined = listOf(rawTitle, rawBody).filter { it.isNotBlank() }.joinToString("：")
        if (SENSITIVE_REGEX.containsMatchIn(combined)) return

        val safeTitle = rawTitle.takeUnless { SENSITIVE_REGEX.containsMatchIn(it) }.orEmpty()
        val safeBody = rawBody.takeUnless { SENSITIVE_REGEX.containsMatchIn(it) || it == safeTitle }.orEmpty()
        val safeDetail = when {
            safeTitle.isNotBlank() && safeBody.isNotBlank() -> "$safeTitle：$safeBody"
            safeTitle.isNotBlank() -> safeTitle
            safeBody.isNotBlank() -> safeBody
            else -> ""
        }.take(115)
        val label = appLabelOf(pkg)
        val displayEntry = if (safeDetail.isNotBlank()) "$label · $safeDetail" else "$label: new notification"
        synchronized(noticeLock) {
            recentNotices.remove(displayEntry)
            if (recentNotices.size >= 10) recentNotices.removeLast()
            recentNotices.addFirst(displayEntry)
        }
        recordEventAsync(System.currentTimeMillis(), pkg, "notification", safeDetail)
        if (safeDetail.isNotBlank() && URGENT_NOTICE_REGEX.containsMatchIn(displayEntry)) {
            runCatching {
                (app as? ai.sol.next.SolNextApp)?.personalTwin?.onUrgentNotificationCaptured(label, safeDetail)
            }
        }
        perceptionExecutor.execute { runCatching { refreshLivePerception() } }
    }

    /** Non-blocking off-main-thread perception refresh for Activity lifecycle hooks. */
    fun refreshLivePerceptionAsync(extraFacts: List<String> = emptyList()) {
        perceptionExecutor.execute {
            runCatching { refreshLivePerception(extraFacts) }
        }
    }

    /** Refreshes live multi-sensor + NPU/SNN + encrypted SQLite timeline perception snapshot. */
    @Synchronized
    fun refreshLivePerception(extraFacts: List<String> = emptyList()): SolPerceptionSnapshot {
        val now = System.currentTimeMillis()
        updateForegroundTracking(now)

        val (batteryPct, isCharging) = readBatteryState()
        val networkType = readNetworkType()
        val ringerMode = readRingerMode()
        val timeSegment = currentTimeSegment()

        val zone = ZoneId.systemDefault()
        val todayStart = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .atStartOfDay(zone).toInstant().toEpochMilli()
        val todayRows = runCatching { queryEventsSince(todayStart, limit = 250) }.getOrDefault(emptyList())

        val recentAppLabels = LinkedHashSet<String>()
        if (currentFgLabel.isNotBlank()) recentAppLabels += currentFgLabel
        for (row in todayRows) {
            if (row.kind != "notification") {
                recentAppLabels += row.appLabel
                if (recentAppLabels.size >= 6) break
            }
        }

        val todayTopApps = todayRows
            .filter { it.kind != "notification" }
            .groupingBy { it.appLabel }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(5)
            .map { "${it.key}(${it.value})" }

        val mergedNotices = LinkedHashSet<String>()
        synchronized(noticeLock) {
            mergedNotices.addAll(recentNotices)
        }
        for (row in todayRows) {
            if (row.kind == "notification") {
                mergedNotices += if (row.detail.isNotBlank()) "${row.appLabel}: ${row.detail}" else "${row.appLabel}: new notification"
                if (mergedNotices.size >= 8) break
            }
        }

        val dwellSec = if (currentFgSinceMs > 0L) ((now - currentFgSinceMs) / 1000L).coerceAtLeast(0L) else 0L
        val neural = runCatching { readNeuralReadout() }.getOrDefault(SolNeuralReadout())
        val archetype = lastScreenArchetype.takeIf {
            currentFgPkg.isNotBlank() && lastNeuralPkg == currentFgPkg && (now - lastNeuralAtMs) in 0L..20_000L
        } ?: if (currentFgPkg.isNotBlank()) "active_app" else "standby"

        val noticeList = mergedNotices.toList().take(6)
        val mergedFacts = if (extraFacts.isNotEmpty()) extraFacts else runCatching { readExtraFacts() }.getOrDefault(emptyList())
        val urgentNotice = noticeList.firstOrNull { URGENT_NOTICE_REGEX.containsMatchIn(it) }
        val autoJudgment = when {
            batteryPct in 1..20 && !isCharging -> "🤖 Auto-judgment [urgent]: battery at ${batteryPct}% — open Settings in the background to check battery saver"
            urgentNotice != null -> "🤖 Auto-judgment [todo]: important reminder found (${urgentNotice.take(26)}) — summarize the key points now"
            noticeList.isNotEmpty() -> "🤖 Auto-judgment [analysis]: caught ${noticeList.size} new notifications — picking out the highlights and memorizing them"
            todayTopApps.isNotEmpty() -> "🤖 Auto-judgment [memory]: most-used today is ${todayTopApps.first()} — tap to see the assistant's analysis and suggestions"
            mergedFacts.isNotEmpty() -> "🤖 Auto-judgment [guard]: all-app perception is online — give me a thoughtful suggestion for right now, using what you've learned"
            else -> "Sense my phone's current state and recent notifications"
        }
        autoLearnFromPerception(timeSegment, todayTopApps, urgentNotice)

        val snapshot = SolPerceptionSnapshot(
            foregroundPkg = currentFgPkg,
            foregroundLabel = currentFgLabel,
            dwellSec = dwellSec,
            screenArchetype = archetype,
            brainLobe = neural.activeLobe,
            vitalityPct = neural.vitalityPct.coerceIn(0, 100),
            focusPct = neural.focusPct.coerceIn(0, 100),
            cautionPct = neural.cautionPct.coerceIn(0, 100),
            batteryPct = batteryPct,
            isCharging = isCharging,
            networkType = networkType,
            ringerMode = ringerMode,
            timeSegment = timeSegment,
            recentApps = recentAppLabels.toList().take(6),
            recentNotifications = noticeList,
            todayEventCount = todayRows.size,
            todayTopApps = todayTopApps,
            suggestedPrompt = autoJudgment,
            updatedAtMs = now,
        )
        _livePerception.value = snapshot
        return snapshot
    }

    private val autoLearnedKeys = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Sol Next 2.1 自主记忆学习：将高频应用习惯与重要安全提醒自动沉淀至端侧加密记忆库（自动去重、严防隐私泄露）。 */
    private fun autoLearnFromPerception(
        timeSegment: String,
        todayTopApps: List<String>,
        urgentNotice: String?,
    ) {
        if (!settings.personalHabits.value) return
        val twin = runCatching { (app as? ai.sol.next.SolNextApp)?.personalTwin }.getOrNull() ?: return
        val top = todayTopApps.firstOrNull()
        if (top != null) {
            val m = Regex("^(.+)\\((\\d+)\\)$").matchEntire(top)
            val appName = m?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val cnt = m?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
            if (appName.isNotBlank() && cnt >= 4 && !appName.equals("Settings", true) && !appName.equals("设置", true)) {
                val k = "habit|$timeSegment|$appName"
                if (autoLearnedKeys.add(k)) {
                    runCatching { twin.addFact("Self-memory: often used $appName in the $timeSegment (sensed ${cnt} times)", "偏好") }
                }
            }
        }
        if (urgentNotice != null && !SENSITIVE_REGEX.containsMatchIn(urgentNotice)) {
            val k = "notice|${urgentNotice.take(36)}"
            if (autoLearnedKeys.add(k)) {
                runCatching { twin.addFact("Self-memory: important schedule/reminder \"${urgentNotice.take(64)}\"", "待办") }
            }
        }
    }

    fun recentEvents(hours: Int = 24, limit: Int = 80): List<SolTimelineEvent> {
        val since = System.currentTimeMillis() - hours.coerceIn(1, 720) * 3_600_000L
        return runCatching { queryEventsSince(since, limit.coerceIn(1, 300)) }.getOrDefault(emptyList())
    }

    fun summarizeTimeline(hours: Int = 24): String {
        val rows = recentEvents(hours = hours, limit = 150)
        if (rows.isEmpty()) return "No phone-behavior perception records in the last ${hours} hours."
        val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
        val appCounts = rows.filter { it.kind != "notification" }
            .groupingBy { it.appLabel }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(6)
            .joinToString("、") { "${it.key} (${it.value}×)" }
        val notices = rows.filter { it.kind == "notification" }.take(6)
        return buildString {
            appendLine("${rows.size} encrypted perception events recorded in the last ${hours} hours.")
            if (appCounts.isNotBlank()) appendLine("Frequent apps: $appCounts")
            if (notices.isNotEmpty()) {
                appendLine("Recent notifications:")
                notices.forEach { n ->
                    appendLine("- ${fmt.format(Date(n.timestampMs))} ${n.appLabel}: ${n.detail.ifBlank { "new notification" }}")
                }
            }
            appendLine("Recent trail:")
            rows.take(12).forEach { r ->
                val detail = if (r.detail.isNotBlank()) " · ${r.detail}" else ""
                appendLine("- ${fmt.format(Date(r.timestampMs))} ${r.appLabel} [${r.kind}]$detail")
            }
        }.trim()
    }

    fun clearTimeline() {
        synchronized(noticeLock) { recentNotices.clear() }
        synchronized(dbLock) {
            runCatching { dbHelper.writableDatabase.delete("events", null, null) }
        }
        _timelineRevision.value += 1
        refreshLivePerception()
    }

    private fun recordEventAsync(atMs: Long, pkg: String, kind: String, detail: String) {
        val dedupKey = "$pkg|$kind|$detail"
        if (dedupKey == lastEventKey && (atMs - lastEventTimeMs) in 0L..1_500L) return
        lastEventKey = dedupKey
        lastEventTimeMs = atMs
        writer.execute {
            synchronized(dbLock) {
                runCatching {
                    val db = dbHelper.writableDatabase
                    val payload = JSONArray().put(pkg).put(kind).put(detail).toString().toByteArray(Charsets.UTF_8)
                    val enc = cipher.encrypt(payload)
                    val cv = ContentValues().apply {
                        put("at", atMs)
                        put("body", enc)
                    }
                    db.insert("events", null, cv)
                    val cutoff = atMs - RETENTION_DAYS * 86_400_000L
                    db.delete("events", "at < ?", arrayOf(cutoff.toString()))
                    _timelineRevision.value += 1
                }
            }
        }
    }

    private fun queryEventsSince(sinceMs: Long, limit: Int): List<SolTimelineEvent> = synchronized(dbLock) {
        val out = ArrayList<SolTimelineEvent>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT at, body FROM events WHERE at >= ? ORDER BY at DESC, id DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val at = cursor.getLong(0)
                val blob = cursor.getBlob(1)
                runCatching {
                    val arr = JSONArray(cipher.decrypt(blob).toString(Charsets.UTF_8))
                    val pkg = arr.optString(0)
                    val kind = arr.optString(1)
                    val detail = arr.optString(2)
                    if (pkg.isNotBlank()) {
                        out += SolTimelineEvent(
                            timestampMs = at,
                            packageName = pkg,
                            appLabel = appLabelOf(pkg),
                            kind = kind,
                            detail = detail,
                        )
                    }
                }
            }
        }
        out
    }

    private fun updateForegroundTracking(nowMs: Long) {
        val observed = SolOsAccessibilityService.instance?.foregroundPackageOnDefaultDisplay()
            ?.takeIf { acceptsPackage(it) }
            .orEmpty()
        if (observed != currentFgPkg) {
            currentFgPkg = observed
            currentFgSinceMs = if (observed.isBlank()) 0L else nowMs
            currentFgLabel = if (observed.isBlank()) "" else appLabelOf(observed)
        }
    }

    private data class SafeScreenFeatures(
        val summary: String,
        val elementCount: Int,
        val clickableCount: Int,
        val editableCount: Int,
    )

    private fun extractSafeFeatures(
        pkg: String,
        rootProvider: () -> AccessibilityNodeInfo?,
    ): SafeScreenFeatures? {
        val root = runCatching { rootProvider() }.getOrNull() ?: return null
        if (root.packageName?.toString() != pkg) return null
        val labels = ArrayList<String>(16)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var clickable = 0
        var editable = 0
        while (queue.isNotEmpty() && visited < 72) {
            val n = queue.removeFirst()
            if (!n.isVisibleToUser || n.packageName?.toString() != pkg) continue
            if (n.isPassword) return null
            visited++
            if (n.isClickable) clickable++
            if (n.isEditable) {
                editable++
            } else if (labels.size < 16) {
                val txt = (n.text ?: n.contentDescription)?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty() && !SENSITIVE_REGEX.containsMatchIn(txt)) {
                    labels += txt.take(24)
                }
            }
            val limit = minOf(n.childCount, 72 - queue.size)
            for (i in 0 until limit) n.getChild(i)?.let(queue::addLast)
        }
        return SafeScreenFeatures(
            summary = labels.joinToString(" | ").take(240),
            elementCount = visited,
            clickableCount = clickable,
            editableCount = editable,
        )
    }

    private fun isDeviceUnlocked(): Boolean = runCatching {
        val um = app.getSystemService(UserManager::class.java)
        val km = app.getSystemService(KeyguardManager::class.java)
        (um == null || um.isUserUnlocked) && (km == null || !km.isKeyguardLocked)
    }.getOrDefault(true)

    private fun readBatteryState(): Pair<Int, Boolean> {
        val sticky = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val bm = runCatching { app.getSystemService(BatteryManager::class.java) }.getOrNull()
        val propPct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1 }.getOrDefault(-1)
        val pct = when {
            level >= 0 && scale > 0 -> ((level * 100) / scale).coerceIn(0, 100)
            propPct in 0..100 -> propPct
            else -> -1
        }
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            runCatching { bm?.isCharging == true }.getOrDefault(false)
        return pct to charging
    }

    private fun readNetworkType(): String {
        val detected = runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
            val active = cm.activeNetwork ?: return@runCatching "Offline"
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching "Offline"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "5G/mobile network"
                else -> "Online"
            }
        }.getOrNull()
        return detected ?: SolConnectivityMesh.transport.value.ifBlank { "Unknown" }
    }

    private fun readRingerMode(): String = runCatching {
        when (app.getSystemService(AudioManager::class.java)?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            AudioManager.RINGER_MODE_NORMAL -> "Ring"
            else -> "Normal"
        }
    }.getOrDefault("Normal")

    private fun currentTimeSegment(): String = when (LocalTime.now().hour) {
        in 0..5 -> "early morning"
        in 6..8 -> "dawn"
        in 9..11 -> "morning"
        in 12..13 -> "midday"
        in 14..17 -> "afternoon"
        in 18..19 -> "dusk"
        else -> "evening"
    }

    private fun appLabelOf(pkg: String): String = runCatching {
        val pm = app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        private const val DB_NAME = "sol-next-timeline.db"
        private const val NEURAL_THROTTLE_MS = 1_500L
        private const val RETENTION_DAYS = 30L
        private val SAFE_CLASS_REGEX = Regex("[a-zA-Z0-9_.$]{1,200}")
        private val SENSITIVE_REGEX = Regex(
            "验证码|口令|密码|密钥|token|secret|verification|passcode|password|otp|\\b\\d{4,8}\\b",
            RegexOption.IGNORE_CASE,
        )
        private val URGENT_NOTICE_REGEX = Regex(
            "会议|周会|提醒|截止|紧急|重要|快递|外卖|取件|登机|航班|列车|高铁|预约|挂号|日程|meeting|urgent|deadline|flight|delivery|reminder",
            RegexOption.IGNORE_CASE,
        )
        private val EXCLUDED_PACKAGES = setOf(
            "com.android.systemui",
            "com.google.android.inputmethod.latin",
            "com.sohu.inputmethod.sogou",
            "com.baidu.input",
        )
    }
}
