/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.canvas.orbit

import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.core.net.SolProviderGateway
import ai.sol.next.core.net.SolSharedHttp
import ai.sol.next.settings.SolSettingsStore
import ai.sol.next.ui.graphics.Sol3DFloatingPill
import ai.sol.next.ui.graphics.Sol3DSegmentedTrack
import ai.sol.next.ui.graphics.Sol3DSpatialCard
import ai.sol.next.ui.graphics.sol3DFresnelRimBrush
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Sol Next Top-Left Anchored Material 3 Model Dropdown Card.
 * Supports built-in DeepSeek Flash/Pro, custom Sub2API / New API / BYOK profiles,
 * 1-tap "只换模型名字" (model-name-only switch without re-entering URL/Key), and editing.
 */
@Composable
internal fun OrbitModelDropdownMenu(
    expanded: Boolean,
    palette: OrbitPalette,
    activeProfileId: String,
    customProfiles: List<SolSettingsStore.CustomModelProfile>,
    deepseekEffort: String,
    onDismiss: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onSelectEffort: (String) -> Unit,
    onRequestAddCustomModel: () -> Unit,
    onOpenAdvancedModelSettings: () -> Unit,
    onQuickSwitchModelId: (profileId: String, newModelId: String) -> Unit = { _, _ -> },
    onEditCustomProfile: (SolSettingsStore.CustomModelProfile) -> Unit = {},
) {
    var effortExpanded by remember(expanded) { mutableStateOf(false) }
    var quickSwitchTarget by remember { mutableStateOf<SolSettingsStore.CustomModelProfile?>(null) }

    val activeCustom = remember(activeProfileId, customProfiles) {
        customProfiles.firstOrNull { it.id == activeProfileId }
    }
    val app = LocalContext.current.applicationContext as? ai.sol.next.SolNextApp
    val scope = rememberCoroutineScope()
    val tokenSnapshot = if (app != null) {
        val snap by app.tokenCostLedger.snapshotFlow.collectAsState()
        snap
    } else {
        remember { ai.sol.next.core.net.SolTokenCostLedger.Snapshot() }
    }
    val geminiModels = if (app != null) {
        val list by app.settings.geminiModels.collectAsState()
        list
    } else {
        SolProviderGateway.GEMINI_FALLBACK_MODELS
    }
    val geminiLastRefreshedMs = if (app != null) {
        val ts by app.settings.geminiModelsLastRefreshedMs.collectAsState()
        ts
    } else {
        0L
    }
    val geminiIsLiveRefreshed = if (app != null) {
        val live by app.settings.geminiModelsIsLiveRefreshed.collectAsState()
        live
    } else {
        false
    }
    val builtinDeepseekRemoved = if (app != null) {
        val removed by app.settings.builtinDeepseekRemoved.collectAsState()
        removed
    } else {
        false
    }
    val geminiProfile = remember(customProfiles) {
        customProfiles.firstOrNull {
            it.id == SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID ||
                it.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true) ||
                it.displayName.equals("Google Gemini", ignoreCase = true)
        }
    }
    val otherCustomProfiles = remember(customProfiles, geminiProfile?.id) {
        customProfiles.filterNot { it.id == geminiProfile?.id }
    }
    val geminiSelected = (geminiProfile != null && activeProfileId == geminiProfile.id) ||
        activeProfileId == SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID
    val currentGeminiModelId = geminiProfile?.modelId?.ifBlank { SolProviderGateway.GEMINI_DEFAULT_MODEL }
        ?: SolProviderGateway.GEMINI_DEFAULT_MODEL

    var pickerRefreshing by remember { mutableStateOf(false) }
    var pickerRefreshMsg by remember { mutableStateOf<String?>(null) }
    var pickerRefreshErr by remember { mutableStateOf(false) }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(x = 0.dp, y = 6.dp),
        shape = RoundedCornerShape(24.dp),
        containerColor = palette.menuBg,
        shadowElevation = 10.dp,
        modifier = Modifier
            .widthIn(min = 278.dp, max = 324.dp)
            .testTag("orbit-model-picker-sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
        ) {
            // Featured Default Google Gemini Hero Card (default model: gemini-3.8-flash)
            Sol3DSpatialCard(
                onClick = {
                    val targetId = geminiProfile?.id ?: app?.settings?.setGeminiAsDefaultProvider()?.id
                        ?: SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID
                    onSelectProfile(targetId)
                    onDismiss()
                },
                shape = RoundedCornerShape(20.dp),
                containerColor = if (geminiSelected) palette.blueContainer.copy(alpha = 0.56f) else palette.surface.copy(alpha = 0.84f),
                borderColor = if (geminiSelected) palette.blue else palette.border,
                isDark = palette.isDark,
                accentTint = if (geminiSelected) palette.blue else Color.Unspecified,
                elevation = if (geminiSelected) 6.dp else 4.dp,
                interactiveTilt = true,
                maxTiltDeg = 4.5f,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("orbit-picker-gemini-hero-card"),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                            if (geminiSelected) {
                                OrbitIcon(OrbitIconKind.CHECK, palette.blue, 17.dp)
                            } else {
                                OrbitSparkleMark(size = 15.dp)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Text(
                                    text = "Google Gemini",
                                    style = SolType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Default",
                                    style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = palette.green,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .clip(SolShapes.Pill)
                                        .background(palette.greenSoft)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                text = buildString {
                                    append(currentGeminiModelId)
                                    if (geminiIsLiveRefreshed && geminiLastRefreshedMs > 0L) {
                                        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
                                        append(" · ${geminiModels.size} live (${fmt.format(java.util.Date(geminiLastRefreshedMs))})")
                                    } else {
                                        append(" · ${geminiModels.size} models")
                                    }
                                },
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.ink3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = {
                                if (pickerRefreshing || app == null) return@TextButton
                                val keyToUse = app.settings.effectiveGeminiApiKey()
                                if (keyToUse.isBlank()) {
                                    pickerRefreshErr = true
                                    pickerRefreshMsg = "Missing Gemini API key — check Settings"
                                    return@TextButton
                                }
                                pickerRefreshing = true
                                pickerRefreshMsg = null
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        SolProviderGateway.fetchGeminiNativeModels(apiKey = keyToUse)
                                    }
                                    pickerRefreshing = false
                                    if (result.ok && result.models.isNotEmpty()) {
                                        app.settings.setRefreshedGeminiModels(result.models)
                                        pickerRefreshErr = false
                                        pickerRefreshMsg = "✓ ${result.models.size} live models refreshed"
                                    } else {
                                        pickerRefreshErr = true
                                        pickerRefreshMsg = result.message.ifBlank { "Refresh failed (kept previous list)" }
                                    }
                                }
                            },
                            enabled = !pickerRefreshing,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("orbit-picker-gemini-refresh-btn"),
                        ) {
                            Text(
                                text = if (pickerRefreshing) "Refreshing…" else "Refresh models",
                                fontSize = 11.5.sp,
                                color = palette.blue,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }

                    // Horizontal rail of Gemini models (all live models after refresh, or the 7 current fallback models)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        geminiModels.forEach { mdl ->
                            val isActiveModel = geminiSelected && currentGeminiModelId == mdl
                            Surface(
                                onClick = {
                                    val saved = app?.settings?.setGeminiAsDefaultProvider(modelId = mdl)
                                    val targetId = saved?.id ?: geminiProfile?.id ?: SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID
                                    onQuickSwitchModelId(targetId, mdl)
                                    onSelectProfile(targetId)
                                    onDismiss()
                                },
                                shape = SolShapes.Pill,
                                color = if (isActiveModel) palette.blue else palette.surfaceHigh.copy(alpha = 0.78f),
                                border = BorderStroke(
                                    0.75.dp,
                                    if (isActiveModel) palette.blue else palette.border,
                                ),
                            ) {
                                Text(
                                    text = mdl,
                                    style = SolType.Micro.copy(
                                        fontSize = 11.2.sp,
                                        fontWeight = if (isActiveModel) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (isActiveModel) palette.onBlue else palette.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    if (pickerRefreshMsg != null) {
                        Text(
                            text = pickerRefreshMsg!!,
                            style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            color = if (pickerRefreshErr) palette.red else palette.green,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (otherCustomProfiles.isNotEmpty()) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(vertical = 5.dp),
                    color = palette.hairline,
                )
                otherCustomProfiles.forEach { profile ->
                    OrbitDropdownModelRow(
                        palette = palette,
                        title = profile.displayName,
                        subtitle = profile.modelId,
                        badge = profileBadgeLabel(profile),
                        selected = activeProfileId == profile.id,
                        onQuickSwapModel = {
                            onDismiss()
                            quickSwitchTarget = profile
                        },
                        onEdit = {
                            onDismiss()
                            onEditCustomProfile(profile)
                        },
                        onDelete = { onDeleteCustomProfile(profile.id) },
                        onClick = {
                            onSelectProfile(profile.id)
                            onDismiss()
                        },
                    )
                }
            }

            // Optional Built-in DeepSeek fallback rows (hidden once replaced/removed by the user)
            if (!builtinDeepseekRemoved) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    modifier = Modifier.padding(vertical = 5.dp),
                    color = palette.hairline,
                )
                OrbitDropdownModelRow(
                    palette = palette,
                    title = "DeepSeek V4.1 Flash",
                    subtitle = "Built-in fallback · fast chat & tasks",
                    badge = "Fallback",
                    selected = activeProfileId == SolSettingsStore.BUILTIN_DEEPSEEK_FLASH,
                    onClick = {
                        onSelectProfile(SolSettingsStore.BUILTIN_DEEPSEEK_FLASH)
                        onDismiss()
                    },
                )
                OrbitDropdownModelRow(
                    palette = palette,
                    title = "DeepSeek Pro",
                    subtitle = "Built-in fallback · deep reasoning",
                    badge = "Fallback",
                    selected = activeProfileId == SolSettingsStore.BUILTIN_DEEPSEEK_PRO,
                    onClick = {
                        onSelectProfile(SolSettingsStore.BUILTIN_DEEPSEEK_PRO)
                        onDismiss()
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val saved = app?.settings?.replaceDeepseekWithGemini()
                            if (saved != null) {
                                onSelectProfile(saved.id)
                            }
                        }
                        .padding(horizontal = 18.dp, vertical = 6.dp)
                        .testTag("orbit-picker-replace-deepseek-btn"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Replace DeepSeek with Gemini (hide built-in DeepSeek)",
                        style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.blue,
                    )
                }
            }

            // 1-Tap "只换模型名字" bar when a custom/Sub2API/New API profile is active
            if (activeCustom != null) {
                Sol3DSpatialCard(
                    onClick = {
                        onDismiss()
                        quickSwitchTarget = activeCustom
                    },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = palette.blueContainer.copy(alpha = 0.52f),
                    borderColor = palette.blue.copy(alpha = 0.35f),
                    isDark = palette.isDark,
                    accentTint = palette.blue,
                    elevation = 4.dp,
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("orbit-quick-swap-model-btn"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OrbitIcon(OrbitIconKind.LAYERS, palette.blue, 15.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Switch only the model name (keep the current endpoint & key)",
                                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.blue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Current: ${activeCustom.modelId}",
                                style = SolType.Micro.copy(fontSize = 12.sp),
                                color = palette.ink3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OrbitIcon(OrbitIconKind.CHEVRON_RIGHT, palette.blue, 14.dp)
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                modifier = Modifier.padding(vertical = 6.dp),
                color = palette.hairline,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { effortExpanded = !effortExpanded }
                    .padding(start = 46.dp, end = 18.dp, top = 10.dp, bottom = 10.dp)
                    .testTag("orbit-effort-toggle"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Thinking level",
                    style = SolType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Normal),
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (deepseekEffort == "high") "Deep" else "Lowest",
                    style = SolType.Micro.copy(fontSize = 12.5.sp),
                    color = palette.ink3,
                )
                Spacer(Modifier.width(6.dp))
                OrbitIcon(
                    kind = if (effortExpanded) OrbitIconKind.CHEVRON_UP else OrbitIconKind.CHEVRON_DOWN,
                    tint = palette.ink2,
                    size = 15.dp,
                )
            }

            AnimatedVisibility(visible = effortExpanded) {
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    OrbitEffortOptionRow(
                        palette = palette,
                        label = "Lowest (fast default \u00b7 quickest responses)",
                        selected = deepseekEffort != "high",
                        onClick = {
                            onSelectEffort("low")
                            onDismiss()
                        },
                    )
                    OrbitEffortOptionRow(
                        palette = palette,
                        label = "Deep (complex planning & code reasoning)",
                        selected = deepseekEffort == "high",
                        onClick = {
                            onSelectEffort("high")
                            onDismiss()
                        },
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                modifier = Modifier.padding(vertical = 6.dp),
                color = palette.hairline,
            )

            OrbitModelTokenUsageCard(
                palette = palette,
                snapshot = tokenSnapshot,
                compact = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )

            HorizontalDivider(
                thickness = 0.5.dp,
                modifier = Modifier.padding(vertical = 6.dp),
                color = palette.hairline,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        onRequestAddCustomModel()
                    }
                    .padding(horizontal = 16.dp, vertical = 11.dp)
                    .testTag("orbit-add-custom-model-btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    OrbitIcon(OrbitIconKind.PLUS, palette.blue, 18.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Add a model provider",
                        style = SolType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                        color = palette.blue,
                    )
                    Text(
                        text = "Supports Sub2API \u00b7 New API \u00b7 deep-link import",
                        style = SolType.Micro.copy(fontSize = 12.sp),
                        color = palette.ink3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDismiss()
                        onOpenAdvancedModelSettings()
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    OrbitIcon(OrbitIconKind.SETTINGS, palette.ink2, 16.dp)
                }
                Text(
                    text = "Model & gateway management",
                    style = SolType.Micro.copy(fontSize = 13.5.sp),
                    color = palette.ink2,
                )
            }
        }
    }

    quickSwitchTarget?.let { target ->
        OrbitQuickModelIdDialog(
            palette = palette,
            profile = target,
            onDismiss = { quickSwitchTarget = null },
            onConfirmModelId = { newModel ->
                quickSwitchTarget = null
                onQuickSwitchModelId(target.id, newModel)
            },
        )
    }
}

internal fun profileBadgeLabel(profile: SolSettingsStore.CustomModelProfile): String {
    return when (SolProviderGateway.normalizeProtocol(profile.protocol)) {
        SolProviderGateway.PROTO_SUB2API -> "Sub2API"
        SolProviderGateway.PROTO_NEWAPI -> "New API"
        SolProviderGateway.PROTO_ANTHROPIC -> "Claude"
        SolProviderGateway.PROTO_OPENAI_RESPONSES -> "Responses"
        else -> "API"
    }
}

/**
 * Displays live token usage and estimated USD cost read directly from [ai.sol.next.core.net.SolTokenCostLedger.snapshot]:
 *  1. Per-reply tokens + estimated cost
 *  2. Session total tokens + estimated cost
 *  3. Day total tokens + estimated cost
 */
@Composable
internal fun OrbitModelTokenUsageCard(
    palette: OrbitPalette,
    snapshot: ai.sol.next.core.net.SolTokenCostLedger.Snapshot,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ledgerCls = ai.sol.next.core.net.SolTokenCostLedger
    Surface(
        shape = RoundedCornerShape(if (compact) 16.dp else 18.dp),
        color = palette.surface.copy(alpha = if (palette.isDark) 0.88f else 0.94f),
        border = BorderStroke(0.75.dp, palette.border),
        modifier = modifier.testTag("orbit-model-token-usage-card"),
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (compact) 11.dp else 14.dp,
                vertical = if (compact) 9.dp else 11.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Token usage & est. cost",
                    style = SolType.Micro.copy(
                        fontSize = if (compact) 11.5.sp else 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${snapshot.totalRequests} calls · ${String.format(java.util.Locale.US, "%.2fx", snapshot.inputCostMultiplier)} in",
                    style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                    color = palette.blue,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(palette.blueContainer.copy(alpha = 0.65f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
            ) {
                OrbitTokenStatTile(
                    palette = palette,
                    label = "Per reply",
                    tokensText = ledgerCls.formatTokens(snapshot.perReplyTotalTokens),
                    costText = "Est. ${ledgerCls.formatUsd(snapshot.perReplyEstimatedCostUsd)}",
                    compact = compact,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("orbit-token-stat-per-reply"),
                )
                OrbitTokenStatTile(
                    palette = palette,
                    label = "Session total",
                    tokensText = ledgerCls.formatTokens(snapshot.sessionTotalTokens),
                    costText = "Est. ${ledgerCls.formatUsd(snapshot.sessionEstimatedCostUsd)}",
                    compact = compact,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("orbit-token-stat-session"),
                )
                OrbitTokenStatTile(
                    palette = palette,
                    label = "Day total",
                    tokensText = ledgerCls.formatTokens(snapshot.dayTotalTokens),
                    costText = "Est. ${ledgerCls.formatUsd(snapshot.dayEstimatedCostUsd)}",
                    compact = compact,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("orbit-token-stat-day"),
                )
            }
        }
    }
}

@Composable
private fun OrbitTokenStatTile(
    palette: OrbitPalette,
    label: String,
    tokensText: String,
    costText: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(if (compact) 11.dp else 13.dp),
        color = palette.bg.copy(alpha = if (palette.isDark) 0.52f else 0.72f),
        border = BorderStroke(0.5.dp, palette.hairline),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (compact) 7.dp else 9.dp,
                vertical = if (compact) 6.dp else 7.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = SolType.Micro.copy(fontSize = if (compact) 10.sp else 11.sp),
                color = palette.ink3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tokensText,
                style = SolType.Micro.copy(
                    fontSize = if (compact) 11.5.sp else 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = costText,
                style = SolType.Micro.copy(fontSize = if (compact) 10.sp else 11.sp),
                color = palette.blue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OrbitDropdownModelRow(
    palette: OrbitPalette,
    title: String,
    subtitle: String,
    badge: String?,
    selected: Boolean,
    onQuickSwapModel: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (selected) {
                OrbitIcon(OrbitIconKind.CHECK, palette.blue, 16.dp)
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = SolType.Body.copy(
                        fontSize = 14.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!badge.isNullOrBlank()) {
                    Text(
                        text = badge,
                        style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink2,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(SolShapes.Pill)
                            .background(palette.surface)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = subtitle,
                style = SolType.Micro.copy(fontSize = 12.sp),
                color = palette.ink3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (onQuickSwapModel != null) {
            Surface(
                onClick = onQuickSwapModel,
                shape = SolShapes.Pill,
                color = palette.blueContainer.copy(alpha = 0.62f),
                modifier = Modifier.semantics { contentDescription = "Switch model name only: $title" },
            ) {
                Text(
                    text = "Swap model",
                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.blue,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
        }

        if (onEdit != null) {
            IconButton(
                onClick = onEdit,
                modifier = Modifier
                    .size(26.dp)
                    .semantics { contentDescription = "Edit provider $title" },
            ) {
                OrbitIcon(OrbitIconKind.EDIT, palette.ink3, 14.dp)
            }
        }

        if (onDelete != null) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier
                    .size(26.dp)
                    .semantics { contentDescription = "Delete custom model $title" },
            ) {
                OrbitIcon(OrbitIconKind.TRASH, palette.ink3, 14.dp)
            }
        }
    }
}

@Composable
private fun OrbitEffortOptionRow(
    palette: OrbitPalette,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (selected) {
                OrbitIcon(OrbitIconKind.CHECK, palette.blue, 15.dp)
            }
        }
        Text(
            text = label,
            style = SolType.Micro.copy(
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            ),
            color = if (selected) palette.blue else palette.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Instant Model-Name-Only Switcher Dialog (`只换模型名`):
 * Preserves the provider's Base URL, API Key, and Protocol completely while swapping only `modelId`.
 * Supports searching cached/preset models AND 1-tap live `/v1/models` refresh for Sub2API / New API.
 */
@Composable
internal fun OrbitQuickModelIdDialog(
    palette: OrbitPalette,
    profile: SolSettingsStore.CustomModelProfile,
    onDismiss: () -> Unit,
    onConfirmModelId: (String) -> Unit,
) {
    val app = LocalContext.current.applicationContext as? ai.sol.next.SolNextApp
    val isGemini = remember(profile.id, profile.baseUrl) {
        profile.id == SolSettingsStore.DEFAULT_GEMINI_PROFILE_ID ||
            profile.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)
    }
    val scope = rememberCoroutineScope()
    var modelInput by remember(profile.id) { mutableStateOf(profile.modelId) }
    var fetchedModels by remember(profile.id) {
        if (isGemini && app != null) {
            mutableStateOf(app.settings.geminiModels.value)
        } else {
            val presetModels = SolProviderGateway.PRESETS
                .firstOrNull { it.protocol == profile.protocol }
                ?.quickModels
                .orEmpty()
            mutableStateOf((profile.cachedModels + presetModels).distinct())
        }
    }
    var fetching by remember { mutableStateOf(false) }
    var fetchMsg by remember { mutableStateOf<String?>(null) }

    val filteredModels = remember(modelInput, fetchedModels) {
        val q = modelInput.trim()
        val list = if (q.isEmpty() || fetchedModels.any { it.equals(q, ignoreCase = true) }) {
            fetchedModels
        } else {
            fetchedModels.filter { it.contains(q, ignoreCase = true) }
        }
        list.take(200)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.sheetBg,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "Switch model name only",
                    style = SolType.Title.copy(fontSize = 18.5.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                )
                Text(
                    text = "${profile.displayName} \u00b7 endpoint & API key stay the same",
                    style = SolType.Micro.copy(fontSize = 12.sp),
                    color = palette.ink3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 390.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("orbit-quick-model-id-dialog"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = modelInput,
                    onValueChange = { modelInput = it },
                    label = { Text("Type or pick a Model ID") },
                    placeholder = { Text("e.g. gemini-3.8-flash / claude-sonnet-4-6 / gpt-5.4") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("orbit-quick-model-id-input"),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = fetchMsg ?: "Tap a model below or refresh live from the gateway",
                        style = SolType.Micro.copy(fontSize = 12.sp),
                        color = if (fetchMsg?.startsWith("✓") == true) palette.green else palette.ink3,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            if (fetching) return@OutlinedButton
                            fetching = true
                            fetchMsg = "Refreshing models\u2026"
                            scope.launch {
                                val effectiveKey = if (isGemini && app != null) {
                                    profile.apiKey.ifBlank { app.settings.effectiveGeminiApiKey() }
                                } else {
                                    profile.apiKey
                                }
                                val res = withContext(Dispatchers.IO) {
                                    if (isGemini) {
                                        SolProviderGateway.fetchGeminiNativeModels(apiKey = effectiveKey)
                                    } else {
                                        SolProviderGateway.fetchGatewayModels(
                                            baseUrl = profile.baseUrl,
                                            apiKey = effectiveKey,
                                            protocol = profile.protocol,
                                        )
                                    }
                                }
                                fetching = false
                                fetchMsg = res.message
                                if (res.ok && res.models.isNotEmpty()) {
                                    if (isGemini) {
                                        app?.settings?.setRefreshedGeminiModels(res.models)
                                        // Replace the list with the complete live list so retired models disappear
                                        fetchedModels = res.models
                                    } else {
                                        fetchedModels = (res.models + fetchedModels).distinct()
                                    }
                                }
                            }
                        },
                        enabled = !fetching,
                        shape = SolShapes.Pill,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("orbit-quick-model-fetch-btn"),
                    ) {
                        Text(if (fetching) "Refreshing\u2026" else "Refresh models", fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }

                if (filteredModels.isNotEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        filteredModels.forEach { mdl ->
                            val selected = modelInput.trim().equals(mdl, ignoreCase = true)
                            Surface(
                                onClick = { modelInput = mdl },
                                shape = RoundedCornerShape(13.dp),
                                color = if (selected) palette.blueContainer.copy(alpha = 0.65f) else palette.surface,
                                border = BorderStroke(
                                    0.75.dp,
                                    if (selected) palette.blue else palette.border,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = mdl,
                                        style = SolType.Micro.copy(
                                            fontSize = 12.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        ),
                                        color = if (selected) palette.onBlueContainer else palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (selected) {
                                        OrbitIcon(OrbitIconKind.CHECK, palette.blue, 14.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            TextButton(
                enabled = modelInput.trim().isNotEmpty(),
                onClick = { onConfirmModelId(modelInput.trim()) },
                modifier = Modifier.testTag("orbit-quick-model-confirm-btn"),
            ) {
                Text("Switch now", fontWeight = FontWeight.SemiBold, color = palette.blue)
            }
        },
    )
}

/**
 * Mature Sol Next Native Model & Provider Studio Bottom Sheet:
 * 1. **中转与 API (`Sub2API` / `New API` / `DeepSeek` / `OpenAI` / `Claude` / `Ollama`)**:
 *    - Preset selector + Wire protocol chips (`自动` / `Sub2API` / `New API` / `OpenAI` / `Responses` / `Claude`)
 *    - Live `/v1/models` catalog discovery with searchable chips (supports model-name-only editing!)
 *    - Live connectivity test + latency ms + New API / Sub2API quota balance lookup
 * 2. **一键导入 (`Deep-Link` Deep-Link / JSON)**:
 *    - Paste `ccswitch://v1/import?...`, `solnext://v1/import?...`, or JSON config to auto-fill everything.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrbitAddCustomModelDialog(
    palette: OrbitPalette,
    editingProfile: SolSettingsStore.CustomModelProfile? = null,
    onDismiss: () -> Unit,
    onSave: (
        displayName: String,
        baseUrl: String,
        modelId: String,
        apiKey: String,
        effort: String,
        authMode: String,
        subscriptionProvider: String,
        protocol: String,
        cachedModels: List<String>,
    ) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEditing = editingProfile != null

    var modeTab by remember(editingProfile?.id) {
        mutableStateOf("api_key")
    } // "api_key" | "import"

    var displayName by remember(editingProfile?.id) { mutableStateOf(editingProfile?.displayName ?: "Google Gemini") }
    var baseUrl by remember(editingProfile?.id) {
        mutableStateOf(editingProfile?.baseUrl?.ifBlank { SolProviderGateway.GEMINI_BASE_URL } ?: SolProviderGateway.GEMINI_BASE_URL)
    }
    var modelId by remember(editingProfile?.id) {
        mutableStateOf(editingProfile?.modelId?.ifBlank { SolProviderGateway.GEMINI_DEFAULT_MODEL } ?: SolProviderGateway.GEMINI_DEFAULT_MODEL)
    }
    var apiKey by remember(editingProfile?.id) { mutableStateOf(editingProfile?.apiKey.orEmpty()) }
    var protocol by remember(editingProfile?.id) {
        mutableStateOf(SolProviderGateway.normalizeProtocol(editingProfile?.protocol))
    }
    var discoveredModels by remember(editingProfile?.id) {
        mutableStateOf(editingProfile?.cachedModels.orEmpty())
    }
    var modelSearch by remember { mutableStateOf("") }
    var importRaw by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var effort by remember(editingProfile?.id) { mutableStateOf(editingProfile?.effort ?: "low") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var fetchingModels by remember { mutableStateOf(false) }
    var fetchModelsMsg by remember { mutableStateOf<String?>(null) }
    var testingConn by remember { mutableStateOf(false) }
    var testResultOk by remember { mutableStateOf<Boolean?>(null) }
    var testResultMsg by remember { mutableStateOf<String?>(null) }

    val activePreset = remember(protocol, baseUrl) {
        SolProviderGateway.PRESETS.firstOrNull { baseUrl.contains(it.defaultBaseUrl, ignoreCase = true) || baseUrl.contains(it.id, ignoreCase = true) }
            ?: SolProviderGateway.PRESETS.firstOrNull { it.protocol == protocol && protocol != SolProviderGateway.PROTO_AUTO }
    }
    val candidateModels = remember(discoveredModels, activePreset, modelSearch) {
        val baseList = if (discoveredModels.isNotEmpty()) {
            discoveredModels
        } else {
            activePreset?.quickModels.orEmpty()
        }
        val q = modelSearch.trim()
        if (q.isEmpty()) baseList.take(200) else baseList.filter { it.contains(q, ignoreCase = true) }.take(200)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = palette.sheetBg,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                .testTag("orbit-model-studio-sheet"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SolOrbitLogoMark(size = 38.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = if (isEditing) "Edit model provider" else "Add a model provider",
                        style = SolType.Title.copy(fontSize = 19.5.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                    )
                    Text(
                        text = "Deep support for Sub2API \u00b7 New API \u00b7 OpenAI \u00b7 Claude \u00b7 one-tap import",
                        style = SolType.Micro.copy(fontSize = 12.sp),
                        color = palette.ink3,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = palette.ink2)
                }
            }

            // 2-Tab Studio Switch: Gateways & API | One-tap import
            Sol3DSegmentedTrack(
                isDark = palette.isDark,
                trackColor = palette.surface,
                borderColor = palette.border,
                modifier = Modifier.fillMaxWidth(),
            ) {
                listOf(
                    "api_key" to "Gateways & API",
                    "import" to "One-tap import",
                ).forEach { (id, lbl) ->
                    val sel = modeTab == id
                    Surface(
                        onClick = { modeTab = id; errorMsg = null },
                        shape = SolShapes.Pill,
                        color = if (sel) (if (palette.isDark) palette.surfaceHigh else palette.menuBg) else Color.Transparent,
                        border = if (sel) {
                            BorderStroke(0.85.dp, sol3DFresnelRimBrush(isDark = palette.isDark, borderColor = palette.border))
                        } else {
                            null
                        },
                        shadowElevation = if (sel && !palette.isDark) 3.dp else 0.dp,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("orbit-model-tab-$id"),
                    ) {
                        Text(
                            text = lbl,
                            style = SolType.Micro.copy(
                                fontSize = 13.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = if (sel) palette.ink else palette.ink3,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 9.dp),
                        )
                    }
                }
            }

            when (modeTab) {
                "import" -> {
                    Sol3DSpatialCard(
                        shape = RoundedCornerShape(20.dp),
                        containerColor = palette.blueContainer.copy(alpha = 0.50f),
                        borderColor = palette.blue.copy(alpha = 0.28f),
                        isDark = palette.isDark,
                        accentTint = palette.blue,
                        elevation = 4.dp,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Paste a ccswitch://v1/import?... link or JSON config exported from New API / Sub2API \u2014 the endpoint, key, protocol and default model are detected automatically.",
                            style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                            color = palette.ink,
                        )
                    }
                    Sol3DSpatialCard(
                        shape = RoundedCornerShape(22.dp),
                        containerColor = palette.surface,
                        borderColor = palette.border,
                        isDark = palette.isDark,
                        elevation = if (palette.isDark) 5.dp else 8.dp,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            OutlinedTextField(
                                value = importRaw,
                                onValueChange = { importRaw = it; errorMsg = null },
                                label = { Text("Paste a ccswitch:// link or JSON config") },
                                placeholder = { Text("ccswitch://v1/import?name=Sub2API&endpoint=https://.../v1&apiKey=...") },
                                minLines = 3,
                                maxLines = 5,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("orbit-ccswitch-import-input"),
                            )
                            Sol3DFloatingPill(
                                onClick = {
                                    val parsed = SolProviderGateway.parseCcSwitchImport(importRaw)
                                    if (parsed == null) {
                                        errorMsg = "Couldn\u2019t recognize that config \u2014 make sure you pasted a complete ccswitch:// link or JSON object"
                                    } else {
                                        displayName = parsed.displayName
                                        if (parsed.baseUrl.isNotBlank()) baseUrl = parsed.baseUrl
                                        if (parsed.apiKey.isNotBlank()) apiKey = parsed.apiKey
                                        if (parsed.modelId.isNotBlank()) modelId = parsed.modelId
                                        protocol = parsed.protocol
                                        errorMsg = null
                                        testResultOk = true
                                        testResultMsg = "\u2713 Parsed \u201c${parsed.displayName}\u201d (${SolProviderGateway.protocolDisplayLabel(parsed.protocol)}) \u2014 check it, then test or save directly"
                                        modeTab = "api_key"
                                    }
                                },
                                containerColor = palette.blue,
                                contentColor = palette.onBlue,
                                isDark = palette.isDark,
                                extruded = true,
                                contentPadding = PaddingValues(vertical = 13.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("orbit-ccswitch-parse-btn"),
                            ) {
                                Text(
                                    text = "Parse & fill into provider settings",
                                    style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                                )
                            }
                        }
                    }
                }

                else -> {
                    // Card 1: Provider Preset & Wire Protocol Selector (single-row rails, zero dense pill walls!)
                    Sol3DSpatialCard(
                        shape = RoundedCornerShape(22.dp),
                        containerColor = palette.surface,
                        borderColor = palette.border,
                        isDark = palette.isDark,
                        elevation = if (palette.isDark) 5.dp else 8.dp,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Popular gateway & provider presets",
                                style = SolType.BodyStrong.copy(fontSize = 14.sp),
                                color = palette.ink,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SolProviderGateway.PRESETS.forEach { preset ->
                                    val selected = protocol == preset.protocol &&
                                        (preset.id == "sub2api" || preset.id == "newapi" || baseUrl.contains(preset.id, ignoreCase = true))
                                    Surface(
                                        onClick = {
                                            displayName = preset.label
                                            baseUrl = preset.defaultBaseUrl
                                            modelId = preset.defaultModel
                                            protocol = preset.protocol
                                            discoveredModels = (preset.quickModels + discoveredModels).distinct()
                                            errorMsg = null
                                            testResultMsg = null
                                        },
                                        shape = SolShapes.Pill,
                                        color = if (selected) palette.blue else palette.surfaceHigh.copy(alpha = 0.72f),
                                        border = BorderStroke(
                                            0.85.dp,
                                            if (selected) palette.blue else palette.border,
                                        ),
                                        modifier = Modifier.testTag("orbit-preset-${preset.id}"),
                                    ) {
                                        Text(
                                            text = "${preset.label} · ${preset.badge}",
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

                            activePreset?.let { preset ->
                                Text(
                                    text = preset.hint,
                                    style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                                    color = palette.ink3,
                                )
                            }

                            HorizontalDivider(thickness = 0.5.dp, color = palette.hairline)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Wire protocol", style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = palette.ink2)
                                listOf(
                                    SolProviderGateway.PROTO_AUTO to "Auto-detect",
                                    SolProviderGateway.PROTO_SUB2API to "Sub2API",
                                    SolProviderGateway.PROTO_NEWAPI to "New API",
                                    SolProviderGateway.PROTO_OPENAI to "OpenAI",
                                    SolProviderGateway.PROTO_OPENAI_RESPONSES to "Responses",
                                    SolProviderGateway.PROTO_ANTHROPIC to "Claude native",
                                ).forEach { (code, lbl) ->
                                    val selected = protocol == code
                                    Surface(
                                        onClick = { protocol = code },
                                        shape = SolShapes.Pill,
                                        color = if (selected) palette.blueContainer else palette.surfaceHigh.copy(alpha = 0.65f),
                                        border = BorderStroke(0.75.dp, if (selected) palette.blue else palette.border),
                                    ) {
                                        Text(
                                            text = lbl,
                                            style = SolType.Micro.copy(
                                                fontSize = 12.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            ),
                                            color = if (selected) palette.onBlueContainer else palette.ink2,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Card 2: Credentials & Live `/v1/models` Discovery
                    Sol3DSpatialCard(
                        shape = RoundedCornerShape(22.dp),
                        containerColor = palette.surface,
                        borderColor = palette.border,
                        isDark = palette.isDark,
                        elevation = if (palette.isDark) 5.dp else 8.dp,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = displayName,
                                onValueChange = { displayName = it; errorMsg = null },
                                label = { Text("Provider name (e.g. Sub2API / my New API)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = baseUrl,
                                onValueChange = { baseUrl = it; errorMsg = null },
                                label = { Text("API Base URL (auto-appends /v1)") },
                                placeholder = { Text("https://your-gateway.com/v1") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = apiKey,
                                onValueChange = { apiKey = it; errorMsg = null },
                                label = { Text("API Key (stored with hardware encryption)") },
                                singleLine = true,
                                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    TextButton(onClick = { showSecret = !showSecret }) {
                                        Text(if (showSecret) "Hide" else "Show", fontSize = 12.sp, color = palette.blue)
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            // Model ID + 1-Tap Live `/v1/models` Discovery
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = modelId,
                                    onValueChange = { modelId = it; errorMsg = null },
                                    label = { Text("Model name (Model ID)") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(
                                    onClick = {
                                        if (fetchingModels) return@OutlinedButton
                                        val app = context.applicationContext as? ai.sol.next.SolNextApp
                                        val cleanUrl = SolProviderGateway.normalizeGatewayBaseUrl(baseUrl)
                                        val cleanKey = SolSettingsStore.normalizeApiKey(apiKey).ifBlank {
                                            if (cleanUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)) {
                                                app?.settings?.effectiveGeminiApiKey().orEmpty()
                                            } else {
                                                ""
                                            }
                                        }
                                        if (cleanUrl.isBlank()) {
                                            fetchModelsMsg = "Enter the Base URL first"
                                            return@OutlinedButton
                                        }
                                        fetchingModels = true
                                        fetchModelsMsg = "Fetching\u2026"
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                SolProviderGateway.fetchGatewayModels(cleanUrl, cleanKey, protocol)
                                            }
                                            fetchingModels = false
                                            fetchModelsMsg = res.message
                                            if (res.ok && res.models.isNotEmpty()) {
                                                discoveredModels = res.models
                                                if (cleanUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)) {
                                                    app?.settings?.setRefreshedGeminiModels(res.models)
                                                }
                                                if (modelId.isBlank() || !res.models.contains(modelId)) {
                                                    modelId = res.models.firstOrNull { it == SolProviderGateway.GEMINI_DEFAULT_MODEL }
                                                        ?: res.models.first()
                                                }
                                            }
                                        }
                                    },
                                    enabled = !fetchingModels,
                                    shape = SolShapes.Pill,
                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 12.dp),
                                    modifier = Modifier.testTag("orbit-fetch-models-btn"),
                                ) {
                                    Text(if (fetchingModels) "Fetching\u2026" else "Fetch models", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                }
                            }

                            if (!fetchModelsMsg.isNullOrBlank()) {
                                Text(
                                    text = fetchModelsMsg.orEmpty(),
                                    style = SolType.Micro.copy(fontSize = 12.sp),
                                    color = if (fetchModelsMsg?.startsWith("✓") == true) palette.green else palette.ink3,
                                )
                            }

                            if (candidateModels.isNotEmpty()) {
                                if (discoveredModels.size > 6) {
                                    OutlinedTextField(
                                        value = modelSearch,
                                        onValueChange = { modelSearch = it },
                                        placeholder = { Text("Filter model names (${discoveredModels.size} total)") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                // Clean single-row horizontal rail instead of a dense multi-row pill wall
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    candidateModels.forEach { mdl ->
                                        val selected = modelId.trim() == mdl
                                        Surface(
                                            onClick = { modelId = mdl },
                                            shape = SolShapes.Pill,
                                            color = if (selected) palette.blueContainer else palette.surfaceHigh.copy(alpha = 0.65f),
                                            border = BorderStroke(0.75.dp, if (selected) palette.blue else palette.border),
                                        ) {
                                            Text(
                                                text = mdl,
                                                style = SolType.Micro.copy(
                                                    fontSize = 12.sp,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                ),
                                                color = if (selected) palette.onBlueContainer else palette.ink2,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (modeTab != "import") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Thinking level:", style = SolType.Micro.copy(fontSize = 12.5.sp), color = palette.ink2, maxLines = 1, softWrap = false)
                    FilterChip(
                        selected = effort == "low",
                        onClick = { effort = "low" },
                        label = { Text("Lowest \u00b7 Flash", fontSize = 12.sp, maxLines = 1, softWrap = false) },
                    )
                    FilterChip(
                        selected = effort == "high",
                        onClick = { effort = "high" },
                        label = { Text("Deep \u00b7 Pro", fontSize = 12.sp, maxLines = 1, softWrap = false) },
                    )
                }

                // 1-Tap Live Connectivity, Latency & New API / Sub2API Balance Probe
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Test speed and auto-check New API / Sub2API balance before saving",
                        style = SolType.Micro.copy(fontSize = 11.5.sp),
                        color = palette.ink3,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = {
                            val cleanKey = SolSettingsStore.normalizeApiKey(apiKey)
                            val rawUrl = baseUrl.trim()
                            val cleanUrl = SolProviderGateway.normalizeGatewayBaseUrl(rawUrl)
                            val cleanModel = modelId.trim().ifBlank {
                                SolSettingsStore.defaultModelForBaseUrl(cleanUrl)
                            }
                            if (cleanUrl.isBlank()) {
                                testResultOk = false
                                testResultMsg = "Enter the API Base URL first"
                                return@OutlinedButton
                            }
                            if (cleanKey.isBlank()) {
                                testResultOk = false
                                testResultMsg = "Enter the API Key first, then test"
                                return@OutlinedButton
                            }
                            errorMsg = null
                            testingConn = true
                            testResultOk = null
                            testResultMsg = null
                            scope.launch {
                                val (connRes, balanceRes) = coroutineScope {
                                    val c = async {
                                        probeCustomModelConnectivity(
                                            baseUrl = cleanUrl,
                                            modelId = cleanModel,
                                            apiKey = cleanKey,
                                            explicitProtocol = protocol,
                                        )
                                    }
                                    val b = async(Dispatchers.IO) {
                                        SolProviderGateway.probeGatewayBalance(cleanUrl, cleanKey)
                                    }
                                    c.await() to b.await()
                                }
                                testingConn = false
                                testResultOk = connRes.first
                                testResultMsg = if (balanceRes.available && balanceRes.summary.isNotBlank()) {
                                    "${connRes.second} · ${balanceRes.summary}"
                                } else {
                                    connRes.second
                                }
                            }
                        },
                        enabled = !testingConn,
                        shape = SolShapes.Pill,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("orbit-custom-model-test-btn"),
                    ) {
                        if (testingConn) {
                            CircularProgressIndicator(strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            text = if (testingConn) "Testing\u2026" else "Test connection",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (!testResultMsg.isNullOrBlank()) {
                val ok = testResultOk == true
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (ok) palette.greenSoft else palette.redSoft,
                    border = BorderStroke(0.75.dp, if (ok) palette.green.copy(alpha = 0.45f) else palette.red.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = testResultMsg.orEmpty(),
                        style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp, fontFeatureSettings = "tnum"),
                        color = if (ok) palette.green else palette.red,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (!errorMsg.isNullOrBlank()) {
                Text(
                    text = errorMsg.orEmpty(),
                    style = SolType.Micro.copy(fontSize = 12.sp),
                    color = palette.red,
                )
            }

            if (modeTab != "import") {
                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = SolShapes.Pill,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel", color = palette.ink2)
                    }
                    Sol3DFloatingPill(
                        onClick = {
                            val cleanKey = SolSettingsStore.normalizeApiKey(apiKey)
                            val cleanUrl = SolProviderGateway.normalizeGatewayBaseUrl(baseUrl.trim())
                            val cleanModel = modelId.trim().ifBlank { SolSettingsStore.defaultModelForBaseUrl(cleanUrl) }
                            if (cleanUrl.isBlank()) {
                                errorMsg = "Enter the API Base URL"
                                return@Sol3DFloatingPill
                            }
                            if (cleanKey.isBlank() && !cleanUrl.contains("11434")) {
                                errorMsg = "Enter the API Key"
                                return@Sol3DFloatingPill
                            }
                            onSave(
                                displayName.trim().ifBlank { cleanModel.ifBlank { "Custom model" } },
                                cleanUrl,
                                cleanModel,
                                cleanKey,
                                effort,
                                "api_key",
                                "",
                                protocol,
                                discoveredModels,
                            )
                        },
                        containerColor = palette.blue,
                        contentColor = palette.onBlue,
                        isDark = palette.isDark,
                        extruded = true,
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .testTag("orbit-custom-model-save-btn"),
                    ) {
                        Text(
                            text = if (isEditing) "Save changes & enable" else "Save & switch",
                            style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Executes a lightweight real round-trip probe (`max_tokens: 4`) against OpenAI Chat,
 * OpenAI Responses (`/responses`), or Anthropic Messages (`/messages`, dual header for Sub2API/New API).
 */
private suspend fun probeCustomModelConnectivity(
    baseUrl: String,
    modelId: String,
    apiKey: String,
    explicitProtocol: String = SolProviderGateway.PROTO_AUTO,
): Pair<Boolean, String> = withContext(Dispatchers.IO) {
    val wire = SolProviderGateway.resolveWireProtocol(baseUrl, explicitProtocol, modelId)
    val base = baseUrl.trimEnd('/')
    val (endpoint, payload) = when (wire) {
        SolProviderGateway.PROTO_ANTHROPIC -> "$base/messages" to buildJsonObject {
            put("model", modelId)
            put("max_tokens", 4)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", "hi")
                }
            }
        }.toString()

        SolProviderGateway.PROTO_OPENAI_RESPONSES -> "$base/responses" to buildJsonObject {
            put("model", modelId)
            put("max_output_tokens", 16)
            put("input", "hi")
        }.toString()

        else -> "$base/chat/completions" to buildJsonObject {
            put("model", modelId)
            put("max_tokens", 4)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", "hi")
                }
            }
        }.toString()
    }

    val client = SolSharedHttp.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .build()

    val reqBuilder = Request.Builder()
        .url(endpoint)
        .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
    if (wire == SolProviderGateway.PROTO_ANTHROPIC) {
        reqBuilder
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
        if (!base.contains("api.anthropic.com", ignoreCase = true)) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
    } else {
        reqBuilder
            .header("Authorization", "Bearer $apiKey")
            .header("HTTP-Referer", "https://solnext.ai")
    }

    val t0 = System.nanoTime()
    runCatching {
        client.newCall(reqBuilder.build()).execute().use { resp ->
            val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            when {
                resp.isSuccessful -> true to "\u2713 Connected \u00b7 ${ms} ms ($modelId)"
                resp.code == 401 || resp.code == 403 -> false to "Authentication failed (HTTP ${resp.code}): check the key or token"
                resp.code == 404 -> false to "Endpoint or model not found (HTTP 404): check the Base URL, protocol & Model ID"
                resp.code == 429 -> false to "Connected but rate-limited or out of balance (HTTP 429 \u00b7 ${ms} ms)"
                else -> false to "Service returned an error status (HTTP ${resp.code} \u00b7 ${ms} ms)"
            }
        }
    }.getOrElse { err ->
        val safeReason = sanitizeSecretFromMessage(err.message.orEmpty(), apiKey)
            .ifBlank { err.javaClass.simpleName }
            .take(96)
        false to "Network connection failed: $safeReason"
    }
}

private fun sanitizeSecretFromMessage(raw: String, secret: String): String {
    var out = raw
    if (secret.length >= 4) {
        out = out.replace(secret, "***")
    }
    out = out.replace(Regex("""(?i)bearer\s+[A-Za-z0-9._\-]+"""), "Bearer ***")
    out = out.replace(Regex("""sk-[A-Za-z0-9_\-]{6,}"""), "sk-***")
    return out
}
