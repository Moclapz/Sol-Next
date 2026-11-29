/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Native GitHub Integration)
 */

package ai.sol.next.github

import ai.sol.next.core.net.SolSharedHttp
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class GitHubRepoSummary(
    val fullName: String,
    val description: String,
    val language: String,
    val stars: Int,
    val openIssues: Int,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val htmlUrl: String,
)

data class GitHubIssueSummary(
    val number: Int,
    val title: String,
    val state: String,
    val author: String,
    val isPr: Boolean,
    val htmlUrl: String,
    val bodySnippet: String,
)

data class GitHubUiState(
    val connected: Boolean = false,
    val username: String = "",
    val displayName: String = "",
    val publicRepos: Int = 0,
    val repos: List<GitHubRepoSummary> = emptyList(),
    val selectedRepo: String = "",
    val issues: List<GitHubIssueSummary> = emptyList(),
    val loading: Boolean = false,
    val statusMessage: String = "",
)

/**
 * Native GitHub REST v3 integration with Android KeyStore AES-256-GCM encrypted token storage.
 * Powers BOTH the interactive GitHub console AND voice/chat `github_hub` agent commands,
 * plus 1-tap handoff of any Issue/PR to the paired Desktop CLI coding agent!
 */
class SolGitHubManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs by lazy { appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client by lazy {
        SolSharedHttp.baseClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val _state = MutableStateFlow(GitHubUiState())
    val state: StateFlow<GitHubUiState> = _state.asStateFlow()

    @Volatile private var cachedToken: String = ""

    init {
        scope.launch {
            val tok = unsealToken(prefs.getString(K_TOKEN_ENC, "").orEmpty())
            val user = prefs.getString(K_USERNAME, "").orEmpty()
            val name = prefs.getString(K_DISPLAY_NAME, "").orEmpty()
            cachedToken = tok
            if (tok.isNotBlank()) {
                _state.update { it.copy(connected = true, username = user, displayName = name) }
                refreshAccountAndRepos()
            }
        }
    }

    suspend fun connectWithToken(rawToken: String): Result<String> = withContext(Dispatchers.IO) {
        val tok = rawToken.trim()
        if (tok.length < 16) {
            return@withContext Result.failure(IllegalArgumentException("Token 过短，请粘贴有效的 GitHub Personal Access Token (ghp_ / github_pat_)"))
        }
        _state.update { it.copy(loading = true, statusMessage = "正在验证 GitHub 身份…") }
        val userObj = apiGetObject("https://api.github.com/user", tok)
        if (userObj == null) {
            _state.update { it.copy(loading = false, statusMessage = "连接失败，请检查 Token 权限或网络连接") }
            return@withContext Result.failure(IllegalStateException("GitHub 验证失败"))
        }
        val login = userObj["login"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val name = userObj["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { login }
        val pubRepos = userObj["public_repos"]?.jsonPrimitive?.intOrNull ?: 0
        cachedToken = tok
        prefs.edit()
            .putString(K_TOKEN_ENC, sealToken(tok))
            .putString(K_USERNAME, login)
            .putString(K_DISPLAY_NAME, name)
            .apply()
        _state.update {
            it.copy(
                connected = true,
                username = login,
                displayName = name,
                publicRepos = pubRepos,
                loading = false,
                statusMessage = "已成功关联 GitHub：@$login",
            )
        }
        refreshAccountAndRepos()
        Result.success(login)
    }

    fun disconnect() {
        cachedToken = ""
        prefs.edit().clear().apply()
        _state.value = GitHubUiState(statusMessage = "已断开 GitHub 关联")
    }

    suspend fun refreshAccountAndRepos(): List<GitHubRepoSummary> = withContext(Dispatchers.IO) {
        val tok = cachedToken
        if (tok.isBlank()) return@withContext emptyList()
        _state.update { it.copy(loading = true) }
        val arr = apiGetArray("https://api.github.com/user/repos?sort=updated&per_page=20&affiliation=owner,collaborator", tok)
        val repos = arr?.mapNotNull { el -> parseRepo(el.jsonObject) }.orEmpty()
        _state.update {
            it.copy(
                repos = repos,
                selectedRepo = it.selectedRepo.ifBlank { repos.firstOrNull()?.fullName.orEmpty() },
                loading = false,
            )
        }
        repos
    }

    suspend fun loadRepoIssues(fullName: String): List<GitHubIssueSummary> = withContext(Dispatchers.IO) {
        val clean = fullName.trim()
        if (!clean.contains('/')) return@withContext emptyList()
        _state.update { it.copy(selectedRepo = clean, loading = true) }
        val arr = apiGetArray("https://api.github.com/repos/$clean/issues?state=open&per_page=15", cachedToken)
        val list = arr?.mapNotNull { el ->
            val o = el.jsonObject
            GitHubIssueSummary(
                number = o["number"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null,
                title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                state = o["state"]?.jsonPrimitive?.contentOrNull ?: "open",
                author = o["user"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty(),
                isPr = o.containsKey("pull_request"),
                htmlUrl = o["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                bodySnippet = o["body"]?.jsonPrimitive?.contentOrNull.orEmpty().take(240),
            )
        }.orEmpty()
        _state.update { it.copy(issues = list, loading = false) }
        list
    }

    /** Handles `github_hub` agent tool calls seamlessly from Voice & Chat! */
    suspend fun handleAgentToolCall(
        op: String,
        repo: String,
        title: String,
        body: String,
        number: Int?,
        query: String,
    ): String = withContext(Dispatchers.IO) {
        val tok = cachedToken
        when (op.lowercase()) {
            "me" -> {
                if (tok.isBlank()) return@withContext "尚未绑定 GitHub Token，请在「远程编程与 GitHub」中粘贴 Token 关联。"
                val u = apiGetObject("https://api.github.com/user", tok) ?: return@withContext "请求失败：无法读取 GitHub 账号信息"
                "GitHub 账号：@${u["login"]?.jsonPrimitive?.contentOrNull} (${u["name"]?.jsonPrimitive?.contentOrNull ?: ""}) · 公开仓库 ${u["public_repos"]?.jsonPrimitive?.intOrNull ?: 0} 个 · Followers ${u["followers"]?.jsonPrimitive?.intOrNull ?: 0}"
            }
            "list_repos" -> {
                if (tok.isBlank()) return@withContext "尚未绑定 GitHub 账号，请先在设置中关联。"
                val repos = refreshAccountAndRepos()
                if (repos.isEmpty()) "暂无仓库记录。"
                else repos.take(12).joinToString("\n") { r ->
                    "• ${r.fullName} [${if (r.isPrivate) "私有" else "公开"}] ★${r.stars} (${r.language.ifBlank { "-" }}) — ${r.description.take(50)}"
                }
            }
            "search_repos" -> {
                val q = URLEncoder.encode(query.ifBlank { repo }, "UTF-8")
                val obj = apiGetObject("https://api.github.com/search/repositories?q=$q&sort=stars&per_page=8", tok)
                    ?: return@withContext "请求失败：搜索 GitHub 失败"
                val items = obj["items"]?.jsonArray.orEmpty()
                if (items.isEmpty()) "未找到相关 GitHub 仓库。"
                else items.take(8).joinToString("\n") { el ->
                    val r = parseRepo(el.jsonObject)
                    "• ${r?.fullName} ★${r?.stars} (${r?.language}) — ${r?.description?.take(60)}"
                }
            }
            "repo_info" -> {
                val clean = repo.trim()
                if (!clean.contains('/')) return@withContext "ERROR: 请提供完整仓库名 owner/repo"
                val o = apiGetObject("https://api.github.com/repos/$clean", tok) ?: return@withContext "请求失败：未找到仓库 $clean"
                "仓库：${o["full_name"]?.jsonPrimitive?.contentOrNull}\n" +
                    "简介：${o["description"]?.jsonPrimitive?.contentOrNull ?: "无"}\n" +
                    "语言：${o["language"]?.jsonPrimitive?.contentOrNull ?: "-"} · ★${o["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0} · Forks ${o["forks_count"]?.jsonPrimitive?.intOrNull ?: 0} · Open Issues ${o["open_issues_count"]?.jsonPrimitive?.intOrNull ?: 0}\n" +
                    "默认分支：${o["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main"}"
            }
            "list_issues", "list_prs" -> {
                val clean = repo.trim().ifBlank { _state.value.selectedRepo }
                if (!clean.contains('/')) return@withContext "ERROR: 请指定仓库 owner/repo"
                val all = loadRepoIssues(clean)
                val filtered = if (op.lowercase() == "list_prs") all.filter { it.isPr } else all.filter { !it.isPr }
                if (filtered.isEmpty()) "$clean 当前没有打开的 ${if (op.lowercase() == "list_prs") "PR" else "Issue"}。"
                else filtered.take(10).joinToString("\n") { "• #${it.number} ${it.title} (@${it.author})" }
            }
            "create_issue" -> {
                if (tok.isBlank()) return@withContext "尚未绑定 GitHub 账号，无法创建 Issue。"
                val clean = repo.trim().ifBlank { _state.value.selectedRepo }
                if (!clean.contains('/') || title.isBlank()) return@withContext "ERROR: 需要仓库名与 Issue 标题"
                val payload = buildJsonObject {
                    put("title", title)
                    if (body.isNotBlank()) put("body", body)
                }.toString()
                val created = apiPostObject("https://api.github.com/repos/$clean/issues", tok, payload)
                    ?: return@withContext "请求失败：创建 Issue 失败，请检查 Token 是否具备 repo 写权限"
                "✓ 已在 $clean 创建 Issue #${created["number"]?.jsonPrimitive?.intOrNull}：${created["html_url"]?.jsonPrimitive?.contentOrNull}"
            }
            "comment_issue" -> {
                if (tok.isBlank()) return@withContext "尚未绑定 GitHub 账号。"
                val clean = repo.trim().ifBlank { _state.value.selectedRepo }
                if (!clean.contains('/') || number == null || body.isBlank()) return@withContext "ERROR: 需要仓库、编号与评论内容"
                val payload = buildJsonObject { put("body", body) }.toString()
                val res = apiPostObject("https://api.github.com/repos/$clean/issues/$number/comments", tok, payload)
                    ?: return@withContext "请求失败：发表评论失败"
                "✓ 已在 $clean #$number 发表评论：${res["html_url"]?.jsonPrimitive?.contentOrNull}"
            }
            "list_actions" -> {
                val clean = repo.trim().ifBlank { _state.value.selectedRepo }
                if (!clean.contains('/')) return@withContext "ERROR: 请指定仓库 owner/repo"
                val obj = apiGetObject("https://api.github.com/repos/$clean/actions/runs?per_page=6", tok)
                    ?: return@withContext "请求失败：无法读取 GitHub Actions"
                val runs = obj["workflow_runs"]?.jsonArray.orEmpty()
                if (runs.isEmpty()) "$clean 暂无 Actions 运行记录。"
                else runs.take(6).joinToString("\n") { el ->
                    val o = el.jsonObject
                    val status = o["conclusion"]?.jsonPrimitive?.contentOrNull ?: o["status"]?.jsonPrimitive?.contentOrNull ?: "-"
                    "• ${o["name"]?.jsonPrimitive?.contentOrNull} [${status}] — ${o["display_title"]?.jsonPrimitive?.contentOrNull}"
                }
            }
            "latest_release" -> {
                val clean = repo.trim().ifBlank { _state.value.selectedRepo }
                if (!clean.contains('/')) return@withContext "ERROR: 请指定仓库 owner/repo"
                val o = apiGetObject("https://api.github.com/repos/$clean/releases/latest", tok)
                    ?: return@withContext "未找到 $clean 的正式 Release。"
                val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val assets = o["assets"]?.jsonArray.orEmpty().mapNotNull { a ->
                    val ao = a.jsonObject
                    val n = ao["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val dl = ao["browser_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (n.isNotBlank() && dl.isNotBlank()) "• $n -> $dl" else null
                }
                "最新版本：$clean $tag\n" + if (assets.isNotEmpty()) "安装包/附件：\n${assets.take(6).joinToString("\n")}" else "无附带资产"
            }
            "notifications" -> {
                if (tok.isBlank()) return@withContext "尚未绑定 GitHub 账号。"
                val arr = apiGetArray("https://api.github.com/notifications?per_page=8", tok)
                    ?: return@withContext "请求失败：无法读取通知（需 notifications 权限）"
                if (arr.isEmpty()) "当前没有未读 GitHub 通知。"
                else arr.take(8).joinToString("\n") { el ->
                    val o = el.jsonObject
                    val r = o["repository"]?.jsonObject?.get("full_name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val t = o["subject"]?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull.orEmpty()
                    "• [$r] $t"
                }
            }
            else -> "不支持的 github_hub 操作：$op"
        }
    }

    private fun parseRepo(o: JsonObject): GitHubRepoSummary? {
        val full = o["full_name"]?.jsonPrimitive?.contentOrNull ?: return null
        return GitHubRepoSummary(
            fullName = full,
            description = o["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            language = o["language"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            stars = o["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0,
            openIssues = o["open_issues_count"]?.jsonPrimitive?.intOrNull ?: 0,
            isPrivate = o["private"]?.jsonPrimitive?.booleanOrNull == true,
            defaultBranch = o["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main",
            htmlUrl = o["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    private fun buildReq(url: String, token: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "SolNext-Android/9.5.0")
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    private fun apiGetObject(url: String, token: String): JsonObject? = runCatching {
        client.newCall(buildReq(url, token).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
        }
    }.getOrNull()

    private fun apiGetArray(url: String, token: String): JsonArray? = runCatching {
        client.newCall(buildReq(url, token).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray
        }
    }.getOrNull()

    private fun apiPostObject(url: String, token: String, bodyJson: String): JsonObject? = runCatching {
        val req = buildReq(url, token).post(bodyJson.toRequestBody(JSON_MEDIA)).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
        }
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun sealToken(plain: String): String = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        "${Base64.encodeToString(c.iv, Base64.NO_WRAP)}.${Base64.encodeToString(ct, Base64.NO_WRAP)}"
    }.getOrDefault("")

    private fun unsealToken(sealed: String): String = runCatching {
        val p = sealed.split('.')
        if (p.size != 2) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, Base64.decode(p[0], Base64.NO_WRAP)))
        String(c.doFinal(Base64.decode(p[1], Base64.NO_WRAP)), Charsets.UTF_8)
    }.getOrDefault("")

    private companion object {
        const val PREFS = "sol_github_hub_v1"
        const val K_TOKEN_ENC = "pat_enc"
        const val K_USERNAME = "gh_user"
        const val K_DISPLAY_NAME = "gh_name"
        const val KEY_ALIAS = "sol_next_github_pat_aes_v1"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
