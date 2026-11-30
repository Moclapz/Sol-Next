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
import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.os.SolOsAccessibilityService
import ai.sol.next.os.SolPermissionBootstrap
import ai.sol.next.personal.SolAgentPersonaStore
import ai.sol.next.personal.SolRoutine
import ai.sol.next.personal.SolTaskCenterStore
import ai.sol.next.session.SolSessionHub
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Sol Next Material 3 Sub-Screens:
 *  - [SolOrbitAgentsScreen] (`智能体管理器`)
 *  - [SolOrbitMemoryScreen] (`已保存的信息 / 记忆与知识`)
 *  - [SolOrbitScheduledScreen] (`已安排与任务`)
 *  - [SolOrbitExtensionsScreen] (`扩展与工具`)
 *  - [SolOrbitPermissionsScreen] (`权限与无线调试`)
 *
 * Unified `#FFFFFF` light / `#0E0F11` dark adaptive Material 3 design across every screen.
 */

// ---------------------------------------------------------------------------
// 1. Specialist Agents Manager (`智能体管理器`)
// ---------------------------------------------------------------------------
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SolOrbitAgentsScreen(
    isDark: Boolean,
    agents: List<SolAgentPersonaStore.SolAgentPersona>,
    activeAgentId: String? = null,
    initialSelectedAgentId: String? = null,
    onConsumeInitialAgent: () -> Unit = {},
    onBack: () -> Unit,
    onCreateAgent: (name: String, subtitle: String, category: String, instruction: String) -> Unit,
    onUpdateAgent: (id: String, name: String, subtitle: String, category: String, instruction: String) -> Unit = { _, _, _, _, _ -> },
    onDeleteAgent: (String) -> Unit,
    onLaunchAgent: (SolAgentPersonaStore.SolAgentPersona, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    var category by remember { mutableStateOf("All") }
    var createOpen by remember { mutableStateOf(false) }
    var editingAgent by remember { mutableStateOf<SolAgentPersonaStore.SolAgentPersona?>(null) }
    var pendingDeleteAgent by remember { mutableStateOf<SolAgentPersonaStore.SolAgentPersona?>(null) }
    var selectedAgent by remember { mutableStateOf<SolAgentPersonaStore.SolAgentPersona?>(null) }

    androidx.compose.runtime.LaunchedEffect(initialSelectedAgentId, agents) {
        if (!initialSelectedAgentId.isNullOrBlank()) {
            selectedAgent = agents.firstOrNull { it.id == initialSelectedAgentId }
            onConsumeInitialAgent()
        }
    }

    val categories = remember { listOf("All", "Work", "Life", "Pro", "Mine") }
    val filtered = remember(agents, category) {
        when (category) {
            "All" -> agents
            "Mine" -> agents.filter { it.isCustom }
            else -> agents.filter { it.category == category }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("sol-orbit-gems"),
    ) {
        OrbitSubPageTopBar(
            palette = palette,
            title = "Agent manager",
            onBack = onBack,
            trailing = {
                TextButton(onClick = { createOpen = true }) {
                    Text("+ New agent", fontWeight = FontWeight.Medium)
                }
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { cat ->
                FilterChip(
                    selected = category == cat,
                    onClick = { category = cat },
                    label = { Text(cat) },
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (filtered.isEmpty()) {
                item(key = "gems_empty") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OrbitIcon(OrbitIconKind.GEM, palette.blue, 26.dp)
                            Text(
                                text = if (category == "Mine") "No custom agents yet" else "No agents in this category yet",
                                style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                                color = palette.ink,
                            )
                            Text(
                                text = "You can create workflow, code-review, research or home-manager agents and summon them in chat with @.",
                                style = SolType.Micro.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                                color = palette.ink3,
                                textAlign = TextAlign.Center,
                            )
                            Button(
                                onClick = { createOpen = true },
                                shape = SolShapes.Pill,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = palette.onBlue),
                            ) {
                                Text("+ Create an agent now", fontSize = 13.5.sp)
                            }
                        }
                    }
                }
            } else {
                items(filtered, key = { it.id }) { gem ->
                    Surface(
                        onClick = { selectedAgent = gem },
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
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
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(palette.blueContainer.copy(alpha = 0.80f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                OrbitIcon(OrbitIconKind.GEM, palette.onBlueContainer, 19.dp)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        gem.name,
                                        style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (gem.id == activeAgentId) {
                                        Text(
                                            text = "Active",
                                            style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                            color = palette.green,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .clip(SolShapes.Pill)
                                                .background(palette.greenSoft)
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Text(
                                    gem.subtitle,
                                    style = SolType.Micro.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                                    color = palette.ink3,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (gem.isCustom) {
                                IconButton(
                                    onClick = { editingAgent = gem },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .semantics { contentDescription = "Edit agent ${gem.name}" },
                                ) {
                                    OrbitIcon(OrbitIconKind.EDIT, palette.ink2, 16.dp)
                                }
                                IconButton(
                                    onClick = { pendingDeleteAgent = gem },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .semantics { contentDescription = "Delete agent ${gem.name}" },
                                ) {
                                    OrbitIcon(OrbitIconKind.TRASH, palette.ink3, 16.dp)
                                }
                            } else {
                                OrbitIcon(OrbitIconKind.CHEVRON_RIGHT, palette.ink3, 16.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    selectedAgent?.let { ag ->
        var customPrompt by remember(ag.id) { mutableStateOf("") }
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { selectedAgent = null },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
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
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(palette.blueContainer), contentAlignment = Alignment.Center) {
                        OrbitIcon(OrbitIconKind.GEM, palette.onBlueContainer, 22.dp)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(ag.name, style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.Medium), color = palette.ink)
                        Text(ag.subtitle, style = SolType.Micro.copy(fontSize = 12.5.sp), color = palette.ink3)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surface,
                    border = BorderStroke(0.75.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Active system prompt (bound to the current chat & tasks)", style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = palette.blue)
                            if (ag.isCustom) {
                                Text(
                                    text = "Edit",
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                    color = palette.blue,
                                    modifier = Modifier.clickable {
                                        selectedAgent = null
                                        editingAgent = ag
                                    },
                                )
                            }
                        }
                        Text(
                            text = ag.systemInstruction,
                            style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                            color = palette.ink2,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (ag.starterPrompts.isNotEmpty()) {
                    Text("Quick start", style = SolType.Micro.copy(fontSize = 12.sp), color = palette.ink3)
                    ag.starterPrompts.forEach { starter ->
                        Surface(
                            onClick = {
                                selectedAgent = null
                                onLaunchAgent(ag, starter)
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surface,
                            border = BorderStroke(0.75.dp, palette.border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = starter,
                                style = SolType.Body.copy(fontSize = 14.sp),
                                color = palette.ink,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = customPrompt,
                    onValueChange = { customPrompt = it },
                    label = { Text("Ask \u201c${ag.name}\u201d a question or give it a task") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        val q = customPrompt.trim().ifBlank { ag.starterPrompts.firstOrNull().orEmpty() }
                        selectedAgent = null
                        onLaunchAgent(ag, q)
                    },
                    shape = SolShapes.Pill,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.blue, contentColor = palette.onBlue),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text("Start chatting now", style = SolType.BodyStrong.copy(fontSize = 15.sp))
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (createOpen) {
        var name by remember { mutableStateOf("") }
        var sub by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf("Mine") }
        var inst by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { createOpen = false },
            containerColor = palette.sheetBg,
            title = { Text("New custom agent", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Mine", "Work", "Life", "Pro").forEach { c ->
                            FilterChip(
                                selected = cat == c,
                                onClick = { cat = c },
                                label = { Text(c, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sub, onValueChange = { sub = it }, label = { Text("Bio") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = inst, onValueChange = { inst = it }, label = { Text("System prompt (tell the agent how to help you)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreateAgent(name.trim(), sub.trim().ifBlank { "Custom personal agent" }, cat, inst.trim().ifBlank { "Be my personal assistant and help with my tasks." })
                            createOpen = false
                        }
                    },
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
        )
    }

    editingAgent?.let { target ->
        var name by remember(target.id) { mutableStateOf(target.name) }
        var sub by remember(target.id) { mutableStateOf(target.subtitle) }
        var inst by remember(target.id) { mutableStateOf(target.systemInstruction) }
        AlertDialog(
            onDismissRequest = { editingAgent = null },
            containerColor = palette.sheetBg,
            title = { Text("Edit custom agent", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sub, onValueChange = { sub = it }, label = { Text("Bio") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = inst, onValueChange = { inst = it }, label = { Text("System prompt") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                }
            },
            dismissButton = { TextButton(onClick = { editingAgent = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        if (name.isNotBlank()) {
                            onUpdateAgent(target.id, name.trim(), sub.trim(), target.category, inst.trim())
                            editingAgent = null
                        }
                    },
                ) { Text("Save changes", fontWeight = FontWeight.SemiBold) }
            },
        )
    }

    pendingDeleteAgent?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAgent = null },
            containerColor = palette.sheetBg,
            title = { Text("Delete custom agent", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = { Text("Delete \u201c${target.name}\u201d? This can\u2019t be undone.", fontSize = 14.sp, color = palette.ink2) },
            dismissButton = { TextButton(onClick = { pendingDeleteAgent = null }) { Text("Keep") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteAgent(target.id)
                        pendingDeleteAgent = null
                    },
                ) { Text("Delete", color = palette.red, fontWeight = FontWeight.SemiBold) }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 2. Saved Info & Memory (`已保存的信息 / 记忆与知识`)
// ---------------------------------------------------------------------------
@Composable
fun SolOrbitMemoryScreen(
    isDark: Boolean,
    app: SolNextApp,
    onBack: () -> Unit,
    onSelectThread: (String) -> Unit,
    onOpenReportArchive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    val facts by app.personalTwin.encryptedFactsStore.facts.collectAsState()
    val titans by app.titansMemory.memories.collectAsState()
    val reports by app.reportArchive.reports.collectAsState()
    var addOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var editingFact by remember { mutableStateOf<ai.sol.next.personal.SolPersonalFact?>(null) }
    var pendingDeleteFact by remember { mutableStateOf<ai.sol.next.personal.SolPersonalFact?>(null) }

    val filteredFacts = remember(facts, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) facts else facts.filter { it.fact.lowercase().contains(q) || it.category.lowercase().contains(q) }
    }
    val filteredTitans = remember(titans, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) titans.take(20) else titans.filter { it.content.lowercase().contains(q) || it.topic.lowercase().contains(q) }.take(20)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("sol-orbit-memory"),
    ) {
        OrbitSubPageTopBar(
            palette = palette,
            title = "Saved info",
            onBack = onBack,
            trailing = {
                TextButton(onClick = { addOpen = true }) { Text("+ Add", fontWeight = FontWeight.Medium) }
            },
        )

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search saved preferences, habits or memories\u2026") },
            singleLine = true,
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.semantics { contentDescription = "Clear search" },
                    ) {
                        OrbitIcon(OrbitIconKind.CLOSE, palette.ink3, 15.dp)
                    }
                }
            } else null,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "mem_intro") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.greenSoft,
                    border = BorderStroke(0.5.dp, palette.green.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "\u2713 Live in \u201cChat\u201d & \u201cVirtual screen task\u201d prompts \u00b7 ${facts.size} local AES-256 encrypted preferences + ${titans.size} auto-saved memories (tap any item to edit)",
                        style = SolType.Micro.copy(fontSize = 12.5.sp, lineHeight = 18.5.sp),
                        color = palette.green,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            item(key = "mem_reports_link") {
                Surface(
                    onClick = onOpenReportArchive,
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface,
                    border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        OrbitIcon(OrbitIconKind.GRID_LIBRARY, palette.blue, 20.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Permanent reports & document library", style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
                            Text("${reports.size} task reports archived \u00b7 tap to view & export", style = SolType.Micro.copy(fontSize = 13.sp), color = palette.ink3)
                        }
                        OrbitIcon(OrbitIconKind.CHEVRON_RIGHT, palette.ink3, 16.dp)
                    }
                }
            }

            if (filteredFacts.isEmpty() && filteredTitans.isEmpty()) {
                item(key = "mem_empty") {
                    Text(
                        text = if (searchQuery.isNotBlank()) "No memory entries containing \u201c$searchQuery\u201d."
                        else "No manually saved info yet. Tap \u201c+ Add\u201d at the top right \u2014 e.g. \u201cI like concise bulleted replies\u201d or \u201cRemind me every morning at 8\u201d.",
                        style = SolType.Body.copy(fontSize = 14.sp, lineHeight = 21.sp),
                        color = palette.ink3,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            } else {
                items(filteredFacts, key = { "fact_${it.id}" }) { item ->
                    Surface(
                        onClick = { editingFact = item },
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(item.category, style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = palette.blue)
                                Text(item.fact, style = SolType.Body.copy(fontSize = 14.5.sp, lineHeight = 20.sp), color = palette.ink)
                            }
                            IconButton(
                                onClick = { editingFact = item },
                                modifier = Modifier
                                    .size(34.dp)
                                    .semantics { contentDescription = "Edit memory" },
                            ) {
                                OrbitIcon(OrbitIconKind.EDIT, palette.ink2, 15.dp)
                            }
                            IconButton(
                                onClick = { pendingDeleteFact = item },
                                modifier = Modifier
                                    .size(34.dp)
                                    .semantics { contentDescription = "Delete memory" },
                            ) {
                                OrbitIcon(OrbitIconKind.TRASH, palette.ink3, 16.dp)
                            }
                        }
                    }
                }
                items(filteredTitans, key = { "titans_${it.id}" }) { m ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Auto memory \u00b7 ${m.topic.ifBlank { m.category }}", style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = palette.ink3)
                            Text(m.content, style = SolType.Body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = palette.ink)
                        }
                    }
                }
            }
        }
    }

    editingFact?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.fact) }
        var cat by remember(target.id) { mutableStateOf(target.category) }
        AlertDialog(
            onDismissRequest = { editingFact = null },
            containerColor = palette.sheetBg,
            title = { Text("Edit saved info", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Preference", "Habit", "Important info").forEach { c ->
                            FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c, maxLines = 1, softWrap = false) })
                        }
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Memory content") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = { TextButton(onClick = { editingFact = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        if (text.isNotBlank()) {
                            app.personalTwin.encryptedFactsStore.addFact(text.trim(), cat, explicitId = target.id)
                            editingFact = null
                        }
                    },
                ) { Text("Save changes", fontWeight = FontWeight.SemiBold) }
            },
        )
    }

    pendingDeleteFact?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFact = null },
            containerColor = palette.sheetBg,
            title = { Text("Delete saved info", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = { Text("Delete \u201c${target.fact.take(36)}\u201d? This can\u2019t be undone.", fontSize = 14.sp, color = palette.ink2) },
            dismissButton = { TextButton(onClick = { pendingDeleteFact = null }) { Text("Keep") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        app.personalTwin.deleteFact(target.id)
                        pendingDeleteFact = null
                    },
                ) { Text("Delete", color = palette.red, fontWeight = FontWeight.SemiBold) }
            },
        )
    }

    if (addOpen) {
        var text by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf("Preference") }
        AlertDialog(
            onDismissRequest = { addOpen = false },
            containerColor = palette.sheetBg,
            title = { Text("Add saved info", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Preference", "Habit", "Important info").forEach { c ->
                            FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c, maxLines = 1, softWrap = false) })
                        }
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("What you want Sol Next to remember") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = { TextButton(onClick = { addOpen = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    enabled = text.isNotBlank(),
                    onClick = {
                        if (text.isNotBlank()) {
                            app.personalTwin.encryptedFactsStore.addFact(text.trim(), cat)
                            addOpen = false
                        }
                    },
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 3. Scheduled Actions & Task Center (`已安排 / 任务中心`)
// ---------------------------------------------------------------------------
@Composable
fun SolOrbitScheduledScreen(
    isDark: Boolean,
    liveTurn: SolSessionHub.LiveTurn?,
    centerTasks: List<SolTaskCenterStore.CenterTask>,
    routines: List<SolRoutine>,
    threads: List<SolConversationStore.ConversationThread>,
    onBack: () -> Unit,
    onCreateTask: (title: String, prompt: String, runNow: Boolean) -> Unit,
    onCreateRoutine: (title: String, prompt: String, hour: Int, minute: Int, repeatDaily: Boolean) -> String? = { _, _, _, _, _ -> null },
    onCreateGoalRoutine: (title: String, prompt: String, hour: Int, minute: Int, intervalMinutes: Int, targetDays: Int, isGoal: Boolean) -> String? = { t, p, h, m, _, _, _ -> onCreateRoutine(t, p, h, m, true) },
    onToggleRoutine: (id: String, enabled: Boolean) -> Unit = { _, _ -> },
    onDeleteRoutine: (id: String) -> Unit = {},
    onRunTaskNow: (centerId: String?, prompt: String) -> Unit,
    onOpenLiveTask: () -> Unit,
    onOpenReportArchive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    var createOpen by remember { mutableStateOf(false) }
    var pendingDeleteRoutine by remember { mutableStateOf<SolRoutine?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("sol-orbit-scheduled"),
    ) {
        OrbitSubPageTopBar(
            palette = palette,
            title = "Scheduled & tasks",
            onBack = onBack,
            trailing = {
                TextButton(onClick = { createOpen = true }) { Text("+ New", fontWeight = FontWeight.Medium) }
            },
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (liveTurn?.active == true) {
                item(key = "live_running") {
                    Surface(
                        onClick = onOpenLiveTask,
                        shape = RoundedCornerShape(20.dp),
                        color = palette.blueContainer,
                        border = BorderStroke(0.5.dp, palette.blue.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Running on the virtual screen", style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = palette.onBlueContainer)
                            Text(liveTurn.intentText.ifBlank { "Running task\u2026" }, style = SolType.BodyStrong.copy(fontSize = 15.5.sp), color = palette.onBlueContainer)
                            LinearProgressIndicator(
                                color = palette.blue,
                                trackColor = palette.surface,
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(SolShapes.Pill),
                            )
                        }
                    }
                }
            }

            item(key = "sec_routines") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Long-term goals & scheduled automation (${routines.size})", style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = palette.ink2)
                    Text("Self-healing guard for years + rolling compressed memory \u2014 never interrupted by restarts or context growth", style = SolType.Micro.copy(fontSize = 11.5.sp), color = palette.ink3)
                }
            }
            if (routines.isEmpty()) {
                item(key = "no_routines") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Start a long-term goal or scheduled task", style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
                            Text("Whether it\u2019s growing a creator account long-term, daily hot topics and reviews, or a punctual daily briefing \u2014 Sol keeps pushing it forward day after day, year after year.", style = SolType.Micro.copy(fontSize = 13.sp, lineHeight = 18.5.sp), color = palette.ink3)
                            TextButton(onClick = { createOpen = true }) {
                                Text("+ New long-term Goal / automation", color = palette.blue, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else {
                items(routines, key = { "rt_${it.id}" }) { r ->
                    Surface(
                        onClick = { onRunTaskNow(null, r.prompt) },
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(
                            0.5.dp,
                            if (r.enabled && r.isGoalMode) palette.blue.copy(alpha = 0.28f)
                            else palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OrbitIcon(OrbitIconKind.CLOCK, if (r.enabled) palette.blue else palette.ink3, 20.dp)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(r.title, style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    Text(
                                        text = r.badgeLabel(),
                                        style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                        color = if (r.isGoalMode) palette.onBlueContainer else palette.ink3,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .clip(SolShapes.Pill)
                                            .background(
                                                if (r.isGoalMode) palette.blueContainer.copy(alpha = 0.85f)
                                                else palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.05f),
                                            )
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                                Text(
                                    "${r.formattedTime()} · ${r.lastSummary.ifBlank { r.prompt.take(38) }}",
                                    style = SolType.Micro.copy(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                                    color = palette.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            androidx.compose.material3.Switch(
                                checked = r.enabled,
                                onCheckedChange = { onToggleRoutine(r.id, it) },
                            )
                            IconButton(
                                onClick = { pendingDeleteRoutine = r },
                                modifier = Modifier
                                    .size(32.dp)
                                    .semantics { contentDescription = "Delete scheduled task ${r.title}" },
                            ) {
                                OrbitIcon(OrbitIconKind.TRASH, palette.ink3, 15.dp)
                            }
                        }
                    }
                }
            }

            if (centerTasks.isNotEmpty()) {
                item(key = "sec_queue") {
                    Text("Task queue (${centerTasks.size})", style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = palette.ink3)
                }
                items(centerTasks, key = { "ct_${it.id}" }) { ct ->
                    Surface(
                        onClick = { onRunTaskNow(ct.id, ct.prompt) },
                        shape = RoundedCornerShape(20.dp),
                        color = palette.surface,
                        border = BorderStroke(0.5.dp, palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(ct.title, style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(ct.prompt, style = SolType.Micro.copy(fontSize = 13.sp), color = palette.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                text = "Run",
                                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                color = palette.onBlueContainer,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(SolShapes.Pill)
                                    .background(palette.blueContainer.copy(alpha = 0.85f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            item(key = "open_archive") {
                OutlinedButton(onClick = onOpenReportArchive, shape = SolShapes.Pill, modifier = Modifier.fillMaxWidth()) {
                    Text("View the full task report archive")
                }
            }
        }
    }

    if (createOpen) {
        var createMode by remember { mutableStateOf("goal") } // "goal" | "routine" | "task"
        var runNow by remember { mutableStateOf(true) }
        var title by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var hourStr by remember { mutableStateOf("09") }
        var minStr by remember { mutableStateOf("00") }
        var intervalMinutes by remember { mutableStateOf(0) } // 0 = daily at hour:min, 120 = every 2h, 360 = every 6h
        var targetDays by remember { mutableStateOf(0) } // 0 = multi-year continuous, 30, 365, 1095
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { createOpen = false },
            containerColor = palette.sheetBg,
            title = { Text("New long-term goal / automation", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = createMode == "goal", onClick = { createMode = "goal" }, label = { Text("Long-term Goal", fontSize = 12.sp, maxLines = 1, softWrap = false) })
                        FilterChip(selected = createMode == "routine", onClick = { createMode = "routine" }, label = { Text("Scheduled auto", fontSize = 12.sp, maxLines = 1, softWrap = false) })
                        FilterChip(selected = createMode == "task", onClick = { createMode = "task" }, label = { Text("Virtual screen task", fontSize = 12.sp, maxLines = 1, softWrap = false) })
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Name (e.g. long-term creator account growth)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it; err = null }, label = { Text("Goal or instructions") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    if (createMode == "goal" || createMode == "routine") {
                        Text("Run frequency", style = SolType.Micro.copy(fontSize = 11.5.sp), color = palette.ink3)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "Daily at a set time", 120 to "Every 2 hours", 360 to "Every 6 hours").forEach { (iv, lb) ->
                                FilterChip(selected = intervalMinutes == iv, onClick = { intervalMinutes = iv }, label = { Text(lb, fontSize = 11.5.sp, maxLines = 1, softWrap = false) })
                            }
                        }
                        if (intervalMinutes == 0) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = hourStr,
                                    onValueChange = { hourStr = it.filter { c -> c.isDigit() }.take(2) },
                                    label = { Text("Hour (0-23)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = minStr,
                                    onValueChange = { minStr = it.filter { c -> c.isDigit() }.take(2) },
                                    label = { Text("Minute (0-59)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        if (createMode == "goal") {
                            Text("Duration (rolling compressed memory \u00b7 runs across years)", style = SolType.Micro.copy(fontSize = 11.5.sp), color = palette.ink3)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0 to "Forever", 30 to "30 days", 365 to "1 year", 1095 to "3 years").forEach { (d, lb) ->
                                    FilterChip(selected = targetDays == d, onClick = { targetDays = d }, label = { Text(lb, fontSize = 11.5.sp, maxLines = 1, softWrap = false) })
                                }
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = runNow, onClick = { runNow = true }, label = { Text("Run now", maxLines = 1, softWrap = false) })
                            FilterChip(selected = !runNow, onClick = { runNow = false }, label = { Text("Add to pending queue", maxLines = 1, softWrap = false) })
                        }
                    }
                    if (!err.isNullOrBlank()) {
                        Text(err.orEmpty(), style = SolType.Micro.copy(fontSize = 12.sp), color = palette.red)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (prompt.isBlank()) {
                            err = "Enter the goal or instructions to run"
                            return@TextButton
                        }
                        if (createMode == "goal" || createMode == "routine") {
                            val h = hourStr.toIntOrNull()?.coerceIn(0, 23) ?: 9
                            val m = minStr.toIntOrNull()?.coerceIn(0, 59) ?: 0
                            val rej = onCreateGoalRoutine(
                                title.ifBlank { prompt.take(18) },
                                prompt.trim(),
                                h,
                                m,
                                intervalMinutes,
                                if (createMode == "goal") targetDays else 0,
                                createMode == "goal",
                            )
                            if (rej != null) {
                                err = rej
                            } else {
                                createOpen = false
                            }
                        } else {
                            onCreateTask(title.ifBlank { prompt.take(18) }, prompt.trim(), runNow)
                            createOpen = false
                        }
                    },
                ) {
                    Text(
                        when {
                            createMode == "goal" -> "Start long-term Goal"
                            createMode == "routine" -> "Save schedule"
                            runNow -> "Run now"
                            else -> "Add to queue"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
        )
    }

    pendingDeleteRoutine?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRoutine = null },
            containerColor = palette.sheetBg,
            title = { Text("Delete scheduled task", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = palette.ink) },
            text = { Text("Delete the scheduled task \u201c${target.title}\u201d?", fontSize = 14.sp, color = palette.ink2) },
            dismissButton = { TextButton(onClick = { pendingDeleteRoutine = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRoutine(target.id)
                        pendingDeleteRoutine = null
                    },
                ) { Text("Delete", color = palette.red, fontWeight = FontWeight.SemiBold) }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 4. Apps & Extensions (`扩展与工具箱`)
// ---------------------------------------------------------------------------
@Composable
fun SolOrbitExtensionsScreen(
    isDark: Boolean,
    notificationReadoutEnabled: Boolean,
    virtualScreenActive: Boolean = false,
    autoAnswerActive: Boolean = false,
    braveSearchReady: Boolean = true,
    archivedReportCount: Int = 0,
    onBack: () -> Unit,
    onOpenVirtualScreen: () -> Unit,
    onOpenPhoneCall: () -> Unit,
    onToggleNotificationReadout: () -> Unit,
    onQuickWebSearch: () -> Unit = {},
    onOpenScreenRecognize: () -> Unit,
    onOpenFileArchive: () -> Unit,
    onOpenFrontierHub: () -> Unit,
    onOpenConnectors: () -> Unit,
    onOpenOpenMedia: () -> Unit = {},
    onOpenOpenMap: () -> Unit = {},
    onOpenOfficeWps: () -> Unit = {},
    onOpenCarDriving: () -> Unit = {},
    onOpenBluetoothHeadset: () -> Unit = {},
    onOpenBatteryHealth: () -> Unit = {},
    onOpenEssentialApps: () -> Unit = {},
    onOpenThemeStudio: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("sol-orbit-extensions"),
    ) {
        OrbitSubPageTopBar(palette = palette, title = "Extensions & tools", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OrbitExtensionCard(palette, OrbitIconKind.MIC, "Multi-protocol car projection & cockpit", "Android Auto, wired dual Type-C second-screen projection, wireless browser projection for all cars", "Car", onOpenCarDriving)
            OrbitExtensionCard(palette, OrbitIconKind.SPEAKER, "Bluetooth headset center", "Live LDAC/LHDC/aptX codec monitoring, battery-life prediction, equalizer & left/right earbud finder", "Headset", onOpenBluetoothHeadset)
            OrbitExtensionCard(palette, OrbitIconKind.BRAIN, "Battery health & charge diagnostics", "Kalman-filter equivalent resistance, live charge/discharge power & temperature curves, 80% lifespan reminder & overheat protection", "Battery", onOpenBatteryHealth)
            OrbitExtensionCard(palette, OrbitIconKind.PHONE_CALL, "Dialer & system tools", "Dialer, scientific calculator, world clock & stopwatch, calendar, recorder, flashlight & compass, light browser", "Open", onOpenEssentialApps)
            OrbitExtensionCard(palette, OrbitIconKind.SEARCH, "Live web search", if (braveSearchReady) "Encrypted search channel built in \u00b7 chats & tasks verify live info online automatically" else "Search the latest news & prices across the web once set up", if (braveSearchReady) "Search now" else "View", onQuickWebSearch)
            OrbitExtensionCard(palette, OrbitIconKind.VIRTUAL_PHONE, "Background virtual screen", if (virtualScreenActive) "Virtual screen running live \u00b7 main-screen input isolation is on" else "Run phone tasks on a separate screen while chatting normally on the main screen", if (virtualScreenActive) "Running" else "Open", onOpenVirtualScreen)
            OrbitExtensionCard(palette, OrbitIconKind.SPEAKER, "Notification readout", "Reads WeChat / SMS / important notifications aloud in a natural voice; headset & car Bluetooth only, hides verification codes automatically", if (notificationReadoutEnabled) "Enabled" else "Enable", onToggleNotificationReadout)
            OrbitExtensionCard(palette, OrbitIconKind.TOOLS, "Feishu / WeChat connectors", "Send reports to a Feishu group or WeChat in one tap; trusted-command triggers supported", "Configure", onOpenConnectors)
            OrbitExtensionCard(palette, OrbitIconKind.GRID_LIBRARY, "Reports & document library", "$archivedReportCount reports permanently archived \u00b7 full-text search, AI rewrite & multi-format export", "Open", onOpenFileArchive)
            OrbitExtensionCard(palette, OrbitIconKind.PHOTO, "Smart screen recognition & summary", "Capture the screen in one tap \u2014 local OCR with private data stripped, structured key points", "Scan screen", onOpenScreenRecognize)
        }
    }
}

@Composable
private fun OrbitExtensionCard(
    palette: OrbitPalette,
    icon: OrbitIconKind,
    title: String,
    subtitle: String,
    action: String,
    onClick: () -> Unit,
) {
    val isLiveState = action in setOf("Running", "Enabled")
    val hairlineColor = palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = palette.surface,
        border = BorderStroke(0.5.dp, if (isLiveState) palette.green.copy(alpha = 0.28f) else hairlineColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isLiveState) palette.greenSoft else palette.blueContainer.copy(alpha = 0.78f)),
                contentAlignment = Alignment.Center,
            ) {
                OrbitIcon(icon, if (isLiveState) palette.green else palette.onBlueContainer, 19.dp)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = SolType.Micro.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                    color = palette.ink3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = action,
                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = if (isLiveState) palette.green else palette.ink2,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(SolShapes.Pill)
                    .background(
                        if (isLiveState) palette.greenSoft
                        else palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.05f),
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 5. System Permissions & Wireless Debugging (`权限与无线调试`)
// ---------------------------------------------------------------------------
@Composable
fun SolOrbitPermissionsScreen(
    isDark: Boolean,
    app: SolNextApp,
    osConnected: Boolean,
    permissionRefreshTick: Int,
    onBack: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestCallPermissions: () -> Unit,
    onStartWirelessPairing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    val context = LocalContext.current
    val bgConnected by app.bgHelper.connected.collectAsState()
    val audit = remember(permissionRefreshTick, osConnected) { SolPermissionBootstrap.audit(app) }
    val micOk = audit.allRuntimeGranted
    val a11yOk = audit.specialItems.firstOrNull { it.id == "a11y" }?.granted == true
    val overlayOk = audit.specialItems.firstOrNull { it.id == "overlay" }?.granted == true
    val batteryOk = audit.specialItems.firstOrNull { it.id == "battery" }?.granted == true
    val notifListenerOk = remember(permissionRefreshTick) { app.notificationReader.isNotificationAccessEnabled() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("sol-orbit-permissions"),
    ) {
        OrbitSubPageTopBar(palette = palette, title = "Permissions & wireless debugging", onBack = onBack)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OrbitPermRow(palette, "Microphone & core notifications", "For real-time voice chat, voice commands & announcements", micOk, "Enable", onRequestMicPermission)
            OrbitPermRow(palette, "Assistive control (accessibility service)", "For virtual-screen & on-screen task execution; no pop-ups after you leave", a11yOk, "Enable") {
                val cn = ComponentName(context.packageName, SolOsAccessibilityService::class.java.name).flattenToString()
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putExtra(":settings:fragment_args_key", cn),
                    )
                }.onFailure { SolPermissionBootstrap.launchSpecialPermission(context, "a11y") }
            }
            OrbitPermRow(palette, "Notification read permission", "For notification readout while driving or resting, and quick replies without opening apps", notifListenerOk, "Authorize") {
                app.notificationReader.openNotificationAccessSettings()
            }
            OrbitPermRow(palette, "Overlay permission", "For the background virtual-screen floating window, in-app and system-wide", overlayOk, "Enable") {
                SolPermissionBootstrap.launchSpecialPermission(context, "overlay")
            }
            OrbitPermRow(palette, "Ignore battery optimization (background protection)", "Stops the system from sleeping or killing accessibility & scheduled guard services in the background", batteryOk, "Go to settings") {
                SolPermissionBootstrap.launchSpecialPermission(context, "battery")
            }
            OrbitPermRow(palette, "Wireless debugging (background virtual screen)", if (bgConnected) "Connected \u00b7 full background virtual screen & accessibility self-healing enabled" else "Unlock the full background virtual screen & accessibility self-healing", bgConnected, "Pair", onStartWirelessPairing)
        }
    }
}

@Composable
private fun OrbitPermRow(
    palette: OrbitPalette,
    title: String,
    subtitle: String,
    granted: Boolean,
    action: String,
    onClick: () -> Unit,
) {
    val hairlineColor = palette.ink.copy(alpha = if (palette.isDark) 0.11f else 0.08f)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = palette.surface,
        border = BorderStroke(0.5.dp, if (granted) palette.green.copy(alpha = 0.30f) else hairlineColor),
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
                    .background(
                        if (granted) palette.greenSoft
                        else palette.ink.copy(alpha = if (palette.isDark) 0.08f else 0.05f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (granted) {
                    OrbitIcon(OrbitIconKind.CHECK, palette.green, 17.dp)
                } else {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(palette.ink3.copy(alpha = 0.65f)),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    style = SolType.BodyStrong.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = SolType.Micro.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                    color = palette.ink3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (granted) "Enabled" else action,
                style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = if (granted) palette.green else palette.onBlueContainer,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(SolShapes.Pill)
                    .background(if (granted) palette.greenSoft else palette.blueContainer.copy(alpha = 0.85f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
