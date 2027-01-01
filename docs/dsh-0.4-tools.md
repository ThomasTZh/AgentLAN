# DSH 0.4 tools and AgentLAN

Reference for AgentLAN's support of DSH `0.4.0-rc.2`. It covers every shipped
DSH 0.4 tool package and model-facing tool, says which ones need first-class
phone support, and records the generic-rendering and safety rules the Android
app and DSH host must keep for everything else.

The review is based on the DSH 0.4.0-rc.2 `tool-catalog.md`, the DSH subsystem
and package documentation and source, the composed Web-preset tree, and an
isolated DSH 0.4 Web composition exercised with scripted tool calls. No live
DSH profile, running session, or AgentLAN product source was changed while it
was prepared.

## 1. Scope and recommendation labels

The shipped catalog has 37 tool packages, 86 model-facing tool entries and 84
unique tool names: `bash` and `pwsh` each appear in both one-shot and persistent
packages. `subagent_fork` is a second shipped instance alias of
`@deepseek-ai/dsh-tool-subagent`. The `terminal-panel` package also serves the
six `terminal_*` tools from Web sidebar terminals.

Profile-specific MCP servers and installed third-party plugins can add more
model-facing tools outside these 37 packages. They are not counted in the
matrix, but every rule for handling unknown tools and generic rows applies to
them too.

Recommendation labels used throughout:

- **First-class**: AgentLAN gives the tool a dedicated phone surface or uses its
  result/event to drive a first-class phone feature.
- **Generic-only**: an ordinary collapsed/expanded tool row with safe text and
  argument rendering is sufficient; no dedicated UI is planned now.
- **Future**: not first-class in this update; keep the generic row fallback and
  consider a dedicated surface later.
- **Not installed**: the package is not present in the tested DSH 0.4.0-rc.2
  distribution; only a generic fallback matters if a user installs it.

The tool row itself is always required. First-class support adds a phone
surface or typed data on top; it does not remove the generic row.

## 2. Scope approved for this update

First-class in this update:

- **Read-only built-in Agent Teams** is the main addition: Team mode/status, the
  shared task board, and member/subagent updates. Task mutations and Team-mode
  switching stay in DSH Web or model/agent actions; the phone does not offer
  them.
- **Plan mode and plan review** remain first-class.
- **Ask-user questions and approvals** remain first-class.
- **Existing session and conversation flows** (open/follow conversations,
  answer questions, approvals, stop/continue, model and thinking selection)
  remain first-class; this review does not move them to generic rows.

Everything else is generic-only, future, or not installed. In particular,
terminal/terminal-panel, goal, schedule, document, present, PTC nested calls,
plugin management, worktrees, exec-host, LSP, IM, browser/computer-use tools and
session-control tools are not first-class phone surfaces in this update.

## 3. Enablement in the tested DSH 0.4 Web composition

The tested DSH 0.4.0-rc.2 Web composition used the profile's default `general`
preset plus the shipped `standard`, `ptc`, `minimal`, `cordis` and `chat`
presets. Profile overrides, extra presets, MCP servers and third-party plugins
can change any row below; the matrix reports the enablement observed for the
tested composition.

Enablement keys used in the tables:

| Key | Preset or scope |
| --- | --- |
| `G` | Default `general` preset of the tested composition |
| `S` | `standard` preset |
| `P` | `ptc` preset. Its root registry exposes only `run_code` to the model; other mounted tools are callable inside `run_code` programs |
| `C` | `cordis` preset |
| `M` | `minimal` preset |
| `Ch` | `chat` preset |
| `root` | Mounted at profile root rather than in one preset |

Root-level profile behavior relevant to the tables:

- Agent Teams (`@deepseek-ai/dsh-agent-team` and
  `@deepseek-ai/dsh-tool-agent-team`) is mounted at profile root. The tested
  profile enables Team mode by default (`defaultEnabled: true`; DSH's default is
  `false`), so new root sessions and their descendants start with Team tools.
  Team tools are only offered while Team mode is enabled for the session.
- The terminal bundle mounts `@deepseek-ai/dsh-tool-terminal` and
  `@deepseek-ai/dsh-terminal-panel` at profile root, so their tools appeared in
  every tested session, including `G` and `M`. The terminal packages themselves
  are opt-in per DSH documentation.
- `@deepseek-ai/dsh-mcp-resources` is mounted at profile root, but its resource
  tools are effective only in sessions where MCP servers are configured.
- `@deepseek-ai/dsh-tool-session-control` is installed but its root row is
  disabled by default; enabling it requires the documented profile patch.
- `@deepseek-ai/dsh-tool-workspace-dependencies` is disabled in Web profiles by
  its desktop/primary-runtime condition.

Platform-gated rows were evaluated on a Linux host. On Windows, `bash` and
`pwsh` availability swaps where the composition says so.

## 4. Tool matrix

### 4.1 First-class tools

| Package | Tools | Purpose | Enablement | Recommendation | Safety / UX notes |
| --- | --- | --- | --- | --- | --- |
| `@deepseek-ai/dsh-tool-agent-team` | `team_task_create`, `team_task_get`, `team_task_list`, `team_task_update` | Shared Team task board: compare-and-set tasks with owner, blockers, write scopes, readiness and overlap warnings | `root`; offered while Team mode is enabled (tested default on). Observed in `G`, `S`, `C`, `M`; callable from `P` programs; `Ch` allowlist hides it | **First-class** (read-only phone board and Team status; tool rows stay generic) | One Team tree per root session; the board is stored only in the Lead/root session log. Read state from durable `team/task` events or the `agentTeam` projection, never from tool text alone. Tool results contain owner names, not owner ids. Phone must not mutate tasks or toggle Team mode. |
| `@deepseek-ai/dsh-tool-subagent` | `subagent`, `subagent_fork` (shipped alias), `list_subagent_models` | Spawn a fresh or forked continuable subagent; optional route discovery and selection | `G`, `S`, `P`, `C`; both `subagent` and `subagent_fork` are mounted in the Web presets | **First-class** as Team member/roster data; tool calls remain generic rows | Starts asynchronous children; result text is `started subagent <name>`. Child identity is in the `subagent/catalog` event: `name` is the agent name and `label` is its description. No raw prompt parsing for roster data. |
| `@deepseek-ai/dsh-tool-subagent-control` | `list_agents`, `send_message`, `wait_agent`, `interrupt_agent` | Discover the subagent tree, message another agent, wait for inbox input, interrupt owned descendants | `G`, `S`, `P`, `C`; tested General configuration sets `interrupt: false`, so `interrupt_agent` is not offered there | **First-class** for member/status updates; tool rows generic | `list_agents` returns a human-readable roster (capacity line and `name [status] - description` rows), not structured JSON. Built-in Team messages use `agent-message`/`subagent-settled` user messages. Interruption is ancestor-only and disabled by default in the tested composition. |
| `@deepseek-ai/dsh-tool-ask-user` | `ask_user_question` | Ask one or more questions for confirmation, a choice, or missing information; blocks by default | `G`, `S`, `P`, `C`; default blocking mode. Timed mode is opt-in and was not enabled in the tested profile | **First-class** (maintain existing question/answer interaction) | Result is compact JSON `{"answers":[{"id","selected","custom"?}]}`. Live child agents cannot call it (`DELEGATED_CALLER`). Timeout is never approval. Approval-intent questions need fixed decision rendering; see section 6. |
| `@deepseek-ai/dsh-plan-mode` | `exit_plan_mode` | Present a Markdown plan for review through the user-questions seam and leave plan mode on approval | `G`, `S`, `P`, `C`; progressively disclosed only after plan mode has been active once | **First-class** (maintain existing plan Markdown and review flow) | Review request uses `intent.kind: "plan-review"`, options Approve/Keep planning, and the plan Markdown in `detail`. Approval returns `{approved:true}`; keep-planning returns an error with feedback; dismissed review returns `{approved:false}`. `/plan` host command and `plan/mode` state also exist. Do not derive plan capability from the initial tool list. |

### 4.2 Generic-only tools

| Package | Tools | Purpose | Enablement | Recommendation | Safety / UX notes |
| --- | --- | --- | --- | --- | --- |
| `@deepseek-ai/dsh-tool-bash` | `bash` | One-shot `bash -c` command with description, workdir, timeout and background-job option | `G`, `S`, `P`, `C`; platform-gated; not `M` (persistent bash) or `Ch` | **Generic-only** | Runtime Web schemas add `sandbox_permissions` and `justification` for escalation; accept extra arguments. Long output is truncated to its tail with a saved-file path. Escalation requests approval. |
| `@deepseek-ai/dsh-tool-fs` | `read`, `read_image`, `write`, `edit`, `apply_patch` | Read line-numbered UTF-8 files, read images, write/edit files, apply multi-file patches | `G`, `S`, `P`, `C`; `M` enables only `read_image`; not `Ch` | **Generic-only** | `read_image` returns a text envelope plus an image content block with an attachment reference. File mutations add diff metadata in `tool/result.meta`; mutator schemas add sandbox arguments. Never inline image bytes in the transcript; keep future diff/image previews optional. |
| `@deepseek-ai/dsh-tool-fs-search` | `glob`, `grep` | Find files and search file contents; caps results and reports a saved full list | `G`, `S`, `P`, `C`; not `M` or `Ch` | **Generic-only** | Plain text output, possibly large. File contents are untrusted text; render as text and never as executable instructions or links. |
| `@deepseek-ai/dsh-tool-jobs` | `job_kill`, `job_list`, `job_output` | Read, list and kill background jobs from bash, terminal and PTC producers | `G`, `S`, `P`, `C`; not `M` or `Ch` | **Generic-only** | `job_output` can be large. Background completion notices use the non-human `tool-jobs` user-message source and stay out of the transcript; job tool rows remain visible. |
| `@deepseek-ai/dsh-tool-skill` | `skill` | Load the full instructions for a skill | `G`, `S`, `P`, `C` | **Generic-only** | Skill text can be long; render as bounded text. Loading a skill changes model behavior; the phone displays the tool row and does not execute anything. |
| `@deepseek-ai/dsh-mcp-resources` | `list_mcp_resource_templates`, `list_mcp_resources`, `read_mcp_resource` | List MCP resource templates/resources and read one resource by URI | `root`; resource tools appear only for sessions with configured MCP servers | **Generic-only** | Read-only, but MCP content is untrusted and can be large. Never auto-fetch a URI or turn resource content into phone actions. |
| `@deepseek-ai/dsh-tool-terminal` | `terminal_open`, `terminal_send`, `terminal_read`, `terminal_list`, `terminal_signal`, `terminal_close` | Owner-isolated persistent PTY sessions: open, send, read bounded scrollback, list, signal, close | `root` via the Web terminal bundle; observed in every preset including `G` and `M` | **Generic-only** (future terminal panel) | Output includes ANSI/control characters, prompt decoration and footers such as `[wait: stdin_read]`, `[session: running]` and `[lines: a-b of n]`. Sanitize and cap it. `terminal_send` carries viewport/waitReason/sessionStatus/truncated in `tool/result.meta`. No phone-side terminal input. |
| `@deepseek-ai/dsh-terminal-panel` | `user_terminal_list`, `user_terminal_read` | List terminals the user controls in the Web side panel and read their rendered screen | `root` via the Web terminal bundle; observed in every preset | **Generic-only** (future read-only panel) | The rendered user terminal can contain secrets. Read-only by design; the phone must never type into or execute from user terminal output. |
| `@deepseek-ai/dsh-tool-cordis` | `cordis_inspect` | Read-only inspection of runtime providers, methods and input schemas | `S`, `P`, `C`; not `G` | **Generic-only** | Output can be large and exposes runtime internals. It cannot invoke business methods or modify the runtime. |
| `@deepseek-ai/dsh-tool-web` | `web_search`, `web_fetch` | Search the web and fetch one URL as text through the `ctx.web` service | `S`, `P`, `C`, `Ch`; not `G` in the tested composition. `web_search` is provider/credential dependent | **Generic-only** | Web content is untrusted. Render as bounded plain text, keep source URLs as text, and never auto-open or auto-download from tool output. |
| `@deepseek-ai/dsh-tool-todo` | `todo_write` | Replace the session checklist; emits a log-only `todo/write` event | Configured in `G`, `S`, `P`, `C` with `allowParallelInProgress: true`, but not exposed in any tested request list; see section 5.5 | **Generic-only** | Do not build a checklist against an absent tool. If DSH later exposes it, tool output is a short count line and `todo/write` is session UI state, never a transcript row. |
| `@deepseek-ai/dsh-tool-registry-ptc` | `run_code` | Execute a TypeScript program against the tools offered through the PTC SDK | `P` only: the model-facing root exposes only `run_code` | **Generic-only** (future nested PTC sub-call rendering) | Code and arguments can be large. Bridged nested calls are log-only `tool/ptc-dispatch-start` / `tool/ptc-dispatch` events, not `tool/call` + `tool/result`. Do not duplicate or emit them as transcript rows. |

### 4.3 Future tools in other presets or opt-in bundles

| Package | Tools | Purpose | Enablement | Recommendation | Safety / UX notes |
| --- | --- | --- | --- | --- | --- |
| `@deepseek-ai/dsh-tool-session-control` | `session_send_message` | Send a message to another ordinary session; caller is recorded as sender | Installed; root row disabled by default and not offered unless a profile patch enables it | **Future** | Cross-session messaging can reach other workspaces, has no runtime rate limit and can create automatic reply loops. Enable only when the user explicitly asks. |
| `@deepseek-ai/dsh-plugin-manager` | `plugin_manager` | List and manage plugins/bundles, install/remove bundles, manage version exemptions | Root service enabled; tools in `S`, `P`, `C`; not `G` | **Future** | Very high risk. Actions require `danger-full-access` or per-call approval and affect every session in the profile. Installation can run allowed build scripts; version exemptions risk crashes/data loss. No phone management UI. |
| `@deepseek-ai/dsh-plugin-market` | `plugin_market` | List configured market indexes, bundles and versions | Root service enabled; tools in `C` only; disabled in `S` and `P`; not `G`; tested indexes empty | **Future** | Read-only, but market titles, descriptions and authors are third-party untrusted text. It only feeds `plugin_manager` target selection. |
| `@deepseek-ai/dsh-tool-document` | `document_convert`, `document_recalculate`, `document_render` | Convert Office documents, recalculate spreadsheets and render pages/sheets as images | `S`, `P`; tools are declared only after a successful Office skill load; not in the initial catalog | **Future** (generic row with safe image-handling now) | `document_render` returns text labels plus one image block per rendered page/area; convert/recalculate return a temporary file path in text. LibreOffice Kit is required. Image blocks must render as safe placeholders until previews exist. |
| `@deepseek-ai/dsh-tool-present` | `present` | Declare existing files as final deliverables; records paths and descriptions without copying contents | `S`, `P`, `C`; not `G` | **Future** (generic row now; natural candidate for download/deliverable cards) | Result text is `Presented <path>` and a durable `deliverables/presented` event carries absolute paths/descriptions. Paths may be outside the workspace; fetch bytes only on explicit user action through authenticated host download. |
| `@deepseek-ai/dsh-tool-pwsh` | `pwsh` | One-shot PowerShell command, mirroring bash for Windows | Installed; platform-gated and disabled on non-Windows hosts in the tested composition | **Future** (Windows only) | Generic row; same sandbox escalation arguments and output bounds as bash. |
| `@deepseek-ai/dsh-tool-bash-persistent` | `bash` (same model-facing name as one-shot bash) | Persistent PTY bash whose working directory and environment persist for one agent | `M` on non-Windows; not `G` | **Future** | Model-facing name collides with one-shot bash; generic row cannot distinguish them without session context. Output may contain terminal control text; state persists across calls. |
| `@deepseek-ai/dsh-tool-pwsh-persistent` | `pwsh` | Persistent PowerShell shell | `M` on Windows; not available on the tested host | **Future** | Windows-only counterpart of persistent bash; generic row. |
| `@deepseek-ai/dsh-tool-goal` | `create_goal`, `get_goal`, `update_goal` | Persist a session goal and let automatic continuation rounds keep working; edit, pause, resume, complete or block it | `S`, `P`, `C`; not `G` | **Future** | `goal/change` is log-only. Continuation rounds inject `user/message` with `source.kind: "goal"` and `<goal_round>` text; the phone must not present automatic rounds as human prompts. Goals can run multiple turns and spend tokens while the phone is offline. Result JSON is `{goal, activation}`. |
| `@deepseek-ai/dsh-tool-schedule` | `schedule_create`, `schedule_edit`, `schedule_list`, `schedule_view` | Create and manage Host-wide scheduled tasks with RFC 5545 timing and existing/new Session targets | `S`, `P`, `C`; not `G` | **Future** | Subagents cannot call it. Deliveries inject `user/message` with `source.kind: "schedule"` into the target session. Host-wide tasks persist independently of Session activation and can run while the phone is offline. Results are JSON. |
| `@deepseek-ai/dsh-tool-str-replace-editor` | `str_replace_editor` | View, create, uniquely replace or line-insert in a file | Installed; not mounted in the tested Web profile | **Future** | Generic row if a user adds it; long output can be clipped with `<response clipped>`. Future candidate for file diff cards. |
| `@deepseek-ai/dsh-tool-session-query` | `session_event_read`, `session_event_search`, `session_event_trace`, `session_search`, `session_trace` | Opt-in read-only search, event lookup, lineage and exact event reads across sessions | Installed; not mounted (opt-in) | **Future** | Sensitive cross-session content. Workspace authority is derived from the exact calling session cwd; outputs are plain text with no byte truncation unless a spill policy is mounted. AgentLAN already has its own session search flow. |
| `@deepseek-ai/dsh-exec-host-policy` | `list_host`, `change_host` | List execution hosts and switch which host following tool calls run on | Installed; not mounted in the tested Web profile; only offered when a session may use more than one host | **Future** | Changes where files and commands execute; host downloads remain local. Multi-host behavior and security need explicit AgentLAN design before phone support. |
| `@deepseek-ai/dsh-experimental-tool-worktree` | `enter_worktree`, `exit_worktree` | Move a session into or out of a Git worktree, creating a branch/checkout when needed | Installed; not mounted in the tested Web profile (requires the worktree bundle) | **Future** | Changes the session working directory and emits a workspace-root change. AgentLAN workspace/file/download handling must adapt before this is exposed. |
| `@deepseek-ai/dsh-tool-workspace-dependencies` | `load_workspace_dependencies` | List bundled Python/library directories and Node/pnpm paths with versions | Installed; disabled in Web by its desktop/primary-runtime condition | **Future** (desktop only) | Exposes local paths and versions. Generic row if a Desktop host uses it; not available in Web. |

### 4.4 Packages not installed in the tested DSH distribution

| Package | Tools | Purpose | Enablement | Recommendation | Safety / UX notes |
| --- | --- | --- | --- | --- | --- |
| `@deepseek-ai/dsh-im` | `im_history`, `im_members`, `im_read`, `im_read_file`, `im_read_image`, `im_reply`, `im_send`, `im_send_file` | Read IM chat history/members/media and publish markdown messages, replies or files to allowed chats | Not installed in the tested DSH 0.4.0-rc.2 distribution; not mounted | **Not installed** | External chat I/O is high risk: outbound messages and files can leak data; uncertain sends must never auto-repeat. `im_read_image` returns an image block and `im_send_file` publishes local files. No phone IM surface. |
| `@deepseek-ai/dsh-experimental-browser-use-stagehand-native` | `stagehand_act`, `stagehand_extract`, `stagehand_navigate`, `stagehand_observe`, `stagehand_screenshot`, `stagehand_tabs` | Natural-language browser actions, extraction, navigation, observation, screenshots and tab management | Not installed; not mounted. Browser tools in a profile may instead come from configured MCP servers | **Not installed** | Browser actions can submit forms or change accounts. Screenshots return image blocks. Treat browser actions as approval-heavy; no phone automation. |
| `@deepseek-ai/dsh-tool-lsp` | `lsp` | Language-server queries: definition, references, implementation, hover | Not installed; requires a registered LSP provider | **Not installed** | Read-only code navigation; missing provider returns a structured `LSP_UNAVAILABLE` error. Generic row only if a deployment adds a provider. |
| `@deepseek-ai/dsh-tool-session-list` | `list_session`, `list_workspace` | Opt-in read-only listing of workspaces and non-subagent sessions with titles/times | Not installed; not mounted | **Not installed** | Exposes session metadata across workspaces without activating agents. AgentLAN already has a session list flow. |
| `@deepseek-ai/dsh-experimental-tool-subagent-oar` | `subagent_oar` | Delegate a task to a configured external Codex or Claude runtime | Not installed; not mounted | **Not installed** | External runtimes may act outside DSH approval and sandbox controls; the delegated execution takes no follow-up messages. Security review required before enabling. |

## 5. DSH 0.4 event and result shapes

### 5.1 Built-in Agent Teams

The built-in Team is rooted at one top-level session. Durable Team events are
log-only and live in the Lead/root session log; child sessions do not own the
task board.

- `team/mode`: `{ "enabled": boolean }`. It records the user's Team-mode
  selection. There is no slash command for Team mode; the DSH Web model menu
  changes it. New root sessions use the deployment's `defaultEnabled` value.
- `team/task`: `{ "version": 2, "teamId": "<root-session-id>", "task": { id,
  revision, subject, description, status, ownerId?, ownerName?, blockedBy[],
  writeScopes[] } }`. Status values are `pending`, `in_progress`, `completed`
  and `deleted`. The event stores whole task snapshots; every mutation advances
  `revision`.
- `agentTeam` session projection: `{ enabled, tasks, failure? }`.
  `TeamTaskView` adds computed `ready` and `writeScopeWarnings` to each task.
  Deleted tombstones are filtered out of `tasks`. A historical task board with
  no saved mode selection projects as enabled. An invalid persisted record
  keeps the last valid task list and names the first rejected record in
  `failure`.
- `team/member`, `team/message/queued` and `team/message/delivered` remain
  decodable historical records; new built-in Team does not write them.

Model-facing `team_task_*` results are compact JSON. Observed shapes:

```json
// team_task_create result
{"id":"task-1","revision":1,"subject":"Example task","description":"Example task details","status":"pending","blockedBy":[],"writeScopes":["src/a"],"ready":true,"writeScopeWarnings":[]}

// team_task_update claim result
{"id":"task-1","revision":2,"subject":"Example task","description":"Example task details","status":"in_progress","blockedBy":[],"writeScopes":["src/a"],"ready":false,"writeScopeWarnings":[],"owner":"lead"}

// team_task_list result
{"tasks":[{"id":"task-1","revision":2,"subject":"Example task","description":"Example task details","status":"in_progress","blockedBy":[],"writeScopes":["src/a"],"ready":false,"writeScopeWarnings":["write scopes overlap with task-2"],"owner":"lead"}]}
```

Team tool results expose an owner **name** in `owner`, not `ownerId`; the
durable event snapshot has `ownerId` and `ownerName` when an owner is known.
Team tool calls remain ordinary transcript tool rows. The phone's Team board
must be built from durable events or the `agentTeam` projection, not by parsing
tool result text. Team task changes do not wake agents or end waits; messaging
is a separate action.

### 5.2 Built-in subagent and update sources

`subagent/catalog` version 3 adds the agent `name` while `label` is the
creation description:

```json
{
  "version": 3,
  "childId": "s_child",
  "childCreatedAt": 1800000000000,
  "mode": "continuable",
  "label": "Review the patch",
  "name": "reviewer"
}
```

Old AgentTeams records may use labels such as
`agent-teams:<team>:<member>`; new built-in Team does not. New Team members are
ordinary continuable subagents. A parent's standard subagent catalog is the
member roster source; `teamId` is the root session id.

Standard subagent update messages use:

- `agent-message`: `source: { kind: "agent-message", form: "relay",
  senderSessionId }`; text begins `Agent <name> sent a message: `.
- `subagent-settled`: `source: { kind: "subagent-settled", form: "notice",
  summary, stopReason?, senderSessionId }`. `stopReason` is new in 0.4 and is
  authoritative when present; historical notices omit it.
- `team-message` remains decodable for old records, but new sends use the target
  agent inbox instead.

`list_agents` returns a human-readable text roster (capacity line and
`name [status] - description` rows). Treat it as display text, not as
authoritative structured board state.

### 5.3 Plan mode and questions

- `exit_plan_mode` is progressively disclosed: it is absent from a session's
  request tool list until plan mode has been active once. Plan mode state is
  logged as `plan/mode { active: boolean }`; the client-facing projection
  exposes `{ active, pending }`. Plan mode is soft guidance, not sandbox
  enforcement.
- The `/plan` command logs `command/run`, `plan/mode` and `command/done`.
  AgentLAN's host-command and autocomplete flows already cover `/plan`.
- Plan review from `exit_plan_mode` uses one question with id `plan-review`,
  header `Plan review`, options `Approve` / `Keep planning`, the plan Markdown
  in `detail`, and `intent: { kind: "plan-review", approve: "Approve", callId }`.
  Approval returns `{ approved: true }`; keep-planning fails with
  `PLAN_REVISION_REQUESTED` and feedback; a dismissed review returns
  `{ approved: false }` and ends the turn.
- `ask_user_question` in blocking mode returns compact JSON
  `{"answers":[{"id":"...","selected":["..."],"custom"?: "..."}]}`. A live child
  agent is rejected with `DELEGATED_CALLER`.
- Timed mode is opt-in and was not enabled in the tested presets. If a
  deployment enables it, a timeout returns
  `{"pending":true,"callId":"...","message":"..."}` and a late answer arrives as
  a `user/message` with
  `source: { kind: "user-question-reply", callId, outcome: "answered" }` and
  JSON text `{ kind: "answer_to_pending_question", tool: "ask_user_question",
  callId, questions, answers }`.
- `AskUserQuestionIntent` in DSH 0.4 also has `kind: "approval"` for
  computer-use permission decisions (fixed approve/reject labels, optional
  remember and display text). This is presentation intent; the answer encoding
  is unchanged.

### 5.4 Log-only events and non-human user messages

These events are durable session data but must not become ordinary transcript
rows:

- `team/mode`, `team/task`, `plan/mode`, `todo/write`, `deliverables/presented`,
  `goal/change`, historical `schedule/change`, `tool/ptc-dispatch-start`,
  `tool/ptc-dispatch`, `job/registered`, `job/settled`, `command/run`,
  `command/done`, `subagent/catalog`, `subagent/descriptor`, `session/title*`
  and compaction events.
- `deliverables/presented` carries `{ turn, callId, files: [{ path,
  description? }] }` from a successful final `present` result.
- `goal/change` carries a complete post-mutation goal snapshot or a tombstone.
  New schedule tasks live in Host storage, not in session events.

Non-human `user/message` sources include `agent-teams` (historical),
`subagent-settled`, `agent-message`, `team-message` (historical),
`runtime-context`, `skill-catalog`, `agent-instructions`, `skill-invocation`,
`compact-checkpoint`, `plan-mode`, `agent-teams-command`, `tool-jobs`,
`repeat-tool-reminder`, `goal`, `schedule` and `user-question-reply`.

- Keep system context sources such as runtime context, skill catalogs,
  compaction checkpoints, tool-job notices and repeat-tool reminders out of the
  transcript.
- Map `agent-message`, `subagent-settled` and `team-message` to collapsed
  `agentUpdate` rows using `name` from the version-3 catalog, falling back to
  `label` and then the session id. Use `stopReason` when a settlement supplies
  it.
- `schedule` deliveries are user-originated scheduled prompts. They should be
  visible in the conversation, with their automatic source labelled, so the
  assistant's reply has context.
- `goal` rounds are automatic continuation prompts. Represent them as a
  goal/status notice (or a separate non-transcript goal status), not as a human
  prompt.
- `user-question-reply` is the late answer to a timed question. Update the
  original question or show a late answer only when timed mode is enabled.

### 5.5 `todo_write` anomaly (observed in DSH 0.4.0-rc.2)

The composed presets `general`, `standard`, `ptc` and `cordis` contain an
enabled `tool-todo` row with `allowParallelInProgress: true`. In the tested
DSH 0.4.0-rc.2 runtime, however:

- fresh General, standard, cordis and other preset sessions did not include
  `todo_write` in their model-facing request tool list;
- existing General sessions did not include it either;
- enabling the root `tool-todo` row with a profile overlay did not expose it;
- preset diagnostics reported no broken preset, and plan mode's
  `exit_plan_mode` still appeared after `/plan`.

This was not root-caused. For AgentLAN it means the todo tool is effectively
unavailable in this DSH release: do not build a checklist UI against it, keep
the generic row fallback for an unknown or later-appearing `todo_write`, and
re-check after a DSH update. If it becomes active, its tool result is a short
count line, and `todo/write` is session UI state that must not become a
transcript row.

### 5.6 Tool result content, metadata and PTC dispatches

- `tool/result.message.content` is a DSH `ContentBlock[]`, not a string.
  Besides `{ type: "text", text }`, it can contain an image block such as
  `{ type: "image", attachment: { attachmentId, mediaType, bytes, width,
  height, name?, originalDimensions? } }`.
- Observed `read_image`: one text envelope (`<path>...</path>`,
  `<type>image</type>`, `<content>...</content>`) followed by one image block,
  with `tool/result.meta` `{ path }`.
- `document_render` returns one text summary, then a text location line and an
  image block per page or sheet area. MCP image results project to the same DSH
  image block when image admission succeeds, or to a text diagnostic when it
  fails. `im_read_image` and browser screenshots are other image-capable tools
  outside the default tool set.
- `tool/result` can carry `error: { name, code, reason? }` outside model-facing
  content when `isError` is true. `reason` is a user-facing failure reason, not
  model context.
- `tool/result.meta` is tool-owned presentation JSON: file diff metadata
  (`diffs`, `path`, `stopped`) for write/edit/apply_patch, a structured read
  window for read, `read_image` path, and for `terminal_send` the viewport,
  `waitReason`, `sessionStatus` and `truncated` fields.
- `present` returns short text lines and records `deliverables/presented`
  separately; file bytes never enter model messages.
- `run_code` is one normal tool call. Bridged nested tool calls are log-only
  `tool/ptc-dispatch-start` and `tool/ptc-dispatch` events with `rootCallId`,
  `parentCallId`, `subCallId` (for example `<parent>:ptc:1`), nested tool
  `name`, JSON `arguments`, and on settlement `isError`, `content` and optional
  `meta`/`error`. They are not duplicate `tool/call`/`tool/result` rows.

## 6. Safe generic rendering requirements

Every unhandled tool must render safely and informatively as a generic row.
The DSH 0.4 review identified these specific requirements.

### 6.1 Images and attachment blocks

- Join text blocks for the row body, but detect non-text blocks instead of
  silently dropping them. Do not put base64 or raw bytes in transcript items.
- Render a bounded placeholder or structured reference for image blocks, for
  example `[image 1024x768 image/png, 123 KB]` or an attachment metadata object
  with `attachmentId`, `mediaType`, dimensions and byte count.
- Fetch or display bytes only on explicit user action through the authenticated
  host path. Tool output images must not automatically become user attachments
  or trigger a new model request on the phone.
- If the phone has no image preview yet, keep the text envelope and a clear
  image indicator; never render a blank tool row.
- File/attachment blocks in tool results are opaque host data. Treat any
  non-text block the same way: bounded metadata/placeholder, no automatic
  open or download.

### 6.2 Truncation, spill and display bounds

- Tool producers already cap many results: `glob` and `grep` sample/cap and
  report a saved-file path; `bash` truncates to a tail with a saved path; file
  reads and patches are capped; terminal output is bounded viewport/scrollback.
- A mounted spill policy may replace oversized text or image results with a
  preview, an opaque locator and a retrieval hint. Session event reads and job
  output can still be large. Always cap the displayed row, keep an expand/detail
  path where the host provides full text, and never let raw tool output inflate
  an offline transcript or cache without a bound.
- Treat all tool output as untrusted text. Do not render tool output as
  Markdown that can create clickable external links or auto-downloads, and do
  not interpret it as instructions, shell commands or approval answers.

### 6.3 Extra sandbox arguments

Runtime Web schemas can add `sandbox_permissions` and `justification` to
mutating tools (`bash`, `edit`, `write`, `apply_patch` and `run_code`; the PTC
catalog also documents them). These fields are added by the sandbox escalation
layer and may be absent from a static tool catalog. Generic rendering must
accept additional argument keys without dropping the row or assuming a fixed
schema. A sandbox escalation triggers an approval request; show the approval
reason/justification clearly and never treat a previous approval as blanket
consent.

### 6.4 Terminal control characters

`terminal_open`, `terminal_send` and `terminal_read` can contain ANSI escape
sequences, carriage returns, box-drawing characters and shell prompt chrome.
Sanitize or display them safely, preserve meaningful line breaks, cap the
displayed output and never feed terminal text back as input. `terminal_send`
also returns structured meta (`viewport`, `waitReason`, `sessionStatus`,
`truncated`) that can be ignored by a generic row but is available for a future
terminal panel. `user_terminal_read` can contain secrets; it is read-only.

### 6.5 Approval-intent questions and timed questions

- `AskUserQuestionIntent` kinds are presentation hints; the answer encoding is
  `{ answers: [{ id, selected, custom? }] }` for both.
- An `intent.kind: "approval"` question (computer-use permissions) has fixed
  approve/reject labels and optional remember/display metadata. Render it as a
  fixed approval decision with no free-text custom answer and no skip option.
  Do not let it fall through to a generic choice with `allowCustom`/`allowEmpty`.
- `plan-review` keeps its existing plan Markdown + Approve/Keep planning
  presentation with `detailFormat: "markdown"`.
- Timed `ask_user_question` is not enabled in the tested profile. If enabled,
  the foreground result may be pending rather than answered; the question
  remains answerable and a late answer arrives as `user-question-reply`. A
  timeout is never approval, and a skipped answer is not permission.

### 6.6 PTC nested dispatches

`run_code` is the only direct model-facing PTC tool. A generic row should show
the outer `run_code` call and its output. Nested tool activity is recorded as
`tool/ptc-dispatch-start` and `tool/ptc-dispatch` log-only events. Do not turn
those into duplicate top-level transcript rows. A future PTC renderer can group
sub-calls under the outer program using `rootCallId`/`parentCallId` and
`subCallId`.

### 6.7 Built-in Team and subagent event handling

- Keep Team state in a separate first-class phone surface: root Team mode from
  `team/mode` or the `agentTeam` projection, task rows from `team/task` /
  `agentTeam`, and the projection's `failure` as an attention/error warning.
- Do not expect `team/task` events in child sessions; the root/Lead session owns
  the board. Deleted tasks are tombstones in the log and absent from the
  projection's active `tasks`.
- Build member/update rows from standard subagent data: `subagent/catalog`
  version 3 `name`, `agent-message` relays and `subagent-settled` notices (use
  `stopReason` when present). Old `agent-teams` sources and `agent_teams_*`
  tools are historical only and should remain readable in old logs.
- Tool calls to `subagent`, `subagent_fork`, `list_agents`, `send_message`,
  `wait_agent` and `team_task_*` remain generic tool rows; do not parse
  `list_agents` text as authoritative structured state.
- Team task changes do not wake agents, add inbox messages or end waits. Phone
  UI must not imply that a task change started or completed an agent.

### 6.8 Tool errors and unknown tools

- Treat `tool/result.message.isError`, `tool/result.error` and a tool's own
  error text as a failed tool row. Use the structured error code for internal
  handling and the user-facing reason only as display text.
- Unknown tool names, extra properties and unknown content block types must
  still produce a readable generic row with safe truncation; do not crash the
  transcript or hide later items.
- Tool output never drives phone-side navigation, downloads, approvals or
  message sending automatically.

## 7. Verification notes and open items

Verified against DSH 0.4.0-rc.2 source/documentation and isolated test sessions:

- Catalog coverage: all 37 package sections, 86 tool entries, 84 unique names,
  plus the `subagent_fork` alias of `tool-subagent`. Every package and tool name
  appears in section 4.
- Tested in an isolated DSH 0.4 Web composition with scripted tool calls:
  Team task create/claim/list with overlap warnings; `terminal_open`,
  `terminal_list`, `terminal_send`, `terminal_read`, `terminal_close`;
  `read_image`; `present`; `schedule_create`/`schedule_list`; `create_goal` and
  goal continuation rounds; `run_code` with a nested Team task call; `/plan`
  command and progressive `exit_plan_mode` disclosure.
- Source-verified but not executed interactively: blocking
  `ask_user_question` answer flow, plan-review answer flow, `document_*`
  rendering, plugin manager/market, MCP resources and platform-only tools.

Open items:

- Root cause of the missing `todo_write` in DSH 0.4.0-rc.2. Re-check after a DSH
  update before adding any checklist UI.
- `web_search` availability is provider/credential dependent; verify in the
  profiles a phone follows.
- `goal`, `schedule` and timed `user-question-reply` user-message sources need
  handling if AgentLAN follows sessions that use those features; dropping them
  leaves unanchored assistant replies.
- Exact model-facing tool lists vary with profile presets, MCP servers and
  installed plugins. The generic row contract and unknown-tool handling must be
  independent of any single profile.
