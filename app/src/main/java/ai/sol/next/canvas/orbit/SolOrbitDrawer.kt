/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.canvas.orbit

import ai.sol.next.BuildConfig
import ai.sol.next.auth.SolAccountAuthManager
import ai.sol.next.canvas.SolTab
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.personal.SolAgentPersonaStore
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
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
    currentAccount: SolAccountAuthManager.SolUserAccount?,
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
            // 1. Drawer Top Bar: [Original Orbit Logo] Sol Next   [🔍] [✕]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SolOrbitLogoMark(size = 28.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Sol Next",
                    style = SolType.Title.copy(
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Normal,
                        letterSpacing = (-0.2).sp,
                    ),
                    color = palette.ink,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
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
                        .size(38.dp)
                        .semantics { contentDescription = "定位搜索历史对话" },
                ) {
                    OrbitIcon(OrbitIconKind.SEARCH, palette.ink2, 20.dp)
                }
                IconButton(
                    onClick = onCloseDrawer,
                    modifier = Modifier
                        .size(38.dp)
                        .semantics { contentDescription = "关闭侧边栏" },
                ) {
                    OrbitIcon(OrbitIconKind.CLOSE, palette.ink2, 20.dp)
                }
            }

            // Always-visible Real-Time Conversation Search Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 2.dp)
                    .clip(SolShapes.Pill)
                    .background(palette.drawerPillBg)
                    .border(0.75.dp, palette.border, SolShapes.Pill)
                    .padding(horizontal = 14.dp, vertical = 9.dp)
                    .testTag("orbit-drawer-search"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OrbitIcon(OrbitIconKind.SEARCH, palette.ink3, 16.dp)
                Box(Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "搜索历史对话或任务内容…",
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
                            .semantics { contentDescription = "清空搜索关键词" },
                        contentAlignment = Alignment.Center,
                    ) {
                        OrbitIcon(OrbitIconKind.CLOSE, palette.ink3, 13.dp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 2. Soft Pill: `[✎] 发起新对话`
            Surface(
                onClick = onNewChat,
                shape = SolShapes.Pill,
                color = palette.drawerPillBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-drawer-newchat"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OrbitIcon(OrbitIconKind.NEW_CHAT, palette.ink, 19.dp)
                    Text(
                        text = "发起新对话",
                        style = SolType.Body.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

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
                        label = "库",
                        selected = false,
                        badge = if (archivedReportCount > 0) "$archivedReportCount" else null,
                        onClick = onOpenLibrary,
                    )
                }
                item(key = "nav_scheduled") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.CLOCK,
                        label = "已安排",
                        selected = activeTab == SolTab.TASK_CENTER,
                        badge = if (activeRoutineCount > 0) "$activeRoutineCount" else null,
                        onClick = onOpenAutomations,
                    )
                }
                item(key = "nav_gems") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.GEM,
                        label = "智能体",
                        selected = activeTab == SolTab.AGENTS,
                        badge = null,
                        onClick = { onSelectTab(SolTab.AGENTS) },
                    )
                }
                item(key = "nav_more") {
                    OrbitDrawerRow(
                        palette = palette,
                        icon = OrbitIconKind.MORE_HORIZ,
                        label = if (moreExpanded) "收起更多" else "更多",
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
                            label = "后台虚拟屏",
                            selected = mode == SolOrbitMode.TASK,
                            badge = if (virtualScreenActive) "运行中" else null,
                            badgeGreen = virtualScreenActive,
                            onClick = onOpenVirtualScreen,
                        )
                    }
                    item(key = "more_live") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.MIC,
                            label = "端侧实时语音",
                            selected = activeTab == SolTab.VOICE_LIVE,
                            badge = "免配API",
                            onClick = onOpenOrbitVoice,
                        )
                    }
                    item(key = "more_notify_readout") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.SPEAKER,
                            label = "通知语音朗读",
                            selected = notificationReadoutEnabled,
                            badge = if (notificationReadoutEnabled) "已开启" else "开车·免看",
                            badgeGreen = notificationReadoutEnabled,
                            onClick = onToggleNotificationReadout,
                        )
                    }
                    item(key = "more_call") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.PHONE_CALL,
                            label = "AI 智能电话",
                            selected = activeTab == SolTab.CALL,
                            badge = "端侧语音",
                            onClick = { onSelectTab(SolTab.CALL) },
                        )
                    }
                    item(key = "more_tasks") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.LAYERS,
                            label = "任务中心",
                            selected = activeTab == SolTab.TASK_CENTER,
                            badge = if (taskRunning) "执行中" else null,
                            badgeGreen = taskRunning,
                            onClick = { onSelectTab(SolTab.TASK_CENTER) },
                        )
                    }
                    item(key = "more_toolbox") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.TOOLS,
                            label = "前沿工具箱",
                            selected = activeTab == SolTab.TOOLBOX,
                            badge = null,
                            onClick = { onSelectTab(SolTab.TOOLBOX) },
                        )
                    }
                }

                // Section: `记忆与知识 ⌄`
                item(key = "sec_memory_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { memorySectionExpanded = !memorySectionExpanded }
                            .padding(start = 12.dp, end = 8.dp, top = 16.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "记忆与知识",
                            style = SolType.Micro.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal),
                            color = palette.ink3,
                        )
                        OrbitIcon(
                            kind = if (memorySectionExpanded) OrbitIconKind.CHEVRON_DOWN else OrbitIconKind.CHEVRON_RIGHT,
                            tint = palette.ink3,
                            size = 14.dp,
                        )
                    }
                }

                if (memorySectionExpanded) {
                    item(key = "sec_memory_open") {
                        OrbitDrawerRow(
                            palette = palette,
                            icon = OrbitIconKind.PLUS,
                            label = "打开记忆与知识图谱",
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 16.dp, bottom = 6.dp),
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
                                    "task" -> "仅任务"
                                    "chat" -> "仅对话"
                                    else -> "全部"
                                },
                                style = SolType.Micro.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal),
                                color = palette.ink3,
                            )
                            OrbitIcon(OrbitIconKind.CHEVRON_DOWN, palette.ink3, 14.dp)
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                threadFilterMode = if (threadFilterMode == "all") "task" else "all"
                            },
                            modifier = Modifier
                                .size(32.dp)
                                .semantics { contentDescription = "按类型筛选历史对话" },
                        ) {
                            OrbitIcon(
                                OrbitIconKind.FILTER,
                                if (threadFilterMode == "all") palette.ink3 else palette.blue,
                                17.dp,
                            )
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
                                    searchQuery.isNotBlank() -> "未找到包含「${searchQuery.trim()}」的对话"
                                    threadFilterMode == "task" -> "暂无历史任务记录"
                                    threadFilterMode == "chat" -> "暂无纯对话记录"
                                    else -> "暂无历史对话"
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
                                    Text("清空筛选条件", fontSize = 12.5.sp, color = palette.blue)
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
                                .clip(SolShapes.Pill)
                                .background(if (isActive) palette.drawerActiveBg else Color.Transparent)
                                .clickable { onSelectThread(th.id) }
                                .padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (isTaskThread) {
                                OrbitIcon(
                                    kind = OrbitIconKind.VIRTUAL_PHONE,
                                    tint = if (isActive) palette.onBlueContainer else palette.blue,
                                    size = 14.dp,
                                )
                            }
                            Text(
                                text = th.title.ifBlank { "新对话" },
                                style = SolType.Body.copy(
                                    fontSize = 15.sp,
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
                                        .semantics { contentDescription = "对话操作菜单" },
                                ) {
                                    OrbitIcon(OrbitIconKind.MORE_VERT, palette.ink2, 16.dp)
                                }
                                DropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = { menuOpen = false },
                                    containerColor = palette.menuBg,
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("打开对话", fontSize = 14.sp, color = palette.ink) },
                                        onClick = { menuOpen = false; onSelectThread(th.id) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("删除", fontSize = 14.sp, color = palette.red) },
                                        onClick = { menuOpen = false; onRequestDeleteThread(th) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = palette.hairline,
            )

            // 4. Sticky Footer: Account Management + Settings gear icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onOpenLogin)
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                        .testTag("orbit-drawer-account"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (currentAccount != null) palette.blueContainer else palette.surface)
                            .border(0.8.dp, palette.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (currentAccount != null) {
                            Text(
                                text = currentAccount.avatarInitial.take(2),
                                style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                                color = palette.onBlueContainer,
                            )
                        } else {
                            SolOrbitLogoMark(size = 26.dp)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = currentAccount?.displayName ?: "登录 / 注册账号",
                                style = SolType.Body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium),
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = if (currentAccount != null) "✓ 免费内置 DeepSeek" else "登录免配 Key",
                                style = SolType.Micro.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                color = if (currentAccount != null) palette.green else palette.onBlueContainer,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(SolShapes.Pill)
                                    .background(if (currentAccount != null) palette.greenSoft else palette.blueContainer)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = if (currentAccount != null) {
                                "${currentAccount.provider.label} · 当前 $activeModelName"
                            } else {
                                "手机号 / 邮箱密码或 Google 登录即享免费内置模型"
                            },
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
                        .semantics { contentDescription = "设置" }
                        .testTag("orbit-drawer-settings"),
                ) {
                    OrbitIcon(OrbitIconKind.SETTINGS, palette.ink, 21.dp)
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
    NavigationDrawerItem(
        selected = selected,
        onClick = onClick,
        icon = {
            OrbitIcon(icon, if (selected) palette.onBlueContainer else palette.ink, 19.dp)
        },
        label = {
            Text(
                text = label,
                style = SolType.Body.copy(
                    fontSize = 15.5.sp,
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
                    style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    color = if (badgeGreen) palette.green else palette.ink2,
                    modifier = Modifier
                        .clip(SolShapes.Pill)
                        .background(if (badgeGreen) palette.greenSoft else palette.drawerPillBg)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        } else null,
        shape = SolShapes.Pill,
        colors = NavigationDrawerItemDefaults.colors(
            selectedContainerColor = palette.drawerActiveBg,
            unselectedContainerColor = Color.Transparent,
            selectedTextColor = palette.onBlueContainer,
            unselectedTextColor = palette.ink,
            selectedIconColor = palette.onBlueContainer,
            unselectedIconColor = palette.ink,
        ),
        modifier = Modifier.height(46.dp),
    )
}
