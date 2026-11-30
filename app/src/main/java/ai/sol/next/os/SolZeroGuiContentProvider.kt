/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.os

import android.Manifest
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Zero-GUI Direct Android ContentProvider + App Shortcuts + MCP Web-API Bridge (`能调接口绝不碰界面`).
 *
 * Works 100% offline (< 15ms, 0 LLM tokens, 0 screen touches) for:
 *  - Contacts (`ContactsContract.CommonDataKinds.Phone`)
 *  - Calendar (`CalendarContract.Instances`)
 *  - SMS & OTP (`Telephony.Sms.Inbox` + `SolNoticeListenerService`)
 *  - App Shortcuts (`LauncherApps.getShortcuts` / `startShortcut` with `cmd shortcut` shell fallback)
 *  - Optional direct MCP Web-API JSON-RPC 2.0 invocation
 */
class SolZeroGuiContentProvider(
    private val context: Context,
    private val shellRunner: suspend (String) -> Pair<Int, String>? = { null },
) {
    private val app = context.applicationContext
    private val http by lazy {
        ai.sol.next.core.net.SolSharedHttp.newBuilder()
            .connectTimeout(2_500L, TimeUnit.MILLISECONDS)
            .readTimeout(6_000L, TimeUnit.MILLISECONDS)
            .build()
    }

    fun queryContacts(query: String, limit: Int = 8): String {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "Contacts read permission (READ_CONTACTS) is missing — please grant it to use zero-UI lookup"
        }
        val q = query.trim()
        val results = mutableListOf<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val selection = if (q.isNotEmpty()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        } else null
        val selectionArgs = if (q.isNotEmpty()) arrayOf("%$q%", "%$q%") else null

        runCatching {
            app.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            )?.use { c ->
                val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val seen = HashSet<String>()
                while (c.moveToNext() && results.size < limit.coerceIn(1, 20)) {
                    val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty().trim() else ""
                    val num = if (numIdx >= 0) c.getString(numIdx).orEmpty().trim() else ""
                    val key = "$name|$num"
                    if (num.isNotEmpty() && seen.add(key)) {
                        results += "• ${name.ifBlank { "Unnamed" }}：$num"
                    }
                }
            }
        }
        return if (results.isEmpty()) {
            if (q.isEmpty()) "No phone numbers in contacts" else "No contact matching \"$q\" found"
        } else {
            "✓ Zero-UI contacts lookup (${results.size} entries):\n${results.joinToString("\n")}"
        }
    }

    fun queryCalendarEvents(daysAhead: Int = 3, limit: Int = 10): String {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return "Calendar lookup is disabled in the slim-permissions build"
        }
        val now = System.currentTimeMillis()
        val end = now + daysAhead.coerceIn(1, 30) * 24L * 3_600_000L
        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        android.content.ContentUris.appendId(uriBuilder, now - 3_600_000L)
        android.content.ContentUris.appendId(uriBuilder, end)

        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val rows = mutableListOf<String>()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        runCatching {
            app.contentResolver.query(
                uriBuilder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { c ->
                val tIdx = c.getColumnIndex(CalendarContract.Instances.TITLE)
                val bIdx = c.getColumnIndex(CalendarContract.Instances.BEGIN)
                val lIdx = c.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                while (c.moveToNext() && rows.size < limit.coerceIn(1, 20)) {
                    val title = if (tIdx >= 0) c.getString(tIdx).orEmpty().trim() else ""
                    val begin = if (bIdx >= 0) c.getLong(bIdx) else 0L
                    val loc = if (lIdx >= 0) c.getString(lIdx).orEmpty().trim() else ""
                    if (title.isNotBlank()) {
                        val locTag = if (loc.isNotBlank()) " @ $loc" else ""
                        rows += "• ${fmt.format(Date(begin))} $title$locTag"
                    }
                }
            }
        }
        return if (rows.isEmpty()) {
            "No calendar events in the next ${daysAhead.coerceIn(1, 30)} days"
        } else {
            "✓ Zero-UI schedule lookup (next ${daysAhead.coerceIn(1, 30)} days · ${rows.size} entries):\n${rows.joinToString("\n")}"
        }
    }

    fun readRecentSms(query: String = "", limit: Int = 6): String {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            // Fall back cleanly to Notification Listener OTP if READ_SMS wasn't granted
            val otp = ai.sol.next.personal.SolNoticeListenerService.readLatestVerificationCode(app, query)
            return if (otp.startsWith("✓")) otp else "SMS reading is disabled in the slim-permissions build, and no new SMS has been captured from notifications yet"
        }
        val q = query.trim()
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val rows = mutableListOf<String>()
        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
        )
        runCatching {
            app.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC",
            )?.use { c ->
                val aIdx = c.getColumnIndex(Telephony.Sms.ADDRESS)
                val bIdx = c.getColumnIndex(Telephony.Sms.BODY)
                val dIdx = c.getColumnIndex(Telephony.Sms.DATE)
                while (c.moveToNext() && rows.size < limit.coerceIn(1, 12)) {
                    val addr = if (aIdx >= 0) c.getString(aIdx).orEmpty().trim() else ""
                    val body = if (bIdx >= 0) c.getString(bIdx).orEmpty().replace('\n', ' ').trim() else ""
                    val date = if (dIdx >= 0) c.getLong(dIdx) else 0L
                    if (q.isEmpty() || addr.contains(q, ignoreCase = true) || body.contains(q, ignoreCase = true)) {
                        rows += "• [${fmt.format(Date(date))}] $addr：${body.take(90)}"
                    }
                }
            }
        }
        return if (rows.isEmpty()) {
            if (q.isEmpty()) "Inbox has no SMS" else "No SMS containing \"$q\" found in the inbox"
        } else {
            "✓ Zero-UI SMS read (${rows.size} messages):\n${rows.joinToString("\n")}"
        }
    }

    /** Reads latest OTP across BOTH NotificationListener AND Telephony.Sms.Inbox (< 10ms, offline). */
    fun readOtpUnified(sourceHint: String = ""): String {
        val fromNotice = ai.sol.next.personal.SolNoticeListenerService.readLatestVerificationCode(app, sourceHint)
        if (fromNotice.startsWith("✓")) return fromNotice
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            return fromNotice
        }
        val cutoffMs = System.currentTimeMillis() - 10L * 60_000L
        val otpRegex = Regex("""(?<!\d)(\d{4,8})(?!\d)""")
        val kwRegex = Regex("""验证码|校验码|动态码|确认码|code|otp|verification""", RegexOption.IGNORE_CASE)
        runCatching {
            app.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(cutoffMs.toString()),
                "${Telephony.Sms.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val addr = c.getString(0).orEmpty()
                    val body = c.getString(1).orEmpty()
                    if (sourceHint.isNotBlank() && !addr.contains(sourceHint, ignoreCase = true) && !body.contains(sourceHint, ignoreCase = true)) {
                        continue
                    }
                    if (!kwRegex.containsMatchIn(body)) continue
                    val code = otpRegex.find(body)?.groupValues?.getOrNull(1)
                    if (!code.isNullOrBlank()) {
                        return "✓ Verification code read from SMS: $code (from=$addr · snippet=${body.replace('\n', ' ').take(48)})"
                    }
                }
            }
        }
        return fromNotice
    }

    /** Launches or lists App Shortcuts via `LauncherApps` (with `cmd shortcut` shell fallback). */
    suspend fun launchAppShortcut(appPackageOrName: String, shortcutQuery: String): String = withContext(Dispatchers.IO) {
        val targetPkg = resolvePackageName(appPackageOrName)
        if (targetPkg.isBlank()) {
            return@withContext "No installed app matching \"$appPackageOrName\" found"
        }
        val la = runCatching { app.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps }.getOrNull()
        if (la != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            val q = LauncherApps.ShortcutQuery().apply {
                setPackage(targetPkg)
                setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
                )
            }
            val shortcuts = runCatching { la.getShortcuts(q, Process.myUserHandle()).orEmpty() }.getOrDefault(emptyList())
            if (shortcuts.isNotEmpty()) {
                val cleanQ = shortcutQuery.trim()
                if (cleanQ.isEmpty() || cleanQ.equals("list", ignoreCase = true)) {
                    val lines = shortcuts.take(10).map { "• ${it.shortLabel ?: it.id} (id=${it.id})" }
                    return@withContext "✓ App Shortcuts available for $targetPkg:\n${lines.joinToString("\n")}"
                }
                val hit = shortcuts.firstOrNull {
                    it.shortLabel?.toString()?.contains(cleanQ, ignoreCase = true) == true ||
                        it.longLabel?.toString()?.contains(cleanQ, ignoreCase = true) == true ||
                        it.id.equals(cleanQ, ignoreCase = true)
                }
                if (hit != null) {
                    val launched = runCatching {
                        la.startShortcut(hit, null, null)
                        true
                    }.getOrDefault(false)
                    if (launched) {
                        return@withContext "✓ Reached \"${hit.shortLabel ?: hit.id}\" ($targetPkg) via App Shortcut with zero taps"
                    }
                }
            }
        }
        // Fallback: Shell `cmd shortcut` / Deep-Link catalog
        val dl = ai.sol.next.core.graph.SolDeepLinkCatalog.resolve(appPackageOrName, shortcutQuery)
        if (dl != null) {
            val safeUri = dl.uri.filterNot { it == '\'' || it == '\n' || it == '\r' || it == '\u0000' }
            val shellRes = shellRunner("am start -a android.intent.action.VIEW -d '$safeUri'")
            if (shellRes?.first == 0) {
                return@withContext "✓ Reached \"${dl.appLabel}\" (${dl.uri}) via deep link with zero UI"
            }
        }
        "No App Shortcut for $targetPkg matching \"$shortcutQuery\" found (tip: with a non-default launcher this needs shell permission, or use a deep link instead)"
    }

    /** Lightweight JSON-RPC 2.0 direct MCP / Web-API bridge (zero screen touch, SSRF-hardened). */
    suspend fun callMcpWebApi(endpointUrl: String, toolName: String, argumentsJson: String = "{}"): String =
        withContext(Dispatchers.IO) {
            val url = endpointUrl.trim()
            val parsedUri = runCatching { java.net.URI(url) }.getOrNull()
            val scheme = parsedUri?.scheme?.lowercase(Locale.ROOT).orEmpty()
            val host = parsedUri?.host?.lowercase(Locale.ROOT).orEmpty()
            if (host.isBlank() || (scheme != "https" && scheme != "http")) {
                return@withContext "MCP Web-API address invalid: $url"
            }
            val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "::1"
            // Block cleartext remote calls and private-network SSRF (RFC1918 / link-local / cloud metadata 169.254.x.x).
            if (scheme == "http" && !isLoopback) {
                return@withContext "Security policy blocked a non-HTTPS remote MCP request: $url"
            }
            if (!isLoopback && (ai.sol.next.core.net.SolMeshClient.isPrivateHost(host) || host.startsWith("169.254.") || host == "0.0.0.0")) {
                return@withContext "Security policy blocked an MCP request to an internal address: $host"
            }
            val parsedArgs = runCatching { Json.parseToJsonElement(argumentsJson.ifBlank { "{}" }) as? JsonObject }.getOrNull()
                ?: buildJsonObject {}
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", System.currentTimeMillis())
                put("method", "tools/call")
                put("params", buildJsonObject {
                    put("name", toolName.trim())
                    put("arguments", parsedArgs)
                })
            }.toString()
            val req = Request.Builder()
                .url(url)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "application/json")
                .build()
            runCatching {
                http.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty().take(1200)
                    if (resp.isSuccessful) "✓ MCP Web-API call succeeded ($toolName): $body"
                    else "MCP Web-API call failed, HTTP ${resp.code}: ${body.take(200)}"
                }
            }.getOrElse { "MCP Web-API error: ${it.message}" }
        }

    private fun resolvePackageName(appQuery: String): String {
        val clean = appQuery.trim()
        if (clean.contains('.') && !clean.contains(' ')) return clean
        SolOsAccessibilityService.resolveInstalledPackage(app, clean)?.let { return it.first }
        val known = mapOf(
            "微信" to "com.tencent.mm",
            "wechat" to "com.tencent.mm",
            "支付宝" to "com.eg.android.AlipayGphone",
            "alipay" to "com.eg.android.AlipayGphone",
            "钉钉" to "com.alibaba.android.rimet",
            "飞书" to "com.ss.android.lark",
            "淘宝" to "com.taobao.taobao",
            "高德" to "com.autonavi.minimap",
            "美团" to "com.sankuai.meituan",
            "抖音" to "com.ss.android.ugc.aweme",
            "小红书" to "com.xingin.xhs",
            "qq" to "com.tencent.mobileqq",
        )
        known[clean.lowercase()]?.let { return it }
        val pm = app.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val hit = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
            .firstOrNull { it.loadLabel(pm)?.toString()?.contains(clean, ignoreCase = true) == true }
        return hit?.activityInfo?.packageName.orEmpty()
    }
}
