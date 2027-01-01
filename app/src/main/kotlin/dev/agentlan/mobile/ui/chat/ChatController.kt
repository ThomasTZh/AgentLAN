package dev.agentlan.mobile.ui.chat

import dev.agentlan.mobile.data.CachedTranscript
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.net.HostFileLinks
import dev.agentlan.mobile.net.HostLinkTarget
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.LocalFileLink
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Attachment
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.CatalogEvent
import dev.agentlan.mobile.proto.DeliveryState
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostCommands
import dev.agentlan.mobile.proto.HostEvent
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionAnswer
import dev.agentlan.mobile.proto.InteractionEvent
import dev.agentlan.mobile.proto.ItemEvent
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SessionEvent
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.proto.TeamEvent
import dev.agentlan.mobile.proto.TranscriptEvent
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.proto.UploadLimits
import dev.agentlan.mobile.ui.chats.ChatConnectionUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Uploads one composer attachment and returns the host attachment (or a user-facing error). */
fun interface ChatUploader {
    suspend fun upload(
        sessionId: String,
        file: AgentLanHttp.UploadFile,
        onProgress: (Float) -> Unit,
    ): HostResult<Attachment>
}

/**
 * State and actions for one open chat. Pure JVM logic: it talks only to
 * [HostCommands], a [ChatUploader] and [OfflineCache], so transcript merging,
 * live events, ticks, interactions, composer/uploads, drafts and offline
 * behavior are all covered by unit tests without a device or host.
 *
 * Capability gating: edit/retry/model/thinking/interactions/images/files/stop
 * and `/` autocomplete are checked here against [Capabilities] before any
 * command is sent; the host remains authoritative and its messages
 * (`Not supported yet: ...`, `busy`, `interaction-closed`, ...) are surfaced
 * unchanged.
 */
class ChatController(
    private val connectionId: String,
    private val connectionName: String,
    val sessionId: String,
    private val commands: HostCommands,
    private val uploader: ChatUploader,
    private val cache: OfflineCache,
    private val now: () -> Long = System::currentTimeMillis,
    /** Interaction to show first when opened from an alert notification (deep link). */
    private var focusInteractionId: String? = null,
    /**
     * Reports the history snapshot's authoritative run state to the chat list
     * (host `sessions.open`, including reconnect, or cached transcript history).
     * `activeRun` is the host runtime truth; the summary's `running` flag may be
     * stale.
     */
    private val onSessionHistory: suspend (sessionId: String, summary: SessionSummary?, activeRun: ActiveRun?) -> Unit =
        { _, _, _ -> },
    /** Streams a validated local-file link into Android Downloads; gated before any request. */
    private val downloader: ChatDownloader = ChatDownloader { _, _ ->
        HostResult.Err("not-supported", "This host does not support file downloads.")
    },
) {
    private val _state = MutableStateFlow(ChatUiState(sessionId = sessionId, connectionName = connectionName))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val attachmentBytes = LinkedHashMap<String, ByteArray>()
    private var attachmentCounter = 0
    private var uploadLimits = UploadLimits()

    /** True once the host history snapshot loaded; cached history must not overwrite it. */
    private var hostHistoryLoaded = false

    /**
     * Applies the host runtime snapshot. A non-null [hello] is a full catalog
     * replacement (initial online hello, a reconnect hello, or the refreshed
     * hello after a `catalog` event): models, thinking catalog, optional
     * defaults and capabilities replace the previous values, including clearing
     * defaults the host omitted. A null hello (offline/connecting) keeps the
     * last known catalog and capabilities so cached screens stay stable.
     */
    fun updateRuntime(
        hello: HelloMessage?,
        capabilities: Capabilities,
        uploadLimits: UploadLimits? = null,
    ) {
        if (uploadLimits != null) this.uploadLimits = uploadLimits
        _state.update { current ->
            if (hello == null) {
                val effective = if (capabilities == Capabilities() && current.capabilities != Capabilities()) {
                    current.capabilities
                } else {
                    capabilities
                }
                current.copy(capabilities = effective)
            } else {
                current.copy(
                    capabilities = capabilities,
                    models = hello.models,
                    thinking = hello.thinking,
                    defaultModel = hello.defaultModel,
                    defaultThinking = hello.defaultThinking,
                    // A host that stops advertising built-in Agent Teams has no
                    // Team state to keep; an advertised capability keeps the
                    // current state until sessions.open/team events replace it.
                    team = if (capabilities.agentTeams) current.team else null,
                    // A refreshed catalog can now hold a valid level; reconcile.
                    thinkingSelectionSuppressed = false,
                )
            }
        }
    }

    /**
     * Connection-wide catalog replacement: update models, the top-level
     * thinking fallback, defaults and capabilities immediately, and clear a
     * failed-fallback suppression so the chip can resolve against the new
     * levels. The host follows a catalog change with `session` updated events
     * for open sessions whose valid model/thinking pair changed; until then the
     * UI resolves the current session within the new model's own level list.
     */
    private suspend fun onCatalogEvent(event: CatalogEvent) {
        val clearsTeam = _state.value.team != null && !event.capabilities.agentTeams
        _state.update { current ->
            current.copy(
                capabilities = event.capabilities,
                models = event.models,
                thinking = event.thinking,
                defaultModel = event.defaultModel,
                defaultThinking = event.defaultThinking,
                team = if (event.capabilities.agentTeams) current.team else null,
                thinkingSelectionSuppressed = false,
            )
        }
        if (clearsTeam) persistSnapshot()
    }

    fun updateUploadLimits(limits: UploadLimits) {
        uploadLimits = limits
    }

    fun setConnection(connection: ChatConnectionUi) {
        _state.update { it.copy(connection = connection) }
    }

    /**
     * Applies the device-local Work details and collapse-timing settings to the
     * open chat without recreating the controller or restarting the connection.
     */
    fun updateDisplaySettings(
        mode: WorkDetailsMode,
        timing: CollapseTiming,
        foldedReplies: FoldedReplies? = null,
    ) {
        _state.update {
            it.copy(
                workDetailsMode = mode,
                collapseTiming = timing,
                foldedReplies = foldedReplies ?: it.foldedReplies,
            )
        }
    }

    /** Applies the device-local Send while working mode to the open chat live. */
    fun updateFollowUpMode(mode: FollowUpMode) {
        _state.update { it.copy(followUpMode = mode) }
    }

    /**
     * Offline/initial load: cached transcript (read-only), pending interactions,
     * active run, ticks and the saved draft.
     */
    suspend fun loadCached() {
        val cached = cache.loadTranscript(connectionId, sessionId)
        if (cached != null) {
            var applied = false
            _state.update { current ->
                if (current.items.isNotEmpty() || current.session != null) {
                    current
                } else {
                    applied = true
                    val deliveries = LinkedHashMap(current.deliveries)
                    for (item in cached.items) {
                        item.delivery?.let { deliveries[item.id] = mergeDelivery(deliveries[item.id], it)!! }
                    }
                    current.copy(
                        // Cached history's active run is the chat's own evidence
                        // of running; keep the summary flag aligned with it.
                        session = cached.session?.copy(running = cached.activeRun != null),
                        items = sortTranscript(cached.items),
                        deliveries = deliveries,
                        pendingInteractions = orderPending(cached.pendingInteractions),
                        activeRun = cached.activeRun,
                        team = cached.team,
                        loading = false,
                    )
                }
            }
            if (applied && !hostHistoryLoaded) {
                onSessionHistory(
                    sessionId,
                    cached.session?.copy(running = cached.activeRun != null),
                    cached.activeRun,
                )
            }
        }
        loadDraftIfNeeded()
    }

    /** Loads (or refreshes) the transcript snapshot and subscribes to live events. */
    suspend fun open() {
        _state.update { it.copy(loading = it.items.isEmpty(), error = null) }
        when (val result = commands.sessionsOpen(sessionId)) {
            is HostResult.Ok -> {
                val open = result.value
                // `activeRun` is the host runtime truth; the summary's running
                // flag can lag behind it (and is stale on some hosts).
                val settledSession = open.session.copy(running = open.activeRun != null)
                val deliveries = LinkedHashMap(_state.value.deliveries)
                for (item in open.transcript.items) {
                    item.delivery?.let { deliveries[item.id] = mergeDelivery(deliveries[item.id], it)!! }
                }
                _state.update { current ->
                    current.copy(
                        session = settledSession,
                        items = sortTranscript(open.transcript.items),
                        deliveries = deliveries,
                        pendingInteractions = orderPending(open.pendingInteractions),
                        activeRun = open.activeRun,
                        // A present team replaces local state; an omitted team
                        // (older host, Pi, child chat) clears any stale state.
                        team = open.team,
                        loading = false,
                        error = null,
                        runError = null,
                        sessionDeleted = false,
                        thinkingSelectionSuppressed = false,
                    )
                }
                hostHistoryLoaded = true
                onSessionHistory(sessionId, settledSession, open.activeRun)
                loadDraftIfNeeded()
                persistSnapshot()
            }

            is HostResult.Err -> _state.update { it.copy(loading = false, error = result.message) }
        }
    }

    suspend fun persistSnapshot() {
        val snapshot = _state.value
        val items = snapshot.items.map { item ->
            val delivery = effectiveDelivery(item, snapshot.deliveries) ?: return@map item
            item.copy(delivery = delivery)
        }
        cache.saveTranscript(
            CachedTranscript(
                connectionId = connectionId,
                sessionId = sessionId,
                session = snapshot.session,
                items = items,
                pendingInteractions = snapshot.pendingInteractions,
                activeRun = snapshot.activeRun,
                team = snapshot.team,
                savedAt = now(),
            ),
        )
        cache.saveLastOpened(connectionId, sessionId, now())
    }

    /** Live host events for this chat (other sessions are ignored). */
    suspend fun onHostEvent(event: HostEvent) {
        val eventSessionId = event.sessionId
        if (eventSessionId != null && eventSessionId != sessionId) return
        when (event) {
            is SessionEvent -> onSessionEvent(event)
            is TranscriptEvent -> onTranscriptEvent(event)
            is ItemEvent -> onItemEvent(event)
            is RunEvent -> onRunEvent(event)
            is dev.agentlan.mobile.proto.DeliveryEvent -> onDeliveryEvent(event)
            is CatalogEvent -> onCatalogEvent(event)
            is InteractionEvent -> onInteractionEvent(event)
            is TeamEvent -> onTeamEvent(event)
            is ErrorEvent -> {
                if (event.scope == "alerts") return
                _state.update { it.copy(notice = event.message) }
            }
        }
    }

    private suspend fun onSessionEvent(event: SessionEvent) {
        when (event.action) {
            "updated" -> {
                val summary = event.summary ?: return
                _state.update { current ->
                    current.copy(
                        // Keep the cached summary's running flag aligned with the
                        // chat's live active run, never a stale host flag.
                        session = summary.copy(running = current.activeRun != null),
                        sessionDeleted = false,
                        thinkingSelectionSuppressed = false,
                    )
                }
                persistSnapshot()
            }

            "deleted" -> {
                _state.update {
                    it.copy(
                        sessionDeleted = true,
                        pendingInteractions = emptyList(),
                        activeRun = null,
                        team = null,
                        stopping = false,
                        interactionError = null,
                        composer = it.composer.copy(sending = false),
                        notice = "This chat was deleted.",
                        thinkingSelectionSuppressed = false,
                    )
                }
                persistSnapshot()
            }
        }
    }

    private suspend fun onTranscriptEvent(event: TranscriptEvent) {
        val deliveries = LinkedHashMap(_state.value.deliveries)
        for (item in event.items) {
            item.delivery?.let { deliveries[item.id] = mergeDelivery(deliveries[item.id], it)!! }
        }
        _state.update { current ->
            current.copy(
                items = sortTranscript(event.items),
                deliveries = deliveries,
            )
        }
        persistSnapshot()
    }

    /**
     * Live `team` replacement (protocol 1 additive v1.6): a full replacement of
     * the chat's read-only built-in Agent Teams state. Events for other
     * sessions were already filtered by [onHostEvent].
     */
    private suspend fun onTeamEvent(event: TeamEvent) {
        _state.update { it.copy(team = event.team) }
        persistSnapshot()
    }

    private suspend fun onItemEvent(event: ItemEvent) {
        val raw = event.item ?: return
        val withId = if (raw.id.isBlank()) raw.copy(id = event.itemId) else raw
        // Track the run that produced each live item so the terminal run event
        // can collapse the correct turn's Work details group.
        val item = if (withId.runId.isNullOrBlank() && !event.runId.isNullOrBlank()) {
            withId.copy(runId = event.runId)
        } else {
            withId
        }
        _state.update { current ->
            val deliveries = if (item.delivery != null) {
                current.deliveries + (item.id to mergeDelivery(current.deliveries[item.id], item.delivery)!!)
            } else {
                current.deliveries
            }
            current.copy(
                items = upsertTranscriptItem(current.items, item),
                deliveries = deliveries,
            )
        }
        if (event.done) persistSnapshot()
    }

    private suspend fun onRunEvent(event: RunEvent) {
        val active = _state.value.activeRun
        val matches = active == null || active.runId == event.runId
        when (event.status) {
            "started" -> {
                _state.update {
                    it.copy(
                        activeRun = ActiveRun(event.runId, event.startedAt ?: now()),
                        // Keep the host-reported boundary only: a null startedAt
                        // must not turn the local now() fallback into a duration.
                        runTimings = it.runTimings + (event.runId to RunTiming(startedAt = event.startedAt, endedAt = null)),
                        runError = null,
                        stopping = false,
                        session = it.session?.copy(running = true),
                    )
                }
                persistSnapshot()
            }

            "finished" -> if (matches) {
                _state.update { it.withTerminalRun(event, active) }
                persistSnapshot()
                refreshSessionSummary(event.session)
            }

            "stopped" -> if (matches) {
                _state.update { it.withTerminalRun(event, active) }
                persistSnapshot()
                refreshSessionSummary(event.session)
            }

            "error" -> if (matches) {
                val message = event.error?.message?.takeIf { it.isNotBlank() } ?: "The run failed."
                _state.update {
                    it.withTerminalRun(event, active).copy(runError = message)
                }
                persistSnapshot()
                refreshSessionSummary(event.session)
            }
        }
    }

    /**
     * Records a terminal run outcome and its exact host timing for Work details.
     * The start comes from the live `run started` event when it was observed;
     * otherwise from the active run (a reconnect snapshot's host `startedAt`).
     * Without either real boundary the field stays null so no duration is faked.
     */
    private fun ChatUiState.withTerminalRun(event: RunEvent, active: ActiveRun?): ChatUiState {
        val existing = runTimings[event.runId]
        val startedAt = if (existing != null) {
            existing.startedAt
        } else {
            active?.takeIf { it.runId == event.runId }?.startedAt?.takeIf { it > 0L }
        }
        return copy(
            activeRun = null,
            stopping = false,
            runOutcomes = runOutcomes + (event.runId to event.status),
            runTimings = runTimings + (event.runId to RunTiming(startedAt = startedAt, endedAt = event.endedAt)),
            // A settled turn never keeps a cached Working flag.
            session = session?.copy(running = false),
        )
    }

    /**
     * Refreshes the chat header after a run finishes. Hosts derive a chat title
     * from the first prompt without sending a `session` updated event: DSH puts
     * the refreshed summary on the terminal run event; Pi omits it, so read the
     * summary from `sessions.list`. A failed lookup keeps the current summary.
     */
    private suspend fun refreshSessionSummary(provided: SessionSummary?) {
        if (_state.value.sessionDeleted) return
        val summary = provided?.takeIf { it.id == sessionId } ?: fetchSessionSummaryFromList() ?: return
        // The terminal run already cleared this chat's active run; a host
        // summary that still says running=true is stale (DSH can publish the
        // terminal run before its agent status flips) and must not be cached.
        val settledSummary = if (summary.running) summary.copy(running = false) else summary
        _state.update { current ->
            if (current.sessionDeleted) {
                current
            } else {
                // A session summary update is the reconciliation point after a
                // failed thinking fallback.
                current.copy(session = settledSummary, thinkingSelectionSuppressed = false)
            }
        }
        persistSnapshot()
    }

    private suspend fun fetchSessionSummaryFromList(): SessionSummary? =
        when (val result = commands.sessionsList(filter = "all")) {
            is HostResult.Ok -> result.value.sessions.firstOrNull { it.id == sessionId }
            is HostResult.Err -> null
        }

    private suspend fun onDeliveryEvent(event: dev.agentlan.mobile.proto.DeliveryEvent) {
        val existing = _state.value.deliveries[event.itemId]
        val merged = mergeDelivery(existing, deliveryFromEvent(event)) ?: return
        _state.update { it.copy(deliveries = it.deliveries + (event.itemId to merged)) }
        persistSnapshot()
    }

    private suspend fun onInteractionEvent(event: InteractionEvent) {
        when (event.action) {
            "requested" -> {
                val interaction = event.interaction ?: return
                _state.update { current ->
                    val list = current.pendingInteractions.toMutableList()
                    val index = list.indexOfFirst { it.id == interaction.id }
                    if (index >= 0) list[index] = interaction else list.add(interaction)
                    current.copy(pendingInteractions = orderPending(list))
                }
                persistSnapshot()
            }

            "resolved" -> {
                val id = event.interaction?.id ?: return
                _state.update { current ->
                    current.copy(
                        pendingInteractions = current.pendingInteractions.filterNot { it.id == id },
                        answeringInteractionId = if (current.answeringInteractionId == id) null else current.answeringInteractionId,
                        interactionError = null,
                    )
                }
                persistSnapshot()
            }
        }
    }

    // ---- Composer -------------------------------------------------------

    fun updateComposerText(text: String) {
        _state.update { it.copy(composer = it.composer.copy(text = text)) }
    }

    /**
     * Fetches `/` autocomplete candidates for the composer. Connection,
     * deletion and capability gates run before any command so a host without
     * `capabilities.autocomplete` (including every older host) never receives
     * `session.autocomplete`. Host errors are returned as
     * [AutocompleteFetchResult.error] without posting a notice or disturbing
     * the draft.
     */
    suspend fun autocomplete(query: String): AutocompleteFetchResult {
        val current = _state.value
        if (!current.online) return AutocompleteFetchResult(error = "Not connected to the host.")
        if (current.sessionDeleted) return AutocompleteFetchResult(error = "This chat was deleted.")
        if (!current.capabilities.autocomplete) {
            return AutocompleteFetchResult(error = "Not supported yet: skill and tool autocomplete.")
        }
        if (query.length > ComposerAutocomplete.MAX_QUERY_CHARS) {
            return AutocompleteFetchResult(error = "Autocomplete query is too long.")
        }
        // Additive v1.5.2: ask for the host-command catalog only when the host
        // advertises hostCommands; older hosts keep the v1.5.1 request.
        val includeCommands = current.capabilities.hostCommands
        return when (val result = commands.sessionAutocomplete(sessionId, query, includeCommands)) {
            is HostResult.Ok -> AutocompleteFetchResult(result.value.candidates)
            is HostResult.Err -> AutocompleteFetchResult(error = result.message)
        }
    }

    /** Persists the normal draft; edits never overwrite the saved draft. */
    suspend fun saveDraft(text: String) {
        if (_state.value.composer.editing != null) return
        cache.saveDraft(connectionId, sessionId, text)
    }

    suspend fun saveDraftIfNotEditing() {
        val composer = _state.value.composer
        if (composer.editing == null) cache.saveDraft(connectionId, sessionId, composer.text)
    }

    fun postNotice(message: String?) {
        _state.update { it.copy(notice = message) }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun dismissRunError() {
        _state.update { it.copy(runError = null) }
    }

    /**
     * Handles a link tapped in an assistant answer. External links return
     * false so MarkdownView's normal http(s) opening is preserved. A local
     * absolute path / file:// URI is always handled here (never sent to a
     * browser): when the active host is online and advertises `fileDownload`
     * it opens the confirmation dialog without fetching anything; otherwise it
     * opens an informational dialog explaining why no download is offered.
     */
    fun onLinkClick(url: String): Boolean {
        val current = _state.value
        return when (val target = HostFileLinks.classify(url)) {
            HostLinkTarget.External -> false

            is HostLinkTarget.InvalidLocal -> {
                _state.update { state ->
                    state.copy(
                        download = ChatDownloadUiState(
                            link = null,
                            displayName = "file",
                            path = target.rawUrl,
                            status = DownloadStatus.UNAVAILABLE,
                            message = target.message,
                        ),
                    )
                }
                true
            }

            is HostLinkTarget.LocalFile -> {
                val unavailable = when {
                    !current.online -> "Connect to $connectionName to download files."
                    !current.capabilities.fileDownload -> "This host doesn't support file downloads."
                    else -> null
                }
                _state.update { state ->
                    state.copy(
                        download = ChatDownloadUiState(
                            link = target.link,
                            displayName = target.link.displayName,
                            path = target.link.hostPath,
                            status = if (unavailable == null) DownloadStatus.CONFIRM else DownloadStatus.UNAVAILABLE,
                            message = unavailable,
                        ),
                    )
                }
                true
            }
        }
    }

    /**
     * Confirms the pending local-file download. Nothing was requested before
     * this call. Re-checks online/capability first, then streams through the
     * injected [ChatDownloader] with progress; success/failure update the
     * dialog. Cancellation cancels the caller's coroutine and the downloader
     * aborts any pending destination; `dismissDownload()` clears the dialog.
     */
    suspend fun confirmDownload() {
        val pending = _state.value.download ?: return
        if (pending.status != DownloadStatus.CONFIRM) return
        val link = pending.link ?: return
        val current = _state.value
        if (!current.online) {
            updateDownloadFor(link) {
                it.copy(
                    status = DownloadStatus.UNAVAILABLE,
                    message = "Connect to $connectionName to download files.",
                )
            }
            return
        }
        if (!current.capabilities.fileDownload) {
            updateDownloadFor(link) {
                it.copy(
                    status = DownloadStatus.UNAVAILABLE,
                    message = "This host doesn't support file downloads.",
                )
            }
            return
        }
        _state.update { state ->
            val dialog = state.download ?: return@update state
            if (dialog.status != DownloadStatus.CONFIRM || dialog.link != link) return@update state
            state.copy(
                download = dialog.copy(
                    status = DownloadStatus.DOWNLOADING,
                    bytesDownloaded = 0L,
                    totalBytes = null,
                    message = null,
                ),
            )
        }
        val result = try {
            downloader.download(link) { bytes, total ->
                _state.update { state ->
                    val dialog = state.download ?: return@update state
                    if (dialog.status != DownloadStatus.DOWNLOADING || dialog.link != link) return@update state
                    state.copy(
                        download = dialog.copy(
                            bytesDownloaded = bytes.coerceAtLeast(0L),
                            totalBytes = total?.takeIf { it >= 0L },
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
        when (result) {
            is HostResult.Ok -> {
                val saved = result.value
                updateDownloadFor(link) {
                    it.copy(
                        status = DownloadStatus.SUCCESS,
                        bytesDownloaded = saved.sizeBytes.coerceAtLeast(0L),
                        totalBytes = it.totalBytes ?: saved.sizeBytes.coerceAtLeast(0L),
                        savedName = saved.displayName,
                        savedSizeBytes = saved.sizeBytes,
                        message = null,
                    )
                }
            }

            is HostResult.Err -> {
                updateDownloadFor(link) {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        message = result.message.ifBlank { "The file could not be downloaded." },
                    )
                }
            }
        }
    }

    /** Dismisses the download dialog; the caller cancels any active download job first. */
    fun dismissDownload() {
        _state.update { it.copy(download = null) }
    }

    private fun updateDownloadFor(link: LocalFileLink, transform: (ChatDownloadUiState) -> ChatDownloadUiState) {
        _state.update { state ->
            val dialog = state.download ?: return@update state
            if (dialog.link != link) return@update state
            state.copy(download = transform(dialog))
        }
    }

    fun clearInteractionError() {
        _state.update { it.copy(interactionError = null) }
    }

    private suspend fun loadDraftIfNeeded() {
        if (_state.value.composer.draftLoaded) return
        val draft = cache.loadDraft(connectionId, sessionId).orEmpty()
        _state.update { current ->
            val composer = current.composer
            current.copy(
                composer = composer.copy(
                    text = if (composer.text.isEmpty() && composer.editing == null) draft else composer.text,
                    draftLoaded = true,
                ),
            )
        }
    }

    // ---- Attachments ----------------------------------------------------

    suspend fun addAttachment(
        kind: String,
        name: String,
        mime: String,
        bytes: ByteArray,
        preview: ByteArray? = null,
    ): String? {
        val normalizedKind = if (kind == "image") "image" else "file"
        val current = _state.value
        if (normalizedKind == "image" && !current.capabilities.images) return "Not supported yet: image attachments."
        if (normalizedKind == "file" && !current.capabilities.files) return "Not supported yet: file attachments."
        if (!current.online) return "Connect to the host to attach files."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.composer.sending) return "Wait for the current message to finish sending."
        if (current.composer.attachments.size >= MAX_CHAT_ATTACHMENTS) {
            return "At most $MAX_CHAT_ATTACHMENTS attachments per message."
        }
        if (bytes.isEmpty()) return "\"${displayName(name)}\" is empty."
        if (bytes.size.toLong() > uploadLimits.maxFileBytes) {
            val mb = (uploadLimits.maxFileBytes + 1024 * 1024 - 1) / (1024 * 1024)
            return "\"${displayName(name)}\" is larger than the host's $mb MiB limit."
        }
        val localId = "a${++attachmentCounter}"
        val attachment = ComposerAttachment(
            localId = localId,
            name = displayName(name),
            mime = mime.ifBlank { "application/octet-stream" },
            kind = normalizedKind,
            size = bytes.size.toLong(),
            status = AttachmentStatus.Uploading,
            progress = 0f,
            preview = preview,
        )
        attachmentBytes[localId] = bytes
        _state.update { it.copy(composer = it.composer.copy(attachments = it.composer.attachments + attachment)) }
        uploadAttachment(localId)
        return null
    }

    private suspend fun uploadAttachment(localId: String) {
        val bytes = attachmentBytes[localId] ?: return
        val attachment = _state.value.composer.attachments.firstOrNull { it.localId == localId } ?: return
        val result = uploader.upload(
            sessionId = sessionId,
            file = AgentLanHttp.UploadFile(attachment.name, attachment.mime, bytes),
        ) { progress ->
            _state.update { current ->
                current.copy(
                    composer = current.composer.copy(
                        attachments = current.composer.attachments.map { item ->
                            if (item.localId == localId && item.status is AttachmentStatus.Uploading) {
                                item.copy(progress = progress.coerceIn(0f, 1f))
                            } else {
                                item
                            }
                        },
                    ),
                )
            }
        }
        _state.update { current ->
            val updated = current.composer.attachments.map { item ->
                if (item.localId != localId) return@map item
                when (result) {
                    is HostResult.Ok -> {
                        val uploadId = result.value.id
                        if (uploadId.isBlank()) {
                            item.copy(
                                status = AttachmentStatus.Failed("The host returned no attachment id."),
                                error = "The host returned no attachment id.",
                                progress = 0f,
                            )
                        } else {
                            item.copy(
                                status = AttachmentStatus.Ready,
                                uploadId = uploadId,
                                progress = 1f,
                                error = null,
                            )
                        }
                    }

                    is HostResult.Err -> item.copy(
                        status = AttachmentStatus.Failed(result.message),
                        error = result.message,
                        progress = 0f,
                    )
                }
            }
            current.copy(composer = current.composer.copy(attachments = updated))
        }
    }

    suspend fun retryAttachment(localId: String): String? {
        val current = _state.value
        val attachment = current.composer.attachments.firstOrNull { it.localId == localId }
            ?: return "That attachment is no longer in the composer."
        if (attachment.status is AttachmentStatus.Uploading) return null
        if (!current.online) return "Connect to the host to upload attachments."
        if (current.sessionDeleted) return "This chat was deleted."
        if (!attachmentBytes.containsKey(localId)) return "Choose the file again to retry."
        _state.update { state ->
            state.copy(
                composer = state.composer.copy(
                    attachments = state.composer.attachments.map {
                        if (it.localId == localId) {
                            it.copy(status = AttachmentStatus.Uploading, progress = 0f, error = null)
                        } else {
                            it
                        }
                    },
                ),
            )
        }
        uploadAttachment(localId)
        return null
    }

    fun removeAttachment(localId: String) {
        attachmentBytes.remove(localId)
        _state.update { current ->
            current.copy(
                composer = current.composer.copy(
                    attachments = current.composer.attachments.filterNot { it.localId == localId },
                ),
            )
        }
    }

    // ---- Sending, stopping, editing, retrying ---------------------------

    /**
     * Sends the composer (or the edit). Returns null on success or a user-facing
     * message.
     *
     * [followUpMode] null is the normal Send: while a run is active it resolves
     * the effective mode from the saved setting and host capabilities; when
     * idle it sends the ordinary prompt without a `delivery` field. An explicit
     * non-null mode is used only by the long-press Queue/Steer menu rows and is
     * ignored when idle. Follow-up user items are never invented locally; the
     * host publishes them later with the returned `userItemId`.
     */
    suspend fun send(followUpMode: FollowUpMode? = null): String? {
        val current = _state.value
        if (!current.online) return "Connect to the host to send messages."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.composer.sending) return null
        val readyIds = current.readyAttachmentIds
        val text = current.composer.text
        val running = current.activeRun != null
        val editId = current.composer.editing?.messageId
        val trimmed = text.trim()
        val effectiveMode: FollowUpMode?
        if (running) {
            if (current.hasUploadingAttachment) return "Wait for attachments to finish uploading."
            if (current.hasFailedAttachment) return "Retry or remove the failed attachment before sending."
            if (current.composer.editing != null) return "Stop the running reply before editing a message."
            if (text.isBlank() && readyIds.isEmpty()) return "Type a message or add an attachment."
            if (text.length > 200_000) return "That message is too long (200,000 characters max)."
            if (followUpMode != null && followUpMode !in current.supportedFollowUps) {
                return when (followUpMode) {
                    FollowUpMode.QUEUE -> "Not supported yet: queueing messages."
                    FollowUpMode.STEER -> "Not supported yet: steering the running reply."
                }
            }
            effectiveMode = followUpMode ?: current.effectiveFollowUpMode
            if (effectiveMode == null) {
                return "The chat is already working. Stop it before sending again."
            }
        } else {
            if (current.hasUploadingAttachment) return "Wait for attachments to finish uploading."
            if (current.hasFailedAttachment) return "Retry or remove the failed attachment before sending."
            if (text.isBlank() && readyIds.isEmpty()) return "Type a message or add an attachment."
            if (text.length > 200_000) return "That message is too long (200,000 characters max)."
            effectiveMode = null
        }

        _state.update { it.copy(composer = it.composer.copy(sending = true), notice = null, runError = null) }

        // Additive v1.5.2: a normal send whose trimmed line starts with `/` is
        // tried as a host command first when the host advertises hostCommands.
        // `matched: false` has no side effects and falls through to the prompt
        // path below with the original text and attachments. Edits never route
        // to host commands.
        if (editId == null && current.capabilities.hostCommands && trimmed.startsWith("/")) {
            when (val reply = commands.sessionCommand(sessionId, trimmed, readyIds)) {
                is HostResult.Err -> {
                    _state.update { it.copy(composer = it.composer.copy(sending = false)) }
                    return reply.message
                }

                is HostResult.Ok -> {
                    val commandReply = reply.value
                    if (!commandReply.matched) {
                        // Not a host command: the same text is sent as a prompt below.
                    } else if (commandReply.command == null) {
                        _state.update { it.copy(composer = it.composer.copy(sending = false)) }
                        return "The host sent an unexpected reply to session.command."
                    } else if (commandReply.command.kind == "success") {
                        // The host consumed the uploads and ran the command. No
                        // active run is started and no prompt was submitted.
                        _state.update { state ->
                            state.copy(
                                composer = state.composer.copy(
                                    text = "",
                                    attachments = emptyList(),
                                    editing = null,
                                    editDraft = "",
                                    sending = false,
                                    draftLoaded = true,
                                ),
                                notice = commandReply.command.text?.takeIf { it.isNotBlank() },
                            )
                        }
                        attachmentBytes.clear()
                        cache.clearDraft(connectionId, sessionId)
                        persistSnapshot()
                        return null
                    } else {
                        // A completed command error keeps the draft and
                        // attachments (the host kept the uploads too).
                        _state.update { it.copy(composer = it.composer.copy(sending = false)) }
                        return commandReply.command.text?.takeIf { it.isNotBlank() }
                            ?: "/${commandReply.command.name.ifBlank { "command" }} failed"
                    }
                }
            }
        }

        return when (val result = commands.sessionPrompt(
            sessionId = sessionId,
            text = text.takeIf { it.isNotBlank() },
            attachments = readyIds,
            editOf = editId,
            delivery = effectiveMode?.wire,
        )) {
            is HostResult.Ok -> {
                val restoredText = if (editId != null) current.composer.editDraft else ""
                val queued = result.value.queued
                val deliveryNotice = when {
                    !queued -> null
                    effectiveMode == FollowUpMode.QUEUE -> "Queued for after the current reply."
                    effectiveMode == FollowUpMode.STEER -> "Sent to steer the running reply."
                    else -> null
                }
                _state.update { state ->
                    val nextActiveRun = when {
                        // A queued follow-up is accepted into the active run's
                        // pending input: keep that run unchanged and ignore runId.
                        queued -> state.activeRun
                        // A follow-up handled immediately or started as a new run:
                        // keep the same run, or adopt the new run id.
                        running -> {
                            val newRunId = result.value.runId
                            if (
                                newRunId.isNotBlank() &&
                                (state.activeRun == null || state.activeRun.runId != newRunId)
                            ) {
                                ActiveRun(newRunId, now())
                            } else {
                                state.activeRun
                            }
                        }
                        else -> state.activeRun ?: ActiveRun(result.value.runId, now())
                    }
                    state.copy(
                        activeRun = nextActiveRun,
                        composer = state.composer.copy(
                            text = restoredText,
                            attachments = emptyList(),
                            editing = null,
                            editDraft = "",
                            sending = false,
                            draftLoaded = true,
                        ),
                        notice = deliveryNotice,
                        runError = null,
                        promptSubmitCount = state.promptSubmitCount + 1,
                    )
                }
                attachmentBytes.clear()
                if (restoredText.isNotBlank()) {
                    cache.saveDraft(connectionId, sessionId, restoredText)
                } else {
                    cache.clearDraft(connectionId, sessionId)
                }
                persistSnapshot()
                null
            }

            is HostResult.Err -> {
                _state.update { it.copy(composer = it.composer.copy(sending = false)) }
                result.message
            }
        }
    }

    suspend fun stop(): String? {
        val current = _state.value
        if (!current.online) return "Connect to the host to stop the run."
        if (!current.capabilities.stop) return "Not supported yet: stopping runs."
        if (current.stopping) return null
        _state.update { it.copy(stopping = true) }
        return when (val result = commands.sessionStop(sessionId)) {
            is HostResult.Ok -> {
                val stoppedRun = result.value.runId
                _state.update { state ->
                    val active = state.activeRun
                    val clear = stoppedRun == null || active == null || active.runId == stoppedRun
                    state.copy(activeRun = if (clear) null else active, stopping = false)
                }
                persistSnapshot()
                null
            }

            is HostResult.Err -> {
                _state.update { it.copy(stopping = false) }
                result.message
            }
        }
    }

    /** Starts editing a user message; returns null on success or a user-facing message. */
    fun startEdit(item: TranscriptItem): String? {
        val current = _state.value
        if (!current.capabilities.editMessage) return "Not supported yet: editing messages."
        if (item.role != "user" || item.kind != "message") return null
        if (!current.online) return "Connect to the host to edit messages."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.activeRun != null) return "Stop the current run before editing a message."
        if (current.composer.sending) return "Wait for the current message to finish sending."
        val baseDraft = current.composer.editing?.let { current.composer.editDraft } ?: current.composer.text
        _state.update {
            it.copy(
                composer = it.composer.copy(
                    text = item.text,
                    editing = EditTarget(item.id, item.text),
                    editDraft = baseDraft,
                ),
                notice = null,
            )
        }
        return null
    }

    fun cancelEdit() {
        val current = _state.value
        current.composer.editing ?: return
        _state.update {
            it.copy(
                composer = it.composer.copy(
                    text = current.composer.editDraft,
                    editing = null,
                    editDraft = "",
                ),
            )
        }
    }

    /** Retries an assistant message (`retryOf`), with no text or attachments. */
    suspend fun retry(item: TranscriptItem): String? {
        val current = _state.value
        if (!current.capabilities.retryMessage) return "Not supported yet: retrying messages."
        if (item.role != "assistant" || item.kind != "message") return null
        if (!current.online) return "Connect to the host to retry a message."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.activeRun != null) return "The chat is already working. Stop it before retrying."
        if (current.composer.sending) return "Wait for the current message to finish sending."
        if (current.composer.editing != null) return "Finish or cancel the edit before retrying."
        return when (val result = commands.sessionPrompt(sessionId = sessionId, retryOf = item.id)) {
            is HostResult.Ok -> {
                _state.update {
                    it.copy(
                        activeRun = it.activeRun ?: ActiveRun(result.value.runId, now()),
                        notice = null,
                        runError = null,
                        promptSubmitCount = it.promptSubmitCount + 1,
                    )
                }
                persistSnapshot()
                null
            }

            is HostResult.Err -> result.message
        }
    }

    // ---- Model and thinking ---------------------------------------------

    /**
     * Changes the model and reconciles the thinking level for the new model
     * (spec 6.3): adopt the returned summary; if the resolved level differs
     * from the summary's level and the model has levels, call
     * `session.setThinking` once. A model with no levels never receives a
     * setThinking call and its stale host thinking is ignored by the UI.
     * If the fallback call fails, the summary stays host-backed, the error is
     * shown as a non-blocking notice, and the Thinking chip is hidden until
     * the next session update reconciles.
     */
    suspend fun setModel(modelId: String): String? {
        val current = _state.value
        if (!current.capabilities.modelPicker) return "Not supported yet: changing the model."
        if (!current.online) return "Connect to the host to change the model."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.activeRun != null) return "Stop the current run before changing the model."
        if (current.composer.sending) return "Wait for the current message to finish sending."
        val previousSelection = current.currentThinkingId
        return when (val result = commands.sessionSetModel(sessionId, modelId)) {
            is HostResult.Ok -> {
                val summary = result.value
                _state.update {
                    it.copy(
                        session = summary,
                        thinkingSelectionSuppressed = false,
                    )
                }
                reconcileThinkingAfterModel(summary, modelId, previousSelection)
                persistSnapshot()
                null
            }

            is HostResult.Err -> result.message
        }
    }

    private suspend fun reconcileThinkingAfterModel(
        summary: SessionSummary,
        requestedModelId: String,
        previousSelection: String?,
    ) {
        val state = _state.value
        if (!state.capabilities.thinkingPicker) return
        val modelId = summary.model?.takeIf { it.isNotBlank() } ?: requestedModelId
        val model = state.models.firstOrNull { it.id == modelId }
        val levels = ThinkingLevels.levelsFor(model, state.thinking)
        if (levels.isEmpty()) return
        // The returned summary's thinking is authoritative when non-blank.
        // When a host omits it, keep the current selection if it is valid for
        // the new model ("or current selection"); resolve falls back to the
        // model default/first when it is not.
        val currentSelection = summary.thinking?.takeIf { it.isNotBlank() } ?: previousSelection
        val resolution = ThinkingLevels.resolve(
            model = model,
            fallbackThinking = state.thinking,
            topDefaultThinking = state.defaultThinking,
            currentThinking = currentSelection,
        )
        val resolved = resolution.selectedId ?: return
        if (summary.thinking == resolved) return
        when (val result = commands.sessionSetThinking(sessionId, resolved)) {
            is HostResult.Ok -> {
                _state.update {
                    it.copy(
                        session = result.value,
                        thinkingSelectionSuppressed = false,
                    )
                }
            }

            is HostResult.Err -> {
                // Show the host error non-blockingly and hide the chip unless the
                // summary still carries a valid host-backed level. The next
                // session update reconciles.
                val hostBackedValid = summary.thinking?.let { id ->
                    levels.any { it.id == id }
                } == true
                _state.update {
                    it.copy(
                        notice = result.message,
                        thinkingSelectionSuppressed = !hostBackedValid,
                    )
                }
            }
        }
    }

    /**
     * Changes the thinking level and applies the bad-request recovery from
     * spec 6.3: refresh the session summary, resolve a valid level for the
     * current model, and retry the resolved fallback at most once. If no valid
     * host-backed level can be established, the Thinking chip is hidden until
     * the next session update. Returns the host error message for the caller
     * to surface; null on success.
     */
    suspend fun setThinking(thinkingId: String): String? {
        val current = _state.value
        if (!current.capabilities.thinkingPicker) return "Not supported yet: changing the thinking level."
        if (!current.online) return "Connect to the host to change the thinking level."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.activeRun != null) return "Stop the current run before changing the thinking level."
        if (current.composer.sending) return "Wait for the current message to finish sending."
        // A no-level model has no valid pair to send; the UI hides the chip/sheet.
        if (current.thinkingOptions.isEmpty()) return "No thinking levels are available for this model."
        val previousSelection = current.currentThinkingId
        return when (val result = commands.sessionSetThinking(sessionId, thinkingId)) {
            is HostResult.Ok -> {
                _state.update {
                    it.copy(
                        session = result.value,
                        thinkingSelectionSuppressed = false,
                    )
                }
                persistSnapshot()
                null
            }

            is HostResult.Err -> if (result.code == "bad-request") {
                recoverThinkingAfterRejection(thinkingId, result.message, previousSelection)
            } else {
                result.message
            }
        }
    }

    private suspend fun recoverThinkingAfterRejection(
        rejectedId: String,
        errorMessage: String,
        previousSelection: String?,
    ): String {
        val refreshed = fetchSessionSummaryFromList()
        if (refreshed != null) {
            _state.update { it.copy(session = refreshed) }
        }
        val state = _state.value
        val modelId = state.session?.model?.takeIf { it.isNotBlank() } ?: state.currentModelId
        val model = state.models.firstOrNull { it.id == modelId }
        val levels = ThinkingLevels.levelsFor(model, state.thinking)
        val hostBacked = state.session?.thinking?.takeIf { id -> levels.any { it.id == id } }
        // Prefer the refreshed host-backed level; when the summary omits it,
        // keep the previous valid selection if it is valid for the current model.
        val currentSelection = state.session?.thinking?.takeIf { it.isNotBlank() } ?: previousSelection
        val resolved = ThinkingLevels.resolve(
            model = model,
            fallbackThinking = state.thinking,
            topDefaultThinking = state.defaultThinking,
            currentThinking = currentSelection,
        ).selectedId

        // Retry once with a valid resolved fallback only when the host summary
        // does not already carry a valid host-backed level. Never retry the
        // rejected id itself.
        if (hostBacked == null && resolved != null && resolved != rejectedId) {
            when (val retry = commands.sessionSetThinking(sessionId, resolved)) {
                is HostResult.Ok -> {
                    _state.update {
                        it.copy(
                            session = retry.value,
                            thinkingSelectionSuppressed = false,
                        )
                    }
                    persistSnapshot()
                    return errorMessage
                }

                is HostResult.Err -> Unit
            }
        }
        _state.update { it.copy(thinkingSelectionSuppressed = hostBacked == null) }
        persistSnapshot()
        return errorMessage
    }

    // ---- Approvals and questions ----------------------------------------

    /**
     * Answers an interaction. Returns null when the sheet should close (accepted
     * or already settled elsewhere) or an error message to show inside the sheet.
     */
    suspend fun answerInteraction(interaction: Interaction, answer: InteractionAnswer): String? {
        val current = _state.value
        if (!current.capabilities.interactions) return "Not supported yet: answering approvals and questions."
        if (!current.online) return "Connect to the host to answer."
        if (current.sessionDeleted) return "This chat was deleted."
        if (current.answeringInteractionId != null) return null
        _state.update { it.copy(answeringInteractionId = interaction.id, interactionError = null) }
        return when (val result = commands.interactionsAnswer(sessionId, interaction.id, answer)) {
            is HostResult.Ok -> {
                _state.update { state ->
                    state.copy(
                        pendingInteractions = state.pendingInteractions.filterNot { it.id == interaction.id },
                        answeringInteractionId = null,
                        interactionError = null,
                    )
                }
                persistSnapshot()
                null
            }

            is HostResult.Err -> {
                if (result.code == "interaction-closed" || result.code == "not-found") {
                    _state.update { state ->
                        state.copy(
                            pendingInteractions = state.pendingInteractions.filterNot { it.id == interaction.id },
                            answeringInteractionId = null,
                            interactionError = null,
                            notice = result.message,
                        )
                    }
                    persistSnapshot()
                    null
                } else {
                    _state.update { state ->
                        state.copy(answeringInteractionId = null, interactionError = result.message)
                    }
                    result.message
                }
            }
        }
    }

    /**
     * Moves the deep-linked interaction to the front of the pending queue. Used when a
     * notification targets the chat that is already open, so the existing controller
     * keeps its transcript/composer state and still shows the linked request first.
     */
    fun focusInteraction(interactionId: String?) {
        if (focusInteractionId == interactionId) return
        focusInteractionId = interactionId
        _state.update { current ->
            current.copy(pendingInteractions = orderPending(current.pendingInteractions))
        }
    }

    /** Puts the deep-linked interaction first so its sheet is ready when the chat opens. */
    private fun orderPending(list: List<Interaction>): List<Interaction> {
        val focus = focusInteractionId ?: return list
        if (list.none { it.id == focus }) return list
        return list.sortedBy { if (it.id == focus) 0 else 1 }
    }

    private fun displayName(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() || it == '"' }
            .trim()
            .take(120)
        return cleaned.ifEmpty { "file" }
    }
}
