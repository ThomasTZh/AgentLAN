package dev.agentlan.mobile.ui.chats

/**
 * Pure pulldown refresh gating for the chat list (v1.6.1 section 2.1).
 *
 * Only the pull gesture uses this gate; the top-right arrow, Retry, lifecycle
 * refreshes and reconnect refreshes keep their own conditions and rely on the
 * controller's single-flight guard. A pull-triggered refresh is accepted only
 * while online, idle (not loading/refreshing) and not showing search results,
 * and at least [MIN_INTERVAL_MS] after the last accepted pull-triggered
 * refresh started.
 */
object ChatListRefreshGate {
    const val MIN_INTERVAL_MS: Long = 500L

    fun canPullRefresh(
        state: ChatListState,
        now: Long,
        lastAcceptedAt: Long?,
    ): Boolean {
        if (!state.online || state.loading || state.refreshing || state.showingSearch) return false
        if (lastAcceptedAt == null) return true
        return now - lastAcceptedAt >= MIN_INTERVAL_MS
    }

    /** Returns the new accepted timestamp, or null when the pull is throttled/rejected. */
    fun acceptedAt(
        state: ChatListState,
        now: Long,
        lastAcceptedAt: Long?,
    ): Long? = if (canPullRefresh(state, now, lastAcceptedAt)) now else null
}
