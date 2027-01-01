package dev.agentlan.mobile.ui.chats

import dev.agentlan.mobile.data.CachedTranscript
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.CatalogEvent
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.InteractionEvent
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SearchResultItem
import dev.agentlan.mobile.proto.SessionEvent
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.support.ScriptedTransport
import dev.agentlan.mobile.support.TestCapabilities
import dev.agentlan.mobile.support.jsonObjectOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChatListControllerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var transport: ScriptedTransport
    private lateinit var commands: HostCommands
    private lateinit var cache: OfflineCache
    private var clock = 5_000L

    @Before
    fun setUp() {
        transport = ScriptedTransport()
        commands = HostCommands(transport)
        cache = OfflineCache(File(temp.root, "offline"))
    }

    private fun controller() = ChatListController("c1", commands, cache, now = { clock })

    private fun session(
        id: String,
        title: String = "Chat $id",
        updatedAt: Long = 10,
        pinned: Boolean = false,
        archived: Boolean = false,
        running: Boolean = false,
    ) = SessionSummary(
        id = id,
        title = title,
        workspaceName = "site",
        createdAt = 1,
        updatedAt = updatedAt,
        pinned = pinned,
        archived = archived,
        running = running,
    )

    private fun sessionJson(session: SessionSummary): String =
        ProtocolJson.encodeToString(SessionSummary.serializer(), session)

    private fun sessionsOk(vararg sessions: SessionSummary): HostResult<JsonObject> =
        HostResult.Ok(
            jsonObjectOf("""{"sessions":[${sessions.joinToString(",") { sessionJson(it) }}]}"""),
        )

    private fun sessionOk(session: SessionSummary): HostResult<JsonObject> =
        HostResult.Ok(jsonObjectOf("""{"session":${sessionJson(session)}}"""))

    private fun searchOk(vararg results: SearchResultItem): HostResult<JsonObject> =
        HostResult.Ok(
            jsonObjectOf(
                """{"results":[${results.joinToString(",") { ProtocolJson.encodeToString(SearchResultItem.serializer(), it) }}]}""",
            ),
        )

    private fun respondWith(vararg handlers: Pair<String, (JsonObject?) -> HostResult<JsonObject>>) {
        val map = handlers.toMap()
        transport.responder = { command, params ->
            map[command]?.invoke(params) ?: HostResult.Err("bad-request", "Unknown command: $command")
        }
    }

    private fun searchResult(session: SessionSummary, match: String, snippet: String) =
        SearchResultItem(session = session, match = match, snippet = snippet)

    @Test
    fun refreshLoadsGroupsCachesCapabilitiesAndDrafts() = runBlocking {
        val pinned = session("p1", "Pinned chat", updatedAt = 30, pinned = true)
        val active = session("a1", "Active chat", updatedAt = 20)
        val archived = session("r1", "Archived chat", updatedAt = 10, archived = true)
        respondWith("sessions.list" to { sessionsOk(archived, active, pinned) })
        cache.saveDraft("c1", "a1", "half written", now = 9)

        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        val state = controller.state.value
        assertEquals(listOf("p1"), state.sections.pinned.map { it.id })
        assertEquals(listOf("a1"), state.sections.chats.map { it.id })
        assertEquals(listOf("r1"), state.sections.archived.map { it.id })
        assertEquals(3, state.sessions.size)
        assertEquals(clock, state.cachedAt)
        assertEquals("half written", state.drafts["a1"])
        assertFalse(state.loading)
        assertFalse(state.refreshing)
        assertNull(state.error)

        assertEquals("sessions.list", transport.last().command)
        assertEquals(jsonObjectOf("""{"filter":"all"}"""), transport.lastParams())

        val cached = cache.loadSessionList("c1")!!
        assertEquals(setOf("p1", "a1", "r1"), cached.sessions.map { it.id }.toSet())
        assertEquals(TestCapabilities.full, cached.capabilities)
        assertEquals(clock, cached.savedAt)
    }

    @Test
    fun refreshErrorKeepsPreviouslyLoadedSessions() = runBlocking {
        val active = session("a1", "Active chat")
        respondWith("sessions.list" to { sessionsOk(active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        val firstStamp = controller.state.value.cachedAt

        clock = 9_000L
        transport.responder = { _, _ -> HostResult.Err("offline", "The host went offline.") }
        controller.refresh()

        val state = controller.state.value
        assertEquals("The host went offline.", state.error)
        assertEquals(listOf("a1"), state.sessions.map { it.id })
        assertEquals(firstStamp, state.cachedAt)
        assertFalse(state.loading)
        assertFalse(state.refreshing)
    }

    @Test
    fun refreshIsIgnoredWhileOffline() = runBlocking {
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Offline("No route to host"))
        controller.refresh()
        assertTrue(transport.calls.isEmpty())
        assertFalse(controller.state.value.online)
    }

    @Test
    fun loadCachedRestoresSessionsGroupingCapabilitiesAndDrafts() = runBlocking {
        cache.saveSessionList(
            "c1",
            listOf(
                session("p1", "Pinned", updatedAt = 30, pinned = true),
                session("a1", "Active", updatedAt = 20),
                session("r1", "Archived", updatedAt = 10, archived = true),
            ),
            TestCapabilities.full,
            now = 1_234L,
        )
        cache.saveDraft("c1", "a1", "draft text", now = 2)

        val controller = controller()
        controller.setConnection(ChatConnectionUi.Offline("Host unreachable"))
        controller.loadCached()

        val state = controller.state.value
        assertEquals(setOf("p1", "a1", "r1"), state.sessions.map { it.id }.toSet())
        assertEquals(TestCapabilities.full, state.capabilities)
        assertEquals(listOf("p1"), state.sections.pinned.map { it.id })
        assertEquals(listOf("a1"), state.sections.chats.map { it.id })
        assertEquals(listOf("r1"), state.sections.archived.map { it.id })
        assertEquals(1_234L, state.cachedAt)
        assertEquals("draft text", state.drafts["a1"])
        assertFalse(state.online)
        assertTrue(transport.calls.isEmpty())

        // Runtime capabilities are empty while offline; cached capabilities must survive.
        controller.setCapabilities(TestCapabilities.none)
        assertEquals(TestCapabilities.full, controller.state.value.capabilities)
        assertEquals(listOf("r1"), controller.state.value.sections.archived.map { it.id })
    }

    @Test
    fun loadCachedWithoutCacheLeavesAnEmptyState() = runBlocking {
        val controller = controller()
        controller.setConnection(ChatConnectionUi.Offline("Host unreachable"))
        controller.loadCached()
        val state = controller.state.value
        assertTrue(state.sessions.isEmpty())
        assertTrue(state.sections.isEmpty)
        assertNull(state.cachedAt)
        assertFalse(state.loading)
        assertTrue(state.drafts.isEmpty())
    }

    @Test
    fun catalogEventReplacesCapabilitiesAndRegroupsSections() = runBlocking {
        val pinned = session("p1", "Pinned", updatedAt = 30, pinned = true)
        val active = session("a1", "Active", updatedAt = 20)
        val archived = session("r1", "Archived", updatedAt = 10, archived = true)
        cache.saveSessionList("c1", listOf(pinned, active, archived), TestCapabilities.full, now = 1_234L)
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.loadCached()
        assertEquals(listOf("p1"), controller.state.value.sections.pinned.map { it.id })
        assertEquals(listOf("r1"), controller.state.value.sections.archived.map { it.id })

        controller.onHostEvent(
            CatalogEvent(
                capabilities = TestCapabilities.full.copy(pin = false, archive = false, deliveryTicks = true),
            ),
        )
        val state = controller.state.value
        assertFalse(state.capabilities.pin)
        assertFalse(state.capabilities.archive)
        assertTrue(state.capabilities.deliveryTicks)
        // Without pin/archive capabilities both groups collapse into Chats.
        assertTrue(state.sections.pinned.isEmpty())
        assertTrue(state.sections.archived.isEmpty())
        assertEquals(setOf("p1", "a1", "r1"), state.sections.chats.map { it.id }.toSet())
        assertTrue(transport.calls.isEmpty())

        // An authoritative catalog with all capabilities false is adopted, not
        // replaced by stale cached capabilities.
        controller.onHostEvent(CatalogEvent(capabilities = TestCapabilities.none))
        val noCaps = controller.state.value
        assertEquals(TestCapabilities.none, noCaps.capabilities)
        assertEquals(setOf("p1", "a1", "r1"), noCaps.sections.chats.map { it.id }.toSet())
    }

    @Test
    fun loadCachedKeepsFreshSessionsOverAnOlderCache() = runBlocking {
        val fresh = session("fresh", "From host", updatedAt = 50)
        respondWith("sessions.list" to { sessionsOk(fresh) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        val stamp = controller.state.value.cachedAt

        cache.saveSessionList("c1", listOf(session("older", "Older cache")), TestCapabilities.full, now = 1L)
        clock = 99_000L
        controller.setConnection(ChatConnectionUi.Offline("Connection lost"))
        controller.loadCached()

        assertEquals(listOf("fresh"), controller.state.value.sessions.map { it.id })
        assertEquals(stamp, controller.state.value.cachedAt)
    }

    @Test
    fun setQueryEntersSearchingStateAndBlankClearsIt() {
        val controller = controller()
        controller.setQuery("bug")
        assertEquals("bug", controller.state.value.query)
        assertTrue(controller.state.value.showingSearch)
        assertTrue(controller.state.value.search.searching)
        assertFalse(controller.state.value.search.performed)
        assertTrue(controller.state.value.search.results.isEmpty())

        controller.setQuery("")
        assertEquals("", controller.state.value.query)
        assertEquals(SearchState(), controller.state.value.search)
        assertFalse(controller.state.value.showingSearch)
    }

    @Test
    fun searchCallsTheHostWithTheTrimmedQuery() = runBlocking {
        val found = session("s1", "Fix login bug")
        respondWith("sessions.search" to { searchOk(searchResult(found, "content", "…login error…")) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.setQuery("  bug  ")
        controller.search("  bug  ")

        val state = controller.state.value
        assertEquals("  bug  ", state.query)
        assertEquals(1, state.search.results.size)
        assertEquals("s1", state.search.results[0].session.id)
        assertEquals("content", state.search.results[0].match)
        assertEquals("…login error…", state.search.results[0].snippet)
        assertTrue(state.search.performed)
        assertFalse(state.search.searching)
        assertNull(state.search.error)

        assertEquals("sessions.search", transport.last().command)
        assertEquals(jsonObjectOf("""{"query":"bug"}"""), transport.lastParams())
    }

    @Test
    fun searchIsGatedByTheSearchCapability() = runBlocking {
        val controller = controller()
        controller.setCapabilities(TestCapabilities.none)
        controller.setConnection(ChatConnectionUi.Online)
        controller.setQuery("bug")
        controller.search("bug")

        assertTrue(transport.calls.isEmpty())
        val search = controller.state.value.search
        assertTrue(search.performed)
        assertFalse(search.searching)
        assertEquals("Not supported yet: searching chats.", search.error)
        assertTrue(search.results.isEmpty())
    }

    @Test
    fun searchShowsHostErrorsAndCanBeRetried() = runBlocking {
        respondWith("sessions.search" to { HostResult.Err("offline", "Not connected to Desk DSH.") })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.setQuery("bug")
        controller.search("bug")

        val failed = controller.state.value.search
        assertEquals("Not connected to Desk DSH.", failed.error)
        assertTrue(failed.performed)
        assertFalse(failed.searching)
        assertTrue(failed.results.isEmpty())

        val found = session("s1", "Bug")
        transport.responder = { _, _ -> searchOk(searchResult(found, "title", "Bug")) }
        controller.search("bug")
        assertNull(controller.state.value.search.error)
        assertEquals(listOf("s1"), controller.state.value.search.results.map { it.session.id })
    }

    @Test
    fun blankSearchClearsResultsWithoutCallingTheHost() = runBlocking {
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.setQuery("")
        controller.search("")
        controller.search("   ")

        assertTrue(transport.calls.isEmpty())
        assertEquals(SearchState(), controller.state.value.search)
    }

    @Test
    fun staleSearchResponsesCannotReplaceANewerQuery() = runBlocking {
        val gate = CompletableDeferred<HostResult<JsonObject>>()
        val oldFound = session("old", "Old result")
        transport.responder = { command, _ ->
            if (command == "sessions.search") gate.await() else HostResult.Ok(JsonObject(emptyMap()))
        }
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)

        controller.setQuery("old")
        val firstSearch = async(Dispatchers.Default) { controller.search("old") }
        withTimeout(2_000) {
            while (transport.calls.none { it.command == "sessions.search" }) delay(5)
        }
        // The user types a new query while the old search is still in flight.
        controller.setQuery("new")
        gate.complete(searchOk(searchResult(oldFound, "title", "Old result")))
        firstSearch.await()

        val staleState = controller.state.value
        assertEquals("new", staleState.query)
        assertTrue("stale results must be dropped", staleState.search.results.isEmpty())
        assertTrue(staleState.search.searching)

        val newFound = session("new", "New result")
        transport.responder = { _, _ -> searchOk(searchResult(newFound, "title", "New result")) }
        controller.search("new")
        assertEquals(listOf("new"), controller.state.value.search.results.map { it.session.id })
        assertFalse(controller.state.value.search.searching)
        assertTrue(controller.state.value.search.performed)
    }

    @Test
    fun renameIsGatedValidatedAndUpdatesTheCache() = runBlocking {
        val original = session("s1", "Old title")
        val renamed = original.copy(title = "New title", updatedAt = 77)
        respondWith(
            "sessions.list" to { sessionsOk(original) },
            "sessions.rename" to { sessionOk(renamed) },
        )
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        controller.setCapabilities(TestCapabilities.full.copy(rename = false))
        assertEquals("Not supported yet: renaming chats.", controller.rename("s1", "New title"))
        assertTrue(transport.calls.none { it.command == "sessions.rename" })

        controller.setCapabilities(TestCapabilities.full)
        assertEquals("Enter a name for this chat.", controller.rename("s1", "   "))
        assertEquals("Use at most 512 characters.", controller.rename("s1", "x".repeat(513)))
        assertTrue(transport.calls.none { it.command == "sessions.rename" })

        assertNull(controller.rename("s1", "  New title  "))
        assertEquals("New title", controller.state.value.sessions.single().title)
        assertEquals("sessions.rename", transport.last().command)
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","title":"New title"}"""),
            transport.lastParams(),
        )
        assertEquals("New title", cache.loadSessionList("c1")!!.sessions.single().title)

        transport.responder = { _, _ -> HostResult.Err("not-found", "Unknown chat.") }
        assertEquals("Unknown chat.", controller.rename("s1", "Again"))
    }

    @Test
    fun deleteIsGatedAndClearsSessionsCachesAndDrafts() = runBlocking {
        val keep = session("k1", "Keep", updatedAt = 20)
        val gone = session("g1", "Gone", updatedAt = 10)
        respondWith(
            "sessions.list" to { sessionsOk(keep, gone) },
            "sessions.delete" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"g1","deleted":true}""")) },
        )
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        cache.saveTranscript(CachedTranscript("c1", "g1", gone, savedAt = 1))
        cache.saveTranscript(CachedTranscript("c1", "k1", keep, savedAt = 1))
        cache.saveDraft("c1", "g1", "draft for gone")
        cache.saveDraft("c1", "k1", "draft for keep")
        controller.loadDrafts()
        assertEquals(setOf("g1", "k1"), controller.state.value.drafts.keys)

        controller.setCapabilities(TestCapabilities.full.copy(delete = false))
        assertEquals("Not supported yet: deleting chats.", controller.delete("g1"))
        assertTrue(transport.calls.none { it.command == "sessions.delete" })

        controller.setCapabilities(TestCapabilities.full)
        assertNull(controller.delete("g1"))
        assertEquals(listOf("k1"), controller.state.value.sessions.map { it.id })
        assertFalse(controller.state.value.drafts.containsKey("g1"))
        assertNull(cache.loadTranscript("c1", "g1"))
        assertNull(cache.loadDraft("c1", "g1"))
        assertNotNull(cache.loadTranscript("c1", "k1"))
        assertEquals("draft for keep", cache.loadDraft("c1", "k1"))
        assertEquals(listOf("k1"), cache.loadSessionList("c1")!!.sessions.map { it.id })

        transport.responder = { _, _ -> HostResult.Err("not-found", "Unknown chat.") }
        assertEquals("Unknown chat.", controller.delete("missing"))
    }

    @Test
    fun pinAndArchiveAreGatedAndMoveChatsBetweenSections() = runBlocking {
        val base = session("s1", "Chat", updatedAt = 10)
        val pinned = base.copy(pinned = true)
        val archived = base.copy(pinned = true, archived = true)
        respondWith(
            "sessions.list" to { sessionsOk(base) },
            "sessions.pin" to { sessionOk(pinned) },
            "sessions.archive" to { sessionOk(archived) },
        )
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        controller.setCapabilities(TestCapabilities.full.copy(pin = false))
        assertEquals("Not supported yet: pinning chats.", controller.setPinned("s1", true))
        assertTrue(transport.calls.none { it.command == "sessions.pin" })

        controller.setCapabilities(TestCapabilities.full)
        assertNull(controller.setPinned("s1", true))
        assertEquals("sessions.pin", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1","pinned":true}"""), transport.lastParams())
        assertEquals(listOf("s1"), controller.state.value.sections.pinned.map { it.id })
        assertTrue(controller.state.value.sections.chats.isEmpty())
        assertTrue(cache.loadSessionList("c1")!!.sessions.single().pinned)

        controller.setCapabilities(TestCapabilities.full.copy(archive = false))
        assertEquals("Not supported yet: archiving chats.", controller.setArchived("s1", true))
        assertTrue(transport.calls.none { it.command == "sessions.archive" })

        controller.setCapabilities(TestCapabilities.full)
        assertNull(controller.setArchived("s1", true))
        assertEquals("sessions.archive", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1","archived":true}"""), transport.lastParams())
        assertTrue(controller.state.value.sections.pinned.isEmpty())
        assertTrue(controller.state.value.sections.chats.isEmpty())
        assertEquals(listOf("s1"), controller.state.value.sections.archived.map { it.id })
        assertTrue(cache.loadSessionList("c1")!!.sessions.single().archived)

        transport.responder = { _, _ -> HostResult.Err("not-supported", "Not supported yet: pinning chats.") }
        assertEquals("Not supported yet: pinning chats.", controller.setPinned("s1", false))
    }

    @Test
    fun hostEventsUpdateRenameAndDeleteSessionsLive() = runBlocking {
        val first = session("s1", "Old title", updatedAt = 10)
        val second = session("s2", "Other chat", updatedAt = 20)
        respondWith("sessions.list" to { sessionsOk(first, second) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        cache.saveTranscript(CachedTranscript("c1", "s1", first, savedAt = 1))
        cache.saveTranscript(CachedTranscript("c1", "s2", second, savedAt = 1))
        cache.saveDraft("c1", "s1", "draft")
        cache.saveDraft("c1", "s2", "keep me")
        controller.loadDrafts()

        val renamed = first.copy(title = "Renamed from desktop", updatedAt = 99)
        controller.onHostEvent(SessionEvent("updated", "s1", renamed))
        assertEquals("Renamed from desktop", controller.state.value.sessions.first { it.id == "s1" }.title)
        assertEquals("Renamed from desktop", cache.loadSessionList("c1")!!.sessions.first { it.id == "s1" }.title)

        controller.onHostEvent(SessionEvent("deleted", "s1", null))
        assertEquals(listOf("s2"), controller.state.value.sessions.map { it.id })
        assertNull(cache.loadTranscript("c1", "s1"))
        assertNull(cache.loadDraft("c1", "s1"))
        assertNotNull(cache.loadTranscript("c1", "s2"))
        assertEquals("keep me", cache.loadDraft("c1", "s2"))
        assertEquals(listOf("s2"), cache.loadSessionList("c1")!!.sessions.map { it.id })
        assertFalse(controller.state.value.drafts.containsKey("s1"))

        // A chat created elsewhere appears on the list when its updated event arrives.
        val created = session("s3", "New from desktop", updatedAt = 120)
        controller.onHostEvent(SessionEvent("updated", "s3", created))
        assertTrue(controller.state.value.sessions.any { it.id == "s3" })
        assertTrue(cache.loadSessionList("c1")!!.sessions.any { it.id == "s3" })

        // Unrelated events are ignored.
        val before = controller.state.value.sessions
        controller.onHostEvent(InteractionEvent("s2", "requested", null))
        assertEquals(before, controller.state.value.sessions)
    }

    @Test
    fun sessionCreatedFromPickerIsAddedToTheTopOfTheList() = runBlocking {
        val existing = session("old", "Existing", updatedAt = 10)
        respondWith("sessions.list" to { sessionsOk(existing) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        val created = session("new", "New chat", updatedAt = 50)
        controller.onSessionCreated(created)
        assertEquals(setOf("old", "new"), controller.state.value.sessions.map { it.id }.toSet())
        assertEquals("New chat", controller.state.value.sections.chats.first().title)
        assertTrue(cache.loadSessionList("c1")!!.sessions.any { it.id == "new" })

        // A second summary for the same id replaces instead of duplicating.
        controller.onSessionCreated(created.copy(title = "Renamed later"))
        assertEquals(2, controller.state.value.sessions.size)
        assertEquals("Renamed later", controller.state.value.sessions.first { it.id == "new" }.title)
    }

    @Test
    fun terminalRunRefreshesDerivedTitlesInTheList() = runBlocking {
        val untitled = session("s1", "Untitled chat", updatedAt = 10)
        respondWith("sessions.list" to { sessionsOk(untitled) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        // DSH-style: the terminal run event carries the refreshed summary.
        val dshDerived = session("s1", "DSH derived title", updatedAt = 20)
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "finished", session = dshDerived))
        assertEquals("DSH derived title", controller.state.value.sessions.first { it.id == "s1" }.title)
        assertEquals("DSH derived title", cache.loadSessionList("c1")!!.sessions.first { it.id == "s1" }.title)

        // Pi-style: no summary on the event, so the controller reloads the list once.
        val piDerived = session("s1", "Pi derived title", updatedAt = 30)
        transport.responder = { command, _ ->
            if (command == "sessions.list") sessionsOk(piDerived) else HostResult.Err("bad-request", "Unexpected: $command")
        }
        clock = 6_000L
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r2", status = "finished"))
        assertEquals("Pi derived title", controller.state.value.sessions.first { it.id == "s1" }.title)
        assertEquals("Pi derived title", cache.loadSessionList("c1")!!.sessions.first { it.id == "s1" }.title)

        // Non-terminal run events do not refetch or change the list.
        val callsBefore = transport.calls.size
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r3", status = "started"))
        assertEquals(callsBefore, transport.calls.size)
    }

    @Test
    fun draftsAreExposedForTheList() = runBlocking {
        cache.saveDraft("c1", "s1", "draft one", now = 1)
        cache.saveDraft("c1", "s2", "draft two", now = 2)
        cache.saveDraft("c2", "s9", "other connection", now = 3)
        val controller = controller()
        controller.loadDrafts()
        assertEquals(mapOf("s1" to "draft one", "s2" to "draft two"), controller.state.value.drafts)
    }

    @Test
    fun searchResultsFollowRenamesAndDeletes() = runBlocking {
        val found = session("s1", "Fix login bug")
        respondWith(
            "sessions.list" to { sessionsOk(found) },
            "sessions.search" to { searchOk(searchResult(found, "content", "login error")) },
            "sessions.rename" to { sessionOk(found.copy(title = "Renamed bug")) },
            "sessions.delete" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","deleted":true}""")) },
        )
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        controller.setQuery("bug")
        controller.search("bug")
        assertEquals(1, controller.state.value.search.results.size)

        assertNull(controller.rename("s1", "Renamed bug"))
        assertEquals("Renamed bug", controller.state.value.search.results.single().session.title)

        assertNull(controller.delete("s1"))
        assertTrue(controller.state.value.search.results.isEmpty())
    }

    // ---- Working (running) state reconciliation -------------------------------

    @Test
    fun liveFinishedRunClearsWorkingEvenWhenTheAttachedSummaryStillSaysRunning() = runBlocking {
        val active = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        assertTrue(controller.state.value.sessions.single().running)

        // DSH can publish the terminal run before its agent status flips the
        // cached summary, so the event's own summary still says running = true.
        val stale = active.copy(title = "Fix login done", running = true, updatedAt = 30)
        val callsBefore = transport.calls.size
        controller.onHostEvent(
            RunEvent(sessionId = "s1", runId = "r1", status = "finished", endedAt = 40, session = stale),
        )
        val row = controller.state.value.sessions.single()
        assertEquals("Fix login done", row.title)
        assertFalse(row.running)
        assertFalse(cache.loadSessionList("c1")!!.sessions.single().running)
        // The event summary updates the row without another host request.
        assertEquals(callsBefore, transport.calls.size)
    }

    @Test
    fun stoppedAndFailedRunsClearWorkingWithStaleSummaries() = runBlocking {
        val running = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(running) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        for (status in listOf("stopped", "error")) {
            // Restart the row each time so it is Working before the terminal event.
            controller.onHostEvent(RunEvent(sessionId = "s1", runId = "run-$status", status = "started", session = running))
            assertTrue(status, controller.state.value.sessions.single().running)
            controller.onHostEvent(
                RunEvent(
                    sessionId = "s1",
                    runId = "run-$status",
                    status = status,
                    endedAt = 50,
                    session = running.copy(title = "After $status", running = true),
                ),
            )
            assertFalse(status, controller.state.value.sessions.single().running)
            assertFalse(status, cache.loadSessionList("c1")!!.sessions.single().running)
        }
    }

    @Test
    fun aLiveRunStartMarksTheRowWorkingWithoutARefetch() = runBlocking {
        val idle = session("s1", "Fix login", running = false)
        respondWith("sessions.list" to { sessionsOk(idle) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        assertFalse(controller.state.value.sessions.single().running)

        val callsBefore = transport.calls.size
        // Pi-style started event has no embedded summary.
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "started", startedAt = 20))
        assertTrue(controller.state.value.sessions.single().running)
        assertTrue(cache.loadSessionList("c1")!!.sessions.single().running)
        assertEquals(callsBefore, transport.calls.size)
    }

    @Test
    fun aTerminalRunWithoutSummaryForcesTheRefetchedRowSettledEvenIfTheListStillSaysRunning() = runBlocking {
        val active = session("s1", "Fix login", running = true, updatedAt = 10)
        val other = session("s2", "Other chat", running = true, updatedAt = 20)
        respondWith("sessions.list" to { sessionsOk(active, other) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        // Pi-style terminal event: no summary; the list response still reports
        // the finished chat as running, plus a different active chat.
        val staleFinished = session("s1", "Pi derived title", running = true, updatedAt = 30)
        respondWith("sessions.list" to { sessionsOk(staleFinished, other) })
        clock = 6_000L
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "finished", endedAt = 40))
        val rows = controller.state.value.sessions.associateBy { it.id }
        assertEquals("Pi derived title", rows.getValue("s1").title)
        assertFalse(rows.getValue("s1").running)
        assertTrue(rows.getValue("s2").running)
        val cached = cache.loadSessionList("c1")!!.sessions.associateBy { it.id }
        assertFalse(cached.getValue("s1").running)
        assertTrue(cached.getValue("s2").running)
    }

    @Test
    fun aTerminalRunWithoutSummaryStillClearsWorkingWhenTheReloadFails() = runBlocking {
        val active = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        transport.responder = { _, _ -> HostResult.Err("offline", "The host went offline.") }
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "finished"))
        assertFalse(controller.state.value.sessions.single().running)
        assertFalse(cache.loadSessionList("c1")!!.sessions.single().running)
    }

    @Test
    fun historyLoadSettlesAStaleRunningSummaryAndFollowsTheActiveRun() = runBlocking {
        val staleRunning = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(staleRunning) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        assertTrue(controller.state.value.sessions.single().running)

        // sessions.open for a settled chat: activeRun is null even though the
        // summary attached to the history response still says running = true.
        controller.observeHistory("s1", staleRunning.copy(title = "History title"), activeRun = null)
        val settled = controller.state.value.sessions.single()
        assertEquals("History title", settled.title)
        assertFalse(settled.running)
        assertFalse(cache.loadSessionList("c1")!!.sessions.single().running)

        // While a run is active the history activeRun keeps the row Working.
        controller.observeHistory(
            "s1",
            staleRunning.copy(title = "History title", running = false),
            activeRun = ActiveRun("r9", 100),
        )
        assertTrue(controller.state.value.sessions.single().running)
        assertTrue(cache.loadSessionList("c1")!!.sessions.single().running)
    }

    @Test
    fun historyLoadedBeforeTheListIsReadyReconcilesWhenTheCachedListAppears() = runBlocking {
        cache.saveSessionList(
            "c1",
            listOf(session("s1", "Cached title", running = true)),
            TestCapabilities.full,
            now = 100,
        )
        val controller = controller()
        controller.setConnection(ChatConnectionUi.Offline("Host unreachable"))

        // A deep link can load chat history before the cached list is read.
        controller.observeHistory("s1", session("s1", "History title", running = true), activeRun = null)
        assertTrue(controller.state.value.sessions.isEmpty())

        controller.loadCached()
        val row = controller.state.value.sessions.single()
        assertEquals("Cached title", row.title)
        assertFalse(row.running)
    }

    @Test
    fun aStaleSessionUpdatedAfterARunFinishesDoesNotRekindleWorking() = runBlocking {
        val active = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        controller.onHostEvent(
            RunEvent(
                sessionId = "s1",
                runId = "r1",
                status = "finished",
                session = active.copy(title = "Done", running = true),
            ),
        )
        assertFalse(controller.state.value.sessions.single().running)

        // A late catalog/rename summary still carrying running=true must not flip
        // the settled row back to Working until a fresh list refresh says otherwise.
        controller.onHostEvent(SessionEvent("updated", "s1", active.copy(title = "Done again", running = true)))
        val row = controller.state.value.sessions.single()
        assertEquals("Done again", row.title)
        assertFalse(row.running)
        assertFalse(cache.loadSessionList("c1")!!.sessions.single().running)
    }

    @Test
    fun refreshReconcilesWorkingFromTheHostList() = runBlocking {
        val active = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        assertTrue(controller.state.value.sessions.single().running)

        val settled = active.copy(running = false, updatedAt = 30)
        respondWith("sessions.list" to { sessionsOk(settled) })
        controller.refresh()
        assertFalse(controller.state.value.sessions.single().running)
        assertFalse(cache.loadSessionList("c1")!!.sessions.single().running)
    }

    @Test
    fun reconnectRefreshClearsAStaleWorkingRowButKeepsAnActuallyActiveChat() = runBlocking {
        val stale = session("s1", "Settled chat", running = true, updatedAt = 10)
        val active = session("s2", "Running chat", running = true, updatedAt = 20)
        respondWith("sessions.list" to { sessionsOk(stale, active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        // Reconnect: the host now reports s1 settled and s2 still working.
        respondWith("sessions.list" to { sessionsOk(stale.copy(running = false), active) })
        controller.refresh()
        val rows = controller.state.value.sessions.associateBy { it.id }
        assertFalse(rows.getValue("s1").running)
        assertTrue(rows.getValue("s2").running)
    }

    @Test
    fun loadCachedClearsStaleWorkingUntilARefreshConfirmsIt() = runBlocking {
        cache.saveSessionList(
            "c1",
            listOf(session("s1", "Cached running", running = true)),
            TestCapabilities.full,
            now = 100,
        )
        val controller = controller()
        controller.setConnection(ChatConnectionUi.Offline("Host unreachable"))
        controller.loadCached()
        assertFalse(controller.state.value.sessions.single().running)

        // Only a host-confirmed refresh restores Working.
        respondWith("sessions.list" to { sessionsOk(session("s1", "Cached running", running = true)) })
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()
        assertTrue(controller.state.value.sessions.single().running)
    }

    @Test
    fun aTerminalRunDuringAnInFlightRefreshWinsOverTheStaleListResponse() = runBlocking {
        val active = session("s1", "Fix login", running = true)
        respondWith("sessions.list" to { sessionsOk(active) })
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        controller.refresh()

        val gate = CompletableDeferred<HostResult<JsonObject>>()
        transport.responder = { command, _ ->
            if (command == "sessions.list") gate.await() else HostResult.Err("bad-request", "Unexpected: $command")
        }
        val callsBefore = transport.calls.size
        val refresh = async(Dispatchers.Default) { controller.refresh() }
        withTimeout(2_000) {
            while (transport.calls.size <= callsBefore) delay(5)
        }
        // The run finishes while the (stale) list request is still in flight.
        controller.onHostEvent(
            RunEvent(sessionId = "s1", runId = "r1", status = "finished", endedAt = 40, session = active.copy(running = true)),
        )
        gate.complete(sessionsOk(active))
        refresh.await()
        assertFalse(controller.state.value.sessions.single().running)
        assertFalse(cache.loadSessionList("c1")!!.sessions.single().running)
    }

    @Test
    fun concurrentRefreshCallsShareOneInFlightRequest() = runBlocking {
        val gate = CompletableDeferred<HostResult<JsonObject>>()
        transport.responder = { command, _ ->
            if (command == "sessions.list") {
                gate.await()
            } else {
                HostResult.Err("bad-request", "Unexpected: $command")
            }
        }
        val controller = controller()
        controller.setCapabilities(TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Online)
        val first = async(Dispatchers.Default) { controller.refresh() }
        withTimeout(2_000) {
            while (transport.calls.count { it.command == "sessions.list" } < 1) delay(5)
        }
        assertTrue(controller.state.value.refreshing)

        // A second trigger while the request is in flight returns immediately
        // and does not start another network call.
        val second = async(Dispatchers.Default) { controller.refresh() }
        second.await()
        assertEquals(1, transport.calls.count { it.command == "sessions.list" })

        gate.complete(sessionsOk(session("s1", "Fresh chat")))
        first.await()
        val state = controller.state.value
        assertEquals(listOf("s1"), state.sessions.map { it.id })
        assertFalse(state.refreshing)
        assertNull(state.error)
        assertEquals(1, transport.calls.count { it.command == "sessions.list" })
    }
}
