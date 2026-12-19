package dev.agentlan.mobile.data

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

class ConnectionStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun connection(
        id: String,
        name: String = "Desk DSH",
        host: String = "192.168.1.20",
        port: Int = 3083,
        harness: String? = "dsh",
        hostName: String? = "Desk DSH",
        pinSaved: Boolean = true,
        lastUsedAt: Long = 0L,
        createdAt: Long = 1L,
    ) = SavedConnection(
        id = id,
        name = name,
        host = host,
        port = port,
        harness = harness,
        hostName = hostName,
        pinSaved = pinSaved,
        lastUsedAt = lastUsedAt,
        createdAt = createdAt,
    )

    @Test
    fun upsertSelectRemoveAndReload() = runBlocking {
        val file = File(temp.root, "connections.json")
        val store = ConnectionStore(file)
        val first = connection(id = "c1", lastUsedAt = 10)
        val second = connection(id = "c2", name = "Desk Pi", host = "fd00::5", port = 7691, harness = "pi", lastUsedAt = 20)
        store.upsert(first)
        store.upsert(second)
        assertEquals("c2", store.state.value.activeId)
        assertEquals(listOf("c1", "c2"), store.state.value.connections.map { it.id })

        val reloaded = ConnectionStore(file)
        reloaded.ensureLoaded()
        assertEquals(listOf("c1", "c2"), reloaded.state.value.connections.map { it.id })
        assertEquals("c2", reloaded.state.value.activeId)
        assertEquals("http://[fd00::5]:7691", reloaded.state.value.connections[1].baseUrl)
        assertEquals("Desk Pi", reloaded.state.value.connections[1].name)
    }

    @Test
    fun selectingUpdatesLastUsedAndActive() = runBlocking {
        val store = ConnectionStore(File(temp.root, "connections.json"))
        store.upsert(connection("c1", lastUsedAt = 10))
        store.upsert(connection("c2", host = "192.168.1.21", lastUsedAt = 20))
        store.select("c1", now = 500)
        assertEquals("c1", store.state.value.activeId)
        assertEquals(500L, store.state.value.connections.first { it.id == "c1" }.lastUsedAt)
        assertEquals(20L, store.state.value.connections.first { it.id == "c2" }.lastUsedAt)
        // Selecting an unknown id changes nothing.
        store.select("missing", now = 900)
        assertEquals("c1", store.state.value.activeId)
    }

    @Test
    fun handlesLeadingZeroPinAndHostCaseInLookup() = runBlocking {
        val store = ConnectionStore(File(temp.root, "connections.json"))
        store.upsert(connection("c1", name = "Desk", host = "desk.local", port = 7691))
        assertNotNull(store.state.value.findByEndpoint("DESK.LOCAL", 7691))
        assertNull(store.state.value.findByEndpoint("desk.local", 3083))
        assertNull(store.state.value.findByEndpoint("other.local", 7691))
    }

    @Test
    fun removingActiveSelectsMostRecentlyUsedRemaining() = runBlocking {
        val store = ConnectionStore(File(temp.root, "connections.json"))
        store.upsert(connection("c1", host = "192.168.1.10", lastUsedAt = 100))
        store.upsert(connection("c2", host = "192.168.1.11", lastUsedAt = 300))
        store.upsert(connection("c3", host = "192.168.1.12", lastUsedAt = 200))
        store.select("c2", now = 300)
        store.remove("c2")
        assertEquals("c3" to "c3", store.state.value.activeId to store.state.value.active()!!.id)
        store.remove("c3")
        assertEquals("c1", store.state.value.activeId)
        store.remove("c1")
        assertTrue(store.state.value.connections.isEmpty())
        assertNull(store.state.value.activeId)
        assertNull(store.state.value.active())
    }

    @Test
    fun updatesByIdMarkPinSavedAndAlertsToggle() = runBlocking {
        val store = ConnectionStore(File(temp.root, "connections.json"))
        store.upsert(connection("c1", name = "Old", host = "192.168.1.20", port = 3083))
        store.updateById("c1") { it.copy(name = "Renamed", host = "192.168.1.21", port = 7691) }
        store.markPinSaved("c1", false)
        store.setAlertsEnabled("c1", false)
        val updated = store.state.value.connections.first()
        assertEquals("Renamed", updated.name)
        assertEquals("192.168.1.21", updated.host)
        assertEquals(7691, updated.port)
        assertFalse(updated.pinSaved)
        assertFalse(updated.alertsEnabled)
        store.updateById("missing") { it.copy(name = "Never") }
        assertEquals(1, store.state.value.connections.size)
    }

    @Test
    fun upsertingExistingIdReplacesInsteadOfDuplicating() = runBlocking {
        val store = ConnectionStore(File(temp.root, "connections.json"))
        store.upsert(connection("c1", name = "First"))
        store.upsert(connection("c1", name = "Second", host = "192.168.1.30"))
        assertEquals(1, store.state.value.connections.size)
        assertEquals("Second", store.state.value.connections[0].name)
        assertEquals("192.168.1.30", store.state.value.connections[0].host)
    }

    @Test
    fun connectionFileContainsNoSecretsOrCookies() = runBlocking {
        val file = File(temp.root, "connections.json")
        val store = ConnectionStore(file)
        store.upsert(connection("c1", name = "Desk DSH", pinSaved = true))
        val raw = file.readText()
        assertFalse(raw.contains("\"pin\":"))
        assertFalse(raw.contains("cookie", ignoreCase = true))
        assertFalse(raw.contains("session", ignoreCase = true))
        assertFalse(raw.contains("token", ignoreCase = true))
        assertTrue(raw.contains("\"pinSaved\":true"))
        assertTrue(raw.contains("\"name\":\"Desk DSH\""))
        // Only the expected store file exists (atomic write cleaned up its temp file).
        assertEquals(listOf("connections.json"), temp.root.list()!!.toList())
    }

    @Test
    fun corruptFileIsQuarantinedAndReplacedWithEmptyState() = runBlocking {
        val file = File(temp.root, "connections.json")
        file.writeText("{ this is not json")
        val store = ConnectionStore(file)
        val loaded = store.ensureLoaded()
        assertTrue(loaded.connections.isEmpty())
        assertNull(loaded.activeId)
        val names = temp.root.list()!!.toList()
        assertTrue(names.any { it.startsWith("connections.json.corrupt-") })
        // The store remains usable after a corrupt load.
        store.upsert(connection("c1"))
        assertEquals(1, store.state.value.connections.size)
    }

    @Test
    fun invalidAndPublicEndpointsAreDroppedOnLoad() = runBlocking {
        val file = File(temp.root, "connections.json")
        val bad = ConnectionsFile(
            activeId = "bad",
            connections = listOf(
                connection("good", host = "192.168.1.20", port = 3083),
                connection("bad", host = "8.8.8.8", port = 3083),
                connection("overlay", host = "100.64.1.2", port = 3083),
                connection("zeroport", host = "192.168.1.20", port = 0),
                connection("bracket", host = "[fd00::5]", port = 7691),
            ),
        )
        file.writeText(ConnectionCodec.encode(bad))
        val store = ConnectionStore(file)
        val loaded = store.ensureLoaded()
        assertEquals(listOf("good", "bracket"), loaded.connections.map { it.id })
        assertEquals("good", loaded.activeId)
    }

    @Test
    fun duplicateIdsAndBlankNamesAreSanitized() = runBlocking {
        val file = File(temp.root, "connections.json")
        val base = connection("dup", host = "192.168.1.20")
        file.writeText(
            ConnectionCodec.encode(
                ConnectionsFile(
                    connections = listOf(
                        base.copy(name = "  Trimmed  ", host = "192.168.1.20"),
                        base.copy(name = "Duplicate", host = "192.168.1.21"),
                        connection("blank", name = "   ", host = "192.168.1.22"),
                    ),
                ),
            ),
        )
        val store = ConnectionStore(file)
        store.ensureLoaded()
        val loaded = store.state.value.connections
        assertEquals(listOf("dup", "blank"), loaded.map { it.id })
        assertEquals("Trimmed", loaded[0].name)
        assertEquals("192.168.1.22", loaded[1].name)
    }

    @Test
    fun codecRoundTripKeepsAllDisplayFields() {
        val original = ConnectionsFile(
            activeId = "c1",
            connections = listOf(
                SavedConnection(
                    id = "c1", name = "Desk DSH", host = "192.168.1.20", port = 3083,
                    harness = "dsh", hostName = "Desk DSH", pinSaved = true,
                    alertsEnabled = false, lastUsedAt = 111, createdAt = 222,
                ),
            ),
        )
        val encoded = ConnectionCodec.encode(original)
        val decoded = ConnectionCodec.decode(encoded)
        assertEquals(original, decoded)
        assertNull(ConnectionCodec.decode("not json"))
    }

    @Test
    fun savedConnectionEndpointValidation() {
        assertTrue(connection("c1").hasValidEndpoint())
        assertFalse(connection("c1", host = "8.8.8.8").hasValidEndpoint())
        assertFalse(connection("c1", host = "100.64.0.1").hasValidEndpoint())
        assertFalse(connection("c1", port = 0).hasValidEndpoint())
        assertFalse(connection("c1", port = 70000).hasValidEndpoint())
        assertFalse(connection("  ").hasValidEndpoint())
    }
}
