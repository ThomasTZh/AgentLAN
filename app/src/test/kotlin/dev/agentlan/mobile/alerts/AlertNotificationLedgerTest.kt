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

    private val approvalId = AlertKeys.notificationId(AlertKeys.interaction("conn-a", "s1", "i1"))
    private val questionId = AlertKeys.notificationId(AlertKeys.interaction("conn-a", "s2", "i2"))
    private val finishedId = AlertKeys.notificationId(AlertKeys.run("conn-b", "s3", "r1", "finished"))
    private val errorId = AlertKeys.notificationId(AlertKeys.error("conn-b", null, "busy", "Host overloaded."))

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
}
