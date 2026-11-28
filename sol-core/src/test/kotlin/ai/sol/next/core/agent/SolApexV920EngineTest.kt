/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.agent

import ai.sol.next.core.graph.CognitiveEvent
import ai.sol.next.core.graph.DirectSystemApiOutcome
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.graph.SolHybridPerceptionFusion
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.net.SolStreamActionExtractor
import ai.sol.next.core.rsi.RsiSkillCompiler
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SolApexV920EngineTest {

    private fun testAgent(): SolGroundedAgent {
        val mesh = SolMeshClient(routerBaseUrl = "", deepseekBaseUrl = "https://api.deepseek.com/v1", deepseekApiKey = "test")
        val rsi = RsiSkillCompiler(File.createTempFile("rsi_v920", ".json"))
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = ""
            override suspend fun tap(xNorm: Int, yNorm: Int) = ""
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ""
            override suspend fun openApp(query: String) = ""
            override suspend fun globalAction(action: String) = ""
        }
        return SolGroundedAgent(mesh, rsi, fakeOs)
    }

    @Test
    fun rowAnchorDisambiguationPicksExactRowMatch() {
        val elems = listOf(
            UiElement(id = 1, role = "switch", label = "开启", bounds = UiBounds(800, 220, 940, 280), clickable = true),
            UiElement(id = 2, role = "text", label = "蓝牙", bounds = UiBounds(60, 220, 320, 280), clickable = false),
            UiElement(id = 3, role = "switch", label = "开启", bounds = UiBounds(800, 480, 940, 540), clickable = true),
            UiElement(id = 4, role = "text", label = "通知", bounds = UiBounds(60, 480, 320, 540), clickable = false),
            UiElement(id = 5, role = "switch", label = "开启", bounds = UiBounds(800, 740, 940, 800), clickable = true),
            UiElement(id = 6, role = "text", label = "位置信息", bounds = UiBounds(60, 740, 320, 800), clickable = false),
        )
        val snap = UiSnapshot(
            snapshotId = 1L,
            pkg = "com.android.settings",
            activity = "Settings",
            widthPx = 1080,
            heightPx = 2400,
            elements = elems,
        )
        val picked = SolPrecisionGroundingEngine.disambiguateElementByText(
            query = "开启",
            snapshot = snap,
            nearText = "通知",
        )
        assertNotNull(picked)
        assertEquals(3, picked!!.id)

        val pickedLoc = SolPrecisionGroundingEngine.disambiguateElementByText(
            query = "开启",
            snapshot = snap,
            nearText = "位置信息",
        )
        assertNotNull(pickedLoc)
        assertEquals(5, pickedLoc!!.id)
    }

    @Test
    fun hybridSparseMidViewportDetectsWebViewAndMiniProgram() {
        val hybridMiniProgramTree = """
            [1]C"返回"@70,90
            [2]T"微信小程序"@500,90
            [3]C"更多"@930,90
            [4]C"首页"@120,935
            [5]C"分类"@380,935
            [6]C"购物车"@630,935
            [7]C"我的"@880,935
        """.trimIndent()
        assertTrue(
            "Hybrid screen with empty mid-viewport should trigger visual/OCR fusion",
            SolHybridPerceptionFusion.isSparseOrCanvasTree(hybridMiniProgramTree),
        )

        val denseNativeTree = buildString {
            appendLine("""[1]T"标题"@350,90""")
            appendLine("""[2]C"商品A"@480,280""")
            appendLine("""[3]C"商品B"@480,440""")
            appendLine("""[4]C"商品C"@480,600""")
            appendLine("""[5]C"加入购物车"@480,750""")
            appendLine("""[6]C"立即购买"@480,910""")
        }
        assertFalse(
            "Dense native screen with rich mid-viewport nodes should NOT trigger unnecessary visual fusion",
            SolHybridPerceptionFusion.isSparseOrCanvasTree(denseNativeTree),
        )
    }

    @Test
    fun streamActionExtractorSupportsUiActionChainOpsMidSse() {
        val partial1 = """{"steps":[{"op":"click","id":4,"reason":"点搜索"},"""
        val steps1 = SolStreamActionExtractor.extractCompletedBatchSteps(partial1)
        assertEquals(1, steps1.size)
        assertTrue(steps1[0].contains("\"op\":\"click\""))

        val partial2 = partial1 + """{"op":"type","text":"咖啡","submit":true}]}"""
        val steps2 = SolStreamActionExtractor.extractCompletedBatchSteps(partial2)
        assertEquals(2, steps2.size)
        assertTrue(steps2[1].contains("\"op\":\"type\""))
    }

    @Test
    fun kvCachePreserverKeepsPrefixImmutableAcrossLongTrajectories() {
        val agent = testAgent()
        val base = mutableListOf(
            SolMeshClient.ChatMessage("system", "IMMUTABLE_SYSTEM_PREFIX"),
            SolMeshClient.ChatMessage("user", "IMMUTABLE_ROOT_GOAL"),
        )
        for (i in 1..20) {
            base += SolMeshClient.ChatMessage("assistant", "step_$i")
            base += SolMeshClient.ChatMessage("tool", "obs_$i", toolCallId = "tc_$i")
        }
        val window1 = agent.buildBoundedMultimodalWindow(
            all = base,
            goalIdx = 1,
            goalContract = "完成测试目标",
        )
        val window2 = agent.buildBoundedMultimodalWindow(
            all = base + listOf(
                SolMeshClient.ChatMessage("assistant", "step_21"),
                SolMeshClient.ChatMessage("tool", "obs_21", toolCallId = "tc_21"),
            ),
            goalIdx = 1,
            goalContract = "完成测试目标",
        )
        assertEquals("IMMUTABLE_SYSTEM_PREFIX", window1[0].content)
        assertEquals("IMMUTABLE_ROOT_GOAL", window1[1].content)
        assertEquals(window1[0], window2[0])
        assertEquals(window1[1], window2[1])
        assertTrue("Compacted window should remain bounded", window2.size <= 24)
    }

    @Test
    fun intentScopedToolProfileKeepsStandardUiTasksLean() {
        val agent = testAgent()
        val lean = agent.selectToolProfileForIntent("打开美团帮我点一杯冰美式")
        val extended = agent.selectToolProfileForIntent("帮我深度调研 2026 半导体龙头并生成报告导出")
        assertTrue("Standard UI task should use lean core tool schema", lean.size < extended.size)
        assertTrue("Lean profile should be <= 14 tools", lean.size <= 14)
    }

    @Test
    fun systemContextAppendixNeverPollutesSensitiveGuardOrSystem0() = runBlocking {
        val mesh = SolMeshClient(routerBaseUrl = "", deepseekBaseUrl = "https://api.deepseek.com/v1", deepseekApiKey = "")
        val rsi = RsiSkillCompiler(File.createTempFile("rsi_v920_iso", ".json"))
        var confirmCalls = 0
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = ""
            override suspend fun tap(xNorm: Int, yNorm: Int) = ""
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ""
            override suspend fun openApp(query: String) = ""
            override suspend fun globalAction(action: String) = ""
            override suspend fun requestUserConfirmation(title: String, detail: String): Boolean {
                confirmCalls++
                return false
            }
            override suspend fun tryDirectSystemApi(userIntent: String): DirectSystemApiOutcome? =
                if (userIntent == "查一下手机电量") {
                    DirectSystemApiOutcome(title = "电池状态", domains = listOf("battery"), summary = "当前电量 100%（已充满）", elapsedMs = 4L)
                } else null
        }
        val agent = SolGroundedAgent(
            mesh = mesh,
            rsi = rsi,
            rawOs = fakeOs,
            sensitivePolicyProvider = {
                SolSensitiveGuard.SensitivePolicy(
                    allowWechat = false,
                    allowPayment = false,
                    allowSensitiveAppsAndSystem = false,
                )
            },
        )
        val events = agent.execute(
            userIntent = "查一下手机电量",
            systemContextAppendix = "【当前启用专属智能体：工作助理】擅长追踪飞书/微信待办与支付报销。",
        ).toList()
        assertEquals("Persona mentioning 微信/支付 MUST NOT falsely trigger SensitiveGuard!", 0, confirmCalls)
        val completed = events.filterIsInstance<CognitiveEvent.Completed>().single()
        assertTrue("Pure intent must hit 0ms System-0 battery path", completed.usedSystem0)
        assertTrue(completed.finalText.contains("100%"))
    }
}
