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
import ai.sol.next.canvas.SolTab
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.personal.SolAgentPersonaStore
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Sol Next Material 3 Navigation Drawer:
 * - Adaptive pure white (`#FFFFFF`) light / `#141517` dark native `ModalDrawerSheet`
 * - Top header: Original `SolOrbitLogoMark` + `Sol Next` + Search toggle + Close button
 * - Soft rounded pill: `[✎] 发起新对话`
 * - Clean minimal primary items: `⊞ 库` · `◷ 已安排` · `◇ 智能体` · `··· 更多`
 * - `记忆与知识 ⌄` + `+ 打开记忆与知识图谱`
 * - `全部 ⌄` + filter icon -> clean conversation history rows with `⋮` menu on right
 * - Sticky bottom footer: Original Orbit Avatar + Account / active model + Settings gear button
 */
@Composable
fun SolOrbitNavDrawer(
    isDark: Boolean,
    mode: SolOrbitMode,
    activeTab: SolTab,
    activeModelName: String,
    threads: List<SolConversationStore.ConversationThread>,
    activeThreadId: String,
    agents: List<SolAgentPersonaStore.SolAgentPersona>,
    archivedReportCount: Int,
    virtualScreenActive: Boolean,
    taskRunning: Boolean,
    notificationReadoutEnabled: Boolean,
    activeRoutineCount: Int,
    onCloseDrawer: () -> Unit,
    onOpenLogin: () -> Unit,
    onSelectMode: (SolOrbitMode) -> Unit,
    onNewChat: () -> Unit,
    onOpenLibrary: () -> Unit,
    onSelectTab: (SolTab) -> Unit,
    onOpenVirtualScreen: () -> Unit,
    onOpenOrbitVoice: () -> Unit,
    onToggleNotificationReadout: () -> Unit,
    onOpenAutomations: () -> Unit,
    onOpenOpenMedia: () -> Unit = {},
    onOpenOpenMap: () -> Unit = {},
    onOpenOfficeWps: () -> Unit = {},
    onOpenCarDriving: () -> Unit = {},
    onOpenBluetoothHeadset: () -> Unit = {},
    onOpenBatteryHealth: () -> Unit = {},
    onOpenEssentialApps: () -> Unit = {},
    onOpenThemeStudio: () -> Unit = {},
    onLaunchGem: (SolAgentPersonaStore.SolAgentPersona) -> Unit,
    onSelectThread: (String) -> Unit,
    onRequestDeleteThread: (SolConversationStore.ConversationThread) -> Unit,
) {
    val palette = rememberOrbitPalette(isDark)
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    var searchQuery by remember { mutableStateOf("") }
    var moreExpanded by remember { mutableStateOf(false) }
    var memorySectionExpanded by remember { mutableStateOf(true) }
    var threadFilterMode by remember { mutableStateOf("all") } // "all" | "task" | "chat"

    val filteredThreads = remember(threads, searchQuery, threadFilterMode) {
        val q = searchQuery.trim().lowercase()
        threads.filter { th ->
            val matchQuery = q.isEmpty() ||
                th.title.lowercase().contains(q) ||
                th.turns.any { t -> t.intentText.lowercase().contains(q) || t.replyText.lowercase().contains(q) }
            val hasTask = th.turns.any { it.logs.isNotEmpty() }
            val matchFilter = when (threadFilterMode) {
                "task" -> hasTask
                "chat" -> !hasTask
                else -> true
            }
            matchQuery && matchFilter
        }
    }

    ModalDrawerSheet(
        drawerContainerColor = palette.drawerBg,
        drawerContentColor = palette.ink,
        drawerShape = RoundedCornerShape(topEnd = 0.dp, bottomEnd = 0.dp),
        modifier = Modifier
            .fillMaxWidth(0.82f)
            .widthIn(max = 324.dp)
            .testTag("sol-orbit-drawer"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            val hairlineColor = palette.ink.copy(alpha = if (palette.isDark) 0.10f else 0.07f)

            // 1. Drawer Top Brand Header: [3D Spirit Fox Logo 38dp] Sol Next + version   [🔍] [✕]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SolOrbitLogoMark(size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "Sol Next",
                        style = SolType.Title.copy(
                            fontSize = 18.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.3).sp,
                        ),
                        color = palette.ink,
                        maxLines = 1,
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = SolType.Micro.copy(
                            fontSize = 11.5.sp,
                            fontFeatureSettings = "tnum",
                        ),
                        color = palette.ink3,
                        maxLines = 1,
                    )
                }
                IconButton(
                    onClick = {
                        if (searchQuery.isNotEmpty()) {
                            searchQuery = ""
                            focusManager.clearFocus()
                        } else {
                            runCatching { searchFocusRequester.requestFocus() }
                        }
                    },
                    modifier = Modifier
                        .size(36.dp)
                        .semantics { contentDescription = "Search conversation history" },
                ) {
                    OrbitIcon(OrbitIconKind.SEARCH, palette.ink2, 18.dp)
                }
                IconButton(
                    onClick = onCloseDrawer,
                    modifier = Modifier
                        .size(36.dp)
                        .semantics { contentDescription = "Close sidebar" },
                ) {
                    OrbitIcon(OrbitIconKind.CLOSE, palette.ink2, 18.dp)
                }
            }

            Spacer(Modifier.height(10.dp))

            // Always-visible Real-Time Conversation Search Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.drawerPillBg)
                    .border(0.5.dp, hairlineColor, RoundedCornerShape(14.dp))
                    .padding(horizontal = 13.dp, vertical = 10.dp)
                    .testTag("orbit-drawer-search"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OrbitIcon(OrbitIconKind.SEARCH, palette.ink3, 15.dp)
                Box(Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search history or tasks\u2026",
                            style = SolType.Body.copy(fontSize = 13.5.sp),
                            color = palette.ink3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = SolType.Body.copy(fontSize = 13.5.sp, color = palette.ink),
                        cursorBrush = SolidColor(palette.blue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(searchFocusRequester),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .clickable { searchQuery = "" }
                            .semantics { contentDescription = "Clear search" },
                        contentAlignment = Alignment.Center,
                    ) {
                        OrbitIcon(OrbitIconKind.CLOSE, palette.ink3, 13.dp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 2. Clean Action Row: `[✎] 发起新对话`
            Surface(
                onClick = onNewChat,
                shape = RoundedCornerShape(14.dp),
                color = palette.drawerPillBg,
                border = BorderStroke(0.5.dp, hairlineColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .testTag("orbit-drawer-newchat"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OrbitIcon(OrbitIconKind.NEW_CHAT, palette.ink, 18.dp)
                    Text(
                        text = "Start a new chat",
                        style = SolType.Body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 3. Scrollable Main Navigation + Memory/Gems + History List
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Primary navigation items: `库 / 已安排 / 智能体 / 更多`
                item(key = "nav_library") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.GRID_LIBRARY,
                        label = "Library",
                        selected = false,
                        badge = if (archivedReportCount > 0) "$archivedReportCount" else null,
                        onClick = onOpenLibrary,
                    )
                }
                item(key = "nav_scheduled") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.CLOCK,
                        label = "Scheduled",
                        selected = activeTab == SolTab.TASK_CENTER,
                        badge = if (activeRoutineCount > 0) "$activeRoutineCount" else null,
                        onClick = onOpenAutomations,
                    )
                }
                item(key = "nav_gems") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.GEM,
                        label = "Agents",
                        selected = activeTab == SolTab.AGENTS,
                        badge = null,
                        onClick = { onSelectTab(SolTab.AGENTS) },
                    )
                }
                item(key = "nav_more") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.MORE_HORIZ,
                        label = if (moreExpanded) "Show less" else "More",
                        selected = false,
                        badge = null,
                        onClick = { moreExpanded = !moreExpanded },
                    )
                }

                // Expandable `更多` capabilities
                if (moreExpanded) {
                    item(key = "more_vscreen") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.VIRTUAL_PHONE,
                            label = "Background virtual screen",
                            selected = mode == SolOrbitMode.TASK,
                            badge = if (virtualScreenActive) "Running" else null,
                            badgeGreen = virtualScreenActive,
                            onClick = onOpenVirtualScreen,
                        )
                    }
                    item(key = "more_live") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.MIC,
                            label = "Real-time voice",
                            selected = activeTab == SolTab.VOICE_LIVE,
                            badge = "SenseVoice",
                            onClick = onOpenOrbitVoice,
                        )
                    }
                    item(key = "more_notify_readout") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.SPEAKER,
                            label = "Notification readout",
                            selected = notificationReadoutEnabled,
                            badge = if (notificationReadoutEnabled) "Enabled" else "Driving \u00b7 hands-free",
                            badgeGreen = notificationReadoutEnabled,
                            onClick = onToggleNotificationReadout,
                        )
                    }
                    item(key = "more_tasks") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.LAYERS,
                            label = "Task center",
                            selected = activeTab == SolTab.TASK_CENTER,
                            badge = if (taskRunning) "Running" else null,
                            badgeGreen = taskRunning,
                            onClick = { onSelectTab(SolTab.TASK_CENTER) },
                        )
                    }
                    item(key = "more_car_auto") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.MIC,
                            label = "Car projection & cockpit",
                            selected = false,
                            badge = "Wireless / dual USB-C",
                            onClick = onOpenCarDriving,
                        )
                    }
                    item(key = "more_bluetooth_headset") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.SPEAKER,
                            label = "Bluetooth headset center",
                            selected = false,
                            badge = "Hi-Res",
                            onClick = onOpenBluetoothHeadset,
                        )
                    }
                    item(key = "more_battery_health") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.BRAIN,
                            label = "Battery health",
                            selected = false,
                            badge = "Kalman",
                            onClick = onOpenBatteryHealth,
                        )
                    }
                    item(key = "more_essential_apps") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.PHONE_CALL,
                            label = "Dialer & system tools",
                            selected = false,
                            badge = "8-in-1",
                            onClick = onOpenEssentialApps,
                        )
                    }
                }

                // Section: `记忆与知识 ⌄`
                item(key = "sec_memory_header") {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = hairlineColor,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { memorySectionExpanded = !memorySectionExpanded }
                                .padding(start = 12.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Memory & knowledge",
                                style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                                color = palette.ink3,
                            )
                            OrbitIcon(
                                kind = if (memorySectionExpanded) OrbitIconKind.CHEVRON_DOWN else OrbitIconKind.CHEVRON_RIGHT,
                                tint = palette.ink3,
                                size = 13.dp,
                            )
                        }
                    }
                }

                if (memorySectionExpanded) {
                    item(key = "sec_memory_open") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.PLUS,
                            label = "Open memory & knowledge graph",
                            selected = activeTab == SolTab.MEMORY,
                            badge = null,
                            onClick = { onSelectTab(SolTab.MEMORY) },
                        )
                    }
                    items(agents.take(2), key = { "drawer_gem_${it.id}" }) { gem ->
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.GEM,
                            label = gem.name,
                            selected = false,
                            badge = null,
                            onClick = { onLaunchGem(gem) },
                        )
                    }
                }

                // Section: `全部 ⌄` + Filter Funnel
                item(key = "sec_all_header") {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = hairlineColor,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        threadFilterMode = when (threadFilterMode) {
                                            "all" -> "task"
                                            "task" -> "chat"
                                            else -> "all"
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = when (threadFilterMode) {
                                        "task" -> "Tasks only"
                                        "chat" -> "Chats only"
                                        else -> "All chats"
                                    },
                                    style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                                    color = palette.ink3,
                                )
                                OrbitIcon(OrbitIconKind.CHEVRON_DOWN, palette.ink3, 13.dp)
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    threadFilterMode = if (threadFilterMode == "all") "task" else "all"
                                },
                                modifier = Modifier
                                    .size(32.dp)
                                    .semantics { contentDescription = "Filter history by type" },
                            ) {
                                OrbitIcon(
                                    OrbitIconKind.FILTER,
                                    if (threadFilterMode == "all") palette.ink3 else palette.blue,
                                    16.dp,
                                )
                            }
                        }
                    }
                }

                if (filteredThreads.isEmpty()) {
                    item(key = "empty_recent") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = when {
                                    searchQuery.isNotBlank() -> "No chats containing \u201c${searchQuery.trim()}\u201d"
                                    threadFilterMode == "task" -> "No task history yet"
                                    threadFilterMode == "chat" -> "No chat-only history yet"
                                    else -> "No conversation history yet"
                                },
                                style = SolType.Micro.copy(fontSize = 13.sp),
                                color = palette.ink3,
                            )
                            if (searchQuery.isNotBlank() || threadFilterMode != "all") {
                                TextButton(
                                    onClick = {
                                        searchQuery = ""
                                        threadFilterMode = "all"
                                    },
                                ) {
                                    Text("Clear filters", fontSize = 12.5.sp, color = palette.blue)
                                }
                            }
                        }
                    }
                } else {
                    items(filteredThreads.take(25), key = { "th_${it.id}" }) { th ->
                        val isActive = th.id == activeThreadId && (activeTab == SolTab.CHAT || activeTab == SolTab.TASKS)
                        val isTaskThread = remember(th.turns) { th.turns.any { it.logs.isNotEmpty() } }
                        var menuOpen by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive) palette.drawerActiveBg else Color.Transparent)
                                .clickable { onSelectThread(th.id) }
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (isTaskThread) {
                                OrbitIcon(
                                    kind = OrbitIconKind.VIRTUAL_PHONE,
                                    tint = if (isActive) palette.onBlueContainer else palette.blue,
                                    size = 14.dp,
                                )
                            }
                            Text(
                                text = th.title.ifBlank { "New chat" },
                                style = SolType.Body.copy(
                                    fontSize = 14.5.sp,
                                    fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                ),
                                color = if (isActive) palette.onBlueContainer else palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Box {
                                IconButton(
                                    onClick = { menuOpen = true },
                                    modifier = Modifier
                                        .size(30.dp)
                                        .semantics { contentDescription = "Chat options" },
                                ) {
                                    OrbitIcon(OrbitIconKind.MORE_VERT, palette.ink3, 15.dp)
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                    containerColor = palette.menuBg,
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Open chat", fontSize = 14.sp, color = palette.ink) },
                                        onClick = { menuOpen = false; onSelectThread(th.id) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete", fontSize = 14.sp, color = palette.red) },
                                        onClick = { menuOpen = false; onRequestDeleteThread(th) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                modifier = Modifier.padding(vertical = 10.dp),
                color = hairlineColor,
            )

            // 4. Sticky Footer: active model + Settings gear icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                        .testTag("orbit-drawer-model"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(palette.surface)
                            .border(0.5.dp, hairlineColor, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        SolOrbitLogoMark(size = 26.dp)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = activeModelName,
                            style = SolType.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Built-in DeepSeek \u00b7 No API key needed",
                            style = SolType.Micro.copy(fontSize = 11.5.sp),
                            color = palette.ink3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = { onSelectTab(SolTab.SETTINGS) },
                    modifier = Modifier
                        .size(38.dp)
                        .semantics { contentDescription = "Settings" }
                        .testTag("orbit-drawer-settings"),
                ) {
                    OrbitIcon(OrbitIconKind.SETTINGS, palette.ink2, 20.dp)
                }
            }
        }
    }
}

@Composable
private fun OrbitDrawerRow(
    palette: OrbitPalette,
    icon: OrbitIconKind,
    label: String,
    selected: Boolean,
    badge: String?,
    badgeGreen: Boolean = false,
    onClick: () -> Unit,
) {
    val badgeBg = if (badgeGreen) {
        palette.green.copy(alpha = if (palette.isDark) 0.16f else 0.11f)
    } else {
        palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.05f)
    }
    NavigationDrawerItem(
        selected = selected,
        onClick = onClick,
        icon = {
            OrbitIcon(icon, if (selected) palette.onBlueContainer else palette.ink2, 18.dp)
        },
        label = {
            Text(
                text = label,
                style = SolType.Body.copy(
                    fontSize = 14.5.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        badge = if (!badge.isNullOrBlank()) {
            {
                Text(
                    text = badge,
                    style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    color = if (badgeGreen) palette.green else palette.ink3,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(badgeBg)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        } else null,
        shape = RoundedCornerShape(12.dp),
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = palette.drawerActiveBg,
            unselectedContainerColor = Color.Transparent,
            selectedTextColor = palette.onBlueContainer,
            unselectedTextColor = palette.ink,
            selectedIconColor = palette.onBlueContainer,
            unselectedIconColor = palette.ink2,
        ),
        modifier = Modifier.height(46.dp),
    )
}
