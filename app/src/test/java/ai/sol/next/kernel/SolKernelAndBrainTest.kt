/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.kernel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SolKernelAndBrainTest {
    @Before
    fun resetState() {
        SolNativeKernel.snnReset()
    }

    @Test
    fun snnStepFiresSpikesAndAmygdalaGabaVetoesDanger() {
        val safe = SolNativeKernel.snnStepStructured(floatArrayOf(0.80f, 0.10f, 0.00f, 0.90f, 0.75f, 0.35f), 16)
        val danger = SolNativeKernel.snnStepStructured(floatArrayOf(0.80f, 0.20f, 1.00f, 0.90f, 0.75f, 0.35f), 16)

        assertEquals(7, safe.lobeRates.size)
        assertTrue("Safe step should emit spikes", safe.totalSpikes > 10)
        assertTrue("Danger step should emit spikes", danger.totalSpikes > 10)
        assertTrue(
            "Danger amygdala veto (${danger.amygdalaVeto}) should exceed safe (${safe.amygdalaVeto})",
            danger.amygdalaVeto > safe.amygdalaVeto + 0.15f,
        )
        assertTrue(
            "Basal Ganglia Go/NoGo should shift lower under danger (safe=${safe.basalGoNoGo}, danger=${danger.basalGoNoGo})",
            safe.basalGoNoGo > danger.basalGoNoGo,
        )
    }

    @Test
    fun snnRewardModulatesWeightsLtpAndLtd() {
        val baseline = SolNativeKernel.snnStepStructured(floatArrayOf(0.85f, 0.1f, 0.0f, 0.85f, 0.75f, 0.3f), 12)
        val pos = SolNativeKernel.snnRewardStructured(1.0f)
        assertTrue("Positive reward should increase weight", pos.meanWeight > baseline.meanWeight)
        assertTrue("Expected LTP > 0", pos.ltpCount > 0L)

        val neg = SolNativeKernel.snnRewardStructured(-1.0f)
        assertTrue("Negative reward should decrease weight", neg.meanWeight < pos.meanWeight)
        assertTrue("Expected LTD > 0", neg.ltdCount > 0L)
    }

    @Test
    fun fuzzyScoreAndRiskClassifierCoverAllFourRiskLevels() {
        assertEquals(1.0f, SolNativeKernel.fuzzyScore("打开蓝牙", "打开蓝牙"), 1e-4f)
        assertTrue(SolNativeKernel.fuzzyScore("蓝牙", "蓝牙与设备") >= 0.70f)
        assertTrue(SolNativeKernel.fuzzyScore("打开设置", "播放音乐") < 0.20f)

        assertEquals(SolNativeKernel.RISK_HIGH, SolNativeKernel.classifyRisk("立即支付 ¥199"))
        assertEquals(SolNativeKernel.RISK_HIGH, SolNativeKernel.classifyRisk("tap|确认|请输入支付密码完成付款"))
        assertEquals(SolNativeKernel.RISK_CAUTION, SolNativeKernel.classifyRisk("发送"))
        assertEquals(SolNativeKernel.RISK_DISMISS, SolNativeKernel.classifyRisk("跳过广告"))
        assertEquals(SolNativeKernel.RISK_SAFE, SolNativeKernel.classifyRisk("蓝牙"))
    }

    @Test
    fun streamBatchExtractorHandlesIncrementalMicroDslStatements() {
        val partial = """{"dsl":"u 淘宝|耳机; c? 跳过广告; ct 搜索|降噪|1"""
        val extracted = SolNativeKernel.extractStreamedBatchSteps(partial)
        assertEquals(2, extracted.size)
        assertEquals("DSL:u 淘宝|耳机", extracted[0])
        assertEquals("DSL:c? 跳过广告", extracted[1])

        val complete = """{"dsl":"u 淘宝|耳机; c? 跳过广告; p 500,850"}"""
        val all = SolNativeKernel.extractStreamedBatchSteps(complete)
        assertEquals(3, all.size)
        assertEquals("DSL:p 500,850", all[2])
    }

    @Test
    fun startupReadinessGateRequiresOnlyBlockingPermissions() {
        val allGrantedSpecials = listOf(
            ai.sol.next.os.SolPermissionBootstrap.LowLevelPermissionItem("a11y", "辅助操控（无障碍）", "", true, "已开启", critical = true),
            ai.sol.next.os.SolPermissionBootstrap.LowLevelPermissionItem("overlay", "悬浮球", "", false, "去开启", critical = false),
            ai.sol.next.os.SolPermissionBootstrap.LowLevelPermissionItem("battery", "后台保活", "", false, "去开启", critical = false),
        )
        // 1. Both Microphone + Accessibility granted -> ready (2/2), optional items never block!
        val ready = ai.sol.next.os.SolPermissionBootstrap.evaluateStartupReadiness(
            bgHelperConnected = false,
            audit = ai.sol.next.os.SolPermissionBootstrap.PermissionAudit(emptyList(), allGrantedSpecials),
        )
        assertTrue(ready.allReady)
        assertEquals(0, ready.missingCount)
        assertEquals(null, ready.nextMissingSpecial)
        assertEquals(2, ready.totalCount)
        assertEquals(2, ready.completedCount)

        // 2. Missing Microphone runtime permission MUST block (1/2)
        val noMic = ai.sol.next.os.SolPermissionBootstrap.evaluateStartupReadiness(
            bgHelperConnected = true,
            audit = ai.sol.next.os.SolPermissionBootstrap.PermissionAudit(listOf("android.permission.RECORD_AUDIO"), allGrantedSpecials),
        )
        assertEquals(false, noMic.allReady)
        assertEquals(1, noMic.missingCount)

        // 3. Missing Accessibility MUST block (1/2)
        val withoutAccessibility = allGrantedSpecials.map { if (it.id == "a11y") it.copy(granted = false) else it }
        val blocked = ai.sol.next.os.SolPermissionBootstrap.evaluateStartupReadiness(
            bgHelperConnected = true,
            audit = ai.sol.next.os.SolPermissionBootstrap.PermissionAudit(emptyList(), withoutAccessibility),
        )
        assertEquals(false, blocked.allReady)
        assertEquals(1, blocked.missingCount)
        assertEquals("a11y", blocked.nextMissingSpecial?.id)
    }

    @Test
    fun precisionDragAndLongPressCoverFull1080x2400ResolutionWithZeroVelocitySettle() {
        val drag = SolNativeKernel.generatePrecisionDrag(
            x1 = 180f,
            y1 = 2120f,
            x2 = 960f,
            y2 = 420f,
            maxX = 1079f,
            maxY = 2399f,
            holdMs = 580L,
            moveMs = 420L,
            settleMs = 120L,
        )
        assertTrue("Expected >= 18 trajectory samples", drag.xs.size >= 18)
        assertEquals(180, drag.xs.first())
        assertEquals(2120, drag.ys.first())
        assertEquals(0L, drag.timesMs.first())
        assertEquals(960, drag.xs.last())
        assertEquals(420, drag.ys.last())
        assertEquals(1120L, drag.timesMs.last())
        // Zero-velocity drop settle: final 2 frames strictly stationary at target
        assertEquals(drag.xs.last(), drag.xs[drag.xs.lastIndex - 1])
        assertEquals(drag.ys.last(), drag.ys[drag.ys.lastIndex - 1])
        // Anchor hold: strictly stationary during holdMs
        for (i in drag.timesMs.indices) {
            if (drag.timesMs[i] <= 580L) {
                assertEquals(180, drag.xs[i])
                assertEquals(2120, drag.ys[i])
            }
            if (i > 0) assertTrue(drag.timesMs[i] >= drag.timesMs[i - 1])
        }

        val lp = SolNativeKernel.generatePrecisionLongPress(
            x = 540f,
            y = 1920f,
            maxX = 1079f,
            maxY = 2399f,
            durationMs = 750L,
        )
        assertTrue(lp.xs.size >= 10)
        assertEquals(0L, lp.timesMs.first())
        assertEquals(750L, lp.timesMs.last())
        assertTrue(lp.xs.all { it == 540 } && lp.ys.all { it == 1920 })
    }

    @Test
    fun onDeviceCallScamShieldFlagsRealFraudWithoutFalsePositives() {
        assertTrue(ai.sol.next.calls.SolCallScamShield.detectWarning("请开启屏幕共享，我教您关闭微信百万保障扣费") != null)
        assertTrue(ai.sol.next.calls.SolCallScamShield.detectWarning("把刚收到的短信验证码报给我") != null)
        assertTrue(ai.sol.next.calls.SolCallScamShield.detectWarning("这里是公安机关，您涉嫌洗钱需要转入安全账户") != null)
        assertEquals(null, ai.sol.next.calls.SolCallScamShield.detectWarning("您好，您的顺丰快递到了，放菜鸟驿站可以吗？"))
    }
}
