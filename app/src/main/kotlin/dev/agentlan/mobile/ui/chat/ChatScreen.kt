package dev.agentlan.mobile.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.HostResult
import dev.agentlan.mobile.net.MediaStoreDownloadSinkFactory
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.session.ConnectionPhase
import dev.agentlan.mobile.session.HostConnection
import dev.agentlan.mobile.ui.KeepKeyboardClosedOnResume
import dev.agentlan.mobile.ui.chats.connectionUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Native chat container: wires the connection runtime into [ChatController],
 * collects live events, persists drafts/snapshots, and owns Android-only pieces
 * (clipboard copy, gallery/file pickers, in-app camera, model/thinking picker
 * sheets and the approval bottom sheet).
 *
 * The approval sheet is blocking: it cannot be dismissed without deciding, and
 * the pending queue is shown FIFO with "N more waiting". While offline, a
 * waiting banner is shown instead and cached messages are read-only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    runtime: HostConnection,
    connection: SavedConnection,
    sessionId: String,
    cache: OfflineCache,
    onBack: () -> Unit,
    onUpdatePin: () -> Unit,
    onReconnect: () -> Unit,
    focusInteractionId: String? = null,
    workDetailsMode: WorkDetailsMode = WorkDetailsMode.DETAILED,
    collapseTiming: CollapseTiming = CollapseTiming.ON_COMPLETION,
    sendWhileWorking: FollowUpMode = FollowUpMode.QUEUE,
    foldedReplies: FoldedReplies = FoldedReplies.FINAL,
    onSessionHistory: suspend (sessionId: String, summary: SessionSummary?, activeRun: ActiveRun?) -> Unit =
        { _, _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val phase by runtime.phase.collectAsStateWithLifecycle()
    val uploader = remember(runtime) {
        ChatUploader { id, file, progress ->
            when (val result = runtime.upload(id, listOf(file), progress)) {
                is HostResult.Ok -> result.value.firstOrNull()?.let { HostResult.Ok(it) }
                    ?: HostResult.Err("upload-failed", "The host returned no attachment.")

                is HostResult.Err -> result
            }
        }
    }
    val appContext = context.applicationContext
    val downloader = remember(runtime, appContext) {
        ChatDownloader { link, progress ->
            runtime.download(
                hostPath = link.hostPath,
                suggestedName = link.displayName,
                sinkFactory = MediaStoreDownloadSinkFactory(appContext),
                onProgress = progress,
            )
        }
    }
    val currentOnSessionHistory by rememberUpdatedState(onSessionHistory)
    // The controller owns one chat's live state. A notification link can change only
    // focusInteractionId for an already-open chat; keep the controller then and move
    // its focus in an effect below instead of recreating an uninitialized one.
    val controller = remember(runtime, sessionId) {
        ChatController(
            connectionId = connection.id,
            connectionName = connection.name,
            sessionId = sessionId,
            commands = runtime.commands,
            uploader = uploader,
            cache = cache,
            focusInteractionId = focusInteractionId,
            onSessionHistory = { id, summary, activeRun ->
                currentOnSessionHistory(id, summary, activeRun)
            },
            downloader = downloader,
        )
    }
    val state by controller.state.collectAsStateWithLifecycle()
    val online = phase is ConnectionPhase.Online
    // One successful handshake is one open epoch. Catalog/handshake value
    // updates inside the same epoch must not re-open the transcript.
    var lastOpenedEpoch by remember(runtime, controller) { mutableLongStateOf(-1L) }

    var showCamera by remember { mutableStateOf(false) }
    var modelPickerOpen by remember { mutableStateOf(false) }
    var thinkingPickerOpen by remember { mutableStateOf(false) }
    var teamOpen by remember { mutableStateOf(false) }
    var approvalOpen by remember { mutableStateOf(true) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val activeInteraction = state.activeInteraction
    val showApproval = state.online && activeInteraction != null && approvalOpen

    // Cached transcript loads once per controller; phase changes and backoff
    // retries must not re-read and decode the cached transcript from disk.
    LaunchedEffect(runtime, controller) {
        controller.loadCached()
    }
    // Keyed on the controller as well: changing session/runtime creates a new
    // controller, which must be initialized and receive host events like the first one.
    LaunchedEffect(runtime, phase, controller) {
        controller.updateRuntime(
            hello = (phase as? ConnectionPhase.Online)?.hello,
            capabilities = runtime.capabilities(),
            uploadLimits = runtime.info?.upload,
        )
        controller.setConnection(connectionUi(phase))
        if (online && lastOpenedEpoch != runtime.connectionEpoch) {
            lastOpenedEpoch = runtime.connectionEpoch
            controller.open()
        }
    }
    LaunchedEffect(runtime, controller) {
        runtime.events.collect { event -> controller.onHostEvent(event) }
    }
    LaunchedEffect(controller, focusInteractionId) {
        controller.focusInteraction(focusInteractionId)
    }
    // Device-local display settings apply live to the open chat without
    // recreating the controller or restarting the connection.
    LaunchedEffect(controller, workDetailsMode, collapseTiming, foldedReplies) {
        controller.updateDisplaySettings(workDetailsMode, collapseTiming, foldedReplies)
    }
    // The device-local Send while working preference applies live too.
    LaunchedEffect(controller, sendWhileWorking) {
        controller.updateFollowUpMode(sendWhileWorking)
    }
    // A stale Thinking sheet must never show or submit an option that is not in
    // the current model's levels: close it when the model or level list changes.
    LaunchedEffect(state.currentModelId, state.thinkingOptions) {
        if (thinkingPickerOpen) thinkingPickerOpen = false
    }
    LaunchedEffect(state.showThinkingPicker) {
        if (!state.showThinkingPicker) thinkingPickerOpen = false
    }
    LaunchedEffect(state.showTeam) {
        if (!state.showTeam) teamOpen = false
    }
    // Drafts persist per chat; the composer never auto-sends.
    LaunchedEffect(state.composer.text, state.composer.editing, state.composer.draftLoaded) {
        if (state.composer.draftLoaded && state.composer.editing == null) {
            delay(300)
            controller.saveDraft(state.composer.text)
        }
    }
    LaunchedEffect(state.pendingInteractions.map { it.id }) {
        if (state.pendingInteractions.isNotEmpty()) approvalOpen = true
    }

    fun leaveChat() {
        scope.launch {
            controller.saveDraftIfNotEditing()
            controller.persistSnapshot()
        }
        onBack()
    }

    val clipboard = context.getSystemService(ClipboardManager::class.java)
    fun copyToClipboard(label: String, text: String) {
        if (text.isEmpty()) return
        runCatching { clipboard?.setPrimaryClip(ClipData.newPlainText(label, text)) }
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    fun attachBytes(
        kind: String,
        name: String,
        mime: String,
        bytes: ByteArray,
        preview: ByteArray? = null,
    ) {
        scope.launch {
            val error = controller.addAttachment(kind, name, mime, bytes, preview)
            if (error != null) controller.postNotice(error)
        }
    }

    fun attachUri(uri: Uri, forceImage: Boolean) {
        scope.launch {
            val limit = runtime.info?.upload?.maxFileBytes ?: Protocol.MAX_UPLOAD_FILE_BYTES
            val picked = readPickedFile(context, uri, forceImage, limit)
            if (picked == null) {
                controller.postNotice("That file could not be read or is larger than the host allows.")
                return@launch
            }
            if (picked.bytes.isEmpty()) {
                controller.postNotice("\"${picked.name}\" is empty.")
                return@launch
            }
            val error = controller.addAttachment(
                kind = picked.kind,
                name = picked.name,
                mime = picked.mime,
                bytes = picked.bytes,
                preview = if (picked.kind == "image") picked.bytes else null,
            )
            if (error != null) controller.postNotice(error)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) attachUri(uri, forceImage = true)
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attachUri(uri, forceImage = false)
    }

    val actions = ChatActions(
        onBack = { leaveChat() },
        onRetryOpen = { scope.launch { controller.open() } },
        onReconnect = onReconnect,
        onUpdatePin = onUpdatePin,
        onCopyMessage = { item -> copyToClipboard("message", copyableText(item)) },
        onCopyCode = { code -> copyToClipboard("code", code) },
        onEdit = { item ->
            val error = controller.startEdit(item)
            if (error != null) controller.postNotice(error)
        },
        onRetry = { item ->
            scope.launch {
                val error = controller.retry(item)
                if (error != null) controller.postNotice(error)
            }
        },
        onComposerTextChange = { controller.updateComposerText(it) },
        onAutocompleteRequest = { query -> controller.autocomplete(query) },
        onSend = {
            scope.launch {
                val error = controller.send()
                if (error != null) controller.postNotice(error)
            }
        },
        onFollowUp = { mode ->
            scope.launch {
                val error = controller.send(mode)
                if (error != null) controller.postNotice(error)
            }
        },
        onStop = {
            scope.launch {
                val error = controller.stop()
                if (error != null) controller.postNotice(error)
            }
        },
        onPickImage = { galleryLauncher.launch("image/*") },
        onTakePhoto = { showCamera = true },
        onPickFile = { fileLauncher.launch(arrayOf("*/*")) },
        onRemoveAttachment = { localId -> controller.removeAttachment(localId) },
        onRetryAttachment = { localId ->
            scope.launch {
                val error = controller.retryAttachment(localId)
                if (error != null) controller.postNotice(error)
            }
        },
        onCancelEdit = { controller.cancelEdit() },
        onModelClick = { if (state.showModelPicker) modelPickerOpen = true },
        onThinkingClick = { if (state.showThinkingPicker) thinkingPickerOpen = true },
        onTeamClick = { if (state.showTeam) teamOpen = true },
        onDismissNotice = { controller.dismissNotice() },
        onDismissRunError = { controller.dismissRunError() },
        onOpenApproval = { approvalOpen = true },
        onLinkClick = { url -> controller.onLinkClick(url) },
        onDownloadConfirm = {
            if (downloadJob?.isActive != true) {
                downloadJob = scope.launch { controller.confirmDownload() }
            }
        },
        onDownloadCancel = {
            downloadJob?.cancel()
            downloadJob = null
            controller.dismissDownload()
        },
        onDownloadDismiss = {
            downloadJob?.cancel()
            downloadJob = null
            controller.dismissDownload()
        },
    )

    BackHandler(enabled = showCamera) { showCamera = false }
    BackHandler(enabled = showApproval) { /* blocking request: decide before leaving */ }
    BackHandler(enabled = !showApproval && !showCamera) { leaveChat() }

    Box(modifier = Modifier.fillMaxSize()) {
        ChatContent(
            state = state,
            actions = actions,
            approvalVisible = showApproval,
        )
        if (showCamera) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color.Black,
            ) {
                CameraCaptureScreen(
                    onCaptured = { bytes ->
                        showCamera = false
                        attachBytes(
                            kind = "image",
                            name = "photo-${System.currentTimeMillis()}.jpg",
                            mime = "image/jpeg",
                            bytes = bytes,
                            preview = bytes,
                        )
                    },
                    onCancel = { showCamera = false },
                )
            }
        }
    }

    if (showApproval && activeInteraction != null) {
        ModalBottomSheet(
            onDismissRequest = { /* blocking: must be answered (or resolved by the host) */ },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != androidx.compose.material3.SheetValue.Hidden },
            ),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            // The sheet is its own window with its own focus owner: returning
            // from another app must not reopen the keyboard on an approval
            // answer that was being typed before leaving.
            KeepKeyboardClosedOnResume()
            key(activeInteraction.id) {
                ApprovalSheetContent(
                    interaction = activeInteraction,
                    pendingCount = state.pendingCount,
                    submitting = state.answeringInteractionId == activeInteraction.id,
                    error = state.interactionError,
                    online = state.online,
                    onAnswer = { answer ->
                        scope.launch { controller.answerInteraction(activeInteraction, answer) }
                    },
                    onDismissError = { controller.clearInteractionError() },
                    questionCustomAnswers = state.capabilities.questionCustomAnswers,
                    onCopyCode = { code -> copyToClipboard("code", code) },
                    onLinkClick = { url -> controller.onLinkClick(url) },
                )
            }
        }
    }

    if (modelPickerOpen && state.showModelPicker) {
        ModalBottomSheet(
            onDismissRequest = { modelPickerOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            SelectionPickerContent(
                title = "Model",
                options = state.models.map { it.id to it.label.ifBlank { it.id } },
                selectedId = state.currentModelId,
                enabled = state.canWrite && !state.composer.sending && !state.running,
                onSelect = { id ->
                    scope.launch {
                        val error = controller.setModel(id)
                        if (error != null) controller.postNotice(error) else modelPickerOpen = false
                    }
                },
            )
        }
    }

    if (thinkingPickerOpen) {
        ThinkingPickerSheet(
            state = state,
            enabled = state.canWrite && !state.composer.sending && !state.running,
            onSelect = { id ->
                scope.launch {
                    val error = controller.setThinking(id)
                    if (error != null) controller.postNotice(error) else thinkingPickerOpen = false
                }
            },
            onDismiss = { thinkingPickerOpen = false },
        )
    }

    if (teamOpen && state.showTeam) {
        val team = state.team
        if (team != null) {
            ModalBottomSheet(
                onDismissRequest = { teamOpen = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                TeamSheetContent(team = team, sessionId = state.sessionId)
            }
        }
    }
}

/**
 * The Thinking sheet lists only the resolved levels for the current model, in
 * host order, with the resolved level selected. It renders nothing when the
 * capability is off, the model has no levels, or a failed fallback is awaiting
 * reconciliation, so a stale sheet cannot submit an invalid option.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThinkingPickerSheet(
    state: ChatUiState,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!state.showThinkingPicker) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        SelectionPickerContent(
            title = "Thinking",
            options = state.thinkingOptions.map { it.id to it.label.ifBlank { it.id } },
            selectedId = state.currentThinkingId,
            enabled = enabled,
            onSelect = onSelect,
        )
    }
}

private data class PickedFile(
    val name: String,
    val mime: String,
    val kind: String,
    val bytes: ByteArray,
)

/** Reads a picked image/file into memory with a size cap tied to the host upload limit. */
private suspend fun readPickedFile(
    context: Context,
    uri: Uri,
    forceImage: Boolean,
    maxBytes: Long,
): PickedFile? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: if (forceImage) "image/jpeg" else "application/octet-stream"
        val kind = if (forceImage || mime.startsWith("image/")) "image" else "file"
        val name = queryDisplayName(context, uri) ?: defaultAttachmentName(kind, mime)
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return@use null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: return@runCatching null
        PickedFile(name = name, mime = mime, kind = kind, bytes = bytes)
    }.getOrNull()
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

private fun defaultAttachmentName(kind: String, mime: String): String {
    val extension = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        else -> "bin"
    }
    val prefix = if (kind == "image") "photo" else "file"
    return "$prefix-${System.currentTimeMillis()}.$extension"
}
