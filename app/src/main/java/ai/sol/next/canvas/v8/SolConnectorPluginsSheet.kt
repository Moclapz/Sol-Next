/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.canvas.v8

import ai.sol.next.SolNextApp
import ai.sol.next.core.plugins.SolConnectorPluginClient
import ai.sol.next.core.plugins.SolQrConnectorAuthClient
import ai.sol.next.plugins.SolQrCodeUtil
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Scan-to-Connect Encrypted Plugin Manager (`微信扫码连接 · 飞书扫码连接`).
 *
 * Zero manual copy-paste required:
 *  - **微信扫码连接**: Official Tencent iLink QR login (`ilinkai.weixin.qq.com`) -> live QR code +
 *    real-time scan polling -> automatic AES-256 encrypted persistence + bidirectional personal WeChat bridge!
 *    Supports 1-phone flow (`保存二维码到相册并打开微信`) & 2-device direct scan.
 *  - **飞书扫码连接**: Official Feishu/Lark Device-Registration QR flow (`accounts.feishu.cn`) ->
 *    live QR code + `user_code` + automatic `App ID` / `App Secret` / `open_id` provisioning!
 *    Supports 1-phone direct launch (`本机一键打开飞书授权`) & 2-device direct scan.
 *  - Also preserves full manual Webhook / OpenAPI / Gallery QR Import options inside collapsible drawers.
 */
@Composable
fun SolConnectorPluginsSheet(
    visible: Boolean,
    app: SolNextApp,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by app.connectorPlugins.config.collectAsState()
    val bridgeState by app.wechatBridge.state.collectAsState()

    var activeTab by remember { mutableIntStateOf(0) } // 0 = 微信扫码连接, 1 = 飞书扫码连接
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }

    // --- Live WeChat iLink QR Login State ---
    var wechatQrSession by remember { mutableStateOf<SolQrConnectorAuthClient.WechatQrSession?>(null) }
    var wechatQrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var wechatQrLoading by remember { mutableStateOf(false) }
    var wechatQrStatusText by remember { mutableStateOf("") }
    var wechatQrScanned by remember { mutableStateOf(false) }
    var wechatShowAdvanced by remember { mutableStateOf(false) }

    // --- Live Feishu / Lark QR Registration State ---
    var feishuDomain by remember { mutableStateOf(SolQrConnectorAuthClient.DOMAIN_FEISHU) }
    var feishuQrSession by remember { mutableStateOf<SolQrConnectorAuthClient.FeishuQrSession?>(null) }
    var feishuQrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var feishuQrLoading by remember { mutableStateOf(false) }
    var feishuQrStatusText by remember { mutableStateOf("") }
    var feishuShowAdvanced by remember { mutableStateOf(false) }

    // --- Advanced Manual Form States ---
    var wecomWebhook by remember { mutableStateOf(cfg.wechat.wecomWebhookUrl) }
    var wechatDefaultContact by remember { mutableStateOf(cfg.wechat.defaultContact.ifBlank { "文件传输助手" }) }
    var wechatAutoPush by remember { mutableStateOf(cfg.wechat.autoPushViaWecom) }
    var wechatAutoExec by remember { mutableStateOf(cfg.wechat.ilinkAutoExecuteMessages) }
    var wechatRemoteCmd by remember { mutableStateOf(cfg.wechat.remoteCommandEnabled) }
    var wechatTrustedSender by remember { mutableStateOf(cfg.wechat.trustedSender) }
    var wechatCmdPrefix by remember { mutableStateOf(cfg.wechat.commandPrefix.ifBlank { "#sol" }) }

    var feishuModeOpenApi by remember { mutableStateOf(!cfg.feishu.hasWebhook && cfg.feishu.hasOpenApi) }
    var feishuWebhook by remember { mutableStateOf(cfg.feishu.webhookUrl) }
    var feishuSecret by remember { mutableStateOf(cfg.feishu.webhookSecret) }
    var feishuAppId by remember { mutableStateOf(cfg.feishu.appId) }
    var feishuAppSecret by remember { mutableStateOf(cfg.feishu.appSecret) }
    var feishuReceiveId by remember { mutableStateOf(cfg.feishu.receiveId) }
    var feishuIdType by remember { mutableStateOf(cfg.feishu.receiveIdType.ifBlank { "open_id" }) }
    var feishuAutoPush by remember { mutableStateOf(cfg.feishu.autoPushReports) }

    // Gallery QR photo importer (decodes Feishu / WeCom Webhook QR screenshots offline!)
    val pickQrImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) { SolQrCodeUtil.decodeQrFromUri(context, uri) }
            if (decoded.isNullOrBlank()) {
                statusBanner = false to "No QR code found in the selected image — try a clearer screenshot."
            } else {
                val (ok, msg) = app.connectorPlugins.applyScannedConfigQr(decoded)
                statusBanner = ok to msg
                if (ok) {
                    val c = app.connectorPlugins.config.value
                    feishuWebhook = c.feishu.webhookUrl
                    feishuSecret = c.feishu.webhookSecret
                    feishuAppId = c.feishu.appId
                    feishuAppSecret = c.feishu.appSecret
                    feishuReceiveId = c.feishu.receiveId
                    wecomWebhook = c.wechat.wecomWebhookUrl
                }
            }
        }
    }

    fun startWechatQr() {
        wechatQrLoading = true
        wechatQrScanned = false
        wechatQrStatusText = "Requesting a connection QR code from WeChat…"
        statusBanner = null
        scope.launch {
            val session = app.connectorPlugins.qrAuth.startWechatQrLogin()
            wechatQrLoading = false
            if (!session.ok) {
                wechatQrSession = null
                wechatQrBitmap = null
                wechatQrStatusText = ""
                statusBanner = false to session.message
            } else {
                val bmp = withContext(Dispatchers.Default) {
                    SolQrCodeUtil.generateQrBitmap(session.qrContentUrl, sizePx = 640)
                }
                wechatQrSession = session
                wechatQrBitmap = bmp
                wechatQrStatusText = "⏳ Waiting for a WeChat scan…"
            }
        }
    }

    fun startFeishuQr() {
        feishuQrLoading = true
        feishuQrStatusText = "Requesting a scan authorization code from Feishu…"
        statusBanner = null
        scope.launch {
            val session = app.connectorPlugins.qrAuth.beginFeishuQrRegistration(domain = feishuDomain)
            feishuQrLoading = false
            if (!session.ok) {
                feishuQrSession = null
                feishuQrBitmap = null
                feishuQrStatusText = ""
                statusBanner = false to session.message
            } else {
                val bmp = withContext(Dispatchers.Default) {
                    SolQrCodeUtil.generateQrBitmap(session.verificationUrl, sizePx = 640)
                }
                feishuQrSession = session
                feishuQrBitmap = bmp
                feishuQrStatusText = "⏳ Waiting for a Feishu scan or on-device authorization tap…"
            }
        }
    }

    // Sync state when sheet opens / clears active QR sessions when sheet closes
    LaunchedEffect(visible) {
        if (visible) {
            val c = app.connectorPlugins.config.value
            wecomWebhook = c.wechat.wecomWebhookUrl
            wechatDefaultContact = c.wechat.defaultContact.ifBlank { "文件传输助手" }
            wechatAutoPush = c.wechat.autoPushViaWecom
            wechatAutoExec = c.wechat.ilinkAutoExecuteMessages
            wechatRemoteCmd = c.wechat.remoteCommandEnabled
            wechatTrustedSender = c.wechat.trustedSender
            wechatCmdPrefix = c.wechat.commandPrefix.ifBlank { "#sol" }

            feishuModeOpenApi = !c.feishu.hasWebhook && c.feishu.hasOpenApi
            feishuWebhook = c.feishu.webhookUrl
            feishuSecret = c.feishu.webhookSecret
            feishuAppId = c.feishu.appId
            feishuAppSecret = c.feishu.appSecret
            feishuReceiveId = c.feishu.receiveId
            feishuIdType = c.feishu.receiveIdType.ifBlank { "open_id" }
            feishuAutoPush = c.feishu.autoPushReports
            feishuDomain = if (c.feishu.apiBaseUrl.contains("larksuite", ignoreCase = true)) {
                SolQrConnectorAuthClient.DOMAIN_LARK
            } else {
                SolQrConnectorAuthClient.DOMAIN_FEISHU
            }
            statusBanner = null
        } else {
            wechatQrSession = null
            feishuQrSession = null
        }
    }

    // Active background poller for WeChat QR login!
    LaunchedEffect(visible, activeTab, wechatQrSession?.qrcode) {
        val sess = wechatQrSession ?: return@LaunchedEffect
        if (!visible || activeTab != 0 || !sess.ok) return@LaunchedEffect
        while (isActive) {
            val poll = app.connectorPlugins.qrAuth.pollWechatQrStatus(sess.qrcode, sess.baseUrl)
            when (poll.state) {
                SolQrConnectorAuthClient.WechatQrState.WAIT -> {
                    wechatQrStatusText = "⏳ Waiting for a WeChat scan…"
                    delay(800L)
                }
                SolQrConnectorAuthClient.WechatQrState.SCANNED -> {
                    wechatQrScanned = true
                    wechatQrStatusText = "📱 Scanned! Tap “Confirm login” in WeChat…"
                    delay(800L)
                }
                SolQrConnectorAuthClient.WechatQrState.CONFIRMED -> {
                    app.connectorPlugins.applyWechatQrLogin(poll)
                    app.wechatBridge.syncLifecycle()
                    wechatQrSession = null
                    wechatQrBitmap = null
                    wechatQrScanned = false
                    wechatQrStatusText = ""
                    statusBanner = true to "✓ WeChat scan connected! Credentials saved on-device with AES-256 encryption, live send/receive channel open."
                    break
                }
                SolQrConnectorAuthClient.WechatQrState.EXPIRED -> {
                    wechatQrStatusText = "⚠️ QR code expired — tap “Refresh QR code”"
                    break
                }
                SolQrConnectorAuthClient.WechatQrState.ERROR -> {
                    wechatQrStatusText = poll.message
                    delay(2_500L)
                }
            }
        }
    }

    // Active background poller for Feishu / Lark QR registration!
    LaunchedEffect(visible, activeTab, feishuQrSession?.deviceCode) {
        val sess = feishuQrSession ?: return@LaunchedEffect
        if (!visible || activeTab != 1 || !sess.ok) return@LaunchedEffect
        var intervalMs = (sess.intervalSec.coerceIn(3, 15)) * 1_000L
        while (isActive) {
            delay(intervalMs)
            val poll = app.connectorPlugins.qrAuth.pollFeishuQrRegistration(
                deviceCode = sess.deviceCode,
                domain = sess.domain,
            )
            when (poll.state) {
                SolQrConnectorAuthClient.FeishuQrState.PENDING -> {
                    feishuQrStatusText = "⏳ Waiting for Feishu to confirm authorization (pairing code ${sess.userCode})…"
                }
                SolQrConnectorAuthClient.FeishuQrState.SLOW_DOWN -> {
                    intervalMs = (intervalMs + 3_000L).coerceAtMost(20_000L)
                    feishuQrStatusText = "⏳ Waiting for Feishu authorization…"
                }
                SolQrConnectorAuthClient.FeishuQrState.AUTHORIZED -> {
                    app.connectorPlugins.applyFeishuQrLogin(poll)
                    feishuAppId = poll.appId
                    feishuAppSecret = poll.appSecret
                    feishuReceiveId = poll.openId
                    feishuIdType = "open_id"
                    feishuQrSession = null
                    feishuQrBitmap = null
                    feishuQrStatusText = ""
                    statusBanner = true to "✓ Feishu scan connected! Your dedicated app credentials were issued and saved encrypted — sending a welcome card…"
                    if (poll.openId.isNotBlank()) {
                        val testRes = app.connectorPlugins.testFeishu()
                        statusBanner = testRes.ok to if (testRes.ok) {
                            "✓ Feishu scan connected — the welcome test card is in your Feishu!"
                        } else {
                            "✓ Feishu scan authorized (${testRes.message})"
                        }
                    }
                    break
                }
                SolQrConnectorAuthClient.FeishuQrState.DENIED -> {
                    feishuQrStatusText = "Feishu authorization cancelled — start again any time"
                    statusBanner = false to poll.message
                    break
                }
                SolQrConnectorAuthClient.FeishuQrState.EXPIRED -> {
                    feishuQrStatusText = "⚠️ Feishu QR code expired — tap “Refresh QR code”"
                    break
                }
                SolQrConnectorAuthClient.FeishuQrState.ERROR -> {
                    feishuQrStatusText = poll.message
                    delay(3_000L)
                }
            }
        }
    }

    DawnBottomSheet(visible = visible, onDismiss = onDismiss) {
        Row(
            Modifier
                .fillMaxWidth()
                .testTag("sol-connector-plugins-sheet"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DawnTokens.BlueSoft),
                contentAlignment = Alignment.Center,
            ) {
                DawnGlyph(DawnGlyphKind.SPARK, DawnTokens.Blue, 18.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Scan to connect · WeChat & Feishu",
                    style = SolType.Title.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                    color = DawnTokens.Ink,
                )
                Text(
                    text = "Official scan-to-connect · on-device hardware AES-256 storage",
                    style = SolType.Micro.copy(fontSize = 11.5.sp),
                    color = DawnTokens.Ink3,
                )
            }
            Box(
                Modifier
                    .heightIn(min = 42.dp)
                    .clip(SolShapes.Pill)
                    .background(Color(0xFFEFF2F7))
                    .dawnPressable(onClick = onDismiss, label = "Collapse", pressedScale = 0.92f)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Collapse", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = DawnTokens.Ink2)
            }
        }

        // 2-Tab Segmented Switcher: 微信扫码连接 | 飞书扫码连接
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFFEEF2F8))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PluginTabChip(
                label = if (cfg.wechatIlinkConnected) "WeChat · scanned" else if (cfg.wecomConnected) "WeChat · WeCom connected" else "WeChat scan connect",
                dotColor = if (cfg.wechatIlinkConnected || cfg.wecomConnected) DawnTokens.Green else Color(0xFF07C160),
                selected = activeTab == 0,
                modifier = Modifier.weight(1f),
                onClick = {
                    activeTab = 0
                    statusBanner = null
                },
            )
            PluginTabChip(
                label = if (cfg.feishuQrConnected) "Feishu · scanned" else if (cfg.feishuConnected) "Feishu · connected" else "Feishu scan connect",
                dotColor = if (cfg.feishuConnected) DawnTokens.Green else Color(0xFF3370FF),
                selected = activeTab == 1,
                modifier = Modifier.weight(1f),
                onClick = {
                    activeTab = 1
                    statusBanner = null
                },
            )
        }

        statusBanner?.let { (ok, msg) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (ok) DawnTokens.GreenSoft else DawnTokens.RedSoft)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = msg,
                    style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
                    color = if (ok) DawnTokens.Green else DawnTokens.Red,
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (activeTab == 0) {
                // =========================================================================
                // TAB 0: 微信扫码连接 (Tencent Official iLink QR Protocol)
                // =========================================================================
                if (cfg.wechatIlinkConnected && wechatQrSession == null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFFEEF9F2))
                            .border(1.dp, Color(0xFF9ADBB3), RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF07C160)))
                            Text(
                                "WeChat scan connected (official iLink channel)",
                                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                color = DawnTokens.Green,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = buildString {
                                append("Binding ID: ").append(cfg.wechat.ilinkBotId.ifBlank { "Authorized session" })
                                append(" · Live listening: ").append(if (bridgeState.listening) "Online" else "Standby")
                                if (bridgeState.receivedCount > 0) append("(${bridgeState.receivedCount} received)")
                            },
                            style = SolType.Micro.copy(fontSize = 12.sp),
                            color = DawnTokens.Ink2,
                        )
                        if (cfg.wechat.ilinkUserId.isBlank()) {
                            Text(
                                "💡 Tip: after connecting, send the bot a “Hello” in WeChat to activate proactive report push.",
                                style = SolType.Micro.copy(fontSize = 11.5.sp, lineHeight = 17.sp),
                                color = DawnTokens.Amber,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .clip(SolShapes.Pill)
                                    .background(Color(0xFF07C160))
                                    .dawnPressable(
                                        enabled = !testing,
                                        onClick = {
                                            testing = true
                                            scope.launch {
                                                val res = app.connectorPlugins.pushToWechatIlink(
                                                    title = "Sol Next WeChat scan-connection test",
                                                    content = "Hello! This is a test message from Sol Next 9.0.6's WeChat direct link — you can message here to control the phone or receive task reports any time.",
                                                )
                                                testing = false
                                                statusBanner = res.ok to res.message
                                            }
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(if (testing) "Sending…" else "Send test message", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                            }
                            Box(
                                Modifier
                                    .heightIn(min = 42.dp)
                                    .clip(SolShapes.Pill)
                                    .background(Color.White)
                                    .border(0.85.dp, DawnTokens.Silver, SolShapes.Pill)
                                    .dawnPressable(onClick = { startWechatQr() }, pressedScale = 0.94f)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Re-scan", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = DawnTokens.Ink)
                            }
                            Box(
                                Modifier
                                    .heightIn(min = 42.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.RedSoft)
                                    .dawnPressable(
                                        onClick = {
                                            app.connectorPlugins.disconnectWechatIlink()
                                            app.wechatBridge.syncLifecycle()
                                            statusBanner = true to "WeChat scan connection disconnected"
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Disconnect", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Red)
                            }
                        }
                    }

                    PluginSwitchRow(
                        title = "Message on WeChat to run tasks & get replies",
                        subtitle = "Send commands to the linked bot on WeChat — Sol Next on your phone runs them and sends the full report back",
                        checked = wechatAutoExec,
                        onCheckedChange = { next ->
                            wechatAutoExec = next
                            app.connectorPlugins.updateWechat { it.copy(ilinkAutoExecuteMessages = next) }
                        },
                    )
                    PluginSwitchRow(
                        title = "Finished phone tasks push reports to WeChat automatically",
                        subtitle = "Complex tasks send their reports back to your personal WeChat (or WeCom) automatically",
                        checked = wechatAutoPush,
                        onCheckedChange = { next ->
                            wechatAutoPush = next
                            app.connectorPlugins.updateWechat { it.copy(autoPushViaWecom = next) }
                        },
                    )
                } else {
                    // Live WeChat QR Scan Card
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White)
                            .border(0.9.dp, Color(0xFFC2E7D0), RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "WeChat scan · one-tap link to Sol Next",
                            style = SolType.BodyStrong.copy(fontSize = 15.sp),
                            color = DawnTokens.Ink,
                        )
                        Text(
                            "Built on WeChat's official iLink scan-login protocol — no manual token entry. Once linked, complex task reports push back to WeChat instantly, and you can command the phone by messaging on WeChat.",
                            style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.5.sp),
                            color = DawnTokens.Ink2,
                            textAlign = TextAlign.Center,
                        )

                        val bmp = wechatQrBitmap
                        if (bmp != null && wechatQrSession != null) {
                            Box(
                                Modifier
                                    .size(216.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.White)
                                    .border(1.2.dp, if (wechatQrScanned) Color(0xFF07C160) else DawnTokens.Silver, RoundedCornerShape(16.dp))
                                    .padding(10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "WeChat scan-connection QR code",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(196.dp),
                                )
                            }
                            if (wechatQrStatusText.isNotBlank()) {
                                Text(
                                    text = wechatQrStatusText,
                                    style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (wechatQrScanned) DawnTokens.Green else DawnTokens.Blue,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            // 1-Phone Killer Button: Save QR to Gallery + Open WeChat!
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp)
                                        .clip(SolShapes.Pill)
                                        .background(Color(0xFF07C160))
                                        .dawnPressable(
                                            onClick = {
                                                val saved = SolQrCodeUtil.saveQrBitmapToGallery(
                                                    context,
                                                    bmp,
                                                    "SolNext_WeChat_Connect_QR.png",
                                                )
                                                val opened = SolQrCodeUtil.launchWechatApp(context)
                                                val hint = when {
                                                    saved && opened -> "QR code saved to Gallery and WeChat opened: tap “+ → Scan → Album” at the top right and pick the image!"
                                                    saved -> "QR code saved to Gallery — open WeChat “Scan → Album” to recognize it"
                                                    else -> "Screenshot this QR code and scan it with WeChat"
                                                }
                                                runCatching { Toast.makeText(context, hint, Toast.LENGTH_LONG).show() }
                                                statusBanner = true to hint
                                            },
                                            pressedScale = 0.94f,
                                            strongHaptic = true,
                                        )
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "Save to Gallery & open WeChat scan",
                                        style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                    )
                                }
                                Box(
                                    Modifier
                                        .heightIn(min = 44.dp)
                                        .clip(SolShapes.Pill)
                                        .background(Color(0xFFEFF2F7))
                                        .dawnPressable(onClick = { startWechatQr() }, pressedScale = 0.94f)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Refresh", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = DawnTokens.Ink2)
                                }
                            }
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(SolShapes.Pill)
                                    .background(Color(0xFF07C160))
                                    .dawnPressable(
                                        enabled = !wechatQrLoading,
                                        onClick = { startWechatQr() },
                                        pressedScale = 0.95f,
                                        strongHaptic = true,
                                    )
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (wechatQrLoading) "Generating the official WeChat QR code…" else "Generate a WeChat connection QR code now",
                                    style = SolType.BodyStrong.copy(fontSize = 14.sp),
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }

                // Collapsible Advanced WeCom Webhook & Personal WeChat Local Bridge
                AdvancedToggleRow(
                    title = "Advanced: WeCom Webhook / personal WeChat contact / Gallery QR import",
                    expanded = wechatShowAdvanced,
                    onToggle = { wechatShowAdvanced = !wechatShowAdvanced },
                )
                AnimatedVisibility(
                    visible = wechatShowAdvanced,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp)
                                .clip(SolShapes.Pill)
                                .background(DawnTokens.GreenSoft)
                                .dawnPressable(onClick = { pickQrImageLauncher.launch("image/*") }, pressedScale = 0.95f)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("📷 Recognize a WeCom Webhook QR code from Gallery", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Green)
                        }
                        DawnTextField(
                            value = wecomWebhook,
                            onValueChange = { wecomWebhook = it },
                            label = "WeCom bot Webhook (optional, instant push with zero UI)",
                            singleLine = true,
                            password = true,
                        )
                        DawnTextField(
                            value = wechatDefaultContact,
                            onValueChange = { wechatDefaultContact = it },
                            label = "Default personal WeChat recipient (e.g. File Transfer Assistant)",
                            singleLine = true,
                        )
                        PluginSwitchRow(
                            title = "WeChat notification remote commands (experimental)",
                            subtitle = "Off by default; only accepts prefixed commands from the trusted contacts below",
                            checked = wechatRemoteCmd,
                            onCheckedChange = { wechatRemoteCmd = it },
                        )
                        if (wechatRemoteCmd) {
                            DawnTextField(
                                value = wechatTrustedSender,
                                onValueChange = { wechatTrustedSender = it },
                                label = "Trusted contact nickname (exact match)",
                                singleLine = true,
                            )
                            DawnTextField(
                                value = wechatCmdPrefix,
                                onValueChange = { wechatCmdPrefix = it },
                                label = "Trigger prefix (default #sol)",
                                singleLine = true,
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.GreenSoft)
                                    .dawnPressable(
                                        enabled = !testing,
                                        onClick = {
                                            app.connectorPlugins.updateWechat {
                                                it.copy(
                                                    enabled = true,
                                                    wecomWebhookUrl = wecomWebhook.trim(),
                                                    defaultContact = wechatDefaultContact.trim().ifBlank { "文件传输助手" },
                                                    autoPushViaWecom = wechatAutoPush,
                                                    trustedSender = wechatTrustedSender.trim(),
                                                    commandPrefix = wechatCmdPrefix.trim().ifBlank { "#sol" },
                                                    remoteCommandEnabled = wechatRemoteCmd,
                                                )
                                            }
                                            testing = true
                                            scope.launch {
                                                val res = app.connectorPlugins.testWecom()
                                                testing = false
                                                statusBanner = res.ok to res.message
                                            }
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(if (testing) "Testing…" else "Test WeCom Webhook", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Green)
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .clip(SolShapes.Pill)
                                    .background(Color(0xFF07C160))
                                    .dawnPressable(
                                        onClick = {
                                            app.connectorPlugins.updateWechat {
                                                it.copy(
                                                    enabled = true,
                                                    wecomWebhookUrl = wecomWebhook.trim(),
                                                    defaultContact = wechatDefaultContact.trim().ifBlank { "文件传输助手" },
                                                    autoPushViaWecom = wechatAutoPush,
                                                    trustedSender = wechatTrustedSender.trim(),
                                                    commandPrefix = wechatCmdPrefix.trim().ifBlank { "#sol" },
                                                    remoteCommandEnabled = wechatRemoteCmd,
                                                )
                                            }
                                            statusBanner = true to "✓ WeChat/WeCom advanced settings saved encrypted"
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Save settings", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                            }
                        }
                    }
                }
            } else {
                // =========================================================================
                // TAB 1: 飞书扫码连接 (Official Feishu / Lark Device-Registration QR Flow)
                // =========================================================================
                if (cfg.feishuQrConnected && feishuQrSession == null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFFEAF2FF))
                            .border(1.dp, Color(0xFFA9C7F8), RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(9.dp).clip(CircleShape).background(DawnTokens.Blue))
                            Text(
                                "Feishu scan authorized & connected",
                                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                color = DawnTokens.Blue,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = "App ID: ${cfg.feishu.appId.take(18)} · Receiver ID: ${cfg.feishu.receiveId.ifBlank { "Not set" }.take(18)}",
                            style = SolType.Micro.copy(fontSize = 12.sp),
                            color = DawnTokens.Ink2,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 42.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.Blue)
                                    .dawnPressable(
                                        enabled = !testing,
                                        onClick = {
                                            testing = true
                                            scope.launch {
                                                val res = app.connectorPlugins.testFeishu()
                                                testing = false
                                                statusBanner = res.ok to res.message
                                            }
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(if (testing) "Testing…" else "Send test card", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                            }
                            Box(
                                Modifier
                                    .heightIn(min = 42.dp)
                                    .clip(SolShapes.Pill)
                                    .background(Color.White)
                                    .border(0.85.dp, DawnTokens.Silver, SolShapes.Pill)
                                    .dawnPressable(onClick = { startFeishuQr() }, pressedScale = 0.94f)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Re-scan", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = DawnTokens.Ink)
                            }
                            Box(
                                Modifier
                                    .heightIn(min = 42.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.RedSoft)
                                    .dawnPressable(
                                        onClick = {
                                            app.connectorPlugins.disconnectFeishuQr()
                                            statusBanner = true to "Feishu scan authorization disconnected"
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Disconnect", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Red)
                            }
                        }
                    }

                    PluginSwitchRow(
                        title = "Finished tasks push reports to Feishu automatically",
                        subtitle = "Complex tasks push a full Markdown card to Feishu when done",
                        checked = feishuAutoPush,
                        onCheckedChange = { next ->
                            feishuAutoPush = next
                            app.connectorPlugins.updateFeishu { it.copy(autoPushReports = next) }
                        },
                    )
                } else {
                    // Live Feishu / Lark Official QR Registration Card
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White)
                            .border(0.9.dp, Color(0xFFC4D8F8), RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Feishu scan · zero-config auto bot creation & binding",
                            style = SolType.BodyStrong.copy(fontSize = 15.sp),
                            color = DawnTokens.Ink,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Built on Feishu's official OAuth scan-registration protocol: scan or tap “Open Feishu authorization on this phone” and agree — your App ID / Secret and receiver identity are issued automatically, zero copy-paste!",
                            style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.5.sp),
                            color = DawnTokens.Ink2,
                            textAlign = TextAlign.Center,
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ModeSelectPill("Feishu China (feishu.cn)", feishuDomain == SolQrConnectorAuthClient.DOMAIN_FEISHU, Modifier.weight(1f)) {
                                feishuDomain = SolQrConnectorAuthClient.DOMAIN_FEISHU
                            }
                            ModeSelectPill("Lark International", feishuDomain == SolQrConnectorAuthClient.DOMAIN_LARK, Modifier.weight(1f)) {
                                feishuDomain = SolQrConnectorAuthClient.DOMAIN_LARK
                            }
                        }

                        val bmp = feishuQrBitmap
                        val sess = feishuQrSession
                        if (bmp != null && sess != null) {
                            Box(
                                Modifier
                                    .size(216.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.White)
                                    .border(1.2.dp, Color(0xFFB6CFF7), RoundedCornerShape(16.dp))
                                    .padding(10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Feishu scan-authorization QR code",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(196.dp),
                                )
                            }
                            if (sess.userCode.isNotBlank()) {
                                Text(
                                    text = "Secure pairing code: ${sess.userCode}",
                                    style = SolType.BodyStrong.copy(fontSize = 14.sp, fontFeatureSettings = "tnum"),
                                    color = DawnTokens.Blue,
                                )
                            }
                            if (feishuQrStatusText.isNotBlank()) {
                                Text(
                                    text = feishuQrStatusText,
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = DawnTokens.Ink2,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            // 1-Phone Killer Button: Open Feishu Authorization URL directly on this phone!
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 46.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.Blue)
                                    .dawnPressable(
                                        onClick = {
                                            val ok = SolQrCodeUtil.openAuthorizationUrl(context, sess.verificationUrl)
                                            if (!ok) {
                                                statusBanner = false to "Can't open the link directly — save the QR code to Gallery and scan it in Feishu"
                                            }
                                        },
                                        pressedScale = 0.95f,
                                        strongHaptic = true,
                                    )
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "Open Feishu on this phone to confirm",
                                    style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                                    color = Color.White,
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 42.dp)
                                        .clip(SolShapes.Pill)
                                        .background(DawnTokens.BlueSoft)
                                        .dawnPressable(
                                            onClick = {
                                                val saved = SolQrCodeUtil.saveQrBitmapToGallery(
                                                    context,
                                                    bmp,
                                                    "SolNext_Feishu_Connect_QR.png",
                                                )
                                                val msg = if (saved) "Feishu authorization QR code saved to Gallery — open Feishu “Scan → Album” to confirm" else "Save failed — take a screenshot instead"
                                                runCatching { Toast.makeText(context, msg, Toast.LENGTH_LONG).show() }
                                                statusBanner = saved to msg
                                            },
                                            pressedScale = 0.94f,
                                        )
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Save to Gallery for Feishu to scan", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Blue)
                                }
                                Box(
                                    Modifier
                                        .heightIn(min = 42.dp)
                                        .clip(SolShapes.Pill)
                                        .background(Color(0xFFEFF2F7))
                                        .dawnPressable(onClick = { startFeishuQr() }, pressedScale = 0.94f)
                                        .padding(horizontal = 14.dp, vertical = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Refresh", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = DawnTokens.Ink2)
                                }
                            }
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.Blue)
                                    .dawnPressable(
                                        enabled = !feishuQrLoading,
                                        onClick = { startFeishuQr() },
                                        pressedScale = 0.95f,
                                        strongHaptic = true,
                                    )
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (feishuQrLoading) "Generating the official Feishu authorization QR code…" else "Generate a Feishu scan authorization code now",
                                    style = SolType.BodyStrong.copy(fontSize = 14.sp),
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }

                // Collapsible Advanced Feishu Webhook / Manual App / Gallery QR Import
                AdvancedToggleRow(
                    title = "Advanced: manually enter a group bot Webhook / self-built app / Gallery QR import",
                    expanded = feishuShowAdvanced,
                    onToggle = { feishuShowAdvanced = !feishuShowAdvanced },
                )
                AnimatedVisibility(
                    visible = feishuShowAdvanced,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp)
                                .clip(SolShapes.Pill)
                                .background(DawnTokens.BlueSoft)
                                .dawnPressable(onClick = { pickQrImageLauncher.launch("image/*") }, pressedScale = 0.95f)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("📷 Recognize a Feishu Webhook QR code from Gallery", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Blue)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ModeSelectPill("Group bot Webhook", !feishuModeOpenApi, Modifier.weight(1f)) { feishuModeOpenApi = false }
                            ModeSelectPill("Open-platform self-built app", feishuModeOpenApi, Modifier.weight(1f)) { feishuModeOpenApi = true }
                        }
                        if (!feishuModeOpenApi) {
                            DawnTextField(
                                value = feishuWebhook,
                                onValueChange = { feishuWebhook = it },
                                label = "Feishu Webhook URL (https://open.feishu.cn/...)",
                                singleLine = true,
                            )
                            DawnTextField(
                                value = feishuSecret,
                                onValueChange = { feishuSecret = it },
                                label = "Signature verification Secret (optional)",
                                singleLine = true,
                                password = true,
                            )
                        } else {
                            DawnTextField(value = feishuAppId, onValueChange = { feishuAppId = it }, label = "Feishu App ID (cli_xxx)", singleLine = true)
                            DawnTextField(value = feishuAppSecret, onValueChange = { feishuAppSecret = it }, label = "Feishu App Secret", singleLine = true, password = true)
                            DawnTextField(value = feishuReceiveId, onValueChange = { feishuReceiveId = it }, label = "Receiver session ID (open_id / chat_id)", singleLine = true)
                        }
                        PluginSwitchRow(
                            title = "Finished tasks push to Feishu automatically",
                            subtitle = "Cards send to Feishu automatically when complex tasks finish",
                            checked = feishuAutoPush,
                            onCheckedChange = { feishuAutoPush = it },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.BlueSoft)
                                    .dawnPressable(
                                        enabled = !testing,
                                        onClick = {
                                            app.connectorPlugins.updateFeishu {
                                                it.copy(
                                                    enabled = true,
                                                    webhookUrl = feishuWebhook.trim(),
                                                    webhookSecret = feishuSecret.trim(),
                                                    appId = feishuAppId.trim(),
                                                    appSecret = feishuAppSecret.trim(),
                                                    receiveId = feishuReceiveId.trim(),
                                                    receiveIdType = feishuIdType.trim().ifBlank { "open_id" },
                                                    autoPushReports = feishuAutoPush,
                                                )
                                            }
                                            testing = true
                                            scope.launch {
                                                val res = app.connectorPlugins.testFeishu()
                                                testing = false
                                                statusBanner = res.ok to res.message
                                            }
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(if (testing) "Testing…" else "Test Feishu in one tap", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = DawnTokens.Blue)
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp)
                                    .clip(SolShapes.Pill)
                                    .background(DawnTokens.Blue)
                                    .dawnPressable(
                                        onClick = {
                                            app.connectorPlugins.updateFeishu {
                                                it.copy(
                                                    enabled = true,
                                                    webhookUrl = feishuWebhook.trim(),
                                                    webhookSecret = feishuSecret.trim(),
                                                    appId = feishuAppId.trim(),
                                                    appSecret = feishuAppSecret.trim(),
                                                    receiveId = feishuReceiveId.trim(),
                                                    receiveIdType = feishuIdType.trim().ifBlank { "open_id" },
                                                    autoPushReports = feishuAutoPush,
                                                )
                                            }
                                            statusBanner = true to "✓ Feishu advanced settings saved with AES-256 encryption"
                                        },
                                        pressedScale = 0.94f,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Save settings", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun AdvancedToggleRow(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFF3F6FC))
            .clickable(onClick = onToggle)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = DawnTokens.Ink2,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (expanded) "Collapse ▴" else "Expand ▾",
            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = DawnTokens.Blue,
        )
    }
}

@Composable
private fun PluginTabChip(
    label: String,
    dotColor: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .border(
                width = if (selected) 0.8.dp else 0.dp,
                color = if (selected) DawnTokens.Silver else Color.Transparent,
                shape = RoundedCornerShape(12.dp),
            )
            .dawnPressable(onClick = onClick, pressedScale = 0.96f)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = label,
            style = SolType.BodyStrong.copy(
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected) DawnTokens.Ink else DawnTokens.Ink2,
        )
    }
}

@Composable
private fun ModeSelectPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .heightIn(min = 38.dp)
            .clip(SolShapes.Pill)
            .background(if (selected) DawnTokens.BlueSoft else Color(0xFFEFF2F7))
            .border(
                width = 0.85.dp,
                color = if (selected) Color(0xFFB6CFF7) else Color.Transparent,
                shape = SolShapes.Pill,
            )
            .dawnPressable(onClick = onClick, pressedScale = 0.95f)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) DawnTokens.Blue else DawnTokens.Ink2,
        )
    }
}

@Composable
private fun PluginSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .border(0.85.dp, DawnTokens.Silver, RoundedCornerShape(16.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = SolType.BodyStrong.copy(fontSize = 14.sp), color = DawnTokens.Ink)
            Text(subtitle, style = SolType.Micro.copy(fontSize = 11.5.sp, lineHeight = 16.sp), color = DawnTokens.Ink3)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = DawnTokens.Blue,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFD5DCE7),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}
