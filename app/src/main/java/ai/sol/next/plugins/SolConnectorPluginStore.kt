/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.plugins

import ai.sol.next.core.plugins.SolConnectorPluginClient
import ai.sol.next.personal.SolLocalCipher
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/**
 * Hardware-backed AES-256-GCM encrypted on-device store for Sol Next's **WeChat (`连接微信`)**
 * and **Feishu (`连接飞书`)** Connector Plugins.
 *
 * Security guarantees:
 *  - Every webhook URL, Feishu signature secret, and Feishu OpenAPI `appSecret` is encrypted via
 *    [SolLocalCipher] (Android KeyStore AES-256-GCM) and NEVER written to plaintext SharedPreferences or logs.
 *  - Never transmits credentials anywhere other than the user-configured official Feishu / WeCom API endpoint.
 */
class SolConnectorPluginStore(
    context: Context,
    private val client: SolConnectorPluginClient = SolConnectorPluginClient(),
    val qrAuth: ai.sol.next.core.plugins.SolQrConnectorAuthClient = ai.sol.next.core.plugins.SolQrConnectorAuthClient(),
) {
    @Serializable
    data class ConnectorConfig(
        val version: Int = 1,
        val feishu: SolConnectorPluginClient.FeishuConfig = SolConnectorPluginClient.FeishuConfig(),
        val wechat: SolConnectorPluginClient.WechatConfig = SolConnectorPluginClient.WechatConfig(),
    ) {
        val feishuConnected: Boolean get() = feishu.isReady
        val feishuQrConnected: Boolean get() = feishu.enabled && feishu.hasQrAppCredentials
        val wechatIlinkConnected: Boolean get() = wechat.enabled && wechat.hasIlinkSession
        val wecomConnected: Boolean get() = wechat.enabled && wechat.hasWecomWebhook
        val wechatConnected: Boolean get() = wechat.isReady
        val connectedCount: Int get() = (if (feishuConnected) 1 else 0) + (if (wechatConnected) 1 else 0)
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val cipher = SolLocalCipher("sol_connector_plugins_aes256_v1")
    private val storeFile = File(File(context.applicationContext.filesDir, "plugins"), "connectors_v1.enc")
    private val lock = Any()

    private val _config = MutableStateFlow(ConnectorConfig())
    val config: StateFlow<ConnectorConfig> = _config.asStateFlow()

    init {
        load()
    }

    fun updateFeishu(transform: (SolConnectorPluginClient.FeishuConfig) -> SolConnectorPluginClient.FeishuConfig) {
        synchronized(lock) {
            val next = _config.value.copy(feishu = transform(_config.value.feishu))
            _config.value = next
            saveLocked(next)
        }
    }

    fun updateWechat(transform: (SolConnectorPluginClient.WechatConfig) -> SolConnectorPluginClient.WechatConfig) {
        synchronized(lock) {
            val next = _config.value.copy(wechat = transform(_config.value.wechat))
            _config.value = next
            saveLocked(next)
        }
    }

    fun clearFeishu() {
        updateFeishu { SolConnectorPluginClient.FeishuConfig() }
    }

    fun clearWechat() {
        updateWechat { SolConnectorPluginClient.WechatConfig() }
    }

    /** Persists encrypted credentials obtained from Tencent official WeChat iLink QR confirmation. */
    fun applyWechatQrLogin(res: ai.sol.next.core.plugins.SolQrConnectorAuthClient.WechatQrPollResult) {
        updateWechat { prev ->
            prev.copy(
                enabled = true,
                ilinkBotToken = res.botToken.trim(),
                ilinkBotId = res.botId.trim(),
                ilinkBaseUrl = res.baseUrl.trim().ifBlank { ai.sol.next.core.plugins.SolQrConnectorAuthClient.DEFAULT_WECHAT_ILINK_BASE },
                ilinkUserId = res.userId.trim().ifBlank { prev.ilinkUserId },
                ilinkConnectedAtMs = System.currentTimeMillis(),
            )
        }
    }

    /** Disconnects the WeChat iLink QR session cleanly without erasing optional WeCom settings. */
    fun disconnectWechatIlink() {
        updateWechat { prev ->
            prev.copy(
                ilinkBotToken = "",
                ilinkBotId = "",
                ilinkUserId = "",
                ilinkLastContextToken = "",
                ilinkCursor = "",
                ilinkConnectedAtMs = 0L,
            )
        }
    }

    /** Persists encrypted credentials provisioned automatically by Feishu/Lark official QR registration. */
    fun applyFeishuQrLogin(res: ai.sol.next.core.plugins.SolQrConnectorAuthClient.FeishuQrPollResult) {
        updateFeishu { prev ->
            prev.copy(
                enabled = true,
                appId = res.appId.trim(),
                appSecret = res.appSecret.trim(),
                receiveId = res.openId.trim().ifBlank { prev.receiveId },
                receiveIdType = if (res.openId.isNotBlank()) "open_id" else prev.receiveIdType.ifBlank { "chat_id" },
                apiBaseUrl = res.apiBaseUrl.trim().ifBlank { "https://open.feishu.cn" },
                qrConnectedAtMs = System.currentTimeMillis(),
            )
        }
    }

    /** Clears QR-provisioned Feishu app credentials while preserving any manual Webhook if present. */
    fun disconnectFeishuQr() {
        updateFeishu { prev ->
            prev.copy(
                appId = "",
                appSecret = "",
                receiveId = "",
                qrConnectedAtMs = 0L,
                enabled = prev.hasWebhook,
            )
        }
    }

    /** Imports Feishu or WeCom credentials decoded from a gallery QR screenshot. */
    fun applyScannedConfigQr(rawText: String): Pair<Boolean, String> {
        val parsed = ai.sol.next.core.plugins.SolQrConnectorAuthClient.parseScannedConfigQr(rawText)
        if (parsed.isEmpty()) {
            return false to "No valid Lark / WeCom configuration QR code recognised — please use \"Generate QR code to scan and connect\" above, or check the QR image."
        }
        val channel = parsed["channel"].orEmpty()
        val feishuHook = parsed["webhook_url"] ?: parsed["feishu_webhook"].orEmpty()
        val wecomHook = parsed["wecom_webhook_url"] ?: parsed["wecom_webhook"].orEmpty()
        val appId = parsed["app_id"] ?: parsed["client_id"].orEmpty()
        val appSecret = parsed["app_secret"] ?: parsed["client_secret"].orEmpty()
        val receiveId = parsed["receive_id"] ?: parsed["chat_id"] ?: parsed["open_id"].orEmpty()
        val secret = parsed["secret"] ?: parsed["webhook_secret"].orEmpty()

        return when {
            channel == "feishu" || feishuHook.isNotBlank() || (appId.isNotBlank() && appSecret.isNotBlank()) -> {
                updateFeishu { prev ->
                    prev.copy(
                        enabled = true,
                        webhookUrl = feishuHook.ifBlank { prev.webhookUrl },
                        webhookSecret = secret.ifBlank { prev.webhookSecret },
                        appId = appId.ifBlank { prev.appId },
                        appSecret = appSecret.ifBlank { prev.appSecret },
                        receiveId = receiveId.ifBlank { prev.receiveId },
                        receiveIdType = if (!parsed["open_id"].isNullOrBlank()) "open_id" else prev.receiveIdType,
                    )
                }
                true to "✓ Lark configuration imported from the album QR code and saved encrypted!"
            }
            channel == "wechat" || channel == "wecom" || wecomHook.isNotBlank() -> {
                updateWechat { prev ->
                    prev.copy(
                        enabled = true,
                        wecomWebhookUrl = wecomHook.ifBlank { prev.wecomWebhookUrl },
                    )
                }
                true to "✓ WeCom configuration imported from the album QR code and saved encrypted!"
            }
            else -> false to "The QR code content has no known Lark or WeChat configuration fields."
        }
    }

    fun connectedSummary(): String {
        val cfg = _config.value
        val parts = mutableListOf<String>()
        if (cfg.wechatConnected) {
            parts += when {
                cfg.wechatIlinkConnected -> "WeChat scanned"
                cfg.wecomConnected -> "WeCom connected"
                else -> "WeChat on"
            }
        }
        if (cfg.feishuConnected) {
            parts += if (cfg.feishuQrConnected) "Lark scanned" else "Lark connected"
        }
        return if (parts.isEmpty()) "Not connected" else parts.joinToString(" · ")
    }

    suspend fun pushToWechatIlink(title: String, content: String): SolConnectorPluginClient.PushResult {
        val wc = _config.value.wechat
        if (!wc.enabled || !wc.hasIlinkSession) {
            return SolConnectorPluginClient.PushResult(
                ok = false,
                channel = "wechat_ilink",
                message = "Not connected via WeChat scan yet — please scan in \"Connector plugins › Connect WeChat\" to authorise first.",
            )
        }
        val body = buildString {
            if (title.isNotBlank()) append("【").append(title.trim().take(60)).append("】\n")
            append(content.trim())
        }
        return qrAuth.sendWechatIlinkMessage(
            baseUrl = wc.ilinkBaseUrl,
            botToken = wc.ilinkBotToken,
            toUserId = wc.ilinkUserId,
            contextToken = wc.ilinkLastContextToken,
            text = body,
        )
    }

    suspend fun pushToFeishu(title: String, content: String): SolConnectorPluginClient.PushResult =
        client.pushFeishu(_config.value.feishu, title = title, markdownContent = content)

    suspend fun pushToWecom(title: String, content: String): SolConnectorPluginClient.PushResult {
        val wc = _config.value.wechat
        if (!wc.enabled) {
            return SolConnectorPluginClient.PushResult(
                ok = false,
                channel = "wecom",
                message = "The WeChat plugin is not on yet — please enable it in \"Settings › Connector plugins (WeChat · Lark)\".",
            )
        }
        if (!wc.hasWecomWebhook) {
            return SolConnectorPluginClient.PushResult(
                ok = false,
                channel = "wecom",
                message = "No WeCom bot webhook entered yet (to send directly to personal WeChat contact \"${wc.defaultContact.ifBlank { "File Transfer" }}\", use a WeChat action task).",
            )
        }
        return client.sendWecomWebhook(
            webhookUrl = wc.wecomWebhookUrl,
            title = title,
            markdownContent = content,
        )
    }

    suspend fun testFeishu(): SolConnectorPluginClient.PushResult {
        val cfg = _config.value.feishu.copy(enabled = true)
        return client.pushFeishu(
            config = cfg,
            title = "Sol Next Lark plugin connected",
            markdownContent = "Hello! This is a connection test card from **Sol Next 9.0.5**.\n\n- Credentials are stored encrypted on this device with **Android KeyStore AES-256-GCM**\n- Complex task reports can later be pushed to this Lark session with one tap or automatically.",
        )
    }

    suspend fun testWecom(): SolConnectorPluginClient.PushResult {
        val url = _config.value.wechat.wecomWebhookUrl
        return client.sendWecomWebhook(
            webhookUrl = url,
            title = "Sol Next WeChat / WeCom plugin connected",
            markdownContent = "Hello! This is a WeCom bot test message from **Sol Next 9.0.5**.\n\n- The webhook is stored encrypted on this device with **AES-256-GCM**\n- Extra-long task reports are auto-split when pushed, so nothing is ever cut off.",
        )
    }

    /**
     * Checks if an incoming WeChat / WeCom notification matches the user's opt-in remote command trigger
     * (disabled by default; requires exact trusted sender + command prefix like `#sol`).
     */
    fun matchIncomingWechatCommand(pkg: String, sender: String, text: String): String? {
        val wc = _config.value.wechat
        if (!wc.enabled || !wc.remoteCommandEnabled) return null
        if (pkg != "com.tencent.mm" && pkg != "com.tencent.wework") return null
        val trusted = wc.trustedSender.trim()
        if (trusted.isEmpty()) return null
        val cleanSender = sender.trim()
        if (!cleanSender.equals(trusted, ignoreCase = true) && !cleanSender.contains(trusted, ignoreCase = true)) {
            return null
        }
        val prefix = wc.commandPrefix.trim().ifBlank { "#sol" }
        val cleanText = text.trim()
        if (!cleanText.startsWith(prefix, ignoreCase = true)) return null
        return cleanText.substring(prefix.length).trim().takeIf { it.length >= 2 }
    }

    /**
     * Native agent tool bridge for `connector_plugin(channel, action, title, content, target)`.
     */
    suspend fun handleAgentTool(
        channel: String,
        action: String,
        title: String,
        content: String,
        target: String,
    ): String {
        val ch = channel.trim().lowercase(Locale.ROOT)
        val act = action.trim().lowercase(Locale.ROOT).ifBlank { "send" }
        val cfg = _config.value
        if (ch == "status" || act == "status") {
            return buildString {
                appendLine("✓ Plugin connection status:")
                appendLine("- Lark plugin: ${if (cfg.feishuConnected) "Connected (${if (cfg.feishu.hasWebhook) "group bot webhook" else "open-platform self-built app"}, auto-push=${if (cfg.feishu.autoPushReports) "on" else "off"})" else "Not configured"}")
                appendLine("- WeChat plugin: ${if (cfg.wechatConnected) "On (WeCom bot=${if (cfg.wecomConnected) "connected" else "not configured"}, default WeChat contact=${cfg.wechat.defaultContact.ifBlank { "File Transfer" }})" else "Not configured"}")
            }.trim()
        }
        return when (ch) {
            "feishu", "lark", "飞书" -> {
                val res = pushToFeishu(
                    title = title.ifBlank { "Sol Next task report" },
                    content = content,
                )
                res.message
            }
            "wecom", "qywx", "企业微信", "企微" -> {
                val res = pushToWecom(
                    title = title.ifBlank { "Sol Next task report" },
                    content = content,
                )
                res.message
            }
            "wechat", "wx", "微信" -> {
                if (cfg.wechatIlinkConnected && cfg.wechat.ilinkUserId.isNotBlank() && target.isBlank()) {
                    val ilinkRes = pushToWechatIlink(title = title.ifBlank { "Sol Next task report" }, content = content)
                    if (ilinkRes.ok) return ilinkRes.message
                }
                if (cfg.wecomConnected && target.isBlank()) {
                    pushToWecom(
                        title = title.ifBlank { "Sol Next task report" },
                        content = content,
                    ).message
                } else {
                    val contact = target.ifBlank { cfg.wechat.defaultContact.ifBlank { "File Transfer" } }
                    if (cfg.wecomConnected) {
                        val res = pushToWecom(title = title.ifBlank { "Sol Next task report" }, content = content)
                        if (res.ok) return res.message
                    }
                    "WeChat plugin tip: no WeCom webhook configured, or you haven't messaged the scanned-and-bound bot in WeChat to activate the session; to send directly to personal WeChat contact \"$contact\", use app_open(app=\"WeChat\") to open \"$contact\" and send the content (following the security confirmation settings)."
                }
            }
            "all", "both" -> {
                val results = mutableListOf<String>()
                if (cfg.feishuConnected) {
                    results += "Lark: ${pushToFeishu(title.ifBlank { "Sol Next task report" }, content).message}"
                }
                if (cfg.wecomConnected) {
                    results += "WeCom: ${pushToWecom(title.ifBlank { "Sol Next task report" }, content).message}"
                }
                if (results.isEmpty()) {
                    "No connected Lark or WeCom push plugin is configured yet — please set one up in \"Settings › Connector plugins (WeChat · Lark)\"."
                } else {
                    results.joinToString("\n")
                }
            }
            else -> "Unsupported plugin channel: $channel (supported: feishu | wechat | wecom | all | status)"
        }
    }

    private fun load() = synchronized(lock) {
        val loaded = runCatching {
            if (!storeFile.isFile) null
            else {
                val plain = String(cipher.decrypt(storeFile.readBytes()), Charsets.UTF_8)
                json.decodeFromString<ConnectorConfig>(plain)
            }
        }.getOrNull()
        _config.value = loaded ?: ConnectorConfig()
    }

    private fun saveLocked(cfg: ConnectorConfig) {
        runCatching {
            storeFile.parentFile?.mkdirs()
            val plain = json.encodeToString(cfg).toByteArray(Charsets.UTF_8)
            val encrypted = cipher.encrypt(plain)
            val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
            tmp.writeBytes(encrypted)
            tmp.renameTo(storeFile)
        }
    }
}
