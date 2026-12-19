package dev.agentlan.mobile.data

import dev.agentlan.mobile.net.LocalNetworkPolicy
import dev.agentlan.mobile.proto.ProtocolJson
import kotlinx.serialization.Serializable

/**
 * One saved connection: a named LAN address and port. The session cookie is
 * never stored; the PIN lives only in the Keystore-sealed vault keyed by [id].
 * [harness] and [hostName] are the last values auto-detected from `/info`.
 */
@Serializable
data class SavedConnection(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val harness: String? = null,
    val hostName: String? = null,
    val pinSaved: Boolean = false,
    val alertsEnabled: Boolean = true,
    val lastUsedAt: Long = 0L,
    val createdAt: Long = 0L,
) {
    val baseUrl: String get() = LocalNetworkPolicy.baseUrl(host, port)

    /** The host is re-checked against the LAN policy whenever it is loaded or edited. */
    fun hasValidEndpoint(): Boolean {
        if (id.isBlank()) return false
        if (port !in 1..65535) return false
        if (!LocalNetworkPolicy.isPrivateHost(host)) return false
        return true
    }
}

@Serializable
data class ConnectionsFile(
    val version: Int = 1,
    val activeId: String? = null,
    val connections: List<SavedConnection> = emptyList(),
) {
    /** The selected connection, falling back to the most recently used entry. */
    fun active(): SavedConnection? =
        connections.firstOrNull { it.id == activeId } ?: connections.maxByOrNull { it.lastUsedAt }

    fun resolvedActiveId(): String? = active()?.id

    fun findByEndpoint(host: String, port: Int): SavedConnection? =
        connections.firstOrNull { it.host.equals(host, ignoreCase = true) && it.port == port }
}

object ConnectionCodec {
    fun encode(file: ConnectionsFile): String =
        ProtocolJson.encodeToString(ConnectionsFile.serializer(), file)

    fun decode(raw: String): ConnectionsFile? =
        runCatching { ProtocolJson.decodeFromString(ConnectionsFile.serializer(), raw) }.getOrNull()
}
