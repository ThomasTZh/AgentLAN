package dev.agentlan.mobile.proto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Normalized protocol data objects from docs/host-protocol.md section 8.
 * Missing optional fields default; unknown fields are ignored by [ProtocolJson].
 */

@Serializable
data class Capabilities(
    val rename: Boolean = false,
    val delete: Boolean = false,
    val pin: Boolean = false,
    val archive: Boolean = false,
    val search: Boolean = false,
    val create: Boolean = false,
    val browse: Boolean = false,
    val modelPicker: Boolean = false,
    val thinkingPicker: Boolean = false,
    val images: Boolean = false,
    val files: Boolean = false,
    val editMessage: Boolean = false,
    val retryMessage: Boolean = false,
    val stop: Boolean = false,
    val interactions: Boolean = false,
    val alerts: Boolean = false,
    val deliveryTicks: Boolean = false,
    val liveFollow: Boolean = false,
    val sandboxPolicy: Boolean = false,
    val agentUpdates: Boolean = false,
    val fileDownload: Boolean = false,
    val questionCustomAnswers: Boolean = false,
    /** Additive v1.5.1: host serves `session.autocomplete` for the `/` composer menu. */
    val autocomplete: Boolean = false,
    /**
     * Additive v1.5.2: host serves the non-skill composer commands
     * (`session.autocomplete` with `include: ["commands"]` and
     * `session.command`). Absent on older hosts.
     */
    val hostCommands: Boolean = false,
    /**
     * Additive v1.6: host publishes read-only built-in Agent Teams state
     * (`sessions.open.team` and `team` events). DSH 0.4 advertises true when
     * its built-in team state is readable; older hosts and Pi advertise false.
     */
    val agentTeams: Boolean = false,
    /**
     * Additive v1.6.1: `session.prompt` accepts `delivery: "queue"` while a run
     * is active; the message runs after the current reply/turn. Older hosts
     * omit or advertise false and clients must not send `delivery` to them.
     */
    val queue: Boolean = false,
    /**
     * Additive v1.6.1: `session.prompt` accepts `delivery: "steer"` while a run
     * is active; the message is delivered into the running turn before the
     * next model call.
     */
    val steer: Boolean = false,
)

/**
 * One `/` composer candidate from `session.autocomplete`
 * (docs/host-protocol.md 8.10). [kind] is a display hint only; unknown kinds
 * are rendered as generic candidates. [insertText] is the complete replacement
 * for the active `/query` token, including its leading `/` and trailing space.
 * [label] is an optional visible row title (host command faces such as
 * "Plan"); when absent or blank the row shows [name].
 */
@Serializable
data class AutocompleteCandidate(
    val kind: String = "",
    val name: String = "",
    val label: String? = null,
    val description: String? = null,
    val insertText: String = "",
)

/** Result of `session.autocomplete`; [candidates] stays in the host's rank order. */
@Serializable
data class AutocompleteResult(
    val sessionId: String = "",
    val trigger: String = "/",
    val candidates: List<AutocompleteCandidate> = emptyList(),
)

@Serializable
data class HostAuth(
    val cookie: String = Protocol.COOKIE_NAME,
    val pinLength: Int = Protocol.PIN_LENGTH,
)

@Serializable
data class HostEndpoints(
    val info: String = Protocol.INFO_PATH,
    val login: String = Protocol.LOGIN_PATH,
    val logout: String = Protocol.LOGOUT_PATH,
    val upload: String = Protocol.UPLOAD_PATH,
    val ws: String = Protocol.WS_PATH,
    val download: String = Protocol.DOWNLOAD_PATH,
)

@Serializable
data class UploadLimits(
    val maxFileBytes: Long = Protocol.MAX_UPLOAD_FILE_BYTES,
    val maxFiles: Int = Protocol.MAX_UPLOAD_FILES,
)

@Serializable
data class HostInfo(
    val protocol: Int = 0,
    val harness: String = "",
    val name: String = "",
    val version: String = "",
    val capabilities: Capabilities = Capabilities(),
    val auth: HostAuth = HostAuth(),
    val endpoints: HostEndpoints = HostEndpoints(),
    val upload: UploadLimits = UploadLimits(),
)

@Serializable
data class ModelOption(
    val id: String,
    val label: String = "",
    val provider: String? = null,
    val supportsVision: Boolean = false,
    /**
     * Legacy thinking flag. Null when the host omitted it; explicit false means
     * the model has no levels, while true or omitted falls back to the
     * top-level hello.thinking catalog when no per-model list is present.
     */
    val supportsThinking: Boolean? = null,
    /** Per-model levels in host order; null = absent (legacy fallback), [] = no levels. */
    val thinking: List<ThinkingOption>? = null,
    /** Optional default level for this model; ignored when not in [thinking]. */
    val defaultThinking: String? = null,
)

@Serializable
data class ThinkingOption(
    val id: String,
    val label: String = "",
)

@Serializable
data class HelloMessage(
    val type: String = "hello",
    val protocol: Int = 0,
    val harness: String = "",
    val name: String = "",
    val version: String = "",
    val serverTime: Long = 0L,
    val capabilities: Capabilities = Capabilities(),
    val models: List<ModelOption> = emptyList(),
    val thinking: List<ThinkingOption> = emptyList(),
    val defaultModel: String? = null,
    val defaultThinking: String? = null,
    /** Host-level default [SandboxPolicy] for new sessions; present with the capability. */
    val sandbox: SandboxPolicy? = null,
)

/** One selectable permission preset advertised on the host-level sandbox policy. */
@Serializable
data class SandboxPreset(
    val id: String = "",
    val label: String = "",
    val description: String? = null,
)

/**
 * Read-only host/agent sandbox permission policy (docs/host-protocol.md 8.8).
 * Host ids and labels are displayed verbatim; [editable] is false for all v1.3
 * hosts and there is no setter command, so the app never offers editing.
 */
@Serializable
data class SandboxPolicy(
    val mode: String = "",
    val modeLabel: String? = null,
    val workspaceRoot: String? = null,
    val approval: String? = null,
    val approvalLabel: String? = null,
    val preset: String? = null,
    val presetLabel: String? = null,
    val presets: List<SandboxPreset> = emptyList(),
    val editable: Boolean = false,
)

@Serializable
data class SessionSummary(
    val id: String,
    val title: String = "",
    val workspaceId: String? = null,
    val workspaceName: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val running: Boolean = false,
    val pendingInteractions: Int = 0,
    val preview: String? = null,
    val model: String? = null,
    val thinking: String? = null,
    /** Effective read-only sandbox policy for this session, when the host reports it. */
    val sandbox: SandboxPolicy? = null,
)

@Serializable
data class Workspace(
    val id: String,
    val name: String = "",
    val path: String = "",
    val known: Boolean = false,
    val exists: Boolean? = null,
)

@Serializable
data class WorkspaceList(
    val workspaces: List<Workspace> = emptyList(),
)

@Serializable
data class WorkspaceEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean = true,
)

@Serializable
data class BrowseResult(
    val path: String = "",
    val parent: String? = null,
    val entries: List<WorkspaceEntry> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class Attachment(
    val id: String,
    val name: String = "",
    val mime: String = "application/octet-stream",
    val size: Long = 0L,
    val kind: String = "file",
    val sha256: String? = null,
    val workspacePath: String? = null,
)

@Serializable
data class UploadResponse(
    val attachments: List<Attachment> = emptyList(),
)

@Serializable
data class ToolState(
    val callId: String? = null,
    val name: String = "",
    val input: JsonElement? = null,
    val output: String? = null,
    val status: String? = null,
    /**
     * Additive v1.6: non-text tool-result content blocks (images/files) as
     * metadata only. Old hosts omit the list; no bytes or host paths are sent.
     */
    val attachments: List<ToolAttachment> = emptyList(),
    /**
     * Additive v1.6: true when the host bounded the output text to a transport
     * limit; [outputSize] is the original character count when reported.
     */
    val outputTruncated: Boolean = false,
    val outputSize: Long? = null,
)

/**
 * Metadata for one image or file block in a tool result (protocol 1 additive
 * v1.6, docs/host-protocol.md 8.4/8.12). Every field defaults so a partial or
 * malformed entry cannot fail decoding of the transcript item that carries it.
 */
@Serializable
data class ToolAttachment(
    val id: String = "",
    val name: String = "",
    val mime: String = "application/octet-stream",
    val size: Long = 0L,
    /** `image` or `file`; unknown values are preserved as host tokens. */
    val kind: String = "file",
)

@Serializable
data class DeliveryState(
    val sentAt: Long? = null,
    val readAt: Long? = null,
    val failedAt: Long? = null,
    val error: String? = null,
)

/**
 * Real turn/run boundaries for a user message that starts an assistant turn
 * (host-protocol section 8.7). [startedAt]/[endedAt] are epoch milliseconds
 * from host turn/run boundaries; [endedAt] is absent while running. Hosts
 * omit the whole block when the timing is unknown; clients never fabricate it.
 */
@Serializable
data class TurnTiming(
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val status: String = "running",
)

@Serializable
data class TranscriptItem(
    val id: String,
    val role: String = "assistant",
    val kind: String = "message",
    val text: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val status: String? = null,
    val runId: String? = null,
    val model: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val tool: ToolState? = null,
    val delivery: DeliveryState? = null,
    /** Optional turn timing on the user message that starts a turn. */
    val turn: TurnTiming? = null,
    val editOf: String? = null,
    val retryOf: String? = null,
    val meta: JsonObject? = null,
    /**
     * Structured payload on a collapsed subagent or Agent Teams update notice
     * (docs/host-protocol.md 8.9). Hosts set it only with capabilities.agentUpdates;
     * old clients and hosts without the capability keep rendering [text].
     */
    val agentUpdate: AgentUpdate? = null,
)

/**
 * Structured subagent and Agent Teams update payload carried by a `notice`
 * transcript row (docs/host-protocol.md 8.9). Every field except [family],
 * [type] and [title] is optional; unknown fields are ignored and all ids,
 * labels and status labels are shown as the host supplied them.
 */
@Serializable
data class AgentUpdate(
    val family: String = "",
    val type: String = "",
    val title: String = "",
    val label: String? = null,
    val summary: String? = null,
    val status: String? = null,
    val statusLabel: String? = null,
    val actor: Actor? = null,
    val team: Team? = null,
    val task: Task? = null,
    val members: List<Member> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val turn: Int? = null,
    val groupId: String? = null,
    val order: Long? = null,
    val startedAt: Long? = null,
) {
    @Serializable
    data class Actor(
        val name: String? = null,
        val sessionId: String? = null,
    )

    @Serializable
    data class Team(
        val id: String? = null,
        val name: String? = null,
    )

    @Serializable
    data class Task(
        val id: String = "",
        val attemptId: String? = null,
        val status: String? = null,
    )

    @Serializable
    data class Member(
        val id: String? = null,
        val name: String = "",
        val role: String? = null,
        val status: String? = null,
    )

    @Serializable
    data class TaskItem(
        val id: String = "",
        val subject: String? = null,
        val assignee: String? = null,
        val status: String? = null,
    )
}

@Serializable
data class Transcript(
    val items: List<TranscriptItem> = emptyList(),
)

@Serializable
data class ActiveRun(
    val runId: String,
    val startedAt: Long = 0L,
)

@Serializable
data class InteractionOption(
    val id: String,
    val label: String = "",
    val description: String? = null,
)

@Serializable
data class InteractionQuestion(
    val id: String,
    val prompt: String = "",
    val kind: String = "text",
    val options: List<InteractionOption>? = null,
    val required: Boolean = true,
    val allowEmpty: Boolean? = null,
    /** Choice only: typed "Other" answer row is allowed (host questionCustomAnswers). */
    val allowCustom: Boolean? = null,
    /** Choice only: multiple option ids may be selected. */
    val multiSelect: Boolean? = null,
    val defaultValue: String? = null,
)

@Serializable
data class QuestionAnswer(
    val questionId: String,
    val optionId: String? = null,
    /** Typed/Other answer for an allowCustom choice; trimmed before sending. */
    val custom: String? = null,
    /** Selected option ids for a multiSelect choice (empty list = skip when allowEmpty). */
    val selected: List<String>? = null,
    val text: String? = null,
)

@Serializable
data class InteractionAnswer(
    val optionId: String? = null,
    /** Typed/Other answer for a top-level allowCustom choice; trimmed before sending. */
    val custom: String? = null,
    /** Selected option ids for a top-level multiSelect choice (empty list = skip when allowEmpty). */
    val selected: List<String>? = null,
    val text: String? = null,
    val answers: List<QuestionAnswer>? = null,
)

@Serializable
data class InteractionResolution(
    val status: String = "answered",
    val answer: InteractionAnswer? = null,
    val answeredAt: Long? = null,
    val answeredBy: String? = null,
)

@Serializable
data class Interaction(
    val id: String,
    val kind: String = "confirm",
    val title: String? = null,
    val prompt: String? = null,
    val detail: String? = null,
    /**
     * Additive v1.5.2: format of [detail]; only `"markdown"` is defined.
     * Absent or unknown means plain text (older hosts keep that behavior).
     */
    val detailFormat: String? = null,
    val options: List<InteractionOption>? = null,
    val questions: List<InteractionQuestion>? = null,
    val defaultValue: String? = null,
    val allowEmpty: Boolean? = null,
    /** Choice only: typed "Other" answer row is allowed (host questionCustomAnswers). */
    val allowCustom: Boolean? = null,
    /** Choice only: multiple option ids may be selected. */
    val multiSelect: Boolean? = null,
    val createdAt: Long = 0L,
    val expiresAt: Long? = null,
    val status: String = "pending",
    val resolution: InteractionResolution? = null,
)

@Serializable
data class RunningRun(
    val runId: String,
    val startedAt: Long = 0L,
)

@Serializable
data class SessionsPage(
    val sessions: List<SessionSummary> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class SearchResultItem(
    val session: SessionSummary,
    val match: String = "title",
    val snippet: String = "",
)

@Serializable
data class SearchResults(
    val results: List<SearchResultItem> = emptyList(),
)

@Serializable
data class SessionOpen(
    val session: SessionSummary,
    val transcript: Transcript = Transcript(),
    val pendingInteractions: List<Interaction> = emptyList(),
    val activeRun: ActiveRun? = null,
    /**
     * Additive v1.6: read-only built-in Agent Teams state for a root chat.
     * Absent for older hosts, Pi, child/subagent chats and hosts without Team
     * state; a present value replaces local Team state and an absent one clears
     * it (docs/host-protocol.md 8.11).
     */
    val team: TeamState? = null,
)

/**
 * Read-only built-in Agent Teams snapshot (protocol 1 additive v1.6,
 * docs/host-protocol.md 8.11). [enabled] is the root chat's saved Team mode
 * selection; [tasks] holds the non-deleted shared task board in host order;
 * [members] is a display roster snapshot; [failure] names an invalid persisted
 * task record while the last valid board stays shown. All fields default so
 * older/partial payloads decode safely.
 */
@Serializable
data class TeamState(
    val enabled: Boolean = false,
    val teamId: String? = null,
    val failure: String? = null,
    val updatedAt: Long? = null,
    val members: List<TeamMember> = emptyList(),
    val tasks: List<TeamTask> = emptyList(),
)

/** One shared Team task from the read-only board (protocol 1 additive v1.6). */
@Serializable
data class TeamTask(
    val id: String = "",
    val revision: Int? = null,
    val subject: String = "",
    val description: String? = null,
    /** Host status id; DSH uses pending, in_progress, completed. */
    val status: String = "",
    /** Display owner (DSH ownerName ?? ownerId); absent means unassigned. */
    val owner: String? = null,
    val ownerId: String? = null,
    val blockedBy: List<String> = emptyList(),
    val writeScopes: List<String> = emptyList(),
    /** Host-derived readiness; absent lets the client derive it from blockers. */
    val ready: Boolean? = null,
    /** Advisory host text, shown verbatim (DSH writeScopeWarnings). */
    val warnings: List<String> = emptyList(),
)

/**
 * Display roster snapshot for a root chat's agents. Same shape as an
 * `agentUpdate.members` entry; not authoritative over Team task owners.
 */
@Serializable
data class TeamMember(
    val id: String? = null,
    val name: String = "",
    val role: String? = null,
    /** Host activity token such as running, completed or inactive. */
    val status: String? = null,
)

@Serializable
data class PromptResult(
    val sessionId: String,
    val runId: String,
    val userItemId: String,
    /**
     * Additive v1.6.1: true only when the prompt was accepted into the active
     * run's pending input rather than starting a run now. Older hosts omit it
     * (default false). Clients ignore [runId] when queued.
     */
    val queued: Boolean = false,
    /** Additive v1.6.1: echoes the accepted delivery mode (`queue`/`steer`). */
    val delivery: String? = null,
)

/** Outcome of one executed host command (`session.command` result `command`). */
@Serializable
data class CommandResult(
    val name: String = "",
    /** `"success"` or `"error"`; an error is a completed command the user should see. */
    val kind: String = "success",
    val text: String? = null,
)

/**
 * Result of `session.command`. [matched] false means the line is not an
 * executable host command (no side effects; the client sends it as a prompt).
 */
@Serializable
data class CommandReply(
    val sessionId: String = "",
    val matched: Boolean = false,
    val command: CommandResult? = null,
)

@Serializable
data class StopResult(
    val sessionId: String,
    val stopped: Boolean = false,
    val runId: String? = null,
)

@Serializable
data class DeleteResult(
    val sessionId: String,
    val deleted: Boolean = false,
)

@Serializable
data class InteractionAnswerResult(
    val sessionId: String,
    val interactionId: String,
    val status: String = "answered",
    val answer: InteractionAnswer? = null,
)

@Serializable
data class PendingAlert(
    val session: SessionSummary,
    val interaction: Interaction,
)

@Serializable
data class ActiveRunAlert(
    val session: SessionSummary,
    val runId: String,
    val startedAt: Long = 0L,
)

@Serializable
data class AlertsSnapshot(
    val watching: Boolean = false,
    val pending: List<PendingAlert> = emptyList(),
    val activeRuns: List<ActiveRunAlert> = emptyList(),
)

@Serializable
data class RunError(
    val code: String = "bad-request",
    val message: String = "",
    val data: JsonObject? = null,
)

@Serializable
data class ApiError(
    val type: String = "error",
    val code: String = "bad-request",
    val message: String = "",
    val scope: String? = null,
    val data: JsonObject? = null,
)
