/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0 (see LICENSE and NOTICE).
 */

package ai.sol.next.core.net

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SolOtaAcceleratorTest {

    @Test
    fun formatReleaseNotesStripsBadgesAndSha256Checksums() {
        val raw = """
            ![banner](https://example.com/b.png)
            <!-- hidden comment -->
            ## What's New in v9.0.4
            - **20-Language Global UI**: Auto-follows phone language
            - High-speed multi-stream OTA downloader (`4x` parallel HTTP Range)

            ### SHA-256 Checksums
            0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  sol-next-v9.0.4-arm64.apk
        """.trimIndent()
        val formatted = SolReleaseUpdater.formatReleaseNotes(raw)
        assertTrue(formatted.contains("【What's New in v9.0.4】"))
        assertTrue(formatted.contains("• 20-Language Global UI: Auto-follows phone language"))
        assertTrue(formatted.contains("• High-speed multi-stream OTA downloader (4x parallel HTTP Range)"))
        assertFalse(formatted.contains("0123456789abcdef"))
        assertFalse(formatted.contains("![banner]"))
        assertFalse(formatted.contains("hidden comment"))
    }

    @Test
    fun buildDownloadMirrorsIncludesVpsOfficialAndAccelerators() {
        val raw = "https://github.com/chongyangzhang92-hub/Sol-Next/releases/download/v9.0.4-public/SolNext-9.0.4-arm64.apk"
        val publicMirrors = SolReleaseUpdater.buildDownloadMirrors(raw, vpsMirrorPrefix = "")
        assertEquals(raw, publicMirrors.first())
        assertTrue(publicMirrors.any { it.startsWith("https://ghfast.top/") })
        assertTrue(publicMirrors.all { it.startsWith("https://") })

        val privateMirrors = SolReleaseUpdater.buildDownloadMirrors(
            raw,
            vpsMirrorPrefix = "https://webui.67-230-181-51.sslip.io/assets/sol-updates/",
        )
        assertTrue(privateMirrors.first().startsWith("https://webui.67-230-181-51.sslip.io/assets/sol-updates/https://github.com/"))
        assertTrue(privateMirrors.contains(raw))
    }

    @Test
    fun parallelRangeDownloaderAssemblesExactBytesAcrossFourStreams() = runBlocking {
        val payload = ByteArray(256 * 1024) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
        val rangeCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/apk") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            if (range != null && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").split("-")
                val start = parts[0].toInt()
                val end = parts.getOrNull(1)?.toIntOrNull() ?: (payload.size - 1)
                val slice = payload.copyOfRange(start, end + 1)
                if (end > start) rangeCalls.incrementAndGet()
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                ex.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
                ex.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        val tmpFile = File.createTempFile("sol-ota-range-", ".part")
        try {
            val url = "http://127.0.0.1:${server.address.port}/apk"
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val res = SolOtaDownloader.downloadAccelerated(
                mirrors = listOf(url),
                partFile = tmpFile,
                client = client,
                minBytes = 1024L,
                maxStreams = 4,
                parallelThresholdBytes = 64L * 1024L,
                allowLocalhostForTest = true,
            )
            assertTrue("Download failed: ${res.error}", res.ok)
            assertEquals(4, res.streamsUsed)
            assertEquals(payload.size.toLong(), res.totalBytes)
            assertTrue("Expected 4 parallel range requests, got ${rangeCalls.get()}", rangeCalls.get() >= 4)
            assertArrayEquals(payload, tmpFile.readBytes())
        } finally {
            server.stop(0)
            tmpFile.delete()
        }
    }

    @Test
    fun mirrorRacingPicksFastHealthyMirrorOverBrokenMirror() = runBlocking {
        val payload = ByteArray(96 * 1024) { idx -> ((idx * 13 + 5) and 0xFF).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/broken") { ex ->
            ex.sendResponseHeaders(502, -1)
            ex.close()
        }
        server.createContext("/fast") { ex ->
            ex.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.start()
        val tmpFile = File.createTempFile("sol-ota-race-", ".part")
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = OkHttpClient.Builder().build()
            val res = SolOtaDownloader.downloadAccelerated(
                mirrors = listOf("$base/broken", "$base/fast"),
                partFile = tmpFile,
                client = client,
                minBytes = 1024L,
                maxStreams = 4,
                parallelThresholdBytes = 512L * 1024L,
                allowLocalhostForTest = true,
            )
            assertTrue("Failover download failed: ${res.error}", res.ok)
            assertEquals(1, res.streamsUsed)
            assertArrayEquals(payload, tmpFile.readBytes())
        } finally {
            server.stop(0)
            tmpFile.delete()
        }
    }
}
