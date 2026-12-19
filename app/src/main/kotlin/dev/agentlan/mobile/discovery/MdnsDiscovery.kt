package dev.agentlan.mobile.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.agentlan.mobile.net.LocalNetworkPolicy
import dev.agentlan.mobile.proto.Protocol
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/** A host found on the local network via mDNS `_agentlan._tcp`. */
data class DiscoveredHost(
    val host: String,
    val port: Int,
    val serviceName: String,
    val displayName: String,
    val harnessHint: String?,
) {
    val baseUrl: String get() = LocalNetworkPolicy.baseUrl(host, port)
    val endpointKey: String get() = "${host.lowercase()}:$port"
}

/** TXT hints from the mDNS record. The client still confirms via `GET /info` before saving. */
data class TxtRecord(
    val version: String? = null,
    val harness: String? = null,
    val name: String? = null,
)

/**
 * Pure parsing and validation for discovery results. Kept free of Android
 * classes so every rule (TXT parsing, LAN-only policy, public-address
 * rejection, dedupe keys) is covered by JVM unit tests.
 */
object DiscoveryParser {
    const val SERVICE_TYPE = Protocol.SERVICE_TYPE
    private const val INSTANCE_SUFFIX = "._agentlan._tcp.local."

    data class CandidateResult(val host: DiscoveredHost? = null, val error: String? = null) {
        val ok: Boolean get() = host != null
    }

    /** TXT keys are UTF-8 bytes per DNS-SD; all three keys are hints and optional on read. */
    fun parseTxt(attributes: Map<String, ByteArray>): TxtRecord {
        fun value(key: String): String? {
            val bytes = attributes[key] ?: return null
            val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: return null
            val cleaned = text.trim { it.isWhitespace() || it == '\u0000' }
            return cleaned.takeIf { it.isNotEmpty() }
        }
        val version = value("version")?.takeIf { it.all { ch -> ch.isDigit() && ch.code < 128 } }
        val harness = value("harness")?.takeIf { Protocol.HARNESS_PATTERN.matches(it) }
        val name = value("name")?.takeIf { it.length <= 128 }
        return TxtRecord(version = version, harness = harness, name = name)
    }

    /** Strips the `_agentlan._tcp.local` suffix from a service instance name, if present. */
    fun instanceName(serviceName: String): String {
        val trimmed = serviceName.trim()
        val lower = trimmed.lowercase()
        val cut = if (lower.endsWith(INSTANCE_SUFFIX)) {
            trimmed.substring(0, trimmed.length - INSTANCE_SUFFIX.length)
        } else {
            val marker = lower.indexOf("._agentlan._tcp")
            if (marker > 0) trimmed.substring(0, marker) else trimmed
        }
        return cut.trim().ifEmpty { "AgentLAN host" }
    }

    /**
     * Builds a candidate from one resolved mDNS service. The address is checked
     * with the same private-LAN policy as manual entry, so a public address
     * returned by discovery is rejected before the app probes `/info`.
     */
    fun candidate(
        serviceName: String,
        hostAddress: String?,
        port: Int,
        attributes: Map<String, ByteArray>,
    ): CandidateResult = candidate(serviceName, listOf(hostAddress), port, attributes)

    /**
     * Builds a candidate from every address NSD resolved for one service. The
     * protocol version and port are validated once; the first address accepted
     * by the LAN policy wins. IPv4 literals are tried first because the v1
     * hosts advertise A records only, but a phone may receive a link-local
     * IPv6 address alongside them.
     */
    fun candidate(
        serviceName: String,
        hostAddresses: List<String?>,
        port: Int,
        attributes: Map<String, ByteArray>,
    ): CandidateResult {
        val txt = parseTxt(attributes)
        if (txt.version != null && txt.version != Protocol.VERSION.toString()) {
            return CandidateResult(error = "That host uses AgentLAN protocol ${txt.version}, which this app does not support.")
        }
        if (port !in 1..65535) {
            return CandidateResult(error = "That discovered host has an invalid port.")
        }
        val fallbackName = instanceName(serviceName)
        val ordered = hostAddresses.sortedBy { address -> if (address.orEmpty().contains('.')) 0 else 1 }
        var firstError: String? = null
        for (address in ordered) {
            val hostResult = LocalNetworkPolicy.normalizeHost(address.orEmpty())
            val host = hostResult.host
            if (host == null) {
                if (firstError == null) {
                    firstError = hostResult.error ?: "That discovered host is not on the local network."
                }
                continue
            }
            return CandidateResult(
                host = DiscoveredHost(
                    host = host,
                    port = port,
                    serviceName = serviceName,
                    displayName = txt.name?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackName,
                    harnessHint = txt.harness,
                ),
            )
        }
        return CandidateResult(error = firstError ?: "That discovered host is not on the local network.")
    }
}

/**
 * Wi-Fi discovery through Android's NsdManager for `_agentlan._tcp`. Discovery
 * only yields a host and port (plus TXT hints); the connect flow fetches
 * `/info` to confirm harness and display name before saving a connection.
 *
 * Reliability rules shared with the JVM tests live in [DiscoveryParser] and
 * [DiscoveryTracker]: one resolution in flight at a time, bounded retries for
 * transient NSD failures, deduplicated results keyed by endpoint, results
 * replaced when a service's address changes and all results withdrawn when a
 * service is lost. This Android layer binds discovery to the Wi-Fi network on
 * API 33+, holds a multicast lock for the lifetime of the scan, uses the
 * Executor-based NSD callbacks on API 33+ and always stops discovery and
 * releases the lock when the collector leaves or the timeout expires.
 *
 * The returned flow emits an updated list whenever a service resolves or is
 * lost, and finishes after [timeoutMs] or when its collector is cancelled.
 */
class MdnsDiscovery(context: Context) {
    private val appContext = context.applicationContext

    fun discover(timeoutMs: Long = 6_000L): Flow<List<DiscoveredHost>> = callbackFlow {
        val provider = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (provider == null) {
            DiscoveryDiagnostics.record(DiscoveryEvent.PROVIDER_UNAVAILABLE)
            close(IllegalStateException("Wi-Fi discovery is not available on this device."))
            return@callbackFlow
        }
        val tracker = DiscoveryTracker()
        val lock = Any()
        var closed = false
        var resolvingService: DiscoveryTracker.Service? = null
        val serviceInfos = HashMap<String, NsdServiceInfo>()
        val executor = ContextCompat.getMainExecutor(appContext)
        val multicastLock = acquireMulticastLock()
        DiscoveryDiagnostics.record(
            if (multicastLock != null) DiscoveryEvent.MULTICAST_LOCK_ACQUIRED else DiscoveryEvent.MULTICAST_LOCK_UNAVAILABLE,
        )

        fun emitResults() {
            if (synchronized(lock) { closed }) return
            trySend(tracker.results())
        }

        @Suppress("DEPRECATION")
        fun hostAddresses(info: NsdServiceInfo): List<String?> {
            val addresses = if (Build.VERSION.SDK_INT >= 34) {
                runCatching { info.hostAddresses }.getOrNull().orEmpty()
            } else {
                listOfNotNull(runCatching { info.host }.getOrNull())
            }
            return addresses.mapNotNull { address -> runCatching { address.hostAddress }.getOrNull() }
        }

        @Suppress("DEPRECATION")
        fun resolveOnProvider(info: NsdServiceInfo, listener: NsdManager.ResolveListener) {
            if (Build.VERSION.SDK_INT >= 33) {
                provider.resolveService(info, executor, listener)
            } else {
                provider.resolveService(info, listener)
            }
        }

        lateinit var pump: () -> Unit

        var networkBound = false
        var activeListener: NsdManager.DiscoveryListener? = null

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                val service = synchronized(lock) {
                    val current = resolvingService
                    resolvingService = null
                    current
                }
                if (service == null) {
                    DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_IGNORED)
                    return
                }
                val retryable = errorCode == NsdManager.FAILURE_INTERNAL_ERROR ||
                    errorCode == NsdManager.FAILURE_ALREADY_ACTIVE
                when (tracker.onResolveFailed(service, retryable)) {
                    DiscoveryTracker.ResolutionResult.RETRY ->
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_RETRY, code = errorCode)

                    DiscoveryTracker.ResolutionResult.DROPPED ->
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_DROPPED, code = errorCode)

                    DiscoveryTracker.ResolutionResult.IGNORED ->
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_IGNORED, code = errorCode)

                    DiscoveryTracker.ResolutionResult.ACCEPTED -> Unit
                }
                pump()
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val service = synchronized(lock) {
                    val current = resolvingService
                    resolvingService = null
                    current
                }
                if (service == null) {
                    DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_IGNORED)
                    return
                }
                val addresses = hostAddresses(serviceInfo)
                // Android 13+ onServiceFound carries only name/type (port 0,
                // empty attributes); the resolved service info is authoritative
                // for the endpoint port and TXT attributes.
                val resolvedName = runCatching { serviceInfo.serviceName }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: service.serviceName
                val resolvedPort = runCatching { serviceInfo.port }.getOrDefault(0)
                val resolvedAttributes = runCatching { serviceInfo.attributes }.getOrNull().orEmpty()
                when (
                    tracker.onResolved(
                        service = service,
                        addresses = addresses,
                        resolvedName = resolvedName,
                        resolvedPort = resolvedPort,
                        resolvedAttributes = resolvedAttributes,
                    )
                ) {
                    DiscoveryTracker.ResolutionResult.ACCEPTED -> {
                        DiscoveryDiagnostics.record(
                            DiscoveryEvent.RESOLVE_ACCEPTED,
                            count = tracker.results().size,
                        )
                        emitResults()
                    }

                    DiscoveryTracker.ResolutionResult.RETRY ->
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_RETRY, count = addresses.size)

                    DiscoveryTracker.ResolutionResult.DROPPED -> {
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESULT_REJECTED, count = addresses.size)
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_DROPPED, count = addresses.size)
                    }

                    DiscoveryTracker.ResolutionResult.IGNORED ->
                        DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_IGNORED)
                }
                pump()
            }
        }

        fun makeDiscoveryListener(fallbackAllowed: Boolean): NsdManager.DiscoveryListener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {
                    DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_STARTED)
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (synchronized(lock) { closed }) return
                    val type = runCatching { serviceInfo.serviceType }.getOrNull().orEmpty().lowercase()
                    if (type.isNotEmpty() && !type.startsWith("_agentlan._tcp")) {
                        DiscoveryDiagnostics.record(DiscoveryEvent.SERVICE_IGNORED)
                        return
                    }
                    val name = runCatching { serviceInfo.serviceName }.getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "AgentLAN host"
                    val port = runCatching { serviceInfo.port }.getOrDefault(0)
                    val attributes = runCatching { serviceInfo.attributes }.getOrNull().orEmpty()
                    synchronized(lock) { serviceInfos[name] = serviceInfo }
                    tracker.onServiceFound(
                        DiscoveryTracker.Service(
                            serviceName = name,
                            port = port,
                            attributes = attributes,
                        ),
                    )
                    DiscoveryDiagnostics.record(DiscoveryEvent.SERVICE_FOUND)
                    pump()
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    if (synchronized(lock) { closed }) return
                    val name = runCatching { serviceInfo.serviceName }.getOrNull() ?: return
                    synchronized(lock) { serviceInfos.remove(name) }
                    val changed = tracker.onServiceLost(name)
                    DiscoveryDiagnostics.record(DiscoveryEvent.SERVICE_LOST)
                    if (changed) emitResults()
                }

                override fun onDiscoveryStopped(serviceName: String) {
                    DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_STOPPED)
                }

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    // The Wi-Fi-network-bound NSD call can fail on some devices;
                    // retry once with the legacy (default-network) discovery
                    // before surfacing the mapped failure.
                    val tryFallback = synchronized(lock) {
                        if (fallbackAllowed && networkBound && !closed) {
                            networkBound = false
                            true
                        } else {
                            false
                        }
                    }
                    if (tryFallback) {
                        DiscoveryDiagnostics.record(DiscoveryEvent.NETWORK_DISCOVERY_FAILED, code = errorCode)
                        runCatching { provider.stopServiceDiscovery(this) }
                        val fallback = makeDiscoveryListener(fallbackAllowed = false)
                        synchronized(lock) { activeListener = fallback }
                        val started = runCatching {
                            provider.discoverServices(
                                DiscoveryParser.SERVICE_TYPE,
                                NsdManager.PROTOCOL_DNS_SD,
                                fallback,
                            )
                        }.isSuccess
                        if (started) return
                    }
                    synchronized(lock) { closed = true }
                    DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_START_FAILED, code = errorCode)
                    close(IllegalStateException(DiscoveryErrors.startFailure(errorCode)))
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_STOP_FAILED, code = errorCode)
                }
            }

        val discoveryListener = makeDiscoveryListener(fallbackAllowed = true)
        synchronized(lock) { activeListener = discoveryListener }

        pump = pump@{
            while (true) {
                val step = synchronized(lock) {
                    if (closed) return@pump
                    val next = tracker.pump()
                    if (next is DiscoveryTracker.Step.Resolve) resolvingService = next.service
                    next
                }
                if (step !is DiscoveryTracker.Step.Resolve) return@pump
                val service = step.service
                val info = synchronized(lock) {
                    serviceInfos[service.serviceName] ?: NsdServiceInfo().apply {
                        serviceName = service.serviceName
                        serviceType = DiscoveryParser.SERVICE_TYPE
                        port = service.port
                    }
                }
                DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_STARTED, count = step.attempt)
                val started = runCatching { resolveOnProvider(info, resolveListener) }.isSuccess
                if (started) return@pump
                synchronized(lock) { resolvingService = null }
                tracker.onResolveFailed(service, retryable = false)
                DiscoveryDiagnostics.record(DiscoveryEvent.RESOLVE_FAILED, count = step.attempt)
                // A resolve that cannot even be started is dropped; try the next service.
            }
        }

        val network = if (Build.VERSION.SDK_INT >= 33) preferredWifiNetwork() else null
        var networkStarted = false
        if (Build.VERSION.SDK_INT >= 33 && network != null) {
            DiscoveryDiagnostics.record(DiscoveryEvent.WIFI_NETWORK_SELECTED)
            networkStarted = runCatching {
                provider.discoverServices(
                    DiscoveryParser.SERVICE_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    network,
                    executor,
                    discoveryListener,
                )
            }.isSuccess
            if (networkStarted) {
                synchronized(lock) { networkBound = true }
            } else {
                DiscoveryDiagnostics.record(DiscoveryEvent.NETWORK_DISCOVERY_FAILED)
            }
        } else if (Build.VERSION.SDK_INT >= 33) {
            DiscoveryDiagnostics.record(DiscoveryEvent.WIFI_NETWORK_MISSING)
        }
        if (!networkStarted) {
            val started = runCatching {
                provider.discoverServices(DiscoveryParser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            }.isSuccess
            if (!started) {
                synchronized(lock) { closed = true }
                DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_START_FAILED)
                releaseMulticastLock(multicastLock)
                close(IllegalStateException("Wi-Fi discovery could not start."))
                return@callbackFlow
            }
        }

        val timer = launch {
            delay(timeoutMs)
            DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_TIMEOUT)
            close()
        }

        awaitClose {
            synchronized(lock) { closed = true }
            tracker.clear()
            timer.cancel()
            synchronized(lock) { activeListener }?.let { listener ->
                runCatching { provider.stopServiceDiscovery(listener) }
            }
            releaseMulticastLock(multicastLock)
            DiscoveryDiagnostics.record(DiscoveryEvent.DISCOVERY_STOPPED)
        }
    }

    /** The Wi-Fi network discovery runs on; the active one when it is Wi-Fi, else the first Wi-Fi network. */
    private fun preferredWifiNetwork(): Network? = runCatching {
        val manager = appContext.getSystemService(ConnectivityManager::class.java) ?: return@runCatching null
        fun isWifi(network: Network): Boolean =
            manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        val active = manager.activeNetwork
        if (active != null && isWifi(active)) return@runCatching active
        manager.allNetworks.firstOrNull { isWifi(it) }
    }.getOrNull()

    /** Held only for the lifetime of one scan so multicast mDNS answers are not filtered. */
    private fun acquireMulticastLock(): WifiManager.MulticastLock? = runCatching {
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return@runCatching null
        wifi.createMulticastLock("agentlan-discovery").apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        if (lock == null) return
        runCatching { if (lock.isHeld) lock.release() }
    }
}
