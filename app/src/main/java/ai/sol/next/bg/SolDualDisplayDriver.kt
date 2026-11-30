/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.bg

import ai.sol.next.core.brain.SolDualMindTelemetry
import ai.sol.next.core.graph.DirectSystemApiOutcome
import ai.sol.next.core.graph.MultiTouchTrack
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.graph.RealtimePlayParams
import ai.sol.next.core.graph.ScreenSnapshot
import ai.sol.next.core.graph.SolDeepLinkCatalog
import ai.sol.next.core.graph.SomElement
import ai.sol.next.os.SolOsAccessibilityService
import ai.sol.next.os.SolSystemApiBridge
import ai.sol.next.settings.SolSettingsStore
import ai.sol.next.vision.SolVisionEngine
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.Surface
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/**
 * Dual-Mode Android 16 OS Driver implementing [OsDriverPort].
 *
 * - **Background Virtual Display Mode (Preferred)**: When [SolBgHelperHub.connected] is true AND
 *   [SolSettingsStore.backgroundVirtualDisplay] is enabled, automatically creates/reuses a real
 *   [SolVirtualDisplay] (`720x1600 @ 320dpi`) so EVERY phone task runs completely off Display 0
 *   while live preview frames stream to [ai.sol.next.session.SolSessionHub.virtualPhoneFrames].
 * - **Zero-Setup Accessibility Fallback**: When the background shell helper is not yet connected,
 *   seamlessly falls back to [SolOsAccessibilityService] so Sol Next works out of the box.
 */
class SolDualDisplayDriver(
    context: Context,
    private val helperHub: SolBgHelperHub,
    private val settings: SolSettingsStore,
    private val localVirtualScreen: SolLocalVirtualScreen? = null,
    private val onVirtualFramesSource: (StateFlow<Bitmap?>?) -> Unit = {},
    private val onVirtualStateChanged: (active: Boolean, topApp: String) -> Unit = { _, _ -> },
    private val onRequestConfirmation: suspend (title: String, detail: String) -> Boolean = { _, _ -> false },
    private val onReconnectHelper: suspend () -> Boolean = { false },
    // SOLOMON FORK (2026-11-29): callRuntimeProvider removed with the deleted calls module.
    // phoneCall* overrides below are stubs; the AI phone-call feature is gone.
    private val meshProvider: () -> ai.sol.next.core.net.SolMeshClient? = { null },
    private val anchorCache: ai.sol.next.core.graph.SolUiAnchorCache = ai.sol.next.core.graph.SolUiAnchorCache(
        java.io.File(context.applicationContext.filesDir, "ui_anchor_cache_v2.json"),
    ),
    private val credentialVault: ai.sol.next.personal.SolCredentialVault = ai.sol.next.personal.SolCredentialVault(
        context.applicationContext,
    ),
    private val foldableTracker: ai.sol.next.os.SolFoldableBucketTracker = ai.sol.next.os.SolFoldableBucketTracker(
        context.applicationContext,
    ),
    private val negativeStore: ai.sol.next.core.graph.SolNegativeSampleStore = ai.sol.next.core.graph.SolNegativeSampleStore(
        java.io.File(context.applicationContext.filesDir, "sol_negative_samples_v1.json"),
    ),
) : OsDriverPort {
    private val app = context.applicationContext
    private val bgReconnectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var bgReconnectInFlight = false
    @Volatile
    private var consecutiveReconnectFailures = 0
    private val contractVerifier = ai.sol.next.core.graph.SolActionContractVerifier(negativeStore)
    private val tapZeroDeltaStreak = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var lastCropRefineWindow: SolVisionEngine.CropRefinePatch? = null
    @Volatile
    private var lastActivityLaunchUptimeMs: Long = 0L
    @Volatile
    private var lastSnapshotWasGameCanvas: Boolean = false

    private fun isFastGameCanvasActive(pkgHint: String = ""): Boolean {
        val pkg = pkgHint.ifBlank { currentForegroundPackage() }
        return lastSnapshotWasGameCanvas || ai.sol.next.core.agent.UiSnapshot.isGamePackage(pkg)
    }

    private suspend fun dispatchFastRawTap(
        vd: SolVirtualDisplay?,
        a11y: SolOsAccessibilityService?,
        targetDisp: Int,
        xNorm: Int,
        yNorm: Int,
        settleMs: Long = 65L,
    ): Boolean {
        val nx = xNorm.coerceIn(0, 999)
        val ny = yNorm.coerceIn(0, 999)
        val ok = if (vd != null) {
            val injected = vd.injectTapNorm(nx, ny)
            refreshTopPackageAsync(vd)
            injected
        } else {
            val res = a11y?.performTapNorm(nx, ny, targetDisp).orEmpty()
            res.isNotBlank() && !res.contains("failed", ignoreCase = true) && !res.contains("cancel", ignoreCase = true) && !res.contains("not connected", ignoreCase = true)
        }
        if (ok && settleMs > 0L) delay(settleMs)
        return ok
    }
    private val systemApi = SolSystemApiBridge(
        context = app,
        shellRunner = { cmd -> helperHub.runShellCommand(cmd) },
        launchAppPreferringBg = { pkg ->
            val vd = if (shouldUseVirtualDisplay()) ensureVirtualDisplay() else null
            if (vd != null && vd.startApp(pkg)) {
                val top = vd.topPackage().ifBlank { pkg }
                onVirtualStateChanged(true, top)
                SolDualMindTelemetry.global.setBackgroundDisplayActive(true, top)
                "Launched \"$pkg\" directly on the background virtual display"
            } else null
        },
        launchUriPreferringBg = { action, uri ->
            val vd = if (shouldUseVirtualDisplay()) ensureVirtualDisplay() else null
            if (vd != null && vd.startUri(action, uri)) {
                refreshTopPackageAsync(vd)
                true
            } else false
        },
    )
    private val displayLock = Any()
    @Volatile
    private var virtualDisplay: SolVirtualDisplay? = null
    @Volatile
    private var lastReconnectAttemptMs: Long = 0L

    private val _zeroAnimationActive = MutableStateFlow(false)
    val zeroAnimationActive: StateFlow<Boolean> = _zeroAnimationActive.asStateFlow()

    private val _eventDrivenWakes = MutableStateFlow(0L)
    val eventDrivenWakes: StateFlow<Long> = _eventDrivenWakes.asStateFlow()

    private val _zeroA11yDirectActive = MutableStateFlow(false)
    val zeroA11yDirectActive: StateFlow<Boolean> = _zeroA11yDirectActive.asStateFlow()

    private val _uclampStatus = MutableStateFlow("No root · ADPF 120Hz")
    val uclampStatus: StateFlow<String> = _uclampStatus.asStateFlow()

    private val shellPrunedNodesByDisplay = java.util.concurrent.ConcurrentHashMap<Int, List<ai.sol.next.kernel.SolNativeKernel.PrunedUiNode>>()
    private val shellExpandedElementsByDisplay = java.util.concurrent.ConcurrentHashMap<Int, List<ai.sol.next.core.agent.UiElement>>()
    private val topPkgExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "sol-top-pkg-async").apply { isDaemon = true }
    }

    private data class CachedTreeEntry(
        val displayId: Int,
        val frameSig: String,
        val capturedAtMs: Long,
        val summary: String,
    )
    @Volatile
    private var cachedTree: CachedTreeEntry? = null
    @Volatile
    private var rootUclampAvailable: Boolean? = null

    private fun invalidateTreeCache(clearSom: Boolean = false) {
        cachedTree = null
        if (clearSom) {
            cachedSomElements.clear()
            cachedSomDisplayId = -1
        }
        SolOsAccessibilityService.instance?.invalidateHierarchyHashCache()
    }

    /**
     * Route B+ Zero-Accessibility Direct Node Tree via `UiAutomationConnection` inside `SolBgShellService`
     * + Rust v3.10 extreme pruning (`[1], [2]` numeric indices). Works even when ALL system Accessibility
     * services are completely disabled in Android Settings, and reconstructs proportional bounds + roles!
     */
    fun readShellUiTreePruned(displayId: Int, width: Int, height: Int, vd: SolVirtualDisplay? = null): String? {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val raw = if (vd != null) {
            vd.dumpShellUiTreeTsv()
        } else {
            runCatching { helperHub.currentShell()?.dumpUiTreeTsv(displayId, safeW, safeH).orEmpty() }.getOrDefault("")
        }
        if (raw.isBlank()) return null
        val nl = raw.indexOf('\n')
        val header = if (nl >= 0) raw.substring(0, nl) else raw
        val pkg = if (header.startsWith("#PKG=")) header.removePrefix("#PKG=").trim() else ""
        val tsvBody = if (header.startsWith("#PKG=") && nl >= 0) raw.substring(nl + 1) else raw
        if (tsvBody.isBlank()) return null
        val pruned = ai.sol.next.kernel.SolNativeKernel.pruneUiTreeTsv(tsvBody, maxNodes = 48)
        if (pruned.nodes.isEmpty()) return null
        _zeroA11yDirectActive.value = true
        shellPrunedNodesByDisplay[displayId] = pruned.nodes
        shellExpandedElementsByDisplay[displayId] = buildRichElementsFromShellTsv(tsvBody, pruned.nodes, safeW, safeH)
        SolOsAccessibilityService.recordExternalPruneStats(pruned)

        val out = StringBuilder(pruned.compactChars + 112)
        out.append("d=").append(displayId)
            .append(" pkg=").append(pkg.ifBlank { "unknown" })
            .append(' ').append(safeW).append('x').append(safeH)
            .append(" (a11y direct · Rust prune ").append(pruned.rawNodes).append("->").append(pruned.keptNodes)
            .append(" -").append(pruned.savedPct).append('%')
            .append(' ').append(pruned.elapsedUs).append("us)")
        for (n in pruned.nodes) {
            out.append('\n')
                .append('[').append(n.index).append(']')
                .append(n.tag)
                .append('"').append(n.label).append('"')
            if (n.selected) out.append('*')
            out.append('@').append(n.cx).append(',').append(n.cy)
        }
        return out.toString()
    }

    private fun buildRichElementsFromShellTsv(
        tsvBody: String,
        prunedNodes: List<ai.sol.next.kernel.SolNativeKernel.PrunedUiNode>,
        widthPx: Int,
        heightPx: Int,
    ): List<ai.sol.next.core.agent.UiElement> {
        data class RawRow(
            val cls: String,
            val txt: String,
            val hint: String,
            val shortId: String,
            val clickable: Boolean,
            val editable: Boolean,
            val checkable: Boolean,
            val checked: Boolean,
            val scrollable: Boolean,
            val selected: Boolean,
            val cx: Int,
            val cy: Int,
            val areaPx: Int,
        )
        val rawRows = ArrayList<RawRow>(128)
        for (line in tsvBody.lineSequence()) {
            if (line.isBlank()) continue
            val p = line.split('\t')
            if (p.size < 16) continue
            if (p[11] != "1" || p[12] == "1") continue
            val cx = p[13].toIntOrNull() ?: continue
            val cy = p[14].toIntOrNull() ?: continue
            val area = p[15].toIntOrNull() ?: 0
            if (cx < 0 || cy < 0 || area <= 0) continue
            rawRows += RawRow(
                cls = p[0].substringAfterLast('.'),
                txt = p[1].trim(),
                hint = p[3].trim(),
                shortId = p[4].substringAfterLast('/').trim(),
                clickable = p[5] == "1",
                editable = p[6] == "1",
                checkable = p[7] == "1",
                checked = p[8] == "1",
                scrollable = p[9] == "1",
                selected = p[10] == "1",
                cx = cx.coerceIn(0, 999),
                cy = cy.coerceIn(0, 999),
                areaPx = area,
            )
        }
        val screenAreaPx = (widthPx.toLong() * heightPx.toLong()).coerceAtLeast(1L).toDouble()
        return prunedNodes.map { n ->
            val matched = rawRows.firstOrNull { r ->
                kotlin.math.abs(r.cx - n.cx) <= 8 && kotlin.math.abs(r.cy - n.cy) <= 8 &&
                    (r.shortId == n.resId || r.txt.startsWith(n.label.take(12)))
            } ?: rawRows.firstOrNull { r -> kotlin.math.abs(r.cx - n.cx) <= 12 && kotlin.math.abs(r.cy - n.cy) <= 12 }
            val areaNorm = if (matched != null) {
                ((matched.areaPx.toDouble() / screenAreaPx) * 1_000_000.0).coerceIn(400.0, 900_000.0)
            } else {
                3200.0
            }
            val aspect = when {
                matched?.scrollable == true -> 0.75
                n.tag == "I" -> 5.5
                n.tag in setOf("S0", "S1") -> 1.8
                else -> 2.6
            }
            val halfW = (kotlin.math.sqrt(areaNorm * aspect) * 0.5).roundToInt().coerceIn(18, 480)
            val halfH = (kotlin.math.sqrt(areaNorm / aspect) * 0.5).roundToInt().coerceIn(14, 460)
            val bounds = ai.sol.next.core.agent.UiBounds(
                left = (n.cx - halfW).coerceIn(0, 999),
                top = (n.cy - halfH).coerceIn(0, 999),
                right = (n.cx + halfW).coerceIn(0, 999),
                bottom = (n.cy + halfH).coerceIn(0, 999),
            )
            val clickable = matched?.clickable ?: (n.tag in setOf("C", "I", "S0", "S1"))
            val editable = matched?.editable ?: (n.tag == "I")
            val checkable = matched?.checkable ?: (n.tag in setOf("S0", "S1"))
            val checked = matched?.checked ?: (n.tag == "S1")
            val scrollable = matched?.scrollable ?: (n.tag == "R")
            val cls = matched?.cls.orEmpty()
            ai.sol.next.core.agent.UiElement(
                id = n.index,
                role = ai.sol.next.core.agent.UiSnapshot.inferRole(
                    className = cls,
                    clickable = clickable,
                    editable = editable,
                    checkable = checkable,
                    scrollable = scrollable,
                    label = n.label,
                    bounds = bounds,
                ),
                label = n.label,
                hint = matched?.hint.orEmpty().take(36),
                value = if (editable && matched != null && matched.txt != matched.hint) matched.txt.take(64) else "",
                resourceId = n.resId,
                className = cls,
                bounds = bounds,
                clickable = clickable,
                editable = editable,
                scrollable = scrollable,
                checkable = checkable,
                checked = checked,
                selected = n.selected,
            )
        }
    }

    private fun findShellPrunedNodeCenter(
        displayId: Int,
        query: String,
        width: Int,
        height: Int,
        vd: SolVirtualDisplay? = null,
    ): Pair<Int, Int>? {
        val clean = query.trim()
        if (clean.isEmpty()) return null
        val idxMatch = Regex("""^(?:#|\[)(\d+)\]?$""").matchEntire(clean)
        if (idxMatch != null) {
            val idx = idxMatch.groupValues[1].toIntOrNull()
            val cachedHit = idx?.let { id -> shellPrunedNodesByDisplay[displayId]?.firstOrNull { it.index == id } }
            if (cachedHit != null) return cachedHit.cx to cachedHit.cy
        }
        // Refresh fresh tree from UiAutomationConnection to avoid stale bounds
        readShellUiTreePruned(displayId, width, height, vd)
        val nodes = shellPrunedNodesByDisplay[displayId].orEmpty()
        if (nodes.isEmpty()) return null
        if (idxMatch != null) {
            val idx = idxMatch.groupValues[1].toIntOrNull()
            val hit = idx?.let { id -> nodes.firstOrNull { it.index == id } }
            if (hit != null) return hit.cx to hit.cy
        }
        val bare = clean.removePrefix("#")
        var bestNode: ai.sol.next.kernel.SolNativeKernel.PrunedUiNode? = null
        var bestScore = -1
        for (n in nodes) {
            val baseScore = when {
                n.label.equals(bare, ignoreCase = true) -> 120
                n.resId.equals(bare, ignoreCase = true) -> 115
                n.label.startsWith(bare, ignoreCase = true) -> 95
                n.label.contains(bare, ignoreCase = true) -> 78
                n.resId.contains(bare, ignoreCase = true) -> 68
                else -> {
                    val sim = ai.sol.next.kernel.SolNativeKernel.fuzzyScore(bare, n.label)
                    if (sim >= 0.72f) (sim * 80f).roundToInt() else -1
                }
            }
            if (baseScore > 0) {
                val clickBoost = if (n.tag in setOf("C", "I", "S1", "S0")) 20 else 0
                if (baseScore + clickBoost > bestScore) {
                    bestScore = baseScore + clickBoost
                    bestNode = n
                }
            }
        }
        return bestNode?.let { it.cx to it.cy }
    }

    /**
     * Route B+ Kernel `uclamp` + `top-app` Transient Compute Pulse:
     * When running with `uid=0` Root (KernelSU / Magisk), temporarily raises `uclamp.min` and moves
     * Sol Next + active background App PIDs into `top-app` during task execution, then zeroes immediately
     * when the task completes (< 1s) for zero idle power overhead. Gracefully no-ops on non-Root devices.
     */
    suspend fun pulseUclampBoost(active: Boolean): String = withContext(Dispatchers.IO) {
        val isRootShell = helperHub.connected.value && helperHub.status.value.helperUid == 0
        if (!isRootShell) {
            val checked = rootUclampAvailable ?: run {
                val ok = runCatching {
                    val p = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
                    val out = p.inputStream.bufferedReader().readText().trim()
                    p.waitFor(1_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                    out == "0"
                }.getOrDefault(false)
                rootUclampAvailable = ok
                ok
            }
            if (!checked) {
                _uclampStatus.value = "No root · ADPF 120Hz"
                return@withContext _uclampStatus.value
            }
        }
        val myPid = android.os.Process.myPid()
        val rawTopPkg = activeVirtualDisplay()?.topPackage().orEmpty().trim()
        val topPkg = rawTopPkg.takeIf { SAFE_PACKAGE_REGEX.matches(it) }.orEmpty()
        val cmd = if (active) {
            buildString {
                append("PIDS=\"$myPid\"; ")
                if (topPkg.isNotBlank()) {
                    append("TP=\$(pidof $topPkg 2>/dev/null); PIDS=\"\$PIDS \$TP\"; ")
                }
                append("for p in \$PIDS; do ")
                append("echo \$p > /dev/cpuctl/top-app/cgroup.procs 2>/dev/null || true; ")
                append("uclampset -p \$p -m 640 2>/dev/null || true; ")
                append("done")
            }
        } else {
            buildString {
                append("PIDS=\"$myPid\"; ")
                if (topPkg.isNotBlank()) {
                    append("TP=\$(pidof $topPkg 2>/dev/null); PIDS=\"\$PIDS \$TP\"; ")
                }
                append("for p in \$PIDS; do ")
                append("uclampset -p \$p -m 0 2>/dev/null || true; ")
                append("done")
            }
        }
        val ok = if (isRootShell) {
            helperHub.runShellCommand(cmd)?.first == 0
        } else {
            runCatching {
                val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
                p.waitFor(1_200L, java.util.concurrent.TimeUnit.MILLISECONDS) && p.exitValue() == 0
            }.getOrDefault(false)
        }
        _uclampStatus.value = when {
            active && ok -> "⚡ Root uclamp.min=640 pulsing"
            !active && ok -> "Root uclamp ready (idle reset to zero)"
            else -> "Root uclamp awaiting permission"
        }
        _uclampStatus.value
    }

    /**
     * Optimization #3A: Forces Android global transition/window/animator scales to `0` via ADB `uid=2000`,
     * eliminating 250-400ms system transition animation lag per page switch while backing up original scales
     * so disabling cleanly restores the user's exact animation settings.
     */
    suspend fun applyZeroAnimationMode(enabled: Boolean): String = withContext(Dispatchers.IO) {
        if (!helperHub.connected.value) {
            _zeroAnimationActive.value = false
            return@withContext if (enabled) {
                "✓ Preference on · takes effect automatically once the wireless debug assistant connects"
            } else {
                "✓ System zero-animation fast mode off (original phone animations kept)"
            }
        }
        if (enabled) {
            val before = helperHub.runShellCommand(
                "settings get global window_animation_scale; settings get global transition_animation_scale; settings get global animator_duration_scale",
            )?.second.orEmpty().lines().map(String::trim).filter(String::isNotEmpty)
            if (before.size >= 3) {
                settings.saveOriginalAnimationScalesOnce(before[0], before[1], before[2])
            }
            val res = helperHub.runShellCommand(
                "settings put global window_animation_scale 0 && settings put global transition_animation_scale 0 && settings put global animator_duration_scale 0",
            )
            val ok = res?.first == 0
            _zeroAnimationActive.value = ok
            if (ok) "⚡ Zero animation forced (window/transition/animator_scale=0 · instant page switches)" else "Failed to set zero animation: ${res?.second?.take(80)}"
        } else {
            val (w, t, a) = settings.getSavedAnimationScales()
            val res = helperHub.runShellCommand(
                "settings put global window_animation_scale $w && settings put global transition_animation_scale $t && settings put global animator_duration_scale $a",
            )
            _zeroAnimationActive.value = false
            if (res?.first == 0) "Restored original system animation scales ($w/$t/$a)" else "Failed to restore animation scales: ${res?.second?.take(80)}"
        }
    }

    suspend fun inspectAnimationScales(): String = withContext(Dispatchers.IO) {
        if (!helperHub.connected.value) return@withContext "Assistant not connected"
        val out = helperHub.runShellCommand(
            "settings get global window_animation_scale; settings get global transition_animation_scale; settings get global animator_duration_scale",
        )?.second.orEmpty().lines().map(String::trim).filter(String::isNotEmpty)
        if (out.size >= 3) {
            val allZero = out.take(3).all { it == "0" || it == "0.0" }
            _zeroAnimationActive.value = allZero
            "win=${out[0]} / trans=${out[1]} / anim=${out[2]}"
        } else {
            "Unknown"
        }
    }

    /**
     * Optimization #3B: Event-driven Accessibility state machine waiter — listens to
     * `TYPE_WINDOW_STATE_CHANGED` & `TYPE_WINDOW_CONTENT_CHANGED` directly instead of fixed `sleep()`.
     */
    private suspend fun awaitUiChangeEvent(targetDisplayId: Int, timeoutMs: Long): Boolean {
        if (SolOsAccessibilityService.instance == null) return false
        val ev = withTimeoutOrNull(timeoutMs.coerceIn(15L, 2_000L)) {
            SolOsAccessibilityService.uiEvents.first { it.displayId == targetDisplayId || it.displayId == -1 }
        }
        if (ev != null) {
            _eventDrivenWakes.value = _eventDrivenWakes.value + 1L
            return true
        }
        return false
    }

    /**
     * Optimization #4: Non-intrusive wakeup background UI tree prefetch (uses active VirtualDisplay or
     * Display 0 Rust-pruned tree; never spawns an empty black VirtualDisplay).
     */
    suspend fun prefetchUiTreeForWakeup(): String = withContext(Dispatchers.IO) {
        val a11y = SolOsAccessibilityService.instance
        val vd = activeVirtualDisplay()
        if (vd != null) {
            val dump = a11y?.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
            if (hasMeaningfulUiTree(dump)) return@withContext "mode=background_virtual_display\n$dump"
            val shellDump = readShellUiTreePruned(vd.displayId, vd.width, vd.height, vd)
            if (hasMeaningfulUiTree(shellDump)) return@withContext "mode=background_virtual_display\n$shellDump"
        }
        val mainDump = a11y?.dumpUiGraph()
        if (hasMeaningfulUiTree(mainDump)) return@withContext mainDump!!
        if (helperHub.connected.value) {
            val (rw, rh, _) = resolveVirtualDisplayMetrics()
            val directMain = readShellUiTreePruned(Display.DEFAULT_DISPLAY, rw, rh)
            if (hasMeaningfulUiTree(directMain)) return@withContext directMain!!
        }
        ""
    }

    /** Active independent off-screen VirtualDisplay ID on Zero-ADB HarmonyOS (`> 0`), or `DEFAULT_DISPLAY`. */
    private fun activeLocalBgDisplayId(): Int =
        localVirtualScreen?.activeIndependentDisplayId() ?: Display.DEFAULT_DISPLAY

    private suspend fun trySilentReconnectHelper(blockForResult: Boolean = false): Boolean {
        if (helperHub.connected.value) {
            consecutiveReconnectFailures = 0
            return true
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val backoffMultiplier = (consecutiveReconnectFailures + 1).coerceAtMost(3)
        val cooldownMs = 20_000L * backoffMultiplier
        if (now - lastReconnectAttemptMs < cooldownMs) return helperHub.connected.value
        if (!blockForResult) {
            // Never stall foreground actions (openApp/click/capture) waiting 4.5s for a dropped wireless ADB helper!
            if (!bgReconnectInFlight) {
                lastReconnectAttemptMs = now
                bgReconnectInFlight = true
                bgReconnectScope.launch {
                    try {
                        val ok = runCatching { withTimeoutOrNull(1_800L) { onReconnectHelper() } ?: false }.getOrDefault(false)
                        if (ok || helperHub.connected.value) consecutiveReconnectFailures = 0
                        else consecutiveReconnectFailures++
                    } finally {
                        bgReconnectInFlight = false
                    }
                }
            }
            return helperHub.connected.value
        }
        lastReconnectAttemptMs = now
        val ok = runCatching {
            withTimeoutOrNull(800L) { onReconnectHelper() } ?: false
        }.getOrDefault(false) || helperHub.connected.value
        if (ok) consecutiveReconnectFailures = 0 else consecutiveReconnectFailures++
        return ok
    }

    private suspend fun awaitAccessibilityReady(maxWaitMs: Long = 1_200L): SolOsAccessibilityService? {
        SolOsAccessibilityService.instance?.let { return it }
        val deadline = android.os.SystemClock.uptimeMillis() + maxWaitMs
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            delay(80L)
            SolOsAccessibilityService.instance?.let { return it }
        }
        return null
    }

    private fun shouldUseVirtualDisplay(): Boolean =
        settings.backgroundVirtualDisplay.value && helperHub.connected.value

    /**
     * Strictly clones the phone's real physical Display 0 dimensions & DPI 1:1 (ZERO downscaling,
     * ZERO rounding drift), querying the authoritative `uid=2000` `DisplayManagerGlobal.getDisplayInfo(0)`
     * first so resolution, DPI, and refresh rate match the native panel pixel-for-pixel across all
     * phones (including 2K/4K Xiaomi Ultra, Foldables, and high-DPI 640+ displays).
     */
    @Volatile private var cachedDisplayMetrics: Triple<Int, Int, Int>? = null
    @Volatile private var cachedDisplayMetricsAtMs: Long = 0L

    private fun resolveVirtualDisplayMetrics(): Triple<Int, Int, Int> {
        val now = android.os.SystemClock.uptimeMillis()
        cachedDisplayMetrics?.let { cached ->
            if (now - cachedDisplayMetricsAtMs < 30_000L) return cached
        }
        val shellSpec = runCatching { helperHub.currentShell()?.getDefaultDisplaySpec() }.getOrNull()
        if (shellSpec != null && shellSpec.size >= 3) {
            val sw = shellSpec[0]
            val sh = shellSpec[1]
            val sdpi = shellSpec[2]
            if (sw in 320..4096 && sh in 320..4096 && sdpi in 120..840) {
                return SolDisplayGeometry.computeOptimalVirtualDisplaySpec(sw, sh, sdpi).also {
                    cachedDisplayMetrics = it
                    cachedDisplayMetricsAtMs = now
                }
            }
        }
        val dm = app.getSystemService(DisplayManager::class.java)
        val main = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        if (main != null) {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            main.getRealMetrics(m)
            val rot = main.rotation
            val sideways = rot == android.view.Surface.ROTATION_90 || rot == android.view.Surface.ROTATION_270
            val mode = main.mode
            val rawW = if (m.widthPixels > 0) m.widthPixels else mode.physicalWidth
            val rawH = if (m.heightPixels > 0) m.heightPixels else mode.physicalHeight
            val naturalW = if (sideways) rawH else rawW
            val naturalH = if (sideways) rawW else rawH
            val realDpi = m.densityDpi
            if (naturalW in 320..4096 && naturalH in 320..4096 && realDpi in 120..840) {
                return SolDisplayGeometry.computeOptimalVirtualDisplaySpec(naturalW, naturalH, realDpi).also {
                    cachedDisplayMetrics = it
                    cachedDisplayMetricsAtMs = now
                }
            }
        }
        return SolDisplayGeometry.computeOptimalVirtualDisplaySpec(
            SolVirtualDisplay.DEFAULT_WIDTH,
            SolVirtualDisplay.DEFAULT_HEIGHT,
            SolVirtualDisplay.DEFAULT_DPI,
        )
    }

    /** Human-readable 1:1 native display spec for UI badges (e.g. `1080×2400 · 420dpi`). */
    fun activeVirtualDisplaySpec(): String {
        val vd = activeVirtualDisplay()
        return vd?.nativeSpecLabel ?: run {
            val (w, h, dpi) = resolveVirtualDisplayMetrics()
            "${w}×${h} · ${dpi}dpi"
        }
    }

    /** Native hardware buffer `(width, height)` for sizing direct GPU TextureView surfaces 1:1. */
    fun activeVirtualDisplayBufferSize(): Pair<Int, Int> {
        val vd = activeVirtualDisplay()
        if (vd != null) return vd.bufferWidth to vd.bufferHeight
        val (w, h, _) = resolveVirtualDisplayMetrics()
        return w to h
    }

    /** Ensures a live 1:1 [SolVirtualDisplay] exists matching Display 0's exact native resolution & DPI. */
    fun ensureVirtualDisplay(): SolVirtualDisplay? {
        if (!shouldUseVirtualDisplay()) return null
        // Fast-path short-circuit BEFORE cross-process Binder IPC when virtual display is already alive!
        val fastExisting = virtualDisplay
        if (fastExisting != null && fastExisting.isAlive()) {
            SolOsAccessibilityService.registerVirtualDisplayGeometry(fastExisting.displayId, fastExisting.width, fastExisting.height)
            return fastExisting
        }
        val shell = helperHub.currentShell() ?: return null
        synchronized(displayLock) {
            val (vdW, vdH, vdDpi) = resolveVirtualDisplayMetrics()
            val current = virtualDisplay
            if (current != null &&
                current.isAlive() &&
                current.bufferWidth == vdW &&
                current.bufferHeight == vdH &&
                current.dpi == vdDpi
            ) {
                SolOsAccessibilityService.registerVirtualDisplayGeometry(current.displayId, current.width, current.height)
                return current
            }
            if (current != null) {
                SolOsAccessibilityService.clearDisplayState(current.displayId)
                runCatching { current.destroy() }
                virtualDisplay = null
            }
            val dm = app.getSystemService(DisplayManager::class.java)
            val created = runCatching {
                SolVirtualDisplay(
                    shell = shell,
                    bufferWidth = vdW,
                    bufferHeight = vdH,
                    dpi = vdDpi,
                    displayManager = dm,
                )
            }.onFailure {
                Log.w(TAG, "Failed to create 1:1 SolVirtualDisplay (${vdW}x${vdH}@${vdDpi}dpi)", it)
            }.getOrNull() ?: return null

            invalidateTreeCache(clearSom = true)
            SolOsAccessibilityService.registerVirtualDisplayGeometry(created.displayId, created.width, created.height)
            virtualDisplay = created
            onVirtualFramesSource(created.liveFrames)
            val top = created.topPackage()
            SolDualMindTelemetry.global.setBackgroundDisplayActive(true, top)
            onVirtualStateChanged(true, top)
            return created
        }
    }

    fun activeVirtualDisplay(): SolVirtualDisplay? {
        val current = virtualDisplay ?: return null
        if (!current.isAlive() || !helperHub.connected.value) {
            releaseVirtualDisplay()
            return null
        }
        SolOsAccessibilityService.registerVirtualDisplayGeometry(current.displayId, current.width, current.height)
        return current
    }

    /**
     * Returns the live virtual display, lazily creating one via [ensureVirtualDisplay] whenever
     * `backgroundVirtualDisplay` is enabled and `bgHelper` is connected so tasks that don't start
     * with `openApp` still default to the Background Virtual Display. If the helper briefly dropped
     * mid-task, silently reconnects (rate-limited) and restores the 1:1 virtual display.
     */
    private suspend fun activeOrReconnectVirtualDisplay(): SolVirtualDisplay? {
        activeVirtualDisplay()?.let { return it }
        if (shouldUseVirtualDisplay()) {
            ensureVirtualDisplay()?.let { return it }
        }
        if (settings.backgroundVirtualDisplay.value && !helperHub.connected.value) {
            if (trySilentReconnectHelper()) {
                return ensureVirtualDisplay()
            }
        }
        return activeVirtualDisplay()
    }

    override fun consumeDisplaySwitchSignal(): String? = pendingDisplaySwitchNotice.getAndSet(null)

    fun releaseVirtualDisplay(stopLocalScreen: Boolean = false) {
        val old = synchronized(displayLock) {
            virtualDisplay.also { virtualDisplay = null }
        }
        // Immediately invalidate ALL stale Virtual Display element caches & A11y handles so
        // a mid-task disconnect can NEVER redirect stale coordinates/handles onto Sol Next's UI!
        old?.let { SolOsAccessibilityService.clearDisplayState(it.displayId) }
        shellPrunedNodesByDisplay.clear()
        shellExpandedElementsByDisplay.clear()
        invalidateTreeCache(clearSom = true)
        if (stopLocalScreen) {
            runCatching { old?.destroy() }
            runCatching { localVirtualScreen?.stop() }
            SolDualMindTelemetry.global.setBackgroundDisplayActive(false, "")
            onVirtualStateChanged(false, "")
            return
        }
        if (old != null) {
            val prevPkg = runCatching { old.topPackage() }.getOrDefault("").ifBlank { lastVirtualTopPkg }
            runCatching { old.destroy() }
            val localVs = localVirtualScreen
            if (localVs != null && localVs.hasLiveCapture()) {
                onVirtualFramesSource(localVs.liveFrames)
                val label = if (localVs.state.value.isTrueOffscreen) "Background independent screen" else "Local independent screen"
                SolDualMindTelemetry.global.setBackgroundDisplayActive(true, label)
                onVirtualStateChanged(true, label)
                return
            }
            handlesInvalidatedOnMain = true
            pendingDisplaySwitchNotice.set(
                "[DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen (previous background app=${prevPkg.ifBlank { "Unknown" }})," +
                    "All old on-screen element IDs and coordinates are cleared — please re-capture the main screen or reopen the target app first!",
            )
            onVirtualFramesSource(null)
            SolDualMindTelemetry.global.setBackgroundDisplayActive(false)
            onVirtualStateChanged(false, "")
            return
        }
        val localVs = localVirtualScreen
        if (localVs != null && localVs.hasLiveCapture()) {
            onVirtualFramesSource(localVs.liveFrames)
            val label = if (localVs.state.value.isTrueOffscreen) "Background independent screen" else "Local independent screen"
            SolDualMindTelemetry.global.setBackgroundDisplayActive(true, label)
            onVirtualStateChanged(true, label)
        }
    }

    fun setInteractivePreview(active: Boolean) {
        activeVirtualDisplay()?.setInteractive(active)
    }

    fun setVirtualPreviewHidden(hidden: Boolean) {
        activeVirtualDisplay()?.setPreviewVisible(!hidden)
    }

    private fun isOnMainLooper(): Boolean =
        android.os.Looper.myLooper() == android.os.Looper.getMainLooper()

    fun tapVirtualPhone(xNorm: Int, yNorm: Int): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectTapNorm(xNorm, yNorm) }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectTapNorm(xNorm, yNorm)
            refreshTopPackageAsync(vd)
            return ok
        }
        val a11y = SolOsAccessibilityService.instance ?: return false
        val localBgId = activeLocalBgDisplayId()
        bgReconnectScope.launch {
            runCatching { a11y.performTapNorm(xNorm, yNorm, localBgId) }
        }
        return true
    }

    /** Sub-pixel 1:1 fraction tap directly from expanded PiP with ZERO intermediate rounding and ZERO UI thread block. */
    fun tapVirtualPhoneFraction(xFrac: Float, yFrac: Float): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectTapFraction(xFrac, yFrac) }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectTapFraction(xFrac, yFrac)
            refreshTopPackageAsync(vd)
            return ok
        }
        return tapVirtualPhone(
            (xFrac.coerceIn(0f, 1f) * 999f).roundToInt(),
            (yFrac.coerceIn(0f, 1f) * 999f).roundToInt(),
        )
    }

    fun longPressVirtualPhoneFraction(xFrac: Float, yFrac: Float, durationMs: Long = 750L): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectLongPressFraction(xFrac, yFrac, durationMs) }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectLongPressFraction(xFrac, yFrac, durationMs)
            refreshTopPackageAsync(vd)
            return ok
        }
        val a11y = SolOsAccessibilityService.instance ?: return false
        val localBgId = activeLocalBgDisplayId()
        val nx = (xFrac.coerceIn(0f, 1f) * 999f).roundToInt()
        val ny = (yFrac.coerceIn(0f, 1f) * 999f).roundToInt()
        bgReconnectScope.launch {
            runCatching { a11y.performLongPressNorm(nx, ny, durationMs, localBgId) }
        }
        return true
    }

    fun dragVirtualPhoneFraction(
        x1Frac: Float,
        y1Frac: Float,
        x2Frac: Float,
        y2Frac: Float,
        holdMs: Long = 0L,
        moveMs: Long = 420L,
        settleMs: Long = 120L,
    ): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectDragFraction(x1Frac, y1Frac, x2Frac, y2Frac, holdMs, moveMs, settleMs) }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectDragFraction(x1Frac, y1Frac, x2Frac, y2Frac, holdMs, moveMs, settleMs)
            refreshTopPackageAsync(vd)
            return ok
        }
        val a11y = SolOsAccessibilityService.instance ?: return false
        val localBgId = activeLocalBgDisplayId()
        val x1 = (x1Frac.coerceIn(0f, 1f) * 999f).roundToInt()
        val y1 = (y1Frac.coerceIn(0f, 1f) * 999f).roundToInt()
        val x2 = (x2Frac.coerceIn(0f, 1f) * 999f).roundToInt()
        val y2 = (y2Frac.coerceIn(0f, 1f) * 999f).roundToInt()
        bgReconnectScope.launch {
            runCatching { a11y.performDragNorm(x1, y1, x2, y2, holdMs, moveMs, settleMs, localBgId) }
        }
        return true
    }

    fun swipeVirtualPhone(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 320L): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectSwipeNorm(x1, y1, x2, y2, durationMs) }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectSwipeNorm(x1, y1, x2, y2, durationMs)
            refreshTopPackageAsync(vd)
            return ok
        }
        val a11y = SolOsAccessibilityService.instance ?: return false
        val localBgId = activeLocalBgDisplayId()
        bgReconnectScope.launch {
            runCatching { a11y.performSwipeNorm(x1, y1, x2, y2, durationMs, localBgId) }
        }
        return true
    }

    /** Sub-pixel 1:1 fraction swipe directly from expanded PiP with ZERO intermediate rounding and ZERO UI thread block. */
    fun swipeVirtualPhoneFraction(
        x1Frac: Float,
        y1Frac: Float,
        x2Frac: Float,
        y2Frac: Float,
        durationMs: Long = 320L,
    ): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectSwipeFraction(x1Frac, y1Frac, x2Frac, y2Frac, durationMs) }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectSwipeFraction(x1Frac, y1Frac, x2Frac, y2Frac, durationMs)
            refreshTopPackageAsync(vd)
            return ok
        }
        return swipeVirtualPhone(
            (x1Frac.coerceIn(0f, 1f) * 999f).roundToInt(),
            (y1Frac.coerceIn(0f, 1f) * 999f).roundToInt(),
            (x2Frac.coerceIn(0f, 1f) * 999f).roundToInt(),
            (y2Frac.coerceIn(0f, 1f) * 999f).roundToInt(),
            durationMs,
        )
    }

    private val _virtualDirectGpuActive = MutableStateFlow(false)
    val virtualDirectGpuActive: StateFlow<Boolean> = _virtualDirectGpuActive.asStateFlow()

    /** Cached Set-of-Mark visual element map (`#V1..#V28`) from the most recent `os_see_screen`, tagged by displayId. */
    private val cachedSomElements = ConcurrentHashMap<Int, SomElement>()
    @Volatile
    private var cachedSomDisplayId: Int = -1
    private val pendingDisplaySwitchNotice = java.util.concurrent.atomic.AtomicReference<String?>(null)
    @Volatile
    private var handlesInvalidatedOnMain: Boolean = false
    @Volatile
    private var lastVirtualTopPkg: String = ""

    fun attachVirtualDirectSurface(surface: Surface): Boolean {
        val vd = activeVirtualDisplay() ?: return false
        val ok = vd.attachDirectSurface(surface)
        _virtualDirectGpuActive.value = ok
        return ok
    }

    fun detachVirtualDirectSurface(surface: Surface? = null) {
        activeVirtualDisplay()?.detachDirectSurface(surface)
        _virtualDirectGpuActive.value = false
    }

    fun backVirtualPhone(): Boolean {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            invalidateTreeCache()
            if (isOnMainLooper()) {
                bgReconnectScope.launch {
                    runCatching { vd.injectBack() }
                    refreshTopPackageAsync(vd)
                }
                return true
            }
            val ok = vd.injectBack()
            refreshTopPackageAsync(vd)
            return ok
        }
        val a11y = SolOsAccessibilityService.instance ?: return false
        return a11y.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
    }

    fun bringVirtualPhoneToFront(): Boolean {
        val vd = activeVirtualDisplay() ?: return false
        val ok = vd.moveToMainScreen()
        if (ok) {
            invalidateTreeCache()
            refreshTopPackageAsync(vd)
        }
        return ok
    }

    fun refreshVirtualDisplayFrame() {
        activeVirtualDisplay()?.requestImmediateFrame()
    }

    /**
     * Pulls up the Background Independent Virtual Display strictly OFFSCREEN for Task Mode (`任务模式`),
     * NEVER kicking the user off Display 0 and NEVER creating a broken zero-frame placeholder display
     * when neither Wireless ADB nor MediaProjection is active.
     */
    suspend fun ensureTaskVirtualDisplaySilent(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (helperHub.connected.value) {
            val vd = ensureVirtualDisplay()
            if (vd != null) {
                vd.setInteractive(true)
                val top = vd.topPackage().ifBlank { "Background virtual display" }
                onVirtualStateChanged(true, top)
                SolDualMindTelemetry.global.setBackgroundDisplayActive(true, top)
                return@withContext true to "Background independent virtual display #${vd.displayId} ready — task will run independently on the virtual display"
            }
        }
        val localVs = localVirtualScreen
        if (localVs != null && localVs.hasLiveCapture()) {
            onVirtualFramesSource(localVs.liveFrames)
            onVirtualStateChanged(true, "Background independent virtual display")
            SolDualMindTelemetry.global.setBackgroundDisplayActive(true, "Background independent virtual display")
            return@withContext true to "No-ADB background independent virtual display ready"
        }
        false to "Task mode on · connect wireless debugging to unlock a 100% background independent virtual display"
    }

    suspend fun testVirtualDisplay(): String = withContext(Dispatchers.IO) {
        if (helperHub.connected.value) {
            val vd = ensureVirtualDisplay() ?: return@withContext "Failed to create the background virtual display — please retry."
            vd.setInteractive(true)
            val launched = vd.startUri(Settings.ACTION_SETTINGS, null) || vd.startApp("com.android.settings")
            delay(350L)
            val top = vd.topPackage().ifBlank { "com.android.settings" }
            onVirtualStateChanged(true, top)
            SolDualMindTelemetry.global.setBackgroundDisplayActive(true, top)
            return@withContext if (launched) {
                "Background virtual display #${vd.displayId} activated (${vd.width}×${vd.height}), running \"Settings\" in the background — main screen undisturbed."
            } else {
                "Background virtual display #${vd.displayId} created, but launching the test page returned an error."
            }
        }
        val localVs = localVirtualScreen
        if (localVs != null) {
            if (!localVs.hasLiveCapture()) {
                localVs.startHeadlessIndependentDisplay()
            }
            if (localVs.hasLiveCapture()) {
                onVirtualFramesSource(localVs.liveFrames)
            }
            val ch = localVs.launchIntentInBackground(Intent(Settings.ACTION_SETTINGS), preferFreeform = true)
            onVirtualStateChanged(true, "com.android.settings")
            SolDualMindTelemetry.global.setBackgroundDisplayActive(true, "com.android.settings")
            return@withContext when (ch) {
                SolLocalVirtualScreen.LaunchChannel.INDEPENDENT_OFFSCREEN ->
                    "🟢 HarmonyOS no-ADB background independent virtual display #${localVs.activeIndependentDisplayId()} activated, running \"Settings\" in the background — main screen undisturbed!"
                SolLocalVirtualScreen.LaunchChannel.HARMONY_MINI_FREEFORM ->
                    "🟡 HarmonyOS no-ADB freeform window launched \"Settings\" (for a 100% hidden background screen, tap \"No-pairing-code 5555\" to upgrade to uid=2000)"
                SolLocalVirtualScreen.LaunchChannel.MAIN_DISPLAY_FALLBACK ->
                    "Launched \"Settings\" (this ROM limits no-ADB cross-screen — tap \"No-pairing-code 5555\" to unlock a 100% background independent screen)"
            }
        }
        "Background phone assistant not connected yet — please enable wireless debugging or the no-ADB local virtual display first."
    }

    // -------------------------------------------------------------------------
    // OsDriverPort implementation
    // -------------------------------------------------------------------------

    override fun isConnected(): Boolean =
        helperHub.connected.value ||
            SolOsAccessibilityService.instance != null ||
            localVirtualScreen?.isActive() == true

    override fun isBackgroundDisplayActive(): Boolean =
        activeVirtualDisplay() != null || localVirtualScreen?.isActive() == true

    override fun isZeroAnimationActive(): Boolean =
        _zeroAnimationActive.value

    override fun currentFrameSignature(): String =
        activeVirtualDisplay()?.currentFrameSignature()
            ?.takeIf { it.isNotEmpty() }
            ?: localVirtualScreen?.currentFrameSignature().orEmpty()

    override fun supportsOcrCoordinateClick(): Boolean = true

    override fun currentForegroundPackage(): String {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            val top = vd.topPackage()
            if (top.isNotBlank()) {
                onVirtualStateChanged(true, top)
                return top
            }
        }
        val localBgId = activeLocalBgDisplayId()
        if (localBgId > Display.DEFAULT_DISPLAY) {
            val bgPkg = SolOsAccessibilityService.instance?.rootOnDisplay(localBgId)?.packageName?.toString()
            if (!bgPkg.isNullOrBlank()) return bgPkg
        }
        return SolOsAccessibilityService.instance?.foregroundPackageOnDefaultDisplay()
            ?: SolOsAccessibilityService.foregroundPkg.value
    }

    override suspend fun awaitForegroundChange(timeoutMs: Long) {
        val displayId = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
        if (SolOsAccessibilityService.instance != null) {
            val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs.coerceIn(50L, 1_500L)
            val ownPkg = app.packageName
            while (true) {
                val remaining = deadline - android.os.SystemClock.uptimeMillis()
                if (remaining <= 0L) break
                val ev = withTimeoutOrNull(remaining) {
                    SolOsAccessibilityService.uiEvents.first {
                        (it.displayId == displayId || it.displayId == -1) &&
                            it.pkg != "com.android.systemui" &&
                            (it.pkg != ownPkg || it.eventType == android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                    }
                } ?: break
                val curFg = currentForegroundPackage()
                if (curFg.isNotBlank() && curFg != ownPkg && curFg != "com.android.systemui") {
                    delay(45L) // Let window hierarchy finish first layout pass
                    break
                }
                if (ev.pkg == ownPkg) continue
            }
        } else {
            delay(timeoutMs)
        }
    }

    override suspend fun tryDirectSystemApi(userIntent: String): DirectSystemApiOutcome? =
        systemApi.tryDirectResolve(userIntent)

    override suspend fun systemApi(op: String, domain: String, value: Int?): String =
        when (op.trim().lowercase()) {
            "control" -> systemApi.control(domain, value)
            else -> systemApi.query(domain.split(',', '+', ' ', '、').filter { it.isNotBlank() })
        }

    override suspend fun runSystemShell(command: String): String = withContext(Dispatchers.IO) {
        val clean = command.trim()
        if (clean.isEmpty()) return@withContext "Failed: system command cannot be empty"
        if (!isSafeReadOnlyShellCommand(clean)) {
            return@withContext "Failed: security policy blocked this shell command (only safe read-only system queries allowed; modifications or destructive commands are refused)"
        }
        var res = helperHub.runShellCommand(clean)
        if (res == null && trySilentReconnectHelper(blockForResult = true)) {
            res = helperHub.runShellCommand(clean)
        }
        if (res == null) {
            return@withContext "Failed: system background assistant is not connected"
        }
        if (res.first == 0) {
            if (res.second.isBlank()) "System query succeeded: $clean" else res.second.take(1_600)
        } else {
            "Failed (exit=${res.first}): ${res.second.take(400)}"
        }
    }

    override suspend fun awaitSettledAndReadScreen(previousSignature: String, maxWaitMs: Long): String =
        withContext(Dispatchers.IO) {
            val vd = activeVirtualDisplay()
            val zeroAnim = _zeroAnimationActive.value
            if (vd != null) {
                // Avoid double-waiting after openApp/openDeepLink when a fresh post-launch tree is already settled!
                val nowUptime = android.os.SystemClock.uptimeMillis()
                val curSig = vd.currentFrameSignature()
                val hit = cachedTree
                if (hit != null && hit.displayId == vd.displayId &&
                    (nowUptime - hit.capturedAtMs) <= 120L &&
                    hasMeaningfulUiTree(hit.summary) &&
                    (previousSignature.isEmpty() || curSig.isEmpty() || curSig != previousSignature)
                ) {
                    return@withContext hit.summary
                }
                val a11y = SolOsAccessibilityService.instance
                if (a11y != null) {
                    // Optimization #3B: Event-driven Accessibility state machine (zero blind sleep!).
                    // Wakes the exact millisecond TYPE_WINDOW_STATE_CHANGED / TYPE_WINDOW_CONTENT_CHANGED fires.
                    val capMs = maxWaitMs.coerceIn(40L, if (zeroAnim) 120L else 240L)
                    val burstDrainMs = if (zeroAnim) 16L else 24L
                    val deadline = android.os.SystemClock.uptimeMillis() + capMs
                    val wokeFirst = awaitUiChangeEvent(vd.displayId, minOf(capMs, if (zeroAnim) 75L else 120L))
                    if (wokeFirst) {
                        awaitUiChangeEvent(vd.displayId, burstDrainMs)
                    }
                    var bestDump = a11y.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
                    if (!wokeFirst && !hasMeaningfulUiTree(bestDump)) {
                        val rem = deadline - android.os.SystemClock.uptimeMillis()
                        if (rem > 15L && awaitUiChangeEvent(vd.displayId, rem)) {
                            val next = a11y.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
                            if (hasMeaningfulUiTree(next)) bestDump = next
                        }
                    }
                    if (hasMeaningfulUiTree(bestDump)) {
                        val result = "mode=background_virtual_display\n$bestDump"
                        cachedTree = CachedTreeEntry(vd.displayId, vd.currentFrameSignature(), android.os.SystemClock.uptimeMillis(), result)
                        refreshTopPackageAsync(vd)
                        return@withContext result
                    }
                }
                vd.requestImmediateFrame()
                // Tesla FSD 16×9 BEV Spatial-Temporal Occupancy Convergence (< 0.25 ms zero-copy RGBA8888):
                // Immediately exits when BEV motion flux drops below 0.055; triggers splash-ad reflex on modal emergence!
                val bevDeadline = android.os.SystemClock.uptimeMillis() + if (zeroAnim) minOf(maxWaitMs, 130L) else maxWaitMs
                var bevSettled = false
                while (android.os.SystemClock.uptimeMillis() < bevDeadline) {
                    val liveBmp = vd.peekLivePreviewImmutable()
                    if (liveBmp != null) {
                        val bev = ai.sol.next.kernel.SolNativeKernel.analyzeBevOccupancy(liveBmp)
                        if (bev.modalEmergence >= 0.68f) {
                            runCatching { dismissTransientSplashPopups(vd) }
                        }
                        if (bev.settled) {
                            bevSettled = true
                            break
                        }
                        delay(bev.recommendedWaitMs.coerceIn(24L, 75L))
                    } else {
                        break
                    }
                }
                if (!bevSettled) {
                    vd.awaitFrameSettled(previousSignature = previousSignature, maxWaitMs = if (zeroAnim) minOf(maxWaitMs, 90L) else minOf(maxWaitMs, 140L))
                }
                return@withContext readVirtualDisplaySummarySuspend(vd)
            }
            val a11y = SolOsAccessibilityService.instance ?: return@withContext "OS driver not connected"
            val localBgId = activeLocalBgDisplayId()
            val recentLaunch = (android.os.SystemClock.uptimeMillis() - lastActivityLaunchUptimeMs) <= 1_500L
            val maxCap = when {
                recentLaunch -> maxOf(maxWaitMs, 650L).coerceAtMost(900L)
                zeroAnim -> 180L
                else -> 450L
            }
            val cap = maxWaitMs.coerceIn(45L, maxCap)
            val deadline = android.os.SystemClock.uptimeMillis() + cap
            awaitUiChangeEvent(localBgId, minOf(cap, if (zeroAnim) 95L else 220L))
            if (localBgId > Display.DEFAULT_DISPLAY) {
                val st = localVirtualScreen?.state?.value
                val bgDump = a11y.dumpUiGraphForDisplay(localBgId, st?.width ?: 720, st?.height ?: 1600)
                if (hasMeaningfulUiTree(bgDump)) return@withContext "mode=harmony_offscreen_virtual_display\n$bgDump"
            }
            var dump = a11y.dumpUiGraph()
            while (android.os.SystemClock.uptimeMillis() < deadline &&
                (!hasMeaningfulUiTree(dump) || dump.contains("pkg=com.android.systemui") || dump == "No active window")
            ) {
                val rem = (deadline - android.os.SystemClock.uptimeMillis()).coerceAtMost(180L)
                if (rem <= 20L) break
                awaitUiChangeEvent(localBgId, rem)
                val next = a11y.dumpUiGraph()
                if (hasMeaningfulUiTree(next) && !next.contains("pkg=com.android.systemui")) {
                    dump = next
                    break
                }
            }
            dump
        }

    override suspend fun scrollFindClick(query: String, maxScrolls: Int): String = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext "Not found: keyword is empty"
        val tries = maxScrolls.coerceIn(1, 8)
        val vd = activeOrReconnectVirtualDisplay()
        val targetDisplayId = vd?.displayId ?: activeLocalBgDisplayId()
        for (attempt in 0..tries) {
            val res = clickText(clean)
            if (!res.startsWith("Not found") && !res.startsWith("Background virtual display not found") && !res.startsWith("OS driver not connected")) {
                return@withContext if (attempt == 0) res else "Auto-scrolled $attempt times and hit directly: $res"
            }
            if (attempt < tries) {
                invalidateTreeCache()
                val a11y = SolOsAccessibilityService.instance
                val beforeFp = a11y?.captureLiveStateFingerprint(targetDisplayId).orEmpty()
                val beforeFrame = vd?.currentFrameSignature().orEmpty()
                val scrolledNative = a11y?.performGroundedScrollOnDisplay(targetDisplayId, "down") == true ||
                    (vd?.performNodeAction(null, SolShellUiTree.ACTION_SCROLL_FORWARD) == 1)
                val settleCap = if (_zeroAnimationActive.value) 110L else 200L
                if (scrolledNative) {
                    awaitUiChangeEvent(targetDisplayId, settleCap)
                }
                val afterNativeFp = a11y?.captureLiveStateFingerprint(targetDisplayId).orEmpty()
                val afterNativeFrame = vd?.currentFrameSignature().orEmpty()
                val nativeMoved = scrolledNative && (
                    (beforeFp.isNotEmpty() && afterNativeFp != beforeFp) ||
                        (beforeFrame.isNotEmpty() && afterNativeFrame != beforeFrame)
                    )
                if (!nativeMoved) {
                    performControlledScrollDrag("down")
                    if (!awaitUiChangeEvent(targetDisplayId, settleCap)) {
                        delay(if (_zeroAnimationActive.value) 40L else 70L)
                    }
                    val postDragFp = a11y?.captureLiveStateFingerprint(targetDisplayId).orEmpty()
                    val postDragFrame = vd?.currentFrameSignature().orEmpty()
                    val dragMoved = (beforeFp.isNotEmpty() && postDragFp != beforeFp) ||
                        (beforeFrame.isNotEmpty() && ai.sol.next.core.graph.SolActionContractVerifier.dHashHammingDistance(beforeFrame, postDragFrame) >= 2) ||
                        (beforeFp.isEmpty() && beforeFrame.isEmpty())
                    if (!dragMoved) {
                        return@withContext "Reached the bottom of the list — no control containing \"$clean\" found (scrolled ${attempt + 1} times)"
                    }
                }
            }
        }
        "No control containing \"$clean\" found (auto-scrolled locally $tries times)"
    }

    override suspend fun waitForText(text: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext "Wait keyword is empty"
        val cap = timeoutMs.coerceIn(200L, 4_000L)
        val initial = readUiGraphSummarySuspend()
        if (initial.contains(clean, ignoreCase = true)) {
            return@withContext "Found \"$clean\"\n[Screen]\n${initial.take(900)}"
        }
        val vd = activeOrReconnectVirtualDisplay()
        val targetDisplayId = vd?.displayId ?: activeLocalBgDisplayId()
        val deadline = android.os.SystemClock.uptimeMillis() + cap
        val hasA11y = SolOsAccessibilityService.instance != null
        while (true) {
            val remaining = deadline - android.os.SystemClock.uptimeMillis()
            if (remaining <= 0L) break
            if (hasA11y) {
                val woke = awaitUiChangeEvent(targetDisplayId, remaining.coerceAtMost(350L))
                val dump = readUiGraphSummarySuspend()
                if (dump.contains(clean, ignoreCase = true)) {
                    return@withContext "⚡ Event-driven instant hit on \"$clean\"\n[Screen]\n${dump.take(900)}"
                }
                if (!woke && android.os.SystemClock.uptimeMillis() >= deadline) break
            } else {
                delay(minOf(60L, remaining))
                val dump = readUiGraphSummarySuspend()
                if (dump.contains(clean, ignoreCase = true)) {
                    return@withContext "Found \"$clean\"\n[Screen]\n${dump.take(900)}"
                }
            }
        }
        "Timed out waiting for \"$clean\" (${cap}ms)"
    }

    override fun capabilitySummary(): String {
        val shellOk = if (helperHub.connected.value) "uid2000=ON" else "uid2000=OFF"
        val a11yOk = if (SolOsAccessibilityService.instance != null) "a11y=ON" else "a11y=OFF"
        val bgOk = when {
            activeVirtualDisplay() != null -> "bgScreen=ACTIVE"
            shouldUseVirtualDisplay() -> "bgScreen=READY"
            activeLocalBgDisplayId() > Display.DEFAULT_DISPLAY -> "bgScreen=HARMONY_OFFSCREEN#${activeLocalBgDisplayId()}"
            localVirtualScreen?.hasLiveCapture() == true -> "bgScreen=LOCAL_PROJECTION"
            localVirtualScreen?.isActive() == true -> "bgScreen=LOCAL_SANDBOX"
            else -> "bgScreen=MAIN"
        }
        val rom = ai.sol.next.os.SolRomAdapter.detect()
        return "$shellOk, $a11yOk, $bgOk, rom=${rom.family.name}, fg=${currentForegroundPackage().ifBlank { "unknown" }}"
    }

    private fun currentScreenBucket(): String {
        val vd = activeVirtualDisplay()
        if (vd != null) return foldableTracker.bucketKeyFor(vd.width, vd.height, vd.displayId)
        val localBgId = activeLocalBgDisplayId()
        if (localBgId > Display.DEFAULT_DISPLAY) {
            val st = localVirtualScreen?.state?.value
            return foldableTracker.bucketKeyFor(st?.width ?: 720, st?.height ?: 1600, localBgId)
        }
        val dm = app.resources.displayMetrics
        return foldableTracker.bucketKeyFor(dm.widthPixels, dm.heightPixels, Display.DEFAULT_DISPLAY)
    }

    override fun currentFoldableScreenBucket(): String = currentScreenBucket()

    override fun readActivityAndHierarchyHash(): Triple<String, String, String> {
        val dispId = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
        SolOsAccessibilityService.instance?.readActivityAndHierarchyHash(dispId)?.let { (pkg, act, hash) ->
            if (hash.isNotEmpty()) return Triple(pkg, act, hash)
        }
        val pkg = currentForegroundPackage()
        val act = SolOsAccessibilityService.foregroundActivity.value
        val summary = cachedTree?.summary.orEmpty()
        val hash = if (summary.isNotBlank()) {
            ai.sol.next.core.rsi.RsiSkillCompiler.computeViewHierarchyHash(pkg, act, summary.lines().take(48))
        } else ""
        return Triple(pkg, act, hash)
    }

    override suspend fun clickByResourceIdOrTopology(resourceId: String, relativeTopology: String): Boolean =
        withContext(Dispatchers.IO) {
            invalidateTreeCache()
            val dispId = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
            SolOsAccessibilityService.instance?.performClickByResourceIdOrTopology(dispId, resourceId, relativeTopology) == true
        }

    override fun negativeSampleSummary(): String = negativeStore.summaryLine()

    private suspend fun captureLiveBitmapForPerception(preferFullResolution: Boolean = false): Pair<Bitmap, Boolean>? {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            if (preferFullResolution) {
                val full = vd.latestFullBitmapCopy()
                if (full != null) return full to true
            }
            val preview = vd.peekLivePreviewImmutable()
            if (preview != null) return preview to false
            val full = vd.latestFullBitmapCopy()
            if (full != null) return full to true
        }
        localVirtualScreen?.peekLatestFrameCopy()?.let { return it to true }
        SolOsAccessibilityService.instance?.captureRawBitmap()?.let { return it to true }
        return null
    }

    private suspend fun buildVisualBoxesForBitmap(
        bmp: Bitmap,
        highRes: Boolean = false,
    ): Triple<List<ai.sol.next.core.graph.SolHybridPerceptionFusion.VisualBox>, String, Long> {
        // 1. Optional fast OmniParser-v2.0 (skip JPEG encode completely when no OmniParser endpoint is configured!)
        val mesh = meshProvider()
        if (mesh != null && mesh.hasOmniParserEndpoint()) {
            val b64Pair = runCatching { SolVisionEngine.encodeCompactImageBase64(bmp, quality = 74) }.getOrNull()
            if (b64Pair != null) {
                val omni = withTimeoutOrNull(480L) {
                    runCatching { mesh.parseUiWithOmniParser(b64Pair.first, maxElements = 56) }.getOrNull()
                }
                if (omni != null && omni.ok && omni.elements.isNotEmpty()) {
                    val boxes = omni.elements.mapIndexed { idx, el ->
                        val id = if (el.id > 0) el.id else (idx + 1)
                        ai.sol.next.core.graph.SolHybridPerceptionFusion.VisualBox(
                            id = id,
                            kind = el.kind.ifBlank { "ui" },
                            role = el.role,
                            text = el.text,
                            xNorm = el.cx.coerceIn(0, 999),
                            yNorm = el.cy.coerceIn(0, 999),
                            conf = el.conf,
                        )
                    }
                    cachedSomElements.clear()
                    cachedSomDisplayId = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
                    boxes.forEach { b ->
                        cachedSomElements[b.id] = SomElement(
                            id = b.id,
                            label = b.text.ifBlank { b.role.ifBlank { b.kind } }.take(32),
                            xNorm = b.xNorm,
                            yNorm = b.yNorm,
                        )
                    }
                    return Triple(boxes, omni.engine.ifBlank { "OmniParser-v2.0" }, omni.latencyMs)
                }
            }
        }
        // 2. 100% Standalone Built-in Device Path: fast 960p inline OCR (~120ms) or 1600p explicit reground!
        val ocrMaxSide = if (highRes) 1600 else 960
        val ocrRes = withTimeoutOrNull(if (highRes) 750L else 420L) { SolVisionEngine.analyzeOcrBoxes(bmp, maxSide = ocrMaxSide) }
            ?: return Triple(emptyList(), "Local-${ocrMaxSide}p-SoM", 0L)
        val (ocrBoxes, ocrMs) = ocrRes
        val boxes = ocrBoxes.take(40).mapIndexed { idx, b ->
            ai.sol.next.core.graph.SolHybridPerceptionFusion.VisualBox(
                id = idx + 1,
                kind = "ocr",
                role = "text",
                text = b.text,
                xNorm = b.xNorm.coerceIn(0, 999),
                yNorm = b.yNorm.coerceIn(0, 999),
                conf = 0.90,
            )
        }
        if (boxes.isNotEmpty()) {
            cachedSomElements.clear()
            cachedSomDisplayId = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
            boxes.forEach { b ->
                cachedSomElements[b.id] = SomElement(
                    id = b.id,
                    label = b.text.take(32),
                    xNorm = b.xNorm,
                    yNorm = b.yNorm,
                )
            }
        }
        return Triple(boxes, "Local-1600p-SoM", ocrMs)
    }

    private suspend fun fuseSparseTreeIfNeeded(treeSummary: String, pkg: String): String {
        if (!ai.sol.next.core.graph.SolHybridPerceptionFusion.isSparseOrCanvasTree(treeSummary, pkg)) {
            return treeSummary
        }
        val cap = captureLiveBitmapForPerception() ?: return treeSummary
        val (bmp, shouldRecycle) = cap
        return try {
            val (boxes, engine, ms) = buildVisualBoxesForBitmap(bmp)
            if (boxes.isEmpty()) treeSummary
            else ai.sol.next.core.graph.SolHybridPerceptionFusion.fuseTreeWithVisualBoxes(
                treeSummary = treeSummary,
                visualBoxes = boxes,
                engineTag = engine,
                latencyMs = ms,
            )
        } finally {
            if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
        }
    }

    override fun readUiGraphSummary(): String {
        // Guard against Main-looper runBlocking deadlocks: if called synchronously on Main thread,
        // return fast in-memory Accessibility tree directly without blocking on OCR/Binder!
        if (isOnMainLooper()) {
            val vd = activeVirtualDisplay()
            if (vd != null) {
                val hit = cachedTree
                if (hit != null && hit.displayId == vd.displayId) return hit.summary
                val a11yDump = SolOsAccessibilityService.instance?.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
                if (!a11yDump.isNullOrBlank()) return "mode=background_virtual_display\n$a11yDump"
                return "mode=background_virtual_display display=${vd.displayId} screen=${vd.width}x${vd.height}"
            }
            return SolOsAccessibilityService.instance?.dumpUiGraph() ?: "OS driver not connected"
        }
        return runCatching {
            runBlocking(Dispatchers.IO) { readUiGraphSummarySuspend() }
        }.getOrElse { SolOsAccessibilityService.instance?.dumpUiGraph() ?: "OS driver not connected" }
    }

    private suspend fun readUiGraphSummarySuspend(): String {
        // Never spawn an empty black VirtualDisplay just to read the screen; only use an already-active display!
        val vd = activeVirtualDisplay()
        if (vd != null) {
            val sig = vd.currentFrameSignature()
            val now = android.os.SystemClock.uptimeMillis()
            val hit = cachedTree
            if (hit != null && hit.displayId == vd.displayId &&
                sig.isNotEmpty() && hit.frameSig == sig && (now - hit.capturedAtMs) <= 350L
            ) {
                return hit.summary
            }
            refreshTopPackageAsync(vd)
            val top = vd.topPackage()
            val a11yDump = SolOsAccessibilityService.instance?.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
            if (hasMeaningfulUiTree(a11yDump)) {
                val base = "mode=background_virtual_display\n$a11yDump"
                val fused = withTimeoutOrNull(850L) { fuseSparseTreeIfNeeded(base, top) } ?: base
                cachedTree = CachedTreeEntry(vd.displayId, sig, now, fused)
                return fused
            }
            val shellDirectTree = readShellUiTreePruned(vd.displayId, vd.width, vd.height, vd)
            if (hasMeaningfulUiTree(shellDirectTree)) {
                val base = "mode=background_virtual_display\n$shellDirectTree"
                val fused = withTimeoutOrNull(850L) { fuseSparseTreeIfNeeded(base, top) } ?: base
                cachedTree = CachedTreeEntry(vd.displayId, sig, now, fused)
                return fused
            }
            val ocrSummary = withTimeoutOrNull(900L) { readVirtualDisplayOcrBoxesSummary(vd, top) }
            if (!ocrSummary.isNullOrBlank()) {
                cachedTree = CachedTreeEntry(vd.displayId, sig, now, ocrSummary)
                return ocrSummary
            }
            if (!a11yDump.isNullOrBlank()) {
                return "mode=background_virtual_display\n$a11yDump"
            }
            return "mode=background_virtual_display display=${vd.displayId} foreground=$top screen=${vd.width}x${vd.height}\n(No text tree parsed — call os_see_screen to see the visual screen)"
        }
        val localBgId = activeLocalBgDisplayId()
        if (localBgId > Display.DEFAULT_DISPLAY) {
            val st = localVirtualScreen?.state?.value
            val bgA11y = SolOsAccessibilityService.instance?.dumpUiGraphForDisplay(
                localBgId,
                st?.width ?: 720,
                st?.height ?: 1600,
            )
            if (hasMeaningfulUiTree(bgA11y)) return "mode=harmony_offscreen_virtual_display\n$bgA11y"
        }
        val mainA11y = SolOsAccessibilityService.instance?.dumpUiGraph()
        val fgPkg = currentForegroundPackage()
        if (hasMeaningfulUiTree(mainA11y)) {
            val base = mainA11y!!
            return if (ai.sol.next.core.graph.SolHybridPerceptionFusion.isSparseOrCanvasTree(base, fgPkg)) {
                withTimeoutOrNull(850L) { fuseSparseTreeIfNeeded(base, fgPkg) } ?: base
            } else {
                base
            }
        }
        if (helperHub.connected.value) {
            val (rw, rh, _) = resolveVirtualDisplayMetrics()
            val directMain = readShellUiTreePruned(Display.DEFAULT_DISPLAY, rw, rh)
            if (hasMeaningfulUiTree(directMain)) return directMain!!
        }
        return mainA11y ?: "OS driver not connected"
    }

    private suspend fun readVirtualDisplaySummarySuspend(vd: SolVirtualDisplay): String {
        val top = vd.topPackage()
        if (top.isNotBlank()) onVirtualStateChanged(true, top)
        val a11yDump = SolOsAccessibilityService.instance?.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
        if (hasMeaningfulUiTree(a11yDump)) {
            return fuseSparseTreeIfNeeded("mode=background_virtual_display\n$a11yDump", top)
        }
        val shellDirectTree = readShellUiTreePruned(vd.displayId, vd.width, vd.height, vd)
        if (hasMeaningfulUiTree(shellDirectTree)) {
            return fuseSparseTreeIfNeeded("mode=background_virtual_display\n$shellDirectTree", top)
        }
        // Tier 2 (~90ms): Live GPU frame 1600p dark-mode OCR / OmniParser with clickable [#V] coordinates
        val ocrSummary = readVirtualDisplayOcrBoxesSummary(vd, top)
        if (!ocrSummary.isNullOrBlank()) {
            return ocrSummary
        }
        if (!a11yDump.isNullOrBlank()) {
            return "mode=background_virtual_display\n$a11yDump"
        }
        return "mode=background_virtual_display display=${vd.displayId} foreground=$top screen=${vd.width}x${vd.height}\n(No text tree parsed — call os_see_screen to see the visual screen)"
    }

    private suspend fun readVirtualDisplayOcrBoxesSummary(vd: SolVirtualDisplay, topPkg: String): String? {
        val preview = vd.peekLivePreviewImmutable()
        val bmp = preview ?: vd.latestFullBitmapCopy() ?: return null
        val shouldRecycle = preview == null
        val ocrResult = try {
            withTimeoutOrNull(550L) { SolVisionEngine.analyzeOcrBoxes(bmp) }
        } finally {
            if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
        } ?: return null
        val (boxes, ocrMs) = ocrResult
        val ocrLines = SolVisionEngine.formatOcrBoxesForSummary(boxes, maxLines = 36)
        if (ocrLines.isBlank()) return null
        return buildString {
            appendLine("mode=background_virtual_display display=${vd.displayId} foreground=$topPkg screen=${vd.width}x${vd.height} ocrMs=$ocrMs")
            append(ocrLines)
        }.trim()
    }

    private suspend fun readCurrentDHashHex(): String {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            val sig = vd.currentFrameSignature()
            if (sig.length >= 16) return sig.takeLast(16)
        }
        val cap = captureLiveBitmapForPerception() ?: return ""
        val (bmp, shouldRecycle) = cap
        return try {
            ai.sol.next.kernel.SolNativeKernel.analyzeBitmapZeroCopy(bmp)?.signatureHex.orEmpty()
        } finally {
            if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
        }
    }

    override suspend fun tap(xNorm: Int, yNorm: Int): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd == null && handlesInvalidatedOnMain) {
            return@withContext consumeDisplaySwitchSignal()
                ?: "Failed: [DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen — old coordinates are invalid; re-capture the screen before tapping."
        }
        val a11y = if (vd == null) awaitAccessibilityReady() else SolOsAccessibilityService.instance
        if (vd == null && a11y == null) return@withContext "OS driver not connected"

        val (pkg, act, _) = readActivityAndHierarchyHash()
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        // Zero-Accessibility OpenGL/Unity/Cocos games (Dou Dizhu, card/board games): bypass A11y tree-delta
        // dead-tap blacklisting & HARD_BREAKAWAY random table swipes so repeated card/button taps work reliably!
        if (isFastGameCanvasActive(pkg)) {
            val ok = dispatchFastRawTap(vd, a11y, targetDisp, xNorm, yNorm, settleMs = 65L)
            return@withContext if (ok) "✓ Fast direct hit on game coordinates ($xNorm,$yNorm)" else "Failed: game-coordinate tap failed ($xNorm,$yNorm)"
        }
        val bucket = currentScreenBucket()
        val ctx = ai.sol.next.core.graph.SolActionContractVerifier.ActionContext(
            pkg = pkg,
            activity = act,
            screenBucket = bucket,
            targetKey = "tap_${xNorm}_${yNorm}",
        )
        val outcome = contractVerifier.verifyTapAndBreakDeadlock(
            xNorm = xNorm,
            yNorm = yNorm,
            priorZeroDeltaStreak = tapZeroDeltaStreak.get(),
            ctx = ctx,
            settleMs = 0L, // Event-driven settle handled directly below inside performTap (wakes in ~15ms, up to 140ms for One UI!)
            exec = object : ai.sol.next.core.graph.SolActionContractVerifier.TapExecutors {
                override suspend fun performTap(xNorm: Int, yNorm: Int): Boolean {
                    val dispatched = if (vd != null) {
                        val ok = tapVdCoordImeSafe(vd, xNorm, yNorm)
                        refreshTopPackageAsync(vd)
                        ok
                    } else {
                        val res = a11y?.performTapNorm(xNorm, yNorm, targetDisp).orEmpty()
                        !res.contains("failed", ignoreCase = true) && !res.contains("not connected", ignoreCase = true)
                    }
                    if (dispatched) {
                        awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 65L else 140L)
                    }
                    return dispatched
                }
                // Zero-cost frame dHash from live VirtualDisplay GPU ring buffer (< 1µs); NEVER burn +400ms on Display-0 double screenshots!
                override suspend fun readFrameDHashHex(): String = vd?.currentFrameSignature()?.takeLast(16).orEmpty()
                override suspend fun readTreeSignature(): String =
                    a11y?.captureLiveStateFingerprint(targetDisp)?.takeIf { it.isNotBlank() }
                        ?: readActivityAndHierarchyHash().third
                override suspend fun forceVisualReground(): String = forceVisualRegroundSummary()
                override suspend fun tryDismissModal(): Boolean =
                    if (vd != null) dismissBlockingPopupOnVd(vd)
                    else (a11y != null && dismissBlockingPopupOnDisplay(a11y, targetDisp))
                override suspend fun tryScrollForward(): Boolean =
                    if (vd != null) {
                        SolOsAccessibilityService.instance?.performScrollOnDisplay(vd.displayId, forward = true) == true ||
                            vd.performNodeAction(null, SolShellUiTree.ACTION_SCROLL_FORWARD) == 1
                    } else {
                        a11y?.performScrollOnDisplay(targetDisp, forward = true) == true
                    }
                // Never silently press BACK behind the LLM's back during a tap; let modal dismiss + scroll + visual reground recover safely!
                override suspend fun tryNavigateBack(): Boolean = false
                override suspend fun tryDeepLinkReroute(): String? = null
            },
        )
        if (outcome.verified) {
            tapZeroDeltaStreak.set(0)
        } else if (outcome.winningMethod == "HARD_BREAKAWAY") {
            tapZeroDeltaStreak.set(0)
        } else if (outcome.winningMethod == "TAP_ZERO_DELTA_WARN") {
            tapZeroDeltaStreak.incrementAndGet()
        }
        if (outcome.recoveryScreen.isNotBlank()) {
            "${outcome.detail}\n${outcome.recoveryScreen}"
        } else {
            outcome.detail
        }
    }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            val ok = vd.injectSwipeNorm(x1, y1, x2, y2, durationMs)
            refreshTopPackageAsync(vd)
            return@withContext if (ok) "Swiped on the background virtual display ($x1,$y1)->($x2,$y2)" else "Failed to swipe on the background virtual display"
        }
        awaitAccessibilityReady()?.performSwipeNorm(x1, y1, x2, y2, durationMs, activeLocalBgDisplayId()) ?: "OS driver not connected"
    }

    override suspend fun longPress(xNorm: Int, yNorm: Int, durationMs: Long): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            val ok = vd.injectLongPressNorm(xNorm, yNorm, durationMs)
            refreshTopPackageAsync(vd)
            return@withContext if (ok) "Long-pressed precisely on the background virtual display ($xNorm, $yNorm) ${durationMs.coerceIn(450L, 5_000L)}ms" else "Failed to long-press on the background virtual display"
        }
        awaitAccessibilityReady()?.performLongPressNorm(xNorm, yNorm, durationMs, activeLocalBgDisplayId()) ?: "OS driver not connected"
    }

    private fun resolveSomElement(query: String, targetDisp: Int = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()): SomElement? {
        if (cachedSomDisplayId != targetDisp) return null
        val m = Regex("""^#?[vV](\d{1,2})$""").matchEntire(query.trim()) ?: return null
        val id = m.groupValues[1].toIntOrNull() ?: return null
        return cachedSomElements[id]
    }

    /** Resolves `#V<id>` / text / `#index` / `#viewId` to exact 0.0px raw pixel center `(px, py)` across all 5 tiers. */
    private suspend fun resolveElementCenterPx(vd: SolVirtualDisplay, query: String): Pair<Int, Int>? {
        val clean = query.trim()
        if (clean.isEmpty()) return null
        val w = vd.width.coerceAtLeast(2)
        val h = vd.height.coerceAtLeast(2)
        // Tier 0: Set-of-Mark visual badge ID (`#V3` / `V3`) from latest Rust v3.40 screenshot
        resolveSomElement(clean)?.let { som ->
            return ((som.xNorm.coerceIn(0, 999) * (w - 1)) / 999.0).roundToInt() to
                ((som.yNorm.coerceIn(0, 999) * (h - 1)) / 999.0).roundToInt()
        }
        // Tier 1: Accessibility raw pixel bounds (0.0px drift)
        SolOsAccessibilityService.instance?.findTextCenterPxOnDisplay(vd.displayId, clean)?.let { return it }
        // Tier 1B: Zero-Accessibility Shell UiAutomation pruned node center
        findShellPrunedNodeCenter(vd.displayId, clean, w, h, vd)?.let { (nx, ny) ->
            return ((nx.coerceIn(0, 999) * (w - 1)) / 999.0).roundToInt() to
                ((ny.coerceIn(0, 999) * (h - 1)) / 999.0).roundToInt()
        }
        // Tier 2: Live 1:1 GPU Frame ML Kit OCR sub-pixel center
        val bmp = vd.latestFullBitmapCopy()
        if (bmp != null) {
            val box = try {
                withTimeoutOrNull(650L) { SolVisionEngine.findTextBoxOnBitmap(bmp, clean) }
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
            if (box != null) {
                return (box.centerXFrac.coerceIn(0f, 1f).toDouble() * (w - 1)).roundToInt() to
                    (box.centerYFrac.coerceIn(0f, 1f).toDouble() * (h - 1)).roundToInt()
            }
        }
        // Tier 3: XML fallback
        findTextCenterInXml(vd.dumpUiXml(), clean, w, h)?.let { (nx, ny) ->
            return ((nx.coerceIn(0, 999) * (w - 1)) / 999.0).roundToInt() to
                ((ny.coerceIn(0, 999) * (h - 1)) / 999.0).roundToInt()
        }
        return null
    }

    override suspend fun longPressTarget(
        query: String,
        xNorm: Int,
        yNorm: Int,
        durationMs: Long,
        nativeFirst: Boolean,
    ): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val clean = query.trim()
        val dur = durationMs.coerceIn(450L, 5_000L)
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            if (clean.isNotEmpty()) {
                // Tier 0: Direct native ACTION_LONG_CLICK (3ms) when nativeFirst=true and standard duration
                if (nativeFirst && dur <= 950L) {
                    SolOsAccessibilityService.instance?.performLongClickTextOnDisplay(vd.displayId, clean)?.let {
                        refreshTopPackageAsync(vd)
                        return@withContext "$it (background virtual display)"
                    }
                    if (!clean.startsWith("[") && !Regex("""^#\d+$""").matches(clean) &&
                        vd.performNodeAction(clean, SolShellUiTree.ACTION_LONG_CLICK) == 1
                    ) {
                        refreshTopPackageAsync(vd)
                        return@withContext "Long-pressed \"$clean\" in one step via the a11y direct kernel"
                    }
                }
                // Tier 1-3: Exact raw pixel hardware long-press with Rust v3.20 keepalive heartbeats
                val px = resolveElementCenterPx(vd, clean)
                if (px != null) {
                    val ok = vd.injectLongPressPx(px.first, px.second, dur)
                    refreshTopPackageAsync(vd)
                    return@withContext if (ok) {
                        "Long-pressed \"$clean\" in one precise step on the background virtual display @px(${px.first},${px.second}) ${dur}ms"
                    } else {
                        "Failed to long-press \"$clean\" on the background virtual display"
                    }
                }
                if (xNorm !in 0..999 || yNorm !in 0..999) {
                    return@withContext "No long-pressable element containing \"$clean\" found — call os_see_screen to locate coordinates"
                }
            }
            if (xNorm in 0..999 && yNorm in 0..999) {
                val ok = vd.injectLongPressNorm(xNorm, yNorm, dur)
                refreshTopPackageAsync(vd)
                return@withContext if (ok) "Long-pressed precisely on the background virtual display ($xNorm,$yNorm) ${dur}ms" else "Failed to long-press on the background virtual display"
            }
            return@withContext "Invalid long-press params: provide a query or (x, y) coordinates"
        }
        val a11y = awaitAccessibilityReady() ?: return@withContext "OS driver not connected"
        val localBgId = activeLocalBgDisplayId()
        if (clean.isNotEmpty()) a11y.performLongPressText(clean, dur, nativeFirst, localBgId)
        else if (xNorm in 0..999 && yNorm in 0..999) a11y.performLongPressNorm(xNorm, yNorm, dur, localBgId)
        else "Invalid long-press params: provide a query or (x, y) coordinates"
    }

    override suspend fun drag(
        fromQuery: String,
        toQuery: String,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        holdMs: Long,
        durationMs: Long,
        settleMs: Long,
        longPressFirst: Boolean,
    ): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val effectiveHold = if (longPressFirst) maxOf(holdMs, 580L) else holdMs.coerceIn(0L, 3_500L)
        val effectiveMove = durationMs.coerceIn(140L, 3_500L)
        val effectiveSettle = settleMs.coerceIn(60L, 450L)
        val fQuery = fromQuery.trim()
        val tQuery = toQuery.trim()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            if (fQuery.isEmpty() && tQuery.isEmpty() && x1 in 0..999 && y1 in 0..999 && x2 in 0..999 && y2 in 0..999) {
                // Uses live rotated display geometry (handles landscape games cleanly on VirtualDisplay!)
                val ok = vd.injectDragNorm(
                    x1 = x1,
                    y1 = y1,
                    x2 = x2,
                    y2 = y2,
                    holdMs = effectiveHold,
                    moveMs = effectiveMove,
                    settleMs = effectiveSettle,
                )
                refreshTopPackageAsync(vd)
                return@withContext if (ok) {
                    "Dragged in one precise step on the background virtual display ($x1,$y1) -> ($x2,$y2) [hold=${effectiveHold}ms,move=${effectiveMove}ms,settle=${effectiveSettle}ms]"
                } else {
                    "Failed to drag on the background virtual display ($x1,$y1) -> ($x2,$y2)"
                }
            }
            val g = vd.geometry
            val w = g.width.coerceAtLeast(2)
            val h = g.height.coerceAtLeast(2)
            val startPx: Pair<Int, Int>? = when {
                fQuery.isNotEmpty() -> resolveElementCenterPx(vd, fQuery)
                x1 in 0..999 && y1 in 0..999 ->
                    ((x1 * (w - 1)) / 999.0).roundToInt() to ((y1 * (h - 1)) / 999.0).roundToInt()
                else -> null
            }
            if (startPx == null) {
                return@withContext if (fQuery.isNotEmpty()) {
                    "No drag-start element \"$fQuery\" found — call os_see_screen to locate the start coordinates"
                } else {
                    "Invalid drag params: missing start fromQuery or (x1, y1)"
                }
            }
            val endPx: Pair<Int, Int>? = when {
                tQuery.isNotEmpty() -> resolveElementCenterPx(vd, tQuery)
                x2 in 0..999 && y2 in 0..999 ->
                    ((x2 * (w - 1)) / 999.0).roundToInt() to ((y2 * (h - 1)) / 999.0).roundToInt()
                else -> null
            }
            if (endPx == null) {
                return@withContext if (tQuery.isNotEmpty()) {
                    "No drag-end element \"$tQuery\" found — call os_see_screen to locate the end coordinates"
                } else {
                    "Invalid drag params: missing end toQuery or (x2, y2)"
                }
            }
            val ok = vd.injectDragPx(
                x1 = startPx.first,
                y1 = startPx.second,
                x2 = endPx.first,
                y2 = endPx.second,
                holdMs = effectiveHold,
                moveMs = effectiveMove,
                settleMs = effectiveSettle,
            )
            refreshTopPackageAsync(vd)
            val fromDesc = fQuery.ifBlank { "($x1,$y1)" }
            val toDesc = tQuery.ifBlank { "($x2,$y2)" }
            return@withContext if (ok) {
                "Dragged in one precise step on the background virtual display $fromDesc@px(${startPx.first},${startPx.second}) -> $toDesc@px(${endPx.first},${endPx.second}) [hold=${effectiveHold}ms,move=${effectiveMove}ms,settle=${effectiveSettle}ms]"
            } else {
                "Failed to drag on the background virtual display $fromDesc -> $toDesc"
            }
        }
        val a11y = awaitAccessibilityReady() ?: return@withContext "OS driver not connected"
        val localBgId = activeLocalBgDisplayId()
        val startPx = if (fQuery.isNotEmpty()) a11y.findTextCenterPxOnDisplay(localBgId, fQuery) else null
        val endPx = if (tQuery.isNotEmpty()) a11y.findTextCenterPxOnDisplay(localBgId, tQuery) else null
        if (startPx != null && endPx != null) {
            val ok = a11y.performDragPx(
                startPx.first.toFloat(), startPx.second.toFloat(),
                endPx.first.toFloat(), endPx.second.toFloat(),
                effectiveHold, effectiveMove, effectiveSettle,
                displayId = localBgId,
            )
            return@withContext if (ok) "Dragged \"$fQuery\" -> \"$tQuery\" in one precise step" else "Drag cancelled by system"
        }
        if (x1 in 0..999 && y1 in 0..999 && x2 in 0..999 && y2 in 0..999) {
            return@withContext a11y.performDragNorm(x1, y1, x2, y2, effectiveHold, effectiveMove, effectiveSettle, displayId = localBgId)
        }
        "No drag target element found — call os_see_screen to locate coordinates"
    }

    /**
     * Android 13 (`SDK_INT <= 33`, TIRAMISU) and below lack `VIRTUAL_DISPLAY_FLAG_OWN_FOCUS` and
     * `FLAG_STEAL_TOP_FOCUS_DISABLED`: injecting any `MotionEvent` or `KeyEvent` onto a secondary
     * VirtualDisplay causes `InputDispatcher` to move `mTopFocusedDisplayId` away from Display 0
     * and collapse the user's active soft keyboard. Pure Accessibility actions (`ACTION_CLICK`,
     * `ACTION_SET_TEXT`, `ACTION_IME_ENTER`) bypass `InputDispatcher` completely.
     */
    private fun isLegacyFocusStealingVd(targetDisp: Int): Boolean =
        targetDisp != Display.DEFAULT_DISPLAY &&
            android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.TIRAMISU

    /**
     * Android 13 Active-Typing Grace Yield:
     * When an unavoidable focus-stealing operation (`MotionEvent`, `KeyEvent`, or `startActivity`) must fire
     * on a secondary VirtualDisplay on Android <= 13 while the user is actively typing in a 3rd-party app
     * on Display 0 (e.g. WeChat/Notes with iFlytek / Sogou open), pause cleanly in 120ms slices (capped at
     * 2.2s) until the user's natural inter-word typing pause (>= 800ms) or keyboard dismissal so we never
     * rip the keyboard away mid-keystroke! Zero delay on Android 14+ or when Display 0 IME is closed.
     */
    private suspend fun awaitDisplay0TypingPauseIfLegacyVd(targetDisp: Int) {
        if (!isLegacyFocusStealingVd(targetDisp)) return
        val a11y = SolOsAccessibilityService.instance ?: return
        var elapsed = 0L
        while (elapsed < LEGACY_TYPING_YIELD_MAX_MS) {
            val now = android.os.SystemClock.uptimeMillis()
            val lastTyping = a11y.lastDefaultDisplayTypingAtMs()
            val sinceTyping = if (lastTyping > 0L) (now - lastTyping).coerceAtLeast(0L) else Long.MAX_VALUE
            val waitMs = computeLegacyTypingYieldMs(
                sdkInt = android.os.Build.VERSION.SDK_INT,
                targetDisplayId = targetDisp,
                imeVisibleOnDisplay0 = a11y.isDefaultDisplayImeVisible(),
                thirdPartyOnDisplay0 = a11y.isDefaultDisplayThirdPartyApp(),
                msSinceLastTyping = sinceTyping,
                elapsedYieldMs = elapsed,
            )
            if (waitMs <= 0L) break
            delay(waitMs)
            elapsed += waitMs
        }
    }

    /**
     * IME-Safe VirtualDisplay coordinate tap:
     * On Android <= 13, tries pure zero-MotionEvent Accessibility `ACTION_CLICK` at `(xNorm, yNorm)`
     * FIRST and verifies live UI/frame transition; escalates to `awaitDisplay0TypingPauseIfLegacyVd` +
     * hardware `injectTapNorm` ONLY when no clickable A11y node covers `(xNorm, yNorm)` or it was a no-op!
     */
    private suspend fun tapVdCoordImeSafe(
        vd: SolVirtualDisplay,
        xNorm: Int,
        yNorm: Int,
        longPress: Boolean = false,
        durationMs: Long = 750L,
    ): Boolean {
        if (isLegacyFocusStealingVd(vd.displayId)) {
            val a11y = SolOsAccessibilityService.instance
            if (a11y != null) {
                val preFp = a11y.captureLiveStateFingerprint(vd.displayId)
                val preSig = vd.currentFrameSignature()
                if (a11y.performPureActionClickAtCoordOnDisplay(vd.displayId, xNorm, yNorm, longPress = longPress) != null) {
                    vd.requestImmediateFrame()
                    val woke = awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 145L else 210L)
                    if (woke) delay(18L)
                    a11y.invalidateHierarchyHashCache()
                    val afterFp = a11y.captureLiveStateFingerprint(vd.displayId)
                    val afterSig = vd.currentFrameSignature()
                    val preEmpty = preFp.isEmpty() || preFp.endsWith("|empty")
                    val changed = (!preEmpty && afterFp.isNotEmpty() && afterFp != preFp) ||
                        (preSig.isNotEmpty() && afterSig.isNotEmpty() && afterSig != preSig) ||
                        (preEmpty && preSig.isEmpty())
                    if (changed) return true
                }
            }
            awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
        }
        return if (longPress) {
            vd.injectLongPressNorm(xNorm, yNorm, durationMs)
        } else {
            vd.injectTapNorm(xNorm, yNorm)
        }
    }

    private suspend fun tapVdPxImeSafe(vd: SolVirtualDisplay, px: Int, py: Int): Boolean {
        if (isLegacyFocusStealingVd(vd.displayId)) {
            val w = vd.width.coerceAtLeast(2)
            val h = vd.height.coerceAtLeast(2)
            val xNorm = ((px.toDouble() / (w - 1)) * 999.0).roundToInt().coerceIn(0, 999)
            val yNorm = ((py.toDouble() / (h - 1)) * 999.0).roundToInt().coerceIn(0, 999)
            val a11y = SolOsAccessibilityService.instance
            if (a11y != null) {
                val preFp = a11y.captureLiveStateFingerprint(vd.displayId)
                val preSig = vd.currentFrameSignature()
                if (a11y.performPureActionClickAtCoordOnDisplay(vd.displayId, xNorm, yNorm, longPress = false) != null) {
                    vd.requestImmediateFrame()
                    val woke = awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 145L else 210L)
                    if (woke) delay(18L)
                    a11y.invalidateHierarchyHashCache()
                    val afterFp = a11y.captureLiveStateFingerprint(vd.displayId)
                    val afterSig = vd.currentFrameSignature()
                    val preEmpty = preFp.isEmpty() || preFp.endsWith("|empty")
                    val changed = (!preEmpty && afterFp.isNotEmpty() && afterFp != preFp) ||
                        (preSig.isNotEmpty() && afterSig.isNotEmpty() && afterSig != preSig) ||
                        (preEmpty && preSig.isEmpty())
                    if (changed) return true
                }
            }
            awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
        }
        return vd.injectTapPx(px, py)
    }

    private suspend fun submitAfterTypeOnDisplay(
        vd: SolVirtualDisplay?,
        a11y: SolOsAccessibilityService?,
        targetDisp: Int,
        preferredHandleId: Int? = null,
    ): Boolean {
        val preSubmitSig = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
        val preSubmitFrame = vd?.currentFrameSignature().orEmpty()
        fun hasTransitioned(): Boolean {
            val afterSig = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
            val afterFrame = vd?.currentFrameSignature().orEmpty()
            return (preSubmitSig.isNotEmpty() && afterSig.isNotEmpty() && afterSig != preSubmitSig) ||
                (preSubmitFrame.isNotEmpty() && afterFrame.isNotEmpty() && afterFrame != preSubmitFrame)
        }

        // 1) Pure Accessibility ACTION_IME_ENTER first (zero MotionEvent, zero KeyEvent, zero focus theft!)
        val imeSubmitted = a11y?.performImeSubmitOnDisplay(targetDisp, preferredHandleId) == true
        if (imeSubmitted) {
            awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 140L else 220L)
            if (hasTransitioned()) return true
        }

        // 2) On Android 13 VirtualDisplays, try pure Accessibility / UiAutomation ACTION_CLICK on search buttons
        // BEFORE injecting KeyEvent(KEYCODE_ENTER) through InputDispatcher!
        if (isLegacyFocusStealingVd(targetDisp)) {
            if (clickSearchSubmitButtonPureA11y(vd, a11y, targetDisp)) {
                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 210L)
                if (hasTransitioned() || (preSubmitSig.isEmpty() && preSubmitFrame.isEmpty())) return true
            }
        }

        // 3) KeyEvent(KEYCODE_ENTER) + full Enter-to-Search-Button fallback for super-apps (Taobao/Meituan/Amap/etc.)
        if (vd != null) awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
        var dispatched = imeSubmitted || if (vd != null) {
            vd.injectKey(KeyEvent.KEYCODE_ENTER)
        } else if (helperHub.connected.value) {
            helperHub.runShellCommand("input keyevent 66")?.first == 0
        } else {
            false
        }
        if (dispatched) {
            awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 140L else 220L)
            if (!hasTransitioned()) {
                if (clickSearchSubmitButton(vd, a11y, targetDisp)) {
                    awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 210L)
                }
            }
        } else {
            dispatched = clickSearchSubmitButton(vd, a11y, targetDisp)
            if (dispatched) {
                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 210L)
            }
        }
        return dispatched
    }

    override suspend fun clickAndType(query: String, text: String, submit: Boolean): String =
        clickAndType(query, text, submit, clearFirst = false)

    override suspend fun clickAndType(query: String, text: String, submit: Boolean, clearFirst: Boolean): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val cleanQ = query.trim()
        if (text.isEmpty()) return@withContext "Input is empty"
        val vd = activeOrReconnectVirtualDisplay()
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        val isSettingsSearch = cleanQ.equals("Search Settings", ignoreCase = true) || cleanQ == "搜索设置"
        val a11y = SolOsAccessibilityService.instance

        // Zero-MotionEvent Direct Set-Text Fast Path on VirtualDisplays (Android 13 anti-IME-theft!):
        // When the target on a VirtualDisplay is ALREADY a genuine `isEditable == true` input (never a fake
        // TextView search bar), skip `injectTap` completely and write via `ACTION_SET_TEXT` directly; fall back
        // to click + focus-wait + paste ONLY if `ACTION_SET_TEXT` fails or readback mismatches!
        if (targetDisp != Display.DEFAULT_DISPLAY && a11y != null) {
            val direct = a11y.tryDirectSetTextOnDisplay(
                displayId = targetDisp,
                text = text,
                clearFirst = clearFirst,
                query = cleanQ,
            )
            if (direct.targetFoundEditable && direct.verified) {
                val tag = direct.label.ifBlank { cleanQ.ifBlank { "Input field" } }
                if (!submit) {
                    return@withContext "⚡ Filled without touch \"$tag\" -> ✓ post-write assertion passed [VD_DIRECT_SET_TEXT] (${text.length} chars)"
                }
                val liveA11y = SolOsAccessibilityService.instance ?: a11y
                val submitted = submitAfterTypeOnDisplay(vd, liveA11y, targetDisp)
                if (!submitted) return@withContext "Failed: text entered but submit not triggered"
                return@withContext "⚡ Filled without touch \"$tag\" (${text.length} chars) -> submit triggered, result pending verification"
            }
        }

        var hitDirectEditable = false
        val clickRes = when {
            isSettingsSearch && a11y?.isSettingsSearchEditorFocused(targetDisp) == true -> {
                hitDirectEditable = true
                "Focused the Settings search box"
            }
            cleanQ.isEmpty() -> {
                hitDirectEditable = true
                "Focused"
            }
            else -> {
                val hit = a11y?.performClickTextOnDisplay(targetDisp, cleanQ, preferEditable = true)
                hitDirectEditable = hit != null
                hit ?: clickText(cleanQ)
            }
        }
        val hasClick = !clickRes.startsWith("Failed") && !clickRes.startsWith("Not found") && !clickRes.startsWith("OS driver")
        if (!hasClick && !isSettingsSearch) return@withContext "Failed: $clickRes"
        // The entry control can be a button that launches a new search activity.
        // Wait for the editor itself, not the first window/content event.
        val focusDeadline = android.os.SystemClock.uptimeMillis() + if (hitDirectEditable) 250L else 1_050L
        while (true) {
            val liveA11y = SolOsAccessibilityService.instance
            val a11yFocused = if (isSettingsSearch) {
                liveA11y?.isSettingsSearchEditorFocused(targetDisp) == true
            } else {
                liveA11y?.readFocusedInputReadback(
                    displayId = targetDisp,
                    allowUniqueEditableFallback = targetDisp != Display.DEFAULT_DISPLAY,
                )?.available == true
            }
            val shellFocused = !a11yFocused && vd != null &&
                (!isSettingsSearch || vd.topPackage() in setOf("com.android.settings", "com.google.android.settings.intelligence", "com.android.settings.intelligence")) &&
                runCatching { helperHub.currentShell()?.readFocusedInputText(targetDisp) != null }.getOrDefault(false)
            if (a11yFocused || shellFocused) break
            val remaining = focusDeadline - android.os.SystemClock.uptimeMillis()
            if (remaining <= 0L) return@withContext "Failed: no focused editable input field found"
            if (SolOsAccessibilityService.instance != null) {
                awaitUiChangeEvent(targetDisp, minOf(85L, remaining))
            } else {
                delay(minOf(30L, remaining))
            }
        }
        val typeRes = typeText(text, clearFirst = clearFirst)
        if (!typeRes.startsWith("✓")) return@withContext "Failed: $typeRes"
        if (!submit) return@withContext "$clickRes -> $typeRes"

        val dispatched = submitAfterTypeOnDisplay(vd, SolOsAccessibilityService.instance, targetDisp)
        if (!dispatched) return@withContext "Failed: text entered but submit not triggered"
        "$clickRes -> $typeRes -> submit triggered, result pending verification"
    }

    private fun isChatSendButtonQuery(clean: String): Boolean =
        clean.trim().lowercase() in setOf("发送", "send", "发送消息", "发出")

    private suspend fun executeSendClickContract(
        a11y: SolOsAccessibilityService,
        vd: SolVirtualDisplay?,
        targetDisp: Int,
        cleanLabel: String,
        preInput: String,
        handleId: Int? = null,
    ): ai.sol.next.core.graph.SolActionContractVerifier.ContractOutcome {
        val preBubbles = a11y.snapshotRightSideBubbles(targetDisp)
        val (pkg, act, _) = a11y.readActivityAndHierarchyHash(targetDisp, bypassCache = true)
        val bucket = currentScreenBucket()
        val candidates = expandBilingualUiQueries(cleanLabel.ifBlank { "发送" })
        val ctx = ai.sol.next.core.graph.SolActionContractVerifier.ActionContext(
            pkg = pkg,
            activity = act,
            screenBucket = bucket,
            targetKey = "send_btn",
        )
        return contractVerifier.verifyAndHealSendClick(
            preInputText = preInput,
            preBubbles = preBubbles,
            ctx = ctx,
            settleMs = 60L,
            exec = object : ai.sol.next.core.graph.SolActionContractVerifier.SendExecutors {
                override fun isSolImeAvailable(): Boolean = false

                override suspend fun clickSendPrimary(): Boolean {
                    if (handleId != null) {
                        val attempt = a11y.attemptGroundedHandleClick(targetDisp, handleId, longPress = false)
                        if (attempt != null) {
                            if (attempt.stale) return false
                            if (attempt.dispatched) return true
                            val px = attempt.centerPx
                            if (px != null) {
                                return if (vd != null) vd.injectTapPx(px.first, px.second)
                                else a11y.performTapPx(px.first, px.second, targetDisp)
                            }
                        }
                    }
                    // Strictly single-shot send dispatch: NEVER fall into multi-tier coordinate retries once any tap fires!
                    // Try pure zero-MotionEvent ACTION_CLICK channels first before falling back to coordinate taps!
                    if (vd != null) {
                        if (tryFastA11yCandidatesOnVd(vd, candidates, allowCoordFallback = false) != null) return true
                        for (q in candidates) {
                            if (vd.performNodeAction(q, SolShellUiTree.ACTION_CLICK) == 1) {
                                refreshTopPackageAsync(vd)
                                return true
                            }
                        }
                        if (tryFastA11yCandidatesOnVd(vd, candidates, allowCoordFallback = true) != null) return true
                        for (q in candidates) {
                            val center = findShellPrunedNodeCenter(vd.displayId, q, vd.width, vd.height, vd)
                            if (center != null) {
                                val ok = vd.injectTapNorm(center.first, center.second)
                                refreshTopPackageAsync(vd)
                                return ok
                            }
                        }
                        return false
                    }
                    return a11y.performClickTextCandidates(candidates, displayId = targetDisp) != null
                }

                override suspend fun submitViaSolImeSend(): Boolean = false

                override suspend fun submitViaImeEnter(): Boolean {
                    if (a11y.performImeSubmitOnDisplay(targetDisp)) return true
                    return vd?.injectKey(KeyEvent.KEYCODE_ENTER) == true
                }

                override suspend fun clickSendVisualFallback(): Boolean {
                    val cap = captureLiveBitmapForPerception() ?: return false
                    val (bmp, shouldRecycle) = cap
                    val hit = try {
                        val (boxes, _, _) = buildVisualBoxesForBitmap(bmp)
                        ai.sol.next.core.graph.SolHybridPerceptionFusion.matchBestVisualBox(boxes, candidates)
                    } finally {
                        if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
                    } ?: return false
                    return if (vd != null) vd.injectTapNorm(hit.xNorm, hit.yNorm)
                    else !a11y.performTapNorm(hit.xNorm, hit.yNorm, targetDisp).contains("failed", ignoreCase = true)
                }

                override suspend fun readFocusedInputText(): String? =
                    a11y.readFocusedInputReadback(targetDisp, allowUniqueEditableFallback = true)
                        .takeIf { it.available }?.text

                override suspend fun snapshotRightBubbles(): ai.sol.next.core.graph.SolActionContractVerifier.ChatBubbleSnapshot =
                    a11y.snapshotRightSideBubbles(targetDisp)
            },
        )
    }

    override suspend fun clickText(query: String): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext "Not found: click keyword is empty"
        val vd = activeOrReconnectVirtualDisplay()
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()

        // Module 1 Formal `click(发送)` Post-Action Contract (Input Cleared + New Right Bubble):
        if (isChatSendButtonQuery(clean)) {
            val a11y = SolOsAccessibilityService.instance
            val preInput = a11y?.readFocusedInputReadback(targetDisp, allowUniqueEditableFallback = true)?.text.orEmpty()
            if (preInput.isNotBlank() && a11y != null) {
                val sendOutcome = executeSendClickContract(a11y, vd, targetDisp, clean, preInput)
                return@withContext sendOutcome.detail
            }
        }
        if (vd != null) {
            // Tier 0-SoM (~2ms, 100% pinpoint on icons/mini-programs/games): Set-of-Mark `#V<id>` click!
            resolveSomElement(clean)?.let { som ->
                val ok = tapVdCoordImeSafe(vd, som.xNorm, som.yNorm)
                refreshTopPackageAsync(vd)
                return@withContext if (ok) {
                    "Clicked precisely via visual ID [#V${som.id}] \"${som.label}\" @(${som.xNorm},${som.yNorm})"
                } else {
                    "Failed to click visual ID [#V${som.id}] on the background virtual display"
                }
            }

            // FSD On-Device UI Reflex Nerve (Accuracy-First!):
            // 1) Try primary query + bilingual CN<->EN aliases across fast native/tree/480p-OCR tiers
            val candidates = expandBilingualUiQueries(clean)
            val isCommitAction = clean.lowercase() in setOf("保存", "完成", "确定", "提交", "save", "done", "confirm")
            tryClickCandidatesOnVd(vd, candidates)?.let { hit ->
                if (isCommitAction) {
                    awaitUiChangeEvent(vd.displayId, 85L)
                }
                return@withContext hit
            }

            // 2) Reflexive Popup/Permission Shield: if a surprise dialog is blocking the target, clear it & retry!
            // NEVER silently scroll the screen away on a missed clickText (destroys LLM screen context; use os_scroll_find_click for scrolling!)
            val isLiteralIndex = clean.startsWith("#") || clean.startsWith("[")
            if (!isLiteralIndex && dismissBlockingPopupOnVd(vd)) {
                awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 75L else 140L)
                invalidateTreeCache()
                tryClickCandidatesOnVd(vd, candidates)?.let {
                    return@withContext "⚡ On-device auto-dismissed popup and hit directly: $it"
                }
            }
            return@withContext "Background virtual display: no control containing \"$clean\" found — call os_scroll_find_click or os_see_screen to locate by visual ID [#V]"
        }
        // Tier 2 (Zero-ADB / Display 0 Full-Speed Accuracy Path): SoM #V + Multi-Display A11y + Smart Inflate Wait + Popup Shield!
        val localBgId = activeLocalBgDisplayId()
        val candidates = expandBilingualUiQueries(clean)
        val a11y = awaitAccessibilityReady(maxWaitMs = 500L)
        if (a11y != null) {
            resolveSomElement(clean)?.let { som ->
                val tapRes = a11y.performTapNorm(som.xNorm, som.yNorm, localBgId)
                return@withContext "Clicked precisely via visual ID [#V${som.id}] \"${som.label}\" @(${som.xNorm},${som.yNorm}) -> $tapRes"
            }
            a11y.performClickTextCandidates(candidates, displayId = localBgId)?.let { return@withContext it }
            // Only wait for Activity inflation if an app/deeplink/semantic launch occurred within the last 1000ms!
            val recentLaunch = (android.os.SystemClock.uptimeMillis() - lastActivityLaunchUptimeMs) <= 1_000L
            if (recentLaunch && awaitUiChangeEvent(localBgId, 140L)) {
                a11y.performClickTextCandidates(candidates, displayId = localBgId)?.let { return@withContext it }
            }
            // Dismiss blocking permission / ad dialog on Display 0 too (NEVER silently scroll away on a missed click!)
            val isLiteralIndex = clean.startsWith("#") || clean.startsWith("[")
            if (!isLiteralIndex && dismissBlockingPopupOnDisplay(a11y, localBgId)) {
                awaitUiChangeEvent(localBgId, 140L)
                a11y.performClickTextCandidates(candidates, displayId = localBgId)?.let {
                    return@withContext "⚡ Auto-dismissed popup and hit directly: $it"
                }
            }
            // Local Virtual Screen MediaProjection 480p OCR click fallback (works on Unity/WebView/Canvas games without ADB!)
            val localBmp = localVirtualScreen?.peekLatestFrameCopy()
            if (localBmp != null) {
                val ocrHit = try {
                    withTimeoutOrNull(550L) {
                        val boxes = SolVisionEngine.analyzeOcrBoxes(localBmp).first
                        candidates.firstNotNullOfOrNull { q -> boxes.firstOrNull { it.text.trim().equals(q, ignoreCase = true) } }
                            ?: candidates.firstNotNullOfOrNull { q -> boxes.firstOrNull { it.text.contains(q, ignoreCase = true) } }
                    }
                } finally {
                    if (!localBmp.isRecycled) localBmp.recycle()
                }
                if (ocrHit != null) {
                    val tapOut = a11y.performTapNorm(ocrHit.xNorm, ocrHit.yNorm, localBgId)
                    return@withContext "⚡ No-ADB local virtual display visual OCR click \"${ocrHit.text}\" @(${ocrHit.xNorm},${ocrHit.yNorm}) -> $tapOut"
                }
            }
            return@withContext a11y.performClickText(clean, displayId = localBgId)
        }
        // Route B+ fallback on Display 0 even when system Accessibility is completely turned OFF!
        if (helperHub.connected.value) {
            val (rw, rh, _) = resolveVirtualDisplayMetrics()
            val center = findShellPrunedNodeCenter(Display.DEFAULT_DISPLAY, clean, rw, rh)
            if (center != null) {
                val px = ((center.first.coerceIn(0, 999) * (rw - 1)) / 999f).roundToInt()
                val py = ((center.second.coerceIn(0, 999) * (rh - 1)) / 999f).roundToInt()
                val ok = ai.sol.next.os.SolTouchGuardOverlay.withActivePassThrough {
                    helperHub.runShellCommand("input tap $px $py")?.first == 0
                }
                if (ok) return@withContext "Clicked \"$clean\" via the a11y direct kernel @(${center.first},${center.second})"
            }
        }
        "No control \"$clean\" found (currently in no-permission direct mode — use semantic direct access or a Deep-Link, or enable Accessibility in Settings)"
    }

    private fun tryFastA11yCandidatesOnVd(
        vd: SolVirtualDisplay,
        candidates: List<String>,
        allowCoordFallback: Boolean = true,
    ): String? {
        val a11y = SolOsAccessibilityService.instance ?: return null
        // Ultra-fast Tier A (~1-2ms TOTAL across ALL bilingual aliases, zero Binder tree dump, zero OCR!)
        for (q in candidates) {
            val directTreeClick = a11y.performClickTextOnDisplay(vd.displayId, q)
            if (directTreeClick != null) {
                refreshTopPackageAsync(vd)
                return "$directTreeClick (background virtual display)"
            }
        }
        if (!allowCoordFallback) return null
        for (q in candidates) {
            val a11yPx = a11y.findTextCenterPxOnDisplay(vd.displayId, q)
            if (a11yPx != null && vd.injectTapPx(a11yPx.first, a11yPx.second)) {
                refreshTopPackageAsync(vd)
                return "Clicked \"$q\" at precise pixels on the background virtual display @px(${a11yPx.first},${a11yPx.second})"
            }
        }
        return null
    }

    private fun matchNodesByQuery(
        nodes: List<ai.sol.next.kernel.SolNativeKernel.PrunedUiNode>,
        query: String,
    ): Pair<Int, Int>? {
        val clean = query.trim()
        if (clean.isEmpty() || nodes.isEmpty()) return null
        val idxMatch = Regex("""^(?:#|\[)(\d+)\]?$""").matchEntire(clean)
        if (idxMatch != null) {
            val idx = idxMatch.groupValues[1].toIntOrNull()
            val hit = idx?.let { id -> nodes.firstOrNull { it.index == id } }
            if (hit != null) return hit.cx to hit.cy
        }
        val bare = clean.removePrefix("#")
        var bestNode: ai.sol.next.kernel.SolNativeKernel.PrunedUiNode? = null
        var bestScore = -1
        for (n in nodes) {
            val baseScore = when {
                n.label.equals(bare, ignoreCase = true) -> 120
                n.resId.equals(bare, ignoreCase = true) -> 115
                n.label.startsWith(bare, ignoreCase = true) -> 95
                n.label.contains(bare, ignoreCase = true) -> 78
                n.resId.contains(bare, ignoreCase = true) -> 68
                else -> {
                    val sim = ai.sol.next.kernel.SolNativeKernel.fuzzyScore(bare, n.label)
                    if (sim >= 0.72f) (sim * 80f).roundToInt() else -1
                }
            }
            if (baseScore > 0) {
                val clickBoost = if (n.tag in setOf("C", "I", "S1", "S0")) 20 else 0
                if (baseScore + clickBoost > bestScore) {
                    bestScore = baseScore + clickBoost
                    bestNode = n
                }
            }
        }
        return bestNode?.let { it.cx to it.cy }
    }

    private suspend fun tryClickCandidatesOnVd(vd: SolVirtualDisplay, candidates: List<String>): String? {
        // Android 13 (SDK_INT <= 33) Anti-IME-Theft Path:
        // Execute pure Accessibility / UiAutomation ACTION_CLICK channels FIRST (zero MotionEvent, never steals
        // mTopFocusedDisplayId from Display 0!), escalating to coordinate touch ONLY when pure ACTION_CLICK
        // cannot dispatch or produces zero UI change!
        if (isLegacyFocusStealingVd(vd.displayId)) {
            val prevSig = vd.currentFrameSignature()
            val prevTreeFp = SolOsAccessibilityService.instance?.captureLiveStateFingerprint(vd.displayId).orEmpty()
            suspend fun verifyPureClickChange(): Boolean {
                vd.requestImmediateFrame()
                val woke = awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 155L else 220L)
                if (woke) delay(20L)
                SolOsAccessibilityService.instance?.invalidateHierarchyHashCache()
                val afterTreeFp = SolOsAccessibilityService.instance?.captureLiveStateFingerprint(vd.displayId).orEmpty()
                val afterSig = vd.currentFrameSignature()
                val prevTreeEmpty = prevTreeFp.isEmpty() || prevTreeFp.endsWith("|empty")
                return (!prevTreeEmpty && afterTreeFp.isNotEmpty() && afterTreeFp != prevTreeFp) ||
                    (prevSig.isNotEmpty() && afterSig.isNotEmpty() && afterSig != prevSig) ||
                    (prevTreeEmpty && prevSig.isEmpty())
            }

            tryFastA11yCandidatesOnVd(vd, candidates, allowCoordFallback = false)?.let { hit ->
                if (verifyPureClickChange()) return hit
            }
            val recentlyLaunchedLegacy = (android.os.SystemClock.uptimeMillis() - lastActivityLaunchUptimeMs) <= 1_000L
            if (recentlyLaunchedLegacy && SolOsAccessibilityService.instance != null) {
                if (awaitUiChangeEvent(vd.displayId, 110L)) {
                    tryFastA11yCandidatesOnVd(vd, candidates, allowCoordFallback = false)?.let { hit ->
                        if (verifyPureClickChange()) return hit
                    }
                }
            }
            for (q in candidates) {
                if (!q.startsWith("[") && !Regex("""^#\d+$""").matches(q) &&
                    vd.performNodeAction(q, SolShellUiTree.ACTION_CLICK) == 1
                ) {
                    refreshTopPackageAsync(vd)
                    if (verifyPureClickChange()) {
                        return "Clicked \"$q\" natively via the a11y direct kernel"
                    }
                }
            }
            // Pure ACTION_CLICK unavailable or produced zero UI change -> fall through to exact pixel/coordinate touch!
            val a11yFallback = SolOsAccessibilityService.instance
            if (a11yFallback != null) {
                for (q in candidates) {
                    val a11yPx = a11yFallback.findTextCenterPxOnDisplay(vd.displayId, q)
                    if (a11yPx != null) {
                        awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
                        if (vd.injectTapPx(a11yPx.first, a11yPx.second)) {
                            refreshTopPackageAsync(vd)
                            return "Clicked \"$q\" at precise pixels on the background virtual display @px(${a11yPx.first},${a11yPx.second})"
                        }
                    }
                }
            }
        } else {
            // Tier A (~1.5ms): Check ALL bilingual aliases via in-process Accessibility BEFORE any Binder IPC/OCR!
            tryFastA11yCandidatesOnVd(vd, candidates)?.let { return it }
        }

        // Tier A1.5 (~0.1ms): Foldable-bucketed self-healing UI coordinate anchor cache (verified >= 2x, zero dead-tap)!
        val topPkgForAnchor = vd.topPackage()
        val bucket = foldableTracker.bucketKeyFor(vd.width, vd.height, vd.displayId)
        for (q in candidates) {
            val anchor = anchorCache.lookupTrusted(topPkgForAnchor, q, bucket)
            if (anchor != null) {
                val prevSig = vd.currentFrameSignature()
                val prevTreeFp = SolOsAccessibilityService.instance?.captureLiveStateFingerprint(vd.displayId).orEmpty()
                if (tapVdCoordImeSafe(vd, anchor.xNorm, anchor.yNorm)) {
                    vd.requestImmediateFrame()
                    awaitUiChangeEvent(vd.displayId, 95L)
                    val afterSig = vd.currentFrameSignature()
                    val afterTreeFp = SolOsAccessibilityService.instance?.captureLiveStateFingerprint(vd.displayId).orEmpty()
                    val changed = (prevTreeFp.isNotEmpty() && afterTreeFp != prevTreeFp) ||
                        (prevSig.isNotEmpty() && afterSig != prevSig) ||
                        (prevSig.isEmpty() && prevTreeFp.isEmpty())
                    if (changed) {
                        anchorCache.recordSuccess(topPkgForAnchor, q, anchor.xNorm, anchor.yNorm, bucket)
                        refreshTopPackageAsync(vd)
                        return "⚡ Hit \"$q\" directly via the self-healing anchor cache @(${anchor.xNorm},${anchor.yNorm})"
                    } else {
                        anchorCache.recordFailure(topPkgForAnchor, q, bucket)
                        anchorCache.recordDeadTap(topPkgForAnchor, anchor.xNorm, anchor.yNorm, bucket)
                    }
                }
            }
        }

        if (!isLegacyFocusStealingVd(vd.displayId)) {
            // Tier A2 (Smart event-driven inflate wait): ONLY wait 110ms when a new Activity was launched < 1s ago!
            // Eliminates 330ms wasted stall on already-settled pages!
            val recentlyLaunched = (android.os.SystemClock.uptimeMillis() - lastActivityLaunchUptimeMs) <= 1_000L
            if (recentlyLaunched && SolOsAccessibilityService.instance != null) {
                if (awaitUiChangeEvent(vd.displayId, 110L)) {
                    tryFastA11yCandidatesOnVd(vd, candidates)?.let { return it }
                }
            }

            // Tier B (~15ms): Native Shell UiAutomation ACTION_CLICK across all bilingual aliases
            for (q in candidates) {
                if (!q.startsWith("[") && !Regex("""^#\d+$""").matches(q) &&
                    vd.performNodeAction(q, SolShellUiTree.ACTION_CLICK) == 1
                ) {
                    refreshTopPackageAsync(vd)
                    return "Clicked \"$q\" natively via the a11y direct kernel"
                }
            }
        }

        // Tier C (~45ms, SINGLE dump!): Dump Shell pruned tree ONCE and match all aliases against it
        readShellUiTreePruned(vd.displayId, vd.width, vd.height, vd)
        val cachedNodes = shellPrunedNodesByDisplay[vd.displayId].orEmpty()
        if (cachedNodes.isNotEmpty()) {
            for (q in candidates) {
                val center = matchNodesByQuery(cachedNodes, q)
                if (center != null && tapVdCoordImeSafe(vd, center.first, center.second)) {
                    refreshTopPackageAsync(vd)
                    return "Clicked \"$q\" via the a11y direct kernel @(${center.first},${center.second})"
                }
            }
        }

        // Tier D (~110ms): Fast 960p Dark-Mode Enhanced OCR matched against ALL bilingual + icon-semantic candidates!
        val preview = vd.peekLivePreviewImmutable()
        val bmp = preview ?: vd.latestFullBitmapCopy()
        val shouldRecycle = preview == null
        if (bmp != null) {
            val visualHit = try {
                val (visualBoxes, _, _) = buildVisualBoxesForBitmap(bmp, highRes = false)
                ai.sol.next.core.graph.SolHybridPerceptionFusion.matchBestVisualBox(
                    elements = visualBoxes,
                    candidates = candidates,
                ) { a, b -> ai.sol.next.kernel.SolNativeKernel.fuzzyScore(a, b) }
            } finally {
                if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
            }
            if (visualHit != null && !anchorCache.isDeadTapMasked(topPkgForAnchor, bucket, visualHit.xNorm, visualHit.yNorm)) {
                if (tapVdCoordImeSafe(vd, visualHit.xNorm, visualHit.yNorm)) {
                    anchorCache.recordSuccess(topPkgForAnchor, visualHit.matchedQuery, visualHit.xNorm, visualHit.yNorm, bucket)
                    refreshTopPackageAsync(vd)
                    return "Clicked \"${visualHit.label}\" precisely via visual fusion on the background virtual display [#V${visualHit.id}]@(${visualHit.xNorm},${visualHit.yNorm})"
                }
            }
        }

        // Tier E: Compact fuzzy match (skip expensive 250ms full XML dump whenever pruned tree already succeeded!)
        if (cachedNodes.isNotEmpty()) {
            for (q in candidates) {
                val compact = q.replace(Regex("""[\s·•:：,，。!！?？\-_]+"""), "")
                if (compact.length >= 2 && compact != q) {
                    val fuzzyCenter = matchNodesByQuery(cachedNodes, compact)
                    if (fuzzyCenter != null && tapVdCoordImeSafe(vd, fuzzyCenter.first, fuzzyCenter.second)) {
                        refreshTopPackageAsync(vd)
                        return "Clicked \"$q\" via on-device self-healing fuzzy match @(${fuzzyCenter.first},${fuzzyCenter.second})"
                    }
                }
            }
        }
        if (cachedNodes.size < 5) {
            val xml = vd.dumpUiXml()
            for (q in candidates) {
                val xmlCenter = findTextCenterInXml(xml, q, vd.width, vd.height)
                if (xmlCenter != null && tapVdCoordImeSafe(vd, xmlCenter.first, xmlCenter.second)) {
                    refreshTopPackageAsync(vd)
                    return "Clicked \"$q\" on the background virtual display @(${xmlCenter.first},${xmlCenter.second})"
                }
            }
        }
        return null
    }

    private fun dismissBlockingPopupOnVd(vd: SolVirtualDisplay): Boolean {
        for (term in REFLEX_POPUP_DISMISS_TERMS) {
            if (SolOsAccessibilityService.instance?.performClickTextOnDisplay(vd.displayId, term) != null) return true
            if (vd.performNodeAction(term, SolShellUiTree.ACTION_CLICK) == 1) return true
        }
        return false
    }

    private fun dismissBlockingPopupOnDisplay(a11y: SolOsAccessibilityService, displayId: Int): Boolean {
        for (term in REFLEX_POPUP_DISMISS_TERMS) {
            if (a11y.performClickTextOnDisplay(displayId, term) != null) return true
        }
        return false
    }

    override suspend fun typeText(text: String): String = typeText(text, clearFirst = false)

    override suspend fun typeText(text: String, clearFirst: Boolean): String =
        typeTextInternal(text, clearFirst = clearFirst, preferredHandleId = null)

    private suspend fun typeTextInternal(
        text: String,
        clearFirst: Boolean,
        preferredHandleId: Int?,
    ): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        if (text.isEmpty()) return@withContext "Input is empty"
        val vd = activeOrReconnectVirtualDisplay()
        val a11y = SolOsAccessibilityService.instance ?: if (vd == null) awaitAccessibilityReady() else null
        if (vd == null && a11y == null) return@withContext "OS driver not connected"

        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        val (pkg, act, _) = readActivityAndHierarchyHash()
        val bucket = currentScreenBucket()
        val ctx = ai.sol.next.core.graph.SolActionContractVerifier.ActionContext(
            pkg = pkg,
            activity = act,
            screenBucket = bucket,
            targetKey = "focused_input",
        )
        val outcome = contractVerifier.verifyAndHealType(
            expectedText = text,
            clearFirst = clearFirst,
            submit = false,
            ctx = ctx,
            tierSettleMs = 20L,
            exec = object : ai.sol.next.core.graph.SolActionContractVerifier.TypeExecutors {
                // SolIME attaches to Display 0 foreground; never fire Display-0 SolIME into an off-screen VirtualDisplay!
                override fun isSolImeAvailable(): Boolean = false

                override suspend fun writeViaActionSetText(text: String, clearFirst: Boolean): Boolean {
                    val ok = (a11y?.performTypeTextOnDisplay(
                        displayId = targetDisp,
                        text = text,
                        clearFirst = clearFirst,
                        preferredHandleId = preferredHandleId,
                    ) == true) ||
                        (vd != null && vd.performNodeAction(null, SolShellUiTree.ACTION_SET_TEXT, text) == 1)
                    if (ok) {
                        awaitUiChangeEvent(targetDisp, 35L)
                    }
                    return ok
                }

                override suspend fun writeViaSolIme(text: String, clearFirst: Boolean, submit: Boolean): Boolean = false

                override suspend fun writeViaClipboardPaste(text: String, clearFirst: Boolean): Boolean {
                    if (a11y?.performClipboardPasteOnDisplay(
                            displayId = targetDisp,
                            text = text,
                            clearFirst = clearFirst,
                            preferredHandleId = preferredHandleId,
                        ) == true
                    ) return true
                    if (vd != null) {
                        awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
                        if (clearFirst) {
                            vd.clearFocusedText()
                            delay(15L)
                        }
                        return vd.injectText(text)
                    }
                    return false
                }

                override suspend fun readFocusedNode(): ai.sol.next.core.graph.SolActionContractVerifier.FocusedNodeReadback {
                    a11y?.readFocusedInputReadback(
                        displayId = targetDisp,
                        preferredHandleId = preferredHandleId,
                        allowUniqueEditableFallback = true,
                    )?.takeIf { it.available }?.let { return it }
                    val shellText = if (vd != null) {
                        runCatching { helperHub.currentShell()?.readFocusedInputText(vd.displayId) }.getOrNull()
                    } else null
                    return ai.sol.next.core.graph.SolActionContractVerifier.FocusedNodeReadback(
                        available = shellText != null,
                        text = shellText.orEmpty(),
                    )
                }
            },
        )
        outcome.detail
    }

    override suspend fun pinch(cxNorm: Int, cyNorm: Int, scale: Float, durationMs: Long): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            val ok = vd.injectPinchNorm(cxNorm, cyNorm, scale, durationMs)
            refreshTopPackageAsync(vd)
            val dir = if (scale >= 1f) "Zoom in ${"%.2f".format(scale)}x" else "Zoom out ${"%.2f".format(scale)}x"
            return@withContext if (ok) "Performed hardware two-finger zoom on the background virtual display (center $cxNorm,$cyNorm · $dir · ${durationMs}ms)"
            else "Failed two-finger zoom on the background virtual display"
        }
        awaitAccessibilityReady(400L)?.performPinchNorm(cxNorm, cyNorm, scale, durationMs, displayId = activeLocalBgDisplayId())
            ?: "Two-finger zoom needs a background virtual display or Accessibility service"
    }

    override suspend fun multiTouch(tracks: List<MultiTouchTrack>): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            val mapped = tracks.take(4).map { t ->
                SolVirtualDisplay.TouchTrackNorm(t.x1, t.y1, t.x2, t.y2, t.startMs, t.endMs)
            }
            val ok = vd.injectMultiTouchNorm(mapped)
            refreshTopPackageAsync(vd)
            return@withContext if (ok) "Performed 60Hz ${mapped.size}-finger concurrent touch on the background virtual display (max duration ${mapped.maxOfOrNull { it.endMs } ?: 0}ms)"
            else "Failed multi-finger concurrent touch on the background virtual display"
        }
        awaitAccessibilityReady(400L)?.performMultiTouchNorm(tracks, displayId = activeLocalBgDisplayId())
            ?: "Multi-finger concurrent touch needs a background virtual display or Accessibility service"
    }

    override suspend fun realtimePlay(params: RealtimePlayParams): String = withContext(Dispatchers.Default) {
        invalidateTreeCache()
        if (settings.backgroundVirtualDisplay.value && !helperHub.connected.value) {
            trySilentReconnectHelper()
        }
        val vd = activeOrReconnectVirtualDisplay() ?: ensureVirtualDisplay()
        val requestedApp = params.app.trim()
        val cfg = SolVisualServoEngine.Config(
            app = requestedApp,
            menuPath = params.menuPath,
            autoRetry = params.autoRetry,
            durationMs = params.durationMs,
            fireMode = params.fireMode,
            cueMode = params.cueMode,
            fireX = params.fireX,
            fireY = params.fireY,
            reloadX = params.reloadX,
            reloadY = params.reloadY,
            switchWeaponX = params.switchWeaponX,
            switchWeaponY = params.switchWeaponY,
            preferAutoWeapon = params.preferAutoWeapon,
            strafe = params.strafe,
            stopOnText = params.stopOnText,
            genre = params.genre,
            skillCoords = params.skillCoords,
        )
        if (vd == null) {
            // Foreground & Local-Virtual-Screen Multi-Genre Real-Time Fallback (NEVER hard-fail when VD isn't active!)
            val localVs = localVirtualScreen
            val a11y = awaitAccessibilityReady(800L)
            if (a11y == null && (localVs == null || !localVs.isActive())) {
                return@withContext "The realtime game engine needs a background independent display or Accessibility service — please enable Accessibility permission and retry."
            }
            if (requestedApp.isNotEmpty()) {
                val resolved = SolOsAccessibilityService.resolveInstalledPackage(app, requestedApp)
                val targetPkg = resolved?.first ?: requestedApp
                val curFg = currentForegroundPackage()
                if (!curFg.equals(targetPkg, ignoreCase = true)) {
                    openApp(requestedApp)
                    delay(500L)
                }
            }
            return@withContext SolVisualServoEngine.runForegroundFallback(
                a11y = a11y,
                localVs = localVs,
                topPkgProvider = { currentForegroundPackage() },
                config = cfg,
            )
        }
        if (requestedApp.isNotEmpty()) {
            val resolved = SolOsAccessibilityService.resolveInstalledPackage(app, requestedApp)
            val pkg = resolved?.first ?: requestedApp
            val curTop = vd.topPackage()
            if (!curTop.equals(pkg, ignoreCase = true)) {
                val ok = vd.startApp(pkg)
                if (ok) {
                    lastVirtualTopPkg = pkg
                    onVirtualStateChanged(true, pkg)
                    SolDualMindTelemetry.global.setBackgroundDisplayActive(true, pkg)
                    refreshTopPackageAsync(vd)
                } else if (resolved != null) {
                    // Fallback to foreground real-time play if this game refuses virtual display launch!
                    val a11y = awaitAccessibilityReady(800L)
                    if (a11y != null) {
                        SolOsAccessibilityService.openAppOnMain(app, requestedApp)
                        delay(750L)
                        return@withContext SolVisualServoEngine.runForegroundFallback(
                            a11y = a11y,
                            localVs = localVirtualScreen,
                            topPkgProvider = { currentForegroundPackage() },
                            config = cfg,
                        )
                    }
                }
            }
        }
        SolVisualServoEngine.run(vd = vd, config = cfg)
    }

    override suspend fun discoverAppFunctions(packageHint: String): String = withContext(Dispatchers.IO) {
        ai.sol.next.os.SolAppFunctionBridge.discoverSummary(app, packageHint)
    }

    override suspend fun openApp(query: String): String = withContext(Dispatchers.IO) {
        invalidateTreeCache(clearSom = true)
        lastActivityLaunchUptimeMs = android.os.SystemClock.uptimeMillis()
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext "No app name provided"
        if (settings.backgroundVirtualDisplay.value && !helperHub.connected.value) {
            trySilentReconnectHelper()
        }
        val resolved = SolOsAccessibilityService.resolveInstalledPackage(app, clean)
        val vd = if (shouldUseVirtualDisplay()) ensureVirtualDisplay() else null
        if (vd != null) {
            val pkg = resolved?.first ?: clean
            val label = resolved?.second ?: clean
            awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
            val ok = vd.startApp(pkg)
            if (ok) {
                SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
                // Event-driven post-launch wait (wakes immediately on window draw, up to 260ms for cold apps)
                awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 130L else 260L)
                val dismissed = dismissTransientSplashPopups(vd)
                lastVirtualTopPkg = pkg
                handlesInvalidatedOnMain = false
                SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
                onVirtualStateChanged(true, pkg)
                SolDualMindTelemetry.global.setBackgroundDisplayActive(true, pkg)
                refreshTopPackageAsync(vd)
                val adNote = if (dismissed != null) " · auto-skipped \"$dismissed\"" else ""
                return@withContext "Launched \"$label\" ($pkg) on the background independent display$adNote"
            }
            if (resolved == null) {
                return@withContext "No installed app matching \"$clean\" found"
            }
            // Virtual Display launch failed for an installed app -> release empty VD & fall back cleanly to Display 0!
            Log.w(TAG, "vd.startApp($pkg) failed on display #${vd.displayId}; releasing VD & falling back cleanly to Display 0")
            releaseVirtualDisplay()
            handlesInvalidatedOnMain = false
            pendingDisplaySwitchNotice.set(null)
            val fallbackRes = SolOsAccessibilityService.openAppOnMain(app, clean)
            if (ai.sol.next.core.agent.UiSnapshot.isGamePackage(pkg)) {
                delay(750L)
            }
            val fallbackOk = !fallbackRes.contains("failed", ignoreCase = true) && !fallbackRes.startsWith("Not found")
            return@withContext if (fallbackOk) {
                "Background independent display cannot launch \"$label\" directly — switched to the main screen: $fallbackRes"
            } else {
                fallbackRes
            }
        }
        // HarmonyOS / HyperOS Zero-ADB Background Launch (Independent Offscreen VirtualDisplay -> HarmonyOS Mini-Freeform!)
        val localVs = localVirtualScreen
        if (localVs != null && localVs.isActive() && resolved != null) {
            val launchIntent = app.packageManager.getLaunchIntentForPackage(resolved.first)
            if (launchIntent != null) {
                val ch = localVs.launchIntentInBackground(launchIntent, preferFreeform = true)
                val targetDisp = activeLocalBgDisplayId()
                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 140L else 260L)
                if (ch != SolLocalVirtualScreen.LaunchChannel.MAIN_DISPLAY_FALLBACK) {
                    lastVirtualTopPkg = resolved.first
                    onVirtualStateChanged(true, resolved.first)
                    SolDualMindTelemetry.global.setBackgroundDisplayActive(true, resolved.first)
                } else {
                    // Never emit virtual-active=true when launch fell back to main Display 0!
                    onVirtualStateChanged(false, "")
                    SolDualMindTelemetry.global.setBackgroundDisplayActive(false)
                }
                val chTag = when (ch) {
                    SolLocalVirtualScreen.LaunchChannel.INDEPENDENT_OFFSCREEN -> "Background independent display #$targetDisp"
                    SolLocalVirtualScreen.LaunchChannel.HARMONY_MINI_FREEFORM -> "Background mini window"
                    SolLocalVirtualScreen.LaunchChannel.MAIN_DISPLAY_FALLBACK -> "Main screen direct"
                }
                return@withContext "$chTag launched \"${resolved.second}\" (${resolved.first})"
            }
        }
        val mainRes = SolOsAccessibilityService.openAppOnMain(app, clean)
        val launchedPkg = resolved?.first ?: clean
        if (ai.sol.next.core.agent.UiSnapshot.isGamePackage(launchedPkg)) {
            // Landscape games trigger Android 14-16 fixed-rotation transition (ROTATION_0 -> ROTATION_90):
            // wait 750ms for the display rotation to commit so the VERY FIRST screenshot is 100% upright!
            delay(750L)
        }
        mainRes
    }

    /**
     * Top Mainstream App & System Settings Deep-Link Instant Teleport:
     * Launches URI schemes and `android-settings://` subpages directly onto the background virtual display (~250ms),
     * auto-dismisses safe splash ads/permission dialogs via the on-device reflex arc, and falls back to openApp if unhandled.
     */
    override suspend fun openDeepLink(target: String, query: String): String = withContext(Dispatchers.IO) {
        invalidateTreeCache(clearSom = true)
        lastActivityLaunchUptimeMs = android.os.SystemClock.uptimeMillis()
        val resolved = SolDeepLinkCatalog.resolve(target, query)
            ?: return@withContext openApp(target)
        if (settings.backgroundVirtualDisplay.value && !helperHub.connected.value) {
            trySilentReconnectHelper()
        }
        val isSettingsAction = resolved.uri.startsWith("android-settings://")
        val settingsAct = if (isSettingsAction) resolved.uri.removePrefix("android-settings://").trim() else ""
        val vd = if (shouldUseVirtualDisplay()) ensureVirtualDisplay() else null
        if (vd != null) {
            awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
            val launched = if (isSettingsAction) {
                vd.startUri(settingsAct, null) ||
                    (settingsAct != Settings.ACTION_SETTINGS && vd.startUri(Settings.ACTION_SETTINGS, null))
            } else {
                vd.startUri(Intent.ACTION_VIEW, resolved.uri)
            }
            if (launched) {
                handlesInvalidatedOnMain = false
                SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
                awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 140L else 260L)
                val dismissed = dismissTransientSplashPopups(vd)
                SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
                refreshTopPackageAsync(vd)
                val adNote = if (dismissed != null) " · ⚡ on-device auto-skipped \"$dismissed\"" else ""
                return@withContext "⚡ Deep-Link direct success: ${resolved.description}$adNote"
            }
        } else {
            val mainOk = runCatching {
                val intent = if (isSettingsAction) {
                    Intent(settingsAct).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                } else {
                    Intent(Intent.ACTION_VIEW, Uri.parse(resolved.uri)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                val localVs = localVirtualScreen
                if (localVs != null && localVs.isActive()) {
                    localVs.launchIntentInBackground(intent, preferFreeform = true)
                    awaitUiChangeEvent(activeLocalBgDisplayId(), 260L)
                } else {
                    // Use SolOsAccessibilityService context first to bypass Android 14–16 BAL blocks from overlay/voice!
                    val launcherCtx: Context = SolOsAccessibilityService.instance ?: app
                    runCatching { launcherCtx.startActivity(intent) }.onFailure { app.startActivity(intent) }
                    // Bounded event-driven settle wait until target app leaves Sol Next's own foreground (typically 60-180ms warm)
                    val deadline = android.os.SystemClock.uptimeMillis() + if (_zeroAnimationActive.value) 320L else 680L
                    while (android.os.SystemClock.uptimeMillis() < deadline) {
                        val fg = SolOsAccessibilityService.instance?.foregroundPackageOnDefaultDisplay().orEmpty()
                        if (fg.isNotBlank() && fg != app.packageName) break
                        awaitUiChangeEvent(Display.DEFAULT_DISPLAY, (deadline - android.os.SystemClock.uptimeMillis()).coerceIn(60L, 220L))
                    }
                }
                true
            }.getOrDefault(false)
            if (mainOk) {
                handlesInvalidatedOnMain = false
                return@withContext "⚡ Deep-Link direct success: ${resolved.description}"
            }
        }
        if (resolved.fallbackAppQuery.isNotBlank()) {
            return@withContext openApp(resolved.fallbackAppQuery)
        }
        "Failed to open Deep-Link: ${resolved.uri}"
    }

    /**
     * On-Device <2ms Splash-Ad & Permission-Popup Reflex Arc:
     * Scans the immediate post-launch UI tree for unambiguous, 100% safe splash/update/permission dismiss labels
     * (never checkboxes like "不再提示", never editable inputs, and bare "跳过"/"Skip" only in corner positions!)
     * and clicks them via in-process Accessibility first so cold launches NEVER stall.
     */
    private suspend fun dismissTransientSplashPopups(vd: SolVirtualDisplay): String? {
        val safeUnambiguousLabels = listOf(
            "跳过广告", "关闭广告", "仅在使用中允许", "使用应用时允许", "While using the app",
            "暂不更新", "暂不升级", "暂不开通", "以后再说", "稍后再说", "下次再说", "Skip Ad",
        )
        val countdownSkipRegex = Regex("^(跳过\\s*\\d+[sS秒]?|\\d+[sS秒]?\\s*跳过|跳过广告|skip\\s*\\d+[sS]?)$", RegexOption.IGNORE_CASE)
        val coordRegex = Regex("""@(\d+),(\d+)$""")
        val dismissedLabels = mutableListOf<String>()
        for (pass in 0 until 2) {
            // Strictly use raw ~2ms A11y tree — NEVER trigger 420-850ms OCR during a cold splash screen!
            val rawDump = runCatching {
                SolOsAccessibilityService.instance?.dumpUiGraphForDisplay(vd.displayId, vd.width, vd.height)
            }.getOrNull().orEmpty()
            if (rawDump.isBlank()) break
            var matchedLabel: String? = null
            for (line in rawDump.lineSequence()) {
                // Never match input boxes [I] or checkboxes/switches [S0]/[S1]!
                if (line.contains("]I\"") || line.contains("]S0\"") || line.contains("]S1\"")) continue
                val qMatch = Regex("\"([^\"]{1,16})\"").find(line) ?: continue
                val label = qMatch.groupValues[1].trim()
                if (label.isEmpty() || label.length > 14) continue
                val isBareSkip = label.equals("跳过", ignoreCase = true) || label.equals("Skip", ignoreCase = true)
                val hit = when {
                    safeUnambiguousLabels.any { it.equals(label, ignoreCase = true) } -> true
                    countdownSkipRegex.matches(label) -> true
                    isBareSkip -> {
                        val cm = coordRegex.find(line.trim())
                        val cx = cm?.groupValues?.get(1)?.toIntOrNull() ?: -1
                        val cy = cm?.groupValues?.get(2)?.toIntOrNull() ?: -1
                        cx >= 650 && (cy in 0..220 || cy in 780..999)
                    }
                    else -> false
                }
                if (hit) {
                    matchedLabel = label
                    break
                }
            }
            if (matchedLabel == null) {
                if (hasMeaningfulUiTree(rawDump)) {
                    cachedTree = CachedTreeEntry(
                        displayId = vd.displayId,
                        frameSig = vd.currentFrameSignature(),
                        capturedAtMs = android.os.SystemClock.uptimeMillis(),
                        summary = "mode=background_virtual_display\n$rawDump",
                    )
                }
                break
            }
            // Try ~1ms in-process Accessibility click BEFORE cross-process Binder UiAutomation!
            val clicked = runCatching {
                SolOsAccessibilityService.instance
                    ?.performClickTextOnDisplay(vd.displayId, matchedLabel)
                    ?.let { it.isNotBlank() && !it.startsWith("Not found") && !it.startsWith("Accessibility") && !it.startsWith("Failed") } == true ||
                    vd.performNodeAction(matchedLabel, SolShellUiTree.ACTION_CLICK) == 1
            }.getOrDefault(false)
            if (!clicked) break
            invalidateTreeCache()
            SolDualMindTelemetry.global.recordStep(
                decision = "⚡ On-device reflection auto-skipped \"$matchedLabel\"",
                success = true,
                mode = ai.sol.next.core.brain.DualMindMode.SYSTEM0_SKILL,
                activeApp = vd.topPackage(),
                engines = listOf("SplashReflex"),
            )
            dismissedLabels += matchedLabel
            awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 55L else 95L)
        }
        return dismissedLabels.takeIf { it.isNotEmpty() }?.joinToString(" + ")
    }

    override suspend fun semanticAction(kind: String, target: String): String = withContext(Dispatchers.IO) {
        invalidateTreeCache(clearSom = true)
        lastActivityLaunchUptimeMs = android.os.SystemClock.uptimeMillis()
        val k = kind.trim().lowercase()
        val t = target.trim()
        val deepLink = resolveSemanticDeepLink(k, t)
        if (settings.backgroundVirtualDisplay.value && !helperHub.connected.value) {
            trySilentReconnectHelper()
        }
        val vd = if (shouldUseVirtualDisplay()) ensureVirtualDisplay() else null
        // On Zero-ADB HarmonyOS (vd == null), run alarm/timer silently via AlarmClock.EXTRA_SKIP_UI = true
        // so creating an alarm or countdown NEVER hijacks the user's foreground screen!
        val silentBg = vd == null
        val extras = buildSemanticExtras(k, t, silentBackground = silentBg)
        if (vd != null && deepLink != null) {
            val launched = vd.startIntent(deepLink.primaryAction, deepLink.uri, extras) ||
                (deepLink.fallbackAction != null && vd.startIntent(deepLink.fallbackAction, deepLink.fallbackUri, extras))
            if (launched) {
                // Clock HandleApiCalls posts TWO window events (1: HandleSetApiCalls trampoline, 2: DeskClock):
                // event-driven 2-phase await wakes the exact ms DeskClock renders with zero race against next App!
                if (k == "alarm" || k == "timer") {
                    awaitUiChangeEvent(vd.displayId, 160L)
                    awaitUiChangeEvent(vd.displayId, 200L)
                } else {
                    val settleMs = when {
                        k == "contact" || k == "contacts" || k == "calendar" -> 220L
                        _zeroAnimationActive.value -> 80L
                        else -> 140L
                    }
                    awaitUiChangeEvent(vd.displayId, settleMs)
                }
                refreshTopPackageAsync(vd)
                val desc = if (t.isNotEmpty()) " ($t)" else ""
                return@withContext "⚡ Directly executed system semantics on the background virtual display in one step: $k$desc"
            }
        }
        if (deepLink != null) {
            val ch = launchSemanticDeepLinkOnMain(deepLink, k, extras)
            if (ch != null) {
                val targetDisp = activeLocalBgDisplayId()
                if (k == "alarm" || k == "timer") {
                    // Silent background AlarmClock.EXTRA_SKIP_UI=true needs only a brief commit settle (no UI pop!)
                    delay(140L)
                } else {
                    awaitUiChangeEvent(targetDisp, if (k == "contact" || k == "contacts") 240L else 140L)
                }
                val modeTag = when {
                    silentBg && (k == "alarm" || k == "timer") -> "(🟢 HarmonyOS background silent direct · zero main-screen disturbance)"
                    ch == SolLocalVirtualScreen.LaunchChannel.INDEPENDENT_OFFSCREEN -> "(🟢 No-ADB background independent virtual display #$targetDisp)"
                    ch == SolLocalVirtualScreen.LaunchChannel.HARMONY_MINI_FREEFORM -> "(🟡 HarmonyOS no-ADB freeform window)"
                    else -> ""
                }
                return@withContext "⚡ Directly executed system semantics: $k" + (if (t.isNotEmpty()) " ($t)" else "") + modeTag
            }
        }
        SolOsAccessibilityService.executeSemanticIntentOnMain(app, kind, target)
    }

    private fun launchSemanticDeepLinkOnMain(
        link: SemanticDeepLink,
        kind: String,
        extras: Bundle? = null,
    ): SolLocalVirtualScreen.LaunchChannel? {
        val mime = extras?.getString("__sol_mime_type__")?.takeIf { it.isNotBlank() }
        val cleanExtras = extras?.let { Bundle(it).apply { remove("__sol_mime_type__") } }
        fun tryLaunch(action: String, uri: String?): SolLocalVirtualScreen.LaunchChannel? = runCatching {
            val intent = Intent(action).apply {
                when {
                    !uri.isNullOrBlank() && mime != null -> setDataAndType(Uri.parse(uri), mime)
                    !uri.isNullOrBlank() -> data = Uri.parse(uri)
                    mime != null -> type = mime
                }
                if (cleanExtras != null && !cleanExtras.isEmpty) putExtras(cleanExtras)
                if (kind == "notifications" && action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                    putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            val localVs = localVirtualScreen
            if (localVs != null && localVs.isActive() && kind !in setOf("alarm", "timer")) {
                localVs.launchIntentInBackground(intent, preferFreeform = true)
            } else {
                app.startActivity(intent)
                SolLocalVirtualScreen.LaunchChannel.MAIN_DISPLAY_FALLBACK
            }
        }.getOrNull()
        return tryLaunch(link.primaryAction, link.uri)
            ?: link.fallbackAction?.let { tryLaunch(it, link.fallbackUri) }
    }

    override suspend fun globalAction(action: String): String = withContext(Dispatchers.IO) {
        invalidateTreeCache(clearSom = true)
        val act = action.trim().lowercase()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            if (act == "back") {
                // Race-proof 3-tier Back on VirtualDisplay:
                // Snapshot BEFORE synchronous Binder injectBack() so <5ms window transitions are NEVER missed
                // (preventing accidental double-Back exits!).
                val a11y = SolOsAccessibilityService.instance
                val beforeSig = vd.currentFrameSignature()
                val beforeTreeFp = a11y?.captureLiveStateFingerprint(vd.displayId).orEmpty()
                val beforeTopPkg = vd.topPackage()
                fun hasBackTransitioned(): Boolean {
                    val curTree = a11y?.captureLiveStateFingerprint(vd.displayId).orEmpty()
                    if (beforeTreeFp.isNotEmpty() && curTree.isNotEmpty() && curTree != beforeTreeFp) return true
                    val curSig = vd.currentFrameSignature()
                    if (beforeSig.isNotEmpty() && curSig.isNotEmpty() && curSig != beforeSig) return true
                    val curPkg = vd.topPackage()
                    return beforeTopPkg.isNotEmpty() && curPkg.isNotEmpty() && curPkg != beforeTopPkg
                }
                // Android 13 (API <= 33) Anti-IME-Theft Back Path:
                // Try pure zero-KeyEvent, zero-MotionEvent Accessibility Back button click FIRST so we never
                // dispatch KeyEvent.KEYCODE_BACK through InputDispatcher when a native back button exists!
                if (isLegacyFocusStealingVd(vd.displayId)) {
                    val pureBackHit = a11y?.performPureBackClickOnDisplay(vd.displayId, vd.width, vd.height) != null ||
                        vd.performNodeAction("Navigate up", SolShellUiTree.ACTION_CLICK) == 1 ||
                        vd.performNodeAction("返回", SolShellUiTree.ACTION_CLICK) == 1
                    if (pureBackHit) {
                        if (!hasBackTransitioned()) {
                            awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 130L else 190L)
                        }
                        if (hasBackTransitioned()) {
                            refreshTopPackageAsync(vd)
                            return@withContext "Went back on the background virtual display via touch-free nav control (IME-grab protection)"
                        }
                    }
                    awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
                }
                val keyOk = vd.injectBack()
                if (keyOk) {
                    if (!hasBackTransitioned()) {
                        awaitUiChangeEvent(vd.displayId, if (_zeroAnimationActive.value) 105L else 155L)
                    }
                    if (!hasBackTransitioned() && beforeSig.isNotEmpty()) {
                        vd.awaitFrameSettled(beforeSig, 120L)
                    }
                    if (hasBackTransitioned() || (beforeTreeFp.isEmpty() && beforeSig.isEmpty())) {
                        refreshTopPackageAsync(vd)
                        return@withContext "Performed navigation action on the background virtual display: back"
                    }
                }
                // Tier 2: Top-left Back affordance (using live rotated vd.width/vd.height) or Navigate up
                val affordance = a11y?.findBackAffordancePxOnDisplay(vd.displayId, vd.width, vd.height)
                if (affordance != null && vd.injectTapPx(affordance.first, affordance.second)) {
                    awaitUiChangeEvent(vd.displayId, 140L)
                    refreshTopPackageAsync(vd)
                    if (hasBackTransitioned()) {
                        return@withContext "Went back on the background virtual display via the top-left back control (HyperOS compatibility fallback)"
                    }
                }
                if (vd.performNodeAction("Navigate up", SolShellUiTree.ACTION_CLICK) == 1 ||
                    vd.performNodeAction("返回", SolShellUiTree.ACTION_CLICK) == 1
                ) {
                    awaitUiChangeEvent(vd.displayId, 130L)
                    refreshTopPackageAsync(vd)
                    return@withContext "Went back on the background virtual display via the nav back control"
                }
                // Tier 3: Left-edge system back gesture swipe
                val swiped = vd.injectSwipeFraction(0.015f, 0.50f, 0.36f, 0.50f, 165L)
                refreshTopPackageAsync(vd)
                return@withContext if (swiped || keyOk) {
                    "Performed gesture back on the background virtual display (back fallback channel)"
                } else {
                    "Failed navigation action on the background virtual display: back"
                }
            }
            val ok = when (act) {
                "recents" -> vd.injectKey(KeyEvent.KEYCODE_APP_SWITCH)
                else -> vd.injectHome()
            }
            refreshTopPackageAsync(vd)
            return@withContext if (ok) "Performed navigation action on the background virtual display: $act" else "Failed navigation action on the background virtual display: $act"
        }
        val svc = SolOsAccessibilityService.instance
        if (svc != null) {
            val code = when (act) {
                "back" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                "recents" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                else -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
            }
            return@withContext if (svc.performGlobalAction(code)) "Performed system action: $act" else "Failed system action: $act"
        }
        if (helperHub.connected.value) {
            val keyCode = when (act) {
                "back" -> 4
                "recents" -> 187
                else -> 3
            }
            if (helperHub.runShellCommand("input keyevent $keyCode")?.first == 0) {
                return@withContext "Performed navigation action via the system low-level channel: $act"
            }
        }
        "OS driver not connected"
    }

    override suspend fun listApps(): String = withContext(Dispatchers.IO) {
        SolOsAccessibilityService.listInstalledAppsSummary(app)
    }

    override suspend fun captureScreenSnapshot(): ScreenSnapshot? {
        val vd = activeOrReconnectVirtualDisplay()
        if (vd != null) {
            val topPkg = vd.topPackage().lowercase()
            val isGameOrCanvas = topPkg.contains("jkchess") || topPkg.contains("unity") || topPkg.contains("tmgp") || topPkg.contains("game")
            val cachedTreeStr = cachedTree?.summary.orEmpty()
            val nodeCount = cachedTreeStr.lineSequence().count { it.startsWith("[") }
            val needsGrid = isGameOrCanvas || nodeCount < 6
            val skipOcr = false // Always run fast ADPF OCR + Rust v3.40 1ms Set-of-Mark `[#V1]..[#VN]` on explicit os_see_screen!
            var snap = vd.captureScreenSnapshot(overlayCoordGrid = needsGrid, skipOcrAndQr = skipOcr, overlaySomBoxes = true)
            if (snap == null) {
                delay(180L)
                snap = vd.captureScreenSnapshot(overlayCoordGrid = needsGrid, skipOcrAndQr = skipOcr, overlaySomBoxes = true)
            }
            if (snap != null) {
                cachedSomElements.clear()
                cachedSomDisplayId = vd.displayId
                snap.somMarks.forEach { cachedSomElements[it.id] = it }
                return snap
            }
        }
        // Tier 2 (Zero-ADB HarmonyOS / HyperOS): live 60Hz Local VirtualDisplay snapshot WITH `#V` Set-of-Mark!
        val localBgId = activeLocalBgDisplayId()
        localVirtualScreen?.captureScreenSnapshot()?.let { snap ->
            if (snap.somMarks.isNotEmpty()) {
                cachedSomElements.clear()
                cachedSomDisplayId = localBgId
                snap.somMarks.forEach { cachedSomElements[it.id] = it }
            }
            return snap
        }
        return SolOsAccessibilityService.instance?.captureScreenSnapshot()?.also { snap ->
            if (snap.somMarks.isNotEmpty()) {
                cachedSomElements.clear()
                cachedSomDisplayId = Display.DEFAULT_DISPLAY
                snap.somMarks.forEach { cachedSomElements[it.id] = it }
            }
        }
    }

    override fun readInputMatching(expected: String): ai.sol.next.core.graph.SolActionContractVerifier.FocusedNodeReadback? {
        val displayId = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
        return SolOsAccessibilityService.instance?.readInputMatching(displayId, currentForegroundPackage(), expected)
    }

    override suspend fun forceVisualRegroundSummary(): String = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val cap = captureLiveBitmapForPerception(preferFullResolution = true) ?: return@withContext ""
        val (bmp, shouldRecycle) = cap
        try {
            val (boxes, engine, ms) = buildVisualBoxesForBitmap(bmp, highRes = true)
            if (boxes.isEmpty()) return@withContext ""
            ai.sol.next.core.graph.SolHybridPerceptionFusion.fuseTreeWithVisualBoxes(
                treeSummary = "",
                visualBoxes = boxes,
                engineTag = engine,
                latencyMs = ms,
            )
        } finally {
            if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
        }
    }

    override suspend fun captureCropRefinePatch(xNorm: Int, yNorm: Int, patchSize: Int): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            val cap = captureLiveBitmapForPerception(preferFullResolution = true) ?: return@withContext null
            val (bmp, shouldRecycle) = cap
            try {
                val patch = SolVisionEngine.extractCropRefinePatchWithWindow(bmp, xNorm, yNorm, patchSize.coerceAtLeast(128))
                lastCropRefineWindow = patch
                patch?.let { it.base64 to it.mime }
            } finally {
                if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
            }
        }

    override fun invertLastCropRefineCoord(cropXNorm: Int, cropYNorm: Int): Pair<Int, Int>? =
        lastCropRefineWindow?.mapCropNormToGlobalNorm(cropXNorm, cropYNorm)

    override suspend fun replyNotification(senderHint: String, message: String): String = withContext(Dispatchers.IO) {
        ai.sol.next.personal.SolNoticeListenerService.replyToNotification(app, senderHint, message)
            ?: "No directly replyable message from \"$senderHint\" in the notification shade — please open the app to reply"
    }

    override suspend fun readVerificationCode(sourceHint: String): String = withContext(Dispatchers.IO) {
        systemApi.zeroGui.readOtpUnified(sourceHint)
    }

    override suspend fun zeroGuiAction(kind: String, query: String, extra: String): String = withContext(Dispatchers.IO) {
        when (kind.trim().lowercase()) {
            "contacts", "contact", "phone" -> systemApi.zeroGui.queryContacts(query)
            "calendar", "schedule", "events" -> systemApi.zeroGui.queryCalendarEvents(query.toIntOrNull() ?: 3)
            "sms", "messages" -> systemApi.zeroGui.readRecentSms(query)
            "otp", "code" -> systemApi.zeroGui.readOtpUnified(query)
            "shortcut", "shortcuts", "app_shortcut" -> systemApi.zeroGui.launchAppShortcut(query, extra)
            "mcp", "web_api" -> systemApi.zeroGui.callMcpWebApi(query, extra.substringBefore('|'), extra.substringAfter('|', "{}"))
            else -> "Unsupported zero-UI type: $kind (supported: contacts | calendar | sms | otp | shortcut | mcp)"
        }
    }

    override suspend fun accessKeychainVault(
        op: String,
        service: String,
        account: String,
        secret: String,
        note: String,
    ): String = withContext(Dispatchers.IO) {
        when (op.trim().lowercase()) {
            "list", "ls", "dir" -> credentialVault.listServiceDirectory()
            "save", "put", "add", "set" -> {
                if (service.isBlank() || secret.isBlank()) {
                    "Failed: saving a credential needs a service and a secret"
                } else {
                    val rec = credentialVault.save(service, account, secret, note)
                    "✓ Hardware-encrypted and saved \"${rec.service}\" account=${rec.account.ifBlank { "-" }} (id=${rec.id})"
                }
            }
            "get", "read", "lookup" -> {
                val rec = credentialVault.lookup(service.ifBlank { account })
                    ?: return@withContext "Not found in the local encrypted keychain: \"${service.ifBlank { account }}\""
                val handle = "vault://${rec.id}"
                val secretLen = rec.secret.length
                "✓ Keychain hit \"${rec.service}\" | handle=$handle | account=${rec.account.ifBlank { "-" }} | credential encrypted (length=${secretLen} chars, plaintext never returned)${if (rec.note.isNotBlank()) " | note=${rec.note}" else ""}"
            }
            "delete", "del", "remove" -> {
                if (credentialVault.delete(service)) "✓ Deleted \"$service\" from the encrypted keychain"
                else "No entry \"$service\" found to delete"
            }
            else -> "Failed: unknown keychain operation \"$op\"; supported: list/get/save/delete"
        }
    }

    override fun recordDeadTap(xNorm: Int, yNorm: Int): Boolean {
        val (pkg, act, _) = readActivityAndHierarchyHash()
        val bucket = currentScreenBucket()
        anchorCache.recordDeadTap(pkg, xNorm, yNorm, bucket)
        return negativeStore.recordDeadTap(pkg, act, bucket, xNorm, yNorm)
    }

    override fun isDeadTapMasked(xNorm: Int, yNorm: Int): Boolean {
        val (pkg, act, _) = readActivityAndHierarchyHash()
        val bucket = currentScreenBucket()
        return negativeStore.isTapBlacklisted(pkg, act, bucket, xNorm, yNorm) ||
            anchorCache.isDeadTapMasked(pkg, bucket, xNorm, yNorm)
    }

    override suspend fun captureRawImageBase64(): String? {
        val vd = activeVirtualDisplay()
        if (vd != null) {
            vd.captureJpegBase64()?.let { return it }
        }
        localVirtualScreen?.captureScreenSnapshot()?.imageBase64?.let { return it }
        return SolOsAccessibilityService.instance?.captureScreenSnapshot()?.imageBase64
    }

    override suspend fun requestUserConfirmation(title: String, detail: String): Boolean =
        onRequestConfirmation(title, detail)

    override suspend fun phoneCallState(): String =
        "AI phone call module removed in this fork" 

    // -------------------------------------------------------------------------
    // Sol Next 8.0 Grounded Multimodal OS Agent Driver Primitives
    // -------------------------------------------------------------------------

    override suspend fun captureGroundedSnapshot(
        includeAnnotatedImage: Boolean,
    ): ai.sol.next.core.agent.UiSnapshot? = captureGroundedSnapshot(
        includeAnnotatedImage = includeAnnotatedImage,
        encodeImage = includeAnnotatedImage,
    )

    override suspend fun captureGroundedSnapshot(
        includeAnnotatedImage: Boolean,
        encodeImage: Boolean,
    ): ai.sol.next.core.agent.UiSnapshot? =
        withContext(Dispatchers.IO) {
            val vd = if (shouldUseVirtualDisplay()) {
                activeVirtualDisplay() ?: ensureVirtualDisplay()
            } else {
                activeVirtualDisplay()
            }
            if (vd == null) {
                // Fresh Display 0 snapshot re-grounds A11y/SoM handles cleanly after a VD disconnect!
                handlesInvalidatedOnMain = false
            } else {
                handlesInvalidatedOnMain = false
                SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
            }
            val localBgId = activeLocalBgDisplayId()
            val displayId = vd?.displayId ?: localBgId
            val mode = when {
                vd != null -> "background_virtual_display"
                localBgId > Display.DEFAULT_DISPLAY -> "harmony_offscreen"
                else -> "main_display"
            }
            val a11y = SolOsAccessibilityService.instance
            val explicitW = vd?.width ?: if (localBgId > Display.DEFAULT_DISPLAY) localVirtualScreen?.state?.value?.width else null
            val explicitH = vd?.height ?: if (localBgId > Display.DEFAULT_DISPLAY) localVirtualScreen?.state?.value?.height else null

            // If an activity was launched moments ago and tree is still empty/loading-skeleton, perform ONE
            // bounded event-driven settle wait so we never burn a 2s LLM round on a transient spinner!
            var snap = a11y?.captureGroundedUiSnapshot(displayId, mode, explicitW, explicitH)
            if (vd != null) {
                val snapPkg = snap?.pkg?.takeIf { it.isNotBlank() } ?: vd.topPackage().takeIf { it.isNotBlank() }
                if (snapPkg != null) lastVirtualTopPkg = snapPkg
            }
            val recentLaunch = (android.os.SystemClock.uptimeMillis() - lastActivityLaunchUptimeMs) <= 2_600L
            if (a11y != null && (snap == null || snap.elements.size <= 1 || isTransientLoadingSnapshot(snap)) &&
                (recentLaunch || isTransientLoadingSnapshot(snap))
            ) {
                awaitUiChangeEvent(displayId, if (_zeroAnimationActive.value) 260L else 520L)
                snap = a11y.captureGroundedUiSnapshot(displayId, mode, explicitW, explicitH) ?: snap
            }

            // Rich Shell UiAutomation pruned tree fallback when Accessibility service is temporarily unavailable
            if (snap == null && helperHub.connected.value) {
                val (rw, rh, _) = if (vd != null) Triple(vd.width, vd.height, vd.dpi) else resolveVirtualDisplayMetrics()
                val shellSummary = readShellUiTreePruned(displayId, rw, rh, vd)
                val elements = shellExpandedElementsByDisplay[displayId].orEmpty()
                val scrollIds = elements.filter { it.scrollable }.map { it.id }
                val topPkg = vd?.topPackage().orEmpty().ifBlank { currentForegroundPackage() }
                val sHash = if (!shellSummary.isNullOrBlank()) {
                    ai.sol.next.core.rsi.RsiSkillCompiler.computeViewHierarchyHash(topPkg, "", shellSummary.lines().take(48))
                } else ""
                snap = ai.sol.next.core.agent.UiSnapshot(
                    snapshotId = android.os.SystemClock.uptimeMillis(),
                    displayId = displayId,
                    mode = mode,
                    pkg = topPkg,
                    widthPx = rw,
                    heightPx = rh,
                    elements = elements,
                    scrollableIds = scrollIds,
                    structuralHash = sHash,
                    frameDHash = vd?.currentFrameSignature()?.takeLast(16).orEmpty(),
                )
            }

            val fgPkgNow = snap?.pkg?.takeIf { it.isNotBlank() } ?: currentForegroundPackage()
            val preliminaryGameCanvas = (snap?.isGameOrCanvas == true) ||
                ai.sol.next.core.agent.UiSnapshot.isGamePackage(fgPkgNow) ||
                ((explicitW ?: 0) > (explicitH ?: 0) && (snap?.interactiveCount ?: 0) <= 2)
            lastSnapshotWasGameCanvas = preliminaryGameCanvas

            if (!includeAnnotatedImage && snap != null && snap.elements.isNotEmpty() && !snap.isSparseOrVisual) {
                // Keep cachedSomElements strictly synced to the live snapshot & displayId so stale #id handles never hijack future clicks!
                cachedSomElements.clear()
                cachedSomDisplayId = displayId
                snap.elements.forEach { el ->
                    cachedSomElements[el.id] = SomElement(
                        id = el.id,
                        label = el.displayName.take(32),
                        xNorm = el.bounds.centerX,
                        yNorm = el.bounds.centerY,
                    )
                }
                val liveFrameDHash = vd?.currentFrameSignature()?.takeLast(16).orEmpty()
                return@withContext if (snap.frameDHash.isEmpty() && liveFrameDHash.isNotEmpty()) {
                    snap.copy(frameDHash = liveFrameDHash)
                } else {
                    snap
                }
            }

            // CRITICAL: Always request FULL-RESOLUTION frame (`preferFullResolution = true`) — NEVER the 360px
            // collapsed PiP thumbnail — so poker ranks, small icons, and OCR boxes are razor-sharp!
            val cap = captureLiveBitmapForPerception(preferFullResolution = true)
            if (cap != null) {
                val (bmp, shouldRecycle) = cap
                try {
                    val base = (snap ?: ai.sol.next.core.agent.UiSnapshot(
                        snapshotId = android.os.SystemClock.uptimeMillis(),
                        displayId = displayId,
                        mode = mode,
                        pkg = fgPkgNow,
                        widthPx = bmp.width,
                        heightPx = bmp.height,
                    )).let { s ->
                        if (bmp.width > 0 && bmp.height > 0 && (s.widthPx <= 0 || s.heightPx <= 0 || (bmp.width > bmp.height) != (s.widthPx > s.heightPx))) {
                            s.copy(widthPx = bmp.width, heightPx = bmp.height)
                        } else {
                            s
                        }
                    }
                    val isGameCanvas = base.isGameOrCanvas || ai.sol.next.core.agent.UiSnapshot.isGamePackage(base.pkg)
                    lastSnapshotWasGameCanvas = isGameCanvas
                    val frame = SolVisionEngine.annotateGroundedSnapshot(
                        source = bmp,
                        elements = base.elements,
                        includeOcrAugment = !isGameCanvas && (includeAnnotatedImage || base.interactiveCount < 6 || base.hasSparseMidViewport),
                        gameCanvasMode = isGameCanvas,
                        encodeImage = encodeImage,
                    )
                    if (!isGameCanvas) {
                        a11y?.registerAugmentedOcrHandles(
                            displayId = displayId,
                            elements = frame.augmentedElements,
                            widthPx = base.widthPx,
                            heightPx = base.heightPx,
                            pkg = base.pkg,
                            structuralHash = base.structuralHash,
                        )
                    }
                    cachedSomElements.clear()
                    cachedSomDisplayId = displayId
                    frame.augmentedElements.forEach { el ->
                        cachedSomElements[el.id] = SomElement(
                            id = el.id,
                            label = el.displayName.take(32),
                            xNorm = el.bounds.centerX,
                            yNorm = el.bounds.centerY,
                        )
                    }
                    return@withContext base.copy(
                        elements = frame.augmentedElements,
                        imageBase64 = frame.imageBase64.takeIf { it.isNotBlank() },
                        imageMime = frame.imageMime,
                        ocrSummary = frame.ocrSummary,
                        qrCodes = frame.qrCodes,
                        captureMs = base.captureMs + frame.captureMs,
                        frameDHash = frame.frameDHash,
                    )
                } finally {
                    if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
                }
            }
            snap
        }

    override suspend fun groundedClick(
        id: Int?,
        text: String?,
        xNorm: Int?,
        yNorm: Int?,
        longPress: Boolean,
        longPressDurationMs: Long,
    ): ai.sol.next.core.agent.GroundedActionResult = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd == null && handlesInvalidatedOnMain) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = consumeDisplaySwitchSignal()
                    ?: "[DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen — old element IDs and coordinates are invalid; re-capture the current screen first.",
                method = "display_switched_guard",
            )
        }
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        if (vd != null) {
            SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
        }
        val a11y = SolOsAccessibilityService.instance
        val lpDur = longPressDurationMs.coerceIn(450L, 4_000L)

        // Path 1: Exact Live Element Handle #id (supports BOTH Accessibility handles AND Shell/SoM fallback handles!)
        if (id != null) {
            if (a11y != null) {
                val peeked = a11y.peekGroundedHandle(targetDisp, id)
                val peekLabel = peeked?.element?.label.orEmpty()
                if (!longPress && (isChatSendButtonQuery(peekLabel) || isChatSendButtonQuery(text.orEmpty()))) {
                    val preInput = a11y.readFocusedInputReadback(targetDisp, allowUniqueEditableFallback = true).text
                    if (preInput.isNotBlank()) {
                        val sendOutcome = executeSendClickContract(
                            a11y = a11y,
                            vd = vd,
                            targetDisp = targetDisp,
                            cleanLabel = peekLabel.ifBlank { text.orEmpty().ifBlank { "发送" } },
                            preInput = preInput,
                            handleId = id,
                        )
                        if (vd != null) refreshTopPackageAsync(vd)
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = sendOutcome.verified,
                            summary = sendOutcome.detail,
                            method = "send_${sendOutcome.winningMethod.lowercase()}",
                        )
                    }
                }

                val beforeStateSig = a11y.captureLiveStateFingerprint(targetDisp)
                val preFrameSig = vd?.currentFrameSignature().orEmpty()
                val attempt = a11y.attemptGroundedHandleClick(targetDisp, id, longPress = longPress)
                if (attempt != null) {
                    if (attempt.stale) {
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = false,
                            summary = "⚡ Zero-mistap guard: ${attempt.label} is no longer on the current live screen (page or popup changed) — blocked a blind tap on stale coordinates; please re-locate on the latest screen.",
                            method = "stale_handle_blocked",
                        )
                    }
                    val isToggle = peeked?.element?.checkable == true ||
                        peeked?.element?.role in setOf("switch", "check") ||
                        attempt.isToggle
                    val occNote = if (attempt.avoidedOcclusion) "·occlusion avoided" else ""
                    if (attempt.dispatched) {
                        val waitMs = when {
                            isToggle -> 220L
                            isLegacyFocusStealingVd(targetDisp) -> 230L
                            _zeroAnimationActive.value -> 150L
                            else -> 240L
                        }
                        if (vd != null) vd.requestImmediateFrame()
                        val woke = awaitUiChangeEvent(targetDisp, waitMs)
                        if (woke) {
                            delay(if (_zeroAnimationActive.value) 18L else 28L)
                        }
                        a11y.invalidateHierarchyHashCache()
                        val checkFlipped = a11y.hasGroundedHandleCheckFlipped(targetDisp, id, attempt.preChecked)
                        val afterStateSig = a11y.captureLiveStateFingerprint(targetDisp)
                        val frameChanged = preFrameSig.isNotEmpty() && vd?.currentFrameSignature() != preFrameSig
                        val uiChanged = checkFlipped || (afterStateSig != beforeStateSig) || frameChanged
                        if (!uiChanged && attempt.centerPx != null) {
                            // Genuine silent ACTION_CLICK no-op detected (only when checkFlipped + stateFp + frame ALL unchanged!)
                            val (px, py) = attempt.centerPx
                            if (vd != null) awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
                            val escalatedOk = if (vd != null) {
                                if (longPress) {
                                    val cn = attempt.centerNorm ?: (500 to 500)
                                    vd.injectLongPressNorm(cn.first, cn.second, lpDur)
                                } else {
                                    vd.injectTapPx(px, py)
                                }
                            } else {
                                if (longPress) a11y.performLongPressPx(px.toFloat(), py.toFloat(), lpDur, targetDisp)
                                else a11y.performTapPx(px, py, targetDisp)
                            }
                            if (escalatedOk) {
                                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 75L else 130L)
                                if (vd != null) refreshTopPackageAsync(vd)
                                val postPxSig = a11y.captureLiveStateFingerprint(targetDisp)
                                val verifiedTag = if (postPxSig != beforeStateSig) "verified effective" else "dispatched"
                                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                                    ok = true,
                                    summary = "✓ Precisely clicked ${attempt.label} (native no-response → pixel fine-tune$occNote·$verifiedTag)",
                                    method = "handle_escalated_px",
                                    escalatedToGesture = true,
                                    tappedCoord = attempt.centerNorm,
                                )
                            }
                        }
                        if (vd != null) refreshTopPackageAsync(vd)
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = true,
                            summary = "✓ Natively clicked ${attempt.label} precisely",
                            method = attempt.method,
                            tappedCoord = attempt.centerNorm,
                        )
                    }
                    // On Android 13 VirtualDisplays, try Shell UiAutomation ACTION_CLICK (zero MotionEvent!) before coordinate tap!
                    if (isLegacyFocusStealingVd(targetDisp) && !longPress && vd != null && peekLabel.isNotBlank()) {
                        if (vd.performNodeAction(peekLabel, SolShellUiTree.ACTION_CLICK) == 1) {
                            vd.requestImmediateFrame()
                            val woke = awaitUiChangeEvent(targetDisp, 220L)
                            if (woke) delay(20L)
                            a11y.invalidateHierarchyHashCache()
                            val afterStateSig = a11y.captureLiveStateFingerprint(targetDisp)
                            val frameChanged = preFrameSig.isNotEmpty() && vd.currentFrameSignature() != preFrameSig
                            if (afterStateSig != beforeStateSig || frameChanged) {
                                refreshTopPackageAsync(vd)
                                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                                    ok = true,
                                    summary = "✓ Clicked ${attempt.label} via the kernel a11y direct path",
                                    method = "shell_a11y_handle_click",
                                    tappedCoord = attempt.centerNorm,
                                )
                            }
                        }
                    }
                    // Handle exists (e.g. OCR element or non-ACTION_CLICK custom view) -> exact occlusion-safe pixel hardware gesture!
                    val centerPx = attempt.centerPx
                    if (centerPx != null) {
                        val ok = if (vd != null) {
                            if (longPress) {
                                val cn = attempt.centerNorm ?: (500 to 500)
                                tapVdCoordImeSafe(vd, cn.first, cn.second, longPress = true, durationMs = lpDur)
                            } else {
                                tapVdPxImeSafe(vd, centerPx.first, centerPx.second)
                            }
                        } else {
                            if (longPress) a11y.performLongPressPx(centerPx.first.toFloat(), centerPx.second.toFloat(), lpDur, targetDisp)
                            else a11y.performTapPx(centerPx.first, centerPx.second, targetDisp)
                        }
                        if (ok) {
                            awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 75L else 130L)
                            if (vd != null) refreshTopPackageAsync(vd)
                        }
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = ok,
                            summary = if (ok) "✓ Precisely pixel-clicked ${attempt.label}$occNote" else "Failed: gesture click on ${attempt.label} was cancelled",
                            method = attempt.method,
                            escalatedToGesture = true,
                            tappedCoord = attempt.centerNorm,
                        )
                    }
                }
            }

            // Shell UiAutomation / Set-of-Mark fallback when Accessibility is temporarily unavailable or handle came from Shell/SoM!
            val shellNode = shellPrunedNodesByDisplay[targetDisp]?.firstOrNull { it.index == id }
            if (shellNode != null) {
                val nx = shellNode.cx.coerceIn(0, 999)
                val ny = shellNode.cy.coerceIn(0, 999)
                val dispatched = if (vd != null) {
                    if (longPress) vd.injectLongPressNorm(nx, ny, lpDur)
                    else if (shellNode.label.isNotBlank() && vd.performNodeAction(shellNode.label, SolShellUiTree.ACTION_CLICK) == 1) true
                    else vd.injectTapNorm(nx, ny)
                } else if (helperHub.connected.value) {
                    val (rw, rh, _) = resolveVirtualDisplayMetrics()
                    val px = ((nx * (rw - 1)) / 999f).roundToInt()
                    val py = ((ny * (rh - 1)) / 999f).roundToInt()
                    val cmd = if (longPress) "input swipe $px $py $px $py $lpDur" else "input tap $px $py"
                    ai.sol.next.os.SolTouchGuardOverlay.withActivePassThrough {
                        helperHub.runShellCommand(cmd)?.first == 0
                    }
                } else {
                    false
                }
                if (dispatched && vd != null) refreshTopPackageAsync(vd)
                if (dispatched) delay(if (_zeroAnimationActive.value) 55L else 95L)
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = dispatched,
                    summary = if (dispatched) "✓ Precisely clicked #$id \"${shellNode.label}\" @($nx,$ny) via the kernel direct path" else "Failed: click on #$id failed",
                    method = "shell_handle_click",
                    tappedCoord = nx to ny,
                )
            }

            val som = if (cachedSomDisplayId == targetDisp) cachedSomElements[id] else null
            if (som != null) {
                val raw = if (longPress) longPress(som.xNorm, som.yNorm, lpDur) else tap(som.xNorm, som.yNorm)
                val ok = !raw.contains("failed", ignoreCase = true) && !raw.contains("cancel", ignoreCase = true) && !raw.startsWith("OS driver not connected")
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = ok,
                    summary = if (ok) "✓ Visually fine-tuned click on #$id \"${som.label}\" @(${som.xNorm},${som.yNorm})" else raw,
                    method = "som_coord",
                    tappedCoord = som.xNorm to som.yNorm,
                )
            }
            if (text.isNullOrBlank() && (xNorm == null || yNorm == null)) {
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = false,
                    summary = "Element #$id not found (the UI may have updated — re-locate from the latest element table)",
                    method = "missing_handle",
                )
            }
        }

        // Path 2: Text label click (with Send-button contract verification & bilingual aliases)
        if (!text.isNullOrBlank()) {
            val raw = if (longPress) longPressTarget(query = text, durationMs = lpDur) else clickText(text)
            val ok = !raw.startsWith("Not found") && !raw.startsWith("Failed") &&
                !raw.startsWith("Background virtual display not found") && !raw.startsWith("OS driver not connected")
            if (ok) {
                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 75L else 120L)
            }
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = ok,
                summary = raw,
                method = if (longPress) "text_long_press" else "text_click",
            )
        }

        // Path 3: Direct normalized coordinates (e.g. from visual screenshot / 0..999 game ruler grid)
        if (xNorm != null && yNorm != null) {
            val nx = xNorm.coerceIn(0, 999)
            val ny = yNorm.coerceIn(0, 999)
            if (!longPress && isFastGameCanvasActive()) {
                val ok = dispatchFastRawTap(vd, a11y, targetDisp, nx, ny, settleMs = 70L)
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = ok,
                    summary = if (ok) "✓ Precisely clicked game coordinates ($nx,$ny)" else "Failed: click on ($nx,$ny) failed",
                    method = "game_coord_tap",
                    tappedCoord = nx to ny,
                )
            }
            if (!longPress && isDeadTapMasked(nx, ny)) {
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = false,
                    summary = "⚡ Zero-mistap negative-sample block: coordinates ($nx,$ny) have repeatedly not responded and are now blacklisted — use #id, text location, scroll, or ui_inspect(mode=\"crop\") to re-calibrate!",
                    method = "dead_tap_blocked",
                    tappedCoord = nx to ny,
                )
            }
            val raw = if (longPress) longPress(nx, ny, lpDur) else tap(nx, ny)
            val ok = !raw.startsWith("Failed") && !raw.contains("cancel", ignoreCase = true) && !raw.startsWith("OS driver not connected")
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = ok,
                summary = raw,
                method = if (longPress) "coord_long_press" else "coord_tap",
                tappedCoord = nx to ny,
            )
        }

        ai.sol.next.core.agent.GroundedActionResult(
            ok = false,
            summary = "Failed: ui_click is missing id, text, or (x, y) coordinates",
            method = "invalid_args",
        )
    }

    override suspend fun groundedTapSequence(
        points: List<ai.sol.next.core.agent.TapPoint>,
    ): ai.sol.next.core.agent.GroundedActionResult = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        if (points.isEmpty()) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = "Failed: ui_tap_sequence has no valid coordinate points",
                method = "tap_seq_empty",
            )
        }
        val vd = activeOrReconnectVirtualDisplay()
        if (vd == null && handlesInvalidatedOnMain) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = consumeDisplaySwitchSignal()
                    ?: "[DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen — old coordinates are invalid; re-capture the screen before multi-tap.",
                method = "display_switched_guard",
            )
        }
        val a11y = if (vd == null) awaitAccessibilityReady() else SolOsAccessibilityService.instance
        if (vd == null && a11y == null) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = "OS driver not connected",
                method = "tap_seq_disconnected",
            )
        }
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        val clamped = points.take(12)
        val labels = ArrayList<String>(clamped.size)
        for ((idx, pt) in clamped.withIndex()) {
            val nx = pt.xNorm.coerceIn(0, 999)
            val ny = pt.yNorm.coerceIn(0, 999)
            val gap = if (idx < clamped.lastIndex) pt.delayAfterMs.coerceIn(50L, 350L) else 120L
            val ok = dispatchFastRawTap(vd, a11y, targetDisp, nx, ny, settleMs = gap)
            if (!ok) {
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = false,
                    summary = "Multi-tap step ${idx + 1}/${clamped.size} ($nx,$ny) dispatch failed",
                    method = "tap_seq_partial",
                )
            }
            labels += pt.label.ifBlank { "($nx,$ny)" }
        }
        ai.sol.next.core.agent.GroundedActionResult(
            ok = true,
            summary = "⚡ Fast multi-tap of ${labels.size} steps: ${labels.joinToString(" → ")}",
            method = "game_tap_sequence",
            tappedCoord = clamped.last().let { it.xNorm.coerceIn(0, 999) to it.yNorm.coerceIn(0, 999) },
        )
    }

    override suspend fun groundedType(
        id: Int?,
        target: String?,
        text: String,
        clear: Boolean,
        submit: Boolean,
    ): ai.sol.next.core.agent.GroundedActionResult = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd == null && handlesInvalidatedOnMain) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = consumeDisplaySwitchSignal()
                    ?: "[DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen — old input handle is invalid; re-capture the screen before typing.",
                method = "display_switched_guard",
            )
        }
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        val a11y = SolOsAccessibilityService.instance

        if (id != null && a11y != null) {
            // Zero-MotionEvent Direct Set-Text Fast Path on VirtualDisplays (Android 13 anti-IME-theft!):
            // If handle #id is ALREADY a live genuine `isEditable == true` input (not a fake TextView search bar),
            // bypass `attemptGroundedHandleClick` and `injectTapPx` completely so InputDispatcher never steals
            // mTopFocusedDisplayId or collapses Display 0's soft keyboard. Fall back to click + paste ONLY if
            // ACTION_SET_TEXT fails or live readback mismatches!
            if (targetDisp != Display.DEFAULT_DISPLAY) {
                val direct = a11y.tryDirectSetTextOnDisplay(
                    displayId = targetDisp,
                    text = text,
                    clearFirst = clear,
                    preferredHandleId = id,
                )
                if (direct.targetFoundEditable && direct.verified) {
                    if (!submit) {
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = true,
                            summary = "✓ Filled without touch ${direct.label} (${text.length} chars, zero-touch IME-grab protection)",
                            method = "vd_direct_set_text",
                            verifiedReadback = direct.readback,
                        )
                    }
                    val dispatched = submitAfterTypeOnDisplay(vd, a11y, targetDisp, preferredHandleId = id)
                    return@withContext ai.sol.next.core.agent.GroundedActionResult(
                        ok = dispatched,
                        summary = if (dispatched) "✓ Filled without touch ${direct.label} (${text.length} chars) -> submitted" else "Failed: text entered but submit failed",
                        method = "vd_direct_set_text_submit",
                        verifiedReadback = direct.readback,
                    )
                }
            }

            val clickAttempt = a11y.attemptGroundedHandleClick(targetDisp, id, longPress = false, preferEditable = true)
            if (clickAttempt != null) {
                if (!clickAttempt.dispatched && clickAttempt.centerPx != null) {
                    val (px, py) = clickAttempt.centerPx
                    if (vd != null) tapVdPxImeSafe(vd, px, py) else a11y.performTapPx(px, py, targetDisp)
                }
                // Event-driven focus wait WITH fake-search-bar dynamic takeover:
                // Many super-apps (Taobao/Meituan/Xiaohongshu) show a fake TextView search bar that opens a NEW
                // activity with a fresh EditText upon tap. Checking `allowUniqueEditableFallback = true` catches
                // the new live EditText in ~40ms instead of burning an 850ms timeout on the stale handle!
                val deadline = android.os.SystemClock.uptimeMillis() + 650L
                val firstWaitMs = if (isLegacyFocusStealingVd(targetDisp) && clickAttempt.dispatched) 220L else 75L
                var escalated = false
                var firstPass = true
                while (android.os.SystemClock.uptimeMillis() < deadline) {
                    if (a11y.readFocusedInputReadback(targetDisp, preferredHandleId = id, allowUniqueEditableFallback = true).available) break
                    awaitUiChangeEvent(targetDisp, if (firstPass) firstWaitMs else 75L)
                    firstPass = false
                    if (!escalated && !a11y.readFocusedInputReadback(targetDisp, preferredHandleId = id, allowUniqueEditableFallback = true).available && clickAttempt.centerPx != null) {
                        escalated = true
                        val (px, py) = clickAttempt.centerPx
                        if (vd != null) {
                            awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
                            vd.injectTapPx(px, py)
                        } else {
                            a11y.performTapPx(px, py, targetDisp)
                        }
                    }
                }
                val origStillEditable = a11y.readFocusedInputReadback(targetDisp, preferredHandleId = id, allowUniqueEditableFallback = false).available
                val effectiveHandleId = if (origStillEditable) id else null
                val typeOut = typeTextInternal(text, clearFirst = clear, preferredHandleId = effectiveHandleId)
                if (!typeOut.startsWith("✓")) {
                    return@withContext ai.sol.next.core.agent.GroundedActionResult(
                        ok = false,
                        summary = "Failed: $typeOut",
                        method = "handle_type_failed",
                    )
                }
                val readback = a11y.readFocusedInputReadback(targetDisp, preferredHandleId = effectiveHandleId, allowUniqueEditableFallback = true).text
                if (!submit) {
                    return@withContext ai.sol.next.core.agent.GroundedActionResult(
                        ok = true,
                        summary = "✓ Focused ${clickAttempt.label} -> $typeOut",
                        method = "handle_type_verified",
                        verifiedReadback = readback,
                    )
                }
                val dispatched = submitAfterTypeOnDisplay(vd, a11y, targetDisp, preferredHandleId = effectiveHandleId)
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = dispatched,
                    summary = if (dispatched) "✓ Focused ${clickAttempt.label} -> $typeOut -> submitted" else "Failed: text entered but submit failed",
                    method = "handle_type_submit",
                    verifiedReadback = readback,
                )
            }
        }

        // Shell-only #id focus + type fallback when Accessibility is temporarily unavailable
        if (id != null && a11y == null) {
            val shellHit = shellPrunedNodesByDisplay[targetDisp]?.firstOrNull { it.index == id }
            val somHit = if (cachedSomDisplayId == targetDisp) cachedSomElements[id] else null
            val cx = shellHit?.cx ?: somHit?.xNorm
            val cy = shellHit?.cy ?: somHit?.yNorm
            val lbl = shellHit?.label ?: somHit?.label ?: "#$id"
            if (cx != null && cy != null) {
                val tapped = if (vd != null) {
                    vd.injectTapNorm(cx, cy)
                } else if (helperHub.connected.value) {
                    val (rw, rh, _) = resolveVirtualDisplayMetrics()
                    val px = ((cx.coerceIn(0, 999) * (rw - 1)) / 999f).roundToInt()
                    val py = ((cy.coerceIn(0, 999) * (rh - 1)) / 999f).roundToInt()
                    ai.sol.next.os.SolTouchGuardOverlay.withActivePassThrough {
                        helperHub.runShellCommand("input tap $px $py")?.first == 0
                    }
                } else {
                    false
                }
                if (tapped) {
                    val deadline = android.os.SystemClock.uptimeMillis() + 320L
                    while (android.os.SystemClock.uptimeMillis() < deadline) {
                        val fTxt = runCatching { helperHub.currentShell()?.readFocusedInputText(targetDisp) }.getOrNull()
                        if (fTxt != null) break
                        delay(35L)
                    }
                    val typeOut = typeTextInternal(text, clearFirst = clear, preferredHandleId = null)
                    if (!typeOut.startsWith("✓")) {
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = false,
                            summary = "Failed: $typeOut",
                            method = "shell_handle_type_failed",
                        )
                    }
                    val readback = runCatching { helperHub.currentShell()?.readFocusedInputText(targetDisp) }.getOrNull().orEmpty()
                    if (!submit) {
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = true,
                            summary = "✓ Focused #$id \"$lbl\" -> $typeOut",
                            method = "shell_handle_type_verified",
                            verifiedReadback = readback,
                        )
                    }
                    val preFrame = vd?.currentFrameSignature().orEmpty()
                    var submitted = if (vd != null) vd.injectKey(KeyEvent.KEYCODE_ENTER)
                    else helperHub.runShellCommand("input keyevent 66")?.first == 0
                    if (submitted) {
                        delay(if (_zeroAnimationActive.value) 110L else 180L)
                        val postFrame = vd?.currentFrameSignature().orEmpty()
                        if (preFrame.isNotEmpty() && postFrame == preFrame) {
                            clickSearchSubmitButton(vd, null, targetDisp)
                        }
                    } else {
                        submitted = clickSearchSubmitButton(vd, null, targetDisp)
                    }
                    return@withContext ai.sol.next.core.agent.GroundedActionResult(
                        ok = submitted,
                        summary = if (submitted) "✓ Focused #$id \"$lbl\" -> $typeOut -> submitted" else "Failed: text entered but submit failed",
                        method = "shell_handle_type_submit",
                        verifiedReadback = readback,
                    )
                }
            }
        }

        val fallbackQuery = target?.trim().orEmpty()
        val raw = if (fallbackQuery.isNotBlank() || submit) {
            clickAndType(fallbackQuery, text, submit = submit, clearFirst = clear)
        } else {
            typeText(text, clearFirst = clear)
        }
        val ok = !raw.startsWith("Failed") && !raw.startsWith("Not found") && !raw.startsWith("OS driver not connected")
        if (ok && submit) {
            awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 100L else 220L)
        }
        ai.sol.next.core.agent.GroundedActionResult(
            ok = ok,
            summary = raw,
            method = if (raw.startsWith("⚡ Filled without touch")) "vd_direct_set_text" else "click_and_type",
            verifiedReadback = a11y?.readFocusedInputReadback(
                displayId = targetDisp,
                allowUniqueEditableFallback = targetDisp != Display.DEFAULT_DISPLAY,
            )?.text.orEmpty(),
        )
    }

    override suspend fun groundedScroll(
        direction: String,
        id: Int?,
        findText: String?,
        maxPages: Int,
    ): ai.sol.next.core.agent.GroundedActionResult = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd == null && handlesInvalidatedOnMain) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = consumeDisplaySwitchSignal()
                    ?: "[DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen — re-capture the screen before scrolling.",
                method = "display_switched_guard",
            )
        }
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        if (vd != null) {
            SolOsAccessibilityService.registerVirtualDisplayGeometry(vd.displayId, vd.width, vd.height)
        }
        val a11y = SolOsAccessibilityService.instance
        val dir = direction.trim().lowercase().ifBlank { "down" }
        val expW = vd?.width
        val expH = vd?.height
        val modeTag = if (vd != null) "background_virtual_display" else "main_display"

        // Deterministic multi-page scroll-and-find stopping immediately on match OR scroll edge!
        if (!findText.isNullOrBlank()) {
            val clean = findText.trim()
            val pages = maxPages.coerceIn(1, 6)
            for (page in 0..pages) {
                val clickRes = clickText(clean)
                if (!clickRes.startsWith("Not found") && !clickRes.startsWith("Background virtual display not found") && !clickRes.startsWith("OS driver not connected")) {
                    return@withContext ai.sol.next.core.agent.GroundedActionResult(
                        ok = true,
                        summary = if (page == 0) clickRes else "✓ Found and clicked after scrolling $page screens: $clickRes",
                        method = "grounded_scroll_find",
                        scrollState = if (page == 0) "" else "MOVED",
                    )
                }
                if (page < pages) {
                    val beforeSnap = a11y?.captureGroundedUiSnapshot(targetDisp, modeTag, expW, expH)
                    val beforeFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
                    val beforeFrame = vd?.currentFrameSignature().orEmpty()
                    val (scrolled, usedNativeScroll) = performSingleGroundedScroll(vd, a11y, targetDisp, dir, id)
                    if (vd != null) vd.requestImmediateFrame()
                    awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 260L)
                    var afterSnap = a11y?.captureGroundedUiSnapshot(targetDisp, modeTag, expW, expH)
                    var afterFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
                    var afterFrame = vd?.currentFrameSignature().orEmpty()
                    var pageMoved = scrolled && didScrollMovePage(beforeSnap, afterSnap, beforeFp, afterFp, beforeFrame, afterFrame)
                    // Escalate silent ACTION_SCROLL_FORWARD no-ops (WebView/Compose/nested lists) to zero-overshoot physical drag!
                    if (!pageMoved && usedNativeScroll) {
                        val dragged = performControlledScrollDrag(dir)
                        if (dragged) {
                            if (vd != null) vd.requestImmediateFrame()
                            awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 260L)
                            afterSnap = a11y?.captureGroundedUiSnapshot(targetDisp, modeTag, expW, expH)
                            afterFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
                            afterFrame = vd?.currentFrameSignature().orEmpty()
                            pageMoved = didScrollMovePage(beforeSnap, afterSnap, beforeFp, afterFp, beforeFrame, afterFrame)
                        }
                    }
                    if (!pageMoved) {
                        return@withContext ai.sol.next.core.agent.GroundedActionResult(
                            ok = false,
                            summary = "Reached the list edge — \"$clean\" not found (scrolled ${page + 1} times)",
                            method = "grounded_scroll_edge",
                            scrollState = "AT_EDGE",
                        )
                    }
                }
            }
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = "Still not found after scrolling $pages screens: \"$clean\"",
                method = "grounded_scroll_miss",
                scrollState = "MOVED",
            )
        }

        val beforeSnap = a11y?.captureGroundedUiSnapshot(targetDisp, modeTag, expW, expH)
        val beforeFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
        val beforeFrame = vd?.currentFrameSignature().orEmpty()
        val (firstScrolled, usedNativeScroll) = performSingleGroundedScroll(vd, a11y, targetDisp, dir, id)
        if (vd != null) vd.requestImmediateFrame()
        awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 260L)
        var afterSnap = a11y?.captureGroundedUiSnapshot(targetDisp, modeTag, expW, expH)
        var afterFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
        var afterFrame = vd?.currentFrameSignature().orEmpty()
        var moved = firstScrolled && didScrollMovePage(beforeSnap, afterSnap, beforeFp, afterFp, beforeFrame, afterFrame)
        var escalated = false
        // Auto-escalate silent Accessibility scroll no-ops to zero-overshoot physical drag
        if (!moved && usedNativeScroll) {
            val dragged = performControlledScrollDrag(dir)
            if (dragged) {
                escalated = true
                if (vd != null) vd.requestImmediateFrame()
                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 260L)
                afterSnap = a11y?.captureGroundedUiSnapshot(targetDisp, modeTag, expW, expH)
                afterFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
                afterFrame = vd?.currentFrameSignature().orEmpty()
                moved = didScrollMovePage(beforeSnap, afterSnap, beforeFp, afterFp, beforeFrame, afterFrame)
            }
        }
        val state = if (moved) "MOVED" else "AT_EDGE"
        ai.sol.next.core.agent.GroundedActionResult(
            ok = firstScrolled || escalated,
            summary = if (moved) "✓ Scrolled $dir (content moved)" else "Scrolled $dir (reached the list edge)",
            method = if (escalated) "grounded_scroll_swipe_escalated" else "grounded_scroll",
            escalatedToGesture = escalated,
            scrollState = state,
        )
    }

    override suspend fun groundedScrollCollect(
        direction: String,
        maxPages: Int,
        stopText: String?,
    ): ai.sol.next.core.agent.GroundedActionResult = withContext(Dispatchers.IO) {
        invalidateTreeCache()
        val vd = activeOrReconnectVirtualDisplay()
        if (vd == null && handlesInvalidatedOnMain) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = consumeDisplaySwitchSignal()
                    ?: "[DISPLAY_SWITCHED_TO_MAIN] Background virtual display disconnected, switched to main screen — re-capture the screen before collecting.",
                method = "display_switched_guard",
            )
        }
        val targetDisp = vd?.displayId ?: activeLocalBgDisplayId()
        val a11y = SolOsAccessibilityService.instance
        if (vd == null && a11y == null) {
            return@withContext ai.sol.next.core.agent.GroundedActionResult(
                ok = false,
                summary = "OS driver not connected",
                method = "scroll_collect_disconnected",
            )
        }
        val dir = direction.trim().lowercase().ifBlank { "down" }
        val pages = maxPages.coerceIn(1, 6)
        val stopNeedle = stopText?.trim().orEmpty()
        val navNoise = setOf("返回", "首页", "我的", "个人中心", "消息", "聊天", "搜索", "分享", "更多", "关闭", "确定", "取消", "全部")
        val seenLines = LinkedHashSet<String>()
        val pageDigests = mutableListOf<String>()
        var hitStop = false
        var hitEdge = false

        fun collectFromSnap(snap: ai.sol.next.core.agent.UiSnapshot?, pageIdx: Int): Boolean {
            if (snap == null) return false
            val newlyAdded = mutableListOf<String>()
            var matchedStop = false
            for (el in snap.elements) {
                val txt = el.displayName.replace('\n', ' ').trim()
                if (txt.length < 2 || txt in navNoise) continue
                if (stopNeedle.isNotEmpty() && txt.contains(stopNeedle, ignoreCase = true)) {
                    matchedStop = true
                }
                if (seenLines.add(txt)) {
                    newlyAdded += txt.take(72)
                }
            }
            if (newlyAdded.isNotEmpty()) {
                pageDigests += "[Page ${pageIdx}]" + newlyAdded.take(18).joinToString(" | ").take(460)
            }
            return matchedStop
        }

        var prevSnap = captureGroundedSnapshot(includeAnnotatedImage = false, encodeImage = false)
        var prevFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
        var prevFrame = vd?.currentFrameSignature().orEmpty()
        if (collectFromSnap(prevSnap, 1)) {
            hitStop = true
        }
        var scrolledCount = 0
        if (!hitStop) {
            for (p in 1..pages) {
                val (scrolled, usedNative) = performSingleGroundedScroll(vd, a11y, targetDisp, dir, null)
                if (vd != null) vd.requestImmediateFrame()
                awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 120L else 240L)
                var nextSnap = captureGroundedSnapshot(includeAnnotatedImage = false, encodeImage = false)
                var nextFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
                var nextFrame = vd?.currentFrameSignature().orEmpty()
                var moved = scrolled && didScrollMovePage(prevSnap, nextSnap, prevFp, nextFp, prevFrame, nextFrame)
                if (!moved && usedNative) {
                    val dragged = performControlledScrollDrag(dir)
                    if (dragged) {
                        if (vd != null) vd.requestImmediateFrame()
                        awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 130L else 260L)
                        nextSnap = captureGroundedSnapshot(includeAnnotatedImage = false, encodeImage = false)
                        nextFp = a11y?.captureLiveStateFingerprint(targetDisp).orEmpty()
                        nextFrame = vd?.currentFrameSignature().orEmpty()
                        moved = didScrollMovePage(prevSnap, nextSnap, prevFp, nextFp, prevFrame, nextFrame)
                    }
                }
                if (!moved) {
                    hitEdge = true
                    break
                }
                scrolledCount++
                prevSnap = nextSnap
                prevFp = nextFp
                prevFrame = nextFrame
                if (collectFromSnap(nextSnap, scrolledCount + 1)) {
                    hitStop = true
                    break
                }
            }
        }
        val statusTag = when {
            hitStop -> "Stopped on stop-word \"$stopNeedle\""
            hitEdge -> "Stopped at the list edge"
            else -> "Completed $scrolledCount screens of continuous collection"
        }
        val body = buildString {
            append("⚡ Batch scroll collection done (${scrolledCount + 1} screens · ${seenLines.size} unique lines captured · $statusTag)")
            if (pageDigests.isNotEmpty()) {
                append('\n').append(pageDigests.joinToString("\n").take(2_400))
            }
        }
        ai.sol.next.core.agent.GroundedActionResult(
            ok = true,
            summary = body,
            method = "grounded_scroll_collect",
            scrollState = if (hitEdge) "AT_EDGE" else if (scrolledCount > 0) "MOVED" else "",
        )
    }

    private suspend fun performSingleGroundedScroll(
        vd: SolVirtualDisplay?,
        a11y: SolOsAccessibilityService?,
        targetDisp: Int,
        dir: String,
        id: Int?,
    ): Pair<Boolean, Boolean> {
        if (a11y?.performGroundedScrollOnDisplay(targetDisp, dir, id) == true) {
            return true to true
        }
        // Always try Shell UiAutomation pure ACTION_SCROLL_* before falling back to MotionEvent drag
        // (avoids unnecessary Android 13 InputDispatcher focus theft & Display 0 IME collapse!).
        if (vd != null && (dir == "down" || dir == "up")) {
            val act = if (dir == "down") SolShellUiTree.ACTION_SCROLL_FORWARD else SolShellUiTree.ACTION_SCROLL_BACKWARD
            if (vd.performNodeAction(null, act) == 1) {
                return true to true
            }
        }
        if (vd != null) awaitDisplay0TypingPauseIfLegacyVd(vd.displayId)
        return performControlledScrollDrag(dir) to false
    }

    /**
     * Zero-Overshoot Controlled Scroll Drag (`holdMs = 0, moveMs = 290, settleMs = 90`):
     * Holds stationary at the endpoint for `90ms` before `ACTION_UP` so `VelocityTracker` measures `0.0 px/s`
     * release velocity — eliminating `OverScroller.fling()` multi-page overshoot AND Android 12+ edge-stretch bounce!
     */
    private suspend fun performControlledScrollDrag(dir: String): Boolean {
        val (x1, y1, x2, y2) = when (dir) {
            "up" -> listOf(500, 310, 500, 730)
            "left" -> listOf(200, 500, 820, 500)
            "right" -> listOf(820, 500, 200, 500)
            else -> listOf(500, 730, 500, 310)
        }
        val vd = activeVirtualDisplay()
        if (vd != null) {
            val ok = vd.injectDragNorm(x1 = x1, y1 = y1, x2 = x2, y2 = y2, holdMs = 0L, moveMs = 290L, settleMs = 90L)
            refreshTopPackageAsync(vd)
            return ok
        }
        val a11y = awaitAccessibilityReady(350L)
        if (a11y != null) {
            val out = a11y.performDragNorm(x1, y1, x2, y2, holdMs = 0L, moveMs = 290L, settleMs = 90L, displayId = activeLocalBgDisplayId())
            return !out.contains("failed", ignoreCase = true) && !out.contains("cancel", ignoreCase = true)
        }
        val out = swipe(x1, y1, x2, y2, 340L)
        return !out.contains("failed", ignoreCase = true) && !out.contains("cancel", ignoreCase = true) && !out.startsWith("OS driver not connected")
    }

    /**
     * Detects genuine list movement vs `AT_EDGE` reliably across RecyclerView, Jetpack Compose LazyColumn, and WebView:
     *  1. Checks `SolUiStateDiff` (added/removed items, 2+ shifted items, state/hash changes)
     *  2. Checks single-card / duplicate-button bounds shift (`>= 22` norm units) for tall LazyColumn cards
     *  3. Checks live content+position fingerprint (`captureLiveStateFingerprint`)
     *  4. On WebView / sparse / Shell-only screens, checks 64-bit frame `dHash` Hamming distance `>= 2`
     *     (while ignoring 1-bit cursor/animation noise on rich native RecyclerViews at true edge!).
     */
    private fun didScrollMovePage(
        beforeSnap: ai.sol.next.core.agent.UiSnapshot?,
        afterSnap: ai.sol.next.core.agent.UiSnapshot?,
        beforeFp: String,
        afterFp: String,
        beforeFrame: String,
        afterFrame: String,
    ): Boolean {
        if (beforeFp.isNotEmpty() && afterFp.isNotEmpty() && beforeFp != afterFp) return true
        if (beforeSnap != null && afterSnap != null) {
            if (ai.sol.next.core.agent.SolUiStateDiff.compute(beforeSnap, afterSnap).changed) return true
            if (hasSingleOrDuplicateItemBoundsShift(beforeSnap.elements, afterSnap.elements)) return true
            val isWebOrSparse = beforeSnap.isSparseOrVisual || afterSnap.isSparseOrVisual || beforeSnap.nativeElementCount < 4
            if (isWebOrSparse && beforeFrame.isNotEmpty() && afterFrame.isNotEmpty()) {
                val dist = ai.sol.next.core.graph.SolActionContractVerifier.dHashHammingDistance(beforeFrame, afterFrame)
                return if (dist >= 0) dist >= 2 else beforeFrame != afterFrame
            }
            return false
        }
        if (beforeFrame.isNotEmpty() && afterFrame.isNotEmpty()) {
            val dist = ai.sol.next.core.graph.SolActionContractVerifier.dHashHammingDistance(beforeFrame, afterFrame)
            return if (dist >= 0) dist >= 2 else beforeFrame != afterFrame
        }
        return beforeFp.isEmpty() && beforeSnap == null
    }

    private fun hasSingleOrDuplicateItemBoundsShift(
        before: List<ai.sol.next.core.agent.UiElement>,
        after: List<ai.sol.next.core.agent.UiElement>,
    ): Boolean {
        if (before.isEmpty() || after.isEmpty()) return false
        for (cur in after) {
            if (cur.scrollable) continue
            val key = cur.label.ifBlank { cur.resourceId }
            if (key.isBlank()) continue
            val candidates = before.filter { !it.scrollable && (it.label.ifBlank { it.resourceId }) == key && it.role == cur.role }
            if (candidates.size == 1) {
                val prev = candidates[0]
                if (kotlin.math.abs(cur.bounds.centerY - prev.bounds.centerY) >= 22 ||
                    kotlin.math.abs(cur.bounds.centerX - prev.bounds.centerX) >= 22
                ) {
                    return true
                }
            }
        }
        return false
    }

    override suspend fun groundedNavigate(action: String): ai.sol.next.core.agent.GroundedActionResult =
        withContext(Dispatchers.IO) {
            val clean = action.trim().lowercase()
            if (clean == "wait") {
                val targetDisp = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
                if (isFastGameCanvasActive()) {
                    delay(900L)
                } else {
                    awaitUiChangeEvent(targetDisp, 650L)
                }
                return@withContext ai.sol.next.core.agent.GroundedActionResult(
                    ok = true,
                    summary = "✓ Waited for the UI to stabilize",
                    method = "wait",
                )
            }
            val out = globalAction(clean)
            val targetDisp = activeVirtualDisplay()?.displayId ?: activeLocalBgDisplayId()
            awaitUiChangeEvent(targetDisp, if (_zeroAnimationActive.value) 100L else 220L)
            val ok = !out.contains("failed", ignoreCase = true) && !out.startsWith("Failed") && !out.startsWith("OS driver not connected")
            ai.sol.next.core.agent.GroundedActionResult(
                ok = ok,
                summary = out,
                method = clean,
            )
        }

    override suspend fun phoneCallDial(
        number: String,
        simId: String?,
        goal: String,
        questions: List<String>,
        constraints: String,
        context: String,
    ): String {
        return "AI phone call module removed in this fork"
    }

    override suspend fun phoneCallAnswer(callId: String): String =
        "AI phone call module removed in this fork" 

    override suspend fun phoneCallHangup(callId: String): String =
        "AI phone call module removed in this fork" 

    override suspend fun phoneCallTakeover(): String =
        "AI phone call module removed in this fork" 

    private fun clickSearchSubmitButtonPureA11y(
        vd: SolVirtualDisplay?,
        a11y: SolOsAccessibilityService?,
        targetDisp: Int,
    ): Boolean {
        val searchLabels = listOf("搜索", "Search", "前往", "Go")
        if (a11y?.performPureClickTextCandidatesOnDisplay(targetDisp, searchLabels) != null) return true
        if (vd != null) {
            for (lbl in searchLabels) {
                if (vd.performNodeAction(lbl, SolShellUiTree.ACTION_CLICK) == 1) return true
            }
        }
        return false
    }

    private suspend fun clickSearchSubmitButton(
        vd: SolVirtualDisplay?,
        a11y: SolOsAccessibilityService?,
        targetDisp: Int,
    ): Boolean {
        if (clickSearchSubmitButtonPureA11y(vd, a11y, targetDisp)) return true
        val searchLabels = listOf("搜索", "Search", "前往", "Go")
        if (vd != null && a11y != null) {
            for (lbl in searchLabels) {
                val px = a11y.findTextCenterPxOnDisplay(targetDisp, lbl)
                if (px != null && vd.injectTapPx(px.first, px.second)) return true
            }
        }
        return a11y?.performClickTextCandidates(searchLabels, displayId = targetDisp) != null
    }

    private fun refreshTopPackageAsync(vd: SolVirtualDisplay) {
        topPkgExecutor.execute {
            runCatching {
                val top = vd.topPackage()
                if (top.isNotBlank()) {
                    onVirtualStateChanged(true, top)
                    SolDualMindTelemetry.global.setBackgroundDisplayActive(true, top)
                }
            }
        }
    }

    companion object {
        private const val TAG = "SolDualDisplayDriver"
        private val BOUNDS_REGEX = Regex("""\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")
        private val LOADING_SKELETON_REGEX = Regex(
            """^(?:加载中|正在加载|请稍候|请稍等|拼命加载中|努力加载中|loading|please wait)[.。…]*$""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Detects transient cold-start / loading-spinner frames (non-game screens with <= 3 elements or
         * exclusively loading labels) so we perform one bounded event-driven settle wait instead of
         * burning an entire 2-second LLM turn on an empty loading indicator.
         */
        internal fun isTransientLoadingSnapshot(snap: ai.sol.next.core.agent.UiSnapshot?): Boolean {
            if (snap == null || snap.isGameOrCanvas) return false
            if (snap.focusedInput != null) return false
            if (snap.elements.isEmpty()) return true
            val labels = snap.elements.map { it.displayName.trim() }.filter { it.isNotEmpty() }
            if (labels.isEmpty()) return snap.elements.size <= 3
            return labels.size <= 3 && labels.all { LOADING_SKELETON_REGEX.matches(it) }
        }

        internal data class SemanticDeepLink(
            val primaryAction: String,
            val uri: String? = null,
            val fallbackAction: String? = null,
            val fallbackUri: String? = null,
        )

        internal val SUPPORTED_SEMANTIC_KINDS: Set<String> = setOf(
            "settings",
            "about",
            "device",
            "battery",
            "wifi",
            "bluetooth",
            "storage",
            "display",
            "sound",
            "apps",
            "notifications",
            "alarm",
            "timer",
            "calendar",
            "contact",
            "contacts",
            "dial",
            "sms",
            "url",
            "camera",
        )

        private val REFLEX_POPUP_DISMISS_TERMS = listOf(
            "While using the app", "Allow", "仅在使用中允许", "始终允许", "允许",
            "Got it", "知道了", "我知道了", "Skip", "跳过", "Not now",
            "以后再说", "稍后再说", "暂不更新", "暂不升级", "暂不开通", "暂不开启",
        )

        private val BILINGUAL_UI_SYNONYMS: List<List<String>> = listOf(
            listOf("关于手机", "关于本机", "关于设备", "About emulated device", "About phone", "About device"),
            listOf("显示", "显示与亮度", "Display"),
            listOf("深色主题", "深色模式", "暗色模式", "Dark theme", "Dark mode"),
            listOf("电池", "Battery"),
            listOf("网络", "网络和互联网", "WLAN", "Wi-Fi", "Network & internet", "Internet"),
            listOf("蓝牙", "已连接的设备", "Bluetooth", "Connected devices"),
            listOf("存储", "存储空间", "Storage"),
            listOf("声音", "声音与振动", "Sound & vibration", "Sound"),
            listOf("应用", "应用管理", "Apps"),
            listOf("通知", "Notifications"),
            listOf("系统", "System"),
            listOf("时钟", "Clock"),
            listOf("闹钟", "Alarm", "Alarms"),
            listOf("计时器", "Timer"),
            listOf("保存", "完成", "Save", "Done"),
            listOf("确定", "好的", "OK", "Confirm"),
            listOf("取消", "Cancel"),
            listOf("添加", "新建", "Add", "Create", "New"),
            listOf("搜索", "搜索设置", "Search Settings", "Search"),
            listOf("返回", "Back", "Navigate up"),
            listOf("设置", "Settings"),
        )

        internal fun expandBilingualUiQueries(raw: String): List<String> {
            val clean = raw.trim()
            if (clean.isEmpty() || clean.startsWith("#") || clean.startsWith("[")) return listOf(clean)
            val out = LinkedHashSet<String>()
            out += clean
            for (group in BILINGUAL_UI_SYNONYMS) {
                if (group.any { it.equals(clean, ignoreCase = true) || clean.contains(it, ignoreCase = true) && it.length >= 2 }) {
                    out.addAll(group)
                }
            }
            return out.toList()
        }

        private val TIME_HH_MM_REGEX = Regex("""(\d{1,2})\s*[:：点时]\s*(\d{1,2})?""")
        private val DURATION_UNIT_REGEX = Regex("""(\d+)\s*(小时|时|h|hr|分钟|分|m|min|秒|s|sec)?""", RegexOption.IGNORE_CASE)

        internal fun buildSemanticExtras(kind: String, target: String, silentBackground: Boolean = false): Bundle? {
            val k = kind.trim().lowercase()
            val t = target.trim()
            if (t.isEmpty()) return null
            val b = Bundle()
            when (k) {
                "alarm" -> {
                    val m = TIME_HH_MM_REGEX.find(t)
                    if (m != null) {
                        var h = (m.groupValues[1].toIntOrNull() ?: 8).coerceIn(0, 23)
                        val min = (m.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
                        val lower = t.lowercase()
                        if ((lower.contains("pm") || lower.contains("下午") || lower.contains("晚上")) && h in 1..11) {
                            h += 12
                        }
                        b.putInt(AlarmClock.EXTRA_HOUR, h)
                        b.putInt(AlarmClock.EXTRA_MINUTES, min)
                        b.putBoolean(AlarmClock.EXTRA_SKIP_UI, silentBackground)
                        val parts = t.split('|', '｜').map(String::trim).filter(String::isNotEmpty)
                        val label = if (parts.size >= 2) {
                            parts.drop(1).joinToString(" ")
                        } else {
                            t.replace(m.value, "")
                                .replace(Regex("""(am|pm|早上|上午|下午|晚上|每天|备注|标签|[:：|｜])""", RegexOption.IGNORE_CASE), "")
                                .trim()
                        }
                        if (label.isNotEmpty()) b.putString(AlarmClock.EXTRA_MESSAGE, label)
                    }
                }
                "timer" -> {
                    val parts = t.split('|', '｜').map(String::trim).filter(String::isNotEmpty)
                    val durPart = parts.firstOrNull().orEmpty()
                    var totalSec = 0
                    for (m in DURATION_UNIT_REGEX.findAll(durPart)) {
                        val v = m.groupValues[1].toIntOrNull() ?: continue
                        val u = m.groupValues[2].lowercase()
                        totalSec += when {
                            u in setOf("小时", "时", "h", "hr") -> v * 3600
                            u in setOf("分钟", "分", "m", "min") -> v * 60
                            else -> v
                        }
                    }
                    if (totalSec > 0) {
                        b.putInt(AlarmClock.EXTRA_LENGTH, totalSec.coerceIn(1, 86_400))
                        b.putBoolean(AlarmClock.EXTRA_SKIP_UI, silentBackground)
                        val label = parts.drop(1).joinToString(" ").trim()
                        if (label.isNotEmpty()) b.putString(AlarmClock.EXTRA_MESSAGE, label)
                    }
                }
                "calendar" -> {
                    val parts = t.split('|', '｜').map(String::trim).filter(String::isNotEmpty)
                    parts.firstOrNull()?.let { b.putString(CalendarContract.Events.TITLE, it) }
                }
                "contact", "contacts" -> {
                    b.putString("__sol_mime_type__", ContactsContract.RawContacts.CONTENT_TYPE)
                    val parts = t.split('|', '｜').map(String::trim).filter(String::isNotEmpty)
                    parts.getOrNull(0)?.let { b.putString(ContactsContract.Intents.Insert.NAME, it) }
                    parts.getOrNull(1)?.let { b.putString(ContactsContract.Intents.Insert.PHONE, sanitizePhoneAddress(it)) }
                }
                "sms" -> {
                    val parts = t.split('|', '｜').map(String::trim).filter(String::isNotEmpty)
                    if (parts.size >= 2) b.putString("sms_body", parts.drop(1).joinToString(" "))
                }
            }
            return if (b.isEmpty) null else b
        }

        private val MAIN_DIRECT_FALLBACK_KINDS: Set<String> = setOf(
            "about",
            "device",
            "storage",
            "display",
            "sound",
            "apps",
            "notifications",
            "calendar",
            "contact",
            "contacts",
            "sms",
        )

        internal fun resolveSemanticDeepLink(kind: String, target: String = ""): SemanticDeepLink? {
            val k = kind.trim().lowercase()
            val t = target.trim()
            return when (k) {
                "settings" -> SemanticDeepLink(Settings.ACTION_SETTINGS)
                "about", "device", "device_info" -> SemanticDeepLink(Settings.ACTION_DEVICE_INFO_SETTINGS, fallbackAction = Settings.ACTION_SETTINGS)
                "battery" -> SemanticDeepLink(Intent.ACTION_POWER_USAGE_SUMMARY, fallbackAction = Settings.ACTION_BATTERY_SAVER_SETTINGS)
                "wifi" -> SemanticDeepLink(Settings.ACTION_WIFI_SETTINGS)
                "bluetooth" -> SemanticDeepLink(Settings.ACTION_BLUETOOTH_SETTINGS)
                "storage" -> SemanticDeepLink(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                "display" -> SemanticDeepLink(Settings.ACTION_DISPLAY_SETTINGS)
                "sound" -> SemanticDeepLink(Settings.ACTION_SOUND_SETTINGS)
                "apps" -> SemanticDeepLink(Settings.ACTION_APPLICATION_SETTINGS)
                "notifications" -> {
                    val wantsListener = t.contains("listener", ignoreCase = true) || t.contains("监听") || t.contains("权限")
                    if (wantsListener) {
                        SemanticDeepLink(
                            primaryAction = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                            fallbackAction = Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                        )
                    } else {
                        SemanticDeepLink(
                            primaryAction = Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                            fallbackAction = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                        )
                    }
                }
                "alarm" -> if (t.isNotEmpty()) {
                    SemanticDeepLink(
                        primaryAction = AlarmClock.ACTION_SET_ALARM,
                        fallbackAction = AlarmClock.ACTION_SHOW_ALARMS,
                    )
                } else {
                    SemanticDeepLink(
                        primaryAction = AlarmClock.ACTION_SHOW_ALARMS,
                        fallbackAction = AlarmClock.ACTION_SET_ALARM,
                    )
                }
                "timer" -> if (t.isNotEmpty()) {
                    SemanticDeepLink(
                        primaryAction = AlarmClock.ACTION_SET_TIMER,
                        fallbackAction = AlarmClock.ACTION_SHOW_TIMERS,
                    )
                } else {
                    SemanticDeepLink(
                        primaryAction = AlarmClock.ACTION_SHOW_TIMERS,
                        fallbackAction = AlarmClock.ACTION_SET_TIMER,
                    )
                }
                "calendar" -> if (t.isNotEmpty()) {
                    SemanticDeepLink(
                        primaryAction = Intent.ACTION_INSERT,
                        uri = "content://com.android.calendar/events",
                        fallbackAction = Intent.ACTION_VIEW,
                        fallbackUri = "content://com.android.calendar/time",
                    )
                } else {
                    SemanticDeepLink(
                        primaryAction = Intent.ACTION_VIEW,
                        uri = "content://com.android.calendar/time",
                        fallbackAction = Intent.ACTION_INSERT,
                        fallbackUri = "content://com.android.calendar/events",
                    )
                }
                "contact", "contacts" -> SemanticDeepLink(
                    primaryAction = ContactsContract.Intents.Insert.ACTION,
                    uri = null,
                    fallbackAction = Intent.ACTION_VIEW,
                    fallbackUri = "content://${ContactsContract.AUTHORITY}/contacts",
                )
                "dial" -> {
                    val num = sanitizePhoneAddress(t)
                    SemanticDeepLink(Intent.ACTION_DIAL, uri = "tel:$num")
                }
                "sms" -> {
                    val num = sanitizePhoneAddress(t.substringBefore('|').substringBefore('｜'))
                    SemanticDeepLink(Intent.ACTION_SENDTO, uri = "smsto:$num")
                }
                "url" -> {
                    val url = when {
                        t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true) -> t
                        t.isNotEmpty() -> "https://$t"
                        else -> "https://www.google.com"
                    }
                    SemanticDeepLink(Intent.ACTION_VIEW, uri = url)
                }
                "camera" -> SemanticDeepLink(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                else -> null
            }
        }

        internal fun hasMeaningfulUiTree(a11yDump: String?): Boolean {
            if (a11yDump.isNullOrBlank()) return false
            return a11yDump.lineSequence().count { it.isNotBlank() } > 1
        }

        private fun sanitizePhoneAddress(raw: String): String =
            raw.filter { it.isDigit() || it in "+#*,-" }

        private fun parseNodeElements(xml: String): List<Element> {
            val trimmed = xml.trim()
            if (trimmed.isEmpty()) return emptyList()
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
            val nodes = doc.getElementsByTagName("node")
            val result = ArrayList<Element>(nodes.length)
            for (i in 0 until nodes.length) {
                val item = nodes.item(i)
                if (item is Element) result += item
            }
            return result
        }

        internal fun parseUiXmlToSummary(
            xml: String,
            width: Int,
            height: Int,
            displayId: Int,
            topPkg: String,
        ): String {
            if (xml.isBlank()) return ""
            val lines = mutableListOf<String>()
            lines += "mode=background_virtual_display display=$displayId foreground=$topPkg screen=${width}x${height}"
            runCatching {
                for (el in parseNodeElements(xml)) {
                    if (lines.size >= 46) break
                    val isPwd = el.getAttribute("password") == "true"
                    if (isPwd) continue
                    val text = el.getAttribute("text").orEmpty().trim()
                    val desc = el.getAttribute("content-desc").orEmpty().trim()
                    val label = text.ifEmpty { desc }
                    val bounds = el.getAttribute("bounds").orEmpty()
                    if (label.isNotEmpty() && bounds.isNotEmpty()) {
                        val center = parseBoundsCenterNorm(bounds, width, height)
                        if (center != null) {
                            val clickable = el.getAttribute("clickable") == "true"
                            val clazz = el.getAttribute("class").orEmpty()
                            val tag = when {
                                clazz.contains("EditText", ignoreCase = true) -> "INPUT"
                                clickable -> "CLICK"
                                else -> "TXT"
                            }
                            lines += "[$tag] \"${label.take(40)}\" @(${center.first},${center.second})"
                        }
                    }
                }
            }
            return if (lines.size > 1) lines.joinToString("\n") else ""
        }

        internal fun findTextCenterInXml(
            xml: String,
            query: String,
            width: Int,
            height: Int,
        ): Pair<Int, Int>? {
            if (xml.isBlank() || query.isBlank()) return null
            var bestScore = -1
            var bestCenter: Pair<Int, Int>? = null
            runCatching {
                for (el in parseNodeElements(xml)) {
                    val isPwd = el.getAttribute("password") == "true"
                    if (isPwd) continue
                    val text = el.getAttribute("text").orEmpty().trim()
                    val desc = el.getAttribute("content-desc").orEmpty().trim()
                    val score = when {
                        text.equals(query, ignoreCase = true) || desc.equals(query, ignoreCase = true) -> 100
                        text.contains(query, ignoreCase = true) || desc.contains(query, ignoreCase = true) -> 70
                        else -> -1
                    }
                    if (score > 0) {
                        val clickableBoost = if (el.getAttribute("clickable") == "true") 15 else 0
                        val center = parseBoundsCenterNorm(
                            el.getAttribute("bounds").orEmpty(),
                            width,
                            height,
                        )
                        if (center != null && score + clickableBoost > bestScore) {
                            bestScore = score + clickableBoost
                            bestCenter = center
                        }
                    }
                }
            }
            return bestCenter
        }

        internal fun parseBoundsCenterNorm(bounds: String, width: Int, height: Int): Pair<Int, Int>? {
            val m = BOUNDS_REGEX.find(bounds) ?: return null
            val left = m.groupValues[1].toIntOrNull() ?: return null
            val top = m.groupValues[2].toIntOrNull() ?: return null
            val right = m.groupValues[3].toIntOrNull() ?: return null
            val bottom = m.groupValues[4].toIntOrNull() ?: return null
            if (right <= left || bottom <= top || width <= 0 || height <= 0) return null
            val cx = (((left + right) / 2f) / width * 999f).roundToInt().coerceIn(0, 999)
            val cy = (((top + bottom) / 2f) / height * 999f).roundToInt().coerceIn(0, 999)
            return cx to cy
        }

        internal const val LEGACY_TYPING_YIELD_SLICE_MS = 120L
        internal const val LEGACY_TYPING_ACTIVE_WINDOW_MS = 850L
        internal const val LEGACY_TYPING_YIELD_MAX_MS = 2_200L

        /**
         * Pure scheduling helper for Android <= 13 IME-aware active-typing yield.
         * Returns the next yield slice in milliseconds (`0L` = dispatch immediately without waiting).
         */
        internal fun computeLegacyTypingYieldMs(
            sdkInt: Int,
            targetDisplayId: Int,
            imeVisibleOnDisplay0: Boolean,
            thirdPartyOnDisplay0: Boolean,
            msSinceLastTyping: Long,
            elapsedYieldMs: Long,
        ): Long {
            if (sdkInt > android.os.Build.VERSION_CODES.TIRAMISU) return 0L
            if (targetDisplayId <= Display.DEFAULT_DISPLAY) return 0L
            if (!imeVisibleOnDisplay0 || !thirdPartyOnDisplay0) return 0L
            if (elapsedYieldMs >= LEGACY_TYPING_YIELD_MAX_MS) return 0L
            if (msSinceLastTyping > LEGACY_TYPING_ACTIVE_WINDOW_MS) return 0L
            return minOf(LEGACY_TYPING_YIELD_SLICE_MS, LEGACY_TYPING_YIELD_MAX_MS - elapsedYieldMs)
        }

        internal val SAFE_PACKAGE_REGEX = Regex("^[A-Za-z0-9_.]+$")
        private val SHELL_METACHAR_REGEX = Regex("""[;&|`$><\r\n\\]""")
        private val SAFE_ARG_REGEX = Regex("^[A-Za-z0-9_./:-]+$")
        private val SAFE_DUMPSYS_SERVICES = setOf(
            "battery", "activity", "window", "display", "meminfo", "cpuinfo",
            "wifi", "connectivity", "power", "audio", "notification", "package", "surfaceflinger",
        )

        /**
         * Strict read-only shell allowlist for `sys_action(op="shell")`.
         * Rejects any metacharacters, redirection, piping, subshells, or destructive/mutating commands.
         */
        internal fun isSafeReadOnlyShellCommand(raw: String): Boolean {
            val cmd = raw.trim()
            if (cmd.isEmpty() || cmd.length > 160 || SHELL_METACHAR_REGEX.containsMatchIn(cmd)) return false
            val tokens = cmd.split(Regex("""\s+""")).filter(String::isNotBlank)
            if (tokens.isEmpty() || tokens.size > 6) return false
            if (!tokens.all { SAFE_ARG_REGEX.matches(it) }) return false
            return when (tokens[0].lowercase()) {
                "getprop" -> tokens.size <= 2
                "dumpsys" -> tokens.size in 2..3 && tokens[1].lowercase() in SAFE_DUMPSYS_SERVICES
                "settings" -> tokens.size == 4 &&
                    tokens[1].equals("get", ignoreCase = true) &&
                    tokens[2].lowercase() in setOf("system", "secure", "global")
                "pm" -> (tokens.size in 3..4 && tokens[1].equals("list", true) && tokens[2].equals("packages", true)) ||
                    (tokens.size == 3 && tokens[1].equals("path", true) && SAFE_PACKAGE_REGEX.matches(tokens[2]))
                "wm" -> tokens.size == 2 && tokens[1].lowercase() in setOf("size", "density")
                "date", "uptime", "uname", "id", "df" -> tokens.size <= 2
                else -> false
            }
        }
    }
}
