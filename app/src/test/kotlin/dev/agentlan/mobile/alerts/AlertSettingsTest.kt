package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.ConnectionStore
import dev.agentlan.mobile.data.SavedConnection
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AlertSettingsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun connection(
        id: String,
        alertsEnabled: Boolean = true,
        pinSaved: Boolean = true,
        host: String = "192.168.1.20",
        port: Int = 3083,
    ) = SavedConnection(
        id = id,
        name = "Host $id",
        host = host,
        port = port,
        harness = "dsh",
        pinSaved = pinSaved,
        alertsEnabled = alertsEnabled,
    )

    @Test
    fun alertConnectionsRequireAlertsOnAndASavedPin() {
        val connections = listOf(
            connection("a", alertsEnabled = true, pinSaved = true),
            connection("b", alertsEnabled = false, pinSaved = true),
            connection("c", alertsEnabled = true, pinSaved = false),
            connection("d", alertsEnabled = false, pinSaved = false),
        )
        assertEquals(listOf("a"), AlertSettings.alertConnections(connections).map { it.id })
        assertTrue(AlertSettings.shouldRunService(connections))
        assertEquals(2, AlertSettings.alertsOnCount(connections))
    }

    @Test
    fun serviceShouldNotRunWhenNoConnectionIsAlertEligible() {
        assertFalse(AlertSettings.shouldRunService(emptyList()))
        assertFalse(AlertSettings.shouldRunService(listOf(connection("a", alertsEnabled = false))))
        assertFalse(AlertSettings.shouldRunService(listOf(connection("a", pinSaved = false))))
        assertFalse(AlertSettings.shouldRunService(listOf(connection("a", alertsEnabled = false, pinSaved = false))))
        assertEquals(0, AlertSettings.alertConnections(emptyList()).size)
    }

    @Test
    fun summaryReflectsTheWatchedConnectionCount() {
        assertEquals("Background alerts are off.", AlertSettings.summary(emptyList()))
        assertEquals(
            "Background alerts are running for 1 connection.",
            AlertSettings.summary(listOf(connection("a"))),
        )
        assertEquals(
            "Background alerts are running for 2 connections.",
            AlertSettings.summary(listOf(connection("a"), connection("b"))),
        )
        assertEquals(
            "Background alerts are off.",
            AlertSettings.summary(listOf(connection("a", alertsEnabled = false))),
        )
        assertEquals(
            "Background alerts are off.",
            AlertSettings.summary(listOf(connection("a", pinSaved = false))),
        )
    }

    @Test
    fun batteryHintAppearsOnlyWhenAlertsRunAndOptimizationIsNotIgnored() {
        val active = listOf(connection("a"))
        val disabled = listOf(connection("a", alertsEnabled = false))
        assertTrue(AlertSettings.needsBatteryHint(active, batteryOptimizationIgnored = false))
        assertFalse(AlertSettings.needsBatteryHint(active, batteryOptimizationIgnored = true))
        assertFalse(AlertSettings.needsBatteryHint(disabled, batteryOptimizationIgnored = false))
        assertFalse(AlertSettings.needsBatteryHint(emptyList(), batteryOptimizationIgnored = false))
    }

    @Test
    fun perConnectionAlertTogglePersistsAndChangesEligibility() = runBlocking {
        val file = File(temp.root, "connections.json")
        val store = ConnectionStore(file)
        store.upsert(connection("a", host = "192.168.1.30"))
        store.upsert(connection("b", host = "192.168.1.31"))
        assertTrue(AlertSettings.shouldRunService(store.state.value.connections))
        assertEquals(listOf("b", "a"), AlertSettings.alertConnections(store.state.value.connections).sortedByDescending { it.id }.map { it.id })

        store.setAlertsEnabled("a", false)
        assertEquals(listOf("b"), AlertSettings.alertConnections(store.state.value.connections).map { it.id })
        assertTrue(AlertSettings.shouldRunService(store.state.value.connections))

        val reloaded = ConnectionStore(file).apply { ensureLoaded() }
        assertFalse(reloaded.state.value.connections.first { it.id == "a" }.alertsEnabled)
        assertTrue(reloaded.state.value.connections.first { it.id == "b" }.alertsEnabled)
        assertEquals(listOf("b"), AlertSettings.alertConnections(reloaded.state.value.connections).map { it.id })

        store.setAlertsEnabled("b", false)
        assertFalse(AlertSettings.shouldRunService(store.state.value.connections))
        assertEquals(0, AlertSettings.alertsOnCount(store.state.value.connections))

        store.setAlertsEnabled("b", true)
        assertTrue(AlertSettings.shouldRunService(store.state.value.connections))
        assertEquals(listOf("b"), AlertSettings.alertConnections(store.state.value.connections).map { it.id })

        // Toggling an unknown connection changes nothing.
        store.setAlertsEnabled("missing", false)
        assertTrue(AlertSettings.shouldRunService(store.state.value.connections))
    }

    @Test
    fun connectionWithoutSavedPinNeverCountsForAlertsEvenWhenToggledOn() = runBlocking {
        val store = ConnectionStore(File(temp.root, "connections.json"))
        store.upsert(connection("a", alertsEnabled = true, pinSaved = false))
        assertFalse(AlertSettings.shouldRunService(store.state.value.connections))
        assertEquals(1, AlertSettings.alertsOnCount(store.state.value.connections))
        assertTrue(store.setAlertsEnabled("a", true).connections.single().alertsEnabled)
        assertFalse(AlertSettings.shouldRunService(store.state.value.connections))
    }
}
