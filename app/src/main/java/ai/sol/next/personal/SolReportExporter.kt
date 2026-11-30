/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.personal

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * Zero-permission Android 10+ Report Exporter & System Share Helper (`导出为 .md/.txt/.html` + `系统分享`).
 *
 * Uses `MediaStore.Downloads` (`Download/SolNext/`) so users can export reports directly into their
 * phone's Downloads folder without granting legacy storage permissions, AND uses the manifest-declared
 * `FileProvider` (`${packageName}.updatefiles`) to share real document files into WeChat, Feishu,
 * WPS, Notes, Notion, Mail, or any Android app!
 */
object SolReportExporter {

    data class ExportResult(
        val ok: Boolean,
        val displayPath: String = "",
        val uri: Uri? = null,
        val message: String = "",
    )

    /** Saves [content] directly to `Download/SolNext/<fileName>` via Android 10+ MediaStore. */
    fun exportToDownloads(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String,
    ): ExportResult {
        val safeName = fileName.trim().ifBlank { "SolNext_Report.md" }
        return runCatching {
            val resolver = context.contentResolver
            val relPath = "${Environment.DIRECTORY_DOWNLOADS}/SolNext"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relPath)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching ExportResult(ok = false, message = "Failed to create the export file")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: return@runCatching ExportResult(ok = false, message = "Could not write the export file")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                ExportResult(
                    ok = true,
                    displayPath = "Downloads/SolNext/$safeName",
                    uri = uri,
                    message = "✓ Exported to \"Downloads/SolNext/$safeName\"",
                )
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                ExportResult(ok = false, message = "Export write failed: ${t.message?.take(80)}")
            }
        }.getOrElse { t ->
            ExportResult(ok = false, message = "Export failed: ${t.message?.take(80)}")
        }
    }

    /** Writes [content] to cache and launches Android's native Share Sheet with an actual attachable file! */
    fun shareAsFile(
        context: Context,
        fileName: String,
        mimeType: String,
        content: String,
        subject: String = "Sol Next task report",
    ): Boolean = runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Keep export cache tidy (prune old temporary share files > 20)
        exportDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { runCatching { it.delete() } }
        val outFile = File(exportDir, fileName.trim().ifBlank { "SolNext_Report.md" })
        outFile.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updatefiles", outFile)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, content.take(4000))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Export or share the report document").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    }.getOrElse {
        sharePlainText(context, subject, content)
    }

    /** Launches Android's native Share Sheet with plain text content. */
    fun sharePlainText(
        context: Context,
        title: String,
        content: String,
    ): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title.take(80))
            putExtra(Intent.EXTRA_TEXT, content)
        }
        val chooser = Intent.createChooser(send, "Share the report to another app").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}
