package dev.agentlan.mobile.ui.chats

/**
 * Tracks the one chat currently reported as viewed by ChatListScreen.
 *
 * Viewing is a state, not a pair of effect events: re-registering the
 * lifecycle/navigation effect for the same still-open chat must not emit
 * chatLeft and then chatViewed again, because the viewed mark would be cleared
 * transiently and alert notifications for the visible chat could be posted.
 * [sync] moves the viewed chat to [target] (null when no chat is open or the
 * app is not at least STARTED), emitting only real transitions.
 */
internal class ViewedChatTracker {
    private var active: Pair<String, String>? = null

    fun sync(
        target: Pair<String, String>?,
        onViewed: (String, String) -> Unit,
        onLeft: (String, String) -> Unit,
    ) {
        if (target == active) return
        active?.let { onLeft(it.first, it.second) }
        target?.let { onViewed(it.first, it.second) }
        active = target
    }

    fun clear(onLeft: (String, String) -> Unit) {
        active?.let { onLeft(it.first, it.second) }
        active = null
    }
}
