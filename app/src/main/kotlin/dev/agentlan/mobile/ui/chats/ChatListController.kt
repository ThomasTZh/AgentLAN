package dev.agentlan.mobile.ui.chats

import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.CatalogEvent
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SessionEvent
import dev.agentlan.mobile.proto.SessionSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * State and actions for one connection's chat list. Everything here is
 * testable on the JVM: it talks only to [HostCommands] and [OfflineCache], and
 * every optional behavior is gated by [Capabilities] — never by a harness name.
 *
 * - [refresh] loads `sessions.list` (filter `all`), caches the list together
 *   with the capabilities used for grouping, and reloads local drafts.
 * - [loadCached] restores the last known list, grouping and drafts offline.
 * - [search] runs host `sessions.search` (titles and message text) with a
 *   generation guard so an older response can never replace a newer query.
 * - rename/delete/pin/archive check the matching capability first and return
 *   the host's message unchanged (`Not supported yet: ...` passes through).
 * - [onHostEvent] keeps the list live from `session` updated/deleted events and
 *   from live `run` start/terminal transitions.
 *
 * ## Working state
 *
 * `SessionSummary.running` is only one input for the row's `Working` label: a
 * host summary can lag behind the live run (DSH can attach a summary whose
 * `running` flag is still true to the terminal run event, and a cached list or
 * summary can carry a stale true). The controller keeps a small live-run state
 * machine:
 *
 * - a live `run` `started` event marks the row Working; any terminal event
 *   (finished, stopped or error) always settles it, even when the attached
 *   summary says `running = true`;
 * - history loaded for a chat ([observeHistory]) is authoritative for that
 *   chat's run state (`activeRun != null`), not the summary's `running` flag,
 *   so a settled chat leaves Working on history load and reconnect;
 * - a fresh `sessions.list` ([refresh]) is authoritative for every row except
 *   for a live run transition that arrived while the request was in flight;
 * - a cached list never confirms Working: stale cached `running` flags are
 *   cleared on [loadCached] until a refresh, history load or live run event
 *   confirms the session is active.
 */
class ChatListController(
    private val connectionId: String,
    private val commands: HostCommands,
    private val cache: OfflineCache,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(ChatListState())
    val state: StateFlow<ChatListState> = _state.asStateFlow()

    private var searchGeneration = 0
    private var cachedCapabilities: Capabilities? = null

    /** One live run-state observation; [version] orders it against host requests. */
    private data class ObservedRun(val running: Boolean, val version: Long)

    private var runVersion = 0L
    private val observedRuns = LinkedHashMap<String, ObservedRun>()

    private fun markRunState(sessionId: String, running: Boolean) {
        runVersion += 1
        observedRuns[sessionId] = ObservedRun(running, runVersion)
    }

    /** Applies a live run-state observation to a summary; absent observations keep the host flag. */
    private fun reconcile(summary: SessionSummary): SessionSummary {
        val running = observedRuns[summary.id]?.running ?: summary.running
        return if (summary.running == running) summary else summary.copy(running = running)
    }

    /**
     * Applies host capabilities. While offline or connecting, runtime
     * capabilities can be empty; the capabilities cached with the last list
     * are kept so pinned/archived grouping stays correct offline. When
     * [authoritative] is true (online hello or a connection-wide `catalog`
     * replacement), even an all-false set is adopted because the host sent a
     * complete capability snapshot.
     */
    fun setCapabilities(capabilities: Capabilities, authoritative: Boolean = false) {
        val cached = cachedCapabilities
        val effective = if (!authoritative && capabilities == Capabilities() && cached != null) {
            cached
        } else {
            capabilities
        }
        if (authoritative || effective != Capabilities()) cachedCapabilities = effective
        _state.update { current ->
            current.copy(
                capabilities = effective,
                sections = groupSessions(current.sessions, effective),
            )
        }
    }

    fun setConnection(connection: ChatConnectionUi) {
        _state.update { it.copy(connection = connection) }
    }

    fun postNotice(message: String?) {
        _state.update { it.copy(notice = message) }
    }

    /** Updates the search box; a blank query clears results, typing enters the searching state. */
    fun setQuery(query: String) {
        searchGeneration += 1
        _state.update { current ->
            current.copy(
                query = query,
                search = if (query.isBlank()) SearchState() else SearchState(searching = true),
            )
        }
    }

    /** Fresh session list from the host; only valid while online. */
    suspend fun refresh() {
        if (!_state.value.online) return
        // Single-flight: a refresh already in progress absorbs concurrent
        // triggers (arrow, pull, focus/lifecycle, reconnect) without another
        // network request.
        if (_state.value.refreshing) return
        _state.update {
            it.copy(
                refreshing = true,
                loading = it.sessions.isEmpty(),
                error = null,
            )
        }
        val startedVersion = runVersion
        when (val result = commands.sessionsList(filter = "all")) {
            is HostResult.Ok -> {
                val stamp = now()
                val capabilities = _state.value.capabilities
                val sessions = reconcileHostList(result.value.sessions, startedVersion)
                cache.saveSessionList(connectionId, sessions, capabilities, now = stamp)
                val drafts = cache.loadDrafts(connectionId)
                _state.update { current ->
                    current.copy(
                        sessions = sessions,
                        sections = groupSessions(sessions, current.capabilities),
                        cachedAt = stamp,
                        drafts = drafts,
                        loading = false,
                        refreshing = false,
                        error = null,
                    )
                }
            }

            is HostResult.Err -> _state.update {
                it.copy(loading = false, refreshing = false, error = result.message)
            }
        }
    }

    /**
     * Applies a fresh host list. The host snapshot is authoritative for every
     * row except a session whose live run state changed while the request was
     * in flight (newer than the snapshot) and a session forced settled by a
     * terminal run event. Older local observations are forgotten after a
     * successful refresh so later `session` updates use the host flag again.
     */
    private fun reconcileHostList(
        hostSessions: List<SessionSummary>,
        startedVersion: Long,
        forceSettled: Set<String> = emptySet(),
    ): List<SessionSummary> {
        val listedIds = hostSessions.map { it.id }.toSet()
        val reconciled = hostSessions.map { host ->
            if (host.id in forceSettled) {
                markRunState(host.id, false)
                if (host.running) host.copy(running = false) else host
            } else {
                val observed = observedRuns[host.id]
                if (observed != null && observed.version > startedVersion) {
                    if (host.running == observed.running) host else host.copy(running = observed.running)
                } else {
                    observedRuns.remove(host.id)
                    host
                }
            }
        }
        val iterator = observedRuns.entries.iterator()
        while (iterator.hasNext()) {
            val (id, observed) = iterator.next()
            if (id in listedIds) continue
            if (observed.version <= startedVersion) iterator.remove()
        }
        return reconciled
    }

    /** Offline load: last known list, its cached capabilities and local drafts. */
    suspend fun loadCached() {
        val cached = cache.loadSessionList(connectionId)
        val drafts = cache.loadDrafts(connectionId)
        if (cached?.capabilities != null) cachedCapabilities = cached.capabilities
        _state.update { current ->
            val sessions = if (current.sessions.isEmpty()) {
                // A cached Working flag is unconfirmed: clear stale running on
                // load. A refresh, history load or live run event restores it
                // only when the session is actually active.
                cached?.sessions.orEmpty().map { reconcile(it.copy(running = false)) }
            } else {
                current.sessions
            }
            val cachedCaps = cachedCapabilities
            val effective = if (current.capabilities == Capabilities() && cachedCaps != null) {
                cachedCaps
            } else {
                current.capabilities
            }
            current.copy(
                sessions = sessions,
                sections = groupSessions(sessions, effective),
                capabilities = effective,
                cachedAt = current.cachedAt ?: cached?.savedAt,
                drafts = drafts,
                loading = false,
            )
        }
    }

    suspend fun loadDrafts() {
        _state.update { it.copy(drafts = cache.loadDrafts(connectionId)) }
    }

    /**
     * Searches chat titles and message text through the host. Results are only
     * applied when this call is still the newest query.
     */
    suspend fun search(query: String) {
        val trimmed = query.trim()
        val generation = ++searchGeneration
        if (trimmed.isEmpty()) {
            _state.update { it.copy(search = SearchState()) }
            return
        }
        if (!_state.value.capabilities.search) {
            _state.update {
                it.copy(
                    search = SearchState(
                        performed = true,
                        error = "Not supported yet: searching chats.",
                    ),
                )
            }
            return
        }
        _state.update { it.copy(search = SearchState(searching = true)) }
        when (val result = commands.sessionsSearch(trimmed)) {
            is HostResult.Ok -> if (generation == searchGeneration) {
                _state.update {
                    it.copy(
                        search = SearchState(
                            results = result.value.results,
                            performed = true,
                            searching = false,
                        ),
                    )
                }
            }

            is HostResult.Err -> if (generation == searchGeneration) {
                _state.update {
                    it.copy(
                        search = SearchState(
                            performed = true,
                            searching = false,
                            error = result.message,
                        ),
                    )
                }
            }
        }
    }

    /** Renames a chat. Returns null on success or a user-facing message. */
    suspend fun rename(sessionId: String, newTitle: String): String? {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return "Enter a name for this chat."
        if (trimmed.length > 512) return "Use at most 512 characters."
        if (!_state.value.capabilities.rename) return "Not supported yet: renaming chats."
        return when (val result = commands.sessionsRename(sessionId, trimmed)) {
            is HostResult.Ok -> {
                upsertSession(result.value)
                null
            }

            is HostResult.Err -> result.message
        }
    }

    /** Deletes a chat and its cached transcript/draft. Returns null on success or a message. */
    suspend fun delete(sessionId: String): String? {
        if (!_state.value.capabilities.delete) return "Not supported yet: deleting chats."
        return when (val result = commands.sessionsDelete(sessionId)) {
            is HostResult.Err -> result.message
            is HostResult.Ok -> {
                observedRuns.remove(sessionId)
                cache.deleteTranscript(connectionId, sessionId)
                cache.clearDraft(connectionId, sessionId)
                val stamp = now()
                var removed: List<SessionSummary> = emptyList()
                _state.update { current ->
                    val sessions = current.sessions.filterNot { it.id == sessionId }
                    removed = sessions
                    current.copy(
                        sessions = sessions,
                        sections = groupSessions(sessions, current.capabilities),
                        cachedAt = stamp,
                        drafts = current.drafts - sessionId,
                        search = current.search.copy(
                            results = current.search.results.filterNot { it.session.id == sessionId },
                        ),
                    )
                }
                cache.saveSessionList(connectionId, removed, _state.value.capabilities, now = stamp)
                null
            }
        }
    }

    suspend fun setPinned(sessionId: String, pinned: Boolean): String? {
        if (!_state.value.capabilities.pin) return "Not supported yet: pinning chats."
        return when (val result = commands.sessionsPin(sessionId, pinned)) {
            is HostResult.Ok -> {
                upsertSession(result.value)
                null
            }

            is HostResult.Err -> result.message
        }
    }

    suspend fun setArchived(sessionId: String, archived: Boolean): String? {
        if (!_state.value.capabilities.archive) return "Not supported yet: archiving chats."
        return when (val result = commands.sessionsArchive(sessionId, archived)) {
            is HostResult.Ok -> {
                upsertSession(result.value)
                null
            }

            is HostResult.Err -> result.message
        }
    }

    /** Adds a chat created from the workspace picker to the top of the list. */
    suspend fun onSessionCreated(session: SessionSummary) {
        upsertSession(session)
    }

    /**
     * Live list updates from the host: `session` updated replaces (or adds) the
     * summary, `session` deleted removes it and drops its cached transcript and
     * draft. Live `run` events drive the row's Working state: `started` marks
     * it active and a terminal event always settles it, even when a host
     * attaches a stale `running = true` summary to the terminal event.
     */
    suspend fun onHostEvent(event: HostEvent) {
        when (event) {
            is SessionEvent -> when (event.action) {
                "updated" -> event.summary?.let { upsertSession(it) }
                "deleted" -> removeSession(event.sessionId)
            }

            is RunEvent -> when {
                event.status == "started" -> onRunStarted(event)
                event.isTerminal -> onTerminalRun(event)
                else -> Unit
            }

            is CatalogEvent -> setCapabilities(event.capabilities, authoritative = true)

            else -> Unit
        }
    }

    /**
     * History loaded for one chat is authoritative for its live run state:
     * `activeRun` comes from the host's runtime run map rather than the
     * summary's `running` flag, so a settled chat (no active run) leaves Working
     * even when the summary attached to `sessions.open` is stale. Called for
     * the host history snapshot (including reconnect) and for cached history.
     */
    suspend fun observeHistory(sessionId: String, summary: SessionSummary?, activeRun: ActiveRun?) {
        val running = activeRun != null
        markRunState(sessionId, running)
        // Only update a row that is already in the list; a history load that
        // races the first list load records the run state for reconciliation
        // instead of fabricating a partial list.
        if (summary != null && _state.value.sessions.any { it.id == sessionId }) {
            upsertSession(summary.copy(running = running))
        } else {
            updateSessionRunning(sessionId, running)
        }
    }

    /**
     * A live run started. DSH includes the refreshed summary on the event; Pi
     * does not, so update the existing row in place without a network request.
     */
    private suspend fun onRunStarted(event: RunEvent) {
        markRunState(event.sessionId, true)
        val summary = event.session?.takeIf { it.id == event.sessionId }
        if (summary != null) {
            upsertSession(summary)
        } else {
            updateSessionRunning(event.sessionId, true)
        }
    }

    /**
     * A live run finished, stopped or failed. The event always settles the row:
     * a stale `running = true` on an attached summary (DSH can publish the
     * terminal run before its agent status flips the cached summary) is
     * overridden. When the event carries no summary (Pi), the list is reloaded
     * quietly so a title derived from the first prompt appears; the finished
     * chat is forced settled even if that response still says it is running.
     * A failed reload still clears Working locally.
     */
    private suspend fun onTerminalRun(event: RunEvent) {
        markRunState(event.sessionId, false)
        val summary = event.session?.takeIf { it.id == event.sessionId }
        if (summary != null) {
            upsertSession(summary)
            return
        }
        if (!_state.value.online) {
            updateSessionRunning(event.sessionId, false)
            return
        }
        val startedVersion = runVersion
        when (val result = commands.sessionsList(filter = "all")) {
            is HostResult.Ok -> {
                val stamp = now()
                val sessions = reconcileHostList(
                    result.value.sessions,
                    startedVersion,
                    forceSettled = setOf(event.sessionId),
                )
                val drafts = cache.loadDrafts(connectionId)
                cache.saveSessionList(connectionId, sessions, _state.value.capabilities, now = stamp)
                _state.update { current ->
                    current.copy(
                        sessions = sessions,
                        sections = groupSessions(sessions, current.capabilities),
                        cachedAt = stamp,
                        drafts = drafts,
                    )
                }
            }

            is HostResult.Err -> updateSessionRunning(event.sessionId, false)
        }
    }

    /** Updates one existing row's Working flag in place and mirrors it into the cache. */
    private suspend fun updateSessionRunning(sessionId: String, running: Boolean) {
        val stamp = now()
        var updated: List<SessionSummary> = emptyList()
        var changed = false
        _state.update { current ->
            val index = current.sessions.indexOfFirst { it.id == sessionId }
            if (index < 0 || current.sessions[index].running == running) {
                updated = current.sessions
                return@update current
            }
            val sessions = current.sessions.toMutableList()
            sessions[index] = sessions[index].copy(running = running)
            updated = sessions
            changed = true
            current.copy(
                sessions = sessions,
                sections = groupSessions(sessions, current.capabilities),
                cachedAt = stamp,
            )
        }
        if (changed) cache.saveSessionList(connectionId, updated, _state.value.capabilities, now = stamp)
    }

    private suspend fun upsertSession(session: SessionSummary) {
        val stamp = now()
        val effective = reconcile(session)
        var updated: List<SessionSummary> = emptyList()
        _state.update { current ->
            val index = current.sessions.indexOfFirst { it.id == effective.id }
            val sessions = if (index >= 0) {
                current.sessions.toMutableList().also { it[index] = effective }
            } else {
                listOf(effective) + current.sessions
            }
            updated = sessions
            current.copy(
                sessions = sessions,
                sections = groupSessions(sessions, current.capabilities),
                cachedAt = stamp,
                search = current.search.copy(
                    results = current.search.results.map { result ->
                        if (result.session.id == effective.id) result.copy(session = effective) else result
                    },
                ),
            )
        }
        cache.saveSessionList(connectionId, updated, _state.value.capabilities, now = stamp)
    }

    private suspend fun removeSession(sessionId: String) {
        observedRuns.remove(sessionId)
        cache.deleteTranscript(connectionId, sessionId)
        cache.clearDraft(connectionId, sessionId)
        val stamp = now()
        var updated: List<SessionSummary> = emptyList()
        _state.update { current ->
            val sessions = current.sessions.filterNot { it.id == sessionId }
            updated = sessions
            current.copy(
                sessions = sessions,
                sections = groupSessions(sessions, current.capabilities),
                cachedAt = stamp,
                drafts = current.drafts - sessionId,
                search = current.search.copy(
                    results = current.search.results.filterNot { it.session.id == sessionId },
                ),
            )
        }
        cache.saveSessionList(connectionId, updated, _state.value.capabilities, now = stamp)
    }
}
