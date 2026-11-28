/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.plugins

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolQrConnectorAuthTest {

    @Test
    fun wechatIlinkQrLoginLifecycleGetUpdatesAndSendMessageWorkEndToEnd() = runBlocking {
        val server = MockWebServer()
        server.start()
        val base = server.url("").toString().trimEnd('/')
        // 1. get_bot_qrcode
        server.enqueue(
            MockResponse().setBody(
                """{"ret":0,"qrcode":"qr_ticket_123","qrcode_img_content":"https://liteapp.weixin.qq.com/q/demo?qrcode=qr_ticket_123&bot_type=3"}""",
            ),
        )
        // 2. get_qrcode_status -> scaned
        server.enqueue(MockResponse().setBody("""{"status":"scaned"}"""))
        // 3. get_qrcode_status -> confirmed
        server.enqueue(
            MockResponse().setBody(
                """{"status":"confirmed","bot_token":"tok_wx_abc","ilink_bot_id":"bot_999@im.bot","ilink_user_id":"user_123@im.wechat","baseurl":"$base"}""",
            ),
        )
        // 4. getupdates -> returns incoming WeChat command
        server.enqueue(
            MockResponse().setBody(
                """{"ret":0,"get_updates_buf":"cursor_v2","longpolling_timeout_ms":35000,"msgs":[{"message_id":"m1","from_user_id":"user_123@im.wechat","context_token":"ctx_xyz","item_list":[{"type":1,"text_item":{"text":"帮我查手机电量"}}]}]}""",
            ),
        )
        // 5. sendmessage -> returns ret=0
        server.enqueue(MockResponse().setBody("""{"ret":0}"""))
        try {
            val client = SolQrConnectorAuthClient()

            val qr = client.startWechatQrLogin(baseUrl = base)
            assertTrue("QR start must succeed: ${qr.message}", qr.ok)
            assertEquals("qr_ticket_123", qr.qrcode)
            assertTrue(qr.qrContentUrl.startsWith("https://liteapp.weixin.qq.com/"))

            val s1 = client.pollWechatQrStatus(qr.qrcode, baseUrl = base)
            assertEquals(SolQrConnectorAuthClient.WechatQrState.SCANNED, s1.state)

            val s2 = client.pollWechatQrStatus(qr.qrcode, baseUrl = base)
            assertEquals(SolQrConnectorAuthClient.WechatQrState.CONFIRMED, s2.state)
            assertEquals("tok_wx_abc", s2.botToken)
            assertEquals("bot_999@im.bot", s2.botId)
            assertEquals("user_123@im.wechat", s2.userId)

            val updates = client.getWechatUpdates(baseUrl = base, botToken = s2.botToken, cursor = "")
            assertTrue(updates.ok)
            assertEquals("cursor_v2", updates.nextCursor)
            assertEquals(1, updates.messages.size)
            assertEquals("帮我查手机电量", updates.messages.first().text)
            assertEquals("ctx_xyz", updates.messages.first().contextToken)

            val send = client.sendWechatIlinkMessage(
                baseUrl = base,
                botToken = s2.botToken,
                toUserId = updates.messages.first().fromUserId,
                contextToken = updates.messages.first().contextToken,
                text = "当前手机电量 92%",
            )
            assertTrue("Send must succeed: ${send.message}", send.ok)

            // Verify headers & payload on sendmessage
            repeat(4) { server.takeRequest() }
            val sendReq = server.takeRequest()
            assertEquals("ilink_bot_token", sendReq.getHeader("AuthorizationType"))
            assertEquals("Bearer tok_wx_abc", sendReq.getHeader("Authorization"))
            assertTrue(!sendReq.getHeader("X-WECHAT-UIN").isNullOrBlank())
            val body = sendReq.body.readUtf8()
            assertTrue(body.contains("\"to_user_id\":\"user_123@im.wechat\""))
            assertTrue(body.contains("\"context_token\":\"ctx_xyz\""))
            assertTrue(body.contains("当前手机电量 92%"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun feishuDeviceRegistrationQrFlowBeginAndPollAutoProvisionsCredentials() = runBlocking {
        val server = MockWebServer()
        // 1. action=begin
        server.enqueue(
            MockResponse().setBody(
                """{"device_code":"dev_jwt_123","user_code":"AB12-CD34","verification_uri":"https://open.feishu.cn/page/launcher","verification_uri_complete":"https://open.feishu.cn/page/launcher?user_code=AB12-CD34","expires_in":3600,"interval":5}""",
            ),
        )
        // 2. action=poll -> authorization_pending
        server.enqueue(MockResponse().setBody("""{"error":"authorization_pending","code":20094}"""))
        // 3. action=poll -> authorized with client_id, client_secret & user_info.open_id
        server.enqueue(
            MockResponse().setBody(
                """{"client_id":"cli_auto_999","client_secret":"sec_auto_888","user_info":{"open_id":"ou_user_777"}}""",
            ),
        )
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val client = SolQrConnectorAuthClient()

            val sess = client.beginFeishuQrRegistration(
                domain = SolQrConnectorAuthClient.DOMAIN_FEISHU,
                accountsBaseOverride = base,
            )
            assertTrue("Feishu QR begin must succeed: ${sess.message}", sess.ok)
            assertEquals("dev_jwt_123", sess.deviceCode)
            assertEquals("AB12-CD34", sess.userCode)
            assertEquals("https://open.feishu.cn/page/launcher?user_code=AB12-CD34", sess.verificationUrl)

            val p1 = client.pollFeishuQrRegistration(
                deviceCode = sess.deviceCode,
                domain = SolQrConnectorAuthClient.DOMAIN_FEISHU,
                accountsBaseOverride = base,
            )
            assertEquals(SolQrConnectorAuthClient.FeishuQrState.PENDING, p1.state)

            val p2 = client.pollFeishuQrRegistration(
                deviceCode = sess.deviceCode,
                domain = SolQrConnectorAuthClient.DOMAIN_FEISHU,
                accountsBaseOverride = base,
            )
            assertEquals(SolQrConnectorAuthClient.FeishuQrState.AUTHORIZED, p2.state)
            assertEquals("cli_auto_999", p2.appId)
            assertEquals("sec_auto_888", p2.appSecret)
            assertEquals("ou_user_777", p2.openId)
            assertEquals(SolQrConnectorAuthClient.FEISHU_OPEN_API_BASE, p2.apiBaseUrl)

            val req1Body = server.takeRequest().body.readUtf8()
            assertTrue(req1Body.contains("action=begin") && req1Body.contains("request_user_info=open_id"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun scannedGalleryQrConfigParserSupportsWebhooksJsonAndDeepLinks() {
        val feishuMap = SolQrConnectorAuthClient.parseScannedConfigQr(
            "https://open.feishu.cn/open-apis/bot/v2/hook/abc-123",
        )
        assertEquals("feishu", feishuMap["channel"])
        assertEquals("https://open.feishu.cn/open-apis/bot/v2/hook/abc-123", feishuMap["webhook_url"])

        val wecomMap = SolQrConnectorAuthClient.parseScannedConfigQr(
            "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=xyz-999",
        )
        assertEquals("wechat", wecomMap["channel"])
        assertEquals("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=xyz-999", wecomMap["wecom_webhook_url"])

        val uriMap = SolQrConnectorAuthClient.parseScannedConfigQr(
            "sol-plugin://feishu?app_id=cli_1&app_secret=sec_2&open_id=ou_3",
        )
        assertEquals("feishu", uriMap["channel"])
        assertEquals("cli_1", uriMap["app_id"])
        assertEquals("ou_3", uriMap["open_id"])
    }
}
