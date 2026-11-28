/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.agent.GroundedActionResult
import ai.sol.next.core.agent.SolGroundedAgent
import ai.sol.next.core.agent.UiBounds
import ai.sol.next.core.agent.UiElement
import ai.sol.next.core.agent.UiSnapshot
import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.core.chat.SolTaskReportStore
import ai.sol.next.core.graph.CognitiveEvent
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.rsi.RsiSkillCompiler
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SolTaskReportAndGoalTest {

    private fun sseToolCall(id: String, name: String, argsJson: String): String {
        val escapedArgs = argsJson.replace("\\", "\\\\").replace("\"", "\\\"")
        return buildString {
            append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"planning\",\"tool_calls\":[{\"index\":0,\"id\":\"$id\",\"type\":\"function\",\"function\":{\"name\":\"$name\",\"arguments\":\"$escapedArgs\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
    }

    @Test
    fun reportArchivePersistsMultiRoundsParsesChineseQueriesAndBackfillsLegacyConversations() {
        val dir = File(System.getProperty("java.io.tmpdir"), "sol_rep_test_${System.nanoTime()}").apply { mkdirs() }
        val file = File(dir, "reports.json")
        try {
            val store = SolTaskReportStore(file)
            val r1 = store.upsertReport(
                id = "t1",
                threadId = "th_a",
                title = "查看拼多多2026年1到4月订单",
                reportText = "第1轮已查完 1~4 月订单，共计 **6 笔**，合计 **¥420**：蓝牙耳机 ¥89、机械键盘 ¥249、保温杯 ¥82。",
                logs = listOf("✓ 直达应用：拼多多", "✓ 滚动查找：down"),
                verified = true,
            )
            val r2 = store.upsertReport(
                id = "t2",
                threadId = "th_a",
                title = "查看拼多多2026年5到8月订单",
                reportText = "第2轮已查完 5~8 月订单，共计 **4 笔**，合计 **¥310**：充电宝 ¥99、数据线 ¥29、咖啡豆 ¥182。",
                logs = listOf("✓ 滚动查找：down"),
                verified = true,
            )
            assertNotNull(r1)
            assertNotNull(r2)
            assertEquals(1, r1!!.roundIndex)
            assertEquals(2, r2!!.roundIndex)

            // Reload from disk -> must preserve all rounds verbatim
            val reloaded = SolTaskReportStore(file)
            assertEquals(2, reloaded.reportsForThread("th_a").size)
            assertTrue(reloaded.getByThreadAndRound("th_a", 1)!!.reportText.contains("机械键盘 ¥249"))

            // Parse Chinese round references accurately
            assertEquals(setOf(1), SolTaskReportStore.parseRequestedRounds("帮我看一下第一轮报告", maxRound = 2))
            assertEquals(setOf(1, 2), SolTaskReportStore.parseRequestedRounds("查前两轮的报告", maxRound = 2))
            assertEquals(setOf(2), SolTaskReportStore.parseRequestedRounds("上一轮报告是什么", maxRound = 2))

            // Direct 0ms recall replies cleanly for view requests, returns null for synthesis requests
            val direct = reloaded.tryBuildDirectRecallReply("把第1轮的报告给我看", "th_a")
            assertNotNull(direct)
            assertTrue(direct!!.first.contains("机械键盘 ¥249"))
            assertNull(reloaded.tryBuildDirectRecallReply("把前两轮的报告汇总并对比一下", "th_a"))

            // Relevant context injects full reports for synthesis follow-ups
            val ctx = reloaded.buildRelevantReportsContext("把前两轮的报告汇总并对比一下", "th_a")
            assertTrue(ctx.contains("机械键盘 ¥249") && ctx.contains("咖啡豆 ¥182"))

            // Tool queries (list / read / search / merge_thread) return verbatim content
            val merged = reloaded.handleToolQuery(op = "merge_thread", threadId = "th_a")
            assertTrue(merged.contains("第 1 轮报告") && merged.contains("第 2 轮报告"))
            val searched = reloaded.handleToolQuery(op = "search", threadId = "th_a", query = "咖啡豆")
            assertTrue(searched.contains("¥182"))

            // Idempotent legacy backfill from SolConversationStore recovers old v9.0.4 turns!
            val legacyThread = SolConversationStore.ConversationThread(
                id = "th_legacy",
                title = "老版本长任务",
                updatedAtMs = System.currentTimeMillis(),
                turns = listOf(
                    SolConversationStore.PersistedTurn(
                        id = "old_1",
                        intentText = "统计淘宝账单",
                        replyText = "旧版本第1轮淘宝账单报告：共 5 笔，总计 ¥680。",
                        routeInfo = "内置云端",
                    ),
                ),
            )
            assertEquals(1, reloaded.backfillFromConversations(listOf(legacyThread)))
            assertEquals(0, reloaded.backfillFromConversations(listOf(legacyThread)))
            assertEquals(1, reloaded.reportsForThread("th_legacy").size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun agentRunsUnboundedBeyondSixtyProgressingStepsWithoutPrematureStepLimit() = runBlocking {
        val server = MockWebServer()
        // 62 progressing steps (> legacy MAX_ROUNDS=56!) followed by verified task_finish!
        val totalProgressSteps = 62
        for (i in 1..totalProgressSteps) {
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(sseToolCall("tc_scroll_$i", "ui_scroll", """{"direction":"down"}""")),
            )
        }
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sseToolCall(
                        "tc_done",
                        "task_finish",
                        """{"status":"done","summary":"已经为你彻底翻完拼多多全部 62 页商品订单，共计 **62 笔**，全部统计核验完毕，每一页记录、商品金额与时间都已逐条完整核对确认，无需分轮续查。","evidence":"已滑到底部显示没有更多"}""",
                    ),
                ),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_unbounded", ".json"))
            var page = 0
            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "com.xunmeng.pinduoduo"
                override fun readUiGraphSummary() = "page=$page"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "已打开拼多多"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun captureGroundedSnapshot(includeAnnotatedImage: Boolean): UiSnapshot =
                    UiSnapshot(
                        snapshotId = page.toLong() + 1L,
                        pkg = "com.xunmeng.pinduoduo",
                        activity = "OrderListActivity",
                        structuralHash = "hash_page_$page",
                        elements = listOf(
                            UiElement(1, "text", "2026年订单第${page + 1}页", bounds = UiBounds(20, 120, 900, 220)),
                            UiElement(2, "text", "商品#$page ¥${10 + page}", bounds = UiBounds(20, 240, 900, 340)),
                        ),
                    )
                override suspend fun groundedScroll(direction: String, id: Int?, findText: String?, maxPages: Int): GroundedActionResult {
                    page++
                    return GroundedActionResult(ok = true, summary = "✓ 已翻至第 $page 页", scrollState = "MOVED")
                }
            }
            val agent = SolGroundedAgent(mesh, rsi, fakeOs)
            val events = agent.execute("把拼多多全部订单彻底翻完并统计总数").toList()
            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()

            assertEquals("Agent must execute ALL 62 progressing steps without 56-step cutoff", totalProgressSteps, page)
            assertTrue("Task must finish verified", done.verified)
            assertTrue("Final reply must confirm full 62-page completion", done.finalText.contains("62 笔"))

            // Verify first request contains explicit Goal Contract!
            val firstReq = server.takeRequest().body.readUtf8()
            assertTrue("Initial prompt must pin explicit Goal Contract", firstReq.contains("核心任务目标与完成标准"))
            assertTrue("Initial prompt must state unbounded policy", firstReq.contains("无步数限制"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun antiPrematureFinishGateRejectsIncompleteSummaryAndCompletesTask() = runBlocking {
        val server = MockWebServer()
        // Attempt 1: model tries to quit early with incomplete wording -> MUST be blocked!
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sseToolCall(
                        "tc_premature",
                        "task_finish",
                        """{"status":"done","summary":"由于步数限制尚未查完，先汇报到这里，后续你可以继续往下查。","evidence":"只看了第一页"}""",
                    ),
                ),
        )
        // Attempt 2: after being blocked, model scrolls and completes the real task!
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseToolCall("tc_scroll", "ui_scroll", """{"direction":"down"}""")),
        )
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sseToolCall(
                        "tc_real_done",
                        "task_finish",
                        """{"status":"done","summary":"已经帮你把淘宝今年的全部订单翻到底并逐条核查完毕，今年共购买 **3 件商品**，合计 **¥299**，所有明细、下单日期与实付金额均已在页面完整核实。","evidence":"已翻至列表底部「没有更多」"}""",
                    ),
                ),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_gate", ".json"))
            var scrolled = 0
            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "com.taobao.taobao"
                override fun readUiGraphSummary() = "scrolled=$scrolled"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "ok"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun captureGroundedSnapshot(includeAnnotatedImage: Boolean): UiSnapshot =
                    UiSnapshot(
                        snapshotId = scrolled.toLong() + 1L,
                        pkg = "com.taobao.taobao",
                        activity = "OrderActivity",
                        structuralHash = "h_$scrolled",
                        elements = listOf(UiElement(1, "text", if (scrolled > 0) "没有更多" else "订单1", bounds = UiBounds(10, 100, 900, 200))),
                    )
                override suspend fun groundedScroll(direction: String, id: Int?, findText: String?, maxPages: Int): GroundedActionResult {
                    scrolled++
                    return GroundedActionResult(ok = true, summary = "✓ 已滚动到底部", scrollState = "MOVED")
                }
            }
            val agent = SolGroundedAgent(mesh, rsi, fakeOs)
            val events = agent.execute("去淘宝查看今年买了多少东西").toList()
            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()

            assertEquals("Premature finish must be rejected so model keeps scrolling", 1, scrolled)
            assertTrue(done.verified)
            assertTrue(done.finalText.contains("3 件商品"))
            assertFalse(done.finalText.contains("步数限制"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun deadStallFuseHaltsZeroProgressLoopSafelyWithStrategyPivots() = runBlocking {
        val server = MockWebServer()
        // Enqueue exactly STALL_FUSE_LIMIT zero-progress clicks -> must fuse cleanly at STALL_FUSE_LIMIT (14) + 1 synthesis fallback!
        repeat(SolGroundedAgent.STALL_FUSE_LIMIT) { i ->
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(sseToolCall("tc_stuck_$i", "ui_click", """{"id":1,"reason":"重试点击"}""")),
            )
        }
        // Final synthesis response
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"当前页面持续无响应，已安全暂停，建议检查弹窗或网络后继续。\"}}]}\n\ndata: [DONE]\n\n"),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_fuse", ".json"))
            val frozenSnap = UiSnapshot(
                snapshotId = 1L,
                pkg = "com.example.frozen",
                activity = "FrozenActivity",
                structuralHash = "frozen_hash",
                elements = listOf(UiElement(1, "btn", "加载中", bounds = UiBounds(100, 100, 500, 200), clickable = true)),
            )
            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "com.example.frozen"
                override fun readUiGraphSummary() = "frozen"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "ok"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun captureGroundedSnapshot(includeAnnotatedImage: Boolean): UiSnapshot = frozenSnap
                override suspend fun groundedClick(id: Int?, text: String?, xNorm: Int?, yNorm: Int?, longPress: Boolean, longPressDurationMs: Long): GroundedActionResult =
                    GroundedActionResult(ok = false, summary = "执行失败：控件无响应")
            }
            val agent = SolGroundedAgent(mesh, rsi, fakeOs)
            val events = agent.execute("点击冻结页面上的按钮").toList()
            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()

            assertFalse("Stall fuse termination must mark verified=false", done.verified)
            assertTrue("Stall fuse must break cleanly around STALL_FUSE_LIMIT (not loop forever)", server.requestCount <= SolGroundedAgent.STALL_FUSE_LIMIT + 2)
            assertFalse("Must not blame artificial step limits", done.finalText.contains("步数上限"))

            // Verify strategy-pivot injection happened at stall streak 4!
            var sawPivotPrompt = false
            repeat(server.requestCount) {
                val body = server.takeRequest().body.readUtf8()
                if (body.contains("深度恢复") && body.contains("策略切换")) sawPivotPrompt = true
            }
            assertTrue("Must inject deep-recovery strategy pivot prompt during stalls", sawPivotPrompt)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun nativeReportQueryAndConnectorPluginToolsInvokeProvidersEndToEnd() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseToolCall("tc_q", "task_report_query", """{"op":"read","round":1}""")),
        )
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sseToolCall(
                        "tc_push",
                        "connector_plugin",
                        """{"channel":"feishu","action":"send","title":"第1轮订单汇总","content":"第1轮共6笔合计¥420"}""",
                    ),
                ),
        )
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    sseToolCall(
                        "tc_end",
                        "task_finish",
                        """{"status":"done","summary":"已读取第 1 轮完整报告并成功推送至飞书群机器人。","evidence":"飞书推送返回成功"}""",
                    ),
                ),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_tools", ".json"))
            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "ai.sol.next"
                override fun readUiGraphSummary() = "sol"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "ok"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun captureGroundedSnapshot(includeAnnotatedImage: Boolean): UiSnapshot =
                    UiSnapshot(
                        snapshotId = 1L,
                        pkg = "ai.sol.next",
                        activity = "Main",
                        structuralHash = "h1",
                        elements = emptyList(),
                    )
            }
            var queriedRound: Int? = null
            var pushedChannel = ""
            var pushedContent = ""
            val agent = SolGroundedAgent(
                mesh = mesh,
                rsi = rsi,
                rawOs = fakeOs,
                reportArchiveQueryProvider = { op, _, round, _, _ ->
                    queriedRound = round
                    "=== 第 $round 轮报告 ($op) ===\n第1轮共6笔合计¥420"
                },
                connectorPluginProvider = { channel, _, title, content, _ ->
                    pushedChannel = channel
                    pushedContent = "$title|$content"
                    "✓ 已成功推送至飞书群机器人（85ms）"
                },
            )
            val events = agent.execute("把第1轮报告发到飞书群").toList()
            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()

            assertEquals(1, queriedRound)
            assertEquals("feishu", pushedChannel)
            assertTrue(pushedContent.contains("¥420"))
            assertTrue(done.verified)
            assertTrue(done.finalText.contains("飞书"))
        } finally {
            server.shutdown()
        }
    }
}
