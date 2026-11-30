/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Sol Next Source-Available License v1.0 (see LICENSE).
 * PERMITTED: Reading, learning, and security/privacy auditing & analysis.
 * PROHIBITED WITHOUT WRITTEN CONSENT (chongyangzhang92@gmail.com): Copying, porting,
 * re-implementing, or generating derivative works (including via AI coding assistants).
 */

package ai.sol.next.session

import ai.sol.next.SolNextApp
import ai.sol.next.bg.SolBgTaskService
import ai.sol.next.core.agent.SolSensitiveGuard
import ai.sol.next.core.net.SolMeshClient
import android.os.SystemClock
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
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Background Voice Task Registry & 8-State Lifecycle Coordinator for Sol Next.
 *
 * Design:
 * - Each background or long-running job is tracked by a [Task] record (`id`, `title`, `goal`, `state`, `reported`)
 *   and owns a dedicated [SolSessionHub] session.
 * - 8-state machine:
 *   [TaskState.STARTING], [TaskState.RUNNING], [TaskState.NEEDS_APPROVAL], [TaskState.NEEDS_ANSWER],
 *   [TaskState.STALLED], [TaskState.DONE], [TaskState.FAILED], [TaskState.STOPPED].
 * - Exact-once TTS voice announcement:
 *   Whenever a task transitions to [TaskState.DONE], [TaskState.FAILED], [TaskState.STALLED],
 *   [TaskState.NEEDS_APPROVAL], or [TaskState.NEEDS_ANSWER], a single concise line is spoken via
 *   [SolNextApp.voiceSpeaker] and `reported` is atomically set to `true` so it is never repeated.
 * - Voice approvals ("yes" / "no"):
 *   Non-financial approvals can be answered directly by voice. Money / payment actions
 *   ([SolSensitiveGuard.SensitiveCategory.PAYMENT]) are NEVER auto-approved and cannot be approved by voice;
 *   only voice rejection ("no") is permitted for payment prompts.
 */
class SolBackgroundTasks(private val app: SolNextApp) {

    enum class TaskState {
        STARTING,
        RUNNING,
        NEEDS_APPROVAL,
        NEEDS_ANSWER,
        STALLED,
        DONE,
        FAILED,
        STOPPED,
        ;

        val isRunningOrStarting: Boolean
            get() = this == STARTING || this == RUNNING

        val needsUserAttention: Boolean
            get() = this == NEEDS_APPROVAL || this == NEEDS_ANSWER || this == STALLED

        val isTerminal: Boolean
            get() = this == DONE || this == FAILED || this == STOPPED

        val shouldAnnounceByVoice: Boolean
            get() = this == DONE ||
                this == FAILED ||
                this == STALLED ||
                this == NEEDS_APPROVAL ||
                this == NEEDS_ANSWER
    }

    data class Task(
        val id: String,
        val title: String,
        val goal: String,
        val state: TaskState,
        val reported: Boolean = false,
        val session: SolSessionHub,
        val threadId: String,
        val statusDetail: String = "",
        val pendingQuestionOrApproval: String? = null,
        val involvesMoney: Boolean = false,
        val createdAtMs: Long = System.currentTimeMillis(),
        val updatedAtMs: Long = System.currentTimeMillis(),
    )

    data class TaskCountsSummary(
        val runningCount: Int = 0,
        val needsYouCount: Int = 0,
        val stalledCount: Int = 0,
        val approvalCount: Int = 0,
        val answerCount: Int = 0,
        val totalTracked: Int = 0,
        val headlineTask: Task? = null,
    ) {
        val hasActiveOrPending: Boolean
            get() = runningCount > 0 || needsYouCount > 0

        fun compactRowLabel(): String = buildString {
            append("Tasks: ")
            append(runningCount)
            append(" running")
            if (needsYouCount > 0) {
                append(" · ")
                append(needsYouCount)
                append(" needs you")
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val watcherJobs = ConcurrentHashMap<String, Job>()

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    private val _summary = MutableStateFlow(TaskCountsSummary())
    val summary: StateFlow<TaskCountsSummary> = _summary.asStateFlow()

    init {
        // Observe the primary session hub so foreground-started long jobs also participate in the 8-state registry.
        observePrimarySessionHub()
    }

    /**
     * Launches a new isolated background task that owns its own [SolSessionHub] instance and conversation thread.
     */
    fun launchTask(
        goal: String,
        title: String = "",
        laneAlias: String = SolMeshClient.DEFAULT_MODEL,
    ): Task {
        val cleanGoal = goal.trim()
        val cleanTitle = title.trim().ifBlank { summarizeTitle(cleanGoal) }
        val thread = app.conversations.createBackgroundThread(cleanTitle)
        val taskSession = SolSessionHub(app, dedicatedThreadId = thread.id)
        val taskId = "bgt_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val initialTask = Task(
            id = taskId,
            title = cleanTitle,
            goal = cleanGoal,
            state = TaskState.STARTING,
            reported = false,
            session = taskSession,
            threadId = thread.id,
            statusDetail = "Starting background session…",
        )
        upsertTask(initialTask)
        attachSessionWatchers(taskId, taskSession)
        taskSession.submitIntent(
            text = cleanGoal,
            laneAlias = laneAlias,
            speakReply = false,
            cancelRunning = true,
        )
        return initialTask
    }

    /**
     * Registers or updates a task bound to the primary [SolNextApp.session] when a non-conversational
     * turn starts there, ensuring every long job is visible in the persistent task row and voice state machine.
     */
    private fun observePrimarySessionHub() {
        scope.launch {
            var trackedTurnId: String? = null
            var trackedTaskId: String? = null
            app.session.liveTurn.collect { turn ->
                if (turn == null || turn.conversational) return@collect
                if (turn.id != trackedTurnId && turn.active) {
                    trackedTurnId = turn.id
                    val taskId = "fg_${turn.id}"
                    trackedTaskId = taskId
                    val title = summarizeTitle(turn.intentText)
                    val existing = findTask(taskId)
                    if (existing == null) {
                        val rec = Task(
                            id = taskId,
                            title = title,
                            goal = turn.intentText,
                            state = TaskState.STARTING,
                            reported = false,
                            session = app.session,
                            threadId = turn.threadId,
                            statusDetail = turn.statusHint,
                        )
                        upsertTask(rec)
                        attachSessionWatchers(taskId, app.session, boundTurnId = turn.id)
                    }
                } else if (turn.id == trackedTurnId && !turn.active) {
                    val taskId = trackedTaskId ?: return@collect
                    evaluateTerminalTurn(taskId, turn)
                }
            }
        }
    }

    private fun attachSessionWatchers(
        taskId: String,
        session: SolSessionHub,
        boundTurnId: String? = null,
    ) {
        watcherJobs.remove(taskId)?.cancel()
        val job = scope.launch {
            var lastProgressElapsedMs = SystemClock.elapsedRealtime()
            var lastSeenLogCount = -1
            var lastSeenStreamLen = -1
            var sawActiveTurn = false

            // 1. Live turn & confirmation state collector
            val turnWatch = launch {
                session.liveTurn.collect { turn ->
                    if (turn == null) return@collect
                    if (boundTurnId != null && turn.id != boundTurnId) return@collect
                    if (turn.conversational) return@collect

                    val curTask = findTask(taskId) ?: return@collect
                    if (curTask.state.isTerminal) return@collect

                    val logCount = turn.logs.size
                    val streamLen = turn.streamedReply.length
                    if (logCount != lastSeenLogCount || streamLen != lastSeenStreamLen) {
                        lastSeenLogCount = logCount
                        lastSeenStreamLen = streamLen
                        lastProgressElapsedMs = SystemClock.elapsedRealtime()
                    }

                    if (turn.active) {
                        sawActiveTurn = true
                        val confirm = session.pendingConfirmation.value
                        if (confirm != null) {
                            transitionToApproval(taskId, confirm)
                        } else if (looksLikeQuestionPrompt(turn.statusHint, turn.streamedReply)) {
                            val question = extractQuestionLine(turn.streamedReply, turn.statusHint)
                            transitionState(
                                taskId = taskId,
                                nextState = TaskState.NEEDS_ANSWER,
                                detail = question,
                                prompt = question,
                            )
                        } else if (logCount > 0 || streamLen > 0) {
                            if (curTask.state == TaskState.STARTING || curTask.state == TaskState.STALLED) {
                                transitionState(
                                    taskId = taskId,
                                    nextState = TaskState.RUNNING,
                                    detail = turn.statusHint,
                                    prompt = null,
                                )
                            } else {
                                updateTaskDetail(taskId, turn.statusHint)
                            }
                        }
                    } else if (sawActiveTurn) {
                        evaluateTerminalTurn(taskId, turn)
                    }
                }
            }

            // 2. Confirmation gate collector
            val confirmWatch = launch {
                session.pendingConfirmation.collect { prompt ->
                    val curTask = findTask(taskId) ?: return@collect
                    if (curTask.state.isTerminal) return@collect
                    if (boundTurnId != null && session.liveTurn.value?.id != boundTurnId) return@collect

                    if (prompt != null) {
                        lastProgressElapsedMs = SystemClock.elapsedRealtime()
                        transitionToApproval(taskId, prompt)
                    } else if (curTask.state == TaskState.NEEDS_APPROVAL) {
                        lastProgressElapsedMs = SystemClock.elapsedRealtime()
                        val live = session.liveTurn.value
                        if (live?.active == true) {
                            transitionState(
                                taskId = taskId,
                                nextState = TaskState.RUNNING,
                                detail = live.statusHint,
                                prompt = null,
                                involvesMoney = false,
                            )
                        }
                    }
                }
            }

            // 3. Stall detector loop
            val stallWatch = launch {
                while (isActive) {
                    delay(3_000L)
                    val curTask = findTask(taskId) ?: break
                    if (curTask.state.isTerminal) break
                    val live = session.liveTurn.value
                    if (boundTurnId != null && live?.id != boundTurnId) continue
                    if (live != null && !live.active && sawActiveTurn) {
                        evaluateTerminalTurn(taskId, live)
                        break
                    }
                    if (curTask.state == TaskState.RUNNING || curTask.state == TaskState.STARTING) {
                        val idleMs = SystemClock.elapsedRealtime() - lastProgressElapsedMs
                        if (idleMs >= STALL_THRESHOLD_MS) {
                            val hint = live?.statusHint?.substringBefore(" (")?.ifBlank { "waiting for step response" }
                                ?: "no progress for ${idleMs / 1000}s"
                            transitionState(
                                taskId = taskId,
                                nextState = TaskState.STALLED,
                                detail = "Stalled: $hint",
                                prompt = hint,
                            )
                        }
                    }
                }
            }

            turnWatch.join()
            confirmWatch.cancel()
            stallWatch.cancel()
        }
        watcherJobs[taskId] = job
    }

    private fun transitionToApproval(taskId: String, prompt: SolSessionHub.ConfirmationPrompt) {
        val category = SolSensitiveGuard.inferCategory(prompt.title, prompt.detail)
        val isMoney = category == SolSensitiveGuard.SensitiveCategory.PAYMENT ||
            MONEY_KEYWORDS_REGEX.containsMatchIn("${prompt.title} ${prompt.detail}")
        transitionState(
            taskId = taskId,
            nextState = TaskState.NEEDS_APPROVAL,
            detail = prompt.title,
            prompt = "${prompt.title}: ${prompt.detail}",
            involvesMoney = isMoney,
        )
    }

    private fun evaluateTerminalTurn(taskId: String, turn: SolSessionHub.LiveTurn) {
        val cur = findTask(taskId) ?: return
        if (cur.state.isTerminal) return
        val hintLower = turn.statusHint.lowercase(Locale.ROOT)
        val replyLower = turn.streamedReply.lowercase(Locale.ROOT)
        val wasStopped = hintLower.contains("manually stopped") ||
            replyLower == "stopped this run." ||
            hintLower.contains("stopped")
        when {
            wasStopped -> {
                transitionState(
                    taskId = taskId,
                    nextState = TaskState.STOPPED,
                    detail = "Stopped by user",
                    prompt = null,
                )
            }
            !turn.errorMsg.isNullOrBlank() -> {
                transitionState(
                    taskId = taskId,
                    nextState = TaskState.FAILED,
                    detail = turn.errorMsg,
                    prompt = null,
                )
            }
            else -> {
                val summary = conciseOutcomePhrase(turn.streamedReply, turn.logs)
                transitionState(
                    taskId = taskId,
                    nextState = TaskState.DONE,
                    detail = summary,
                    prompt = null,
                )
            }
        }
        watcherJobs.remove(taskId)?.cancel()
    }

    /**
     * Transitions [taskId] to [nextState]. If [nextState] is one of the 5 voice-announced states
     * (`DONE`, `FAILED`, `STALLED`, `NEEDS_APPROVAL`, `NEEDS_ANSWER`), resets `reported = false`
     * on the state transition and immediately announces it **exactly once**, flipping `reported = true`.
     */
    private fun transitionState(
        taskId: String,
        nextState: TaskState,
        detail: String,
        prompt: String?,
        involvesMoney: Boolean = false,
    ) {
        var toAnnounce: Task? = null
        synchronized(lock) {
            val current = _tasks.value.firstOrNull { it.id == taskId } ?: return
            val sameStateAndPrompt = current.state == nextState &&
                (nextState != TaskState.NEEDS_APPROVAL || current.pendingQuestionOrApproval == prompt)
            if (sameStateAndPrompt) {
                if (current.statusDetail != detail) {
                    val updated = current.copy(statusDetail = detail, updatedAtMs = System.currentTimeMillis())
                    replaceTaskLocked(updated)
                }
                return
            }
            // Entering a new state starts with reported = false; if it requires announcement we mark reported = true
            // atomically here so concurrent collectors can NEVER speak the same state twice.
            val shouldSpeak = nextState.shouldAnnounceByVoice
            val transitioned = current.copy(
                state = nextState,
                reported = shouldSpeak,
                statusDetail = detail,
                pendingQuestionOrApproval = prompt,
                involvesMoney = involvesMoney,
                updatedAtMs = System.currentTimeMillis(),
            )
            replaceTaskLocked(transitioned)
            if (shouldSpeak && !current.reportedForSameTransition(nextState, prompt)) {
                toAnnounce = transitioned
            }
        }
        refreshSummaryAndNotification()
        toAnnounce?.let { announceStateOnce(it) }
    }

    private fun Task.reportedForSameTransition(nextState: TaskState, nextPrompt: String?): Boolean {
        if (this.state != nextState || !this.reported) return false
        return this.pendingQuestionOrApproval == nextPrompt
    }

    private fun updateTaskDetail(taskId: String, detail: String) {
        synchronized(lock) {
            val current = _tasks.value.firstOrNull { it.id == taskId } ?: return
            if (current.statusDetail == detail) return
            replaceTaskLocked(current.copy(statusDetail = detail, updatedAtMs = System.currentTimeMillis()))
        }
    }

    /**
     * Speaks one short line through [SolNextApp.voiceSpeaker] for [task]'s newly entered state.
     */
    private fun announceStateOnce(task: Task) {
        val shortLine = buildVoiceAnnouncement(task)
        if (shortLine.isBlank()) return
        app.voiceSpeaker.speak(shortLine, force = true)
    }

    internal fun buildVoiceAnnouncement(task: Task): String {
        val shortTitle = task.title.take(36).ifBlank { "Background task" }
        return when (task.state) {
            TaskState.DONE -> {
                val outcome = task.statusDetail.take(64).trim()
                if (outcome.isNotBlank() && !outcome.equals("Done", ignoreCase = true)) {
                    "$shortTitle finished, $outcome."
                } else {
                    "$shortTitle finished."
                }
            }
            TaskState.FAILED -> {
                val err = task.statusDetail.take(60).trim().ifBlank { "check the task log" }
                "$shortTitle failed, $err."
            }
            TaskState.STALLED -> {
                val reason = task.statusDetail.removePrefix("Stalled:").trim().take(54).ifBlank { "waiting for response" }
                "$shortTitle is stalled, $reason."
            }
            TaskState.NEEDS_APPROVAL -> {
                val actionDesc = task.statusDetail.take(54).trim().ifBlank { shortTitle }
                if (task.involvesMoney) {
                    "Payment approval required for $actionDesc. Money is never auto-approved; please confirm on screen or say no to cancel."
                } else {
                    "Needs your approval for $actionDesc. Say yes or no."
                }
            }
            TaskState.NEEDS_ANSWER -> {
                val q = (task.pendingQuestionOrApproval ?: task.statusDetail).take(64).trim()
                    .ifBlank { "please reply by voice" }
                "$shortTitle needs your answer: $q"
            }
            else -> ""
        }
    }

    /**
     * Intercepts voice or text replies when any background task is in [TaskState.NEEDS_APPROVAL]
     * or [TaskState.NEEDS_ANSWER].
     *
     * Returns a non-null spoken confirmation string if the utterance was consumed by a pending
     * approval or question, or `null` if normal utterance routing should proceed.
     */
    fun tryHandleVoiceResponse(rawUtterance: String): String? {
        val clean = rawUtterance.trim()
        if (clean.isEmpty()) return null

        // 1. Check highest-priority NEEDS_APPROVAL task first
        val approvalTask = _tasks.value.firstOrNull { it.state == TaskState.NEEDS_APPROVAL }
        if (approvalTask != null) {
            val decision = parseYesNoDecision(clean)
            if (decision == true) {
                // Safety rule: money/payment is NEVER auto-approved or voice-approved!
                if (approvalTask.involvesMoney) {
                    return "Money and payment actions cannot be approved by voice. Please confirm directly on screen, or say no to cancel."
                }
                approvalTask.session.respondConfirmation(approved = true)
                transitionState(
                    taskId = approvalTask.id,
                    nextState = TaskState.RUNNING,
                    detail = "Approved by voice, continuing…",
                    prompt = null,
                    involvesMoney = false,
                )
                return "Approved, continuing ${approvalTask.title.take(28)}."
            } else if (decision == false) {
                approvalTask.session.respondConfirmation(approved = false)
                transitionState(
                    taskId = approvalTask.id,
                    nextState = TaskState.RUNNING,
                    detail = "Rejected by voice",
                    prompt = null,
                    involvesMoney = false,
                )
                return "Rejected, blocked that action."
            }
        }

        // 2. Check NEEDS_ANSWER task
        val answerTask = _tasks.value.firstOrNull { it.state == TaskState.NEEDS_ANSWER }
        if (answerTask != null) {
            if (parseStopCommand(clean)) {
                stopTask(answerTask.id)
                return "Stopped ${answerTask.title.take(28)}."
            }
            answerTask.session.steerCurrent(clean, laneAlias = SolMeshClient.DEFAULT_MODEL)
            transitionState(
                taskId = answerTask.id,
                nextState = TaskState.RUNNING,
                detail = "Answered by voice: ${clean.take(36)}",
                prompt = null,
            )
            return "Got it, continuing ${answerTask.title.take(28)}."
        }

        return null
    }

    /** Explicit UI / capsule approval button handler (still enforces on-screen confirmation only for non-auto money). */
    fun respondToPendingApproval(approved: Boolean, fromScreenTap: Boolean = false): String? {
        val approvalTask = _tasks.value.firstOrNull { it.state == TaskState.NEEDS_APPROVAL } ?: return null
        if (approved && approvalTask.involvesMoney && !fromScreenTap) {
            return "Payment actions require explicit on-screen confirmation."
        }
        approvalTask.session.respondConfirmation(approved = approved)
        transitionState(
            taskId = approvalTask.id,
            nextState = TaskState.RUNNING,
            detail = if (approved) "Approved, continuing…" else "Rejected",
            prompt = null,
            involvesMoney = false,
        )
        return if (approved) "Approved ${approvalTask.title.take(28)}." else "Rejected action."
    }

    fun stopTask(taskId: String) {
        val task = findTask(taskId) ?: return
        task.session.stopCurrent()
        transitionState(
            taskId = taskId,
            nextState = TaskState.STOPPED,
            detail = "Stopped by user",
            prompt = null,
        )
        watcherJobs.remove(taskId)?.cancel()
    }

    fun stopAllRunning() {
        val activeIds = _tasks.value.filter { it.state.isRunningOrStarting || it.state.needsUserAttention }.map { it.id }
        activeIds.forEach { stopTask(it) }
    }

    private fun findTask(taskId: String): Task? =
        _tasks.value.firstOrNull { it.id == taskId }

    private fun upsertTask(task: Task) {
        synchronized(lock) {
            replaceTaskLocked(task)
        }
        refreshSummaryAndNotification()
    }

    private fun replaceTaskLocked(task: Task) {
        _tasks.update { list ->
            val filtered = list.filterNot { it.id == task.id }
            (listOf(task) + filtered).take(MAX_TRACKED_TASKS)
        }
    }

    private fun refreshSummaryAndNotification() {
        val list = _tasks.value
        val running = list.count { it.state.isRunningOrStarting }
        val approval = list.count { it.state == TaskState.NEEDS_APPROVAL }
        val answer = list.count { it.state == TaskState.NEEDS_ANSWER }
        val stalled = list.count { it.state == TaskState.STALLED }
        val needsYou = approval + answer + stalled
        val headline = list.firstOrNull { it.state == TaskState.NEEDS_APPROVAL }
            ?: list.firstOrNull { it.state == TaskState.NEEDS_ANSWER }
            ?: list.firstOrNull { it.state == TaskState.STALLED }
            ?: list.firstOrNull { it.state.isRunningOrStarting }
            ?: list.firstOrNull()
        val nextSummary = TaskCountsSummary(
            runningCount = running,
            needsYouCount = needsYou,
            stalledCount = stalled,
            approvalCount = approval,
            answerCount = answer,
            totalTracked = list.size,
            headlineTask = headline,
        )
        _summary.value = nextSummary
        if (nextSummary.hasActiveOrPending) {
            SolBgTaskService.updateTaskRegistryRow(app, nextSummary.compactRowLabel())
        } else {
            SolBgTaskService.updateTaskRegistryRow(app, "")
        }
    }

    companion object {
        private const val MAX_TRACKED_TASKS = 24
        private const val STALL_THRESHOLD_MS = 45_000L

        private val MONEY_KEYWORDS_REGEX = Regex(
            "(\\bpay\\b|\\bpayment\\b|\\btransfer\\b|\\bcheckout\\b|\\bwire\\b|\\bpurchase\\b|付款|支付|转账|下单|购买|红包|充值|提现)",
            RegexOption.IGNORE_CASE,
        )

        private val YES_WORDS = setOf(
            "yes", "yep", "yeah", "ok", "okay", "approve", "approved", "allow", "confirm", "continue",
            "proceed", "go ahead", "sure", "确认", "同意", "允许", "放行", "继续", "好的", "好",
        )

        private val NO_WORDS = setOf(
            "no", "nope", "deny", "reject", "cancel", "block", "stop", "don't", "do not", "refuse",
            "拒绝", "不同意", "取消", "不要", "拦截", "停止",
        )

        internal fun parseYesNoDecision(utterance: String): Boolean? {
            val norm = utterance.trim().lowercase(Locale.ROOT)
                .trim('.', '!', '?', ',', '。', '！', '？', '，')
            if (norm in YES_WORDS) return true
            if (norm in NO_WORDS) return false
            val firstToken = norm.split(Regex("\\s+")).firstOrNull().orEmpty()
            if (firstToken in YES_WORDS && norm.length <= 24) return true
            if (firstToken in NO_WORDS && norm.length <= 24) return false
            return null
        }

        private fun parseStopCommand(utterance: String): Boolean {
            val norm = utterance.trim().lowercase(Locale.ROOT).trim('.', '!', '?')
            return norm == "stop" || norm == "cancel" || norm == "abort" || norm == "停止" || norm == "取消"
        }

        private fun summarizeTitle(goal: String): String {
            val oneLine = goal.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                .replace(Regex("\\s+"), " ")
                .trim()
            return oneLine.take(36).ifBlank { "Background task" }
        }

        private fun looksLikeQuestionPrompt(statusHint: String, streamedReply: String): Boolean {
            val hint = statusHint.trim()
            if (hint.contains("needs your answer", ignoreCase = true) ||
                hint.contains("waiting for your input", ignoreCase = true) ||
                hint.contains("please clarify", ignoreCase = true)
            ) {
                return true
            }
            val tail = streamedReply.trim().takeLast(140)
            return tail.endsWith("?") && (
                tail.contains("which ", ignoreCase = true) ||
                    tail.contains("would you like", ignoreCase = true) ||
                    tail.contains("please specify", ignoreCase = true) ||
                    tail.contains("should i ", ignoreCase = true)
                )
        }

        private fun extractQuestionLine(streamedReply: String, statusHint: String): String {
            val lastLine = streamedReply.lineSequence()
                .map { it.trim() }
                .lastOrNull { it.isNotBlank() }
                .orEmpty()
            return lastLine.ifBlank { statusHint }.take(72)
        }

        private fun conciseOutcomePhrase(reply: String, logs: List<String>): String {
            val firstLine = reply.lineSequence()
                .map { it.replace(Regex("[*#`_>✓•]+"), "").trim() }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
            if (firstLine.isNotBlank()) {
                return firstLine.take(56)
            }
            val failedSteps = logs.count { it.startsWith("✕") }
            val doneSteps = logs.count { it.startsWith("✓") }
            return when {
                failedSteps > 0 -> "$doneSteps steps done, $failedSteps errors"
                doneSteps > 0 -> "$doneSteps steps completed"
                else -> "completed"
            }
        }
    }
}
