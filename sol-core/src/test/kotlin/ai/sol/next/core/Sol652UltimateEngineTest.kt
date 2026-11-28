/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.graph.SolHybridPerceptionFusion
import ai.sol.next.core.graph.SolUiAnchorCache
import ai.sol.next.core.graph.UiTreeDiff
import ai.sol.next.core.net.SolApiCircuitScorer
import ai.sol.next.core.rsi.RsiSkillCompiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong

class Sol652UltimateEngineTest {

    @Test
    fun hybridPerceptionFusionDetectsSparseTreeAndMergesVisualBoxesWithoutOverlap() {
        val sparseTree = """
            d=0 pkg=com.tencent.mm 1080x2400
            [1]C"返回"@(60,90)
            [2]C"微信"@(500,90)
        """.trimIndent()
        assertTrue(SolHybridPerceptionFusion.isSparseOrCanvasTree(sparseTree, "com.tencent.mm"))

        val boxes = listOf(
            SolHybridPerceptionFusion.VisualBox(1, "ocr", "text", "微信", 502, 92), // overlaps existing node with same text -> deduped
            SolHybridPerceptionFusion.VisualBox(2, "icon", "search", "放大镜", 880, 92),
            SolHybridPerceptionFusion.VisualBox(3, "ocr", "text", "发消息", 500, 880),
        )
        val fused = SolHybridPerceptionFusion.fuseTreeWithVisualBoxes(
            treeSummary = sparseTree,
            visualBoxes = boxes,
            engineTag = "Local-1600p-SoM",
            latencyMs = 42L,
        )
        assertTrue(fused.contains("[视觉融合补全 Local-1600p-SoM·42ms·+2目标"))
        assertTrue(fused.contains("[#V2]"))
        assertTrue(fused.contains("[#V3]"))
        assertFalse(fused.contains("[#V1]"))
        assertFalse("Already fused tree should not trigger re-fusion", SolHybridPerceptionFusion.isSparseOrCanvasTree(fused, "com.tencent.mm"))

        val iconHit = SolHybridPerceptionFusion.matchBestVisualBox(boxes, listOf("搜索"))
        assertNotNull("Icon semantic hint must match 放大镜 for 搜索", iconHit)
        assertEquals(2, iconHit!!.id)
    }

    @Test
    fun anchorCacheIsolatesFoldableBucketsAndEnforcesDeadTapNegativeMask() {
        val clock = AtomicLong(1_000_000L)
        val tmpDir = Files.createTempDirectory("sol-anchor-652").toFile()
        try {
            val file = File(tmpDir, "anchors.json")
            val cache = SolUiAnchorCache(backingFile = file, nowMsProvider = { clock.get() })
            val outerBucket = cache.screenBucketOf(1080, 2340, displayId = 0)
            val innerBucket = cache.screenBucketOf(2160, 1856, displayId = 0)
            assertTrue("Foldable inner vs outer screen buckets must differ", outerBucket != innerBucket)

            // Needs >= 2 hits to become trusted
            cache.recordSuccess("com.tencent.mm", "发送", 900, 920, outerBucket)
            assertNull(cache.lookupTrusted("com.tencent.mm", "发送", outerBucket))
            cache.recordSuccess("com.tencent.mm", "发送", 906, 922, outerBucket)

            val trustedOuter = cache.lookupTrusted("com.tencent.mm", "发送", outerBucket)
            assertNotNull(trustedOuter)
            assertEquals(2, trustedOuter!!.hitCount)
            assertNull("Inner unfolded screen MUST NOT read outer screen anchor", cache.lookupTrusted("com.tencent.mm", "发送", innerBucket))

            // 2 zero-delta dead taps mask the zone and block anchor lookup!
            assertFalse(cache.recordDeadTap("com.tencent.mm", 902, 920, outerBucket))
            assertTrue(cache.recordDeadTap("com.tencent.mm", 905, 922, outerBucket))
            assertTrue(cache.isDeadTapMasked("com.tencent.mm", outerBucket, 902, 921))
            assertNull("Dead-tap masked coordinate must be rejected by lookupTrusted", cache.lookupTrusted("com.tencent.mm", "发送", outerBucket))

            // Reload from disk preserves outer bucket anchor
            val reloaded = SolUiAnchorCache(backingFile = file, nowMsProvider = { clock.get() })
            assertNotNull(reloaded.lookupTrusted("com.tencent.mm", "发送", outerBucket))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun rsiSkillCompilerDistillsParameterizedStateMachineAndHotUpdates() {
        val tmpDir = Files.createTempDirectory("sol-jit-652").toFile()
        try {
            val file = File(tmpDir, "sim_v2.json")
            val rsi = RsiSkillCompiler(storeFile = file)
            val bucket = "w9x20_FOLDED_d0"
            val hashA = RsiSkillCompiler.computeViewHierarchyHash(
                "com.tencent.mm",
                "ChattingUI",
                listOf("[1]I\"输入消息\"@(300,920)", "[2]C\"发送\"@(920,920)"),
            )
            val hashASameLayoutNewText = RsiSkillCompiler.computeViewHierarchyHash(
                "com.tencent.mm",
                "ChattingUI",
                listOf("[1]I\"新的动态文案12:30\"@(305,922)", "[2]C\"发送\"@(921,919)"),
            )
            assertEquals("Dynamic text & timestamps MUST NOT change structural hash", hashA, hashASameLayoutNewText)

            val hashModal = RsiSkillCompiler.computeViewHierarchyHash(
                "com.tencent.mm",
                "ChattingUI",
                listOf("[1]C\"版本升级弹窗\"@(500,400)", "[2]C\"暂不更新\"@(500,600)"),
            )
            assertTrue("Unexpected modal MUST flip structural hash", hashA != hashModal)

            val steps1 = listOf(
                RsiSkillCompiler.SkillStep("os_open_app", """{"app":"微信"}""", expectedActivity = "LauncherUI"),
                RsiSkillCompiler.SkillStep("os_click_and_type", """{"query":"搜索","text":"张三"}""", targetResourceId = "com.tencent.mm:id/search"),
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"张三"}"""),
                RsiSkillCompiler.SkillStep("os_type_text", """{"text":"晚上一起吃饭"}""", expectedActivity = "ChattingUI", expectedHierarchyHash = hashA, postContract = "TYPE_READBACK"),
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"发送"}""", expectedActivity = "ChattingUI", expectedHierarchyHash = hashA, postContract = "SEND_BUBBLE"),
            )
            // Two verified trajectories distill a parameterized System-0 skill automatically!
            assertNull(rsi.recordExecution("微信给张三发消息：晚上一起吃饭", "deepseek_flash", "deepseek-flash", 900L, true, false, steps1, screenBucket = bucket))
            val steps2 = listOf(
                RsiSkillCompiler.SkillStep("os_open_app", """{"app":"微信"}""", expectedActivity = "LauncherUI"),
                RsiSkillCompiler.SkillStep("os_click_and_type", """{"query":"搜索","text":"李四"}""", targetResourceId = "com.tencent.mm:id/search"),
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"李四"}"""),
                RsiSkillCompiler.SkillStep("os_type_text", """{"text":"明天十点开会"}""", expectedActivity = "ChattingUI", expectedHierarchyHash = hashA, postContract = "TYPE_READBACK"),
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"发送"}""", expectedActivity = "ChattingUI", expectedHierarchyHash = hashA, postContract = "SEND_BUBBLE"),
            )
            val compiled = rsi.recordExecution("微信给李四发消息：明天十点开会", "deepseek_flash", "deepseek-flash", 850L, true, false, steps2, screenBucket = bucket)
            assertNotNull("2nd matching trajectory must auto-distill parameterized System-0 skill", compiled)
            assertEquals(2, compiled!!.paramSlots.size)

            // 3rd run with BRAND NEW arguments matches 0-LLM parameterized template on same foldable bucket!
            val matched = rsi.matchCompiledSkillWithBindings("微信给王五发消息：方案已经发邮箱了", screenBucket = bucket)
            assertNotNull("Brand new args must match parameterized JIT skill", matched)
            assertEquals("JIT_PARAM_TEMPLATE", matched!!.matchKind)
            assertTrue(matched.boundSteps[1].argsJson.contains("王五"))
            assertTrue(matched.boundSteps[3].argsJson.contains("方案已经发邮箱了"))
            // Different foldable screen bucket (unfolded inner screen) MUST NOT reuse folded bucket skill!
            assertNull(rsi.matchCompiledSkillWithBindings("微信给王五发消息：方案已经发邮箱了", screenBucket = "w18x15_FLAT_d0"))

            // State-machine drift detection + in-place hot update!
            val drift = rsi.verifyStepState(matched.boundSteps[3], "ChattingUI", hashModal)
            assertFalse(drift.matched)
            assertEquals("HIERARCHY_DRIFT", drift.mismatchKind)

            val newSteps = steps2.map { if (it.expectedHierarchyHash == hashA) it.copy(expectedHierarchyHash = hashModal) else it }
            val updated = rsi.hotUpdateSkill(compiled.id, "微信给李四发消息：明天十点开会", newSteps, screenBucket = bucket)
            assertNotNull(updated)
            assertEquals(2, updated!!.version)
            val reMatched = rsi.matchCompiledSkillWithBindings("微信给赵六发消息：收到", screenBucket = bucket)
            assertNotNull(reMatched)
            assertTrue(rsi.verifyStepState(reMatched!!.boundSteps[3], "ChattingUI", hashModal).matched)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun apiCircuitScorerPrioritizesLowLatencyAndDemotesCoolingRoutes() {
        val clock = AtomicLong(500_000L)
        val scorer = SolApiCircuitScorer(nowMsProvider = { clock.get() })
        val routes = listOf("primary_ds", "backup_router")

        // Healthy primary stays sticky even if backup is slightly faster
        scorer.recordSuccess("primary_ds", 420L)
        scorer.recordSuccess("backup_router", 300L)
        assertEquals(listOf("primary_ds", "backup_router"), scorer.prioritize(routes) { it })

        // Rate-limit/timeout on primary puts it into cooldown -> backup jumps to #1 immediately
        scorer.recordFailure("primary_ds", isRateLimitOrTimeout = true)
        assertEquals(listOf("backup_router", "primary_ds"), scorer.prioritize(routes) { it })

        // After cooldown expires and primary proves consistent fast recovery, primary reclaims #1 smoothly
        clock.addAndGet(20_000L)
        repeat(3) { scorer.recordSuccess("primary_ds", 280L) }
        assertEquals(listOf("primary_ds", "backup_router"), scorer.prioritize(routes) { it })
    }

    @Test
    fun uiTreeDiffCompactWithRecoveryHintsSurfacesModalAndAntiLoopGuidance() {
        val screen = """
            d=0 pkg=com.taobao.taobao 1080x2400
            [1]C"跳过广告 3s"@(900,80)
            [2]C"首页"@(100,950)
        """.trimIndent()
        val out = UiTreeDiff.compactWithRecoveryHints(
            previous = screen,
            current = screen,
            consecutiveNoChangeCount = 2,
            maxChars = 1_200,
        )
        assertTrue("Must detect ad skip modal: $out", out.contains("弹窗直通") && out.contains("跳过广告"))
        assertTrue("Must emit 2-step zero-delta anti-loop recovery hint: $out", out.contains("停滞自愈") && out.contains("os_crop_refine"))
    }
}
