package dev.agentlan.mobile.ui.chats

import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.SearchResultItem
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.session.ConnectionPhase

/** Connection state shown by the chat list, derived from [ConnectionPhase]. */
sealed interface ChatConnectionUi {
    data object Online : ChatConnectionUi
    data object Connecting : ChatConnectionUi
    data class Offline(val reason: String) : ChatConnectionUi
    data class AuthProblem(val message: String) : ChatConnectionUi
}

fun connectionUi(phase: ConnectionPhase): ChatConnectionUi = when (phase) {
    is ConnectionPhase.Online -> ChatConnectionUi.Online
    is ConnectionPhase.Offline -> ChatConnectionUi.Offline(phase.reason)
    is ConnectionPhase.AuthProblem -> ChatConnectionUi.AuthProblem(phase.message)
    is ConnectionPhase.Connecting, is ConnectionPhase.Authenticating, is ConnectionPhase.Idle -> ChatConnectionUi.Connecting
    // Unsupported and Incompatible are rendered as full "not supported yet" screens by the container.
    is ConnectionPhase.Unsupported, is ConnectionPhase.Incompatible -> ChatConnectionUi.Connecting
}

/** Actions available on a chat row, gated purely by host capabilities. */
enum class SessionAction { RENAME, PIN, UNPIN, ARCHIVE, UNARCHIVE, DELETE }

fun actionLabel(action: SessionAction): String = when (action) {
    SessionAction.RENAME -> "Rename"
    SessionAction.PIN -> "Pin"
    SessionAction.UNPIN -> "Unpin"
    SessionAction.ARCHIVE -> "Archive"
    SessionAction.UNARCHIVE -> "Unarchive"
    SessionAction.DELETE -> "Delete"
}

/**
 * Capability-gated grouping of one connection's chats. Pinned and archived
 * sections appear only when the host advertises `pin` / `archive`; a host that
 * does not advertise them has its flags ignored so no chat is ever hidden.
 */
data class ChatSections(
    val pinned: List<SessionSummary> = emptyList(),
    val chats: List<SessionSummary> = emptyList(),
    val archived: List<SessionSummary> = emptyList(),
) {
    val total: Int get() = pinned.size + chats.size + archived.size
    val isEmpty: Boolean get() = total == 0
}

fun groupSessions(sessions: List<SessionSummary>, capabilities: Capabilities): ChatSections {
    val sorted = sessions.sortedWith(
        compareByDescending<SessionSummary> { it.updatedAt }.thenByDescending { it.createdAt },
    )
    val archived = if (capabilities.archive) sorted.filter { it.archived } else emptyList()
    val archivedIds = archived.map { it.id }.toSet()
    val remaining = sorted.filter { it.id !in archivedIds }
    val pinned = if (capabilities.pin) remaining.filter { it.pinned } else emptyList()
    val pinnedIds = pinned.map { it.id }.toSet()
    val chats = remaining.filter { it.id !in pinnedIds }
    return ChatSections(pinned = pinned, chats = chats, archived = archived)
}

/** Menu actions for one chat, in display order, strictly from capability flags. */
fun sessionMenuActions(capabilities: Capabilities, session: SessionSummary): List<SessionAction> = buildList {
    if (capabilities.rename) add(SessionAction.RENAME)
    if (capabilities.pin) add(if (session.pinned) SessionAction.UNPIN else SessionAction.PIN)
    if (capabilities.archive) add(if (session.archived) SessionAction.UNARCHIVE else SessionAction.ARCHIVE)
    if (capabilities.delete) add(SessionAction.DELETE)
}

/** Host search state for the chat list. */
data class SearchState(
    val results: List<SearchResultItem> = emptyList(),
    val performed: Boolean = false,
    val searching: Boolean = false,
    val error: String? = null,
)

/** Everything the chat list UI renders; produced by [ChatListController]. */
data class ChatListState(
    val sessions: List<SessionSummary> = emptyList(),
    val sections: ChatSections = ChatSections(),
    val capabilities: Capabilities = Capabilities(),
    val drafts: Map<String, String> = emptyMap(),
    val connection: ChatConnectionUi = ChatConnectionUi.Connecting,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val cachedAt: Long? = null,
    val query: String = "",
    val search: SearchState = SearchState(),
    val notice: String? = null,
) {
    val hasSessions: Boolean get() = sessions.isNotEmpty()
    val showingSearch: Boolean get() = query.isNotBlank()
    val online: Boolean get() = connection is ChatConnectionUi.Online
}
