package dev.agentlan.mobile.ui.chats

import dev.agentlan.mobile.proto.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure 500ms pull-to-refresh cooldown/gating helper (v1.6.1 section 2.1). */
class ChatListRefreshGateTest {

    private fun state(
        online: Boolean = true,
        loading: Boolean = false,
        refreshing: Boolean = false,
        query: String = "",
        sessions: List<SessionSummary> = listOf(
            SessionSummary(id = "s1", title = "Chat", createdAt = 1, updatedAt = 2),
        ),
    ) = ChatListState(
        sessions = sessions,
        connection = if (online) ChatConnectionUi.Online else ChatConnectionUi.Offline("No route"),
        loading = loading,
        refreshing = refreshing,
        query = query,
    )

    @Test
    fun onlineIdleListAndEmptyBodyAcceptTheFirstPull() {
        assertTrue(ChatListRefreshGate.canPullRefresh(state(), 1_000L, lastAcceptedAt = null))
        assertTrue(
            ChatListRefreshGate.canPullRefresh(
                state(sessions = emptyList()),
                1_000L,
                lastAcceptedAt = null,
            ),
        )
        assertEquals(1_000L, ChatListRefreshGate.acceptedAt(state(), 1_000L, null))
    }

    @Test
    fun offlineLoadingRefreshingAndSearchRejectPulls() {
        assertFalse(ChatListRefreshGate.canPullRefresh(state(online = false), 1_000L, null))
        assertFalse(ChatListRefreshGate.canPullRefresh(state(loading = true), 1_000L, null))
        assertFalse(ChatListRefreshGate.canPullRefresh(state(refreshing = true), 1_000L, null))
        assertFalse(ChatListRefreshGate.canPullRefresh(state(query = "bug"), 1_000L, null))
        assertNull(ChatListRefreshGate.acceptedAt(state(refreshing = true), 1_000L, null))
        // Even after the cooldown window the state gates still reject.
        assertFalse(ChatListRefreshGate.canPullRefresh(state(refreshing = true), 9_000L, 1_000L))
    }

    @Test
    fun cooldownAcceptsOnlyAtTheFiveHundredMillisecondBoundary() {
        val online = state()
        assertFalse(ChatListRefreshGate.canPullRefresh(online, 1_499L, lastAcceptedAt = 1_000L))
        assertEquals(1_500L, ChatListRefreshGate.acceptedAt(online, 1_500L, lastAcceptedAt = 1_000L))
        assertTrue(ChatListRefreshGate.canPullRefresh(online, 1_501L, lastAcceptedAt = 1_000L))
        // A backwards clock is treated as still inside the cooldown.
        assertFalse(ChatListRefreshGate.canPullRefresh(online, 900L, lastAcceptedAt = 1_000L))
    }

    @Test
    fun constantsMatchTheSpecifiedWindow() {
        assertEquals(500L, ChatListRefreshGate.MIN_INTERVAL_MS)
    }
}
