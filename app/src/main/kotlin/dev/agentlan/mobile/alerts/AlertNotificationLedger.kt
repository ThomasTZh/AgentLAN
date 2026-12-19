package dev.agentlan.mobile.alerts

/**
 * Index of the alert notifications that are currently posted, mapping each
 * notification id to the connection that owns it. The Android layer mirrors
 * this index into private storage so a complete background stop can withdraw
 * every pending approval, question, finished-run and error notification even
 * when the alert service was not running at the moment of the stop.
 *
 * Pure JVM state: no Android types, so every pending-alert rule is covered by
 * unit tests.
 */
class AlertNotificationLedger(initial: Map<Int, String> = emptyMap()) {
    private val owners = LinkedHashMap<Int, String>(initial)

    /** Records a newly posted alert notification; a re-post keeps one entry. */
    @Synchronized
    fun record(notificationId: Int, connectionId: String) {
        owners[notificationId] = connectionId
    }

    /** Forgets one notification; returns its owner when it was pending. */
    @Synchronized
    fun forget(notificationId: Int): String? = owners.remove(notificationId)

    @Synchronized
    fun connectionOf(notificationId: Int): String? = owners[notificationId]

    /** Notification ids owned by any of [connectionIds]. */
    @Synchronized
    fun idsFor(connectionIds: Set<String>): List<Int> =
        owners.filterValues { it in connectionIds }.keys.toList()

    /** Every pending notification id, oldest posted first. */
    @Synchronized
    fun pendingIds(): List<Int> = owners.keys.toList()

    @Synchronized
    fun pendingCount(): Int = owners.size

    /** A stable copy for persistence. */
    @Synchronized
    fun snapshot(): Map<Int, String> = LinkedHashMap(owners)

    /** Removes and returns every pending notification id. */
    @Synchronized
    fun clear(): List<Int> {
        val ids = owners.keys.toList()
        owners.clear()
        return ids
    }
}
