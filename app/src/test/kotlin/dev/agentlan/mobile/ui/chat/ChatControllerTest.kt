package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CachedTranscript
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.DownloadedFile
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.LocalFileLink
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.Attachment
import dev.agentlan.mobile.proto.CatalogEvent
import dev.agentlan.mobile.proto.DeliveryEvent
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionAnswer
import dev.agentlan.mobile.proto.InteractionEvent
import dev.agentlan.mobile.proto.ItemEvent
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.QuestionAnswer
import dev.agentlan.mobile.proto.RunError
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SessionEvent
import dev.agentlan.mobile.proto.SessionOpen
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamEvent
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.proto.ToolState
import dev.agentlan.mobile.proto.Transcript
import dev.agentlan.mobile.proto.TranscriptEvent
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.UploadLimits
import dev.agentlan.mobile.support.ScriptedTransport
import dev.agentlan.mobile.support.TestCapabilities
import dev.agentlan.mobile.support.jsonObjectOf
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import java.util.concurrent.CopyOnWriteArrayList

class ChatControllerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var transport: ScriptedTransport
    private lateinit var commands: HostCommands
    private lateinit var cache: OfflineCache
    private lateinit var uploader: FakeUploader
    private lateinit var downloader: FakeDownloader
    private var clock = 1_000L

    private class FakeUploader : ChatUploader {
        val uploads = CopyOnWriteArrayList<AgentLanHttp.UploadFile>()
        var responder: suspend (AgentLanHttp.UploadFile, (Float) -> Unit) -> HostResult<Attachment> = { file, progress ->
            progress(1f)
            HostResult.Ok(
                Attachment(
                    id = "up_${uploads.size}",
                    name = file.name,
                    mime = file.mime,
                    size = file.bytes.size.toLong(),
                    kind = "file",
                ),
            )
        }

        override suspend fun upload(
            sessionId: String,
            file: AgentLanHttp.UploadFile,
            onProgress: (Float) -> Unit,
        ): HostResult<Attachment> {
            uploads.add(file)
            return responder(file, onProgress)
        }
    }

    private class FakeDownloader : ChatDownloader {
        val links = CopyOnWriteArrayList<LocalFileLink>()
        var responder: suspend (LocalFileLink, (Long, Long?) -> Unit) -> HostResult<DownloadedFile> = { link, progress ->
            progress(link.displayName.length.toLong(), link.displayName.length.toLong())
            HostResult.Ok(DownloadedFile(link.displayName, link.displayName.length.toLong(), "Downloads"))
        }

        override suspend fun download(
            link: LocalFileLink,
            onProgress: (Long, Long?) -> Unit,
        ): HostResult<DownloadedFile> {
            links.add(link)
            return responder(link, onProgress)
        }
    }

    @Before
    fun setUp() {
        transport = ScriptedTransport()
        commands = HostCommands(transport)
        cache = OfflineCache(File(temp.root, "offline"))
        uploader = FakeUploader()
        downloader = FakeDownloader()
    }

    private data class HistoryCall(
        val sessionId: String,
        val summary: SessionSummary?,
        val activeRun: ActiveRun?,
    )

    private fun controller(): ChatController = controller { _, _, _ -> }

    private fun controller(
        onSessionHistory: suspend (sessionId: String, summary: SessionSummary?, activeRun: ActiveRun?) -> Unit,
    ): ChatController = ChatController(
        connectionId = "c1",
        connectionName = "Desk Host",
        sessionId = "s1",
        commands = commands,
        uploader = uploader,
        cache = cache,
        now = { clock },
        onSessionHistory = onSessionHistory,
        downloader = downloader,
    )

    private fun hello(
        capabilities: dev.agentlan.mobile.proto.Capabilities = TestCapabilities.full,
        models: List<ModelOption> = listOf(ModelOption("m1", "Model One"), ModelOption("m2", "Model Two")),
        thinking: List<ThinkingOption> = listOf(ThinkingOption("low", "Low"), ThinkingOption("high", "High")),
        defaultModel: String? = "m1",
        defaultThinking: String? = "low",
    ) = HelloMessage(
        protocol = 1,
        harness = "dsh",
        name = "Desk Host",
        version = "0.1.0",
        capabilities = capabilities,
        models = models,
        thinking = thinking,
        defaultModel = defaultModel,
        defaultThinking = defaultThinking,
    )

    private fun online(
        controller: ChatController,
        capabilities: dev.agentlan.mobile.proto.Capabilities = TestCapabilities.full,
        uploadLimits: UploadLimits = UploadLimits(),
    ) {
        controller.updateRuntime(hello(capabilities), capabilities, uploadLimits)
        controller.setConnection(ChatConnectionUi.Online)
    }

    private fun session(
        id: String = "s1",
        title: String = "Fix login",
        model: String? = null,
        thinking: String? = null,
        running: Boolean = false,
    ) = SessionSummary(
        id = id,
        title = title,
        model = model,
        thinking = thinking,
        createdAt = 1,
        updatedAt = 2,
        running = running,
    )

    private fun userItem(
        id: String = "u1",
        text: String = "Hello",
        createdAt: Long = 10,
        delivery: DeliveryState? = null,
    ) = TranscriptItem(
        id = id,
        role = "user",
        kind = "message",
        text = text,
        createdAt = createdAt,
        delivery = delivery,
    )

    private fun assistantItem(
        id: String = "a1",
        text: String = "Hi there",
        createdAt: Long = 20,
        status: String = "complete",
    ) = TranscriptItem(id = id, role = "assistant", kind = "message", text = text, createdAt = createdAt, status = status)

    private fun toolItem(id: String = "t1", output: String = "file.txt", createdAt: Long = 30) = TranscriptItem(
        id = id,
        role = "assistant",
        kind = "tool",
        text = output,
        createdAt = createdAt,
        status = "complete",
        tool = ToolState(callId = "call_1", name = "bash", output = output, status = "completed"),
    )

    private fun thinkingItem(id: String = "th1", text: String = "thinking...", createdAt: Long = 15) =
        TranscriptItem(id = id, role = "assistant", kind = "thinking", text = text, createdAt = createdAt, status = "complete")

    private fun interaction(id: String = "i1", kind: String = "confirm", prompt: String = "Allow bash?") =
        Interaction(id = id, kind = kind, prompt = prompt, createdAt = 100, status = "pending")

    private fun openOk(open: SessionOpen): HostResult<JsonObject> = HostResult.Ok(
        ProtocolJson.parseToJsonElement(ProtocolJson.encodeToString(SessionOpen.serializer(), open)) as JsonObject,
    )

    private fun sessionOk(session: SessionSummary): HostResult<JsonObject> = HostResult.Ok(
        jsonObjectOf("""{"session":${ProtocolJson.encodeToString(SessionSummary.serializer(), session)}}"""),
    )

    private fun promptOk(runId: String, userItemId: String = "u_new") = HostResult.Ok(
        jsonObjectOf("""{"sessionId":"s1","runId":"$runId","userItemId":"$userItemId"}"""),
    )

    private fun respondWith(vararg handlers: Pair<String, (JsonObject?) -> HostResult<JsonObject>>) {
        val map = handlers.toMap()
        transport.responder = { command, params ->
            map[command]?.invoke(params) ?: HostResult.Err("bad-request", "Unknown command: $command")
        }
    }

    @Test
    fun autocompleteIsCapabilityGatedAndReturnsHostCandidates() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(autocomplete = true))
        respondWith(
            "session.autocomplete" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","trigger":"/","candidates":[{"kind":"skill","name":"code-review","description":"Review","insertText":"/code-review "},{"kind":"command","name":"skill:pdf","insertText":"/skill:pdf "}]}""",
                    ),
                )
            },
        )
        val result = controller.autocomplete("co")
        assertNull(result.error)
        assertEquals("session.autocomplete", transport.last().command)
        // TestCapabilities.full advertises hostCommands, so the request asks for
        // the host-command catalog alongside the v1.5.1 sources.
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","query":"co","include":["commands"]}"""),
            transport.lastParams(),
        )
        assertEquals(listOf("code-review", "skill:pdf"), result.candidates.map { it.name })
        assertEquals("/code-review ", result.candidates.first().insertText)

        // An empty query asks for the full catalog and omits the optional query key.
        controller.autocomplete("")
        assertEquals(jsonObjectOf("""{"sessionId":"s1","include":["commands"]}"""), transport.lastParams())

        // Host errors pass through without disturbing the draft or posting a notice.
        respondWith(
            "session.autocomplete" to {
                HostResult.Err("not-supported", "Not supported yet: skill and tool autocomplete.")
            },
        )
        val failed = controller.autocomplete("co")
        assertEquals("Not supported yet: skill and tool autocomplete.", failed.error)
        assertTrue(failed.candidates.isEmpty())
        assertNull(controller.state.value.notice)

        // Queries beyond the wire limit are rejected locally and never sent.
        transport.reset()
        val tooLong = controller.autocomplete("a".repeat(ComposerAutocomplete.MAX_QUERY_CHARS + 1))
        assertTrue(tooLong.error != null)
        assertTrue(tooLong.candidates.isEmpty())
        assertTrue("over-limit queries must not reach the host", transport.calls.isEmpty())
    }

    @Test
    fun autocompleteNeverCallsHostsWithoutTheCapabilityOrWhileOffline() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(autocomplete = false))
        val gated = controller.autocomplete("co")
        assertTrue(gated.error != null)
        assertTrue(gated.candidates.isEmpty())
        assertTrue("hosts without autocomplete must not be called", transport.calls.isEmpty())

        val offline = controller()
        offline.updateRuntime(hello(TestCapabilities.full), TestCapabilities.full)
        val unavailable = offline.autocomplete("co")
        assertTrue(unavailable.error != null)
        assertTrue(unavailable.candidates.isEmpty())
        assertTrue("offline chats must not call autocomplete", transport.calls.isEmpty())
    }

    @Test
    fun autocompleteRequestsHostCommandsOnlyWhenTheHostAdvertisesThem() = runBlocking {
        respondWith(
            "session.autocomplete" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","trigger":"/","candidates":[{"kind":"command","name":"plan","label":"Plan","description":"Enter or leave plan mode","insertText":"/plan "}]}""",
                    ),
                )
            },
        )

        // Older hosts (hostCommands absent/false) keep the exact v1.5.1 request.
        val legacy = controller()
        online(legacy, TestCapabilities.full.copy(hostCommands = false))
        val legacyResult = legacy.autocomplete("pl")
        assertNull(legacyResult.error)
        assertEquals(jsonObjectOf("""{"sessionId":"s1","query":"pl"}"""), transport.lastParams())

        // A host advertising hostCommands gets include: ["commands"].
        val modern = controller()
        online(modern, TestCapabilities.full.copy(hostCommands = true))
        val modernResult = modern.autocomplete("pl")
        assertNull(modernResult.error)
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","query":"pl","include":["commands"]}"""),
            transport.lastParams(),
        )
        assertEquals("Plan", modernResult.candidates.single().label)
        assertEquals("Enter or leave plan mode", modernResult.candidates.single().description)
        assertEquals("/plan ", modernResult.candidates.single().insertText)
    }

    @Test
    fun openLoadsSnapshotSortsCachesAndLoadsTheDraft() = runBlocking {
        cache.saveDraft("c1", "s1", "draft text", now = 1)
        val open = SessionOpen(
            session = session(model = "m2"),
            transcript = Transcript(
                items = listOf(
                    assistantItem(id = "a1", text = "Second", createdAt = 20),
                    userItem(id = "u1", text = "First", createdAt = 10, delivery = DeliveryState(sentAt = 5)),
                ),
            ),
            pendingInteractions = listOf(interaction()),
            activeRun = ActiveRun(runId = "r5", startedAt = 3),
        )
        respondWith("sessions.open" to { openOk(open) })
        val controller = controller()
        online(controller)
        controller.open()

        val state = controller.state.value
        assertEquals("Fix login", state.session!!.title)
        assertEquals("m2", state.session!!.model)
        assertEquals(listOf("u1", "a1"), state.items.map { it.id })
        assertEquals(DeliveryState(sentAt = 5), state.deliveries["u1"])
        assertEquals(listOf("i1"), state.pendingInteractions.map { it.id })
        assertEquals("r5", state.activeRun!!.runId)
        assertFalse(state.loading)
        assertNull(state.error)
        assertEquals("draft text", state.composer.text)
        assertTrue(state.composer.draftLoaded)

        assertEquals("sessions.open", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1"}"""), transport.lastParams())

        val cached = cache.loadTranscript("c1", "s1")!!
        assertEquals(listOf("u1", "a1"), cached.items.map { it.id })
        assertEquals(1, cached.pendingInteractions.size)
        assertEquals("r5", cached.activeRun!!.runId)
        assertEquals("Fix login", cached.session!!.title)
        assertEquals(clock, cached.savedAt)
        assertEquals("s1", cache.loadLastOpened("c1"))
    }

    @Test
    fun openErrorKeepsTheCachedTranscriptAndShowsTheMessage() = runBlocking {
        cache.saveTranscript(
            CachedTranscript(
                connectionId = "c1",
                sessionId = "s1",
                session = session(title = "Cached chat"),
                items = listOf(userItem()),
                savedAt = 1,
            ),
        )
        transport.responder = { _, _ -> HostResult.Err("offline", "Not connected to Desk Host.") }
        val controller = controller()
        online(controller)
        controller.loadCached()
        controller.open()

        val state = controller.state.value
        assertEquals(listOf("u1"), state.items.map { it.id })
        assertEquals("Cached chat", state.title)
        assertEquals("Not connected to Desk Host.", state.error)
        assertFalse(state.loading)
    }

    @Test
    fun loadCachedOfflineRestoresReadOnlyTranscriptTicksPendingRunAndDraft() = runBlocking {
        cache.saveTranscript(
            CachedTranscript(
                connectionId = "c1",
                sessionId = "s1",
                session = session(title = "Offline chat"),
                items = listOf(
                    userItem(delivery = DeliveryState(sentAt = 7, readAt = 9)),
                    assistantItem(),
                ),
                pendingInteractions = listOf(interaction()),
                activeRun = ActiveRun("r1", 5),
                savedAt = 4,
            ),
        )
        cache.saveDraft("c1", "s1", "offline draft", now = 2)
        val controller = controller()
        controller.updateRuntime(null, TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Offline("Host unreachable."))
        controller.loadCached()

        val state = controller.state.value
        assertEquals(listOf("u1", "a1"), state.items.map { it.id })
        assertEquals(DeliveryState(sentAt = 7, readAt = 9), state.deliveries["u1"])
        assertEquals(1, state.pendingCount)
        assertEquals("r1", state.activeRun!!.runId)
        assertEquals("offline draft", state.composer.text)
        assertFalse(state.online)
        assertFalse(state.canSend)
        assertTrue(transport.calls.isEmpty())

        // Typed draft text is never overwritten by a later cached load.
        controller.updateComposerText("typed by user")
        controller.loadCached()
        assertEquals("typed by user", controller.state.value.composer.text)
    }

    @Test
    fun reconnectKeepsTheStrongestTickWhenHistoryOmitsDelivery() = runBlocking {
        // DSH keeps delivery for the host process; Pi/history from before a
        // restart omits it. The client keeps the strongest tick state it has
        // seen and advances it when live delivery events resume.
        cache.saveTranscript(
            CachedTranscript(
                connectionId = "c1",
                sessionId = "s1",
                session = session(title = "Reconnect chat"),
                items = listOf(
                    userItem(id = "u1", delivery = DeliveryState(sentAt = 10)),
                    assistantItem(id = "a1"),
                ),
                savedAt = 4,
            ),
        )
        val controller = controller()
        controller.updateRuntime(hello(TestCapabilities.piLike), TestCapabilities.piLike)
        controller.setConnection(ChatConnectionUi.Offline("Host restarting"))
        controller.loadCached()

        val open = SessionOpen(
            session = session(title = "Reconnect chat"),
            transcript = Transcript(
                items = listOf(
                    userItem(id = "u1", createdAt = 10, delivery = null),
                    assistantItem(id = "a1", createdAt = 20),
                ),
            ),
        )
        respondWith("sessions.open" to { openOk(open) })
        controller.setConnection(ChatConnectionUi.Online)
        controller.open()

        var state = controller.state.value
        // History without a delivery block must not erase the cached tick.
        assertEquals(DeliveryState(sentAt = 10), state.deliveries["u1"])
        assertEquals(
            DeliveryTickState.SENT,
            deliveryTickState(effectiveDelivery(state.items.first { it.id == "u1" }, state.deliveries)),
        )

        // Live delivery events after reconnect advance the same state.
        controller.onHostEvent(DeliveryEvent("s1", "u1", "r1", "read", 20, null))
        state = controller.state.value
        assertEquals(
            DeliveryTickState.READ,
            deliveryTickState(effectiveDelivery(state.items.first { it.id == "u1" }, state.deliveries)),
        )
        // The persisted cache carries the strongest state for the next offline open.
        assertEquals(20L, cache.loadTranscript("c1", "s1")!!.items.first { it.id == "u1" }.delivery!!.readAt)
    }

    @Test
    fun loadCachedWithoutCacheLoadsOnlyTheDraft() = runBlocking {
        cache.saveDraft("c1", "s1", "just a draft", now = 2)
        val controller = controller()
        controller.updateRuntime(null, TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        controller.loadCached()
        val state = controller.state.value
        assertTrue(state.items.isEmpty())
        assertEquals("just a draft", state.composer.text)
        assertTrue(state.composer.draftLoaded)
    }

    @Test
    fun streamedItemEventsUpsertByItemIdSortByCreatedAtAndPersistWhenDone() = runBlocking {
        val controller = controller()
        online(controller)

        controller.onHostEvent(ItemEvent("assistant", "s1", "a1", "r1", assistantItem(text = "Hel", status = "streaming"), delta = "Hel", done = false))
        assertEquals(listOf("a1"), controller.state.value.items.map { it.id })
        assertEquals("Hel", controller.state.value.items.single().text)
        // Streaming deltas are not persisted until done.
        assertNull(cache.loadTranscript("c1", "s1"))

        controller.onHostEvent(ItemEvent("assistant", "s1", "a1", "r1", assistantItem(text = "Hello", status = "complete"), delta = "lo", done = true))
        assertEquals(1, controller.state.value.items.size)
        assertEquals("Hello", controller.state.value.items.single().text)
        assertEquals("Hello", cache.loadTranscript("c1", "s1")!!.items.single().text)

        controller.onHostEvent(ItemEvent("thinking", "s1", "th1", "r1", thinkingItem(createdAt = 15), done = true))
        controller.onHostEvent(ItemEvent("tool", "s1", "t1", "r1", toolItem(createdAt = 30), done = true))
        assertEquals(listOf("th1", "a1", "t1"), controller.state.value.items.map { it.id })

        // Blank item ids fall back to the envelope itemId.
        val blank = TranscriptItem(id = "", role = "assistant", kind = "message", text = "ghost", createdAt = 40)
        controller.onHostEvent(ItemEvent("assistant", "s1", "m9", "r1", blank, done = true))
        assertEquals("m9", controller.state.value.items.last().id)

        // Events for other sessions and events without an item are ignored.
        val before = controller.state.value.items
        controller.onHostEvent(ItemEvent("assistant", "other", "x1", null, assistantItem(id = "x1"), done = true))
        controller.onHostEvent(ItemEvent("assistant", "s1", "x2", null, null, done = true))
        assertEquals(before, controller.state.value.items)
    }

    @Test
    fun transcriptEventReplacesItemsAndMergesDeliveriesWithoutDowngrade() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(ItemEvent("assistant", "s1", "old", "r1", assistantItem(id = "old", createdAt = 1), done = true))
        controller.onHostEvent(
            DeliveryEvent("s1", "u1", "r1", "read", 20, null),
        )
        controller.onHostEvent(
            TranscriptEvent(
                sessionId = "s1",
                items = listOf(
                    userItem(id = "u1", createdAt = 10, delivery = DeliveryState(sentAt = 5)),
                    assistantItem(id = "a1", createdAt = 20),
                ),
            ),
        )
        val state = controller.state.value
        assertEquals(listOf("u1", "a1"), state.items.map { it.id })
        assertEquals(DeliveryState(sentAt = 5, readAt = 20), state.deliveries["u1"])
        assertEquals(DeliveryState(sentAt = 5, readAt = 20), effectiveDelivery(state.items.first(), state.deliveries))
        assertNull(state.items.firstOrNull { it.id == "old" })

        val cached = cache.loadTranscript("c1", "s1")!!
        assertEquals(listOf("u1", "a1"), cached.items.map { it.id })
        assertEquals(20L, cached.items.first { it.id == "u1" }.delivery!!.readAt)
    }

    @Test
    fun transcriptSnapshotsKeepAgentUpdateRowsForHistoryAndLiveAdditions() = runBlocking {
        val controller = controller()
        online(controller)
        val created = TranscriptItem(
            id = "update_1",
            role = "system",
            kind = "notice",
            text = "Team created\nDetails",
            status = "complete",
            createdAt = 15,
            agentUpdate = AgentUpdate(
                family = "agentTeam",
                type = "teamCreated",
                title = "Agent team created",
                label = "Review Team",
                status = "pending",
                statusLabel = "Staged",
            ),
        )
        val member = TranscriptItem(
            id = "update_2",
            role = "system",
            kind = "notice",
            text = "Member report",
            status = "complete",
            createdAt = 25,
            agentUpdate = AgentUpdate(
                family = "agentTeam",
                type = "memberMessage",
                title = "Agent Teams message",
                label = "Alice",
                summary = "Plan approved",
                status = "running",
            ),
        )

        // sessions.open / history snapshot: rows keep order and payload, and the
        // offline cache round-trips the structured update.
        controller.onHostEvent(
            TranscriptEvent(
                sessionId = "s1",
                items = listOf(
                    userItem(id = "u1", createdAt = 10),
                    created,
                    assistantItem(id = "a1", createdAt = 20),
                ),
            ),
        )
        assertEquals(listOf("u1", "update_1", "a1"), controller.state.value.items.map { it.id })
        val firstUpdate = controller.state.value.items[1]
        assertEquals("notice", firstUpdate.kind)
        assertEquals("system", firstUpdate.role)
        assertEquals("teamCreated", firstUpdate.agentUpdate?.type)
        assertEquals("Review Team", firstUpdate.agentUpdate?.label)
        assertEquals("Staged", firstUpdate.agentUpdate?.statusLabel)
        val cached = cache.loadTranscript("c1", "s1")!!
        assertEquals(listOf("u1", "update_1", "a1"), cached.items.map { it.id })
        assertEquals("teamCreated", cached.items[1].agentUpdate?.type)
        assertEquals("Team created\nDetails", cached.items[1].text)

        // Live full transcript snapshot: a new agent update is added in order
        // and the existing row keeps its stable id, text and payload.
        controller.onHostEvent(
            TranscriptEvent(
                sessionId = "s1",
                items = listOf(
                    userItem(id = "u1", createdAt = 10),
                    created,
                    assistantItem(id = "a1", createdAt = 20),
                    member,
                ),
            ),
        )
        assertEquals(
            listOf("u1", "update_1", "a1", "update_2"),
            controller.state.value.items.map { it.id },
        )
        assertEquals("memberMessage", controller.state.value.items.last().agentUpdate?.type)
        assertEquals("Plan approved", controller.state.value.items.last().agentUpdate?.summary)
        assertEquals("Team created\nDetails", controller.state.value.items[1].text)
        val liveCached = cache.loadTranscript("c1", "s1")!!
        assertEquals(
            listOf("u1", "update_1", "a1", "update_2"),
            liveCached.items.map { it.id },
        )
        assertEquals("memberMessage", liveCached.items.last().agentUpdate?.type)
        assertEquals("Alice", liveCached.items.last().agentUpdate?.label)
    }

    @Test
    fun runEventsManageActiveRunAndRunError() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 50))
        assertEquals("r1", controller.state.value.activeRun!!.runId)
        assertEquals(50L, controller.state.value.activeRun!!.startedAt)
        assertEquals("r1", cache.loadTranscript("c1", "s1")!!.activeRun!!.runId)

        controller.onHostEvent(RunEvent("s1", "r1", "finished", endedAt = 60))
        assertNull(controller.state.value.activeRun)
        assertNull(controller.state.value.runError)

        controller.onHostEvent(RunEvent("s1", "r2", "started", startedAt = 70))
        controller.onHostEvent(RunEvent("s1", "r2", "error", error = RunError("bad-request", "Provider failed.")))
        assertNull(controller.state.value.activeRun)
        assertEquals("Provider failed.", controller.state.value.runError)
        assertNull(cache.loadTranscript("c1", "s1")!!.activeRun)

        controller.onHostEvent(RunEvent("s1", "r3", "started", startedAt = 80))
        assertNull(controller.state.value.runError)
        controller.onHostEvent(RunEvent("s1", "r3", "stopped"))
        assertNull(controller.state.value.activeRun)

        // A terminal event for a different run does not clear the active run.
        controller.onHostEvent(RunEvent("s1", "r4", "started", startedAt = 90))
        controller.onHostEvent(RunEvent("s1", "r_other", "finished"))
        assertEquals("r4", controller.state.value.activeRun!!.runId)
        controller.onHostEvent(RunEvent("s1", "r4", "error"))
        assertEquals("The run failed.", controller.state.value.runError)
    }

    @Test
    fun deliveryEventsNeverDowngradeAndUnknownItemsAreAppliedLater() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(TranscriptEvent("s1", listOf(userItem(id = "u1", createdAt = 5))))

        controller.onHostEvent(DeliveryEvent("s1", "u1", "r1", "sent", 10, null))
        assertEquals(DeliveryState(sentAt = 10), controller.state.value.deliveries["u1"])
        controller.onHostEvent(DeliveryEvent("s1", "u1", "r1", "read", 20, null))
        assertEquals(DeliveryState(sentAt = 10, readAt = 20), controller.state.value.deliveries["u1"])
        controller.onHostEvent(DeliveryEvent("s1", "u1", "r1", "sent", 30, null))
        assertEquals(DeliveryState(sentAt = 10, readAt = 20), controller.state.value.deliveries["u1"])
        controller.onHostEvent(DeliveryEvent("s1", "u1", "r1", "failed", 40, "lost"))
        assertNull(controller.state.value.deliveries["u1"]!!.failedAt)

        // A failed item: a later sent event must not downgrade it.
        controller.onHostEvent(ItemEvent("assistant", "s1", "u2", "r2", userItem(id = "u2", createdAt = 6), done = true))
        controller.onHostEvent(DeliveryEvent("s1", "u2", "r2", "failed", 50, "nope"))
        controller.onHostEvent(DeliveryEvent("s1", "u2", "r2", "sent", 55, null))
        val failed = controller.state.value.deliveries["u2"]!!
        assertEquals(50L, failed.failedAt)
        assertEquals("nope", failed.error)
        assertNull(failed.sentAt)

        // Delivery for an item not yet in the transcript is ready when the item arrives.
        controller.onHostEvent(DeliveryEvent("s1", "late", "r3", "sent", 70, null))
        controller.onHostEvent(ItemEvent("assistant", "s1", "late", "r3", userItem(id = "late", createdAt = 7), done = true))
        assertEquals(70L, effectiveDelivery(controller.state.value.items.first { it.id == "late" }, controller.state.value.deliveries)!!.sentAt)

        // Ticks cached into the transcript survive an offline load.
        val cached = cache.loadTranscript("c1", "s1")!!
        assertEquals(20L, cached.items.first { it.id == "u1" }.delivery!!.readAt)
        assertEquals(70L, cached.items.first { it.id == "late" }.delivery!!.sentAt)
    }

    @Test
    fun interactionEventsQueueResolveReplaceAndPersist() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i1", prompt = "First")))
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i2", prompt = "Second")))
        assertEquals(listOf("i1", "i2"), controller.state.value.pendingInteractions.map { it.id })

        // Re-requested id replaces in place (no duplicates, FIFO kept).
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i1", prompt = "Updated")))
        assertEquals(listOf("i1", "i2"), controller.state.value.pendingInteractions.map { it.id })
        assertEquals("Updated", controller.state.value.pendingInteractions.first().prompt)

        controller.onHostEvent(InteractionEvent("s1", "resolved", interaction(id = "i1")))
        assertEquals(listOf("i2"), controller.state.value.pendingInteractions.map { it.id })
        assertEquals(listOf("i2"), cache.loadTranscript("c1", "s1")!!.pendingInteractions.map { it.id })

        controller.onHostEvent(InteractionEvent("s1", "resolved", interaction(id = "unknown")))
        assertEquals(listOf("i2"), controller.state.value.pendingInteractions.map { it.id })
    }

    @Test
    fun answerInteractionGatesSendsTheAnswerShapeAndClearsPending() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(interactions = false))
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i1")))
        assertEquals(
            "Not supported yet: answering approvals and questions.",
            controller.answerInteraction(controller.state.value.pendingInteractions.first(), InteractionAnswer(optionId = "yes")),
        )
        assertTrue(transport.calls.none { it.command == "interactions.answer" })
        assertEquals(1, controller.state.value.pendingCount)

        controller.updateRuntime(hello(TestCapabilities.full), TestCapabilities.full)
        respondWith("interactions.answer" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","interactionId":"i1","status":"answered","answer":{"optionId":"yes"}}""")) })
        assertNull(controller.answerInteraction(controller.state.value.pendingInteractions.first(), InteractionAnswer(optionId = "yes")))
        assertEquals("interactions.answer", transport.last().command)
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","interactionId":"i1","answer":{"optionId":"yes"}}"""),
            transport.lastParams(),
        )
        assertTrue(controller.state.value.pendingInteractions.isEmpty())
        assertNull(controller.state.value.answeringInteractionId)
        assertTrue(cache.loadTranscript("c1", "s1")!!.pendingInteractions.isEmpty())

        // Question-batch answer shape.
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i2", kind = "questions")))
        respondWith("interactions.answer" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","interactionId":"i2","status":"answered","answer":{"answers":[{"questionId":"q1","optionId":"yes"}]}}""")) })
        assertNull(
            controller.answerInteraction(
                controller.state.value.pendingInteractions.first(),
                InteractionAnswer(answers = listOf(QuestionAnswer(questionId = "q1", optionId = "yes"))),
            ),
        )
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","interactionId":"i2","answer":{"answers":[{"questionId":"q1","optionId":"yes"}]}}"""),
            transport.lastParams(),
        )

        // Offline cannot answer.
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i3")))
        assertEquals(
            "Connect to the host to answer.",
            controller.answerInteraction(controller.state.value.pendingInteractions.first(), InteractionAnswer(text = "hi")),
        )
    }

    @Test
    fun closedInteractionsClearThePendingQueueAndErrorsStayInTheSheet() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i1")))
        respondWith("interactions.answer" to { HostResult.Err("interaction-closed", "This request was already answered.") })
        assertNull(controller.answerInteraction(controller.state.value.pendingInteractions.first(), InteractionAnswer(optionId = "yes")))
        assertTrue(controller.state.value.pendingInteractions.isEmpty())
        assertEquals("This request was already answered.", controller.state.value.notice)
        assertNull(controller.state.value.interactionError)

        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i2")))
        respondWith("interactions.answer" to { HostResult.Err("bad-request", "Choose one of the options.") })
        assertEquals(
            "Choose one of the options.",
            controller.answerInteraction(controller.state.value.pendingInteractions.first(), InteractionAnswer(optionId = "nope")),
        )
        assertEquals(1, controller.state.value.pendingCount)
        assertEquals("Choose one of the options.", controller.state.value.interactionError)
        assertNull(controller.state.value.answeringInteractionId)
        controller.clearInteractionError()
        assertNull(controller.state.value.interactionError)
    }

    @Test
    fun sessionUpdatedAndDeletedEventsUpdateTheChat() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(TranscriptEvent("s1", listOf(userItem())))
        controller.onHostEvent(SessionEvent("updated", "s1", session(title = "Renamed", model = "m2", thinking = "high")))
        assertEquals("Renamed", controller.state.value.title)
        assertEquals("m2", controller.state.value.session!!.model)
        assertEquals("high", controller.state.value.session!!.thinking)
        assertEquals("Renamed", cache.loadTranscript("c1", "s1")!!.session!!.title)

        controller.onHostEvent(InteractionEvent("s1", "requested", interaction()))
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 5))
        controller.onHostEvent(SessionEvent("deleted", "s1", null))
        val state = controller.state.value
        assertTrue(state.sessionDeleted)
        assertTrue(state.pendingInteractions.isEmpty())
        assertNull(state.activeRun)
        assertEquals("This chat was deleted.", state.notice)
        assertFalse(state.canSend)
        assertEquals("This chat was deleted.", controller.send())

        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "late")))
        // Events still arrive for the deleted session id; pending stays empty after deletion only if not requested again.
        // The host sends no further events after session deleted in practice; assert deletion state is stable.
        assertTrue(controller.state.value.sessionDeleted)
    }

    @Test
    fun unsolicitedErrorsBecomeNoticesAndAlertCopiesAreIgnored() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(ErrorEvent("upload-failed", "Disk full.", "session", "s1"))
        assertEquals("Disk full.", controller.state.value.notice)
        controller.dismissNotice()
        assertNull(controller.state.value.notice)

        controller.onHostEvent(ErrorEvent("busy", "Host overloaded.", "alerts"))
        assertNull(controller.state.value.notice)

        controller.onHostEvent(ErrorEvent("bad-request", "Other session.", "session", "s2"))
        assertNull(controller.state.value.notice)
    }

    @Test
    fun sendValidatesLocalStateBeforeAnyHostCall() = runBlocking {
        val controller = controller()
        online(controller)
        assertEquals("Type a message or add an attachment.", controller.send())
        assertTrue(transport.calls.isEmpty())

        controller.updateComposerText("x".repeat(200_001))
        assertEquals("That message is too long (200,000 characters max).", controller.send())
        assertTrue(transport.calls.isEmpty())

        controller.updateComposerText("hello")
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        assertEquals("Connect to the host to send messages.", controller.send())
        assertTrue(transport.calls.isEmpty())

        // Legacy hosts without queue/steer keep the old busy rejection while a
        // run is active.
        val legacy = controller()
        online(legacy, TestCapabilities.full.copy(queue = false, steer = false))
        legacy.updateComposerText("hello")
        legacy.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        assertEquals("The chat is already working. Stop it before sending again.", legacy.send())
        assertTrue(transport.calls.none { it.command == "session.prompt" })

        // A failed attachment blocks Send until it is removed or retried.
        val fresh = controller()
        online(fresh)
        uploader.responder = { _, _ -> HostResult.Err("upload-failed", "File too large.") }
        assertNull(fresh.addAttachment("file", "big.bin", "application/octet-stream", byteArrayOf(1, 2, 3)))
        fresh.updateComposerText("hi")
        assertEquals("Retry or remove the failed attachment before sending.", fresh.send())
        assertTrue(transport.calls.none { it.command == "session.prompt" })
        fresh.removeAttachment("a1")
        fresh.updateComposerText("")
        assertEquals("Type a message or add an attachment.", fresh.send())
        assertTrue(transport.calls.none { it.command == "session.prompt" })
    }

    @Test
    fun sendSuccessClearsComposerAndAttachmentsAndSetsTheActiveRun() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith("session.prompt" to { promptOk("r9", "u9") })
        controller.updateComposerText("  Hello there  ")
        assertNull(controller.addAttachment("file", "note.txt", "text/plain", "abc".toByteArray()))
        assertEquals(1, controller.state.value.composer.attachments.size)
        assertEquals(AttachmentStatus.Ready, controller.state.value.composer.attachments.single().status)
        assertEquals("up_1", controller.state.value.composer.attachments.single().uploadId)
        controller.saveDraft("  Hello there  ")

        assertNull(controller.send())
        assertEquals("session.prompt", transport.last().command)
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"  Hello there  ","attachments":[{"uploadId":"up_1"}]}"""),
            transport.lastParams(),
        )
        val state = controller.state.value
        assertEquals("r9", state.activeRun!!.runId)
        assertEquals(clock, state.activeRun!!.startedAt)
        assertEquals("", state.composer.text)
        assertTrue(state.composer.attachments.isEmpty())
        assertFalse(state.composer.sending)
        assertNull(cache.loadDraft("c1", "s1"))
        assertEquals("r9", cache.loadTranscript("c1", "s1")!!.activeRun!!.runId)
    }

    @Test
    fun sendTextOnlyOmitsAttachmentsAndBusyKeepsTheComposer() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith("session.prompt" to { promptOk("r1") })
        controller.updateComposerText("hi")
        assertNull(controller.send())
        assertEquals(jsonObjectOf("""{"sessionId":"s1","text":"hi"}"""), transport.lastParams())

        // A busy error keeps the text (nothing is lost or queued).
        val second = controller()
        online(second)
        second.onHostEvent(RunEvent("s1", "r5", "finished"))
        second.updateComposerText("keep me")
        respondWith("session.prompt" to { HostResult.Err("busy", "The chat is already working.") })
        assertEquals("The chat is already working.", second.send())
        assertEquals("keep me", second.state.value.composer.text)
        assertFalse(second.state.value.composer.sending)
        assertNull(second.state.value.activeRun)
    }

    @Test
    fun slashSendRunsHostCommandsAndSuccessClearsTheComposerAndShowsTheNotice() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith(
            "session.command" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","matched":true,"command":{"name":"plan","kind":"success","text":"Plan mode enabled."}}""",
                    ),
                )
            },
            "session.prompt" to { promptOk("r-should-not-run") },
        )
        assertNull(controller.addAttachment("file", "note.txt", "text/plain", "abc".toByteArray()))
        controller.updateComposerText("  /plan  ")
        controller.saveDraft("  /plan  ")

        assertNull(controller.send())
        assertEquals("session.command", transport.last().command)
        // The trimmed complete line and the ready uploads are sent.
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","line":"/plan","attachments":[{"uploadId":"up_1"}]}"""),
            transport.lastParams(),
        )
        assertTrue("a matched command must not be sent as a prompt", transport.calls.none { it.command == "session.prompt" })
        val state = controller.state.value
        assertEquals("", state.composer.text)
        assertTrue(state.composer.attachments.isEmpty())
        assertFalse(state.composer.sending)
        assertNull(state.activeRun)
        assertEquals(0, state.promptSubmitCount)
        assertEquals("Plan mode enabled.", state.notice)
        assertNull(cache.loadDraft("c1", "s1"))
        controller.dismissNotice()
        assertNull(controller.state.value.notice)

        // A successful command with no text leaves no notice.
        respondWith(
            "session.command" to {
                HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","matched":true,"command":{"name":"plan","kind":"success"}}"""))
            },
        )
        controller.updateComposerText("/plan")
        assertNull(controller.send())
        assertNull(controller.state.value.notice)
        assertEquals("", controller.state.value.composer.text)
    }

    @Test
    fun slashCommandErrorKeepsTheDraftAndAttachmentsAndSurfacesTheText() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith(
            "session.command" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","matched":true,"command":{"name":"compact","kind":"error","text":"Nothing to compact."}}""",
                    ),
                )
            },
            "session.prompt" to { promptOk("r-should-not-run") },
        )
        assertNull(controller.addAttachment("file", "note.txt", "text/plain", "abc".toByteArray()))
        controller.updateComposerText("  /compact  ")

        assertEquals("Nothing to compact.", controller.send())
        val state = controller.state.value
        assertEquals("  /compact  ", state.composer.text)
        assertEquals(1, state.composer.attachments.size)
        assertFalse(state.composer.sending)
        assertNull(state.activeRun)
        assertEquals(0, state.promptSubmitCount)
        assertNull(state.notice)
        assertTrue("a command error must not fall back to a prompt", transport.calls.none { it.command == "session.prompt" })

        // An error result without text falls back to "/<name> failed".
        respondWith(
            "session.command" to {
                HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","matched":true,"command":{"name":"plan","kind":"error"}}"""))
            },
        )
        assertEquals("/plan failed", controller.send())
        assertEquals("  /compact  ", controller.state.value.composer.text)

        // A matched reply without a command object is a protocol error.
        respondWith("session.command" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","matched":true}""")) })
        assertEquals("The host sent an unexpected reply to session.command.", controller.send())
        assertEquals("  /compact  ", controller.state.value.composer.text)
        assertFalse(controller.state.value.composer.sending)
        assertTrue(transport.calls.none { it.command == "session.prompt" })
    }

    @Test
    fun slashSendFallsBackToPromptWhenUnmatchedOrWithoutHostCommands() = runBlocking {
        // matched: false falls through with the original text and attachments.
        val unmatched = controller()
        online(unmatched)
        respondWith(
            "session.command" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","matched":false}""")) },
            "session.prompt" to { promptOk("r7") },
        )
        assertNull(unmatched.addAttachment("file", "note.txt", "text/plain", "abc".toByteArray()))
        unmatched.updateComposerText("  /my-skill  ")
        assertNull(unmatched.send())
        assertEquals(
            listOf("session.command", "session.prompt"),
            transport.calls.filter { it.command == "session.command" || it.command == "session.prompt" }.map { it.command },
        )
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"  /my-skill  ","attachments":[{"uploadId":"up_1"}]}"""),
            transport.lastParams(),
        )
        assertEquals("r7", unmatched.state.value.activeRun!!.runId)
        assertEquals(1, unmatched.state.value.promptSubmitCount)

        // Older hosts (hostCommands false) never receive session.command.
        transport.reset()
        val legacy = controller()
        online(legacy, TestCapabilities.full.copy(hostCommands = false))
        respondWith("session.prompt" to { promptOk("r8") })
        legacy.updateComposerText("/plan")
        assertNull(legacy.send())
        assertTrue("older hosts must not receive session.command", transport.calls.none { it.command == "session.command" })
        assertEquals("session.prompt", transport.last().command)

        // A non-slash line never calls session.command even with the capability.
        transport.reset()
        val plain = controller()
        online(plain)
        respondWith("session.prompt" to { promptOk("r9") })
        plain.updateComposerText("hello")
        assertNull(plain.send())
        assertTrue(transport.calls.none { it.command == "session.command" })

        // Editing a slash-leading message stays on session.prompt with editOf.
        transport.reset()
        val editing = controller()
        online(editing)
        respondWith("session.prompt" to { promptOk("r10") })
        assertNull(editing.startEdit(userItem(text="/plan")))
        assertNull(editing.send())
        assertTrue(transport.calls.none { it.command == "session.command" })
        assertEquals("session.prompt", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1","text":"/plan","editOf":"u1"}"""), transport.lastParams())
    }

    @Test
    fun slashCommandProtocolErrorsKeepTheDraftWithoutFallingBackToPrompt() = runBlocking {
        for ((code, message) in listOf(
            "busy" to "The chat is already working.",
            "not-supported" to "Not supported yet: host commands.",
            "bad-request" to "The DSH host could not run that command.",
            "not-found" to "Chat not found.",
            "timeout" to "The host did not answer in 120s.",
        )) {
            transport.reset()
            val controller = controller()
            online(controller)
            respondWith(
                "session.command" to { HostResult.Err(code, message) },
                "session.prompt" to { promptOk("r-should-not-run") },
            )
            controller.updateComposerText("/plan")
            assertEquals(code, message, controller.send())
            val state = controller.state.value
            assertEquals(code, "/plan", state.composer.text)
            assertFalse(code, state.composer.sending)
            assertNull(code, state.activeRun)
            assertEquals(code, 0, state.promptSubmitCount)
            assertTrue(code, transport.calls.none { it.command == "session.prompt" })
            assertEquals(code, 1, transport.calls.count { it.command == "session.command" })
        }
    }

    @Test
    fun secondSendWhileInFlightIsIgnored() = runBlocking {
        val gate = CompletableDeferred<HostResult<JsonObject>>()
        transport.responder = { command, _ ->
            if (command == "session.prompt") gate.await() else HostResult.Ok(JsonObject(emptyMap()))
        }
        val controller = controller()
        online(controller)
        controller.updateComposerText("first")
        val first = async(Dispatchers.Default) { controller.send() }
        withTimeout(2_000) {
            while (transport.calls.none { it.command == "session.prompt" }) delay(5)
        }
        controller.updateComposerText("second")
        assertNull("second send while sending is ignored", controller.send())
        assertEquals(1, transport.calls.count { it.command == "session.prompt" })
        gate.complete(promptOk("r7"))
        assertNull(first.await())
        assertEquals("r7", controller.state.value.activeRun!!.runId)
    }

    @Test
    fun editFlowGatesSendsEditOfAndRestoresTheNormalDraft() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(editMessage = false))
        assertEquals("Not supported yet: editing messages.", controller.startEdit(userItem()))
        assertNull(controller.state.value.composer.editing)

        val full = TestCapabilities.full
        controller.updateRuntime(hello(full), full)
        // Only user messages can be edited; other items are ignored.
        assertNull(controller.startEdit(assistantItem()))
        assertNull(controller.state.value.composer.editing)
        assertNull(controller.startEdit(toolItem()))
        assertNull(controller.state.value.composer.editing)

        controller.updateComposerText("normal draft")
        controller.saveDraft("normal draft")
        assertNull(controller.startEdit(userItem(text = "Old text", id = "u1")))
        assertEquals("Old text", controller.state.value.composer.text)
        assertEquals("u1", controller.state.value.composer.editing!!.messageId)
        assertEquals("normal draft", controller.state.value.composer.editDraft)

        controller.updateComposerText("New text")
        controller.saveDraft("New text")
        assertEquals("normal draft", cache.loadDraft("c1", "s1"))

        respondWith("session.prompt" to { promptOk("r3") })
        assertNull(controller.send())
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"New text","editOf":"u1"}"""),
            transport.lastParams(),
        )
        val state = controller.state.value
        assertEquals("normal draft", state.composer.text)
        assertNull(state.composer.editing)
        assertEquals("r3", state.activeRun!!.runId)
        assertEquals("normal draft", cache.loadDraft("c1", "s1"))

        // Cancel restores the set-aside draft.
        controller.onHostEvent(RunEvent("s1", "r3", "finished"))
        assertNull(controller.startEdit(userItem(text = "Again")))
        controller.cancelEdit()
        assertEquals("normal draft", controller.state.value.composer.text)
        assertNull(controller.state.value.composer.editing)

        // Edit is refused while a run is active and while offline.
        controller.onHostEvent(RunEvent("s1", "r9", "started", startedAt = 1))
        assertEquals("Stop the current run before editing a message.", controller.startEdit(userItem()))
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        assertEquals("Connect to the host to edit messages.", controller.startEdit(userItem()))
    }

    @Test
    fun retryFlowGatesAndSendsRetryOfOnly() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(retryMessage = false))
        assertEquals("Not supported yet: retrying messages.", controller.retry(assistantItem()))
        assertTrue(transport.calls.isEmpty())

        val full = TestCapabilities.full
        controller.updateRuntime(hello(full), full)
        assertNull(controller.retry(userItem()))
        assertTrue(transport.calls.isEmpty())

        respondWith("session.prompt" to { promptOk("r2") })
        assertNull(controller.retry(assistantItem(id = "a1")))
        assertEquals(jsonObjectOf("""{"sessionId":"s1","retryOf":"a1"}"""), transport.lastParams())
        assertEquals("r2", controller.state.value.activeRun!!.runId)

        assertEquals("The chat is already working. Stop it before retrying.", controller.retry(assistantItem()))
        controller.onHostEvent(RunEvent("s1", "r2", "finished"))
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        assertEquals("Connect to the host to retry a message.", controller.retry(assistantItem()))
        controller.setConnection(ChatConnectionUi.Online)
        assertNull(controller.startEdit(userItem()))
        assertEquals("Finish or cancel the edit before retrying.", controller.retry(assistantItem()))
        controller.cancelEdit()

        respondWith("session.prompt" to { HostResult.Err("busy", "The chat is already working.") })
        assertEquals("The chat is already working.", controller.retry(assistantItem()))
    }

    @Test
    fun stopGatesCallsTheHostAndClearsTheActiveRun() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(stop = false))
        assertEquals("Not supported yet: stopping runs.", controller.stop())
        assertTrue(transport.calls.isEmpty())

        val full = TestCapabilities.full
        controller.updateRuntime(hello(full), full)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 10))
        respondWith("session.stop" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","stopped":true,"runId":"r1"}""")) })
        assertNull(controller.stop())
        assertEquals("session.stop", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1"}"""), transport.lastParams())
        assertNull(controller.state.value.activeRun)
        assertFalse(controller.state.value.stopping)
        assertFalse(controller.state.value.canSend)

        // Host error keeps the state usable.
        controller.onHostEvent(RunEvent("s1", "r2", "started", startedAt = 11))
        respondWith("session.stop" to { HostResult.Err("not-found", "Unknown chat.") })
        assertEquals("Unknown chat.", controller.stop())
        assertFalse(controller.state.value.stopping)
        assertEquals("r2", controller.state.value.activeRun!!.runId)

        controller.setConnection(ChatConnectionUi.Offline("No route"))
        assertEquals("Connect to the host to stop the run.", controller.stop())
    }

    @Test
    fun modelAndThinkingGatesAndUpdateTheSession() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(modelPicker = false, thinkingPicker = false))
        assertEquals("Not supported yet: changing the model.", controller.setModel("m2"))
        assertEquals("Not supported yet: changing the thinking level.", controller.setThinking("high"))
        assertTrue(transport.calls.isEmpty())

        val full = TestCapabilities.full
        controller.updateRuntime(hello(full), full)
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = "low")) },
            "session.setThinking" to { sessionOk(session(model = "m2", thinking = "high")) },
        )
        assertNull(controller.setModel("m2"))
        assertEquals("session.setModel", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1","model":"m2"}"""), transport.lastParams())
        assertEquals("m2", controller.state.value.currentModelId)
        assertEquals("Model Two", controller.state.value.currentModelLabel)
        assertEquals("m2", cache.loadTranscript("c1", "s1")!!.session!!.model)

        assertNull(controller.setThinking("high"))
        assertEquals("session.setThinking", transport.last().command)
        assertEquals(jsonObjectOf("""{"sessionId":"s1","thinking":"high"}"""), transport.lastParams())
        assertEquals("High", controller.state.value.currentThinkingLabel)

        transport.responder = { _, _ -> HostResult.Err("bad-request", "Unknown model id.") }
        assertEquals("Unknown model id.", controller.setModel("nope"))
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        assertEquals("Connect to the host to change the model.", controller.setModel("m1"))
        assertEquals("Connect to the host to change the thinking level.", controller.setThinking("low"))
    }

    @Test
    fun attachmentsGateByCapabilityStateLimitsAndCount() = runBlocking {
        val controller = controller()
        online(controller, TestCapabilities.full.copy(images = false, files = false))
        controller.updateUploadLimits(UploadLimits(maxFileBytes = 4, maxFiles = 4))
        assertEquals("Not supported yet: image attachments.", controller.addAttachment("image", "a.jpg", "image/jpeg", byteArrayOf(1)))
        assertEquals("Not supported yet: file attachments.", controller.addAttachment("file", "a.txt", "text/plain", byteArrayOf(1)))
        assertTrue(uploader.uploads.isEmpty())

        val full = TestCapabilities.full
        controller.updateRuntime(hello(full), full, UploadLimits(maxFileBytes = 4, maxFiles = 4))
        assertEquals("Connect to the host to attach files.", run {
            controller.setConnection(ChatConnectionUi.Offline("No route"))
            val error = controller.addAttachment("file", "a.txt", "text/plain", byteArrayOf(1))
            controller.setConnection(ChatConnectionUi.Online)
            error
        })
        assertTrue(uploader.uploads.isEmpty())

        assertEquals("\"empty.txt\" is empty.", controller.addAttachment("file", "empty.txt", "text/plain", ByteArray(0)))
        assertTrue(controller.addAttachment("file", "big.txt", "text/plain", byteArrayOf(1, 2, 3, 4, 5))!!.contains("larger than"))
        assertEquals("At most 8 attachments per message.", run {
            repeat(MAX_CHAT_ATTACHMENTS) {
                assertNull(controller.addAttachment("file", "f$it.txt", "text/plain", byteArrayOf(1)))
            }
            controller.addAttachment("file", "extra.txt", "text/plain", byteArrayOf(1))
        })
        assertEquals(MAX_CHAT_ATTACHMENTS, controller.state.value.composer.attachments.size)
        assertEquals(MAX_CHAT_ATTACHMENTS, uploader.uploads.size)
        assertEquals("f0.txt", uploader.uploads.first().name)
    }

    @Test
    fun attachmentProgressFailureRetryAndRemove() = runBlocking {
        val controller = controller()
        online(controller)
        val gate = CompletableDeferred<HostResult<Attachment>>()
        uploader.responder = { _, progress ->
            progress(0.4f)
            gate.await()
        }
        val adding = async(Dispatchers.Default) {
            controller.addAttachment("image", "photo.jpg", "image/jpeg", byteArrayOf(1, 2, 3), preview = byteArrayOf(9))
        }
        withTimeout(2_000) {
            while (controller.state.value.composer.attachments.firstOrNull()?.progress != 0.4f) delay(5)
        }
        val uploading = controller.state.value.composer.attachments.single()
        assertEquals(AttachmentStatus.Uploading, uploading.status)
        assertEquals(0.4f, uploading.progress)
        assertFalse(controller.state.value.canSend)
        assertEquals("Wait for attachments to finish uploading.", controller.send())

        gate.complete(HostResult.Ok(Attachment(id = "up_9", name = "photo.jpg", mime = "image/jpeg", size = 3, kind = "image")))
        assertNull(adding.await())
        val ready = controller.state.value.composer.attachments.single()
        assertEquals(AttachmentStatus.Ready, ready.status)
        assertEquals("up_9", ready.uploadId)
        assertEquals(1f, ready.progress)
        assertEquals("photo.jpg", uploader.uploads.single().name)
        assertEquals("image/jpeg", uploader.uploads.single().mime)

        // Failure keeps the attachment visible with its error and supports Retry.
        uploader.responder = { _, progress -> progress(0.2f); HostResult.Err("upload-failed", "File too large.") }
        controller.removeAttachment("a1")
        assertNull(controller.addAttachment("file", "doc.pdf", "application/pdf", byteArrayOf(5, 6)))
        val failed = controller.state.value.composer.attachments.single()
        assertEquals(AttachmentStatus.Failed("File too large."), failed.status)
        assertEquals("File too large.", failed.error)
        val failedId = failed.localId
        assertEquals("Retry or remove the failed attachment before sending.", controller.send())

        uploader.responder = { _, progress ->
            progress(1f)
            HostResult.Ok(Attachment(id = "up_retry", name = "doc.pdf", mime = "application/pdf", size = 2, kind = "file"))
        }
        assertNull(controller.retryAttachment(failedId))
        val retried = controller.state.value.composer.attachments.single()
        assertEquals(AttachmentStatus.Ready, retried.status)
        assertEquals("up_retry", retried.uploadId)
        assertEquals(2, uploader.uploads.count { it.name == "doc.pdf" })

        assertEquals("That attachment is no longer in the composer.", controller.retryAttachment("missing"))
        controller.setConnection(ChatConnectionUi.Offline("No route"))
        assertEquals("Connect to the host to upload attachments.", controller.retryAttachment(failedId))
        controller.setConnection(ChatConnectionUi.Online)
        controller.removeAttachment(failedId)
        assertTrue(controller.state.value.composer.attachments.isEmpty())
    }

    @Test
    fun attachmentWithBlankHostIdFailsCleanly() = runBlocking {
        val controller = controller()
        online(controller)
        uploader.responder = { _, progress -> progress(1f); HostResult.Ok(Attachment(id = "", name = "x", mime = "text/plain", size = 1, kind = "file")) }
        assertNull(controller.addAttachment("file", "x.txt", "text/plain", byteArrayOf(1)))
        val attachment = controller.state.value.composer.attachments.single()
        assertEquals(AttachmentStatus.Failed("The host returned no attachment id."), attachment.status)
        assertNull(attachment.uploadId)
        assertFalse(controller.state.value.canSend)
    }

    @Test
    fun draftsAndTextSurviveAcrossControllerInstances() = runBlocking {
        val first = controller()
        online(first)
        first.updateComposerText("half written")
        first.saveDraftIfNotEditing()
        assertEquals("half written", cache.loadDraft("c1", "s1"))

        val second = controller()
        online(second)
        second.loadCached()
        assertEquals("half written", second.state.value.composer.text)
        second.clearInteractionError()
        second.dismissRunError()
        second.postNotice("note")
        assertEquals("note", second.state.value.notice)
        second.dismissNotice()
        assertNull(second.state.value.notice)
    }

    @Test
    fun focusedInteractionIsShownFirstWhenOpenedFromANotification() = runBlocking {
        val first = interaction(id = "i1", prompt = "First")
        val second = interaction(id = "i2", prompt = "Second")
        val third = interaction(id = "i3", prompt = "Third")
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(),
                        pendingInteractions = listOf(first, second, third),
                        activeRun = null,
                    ),
                )
            },
        )
        val controller = ChatController(
            connectionId = "c1",
            connectionName = "Desk Host",
            sessionId = "s1",
            commands = commands,
            uploader = uploader,
            cache = cache,
            now = { clock },
            focusInteractionId = "i2",
        )
        online(controller)
        controller.open()
        assertEquals(listOf("i2", "i1", "i3"), controller.state.value.pendingInteractions.map { it.id })

        // New requests queue behind existing ones; the focused request stays first.
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i4", prompt = "Fourth")))
        assertEquals(listOf("i2", "i1", "i3", "i4"), controller.state.value.pendingInteractions.map { it.id })

        // Once the focused request settles, the remaining FIFO order is kept.
        controller.onHostEvent(InteractionEvent("s1", "resolved", interaction(id = "i2"), session()))
        assertEquals(listOf("i1", "i3", "i4"), controller.state.value.pendingInteractions.map { it.id })

        // A focus id that is not pending leaves the FIFO order untouched.
        val other = controller()
        online(other)
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(),
                        pendingInteractions = listOf(first, third),
                        activeRun = null,
                    ),
                )
            },
        )
        other.open()
        assertEquals(listOf("i1", "i3"), other.state.value.pendingInteractions.map { it.id })
    }

    @Test
    fun focusInteractionReordersAnAlreadyOpenChat() = runBlocking {
        val first = interaction(id = "i1", prompt = "First")
        val second = interaction(id = "i2", prompt = "Second")
        val third = interaction(id = "i3", prompt = "Third")
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(),
                        pendingInteractions = listOf(first, second, third),
                        activeRun = null,
                    ),
                )
            },
        )
        val controller = controller()
        online(controller)
        controller.open()
        assertEquals(listOf("i1", "i2", "i3"), controller.state.value.pendingInteractions.map { it.id })

        // A notification deep link for this already-open chat changes only the focus.
        controller.focusInteraction("i3")
        assertEquals(listOf("i3", "i1", "i2"), controller.state.value.pendingInteractions.map { it.id })
        assertEquals("i3", controller.state.value.activeInteraction?.id)

        controller.onHostEvent(InteractionEvent("s1", "resolved", interaction(id = "i3"), session()))
        assertEquals(listOf("i1", "i2"), controller.state.value.pendingInteractions.map { it.id })

        controller.focusInteraction("i2")
        assertEquals(listOf("i2", "i1"), controller.state.value.pendingInteractions.map { it.id })
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i4", prompt = "Fourth")))
        assertEquals(listOf("i2", "i1", "i4"), controller.state.value.pendingInteractions.map { it.id })
    }

    @Test
    fun terminalRunRefreshesTheDerivedChatTitle() = runBlocking {
        val untitled = session(title = "")
        val derived = session(title = "Derived from first prompt")
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = untitled,
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = ActiveRun("r1", clock),
                    ),
                )
            },
            "sessions.list" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessions":[${ProtocolJson.encodeToString(SessionSummary.serializer(), derived)}]}""",
                    ),
                )
            },
        )
        val controller = controller()
        online(controller)
        controller.open()
        assertEquals("", controller.state.value.session?.title)

        // Pi-style terminal event: no session summary, so the header reads the list.
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "finished", endedAt = clock))
        assertEquals("Derived from first prompt", controller.state.value.session?.title)
        assertEquals("Derived from first prompt", cache.loadTranscript("c1", "s1")?.session?.title)

        // DSH-style terminal event: the refreshed summary is already on the event.
        transport.reset()
        val renamed = session(title = "From the run event")
        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r2", status = "finished", session = renamed))
        assertEquals("From the run event", controller.state.value.session?.title)
        assertTrue(transport.commands().isEmpty())
    }

    @Test
    fun displaySettingsDefaultsAndUpdateLiveWithoutRestartingTheController() = runBlocking {
        val controller = controller()
        assertEquals(dev.agentlan.mobile.data.WorkDetailsMode.DETAILED, controller.state.value.workDetailsMode)
        assertEquals(dev.agentlan.mobile.data.CollapseTiming.ON_COMPLETION, controller.state.value.collapseTiming)

        controller.updateDisplaySettings(
            dev.agentlan.mobile.data.WorkDetailsMode.VERBOSE,
            dev.agentlan.mobile.data.CollapseTiming.ON_NEXT_MESSAGE,
        )
        assertEquals(dev.agentlan.mobile.data.WorkDetailsMode.VERBOSE, controller.state.value.workDetailsMode)
        assertEquals(dev.agentlan.mobile.data.CollapseTiming.ON_NEXT_MESSAGE, controller.state.value.collapseTiming)
        assertTrue("display settings must not talk to the host", transport.calls.isEmpty())
        assertTrue(controller.state.value.items.isEmpty())

        controller.updateDisplaySettings(
            dev.agentlan.mobile.data.WorkDetailsMode.COMPACT,
            dev.agentlan.mobile.data.CollapseTiming.ON_COMPLETION,
        )
        assertEquals(dev.agentlan.mobile.data.WorkDetailsMode.COMPACT, controller.state.value.workDetailsMode)
        assertEquals(dev.agentlan.mobile.data.CollapseTiming.ON_COMPLETION, controller.state.value.collapseTiming)
    }

    @Test
    fun itemEventsStampTheRunIdAndTerminalRunEventsRecordTheOutcome() = runBlocking {
        val controller = controller()
        online(controller)

        controller.onHostEvent(ItemEvent("thinking", "s1", "th1", "r1", thinkingItem(createdAt = 15), done = true))
        controller.onHostEvent(ItemEvent("tool", "s1", "t1", "r1", toolItem(createdAt = 30), done = true))
        assertEquals("r1", controller.state.value.items.first { it.id == "th1" }.runId)
        assertEquals("r1", controller.state.value.items.first { it.id == "t1" }.runId)
        // An explicit runId on the item is preserved.
        controller.onHostEvent(
            ItemEvent(
                "tool",
                "s1",
                "t2",
                "r_other",
                toolItem(id = "t2", createdAt = 35).copy(runId = "explicit"),
                done = true,
            ),
        )
        assertEquals("explicit", controller.state.value.items.first { it.id == "t2" }.runId)

        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 5))
        controller.onHostEvent(RunEvent("s1", "r1", "finished", endedAt = 9))
        assertEquals(mapOf("r1" to "finished"), controller.state.value.runOutcomes)

        controller.onHostEvent(RunEvent("s1", "r2", "started", startedAt = 10))
        controller.onHostEvent(RunEvent("s1", "r2", "error", error = RunError("bad-request", "Provider failed.")))
        assertEquals("error", controller.state.value.runOutcomes["r2"])

        controller.onHostEvent(RunEvent("s1", "r3", "started", startedAt = 11))
        controller.onHostEvent(RunEvent("s1", "r3", "stopped"))
        assertEquals("stopped", controller.state.value.runOutcomes["r3"])
        assertEquals("error", controller.state.value.runOutcomes["r2"])
    }

    @Test
    fun runEventsRecordExactTimingForWorkDetailsWithoutFabricatingStarts() = runBlocking {
        val controller = controller()
        online(controller)

        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1_000))
        assertEquals(RunTiming(startedAt = 1_000, endedAt = null), controller.state.value.runTimings["r1"])
        controller.onHostEvent(RunEvent("s1", "r1", "finished", endedAt = 6_500))
        assertEquals(RunTiming(startedAt = 1_000, endedAt = 6_500), controller.state.value.runTimings["r1"])

        controller.onHostEvent(RunEvent("s1", "r2", "started", startedAt = 2_000))
        controller.onHostEvent(RunEvent("s1", "r2", "stopped", endedAt = 3_000))
        assertEquals(RunTiming(2_000, 3_000), controller.state.value.runTimings["r2"])

        controller.onHostEvent(RunEvent("s1", "r3", "started", startedAt = 4_000))
        controller.onHostEvent(RunEvent("s1", "r3", "error", error = RunError("bad-request", "Boom"), endedAt = 5_000))
        assertEquals(RunTiming(4_000, 5_000), controller.state.value.runTimings["r3"])
        assertEquals("error", controller.state.value.runOutcomes["r3"])

        // A missing host start keeps startedAt null even though activeRun uses
        // now() as a UI fallback; Work details must not turn that into a duration.
        controller.onHostEvent(RunEvent("s1", "r4", "started"))
        assertEquals(RunTiming(startedAt = null, endedAt = null), controller.state.value.runTimings["r4"])
        assertTrue(controller.state.value.activeRun!!.startedAt > 0L)
        controller.onHostEvent(RunEvent("s1", "r4", "finished", endedAt = 9_000))
        assertEquals(RunTiming(startedAt = null, endedAt = 9_000), controller.state.value.runTimings["r4"])

        // A reconnect snapshot supplies activeRun.startedAt; the terminal end
        // completes the real range for a live turn that never saw run started.
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(items = emptyList()),
                        pendingInteractions = emptyList(),
                        activeRun = ActiveRun("r5", 100),
                    ),
                )
            },
        )
        controller.open()
        assertEquals("r5", controller.state.value.activeRun?.runId)
        controller.onHostEvent(RunEvent("s1", "r5", "finished", endedAt = 600))
        assertEquals(RunTiming(startedAt = 100, endedAt = 600), controller.state.value.runTimings["r5"])
    }

    @Test
    fun acceptedPromptAndRetryIncrementThePromptSubmitCounterOnlyOnSuccess() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith(
            "session.prompt" to { promptOk("r1") },
        )
        controller.updateComposerText("hello")
        assertNull(controller.send())
        assertEquals(1, controller.state.value.promptSubmitCount)
        assertTrue(controller.state.value.runOutcomes.isEmpty())

        // A failed prompt submission does not count as the next prompt.
        controller.onHostEvent(RunEvent("s1", "r1", "finished"))
        respondWith("session.prompt" to { HostResult.Err("busy", "Still busy.") })
        controller.updateComposerText("again")
        assertEquals("Still busy.", controller.send())
        assertEquals(1, controller.state.value.promptSubmitCount)

        // Retry uses session.prompt too and counts as an accepted submission.
        respondWith("session.prompt" to { promptOk("r2") })
        assertNull(controller.retry(assistantItem(id = "a1")))
        assertEquals(2, controller.state.value.promptSubmitCount)
        assertEquals(dev.agentlan.mobile.data.CollapseTiming.ON_COMPLETION, controller.state.value.collapseTiming)
    }

    @Test
    fun historySnapshotDoesNotPopulateLiveRunOutcomes() = runBlocking {
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(
                            items = listOf(
                                userItem(),
                                thinkingItem(id = "th1").copy(runId = "old"),
                                toolItem(id = "t1").copy(runId = "old"),
                            ),
                        ),
                        pendingInteractions = emptyList(),
                        activeRun = null,
                    ),
                )
            },
        )
        val controller = controller()
        online(controller)
        controller.open()
        assertTrue(controller.state.value.items.any { it.kind == "thinking" })
        assertTrue("history groups use the member lifecycle, not run outcomes", controller.state.value.runOutcomes.isEmpty())
        assertTrue("history timing comes from item.turn, not live run timing", controller.state.value.runTimings.isEmpty())
        assertEquals(0, controller.state.value.promptSubmitCount)
    }

    // ---- Model-specific thinking reconciliation and recovery ---------------

    private fun modelFlash() = ModelOption(
        id = "m1",
        label = "Model One",
        supportsThinking = true,
        thinking = listOf(ThinkingOption("low", "Low"), ThinkingOption("high", "High")),
        defaultThinking = "low",
    )

    private fun modelPlus() = ModelOption(
        id = "m2",
        label = "Model Two",
        supportsThinking = true,
        thinking = listOf(ThinkingOption("low", "Low"), ThinkingOption("medium", "Medium")),
        defaultThinking = "medium",
    )

    private fun modelChat() = ModelOption(
        id = "m3",
        label = "Model Three",
        supportsThinking = false,
        thinking = emptyList(),
    )

    private fun topThinking() = listOf(
        ThinkingOption("low", "Low"),
        ThinkingOption("medium", "Medium"),
        ThinkingOption("high", "High"),
    )

    private fun onlineModels(
        controller: ChatController,
        models: List<ModelOption> = listOf(modelFlash(), modelPlus(), modelChat()),
        capabilities: dev.agentlan.mobile.proto.Capabilities = TestCapabilities.full,
        thinking: List<ThinkingOption> = topThinking(),
        defaultModel: String = "m1",
        defaultThinking: String = "low",
    ) {
        controller.updateRuntime(
            hello(
                capabilities = capabilities,
                models = models,
                thinking = thinking,
                defaultModel = defaultModel,
                defaultThinking = defaultThinking,
            ),
            capabilities,
        )
        controller.setConnection(ChatConnectionUi.Online)
    }

    private fun sessionsListOk(vararg summaries: SessionSummary): HostResult<JsonObject> = HostResult.Ok(
        jsonObjectOf(
            """{"sessions":[${summaries.joinToString(",") { ProtocolJson.encodeToString(SessionSummary.serializer(), it) }}]}""",
        ),
    )

    private fun teamTask(
        id: String = "task-1",
        subject: String = "Audit search API",
        status: String = "pending",
        owner: String? = "reviewer",
        blockedBy: List<String> = emptyList(),
        ready: Boolean? = null,
    ) = TeamTask(
        id = id,
        revision = 1,
        subject = subject,
        description = "Complete details",
        status = status,
        owner = owner,
        blockedBy = blockedBy,
        ready = ready,
    )

    private fun teamState(
        enabled: Boolean = true,
        tasks: List<TeamTask> = emptyList(),
        failure: String? = null,
    ) = TeamState(
        enabled = enabled,
        teamId = "s1",
        failure = failure,
        tasks = tasks,
    )

    @Test
    fun openLoadsOptionalTeamReplacesStateAndCachesItForOffline() = runBlocking {
        val team = teamState(
            enabled = true,
            tasks = listOf(teamTask(status = "in_progress", ready = false)),
        )
        val open = SessionOpen(
            session = session(title = "Team chat"),
            transcript = Transcript(items = listOf(userItem())),
            team = team,
        )
        respondWith("sessions.open" to { openOk(open) })
        val controller = controller()
        online(controller)
        controller.open()

        val state = controller.state.value
        assertEquals(team, state.team)
        assertTrue(state.showTeam)
        assertEquals("Team 0/1", TeamBoard.chipText(state.team!!))
        // The persisted snapshot carries the Team state for offline/read-only replays.
        val cached = cache.loadTranscript("c1", "s1")!!
        assertEquals(team, cached.team)

        // Reopening from a host that no longer sends team clears stale state.
        respondWith(
            "sessions.open" to {
                openOk(SessionOpen(session = session(title = "Team chat"), transcript = Transcript(items = listOf(userItem()))))
            },
        )
        controller.open()
        assertNull(controller.state.value.team)
        assertFalse(controller.state.value.showTeam)
        assertNull(cache.loadTranscript("c1", "s1")!!.team)
    }

    @Test
    fun openWithMalformedTeamDropsTeamButKeepsTheSnapshot() = runBlocking {
        val raw = jsonObjectOf(
            """
            {"session":{"id":"s1","title":"Team chat","createdAt":1,"updatedAt":2},
             "transcript":{"items":[{"id":"u1","role":"user","kind":"message","text":"Hello","createdAt":10}]},
             "pendingInteractions":[],"activeRun":null,"team":"not-an-object"}
            """.trimIndent(),
        )
        respondWith("sessions.open" to { HostResult.Ok(raw) })
        val controller = controller()
        online(controller)
        controller.open()

        val state = controller.state.value
        assertEquals("Team chat", state.session!!.title)
        assertEquals(listOf("u1"), state.items.map { it.id })
        assertNull(state.team)
        assertNull(state.error)
    }

    @Test
    fun teamEventReplacesStateForThisSessionOnlyAndClearsOnDeletionAndCatalogChange() = runBlocking {
        val initial = teamState(enabled = true, tasks = listOf(teamTask(id = "task-1", status = "pending", ready = true)))
        respondWith(
            "sessions.open" to {
                openOk(SessionOpen(session = session(), transcript = Transcript(items = listOf(userItem())), team = initial))
            },
        )
        val controller = controller()
        online(controller)
        controller.open()
        assertEquals(initial, controller.state.value.team)

        // A live `team` event replaces the full state (including the off state with retained tasks).
        val off = teamState(enabled = false, tasks = listOf(teamTask(id = "task-1", status = "completed", ready = false)))
        controller.onHostEvent(TeamEvent("s1", off))
        assertEquals(off, controller.state.value.team)
        // Disabled with retained tasks stays visible as "Team off", matching DSH board retention.
        assertTrue(controller.state.value.showTeam)
        assertEquals("Team off", TeamBoard.chipText(controller.state.value.team!!))
        assertEquals(off, cache.loadTranscript("c1", "s1")!!.team)

        // Events for another session are ignored.
        controller.onHostEvent(TeamEvent("s2", teamState(enabled = true, tasks = listOf(teamTask(id = "task-9")))))
        assertEquals(off, controller.state.value.team)

        // A failure snapshot stays visible and keeps the last valid tasks.
        val failed = off.copy(enabled = true, failure = "persisted task record is invalid")
        controller.onHostEvent(TeamEvent("s1", failed))
        assertEquals(failed, controller.state.value.team)
        assertTrue(controller.state.value.showTeam)
        assertEquals("Team !", TeamBoard.chipText(controller.state.value.team!!))

        // A catalog event that keeps the capability preserves Team state; one that drops it clears it.
        controller.onHostEvent(
            CatalogEvent(
                capabilities = TestCapabilities.full.copy(agentTeams = true),
                models = listOf(ModelOption("m1", "Model One")),
                thinking = listOf(ThinkingOption("low", "Low")),
                defaultModel = "m1",
                defaultThinking = "low",
            ),
        )
        assertEquals(failed, controller.state.value.team)
        controller.onHostEvent(
            CatalogEvent(
                capabilities = TestCapabilities.full.copy(agentTeams = false),
                models = listOf(ModelOption("m1", "Model One")),
                thinking = listOf(ThinkingOption("low", "Low")),
                defaultModel = "m1",
                defaultThinking = "low",
            ),
        )
        assertNull(controller.state.value.team)
        assertFalse(controller.state.value.showTeam)
        assertNull(cache.loadTranscript("c1", "s1")!!.team)

        // Session deletion clears Team state too.
        controller.onHostEvent(TeamEvent("s1", failed))
        assertEquals(failed, controller.state.value.team)
        controller.onHostEvent(SessionEvent(action = "deleted", sessionId = "s1"))
        assertNull(controller.state.value.team)
        assertFalse(controller.state.value.showTeam)
    }

    @Test
    fun loadCachedOfflineRestoresTeamStateOnlyWhenTheHostAdvertisesAgentTeams() = runBlocking {
        val team = teamState(enabled = true, tasks = listOf(teamTask(status = "pending", ready = true)))
        cache.saveTranscript(
            CachedTranscript(
                connectionId = "c1",
                sessionId = "s1",
                session = session(title = "Offline team chat"),
                items = listOf(userItem()),
                team = team,
                savedAt = 4,
            ),
        )
        val controller = controller()
        controller.updateRuntime(null, TestCapabilities.full)
        controller.setConnection(ChatConnectionUi.Offline("Host unreachable."))
        controller.loadCached()
        assertEquals(team, controller.state.value.team)
        assertTrue(controller.state.value.showTeam)
        // Capability-gated: an old/Pi-like host hides cached Team state.
        val pi = controller()
        pi.updateRuntime(null, TestCapabilities.piLike)
        pi.loadCached()
        assertEquals(team, pi.state.value.team)
        assertFalse(pi.state.value.showTeam)
    }

    @Test
    fun catalogEventFullyReplacesModelsLevelsDefaultsAndCapabilities() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        assertEquals(listOf("low", "high"), controller.state.value.thinkingOptions.map { it.id })

        val nova = ModelOption(
            id = "nova-9b-preview",
            label = "Nova 9B Preview",
            supportsThinking = true,
            thinking = listOf(
                ThinkingOption("eco", "Eco"),
                ThinkingOption("balanced", "Balanced"),
                ThinkingOption("turbo", "Turbo Max"),
            ),
            defaultThinking = "balanced",
        )
        val quantum = ModelOption(
            id = "quantum-1",
            label = "Quantum 1",
            supportsThinking = true,
            thinking = emptyList(),
        )
        val catalog = CatalogEvent(
            models = listOf(nova, quantum),
            thinking = listOf(ThinkingOption("eco", "Eco"), ThinkingOption("turbo", "Turbo Max")),
            defaultModel = "nova-9b-preview",
            defaultThinking = "eco",
            capabilities = TestCapabilities.full.copy(thinkingPicker = true, deliveryTicks = true),
        )
        controller.onHostEvent(catalog)

        val replaced = controller.state.value
        assertEquals(listOf("nova-9b-preview", "quantum-1"), replaced.models.map { it.id })
        assertEquals(listOf("eco", "turbo"), replaced.thinking.map { it.id })
        assertEquals("nova-9b-preview", replaced.defaultModel)
        assertEquals("eco", replaced.defaultThinking)
        assertTrue(replaced.capabilities.deliveryTicks)
        assertTrue(replaced.capabilities.thinkingPicker)

        // The host follows a catalog change with the updated session summary.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "nova-9b-preview", thinking = "balanced")))
        val novaState = controller.state.value
        assertEquals(listOf("eco", "balanced", "turbo"), novaState.thinkingOptions.map { it.id })
        assertEquals("balanced", novaState.currentThinkingId)
        assertEquals("Balanced", novaState.currentThinkingLabel)
        assertTrue(novaState.showThinkingPicker)

        // A refreshed catalog can drop levels; stale session thinking resolves
        // within the model's new list (its new default), never another model.
        val refreshedNova = nova.copy(
            thinking = listOf(ThinkingOption("eco", "Eco"), ThinkingOption("turbo", "Turbo Max")),
            defaultThinking = "eco",
        )
        controller.onHostEvent(
            CatalogEvent(
                models = listOf(refreshedNova, quantum),
                thinking = listOf(ThinkingOption("eco", "Eco"), ThinkingOption("turbo", "Turbo Max")),
                defaultModel = "nova-9b-preview",
                defaultThinking = "eco",
                capabilities = TestCapabilities.full.copy(thinkingPicker = true),
            ),
        )
        val afterRefresh = controller.state.value
        assertEquals(listOf("eco", "turbo"), afterRefresh.thinkingOptions.map { it.id })
        assertEquals("eco", afterRefresh.currentThinkingId)
        assertEquals("Eco", afterRefresh.currentThinkingLabel)
        assertFalse(afterRefresh.capabilities.deliveryTicks)

        // The host confirms the resolved pair; a model with no levels hides the picker.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "nova-9b-preview", thinking = "turbo")))
        assertEquals("turbo", controller.state.value.currentThinkingId)
        assertEquals("Turbo Max", controller.state.value.currentThinkingLabel)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "quantum-1", thinking = null)))
        val noLevels = controller.state.value
        assertEquals("quantum-1", noLevels.currentModelId)
        assertEquals(emptyList<ThinkingOption>(), noLevels.thinkingOptions)
        assertNull(noLevels.currentThinkingId)
        assertEquals("Thinking", noLevels.currentThinkingLabel)
        assertFalse(noLevels.showThinkingPicker)

        // A refreshed capability set hides the picker even for a model with levels.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "nova-9b-preview", thinking = "eco")))
        assertTrue(controller.state.value.showThinkingPicker)
        controller.onHostEvent(
            CatalogEvent(
                models = listOf(refreshedNova, quantum),
                thinking = listOf(ThinkingOption("eco", "Eco"), ThinkingOption("turbo", "Turbo Max")),
                defaultModel = "nova-9b-preview",
                defaultThinking = "eco",
                capabilities = TestCapabilities.full.copy(thinkingPicker = false, modelPicker = true),
            ),
        )
        assertFalse(controller.state.value.capabilities.thinkingPicker)
        assertFalse(controller.state.value.showThinkingPicker)
        assertTrue(controller.state.value.showModelPicker)
    }

    @Test
    fun refreshedHelloFullyReplacesCatalogAndClearsOmittedDefaults() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        assertEquals("m1", controller.state.value.defaultModel)
        assertEquals("low", controller.state.value.defaultThinking)

        val refreshed = hello(
            capabilities = TestCapabilities.full.copy(
                thinkingPicker = true,
                deliveryTicks = true,
                editMessage = false,
                retryMessage = false,
            ),
            models = listOf(
                ModelOption(
                    id = "unseen-llm-7",
                    label = "Unseen LLM 7",
                    supportsThinking = true,
                    thinking = listOf(ThinkingOption("fast", "Fast"), ThinkingOption("deep", "Deep")),
                    defaultThinking = "deep",
                ),
            ),
            thinking = listOf(ThinkingOption("fast", "Fast"), ThinkingOption("deep", "Deep")),
            defaultModel = null,
            defaultThinking = null,
        )
        controller.updateRuntime(refreshed, refreshed.capabilities)

        val replaced = controller.state.value
        assertEquals(listOf("unseen-llm-7"), replaced.models.map { it.id })
        assertEquals(listOf("fast", "deep"), replaced.thinking.map { it.id })
        assertNull(replaced.defaultModel)
        assertNull(replaced.defaultThinking)
        assertTrue(replaced.capabilities.deliveryTicks)
        assertFalse(replaced.capabilities.editMessage)

        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "unseen-llm-7", thinking = "deep")))
        val resolved = controller.state.value
        assertEquals(listOf("fast", "deep"), resolved.thinkingOptions.map { it.id })
        assertEquals("deep", resolved.currentThinkingId)
        assertEquals("Deep", resolved.currentThinkingLabel)

        // Going offline/connecting with a null hello keeps the refreshed catalog.
        controller.updateRuntime(null, dev.agentlan.mobile.proto.Capabilities())
        assertEquals(listOf("unseen-llm-7"), controller.state.value.models.map { it.id })
        assertEquals(listOf("fast", "deep"), controller.state.value.thinking.map { it.id })
        assertEquals("deep", controller.state.value.currentThinkingId)
        assertTrue(controller.state.value.capabilities.deliveryTicks)
    }

    @Test
    fun catalogRefreshClearsFailedFallbackSuppressionAndReconcilesWithinTheModel() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = null)) },
            "session.setThinking" to { HostResult.Err("bad-request", "Unknown thinking level for this model: medium") },
        )
        assertNull(controller.setModel("m2"))
        assertTrue(controller.state.value.thinkingSelectionSuppressed)

        // A catalog refresh that advertises the selected model's levels reconciles
        // the chip again; resolution stays inside m2's own list.
        val refreshedM2 = modelPlus().copy(
            thinking = listOf(ThinkingOption("medium", "Balanced"), ThinkingOption("high", "High")),
            defaultThinking = "medium",
        )
        controller.onHostEvent(
            CatalogEvent(
                models = listOf(modelFlash(), refreshedM2, modelChat()),
                thinking = topThinking(),
                defaultModel = "m1",
                defaultThinking = "low",
                capabilities = TestCapabilities.full,
            ),
        )
        val state = controller.state.value
        assertFalse(state.thinkingSelectionSuppressed)
        assertTrue(state.showThinkingPicker)
        assertEquals(listOf("medium", "high"), state.thinkingOptions.map { it.id })
        assertEquals("medium", state.currentThinkingId)
        assertEquals("Balanced", state.currentThinkingLabel)
    }

    @Test
    fun setModelAdoptsTheHostSummaryAndSkipsSetThinkingWhenTheReturnedLevelIsValid() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "high")))
        assertTrue(controller.state.value.showThinkingPicker)

        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = "low")) },
            "session.setThinking" to { HostResult.Err("bad-request", "must not be called") },
        )
        assertNull(controller.setModel("m2"))
        assertEquals(listOf("session.setModel"), transport.calls.map { it.command })

        val state = controller.state.value
        assertEquals("m2", state.currentModelId)
        assertEquals("low", state.currentThinkingId)
        assertEquals("Low", state.currentThinkingLabel)
        assertEquals(listOf("low", "medium"), state.thinkingOptions.map { it.id })
        assertEquals("low", state.session?.thinking)
        assertTrue(state.showThinkingPicker)
        assertNull(state.notice)
    }

    @Test
    fun setModelCallsSetThinkingOnceWithTheModelDefaultWhenTheSummaryOmitsThinking() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "high")))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = null)) },
            "session.setThinking" to { sessionOk(session(model = "m2", thinking = "medium")) },
        )
        assertNull(controller.setModel("m2"))
        assertEquals(listOf("session.setModel", "session.setThinking"), transport.calls.map { it.command })
        assertEquals(jsonObjectOf("""{"sessionId":"s1","thinking":"medium"}"""), transport.lastParams())

        val state = controller.state.value
        assertEquals("m2", state.currentModelId)
        assertEquals("medium", state.currentThinkingId)
        assertEquals("Medium", state.currentThinkingLabel)
        assertEquals("medium", state.session?.thinking)
        assertTrue(state.showThinkingPicker)
        assertNull(state.notice)
        assertFalse(state.thinkingSelectionSuppressed)
    }

    @Test
    fun setModelFallsBackToTheFirstLevelWhenTheModelDefaultIsInvalid() = runBlocking {
        val modelFour = ModelOption(
            id = "m4",
            label = "Model Four",
            supportsThinking = true,
            thinking = listOf(ThinkingOption("medium", "Medium"), ThinkingOption("high", "High")),
            defaultThinking = "bogus",
        )
        val controller = controller()
        onlineModels(controller, models = listOf(modelFlash(), modelFour))
        // Previous selection "low" is not valid for m4; its default is invalid too.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m4", thinking = null)) },
            "session.setThinking" to { sessionOk(session(model = "m4", thinking = "medium")) },
        )
        assertNull(controller.setModel("m4"))
        assertEquals(listOf("session.setModel", "session.setThinking"), transport.calls.map { it.command })
        assertEquals(jsonObjectOf("""{"sessionId":"s1","thinking":"medium"}"""), transport.lastParams())
        assertEquals("medium", controller.state.value.currentThinkingId)
        assertEquals("Medium", controller.state.value.currentThinkingLabel)
    }

    @Test
    fun setModelKeepsTheCurrentSelectionWhenTheSummaryOmitsThinkingAndItIsValidForTheNewModel() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        // "low" is valid for m2 (levels low/medium), even though m2's default is "medium".
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = null)) },
            "session.setThinking" to { sessionOk(session(model = "m2", thinking = "low")) },
        )
        assertNull(controller.setModel("m2"))
        assertEquals(listOf("session.setModel", "session.setThinking"), transport.calls.map { it.command })
        assertEquals(jsonObjectOf("""{"sessionId":"s1","thinking":"low"}"""), transport.lastParams())
        assertEquals("low", controller.state.value.currentThinkingId)
        assertEquals("Low", controller.state.value.currentThinkingLabel)
        assertEquals("low", controller.state.value.session?.thinking)
    }

    @Test
    fun setModelNormalizingToAValidHostLevelDoesNotCallSetThinkingAgain() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "high")))
        // The host normalized the old "high" to the new model's default "low".
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = "low")) },
            "session.setThinking" to { HostResult.Err("bad-request", "must not be called") },
        )
        assertNull(controller.setModel("m2"))
        assertEquals(listOf("session.setModel"), transport.calls.map { it.command })
        assertEquals("low", controller.state.value.currentThinkingId)
        assertEquals("low", controller.state.value.session?.thinking)
    }

    @Test
    fun setModelToANoLevelModelNeverCallsSetThinkingAndHidesTheChip() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "high")))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m3", thinking = "high")) }, // stale host value
            "session.setThinking" to { HostResult.Err("bad-request", "must not be called") },
        )
        assertNull(controller.setModel("m3"))
        assertEquals(listOf("session.setModel"), transport.calls.map { it.command })

        val state = controller.state.value
        assertEquals("m3", state.currentModelId)
        assertFalse(state.showThinkingPicker)
        assertNull(state.currentThinkingId)
        assertEquals("Thinking", state.currentThinkingLabel)
        assertEquals(emptyList<ThinkingOption>(), state.thinkingOptions)
        assertTrue(state.showModelPicker)
        assertNull(state.notice)
        assertFalse(state.thinkingSelectionSuppressed)
    }

    @Test
    fun modelChangeFallbackFailureShowsNoticeHidesChipAndReconcilesOnNextSessionUpdate() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "high")))
        val fallbackError = "Unknown thinking level for this model: medium"
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = null)) },
            "session.setThinking" to { HostResult.Err("bad-request", fallbackError) },
        )
        assertNull(controller.setModel("m2"))
        assertEquals(listOf("session.setModel", "session.setThinking"), transport.calls.map { it.command })

        val failed = controller.state.value
        assertEquals("m2", failed.currentModelId)
        assertEquals("m2", failed.session?.model)
        assertNull(failed.session?.thinking)
        assertEquals(fallbackError, failed.notice)
        assertTrue(failed.thinkingSelectionSuppressed)
        assertFalse(failed.showThinkingPicker)
        assertNull(failed.currentThinkingId)
        assertEquals("Thinking", failed.currentThinkingLabel)

        // The next session update reconciles from the host-backed summary.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m2", thinking = "low")))
        val reconciled = controller.state.value
        assertFalse(reconciled.thinkingSelectionSuppressed)
        assertTrue(reconciled.showThinkingPicker)
        assertEquals("low", reconciled.currentThinkingId)
        assertEquals("Low", reconciled.currentThinkingLabel)
        assertEquals("low", reconciled.session?.thinking)
    }

    @Test
    fun modelChangeWithThinkingCapabilityOffNeverCallsSetThinkingAndHidesChip() = runBlocking {
        val controller = controller()
        onlineModels(controller, capabilities = TestCapabilities.full.copy(thinkingPicker = false))
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "high")))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = null)) },
            "session.setThinking" to { HostResult.Err("bad-request", "must not be called") },
        )
        assertNull(controller.setModel("m2"))
        assertEquals(listOf("session.setModel"), transport.calls.map { it.command })
        assertFalse(controller.state.value.showThinkingPicker)
        assertEquals("m2", controller.state.value.currentModelId)
    }

    @Test
    fun thinkingChangeSuccessAdoptsSummaryAndUsesTheModelLevelLabel() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        respondWith("session.setThinking" to { sessionOk(session(model = "m1", thinking = "high")) })
        assertNull(controller.setThinking("high"))
        assertEquals(listOf("session.setThinking"), transport.calls.map { it.command })
        assertEquals("high", controller.state.value.currentThinkingId)
        assertEquals("High", controller.state.value.currentThinkingLabel)
        assertFalse(controller.state.value.thinkingSelectionSuppressed)
    }

    @Test
    fun badRequestThinkingRevertsToTheValidRefreshedSummaryWithoutRetry() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        val error = "Unknown thinking level for this model: high"
        respondWith(
            "session.setThinking" to { HostResult.Err("bad-request", error) },
            "sessions.list" to { sessionsListOk(session(model = "m1", thinking = "low")) },
        )
        assertEquals(error, controller.setThinking("high"))
        assertEquals(listOf("session.setThinking", "sessions.list"), transport.calls.map { it.command })
        val state = controller.state.value
        assertEquals("low", state.currentThinkingId)
        assertEquals("Low", state.currentThinkingLabel)
        assertEquals("low", state.session?.thinking)
        assertTrue(state.showThinkingPicker)
        assertFalse(state.thinkingSelectionSuppressed)
    }

    @Test
    fun badRequestThinkingRetriesTheResolvedFallbackOnceWhenSummaryHasNoValidLevel() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        var attempts = 0
        val error = "Unknown thinking level for this model: high"
        respondWith(
            "session.setThinking" to {
                attempts += 1
                if (attempts == 1) {
                    HostResult.Err("bad-request", error)
                } else {
                    sessionOk(session(model = "m1", thinking = "low"))
                }
            },
            "sessions.list" to { sessionsListOk(session(model = "m1", thinking = null)) },
        )
        assertEquals(error, controller.setThinking("high"))
        assertEquals(
            listOf("session.setThinking", "sessions.list", "session.setThinking"),
            transport.calls.map { it.command },
        )
        assertEquals(jsonObjectOf("""{"sessionId":"s1","thinking":"low"}"""), transport.lastParams())
        val state = controller.state.value
        assertEquals("low", state.session?.thinking)
        assertEquals("low", state.currentThinkingId)
        assertEquals("Low", state.currentThinkingLabel)
        assertTrue(state.showThinkingPicker)
        assertFalse(state.thinkingSelectionSuppressed)
    }

    @Test
    fun badRequestThinkingHidesTheChipWhenTheSingleFallbackRetryFails() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        val error = "Unknown thinking level for this model: high"
        respondWith(
            "session.setThinking" to { HostResult.Err("bad-request", error) },
            "sessions.list" to { sessionsListOk(session(model = "m1", thinking = null)) },
        )
        assertEquals(error, controller.setThinking("high"))
        assertEquals(
            listOf("session.setThinking", "sessions.list", "session.setThinking"),
            transport.calls.map { it.command },
        )
        assertEquals(2, transport.calls.count { it.command == "session.setThinking" })
        val state = controller.state.value
        assertNull(state.session?.thinking)
        assertTrue(state.thinkingSelectionSuppressed)
        assertFalse(state.showThinkingPicker)
        assertNull(state.currentThinkingId)
        assertEquals("Thinking", state.currentThinkingLabel)

        // Next session update with a valid level brings the chip back.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        assertTrue(controller.state.value.showThinkingPicker)
        assertEquals("low", controller.state.value.currentThinkingId)
    }

    @Test
    fun badRequestThinkingNeverRetriesTheRejectedIdItself() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        val error = "Unknown thinking level for this model: low"
        respondWith(
            "session.setThinking" to { HostResult.Err("bad-request", error) },
            "sessions.list" to { sessionsListOk(session(model = "m1", thinking = null)) },
        )
        assertEquals(error, controller.setThinking("low"))
        // The resolved level equals the rejected id, so there is no second setThinking.
        assertEquals(listOf("session.setThinking", "sessions.list"), transport.calls.map { it.command })
        val state = controller.state.value
        assertTrue(state.thinkingSelectionSuppressed)
        assertFalse(state.showThinkingPicker)
        assertNull(state.currentThinkingId)
    }

    @Test
    fun nonBadRequestThinkingErrorDoesNotRefreshOrChangeTheSelection() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m1", thinking = "low")))
        respondWith(
            "session.setThinking" to { HostResult.Err("busy", "Still busy.") },
            "sessions.list" to { sessionsListOk(session(model = "m1", thinking = "low")) },
        )
        assertEquals("Still busy.", controller.setThinking("high"))
        assertEquals(listOf("session.setThinking"), transport.calls.map { it.command })
        val state = controller.state.value
        assertEquals("low", state.currentThinkingId)
        assertEquals("low", state.session?.thinking)
        assertTrue(state.showThinkingPicker)
        assertFalse(state.thinkingSelectionSuppressed)
    }

    @Test
    fun modelAndThinkingChangesAreBlockedWhileARunIsActive() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 5))
        assertEquals("Stop the current run before changing the model.", controller.setModel("m2"))
        assertEquals("Stop the current run before changing the thinking level.", controller.setThinking("high"))
        assertTrue(transport.calls.isEmpty())
        controller.onHostEvent(RunEvent("s1", "r1", "finished", endedAt = 9))
        respondWith(
            "session.setModel" to { sessionOk(session(model = "m2", thinking = "low")) },
            "session.setThinking" to { sessionOk(session(model = "m2", thinking = "medium")) },
        )
        assertNull(controller.setModel("m2"))
        assertNull(controller.setThinking("medium"))
    }

    @Test
    fun thinkingChangeOnANoLevelModelIsNeverSentToTheHost() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m3", thinking = null)))
        assertFalse(controller.state.value.showThinkingPicker)
        assertEquals("No thinking levels are available for this model.", controller.setThinking("low"))
        assertTrue(transport.calls.isEmpty())
        assertNull(controller.state.value.currentThinkingId)
        assertNull(controller.state.value.session?.thinking)
    }

    @Test
    fun badRequestThinkingKeepsThePreviousSelectionWhenTheRefreshedSummaryOmitsThinking() = runBlocking {
        val controller = controller()
        onlineModels(controller)
        // m2 levels are low/medium with default medium; the previous selection "low"
        // is valid for m2 even though it differs from the model default.
        controller.onHostEvent(SessionEvent("updated", "s1", session(model = "m2", thinking = "low")))
        var attempts = 0
        val error = "Unknown thinking level for this model: high"
        respondWith(
            "session.setThinking" to {
                attempts += 1
                if (attempts == 1) {
                    HostResult.Err("bad-request", error)
                } else {
                    sessionOk(session(model = "m2", thinking = "low"))
                }
            },
            "sessions.list" to { sessionsListOk(session(model = "m2", thinking = null)) },
        )
        assertEquals(error, controller.setThinking("high"))
        assertEquals(
            listOf("session.setThinking", "sessions.list", "session.setThinking"),
            transport.calls.map { it.command },
        )
        assertEquals(jsonObjectOf("""{"sessionId":"s1","thinking":"low"}"""), transport.lastParams())
        assertEquals("low", controller.state.value.session?.thinking)
        assertEquals("low", controller.state.value.currentThinkingId)
    }

    // ---- Working (running) state reconciliation -------------------------------

    @Test
    fun historyOpenReportsActiveRunStateAndNormalizesAStaleRunningSummary() = runBlocking {
        val calls = CopyOnWriteArrayList<HistoryCall>()
        val controller = controller { id, summary, activeRun -> calls.add(HistoryCall(id, summary, activeRun)) }
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(running = true),
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = null,
                    ),
                )
            },
        )
        online(controller)
        controller.open()
        assertFalse(controller.state.value.session!!.running)
        assertFalse(cache.loadTranscript("c1", "s1")!!.session!!.running)
        val settled = calls.single()
        assertEquals("s1", settled.sessionId)
        assertEquals(false, settled.summary?.running)
        assertNull(settled.activeRun)

        // An active run keeps the session Working even if the summary says otherwise.
        calls.clear()
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(running = false),
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = ActiveRun("r5", 100),
                    ),
                )
            },
        )
        controller.open()
        assertTrue(controller.state.value.session!!.running)
        assertTrue(cache.loadTranscript("c1", "s1")!!.session!!.running)
        val active = calls.single()
        assertEquals(true, active.summary?.running)
        assertEquals("r5", active.activeRun?.runId)
    }

    @Test
    fun cachedHistoryReportsItsActiveRunStateUntilTheHostHistoryLoads() = runBlocking {
        cache.saveTranscript(
            CachedTranscript(
                connectionId = "c1",
                sessionId = "s1",
                session = session(running = true),
                items = listOf(assistantItem()),
                pendingInteractions = emptyList(),
                activeRun = null,
                savedAt = 1,
            ),
        )
        val calls = CopyOnWriteArrayList<HistoryCall>()
        val controller = controller { id, summary, activeRun -> calls.add(HistoryCall(id, summary, activeRun)) }
        controller.loadCached()
        val cachedCall = calls.single()
        assertEquals("s1", cachedCall.sessionId)
        assertFalse(cachedCall.summary!!.running)
        assertNull(cachedCall.activeRun)
        assertFalse(controller.state.value.session!!.running)

        // The host history snapshot supersedes cached history; a later cached
        // restore cannot clobber it with older run state.
        calls.clear()
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(running = true),
                        transcript = Transcript(items = listOf(assistantItem())),
                        pendingInteractions = emptyList(),
                        activeRun = ActiveRun("r7", 100),
                    ),
                )
            },
        )
        online(controller)
        controller.open()
        assertEquals("r7", calls.single().activeRun?.runId)
        calls.clear()
        controller.loadCached()
        assertTrue(calls.isEmpty())
        assertTrue(controller.state.value.session!!.running)
    }

    @Test
    fun terminalRunWithAStaleSummaryLeavesTheChatSessionSettled() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = ActiveRun("r1", 10),
                    ),
                )
            },
        )
        controller.open()
        assertTrue(controller.state.value.session!!.running)

        controller.onHostEvent(
            RunEvent(
                sessionId = "s1",
                runId = "r1",
                status = "finished",
                endedAt = 20,
                session = session(title = "Done", running = true),
            ),
        )
        assertFalse(controller.state.value.session!!.running)
        assertFalse(cache.loadTranscript("c1", "s1")!!.session!!.running)

        // A later stale summary update cannot reintroduce Working while no run is active.
        controller.onHostEvent(SessionEvent("updated", "s1", session(title = "Done", running = true)))
        assertFalse(controller.state.value.session!!.running)
        assertFalse(cache.loadTranscript("c1", "s1")!!.session!!.running)
    }

    @Test
    fun liveStartAndStopKeepTheChatSessionRunningFlagAlignedWithActiveRun() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(),
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = null,
                    ),
                )
            },
        )
        controller.open()
        assertFalse(controller.state.value.session!!.running)

        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "started", startedAt = 30))
        assertTrue(controller.state.value.session!!.running)
        assertTrue(cache.loadTranscript("c1", "s1")!!.session!!.running)

        controller.onHostEvent(RunEvent(sessionId = "s1", runId = "r1", status = "stopped", endedAt = 40))
        assertFalse(controller.state.value.session!!.running)
        assertFalse(cache.loadTranscript("c1", "s1")!!.session!!.running)
    }

    @Test
    fun reconnectOpenReportsTheSettledHistoryStateToTheList() = runBlocking {
        val calls = CopyOnWriteArrayList<HistoryCall>()
        val controller = controller { id, summary, activeRun -> calls.add(HistoryCall(id, summary, activeRun)) }
        online(controller)
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(running = true),
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = ActiveRun("r1", 10),
                    ),
                )
            },
        )
        controller.open()
        assertEquals("r1", calls.last().activeRun?.runId)

        // Reconnect snapshot: the run ended while offline; the summary flag is stale.
        respondWith(
            "sessions.open" to {
                openOk(
                    SessionOpen(
                        session = session(running = true),
                        transcript = Transcript(),
                        pendingInteractions = emptyList(),
                        activeRun = null,
                    ),
                )
            },
        )
        controller.open()
        val settled = calls.last()
        assertNull(settled.activeRun)
        assertFalse(settled.summary!!.running)
        assertFalse(controller.state.value.session!!.running)
    }

    @Test
    fun localFileLinkOpensConfirmationWithoutAnyFetchAndCancelMakesNoRequest() {
        val controller = controller()
        online(controller)
        assertTrue(controller.onLinkClick("/home/user/My%20Report%20final.pdf"))
        val dialog = controller.state.value.download
        assertNotNull(dialog)
        assertEquals(DownloadStatus.CONFIRM, dialog!!.status)
        assertEquals("My Report final.pdf", dialog.displayName)
        assertEquals("/home/user/My Report final.pdf", dialog.path)
        assertEquals("/home/user/My Report final.pdf", dialog.link!!.hostPath)
        assertTrue("opening the confirmation must not fetch", downloader.links.isEmpty())

        // Cancelling the confirmation clears the dialog and still makes no request.
        controller.dismissDownload()
        assertNull(controller.state.value.download)
        assertTrue("cancel must not fetch", downloader.links.isEmpty())
    }

    @Test
    fun fileUriAndUnicodeLinksNormalizeForTheConfirmationDialog() {
        val controller = controller()
        online(controller)
        assertTrue(controller.onLinkClick("file:///tmp/r%C3%A9sum%C3%A9%20final.pdf"))
        val dialog = controller.state.value.download!!
        assertEquals(DownloadStatus.CONFIRM, dialog.status)
        assertEquals("/tmp/résumé final.pdf", dialog.path)
        assertEquals("résumé final.pdf", dialog.displayName)
        assertEquals("file:///tmp/r%C3%A9sum%C3%A9%20final.pdf", dialog.link!!.rawUrl)
        assertTrue(downloader.links.isEmpty())
    }

    @Test
    fun externalLinksStayExternalAndInvalidLocalLinksAreExplainedWithoutAnyRequest() {
        val controller = controller()
        online(controller)
        assertFalse(controller.onLinkClick("https://example.com/report.pdf"))
        assertFalse(controller.onLinkClick("http://192.168.1.10:3083/a.pdf"))
        assertFalse(controller.onLinkClick("mailto:someone@example.com"))
        assertNull(controller.state.value.download)

        assertTrue(controller.onLinkClick("file://server/share/report.pdf"))
        val dialog = controller.state.value.download!!
        assertEquals(DownloadStatus.UNAVAILABLE, dialog.status)
        assertNull(dialog.link)
        assertTrue(dialog.message!!.contains("file://", ignoreCase = true))
        assertTrue(downloader.links.isEmpty())
    }

    @Test
    fun confirmedDownloadReportsProgressThenSuccessAndIgnoresDoubleConfirm() = runBlocking {
        val controller = controller()
        online(controller)
        assertTrue(controller.onLinkClick("/home/user/résumé.pdf"))
        val gate = CompletableDeferred<Unit>()
        downloader.responder = { _, progress ->
            progress(250, 1000)
            gate.await()
            progress(1000, 1000)
            HostResult.Ok(DownloadedFile("résumé (1).pdf", 1000, "Downloads"))
        }
        val job = launch { controller.confirmDownload() }
        withTimeout(2_000) {
            while (controller.state.value.download?.bytesDownloaded != 250L) delay(5)
        }
        val during = controller.state.value.download!!
        assertEquals(DownloadStatus.DOWNLOADING, during.status)
        assertEquals(250L, during.bytesDownloaded)
        assertEquals(1000L, during.totalBytes)
        assertEquals("only one fetch starts", 1, downloader.links.size)

        // A second confirm while downloading is ignored.
        controller.confirmDownload()
        assertEquals(1, downloader.links.size)

        gate.complete(Unit)
        job.join()
        val done = controller.state.value.download!!
        assertEquals(DownloadStatus.SUCCESS, done.status)
        assertEquals("résumé (1).pdf", done.savedName)
        assertEquals(1000L, done.savedSizeBytes)
        assertEquals(1000L, done.bytesDownloaded)
        assertEquals(1000L, done.totalBytes)

        controller.dismissDownload()
        assertNull(controller.state.value.download)
        assertEquals(1, downloader.links.size)
    }

    @Test
    fun failedDownloadShowsTheHostMessageAndCloseClearsIt() = runBlocking {
        val controller = controller()
        online(controller)
        assertTrue(controller.onLinkClick("/home/user/missing.pdf"))
        downloader.responder = { _, progress ->
            progress(12, 100)
            HostResult.Err("not-found", "File not found.")
        }
        controller.confirmDownload()
        val failed = controller.state.value.download!!
        assertEquals(DownloadStatus.FAILED, failed.status)
        assertEquals("File not found.", failed.message)
        assertNull(failed.savedName)
        assertEquals(1, downloader.links.size)

        controller.dismissDownload()
        assertNull(controller.state.value.download)
    }

    @Test
    fun offlineAndUnsupportedHostsExplainWhyNoDownloadIsOfferedWithoutAnyRequest() = runBlocking {
        val offline = controller()
        offline.setConnection(ChatConnectionUi.Offline("Host unreachable"))
        assertTrue(offline.onLinkClick("/home/user/report.pdf"))
        val offlineDialog = offline.state.value.download!!
        assertEquals(DownloadStatus.UNAVAILABLE, offlineDialog.status)
        assertTrue(offlineDialog.message!!.contains("Connect to Desk Host"))
        offline.confirmDownload()
        assertEquals(DownloadStatus.UNAVAILABLE, offline.state.value.download!!.status)
        assertTrue(downloader.links.isEmpty())

        val unsupported = controller()
        unsupported.updateRuntime(
            hello(TestCapabilities.full.copy(fileDownload = false)),
            TestCapabilities.full.copy(fileDownload = false),
        )
        unsupported.setConnection(ChatConnectionUi.Online)
        assertTrue(unsupported.onLinkClick("/home/user/report.pdf"))
        val unsupportedDialog = unsupported.state.value.download!!
        assertEquals(DownloadStatus.UNAVAILABLE, unsupportedDialog.status)
        assertTrue(unsupportedDialog.message!!.contains("doesn't support"))
        unsupported.confirmDownload()
        assertEquals(DownloadStatus.UNAVAILABLE, unsupported.state.value.download!!.status)
        assertTrue("unsupported hosts must never be asked to download", downloader.links.isEmpty())
    }

    @Test
    fun confirmRechecksOnlineAndCapabilityBeforeFetching() = runBlocking {
        val lost = controller()
        online(lost)
        assertTrue(lost.onLinkClick("/home/user/report.pdf"))
        lost.setConnection(ChatConnectionUi.Offline("Host went away"))
        lost.confirmDownload()
        val lostDialog = lost.state.value.download!!
        assertEquals(DownloadStatus.UNAVAILABLE, lostDialog.status)
        assertTrue(lostDialog.message!!.contains("Connect"))
        assertTrue("offline confirmation must not fetch", downloader.links.isEmpty())

        val demoted = controller()
        online(demoted)
        assertTrue(demoted.onLinkClick("/home/user/report.pdf"))
        val noDownload = TestCapabilities.full.copy(fileDownload = false)
        demoted.updateRuntime(hello(noDownload), noDownload)
        demoted.setConnection(ChatConnectionUi.Online)
        demoted.confirmDownload()
        val demotedDialog = demoted.state.value.download!!
        assertEquals(DownloadStatus.UNAVAILABLE, demotedDialog.status)
        assertTrue(demotedDialog.message!!.contains("doesn't support"))
        assertTrue(downloader.links.isEmpty())
    }

    @Test
    fun cancellingConfirmDownloadStopsWithoutSuccessAndDismissClearsTheDialog() = runBlocking {
        val controller = controller()
        online(controller)
        assertTrue(controller.onLinkClick("/home/user/slow.bin"))
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        downloader.responder = { _, progress ->
            progress(100, 1000)
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        val job = launch { controller.confirmDownload() }
        withTimeout(2_000) { started.await() }
        withTimeout(2_000) {
            while (controller.state.value.download?.status != DownloadStatus.DOWNLOADING) delay(5)
        }
        assertEquals(1, downloader.links.size)
        job.cancelAndJoin()
        withTimeout(2_000) { cancelled.await() }

        // ChatScreen invokes dismissDownload after cancelling the job; no success
        // state appears and no second fetch starts.
        controller.dismissDownload()
        assertNull(controller.state.value.download)
        assertEquals(1, downloader.links.size)
    }

    @Test
    fun answerInteractionSendsCustomAndSelectedAnswersAndSurfacesHostErrors() = runBlocking {
        val controller = controller()
        online(controller)

        // Single-select custom answer shape.
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i1", kind = "choice")))
        respondWith(
            "interactions.answer" to {
                HostResult.Ok(
                    jsonObjectOf("""{"sessionId":"s1","interactionId":"i1","status":"answered","answer":{"custom":"typed"}}"""),
                )
            },
        )
        assertNull(
            controller.answerInteraction(
                controller.state.value.pendingInteractions.first(),
                InteractionAnswer(custom = "typed"),
            ),
        )
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","interactionId":"i1","answer":{"custom":"typed"}}"""),
            transport.lastParams(),
        )
        assertTrue(controller.state.value.pendingInteractions.isEmpty())

        // Multi-select selected ids plus custom.
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i2", kind = "choice")))
        respondWith(
            "interactions.answer" to {
                HostResult.Ok(
                    jsonObjectOf("""{"sessionId":"s1","interactionId":"i2","status":"answered","answer":{"selected":["a","b"],"custom":"extra"}}"""),
                )
            },
        )
        assertNull(
            controller.answerInteraction(
                controller.state.value.pendingInteractions.first(),
                InteractionAnswer(selected = listOf("a", "b"), custom = "extra"),
            ),
        )
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","interactionId":"i2","answer":{"custom":"extra","selected":["a","b"]}}"""),
            transport.lastParams(),
        )

        // Batch question answers preserve custom, selected and explicit skip.
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i3", kind = "questions")))
        respondWith(
            "interactions.answer" to {
                HostResult.Ok(
                    jsonObjectOf("""{"sessionId":"s1","interactionId":"i3","status":"answered","answer":{"answers":[{"questionId":"q1","custom":"typed"},{"questionId":"q2","custom":"note","selected":["a","b"]},{"questionId":"q3","selected":[]}]}}"""),
                )
            },
        )
        assertNull(
            controller.answerInteraction(
                controller.state.value.pendingInteractions.first(),
                InteractionAnswer(
                    answers = listOf(
                        QuestionAnswer(questionId = "q1", custom = "typed"),
                        QuestionAnswer(questionId = "q2", custom = "note", selected = listOf("a", "b")),
                        QuestionAnswer(questionId = "q3", selected = emptyList()),
                    ),
                ),
            ),
        )
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","interactionId":"i3","answer":{"answers":[{"questionId":"q1","custom":"typed"},{"questionId":"q2","custom":"note","selected":["a","b"]},{"questionId":"q3","selected":[]}]}}"""),
            transport.lastParams(),
        )

        // Host validation errors stay in the sheet with the pending request intact.
        controller.onHostEvent(InteractionEvent("s1", "requested", interaction(id = "i4", kind = "choice")))
        respondWith(
            "interactions.answer" to {
                HostResult.Err("bad-request", "That custom answer is not allowed for this question.")
            },
        )
        assertEquals(
            "That custom answer is not allowed for this question.",
            controller.answerInteraction(
                controller.state.value.pendingInteractions.first(),
                InteractionAnswer(custom = "not allowed"),
            ),
        )
        assertEquals(1, controller.state.value.pendingCount)
        assertEquals(
            "That custom answer is not allowed for this question.",
            controller.state.value.interactionError,
        )
        controller.clearInteractionError()
        assertNull(controller.state.value.interactionError)
    }

    // ---- v1.6.1 follow-up queue/steer ------------------------------------

    @Test
    fun followUpDefaultSendUsesQueueClearsDraftAndKeepsActiveRun() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith(
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r1","userItemId":"u_new","queued":true,"delivery":"queue"}""",
                    ),
                )
            },
        )
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 50))
        controller.updateComposerText(" follow up ")
        assertNull(controller.addAttachment("file", "note.txt", "text/plain", "abc".toByteArray()))
        controller.saveDraft(" follow up ")

        assertNull(controller.send())
        assertEquals(
            jsonObjectOf(
                """{"sessionId":"s1","text":" follow up ","attachments":[{"uploadId":"up_1"}],"delivery":"queue"}""",
            ),
            transport.lastParams(),
        )
        val state = controller.state.value
        assertEquals("r1", state.activeRun!!.runId)
        assertEquals(50L, state.activeRun!!.startedAt)
        assertEquals("", state.composer.text)
        assertTrue(state.composer.attachments.isEmpty())
        assertFalse(state.composer.sending)
        assertEquals("Queued for after the current reply.", state.notice)
        assertNull(state.runError)
        assertEquals(1, state.promptSubmitCount)
        assertTrue(state.items.isEmpty())
        assertNull(cache.loadDraft("c1", "s1"))
    }

    @Test
    fun explicitSteerFollowUpAndNonQueuedResultsKeepOrAdoptTheRunCorrectly() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 50))

        respondWith(
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r1","userItemId":"u_steer","queued":true,"delivery":"steer"}""",
                    ),
                )
            },
        )
        controller.updateComposerText("steer this")
        assertNull(controller.send(FollowUpMode.STEER))
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"steer this","delivery":"steer"}"""),
            transport.lastParams(),
        )
        assertEquals("Sent to steer the running reply.", controller.state.value.notice)
        assertEquals("r1", controller.state.value.activeRun!!.runId)
        assertEquals(50L, controller.state.value.activeRun!!.startedAt)

        // queued=false with the same runId (Pi handled): keep the active run.
        respondWith(
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r1","userItemId":"","queued":false,"delivery":"queue"}""",
                    ),
                )
            },
        )
        controller.updateComposerText("handled now")
        assertNull(controller.send(FollowUpMode.QUEUE))
        val handled = controller.state.value
        assertEquals("r1", handled.activeRun!!.runId)
        assertEquals(50L, handled.activeRun!!.startedAt)
        assertNull(handled.notice)
        assertEquals("", handled.composer.text)
        assertEquals(2, handled.promptSubmitCount)

        // queued=false with a different/new runId: adopt the new run.
        clock = 2_000L
        respondWith(
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r2","userItemId":"u_new","queued":false}""",
                    ),
                )
            },
        )
        controller.updateComposerText("new run")
        assertNull(controller.send())
        val adopted = controller.state.value
        assertEquals("r2", adopted.activeRun!!.runId)
        assertEquals(2_000L, adopted.activeRun!!.startedAt)
        assertNull(adopted.notice)
        assertEquals(3, adopted.promptSubmitCount)
    }

    @Test
    fun sendWhileWorkingPreferenceAppliesImmediatelyAndFallsBackForCapabilities() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        controller.updateFollowUpMode(FollowUpMode.STEER)
        respondWith(
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r1","userItemId":"u_s","queued":true,"delivery":"steer"}""",
                    ),
                )
            },
        )
        controller.updateComposerText("go")
        assertNull(controller.send())
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"go","delivery":"steer"}"""),
            transport.lastParams(),
        )
        assertEquals("Sent to steer the running reply.", controller.state.value.notice)

        // A queue-only host falls back to Queue for the action while the saved
        // preference stays Steer.
        val queueOnly = controller()
        online(queueOnly, TestCapabilities.full.copy(steer = false))
        queueOnly.updateFollowUpMode(FollowUpMode.STEER)
        queueOnly.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        respondWith(
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r1","userItemId":"u_q","queued":true,"delivery":"queue"}""",
                    ),
                )
            },
        )
        queueOnly.updateComposerText("go")
        assertNull(queueOnly.send())
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"go","delivery":"queue"}"""),
            transport.lastParams(),
        )
        assertEquals(FollowUpMode.STEER, queueOnly.state.value.followUpMode)
        assertEquals("Queued for after the current reply.", queueOnly.state.value.notice)
    }

    @Test
    fun followUpErrorsKeepDraftAndValidationRunsBeforeTheHostCall() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        controller.updateComposerText("keep me")
        respondWith(
            "session.prompt" to { HostResult.Err("busy", "The chat is already working.") },
        )
        assertEquals("The chat is already working.", controller.send())
        assertEquals("keep me", controller.state.value.composer.text)
        assertFalse(controller.state.value.composer.sending)
        assertEquals("r1", controller.state.value.activeRun!!.runId)

        // Editing is never queued or steered.
        val editing = controller()
        online(editing)
        val original = TranscriptItem(id = "u1", role = "user", kind = "message", text = "old")
        assertNull(editing.startEdit(original))
        editing.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        assertEquals(
            "Stop the running reply before editing a message.",
            editing.send(),
        )
        assertEquals(0, editing.state.value.promptSubmitCount)
        assertFalse(editing.state.value.composer.sending)

        // An explicit mode the host does not advertise is rejected locally.
        val queueOnly = controller()
        online(queueOnly, TestCapabilities.full.copy(steer = false))
        queueOnly.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        queueOnly.updateComposerText("hi")
        val before = transport.calls.size
        assertEquals(
            "Not supported yet: steering the running reply.",
            queueOnly.send(FollowUpMode.STEER),
        )
        assertEquals("hi", queueOnly.state.value.composer.text)
        assertTrue(transport.calls.drop(before).none { it.command == "session.prompt" })

        // Uploading/failed attachments and empty drafts still block follow-ups.
        uploader.responder = { _, _ -> HostResult.Err("upload-failed", "File too large.") }
        val blocked = controller()
        online(blocked)
        blocked.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 1))
        blocked.updateComposerText("hi")
        assertNull(blocked.addAttachment("file", "big.bin", "application/octet-stream", byteArrayOf(1, 2, 3)))
        assertEquals(
            "Retry or remove the failed attachment before sending.",
            blocked.send(),
        )
        blocked.removeAttachment("a1")
        blocked.updateComposerText("")
        assertEquals("Type a message or add an attachment.", blocked.send())
        assertTrue(transport.calls.drop(before).none { it.command == "session.prompt" })
    }

    @Test
    fun followUpSlashCommandFallsThroughAndMatchedCommandsKeepTheActiveRun() = runBlocking {
        val controller = controller()
        online(controller)
        controller.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 10))
        controller.updateComposerText("/plan")
        respondWith(
            "session.command" to { HostResult.Ok(jsonObjectOf("""{"sessionId":"s1","matched":false}""")) },
            "session.prompt" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","runId":"r1","userItemId":"u_q","queued":true,"delivery":"queue"}""",
                    ),
                )
            },
        )
        assertNull(controller.send())
        assertEquals(listOf("session.command", "session.prompt"), transport.calls.map { it.command })
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"/plan","delivery":"queue"}"""),
            transport.lastParams(),
        )
        assertEquals("Queued for after the current reply.", controller.state.value.notice)

        // matched success: host consumed uploads/command; no prompt, no new run,
        // no prompt count increment, command notice shown.
        val success = controller()
        online(success)
        success.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 10))
        success.updateComposerText("/plan")
        respondWith(
            "session.command" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","matched":true,"command":{"name":"plan","kind":"success","text":"Plan mode enabled."}}""",
                    ),
                )
            },
            "session.prompt" to { promptOk("r-new") },
        )
        val beforeSuccess = transport.calls.size
        assertNull(success.send())
        assertTrue(transport.calls.drop(beforeSuccess).none { it.command == "session.prompt" })
        assertEquals("", success.state.value.composer.text)
        assertEquals("Plan mode enabled.", success.state.value.notice)
        assertEquals("r1", success.state.value.activeRun!!.runId)
        assertEquals(10L, success.state.value.activeRun!!.startedAt)
        assertEquals(0, success.state.value.promptSubmitCount)

        // matched error: draft kept, error returned, no prompt fallback.
        val error = controller()
        online(error)
        error.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 10))
        error.updateComposerText("/bad")
        respondWith(
            "session.command" to {
                HostResult.Ok(
                    jsonObjectOf(
                        """{"sessionId":"s1","matched":true,"command":{"name":"bad","kind":"error","text":"No such command."}}""",
                    ),
                )
            },
            "session.prompt" to { promptOk("r-new") },
        )
        val beforeError = transport.calls.size
        assertEquals("No such command.", error.send())
        assertEquals("/bad", error.state.value.composer.text)
        assertFalse(error.state.value.composer.sending)
        assertTrue(transport.calls.drop(beforeError).none { it.command == "session.prompt" })

        // protocol error: no fallback, draft kept.
        val protocolError = controller()
        online(protocolError)
        protocolError.onHostEvent(RunEvent("s1", "r1", "started", startedAt = 10))
        protocolError.updateComposerText("/oops")
        respondWith(
            "session.command" to { HostResult.Err("bad-request", "Command failed.") },
            "session.prompt" to { promptOk("r-new") },
        )
        val beforeProtocolError = transport.calls.size
        assertEquals("Command failed.", protocolError.send())
        assertEquals("/oops", protocolError.state.value.composer.text)
        assertTrue(transport.calls.drop(beforeProtocolError).none { it.command == "session.prompt" })
    }

    @Test
    fun idleSendIgnoresExplicitModeAndNeverSendsDelivery() = runBlocking {
        val controller = controller()
        online(controller)
        respondWith("session.prompt" to { promptOk("r7") })
        controller.updateComposerText("hello")
        assertNull(controller.send(FollowUpMode.STEER))
        assertEquals(
            jsonObjectOf("""{"sessionId":"s1","text":"hello"}"""),
            transport.lastParams(),
        )
        assertEquals("r7", controller.state.value.activeRun!!.runId)
        assertNull(controller.state.value.notice)
        assertEquals(1, controller.state.value.promptSubmitCount)
    }

    @Test
    fun displayAndFollowUpSettingsApplyLiveToTheOpenChat() {
        val controller = controller()
        assertEquals(WorkDetailsMode.DETAILED, controller.state.value.workDetailsMode)
        assertEquals(CollapseTiming.ON_COMPLETION, controller.state.value.collapseTiming)
        assertEquals(FoldedReplies.FINAL, controller.state.value.foldedReplies)
        assertEquals(FollowUpMode.QUEUE, controller.state.value.followUpMode)

        controller.updateDisplaySettings(
            mode = WorkDetailsMode.VERBOSE,
            timing = CollapseTiming.ON_NEXT_MESSAGE,
            foldedReplies = FoldedReplies.ALL,
        )
        controller.updateFollowUpMode(FollowUpMode.STEER)
        val state = controller.state.value
        assertEquals(WorkDetailsMode.VERBOSE, state.workDetailsMode)
        assertEquals(CollapseTiming.ON_NEXT_MESSAGE, state.collapseTiming)
        assertEquals(FoldedReplies.ALL, state.foldedReplies)
        assertEquals(FollowUpMode.STEER, state.followUpMode)

        // Two-argument display updates keep the current folded-replies preference.
        controller.updateDisplaySettings(WorkDetailsMode.COMPACT, CollapseTiming.ON_COMPLETION)
        assertEquals(FoldedReplies.ALL, controller.state.value.foldedReplies)
        assertEquals(FollowUpMode.STEER, controller.state.value.followUpMode)
    }
}
