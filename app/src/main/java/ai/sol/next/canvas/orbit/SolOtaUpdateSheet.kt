/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.canvas.orbit

import ai.sol.next.BuildConfig
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.i18n.SolI18n
import ai.sol.next.os.SolOtaManager
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class OtaVisualStage(val stepIndex: Int, val label: String) {
    READY_TO_DOWNLOAD(0, "版本就绪"),
    DOWNLOADING(1, "高速下载"),
    VERIFYING(2, "签名校验"),
    READY_TO_INSTALL(3, "一键安装"),
}

internal sealed interface OtaChangelogEntry {
    data class Section(val title: String) : OtaChangelogEntry
    data class Bullet(val lead: String, val body: String) : OtaChangelogEntry
    data class Paragraph(val text: String) : OtaChangelogEntry
    data class Checksum(val text: String) : OtaChangelogEntry
}

internal fun computeOtaVisualStage(
    downloading: Boolean,
    progressPct: Int,
    apkReady: Boolean,
    statusText: String?,
): OtaVisualStage = when {
    apkReady -> OtaVisualStage.READY_TO_INSTALL
    downloading && (progressPct >= 99 || statusText?.contains("校验") == true) -> OtaVisualStage.VERIFYING
    downloading -> OtaVisualStage.DOWNLOADING
    else -> OtaVisualStage.READY_TO_DOWNLOAD
}

internal fun formatOtaEta(downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long): String {
    if (speedBytesPerSec <= 0L || totalBytes <= downloadedBytes) return ""
    val remSec = ((totalBytes - downloadedBytes) / speedBytesPerSec).coerceAtLeast(1L)
    return when {
        remSec < 60L -> "预计剩余 ${remSec} 秒"
        remSec < 3_600L -> "预计剩余 ${remSec / 60} 分 ${remSec % 60} 秒"
        else -> "预计剩余 ${remSec / 3_600} 小时+"
    }
}

/**
 * Parses Markdown release notes into clean structured entries so long changelogs render with
 * clear hierarchy, bold lead-ins, and zero raw `###` / `**` noise inside the scrollable OTA sheet.
 */
internal fun parseOtaChangelog(rawNotes: String): List<OtaChangelogEntry> {
    if (rawNotes.isBlank()) return emptyList()
    val out = ArrayList<OtaChangelogEntry>()
    val shaLineRegex = Regex("""[a-fA-F0-9]{48,}""")
    for (rawLine in rawNotes.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line == "---" || line == "***") continue
        if (line.startsWith("#")) {
            val heading = line.trimStart('#').trim().replace("**", "")
            if (heading.isNotEmpty() && !heading.startsWith("Sol Next v", ignoreCase = true)) {
                out += OtaChangelogEntry.Section(heading)
            }
            continue
        }
        if (shaLineRegex.containsMatchIn(line)) {
            out += OtaChangelogEntry.Checksum(line.removePrefix("-").removePrefix("*").trim().replace("`", ""))
            continue
        }
        val bulletMatch = Regex("""^(?:[-*•]|\d+[.)、])\s*(.+)$""").matchEntire(line)
        if (bulletMatch != null) {
            val content = bulletMatch.groupValues[1].trim()
            val boldLead = Regex("""^\*\*(.+?)\*\*[：:\s—-]*(.*)$""").matchEntire(content)
            if (boldLead != null) {
                out += OtaChangelogEntry.Bullet(
                    lead = boldLead.groupValues[1].trim(),
                    body = boldLead.groupValues[2].replace("**", "").replace("`", "").trim(),
                )
            } else {
                val colonIdx = content.indexOfFirst { it == '：' || it == ':' }
                if (colonIdx in 2..24) {
                    out += OtaChangelogEntry.Bullet(
                        lead = content.substring(0, colonIdx).replace("**", "").trim(),
                        body = content.substring(colonIdx + 1).replace("**", "").replace("`", "").trim(),
                    )
                } else {
                    out += OtaChangelogEntry.Bullet(
                        lead = "",
                        body = content.replace("**", "").replace("`", "").trim(),
                    )
                }
            }
            continue
        }
        out += OtaChangelogEntry.Paragraph(line.replace("**", "").replace("`", ""))
    }
    return out
}

/**
 * Flagship Material 3 OTA Upgrade Bottom Sheet (`发现新版本`).
 *
 * Upgrades the previous cramped non-scrolling `AlertDialog` into a full product-grade release card:
 * - Hero version transition header (`vCurrent → vLatest`), ABI/16KB/size badges, SHA-256 trust pill
 * - 4-stage visual upgrade progress stepper (`版本就绪 → 高速下载 → 签名校验 → 一键安装`)
 * - Real-time parallel download telemetry card (speed, MB/total, active streams, mirror host, ETA)
 * - Smoothly **scrollable structured changelog** (`verticalScroll` with scroll cue) so users can
 *   always read every single release highlight without clipping!
 * - Background download / Later / 1-tap Install controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SolOtaUpdateSheet(
    palette: OrbitPalette,
    otaState: SolOtaManager.OtaState,
    onDismiss: () -> Unit,
    onStartOrInstall: () -> Unit,
) {
    val info = otaState.info ?: return
    val i18n = ai.sol.next.i18n.LocalSolStrings.current
    val apkReady = !otaState.downloadedApkPath.isNullOrBlank()
    val stage = remember(otaState.downloading, otaState.progressPct, apkReady, otaState.statusText) {
        computeOtaVisualStage(otaState.downloading, otaState.progressPct, apkReady, otaState.statusText)
    }
    val totalBytes = if (otaState.totalBytes > 0L) otaState.totalBytes else info.arm64SizeBytes
    val sizeLabel = remember(totalBytes) { SolI18n.formatSizeMb(totalBytes) }
    val abiBadge = if (info.selectedAbi.equals("universal", ignoreCase = true)) "通用架构" else "ARM64 · 16KB"
    val rawNotes = info.releaseNotes.ifBlank { info.summary }.ifBlank { i18n.otaDefaultNotes }
    val parsedNotes = remember(rawNotes) { parseOtaChangelog(rawNotes) }
    val hasError = !otaState.downloading && !apkReady && !otaState.statusText.isNullOrBlank() &&
        (otaState.statusText!!.contains("失败") || otaState.statusText!!.contains("拦截") || otaState.statusText!!.contains("不匹配"))

    val notesScroll = rememberScrollState()
    val animatedProgress by animateFloatAsState(
        targetValue = when {
            apkReady -> 1f
            otaState.downloading -> (otaState.progressPct / 100f).coerceIn(0.03f, 1f)
            else -> 0f
        },
        animationSpec = tween(220),
        label = "ota-progress",
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = if (palette.isDark) palette.sheetBg else Color.White,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp)
                .testTag("sol-ota-update-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Hero Upgrade Header
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.blueContainer.copy(alpha = if (palette.isDark) 0.36f else 0.55f),
                border = BorderStroke(0.8.dp, palette.blue.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SolOrbitLogoMark(size = 42.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "发现新版本 v${info.latestVersion}",
                                style = SolType.Title.copy(fontSize = 18.5.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (apkReady) "已就绪" else "推荐升级",
                                style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                color = if (apkReady) palette.green else palette.blue,
                                modifier = Modifier
                                    .clip(SolShapes.Pill)
                                    .background(if (apkReady) palette.greenSoft else palette.menuBg)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} → v${info.latestVersion}",
                                style = SolType.Micro.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = palette.ink2,
                            )
                            if (sizeLabel.isNotBlank()) {
                                Text("·", color = palette.ink3, fontSize = 12.sp)
                                Text(
                                    text = sizeLabel,
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                                    color = palette.ink2,
                                )
                            }
                            Text("·", color = palette.ink3, fontSize = 12.sp)
                            Text(
                                text = abiBadge,
                                style = SolType.Micro.copy(fontSize = 11.5.sp),
                                color = palette.ink3,
                            )
                        }
                    }
                }
            }

            // 2. 4-Stage Visual Upgrade Stepper
            OtaStageStepperRow(palette = palette, activeStage = stage)

            // 3. Live Download Telemetry Card (or Ready / Error Banner)
            AnimatedVisibility(visible = otaState.downloading) {
                val speedTxt = SolI18n.formatSpeed(otaState.speedBytesPerSec)
                val dlMb = SolI18n.formatSizeMb(otaState.downloadedBytes)
                val etaTxt = formatOtaEta(otaState.downloadedBytes, totalBytes, otaState.speedBytesPerSec)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = palette.surface,
                    border = BorderStroke(0.8.dp, palette.blue.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = buildString {
                                    append("Hyper-OTA 极速下载")
                                    if (otaState.activeStreams > 1) append(" · ${otaState.activeStreams}× 并行")
                                    if (speedTxt.isNotBlank()) append(" · $speedTxt")
                                },
                                style = SolType.Micro.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = palette.blue,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${otaState.progressPct}%",
                                style = SolType.BodyStrong.copy(fontSize = 14.sp, fontFeatureSettings = "tnum"),
                                color = palette.blue,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(SolShapes.Pill),
                            color = palette.blue,
                            trackColor = palette.blueContainer,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = buildString {
                                    if (dlMb.isNotBlank() && sizeLabel.isNotBlank()) append("$dlMb / $sizeLabel")
                                    if (otaState.activeMirrorHost.isNotBlank()) {
                                        if (isNotEmpty()) append(" · ")
                                        append(otaState.activeMirrorHost)
                                    }
                                }.ifBlank { "正在建立高速镜像连接…" },
                                style = SolType.Micro.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                color = palette.ink3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (etaTxt.isNotBlank()) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = etaTxt,
                                    style = SolType.Micro.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                    color = palette.ink2,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            if (apkReady) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.greenSoft,
                    border = BorderStroke(0.75.dp, palette.green.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OrbitIcon(OrbitIconKind.CHECK, palette.green, 16.dp)
                        Text(
                            text = "安装包已通过 SHA-256 与官方证书一致性校验，点击下方按钮立即无损覆盖升级",
                            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp),
                            color = palette.green,
                        )
                    }
                }
            } else if (hasError) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.redSoft,
                    border = BorderStroke(0.75.dp, palette.red.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = otaState.statusText.orEmpty(),
                        style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                        color = palette.red,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            // 4. Fully Scrollable Structured Changelog Card (Fixes inability to scroll long release notes!)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surface,
                border = BorderStroke(0.75.dp, palette.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "更新内容一览",
                            style = SolType.BodyStrong.copy(fontSize = 14.sp),
                            color = palette.ink,
                        )
                        Text(
                            text = "SHA-256 签名保护",
                            style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            color = palette.green,
                            modifier = Modifier
                                .clip(SolShapes.Pill)
                                .background(palette.greenSoft)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    HorizontalDivider(color = palette.hairline)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 310.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(notesScroll)
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("sol-ota-changelog-scroll"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (parsedNotes.isEmpty()) {
                                Text(
                                    text = rawNotes,
                                    style = SolType.Body.copy(fontSize = 13.5.sp, lineHeight = 20.sp),
                                    color = palette.ink,
                                )
                            } else {
                                parsedNotes.forEach { entry ->
                                    when (entry) {
                                        is OtaChangelogEntry.Section -> {
                                            Text(
                                                text = entry.title,
                                                style = SolType.BodyStrong.copy(fontSize = 13.5.sp),
                                                color = palette.blue,
                                                modifier = Modifier.padding(top = 4.dp),
                                            )
                                        }
                                        is OtaChangelogEntry.Bullet -> {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.Top,
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .padding(top = 7.dp)
                                                        .size(5.dp)
                                                        .clip(CircleShape)
                                                        .background(palette.blue),
                                                )
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                                ) {
                                                    if (entry.lead.isNotBlank()) {
                                                        Text(
                                                            text = entry.lead,
                                                            style = SolType.BodyStrong.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
                                                            color = palette.ink,
                                                        )
                                                    }
                                                    if (entry.body.isNotBlank()) {
                                                        Text(
                                                            text = entry.body,
                                                            style = SolType.Body.copy(fontSize = 13.sp, lineHeight = 19.sp),
                                                            color = if (entry.lead.isNotBlank()) palette.ink2 else palette.ink,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        is OtaChangelogEntry.Paragraph -> {
                                            Text(
                                                text = entry.text,
                                                style = SolType.Body.copy(fontSize = 13.sp, lineHeight = 19.sp),
                                                color = palette.ink2,
                                            )
                                        }
                                        is OtaChangelogEntry.Checksum -> {
                                            Text(
                                                text = entry.text,
                                                style = SolType.Micro.copy(
                                                    fontSize = 10.5.sp,
                                                    lineHeight = 15.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                ),
                                                color = palette.ink3,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }

                        // Subtle bottom scroll cue when more changelog text is below the fold
                        if (notesScroll.maxValue > 0 && notesScroll.value < notesScroll.maxValue - 12) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, palette.surface.copy(alpha = 0.96f)),
                                        ),
                                    )
                                    .padding(top = 14.dp, bottom = 5.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "向下滑动查看完整更新日志 ↓",
                                    style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                    color = palette.blue,
                                )
                            }
                        }
                    }
                }
            }

            // 5. Primary & Secondary Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = SolShapes.Pill,
                    modifier = Modifier.weight(0.42f).height(46.dp),
                ) {
                    Text(
                        text = if (otaState.downloading) "后台下载" else i18n.otaLater,
                        style = SolType.Body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Surface(
                    onClick = { if (!otaState.downloading) onStartOrInstall() },
                    shape = SolShapes.Pill,
                    color = when {
                        apkReady -> palette.green
                        otaState.downloading -> palette.blue.copy(alpha = 0.55f)
                        else -> palette.blue
                    },
                    modifier = Modifier
                        .weight(0.58f)
                        .height(46.dp)
                        .testTag("sol-ota-primary-action-btn"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = when {
                                otaState.downloading -> "高速下载中 ${otaState.progressPct}%"
                                apkReady -> "校验通过 · 立即安装"
                                hasError -> "切换节点重试更新"
                                else -> "立即极速更新"
                            },
                            style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                            color = Color.White,
                            textAlign = TextAlign.Center,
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
private fun OtaStageStepperRow(
    palette: OrbitPalette,
    activeStage: OtaVisualStage,
) {
    val stages = OtaVisualStage.entries
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        stages.forEachIndexed { idx, st ->
            val completed = idx < activeStage.stepIndex || (activeStage == OtaVisualStage.READY_TO_INSTALL && idx <= 2)
            val active = idx == activeStage.stepIndex
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                completed -> palette.green
                                active -> palette.blue
                                else -> palette.surfaceHigh
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (completed) {
                        OrbitIcon(OrbitIconKind.CHECK, Color.White, 12.dp)
                    } else {
                        Text(
                            text = "${idx + 1}",
                            style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = if (active) Color.White else palette.ink3,
                        )
                    }
                }
                Text(
                    text = st.label,
                    style = SolType.Micro.copy(
                        fontSize = 10.5.sp,
                        fontWeight = if (active || completed) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = when {
                        completed -> palette.green
                        active -> palette.blue
                        else -> palette.ink3
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (idx < stages.lastIndex) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                        .padding(bottom = 16.dp)
                        .height(2.dp)
                        .clip(SolShapes.Pill)
                        .background(if (idx < activeStage.stepIndex) palette.green else palette.border),
                )
            }
        }
    }
}
