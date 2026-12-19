package dev.agentlan.mobile.discovery

/**
 * Pure state machine for one Wi-Fi discovery scan.
 *
 * Android's NsdManager delivers callbacks on arbitrary threads and rejects
 * concurrent resolves. [MdnsDiscovery] feeds the callbacks in here and follows
 * the returned [Step]/[ResolutionResult]; this class owns every reliability
 * rule so they are covered by JVM tests:
 *
 * - at most one resolve is in flight, and the next service is resolved only
 *   after the previous one resolved or failed;
 * - transient failures (`FAILURE_ALREADY_ACTIVE`, `FAILURE_INTERNAL_ERROR`)
 *   and resolutions without a usable private-LAN address are retried up to
 *   [maxResolveAttempts] times, then dropped;
 * - a resolution accepted by the LAN policy is stored by endpoint, replacing
 *   any previous endpoint of the same service instance;
 * - results are deduplicated by endpoint and sorted for display;
 * - a lost service removes its results, and a resolution that finishes after
 *   the service was lost is ignored;
 * - after [clear] every callback and pump is a no-op.
 *
 * No Android types here.
 */
class DiscoveryTracker(private val maxResolveAttempts: Int = 4) {

    /** A discovered service instance whose address still has to be resolved. */
    data class Service(
        val serviceName: String,
        val port: Int,
        val attributes: Map<String, ByteArray>,
    )

    /** What [MdnsDiscovery] should do next. */
    sealed interface Step {
        /** Resolve [service] now; report the outcome through the callback methods. */
        data class Resolve(val service: Service, val attempt: Int) : Step

        /** Nothing to resolve right now. */
        data object Idle : Step
    }

    /** Outcome of one resolve callback. */
    enum class ResolutionResult {
        /** A private-LAN endpoint was accepted; results changed and must be emitted. */
        ACCEPTED,

        /** Requeued for another resolve attempt. */
        RETRY,

        /** Attempts exhausted or non-retryable failure; the service is dropped. */
        DROPPED,

        /** The scan is closed or the service was lost while resolving. */
        IGNORED,
    }

    private val lock = Any()
    private val queue = ArrayDeque<Service>()
    private val attempts = HashMap<String, Int>()
    private var resolving: String? = null
    private val lostWhileResolving = HashSet<String>()
    private val found = LinkedHashMap<String, DiscoveredHost>()
    private var closed = false

    /**
     * Queues a service instance from `onServiceFound`. Duplicates, services
     * already queued or resolving, and services whose results are already shown
     * are ignored; a service lost while resolving is revived if it is found
     * again before the resolution callback arrives.
     */
    fun onServiceFound(service: Service) {
        synchronized(lock) {
            if (closed) return
            if (queue.any { it.serviceName == service.serviceName }) return
            if (found.values.any { it.serviceName == service.serviceName }) return
            lostWhileResolving.remove(service.serviceName)
            if (resolving == service.serviceName) return
            queue.addLast(service)
        }
    }

    /**
     * Removes a service that is no longer advertised. Returns true when the
     * visible results changed and must be emitted.
     */
    fun onServiceLost(serviceName: String): Boolean {
        synchronized(lock) {
            if (closed) return false
            queue.removeAll { it.serviceName == serviceName }
            attempts.remove(serviceName)
            if (resolving == serviceName) lostWhileResolving.add(serviceName)
            return found.values.removeAll { it.serviceName == serviceName }
        }
    }

    /**
     * Reports the resolved addresses for [service] (all addresses NSD returned,
     * in NSD order). [ResolutionResult.ACCEPTED] means results changed; the
     * caller emits [results]. A resolution without a usable address is treated
     * like a transient failure.
     *
     * On Android 13+ `onServiceFound` carries only the instance name/type, so
     * the found [Service] can have port 0 and empty TXT attributes. The
     * resolved service info is authoritative: pass its name, port and
     * attributes here and the candidate is built from those, falling back to
     * the found values only when the resolved field is empty/zero (legacy
     * hosts that populated them at discovery time).
     */
    fun onResolved(
        service: Service,
        addresses: List<String?>,
        resolvedName: String = service.serviceName,
        resolvedPort: Int = service.port,
        resolvedAttributes: Map<String, ByteArray> = service.attributes,
    ): ResolutionResult {
        synchronized(lock) {
            if (closed) return ResolutionResult.IGNORED
            if (resolving == service.serviceName) resolving = null
            if (lostWhileResolving.remove(service.serviceName)) {
                attempts.remove(service.serviceName)
                return ResolutionResult.IGNORED
            }
            val candidateName = resolvedName.takeIf { it.isNotBlank() } ?: service.serviceName
            val candidatePort = resolvedPort.takeIf { it > 0 } ?: service.port
            val candidateAttributes = resolvedAttributes.takeIf { it.isNotEmpty() } ?: service.attributes
            val candidate = DiscoveryParser.candidate(candidateName, addresses, candidatePort, candidateAttributes)
            val host = candidate.host
            if (host != null) {
                found.values.removeAll { it.serviceName == service.serviceName }
                found[host.endpointKey] = host
                attempts.remove(service.serviceName)
                return ResolutionResult.ACCEPTED
            }
            return retryOrDropLocked(service)
        }
    }

    /**
     * Reports a failed resolve. [retryable] is true for transient NSD codes
     * (`FAILURE_ALREADY_ACTIVE`, `FAILURE_INTERNAL_ERROR`).
     */
    fun onResolveFailed(service: Service, retryable: Boolean): ResolutionResult {
        synchronized(lock) {
            if (closed) return ResolutionResult.IGNORED
            if (resolving == service.serviceName) resolving = null
            if (lostWhileResolving.remove(service.serviceName)) {
                attempts.remove(service.serviceName)
                return ResolutionResult.IGNORED
            }
            if (!retryable) {
                attempts.remove(service.serviceName)
                return ResolutionResult.DROPPED
            }
            return retryOrDropLocked(service)
        }
    }

    /** Returns the next service to resolve, one at a time, or [Step.Idle]. */
    fun pump(): Step {
        synchronized(lock) {
            if (closed || resolving != null) return Step.Idle
            while (queue.isNotEmpty()) {
                val next = queue.removeFirst()
                if (found.values.any { it.serviceName == next.serviceName }) continue
                resolving = next.serviceName
                val attempt = (attempts[next.serviceName] ?: 0) + 1
                attempts[next.serviceName] = attempt
                return Step.Resolve(next, attempt)
            }
            return Step.Idle
        }
    }

    /** Visible results sorted for display; a stable snapshot for emission. */
    fun results(): List<DiscoveredHost> = synchronized(lock) {
        found.values.sortedWith(compareBy({ it.displayName.lowercase() }, { it.host }))
    }

    /** Cancels the scan; further callbacks and pumps do nothing. */
    fun clear() {
        synchronized(lock) {
            closed = true
            queue.clear()
            attempts.clear()
            resolving = null
            lostWhileResolving.clear()
            found.clear()
        }
    }

    private fun retryOrDropLocked(service: Service): ResolutionResult {
        val tries = attempts[service.serviceName] ?: 1
        return if (tries < maxResolveAttempts) {
            queue.addFirst(service)
            ResolutionResult.RETRY
        } else {
            attempts.remove(service.serviceName)
            ResolutionResult.DROPPED
        }
    }
}
