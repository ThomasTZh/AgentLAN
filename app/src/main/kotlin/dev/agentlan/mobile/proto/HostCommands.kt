package dev.agentlan.mobile.proto

import dev.agentlan.mobile.net.CommandTransport
import dev.agentlan.mobile.net.HostResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * Typed front door for the eighteen v1 commands (docs/host-protocol.md
 * section 9), including the additive v1.5.1 `session.autocomplete` and the
 * additive v1.5.2 `session.command`. Every method returns [HostResult];
 * protocol failures keep the frozen error code and the host's message so UI can
 * show "Not supported yet" text directly. Repository and UI code should never
 * hand-build command JSON.
 */
class HostCommands(private val transport: CommandTransport) : CommandTransport {

    companion object {
        /**
         * `session.command` timeout: `/compact` runs a model summarization and
         * exceeds the 20 s default for other commands.
         */
        const val COMMAND_TIMEOUT_MS = 120_000L
    }

    override suspend fun send(
        command: String,
        params: JsonObject?,
        timeoutMs: Long,
    ): HostResult<JsonObject> = transport.send(command, params, timeoutMs)

    suspend fun sessionsList(
        filter: String = "active",
        limit: Int? = null,
        cursor: String? = null,
    ): HostResult<SessionsPage> = decode("sessions.list", buildJsonObject {
        put("filter", filter)
        if (limit != null) put("limit", limit)
        if (cursor != null) put("cursor", cursor)
    }) { data ->
        ProtocolJson.decodeFromJsonElement(SessionsPage.serializer(), data)
    }

    suspend fun sessionsSearch(query: String, limit: Int? = null): HostResult<SearchResults> =
        decode("sessions.search", buildJsonObject {
            put("query", query)
            if (limit != null) put("limit", limit)
        }) { data ->
            ProtocolJson.decodeFromJsonElement(SearchResults.serializer(), data)
        }

    suspend fun sessionsCreate(
        workspaceId: String,
        title: String? = null,
        model: String? = null,
        thinking: String? = null,
    ): HostResult<SessionSummary> = decode("sessions.create", buildJsonObject {
        put("workspaceId", workspaceId)
        if (title != null) put("title", title)
        if (model != null) put("model", model)
        if (thinking != null) put("thinking", thinking)
    }) { data -> sessionFrom(data) }

    suspend fun sessionsOpen(sessionId: String): HostResult<SessionOpen> =
        decode("sessions.open", buildJsonObject { put("sessionId", sessionId) }) { data ->
            decodeSessionOpen(data)
        }

    suspend fun sessionsRename(sessionId: String, title: String): HostResult<SessionSummary> =
        decode("sessions.rename", buildJsonObject {
            put("sessionId", sessionId)
            put("title", title)
        }) { data -> sessionFrom(data) }

    suspend fun sessionsDelete(sessionId: String): HostResult<DeleteResult> =
        decode("sessions.delete", buildJsonObject { put("sessionId", sessionId) }) { data ->
            ProtocolJson.decodeFromJsonElement(DeleteResult.serializer(), data)
        }

    suspend fun sessionsArchive(sessionId: String, archived: Boolean): HostResult<SessionSummary> =
        decode("sessions.archive", buildJsonObject {
            put("sessionId", sessionId)
            put("archived", archived)
        }) { data -> sessionFrom(data) }

    suspend fun sessionsPin(sessionId: String, pinned: Boolean): HostResult<SessionSummary> =
        decode("sessions.pin", buildJsonObject {
            put("sessionId", sessionId)
            put("pinned", pinned)
        }) { data -> sessionFrom(data) }

    suspend fun sessionPrompt(
        sessionId: String,
        text: String? = null,
        attachments: List<String> = emptyList(),
        editOf: String? = null,
        retryOf: String? = null,
        delivery: String? = null,
    ): HostResult<PromptResult> = decode("session.prompt", buildJsonObject {
        put("sessionId", sessionId)
        if (text != null) put("text", text)
        if (attachments.isNotEmpty()) {
            put(
                "attachments",
                JsonArray(attachments.map { uploadId -> buildJsonObject { put("uploadId", uploadId) } }),
            )
        }
        if (editOf != null) put("editOf", editOf)
        if (retryOf != null) put("retryOf", retryOf)
        // Additive v1.6.1: omitted for idle prompts, edits and retries so old
        // hosts and requests keep their exact v1 shape.
        if (delivery != null) put("delivery", delivery)
    }) { data ->
        ProtocolJson.decodeFromJsonElement(PromptResult.serializer(), data)
    }

    suspend fun sessionStop(sessionId: String): HostResult<StopResult> =
        decode("session.stop", buildJsonObject { put("sessionId", sessionId) }) { data ->
            ProtocolJson.decodeFromJsonElement(StopResult.serializer(), data)
        }

    suspend fun sessionSetModel(sessionId: String, model: String): HostResult<SessionSummary> =
        decode("session.setModel", buildJsonObject {
            put("sessionId", sessionId)
            put("model", model)
        }) { data -> sessionFrom(data) }

    suspend fun sessionSetThinking(sessionId: String, thinking: String): HostResult<SessionSummary> =
        decode("session.setThinking", buildJsonObject {
            put("sessionId", sessionId)
            put("thinking", thinking)
        }) { data -> sessionFrom(data) }

    suspend fun sessionAutocomplete(
        sessionId: String,
        query: String? = null,
        includeCommands: Boolean = false,
    ): HostResult<AutocompleteResult> =
        decode("session.autocomplete", buildJsonObject {
            put("sessionId", sessionId)
            // Omitted and empty queries both ask for the full catalog; omit the
            // key entirely for an empty query so old/new hosts see the minimal
            // contract params.
            if (!query.isNullOrEmpty()) put("query", query)
            // Additive v1.5.2: ask for the host-command catalog only when the
            // caller verified the host advertises hostCommands, so older hosts
            // keep the exact v1.5.1 request.
            if (includeCommands) put("include", buildJsonArray { add(JsonPrimitive("commands")) })
        }) { data ->
            ProtocolJson.decodeFromJsonElement(AutocompleteResult.serializer(), data)
        }

    /**
     * Sends one complete slash-command line through the host's own command
     * registry. Uses a 120 s timeout because `/compact` runs a model
     * summarization. A `matched: false` result has no side effects and the
     * caller may send the same text through [sessionPrompt].
     */
    suspend fun sessionCommand(
        sessionId: String,
        line: String,
        attachments: List<String> = emptyList(),
    ): HostResult<CommandReply> = decode("session.command", buildJsonObject {
        put("sessionId", sessionId)
        put("line", line)
        if (attachments.isNotEmpty()) {
            put(
                "attachments",
                JsonArray(attachments.map { uploadId -> buildJsonObject { put("uploadId", uploadId) } }),
            )
        }
    }, timeoutMs = COMMAND_TIMEOUT_MS) { data ->
        ProtocolJson.decodeFromJsonElement(CommandReply.serializer(), data)
    }

    suspend fun workspaceList(): HostResult<List<Workspace>> =
        decode("workspace.list", null) { data ->
            ProtocolJson.decodeFromJsonElement(WorkspaceList.serializer(), data).workspaces
        }

    suspend fun workspaceBrowse(path: String? = null): HostResult<BrowseResult> =
        decode("workspace.browse", buildJsonObject {
            if (path != null) put("path", path)
        }) { data ->
            ProtocolJson.decodeFromJsonElement(BrowseResult.serializer(), data)
        }

    suspend fun interactionsAnswer(
        sessionId: String,
        interactionId: String,
        answer: InteractionAnswer,
    ): HostResult<InteractionAnswerResult> = decode("interactions.answer", buildJsonObject {
        put("sessionId", sessionId)
        put("interactionId", interactionId)
        put("answer", ProtocolJson.encodeToJsonElement(InteractionAnswer.serializer(), answer))
    }) { data ->
        ProtocolJson.decodeFromJsonElement(InteractionAnswerResult.serializer(), data)
    }

    suspend fun alertsWatch(enabled: Boolean = true): HostResult<AlertsSnapshot> =
        decode("alerts.watch", buildJsonObject { put("enabled", enabled) }) { data ->
            ProtocolJson.decodeFromJsonElement(AlertsSnapshot.serializer(), data)
        }

    private fun sessionFrom(data: JsonObject): SessionSummary {
        val element = data["session"] ?: error("missing session")
        return ProtocolJson.decodeFromJsonElement(SessionSummary.serializer(), element)
    }

    private suspend fun <T> decode(
        command: String,
        params: JsonObject?,
        timeoutMs: Long? = null,
        block: (JsonObject) -> T,
    ): HostResult<T> {
        val raw = if (timeoutMs == null) {
            transport.send(command, params)
        } else {
            transport.send(command, params, timeoutMs)
        }
        return when (raw) {
            is HostResult.Err -> raw
            is HostResult.Ok -> try {
                // Large transcript/list replies must be decoded off the main
                // thread: a 2000-item transcript is a multi-hundred-ms JSON
                // parse and must not block Compose input/rendering.
                val decoded = withContext(Dispatchers.Default) { block(raw.value) }
                HostResult.Ok(decoded)
            } catch (_: Exception) {
                HostResult.Err("protocol", "The host sent an unexpected reply to $command.")
            }
        }
    }
}

/**
 * Decodes a `sessions.open` result with a defensive optional `team` field
 * (protocol 1 additive v1.6): the base snapshot decodes as before and an
 * invalid, partial or malformed `team` object degrades to null instead of
 * failing the whole open. A present valid `team` replaces local Team state.
 */
internal fun decodeSessionOpen(data: JsonObject): SessionOpen {
    val team = data["team"]?.let { element ->
        runCatching { ProtocolJson.decodeFromJsonElement(TeamState.serializer(), element) }.getOrNull()
    }
    val base = ProtocolJson.decodeFromJsonElement(
        SessionOpen.serializer(),
        JsonObject(data.filterKeys { it != "team" }),
    )
    return base.copy(team = team)
}
