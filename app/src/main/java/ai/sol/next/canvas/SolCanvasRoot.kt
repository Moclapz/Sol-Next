/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */

// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — login/account wall, AI-call tab, pet, GitHub/KnowledgeVault/ParallelTasks hub sheets, media/map/office/car sheets, theme studio, OTA popup removed; app opens straight into the agent, no account. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.canvas

import ai.sol.next.BuildConfig
import ai.sol.next.SolNextApp
import ai.sol.next.canvas.v8.DawnTokens
import ai.sol.next.canvas.v8.SolConnectorPluginsSheet
import ai.sol.next.canvas.v8.SolHomeTaskPill
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.canvas.v8.SolReportEditorDialog
import ai.sol.next.canvas.v8.SolReportExportDialog
import ai.sol.next.canvas.v8.SolTaskReportArchiveSheet
import ai.sol.next.canvas.v8.SolVirtualScreenStatus
import ai.sol.next.canvas.v8.localizeAppLabel
import ai.sol.next.canvas.orbit.SolOrbitLiveVoiceScreen
import ai.sol.next.canvas.orbit.SolOrbitMainScreen
import ai.sol.next.canvas.orbit.SolOrbitMode
import ai.sol.next.canvas.orbit.SolOrbitNavDrawer
import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.proactive.SolMagicCueEngine
import ai.sol.next.os.SolOsAccessibilityService
import ai.sol.next.ui.theme.SolIcons
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import ai.sol.next.voice.SolLiveVoiceEngine
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Complete 9-Screen Sol Next v9.1.0 Navigation Graph + AI Phone Call & Permissions Hub.
 */
enum class SolTab(val label: String, val icon: ImageVector) {
    CHAT("Home", SolIcons.Chat),
    TASKS("Chats & Tasks", SolIcons.Spark),
    VOICE_LIVE("Live Voice", SolIcons.Chat),
    TASK_CENTER("Task Center", SolIcons.Spark),
    AGENTS("Agents", SolIcons.Spark),
    TOOLBOX("Toolbox", SolIcons.Spark),
    MEMORY("Memory", SolIcons.Spark),
    SETTINGS("Settings", SolIcons.Shield),
    CONTROL("Permissions", SolIcons.Shield),
}

private fun SolTab.depth(): Int = when (this) {
    SolTab.CHAT -> 0
    SolTab.TASKS, SolTab.VOICE_LIVE, SolTab.TASK_CENTER, SolTab.AGENTS, SolTab.TOOLBOX, SolTab.MEMORY, SolTab.SETTINGS -> 1
    SolTab.CONTROL -> 2
}

@Composable
fun SolCanvasRoot(
    app: SolNextApp,
    incomingIntent: String?,
    onConsumeIncoming: () -> Unit,
    requestedTab: SolTab? = null,
    onConsumeRequestedTab: () -> Unit = {},
    openDesktopCliInitially: Boolean = false,
    onConsumeOpenDesktopCli: () -> Unit = {},
    permissionRefreshTick: Int = 0,
    onRequestAllRuntimePermissions: () -> Unit = {},
    onStartWirelessPairing: () -> Unit = {},
    onRequestVoice: () -> Unit,
    onToggleDuplex: () -> Unit = onRequestVoice,
    isThemeDark: Boolean = false,
    onStatusBarLightIconsChanged: (Boolean) -> Unit = {},
    onVoiceSheetEligibleChanged: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val rootKeyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val rootFocusManager = androidx.compose.ui.platform.LocalFocusManager.current

    var activeTab by rememberSaveable { mutableStateOf(SolTab.CHAT) }
    var orbitMode by rememberSaveable { mutableStateOf(SolOrbitMode.CHAT) }
    var initialAgentId by remember { mutableStateOf<String?>(null) }
    var addCustomModelDialogOpen by remember { mutableStateOf(false) }
    var editingCustomProfile by remember { mutableStateOf<ai.sol.next.settings.SolSettingsStore.CustomModelProfile?>(null) }
    var capabilitySheetOpen by remember { mutableStateOf(false) }
    var routinesSheetOpen by remember { mutableStateOf(false) }
    var reportArchiveSheetOpen by remember { mutableStateOf(false) }
    var connectorPluginsSheetOpen by remember { mutableStateOf(false) }
    var desktopCliSheetOpen by remember { mutableStateOf(false) }
    var bluetoothHeadsetSheetOpen by remember { mutableStateOf(false) }
    var batteryHealthSheetOpen by remember { mutableStateOf(false) }
    var essentialAppsSheetOpen by remember { mutableStateOf(false) }
    var essentialInitialApp by remember { mutableStateOf(ai.sol.next.osapps.EssentialAppKind.DIALER) }
    var settingsInitialSheet by remember { mutableStateOf<String?>(null) }
    var dismissedCuePayload by remember { mutableStateOf<String?>(null) }
    var dismissedTaskPillId by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedChatTurnId by rememberSaveable { mutableStateOf<String?>(null) }
    var explicitFloatingPip by remember { mutableStateOf(false) }
    var preparingVirtualDisplay by remember { mutableStateOf(false) }
    var pendingDeleteThread by remember { mutableStateOf<SolConversationStore.ConversationThread?>(null) }
    var editingReportTarget by remember { mutableStateOf<Triple<String, String, String>?>(null) } // (id, title, body)
    var editingReportThreadId by remember { mutableStateOf("") }
    var exportingReportTarget by remember { mutableStateOf<ai.sol.next.core.chat.SolTaskReportStore.TaskReportRecord?>(null) }
    var pendingDeleteReport by remember { mutableStateOf<Pair<String, String>?>(null) } // (id, title)

    val threads by app.conversations.threads.collectAsState()
    val activeThreadId by app.conversations.activeThreadId.collectAsState()
    val anyTurn by app.session.liveTurn.collectAsState()
    // Casual voice chat turns stay on Screen 1; only real phone tasks drive Screen 2 & the task pill.
    val sessionTurn = anyTurn?.takeUnless { it.conversational }
    val chatTurn = anyTurn?.takeIf { it.conversational }
    val liveTurn = sessionTurn?.takeIf { it.threadId == activeThreadId }
    val pendingSnap by app.session.pendingSnapshot.collectAsState()
    val pendingConfirm by app.session.pendingConfirmation.collectAsState()
    val capsuleEnabled by app.session.capsuleEnabled.collectAsState()
    val keepScreenOn by app.settings.keepScreenOnDuringTask.collectAsState()
    val touchGuardEnabled by app.settings.touchGuardDuringTask.collectAsState()
    val richGenUi by app.session.richGenUiByTurn.collectAsState()
    val vDisplayActive by app.session.virtualDisplayActive.collectAsState()
    val activeAgentId by app.session.activeAgentId.collectAsState()
    val pipExpanded by app.session.virtualPhonePipExpanded.collectAsState()
    val pipHidden by app.session.virtualPhonePipHidden.collectAsState()


    // Attached photo (with ML Kit OCR + JPEG Base64) and text/code file state for the composer
    var attachedImageBmp by remember { mutableStateOf<Bitmap?>(null) }
    var attachedImageBase64 by remember { mutableStateOf<String?>(null) }
    var attachedImageOcr by remember { mutableStateOf("") }
    var attachedImageBusy by remember { mutableStateOf(false) }
    var attachedFileName by remember { mutableStateOf<String?>(null) }
    var attachedFileSizeLabel by remember { mutableStateOf<String?>(null) }
    var attachedFileContent by remember { mutableStateOf<String?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        attachedImageBusy = true
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, optsBounds) }
                    val maxDim = maxOf(optsBounds.outWidth, optsBounds.outHeight).coerceAtLeast(1)
                    var sample = 1
                    while (maxDim / sample > 1280) sample *= 2
                    val optsDecode = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, optsDecode) }
                        ?: return@runCatching null
                    val baos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    val ocrText = runCatching {
                        val rec = TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
                        suspendCancellableCoroutine<String> { cont ->
                            rec.process(InputImage.fromBitmap(bmp, 0))
                                .addOnSuccessListener { res -> if (cont.isActive) cont.resume(res.text.orEmpty()) }
                                .addOnFailureListener { if (cont.isActive) cont.resume("") }
                        }.also { runCatching { rec.close() } }
                    }.getOrDefault("")
                    Triple(bmp, b64, ocrText)
                }.getOrNull()
            }
            attachedImageBusy = false
            if (parsed != null) {
                attachedImageBmp = parsed.first
                attachedImageBase64 = parsed.second
                attachedImageOcr = parsed.third
                android.widget.Toast.makeText(
                    app,
                    if (parsed.third.isNotBlank()) "✓ Photo attached, on-device text recognition done" else "✓ Photo attached, send to analyze",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            } else {
                android.widget.Toast.makeText(app, "Could not read the selected photo", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    var name = "Imported document"
                    var sizeBytes = 0L
                    app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                            sizeBytes = c.getLong(1).coerceAtLeast(0L)
                        }
                    }
                    val bytes = app.contentResolver.openInputStream(uri)?.use { ins ->
                        val buf = ByteArray(16_384)
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (total < 65_536) {
                            val n = ins.read(buf, 0, minOf(buf.size, 65_536 - total))
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            total += n
                        }
                        out.toByteArray()
                    } ?: ByteArray(0)
                    val text = bytes.toString(Charsets.UTF_8).take(12_000)
                    val sizeLbl = when {
                        sizeBytes >= 1_048_576L -> "%.1f MB".format(sizeBytes / 1_048_576f)
                        sizeBytes >= 1_024L -> "%.1f KB".format(sizeBytes / 1_024f)
                        else -> "${bytes.size} B"
                    }
                    Triple(name, sizeLbl, text)
                }.getOrNull()
            }
            if (loaded != null && loaded.third.isNotBlank()) {
                attachedFileName = loaded.first
                attachedFileSizeLabel = loaded.second
                attachedFileContent = loaded.third
                android.widget.Toast.makeText(app, "✓ Imported file \"${loaded.first}\"", android.widget.Toast.LENGTH_SHORT).show()
            } else {
                android.widget.Toast.makeText(app, "Only plain text / Markdown / code / JSON / CSV files are supported for now", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    val voiceState by app.liveVoice.state.collectAsState()
    val osConnected by SolOsAccessibilityService.connected.collectAsState()
    val pinnedShortcuts by app.settings.pinnedShortcuts.collectAsState()
    val routines by app.routineStore.routines.collectAsState()
    val centerTasks by app.taskCenterStore.tasks.collectAsState()
    val agents by app.agentPersonaStore.agents.collectAsState()
    val micMuted by app.liveVoice.micMutedFlow.collectAsState()
    val speakerOn by app.liveVoice.speakerOnFlow.collectAsState()
    val voiceAutoSpeak by app.settings.voiceAutoSpeak.collectAsState()
    val notificationReadoutEnabled by app.settings.notificationVoiceReadout.collectAsState()
    val customModelId by app.settings.customModelId.collectAsState()
    val customApiKey by app.settings.customApiKey.collectAsState()
    val customBaseUrl by app.settings.customApiBaseUrl.collectAsState()
    val customModelProfiles by app.settings.customModelProfiles.collectAsState()
    val activeModelProfileId by app.settings.activeModelProfileId.collectAsState()
    val deepseekEffort by app.settings.deepseekEffort.collectAsState()
    val activeModelName = remember(activeModelProfileId, customModelProfiles, customModelId, customApiKey, customBaseUrl, deepseekEffort) {
        val matched = customModelProfiles.firstOrNull { it.id == activeModelProfileId }
        when {
            matched != null && app.settings.isGeminiProfile(matched) ->
                matched.modelId.ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL }.take(22)
            matched != null -> matched.displayName.take(20)
            activeModelProfileId == ai.sol.next.settings.SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID ->
                customModelId.ifBlank { ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL }.take(22)
            activeModelProfileId == ai.sol.next.settings.SolSettingsStore.BUILTIN_DEEPSEEK_PRO -> "DeepSeek Pro"
            activeModelProfileId == ai.sol.next.settings.SolSettingsStore.BUILTIN_DEEPSEEK_FLASH -> "DeepSeek Flash"
            customModelId.isNotBlank() -> customModelId.take(20)
            customApiKey.isNotBlank() -> ai.sol.next.settings.SolSettingsStore.defaultModelForBaseUrl(customBaseUrl).take(20)
            app.settings.effectiveGeminiApiKey().isNotBlank() -> ai.sol.next.core.net.SolProviderGateway.GEMINI_DEFAULT_MODEL
            else -> "No model configured"
        }
    }
    val archivedReports by app.reportArchive.reports.collectAsState()
    val connectorCfg by app.connectorPlugins.config.collectAsState()
    val frontierMacros by app.teachRepeat.macros.collectAsState()
    val mcpA2aState by app.mcpA2aStore.state.collectAsState()
    val fullAutopilot by app.settings.fullAutopilotMode.collectAsState()
    val bgConnected by app.bgHelper.connected.collectAsState()
    val localVScreen by app.localVirtualScreen.state.collectAsState()

    var gatePollTick by remember { mutableIntStateOf(0) }
    val permAudit = remember(permissionRefreshTick, gatePollTick, osConnected) {
        ai.sol.next.os.SolPermissionBootstrap.audit(app)
    }
    val startupReadiness = remember(bgConnected, localVScreen.active, permAudit) {
        ai.sol.next.os.SolPermissionBootstrap.evaluateStartupReadiness(
            bgHelperConnected = bgConnected,
            audit = permAudit,
            localVirtualScreenActive = localVScreen.active,
        )
    }
    val micReady = permAudit.allRuntimeGranted
    val notifReady = remember(permissionRefreshTick, gatePollTick) {
        ai.sol.next.os.SolPermissionBootstrap.hasNotificationPermission(app)
    }
    val callPermsReady = remember(permissionRefreshTick, gatePollTick) {
        ai.sol.next.os.SolPermissionBootstrap.missingCallPermissions(app).isEmpty()
    }
    val a11yReady = permAudit.specialItems.firstOrNull { it.id == "a11y" }?.granted == true
    val overlayReady = permAudit.specialItems.firstOrNull { it.id == "overlay" }?.granted == true
    val batteryReady = permAudit.specialItems.firstOrNull { it.id == "battery" }?.granted == true
    val isHarmonySystem = remember { app.isHarmonyEdition }
    val onboardingSkipped by app.settings.onboardingWirelessSkipped.collectAsState()
    val mandatoryPermsVerified by app.settings.mandatoryPermsVerified.collectAsState()
    val runtimeStepReady = micReady && notifReady && callPermsReady
    val mandatoryPermsReady = runtimeStepReady && a11yReady && overlayReady && batteryReady
    LaunchedEffect(mandatoryPermsReady) {
        if (mandatoryPermsReady) {
            if (!mandatoryPermsVerified) app.settings.setMandatoryPermsVerified(true)
            if (!app.settings.onboardingCompletedOnce.value) app.settings.setOnboardingCompletedOnce(true)
        }
    }
    val startupGateStage = ai.sol.next.os.SolPermissionBootstrap.evaluateStartupGate(
        runtimeStepGranted = runtimeStepReady,
        accessibilityGranted = a11yReady,
        overlayGranted = overlayReady,
        batteryGranted = batteryReady,
        wirelessConnected = bgConnected,
        isHarmonySystem = isHarmonySystem,
        mandatoryPermissionsVerifiedOnce = mandatoryPermsVerified,
        wirelessDeferredAfterMandatory = onboardingSkipped,
    )
    val startupGatePassed = startupGateStage == ai.sol.next.os.SolPermissionBootstrap.StartupGateStage.READY

    // Strictly synchronize voice engine routing with explicit Chat Mode vs Task Mode!
    // Chat Mode = pure conversational voice chat; Task Mode = full phone automation + simultaneous voice steering!
    LaunchedEffect(startupGatePassed, activeTab, orbitMode, vDisplayActive, liveTurn?.active) {
        val inTaskContext = orbitMode == SolOrbitMode.TASK || vDisplayActive || (liveTurn?.active == true && liveTurn.conversational != true)
        app.liveVoice.setChatOnlyMode(orbitMode == SolOrbitMode.CHAT)
        app.liveVoice.setTaskScreenActive(startupGatePassed && inTaskContext)
    }

    // Cleanly dismiss soft keyboard whenever opening Drawer, `+` sheet, or switching away from the main canvas.
    // Keep soft keyboard undisturbed when the virtual screen PiP is visible/expanded so users can type follow-up
    // tasks directly without the virtual screen collapsing or fighting keyboard focus!
    val anyOverlaySheetOpen = capabilitySheetOpen ||
        routinesSheetOpen ||
        reportArchiveSheetOpen ||
        connectorPluginsSheetOpen ||
        desktopCliSheetOpen ||
        bluetoothHeadsetSheetOpen ||
        batteryHealthSheetOpen ||
        essentialAppsSheetOpen

    LaunchedEffect(drawerState.targetValue, anyOverlaySheetOpen, activeTab) {
        if (drawerState.targetValue == DrawerValue.Open || anyOverlaySheetOpen || activeTab != SolTab.CHAT) {
            rootFocusManager.clearFocus(force = true)
            rootKeyboard?.hide()
        }
    }

    // Status bar icons: crisp white on live voice dark stage OR when app dark theme is active.
    LaunchedEffect(startupGatePassed, activeTab, drawerState.targetValue, isThemeDark) {
        val liveStageVisible = startupGatePassed &&
            activeTab == SolTab.VOICE_LIVE &&
            drawerState.targetValue == DrawerValue.Closed
        onStatusBarLightIconsChanged(isThemeDark || liveStageVisible)
    }

    // Eligibility gate for Tier-3c OEM system voice sheet so delayed failures NEVER pop over the drawer or sheets!
    val voiceSheetEligible = startupGatePassed &&
        (activeTab == SolTab.CHAT || activeTab == SolTab.TASKS || activeTab == SolTab.VOICE_LIVE) &&
        drawerState.targetValue == DrawerValue.Closed &&
        !anyOverlaySheetOpen
    LaunchedEffect(voiceSheetEligible) {
        onVoiceSheetEligibleChanged(voiceSheetEligible)
    }

    if (startupGateStage == ai.sol.next.os.SolPermissionBootstrap.StartupGateStage.PERMISSIONS_REQUIRED) {
        ai.sol.next.canvas.orbit.SolOrbitOnboardingScreen(
            isDark = isThemeDark,
            app = app,
            bgConnected = bgConnected,
            permAudit = permAudit,
            notifGranted = notifReady,
            callPermsGranted = callPermsReady,
            isHarmonySystem = isHarmonySystem,
            onRequestAllRuntimePermissions = onRequestAllRuntimePermissions,
            onStartWirelessPairing = onStartWirelessPairing,
            onManualRefresh = { gatePollTick += 1 },
            onEnterWorkspace = {
                if (mandatoryPermsReady) {
                    app.settings.setMandatoryPermsVerified(true)
                    app.settings.setOnboardingCompletedOnce(true)
                    gatePollTick += 1
                }
            },
            onSkipWirelessStep = {
                if (mandatoryPermsReady) {
                    app.settings.setMandatoryPermsVerified(true)
                    app.settings.setOnboardingCompletedOnce(true)
                    app.settings.setOnboardingWirelessSkipped(true)
                    gatePollTick += 1
                }
            },
        )
        return
    }

    val activeThread = threads.firstOrNull { it.id == activeThreadId } ?: threads.firstOrNull()
    val persistedTurns = activeThread?.turns.orEmpty()
    val isRunning = liveTurn?.active == true

    fun stopIdleVoice() {
        val st = voiceState
        if (st.active || st.phase == SolLiveVoiceEngine.VoicePhase.ERROR) {
            app.liveVoice.stop()
        }
    }

    val activeAgent = remember(agents, activeAgentId) {
        activeAgentId?.let { id -> agents.firstOrNull { it.id == id } }
    }

    fun sendOrSteer(text: String) {
        val clean = text.trim()
        val imgB64 = attachedImageBase64
        val imgBmp = attachedImageBmp
        val imgOcr = attachedImageOcr
        val fileName = attachedFileName
        val fileContent = attachedFileContent
        if (clean.isEmpty() && pendingSnap == null && imgB64 == null && fileContent == null) return
        attachedImageBmp = null
        attachedImageBase64 = null
        attachedImageOcr = ""
        attachedFileName = null
        attachedFileSizeLabel = null
        attachedFileContent = null

        val enrichedTask = buildString {
            append(clean.ifBlank { if (fileName != null) "Use the file \"$fileName\" to complete this" else "Analyze the attached photo and help complete the task" })
            if (!fileContent.isNullOrBlank()) {
                append("\n\n[Attached file: ${fileName.orEmpty()}]\n")
                append(fileContent.take(3_500))
            }
        }
        val explicitSnap = pendingSnap ?: if (!imgB64.isNullOrBlank()) {
            ai.sol.next.core.graph.ScreenSnapshot(
                width = imgBmp?.width ?: 1080,
                height = imgBmp?.height ?: 1920,
                imageBase64 = imgB64,
                imageMime = "image/jpeg",
                ocrText = imgOcr,
                qrCodes = emptyList(),
                rustLuma = 0.5f,
                rustEdge = 0.2f,
                captureMs = 1L,
            )
        } else null

        orbitMode = SolOrbitMode.TASK
        activeTab = SolTab.CHAT
        if (isRunning && clean.isNotEmpty() && explicitSnap == null) {
            app.session.steerCurrent(enrichedTask, laneAlias = SolMeshClient.DEFAULT_MODEL)
        } else {
            app.session.submitIntent(enrichedTask, laneAlias = SolMeshClient.DEFAULT_MODEL, explicitSnap = explicitSnap)
        }
    }

    fun submitChatOnlyText(text: String) {
        val clean = text.trim()
        val imgB64 = attachedImageBase64
        val imgOcr = attachedImageOcr
        val fileName = attachedFileName
        val fileContent = attachedFileContent
        if (clean.isEmpty() && imgB64.isNullOrBlank() && fileContent.isNullOrBlank()) return
        attachedImageBmp = null
        attachedImageBase64 = null
        attachedImageOcr = ""
        attachedFileName = null
        attachedFileSizeLabel = null
        attachedFileContent = null

        dismissedChatTurnId = null
        orbitMode = SolOrbitMode.CHAT
        activeTab = SolTab.CHAT
        // SOLOMON FORK: pet-command branch removed; the zero-token built-in launcher below stays.
        if (imgB64 == null && fileContent == null) {
            // Zero-token 0ms direct launcher for Sol Next's built-in open-source OS modules
            val lowerClean = clean.lowercase()
            val launchedBuiltIn: String? = when {
                lowerClean.matches(Regex("""^(打开|开启|进入|启动|切到)?\s*(拨号盘|电话拨号|拨号器|dialer)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.DIALER
                    essentialAppsSheetOpen = true
                    "Opened the built-in dialer 📞"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(计算器|科学计算器|calculator)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.CALCULATOR
                    essentialAppsSheetOpen = true
                    "Opened the built-in scientific calculator 🧮"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(时钟|世界时钟|秒表|倒计时|计时器|clock|timer)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.CLOCK
                    essentialAppsSheetOpen = true
                    "Opened the built-in clock and stopwatch ⏰"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(日历|月历|calendar)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.CALENDAR
                    essentialAppsSheetOpen = true
                    "Opened the built-in calendar 📅"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(录音|录音机|语音备忘录|recorder)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.RECORDER
                    essentialAppsSheetOpen = true
                    "Opened the built-in voice recorder 🎙️"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(手电筒|指南针|水平仪|传感器工具|flashlight|compass)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.TOOLS_SENSORS
                    essentialAppsSheetOpen = true
                    "Opened the flashlight and compass toolbox 🔦"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(浏览器|内置浏览器|隐私浏览器|轻浏览器|browser)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.BROWSER
                    essentialAppsSheetOpen = true
                    "Opened the built-in private browser 🌐"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动)?\s*(文件管理|文件管理器|我的文件|files)$""")) -> {
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.FILES
                    essentialAppsSheetOpen = true
                    "Opened the built-in file manager 📁"
                }


                lowerClean.matches(Regex("""^(打开|开启|进入|启动|查看)?\s*(蓝牙耳机|耳机中心|耳机设置|耳机唤醒|找耳机|bluetooth\s*headset)$""")) -> {
                    bluetoothHeadsetSheetOpen = true
                    "Opened the Bluetooth headset center 🎧"
                }
                lowerClean.matches(Regex("""^(打开|开启|进入|启动|查看|检测)?\s*(电池健康|电池健康度|电池检测|电池诊断|电池状态|电池寿命|battery\s*health)$""")) -> {
                    batteryHealthSheetOpen = true
                    "Opened the battery health check 🔋"
                }

                else -> null
            }
            if (launchedBuiltIn != null) {
                app.tokenSaver.recordExternalZeroTokenSave(650L)
                runCatching { android.widget.Toast.makeText(app, launchedBuiltIn, android.widget.Toast.LENGTH_SHORT).show() }
                return
            }
        }
        app.session.converse(
            text = clean,
            speakReply = voiceState.active || app.settings.voiceAutoSpeak.value,
            attachedImageBase64 = imgB64,
            attachedImageOcr = imgOcr,
            attachedFileName = fileName,
            attachedFileContent = fileContent,
        ) { _, error ->
            if (error == SolMeshClient.MISSING_API_KEY_MESSAGE) {
                app.liveVoice.dismissError()
                settingsInitialSheet = "model"
                activeTab = SolTab.SETTINGS
            }
        }
    }

    fun submitHomeText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        dismissedChatTurnId = null
        activeTab = SolTab.CHAT
        if (orbitMode == SolOrbitMode.TASK || isRunning) {
            sendOrSteer(clean)
        } else {
            submitChatOnlyText(clean)
        }
    }

    fun openVoiceLiveScreen() {
        activeTab = SolTab.VOICE_LIVE
        if (!voiceState.active) {
            onRequestVoice()
        }
    }

    fun toggleInChatSimultaneousVoice() {
        if (voiceState.active) {
            app.liveVoice.stop()
        } else {
            onRequestVoice()
        }
    }

    // Auto-switch to Task Mode when a real phone task starts (keep VOICE_LIVE untouched if user is in Live voice!)
    LaunchedEffect(liveTurn?.id) {
        if (liveTurn?.active == true && !liveTurn.conversational) {
            orbitMode = SolOrbitMode.TASK
            if (activeTab != SolTab.CHAT && activeTab != SolTab.TASKS && activeTab != SolTab.VOICE_LIVE) {
                activeTab = SolTab.CHAT
            }
        }
    }
    val anySheetAbovePip = drawerState.targetValue == DrawerValue.Open ||
        anyOverlaySheetOpen ||
        addCustomModelDialogOpen
    // Cleanly sync floating PiP lifecycle across tab switches, drawer/sheets, async startup, and virtual display close!
    LaunchedEffect(activeTab, vDisplayActive, pipExpanded, pipHidden, isRunning, preparingVirtualDisplay, anySheetAbovePip) {
        val onMainCanvas = activeTab == SolTab.CHAT || activeTab == SolTab.TASKS
        if (!onMainCanvas || anySheetAbovePip) {
            if (pipExpanded) app.session.setVirtualPhoneExpanded(false)
        }
        if (!vDisplayActive && !pipExpanded && !preparingVirtualDisplay) {
            explicitFloatingPip = false
            if (!isRunning && pipHidden) app.session.setVirtualPhoneHidden(false)
        }
    }
    // Viewing a finished task on main screen clears report notification.
    LaunchedEffect(activeTab, sessionTurn?.id, sessionTurn?.active) {
        val t = sessionTurn
        if (activeTab == SolTab.CHAT || activeTab == SolTab.TASKS) {
            ai.sol.next.bg.SolBgTaskService.clearTaskReportNotice(app)
            if (t != null && !t.active) dismissedTaskPillId = t.id
        }
    }
    LaunchedEffect(incomingIntent) {
        if (!incomingIntent.isNullOrBlank()) {
            sendOrSteer(incomingIntent)
            onConsumeIncoming()
        }
    }
    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            if (requestedTab != SolTab.CHAT && requestedTab != SolTab.TASKS) stopIdleVoice()
            activeTab = requestedTab
            onConsumeRequestedTab()
        }
    }
    LaunchedEffect(openDesktopCliInitially) {
        if (openDesktopCliInitially) {
            desktopCliSheetOpen = true
            onConsumeOpenDesktopCli()
        }
    }

    // Notice + Battery cue ONLY — zero automatic ClipboardManager reads (eliminates Android 16 toast spam!).
    val magicCue = remember(permissionRefreshTick, activeTab, isRunning) {
        if (isRunning) null else runCatching {
            val latestNotice = ai.sol.next.personal.SolNoticeListenerService.peekLatestNoticeHint()
            val bm = app.getSystemService(android.os.BatteryManager::class.java)
            val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 1..100 } ?: 100
            SolMagicCueEngine.evaluate(latestNoticeText = latestNotice, clipboardText = "", batteryPct = pct)
        }.getOrNull()
    }
    val activeMagicCue = magicCue?.takeIf { it.payload != dismissedCuePayload }

    val taskPill = sessionTurn?.let { t ->
        when {
            t.active -> SolHomeTaskPill(running = true, title = t.intentText.take(28))
            t.id != dismissedTaskPillId && t.intentText.isNotBlank() -> {
                val preview = t.streamedReply
                    .replace(Regex("""[*#`_>]+"""), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .take(64)
                SolHomeTaskPill(running = false, title = t.intentText.take(28), reportPreview = preview)
            }
            else -> null
        }
    }
    val vsStatus by app.session.virtualScreenStatus.collectAsState()
    val resolvedAppLabel = remember(vsStatus.topAppLabel, vsStatus.topPackage) {
        val raw = vsStatus.topAppLabel.ifBlank {
            if (vsStatus.topPackage.isNotBlank()) friendlyVirtualAppName(vsStatus.topPackage) else ""
        }
        localizeAppLabel(raw)
    }
    val virtualScreen = SolVirtualScreenStatus(
        active = vsStatus.active || vDisplayActive,
        ready = vsStatus.helperConnected && vsStatus.enabled,
        appName = resolvedAppLabel,
    )

    fun showToast(msg: String) {
        runCatching { android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_SHORT).show() }
    }

    fun toggleNotificationReadout() {
        val next = !notificationReadoutEnabled
        app.settings.setNotificationVoiceReadout(next)
        if (next) {
            if (!app.notificationReader.isNotificationAccessEnabled()) {
                showToast("Notification voice readout on - grant Sol Next notification access")
                app.notificationReader.openNotificationAccessSettings()
            } else {
                showToast("✓ Notification voice readout on (auto-reads while driving or resting)")
                app.notificationReader.speakTestSample()
            }
        } else {
            app.notificationReader.stop()
            showToast("Notification voice readout off")
        }
    }

    fun selectGeminiMode(target: SolOrbitMode) {
        orbitMode = target
        activeTab = SolTab.CHAT
        if (target == SolOrbitMode.TASK) {
            // Entering Task Mode prepares the Background Virtual Screen strictly inside Sol Next AND
            // speculatively pre-warms TLS 1.3 + KV Cache prefix + initial UI tree while the user types/speaks!
            app.session.onWakeupPrewarm(source = "task_mode_enter", warmKv = true)
            if (virtualScreen.active) {
                explicitFloatingPip = true
                app.session.setVirtualPhoneHidden(false)
                app.session.setVirtualPhoneExpanded(false)
            } else {
                preparingVirtualDisplay = true
                app.session.setVirtualPhoneHidden(false)
                app.session.prepareTaskVirtualDisplay(expandWhenReady = false) { msg ->
                    preparingVirtualDisplay = false
                    explicitFloatingPip = app.session.virtualDisplayActive.value
                    showToast(msg)
                }
            }
        } else {
            preparingVirtualDisplay = false
            if (pipExpanded) app.session.setVirtualPhoneExpanded(false)
            if (!virtualScreen.active) explicitFloatingPip = false
        }
    }

    fun openFullVirtualOverlay() {
        activeTab = SolTab.CHAT
        app.session.setVirtualPhoneHidden(false)
        if (virtualScreen.active) {
            explicitFloatingPip = true
            app.session.setVirtualPhoneExpanded(true)
        } else {
            preparingVirtualDisplay = true
            showToast("Starting the background virtual display…")
            app.session.prepareTaskVirtualDisplay(expandWhenReady = true) { msg ->
                preparingVirtualDisplay = false
                explicitFloatingPip = app.session.virtualDisplayActive.value
                showToast(msg)
            }
        }
    }

    // System Back: unwind top-most overlay/drawer/dialog first, then sub-screens -> Screen 1 -> stop voice.
    val drawerOpen = drawerState.isOpen
    val backConsumable = pendingDeleteThread != null || pendingDeleteReport != null || editingReportTarget != null ||
        exportingReportTarget != null || addCustomModelDialogOpen || drawerOpen ||
        anyOverlaySheetOpen || activeTab != SolTab.CHAT || voiceState.active
    BackHandler(enabled = backConsumable) {
        when {
            pendingDeleteReport != null -> pendingDeleteReport = null
            exportingReportTarget != null -> exportingReportTarget = null
            editingReportTarget != null -> editingReportTarget = null
            pendingDeleteThread != null -> pendingDeleteThread = null
            addCustomModelDialogOpen -> addCustomModelDialogOpen = false
            drawerOpen -> scope.launch { drawerState.close() }
            essentialAppsSheetOpen -> essentialAppsSheetOpen = false
            batteryHealthSheetOpen -> batteryHealthSheetOpen = false
            bluetoothHeadsetSheetOpen -> bluetoothHeadsetSheetOpen = false
            desktopCliSheetOpen -> desktopCliSheetOpen = false
            reportArchiveSheetOpen -> reportArchiveSheetOpen = false
            connectorPluginsSheetOpen -> connectorPluginsSheetOpen = false
            routinesSheetOpen -> routinesSheetOpen = false
            capabilitySheetOpen -> capabilitySheetOpen = false
            activeTab == SolTab.CONTROL -> activeTab = SolTab.SETTINGS
            activeTab != SolTab.CHAT -> activeTab = SolTab.CHAT
            voiceState.active -> app.liveVoice.stop()
        }
    }

    fun handlePushToFeishu(title: String, reportText: String) {
        if (!connectorCfg.feishuConnected) {
            connectorPluginsSheetOpen = true
            showToast("Set up the Feishu group bot webhook or your own app first")
            return
        }
        showToast("Pushing to Feishu…")
        app.session.pushReportToFeishu(title, reportText) { res ->
            showToast(res.message)
        }
    }

    fun handlePushToWechat(title: String, reportText: String) {
        app.session.pushReportToWechat(title, reportText) { _, msg ->
            showToast(msg)
        }
    }

    fun openTab(tab: SolTab) {
        activeTab = tab
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = activeTab == SolTab.CHAT || activeTab == SolTab.TASKS || drawerOpen,
        scrimColor = DawnTokens.Scrim,
        drawerContent = {
            SolOrbitNavDrawer(
                isDark = isThemeDark,
                mode = orbitMode,
                activeTab = activeTab,
                activeModelName = activeModelName,
                    threads = threads,
                activeThreadId = activeThreadId,
                agents = agents,
                archivedReportCount = archivedReports.size,
                virtualScreenActive = virtualScreen.active,
                taskRunning = sessionTurn?.active == true,
                notificationReadoutEnabled = notificationReadoutEnabled,
                activeRoutineCount = routines.count { it.enabled },
                onCloseDrawer = { scope.launch { drawerState.close() } },
                onOpenLogin = {},
                onSelectMode = { m ->
                    scope.launch { drawerState.close() }
                    selectGeminiMode(m)
                },
                onNewChat = {
                    if (pipExpanded) app.session.setVirtualPhoneExpanded(false)
                    app.conversations.createNewThread()
                    openTab(SolTab.CHAT)
                },
                onOpenLibrary = {
                    scope.launch { drawerState.close() }
                    reportArchiveSheetOpen = true
                },
                onSelectTab = ::openTab,
                onOpenVirtualScreen = {
                    scope.launch { drawerState.close() }
                    orbitMode = SolOrbitMode.TASK
                    openFullVirtualOverlay()
                },
                onOpenOrbitVoice = {
                    scope.launch { drawerState.close() }
                    openVoiceLiveScreen()
                },
                onToggleNotificationReadout = {
                    scope.launch { drawerState.close() }
                    toggleNotificationReadout()
                },
                onOpenAutomations = {
                    openTab(SolTab.TASK_CENTER)
                },
                onOpenOpenMedia = {},
                onOpenOpenMap = {},
                onOpenOfficeWps = {},
                onOpenCarDriving = {},
                onOpenBluetoothHeadset = {
                    scope.launch { drawerState.close() }
                    bluetoothHeadsetSheetOpen = true
                },
                onOpenBatteryHealth = {
                    scope.launch { drawerState.close() }
                    batteryHealthSheetOpen = true
                },
                onOpenEssentialApps = {
                    scope.launch { drawerState.close() }
                    essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.DIALER
                    essentialAppsSheetOpen = true
                },
                onOpenThemeStudio = {},
                onLaunchGem = { gem ->
                    initialAgentId = gem.id
                    openTab(SolTab.AGENTS)
                },
                onSelectThread = { id ->
                    if (pipExpanded) app.session.setVirtualPhoneExpanded(false)
                    app.conversations.selectThread(id)
                    openTab(SolTab.CHAT)
                },
                onRequestDeleteThread = { th ->
                    if (th.turns.isEmpty()) {
                        app.conversations.deleteThread(th.id)
                    } else {
                        pendingDeleteThread = th
                    }
                },
            )
        },
    ) {
        val rootBgPalette = ai.sol.next.canvas.orbit.rememberOrbitPalette(isThemeDark)
        Box(Modifier.fillMaxSize().background(rootBgPalette.bg)) {
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    val forward = targetState.depth() >= initialState.depth()
                    val dir = if (forward) 1 else -1
                    (
                        slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { w -> dir * w / 5 } +
                            fadeIn(tween(210, delayMillis = 20)) +
                            scaleIn(tween(260), initialScale = if (forward) 0.985f else 1.015f)
                        ).togetherWith(
                        slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { w -> -dir * w / 8 } +
                            fadeOut(tween(160)) +
                            scaleOut(tween(220), targetScale = if (forward) 1.01f else 0.985f),
                    )
                },
                label = "orbit_screens",
            ) { tab ->
                when (tab) {
                    // --- Unified Sol Next Workspace (`对话 | 任务` + Top-Left Model Dropdown + Virtual Screen + On-Device Realtime Voice) ---
                    SolTab.CHAT, SolTab.TASKS -> SolOrbitMainScreen(
                        isDark = isThemeDark,
                        mode = orbitMode,
                        onSelectMode = ::selectGeminiMode,
                        activeModelName = activeModelName,
                        activeProfileId = activeModelProfileId,
                        customProfiles = customModelProfiles,
                        deepseekEffort = deepseekEffort,
                                    activeThreadId = activeThreadId,
                        taskPill = taskPill,
                        persistedTurns = persistedTurns,
                        liveTurn = liveTurn,
                        chatTurn = chatTurn,
                        richGenUi = richGenUi,
                        virtualScreen = virtualScreen,
                        virtualFrameFlow = app.session.virtualPhoneFrames,
                        showInlineVirtualCard = false,
                        activeAgent = activeAgent,
                        agents = agents,
                        onSelectAgent = { agId ->
                            app.session.setActiveAgent(agId)
                            if (agId == null) {
                                showToast("Exited the dedicated agent")
                            } else {
                                val nm = agents.firstOrNull { it.id == agId }?.name.orEmpty()
                                if (nm.isNotBlank()) showToast("✓ Switched agent to \"$nm\"")
                            }
                        },
                        attachedImage = attachedImageBmp,
                        attachedImageBusy = attachedImageBusy,
                        attachedFileName = attachedFileName,
                        attachedFileSizeLabel = attachedFileSizeLabel,
                        onRemoveAttachedImage = {
                            attachedImageBmp = null
                            attachedImageBase64 = null
                            attachedImageOcr = ""
                        },
                        onRemoveAttachedFile = {
                            attachedFileName = null
                            attachedFileSizeLabel = null
                            attachedFileContent = null
                        },
                        voiceState = voiceState,
                        micAmplitudeFlow = app.liveVoice.micAmplitudeFlow,
                        aiAmplitudeFlow = app.liveVoice.aiAmplitudeFlow,
                        micMuted = micMuted,
                        onOpenDrawer = {
                            scope.launch { drawerState.open() }
                        },
                        onNewChat = {
                            if (pipExpanded) app.session.setVirtualPhoneExpanded(false)
                            app.conversations.createNewThread()
                            activeTab = SolTab.CHAT
                        },
                        onOpenAccount = {},
                        onOpenReportArchive = { reportArchiveSheetOpen = true },
                        onSelectProfile = { id ->
                            app.settings.selectModelProfile(id)
                            // Pre-warm DNS + TLS 1.3 + HTTP/2 immediately for ANY newly selected custom/BYOK model!
                            app.appScope.launch(Dispatchers.IO) { runCatching { app.mesh.warmConnections() } }
                            val label = when (id) {
                                ai.sol.next.settings.SolSettingsStore.BUILTIN_DEEPSEEK_FLASH -> "DeepSeek Flash (lowest thinking)"
                                ai.sol.next.settings.SolSettingsStore.BUILTIN_DEEPSEEK_PRO -> "DeepSeek Pro (deep thinking)"
                                else -> customModelProfiles.firstOrNull { it.id == id }?.displayName ?: "Custom model"
                            }
                            showToast("Switched model: $label")
                        },
                        onDeleteCustomProfile = { id ->
                            app.settings.deleteCustomModelProfile(id)
                            showToast("Custom model deleted")
                        },
                        onRequestAddCustomModel = {
                            editingCustomProfile = null
                            addCustomModelDialogOpen = true
                        },
                        onOpenModelSettings = {
                            settingsInitialSheet = "model"
                            activeTab = SolTab.SETTINGS
                        },
                        onSelectQuickEffort = { eff ->
                            app.settings.setDeepseekEffort(eff)
                            showToast(if (eff == "low") "Switched to lowest thinking (fastest)" else "Switched to deep thinking")
                        },
                        onQuickSwitchModelId = { profileId, newModelId ->
                            val updated = app.settings.quickSwitchModelId(profileId, newModelId)
                            if (updated != null) {
                                showToast("✓ Switched model to \"${updated.modelId}\"")
                            }
                        },
                        onEditCustomProfile = { profile ->
                            editingCustomProfile = profile
                            addCustomModelDialogOpen = true
                        },
                        onOpenPlusMenu = { capabilitySheetOpen = true },
                        onSubmitChat = ::submitChatOnlyText,
                        onSubmitTask = ::sendOrSteer,
                        onStopCurrent = { app.session.stopCurrent() },
                        onOpenVirtualPhoneOverlay = {
                            orbitMode = SolOrbitMode.TASK
                            openFullVirtualOverlay()
                        },
                        onBringVirtualToMain = {
                            app.session.bringVirtualPhoneToFront()
                            app.session.setVirtualPhoneExpanded(false)
                        },
                        onCloseVirtualDisplay = {
                            app.session.closeVirtualDisplay()
                            explicitFloatingPip = false
                        },
                        runningParallelCount = 0,
                        onOpenParallelTasks = {},
                        onOpenDesktopCli = { desktopCliSheetOpen = true },
                        onOpenKnowledgeVault = {},
                        nowPlayingTitle = null,
                        nowPlayingActive = false,
                        onToggleMusicPlayPause = {},
                        onNextMusicTrack = {},
                        onOpenCarDriving = {},
                        onOpenBluetoothHeadset = { bluetoothHeadsetSheetOpen = true },
                        onOpenBatteryHealth = { batteryHealthSheetOpen = true },
                        onOpenEssentialApp = { key ->
                            essentialInitialApp = when (key) {
                                "dialer" -> ai.sol.next.osapps.EssentialAppKind.DIALER
                                "calculator" -> ai.sol.next.osapps.EssentialAppKind.CALCULATOR
                                "clock" -> ai.sol.next.osapps.EssentialAppKind.CLOCK
                                "calendar" -> ai.sol.next.osapps.EssentialAppKind.CALENDAR
                                "recorder" -> ai.sol.next.osapps.EssentialAppKind.RECORDER
                                "sensors" -> ai.sol.next.osapps.EssentialAppKind.TOOLS_SENSORS
                                "browser" -> ai.sol.next.osapps.EssentialAppKind.BROWSER
                                "files" -> ai.sol.next.osapps.EssentialAppKind.FILES
                                else -> ai.sol.next.osapps.EssentialAppKind.DIALER
                            }
                            essentialAppsSheetOpen = true
                        },
                        onToggleInChatVoice = ::toggleInChatSimultaneousVoice,
                        onOpenOrbitVoice = ::openVoiceLiveScreen,
                        onToggleVoiceMute = {
                            val m = app.liveVoice.toggleMicMuted()
                            showToast(if (m) "Microphone muted" else "Microphone unmuted")
                        },
                        onStopVoice = {
                            app.liveVoice.stop()
                            app.liveVoice.setMicMuted(false)
                        },
                        onSpeakReply = { txt -> app.voiceSpeaker.speak(txt, force = true) },
                        onCopyText = { txt ->
                            val cm = app.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("sol_reply", txt))
                            showToast("Copied to clipboard")
                        },
                        onFeedback = { intent, positive ->
                            if (positive) {
                                runCatching {
                                    app.titansMemory.observeAndMemorize(
                                        topic = "Positive feedback preference",
                                        content = "User liked the reply style and result for \"${intent.take(36)}\"",
                                        category = "Preference",
                                    )
                                }
                            }
                            showToast(if (positive) "Thanks - preference saved" else "Feedback saved - tap refresh to retry")
                        },
                        onRegenerate = { prompt, isTask ->
                            if (isTask) sendOrSteer(prompt) else submitChatOnlyText(prompt)
                        },
                        onPushToFeishu = ::handlePushToFeishu,
                        onPushToWechat = ::handlePushToWechat,
                        onExportReport = { title, body ->
                            exportingReportTarget = ai.sol.next.core.chat.SolTaskReportStore.TaskReportRecord(
                                id = "chat_exp",
                                threadId = activeThreadId,
                                roundIndex = persistedTurns.size.coerceAtLeast(1),
                                title = title,
                                reportText = body,
                            )
                        },
                        onSaveRoutine = { title, intent ->
                            val res = app.routineStore.upsert(
                                ai.sol.next.personal.SolRoutine(
                                    id = "",
                                    title = title.ifBlank { intent.take(18) },
                                    prompt = intent,
                                    hour = 9,
                                    minute = 0,
                                    repeatDaily = true,
                                    enabled = true,
                                ),
                            )
                            when (res) {
                                is ai.sol.next.personal.SolRoutineStore.UpsertResult.Saved -> {
                                    ai.sol.next.personal.SolRoutineScheduler.schedule(app, res.routine)
                                    showToast("✓ Set as a daily 09:00 scheduled task")
                                }
                                is ai.sol.next.personal.SolRoutineStore.UpsertResult.Rejected -> showToast(res.reason)
                            }
                        },
                        onSaveSkill = { title, intent, logs ->
                            app.teachRepeat.captureFromCompletedTask(title = title, intent = intent, stepLogs = logs)
                            showToast("✓ Saved as a reusable automation skill")
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // --- Sol Next Full-Screen Realtime Voice (with Chat/Task Mode Toggle + Simultaneous Task & Virtual Screen Preview) ---
                    SolTab.VOICE_LIVE -> SolOrbitLiveVoiceScreen(
                        mode = orbitMode,
                        onSelectMode = { orbitMode = it },
                        voiceState = voiceState,
                        micAmplitudeFlow = app.liveVoice.micAmplitudeFlow,
                        aiAmplitudeFlow = app.liveVoice.aiAmplitudeFlow,
                        micMuted = micMuted,
                        speakerOn = speakerOn,
                        liveTurn = liveTurn,
                        virtualScreen = virtualScreen,
                        virtualFrameFlow = app.session.virtualPhoneFrames,
                        onToggleMute = {
                            val m = app.liveVoice.toggleMicMuted()
                            showToast(if (m) "Microphone muted" else "Microphone unmuted")
                        },
                        onToggleSpeaker = {
                            val sp = app.liveVoice.toggleSpeakerphone()
                            showToast(if (sp) "Switched to speaker" else "Switched to earpiece/headset")
                        },
                        onTogglePauseResume = onToggleDuplex,
                        onOpenVirtualScreenInChat = {
                            // Keep simultaneous voice running while switching to Task Mode + Virtual Screen!
                            orbitMode = SolOrbitMode.TASK
                            openFullVirtualOverlay()
                        },
                        onReturnToChatKeepingVoice = {
                            activeTab = SolTab.CHAT
                        },
                        onStopCurrentTask = {
                            app.session.stopCurrent()
                            showToast("Current task stopped")
                        },
                        onSteerVoiceTask = { steer ->
                            sendOrSteer(steer)
                        },
                        onCommitRecordingNow = {
                            app.liveVoice.commitCurrentRecording()
                        },
                        onOpenModelSettings = {
                            app.liveVoice.stop()
                            settingsInitialSheet = "model"
                            activeTab = SolTab.SETTINGS
                        },
                        onHangUp = {
                            app.liveVoice.stop()
                            app.liveVoice.setMicMuted(false)
                            activeTab = SolTab.CHAT
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // --- Native Material 3: 已安排 & 任务中心 ---
                    SolTab.TASK_CENTER -> ai.sol.next.canvas.orbit.SolOrbitScheduledScreen(
                        isDark = isThemeDark,
                        liveTurn = liveTurn,
                        centerTasks = centerTasks,
                        routines = routines,
                        threads = threads,
                        onBack = { activeTab = SolTab.CHAT },
                        onCreateTask = { title, prompt, runNow ->
                            val created = app.taskCenterStore.addTask(
                                title = title,
                                subtitle = prompt.take(32),
                                prompt = prompt,
                                status = if (runNow) ai.sol.next.personal.SolTaskCenterStore.TaskStatus.RUNNING
                                else ai.sol.next.personal.SolTaskCenterStore.TaskStatus.PENDING,
                            )
                            if (runNow) {
                                sendOrSteer(created.prompt)
                            } else {
                                showToast("✓ Added to the task queue")
                            }
                        },
                        onCreateRoutine = { title, prompt, hour, minute, repeatDaily ->
                            val res = app.routineStore.upsert(
                                ai.sol.next.personal.SolRoutine(
                                    id = "",
                                    title = title,
                                    prompt = prompt,
                                    hour = hour,
                                    minute = minute,
                                    repeatDaily = repeatDaily,
                                    enabled = true,
                                ),
                            )
                            when (res) {
                                is ai.sol.next.personal.SolRoutineStore.UpsertResult.Saved -> {
                                    ai.sol.next.personal.SolRoutineScheduler.schedule(app, res.routine)
                                    showToast("✓ Created daily scheduled task %02d:%02d".format(hour, minute))
                                    null
                                }
                                is ai.sol.next.personal.SolRoutineStore.UpsertResult.Rejected -> res.reason
                            }
                        },
                        onCreateGoalRoutine = { title, prompt, hour, minute, intervalMinutes, targetDays, isGoal ->
                            val res = app.routineStore.upsert(
                                ai.sol.next.personal.SolRoutine(
                                    id = "",
                                    title = title,
                                    prompt = prompt,
                                    hour = hour,
                                    minute = minute,
                                    repeatDaily = intervalMinutes <= 0,
                                    enabled = true,
                                    mode = if (isGoal) ai.sol.next.personal.SolRoutine.MODE_GOAL else ai.sol.next.personal.SolRoutine.MODE_SCHEDULE,
                                    intervalMinutes = intervalMinutes,
                                    targetDays = targetDays,
                                ),
                            )
                            when (res) {
                                is ai.sol.next.personal.SolRoutineStore.UpsertResult.Saved -> {
                                    ai.sol.next.personal.SolRoutineScheduler.schedule(app, res.routine)
                                    showToast(if (isGoal) "✓ Long-term autonomous goal started, self-healing guard ready" else "✓ Automation routine started")
                                    null
                                }
                                is ai.sol.next.personal.SolRoutineStore.UpsertResult.Rejected -> res.reason
                            }
                        },
                        onToggleRoutine = { id, enabled ->
                            val updated = app.routineStore.toggle(id, enabled)
                            if (updated != null && enabled) {
                                ai.sol.next.personal.SolRoutineScheduler.schedule(app, updated)
                            } else {
                                ai.sol.next.personal.SolRoutineScheduler.cancel(app, id)
                            }
                        },
                        onDeleteRoutine = { id ->
                            ai.sol.next.personal.SolRoutineScheduler.cancel(app, id)
                            app.routineStore.delete(id)
                            showToast("Scheduled task deleted")
                        },
                        onRunTaskNow = { centerId, prompt ->
                            if (centerId != null) {
                                app.taskCenterStore.updateStatus(
                                    centerId,
                                    ai.sol.next.personal.SolTaskCenterStore.TaskStatus.RUNNING,
                                    progressPct = 25,
                                )
                            }
                            sendOrSteer(prompt)
                        },
                        onOpenLiveTask = {
                            orbitMode = SolOrbitMode.TASK
                            activeTab = SolTab.CHAT
                        },
                        onOpenReportArchive = { reportArchiveSheetOpen = true },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // --- 100% Native Material 3: 智能体管理器 ---
                    SolTab.AGENTS -> ai.sol.next.canvas.orbit.SolOrbitAgentsScreen(
                        isDark = isThemeDark,
                        agents = agents,
                        activeAgentId = activeAgentId,
                        initialSelectedAgentId = initialAgentId,
                        onConsumeInitialAgent = { initialAgentId = null },
                        onBack = { activeTab = SolTab.CHAT },
                        onCreateAgent = { name, sub, cat, inst ->
                            app.agentPersonaStore.createCustomAgent(name, sub, cat, inst)
                            showToast("✓ Created dedicated agent \"$name\"")
                        },
                        onUpdateAgent = { id, name, sub, cat, inst ->
                            app.agentPersonaStore.updateCustomAgent(id, name, sub, cat, inst)
                            showToast("✓ Updated agent \"$name\"")
                        },
                        onDeleteAgent = { id ->
                            if (activeAgentId == id) app.session.setActiveAgent(null)
                            app.agentPersonaStore.deleteCustomAgent(id)
                            showToast("Custom agent deleted")
                        },
                        onLaunchAgent = { ag, userInput ->
                            app.session.setActiveAgent(ag.id)
                            app.conversations.createNewThread()
                            val cleanPrompt = if (userInput.isBlank()) {
                                ag.starterPrompts.firstOrNull() ?: app.agentPersonaStore.buildLaunchPrompt(ag, "")
                            } else {
                                userInput
                            }
                            showToast("✓ Bound agent \"${ag.name}\"")
                            submitChatOnlyText(cleanPrompt)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // --- 100% Native Material 3: 扩展与工具 ---
                    SolTab.TOOLBOX -> ai.sol.next.canvas.orbit.SolOrbitExtensionsScreen(
                        isDark = isThemeDark,
                        notificationReadoutEnabled = notificationReadoutEnabled,
                        virtualScreenActive = virtualScreen.active,
                        autoAnswerActive = false,
                        braveSearchReady = ai.sol.next.settings.SolModelCredentials.hasBraveSearchKey(),
                        archivedReportCount = archivedReports.size,
                        onBack = { activeTab = SolTab.CHAT },
                        onOpenVirtualScreen = { selectGeminiMode(SolOrbitMode.TASK) },
                        onOpenPhoneCall = {},
                        onToggleNotificationReadout = ::toggleNotificationReadout,
                        onQuickWebSearch = {
                            orbitMode = SolOrbitMode.CHAT
                            activeTab = SolTab.CHAT
                            submitChatOnlyText("Search the web for today's most important tech and AI news and summarize the key points")
                        },
                        onOpenScreenRecognize = {
                            orbitMode = SolOrbitMode.TASK
                            activeTab = SolTab.CHAT
                            app.session.runScreenTranslateOrSummary(translate = false)
                        },
                        onOpenFileArchive = { reportArchiveSheetOpen = true },
                        onOpenFrontierHub = {},
                        onOpenConnectors = { connectorPluginsSheetOpen = true },
                        onOpenOpenMedia = {},
                        onOpenOpenMap = {},
                        onOpenOfficeWps = {},
                        onOpenCarDriving = {},
                        onOpenBluetoothHeadset = { bluetoothHeadsetSheetOpen = true },
                        onOpenBatteryHealth = { batteryHealthSheetOpen = true },
                        onOpenEssentialApps = {
                            essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.DIALER
                            essentialAppsSheetOpen = true
                        },
                        onOpenThemeStudio = {},
                        modifier = Modifier.fillMaxSize(),
                    )

                    // --- Native Material 3: 已保存的信息（记忆与知识） ---
                    SolTab.MEMORY -> ai.sol.next.canvas.orbit.SolOrbitMemoryScreen(
                        isDark = isThemeDark,
                        app = app,
                        onBack = { activeTab = SolTab.CHAT },
                        onSelectThread = { thId ->
                            if (pipExpanded) app.session.setVirtualPhoneExpanded(false)
                            app.conversations.selectThread(thId)
                            activeTab = SolTab.CHAT
                        },
                        onOpenReportArchive = { reportArchiveSheetOpen = true },
                        modifier = Modifier.fillMaxSize(),
                    )


                    // --- Native Material 3: 设置 ---
                    SolTab.SETTINGS -> ai.sol.next.canvas.orbit.SolOrbitSettingsScreen(
                        isDark = isThemeDark,
                        app = app,
                        onBack = { activeTab = SolTab.CHAT },
                        onOpenLogin = {},
                        onRequestAddCustomModel = {
                            editingCustomProfile = null
                            addCustomModelDialogOpen = true
                        },
                        onEditCustomProfile = { profile ->
                            editingCustomProfile = profile
                            addCustomModelDialogOpen = true
                        },
                        onOpenPermissionsHub = { activeTab = SolTab.CONTROL },
                        onOpenConnectorPlugins = { connectorPluginsSheetOpen = true },
                        onOpenReportArchive = { reportArchiveSheetOpen = true },
                        onOpenFrontierHub = {},
                        onOpenRoutines = { activeTab = SolTab.TASK_CENTER },
                        onOpenMemory = { activeTab = SolTab.MEMORY },
                        onOpenCallCenter = {},
                        onOpenStarPet = {},
                        onOpenSuperHub = {},
                        onOpenDesktopCli = { desktopCliSheetOpen = true },
                        onOpenGitHub = {},
                        onOpenKnowledgeVault = {},
                        onOpenThemeStudio = {},
                        onOpenCarDriving = {},
                        onOpenBluetoothHeadset = { bluetoothHeadsetSheetOpen = true },
                        onOpenBatteryHealth = { batteryHealthSheetOpen = true },
                        permissionRefreshTick = permissionRefreshTick,
                        initialSheet = settingsInitialSheet,
                        onConsumeInitialSheet = { settingsInitialSheet = null },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // --- Native Material 3: 权限与无线调试 ---
                    SolTab.CONTROL -> ai.sol.next.canvas.orbit.SolOrbitPermissionsScreen(
                        isDark = isThemeDark,
                        app = app,
                        osConnected = osConnected,
                        permissionRefreshTick = permissionRefreshTick,
                        onBack = { activeTab = SolTab.SETTINGS },
                        onRequestMicPermission = onRequestAllRuntimePermissions,
                        onRequestCallPermissions = {},
                        onStartWirelessPairing = onStartWirelessPairing,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Floating Interactive Virtual Phone PiP — strictly shown ONLY in Task Mode (or while a task runs / expanded)
            // when a live virtual display or explicit expanded session exists, keeping Chat Mode (`对话`) 100% unobstructed!
            val showVirtualPip = (activeTab == SolTab.CHAT || activeTab == SolTab.TASKS) &&
                (orbitMode == SolOrbitMode.TASK || isRunning || pipExpanded) &&
                ((vDisplayActive && (explicitFloatingPip || isRunning || orbitMode == SolOrbitMode.TASK)) || pipExpanded)
            if (showVirtualPip) {
                val overlayDensity = androidx.compose.ui.platform.LocalDensity.current
                val composerHasExtraRow = attachedImageBmp != null ||
                    attachedImageBusy ||
                    attachedFileName != null ||
                    activeAgent != null
                val pipTopChromeDp = 60.dp
                val pipBottomChromeDp = 128.dp +
                    (if (voiceState.active) 62.dp else 0.dp) +
                    (if (composerHasExtraRow) 40.dp else 0.dp)
                val anyModalAbovePip = anySheetAbovePip ||
                    pendingConfirm != null ||
                    pendingDeleteThread != null ||
                    pendingDeleteReport != null ||
                    editingReportTarget != null ||
                    exportingReportTarget != null
                SolVirtualPhoneOverlay(
                    app = app,
                    topInsetPx = with(overlayDensity) { pipTopChromeDp.toPx() },
                    bottomInsetPx = with(overlayDensity) { pipBottomChromeDp.toPx() },
                    backHandlingEnabled = !anyModalAbovePip,
                    onCloseVirtualDisplay = {
                        app.session.closeVirtualDisplay()
                        explicitFloatingPip = false
                    },
                    onToast = ::showToast,
                )
            }


            // Native Material 3 Model & Provider Studio Sheet (Sub2API / New API / 深度链接 Import / Subscription OAuth)
            if (addCustomModelDialogOpen) {
                val targetEdit = editingCustomProfile
                ai.sol.next.canvas.orbit.OrbitAddCustomModelDialog(
                    palette = ai.sol.next.canvas.orbit.rememberOrbitPalette(isThemeDark),
                    editingProfile = targetEdit,
                    onDismiss = {
                        addCustomModelDialogOpen = false
                        editingCustomProfile = null
                    },
                    onSave = { name, url, mdl, key, eff, authMode, subProvider, proto, cachedModels ->
                        if (targetEdit != null) {
                            app.settings.updateCustomModelProfile(
                                profileId = targetEdit.id,
                                displayName = name,
                                baseUrl = url,
                                modelId = mdl,
                                apiKey = key,
                                effort = eff,
                                authMode = authMode,
                                subscriptionProvider = subProvider,
                                protocol = proto,
                                cachedModels = cachedModels,
                                activateNow = true,
                            )
                            showToast("✓ Updated and enabled \"$name · $mdl\"")
                        } else {
                            app.settings.addCustomModelProfile(
                                displayName = name,
                                baseUrl = url,
                                modelId = mdl,
                                apiKey = key,
                                effort = eff,
                                activateNow = true,
                                authMode = authMode,
                                subscriptionProvider = subProvider,
                                protocol = proto,
                                cachedModels = cachedModels,
                            )
                            showToast("✓ Added and switched to \"$name · $mdl\"")
                        }
                        addCustomModelDialogOpen = false
                        editingCustomProfile = null
                    },
                )
            }

            // Native Material 3 `+` ModalBottomSheet (Attachments + Quick Tools)
            if (capabilitySheetOpen) {
                ai.sol.next.canvas.orbit.OrbitPlusToolsBottomSheet(
                    palette = ai.sol.next.canvas.orbit.rememberOrbitPalette(isThemeDark),
                    virtualScreenActive = virtualScreen.active,
                    notificationReadoutEnabled = notificationReadoutEnabled,
                    onDismiss = { capabilitySheetOpen = false },
                    onPickPhoto = {
                        runCatching {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        }.onFailure { showToast("Could not open the system gallery") }
                    },
                    onPickFile = {
                        runCatching { filePickerLauncher.launch("*/*") }
                            .onFailure { showToast("Could not open the system file picker") }
                    },
                    onOpenVirtualScreen = {
                        orbitMode = SolOrbitMode.TASK
                        openFullVirtualOverlay()
                    },
                    onToggleLiveVoice = ::toggleInChatSimultaneousVoice,
                    onToggleNotificationReadout = ::toggleNotificationReadout,
                    onOpenPhoneCall = {},
                    onOpenRoutines = { activeTab = SolTab.TASK_CENTER },
                    onOpenFrontierHub = {},
                    onOpenReportArchive = { reportArchiveSheetOpen = true },
                    onOpenConnectors = { connectorPluginsSheetOpen = true },
                    onOpenToolbox = { activeTab = SolTab.TOOLBOX },
                    onOpenOpenMedia = {},
                    onOpenOpenMap = {},
                    onOpenOfficeWps = {},
                    onOpenCarDriving = {},
                    onOpenBluetoothHeadset = { bluetoothHeadsetSheetOpen = true },
                    onOpenBatteryHealth = { batteryHealthSheetOpen = true },
                    onOpenEssentialApps = {
                        essentialInitialApp = ai.sol.next.osapps.EssentialAppKind.DIALER
                        essentialAppsSheetOpen = true
                    },
                    onOpenThemeStudio = {},
                )
            }


            if (desktopCliSheetOpen) {
                ai.sol.next.bridge.SolDesktopCodingSheet(
                    app = app,
                    isDark = isThemeDark,
                    onDismiss = { desktopCliSheetOpen = false },
                )
            }


            if (batteryHealthSheetOpen) {
                ai.sol.next.battery.SolBatteryHealthSheet(
                    app = app,
                    isDark = isThemeDark,
                    onDismiss = { batteryHealthSheetOpen = false },
                    onAskSolAi = { prompt ->
                        batteryHealthSheetOpen = false
                        orbitMode = SolOrbitMode.CHAT
                        activeTab = SolTab.CHAT
                        submitChatOnlyText(prompt)
                    },
                )
            }

            if (bluetoothHeadsetSheetOpen) {
                ai.sol.next.bluetooth.SolBluetoothHeadsetSheet(
                    app = app,
                    isDark = isThemeDark,
                    onDismiss = { bluetoothHeadsetSheetOpen = false },
                    onStartVoiceChat = {
                        bluetoothHeadsetSheetOpen = false
                        openVoiceLiveScreen()
                    },
                )
            }

            if (essentialAppsSheetOpen) {
                ai.sol.next.osapps.SolEssentialAppsSheet(
                    app = app,
                    isDark = isThemeDark,
                    initialApp = essentialInitialApp,
                    onDismiss = { essentialAppsSheetOpen = false },
                    onAskSolSummarizeUrl = { url ->
                        essentialAppsSheetOpen = false
                        orbitMode = SolOrbitMode.CHAT
                        activeTab = SolTab.CHAT
                        submitChatOnlyText("Quickly read and summarize the key points of this page: $url")
                    },
                    onCrawlUrlMedia = { _ -> },
                    onPlaceAiCall = { _ -> },
                )
            }

            // Permanent Searchable Multi-Round Task Report Archive Sheet
            SolTaskReportArchiveSheet(
                visible = reportArchiveSheetOpen,
                activeThreadId = activeThreadId,
                reports = archivedReports,
                onDismiss = { reportArchiveSheetOpen = false },
                onCopyReport = { txt ->
                    val cm = app.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("sol_report", txt))
                    showToast("Full report copied to clipboard")
                },
                onSpeakReport = { txt -> app.voiceSpeaker.speak(txt, force = true) },
                onMergeThreadReports = {
                    activeTab = SolTab.TASKS
                    app.session.mergeThreadReports(activeThreadId)
                },
                onFollowUpReport = { rec ->
                    sendOrSteer("Look up my saved round ${rec.roundIndex} task report \"${rec.title.take(28)}\" (ID ${rec.id}) and continue with deeper analysis and next steps")
                },
                onPushToFeishu = ::handlePushToFeishu,
                onPushToWechat = ::handlePushToWechat,
                onEditReport = { rec ->
                    editingReportThreadId = rec.threadId
                    editingReportTarget = Triple(rec.id, rec.title, rec.reportText)
                },
                onExportSingleReport = { rec ->
                    exportingReportTarget = rec
                },
                onBatchExportReports = { list, heading ->
                    val md = ai.sol.next.core.chat.SolTaskReportStore.formatMarkdownBatch(list, heading)
                    val fileName = ai.sol.next.core.chat.SolTaskReportStore.suggestedExportFileName(heading, "md")
                    val res = ai.sol.next.personal.SolReportExporter.exportToDownloads(app, fileName, "text/markdown", md)
                    showToast(res.message)
                },
                onRequestDeleteReport = { rec ->
                    pendingDeleteReport = rec.id to "Round ${rec.roundIndex} · ${rec.title}"
                },
            )

            // Free Report Editor & AI Rewrite Dialog
            editingReportTarget?.let { (repId, repTitle, repBody) ->
                SolReportEditorDialog(
                    initialTitle = repTitle,
                    initialBody = repBody,
                    onDismiss = { editingReportTarget = null },
                    onSave = { newTitle, newBody ->
                        val ok = app.session.updateReportContent(repId, editingReportThreadId, newTitle, newBody)
                        editingReportTarget = null
                        showToast(if (ok) "✓ Report changes saved" else "Save failed")
                    },
                    onAiRewrite = { t, b, inst, onDone ->
                        app.session.rewriteReportWithAi(t, b, inst, onDone)
                    },
                )
            }

            // Report Export & Share Format Dialog (.md / .txt / .html / Native Share)
            exportingReportTarget?.let { rec ->
                SolReportExportDialog(
                    reportTitle = rec.title,
                    onDismiss = { exportingReportTarget = null },
                    onExportMarkdown = {
                        val content = ai.sol.next.core.chat.SolTaskReportStore.formatMarkdownSingle(rec)
                        val name = ai.sol.next.core.chat.SolTaskReportStore.suggestedExportFileName(rec.title, "md")
                        val res = ai.sol.next.personal.SolReportExporter.exportToDownloads(app, name, "text/markdown", content)
                        showToast(res.message)
                    },
                    onExportPlainText = {
                        val content = ai.sol.next.core.chat.SolTaskReportStore.formatPlainTextSingle(rec)
                        val name = ai.sol.next.core.chat.SolTaskReportStore.suggestedExportFileName(rec.title, "txt")
                        val res = ai.sol.next.personal.SolReportExporter.exportToDownloads(app, name, "text/plain", content)
                        showToast(res.message)
                    },
                    onExportHtml = {
                        val content = ai.sol.next.core.chat.SolTaskReportStore.formatHtmlSingle(rec)
                        val name = ai.sol.next.core.chat.SolTaskReportStore.suggestedExportFileName(rec.title, "html")
                        val res = ai.sol.next.personal.SolReportExporter.exportToDownloads(app, name, "text/html", content)
                        showToast(res.message)
                    },
                    onShareFile = {
                        val content = ai.sol.next.core.chat.SolTaskReportStore.formatMarkdownSingle(rec)
                        val name = ai.sol.next.core.chat.SolTaskReportStore.suggestedExportFileName(rec.title, "md")
                        ai.sol.next.personal.SolReportExporter.shareAsFile(app, name, "text/markdown", content, rec.title)
                    },
                )
            }

            // Confirm Report Deletion Dialog (Native Material 3 Light/Dark)
            val m3Pal = ai.sol.next.canvas.orbit.rememberOrbitPalette(isThemeDark)
            pendingDeleteReport?.let { (repId, repTitle) ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { pendingDeleteReport = null },
                    containerColor = if (m3Pal.isDark) m3Pal.surface else Color.White,
                    title = {
                        Text(
                            text = "Delete report history document",
                            style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
                            color = m3Pal.ink,
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "This cannot be undone. Delete it?",
                                style = SolType.Micro.copy(fontSize = 13.sp),
                                color = m3Pal.ink3,
                            )
                            Text(
                                text = "「${repTitle.take(60)}」",
                                style = SolType.Body.copy(fontSize = 14.sp),
                                color = m3Pal.ink2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { pendingDeleteReport = null }) {
                            Text("Keep")
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                val deleted = app.session.deleteArchivedReport(repId)
                                pendingDeleteReport = null
                                showToast(if (deleted) "Report history document deleted" else "That report is not in the archive or was already removed")
                            },
                        ) {
                            Text("Confirm delete", color = m3Pal.red, fontWeight = FontWeight.SemiBold)
                        }
                    },
                )
            }

            // Encrypted WeChat / WeCom & Feishu / Lark Connector Plugin Manager Sheet
            SolConnectorPluginsSheet(
                visible = connectorPluginsSheetOpen,
                app = app,
                onDismiss = { connectorPluginsSheetOpen = false },
            )


            // Sensitive Operation & Sensitive App Confirmation Dialog (Native Material 3 Light/Dark)
            val confirm = pendingConfirm
            if (confirm != null) {
                val category = remember(confirm.id) {
                    ai.sol.next.core.agent.SolSensitiveGuard.inferCategory(confirm.title, confirm.detail)
                }
                val accentColor = when (category) {
                    ai.sol.next.core.agent.SolSensitiveGuard.SensitiveCategory.PAYMENT -> m3Pal.red
                    ai.sol.next.core.agent.SolSensitiveGuard.SensitiveCategory.WECHAT -> m3Pal.green
                    ai.sol.next.core.agent.SolSensitiveGuard.SensitiveCategory.SENSITIVE_APP_OR_SYSTEM -> Color(0xFFD97706)
                }
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { app.session.respondConfirmation(false) },
                    containerColor = if (m3Pal.isDark) m3Pal.surface else Color.White,
                    title = {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = confirm.title.ifBlank { category.dialogTitle },
                                style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
                                color = m3Pal.ink,
                            )
                            Text(
                                text = category.subtitle,
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = m3Pal.ink3,
                            )
                        }
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = confirm.detail.ifBlank { "Confirm that Sol Next may continue with this step." },
                                style = SolType.Body.copy(fontSize = 14.5.sp, lineHeight = 21.sp),
                                color = m3Pal.ink,
                            )
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(m3Pal.surfaceHigh)
                                    .border(0.85.dp, m3Pal.border, RoundedCornerShape(14.dp))
                                    .clickable {
                                        app.session.respondConfirmation(
                                            approved = true,
                                            alwaysAllowCategory = category,
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(accentColor),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "Always allow \"${category.label}\" and continue",
                                        style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                        color = m3Pal.blue,
                                    )
                                    Text(
                                        text = "This also turns on the matching allow option in Settings; you can turn it off anytime",
                                        style = SolType.Micro.copy(fontSize = 11.sp),
                                        color = m3Pal.ink3,
                                    )
                                }
                            }
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { app.session.respondConfirmation(false) }) {
                            Text("Deny", color = m3Pal.ink2)
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { app.session.respondConfirmation(true) }) {
                            Text("Allow this time", color = m3Pal.blue, fontWeight = FontWeight.SemiBold)
                        }
                    },
                )
            }

            // Thread delete confirmation dialog (Native Material 3 Light/Dark)
            val toDelete = pendingDeleteThread
            val i18nRoot = ai.sol.next.i18n.LocalSolStrings.current
            if (toDelete != null) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { pendingDeleteThread = null },
                    containerColor = if (m3Pal.isDark) m3Pal.surface else Color.White,
                    title = {
                        Text(
                            text = i18nRoot.deleteTaskTitle,
                            style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium),
                            color = m3Pal.ink,
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = i18nRoot.deleteTaskSub,
                                style = SolType.Micro.copy(fontSize = 13.sp),
                                color = m3Pal.ink3,
                            )
                            Text(
                                text = "「${toDelete.title}」",
                                style = SolType.Body.copy(fontSize = 14.sp),
                                color = m3Pal.ink2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { pendingDeleteThread = null }) {
                            Text(i18nRoot.keep)
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                app.conversations.deleteThread(toDelete.id)
                                pendingDeleteThread = null
                            },
                        ) {
                            Text(i18nRoot.delete, color = m3Pal.red, fontWeight = FontWeight.SemiBold)
                        }
                    },
                )
            }

        }
    }
}

