package dev.agentlan.mobile.ui.chats

import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostInfo
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.session.ConnectionPhase
import dev.agentlan.mobile.support.TestCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatListModelsTest {

    private fun session(
        id: String,
        title: String = "Chat $id",
        updatedAt: Long = 0L,
        pinned: Boolean = false,
        archived: Boolean = false,
        running: Boolean = false,
        pendingInteractions: Int = 0,
    ) = SessionSummary(
        id = id,
        title = title,
        createdAt = 1,
        updatedAt = updatedAt,
        pinned = pinned,
        archived = archived,
        running = running,
        pendingInteractions = pendingInteractions,
    )

    private val sessions = listOf(
        session("a", updatedAt = 10),
        session("b", updatedAt = 30, pinned = true),
        session("c", updatedAt = 20, pinned = true),
        session("d", updatedAt = 40, archived = true),
        session("e", updatedAt = 50, archived = true, pinned = true),
        session("f", updatedAt = 60),
    )

    @Test
    fun groupsPinnedChatsArchivedChatsAndActiveChatsByCapability() {
        val sections = groupSessions(sessions, TestCapabilities.full)
        assertEquals(listOf("b", "c"), sections.pinned.map { it.id })
        assertEquals(listOf("f", "a"), sections.chats.map { it.id })
        assertEquals(listOf("e", "d"), sections.archived.map { it.id })
        assertEquals(6, sections.total)
        assertFalse(sections.isEmpty)
    }

    @Test
    fun withoutPinAndArchiveCapabilitiesNoSectionIsCreatedAndNoChatIsHidden() {
        val sections = groupSessions(sessions, TestCapabilities.piLike)
        assertTrue(sections.pinned.isEmpty())
        assertTrue(sections.archived.isEmpty())
        assertEquals(listOf("f", "e", "d", "b", "c", "a"), sections.chats.map { it.id })
        assertEquals(6, sections.total)
    }

    @Test
    fun pinOnlyHostShowsPinnedSectionAndKeepsArchivedFlagsVisibleAsChats() {
        val sections = groupSessions(sessions, TestCapabilities.full.copy(archive = false))
        assertEquals(listOf("e", "b", "c"), sections.pinned.map { it.id })
        assertEquals(listOf("f", "d", "a"), sections.chats.map { it.id })
        assertTrue(sections.archived.isEmpty())
    }

    @Test
    fun archiveOnlyHostShowsArchivedSectionAndIgnoresPinnedFlags() {
        val sections = groupSessions(sessions, TestCapabilities.full.copy(pin = false))
        assertTrue(sections.pinned.isEmpty())
        assertEquals(listOf("f", "b", "c", "a"), sections.chats.map { it.id })
        assertEquals(listOf("e", "d"), sections.archived.map { it.id })
    }

    @Test
    fun emptyInputProducesEmptySections() {
        val sections = groupSessions(emptyList(), TestCapabilities.full)
        assertTrue(sections.isEmpty)
        assertEquals(0, sections.total)
    }

    @Test
    fun menuActionsFollowCapabilitiesOnly() {
        val normal = session("n")
        val pinned = session("p", pinned = true)
        val archived = session("r", archived = true)
        val both = session("b", pinned = true, archived = true)

        assertEquals(
            listOf(SessionAction.RENAME, SessionAction.PIN, SessionAction.ARCHIVE, SessionAction.DELETE),
            sessionMenuActions(TestCapabilities.full, normal),
        )
        assertEquals(
            listOf(SessionAction.RENAME, SessionAction.UNPIN, SessionAction.ARCHIVE, SessionAction.DELETE),
            sessionMenuActions(TestCapabilities.full, pinned),
        )
        assertEquals(
            listOf(SessionAction.RENAME, SessionAction.PIN, SessionAction.UNARCHIVE, SessionAction.DELETE),
            sessionMenuActions(TestCapabilities.full, archived),
        )
        assertEquals(
            listOf(SessionAction.RENAME, SessionAction.UNPIN, SessionAction.UNARCHIVE, SessionAction.DELETE),
            sessionMenuActions(TestCapabilities.full, both),
        )

        // Pi-like: rename/delete everywhere, no pin/archive entries at all.
        for (session in listOf(normal, pinned, archived, both)) {
            assertEquals(
                listOf(SessionAction.RENAME, SessionAction.DELETE),
                sessionMenuActions(TestCapabilities.piLike, session),
            )
        }

        // Capability combinations in any order produce only the matching actions.
        assertEquals(
            listOf(SessionAction.PIN),
            sessionMenuActions(dev.agentlan.mobile.proto.Capabilities(pin = true), normal),
        )
        assertEquals(
            listOf(SessionAction.RENAME, SessionAction.DELETE),
            sessionMenuActions(dev.agentlan.mobile.proto.Capabilities(rename = true, delete = true), normal),
        )
        assertTrue(sessionMenuActions(TestCapabilities.none, normal).isEmpty())
    }

    @Test
    fun actionLabelsAreUserFacing() {
        assertEquals("Rename", actionLabel(SessionAction.RENAME))
        assertEquals("Pin", actionLabel(SessionAction.PIN))
        assertEquals("Unpin", actionLabel(SessionAction.UNPIN))
        assertEquals("Archive", actionLabel(SessionAction.ARCHIVE))
        assertEquals("Unarchive", actionLabel(SessionAction.UNARCHIVE))
        assertEquals("Delete", actionLabel(SessionAction.DELETE))
    }

    @Test
    fun connectionUiMapsRuntimePhases() {
        assertTrue(connectionUi(ConnectionPhase.Online(HelloMessage(), HostInfo())) is ChatConnectionUi.Online)
        assertEquals(ChatConnectionUi.Offline("No route"), connectionUi(ConnectionPhase.Offline("No route", everOnline = true)))
        assertEquals(ChatConnectionUi.AuthProblem("PIN needed"), connectionUi(ConnectionPhase.AuthProblem("PIN needed")))
        assertEquals(ChatConnectionUi.Connecting, connectionUi(ConnectionPhase.Connecting))
        assertEquals(ChatConnectionUi.Connecting, connectionUi(ConnectionPhase.Authenticating))
        assertEquals(ChatConnectionUi.Connecting, connectionUi(ConnectionPhase.Idle))
        // Unsupported/Incompatible are rendered by the container, not the list content.
        assertEquals(ChatConnectionUi.Connecting, connectionUi(ConnectionPhase.Unsupported("future", "Host")))
        assertEquals(ChatConnectionUi.Connecting, connectionUi(ConnectionPhase.Incompatible("protocol 2")))
    }

    @Test
    fun stateHelpersReflectSearchAndOnlineState() {
        val searching = ChatListState(
            query = "bug",
            connection = ChatConnectionUi.Online,
            sessions = listOf(session("a")),
        )
        assertTrue(searching.showingSearch)
        assertTrue(searching.hasSessions)
        assertTrue(searching.online)
        assertFalse(ChatListState(query = "  ").showingSearch)
        assertFalse(ChatListState(connection = ChatConnectionUi.Offline("x")).online)
    }
}
