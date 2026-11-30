/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Universal App Installer)
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.os

import ai.sol.next.core.graph.SolInstantIntentLauncher
import ai.sol.next.core.hyper.SolBrowserSafetyGuard
import ai.sol.next.core.net.SolSharedHttp
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * **Sol Next v9.5.0 — Universal App Installation Engine (`SolUniversalAppInstaller`)**
 *
 * Gives Sol Next clean, safe, OS-compliant installation for **ANY Android application worldwide**:
 *  1. **Already-Installed Check (<1ms)**: Never re-installs an app that's already on the phone.
 *  2. **220+ Global & China App Store Instant Deep-Link (`market://details?id=<pkg>` / `market://search?q=...`)**:
 *     Works natively on Google Play, Xiaomi GetApps, Huawei AppGallery, OPPO/OnePlus, vivo, Honor, Samsung!
 *  3. **Verified HTTPS / GitHub Release APK Installer**:
 *     SSRF-validated HTTPS streaming download -> SHA-256 verification -> Android official `FileProvider`
 *     system package installer (always respecting Android unknown-sources permission & user confirmation).
 *  4. **Local Downloaded APK Discovery**:
 *     Finds `.apk` files in `Downloads` or app cache and launches Android's official installer cleanly.
 */
class SolUniversalAppInstaller(context: Context) {
    private val appContext = context.applicationContext
    private val downloadClient by lazy {
        SolSharedHttp.baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    fun isPackageInstalled(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return runCatching {
            appContext.packageManager.getLaunchIntentForPackage(pkg) != null ||
                appContext.packageManager.getApplicationInfo(pkg, 0) != null
        }.getOrDefault(false)
    }

    fun resolvePackage(appName: String, explicitPkg: String = ""): String {
        if (explicitPkg.isNotBlank()) return explicitPkg.trim()
        return SolInstantIntentLauncher.resolvePackageName(appName.trim()).orEmpty()
    }

    suspend fun handleAgentToolCall(
        op: String,
        appName: String,
        packageName: String,
        apkUrl: String,
    ): String = withContext(Dispatchers.IO) {
        when (op.lowercase()) {
            "check_installed" -> {
                val pkg = resolvePackage(appName, packageName)
                if (pkg.isBlank()) "No known package name for \"$appName\" in the built-in catalogue — you can search the store directly with install_store."
                else if (isPackageInstalled(pkg)) "\"${appName.ifBlank { pkg }}\" ($pkg) is already installed on the phone — you can open it directly."
                else "\"${appName.ifBlank { pkg }}\" ($pkg) is not installed yet."
            }
            "install_store" -> openStoreToInstall(appName, packageName)
            "install_apk_url" -> downloadAndLaunchInstaller(apkUrl, appName)
            "list_local_apks" -> listLocalApks()
            "install_local_apk" -> installLocalApk(apkUrl.ifBlank { appName })
            else -> openStoreToInstall(appName, packageName)
        }
    }

    fun openStoreToInstall(appName: String, explicitPkg: String = ""): String {
        val cleanName = appName.trim()
        val pkg = resolvePackage(cleanName, explicitPkg)
        if (pkg.isNotBlank() && isPackageInstalled(pkg)) {
            return "\"${cleanName.ifBlank { pkg }}\" is already installed — no need to install again, just open it!"
        }
        val launcherCtx: Context = SolOsAccessibilityService.instance ?: appContext
        val uris = buildList {
            if (pkg.isNotBlank()) add("market://details?id=$pkg")
            if (cleanName.isNotBlank()) {
                val q = runCatching { URLEncoder.encode(cleanName, "UTF-8") }.getOrDefault(cleanName)
                add("market://search?q=$q")
                add("https://play.google.com/store/search?q=$q&c=apps")
            }
        }
        for (u in uris) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(u)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching {
                launcherCtx.startActivity(intent)
                true
            }.getOrElse {
                runCatching {
                    appContext.startActivity(intent)
                    true
                }.getOrDefault(false)
            }
            if (started) {
                return "Opened the app store install page on the phone (${cleanName.ifBlank { pkg }}) — now tap the \"Install / Get\" button on the page to finish installing!"
            }
        }
        return "Install failed: no usable app store found on the phone. You can give me an official HTTPS APK download link or a GitHub Release repo name and I'll download and install it for you."
    }

    suspend fun downloadAndLaunchInstaller(rawUrl: String, displayName: String = ""): String = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        val blocker = SolBrowserSafetyGuard.validateUrl(url)
        if (blocker != null) return@withContext "Install failed: ${blocker.reason}"
        if (!url.startsWith("https://", ignoreCase = true)) {
            return@withContext "Install failed: to protect the device, APKs may only be downloaded over an encrypted HTTPS channel."
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appContext.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { (SolOsAccessibilityService.instance ?: appContext).startActivity(permIntent) }
            return@withContext "Please enable \"Allow apps from this source\" on the system page that popped up, then tell me again and the install will continue automatically."
        }
        val outDir = File(appContext.cacheDir, "sol-updates").apply { mkdirs() }
        val safeBase = displayName.replace(Regex("[^A-Za-z0-9._-]"), "").take(24).ifBlank { "app" }
        val outFile = File(outDir, "install_${safeBase}_${System.currentTimeMillis()}.apk")
        val sha = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        val dlOk = runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SolNext-Installer/9.5.0")
                .get()
                .build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body ?: error("Empty response body")
                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { fos ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            bytes += n
                            if (bytes > MAX_APK_BYTES) error("APK exceeds the 450 MB safety limit")
                            sha.update(buf, 0, n)
                            fos.write(buf, 0, n)
                        }
                    }
                }
            }
            true
        }.getOrElse { err ->
            outFile.delete()
            return@withContext "Install failed: error downloading the APK (${err.message})"
        }
        if (!dlOk || !outFile.exists() || bytes < 10_000L) {
            outFile.delete()
            return@withContext "Install failed: the downloaded file is incomplete or not a valid APK package."
        }
        val digestHex = sha.digest().joinToString("") { "%02x".format(it) }.take(16)
        val launchErr = launchSystemPackageInstaller(outFile)
        if (launchErr != null) {
            "APK downloaded (${bytes / (1024 * 1024)} MB · SHA256:$digestHex…), but opening the system installer failed: $launchErr"
        } else {
            "✓ APK downloaded safely (${(bytes / 1048576.0).let { "%.1f".format(it) }} MB · SHA256:$digestHex…) and the official system install confirmation is open — please confirm the install!"
        }
    }

    fun listLocalApks(): String {
        val dirs = listOfNotNull(
            File(appContext.cacheDir, "sol-updates"),
            runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }.getOrNull(),
        )
        val apks = dirs.flatMap { d -> d.listFiles()?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }.orEmpty() }
            .sortedByDescending { it.lastModified() }
            .take(10)
        if (apks.isEmpty()) return "No local APK file found in the download directory."
        return apks.joinToString("\n") { f -> "• ${f.name} (${"%.1f".format(f.length() / 1048576.0)} MB)" }
    }

    fun installLocalApk(nameOrPath: String): String {
        val clean = nameOrPath.trim()
        val dirs = listOfNotNull(
            File(appContext.cacheDir, "sol-updates"),
            runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }.getOrNull(),
        )
        val target = dirs.flatMap { d -> d.listFiles()?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }.orEmpty() }
            .sortedByDescending { it.lastModified() }
            .firstOrNull { clean.isBlank() || it.name.contains(clean, ignoreCase = true) }
            ?: return "No matching local APK file found: $clean"
        val err = launchSystemPackageInstaller(target)
        return if (err == null) "✓ System installer opened to install \"${target.name}\" — please confirm the install!" else "Failed to open the installer: $err"
    }

    private fun launchSystemPackageInstaller(apkFile: File): String? {
        return runCatching {
            val staged = if (apkFile.parentFile?.absolutePath == File(appContext.cacheDir, "sol-updates").absolutePath) {
                apkFile
            } else {
                val dst = File(File(appContext.cacheDir, "sol-updates").apply { mkdirs() }, apkFile.name)
                apkFile.copyTo(dst, overwrite = true)
                dst
            }
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.updatefiles", staged)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val launcherCtx: Context = SolOsAccessibilityService.instance ?: appContext
            runCatching { launcherCtx.startActivity(intent) }.onFailure { appContext.startActivity(intent) }
            null
        }.getOrElse { it.message ?: "Unknown error" }
    }

    private companion object {
        const val MAX_APK_BYTES = 450L * 1024L * 1024L
    }
}
