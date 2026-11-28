/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.bg

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class SolVirtualDisplayStabilityTest {

    @Test
    fun optimalVirtualDisplaySpecPreservesAspectLogicalDpAnd8PxAlignment() {
        // 1080x2400 @ 420dpi -> exact 720x1600 @ 280dpi
        assertEquals(
            Triple(720, 1600, 280),
            SolDisplayGeometry.computeOptimalVirtualDisplaySpec(1080, 2400, 420),
        )
        // 2K flagship 1440x3200 @ 560dpi -> exact 720x1600 @ 280dpi
        assertEquals(
            Triple(720, 1600, 280),
            SolDisplayGeometry.computeOptimalVirtualDisplaySpec(1440, 3200, 560),
        )
        // Landscape startup (2400x1080 @ 420dpi) -> 1600x720 @ 280dpi (never distorted into square!)
        assertEquals(
            Triple(1600, 720, 280),
            SolDisplayGeometry.computeOptimalVirtualDisplaySpec(2400, 1080, 420),
        )
        // Rounding precision: 1200x2400 @ 450dpi -> exact 270dpi (not truncated 269dpi)
        assertEquals(
            Triple(720, 1440, 270),
            SolDisplayGeometry.computeOptimalVirtualDisplaySpec(1200, 2400, 450),
        )
        // Xiaomi 1.5K 1220x2712 @ 480dpi -> 8-pixel aligned on both axes, aspect ratio within 0.5%
        val (xw, xh, xdpi) = SolDisplayGeometry.computeOptimalVirtualDisplaySpec(1220, 2712, 480)
        assertEquals(0, xw % 8)
        assertEquals(0, xh % 8)
        assertEquals(720, xw)
        assertEquals(1600, xh)
        assertTrue("Expected scaled DPI in 275..290, got $xdpi", xdpi in 275..290)

        // Already <= 720 short side stays native
        assertEquals(
            Triple(720, 1600, 320),
            SolDisplayGeometry.computeOptimalVirtualDisplaySpec(720, 1600, 320),
        )
        // Extreme clamping stays 8-pixel aligned within [320, 4096]
        val (minW, minH, _) = SolDisplayGeometry.computeOptimalVirtualDisplaySpec(120, 200, 100)
        assertEquals(320, minW)
        assertEquals(320, minH)
        assertEquals(0, minW % 8)
        assertEquals(0, minH % 8)
    }

    @Test
    fun displayGeometryRotationMatrixAndTouchInverseAreExactAcrossAll4Orientations() {
        val w = 720
        val h = 1600

        // ROTATION_90 (1): 90 deg CCW — physical top-right (W, 0) becomes logical top-left (0, 0)
        val rot90 = SolDisplayGeometry(w, h, rotation = 1)
        assertEquals(1600, rot90.width)
        assertEquals(720, rot90.height)
        assertEquals(0f to 0f, rot90.mapBufferPointToUpright(w.toFloat(), 0f))
        assertEquals(0f to w.toFloat(), rot90.mapBufferPointToUpright(0f, 0f))
        assertEquals(h.toFloat() to 0f, rot90.mapBufferPointToUpright(w.toFloat(), h.toFloat()))
        assertEquals(h.toFloat() to w.toFloat(), rot90.mapBufferPointToUpright(0f, h.toFloat()))

        // ROTATION_270 (3): 90 deg CW — physical bottom-left (0, H) becomes logical top-left (0, 0)
        val rot270 = SolDisplayGeometry(w, h, rotation = 3)
        assertEquals(1600, rot270.width)
        assertEquals(720, rot270.height)
        assertEquals(0f to 0f, rot270.mapBufferPointToUpright(0f, h.toFloat()))
        assertEquals(h.toFloat() to 0f, rot270.mapBufferPointToUpright(0f, 0f))
        assertEquals(0f to w.toFloat(), rot270.mapBufferPointToUpright(w.toFloat(), h.toFloat()))
        assertEquals(h.toFloat() to w.toFloat(), rot270.mapBufferPointToUpright(w.toFloat(), 0f))

        // ROTATION_180 (2): upside-down flip
        val rot180 = SolDisplayGeometry(w, h, rotation = 2)
        assertEquals(720, rot180.width)
        assertEquals(1600, rot180.height)
        assertEquals(0f to 0f, rot180.mapBufferPointToUpright(w.toFloat(), h.toFloat()))
        assertEquals(w.toFloat() to h.toFloat(), rot180.mapBufferPointToUpright(0f, 0f))

        // Out-of-range rotation values normalize cleanly to 0..3
        assertEquals(3, SolDisplayGeometry(w, h, rotation = -1).normalizedRotation)
        assertEquals(1, SolDisplayGeometry(w, h, rotation = 5).normalizedRotation)

        // Bijective round-trip for every rotation: rendered pixel <-> touch coordinate 1:1 exact!
        for (rot in 0..3) {
            val g = SolDisplayGeometry(w, h, rotation = rot)
            val samplePts = listOf(123f to 456f, 0f to 0f, (g.width - 1).toFloat() to (g.height - 1).toFloat(), 350f to 210f)
            for ((ux, uy) in samplePts) {
                val (bx, by) = g.mapUprightPointToBuffer(ux, uy)
                val (ux2, uy2) = g.mapBufferPointToUpright(bx, by)
                assertEquals("Rotation $rot x round-trip mismatch", ux, ux2, 1e-4f)
                assertEquals("Rotation $rot y round-trip mismatch", uy, uy2, 1e-4f)
            }
        }
    }

    @Test
    fun pureBlackRgbaBufferProbeDetectsBlackTransparentAndNonBlackWithoutMutatingPosition() {
        val w = 24
        val h = 24
        val rowStride = w * 4 + 16 // padded stride
        val buf = ByteBuffer.allocate(rowStride * h + 32)
        // Put non-zero header offset to verify buffer.position() is respected & preserved!
        buf.position(16)
        buf.limit(16 + rowStride * h)

        // 1. All zeros (transparent black) -> pure black
        assertTrue(SolDisplayGeometry.isPureBlackRgbaBuffer(buf, w, h, rowStride, pixelStride = 4))
        assertEquals(16, buf.position())

        // 2. Opaque pure black (RGBA = 0,0,0,255) + near-black noise (4,4,4,255) -> still pure black
        for (y in 0 until h) {
            for (x in 0 until w) {
                val off = 16 + y * rowStride + x * 4
                buf.put(off, 4.toByte())
                buf.put(off + 1, 3.toByte())
                buf.put(off + 2, 2.toByte())
                buf.put(off + 3, 255.toByte())
            }
        }
        assertTrue(SolDisplayGeometry.isPureBlackRgbaBuffer(buf, w, h, rowStride, pixelStride = 4))
        assertEquals(16, buf.position())

        // 3. Bright pixel with alpha=0 (fully transparent) -> still treated as blank/black
        val centerOff = 16 + (h / 2) * rowStride + (w / 2) * 4
        buf.put(centerOff, 240.toByte())
        buf.put(centerOff + 1, 240.toByte())
        buf.put(centerOff + 2, 240.toByte())
        buf.put(centerOff + 3, 0.toByte())
        assertTrue(SolDisplayGeometry.isPureBlackRgbaBuffer(buf, w, h, rowStride, pixelStride = 4))

        // 4. Visible opaque pixel at center sample -> NOT pure black!
        buf.put(centerOff + 3, 255.toByte())
        assertFalse(SolDisplayGeometry.isPureBlackRgbaBuffer(buf, w, h, rowStride, pixelStride = 4))
        assertEquals(16, buf.position())

        // 5. Undersized/truncated buffer safely returns true without throwing
        val tiny = ByteBuffer.allocate(32)
        assertTrue(SolDisplayGeometry.isPureBlackRgbaBuffer(tiny, w, h, rowStride, pixelStride = 4))
    }

    @Test
    fun rgbaPlaneReaderTrimsExtraTrailingBytesWithoutMutatingSource() {
        val reader = SolRgbaPlaneReader()
        val src = ByteBuffer.allocate(64)
        for (i in 0 until 16) src.put(i, (i + 1).toByte())
        src.position(0)
        src.limit(64)

        val tight = reader.pixels(src, width = 2, height = 2, rowStride = 8, pixelStride = 4)
        assertNotNull(tight)
        assertEquals(16, tight!!.remaining())
        assertEquals(0, src.position())
        assertEquals(64, src.limit())
    }

    @Test
    fun rotationTrackerTracksPortraitReturnAndResistsStaleOemDmZero() {
        // Case A: AOSP/Pixel where DisplayManager reports live transitions (0 -> 1 -> 0)
        val aospTracker = SolVirtualDisplay.RotationTracker(pollIntervalMs = 1_000L)
        var shellCalls = 0
        assertEquals(0, aospTracker.resolve(dmRotation = 0, nowMs = 0L, forceShellPoll = true) { shellCalls++; 0 })
        assertEquals(1, shellCalls)
        // Landscape transition via DisplayManager immediately takes effect without needing shell IPC
        assertEquals(1, aospTracker.resolve(dmRotation = 1, nowMs = 100L, forceShellPoll = false) { shellCalls++; 1 })
        assertEquals(1, shellCalls)
        // Portrait return (1 -> 0) immediately returns 0 — never latches stale landscape!
        assertEquals(0, aospTracker.resolve(dmRotation = 0, nowMs = 200L, forceShellPoll = false) { shellCalls++; 0 })
        assertEquals(1, shellCalls)

        // Case B: OEM ROM where app-side DisplayManager stays stuck at 0 while shell reports ROTATION_90
        val oemTracker = SolVirtualDisplay.RotationTracker(pollIntervalMs = 1_000L)
        assertEquals(0, oemTracker.resolve(dmRotation = 0, nowMs = 0L, forceShellPoll = true) { 0 })
        // Launch landscape game -> forceShellPoll picks up ROTATION_90 (1)
        assertEquals(1, oemTracker.resolve(dmRotation = 0, nowMs = 200L, forceShellPoll = true) { 1 })
        // Subsequent frames at t=250ms with unchanged stale dmRotation=0 MUST NOT clobber cached=1 back to 0!
        assertEquals(1, oemTracker.resolve(dmRotation = 0, nowMs = 250L, forceShellPoll = false) { 1 })
        // After invalidation (e.g. Back/Home or app exit), shell poll immediately updates back to portrait (0)
        oemTracker.invalidateShellPoll()
        assertEquals(0, oemTracker.resolve(dmRotation = 0, nowMs = 300L, forceShellPoll = false) { 0 })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun awaitSignatureSettledReturnsFalseImmediatelyWhenDestroyed() = runTest {
        val seq = MutableStateFlow(1L)
        val t0 = currentTime
        val settled = SolVirtualDisplay.awaitSignatureSettled(
            previousSignature = "sigA",
            maxWaitMs = 700L,
            frameSequence = seq,
            signatureProvider = { "sigB" },
            isDestroyed = { true },
            nowMs = { currentTime },
        )
        assertFalse(settled)
        assertEquals(0L, currentTime - t0)
    }

    @Test
    fun flagLadderAndAndroid11To16FlagsMatchExactApiIntroductionLevels() {
        // HyperOS/HarmonyOS starts without OWN_DISPLAY_GROUP, keeping OWN_FOCUS & STEAL_TOP_FOCUS_DISABLED
        val hyperLadder = SolBgShellService.selectDisplayFlagLadder(isHyperOrHarmony = true)
        assertEquals(5, hyperLadder.size)
        assertEquals(SolBgShellService.Companion.DisplayFlagTier.HYPEROS_NO_STEAL_TRUSTED, hyperLadder.first())
        assertEquals(SolBgShellService.Companion.DisplayFlagTier.UNTRUSTED_FALLBACK, hyperLadder.last())

        val standardLadder = SolBgShellService.selectDisplayFlagLadder(isHyperOrHarmony = false)
        assertEquals(5, standardLadder.size)
        assertEquals(SolBgShellService.Companion.DisplayFlagTier.FULL_A16, standardLadder.first())
        assertEquals(SolBgShellService.Companion.DisplayFlagTier.UNTRUSTED_FALLBACK, standardLadder.last())

        // Android 11 (API 30): FLAG_TRUSTED allowed, NO API 31+/34+/35+ flags
        val api30 = SolBgShellService.buildDisplayFlagsForTier(30, SolBgShellService.Companion.DisplayFlagTier.FULL_A16)
        assertTrue((api30 and SolBgShellService.FLAG_TRUSTED) != 0)
        assertEquals(0, api30 and SolBgShellService.FLAG_OWN_DISPLAY_GROUP)
        assertEquals(0, api30 and SolBgShellService.FLAG_ALWAYS_UNLOCKED)
        assertEquals(0, api30 and SolBgShellService.FLAG_TOUCH_FEEDBACK_DISABLED)
        assertEquals(0, api30 and SolBgShellService.FLAG_OWN_FOCUS)
        assertEquals(0, api30 and SolBgShellService.FLAG_STEAL_TOP_FOCUS_DISABLED)

        // Android 12 (API 31): adds OWN_DISPLAY_GROUP + ALWAYS_UNLOCKED + TOUCH_FEEDBACK_DISABLED
        val api31 = SolBgShellService.buildDisplayFlagsForTier(31, SolBgShellService.Companion.DisplayFlagTier.FULL_A16)
        assertTrue((api31 and SolBgShellService.FLAG_TRUSTED) != 0)
        assertTrue((api31 and SolBgShellService.FLAG_OWN_DISPLAY_GROUP) != 0)
        assertTrue((api31 and SolBgShellService.FLAG_ALWAYS_UNLOCKED) != 0)
        assertTrue((api31 and SolBgShellService.FLAG_TOUCH_FEEDBACK_DISABLED) != 0)
        assertEquals(0, api31 and SolBgShellService.FLAG_OWN_FOCUS)
        assertEquals(0, api31 and SolBgShellService.FLAG_STEAL_TOP_FOCUS_DISABLED)

        // Android 14 (API 34): adds FLAG_OWN_FOCUS, MUST NOT set API 35's FLAG_STEAL_TOP_FOCUS_DISABLED
        val api34 = SolBgShellService.buildDisplayFlagsForTier(34, SolBgShellService.Companion.DisplayFlagTier.FULL_A16)
        assertTrue((api34 and SolBgShellService.FLAG_OWN_FOCUS) != 0)
        assertEquals(0, api34 and SolBgShellService.FLAG_STEAL_TOP_FOCUS_DISABLED)

        // Android 15/16 (API 35/36): HYPEROS_NO_STEAL_TRUSTED has OWN_FOCUS + STEAL_TOP_FOCUS_DISABLED, NO OWN_DISPLAY_GROUP
        val hyper35 = SolBgShellService.buildDisplayFlagsForTier(35, SolBgShellService.Companion.DisplayFlagTier.HYPEROS_NO_STEAL_TRUSTED)
        assertTrue((hyper35 and SolBgShellService.FLAG_TRUSTED) != 0)
        assertTrue((hyper35 and SolBgShellService.FLAG_OWN_FOCUS) != 0)
        assertTrue((hyper35 and SolBgShellService.FLAG_STEAL_TOP_FOCUS_DISABLED) != 0)
        assertEquals(0, hyper35 and SolBgShellService.FLAG_OWN_DISPLAY_GROUP)
    }

    @Test
    fun dumpsysParserIsolatesTargetDisplayAcrossAndroid11To16Formats() {
        val dumpsysA16 = """
            Display #0 (activities from top to bottom):
              topResumedActivity=ActivityRecord{abc u0 com.android.launcher/.Launcher t1}
            Display #20 (activities from top to bottom):
              topResumedActivity=ActivityRecord{def u0 com.wrong.app/.Main t2}
            Display #2 (activities from top to bottom):
              topResumedActivity=ActivityRecord{ghi u0 com.taobao.taobao/com.taobao.tao.TBMainActivity t9}
        """.trimIndent()
        assertEquals(true to "com.taobao.taobao", SolBgShellService.parseTopPackageFromDumpsys(dumpsysA16, 2))
        assertEquals(true to "com.wrong.app", SolBgShellService.parseTopPackageFromDumpsys(dumpsysA16, 20))
        assertEquals(false to null, SolBgShellService.parseTopPackageFromDumpsys(dumpsysA16, 7))

        // Android 11–13 `mResumedActivity:` format + empty display section
        val dumpsysA12 = """
            Display #0:
              mResumedActivity: ActivityRecord{111 u0 ai.sol.next/.canvas.SolCanvasActivity t4}
            Display #3:
              mResumedActivity: ActivityRecord{222 u0 com.tencent.mm/.ui.LauncherUI t8}
            Display #4
              (no activities)
        """.trimIndent()
        assertEquals(true to "com.tencent.mm", SolBgShellService.parseTopPackageFromDumpsys(dumpsysA12, 3))
        assertEquals(true to null, SolBgShellService.parseTopPackageFromDumpsys(dumpsysA12, 4))
    }

    @Test
    fun shellUiTreeClipsBoundsMasksPasswordInputTypesFiltersImesAndPrioritizesModals() {
        // Off-screen right ViewPager item must be rejected (area=0, visibleInViewport=false)
        val offRight = SolShellUiTree.clipBoundsToViewport(720, 400, 1440, 600, 720, 1600)
        assertFalse(offRight.visibleInViewport)
        assertEquals(0, offRight.area)
        assertEquals(-1, offRight.cx)
        assertEquals(-1, offRight.cy)

        // Off-screen top item must be rejected
        val offTop = SolShellUiTree.clipBoundsToViewport(0, -300, 720, 0, 720, 1600)
        assertFalse(offTop.visibleInViewport)
        assertEquals(0, offTop.area)

        // Partially scrolled top card [-400..120] clips to [0..120], visible center y=60 -> ~37 (NOT clamped 0!)
        val partialTop = SolShellUiTree.clipBoundsToViewport(20, -400, 700, 120, 720, 1600)
        assertTrue(partialTop.visibleInViewport)
        assertEquals(680 * 120, partialTop.area)
        assertEquals(500, partialTop.cx)
        assertTrue("Expected clipped visible centerY in 35..40, got ${partialTop.cy}", partialTop.cy in 35..40)

        // Normal on-screen button
        val normal = SolShellUiTree.clipBoundsToViewport(180, 800, 540, 1000, 720, 1600)
        assertTrue(normal.visibleInViewport)
        assertEquals(360 * 200, normal.area)
        assertEquals(500, normal.cx)
        assertEquals(562, normal.cy)

        // Password InputType detection catches all 4 Android password variations without false positives
        assertTrue(SolShellUiTree.isPasswordInputType(0x00000081)) // CLASS_TEXT | VARIATION_PASSWORD
        assertTrue(SolShellUiTree.isPasswordInputType(0x00000091)) // CLASS_TEXT | VARIATION_VISIBLE_PASSWORD
        assertTrue(SolShellUiTree.isPasswordInputType(0x000000E1)) // CLASS_TEXT | VARIATION_WEB_PASSWORD
        assertTrue(SolShellUiTree.isPasswordInputType(0x00000012)) // CLASS_NUMBER | VARIATION_PASSWORD
        assertFalse(SolShellUiTree.isPasswordInputType(0x00000001)) // plain text
        assertFalse(SolShellUiTree.isPasswordInputType(0x00000021)) // email address
        assertFalse(SolShellUiTree.isPasswordInputType(0x00000002)) // plain number

        // IME filter includes domestic keyboards (iFlytek, Baidu, WeType, Sogou, Gboard)
        assertTrue(SolShellUiTree.isImePackage("com.iflytek.inputmethod"))
        assertTrue(SolShellUiTree.isImePackage("com.iflytek.inputmethod.miui"))
        assertTrue(SolShellUiTree.isImePackage("com.baidu.input"))
        assertTrue(SolShellUiTree.isImePackage("com.tencent.wetype"))
        assertTrue(SolShellUiTree.isImePackage("com.sohu.inputmethod.sogou"))
        assertTrue(SolShellUiTree.isImePackage("com.oem.keyboard.ime"))
        assertFalse(SolShellUiTree.isImePackage("com.tencent.mm"))
        assertFalse(SolShellUiTree.isImePackage("com.android.settings"))

        // Multi-window priority ranks focused modal dialog ahead of unfocused base activity
        val modalScore = SolShellUiTree.computeWindowPriority(isFocused = true, isActive = true, isApplication = true, layer = 22)
        val baseScore = SolShellUiTree.computeWindowPriority(isFocused = false, isActive = false, isApplication = true, layer = 21)
        assertTrue(modalScore > baseScore)

        // TSV field sanitization strips tabs, newlines, and carriage returns
        assertEquals("a b c", SolShellUiTree.sanitizeTsvField("  a\tb\nc\r  "))
    }

    @Test
    fun wirelessAdbPairingParserHandlesOemSpacingAndDisambiguation() {
        val spaced = SolWirelessAdb.extractPairingScreen(
            listOf("使用配对码配对设备", "WLAN 配对码：604 829", "IP 地址和端口", "192.168.31.18 : 42155"),
        )
        assertEquals("604829", spaced.code)
        assertEquals(42155, spaced.port)
        assertEquals("192.168.31.18", spaced.host)
        assertEquals(listOf(42155), spaced.candidatePorts)
    }

    @Test
    fun android13ImeAntiStealFocusRestoreAndTypingYieldAreStrictlyScoped() {
        // Focus snapback activates ONLY on API <= 33 + secondary display + valid Display-0 taskId
        assertTrue(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 33, displayId = 5, d0TaskId = 42))
        assertTrue(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 31, displayId = 2, d0TaskId = 1))
        assertFalse(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 34, displayId = 5, d0TaskId = 42))
        assertFalse(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 35, displayId = 5, d0TaskId = 42))
        assertFalse(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 33, displayId = 0, d0TaskId = 42))
        assertFalse(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 33, displayId = 5, d0TaskId = null))
        assertFalse(SolBgShellService.shouldRestoreDefaultDisplayFocusAfterVdOp(sdkInt = 33, displayId = 5, d0TaskId = 0))

        // Active-typing yield pauses ONLY on API <= 33 when Display-0 IME is open in a 3rd-party app & user typed recently
        assertEquals(
            SolDualDisplayDriver.LEGACY_TYPING_YIELD_SLICE_MS,
            SolDualDisplayDriver.computeLegacyTypingYieldMs(
                sdkInt = 33,
                targetDisplayId = 4,
                imeVisibleOnDisplay0 = true,
                thirdPartyOnDisplay0 = true,
                msSinceLastTyping = 250L,
                elapsedYieldMs = 0L,
            ),
        )
        // Clamps final slice cleanly to LEGACY_TYPING_YIELD_MAX_MS
        assertEquals(
            40L,
            SolDualDisplayDriver.computeLegacyTypingYieldMs(
                sdkInt = 33,
                targetDisplayId = 4,
                imeVisibleOnDisplay0 = true,
                thirdPartyOnDisplay0 = true,
                msSinceLastTyping = 100L,
                elapsedYieldMs = SolDualDisplayDriver.LEGACY_TYPING_YIELD_MAX_MS - 40L,
            ),
        )
        // Never stalls once user pauses typing past active window, closes IME, stays in Sol Next, or runs Android 14+
        assertEquals(
            0L,
            SolDualDisplayDriver.computeLegacyTypingYieldMs(
                sdkInt = 33,
                targetDisplayId = 4,
                imeVisibleOnDisplay0 = true,
                thirdPartyOnDisplay0 = true,
                msSinceLastTyping = SolDualDisplayDriver.LEGACY_TYPING_ACTIVE_WINDOW_MS + 1L,
                elapsedYieldMs = 0L,
            ),
        )
        assertEquals(
            0L,
            SolDualDisplayDriver.computeLegacyTypingYieldMs(
                sdkInt = 33,
                targetDisplayId = 4,
                imeVisibleOnDisplay0 = false,
                thirdPartyOnDisplay0 = true,
                msSinceLastTyping = 100L,
                elapsedYieldMs = 0L,
            ),
        )
        assertEquals(
            0L,
            SolDualDisplayDriver.computeLegacyTypingYieldMs(
                sdkInt = 33,
                targetDisplayId = 4,
                imeVisibleOnDisplay0 = true,
                thirdPartyOnDisplay0 = false,
                msSinceLastTyping = 100L,
                elapsedYieldMs = 0L,
            ),
        )
        assertEquals(
            0L,
            SolDualDisplayDriver.computeLegacyTypingYieldMs(
                sdkInt = 34,
                targetDisplayId = 4,
                imeVisibleOnDisplay0 = true,
                thirdPartyOnDisplay0 = true,
                msSinceLastTyping = 100L,
                elapsedYieldMs = 0L,
            ),
        )
    }
}
