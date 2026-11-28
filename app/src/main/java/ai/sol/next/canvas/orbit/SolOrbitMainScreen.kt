/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.canvas.orbit

import ai.sol.next.canvas.v8.SolHomeTaskPill
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.canvas.v8.SolVirtualScreenStatus
import ai.sol.next.canvas.v8.dawnPressable
import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.core.ui.SolGenerativeUiSpec
import ai.sol.next.os.SolOtaManager
import ai.sol.next.personal.SolAgentPersonaStore
import ai.sol.next.session.SolSessionHub
import ai.sol.next.settings.SolSettingsStore
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import ai.sol.next.voice.SolLiveVoiceEngine
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Sol Next Material 3 Main Conversation & Task Execution Screen:
 * - Top bar: `[=]  Sol Next DeepSeek Flash ⌄    [✎] [Original Orbit Logo]` with anchored Model Dropdown
 * - Serene centered empty stage (`SolOrbitLogoMark` + `需要我为你做些什么？` + live Virtual Screen pill in Task Mode)
 * - Bottom luminous sky-blue (`对话`) / periwinkle-indigo (`任务`) atmospheric glow
 * - Centered `对话 | 任务` floating capsule toggle + 1-tap Virtual Screen status pill directly above the composer
 * - Built-in 4-stage on-device realtime voice (`边语音边执行任务` + full-screen voice stage)
 */
@Composable
fun SolOrbitMainScreen(
    isDark: Boolean,
    mode: SolOrbitMode,
    onSelectMode: (SolOrbitMode) -> Unit,
    activeModelName: String,
    activeProfileId: String,
    customProfiles: List<SolSettingsStore.CustomModelProfile>,
    deepseekEffort: String,
    currentAccount: ai.sol.next.auth.SolAccountAuthManager.SolUserAccount? = null,
    activeThreadId: String = "",
    otaState: SolOtaManager.OtaState,
    taskPill: SolHomeTaskPill?,
    persistedTurns: List<SolConversationStore.PersistedTurn>,
    liveTurn: SolSessionHub.LiveTurn?,
    chatTurn: SolSessionHub.LiveTurn?,
    richGenUi: Map<String, SolGenerativeUiSpec>,
    virtualScreen: SolVirtualScreenStatus,
    virtualFrameFlow: StateFlow<Bitmap?>,
    showInlineVirtualCard: Boolean = false,
    activeAgent: SolAgentPersonaStore.SolAgentPersona? = null,
    agents: List<SolAgentPersonaStore.SolAgentPersona> = emptyList(),
    onSelectAgent: (String?) -> Unit = {},
    attachedImage: Bitmap? = null,
    attachedImageBusy: Boolean = false,
    attachedFileName: String? = null,
    attachedFileSizeLabel: String? = null,
    onRemoveAttachedImage: () -> Unit = {},
    onRemoveAttachedFile: () -> Unit = {},
    voiceState: SolLiveVoiceEngine.VoiceState,
    micAmplitudeFlow: StateFlow<Float>,
    aiAmplitudeFlow: StateFlow<Float>,
    micMuted: Boolean,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenReportArchive: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onRequestAddCustomModel: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onSelectQuickEffort: (String) -> Unit,
    onQuickSwitchModelId: (profileId: String, newModelId: String) -> Unit = { _, _ -> },
    onEditCustomProfile: (SolSettingsStore.CustomModelProfile) -> Unit = {},
    onOpenPlusMenu: () -> Unit,
    onTriggerOtaUpgrade: () -> Unit,
    onDismissOtaBanner: () -> Unit,
    onSubmitChat: (String) -> Unit,
    onSubmitTask: (String) -> Unit,
    onStopCurrent: () -> Unit,
    onOpenVirtualPhoneOverlay: () -> Unit,
    onBringVirtualToMain: () -> Unit,
    onCloseVirtualDisplay: () -> Unit,
    onToggleInChatVoice: () -> Unit,
    onOpenOrbitVoice: () -> Unit,
    onToggleVoiceMute: () -> Unit,
    onStopVoice: () -> Unit,
    onSpeakReply: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onFeedback: (String, Boolean) -> Unit,
    onRegenerate: (String, Boolean) -> Unit,
    onPushToFeishu: (String, String) -> Unit,
    onPushToWechat: (String, String) -> Unit,
    onExportReport: (String, String) -> Unit,
    onSaveRoutine: (String, String) -> Unit,
    onSaveSkill: (String, String, List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val uiScope = rememberCoroutineScope()
    var topModelMenuOpen by remember { mutableStateOf(false) }
    val feedbackState = remember { mutableStateMapOf<String, Int>() }
    val listState = rememberLazyListState()
    var userScrolledUp by remember(activeThreadId) { mutableStateOf(false) }

    val scrollGestureTracker = remember(focusManager, listState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    if (available.y > 10f) {
                        focusManager.clearFocus()
                        if (listState.canScrollForward) {
                            userScrolledUp = true
                        }
                    } else if (available.y < -8f && !listState.canScrollForward) {
                        userScrolledUp = false
                    }
                }
                return Offset.Zero
            }
        }
    }

    // Automatically re-anchor auto-scroll whenever user scrolls back to the bottom manually
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }
            .collect { canForward ->
                if (!canForward) {
                    userScrolledUp = false
                }
            }
    }

    val isTaskMode = mode == SolOrbitMode.TASK
    val isPhoneTaskRunning = liveTurn?.active == true && liveTurn.conversational != true
    val isChatRunning = chatTurn?.active == true
    val activeRunning = isPhoneTaskRunning || isChatRunning

    // Show the active streaming/executing turn for this thread (never duplicated in persistedTurns!)
    val activeTurnForMode = liveTurn?.takeIf { it.active && !it.conversational && (activeThreadId.isBlank() || it.threadId == activeThreadId) }
        ?: chatTurn?.takeIf { it.active && (activeThreadId.isBlank() || it.threadId == activeThreadId) }

    // Unified turn model with stable `id` key across streaming (`inProgress = true`) -> persisted (`inProgress = false`)
    // so completion NEVER tears down or flashes the LazyColumn item!
    val displayedTurns = remember(persistedTurns, activeTurnForMode, richGenUi) {
        val activeId = activeTurnForMode?.id
        val base = if (activeId.isNullOrBlank()) persistedTurns else persistedTurns.filter { it.id != activeId }
        val seenIds = HashSet<String>(base.size + 1)
        val result = ArrayList<DisplayedConversationTurn>(base.size + 1)
        base.forEachIndexed { idx, t ->
            val uniqueKey = if (seenIds.add(t.id)) "turn_${t.id}" else "turn_${t.id}_$idx"
            val turnIsTask = t.logs.isNotEmpty() || (!t.routeInfo.startsWith("对话") && t.routeInfo.isNotBlank())
            result += DisplayedConversationTurn(
                listKey = uniqueKey,
                turnId = t.id,
                userText = t.intentText,
                replyText = t.replyText,
                errorMsg = t.errorMsg,
                logs = t.logs,
                statusHint = "",
                totalMs = t.totalMs,
                steerCount = 0,
                isRunning = false,
                isStopped = t.replyText == "已停止本次执行。",
                isTaskTurn = turnIsTask,
                genUi = richGenUi[t.id],
            )
        }
        if (activeTurnForMode != null) {
            val uniqueKey = if (seenIds.add(activeTurnForMode.id)) "turn_${activeTurnForMode.id}" else "turn_live_${activeTurnForMode.id}"
            result += DisplayedConversationTurn(
                listKey = uniqueKey,
                turnId = activeTurnForMode.id,
                userText = activeTurnForMode.intentText,
                replyText = activeTurnForMode.streamedReply,
                errorMsg = activeTurnForMode.errorMsg,
                logs = activeTurnForMode.logs,
                statusHint = activeTurnForMode.statusHint,
                totalMs = activeTurnForMode.totalMs,
                steerCount = activeTurnForMode.steerCount,
                isRunning = true,
                isStopped = false,
                isTaskTurn = !activeTurnForMode.conversational,
                genUi = activeTurnForMode.genUi ?: richGenUi[activeTurnForMode.id],
            )
        }
        result
    }
    val hasMessagesInMode = displayedTurns.isNotEmpty()

    val inlineVScreenVisible = isTaskMode && virtualScreen.active && showInlineVirtualCard && hasMessagesInMode
    val totalItems = displayedTurns.size + (if (inlineVScreenVisible) 1 else 0)

    suspend fun scrollToBottomSmoothly(animate: Boolean) {
        if (totalItems <= 0) return
        val targetIndex = (totalItems - 1).coerceAtLeast(0)
        val layout = listState.layoutInfo
        val visibleTarget = layout.visibleItemsInfo.firstOrNull { it.index == targetIndex }
        if (visibleTarget == null) {
            runCatching {
                if (animate) listState.animateScrollToItem(targetIndex) else listState.scrollToItem(targetIndex)
            }
        }
        val afterLayout = listState.layoutInfo
        val lastInfo = afterLayout.visibleItemsInfo.firstOrNull { it.index == targetIndex }
        if (lastInfo != null) {
            val viewportEnd = afterLayout.viewportEndOffset - afterLayout.afterContentPadding
            val overflow = (lastInfo.offset + lastInfo.size) - viewportEnd
            if (overflow > 4) {
                runCatching { listState.scrollBy(overflow.toFloat()) }
            }
        }
    }

    // Reset manual scroll-up when switching thread or starting a brand-new active turn
    LaunchedEffect(activeThreadId, activeTurnForMode?.id) {
        if (activeTurnForMode != null) {
            userScrolledUp = false
        }
        if (hasMessagesInMode) {
            scrollToBottomSmoothly(animate = activeTurnForMode != null)
        }
    }

    // Follow streaming steps & tokens ONLY when user hasn't manually scrolled up to read history!
    val streamProgressBucket = activeTurnForMode?.streamedReply?.length?.div(40) ?: 0
    LaunchedEffect(totalItems, activeTurnForMode?.logs?.size, streamProgressBucket) {
        if (hasMessagesInMode && !userScrolledUp && !listState.isScrollInProgress) {
            scrollToBottomSmoothly(animate = false)
        }
    }

    val showJumpToBottomPill by remember {
        derivedStateOf { userScrolledUp && listState.canScrollForward && hasMessagesInMode }
    }

    val submitCurrentMode: (String) -> Unit = { input ->
        userScrolledUp = false
        if (isTaskMode) onSubmitTask(input) else onSubmitChat(input)
    }

    // Animated atmospheric bottom glow:
    // Sky-Blue wash in `对话` mode -> Periwinkle-Indigo wash in `任务` mode
    val animatedGlowColor by animateColorAsState(
        targetValue = if (isTaskMode) palette.taskBottomGlow else palette.chatBottomGlow,
        animationSpec = tween(360),
        label = "orbit_ambient_glow",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .testTag("sol-orbit-main"),
    ) {
        // Bottom atmospheric luminous wash
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.42f to animatedGlowColor.copy(alpha = if (palette.isDark) 0.28f else 0.34f),
                        0.78f to animatedGlowColor.copy(alpha = if (palette.isDark) 0.56f else 0.72f),
                        1.0f to animatedGlowColor.copy(alpha = if (palette.isDark) 0.70f else 0.88f),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // 1. Top App Bar (`[=] Sol Next DeepSeek Flash ⌄  [✎] [Original Logo]`)
            OrbitTopBar(
                palette = palette,
                activeModelName = activeModelName,
                activeProfileId = activeProfileId,
                customProfiles = customProfiles,
                deepseekEffort = deepseekEffort,
                currentAccount = currentAccount,
                modelMenuExpanded = topModelMenuOpen,
                hasMessages = hasMessagesInMode,
                onToggleModelMenu = { topModelMenuOpen = it },
                onSelectProfile = onSelectProfile,
                onDeleteCustomProfile = onDeleteCustomProfile,
                onRequestAddCustomModel = onRequestAddCustomModel,
                onSelectQuickEffort = onSelectQuickEffort,
                onOpenModelSettings = onOpenModelSettings,
                onQuickSwitchModelId = onQuickSwitchModelId,
                onEditCustomProfile = onEditCustomProfile,
                onOpenDrawer = onOpenDrawer,
                onNewChat = onNewChat,
                onOpenVirtualScreen = onOpenVirtualPhoneOverlay,
                onOpenReportArchive = onOpenReportArchive,
                onOpenAccount = onOpenAccount,
            )

            // 2. Subtle OTA Update Pill (only when a newer version is available)
            val otaInfo = otaState.info
            if (otaState.shouldShowBanner && otaInfo != null) {
                OrbitOtaPill(
                    palette = palette,
                    version = otaInfo.latestVersion,
                    onClick = onTriggerOtaUpgrade,
                    onDismiss = onDismissOtaBanner,
                )
            }

            // 3. Clean Native Material 3 Stage
            if (!hasMessagesInMode) {
                OrbitCenteredIdleStage(
                    palette = palette,
                    isTaskMode = isTaskMode,
                    virtualScreen = virtualScreen,
                    activeAgent = activeAgent,
                    onOpenVirtualScreen = onOpenVirtualPhoneOverlay,
                    onQuickPrompt = { prompt ->
                        focusManager.clearFocus()
                        keyboard?.hide()
                        submitCurrentMode(prompt)
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(scrollGestureTracker),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        items(displayedTurns, key = { it.listKey }) { turn ->
                            OrbitConversationTurn(
                                palette = palette,
                                turnId = turn.turnId,
                                userText = turn.userText,
                                replyText = turn.replyText,
                                errorMsg = turn.errorMsg,
                                logs = turn.logs,
                                statusHint = turn.statusHint,
                                totalMs = turn.totalMs,
                                steerCount = turn.steerCount,
                                isRunning = turn.isRunning,
                                isStopped = turn.isStopped,
                                isTaskTurn = turn.isTaskTurn,
                                virtualScreen = virtualScreen,
                                genUi = turn.genUi,
                                feedbackVote = feedbackState[turn.turnId] ?: 0,
                                onStop = onStopCurrent,
                                onOpenVirtualScreen = onOpenVirtualPhoneOverlay,
                                onSpeak = { onSpeakReply(turn.replyText) },
                                onSpeakRaw = onSpeakReply,
                                onCopy = { onCopyText(turn.replyText) },
                                onCopyRaw = onCopyText,
                                onThumbUp = {
                                    feedbackState[turn.turnId] = 1
                                    onFeedback(turn.userText, true)
                                },
                                onThumbDown = {
                                    feedbackState[turn.turnId] = -1
                                    onFeedback(turn.userText, false)
                                },
                                onRegenerate = { onRegenerate(turn.userText, turn.isTaskTurn) },
                                onPushToFeishu = { onPushToFeishu(turn.userText.take(24), turn.replyText) },
                                onPushToWechat = { onPushToWechat(turn.userText.take(24), turn.replyText) },
                                onExportReport = { onExportReport(turn.userText.take(24), turn.replyText) },
                                onSaveRoutine = { onSaveRoutine(turn.userText.take(18), turn.userText) },
                                onSaveSkill = { onSaveSkill(turn.userText.take(22), turn.userText, turn.logs) },
                                onRunPrompt = submitCurrentMode,
                            )
                        }

                        // Inline Live Virtual Screen Card ONLY when floating PiP is hidden
                        if (inlineVScreenVisible) {
                            item(key = "orbit_inline_vscreen") {
                                OrbitInlineVirtualScreenCard(
                                    palette = palette,
                                    appName = virtualScreen.appName,
                                    isTaskRunning = isPhoneTaskRunning,
                                    virtualFrameFlow = virtualFrameFlow,
                                    virtualScreenActive = virtualScreen.active,
                                    onExpandInteractive = onOpenVirtualPhoneOverlay,
                                    onBringToMain = onBringVirtualToMain,
                                    onStopOrClose = if (isPhoneTaskRunning) onStopCurrent else onCloseVirtualDisplay,
                                )
                            }
                        }
                    }

                    // Non-intrusive Jump-to-Bottom Pill when user manually scrolled up
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showJumpToBottomPill,
                        enter = fadeIn(tween(150)) + slideInVertically { it / 2 },
                        exit = fadeOut(tween(120)) + slideOutVertically { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp),
                    ) {
                        Surface(
                            onClick = {
                                userScrolledUp = false
                                uiScope.launch { scrollToBottomSmoothly(animate = true) }
                            },
                            shape = SolShapes.Pill,
                            color = palette.menuBg,
                            shadowElevation = if (palette.isDark) 4.dp else 6.dp,
                            border = BorderStroke(0.75.dp, palette.border),
                            modifier = Modifier.semantics { contentDescription = "回到底部查看最新消息" },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                OrbitIcon(OrbitIconKind.CHEVRON_DOWN, palette.blue, 14.dp)
                                Text(
                                    text = if (activeRunning) "查看实时进度" else "回到底部",
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = palette.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // 4. Simultaneous Live On-Device Voice Bar (`边语音边执行任务`)
            AnimatedVisibility(visible = voiceState.active) {
                OrbitSimultaneousVoiceBar(
                    palette = palette,
                    voiceState = voiceState,
                    micAmplitudeFlow = micAmplitudeFlow,
                    aiAmplitudeFlow = aiAmplitudeFlow,
                    micMuted = micMuted,
                    isTaskRunning = isPhoneTaskRunning,
                    onToggleMute = onToggleVoiceMute,
                    onExpandFullScreenLive = onOpenOrbitVoice,
                    onStopVoice = onStopVoice,
                )
            }

            // 5. Floating `对话 | 任务` Pill Switcher + Task Mode Live Virtual Screen Status Pill
            OrbitModeSwitcherPills(
                palette = palette,
                mode = mode,
                onSelectMode = onSelectMode,
                virtualScreen = virtualScreen,
                isTaskRunning = isPhoneTaskRunning,
                onOpenVirtualScreen = onOpenVirtualPhoneOverlay,
            )

            // 6. State-backed Floating Single-Pill Composer (`TextFieldState` -> zero CJK IME lag, inline attachments & `@` mentions)
            OrbitBottomComposer(
                palette = palette,
                onSendText = { clean ->
                    focusManager.clearFocus()
                    keyboard?.hide()
                    submitCurrentMode(clean)
                },
                onStopTask = onStopCurrent,
                isTaskRunning = activeRunning,
                voiceActive = voiceState.active,
                onPlusClick = onOpenPlusMenu,
                onMicToggleInChat = onToggleInChatVoice,
                onOpenOrbitVoice = onOpenOrbitVoice,
                activeAgentName = activeAgent?.name,
                onClearActiveAgent = { onSelectAgent(null) },
                agents = agents,
                onSelectAgentByMention = { id -> onSelectAgent(id) },
                attachedImage = attachedImage,
                attachedImageBusy = attachedImageBusy,
                attachedFileName = attachedFileName,
                attachedFileSizeLabel = attachedFileSizeLabel,
                onRemoveAttachedImage = onRemoveAttachedImage,
                onRemoveAttachedFile = onRemoveAttachedFile,
                placeholder = when {
                    isTaskMode && isPhoneTaskRunning -> "输入指令实时调整任务"
                    activeAgent != null -> "问问「${activeAgent.name}」"
                    isTaskMode -> "描述要执行的手机任务"
                    else -> "问问 Sol Next"
                },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
            )
        }
    }
}

private data class DisplayedConversationTurn(
    val listKey: String,
    val turnId: String,
    val userText: String,
    val replyText: String,
    val errorMsg: String?,
    val logs: List<String>,
    val statusHint: String,
    val totalMs: Long?,
    val steerCount: Int,
    val isRunning: Boolean,
    val isStopped: Boolean,
    val isTaskTurn: Boolean,
    val genUi: SolGenerativeUiSpec?,
)

/**
 * Sol Next Home Idle Center:
 * Clean centered Orbit Logo + crisp greeting + 1-tap Virtual Screen status pill in Task Mode.
 */
@Composable
private fun OrbitCenteredIdleStage(
    palette: OrbitPalette,
    isTaskMode: Boolean,
    virtualScreen: SolVirtualScreenStatus,
    activeAgent: SolAgentPersonaStore.SolAgentPersona? = null,
    onOpenVirtualScreen: () -> Unit = {},
    onQuickPrompt: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val quickPrompts = remember(isTaskMode, activeAgent?.id) {
        when {
            activeAgent != null && activeAgent.starterPrompts.isNotEmpty() -> activeAgent.starterPrompts.take(3)
            isTaskMode -> listOf(
                "查一下今天天气与手机电量",
                "打开高德地图搜索附近的咖啡馆",
                "每天早上 8 点提醒我查看日程",
            )
            else -> listOf(
                "联网查今天最新的 AI 科技动态",
                "帮我起草一份简洁的本周工作周报",
                "总结一下高效管理时间的核心方法",
            )
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val imeOpen = WindowInsets.ime.getBottom(density) > 0
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        SolOrbitLogoMark(size = if (imeOpen) 38.dp else 48.dp)
        Spacer(Modifier.height(if (imeOpen) 8.dp else 14.dp))

        if (isTaskMode && !imeOpen) {
            val isVdReadyOrActive = virtualScreen.active || virtualScreen.ready
            val cleanApp = virtualScreen.appName.takeIf { it.isNotBlank() && !it.contains("虚拟") }
            val pillLabel = when {
                virtualScreen.active && cleanApp != null -> "独立虚拟屏运行中 · $cleanApp · 点击预览"
                virtualScreen.active -> "独立虚拟屏运行中 · 点击预览"
                virtualScreen.ready -> "独立虚拟屏就绪 · 输入法隔离 · 点击打开"
                else -> "主屏无障碍模式 · 点击开启独立虚拟屏"
            }
            Surface(
                onClick = onOpenVirtualScreen,
                shape = SolShapes.Pill,
                color = if (isVdReadyOrActive) palette.greenSoft else palette.surface,
                border = BorderStroke(
                    0.75.dp,
                    if (isVdReadyOrActive) palette.green.copy(alpha = 0.35f) else palette.border,
                ),
                modifier = Modifier.padding(bottom = 10.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .size(6.5.dp)
                            .clip(CircleShape)
                            .background(if (isVdReadyOrActive) palette.green else palette.amber),
                    )
                    Text(
                        text = pillLabel,
                        style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = if (isVdReadyOrActive) palette.green else palette.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Text(
            text = when {
                activeAgent != null -> "「${activeAgent.name}」已就绪"
                isTaskMode -> "需要我在虚拟屏帮你完成什么？"
                else -> "需要我为你做些什么？"
            },
            style = SolType.Title.copy(
                fontSize = if (isTaskMode || activeAgent != null) 22.sp else 25.sp,
                fontWeight = FontWeight.Normal,
                letterSpacing = (-0.3).sp,
                lineHeight = 32.sp,
            ),
            color = palette.ink,
            textAlign = TextAlign.Center,
        )
        if (activeAgent != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = activeAgent.subtitle,
                style = SolType.Micro.copy(fontSize = 13.sp),
                color = palette.ink3,
                textAlign = TextAlign.Center,
            )
        }
        AnimatedVisibility(visible = !imeOpen) {
            Column(
                modifier = Modifier
                    .padding(top = 20.dp, bottom = 10.dp)
                    .fillMaxWidth()
                    .widthIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                quickPrompts.forEach { suggestion ->
                    Surface(
                        onClick = { onQuickPrompt(suggestion) },
                        shape = SolShapes.Pill,
                        color = palette.surface.copy(alpha = if (palette.isDark) 0.92f else 0.88f),
                        border = BorderStroke(0.75.dp, palette.border),
                    ) {
                        Text(
                            text = suggestion,
                            style = SolType.Body.copy(fontSize = 13.5.sp),
                            color = palette.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrbitOtaPill(
    palette: OrbitPalette,
    version: String,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(SolShapes.Pill)
            .background(palette.blueContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OrbitSparkleMark(size = 14.dp)
        Text(
            text = "新版本 v$version 已就绪 · 点击极速更新",
            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = palette.onBlueContainer,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss)
                .semantics { contentDescription = "关闭更新提示" },
            contentAlignment = Alignment.Center,
        ) {
            OrbitIcon(OrbitIconKind.CLOSE, palette.onBlueContainer, 13.dp)
        }
    }
}

@Composable
private fun OrbitConversationTurn(
    palette: OrbitPalette,
    turnId: String,
    userText: String,
    replyText: String,
    errorMsg: String? = null,
    logs: List<String>,
    statusHint: String,
    totalMs: Long?,
    steerCount: Int,
    isRunning: Boolean,
    isStopped: Boolean,
    isTaskTurn: Boolean,
    virtualScreen: SolVirtualScreenStatus,
    genUi: SolGenerativeUiSpec?,
    feedbackVote: Int,
    onStop: () -> Unit,
    onOpenVirtualScreen: () -> Unit,
    onSpeak: () -> Unit,
    onSpeakRaw: (String) -> Unit,
    onCopy: () -> Unit,
    onCopyRaw: (String) -> Unit,
    onThumbUp: () -> Unit,
    onThumbDown: () -> Unit,
    onRegenerate: () -> Unit,
    onPushToFeishu: () -> Unit,
    onPushToWechat: () -> Unit,
    onExportReport: () -> Unit,
    onSaveRoutine: () -> Unit,
    onSaveSkill: () -> Unit,
    onRunPrompt: (String) -> Unit,
) {
    var thoughtExpanded by remember(turnId) { mutableStateOf(isRunning) }
    var userToggledThought by remember(turnId) { mutableStateOf(false) }
    LaunchedEffect(isRunning) {
        if (!userToggledThought) {
            thoughtExpanded = isRunning
        }
    }
    var moreMenuOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (userText.isNotBlank()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 296.dp)
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 6.dp, bottomStart = 24.dp, bottomEnd = 24.dp))
                        .background(palette.userBubble)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = userText,
                        style = SolType.Body.copy(fontSize = 15.5.sp, lineHeight = 22.sp),
                        color = palette.ink,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.padding(top = 2.dp).size(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.dp,
                        color = palette.blue,
                        trackColor = palette.blueContainer,
                    )
                }
                SolOrbitLogoMark(size = 24.dp)
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (isTaskTurn || logs.isNotEmpty()) {
                    OrbitExecutionAccordion(
                        palette = palette,
                        turnId = turnId,
                        logs = logs,
                        statusHint = statusHint,
                        totalMs = totalMs,
                        steerCount = steerCount,
                        isRunning = isRunning,
                        isStopped = isStopped,
                        isTaskTurn = isTaskTurn,
                        virtualScreen = virtualScreen,
                        expanded = thoughtExpanded,
                        onToggle = {
                            userToggledThought = true
                            thoughtExpanded = !thoughtExpanded
                        },
                        onStop = onStop,
                        onOpenVirtualScreen = onOpenVirtualScreen,
                        onRegenerate = onRegenerate,
                    )
                }

                when {
                    replyText.isNotBlank() -> {
                        OrbitBufferedMarkdownText(
                            raw = replyText,
                            inProgress = isRunning,
                            palette = palette,
                            onCopyCode = onCopyRaw,
                        )
                    }
                    isRunning -> {
                        Text(
                            text = if (isTaskTurn) "正在规划步骤并同步虚拟屏状态…" else "正在思考…",
                            style = SolType.Body.copy(fontSize = 15.sp, lineHeight = 22.sp),
                            color = palette.ink3,
                        )
                    }
                    !errorMsg.isNullOrBlank() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.redSoft)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = errorMsg,
                                style = SolType.Body.copy(fontSize = 14.sp, lineHeight = 20.sp),
                                color = palette.red,
                            )
                            Text(
                                text = "重新发送",
                                style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.onBlueContainer,
                                modifier = Modifier
                                    .clip(SolShapes.Pill)
                                    .background(palette.blueContainer)
                                    .clickable(onClick = onRegenerate)
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                }

                if (genUi != null) {
                    OrbitGenUiCard(
                        palette = palette,
                        spec = genUi,
                        onCopy = onCopyRaw,
                        onSpeak = onSpeakRaw,
                        onRunPrompt = onRunPrompt,
                    )
                }

                if (!isRunning && replyText.isNotBlank()) {
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isStopped) {
                            Text(
                                text = "重新执行",
                                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.onBlueContainer,
                                modifier = Modifier
                                    .clip(SolShapes.Pill)
                                    .background(palette.blueContainer)
                                    .clickable(onClick = onRegenerate)
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                            )
                        }
                        OrbitToolbarIcon(
                            kind = OrbitIconKind.THUMB_UP,
                            tint = if (feedbackVote == 1) palette.blue else palette.ink2,
                            label = "赞",
                            onClick = onThumbUp,
                        )
                        OrbitToolbarIcon(
                            kind = OrbitIconKind.THUMB_DOWN,
                            tint = if (feedbackVote == -1) palette.red else palette.ink2,
                            label = "踩",
                            onClick = onThumbDown,
                        )
                        OrbitToolbarIcon(
                            kind = OrbitIconKind.SPEAKER,
                            tint = palette.ink2,
                            label = "朗读",
                            onClick = onSpeak,
                        )
                        OrbitToolbarIcon(
                            kind = OrbitIconKind.COPY,
                            tint = palette.ink2,
                            label = "复制",
                            onClick = onCopy,
                        )
                        OrbitToolbarIcon(
                            kind = OrbitIconKind.REFRESH,
                            tint = palette.ink2,
                            label = "重新生成",
                            onClick = onRegenerate,
                        )
                        Box {
                            OrbitToolbarIcon(
                                kind = OrbitIconKind.MORE_VERT,
                                tint = palette.ink2,
                                label = "更多操作",
                                onClick = { moreMenuOpen = true },
                            )
                            DropdownMenu(
                                expanded = moreMenuOpen,
                                onDismissRequest = { moreMenuOpen = false },
                                containerColor = palette.menuBg,
                            ) {
                                DropdownMenuItem(
                                    text = { Text("推送到飞书", fontSize = 13.5.sp, color = palette.ink) },
                                    onClick = { moreMenuOpen = false; onPushToFeishu() },
                                )
                                DropdownMenuItem(
                                    text = { Text("推送到微信 / 企微", fontSize = 13.5.sp, color = palette.ink) },
                                    onClick = { moreMenuOpen = false; onPushToWechat() },
                                )
                                DropdownMenuItem(
                                    text = { Text("导出 / 分享文档", fontSize = 13.5.sp, color = palette.ink) },
                                    onClick = { moreMenuOpen = false; onExportReport() },
                                )
                                DropdownMenuItem(
                                    text = { Text("设为每日定时任务", fontSize = 13.5.sp, color = palette.ink) },
                                    onClick = { moreMenuOpen = false; onSaveRoutine() },
                                )
                                if (logs.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("保存为可复用技能", fontSize = 13.5.sp, color = palette.blue) },
                                        onClick = { moreMenuOpen = false; onSaveSkill() },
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

private enum class StepAuditState { DONE, WARN, FAST }

private data class ParsedStepAuditLine(
    val timestamp: String,
    val state: StepAuditState,
    val text: String,
)

private val STEP_TIME_REGEX = Regex("""^\[(\d{2}:\d{2}:\d{2})]\s*(.*)$""")
private val STEP_PREFIX_SYMBOL_REGEX = Regex("""^([✓✗⚡👁🗺️]+)\s*(.*)$""")

private fun parseStepAuditLogs(rawLogs: List<String>): List<ParsedStepAuditLine> {
    val result = ArrayList<ParsedStepAuditLine>(rawLogs.size)
    var lastText = ""
    for (raw in rawLogs) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) continue
        val timeMatch = STEP_TIME_REGEX.find(trimmed)
        val ts = timeMatch?.groupValues?.get(1).orEmpty()
        val afterTime = (timeMatch?.groupValues?.get(2) ?: trimmed).trim()
        val symMatch = STEP_PREFIX_SYMBOL_REGEX.find(afterTime)
        val sym = symMatch?.groupValues?.get(1).orEmpty()
        val body = (symMatch?.groupValues?.get(2) ?: afterTime).trim()
        if (body.isEmpty() || body == lastText) continue
        lastText = body
        val state = when {
            sym.contains('✗') || body.contains("失败") || body.contains("重试") -> StepAuditState.WARN
            sym.contains('⚡') -> StepAuditState.FAST
            else -> StepAuditState.DONE
        }
        result += ParsedStepAuditLine(timestamp = ts, state = state, text = body)
    }
    return result
}

private fun formatDurationLabel(totalMs: Long): String {
    val sec = (totalMs / 1000.0).coerceAtLeast(0.1)
    return when {
        sec < 60.0 -> String.format(Locale.US, "%.1fs", sec)
        else -> {
            val whole = (totalMs / 1000L).toInt()
            String.format(Locale.US, "%d:%02d", whole / 60, whole % 60)
        }
    }
}

@Composable
private fun LiveTaskElapsedBadge(
    turnId: String,
    isRunning: Boolean,
    totalMs: Long?,
    palette: OrbitPalette,
) {
    if (!isRunning) {
        if (totalMs != null && totalMs > 0L) {
            Text(
                text = formatDurationLabel(totalMs),
                style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                color = palette.ink3,
                maxLines = 1,
                softWrap = false,
            )
        }
        return
    }

    var elapsedSec by remember(turnId) { mutableLongStateOf(0L) }
    LaunchedEffect(turnId) {
        val started = SystemClock.elapsedRealtime()
        while (true) {
            elapsedSec = ((SystemClock.elapsedRealtime() - started) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }
    val formatted = remember(elapsedSec) {
        String.format(Locale.US, "%02d:%02d", elapsedSec / 60, elapsedSec % 60)
    }
    Text(
        text = formatted,
        style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        color = palette.blue,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(SolShapes.Pill)
            .background(palette.blueContainer.copy(alpha = 0.65f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun OrbitExecutionAccordion(
    palette: OrbitPalette,
    turnId: String,
    logs: List<String>,
    statusHint: String,
    totalMs: Long?,
    steerCount: Int,
    isRunning: Boolean,
    isStopped: Boolean,
    isTaskTurn: Boolean,
    virtualScreen: SolVirtualScreenStatus,
    expanded: Boolean,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onOpenVirtualScreen: () -> Unit,
    onRegenerate: () -> Unit,
) {
    val parsedLogs = remember(logs) { parseStepAuditLogs(logs) }
    var showAllSteps by remember(turnId) { mutableStateOf(false) }
    val stepCount = parsedLogs.size.coerceAtLeast(if (isRunning) 1 else 0)

    val headerLabel = when {
        isRunning -> statusHint.ifBlank { parsedLogs.lastOrNull()?.text ?: "正在执行任务…" }
        isStopped -> "已停止执行 · 审计记录 (${parsedLogs.size} 步)"
        else -> "思考与执行审计记录 (${stepCount.coerceAtLeast(1)} 步)"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface)
            .border(0.8.dp, palette.border, RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isRunning -> palette.blue
                            isStopped -> palette.ink3
                            else -> palette.green
                        },
                    ),
            )
            if (isRunning && stepCount > 0) {
                Text(
                    text = "第 $stepCount 步",
                    style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = palette.onBlueContainer,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(palette.blueContainer)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                AnimatedContent(
                    targetState = headerLabel,
                    transitionSpec = {
                        (slideInVertically { it / 2 } + fadeIn(tween(140))) togetherWith
                            (slideOutVertically { -it / 2 } + fadeOut(tween(110)))
                    },
                    label = "exec_step_headline",
                ) { curLabel ->
                    Text(
                        text = curLabel,
                        style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            LiveTaskElapsedBadge(
                turnId = turnId,
                isRunning = isRunning,
                totalMs = totalMs,
                palette = palette,
            )
            if (isRunning) {
                Text(
                    text = "停止",
                    style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.red,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(palette.redSoft)
                        .clickable(onClick = onStop)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
            OrbitIcon(
                kind = if (expanded) OrbitIconKind.CHEVRON_UP else OrbitIconKind.CHEVRON_DOWN,
                tint = palette.ink3,
                size = 16.dp,
            )
        }

        // Live Virtual Screen / Accessibility Mode Strip while running or expanded on a task turn
        if (isTaskTurn && (isRunning || expanded)) {
            val isVd = virtualScreen.active || virtualScreen.ready
            val cleanApp = virtualScreen.appName.takeIf { it.isNotBlank() && !it.contains("虚拟") }
            val surfaceLabel = when {
                virtualScreen.active && cleanApp != null -> "独立虚拟屏 · $cleanApp"
                virtualScreen.active -> "独立虚拟屏运行中"
                virtualScreen.ready -> "独立虚拟屏就绪"
                else -> "主屏无障碍模式"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = onOpenVirtualScreen,
                    shape = SolShapes.Pill,
                    color = if (isVd) palette.greenSoft else palette.surfaceHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OrbitIcon(
                            kind = OrbitIconKind.VIRTUAL_PHONE,
                            tint = if (isVd) palette.green else palette.ink2,
                            size = 12.dp,
                        )
                        Text(
                            text = surfaceLabel,
                            style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            color = if (isVd) palette.green else palette.ink2,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = if (virtualScreen.active) "预览 ›" else "打开 ›",
                            style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                            color = if (isVd) palette.green else palette.blue,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                if (steerCount > 0) {
                    Text(
                        text = "已实时调整 $steerCount 次",
                        style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        color = palette.blue,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(palette.blueContainer.copy(alpha = 0.65f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        AnimatedVisibility(visible = expanded && (parsedLogs.isNotEmpty() || isRunning)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val windowSize = if (isRunning) 6 else 10
                val hiddenCount = if (showAllSteps) 0 else (parsedLogs.size - windowSize).coerceAtLeast(0)
                if (hiddenCount > 0) {
                    Text(
                        text = "展开更早的 $hiddenCount 步记录 ▴",
                        style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.blue,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAllSteps = true }
                            .padding(vertical = 2.dp),
                    )
                } else if (showAllSteps && parsedLogs.size > windowSize) {
                    Text(
                        text = "收起较早步骤 ▾",
                        style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink3,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAllSteps = false }
                            .padding(vertical = 2.dp),
                    )
                }

                if (parsedLogs.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(palette.blueContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(5.dp).clip(CircleShape).background(palette.blue))
                        }
                        Text(
                            text = "正在分析当前界面与任务目标…",
                            style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                            color = palette.ink,
                        )
                    }
                } else {
                    val visibleSlice = if (showAllSteps) parsedLogs else parsedLogs.takeLast(windowSize)
                    val baseNumber = parsedLogs.size - visibleSlice.size + 1
                    visibleSlice.forEachIndexed { idx, step ->
                        val stepNum = baseNumber + idx
                        val isActiveTail = isRunning && idx == visibleSlice.lastIndex
                        val badgeBg = when {
                            isActiveTail -> palette.blueContainer
                            step.state == StepAuditState.WARN -> palette.amberSoft
                            else -> palette.greenSoft
                        }
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 2.5.dp)
                                    .size(15.dp)
                                    .clip(CircleShape)
                                    .background(badgeBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    isActiveTail -> Box(Modifier.size(5.5.dp).clip(CircleShape).background(palette.blue))
                                    step.state == StepAuditState.WARN -> Text(
                                        text = "!",
                                        style = SolType.Micro.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                                        color = palette.amber,
                                    )
                                    else -> OrbitIcon(OrbitIconKind.CHECK, palette.green, 10.dp)
                                }
                            }
                            Text(
                                text = "$stepNum. ${step.text}",
                                style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                                color = if (isActiveTail) palette.ink else palette.ink2,
                                modifier = Modifier.weight(1f),
                            )
                            if (step.timestamp.isNotEmpty()) {
                                Text(
                                    text = step.timestamp,
                                    style = SolType.Micro.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                                    color = palette.ink3,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(top = 1.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed class OrbitMdBlock {
    data class RichText(val text: String) : OrbitMdBlock()
    data class CodeFence(val language: String, val code: String) : OrbitMdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : OrbitMdBlock()
    data object Divider : OrbitMdBlock()
}

private val MD_TABLE_SEP_CELL_REGEX = Regex("""^:?-{2,}:?$""")
private val MD_ORDERED_LIST_REGEX = Regex("""^(\d+[.)、])\s+(.+)$""")
private val MD_TASK_LIST_REGEX = Regex("""^[-*]\s+\[([ xX])]\s+(.+)$""")

private fun isMarkdownTableSeparator(line: String): Boolean {
    val trimmed = line.trim()
    if (!trimmed.contains('|') || !trimmed.contains('-')) return false
    val cells = splitMarkdownTableRow(trimmed)
    return cells.isNotEmpty() && cells.all { MD_TABLE_SEP_CELL_REGEX.matches(it) }
}

private fun splitMarkdownTableRow(line: String): List<String> {
    val clean = line.trim().removePrefix("|").removeSuffix("|")
    return clean.split('|').map { it.trim() }
}

private fun parseOrbitMarkdownBlocks(raw: String): List<OrbitMdBlock> {
    val lines = raw.replace("\r\n", "\n").split('\n')
    val blocks = ArrayList<OrbitMdBlock>()
    val textBuf = ArrayList<String>()

    fun flushText() {
        if (textBuf.isNotEmpty()) {
            val joined = textBuf.joinToString("\n").trim('\n')
            if (joined.isNotBlank()) {
                blocks += OrbitMdBlock.RichText(joined)
            }
            textBuf.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()

        // 1. Fenced Code Block (```lang ... ```, including open block during live streaming)
        if (trimmed.startsWith("```")) {
            flushText()
            val lang = trimmed.removePrefix("```").trim().take(24)
            val codeLines = ArrayList<String>()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                codeLines += lines[i]
                i++
            }
            if (i < lines.size && lines[i].trimStart().startsWith("```")) {
                i++ // consume closing fence
            }
            blocks += OrbitMdBlock.CodeFence(language = lang, code = codeLines.joinToString("\n"))
            continue
        }

        // 2. Markdown Pipe Table (header row + `|---|---|` separator + data rows)
        if (trimmed.startsWith("|") && i + 1 < lines.size && isMarkdownTableSeparator(lines[i + 1])) {
            flushText()
            val headers = splitMarkdownTableRow(line)
            val colCount = headers.size.coerceAtLeast(1)
            val rows = ArrayList<List<String>>()
            i += 2
            while (i < lines.size) {
                val rTrim = lines[i].trim()
                if (!rTrim.startsWith("|") && !rTrim.contains('|')) break
                if (rTrim.isBlank()) break
                if (!isMarkdownTableSeparator(rTrim)) {
                    val cells = splitMarkdownTableRow(rTrim)
                    val normalized = List(colCount) { idx -> cells.getOrElse(idx) { "" } }
                    rows += normalized
                }
                i++
            }
            blocks += OrbitMdBlock.Table(headers = headers, rows = rows)
            continue
        }

        // 3. Horizontal Rule
        val exactTrim = line.trim()
        if (exactTrim == "---" || exactTrim == "***" || exactTrim == "___") {
            flushText()
            blocks += OrbitMdBlock.Divider
            i++
            continue
        }

        textBuf += line
        i++
    }
    flushText()
    return blocks
}

private fun buildOrbitRichAnnotatedText(
    raw: String,
    palette: OrbitPalette,
): AnnotatedString = buildAnnotatedString {
    val lines = raw.split('\n')
    lines.forEachIndexed { idx, original ->
        val trimmed = original.trimStart()
        val indentSpaces = original.length - trimmed.length
        when {
            trimmed.startsWith("#### ") -> {
                withStyle(SpanStyle(color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)) {
                    appendOrbitInlineSpans(trimmed.removePrefix("#### ").trim(), palette, boldDefault = true)
                }
            }
            trimmed.startsWith("### ") -> {
                withStyle(SpanStyle(color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)) {
                    appendOrbitInlineSpans(trimmed.removePrefix("### ").trim(), palette, boldDefault = true)
                }
            }
            trimmed.startsWith("## ") -> {
                withStyle(SpanStyle(color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)) {
                    appendOrbitInlineSpans(trimmed.removePrefix("## ").trim(), palette, boldDefault = true)
                }
            }
            trimmed.startsWith("# ") -> {
                withStyle(SpanStyle(color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)) {
                    appendOrbitInlineSpans(trimmed.removePrefix("# ").trim(), palette, boldDefault = true)
                }
            }
            MD_TASK_LIST_REGEX.matches(trimmed) -> {
                val m = MD_TASK_LIST_REGEX.find(trimmed)!!
                val done = m.groupValues[1].equals("x", ignoreCase = true)
                if (indentSpaces >= 2) append("  ")
                withStyle(SpanStyle(color = if (done) palette.green else palette.ink3, fontWeight = FontWeight.Bold)) {
                    append(if (done) "✓ " else "○ ")
                }
                appendOrbitInlineSpans(m.groupValues[2], palette)
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                if (indentSpaces >= 2) append("  ")
                withStyle(SpanStyle(color = palette.blue, fontWeight = FontWeight.Bold)) {
                    append("• ")
                }
                appendOrbitInlineSpans(trimmed.substring(2), palette)
            }
            MD_ORDERED_LIST_REGEX.matches(trimmed) -> {
                val numMatch = MD_ORDERED_LIST_REGEX.find(trimmed)!!
                if (indentSpaces >= 2) append("  ")
                withStyle(SpanStyle(color = palette.blue, fontWeight = FontWeight.SemiBold)) {
                    append("${numMatch.groupValues[1]} ")
                }
                appendOrbitInlineSpans(numMatch.groupValues[2], palette)
            }
            trimmed.startsWith("> ") || trimmed == ">" -> {
                withStyle(SpanStyle(color = palette.blue, fontWeight = FontWeight.Bold)) {
                    append("▍ ")
                }
                withStyle(SpanStyle(color = palette.ink2)) {
                    appendOrbitInlineSpans(trimmed.removePrefix(">").trimStart(), palette)
                }
            }
            else -> {
                appendOrbitInlineSpans(original, palette)
            }
        }
        if (idx < lines.lastIndex) append('\n')
    }
}

private fun AnnotatedString.Builder.appendOrbitInlineSpans(
    text: String,
    palette: OrbitPalette,
    boldDefault: Boolean = false,
) {
    var i = 0
    val n = text.length
    while (i < n) {
        // Inline code: `code`
        if (text[i] == '`') {
            val end = text.indexOf('`', startIndex = i + 1)
            if (end > i + 1) {
                withStyle(
                    SpanStyle(
                        color = palette.blue,
                        background = palette.surfaceHigh,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (boldDefault) FontWeight.SemiBold else FontWeight.Medium,
                        fontSize = 13.5.sp,
                    ),
                ) {
                    append(" ${text.substring(i + 1, end)} ")
                }
                i = end + 1
                continue
            }
        }
        // Bold: **text**
        if (i + 1 < n && text[i] == '*' && text[i + 1] == '*') {
            val end = text.indexOf("**", startIndex = i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(color = palette.ink, fontWeight = FontWeight.SemiBold)) {
                    appendOrbitInlineSpans(text.substring(i + 2, end), palette, boldDefault = true)
                }
                i = end + 2
                continue
            }
        }
        // Strikethrough: ~~text~~
        if (i + 1 < n && text[i] == '~' && text[i + 1] == '~') {
            val end = text.indexOf("~~", startIndex = i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(color = palette.ink3, textDecoration = TextDecoration.LineThrough)) {
                    append(text.substring(i + 2, end))
                }
                i = end + 2
                continue
            }
        }
        // Markdown Link: [label](https://...)
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', startIndex = i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < n && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', startIndex = closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen).trim()
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = palette.blue,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                ),
                            ),
                        ) {
                            append(label)
                        }
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }
        // Single-asterisk italic: *text* (only when not surrounded by spaces)
        if (text[i] == '*' && i + 1 < n && text[i + 1] != ' ' && text[i + 1] != '*') {
            val end = text.indexOf('*', startIndex = i + 1)
            if (end > i + 1 && text[end - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = palette.ink)) {
                    append(text.substring(i + 1, end))
                }
                i = end + 1
                continue
            }
        }
        append(text[i])
        i++
    }
}

/**
 * Zero-flash, zero-jump Rich Markdown Renderer:
 * - Conflates rapid SSE token bursts smoothly onto ~32ms frames during streaming (`inProgress = true`) with full 1.0 opacity (eliminates 0.75-alpha `SrcOver` dimming flicker).
 * - Uses the EXACT same block layout, typography, line height, and paddings when transitioning from `inProgress = true` to `inProgress = false`, guaranteeing zero blank flash and zero pixel shift.
 * - Natively renders fenced code blocks (with 1-tap copy), pipe tables, clickable links, task lists, blockquotes, and headings.
 */
@Composable
private fun OrbitBufferedMarkdownText(
    raw: String,
    inProgress: Boolean,
    palette: OrbitPalette,
    onCopyCode: (String) -> Unit = {},
) {
    var throttledRaw by remember { mutableStateOf(raw) }
    val latestRaw by rememberUpdatedState(raw)

    LaunchedEffect(inProgress) {
        if (!inProgress) {
            throttledRaw = latestRaw
            return@LaunchedEffect
        }
        snapshotFlow { latestRaw }
            .conflate()
            .collect { nextText ->
                if (nextText != throttledRaw) {
                    throttledRaw = nextText
                    delay(28L)
                }
            }
    }

    val effectiveRaw = if (inProgress) throttledRaw else raw
    val blocks = remember(effectiveRaw) { parseOrbitMarkdownBlocks(effectiveRaw) }

    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is OrbitMdBlock.RichText -> {
                        val annotated = remember(block.text, palette) {
                            buildOrbitRichAnnotatedText(block.text, palette)
                        }
                        Text(
                            text = annotated,
                            style = SolType.Body.copy(fontSize = 15.5.sp, lineHeight = 24.sp),
                            color = palette.ink,
                        )
                    }
                    is OrbitMdBlock.CodeFence -> {
                        OrbitCodeBlockCard(
                            language = block.language,
                            code = block.code,
                            palette = palette,
                            onCopyCode = onCopyCode,
                        )
                    }
                    is OrbitMdBlock.Table -> {
                        OrbitMarkdownTableCard(
                            headers = block.headers,
                            rows = block.rows,
                            palette = palette,
                        )
                    }
                    OrbitMdBlock.Divider -> {
                        HorizontalDivider(color = palette.hairline)
                    }
                }
            }
        }
    }

    if (inProgress) {
        content()
    } else {
        SelectionContainer {
            content()
        }
    }
}

@Composable
private fun OrbitCodeBlockCard(
    language: String,
    code: String,
    palette: OrbitPalette,
    onCopyCode: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface)
            .border(0.75.dp, palette.border, RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.surfaceHigh.copy(alpha = if (palette.isDark) 0.7f else 0.6f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = language.ifBlank { "code" },
                style = SolType.Micro.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                color = palette.ink3,
                maxLines = 1,
            )
            Row(
                modifier = Modifier
                    .clip(SolShapes.Pill)
                    .clickable { onCopyCode(code) }
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .semantics { contentDescription = "复制代码" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OrbitIcon(OrbitIconKind.COPY, palette.ink2, 12.dp)
                Text(
                    text = "复制",
                    style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = code,
                style = SolType.Body.copy(
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = FontFamily.Monospace,
                ),
                color = palette.ink,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun OrbitMarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    palette: OrbitPalette,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surface)
            .border(0.8.dp, palette.border, RoundedCornerShape(14.dp))
            .horizontalScroll(rememberScrollState()),
    ) {
        Column(modifier = Modifier.width(IntrinsicSize.Max)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceHigh.copy(alpha = if (palette.isDark) 0.75f else 0.7f))
                    .height(IntrinsicSize.Min),
            ) {
                headers.forEachIndexed { idx, h ->
                    val annotated = remember(h, palette) { buildOrbitRichAnnotatedText(h, palette) }
                    Box(
                        modifier = Modifier
                            .widthIn(min = 84.dp, max = 240.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = annotated,
                            style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
                            color = palette.ink,
                        )
                    }
                    if (idx < headers.lastIndex) {
                        Box(Modifier.fillMaxHeight().width(0.75.dp).background(palette.border))
                    }
                }
            }
            rows.forEach { row ->
                HorizontalDivider(color = palette.border, thickness = 0.75.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                ) {
                    row.forEachIndexed { idx, cell ->
                        val annotated = remember(cell, palette) { buildOrbitRichAnnotatedText(cell, palette) }
                        Box(
                            modifier = Modifier
                                .widthIn(min = 84.dp, max = 240.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = annotated,
                                style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                                color = palette.ink2,
                            )
                        }
                        if (idx < row.lastIndex) {
                            Box(Modifier.fillMaxHeight().width(0.75.dp).background(palette.border))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OrbitInlineVirtualScreenCard(
    palette: OrbitPalette,
    appName: String,
    isTaskRunning: Boolean,
    virtualFrameFlow: StateFlow<Bitmap?>,
    virtualScreenActive: Boolean,
    onExpandInteractive: () -> Unit,
    onBringToMain: () -> Unit,
    onStopOrClose: () -> Unit,
) {
    val virtualFrame by virtualFrameFlow.collectAsState()
    var cachedValidFrame by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(virtualScreenActive) {
        if (!virtualScreenActive) cachedValidFrame = null
    }
    val freshBmp = virtualFrame?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
    if (freshBmp != null && freshBmp !== cachedValidFrame) {
        cachedValidFrame = freshBmp
    }
    val safeBmp = freshBmp ?: cachedValidFrame?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
    val safeImage: ImageBitmap? = remember(safeBmp) {
        safeBmp?.let { runCatching { it.asImageBitmap() }.getOrNull() }
    }

    val frameAspect = remember(safeBmp?.width, safeBmp?.height) {
        if (safeBmp != null && safeBmp.width > 0 && safeBmp.height > 0) {
            (safeBmp.width.toFloat() / safeBmp.height.toFloat()).coerceIn(0.42f, 2.2f)
        } else {
            0.48f
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(palette.surface)
            .border(1.dp, palette.border, RoundedCornerShape(22.dp))
            .padding(12.dp)
            .testTag("orbit-inline-virtual-screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (isTaskRunning) palette.blue else palette.green))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (appName.isBlank() || appName.contains("虚拟")) "后台独立虚拟屏 · 实时就绪" else "后台独立虚拟屏 · $appName",
                    style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "已开启输入法隔离 · 不影响主屏打字与语音",
                    style = SolType.Micro.copy(fontSize = 11.sp),
                    color = palette.ink3,
                    maxLines = 1,
                )
            }
            Text(
                text = if (isTaskRunning) "执行中" else "实时",
                style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = if (isTaskRunning) palette.blue else palette.green,
                modifier = Modifier
                    .clip(SolShapes.Pill)
                    .background(if (isTaskRunning) palette.blueContainer else palette.greenSoft)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 160.dp, max = 264.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (palette.isDark) Color(0xFF0E0F12) else Color(0xFFE6ECF4))
                .clickable(onClick = onExpandInteractive),
            contentAlignment = Alignment.Center,
        ) {
            if (safeImage != null && safeBmp != null) {
                Image(
                    bitmap = safeImage,
                    contentDescription = "后台虚拟屏实时画面",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .heightIn(max = 256.dp)
                        .aspectRatio(frameAspect, matchHeightConstraintsFirst = true)
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(20.dp),
                ) {
                    SolOrbitLogoMark(size = 26.dp)
                    Text(
                        text = "正在连接后台虚拟屏画面…",
                        style = SolType.Micro.copy(fontSize = 12.sp),
                        color = palette.ink2,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OrbitInlineActionPill(
                palette = palette,
                icon = OrbitIconKind.EXPAND,
                label = "放大操控",
                highlighted = true,
                onClick = onExpandInteractive,
                modifier = Modifier.weight(1.2f),
            )
            OrbitInlineActionPill(
                palette = palette,
                icon = OrbitIconKind.POP_OUT,
                label = "切到主屏",
                highlighted = false,
                onClick = onBringToMain,
                modifier = Modifier.weight(1f),
            )
            OrbitInlineActionPill(
                palette = palette,
                icon = OrbitIconKind.CLOSE,
                label = if (isTaskRunning) "停止" else "关闭",
                highlighted = false,
                danger = true,
                onClick = onStopOrClose,
                modifier = Modifier.weight(0.85f),
            )
        }
    }
}

@Composable
private fun OrbitInlineActionPill(
    palette: OrbitPalette,
    icon: OrbitIconKind,
    label: String,
    highlighted: Boolean,
    danger: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        highlighted -> palette.blueContainer
        danger -> palette.redSoft
        else -> palette.bg
    }
    val fg = when {
        highlighted -> palette.onBlueContainer
        danger -> palette.red
        else -> palette.ink2
    }
    Row(
        modifier = modifier
            .clip(SolShapes.Pill)
            .background(bg)
            .border(0.75.dp, if (highlighted || danger) Color.Transparent else palette.border, SolShapes.Pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        OrbitIcon(icon, fg, 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun OrbitGenUiCard(
    palette: OrbitPalette,
    spec: SolGenerativeUiSpec,
    onCopy: (String) -> Unit = {},
    onSpeak: (String) -> Unit = {},
    onRunPrompt: (String) -> Unit,
) {
    val cleanBadge = remember(spec.badge) {
        val b = spec.badge.trim()
        if (b.isBlank() || b.equals("Generative UI", ignoreCase = true)) "智能卡片" else b
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(palette.surface)
            .border(0.85.dp, palette.border, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = spec.title.ifBlank { "智能交互卡片" },
                style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = cleanBadge,
                style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                color = palette.onBlueContainer,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(SolShapes.Pill)
                    .background(palette.blueContainer)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        if (spec.subtitle.isNotBlank()) {
            Text(text = spec.subtitle, style = SolType.Micro.copy(fontSize = 12.sp), color = palette.ink2)
        }
        if (spec.metrics.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                spec.metrics.take(6).chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { m ->
                            val valueColor = when (m.tone.lowercase()) {
                                "ok", "good" -> palette.green
                                "bad", "danger", "error" -> palette.red
                                "warn", "warning" -> palette.amber
                                else -> palette.blue
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.bg)
                                    .border(0.75.dp, palette.border, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = m.label,
                                    style = SolType.Micro.copy(fontSize = 11.sp),
                                    color = palette.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = m.value,
                                    style = SolType.BodyStrong.copy(fontSize = 14.5.sp, fontFeatureSettings = "tnum"),
                                    color = valueColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (spec.items.isNotEmpty()) {
            val sanitizeRe = remember { Regex("""#\d+\b|\b[a-z]+(?:\.[a-z0-9_]+){2,}\b""") }
            spec.items.take(6).forEach { item ->
                val cleanText = remember(item.text) { item.text.replace(sanitizeRe, "").trim() }
                val cleanDetail = remember(item.detail) { item.detail.replace(sanitizeRe, "").trim() }
                if (cleanText.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .padding(top = 3.dp)
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(if (item.checked) palette.greenSoft else palette.surfaceHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.checked) OrbitIcon(OrbitIconKind.CHECK, palette.green, 9.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(cleanText, style = SolType.Body.copy(fontSize = 13.5.sp), color = palette.ink)
                            if (cleanDetail.isNotEmpty()) {
                                Text(cleanDetail, style = SolType.Micro.copy(fontSize = 11.5.sp), color = palette.ink3)
                            }
                        }
                    }
                }
            }
        }
        if (spec.actions.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                spec.actions.take(4).forEach { act ->
                    Text(
                        text = act.label,
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = palette.onBlueContainer,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(palette.blueContainer)
                            .clickable {
                                val p = act.prompt.trim()
                                when {
                                    p.startsWith("sol://copy:") -> onCopy(p.removePrefix("sol://copy:").trim())
                                    p.startsWith("sol://speak:") -> onSpeak(p.removePrefix("sol://speak:").trim())
                                    else -> onRunPrompt(p)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OrbitToolbarIcon(
    kind: OrbitIconKind,
    tint: Color,
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .dawnPressable(onClick = onClick, label = label, pressedScale = 0.86f),
        contentAlignment = Alignment.Center,
    ) {
        OrbitIcon(kind, tint, 17.dp)
    }
}
