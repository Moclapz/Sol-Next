/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.net

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SolProviderGatewayTest {

    @Test
    fun normalizeGatewayBaseUrlHandlesSub2ApiNewApiAndEndpointSuffixes() {
        assertEquals(
            "https://my-newapi.example.com/v1",
            SolProviderGateway.normalizeGatewayBaseUrl("https://my-newapi.example.com"),
        )
        assertEquals(
            "https://sub2.example.com/v1",
            SolProviderGateway.normalizeGatewayBaseUrl("sub2.example.com/v1/chat/completions"),
        )
        assertEquals(
            "https://sub2.example.com/v1",
            SolProviderGateway.normalizeGatewayBaseUrl("https://sub2.example.com/v1/responses"),
        )
        assertEquals(
            "https://sub2.example.com/antigravity/v1",
            SolProviderGateway.normalizeGatewayBaseUrl("https://sub2.example.com/antigravity/v1/messages"),
        )
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1",
            SolProviderGateway.normalizeGatewayBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1/models"),
        )
    }

    @Test
    fun resolveWireProtocolSupportsSub2ApiNewApiResponsesAndAnthropic() {
        assertEquals(
            SolProviderGateway.PROTO_ANTHROPIC,
            SolProviderGateway.resolveWireProtocol("https://relay.example.com/v1", SolProviderGateway.PROTO_ANTHROPIC),
        )
        assertEquals(
            SolProviderGateway.PROTO_OPENAI_RESPONSES,
            SolProviderGateway.resolveWireProtocol("https://sub2.example.com/v1", SolProviderGateway.PROTO_SUB2API, "gpt-5.3-codex"),
        )
        assertEquals(
            SolProviderGateway.PROTO_OPENAI,
            SolProviderGateway.resolveWireProtocol("https://sub2.example.com/v1", SolProviderGateway.PROTO_SUB2API, "claude-sonnet-4-6"),
        )
        assertEquals(
            SolProviderGateway.PROTO_ANTHROPIC,
            SolProviderGateway.resolveWireProtocol("https://sub2.example.com/antigravity/v1", SolProviderGateway.PROTO_AUTO),
        )
    }

    @Test
    fun parseProviderImportParsesDeepLinkBase64ConfigAndJson() {
        val link = "ccswitch://v1/import?name=MySub2&endpoint=https%3A%2F%2Fsub2.demo.dev%2Fv1&apiKey=test_key_123&model=claude-sonnet-4-6&type=sub2api"
        val parsed = SolProviderGateway.parseProviderImport(link)
        assertNotNull(parsed)
        assertEquals("MySub2", parsed!!.displayName)
        assertEquals("https://sub2.demo.dev/v1", parsed.baseUrl)
        assertEquals("test_key_123", parsed.apiKey)
        assertEquals("claude-sonnet-4-6", parsed.modelId)
        assertEquals(SolProviderGateway.PROTO_SUB2API, parsed.protocol)

        val jsonCfg = """{"name":"MyNewApi","baseUrl":"https://api.new.test","apiKey":"tok_999","model":"deepseek-chat","protocol":"newapi"}"""
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(jsonCfg.toByteArray(Charsets.UTF_8))
        val packedLink = "solnext://v1/import?config=$b64"
        val parsedPacked = SolProviderGateway.parseProviderImport(packedLink)
        assertNotNull(parsedPacked)
        assertEquals("MyNewApi", parsedPacked!!.displayName)
        assertEquals("https://api.new.test/v1", parsedPacked.baseUrl)
        assertEquals(SolProviderGateway.PROTO_NEWAPI, parsedPacked.protocol)
    }

    @Test
    fun parseModelsResponseHandlesOpenAiNewApiAndOllamaShapes() {
        val openAiJson = """{"object":"list","data":[{"id":"gpt-4o"},{"id":"claude-sonnet-4-6"},{"id":"deepseek-chat"}]}"""
        val models = SolProviderGateway.parseModelsResponse(openAiJson)
        assertEquals(3, models.size)
        assertEquals("claude-sonnet-4-6", models.first())

        val ollamaJson = """{"models":[{"name":"qwen3:8b"},{"name":"deepseek-r1:8b"}]}"""
        val ollamaModels = SolProviderGateway.parseModelsResponse(ollamaJson)
        assertTrue(ollamaModels.contains("qwen3:8b"))
        assertTrue(ollamaModels.contains("deepseek-r1:8b"))
    }

    @Test
    fun meshClientSupportsResponsesApiStreamingFallbackAndAnthropicRelayDualHeaders() = runBlocking {
        MockWebServer().use { server ->
            // 1. OpenAI Responses API SSE stream
            val sse = listOf(
                """data: {"type":"response.output_text.delta","delta":"你好"}""",
                """data: {"type":"response.output_text.delta","delta":"世界"}""",
                """data: {"type":"response.completed","response":{"output_text":"你好世界","usage":{"input_tokens":12,"output_tokens":4}}}""",
                "",
            ).joinToString("\n")
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(sse),
            )
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val respClient = SolMeshClient(
                routerBaseUrl = "",
                deepseekApiKey = "",
                primaryBaseUrlProvider = { baseUrl },
                primaryModelProvider = { "gpt-5.3-codex" },
                primaryApiKeyProvider = { "demo_tok" },
                primaryProtocolProvider = { SolProviderGateway.PROTO_OPENAI_RESPONSES },
            )
            val streamed = StringBuilder()
            val comp = respClient.streamChat(
                messages = listOf(SolMeshClient.ChatMessage(role = "user", content = "hi")),
                onToken = { streamed.append(it) },
            )
            assertEquals("你好世界", comp.text)
            assertEquals("你好世界", streamed.toString())
            val req1 = server.takeRequest()
            assertEquals("/v1/responses", req1.path)

            // 2. Responses API 404 transparently falls back to /v1/chat/completions
            server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"choices":[{"message":{"role":"assistant","content":"回退成功"},"finish_reason":"stop"}]}"""),
            )
            val compFallback = respClient.streamChat(
                messages = listOf(SolMeshClient.ChatMessage(role = "user", content = "hi")),
            )
            assertEquals("回退成功", compFallback.text)
            assertEquals("/v1/responses", server.takeRequest().path)
            assertEquals("/v1/chat/completions", server.takeRequest().path)

            // 3. Anthropic relay receives BOTH x-api-key and Authorization: Bearer
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"content":[{"type":"text","text":"Claude OK"}],"usage":{"input_tokens":5,"output_tokens":2}}"""),
            )
            val claudeRelayClient = SolMeshClient(
                routerBaseUrl = "",
                deepseekApiKey = "",
                primaryBaseUrlProvider = { baseUrl },
                primaryModelProvider = { "claude-sonnet-4-6" },
                primaryApiKeyProvider = { "relay_secret" },
                primaryProtocolProvider = { SolProviderGateway.PROTO_ANTHROPIC },
            )
            val compClaude = claudeRelayClient.streamChat(
                messages = listOf(SolMeshClient.ChatMessage(role = "user", content = "hi")),
            )
            assertEquals("Claude OK", compClaude.text)
            val reqClaude = server.takeRequest()
            assertEquals("/v1/messages", reqClaude.path)
            assertEquals("relay_secret", reqClaude.getHeader("x-api-key"))
            assertEquals("Bearer relay_secret", reqClaude.getHeader("Authorization"))
        }
    }
}
