package dev.agentlan.mobile.data

import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.SessionOpen
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask
import dev.agentlan.mobile.proto.Transcript
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.TurnTiming
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OfflineCacheTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun session(id: String, title: String, updatedAt: Long = 10) = SessionSummary(
        id = id,
        title = title,
        workspaceName = "site",
        createdAt = 1,
        updatedAt = updatedAt,
    )

    private fun item(id: String, text: String, role: String = "assistant") = TranscriptItem(
        id = id,
        role = role,
        kind = "message",
        text = text,
        createdAt = 2,
    )

    private fun open(id: String, title: String, items: List<TranscriptItem>) = SessionOpen(
        session = session(id, title),
        transcript = Transcript(items = items),
        pendingInteractions = listOf(Interaction(id = "i1", kind = "confirm", prompt = "Allow?")),
        activeRun = ActiveRun(runId = "r1", startedAt = 5),
    )

    @Test
    fun sessionListCacheRoundTripsPerConnection() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        assertNull(cache.loadSessionList("c1"))
        cache.saveSessionList("c1", listOf(session("s1", "First"), session("s2", "Second")), now = 1234)
        val loaded = cache.loadSessionList("c1")
        assertNotNull(loaded)
        assertEquals("c1", loaded!!.connectionId)
        assertEquals(listOf("s1", "s2"), loaded.sessions.map { it.id })
        assertEquals("First", loaded.sessions[0].title)
        assertEquals(1234L, loaded.savedAt)
        assertNull(cache.loadSessionList("c2"))

        cache.saveSessionList("c1", listOf(session("s3", "Replacement")), now = 2222)
        assertEquals(listOf("s3"), cache.loadSessionList("c1")!!.sessions.map { it.id })
        assertEquals(2222L, cache.loadSessionList("c1")!!.savedAt)
    }

    @Test
    fun transcriptSnapshotRoundTripsWithPendingAndRunState() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        assertNull(cache.loadTranscript("c1", "s1"))
        val snapshot = OfflineCache.snapshot(
            connectionId = "c1",
            sessionId = "s1",
            open = open(
                "s1",
                "Fix login",
                listOf(
                    item("m1", "Hello", role = "user").copy(
                        turn = TurnTiming(startedAt = 100, endedAt = 6_100, status = "finished"),
                    ),
                    item("m2", "Hi", role = "assistant"),
                ),
            ),
            now = 777,
        )
        cache.saveTranscript(snapshot)
        val loaded = cache.loadTranscript("c1", "s1")
        assertNotNull(loaded)
        assertEquals("c1", loaded!!.connectionId)
        assertEquals("s1", loaded.sessionId)
        assertEquals("Fix login", loaded.session!!.title)
        assertEquals(listOf("m1", "m2"), loaded.items.map { it.id })
        assertEquals("Hi", loaded.items[1].text)
        // Turn timing survives the offline cache so reopened history keeps its duration.
        assertEquals(TurnTiming(startedAt = 100, endedAt = 6_100, status = "finished"), loaded.items[0].turn)
        assertEquals(1, loaded.pendingInteractions.size)
        assertEquals("i1", loaded.pendingInteractions[0].id)
        assertEquals("r1", loaded.activeRun!!.runId)
        assertEquals(777L, loaded.savedAt)
        assertNull(cache.loadTranscript("c1", "s2"))
        assertNull(cache.loadTranscript("c2", "s1"))
    }

    @Test
    fun teamStateRoundTripsInCachedTranscriptAndOldCachesDefaultToNull() = runBlocking {
        val team = TeamState(
            enabled = true,
            teamId = "s1",
            tasks = listOf(
                TeamTask(
                    id = "task-1",
                    revision = 2,
                    subject = "Audit search API",
                    description = "Complete details",
                    status = "in_progress",
                    owner = "reviewer",
                    blockedBy = listOf("task-0"),
                    writeScopes = listOf("hosts/dsh/src"),
                    ready = false,
                    warnings = listOf("write scopes overlap with task-2"),
                ),
            ),
        )
        val cache = OfflineCache(File(temp.root, "offline"))
        val snapshot = OfflineCache.snapshot(
            connectionId = "c1",
            sessionId = "s1",
            open = open("s1", "Team chat", listOf(item("m1", "Hello", role = "user"))).copy(team = team),
            now = 42,
        )
        assertEquals(team, snapshot.team)
        cache.saveTranscript(snapshot)
        val loaded = cache.loadTranscript("c1", "s1")
        assertNotNull(loaded)
        assertEquals(team, loaded!!.team)
        assertEquals("task-1", loaded.team!!.tasks.single().id)
        assertEquals("reviewer", loaded.team!!.tasks.single().owner)
        assertEquals(listOf("write scopes overlap with task-2"), loaded.team!!.tasks.single().warnings)

        // Caches written before v1.6 omit team and decode with null.
        val legacy = ProtocolJson.decodeFromString(
            CachedTranscript.serializer(),
            """{"connectionId":"c1","sessionId":"s1","savedAt":1}""",
        )
        assertNull(legacy.team)
    }

    @Test
    fun listTranscriptsIsNewestFirstAndConnectionScoped() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s1", open("s1", "Old", listOf(item("m1", "a"))), now = 100))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s2", open("s2", "New", listOf(item("m2", "b"))), now = 300))
        cache.saveTranscript(OfflineCache.snapshot("c2", "s9", open("s9", "Other", emptyList()), now = 900))
        val listed = cache.listTranscripts("c1")
        assertEquals(listOf("s2", "s1"), listed.map { it.sessionId })
        assertEquals(listOf("s9"), cache.listTranscripts("c2").map { it.sessionId })
        assertTrue(cache.listTranscripts("missing").isEmpty())
    }

    @Test
    fun draftsPersistIsolateAndClear() = runBlocking {
        val root = File(temp.root, "offline")
        val cache = OfflineCache(root)
        assertNull(cache.loadDraft("c1", "s1"))

        val versionBefore = cache.draftsVersion.value
        cache.saveDraft("c1", "s1", "hello draft", now = 10)
        assertEquals("hello draft", cache.loadDraft("c1", "s1"))
        assertNull(cache.loadDraft("c1", "s2"))
        assertNull(cache.loadDraft("c2", "s1"))
        assertTrue(cache.draftsVersion.value > versionBefore)

        cache.saveDraft("c1", "s2", "second draft", now = 11)
        cache.saveDraft("c2", "s1", "other connection", now = 12)
        assertEquals("hello draft", cache.loadDraft("c1", "s1"))
        assertEquals("second draft", cache.loadDraft("c1", "s2"))
        assertEquals("other connection", cache.loadDraft("c2", "s1"))

        // Drafts survive a new cache instance over the same directory.
        val reopened = OfflineCache(root)
        assertEquals("hello draft", reopened.loadDraft("c1", "s1"))
        assertEquals("other connection", reopened.loadDraft("c2", "s1"))

        // Clearing a draft removes only that draft.
        cache.clearDraft("c1", "s1")
        assertNull(cache.loadDraft("c1", "s1"))
        assertEquals("second draft", cache.loadDraft("c1", "s2"))
        assertEquals("other connection", cache.loadDraft("c2", "s1"))

        // Saving whitespace clears the draft instead of storing it.
        cache.saveDraft("c1", "s2", "   ")
        assertNull(cache.loadDraft("c1", "s2"))

        // Updating a draft replaces the text.
        cache.saveDraft("c1", "s3", "first", now = 20)
        cache.saveDraft("c1", "s3", "edited", now = 21)
        assertEquals("edited", cache.loadDraft("c1", "s3"))
    }

    @Test
    fun clearConnectionDropsOnlyThatConnectionsCache() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        cache.saveSessionList("c1", listOf(session("s1", "One")))
        cache.saveSessionList("c2", listOf(session("s2", "Two")))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s1", open("s1", "One", listOf(item("m1", "a")))))
        cache.saveTranscript(OfflineCache.snapshot("c2", "s2", open("s2", "Two", listOf(item("m2", "b")))))
        cache.saveDraft("c1", "s1", "draft one")
        cache.saveDraft("c2", "s2", "draft two")

        cache.clearConnection("c1")
        assertNull(cache.loadSessionList("c1"))
        assertNull(cache.loadTranscript("c1", "s1"))
        assertNull(cache.loadDraft("c1", "s1"))
        assertTrue(cache.listTranscripts("c1").isEmpty())

        assertNotNull(cache.loadSessionList("c2"))
        assertNotNull(cache.loadTranscript("c2", "s2"))
        assertEquals("draft two", cache.loadDraft("c2", "s2"))
    }

    @Test
    fun corruptCacheEntriesReadAsMissing() = runBlocking {
        val root = File(temp.root, "offline")
        val cache = OfflineCache(root)
        cache.saveSessionList("c1", listOf(session("s1", "One")))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s1", open("s1", "One", listOf(item("m1", "a")))))

        // Corrupt every JSON file under the root.
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".json") }.forEach { it.writeText("{ broken") }
        assertNull(cache.loadSessionList("c1"))
        assertNull(cache.loadTranscript("c1", "s1"))
        assertNull(cache.loadDraft("c1", "s1"))
        assertTrue(cache.listTranscripts("c1").isEmpty())
        // Saving again overwrites the corrupt file.
        cache.saveDraft("c1", "s1", "fresh")
        assertEquals("fresh", cache.loadDraft("c1", "s1"))
    }

    @Test
    fun hostOpaqueIdsNeverEscapeTheCacheDirectory() = runBlocking {
        val root = File(temp.root, "offline")
        val cache = OfflineCache(root)
        val evilSession = "../../../etc/passwd"
        val evilConnection = "../outside"
        val snapshot = OfflineCache.snapshot(evilConnection, evilSession, open(evilSession, "Evil", listOf(item("m1", "x"))), now = 5)
        cache.saveTranscript(snapshot)
        cache.saveDraft(evilConnection, evilSession, "draft")
        cache.saveSessionList(evilConnection, listOf(session("s1", "One")))
        assertEquals(evilSession, cache.loadTranscript(evilConnection, evilSession)!!.sessionId)
        assertEquals("draft", cache.loadDraft(evilConnection, evilSession))
        assertNotNull(cache.loadSessionList(evilConnection))

        val rootPath = root.canonicalPath
        val files = root.walkTopDown().filter { it.isFile }.map { it.canonicalPath }.toList()
        assertTrue(files.isNotEmpty())
        assertTrue(files.all { it.startsWith(rootPath + File.separator) })
        assertTrue(files.none { it.contains("passwd") })
    }

    @Test
    fun cachedTranscriptTitleFallsBackWhenUntitled() {
        val untitled = CachedTranscript(connectionId = "c1", sessionId = "s1", session = session("s1", "   "))
        assertEquals("Chat", untitled.title)
        val titled = CachedTranscript(connectionId = "c1", sessionId = "s1", session = session("s1", "Fix login"))
        assertEquals("Fix login", titled.title)
        assertEquals("Chat", CachedTranscript(connectionId = "c1", sessionId = "s1").title)
    }

    @Test
    fun clearAllRemovesEverything() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        cache.saveSessionList("c1", listOf(session("s1", "One")))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s1", open("s1", "One", emptyList())))
        cache.saveDraft("c1", "s1", "draft")
        cache.clearAll()
        assertNull(cache.loadSessionList("c1"))
        assertNull(cache.loadTranscript("c1", "s1"))
        assertNull(cache.loadDraft("c1", "s1"))
        assertTrue(cache.listTranscripts("c1").isEmpty())
    }

    @Test
    fun sha256NamesAreStableAndSafe() {
        val digest = OfflineCache.sha256Hex("s1")
        assertEquals(64, digest.length)
        assertTrue(digest.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(digest, OfflineCache.sha256Hex("s1"))
        assertTrue(OfflineCache.sha256Hex("s1") != OfflineCache.sha256Hex("s2"))
        assertTrue(OfflineCache.sha256Hex("../../../etc/passwd").all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun sessionListCacheStoresTheCapabilitiesUsedForGrouping() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        val capabilities = Capabilities(pin = true, archive = true, search = true, create = true, rename = true, delete = true)
        cache.saveSessionList("c1", listOf(session("s1", "Pinned", updatedAt = 30).copy(pinned = true)), capabilities, now = 55)
        val loaded = cache.loadSessionList("c1")!!
        assertEquals(capabilities, loaded.capabilities)
        assertEquals(55L, loaded.savedAt)
        // Cached lists saved without capabilities stay null and still decode.
        cache.saveSessionList("c2", listOf(session("x", "X")), now = 1)
        assertNull(cache.loadSessionList("c2")!!.capabilities)
    }

    @Test
    fun lastOpenedIsTrackedPerConnectionAndCleared() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        assertNull(cache.loadLastOpened("c1"))
        cache.saveLastOpened("c1", "s1", now = 10)
        assertEquals("s1", cache.loadLastOpened("c1"))
        assertNull(cache.loadLastOpened("c2"))

        cache.saveLastOpened("c1", "s2", now = 20)
        assertEquals("s2", cache.loadLastOpened("c1"))

        cache.saveLastOpened("c2", "s9", now = 30)
        assertEquals("s9", cache.loadLastOpened("c2"))

        cache.clearConnection("c1")
        assertNull(cache.loadLastOpened("c1"))
        assertEquals("s9", cache.loadLastOpened("c2"))
    }

    @Test
    fun corruptLastOpenedReadsAsMissing() = runBlocking {
        val root = File(temp.root, "offline")
        val cache = OfflineCache(root)
        cache.saveLastOpened("c1", "s1")
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".json") }.forEach { it.writeText("{ broken") }
        assertNull(cache.loadLastOpened("c1"))
        cache.saveLastOpened("c1", "s2")
        assertEquals("s2", cache.loadLastOpened("c1"))
    }

    @Test
    fun deleteTranscriptRemovesOnlyThatTranscriptAndItsLastOpenedPointer() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s1", open("s1", "One", listOf(item("m1", "a")))))
        cache.saveTranscript(OfflineCache.snapshot("c1", "s2", open("s2", "Two", listOf(item("m2", "b")))))
        cache.saveLastOpened("c1", "s1")
        cache.saveDraft("c1", "s1", "draft one")
        cache.saveDraft("c1", "s2", "draft two")

        cache.deleteTranscript("c1", "s1")
        assertNull(cache.loadTranscript("c1", "s1"))
        assertNull(cache.loadLastOpened("c1"))
        assertNotNull(cache.loadTranscript("c1", "s2"))
        assertEquals("draft two", cache.loadDraft("c1", "s2"))
        // Drafts are cleared separately by the caller, not by deleting a transcript cache.
        assertEquals("draft one", cache.loadDraft("c1", "s1"))

        cache.saveLastOpened("c1", "s2")
        cache.deleteTranscript("c1", "s1")
        assertEquals("s2", cache.loadLastOpened("c1"))
        cache.deleteTranscript("c1", "s2")
        assertNull(cache.loadLastOpened("c1"))
        assertNull(cache.loadTranscript("c1", "s2"))
    }

    @Test
    fun loadDraftsListsOnlyNonBlankDraftsForOneConnection() = runBlocking {
        val cache = OfflineCache(File(temp.root, "offline"))
        cache.saveDraft("c1", "s1", "first draft", now = 1)
        cache.saveDraft("c1", "s2", "second draft", now = 2)
        cache.saveDraft("c1", "s3", "   ", now = 3)
        cache.saveDraft("c2", "s1", "other connection", now = 4)
        assertEquals(mapOf("s1" to "first draft", "s2" to "second draft"), cache.loadDrafts("c1"))
        assertEquals(mapOf("s1" to "other connection"), cache.loadDrafts("c2"))
        assertTrue(cache.loadDrafts("missing").isEmpty())

        cache.saveDraft("c1", "s1", "")
        assertEquals(mapOf("s2" to "second draft"), cache.loadDrafts("c1"))
    }
}
