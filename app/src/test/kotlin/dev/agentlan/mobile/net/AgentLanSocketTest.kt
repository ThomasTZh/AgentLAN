package dev.agentlan.mobile.net

import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.ItemEvent
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.arr
import dev.agentlan.mobile.proto.obj
import dev.agentlan.mobile.proto.str
import dev.agentlan.mobile.support.FakeHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AgentLanSocketTest {

    private lateinit var server: MockWebServer
    private val events = CopyOnWriteArrayList<HostEvent>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun baseUrl(): String = "http://localhost:${server.port}"

    private fun hello(protocol: Int = 1, harness: String = "dsh"): String =
        """{"type":"hello","protocol":$protocol,"harness":"$harness","name":"Desk DSH","version":"0.1.0","serverTime":1800000000000,"capabilities":{"rename":true,"deliveryTicks":false},"models":[{"id":"m1","label":"Model 1"}],"thinking":[{"id":"low","label":"Low"}],"defaultModel":"m1","defaultThinking":"low"}"""

    private fun upgrade(
        socketRef: AtomicReference<WebSocket?> = AtomicReference(),
        onOpen: (WebSocket) -> Unit = {},
        onMessage: (WebSocket, String) -> Unit = { _, _ -> },
    ): MockResponse = MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socketRef.set(webSocket)
            onOpen(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            onMessage(webSocket, text)
        }
    })

    private fun socket(): AgentLanSocket = AgentLanSocket(AgentLanSocket.defaultClient()) { event -> events.add(event) }

    @Test
    fun connectsWithCookieHeaderAndHelloFirst() = runBlocking {
        server.enqueue(upgrade(onOpen = { it.send(hello()) }))
        val socket = socket()
        val handshake = socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc123")
        assertTrue(handshake is AgentLanSocket.Handshake.Hello)
        val hello = (handshake as AgentLanSocket.Handshake.Hello).hello
        assertEquals(1, hello.protocol)
        assertEquals("dsh", hello.harness)
        assertTrue(hello.capabilities.rename)
        assertFalse(hello.capabilities.deliveryTicks)
        assertEquals("m1", hello.models[0].id)
        assertTrue(socket.isOpen)

        val request = server.takeRequest()
        assertEquals("/agentlan/v1/ws", request.path)
        assertEquals("agentlan_session=abc123", request.getHeader("Cookie"))
        assertNull("no credentials in URLs", request.requestUrl?.query)
        socket.close()
        assertFalse(socket.isOpen)
    }

    @Test
    fun rejectsUnauthorizedUpgradeWithoutOpening() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"type":"error","code":"unauthorized","message":"Missing session."}"""),
        )
        val handshake = socket().connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=stale")
        assertTrue(handshake is AgentLanSocket.Handshake.Failure)
        val failure = handshake as AgentLanSocket.Handshake.Failure
        assertTrue(failure.unauthorized)
        assertEquals(401, failure.httpCode)
        assertEquals("The host rejected the session cookie.", failure.message)
    }

    @Test
    fun requiresHelloAsTheFirstMessage() = runBlocking {
        server.enqueue(upgrade(onOpen = { it.send("""{"type":"result","id":"c1","data":{}}""") }))
        val handshake = socket().connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        assertTrue(handshake is AgentLanSocket.Handshake.Failure)
        assertTrue((handshake as AgentLanSocket.Handshake.Failure).message.contains("hello"))
    }

    @Test
    fun protocolMismatchIsReportedAsNotSupportedYet() = runBlocking {
        server.enqueue(upgrade(onOpen = { it.send(hello(protocol = 2)) }))
        val handshake = socket().connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        val failure = handshake as AgentLanSocket.Handshake.Failure
        assertTrue(failure.message.startsWith("Not supported yet:"))
        assertTrue(failure.message.contains("protocol 2"))
        assertFalse(failure.unauthorized)
    }

    @Test
    fun handshakeTimesOutWhenHostIsSilent() = runBlocking {
        server.enqueue(upgrade())
        val handshake = socket().connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc", timeoutMs = 250)
        assertTrue(handshake is AgentLanSocket.Handshake.Failure)
        assertTrue((handshake as AgentLanSocket.Handshake.Failure).message.contains("handshake"))
    }

    @Test
    fun sendsCommandsAndCorrelatesResultsById() = runBlocking {
        val envelopeRef = AtomicReference<JsonObject>()
        server.enqueue(
            upgrade(
                onOpen = { it.send(hello()) },
                onMessage = { ws, text ->
                    envelopeRef.set(ProtocolJson.parseToJsonElement(text) as JsonObject)
                    val obj = ProtocolJson.parseToJsonElement(text) as JsonObject
                    val id = obj.str("id")!!
                    ws.send("""{"type":"result","id":"$id","data":{"sessions":[{"id":"s1","title":"New","createdAt":1,"updatedAt":2}],"nextCursor":"n2"}}""")
                },
            ),
        )
        val socket = socket()
        assertTrue(socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc") is AgentLanSocket.Handshake.Hello)
        val result = socket.send("sessions.list", buildJsonObject { put("filter", "active") })
        assertTrue(result is HostResult.Ok)
        val data = (result as HostResult.Ok).value
        assertEquals("New", data.arr("sessions")!![0].let { (it as JsonObject).str("title") })
        assertEquals("n2", data.str("nextCursor"))

        val envelope = envelopeRef.get()
        assertEquals("command", envelope.str("type"))
        assertEquals("c1", envelope.str("id"))
        assertEquals("sessions.list", envelope.str("command"))
        assertEquals("active", envelope.obj("params")!!.str("filter"))
    }

    @Test
    fun commandErrorKeepsCodeAndMessage() = runBlocking {
        server.enqueue(
            upgrade(
                onOpen = { it.send(hello()) },
                onMessage = { ws, text ->
                    val obj = ProtocolJson.parseToJsonElement(text) as JsonObject
                    val id = obj.str("id")!!
                    ws.send("""{"type":"error","id":"$id","code":"not-supported","message":"Not supported yet: pinning chats."}""")
                },
            ),
        )
        val socket = socket()
        socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        val result = socket.send("sessions.pin", buildJsonObject { put("pinned", true) })
        assertTrue(result is HostResult.Err)
        val error = result as HostResult.Err
        assertEquals("not-supported", error.code)
        assertEquals("Not supported yet: pinning chats.", error.message)
        assertTrue(events.isEmpty())
    }

    @Test
    fun commandTimeoutReturnsTimeoutError() = runBlocking {
        server.enqueue(upgrade(onOpen = { it.send(hello()) }))
        val socket = socket()
        socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        val result = socket.send("sessions.list", null, timeoutMs = 200)
        assertTrue(result is HostResult.Err)
        assertEquals("timeout", (result as HostResult.Err).code)
    }

    @Test
    fun closingTheSocketFailsPendingCommandsAsOffline() = runBlocking {
        val socketRef = AtomicReference<WebSocket?>()
        val serverGotCommand = LinkedBlockingQueue<String>()
        server.enqueue(
            upgrade(
                socketRef = socketRef,
                onOpen = { it.send(hello()) },
                onMessage = { _, text -> serverGotCommand.add(text) },
            ),
        )
        val socket = socket()
        socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        val pending = async(Dispatchers.Default) { socket.send("sessions.list", null, timeoutMs = 5_000) }
        assertNotNull(serverGotCommand.poll(2, TimeUnit.SECONDS))
        socketRef.get()!!.close(1001, "host stopping")
        val result = withTimeout(5_000) { pending.await() }
        assertTrue(result is HostResult.Err)
        assertEquals("offline", (result as HostResult.Err).code)
        assertTrue(result.message.lowercase().contains("connection") || result.message.lowercase().contains("host"))
    }

    @Test
    fun deliversEventsAndReportsMalformedLinesWithoutClosing() = runBlocking {
        val socketRef = AtomicReference<WebSocket?>()
        server.enqueue(upgrade(socketRef = socketRef, onOpen = { it.send(hello()) }))
        val socket = socket()
        socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        // One frame with two JSONL records (one known, one unknown type), then junk.
        socketRef.get()!!.send(
            """{"type":"assistant","sessionId":"s1","itemId":"m1","delta":"Hi","done":false,"item":{"id":"m1","role":"assistant","kind":"message","text":"Hi","status":"streaming"}}""" +
                "\n" +
                """{"type":"future-event","sessionId":"s1"}""",
        )
        socketRef.get()!!.send("this is not json")
        withTimeout(3_000) {
            while (events.size < 2) delay(10)
        }
        assertTrue(events[0] is ItemEvent)
        val item = events[0] as ItemEvent
        assertEquals("assistant", item.type)
        assertEquals("m1", item.itemId)
        assertEquals("Hi", item.delta)
        assertEquals("Hi", item.item!!.text)
        assertTrue(events[1] is dev.agentlan.mobile.proto.ErrorEvent)
        val error = events[1] as dev.agentlan.mobile.proto.ErrorEvent
        assertEquals("bad-request", error.code)
        assertEquals("connection", error.scope)
        assertTrue(socket.isOpen)
        socket.close()
    }

    @Test
    fun terminationCarriesTheHostCloseCode() = runBlocking {
        val socketRef = AtomicReference<WebSocket?>()
        server.enqueue(upgrade(socketRef = socketRef, onOpen = { it.send(hello()) }))
        val socket = socket()
        socket.connect(baseUrl(), "/agentlan/v1/ws", "agentlan_session=abc")
        socketRef.get()!!.close(1001, "host shutting down")
        val termination = withTimeout(3_000) { socket.awaitTermination() }
        assertTrue(termination is AgentLanSocket.Termination.Closed)
        assertEquals(1001, (termination as AgentLanSocket.Termination.Closed).code)
        assertFalse(socket.isOpen)
    }

    @Test
    fun describeFailureNeverLeaksSecrets() {
        val cases = listOf(
            AgentLanSocket.describeFailure(401, RuntimeException("boom")),
            AgentLanSocket.describeFailure(403, RuntimeException("boom")),
            AgentLanSocket.describeFailure(404, RuntimeException("boom")),
            AgentLanSocket.describeFailure(429, RuntimeException("boom")),
            AgentLanSocket.describeFailure(500, RuntimeException("boom")),
            AgentLanSocket.describeFailure(null, java.net.ConnectException("refused")),
            AgentLanSocket.describeFailure(null, java.net.UnknownHostException("desk.local")),
            AgentLanSocket.describeFailure(null, java.net.SocketTimeoutException("timeout")),
        )
        for (message in cases) {
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("pin", ignoreCase = true))
            assertFalse(message.contains("cookie="))
            assertFalse(message.contains("agentlan_session"))
        }
    }

    @Test
    fun cookieNameIsSuppliedByTheCallerAndNotParsedFromTheUrl() = runBlocking {
        server.enqueue(upgrade(onOpen = { it.send(hello()) }))
        val socket = socket()
        socket.connect(baseUrl(), "/agentlan/v1/ws", "custom_cookie=xyz")
        val request = server.takeRequest()
        assertEquals("custom_cookie=xyz", request.getHeader("Cookie"))
        assertFalse(request.path!!.contains("xyz"))
        socket.close()
    }

    @Test
    fun publicBaseUrlIsRejectedBeforeOpeningASocket() = runBlocking {
        val handshake = socket().connect("http://8.8.8.8:3083", "/agentlan/v1/ws", "agentlan_session=abc")
        assertTrue(handshake is AgentLanSocket.Handshake.Failure)
        assertTrue((handshake as AgentLanSocket.Handshake.Failure).message.contains("private LAN"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun noCookieNoHelloTimeoutIsCleanlyClosed() = runBlocking {
        // Unused helper guard: assert the server fixture and socket agree on the path.
        val host = FakeHost().start()
        try {
            val socket = socket()
            val handshake = socket.connect(host.baseUrl(), "/agentlan/v1/ws", "agentlan_session=missing")
            assertTrue(handshake is AgentLanSocket.Handshake.Failure)
            assertTrue((handshake as AgentLanSocket.Handshake.Failure).unauthorized)
            socket.close()
        } finally {
            host.shutdown()
        }
    }
}
