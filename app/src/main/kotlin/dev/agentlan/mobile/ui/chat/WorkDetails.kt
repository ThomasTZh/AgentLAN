package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.TranscriptItem

/** Header status of one Work details group (spec 3.5.2). */
enum class WorkDetailsGroupStatus(val label: String) {
    RUNNING("Running"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    STOPPED("Stopped"),
}

/** One assistant turn's thinking/tool items in original order; key is the first work item's id. */
data class WorkDetailsGroup(
    val key: String,
    val items: List<TranscriptItem>,
    val turnIndex: Int,
    /**
     * User message that starts this turn; null for a leading turn before any
     * user message. Its optional `turn` block carries real host turn timing.
     */
    val userItem: TranscriptItem? = null,
    /**
     * True for the last split work group of its assistant turn in item order;
     * only this group shows the turn's `Completed in <duration>` (earlier
     * split groups show plain `Completed`).
     */
    val isLastGroupInTurn: Boolean = true,
)

/** Top-level transcript entries after adjacent work items are folded into groups. */
sealed interface TranscriptEntry {
    data class Item(
        val item: TranscriptItem,
        /** For a visible assistant reply: nearest adjacent Work group in its exchange. */
        val foldOwnerGroupKey: String? = null,
        /** True for a visible assistant reply that is not the exchange's final answer. */
        val isTemporaryReply: Boolean = false,
        /** Exchange this top-level item belongs to (run span or turn fallback). */
        val exchangeKey: String? = null,
    ) : TranscriptEntry
    data class WorkGroup(val group: WorkDetailsGroup) : TranscriptEntry
}

/**
 * Contiguous run/turn span used for final-answer, temporary-reply and folding
 * decisions (v1.6.1 section 4.1/4.4). Items sharing a non-blank runId form the
 * span; items without a runId fall back to their assistant-turn span.
 */
data class WorkExchange(
    val key: String,
    val runId: String? = null,
    val firstItemIndex: Int = 0,
    val lastItemIndex: Int = -1,
    /** A user message appears after process evidence in this exchange. */
    val interleavedInput: Boolean = false,
    /** Work group keys in this exchange, in chronological order. */
    val groupKeys: List<String> = emptyList(),
    /** Last visible assistant reply when settled and no work item follows it. */
    val finalAnswerId: String? = null,
    /** Visible assistant replies other than [finalAnswerId]. */
    val temporaryReplyIds: List<String> = emptyList(),
    val visibleReplyIds: List<String> = emptyList(),
    val workAfterLastReply: Boolean = false,
    val lastTurnIndex: Int = 0,
    val hasRunningMarker: Boolean = false,
    val hasStoppedOrFailedMarker: Boolean = false,
)

data class WorkDetailsLayout(
    val entries: List<TranscriptEntry>,
    val groups: List<WorkDetailsGroup>,
    val currentTurnIndex: Int,
    val exchanges: List<WorkExchange> = emptyList(),
    val exchangeByKey: Map<String, WorkExchange> = emptyMap(),
)

/**
 * Pure turn grouping and group status rules from spec 3.5.2.
 *
 * A new turn starts after each user message; items before the first user
 * message form a leading turn. A new turn also starts when the host run id
 * changes: DSH Agent Teams wakes the captain/main session with an agent
 * message (normalized to a top-level `agentUpdate` notice, not a user
 * message), so several host runs can occur between two human prompts. Without
 * the run boundary those runs' thinking/tool items would all be folded into
 * the previous human turn's group, far away from the update rows and answers
 * they belong to. Run boundaries keep one Work details group per assistant
 * turn/run; a run-woken turn has no [WorkDetailsGroup.userItem] timing owner.
 * All thinking/tool items of a turn are emitted as one Work details group at
 * the position of that turn's first work item; every other top-level item
 * keeps its relative order. A turn with no work items has no group.
 */
object WorkDetailsBuilder {
    /**
     * A complete plan presented by a plan-mode tool is its own transcript row,
     * not folded work: it stays at its position and renders as Markdown.
     * Partial/unrecognized plan-tool items keep the existing tool row.
     */
    fun isWorkItem(item: TranscriptItem): Boolean =
        item.kind == "thinking" || (item.kind == "tool" && PlanMarkdown.planOf(item) == null)

    /** Any thinking/tool item, including a complete plan row, is process evidence. */
    private fun isWorkEvidence(item: TranscriptItem): Boolean =
        item.kind == "thinking" || item.kind == "tool"

    /** Non-blank assistant text or an attachment-bearing assistant message. */
    private fun isVisibleAssistantReply(item: TranscriptItem): Boolean =
        item.role == "assistant" &&
            item.kind == "message" &&
            (item.text.isNotBlank() || item.attachments.isNotEmpty())

    private fun isSettledReply(item: TranscriptItem): Boolean =
        item.status != "streaming" && item.status != "running"

    private data class GroupBuilder(
        val key: String,
        val turnIndex: Int,
        val firstIndex: Int,
        val items: MutableList<TranscriptItem> = mutableListOf(),
    )

    private data class ExchangeBuilder(
        val key: String,
        val runId: String?,
        val indices: MutableList<Int> = mutableListOf(),
        val turnIndices: MutableSet<Int> = mutableSetOf(),
    )

    fun build(items: List<TranscriptItem>): WorkDetailsLayout {
        var turn = 0
        val turnOf = IntArray(items.size)
        val userOfTurn = HashMap<Int, TranscriptItem>()
        var currentRunId: String? = null
        for (index in items.indices) {
            val item = items[index]
            if (item.role == "user" && item.kind == "message") {
                turn += 1
                // The prompt opens a new turn; the first host item carrying a
                // run id binds this turn's run (the prompt's own run id may be
                // absent or differ from the assistant run on some hosts).
                currentRunId = null
                userOfTurn[turn] = item
            } else {
                val runId = item.runId?.takeIf { it.isNotBlank() }
                if (runId != null) {
                    if (currentRunId == null) {
                        currentRunId = runId
                    } else if (runId != currentRunId) {
                        // A new host run without a human prompt: an Agent Teams
                        // woken turn gets its own group and ordering position.
                        turn += 1
                        currentRunId = runId
                    }
                }
            }
            turnOf[index] = turn
        }
        val currentTurnIndex = turn

        // Run id observed in each assistant turn (for items that omit runId).
        val runIdOfTurn = HashMap<Int, String>()
        for (index in items.indices) {
            val runId = items[index].runId?.takeIf { it.isNotBlank() } ?: continue
            runIdOfTurn.putIfAbsent(turnOf[index], runId)
        }
        fun effectiveRunIdOf(index: Int): String? =
            items[index].runId?.takeIf { it.isNotBlank() } ?: runIdOfTurn[turnOf[index]]

        // Exchanges: contiguous spans sharing a non-blank runId, else assistant-turn span.
        val exchangeBuilders = mutableListOf<ExchangeBuilder>()
        val exchangeKeyOfIndex = arrayOfNulls<String>(items.size)
        for (index in items.indices) {
            val runId = effectiveRunIdOf(index)
            val key = if (runId != null) "run:$runId" else "turn:${turnOf[index]}"
            val latest = exchangeBuilders.lastOrNull()
            if (latest != null && latest.key == key) {
                latest.indices.add(index)
                latest.turnIndices.add(turnOf[index])
            } else {
                exchangeBuilders.add(
                    ExchangeBuilder(key = key, runId = runId).apply {
                        indices.add(index)
                        turnIndices.add(turnOf[index])
                    },
                )
            }
            exchangeKeyOfIndex[index] = key
        }

        // Split groups: maximal adjacent runs of work items within one assistant turn.
        val groupBuilders = mutableListOf<GroupBuilder>()
        val groupKeyOfIndex = arrayOfNulls<String>(items.size)
        var currentGroup: GroupBuilder? = null
        for (index in items.indices) {
            val item = items[index]
            if (!isWorkItem(item)) {
                currentGroup = null
                continue
            }
            val itemTurn = turnOf[index]
            var group = currentGroup
            if (group == null || group.turnIndex != itemTurn) {
                group = GroupBuilder(key = item.id, turnIndex = itemTurn, firstIndex = index)
                groupBuilders.add(group)
                currentGroup = group
            }
            group.items.add(item)
            groupKeyOfIndex[index] = group.key
        }

        val lastGroupOfTurn = HashMap<Int, String>()
        for (builder in groupBuilders) lastGroupOfTurn[builder.turnIndex] = builder.key
        val groups = groupBuilders.map { builder ->
            WorkDetailsGroup(
                key = builder.key,
                items = builder.items.toList(),
                turnIndex = builder.turnIndex,
                userItem = userOfTurn[builder.turnIndex],
                isLastGroupInTurn = lastGroupOfTurn[builder.turnIndex] == builder.key,
            )
        }
        val groupByKey = groups.associateBy { it.key }
        val firstIndexByGroup = groupBuilders.associate { it.key to it.firstIndex }

        // Exchange metadata: evidence, interleaving input, visible replies and final answer.
        val ownerByReplyIndex = HashMap<Int, String?>()
        val exchanges = exchangeBuilders.map { builder ->
            var sawEvidence = false
            var interleaved = false
            var hasRunningMarker = false
            var hasStoppedOrFailed = false
            val groupKeys = mutableListOf<String>()
            val visibleReplyIndices = mutableListOf<Int>()
            for (index in builder.indices) {
                val item = items[index]
                if (item.status == "streaming" || item.status == "running" ||
                    (item.kind == "tool" && item.tool?.status == "running")
                ) {
                    hasRunningMarker = true
                }
                if (item.status == "failed" || item.status == "stopped" ||
                    (item.role == "user" && item.kind == "message" &&
                        (item.turn?.status == "stopped" || item.turn?.status == "error"))
                ) {
                    hasStoppedOrFailed = true
                }
                if (item.role == "user" && item.kind == "message" && item.turn?.status == "running") {
                    hasRunningMarker = true
                }
                if (isWorkEvidence(item) || isVisibleAssistantReply(item)) sawEvidence = true
                if (item.role == "user" && item.kind == "message" && sawEvidence) interleaved = true
                val key = groupKeyOfIndex[index]
                if (key != null && groupKeys.lastOrNull() != key) groupKeys.add(key)
                if (isVisibleAssistantReply(item)) visibleReplyIndices.add(index)
            }
            val exchangeGroupKeys = groupKeys.filter { it in groupByKey }
            val lastReplyIndex = visibleReplyIndices.lastOrNull()
            val workAfterLastReply = if (lastReplyIndex == null) {
                false
            } else {
                builder.indices.any { index -> index > lastReplyIndex && isWorkEvidence(items[index]) }
            }
            val finalAnswerId: String? = lastReplyIndex?.let { index ->
                val reply = items[index]
                if (isSettledReply(reply) && !workAfterLastReply) reply.id else null
            }
            val visibleReplyIds = visibleReplyIndices.map { items[it].id }
            val temporaryReplyIds = visibleReplyIds.filter { it != finalAnswerId }
            for (replyIndex in visibleReplyIndices) {
                val preceding = exchangeGroupKeys.lastOrNull { key ->
                    (firstIndexByGroup[key] ?: Int.MAX_VALUE) < replyIndex
                }
                val owner = preceding ?: exchangeGroupKeys.firstOrNull { key ->
                    (firstIndexByGroup[key] ?: -1) > replyIndex
                }
                ownerByReplyIndex[replyIndex] = owner
            }
            WorkExchange(
                key = builder.key,
                runId = builder.runId,
                firstItemIndex = builder.indices.firstOrNull() ?: 0,
                lastItemIndex = builder.indices.lastOrNull() ?: -1,
                interleavedInput = interleaved,
                groupKeys = exchangeGroupKeys,
                finalAnswerId = finalAnswerId,
                temporaryReplyIds = temporaryReplyIds,
                visibleReplyIds = visibleReplyIds,
                workAfterLastReply = workAfterLastReply,
                lastTurnIndex = builder.turnIndices.maxOrNull() ?: 0,
                hasRunningMarker = hasRunningMarker,
                hasStoppedOrFailedMarker = hasStoppedOrFailed,
            )
        }

        val exchangeByKey = exchanges.associateBy { it.key }
        val entries = ArrayList<TranscriptEntry>(items.size)
        val emittedGroups = HashSet<String>()
        for (index in items.indices) {
            val item = items[index]
            val groupKey = groupKeyOfIndex[index]
            if (groupKey != null) {
                if (emittedGroups.add(groupKey)) {
                    entries.add(TranscriptEntry.WorkGroup(groupByKey.getValue(groupKey)))
                }
            } else {
                val visibleReply = isVisibleAssistantReply(item)
                val exchange = exchangeKeyOfIndex[index]?.let { exchangeByKey[it] }
                entries.add(
                    TranscriptEntry.Item(
                        item = item,
                        foldOwnerGroupKey = if (visibleReply) ownerByReplyIndex[index] else null,
                        isTemporaryReply = visibleReply && exchange?.finalAnswerId != item.id,
                        exchangeKey = exchangeKeyOfIndex[index],
                    ),
                )
            }
        }
        return WorkDetailsLayout(
            entries = entries,
            groups = groups,
            currentTurnIndex = currentTurnIndex,
            exchanges = exchanges,
            exchangeByKey = exchangeByKey,
        )
    }

    /**
     * Group status: Running while the turn's run is active; a terminal run
     * event maps finished → Completed, error → Failed, stopped → Stopped.
     * Without an observed run, the starting user item's `turn.status` is the
     * host's authoritative turn status for history/reconnect (running, finished,
     * stopped, error). Without either, members decide: Running if any member is
     * streaming/running, else Failed if any member's item status is failed, else
     * Stopped if any member's item status is stopped, else Completed. A tool row
     * whose own output status is Error does not fail the group by itself.
     */
    fun groupStatus(
        group: WorkDetailsGroup,
        activeRun: ActiveRun?,
        runOutcomes: Map<String, String>,
        isCurrentTurn: Boolean,
    ): WorkDetailsGroupStatus {
        val runIds = group.items.mapNotNull { it.runId?.takeIf(String::isNotBlank) }.distinct()
        if (activeRun != null) {
            if (runIds.contains(activeRun.runId)) return WorkDetailsGroupStatus.RUNNING
            // Opened while a run is active: snapshot items may not carry a runId
            // for the active turn, so treat the current turn's group as running.
            if (runIds.isEmpty() && isCurrentTurn) return WorkDetailsGroupStatus.RUNNING
        }
        if (runIds.isNotEmpty()) {
            val outcome = runIds.firstNotNullOfOrNull { runOutcomes[it] }
            if (outcome != null) {
                return when (outcome) {
                    "finished" -> WorkDetailsGroupStatus.COMPLETED
                    "error" -> WorkDetailsGroupStatus.FAILED
                    "stopped" -> WorkDetailsGroupStatus.STOPPED
                    else -> historyStatus(group)
                }
            }
        }
        when (group.userItem?.turn?.status) {
            "running" -> return WorkDetailsGroupStatus.RUNNING
            "finished" -> return WorkDetailsGroupStatus.COMPLETED
            "stopped" -> return WorkDetailsGroupStatus.STOPPED
            "error" -> return WorkDetailsGroupStatus.FAILED
        }
        return historyStatus(group)
    }

    private fun historyStatus(group: WorkDetailsGroup): WorkDetailsGroupStatus {
        if (group.items.any { isRunningMember(it) }) return WorkDetailsGroupStatus.RUNNING
        if (group.items.any { it.status == "failed" }) return WorkDetailsGroupStatus.FAILED
        if (group.items.any { it.status == "stopped" }) return WorkDetailsGroupStatus.STOPPED
        return WorkDetailsGroupStatus.COMPLETED
    }

    fun isRunningMember(item: TranscriptItem): Boolean =
        item.status == "streaming" ||
            item.status == "running" ||
            (item.kind == "tool" && item.tool?.status == "running")
}

/**
 * Pure fold plan for "Replies After Collapse" (v1.6.1 section 4.4).
 *
 * A temporary assistant reply is hidden only when its exchange is eligible
 * (Final answer only, not Verbose, finished normally, not running, no
 * interleaved user input, the collapse-timing gate arrived) and its owning
 * Work details group is collapsed. The reply stays at its chronological
 * top-level position and is revealed by expanding the owning group; it never
 * becomes a group member. Exchanges without a Work details group never hide
 * replies.
 */
object WorkDetailsFold {
    data class Plan(
        val finalAnswerIds: Set<String> = emptySet(),
        val temporaryReplyIds: Set<String> = emptySet(),
        val eligibleExchangeKeys: Set<String> = emptySet(),
        /** Entry keys (item ids) of temporary replies omitted from the transcript. */
        val hiddenEntryKeys: Set<String> = emptySet(),
    )

    fun plan(
        layout: WorkDetailsLayout,
        foldedReplies: FoldedReplies,
        mode: WorkDetailsMode,
        timing: CollapseTiming,
        activeRun: ActiveRun?,
        runOutcomes: Map<String, String>,
        expandedGroupKeys: Set<String>,
    ): Plan {
        val entries = layout.entries.filterIsInstance<TranscriptEntry.Item>()
        val latestExchangeKey = layout.exchanges.lastOrNull()?.key
        val finalAnswerIds = mutableSetOf<String>()
        val temporaryReplyIds = mutableSetOf<String>()
        val eligibleExchangeKeys = mutableSetOf<String>()
        val hiddenEntryKeys = mutableSetOf<String>()
        val allowFold = foldedReplies == FoldedReplies.FINAL && mode != WorkDetailsMode.VERBOSE

        for (exchange in layout.exchanges) {
            val running = exchangeHasRunningMarker(exchange, layout, activeRun)
            if (running) {
                // While running the final answer is not fixed; no reply is hidden.
                exchange.visibleReplyIds.forEach { temporaryReplyIds.add(it) }
                continue
            }
            exchange.finalAnswerId?.let { finalAnswerIds.add(it) }
            exchange.temporaryReplyIds.forEach { temporaryReplyIds.add(it) }
            if (!allowFold) continue
            if (exchange.interleavedInput) continue
            if (!exchangeFinishedNormally(exchange, layout, activeRun, runOutcomes)) continue
            if (timing == CollapseTiming.ON_NEXT_MESSAGE && exchange.key == latestExchangeKey) continue
            val ownedTemporary = entries.any { entry ->
                entry.exchangeKey == exchange.key &&
                    entry.isTemporaryReply &&
                    entry.foldOwnerGroupKey != null
            }
            if (!ownedTemporary) continue
            eligibleExchangeKeys.add(exchange.key)
            for (entry in entries) {
                if (entry.exchangeKey != exchange.key) continue
                if (!entry.isTemporaryReply) continue
                val owner = entry.foldOwnerGroupKey ?: continue
                if (owner !in expandedGroupKeys) hiddenEntryKeys.add(entry.item.id)
            }
        }
        return Plan(
            finalAnswerIds = finalAnswerIds,
            temporaryReplyIds = temporaryReplyIds,
            eligibleExchangeKeys = eligibleExchangeKeys,
            hiddenEntryKeys = hiddenEntryKeys,
        )
    }

    private fun exchangeHasRunningMarker(
        exchange: WorkExchange,
        layout: WorkDetailsLayout,
        activeRun: ActiveRun?,
    ): Boolean {
        if (exchange.hasRunningMarker) return true
        if (activeRun == null) return false
        if (exchange.runId != null && exchange.runId == activeRun.runId) return true
        // A run-id-less leading/current exchange is active while the current
        // turn still matches and no other exchange carries the active run.
        if (
            exchange.runId == null &&
            exchange.lastTurnIndex == layout.currentTurnIndex &&
            layout.exchanges.none { it.runId == activeRun.runId }
        ) {
            return true
        }
        return false
    }

    private fun exchangeFinishedNormally(
        exchange: WorkExchange,
        layout: WorkDetailsLayout,
        activeRun: ActiveRun?,
        runOutcomes: Map<String, String>,
    ): Boolean {
        if (exchangeHasRunningMarker(exchange, layout, activeRun)) return false
        val outcome = exchange.runId?.let { runOutcomes[it] }
        if (outcome != null) return outcome == "finished"
        return !exchange.hasStoppedOrFailedMarker
    }
}

/**
 * DSH-style Work details header text (host-protocol section 8.7):
 * - running: the live activity title derived from the group's current items
 *   (latest running tool category, else "Analyzing the request");
 * - completed: `Completed in <duration>` when the turn is finished and both
 *   real host timestamps exist, else `Completed` with no duration;
 * - stopped/error: `Stopped` / `Failed` with no duration.
 *
 * Timing prefers the starting user item's `turn` block (history/reconnect and
 * the exact live turn start) and uses the exact live `run` timing for the
 * terminal end and as the start fallback. Missing data never produces a
 * fabricated duration.
 */
object WorkDetailsHeader {
    /** Header colour role: only the live activity uses Accent; settled headers stay neutral. */
    enum class Tone { ACTIVE, NEUTRAL }

    fun tone(status: WorkDetailsGroupStatus): Tone =
        if (status == WorkDetailsGroupStatus.RUNNING) Tone.ACTIVE else Tone.NEUTRAL

    const val ANALYZING = "Analyzing the request"
    const val RUNNING_COMMANDS = "Running commands"
    const val READING_FILES = "Reading files"
    const val READING_IMAGES = "Reading images"
    const val WRITING_FILES = "Writing files"
    const val EDITING_FILES = "Editing files"
    const val SEARCHING_CODE = "Searching code"
    const val RUNNING_CODE = "Running code"
    const val SEARCHING_WEB = "Searching the web"
    const val VISITING_PAGES = "Visiting web pages"
    const val COORDINATING_SUBAGENTS = "Coordinating subagents"
    const val UPDATING_PLAN = "Updating the plan"
    const val WAITING_ACTION = "Waiting for your action"
    const val CALLING_TOOLS = "Calling tools"

    fun headerText(
        group: WorkDetailsGroup,
        status: WorkDetailsGroupStatus,
        runOutcomes: Map<String, String>,
        runTimings: Map<String, RunTiming>,
    ): String = when (status) {
        WorkDetailsGroupStatus.RUNNING -> activityTitle(group)
        WorkDetailsGroupStatus.COMPLETED -> completedText(group, runOutcomes, runTimings)
        WorkDetailsGroupStatus.STOPPED -> "Stopped"
        WorkDetailsGroupStatus.FAILED -> "Failed"
    }

    /** Live activity title: latest running tool's category, else analyzing the request. */
    fun activityTitle(group: WorkDetailsGroup): String {
        val runningTool = group.items.lastOrNull { item ->
            item.kind == "tool" && (
                item.tool?.status == "running" ||
                    item.status == "running" ||
                    item.status == "streaming"
                )
        } ?: return ANALYZING
        return toolActivityTitle(runningTool.tool?.name)
    }

    /** DSH tool-name to activity category mapping (host-protocol section 8.7). */
    fun toolActivityTitle(name: String?): String {
        val tool = name?.trim()?.lowercase().orEmpty()
        return when {
            tool.isEmpty() -> CALLING_TOOLS
            tool == "bash" || tool == "pwsh" || tool == "exec_command" ||
                tool == "write_stdin" || tool.startsWith("terminal_") ||
                tool.startsWith("job_") || tool.startsWith("user_terminal_") -> RUNNING_COMMANDS
            tool == "read" -> READING_FILES
            tool == "read_image" || tool == "view_image" -> READING_IMAGES
            tool == "write" -> WRITING_FILES
            tool == "edit" || tool == "apply_patch" -> EDITING_FILES
            tool == "grep" || tool == "glob" || tool.endsWith("_inspect") -> SEARCHING_CODE
            tool == "run_code" -> RUNNING_CODE
            tool == "web_search" -> SEARCHING_WEB
            tool == "web_fetch" -> VISITING_PAGES
            tool.startsWith("subagent") || tool.startsWith("team_task_") ||
                tool == "list_agents" || tool == "send_message" ||
                tool == "wait_agent" || tool == "interrupt_agent" ||
                tool == "session_send_message" || tool == "list_subagent_models" -> COORDINATING_SUBAGENTS
            tool == "todo_write" || tool == "create_goal" ||
                tool == "update_goal" || tool == "get_goal" -> UPDATING_PLAN
            tool == "ask_user_question" || tool == "request_user_input" -> WAITING_ACTION
            else -> CALLING_TOOLS
        }
    }

    /**
     * `Completed in <duration>` only for a finished turn with both real host
     * timestamps. A live terminal `finished` run supplies the end and start
     * fallback; the user item's `turn` block supplies/replaces them for history
     * and reconnect. Without both boundaries the neutral `Completed` shows.
     */
    private fun completedText(
        group: WorkDetailsGroup,
        runOutcomes: Map<String, String>,
        runTimings: Map<String, RunTiming>,
    ): String {
        // Only the final split group of a turn owns the turn duration; earlier
        // split groups show plain "Completed".
        if (!group.isLastGroupInTurn) return "Completed"
        val turn = group.userItem?.turn
        val runIds = group.items.mapNotNull { it.runId?.takeIf(String::isNotBlank) }.distinct()
        val finishedRunId = runIds.firstOrNull { runOutcomes[it] == "finished" }
        val liveFinished = finishedRunId != null
        val finishedStatus = when (turn?.status) {
            "stopped", "error" -> false
            "finished" -> true
            "running" -> liveFinished
            null -> true
            else -> liveFinished
        }
        if (!finishedStatus) return "Completed"
        val liveTiming = finishedRunId?.let { runTimings[it] }
            ?: runIds.firstNotNullOfOrNull { runId -> runOutcomes[runId]?.let { runTimings[runId] } }
        val startedAt = turn?.startedAt ?: liveTiming?.startedAt
        val endedAt = turn?.endedAt ?: liveTiming?.endedAt
        if (startedAt == null || endedAt == null) return "Completed"
        val elapsedMs = maxOf(MIN_DURATION_MS, endedAt - startedAt)
        return "Completed in ${formatDuration(elapsedMs)}"
    }

    /** DSH TurnProcessNodeView duration rule: max(1000, end-start), seconds always. */
    fun formatDuration(elapsedMs: Long): String {
        val total = maxOf(0L, elapsedMs / 1000L)
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        val parts = mutableListOf<String>()
        if (hours > 0L) parts.add("$hours ${if (hours == 1L) "hour" else "hours"}")
        if (hours > 0L || minutes > 0L) parts.add("$minutes ${if (minutes == 1L) "minute" else "minutes"}")
        parts.add("$seconds ${if (seconds == 1L) "second" else "seconds"}")
        return parts.joinToString(" ")
    }

    private const val MIN_DURATION_MS = 1000L
}

/**
 * View-lifetime UI state for the Work details groups and member rows (spec
 * 3.5.6). Group and member manual toggles live here; automatic collapse is
 * driven by [WorkDetailsStateMachine.reduce] from the chat state.
 */
data class WorkDetailsUiState(
    val groupOverrides: Map<String, Boolean> = emptyMap(),
    val memberOverrides: Map<String, Map<String, Boolean>> = emptyMap(),
    /** Groups kept open after completion under On next message until the next prompt. */
    val retainedOpen: Set<String> = emptySet(),
    /** Groups that were Running at the last reduction (used to keep state on completion). */
    val runningGroupKeys: Set<String> = emptySet(),
    val handledRunOutcomes: Set<String> = emptySet(),
    val handledPromptSubmitCount: Int = 0,
    val lastMode: WorkDetailsMode? = null,
)

/**
 * Deterministic work-details state machine (spec 3.5.6):
 * - the group is the auto-collapse unit;
 * - On completion collapses the turn group at the terminal event;
 * - On next message keeps the current state at completion and collapses all
 *   earlier groups when the next prompt is accepted;
 * - Verbose never auto-collapses and has no group override effect;
 * - changing Work details re-evaluates groups without a manual override and
 *   clears next-message keep-open retention;
 * - changing When to Collapse does not replay past events;
 * - member-row toggles reset whenever the group collapses (non-Verbose); in
 *   Verbose they persist.
 */
object WorkDetailsStateMachine {

    fun reduce(
        state: WorkDetailsUiState,
        layout: WorkDetailsLayout,
        mode: WorkDetailsMode,
        timing: CollapseTiming,
        activeRun: ActiveRun?,
        runOutcomes: Map<String, String>,
        promptSubmitCount: Int,
    ): WorkDetailsUiState {
        var next = state
        if (next.lastMode != null && next.lastMode != mode) {
            val oldMode = next.lastMode
            if (mode == WorkDetailsMode.VERBOSE && oldMode != WorkDetailsMode.VERBOSE) {
                // Rows already rendered in an expanded group keep their current
                // expanded/collapsed state when entering Verbose. Non-Verbose
                // rows without an explicit override were collapsed by default,
                // so pin those rendered rows collapsed. Rows in collapsed groups
                // (not rendered) stay unpinned and first appear expanded.
                val expandedBefore = layout.groups.filter { group ->
                    val isCurrent = group.turnIndex == layout.currentTurnIndex
                    val status = WorkDetailsBuilder.groupStatus(group, activeRun, runOutcomes, isCurrent)
                    isGroupExpanded(next, group.key, status, oldMode)
                }
                if (expandedBefore.isNotEmpty()) {
                    val merged = next.memberOverrides.toMutableMap()
                    for (group in expandedBefore) {
                        val overrides = merged[group.key].orEmpty().toMutableMap()
                        var changed = false
                        for (item in group.items) {
                            if (!overrides.containsKey(item.id)) {
                                overrides[item.id] = false
                                changed = true
                            }
                        }
                        if (changed) merged[group.key] = overrides
                    }
                    next = next.copy(memberOverrides = merged)
                }
            }
            next = next.copy(retainedOpen = emptySet())
        }
        next = next.copy(lastMode = mode)

        val newOutcomeIds = runOutcomes.keys.filter { it !in next.handledRunOutcomes }
        if (newOutcomeIds.isNotEmpty()) {
            val newIds = newOutcomeIds.toSet()
            if (mode != WorkDetailsMode.VERBOSE) {
                val affected = layout.groups.filter { group -> group.items.any { it.runId in newIds } }
                val priorOutcomes = runOutcomes - newIds
                when (timing) {
                    CollapseTiming.ON_COMPLETION -> {
                        for (group in affected) {
                            next = next.copy(
                                groupOverrides = next.groupOverrides - group.key,
                                memberOverrides = next.memberOverrides - group.key,
                                retainedOpen = next.retainedOpen - group.key,
                            )
                        }
                    }

                    CollapseTiming.ON_NEXT_MESSAGE -> {
                        for (group in affected) {
                            val isCurrent = group.turnIndex == layout.currentTurnIndex
                            val priorStatus = WorkDetailsBuilder.groupStatus(group, activeRun, priorOutcomes, isCurrent)
                            val wasRunning = group.key in state.runningGroupKeys ||
                                priorStatus == WorkDetailsGroupStatus.RUNNING
                            val effectivePriorStatus = if (wasRunning) {
                                WorkDetailsGroupStatus.RUNNING
                            } else {
                                priorStatus
                            }
                            val wasExpanded = isGroupExpanded(state, group.key, effectivePriorStatus, mode)
                            if (wasExpanded && state.groupOverrides[group.key] == null) {
                                next = next.copy(retainedOpen = next.retainedOpen + group.key)
                            }
                        }
                    }
                }
            }
            next = next.copy(handledRunOutcomes = next.handledRunOutcomes + newIds)
        }

        if (promptSubmitCount > next.handledPromptSubmitCount) {
            next = next.copy(handledPromptSubmitCount = promptSubmitCount)
            if (mode != WorkDetailsMode.VERBOSE) {
                next = next.copy(retainedOpen = emptySet())
                if (timing == CollapseTiming.ON_NEXT_MESSAGE) {
                    next = next.copy(
                        groupOverrides = emptyMap(),
                        memberOverrides = emptyMap(),
                    )
                }
            }
        }

        val runningNow = layout.groups
            .filter { group ->
                val isCurrent = group.turnIndex == layout.currentTurnIndex
                WorkDetailsBuilder.groupStatus(group, activeRun, runOutcomes, isCurrent) == WorkDetailsGroupStatus.RUNNING
            }
            .map { it.key }
            .toSet()
        next = next.copy(runningGroupKeys = runningNow)
        return next
    }

    fun isGroupExpanded(
        state: WorkDetailsUiState,
        key: String,
        status: WorkDetailsGroupStatus,
        mode: WorkDetailsMode,
    ): Boolean {
        if (mode == WorkDetailsMode.VERBOSE) return true
        state.groupOverrides[key]?.let { return it }
        return when (status) {
            WorkDetailsGroupStatus.RUNNING -> mode != WorkDetailsMode.COMPACT
            else -> key in state.retainedOpen
        }
    }

    fun isMemberExpanded(
        state: WorkDetailsUiState,
        groupKey: String,
        memberId: String,
        mode: WorkDetailsMode,
    ): Boolean = state.memberOverrides[groupKey]?.get(memberId) ?: (mode == WorkDetailsMode.VERBOSE)

    /** Manual group toggle; not available in Verbose. Collapsing resets member rows. */
    fun toggleGroup(
        state: WorkDetailsUiState,
        key: String,
        currentlyExpanded: Boolean,
        mode: WorkDetailsMode,
    ): WorkDetailsUiState {
        if (mode == WorkDetailsMode.VERBOSE) return state
        val expanded = !currentlyExpanded
        val next = state.copy(
            groupOverrides = state.groupOverrides + (key to expanded),
            retainedOpen = state.retainedOpen - key,
        )
        return if (!expanded) {
            next.copy(memberOverrides = next.memberOverrides - key)
        } else {
            next
        }
    }

    /** Manual member toggle inside an expanded group; independent per row. */
    fun toggleMember(
        state: WorkDetailsUiState,
        groupKey: String,
        memberId: String,
        currentlyExpanded: Boolean,
        mode: WorkDetailsMode,
    ): WorkDetailsUiState {
        val expanded = !currentlyExpanded
        val members = state.memberOverrides[groupKey].orEmpty() + (memberId to expanded)
        return state.copy(memberOverrides = state.memberOverrides + (groupKey to members))
    }
}
