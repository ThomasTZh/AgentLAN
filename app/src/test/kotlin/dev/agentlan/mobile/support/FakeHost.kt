package dev.agentlan.mobile.support

import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.obj
import dev.agentlan.mobile.proto.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * In-process fake AgentLAN host on a loopback MockWebServer, used by the
 * Android JVM tests to exercise the real HTTP and WebSocket client code paths.
 * No test loads a model or talks to a real harness.
 */
class FakeHost(
    var harness: String = "dsh",
    var protocol: Int = 1,
    var displayName: String = "Desk DSH",
    var expectedPin: String = "123456",
) {
    val server = MockWebServer()
    val infoCount = AtomicInteger(0)
    val loginCount = AtomicInteger(0)
    val wsAttempts = AtomicInteger(0)
    val wsConnections = AtomicInteger(0)
    val uploadCount = AtomicInteger(0)
    val downloadCount = AtomicInteger(0)
    val helloCount = AtomicInteger(0)
    val validTokens = ConcurrentHashMap.newKeySet<String>()
    val loginPins = CopyOnWriteArrayList<String>()
    val downloadPaths = CopyOnWriteArrayList<String>()
    val downloadCookies = CopyOnWriteArrayList<String?>()
    val commandEnvelopes = CopyOnWriteArrayList<JsonObject>()
    val helloMessages = CopyOnWriteArrayList<String>()
    val lastCookieHeader = AtomicReference<String?>(null)
    val latestSocket = AtomicReference<WebSocket?>()

    @Volatile
    var helloProtocol: Int = protocol

    @Volatile
    var helloHarness: String? = null

    @Volatile
    var commandResponder: ((command: String, id: String, params: JsonObject?) -> String?)? = null

    @Volatile
    var uploadResponseCode: Int? = null

    @Volatile
    var downloadResponseCode: Int? = null

    @Volatile
    var downloadErrorBody: String =
        """{"type":"error","code":"bad-request","message":"Download refused."}"""

    @Volatile
    var fileDownloadEnabled: Boolean = true

    @Volatile
    var downloadBody: ByteArray = "downloaded report".toByteArray()

    @Volatile
    var downloadContentDisposition: String =
        "attachment; filename=\"report.txt\"; filename*=UTF-8''report.txt"

    @Volatile
    var infoBodyOverride: String? = null

    fun start(): FakeHost {
        server.dispatcher = dispatcher()
        server.start()
        return this
    }

    fun baseUrl(): String = "http://localhost:${server.port}"

    fun shutdown() {
        runCatching { latestSocket.get()?.close(1000, "test done") }
        runCatching { server.shutdown() }
    }

    fun invalidateTokens() {
        validTokens.clear()
    }

    fun push(text: String) {
        val socket = latestSocket.get() ?: error("no live websocket")
        socket.send(text)
    }

    fun closeSocket(code: Int = 1001, reason: String = "host shutting down") {
        latestSocket.get()?.close(code, reason)
    }

    fun capabilitiesJson(): String =
        """{"rename":true,"delete":true,"pin":true,"archive":true,"search":true,"create":true,"browse":true,"modelPicker":true,"thinkingPicker":true,"images":true,"files":true,"editMessage":true,"retryMessage":true,"stop":true,"interactions":true,"alerts":true,"deliveryTicks":false,"liveFollow":true,"fileDownload":$fileDownloadEnabled,"questionCustomAnswers":true,"autocomplete":true,"hostCommands":true}"""

    fun infoJson(): String = infoBodyOverride ?: """{"protocol":$protocol,"harness":"$harness","name":"$displayName","version":"0.1.0","capabilities":${capabilitiesJson()},"auth":{"cookie":"agentlan_session","pinLength":6},"endpoints":{"info":"/agentlan/v1/info","login":"/agentlan/v1/login","logout":"/agentlan/v1/logout","upload":"/agentlan/v1/upload","ws":"/agentlan/v1/ws","download":"/agentlan/v1/download"},"upload":{"maxFileBytes":26214400,"maxFiles":4},"futureField":{"ignored":true}}"""

    fun helloJson(): String =
        """{"type":"hello","protocol":$helloProtocol,"harness":"${helloHarness ?: harness}","name":"$displayName","version":"0.1.0","serverTime":1800000000000,"capabilities":${capabilitiesJson()},"models":[{"id":"deepseek-flash","label":"DeepSeek Flash","provider":"deepseek","supportsVision":false,"supportsThinking":true}],"thinking":[{"id":"low","label":"Low"},{"id":"high","label":"High"}],"defaultModel":"deepseek-flash","defaultThinking":"low","futureField":42}"""

    private fun tokenFrom(request: RecordedRequest): String? {
        val cookie: String = request.getHeader("Cookie") ?: return null
        val part = cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("agentlan_session=") } ?: return null
        return part.substringAfter("agentlan_session=")
    }

    private fun dispatcher() = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path?.substringBefore('?') ?: ""
            val method = request.method ?: ""
            return when {
                path == "/agentlan/v1/info" && method == "GET" -> {
                    infoCount.incrementAndGet()
                    json(200, infoJson())
                }

                path == "/agentlan/v1/login" && method == "POST" -> {
                    loginCount.incrementAndGet()
                    val body = request.body.readUtf8()
                    val pin = runCatching {
                        (ProtocolJson.parseToJsonElement(body) as JsonObject)["pin"]?.jsonPrimitive?.content
                    }.getOrNull()
                    if (pin != null) loginPins.add(pin)
                    if (pin == expectedPin) {
                        val token = "tok-${loginCount.get()}"
                        validTokens.add(token)
                        MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json; charset=utf-8")
                            .setHeader(
                                "Set-Cookie",
                                "agentlan_session=$token; Path=/; HttpOnly; SameSite=Strict; Max-Age=2592000",
                            )
                            .setBody(
                                """{"ok":true,"protocol":1,"harness":"$harness","name":"$displayName","version":"0.1.0","expiresAt":1800000000000}""",
                            )
                    } else {
                        json(
                            401,
                            """{"type":"error","code":"unauthorized","message":"Wrong PIN.","data":{"remainingAttempts":4}}""",
                        )
                    }
                }

                path == "/agentlan/v1/ws" -> {
                    wsAttempts.incrementAndGet()
                    lastCookieHeader.set(request.getHeader("Cookie"))
                    val token = tokenFrom(request)
                    if (token == null || !validTokens.contains(token)) {
                        json(401, """{"type":"error","code":"unauthorized","message":"Missing or expired session."}""")
                    } else {
                        wsConnections.incrementAndGet()
                        MockResponse().withWebSocketUpgrade(serverListener())
                    }
                }

                path == "/agentlan/v1/upload" && method == "POST" -> {
                    uploadCount.incrementAndGet()
                    val token = tokenFrom(request)
                    val forced = uploadResponseCode
                    when {
                        forced != null -> json(
                            forced,
                            """{"type":"error","code":"upload-failed","message":"Upload failed."}""",
                        )

                        token == null || !validTokens.contains(token) -> json(
                            401,
                            """{"type":"error","code":"unauthorized","message":"Missing session."}""",
                        )

                        else -> json(
                            200,
                            """{"attachments":[{"id":"up_1","name":"note.txt","mime":"text/plain","size":5,"kind":"file","sha256":"abc"}]}""",
                        )
                    }
                }

                path == "/agentlan/v1/download" && method == "GET" -> {
                    downloadCount.incrementAndGet()
                    downloadPaths.add(request.requestUrl?.queryParameter("path") ?: "")
                    downloadCookies.add(request.getHeader("Cookie"))
                    val token = tokenFrom(request)
                    val forced = downloadResponseCode
                    when {
                        forced != null -> json(forced, downloadErrorBody)

                        token == null || !validTokens.contains(token) -> json(
                            401,
                            """{"type":"error","code":"unauthorized","message":"Missing session."}""",
                        )

                        else -> {
                            val body = downloadBody
                            MockResponse()
                                .setResponseCode(200)
                                .setHeader("Content-Type", "application/octet-stream")
                                .setHeader("Content-Length", body.size.toString())
                                .setHeader("Content-Disposition", downloadContentDisposition)
                                .setHeader("Cache-Control", "no-store")
                                .setHeader("X-Content-Type-Options", "nosniff")
                                .setBody(Buffer().write(body))
                        }
                    }
                }

                path == "/agentlan/v1/logout" && method == "POST" -> json(200, """{"ok":true}""")
                else -> json(404, """{"type":"error","code":"not-found","message":"No such endpoint."}""")
            }
        }
    }

    private fun json(code: Int, body: String): MockResponse = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json; charset=utf-8")
        .setHeader("Cache-Control", "no-store")
        .setBody(body)

    private fun serverListener(): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            latestSocket.set(webSocket)
            helloCount.incrementAndGet()
            val hello = helloJson()
            helloMessages.add(hello)
            webSocket.send(hello)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val obj = runCatching { ProtocolJson.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return
            commandEnvelopes.add(obj)
            if (obj.str("type") != "command") return
            val command = obj.str("command") ?: return
            val id = obj.str("id") ?: return
            val params = obj.obj("params")
            val reply = commandResponder?.invoke(command, id, params) ?: defaultReply(command, id)
            if (reply != null) webSocket.send(reply)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }

    private fun defaultReply(command: String, id: String): String = when (command) {
        "sessions.list" -> """{"type":"result","id":"$id","data":{"sessions":[]}}"""
        "sessions.open" -> """{"type":"result","id":"$id","data":{"session":{"id":"s1","title":"Chat","createdAt":1,"updatedAt":2},"transcript":{"items":[]},"pendingInteractions":[],"activeRun":null}}"""
        else -> """{"type":"error","id":"$id","code":"bad-request","message":"Unknown command: $command"}"""
    }
}
