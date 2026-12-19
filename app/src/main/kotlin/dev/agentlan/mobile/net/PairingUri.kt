package dev.agentlan.mobile.net

import java.net.URLDecoder

/**
 * Parses the pairing QR payload from docs/host-protocol.md section 3:
 *
 *   agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=Desk%20DSH
 *
 * The `host` value is percent-encoded by the host's URLSearchParams (`+` is a
 * space) and decoded here. The client applies its own private-LAN policy to
 * `host`; a pairing URI that cannot be parsed or points outside the LAN is
 * rejected without creating a connection.
 */
object PairingUri {
    const val SCHEME = "agentlan"
    const val HOST = "pair"
    const val MAX_LENGTH = 4096

    private val hostPattern = Regex("^[A-Za-z0-9._:\\[\\]-]{1,253}$")
    private val harnessPattern = Regex("^[a-z0-9][a-z0-9-]{0,31}$")
    private val pinPattern = Regex("^[0-9]{6}$")

    data class Pairing(
        val host: String,
        val port: Int,
        val pin: String,
        val harness: String,
        val name: String?,
        val protocol: Int = 1,
    ) {
        val baseUrl: String get() = LocalNetworkPolicy.baseUrl(host, port)
    }

    data class Result(val pairing: Pairing? = null, val error: String? = null) {
        val ok: Boolean get() = pairing != null
    }

    fun parse(raw: String): Result {
        val text = raw.trim()
        if (text.isEmpty()) return Result(error = "The QR code is empty.")
        if (text.length > MAX_LENGTH) return Result(error = "The QR code is too large.")
        if (text.any { it.code < 0x20 || it.code == 0x7f }) {
            return Result(error = "The QR code contains invalid characters.")
        }
        val prefix = "$SCHEME://$HOST"
        if (!text.startsWith(prefix, ignoreCase = true)) {
            return Result(error = "That is not an AgentLAN pairing code.")
        }
        val rest = text.substring(prefix.length)
        val query: String = when {
            rest.startsWith("?") -> rest.substring(1)
            rest.startsWith("#") -> return Result(error = "That pairing code has no fields.")
            rest.isEmpty() -> return Result(error = "That pairing code has no fields.")
            else -> return Result(error = "That is not an AgentLAN pairing code.")
        }
        if (query.isEmpty()) return Result(error = "That pairing code has no fields.")

        val params = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val equals = part.indexOf('=')
            if (equals <= 0) continue
            val key = decode(part.substring(0, equals)) ?: continue
            val value = decode(part.substring(equals + 1)) ?: continue
            if (!params.containsKey(key)) params[key] = value
        }

        val version = params["v"]
        if (version != "1") {
            return Result(error = "This pairing code uses a protocol version this app does not support.")
        }
        val rawHost = params["host"].orEmpty()
        if (rawHost.isEmpty()) return Result(error = "The pairing code is missing the host address.")
        if (!hostPattern.matches(rawHost)) return Result(error = "The pairing code has an invalid host address.")
        val hostResult = LocalNetworkPolicy.normalizeHost(rawHost)
        val host = hostResult.host ?: return Result(error = hostResult.error)

        val rawPort = params["port"].orEmpty()
        val portResult = LocalNetworkPolicy.parsePort(rawPort)
        val port = portResult.port ?: return Result(error = "The pairing code has an invalid port.")

        val pin = params["pin"].orEmpty()
        if (!pinPattern.matches(pin)) return Result(error = "The pairing code has an invalid PIN.")

        val harness = params["harness"].orEmpty()
        if (!harnessPattern.matches(harness)) return Result(error = "The pairing code has an invalid harness name.")

        val rawName = params["name"]?.trim()
        if (rawName != null && rawName.length > 128) {
            return Result(error = "The pairing code name is too long.")
        }
        return Result(
            pairing = Pairing(
                host = host,
                port = port,
                pin = pin,
                harness = harness,
                name = rawName?.takeIf { it.isNotEmpty() },
            ),
        )
    }

    private fun decode(part: String): String? = try {
        URLDecoder.decode(part, "UTF-8")
    } catch (_: Exception) {
        null
    }
}
