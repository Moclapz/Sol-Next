/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (Desktop E2EE Remote Coding Console)
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.bridge

import ai.sol.next.SolNextApp
import ai.sol.next.canvas.orbit.OrbitIcon
import ai.sol.next.canvas.orbit.OrbitIconKind
import ai.sol.next.canvas.orbit.OrbitPalette
import ai.sol.next.canvas.orbit.rememberOrbitPalette
import ai.sol.next.core.bridge.DesktopCliKind
import ai.sol.next.core.hyper.SolSuperToolkitEngine
import ai.sol.next.plugins.SolQrCodeUtil
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SHEET_H_MARGIN = 20.dp
private val SECTION_RHYTHM = 18.dp
private val HAIRLINE_BORDER = 0.5.dp

private val CODING_SHEET_TABS = listOf("Console", "Quick pairing", "Shortcuts")

private data class GitQuickAction(
    val label: String,
    val command: String,
)

private enum class QuickDevTool(
    val op: String,
    val label: String,
    val placeholder: String,
) {
    JSON_PRETTY("json_pretty", "JSON prettify", "Paste minified JSON to format it instantly"),
    JWT_DECODE("jwt_decode", "JWT decode", "Paste a JWT starting with eyJ..."),
    SHA256("sha256", "SHA-256", "Enter any string to generate its SHA-256 hash"),
    CRON_EXPLAIN("cron_explain", "Cron explainer", "Enter a 5-part expression, e.g. 0 9 * * 1-5"),
    BASE64("base64", "Base64", "Enter plaintext to encode, or Base64 to decode"),
}

private val GIT_QUICK_ACTIONS = listOf(
    GitQuickAction("Git status", "git status -sb"),
    GitQuickAction("Change stats", "git diff --stat"),
    GitQuickAction("Recent commits", "git log --oneline -n 10"),
    GitQuickAction("Branch list", "git branch -a"),
)

private data class TerminalSurfacePalette(
    val bodyBg: Color,
    val headerBg: Color,
    val border: Color,
    val divider: Color,
    val cwdInk: Color,
    val stdoutInk: Color,
    val userInk: Color,
    val userBg: Color,
    val stderrInk: Color,
    val systemInk: Color,
    val gitInk: Color,
    val mutedInk: Color,
)

private fun resolveTerminalPalette(isDark: Boolean, palette: OrbitPalette): TerminalSurfacePalette =
    if (isDark) {
        TerminalSurfacePalette(
            bodyBg = Color(0xFF0E1117),
            headerBg = Color(0xFF151A23),
            border = Color(0xFF283040),
            divider = Color(0xFF222938),
            cwdInk = Color(0xFF93C5FD),
            stdoutInk = Color(0xFFE5E9F0),
            userInk = Color(0xFF7DD3FC),
            userBg = Color(0xFF141D2B),
            stderrInk = Color(0xFFFCA5A5),
            systemInk = Color(0xFF6EE7B7),
            gitInk = Color(0xFFFCD34D),
            mutedInk = Color(0xFF8B95A7),
        )
    } else {
        TerminalSurfacePalette(
            bodyBg = Color(0xFFF6F8FB),
            headerBg = Color(0xFFEDF1F7),
            border = palette.border,
            divider = palette.hairline,
            cwdInk = Color(0xFF1D4ED8),
            stdoutInk = Color(0xFF1F2937),
            userInk = Color(0xFF1E40AF),
            userBg = Color(0xFFEBF2FE),
            stderrInk = Color(0xFFDC2626),
            systemInk = Color(0xFF047857),
            gitInk = Color(0xFFB45309),
            mutedInk = Color(0xFF64748B),
        )
    }

/** Maps desktop execution engines to clean, native Sol Next terminology. */
private fun nativeEngineLabel(cli: DesktopCliKind): String = when (cli.ordinal) {
    0 -> "Main code agent"
    1 -> "Auto task agent"
    2 -> "Full-stack reasoning agent"
    3 -> "Multi-model terminal"
    4 -> "Git pair agent"
    5 -> "Autonomous edit agent"
    6 -> "Chinese code agent"
    7 -> "System terminal"
    else -> "Code execution agent"
}

/**
 * Sol Next Native End-to-End Encrypted Remote Computer & Coding Terminal Sheet:
 * - Clean segmented workspaces (`控制台` / `快速配对` / `快捷指令`)
 * - Streaming terminal output card with subtle surface tint, quick copy, and docked composer bar
 * - Zero-config LAN / E2EE relay pairing with clipboard & offline gallery QR recognition
 * - Integrated Git shortcuts, remote permission approvals, voice steering, and 0ms local dev tools
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SolDesktopCodingSheet(
    app: SolNextApp,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onOpenGitHub: () -> Unit = {},
    onStartVoiceForCode: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = rememberOrbitPalette(isDark)
    val terminalColors = remember(isDark, palette) { resolveTerminalPalette(isDark, palette) }
    val state by app.desktopBridge.state.collectAsState()

    var activeTab by remember { mutableIntStateOf(if (state.activeMachine != null) 0 else 1) }
    var promptDraft by remember { mutableStateOf("") }
    var pairUriDraft by remember { mutableStateOf("") }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var feedbackIsErr by remember { mutableStateOf(false) }

    // Offline local developer micro-utilities (inside 快捷指令 tab)
    var toolsExpanded by remember { mutableStateOf(false) }
    var selectedTool by remember { mutableStateOf(QuickDevTool.JSON_PRETTY) }
    var toolInput by remember { mutableStateOf("") }
    var toolOutput by remember { mutableStateOf("") }
    var toolIsErr by remember { mutableStateOf(false) }

    fun postFeedback(message: String, isError: Boolean = false) {
        feedbackIsErr = isError
        feedbackMsg = message
    }

    fun copyToClipboard(label: String, text: String, okToast: String) {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        postFeedback(okToast, isError = false)
    }

    fun readClipboardText(): String {
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        return runCatching {
            cm?.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString().orEmpty().trim()
        }.getOrDefault("")
    }

    fun runMicroTool(opOverride: String? = null) {
        val op = opOverride ?: selectedTool.op
        val res = executeLocalDevUtility(op = op, input = toolInput)
        toolOutput = res.output
        toolIsErr = res.isError
    }

    fun sendDraftCommand() {
        val trimmed = promptDraft.trim()
        if (trimmed.isEmpty()) return
        app.desktopBridge.launchPrompt(trimmed)
        promptDraft = ""
    }

    val pickQrImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                SolQrCodeUtil.decodeQrFromUri(context, uri)
            }
            if (decoded != null && (decoded.startsWith("solbridge://", ignoreCase = true) ||
                    decoded.startsWith("solnext://", ignoreCase = true))
            ) {
                pairUriDraft = decoded
                postFeedback("Found the pairing link in the QR code — tap \"Establish encrypted pairing\" to connect")
            } else if (!decoded.isNullOrBlank()) {
                pairUriDraft = decoded
                postFeedback("Read the image — please confirm it is a complete solbridge:// pairing link", isError = true)
            } else {
                postFeedback("No pairing QR code found in the image — try a clearer terminal screenshot", isError = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.sheetBg,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(palette.ink3.copy(alpha = 0.32f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Fixed Top Chrome: Header + Clean Segmented Tabs
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SHEET_H_MARGIN)
                    .padding(top = 4.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                DesktopSheetHeader(
                    state = state,
                    isDark = isDark,
                    palette = palette,
                    onDismiss = onDismiss,
                )

                DesktopSegmentedTabs(
                    tabs = CODING_SHEET_TABS,
                    selectedIndex = activeTab,
                    isDark = isDark,
                    palette = palette,
                    onSelect = { activeTab = it },
                )

                AnimatedVisibility(
                    visible = !feedbackMsg.isNullOrBlank(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    feedbackMsg?.let { msg ->
                        FeedbackNoticeBanner(
                            message = msg,
                            isError = feedbackIsErr,
                            palette = palette,
                            onDismiss = { feedbackMsg = null },
                        )
                    }
                }
            }

            HorizontalDivider(thickness = HAIRLINE_BORDER, color = palette.hairline)

            // Main Scrollable Tab Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = SHEET_H_MARGIN, vertical = SECTION_RHYTHM),
                verticalArrangement = Arrangement.spacedBy(SECTION_RHYTHM),
            ) {
                when (activeTab) {
                    0 -> ConsoleTabContent(
                        state = state,
                        palette = palette,
                        terminalColors = terminalColors,
                        onGoPairing = { activeTab = 1 },
                        onCopyInstallCommand = {
                            // SOLOMON FORK (2026-11-29): one-line install removed (author-server fetch).
                            val cmd = app.desktopBridge.oneLineInstallCommand()
                            if (cmd.isBlank()) {
                                postFeedback("One-line desktop install is unavailable in this fork — run your own sol-bridge.mjs, then paste the pairing link", isError = true)
                            } else {
                                copyToClipboard(
                                    label = "Sol Desktop Bridge",
                                    text = cmd,
                                    okToast = "Desktop start command copied — run it, then paste the pairing link to connect",
                                )
                            }
                        },
                        onRespondApproval = { id, allow ->
                            app.desktopBridge.respondApproval(id, allow)
                        },
                        onSelectCli = { cli ->
                            app.desktopBridge.selectCli(cli)
                        },
                        onInterrupt = {
                            app.desktopBridge.sendInterrupt()
                            postFeedback("Sent interrupt signal (Ctrl+C)")
                        },
                        onRefreshStatus = {
                            app.desktopBridge.refreshStatus()
                            postFeedback("Refreshing the computer connection…")
                        },
                        onClearConsole = {
                            app.desktopBridge.clearConsole()
                            postFeedback("Cleared the current terminal view")
                        },
                        onCopyOutput = {
                            val text = state.lines.joinToString("\n") { it.text }.trim()
                            if (text.isNotEmpty()) {
                                copyToClipboard(
                                    label = "Sol Terminal Output",
                                    text = text,
                                    okToast = "Copied all terminal output",
                                )
                            } else {
                                postFeedback("No terminal output to copy right now", isError = true)
                            }
                        },
                        onStartVoice = {
                            onDismiss()
                            onStartVoiceForCode()
                        },
                        onRequestGitDiff = {
                            app.desktopBridge.requestGitDiff()
                            postFeedback("Asked the computer to summarize Git changes")
                        },
                        onRunProjectTests = {
                            app.desktopBridge.launchPrompt("Check the current project status, run tests, and report any failure reasons")
                            postFeedback("Sent the project test & diagnosis task")
                        },
                    )

                    1 -> PairingTabContent(
                        state = state,
                        installCommand = app.desktopBridge.oneLineInstallCommand(),
                        pairUriDraft = pairUriDraft,
                        isDark = isDark,
                        palette = palette,
                        terminalColors = terminalColors,
                        onPairUriChange = {
                            pairUriDraft = it.trim()
                            feedbackMsg = null
                        },
                        onCopyInstallCommand = {
                            // SOLOMON FORK (2026-11-29): one-line install removed (author-server fetch).
                            val cmd = app.desktopBridge.oneLineInstallCommand()
                            if (cmd.isBlank()) {
                                postFeedback("One-line desktop install is unavailable in this fork — run your own sol-bridge.mjs, then paste the pairing link", isError = true)
                            } else {
                                copyToClipboard(
                                    label = "Sol Desktop Bridge",
                                    text = cmd,
                                    okToast = "Start command copied — run it in the desktop terminal",
                                )
                            }
                        },
                        onPasteClipboard = {
                            val clip = readClipboardText()
                            if (clip.startsWith("solbridge://", ignoreCase = true) ||
                                clip.startsWith("solnext://", ignoreCase = true)
                            ) {
                                pairUriDraft = clip
                                postFeedback("Pasted the pairing link from the clipboard — tap \"Establish encrypted pairing\" to connect")
                            } else {
                                postFeedback("No solbridge:// pairing link found in the clipboard", isError = true)
                            }
                        },
                        onPickQrImage = {
                            pickQrImageLauncher.launch("image/*")
                        },
                        onSubmitPair = {
                            val res = app.desktopBridge.pairFromUri(pairUriDraft)
                            res.onSuccess { m ->
                                pairUriDraft = ""
                                postFeedback("Securely paired \"${m.machineName}\" — the end-to-end encrypted channel is ready")
                                activeTab = 0
                            }.onFailure { err ->
                                postFeedback(
                                    err.message ?: "Pairing link format is wrong — please confirm you copied the full solbridge:// link",
                                    isError = true,
                                )
                            }
                        },
                        onSelectMachine = { id ->
                            app.desktopBridge.selectMachine(id)
                            activeTab = 0
                        },
                        onRemoveMachine = { id ->
                            app.desktopBridge.removeMachine(id)
                            postFeedback("Unpaired this computer")
                        },
                    )

                    else -> ShortcutsTabContent(
                        hasMachine = state.activeMachine != null,
                        palette = palette,
                        terminalColors = terminalColors,
                        toolsExpanded = toolsExpanded,
                        selectedTool = selectedTool,
                        toolInput = toolInput,
                        toolOutput = toolOutput,
                        toolIsErr = toolIsErr,
                        onRunGitAction = { action ->
                            if (state.activeMachine == null) {
                                postFeedback("Please pair a computer first, then run terminal commands", isError = true)
                                activeTab = 1
                            } else {
                                app.desktopBridge.launchPrompt(action.command, cli = DesktopCliKind.SHELL)
                                postFeedback("Sent command: ${action.command}")
                                activeTab = 0
                            }
                        },
                        onRequestGitDiff = {
                            if (state.activeMachine == null) {
                                postFeedback("Please pair a computer first, then view code changes", isError = true)
                                activeTab = 1
                            } else {
                                app.desktopBridge.requestGitDiff()
                                postFeedback("Asked the computer to summarize Git changes")
                                activeTab = 0
                            }
                        },
                        onRunTests = {
                            if (state.activeMachine == null) {
                                postFeedback("Please pair a computer first, then run tests", isError = true)
                                activeTab = 1
                            } else {
                                app.desktopBridge.launchPrompt("Check the current project status, run tests, and report any failure reasons")
                                postFeedback("Sent the project test & diagnosis task")
                                activeTab = 0
                            }
                        },
                        onStartVoice = {
                            onDismiss()
                            onStartVoiceForCode()
                        },
                        onOpenGitHub = {
                            onDismiss()
                            onOpenGitHub()
                        },
                        onToggleTools = { toolsExpanded = !toolsExpanded },
                        onSelectTool = { tool ->
                            selectedTool = tool
                            toolOutput = ""
                            toolIsErr = false
                        },
                        onToolInputChange = { toolInput = it.take(8_000) },
                        onPasteToolInput = {
                            val clip = readClipboardText()
                            if (clip.isNotBlank()) {
                                toolInput = clip.take(8_000)
                            } else {
                                postFeedback("Clipboard is currently empty", isError = true)
                            }
                        },
                        onRunTool = { opOverride -> runMicroTool(opOverride) },
                        onCopyToolOutput = {
                            copyToClipboard(
                                label = selectedTool.label,
                                text = toolOutput,
                                okToast = "Copied the ${selectedTool.label} result",
                            )
                        },
                    )
                }
            }

            // Docked Spacious Command Composer Bar on Console Tab when paired
            if (activeTab == 0 && state.activeMachine != null) {
                HorizontalDivider(thickness = HAIRLINE_BORDER, color = palette.hairline)
                TerminalCommandComposer(
                    value = promptDraft,
                    palette = palette,
                    onValueChange = { promptDraft = it },
                    onSend = { sendDraftCommand() },
                )
            }
        }
    }
}

@Composable
private fun DesktopSheetHeader(
    state: DesktopBridgeUiState,
    isDark: Boolean,
    palette: OrbitPalette,
    onDismiss: () -> Unit,
) {
    val emeraldDot = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
    val emeraldBg = if (isDark) Color(0xFF0E2B22) else Color(0xFFE7F7EF)
    val emeraldBorder = emeraldDot.copy(alpha = if (isDark) 0.35f else 0.28f)
    val emeraldInk = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Remote computer & code terminal",
                style = SolType.Title.copy(
                    fontSize = 22.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                ),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = palette.surfaceHigh,
                border = BorderStroke(HAIRLINE_BORDER, palette.hairline),
                modifier = Modifier.size(34.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    OrbitIcon(
                        kind = OrbitIconKind.CLOSE,
                        tint = palette.ink2,
                        size = 15.dp,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ONE crisp connection status pill
            Surface(
                shape = SolShapes.Pill,
                color = if (state.online) emeraldBg else palette.surfaceHigh,
                border = BorderStroke(
                    width = HAIRLINE_BORDER,
                    color = if (state.online) emeraldBorder else palette.border,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (state.online) emeraldDot else palette.ink3),
                    )
                    Text(
                        text = if (state.online) "Securely connected · E2EE" else "Not connected",
                        style = SolType.Label.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (state.online) emeraldInk else palette.ink2,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            state.activeMachine?.let { machine ->
                Text(
                    text = "${machine.machineName} · ${if (state.online) state.transportLabel else "Waiting to come online"}",
                    style = SolType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    color = palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun DesktopSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    isDark: Boolean,
    palette: OrbitPalette,
    onSelect: (Int) -> Unit,
) {
    val activeBg = if (isDark) palette.surface else palette.bg
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surfaceHigh)
            .border(HAIRLINE_BORDER, palette.hairline, RoundedCornerShape(14.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        tabs.forEachIndexed { idx, title ->
            val selected = idx == selectedIndex
            Surface(
                onClick = { onSelect(idx) },
                shape = RoundedCornerShape(11.dp),
                color = if (selected) activeBg else Color.Transparent,
                border = if (selected) BorderStroke(HAIRLINE_BORDER, palette.border) else null,
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = title,
                        style = SolType.Label.copy(
                            fontSize = 13.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (selected) palette.ink else palette.ink2,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedbackNoticeBanner(
    message: String,
    isError: Boolean,
    palette: OrbitPalette,
    onDismiss: () -> Unit,
) {
    val bg = if (isError) palette.redSoft else palette.greenSoft
    val fg = if (isError) palette.red else palette.green
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(HAIRLINE_BORDER, fg.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = message,
                style = SolType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = fg,
                modifier = Modifier.weight(1f),
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
            ) {
                OrbitIcon(kind = OrbitIconKind.CLOSE, tint = fg.copy(alpha = 0.8f), size = 13.dp)
            }
        }
    }
}

@Composable
private fun ConsoleTabContent(
    state: DesktopBridgeUiState,
    palette: OrbitPalette,
    terminalColors: TerminalSurfacePalette,
    onGoPairing: () -> Unit,
    onCopyInstallCommand: () -> Unit,
    onRespondApproval: (String, Boolean) -> Unit,
    onSelectCli: (DesktopCliKind) -> Unit,
    onInterrupt: () -> Unit,
    onRefreshStatus: () -> Unit,
    onClearConsole: () -> Unit,
    onCopyOutput: () -> Unit,
    onStartVoice: () -> Unit,
    onRequestGitDiff: () -> Unit,
    onRunProjectTests: () -> Unit,
) {
    if (state.activeMachine == null) {
        ConsoleEmptyStateCard(
            palette = palette,
            onGoPairing = onGoPairing,
            onCopyInstallCommand = onCopyInstallCommand,
        )
        return
    }

    // Remote Permission Approval Prompt (when awaiting user confirmation)
    state.pendingApproval?.let { apr ->
        PermissionApprovalBanner(
            approval = apr,
            palette = palette,
            terminalColors = terminalColors,
            onAllow = { onRespondApproval(apr.id, true) },
            onDeny = { onRespondApproval(apr.id, false) },
        )
    }

    // Sleek Execution Engine Switcher
    EngineSelectorRow(
        selectedCli = state.selectedCli,
        palette = palette,
        onSelect = onSelectCli,
    )

    // Clean Streaming Terminal Output Card
    DesktopTerminalCard(
        state = state,
        palette = palette,
        terminalColors = terminalColors,
        onInterrupt = onInterrupt,
        onRefreshStatus = onRefreshStatus,
        onClearConsole = onClearConsole,
        onCopyOutput = onCopyOutput,
    )

    // Calm Quick Session Actions
    ConsoleQuickStrip(
        palette = palette,
        onStartVoice = onStartVoice,
        onRequestGitDiff = onRequestGitDiff,
        onRunProjectTests = onRunProjectTests,
    )
}

@Composable
private fun ConsoleEmptyStateCard(
    palette: OrbitPalette,
    onGoPairing: () -> Unit,
    onCopyInstallCommand: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = palette.surface,
        border = BorderStroke(HAIRLINE_BORDER, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(palette.blueContainer),
            ) {
                MinimalTerminalMark(
                    tint = palette.onBlueContainer,
                    modifier = Modifier.size(22.dp),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Connect a computer and write code remotely anytime",
                    style = SolType.Title.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                )
                Text(
                    text = "Connect directly to your macOS, Linux, or Windows dev environment over AES-256-GCM end-to-end encryption. Your code repos and execution environment always stay on your own machine.",
                    style = SolType.Caption.copy(fontSize = 14.sp, lineHeight = 21.sp),
                    color = palette.ink2,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrimaryActionPill(
                    text = "Go to quick pairing",
                    palette = palette,
                    onClick = onGoPairing,
                    modifier = Modifier.weight(1f),
                )
                SecondaryActionPill(
                    text = "Copy start command",
                    palette = palette,
                    onClick = onCopyInstallCommand,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PermissionApprovalBanner(
    approval: PendingCliApproval,
    palette: OrbitPalette,
    terminalColors: TerminalSurfacePalette,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.redSoft,
        border = BorderStroke(HAIRLINE_BORDER, palette.red.copy(alpha = 0.42f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Needs remote authorization",
                    style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.red,
                )
                Text(
                    text = nativeEngineLabel(DesktopCliKind.fromId(approval.cliId)),
                    style = SolType.Label.copy(fontSize = 12.sp),
                    color = palette.red.copy(alpha = 0.85f),
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = terminalColors.bodyBg,
                border = BorderStroke(HAIRLINE_BORDER, terminalColors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = approval.prompt,
                    style = TextStyle(
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    color = terminalColors.stdoutInk,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(12.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrimaryActionPill(
                    text = "Allow & continue",
                    palette = palette,
                    onClick = onAllow,
                    modifier = Modifier.weight(1f),
                )
                SecondaryActionPill(
                    text = "Decline",
                    palette = palette,
                    onClick = onDeny,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun EngineSelectorRow(
    selectedCli: DesktopCliKind,
    palette: OrbitPalette,
    onSelect: (DesktopCliKind) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DesktopCliKind.entries.forEach { cli ->
            val selected = cli == selectedCli
            Surface(
                onClick = { onSelect(cli) },
                shape = SolShapes.Pill,
                color = if (selected) palette.blueContainer else palette.surface,
                border = BorderStroke(
                    width = HAIRLINE_BORDER,
                    color = if (selected) palette.blue.copy(alpha = 0.45f) else palette.border,
                ),
            ) {
                Text(
                    text = nativeEngineLabel(cli),
                    style = SolType.Label.copy(
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = if (selected) palette.onBlueContainer else palette.ink2,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun DesktopTerminalCard(
    state: DesktopBridgeUiState,
    palette: OrbitPalette,
    terminalColors: TerminalSurfacePalette,
    onInterrupt: () -> Unit,
    onRefreshStatus: () -> Unit,
    onClearConsole: () -> Unit,
    onCopyOutput: () -> Unit,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    val workspaceLabel = state.cwd.ifBlank {
        state.activeMachine?.defaultWorkspace.orEmpty().ifBlank { "~/workspace" }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = terminalColors.bodyBg,
        border = BorderStroke(HAIRLINE_BORDER, terminalColors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Terminal Chrome Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(terminalColors.headerBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                state.busy -> palette.amber
                                state.online -> palette.green
                                else -> terminalColors.mutedInk
                            },
                        ),
                )
                Text(
                    text = workspaceLabel,
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = terminalColors.cwdInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                if (state.busy) {
                    Surface(
                        onClick = onInterrupt,
                        shape = SolShapes.Pill,
                        color = palette.redSoft,
                        border = BorderStroke(HAIRLINE_BORDER, palette.red.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OrbitIcon(kind = OrbitIconKind.STOP, tint = palette.red, size = 12.dp)
                            Text(
                                text = "Interrupt",
                                style = SolType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.red,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }

                TerminalHeaderIconButton(
                    icon = OrbitIconKind.REFRESH,
                    tint = terminalColors.mutedInk,
                    onClick = onRefreshStatus,
                )

                if (state.lines.isNotEmpty()) {
                    TerminalHeaderIconButton(
                        icon = OrbitIconKind.TRASH,
                        tint = terminalColors.mutedInk,
                        onClick = onClearConsole,
                    )
                }

                // Crisp Copy Output Button
                Surface(
                    onClick = onCopyOutput,
                    enabled = state.lines.isNotEmpty(),
                    shape = SolShapes.Pill,
                    color = terminalColors.bodyBg,
                    border = BorderStroke(HAIRLINE_BORDER, terminalColors.border),
                    modifier = Modifier.alpha(if (state.lines.isNotEmpty()) 1f else 0.45f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        OrbitIcon(
                            kind = OrbitIconKind.COPY,
                            tint = terminalColors.stdoutInk,
                            size = 13.dp,
                        )
                        Text(
                            text = "Copy",
                            style = SolType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = terminalColors.stdoutInk,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            HorizontalDivider(thickness = HAIRLINE_BORDER, color = terminalColors.divider)

            // Monospace Streaming Log Viewport
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 210.dp, max = 320.dp)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.lines.isEmpty()) {
                    Text(
                        text = "❯ Session ready",
                        style = TextStyle(
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = terminalColors.cwdInk,
                    )
                    Text(
                        text = "Enter a coding task or terminal command below — the computer's live streaming output and progress will show here.",
                        style = SolType.Caption.copy(fontSize = 13.sp, lineHeight = 20.sp),
                        color = terminalColors.mutedInk,
                    )
                } else {
                    state.lines.takeLast(60).forEach { ln ->
                        if (ln.stream == "user") {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = terminalColors.userBg,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "❯ ${ln.text}",
                                    style = TextStyle(
                                        fontSize = 12.5.sp,
                                        lineHeight = 19.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = terminalColors.userInk,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        } else {
                            val tint = when (ln.stream) {
                                "stderr" -> terminalColors.stderrInk
                                "system" -> terminalColors.systemInk
                                "git" -> terminalColors.gitInk
                                else -> terminalColors.stdoutInk
                            }
                            Text(
                                text = ln.text,
                                style = TextStyle(
                                    fontSize = 12.5.sp,
                                    lineHeight = 19.sp,
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = tint,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalHeaderIconButton(
    icon: OrbitIconKind,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        OrbitIcon(kind = icon, tint = tint, size = 14.dp)
    }
}

@Composable
private fun ConsoleQuickStrip(
    palette: OrbitPalette,
    onStartVoice: () -> Unit,
    onRequestGitDiff: () -> Unit,
    onRunProjectTests: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            onClick = onStartVoice,
            shape = RoundedCornerShape(13.dp),
            color = palette.surface,
            border = BorderStroke(HAIRLINE_BORDER, palette.border),
            modifier = Modifier
                .weight(1f)
                .height(42.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                modifier = Modifier.padding(horizontal = 10.dp),
            ) {
                OrbitIcon(kind = OrbitIconKind.MIC, tint = palette.blue, size = 15.dp)
                Text(
                    text = "Voice command",
                    style = SolType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Surface(
            onClick = onRequestGitDiff,
            shape = RoundedCornerShape(13.dp),
            color = palette.surface,
            border = BorderStroke(HAIRLINE_BORDER, palette.border),
            modifier = Modifier
                .weight(1f)
                .height(42.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                Text(
                    text = "View changes",
                    style = SolType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Surface(
            onClick = onRunProjectTests,
            shape = RoundedCornerShape(13.dp),
            color = palette.surface,
            border = BorderStroke(HAIRLINE_BORDER, palette.border),
            modifier = Modifier
                .weight(1f)
                .height(42.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                Text(
                    text = "Run tests",
                    style = SolType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun TerminalCommandComposer(
    value: String,
    palette: OrbitPalette,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val canSend = value.isNotBlank()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SHEET_H_MARGIN, vertical = 14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.composerBg,
            border = BorderStroke(HAIRLINE_BORDER, palette.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .padding(start = 16.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "Send a command or coding task to the computer...",
                            style = SolType.Body.copy(fontSize = 14.5.sp, lineHeight = 20.sp),
                            color = palette.ink3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        textStyle = SolType.Body.copy(
                            fontSize = 14.5.sp,
                            lineHeight = 20.sp,
                            color = palette.ink,
                        ),
                        cursorBrush = SolidColor(palette.blue),
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Surface(
                    onClick = onSend,
                    enabled = canSend,
                    shape = RoundedCornerShape(13.dp),
                    color = if (canSend) palette.blue else palette.surfaceHigh,
                    modifier = Modifier.height(40.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OrbitIcon(
                            kind = OrbitIconKind.SEND,
                            tint = if (canSend) palette.onBlue else palette.ink3,
                            size = 15.dp,
                        )
                        Text(
                            text = "Send",
                            style = SolType.Label.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = if (canSend) palette.onBlue else palette.ink3,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PairingTabContent(
    state: DesktopBridgeUiState,
    installCommand: String,
    pairUriDraft: String,
    isDark: Boolean,
    palette: OrbitPalette,
    terminalColors: TerminalSurfacePalette,
    onPairUriChange: (String) -> Unit,
    onCopyInstallCommand: () -> Unit,
    onPasteClipboard: () -> Unit,
    onPickQrImage: () -> Unit,
    onSubmitPair: () -> Unit,
    onSelectMachine: (String) -> Unit,
    onRemoveMachine: (String) -> Unit,
) {
    // Step 1: Launch Bridge Command on Desktop
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(HAIRLINE_BORDER, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StepHeadingRow(
                step = "01",
                title = "Start the encrypted bridge in the computer terminal",
                palette = palette,
            )
            Text(
                text = "Supports macOS, Linux, and Windows — a 256-bit session key is generated locally, and the relay link carries ciphertext only.",
                style = SolType.Caption.copy(fontSize = 13.sp, lineHeight = 19.sp),
                color = palette.ink2,
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = terminalColors.bodyBg,
                border = BorderStroke(HAIRLINE_BORDER, terminalColors.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = installCommand.ifBlank { "One-line install unavailable in this fork — run your own sol-bridge.mjs on the desktop, then paste the pairing link below." },
                    style = TextStyle(
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    color = terminalColors.stdoutInk,
                    modifier = Modifier.padding(13.dp),
                )
            }
            SecondaryActionPill(
                text = "Copy start command",
                icon = OrbitIconKind.COPY,
                palette = palette,
                onClick = onCopyInstallCommand,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    // Step 2: Paste Pairing URI or Decode QR Image
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(HAIRLINE_BORDER, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StepHeadingRow(
                step = "02",
                title = "Enter a pairing link or scan a QR code",
                palette = palette,
            )
            Text(
                text = "Paste the solbridge:// link printed by the computer, or pick a screenshot of the pairing QR code from your gallery.",
                style = SolType.Caption.copy(fontSize = 13.sp, lineHeight = 19.sp),
                color = palette.ink2,
            )

            CleanTextFieldBox(
                value = pairUriDraft,
                onValueChange = onPairUriChange,
                placeholder = "solbridge://v1?room=...&key=...",
                palette = palette,
                monospace = true,
                singleLine = true,
            )

            PrimaryActionPill(
                text = "Establish encrypted pairing",
                enabled = pairUriDraft.isNotBlank(),
                palette = palette,
                onClick = onSubmitPair,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryActionPill(
                    text = "Paste from clipboard",
                    palette = palette,
                    onClick = onPasteClipboard,
                    modifier = Modifier.weight(1f),
                )
                SecondaryActionPill(
                    text = "Scan QR code image",
                    icon = OrbitIconKind.PHOTO,
                    palette = palette,
                    onClick = onPickQrImage,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // Paired Computers List
    if (state.pairedMachines.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Paired computers (${state.pairedMachines.size})",
                style = SolType.Label.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                color = palette.ink2,
                modifier = Modifier.padding(start = 4.dp),
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surface,
                border = BorderStroke(HAIRLINE_BORDER, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.pairedMachines.forEachIndexed { idx, machine ->
                        val isActive = machine.machineId == state.activeMachineId
                        val emeraldDot = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectMachine(machine.machineId) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isActive && state.online -> emeraldDot
                                            isActive -> palette.blue
                                            else -> palette.ink3.copy(alpha = 0.45f)
                                        },
                                    ),
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = machine.machineName,
                                        style = SolType.BodyStrong.copy(fontSize = 15.sp),
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (isActive) {
                                        Surface(
                                            shape = SolShapes.Pill,
                                            color = palette.blueContainer,
                                        ) {
                                            Text(
                                                text = "Current",
                                                style = SolType.Label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                                color = palette.onBlueContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = machine.defaultWorkspace.ifBlank {
                                        machine.lanUrl.ifBlank { machine.relayUrl }
                                    },
                                    style = TextStyle(
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = palette.ink2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Text(
                                text = "Unbind",
                                style = SolType.Label.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                                color = palette.red,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onRemoveMachine(machine.machineId) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }

                        if (idx < state.pairedMachines.lastIndex) {
                            HorizontalDivider(
                                thickness = HAIRLINE_BORDER,
                                color = palette.hairline,
                                modifier = Modifier.padding(start = 37.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutsTabContent(
    hasMachine: Boolean,
    palette: OrbitPalette,
    terminalColors: TerminalSurfacePalette,
    toolsExpanded: Boolean,
    selectedTool: QuickDevTool,
    toolInput: String,
    toolOutput: String,
    toolIsErr: Boolean,
    onRunGitAction: (GitQuickAction) -> Unit,
    onRequestGitDiff: () -> Unit,
    onRunTests: () -> Unit,
    onStartVoice: () -> Unit,
    onOpenGitHub: () -> Unit,
    onToggleTools: () -> Unit,
    onSelectTool: (QuickDevTool) -> Unit,
    onToolInputChange: (String) -> Unit,
    onPasteToolInput: () -> Unit,
    onRunTool: (String?) -> Unit,
    onCopyToolOutput: () -> Unit,
) {
    // 1. Git Quick Commands 2×2 Grid
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Git shortcuts",
            style = SolType.Label.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
            color = palette.ink2,
            modifier = Modifier.padding(start = 4.dp),
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GIT_QUICK_ACTIONS.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { action ->
                        Surface(
                            onClick = { onRunGitAction(action) },
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surface,
                            border = BorderStroke(HAIRLINE_BORDER, palette.border),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = action.label,
                                    style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = action.command,
                                    style = TextStyle(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = palette.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. Workflows & Integrations
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Workflows & collaboration",
            style = SolType.Label.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
            color = palette.ink2,
            modifier = Modifier.padding(start = 4.dp),
        )

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.surface,
            border = BorderStroke(HAIRLINE_BORDER, palette.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                ShortcutListRow(
                    title = "Git changes overview",
                    subtitle = if (hasMachine) "Read status, change stats, and recent commits" else "Pair a computer first",
                    palette = palette,
                    onClick = onRequestGitDiff,
                )
                HorizontalDivider(
                    thickness = HAIRLINE_BORDER,
                    color = palette.hairline,
                    modifier = Modifier.padding(start = 16.dp),
                )
                ShortcutListRow(
                    title = "Auto-run project tests",
                    subtitle = if (hasMachine) "Check workspace status and report failure reasons" else "Pair a computer first",
                    palette = palette,
                    onClick = onRunTests,
                )
                HorizontalDivider(
                    thickness = HAIRLINE_BORDER,
                    color = palette.hairline,
                    modifier = Modifier.padding(start = 16.dp),
                )
                ShortcutListRow(
                    title = "Voice-command coding",
                    subtitle = "Switch to voice chat to drive coding on the computer directly",
                    palette = palette,
                    onClick = onStartVoice,
                )
                HorizontalDivider(
                    thickness = HAIRLINE_BORDER,
                    color = palette.hairline,
                    modifier = Modifier.padding(start = 16.dp),
                )
                ShortcutListRow(
                    title = "GitHub code repos",
                    subtitle = "Browse repos, issues, and pull requests",
                    palette = palette,
                    onClick = onOpenGitHub,
                )
            }
        }
    }

    // 3. Built-in 0ms Local Developer Utilities
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = palette.surface,
        border = BorderStroke(HAIRLINE_BORDER, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleTools),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "Offline dev tools",
                        style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                        color = palette.ink,
                    )
                    Text(
                        text = "JSON · JWT · SHA-256 · Cron · Base64",
                        style = SolType.Caption.copy(fontSize = 13.sp),
                        color = palette.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Surface(
                    onClick = onToggleTools,
                    shape = SolShapes.Pill,
                    color = if (toolsExpanded) palette.blueContainer else palette.surfaceHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (toolsExpanded) "Collapse" else "Expand",
                            style = SolType.Label.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                            color = if (toolsExpanded) palette.onBlueContainer else palette.ink2,
                        )
                        OrbitIcon(
                            kind = if (toolsExpanded) OrbitIconKind.CHEVRON_UP else OrbitIconKind.CHEVRON_DOWN,
                            tint = if (toolsExpanded) palette.onBlueContainer else palette.ink2,
                            size = 13.dp,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = toolsExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QuickDevTool.entries.forEach { tool ->
                            val chosen = selectedTool == tool
                            Surface(
                                onClick = { onSelectTool(tool) },
                                shape = SolShapes.Pill,
                                color = if (chosen) palette.blueContainer else palette.surfaceHigh,
                                border = BorderStroke(
                                    width = HAIRLINE_BORDER,
                                    color = if (chosen) palette.blue.copy(alpha = 0.4f) else palette.hairline,
                                ),
                            ) {
                                Text(
                                    text = tool.label,
                                    style = SolType.Label.copy(
                                        fontSize = 12.5.sp,
                                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (chosen) palette.onBlueContainer else palette.ink2,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    CleanTextFieldBox(
                        value = toolInput,
                        onValueChange = onToolInputChange,
                        placeholder = selectedTool.placeholder,
                        palette = palette,
                        monospace = true,
                        singleLine = false,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (selectedTool == QuickDevTool.BASE64) {
                            PrimaryActionPill(
                                text = "Base64 encode",
                                enabled = toolInput.isNotBlank(),
                                palette = palette,
                                onClick = { onRunTool("base64_encode") },
                                modifier = Modifier.weight(1f),
                            )
                            SecondaryActionPill(
                                text = "Base64 decode",
                                enabled = toolInput.isNotBlank(),
                                palette = palette,
                                onClick = { onRunTool("base64_decode") },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            PrimaryActionPill(
                                text = "Process now",
                                enabled = toolInput.isNotBlank(),
                                palette = palette,
                                onClick = { onRunTool(null) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        SecondaryActionPill(
                            text = "Paste",
                            palette = palette,
                            onClick = onPasteToolInput,
                        )
                    }

                    if (toolOutput.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (toolIsErr) palette.redSoft else terminalColors.bodyBg,
                            border = BorderStroke(
                                width = HAIRLINE_BORDER,
                                color = if (toolIsErr) palette.red.copy(alpha = 0.35f) else terminalColors.border,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = toolOutput.take(2_400),
                                    style = TextStyle(
                                        fontSize = 12.5.sp,
                                        lineHeight = 19.sp,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = if (toolIsErr) palette.red else terminalColors.stdoutInk,
                                )
                                if (!toolIsErr) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        Surface(
                                            onClick = onCopyToolOutput,
                                            shape = SolShapes.Pill,
                                            color = terminalColors.headerBg,
                                            border = BorderStroke(HAIRLINE_BORDER, terminalColors.border),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                OrbitIcon(
                                                    kind = OrbitIconKind.COPY,
                                                    tint = palette.blue,
                                                    size = 13.dp,
                                                )
                                                Text(
                                                    text = "Copy result",
                                                    style = SolType.Label.copy(
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Medium,
                                                    ),
                                                    color = palette.blue,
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
    }
}

@Composable
private fun ShortcutListRow(
    title: String,
    subtitle: String,
    palette: OrbitPalette,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = SolType.Caption.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                color = palette.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        OrbitIcon(
            kind = OrbitIconKind.CHEVRON_RIGHT,
            tint = palette.ink3,
            size = 16.dp,
        )
    }
}

@Composable
private fun StepHeadingRow(
    step: String,
    title: String,
    palette: OrbitPalette,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = SolShapes.Pill,
            color = palette.blueContainer,
        ) {
            Text(
                text = step,
                style = TextStyle(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                ),
                color = palette.onBlueContainer,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            )
        }
        Text(
            text = title,
            style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
            color = palette.ink,
        )
    }
}

@Composable
private fun CleanTextFieldBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    palette: OrbitPalette,
    monospace: Boolean = false,
    singleLine: Boolean = true,
) {
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = palette.composerBg,
        border = BorderStroke(HAIRLINE_BORDER, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 48.dp else 84.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = TextStyle(
                        fontSize = if (monospace) 13.sp else 14.sp,
                        lineHeight = 19.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    ),
                    color = palette.ink3,
                    maxLines = if (singleLine) 1 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 5,
                textStyle = TextStyle(
                    fontSize = if (monospace) 13.sp else 14.sp,
                    lineHeight = 19.sp,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    color = palette.ink,
                ),
                cursorBrush = SolidColor(palette.blue),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PrimaryActionPill(
    text: String,
    palette: OrbitPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(13.dp),
        color = if (enabled) palette.blue else palette.surfaceHigh,
        modifier = modifier.height(44.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Text(
                text = text,
                style = SolType.Label.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = if (enabled) palette.onBlue else palette.ink3,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun SecondaryActionPill(
    text: String,
    palette: OrbitPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: OrbitIconKind? = null,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(13.dp),
        color = palette.surfaceHigh,
        border = BorderStroke(HAIRLINE_BORDER, palette.border),
        modifier = modifier
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.45f),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            if (icon != null) {
                OrbitIcon(kind = icon, tint = palette.ink, size = 15.dp)
            }
            Text(
                text = text,
                style = SolType.Label.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = palette.ink,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun MinimalTerminalMark(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = (w * 0.085f).coerceIn(1.5.dp.toPx(), 2.2.dp.toPx())
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.1f, h * 0.16f),
            size = Size(w * 0.8f, h * 0.68f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
            style = stroke,
        )
        val chevron = Path().apply {
            moveTo(w * 0.28f, h * 0.40f)
            lineTo(w * 0.44f, h * 0.52f)
            lineTo(w * 0.28f, h * 0.64f)
        }
        drawPath(chevron, color = tint, style = stroke)
        drawLine(
            color = tint,
            start = Offset(w * 0.52f, h * 0.64f),
            end = Offset(w * 0.72f, h * 0.64f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
        )
    }
}

private data class LocalDevToolResult(
    val output: String,
    val isError: Boolean = false,
)

/**
 * 0ms on-device developer utilities powered directly by `SolSuperToolkitEngine`.
 */
private fun executeLocalDevUtility(op: String, input: String): LocalDevToolResult {
    val raw = input.trim()
    if (raw.isEmpty()) return LocalDevToolResult("Please enter the content to process first", isError = true)

    val out = SolSuperToolkitEngine.execute(
        op = op,
        input = if (op == "sha256" || op == "base64_encode") input else raw,
    )
    if (out.startsWith("✗")) {
        val friendly = when (op) {
            "json_pretty" -> "This doesn't look like complete JSON — check brackets, quotes, or commas"
            "jwt_decode" -> "The JWT format looks off — please confirm you pasted the complete token string"
            "cron_explain" -> "Please enter a standard 5-part cron expression (min hour day month weekday), e.g. 0 9 * * 1-5"
            "base64_decode" -> "Cannot decode as Base64 — please check for extra spaces or invalid characters"
            else -> "The input format doesn't look right — check it and try again"
        }
        return LocalDevToolResult(friendly, isError = true)
    }
    return LocalDevToolResult(out.trim(), isError = false)
}
