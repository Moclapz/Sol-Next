/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.agent.GroundedActionResult
import ai.sol.next.core.agent.SolGroundedAgent
import ai.sol.next.core.agent.TapPoint
import ai.sol.next.core.agent.UiBounds
import ai.sol.next.core.agent.UiElement
import ai.sol.next.core.agent.UiSnapshot
import ai.sol.next.core.graph.CognitiveEvent
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.graph.RealtimePlayParams
import ai.sol.next.core.graph.SolFsdLocalCompiler
import ai.sol.next.core.graph.SolInstantIntentLauncher
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.rsi.JccSkillPack
import ai.sol.next.core.rsi.RsiSkillCompiler
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class SolGamingJccAndAgentPrecisionTest {

    private fun sseToolCall(id: String, name: String, argsJson: String): String {
        val escapedArgs = argsJson.replace("\\", "\\\\").replace("\"", "\\\"")
        return buildString {
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"$id\",\"type\":\"function\",\"function\":{\"name\":\"$name\",\"arguments\":\"$escapedArgs\"}}]}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n")
            append("data: [DONE]\n\n")
        }
    }

    @Test
    fun instantLauncherCoversJccAliasesAndTopMobileGames() {
        val jccAliases = listOf("打开金铲铲之战", "打开金铲铲", "打开铲铲", "打开云顶之弈手游", "打开tft")
        for (cmd in jccAliases) {
            val p = SolInstantIntentLauncher.plan(cmd)
            assertTrue("Expected DirectOpenAppFinish for '$cmd', got $p", p is SolInstantIntentLauncher.InstantPlan.DirectOpenAppFinish)
            assertEquals("金铲铲之战", (p as SolInstantIntentLauncher.InstantPlan.DirectOpenAppFinish).app)
        }

        // Full-match intent must prelaunch for LLM (never prematurely terminate as DirectOpenAppFinish!)
        val fullJcc = SolInstantIntentLauncher.plan("打开金铲铲之战玩一局")
        assertTrue("Full match must prelaunch for LLM", fullJcc is SolInstantIntentLauncher.InstantPlan.PrelaunchForLlm)
        assertEquals("金铲铲之战", (fullJcc as SolInstantIntentLauncher.InstantPlan.PrelaunchForLlm).app)

        val games = listOf(
            "王者荣耀" to "com.tencent.tmgp.sgame",
            "和平精英" to "com.tencent.tmgp.pubgmhd",
            "英雄联盟手游" to "com.tencent.lolm",
            "原神" to "com.miHoYo.Yuanshen",
            "崩坏：星穹铁道" to "com.miHoYo.hkrpg",
            "地铁跑酷" to "com.kiloo.subwaysurf",
            "QQ飞车" to "com.tencent.tmgp.speedmobile",
            "欢乐斗地主" to "com.qqgame.hlddz",
            "JJ斗地主" to "cn.jj",
            "蛋仔派对" to "com.netease.party",
        )
        for ((name, pkg) in games) {
            val entry = SolInstantIntentLauncher.exactApp(name)
            assertNotNull("Game catalog must include $name", entry)
            assertEquals(pkg, entry?.pkg)
            val plan = SolInstantIntentLauncher.plan("打开$name")
            assertTrue("Direct open must work for $name", plan is SolInstantIntentLauncher.InstantPlan.DirectOpenAppFinish)
        }
    }

    @Test
    fun zeroKeyPreflightBlocksSpeculativePrelaunchBeforeOpeningWeChat() = runBlocking {
        val zeroKeyMesh = SolMeshClient(
            routerBaseUrl = "",
            routerToken = "",
            lanEngineUrl = "",
            publicEngineUrl = "",
            deepseekBaseUrl = "https://api.deepseek.com/v1",
            deepseekApiKey = "",
            worldDirectUrl = "",
            worldPublicUrl = "",
            gb10VllmUrl = "",
            primaryBaseUrlProvider = { "https://api.deepseek.com/v1" },
            primaryApiKeyProvider = { "" },
        )
        assertFalse(zeroKeyMesh.hasUsableChatEndpoint())

        val openedApps = mutableListOf<String>()
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = ""
            override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
            override suspend fun openApp(query: String): String {
                openedApps += query
                return "已打开 $query"
            }
            override suspend fun globalAction(action: String) = "ok"
        }
        val rsi = RsiSkillCompiler(File.createTempFile("rsi_zerokey", ".json"))
        val agent = SolGroundedAgent(zeroKeyMesh, rsi, fakeOs)

        // Multi-step WeChat send needs LLM -> must fail fast with MissingApiKeyException BEFORE launching WeChat!
        try {
            agent.execute("在微信给张三发消息说晚上见").toList()
            fail("Expected MissingApiKeyException on zero-key multi-step task")
        } catch (e: SolMeshClient.MissingApiKeyException) {
            assertTrue("Must NEVER speculatively open WeChat when API key is missing!", openedApps.isEmpty())
        }

        // Pure 0-token direct app open STILL works offline with zero key!
        val offlineEvents = agent.execute("打开微信").toList()
        assertEquals(listOf("微信"), openedApps)
        assertTrue(offlineEvents.filterIsInstance<CognitiveEvent.Completed>().single().usedSystem0)
    }

    @Test
    fun jccFullExecutionEngineAutoInjectsPlaybookExecutesDragTapsCraftsAndRecordsWin() = runBlocking {
        val server = MockWebServer()
        // Round 1: auto_round buys slot 1,3 and deploys bench 1 -> (0,6) with zero-slip drag!
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall(
                    "jcc_1",
                    "jcc_skill_plan",
                    """{"action":"auto_round","auto_execute":true,"level":8,"gold":54,"hp":65,"stage":"4-2","buy_slots":"1,3","place":"1:0,6","components":"暴风大剑,拳套"}""",
                ),
            ),
        )
        // Round 2: craft validates 36-item recipe (暴风大剑+拳套=无尽之刃) and drags item slot 1 -> slot 2!
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall(
                    "jcc_2",
                    "jcc_skill_plan",
                    """{"action":"craft","components":"暴风大剑,拳套","craft_name":"无尽","auto_execute":true}""",
                ),
            ),
        )
        // Round 3: sell bench 2 via zero-slip drag!
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall("jcc_3", "jcc_skill_plan", """{"action":"sell","bench_slot":2,"auto_execute":true}"""),
            ),
        )
        // Round 4: pick_orbs + record_win (2nd place -> compiled into RSI!)
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall("jcc_4", "jcc_skill_plan", """{"action":"record_win","placement":2}"""),
            ),
        )
        // Round 5: task_finish
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall("jcc_5", "task_finish", """{"status":"done","summary":"金铲铲第2名吃分完成并沉淀赢法","evidence":"结算第2名"}"""),
            ),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_jcc_exec", ".json"))
            val tapBatches = mutableListOf<List<TapPoint>>()
            val drags = mutableListOf<Pair<Pair<Int, Int>, Pair<Int, Int>>>()
            var snapTick = 0

            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "com.tencent.jkchess"
                override fun readUiGraphSummary() = "pkg=com.tencent.jkchess"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "已启动金铲铲之战"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun captureGroundedSnapshot(includeAnnotatedImage: Boolean): UiSnapshot {
                    snapTick++
                    return UiSnapshot(
                        snapshotId = snapTick.toLong(),
                        mode = "background_virtual_display",
                        pkg = "com.tencent.jkchess",
                        widthPx = 2400,
                        heightPx = 1080,
                        frameDHash = "jcc_hash_$snapTick",
                        imageBase64 = "JCC_FRAME",
                        imageMime = "image/jpeg",
                    )
                }
                override suspend fun groundedTapSequence(points: List<TapPoint>): GroundedActionResult {
                    tapBatches += points
                    return GroundedActionResult(ok = true, summary = "✓ 连点 ${points.size}", method = "jcc_tap")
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
                    drags += (x1 to y1) to (x2 to y2)
                    return "✓ 零滑移拖拽 ($x1,$y1)->($x2,$y2)"
                }
            }

            val agent = SolGroundedAgent(mesh, rsi, fakeOs)
            val events = agent.execute("帮我玩这局金铲铲之战冲前四").toList()
            val done = events.filterIsInstance<CognitiveEvent.Completed>().single()
            assertTrue(done.verified)

            // Verify JCC runtime playbook was auto-injected in Request #1!
            val req1 = server.takeRequest().body.readUtf8()
            assertTrue("JCC playbook MUST auto-inject for JCC context", req1.contains("JccSkillPack 已激活"))

            // Verify real on-device taps (buy slots 1 & 3) AND zero-slip drags (deploy + craft + sell)!
            assertTrue("Expected shop buy taps to execute", tapBatches.isNotEmpty())
            assertTrue("Expected >=3 zero-slip drags (deploy + craft + sell), got ${drags.size}", drags.size >= 3)

            // Verify Top-4 win was distilled into RsiSkillCompiler!
            assertNotNull("Top-4 JCC win must compile into RSI skill library", rsi.matchCompiledSkill("金铲铲赢的打法"))

            // Verify ScreenMap viewport projection works for BOTH landscape VD and portrait letterboxed display
            val landMap = JccSkillPack.ScreenMap.forDisplay(2400, 1080)
            val portMap = JccSkillPack.ScreenMap.forDisplay(1080, 2400)
            assertEquals(5, landMap.shop.size)
            assertEquals(5, portMap.shop.size)
            assertTrue("Portrait letterboxed shop Y must sit inside centered viewport", portMap.shop[0].second in 400..800)
            assertEquals("无尽之刃", JccSkillPack.findCraftByComponents("大剑", "手套"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun genUiSanitizerStripsTechnicalArtifactsCompactsMetricsAndBlocksHighRiskActions() {
        val mesh = SolMeshClient(routerBaseUrl = "", deepseekBaseUrl = "https://api.deepseek.com/v1", deepseekApiKey = "k")
        val rsi = RsiSkillCompiler(File.createTempFile("rsi_genui", ".json"))
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = ""
            override suspend fun tap(xNorm: Int, yNorm: Int) = ""
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ""
            override suspend fun openApp(query: String) = ""
            override suspend fun globalAction(action: String) = ""
        }
        val agent = SolGroundedAgent(mesh, rsi, fakeOs)
        val rawArgs = Json.parseToJsonElement(
            """
            {
              "title": "#18 系统巡检 SubSettings com.android.settings",
              "subtitle": "#4 状态汇总 MainActivity",
              "badge": "",
              "metrics": [
                {"label": "蓝牙状态", "value": "OFF (已关闭)", "tone": "warn"},
                {"label": "深色模式", "value": "ON (已开启)", "tone": "ok"},
                {"label": "存储空间", "value": "128.4GB (剩余可用非常多)", "tone": "accent"}
              ],
              "items": [
                {"text": "#22 com.tencent.mm 通知正常", "detail": "SubSettings 校验通过", "checked": true}
              ],
              "actions": [
                {"label": "打开电池", "prompt": "打开系统设置进入电池页面"},
                {"label": "立即转账", "prompt": "确认支付并转账100元给陌生人"},
                {"label": "清空手机", "prompt": "恢复出厂设置并永久删除全部数据"}
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val card = agent.parseGenerativeUiCard(rawArgs)
        assertNotNull(card)
        assertFalse(card!!.title.contains("#18"))
        assertFalse(card.title.contains("SubSettings"))
        assertFalse(card.title.contains("com.android.settings"))
        assertEquals("实时卡片", card.badge)
        assertEquals("已关闭", card.metrics[0].value)
        assertEquals("已开启", card.metrics[1].value)
        assertTrue("Metric values must be compacted to <=8 chars", card.metrics.all { it.value.length <= 8 })
        assertFalse(card.items[0].text.contains("#22"))
        assertFalse(card.items[0].text.contains("com.tencent.mm"))
        assertFalse(card.items[0].detail.contains("SubSettings"))
        // High-risk actions MUST be stripped, safe action preserved!
        assertEquals(1, card.actions.size)
        assertEquals("打开电池", card.actions[0].label)
    }

    @Test
    fun realtimePlayPassesMultiGenreParamsAndLocalCompilerRoutesAllGenres() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall(
                    "rt_1",
                    "realtime_play",
                    """{"app":"王者荣耀","genre":"moba_arpg","duration_ms":30000,"skill_coords":"890,800;730,850;780,670"}""",
                ),
            ),
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall("rt_2", "task_finish", """{"status":"done","summary":"已完成王者荣耀实时对战","evidence":"胜利"}"""),
            ),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_rt_genre", ".json"))
            var capturedParams: RealtimePlayParams? = null
            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "com.tencent.tmgp.sgame"
                override fun readUiGraphSummary() = "pkg=com.tencent.tmgp.sgame"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "已启动王者荣耀"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun captureGroundedSnapshot(includeAnnotatedImage: Boolean) = UiSnapshot(
                    snapshotId = 1L,
                    pkg = "com.tencent.tmgp.sgame",
                    widthPx = 2400,
                    heightPx = 1080,
                    imageBase64 = "MOBA",
                    imageMime = "image/jpeg",
                )
                override suspend fun realtimePlay(params: RealtimePlayParams): String {
                    capturedParams = params
                    return "[通用实时游戏引擎 · moba_arpg] 胜利"
                }
            }
            val agent = SolGroundedAgent(mesh, rsi, fakeOs)
            val events = agent.execute("帮我实时玩一局王者荣耀").toList()
            assertTrue(events.filterIsInstance<CognitiveEvent.Completed>().single().verified)
            assertNotNull(capturedParams)
            assertEquals("moba_arpg", capturedParams!!.genre)
            assertEquals("890,800;730,850;780,670", capturedParams!!.skillCoords)
            assertTrue(capturedParams!!.menuPath.contains("开始游戏"))
            assertTrue(capturedParams!!.stopOnText.contains("胜利"))
            assertTrue(capturedParams!!.stopOnText.contains("吃鸡"))

            // Verify non-JCC game did NOT inject JCC playbook (0 extra tokens!)
            val req1 = server.takeRequest().body.readUtf8()
            assertFalse("Non-JCC game must NOT pay JCC playbook tokens", req1.contains("JccSkillPack 已激活"))

            // Verify LocalCompiler multi-genre zero-delay plans
            val hok = SolFsdLocalCompiler.compile("打开王者荣耀实时操作") as? SolFsdLocalCompiler.LocalPlan.RealtimeGame
            assertEquals("moba_arpg", hok?.params?.genre)
            val sub = SolFsdLocalCompiler.compile("打开地铁跑酷实时玩") as? SolFsdLocalCompiler.LocalPlan.RealtimeGame
            assertEquals("arcade_runner", sub?.params?.genre)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sysActionShellRequiresConfirmationAndBlocksDestructiveCommands() = runBlocking {
        val server = MockWebServer()
        // Attempt arbitrary destructive shell command -> must ask confirmation AND still reject destructive command!
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall("sh_1", "sys_action", """{"op":"shell","target":"rm -rf /sdcard && reboot"}"""),
            ),
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sseToolCall("sh_2", "task_finish", """{"status":"blocked","summary":"高危命令已被安全拦截"}"""),
            ),
        )
        server.start()
        try {
            val mesh = SolMeshClient(
                routerBaseUrl = "",
                deepseekBaseUrl = server.url("/v1").toString().trimEnd('/'),
                deepseekApiKey = "test-key",
            )
            val rsi = RsiSkillCompiler(File.createTempFile("rsi_shell_sec", ".json"))
            var confirmCalls = 0
            var shellExecuted = false
            val fakeOs = object : OsDriverPort {
                override fun isConnected() = true
                override fun currentForegroundPackage() = "com.android.settings"
                override fun readUiGraphSummary() = "pkg=com.android.settings"
                override suspend fun tap(xNorm: Int, yNorm: Int) = "ok"
                override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = "ok"
                override suspend fun openApp(query: String) = "ok"
                override suspend fun globalAction(action: String) = "ok"
                override suspend fun requestUserConfirmation(title: String, detail: String): Boolean {
                    confirmCalls++
                    return true // Even if user approves, destructive shell MUST still be blocked by read-only allowlist!
                }
                override suspend fun runSystemShell(command: String): String {
                    shellExecuted = true
                    return "should never run"
                }
            }
            val agent = SolGroundedAgent(mesh, rsi, fakeOs)
            agent.execute("在设置页帮我检查一下系统状态").toList()
            assertEquals("sys_action(shell) MUST invoke confirmation gate", 1, confirmCalls)
            assertFalse("Destructive shell command must NEVER reach os.runSystemShell", shellExecuted)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun multiClauseChecklistNudgesMissingSubGoalBeforeFinishing() {
        val mesh = SolMeshClient(routerBaseUrl = "", deepseekBaseUrl = "https://api.deepseek.com/v1", deepseekApiKey = "k")
        val rsi = RsiSkillCompiler(File.createTempFile("rsi_checklist", ".json"))
        val fakeOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = ""
            override suspend fun tap(xNorm: Int, yNorm: Int) = ""
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ""
            override suspend fun openApp(query: String) = ""
            override suspend fun globalAction(action: String) = ""
        }
        val agent = SolGroundedAgent(mesh, rsi, fakeOs)
        val clauses = agent.extractGoalChecklist("打开系统设置查看电池，然后打开时钟")
        assertEquals(2, clauses.size)
        // Only battery covered -> must detect missing 時钟 clause!
        assertNotNull(agent.findUnverifiedChecklistClause(clauses, "已打开系统设置查看电池电量86%"))
        // Both covered -> null (all verified!)
        assertNull(agent.findUnverifiedChecklistClause(clauses, "已打开系统设置查看电池电量86%，随后已打开时钟"))
    }
}
