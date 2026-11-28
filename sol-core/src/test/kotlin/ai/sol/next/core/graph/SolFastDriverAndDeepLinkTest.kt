/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.graph

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class SolFastDriverAndDeepLinkTest {

    @Test
    fun deepLinkCatalogResolvesSettingsSubpagesDomesticAndGlobalAppsSafely() {
        // 1. Settings subpages resolve to android-settings:// scheme compatible with SolTaskRun scope
        val devLink = SolDeepLinkCatalog.resolve("系统设置", "开发者选项")
        assertNotNull(devLink)
        assertEquals("android-settings://android.settings.APPLICATION_DEVELOPMENT_SETTINGS", devLink!!.uri)

        val wifiLink = SolDeepLinkCatalog.resolve("settings", "wifi")
        assertNotNull(wifiLink)
        assertEquals("android-settings://android.settings.WIFI_SETTINGS", wifiLink!!.uri)

        val btInstant = SolDeepLinkCatalog.matchInstantIntent("打开无障碍设置")
        assertNotNull(btInstant)
        assertEquals("android-settings://android.settings.ACCESSIBILITY_SETTINGS", btInstant!!.uri)

        val scopedSettings = SolTaskRun("打开系统设置进入开发者选项")
        assertTrue(scopedSettings.allowsTarget("android-settings://android.settings.APPLICATION_DEVELOPMENT_SETTINGS"))
        val scopedWeChat = SolTaskRun("在微信给张三发消息")
        assertFalse(scopedWeChat.allowsTarget("android-settings://android.settings.APPLICATION_DEVELOPMENT_SETTINGS"))

        // 2. Maps POI search vs Route navigation (Amap, BaiduMap, Google Maps)
        val amapPoi = SolDeepLinkCatalog.resolve("高德地图", "静安寺")
        assertNotNull(amapPoi)
        assertTrue(amapPoi!!.uri.startsWith("androidamap://poi?"))
        val amapRoute = SolDeepLinkCatalog.matchInstantIntent("用高德地图导航去虹桥火车站")
        assertNotNull(amapRoute)
        assertTrue(amapRoute!!.uri.startsWith("amapuri://route/plan/"))

        val baiduPoi = SolDeepLinkCatalog.resolve("百度地图", "西湖")
        assertNotNull(baiduPoi)
        assertTrue(baiduPoi!!.uri.startsWith("baidumap://map/place/search?"))
        val baiduRoute = SolDeepLinkCatalog.matchInstantIntent("百度地图导航去西湖")
        assertNotNull(baiduRoute)
        assertTrue(baiduRoute!!.uri.startsWith("baidumap://map/direction?"))

        val gmapsNav = SolDeepLinkCatalog.matchInstantIntent("用谷歌地图导航去东京塔")
        assertNotNull(gmapsNav)
        assertTrue(gmapsNav!!.uri.startsWith("google.navigation:q="))

        // 3. Global mainstream apps & JSON-escaped JD/QQMusic deep links + raw URI passthrough
        val spotify = SolDeepLinkCatalog.matchInstantIntent("在Spotify搜Coldplay")
        assertNotNull(spotify)
        assertEquals("spotify://search/Coldplay", spotify!!.uri)

        val github = SolDeepLinkCatalog.matchInstantIntent("在GitHub搜sherpa-onnx")
        assertNotNull(github)
        assertEquals("https://github.com/search?q=sherpa-onnx", github!!.uri)

        val jdQuoted = SolDeepLinkCatalog.resolve("京东", "15.6\"笔记本")
        assertNotNull(jdQuoted)
        assertTrue("JD JSON parameter must escape quotes cleanly", jdQuoted!!.uri.contains("%5C%22"))

        val qqmEncoded = SolDeepLinkCatalog.resolve("QQ音乐", "周杰伦 & 阿信")
        assertNotNull(qqmEncoded)
        assertTrue(qqmEncoded!!.uri.startsWith("qqmusic://qq.com/ui/openUrl?p="))

        val passthrough = SolDeepLinkCatalog.resolve("orpheus://daily_recommend")
        assertNotNull(passthrough)
        assertEquals("orpheus://daily_recommend", passthrough!!.uri)

        // 4. High-risk transfer is NEVER auto-matched as an instant zero-token deep link
        assertNull("Alipay transfer must never auto-fire in matchInstantIntent", SolDeepLinkCatalog.matchInstantIntent("打开支付宝转账"))
        assertNull("Multi-clause price/compare must defer to LLM", SolDeepLinkCatalog.matchInstantIntent("在淘宝搜蓝牙耳机然后对比价格"))
        assertNotNull("Alipay transit code is allowed", SolDeepLinkCatalog.matchInstantIntent("打开支付宝乘车码"))
        assertNotNull("JD orders shortcut works", SolDeepLinkCatalog.matchInstantIntent("查看京东我的订单"))
    }

    @Test
    fun instantIntentLauncherAvoidsSubstringFalseBlocksAndAmbiguousNounTraps() {
        // 1. Substring "支付" in "支付宝" and "pay" in "alipay"/"Google Play"/"display" must NOT false-block!
        val openAlipay = SolInstantIntentLauncher.plan("打开支付宝")
        assertTrue(
            "打开支付宝 must succeed as DirectOpenAppFinish",
            openAlipay is SolInstantIntentLauncher.InstantPlan.DirectOpenAppFinish && openAlipay.app == "支付宝",
        )
        val openAlipayEn = SolInstantIntentLauncher.plan("open alipay")
        assertTrue(
            "open alipay must succeed as DirectOpenAppFinish",
            openAlipayEn is SolInstantIntentLauncher.InstantPlan.DirectOpenAppFinish && openAlipayEn.app == "支付宝",
        )
        val openPlayStore = SolInstantIntentLauncher.plan("打开 Google Play")
        assertTrue(
            "Google Play must not be blocked by 'pay'",
            openPlayStore is SolInstantIntentLauncher.InstantPlan.DirectOpenAppFinish && openPlayStore.app == "Google Play",
        )
        assertEquals("com.spotify.music", SolInstantIntentLauncher.resolvePackageName("Spotify"))
        assertEquals("com.google.android.apps.maps", SolInstantIntentLauncher.resolvePackageName("谷歌地图"))

        // 2. Real payment / transfer / destructive intents MUST still be strictly blocked!
        assertNull(SolInstantIntentLauncher.plan("帮我支付这笔订单"))
        assertNull(SolInstantIntentLauncher.plan("支付宝支付100元"))
        assertNull(SolInstantIntentLauncher.plan("打开微信给张三转账200元"))
        assertNull(SolInstantIntentLauncher.plan("please pay now"))
        assertNull(SolInstantIntentLauncher.plan("不要打开淘宝"))

        // 3. Ambiguous bare verbs/nouns ("设置闹钟", "文件传输助手", "得到结果", "芒果多少钱") must NEVER mis-scope!
        assertNull(SolInstantIntentLauncher.leadingApp("设置早上8点的闹钟", requireVerb = false))
        assertNull(SolInstantIntentLauncher.leadingApp("文件传输助手发个消息", requireVerb = false))
        assertNull(SolInstantIntentLauncher.leadingApp("得到结果后告诉我", requireVerb = false))
        assertNull(SolInstantIntentLauncher.plan("芒果多少钱一斤"))
        assertNotNull(SolInstantIntentLauncher.leadingApp("打开设置", requireVerb = false))
        assertNotNull(SolInstantIntentLauncher.leadingApp("设置里查看关于手机", requireVerb = false))

        // 4. Inspection / question queries ("看我的订单", "搜耳机多少钱") prelaunch for LLM instead of premature finish!
        val orderInspect = SolInstantIntentLauncher.plan("打开拼多多看今年买了多少东西")
        assertTrue(
            "Order inspection must prelaunch for LLM rather than finishing as a search",
            orderInspect is SolInstantIntentLauncher.InstantPlan.PrelaunchForLlm && orderInspect.app == "拼多多",
        )
        val priceSearch = SolInstantIntentLauncher.plan("在淘宝搜蓝牙耳机多少钱")
        assertTrue(
            "Search + price question must prelaunch search for LLM rather than DirectDeepLinkFinish",
            priceSearch is SolInstantIntentLauncher.InstantPlan.PrelaunchForLlm &&
                priceSearch.app == "淘宝" &&
                priceSearch.searchDeepLinkQuery == "蓝牙耳机",
        )
        val cleanSearch = SolInstantIntentLauncher.plan("在淘宝搜蓝牙耳机")
        assertTrue(
            cleanSearch is SolInstantIntentLauncher.InstantPlan.DirectDeepLinkFinish &&
                cleanSearch.app == "淘宝" &&
                cleanSearch.query == "蓝牙耳机",
        )
        val musicListen = SolInstantIntentLauncher.plan("用网易云音乐听晴天")
        assertTrue(
            musicListen is SolInstantIntentLauncher.InstantPlan.DirectDeepLinkFinish &&
                musicListen.app == "网易云音乐" &&
                musicListen.query == "晴天",
        )
    }

    @Test
    fun systemReadIntentParsesNaturalQueriesWithZeroMutationFalseTriggers() {
        assertEquals(listOf("battery"), SolSystemReadIntent.parse("手机还剩多少电？"))
        assertEquals(listOf("battery"), SolSystemReadIntent.parse("现在电量百分之几"))
        assertEquals(listOf("battery", "storage", "memory"), SolSystemReadIntent.parse("查一下电量、剩余空间和运行内存"))
        assertEquals(listOf("weekday"), SolSystemReadIntent.parse("今天几号？"))
        assertEquals(listOf("weekday"), SolSystemReadIntent.parse("what day is it today?"))
        assertEquals(listOf("bluetooth"), SolSystemReadIntent.parse("蓝牙打开了吗？"))
        assertEquals(listOf("network"), SolSystemReadIntent.parse("Wi-Fi连上了吗"))
        assertEquals(listOf("apps"), SolSystemReadIntent.parse("看看手机装了多少个应用"))
        assertEquals(listOf("device", "audio", "display"), SolSystemReadIntent.parse("查看系统版本、当前音量和屏幕亮度"))

        // Zero false triggers on mutations, app queries, or negations!
        assertNull(SolSystemReadIntent.parse("请打开蓝牙"))
        assertNull(SolSystemReadIntent.parse("关闭Wi-Fi"))
        assertNull(SolSystemReadIntent.parse("查看电量并开启省电模式"))
        assertNull(SolSystemReadIntent.parse("把屏幕亮度调到80%"))
        assertNull(SolSystemReadIntent.parse("不要查看电量"))
        assertNull(SolSystemReadIntent.parse("查一下淘宝订单"))
        assertNull(SolSystemReadIntent.parse("open bluetooth settings"))
    }

    @Test
    fun actionContractVerifierHandlesZeroWidthSentinelsPartialPasswordMasksAndNeverDoubleSends() = runTest {
        val tmp = Files.createTempDirectory("sol-fast-contract-test").toFile()
        try {
            val neg = SolNegativeSampleStore(File(tmp, "neg.json"))
            val verifier = SolActionContractVerifier(neg)
            val ctx = SolActionContractVerifier.ActionContext(
                pkg = "com.tencent.mm",
                activity = "ChattingUI",
                screenBucket = "w720_PORTRAIT_d2",
                targetKey = "chat_input",
            )

            // 1. WeChat/Feishu zero-width space sentinel (\u200B), ZWJ emoji preservation, & partial password reveal ("•••••1")
            assertTrue(SolActionContractVerifier.matchesTypedText("\u200B你好世界\uFEFF", "你好世界"))
            assertTrue("ZWJ family/tech emoji must stay intact", SolActionContractVerifier.matchesTypedText("你好👨‍💻", "你好👨‍💻"))
            assertTrue(SolActionContractVerifier.matchesTypedText("•••••1", "Passw1", isPassword = true))
            assertFalse(SolActionContractVerifier.matchesTypedText("•••••9", "Passw1", isPassword = true))

            // 2. Empty pre-input text refuses to fire ANY send method
            val primarySendCalls = AtomicInteger(0)
            val enterSendCalls = AtomicInteger(0)
            val visualSendCalls = AtomicInteger(0)
            val emptyExec = object : SolActionContractVerifier.SendExecutors {
                override fun isSolImeAvailable(): Boolean = true
                override suspend fun clickSendPrimary(): Boolean {
                    primarySendCalls.incrementAndGet()
                    return true
                }
                override suspend fun submitViaSolImeSend(): Boolean = true
                override suspend fun submitViaImeEnter(): Boolean {
                    enterSendCalls.incrementAndGet()
                    return true
                }
                override suspend fun clickSendVisualFallback(): Boolean {
                    visualSendCalls.incrementAndGet()
                    return true
                }
                override suspend fun readFocusedInputText(): String = ""
                override suspend fun snapshotRightBubbles() = SolActionContractVerifier.ChatBubbleSnapshot(1, "旧消息")
            }
            val emptyRes = verifier.verifyAndHealSendClick(
                preInputText = "   \u200B ",
                preBubbles = SolActionContractVerifier.ChatBubbleSnapshot(1, "旧消息"),
                ctx = ctx,
                exec = emptyExec,
                settleMs = 0L,
            )
            assertFalse(emptyRes.verified)
            assertEquals("EMPTY_INPUT_GUARD", emptyRes.winningMethod)
            assertEquals(0, primarySendCalls.get())

            // 3. CRITICAL: Once clickSendPrimary() dispatches (returns true), even if confirmation lags/fails,
            // verifyAndHealSendClick MUST NEVER invoke submitViaImeEnter or clickSendVisualFallback (ZERO double-send)!
            val unconfirmedExec = object : SolActionContractVerifier.SendExecutors {
                override fun isSolImeAvailable(): Boolean = true
                override suspend fun clickSendPrimary(): Boolean {
                    primarySendCalls.incrementAndGet()
                    return true // Dispatched!
                }
                override suspend fun submitViaSolImeSend(): Boolean {
                    throw AssertionError("Must NEVER fire 2nd send via SolIME after primary send dispatched!")
                }
                override suspend fun submitViaImeEnter(): Boolean {
                    enterSendCalls.incrementAndGet()
                    return true
                }
                override suspend fun clickSendVisualFallback(): Boolean {
                    visualSendCalls.incrementAndGet()
                    return true
                }
                override suspend fun readFocusedInputText(): String = "" // Cleared, but bubble delayed
                override suspend fun snapshotRightBubbles() = SolActionContractVerifier.ChatBubbleSnapshot(1, "旧消息")
            }
            val unconfirmedOut = verifier.verifyAndHealSendClick(
                preInputText = "今晚八点见",
                preBubbles = SolActionContractVerifier.ChatBubbleSnapshot(1, "旧消息"),
                ctx = ctx,
                exec = unconfirmedExec,
                settleMs = 0L,
            )
            assertFalse(unconfirmedOut.verified)
            assertEquals(SolActionContractVerifier.SEND_CONFIRMATION_PENDING, unconfirmedOut.detail)
            assertEquals("Exactly ONE send dispatch allowed", 1, primarySendCalls.get())
            assertEquals(0, enterSendCalls.get())
            assertEquals(0, visualSendCalls.get())

            // 4. Multiline message wrapped to spaces in bubble still verifies cleanly
            val multilineExec = object : SolActionContractVerifier.SendExecutors {
                override fun isSolImeAvailable(): Boolean = false
                override suspend fun clickSendPrimary(): Boolean = true
                override suspend fun submitViaSolImeSend(): Boolean = false
                override suspend fun submitViaImeEnter(): Boolean = false
                override suspend fun clickSendVisualFallback(): Boolean = false
                override suspend fun readFocusedInputText(): String = ""
                override suspend fun snapshotRightBubbles() =
                    SolActionContractVerifier.ChatBubbleSnapshot(2, "第一行内容 第二行汇报")
            }
            val multilineOut = verifier.verifyAndHealSendClick(
                preInputText = "第一行内容\n第二行汇报",
                preBubbles = SolActionContractVerifier.ChatBubbleSnapshot(1, "旧消息"),
                ctx = ctx,
                exec = multilineExec,
                settleMs = 0L,
            )
            assertTrue(multilineOut.verified)

            // 5. dHash Hamming distance & GroundCascade consensus sanity
            assertEquals(0, SolActionContractVerifier.dHashHammingDistance("f0f0f0f0f0f0f0f0", "f0f0f0f0f0f0f0f0"))
            assertEquals(4, SolActionContractVerifier.dHashHammingDistance("000000000000000f", "0000000000000000"))
            assertTrue(SolActionContractVerifier.evaluateGroundCascadeConsensus(500, 500, 515, 488).agreed)
            assertFalse(SolActionContractVerifier.evaluateGroundCascadeConsensus(500, 500, 540, 500).agreed)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
