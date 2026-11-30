/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.os

import ai.sol.next.SolNextApp
import ai.sol.next.canvas.SolCanvasActivity
import ai.sol.next.core.brain.SolBrainSnapshot
import ai.sol.next.core.brain.SolDualMindTelemetry
import ai.sol.next.core.graph.ScreenSnapshot
import ai.sol.next.core.net.SolMeshClient
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Sol-Next System-Wide Magnetic Floating Capsule (`TYPE_ACCESSIBILITY_OVERLAY`).
 *
 * Hovers effortlessly across ALL Android apps whenever Sol Next is in the background:
 *  - Magnetic edge-docked Orbit orb when idle; transforms into a live execution status pill
 *    with a live mini thumbnail of the Background Virtual Phone while executing.
 *  - Drag freely with magnetic edge snap; Single Tap -> expands floating quick-steer & daily companion card;
 *    Double Tap -> zero-copy HardwareBuffer screenshot; Long Press -> instant voice capture.
 *  - Adapts automatically to Android Light & Dark mode across orb, expanded card, and report card.
 */
class SolCapsuleOverlay(private val service: SolOsAccessibilityService) {
    private val app = service.application as SolNextApp
    private val wm = service.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var orbRoot: FrameLayout? = null
    private var orbPill: LinearLayout? = null
    private var orbGlyphIcon: View? = null
    private var orbMiniThumb: ImageView? = null
    private var orbLabel: TextView? = null
    private var orbStopBtn: TextView? = null
    private var orbParams: WindowManager.LayoutParams? = null

    private var cardRoot: LinearLayout? = null
    private var cardHeaderGlyph: View? = null
    private var cardTitle: TextView? = null
    private var cardStatus: TextView? = null
    private var cardHideFloatBtn: TextView? = null
    private var cardCloseBtn: TextView? = null
    private var cardOpenAppBtn: TextView? = null
    private var cardTaskRegistryRow: LinearLayout? = null
    private var cardTaskRegistryLabel: TextView? = null
    private var cardTaskApproveBtn: TextView? = null
    private var cardTaskRejectBtn: TextView? = null
    private var cardVirtualRow: LinearLayout? = null
    private var cardVirtualImg: ImageView? = null
    private var cardVirtualInfo: TextView? = null
    private var cardVirtualOpenBtn: TextView? = null
    private var cardMessages: TextView? = null
    private var cardScroll: ScrollView? = null
    private var cardThumbRow: LinearLayout? = null
    private var cardThumbImg: ImageView? = null
    private var cardThumbInfo: TextView? = null
    private var cardThumbClear: TextView? = null
    private var cardCapBtn: TextView? = null
    private var cardInput: EditText? = null
    private var cardSendBtn: TextView? = null
    private var cardStopBtn: TextView? = null
    private var cardQuickChips: List<TextView> = emptyList()
    private var cardParams: WindowManager.LayoutParams? = null

    // Floating Task Report Card shown directly over 3rd-party apps when a task finishes
    private var reportRoot: LinearLayout? = null
    private var reportBadgeView: TextView? = null
    private var reportTitleView: TextView? = null
    private var reportCloseBtn: TextView? = null
    private var reportScroll: ScrollView? = null
    private var reportBodyView: TextView? = null
    private var reportCopyBtn: TextView? = null
    private var reportSpeakBtn: TextView? = null
    private var reportOpenBtn: TextView? = null
    private var reportParams: WindowManager.LayoutParams? = null
    private var currentReportText: String = ""
    private var currentReportVerified: Boolean = true
    private var lastShownReportTurnId: String = ""
    private var pendingReport: PendingFloatingReport? = null
    private var reportVisible = false
    private var outcomeJob: Job? = null

    private data class PendingFloatingReport(
        val turnId: String,
        val title: String,
        val report: String,
        val verified: Boolean,
        val completedAtMs: Long,
    )

    private data class OverlayPalette(
        val isDark: Boolean,
        val orbFill: Int,
        val orbIdleStroke: Int,
        val orbActiveStroke: Int,
        val cardFill: Int,
        val cardBorder: Int,
        val reportBorder: Int,
        val surfaceSoft: Int,
        val surfaceBorder: Int,
        val ink: Int,
        val ink2: Int,
        val ink3: Int,
        val blue: Int,
        val blueSoft: Int,
        val blueChipStroke: Int,
        val blueChipText: Int,
        val onBlue: Int,
        val red: Int,
        val redSoft: Int,
        val greenText: Int,
        val greenBg: Int,
        val amberText: Int,
        val amberBg: Int,
        val inputFill: Int,
        val btnNeutralFill: Int,
    )

    private var expanded = false
    private var dockedRight = true
    private var dockYFraction = 0.36f
    private var hiddenForCapture = false
    private var observeJob: Job? = null
    private var frameJob: Job? = null
    private var snapDecodeJob: Job? = null
    private var edgeSnapAnimator: ValueAnimator? = null
    private var lastDecodedSnapKey: String? = null
    private var lastRenderedMessages: String = ""
    private var lastOrbActiveStyle: Boolean? = null
    private var lastOrbMiniVisible: Boolean = false
    private var lastAppliedNightMode: Boolean? = null
    private var orbIdleBg: GradientDrawable? = null
    private var orbActiveBg: GradientDrawable? = null

    private fun isNightMode(): Boolean =
        (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun currentPalette(isDark: Boolean = isNightMode()): OverlayPalette =
        if (isDark) DARK_PALETTE else LIGHT_PALETTE

    fun attach() {
        if (orbRoot != null) return
        buildOrbView()
        buildCardView()
        buildReportView()
        applyOverlayTheme(force = true)
        outcomeJob = scope.launch {
            app.session.turnOutcomes.collect { outcome ->
                if (!outcome.conversational && outcome.reply.isNotBlank()) {
                    val rec = PendingFloatingReport(
                        turnId = outcome.turnId,
                        title = outcome.intent,
                        report = outcome.reply,
                        verified = outcome.verified,
                        completedAtMs = SystemClock.uptimeMillis(),
                    )
                    if (!app.session.appInForeground.value) {
                        lastShownReportTurnId = rec.turnId
                        pendingReport = null
                        showFloatingReport(rec.title, rec.report, rec.verified)
                    } else {
                        // Guard against fast tasks where Android delivers `onStop()` slightly AFTER Completed
                        pendingReport = rec
                    }
                }
            }
        }
        observeJob = scope.launch {
            val baseFlow = combine(
                app.session.capsuleEnabled,
                app.session.appInForeground,
                app.session.liveTurn,
                app.session.pendingSnapshot,
                app.conversations.threads,
            ) { enabled, inFg, live, snap, _ ->
                BaseUiState(enabled, inFg, live, snap)
            }
            // SOLOMON FORK (2026-11-29): auth account + StarPet state removed (deleted modules);
            // the overlay no longer gates on sign-in and has no pet view.
            val bgFlow = combine(
                app.session.virtualDisplayActive,
                app.session.virtualDisplayTopApp,
                SolDualMindTelemetry.global.snapshot,
                app.backgroundTasks.summary,
            ) { vActive, vTopApp, dualMind, taskSummary ->
                BgUiState(vActive, vTopApp, dualMind, taskSummary)
            }
            combine(baseFlow, bgFlow) { base, bg ->
                UiBundle(
                    enabled = base.enabled,
                    inFg = base.inFg,
                    live = base.live,
                    snap = base.snap,
                    vDisplayActive = bg.vDisplayActive,
                    vTopApp = bg.vTopApp,
                    dualMind = bg.dualMind,
                    taskSummary = bg.taskSummary,
                )
            }.collect { state ->
                render(state)
            }
        }
        // Dedicated 60fps frame collector — ONLY updates ImageView bitmaps, zero allocations or fullScroll
        frameJob = scope.launch {
            app.session.virtualPhoneFrames.collect { frame ->
                if (hiddenForCapture || app.session.appInForeground.value || !app.session.capsuleEnabled.value) return@collect
                val valid = frame?.takeIf { !it.isRecycled }
                val vdOn = app.session.virtualDisplayActive.value
                if (expanded) {
                    if (vdOn && valid != null) {
                        runCatching { cardVirtualImg?.setImageBitmap(valid) }
                    }
                } else {
                    val mini = orbMiniThumb ?: return@collect
                    if (vdOn && valid != null) {
                        if (mini.visibility != View.VISIBLE) {
                            mini.visibility = View.VISIBLE
                            orbRoot?.post { clampOrbX() }
                        }
                        runCatching { mini.setImageBitmap(valid) }
                    } else if (mini.visibility != View.GONE) {
                        mini.visibility = View.GONE
                        mini.setImageDrawable(null)
                        orbRoot?.post { clampOrbX() }
                    }
                }
            }
        }
    }

    fun detach() {
        observeJob?.cancel()
        observeJob = null
        frameJob?.cancel()
        frameJob = null
        outcomeJob?.cancel()
        outcomeJob = null
        snapDecodeJob?.cancel()
        snapDecodeJob = null
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = null
        mainHandler.removeCallbacksAndMessages(null)
        orbRoot?.let { runCatching { wm.removeViewImmediate(it) } }
        cardRoot?.let { runCatching { wm.removeViewImmediate(it) } }
        reportRoot?.let { runCatching { wm.removeViewImmediate(it) } }
        orbRoot = null
        orbGlyphIcon = null
        cardRoot = null
        cardHeaderGlyph = null
        cardHideFloatBtn = null
        reportRoot = null
        reportVisible = false
        scope.cancel()
    }

    /** Re-clamps floating orb, expanded card, report card & refreshes Dark/Light theme on config change. */
    fun onDisplayConfigChanged() {
        mainHandler.post {
            applyOverlayTheme(force = false)
            val dm = service.resources.displayMetrics
            orbRoot?.let { root ->
                val p = orbParams ?: return@let
                val margin = dp(10)
                val maxX = (dm.widthPixels - root.width.coerceAtLeast(dp(60)) - margin).coerceAtLeast(margin)
                p.x = if (dockedRight) maxX else margin
                p.y = (dm.heightPixels * dockYFraction).roundToInt()
                    .coerceIn(dp(42), (dm.heightPixels - dp(96)).coerceAtLeast(dp(56)))
                runCatching { wm.updateViewLayout(root, p) }
            }
            cardRoot?.let { root ->
                val p = cardParams ?: return@let
                p.width = (dm.widthPixels - dp(28)).coerceAtMost(dp(360))
                runCatching { wm.updateViewLayout(root, p) }
            }
            reportRoot?.let { root ->
                val p = reportParams ?: return@let
                p.width = (dm.widthPixels - dp(28)).coerceAtMost(dp(368))
                runCatching { wm.updateViewLayout(root, p) }
            }
        }
    }

    private fun clampOrbX() {
        val root = orbRoot ?: return
        val p = orbParams ?: return
        if (!root.isAttachedToWindow) return
        val dm = service.resources.displayMetrics
        val margin = dp(10)
        val measuredW = root.width.takeIf { it > 0 } ?: dp(60)
        val maxX = (dm.widthPixels - measuredW - margin).coerceAtLeast(margin)
        val targetX = if (dockedRight) maxX else p.x.coerceIn(margin, maxX)
        if (p.x != targetX) {
            p.x = targetX
            runCatching { wm.updateViewLayout(root, p) }
        }
    }

    private fun applyOverlayTheme(force: Boolean) {
        val night = isNightMode()
        if (!force && lastAppliedNightMode == night) return
        lastAppliedNightMode = night
        val t = currentPalette(night)

        orbIdleBg = roundedBg(t.orbFill, t.orbIdleStroke, 29)
        orbActiveBg = roundedBg(t.orbFill, t.orbActiveStroke, 29)
        orbPill?.background = if (lastOrbActiveStyle == true) orbActiveBg else orbIdleBg
        orbLabel?.setTextColor(t.ink)
        orbStopBtn?.apply {
            setTextColor(t.red)
            background = roundedBg(t.redSoft, t.redSoft, 12)
        }
        orbMiniThumb?.background = roundedBg(t.surfaceSoft, t.surfaceBorder, 5)

        cardRoot?.background = roundedBg(t.cardFill, t.cardBorder, 24)
        cardTitle?.setTextColor(t.ink)
        cardStatus?.setTextColor(t.blue)
        cardHideFloatBtn?.apply {
            setTextColor(t.red)
            background = roundedBg(t.redSoft, t.redSoft, 12)
        }
        cardCloseBtn?.setTextColor(t.ink3)
        cardOpenAppBtn?.apply {
            setTextColor(t.blueChipText)
            background = roundedBg(t.blueSoft, t.blueSoft, 12)
        }
        cardStopBtn?.apply {
            setTextColor(t.red)
            background = roundedBg(t.redSoft, t.redSoft, 12)
        }
        cardTaskRegistryRow?.background = roundedBg(t.surfaceSoft, t.surfaceBorder, 14)
        cardTaskRegistryLabel?.setTextColor(t.ink)
        cardTaskApproveBtn?.apply {
            setTextColor(t.greenText)
            background = roundedBg(t.greenBg, t.greenBg, 10)
        }
        cardTaskRejectBtn?.apply {
            setTextColor(t.red)
            background = roundedBg(t.redSoft, t.redSoft, 10)
        }
        cardVirtualRow?.background = roundedBg(t.blueSoft, t.blueChipStroke, 14)
        cardVirtualImg?.background = roundedBg(t.surfaceSoft, t.surfaceBorder, 6)
        cardVirtualInfo?.setTextColor(t.ink)
        cardVirtualOpenBtn?.apply {
            setTextColor(t.onBlue)
            background = roundedBg(t.blue, t.blue, 12)
        }
        cardScroll?.background = roundedBg(t.surfaceSoft, t.surfaceBorder, 16)
        cardMessages?.setTextColor(t.ink2)
        cardThumbRow?.background = roundedBg(t.surfaceSoft, t.surfaceBorder, 14)
        cardThumbInfo?.setTextColor(t.ink)
        cardThumbClear?.setTextColor(t.ink3)
        cardQuickChips.forEach { chip ->
            chip.setTextColor(t.blueChipText)
            chip.background = roundedBg(t.blueSoft, t.blueChipStroke, 14)
        }
        cardCapBtn?.apply {
            setTextColor(t.ink2)
            background = roundedBg(t.btnNeutralFill, t.cardBorder, 18)
        }
        cardInput?.apply {
            setTextColor(t.ink)
            setHintTextColor(t.ink3)
            background = roundedBg(t.inputFill, t.cardBorder, 18)
        }
        cardSendBtn?.apply {
            setTextColor(t.onBlue)
            background = roundedBg(t.blue, t.blue, 18)
        }

        reportRoot?.background = roundedBg(t.cardFill, t.reportBorder, 24)
        reportTitleView?.setTextColor(t.ink)
        reportCloseBtn?.setTextColor(t.ink3)
        reportScroll?.background = roundedBg(t.surfaceSoft, t.surfaceBorder, 16)
        reportBodyView?.setTextColor(t.ink)
        reportCopyBtn?.apply {
            setTextColor(t.ink2)
            background = roundedBg(t.btnNeutralFill, t.btnNeutralFill, 18)
        }
        reportSpeakBtn?.apply {
            setTextColor(t.blueChipText)
            background = roundedBg(t.blueSoft, t.blueSoft, 18)
        }
        reportOpenBtn?.apply {
            setTextColor(t.onBlue)
            background = roundedBg(t.blue, t.blue, 18)
        }
        applyReportBadgeStyle(currentReportVerified, t)
    }

    private fun applyReportBadgeStyle(verified: Boolean, t: OverlayPalette) {
        reportBadgeView?.apply {
            if (verified) {
                text = "✓ Task report"
                setTextColor(t.greenText)
                background = roundedBg(t.greenBg, t.greenBg, 14)
            } else {
                text = "● Progress report"
                setTextColor(t.amberText)
                background = roundedBg(t.amberBg, t.amberBg, 14)
            }
        }
    }

    /**
     * Temporarily removes the floating overlay from InputFlinger (`View.GONE`) during Display-0
     * gesture injection so:
     *  1. The agent can NEVER accidentally tap its own floating capsule or red `停止` button!
     *  2. Android 12–16 `PermissionController` NEVER rejects taps due to `FLAG_WINDOW_IS_OBSCURED`!
     */
    suspend fun <T> passThroughForGesture(block: suspend () -> T): T {
        val wasVisible = orbRoot?.visibility == View.VISIBLE || cardRoot?.visibility == View.VISIBLE || reportRoot?.visibility == View.VISIBLE
        if (!wasVisible) return block()
        withContext(Dispatchers.Main) {
            hiddenForCapture = true
            orbRoot?.visibility = View.GONE
            cardRoot?.visibility = View.GONE
            reportRoot?.visibility = View.GONE
        }
        delay(18L)
        return try {
            block()
        } finally {
            withContext(Dispatchers.Main) {
                hiddenForCapture = false
                render(currentUiBundle())
            }
        }
    }

    /** Hides the overlay cleanly during `takeScreenshot` so the floating orb never obscures the screen. */
    suspend fun <T> hideTemporarilyForCapture(block: suspend () -> T): T {
        withContext(Dispatchers.Main) {
            hiddenForCapture = true
            orbRoot?.visibility = View.INVISIBLE
            cardRoot?.visibility = View.INVISIBLE
            reportRoot?.visibility = View.INVISIBLE
        }
        delay(70L)
        return try {
            block()
        } finally {
            withContext(Dispatchers.Main) {
                hiddenForCapture = false
                render(currentUiBundle())
            }
        }
    }

    private data class BaseUiState(
        val enabled: Boolean,
        val inFg: Boolean,
        val live: ai.sol.next.session.SolSessionHub.LiveTurn?,
        val snap: ScreenSnapshot?,
    )

    private data class BgUiState(
        val vDisplayActive: Boolean,
        val vTopApp: String,
        val dualMind: SolBrainSnapshot,
        val taskSummary: ai.sol.next.session.SolBackgroundTasks.TaskCountsSummary,
    )

    private data class UiBundle(
        val enabled: Boolean,
        val inFg: Boolean,
        val live: ai.sol.next.session.SolSessionHub.LiveTurn?,
        val snap: ScreenSnapshot?,
        val vDisplayActive: Boolean,
        val vTopApp: String,
        val dualMind: SolBrainSnapshot,
        val taskSummary: ai.sol.next.session.SolBackgroundTasks.TaskCountsSummary,
    )

    private fun currentUiBundle() = UiBundle(
        enabled = app.session.capsuleEnabled.value,
        inFg = app.session.appInForeground.value,
        live = app.session.liveTurn.value,
        snap = app.session.pendingSnapshot.value,
        vDisplayActive = app.session.virtualDisplayActive.value,
        vTopApp = app.session.virtualDisplayTopApp.value,
        dualMind = SolDualMindTelemetry.global.snapshot.value,
        taskSummary = app.backgroundTasks.summary.value,
    )

    // SOLOMON FORK (2026-11-29): applyPetState removed with the deleted pet module.

    private fun render(state: UiBundle) {
        if (hiddenForCapture) return
        applyOverlayTheme(force = false)
        val active = state.live?.active == true
        val hasActiveTask = active || state.vDisplayActive || state.taskSummary.hasActiveOrPending
        if (state.inFg || active) {
            dismissFloatingReport()
            if (active) pendingReport = null
        } else {
            val pending = pendingReport
            if (pending != null &&
                pending.turnId != lastShownReportTurnId &&
                (SystemClock.uptimeMillis() - pending.completedAtMs) <= 4_000L
            ) {
                lastShownReportTurnId = pending.turnId
                pendingReport = null
                showFloatingReport(pending.title, pending.report, pending.verified)
            } else if (reportVisible) {
                reportRoot?.visibility = View.VISIBLE
            }
        }
        // Hide the floating window cleanly when no active task/virtual screen needs Stop control
        val shouldShow = state.enabled && !state.inFg && hasActiveTask
        if (!shouldShow) {
            expanded = false
            orbRoot?.visibility = View.GONE
            cardRoot?.visibility = View.GONE
            return
        }

        if (expanded) {
            orbRoot?.visibility = View.GONE
            cardRoot?.visibility = View.VISIBLE
            updateCardContent(state)
        } else {
            cardRoot?.visibility = View.GONE
            orbRoot?.visibility = View.VISIBLE
            updateOrbContent(state, active)
        }
    }

    private fun updateOrbContent(state: UiBundle, active: Boolean) {
        val label = orbLabel ?: return
        val stop = orbStopBtn ?: return
        val pill = orbPill ?: return
        val miniThumb = orbMiniThumb ?: return

        val liveFrame = app.session.virtualPhoneFrames.value?.takeIf { !it.isRecycled }
        val showMiniPreview = state.vDisplayActive && liveFrame != null
        val miniChanged = lastOrbMiniVisible != showMiniPreview
        lastOrbMiniVisible = showMiniPreview
        if (showMiniPreview) {
            if (miniThumb.visibility != View.VISIBLE) miniThumb.visibility = View.VISIBLE
            runCatching { miniThumb.setImageBitmap(liveFrame) }
        } else if (miniThumb.visibility != View.GONE) {
            miniThumb.visibility = View.GONE
            miniThumb.setImageDrawable(null)
        }

        val activeStyle = active || state.vDisplayActive || state.taskSummary.hasActiveOrPending
        if (activeStyle) {
            label.visibility = View.VISIBLE
            val taskRow = state.taskSummary.compactRowLabel()
            label.text = when {
                state.taskSummary.needsYouCount > 0 -> taskRow
                active && state.vDisplayActive -> "$taskRow · ${friendlyShortPkg(state.vTopApp)}"
                state.taskSummary.runningCount > 0 || active -> taskRow
                else -> "Virtual display · ${friendlyShortPkg(state.vTopApp)}"
            }
            stop.visibility = View.VISIBLE
        } else {
            label.visibility = View.GONE
            stop.visibility = View.GONE
        }
        val styleChanged = lastOrbActiveStyle != activeStyle
        if (styleChanged) {
            lastOrbActiveStyle = activeStyle
            pill.background = if (activeStyle) orbActiveBg else orbIdleBg
            if (activeStyle) {
                pill.setPadding(dp(8), dp(6), dp(10), dp(6))
            } else {
                pill.setPadding(dp(6), dp(6), dp(6), dp(6))
            }
        }
        if (styleChanged || miniChanged) {
            // Re-clamp orbParams.x after layout so right-docked pills never overflow the right edge!
            orbRoot?.post { clampOrbX() }
        }
    }

    private fun updateCardContent(state: UiBundle) {
        val thread = app.conversations.activeThread()
        val live = state.live
        val active = live?.active == true
        val ts = state.taskSummary
        cardStatus?.text = when {
            ts.needsYouCount > 0 -> "● ${ts.compactRowLabel()}"
            active && state.vDisplayActive -> "● ${ts.compactRowLabel()} · ${friendlyShortPkg(state.vTopApp)}"
            active || ts.runningCount > 0 -> "● ${ts.compactRowLabel()}"
            state.vDisplayActive -> "● Virtual display running · ${friendlyShortPkg(state.vTopApp)}"
            else -> "Sol is standing by · double-tap to screenshot · long-press to talk"
        }
        cardStopBtn?.visibility = if (active || state.vDisplayActive || ts.hasActiveOrPending) View.VISIBLE else View.GONE

        // Persistent Task Registry Row showing running and needs-you counts
        cardTaskRegistryRow?.visibility = View.VISIBLE
        val headline = ts.headlineTask
        cardTaskRegistryLabel?.text = if (headline != null && ts.needsYouCount > 0) {
            "${ts.compactRowLabel()}\n${headline.title}: ${headline.pendingQuestionOrApproval.orEmpty().ifBlank { headline.statusDetail }}"
        } else {
            ts.compactRowLabel()
        }
        val showApproveButtons = ts.approvalCount > 0
        cardTaskApproveBtn?.visibility = if (showApproveButtons) View.VISIBLE else View.GONE
        cardTaskRejectBtn?.visibility = if (showApproveButtons) View.VISIBLE else View.GONE

        // Live Virtual Phone Mini-Preview Strip inside Expanded Card
        val liveFrame = app.session.virtualPhoneFrames.value?.takeIf { !it.isRecycled }
        if (state.vDisplayActive) {
            cardVirtualRow?.visibility = View.VISIBLE
            cardVirtualInfo?.text = "Virtual display live view · ${friendlyShortPkg(state.vTopApp)}\nYour current screen is undisturbed"
            if (liveFrame != null) {
                runCatching { cardVirtualImg?.setImageBitmap(liveFrame) }
            }
        } else {
            cardVirtualRow?.visibility = View.GONE
            cardVirtualImg?.setImageDrawable(null)
        }

        val sb = StringBuilder()
        val turns = thread.turns.takeLast(3)
        if (turns.isEmpty() && live == null) {
            sb.append(
                "Sol is standing by\n\n" +
                    "· Tap a shortcut below: smart screen read, translate page\n" +
                    "· Type a command, or long-press the floating orb to talk\n" +
                    "· Double-tap the orb to screenshot the current screen",
            )
        } else {
            for (t in turns) {
                if (live != null && t.id == live.id) continue
                sb.append("You:").append(t.intentText.take(70)).append('\n')
                sb.append("Sol:").append(t.replyText.ifBlank { "Done" }.take(220)).append("\n\n")
            }
            if (live != null) {
                sb.append("You:").append(live.intentText.take(70)).append('\n')
                val steps = live.logs.mapNotNull { ai.sol.next.canvas.v8.humanizeExecutionStep(it) }.distinct().takeLast(3)
                steps.forEachIndexed { i, step ->
                    val last = live.active && i == steps.lastIndex
                    sb.append(if (last) "◉ " else "✓ ").append(step).append('\n')
                }
                sb.append("Sol:").append(live.streamedReply.ifBlank { if (live.active) "Working…" else "Done" })
                live.errorMsg?.let { sb.append("\nProblem: ").append(it) }
            }
        }
        val rendered = sb.toString().trim()
        if (rendered != lastRenderedMessages) {
            lastRenderedMessages = rendered
            cardMessages?.text = rendered
            cardScroll?.post { cardScroll?.fullScroll(View.FOCUS_DOWN) }
        }

        val snap = state.snap
        if (snap != null) {
            cardThumbRow?.visibility = View.VISIBLE
            cardThumbInfo?.text = "Screenshot taken · type or tap a shortcut and Sol will handle it"
            val snapKey = "${snap.width}x${snap.height}:${snap.captureMs}:${snap.imageBase64.length}"
            if (snapKey != lastDecodedSnapKey) {
                lastDecodedSnapKey = snapKey
                snapDecodeJob?.cancel()
                val rawB64 = snap.imageBase64
                snapDecodeJob = scope.launch {
                    val bmp = withContext(Dispatchers.Default) {
                        runCatching {
                            val bytes = Base64.decode(rawB64, Base64.DEFAULT)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }.getOrNull()
                    }
                    if (bmp != null && lastDecodedSnapKey == snapKey) {
                        cardThumbImg?.setImageBitmap(bmp)
                    }
                }
            }
        } else {
            lastDecodedSnapKey = null
            snapDecodeJob?.cancel()
            cardThumbRow?.visibility = View.GONE
            cardThumbImg?.setImageDrawable(null)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOrbView() {
        val dm = service.resources.displayMetrics
        val t = currentPalette()
        val root = FrameLayout(service).apply {
            visibility = View.GONE
        }
        val pill = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = roundedBg(t.orbFill, t.orbIdleStroke, 29)
            elevation = dp(10).toFloat()
        }

        // SOLOMON FORK (2026-11-29): floating pet view removed with the deleted pet module;
        // the orb glyph is always the icon now.
        val icon = OrbitGlyphView(service).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            visibility = View.VISIBLE
        }
        orbGlyphIcon = icon
        val miniThumb = ImageView(service).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBg(t.surfaceSoft, t.surfaceBorder, 5)
            setPadding(dp(1), dp(1), dp(1), dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(44)).apply {
                marginStart = dp(6)
            }
        }
        val label = TextView(service).apply {
            visibility = View.GONE
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(7), 0, dp(6), 0)
        }
        val stop = TextView(service).apply {
            visibility = View.GONE
            text = "Stop"
            setTextColor(t.red)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBg(t.redSoft, t.redSoft, 12)
            setOnClickListener {
                if (app.session.liveTurn.value?.active == true) app.session.stopCurrent()
                else app.session.closeVirtualDisplay()
            }
        }

        pill.addView(icon)
        pill.addView(miniThumb)
        pill.addView(label)
        pill.addView(stop)
        root.addView(pill)

        val margin = dp(10)
        val initY = (dm.heightPixels * dockYFraction).roundToInt()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - dp(60) - margin
            y = initY
        }

        val touchSlop = ViewConfiguration.get(service).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var longPressed = false
        var lastTapAt = 0L
        var pendingSingleTap: Runnable? = null
        var pendingLongPress: Runnable? = null

        root.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Cancel any pending single-tap immediately so double-tap never races with single-tap!
                    pendingSingleTap?.let(mainHandler::removeCallbacks)
                    pendingSingleTap = null
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressed = false
                    pendingLongPress?.let(mainHandler::removeCallbacks)
                    pendingLongPress = Runnable {
                        if (!dragging) {
                            longPressed = true
                            triggerVoiceFromCapsule()
                        }
                    }
                    mainHandler.postDelayed(pendingLongPress!!, 460L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop * 1.45f) {
                        dragging = true
                        pendingSingleTap?.let(mainHandler::removeCallbacks)
                        pendingSingleTap = null
                        pendingLongPress?.let(mainHandler::removeCallbacks)
                    }
                    if (dragging && !longPressed) {
                        val curDm = service.resources.displayMetrics
                        params.x = (startX + dx.roundToInt()).coerceIn(0, (curDm.widthPixels - root.width).coerceAtLeast(0))
                        params.y = (startY + dy.roundToInt()).coerceIn(dp(48), (curDm.heightPixels - dp(110)).coerceAtLeast(dp(64)))
                        runCatching { wm.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pendingLongPress?.let(mainHandler::removeCallbacks)
                    if (dragging) {
                        snapOrbToNearestEdge(root, params)
                    } else if (!longPressed && ev.actionMasked == MotionEvent.ACTION_UP) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastTapAt <= DOUBLE_TAP_WINDOW_MS) {
                            pendingSingleTap?.let(mainHandler::removeCallbacks)
                            pendingSingleTap = null
                            lastTapAt = 0L
                            captureAndExpandCard()
                        } else {
                            lastTapAt = now
                            pendingSingleTap?.let(mainHandler::removeCallbacks)
                            val singleTapTask = Runnable {
                                pendingSingleTap = null
                                expandCard()
                            }
                            pendingSingleTap = singleTapTask
                            mainHandler.postDelayed(singleTapTask, SINGLE_TAP_DELAY_MS)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        runCatching { wm.addView(root, params) }
        orbRoot = root
        orbPill = pill
        orbMiniThumb = miniThumb
        orbLabel = label
        orbStopBtn = stop
        orbParams = params
        root.post { clampOrbX() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildCardView() {
        val dm = service.resources.displayMetrics
        val cardWidth = (dm.widthPixels - dp(28)).coerceAtMost(dp(360))
        val t = currentPalette()

        val root = object : LinearLayout(service) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    collapseCard()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(t.cardFill, t.cardBorder, 24)
            elevation = dp(18).toFloat()
            visibility = View.GONE
        }

        // Header Bar
        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // SOLOMON FORK (2026-11-29): header pet view removed with the deleted pet module.
        val headerGlyph = OrbitGlyphView(service).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) }
            visibility = View.VISIBLE
        }
        val titleCol = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(service).apply {
            text = "Sol Next"
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val status = TextView(service).apply {
            text = "Standing by"
            setTextColor(t.blue)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(title)
        titleCol.addView(status)

        val stopBtn = TextView(service).apply {
            visibility = View.GONE
            text = "Stop"
            setTextColor(t.red)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBg(t.redSoft, t.redSoft, 12)
            setOnClickListener {
                if (app.session.liveTurn.value?.active == true) app.session.stopCurrent()
                else app.session.closeVirtualDisplay()
            }
        }
        val openAppBtn = TextView(service).apply {
            text = "Open"
            setTextColor(t.blueChipText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(6), dp(9), dp(6))
            background = roundedBg(t.blueSoft, t.blueSoft, 12)
            setOnClickListener {
                collapseCard()
                val i = Intent(service, SolCanvasActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (app.session.liveTurn.value != null) {
                        putExtra(SolCanvasActivity.EXTRA_OPEN_TAB, SolCanvasActivity.TAB_TASKS)
                    }
                }
                runCatching { service.startActivity(i) }
            }
        }
        val hideFloatBtn = TextView(service).apply {
            text = "Close floating window"
            contentDescription = "Close floating window"
            setTextColor(t.red)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundedBg(t.redSoft, t.redSoft, 12)
            setOnClickListener { closeFloatingWindow() }
        }
        val closeBtn = TextView(service).apply {
            text = "Collapse"
            contentDescription = "Collapse card"
            setTextColor(t.ink3)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(6), dp(4), dp(6))
            setOnClickListener { collapseCard() }
        }

        header.addView(headerGlyph)
        header.addView(titleCol)
        header.addView(stopBtn, marginStartLp(dp(5)))
        header.addView(openAppBtn, marginStartLp(dp(5)))
        header.addView(hideFloatBtn, marginStartLp(dp(5)))
        header.addView(closeBtn, marginStartLp(dp(3)))
        root.addView(header)

        // Persistent Task Registry Row showing running and needs-you counts
        val taskRegistryRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(t.surfaceSoft, t.surfaceBorder, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8)
            }
        }
        val taskRegistryLabel = TextView(service).apply {
            text = "Tasks: 0 running · 0 needs you"
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val taskApproveBtn = TextView(service).apply {
            visibility = View.GONE
            text = "Yes"
            setTextColor(t.greenText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = roundedBg(t.greenBg, t.greenBg, 10)
            setOnClickListener {
                app.backgroundTasks.respondToPendingApproval(approved = true, fromScreenTap = true)
            }
        }
        val taskRejectBtn = TextView(service).apply {
            visibility = View.GONE
            text = "No"
            setTextColor(t.red)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = roundedBg(t.redSoft, t.redSoft, 10)
            setOnClickListener {
                app.backgroundTasks.respondToPendingApproval(approved = false, fromScreenTap = true)
            }
        }
        taskRegistryRow.addView(taskRegistryLabel)
        taskRegistryRow.addView(taskApproveBtn, marginStartLp(dp(6)))
        taskRegistryRow.addView(taskRejectBtn, marginStartLp(dp(5)))
        root.addView(taskRegistryRow)
        cardTaskRegistryRow = taskRegistryRow
        cardTaskRegistryLabel = taskRegistryLabel
        cardTaskApproveBtn = taskApproveBtn
        cardTaskRejectBtn = taskRejectBtn

        // Live Background Virtual Phone Preview Strip
        val virtualRow = LinearLayout(service).apply {
            visibility = View.GONE
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundedBg(t.blueSoft, t.blueChipStroke, 14)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        val virtualImg = ImageView(service).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = roundedBg(t.surfaceSoft, t.surfaceBorder, 6)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(64))
        }
        val virtualInfo = TextView(service).apply {
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(6)
            }
        }
        val virtualOpenBtn = TextView(service).apply {
            text = "View screen"
            setTextColor(t.onBlue)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = roundedBg(t.blue, t.blue, 12)
            setOnClickListener {
                collapseCard()
                val i = Intent(service, SolCanvasActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(SolCanvasActivity.EXTRA_OPEN_VIRTUAL_PHONE, true)
                }
                runCatching { service.startActivity(i) }
            }
        }
        virtualRow.setOnClickListener {
            collapseCard()
            val i = Intent(service, SolCanvasActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(SolCanvasActivity.EXTRA_OPEN_VIRTUAL_PHONE, true)
            }
            runCatching { service.startActivity(i) }
        }
        virtualRow.addView(virtualImg)
        virtualRow.addView(virtualInfo)
        virtualRow.addView(virtualOpenBtn)
        root.addView(virtualRow)

        // Scrollable live conversation preview
        val scroll = ScrollView(service).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(188)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            background = roundedBg(t.surfaceSoft, t.surfaceBorder, 16)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val messages = TextView(service).apply {
            setTextColor(t.ink2)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(0f, 1.25f)
        }
        scroll.addView(messages)
        root.addView(scroll)

        // Pending Screenshot Thumbnail Preview Strip
        val thumbRow = LinearLayout(service).apply {
            visibility = View.GONE
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundedBg(t.surfaceSoft, t.surfaceBorder, 14)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        val thumbImg = ImageView(service).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(54))
        }
        val thumbInfo = TextView(service).apply {
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        }
        val thumbClear = TextView(service).apply {
            text = "✕"
            setTextColor(t.ink3)
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { app.session.setPendingSnapshot(null) }
        }
        thumbRow.addView(thumbImg)
        thumbRow.addView(thumbInfo)
        thumbRow.addView(thumbClear)
        root.addView(thumbRow)

        // 1-Tap Instant Superpower + Daily Life Companion Chips: 灵动识屏 · 翻译页面 · 喝水+1 · 25分专注
        val quickChipRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp(8)
            }
        }

        fun makeQuickChip(idx: Int, initialLabel: String, onClick: () -> Unit): TextView =
            TextView(service).apply {
                text = initialLabel
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(t.blueChipText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(8), dp(4), dp(8))
                background = roundedBg(t.blueSoft, t.blueChipStroke, 14)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(5)
                }
                setOnClickListener { onClick() }
            }

        val radarChip = makeQuickChip(0, "Smart screen read") {
            collapseCard()
            if (app.session.liveTurn.value?.active == true) {
                app.session.steerCurrent(
                    "Screenshot the current screen, pull out key content and data, and give concise action suggestions",
                    laneAlias = SolMeshClient.DEFAULT_MODEL,
                )
            } else {
                app.session.runScreenTranslateOrSummary(translate = false)
            }
        }
        val translateChip = makeQuickChip(1, "Translate page") {
            collapseCard()
            if (app.session.liveTurn.value?.active == true) {
                app.session.steerCurrent(
                    "Screenshot the current screen, translate the foreign text on the page accurately into concise English, and summarize the key points",
                    laneAlias = SolMeshClient.DEFAULT_MODEL,
                )
            } else {
                app.session.runScreenTranslateOrSummary(translate = true)
            }
        }
        // SOLOMON FORK (2026-11-29): water/focus pet chips removed with the deleted pet module.
        val chips = listOf(radarChip, translateChip)
        chips.forEach { quickChipRow.addView(it) }
        root.addView(quickChipRow)

        // Bottom Input Bar: [截屏] [EditText] [发送]
        val composer = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val capBtn = TextView(service).apply {
            text = "Screenshot"
            gravity = Gravity.CENTER
            setTextColor(t.ink2)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(t.btnNeutralFill, t.cardBorder, 18)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(36))
            setOnClickListener { captureAndExpandCard() }
        }
        val input = EditText(service).apply {
            hint = "Type a command, or long-press the orb to talk"
            setHintTextColor(t.ink3)
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 2
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(false)
            background = roundedBg(t.inputFill, t.cardBorder, 18)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
        }
        fun submitDraft() {
            val txt = input.text?.toString().orEmpty().trim()
            if (txt.isBlank() && app.session.pendingSnapshot.value == null) return
            input.setText("")
            if (app.session.liveTurn.value?.active == true && txt.isNotBlank()) {
                app.session.steerCurrent(txt, laneAlias = SolMeshClient.DEFAULT_MODEL)
            } else {
                app.session.submitIntent(txt, laneAlias = SolMeshClient.DEFAULT_MODEL)
            }
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                submitDraft()
                true
            } else {
                false
            }
        }
        val sendBtn = TextView(service).apply {
            text = "Send"
            setTextColor(t.onBlue)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(15), dp(9), dp(15), dp(9))
            background = roundedBg(t.blue, t.blue, 18)
            setOnClickListener { submitDraft() }
        }
        composer.addView(capBtn)
        composer.addView(input)
        composer.addView(sendBtn)
        root.addView(composer)

        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(76)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

        root.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                collapseCard()
                true
            } else {
                false
            }
        }

        runCatching { wm.addView(root, params) }
        cardRoot = root
        cardHeaderGlyph = headerGlyph
        cardTitle = title
        cardStatus = status
        cardHideFloatBtn = hideFloatBtn
        cardCloseBtn = closeBtn
        cardOpenAppBtn = openAppBtn
        cardVirtualRow = virtualRow
        cardVirtualImg = virtualImg
        cardVirtualInfo = virtualInfo
        cardVirtualOpenBtn = virtualOpenBtn
        cardMessages = messages
        cardScroll = scroll
        cardThumbRow = thumbRow
        cardThumbImg = thumbImg
        cardThumbInfo = thumbInfo
        cardThumbClear = thumbClear
        cardCapBtn = capBtn
        cardInput = input
        cardSendBtn = sendBtn
        cardStopBtn = stopBtn
        cardQuickChips = chips
        cardParams = params
    }

    // SOLOMON FORK (2026-11-29): showPetCompanionToast removed with the deleted pet module.

    @SuppressLint("ClickableViewAccessibility")
    private fun buildReportView() {
        val dm = service.resources.displayMetrics
        val cardWidth = (dm.widthPixels - dp(28)).coerceAtMost(dp(368))
        val t = currentPalette()

        val root = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBg(t.cardFill, t.reportBorder, 24)
            elevation = dp(20).toFloat()
            visibility = View.GONE
        }

        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(service).apply {
            text = "✓ Task report"
            setTextColor(t.greenText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = roundedBg(t.greenBg, t.greenBg, 14)
        }
        val titleView = TextView(service).apply {
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(6)
            }
        }
        val closeBtn = TextView(service).apply {
            text = "✕"
            setTextColor(t.ink3)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(10), dp(6), dp(6), dp(6))
            setOnClickListener { dismissFloatingReport() }
        }
        header.addView(badge)
        header.addView(titleView)
        header.addView(closeBtn)
        root.addView(header)

        // Cap ScrollView height cleanly so long reports scroll smoothly instead of getting clipped!
        val scroll = ScrollView(service).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(280)).apply {
                topMargin = dp(10)
                bottomMargin = dp(12)
            }
            background = roundedBg(t.surfaceSoft, t.surfaceBorder, 16)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isVerticalScrollBarEnabled = true
        }
        val bodyView = TextView(service).apply {
            setTextColor(t.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        scroll.addView(bodyView)
        root.addView(scroll)

        val actions = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val copyBtn = TextView(service).apply {
            text = "Copy report"
            setTextColor(t.ink2)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBg(t.btnNeutralFill, t.btnNeutralFill, 18)
            setOnClickListener {
                val cm = service.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("sol_task_report", currentReportText))
                runCatching {
                    android.widget.Toast.makeText(service, "Task report copied", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        val speakBtn = TextView(service).apply {
            text = "Read aloud"
            setTextColor(t.blueChipText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBg(t.blueSoft, t.blueSoft, 18)
            setOnClickListener {
                app.voiceSpeaker.speak(currentReportText, force = true)
            }
        }
        val spacer = View(service).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val openReportBtn = TextView(service).apply {
            text = "View full report ›"
            setTextColor(t.onBlue)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundedBg(t.blue, t.blue, 18)
            setOnClickListener {
                dismissFloatingReport()
                ai.sol.next.bg.SolBgTaskService.clearTaskReportNotice(service)
                val i = Intent(service, SolCanvasActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(SolCanvasActivity.EXTRA_OPEN_TAB, SolCanvasActivity.TAB_TASKS)
                }
                runCatching { service.startActivity(i) }
            }
        }
        actions.addView(copyBtn)
        actions.addView(speakBtn, marginStartLp(dp(8)))
        actions.addView(spacer)
        actions.addView(openReportBtn)
        root.addView(actions)

        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(72)
        }

        runCatching { wm.addView(root, params) }
        reportRoot = root
        reportBadgeView = badge
        reportTitleView = titleView
        reportCloseBtn = closeBtn
        reportScroll = scroll
        reportBodyView = bodyView
        reportCopyBtn = copyBtn
        reportSpeakBtn = speakBtn
        reportOpenBtn = openReportBtn
        reportParams = params
    }

    private fun showFloatingReport(title: String, report: String, verified: Boolean) {
        val clean = report
            .replace("\r\n", "\n")
            .replace(Regex("""^#{1,3}\s*(.+)$""", RegexOption.MULTILINE), "【$1】")
            .replace(Regex("""^\s*[-*]\s+""", RegexOption.MULTILINE), "• ")
            .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
            .replace(Regex("""`([^`]+)`"""), "$1")
            .trim()
        if (clean.isEmpty()) return
        applyOverlayTheme(force = false)
        currentReportText = clean
        currentReportVerified = verified
        reportVisible = true
        applyReportBadgeStyle(verified, currentPalette())
        reportTitleView?.text = title.ifBlank { if (verified) "Task done" else "Progress result" }
        reportBodyView?.text = clean.take(2400)
        reportScroll?.scrollTo(0, 0)
        if (!hiddenForCapture && !app.session.appInForeground.value) {
            reportRoot?.visibility = View.VISIBLE
        }
    }

    private fun dismissFloatingReport() {
        reportVisible = false
        reportRoot?.visibility = View.GONE
    }

    private fun expandCard() {
        applyOverlayTheme(force = false)
        expanded = true
        render(currentUiBundle())
    }

    private fun collapseCard() {
        expanded = false
        render(currentUiBundle())
    }

    /** 1-tap close floating window: collapses card and immediately hides orb. */
    private fun closeFloatingWindow() {
        val hasActiveTask = app.session.liveTurn.value?.active == true || app.session.virtualDisplayActive.value
        expanded = false
        cardRoot?.visibility = View.GONE
        if (!hasActiveTask) {
            orbRoot?.visibility = View.GONE
        }
        render(currentUiBundle())
        val hint = if (hasActiveTask) {
            "Floating window closed — it hides automatically when the current task ends"
        } else {
            "Floating window closed — reopen it anytime from the app"
        }
        runCatching {
            android.widget.Toast.makeText(service, hint, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun captureAndExpandCard() {
        scope.launch {
            val snap = service.captureScreenSnapshot()
            if (snap != null) {
                app.session.setPendingSnapshot(snap)
            }
            expandCard()
        }
    }

    private fun triggerVoiceFromCapsule() {
        val intent = Intent(service, SolCanvasActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(SolCanvasActivity.EXTRA_VOICE_TRIGGER, true)
        }
        runCatching { service.startActivity(intent) }
    }

    private fun snapOrbToNearestEdge(root: View, params: WindowManager.LayoutParams) {
        val dm = service.resources.displayMetrics
        val margin = dp(10)
        val center = params.x + root.width / 2
        dockedRight = center >= dm.widthPixels / 2
        dockYFraction = (params.y.toFloat() / dm.heightPixels.coerceAtLeast(1)).coerceIn(0.10f, 0.82f)
        val targetX = if (dockedRight) (dm.widthPixels - root.width - margin).coerceAtLeast(margin) else margin
        val startX = params.x
        if (abs(targetX - startX) < 4) return
        edgeSnapAnimator?.cancel()
        edgeSnapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = 210L
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener { anim ->
                if (orbRoot !== root || !root.isAttachedToWindow) return@addUpdateListener
                params.x = anim.animatedValue as Int
                runCatching { wm.updateViewLayout(root, params) }
            }
            start()
        }
    }

    private fun friendlyShortPkg(pkg: String): String {
        val clean = pkg.trim()
        if (clean.isBlank()) return "Virtual display"
        return when {
            clean.contains("settings") -> "System Settings"
            clean.contains("jkchess") -> "Teamfight Tactics"
            clean.contains("tmgp.sgame") -> "Honor of Kings"
            clean.contains("tmgp.pubgmhd") -> "Game for Peace"
            clean.contains("mihoyo") || clean.contains("yuanshen") -> "Genshin Impact"
            clean.contains("tencent.mm") -> "WeChat"
            clean.contains("alipay") -> "Alipay"
            clean.contains("taobao") -> "Taobao"
            clean.contains("meituan") -> "Meituan"
            clean.contains("douyin") || clean.contains("aweme") -> "Douyin"
            clean.contains("bilibili") -> "Bilibili"
            clean.contains("xhs") || clean.contains("xingin") -> "Xiaohongshu"
            else -> clean.substringAfterLast('.').take(12).ifBlank { "Virtual display" }
        }
    }

    private companion object {
        const val DOUBLE_TAP_WINDOW_MS = 220L
        const val SINGLE_TAP_DELAY_MS = 240L

        val LIGHT_PALETTE = OverlayPalette(
            isDark = false,
            orbFill = 0xEBFFFFFF.toInt(),
            orbIdleStroke = 0xFFDDE3EE.toInt(),
            orbActiveStroke = 0xB33E78E0.toInt(),
            cardFill = Color.WHITE,
            cardBorder = 0xFFDDE3EE.toInt(),
            reportBorder = 0xFFB9D2F8.toInt(),
            surfaceSoft = 0xFFF4F7FB.toInt(),
            surfaceBorder = 0xFFE4ECF8.toInt(),
            ink = 0xFF1C222D.toInt(),
            ink2 = 0xFF5D6778.toInt(),
            ink3 = 0xFF8C96A8.toInt(),
            blue = 0xFF3E78E0.toInt(),
            blueSoft = 0xFFE3EDFF.toInt(),
            blueChipStroke = 0xFFD3E1FA.toInt(),
            blueChipText = 0xFF1D4EA8.toInt(),
            onBlue = Color.WHITE,
            red = 0xFFDC483E.toInt(),
            redSoft = 0xFFFDE6E3.toInt(),
            greenText = 0xFF248C4C.toInt(),
            greenBg = 0xFFDDF5E6.toInt(),
            amberText = 0xFFB86E08.toInt(),
            amberBg = 0xFFFFF3DC.toInt(),
            inputFill = Color.WHITE,
            btnNeutralFill = 0xFFEFF2F7.toInt(),
        )

        val DARK_PALETTE = OverlayPalette(
            isDark = true,
            orbFill = 0xEB1E2128.toInt(),
            orbIdleStroke = 0xFF363A45.toInt(),
            orbActiveStroke = 0xCC74A7FF.toInt(),
            cardFill = 0xFF1A1C22.toInt(),
            cardBorder = 0xFF2E323D.toInt(),
            reportBorder = 0xFF364B75.toInt(),
            surfaceSoft = 0xFF23262F.toInt(),
            surfaceBorder = 0xFF323746.toInt(),
            ink = 0xFFEAECEF.toInt(),
            ink2 = 0xFFC2C7D0.toInt(),
            ink3 = 0xFF8A919E.toInt(),
            blue = 0xFF6EA0FF.toInt(),
            blueSoft = 0xFF1E325C.toInt(),
            blueChipStroke = 0xFF2E4982.toInt(),
            blueChipText = 0xFFD2E3FC.toInt(),
            onBlue = 0xFF0A1B3D.toInt(),
            red = 0xFFF2B8B5.toInt(),
            redSoft = 0xFF4F1D1B.toInt(),
            greenText = 0xFF6DD58C.toInt(),
            greenBg = 0xFF123823.toInt(),
            amberText = 0xFFFBBF24.toInt(),
            amberBg = 0xFF3D2C0C.toInt(),
            inputFill = 0xFF242730.toInt(),
            btnNeutralFill = 0xFF282C36.toInt(),
        )
    }

    /** Ringed-planet Orbit mark with cached gradients (zero shader allocations in `onDraw`). */
    private class OrbitGlyphView(context: android.content.Context) : View(context) {
        private val sphere = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val oval = RectF()
        private var cachedW = -1
        private var cachedH = -1

        private fun ensureShaders(w: Float, h: Float) {
            val wi = w.toInt()
            val hi = h.toInt()
            if (wi == cachedW && hi == cachedH && ring.shader != null && sphere.shader != null) return
            cachedW = wi
            cachedH = hi
            val cx = w * 0.5f
            val cy = h * 0.52f
            val r = minOf(w, h) * 0.28f
            ring.strokeWidth = minOf(w, h) * 0.075f
            ring.shader = LinearGradient(
                cx - r * 1.75f,
                0f,
                cx + r * 1.75f,
                0f,
                RING_COLORS,
                null,
                Shader.TileMode.CLAMP,
            )
            sphere.shader = RadialGradient(
                cx - r * 0.3f,
                cy - r * 0.3f,
                r * 1.3f,
                SPHERE_COLORS,
                SPHERE_STOPS,
                Shader.TileMode.CLAMP,
            )
            oval.set(cx - r * 1.72f, cy - r * 0.58f, cx + r * 1.72f, cy + r * 0.58f)
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            ensureShaders(w, h)
            val cx = w * 0.5f
            val cy = h * 0.52f
            val r = minOf(w, h) * 0.28f
            canvas.save()
            canvas.rotate(-22f, cx, cy)
            canvas.drawArc(oval, 185f, 170f, false, ring)
            canvas.restore()
            canvas.drawCircle(cx, cy, r, sphere)
            canvas.save()
            canvas.rotate(-22f, cx, cy)
            canvas.drawArc(oval, 352f, 196f, false, ring)
            canvas.restore()
        }

        private companion object {
            val RING_COLORS = intArrayOf(0xFF3E78E0.toInt(), 0xFFDDEBF8.toInt(), 0xFFE9B860.toInt())
            val SPHERE_COLORS = intArrayOf(0xFFF3F8FF.toInt(), 0xFFB5C7DC.toInt(), 0xFF7B92AE.toInt())
            val SPHERE_STOPS = floatArrayOf(0f, 0.5f, 1f)
        }
    }

    private fun roundedBg(fillColor: Int, strokeColor: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }

    private fun marginStartLp(ms: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { marginStart = ms }

    private fun dp(v: Int): Int = (v * service.resources.displayMetrics.density).roundToInt()
}
