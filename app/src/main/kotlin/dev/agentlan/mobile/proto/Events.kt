package dev.agentlan.mobile.proto

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Host-to-client messages from docs/host-protocol.md sections 6 and 10:
 * `hello`, correlated `result`/`error` replies, and unsolicited events.
 */
sealed interface ServerMessage {
    data class Hello(val hello: HelloMessage) : ServerMessage
    data class Result(val id: String, val data: JsonObject) : ServerMessage
    data class CommandError(
        val id: String,
        val code: String,
        val message: String,
        val scope: String? = null,
        val data: JsonObject? = null,
    ) : ServerMessage

    data class Event(val event: HostEvent) : ServerMessage
}

/** A normalized host event. Alert copies carry the chat summary in [session]. */
sealed interface HostEvent {
    val sessionId: String?
    val session: SessionSummary?
}

data class SessionEvent(
    val action: String,
    override val sessionId: String,
    val summary: SessionSummary? = null,
) : HostEvent {
    override val session: SessionSummary? get() = summary
}

data class TranscriptEvent(
    override val sessionId: String,
    val items: List<TranscriptItem>,
    override val session: SessionSummary? = null,
) : HostEvent

data class ItemEvent(
    /** `assistant`, `thinking` or `tool`. */
    val type: String,
    override val sessionId: String,
    val itemId: String,
    val runId: String? = null,
    val item: TranscriptItem? = null,
    val delta: String = "",
    val done: Boolean = false,
    override val session: SessionSummary? = null,
) : HostEvent

data class RunEvent(
    override val sessionId: String,
    val runId: String,
    val status: String,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val error: RunError? = null,
    override val session: SessionSummary? = null,
) : HostEvent {
    val isTerminal: Boolean get() = status == "finished" || status == "stopped" || status == "error"
}

data class DeliveryEvent(
    override val sessionId: String,
    val itemId: String,
    val runId: String? = null,
    val phase: String = "sent",
    val at: Long = 0L,
    val error: String? = null,
    override val session: SessionSummary? = null,
) : HostEvent

data class InteractionEvent(
    override val sessionId: String,
    val action: String = "requested",
    val interaction: Interaction? = null,
    override val session: SessionSummary? = null,
) : HostEvent

/**
 * Connection-wide catalog refresh (additive v1.2 event): a full replacement of
 * the `hello` snapshot's models, thinking catalog, optional defaults and
 * capabilities. There is no session; WebSocket order is authoritative and the
 * last catalog wins. Model ids, labels and level order are host-advertised and
 * preserved verbatim.
 */
data class CatalogEvent(
    val models: List<ModelOption> = emptyList(),
    val thinking: List<ThinkingOption> = emptyList(),
    val defaultModel: String? = null,
    val defaultThinking: String? = null,
    val capabilities: Capabilities = Capabilities(),
    /** Host-level default sandbox policy; omitted in a catalog clears the known policy. */
    val sandbox: SandboxPolicy? = null,
) : HostEvent {
    override val sessionId: String? = null
    override val session: SessionSummary? = null
}

/** Replaces the hello catalog, capabilities and host sandbox policy with a [CatalogEvent]. */
fun HelloMessage.withCatalog(catalog: CatalogEvent): HelloMessage = copy(
    models = catalog.models,
    thinking = catalog.thinking,
    defaultModel = catalog.defaultModel,
    defaultThinking = catalog.defaultThinking,
    capabilities = catalog.capabilities,
    sandbox = catalog.sandbox,
)

/**
 * Full replacement of one chat's read-only built-in Agent Teams state
 * (protocol 1 additive v1.6, docs/host-protocol.md 10.10). Hosts publish it to
 * connections that opened the session when Team mode, the shared task board,
 * the roster or the projection failure changes. It is not an alert event.
 */
data class TeamEvent(
    override val sessionId: String,
    val team: TeamState,
) : HostEvent {
    override val session: SessionSummary? get() = null
}

data class ErrorEvent(
    val code: String,
    val message: String,
    val scope: String? = null,
    override val sessionId: String? = null,
    val data: JsonObject? = null,
    override val session: SessionSummary? = null,
) : HostEvent

/** Outcome of parsing one JSONL record: a message, an unknown-but-valid record, or junk. */
sealed interface ParsedLine {
    data class Message(val message: ServerMessage) : ParsedLine
    data object Ignored : ParsedLine
    data object Malformed : ParsedLine
}

/** JSON Lines framing and tolerant message parsing. */
object ProtocolMessages {
    /** Splits one WebSocket text frame (or a multi-line fixture) into records. */
    fun splitLines(text: String): List<String> = text.split('\n')
        .map { it.trimEnd('\r').trim() }
        .filter { it.isNotEmpty() }

    fun parseRecord(record: String): ServerMessage? {
        val element = runCatching { ProtocolJson.parseToJsonElement(record) }.getOrNull() ?: return null
        val obj = element as? JsonObject ?: return null
        return parseObject(obj)
    }

    /**
     * Parses one line: malformed JSON / non-objects are [ParsedLine.Malformed]
     * (reported as a connection error), well-formed records of unknown type are
     * [ParsedLine.Ignored] so additive v1 fields do not break the client.
     */
    fun parseLine(line: String): ParsedLine {
        val element = runCatching { ProtocolJson.parseToJsonElement(line) }.getOrNull() ?: return ParsedLine.Malformed
        val obj = element as? JsonObject ?: return ParsedLine.Malformed
        val message = parseObject(obj) ?: return ParsedLine.Ignored
        return ParsedLine.Message(message)
    }

    fun parseObject(obj: JsonObject): ServerMessage? {
        return when (obj.str("type")) {
            "hello" -> {
                val hello = runCatching {
                    ProtocolJson.decodeFromJsonElement(HelloMessage.serializer(), obj)
                }.getOrNull() ?: return null
                ServerMessage.Hello(hello)
            }

            "result" -> {
                val id = obj.str("id") ?: return null
                ServerMessage.Result(id, obj.obj("data") ?: JsonObject(emptyMap()))
            }

            "error" -> {
                val id = obj.str("id")
                if (id != null) {
                    ServerMessage.CommandError(
                        id = id,
                        code = obj.str("code") ?: "bad-request",
                        message = obj.str("message") ?: "The host reported an error.",
                        scope = obj.str("scope"),
                        data = obj.obj("data"),
                    )
                } else {
                    ServerMessage.Event(parseErrorEvent(obj) ?: return null)
                }
            }

            else -> parseEvent(obj)?.let { ServerMessage.Event(it) }
        }
    }

    fun parseEvent(obj: JsonObject): HostEvent? {
        return when (val type = obj.str("type")) {
            "session" -> parseSessionEvent(obj)
            "transcript" -> parseTranscriptEvent(obj)
            "assistant", "thinking", "tool" -> parseItemEvent(obj, type)
            "run" -> parseRunEvent(obj)
            "delivery" -> parseDeliveryEvent(obj)
            "catalog" -> parseCatalogEvent(obj)
            "interaction" -> parseInteractionEvent(obj)
            "team" -> parseTeamEvent(obj)
            "error" -> parseErrorEvent(obj)
            else -> null
        }
    }

    private fun parseCatalogEvent(obj: JsonObject): HostEvent {
        val models = obj.arr("models")?.mapNotNull { element ->
            runCatching { ProtocolJson.decodeFromJsonElement(ModelOption.serializer(), element) }.getOrNull()
        } ?: emptyList()
        val thinking = obj.arr("thinking")?.mapNotNull { element ->
            runCatching { ProtocolJson.decodeFromJsonElement(ThinkingOption.serializer(), element) }.getOrNull()
        } ?: emptyList()
        val capabilities = runCatching {
            obj["capabilities"]?.let { ProtocolJson.decodeFromJsonElement(Capabilities.serializer(), it) }
        }.getOrNull() ?: Capabilities()
        val sandbox = obj["sandbox"]?.let { element ->
            runCatching { ProtocolJson.decodeFromJsonElement(SandboxPolicy.serializer(), element) }.getOrNull()
        }
        return CatalogEvent(
            models = models,
            thinking = thinking,
            defaultModel = obj.str("defaultModel"),
            defaultThinking = obj.str("defaultThinking"),
            capabilities = capabilities,
            sandbox = sandbox,
        )
    }

    private fun parseSessionEvent(obj: JsonObject): HostEvent? {
        val summary = decodeSession(obj["session"])
        val sessionId = obj.str("sessionId") ?: summary?.id ?: return null
        return SessionEvent(
            action = obj.str("action") ?: "updated",
            sessionId = sessionId,
            summary = summary,
        )
    }

    private fun parseTranscriptEvent(obj: JsonObject): HostEvent? {
        val sessionId = obj.str("sessionId") ?: return null
        val items = obj.arr("items")?.mapNotNull { item ->
            runCatching { ProtocolJson.decodeFromJsonElement(TranscriptItem.serializer(), item) }.getOrNull()
        } ?: emptyList()
        return TranscriptEvent(sessionId, items, decodeSession(obj["session"]))
    }

    private fun parseItemEvent(obj: JsonObject, type: String): HostEvent? {
        val item = runCatching {
            obj.obj("item")?.let { ProtocolJson.decodeFromJsonElement(TranscriptItem.serializer(), it) }
        }.getOrNull()
        val sessionId = obj.str("sessionId") ?: item?.let { null } ?: return null
        val itemId = obj.str("itemId") ?: item?.id ?: return null
        return ItemEvent(
            type = type,
            sessionId = sessionId,
            itemId = itemId,
            runId = obj.str("runId"),
            item = item,
            delta = obj.str("delta") ?: "",
            done = obj.bool("done") ?: false,
            session = decodeSession(obj["session"]),
        )
    }

    private fun parseRunEvent(obj: JsonObject): HostEvent? {
        val sessionId = obj.str("sessionId") ?: return null
        val runId = obj.str("runId") ?: return null
        val status = obj.str("status") ?: return null
        val error = obj.obj("error")?.let { element ->
            runCatching { ProtocolJson.decodeFromJsonElement(RunError.serializer(), element) }.getOrNull()
        }
        return RunEvent(
            sessionId = sessionId,
            runId = runId,
            status = status,
            startedAt = obj.long("startedAt"),
            endedAt = obj.long("endedAt"),
            error = error,
            session = decodeSession(obj["session"]),
        )
    }

    private fun parseDeliveryEvent(obj: JsonObject): HostEvent? {
        val sessionId = obj.str("sessionId") ?: return null
        val itemId = obj.str("itemId") ?: return null
        return DeliveryEvent(
            sessionId = sessionId,
            itemId = itemId,
            runId = obj.str("runId"),
            phase = obj.str("phase") ?: "sent",
            at = obj.long("at") ?: 0L,
            error = obj.str("error"),
            session = decodeSession(obj["session"]),
        )
    }

    private fun parseInteractionEvent(obj: JsonObject): HostEvent? {
        val interaction = runCatching {
            obj.obj("interaction")?.let { ProtocolJson.decodeFromJsonElement(Interaction.serializer(), it) }
        }.getOrNull()
        val sessionId = obj.str("sessionId") ?: return null
        return InteractionEvent(
            sessionId = sessionId,
            action = obj.str("action") ?: "requested",
            interaction = interaction,
            session = decodeSession(obj["session"]),
        )
    }

    /**
     * Parses a `team` replacement event. A missing sessionId or team object, or
     * an undecodable team payload, ignores the additive event rather than
     * failing the connection; older clients ignore this type entirely.
     */
    private fun parseTeamEvent(obj: JsonObject): HostEvent? {
        val sessionId = obj.str("sessionId") ?: return null
        val element = obj["team"] ?: return null
        val team = runCatching {
            ProtocolJson.decodeFromJsonElement(TeamState.serializer(), element)
        }.getOrNull() ?: return null
        return TeamEvent(sessionId = sessionId, team = team)
    }

    private fun parseErrorEvent(obj: JsonObject): ErrorEvent? {
        val code = obj.str("code") ?: "bad-request"
        val message = obj.str("message") ?: "The host reported an error."
        return ErrorEvent(
            code = code,
            message = message,
            scope = obj.str("scope"),
            sessionId = obj.str("sessionId"),
            data = obj.obj("data"),
            session = decodeSession(obj["session"]),
        )
    }

    private fun decodeSession(element: JsonElement?): SessionSummary? {
        if (element == null) return null
        return runCatching { ProtocolJson.decodeFromJsonElement(SessionSummary.serializer(), element) }.getOrNull()
    }

    /** Used by tests and fixtures to build a JSON object literal from a string. */
    fun jsonObject(text: String): JsonObject =
        ProtocolJson.parseToJsonElement(text) as JsonObject

    fun jsonArray(items: List<JsonElement>): JsonArray = JsonArray(items)

    fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }
}
