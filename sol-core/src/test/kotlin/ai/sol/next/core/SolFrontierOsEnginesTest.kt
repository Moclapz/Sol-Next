/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.memory.SolTitansMemory
import ai.sol.next.core.plugins.SolMcpA2aClient
import ai.sol.next.core.proactive.SolMagicCueEngine
import ai.sol.next.core.rsi.SolTeachRepeatEngine
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SolFrontierOsEnginesTest {

    @Test
    fun titansMemoryScoresSurpriseRecallsByGoalAndPersists() {
        val dir = Files.createTempDirectory("sol_titans_test").toFile()
        try {
            val file = File(dir, "titans.json")
            val mem = SolTitansMemory(file)

            val m1 = mem.observeAndMemorize(
                topic = "咖啡偏好",
                content = "用户偏好不加糖冰美式，平时公司收货地址在张江高科，预算30元以内",
                category = "个人偏好",
            )
            assertNotNull(m1)
            assertTrue(m1!!.surpriseScore >= SolTitansMemory.SURPRISE_THRESHOLD)

            val m2 = mem.observeAndMemorize(
                topic = "淘宝比价规律",
                content = "购买 AirPods Pro 2 时京东自营实付 ¥1399 最低价，百亿补贴需避坑非国行版本",
                category = "数据结论",
            )
            assertNotNull(m2)

            val reloaded = SolTitansMemory(file)
            val hits = reloaded.retrieveForGoal("帮我买一杯美式咖啡送到公司")
            assertTrue(hits.isNotEmpty())
            assertEquals("咖啡偏好", hits.first().topic)

            val ctx = reloaded.formatPromptContext("帮我比价 AirPods Pro 2")
            assertTrue(ctx.contains("Titans 长期惊喜记忆") && ctx.contains("1399"))

            assertTrue(reloaded.togglePin(m1.id))
            assertTrue(reloaded.memories.value.first { it.id == m1.id }.pinned)
            assertEquals(1, reloaded.clearUnpinned())
            assertEquals(1, reloaded.memories.value.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun teachRepeatEngineExtractsSlotsRendersAndCapturesMacros() {
        val dir = Files.createTempDirectory("sol_teach_repeat_test").toFile()
        try {
            val file = File(dir, "macros.json")
            val engine = SolTeachRepeatEngine(file)
            assertTrue("Should ship 10 built-in Pro Macros", engine.allMacros().size >= 10)

            val custom = engine.saveMacro(
                title = "每周竞品追踪",
                promptTemplate = "帮我搜索 {{产品名}} 在 {{平台}} 的最新价格和差评，汇总后推给 {{接收人}}",
                defaultValues = mapOf("平台" to "京东", "接收人" to "飞书群"),
            )
            assertEquals(listOf("产品名", "平台", "接收人"), custom.slots)

            val rendered = SolTeachRepeatEngine.renderPrompt(
                custom,
                mapOf("产品名" to "RTX 5090", "平台" to "淘宝"),
            )
            assertTrue(rendered.contains("RTX 5090") && rendered.contains("淘宝") && rendered.contains("飞书群"))

            val captured = engine.captureFromCompletedTask(
                title = "拼多多对账流程",
                intent = "打开拼多多查今年订单并汇总",
                stepLogs = listOf("打开拼多多", "进入我的订单", "翻页汇总明细"),
            )
            assertTrue(captured.stepHints.size == 3)
            engine.recordRun(captured.id)

            val reloaded = SolTeachRepeatEngine(file)
            assertEquals(1, reloaded.allMacros().first { it.id == captured.id }.runCount)
            assertTrue(reloaded.deleteMacro(custom.id))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mcpStreamableHttpAndGoogleA2aProtocolWorkEndToEnd() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                return when {
                    path == "/mcp" && body.contains("\"initialize\"") ->
                        MockResponse()
                            .addHeader("Mcp-Session-Id", "sess-42")
                            .setBody("""{"jsonrpc":"2.0","id":"init-1","result":{"protocolVersion":"2025-03-26"}}""")
                    path == "/mcp" && body.contains("\"tools/list\"") ->
                        MockResponse().setBody(
                            "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":\"list-1\",\"result\":{\"tools\":[{\"name\":\"notion_search\",\"description\":\"Search Notion workspace\"},{\"name\":\"ha_toggle\",\"description\":\"Control smart home lights\"}]}}\n\n",
                        )
                    path == "/mcp" && body.contains("\"tools/call\"") ->
                        MockResponse().setBody(
                            """{"jsonrpc":"2.0","id":"call-1","result":{"content":[{"type":"text","text":"✓ 已打开客厅灯光（亮度 80%）"}]}}""",
                        )
                    path == "/.well-known/agent-card.json" ->
                        MockResponse().setBody(
                            """{"protocolVersion":"1.0.0","name":"ResearchPro Agent","description":"Deep web research agent","url":"${server.url("/a2a/rpc")}","skills":[{"id":"deep_search","name":"深度竞品检索"},{"id":"pdf_digest","name":"论文精读"}]}""",
                        )
                    path == "/a2a/rpc" && body.contains("\"tasks/send\"") ->
                        MockResponse().setBody(
                            """{"jsonrpc":"2.0","id":"sol-1","result":{"status":{"state":"completed","message":{"role":"agent","parts":[{"type":"text","text":"已完成 2026 移动端智能体论文对比总结"}]}}}}""",
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val mcpUrl = server.url("/mcp").toString()
            val listRes = SolMcpA2aClient.mcpListTools(mcpUrl, bearerToken = "tok-1")
            assertTrue(listRes.message, listRes.ok)
            assertEquals(2, listRes.tools.size)
            assertEquals("notion_search", listRes.tools[0].name)

            val callRes = SolMcpA2aClient.mcpCallTool(mcpUrl, "ha_toggle", """{"room":"living"}""")
            assertTrue(callRes.ok)
            assertTrue(callRes.output.contains("客厅灯光"))

            val a2aBase = server.url("/").toString().trimEnd('/')
            val disc = SolMcpA2aClient.a2aDiscoverAgent(a2aBase)
            assertTrue(disc.message, disc.ok)
            assertEquals("ResearchPro Agent", disc.name)
            assertEquals(2, disc.skills.size)

            val taskRes = SolMcpA2aClient.a2aSendTask(disc.rpcUrl, "总结最新移动 Agent 论文")
            assertTrue(taskRes.ok)
            assertEquals("completed", taskRes.state)
            assertTrue(taskRes.output.contains("论文对比总结"))

            val selfCard = SolMcpA2aClient.buildSolNextAgentCardJson("9.0.8", "Pixel 9", connectedMcpCount = 1, wechatReady = true, feishuReady = true)
            assertTrue(selfCard.contains("\"protocolVersion\": \"1.0.0\"") && selfCard.contains("multiAgentSwarm") && selfCard.contains("worldModelSimulator"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun magicCue20DetectsFlightEcomMeetingCurrencyAndUrlContexts() {
        val ecom = SolMagicCueEngine.evaluate(clipboardText = "89￥CZ0001 xYzAbCdEfGh￥ https://m.tb.cn/h.5x 索尼耳机")
        assertNotNull(ecom)
        assertTrue(ecom!!.label.contains("三平台同款比价"))

        val flight = SolMagicCueEngine.evaluate(clipboardText = "CA1831")
        assertNotNull(flight)
        assertTrue(flight!!.label.contains("CA1831"))

        val meeting = SolMagicCueEngine.evaluate(clipboardText = "明天下午3点开会讨论Q4发布计划")
        assertNotNull(meeting)
        assertTrue(meeting!!.label.contains("日程提醒"))

        val fx = SolMagicCueEngine.evaluate(clipboardText = "Mac Mini M4 price $599")
        assertNotNull(fx)
        assertTrue(fx!!.label.contains("$599"))

        val url = SolMagicCueEngine.evaluate(clipboardText = "https://arxiv.org/abs/2501.00663")
        assertNotNull(url)
        assertTrue(url!!.label.contains("精读总结"))
    }
}
