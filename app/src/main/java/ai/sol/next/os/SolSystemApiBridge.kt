/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.os

import ai.sol.next.core.graph.DirectSystemApiOutcome
import ai.sol.next.core.graph.SolInstantIntentLauncher
import ai.sol.next.core.graph.SolSystemReadIntent
import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.bluetooth.BluetoothManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Sol Next 2.2 Direct Native Android System Interface + `uid=2000` System Shell Compiler.
 *
 * Processes single AND compound multi-command tasks directly at the Android OS layer in 1–30 ms
 * with ZERO LLM latency, ZERO local-model overhead, and ZERO UI tapping:
 *  - Native OS Services (`BatteryManager`, `ConnectivityManager`, `WifiManager`, `StatFs`, `ActivityManager`,
 *    `AudioManager`, `BluetoothManager`, `CameraManager`, `Settings.System`)
 *  - `Settings.System.canWrite` guarded writes (shell fallback when not granted)
 *  - Official `uid=2000` Shell system interfaces (`svc`, `cmd`, `settings`, `am`)
 *  - Direct Android Intent / Deep-Link / Alarm / Timer / Built-in Phone Assistant / App Launch & Force-Stop
 */
class SolSystemApiBridge(
    context: Context,
    private val shellRunner: ((String) -> Pair<Int, String>?) = { null },
    private val launchAppPreferringBg: ((String) -> String?)? = null,
    private val launchUriPreferringBg: ((String, String?) -> Boolean)? = null,
) {
    private val app = context.applicationContext
    val zeroGui = SolZeroGuiContentProvider(app, shellRunner = { cmd -> shellRunner(cmd) })

    suspend fun tryDirectResolve(userIntent: String): DirectSystemApiOutcome? = withContext(Dispatchers.IO) {
        val raw = userIntent.trim()
        if (raw.length !in 2..260 || !SolInstantIntentLauncher.permitsLocalExecution(raw)) return@withContext null
        val started = System.nanoTime()
        val domains = SolSystemReadIntent.parse(raw)
        if (domains != null) {
            val body = domains.joinToString("\n", transform = ::readDomain)
            val ms = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            return@withContext DirectSystemApiOutcome(
                title = domains.joinToString(" + ", transform = ::domainLabel),
                summary = "$body\n(Read on-device on Android · ${ms}ms)",
                domains = domains,
                elapsedMs = ms,
            )
        }
        // The general planner owns compound writes and mixed requests. Do not run an
        // early clause while the rest of the request is still unresolved.
        if (COMPOUND_SPLIT_REGEX.containsMatchIn(raw)) return@withContext null
        tryDirectSingle(raw)?.let { (title, summary, resolvedDomains) ->
            val ms = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            DirectSystemApiOutcome(title, "$summary(direct Android system low-level interface · ${ms}ms)", resolvedDomains, ms)
        }
    }

    private suspend fun tryDirectSingle(raw: String): Triple<String, String, List<String>>? {
        // -1A. Zero-UI Notification RemoteInput Instant Reply (15ms, 0 LLM, 0 screen open!)
        parseDirectNotificationReply(raw)?.let { (sender, msg) ->
            ai.sol.next.personal.SolNoticeListenerService.replyToNotification(app, sender, msg)?.let { out ->
                return Triple("Zero-UI notification reply → $sender", out, listOf("notification_reply"))
            }
        }

        // -1B. Zero-UI Direct OTP Verification Code Read (Notification + SMS ContentProvider, <10ms, offline!)
        if (OTP_DIRECT_QUERY_REGEX.containsMatchIn(raw)) {
            val otpOut = zeroGui.readOtpUnified()
            if (otpOut.startsWith("✓")) {
                return Triple("OTP direct read", otpOut, listOf("otp"))
            }
        }

        // -1C. Zero-GUI ContentProvider Direct Reads (Contacts / Calendar / SMS — 100% offline, 0 LLM, 0 UI!)
        parseDirectContactQuery(raw)?.let { nameQ ->
            val out = zeroGui.queryContacts(nameQ)
            if (out.startsWith("✓")) return Triple("Zero-UI contacts lookup", out, listOf("contacts"))
        }
        if (CALENDAR_DIRECT_QUERY_REGEX.containsMatchIn(raw)) {
            val days = if (raw.contains("本周") || raw.contains("一周") || raw.contains("这周")) 7 else 3
            val out = zeroGui.queryCalendarEvents(daysAhead = days)
            if (out.startsWith("✓") || out.contains("No calendar events")) {
                return Triple("Zero-UI calendar lookup", out, listOf("calendar"))
            }
        }
        if (SMS_DIRECT_QUERY_REGEX.containsMatchIn(raw)) {
            val out = zeroGui.readRecentSms()
            if (out.startsWith("✓")) return Triple("Zero-UI SMS read", out, listOf("sms"))
        }

        // 0. Direct OS switches, hardware controls, lock screen, timer, built-in assistant
        parseDirectSystemOperation(raw)?.let { (action, value, title) ->
            val res = control(action, value)
            if (!res.startsWith("Needs") && !res.startsWith("Unsupported") && !res.startsWith("Not found")) {
                return Triple(title, res, listOf("control"))
            }
        }

        // 1. Direct Alarm ("设个明天7点半的闹钟") — AlarmClock EXTRA_SKIP_UI=true
        parseDirectAlarmIntent(raw)?.let { (title, summary) ->
            return Triple(title, summary, listOf("alarm"))
        }

        // 2. Direct Deep-Link / Dial / Map / URL / App Search URI
        parseDirectDeepLinkIntent(raw)?.let { (title, summary) ->
            return Triple(title, summary, listOf("deeplink"))
        }

        // 3. Direct App Launch / Force-Stop / Settings Sub-Page
        parseDirectAppOrSettingsIntent(raw)?.let { (title, summary) ->
            return Triple(title, summary, listOf("app"))
        }

        parseDirectAudioControl(raw)?.let { (action, value, title) ->
            val res = control(action, value)
            if (!res.startsWith("System") && !res.startsWith("Unsupported")) return Triple(title, res, listOf("audio"))
        }
        return null
    }

    suspend fun query(domains: List<String>): String = withContext(Dispatchers.IO) {
        val clean = domains.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
        val resolved = if (clean.isEmpty() || "all" in clean) {
            listOf("battery", "network", "storage", "memory", "audio", "display", "bluetooth", "device", "admin")
        } else {
            clean.mapNotNull(::canonicalDomain).distinct().ifEmpty { listOf("battery", "network", "storage", "device") }
        }
        resolved.joinToString("\n", transform = ::readDomain)
    }

    suspend fun control(action: String, value: Int? = null): String = withContext(Dispatchers.IO) {
        val act = action.trim().lowercase(Locale.ROOT)
        when (act) {
            "wifi_on" -> runShellToggle("svc wifi enable", "Enabled Wi-Fi via the system low-level interface")
            "wifi_off" -> runShellToggle("svc wifi disable", "Disabled Wi-Fi via the system low-level interface")
            "bluetooth_on" -> runShellToggleWithFallback(
                primaryCmd = "cmd bluetooth_manager enable",
                fallbackCmd = "svc bluetooth enable",
                successMsg = "Enabled Bluetooth via the system low-level interface",
            )
            "bluetooth_off" -> runShellToggleWithFallback(
                primaryCmd = "cmd bluetooth_manager disable",
                fallbackCmd = "svc bluetooth disable",
                successMsg = "Disabled Bluetooth via the system low-level interface",
            )
            "data_on" -> runShellToggle("svc data enable", "Enabled mobile data via the system low-level interface")
            "data_off" -> runShellToggle("svc data disable", "Disabled mobile data via the system low-level interface")
            "airplane_on" -> runShellToggle("cmd connectivity airplane-mode enable", "Enabled airplane mode via the system low-level interface")
            "airplane_off" -> runShellToggle("cmd connectivity airplane-mode disable", "Disabled airplane mode via the system low-level interface")
            "dark_mode_on" -> runShellToggle("cmd uimode night yes", "Switched to dark mode via the system low-level interface")
            "dark_mode_off" -> runShellToggle("cmd uimode night no", "Switched to light mode via the system low-level interface")
            "dnd_on" -> runShellToggle("cmd notification set_dnd on", "Enabled Do Not Disturb via the system low-level interface")
            "dnd_off" -> runShellToggle("cmd notification set_dnd off", "Disabled Do Not Disturb via the system low-level interface")
            "power_saver_on" -> runShellToggle("settings put global low_power 1", "Enabled battery saver via the system low-level interface")
            "power_saver_off" -> runShellToggle("settings put global low_power 0", "Disabled battery saver via the system low-level interface")
            "auto_rotate_on" -> writeSystemSettingOrShell(Settings.System.ACCELEROMETER_ROTATION, 1, "settings put system accelerometer_rotation 1", "Enabled auto-rotate via the system low-level interface")
            "auto_rotate_off" -> writeSystemSettingOrShell(Settings.System.ACCELEROMETER_ROTATION, 0, "settings put system accelerometer_rotation 0", "Disabled auto-rotate via the system low-level interface")
            "auto_brightness_on" -> writeSystemSettingOrShell(Settings.System.SCREEN_BRIGHTNESS_MODE, 1, "settings put system screen_brightness_mode 1", "Enabled auto-brightness via the system low-level interface")
            "auto_brightness_off" -> writeSystemSettingOrShell(Settings.System.SCREEN_BRIGHTNESS_MODE, 0, "settings put system screen_brightness_mode 0", "Switched to manual brightness via the system low-level interface")
            "brightness_set" -> {
                val pct = (value ?: 60).coerceIn(1, 100)
                val rawVal = (pct * 255.0 / 100.0).roundToInt().coerceIn(1, 255)
                if (Settings.System.canWrite(app)) {
                    runCatching {
                        Settings.System.putInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                        Settings.System.putInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, rawVal)
                        "Set screen brightness to $pct% via the system Settings.System native interface"
                    }.getOrElse {
                        runShellToggle(
                            "settings put system screen_brightness_mode 0 && settings put system screen_brightness $rawVal",
                            "Set screen brightness to $pct% via the system low-level interface",
                        )
                    }
                } else {
                    runShellToggle(
                        "settings put system screen_brightness_mode 0 && settings put system screen_brightness $rawVal",
                        "Set screen brightness to $pct% via the system low-level interface",
                    )
                }
            }
            "brightness_up", "brightness_down" -> {
                val curRaw = runCatching {
                    Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                }.getOrDefault(128).coerceIn(1, 255)
                val curPct = (curRaw * 100.0 / 255.0).roundToInt().coerceIn(1, 100)
                val delta = if (act == "brightness_up") 20 else -20
                val nextPct = (curPct + delta).coerceIn(5, 100)
                control("brightness_set", nextPct)
            }
            "lock_screen" -> {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                        SolOsAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true ->
                        "Locked the screen immediately via the system Accessibility global lock interface"
                    else -> runShellToggle("input keyevent 26", "Locked the screen via the system low-level key interface")
                }
            }
            "torch_on", "flashlight_on" -> toggleTorch(true)
            "torch_off", "flashlight_off" -> toggleTorch(false)
            "assist", "system_assistant" -> launchBuiltInSystemAssistant()
            "quick_settings" -> {
                val ok = SolOsAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) == true
                if (ok) "Expanded the Quick Settings panel via the system Accessibility interface" else "Needs Accessibility service to expand the Quick Settings panel"
            }
            "notifications_shade" -> {
                val ok = SolOsAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) == true
                if (ok) "Expanded the notification shade via the system Accessibility interface" else "Needs Accessibility service to expand the notification shade"
            }
            "timer_seconds" -> setDirectClockTimer((value ?: 60).coerceIn(1, 86_400))
            "clipboard_read" -> readClipboard()
            else -> runCatching { controlAudio(act, value) }.getOrElse {
                if (it is SecurityException) "System refused to adjust volume/ringer mode (possibly in Do Not Disturb) — this feature is limited in the reduced-permission build"
                else "System volume control error: ${it.javaClass.simpleName}"
            }
        }
    }

    private fun writeSystemSettingOrShell(key: String, intVal: Int, shellCmd: String, successMsg: String): String {
        if (Settings.System.canWrite(app)) {
            val ok = runCatching { Settings.System.putInt(app.contentResolver, key, intVal) }.getOrDefault(false)
            if (ok) return successMsg
        }
        return runShellToggle(shellCmd, successMsg)
    }

    private fun runShellToggle(cmd: String, successMsg: String): String {
        val res = shellRunner(cmd) ?: return "Needs wireless debugging / the background assistant to run low-level system toggles ($cmd)"
        return if (res.first == 0) successMsg
        else "System low-level command exit code ${res.first}: ${res.second.take(120)}"
    }

    private fun runShellToggleWithFallback(primaryCmd: String, fallbackCmd: String, successMsg: String): String {
        val res = shellRunner(primaryCmd) ?: return "Needs wireless debugging / the background assistant to run low-level system toggles ($primaryCmd)"
        if (res.first == 0) return successMsg
        val fb = shellRunner(fallbackCmd)
        return if (fb != null && fb.first == 0) successMsg
        else "System low-level command exit code ${res.first}: ${res.second.take(120)}"
    }

    private fun controlAudio(act: String, value: Int?): String {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "System AudioManager unavailable"
        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return when (act) {
            "volume_up" -> {
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val step = ((value ?: 15).coerceIn(5, 50) * maxVol / 100.0).roundToInt().coerceAtLeast(1)
                val next = (cur + step).coerceAtMost(maxVol)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                "Raised media volume to ${(next * 100f / maxVol).roundToInt()}% ($next/$maxVol)"
            }
            "volume_down" -> {
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val step = ((value ?: 15).coerceIn(5, 50) * maxVol / 100.0).roundToInt().coerceAtLeast(1)
                val next = (cur - step).coerceAtLeast(0)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                "Lowered media volume to ${(next * 100f / maxVol).roundToInt()}% ($next/$maxVol)"
            }
            "volume_set" -> {
                val pct = (value ?: 50).coerceIn(0, 100)
                val next = (pct * maxVol / 100.0).roundToInt().coerceIn(0, maxVol)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                "Set media volume to ${pct}% ($next/$maxVol)"
            }
            "mute" -> {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                runCatching { am.ringerMode = AudioManager.RINGER_MODE_SILENT }
                "Muted and switched to silent mode"
            }
            "unmute", "ringer_normal" -> {
                runCatching { am.ringerMode = AudioManager.RINGER_MODE_NORMAL }
                val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (cur == 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.5f).roundToInt().coerceAtLeast(1), 0)
                "Restored ring mode (media volume ${(am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / maxVol).roundToInt()}%)"
            }
            "vibrate" -> {
                runCatching { am.ringerMode = AudioManager.RINGER_MODE_VIBRATE }
                "Switched to vibrate mode"
            }
            else -> "Unsupported system control command: $act"
        }
    }

    private fun parseDirectAlarmIntent(raw: String): Pair<String, String>? {
        val m = Regex("^(?:请|帮我)?(?:设|设置|定|调|建)一个?(?:明天|今天|早上|上午|下午|晚上)?\\s*(\\d{1,2})\\s*(?:[:：点时])\\s*(半|\\d{1,2})?分?(?:的)?闹钟[。！!]?$").find(raw)
            ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minToken = m.groupValues[2]
        val minute = when {
            minToken == "半" -> 30
            minToken.isBlank() -> 0
            else -> minToken.toIntOrNull() ?: return null
        }
        if ((raw.contains("下午") || raw.contains("晚上")) && hour in 1..11) hour += 12
        if (hour !in 0..23 || minute !in 0..59) return null
        val ok = runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!ok) return null
        val hhmm = String.format(Locale.US, "%02d:%02d", hour, minute)
        return "Set alarm $hhmm" to "Created a $hhmm alarm directly via the system AlarmClock interface (skipped extra screens)"
    }

    private fun parseDirectDeepLinkIntent(raw: String): Pair<String, String>? {
        val dialMatch = Regex("^(?:请|帮我)?(?:给|拨打|打电话给?)\\s*([+\\d][\\d\\s-]{2,16})(?:打电话)?[。！!]?$").find(raw)
        if (dialMatch != null) {
            val num = dialMatch.groupValues[1].filter { it.isDigit() || it == '+' }
            if (num.length >= 3) {
                val ok = runCatching {
                    app.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                }.getOrDefault(false)
                if (ok) return "Dial $num" to "Opened the dialer via the system ACTION_DIAL interface ($num)"
            }
        }
        val navMatch = Regex("^(?:请|帮我)?(?:导航到|地图搜索|高德地图搜|百度地图搜)(.{2,30}?)[。！!]?$").find(raw)
        if (navMatch != null) {
            val place = navMatch.groupValues[1].trim()
            val encoded = URLEncoder.encode(place, "UTF-8")
            val ok = runCatching {
                app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            if (ok) return "Map direct: $place" to "Jumped straight to the map location \"$place\" via the system geo Deep-Link interface"
        }
        val urlMatch = Regex("^(?:请|帮我)?(?:打开网址|访问网址|打开网页|访问)\\s*(https?://\\S+|[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(?:/\\S*)?)[。！!]?$", RegexOption.IGNORE_CASE).find(raw)
        if (urlMatch != null) {
            val rawUrl = urlMatch.groupValues[1].trim()
            val fullUrl = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) rawUrl else "https://$rawUrl"
            val ok = launchUriPreferringBg?.invoke(Intent.ACTION_VIEW, fullUrl) == true || runCatching {
                app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            if (ok) return "Open web page" to "Opened $fullUrl directly via the system ACTION_VIEW interface"
        }
        return null
    }

    private fun parseDirectAppOrSettingsIntent(raw: String): Pair<String, String>? {
        val stopMatch = Regex("^(?:请|帮我)?(?:强制关闭|强行停止|杀掉|结束|关闭)(.{1,16}?)(?:应用|app)?[。！!]?$", RegexOption.IGNORE_CASE).find(raw)
        if (stopMatch != null) {
            val target = stopMatch.groupValues[1].trim()
            if (target.lowercase(Locale.ROOT) !in SYSTEM_TOGGLE_WORDS) {
                val pkg = SolOsAccessibilityService.resolveInstalledPackage(app, target, allowPartial = false)
                if (pkg != null && pkg.first != app.packageName && SAFE_PACKAGE_NAME_REGEX.matches(pkg.first)) {
                    val res = shellRunner("am force-stop ${pkg.first}")
                    if (res != null && res.first == 0) {
                        return "Force-stop ${pkg.second}" to "Closed \"${pkg.second}\" via the system am force-stop interface (${pkg.first})"
                    }
                }
            }
        }

        val settingsMap = mapOf(
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?(?:wifi|wi-fi|wlan|网络)设置(?:页面?)?[。！!]?$", RegexOption.IGNORE_CASE) to (Settings.ACTION_WIFI_SETTINGS to "Wi-Fi settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?蓝牙设置(?:页面?)?[。！!]?$") to (Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?电池设置(?:页面?)?[。！!]?$") to (Intent.ACTION_POWER_USAGE_SUMMARY to "Battery settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?存储设置(?:页面?)?[。！!]?$") to (Settings.ACTION_INTERNAL_STORAGE_SETTINGS to "Storage settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?显示设置(?:页面?)?[。！!]?$") to (Settings.ACTION_DISPLAY_SETTINGS to "Display settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?声音设置(?:页面?)?[。！!]?$") to (Settings.ACTION_SOUND_SETTINGS to "Sound settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?(?:应用管理|应用列表|应用设置)(?:页面?)?[。！!]?$") to (Settings.ACTION_APPLICATION_SETTINGS to "App management"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?(?:通知设置|通知管理)(?:页面?)?[。！!]?$") to (Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS to "Notification settings"),
            Regex("^(?:请|帮我)?(?:打开|进入)(?:系统)?设置(?:首页|页面?)?[。！!]?$") to (Settings.ACTION_SETTINGS to "System settings"),
        )
        for ((rx, pair) in settingsMap) {
            if (rx.matches(raw)) {
                val (act, label) = pair
                val bgOk = launchUriPreferringBg?.invoke(act, null) == true
                if (bgOk) return "Open $label" to "Jumped straight to \"$label\" on the background virtual display via the system Intent interface"
                val ok = runCatching {
                    app.startActivity(Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                }.getOrDefault(false)
                if (ok) return "Open $label" to "Opened \"$label\" directly via the system Intent interface"
            }
        }

        val openMatch = Regex("^(?:请|帮我)?(?:打开|启动)(.{1,16}?)[。！!]?$").find(raw)
        if (openMatch != null) {
            val target = openMatch.groupValues[1].trim()
            if (target.isNotEmpty() && target.lowercase(Locale.ROOT) !in SYSTEM_TOGGLE_WORDS &&
                !target.contains("并") && !target.contains("然后") && !target.contains("查") && !target.contains("看")
            ) {
                val resolved = SolOsAccessibilityService.resolveInstalledPackage(app, target, allowPartial = false)
                if (resolved != null) {
                    val bgMsg = launchAppPreferringBg?.invoke(resolved.first)
                    if (!bgMsg.isNullOrBlank()) {
                        return "Launch ${resolved.second}" to bgMsg
                    }
                    val intent = app.packageManager.getLaunchIntentForPackage(resolved.first)
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        val ok = runCatching { app.startActivity(intent); true }.getOrDefault(false)
                        if (ok) return "Launch ${resolved.second}" to "Launched \"${resolved.second}\" directly via the system PackageManager interface (${resolved.first})"
                    }
                }
            }
        }
        return null
    }

    private fun toggleTorch(on: Boolean): String = runCatching {
        val cam = app.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return "Device does not support the CameraManager flashlight interface"
        val id = cam.cameraIdList.firstOrNull { cid ->
            cam.getCameraCharacteristics(cid).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "No flash hardware detected on this device"
        cam.setTorchMode(id, on)
        if (on) "Turned the flashlight on via the system CameraManager interface" else "Turned the flashlight off via the system CameraManager interface"
    }.getOrElse { "Flashlight control error: ${it.javaClass.simpleName}" }

    private fun launchBuiltInSystemAssistant(): String = runCatching {
        val actions = listOf(Intent.ACTION_VOICE_COMMAND, Intent.ACTION_ASSIST)
        for (act in actions) {
            val intent = Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = app.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (resolved != null && resolved.activityInfo?.packageName != app.packageName) {
                app.startActivity(intent)
                val label = runCatching { resolved.loadLabel(app.packageManager).toString() }.getOrDefault("Built-in system AI assistant")
                return "Jumped straight to \"$label\" ($act) via the phone system interface"
            }
        }
        "No built-in system voice assistant component detected"
    }.getOrElse { "Error calling the built-in system assistant: ${it.javaClass.simpleName}" }

    private fun setDirectClockTimer(seconds: Int): String = runCatching {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        app.startActivity(intent)
        val label = if (seconds >= 60 && seconds % 60 == 0) "${seconds / 60} min" else "${seconds} s"
        "Created a $label countdown directly via the phone system clock interface (skipped extra screens)"
    }.getOrElse { "Failed to call the system clock countdown interface: ${it.javaClass.simpleName}" }

    private fun readClipboard(): String = runCatching {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val txt = cm?.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()?.trim().orEmpty()
        if (txt.isBlank()) "System clipboard is empty or restricted by background privacy protection" else "Current clipboard content: ${txt.take(240)}"
    }.getOrElse { "Clipboard read error" }

    private fun parseDirectSystemOperation(raw: String): Triple<String, Int?, String>? {
        val brightMatch = Regex("^(?:请|帮我)?(?:把|将)?(?:屏幕)?亮度(?:调到|设为|设置为|调整到|调至)\\s*(\\d{1,3})%?[。！!]?$").find(raw)
        if (brightMatch != null) {
            val pct = brightMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 100) ?: return null
            return Triple("brightness_set", pct, "Brightness set to $pct%")
        }
        val minMatch = Regex("^(?:请|帮我)?(?:设|设置|定|开启|来)一个?\\s*(\\d{1,3})\\s*分钟(?:的)?(?:倒计时|计时器)[。！!]?$").find(raw)
        if (minMatch != null) {
            val mins = minMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 720) ?: return null
            return Triple("timer_seconds", mins * 60, "Native countdown ${mins} min")
        }
        val secMatch = Regex("^(?:请|帮我)?(?:设|设置|定|开启|来)一个?\\s*(\\d{1,4})\\s*秒(?:的)?(?:倒计时|计时器)[。！!]?$").find(raw)
        if (secMatch != null) {
            val secs = secMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 86_400) ?: return null
            return Triple("timer_seconds", secs, "Native countdown ${secs} s")
        }
        return when {
            Regex("^(?:请|帮我)?(?:打开|开启)(?:wifi|wi-fi|wlan|无线网络)[。！!]?$", RegexOption.IGNORE_CASE).matches(raw) -> Triple("wifi_on", null, "Turn on Wi-Fi")
            Regex("^(?:请|帮我)?(?:关闭|关掉)(?:wifi|wi-fi|wlan|无线网络)[。！!]?$", RegexOption.IGNORE_CASE).matches(raw) -> Triple("wifi_off", null, "Turn off Wi-Fi")
            Regex("^(?:请|帮我)?(?:打开|开启)蓝牙[。！!]?$").matches(raw) -> Triple("bluetooth_on", null, "Turn on Bluetooth")
            Regex("^(?:请|帮我)?(?:关闭|关掉)蓝牙[。！!]?$").matches(raw) -> Triple("bluetooth_off", null, "Turn off Bluetooth")
            Regex("^(?:请|帮我)?(?:打开|开启)(?:移动数据|流量|蜂窝网络)[。！!]?$").matches(raw) -> Triple("data_on", null, "Turn on mobile data")
            Regex("^(?:请|帮我)?(?:关闭|关掉)(?:移动数据|流量|蜂窝网络)[。！!]?$").matches(raw) -> Triple("data_off", null, "Turn off mobile data")
            Regex("^(?:请|帮我)?(?:打开|开启)飞行模式[。！!]?$").matches(raw) -> Triple("airplane_on", null, "Turn on airplane mode")
            Regex("^(?:请|帮我)?(?:关闭|关掉)飞行模式[。！!]?$").matches(raw) -> Triple("airplane_off", null, "Turn off airplane mode")
            Regex("^(?:请|帮我)?(?:打开|开启|切到|切换为?)(?:深色模式|暗黑模式|夜间模式)[。！!]?$").matches(raw) -> Triple("dark_mode_on", null, "Turn on dark mode")
            Regex("^(?:请|帮我)?(?:关闭|关掉)(?:深色模式|暗黑模式|夜间模式)[。！!]?$").matches(raw) -> Triple("dark_mode_off", null, "Switch to light mode")
            Regex("^(?:请|帮我)?(?:打开|开启|切到|切换为?)(?:浅色模式|日间模式|亮色模式)[。！!]?$").matches(raw) -> Triple("dark_mode_off", null, "Switch to light mode")
            Regex("^(?:请|帮我)?(?:打开|开启)免打扰(?:模式)?[。！!]?$").matches(raw) -> Triple("dnd_on", null, "Turn on Do Not Disturb")
            Regex("^(?:请|帮我)?(?:关闭|关掉)免打扰(?:模式)?[。！!]?$").matches(raw) -> Triple("dnd_off", null, "Turn off Do Not Disturb")
            Regex("^(?:请|帮我)?(?:打开|开启)省电模式[。！!]?$").matches(raw) -> Triple("power_saver_on", null, "Turn on battery saver")
            Regex("^(?:请|帮我)?(?:关闭|关掉)省电模式[。！!]?$").matches(raw) -> Triple("power_saver_off", null, "Turn off battery saver")
            Regex("^(?:请|帮我)?(?:打开|开启)自动旋转[。！!]?$").matches(raw) -> Triple("auto_rotate_on", null, "Turn on auto-rotate")
            Regex("^(?:请|帮我)?(?:关闭|关掉)自动旋转[。！!]?$").matches(raw) -> Triple("auto_rotate_off", null, "Turn off auto-rotate")
            Regex("^(?:请|帮我)?(?:把)?(?:屏幕)?亮度(?:调高|调亮|加大|升高)(?:一点)?[。！!]?$").matches(raw) -> Triple("brightness_up", null, "Raise brightness")
            Regex("^(?:请|帮我)?(?:把)?(?:屏幕)?亮度(?:调低|调暗|减小|降低)(?:一点)?[。！!]?$").matches(raw) -> Triple("brightness_down", null, "Lower brightness")
            Regex("^(?:请|帮我)?(?:把)?(?:屏幕)?亮度(?:调到最高|最亮|拉满)[。！!]?$").matches(raw) -> Triple("brightness_set", 100, "Brightness set to 100%")
            Regex("^(?:请|帮我)?(?:打开|开启)自动亮度[。！!]?$").matches(raw) -> Triple("auto_brightness_on", null, "Turn on auto-brightness")
            Regex("^(?:请|帮我)?(?:关闭|关掉)自动亮度[。！!]?$").matches(raw) -> Triple("auto_brightness_off", null, "Turn off auto-brightness")
            Regex("^(?:请|帮我)?(?:打开|开启)手电筒[。！!]?$").matches(raw) -> Triple("torch_on", null, "Turn on flashlight")
            Regex("^(?:请|帮我)?(?:关闭|关掉)手电筒[。！!]?$").matches(raw) -> Triple("torch_off", null, "Turn off flashlight")
            Regex("^(?:请|帮我)?(?:立即)?(?:锁屏|锁定屏幕)[。！!]?$").matches(raw) -> Triple("lock_screen", null, "Lock screen now")
            Regex("^(?:请|帮我)?(?:呼出|打开|调用|唤醒)(?:手机自带)?(?:系统助手|语音助手|小爱同学|小布助手|蓝心小V|YOYO|Bixby)[。！!]?$", RegexOption.IGNORE_CASE).matches(raw) ->
                Triple("assist", null, "Call the built-in phone assistant")
            Regex("^(?:请|帮我)?(?:展开|打开|下拉)(?:快捷设置|控制中心)[。！!]?$").matches(raw) ->
                Triple("quick_settings", null, "Expand Quick Settings")
            Regex("^(?:请|帮我)?(?:展开|打开|下拉)通知栏[。！!]?$").matches(raw) ->
                Triple("notifications_shade", null, "Expand notification shade")
            else -> null
        }
    }

    private fun readDomain(domain: String): String = when (domain) {
        "battery" -> readBattery()
        "network" -> readNetwork()
        "storage" -> readStorage()
        "memory" -> readMemory()
        "audio" -> readAudio()
        "display" -> readDisplay()
        "bluetooth" -> readBluetooth()
        "device" -> readDevice()
        "apps" -> readInstalledAppsSummary()
        "admin" -> readAdminCapabilities()
        "weekday" -> {
            val now = java.time.LocalDate.now()
            "- **Date**: $now, ${now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)}"
        }
        else -> "- $domain: unsupported"
    }

    private fun readAdminCapabilities(): String {
        val writeSettings = if (Settings.System.canWrite(app)) "Authorized ✓" else "Not authorized"
        val shellOk = if (shellRunner("id") != null) "uid=2000 low-level privilege online ✓" else "Not connected (enable wireless debugging to activate)"
        return "- **System privilege status**: modify system settings $writeSettings · system shell assistant $shellOk"
    }

    private fun readBattery(): String = runCatching {
        val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100f / scale).roundToInt()
        else bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 } ?: -1

        val statusCode = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val statusText = when {
            statusCode == BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            statusCode == BatteryManager.BATTERY_STATUS_FULL -> "Fully charged"
            statusCode == BatteryManager.BATTERY_STATUS_DISCHARGING -> "Not charging (on battery)"
            statusCode == BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            runCatching { bm?.isCharging == true }.getOrDefault(false) -> "Charging"
            else -> "Unknown"
        }
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val plugText = when {
            plugged and BatteryManager.BATTERY_PLUGGED_AC != 0 -> "AC power"
            plugged and BatteryManager.BATTERY_PLUGGED_USB != 0 -> "USB power"
            plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0 -> "Wireless charging"
            else -> ""
        }
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val tempPart = if (tempTenths > -500 && tempTenths < 1200) " · Temp ${String.format(Locale.US, "%.1f", tempTenths / 10.0)}°C" else ""
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val saveMode = if (pm?.isPowerSaveMode == true) " · Battery saver on" else ""
        val plugSuffix = if (plugText.isNotEmpty()) "（$plugText）" else ""
        val pctStr = if (pct >= 0) "$pct%" else "Unknown"
        "- **Battery**: $pctStr · $statusText$plugSuffix$tempPart$saveMode"
    }.getOrElse { "- **Battery**: read error (${it.javaClass.simpleName})" }

    private fun readNetwork(): String = runCatching {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val airplane = runCatching {
            Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        }.getOrDefault(false)
        val wifiEnabled = runCatching { wm?.isWifiEnabled == true }.getOrDefault(false)

        val active = cm?.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val transports = mutableListOf<String>()
        if (caps != null) {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports += "Wi-Fi"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports += "Cellular network"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports += "Ethernet"
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports += "VPN"
        }
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val downMbps = caps?.linkDownstreamBandwidthKbps?.takeIf { it > 0 }?.let { it / 1000 }

        @Suppress("DEPRECATION")
        val wifiInfo = runCatching { wm?.connectionInfo }.getOrNull()
        val rawSsid = wifiInfo?.ssid?.trim('"')?.takeIf {
            it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true)
        }
        val linkSpeed = wifiInfo?.linkSpeed?.takeIf { it > 0 }

        val parts = mutableListOf<String>()
        parts += if (transports.isNotEmpty()) "Connected: ${transports.joinToString("+")}" else "No active network connection"
        if (validated) parts += "Internet reachable" else if (hasInternet) parts += "Connected to a network"
        parts += if (wifiEnabled) "Wi-Fi on" else "Wi-Fi off"
        if (rawSsid != null) parts += "SSID：$rawSsid"
        if (linkSpeed != null) parts += "Link ${linkSpeed} Mbps"
        else if (downMbps != null) parts += "Downlink ~${downMbps} Mbps"
        if (airplane) parts += "Airplane mode on"
        "- **Network**: ${parts.joinToString(" · ")}"
    }.getOrElse { "- **Network**: read error (${it.javaClass.simpleName})" }

    private fun readStorage(): String = runCatching {
        val stat = StatFs(Environment.getDataDirectory().path)
        val totalBytes = stat.totalBytes.coerceAtLeast(1L)
        val freeBytes = stat.availableBytes.coerceAtLeast(0L)
        val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
        val gb = 1024.0 * 1024.0 * 1024.0
        val usedPct = (usedBytes * 100.0 / totalBytes).roundToInt()
        "- **Storage**: used ${String.format(Locale.US, "%.1f", usedBytes / gb)} GB / total ${String.format(Locale.US, "%.1f", totalBytes / gb)} GB (free ${String.format(Locale.US, "%.1f", freeBytes / gb)} GB · $usedPct% used)"
    }.getOrElse { "- **Storage**: read error" }

    private fun readMemory(): String = runCatching {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return "- **RAM**: unavailable"
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        if (info.totalMem <= 0L) return "- **RAM**: unknown"
        val gb = 1024.0 * 1024.0 * 1024.0
        val total = info.totalMem / gb
        val avail = info.availMem / gb
        val used = (info.totalMem - info.availMem).coerceAtLeast(0L) / gb
        val low = if (info.lowMemory) " · low memory" else " · plenty free"
        "- **RAM**: free ${String.format(Locale.US, "%.2f", avail)} GB / total ${String.format(Locale.US, "%.2f", total)} GB (used ${String.format(Locale.US, "%.2f", used)} GB$low)"
    }.getOrElse { "- **RAM**: read error" }

    private fun readAudio(): String = runCatching {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "- **Volume & sound**: unavailable"
        fun pct(stream: Int): Int {
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            return (am.getStreamVolume(stream) * 100f / max).roundToInt()
        }
        val ringer = when (am.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Ring"
        }
        "- **Sound & volume**: mode $ringer · media ${pct(AudioManager.STREAM_MUSIC)}% · ringtone ${pct(AudioManager.STREAM_RING)}% · alarm ${pct(AudioManager.STREAM_ALARM)}%"
    }.getOrElse { "- **Sound & volume**: read error" }

    private fun readDisplay(): String = runCatching {
        val raw = Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        val mode = Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        val pct = if (raw in 0..255) "${(raw * 100f / 255f).roundToInt()}%" else "Unknown"
        val autoText = if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) "Auto-brightness on" else "Manual brightness"
        "- **Display**: brightness $pct · $autoText"
    }.getOrElse { "- **Display**: read error" }

    private fun readBluetooth(): String {
        val adapterState = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled
            }.getOrNull()
        } else {
            null
        }
        val stateText = when (adapterState) {
            true -> "On"
            false -> "Off"
            null -> {
                val globalVal = runCatching {
                    Settings.Global.getInt(app.contentResolver, Settings.Global.BLUETOOTH_ON, -1)
                }.getOrDefault(-1)
                when {
                    globalVal > 0 -> "On"
                    globalVal == 0 -> "Off"
                    else -> "Device does not support Bluetooth or status unknown"
                }
            }
        }
        return "- **Bluetooth**: $stateText"
    }

    private fun readDevice(): String =
        "- **Device**: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · security patch ${Build.VERSION.SECURITY_PATCH}"

    private fun readInstalledAppsSummary(): String = runCatching {
        val pm = app.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val count = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL).size
        "- **Installed apps**: $count launchable apps detected"
    }.getOrElse { "- **Installed apps**: read error" }

    private fun parseDirectAudioControl(raw: String): Triple<String, Int?, String>? {
        val lower = raw.lowercase(Locale.ROOT)
        if ("闹钟" in lower || "定时" in lower || "提醒" in lower) return null
        val setMatch = Regex("^(?:请|帮我)?(?:把|将)?(?:媒体)?音量(?:调到|设为|设置为|调整到|调至)\\s*(\\d{1,3})%?[。！!]?$").matchEntire(raw)
        if (setMatch != null) {
            val pct = setMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
            return Triple("volume_set", pct, "Set volume $pct%")
        }
        return when {
            Regex("^(?:请|帮我)?(?:把手机|手机)?(?:开启|设为|切到|切换为?)?静音(?:模式)?[。！!]?$").matches(raw) ->
                Triple("mute", null, "Mute in one tap")
            Regex("^(?:请|帮我)?(?:取消静音|恢复响铃|打开声音|恢复声音)[。！!]?$").matches(raw) ->
                Triple("unmute", null, "Restore ring")
            Regex("^(?:请|帮我)?(?:切到|切换为?|开启)?振动(?:模式)?[。！!]?$").matches(raw) ->
                Triple("vibrate", null, "Switch to vibrate")
            Regex("^(?:请|帮我)?(?:把)?(?:媒体)?音量(?:调高|调大|加大|升高)(?:一点)?[。！!]?$").matches(raw) ->
                Triple("volume_up", 15, "Raise volume")
            Regex("^(?:请|帮我)?(?:把)?(?:媒体)?音量(?:调低|调小|减小|降低)(?:一点)?[。！!]?$").matches(raw) ->
                Triple("volume_down", 15, "Lower volume")
            Regex("^(?:请|帮我)?(?:把)?(?:媒体)?音量(?:调到最大|最大|拉满)[。！!]?$").matches(raw) ->
                Triple("volume_set", 100, "Volume set to 100%")
            Regex("^(?:请|帮我)?(?:把)?(?:媒体)?音量(?:调到最小|最小)[。！!]?$").matches(raw) ->
                Triple("volume_set", 0, "Volume set to 0%")
            else -> null
        }
    }

    private fun canonicalDomain(raw: String): String? = when (raw) {
        "battery", "电池", "电量" -> "battery"
        "network", "wifi", "wlan", "网络" -> "network"
        "storage", "存储" -> "storage"
        "memory", "ram", "内存" -> "memory"
        "audio", "sound", "volume", "音量", "声音" -> "audio"
        "display", "brightness", "亮度", "显示" -> "display"
        "bluetooth", "蓝牙" -> "bluetooth"
        "device", "about", "设备", "型号" -> "device"
        "apps", "应用" -> "apps"
        "admin", "管理员" -> "admin"
        else -> null
    }

    private fun domainLabel(domain: String): String = when (domain) {
        "battery" -> "Battery"
        "network" -> "Network"
        "storage" -> "Storage"
        "memory" -> "RAM"
        "audio" -> "Volume mode"
        "display" -> "Screen brightness"
        "bluetooth" -> "Bluetooth"
        "device" -> "Device info"
        "apps" -> "Installed apps"
        "admin" -> "System admin permission"
        "weekday" -> "Date"
        else -> domain
    }

    private fun parseDirectContactQuery(raw: String): String? {
        val m = CONTACT_DIRECT_QUERY_REGEX.matchEntire(raw.trim()) ?: return null
        return m.groupValues[1].trim().trim('"', '“', '”', '「', '」', '的', ' ')
    }

    private fun parseDirectNotificationReply(raw: String): Pair<String, String>? {
        val m = DIRECT_REPLY_REGEX.matchEntire(raw.trim()) ?: return null
        val sender = m.groupValues[1].trim().trim('"', '“', '”', '「', '」', ' ')
        val msg = m.groupValues[2].trim().trim('"', '“', '”', '「', '」')
        if (sender.length !in 1..20 || msg.isEmpty() || msg.length > 200) return null
        return sender to msg
    }

    companion object {
        private val CONTACT_DIRECT_QUERY_REGEX = Regex(
            """^(?:请|帮我)?(?:查一下|查询|查找|看看|告诉我)?([^\s电话号码联系]{1,12})?(?:的)?(?:手机号|电话号码|联系方式|通讯录电话)(?:是多少|是什么)?[？?]?$""",
        )
        private val CALENDAR_DIRECT_QUERY_REGEX = Regex(
            """^(?:请|帮我)?(?:查一下|查看|看看|告诉我)?(?:今天|今日|明天|近期|本周|这周|一周)?(?:有什么|的)?(?:日程|日历|会议安排|待办日程)[？?]?$""",
        )
        private val SMS_DIRECT_QUERY_REGEX = Regex(
            """^(?:请|帮我)?(?:读一下|读取|查看|看看)?(?:最新|最近|刚才)?(?:几条)?(?:短信|收件箱短信)[？?]?$""",
        )
        private val DIRECT_REPLY_REGEX = Regex(
            """^(?:请|帮我|麻烦)?(?:直接)?(?:回复|回一下|回个消息给|给)([^\s：:说回复]{1,18})(?:回复|回消息|说)?[：:\s]+(.+)$""",
        )
        private val OTP_DIRECT_QUERY_REGEX = Regex(
            """^(?:请|帮我)?(?:读取|查看|获取|告诉我|查一下)?(?:最新|刚才|刚刚)?(?:短信|通知)?(?:验证码|校验码|动态码|otp)(?:是多少|是什么)?[？?]?$""",
            RegexOption.IGNORE_CASE,
        )
        private val SAFE_PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_.]+$")
        private val COMPOUND_SPLIT_REGEX = Regex("\\s*(?:[，,;；、]|并且|然后|同时|顺便|以及|并按|并查|并在|并告诉|再(?:打开|查看|关闭)|\\band\\b)\\s*", RegexOption.IGNORE_CASE)
        private val SYSTEM_TOGGLE_WORDS = setOf(
            "wifi", "wi-fi", "wlan", "蓝牙", "手电筒", "飞行模式", "移动数据", "流量",
            "深色模式", "暗黑模式", "浅色模式", "免打扰", "省电模式", "自动旋转", "自动亮度",
            "无线网络", "蜂窝网络", "Silent", "Vibrate", "锁屏",
        )
    }
}
