package dev.agentlan.mobile.alerts

/**
 * Who owns one posted alert notification: the connection, the chat session
 * (null for host-level errors) and the stable notification key. The session and
 * key let the ledger withdraw exactly one chat's notifications when that chat
 * is viewed and remember its dismissed pending interactions.
 */
data class AlertOwner(
    val connectionId: String,
    val sessionId: String? = null,
    val notificationKey: String? = null,
)

/**
 * Index of the alert notifications that are currently posted, mapping each
 * notification id to the connection (and chat session and key) that owns it.
 * The Android layer mirrors this index into private storage so a complete
 * background stop can withdraw every pending approval, question, finished-run
 * and error notification even when the alert service was not running at the
 * moment of the stop, and so viewing one chat can withdraw only that chat's
 * notifications.
 *
 * Pure JVM state: no Android types, so every pending-alert rule is covered by
 * unit tests.
 */
class AlertNotificationLedger(initial: Map<Int, String> = emptyMap()) {
    private val owners = LinkedHashMap<Int, AlertOwner>()

    init {
        for ((id, connectionId) in initial) owners[id] = AlertOwner(connectionId)
    }

    /** Records a newly posted alert notification; a re-post keeps one entry. */
    @Synchronized
    fun record(notificationId: Int, connectionId: String) {
        owners[notificationId] = AlertOwner(connectionId)
    }

    /** Records a chat notification with its session and stable key; a re-post replaces the owner. */
    @Synchronized
    fun record(
        notificationId: Int,
        connectionId: String,
        sessionId: String?,
        notificationKey: String? = null,
    ) {
        owners[notificationId] = AlertOwner(
            connectionId = connectionId,
            sessionId = sessionId?.takeIf { it.isNotBlank() },
            notificationKey = notificationKey,
        )
    }

    /** Forgets one notification; returns its full owner when it was pending. */
    @Synchronized
    fun remove(notificationId: Int): AlertOwner? = owners.remove(notificationId)

    /** Forgets one notification; returns its owner's connection when it was pending. */
    @Synchronized
    fun forget(notificationId: Int): String? = owners.remove(notificationId)?.connectionId

    @Synchronized
    fun ownerOf(notificationId: Int): AlertOwner? = owners[notificationId]

    @Synchronized
    fun connectionOf(notificationId: Int): String? = owners[notificationId]?.connectionId

    /** Notification ids owned by any of [connectionIds]. */
    @Synchronized
    fun idsFor(connectionIds: Set<String>): List<Int> =
        owners.filterValues { it.connectionId in connectionIds }.keys.toList()

    /** Notification ids owned by one chat session of one connection. */
    @Synchronized
    fun idsForChat(connectionId: String, sessionId: String): List<Int> =
        owners.filterValues { it.connectionId == connectionId && it.sessionId == sessionId }.keys.toList()

    /**
     * Removes and returns every notification owned by one chat session.
     * Notifications of other chats, other connections and host-level alerts
     * (no session) are never touched.
     */
    @Synchronized
    fun clearChat(connectionId: String, sessionId: String): List<Pair<Int, AlertOwner>> {
        val matching = owners.filter { (_, owner) ->
            owner.connectionId == connectionId && owner.sessionId == sessionId
        }
        val removed = matching.entries.map { it.key to it.value }
        for ((id, _) in removed) owners.remove(id)
        return removed
    }

    /** Every pending notification id, oldest posted first. */
    @Synchronized
    fun pendingIds(): List<Int> = owners.keys.toList()

    @Synchronized
    fun pendingCount(): Int = owners.size

    /** A stable connection map for persistence and older callers. */
    @Synchronized
    fun snapshot(): Map<Int, String> {
        val copy = LinkedHashMap<Int, String>()
        for ((id, owner) in owners) copy[id] = owner.connectionId
        return copy
    }

    /** A stable owner copy (connection, session, key) for persistence. */
    @Synchronized
    fun ownerSnapshot(): Map<Int, AlertOwner> = LinkedHashMap(owners)

    /** Removes and returns every pending notification id. */
    @Synchronized
    fun clear(): List<Int> {
        val ids = owners.keys.toList()
        owners.clear()
        return ids
    }
}
