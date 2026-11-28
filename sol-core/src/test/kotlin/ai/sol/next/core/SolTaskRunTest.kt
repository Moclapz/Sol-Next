/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.graph.CognitiveEvent
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.graph.SolActionContractVerifier
import ai.sol.next.core.graph.SolScopedOsDriver
import ai.sol.next.core.graph.SolTaskRun
import ai.sol.next.core.graph.TriSystemOrchestrator
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.rsi.RsiSkillCompiler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SolTaskRunTest {
    private open class Phone : OsDriverPort {
        var foreground = "com.tencent.mm"
        val launches = mutableListOf<String>()
        val clicks = mutableListOf<String>()

        override fun isConnected() = true
        override fun currentForegroundPackage() = foreground
        override fun readUiGraphSummary() = "[1]T\"张三\"@500,90\n[2]C\"发送\"@900,860"
        override suspend fun tap(xNorm: Int, yNorm: Int) = "✓ 点击"
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "✓ 滑动"
        override suspend fun globalAction(action: String) = "✓ 返回"
        override suspend fun openApp(query: String): String {
            launches += query
            foreground = if (query == "微信") "com.tencent.mm" else "com.taobao.taobao"
            return "已打开$query"
        }
        override suspend fun clickText(query: String): String {
            clicks += query
            return SolActionContractVerifier.SEND_CONFIRMATION_PENDING
        }
    }

    @Test
    fun quotedMessageAndUnrelatedForegroundCannotOpenOrOperateTaobao() = runTest {
        val run = SolTaskRun("在微信给张三发消息：今晚到了，然后打开淘宝")
        val phone = Phone()
        val scoped = SolScopedOsDriver(phone)
        withContext(run) {
            for (result in listOf(scoped.openApp("淘宝"), scoped.openDeepLink("taobao://home"))) {
                assertTrue(result.startsWith("执行失败"))
            }
            phone.foreground = "com.taobao.taobao"
            assertTrue(scoped.clickText("发送").startsWith("执行失败"))
            assertEquals(emptyList<String>(), phone.launches)
            assertEquals(emptyList<String>(), phone.clicks)

            run.updateGoalWithUserSteer("切换到淘宝搜索耳机")
            assertTrue(scoped.openApp("淘宝").startsWith("已打开"))
            assertTrue(scoped.openApp("微信").startsWith("执行失败"))
        }
        val specified = SolTaskRun("在微信给张三发消息，然后去淘宝搜耳机")
        assertTrue(specified.allowsTarget("微信"))
        assertTrue(specified.allowsTarget("淘宝"))
        assertFalse(specified.allowsTarget("京东"))
        val withQuotedBody = SolTaskRun("在微信给张三发消息：「去京东」，然后打开淘宝")
        assertTrue(withQuotedBody.allowsTarget("淘宝"))
        assertFalse(withQuotedBody.allowsTarget("京东"))
    }

    @Test
    fun completionRequiresTheMatchingObservedEffect() {
        val message = SolTaskRun("微信发消息给张三：已到家")
        message.recordLaunch("已打开微信")
        message.recordUi("✓ 已点击发送")
        assertNotNull(message.missingEvidence())
        message.recordUi("✓ 已核对新消息内容（12ms）")
        assertNull(message.missingEvidence())

        val search = SolTaskRun("打开淘宝然后搜索蓝牙耳机")
        search.recordLaunch("已打开淘宝")
        search.recordScreen("[1]T\"搜索结果\"\n[2]T\"蓝牙音箱\"", "com.taobao.taobao")
        assertNotNull(search.missingEvidence())
        search.recordScreen("[1]T\"搜索结果\"\n[2]T\"蓝牙耳机\"", "com.taobao.taobao")
        assertNull(search.missingEvidence())
    }

    @Test
    fun cancelledTaskCannotWriteAgainAfterAnotherRunStarts() = runTest {
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val phone = object : Phone() {
            override suspend fun openApp(query: String): String {
                if (query == "淘宝") {
                    started.complete(Unit)
                    resume.await()
                }
                return super.openApp(query)
            }
        }
        val scoped = SolScopedOsDriver(phone)
        val old = launch(SolTaskRun("打开淘宝")) { scoped.openApp("淘宝") }
        started.await()
        old.cancelAndJoin()
        resume.complete(Unit)
        withContext(SolTaskRun("打开微信")) { scoped.openApp("微信") }
        assertEquals(listOf("微信"), phone.launches)
    }

    @Test
    fun streamedTaobaoStepCannotEscapeWeChatAndUnconfirmedSendIsTerminal() = runTest {
        val work = Files.createTempDirectory("sol-task-scope-test").toFile()
        val phone = Phone()
        MockWebServer().use { server ->
            server.enqueue(tool("os_batch_actions", """{"steps":[{"tool":"os_open_app","query":"淘宝"}]}"""))
            server.enqueue(tool("os_click_text", """{"query":"发送"}"""))
            val base = server.url("/").toString().trimEnd('/')
            try {
                val orchestrator = TriSystemOrchestrator(
                    mesh = SolMeshClient(base, base, "test", "", "", ""),
                    rsi = RsiSkillCompiler(File(work, "skills.json")),
                    os = phone,
                    parallelDualMindEnabled = { false },
                    streamingBatchExecEnabled = { true },
                )
                val events = orchestrator.execute(
                    userIntent = "继续完成当前要求",
                    history = listOf(SolMeshClient.ChatMessage("user", "打开淘宝")),
                    taskGoal = "在微信给张三发消息：晚上好",
                ).toList()
                assertEquals(emptyList<String>(), phone.launches)
                assertEquals(listOf("发送"), phone.clicks)
                assertEquals(2, server.requestCount)
                assertFalse(server.takeRequest().body.readUtf8().contains("打开淘宝"))
                assertTrue(events.filterIsInstance<CognitiveEvent.ToolFinished>().any { it.output.contains("已拦截") })
                val result = events.filterIsInstance<CognitiveEvent.Completed>().single()
                assertFalse(result.verified)
                assertEquals(SolActionContractVerifier.SEND_CONFIRMATION_PENDING, result.finalText)
                assertTrue(events.none { it is CognitiveEvent.SkillCompiled })
            } finally {
                work.deleteRecursively()
            }
        }
    }

    @Test
    fun oemSystemPackagesAreAcceptedWithinScopedTasks() {
        val run = ai.sol.next.core.graph.SolTaskRun("打开系统设置，然后打开计算器，再打开时钟")
        assertTrue(run.acceptsForeground("com.android.settings"))
        assertTrue(run.acceptsForeground("com.google.android.calculator"))
        assertTrue(run.acceptsForeground("com.sec.android.app.popupcalculator"))
        assertTrue(run.acceptsForeground("com.miui.calculator"))
        assertTrue(run.acceptsForeground("com.google.android.deskclock"))
        assertTrue(run.acceptsForeground("com.sec.android.app.clockpackage"))
        assertFalse(run.acceptsForeground("com.taobao.taobao"))
    }

    @Test
    fun weChatFormattedPhoneReadbackAndSendShortcutPrelaunchWork() {
        assertTrue(SolActionContractVerifier.matchesTypedText("138 0013 8000", "13800138000"))
        assertTrue(SolActionContractVerifier.matchesTypedText("138-0013-8000", "13800138000"))
        assertFalse(SolActionContractVerifier.matchesTypedText("138 0013 8001", "13800138000"))

        val scopedWeChat = SolTaskRun("帮我给文件传输助手发微信说测试你好")
        assertTrue(scopedWeChat.allowsTarget("微信"))
        assertFalse(scopedWeChat.allowsTarget("淘宝"))
        assertTrue(scopedWeChat.expectsSend())

        val plan = ai.sol.next.core.graph.SolInstantIntentLauncher.plan(
            "帮我给文件传输助手发微信说测试你好",
            currentForegroundPkg = "ai.sol.next",
        )
        assertTrue(
            "WeChat send intent should prelaunch WeChat at t=0ms",
            plan is ai.sol.next.core.graph.SolInstantIntentLauncher.InstantPlan.PrelaunchForLlm && plan.app == "微信",
        )
    }

    private fun tool(name: String, arguments: String): MockResponse {
        val function = buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        }
        val content = JsonPrimitive("已完成全部操作。")
        return MockResponse().setHeader("Content-Type", "text/event-stream")
            .setBody("data: {\"choices\":[{\"delta\":{\"content\":$content,\"tool_calls\":[{\"index\":0,\"id\":\"call-$name\",\"type\":\"function\",\"function\":$function}]}}]}\n\ndata: [DONE]\n\n")
    }
}
