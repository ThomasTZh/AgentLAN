package dev.agentlan.mobile.session

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.AgentLanSocket
import dev.agentlan.mobile.net.CommandTransport
import dev.agentlan.mobile.net.DownloadSinkFactory
import dev.agentlan.mobile.net.DownloadedFile
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.LocalNetworkPolicy
import dev.agentlan.mobile.net.ReconnectBackoff
import dev.agentlan.mobile.proto.Attachment
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.CatalogEvent
import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.HostInfo
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.proto.UploadLimits
import dev.agentlan.mobile.proto.withCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient

/** Visible connection state of the active host, used by every screen. */
sealed interface ConnectionPhase {
    data object Idle : ConnectionPhase
    data object Connecting : ConnectionPhase
    data object Authenticating : ConnectionPhase

    /** Connected: [hello] carries capabilities and the model/thinking catalogs. */
    data class Online(val hello: HelloMessage, val info: HostInfo) : ConnectionPhase

    /** The host reports a harness this app does not know; no chat is attempted. */
    data class Unsupported(val harness: String, val name: String) : ConnectionPhase

    /** The host speaks another protocol version; no chat is attempted. */
    data class Incompatible(val message: String) : ConnectionPhase

    /** The stored PIN is missing or wrong, or the host is rate limiting login. */
    data class AuthProblem(
        val message: String,
        val remainingAttempts: Int? = null,
        val retryAfterSeconds: Long? = null,
    ) : ConnectionPhase

    /** Unreachable or disconnected; [everOnline] tells cached UI from a first failure. */
    data class Offline(val reason: String, val everOnline: Boolean = false) : ConnectionPhase
}

/**
 * Runtime connection to one saved host. It owns the in-memory session cookie,
 * logs in with the Keystore-sealed PIN, opens the authenticated WebSocket, and
 * reconnects with backoff. On every reconnect it fetches `/info`, requires a
 * fresh `hello`, and re-logins with the stored PIN when the cookie was rejected
 * (`401`). Nothing here writes a secret to storage or logs.
 *
 * Events are exposed through [events]; typed commands through [commands]
 * (which return an `offline` error while disconnected). [stop] ends the
 * session deliberately; the host keeps no per-client state, so reconnect
 * simply reopens with a fresh `hello`.
 */
class HostConnection(
    val connection: SavedConnection,
    private val pinProvider: suspend () -> String?,
    private val http: AgentLanHttp,
    private val scope: CoroutineScope,
    private val backoff: ReconnectBackoff = ReconnectBackoff(),
    private val wsClient: OkHttpClient = AgentLanSocket.defaultClient(),
) {
    private val _phase = MutableStateFlow<ConnectionPhase>(ConnectionPhase.Idle)
    val phase: StateFlow<ConnectionPhase> = _phase.asStateFlow()

    private val _events = MutableSharedFlow<HostEvent>(
        extraBufferCapacity = 512,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<HostEvent> = _events.asSharedFlow()

    val commands: HostCommands = HostCommands(object : CommandTransport {
        override suspend fun send(
            command: String,
            params: JsonObject?,
            timeoutMs: Long,
        ): HostResult<JsonObject> {
            val current = socket
            if (current == null || !current.isOpen) {
                return HostResult.Err("offline", "Not connected to ${connection.name}.")
            }
            return current.send(command, params, timeoutMs)
        }
    })

    @Volatile
    private var desired = false

    private var loopJob: Job? = null
    private var attempt = 0

    @Volatile
    private var socket: AgentLanSocket? = null

    @Volatile
    private var everOnline = false

    @Volatile
    private var lastInfo: HostInfo? = null

    /**
     * Latest connection-wide `catalog` event for the current socket. Kept under
     * [catalogLock] so an event that races the `hello` -> Online transition is
     * applied to the Online hello instead of being lost. Reset for each socket;
     * a fresh `hello` is authoritative for a new connection.
     */
    private val catalogLock = Any()
    private var pendingCatalog: CatalogEvent? = null

    @Volatile
    private var onlineEpoch = 0L

    /**
     * Increments whenever a fresh handshake becomes the Online phase. Catalog
     * refreshes update the Online hello in place and keep this epoch, so
     * observers can tell a real reconnect from a catalog-only phase update.
     */
    val connectionEpoch: Long get() = onlineEpoch

    /** In-memory session cookie only; never persisted, never logged. */
    @Volatile
    private var cookie: String? = null

    private var cookieName: String = Protocol.COOKIE_NAME

    val info: HostInfo? get() = lastInfo
    val hello: HelloMessage? get() = (_phase.value as? ConnectionPhase.Online)?.hello

    /**
     * Capabilities for gating UI: from `hello` while online, otherwise from the
     * last `/info` (the host advertises the same capability keys in both).
     */
    fun capabilities(): Capabilities =
        (_phase.value as? ConnectionPhase.Online)?.hello?.capabilities
            ?: lastInfo?.capabilities
            ?: Capabilities()

    fun start() {
        if (desired) return
        desired = true
        attempt = 0
        launchLoop()
    }

    /** Stops reconnecting and closes the socket. */
    fun stop() {
        desired = false
        loopJob?.cancel()
        loopJob = null
        closeCurrentSocket()
        cookie = null
        _phase.value = ConnectionPhase.Idle
    }

    /** Manual retry after an auth problem, a PIN update or a network change. */
    fun retryNow() {
        if (!desired) {
            start()
            return
        }
        loopJob?.cancel()
        loopJob = null
        closeCurrentSocket()
        attempt = 0
        launchLoop()
    }

    /**
     * Restarts an offline loop immediately instead of waiting out the current
     * backoff step. Called when the app returns to the foreground or the
     * default network changes: after a long offline period the backoff is held
     * at its maximum, and a returning user should not wait another full step
     * for a host that is already reachable again. A connecting/online attempt
     * (and an intentional auth stop) is left untouched.
     */
    fun retryIfOffline() {
        if (!desired) return
        if (_phase.value !is ConnectionPhase.Offline) return
        retryNow()
    }

    /**
     * Authenticated multipart upload for a session. On `401` it re-logins once
     * with the sealed PIN, then retries. Errors use the host's message so
     * "Not supported yet: ..." and upload failures can be shown directly.
     */
    suspend fun upload(
        sessionId: String,
        files: List<AgentLanHttp.UploadFile>,
        onProgress: (Float) -> Unit = {},
    ): HostResult<List<Attachment>> {
        val hostInfo = lastInfo
        val limits = hostInfo?.upload ?: UploadLimits()
        val path = LocalNetworkPolicy.normalizePath(hostInfo?.endpoints?.upload, Protocol.UPLOAD_PATH)
        val token = cookie ?: return HostResult.Err("offline", "Not connected to ${connection.name}.")
        var result = http.upload(connection.baseUrl, token, cookieName, sessionId, files, limits, path, onProgress)
        if (result.unauthorized) {
            val pin = pinProvider() ?: return HostResult.Err("unauthorized", "Enter the PIN for ${connection.name}.")
            val relogin = http.login(connection.baseUrl, pin, cookieName)
            if (!relogin.ok || relogin.cookie == null) {
                return HostResult.Err("unauthorized", relogin.error ?: "That PIN was not accepted.")
            }
            cookie = relogin.cookie
            result = http.upload(connection.baseUrl, relogin.cookie, cookieName, sessionId, files, limits, path, onProgress)
        }
        return when {
            result.ok -> HostResult.Ok(result.attachments)
            result.notSupported -> HostResult.Err("not-supported", result.error ?: "Not supported yet.")
            result.unauthorized -> HostResult.Err("unauthorized", result.error ?: "The host needs a fresh session.")
            else -> HostResult.Err("upload-failed", result.error ?: "Upload failed.")
        }
    }

    /**
     * Authenticated streaming download of an absolute host file (or file://
     * path resolved by [HostFileLinks]) into [sinkFactory]. Gated on the host's
     * `fileDownload` capability; on `401` it re-logins once with the sealed PIN
     * and retries, while an opened sink is aborted by [AgentLanHttp.download]
     * on cancellation or failure.
     */
    suspend fun download(
        hostPath: String,
        suggestedName: String,
        sinkFactory: DownloadSinkFactory,
        onProgress: (Long, Long?) -> Unit = { _, _ -> },
    ): HostResult<DownloadedFile> {
        val hostInfo = lastInfo ?: return HostResult.Err("offline", "Not connected to ${connection.name}.")
        val supported = (_phase.value as? ConnectionPhase.Online)?.hello?.capabilities?.fileDownload
            ?: hostInfo.capabilities.fileDownload
        if (!supported) {
            return HostResult.Err("not-supported", "This host does not support file downloads.")
        }
        val path = LocalNetworkPolicy.normalizePath(hostInfo.endpoints.download, Protocol.DOWNLOAD_PATH)
        val token = cookie ?: return HostResult.Err("offline", "Not connected to ${connection.name}.")
        var result = http.download(
            baseUrl = connection.baseUrl,
            cookie = token,
            cookieName = cookieName,
            hostPath = hostPath,
            suggestedName = suggestedName,
            sinkFactory = sinkFactory,
            path = path,
            onProgress = onProgress,
        )
        if (result.unauthorized) {
            val pin = pinProvider() ?: return HostResult.Err("unauthorized", "Enter the PIN for ${connection.name}.")
            val relogin = http.login(connection.baseUrl, pin, cookieName)
            if (!relogin.ok || relogin.cookie == null) {
                return HostResult.Err("unauthorized", relogin.error ?: "That PIN was not accepted.")
            }
            cookie = relogin.cookie
            result = http.download(
                baseUrl = connection.baseUrl,
                cookie = relogin.cookie,
                cookieName = cookieName,
                hostPath = hostPath,
                suggestedName = suggestedName,
                sinkFactory = sinkFactory,
                path = path,
                onProgress = onProgress,
            )
        }
        return when {
            result.ok -> HostResult.Ok(result.saved ?: return HostResult.Err("download-failed", "Download failed."))
            result.notSupported -> HostResult.Err("not-supported", result.error ?: "This host does not support file downloads.")
            result.unauthorized -> HostResult.Err("unauthorized", result.error ?: "The host needs a fresh session.")
            else -> HostResult.Err(result.errorCode ?: "download-failed", result.error ?: "Download failed.")
        }
    }

    private fun launchLoop() {
        loopJob = scope.launch { runLoop() }
    }

    private suspend fun runLoop() {
        while (currentCoroutineContext().isActive && desired) {
            val outcome = try {
                runCycle()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _phase.value = ConnectionPhase.Offline(
                    error.message?.takeIf { it.isNotBlank() } ?: "The connection failed.",
                    everOnline,
                )
                CycleOutcome.Retry
            }
            if (!desired || outcome == CycleOutcome.Stop) break
            val wait = backoff.delayFor(attempt)
            attempt = (attempt + 1).coerceAtMost(1000)
            if (wait > 0) delay(wait)
        }
    }

    private enum class CycleOutcome { Retry, Stop }

    private sealed interface LoginOutcome {
        data class Ok(val cookie: String) : LoginOutcome
        data class AuthFailure(
            val message: String,
            val remainingAttempts: Int? = null,
            val retryAfterSeconds: Long? = null,
        ) : LoginOutcome

        data class Unavailable(val reason: String) : LoginOutcome
    }

    private suspend fun runCycle(): CycleOutcome {
        _phase.value = ConnectionPhase.Connecting
        val infoResult = http.info(connection.baseUrl)
        val hostInfo = infoResult.info
        if (hostInfo == null) {
            _phase.value = ConnectionPhase.Offline(
                infoResult.error ?: "The host could not be reached.",
                everOnline,
            )
            return CycleOutcome.Retry
        }
        lastInfo = hostInfo
        if (hostInfo.protocol != Protocol.VERSION) {
            _phase.value = ConnectionPhase.Incompatible(Protocol.protocolMismatchMessage(hostInfo.protocol))
            return CycleOutcome.Stop
        }
        if (!Protocol.isSupportedHarness(hostInfo.harness)) {
            _phase.value = ConnectionPhase.Unsupported(hostInfo.harness, hostInfo.name)
            return CycleOutcome.Stop
        }
        cookieName = hostInfo.auth.cookie.takeIf { isValidCookieName(it) } ?: Protocol.COOKIE_NAME
        _phase.value = ConnectionPhase.Authenticating

        var activeCookie = cookie
        if (activeCookie == null) {
            when (val login = login()) {
                is LoginOutcome.Ok -> {
                    activeCookie = login.cookie
                    cookie = login.cookie
                }

                is LoginOutcome.AuthFailure -> {
                    _phase.value = ConnectionPhase.AuthProblem(
                        login.message,
                        login.remainingAttempts,
                        login.retryAfterSeconds,
                    )
                    return CycleOutcome.Stop
                }

                is LoginOutcome.Unavailable -> {
                    _phase.value = ConnectionPhase.Offline(login.reason, everOnline)
                    return CycleOutcome.Retry
                }
            }
        }

        val path = LocalNetworkPolicy.normalizePath(hostInfo.endpoints.ws, Protocol.WS_PATH)
        var handshake = openSocket(activeCookie!!, path)
        if (handshake is AgentLanSocket.Handshake.Failure && handshake.unauthorized) {
            // Session cookie expired or the host restarted: re-login with the sealed PIN once.
            cookie = null
            when (val login = login()) {
                is LoginOutcome.Ok -> {
                    activeCookie = login.cookie
                    cookie = login.cookie
                }

                is LoginOutcome.AuthFailure -> {
                    _phase.value = ConnectionPhase.AuthProblem(
                        login.message,
                        login.remainingAttempts,
                        login.retryAfterSeconds,
                    )
                    return CycleOutcome.Stop
                }

                is LoginOutcome.Unavailable -> {
                    _phase.value = ConnectionPhase.Offline(login.reason, everOnline)
                    return CycleOutcome.Retry
                }
            }
            handshake = openSocket(activeCookie!!, path)
            if (handshake is AgentLanSocket.Handshake.Failure && handshake.unauthorized) {
                cookie = null
                _phase.value = ConnectionPhase.AuthProblem(
                    "The host rejected the session. Enter the PIN again for ${connection.name}.",
                )
                return CycleOutcome.Stop
            }
        }
        if (handshake is AgentLanSocket.Handshake.Failure) {
            if (handshake.protocolMismatch) {
                _phase.value = ConnectionPhase.Incompatible(handshake.message)
                return CycleOutcome.Stop
            }
            _phase.value = ConnectionPhase.Offline(handshake.message, everOnline)
            return CycleOutcome.Retry
        }
        val helloMessage = (handshake as AgentLanSocket.Handshake.Hello).hello
        if (helloMessage.protocol != Protocol.VERSION) {
            closeCurrentSocket()
            _phase.value = ConnectionPhase.Incompatible(Protocol.protocolMismatchMessage(helloMessage.protocol))
            return CycleOutcome.Stop
        }
        if (!Protocol.isSupportedHarness(helloMessage.harness)) {
            closeCurrentSocket()
            _phase.value = ConnectionPhase.Unsupported(
                helloMessage.harness,
                helloMessage.name.ifBlank { hostInfo.name },
            )
            return CycleOutcome.Stop
        }

        everOnline = true
        attempt = 0
        synchronized(catalogLock) {
            // A catalog can arrive immediately after hello, before this coroutine
            // resumes from the handshake; apply it to the initial Online snapshot.
            val initialHello = pendingCatalog?.let { helloMessage.withCatalog(it) } ?: helloMessage
            onlineEpoch += 1
            _phase.value = ConnectionPhase.Online(initialHello, hostInfo)
        }

        val termination = socket?.awaitTermination() ?: AgentLanSocket.Termination.Closed(0, "")
        if (!desired) return CycleOutcome.Stop
        val reason = when (termination) {
            is AgentLanSocket.Termination.Closed ->
                if (termination.code == AgentLanSocket.GOING_AWAY) {
                    "The host went offline."
                } else {
                    "The host closed the connection (${termination.code})."
                }

            is AgentLanSocket.Termination.Failed -> termination.message
        }
        _phase.value = ConnectionPhase.Offline(reason, everOnline = true)
        return CycleOutcome.Retry
    }

    private suspend fun login(): LoginOutcome {
        val pin = pinProvider()
        if (pin.isNullOrBlank()) {
            return LoginOutcome.AuthFailure("Enter the PIN for ${connection.name}.")
        }
        val result = http.login(connection.baseUrl, pin, cookieName)
        if (result.ok && result.cookie != null) return LoginOutcome.Ok(result.cookie)
        if (result.rejected || result.lockedSeconds != null) {
            return LoginOutcome.AuthFailure(
                result.error ?: "That PIN was not accepted.",
                result.remainingAttempts,
                result.lockedSeconds,
            )
        }
        return LoginOutcome.Unavailable(result.error ?: "The host could not be reached.")
    }

    private suspend fun openSocket(cookieValue: String, path: String): AgentLanSocket.Handshake {
        closeCurrentSocket()
        synchronized(catalogLock) { pendingCatalog = null }
        val fresh = AgentLanSocket(wsClient) { event -> onSocketEvent(event) }
        val handshake = fresh.connect(
            baseUrl = connection.baseUrl,
            path = path,
            cookieHeader = "$cookieName=$cookieValue",
        )
        if (handshake is AgentLanSocket.Handshake.Hello) {
            socket = fresh
        } else {
            fresh.close()
        }
        return handshake
    }

    /**
     * Relays socket events to collectors. A connection-wide `catalog` event is
     * also a full replacement of the Online `hello` snapshot (models, thinking
     * catalog, defaults and capabilities), so every screen observing [phase]
     * and [capabilities] refreshes without a reconnect. The event itself is
     * still delivered to [events] for listeners that consume it directly.
     */
    private fun onSocketEvent(event: HostEvent) {
        if (event is CatalogEvent) {
            synchronized(catalogLock) {
                pendingCatalog = event
                val online = _phase.value as? ConnectionPhase.Online
                if (online != null) {
                    _phase.value = online.copy(hello = online.hello.withCatalog(event))
                }
                lastInfo = lastInfo?.copy(capabilities = event.capabilities)
            }
        }
        _events.tryEmit(event)
    }

    private fun closeCurrentSocket() {
        val current = socket
        socket = null
        current?.close()
    }

    private fun isValidCookieName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 64 &&
            name.all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
}
