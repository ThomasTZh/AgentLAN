package dev.agentlan.mobile.proto

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    private fun decodeCapabilities(json: String): Capabilities =
        ProtocolJson.decodeFromString(Capabilities.serializer(), json)

    @Test
    fun constantsMatchTheFrozenV1Contract() {
        assertEquals("1", Protocol.VERSION.toString())
        assertEquals("_agentlan._tcp.", Protocol.SERVICE_TYPE)
        assertEquals("agentlan_session", Protocol.COOKIE_NAME)
        assertEquals("/agentlan/v1/info", Protocol.INFO_PATH)
        assertEquals("/agentlan/v1/login", Protocol.LOGIN_PATH)
        assertEquals("/agentlan/v1/upload", Protocol.UPLOAD_PATH)
        assertEquals("/agentlan/v1/ws", Protocol.WS_PATH)
        assertEquals(setOf("dsh", "pi"), Protocol.SUPPORTED_HARNESSES)
        assertEquals(8, Protocol.ERROR_CODES.size)
        assertEquals(
            setOf("unauthorized", "not-supported", "not-found", "busy", "bad-request", "interaction-closed", "workspace-invalid", "upload-failed"),
            Protocol.ERROR_CODES,
        )
        assertEquals(16, Protocol.COMMANDS.size)
        assertEquals(16, Protocol.COMMANDS.toSet().size)
        assertEquals(18, Protocol.CAPABILITY_KEYS.size)
        assertEquals(18, Protocol.CAPABILITY_KEYS.toSet().size)
    }

    @Test
    fun harnessSupportIsCapabilityIndependent() {
        assertTrue(Protocol.isSupportedHarness("dsh"))
        assertTrue(Protocol.isSupportedHarness("pi"))
        assertFalse(Protocol.isSupportedHarness("future"))
        assertFalse(Protocol.isSupportedHarness(null))
        assertEquals("DSH", Protocol.harnessLabel("dsh"))
        assertEquals("Pi", Protocol.harnessLabel("pi"))
        assertEquals("future", Protocol.harnessLabel("future"))
        val message = Protocol.unsupportedHarnessMessage("future", "Lab Host")
        assertTrue(message.startsWith("Not supported yet:"))
        assertTrue(message.contains("future"))
        assertTrue(message.contains("Lab Host"))
        assertTrue(Protocol.protocolMismatchMessage(2).startsWith("Not supported yet:"))
        assertTrue(Protocol.protocolMismatchMessage(2).contains("protocol 2"))
    }

    @Test
    fun missingCapabilityKeysDefaultToFalseAndUnknownKeysAreIgnored() {
        val caps = decodeCapabilities("""{"pin":true,"archive":true,"futureCapability":true}""")
        assertTrue(caps.pin)
        assertTrue(caps.archive)
        assertFalse(caps.rename)
        assertFalse(caps.delete)
        assertFalse(caps.editMessage)
        assertFalse(caps.retryMessage)
        assertFalse(caps.deliveryTicks)
        assertFalse(caps.liveFollow)
    }

    @Test
    fun everyCapabilityKeyDecodesAsTrue() {
        val json = Protocol.CAPABILITY_KEYS.joinToString(prefix = "{", postfix = "}") { "\"$it\":true" }
        val caps = decodeCapabilities(json)
        assertTrue(caps.rename)
        assertTrue(caps.delete)
        assertTrue(caps.pin)
        assertTrue(caps.archive)
        assertTrue(caps.search)
        assertTrue(caps.create)
        assertTrue(caps.browse)
        assertTrue(caps.modelPicker)
        assertTrue(caps.thinkingPicker)
        assertTrue(caps.images)
        assertTrue(caps.files)
        assertTrue(caps.editMessage)
        assertTrue(caps.retryMessage)
        assertTrue(caps.stop)
        assertTrue(caps.interactions)
        assertTrue(caps.alerts)
        assertTrue(caps.deliveryTicks)
        assertTrue(caps.liveFollow)
    }

    @Test
    fun parsesHostInfoAndIgnoresUnknownFields() {
        val json = """
            {
              "protocol": 1,
              "harness": "dsh",
              "name": "Desk DSH",
              "version": "0.1.0",
              "capabilities": { "rename": true, "pin": true, "archive": true, "deliveryTicks": false },
              "auth": { "cookie": "agentlan_session", "pinLength": 6 },
              "endpoints": {
                "info": "/agentlan/v1/info", "login": "/agentlan/v1/login",
                "logout": "/agentlan/v1/logout", "upload": "/agentlan/v1/upload", "ws": "/agentlan/v1/ws"
              },
              "upload": { "maxFileBytes": 26214400, "maxFiles": 4 },
              "addedInMinorVersion": { "x": 1 }
            }
        """.trimIndent()
        val info = ProtocolJson.decodeFromString(HostInfo.serializer(), json)
        assertEquals(1, info.protocol)
        assertEquals("dsh", info.harness)
        assertEquals("Desk DSH", info.name)
        assertEquals("0.1.0", info.version)
        assertTrue(info.capabilities.rename)
        assertFalse(info.capabilities.deliveryTicks)
        assertEquals("agentlan_session", info.auth.cookie)
        assertEquals(6, info.auth.pinLength)
        assertEquals("/agentlan/v1/ws", info.endpoints.ws)
        assertEquals(26_214_400L, info.upload.maxFileBytes)
        assertEquals(4, info.upload.maxFiles)
    }

    @Test
    fun hostInfoDefaultsAreSafeWhenFieldsAreMissing() {
        val info = ProtocolJson.decodeFromString(HostInfo.serializer(), "{}")
        assertEquals(0, info.protocol)
        assertEquals("", info.harness)
        assertEquals(Protocol.INFO_PATH, info.endpoints.info)
        assertEquals(Protocol.WS_PATH, info.endpoints.ws)
        assertEquals(Protocol.COOKIE_NAME, info.auth.cookie)
        assertFalse(info.capabilities.alerts)
    }

    @Test
    fun parsesHelloAsFirstServerMessage() {
        val message = ProtocolMessages.parseRecord(
            """
            {"type":"hello","protocol":1,"harness":"pi","name":"Desk Pi","version":"0.1.0","serverTime":1800000000000,
             "capabilities":{"rename":true,"delete":true,"pin":false,"archive":false,"deliveryTicks":true,"liveFollow":true},
             "models":[{"id":"llama","label":"Llama","provider":"local","supportsVision":true,"supportsThinking":true}],
             "thinking":[{"id":"low","label":"Low"},{"id":"high","label":"High"}],
             "defaultModel":"llama","defaultThinking":"low","extra":"ignored"}
            """.trimIndent(),
        )
        assertTrue(message is ServerMessage.Hello)
        val hello = (message as ServerMessage.Hello).hello
        assertEquals(1, hello.protocol)
        assertEquals("pi", hello.harness)
        assertEquals("Desk Pi", hello.name)
        assertTrue(hello.capabilities.deliveryTicks)
        assertFalse(hello.capabilities.pin)
        assertEquals(1, hello.models.size)
        assertEquals("llama", hello.models[0].id)
        assertTrue(hello.models[0].supportsVision)
        assertEquals(true, hello.models[0].supportsThinking)
        // Legacy host without per-model fields: absent stays null for the fallback.
        assertEquals(null, hello.models[0].thinking)
        assertEquals(null, hello.models[0].defaultThinking)
        assertEquals(2, hello.thinking.size)
        assertEquals("low", hello.defaultThinking)
    }

    @Test
    fun parsesModelSpecificThinkingCatalogsAndPreservesAbsentVersusEmpty() {
        val message = ProtocolMessages.parseRecord(
            """
            {"type":"hello","protocol":1,"harness":"dsh","name":"Desk DSH","version":"1.1.0",
             "capabilities":{"modelPicker":true,"thinkingPicker":true},
             "models":[
               {"id":"flash","label":"DeepSeek Flash","provider":"deepseek","supportsVision":false,"supportsThinking":true,
                "thinking":[{"id":"low","label":"Low"},{"id":"high","label":"High"}],"defaultThinking":"low"},
               {"id":"chat","label":"DeepSeek Chat","provider":"deepseek","supportsVision":false,"supportsThinking":false,"thinking":[]},
               {"id":"legacy","label":"Legacy","supportsThinking":true},
               {"id":"plain","label":"Plain","supportsThinking":false}
             ],
             "thinking":[{"id":"low","label":"Low"},{"id":"high","label":"High"}],
             "defaultModel":"flash","defaultThinking":"low"}
            """.trimIndent(),
        )
        assertTrue(message is ServerMessage.Hello)
        val hello = (message as ServerMessage.Hello).hello
        assertEquals(4, hello.models.size)

        val flash = hello.models[0]
        assertEquals(true, flash.supportsThinking)
        assertEquals(listOf("low", "high"), flash.thinking?.map { it.id })
        assertEquals("Low", flash.thinking?.first()?.label)
        assertEquals("low", flash.defaultThinking)

        val chat = hello.models[1]
        assertEquals(false, chat.supportsThinking)
        assertEquals(emptyList<ThinkingOption>(), chat.thinking)
        assertEquals(null, chat.defaultThinking)

        // Missing per-model thinking stays null (legacy fallback), distinct from explicit [].
        val legacy = hello.models[2]
        assertEquals(true, legacy.supportsThinking)
        assertEquals(null, legacy.thinking)
        assertEquals(null, legacy.defaultThinking)

        val plain = hello.models[3]
        assertEquals(false, plain.supportsThinking)
        assertEquals(null, plain.thinking)

        // Top-level union/defaults remain for old clients.
        assertEquals(2, hello.thinking.size)
        assertEquals("flash", hello.defaultModel)
        assertEquals("low", hello.defaultThinking)
    }

    @Test
    fun parsesConnectionWideCatalogReplacementAndPreservesHostOrder() {
        val message = ProtocolMessages.parseRecord(
            """
            {"type":"catalog",
             "models":[
               {"id":"nova-9b-preview","label":"Nova 9B Preview","provider":"lab","supportsVision":false,"supportsThinking":true,
                "thinking":[{"id":"eco","label":"Eco"},{"id":"balanced","label":"Balanced"},{"id":"turbo","label":"Turbo Max"}],
                "defaultThinking":"balanced"},
               {"id":"quantum-1","label":"Quantum 1","supportsThinking":false,"thinking":[]}
             ],
             "thinking":[{"id":"eco","label":"Eco"},{"id":"turbo","label":"Turbo Max"}],
             "defaultModel":"nova-9b-preview","defaultThinking":"eco",
             "capabilities":{"modelPicker":true,"thinkingPicker":true,"deliveryTicks":true},
             "sessionId":"ignored","unknownField":1}
            """.trimIndent(),
        )
        assertTrue(message is ServerMessage.Event)
        val event = (message as ServerMessage.Event).event
        assertTrue(event is CatalogEvent)
        val catalog = event as CatalogEvent
        // A catalog is connection-wide: no session id or summary even if echoed.
        assertNull(catalog.sessionId)
        assertNull(catalog.session)
        assertEquals(listOf("nova-9b-preview", "quantum-1"), catalog.models.map { it.id })
        assertEquals(
            listOf("eco", "balanced", "turbo"),
            catalog.models[0].thinking!!.map { it.id },
        )
        assertEquals(
            listOf("Eco", "Balanced", "Turbo Max"),
            catalog.models[0].thinking!!.map { it.label },
        )
        assertEquals("balanced", catalog.models[0].defaultThinking)
        assertEquals(emptyList<ThinkingOption>(), catalog.models[1].thinking)
        assertEquals(listOf("eco", "turbo"), catalog.thinking.map { it.id })
        assertEquals("nova-9b-preview", catalog.defaultModel)
        assertEquals("eco", catalog.defaultThinking)
        assertTrue(catalog.capabilities.modelPicker)
        assertTrue(catalog.capabilities.thinkingPicker)
        assertTrue(catalog.capabilities.deliveryTicks)
        assertFalse(catalog.capabilities.rename)
        assertFalse(catalog.capabilities.pin)
    }

    @Test
    fun catalogOmittedDefaultsAreNullAndReplaceHelloFields() {
        val event = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """{"type":"catalog","models":[{"id":"plain","label":"Plain","thinking":[]}],"thinking":[],"capabilities":{"modelPicker":true}}""",
            ),
        ) as CatalogEvent
        assertNull(event.defaultModel)
        assertNull(event.defaultThinking)
        assertEquals(emptyList<ThinkingOption>(), event.thinking)
        assertEquals(listOf("plain"), event.models.map { it.id })
        // Missing capability keys are false: a catalog is a full replacement.
        assertTrue(event.capabilities.modelPicker)
        assertFalse(event.capabilities.thinkingPicker)
        assertFalse(event.capabilities.deliveryTicks)

        val hello = HelloMessage(
            protocol = 1,
            harness = "dsh",
            name = "Desk DSH",
            capabilities = Capabilities(modelPicker = true, thinkingPicker = true),
            models = listOf(ModelOption(id = "old", thinking = listOf(ThinkingOption("low", "Low")))),
            thinking = listOf(ThinkingOption("low", "Low")),
            defaultModel = "old",
            defaultThinking = "low",
        )
        val updated = hello.withCatalog(event)
        assertEquals(listOf("plain"), updated.models.map { it.id })
        assertEquals(emptyList<ThinkingOption>(), updated.thinking)
        assertNull(updated.defaultModel)
        assertNull(updated.defaultThinking)
        assertTrue(updated.capabilities.modelPicker)
        assertFalse(updated.capabilities.thinkingPicker)
        // Other hello identity fields stay untouched.
        assertEquals("dsh", updated.harness)
        assertEquals("Desk DSH", updated.name)
        assertEquals(1, updated.protocol)
    }

    @Test
    fun parsesResultAndCorrelatedErrorEnvelopes() {
        val result = ProtocolMessages.parseRecord("""{"type":"result","id":"c17","data":{"sessions":[]}}""")
        assertTrue(result is ServerMessage.Result)
        assertEquals("c17", (result as ServerMessage.Result).id)
        assertEquals(0, result.data.arr("sessions")!!.size)

        val error = ProtocolMessages.parseRecord(
            """{"type":"error","id":"c18","code":"busy","message":"The chat is already working.","data":{"sessionId":"s1"}}""",
        )
        assertTrue(error is ServerMessage.CommandError)
        val commandError = error as ServerMessage.CommandError
        assertEquals("c18", commandError.id)
        assertEquals("busy", commandError.code)
        assertEquals("The chat is already working.", commandError.message)
        assertEquals("s1", commandError.data!!.str("sessionId"))

        val malformed = ProtocolMessages.parseRecord("""{"type":"result","data":{}}""")
        assertNull(malformed)
    }

    @Test
    fun connectionScopedErrorWithoutIdIsAnEvent() {
        val message = ProtocolMessages.parseRecord(
            """{"type":"error","code":"bad-request","message":"Malformed JSON.","scope":"connection"}""",
        )
        assertTrue(message is ServerMessage.Event)
        val event = (message as ServerMessage.Event).event
        assertTrue(event is ErrorEvent)
        val error = event as ErrorEvent
        assertEquals("bad-request", error.code)
        assertEquals("Malformed JSON.", error.message)
        assertEquals("connection", error.scope)
        assertNull(error.sessionId)
    }

    @Test
    fun parsesSessionAndTranscriptEvents() {
        val updated = ProtocolMessages.parseRecord(
            """
            {"type":"session","action":"updated","sessionId":"s1",
             "session":{"id":"s1","title":"Fix login","workspaceId":"/home/me/site","workspaceName":"site",
                        "createdAt":1,"updatedAt":2,"pinned":true,"archived":false,"running":true,
                        "pendingInteractions":2,"preview":"Last text","model":"m","thinking":"low"}}
            """.trimIndent(),
        )
        val sessionEvent = (updated as ServerMessage.Event).event as SessionEvent
        assertEquals("updated", sessionEvent.action)
        assertEquals("s1", sessionEvent.sessionId)
        assertEquals("Fix login", sessionEvent.summary!!.title)
        assertTrue(sessionEvent.summary!!.pinned)
        assertEquals(2, sessionEvent.summary!!.pendingInteractions)

        val deleted = ProtocolMessages.parseEvent(ProtocolMessages.jsonObject("""{"type":"session","action":"deleted","sessionId":"s1"}"""))
        assertEquals("deleted", (deleted as SessionEvent).action)
        assertNull(deleted.summary)

        val transcript = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """{"type":"transcript","sessionId":"s1","items":[{"id":"m1","role":"user","kind":"message","text":"Hi","createdAt":1,"badItem":true},{"id":"m2","role":"assistant","kind":"message","text":"Yo"}]}""",
            ),
        ) as TranscriptEvent
        assertEquals("s1", transcript.sessionId)
        assertEquals(listOf("m1", "m2"), transcript.items.map { it.id })
        assertEquals("Yo", transcript.items[1].text)
    }

    @Test
    fun parsesStreamingItemEventsWithToolAndDelta() {
        val message = ProtocolMessages.parseRecord(
            """
            {"type":"tool","sessionId":"s1","itemId":"m3","runId":"r1","done":false,"delta":"out",
             "item":{"id":"m3","role":"assistant","kind":"tool","text":"output so far","status":"streaming",
                     "tool":{"callId":"call_1","name":"bash","input":{"cmd":"ls"},"output":"file.txt","status":"running"}}}
            """.trimIndent(),
        )
        val event = (message as ServerMessage.Event).event as ItemEvent
        assertEquals("tool", event.type)
        assertEquals("s1", event.sessionId)
        assertEquals("m3", event.itemId)
        assertEquals("r1", event.runId)
        assertEquals("out", event.delta)
        assertFalse(event.done)
        assertEquals("streaming", event.item!!.status)
        assertEquals("bash", event.item!!.tool!!.name)
        assertEquals("ls", event.item!!.tool!!.input!!.let { (it as JsonObject).str("cmd") })
        assertEquals("output so far", event.item!!.text)

        val assistant = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """{"type":"assistant","sessionId":"s1","itemId":"m4","delta":"","done":true,"item":{"id":"m4","role":"assistant","kind":"message","text":"final","status":"complete"}}""",
            ),
        ) as ItemEvent
        assertTrue(assistant.done)
        assertEquals("assistant", assistant.type)
        assertEquals("final", assistant.item!!.text)
    }

    @Test
    fun parsesRunDeliveryAndInteractionEvents() {
        val run = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject("""{"type":"run","sessionId":"s1","runId":"r2","status":"error","error":{"code":"bad-request","message":"Provider failed."}}"""),
        ) as RunEvent
        assertTrue(run.isTerminal)
        assertEquals("bad-request", run.error!!.code)
        assertEquals("Provider failed.", run.error!!.message)

        val started = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject("""{"type":"run","sessionId":"s1","runId":"r1","status":"started","startedAt":1800000000000}"""),
        ) as RunEvent
        assertFalse(started.isTerminal)
        assertEquals(1800000000000L, started.startedAt)

        val delivery = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject("""{"type":"delivery","sessionId":"s1","itemId":"u1","runId":"r1","phase":"read","at":1800000002500}"""),
        ) as DeliveryEvent
        assertEquals("read", delivery.phase)
        assertEquals(1800000002500L, delivery.at)
        assertEquals("u1", delivery.itemId)

        val interaction = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """
                {"type":"interaction","sessionId":"s1","action":"requested","interaction":{
                  "id":"i7","kind":"confirm","title":"Run command","prompt":"Allow bash?",
                  "options":[{"id":"yes","label":"Allow"},{"id":"no","label":"Deny"}],
                  "createdAt":1,"expiresAt":2,"status":"pending"}}
                """.trimIndent(),
            ),
        ) as InteractionEvent
        assertEquals("requested", interaction.action)
        assertEquals("i7", interaction.interaction!!.id)
        assertEquals("confirm", interaction.interaction!!.kind)
        assertEquals(2, interaction.interaction!!.options!!.size)
        assertEquals("Allow", interaction.interaction!!.options!![0].label)

        val resolved = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """{"type":"interaction","sessionId":"s1","action":"resolved","interaction":{"id":"i7","kind":"confirm","status":"answered","resolution":{"status":"answered","answer":{"optionId":"yes"},"answeredAt":3,"answeredBy":"phone"}}}""",
            ),
        ) as InteractionEvent
        val resolution = resolved.interaction!!.resolution!!
        assertEquals("answered", resolution.status)
        assertEquals("yes", resolution.answer!!.optionId)
        assertEquals("phone", resolution.answeredBy)
    }

    @Test
    fun parsesQuestionBatchInteractionsAndEditorDefaults() {
        val interaction = ProtocolJson.decodeFromString(
            Interaction.serializer(),
            """
            {"id":"i9","kind":"questions","questions":[
              {"id":"q1","prompt":"Pick one","kind":"choice","options":[{"id":"a","label":"A"},{"id":"b","label":"B"}]},
              {"id":"q2","prompt":"Notes","kind":"editor","required":false,"defaultValue":"start","allowEmpty":true}
            ],"status":"pending"}
            """.trimIndent(),
        )
        assertEquals(2, interaction.questions!!.size)
        assertTrue(interaction.questions!![0].required)
        assertFalse(interaction.questions!![1].required)
        assertEquals("start", interaction.questions!![1].defaultValue)
        assertTrue(interaction.questions!![1].allowEmpty!!)
    }

    @Test
    fun alertCopiesCarrySessionSummaryAndSessionId() {
        val event = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """
                {"type":"run","sessionId":"s1","runId":"r1","status":"finished","endedAt":9,
                 "session":{"id":"s1","title":"Fix login","workspaceName":"site","createdAt":1,"updatedAt":2}}
                """.trimIndent(),
            ),
        ) as RunEvent
        assertEquals("Fix login", event.session!!.title)
        assertEquals("site", event.session!!.workspaceName)

        val unsolicited = ProtocolMessages.parseEvent(
            ProtocolMessages.jsonObject(
                """{"type":"error","code":"upload-failed","message":"Disk full.","scope":"session","sessionId":"s1","session":{"id":"s1","title":"Fix login","createdAt":1,"updatedAt":2}}""",
            ),
        ) as ErrorEvent
        assertEquals("upload-failed", unsolicited.code)
        assertEquals("session", unsolicited.scope)
        assertEquals("s1", unsolicited.sessionId)
        assertEquals("Fix login", unsolicited.session!!.title)
    }

    @Test
    fun parsesTranscriptItemWithAttachmentsAndDelivery() {
        val item = ProtocolJson.decodeFromString(
            TranscriptItem.serializer(),
            """
            {"id":"u1","role":"user","kind":"message","text":"see file","createdAt":10,"updatedAt":11,
             "attachments":[{"id":"up_1","name":"photo.jpg","mime":"image/jpeg","size":123,"kind":"image","sha256":"abc","workspacePath":".agentlan/uploads/s1/x"}],
             "delivery":{"sentAt":10,"readAt":12},"editOf":"m0","retryOf":null,"meta":{"client":"android"}}
            """.trimIndent(),
        )
        assertEquals("u1", item.id)
        assertEquals("user", item.role)
        assertEquals(1, item.attachments.size)
        assertEquals("image", item.attachments[0].kind)
        assertEquals("photo.jpg", item.attachments[0].name)
        assertEquals(12L, item.delivery!!.readAt)
        assertEquals("m0", item.editOf)
        assertNull(item.retryOf)
        assertEquals("android", item.meta!!.str("client"))
        assertNull(item.tool)
    }

    @Test
    fun parsesOptionalTurnTimingOnUserItems() {
        val finished = ProtocolJson.decodeFromString(
            TranscriptItem.serializer(),
            """{"id":"u1","role":"user","kind":"message","text":"Hi","createdAt":10,"turn":{"startedAt":100,"endedAt":150,"status":"finished","extra":1}}""",
        )
        assertEquals(100L, finished.turn?.startedAt)
        assertEquals(150L, finished.turn?.endedAt)
        assertEquals("finished", finished.turn?.status)

        val running = ProtocolJson.decodeFromString(
            TranscriptItem.serializer(),
            """{"id":"u2","role":"user","kind":"message","text":"Now","createdAt":11,"turn":{"startedAt":200,"status":"running"}}""",
        )
        assertEquals(200L, running.turn?.startedAt)
        assertNull(running.turn?.endedAt)
        assertEquals("running", running.turn?.status)

        // Missing turn stays null; a turn without endedAt/status defaults safely.
        val legacy = ProtocolJson.decodeFromString(
            TranscriptItem.serializer(),
            """{"id":"u3","role":"user","kind":"message","text":"Old","createdAt":12}""",
        )
        assertNull(legacy.turn)
        val minimal = ProtocolJson.decodeFromString(
            TranscriptItem.serializer(),
            """{"id":"u4","role":"user","kind":"message","text":"Partial","createdAt":13,"turn":{"startedAt":300}}""",
        )
        assertEquals(300L, minimal.turn?.startedAt)
        assertNull(minimal.turn?.endedAt)
        assertEquals("running", minimal.turn?.status)

        // The optional block survives transcript serialization (offline cache/reconnect).
        val encoded = ProtocolJson.encodeToString(TranscriptItem.serializer(), finished)
        assertTrue(encoded.contains("\"turn\""))
        val decoded = ProtocolJson.decodeFromString(TranscriptItem.serializer(), encoded)
        assertEquals(finished.turn, decoded.turn)
    }

    @Test
    fun jsonLinesSplitMultiLineFramesAndBlankLines() {
        val lines = ProtocolMessages.splitLines("{\"a\":1}\n{\"b\":2}\r\n\n   \n{\"c\":3}")
        assertEquals(3, lines.size)
        assertEquals("{\"a\":1}", lines[0])
        assertEquals("{\"b\":2}", lines[1])
        assertEquals("{\"c\":3}", lines[2])
        assertTrue(ProtocolMessages.splitLines("").isEmpty())
    }

    @Test
    fun unknownTypesAreIgnoredWhileMalformedLinesAreReported() {
        assertTrue(ProtocolMessages.parseLine("not json") is ParsedLine.Malformed)
        assertTrue(ProtocolMessages.parseLine("[1,2,3]") is ParsedLine.Malformed)
        assertTrue(ProtocolMessages.parseLine("\"text\"") is ParsedLine.Malformed)
        assertTrue(ProtocolMessages.parseLine("""{"type":"future-event","sessionId":"s1"}""") is ParsedLine.Ignored)
        assertTrue(ProtocolMessages.parseLine("""{"type":"hello","protocol":1}""") is ParsedLine.Message)
    }

    @Test
    fun interactionAnswerSerializationOmitsUnusedFields() {
        val option = ProtocolJson.encodeToString(InteractionAnswer.serializer(), InteractionAnswer(optionId = "yes"))
        assertEquals("""{"optionId":"yes"}""", option)
        val text = ProtocolJson.encodeToString(InteractionAnswer.serializer(), InteractionAnswer(text = "free form"))
        assertEquals("""{"text":"free form"}""", text)
        val batch = ProtocolJson.encodeToString(
            InteractionAnswer.serializer(),
            InteractionAnswer(
                answers = listOf(
                    QuestionAnswer(questionId = "q1", optionId = "yes"),
                    QuestionAnswer(questionId = "q2", text = "note"),
                ),
            ),
        )
        assertEquals("""{"answers":[{"questionId":"q1","optionId":"yes"},{"questionId":"q2","text":"note"}]}""", batch)
    }

    @Test
    fun sessionSummaryDefaultsAndNullOptionalFields() {
        val summary = ProtocolJson.decodeFromString(
            SessionSummary.serializer(),
            """{"id":"s1","title":"","workspaceId":null,"createdAt":1,"updatedAt":2,"unknown":true}""",
        )
        assertEquals("s1", summary.id)
        assertEquals("", summary.title)
        assertNull(summary.workspaceId)
        assertFalse(summary.pinned)
        assertFalse(summary.archived)
        assertFalse(summary.running)
        assertEquals(0, summary.pendingInteractions)
        assertNull(summary.preview)
        assertNotNull(summary)
    }
}
