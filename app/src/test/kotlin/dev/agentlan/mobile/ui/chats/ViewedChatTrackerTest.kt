package dev.agentlan.mobile.ui.chats

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure JVM tests for the viewed-chat state used by ChatListScreen's lifecycle wiring. */
class ViewedChatTrackerTest {

    private class Calls {
        val viewed = mutableListOf<Pair<String, String>>()
        val left = mutableListOf<Pair<String, String>>()
        private val tracker = ViewedChatTracker()

        fun sync(target: Pair<String, String>?) {
            tracker.sync(
                target = target,
                onViewed = { connectionId, sessionId -> viewed.add(connectionId to sessionId) },
                onLeft = { connectionId, sessionId -> left.add(connectionId to sessionId) },
            )
        }

        fun clear() {
            tracker.clear { connectionId, sessionId -> left.add(connectionId to sessionId) }
        }
    }

    @Test
    fun reRegisteringTheSameStillOpenChatDoesNotEmitLeftOrViewedAgain() {
        val calls = Calls()
        calls.sync(null)
        calls.sync("c1" to "s1")
        calls.sync("c1" to "s1")
        calls.sync("c1" to "s1")
        assertEquals(listOf("c1" to "s1"), calls.viewed)
        assertEquals(emptyList<Pair<String, String>>(), calls.left)
    }

    @Test
    fun openBackgroundForegroundLeaveOnlyEmitsRealTransitions() {
        val calls = Calls()
        calls.sync("c1" to "s1")
        calls.sync("c1" to "s1")
        calls.sync(null) // ON_STOP
        calls.sync(null)
        assertEquals(listOf("c1" to "s1"), calls.viewed)
        assertEquals(listOf("c1" to "s1"), calls.left)

        calls.sync("c1" to "s1") // ON_START returning to the same open chat
        assertEquals(listOf("c1" to "s1", "c1" to "s1"), calls.viewed)
        assertEquals(listOf("c1" to "s1"), calls.left)

        calls.sync(null) // leaving the chat
        calls.sync(null)
        assertEquals(listOf("c1" to "s1", "c1" to "s1"), calls.left)
    }

    @Test
    fun switchingChatsLeavesThePreviousOneBeforeViewingTheNext() {
        val calls = Calls()
        calls.sync("c1" to "s1")
        calls.sync("c1" to "s2")
        calls.sync("c1" to "s2")
        assertEquals(listOf("c1" to "s1", "c1" to "s2"), calls.viewed)
        assertEquals(listOf("c1" to "s1"), calls.left)
    }

    @Test
    fun clearOnScreenDisposalLeavesOnceAndDoesNotLoseTheNextView() {
        val calls = Calls()
        calls.sync("c1" to "s1")
        calls.clear()
        calls.clear()
        assertEquals(listOf("c1" to "s1"), calls.left)
        calls.sync("c2" to "s2")
        assertEquals(listOf("c1" to "s1", "c2" to "s2"), calls.viewed)
        assertEquals(listOf("c1" to "s1"), calls.left)
    }

    @Test
    fun switchingConnectionWhileChatRemainsOpenLeavesOldAndViewsNew() {
        val calls = Calls()
        calls.sync("c1" to "s1")
        calls.sync("c2" to "s1")
        assertEquals(listOf("c1" to "s1", "c2" to "s1"), calls.viewed)
        assertEquals(listOf("c1" to "s1"), calls.left)
    }
}
