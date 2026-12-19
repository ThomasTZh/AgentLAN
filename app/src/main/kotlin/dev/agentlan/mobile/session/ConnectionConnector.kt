package dev.agentlan.mobile.session

import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.LocalNetworkPolicy
import dev.agentlan.mobile.net.PinRules
import dev.agentlan.mobile.proto.HostInfo
import dev.agentlan.mobile.proto.Protocol

/**
 * Verifies a host before a connection is saved: private LAN address, `/info`
 * protocol and harness detection, then PIN login. Unknown harnesses are
 * identified (and can be saved) but never logged into or chatted with.
 */
class ConnectionConnector(
    private val http: AgentLanHttp = AgentLanHttp(),
) {
    sealed interface Outcome {
        data class Connected(val info: HostInfo, val expiresAt: Long? = null) : Outcome
        data class Unsupported(val info: HostInfo) : Outcome
        data class Failed(
            val message: String,
            val code: String? = null,
            val remainingAttempts: Int? = null,
            val retryAfterSeconds: Long? = null,
        ) : Outcome
    }

    suspend fun verify(host: String, port: Int, pin: String): Outcome {
        val endpoint = LocalNetworkPolicy.parseEntry(host, port.toString()).endpoint
            ?: return Outcome.Failed("Use a private LAN address. Public and overlay addresses are not allowed.")
        val baseUrl = endpoint.baseUrl
        val infoResult = http.info(baseUrl)
        val info = infoResult.info
            ?: return Outcome.Failed(infoResult.error ?: "The host could not be reached.", code = "offline")
        if (info.protocol != Protocol.VERSION) {
            return Outcome.Failed(Protocol.protocolMismatchMessage(info.protocol), code = "not-supported")
        }
        if (!Protocol.isSupportedHarness(info.harness)) {
            return Outcome.Unsupported(info)
        }
        val pinError = PinRules.validate(pin)
        if (pinError != null) return Outcome.Failed(pinError, code = "bad-request")
        val login = http.login(baseUrl, pin, info.auth.cookie)
        if (!login.ok) {
            return Outcome.Failed(
                login.error ?: "That PIN was not accepted.",
                code = "unauthorized",
                remainingAttempts = login.remainingAttempts,
                retryAfterSeconds = login.lockedSeconds,
            )
        }
        return Outcome.Connected(info = info, expiresAt = login.expiresAt)
    }
}
