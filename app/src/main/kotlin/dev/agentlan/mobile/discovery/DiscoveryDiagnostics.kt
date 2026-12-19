package dev.agentlan.mobile.discovery

import android.util.Log

/**
 * Fixed, sanitized discovery events. Each event is a constant token; dynamic
 * values are limited to numeric NSD error codes and small counts. Service
 * names, host names, IP addresses, ports, PINs and cookies are never part of a
 * diagnostics event.
 */
enum class DiscoveryEvent(val wire: String) {
    PROVIDER_UNAVAILABLE("provider_unavailable"),
    WIFI_NETWORK_SELECTED("wifi_network_selected"),
    WIFI_NETWORK_MISSING("wifi_network_missing"),
    NETWORK_DISCOVERY_FAILED("network_discovery_failed"),
    MULTICAST_LOCK_ACQUIRED("multicast_lock_acquired"),
    MULTICAST_LOCK_UNAVAILABLE("multicast_lock_unavailable"),
    DISCOVERY_STARTED("discovery_started"),
    DISCOVERY_START_FAILED("discovery_start_failed"),
    DISCOVERY_STOPPED("discovery_stopped"),
    DISCOVERY_STOP_FAILED("discovery_stop_failed"),
    DISCOVERY_TIMEOUT("discovery_timeout"),
    SERVICE_FOUND("service_found"),
    SERVICE_LOST("service_lost"),
    SERVICE_IGNORED("service_ignored"),
    RESOLVE_STARTED("resolve_started"),
    RESOLVE_ACCEPTED("resolve_accepted"),
    RESOLVE_RETRY("resolve_retry"),
    RESOLVE_DROPPED("resolve_dropped"),
    RESOLVE_IGNORED("resolve_ignored"),
    RESOLVE_FAILED("resolve_failed"),
    RESULT_REJECTED("result_rejected"),
}

/**
 * Sanitized diagnostics for Wi-Fi discovery.
 *
 * Only fixed event tokens, numeric NSD error codes and small counts are
 * recorded, so nothing private can reach logcat: no service or host names, no
 * IP addresses, no ports, no PINs or cookies. This is the app's single logging
 * call site; SourceSecretsTest keeps every other main source free of logging.
 * Inspect with `adb logcat -s AgentLANDiscovery`.
 */
object DiscoveryDiagnostics {
    const val TAG = "AgentLANDiscovery"
    private const val MAX_EVENTS = 100
    private val events = ArrayDeque<String>()
    private val lock = Any()

    /** Pure, sanitized line format; covered by unit tests. */
    fun format(event: DiscoveryEvent, code: Int? = null, count: Int? = null): String {
        val parts = ArrayList<String>(3)
        parts.add("event=${event.wire}")
        if (code != null) parts.add("code=$code")
        if (count != null) parts.add("count=$count")
        return parts.joinToString(" ")
    }

    /** Records one sanitized event and writes it to logcat under [TAG]. */
    fun record(event: DiscoveryEvent, code: Int? = null, count: Int? = null) {
        val line = format(event, code, count)
        synchronized(lock) {
            if (events.size >= MAX_EVENTS) events.removeFirst()
            events.addLast(line)
        }
        runCatching { Log.i(TAG, line) }
    }

    /** Recent sanitized events, oldest first; for tests and in-process diagnostics. */
    fun snapshot(): List<String> = synchronized(lock) { events.toList() }

    fun clear() {
        synchronized(lock) { events.clear() }
    }
}
