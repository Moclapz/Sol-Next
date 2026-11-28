/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.canvas.orbit

import ai.sol.next.SolNextApp
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.canvas.v8.SolVirtualScreenStatus
import ai.sol.next.canvas.v8.dawnPressable
import ai.sol.next.session.SolSessionHub
import ai.sol.next.settings.SolSettingsStore
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import ai.sol.next.voice.SolLiveVoiceEngine
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.sin

/**
 * Sol Next Full-Screen On-Device Realtime Voice Experience
 * powered natively by the built-in 4-stage On-Device Neural Voice System
 * (GTCRN 16kHz -> Silero VAD v5 -> X-ASR 160ms Streaming -> DeepSeek V4.1 Flash -> Kokoro v1.1 24kHz HD):
 *
 * - Top bar with `对话 | 任务` mode switcher, **24kHz Kokoro Voice Timbre Capsule**, and `切回对话`
 * - Centered bottom **Glowing Blue-White-Indigo Voice Orb** flanked by
 *   circular translucent buttons (`[虚拟屏]` `[扬声器]`  **[Glowing Voice Pill]**  `[🎙]` `[✕]`)
 * - Translucent dark rounded speech caption bubble with speaker role & natural barge-in prompt
 * - Preserves Sol Next's original `SolOrbitLogoMark` & simultaneous task/virtual-screen card (`边语音边执行任务`)
 * - Isolates 60fps amplitude & wave-phase reads strictly inside leaf `Canvas` composables (0 layout recompositions/sec)
 */
@Composable
fun SolOrbitLiveVoiceScreen(
    mode: SolOrbitMode,
    onSelectMode: (SolOrbitMode) -> Unit,
    voiceState: SolLiveVoiceEngine.VoiceState,
    micAmplitudeFlow: StateFlow<Float>,
    aiAmplitudeFlow: StateFlow<Float>,
    micMuted: Boolean,
    speakerOn: Boolean,
    liveTurn: SolSessionHub.LiveTurn?,
    virtualScreen: SolVirtualScreenStatus,
    virtualFrameFlow: StateFlow<Bitmap?>,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onTogglePauseResume: () -> Unit,
    onOpenVirtualScreenInChat: () -> Unit,
    onReturnToChatKeepingVoice: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onHangUp: () -> Unit,
    neuralVoiceSid: Int? = null,
    onSelectNeuralVoiceSid: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val app = LocalContext.current.applicationContext as? SolNextApp
    val appVoiceSidFlow = app?.settings?.neuralVoiceSid
    val collectedSid = if (appVoiceSidFlow != null) {
        appVoiceSidFlow.collectAsState().value
    } else {
        SolSettingsStore.VOICE_SID_ZH_FEMALE_NATURAL
    }
    val activeVoiceSid = neuralVoiceSid ?: collectedSid
    val activeVoiceLabel = remember(activeVoiceSid) {
        SolSettingsStore.NEURAL_VOICE_OPTIONS.firstOrNull { it.first == activeVoiceSid }?.second ?: "自然女声"
    }
    var timbreMenuOpen by remember { mutableStateOf(false) }
    val inf = rememberInfiniteTransition(label = "orbit_live_aurora")
    val wavePhaseState = inf.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "orbit_live_phase",
    )

    val isTaskRunning = liveTurn?.active == true && liveTurn.conversational != true

    val phaseText = when {
        micMuted -> "麦克风已静音"
        isTaskRunning -> "后台任务执行中 · 随时说话调整"
        voiceState.phase == SolLiveVoiceEngine.VoicePhase.SPEAKING -> "Sol Next 正在语音回复…"
        voiceState.phase == SolLiveVoiceEngine.VoicePhase.CONNECTING -> "正在启动端侧实时语音…"
        voiceState.phase == SolLiveVoiceEngine.VoicePhase.EXECUTING -> "正在理解并执行指令…"
        voiceState.phase == SolLiveVoiceEngine.VoicePhase.LISTENING -> "正在聆听 · 随时说话"
        voiceState.phase == SolLiveVoiceEngine.VoicePhase.ERROR -> voiceState.errorMessage ?: "点击下方光晕胶囊重新开始"
        else -> "点击下方光晕胶囊开始实时对话"
    }

    val captionSpeakerRole = when {
        voiceState.partialUserText.isNotBlank() -> "正在识别你的语音"
        voiceState.liveAiText.isNotBlank() -> "Sol Next · $activeVoiceLabel"
        voiceState.lastUserText.isNotBlank() -> "你刚才说"
        else -> "X-ASR 160ms 流式识别 · Matcha 极速神经合成"
    }

    val liveBubbleText = when {
        voiceState.partialUserText.isNotBlank() -> "“${voiceState.partialUserText}”"
        voiceState.liveAiText.isNotBlank() -> voiceState.liveAiText
        voiceState.lastUserText.isNotBlank() -> "“${voiceState.lastUserText}”"
        else -> "直接自然开口，随时可打断回复，全程端侧离线语音处理"
    }

    val showModelConfigAction = voiceState.phase == SolLiveVoiceEngine.VoicePhase.ERROR &&
        (voiceState.needsApiKeyConfig || (voiceState.errorMessage?.contains("API", ignoreCase = true) == true))

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF070A12), Color(0xFF0B1120), Color(0xFF070C18)),
                ),
            )
            .testTag("sol-orbit-live-voice"),
    ) {
        // Subtle ambient deep-blue aurora beneath the stage (reads amplitude strictly in leaf composable)
        OrbitLiveBottomAurora(
            phaseProvider = { wavePhaseState.value },
            micAmplitudeFlow = micAmplitudeFlow,
            aiAmplitudeFlow = aiAmplitudeFlow,
            micMuted = micMuted,
            isSpeaking = voiceState.phase == SolLiveVoiceEngine.VoicePhase.SPEAKING,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Bar: Mode Pill (`对话 | 任务`) + 24kHz Voice Timbre Switcher Capsule + `切回对话` Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(Color(0x28FFFFFF))
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val chatSel = mode == SolOrbitMode.CHAT
                    Text(
                        text = "对话",
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = Color(0xFFFFFFFF),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(if (chatSel) Color(0x3DFFFFFF) else Color.Transparent)
                            .clickable { onSelectMode(SolOrbitMode.CHAT) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                    val taskSel = mode == SolOrbitMode.TASK
                    Text(
                        text = "任务",
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = Color(0xFFFFFFFF),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(if (taskSel) Color(0xFF1A73E8) else Color.Transparent)
                            .clickable { onSelectMode(SolOrbitMode.TASK) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }

                // 24kHz Kokoro Voice Timbre Capsule Switcher (`自然女声 / 温柔女声 / 沉稳男声 / 英文 Sol`)
                Box {
                    Row(
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(Color(0x2AFFFFFF))
                            .border(0.75.dp, Color(0x33A8C7FA), SolShapes.Pill)
                            .clickable { timbreMenuOpen = true }
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                            .semantics { contentDescription = "切换 24kHz 语音音色，当前 $activeVoiceLabel" }
                            .testTag("orbit-live-voice-sid"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OrbitIcon(OrbitIconKind.SPEAKER, Color(0xFFA8C7FA), 13.dp)
                        Text(
                            text = activeVoiceLabel,
                            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = Color(0xFFFFFFFF),
                            maxLines = 1,
                            softWrap = false,
                        )
                        OrbitIcon(OrbitIconKind.CHEVRON_DOWN, Color(0xFFB6C9EE), 12.dp)
                    }

                    DropdownMenu(
                        expanded = timbreMenuOpen,
                        onDismissRequest = { timbreMenuOpen = false },
                        containerColor = Color(0xFF181C26),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text(
                            text = "端侧 24kHz 高清音色",
                            style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = Color(0xFF8AB4F8),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                        SolSettingsStore.NEURAL_VOICE_OPTIONS.forEach { (sid, label) ->
                            val selected = activeVoiceSid == sid
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                                            if (selected) {
                                                OrbitIcon(OrbitIconKind.CHECK, Color(0xFF6DD58C), 14.dp)
                                            }
                                        }
                                        Text(
                                            text = label,
                                            style = SolType.Body.copy(
                                                fontSize = 14.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            ),
                                            color = if (selected) Color(0xFFFFFFFF) else Color(0xFFD2E3FC),
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                },
                                onClick = {
                                    timbreMenuOpen = false
                                    if (onSelectNeuralVoiceSid != null) {
                                        onSelectNeuralVoiceSid(sid)
                                    } else {
                                        app?.settings?.setNeuralVoiceSid(sid)
                                    }
                                    if (!voiceState.active) {
                                        app?.voiceSpeaker?.previewVoice(sid)
                                    }
                                },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(Color(0x2AFFFFFF))
                        .dawnPressable(onClick = onReturnToChatKeepingVoice, label = "切回对话", pressedScale = 0.94f)
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                        .testTag("orbit-live-return-chat"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OrbitIcon(OrbitIconKind.CHAT_BACK, Color(0xFFFFFFFF), 14.dp)
                    Text(
                        text = if (mode == SolOrbitMode.TASK) "看任务" else "切回对话",
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = Color(0xFFFFFFFF),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            // Simultaneous Live Task + Virtual Screen Floating Card (leaf-collects `virtualFrameFlow`)
            if (isTaskRunning || virtualScreen.active) {
                OrbitLiveTaskPreviewCard(
                    taskTitle = liveTurn?.intentText?.take(28)?.ifBlank { "后台任务执行中" }
                        ?: "后台虚拟屏 · ${virtualScreen.appName.ifBlank { "运行中" }}",
                    stepHint = liveTurn?.statusHint?.ifBlank {
                        liveTurn.logs.lastOrNull()?.replace(Regex("""^\[\d{2}:\d{2}:\d{2}]\s*"""), "") ?: "正在独立虚拟屏执行…"
                    } ?: "点击查看并交互操控",
                    stepCount = liveTurn?.logs?.size ?: 0,
                    isTaskRunning = isTaskRunning,
                    virtualFrameFlow = virtualFrameFlow,
                    onOpenInChat = onOpenVirtualScreenInChat,
                )
                Spacer(Modifier.height(14.dp))
            }

            // Center Stage: Original Sol Orbit Logo + On-Device Realtime Voice Badge + Translucent Dark Speech Bubble
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (!isTaskRunning && !virtualScreen.active) {
                    SolOrbitLogoMark(size = 66.dp)
                    Spacer(Modifier.height(18.dp))
                }

                Text(
                    text = voiceState.engineTag.ifBlank { "内置端侧实时语音 · 免配 API" },
                    style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    color = Color(0xFFB6C9EE),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(Color(0x1EFFFFFF))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )

                Spacer(Modifier.height(12.dp))

                Text(
                    text = phaseText,
                    style = SolType.Title.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium),
                    color = Color(0xFFFFFFFF),
                    textAlign = TextAlign.Center,
                )

                if (showModelConfigAction) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "配置模型与 API ›",
                        style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFA8C7FA),
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(Color(0xFF1A3478))
                            .clickable(onClick = onOpenModelSettings)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                Spacer(Modifier.height(22.dp))

                // Translucent Dark Speech Bubble with Speaker Role & Natural Barge-In Hint
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(Color(0xCC121419))
                        .border(0.8.dp, Color(0x26FFFFFF), RoundedCornerShape(28.dp))
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = captionSpeakerRole,
                        style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        color = if (voiceState.partialUserText.isNotBlank()) Color(0xFF6DD58C) else Color(0xFF8AB4F8),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AnimatedContent(
                        targetState = liveBubbleText,
                        transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(90)) },
                        label = "live_caption_transition",
                    ) { caption ->
                        Text(
                            text = caption,
                            style = SolType.Body.copy(fontSize = 15.5.sp, lineHeight = 23.sp),
                            color = Color(0xFFE8EAED),
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (voiceState.phase == SolLiveVoiceEngine.VoicePhase.SPEAKING && !micMuted) {
                        Text(
                            text = "直接开口即可随时打断",
                            style = SolType.Micro.copy(fontSize = 11.sp),
                            color = Color(0xFF9AA0A6),
                        )
                    }
                }
            }

            // Bottom Control Dock: `[虚拟屏] [扬声器]    [=== Glowing Voice Pill Orb ===]    [🎙] [✕]`
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OrbitLiveCircleButton(
                    icon = OrbitIconKind.VIRTUAL_PHONE,
                    active = virtualScreen.active,
                    accentBlue = virtualScreen.active,
                    label = "虚拟屏",
                    onClick = onOpenVirtualScreenInChat,
                    tag = "orbit-live-vscreen",
                )
                OrbitLiveCircleButton(
                    icon = if (speakerOn) OrbitIconKind.SPEAKER else OrbitIconKind.VOLUME_OFF,
                    active = false,
                    accentBlue = false,
                    label = if (speakerOn) "扬声器" else "听筒",
                    onClick = onToggleSpeaker,
                    tag = "orbit-live-speaker",
                )

                OrbitLiveGlowingCenterPill(
                    phaseProvider = { wavePhaseState.value },
                    micAmplitudeFlow = micAmplitudeFlow,
                    aiAmplitudeFlow = aiAmplitudeFlow,
                    micMuted = micMuted,
                    active = voiceState.active,
                    onClick = onTogglePauseResume,
                    modifier = Modifier.testTag("orbit-live-pause"),
                )

                OrbitLiveCircleButton(
                    icon = if (micMuted) OrbitIconKind.MIC_OFF else OrbitIconKind.MIC,
                    active = micMuted,
                    accentBlue = false,
                    label = if (micMuted) "已静音" else "静音",
                    onClick = onToggleMute,
                    tag = "orbit-live-mute",
                )
                OrbitLiveCircleButton(
                    icon = OrbitIconKind.CLOSE,
                    active = false,
                    accentBlue = false,
                    danger = true,
                    label = "结束",
                    onClick = onHangUp,
                    tag = "orbit-live-hangup",
                )
            }
        }
    }
}

/**
 * Center Glowing Blue-White-Indigo Voice Pill Orb.
 * Tapping pauses/resumes realtime on-device voice listening.
 */
@Composable
private fun OrbitLiveGlowingCenterPill(
    phaseProvider: () -> Float,
    micAmplitudeFlow: StateFlow<Float>,
    aiAmplitudeFlow: StateFlow<Float>,
    micMuted: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val micAmp by micAmplitudeFlow.collectAsState()
    val aiAmp by aiAmplitudeFlow.collectAsState()

    Box(
        modifier = modifier
            .size(width = 104.dp, height = 56.dp)
            .clip(SolShapes.Pill)
            .background(Color(0xFF0A0D16))
            .border(0.9.dp, Color(0x45A8C7FA), SolShapes.Pill)
            .dawnPressable(onClick = onClick, label = if (active) "暂停语音" else "继续语音", pressedScale = 0.93f),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val phase = phaseProvider()
            val energy = if (micMuted) aiAmp else maxOf(micAmp, aiAmp)
            val w = size.width
            val h = size.height
            val shift = sin(phase) * w * 0.14f
            val glowAlpha = if (active) (0.78f + energy * 0.22f).coerceIn(0.7f, 1f) else 0.42f

            // Deep indigo base gradient
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF060912), Color(0xFF173A9C), Color(0xFF4285F4)),
                ),
            )
            // Moving luminous cyan-blue core rising from bottom edge
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFFFFFFFF).copy(alpha = glowAlpha * 0.92f),
                    0.38f to Color(0xFF66B2FF).copy(alpha = glowAlpha * 0.85f),
                    0.75f to Color(0xFF2962FF).copy(alpha = glowAlpha * 0.50f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.60f + shift, h * 0.92f),
                    radius = w * (0.58f + energy * 0.20f),
                ),
                radius = w * 0.78f,
                center = Offset(w * 0.60f + shift, h * 0.92f),
            )
            // Soft violet secondary highlight on left edge
            drawCircle(
                brush = Brush.radialGradient(
                    0.0f to Color(0xFF7C8CFF).copy(alpha = glowAlpha * 0.65f),
                    1.0f to Color.Transparent,
                    center = Offset(w * 0.26f - shift * 0.6f, h * 0.86f),
                    radius = w * 0.48f,
                ),
                radius = w * 0.55f,
                center = Offset(w * 0.26f - shift * 0.6f, h * 0.86f),
            )
        }
        if (!active) {
            OrbitIcon(OrbitIconKind.PLAY, Color(0xFFFFFFFF), 20.dp)
        }
    }
}

@Composable
private fun OrbitLiveCircleButton(
    icon: OrbitIconKind,
    active: Boolean,
    accentBlue: Boolean,
    danger: Boolean = false,
    label: String,
    onClick: () -> Unit,
    tag: String,
) {
    val bg = when {
        accentBlue -> Color(0xFF1E3A8A)
        danger -> Color(0xE01C1D22)
        active -> Color(0xFFE8EAED)
        else -> Color(0xD81C1D22)
    }
    val fg = when {
        active && !accentBlue -> Color(0xFF131314)
        else -> Color(0xFFFFFFFF)
    }
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(bg)
            .border(0.75.dp, Color(0x28FFFFFF), CircleShape)
            .dawnPressable(onClick = onClick, label = label, pressedScale = 0.90f)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        OrbitIcon(kind = icon, tint = fg, size = 21.dp)
    }
}

@Composable
private fun OrbitLiveTaskPreviewCard(
    taskTitle: String,
    stepHint: String,
    stepCount: Int,
    isTaskRunning: Boolean,
    virtualFrameFlow: StateFlow<Bitmap?>,
    onOpenInChat: () -> Unit,
) {
    val virtualFrame by virtualFrameFlow.collectAsState()
    val safeBmp = virtualFrame?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
    val safeImage: ImageBitmap? = remember(safeBmp) {
        safeBmp?.let { runCatching { it.asImageBitmap() }.getOrNull() }
    }
    val ratio = remember(safeBmp?.width, safeBmp?.height) {
        if (safeBmp != null && safeBmp.width > 0 && safeBmp.height > 0) {
            (safeBmp.width.toFloat() / safeBmp.height.toFloat()).coerceIn(0.42f, 1.8f)
        } else 0.5f
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0x26FFFFFF))
            .border(1.dp, Color(0x38A8C7FA), RoundedCornerShape(22.dp))
            .clickable(onClick = onOpenInChat)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .height(80.dp)
                .aspectRatio(ratio, matchHeightConstraintsFirst = true)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF151A28)),
            contentAlignment = Alignment.Center,
        ) {
            if (safeImage != null) {
                Image(
                    bitmap = safeImage,
                    contentDescription = "虚拟屏实时预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                OrbitIcon(OrbitIconKind.VIRTUAL_PHONE, Color(0xFFA8C7FA), 22.dp)
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isTaskRunning) Color(0xFF6DD58C) else Color(0xFFA8C7FA)),
                )
                Text(
                    text = when {
                        isTaskRunning && stepCount > 0 -> "任务后台执行中 · 第 $stepCount 步"
                        isTaskRunning -> "任务后台执行中"
                        else -> "独立虚拟屏就绪"
                    },
                    style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = Color(0xFF6DD58C),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = taskTitle,
                style = SolType.BodyStrong.copy(fontSize = 14.sp),
                color = Color(0xFFFFFFFF),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stepHint,
                style = SolType.Micro.copy(fontSize = 12.sp),
                color = Color(0xFFC4D7F5),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OrbitLiveBottomAurora(
    phaseProvider: () -> Float,
    micAmplitudeFlow: StateFlow<Float>,
    aiAmplitudeFlow: StateFlow<Float>,
    micMuted: Boolean,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier,
) {
    val micAmp by micAmplitudeFlow.collectAsState()
    val aiAmp by aiAmplitudeFlow.collectAsState()

    Canvas(modifier) {
        val phase = phaseProvider()
        val energy = if (micMuted) aiAmp else maxOf(micAmp, aiAmp)
        val w = size.width
        val h = size.height
        val boost = (0.35f + energy * 1.10f + if (isSpeaking) 0.24f else 0f).coerceIn(0.3f, 1.45f)
        val baseY = h * (0.78f - boost * 0.04f)

        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color(0x994285F4),
                0.45f to Color(0x555E6CE6),
                0.80f to Color(0x1E4FC3F7),
                1.0f to Color.Transparent,
                center = Offset(w * 0.50f, h * 0.96f),
                radius = w * (0.80f + boost * 0.14f),
            ),
            radius = w * 1.05f,
            center = Offset(w * 0.50f, h * 0.96f),
        )

        val waves = listOf(
            Triple(Color(0x404FC3F7), 1.0f, 0.0f),
            Triple(Color(0x524285F4), 1.35f, 1.9f),
            Triple(Color(0x3D9B72CB), 0.82f, 3.6f),
        )
        waves.forEachIndexed { idx, (color, freq, offsetPhase) ->
            val path = Path().apply {
                moveTo(0f, h)
                val step = 16
                val amp = (18.dp.toPx() + idx * 7.dp.toPx()) * boost
                for (i in 0..step) {
                    val frac = i / step.toFloat()
                    val x = frac * w
                    val y = baseY + idx * 14.dp.toPx() +
                        sin(frac * PI.toFloat() * 2f * freq + phase + offsetPhase) * amp
                    lineTo(x, y)
                }
                lineTo(w, h)
                close()
            }
            drawPath(
                path = path,
                brush = Brush.verticalGradient(
                    colors = listOf(color, Color(0x0C1A73E8)),
                    startY = baseY - 26.dp.toPx(),
                    endY = h,
                ),
            )
        }
    }
}
