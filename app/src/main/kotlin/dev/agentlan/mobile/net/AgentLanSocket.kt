package dev.agentlan.mobile.net

import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.proto.ProtocolMessages
import dev.agentlan.mobile.proto.ParsedLine
import dev.agentlan.mobile.proto.ServerMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * One authenticated AgentLAN WebSocket (`GET /agentlan/v1/ws`), speaking JSON
 * Lines: the host sends one JSON object per text frame and answers commands by
 * `id`. The session cookie is passed only in the `Cookie` request header,
 * never in the URL.
 *
 * An instance is single-use: [HostConnection] creates a fresh socket for every
 * connection attempt. [connect] returns after the host's first `hello`
 * message; events after that are delivered through [onEvent]. Correlated
 * commands are resolved by [send] (see [CommandTransport]).
 */
class AgentLanSocket(
    private val client: OkHttpClient = defaultClient(),
    private val onEvent: (HostEvent) -> Unit = {},
) : CommandTransport {

    sealed interface Handshake {
        data class Hello(val hello: HelloMessage) : Handshake
        data class Failure(
            val message: String,
            val unauthorized: Boolean = false,
            val httpCode: Int? = null,
            val protocolMismatch: Boolean = false,
        ) : Handshake
    }

    sealed interface Termination {
        data class Closed(val code: Int, val reason: String) : Termination
        data class Failed(val message: String, val httpCode: Int? = null) : Termination
    }

    private val pending = ConcurrentHashMap<String, CompletableDeferred<HostResult<JsonObject>>>()
    private val ids = AtomicLong(0)
    private val termination = CompletableDeferred<Termination>()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var open = false

    @Volatile
    private var helloSeen = false

    val isOpen: Boolean get() = open

    /**
     * Opens the socket and waits for the mandatory first `hello` message.
     * Protocol mismatches are reported as failures here; the caller decides
     * how to present "not supported yet".
     */
    suspend fun connect(
        baseUrl: String,
        path: String,
        cookieHeader: String,
        timeoutMs: Long = 10_000L,
    ): Handshake {
        val endpoint = LocalNetworkPolicy.normalizeBaseUrl(baseUrl).endpoint
            ?: return Handshake.Failure("Use a private LAN address. Public and overlay addresses are not allowed.")
        val url = LocalNetworkPolicy.wsUrl(endpoint.host, endpoint.port, path)
        val hello = CompletableDeferred<Handshake>()
        val request = Request.Builder()
            .url(url)
            .header("Cookie", cookieHeader)
            .build()
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (webSocket !== this@AgentLanSocket.webSocket) return
                    open = true
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (webSocket !== this@AgentLanSocket.webSocket) return
                    for (line in ProtocolMessages.splitLines(text)) {
                        when (val parsed = ProtocolMessages.parseLine(line)) {
                            is ParsedLine.Message -> handle(parsed.message, hello)
                            is ParsedLine.Ignored -> Unit
                            is ParsedLine.Malformed -> onEvent(
                                ErrorEvent(
                                    code = "bad-request",
                                    message = "The host sent a malformed message.",
                                    scope = "connection",
                                ),
                            )
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket !== this@AgentLanSocket.webSocket) return
                    open = false
                    failPending("The host closed the connection.")
                    if (!helloSeen) {
                        hello.complete(Handshake.Failure("The host closed the connection before saying hello."))
                    }
                    termination.complete(Termination.Closed(code, reason))
                    webSocket.close(NORMAL_CLOSURE, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket !== this@AgentLanSocket.webSocket) return
                    open = false
                    failPending("The host closed the connection.")
                    if (!helloSeen) {
                        hello.complete(Handshake.Failure("The host closed the connection before saying hello."))
                    }
                    termination.complete(Termination.Closed(code, reason))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket !== this@AgentLanSocket.webSocket) return
                    open = false
                    failPending("The connection to the host was lost.")
                    val httpCode = response?.code
                    val message = describeFailure(httpCode, t)
                    if (!helloSeen) {
                        hello.complete(
                            Handshake.Failure(
                                message = message,
                                unauthorized = httpCode == 401,
                                httpCode = httpCode,
                            ),
                        )
                    }
                    termination.complete(Termination.Failed(message, httpCode))
                }
            },
        )
        webSocket = socket
        val handshake = withTimeoutOrNull(timeoutMs) { hello.await() }
        if (handshake == null) {
            close()
            return Handshake.Failure("The host did not answer the WebSocket handshake.")
        }
        if (handshake is Handshake.Failure) {
            close()
        }
        return handshake
    }

    /** Suspends until the connected socket closes or fails. */
    suspend fun awaitTermination(): Termination = termination.await()

    override suspend fun send(
        command: String,
        params: JsonObject?,
        timeoutMs: Long,
    ): HostResult<JsonObject> {
        val socket = webSocket
        if (!open || socket == null) {
            return HostResult.Err("offline", "Not connected to the host.")
        }
        val id = "c${ids.incrementAndGet()}"
        val envelope = buildJsonObject {
            put("type", "command")
            put("id", id)
            put("command", command)
            if (params != null) put("params", params)
        }
        val deferred = CompletableDeferred<HostResult<JsonObject>>()
        pending[id] = deferred
        if (!socket.send(envelope.toString())) {
            pending.remove(id)
            return HostResult.Err("offline", "Not connected to the host.")
        }
        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (result == null) {
            pending.remove(id)
            return HostResult.Err("timeout", "The host did not answer in ${timeoutMs / 1000}s.")
        }
        return result
    }

    fun close(code: Int = NORMAL_CLOSURE, reason: String = "client closed") {
        val socket = webSocket
        webSocket = null
        open = false
        socket?.close(code, reason)
        failPending("Not connected to the host.")
        termination.complete(Termination.Closed(code, reason))
    }

    private fun handle(message: ServerMessage, hello: CompletableDeferred<Handshake>) {
        if (!helloSeen) {
            if (message is ServerMessage.Hello) {
                val helloMessage = message.hello
                if (helloMessage.protocol != Protocol.VERSION) {
                    hello.complete(
                        Handshake.Failure(
                            message = Protocol.protocolMismatchMessage(helloMessage.protocol),
                            protocolMismatch = true,
                        ),
                    )
                } else {
                    helloSeen = true
                    hello.complete(Handshake.Hello(helloMessage))
                }
            } else {
                hello.complete(Handshake.Failure("The host did not start with hello."))
            }
            return
        }
        when (message) {
            is ServerMessage.Hello -> Unit
            is ServerMessage.Result -> pending.remove(message.id)?.complete(HostResult.Ok(message.data))
            is ServerMessage.CommandError -> {
                val deferred = pending.remove(message.id)
                if (deferred != null) {
                    deferred.complete(HostResult.Err(message.code, message.message, message.data))
                } else {
                    onEvent(
                        ErrorEvent(
                            code = message.code,
                            message = message.message,
                            scope = message.scope ?: "command",
                            data = message.data,
                        ),
                    )
                }
            }

            is ServerMessage.Event -> onEvent(message.event)
        }
    }

    private fun failPending(message: String) {
        for (deferred in pending.values) {
            deferred.complete(HostResult.Err("offline", message))
        }
        pending.clear()
    }

    companion object {
        const val NORMAL_CLOSURE = 1000
        const val GOING_AWAY = 1001

        /** Mapping for WebSocket upgrade failures and transport errors; never contains secrets. */
        fun describeFailure(httpCode: Int?, error: Throwable): String = when {
            httpCode == 401 -> "The host rejected the session cookie."
            httpCode == 403 -> "The host refused this device. It accepts private LAN devices only."
            httpCode == 404 -> "No AgentLAN WebSocket endpoint at that address."
            httpCode == 429 -> "Too many requests to the host. Try again shortly."
            httpCode != null -> "The host refused the WebSocket (HTTP $httpCode)."
            error is SocketTimeoutException -> "The WebSocket connection timed out."
            error is ConnectException -> "The host refused the WebSocket connection. Is the AgentLAN host running?"
            error is UnknownHostException -> "The host name could not be resolved on this network."
            else -> error.message?.takeIf { it.isNotBlank() } ?: "The WebSocket connection failed."
        }

        /**
         * WebSocket client: liveness is maintained by protocol ping/pong
         * (OkHttp answers host pings automatically and pings the host itself).
         */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .retryOnConnectionFailure(true)
            .build()
    }
}
