package dev.agentlan.mobile.ui.chats

import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.net.HostResult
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
 * - [onHostEvent] keeps the list live from `session` updated/deleted events.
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
        _state.update {
            it.copy(
                refreshing = true,
                loading = it.sessions.isEmpty(),
                error = null,
            )
        }
        when (val result = commands.sessionsList(filter = "all")) {
            is HostResult.Ok -> {
                val stamp = now()
                val capabilities = _state.value.capabilities
                cache.saveSessionList(connectionId, result.value.sessions, capabilities, now = stamp)
                val drafts = cache.loadDrafts(connectionId)
                _state.update { current ->
                    current.copy(
                        sessions = result.value.sessions,
                        sections = groupSessions(result.value.sessions, current.capabilities),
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

    /** Offline load: last known list, its cached capabilities and local drafts. */
    suspend fun loadCached() {
        val cached = cache.loadSessionList(connectionId)
        val drafts = cache.loadDrafts(connectionId)
        if (cached?.capabilities != null) cachedCapabilities = cached.capabilities
        _state.update { current ->
            val sessions = if (current.sessions.isEmpty()) cached?.sessions.orEmpty() else current.sessions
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
     * draft. A terminal `run` event refreshes a row whose title the host derived
     * from the first prompt (DSH attaches the new summary to the event; Pi does
     * not, so the list is reloaded once).
     */
    suspend fun onHostEvent(event: HostEvent) {
        when (event) {
            is SessionEvent -> when (event.action) {
                "updated" -> event.summary?.let { upsertSession(it) }
                "deleted" -> removeSession(event.sessionId)
            }

            is RunEvent -> if (event.isTerminal) onTerminalRun(event)

            is CatalogEvent -> setCapabilities(event.capabilities, authoritative = true)

            else -> Unit
        }
    }

    /**
     * Refreshes the list after a run finishes. When the event already carries the
     * refreshed summary (DSH), upsert it; otherwise (Pi) reload the list quietly so
     * a title derived from the first prompt appears without a manual refresh. A
     * failed background reload leaves the current list untouched.
     */
    private suspend fun onTerminalRun(event: RunEvent) {
        val summary = event.session?.takeIf { it.id == event.sessionId }
        if (summary != null) {
            upsertSession(summary)
            return
        }
        if (!_state.value.online) return
        when (val result = commands.sessionsList(filter = "all")) {
            is HostResult.Ok -> {
                val stamp = now()
                cache.saveSessionList(connectionId, result.value.sessions, _state.value.capabilities, now = stamp)
                val drafts = cache.loadDrafts(connectionId)
                _state.update { current ->
                    current.copy(
                        sessions = result.value.sessions,
                        sections = groupSessions(result.value.sessions, current.capabilities),
                        cachedAt = stamp,
                        drafts = drafts,
                    )
                }
            }

            is HostResult.Err -> Unit
        }
    }

    private suspend fun upsertSession(session: SessionSummary) {
        val stamp = now()
        var updated: List<SessionSummary> = emptyList()
        _state.update { current ->
            val index = current.sessions.indexOfFirst { it.id == session.id }
            val sessions = if (index >= 0) {
                current.sessions.toMutableList().also { it[index] = session }
            } else {
                listOf(session) + current.sessions
            }
            updated = sessions
            current.copy(
                sessions = sessions,
                sections = groupSessions(sessions, current.capabilities),
                cachedAt = stamp,
                search = current.search.copy(
                    results = current.search.results.map { result ->
                        if (result.session.id == session.id) result.copy(session = session) else result
                    },
                ),
            )
        }
        cache.saveSessionList(connectionId, updated, _state.value.capabilities, now = stamp)
    }

    private suspend fun removeSession(sessionId: String) {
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
