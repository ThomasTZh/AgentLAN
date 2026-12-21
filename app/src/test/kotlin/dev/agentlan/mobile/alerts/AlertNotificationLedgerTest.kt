package dev.agentlan.mobile.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pending-alert ledger that backs the complete background
 * stop: every posted alert is remembered with its owning connection, so a
 * Recents swipe or Stop AgentLAN can withdraw all pending approvals, questions,
 * finished runs and errors, while turning one connection's alerts off withdraws
 * only that connection's notifications.
 */
class AlertNotificationLedgerTest {

    private val approvalKey = AlertKeys.interaction("conn-a", "s1", "i1")
    private val questionKey = AlertKeys.interaction("conn-a", "s2", "i2")
    private val finishedKey = AlertKeys.run("conn-b", "s3", "r1", "finished")
    private val errorKey = AlertKeys.error("conn-b", null, "busy", "Host overloaded.")
    private val approvalId = AlertKeys.notificationId(approvalKey)
    private val questionId = AlertKeys.notificationId(questionKey)
    private val finishedId = AlertKeys.notificationId(finishedKey)
    private val errorId = AlertKeys.notificationId(errorKey)

    @Test
    fun postedAlertsAreTrackedWithTheirOwningConnection() {
        val ledger = AlertNotificationLedger()
        assertTrue(ledger.pendingIds().isEmpty())

        ledger.record(approvalId, "conn-a")
        ledger.record(questionId, "conn-a")
        ledger.record(finishedId, "conn-b")
        ledger.record(errorId, "conn-b")

        assertEquals(listOf(approvalId, questionId, finishedId, errorId), ledger.pendingIds())
        assertEquals(4, ledger.pendingCount())
        assertEquals("conn-a", ledger.connectionOf(approvalId))
        assertEquals("conn-b", ledger.connectionOf(errorId))
        assertEquals(mapOf(
            approvalId to "conn-a",
            questionId to "conn-a",
            finishedId to "conn-b",
            errorId to "conn-b",
        ), ledger.snapshot())
    }

    @Test
    fun aRepostedNotificationKeepsOneEntry() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a")
        ledger.record(approvalId, "conn-a")
        ledger.record(approvalId, "conn-b")
        assertEquals(1, ledger.pendingCount())
        assertEquals("conn-b", ledger.connectionOf(approvalId))
    }

    @Test
    fun turningOneConnectionsAlertsOffWithdrawsOnlyItsNotifications() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a")
        ledger.record(questionId, "conn-a")
        ledger.record(finishedId, "conn-b")
        ledger.record(errorId, "conn-b")

        val withdrawn = ledger.idsFor(setOf("conn-a"))
        assertEquals(listOf(approvalId, questionId), withdrawn)
        withdrawn.forEach { ledger.forget(it) }

        assertEquals(listOf(finishedId, errorId), ledger.pendingIds())
        assertNull(ledger.connectionOf(approvalId))
        assertEquals("conn-b", ledger.connectionOf(finishedId))
        assertTrue(ledger.idsFor(setOf("conn-a")).isEmpty())
        assertTrue(ledger.idsFor(emptySet()).isEmpty())
    }

    @Test
    fun cancelAllClearsEveryPendingAlertForACompleteStop() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a")
        ledger.record(finishedId, "conn-b")
        ledger.record(errorId, "conn-b")

        val cleared = ledger.clear()
        assertEquals(listOf(approvalId, finishedId, errorId), cleared)
        assertEquals(0, ledger.pendingCount())
        assertTrue(ledger.pendingIds().isEmpty())
        assertTrue(ledger.clear().isEmpty())
    }

    @Test
    fun aLedgerRestoredFromStorageStillWithdrawsPendingAlerts() {
        val stored = mapOf(approvalId to "conn-a", errorId to "conn-b")
        val ledger = AlertNotificationLedger(stored)
        assertEquals(2, ledger.pendingCount())
        assertEquals(stored, ledger.snapshot())

        val cleared = ledger.clear()
        assertEquals(listOf(approvalId, errorId), cleared)
        assertTrue(ledger.pendingIds().isEmpty())
        assertFalse(ledger.snapshot().isNotEmpty())
    }

    @Test
    fun forgettingAnUnknownNotificationIsANoOp() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a")
        assertNull(ledger.forget(approvalId + 1))
        assertEquals(1, ledger.pendingCount())
        assertEquals("conn-a", ledger.forget(approvalId))
        assertEquals(0, ledger.pendingCount())
    }

    @Test
    fun clearingOneChatsNotificationsLeavesOtherChatsConnectionsAndHostAlertsIntact() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a", "s1", approvalKey)
        ledger.record(questionId, "conn-a", "s2", questionKey)
        // Same session id on another connection is a different chat.
        ledger.record(finishedId, "conn-b", "s1", finishedKey)
        // Host-level error has no session and must never match a chat clear.
        ledger.record(errorId, "conn-a", null, errorKey)

        val cleared = ledger.clearChat("conn-a", "s1")
        assertEquals(listOf(approvalId), cleared.map { it.first })
        assertEquals(AlertOwner("conn-a", "s1", approvalKey), cleared.single().second)

        assertEquals(listOf(questionId, finishedId, errorId), ledger.pendingIds())
        assertEquals(listOf(questionId), ledger.idsForChat("conn-a", "s2"))
        assertEquals(listOf(finishedId), ledger.idsForChat("conn-b", "s1"))
        assertTrue(ledger.idsForChat("conn-a", "s1").isEmpty())
        assertNull(ledger.ownerOf(approvalId))
        assertEquals("conn-a", ledger.connectionOf(questionId))
        assertEquals("conn-a", ledger.connectionOf(errorId))
        assertEquals("conn-b", ledger.connectionOf(finishedId))
    }

    @Test
    fun clearingAnUnknownChatIsANoOpAndKeepsEveryNotification() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a", "s1", approvalKey)
        ledger.record(questionId, "conn-a", "s2", questionKey)
        ledger.record(errorId, "conn-a", null, errorKey)

        assertTrue(ledger.clearChat("conn-a", "missing").isEmpty())
        assertTrue(ledger.clearChat("conn-b", "s1").isEmpty())
        assertEquals(listOf(approvalId, questionId, errorId), ledger.pendingIds())
        assertEquals(3, ledger.pendingCount())
    }

    @Test
    fun chatEntriesKeepTheirOwnerSessionAndKeyForPersistence() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a", "s1", approvalKey)
        ledger.record(errorId, "conn-b", null, errorKey)

        assertEquals(AlertOwner("conn-a", "s1", approvalKey), ledger.ownerOf(approvalId))
        assertEquals(AlertOwner("conn-b", null, errorKey), ledger.ownerOf(errorId))
        assertEquals(mapOf(approvalId to "conn-a", errorId to "conn-b"), ledger.snapshot())
        assertEquals(
            mapOf(
                approvalId to AlertOwner("conn-a", "s1", approvalKey),
                errorId to AlertOwner("conn-b", null, errorKey),
            ),
            ledger.ownerSnapshot(),
        )
    }

    @Test
    fun repostingAReusedNotificationIdReplacesItsSessionAndKeyWithOneEntry() {
        val ledger = AlertNotificationLedger()
        ledger.record(approvalId, "conn-a", "s1", approvalKey)
        ledger.record(approvalId, "conn-a", "s2", questionKey)
        assertEquals(1, ledger.pendingCount())
        assertEquals(AlertOwner("conn-a", "s2", questionKey), ledger.ownerOf(approvalId))
        assertTrue(ledger.idsForChat("conn-a", "s1").isEmpty())
        assertEquals(listOf(approvalId), ledger.idsForChat("conn-a", "s2"))
    }

    @Test
    fun anOwnerSnapshotRebuildsTheLedgerForANewProcessAndStillClearsByChat() {
        val original = AlertNotificationLedger()
        original.record(approvalId, "conn-a", "s1", approvalKey)
        original.record(questionId, "conn-a", "s2", questionKey)
        original.record(errorId, "conn-b", null, errorKey)

        val restored = AlertNotificationLedger()
        for ((id, owner) in original.ownerSnapshot()) {
            restored.record(id, owner.connectionId, owner.sessionId, owner.notificationKey)
        }
        assertEquals(original.ownerSnapshot(), restored.ownerSnapshot())
        assertEquals(listOf(approvalId), restored.clearChat("conn-a", "s1").map { it.first })
        assertEquals(listOf(questionId, errorId), restored.pendingIds())
    }

    @Test
    fun legacyConnectionOnlyEntriesStillClearWithTheirConnection() {
        val ledger = AlertNotificationLedger(mapOf(approvalId to "conn-a", errorId to "conn-b"))
        assertEquals(AlertOwner("conn-a", null, null), ledger.ownerOf(approvalId))
        assertEquals(listOf(approvalId), ledger.idsFor(setOf("conn-a")))
        assertTrue(ledger.idsForChat("conn-a", "s1").isEmpty())
        assertTrue(ledger.clearChat("conn-a", "s1").isEmpty())
    }
}
