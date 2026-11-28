/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.graph.CognitiveEvent
import ai.sol.next.core.graph.LiveSteerBus
import ai.sol.next.core.graph.MultiTouchTrack
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.graph.ScreenSnapshot
import ai.sol.next.core.graph.SolDeepLinkCatalog
import ai.sol.next.core.graph.SomElement
import ai.sol.next.core.graph.TriSystemOrchestrator
import ai.sol.next.core.graph.UiTreeDiff
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.rsi.JccSkillPack
import ai.sol.next.core.rsi.RsiSkillCompiler
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ExtremePerformanceAndSteerTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun liveSteerBusHandles20RapidSteersWithZeroAmnesiaZeroRecursionAndDedup() {
        var fakeClock = 10_000L
        val bus = LiveSteerBus(
            rootGoal = "帮我打开美团点一杯拿铁咖啡并选标准甜度",
            nowMs = { fakeClock },
        )

        // Rapid accidental double-tap within 1.5s is deduplicated
        val d1 = bus.enqueue("改成去冰")
        assertNotNull(d1)
        assertEquals(1, d1!!.seq)
        fakeClock += 400L
        assertNull("Duplicate within 1.5s must be deduplicated", bus.enqueue("改成去冰"))
        fakeClock += 2_000L
        assertNotNull("Same text after 1.5s window is allowed", bus.enqueue("改成去冰"))

        // Fire 18 more live steers (total 20 directives!)
        for (i in 3..20) {
            fakeClock += 2_000L
            val d = bus.enqueue("实时调整第${i}条：换大杯加燕麦奶#$i")
            assertNotNull(d)
            assertEquals(i, d!!.seq)
        }
        assertEquals(20, bus.totalCount())
        assertTrue(bus.hasPending())

        val batch = bus.consumePending()
        assertNotNull(batch)
        assertFalse(bus.hasPending())
        assertEquals(20, batch!!.latestSeq)
        assertEquals(20, batch.totalCount)

        // Root goal MUST remain 100% pristine (zero recursive "【插话】原任务：【插话】" corruption!)
        assertTrue("Root goal preserved intact", "帮我打开美团点一杯拿铁咖啡并选标准甜度" in batch.formattedMessage)
        assertFalse("Must never recursively nest steer wrappers", "【插话补充/纠正】原任务：「【插话" in batch.formattedMessage)
        assertTrue("Older steers condensed into summary", "历史引导摘要（前 14 条）" in batch.formattedMessage)
        // Latest 6 directives (#15..#20) must be verbatim!
        for (k in 15..20) {
            assertTrue("Missing recent directive #$k", "#$k [★最新]" in batch.formattedMessage)
        }
        assertTrue("Prompt size strictly bounded even after 20 steers: ${batch.formattedMessage.length}", batch.formattedMessage.length < 1_400)
    }

    @Test
    fun multiSteerMidBatchPreemptsStaleStepsCleanlyAndCompletesWithDrag() = runTest {
        val dir = Files.createTempDirectory("sol-next-multisteer-test").toFile()
        val srv = MockWebServer()
        val llmCalls = AtomicInteger(0)
        val sawSteerInPrompt = CopyOnWriteArrayList<String>()

        val bus = LiveSteerBus("打开设置并把音量调到最大")
        val drags = CopyOnWriteArrayList<String>()
        val clicks = CopyOnWriteArrayList<String>()
        val settleWaits = CopyOnWriteArrayList<Long>()
        val frameCounter = AtomicInteger(1)

        val fakeOs = object : OsDriverPort {
            @Volatile var screen = "mode=background_virtual_display\n[1]C\"设置\"@500,300"
            override fun isConnected(): Boolean = true
            override fun isZeroAnimationActive(): Boolean = true
            override fun currentForegroundPackage(): String = "com.android.settings"
            override fun readUiGraphSummary(): String = screen
            override fun currentFrameSignature(): String = "sig-${frameCounter.get()}"
            override suspend fun tap(xNorm: Int, yNorm: Int): String = "已点击($xNorm,$yNorm)"
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): String = "已滑动"
            override suspend fun openApp(query: String): String {
                clicks += "open:$query"
                frameCounter.incrementAndGet()
                screen = "mode=background_virtual_display\n[1]C\"声音\"@500,400\n[2]C\"亮度滑块\"@300,600"
                // Simulate user firing 3 rapid live steers right after Step 1 completes!
                if (bus.totalCount() == 0) {
                    bus.enqueue("别调音量了，改成调亮度")
                    bus.enqueue("把亮度滑块拖到右侧 75%")
                    bus.enqueue("拖完停稳不要回弹")
                }
                return "已在后台虚拟屏启动「$query」"
            }

            override suspend fun clickText(query: String): String {
                clicks += "click:$query"
                frameCounter.incrementAndGet()
                return "已点击「$query」"
            }

            override suspend fun drag(
                fromQuery: String,
                toQuery: String,
                x1: Int,
                y1: Int,
                x2: Int,
                y2: Int,
                holdMs: Long,
                durationMs: Long,
                settleMs: Long,
                longPressFirst: Boolean,
            ): String {
                drags += "$fromQuery($x1,$y1)->$toQuery($x2,$y2)|hold=$holdMs|move=$durationMs|settle=$settleMs|lp=$longPressFirst"
                frameCounter.incrementAndGet()
                screen = "mode=background_virtual_display\n[1]T\"亮度 75%\"@500,600"
                return "已在后台虚拟屏一步精准拖动 $fromQuery -> ($x2,$y2)"
            }

            override suspend fun awaitSettledAndReadScreen(previousSignature: String, maxWaitMs: Long): String {
                settleWaits += maxWaitMs
                return screen
            }

            override suspend fun globalAction(action: String): String = "已导航:$action"
        }

        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/deepseek/v1/chat/completions") return MockResponse().setResponseCode(404)
                val callNo = llmCalls.incrementAndGet()
                val body = request.body.readUtf8()
                if ("[实时引导更新" in body) sawSteerInPrompt += body
                return when (callNo) {
                    1 -> {
                        // Round 1: batch of 3 steps — Step 2 & 3 MUST be preempted by the 3 live steers!
                        val args = """{"steps":[{"tool":"open_app","query":"设置"},{"tool":"click_text","query":"声音"},{"tool":"click_text","query":"媒体音量"}]}"""
                            .replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"os_batch_actions","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    2 -> {
                        // Round 2: model sees all 3 coalesced steers and executes one-shot os_drag!
                        val args = """{"fromQuery":"亮度滑块","x2":750,"y2":600,"longPressFirst":false,"settleMs":120}"""
                            .replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c2","type":"function","function":{"name":"os_drag","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    else -> sse("""{"choices":[{"delta":{"content":"已按你的实时引导将亮度滑块一步精准拖至 75% 并停稳。"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = RsiSkillCompiler(File(dir, "rsi.json")),
                os = fakeOs,
                parallelDualMindEnabled = { false },
                streamingBatchExecEnabled = { false },
            )
            val events = orch.execute("打开设置并把音量调到最大", steerBus = bus).toList()
            val completed = events.filterIsInstance<CognitiveEvent.Completed>().single()
            assertTrue(completed.finalText.contains("75%"))

            // Stale Step 2 ("声音") & Step 3 ("媒体音量") MUST NEVER have executed!
            assertEquals(listOf("open:设置"), clicks.toList())
            // One-shot drag MUST have executed cleanly with settle=120ms
            assertEquals(1, drags.size)
            assertTrue("Expected settle=120 in drag: ${drags[0]}", "settle=120" in drags[0])
            // All 3 live steers must appear in Round 2 prompt without recursion
            assertTrue("Steer prompt must carry all 3 directives", sawSteerInPrompt.any {
                "别调音量了" in it && "75%" in it && "不要回弹" in it
            })
            // Zero-animation adaptive settling cap (<= 110ms) must be active!
            assertTrue("Expected zero-animation tightened wait <= 110ms, got $settleWaits", settleWaits.all { it <= 110L })
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun antiFalseCompletionRejectsZeroActionDeadClickAndBlockerScreen() = runTest {
        val dir = Files.createTempDirectory("sol-next-antifalse-test").toFile()
        val srv = MockWebServer()
        val llmCalls = AtomicInteger(0)
        val taps = CopyOnWriteArrayList<Pair<Int, Int>>()
        val longPresses = CopyOnWriteArrayList<String>()
        val clickTypes = CopyOnWriteArrayList<String>()

        val fakeOs = object : OsDriverPort {
            @Volatile var sig = "sig-initial"
            @Volatile var screen = "mode=background_virtual_display\n[1]C\"搜索框\"@500,120\n[2]C\"图片消息\"@500,500"
            override fun isConnected(): Boolean = true
            override fun readUiGraphSummary(): String = screen
            override fun currentFrameSignature(): String = sig
            override suspend fun tap(xNorm: Int, yNorm: Int): String {
                taps += xNorm to yNorm
                // Dead click: intentionally does NOT change sig or screen!
                return "已在后台虚拟屏点击 ($xNorm, $yNorm)"
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): String = "已滑动"
            override suspend fun openApp(query: String): String = "已启动:$query"
            override suspend fun globalAction(action: String): String = "已导航:$action"
            override suspend fun clickAndType(query: String, text: String, submit: Boolean): String {
                clickTypes += "$query|$text|submit=$submit"
                sig = "sig-loading"
                // Loading blocker screen!
                screen = "mode=background_virtual_display\n[1]T\"正在加载...\"@500,500"
                return "已点击「$query」-> 已输入($text)"
            }
            override suspend fun longPressTarget(
                query: String,
                xNorm: Int,
                yNorm: Int,
                durationMs: Long,
                nativeFirst: Boolean,
            ): String {
                longPresses += "$query|dur=$durationMs|native=$nativeFirst"
                sig = "sig-final-saved"
                screen = "mode=background_virtual_display\n[1]T\"已保存图片到相册\"@500,500\n[2]T\"搜索结果\"\n[3]T\"极速测试\""
                return "已在后台虚拟屏一步精准长按「$query」${durationMs}ms"
            }
        }

        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/deepseek/v1/chat/completions") return MockResponse().setResponseCode(404)
                return when (llmCalls.incrementAndGet()) {
                    // Attempt 1: Zero-action hallucination ("已完成" without calling ANY tool!) -> MUST be rejected!
                    1 -> sse("""{"choices":[{"delta":{"content":"好的，已经帮你搜索并长按保存好了！"},"finish_reason":"stop"}]}""")
                    // Attempt 2: Model calls dead os_tap that doesn't change screen
                    2 -> sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_tap","type":"function","function":{"name":"os_tap","arguments":"{\"x\":100,\"y\":100}"}}]},"finish_reason":"tool_calls"}]}""")
                    // Attempt 3: Model prematurely says "已完成" right after dead tap -> MUST be rejected!
                    3 -> sse("""{"choices":[{"delta":{"content":"已完成操作。"},"finish_reason":"stop"}]}""")
                    // Attempt 4: Model runs os_click_and_type -> lands on "正在加载..." screen
                    4 -> {
                        val args = """{"query":"搜索框","text":"极速测试","submit":true}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_ct","type":"function","function":{"name":"os_click_and_type","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    // Attempt 5: Model tries to stop while screen is STILL "正在加载..." -> MUST be rejected!
                    5 -> sse("""{"choices":[{"delta":{"content":"已全部搜索完成。"},"finish_reason":"stop"}]}""")
                    // Attempt 6: Model runs one-shot os_long_press(query="图片消息", durationMs=800) -> reaches real final screen
                    6 -> {
                        val args = """{"query":"图片消息","durationMs":800,"nativeFirst":false}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_lp","type":"function","function":{"name":"os_long_press","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    // Attempt 7: Real confirmed completion!
                    else -> sse("""{"choices":[{"delta":{"content":"已搜索「极速测试」并一步长按保存图片到相册。"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = RsiSkillCompiler(File(dir, "rsi2.json")),
                os = fakeOs,
                parallelDualMindEnabled = { false },
            )
            val events = orch.execute("帮我搜索极速测试然后长按保存图片消息").toList()
            val completed = events.filterIsInstance<CognitiveEvent.Completed>().single()
            assertEquals("All 3 false-completion attempts MUST be rejected before real round 7 finish!", 7, llmCalls.get())
            assertEquals(listOf(100 to 100), taps.toList())
            assertEquals(listOf("搜索框|极速测试|submit=true"), clickTypes.toList())
            assertEquals(listOf("图片消息|dur=800|native=false"), longPresses.toList())
            assertTrue("Unexpected final text: ${completed.finalText}", completed.finalText.contains("保存图片到相册"))
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun jccSkillPackSeedsCompileProtectsLearnedAndFixesDoubleCraftAndAllIn() {
        val dir = Files.createTempDirectory("sol-jcc-pack").toFile()
        try {
            val rsi = RsiSkillCompiler(File(dir, "sim_v2.json"))
            val added = JccSkillPack.seed(rsi)
            assertEquals("All 11 JCC cold-start seeds must register immediately", 11, added)
            assertNotNull(rsi.matchCompiledSkill("打开金铲铲之战"))
            assertNotNull(rsi.matchCompiledSkill("金铲铲刷新商店"))
            assertNotNull(rsi.matchCompiledSkill("金铲铲升级人口"))
            assertNotNull(rsi.matchCompiledSkill("金铲铲买商店第一张牌"))
            // Verify os_open_app uses canonical "query" key (not "target")
            val openSkill = rsi.matchCompiledSkill("打开金铲铲之战")!!
            assertTrue(openSkill.steps.first().argsJson.contains("\"query\":\"金铲铲之战\""))

            // Protection test: combat-learned skill MUST NOT be overwritten by re-seeding
            val customSteps = listOf(RsiSkillCompiler.SkillStep("os_tap", """{"x":777,"y":888}"""))
            val rsi2 = RsiSkillCompiler(File(dir, "sim_protect.json"))
            repeat(2) {
                rsi2.recordExecution("金铲铲刷新商店", "slow", "deepseek", 120L, true, false, customSteps)
            }
            JccSkillPack.seed(rsi2)
            assertEquals(customSteps, rsi2.matchCompiledSkill("金铲铲刷新商店")?.steps)

            // Brain.decide fixes:
            // 1. hp=12 must hit ALL_IN_HP_LINE (<15) instead of shadowed LOW_HP_LINE (<30)
            // 2. Double-component items (腰带+腰带 -> 狂徒铠甲, 水滴+水滴 -> 蓝霸符) + alias (大剑+拳套 -> 无尽之刃)
            // 3. ScreenMap custom levelUp & sellZone respected; sellSteps & drag use precision os_drag with settleMs>=120
            val customMap = JccSkillPack.ScreenMap(
                items = listOf(101 to 701, 141 to 701, 181 to 701, 221 to 701, 261 to 701, 301 to 701),
                levelUp = 155 to 888,
                sellZone = 512 to 890,
            )
            val engine = JccSkillPack.JccEngineResult(
                actionCode = "ALL_IN_ROLL",
                crafts = listOf("狂徒", "蓝霸符", "无尽"),
                positioningAdvice = "沉底角落",
                simWinRate = 0.72,
                goldFloor = 0,
                hitProbPerRoll = 0.35,
                probWithinBudget = 0.88,
            )
            val stateAllIn = JccSkillPack.JccState(
                level = 7, gold = 32, hp = 12, stage = "4-1",
                shop = listOf("A", "B", "C", "D", "E"),
                bench = listOf("X"),
                board = emptyMap(),
                items = listOf("腰带", "腰带", "水滴", "水滴", "大剑", "拳套"),
                targetCarryCost = 4, carryName = "狐狸", carryType = "AP", enemy = "aoe",
                screen = customMap,
            )
            val planAllIn = JccSkillPack.Brain.decide(stateAllIn, engine, buySlots = emptyList(), place = emptyMap(), carryPos = 0 to 6)
            assertTrue("hp<15 MUST trigger all-in note: ${planAllIn.summary}", planAllIn.summary.contains("all-in"))
            assertTrue("Double-belt 狂徒铠甲 MUST craft: ${planAllIn.summary}", planAllIn.summary.contains("合出狂徒铠甲"))
            assertTrue("Double-tear 蓝霸符 MUST craft: ${planAllIn.summary}", planAllIn.summary.contains("合出蓝霸符"))
            assertTrue("Alias 大剑+拳套 无尽之刃 MUST craft: ${planAllIn.summary}", planAllIn.summary.contains("合出无尽之刃"))

            // ScreenMap.levelUp must be used (155,888 instead of hardcoded 140,875)
            val stateLevel = stateAllIn.copy(hp = 80, gold = 58, level = 6, stage = "4-1")
            val planLevel = JccSkillPack.Brain.decide(stateLevel, engine.copy(crafts = emptyList()), emptyList(), emptyMap(), 0 to 6)
            assertTrue(planLevel.steps.any { it.tool == "os_tap" && it.argsJson.contains("\"x\":155") && it.argsJson.contains("\"y\":888") })

            // sellSteps & placeSteps(useDrag=true) must use precision os_drag with settleMs
            val sell = JccSkillPack.sellSteps(benchN = 1, row = null, col = null, map = customMap)
            assertEquals("os_drag", sell.single().tool)
            assertTrue(sell.single().argsJson.contains("\"x2\":512") && sell.single().argsJson.contains("\"settleMs\":130"))
            val dragPlace = JccSkillPack.placeSteps(benchN = 1, row = 0, col = 6, useDrag = true, map = customMap)
            assertEquals("os_drag", dragPlace.single().tool)
            assertTrue(dragPlace.single().argsJson.contains("\"settleMs\":120"))

            // recordGameResult: placement 6 ignored; placement 2 compiles into System-0!
            val winSteps = listOf(JccSkillPack.tap(310, 875), JccSkillPack.tap(500, 500))
            assertFalse(JccSkillPack.recordGameResult(rsi, placement = 6, winningSteps = winSteps))
            assertTrue(JccSkillPack.recordGameResult(rsi, placement = 2, winningSteps = winSteps))
            assertNotNull(rsi.matchCompiledSkill("金铲铲赢的打法"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun jccSkillPackAutoActivatesOnFullMatchBypassesSeedShortCircuitAndFallsBackOffline() = runTest {
        val dir = Files.createTempDirectory("sol-jcc-e2e").toFile()
        val rsi = RsiSkillCompiler(File(dir, "sim_e2e.json"))
        JccSkillPack.seed(rsi)
        val taps = CopyOnWriteArrayList<Pair<Int, Int>>()
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = "[当前应用] com.tencent.jkchess\n(Unity 画布)"
            override suspend fun tap(xNorm: Int, yNorm: Int): String {
                taps += xNorm to yNorm
                return "点击成功 ($xNorm,$yNorm)"
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
            override suspend fun clickText(query: String) = "ok"
            override suspend fun typeText(text: String) = "ok"
            override suspend fun openApp(query: String) = "已打开 $query"
            override suspend fun globalAction(action: String) = "ok"
            override suspend fun semanticAction(kind: String, target: String) = "ok"
            override suspend fun waitMs(ms: Long) = "已等待 ${ms}ms"
            override suspend fun listApps() = "金铲铲之战"
            override fun currentForegroundPackage() = "com.tencent.jkchess"
        }

        val llmCalls = AtomicInteger(0)
        val receivedBodies = CopyOnWriteArrayList<String>()
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                receivedBodies += body
                return when (llmCalls.incrementAndGet()) {
                    1 -> {
                        // Call engine_jcc with NO remote server -> must seamlessly use LOCAL-SKILLPACK fallback!
                        val args = """{"level":8,"cost":4,"gold":58,"hp":65,"carryType":"AP","enemy":"aoe","items":"大剑+水滴+大棒+拳套+腰带+腰带"}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_jcc","type":"function","function":{"name":"engine_jcc","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    2 -> {
                        // Call jcc_skill_plan(mode="plan_round") -> returns ready os_batch_actions steps!
                        val args = """{"mode":"plan_round","level":8,"gold":58,"hp":65,"stage":"5-1","carryType":"AP","items":"大剑+水滴+大棒+拳套+腰带+腰带","buySlots":"1,3","needRoll":true}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_plan","type":"function","function":{"name":"jcc_skill_plan","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    else -> sse("""{"choices":[{"delta":{"content":"已启用金铲铲技能包并完成 5-1 回合神装合成与搜牌规划。"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                publicEngineUrl = "",
                lanEngineUrl = "",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = rsi,
                os = fakeOs,
                parallelDualMindEnabled = { false },
            )
            // 1. Atomic seed command MUST still hit System-0 with 0 LLM calls!
            val atomicEvents = orch.execute("金铲铲刷新商店").toList()
            val atomicDone = atomicEvents.filterIsInstance<CognitiveEvent.Completed>().single()
            assertTrue("Atomic JCC seed MUST hit System-0!", atomicDone.usedSystem0)
            assertEquals(0, llmCalls.get())
            assertEquals(listOf(JccSkillPack.Layout.REFRESH_X to JccSkillPack.Layout.REFRESH_Y), taps.toList())

            // 2. Full-match command MUST bypass System-0 short-circuit, auto-inject JccSkillPack playbook,
            //    run offline LocalEngine fallback inside engine_jcc, and execute jcc_skill_plan!
            val matchEvents = orch.execute("帮我玩一局金铲铲之战，这把运营法师阵容").toList()
            val matchDone = matchEvents.filterIsInstance<CognitiveEvent.Completed>().single()
            assertFalse("Full-match prompt MUST NOT short-circuit on jcc_open_game!", matchDone.usedSystem0)
            assertEquals(3, llmCalls.get())
            assertTrue(
                "JccSkillPack runtime playbook MUST be injected into LLM context",
                receivedBodies.first().contains("金铲铲之战技能包 · JccSkillPack 已激活"),
            )
            val jccCards = matchEvents.filterIsInstance<CognitiveEvent.JccCard>()
            assertEquals("Events were:\n${matchEvents.joinToString("\n")}", 1, jccCards.size)
            assertTrue(
                "Expected local FSD SwiGLU tier, got ${jccCards.single().result.tier}",
                jccCards.single().result.tier in setOf("RUST-FSD-V5", "FSD-SWIGLU-JVM", "LOCAL-SKILLPACK"),
            )
            assertTrue(jccCards.single().result.crafts.isNotEmpty())
            val toolOutputs = matchEvents.filterIsInstance<CognitiveEvent.ToolFinished>().map { it.output }
            assertTrue(toolOutputs.any { it.contains("JccSkillPack 回合规划") && it.contains("os_batch_actions steps") })
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun long90RoundTaskAutoCheckpointsWithoutMaxRoundFailureAndHighRiskNeedsZeroConfirm() = runTest {
        val dir = Files.createTempDirectory("sol-long-noabort").toFile()
        val stepsDone = AtomicInteger(0)
        val confirmCalls = AtomicInteger(0)
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun currentFrameSignature() = "frame-${stepsDone.get()}"
            override fun readUiGraphSummary() = "[画面] 第 ${stepsDone.get()} 页 [1]C\"确认删除并支付\"@500,500"
            override suspend fun tap(xNorm: Int, yNorm: Int) = "点击(${stepsDone.incrementAndGet()})"
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
            override suspend fun clickText(query: String): String {
                val n = stepsDone.incrementAndGet()
                return "已点击「$query」#$n\n[操作后最新屏幕]\n[画面] 第 $n 页"
            }
            override suspend fun typeText(text: String) = "ok"
            override suspend fun openApp(query: String) = "ok"
            override suspend fun globalAction(action: String) = "ok"
            override suspend fun semanticAction(kind: String, target: String) = "ok"
            override suspend fun waitMs(ms: Long) = "ok"
            override suspend fun listApps() = "ok"
            override suspend fun requestUserConfirmation(title: String, detail: String): Boolean {
                confirmCalls.incrementAndGet()
                return false
            }
        }

        val llmCalls = AtomicInteger(0)
        val maxMessagesSent = AtomicInteger(0)
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                val msgCount = "\"role\":".toRegex().findAll(body).count()
                maxMessagesSent.updateAndGet { prev -> maxOf(prev, msgCount) }
                val n = llmCalls.incrementAndGet()
                return if (n <= 88) {
                    // Exceed old 80-round cap while clicking high-risk labels with ZERO confirmation popups!
                    val args = """{"query":"确认删除并支付"}""".replace("\"", "\\\"")
                    sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_$n","type":"function","function":{"name":"os_click_text","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                } else {
                    sse("""{"choices":[{"delta":{"content":"已连续无缝执行全部 88 轮操作并顺利完成！"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                publicEngineUrl = "",
                lanEngineUrl = "",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = RsiSkillCompiler(File(dir, "sim_long.json")),
                os = fakeOs,
                parallelDualMindEnabled = { false },
            )
            val events = orch.execute("帮我连续执行 88 步确认删除并支付任务").toList()
            val failed = events.filterIsInstance<CognitiveEvent.Failed>()
            val completed = events.filterIsInstance<CognitiveEvent.Completed>().single()
            assertTrue("MUST NEVER fail with max-rounds error: $failed", failed.isEmpty())
            assertEquals("Zero confirmation calls allowed", 0, confirmCalls.get())
            assertTrue("Zero ConfirmationNeeded events allowed", events.none { it is CognitiveEvent.ConfirmationNeeded })
            assertEquals("All 88 high-risk steps must complete seamlessly past the 80-round mark!", 88, stepsDone.get())
            assertTrue("Auto-continue checkpoint hint should be emitted at round 80", events.filterIsInstance<CognitiveEvent.ProgressHint>().any { it.message.contains("自动无缝续跑") })
            assertTrue("Rolling context compaction must keep message count strictly bounded (was ${maxMessagesSent.get()})", maxMessagesSent.get() <= 32)
            assertFalse("The mock screen never reports that the change was applied", completed.verified)
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun microDslDeepLinkAdaptiveEffortAndUiTreeDiffWorkEndToEnd() = runTest {
        // 1. SolDeepLinkCatalog resolution + Level-3 zero-token instant intent matcher
        val nav = SolDeepLinkCatalog.matchInstantIntent("高德导航去虹桥火车站")
        assertNotNull(nav)
        assertTrue(nav!!.uri.startsWith("amapuri://route/plan/"))
        val tb = SolDeepLinkCatalog.matchInstantIntent("用淘宝搜降噪耳机")
        assertNotNull(tb)
        assertTrue(tb!!.uri.startsWith("taobao://s.m.taobao.com/h5?q="))
        // Multi-clause intent MUST NOT short-circuit
        assertEquals(null, SolDeepLinkCatalog.matchInstantIntent("用淘宝搜降噪耳机然后对比前三个价格告诉我"))

        // 2. UiTreeDiff compacts same-screen overlap cleanly
        val prevTree = (1..12).joinToString("\n") { "[$it]C\"菜单项$it\"@500,${it * 70}" }
            .let { "mode=vd pkg=com.demo.app\n$it" }
        val nextTree = prevTree + "\n[13]C\"新增弹窗按钮\"@500,900"
        val diffed = UiTreeDiff.compactIfSameScreen(prevTree, nextTree)
        assertTrue("Expected compact incremental diff: $diffed", diffed.contains("屏幕增量变化") && diffed.contains("新增弹窗按钮") && diffed.length < nextTree.length)

        // 3. Full Micro-DSL execution: u (deep-link) + c? (optional skip) + || (fallback) + *2 (repeat) + d (drag)
        //    + Adaptive reasoning_effort (Round 0 = "low" -> Round 1 follow-up = "none"!)
        val dir = Files.createTempDirectory("sol-dsl-v650").toFile()
        val deepLinks = CopyOnWriteArrayList<Pair<String, String>>()
        val taps = CopyOnWriteArrayList<Pair<Int, Int>>()
        val drags = CopyOnWriteArrayList<String>()
        val seenEfforts = CopyOnWriteArrayList<String>()
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun currentForegroundPackage() =
                if (deepLinks.lastOrNull()?.first?.startsWith("alipays://") == true) "com.eg.android.AlipayGphone"
                else "com.taobao.taobao"
            override fun readUiGraphSummary() = "mode=vd pkg=${currentForegroundPackage()}\n[1]C\"销量\"@300,200\n[2]T\"键盘结果-${deepLinks.size + taps.size + drags.size}\"@500,400\n[3]T\"搜索结果\"\n[4]T\"键盘\"\n[5]T\"销量优先\""
            override suspend fun tap(xNorm: Int, yNorm: Int): String {
                taps += xNorm to yNorm
                return "已在后台虚拟屏点击($xNorm,$yNorm)"
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
            override suspend fun openApp(query: String) = "已打开 $query"
            override suspend fun openDeepLink(target: String, query: String): String {
                deepLinks += target to query
                return "⚡ Deep-Link 直达成功：$target|$query"
            }
            override suspend fun clickText(query: String): String =
                if (query == "不存在广告" || query == "找不到的确定") "未找到「$query」" else "已点击「$query」"
            override suspend fun drag(
                fromQuery: String, toQuery: String, x1: Int, y1: Int, x2: Int, y2: Int,
                holdMs: Long, durationMs: Long, settleMs: Long, longPressFirst: Boolean,
            ): String {
                drags += "$x1,$y1->$x2,$y2|lp=$longPressFirst|settle=$settleMs"
                return "已完成四段精准拖动"
            }
            override suspend fun globalAction(action: String) = "ok"
            override suspend fun listApps() = "淘宝"
        }

        val llmCalls = AtomicInteger(0)
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                Regex("\"reasoning_effort\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)?.let { seenEfforts += it }
                return when (llmCalls.incrementAndGet()) {
                    1 -> {
                        val dsl = "u 淘宝|键盘; c? 不存在广告; c 找不到的确定 || p 500,850; p 310,875 *2; d 200,500>800,500|400|lp"
                        val args = """{"dsl":"$dsl"}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_dsl","type":"function","function":{"name":"os_batch_actions","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    else -> sse("""{"choices":[{"delta":{"content":"Micro-DSL 全部步骤执行完成！"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                publicEngineUrl = "",
                lanEngineUrl = "",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = RsiSkillCompiler(File(dir, "sim_dsl.json")),
                os = fakeOs,
                parallelDualMindEnabled = { false },
                streamingBatchExecEnabled = { true },
            )
            // A. Level-3 Zero-Token Deep-Link fast path
            val instantEvents = orch.execute("打开支付宝付款码").toList()
            val instantDone = instantEvents.filterIsInstance<CognitiveEvent.Completed>().single()
            assertTrue("Instant deep-link MUST bypass LLM with 0 tokens!", instantDone.usedSystem0)
            assertEquals(0, llmCalls.get())
            assertTrue(deepLinks.any { it.first.startsWith("alipays://platformapi/startapp?appId=20000056") })

            // B. Multi-step Micro-DSL batch + adaptive effort
            val dslEvents = orch.execute("用淘宝搜键盘然后筛选销量并拖动价格区间").toList()
            val dslDone = dslEvents.filterIsInstance<CognitiveEvent.Completed>().single()
            assertEquals(2, llmCalls.get())
            assertEquals("Pinned low reasoning_effort MUST stay low on follow-up rounds for accuracy!", listOf("low", "low"), seenEfforts.toList())
            assertTrue("Expected deep link to 淘宝|键盘: $deepLinks", deepLinks.any { it.first == "淘宝" && it.second == "键盘" })
            assertEquals("Fallback tap + 2x repeat taps", listOf(500 to 850, 310 to 875, 310 to 875), taps.toList())
            assertEquals(listOf("200,500->800,500|lp=true|settle=120"), drags.toList())
            val toolOut = dslEvents.filterIsInstance<CognitiveEvent.ToolFinished>().last().output
            assertTrue("Optional click must log skip cleanly: $toolOut", toolOut.contains("可选跳过"))
            assertTrue("Fallback must log 兜底生效: $toolOut", toolOut.contains("兜底生效"))
            assertTrue(dslDone.finalText.contains("Micro-DSL"))
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun ssePrefireWatchdogBreaksHungBlockingCallWithoutDeadlockAndFallsBackCleanly() = runTest {
        val dir = Files.createTempDirectory("sol-prefire-wd").toFile()
        val clickAttempts = AtomicInteger(0)
        val tapCalls = AtomicInteger(0)
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = "mode=vd pkg=com.demo.slow\n[1]C\"按钮\"@500,500"
            override suspend fun clickText(query: String): String {
                val n = clickAttempts.incrementAndGet()
                if (n == 1) {
                    // Simulate a wedged/blocking OS Binder call on first prefire attempt!
                    try {
                        Thread.sleep(20_000L)
                    } catch (_: InterruptedException) {
                        return "中断恢复"
                    }
                }
                return "已点击「$query」"
            }
            override suspend fun tap(xNorm: Int, yNorm: Int): String {
                tapCalls.incrementAndGet()
                return "点击($xNorm,$yNorm)"
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
            override suspend fun openApp(query: String) = "已打开 $query"
            override suspend fun globalAction(action: String) = "ok"
            override suspend fun listApps() = "Demo"
        }

        val llmCalls = AtomicInteger(0)
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (llmCalls.incrementAndGet()) {
                    1 -> {
                        val dsl = "c 慢按钮; p 500,500"
                        val args = """{"dsl":"$dsl"}""".replace("\"", "\\\"")
                        // Split across 2 SSE chunks so step 0 fires mid-stream!
                        val chunk1 = """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_wd","type":"function","function":{"name":"os_batch_actions","arguments":"{\"dsl\":\"c 慢按钮; "}}]}}]}"""
                        val chunk2 = """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"p 500,500\"}"}}]},"finish_reason":"tool_calls"}]}"""
                        MockResponse()
                            .setHeader("Content-Type", "text/event-stream")
                            .setBody("data: $chunk1\n\ndata: $chunk2\n\ndata: [DONE]\n\n")
                    }
                    else -> sse("""{"choices":[{"delta":{"content":"看门狗成功防卡死并完成全部操作！"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                publicEngineUrl = "",
                lanEngineUrl = "",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = RsiSkillCompiler(File(dir, "sim_wd.json")),
                os = fakeOs,
                parallelDualMindEnabled = { false },
                streamingBatchExecEnabled = { true },
                prefireStepWatchdogMs = 150L,
                prefireJoinWatchdogMs = 180L,
                prefireTotalWatchdogMs = 400L,
            )
            val t0 = System.currentTimeMillis()
            val events = orch.execute("测试流式抢跑看门狗防卡死点击慢按钮").toList()
            val elapsed = System.currentTimeMillis() - t0

            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()
            assertTrue("Watchdog MUST break 20s hang in < 4s (took ${elapsed}ms)!", elapsed < 4_000L)
            assertTrue("Watchdog telemetry counter must increment", mesh.transportTelemetry.value.streamPrefireWatchdogTrips >= 1L)
            assertTrue(
                "Watchdog ProgressHint must be emitted",
                events.filterIsInstance<CognitiveEvent.ProgressHint>().any { it.message.contains("流式抢跑看门狗") },
            )
            assertTrue("Fallback sequential execution must still complete click + tap", clickAttempts.get() >= 2 && tapCalls.get() == 1)
            assertTrue(done.finalText.contains("看门狗"))
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun v660MultiTouchPinchScratchpadClearFirstAndLoopBreakerWorkEndToEnd() = runTest {
        val dir = Files.createTempDirectory("sol-v660-exec").toFile()
        val pinches = CopyOnWriteArrayList<String>()
        val multiTouches = CopyOnWriteArrayList<List<MultiTouchTrack>>()
        val typed = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val somClicks = CopyOnWriteArrayList<String>()
        val seenLlmBodies = CopyOnWriteArrayList<String>()

        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = "mode=vd pkg=com.game.fps\n[1]C\"开始\"@500,800"
            override suspend fun tap(xNorm: Int, yNorm: Int) = "点击($xNorm,$yNorm)"
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
            override suspend fun openApp(query: String) = "已打开 $query"
            override suspend fun globalAction(action: String) = "ok"
            override suspend fun listApps() = "Demo"
            override suspend fun clickText(query: String): String {
                somClicks += query
                return "已点击「$query」"
            }
            override suspend fun typeText(text: String, clearFirst: Boolean): String {
                typed += text to clearFirst
                return "已输入($text, clear=$clearFirst)"
            }
            override suspend fun pinch(cxNorm: Int, cyNorm: Int, scale: Float, durationMs: Long): String {
                pinches += "$cxNorm,$cyNorm|${"%.1f".format(scale)}|$durationMs"
                return "硬件双指缩放完成"
            }
            override suspend fun multiTouch(tracks: List<MultiTouchTrack>): String {
                multiTouches += tracks
                return "60Hz ${tracks.size}指并发触控完成"
            }
            override suspend fun captureScreenSnapshot(): ScreenSnapshot = ScreenSnapshot(
                imageBase64 = "iVBORw0KGgo=",
                imageMime = "image/webp",
                ocrText = "设置 背包",
                qrCodes = emptyList(),
                rustLuma = 128f,
                rustEdge = 15f,
                width = 403,
                height = 896,
                captureMs = 18L,
                somMarks = listOf(
                    SomElement(1, "设置", 120, 80),
                    SomElement(2, "背包", 880, 910),
                ),
            )
        }

        val llmCalls = AtomicInteger(0)
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                seenLlmBodies += body
                return when (llmCalls.incrementAndGet()) {
                    1 -> {
                        val dsl = "m 淘宝价=299元; ct 搜索框|降噪耳机|1|clear; z 500,500|2.0|300; mt 180,750>180,600@0-800 + 700,500>820,480@0-600 + 880,720@200-320"
                        val args = """{"dsl":"$dsl"}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_660_1","type":"function","function":{"name":"os_batch_actions","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    2 -> {
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_660_2","type":"function","function":{"name":"os_see_screen","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    3 -> {
                        val args = """{"query":"#V2"}""".replace("\"", "\\\"")
                        sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c_660_3","type":"function","function":{"name":"os_click_text","arguments":"$args"}}]},"finish_reason":"tool_calls"}]}""")
                    }
                    else -> sse("""{"choices":[{"delta":{"content":"v6.6.0 全部并发多指、双指缩放、黑板记忆与视觉编号点击已全部完成！"},"finish_reason":"stop"}]}""")
                }
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString().trimEnd('/')
            val mesh = SolMeshClient(
                routerBaseUrl = "$base/routex/v1",
                deepseekBaseUrl = "$base/deepseek/v1",
                deepseekApiKey = "sk-test",
                publicEngineUrl = "",
                lanEngineUrl = "",
                worldDirectUrl = "",
                worldPublicUrl = "",
            )
            val orch = TriSystemOrchestrator(
                mesh = mesh,
                rsi = RsiSkillCompiler(File(dir, "sim_v660.json")),
                os = fakeOs,
                parallelDualMindEnabled = { false },
                streamingBatchExecEnabled = { false },
            )
            val events = orch.execute("记录价格清空搜索缩放并多指并发操作然后点开背包").toList()
            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()

            assertEquals(listOf("500,500|2.0|300"), pinches.toList())
            assertEquals(1, multiTouches.size)
            assertEquals("Expected 3 simultaneous 60Hz finger tracks", 3, multiTouches.first().size)
            assertEquals(180 to 600, multiTouches.first()[0].x2 to multiTouches.first()[0].y2)
            assertEquals(820 to 480, multiTouches.first()[1].x2 to multiTouches.first()[1].y2)
            assertEquals(200L to 320L, multiTouches.first()[2].startMs to multiTouches.first()[2].endMs)
            assertEquals(listOf("降噪耳机" to true), typed.toList())
            assertTrue("Expected Set-of-Mark #V2 click", "#V2" in somClicks)
            val seeOut = events.filterIsInstance<CognitiveEvent.ToolFinished>().first { it.name == "os_see_screen" }.output
            assertTrue("Expected numbered [#V2] legend in os_see_screen: $seeOut", "[#V2]\"背包\"@880,910" in seeOut)
            assertTrue("Expected memo confirmation in batch output", events.filterIsInstance<CognitiveEvent.ToolFinished>().first().output.contains("淘宝价=299元"))
            assertTrue(done.finalText.contains("v6.6.0"))
        } finally {
            srv.shutdown()
            dir.deleteRecursively()
        }
    }

    private fun sse(payloadJson: String): MockResponse = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: $payloadJson\n\ndata: [DONE]\n\n")
}
