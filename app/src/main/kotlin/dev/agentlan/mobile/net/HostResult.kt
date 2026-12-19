package dev.agentlan.mobile.net

import kotlinx.serialization.json.JsonObject

/**
 * Outcome of one host operation. `Err.code` is either one of the eight frozen
 * host error codes or a client-side transport code: `offline` (socket not
 * connected or closed), `timeout` (no reply in time), `protocol` (malformed
 * reply) or `local` (rejected before any request).
 */
sealed interface HostResult<out T> {
    data class Ok<T>(val value: T) : HostResult<T>
    data class Err(
        val code: String,
        val message: String,
        val data: JsonObject? = null,
    ) : HostResult<Nothing>
}

val HostResult<*>.ok: Boolean get() = this is HostResult.Ok

fun <T> HostResult<T>.valueOrNull(): T? = (this as? HostResult.Ok)?.value

fun <T> HostResult<T>.errorOrNull(): HostResult.Err? = this as? HostResult.Err

fun HostResult.Err.isUnauthorized(): Boolean = code == "unauthorized"
fun HostResult.Err.isNotSupported(): Boolean = code == "not-supported"
fun HostResult.Err.isOffline(): Boolean = code == "offline"
fun HostResult.Err.isBusy(): Boolean = code == "busy"

/** Transport used by [dev.agentlan.mobile.proto.HostCommands]; the socket implements it. */
interface CommandTransport {
    suspend fun send(
        command: String,
        params: JsonObject?,
        timeoutMs: Long = DEFAULT_COMMAND_TIMEOUT_MS,
    ): HostResult<JsonObject>

    companion object {
        const val DEFAULT_COMMAND_TIMEOUT_MS = 20_000L
    }
}
