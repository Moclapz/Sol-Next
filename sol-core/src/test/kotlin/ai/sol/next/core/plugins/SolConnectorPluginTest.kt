/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.plugins

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class SolConnectorPluginTest {

    @Test
    fun feishuSignatureMatchesOfficialHmacSha256Spec() {
        val ts = 1732700000L
        val secret = "sec_test_feishu_key"
        val actual = SolConnectorPluginClient.computeFeishuSignature(ts, secret)

        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec("$ts\n$secret".toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val expected = Base64.getEncoder().encodeToString(mac.doFinal(ByteArray(0)))

        assertEquals(expected, actual)
    }

    @Test
    fun urlValidatorsEnforceHttpsAndOfficialHosts() {
        assertNull(SolConnectorPluginClient.validateFeishuWebhookUrl("https://open.feishu.cn/open-apis/bot/v2/hook/abc-123"))
        assertNull(SolConnectorPluginClient.validateFeishuWebhookUrl("https://open.larksuite.com/open-apis/bot/v2/hook/xyz"))
        assertNotNull(SolConnectorPluginClient.validateFeishuWebhookUrl("http://open.feishu.cn/open-apis/bot/v2/hook/abc"))
        assertNotNull(SolConnectorPluginClient.validateFeishuWebhookUrl("https://evil.example.com/hook"))

        assertNull(SolConnectorPluginClient.validateWecomWebhookUrl("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=abc"))
        assertNotNull(SolConnectorPluginClient.validateWecomWebhookUrl("http://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=abc"))
        assertNotNull(SolConnectorPluginClient.validateWecomWebhookUrl("https://evil.example.com/webhook"))
    }

    @Test
    fun feishuWebhookSendsSignedInteractiveMarkdownCard() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"code":0,"msg":"success"}"""))
        server.start()
        try {
            val client = SolConnectorPluginClient()
            val res = client.sendFeishuWebhook(
                webhookUrl = server.url("/open-apis/bot/v2/hook/test").toString(),
                title = "多轮订单汇总报告",
                markdownContent = "共查完 **12 笔订单**，总计 **¥1,280**。",
                secret = "my_bot_secret",
                allowLocalTestHost = true,
            )
            assertTrue("Expected Feishu webhook push ok, got: ${res.message}", res.ok)
            assertEquals(200, res.statusCode)
            val req = server.takeRequest()
            val body = req.body.readUtf8()
            assertTrue(body.contains("\"msg_type\":\"interactive\""))
            assertTrue(body.contains("\"timestamp\""))
            assertTrue(body.contains("\"sign\""))
            assertTrue(body.contains("多轮订单汇总报告"))
            assertTrue(body.contains("¥1,280"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun feishuOpenApiFetchesTenantTokenAndSendsInteractiveCard() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"code":0,"tenant_access_token":"t-demo-token-123","expire":7200}"""))
        server.enqueue(MockResponse().setBody("""{"code":0,"msg":"ok","data":{"message_id":"om_123"}}"""))
        server.start()
        try {
            val client = SolConnectorPluginClient()
            val baseUrl = server.url("").toString().trimEnd('/')
            val res = client.sendFeishuOpenApi(
                appId = "cli_12345",
                appSecret = "sec_67890",
                receiveId = "oc_group_999",
                receiveIdType = "chat_id",
                title = "开放平台测试卡片",
                markdownContent = "任务已完成",
                apiBaseUrl = baseUrl,
            )
            assertTrue("Expected OpenAPI ok, got: ${res.message}", res.ok)
            val req1 = server.takeRequest()
            assertTrue(req1.path!!.contains("/open-apis/auth/v3/tenant_access_token/internal"))
            val req2 = server.takeRequest()
            assertTrue(req2.path!!.contains("/open-apis/im/v1/messages?receive_id_type=chat_id"))
            assertEquals("Bearer t-demo-token-123", req2.getHeader("Authorization"))
            assertTrue(req2.body.readUtf8().contains("oc_group_999"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun wecomWebhookChunksLongChineseMarkdownSafelyUnder4096Bytes() = runBlocking {
        val server = MockWebServer()
        repeat(6) {
            server.enqueue(MockResponse().setBody("""{"errcode":0,"errmsg":"ok"}"""))
        }
        server.start()
        try {
            val client = SolConnectorPluginClient()
            val longReport = buildString {
                repeat(120) { i ->
                    appendLine("- 第 ${i + 1} 笔商品订单：2026年11月购买无线降噪蓝牙耳机与配件套装，金额 ¥199.00")
                }
            }
            assertTrue("Report must exceed WeCom 4096-byte single-message cap", longReport.toByteArray(Charsets.UTF_8).size > 7000)

            val res = client.sendWecomWebhook(
                webhookUrl = server.url("/cgi-bin/webhook/send?key=test").toString(),
                title = "年度订单完整汇总",
                markdownContent = longReport,
                allowLocalTestHost = true,
            )
            assertTrue("Expected WeCom chunked push ok, got: ${res.message}", res.ok)
            assertTrue("Expected multiple HTTP requests for chunked report", server.requestCount >= 2)
            repeat(server.requestCount) {
                val body = server.takeRequest().body.readUtf8()
                assertTrue(body.contains("\"msgtype\":\"markdown\""))
                assertTrue("Each chunk payload must remain well below WeCom limit", body.toByteArray(Charsets.UTF_8).size < 4300)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun disabledFeishuReturnsClearActionableMessage() = runBlocking {
        val client = SolConnectorPluginClient()
        val res = client.pushFeishu(
            config = SolConnectorPluginClient.FeishuConfig(enabled = false),
            title = "测试",
            markdownContent = "正文",
        )
        assertFalse(res.ok)
        assertTrue(res.message.contains("飞书插件尚未开启"))
    }
}
