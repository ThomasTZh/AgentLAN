package dev.agentlan.mobile

import android.content.Context
import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.alerts.ChatDeepLink
import dev.agentlan.mobile.data.ConnectionStore
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.PinVault
import dev.agentlan.mobile.data.PinVaults
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.SettingsStore
import dev.agentlan.mobile.data.SettingsStores
import dev.agentlan.mobile.discovery.MdnsDiscovery
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.PinRules
import dev.agentlan.mobile.net.LocalNetworkPolicy
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.service.AlertNotifications
import dev.agentlan.mobile.service.AlertServiceController
import dev.agentlan.mobile.service.BackgroundStopState
import dev.agentlan.mobile.session.ConnectionConnector
import dev.agentlan.mobile.session.HostConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/**
 * Process-wide dependencies shared by the activity and (later) the alert
 * service. Holds the private stores, the LAN-only HTTP layer, the active
 * [HostConnection] runtime and the connect/edit/remove operations that keep
 * the stores and the runtime in sync.
 *
 * All connection operations validate the private-LAN policy and keep secrets
 * out of storage: PINs only ever reach [PinVault], the session cookie lives in
 * memory inside [HostConnection], and logs never receive either.
 */
class AppGraph(context: Context) {
    val appContext: Context = context.applicationContext

    val connectionStore = ConnectionStore(File(appContext.filesDir, "connections.json"))
    val settingsStore: SettingsStore = SettingsStores.forContext(appContext)

    // Cold start only needs the two state stores that AppRoot collects. The
    // Keystore-backed PIN vault, the offline cache directories, the OkHttp
    // clients and NSD discovery are initialized on first use after the first
    // frame so the launch path does not pay for work the first screen may not
    // need (for example, opening straight into the chat list).
    val pinVault: PinVault by lazy { PinVaults.forContext(appContext) }
    val cache: OfflineCache by lazy { OfflineCache.forContext(appContext) }
    val http: AgentLanHttp by lazy { AgentLanHttp() }
    val connector: ConnectionConnector by lazy { ConnectionConnector(http) }
    val mdns: MdnsDiscovery by lazy { MdnsDiscovery(appContext) }

    /**
     * Scope for the visible chat connection. A complete background stop
     * cancels it and installs a fresh scope so reopening starts cleanly.
     */
    private var appScope: CoroutineScope = newScope()
    val scope: CoroutineScope get() = appScope

    /**
     * Set by a complete background stop (Recents swipe or Stop AgentLAN): no
     * connection or alert service may start until the app is opened again,
     * which clears the mark and restores the saved settings.
     */
    private val backgroundStop = BackgroundStopState()

    /** True between a complete background stop and the next time the app is opened. */
    val backgroundStopped: Boolean get() = backgroundStop.isStopped

    private val _active = MutableStateFlow<HostConnection?>(null)
    val active: StateFlow<HostConnection?> = _active.asStateFlow()

    /**
     * Pending chat open request from a notification deep link. The activity
     * writes it (cold start or onNewIntent); AppRoot consumes it, selects the
     * connection and opens the exact chat with its pending interaction ready.
     */
    val deepLink = MutableStateFlow<ChatDeepLink?>(null)

    private var activeSignature: String? = null

    sealed interface AddOutcome {
        data class Added(val connection: SavedConnection, val unsupported: Boolean) : AddOutcome
        data class Failed(val message: String) : AddOutcome
    }

    sealed interface UpdateOutcome {
        data class Updated(val connection: SavedConnection, val unsupported: Boolean = false) : UpdateOutcome
        data class Failed(val message: String) : UpdateOutcome
    }

    /**
     * Starts, keeps or stops the runtime for the active saved connection. A
     * change of id, endpoint, name or PIN state restarts the runtime so a
     * reconnect always uses the latest values.
     */
    fun activate(connection: SavedConnection?) {
        if (connection == null) {
            _active.value?.stop()
            _active.value = null
            activeSignature = null
            return
        }
        // A user stop parks background starts until the app is opened again.
        if (backgroundStop.isStopped) return
        val signature = "${connection.id}|${connection.baseUrl}|${connection.name}|${connection.pinSaved}"
        if (_active.value != null && activeSignature == signature) return
        _active.value?.stop()
        val runtime = HostConnection(
            connection = connection,
            pinProvider = { pinVault.get(connection.id) },
            http = http,
            scope = scope,
        )
        _active.value = runtime
        activeSignature = signature
        runtime.start()
    }

    fun reconnectActive() {
        _active.value?.retryNow()
    }

    /**
     * Foreground/network recovery for the visible connection. Unlike
     * [reconnectActive] this leaves an in-flight attempt and an intentional
     * auth stop alone; it only wakes a loop that is waiting out its backoff.
     */
    fun retryActiveIfOffline() {
        _active.value?.retryIfOffline()
    }

    /**
     * Starts or stops the single foreground alert service to match the saved
     * connections: it runs while at least one connection has alerts on and a
     * saved PIN. [resync] asks a running service to re-subscribe and repost
     * pending interactions (used after notification permission is granted).
     * After a complete stop this does nothing until the app is opened again.
     */
    fun syncAlertService(connections: List<SavedConnection>, resync: Boolean = false) {
        if (backgroundStop.isStopped) return
        if (AlertSettings.shouldRunService(connections)) {
            AlertServiceController.start(appContext, resync)
        } else {
            AlertServiceController.stop(appContext)
        }
    }

    /**
     * A chat became visible (opened from the chat list, a deep link, a new chat
     * or a notification while the app is in the foreground). Its posted alert
     * notifications are dismissed automatically, its pending interactions are
     * remembered as seen so alert resyncs cannot bring stale notifications back,
     * and notifications of every other chat stay untouched.
     */
    fun chatViewed(connectionId: String, sessionId: String) {
        AlertNotifications.chatViewed(appContext, connectionId, sessionId)
    }

    /**
     * The viewed chat left the screen (Back, another screen or the app went to
     * the background). Later new alerts for it notify normally again.
     */
    fun chatLeft(connectionId: String, sessionId: String) {
        AlertNotifications.chatLeft(appContext, connectionId, sessionId)
    }

    /**
     * Explicit Stop AgentLAN from the settings screen. The alert service runs
     * the complete stop (the same sequence as the Recents swipe); if that
     * command cannot be delivered the app stops the same work directly.
     */
    fun stopAgentLan() {
        if (AlertServiceController.requestStop(appContext)) return
        AlertServiceController.stop(appContext)
        AlertNotifications.cancelForeground(appContext)
        AlertNotifications.cancelAllPending(appContext)
        stopLocalRuntime()
        TaskCloser.finishTask(appContext)
    }

    /**
     * Stops the in-app runtime (the visible chat connection and its scope) and
     * parks background starts until the app is opened again. Called by the
     * alert service's complete stop for both the Recents swipe and the
     * explicit Stop AgentLAN action.
     */
    fun stopLocalRuntime() {
        backgroundStop.stop()
        activate(null)
        appScope.cancel()
        appScope = newScope()
    }

    /**
     * Called when the app is opened (cold start or returning to the
     * foreground): clears a previous stop and restores the active connection
     * and the alert service from the saved settings. Saved connections, PINs,
     * drafts, cache and settings are never touched by a stop.
     */
    fun restoreBackgroundWork(active: SavedConnection?, connections: List<SavedConnection>) {
        backgroundStop.onAppOpened()
        activate(active)
        syncAlertService(connections)
    }

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Verifies and saves a new connection. Supported harnesses are logged in
     * and the PIN is sealed into [PinVault]; an unknown harness is saved for
     * identification only (no PIN stored, no login, no chat attempted).
     */
    suspend fun addConnection(
        host: String,
        port: Int,
        pin: String,
        preferredName: String? = null,
    ): AddOutcome {
        connectionStore.ensureLoaded()
        val endpoint = LocalNetworkPolicy.parseEntry(host, port.toString()).endpoint
            ?: return AddOutcome.Failed("Use a private LAN address. Public and overlay addresses are not allowed.")
        return when (val outcome = connector.verify(endpoint.host, endpoint.port, pin)) {
            is ConnectionConnector.Outcome.Failed -> AddOutcome.Failed(outcome.message)
            is ConnectionConnector.Outcome.Unsupported -> {
                val current = connectionStore.state.value
                val existing = current.findByEndpoint(endpoint.host, endpoint.port)
                if (existing != null && existing.pinSaved) pinVault.remove(existing.id)
                val now = System.currentTimeMillis()
                val name = (preferredName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: existing?.name
                    ?: outcome.info.name.trim().ifEmpty { "AgentLAN host" }).take(128)
                val connection = SavedConnection(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = name,
                    host = endpoint.host,
                    port = endpoint.port,
                    harness = outcome.info.harness,
                    hostName = outcome.info.name,
                    pinSaved = false,
                    alertsEnabled = existing?.alertsEnabled ?: true,
                    lastUsedAt = now,
                    createdAt = existing?.createdAt ?: now,
                )
                connectionStore.upsert(connection, makeActive = true, now = now)
                AddOutcome.Added(connection, unsupported = true)
            }

            is ConnectionConnector.Outcome.Connected -> {
                val current = connectionStore.state.value
                val existing = current.findByEndpoint(endpoint.host, endpoint.port)
                val id = existing?.id ?: UUID.randomUUID().toString()
                val normalizedPin = PinRules.normalize(pin)
                if (normalizedPin == null) return AddOutcome.Failed("The PIN is six digits.")
                if (!pinVault.put(id, normalizedPin)) {
                    return AddOutcome.Failed("Could not store the PIN securely on this device.")
                }
                val now = System.currentTimeMillis()
                val name = (preferredName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: existing?.name
                    ?: outcome.info.name.trim().ifEmpty { "AgentLAN host" }).take(128)
                val connection = SavedConnection(
                    id = id,
                    name = name,
                    host = endpoint.host,
                    port = endpoint.port,
                    harness = outcome.info.harness,
                    hostName = outcome.info.name,
                    pinSaved = true,
                    alertsEnabled = existing?.alertsEnabled ?: true,
                    lastUsedAt = now,
                    createdAt = existing?.createdAt ?: now,
                )
                connectionStore.upsert(connection, makeActive = true, now = now)
                AddOutcome.Added(connection, unsupported = false)
            }
        }
    }

    /**
     * Edits a saved connection. A name-only change needs no network; an
     * endpoint or PIN change is re-verified against the host first, and the
     * new PIN is sealed only after the host accepts it. Duplicate endpoints
     * are rejected so the flat list stays unambiguous.
     */
    suspend fun updateConnection(
        id: String,
        name: String,
        host: String,
        port: Int,
        pin: String?,
        alertsEnabled: Boolean? = null,
    ): UpdateOutcome {
        connectionStore.ensureLoaded()
        val current = connectionStore.state.value.connections.firstOrNull { it.id == id }
            ?: return UpdateOutcome.Failed("That connection no longer exists.")
        val alerts = alertsEnabled ?: current.alertsEnabled
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return UpdateOutcome.Failed("Enter a name for this connection.")
        if (trimmedName.length > 128) return UpdateOutcome.Failed("Use at most 128 characters for the name.")
        val endpoint = LocalNetworkPolicy.parseEntry(host, port.toString()).endpoint
            ?: return UpdateOutcome.Failed("Use a private LAN address. Public and overlay addresses are not allowed.")
        val clash = connectionStore.state.value.connections.firstOrNull {
            it.id != id && it.host.equals(endpoint.host, ignoreCase = true) && it.port == endpoint.port
        }
        if (clash != null) return UpdateOutcome.Failed("Another saved connection already uses that address.")

        val endpointChanged = current.host != endpoint.host || current.port != endpoint.port
        val pinText = pin?.trim().orEmpty()
        val pinChanged = pinText.isNotEmpty()
        if (pinChanged && PinRules.validate(pinText) != null) {
            return UpdateOutcome.Failed(PinRules.validate(pinText) ?: "The PIN is six digits.")
        }
        if (!endpointChanged && !pinChanged) {
            val updated = connectionStore.updateById(id) {
                it.copy(name = trimmedName, host = endpoint.host, port = endpoint.port, alertsEnabled = alerts)
            }.connections.first { it.id == id }
            return UpdateOutcome.Updated(updated)
        }

        val effectivePin = if (pinChanged) PinRules.normalize(pinText) else pinVault.get(id)
        if (effectivePin == null) {
            return UpdateOutcome.Failed("Enter the 6-digit PIN for this host.")
        }
        return when (val outcome = connector.verify(endpoint.host, endpoint.port, effectivePin)) {
            is ConnectionConnector.Outcome.Failed -> UpdateOutcome.Failed(outcome.message)
            is ConnectionConnector.Outcome.Unsupported -> {
                pinVault.remove(id)
                val updated = connectionStore.updateById(id) {
                    it.copy(
                        name = trimmedName,
                        host = endpoint.host,
                        port = endpoint.port,
                        harness = outcome.info.harness,
                        hostName = outcome.info.name,
                        pinSaved = false,
                        alertsEnabled = alerts,
                    )
                }.connections.first { it.id == id }
                UpdateOutcome.Updated(updated, unsupported = true)
            }

            is ConnectionConnector.Outcome.Connected -> {
                if (pinChanged || !pinVault.has(id)) {
                    if (!pinVault.put(id, effectivePin)) {
                        return UpdateOutcome.Failed("Could not store the PIN securely on this device.")
                    }
                }
                val updated = connectionStore.updateById(id) {
                    it.copy(
                        name = trimmedName,
                        host = endpoint.host,
                        port = endpoint.port,
                        harness = outcome.info.harness,
                        hostName = outcome.info.name,
                        pinSaved = true,
                        alertsEnabled = alerts,
                    )
                }.connections.first { it.id == id }
                UpdateOutcome.Updated(updated)
            }
        }
    }

    /** Removes a saved connection and every local trace of it: sealed PIN and offline cache. */
    suspend fun removeConnection(id: String) {
        if (_active.value?.connection?.id == id) {
            _active.value?.stop()
        }
        connectionStore.remove(id)
        pinVault.remove(id)
        cache.clearConnection(id)
    }
}

/** Convenience for callers that only have a harness id: never hard-codes harness names in UI. */
fun harnessDisplayName(harness: String?): String {
    if (harness == null) return "AgentLAN host"
    if (!Protocol.isSupportedHarness(harness)) return "${harness.ifBlank { "Unknown" }} (not supported yet)"
    return Protocol.harnessLabel(harness)
}
