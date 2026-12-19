package dev.agentlan.mobile.ui.workspaces

import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.proto.BrowseResult
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.Workspace
import dev.agentlan.mobile.proto.WorkspaceEntry
import dev.agentlan.mobile.support.ScriptedTransport
import dev.agentlan.mobile.support.TestCapabilities
import dev.agentlan.mobile.support.jsonObjectOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkspacePickerControllerTest {

    private lateinit var transport: ScriptedTransport
    private lateinit var commands: HostCommands
    private lateinit var controller: WorkspacePickerController

    @Before
    fun setUp() {
        transport = ScriptedTransport()
        commands = HostCommands(transport)
        controller = WorkspacePickerController(commands)
    }

    private fun workspace(id: String, name: String, exists: Boolean = true) =
        Workspace(id = id, name = name, path = id, known = true, exists = exists)

    private fun entry(name: String, path: String, isDirectory: Boolean = true) =
        WorkspaceEntry(name = name, path = path, isDirectory = isDirectory)

    private fun listOk(vararg workspaces: Workspace): HostResult<JsonObject> = HostResult.Ok(
        jsonObjectOf("""{"workspaces":[${workspaces.joinToString(",") { ProtocolJson.encodeToString(Workspace.serializer(), it) }}]}"""),
    )

    private fun browseOk(result: BrowseResult): HostResult<JsonObject> =
        HostResult.Ok(jsonObjectOf(ProtocolJson.encodeToString(BrowseResult.serializer(), result)))

    private fun sessionOk(session: SessionSummary): HostResult<JsonObject> = HostResult.Ok(
        jsonObjectOf("""{"session":${ProtocolJson.encodeToString(SessionSummary.serializer(), session)}}"""),
    )

    private fun respondWith(vararg handlers: Pair<String, (JsonObject?) -> HostResult<JsonObject>>) {
        val map = handlers.toMap()
        transport.responder = { command, params ->
            map[command]?.invoke(params) ?: HostResult.Err("bad-request", "Unknown command: $command")
        }
    }

    @Test
    fun loadListsKnownWorkspacesAndBrowsesFromTheRootWhenSupported() = runBlocking {
        val site = workspace("/home/me/site", "site")
        val api = workspace("/home/me/api", "api")
        respondWith(
            "workspace.list" to { listOk(site, api) },
            "workspace.browse" to {
                browseOk(
                    BrowseResult(
                        path = "/home/me",
                        parent = null,
                        entries = listOf(entry("projects", "/home/me/projects")),
                        truncated = true,
                    ),
                )
            },
        )
        controller.setCapabilities(TestCapabilities.full)
        controller.load()

        val state = controller.state.value
        assertEquals(listOf("/home/me/site", "/home/me/api"), state.known.map { it.id })
        assertTrue(state.knownLoaded)
        assertFalse(state.knownLoading)
        assertNull(state.knownError)
        assertEquals("/home/me", state.browsePath)
        assertNull(state.browseParent)
        assertEquals(listOf("/home/me/projects"), state.browseEntries.map { it.path })
        assertTrue(state.browseTruncated)
        assertTrue(state.browseLoaded)
        assertFalse(state.browseLoading)
        assertNull(state.browseError)

        assertEquals(listOf("workspace.list", "workspace.browse"), transport.commands())
        assertEquals(jsonObjectOf("{}"), transport.lastParams())
    }

    @Test
    fun withoutBrowseCapabilityOnlyKnownWorkspacesAreLoaded() = runBlocking {
        respondWith(
            "workspace.list" to { listOk(workspace("/home/me/site", "site")) },
            "workspace.browse" to { error("browsing must not be requested without the browse capability") },
        )
        controller.setCapabilities(TestCapabilities.piLike.copy(browse = false))
        controller.load()

        val state = controller.state.value
        assertEquals(listOf("/home/me/site"), state.known.map { it.id })
        assertEquals(listOf("workspace.list"), transport.commands())
        assertFalse(state.browseLoaded)
        assertNull(state.browsePath)

        controller.openBrowse(null)
        assertEquals(listOf("workspace.list"), transport.commands())
        assertEquals("Not supported yet: browsing folders.", controller.state.value.browseError)
    }

    @Test
    fun entersAFolderAndGoesBackUp() = runBlocking {
        val root = BrowseResult(
            path = "/home/me",
            parent = null,
            entries = listOf(entry("projects", "/home/me/projects")),
        )
        val projects = BrowseResult(
            path = "/home/me/projects",
            parent = "/home/me",
            entries = listOf(entry("site", "/home/me/projects/site")),
        )
        respondWith(
            "workspace.list" to { listOk() },
            "workspace.browse" to { params ->
                when (params?.get("path")?.toString()?.trim('"')) {
                    null -> browseOk(root)
                    "/home/me/projects" -> browseOk(projects)
                    "/home/me" -> browseOk(root)
                    else -> HostResult.Err("not-found", "Folder missing.")
                }
            },
        )
        controller.setCapabilities(TestCapabilities.full)
        controller.load()

        controller.enter(entry("projects", "/home/me/projects"))
        assertEquals("/home/me/projects", controller.state.value.browsePath)
        assertEquals("/home/me", controller.state.value.browseParent)
        assertEquals(listOf("/home/me/projects/site"), controller.state.value.browseEntries.map { it.path })
        assertEquals(
            jsonObjectOf("""{"path":"/home/me/projects"}"""),
            transport.lastParams(),
        )

        controller.up()
        assertEquals("/home/me", controller.state.value.browsePath)
        assertNull(controller.state.value.browseParent)
        assertEquals(
            jsonObjectOf("""{"path":"/home/me"}"""),
            transport.lastParams(),
        )
    }

    @Test
    fun enteringFilesAndGoingUpAtTheRootDoNotCallTheHost() = runBlocking {
        respondWith(
            "workspace.list" to { listOk() },
            "workspace.browse" to { browseOk(BrowseResult(path = "/home/me", parent = null)) },
        )
        controller.setCapabilities(TestCapabilities.full)
        controller.load()
        val callsAfterLoad = transport.calls.size

        controller.enter(entry("notes.txt", "/home/me/notes.txt", isDirectory = false))
        controller.up()
        controller.up()

        assertEquals(callsAfterLoad, transport.calls.size)
        assertEquals("/home/me", controller.state.value.browsePath)
        assertNull(controller.state.value.browseParent)
    }

    @Test
    fun browseErrorsAreShownAndRetryableAtTheRequestedPath() = runBlocking {
        var failRoot = true
        respondWith(
            "workspace.list" to { listOk() },
            "workspace.browse" to { params ->
                val path = params?.get("path")?.toString()?.trim('"')
                when {
                    path == null && failRoot -> HostResult.Err("workspace-invalid", "No allowed roots are configured.")
                    path == null -> browseOk(BrowseResult(path = "/home/me", parent = null))
                    path == "/home/me/secret" -> HostResult.Err("workspace-invalid", "That folder is outside the allowed roots.")
                    path == "/home/me/projects" -> browseOk(BrowseResult(path = "/home/me/projects", parent = "/home/me"))
                    else -> HostResult.Err("not-found", "Folder missing.")
                }
            },
        )
        controller.setCapabilities(TestCapabilities.full)
        controller.load()

        var state = controller.state.value
        assertEquals("No allowed roots are configured.", state.browseError)
        assertNull(state.browsePath)
        assertTrue(state.browseLoaded)
        assertFalse(state.browseLoading)
        assertTrue(state.browseEntries.isEmpty())

        // Retry from the root.
        failRoot = false
        controller.openBrowse(state.browsePath)
        state = controller.state.value
        assertNull(state.browseError)
        assertEquals("/home/me", state.browsePath)

        // A rejected path is kept so the error makes sense and Retry re-requests it.
        controller.openBrowse("/home/me/secret")
        state = controller.state.value
        assertEquals("That folder is outside the allowed roots.", state.browseError)
        assertEquals("/home/me/secret", state.browsePath)
        assertTrue(state.browseEntries.isEmpty())
        assertFalse(state.browseLoading)

        controller.openBrowse(state.browsePath)
        assertEquals("/home/me/secret", controller.state.value.browsePath)
        assertEquals("That folder is outside the allowed roots.", controller.state.value.browseError)

        controller.openBrowse("/home/me/projects")
        state = controller.state.value
        assertNull(state.browseError)
        assertEquals("/home/me/projects", state.browsePath)
        assertEquals("/home/me", state.browseParent)
    }

    @Test
    fun knownWorkspaceErrorsAreShown() = runBlocking {
        respondWith("workspace.list" to { HostResult.Err("offline", "Not connected to Desk DSH.") })
        controller.setCapabilities(TestCapabilities.piLike.copy(browse = false))
        controller.load()

        val state = controller.state.value
        assertTrue(state.knownLoaded)
        assertFalse(state.knownLoading)
        assertEquals("Not connected to Desk DSH.", state.knownError)
        assertTrue(state.known.isEmpty())
    }

    @Test
    fun createIsGatedByTheCreateCapability() = runBlocking {
        controller.setCapabilities(TestCapabilities.full.copy(create = false))
        assertNull(controller.create("/home/me/site"))
        assertEquals("Not supported yet: creating chats.", controller.state.value.createError)
        assertTrue(transport.calls.isEmpty())
        assertFalse(controller.state.value.creating)

        controller.clearCreateError()
        assertNull(controller.state.value.createError)
    }

    @Test
    fun createCallsSessionsCreateWithTheChosenWorkspace() = runBlocking {
        val created = SessionSummary(id = "s1", title = "New chat", workspaceId = "/home/me/site", createdAt = 1, updatedAt = 2)
        respondWith("sessions.create" to { sessionOk(created) })
        controller.setCapabilities(TestCapabilities.full)

        val session = controller.create("/home/me/site")
        assertNotNull(session)
        assertEquals("s1", session!!.id)
        assertEquals("/home/me/site", session.workspaceId)
        assertFalse(controller.state.value.creating)
        assertNull(controller.state.value.createError)
        assertEquals("sessions.create", transport.last().command)
        assertEquals(jsonObjectOf("""{"workspaceId":"/home/me/site"}"""), transport.lastParams())
    }

    @Test
    fun createErrorsAreKeptForThePickerAndClearedOnRetry() = runBlocking {
        val created = SessionSummary(id = "s1", title = "New chat", createdAt = 1, updatedAt = 2)
        var fail = true
        respondWith(
            "sessions.create" to {
                if (fail) HostResult.Err("workspace-invalid", "That folder is not allowed.") else sessionOk(created)
            },
        )
        controller.setCapabilities(TestCapabilities.full)

        assertNull(controller.create("/etc"))
        assertEquals("That folder is not allowed.", controller.state.value.createError)
        assertFalse(controller.state.value.creating)

        fail = false
        val session = controller.create("/home/me/site")
        assertEquals("s1", session!!.id)
        assertNull(controller.state.value.createError)
        assertEquals(2, transport.calls.count { it.command == "sessions.create" })
    }

    @Test
    fun resetClearsResultsButKeepsCapabilities() = runBlocking {
        respondWith(
            "workspace.list" to { listOk(workspace("/home/me/site", "site")) },
            "workspace.browse" to { browseOk(BrowseResult(path = "/home/me", parent = null)) },
        )
        controller.setCapabilities(TestCapabilities.full)
        controller.load()
        controller.reset()

        val state = controller.state.value
        assertEquals(TestCapabilities.full, state.capabilities)
        assertTrue(state.known.isEmpty())
        assertFalse(state.knownLoaded)
        assertFalse(state.browseLoaded)
        assertNull(state.browsePath)
        assertNull(state.createError)
        assertTrue(state.browseEntries.isEmpty())
    }
}
