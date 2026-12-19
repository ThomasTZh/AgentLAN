package dev.agentlan.mobile.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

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
    ): CandidateResult {
        val txt = parseTxt(attributes)
        if (txt.version != null && txt.version != Protocol.VERSION.toString()) {
            return CandidateResult(error = "That host uses AgentLAN protocol ${txt.version}, which this app does not support.")
        }
        val hostResult = LocalNetworkPolicy.normalizeHost(hostAddress.orEmpty())
        val host = hostResult.host ?: return CandidateResult(
            error = hostResult.error ?: "That discovered host is not on the local network.",
        )
        if (port !in 1..65535) {
            return CandidateResult(error = "That discovered host has an invalid port.")
        }
        val fallbackName = instanceName(serviceName)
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
}

/**
 * Wi-Fi discovery through Android's NsdManager for `_agentlan._tcp`. Discovery
 * only yields a host and port (plus TXT hints); the connect flow fetches
 * `/info` to confirm harness and display name before saving a connection.
 *
 * The returned flow emits an updated, deduplicated list whenever a service is
 * resolved or lost, and finishes after [timeoutMs] or when its collector stops.
 * Resolutions are serialized because NsdManager rejects concurrent resolves.
 */
class MdnsDiscovery(context: Context) {
    private val appContext = context.applicationContext

    fun discover(timeoutMs: Long = 6_000L): Flow<List<DiscoveredHost>> = callbackFlow {
        val provider = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (provider == null) {
            close(IllegalStateException("Wi-Fi discovery is not available on this device."))
            return@callbackFlow
        }
        val found = LinkedHashMap<String, DiscoveredHost>()
        val pending = ArrayDeque<NsdServiceInfo>()
        val attempts = HashMap<String, Int>()
        var resolving = false
        var oldStyle = false

        fun emitList() {
            trySend(found.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.host })))
        }

        lateinit var pump: () -> Unit

        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                resolving = false
                oldStyle = false
                val key = serviceInfo.serviceName ?: "?"
                val tries = (attempts[key] ?: 0) + 1
                attempts[key] = tries
                if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && tries < 4) {
                    pending.addLast(serviceInfo)
                    // Retry shortly after the other resolve finishes.
                }
                pump()
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                resolving = false
                oldStyle = false
                val address = runCatching { serviceInfo.host?.hostAddress }.getOrNull()
                val parsed = DiscoveryParser.candidate(
                    serviceName = serviceInfo.serviceName ?: "AgentLAN host",
                    hostAddress = address,
                    port = serviceInfo.port,
                    attributes = runCatching { serviceInfo.attributes }.getOrNull().orEmpty(),
                )
                val host = parsed.host
                if (host != null) {
                    found[host.endpointKey] = host
                    emitList()
                }
                pump()
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                oldStyle = false
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val type = runCatching { serviceInfo.serviceType }.getOrNull().orEmpty().lowercase()
                if (type.isNotEmpty() && !type.startsWith("_agentlan._tcp")) return
                pending.addLast(serviceInfo)
                pump()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName ?: return
                val removed = found.entries.filter { it.value.serviceName == name }.map { it.key }
                if (removed.isNotEmpty()) {
                    removed.forEach { found.remove(it) }
                    emitList()
                }
            }

            override fun onDiscoveryStopped(serviceName: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                close(IllegalStateException(discoveryError(errorCode)))
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        @Suppress("DEPRECATION")
        pump = pump@{
            if (resolving || pending.isEmpty()) {
                emitList()
                return@pump
            }
            val next = pending.removeFirst()
            resolving = true
            oldStyle = true
            try {
                provider.resolveService(next, resolveListener)
            } catch (_: Exception) {
                resolving = false
                oldStyle = false
                // Drop the item; a later discovery event will offer it again.
                pump()
            }
        }

        try {
            provider.discoverServices(DiscoveryParser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        } catch (_: Exception) {
            close(IllegalStateException("Wi-Fi discovery could not start."))
            return@callbackFlow
        }

        val timer = launch {
            delay(timeoutMs)
            close()
        }

        awaitClose {
            timer.cancel()
            runCatching { provider.stopServiceDiscovery(discoveryListener) }
        }
    }

    private fun discoveryError(code: Int): String = when (code) {
        NsdManager.FAILURE_INTERNAL_ERROR -> "Wi-Fi discovery failed. Check that Wi-Fi is on and try again."
        NsdManager.FAILURE_ALREADY_ACTIVE -> "Wi-Fi discovery is already running."
        NsdManager.FAILURE_MAX_LIMIT -> "Too many discovery requests are open. Try again in a moment."
        else -> "Wi-Fi discovery could not start (code $code)."
    }
}
