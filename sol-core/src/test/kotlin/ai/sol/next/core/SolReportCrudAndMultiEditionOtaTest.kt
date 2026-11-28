/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core

import ai.sol.next.core.agent.SolGroundedAgent
import ai.sol.next.core.chat.SolTaskReportStore
import ai.sol.next.core.graph.OsDriverPort
import ai.sol.next.core.net.SolMeshClient
import ai.sol.next.core.net.SolOtaDownloader
import ai.sol.next.core.net.SolReleaseUpdater
import ai.sol.next.core.rsi.RsiSkillCompiler
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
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
import java.util.concurrent.TimeUnit

class SolReportCrudAndMultiEditionOtaTest {

    @Test
    fun reportStoreSupportsUpdateDeleteAndMarkdownTxtHtmlBatchExport() {
        val dir = File(System.getProperty("java.io.tmpdir"), "sol_crud_test_${System.nanoTime()}").apply { mkdirs() }
        val file = File(dir, "reports.json")
        try {
            val store = SolTaskReportStore(file)
            val r1 = store.upsertReport(
                id = "rep_1",
                threadId = "th_1",
                title = "拼多多年度账单",
                reportText = "### 总结\n今年共消费 **¥890**。\n- 蓝牙耳机 ¥199",
                logs = listOf("✓ 直达应用：拼多多"),
            )!!
            val r2 = store.upsertReport(
                id = "rep_2",
                threadId = "th_1",
                title = "淘宝年度账单",
                reportText = "今年共消费 **¥1,200**。",
            )!!

            // Edit report title & body -> persists across reload!
            val edited = store.updateReport("rep_1", "拼多多年度账单（已核对）", "### 总结\n已人工校对：今年共消费 **¥920**。")
            assertNotNull(edited)
            val reloaded = SolTaskReportStore(file)
            assertEquals("拼多多年度账单（已核对）", reloaded.getById("rep_1")!!.title)
            assertTrue(reloaded.getById("rep_1")!!.reportText.contains("¥920"))

            // Single & Batch export formatters produce valid Markdown, Plain Text, and HTML!
            val md = SolTaskReportStore.formatMarkdownSingle(edited!!)
            assertTrue(md.startsWith("# 拼多多年度账单（已核对）") && md.contains("¥920") && md.contains("直达应用：拼多多"))
            val txt = SolTaskReportStore.formatPlainTextSingle(edited)
            assertFalse("Plain text export should strip markdown bold markers", txt.contains("**"))
            assertTrue(txt.contains("¥920"))
            val html = SolTaskReportStore.formatHtmlSingle(edited)
            assertTrue(html.contains("<!DOCTYPE html>") && html.contains("<strong>¥920</strong>"))
            val batch = SolTaskReportStore.formatMarkdownBatch(listOf(edited, r2), "双平台账单合集")
            assertTrue(batch.contains("# 双平台账单合集") && batch.contains("¥920") && batch.contains("¥1,200"))

            // Filename sanitizer strips forbidden path chars
            val fname = SolTaskReportStore.suggestedExportFileName("2026/11:账单*<导出>?", "md")
            assertTrue(fname.startsWith("SolNext_") && fname.endsWith(".md") && !fname.contains("/") && !fname.contains("*"))

            // Delete single & reload -> cleanly removed
            assertTrue(reloaded.deleteById("rep_1"))
            assertFalse(reloaded.deleteById("rep_1"))
            assertNull(SolTaskReportStore(file).getById("rep_1"))
            assertEquals(1, SolTaskReportStore(file).deleteMany(setOf("rep_2")))
            assertTrue(SolTaskReportStore(file).allReports().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun checklistVerifierCatchesMissingDeliveryClauseLikeFeishuOrComparison() {
        val dummyOs = object : OsDriverPort {
            override fun isConnected() = true
            override fun readUiGraphSummary() = ""
            override suspend fun tap(xNorm: Int, yNorm: Int) = ""
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = ""
            override suspend fun openApp(query: String) = ""
            override suspend fun globalAction(action: String) = ""
        }
        val agent = SolGroundedAgent(
            mesh = SolMeshClient(routerBaseUrl = "", deepseekBaseUrl = "https://example.invalid/v1", deepseekApiKey = ""),
            rsi = RsiSkillCompiler(File.createTempFile("rsi_chk", ".json")),
            rawOs = dummyOs,
        )
        val clauses = agent.extractGoalChecklist("打开拼多多查看今年订单，按月分类统计，然后推到飞书")
        assertTrue("Expected >= 3 sub-goal clauses, got: $clauses", clauses.size >= 3)

        // Proof mentions Pinduoduo & stats, but forgot Feishu delivery -> MUST catch missing clause!
        val missing = agent.findUnverifiedChecklistClause(clauses, "已在拼多多查看并按月分类统计了 12 笔订单")
        assertNotNull("Must detect missing Feishu delivery sub-goal", missing)
        assertTrue(missing!!.contains("飞书"))

        // Once Feishu is also evidenced, all clauses pass!
        val ok = agent.findUnverifiedChecklistClause(clauses, "已在拼多多查看并按月分类统计了 12 笔订单，已推送到飞书群")
        assertNull(ok)
    }

    @Test
    fun multiEditionOtaIsolatesPublicVsPrivateSelectsDeviceAbiAndFallsBackToStructuredJson() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    // Simulate GitHub API rate limit (403) on /repos/rate-limited -> triggers structured JSON fallback!
                    path.contains("rate-limited") -> MockResponse().setResponseCode(403).setBody("""{"message":"API rate limit exceeded"}""")
                    path.endsWith("/structured-latest.json") -> MockResponse().setBody(
                        """{"versionCode":907,"versionName":"9.0.7","tag":"v9.0.7","arm64Url":"https://webui.67-230-181-51.sslip.io/assets/sol-public/v9.0.7/Sol-Next-v9.0.7-public-arm64.apk","universalUrl":"https://webui.67-230-181-51.sslip.io/assets/sol-public/v9.0.7/Sol-Next-v9.0.7-public-universal.apk","arm64Sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","universalSha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","notes":"v9.0.7 structured fallback"}""",
                    )
                    // Mixed release containing public + private + arm64 + universal assets
                    path.contains("/repos/chongyangzhang92-hub/Sol-Next/releases/latest") -> MockResponse().setBody(
                        """{"tag_name":"v9.0.7-public","name":"Sol Next v9.0.7-public","draft":false,"body":"New OTA","html_url":"https://github.com/chongyangzhang92-hub/Sol-Next/releases/tag/v9.0.7-public","assets":[
                          {"name":"Sol-Next-v9.0.7-arm64.apk","browser_download_url":"https://github.com/r/r/releases/download/v9.0.7/Sol-Next-v9.0.7-arm64.apk","size":94000000},
                          {"name":"Sol-Next-v9.0.7-public-arm64.apk","browser_download_url":"https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v9.0.7-public/Sol-Next-v9.0.7-public-arm64.apk","size":94100000},
                          {"name":"Sol-Next-v9.0.7-public-universal.apk","browser_download_url":"https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v9.0.7-public/Sol-Next-v9.0.7-public-universal.apk","size":134000000}
                        ]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')

            // 1. Public Edition on ARM64 -> picks `-public-arm64.apk` AND puts China direct mirror first!
            val pubArm = SolReleaseUpdater.checkLatestUnified(
                currentVersion = "9.0.6",
                vpsMirrorPrefix = "",
                apiBaseUrl = base,
                repo = "chongyangzhang92-hub/Sol-Next",
                isPublicEdition = true,
                preferredAbi = "arm64-v8a",
                publicDirectMirrorBase = "https://webui.67-230-181-51.sslip.io/assets/sol-public/",
            )
            assertTrue(pubArm.ok && pubArm.isNewer)
            assertEquals("arm64", pubArm.selectedAbi)
            assertTrue(
                "Public Edition must prioritize China direct mirror for public-arm64",
                pubArm.arm64DownloadUrl == "https://webui.67-230-181-51.sslip.io/assets/sol-public/v9.0.7/Sol-Next-v9.0.7-public-arm64.apk",
            )
            assertTrue("Must include ghfast accelerator in fallback mirrors", pubArm.downloadMirrors.any { it.startsWith("https://ghfast.top/") })

            // 2. Public Edition on x86_64 -> picks `-public-universal.apk`!
            val pubX86 = SolReleaseUpdater.checkLatestUnified(
                currentVersion = "9.0.6",
                vpsMirrorPrefix = "",
                apiBaseUrl = base,
                repo = "chongyangzhang92-hub/Sol-Next",
                isPublicEdition = true,
                preferredAbi = "x86_64",
                publicDirectMirrorBase = "https://webui.67-230-181-51.sslip.io/assets/sol-public/",
            )
            assertTrue(pubX86.ok && pubX86.isNewer)
            assertEquals("universal", pubX86.selectedAbi)
            assertTrue(pubX86.arm64DownloadUrl.endsWith("Sol-Next-v9.0.7-public-universal.apk"))

            // 3. GitHub API 403 rate limit -> cleanly recovers via structured fallback JSON!
            val fallback = SolReleaseUpdater.checkLatestUnified(
                currentVersion = "9.0.6",
                vpsMirrorPrefix = "",
                apiBaseUrl = base,
                repo = "chongyangzhang92-hub/rate-limited",
                isPublicEdition = true,
                preferredAbi = "x86_64",
                legacyOtaJsonUrl = "$base/structured-latest.json",
            )
            assertTrue("Structured OTA JSON fallback must succeed when GitHub API returns 403", fallback.ok && fallback.isNewer)
            assertEquals("9.0.7", fallback.latestVersion)
            assertEquals("universal", fallback.selectedAbi)
            assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", fallback.arm64Sha256)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mirrorRacerSurvivesFastFailingMirrorAndPicksHealthyFallbackMirror() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/fast-fail" -> MockResponse().setResponseCode(502).setBody("bad gateway")
                    "/healthy" -> MockResponse()
                        .setResponseCode(206)
                        .setBodyDelay(60, TimeUnit.MILLISECONDS)
                        .setHeader("Content-Type", "application/vnd.android.package-archive")
                        .setHeader("Content-Range", "bytes 0-0/95000000")
                        .setBody("P")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(3, TimeUnit.SECONDS)
                .build()
            val mirrors = listOf(
                server.url("/fast-fail").toString(),
                server.url("/healthy").toString(),
            )
            val winners = SolOtaDownloader.raceHealthyMirrors(mirrors, client, minBytes = 1_000_000L)
            assertEquals("Fast-failing mirror MUST NOT abort race for remaining healthy mirrors!", 1, winners.size)
            assertTrue(winners.first().url.endsWith("/healthy"))
            assertTrue(winners.first().supportsRange)
            assertEquals(95_000_000L, winners.first().totalBytes)
        } finally {
            server.shutdown()
        }
    }
}
