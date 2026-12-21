package dev.agentlan.mobile.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the viewed-chat state shared by the foreground app and the
 * alert engine: which chat is on screen, which pending interactions were
 * dismissed by viewing it, and how a fresh snapshot prunes only stale entries
 * of its own connection.
 */
class AlertChatViewStateTest {

    private val keyS1 = AlertKeys.interaction("conn-a", "s1", "i1")
    private val keyS2 = AlertKeys.interaction("conn-a", "s2", "i2")
    private val keyOtherConnection = AlertKeys.interaction("conn-b", "s1", "i3")

    @Test
    fun viewingOneChatTracksOnlyThatChatAndLeavingOnlyClearsIt() {
        val views = AlertChatViewState()
        assertFalse(views.isViewed("conn-a", "s1"))
        assertNull(views.viewedChat())

        views.enterChat("conn-a", "s1")
        assertEquals("conn-a" to "s1", views.viewedChat())
        assertTrue(views.isViewed("conn-a", "s1"))
        assertFalse(views.isViewed("conn-a", "s2"))
        assertFalse(views.isViewed("conn-b", "s1"))
        assertFalse(views.isViewed("conn-a", null))

        // Leaving another chat must not clear the chat that is actually viewed.
        views.leaveChat("conn-a", "s2")
        assertTrue(views.isViewed("conn-a", "s1"))

        views.leaveChat("conn-a", "s1")
        assertFalse(views.isViewed("conn-a", "s1"))
        assertNull(views.viewedChat())
    }

    @Test
    fun openingAnotherChatReplacesThePreviousViewedChat() {
        val views = AlertChatViewState()
        views.enterChat("conn-a", "s1")
        views.enterChat("conn-b", "s9")
        assertFalse(views.isViewed("conn-a", "s1"))
        assertTrue(views.isViewed("conn-b", "s9"))
        assertEquals("conn-b" to "s9", views.viewedChat())

        views.leaveChat("conn-a", "s1")
        assertTrue(views.isViewed("conn-b", "s9"))
        views.clearView()
        assertNull(views.viewedChat())
    }

    @Test
    fun dismissingKeysIsIdempotentAndNotifiesPersistenceOnlyOnChange() {
        var changes = 0
        val views = AlertChatViewState(onDismissedChanged = { changes += 1 })

        assertEquals(listOf(keyS1, keyS2), views.dismiss(listOf(keyS1, keyS2)))
        assertEquals(1, changes)
        assertTrue(views.isDismissed(keyS1))
        assertTrue(views.isDismissed(keyS2))
        assertFalse(views.isDismissed(keyOtherConnection))

        // Dismissing an already dismissed key is a no-op and does not persist again.
        assertTrue(views.dismiss(listOf(keyS1)).isEmpty())
        assertFalse(views.dismiss(keyS1))
        assertEquals(1, changes)

        views.forget(keyS1)
        assertEquals(2, changes)
        assertFalse(views.isDismissed(keyS1))
        assertTrue(views.isDismissed(keyS2))

        // Forgetting an unknown or already forgotten key does not persist again.
        views.forget(keyS1)
        views.forget(keyOtherConnection)
        assertEquals(2, changes)
        assertEquals(setOf(keyS2), views.dismissedSnapshot())
        assertEquals(1, views.dismissedCount())
    }

    @Test
    fun restoredDismissalsSurviveAndASnapshotPrunesOnlyStaleEntriesOfItsConnection() {
        var changes = 0
        val views = AlertChatViewState(
            initialDismissed = setOf(keyS1, keyS2, keyOtherConnection),
            onDismissedChanged = { changes += 1 },
        )
        assertEquals(setOf(keyS1, keyS2, keyOtherConnection), views.dismissedSnapshot())

        // conn-a resync still has s2 pending but no longer s1.
        views.retainPending("conn-a", setOf(keyS2))
        assertEquals(1, changes)
        assertFalse(views.isDismissed(keyS1))
        assertTrue(views.isDismissed(keyS2))
        // Dismissals of another connection are never pruned by conn-a's snapshot.
        assertTrue(views.isDismissed(keyOtherConnection))

        // An empty authoritative snapshot for conn-a clears all of its dismissals.
        views.retainPending("conn-a", emptySet())
        assertEquals(2, changes)
        assertEquals(setOf(keyOtherConnection), views.dismissedSnapshot())

        // No stale entry remains: a repeat does not notify persistence again.
        views.retainPending("conn-a", emptySet())
        assertEquals(2, changes)
    }

    @Test
    fun keysOfSimilarConnectionIdsAreNotPrunedByAnotherConnectionsSnapshot() {
        val connOneKey = AlertKeys.interaction("conn-1", "s1", "i1")
        val connTenKey = AlertKeys.interaction("conn-10", "s1", "i1")
        val views = AlertChatViewState(initialDismissed = setOf(connOneKey, connTenKey))

        // "interaction:conn-1:" is not a prefix of "interaction:conn-10:...".
        views.retainPending("conn-1", emptySet())
        assertEquals(setOf(connTenKey), views.dismissedSnapshot())
    }
}
