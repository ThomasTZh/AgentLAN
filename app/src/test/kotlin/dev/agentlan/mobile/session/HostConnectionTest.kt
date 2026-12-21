package dev.agentlan.mobile.session

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.AgentLanSocket
import dev.agentlan.mobile.net.DownloadFileInfo
import dev.agentlan.mobile.net.DownloadSink
import dev.agentlan.mobile.net.DownloadSinkFactory
import dev.agentlan.mobile.net.DownloadedFile
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.ReconnectBackoff
import dev.agentlan.mobile.proto.CatalogEvent
import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.ItemEvent
import dev.agentlan.mobile.support.FakeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class HostConnectionTest {

    private lateinit var host: FakeHost
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        host = FakeHost().start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        host.shutdown()
    }

    private fun saved(port: Int = host.server.port, name: String = "Desk DSH") = SavedConnection(
        id = "c1",
        name = name,
        host = "localhost",
        port = port,
        harness = "dsh",
        hostName = "Desk DSH",
        pinSaved = true,
    )

    private fun newConnection(
        name: String = "Desk DSH",
        pin: suspend () -> String? = { "123456" },
        port: Int = host.server.port,
        backoff: ReconnectBackoff = ReconnectBackoff(listOf(20L, 20L, 40L)),
    ): HostConnection = HostConnection(
        connection = saved(port = port, name = name),
        pinProvider = pin,
        http = AgentLanHttp(),
        scope = scope,
        backoff = backoff,
        wsClient = AgentLanSocket.defaultClient(),
    )

    private fun track(connection: HostConnection): CopyOnWriteArrayList<ConnectionPhase> {
        val phases = CopyOnWriteArrayList<ConnectionPhase>()
        scope.launch { connection.phase.collect { phases.add(it) } }
        return phases
    }

    private suspend fun awaitPhase(
        phases: List<ConnectionPhase>,
        timeoutMs: Long = 8_000,
        predicate: (ConnectionPhase) -> Boolean,
    ): ConnectionPhase = withTimeout(timeoutMs) {
        var found: ConnectionPhase? = null
        while (found == null) {
            found = phases.firstOrNull(predicate)
            if (found == null) delay(10)
        }
        found
    }

    private suspend fun awaitOnlineCount(phases: List<ConnectionPhase>, count: Int, timeoutMs: Long = 8_000) {
        withTimeout(timeoutMs) {
            while (phases.count { it is ConnectionPhase.Online } < count) delay(10)
        }
    }

    @Test
    fun connectsFetchesInfoLogsInAndReadsHello() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        val online = awaitPhase(phases) { it is ConnectionPhase.Online } as ConnectionPhase.Online
        assertEquals("dsh", online.hello.harness)
        assertEquals("Desk DSH", online.hello.name)
        assertTrue(online.hello.capabilities.rename)
        assertFalse(online.hello.capabilities.deliveryTicks)
        assertEquals(1, online.hello.models.size)
        assertEquals("Desk DSH", online.info.name)
        assertEquals(1, host.infoCount.get())
        assertEquals(1, host.loginCount.get())
        assertEquals(listOf("123456"), host.loginPins.toList())
        assertEquals(1, host.wsConnections.get())
        assertTrue(host.lastCookieHeader.get()!!.startsWith("agentlan_session=tok-"))
        assertTrue(connection.capabilities().rename)
        assertNotNull(connection.hello)
        assertNotNull(connection.info)

        val result = connection.commands.sessionsList()
        assertTrue(result is HostResult.Ok)
        assertTrue((result as HostResult.Ok).value.sessions.isEmpty())
        connection.stop()
    }

    @Test
    fun missingPinStopsInAuthProblemWithoutAnyLogin() = runBlocking {
        val connection = newConnection(pin = { null })
        val phases = track(connection)
        connection.start()
        val problem = awaitPhase(phases) { it is ConnectionPhase.AuthProblem } as ConnectionPhase.AuthProblem
        assertTrue(problem.message.contains("Enter the PIN"))
        assertEquals(0, host.loginCount.get())
        assertEquals(0, host.wsAttempts.get())
        delay(150)
        // Auth problems are not retried automatically.
        assertEquals(0, host.loginCount.get())
        connection.stop()
    }

    @Test
    fun wrongPinStopsUntilThePinIsUpdatedThenRetryOnline() = runBlocking {
        var pin: String? = "000000"
        val connection = newConnection(pin = { pin })
        val phases = track(connection)
        connection.start()
        val problem = awaitPhase(phases) { it is ConnectionPhase.AuthProblem } as ConnectionPhase.AuthProblem
        assertEquals(4, problem.remainingAttempts)
        assertTrue(problem.message.contains("not accepted"))
        assertEquals(1, host.loginCount.get())
        assertEquals(0, host.wsAttempts.get())
        delay(200)
        assertEquals("no automatic retry after a rejected PIN", 1, host.loginCount.get())

        pin = "123456"
        connection.retryNow()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        assertTrue(host.loginCount.get() >= 2)
        assertEquals("123456", host.loginPins.last())
        connection.stop()
    }

    @Test
    fun unknownHarnessIsIdentifiedAndNeverLoggedInto() = runBlocking {
        host.harness = "future"
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        val unsupported = awaitPhase(phases) { it is ConnectionPhase.Unsupported } as ConnectionPhase.Unsupported
        assertEquals("future", unsupported.harness)
        assertEquals("Desk DSH", unsupported.name)
        assertEquals(0, host.loginCount.get())
        assertEquals(0, host.wsAttempts.get())
        delay(150)
        assertEquals(0, host.loginCount.get())
        connection.stop()
    }

    @Test
    fun infoProtocolMismatchStopsAsIncompatible() = runBlocking {
        host.protocol = 2
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        val incompatible = awaitPhase(phases) { it is ConnectionPhase.Incompatible } as ConnectionPhase.Incompatible
        assertTrue(incompatible.message.startsWith("Not supported yet:"))
        assertTrue(incompatible.message.contains("protocol 2"))
        assertEquals(0, host.loginCount.get())
        assertEquals(0, host.wsAttempts.get())
        connection.stop()
    }

    @Test
    fun helloProtocolMismatchStopsTheConnection() = runBlocking {
        host.helloProtocol = 2
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        val incompatible = awaitPhase(phases) { it is ConnectionPhase.Incompatible } as ConnectionPhase.Incompatible
        assertTrue(incompatible.message.contains("protocol 2"))
        assertEquals(1, host.wsConnections.get())
        delay(200)
        assertEquals(1, host.wsConnections.get())
        connection.stop()
    }

    @Test
    fun reconnectsAfterTheHostClosesTheSocketAndRepeatsHello() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        assertEquals(1, host.helloCount.get())

        host.closeSocket(1001)
        awaitOnlineCount(phases, 2)
        assertTrue(host.helloCount.get() >= 2)
        assertTrue(host.infoCount.get() >= 2)
        assertTrue(host.wsConnections.get() >= 2)
        assertTrue(phases.any { it is ConnectionPhase.Offline })
        connection.stop()
    }

    @Test
    fun reloginsWithTheStoredPinWhenTheSessionCookieExpired() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        assertEquals(1, host.loginCount.get())
        val firstCookie = host.lastCookieHeader.get()

        host.invalidateTokens()
        host.closeSocket(1001)
        awaitOnlineCount(phases, 2)
        assertTrue(host.loginCount.get() >= 2)
        assertEquals("123456", host.loginPins.last())
        val cookie = host.lastCookieHeader.get()
        assertNotNull(cookie)
        assertFalse("a fresh session token is used after relogin", cookie == firstCookie)
        connection.stop()
    }

    @Test
    fun relaysHostEventsToCollectors() = runBlocking {
        val connection = newConnection()
        val received = LinkedBlockingQueue<HostEvent>()
        val collector = scope.launch { connection.events.collect { received.add(it) } }
        delay(100)
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }

        host.push(
            """{"type":"assistant","sessionId":"s1","itemId":"m1","delta":"Hel","done":false,"item":{"id":"m1","role":"assistant","kind":"message","text":"Hel","status":"streaming"}}""",
        )
        val event = received.poll(3, TimeUnit.SECONDS)
        assertNotNull(event)
        assertTrue(event is ItemEvent)
        val item = event as ItemEvent
        assertEquals("s1", item.sessionId)
        assertEquals("m1", item.itemId)
        assertEquals("Hel", item.delta)
        assertEquals("Hel", item.item!!.text)

        host.push(
            """{"type":"interaction","sessionId":"s1","action":"requested","interaction":{"id":"i1","kind":"confirm","options":[{"id":"yes","label":"Allow"},{"id":"no","label":"Deny"}],"status":"pending"}}""",
        )
        val interaction = received.poll(3, TimeUnit.SECONDS)
        assertTrue(interaction is dev.agentlan.mobile.proto.InteractionEvent)
        assertEquals("i1", (interaction as dev.agentlan.mobile.proto.InteractionEvent).interaction!!.id)

        collector.cancel()
        connection.stop()
    }

    @Test
    fun catalogEventReplacesHelloCatalogAndCapabilitiesWithoutReconnect() = runBlocking {
        val connection = newConnection()
        val received = LinkedBlockingQueue<HostEvent>()
        val collector = scope.launch { connection.events.collect { received.add(it) } }
        delay(100)
        val phases = track(connection)
        connection.start()
        val initial = awaitPhase(phases) { it is ConnectionPhase.Online } as ConnectionPhase.Online
        assertEquals(listOf("deepseek-flash"), initial.hello.models.map { it.id })
        val initialEpoch = connection.connectionEpoch

        host.push(
            """{"type":"catalog","models":[{"id":"nova-9b-preview","label":"Nova 9B Preview","provider":"lab","supportsVision":false,"supportsThinking":true,"thinking":[{"id":"eco","label":"Eco"},{"id":"turbo","label":"Turbo Max"}],"defaultThinking":"eco"},{"id":"quantum-1","label":"Quantum 1","supportsThinking":false,"thinking":[]}],"thinking":[{"id":"eco","label":"Eco"},{"id":"turbo","label":"Turbo Max"}],"defaultModel":"nova-9b-preview","defaultThinking":"turbo","capabilities":{"rename":false,"modelPicker":true,"thinkingPicker":true,"deliveryTicks":true}}""",
        )
        val event = received.poll(3, TimeUnit.SECONDS)
        assertTrue(event is CatalogEvent)
        val catalog = event as CatalogEvent
        assertEquals(listOf("nova-9b-preview", "quantum-1"), catalog.models.map { it.id })
        assertEquals(listOf("eco", "turbo"), catalog.models[0].thinking!!.map { it.id })
        assertEquals(listOf("Eco", "Turbo Max"), catalog.models[0].thinking!!.map { it.label })
        assertEquals(emptyList<dev.agentlan.mobile.proto.ThinkingOption>(), catalog.models[1].thinking)
        assertEquals(listOf("eco", "turbo"), catalog.thinking.map { it.id })
        assertEquals("nova-9b-preview", catalog.defaultModel)
        assertEquals("turbo", catalog.defaultThinking)
        assertTrue(catalog.capabilities.deliveryTicks)
        assertFalse(catalog.capabilities.rename)

        val refreshed = awaitPhase(phases) { phase ->
            phase is ConnectionPhase.Online && phase.hello.models.firstOrNull()?.id == "nova-9b-preview"
        } as ConnectionPhase.Online
        assertEquals(listOf("eco", "turbo"), refreshed.hello.models[0].thinking!!.map { it.id })
        assertEquals(listOf("eco", "turbo"), refreshed.hello.thinking.map { it.id })
        assertEquals("nova-9b-preview", refreshed.hello.defaultModel)
        assertEquals("turbo", refreshed.hello.defaultThinking)
        assertTrue(refreshed.hello.capabilities.deliveryTicks)
        assertFalse(refreshed.hello.capabilities.rename)
        assertFalse(refreshed.hello.capabilities.delete)
        assertEquals("catalog refresh must not look like a reconnect", initialEpoch, connection.connectionEpoch)
        assertTrue(connection.capabilities().deliveryTicks)
        assertFalse(connection.capabilities().rename)
        assertEquals("nova-9b-preview", connection.hello?.models?.firstOrNull()?.id)
        assertTrue(connection.info?.capabilities?.deliveryTicks == true)

        // A later catalog without optional defaults clears them and replaces capabilities.
        host.push(
            """{"type":"catalog","models":[{"id":"quantum-1","label":"Quantum 1","supportsThinking":false,"thinking":[]}],"thinking":[],"capabilities":{"modelPicker":true}}""",
        )
        val secondEvent = received.poll(3, TimeUnit.SECONDS)
        assertTrue(secondEvent is CatalogEvent)
        val second = awaitPhase(phases) { phase ->
            phase is ConnectionPhase.Online && phase.hello.models.firstOrNull()?.id == "quantum-1"
        } as ConnectionPhase.Online
        assertEquals(listOf("quantum-1"), second.hello.models.map { it.id })
        assertEquals(emptyList<dev.agentlan.mobile.proto.ThinkingOption>(), second.hello.thinking)
        assertNull(second.hello.defaultModel)
        assertNull(second.hello.defaultThinking)
        assertTrue(second.hello.capabilities.modelPicker)
        assertFalse(second.hello.capabilities.thinkingPicker)
        assertFalse(second.hello.capabilities.deliveryTicks)
        assertFalse(connection.capabilities().deliveryTicks)
        assertEquals(initialEpoch, connection.connectionEpoch)

        collector.cancel()
        connection.stop()
    }

    @Test
    fun uploadReloginsOnceAndRetriesAfter401() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }

        host.invalidateTokens()
        val progress = java.util.concurrent.CopyOnWriteArrayList<Float>()
        val result = connection.upload(
            sessionId = "s1",
            files = listOf(AgentLanHttp.UploadFile("note.txt", "text/plain", "hello".toByteArray())),
            onProgress = { progress.add(it) },
        )
        assertTrue(result is HostResult.Ok)
        assertTrue("upload progress should reach the caller", progress.isNotEmpty())
        assertEquals(1f, progress.last())
        val attachments = (result as HostResult.Ok).value
        assertEquals(1, attachments.size)
        assertEquals("up_1", attachments[0].id)
        assertEquals(2, host.uploadCount.get())
        assertTrue(host.loginCount.get() >= 2)
        connection.stop()
    }

    @Test
    fun commandsAreOfflineBeforeStartAndAfterStop() = runBlocking {
        val connection = newConnection(name = "Desk DSH")
        val before = connection.commands.sessionsList()
        assertTrue(before is HostResult.Err)
        assertEquals("offline", (before as HostResult.Err).code)
        assertTrue(before.message.contains("Desk DSH"))

        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        connection.stop()
        assertEquals(ConnectionPhase.Idle, connection.phase.value)
        val after = connection.commands.sessionsList()
        assertTrue(after is HostResult.Err)
        assertEquals("offline", (after as HostResult.Err).code)
    }

    @Test
    fun stopPreventsFurtherReconnects() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        connection.stop()
        val infoAfterStop = host.infoCount.get()
        delay(300)
        assertEquals(infoAfterStop, host.infoCount.get())
        assertEquals(ConnectionPhase.Idle, connection.phase.value)
    }

    @Test
    fun unreachableHostShowsOfflineWithoutClaimingEverOnline() = runBlocking {
        val dead = FakeHost().start()
        val port = dead.server.port
        dead.shutdown()
        val connection = newConnection(port = port, backoff = ReconnectBackoff(listOf(400L)))
        val phases = track(connection)
        connection.start()
        val offline = awaitPhase(phases) { it is ConnectionPhase.Offline } as ConnectionPhase.Offline
        assertTrue(offline.reason.isNotBlank())
        assertFalse(offline.everOnline)
        assertEquals(0, host.infoCount.get())
        connection.stop()
    }

    @Test
    fun downloadStreamsHostFileWithCookieEncodedQueryAndUnicodeName() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        host.downloadBody = ByteArray(70_000) { (it % 199).toByte() }
        host.downloadContentDisposition =
            "attachment; filename=\"resume final.pdf\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20final.pdf"
        val factory = RecordingSinkFactory()
        val progress = mutableListOf<Long>()

        val result = connection.download(
            hostPath = "/home/user/My Report — final.pdf",
            suggestedName = "report.pdf",
            sinkFactory = factory,
            onProgress = { read, total ->
                progress.add(read)
                assertEquals(host.downloadBody.size.toLong(), total)
            },
        )

        assertTrue(result.toString(), result is HostResult.Ok)
        val saved = (result as HostResult.Ok).value
        assertEquals("résumé final.pdf", saved.displayName)
        assertEquals(host.downloadBody.size.toLong(), saved.sizeBytes)
        assertEquals("Downloads", saved.location)
        assertEquals(1, host.downloadCount.get())
        assertEquals("/home/user/My Report — final.pdf", host.downloadPaths.single())
        assertTrue(host.downloadCookies.single().orEmpty().startsWith("agentlan_session=tok-"))
        val sink = factory.sinks.single()
        assertTrue(sink.committed)
        assertFalse(sink.aborted)
        assertEquals(host.downloadBody.toList(), sink.bytes.toByteArray().toList())
        assertTrue(progress.isNotEmpty())
        assertEquals(host.downloadBody.size.toLong(), progress.last())
        connection.stop()
    }

    @Test
    fun downloadReloginsOnceAndRetriesAfter401() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        host.invalidateTokens()
        val factory = RecordingSinkFactory()
        val result = connection.download(
            hostPath = "/home/user/report.txt",
            suggestedName = "report.txt",
            sinkFactory = factory,
        )
        assertTrue(result.toString(), result is HostResult.Ok)
        assertEquals(2, host.downloadCount.get())
        assertEquals(2, host.loginCount.get())
        assertEquals("only the successful response opens a sink", 1, factory.opened.size)
        assertTrue(factory.opened.single().filename.isNotBlank())
        assertTrue(factory.sinks.single().committed)
        connection.stop()
    }

    @Test
    fun downloadCapabilityOffReturnsNotSupportedWithoutAnyRequest() = runBlocking {
        host.fileDownloadEnabled = false
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        val factory = RecordingSinkFactory()
        val result = connection.download(
            hostPath = "/home/user/report.txt",
            suggestedName = "report.txt",
            sinkFactory = factory,
        )
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("not-supported", error.code)
        assertEquals("This host does not support file downloads.", error.message)
        assertEquals(0, host.downloadCount.get())
        assertTrue(factory.opened.isEmpty())
        connection.stop()
    }

    @Test
    fun downloadHostErrorSurfacesTheHostMessageAndOpensNoSink() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        host.downloadResponseCode = 404
        host.downloadErrorBody = """{"type":"error","code":"not-found","message":"File not found."}"""
        val factory = RecordingSinkFactory()
        val result = connection.download(
            hostPath = "/home/user/missing.txt",
            suggestedName = "missing.txt",
            sinkFactory = factory,
        )
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("not-found", error.code)
        assertEquals("File not found.", error.message)
        assertEquals(1, host.downloadCount.get())
        assertTrue(factory.opened.isEmpty())
        connection.stop()
    }

    @Test
    fun downloadSinkFailureIsReportedAsLocalSaveError() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        val factory = RecordingSinkFactory(failOpen = true)
        val result = connection.download(
            hostPath = "/home/user/report.txt",
            suggestedName = "report.txt",
            sinkFactory = factory,
        )
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("local", error.code)
        assertEquals("The file could not be saved to Downloads.", error.message)
        assertEquals(1, host.downloadCount.get())
        assertTrue(factory.sinks.isEmpty())
        connection.stop()
    }

    @Test
    fun downloadWithoutConnectionReportsOfflineWithoutAnyRequest() = runBlocking {
        val connection = newConnection()
        val factory = RecordingSinkFactory()
        val result = connection.download(
            hostPath = "/home/user/report.txt",
            suggestedName = "report.txt",
            sinkFactory = factory,
        )
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("offline", error.code)
        assertTrue(error.message.contains("Not connected"))
        assertTrue(factory.opened.isEmpty())
        assertEquals(0, host.downloadCount.get())
    }

    @Test
    fun failedUploadSurfacesTheHostError() = runBlocking {
        val connection = newConnection()
        val phases = track(connection)
        connection.start()
        awaitPhase(phases) { it is ConnectionPhase.Online }
        host.uploadResponseCode = 413
        val result = connection.upload(
            sessionId = "s1",
            files = listOf(AgentLanHttp.UploadFile("big.bin", "application/octet-stream", byteArrayOf(1, 2, 3))),
        )
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("upload-failed", error.code)
        assertEquals("Upload failed.", error.message)
        connection.stop()
    }

    @Test
    fun retryIfOfflineWakesAnOfflineBackoffButLeavesOnlineAlone() = runBlocking {
        // An invalid /info keeps the first cycle offline, and a huge backoff
        // means only an explicit wake-up can reconnect promptly.
        host.infoBodyOverride = "not-json"
        val connection = newConnection(backoff = ReconnectBackoff(listOf(60_000L)))
        val phases = track(connection)
        connection.start()
        val offline = awaitPhase(phases) { it is ConnectionPhase.Offline } as ConnectionPhase.Offline
        assertTrue(offline.reason.isNotBlank())
        val attemptsWhileOffline = host.infoCount.get()
        assertTrue(attemptsWhileOffline >= 1)

        host.infoBodyOverride = null
        connection.retryIfOffline()
        withTimeout(2_000) { awaitPhase(phases) { it is ConnectionPhase.Online } }
        assertTrue("retryIfOffline must not wait for the 60 s backoff", host.infoCount.get() > attemptsWhileOffline)

        val attemptsWhileOnline = host.infoCount.get()
        connection.retryIfOffline()
        delay(150)
        assertEquals("an online connection is left untouched", attemptsWhileOnline, host.infoCount.get())
        connection.stop()
    }
}

private class RecordingSinkFactory(private val failOpen: Boolean = false) : DownloadSinkFactory {
    val opened = CopyOnWriteArrayList<DownloadFileInfo>()
    val sinks = CopyOnWriteArrayList<RecordingSink>()

    override fun open(info: DownloadFileInfo): DownloadSink {
        opened.add(info)
        if (failOpen) throw IOException("no space")
        return RecordingSink(info.filename).also { sinks.add(it) }
    }
}

private class RecordingSink(private val name: String) : DownloadSink {
    val bytes = ByteArrayOutputStream()
    var aborted = false
    var committed = false

    override fun write(buffer: ByteArray, offset: Int, count: Int) {
        bytes.write(buffer, offset, count)
    }

    override fun commit(sizeBytes: Long): DownloadedFile {
        committed = true
        return DownloadedFile(displayName = name, sizeBytes = sizeBytes, location = "Downloads")
    }

    override fun abort() {
        aborted = true
    }
}
