/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.agent.FocusedInputSnapshot
import ai.sol.next.core.agent.SolUiStateDiff
import ai.sol.next.core.agent.UiBounds
import ai.sol.next.core.agent.UiElement
import ai.sol.next.core.agent.UiSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolUiStateDiffTest {

    @Test
    fun infersSemanticIconLabelsFromResourceIdAndPosition() {
        assertEquals("返回", UiSnapshot.inferIconLabel("com.app:id/iv_back_btn", "ImageView", UiBounds(12, 40, 96, 110)))
        assertEquals("搜索", UiSnapshot.inferIconLabel("com.app:id/btn_search_icon", "ImageButton", UiBounds(840, 40, 940, 110)))
        assertEquals("购物车", UiSnapshot.inferIconLabel("com.shop:id/tab_cart", "ImageView", UiBounds(600, 900, 740, 980)))
        assertEquals("返回/菜单图标", UiSnapshot.inferIconLabel("", "ImageButton", UiBounds(16, 48, 100, 112)))
    }

    @Test
    fun formatsElementsGroupedByVisualRowsWithStatesAndBounds() {
        val snap = UiSnapshot(
            snapshotId = 1L,
            pkg = "com.android.settings",
            activity = "com.android.settings.Settings",
            elements = listOf(
                UiElement(1, "icon_btn", "返回", bounds = UiBounds(16, 48, 110, 118), clickable = true),
                UiElement(2, "input", "搜索设置", value = "蓝牙", bounds = UiBounds(130, 52, 860, 114), clickable = true, editable = true, focused = true),
                UiElement(3, "text", "WLAN", bounds = UiBounds(40, 260, 320, 320)),
                UiElement(4, "switch", "WLAN", bounds = UiBounds(800, 260, 940, 320), clickable = true, checkable = true, checked = true),
            ),
            focusedInput = FocusedInputSnapshot(elementId = 2, text = "蓝牙", hint = "搜索设置"),
        )
        val formatted = snap.formatForAgent()
        assertTrue(formatted.contains("TopBar:"))
        assertTrue(formatted.contains("#1 icon_btn\"返回\"[16,48,110,118]"))
        assertTrue(formatted.contains("#2 input\"搜索设置\" val=\"蓝牙\"[FOCUSED]"))
        assertTrue(formatted.contains("Row@290:"))
        assertTrue(formatted.contains("#4 switch\"WLAN\"[ON][800,260,940,320]"))
        assertTrue(formatted.contains("FOCUSED_INPUT #2 text=\"蓝牙\""))
    }

    @Test
    fun detectsSwitchToggleAndNoChangeAccurately() {
        val before = UiSnapshot(
            snapshotId = 1L,
            pkg = "com.android.settings",
            activity = "WifiSettings",
            structuralHash = "h1",
            elements = listOf(
                UiElement(1, "switch", "WLAN", resourceId = "switch_widget", bounds = UiBounds(800, 260, 940, 320), clickable = true, checkable = true, checked = false),
            ),
        )
        val same = before.copy(snapshotId = 2L)
        val diffSame = SolUiStateDiff.compute(before, same)
        assertFalse(diffSame.changed)
        assertTrue(diffSame.summaryLine.startsWith("NO_CHANGE"))

        val toggled = before.copy(
            snapshotId = 3L,
            structuralHash = "h2",
            elements = listOf(
                UiElement(1, "switch", "WLAN", resourceId = "switch_widget", bounds = UiBounds(800, 260, 940, 320), clickable = true, checkable = true, checked = true),
            ),
        )
        val diffToggled = SolUiStateDiff.compute(before, toggled)
        assertTrue(diffToggled.changed)
        assertTrue(diffToggled.stateChanges.any { it.contains("WLAN") && it.contains("OFF->ON") })
    }

    @Test
    fun detectsSparseVisualScreensForAutomaticMultimodalAttachment() {
        val sparse = UiSnapshot(
            snapshotId = 1L,
            pkg = "com.example.canvas",
            elements = listOf(
                UiElement(1, "btn", "跳过", bounds = UiBounds(820, 40, 960, 100), clickable = true),
            ),
        )
        assertTrue(sparse.isSparseOrVisual)

        val rich = UiSnapshot(
            snapshotId = 2L,
            pkg = "com.android.settings",
            elements = (1..8).map { idx ->
                UiElement(idx, "btn", "选项$idx", bounds = UiBounds(40, idx * 90, 920, idx * 90 + 70), clickable = true)
            },
        )
        assertFalse(rich.isSparseOrVisual)

        val wechatWebView = UiSnapshot(
            snapshotId = 3L,
            pkg = "com.tencent.mm",
            activity = "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI",
            elements = (1..6).map { idx ->
                UiElement(idx, "btn", "项$idx", bounds = UiBounds(40, idx * 90, 920, idx * 90 + 70), clickable = true)
            },
        )
        assertTrue("WeChat WebView/MiniProgram pages must trigger automatic visual grounding", wechatWebView.isSparseOrVisual)

        val wechatChat = UiSnapshot(
            snapshotId = 4L,
            pkg = "com.tencent.mm",
            activity = "com.tencent.mm.ui.LauncherUI",
            elements = (1..8).map { idx ->
                UiElement(idx, "btn", "联系人$idx", bounds = UiBounds(40, idx * 90, 920, idx * 90 + 70), clickable = true)
            },
        )
        assertFalse("Rich WeChat LauncherUI list should stay fast without redundant forced screenshot", wechatChat.isSparseOrVisual)
    }

    @Test
    fun detectsDouDizhuGameCanvasAndPixelDHashChangesWithoutFalseNoChange() {
        val ddzBefore = UiSnapshot(
            snapshotId = 10L,
            pkg = "com.qqgame.hlddz",
            widthPx = 2400,
            heightPx = 1080,
            elements = emptyList(),
            frameDHash = "1122334455667788",
        )
        assertTrue(ddzBefore.isLandscape)
        assertTrue(ddzBefore.isGameOrCanvas)
        assertTrue(ddzBefore.isSparseOrVisual)
        val formatted = ddzBefore.formatForAgent()
        assertTrue(formatted.contains("[LANDSCAPE]"))
        assertTrue(formatted.contains("[GAME/CANVAS]"))
        assertTrue(formatted.contains("ui_tap_sequence"))

        // Pixel dHash changed after playing cards -> CHANGED!
        val ddzAfterPixels = ddzBefore.copy(snapshotId = 11L, frameDHash = "aabbccddeeff0011")
        val pixelDiff = SolUiStateDiff.compute(ddzBefore, ddzAfterPixels)
        assertTrue("Pixel dHash delta must count as changed on zero-A11y game canvas", pixelDiff.changed)
        assertTrue(pixelDiff.summaryLine.contains("画面像素已更新"))

        // Zero-A11y canvas without dHash baseline (e.g. Display 0) must NOT falsely report NO_CHANGE!
        val ddzNoHashBefore = ddzBefore.copy(frameDHash = "")
        val ddzNoHashAfter = ddzBefore.copy(snapshotId = 12L, frameDHash = "")
        val canvasDiff = SolUiStateDiff.compute(ddzNoHashBefore, ddzNoHashAfter)
        assertTrue("Zero-A11y game canvas without dHash must not trigger false NO_CHANGE", canvasDiff.changed)
    }
}
