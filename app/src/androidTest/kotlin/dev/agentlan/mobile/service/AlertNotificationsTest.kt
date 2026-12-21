package dev.agentlan.mobile.service

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.agentlan.mobile.alerts.AlertChannel
import dev.agentlan.mobile.alerts.AlertContent
import dev.agentlan.mobile.alerts.AlertNotification
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented checks for the alert notification report and for the
 * auto-dismissal of a viewed chat's notifications: the ongoing "AgentLAN
 * alerts" notification carries the explicit Stop AgentLAN action (title
 * unchanged, action label exact), per-alert notifications stay tap-to-open with
 * no stop action, viewing one chat withdraws only that chat's notifications,
 * and a dismissed pending interaction is not posted again afterwards.
 */
@RunWith(AndroidJUnit4::class)
class AlertNotificationsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun ongoingNotificationOffersTheStopAgentLanAction() {
        val notification = AlertNotifications.foregroundNotification(context, "Watching 1 of 1 host")
        assertEquals("AgentLAN alerts", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(1, notification.actions.size)
        assertEquals("Stop AgentLAN", notification.actions[0].title.toString())
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Test
    fun alertNotificationsHaveNoStopActionAndKeepTheirReportText() {
        val alert = AlertNotification(
            key = "interaction:c1:s1:i1",
            channel = AlertChannel.APPROVALS,
            connectionId = "c1",
            connectionName = "Desk DSH",
            chatTitle = "Fix login",
            eventKind = "Approval needed",
            preview = "Allow bash?",
            deepLink = null,
        )
        val notification = AlertNotifications.build(context, alert)
        assertEquals("Desk DSH · Fix login", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Approval needed: Allow bash?", notification.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(0, notification.actions?.size ?: 0)
    }

    @Test
    fun viewingOneChatDismissesOnlyItsNotificationsAndSuppressesTheStalePendingOne() {
        AlertNotifications.ensureChannels(context)
        grantNotificationPermission()
        assumeTrue(
            "POST_NOTIFICATIONS is required to post alert notifications in this test",
            AlertNotifications.canPost(context),
        )
        val manager = context.getSystemService(NotificationManager::class.java)!!
        val connectionId = "notif-view-test-${System.nanoTime()}"
        val views = AlertNotifications.chatViews(context)
        views.leaveChat(connectionId, "s1")
        views.leaveChat(connectionId, "s2")

        val viewedApproval = AlertContent.interactionNotification(
            connectionId = connectionId,
            connectionName = "Desk DSH",
            sessionId = "s1",
            chatTitle = "Fix login",
            interaction = Interaction(
                id = "i1",
                kind = "confirm",
                prompt = "Allow bash?",
                createdAt = 1,
                status = "pending",
            ),
        )
        val viewedFinished = AlertContent.runNotification(
            connectionId = connectionId,
            connectionName = "Desk DSH",
            event = RunEvent(
                sessionId = "s1",
                runId = "r1",
                status = "finished",
                session = SessionSummary(
                    id = "s1",
                    title = "Fix login",
                    createdAt = 1,
                    updatedAt = 2,
                    preview = "All done",
                ),
            ),
        )!!
        val otherChatApproval = AlertContent.interactionNotification(
            connectionId = connectionId,
            connectionName = "Desk DSH",
            sessionId = "s2",
            chatTitle = "Release notes",
            interaction = Interaction(
                id = "i2",
                kind = "text",
                prompt = "Which branch?",
                createdAt = 1,
                status = "pending",
            ),
        )

        try {
            assertTrue(AlertNotifications.post(context, viewedApproval))
            assertTrue(AlertNotifications.post(context, viewedFinished))
            assertTrue(AlertNotifications.post(context, otherChatApproval))
            val active = awaitActiveIds(manager) { ids ->
                ids.contains(viewedApproval.notificationId) &&
                    ids.contains(viewedFinished.notificationId) &&
                    ids.contains(otherChatApproval.notificationId)
            }
            assertTrue(active.contains(viewedApproval.notificationId))
            assertTrue(active.contains(viewedFinished.notificationId))
            assertTrue(active.contains(otherChatApproval.notificationId))

            // Viewing the chat (no notification tap) clears its approval and run
            // notifications but leaves the other chat's notification intact.
            val cleared = AlertNotifications.chatViewed(context, connectionId, "s1")
            assertEquals(2, cleared)
            val remaining = awaitActiveIds(manager) { ids ->
                !ids.contains(viewedApproval.notificationId) && !ids.contains(viewedFinished.notificationId)
            }
            assertFalse(remaining.contains(viewedApproval.notificationId))
            assertFalse(remaining.contains(viewedFinished.notificationId))
            assertTrue(remaining.contains(otherChatApproval.notificationId))

            // After leaving the chat, the already-viewed pending interaction is
            // not posted again: a snapshot/resync cannot bring the stale alert back.
            AlertNotifications.chatLeft(context, connectionId, "s1")
            assertFalse(AlertNotifications.post(context, viewedApproval))
            val afterRepost = awaitActiveIds(manager) { ids -> !ids.contains(viewedApproval.notificationId) }
            assertFalse(afterRepost.contains(viewedApproval.notificationId))
            assertTrue(AlertNotifications.chatViews(context).isDismissed(viewedApproval.key))

            // The unrelated chat still posts and cancels normally.
            AlertNotifications.cancel(context, otherChatApproval.notificationId)
            assertTrue(AlertNotifications.post(context, otherChatApproval))
            val repostedOther = awaitActiveIds(manager) { ids -> ids.contains(otherChatApproval.notificationId) }
            assertTrue(repostedOther.contains(otherChatApproval.notificationId))
        } finally {
            AlertNotifications.cancel(context, viewedApproval.notificationId)
            AlertNotifications.cancel(context, viewedFinished.notificationId)
            AlertNotifications.cancel(context, otherChatApproval.notificationId)
            views.clearView()
        }
    }

    /** Polls the notification shade briefly: NotificationManager updates are asynchronous. */
    private fun awaitActiveIds(
        manager: NotificationManager,
        timeoutMs: Long = 2_000,
        condition: (Set<Int>) -> Boolean,
    ): Set<Int> {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val ids = manager.activeNotifications.map { it.id }.toSet()
            if (condition(ids) || System.currentTimeMillis() >= deadline) return ids
            Thread.sleep(25)
        }
    }

    /** Grants the runtime notification permission through the shell (API 33+). */
    private fun grantNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation ?: return
        val descriptor = automation.executeShellCommand(
            "pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS",
        )
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
    }
}
