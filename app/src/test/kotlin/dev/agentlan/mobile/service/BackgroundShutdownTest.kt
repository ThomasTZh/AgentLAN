package dev.agentlan.mobile.service

import dev.agentlan.mobile.data.ConnectionStore
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.SettingsStore
import dev.agentlan.mobile.data.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * JVM tests for the complete background-stop lifecycle and its report:
 *
 * - a Recents swipe and the explicit Stop AgentLAN action run the same stop
 *   (alert watchers, pending alerts, foreground notification, in-app chat
 *   connection, service), in an order that cannot repost alerts;
 * - only the explicit action closes the activity task;
 * - repeated triggers (the task-removal callback Android may deliver after a
 *   Stop) do not repeat the side effects;
 * - the user-stopped mark parks background starts until the app is opened
 *   again, which clears it for the saved settings to be restored.
 */
class BackgroundShutdownTest {

    @get:Rule
    val temp = TemporaryFolder()

    private class Recorder : BackgroundStopHooks {
        val events = mutableListOf<String>()

        override fun stopAlertWatchers() { events += "watchers" }
        override fun cancelPendingAlerts() { events += "alerts" }
        override fun removeForegroundNotification() { events += "foreground" }
        override fun stopActiveConnection() { events += "connection" }
        override fun closeTask() { events += "task" }
        override fun stopService() { events += "service" }
    }

    private val commonStop = listOf("watchers", "alerts", "foreground", "connection")

    @Test
    fun recentsSwipeStopsEveryBackgroundPartAndLeavesTheRemovedTaskClosed() {
        val hooks = Recorder()
        val report = BackgroundShutdown(hooks).stop(StopTrigger.RECENTS_SWIPE)

        // Watchers first so no event can post an alert after pending alerts are withdrawn.
        assertEquals(commonStop + "service", hooks.events)
        assertEquals(StopTrigger.RECENTS_SWIPE, report.trigger)
        assertTrue(report.stoppedAlertWatchers)
        assertTrue(report.cancelledPendingAlerts)
        assertTrue(report.removedForegroundNotification)
        assertTrue(report.stoppedActiveConnection)
        assertTrue(report.stoppedService)
        assertFalse(report.closedTask)
        assertTrue(report.summary.contains("Recents"))
    }

    @Test
    fun explicitStopPerformsTheSameCompleteStopAndClosesTheTask() {
        val hooks = Recorder()
        val report = BackgroundShutdown(hooks).stop(StopTrigger.STOP_ACTION)

        assertEquals(commonStop + listOf("task", "service"), hooks.events)
        assertEquals(StopTrigger.STOP_ACTION, report.trigger)
        assertTrue(report.stoppedAlertWatchers)
        assertTrue(report.cancelledPendingAlerts)
        assertTrue(report.removedForegroundNotification)
        assertTrue(report.stoppedActiveConnection)
        assertTrue(report.stoppedService)
        assertTrue(report.closedTask)
        assertTrue(report.summary.contains("closed"))
    }

    @Test
    fun repeatedStopTriggersDoNotRepeatTheSideEffects() {
        val hooks = Recorder()
        val shutdown = BackgroundShutdown(hooks)
        assertFalse(shutdown.isStopped)
        assertNull(shutdown.report)

        val first = shutdown.stop(StopTrigger.STOP_ACTION)
        val second = shutdown.stop(StopTrigger.RECENTS_SWIPE)

        assertEquals(commonStop + listOf("task", "service"), hooks.events)
        assertEquals(first, second)
        assertTrue(shutdown.isStopped)
        assertNotNull(shutdown.report)
    }

    @Test
    fun reportSummariesDescribeTheStopWithoutEndpointOrSecretData() {
        val recents = BackgroundShutdown(Recorder()).stop(StopTrigger.RECENTS_SWIPE)
        val explicit = BackgroundShutdown(Recorder()).stop(StopTrigger.STOP_ACTION)
        assertEquals(
            "AgentLAN stopped from Recents: alerts, connections and pending notifications ended.",
            recents.summary,
        )
        assertEquals(
            "AgentLAN stopped: alerts, connections and pending notifications ended; the app closed.",
            explicit.summary,
        )
        for (report in listOf(recents, explicit)) {
            assertFalse(report.summary.contains("http"))
            assertFalse(report.summary.contains("pin", ignoreCase = true))
        }
    }

    @Test
    fun userStoppedMarkParksBackgroundStartsUntilTheAppIsOpenedAgain() {
        val state = BackgroundStopState()
        assertFalse(state.isStopped)
        assertTrue(state.stop())
        assertTrue(state.isStopped)

        // A second stop entry point (for example the task-removal callback after
        // an explicit Stop) does not set the mark again.
        assertFalse(state.stop())
        assertTrue(state.isStopped)

        // Opening the app clears the mark so saved connections and alerts resume.
        assertTrue(state.onAppOpened())
        assertFalse(state.isStopped)

        // After reopening, a later Recents swipe stops again.
        assertTrue(state.stop())
        assertTrue(state.isStopped)
        assertTrue(state.onAppOpened())
        assertFalse(state.isStopped)
        assertFalse(state.onAppOpened())
    }

    @Test
    fun aBackExitKeepsBackgroundWorkRunningWhileARecentsSwipeStopsIt() {
        var now = 1_000L
        val mark = BackExitMark(now = { now }, windowMs = 2_000L)

        // A Recents swipe has no Back mark: it is a full stop.
        assertTrue(taskRemovalIsFullStop(mark))

        // Back from the root screen marks the finish before finishing: the task
        // removal that Android reports for it must not stop the service.
        mark.markBackFinish()
        assertFalse(taskRemovalIsFullStop(mark))

        // The mark is consumed once; a later task removal is a Recents swipe again.
        assertTrue(taskRemovalIsFullStop(mark))

        // A stale Back mark cannot suppress a later Recents swipe.
        mark.markBackFinish()
        now += 2_001L
        assertTrue(taskRemovalIsFullStop(mark))

        // Opening a new activity/task clears the mark.
        mark.markBackFinish()
        mark.clear()
        assertTrue(taskRemovalIsFullStop(mark))
    }

    @Test
    fun aCompleteStopLeavesSavedConnectionsSettingsAndDraftsIntact() = runBlocking {
        val connectionFile = File(temp.root, "connections.json")
        val settingsFile = File(temp.root, "settings.json")
        val cache = OfflineCache(File(temp.root, "cache"))
        val connection = SavedConnection(
            id = "c1",
            name = "Desk DSH",
            host = "192.168.1.20",
            port = 3083,
            harness = "dsh",
            hostName = "Desk DSH",
            pinSaved = true,
            alertsEnabled = true,
            lastUsedAt = 10L,
            createdAt = 10L,
        )
        ConnectionStore(connectionFile).upsert(connection, makeActive = true, now = 10L)
        SettingsStore(settingsFile).setThemeMode(ThemeMode.DARK)
        cache.saveDraft("c1", "s1", "unfinished prompt")

        // The complete stop marks the app stopped but never writes or clears
        // saved connections, settings or drafts.
        val state = BackgroundStopState()
        assertTrue(state.stop())

        val connections = ConnectionStore(connectionFile).apply { ensureLoaded() }
        assertEquals(listOf(connection), connections.state.value.connections)
        assertEquals("c1", connections.state.value.activeId)
        val settings = SettingsStore(settingsFile).apply { ensureLoaded() }
        assertEquals(ThemeMode.DARK, settings.state.value.themeMode)
        assertEquals("unfinished prompt", cache.loadDraft("c1", "s1"))
        assertTrue(connectionFile.isFile)
    }
}
