package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CollapseTiming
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
)

/** Top-level transcript entries after work items are folded into their turn group. */
sealed interface TranscriptEntry {
    data class Item(val item: TranscriptItem) : TranscriptEntry
    data class WorkGroup(val group: WorkDetailsGroup) : TranscriptEntry
}

data class WorkDetailsLayout(
    val entries: List<TranscriptEntry>,
    val groups: List<WorkDetailsGroup>,
    val currentTurnIndex: Int,
)

/**
 * Pure turn grouping and group status rules from spec 3.5.2.
 *
 * A new turn starts after each user message; items before the first user
 * message form a leading turn. All thinking/tool items of a turn are emitted
 * as one Work details group at the position of that turn's first work item;
 * every other top-level item keeps its relative order. A turn with no work
 * items has no group.
 */
object WorkDetailsBuilder {
    fun isWorkItem(item: TranscriptItem): Boolean = item.kind == "thinking" || item.kind == "tool"

    fun build(items: List<TranscriptItem>): WorkDetailsLayout {
        var turn = 0
        val turnOf = IntArray(items.size)
        for (index in items.indices) {
            val item = items[index]
            if (item.role == "user" && item.kind == "message") turn += 1
            turnOf[index] = turn
        }
        val currentTurnIndex = turn

        val workByTurn = LinkedHashMap<Int, MutableList<TranscriptItem>>()
        for (index in items.indices) {
            val item = items[index]
            if (isWorkItem(item)) {
                workByTurn.getOrPut(turnOf[index]) { mutableListOf() }.add(item)
            }
        }
        val groupsByTurn = workByTurn.mapValues { (turnIndex, list) ->
            WorkDetailsGroup(key = list.first().id, items = list, turnIndex = turnIndex)
        }

        val entries = ArrayList<TranscriptEntry>(items.size)
        val emittedTurns = HashSet<Int>()
        for (index in items.indices) {
            val item = items[index]
            if (isWorkItem(item)) {
                val itemTurn = turnOf[index]
                if (emittedTurns.add(itemTurn)) {
                    entries.add(TranscriptEntry.WorkGroup(groupsByTurn.getValue(itemTurn)))
                }
            } else {
                entries.add(TranscriptEntry.Item(item))
            }
        }
        return WorkDetailsLayout(
            entries = entries,
            groups = groupsByTurn.values.toList(),
            currentTurnIndex = currentTurnIndex,
        )
    }

    /**
     * Group status: Running while the turn's run is active; a terminal run
     * event maps finished → Completed, error → Failed, stopped → Stopped.
     * Without an observed run: Running if any member is streaming/running, else
     * Failed if any member's item status is failed, else Stopped if any member's
     * item status is stopped, else Completed. A tool row whose own output status
     * is Error does not fail the group by itself.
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
