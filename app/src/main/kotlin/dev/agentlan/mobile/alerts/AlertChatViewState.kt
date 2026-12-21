package dev.agentlan.mobile.alerts

/**
 * Process-wide state shared by the foreground app and the alert engine:
 *
 * - [enterChat]/[leaveChat] track the one chat visible in the foreground, so
 *   notifications for that chat are dismissed instead of posted while it is on
 *   screen (and returning to the app clears any that arrived meanwhile);
 * - dismissed interaction notification keys remember pending approvals and
 *   questions the user has already seen by viewing the chat. A dismissed
 *   pending interaction is not posted again by later `alerts.watch` resyncs,
 *   reconnect snapshots or service restarts until it is resolved or disappears
 *   from an authoritative snapshot. New interactions in the same chat notify
 *   normally once the chat is no longer viewed.
 *
 * Pure JVM state (no Android types). Persistence is injected through
 * [initialDismissed] and [onDismissedChanged]; the Android layer stores the
 * dismissed keys in private preferences.
 */
class AlertChatViewState(
    initialDismissed: Set<String> = emptySet(),
    private val onDismissedChanged: () -> Unit = {},
) {
    private val lock = Any()
    private var viewedConnectionId: String? = null
    private var viewedSessionId: String? = null
    private val dismissed = LinkedHashSet<String>()

    init {
        dismissed.addAll(initialDismissed)
    }

    /** The foreground chat on screen is now [connectionId]/[sessionId]. */
    fun enterChat(connectionId: String, sessionId: String) {
        synchronized(lock) {
            viewedConnectionId = connectionId
            viewedSessionId = sessionId
        }
    }

    /** The chat left the screen; only clears the mark when it is still that chat. */
    fun leaveChat(connectionId: String, sessionId: String) {
        synchronized(lock) {
            if (viewedConnectionId == connectionId && viewedSessionId == sessionId) {
                viewedConnectionId = null
                viewedSessionId = null
            }
        }
    }

    fun clearView() {
        synchronized(lock) {
            viewedConnectionId = null
            viewedSessionId = null
        }
    }

    fun viewedChat(): Pair<String, String>? = synchronized(lock) {
        val connectionId = viewedConnectionId ?: return@synchronized null
        val sessionId = viewedSessionId ?: return@synchronized null
        connectionId to sessionId
    }

    fun isViewed(connectionId: String, sessionId: String?): Boolean = synchronized(lock) {
        sessionId != null && viewedConnectionId == connectionId && viewedSessionId == sessionId
    }

    fun isDismissed(notificationKey: String): Boolean = synchronized(lock) {
        notificationKey in dismissed
    }

    /** Marks interaction keys as seen by viewing; returns the newly added keys. */
    fun dismiss(keys: Collection<String>): List<String> {
        val added: List<String>
        synchronized(lock) {
            added = keys.filter { dismissed.add(it) }
        }
        if (added.isNotEmpty()) onDismissedChanged()
        return added
    }

    fun dismiss(notificationKey: String): Boolean = dismiss(listOf(notificationKey)).isNotEmpty()

    fun forget(notificationKeys: Collection<String>) {
        var changed = false
        synchronized(lock) {
            for (key in notificationKeys) changed = dismissed.remove(key) || changed
        }
        if (changed) onDismissedChanged()
    }

    fun forget(notificationKey: String) {
        forget(listOf(notificationKey))
    }

    /**
     * Keeps the dismissed interactions of [connectionId] that are still pending
     * in a fresh authoritative snapshot [pendingKeys] and drops the rest (they
     * were resolved or disappeared while offline). Dismissed entries of other
     * connections are never touched.
     */
    fun retainPending(connectionId: String, pendingKeys: Set<String>) {
        val prefix = AlertKeys.interactionPrefix(connectionId)
        var changed = false
        synchronized(lock) {
            val stale = dismissed.filter { it.startsWith(prefix) && it !in pendingKeys }
            if (stale.isNotEmpty()) {
                dismissed.removeAll(stale.toSet())
                changed = true
            }
        }
        if (changed) onDismissedChanged()
    }

    /** A stable copy of the dismissed interaction keys for persistence. */
    fun dismissedSnapshot(): Set<String> = synchronized(lock) { LinkedHashSet(dismissed) }

    fun dismissedCount(): Int = synchronized(lock) { dismissed.size }
}
