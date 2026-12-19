package dev.agentlan.mobile.alerts

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Internal deep link used by alert notifications:
 *
 *   agentlan://chat/<connectionId>/<sessionId>[?interaction=<interactionId>]
 *
 * The URI is never trusted as input for anything but routing inside the app:
 * the connection id must match a saved connection and the session/interaction
 * ids are opaque host ids. Parsing is pure so encoding/decoding and rejection
 * rules are covered by JVM unit tests; Android Intent translation lives in
 * [dev.agentlan.mobile.service.DeepLinkIntents].
 */
data class ChatDeepLink(
    val connectionId: String,
    val sessionId: String,
    val interactionId: String? = null,
) {
    fun toUriString(): String {
        val base = "$SCHEME://$HOST/${encode(connectionId)}/${encode(sessionId)}"
        return if (interactionId != null) "$base?interaction=${encode(interactionId)}" else base
    }

    companion object {
        const val SCHEME = "agentlan"
        const val HOST = "chat"
        const val EXTRA_CONNECTION_ID = "dev.agentlan.mobile.extra.CONNECTION_ID"
        const val EXTRA_SESSION_ID = "dev.agentlan.mobile.extra.SESSION_ID"
        const val EXTRA_INTERACTION_ID = "dev.agentlan.mobile.extra.INTERACTION_ID"
        private const val MAX_LINK_LENGTH = 2048
        private const val MAX_PART_LENGTH = 512

        /** Parses `agentlan://chat/...`; null for anything malformed or out of range. */
        fun parse(uri: String): ChatDeepLink? {
            val text = uri
            if (text.isEmpty() || text.length > MAX_LINK_LENGTH) return null
            if (text.any { it.isISOControl() || it.isWhitespace() }) return null
            val prefix = "$SCHEME://$HOST/"
            if (!text.startsWith(prefix, ignoreCase = true)) return null
            val rest = text.substring(prefix.length)
            val queryIndex = rest.indexOf('?')
            val pathPart = if (queryIndex >= 0) rest.substring(0, queryIndex) else rest
            val queryPart = if (queryIndex >= 0) rest.substring(queryIndex + 1) else ""
            val segments = pathPart.split('/')
            if (segments.size != 2) return null
            val connectionId = decode(segments[0]) ?: return null
            val sessionId = decode(segments[1]) ?: return null
            var interactionId: String? = null
            if (queryPart.isNotEmpty()) {
                for (pair in queryPart.split('&')) {
                    if (pair.isEmpty()) continue
                    val equals = pair.indexOf('=')
                    if (equals <= 0) continue
                    val key = decode(pair.substring(0, equals)) ?: return null
                    val value = decode(pair.substring(equals + 1)) ?: return null
                    if (key == "interaction") interactionId = value
                }
            }
            return fromParts(connectionId, sessionId, interactionId)
        }

        /** Builds a link from Intent extras; null when the required ids are missing or invalid. */
        fun fromParts(connectionId: String?, sessionId: String?, interactionId: String?): ChatDeepLink? {
            val connection = checkedPart(connectionId) ?: return null
            val session = checkedPart(sessionId) ?: return null
            val interaction = when {
                interactionId == null -> null
                interactionId.isEmpty() -> null
                else -> checkedPart(interactionId) ?: return null
            }
            return ChatDeepLink(connection, session, interaction)
        }

        private fun checkedPart(value: String?): String? {
            if (value == null || value.isEmpty() || value.length > MAX_PART_LENGTH) return null
            if (value.any { it.isISOControl() }) return null
            return value
        }

        private fun encode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun decode(value: String): String? = try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: Exception) {
            null
        }
    }
}
