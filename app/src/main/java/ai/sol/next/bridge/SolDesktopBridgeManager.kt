/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Desktop CLI Remote Bridge Manager)
 */
// SOLOMON FORK (2026-11-29): modified from upstream Sol Next (Sol Next Source-Available License v1.0, (c) Chongyang) — removed-module references / phone-home URLs / Chinese UI strings. See ~/workspace/sol-next/ADAPTATION_LOG.md.

package ai.sol.next.bridge

import ai.sol.next.SolNextApp
import ai.sol.next.canvas.SolCanvasActivity
import ai.sol.next.core.bridge.DesktopCliKind
import ai.sol.next.core.bridge.SolDesktopE2eeCrypto
import ai.sol.next.core.net.SolSharedHttp
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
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

@Serializable
data class PairedDesktopRecord(
    val machineId: String,
    val machineName: String,
    val relayUrl: String,
    val lanUrl: String,
    val roomId: String,
    val keyEnc: String,
    val defaultWorkspace: String = "",
    val preferredCliId: String = DesktopCliKind.CLAUDE_CODE.id,
)

data class PendingCliApproval(
    val id: String,
    val runId: String,
    val cliId: String,
    val prompt: String,
)

data class DesktopConsoleLine(
    val id: Long,
    val stream: String, // "user" | "stdout" | "stderr" | "system" | "git"
    val text: String,
    val tsMs: Long = System.currentTimeMillis(),
)

data class DesktopBridgeUiState(
    val pairedMachines: List<PairedDesktopRecord> = emptyList(),
    val activeMachineId: String = "",
    val online: Boolean = false,
    val busy: Boolean = false,
    val transportLabel: String = "Not connected",
    val platform: String = "",
    val cwd: String = "",
    val installedClis: List<String> = listOf("claude", "codex", "gemini", "opencode", "aider", "cursor", "qwen", "shell"),
    val selectedCli: DesktopCliKind = DesktopCliKind.CLAUDE_CODE,
    val activeRunId: String = "",
    val pendingApproval: PendingCliApproval? = null,
    val gitSummary: String = "",
    val lines: List<DesktopConsoleLine> = emptyList(),
    val lastError: String? = null,
) {
    val activeMachine: PairedDesktopRecord?
        get() = pairedMachines.firstOrNull { it.machineId == activeMachineId } ?: pairedMachines.firstOrNull()
}

/**
 * Sol Next Native Zero-Knowledge E2EE Desktop CLI Orchestrator for Android.
 *
 * Connects seamlessly to macOS / Linux / Windows developer terminals and local coding CLIs
 * via LAN direct OR zero-config encrypted relay, with streaming output, Git inspection,
 * remote Ctrl+C, interactive approval cards, Android push notifications, and Voice-to-Code control.
 */
class SolDesktopBridgeManager(private val app: SolNextApp) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs by lazy { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val pollClient by lazy {
        SolSharedHttp.baseClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(28, TimeUnit.SECONDS)
            .build()
    }
    private val fastClient by lazy {
        SolSharedHttp.baseClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val _state = MutableStateFlow(DesktopBridgeUiState())
    val state: StateFlow<DesktopBridgeUiState> = _state.asStateFlow()

    private var pollJob: Job? = null
    @Volatile private var lastSeq: Long = 0L
    @Volatile private var lineCounter: Long = 0L

    init {
        scope.launch {
            val saved = loadMachines()
            val active = prefs.getString(K_ACTIVE_ID, "").orEmpty()
            val chosen = saved.firstOrNull { it.machineId == active } ?: saved.firstOrNull()
            _state.update {
                it.copy(
                    pairedMachines = saved,
                    activeMachineId = chosen?.machineId.orEmpty(),
                    cwd = chosen?.defaultWorkspace.orEmpty(),
                    selectedCli = DesktopCliKind.fromId(chosen?.preferredCliId),
                )
            }
            if (chosen != null) startPollingActive()
        }
    }

    // SOLOMON FORK (2026-11-29): the one-line remote fetch of sol-bridge.mjs from the author's
    // server was removed (phone-home). Returns "" — the desktop bridge itself (pairing via a
    // pasted solbridge:// link, relay/LAN, CLI runs) still works; run your own copy of
    // sol-bridge.mjs on the desktop instead. Callers must handle the blank command.
    fun oneLineInstallCommand(): String = ""

    fun pairFromUri(rawUri: String): Result<PairedDesktopRecord> {
        val parsed = SolDesktopE2eeCrypto.parsePairingUri(rawUri)
            ?: return Result.failure(IllegalArgumentException("Pairing link format is wrong — please paste the full solbridge://v1?... link shown on the computer"))
        val rec = PairedDesktopRecord(
            machineId = parsed.machineId,
            machineName = parsed.machineName,
            relayUrl = parsed.relayUrl,
            lanUrl = parsed.lanUrl,
            roomId = parsed.roomId,
            keyEnc = sealKey(parsed.keyBase64Url),
            defaultWorkspace = parsed.defaultWorkspace,
        )
        val updated = (_state.value.pairedMachines.filterNot { it.machineId == rec.machineId } + rec).takeLast(8)
        saveMachines(updated, rec.machineId)
        lastSeq = 0L
        _state.update {
            it.copy(
                pairedMachines = updated,
                activeMachineId = rec.machineId,
                cwd = rec.defaultWorkspace,
                online = false,
                lastError = null,
                lines = it.lines + DesktopConsoleLine(++lineCounter, "system", "✓ Paired computer \"${rec.machineName}\" (AES-256-GCM end-to-end encryption) — handshaking…"),
            )
        }
        startPollingActive()
        scope.launch { sendCommand(buildJsonObject { put("op", "status") }) }
        return Result.success(rec)
    }

    fun selectMachine(machineId: String) {
        val target = _state.value.pairedMachines.firstOrNull { it.machineId == machineId } ?: return
        prefs.edit().putString(K_ACTIVE_ID, machineId).apply()
        lastSeq = 0L
        _state.update {
            it.copy(
                activeMachineId = machineId,
                cwd = target.defaultWorkspace,
                selectedCli = DesktopCliKind.fromId(target.preferredCliId),
                online = false,
                pendingApproval = null,
                lastError = null,
            )
        }
        startPollingActive()
        scope.launch { sendCommand(buildJsonObject { put("op", "status") }) }
    }

    fun removeMachine(machineId: String) {
        val updated = _state.value.pairedMachines.filterNot { it.machineId == machineId }
        val nextId = if (_state.value.activeMachineId == machineId) updated.firstOrNull()?.machineId.orEmpty() else _state.value.activeMachineId
        saveMachines(updated, nextId)
        _state.update {
            it.copy(
                pairedMachines = updated,
                activeMachineId = nextId,
                online = if (nextId.isEmpty()) false else it.online,
                pendingApproval = null,
            )
        }
        if (nextId.isEmpty()) {
            pollJob?.cancel()
            pollJob = null
        } else {
            startPollingActive()
        }
    }

    fun selectCli(cli: DesktopCliKind) {
        _state.update { it.copy(selectedCli = cli) }
        val active = _state.value.activeMachine ?: return
        val updated = _state.value.pairedMachines.map {
            if (it.machineId == active.machineId) it.copy(preferredCliId = cli.id) else it
        }
        saveMachines(updated, active.machineId)
    }

    fun clearConsole() {
        _state.update { it.copy(lines = emptyList()) }
    }

    fun launchPrompt(prompt: String, cli: DesktopCliKind = _state.value.selectedCli, workspace: String = "") {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        appendLine("user", "[${cli.label}] $clean")
        scope.launch {
            val ok = sendCommand(
                buildJsonObject {
                    put("op", "run")
                    put("cli", cli.id)
                    put("prompt", clean)
                    if (workspace.isNotBlank()) put("workspace", workspace)
                },
            )
            if (!ok) {
                appendLine("stderr", "Send failed: not connected to the computer — please confirm sol-bridge.mjs is running on the computer.")
            }
        }
    }

    fun sendInterrupt() {
        scope.launch { sendCommand(buildJsonObject { put("op", "interrupt") }) }
    }

    fun requestGitDiff(workspace: String = "") {
        scope.launch {
            sendCommand(
                buildJsonObject {
                    put("op", "git_diff")
                    if (workspace.isNotBlank()) put("workspace", workspace)
                },
            )
        }
    }

    fun respondApproval(approvalId: String, allow: Boolean) {
        _state.update { it.copy(pendingApproval = null) }
        appendLine("system", if (allow) "✓ Remote authorisation sent — computer may continue" else "✕ Remote refusal sent for that action")
        scope.launch {
            sendCommand(
                buildJsonObject {
                    put("op", "approve")
                    put("approvalId", approvalId)
                    put("allow", allow)
                },
            )
        }
    }

    fun refreshStatus() {
        scope.launch { sendCommand(buildJsonObject { put("op", "status") }) }
    }

    /** Executes `desktop_cli` agent tool calls cleanly from Voice or Chat! */
    suspend fun handleAgentToolCall(
        op: String,
        cli: String,
        prompt: String,
        workspace: String,
        approvalId: String,
        allow: Boolean?,
    ): String = withContext(Dispatchers.IO) {
        val machine = _state.value.activeMachine
            ?: return@withContext "No computer paired yet. Run the 1-line command on the computer to start the Sol desktop hub, then paste the pairing link in the phone's \"Remote coding\" screen."
        when (op.lowercase()) {
            "status" -> {
                sendCommand(buildJsonObject { put("op", "status") })
                delay(450L)
                val s = _state.value
                "Computer: ${machine.machineName} (${if (s.online) "Online · ${s.transportLabel}" else "Waiting to connect"})\n" +
                    "Working directory: ${s.cwd.ifBlank { machine.defaultWorkspace }}\n" +
                    "Available CLIs: ${s.installedClis.joinToString(", ")}\n" +
                    "Current status: ${if (s.busy) "Running ${s.selectedCli.label}" else "Idle and ready"}"
            }
            "run" -> {
                if (prompt.isBlank()) return@withContext "ERROR: prompt must not be empty"
                val kind = if (cli.isNotBlank()) DesktopCliKind.fromId(cli) else _state.value.selectedCli
                selectCli(kind)
                appendLine("user", "[${kind.label}] $prompt")
                val ok = sendCommand(
                    buildJsonObject {
                        put("op", "run")
                        put("cli", kind.id)
                        put("prompt", prompt)
                        if (workspace.isNotBlank()) put("workspace", workspace)
                    },
                )
                if (!ok) return@withContext "Run failed: could not reach computer \"${machine.machineName}\" — please check that sol-bridge.mjs is online on the computer."
                // Wait briefly for initial streaming output so the user immediately hears/sees live progress
                delay(1_200L)
                val tail = _state.value.lines.takeLast(6).joinToString("\n") { it.text }.take(900)
                "Task sent encrypted to ${kind.label} on computer \"${machine.machineName}\" (${_state.value.transportLabel}).\n" +
                    if (tail.isNotBlank()) "Latest live output:\n$tail" else "Running in the background — you will be notified as soon as it finishes or needs approval."
            }
            "git_diff" -> {
                sendCommand(buildJsonObject { put("op", "git_diff"); if (workspace.isNotBlank()) put("workspace", workspace) })
                delay(900L)
                _state.value.gitSummary.ifBlank { "Asked the computer to read the Git status — please check the remote coding desk shortly." }
            }
            "approve" -> {
                val id = approvalId.ifBlank { _state.value.pendingApproval?.id.orEmpty() }
                respondApproval(id, allow ?: true)
                if (allow != false) "Sent \"allow execution\" authorisation to the computer." else "Sent a \"refuse\" instruction to the computer."
            }
            "interrupt" -> {
                sendInterrupt()
                "Sent a Ctrl+C interrupt signal to the computer."
            }
            "logs" -> {
                val tail = _state.value.lines.takeLast(14).joinToString("\n") { "[${it.stream}] ${it.text}" }
                tail.ifBlank { "No terminal output recorded yet." }
            }
            else -> "Unsupported desktop_cli operation: $op"
        }
    }

    private fun startPollingActive() {
        pollJob?.cancel()
        val machine = _state.value.activeMachine ?: return
        pollJob = scope.launch {
            while (isActive) {
                val cur = _state.value.activeMachine ?: break
                if (cur.machineId != machine.machineId) break
                val rawKey = unsealKey(cur.keyEnc)
                if (rawKey.isBlank()) {
                    _state.update { it.copy(lastError = "Local key read failed — please pair again") }
                    break
                }
                val polledLan = if (cur.lanUrl.isNotBlank()) pollEndpoint("${cur.lanUrl}/events?room=${enc(cur.roomId)}&since=$lastSeq", rawKey, "LAN direct", fastClient) else false
                if (!polledLan && cur.relayUrl.isNotBlank()) {
                    pollEndpoint("${cur.relayUrl}/poll?room=${enc(cur.roomId)}&dir=pc2phone&since=$lastSeq&wait=18", rawKey, "E2EE encrypted relay", pollClient)
                } else {
                    delay(900L)
                }
            }
        }
    }

    private fun pollEndpoint(url: String, rawKey: String, label: String, client: okhttp3.OkHttpClient): Boolean {
        return runCatching {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val body = resp.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                val items = obj["items"]?.jsonArray.orEmpty()
                if (!_state.value.online) {
                    _state.update { it.copy(online = true, transportLabel = label, lastError = null) }
                }
                for (el in items) {
                    val item = el.jsonObject
                    val seq = item["seq"]?.jsonPrimitive?.longOrNull ?: 0L
                    if (seq > lastSeq) lastSeq = seq
                    val env = item["envelope"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (env.isNotBlank()) {
                        runCatching {
                            val plain = SolDesktopE2eeCrypto.decrypt(env, rawKey)
                            ingestEvent(json.parseToJsonElement(plain).jsonObject, label)
                        }
                    }
                }
                true
            }
        }.getOrDefault(false)
    }

    private suspend fun sendCommand(payload: JsonObject): Boolean = withContext(Dispatchers.IO) {
        val cur = _state.value.activeMachine ?: return@withContext false
        val rawKey = unsealKey(cur.keyEnc)
        if (rawKey.isBlank()) return@withContext false
        val env = SolDesktopE2eeCrypto.encrypt(payload.toString(), rawKey)
        val lanBody = buildJsonObject {
            put("room", cur.roomId)
            put("envelope", env)
        }.toString().toRequestBody(JSON_MEDIA)

        // Try zero-latency LAN direct first
        if (cur.lanUrl.isNotBlank()) {
            val lanOk = runCatching {
                fastClient.newCall(Request.Builder().url("${cur.lanUrl}/cmd").post(lanBody).build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (lanOk) {
                _state.update { it.copy(online = true, transportLabel = "LAN direct", lastError = null) }
                return@withContext true
            }
        }
        // Fallback seamlessly to zero-knowledge E2EE cloud relay
        if (cur.relayUrl.isNotBlank()) {
            val relayBody = buildJsonObject {
                put("room", cur.roomId)
                put("dir", "phone2pc")
                put("envelope", env)
            }.toString().toRequestBody(JSON_MEDIA)
            val relayOk = runCatching {
                fastClient.newCall(Request.Builder().url("${cur.relayUrl}/push").post(relayBody).build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (relayOk) {
                _state.update { it.copy(online = true, transportLabel = "E2EE encrypted relay", lastError = null) }
                return@withContext true
            }
        }
        false
    }

    private fun ingestEvent(ev: JsonObject, transportLabel: String) {
        val type = ev["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        when (type) {
            "status" -> {
                val clis = ev["installedClis"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                val cwd = ev["cwd"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val platform = ev["platform"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val busy = ev["busy"]?.jsonPrimitive?.booleanOrNull == true
                _state.update {
                    it.copy(
                        online = true,
                        transportLabel = transportLabel,
                        busy = busy,
                        platform = platform.ifBlank { it.platform },
                        cwd = cwd.ifBlank { it.cwd },
                        installedClis = if (clis.isNotEmpty()) clis else it.installedClis,
                        lastError = null,
                    )
                }
            }
            "run_started" -> {
                val runId = ev["runId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val cli = ev["cli"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val cwd = ev["cwd"]?.jsonPrimitive?.contentOrNull.orEmpty()
                _state.update { it.copy(online = true, busy = true, activeRunId = runId, cwd = cwd.ifBlank { it.cwd }) }
                appendLine("system", "▶ ${DesktopCliKind.fromId(cli).label} started on the computer…")
            }
            "output" -> {
                val stream = ev["stream"]?.jsonPrimitive?.contentOrNull ?: "stdout"
                val text = ev["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (text.isNotBlank()) appendLine(stream, text)
            }
            "approval_needed" -> {
                val apr = PendingCliApproval(
                    id = ev["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    runId = ev["runId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    cliId = ev["cli"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    prompt = ev["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
                _state.update { it.copy(pendingApproval = apr) }
                appendLine("system", "⚠ Computer waiting for approval: ${apr.prompt.take(120)}")
                postRemoteNotification(
                    id = NOTIF_APPROVAL,
                    title = "Desktop coding assistant requests approval",
                    body = apr.prompt.take(110).ifBlank { "Tap to review and decide whether to allow it to continue" },
                )
            }
            "approval_resolved" -> {
                _state.update { it.copy(pendingApproval = null) }
            }
            "run_finished" -> {
                val code = ev["exitCode"]?.jsonPrimitive?.intOrNull ?: 0
                val summary = ev["summary"]?.jsonPrimitive?.contentOrNull.orEmpty()
                _state.update { it.copy(busy = false, pendingApproval = null) }
                appendLine("system", if (code == 0) "✓ $summary" else "✕ $summary")
                if (!app.session.appInForeground.value) {
                    postRemoteNotification(
                        id = NOTIF_DONE,
                        title = if (code == 0) "Desktop coding task finished ✓" else "Desktop coding task ended",
                        body = summary.ifBlank { "Tap to see the code output and Git changes" },
                    )
                }
            }
            "git_report" -> {
                val status = ev["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val diff = ev["diff"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val log = ev["log"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val text = buildString {
                    if (status.isNotBlank()) appendLine("[Git status]\n$status")
                    if (diff.isNotBlank()) appendLine("\n[Change stats]\n$diff")
                    if (log.isNotBlank()) appendLine("\n[Recent commits]\n$log")
                }.trim()
                _state.update { it.copy(gitSummary = text) }
                if (text.isNotBlank()) appendLine("git", text)
            }
        }
    }

    private fun appendLine(stream: String, text: String) {
        val item = DesktopConsoleLine(++lineCounter, stream, text)
        _state.update { cur -> cur.copy(lines = (cur.lines + item).takeLast(140)) }
    }

    private fun postRemoteNotification(id: Int, title: String, body: String) {
        runCatching {
            val nm = app.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Desktop remote coding notifications", NotificationManager.IMPORTANCE_HIGH),
                )
            }
            val intent = Intent(app, SolCanvasActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(SolCanvasActivity.EXTRA_OPEN_DESKTOP_CLI, true)
            }
            val pi = PendingIntent.getActivity(app, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notif = NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(id, notif)
        }
    }

    // ---- Android KeyStore AES-256-GCM Secret Storage ----
    private fun loadMachines(): List<PairedDesktopRecord> {
        val raw = prefs.getString(K_MACHINES_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<PairedDesktopRecord>>(raw) }.getOrDefault(emptyList())
    }

    private fun saveMachines(list: List<PairedDesktopRecord>, activeId: String) {
        prefs.edit()
            .putString(K_MACHINES_JSON, json.encodeToString(list))
            .putString(K_ACTIVE_ID, activeId)
            .apply()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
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

    private fun sealKey(plain: String): String = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        "${Base64.encodeToString(c.iv, Base64.NO_WRAP)}.${Base64.encodeToString(ct, Base64.NO_WRAP)}"
    }.getOrDefault("")

    private fun unsealKey(sealed: String): String = runCatching {
        val parts = sealed.split('.')
        if (parts.size != 2) return ""
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), GCMParameterSpec(128, iv))
        String(c.doFinal(ct), Charsets.UTF_8)
    }.getOrDefault("")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val PREFS = "sol_desktop_bridge_v1"
        const val K_MACHINES_JSON = "machines_json"
        const val K_ACTIVE_ID = "active_id"
        const val KEY_ALIAS = "sol_next_desktop_bridge_aes_v1"
        const val CHANNEL_ID = "sol_desktop_cli_alerts"
        const val NOTIF_APPROVAL = 9521
        const val NOTIF_DONE = 9522
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
