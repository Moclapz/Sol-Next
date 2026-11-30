/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.canvas.orbit

import ai.sol.next.SolNextApp
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.os.SolOsAccessibilityService
import ai.sol.next.os.SolPermissionBootstrap
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/**
 * Native Material 3 Mandatory Permission Setup Screen (Permissions -> Workspace).
 * Users MUST grant all 3 mandatory permission groups (Voice/Notif/Calls, Accessibility, Overlay & Battery Keep-Alive)
 * before entering the workspace. Zero skip bypass while any mandatory permission is missing.
 */
@Composable
fun SolOrbitOnboardingScreen(
    isDark: Boolean,
    app: SolNextApp,
    bgConnected: Boolean,
    permAudit: SolPermissionBootstrap.PermissionAudit,
    notifGranted: Boolean,
    callPermsGranted: Boolean,
    isHarmonySystem: Boolean,
    onRequestAllRuntimePermissions: () -> Unit,
    onStartWirelessPairing: () -> Unit,
    onManualRefresh: () -> Unit,
    onEnterWorkspace: () -> Unit,
    onSkipWirelessStep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wirelessState by app.wirelessAdb.state.collectAsState()

    LaunchedEffect(Unit) {
        if (!isHarmonySystem) {
            app.wirelessAdb.refreshEnvironmentStatus()
        }
    }

    val micGranted = permAudit.allRuntimeGranted
    val step1Granted = micGranted && notifGranted && callPermsGranted
    val a11yGranted = permAudit.specialItems.firstOrNull { it.id == "a11y" }?.granted == true
    val overlayGranted = permAudit.specialItems.firstOrNull { it.id == "overlay" }?.granted == true
    val batteryGranted = permAudit.specialItems.firstOrNull { it.id == "battery" }?.granted == true
    val step3Granted = overlayGranted && batteryGranted
    val wirelessNeeded = !isHarmonySystem
    val wirelessGranted = !wirelessNeeded || bgConnected
    val mandatoryDone = step1Granted && a11yGranted && step3Granted
    val mandatoryRemainingCount = (if (step1Granted) 0 else 1) +
        (if (a11yGranted) 0 else 1) +
        (if (step3Granted) 0 else 1)
    val allDone = mandatoryDone && wirelessGranted

    // Once mandatory permissions AND wireless helper are both satisfied during onboarding,
    // record onboarding Step 4 completion so subsequent cold starts (before ADB socket reconnects)
    // or outdoor 5G sessions NEVER re-trap the user in onboarding!
    LaunchedEffect(mandatoryDone, bgConnected) {
        if (mandatoryDone && bgConnected && !app.settings.onboardingWirelessSkipped.value) {
            app.settings.setOnboardingWirelessSkipped(true)
        }
    }

    val step3Subtitle = when {
        step3Granted -> "Ready · floating controls and background running are stable"
        !overlayGranted && !batteryGranted -> "Keeps tasks running stably in the background, with a floating ball for control across apps"
        !overlayGranted -> "Still needs \u201cDisplay over other apps\u201d \u2014 then you can view or pause tasks from any app"
        else -> "Still needs the battery optimization whitelist \u2014 background tasks will not be suspended while you chat in other apps"
    }

    fun openAccessibilitySettings() {
        val component = ComponentName(context.packageName, SolOsAccessibilityService::class.java.name).flattenToString()
        val highlight = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(":settings:fragment_args_key", component)
            putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", component) })
        }
        runCatching { context.startActivity(highlight) }
            .onFailure { SolPermissionBootstrap.launchSpecialPermission(context, "a11y") }
        onManualRefresh()
    }

    fun openOverlayOrBattery() {
        if (!overlayGranted) {
            SolPermissionBootstrap.launchSpecialPermission(context, "overlay")
        } else {
            SolPermissionBootstrap.launchSpecialPermission(context, "battery")
        }
        onManualRefresh()
    }

    fun triggerWireless() {
        app.wirelessAdb.refreshEnvironmentStatus()
        if (wirelessState.paired && !wirelessState.busy) {
            scope.launch { app.wirelessAdb.connectAndLaunchHelper(silent = false) }
        } else {
            onStartWirelessPairing()
        }
    }

    val hairlineColor = palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .testTag("sol-orbit-onboarding"),
    ) {
        // Subtle studio bottom atmospheric wash
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.55f to palette.chatBottomGlow.copy(alpha = if (palette.isDark) 0.24f else 0.30f),
                        1.0f to palette.chatBottomGlow.copy(alpha = if (palette.isDark) 0.48f else 0.62f),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 18.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OrbitOnboardingStepHeader(palette = palette, activeStep = 2)

                // Centered iconic 96dp 3D Research Spirit Fox Logo over soft ambient radial glow
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .size(144.dp)
                        .background(
                            brush = Brush.radialGradient(
                                0.0f to palette.blue.copy(alpha = if (palette.isDark) 0.28f else 0.18f),
                                0.56f to palette.blue.copy(alpha = if (palette.isDark) 0.10f else 0.06f),
                                1.0f to Color.Transparent,
                            ),
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    SolOrbitLogoMark(size = 96.dp)
                }

                Text(
                    text = "Start the Sol Next flagship experience",
                    style = SolType.Title.copy(
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp,
                        lineHeight = 34.sp,
                    ),
                    color = palette.ink,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Full-stack flagship engine with native AI task agents \u2014 grant the core permissions to step into your workspace",
                    style = SolType.Body.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                    color = palette.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )

                Spacer(Modifier.height(4.dp))

                // Calm 3-point flagship capability highlights (16dp padding & 0.5dp hairline borders)
                OrbitOnboardingCapabilityCard(
                    palette = palette,
                    icon = OrbitIconKind.MIC,
                    title = "SenseVoice real-time voice \u00b7 Hi-Res audio engine",
                    subtitle = "100% in-house 64-bit DSP high-resolution tuning with ultra-low-latency full-duplex real-time voice",
                )
                Spacer(Modifier.height(4.dp))

                Text(
                    text = "Required permissions",
                    style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                )

                OrbitOnboardingStepCard(
                    palette = palette,
                    index = 1,
                    title = "Voice chat, notification announcements & call answering",
                    subtitle = "Grant microphone, notification and phone permissions for real-time voice, spoken alerts and incoming-call handling",
                    grantedLabel = "Ready \u00b7 real-time voice and notification services available",
                    granted = step1Granted,
                    requiredBadge = "Required",
                    actionLabel = "Grant all",
                    onAction = onRequestAllRuntimePermissions,
                )

                OrbitOnboardingStepCard(
                    palette = palette,
                    index = 2,
                    title = "Cross-app task agent (accessibility service)",
                    subtitle = "Let the assistant read the screen and handle price checks, routes, orders and everyday chores for you",
                    grantedLabel = "Ready \u00b7 cross-app automation enabled",
                    granted = a11yGranted,
                    requiredBadge = "Required",
                    actionLabel = "Enable",
                    onAction = ::openAccessibilitySettings,
                )

                OrbitOnboardingStepCard(
                    palette = palette,
                    index = 3,
                    title = "Floating controls & stable background running",
                    subtitle = step3Subtitle,
                    grantedLabel = "Ready \u00b7 floating ball and background running are stable",
                    granted = step3Granted,
                    requiredBadge = "Required",
                    actionLabel = if (!overlayGranted) "Enable overlay" else "Allow background",
                    onAction = ::openOverlayOrBattery,
                )

                if (wirelessNeeded) {
                    OrbitOnboardingStepCard(
                        palette = palette,
                        index = 4,
                        title = "Independent background screen (wireless debugging)",
                        subtitle = if (bgConnected) "Background screen connected \u00b7 tasks run without taking over your screen" else "Once on, the assistant runs apps on a separate background screen without disturbing your chats or shows",
                        grantedLabel = "Connected \u00b7 background screen ready",
                        granted = wirelessGranted,
                        requiredBadge = "Recommended",
                        actionLabel = if (wirelessState.paired) "Connect now" else "Pair",
                        onAction = ::triggerWireless,
                    )
                }
            }

            // Generous 54dp Primary CTA Pill — strictly guides through every missing mandatory permission
            val primaryLabel = when {
                allDone -> "All ready \u00b7 Enter Sol Next"
                !step1Granted -> "Step 1: Grant voice, notification & phone permissions"
                !a11yGranted -> "Step 2: Enable the cross-app task agent (accessibility)"
                !overlayGranted -> "Step 3: Enable the cross-app floating window"
                !batteryGranted -> "Step 3: Allow stable background running (battery whitelist)"
                else -> if (wirelessState.paired) "Connect the background screen now" else "Pair the background screen (recommended)"
            }
            val primaryAction: () -> Unit = when {
                allDone -> ({
                    app.settings.setOnboardingWirelessSkipped(true)
                    onEnterWorkspace()
                })
                !step1Granted -> onRequestAllRuntimePermissions
                !a11yGranted -> ::openAccessibilitySettings
                !step3Granted -> ::openOverlayOrBattery
                else -> ::triggerWireless
            }

            Button(
                onClick = primaryAction,
                shape = SolShapes.Pill,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.blue,
                    contentColor = palette.onBlue,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("orbit-onboarding-primary"),
            ) {
                Text(
                    text = primaryLabel,
                    style = SolType.BodyStrong.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
                )
            }

            // ZERO bypass while any mandatory permission (Step 1, 2, or 3) is still missing!
            when {
                !mandatoryDone -> {
                    Text(
                        text = "Please enable the 3 required permissions above ($mandatoryRemainingCount remaining) to start using the app",
                        style = SolType.Micro.copy(fontSize = 12.sp),
                        color = palette.ink3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp, bottom = 14.dp),
                    )
                }
                !allDone -> {
                    TextButton(
                        onClick = onSkipWirelessStep,
                        modifier = Modifier
                            .padding(top = 4.dp, bottom = 10.dp)
                            .testTag("orbit-onboarding-enter-after-mandatory"),
                    ) {
                        Text(
                            text = "Core permissions are all ready \u2014 pair the background screen later \u00b7 Enter now \u203a",
                            style = SolType.Micro.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                            color = palette.blue,
                        )
                    }
                }
                else -> {
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun OrbitOnboardingCapabilityCard(
    palette: OrbitPalette,
    icon: OrbitIconKind,
    title: String,
    subtitle: String,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (palette.isDark) palette.surface else Color.White,
        border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(palette.blueContainer.copy(alpha = 0.80f)),
                contentAlignment = Alignment.Center,
            ) {
                OrbitIcon(icon, palette.onBlueContainer, 18.dp)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    style = SolType.BodyStrong.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                    color = palette.ink3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OrbitOnboardingStepCard(
    palette: OrbitPalette,
    index: Int,
    title: String,
    subtitle: String,
    grantedLabel: String = "Enabled",
    granted: Boolean,
    requiredBadge: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val hairlineColor = palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)
    Surface(
        onClick = { if (!granted) onAction() },
        shape = RoundedCornerShape(20.dp),
        color = if (palette.isDark) palette.surface else Color.White,
        border = BorderStroke(
            width = 0.5.dp,
            color = if (granted) palette.green.copy(alpha = 0.34f) else hairlineColor,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (granted) palette.greenSoft else palette.blueContainer.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                if (granted) {
                    OrbitIcon(OrbitIconKind.CHECK, palette.green, 17.dp)
                } else {
                    Text(
                        text = "$index",
                        style = SolType.BodyStrong.copy(fontSize = 14.sp),
                        color = palette.onBlueContainer,
                    )
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!granted) {
                        val isMandatory = requiredBadge == "Required"
                        Text(
                            text = requiredBadge,
                            style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                            color = if (isMandatory) palette.red else palette.ink3,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(SolShapes.Pill)
                                .background(
                                    if (isMandatory) palette.redSoft
                                    else palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.05f),
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = if (granted) grantedLabel else subtitle,
                    style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                    color = if (granted) palette.green else palette.ink2,
                )
            }

            if (!granted) {
                Surface(
                    onClick = onAction,
                    shape = SolShapes.Pill,
                    color = palette.blueContainer.copy(alpha = 0.85f),
                ) {
                    Text(
                        text = actionLabel,
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.onBlueContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}
