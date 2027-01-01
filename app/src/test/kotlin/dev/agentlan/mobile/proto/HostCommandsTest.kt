package dev.agentlan.mobile.proto

import dev.agentlan.mobile.net.CommandTransport
import dev.agentlan.mobile.net.HostResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostCommandsTest {

    private class RecordingTransport : CommandTransport {
        val calls = mutableListOf<Triple<String, JsonObject?, Long>>()
        var next: HostResult<JsonObject> = HostResult.Ok(JsonObject(emptyMap()))

        override suspend fun send(command: String, params: JsonObject?, timeoutMs: Long): HostResult<JsonObject> {
            calls.add(Triple(command, params, timeoutMs))
            return next
        }

        fun lastCommand(): String = calls.last().first
        fun lastParams(): JsonObject? = calls.last().second
    }

    private fun json(text: String): JsonObject = ProtocolJson.parseToJsonElement(text) as JsonObject

    private fun commands(transport: RecordingTransport) = HostCommands(transport)

    @Test
    fun sessionsListEncodesFilterLimitAndDecodesPage() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(
            json("""{"sessions":[{"id":"s1","title":"A","createdAt":1,"updatedAt":2}],"nextCursor":"n2"}"""),
        )
        val commands = commands(transport)
        val page = (commands.sessionsList() as HostResult.Ok).value
        assertEquals("sessions.list", transport.lastCommand())
        assertEquals(json("""{"filter":"active"}"""), transport.lastParams())
        assertEquals(1, page.sessions.size)
        assertEquals("n2", page.nextCursor)

        commands.sessionsList(filter = "archived", limit = 25, cursor = "c1")
        assertEquals(json("""{"filter":"archived","limit":25,"cursor":"c1"}"""), transport.lastParams())
    }

    @Test
    fun sessionsSearchEncodesQuery() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(
            json("""{"results":[{"session":{"id":"s1","title":"A","createdAt":1,"updatedAt":2},"match":"content","snippet":"hello"}]}"""),
        )
        val results = (commands(transport).sessionsSearch("hello", limit = 10) as HostResult.Ok).value
        assertEquals("sessions.search", transport.lastCommand())
        assertEquals(json("""{"query":"hello","limit":10}"""), transport.lastParams())
        assertEquals("content", results.results[0].match)
        assertEquals("hello", results.results[0].snippet)
    }

    @Test
    fun sessionsCreateEncodesWorkspaceAndDecodesSession() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(json("""{"session":{"id":"s1","title":"New","workspaceId":"/home/me/site","createdAt":1,"updatedAt":2}}"""))
        val session = (commands(transport).sessionsCreate("/home/me/site", title = "New", model = "m1", thinking = "low") as HostResult.Ok).value
        assertEquals("sessions.create", transport.lastCommand())
        assertEquals(
            json("""{"workspaceId":"/home/me/site","title":"New","model":"m1","thinking":"low"}"""),
            transport.lastParams(),
        )
        assertEquals("/home/me/site", session.workspaceId)
    }

    @Test
    fun sessionsOpenDecodesSnapshot() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(
            json(
                """
                {"session":{"id":"s1","title":"Chat","createdAt":1,"updatedAt":2},
                 "transcript":{"items":[{"id":"m1","role":"user","kind":"message","text":"Hi","createdAt":1}]},
                 "pendingInteractions":[{"id":"i1","kind":"confirm","status":"pending"}],
                 "activeRun":{"runId":"r1","startedAt":5}}
                """.trimIndent(),
            ),
        )
        val open = (commands(transport).sessionsOpen("s1") as HostResult.Ok).value
        assertEquals(json("""{"sessionId":"s1"}"""), transport.lastParams())
        assertEquals("Chat", open.session.title)
        assertEquals(1, open.transcript.items.size)
        assertEquals("i1", open.pendingInteractions[0].id)
        assertEquals("r1", open.activeRun!!.runId)
    }

    @Test
    fun sessionMutatorsEncodeBooleanAndStringParams() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(json("""{"session":{"id":"s1","title":"Renamed","createdAt":1,"updatedAt":2}}"""))
        commands(transport).sessionsRename("s1", "Renamed")
        assertEquals("sessions.rename", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1","title":"Renamed"}"""), transport.lastParams())

        transport.next = HostResult.Ok(json("""{"sessionId":"s1","deleted":true}"""))
        val deleted = (commands(transport).sessionsDelete("s1") as HostResult.Ok).value
        assertEquals("sessions.delete", transport.lastCommand())
        assertTrue(deleted.deleted)

        transport.next = HostResult.Ok(json("""{"session":{"id":"s1","title":"X","createdAt":1,"updatedAt":2}}"""))
        commands(transport).sessionsArchive("s1", true)
        assertEquals("sessions.archive", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1","archived":true}"""), transport.lastParams())

        commands(transport).sessionsPin("s1", false)
        assertEquals("sessions.pin", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1","pinned":false}"""), transport.lastParams())
    }

    @Test
    fun sessionPromptEncodesAttachmentsEditAndRetry() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(json("""{"sessionId":"s1","runId":"r1","userItemId":"u1"}"""))
        val commands = commands(transport)
        val prompt = (commands.sessionPrompt("s1", text = "hello", attachments = listOf("up_1", "up_2"), editOf = "m1") as HostResult.Ok).value
        assertEquals("session.prompt", transport.lastCommand())
        assertEquals(
            json("""{"sessionId":"s1","text":"hello","attachments":[{"uploadId":"up_1"},{"uploadId":"up_2"}],"editOf":"m1"}"""),
            transport.lastParams(),
        )
        assertEquals("r1", prompt.runId)
        assertEquals("u1", prompt.userItemId)

        commands.sessionPrompt("s1", retryOf = "m2")
        assertEquals(json("""{"sessionId":"s1","retryOf":"m2"}"""), transport.lastParams())

        commands.sessionPrompt("s1", text = "only text")
        assertEquals(json("""{"sessionId":"s1","text":"only text"}"""), transport.lastParams())
    }

    @Test
    fun sessionPromptDeliveryFieldIsPresentOnlyWhenSupplied() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(json("""{"sessionId":"s1","runId":"r1","userItemId":"u1"}"""))
        val commands = commands(transport)

        // Old request shape: no delivery while idle, editing or retrying.
        val normal = (commands.sessionPrompt("s1", text = "hello") as HostResult.Ok).value
        assertEquals(json("""{"sessionId":"s1","text":"hello"}"""), transport.lastParams())
        assertEquals(false, normal.queued)
        assertEquals(null, normal.delivery)

        commands.sessionPrompt("s1", text = "fixed", editOf = "m1")
        assertEquals(json("""{"sessionId":"s1","text":"fixed","editOf":"m1"}"""), transport.lastParams())
        commands.sessionPrompt("s1", retryOf = "m2")
        assertEquals(json("""{"sessionId":"s1","retryOf":"m2"}"""), transport.lastParams())

        // Follow-up request and additive result fields.
        transport.next = HostResult.Ok(
            json("""{"sessionId":"s1","runId":"r1","userItemId":"u2","queued":true,"delivery":"queue"}"""),
        )
        val queued = (commands.sessionPrompt("s1", text = "later", delivery = "queue") as HostResult.Ok).value
        assertEquals(
            json("""{"sessionId":"s1","text":"later","delivery":"queue"}"""),
            transport.lastParams(),
        )
        assertTrue(queued.queued)
        assertEquals("queue", queued.delivery)
        assertEquals("u2", queued.userItemId)

        transport.next = HostResult.Ok(
            json("""{"sessionId":"s1","runId":"r1","userItemId":"u3","queued":false,"delivery":"steer"}"""),
        )
        val steer = (commands.sessionPrompt("s1", text = "now", delivery = "steer") as HostResult.Ok).value
        assertEquals(
            json("""{"sessionId":"s1","text":"now","delivery":"steer"}"""),
            transport.lastParams(),
        )
        assertEquals(false, steer.queued)
        assertEquals("steer", steer.delivery)
    }

    @Test
    fun sessionStopModelThinkingCommands() = runBlocking {
        val transport = RecordingTransport()
        val commands = commands(transport)
        transport.next = HostResult.Ok(json("""{"sessionId":"s1","stopped":false}"""))
        val stop = (commands.sessionStop("s1") as HostResult.Ok).value
        assertEquals("session.stop", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1"}"""), transport.lastParams())
        assertEquals(false, stop.stopped)

        transport.next = HostResult.Ok(json("""{"session":{"id":"s1","title":"X","createdAt":1,"updatedAt":2,"model":"m2"}}"""))
        val model = (commands.sessionSetModel("s1", "m2") as HostResult.Ok).value
        assertEquals("session.setModel", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1","model":"m2"}"""), transport.lastParams())
        assertEquals("m2", model.model)

        transport.next = HostResult.Ok(json("""{"session":{"id":"s1","title":"X","createdAt":1,"updatedAt":2,"thinking":"high"}}"""))
        val thinking = (commands.sessionSetThinking("s1", "high") as HostResult.Ok).value
        assertEquals("session.setThinking", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1","thinking":"high"}"""), transport.lastParams())
        assertEquals("high", thinking.thinking)
    }

    @Test
    fun sessionAutocompleteEncodesQueryAndDecodesCandidates() = runBlocking {
        val transport = RecordingTransport()
        val commands = commands(transport)
        transport.next = HostResult.Ok(
            json(
                """
                {"sessionId":"s1","trigger":"/","candidates":[
                  {"kind":"skill","name":"code-review","description":"Review the changes.","insertText":"/code-review "},
                  {"kind":"command","name":"skill:pdf-tools","insertText":"/skill:pdf-tools "},
                  {"kind":"futureKind","name":"future-item","description":"Generic candidate","insertText":"/future-item "}
                ]}
                """.trimIndent(),
            ),
        )
        val result = (commands.sessionAutocomplete("s1", "co") as HostResult.Ok).value
        assertEquals("session.autocomplete", transport.lastCommand())
        assertEquals(json("""{"sessionId":"s1","query":"co"}"""), transport.lastParams())
        assertEquals("s1", result.sessionId)
        assertEquals("/", result.trigger)
        assertEquals(listOf("code-review", "skill:pdf-tools", "future-item"), result.candidates.map { it.name })
        assertEquals("skill", result.candidates[0].kind)
        assertEquals("Review the changes.", result.candidates[0].description)
        assertEquals("/code-review ", result.candidates[0].insertText)
        assertEquals(null, result.candidates[1].description)
        // Unknown kinds are preserved verbatim for generic rendering.
        assertEquals("futureKind", result.candidates[2].kind)

        transport.next = HostResult.Ok(json("""{"sessionId":"s1","trigger":"/","candidates":[]}"""))
        val empty = (commands.sessionAutocomplete("s1") as HostResult.Ok).value
        assertEquals(json("""{"sessionId":"s1"}"""), transport.lastParams())
        assertTrue(empty.candidates.isEmpty())

        transport.next = HostResult.Ok(json("""{"sessionId":"s1","trigger":"/","candidates":[]}"""))
        commands.sessionAutocomplete("s1", "")
        assertEquals(json("""{"sessionId":"s1"}"""), transport.lastParams())
    }

    @Test
    fun sessionAutocompleteIncludeCommandsIsEncodedOnlyWhenRequested() = runBlocking {
        val transport = RecordingTransport()
        val commands = commands(transport)
        transport.next = HostResult.Ok(
            json(
                """
                {"sessionId":"s1","trigger":"/","candidates":[
                  {"kind":"command","name":"plan","label":"Plan","description":"Enter or leave plan mode","insertText":"/plan "},
                  {"kind":"skill","name":"code-review","insertText":"/code-review "}
                ]}
                """.trimIndent(),
            ),
        )
        // Omitted include: exact v1.5.1 params (no include key).
        commands.sessionAutocomplete("s1", "pl")
        assertEquals(json("""{"sessionId":"s1","query":"pl"}"""), transport.lastParams())

        // include: ["commands"] is sent only when the caller passes includeCommands.
        val result = (commands.sessionAutocomplete("s1", "pl", includeCommands = true) as HostResult.Ok).value
        assertEquals(json("""{"sessionId":"s1","query":"pl","include":["commands"]}"""), transport.lastParams())
        assertEquals("Plan", result.candidates[0].label)
        assertEquals("/plan ", result.candidates[0].insertText)

        // Empty query with include still omits the query key.
        transport.next = HostResult.Ok(json("""{"sessionId":"s1","trigger":"/","candidates":[]}"""))
        commands.sessionAutocomplete("s1", "", includeCommands = true)
        assertEquals(json("""{"sessionId":"s1","include":["commands"]}"""), transport.lastParams())
    }

    @Test
    fun sessionCommandEncodesLineAttachmentsAndUsesALongTimeout() = runBlocking {
        val transport = RecordingTransport()
        val commands = commands(transport)
        transport.next = HostResult.Ok(
            json("""{"sessionId":"s1","matched":true,"command":{"name":"plan","kind":"success","text":"Plan mode enabled."}}"""),
        )
        val reply = (commands.sessionCommand("s1", "/plan", listOf("up_1", "up_2")) as HostResult.Ok).value
        assertEquals("session.command", transport.lastCommand())
        assertEquals(
            json("""{"sessionId":"s1","line":"/plan","attachments":[{"uploadId":"up_1"},{"uploadId":"up_2"}]}"""),
            transport.lastParams(),
        )
        // /compact runs a model summarization, so the command gets a 120 s timeout.
        assertEquals(120_000L, transport.calls.last().third)
        assertEquals(HostCommands.COMMAND_TIMEOUT_MS, transport.calls.last().third)
        assertTrue(reply.matched)
        assertEquals("plan", reply.command!!.name)
        assertEquals("success", reply.command!!.kind)
        assertEquals("Plan mode enabled.", reply.command!!.text)

        transport.next = HostResult.Ok(json("""{"sessionId":"s1","matched":false}"""))
        val unmatched = (commands.sessionCommand("s1", "/code-review") as HostResult.Ok).value
        assertEquals(json("""{"sessionId":"s1","line":"/code-review"}"""), transport.lastParams())
        assertEquals(false, unmatched.matched)
        assertEquals(null, unmatched.command)

        // A structurally broken reply decodes to the command's protocol error.
        transport.next = HostResult.Ok(json("""{"sessionId":"s1","matched":true,"command":"oops"}"""))
        val malformed = commands.sessionCommand("s1", "/plan")
        assertTrue(malformed is HostResult.Err)
        assertEquals("protocol", (malformed as HostResult.Err).code)
        assertTrue(malformed.message.contains("session.command"))
    }

    @Test
    fun workspaceListAndBrowse() = runBlocking {
        val transport = RecordingTransport()
        val commands = commands(transport)
        transport.next = HostResult.Ok(
            json("""{"workspaces":[{"id":"/home/me/site","name":"site","path":"/home/me/site","known":true,"exists":true}]}"""),
        )
        val workspaces = (commands.workspaceList() as HostResult.Ok).value
        assertEquals("workspace.list", transport.lastCommand())
        assertEquals(null, transport.lastParams())
        assertEquals("/home/me/site", workspaces[0].id)

        transport.next = HostResult.Ok(
            json("""{"path":"/home/me","parent":null,"entries":[{"name":"site","path":"/home/me/site","isDirectory":true}],"truncated":true}"""),
        )
        val browse = (commands.workspaceBrowse() as HostResult.Ok).value
        assertEquals("workspace.browse", transport.lastCommand())
        assertEquals(json("{}"), transport.lastParams())
        assertEquals("/home/me", browse.path)
        assertEquals(true, browse.truncated)
        assertEquals("site", browse.entries[0].name)

        commands.workspaceBrowse("/home/me/projects")
        assertEquals(json("""{"path":"/home/me/projects"}"""), transport.lastParams())
    }

    @Test
    fun interactionsAnswerEncodesAllAnswerShapes() = runBlocking {
        val transport = RecordingTransport()
        val commands = commands(transport)
        transport.next = HostResult.Ok(
            json("""{"sessionId":"s1","interactionId":"i7","status":"answered","answer":{"optionId":"yes"}}"""),
        )
        val result = (commands.interactionsAnswer("s1", "i7", InteractionAnswer(optionId = "yes")) as HostResult.Ok).value
        assertEquals("interactions.answer", transport.lastCommand())
        assertEquals(
            json("""{"sessionId":"s1","interactionId":"i7","answer":{"optionId":"yes"}}"""),
            transport.lastParams(),
        )
        assertEquals("answered", result.status)

        commands.interactionsAnswer("s1", "i8", InteractionAnswer(text = "free form"))
        assertEquals(
            json("""{"sessionId":"s1","interactionId":"i8","answer":{"text":"free form"}}"""),
            transport.lastParams(),
        )

        commands.interactionsAnswer(
            "s1",
            "i9",
            InteractionAnswer(
                answers = listOf(
                    QuestionAnswer(questionId = "q1", optionId = "yes"),
                    QuestionAnswer(questionId = "q2", text = "note"),
                ),
            ),
        )
        assertEquals(
            json("""{"sessionId":"s1","interactionId":"i9","answer":{"answers":[{"questionId":"q1","optionId":"yes"},{"questionId":"q2","text":"note"}]}}"""),
            transport.lastParams(),
        )
    }

    @Test
    fun alertsWatchDecodesSnapshot() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(
            json(
                """
                {"watching":true,
                 "pending":[{"session":{"id":"s1","title":"Chat","createdAt":1,"updatedAt":2},
                             "interaction":{"id":"i1","kind":"confirm","status":"pending"}}],
                 "activeRuns":[{"session":{"id":"s2","title":"Work","createdAt":1,"updatedAt":2},"runId":"r5","startedAt":9}]}
                """.trimIndent(),
            ),
        )
        val snapshot = (commands(transport).alertsWatch() as HostResult.Ok).value
        assertEquals("alerts.watch", transport.lastCommand())
        assertEquals(json("""{"enabled":true}"""), transport.lastParams())
        assertTrue(snapshot.watching)
        assertEquals("i1", snapshot.pending[0].interaction.id)
        assertEquals("Chat", snapshot.pending[0].session.title)
        assertEquals("r5", snapshot.activeRuns[0].runId)

        commands(transport).alertsWatch(enabled = false)
        assertEquals(json("""{"enabled":false}"""), transport.lastParams())
    }

    @Test
    fun hostErrorsPassThroughWithFrozenCodeAndMessage() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Err(
            code = "not-supported",
            message = "Not supported yet: pinning chats.",
        )
        val result = commands(transport).sessionsPin("s1", true)
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("not-supported", error.code)
        assertEquals("Not supported yet: pinning chats.", error.message)
    }

    @Test
    fun malformedHostReplyBecomesProtocolError() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Ok(json("""{"unexpected":true}"""))
        val result = commands(transport).sessionsCreate("/home/me/site")
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("protocol", error.code)
        assertTrue(error.message.contains("sessions.create"))
    }

    @Test
    fun transportTimeoutAndOfflineErrorsArePreserved() = runBlocking {
        val transport = RecordingTransport()
        transport.next = HostResult.Err("offline", "Not connected to Desk DSH.")
        val offline = commands(transport).sessionsList()
        assertEquals("offline", (offline as HostResult.Err).code)

        transport.next = HostResult.Err("timeout", "The host did not answer in 20s.")
        val timeout = commands(transport).sessionsSearch("q")
        assertEquals("timeout", (timeout as HostResult.Err).code)
    }
}
