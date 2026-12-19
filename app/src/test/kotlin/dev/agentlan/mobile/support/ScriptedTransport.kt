package dev.agentlan.mobile.support

import dev.agentlan.mobile.net.CommandTransport
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.proto.ProtocolJson
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.CopyOnWriteArrayList

data class TransportCall(val command: String, val params: JsonObject?, val timeoutMs: Long)

/** Command transport double for controller tests: records calls and replies via [responder]. */
class ScriptedTransport : CommandTransport {
    val calls = CopyOnWriteArrayList<TransportCall>()

    var responder: suspend (String, JsonObject?) -> HostResult<JsonObject> =
        { _, _ -> HostResult.Ok(JsonObject(emptyMap())) }

    override suspend fun send(command: String, params: JsonObject?, timeoutMs: Long): HostResult<JsonObject> {
        calls.add(TransportCall(command, params, timeoutMs))
        return responder(command, params)
    }

    fun commands(): List<String> = calls.map { it.command }

    fun last(): TransportCall = calls.last()

    fun lastParams(): JsonObject? = calls.last().params

    fun reset() {
        calls.clear()
    }
}

fun jsonObjectOf(text: String): JsonObject = ProtocolJson.parseToJsonElement(text) as JsonObject
