package dev.agentlan.mobile.service

import android.content.Intent
import androidx.core.net.toUri
import dev.agentlan.mobile.alerts.ChatDeepLink

/** Android Intent bridge for [ChatDeepLink]; all parsing logic is pure in ChatDeepLink. */
object DeepLinkIntents {
    fun applyToIntent(intent: Intent, link: ChatDeepLink): Intent {
        intent.data = link.toUriString().toUri()
        intent.putExtra(ChatDeepLink.EXTRA_CONNECTION_ID, link.connectionId)
        intent.putExtra(ChatDeepLink.EXTRA_SESSION_ID, link.sessionId)
        link.interactionId?.let { intent.putExtra(ChatDeepLink.EXTRA_INTERACTION_ID, it) }
        return intent
    }

    fun fromIntent(intent: Intent?): ChatDeepLink? {
        if (intent == null) return null
        val fromData = intent.dataString?.let { ChatDeepLink.parse(it) }
        if (fromData != null) return fromData
        return ChatDeepLink.fromParts(
            intent.getStringExtra(ChatDeepLink.EXTRA_CONNECTION_ID),
            intent.getStringExtra(ChatDeepLink.EXTRA_SESSION_ID),
            intent.getStringExtra(ChatDeepLink.EXTRA_INTERACTION_ID),
        )
    }

    /** Removes the deep link so a later activity recreation does not reopen the chat. */
    fun clear(intent: Intent?) {
        if (intent == null) return
        intent.data = null
        intent.removeExtra(ChatDeepLink.EXTRA_CONNECTION_ID)
        intent.removeExtra(ChatDeepLink.EXTRA_SESSION_ID)
        intent.removeExtra(ChatDeepLink.EXTRA_INTERACTION_ID)
    }
}
