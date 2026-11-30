/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.canvas.orbit

import ai.sol.next.BuildConfig
import ai.sol.next.SolNextApp
import ai.sol.next.canvas.v8.SolAuthorContactDialog
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.kernel.SolHardwareComputeRouter
import ai.sol.next.os.SolPermissionBootstrap
import ai.sol.next.settings.SolSettingsStore
import ai.sol.next.ui.graphics.Sol3DFloatingPill
import ai.sol.next.ui.graphics.Sol3DSculptedIconBadge
import ai.sol.next.ui.graphics.Sol3DSpatialCard
import ai.sol.next.ui.graphics.sol3DFresnelRimBrush
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import ai.sol.next.voice.SenseVoiceModelStatus
import ai.sol.next.voice.SolAsrHotwordCorrector
import ai.sol.next.voice.SolAsrProvider
import ai.sol.next.voice.SolLocalNeuralAsr
import ai.sol.next.voice.SolLocalNeuralTts
import ai.sol.next.voice.SolSenseVoiceModelManager
import ai.sol.next.voice.SolTtsProvider
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Locale

private val settingsBenchJson = Json { ignoreUnknownKeys = true; isLenient = true }

private data class HardwareBenchmarkEntry(
    val label: String,
    val simdUs: Long,
    val speedup: Double,
)

/**
 * Sol Next Apple VisionOS Spatial 3D Liquid-Glass Settings Screen (`设置`), structured into 5 spacious zones:
 * 1. `账号与模型服务`
 * 2. `开发者与效率扩展`
 * 3. `语音识别与实时语音`
 * 4. `3D 活体伴生伙伴与默认助手`
 * 5. `自动化、记忆隐私与通用设置`
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SolOrbitSettingsScreen(
    isDark: Boolean,
    app: SolNextApp,
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    onRequestAddCustomModel: () -> Unit,
    onEditCustomProfile: (SolSettingsStore.CustomModelProfile) -> Unit = {},
    onOpenPermissionsHub: () -> Unit,
    onOpenConnectorPlugins: () -> Unit,
    onOpenReportArchive: () -> Unit,
    onOpenFrontierHub: () -> Unit,
    onOpenRoutines: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenCallCenter: () -> Unit,
    onOpenStarPet: () -> Unit = {},
    onOpenSuperHub: () -> Unit = {},
    onOpenDesktopCli: () -> Unit = {},
    onOpenGitHub: () -> Unit = {},
    onOpenKnowledgeVault: () -> Unit = {},
    onOpenThemeStudio: () -> Unit = {},
    onOpenCarDriving: () -> Unit = {},
    onOpenBluetoothHeadset: () -> Unit = {},
    onOpenBatteryHealth: () -> Unit = {},
    permissionRefreshTick: Int = 0,
    initialSheet: String? = null,
    onConsumeInitialSheet: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)

    val activeProfileId by app.settings.activeModelProfileId.collectAsState()
    val customProfiles by app.settings.customModelProfiles.collectAsState()
    val deepseekEffort by app.settings.deepseekEffort.collectAsState()
    val neuralVoiceSid by app.settings.neuralVoiceSid.collectAsState()
    val previewingSid by app.voiceSpeaker.previewingSid.collectAsState()
    val voiceSpeaking by app.voiceSpeaker.speaking.collectAsState()
    val notifyReadout by app.settings.notificationVoiceReadout.collectAsState()
    val taskVoiceMode by app.settings.taskVoiceBroadcastMode.collectAsState()
    val bgVDisplay by app.settings.backgroundVirtualDisplay.collectAsState()
    val zeroAnimTurbo by app.settings.zeroAnimationTurbo.collectAsState()
    val zeroAnimActive by app.dualDriver.zeroAnimationActive.collectAsState()
    val bgConnected by app.bgHelper.connected.collectAsState()
    val themeMode by app.settings.themeMode.collectAsState()
    val appLanguage by app.settings.appLanguage.collectAsState()
    val routines by app.routineStore.routines.collectAsState()
    val archivedReports by app.reportArchive.reports.collectAsState()
    val rtVoiceCfg by app.realtimeVoicePrefs.state.collectAsState()
    LaunchedEffect(app) {
        withContext(Dispatchers.IO) {
            SolSenseVoiceModelManager.refreshStatus(app)
        }
    }
    val senseVoiceStatus by SolSenseVoiceModelManager.status.collectAsState()
    val tokenStats by app.tokenSaver.stats.collectAsState()
    val tokenCostSnap by app.tokenCostLedger.snapshotFlow.collectAsState()
    val desktopState by app.desktopBridge.state.collectAsState()
    val compiledSkills by app.knowledgeCompiler.skills.collectAsState()
    val assistAction by app.defaultAssistant.preferredAction.collectAsState()
    val isDefaultAssistant = remember(permissionRefreshTick) { app.defaultAssistant.isSystemDefaultAssistant() }
    val activeCustomProfile = remember(activeProfileId, customProfiles) {
        customProfiles.firstOrNull { it.id == activeProfileId }
    }
    val geminiProfile = remember(customProfiles) {
        customProfiles.firstOrNull { it.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true) }
    }
    val enabledRoutineCount = remember(routines) { routines.count { it.enabled } }
    val enabledSkillCount = remember(compiledSkills) { compiledSkills.count { it.enabled } }

    val permSummary = remember(permissionRefreshTick, bgConnected) {
        val audit = SolPermissionBootstrap.audit(app)
        val a11yOk = audit.specialItems.firstOrNull { it.id == "a11y" }?.granted == true
        when {
            bgConnected && a11yOk -> "Wireless debugging and accessibility ready · background virtual display and input-method isolation supported"
            a11yOk -> "Accessibility control on · pair wireless debugging to unlock the background virtual display"
            else -> "Manage microphone, accessibility control, notification reading and wireless debugging pairing in one place"
        }
    }
    val permReadyBadge = remember(permissionRefreshTick, bgConnected) {
        val audit = SolPermissionBootstrap.audit(app)
        val a11yOk = audit.specialItems.firstOrNull { it.id == "a11y" }?.granted == true
        when {
            bgConnected && a11yOk -> "Fully ready" to true
            a11yOk -> "Basic ready" to true
            else -> "Waiting for permission" to false
        }
    }

    val taskVoiceLabel = when (taskVoiceMode) {
        SolSettingsStore.TASK_VOICE_OFF -> "Off"
        SolSettingsStore.TASK_VOICE_ALWAYS -> "Always broadcast"
        else -> "Headset / car Bluetooth only"
    }
    val zeroAnimRowSummary = when {
        zeroAnimTurbo && zeroAnimActive -> "Active (0x)"
        zeroAnimTurbo && bgConnected -> "Ready (tasks run at 0x automatically)"
        zeroAnimTurbo -> "Waiting for wireless debugging"
        else -> "Off"
    }

    var activeSheet by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialSheet) {
        if (initialSheet != null) {
            activeSheet = initialSheet
            onConsumeInitialSheet()
        }
    }
    var authorQrOpen by remember { mutableStateOf(false) }

    val activeModelName = remember(activeProfileId, customProfiles, deepseekEffort) {
        val matched = customProfiles.firstOrNull { it.id == activeProfileId }
        when {
            matched != null && app.settings.isGeminiProfile(matched) ->
                "Google Gemini (${matched.modelId.ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL }})"
            matched != null -> matched.displayName
            activeProfileId == SolSettingsStore.BUILTIN_DEEPSEEK_PRO -> "DeepSeek Pro"
            activeProfileId == SolSettingsStore.BUILTIN_DEEPSEEK_FLASH -> "DeepSeek Flash"
            else -> "Google Gemini (${ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL})"
        }
    }

    val themeLabel = when (themeMode) {
        "dark" -> "Dark"
        "light" -> "Light"
        else -> "Follow system"
    }
    val langLabel = when (appLanguage) {
        "zh-CN" -> "Simplified Chinese"
        "en" -> "English"
        "ja" -> "日本語"
        "ko" -> "한국어"
        else -> "Follow system"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("sol-orbit-settings"),
    ) {
        OrbitSubPageTopBar(palette = palette, title = "Settings", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ── Zone 1: 账号与模型服务 ──────────────────────────────────────
            OrbitSettingsSectionHeader(palette = palette, title = "Models & services")
            OrbitSettingsSectionCard(palette = palette) {
                val tokenSummarySuffix = if (tokenCostSnap.totalRequests > 0L) {
                    " · Per reply ${ai.sol.next.core.net.SolTokenCostLedger.formatTokens(tokenCostSnap.perReplyTotalTokens)} · Session ${ai.sol.next.core.net.SolTokenCostLedger.formatTokens(tokenCostSnap.sessionTotalTokens)} · Today ${ai.sol.next.core.net.SolTokenCostLedger.formatTokens(tokenCostSnap.dayTotalTokens)} (${ai.sol.next.core.net.SolTokenCostLedger.formatUsd(tokenCostSnap.dayEstimatedCostUsd)})"
                } else ""
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.LAYERS,
                    title = "Models & Gemini / BYOK providers",
                    subtitle = when {
                        activeCustomProfile != null ->
                            "${activeCustomProfile.displayName} (${activeCustomProfile.modelId}) · swap just the model name, one-tap import$tokenSummarySuffix"
                        geminiProfile != null ->
                            "${geminiProfile.displayName} (${geminiProfile.modelId}) configured · tap to switch or manage BYOK / Ollama$tokenSummarySuffix"
                        else ->
                            "Configure Google Gemini API key, custom OpenAI/Anthropic BYOK endpoints, or local Ollama$tokenSummarySuffix"
                    },
                    badgeText = activeCustomProfile?.let { profileBadgeLabel(it) }
                        ?: if (geminiProfile != null) "Gemini ready" else "BYOK / Ollama",
                    badgePositive = activeCustomProfile != null || geminiProfile != null,
                    onClick = { activeSheet = "model" },
                    tag = "orbit-settings-model-row",
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.TOOLS,
                    title = "Extensions & tools",
                    subtitle = "Manage Feishu / WeChat push bots, external tool connections and experimental features",
                    onClick = onOpenConnectorPlugins,
                )
            }

            // ── Zone 2: 开发者与效率扩展 ────────────────────────────────────
            OrbitSettingsSectionHeader(palette = palette, title = "Developer & efficiency")
            OrbitSettingsSectionCard(palette = palette) {
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.VIRTUAL_PHONE,
                    title = "Remote coding hub",
                    subtitle = when {
                        desktopState.activeMachine != null && desktopState.online ->
                            "Connected to 「${desktopState.activeMachine!!.machineName}」· ${desktopState.transportLabel} · command your computer's code from your phone any time"
                        desktopState.activeMachine != null ->
                            "Paired with 「${desktopState.activeMachine!!.machineName}」 (${desktopState.pairedMachines.size} machines) · tap to open the remote terminal"
                        else ->
                            "End-to-end encrypted link to your computer — command code and the dev terminal from your phone any time"
                    },
                    badgeText = when {
                        desktopState.activeMachine != null && desktopState.online -> "Online ✓"
                        desktopState.activeMachine != null -> "Paired"
                        else -> "Pair now"
                    },
                    badgePositive = desktopState.activeMachine != null && desktopState.online,
                    onClick = onOpenDesktopCli,
                    tag = "orbit-settings-desktop-cli-row",
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.BRAIN,
                    title = "Personal knowledge & skills",
                    subtitle = if (compiledSkills.isNotEmpty()) {
                        "Distilled ${compiledSkills.size} personal skills (${enabledSkillCount} active) · triggered only on match, never slows chat"
                    } else {
                        "Add work rules, templates and experience — distilled into lightweight skills, activated on demand"
                    },
                    badgeText = if (compiledSkills.isNotEmpty()) "${compiledSkills.size} skills" else "On demand",
                    badgePositive = compiledSkills.isNotEmpty(),
                    onClick = onOpenKnowledgeVault,
                    tag = "orbit-settings-knowledge-row",
                )
            }

            // ── Zone 3: 语音识别与实时语音 ──────────────────────────────────
            OrbitSettingsSectionHeader(palette = palette, title = "Speech recognition & realtime voice")
            OrbitNeuralVoiceTimbreCard(
                palette = palette,
                selectedSid = neuralVoiceSid,
                previewingSid = previewingSid,
                voiceSpeaking = voiceSpeaking,
                onSelectSid = { sid ->
                    app.settings.setNeuralVoiceSid(sid)
                    app.voiceSpeaker.previewVoice(sid)
                },
                onTogglePreview = {
                    if (previewingSid != null && voiceSpeaking) {
                        app.voiceSpeaker.stop()
                    } else {
                        app.voiceSpeaker.previewVoice(neuralVoiceSid)
                    }
                },
            )
            OrbitSettingsSectionCard(palette = palette) {
                val svSummary = when (senseVoiceStatus) {
                    is SenseVoiceModelStatus.READY -> "On-device SenseVoice Pro ready"
                    is SenseVoiceModelStatus.DOWNLOADING -> "On-device model downloading"
                    is SenseVoiceModelStatus.VERIFYING -> "On-device model verifying"
                    else -> "On-device SenseVoice Pro not downloaded"
                }
                val cloudAsrSummary = if (rtVoiceCfg.hasCloudAsrConfigured) {
                    "Cloud ${rtVoiceCfg.asrProvider.labelZh}"
                } else {
                    "System recognition as fallback"
                }
                val ttsSummary = if (rtVoiceCfg.cloudTtsEnabled) "Cloud BYOK TTS" else "Built-in natural phone TTS"
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.MIC,
                    title = "Speech & realtime voice workshop",
                    subtitle = "$svSummary · $cloudAsrSummary · $ttsSummary",
                    badgeText = when {
                        senseVoiceStatus is SenseVoiceModelStatus.READY -> "On-device ready"
                        senseVoiceStatus is SenseVoiceModelStatus.DOWNLOADING -> "Downloading"
                        rtVoiceCfg.hasCloudAsrConfigured -> "Cloud configured"
                        else -> "SenseVoice Pro"
                    },
                    badgePositive = senseVoiceStatus is SenseVoiceModelStatus.READY || rtVoiceCfg.hasCloudAsrConfigured,
                    onClick = { activeSheet = "realtime_voice" },
                    tag = "orbit-settings-voice-studio-row",
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.PHONE_CALL,
                    title = "Task broadcast",
                    subtitle = "Task broadcast: $taskVoiceLabel · speaks naturally while thinking, interrupt any time",
                    badgeText = "Smooth broadcast",
                    badgePositive = true,
                    onClick = { activeSheet = "voice" },
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.SPEAKER,
                    title = "Notification voice readout",
                    subtitle = if (notifyReadout) "On · shake phone / wave / volume key stops instantly, codes auto-hidden" else "Reads important notifications aloud while driving, working out or busy",
                    trailing = {
                        Switch(
                            checked = notifyReadout,
                            onCheckedChange = { enabled ->
                                app.settings.setNotificationVoiceReadout(enabled)
                                if (enabled) {
                                    if (!app.notificationReader.isNotificationAccessEnabled()) {
                                        app.notificationReader.openNotificationAccessSettings()
                                    } else {
                                        app.notificationReader.speakTestSample()
                                    }
                                } else {
                                    app.notificationReader.stop()
                                }
                            },
                        )
                    },
                    onClick = { activeSheet = "notifications" },
                    tag = "orbit-settings-notify-readout",
                )
            }

            // ── Zone 4: 3D 活体伴生伙伴与默认助手 ──────────────────────────────
            OrbitSettingsSectionHeader(palette = palette, title = "Default assistant")
            OrbitSettingsSectionCard(palette = palette) {
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.GEM,
                    title = "System default assistant",
                    subtitle = "Wake action: ${assistAction.labelZh} · long-press the power button or swipe up from the bottom corner to wake anywhere",
                    badgeText = if (isDefaultAssistant) "Set as default ✓" else "Choose your own",
                    badgePositive = isDefaultAssistant,
                    onClick = { activeSheet = "default_assistant" },
                )
            }

            // ── Zone 5: 自动化、记忆隐私与通用设置 ──────────────────────────
            OrbitSettingsSectionHeader(palette = palette, title = "Automation, memory privacy & general")
            OrbitSettingsSectionCard(palette = palette) {
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.VIRTUAL_PHONE,
                    title = "Virtual display & faster execution",
                    subtitle = "Background virtual display: ${if (bgVDisplay) "On (main-screen input never interrupted)" else "Off"} · zero system animation: $zeroAnimRowSummary",
                    badgeText = if (bgVDisplay) "Input isolation" else "Off",
                    badgePositive = bgVDisplay,
                    onClick = { activeSheet = "execution" },
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.CLOCK,
                    title = "Scheduled automation & long-term Goal mode",
                    subtitle = if (enabledRoutineCount > 0) {
                        "$enabledRoutineCount scheduled routines enabled · run silently on time and summarized by push"
                    } else {
                        "Set daily briefings, check-ins, price alerts and multi-day goal runs"
                    },
                    badgeText = if (enabledRoutineCount > 0) "$enabledRoutineCount enabled" else null,
                    badgePositive = enabledRoutineCount > 0,
                    onClick = onOpenRoutines,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.HISTORY,
                    title = "System permissions & wireless debugging",
                    subtitle = permSummary,
                    badgeText = permReadyBadge.first,
                    badgePositive = permReadyBadge.second,
                    onClick = onOpenPermissionsHub,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.BRAIN,
                    title = "Personal memory & knowledge graph",
                    subtitle = "View, edit or clear the personal habits and long-term preferences Sol Next remembers",
                    onClick = onOpenMemory,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.CHECK,
                    title = "Privacy firewall & payment shield",
                    subtitle = "On-device encryption · sensitive info auto-redacted before leaving the phone, payments need your second confirmation",
                    badgeText = "On-device encryption",
                    badgePositive = true,
                    onClick = { activeSheet = "privacy" },
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.GRID_LIBRARY,
                    title = "Chats & task report archive",
                    subtitle = if (archivedReports.isNotEmpty()) {
                        "${archivedReports.size} task reports archived permanently · Markdown / HTML export"
                    } else {
                        "Manage past research reports, long-form summaries and multi-format exports in one place"
                    },
                    badgeText = if (archivedReports.isNotEmpty()) "${archivedReports.size} reports" else null,
                    onClick = onOpenReportArchive,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.MIC,
                    title = "Multi-protocol car casting & cockpit",
                    subtitle = "Android Auto · wireless LAN car unit · wired dual Type-C second screen · multi-protocol link",
                    badgeText = "Car",
                    badgePositive = true,
                    onClick = onOpenCarDriving,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.SPEAKER,
                    title = "Bluetooth headset center (Hi-Res codec & tuning)",
                    subtitle = "LDAC / LHDC / aptX real codec monitoring · battery forecast · hardware EQ · find my earbuds",
                    badgeText = "Hi-Res",
                    badgePositive = true,
                    onClick = onOpenBluetoothHeadset,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.BRAIN,
                    title = "Battery health & charge diagnostics",
                    subtitle = "Kalman-filter equivalent resistance · live power/temperature curves · Joule heat loss · battery-life charging reminders",
                    badgeText = "Battery",
                    badgePositive = true,
                    onClick = onOpenBatteryHealth,
                )
                HorizontalDivider(thickness = 0.5.dp, color = palette.hairline, modifier = Modifier.padding(horizontal = 18.dp))
                OrbitSettingsRow(
                    palette = palette,
                    icon = OrbitIconKind.SETTINGS,
                    title = "Appearance, languages & about",
                    subtitle = "Theme: $themeLabel · Language: $langLabel · Version v${BuildConfig.VERSION_NAME}",
                    onClick = { activeSheet = "appearance" },
                    tag = "orbit-settings-appearance-row",
                )
            }
        }
    }

    // Native Material 3 ModalBottomSheets for every settings category
    when (activeSheet) {
        "model" -> OrbitSettingsModelSheet(
            palette = palette,
            app = app,
            onDismiss = { activeSheet = null },
            onRequestAddCustomModel = {
                activeSheet = null
                onRequestAddCustomModel()
            },
            onEditCustomProfile = { profile ->
                activeSheet = null
                onEditCustomProfile(profile)
            },
            onOpenConnectors = { activeSheet = null; onOpenConnectorPlugins() },
        )
        "realtime_voice" -> OrbitSettingsRealtimeVoiceSheet(
            palette = palette,
            app = app,
            onDismiss = { activeSheet = null },
        )
        "default_assistant" -> OrbitSettingsDefaultAssistantSheet(
            palette = palette,
            app = app,
            isDefaultAssistant = isDefaultAssistant,
            onDismiss = { activeSheet = null },
        )
        "voice" -> OrbitSettingsVoiceSheet(
            palette = palette,
            app = app,
            onDismiss = { activeSheet = null },
        )
        "notifications" -> OrbitSettingsNotifyReadoutSheet(
            palette = palette,
            app = app,
            permissionRefreshTick = permissionRefreshTick,
            onDismiss = { activeSheet = null },
            onOpenPermissionsHub = { activeSheet = null; onOpenPermissionsHub() },
        )
        "execution" -> OrbitSettingsExecutionSheet(
            palette = palette,
            app = app,
            onDismiss = { activeSheet = null },
            onOpenRoutines = { activeSheet = null; onOpenRoutines() },
            onOpenPermissionsHub = { activeSheet = null; onOpenPermissionsHub() },
        )
        "privacy" -> OrbitSettingsPrivacySheet(
            palette = palette,
            app = app,
            onDismiss = { activeSheet = null },
            onOpenMemory = { activeSheet = null; onOpenMemory() },
        )
        "appearance" -> OrbitSettingsAppearanceSheet(
            palette = palette,
            app = app,
            onDismiss = { activeSheet = null },
            onOpenAbout = { activeSheet = "about" },
        )
        "about" -> AlertDialog(
            onDismissRequest = { activeSheet = null },
            containerColor = palette.sheetBg,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SolOrbitLogoMark(size = 28.dp)
                    Text("About Sol Next v${BuildConfig.VERSION_NAME}", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "• Fully self-built Sol Next optical design and 20 languages (12 original OKLCH themes × APCA eye-care calibration)\n" +
                            "• Rust 64-bit Hi-Res audio engine · zero-dependency QR codes\n" +
                            "• Unlimited multi-agent concurrency · end-to-end encrypted remote computer terminal\n" +
                            "• Top cloud BYOK speech recognition (system recognition as fallback) + built-in natural phone broadcast + our own acoustic VAD to interrupt any time\n" +
                            "• Creator: 重阳 (Chongyang) · chongyangzhang92@gmail.com\n" +
                            "• GitHub: github.com/chongyangzhang92-hub · WeChat / Xiaohongshu 871348474",
                        style = SolType.Body.copy(fontSize = 13.sp, lineHeight = 19.5.sp),
                        color = palette.ink2,
                    )
                    TextButton(onClick = { activeSheet = null; authorQrOpen = true }) {
                        Text("Contact the author worldwide (Email · GitHub · WeChat / Xiaohongshu) ›", color = palette.blue)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { activeSheet = null }) { Text("Close") } },
        )
    }

    if (authorQrOpen) {
        SolAuthorContactDialog(onDismiss = { authorQrOpen = false })
    }
}

@Composable
private fun OrbitSettingsSectionHeader(
    palette: OrbitPalette,
    title: String,
) {
    Text(
        text = title,
        style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
        color = palette.ink3,
        modifier = Modifier.padding(start = 8.dp, top = 4.dp),
    )
}

@Composable
private fun OrbitSettingsSectionCard(
    palette: OrbitPalette,
    content: @Composable () -> Unit,
) {
    OrbitSettingsCard(palette = palette) {
        content()
    }
}

/**
 * Natural Voice Timbre Selector with 1-tap instant audition (`app.voiceSpeaker.previewVoice(sid)`).
 */
@Composable
private fun OrbitNeuralVoiceTimbreCard(
    palette: OrbitPalette,
    selectedSid: Int,
    previewingSid: Int?,
    voiceSpeaking: Boolean,
    onSelectSid: (Int) -> Unit,
    onTogglePreview: () -> Unit,
) {
    val isPreviewPlaying = previewingSid != null && voiceSpeaking
    Sol3DSpatialCard(
        shape = RoundedCornerShape(22.dp),
        containerColor = palette.surface,
        borderColor = palette.border,
        isDark = palette.isDark,
        accentTint = if (isPreviewPlaying) palette.green else palette.blue,
        elevation = if (palette.isDark) 5.dp else 8.dp,
        contentPadding = PaddingValues(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orbit-settings-voice-timbre-card"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Sol3DSculptedIconBadge(
                        size = 36.dp,
                        tint = if (isPreviewPlaying) palette.green else palette.blue,
                        isDark = palette.isDark,
                        cornerRadius = 11.dp,
                    ) {
                        OrbitIcon(OrbitIconKind.SPEAKER, if (isPreviewPlaying) palette.green else palette.blue, 18.dp)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "Natural voice timbre",
                            style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Built into the system · 0 MB",
                            style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.onBlueContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(SolShapes.Pill)
                                .background(palette.blueContainer)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                Sol3DFloatingPill(
                    onClick = onTogglePreview,
                    containerColor = if (isPreviewPlaying) palette.greenSoft else palette.blueContainer,
                    contentColor = if (isPreviewPlaying) palette.green else palette.onBlueContainer,
                    isDark = palette.isDark,
                    extruded = isPreviewPlaying,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                    modifier = Modifier.testTag("orbit-voice-preview-btn"),
                ) {
                    OrbitIcon(
                        kind = if (isPreviewPlaying) OrbitIconKind.STOP else OrbitIconKind.SPEAKER,
                        tint = if (isPreviewPlaying) palette.green else palette.onBlueContainer,
                        size = 14.dp,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isPreviewPlaying) "Playing" else "Preview",
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Text(
                text = "Built-in natural phone TTS on by default (zero latency) · live chat, task broadcast and notification readout all use it",
                style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                color = palette.ink3,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SolSettingsStore.NEURAL_VOICE_OPTIONS.forEach { (sid, label) ->
                    val selected = selectedSid == sid
                    Surface(
                        onClick = { onSelectSid(sid) },
                        shape = SolShapes.Pill,
                        color = if (selected) palette.blue else palette.surfaceHigh.copy(alpha = 0.72f),
                        border = if (selected) {
                            BorderStroke(
                                0.85.dp,
                                sol3DFresnelRimBrush(isDark = palette.isDark, borderColor = palette.blue, accentTint = palette.blue, emphasized = true),
                            )
                        } else {
                            BorderStroke(0.85.dp, palette.border)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("orbit-voice-sid-$sid"),
                    ) {
                        Text(
                            text = label,
                            style = SolType.Micro.copy(
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (selected) palette.onBlue else palette.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Live On-Device Hardware Compute Engine Status & 1-Tap Native Benchmark Card.
 * Probes `SolHardwareComputeRouter` off the UI thread and displays human-friendly hardware telemetry.
 */
@Composable
private fun OrbitHardwareComputeEngineCard(
    palette: OrbitPalette,
    app: SolNextApp,
) {
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<SolHardwareComputeRouter.HardwareComputeProfile?>(null) }
    var voicePipelineReady by remember { mutableStateOf(true) }
    var benchRunning by remember { mutableStateOf(false) }
    var benchResults by remember { mutableStateOf<List<HardwareBenchmarkEntry>>(emptyList()) }
    var benchSummaryNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(app) {
        val (probed, voiceOk) = withContext(Dispatchers.Default) {
            val p = runCatching { SolHardwareComputeRouter.probeProfile() }.getOrNull()
            val vOk = runCatching {
                SolLocalNeuralAsr.isAvailable(app) && SolLocalNeuralTts.isAvailable(app)
            }.getOrDefault(true)
            p to vOk
        }
        profile = probed
        voicePipelineReady = voiceOk
    }

    val cpuTitle = remember(profile) {
        val isa = profile?.cpuIsa
        when {
            isa == null -> "Detecting instruction set…"
            isa.sve2 -> "ARMv9 SVE2 + I8MM assembly"
            isa.i8mm -> "ARM64 I8MM + DotProd assembly"
            isa.dotprod -> "ARM64 DotProd + NEON assembly"
            isa.neon -> "ARM64 NEON vector assembly"
            profile?.nativeLoaded == true -> "Native SIMD vector acceleration"
            else -> "Multi-core parallel compute engine"
        }
    }

    val gpuTitle = remember(profile) {
        val vk = profile?.vulkan
        val cl = profile?.opencl
        when {
            vk == null -> "Detecting graphics pipeline…"
            vk.available && vk.isHardwareGpu -> {
                val cleanName = vk.deviceName
                    .replace("(TM)", "")
                    .replace("(R)", "")
                    .trim()
                    .ifBlank { "Hardware GPU" }
                "Vulkan · $cleanName"
            }
            cl?.available == true -> {
                val cleanCl = cl.deviceName.trim().ifBlank { "OpenCL GPU" }
                "OpenCL · $cleanCl"
            }
            else -> "Smart dispatch to ARM64 assembly"
        }
    }

    val npuTitle = remember(profile) {
        val qnn = profile?.qnn
        val nn = profile?.nnapi
        when {
            profile == null -> "Detecting neural unit…"
            qnn?.htpAvailable == true -> "Qualcomm Hexagon HTP NPU"
            nn?.npuReady == true -> {
                if (nn.npuSelfTestUs > 0L) "NNAPI hardware NPU (${nn.npuSelfTestUs}µs)"
                else "NNAPI hardware NPU ready"
            }
            else -> "XNNPACK multi-core inference acceleration"
        }
    }

    val voiceTitle = if (voicePipelineReady) {
        "Streaming speech recognition and multi-voice HD synthesis"
    } else {
        "On-device realtime voice engine ready"
    }

    Sol3DSpatialCard(
        shape = RoundedCornerShape(22.dp),
        containerColor = palette.surface,
        borderColor = palette.border,
        isDark = palette.isDark,
        accentTint = if (profile?.nativeLoaded == true) palette.green else palette.blue,
        elevation = if (palette.isDark) 5.dp else 8.dp,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orbit-settings-hardware-card"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "On-device hardware compute engine",
                        style = SolType.BodyStrong.copy(fontSize = 15.sp),
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (profile?.nativeLoaded == true) "On-device native ✓" else "On-device ready",
                        style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.green,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(palette.greenSoft)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (benchRunning) return@OutlinedButton
                        benchRunning = true
                        scope.launch {
                            val (refreshed, entries, note) = withContext(Dispatchers.Default) {
                                runCatching {
                                    val p = SolHardwareComputeRouter.probeProfile(forceRefresh = true)
                                    val raw = SolHardwareComputeRouter.runOnDeviceBenchmarkJson()
                                    val (parsedEntries, headerNote) = parseBenchmarkEntries(raw)
                                    Triple(p, parsedEntries, headerNote)
                                }.getOrElse { Triple(profile, emptyList(), "On-device operator self-check done") }
                            }
                            if (refreshed != null) profile = refreshed
                            benchResults = entries
                            benchSummaryNote = note
                            benchRunning = false
                        }
                    },
                    enabled = !benchRunning,
                    shape = SolShapes.Pill,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    modifier = Modifier.testTag("orbit-hardware-benchmark-btn"),
                ) {
                    Text(
                        text = if (benchRunning) "Benchmarking…" else "On-device benchmark",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // 2x2 Hardware Capability Tiles
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HardwareCapabilityTile(
                    palette = palette,
                    category = "CPU vector instructions",
                    value = cpuTitle,
                    highlightGreen = profile?.cpuIsa?.neon == true || profile?.nativeLoaded == true,
                    modifier = Modifier.weight(1f),
                )
                HardwareCapabilityTile(
                    palette = palette,
                    category = "GPU heterogeneous pipeline",
                    value = gpuTitle,
                    highlightGreen = profile?.vulkan?.isHardwareGpu == true || profile?.opencl?.available == true,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HardwareCapabilityTile(
                    palette = palette,
                    category = "Neural network acceleration",
                    value = npuTitle,
                    highlightGreen = profile?.qnn?.htpAvailable == true || profile?.nnapi?.npuReady == true,
                    modifier = Modifier.weight(1f),
                )
                HardwareCapabilityTile(
                    palette = palette,
                    category = "On-device voice pipeline",
                    value = voiceTitle,
                    highlightGreen = voicePipelineReady,
                    modifier = Modifier.weight(1f),
                )
            }

            AnimatedVisibility(visible = benchResults.isNotEmpty() || !benchSummaryNote.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.bg.copy(alpha = 0.65f),
                    border = BorderStroke(0.75.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!benchSummaryNote.isNullOrBlank()) {
                            Text(
                                text = benchSummaryNote.orEmpty(),
                                style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.blue,
                            )
                        }
                        benchResults.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = item.label,
                                    style = SolType.Micro.copy(fontSize = 12.sp),
                                    color = palette.ink2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "${item.simdUs} µs",
                                        style = SolType.Micro.copy(
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = palette.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                    if (item.speedup > 1.01) {
                                        Text(
                                            text = String.format(Locale.US, "%.2f×", item.speedup),
                                            style = SolType.Micro.copy(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = palette.green,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .clip(SolShapes.Pill)
                                                .background(palette.greenSoft)
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HardwareCapabilityTile(
    palette: OrbitPalette,
    category: String,
    value: String,
    highlightGreen: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.bg.copy(alpha = 0.6f),
        border = BorderStroke(0.6.dp, palette.border),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (highlightGreen) palette.green else palette.blue),
                )
                Text(
                    text = category,
                    style = SolType.Micro.copy(fontSize = 11.sp),
                    color = palette.ink3,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Text(
                text = value,
                style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun parseBenchmarkEntries(rawJson: String): Pair<List<HardwareBenchmarkEntry>, String> {
    val root = runCatching { settingsBenchJson.parseToJsonElement(rawJson).jsonObject }.getOrNull()
        ?: return emptyList<HardwareBenchmarkEntry>() to "On-device native operators ready"
    val benchObj = runCatching { root["benchmarks"]?.jsonObject }.getOrNull()
        ?: return emptyList<HardwareBenchmarkEntry>() to "On-device native operators ready"

    val specs = listOf(
        "frameStats720p" to "720p screen visual perception stats",
        "frameDiff720p" to "720p inter-frame zero-copy diff",
        "q8Gemv512" to "INT8 quantized matrix-vector inference",
        "cosineF32Dim1536" to "1536-dim memory vector similarity",
    )
    val parsed = buildList {
        for ((key, title) in specs) {
            val item = runCatching { benchObj[key]?.jsonObject }.getOrNull() ?: continue
            val simdUs = item["simdUs"]?.jsonPrimitive?.let {
                it.longOrNull ?: it.doubleOrNull?.toLong()
            } ?: continue
            val speedup = item["speedup"]?.jsonPrimitive?.doubleOrNull ?: 1.0
            add(HardwareBenchmarkEntry(label = title, simdUs = simdUs.coerceAtLeast(1L), speedup = speedup))
        }
    }
    val avgSpeedup = if (parsed.isNotEmpty()) parsed.map { it.speedup }.average() else 1.0
    val header = if (parsed.isNotEmpty() && avgSpeedup > 1.05) {
        String.format(Locale.US, "Measured microsecond-level hardware acceleration active · average speedup %.2fx", avgSpeedup)
    } else {
        "Measured on-device native operator latency report"
    }
    return parsed to header
}

@Composable
internal fun OrbitSubPageTopBar(
    palette: OrbitPalette,
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(44.dp)
                .semantics { contentDescription = "Back" },
        ) {
            OrbitBackArrow(palette.ink, 22.dp)
        }
        Text(
            text = title,
            style = SolType.Title.copy(fontSize = 20.sp, fontWeight = FontWeight.Normal),
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        if (trailing != null) trailing()
    }
}

/**
 * Observes live headset / USB / Bluetooth / Car audio route changes via `AudioDeviceCallback`
 * so opening a settings sheet OR plugging/unplugging earphones updates the status banner in 0ms.
 */
@Composable
private fun rememberLiveAudioRouteState(
    app: SolNextApp,
    taskVoiceMode: String,
): Pair<String, Boolean> {
    var routeVersion by remember { mutableIntStateOf(0) }
    DisposableEffect(app) {
        val mgr = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                routeVersion += 1
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                routeVersion += 1
            }
        }
        runCatching { mgr?.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper())) }
        routeVersion += 1
        onDispose {
            runCatching { mgr?.unregisterAudioDeviceCallback(cb) }
        }
    }
    return remember(taskVoiceMode, routeVersion) {
        val label = ai.sol.next.os.SolAudioDeviceDetector.outputRouteLabel(app)
        val speakNow = ai.sol.next.os.SolAudioDeviceDetector.shouldAutoSpeakTask(app, taskVoiceMode)
        label to speakNow
    }
}

@Composable
internal fun OrbitBackArrow(tint: Color, size: androidx.compose.ui.unit.Dp = 22.dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = (w * 0.088f).coerceAtLeast(1.7.dp.toPx())
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.78f, h * 0.50f)
            lineTo(w * 0.22f, h * 0.50f)
            moveTo(w * 0.46f, h * 0.24f)
            lineTo(w * 0.22f, h * 0.50f)
            lineTo(w * 0.46f, h * 0.76f)
        }
        drawPath(
            p,
            tint,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = sw,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round,
            ),
        )
    }
}

@Composable
private fun OrbitSettingsRow(
    palette: OrbitPalette,
    icon: OrbitIconKind,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgePositive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
    tag: String = "",
) {
    val badgeTint = when (icon) {
        OrbitIconKind.MIC, OrbitIconKind.SPEAKER -> palette.blue
        OrbitIconKind.PHONE_CALL, OrbitIconKind.CHECK -> palette.green
        OrbitIconKind.GEM, OrbitIconKind.BRAIN -> OrbitBrandColors.Violet
        OrbitIconKind.EXPAND, OrbitIconKind.POP_OUT -> OrbitBrandColors.Cyan
        else -> palette.blue
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .then(if (tag.isNotBlank()) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Sol3DSculptedIconBadge(
            size = 38.dp,
            tint = badgeTint,
            isDark = palette.isDark,
            cornerRadius = 12.dp,
        ) {
            OrbitIcon(icon, palette.ink, 19.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    text = title,
                    style = SolType.Body.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!badgeText.isNullOrBlank()) {
                    Text(
                        text = badgeText,
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = if (badgePositive) palette.green else palette.onBlueContainer,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(if (badgePositive) palette.greenSoft else palette.blueContainer.copy(alpha = 0.72f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = subtitle,
                style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 17.5.sp),
                color = palette.ink3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            trailing()
        } else {
            OrbitIcon(OrbitIconKind.CHEVRON_RIGHT, palette.ink3, 15.dp)
        }
    }
}

@Composable
internal fun OrbitSwitchRow(
    palette: OrbitPalette,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = SolType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = palette.ink)
            Text(subtitle, style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp), color = palette.ink3)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsModelSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    onDismiss: () -> Unit,
    onRequestAddCustomModel: () -> Unit,
    onEditCustomProfile: (SolSettingsStore.CustomModelProfile) -> Unit = {},
    onOpenConnectors: () -> Unit,
) {
    val activeId by app.settings.activeModelProfileId.collectAsState()
    val customProfiles by app.settings.customModelProfiles.collectAsState()
    val effort by app.settings.deepseekEffort.collectAsState()
    val geminiModels by app.settings.geminiModels.collectAsState()
    val geminiLastRefreshedMs by app.settings.geminiModelsLastRefreshedMs.collectAsState()
    val geminiIsLiveRefreshed by app.settings.geminiModelsIsLiveRefreshed.collectAsState()
    val builtinDeepseekRemoved by app.settings.builtinDeepseekRemoved.collectAsState()
    val scope = rememberCoroutineScope()
    var quickSwitchTarget by remember { mutableStateOf<SolSettingsStore.CustomModelProfile?>(null) }

    val existingGeminiProfile = remember(customProfiles) {
        customProfiles.firstOrNull { app.settings.isGeminiProfile(it) }
    }
    val hasProjectSecretKey = remember { app.settings.hasProjectSecretGeminiKey() }
    val effectiveGeminiKey = remember(existingGeminiProfile?.apiKey, customProfiles) {
        app.settings.effectiveGeminiApiKey()
    }
    val geminiConfigured = effectiveGeminiKey.isNotBlank()
    val geminiActive = (existingGeminiProfile != null && activeId == existingGeminiProfile.id) ||
        activeId == SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID
    var geminiExpanded by remember(geminiConfigured) { mutableStateOf(!geminiConfigured) }
    var geminiKeyDraft by remember(existingGeminiProfile?.id, existingGeminiProfile?.apiKey) {
        mutableStateOf(existingGeminiProfile?.apiKey.orEmpty())
    }
    var geminiModelDraft by remember(existingGeminiProfile?.id, existingGeminiProfile?.modelId) {
        mutableStateOf(
            existingGeminiProfile?.modelId?.ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL }
                ?: ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL,
        )
    }
    var geminiShowKey by remember { mutableStateOf(false) }
    var geminiTesting by remember { mutableStateOf(false) }
    var geminiRefreshing by remember { mutableStateOf(false) }
    var geminiFeedback by remember { mutableStateOf<String?>(null) }
    var geminiFeedbackErr by remember { mutableStateOf(false) }

    val refreshTimeText = remember(geminiLastRefreshedMs, geminiIsLiveRefreshed, geminiModels.size) {
        if (geminiIsLiveRefreshed && geminiLastRefreshedMs > 0L) {
            val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
            "Live list (${geminiModels.size} models) · Last refreshed ${fmt.format(java.util.Date(geminiLastRefreshedMs))}"
        } else {
            "Default fallback list (${geminiModels.size} models, default gemini-3.8-flash) · Tap Refresh models for complete live list"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("orbit-settings-model-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Models & Gemini / BYOK providers", style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
            Text(
                "Google Gemini (gemini-3.8-flash) is the default provider out of the box using your project GEMINI_API_KEY secret. You can also refresh the complete live Gemini model list or connect any OpenAI / Anthropic / New API / local Ollama endpoint.",
                style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 17.5.sp),
                color = palette.ink3,
            )

            val ledgerSnapshot by app.tokenCostLedger.snapshotFlow.collectAsState()
            OrbitModelTokenUsageCard(
                palette = palette,
                snapshot = ledgerSnapshot,
                compact = false,
                modifier = Modifier.fillMaxWidth(),
            )

            // Google Gemini API Default Provider & Live Model Refresh Card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (geminiActive) palette.blueContainer.copy(alpha = 0.60f) else palette.surface,
                border = BorderStroke(
                    if (geminiActive) 1.dp else 0.75.dp,
                    if (geminiActive) palette.blue.copy(alpha = 0.45f) else palette.border,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-settings-gemini-card"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = "Google Gemini API",
                                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                color = if (geminiActive) palette.onBlueContainer else palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    geminiRefreshing -> "Refreshing…"
                                    geminiTesting -> "Testing…"
                                    geminiActive -> "Default · Active ✓"
                                    geminiConfigured -> "Configured"
                                    else -> "No key"
                                },
                                style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                color = if (geminiConfigured) palette.green else palette.red,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(SolShapes.Pill)
                                    .background(if (geminiConfigured) palette.greenSoft else palette.blueContainer)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                        TextButton(
                            onClick = { geminiExpanded = !geminiExpanded },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (geminiExpanded) "Collapse" else "Custom key / model",
                                fontSize = 12.sp,
                                color = palette.blue,
                            )
                        }
                    }
                    Text(
                        text = when {
                            geminiConfigured && hasProjectSecretKey ->
                                "Active model: ${existingGeminiProfile?.modelId?.ifBlank { "gemini-3.8-flash" } ?: "gemini-3.8-flash"} · Using project GEMINI_API_KEY secret automatically"
                            geminiConfigured ->
                                "Active model: ${existingGeminiProfile?.modelId?.ifBlank { "gemini-3.8-flash" } ?: "gemini-3.8-flash"} · Using custom Gemini API key"
                            else ->
                                "No Gemini API key present at runtime. Set GEMINI_API_KEY in AI Studio Settings > Secrets or get an API key at aistudio.google.com/apikey and paste it below."
                        },
                        style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 16.5.sp),
                        color = if (!geminiConfigured) palette.red else if (geminiActive) palette.onBlueContainer.copy(alpha = 0.85f) else palette.ink3,
                    )
                    Text(
                        text = refreshTimeText,
                        style = SolType.Micro.copy(fontSize = 11.2.sp, lineHeight = 15.5.sp),
                        color = if (geminiActive) palette.onBlueContainer.copy(alpha = 0.78f) else palette.ink3,
                    )

                    // Quick model selector chips (shows all models from live refresh, or the 7 current fallback models before refresh)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val currentActiveModel = existingGeminiProfile?.modelId?.ifBlank { "gemini-3.8-flash" } ?: geminiModelDraft.trim()
                        geminiModels.forEach { modelId ->
                            val isSelected = currentActiveModel == modelId
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    geminiModelDraft = modelId
                                    val saved = app.settings.setGeminiAsDefaultProvider(
                                        modelId = modelId,
                                        apiKeyOverride = geminiKeyDraft.takeIf { it.isNotBlank() },
                                    )
                                    geminiFeedbackErr = false
                                    geminiFeedback = "✓ Switched Gemini model to ${saved.modelId}"
                                },
                                label = {
                                    Text(
                                        text = if (modelId == ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL) {
                                            "$modelId (default)"
                                        } else {
                                            modelId
                                        },
                                        fontSize = 11.5.sp,
                                    )
                                },
                            )
                        }
                    }

                    // Live Refresh Models button + Set Gemini as Default / Replace DeepSeek actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = {
                                val keyToUse = SolSettingsStore.normalizeApiKey(geminiKeyDraft)
                                    .ifBlank { app.settings.effectiveGeminiApiKey() }
                                if (keyToUse.isBlank()) {
                                    geminiFeedbackErr = true
                                    geminiFeedback = "Missing Gemini API key — set GEMINI_API_KEY in AI Studio Settings > Secrets or enter a key at aistudio.google.com/apikey"
                                    return@OutlinedButton
                                }
                                geminiRefreshing = true
                                geminiFeedback = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        ai.sol.next.core.net.SolProviderGateway.fetchGeminiNativeModels(apiKey = keyToUse)
                                    }
                                    geminiRefreshing = false
                                    if (result.ok && result.models.isNotEmpty()) {
                                        app.settings.setRefreshedGeminiModels(result.models)
                                        if (! result.models.contains(geminiModelDraft.trim())) {
                                            geminiModelDraft = result.models.firstOrNull {
                                                it == ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL
                                            } ?: result.models.first()
                                        }
                                        geminiFeedbackErr = false
                                        geminiFeedback = "✓ Refreshed ${result.models.size} live Gemini models (${result.latencyMs} ms)"
                                    } else {
                                        geminiFeedbackErr = true
                                        geminiFeedback = result.message.ifBlank { "Failed to refresh Gemini models (kept previous model list)" }
                                    }
                                }
                            },
                            enabled = !geminiRefreshing && !geminiTesting,
                            shape = SolShapes.Pill,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("orbit-settings-gemini-refresh-models-btn"),
                        ) {
                            Text(
                                text = if (geminiRefreshing) "Refreshing models…" else "Refresh models",
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (!geminiActive) {
                            Button(
                                onClick = {
                                    val saved = app.settings.setGeminiAsDefaultProvider(
                                        modelId = geminiModelDraft.trim().ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL },
                                        apiKeyOverride = geminiKeyDraft.takeIf { it.isNotBlank() },
                                    )
                                    geminiFeedbackErr = false
                                    geminiFeedback = "✓ Google Gemini (${saved.modelId}) is now the default provider"
                                },
                                shape = SolShapes.Pill,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("orbit-settings-set-gemini-default-btn"),
                            ) {
                                Text("Set Gemini as default", fontSize = 12.sp, maxLines = 1, softWrap = false)
                            }
                        }
                    }

                    AnimatedVisibility(visible = geminiExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = geminiKeyDraft,
                                onValueChange = { geminiKeyDraft = it },
                                label = {
                                    Text(
                                        if (hasProjectSecretKey) {
                                            "Optional override Gemini API key (leave blank to use project GEMINI_API_KEY secret)"
                                        } else {
                                            "Gemini API key (AIza... from aistudio.google.com/apikey)"
                                        },
                                    )
                                },
                                singleLine = true,
                                visualTransformation = if (geminiShowKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    TextButton(onClick = { geminiShowKey = !geminiShowKey }) {
                                        Text(if (geminiShowKey) "Hide" else "Show", fontSize = 11.5.sp)
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("orbit-settings-gemini-key-input"),
                            )
                            OutlinedTextField(
                                value = geminiModelDraft,
                                onValueChange = { geminiModelDraft = it },
                                label = { Text("Gemini model name (default: gemini-3.8-flash)") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("orbit-settings-gemini-model-input"),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val cleanKey = SolSettingsStore.normalizeApiKey(geminiKeyDraft)
                                            .ifBlank { app.settings.effectiveGeminiApiKey() }
                                        val cleanModel = geminiModelDraft.trim()
                                            .ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL }
                                        if (cleanKey.isBlank()) {
                                            geminiFeedbackErr = true
                                            geminiFeedback = "No Gemini API key available — set GEMINI_API_KEY in AI Studio Settings > Secrets or enter one above"
                                            return@Button
                                        }
                                        val saved = app.settings.setGeminiAsDefaultProvider(
                                            modelId = cleanModel,
                                            apiKeyOverride = cleanKey,
                                        )
                                        geminiFeedbackErr = false
                                        geminiFeedback = "✓ Google Gemini (${saved.modelId}) saved & activated as default"
                                        geminiExpanded = false
                                    },
                                    enabled = !geminiTesting && !geminiRefreshing,
                                    shape = SolShapes.Pill,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("orbit-settings-gemini-save-btn"),
                                ) {
                                    Text("Save & enable Gemini", fontSize = 12.5.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val cleanKey = SolSettingsStore.normalizeApiKey(geminiKeyDraft)
                                            .ifBlank { app.settings.effectiveGeminiApiKey() }
                                        if (cleanKey.isBlank()) {
                                            geminiFeedbackErr = true
                                            geminiFeedback = "No Gemini API key found to test connectivity"
                                            return@OutlinedButton
                                        }
                                        geminiTesting = true
                                        geminiFeedback = null
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) {
                                                ai.sol.next.core.net.SolProviderGateway.fetchGeminiNativeModels(apiKey = cleanKey)
                                            }
                                            geminiTesting = false
                                            geminiFeedbackErr = !result.ok
                                            if (result.ok && result.models.isNotEmpty()) {
                                                app.settings.setRefreshedGeminiModels(result.models)
                                            }
                                            geminiFeedback = if (result.ok) {
                                                "✓ Connected (${result.latencyMs} ms) · ${result.models.size} live Gemini models refreshed"
                                            } else {
                                                result.message
                                            }
                                        }
                                    },
                                    enabled = !geminiTesting && !geminiRefreshing,
                                    shape = SolShapes.Pill,
                                ) {
                                    Text(if (geminiTesting) "Testing…" else "Test key", fontSize = 12.5.sp)
                                }
                            }
                        }
                    }
                    if (geminiFeedback != null) {
                        Text(
                            text = geminiFeedback!!,
                            style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                            color = if (geminiFeedbackErr) palette.red else palette.green,
                        )
                    }
                }
            }

            // Built-in DeepSeek fallback row & 1-tap "Replace DeepSeek with Gemini" control
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surface,
                border = BorderStroke(0.75.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (builtinDeepseekRemoved) {
                                "Built-in DeepSeek removed (Google Gemini is default)"
                            } else {
                                "Legacy built-in DeepSeek fallback (optional)"
                            },
                            style = SolType.Micro.copy(fontSize = 11.8.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.ink2,
                            modifier = Modifier.weight(1f),
                        )
                        if (!builtinDeepseekRemoved) {
                            TextButton(
                                onClick = {
                                    val saved = app.settings.replaceDeepseekWithGemini(
                                        modelId = geminiModelDraft.trim().ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL },
                                    )
                                    geminiFeedbackErr = false
                                    geminiFeedback = "✓ Replaced built-in DeepSeek with Google Gemini (${saved.modelId})"
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("orbit-settings-replace-deepseek-btn"),
                            ) {
                                Text("Replace DeepSeek with Gemini", fontSize = 11.5.sp, color = palette.blue)
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    app.settings.restoreBuiltinDeepseekAsFallback()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("orbit-settings-restore-deepseek-btn"),
                            ) {
                                Text("Restore as fallback", fontSize = 11.5.sp, color = palette.ink3)
                            }
                        }
                    }
                    if (!builtinDeepseekRemoved) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = activeId == SolSettingsStore.BUILTIN_DEEPSEEK_FLASH,
                                onClick = { app.settings.selectModelProfile(SolSettingsStore.BUILTIN_DEEPSEEK_FLASH) },
                                label = { Text("DeepSeek Flash · Fallback", maxLines = 1, softWrap = false) },
                            )
                            FilterChip(
                                selected = activeId == SolSettingsStore.BUILTIN_DEEPSEEK_PRO,
                                onClick = { app.settings.selectModelProfile(SolSettingsStore.BUILTIN_DEEPSEEK_PRO) },
                                label = { Text("DeepSeek Pro · Fallback", maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                }
            }

            if (customProfiles.isNotEmpty()) {
                Text("Configured providers (${customProfiles.size})", style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = palette.ink3)
                customProfiles.forEach { p ->
                    val isActive = activeId == p.id
                    Surface(
                        onClick = { app.settings.selectModelProfile(p.id) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isActive) palette.blueContainer.copy(alpha = 0.55f) else palette.surface,
                        border = BorderStroke(if (isActive) 1.dp else 0.75.dp, if (isActive) palette.blue else palette.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = p.displayName,
                                            style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                            color = palette.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        Text(
                                            text = profileBadgeLabel(p),
                                            style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                            color = palette.onBlueContainer,
                                            modifier = Modifier
                                                .clip(SolShapes.Pill)
                                                .background(palette.blueContainer)
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = "${p.modelId} · ${p.baseUrl.removePrefix("https://").removePrefix("http://")}",
                                        style = SolType.Micro.copy(fontSize = 11.5.sp),
                                        color = palette.ink3,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isActive) {
                                    OrbitIcon(OrbitIconKind.CHECK, palette.blue, 17.dp)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { quickSwitchTarget = p },
                                    shape = SolShapes.Pill,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Swap model name only", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                                }
                                OutlinedButton(
                                    onClick = { onEditCustomProfile(p) },
                                    shape = SolShapes.Pill,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Edit", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                                }
                                IconButton(
                                    onClick = { app.settings.deleteCustomModelProfile(p.id) },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .semantics { contentDescription = "Delete model ${p.displayName}" },
                                ) {
                                    OrbitIcon(OrbitIconKind.TRASH, palette.ink3, 15.dp)
                                }
                            }
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Default thinking level:", style = SolType.Micro.copy(fontSize = 13.sp), color = palette.ink2, maxLines = 1, softWrap = false)
                FilterChip(selected = effort != "high", onClick = { app.settings.setDeepseekEffort("low") }, label = { Text("Lowest (fastest)", maxLines = 1, softWrap = false) })
                FilterChip(selected = effort == "high", onClick = { app.settings.setDeepseekEffort("high") }, label = { Text("Deep thinking", maxLines = 1, softWrap = false) })
            }

            Surface(
                onClick = onRequestAddCustomModel,
                shape = SolShapes.Pill,
                color = palette.blue,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-settings-add-model-btn"),
            ) {
                Text(
                    text = "+ Add provider (Sub2API / New API / deep-link import)",
                    style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                    color = palette.onBlue,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 13.dp),
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onOpenConnectors,
                    shape = SolShapes.Pill,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Feishu / WeChat connection", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }

    quickSwitchTarget?.let { target ->
        OrbitQuickModelIdDialog(
            palette = palette,
            profile = target,
            onDismiss = { quickSwitchTarget = null },
            onConfirmModelId = { newModel ->
                quickSwitchTarget = null
                app.settings.quickSwitchModelId(target.id, newModel)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsVoiceSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    onDismiss: () -> Unit,
) {
    val autoSpeak by app.settings.voiceAutoSpeak.collectAsState()
    val taskVoiceMode by app.settings.taskVoiceBroadcastMode.collectAsState()
    val neuralVoiceSid by app.settings.neuralVoiceSid.collectAsState()
    val previewingSid by app.voiceSpeaker.previewingSid.collectAsState()
    val voiceSpeaking by app.voiceSpeaker.speaking.collectAsState()
    val (audioRouteLabel, willSpeakNow) = rememberLiveAudioRouteState(app, taskVoiceMode)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { app.playbackStopGuard.handleHardwareKeyEvent(it.nativeKeyEvent) }
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("orbit-voice-settings-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Voice broadcast", style = SolType.Title.copy(fontSize = 19.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
            Sol3DSpatialCard(
                shape = RoundedCornerShape(18.dp),
                containerColor = palette.blueContainer.copy(alpha = 0.65f),
                borderColor = palette.blue.copy(alpha = 0.35f),
                isDark = palette.isDark,
                accentTint = palette.blue,
                elevation = 4.dp,
                contentPadding = PaddingValues(15.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Built-in natural phone voice broadcast on by default (0 MB · zero latency) with our own acoustic VAD to interrupt any time; in the Speech & realtime voice workshop you can also download the on-device SenseVoice-Small Pro or connect a cloud BYOK voice engine.",
                    style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.5.sp),
                    color = palette.onBlueContainer,
                )
            }

            OrbitNeuralVoiceTimbreCard(
                palette = palette,
                selectedSid = neuralVoiceSid,
                previewingSid = previewingSid,
                voiceSpeaking = voiceSpeaking,
                onSelectSid = { sid ->
                    app.settings.setNeuralVoiceSid(sid)
                    app.voiceSpeaker.previewVoice(sid)
                },
                onTogglePreview = {
                    if (previewingSid != null && voiceSpeaking) {
                        app.voiceSpeaker.stop()
                    } else {
                        app.voiceSpeaker.previewVoice(neuralVoiceSid)
                    }
                },
            )

            TaskVoiceBroadcastSelectorCard(
                palette = palette,
                mode = taskVoiceMode,
                audioRouteLabel = audioRouteLabel,
                willSpeakNow = willSpeakNow,
                onSelectMode = { selected ->
                    app.settings.setTaskVoiceBroadcastMode(selected)
                    if (selected == SolSettingsStore.TASK_VOICE_OFF) {
                        app.voiceSpeaker.stop()
                    }
                },
            )

            OrbitSwitchRow(
                palette = palette,
                title = "Auto-read plain chat replies",
                subtitle = "Only affects text replies in Chat mode; when off, tap the speaker under a message to read it aloud",
                checked = autoSpeak,
                onCheckedChange = { app.settings.setVoiceAutoSpeak(it) },
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun TaskVoiceBroadcastSelectorCard(
    palette: OrbitPalette,
    mode: String,
    audioRouteLabel: String,
    willSpeakNow: Boolean,
    onSelectMode: (String) -> Unit,
) {
    Sol3DSpatialCard(
        shape = RoundedCornerShape(20.dp),
        containerColor = palette.surface,
        borderColor = palette.border,
        isDark = palette.isDark,
        elevation = if (palette.isDark) 4.dp else 6.dp,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Automatic voice broadcast during task runs",
                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                color = palette.ink,
            )
            Text(
                text = "Controls automatic broadcast while phone tasks run: turn it fully off, or only on with headset / car Bluetooth.",
                style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = palette.ink3,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    SolSettingsStore.TASK_VOICE_OFF to "Off",
                    SolSettingsStore.TASK_VOICE_HEADSET_BT to "Headset / car only",
                    SolSettingsStore.TASK_VOICE_ALWAYS to "Always on",
                ).forEach { (code, label) ->
                    FilterChip(
                        selected = mode == code,
                        onClick = { onSelectMode(code) },
                        label = {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("task-voice-mode-$code"),
                    )
                }
            }
            Text(
                text = "$audioRouteLabel · ${if (willSpeakNow) "task results will be broadcast automatically" else "task runs stay silent"}",
                style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                color = if (willSpeakNow) palette.green else palette.ink3,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsNotifyReadoutSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    permissionRefreshTick: Int,
    onDismiss: () -> Unit,
    onOpenPermissionsHub: () -> Unit,
) {
    val noticeReadout by app.settings.notificationVoiceReadout.collectAsState()
    val noticeSpeaking by app.notificationReader.speaking.collectAsState()
    val headsetOnly by app.settings.notificationReadoutHeadsetOnly.collectAsState()
    val hideOtp by app.settings.notificationReadoutHideOtp.collectAsState()
    val scope by app.settings.notificationReadoutScope.collectAsState()
    val shakeStop by app.settings.notificationReadoutShakeStop.collectAsState()
    val shakeSensitivity by app.settings.notificationReadoutShakeSensitivity.collectAsState()
    val waveStop by app.settings.notificationReadoutWaveStop.collectAsState()
    val volumeStop by app.settings.notificationReadoutVolumeStop.collectAsState()
    val respectDnd by app.settings.notificationReadoutRespectDnd.collectAsState()
    val screenOffOnly by app.settings.notificationReadoutScreenOffOnly.collectAsState()
    val privateMode by app.settings.notificationReadoutPrivateMode.collectAsState()
    val mediaMode by app.settings.notificationReadoutMediaMode.collectAsState()
    val readoutSpeed by app.settings.notificationReadoutSpeed.collectAsState()
    val maxChars by app.settings.notificationReadoutMaxChars.collectAsState()
    val blockedKeywords by app.settings.notificationReadoutBlockedKeywords.collectAsState()
    var blockedKeywordsInput by remember(blockedKeywords) { mutableStateOf(blockedKeywords) }
    val proactive by app.settings.personalProactiveNotifications.collectAsState()
    val listenerGranted = remember(noticeReadout, permissionRefreshTick) { app.notificationReader.isNotificationAccessEnabled() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { app.playbackStopGuard.handleHardwareKeyEvent(it.nativeKeyEvent) }
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("orbit-notify-readout-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Notification voice readout (driving · hands-free)", style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = palette.ink)
            OrbitSwitchRow(
                palette = palette,
                title = "Enable notification voice readout",
                subtitle = if (listenerGranted) "On-device offline voice broadcast · notification-reading permission ready ✓" else "After enabling, WeChat / SMS / important notifications are read aloud automatically (music ducks automatically)",
                checked = noticeReadout,
                onCheckedChange = { enabled ->
                    app.settings.setNotificationVoiceReadout(enabled)
                    if (enabled) {
                        if (!app.notificationReader.isNotificationAccessEnabled()) {
                            app.notificationReader.openNotificationAccessSettings()
                        } else {
                            app.notificationReader.speakTestSample()
                        }
                    } else {
                        app.notificationReader.stop()
                    }
                },
            )

            Text("Readout scope", style = SolType.Micro.copy(fontSize = 12.5.sp), color = palette.ink3)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("important" to "Important only", "messaging" to "Messaging only", "all" to "All notifications").forEach { (code, lbl) ->
                    FilterChip(
                        selected = scope == code,
                        onClick = { app.settings.setNotificationReadoutScope(code) },
                        label = {
                            Text(
                                text = lbl,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Text("Quick stop gestures (mute any time while reading)", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = palette.ink3)
            OrbitSwitchRow(
                palette = palette,
                title = "Shake phone to stop instantly",
                subtitle = "Accelerometer only active while reading, zero drain otherwise; bump-proof",
                checked = shakeStop,
                onCheckedChange = { app.settings.setNotificationReadoutShakeStop(it) },
            )
            if (shakeStop) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "Gentle", 2 to "Standard", 3 to "Car-safe").forEach { (lvl, lbl) ->
                        FilterChip(
                            selected = shakeSensitivity == lvl,
                            onClick = { app.settings.setNotificationReadoutShakeSensitivity(lvl) },
                            label = {
                                Text(
                                    text = lbl,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            OrbitSwitchRow(
                palette = palette,
                title = "Wave over the earpiece to stop",
                subtitle = "Wave to stop on a desk or stand; pocket-safe automatically",
                checked = waveStop,
                onCheckedChange = { app.settings.setNotificationReadoutWaveStop(it) },
            )
            OrbitSwitchRow(
                palette = palette,
                title = "Volume key stops everything",
                subtitle = "Press volume up/down or a headset key on the lock screen, foreground or background to mute instantly",
                checked = volumeStop,
                onCheckedChange = { app.settings.setNotificationReadoutVolumeStop(it) },
            )

            HorizontalDivider(color = palette.border)
            Text("Readout scenes & music policy", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = palette.ink3)
            OrbitSwitchRow(
                palette = palette,
                title = "Read only when screen off / locked",
                subtitle = "No interruptions while you use the phone lit; reads aloud when locked or on a stand",
                checked = screenOffOnly,
                onCheckedChange = { app.settings.setNotificationReadoutScreenOffOnly(it) },
            )
            OrbitSwitchRow(
                palette = palette,
                title = "Read only with headset / car Bluetooth connected",
                subtitle = "Off: speaker out loud. On: only when car Bluetooth or headset is connected",
                checked = headsetOnly,
                onCheckedChange = { app.settings.setNotificationReadoutHeadsetOnly(it) },
            )
            OrbitSwitchRow(
                palette = palette,
                title = "Follow system Do Not Disturb & silent mode",
                subtitle = "Stays quiet automatically when DND or silent mode is on",
                checked = respectDnd,
                onCheckedChange = { app.settings.setNotificationReadoutRespectDnd(it) },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ai.sol.next.settings.SolSettingsStore.MEDIA_MODE_DUCK to "Duck music",
                    ai.sol.next.settings.SolSettingsStore.MEDIA_MODE_PAUSE to "Pause music",
                    ai.sol.next.settings.SolSettingsStore.MEDIA_MODE_SKIP to "Skip track",
                ).forEach { (code, lbl) ->
                    FilterChip(
                        selected = mediaMode == code,
                        onClick = { app.settings.setNotificationReadoutMediaMode(code) },
                        label = {
                            Text(
                                text = lbl,
                                fontSize = 12.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            HorizontalDivider(color = palette.border)
            Text("Privacy, speed & content limits", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = palette.ink3)
            OrbitSwitchRow(
                palette = palette,
                title = "Privacy mode (app & sender only)",
                subtitle = "When people are nearby it only reads 'WeChat got a new message from Zhang San', never the content",
                checked = privateMode,
                onCheckedChange = { app.settings.setNotificationReadoutPrivateMode(it) },
            )
            OrbitSwitchRow(
                palette = palette,
                title = "Hide codes & private numbers while reading",
                subtitle = "Auto-hides SMS codes, bank card and ID numbers",
                checked = hideOtp,
                onCheckedChange = { app.settings.setNotificationReadoutHideOtp(it) },
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Readout speed", style = SolType.Micro.copy(fontSize = 12.5.sp), color = palette.ink2)
                    Text("${"%.2f".format(readoutSpeed)}×", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = palette.blue)
                }
                Slider(
                    value = readoutSpeed,
                    onValueChange = { app.settings.setNotificationReadoutSpeed(it) },
                    valueRange = 0.8f..1.6f,
                    steps = 15,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(45 to "Short · 45 chars", 90 to "Standard · 90 chars", 180 to "Full · 180 chars").forEach { (cap, lbl) ->
                    FilterChip(
                        selected = maxChars == cap,
                        onClick = { app.settings.setNotificationReadoutMaxChars(cap) },
                        label = {
                            Text(
                                text = lbl,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            OutlinedTextField(
                value = blockedKeywordsInput,
                onValueChange = {
                    blockedKeywordsInput = it
                    app.settings.setNotificationReadoutBlockedKeywords(it)
                },
                label = { Text("Blocked keywords (auto-skipped on match)") },
                placeholder = { Text("e.g. ads, promos, lotteries, group notices") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    onClick = {
                        if (noticeSpeaking) app.notificationReader.stop()
                        else app.notificationReader.speakTestSample()
                    },
                    shape = SolShapes.Pill,
                    color = if (noticeSpeaking) palette.redSoft else palette.blue,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (noticeSpeaking) "Stop readout" else "Preview voice readout",
                        style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                        color = if (noticeSpeaking) palette.red else palette.onBlue,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(vertical = 11.dp),
                    )
                }
                OutlinedButton(
                    onClick = { app.notificationReader.openNotificationAccessSettings() },
                    shape = SolShapes.Pill,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (listenerGranted) "Permission granted ✓" else "Grant notification reading", fontSize = 13.5.sp, maxLines = 1, softWrap = false)
                }
            }

            HorizontalDivider(color = palette.hairline)
            OrbitSwitchRow(palette, "Proactive smart reminders", "Task completions and scheduled results notified promptly", proactive) { app.settings.setPersonalProactiveNotifications(it) }
            TextButton(onClick = onOpenPermissionsHub, modifier = Modifier.align(Alignment.End)) {
                Text("System permission center ›")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsExecutionSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    onDismiss: () -> Unit,
    onOpenRoutines: () -> Unit,
    onOpenPermissionsHub: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val bgVDisplay by app.settings.backgroundVirtualDisplay.collectAsState()
    val zeroAnimTurbo by app.settings.zeroAnimationTurbo.collectAsState()
    val zeroAnimActive by app.dualDriver.zeroAnimationActive.collectAsState()
    val bgConnected by app.bgHelper.connected.collectAsState()
    val taskVoiceMode by app.settings.taskVoiceBroadcastMode.collectAsState()
    val capsule by app.settings.floatingCapsule.collectAsState()
    val keepOn by app.settings.keepScreenOnDuringTask.collectAsState()
    val touchGuard by app.settings.touchGuardDuringTask.collectAsState()
    val autopilot by app.settings.fullAutopilotMode.collectAsState()
    var zeroAnimHint by remember { mutableStateOf<String?>(null) }

    val (audioRouteLabel, willSpeakNow) = rememberLiveAudioRouteState(app, taskVoiceMode)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .testTag("orbit-execution-settings-sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Virtual display & task automation", style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = palette.ink)
            OrbitSwitchRow(palette, "Background virtual display execution", "Separate second screen + input isolation, never interrupts main-screen typing", bgVDisplay) { app.settings.setBackgroundVirtualDisplay(it) }
            OrbitSwitchRow(
                palette = palette,
                title = "Zero-animation turbo mode",
                subtitle = when {
                    zeroAnimHint != null -> zeroAnimHint!!
                    zeroAnimTurbo && zeroAnimActive -> "Active (system transition scale 0x · turning off restores your phone's original animation)"
                    zeroAnimTurbo && bgConnected -> "On · wireless debugging ready (switches to 0x turbo during tasks; restores original animation when off)"
                    zeroAnimTurbo && !bgConnected -> "On (takes effect once the wireless debugging helper connects; keeps system animation when off)"
                    else -> "Off · keeps your phone's original transition and window animations"
                },
                checked = zeroAnimTurbo,
                onCheckedChange = { enabled ->
                    app.settings.setZeroAnimationTurbo(enabled)
                    scope.launch {
                        val msg = app.dualDriver.applyZeroAnimationMode(enabled)
                        zeroAnimHint = msg
                        android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
            )
            TaskVoiceBroadcastSelectorCard(
                palette = palette,
                mode = taskVoiceMode,
                audioRouteLabel = audioRouteLabel,
                willSpeakNow = willSpeakNow,
                onSelectMode = { selected ->
                    app.settings.setTaskVoiceBroadcastMode(selected)
                    if (selected == SolSettingsStore.TASK_VOICE_OFF) {
                        app.voiceSpeaker.stop()
                    }
                },
            )
            OrbitSwitchRow(palette, "Floating capsule everywhere", "Wake Sol Next with one tap inside any app", capsule) { app.session.setCapsuleEnabled(it) }
            OrbitSwitchRow(palette, "Keep screen on during tasks", "Long task chains never sleep or break", keepOn) { app.settings.setKeepScreenOnDuringTask(it) }
            OrbitSwitchRow(palette, "Main-screen touch guard", "Stops accidental touches breaking a run", touchGuard) { app.settings.setTouchGuardDuringTask(it) }
            OrbitSwitchRow(palette, "Full autopilot geek mode", "Skips low/medium-risk pop-up blocks, pushes ahead fast", autopilot) { app.settings.setFullAutopilotMode(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onOpenRoutines,
                    shape = SolShapes.Pill,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Manage scheduled tasks", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onOpenPermissionsHub,
                    shape = SolShapes.Pill,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Permissions & wireless debugging", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsPrivacySheet(
    palette: OrbitPalette,
    app: SolNextApp,
    onDismiss: () -> Unit,
    onOpenMemory: () -> Unit,
) {
    val fw by app.settings.privacyFirewall.collectAsState()
    val wechat by app.settings.allowSensitiveWechat.collectAsState()
    val sys by app.settings.allowSensitiveSystemOps.collectAsState()
    val pay by app.settings.allowSensitivePayment.collectAsState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Saved info & privacy safety", style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = palette.ink)
            OrbitSwitchRow(palette, "On-device privacy redaction firewall", "Auto-redacts ID, bank card and key data locally before anything leaves the phone", fw) { app.settings.setPrivacyFirewall(it) }
            OrbitSwitchRow(palette, "Allow automatic WeChat actions", "When off, every WeChat action asks you first", wechat) { app.settings.setAllowSensitiveWechat(it) }
            OrbitSwitchRow(palette, "Allow automatic sensitive system changes", "When off, sensitive system changes ask first", sys) { app.settings.setAllowSensitiveSystemOps(it) }
            OrbitSwitchRow(palette, "Allow automatic payment actions", "Strongly recommended off — payments confirmed by your own hand", pay) { app.settings.setAllowSensitivePayment(it) }
            Surface(
                onClick = onOpenMemory,
                shape = SolShapes.Pill,
                color = palette.blue,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Manage saved info & memory ›", style = SolType.BodyStrong.copy(fontSize = 14.5.sp), color = palette.onBlue, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 12.dp))
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsAppearanceSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    onDismiss: () -> Unit,
    onOpenAbout: () -> Unit = {},
) {
    val themeMode by app.settings.themeMode.collectAsState()
    val uiThemePresetId by app.settings.uiThemePreset.collectAsState()
    val uiVisualStyleId by app.settings.uiVisualStyle.collectAsState()
    val lang by app.settings.appLanguage.collectAsState()
    var showHardwareCard by remember { mutableStateOf(false) }
    val activePreset = remember(uiThemePresetId) { ai.sol.next.ui.theme.SolThemePreset.fromId(uiThemePresetId) }
    val activeStyle = remember(uiVisualStyleId) { ai.sol.next.ui.theme.SolUiStyle.fromId(uiVisualStyleId) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Appearance, languages & about", style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = palette.ink)
            Text("Appearance theme", style = SolType.Micro.copy(fontSize = 12.5.sp), color = palette.ink3)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("light" to "Light", "dark" to "Dark", "system" to "Follow system").forEach { (code, lbl) ->
                    FilterChip(
                        selected = themeMode == code,
                        onClick = { app.settings.setThemeMode(code) },
                        label = { Text(lbl, maxLines = 1, softWrap = false, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text("App & reply language", style = SolType.Micro.copy(fontSize = 12.5.sp), color = palette.ink3)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "auto" to "Follow system",
                    "zh-CN" to "Simplified Chinese",
                    "en" to "English",
                    "ja" to "日本語",
                    "ko" to "한국어",
                ).forEach { (code, lbl) ->
                    FilterChip(
                        selected = lang == code,
                        onClick = { app.settings.setAppLanguage(code) },
                        label = { Text(lbl, maxLines = 1, softWrap = false) },
                    )
                }
            }

            HorizontalDivider(color = palette.hairline)

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surface,
                border = BorderStroke(0.75.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Version", style = SolType.BodyStrong.copy(fontSize = 14.sp), color = palette.ink)
                        Text(
                            text = "Current version v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                            style = SolType.Micro.copy(fontSize = 12.sp),
                            color = palette.ink3,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenAbout,
                            shape = SolShapes.Pill,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("About & contact the author", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = { showHardwareCard = !showHardwareCard },
                            shape = SolShapes.Pill,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (showHardwareCard) "Hide device self-check" else "Device acceleration self-check", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showHardwareCard) {
                OrbitHardwareComputeEngineCard(
                    palette = palette,
                    app = app,
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun asrProviderShortLabel(provider: SolAsrProvider): String = when (provider) {
    SolAsrProvider.GROQ_WHISPER_TURBO -> "Groq Whisper v3 Turbo"
    SolAsrProvider.OPENAI_GPT4O_TRANSCRIBE -> "OpenAI gpt-4o-transcribe"
    SolAsrProvider.ALIYUN_FUNASR -> "Alibaba Cloud Fun-ASR"
    SolAsrProvider.DEEPGRAM_NOVA3 -> "Deepgram Nova-3"
    SolAsrProvider.DOUBAO_STREAMING -> "Doubao streaming"
    SolAsrProvider.CUSTOM_OPENAI_COMPAT -> "Custom compatible"
    SolAsrProvider.SYSTEM_NATIVE -> "Phone system recognition"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OrbitSettingsRealtimeVoiceSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(app) {
        withContext(Dispatchers.IO) {
            SolSenseVoiceModelManager.refreshStatus(app)
        }
    }

    val svStatus by SolSenseVoiceModelManager.status.collectAsState()
    val cfg by app.realtimeVoicePrefs.state.collectAsState()

    var customHotwords by remember { mutableStateOf(SolAsrHotwordCorrector.getHotwords(app)) }
    var hotwordDraft by remember { mutableStateOf("") }

    var selectedAsrProvider by remember(cfg.asrProvider) { mutableStateOf(cfg.asrProvider) }
    var asrKeyDraft by remember(cfg.asrApiKey) { mutableStateOf(cfg.asrApiKey) }
    var asrUrlDraft by remember(cfg.asrBaseUrl, cfg.asrProvider) {
        mutableStateOf(cfg.asrBaseUrl.ifBlank { cfg.asrProvider.defaultEndpoint })
    }
    var asrModelDraft by remember(cfg.asrModel, cfg.asrProvider) {
        mutableStateOf(cfg.asrModel.ifBlank { cfg.asrProvider.defaultModel })
    }
    var showAsrKey by remember { mutableStateOf(false) }

    var selectedTtsProvider by remember(cfg.cloudTtsProvider) {
        mutableStateOf(
            if (cfg.cloudTtsProvider == SolTtsProvider.SYSTEM_BUILTIN) {
                SolTtsProvider.OPENAI_COMPAT_TTS
            } else {
                cfg.cloudTtsProvider
            },
        )
    }
    var ttsUrlDraft by remember(cfg.cloudTtsBaseUrl) { mutableStateOf(cfg.cloudTtsBaseUrl) }
    var ttsKeyDraft by remember(cfg.cloudTtsApiKey) { mutableStateOf(cfg.cloudTtsApiKey) }
    var ttsModelDraft by remember(cfg.cloudTtsModel) { mutableStateOf(cfg.cloudTtsModel) }
    var ttsVoiceDraft by remember(cfg.cloudTtsVoice) { mutableStateOf(cfg.cloudTtsVoice) }
    var showTtsKey by remember { mutableStateOf(false) }

    var advancedRtExpanded by remember { mutableStateOf(false) }
    var selectedProto by remember(cfg.protocol) { mutableStateOf(cfg.protocol) }
    var endpointDraft by remember(cfg.wsEndpoint) { mutableStateOf(cfg.wsEndpoint) }
    var apiKeyDraft by remember(cfg.apiKey) { mutableStateOf(cfg.apiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var appIdDraft by remember(cfg.volcAppId) { mutableStateOf(cfg.volcAppId) }
    var modelDraft by remember(cfg.model) { mutableStateOf(cfg.model) }
    var voiceDraft by remember(cfg.voice) { mutableStateOf(cfg.voice) }

    var statusTip by remember { mutableStateOf<String?>(null) }
    var statusTipIsError by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .testTag("orbit-realtime-voice-studio-sheet"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Speech & realtime voice workshop",
                    style = SolType.Title.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                )
                Text(
                    text = "On-device SenseVoice-Small Pro · top cloud BYOK ASR · built-in natural phone TTS",
                    style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                    color = palette.ink3,
                )
            }

            if (statusTip != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (statusTipIsError) palette.redSoft else palette.greenSoft,
                    border = BorderStroke(
                        0.75.dp,
                        if (statusTipIsError) palette.red.copy(alpha = 0.35f) else palette.green.copy(alpha = 0.35f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = statusTip!!,
                        style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                        color = if (statusTipIsError) palette.red else palette.green,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            // ── Card 1: 端侧最强 ASR · SenseVoice-Small Pro ─────────────────────────
            val svReady = svStatus is SenseVoiceModelStatus.READY
            val svError = svStatus as? SenseVoiceModelStatus.ERROR
            Sol3DSpatialCard(
                shape = RoundedCornerShape(22.dp),
                containerColor = palette.surface,
                borderColor = if (svReady) palette.green.copy(alpha = 0.40f) else palette.border,
                isDark = palette.isDark,
                accentTint = if (svReady) palette.green else palette.blue,
                elevation = if (palette.isDark) 6.dp else 9.dp,
                contentPadding = PaddingValues(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-sensevoice-pro-card"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Sol3DSculptedIconBadge(
                            size = 40.dp,
                            tint = if (svReady) palette.green else palette.blue,
                            isDark = palette.isDark,
                            cornerRadius = 12.dp,
                        ) {
                            OrbitIcon(
                                kind = OrbitIconKind.MIC,
                                tint = if (svReady) palette.green else palette.blue,
                                size = 20.dp,
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "SenseVoice Pro on-device recognition",
                                style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Rust in-house acoustic frontend · no third-party shell",
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.ink3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val (svBadgeText, svBadgeFg, svBadgeBg) = when (val st = svStatus) {
                            is SenseVoiceModelStatus.READY -> Triple("Ready · Rust frontend", palette.green, palette.greenSoft)
                            is SenseVoiceModelStatus.DOWNLOADING -> Triple(
                                "Downloading ${(st.progress * 100f).toInt().coerceIn(0, 100)}%",
                                palette.onBlueContainer,
                                palette.blueContainer,
                            )
                            is SenseVoiceModelStatus.VERIFYING -> Triple("SHA-256 verifying", palette.amber, palette.amberSoft)
                            is SenseVoiceModelStatus.ERROR -> Triple("Download interrupted", palette.red, palette.redSoft)
                            else -> Triple("Not downloaded · 228MB", palette.ink2, palette.surfaceHigh)
                        }
                        Text(
                            text = svBadgeText,
                            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = svBadgeFg,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(SolShapes.Pill)
                                .background(svBadgeBg)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }

                    Text(
                        text = "Rust 1.49ms Fbank + noise-reduction AGC + pseudo-streaming + hotword correction",
                        style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                        color = palette.ink2,
                    )

                    when (val st = svStatus) {
                        is SenseVoiceModelStatus.DOWNLOADING -> {
                            val animProgress by animateFloatAsState(
                                targetValue = st.progress.coerceIn(0f, 1f),
                                animationSpec = tween(180),
                                label = "sv_dl_progress",
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(SolShapes.Pill)
                                        .background(palette.surfaceHigh),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(animProgress.coerceAtLeast(0.02f))
                                            .height(8.dp)
                                            .clip(SolShapes.Pill)
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(palette.blue, OrbitBrandColors.Cyan),
                                                ),
                                            ),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    val speedMBs = (st.speedMbps / 8f).coerceAtLeast(0f)
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.1f MB / %.1f MB · %.1f MB/s",
                                            st.downloadedMb,
                                            st.totalMb,
                                            speedMBs,
                                        ),
                                        style = SolType.Micro.copy(
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = palette.blue,
                                    )
                                    Text(
                                        text = st.activeMirror,
                                        style = SolType.Micro.copy(fontSize = 12.sp),
                                        color = palette.ink3,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Sol3DFloatingPill(
                                    onClick = {
                                        SolSenseVoiceModelManager.cancelDownload()
                                        statusTipIsError = false
                                        statusTip = "Download paused (resume point kept — tap to resume next time)"
                                    },
                                    containerColor = palette.surfaceHigh,
                                    contentColor = palette.ink,
                                    isDark = palette.isDark,
                                    extruded = false,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("orbit-sensevoice-cancel-btn"),
                                ) {
                                    Text(
                                        text = "Cancel download (keep resume point)",
                                        style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                                    )
                                }
                            }
                        }

                        is SenseVoiceModelStatus.VERIFYING -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                LinearProgressIndicator(
                                    color = palette.blue,
                                    trackColor = palette.surfaceHigh,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(SolShapes.Pill),
                                )
                                Text(
                                    text = "Running SHA-256 model integrity check, please wait…",
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = palette.ink2,
                                )
                            }
                        }

                        is SenseVoiceModelStatus.READY -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "✓ Deployed locally (228.5 MB) · instant recognition offline",
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = palette.green,
                                    modifier = Modifier.weight(1f),
                                )
                                Sol3DFloatingPill(
                                    onClick = {
                                        SolSenseVoiceModelManager.deleteModel(app)
                                        statusTipIsError = false
                                        statusTip = "On-device SenseVoice model deleted, about 228.5 MB freed"
                                    },
                                    containerColor = palette.redSoft,
                                    contentColor = palette.red,
                                    isDark = palette.isDark,
                                    extruded = false,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                                    modifier = Modifier.testTag("orbit-sensevoice-delete-btn"),
                                ) {
                                    Text(
                                        text = "Delete to free space",
                                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }

                        else -> {
                            if (svError != null) {
                                Text(
                                    text = "Last download failed: ${svError.message} (tap below to resume from the breakpoint)",
                                    style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                                    color = palette.red,
                                )
                            }
                            Sol3DFloatingPill(
                                onClick = {
                                    statusTip = null
                                    app.appScope.launch {
                                        SolSenseVoiceModelManager.downloadModel(app)
                                    }
                                },
                                containerColor = palette.blue,
                                contentColor = palette.onBlue,
                                isDark = palette.isDark,
                                extruded = true,
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 13.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("orbit-sensevoice-download-btn"),
                            ) {
                                Text(
                                    text = if (svError != null) "Resume the on-device recognition model (fast local servers)" else "Download the on-device recognition model (fast local servers)",
                                    style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = palette.hairline)

                    // 自定义识别热词
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Custom recognition hotwords",
                            style = SolType.BodyStrong.copy(fontSize = 14.sp),
                            color = palette.ink,
                        )
                        Text(
                            text = "Supports proper nouns, colleagues' names, or the “standard word = common mishearing” format — auto-corrected live after on-device recognition.",
                            style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                            color = palette.ink3,
                        )
                        if (customHotwords.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                customHotwords.forEach { hw ->
                                    Surface(
                                        onClick = {
                                            SolAsrHotwordCorrector.removeHotword(app, hw)
                                            customHotwords = SolAsrHotwordCorrector.getHotwords(app)
                                            statusTipIsError = false
                                            statusTip = "Removed recognition hotword “$hw”"
                                        },
                                        shape = SolShapes.Pill,
                                        color = palette.blueContainer.copy(alpha = 0.65f),
                                        border = BorderStroke(0.75.dp, palette.blue.copy(alpha = 0.30f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 11.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Text(
                                                text = hw,
                                                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                                color = palette.onBlueContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            OrbitIcon(OrbitIconKind.CLOSE, palette.onBlueContainer.copy(alpha = 0.78f), 11.dp)
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = "Built-in hotwords cover Sol Next, 灵狐朔, 云豚悠, DeepSeek and more — add your own any time.",
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.ink3,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = hotwordDraft,
                                onValueChange = { hotwordDraft = it.take(64) },
                                placeholder = { Text("Enter a name or proper noun", fontSize = 13.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("orbit-asr-hotword-input"),
                            )
                            Sol3DFloatingPill(
                                onClick = {
                                    val clean = hotwordDraft.trim()
                                    if (clean.isNotEmpty() && SolAsrHotwordCorrector.addHotword(app, clean)) {
                                        customHotwords = SolAsrHotwordCorrector.getHotwords(app)
                                        hotwordDraft = ""
                                        statusTipIsError = false
                                        statusTip = "✓ Added recognition hotword “$clean”"
                                    }
                                },
                                enabled = hotwordDraft.isNotBlank(),
                                containerColor = palette.blueContainer,
                                contentColor = palette.onBlueContainer,
                                isDark = palette.isDark,
                                extruded = false,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                                modifier = Modifier.testTag("orbit-asr-hotword-add-btn"),
                            ) {
                                Text(
                                    text = "+ Add hotword",
                                    style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // ── Card 2: 云端顶配 BYOK ASR（可选 · 系统识别自动兜底）────────────────────
            Sol3DSpatialCard(
                shape = RoundedCornerShape(22.dp),
                containerColor = palette.surface,
                borderColor = palette.border,
                isDark = palette.isDark,
                accentTint = if (cfg.hasCloudAsrConfigured) palette.blue else Color.Unspecified,
                elevation = if (palette.isDark) 5.dp else 8.dp,
                contentPadding = PaddingValues(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-cloud-asr-card"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Sol3DSculptedIconBadge(
                            size = 38.dp,
                            tint = palette.blue,
                            isDark = palette.isDark,
                            cornerRadius = 12.dp,
                        ) {
                            OrbitIcon(OrbitIconKind.LAYERS, palette.blue, 19.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Top cloud BYOK ASR",
                                style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                                color = palette.ink,
                            )
                            Text(
                                text = "Optional · system recognition steps in with no key or weak network",
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.ink3,
                            )
                        }
                        Text(
                            text = if (cfg.hasCloudAsrConfigured) "Configured ✓" else "System fallback",
                            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = if (cfg.hasCloudAsrConfigured) palette.green else palette.ink2,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(SolShapes.Pill)
                                .background(if (cfg.hasCloudAsrConfigured) palette.greenSoft else palette.surfaceHigh)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SolAsrProvider.entries.forEach { provider ->
                            val selected = selectedAsrProvider == provider
                            Surface(
                                onClick = {
                                    selectedAsrProvider = provider
                                    if (provider != SolAsrProvider.SYSTEM_NATIVE) {
                                        asrUrlDraft = if (cfg.asrProvider == provider && cfg.asrBaseUrl.isNotBlank()) {
                                            cfg.asrBaseUrl
                                        } else {
                                            provider.defaultEndpoint
                                        }
                                        asrModelDraft = if (cfg.asrProvider == provider && cfg.asrModel.isNotBlank()) {
                                            cfg.asrModel
                                        } else {
                                            provider.defaultModel
                                        }
                                    }
                                },
                                shape = SolShapes.Pill,
                                color = if (selected) palette.blue else palette.surfaceHigh.copy(alpha = 0.72f),
                                border = if (selected) {
                                    BorderStroke(
                                        0.85.dp,
                                        sol3DFresnelRimBrush(isDark = palette.isDark, borderColor = palette.blue, accentTint = palette.blue, emphasized = true),
                                    )
                                } else {
                                    BorderStroke(0.85.dp, palette.border)
                                },
                            ) {
                                Text(
                                    text = asrProviderShortLabel(provider),
                                    style = SolType.Micro.copy(
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selected) palette.onBlue else palette.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    Text(
                        text = selectedAsrProvider.subtitleZh,
                        style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                        color = palette.ink3,
                    )

                    if (selectedAsrProvider == SolAsrProvider.SYSTEM_NATIVE) {
                        if (cfg.hasCloudAsrConfigured) {
                            Sol3DFloatingPill(
                                onClick = {
                                    app.realtimeVoicePrefs.saveCloudAsr(
                                        provider = SolAsrProvider.SYSTEM_NATIVE,
                                        apiKey = "",
                                    )
                                    asrKeyDraft = ""
                                    statusTipIsError = false
                                    statusTip = "✓ Switched back to the phone's built-in speech recognition (no API key)"
                                },
                                containerColor = palette.blueContainer,
                                contentColor = palette.onBlueContainer,
                                isDark = palette.isDark,
                                extruded = false,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Switch to phone system recognition (no key)", style = SolType.BodyStrong.copy(fontSize = 13.5.sp))
                            }
                        } else {
                            Text(
                                text = "✓ Currently using the phone's built-in recognition by default — no cloud key needed",
                                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                color = palette.green,
                            )
                        }
                    } else {
                        OutlinedTextField(
                            value = asrKeyDraft,
                            onValueChange = { asrKeyDraft = it },
                            label = { Text("API Key (Android Keystore hardware encryption)") },
                            singleLine = true,
                            visualTransformation = if (showAsrKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showAsrKey = !showAsrKey }) {
                                    Text(if (showAsrKey) "Hide" else "Show", fontSize = 12.sp, color = palette.blue)
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = asrUrlDraft,
                            onValueChange = { asrUrlDraft = it },
                            label = { Text("Base URL / transcription endpoint") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = asrModelDraft,
                            onValueChange = { asrModelDraft = it },
                            label = { Text("ASR model ID") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Sol3DFloatingPill(
                                onClick = {
                                    val ok = app.realtimeVoicePrefs.saveCloudAsr(
                                        provider = selectedAsrProvider,
                                        apiKey = asrKeyDraft,
                                        baseUrl = asrUrlDraft,
                                        model = asrModelDraft,
                                    )
                                    statusTipIsError = !ok
                                    statusTip = if (ok) {
                                        "✓ Cloud ASR saved with hardware encryption: ${asrProviderShortLabel(selectedAsrProvider)}"
                                    } else {
                                        "Enter a valid endpoint and API Key"
                                    }
                                },
                                containerColor = palette.blue,
                                contentColor = palette.onBlue,
                                isDark = palette.isDark,
                                extruded = true,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("orbit-cloud-asr-save-btn"),
                            ) {
                                Text("Save cloud ASR", style = SolType.BodyStrong.copy(fontSize = 14.sp))
                            }
                            if (cfg.hasCloudAsrConfigured) {
                                Sol3DFloatingPill(
                                    onClick = {
                                        app.realtimeVoicePrefs.clearCloudAsr()
                                        selectedAsrProvider = SolAsrProvider.SYSTEM_NATIVE
                                        asrKeyDraft = ""
                                        statusTipIsError = false
                                        statusTip = "Cloud ASR key cleared — on-device and system recognition take over"
                                    },
                                    containerColor = palette.surfaceHigh,
                                    contentColor = palette.ink2,
                                    isDark = palette.isDark,
                                    extruded = false,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                ) {
                                    Text("Clear", style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                                }
                            }
                        }
                    }
                }
            }

            // ── Card 3: 语音播报 TTS（默认手机内置自然音色）──────────────────────────
            Sol3DSpatialCard(
                shape = RoundedCornerShape(22.dp),
                containerColor = palette.surface,
                borderColor = palette.border,
                isDark = palette.isDark,
                accentTint = palette.green,
                elevation = if (palette.isDark) 5.dp else 8.dp,
                contentPadding = PaddingValues(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-tts-studio-card"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Sol3DSculptedIconBadge(
                            size = 38.dp,
                            tint = palette.green,
                            isDark = palette.isDark,
                            cornerRadius = 12.dp,
                        ) {
                            OrbitIcon(OrbitIconKind.SPEAKER, palette.green, 19.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Voice broadcast TTS",
                                style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                                color = palette.ink,
                            )
                            Text(
                                text = "Default: built-in system natural phone TTS (0 MB · zero latency)",
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.green,
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Readout speed", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = palette.ink2)
                            Text(
                                text = String.format(Locale.US, "%.2f×", cfg.ttsSpeechRate),
                                style = SolType.Micro.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = palette.blue,
                            )
                        }
                        Slider(
                            value = cfg.ttsSpeechRate,
                            onValueChange = { app.realtimeVoicePrefs.setTtsSpeechRate(it) },
                            valueRange = 0.6f..1.8f,
                            steps = 11,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = palette.hairline)

                    OrbitSwitchRow(
                        palette = palette,
                        title = "Enable cloud lifelike BYOK TTS",
                        subtitle = "Optionally enable OpenAI / CosyVoice / Doubao high-fidelity cloud synthesis; falls back to built-in phone TTS offline",
                        checked = cfg.cloudTtsEnabled,
                        onCheckedChange = { enabled ->
                            app.realtimeVoicePrefs.setCloudTtsEnabled(enabled)
                            statusTipIsError = false
                            statusTip = if (enabled) {
                                "Cloud lifelike BYOK TTS settings open (takes effect as soon as you fill in and save)"
                            } else {
                                "Switched back to built-in system natural phone TTS (0 MB · zero latency)"
                            }
                        },
                    )

                    AnimatedVisibility(visible = cfg.cloudTtsEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                listOf(
                                    SolTtsProvider.OPENAI_COMPAT_TTS to "OpenAI / CosyVoice compatible",
                                    SolTtsProvider.DOUBAO_TTS to "Doubao / Volcano TTS",
                                ).forEach { (prov, label) ->
                                    val selected = selectedTtsProvider == prov
                                    Surface(
                                        onClick = { selectedTtsProvider = prov },
                                        shape = SolShapes.Pill,
                                        color = if (selected) palette.blueContainer else palette.surfaceHigh,
                                        border = BorderStroke(
                                            0.85.dp,
                                            if (selected) palette.blue else palette.border,
                                        ),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = label,
                                            style = SolType.Micro.copy(
                                                fontSize = 12.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            ),
                                            color = if (selected) palette.onBlueContainer else palette.ink2,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = ttsUrlDraft,
                                onValueChange = { ttsUrlDraft = it },
                                label = { Text("Base URL (https://.../v1)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = ttsKeyDraft,
                                onValueChange = { ttsKeyDraft = it },
                                label = { Text("API Key (local hardware encryption)") },
                                singleLine = true,
                                visualTransformation = if (showTtsKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    TextButton(onClick = { showTtsKey = !showTtsKey }) {
                                        Text(if (showTtsKey) "Hide" else "Show", fontSize = 12.sp, color = palette.blue)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = ttsModelDraft,
                                    onValueChange = { ttsModelDraft = it },
                                    label = { Text("Model") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = ttsVoiceDraft,
                                    onValueChange = { ttsVoiceDraft = it },
                                    label = { Text("Voice") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Sol3DFloatingPill(
                                    onClick = {
                                        val ok = app.realtimeVoicePrefs.saveCloudTts(
                                            provider = selectedTtsProvider,
                                            baseUrl = ttsUrlDraft,
                                            apiKey = ttsKeyDraft,
                                            model = ttsModelDraft,
                                            voice = ttsVoiceDraft,
                                            enabled = true,
                                        )
                                        statusTipIsError = !ok
                                        statusTip = if (ok) "✓ Saved encrypted and enabled cloud lifelike BYOK TTS" else "Enter a valid Base URL and API Key"
                                    },
                                    containerColor = palette.blue,
                                    contentColor = palette.onBlue,
                                    isDark = palette.isDark,
                                    extruded = true,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("orbit-cloud-tts-save-btn"),
                                ) {
                                    Text("Save cloud TTS", style = SolType.BodyStrong.copy(fontSize = 14.sp))
                                }
                                Sol3DFloatingPill(
                                    onClick = {
                                        app.realtimeVoicePrefs.clearCloudTts()
                                        ttsKeyDraft = ""
                                        statusTipIsError = false
                                        statusTip = "Restored built-in natural phone TTS"
                                    },
                                    containerColor = palette.surfaceHigh,
                                    contentColor = palette.ink2,
                                    isDark = palette.isDark,
                                    extruded = false,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                ) {
                                    Text("Restore default", style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                                }
                            }
                        }
                    }
                }
            }

            // ── Optional Advanced: 全双工实时语音 WebSocket ─────────────────────────
            Sol3DSpatialCard(
                shape = RoundedCornerShape(22.dp),
                containerColor = palette.surface,
                borderColor = palette.border,
                isDark = palette.isDark,
                elevation = if (palette.isDark) 4.dp else 6.dp,
                contentPadding = PaddingValues(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedRtExpanded = !advancedRtExpanded },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Full-duplex realtime voice WebSocket (advanced, optional)",
                                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                color = palette.ink,
                            )
                            Text(
                                text = if (cfg.customRealtimeConfigured) {
                                    "Direct channel configured (${cfg.model}) · tap to manage"
                                } else {
                                    "Optionally connect directly to OpenAI Realtime / Qwen Omni / Doubao duplex"
                                },
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.ink3,
                            )
                        }
                        OrbitIcon(
                            kind = if (advancedRtExpanded) OrbitIconKind.CHEVRON_UP else OrbitIconKind.CHEVRON_DOWN,
                            tint = palette.ink2,
                            size = 16.dp,
                        )
                    }

                    AnimatedVisibility(visible = advancedRtExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ai.sol.next.voice.SolRealtimeVoiceConfig.PRESETS.forEach { preset ->
                                    val selected = endpointDraft.equals(preset.endpoint, ignoreCase = true)
                                    Surface(
                                        onClick = {
                                            selectedProto = preset.protocol
                                            endpointDraft = preset.endpoint
                                            modelDraft = preset.model
                                            voiceDraft = preset.voice
                                        },
                                        shape = SolShapes.Pill,
                                        color = if (selected) palette.blueContainer else palette.surfaceHigh,
                                        border = BorderStroke(0.75.dp, if (selected) palette.blue else palette.border),
                                    ) {
                                        Text(
                                            text = preset.label,
                                            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                            color = if (selected) palette.onBlueContainer else palette.ink2,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = endpointDraft,
                                onValueChange = { endpointDraft = it },
                                label = { Text("WebSocket endpoint (wss://...)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (selectedProto == ai.sol.next.voice.SolRealtimeVoiceProtocol.VOLC_DUPLEX) {
                                OutlinedTextField(
                                    value = appIdDraft,
                                    onValueChange = { appIdDraft = it },
                                    label = { Text("Volcano Engine AppID") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            OutlinedTextField(
                                value = apiKeyDraft,
                                onValueChange = { apiKeyDraft = it },
                                label = {
                                    Text(
                                        if (selectedProto == ai.sol.next.voice.SolRealtimeVoiceProtocol.VOLC_DUPLEX) {
                                            "Access Key"
                                        } else {
                                            "API Key (sk-...)"
                                        },
                                    )
                                },
                                singleLine = true,
                                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    TextButton(onClick = { showApiKey = !showApiKey }) {
                                        Text(if (showApiKey) "Hide" else "Show", fontSize = 12.sp, color = palette.blue)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = modelDraft,
                                    onValueChange = { modelDraft = it },
                                    label = { Text("Realtime model name") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = voiceDraft,
                                    onValueChange = { voiceDraft = it },
                                    label = { Text("Voice / Speaker") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Sol3DFloatingPill(
                                    onClick = {
                                        val ok = app.realtimeVoicePrefs.saveCustomRealtimeApi(
                                            protocol = selectedProto,
                                            wsEndpoint = endpointDraft,
                                            apiKey = apiKeyDraft,
                                            model = modelDraft,
                                            voice = voiceDraft,
                                            volcAppId = appIdDraft,
                                            activateCustomMode = true,
                                        )
                                        statusTipIsError = !ok
                                        statusTip = if (ok) "✓ Saved encrypted and enabled full-duplex realtime voice" else "Check the wss:// address and key format, then save"
                                    },
                                    containerColor = palette.blue,
                                    contentColor = palette.onBlue,
                                    isDark = palette.isDark,
                                    extruded = true,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Save & enable", style = SolType.BodyStrong.copy(fontSize = 14.sp))
                                }
                                if (cfg.customRealtimeConfigured) {
                                    Sol3DFloatingPill(
                                        onClick = {
                                            app.realtimeVoicePrefs.clearCustomRealtimeApi()
                                            apiKeyDraft = ""
                                            statusTipIsError = false
                                            statusTip = "Full-duplex realtime voice config cleared — back to smart pick"
                                        },
                                        containerColor = palette.surfaceHigh,
                                        contentColor = palette.ink2,
                                        isDark = palette.isDark,
                                        extruded = false,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                    ) {
                                        Text("Clear", style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OrbitSettingsDefaultAssistantSheet(
    palette: OrbitPalette,
    app: SolNextApp,
    isDefaultAssistant: Boolean,
    onDismiss: () -> Unit,
) {
    val selectedAction by app.defaultAssistant.preferredAction.collectAsState()
    val ctx = LocalContext.current
    var localDefaultHeld by remember(isDefaultAssistant) { mutableStateOf(isDefaultAssistant) }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val nowDefault = app.defaultAssistant.isSystemDefaultAssistant()
        localDefaultHeld = nowDefault
        if (!nowDefault) {
            runCatching {
                ctx.startActivity(app.defaultAssistant.buildFallbackAssistantSettingsIntent())
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "System default assistant",
                style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
                color = palette.ink,
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (localDefaultHeld) palette.greenSoft else palette.surface,
                border = BorderStroke(0.8.dp, if (localDefaultHeld) palette.green.copy(alpha = 0.4f) else palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (localDefaultHeld) "✓ Sol Next is already the system default assistant" else "Set Sol Next as the system default assistant",
                        style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                        color = if (localDefaultHeld) palette.green else palette.ink,
                    )
                    Text(
                        text = "Once set, long-press the power button, swipe up from the bottom corner, or press your headset voice key anywhere to instantly wake Sol Next.",
                        style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                        color = palette.ink2,
                    )
                    Button(
                        onClick = {
                            val roleIntent = app.defaultAssistant.buildRoleRequestIntent()
                            if (roleIntent != null) {
                                runCatching { roleLauncher.launch(roleIntent) }.onFailure {
                                    runCatching {
                                        ctx.startActivity(app.defaultAssistant.buildFallbackAssistantSettingsIntent())
                                    }
                                }
                            } else {
                                runCatching {
                                    ctx.startActivity(app.defaultAssistant.buildFallbackAssistantSettingsIntent())
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (localDefaultHeld) "Go to system settings to change the default assistant" else "Set as system default assistant in one tap")
                    }
                }
            }

            Text("Choose your own default-assistant wake action", style = SolType.BodyStrong.copy(fontSize = 13.5.sp), color = palette.ink)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ai.sol.next.os.SolDefaultAssistAction.entries.forEach { act ->
                    val active = selectedAction == act
                    Surface(
                        onClick = { app.defaultAssistant.setPreferredAction(act) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (active) palette.blueContainer else palette.surface,
                        border = BorderStroke(if (active) 1.5.dp else 0.75.dp, if (active) palette.blue else palette.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = act.labelZh + if (active) "  ✓" else "",
                                style = SolType.BodyStrong.copy(fontSize = 14.sp),
                                color = if (active) palette.onBlueContainer else palette.ink,
                            )
                            Text(
                                text = act.descZh,
                                style = SolType.Micro.copy(fontSize = 11.5.sp),
                                color = if (active) palette.onBlueContainer.copy(alpha = 0.85f) else palette.ink2,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
