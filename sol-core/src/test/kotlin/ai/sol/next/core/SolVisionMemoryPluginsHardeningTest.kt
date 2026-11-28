/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.chat.SolConversationStore
import ai.sol.next.core.chat.SolTaskReportStore
import ai.sol.next.core.frontier.SolCodeSandboxEngine
import ai.sol.next.core.frontier.SolKnowledgeGraphEngine
import ai.sol.next.core.frontier.SolWorldModelEngine
import ai.sol.next.core.graph.LiveSteerBus
import ai.sol.next.core.graph.SolHybridPerceptionFusion
import ai.sol.next.core.graph.SolNegativeSampleStore
import ai.sol.next.core.graph.SolTaskRun
import ai.sol.next.core.graph.SolUiAnchorCache
import ai.sol.next.core.memory.SolTitansMemory
import ai.sol.next.core.plugins.SolConnectorPluginClient
import ai.sol.next.core.plugins.SolMcpA2aClient
import ai.sol.next.core.plugins.SolQrConnectorAuthClient
import ai.sol.next.core.privacy.SolPrivacyRedactor
import ai.sol.next.core.proactive.SolMagicCueEngine
import ai.sol.next.core.rsi.RsiSkillCompiler
import ai.sol.next.core.rsi.SolLocalSemanticRouter
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SolVisionMemoryPluginsHardeningTest {

    // =========================================================================
    // 1. Hybrid Perception Fusion (Sparse/Mini-Program Detection, Dedup, Match)
    // =========================================================================

    @Test
    fun hybridPerceptionDetectsMiniProgramBlindContainersWithoutFalseTriggeringNativeLists() {
        // WeChat Mini-Program with 8 top/bottom chrome buttons + 3 UNLABELED blank mid-viewport containers -> MUST trigger OCR!
        val miniProgramTree = """
            d=0 pkg=com.tencent.mm 1080x2400
            [1]C"返回"@(60,70)
            [2]T"美团外卖小程序"@(400,70)
            [3]C"更多"@(840,70)
            [4]C"关闭"@(940,70)
            [5]C""@(500,320)
            [6]T""@(500,520)
            [7]C""@(500,720)
            [8]C"首页"@(160,940)
            [9]C"订单"@(500,940)
            [10]C"我的"@(840,940)
        """.trimIndent()
        assertTrue(
            "Mini-program with blank unlabeled mid-viewport WebView containers must trigger OCR fusion",
            SolHybridPerceptionFusion.isSparseOrCanvasTree(miniProgramTree, "com.tencent.mm"),
        )

        // Normal native Android list with labeled mid-viewport items -> MUST NOT trigger OCR!
        val nativeListTree = """
            d=0 pkg=com.tencent.mm 1080x2400
            [1]T"聊天列表"@(500,80)
            [2]C"张三 晚上一起吃饭"@(450,240)
            [3]C"李四 项目方案已发"@(450,380)
            [4]C"王五 明天十点开会"@(450,520)
            [5]C"文件传输助手 [图片]"@(450,660)
            [6]C"微信"@(160,940)
        """.trimIndent()
        assertFalse(
            "Normal native list must stay on fast native path",
            SolHybridPerceptionFusion.isSparseOrCanvasTree(nativeListTree, "com.tencent.mm"),
        )

        // Read-only native order detail screen (5 labeled text rows, 0 clickable flags) -> MUST NOT false-trigger OCR!
        val readonlyNativeDetail = """
            d=0 pkg=com.xunmeng.pinduoduo 1080x2400
            [1]T"订单编号 202611289901"@(400,240)
            [2]T"实付金额 ¥199.00"@(400,360)
            [3]T"商品名称 降噪蓝牙耳机"@(400,480)
            [4]T"物流状态 已签收"@(400,600)
            [5]T"收货地址 上海张江高科"@(400,720)
        """.trimIndent()
        assertFalse(
            "Readable native read-only detail page should not false-trigger OCR",
            SolHybridPerceptionFusion.isSparseOrCanvasTree(readonlyNativeDetail, "com.xunmeng.pinduoduo"),
        )
    }

    @Test
    fun hybridPerceptionDeduplicatesNormalizedOcrAndPreventsCloseIconFalseMatches() {
        val baseTree = """
            [1]C"微 信"@(500,90)
            [2]C"加入购物车"@(820,900)
            [3]C""@(200,900)
        """.trimIndent()
        val boxes = listOf(
            // Punctuation/space variant overlapping [1] -> MUST be deduped
            SolHybridPerceptionFusion.VisualBox(1, "ocr", "text", "微信", 506, 94),
            // Enriches unlabeled blank A11y button [3] even though "购物车" appears inside unrelated [2]!
            SolHybridPerceptionFusion.VisualBox(2, "ocr", "text", "购物车", 204, 902),
            // Exact duplicate OCR hit right next to box 2 -> MUST be deduped against box 2!
            SolHybridPerceptionFusion.VisualBox(3, "ocr", "text", "购物车", 208, 904),
            // Genuinely uncovered mid-viewport CTA
            SolHybridPerceptionFusion.VisualBox(4, "ocr", "text", "立即领券", 500, 520),
        )
        val fused = SolHybridPerceptionFusion.fuseTreeWithVisualBoxes(baseTree, boxes)
        assertFalse("Space-variant duplicate must be deduped", fused.contains("[#V1]"))
        assertTrue("Blank A11y node at (200,900) must be enriched with OCR label", fused.contains("[#V2]"))
        assertFalse("Duplicate visual box near #V2 must be deduped", fused.contains("[#V3]"))
        assertTrue("Uncovered mid-viewport CTA must be kept", fused.contains("[#V4]"))

        // Critical regression guard: searching "关闭" MUST NOT match unrelated OCR box whose role="text" contains letter 'x'!
        val dialogBoxes = listOf(
            SolHybridPerceptionFusion.VisualBox(10, "ocr", "text", "确定", 500, 600, conf = 0.95),
            SolHybridPerceptionFusion.VisualBox(11, "ocr", "text", "Express Checkout", 500, 700, conf = 0.95),
        )
        assertNull(
            "Query '关闭' must NOT match unrelated role='text' boxes because of single-char 'x' alias!",
            SolHybridPerceptionFusion.matchBestVisualBox(dialogBoxes, listOf("关闭")),
        )

        val dialogWithRealClose = dialogBoxes + SolHybridPerceptionFusion.VisualBox(12, "icon", "close", "×", 920, 120, conf = 0.90)
        val closeMatch = SolHybridPerceptionFusion.matchBestVisualBox(dialogWithRealClose, listOf("关闭"))
        assertNotNull(closeMatch)
        assertEquals(12, closeMatch!!.id)
    }

    // =========================================================================
    // 2. Execution Support Engines (LiveSteerBus, AnchorCache, NegativeStore, TaskRun, RSI)
    // =========================================================================

    @Test
    fun liveSteerBusCoalescesBurstsDeduplicatesNormalizedTextAndStaysThreadSafe() {
        val clock = AtomicLong(10_000L)
        val bus = LiveSteerBus("打开淘宝买蓝牙耳机", nowMs = { clock.get() })

        assertNotNull(bus.enqueue("不要买黑色的"))
        // Whitespace-variant duplicate within 1.5s dedup window -> rejected
        clock.addAndGet(400L)
        assertNull(bus.enqueue("  不要买黑色的  "))
        // Interleaved burst with another duplicate of the first pending directive -> rejected
        assertNotNull(bus.enqueue("预算300以内"))
        clock.addAndGet(300L)
        assertNull(bus.enqueue("不要买黑色的"))

        val batch = bus.consumePending()
        assertNotNull(batch)
        assertEquals(2, batch!!.consumedCount)
        assertTrue(batch.formattedMessage.contains("不要买黑色的") && batch.formattedMessage.contains("预算300以内"))
        assertFalse(bus.hasPending())

        // Concurrent burst across 8 threads must stay bounded and race-free
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..80).map { i ->
                Callable {
                    clock.addAndGet(2_000L)
                    bus.enqueue("并发实时引导指令_$i")
                }
            }
            pool.invokeAll(tasks).forEach { it.get() }
            val drained = bus.consumePending()
            assertNotNull(drained)
            assertTrue("Pending burst must stay bounded <= 32", drained!!.consumedCount in 1..32)
            assertTrue("Stored directive history must stay bounded <= 256", bus.totalCount() <= 256)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun uiAnchorCacheEnforcesVersionAndLayoutInvalidationHealsDeadZonesAndRecoversFromBackup() {
        val clock = AtomicLong(1_000_000L)
        val dir = Files.createTempDirectory("sol_anchor_hardening").toFile()
        try {
            val file = File(dir, "anchors.json")
            val cache = SolUiAnchorCache(backingFile = file, nowMsProvider = { clock.get() })

            // Near-square portrait vs landscape buckets MUST stay isolated
            val nearSqPortrait = cache.screenBucketOf(1080, 1140, displayId = 0, foldState = "FLAT")
            val nearSqLandscape = cache.screenBucketOf(1140, 1080, displayId = 0, foldState = "FLAT")
            assertNotEquals("Portrait vs landscape must have distinct screen buckets", nearSqPortrait, nearSqLandscape)

            cache.recordSuccess("com.tencent.mm", "发送", 900, 920, nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1")
            cache.recordSuccess("com.tencent.mm", "发送", 904, 922, nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1")
            assertNotNull(cache.lookupTrusted("com.tencent.mm", "发送", nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1"))

            // Layout signature mismatch MUST reject stale anchor
            assertNull(
                "Anchor must not be trusted when layoutSignature changes",
                cache.lookupTrusted("com.tencent.mm", "发送", nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v2"),
            )

            // Dead-tap mask blocks lookup, then a verified recordSuccess self-heals the mask!
            cache.recordDeadTap("com.tencent.mm", 902, 921, nearSqPortrait)
            cache.recordDeadTap("com.tencent.mm", 903, 921, nearSqPortrait)
            assertTrue(cache.isDeadTapMasked("com.tencent.mm", nearSqPortrait, 902, 921))
            assertNull(cache.lookupTrusted("com.tencent.mm", "发送", nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1"))

            cache.recordSuccess("com.tencent.mm", "发送", 902, 921, nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1")
            assertFalse("Verified success must self-heal overlapping dead-tap mask", cache.isDeadTapMasked("com.tencent.mm", nearSqPortrait, 902, 921))

            // Major shift (> 48 units) must reset hitCount back to 1 instead of EMA-averaging into an empty midpoint
            cache.recordSuccess("com.tencent.mm", "发送", 902, 850, nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1")
            assertNull("Major layout shift must reset trust until 2nd verification", cache.lookupTrusted("com.tencent.mm", "发送", nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1"))
            cache.recordSuccess("com.tencent.mm", "发送", 902, 850, nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1")
            assertEquals(850, cache.lookupTrusted("com.tencent.mm", "发送", nearSqPortrait, appVersion = "8.0.50", layoutSignature = "h_chat_v1")!!.yNorm)

            // App version upgrade immediately invalidates all stale anchors for that package!
            assertNull(
                "Major app version update must invalidate stale anchors",
                cache.lookupTrusted("com.tencent.mm", "发送", nearSqPortrait, appVersion = "8.0.51", layoutSignature = "h_chat_v1"),
            )
            assertEquals(0, cache.size())

            // Corrupt main file recovers cleanly from .bak
            cache.recordSuccess("com.taobao.taobao", "搜索", 500, 120, nearSqPortrait)
            cache.recordSuccess("com.taobao.taobao", "搜索", 500, 120, nearSqPortrait)
            cache.recordSuccess("com.taobao.taobao", "搜索", 500, 120, nearSqPortrait) // ensures .bak has trusted hitCount>=2
            file.writeText("{corrupted-json")
            val recovered = SolUiAnchorCache(backingFile = file, nowMsProvider = { clock.get() })
            assertNotNull("Anchor cache must recover from .bak when primary JSON is corrupted", recovered.lookupTrusted("com.taobao.taobao", "搜索", nearSqPortrait))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun negativeSampleStorePrunesExpiredEntriesEvictsOldestGloballyAndHealsDeadZones() {
        val clock = AtomicLong(100_000L)
        val dir = Files.createTempDirectory("sol_neg_hardening").toFile()
        try {
            val file = File(dir, "neg.json")
            val store = SolNegativeSampleStore(backingFile = file, nowMsProvider = { clock.get() })
            store.recordDeadTap("com.taobao.taobao", "MainActivity", "w9x20_P_d0", 300, 400, forceBlacklist = true)
            store.recordMethodFailure("com.taobao.taobao", "MainActivity", "w9x20_P_d0", "TYPE", "ACTION_SET_TEXT", "search")
            assertEquals(1, store.blacklistedCoordinateCount())
            assertEquals(1, store.methodFailureCount())

            // Advance 7h -> method failure expires (6h TTL), dead zone stays (24h TTL)
            clock.addAndGet(7L * 60L * 60L * 1000L)
            assertEquals(0, store.methodFailureCount())
            assertEquals(1, store.blacklistedCoordinateCount())

            // Advance another 18h -> dead zone expires too and counts reflect 0 immediately!
            clock.addAndGet(18L * 60L * 60L * 1000L)
            assertEquals(0, store.blacklistedCoordinateCount())
            assertTrue(store.summaryLine().contains("黑名单盲点=0"))

            // Clear dead tap heals a specific coordinate without affecting others
            store.recordDeadTap("com.tencent.mm", "ChattingUI", "w9x20_P_d0", 200, 200, forceBlacklist = true)
            store.recordDeadTap("com.tencent.mm", "ChattingUI", "w9x20_P_d0", 800, 800, forceBlacklist = true)
            assertTrue(store.clearDeadTap("com.tencent.mm", "ChattingUI", "w9x20_P_d0", 205, 198))
            assertFalse(store.isTapBlacklisted("com.tencent.mm", "ChattingUI", "w9x20_P_d0", 200, 200))
            assertTrue(store.isTapBlacklisted("com.tencent.mm", "ChattingUI", "w9x20_P_d0", 800, 800))

            // Package invalidation wipes remaining entries for that package
            assertTrue(store.invalidatePackage("com.tencent.mm") >= 1)
            assertEquals(0, store.blacklistedCoordinateCount())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rsiSkillCompilerGuardsSensitiveWorkflowsReservedJsonKeysAndSlotInjection() {
        val dir = Files.createTempDirectory("sol_rsi_hardening").toFile()
        try {
            val file = File(dir, "rsi.json")
            val rsi = RsiSkillCompiler(file)

            // 1. Sensitive payment/destructive workflow MUST NOT auto-compile into blind 0-LLM System-0 skill
            val paySteps = listOf(
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"确认支付"}"""),
                RsiSkillCompiler.SkillStep("os_type_text", """{"text":"100"}"""),
            )
            repeat(3) {
                assertNull(
                    "Payment workflow must NEVER auto-compile into System-0",
                    rsi.recordExecution("帮我转账付款给张三 100元", "cloud", "ds", 600L, true, false, paySteps),
                )
            }

            // 2. Reserved JSON key literal ("text") must NOT corrupt argsJson keys when parameterizing
            val stepsWithKeyWord = listOf(
                RsiSkillCompiler.SkillStep("os_click_and_type", """{"query":"搜索","text":"text"}"""),
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"蓝牙耳机"}"""),
            )
            rsi.recordExecution("在淘宝搜索 text 关键词蓝牙耳机", "cloud", "ds", 500L, true, false, stepsWithKeyWord)
            val compiled = rsi.recordExecution("在淘宝搜索 text 关键词机械键盘", "cloud", "ds", 500L, true, false, listOf(
                RsiSkillCompiler.SkillStep("os_click_and_type", """{"query":"搜索","text":"text"}"""),
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"机械键盘"}"""),
            ))
            assertNotNull(compiled)
            assertTrue("JSON key '\"text\"' must remain untouched", compiled!!.steps[0].argsJson.contains(""""text":"text""""))

            // 3. Single-pass parameter binding must safely escape quotes/newlines and block `{slot_1}` injection
            val msgSteps = listOf(
                RsiSkillCompiler.SkillStep("os_click_text", """{"query":"张三"}"""),
                RsiSkillCompiler.SkillStep("os_type_text", """{"text":"晚上好"}"""),
            )
            val msgSkill = rsi.distillTrajectory("微信给张三发消息：晚上好", msgSteps, forcePromote = true)
            assertNotNull(msgSkill)
            val matched = rsi.matchCompiledSkillWithBindings("微信给{slot_1}发消息：\"你好\"\t世界")
            assertNotNull(matched)
            // Single-pass prevents slot_0 value "{slot_1}" from being recursively expanded into slot_1's value!
            assertTrue(matched!!.boundSteps[0].argsJson.contains("""{"query":"{slot_1}"}"""))
            assertTrue(matched.boundSteps[1].argsJson.contains("""\"你好\"\t世界"""))

            // 4. Semantic router normalizes leading zeros and blocks negated-ON polarity
            val numDecision = SolLocalSemanticRouter.route("设置07点闹钟", listOf("设置7点闹钟", "设置8点闹钟"))
            assertEquals(0, numDecision.bestIndex)
            val negDecision = SolLocalSemanticRouter.route("不要打开蓝牙", listOf("打开蓝牙"))
            assertEquals("Negated ON must not match ON candidate", -1, negDecision.bestIndex)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun taskRunAvoidsFalsePositiveMissingEvidenceLoopsAndTracksSteeredSearch() {
        // Negated constraint ("不要下单付款") MUST NOT cause an infinite missing-evidence loop!
        val foodSearch = SolTaskRun("打开美团搜索轻食沙拉，整理推荐清单（不要下单付款）")
        foodSearch.recordLaunch("已打开美团")
        foodSearch.recordScreen("[1]T\"搜索结果\"\n[2]T\"轻食沙拉\"", "com.sankuai.meituan")
        assertNull(
            "Prohibited '不要下单付款' must not trigger completionWrite missing-evidence loop (got: ${foodSearch.missingEvidence()})",
            foodSearch.missingEvidence(),
        )

        // Read-only lookup ("查看已收藏") MUST NOT demand write-effect evidence!
        val readFavorites = SolTaskRun("打开淘宝查看已收藏商品")
        readFavorites.recordLaunch("已打开淘宝")
        assertNull(readFavorites.missingEvidence())

        // Zero-GUI direct system API confirmation satisfies completionWrite ("调整")
        val brightness = SolTaskRun("把屏幕亮度调整到25%")
        brightness.recordUi("✓ 已调整屏幕亮度至 25%")
        assertNull(brightness.missingEvidence())

        // Typing + sending: once sent is verified, typing must not stall in a false-positive loop
        val typeAndSend = SolTaskRun("在微信给张三输入并发送明天见")
        typeAndSend.recordLaunch("已打开微信")
        typeAndSend.recordUi("✓ 已核对新消息内容（15ms）")
        assertNull(typeAndSend.missingEvidence())

        // Live steer overriding search query must update searchQuery() and require fresh verification
        val steeredSearch = SolTaskRun("打开淘宝搜索蓝牙耳机")
        steeredSearch.recordLaunch("已打开淘宝")
        steeredSearch.recordScreen("[1]T\"搜索结果\"\n[2]T\"蓝牙耳机\"", "com.taobao.taobao")
        assertNull(steeredSearch.missingEvidence())
        steeredSearch.updateGoalWithUserSteer("改搜机械键盘")
        assertEquals("机械键盘", steeredSearch.searchQuery())
        assertNotNull("New steered search query must require fresh readback", steeredSearch.missingEvidence())
        steeredSearch.recordScreen("[1]T\"搜索结果\"\n[2]T\"机械键盘\"", "com.taobao.taobao")
        assertNull(steeredSearch.missingEvidence())
    }

    // =========================================================================
    // 3. Privacy, Persistence Stores, Titans Memory, KG, WorldModel & Sandbox
    // =========================================================================

    @Test
    fun privacyRedactorCatchesIdsCardsOtpsKeysAndStrictPhonesWithZeroFalsePositivesOnPricesAndTimes() {
        SolPrivacyRedactor.resetCounterForTest()

        // Sensitive payload with OTP (both orders), grouped ID, Amex + UnionPay cards, AWS/JWT/PEM secrets
        val fakeAws = "AKIA" + "IOSFODNN7EXAMPLE"
        val fakeJwt = "eyJhbGciOiJIUzI1NiJ9." + "eyJzdWIiOiIxMjM0NTYifQ." + "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
        val sensitive = """
            【招行】您的短信验证码为 839204，5分钟内有效。
            492817 是您的登录验证码，请勿泄露。
            身份证 110101 19900307 123X，银行卡号：6222021234567890123，Amex 378282246310005。
            AWS=$fakeAws JWT=$fakeJwt
            Authorization: Basic dXNlcjpwYXNzMTIzNA==
            -----BEGIN PRIVATE KEY-----
            MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcw
            -----END PRIVATE KEY-----
        """.trimIndent()
        val scrubbed = SolPrivacyRedactor.redact(sensitive)
        assertFalse(scrubbed.contains("839204"))
        assertFalse(scrubbed.contains("492817"))
        assertFalse(scrubbed.contains("19900307"))
        assertFalse(scrubbed.contains("6222021234567890123"))
        assertFalse(scrubbed.contains("378282246310005"))
        assertFalse(scrubbed.contains(fakeAws))
        assertFalse(scrubbed.contains("SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"))
        assertFalse(scrubbed.contains("dXNlcjpwYXNzMTIzNA=="))
        assertFalse(scrubbed.contains("MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcw"))
        assertTrue(scrubbed.contains("[验证码已本机脱敏]"))
        assertTrue(scrubbed.contains("[私钥已本机脱敏]"))

        // Strict mode also masks mobile phone numbers while preserving normal prices & timestamps!
        val strictIn = "联系人手机 13800138000，2026-11-28 14:30:05 实付 ¥1399.50 ($599.99)，坐标(690,545)"
        val strictOut = SolPrivacyRedactor.redactStrict(strictIn)
        assertFalse(strictOut.contains("13800138000"))
        assertTrue(strictOut.contains("138****8000"))
        assertTrue(strictOut.contains("2026-11-28 14:30:05"))
        assertTrue(strictOut.contains("¥1399.50"))
        assertTrue(strictOut.contains("$599.99"))
        assertTrue(strictOut.contains("(690,545)"))

        // Normal benign text with prices, dates, times, invalid Feb-31 18-digit order code -> ZERO false redaction!
        val benign = "订单 990101199002311234 于 2026-11-28 09:45 购买 2 件，共 ¥299.00，折扣 8.5折，配送费 5.50元，电话 13800138000"
        assertEquals(benign, SolPrivacyRedactor.redact(benign))
    }

    @Test
    fun conversationAndReportStoresRecoverFromCorruptionAndReturnNewestGlobalSearchResults() {
        val dir = Files.createTempDirectory("sol_stores_hardening").toFile()
        try {
            // 1. SolConversationStore atomic write + .bak recovery + .corrupt quarantine
            val convFile = File(dir, "conversations.json")
            val conv = SolConversationStore(convFile)
            val th = conv.activeThread()
            conv.upsertTurn(th.id, SolConversationStore.PersistedTurn(id = "turn_1", intentText = "查电量", replyText = "电量 95%"))
            conv.upsertTurn(th.id, SolConversationStore.PersistedTurn(id = "turn_2", intentText = "查天气", replyText = "晴 22度"))
            // Corrupt primary file -> reload MUST recover from .bak AND quarantine .corrupt!
            convFile.writeText("{truncated_corrupt_json")
            val recoveredConv = SolConversationStore(convFile)
            assertTrue(recoveredConv.activeThread().turns.any { it.id == "turn_1" })
            assertTrue(File(dir, "conversations.json.corrupt").isFile)

            // 2. SolTaskReportStore atomic recovery + global search ordering (newest FIRST!) + HTML quote escaping
            val repFile = File(dir, "reports.json")
            val repStore = SolTaskReportStore(repFile)
            repStore.upsertReport("r1", "th1", "旧报告", "内容1", createdAtMs = 1_000L)
            repStore.upsertReport("r2", "th2", "中报告", "内容2", createdAtMs = 2_000L)
            repStore.upsertReport("r3", "th3", "最新报告'XSS'", "内容3", createdAtMs = 3_000L)

            val globalLatest = repStore.search(query = "", threadId = null, limit = 2)
            assertEquals(listOf("r3", "r2"), globalLatest.map { it.id })

            val html = SolTaskReportStore.formatHtmlSingle(repStore.getById("r3")!!)
            assertTrue("HTML export must escape single quotes", html.contains("&#39;XSS&#39;"))

            // Corrupt primary report file -> recover from .bak cleanly
            repFile.writeText("BROKEN_JSON!!!")
            val recoveredRep = SolTaskReportStore(repFile)
            assertTrue("Report store must recover from .bak", recoveredRep.allReports().isNotEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun titansMemoryKgWorldModelSandboxAndMagicCueEnforceBoundsPrivacyAndPrecision() {
        val dir = Files.createTempDirectory("sol_mem_hardening").toFile()
        try {
            // 1. Titans Memory: scrubs secrets, caps pinned count, bounds prompt context
            val memFile = File(dir, "titans.json")
            val mem = SolTitansMemory(memFile)
            val fakeApiKey = "sk-" + "proj_abcdefghijklmnop1234"
            val scrubbed = mem.observeAndMemorize(
                topic = "登录备忘",
                content = "用户偏好自动登录，验证码为 654321，密钥 $fakeApiKey",
                forcePin = true,
            )!!
            assertFalse("Titans must scrub OTP before persisting", scrubbed.content.contains("654321"))
            assertFalse("Titans must scrub API key before persisting", scrubbed.content.contains(fakeApiKey))

            // 2. Knowledge Graph: scrubs PII and avoids generic '用户' hub explosion in 2-hop recall
            val kgFile = File(dir, "kg.json")
            val kg = SolKnowledgeGraphEngine(kgFile)
            kg.upsertTriple("用户", "偏好", "AirPods Pro 2")
            kg.upsertTriple("AirPods Pro 2", "最低价平台", "京东自营 ¥1399")
            repeat(10) { i -> kg.upsertTriple("用户", "习惯$i", "无关习惯内容$i") }
            val focused = kg.queryGraph("AirPods Pro 2 价格", maxHops = 2, limit = 3)
            assertTrue("Specific entity query must prioritize AirPods edges over generic 用户 hub", focused.any { it.obj.contains("1399") })
            assertTrue("Must not be flooded by unrelated 用户 habits", focused.count { it.obj.startsWith("无关习惯") } == 0)

            // 3. World Model: penalizes cyclic loops in Bellman rollout
            val wmFile = File(dir, "wm.json")
            val wm = SolWorldModelEngine(wmFile)
            repeat(3) { wm.recordTransition("s_home", "go_detail", "s_detail", true, 100L) }
            repeat(3) { wm.recordTransition("s_detail", "go_home", "s_home", true, 100L) }
            repeat(3) { wm.recordTransition("s_detail", "checkout", "s_pay", true, 100L) }
            val cyclicVal = wm.simulatePlanValue("s_home", listOf("go_detail", "go_home"))
            val progressVal = wm.simulatePlanValue("s_home", listOf("go_detail", "checkout"))
            assertTrue("Progressing path ($progressVal) must outscore cyclic path ($cyclicVal)", progressVal > cyclicVal)

            // 4. Code Sandbox: depth guard stops deep-paren DoS cleanly & exact decimal stats
            val deep = "(".repeat(100) + "1+1" + ")".repeat(100)
            val deepRes = SolCodeSandboxEngine.evalMath(deep)
            assertFalse("Excessively nested expression must fail gracefully instead of StackOverflowError", deepRes.ok)
            val stats = SolCodeSandboxEngine.computeStats("0.1, 0.2")
            assertTrue(stats.ok && stats.summary.contains("总和 (SUM)：0.3") && stats.summary.contains("均值 (AVG)：0.15"))

            // 5. Magic Cue: detects reverse Chinese OTP & avoids false flight/train cue on USB-C1
            val revOtp = SolMagicCueEngine.evaluate(latestNoticeText = "【银行】582910 是您的短信验证码，请勿告诉他人")
            assertNotNull(revOtp)
            assertEquals("582910", revOtp!!.payload)
            val usbCue = SolMagicCueEngine.evaluate(clipboardText = "USB-C1 cable")
            assertNull("USB-C1 must not false-trigger train/flight Magic Cue", usbCue)
        } finally {
            dir.deleteRecursively()
        }
    }

    // =========================================================================
    // 4. Plugin Clients (Strict Timeouts, SSRF Guards, Error Handling)
    // =========================================================================

    @Test
    fun mcpA2aAndConnectorClientsEnforceTimeoutsSsrfGuardsAndToolErrors() = runBlocking {
        // 1. Connector SSRF domain-suffix & OpenAPI host guards
        assertNotNull(
            "Domain suffix spoof evil-feishu.cn MUST be rejected",
            SolConnectorPluginClient.validateFeishuWebhookUrl("https://evil-feishu.cn/open-apis/bot/v2/hook/123"),
        )
        assertNotNull(
            "Domain suffix spoof phishinglarksuite.com MUST be rejected",
            SolConnectorPluginClient.validateFeishuWebhookUrl("https://phishinglarksuite.com/open-apis/bot/v2/hook/123"),
        )
        val connector = SolConnectorPluginClient()
        val badApi = connector.sendFeishuOpenApi(
            appId = "cli_1",
            appSecret = "sec_1",
            receiveId = "oc_1",
            title = "t",
            markdownContent = "m",
            apiBaseUrl = "https://evil.example.com",
        )
        assertFalse("Non-official external apiBaseUrl must be rejected", badApi.ok)

        // 2. QR parser rejects spoofed URL containing official host only in query string
        val spoofQr = SolQrConnectorAuthClient.parseScannedConfigQr(
            "https://evil.com/?redirect=open.feishu.cn/open-apis/bot/v2/hook/abc",
        )
        assertTrue("Spoofed query URL must not parse as Feishu webhook", spoofQr.isEmpty())

        // 3. MCP/A2A invalid scheme, tool isError=true, A2A failed state, and strict timeout
        assertFalse(SolMcpA2aClient.mcpCallTool("file:///etc/passwd", "read").ok)
        assertFalse(SolMcpA2aClient.a2aSendTask("javascript:alert(1)", "hi").ok)

        val server = MockWebServer()
        server.start()
        try {
            // MCP tools/call returning result.isError=true -> ok MUST be false!
            server.enqueue(
                MockResponse().setBody(
                    """{"jsonrpc":"2.0","id":"1","result":{"isError":true,"content":[{"type":"text","text":"permission denied"}]}}""",
                ),
            )
            val errTool = SolMcpA2aClient.mcpCallTool(server.url("/mcp").toString(), "delete_db", "{}")
            assertFalse("MCP result.isError=true must surface ok=false", errTool.ok)
            assertTrue(errTool.output.contains("permission denied"))

            // A2A task returning state="failed" -> ok MUST be false!
            server.enqueue(
                MockResponse().setBody(
                    """{"jsonrpc":"2.0","id":"t1","result":{"status":{"state":"failed","message":{"parts":[{"type":"text","text":"upstream error"}]}}}}""",
                ),
            )
            val failedTask = SolMcpA2aClient.a2aSendTask(server.url("/a2a").toString(), "run job")
            assertFalse("A2A state=failed must surface ok=false", failedTask.ok)
            assertEquals("failed", failedTask.state)

            // Strict callTimeout aborts stalled server cleanly without hanging
            server.enqueue(MockResponse().setBodyDelay(2, TimeUnit.SECONDS).setBody("""{"jsonrpc":"2.0","id":"1","result":{}}"""))
            val tightClient = OkHttpClient.Builder()
                .connectTimeout(300, TimeUnit.MILLISECONDS)
                .readTimeout(300, TimeUnit.MILLISECONDS)
                .callTimeout(300, TimeUnit.MILLISECONDS)
                .build()
            val timedOut = SolMcpA2aClient.mcpCallTool(
                endpointUrl = server.url("/mcp").toString(),
                toolName = "slow_tool",
                client = tightClient,
            )
            assertFalse("Timed-out MCP call must return ok=false cleanly", timedOut.ok)
        } finally {
            server.shutdown()
        }
    }
}
