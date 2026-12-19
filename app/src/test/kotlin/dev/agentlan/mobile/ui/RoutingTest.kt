package dev.agentlan.mobile.ui

import dev.agentlan.mobile.data.ConnectionsFile
import dev.agentlan.mobile.data.SavedConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoutingTest {

    private fun connection(id: String, lastUsedAt: Long, host: String = "192.168.1.20") = SavedConnection(
        id = id,
        name = "Desk $id",
        host = host,
        port = 3083,
        lastUsedAt = lastUsedAt,
    )

    @Test
    fun noSavedConnectionsRoutesToConnect() {
        assertEquals(AppRoute.Connect, initialRoute(ConnectionsFile()))
        assertNull(ConnectionsFile().active())
    }

    @Test
    fun savedConnectionsRouteToTheChatList() {
        val file = ConnectionsFile(connections = listOf(connection("c1", lastUsedAt = 10)))
        assertEquals(AppRoute.Chats, initialRoute(file))
    }

    @Test
    fun chatListOpensTheActiveOrLastUsedConnection() {
        val saved = ConnectionsFile(
            activeId = "c2",
            connections = listOf(
                connection("c1", lastUsedAt = 100),
                connection("c2", lastUsedAt = 50, host = "192.168.1.21"),
                connection("c3", lastUsedAt = 300, host = "192.168.1.22"),
            ),
        )
        assertEquals(AppRoute.Chats, initialRoute(saved))
        assertEquals("c2", saved.active()!!.id)

        val lastUsedOnly = saved.copy(activeId = null)
        assertEquals("c3", lastUsedOnly.active()!!.id)

        val danglingActive = saved.copy(activeId = "missing")
        assertEquals("c3", danglingActive.active()!!.id)
        assertEquals("c3", danglingActive.resolvedActiveId())
    }

    @Test
    fun removingTheOnlyConnectionReturnsToConnect() {
        val afterRemoval = ConnectionsFile(activeId = null, connections = emptyList())
        assertEquals(AppRoute.Connect, initialRoute(afterRemoval))
    }
}
