package dev.agentlan.mobile.net

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * The single LAN-only gate for every address the app accepts: manual entry,
 * discovery results, pairing QR codes and saved connections. Nothing in the
 * app may contact a public or overlay address on the user's behalf.
 *
 * Allowed hosts: IPv4 private ranges 10/8, 172.16/12, 192.168/16, link-local
 * 169.254/16, loopback 127/8; IPv6 unique local fc00::/7, link-local fe80::/10,
 * loopback ::1; IPv4-mapped IPv6 addresses unwrap to IPv4. Single-label host
 * names, `localhost` and `.local` mDNS names are accepted because they resolve
 * only on the local link.
 *
 * Rejected: public addresses, carrier-grade NAT 100.64/10 (Tailscale-style
 * overlays), multicast, unspecified and anything that cannot be parsed.
 */
object LocalNetworkPolicy {
    const val DEFAULT_DSH_PORT = 3083
    const val DEFAULT_PI_PORT = 7691

    data class Endpoint(val host: String, val port: Int) {
        val baseUrl: String get() = baseUrl(host, port)
        val hostForUrl: String get() = if (host.contains(':')) "[$host]" else host
    }

    data class Result(val endpoint: Endpoint? = null, val error: String? = null) {
        val ok: Boolean get() = endpoint != null
    }

    data class HostResult(val host: String? = null, val error: String? = null) {
        val ok: Boolean get() = host != null
    }

    data class PortResult(val port: Int? = null, val error: String? = null) {
        val ok: Boolean get() = port != null
    }

    private const val MESSAGE_PUBLIC =
        "Use a private LAN address. Public and overlay addresses are not allowed."
    private const val MESSAGE_INVALID = "That doesn't look like a valid address."

    fun baseUrl(host: String, port: Int): String {
        val bracketed = if (host.contains(':')) "[$host]" else host
        return "http://$bracketed:$port"
    }

    fun wsUrl(host: String, port: Int, path: String): String {
        val bracketed = if (host.contains(':')) "[$host]" else host
        return "ws://$bracketed:$port${normalizePath(path, dev.agentlan.mobile.proto.Protocol.WS_PATH)}"
    }

    /** Only same-origin absolute paths are accepted from server-provided endpoint maps. */
    fun normalizePath(raw: String?, fallback: String): String {
        val path = raw?.trim().orEmpty()
        if (path.isEmpty()) return fallback
        if (!path.startsWith("/")) return fallback
        if (path.startsWith("//")) return fallback
        if (path.any { it.isWhitespace() || it.isISOControl() }) return fallback
        if (path.contains("://") || path.contains('?') || path.contains('#') || path.contains('@')) {
            return fallback
        }
        return path
    }

    /**
     * Normalizes a host and applies the LAN policy. Accepts a bare IPv4/IPv6
     * literal (IPv6 optionally bracketed), a single-label LAN name, `localhost`
     * or a `.local` mDNS name. IPv6 zone suffixes (`%wlan0`) are stripped.
     */
    fun normalizeHost(raw: String): HostResult {
        var text = raw.trim().lowercase()
        if (text.isEmpty()) return HostResult(error = "Enter the host address.")
        if (text.any { it.isWhitespace() || it.isISOControl() }) {
            return HostResult(error = "The address contains invalid characters.")
        }
        if (text.startsWith("[") || text.endsWith("]")) {
            if (!text.startsWith("[") || !text.endsWith("]") || text.length < 3) {
                return HostResult(error = MESSAGE_INVALID)
            }
            text = text.substring(1, text.length - 1)
        }
        // Link-local IPv6 addresses may carry a zone id from NsdManager.
        val zone = text.indexOf('%')
        if (zone >= 0) {
            if (!text.contains(':')) return HostResult(error = MESSAGE_INVALID)
            val base = text.substring(0, zone)
            val scope = text.substring(zone + 1)
            if (base.isEmpty() || scope.isEmpty()) return HostResult(error = MESSAGE_INVALID)
            text = base
        }
        text = text.removeSuffix(".")
        if (text.isEmpty()) return HostResult(error = "Enter the host address.")

        if (text.contains(':')) {
            val parsed = parseInet(text) ?: return HostResult(error = MESSAGE_INVALID)
            if (parsed is Inet4Address) {
                // IPv4-mapped IPv6 literal: unwrap to the IPv4 address.
                val numbers = parseV4(parsed.hostAddress ?: return HostResult(error = MESSAGE_INVALID))
                    ?: return HostResult(error = MESSAGE_INVALID)
                if (!isPrivateV4(numbers)) return HostResult(error = MESSAGE_PUBLIC)
                return HostResult(host = parsed.hostAddress)
            }
            if (parsed !is Inet6Address) return HostResult(error = MESSAGE_INVALID)
            if (!isPrivateV6(parsed.address)) return HostResult(error = MESSAGE_PUBLIC)
            return HostResult(host = text)
        }

        val ipv4Like = text.all { it.isDigit() || it == '.' }
        if (ipv4Like) {
            val numbers = parseV4(text) ?: return HostResult(error = MESSAGE_INVALID)
            if (!isPrivateV4(numbers)) return HostResult(error = MESSAGE_PUBLIC)
            return HostResult(host = text)
        }

        if (!isValidHostName(text)) return HostResult(error = MESSAGE_INVALID)
        if (!isLocalName(text)) return HostResult(error = MESSAGE_PUBLIC)
        return HostResult(host = text)
    }

    /** True only when [raw] parses and passes the private-LAN policy. */
    fun isPrivateHost(raw: String): Boolean = normalizeHost(raw).ok

    /**
     * Parses an address field plus a port field into a normalized endpoint.
     * The address may be a bare host, `host:port`, `[v6]:port`, or carry an
     * optional `http://` prefix. The port field is used when the address has
     * no port. Default port is 3083 (DSH); Pi users enter 7691 explicitly.
     */
    fun parseEntry(
        addressRaw: String,
        portRaw: String = "",
        defaultPort: Int = DEFAULT_DSH_PORT,
    ): Result {
        var text = addressRaw.trim()
        if (text.isEmpty()) return Result(error = "Enter the host address.")
        if (text.any { it.isISOControl() }) return Result(error = "The address contains invalid characters.")
        if (text.contains("://")) {
            val scheme = text.substringBefore("://").lowercase()
            if (scheme != "http") {
                return Result(error = "AgentLAN hosts use plain http:// on the local network.")
            }
            text = text.substringAfter("://")
        }
        val suffixAt = text.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (suffixAt >= 0) {
            val suffix = text.substring(suffixAt)
            if (suffix != "/") return Result(error = "Enter only the host and port.")
            text = text.substring(0, suffixAt)
        }
        if (text.isEmpty()) return Result(error = "Enter the host address.")
        if (text.contains('@')) {
            return Result(error = "Remove the username or password from the address.")
        }
        if (text.any { it.isWhitespace() }) return Result(error = "The address contains invalid characters.")

        var hostPart = text
        var embeddedPort: String? = null
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            if (close < 0) return Result(error = MESSAGE_INVALID)
            hostPart = text.substring(0, close + 1)
            val rest = text.substring(close + 1)
            if (rest.isNotEmpty()) {
                if (!rest.startsWith(":")) return Result(error = MESSAGE_INVALID)
                embeddedPort = rest.substring(1)
                if (embeddedPort.isEmpty()) return Result(error = "The port is missing.")
            }
        } else {
            val colons = text.count { it == ':' }
            if (colons == 1) {
                hostPart = text.substringBefore(':')
                embeddedPort = text.substringAfter(':')
                if (hostPart.isEmpty()) return Result(error = "Enter the host address.")
                if (embeddedPort.isEmpty()) return Result(error = "The port is missing.")
            }
            // More than one colon means a bare IPv6 literal; no embedded port.
        }

        val normalizedHost = normalizeHost(hostPart)
        val host = normalizedHost.host ?: return Result(error = normalizedHost.error)

        val portField = portRaw.trim()
        val port: Int = if (embeddedPort != null) {
            val parsed = parsePort(embeddedPort)
            if (!parsed.ok) return Result(error = parsed.error)
            if (portField.isNotEmpty() && portField != embeddedPort) {
                return Result(error = "The port is written twice. Keep one.")
            }
            parsed.port!!
        } else if (portField.isEmpty()) {
            defaultPort
        } else {
            val parsed = parsePort(portField)
            if (!parsed.ok) return Result(error = parsed.error)
            parsed.port!!
        }
        if (port !in 1..65535) return Result(error = "The port must be between 1 and 65535.")
        return Result(Endpoint(host = host, port = port))
    }

    /** Validates a full `http://host:port` URL against the LAN policy. */
    fun normalizeBaseUrl(raw: String): Result {
        val text = raw.trim()
        if (text.isEmpty()) return Result(error = "Enter the host address.")
        if (!text.contains("://")) return Result(error = MESSAGE_INVALID)
        val scheme = text.substringBefore("://").lowercase()
        if (scheme != "http") {
            return Result(error = "AgentLAN hosts use plain http:// on the local network.")
        }
        val authority = text.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return Result(error = "Enter the host address.")
        // A base URL always carries its port; default 3083 only if omitted.
        val hasPort = if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            close >= 0 && authority.length > close + 1 && authority[close + 1] == ':'
        } else {
            authority.count { it == ':' } == 1
        }
        return parseEntry(authority, "", if (hasPort) 0 else DEFAULT_DSH_PORT)
    }

    /**
     * Returns the port written inside an address field (`host:7691`,
     * `[fe80::1]:7691`) so the UI can keep a separate port field in sync.
     * Returns null when the address carries no explicit port.
     */
    fun embeddedPort(addressRaw: String): String? {
        var text = addressRaw.trim()
        if (text.contains("://")) text = text.substringAfter("://")
        val suffixAt = text.indexOfFirst { it == '/' || it == '?' || it == '#' }
        if (suffixAt >= 0) text = text.substring(0, suffixAt)
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            if (close < 0) return null
            val rest = text.substring(close + 1)
            if (!rest.startsWith(":")) return null
            return rest.substring(1).takeIf { it.isNotEmpty() && it.all { ch -> ch.isDigit() } }
        }
        if (text.count { it == ':' } != 1) return null
        return text.substringAfter(':').takeIf { it.isNotEmpty() && it.all { ch -> ch.isDigit() } }
    }

    fun parsePort(raw: String): PortResult {
        val text = raw.trim()
        if (text.isEmpty()) return PortResult(error = "Enter the port.")
        if (text.any { !it.isDigit() }) return PortResult(error = "The port is a number between 1 and 65535.")
        if (text.length > 5) return PortResult(error = "The port must be between 1 and 65535.")
        val value = text.toIntOrNull() ?: return PortResult(error = "The port must be between 1 and 65535.")
        if (value !in 1..65535) return PortResult(error = "The port must be between 1 and 65535.")
        return PortResult(port = value)
    }

    private fun isValidHostName(host: String): Boolean {
        if (host.length > 253) return false
        val labels = host.split('.')
        if (labels.any { it.isEmpty() }) return false
        for (label in labels) {
            if (label.length > 63) return false
            if (label.startsWith("-") || label.endsWith("-")) return false
            if (!label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) return false
        }
        return true
    }

    private fun isLocalName(host: String): Boolean {
        if (host == "localhost") return true
        if (!host.contains('.')) return true
        return host.endsWith(".local")
    }

    private fun parseV4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val numbers = IntArray(4)
        for (index in 0 until 4) {
            val part = parts[index]
            if (part.isEmpty() || part.length > 3) return null
            if (!part.all { it.isDigit() }) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            numbers[index] = value
        }
        return numbers
    }

    private fun isPrivateV4(numbers: IntArray): Boolean {
        val a = numbers[0]
        val b = numbers[1]
        return a == 10 ||
            a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }

    private fun parseInet(text: String): InetAddress? {
        // Reject anything that is not literal syntax before asking InetAddress,
        // which would otherwise try a DNS lookup for a malformed name.
        if (!text.contains(':')) return null
        if (!text.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }) return null
        return try {
            InetAddress.getByName(text)
        } catch (_: Exception) {
            null
        }
    }

    private fun isPrivateV6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        val allZero = bytes.all { it.toInt() == 0 }
        if (allZero) return false
        // Loopback ::1
        if (bytes.take(15).all { it.toInt() == 0 } && bytes[15].toInt() == 1) return true
        // IPv4-mapped ::ffff:a.b.c.d
        val mapped = bytes.take(10).all { it.toInt() == 0 } &&
            bytes[10].toInt() == 0xff.toByte().toInt() &&
            bytes[11].toInt() == 0xff.toByte().toInt()
        if (mapped) {
            return isPrivateV4(
                intArrayOf(
                    bytes[12].toInt() and 0xff,
                    bytes[13].toInt() and 0xff,
                    bytes[14].toInt() and 0xff,
                    bytes[15].toInt() and 0xff,
                ),
            )
        }
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        // Unique local fc00::/7
        if (first and 0xfe == 0xfc) return true
        // Link local fe80::/10
        if (first == 0xfe && (second and 0xc0) == 0x80) return true
        return false
    }

    /**
     * Parses an IPv4-mapped IPv6 literal (for hosts that pass it as text) and
     * returns whether it is private. Exposed for tests and discovery handling.
     */
    fun isPrivateMappedV4(host: String): Boolean {
        val prefix = "::ffff:"
        val lower = host.trim().lowercase()
        if (!lower.startsWith(prefix)) return false
        val v4 = parseV4(lower.removePrefix(prefix)) ?: return false
        return isPrivateV4(v4)
    }
}
