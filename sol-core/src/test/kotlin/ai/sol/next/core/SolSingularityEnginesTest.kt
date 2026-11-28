/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.frontier.SolAgentSwarmEngine
import ai.sol.next.core.frontier.SolCodeSandboxEngine
import ai.sol.next.core.frontier.SolDeepResearchEngine
import ai.sol.next.core.frontier.SolGenMiniAppEngine
import ai.sol.next.core.frontier.SolKnowledgeGraphEngine
import ai.sol.next.core.frontier.SolPromptEvolutionEngine
import ai.sol.next.core.frontier.SolTestTimeSearchEngine
import ai.sol.next.core.frontier.SolWorldModelEngine
import ai.sol.next.core.net.SolMeshClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SolSingularityEnginesTest {

    @Test
    fun codeSandboxComputesExactMathBillStatsUnitsAndDates() {
        val m = SolCodeSandboxEngine.evalMath("(199.5 * 3 + 89.2 - 50) * 0.88")
        assertTrue(m.ok)
        assertEquals(561.176, m.numericValue!!, 0.001)

        val st = SolCodeSandboxEngine.computeStats("订单A 199.5, 订单B 89.5, 订单C 311")
        assertTrue(st.ok)
        assertTrue(st.summary.contains("总和 (SUM)：600") && st.summary.contains("均值 (AVG)：200"))

        val unit = SolCodeSandboxEngine.convertUnit(100.0, "c", "f")
        assertTrue(unit.ok)
        assertEquals(212.0, unit.numericValue!!, 0.01)

        val date = SolCodeSandboxEngine.computeDate("diff", "2026-01-01", "2026-01-31")
        assertTrue(date.ok)
        assertEquals(30.0, date.numericValue!!, 0.01)
    }

    @Test
    fun worldModelPredictsSuccessAndRanksPlansViaBellmanRollout() {
        val dir = Files.createTempDirectory("sol_wm_test").toFile()
        try {
            val file = File(dir, "wm.json")
            val wm = SolWorldModelEngine(file)
            repeat(4) { wm.recordTransition("taobao|home", "click:搜索", "taobao|search", true, 120L) }
            repeat(4) { wm.recordTransition("taobao|home", "click:广告", "taobao|home", false, 200L) }

            val good = wm.predictAction("taobao|home", "click:搜索")
            val bad = wm.predictAction("taobao|home", "click:广告")
            assertEquals("HIGH_CONFIDENCE", good.riskFlag)
            assertEquals("LOOP_LIKELY", bad.riskFlag)
            assertTrue(good.predictedSuccessProb > bad.predictedSuccessProb)

            val goodVal = wm.simulatePlanValue("taobao|home", listOf("click:搜索"))
            val badVal = wm.simulatePlanValue("taobao|home", listOf("click:广告"))
            assertTrue(goodVal > badVal)

            val reloaded = SolWorldModelEngine(file)
            assertEquals(8L, reloaded.snapshot.value.totalTransitions)
            assertTrue(reloaded.formatScreenPriors("taobao|home").contains("高成功"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun knowledgeGraphExtractsTriplesAndPerforms2HopGraphRagRecall() {
        val dir = Files.createTempDirectory("sol_kg_test").toFile()
        try {
            val file = File(dir, "kg.json")
            val kg = SolKnowledgeGraphEngine(file)
            kg.upsertTriple("用户", "偏好", "AirPods Pro 2")
            kg.upsertTriple("AirPods Pro 2", "最低价平台", "京东自营 ¥1399")
            kg.ingestFromText("总结：iPhone 17 最低价 ¥5999，常用地址：上海张江高科")

            val reloaded = SolKnowledgeGraphEngine(file)
            // Query "用户" should reach "京东自营 ¥1399" via 2-hop traversal through "AirPods Pro 2"!
            val twoHop = reloaded.queryGraph("用户的耳机偏好", maxHops = 2)
            assertTrue(twoHop.any { it.obj.contains("1399") })
            assertTrue(reloaded.formatPromptContext("iPhone 17").contains("5999"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun swarmDeepResearchTreeSearchPromptEvolutionAndMiniAppsWorkEndToEnd() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                return when {
                    path.startsWith("/search") -> MockResponse().setBody(
                        """<html><body><a href="${server.url("/article1")}">2026 Flagship Mobile AI Agent Benchmark Report</a></body></html>""",
                    )
                    path == "/article1" -> MockResponse().setBody(
                        """<html><body><script>ignore()</script><h1>2026 Report</h1><p>Sol Next achieves 99% completion with 72ms local reflex and background virtual screen.</p></body></html>""",
                    )
                    path.endsWith("/chat/completions") -> {
                        val reply = when {
                            body.contains("PRM") -> "SCORE: 93\nCRITIQUE: 逻辑严密且边界清晰"
                            body.contains("搜索关键词") -> "2026 mobile AI agent\nSol Next benchmark"
                            body.contains("HTML5") -> "```html\n<!DOCTYPE html><html><body><h1>Custom Mini App</h1></body></html>\n```"
                            else -> "综合结论：采用并行架构与端云协同方案可实现最高效率与准确度 [1]。"
                        }
                        val contentJson = kotlinx.serialization.json.JsonPrimitive(reply).toString()
                        MockResponse()
                            .addHeader("Content-Type", "text/event-stream")
                            .setBody("data: {\"choices\":[{\"delta\":{\"content\":$contentJson}}]}\n\ndata: [DONE]\n\n")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString(),
                deepseekApiKey = "test-key",
            )

            // 1. 4-Agent Swarm Council
            val swarmRes = SolAgentSwarmEngine(mesh).runCouncil("设计最优跨平台比价架构")
            assertEquals(3, swarmRes.specialists.size)
            assertTrue(swarmRes.finalSynthesis.contains("综合结论"))

            // 2. Autonomous Multi-Hop Web Deep Research
            val dr = SolDeepResearchEngine(
                mesh = mesh,
                searchEndpointOverride = server.url("/search?q={query}").toString(),
            ).runResearch("2026 手机 AI 智能体基准对比", depth = "fast")
            assertTrue(dr.sources.isNotEmpty())
            assertTrue(dr.sources.first().excerpt.contains("72ms"))
            assertTrue(dr.markdownReport.contains("参考来源"))

            // 3. Test-Time Compute Tree Search + PRM Verifier
            val tts = SolTestTimeSearchEngine(mesh).solveWithTreeSearch("如何降低端云协同延迟？")
            assertEquals(3, tts.branches.size)
            assertEquals(93, tts.branches.first().verifierScore)
            assertTrue(tts.refinedAnswer.isNotBlank())

            // 4. AlphaEvolve Goal Optimizer (offline + LLM)
            val evOff = SolPromptEvolutionEngine.evolveGoal(null, "帮我买耳机")
            assertTrue(evOff.evolved.contains("报告"))

            // 5. Generative Mini-App Studio
            assertEquals(4, SolGenMiniAppEngine.BUILT_IN_APPS.size)
            val genApp = SolGenMiniAppEngine.generateMiniApp(mesh, "倒计时小工具")
            assertTrue(genApp.html.startsWith("<!DOCTYPE html>"))
        } finally {
            server.shutdown()
        }
    }
}
