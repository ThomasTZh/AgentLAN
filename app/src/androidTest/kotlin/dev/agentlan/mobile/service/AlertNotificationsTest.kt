package dev.agentlan.mobile.service

import android.app.Notification
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.alerts.AlertChannel
import dev.agentlan.mobile.alerts.AlertNotification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented checks for the alert notification report: the ongoing
 * "AgentLAN alerts" notification carries the explicit Stop AgentLAN action
 * (title unchanged, action label exact), while per-alert notifications stay
 * tap-to-open with no stop action.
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
}
