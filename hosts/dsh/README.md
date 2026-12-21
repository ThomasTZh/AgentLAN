# AgentLAN DSH host (`@agentlan/dsh-host`)

The DSH helper host. It is a **DSH plugin** loaded into the DSH `web` profile:
inside the `dsh web` process it reads DSH host services (sessions, history,
prompts, models, workspaces, uploads, approvals and user questions) and exposes
them to the AgentLAN Android app on the local network using the AgentLAN host
protocol
([`docs/host-protocol.md`](../../docs/host-protocol.md)).

The plugin row requires the DSH services mounted by the web profile
(`sessionController`, `workspaceRegistry`, `agents`, plus the optional
`sessionQuery`, `sessionTitle`, `fileUploads`, `directoryPickerController` and
`agentDefaultModel`). It does not start, stop or restart DSH, and it does not
replace the DSH web UI:
DSH keeps its web UI and shared sessions, while the phone gets native AgentLAN
chat on default port **3083**.

## What it advertises

| Capability | Value | Notes |
| --- | --- | --- |
| `rename`, `pin`, `archive` | `true` | Uses DSH `sessionController.rename` and `workspaceRegistry` archive/pin. Archive is DSH's "hide" operation. |
| `delete` | `false` | DSH host services expose no session-deletion seam; `sessions.delete` returns `Not supported yet: deleting chats.` |
| `search`, `create` | `true` | Session title + message search, new chats in a workspace. DSH full-text search is used when its session-query index is enabled; otherwise message search falls back to a literal event scan (see "Search and folder browse fallbacks"). |
| `browse` | `true` | Folder browse inside allowed roots. Uses DSH `directoryPickerController.list` when the composed picker serves `browse`; when it serves `native`, a host-side bounds-safe browser over `roots` is used (see "Search and folder browse fallbacks"). |
| `modelPicker`, `thinkingPicker` | catalog-dependent | Enabled when DSH returns a model catalog. Each model mirrors the levels of the same live DSH model catalog the DSH picker uses (`sessionController.modelCatalog` -> `llm.resolveModelInfo`): `reasoning.efforts` ids/names in DSH order and `reasoning.defaultEffort`; a model without reasoning advertises `thinking: []`; top-level `thinking` remains the union for old clients. `session.setModel`, `session.setThinking` and `sessions.create` validate per-model pairs and normalize invalid thinking in the documented fallback order. New chats follow DSH's own default selection and per-model defaults; see "New-chat default thinking" below. The catalog is refreshed from the runtime before `hello`/`/info`, on DSH catalog/provider changes and on model selection; changes broadcast the additive `catalog` event (see "Model and thinking catalogs"). |
| `images`, `files` | `true` when the DSH services exist | Images become DSH image prompt parts; general files become DSH upload receipts. |
| `editMessage`, `retryMessage` | `false` | Not exposed by the DSH host controller. |
| `stop`, `alerts`, `liveFollow` | `true` | Stop cancels the active DSH turn; alert subscribers get run finished/stopped/error events. |
| `interactions` | `true` | DSH approvals become `confirm` interactions; DSH user questions become `choice` (single or multi-select with custom answers), text, editor or question batches (plan review is a generic question batch). Any attached client can answer; the first accepted answer settles the interaction. |
| `questionCustomAnswers` | `true` | DSH `ask_user_question` custom typed ("Other") answers and multi-select option choices are exposed through the additive `allowCustom` / `multiSelect` / `allowEmpty` fields and `custom` / `selected` answer fields (protocol section 8.6). DSH web's answer shape `{ answers: [{ id, selected, custom? }] }` is produced exactly: single-select custom clears selected, multi-select keeps selected plus custom, free text and batches map the same way. `capabilities: { questionCustomAnswers: false }` hides the rich fields and keeps the legacy multi-select text fallback. |
| `deliveryTicks` | `true` | Cloud approximation of the Sent/Read phases; see "Delivery ticks" below. |
| `sandboxPolicy` | `true` when DSH's `sandboxPolicy` service is mounted | Read-only current sandbox/permission policy (`hello.sandbox`, `catalog.sandbox`, `SessionSummary.sandbox`); see "Sandbox permissions" below. |
| `agentUpdates` | `true` | Collapsed main-chat subagent and Agent Teams update rows (`notice` transcript items with the additive `agentUpdate` payload); see "Agent and team updates" below. |
| `fileDownload` | `true` | Authenticated `GET /agentlan/v1/download` streams any regular file readable by the host account (absolute path or `file://` URI) to the phone; LAN peer guard and session cookie are required and the path is not limited to workspace roots. See `docs/host-protocol.md` section 5.5. |

Other DSH-specific behavior:

- **No queue or steer.** While a DSH turn is running, `session.prompt` is
  rejected with `busy`; Stop must be used first.
- **Live follow.** Open sessions receive normalized `assistant`, `thinking`,
  `tool`, `transcript`, `run` and `delivery` events. DSH durable events and
  transient `agent/assistant-stream` deltas are normalized into stable item ids
  (`user_*`, `think_<turn>_<step>`, `asst_<turn>_<step>`, `tool_<callId>`),
  plus `update_<seq>` for collapsed subagent and Agent Teams rows.
- **Delivery ticks (cloud approximation).** DSH does not expose a prefill
  boundary, so the helper advertises `deliveryTicks: true` and approximates the
  documented prefill transitions:
  - `sent` when DSH starts an assistant stream attempt (the
    `agent/assistant-stream` start frame, emitted as the engine request is
    issued). Prompt submission, `turn/start` and `step/start` emit no tick
    because they can include preparation before the engine request.
  - `read` when the first model output begins: the first
    reasoning/tool-call/text stream chunk, or, as a fallback when no stream
    frames were observed, the first durable `assistant/message` with content or
    `tool/call` event. `read` is published before the corresponding item event.
  - There is no model-loading distinction on cloud: the helper never claims
    one, and a long cloud prefill shows only `sent` until output begins.
  - Ticks are per run and per user item: at most one `sent` and one `read`,
    extra steps/attempts add none, a `read` item is never downgraded, and a run
    that errors before `read` emits `failed` with the error message.
  - Delivery state is live information: the helper keeps the strongest block
    per user item in memory for this host process, so `sessions.open` returns
    `delivery` on those items after a reconnect. History from before the helper
    started, or for a run it never tracked, is returned without `delivery`.
- **Known live-follow limitation:** if the phone opens a chat while a DSH step
  is already streaming, text produced before the open appears when that step's
  `assistant/message` commits; later steps stream live.
- **Running state and activeRun (v1.5).** A summary's `running` flag is derived
  from the host's tracked active run, otherwise DSH's live `services.isRunning`
  status, never from a stale session-list row or cached `info.running` value.
  - `turn/end` deletes the tracked run, marks the session settled (until a new
    `turn/start` or accepted prompt), sets the cached `info.running` to false,
    and publishes the terminal `run` event with a summary whose `running` is
    false. It also broadcasts an updated `session` summary so list clients see
    the settled state. A delayed `agent/status` idle after `turn/end` therefore
    cannot rekindle `Running`, and a settled session is never advertised as
    running while DSH's status/list row still lags. The late status event may
    broadcast a corrected summary on its own when no tracked run exists.
  - `sessions.open` reconstructs a `run_turn_N` from a durable open turn only
    when DSH's live agent is actually running. A turn/start left without
    turn/end in a history-only or uncleanly stopped session reports
    `activeRun: null`, a settled summary and no phantom run. Reconnect and
    history reopen keep that result.
  - `sessions.list` and alert copies use the same rule, so a list row with a
    stale `running=true` is not shown as Working once the agent is idle or the
    turn is settled. A new prompt clears the settled marker, and a new durable
    turn start clears it before publishing the next run.
- **Main-chat thinking and tool calls in Agent Teams sessions (v1.5).** The
  captain's main-session items are ordinary `thinking`/`tool`/`assistant`
  transcript items interleaved with the collapsed `update_<seq>` rows in DSH
  durable event order; they are never folded into or replaced by an update row.
  Two host fixes keep them present and ordered when the session is busy:
  - `sessions.open` buffers live durable events and assistant-stream frames
    that arrive while `readSessionEvents` is pending (the log read can take
    about a second for a large Agent Teams history). After installing the log
    snapshot it replays the buffered entries in arrival order, so a thinking,
    `tool/call`/`tool/result` or update event emitted during the open is in the
    returned snapshot and in live state instead of being dropped. The buffer is
    also flushed into the normal live queue if the open fails.
  - Streamed thinking and answer items keep their stream start `createdAt` on
    commit; a history rebuild uses the same first-delta time stored in
    `assistant/message.data.stream`. This keeps live, history and reconnect
    ordering stable for clients that sort by `createdAt` (such as Android) when
    an Agent Teams member report or subagent settlement arrives while the
    captain is still streaming. The thinking row always precedes the step's
    answer row.
  - `test/agent-team-transcript.test.js` covers this with a sanitized slice of
    a real saved Agent Teams main-session transcript
    (`test-support/saved-agent-team-transcript.json`): complete thinking and
    tool rows around the `update_*` rows, an open during which late events
    arrive, and a mid-stream Agent Teams notice with pre-commit streaming
    frames.
- **Sandbox permissions (v1.3, read-only).** The helper reports DSH's current
  permission policy from DSH's own services: `ctx.sandboxPolicy` owns the
  file-effect mode (`read-only`, `workspace-write`, `danger-full-access`) and
  workspace root, `ctx.approval` owns the approval policy (`ask`, `never`), and
  `ctx.permissionPresets` bundles them into presets. `hello.sandbox` is the
  host default a new session receives (the default preset's bundle plus the
  deployment fallback root) with the selectable `presets` list;
  `SessionSummary.sandbox` is the effective policy for that session (its
  durable `sandbox/mode`/`approval/policy` knobs or defaults, the session
  workspace as `workspaceRoot`, and the matching preset, `custom` when none
  matches). Labels mirror DSH's permission UI (`Read Only`, `Workspace Write`,
  `Full access`, `Auto review`, `Custom`). A live `sandbox/mode`,
  `approval/policy` or `permission/preset` session event republishes the
  opened session's summary with the new policy; a changed host default
  (permission catalog invalidation or settings change) rebuilds
  `hello.sandbox` and broadcasts it in `catalog`. List rows use DSH's
  `permissions` projection hint to resolve cold sessions from their preset
  bundle; `sessions.open` folds the durable log it already reads for a cold
  session with no matching preset (`custom`). DSH's sandbox vocabulary governs
  file effects for confined commands and file tools and does not manage network
  access, so no network field is sent. `editable` is always `false`; the helper
  never writes a permission.
- **Agent and team updates (v1.3).** The helper folds background work in the
  main session's durable log into collapsed `notice` transcript items carrying
  the additive `agentUpdate` payload (protocol section 8.9), so the phone can
  show DSH web-style expandable rows without the desktop Agent Teams side
  panel. The rows are normal transcript items: `sessions.open` history, live
  `transcript` snapshots and reconnect all rebuild the same ids and fields from
  the log, and they are never folded into Work details groups.
  - Agent Teams member reports and control notices are `user/message` records
    with `source.kind = "agent-teams"` written by `@nanmicoder/dsh-agent-teams`
    (the live web profile). Member mail becomes `memberMessage` with the member
    name, `[Source task <id>, attempt_id <id>, status=<status>]` header
    (task id/attempt/status), first-line summary, team/group id and resolved
    child session; plan approval becomes a `teamNotice` with status
    `running`/`Approved`.
  - A successful `agent_teams_create` tool result becomes a `teamCreated` card
    row: `meta` supplies `team_id`, `team_name`, `phase` and `members`; the
    call arguments supply the team description and plan tasks; the row's `text`
    is the full create tool output and its status is `Staged` or `Running`.
  - `subagent/catalog` parent events record each child's label and creation
    time. A label of the form `agent-teams:<team>:<member>` resolves later rows
    to the member name and team; native subagent labels resolve to themselves.
  - `subagent-settled` notices become `subagentSettled` rows (`Subtask status
    updated`) with the resolved label, `Completed`/`Failed`/`Stopped` derived
    from DSH's runtime summary, the closing message in expandable `text`, and
    `startedAt` from the catalog. Native DSH `agent-message` relays and native
    Agent Teams `team-message` peer messages become `agentMessage` and
    `teamMessage` rows.
  - Rows carry `turn`, `order` (event sequence), `groupId` (`team:<teamId>`,
    `subagent:<childSessionId>`, or `member:<name>` before a team is known) and
    `startedAt` when known. Other non-human
    `user/message` context (runtime-context, skills, plan-mode notices,
    tool-jobs, compaction) stays out of the transcript. Agent Teams task-board
    state that only the plugin's state files hold is not read; inline expansion
    uses `text` plus `members`/`tasks` on team cards.
  - `capabilities: { agentUpdates: false }` disables the rows and the advertised
    flag. Native DSH subagent and team sources work without the plugin; the
    plugin's `agent-teams` message formats are parsed best-effort, with the
    full content always preserved in `text`.
- **Model and thinking catalogs (v1.2).** Thinking levels are fully
  model-driven and derived from DSH's authoritative runtime source, the same
  `sessionController.modelCatalog()` the DSH web picker calls
  (`llm.resolveModelInfo`). Each model's `thinking` list is its current
  `reasoning.efforts` mapped as `{ id, label: name }` in DSH order with
  `defaultThinking` from `reasoning.defaultEffort`; arbitrary effort ids,
  labels and order pass through unchanged, and a model with no reasoning entry
  advertises `thinking: []`. No level set is hardcoded by model or provider
  name, so a model whose runtime catalog is Off/Low/High/Max (such as
  `deepseek-official/deepseek-flash` when DSH reports those four efforts)
  shows exactly those four in that order, and a new or unseen model's own
  list flows through automatically. Catalogs are refreshed from the runtime
  before every `hello` and `/info`, before `sessions.create`/`setModel`/
  `setThinking`, on a DSH `model/selection` event, and when DSH emits its
  picker-refresh host events (`llm/adapters-updated`,
  `settings/document-updated`, `credentials/record-updated`,
  `credentials/reference-updated`). A changed catalog or derived
  `modelPicker`/`thinkingPicker` capability broadcasts the additive `catalog`
  event (full replacement); open sessions whose valid `model`/`thinking` pair
  changed are then republished with `session` `updated`, including
  selected-model changes made from the DSH desktop. Runtime refresh failures or
  timeouts keep the last known catalog rather than clearing it.
- **New-chat default thinking (v1.5).** A new chat follows the same default
  the DSH web/TUI creates, not a level remembered from another chat:
  - With no `model`/`thinking` params, `sessions.create` passes no selection to
    DSH, so DSH creates from its own `agentDefaultModel.currentSelection()`
    (default provider/model and its saved `reasoningEffort` when configured).
    The helper does not call `selectModel` here, so it cannot rewrite DSH's
    saved default with a model default or the last chat's level.
  - With an explicit `model` and no `thinking`, the helper selects that model
    with its `reasoning.defaultEffort` when DSH advertises one; a model without
    `reasoning.defaultEffort` is selected with no explicit effort, keeping
    DSH's provider default. This mirrors choosing the model in the DSH picker.
  - `hello.defaultThinking` is the default model's new-chat level: the saved
    `agentDefaultModel` effort when valid, otherwise the default model's
    `reasoning.defaultEffort`; `models[].defaultThinking` stays that model's own
    `reasoning.defaultEffort`. A saved effort invalidated by a catalog change
    normalizes to the default model's own default (or no explicit effort) for
    the next new chat instead of leaking an invalid pair.
  - Session summaries report an explicit valid effort, otherwise the model's
    `reasoning.defaultEffort`, otherwise no `thinking` (DSH is using the
    provider default; the model may still list levels). A model with no levels
    never has `thinking`. An explicit effort made invalid by a catalog change
    degrades to the model default and then the first level, so no summary
    advertises an invalid pair.
  - Model transitions in `model/selection` events and `session.setModel` keep
    the protocol's keep/default/first normalization; only new chats follow the
    DSH default selection described above.
- **Fast new-chat creation and session-local selection (v1.5).** Two DSH-side
  costs could make new chats slow or drop the connection while the app waited
  for `sessions.create`:
  - The helper now builds the new chat's summary from what creation already
    knows (workspace, title, selection/DSH default, sandbox) instead of calling
    `getSession`/`listSessions` immediately after creation. A full DSH session
    list over a large store (hundreds of sessions) takes seconds, so this
    removes it from the new-chat path. `sessions.open` and `sessions.list`
    still read the actual DSH row as before.
  - AgentLAN-initiated `session.setModel`/`session.setThinking` and explicit
    selections during `sessions.create` install the selection session-locally
    through DSH's `sessionController.agents.resolveAgent` +
    `selectForNextRequest` (the durable `model/selection` event and pending
    call selection) instead of `sessionController.selectModel`. The public
    `selectModel` also saves the global `agentDefaultModel`, which rewrites
    `cordis.patch.yml`; with DSH's live profile reload this can reload the
    whole profile and close every connected AgentLAN WebSocket with a 1001
    "host shutting down" frame while the new-chat command is still in flight.
    The session-local path still validates the pair through `ctx.llm.resolveCallConfig`
    and keeps the DSH default untouched. It falls back to `controller.selectModel`
    only when a DSH runtime does not expose the agent selection API (test
    fixtures and older versions). Selections made in the DSH desktop itself
    keep DSH's own behavior (they may still save the default and reload the
    desktop profile).
  - A `model/selection` event for a session the helper has no cached row for
    only refreshes the catalog; it no longer triggers a full session-list
    lookup. The next list/open reads the actual DSH state.
  - A slow `sessions.create` returns its normal result on the open WebSocket
    (heartbeats continue), and a failure returns the documented protocol error
    envelope while leaving the connection usable for a retry.
- **Work details timing (v1.2).** The helper records each durable `turn/start`
  and `turn/end` event time in the transcript state and attaches the additive
  `turn: { startedAt, endedAt?, status }` block to the user message item that
  starts the turn. `sessions.open` and `transcript` snapshots include it, so a
  reconnecting or reopened chat shows the same `Completed in` duration as a
  live client without relying on cached events. Status follows
  `mapTurnEndReason`: completed/max-tokens/blocked/forked are `finished`,
  aborted/interrupted are `stopped`, error is `error`. Turns without a
  `turn/start` time get no block, and no duration is invented. Live terminal
  `run` events keep the exact `turn/end` time as `endedAt`. The helper does not
  add an activity string; the client derives the live DSH-style activity title
  from the existing thinking/tool item events (protocol section 8.7).

## Search and folder browse fallbacks

DSH 0.2.1-rc.2 ships its web profile with two host features that AgentLAN's
phone cannot use directly; the helper keeps `search` and `browse` working
without changing DSH's configuration:

- **Message search** prefers `ctx.sessionController.search`. The shipped web
  profile mounts `session-query-sqlite` with `openAt: "never"` and
  `path: ":memory:"`, so DSH full-text search is disabled and the controller
  fails with `gateway/internal` (`SESSION_QUERY_SEARCH_DISABLED`). In that case
  the helper scans `ctx.sessionQuery.filterEvents` documents (current
  `user/message` and `assistant/message` text) for every visible non-subagent
  session using literal, case-insensitive, whitespace-flexible matching and
  returns bounded snippets. Title matches are still merged by the adapter.
  The scan is bounded to 200 sessions, 4 concurrent reads and 20 content hits;
  the controller path stays preferred whenever DSH search works.
- **Folder browsing** prefers `ctx.directoryPickerController.list`, but DSH's
  adaptive picker resolves to `native` on an attended desktop host (an OS
  chooser on that host's display, with no listing API for remote clients), and
  `list` refuses with `directory-picker/unavailable`. The helper then uses its
  own bounds-safe folder browser over the configured `roots` (directories only,
  dot-folders hidden, symlinks resolved and kept inside the roots), returning
  the same listing shape. The host-side browser also serves browse when the
  helper starts before DSH mounts its directory-picker controller (an optional,
  timing-dependent service observed in an isolated real-DSH host), so `browse`
  does not depend on that controller being present at plugin init. Capabilities
  stay accurate: `browse` is false only when neither the DSH browse picker nor
  a bounded host browser is available, and `search` is false when the
  session-query service is not mounted.

## Approvals and questions

The helper registers prepended, global Cordis waterfall listeners for
`approval/request` and `user-questions/request`. The DSH web bridge stays
downstream, so the DSH web UI keeps working; AgentLAN and the desktop can both
answer the same request.

- **Approvals** (`approval/request`) become a `confirm` interaction with
  `allow`/`deny` options. The answer resolves the DSH waterfall as
  `allowed-once` or `rejected`.
- **User questions** (`user-questions/request`) become `choice` (single-select
  or multi-select options, with `allowCustom: true` and `allowEmpty: true` so
  the client can show DSH web's "Other" typed answer and Skip), `text`
  (free-form), `editor` (free-form with `detail` content) or a `questions`
  batch when DSH sends several questions. Multi-select questions use
  `choice` with `multiSelect: true` and `allowCustom: true`; nested batch
  choices carry the same additive fields. A `plan-review` intent is a generic
  one-question `questions` batch with the plan in `detail` and no custom row.
  Answers map to DSH's `{ answers: [{ id, selected, custom? }] }` exactly:
  single-select custom is sent as `selected: []` plus `custom` and overrides
  any selected option; multi-select keeps selected option labels plus optional
  custom; free text is `custom`; every question appears once in a batch.
  When `capabilities.questionCustomAnswers` is false, the rich fields are
  omitted and multi-select uses the legacy comma-separated text fallback.
  DSH web's own answers (`custom` or `selected` arrays) are normalized back to
  `custom` / `selected` / `optionId` on the resolved AgentLAN interaction.
- **First accepted answer settles.** Any attached client or the DSH web UI can
  answer; the first accepted answer wins, later answers get
  `interaction-closed`, and exactly one `interaction` `resolved` event is
  published (`answeredBy: "agentlan"` for phone answers, `"dsh"` for web or
  durable-reply answers). Answering does not wait for the other side.
- **Web copy cleanup.** When AgentLAN answers first, the forwarded DSH web
  pending request is cancelled through the guarded
  `typertGateway.cancelRemoteEvent` path (DSH 0.2.1-rc.2) so a stale approval
  or question sheet closes on the desktop. The match is conservative (event,
  agent, tool name, call id, or question ids); if the gateway or a unique
  match is unavailable the answer still settles and the web sheet is left to
  DSH's own request lifecycle. Pending web copies are also cancelled when the
  helper stops.
- **Timed questions.** `ask_user_question` with a timed wait keeps the DSH
  question answerable after the foreground wait ends. When DSH reports
  `ASK_TIMED_OUT`, the interaction stays pending as a continued question; a
  phone answer goes through `ctx.userQuestions.answer` and is settled by the
  durable `user-question-reply` message. `REPLY_QUEUED` maps to
  `interaction-closed` (reason `reply-queued`); a rejected continued answer
  (`false`) withdraws the pending interaction.
- **Pending snapshots and relinking.** Pending interactions are part of
  `sessions.open.pendingInteractions`, `sessions.list`'s
  `pendingInteractions` count and the `alerts.watch` snapshot (`pending` with
  session summaries), so reconnecting devices and alert subscribers relink to
  an outstanding approval or question. Durable `approval/asked`,
  `approval/decided` and `user-question-reply` session events never create a
  second prompt; they only settle an interaction that already exists.
- **Fail closed.** With no attached AgentLAN client and no web answerer, an
  approval resolves `unavailable` and a question rejects `NO_PROVIDER` instead
  of hanging. With a client attached, the interaction waits for its answer.

## Install, start and stop

The helper runs inside `dsh web`; there is no separate daemon. Installing
writes under `~/.dsh` and activates with the DSH profile's patch reload (or on
the next `dsh --profile web` start). **Do not restart a running `dsh web` just
to install this** if a session you care about is active: a restart ends that
session. The helper never restarts DSH itself.

From the AgentLAN checkout, one command links the helper and its shared
toolkit and appends the plugin row:

```sh
bash hosts/dsh/scripts/install-into-profile.sh
```

`DSH_HOME` (default `~/.dsh`) and `DSH_PROFILE` (default `web`) override the
target. The helper imports the shared toolkit from `hosts/shared`, so the script
also links that package into the same profile (`@agentlan/host-shared`). DSH's
live profile reload watches the real directories behind linked packages in the
profile's `node_modules`; linking both lets a reload replace the helper and its
shared modules together. The script refreshes a marker comment in
`cordis.patch.yml` (and the shared files' mtimes) so a running DSH reconciles the
profile. Re-running the script repairs a running DSH whose helper became
inactive after an earlier live reload, without touching DSH sessions.

Installing must not stop DSH from launching. The installer validates the
existing profile with DSH's boot-free `dsh --profile web --dump-config` before
changing anything, writes `cordis.patch.yml` atomically with a timestamped
`cordis.patch.yml.bak-agentlan-*` backup, validates the candidate YAML when the
profile provides a YAML parser, and runs the same DSH check after the edit. If
the post-edit check fails it restores the previous patch. See "DSH launch
preflight and recovery" below for the environment overrides and the diagnostic
command.

The equivalent manual steps are:

```sh
DSH_HOME="${DSH_HOME:-$HOME/.dsh}"
PROFILE_DIR="$DSH_HOME/profiles/web"

# 1. Link the plugin package into the DSH local plugins directory.
mkdir -p "$DSH_HOME/local-plugins"
ln -sfn "$PWD/hosts/dsh" "$DSH_HOME/local-plugins/agentlan-dsh-host"

# 2. Add the linked plugin and shared packages to the web profile.
(cd "$PROFILE_DIR" && pnpm add -w "link:$DSH_HOME/local-plugins/agentlan-dsh-host")
(cd "$PROFILE_DIR" && pnpm add -w "link:$PWD/hosts/shared")

# 3. Add the plugin row to the profile patch (copy the rows from cordis.patch.yml).
#    Append to $PROFILE_DIR/cordis.patch.yml if not already present:
#      - insert:
#          - id: agentlan-dsh-host
#            name: '@agentlan/dsh-host'
#            config:
#              port: 3083
```

**Live-reload caveat.** If only `hosts/dsh` is linked, a live reload can
re-import the helper against an older cached `hosts/shared` module. The import
then fails and the helper entry stays enabled but inactive: the AgentLAN listener
on port 3083 stops and the phone reports "The host refused the connection." The
installer links `hosts/shared` and triggers the reload; on a profile installed
before that link existed, run the installer again once (or restart `dsh web`).

The profile uses `patchReload: live`; the running `dsh web` may pick the row
up immediately. If it does not, the plugin becomes active the next time
`dsh --profile web` starts (restarting DSH is the user's decision; it ends any
active DSH sessions).

**Start / activate:** start `dsh web` normally (`dsh --profile web`), or let
the live patch reload load the new row.

**Verify from the computer** (the PIN is read from its file, not echoed by the
check command):

```sh
curl -s http://127.0.0.1:3083/agentlan/v1/info
PIN=$(tr -d '\r\n' < "$HOME/.config/agentlan/dsh/pin")
curl -s -X POST http://127.0.0.1:3083/agentlan/v1/login \
  -H 'Content-Type: application/json' -d "{\"pin\":\"$PIN\"}" -i | head -1
```

Open the pairing page on the computer: `http://127.0.0.1:3083/pair`
(loopback only). The DSH console launch banner prints only the full LAN
address (`host:port`) and PIN, once per DSH process; the page still shows the
pairing URI and QR fields.

**Stop:** stop `dsh web` (stops the listener with the DSH process), or remove
the plugin row from the profile patch to have patch reload unload it.

**Uninstall:**

```sh
DSH_HOME="${DSH_HOME:-$HOME/.dsh}"
PROFILE_DIR="$DSH_HOME/profiles/web"

# 1. Remove the - insert block for id: agentlan-dsh-host and the
#    "# AgentLAN DSH host links:" marker line from
#    $PROFILE_DIR/cordis.patch.yml.
# 2. Remove both linked packages from the profile and the local plugin link.
(cd "$PROFILE_DIR" && pnpm remove -w @agentlan/dsh-host @agentlan/host-shared)
rm -f "$DSH_HOME/local-plugins/agentlan-dsh-host"
rm -f "$PROFILE_DIR/node_modules/@agentlan/host-shared"
# 3. Optional: remove the helper's PIN and staged uploads.
rm -rf "$HOME/.config/agentlan/dsh"
```

The AgentLAN helper does not change DSH settings, sessions or the DSH web UI.
Removing it leaves DSH sessions intact.

**Reloading helper code without restarting DSH:** the profile links
`hosts/dsh` as a symlinked package. DSH's HMR watches the profile patch and
reconciles modules on a content change: after editing files under `hosts/dsh`,
make a real content change to `~/.dsh/profiles/web/cordis.patch.yml` (for
example add or remove a comment in the `agentlan-dsh-host` row). HMR then
compares the loaded helper modules with disk and replaces the changed ones,
restarting only the AgentLAN plugin entry; no DSH restart is needed. Limits:

- HMR watches the linked `hosts/dsh` package directory only. Files under
  `hosts/shared` are outside every profile root, so changes there (including
  host-server fixes) are **not** hot-reloaded; they need a DSH restart.
- Plugin unload is bounded: the helper waits up to 3 seconds for the shared
  host server to stop, then force-closes its transport (HTTP, WebSocket and
  upgraded sockets) and returns, so a slow or stuck transport can never wedge
  DSH's HMR reload queue. The shared server also destroys the socket of a
  WebSocket client that vanished without a close frame, and `host.stop()`
  destroys remaining upgraded sockets before waiting on `server.close()`.
- If DSH reports that changed modules keep running previous code until a
  restart, or HMR is disabled, restart `dsh --profile web` at a safe time. Do
  not restart DSH while a run you care about is active.
- If an older helper build ever leaves the plugin entry stuck in DSH's
  "unloading" phase (its `server.close()` waiting on an abandoned socket), the
  HMR queue is wedged and further profile changes do not take effect; restart
  the DSH web process once at a safe time to load the fixed helper.

## DSH launch preflight and recovery

The helper is loaded inside `dsh web`; it never starts, stops or restarts DSH.
A helper start failure is caught and logged (`agentlan-dsh: host failed to
start: ...`), so a missing DSH service, a conflict on port 3083 or another
helper fault leaves DSH itself running. The reverse direction matters too:
installing the helper must not stop DSH from starting. The installer therefore:

- checks the existing profile with DSH's own boot-free
  `dsh --profile web --dump-config` before changing anything, and refuses to
  edit a profile DSH already cannot parse;
- writes `cordis.patch.yml` atomically (temporary file plus rename), keeps the
  previous content in `cordis.patch.yml.bak-agentlan-<timestamp>`, and
  validates the candidate YAML when the profile provides a YAML parser;
- runs `dsh --profile web --dump-config` after the edit and restores the
  previous patch if that check fails.

`AGENTLAN_DSH_BIN` selects the DSH command (default `dsh`).
`AGENTLAN_SKIP_DSH_VALIDATE=1` skips the DSH CLI check for a DSH build without
`--dump-config`; the YAML and structural checks still run. `--dump-config` is
boot-free: it does not start DSH or the AgentLAN helper and loads no model (it
does rewrite the profile's generated `cordis.yml`).

To diagnose a DSH launch failure, run from the repository root:

```sh
node hosts/dsh/scripts/dsh-launch-diag.mjs
# optional: include the managed-router state in the report
node hosts/dsh/scripts/dsh-launch-diag.mjs --router-state ../runtime/swift-server.json
```

The diagnostic reports the profile, the AgentLAN helper row and package links,
whether DSH can parse the profile (`dsh --profile web --dump-config`), and the
newest launcher log (`~/.local/state/dsh-web/launcher/logs/launcher-*.log`).
On a failed launch it names the failure signature and prints the recovery
steps. `--json` emits the same report for scripts. It never prints the DSH
auth token. Exit code 0 means no launch blocker was found, 1 means a blocker
was found, and 2 is a usage error.

### Known external failure: port 8080 occupied before DSH starts

Observed on 2026-12-20: the DSH Web launcher exited during startup with

```text
[dsh-web]   File ".../bin/ai-mode", line 301, in main
[dsh-web] RuntimeError: Port 8080 is occupied by an unmanaged server
```

The cause is outside AgentLAN. The `dsh` wrapper (`~/.local/bin/dsh`) runs
`ai-mode server router` for `dsh web`; `ai-mode` uses
`swift_inference.start_router_from_value`. A llama.cpp router from the previous
DSH session was still listening on `127.0.0.1:8080` after its tracking file
`runtime/swift-server.json` had been deleted. On 2026-12-19 09:40
`ai-mode image start` ran inside a DSH agent's bwrap sandbox
(`--unshare-pid`): `swift_inference.process_info()` could not see the host
router PID, while `swift_inference.stop()` still unlinked
`runtime/swift-server.json` (line 843 of the pre-fix file). The router stayed
up untracked, and the next `start()` refused at its port probe (pre-fix line
879), so DSH never launched.

The AgentLAN helper, installer and `cordis.patch.yml` row did not contribute:
the traceback happens in the wrapper before `node .../@deepseek-ai/dsh/lib/bin.js`
runs, the profile patch was unchanged, and DSH started with the helper row
both before and after the incident. The Pi session
`01a293f5-33e7-7113-bc95-0bc8f4afc0b6` diagnosed the failure from logs and
process state and made no file changes; the orphaned router was stopped and
DSH relaunched outside that session.

Recovery, in a normal terminal on the computer (not inside a DSH agent
sandbox):

```sh
ss -ltnp 'sport = :8080'   # identify the owner; only stop it if you recognise it
fuser -k 8080/tcp          # stop the orphaned local llama.cpp router
# then relaunch DSH (the DSH Web launcher or `dsh web`)
```

`ai-mode server stop` cannot remove an orphan whose tracking file is missing.
The durable external fix is implemented in the localLLMsetup source
(`integration/swift_inference.py`) and is deployed to
`~/.config/local-ai/swift_inference.py` with
`python3 scripts/deploy-integration.py install` (or a targeted copy of that
file; verify with `python3 scripts/deploy-integration.py verify`). In that
version `stop()` keeps tracking state when an invisible router owns the port
and never signals an unverified process, while `start()` adopts a compatible
router already serving on the port, recreating tracking state when the PID is
visible and logically adopting without touching host state inside a
PID-isolated sandbox. An incompatible port owner fails with an `ss`/owner hint
and leaves state untouched. After the installed copy is updated, relaunching
DSH no longer needs the manual `fuser -k 8080/tcp` cleanup for this
lost-state/compatible-router cause; the manual recovery above remains the
fallback before deployment and when an incompatible service owns port 8080.
The AgentLAN-side guard is the installer validation/rollback above and this
diagnostic; the helper cannot repair the external wrapper.

## Configuration

Plugin row config in the DSH profile (`cordis.patch.yml`):

| Key | Default | Meaning |
| --- | --- | --- |
| `port` | `3083` | AgentLAN protocol HTTP/WebSocket port (0 picks an ephemeral port, for tests). |
| `bind` | `0.0.0.0` | Listen address; peer guard still rejects non-LAN peers. |
| `name` | `os.hostname()` | Display name in mDNS, `hello` and the pairing page. |
| `pinFile` | `~/.config/agentlan/dsh/pin` | Six-digit PIN file, created mode `0600` in a `0700` directory. |
| `dataDir` | `~/.config/agentlan/dsh` | Helper data; `uploads/` holds staged images for prompts. |
| `roots` | `[home]` | Folders allowed for `workspace.browse` and for new workspaces. Existing DSH workspaces are always listed. |
| `pairingPage` | `true` | Serve the loopback pairing page at `/pair`. |
| `printPairing` | `true` | Print the brief launch banner (full LAN address `host:port`(s) and PIN only, no title) to the DSH console once per DSH process; DSH plugin re-applies on a live profile reload do not reprint it. Logs stay redacted. |
| `mdns` | `true` | Advertise `_agentlan._tcp` with TXT `version=1`, `harness=dsh`, `name=<name>`. An object may set `hostLabel`, `addresses` (IPv4 A records; default detected LAN address on the main-route physical interface) or `enabled: false`. Each address is announced on the interface that owns it, bypassing VPN/overlay multicast routes. |
| `capabilities` | `{}` | Capability overrides (booleans); catalog-dependent flags still follow the catalog. |
| `logLevel` | `info` | `debug`, `info`, `warn`, `error` or `silent` for the AgentLAN logger. |
| `httpRateLimit` | shared default (300/min) | Per-IP HTTP/upgrade limit, for example `{ limit: 600, windowMs: 60000 }`. |
| `upload` | shared default | Upload limits (`maxFileBytes`, `maxFiles`, `maxRequestBytes`). |
| `sessionCreateTimeoutMs` | `18000` | Upper bound for workspace resolution plus DSH session creation before `sessions.create` answers `busy` with a diagnostic log. It is below the Android 20 s command timeout and only applies while the DSH event loop is still responsive; an event-loop block cannot be timed out in-process. |
| `allowLoopback` | `true` | Accept loopback peers (desktop/tests). |

Environment overrides: `AGENTLAN_DSH_PORT`, `AGENTLAN_DSH_BIND`,
`AGENTLAN_DSH_NAME`, `AGENTLAN_DSH_PIN_FILE`, `AGENTLAN_DSH_DATA_DIR`.

If Wi-Fi discovery fails, run `node hosts/shared/scripts/mdns-diag.mjs --probe`
from the repository root. The diagnostic shows the detected LAN interface, the
OS multicast route for `224.0.0.251`, and the `_agentlan._tcp.local` services
that answer on each interface. The manual address/port/PIN and QR paths do not
depend on mDNS.

## Pairing and security

- **Launch banner:** when the helper starts, the DSH console prints exactly:
  one `Address: <host>:<port>` line per detected LAN address (or
  `<no private LAN address detected>`), and `PIN: <pin>`. There is no title
  line (no `AgentLAN DSH host: <name>` name header). It does not print mDNS,
  pairing URIs, QR fields or the pairing-page URL. The loopback page is not
  advertised because it does not render a scannable QR code. The banner is
  printed once per DSH process: DSH re-applies the plugin row on a live profile
  reload (for example after a config-editor write or a host code update), which
  restarts the helper, but the process-wide `PAIRING_BANNER_PRINTED` guard
  (`Symbol.for`) suppresses a repeated banner.
- **PIN:** six digits in `~/.config/agentlan/dsh/pin` (mode `0600`). The PIN is
  printed in the brief console launch banner and shown on the loopback pairing
  page; it is never written to logs, `hello`, `/info` or error messages.
- **Pairing page:** `GET http://127.0.0.1:3083/pair` responds only to loopback
  peers; LAN peers receive `403` with no PIN. The page shows name, harness,
  LAN address/port rows, PIN, the `agentlan://pair?...` pairing URI (the QR
  payload) and the QR fields (`host`, `port`, `pin`, `harness`, `name`). This
  host does not render a QR bitmap; the pairing page for Pi is the QR-displaying
  desktop page. Because there is no scannable QR code on this page, the launch
  banner omits its URL.
- **Peer guard:** HTTP and WebSocket peers must be private LAN or loopback
  addresses; public and overlay (CGNAT) addresses are refused.
- **Auth:** `POST /agentlan/v1/login` exchanges the PIN for an HttpOnly,
  SameSite=Strict `agentlan_session` cookie; sessions are in memory and lost on
  restart (the app re-logins with its stored PIN). Login failures and HTTP
  requests are rate limited by the shared host server.
- **Logs:** the AgentLAN logger redacts PIN values, cookies and credential
  patterns; the host never logs prompt text, upload bytes or session cookies.

## DSH host services used

`src/cordis-services.js` binds the `DshServices` seam to the DSH Cordis
services mounted by the web profile (`@deepseek-ai/dsh` 0.2.1-rc.2). It imports
no DSH package; services are resolved from the Cordis context by name.

| Seam method | DSH host service |
| --- | --- |
| `listSessions`, `getSession` | `ctx.sessionController.list` (summaries, running/blank/projection hints) + `ctx.sessionQuery.listSessions` (createdAt headers) + `ctx.workspaceRegistry` (`archivedSessionIds`, `pinnedSessionIds`, workspace paths) + title projection / `ctx.sessionQuery.readTitleSnapshots`; subagent sessions are filtered out. Rows also carry the session `sandbox` policy from the `permissions` projection hint (cold) or the live session's DSH services. |
| `searchSessions` | `ctx.sessionController.search` (message content; title matches are merged by the adapter). If that fails with `gateway/internal` (the shipped web profile mounts `session-query-sqlite` with `openAt: "never"`, so FTS search throws `SESSION_QUERY_SEARCH_DISABLED`), falls back to `ctx.sessionQuery.listSessions` + `ctx.sessionQuery.filterEvents` literal scans over `user/message`/`assistant/message` documents. |
| `createSession` | `ctx.sessionController.create` with a DSH workspace id, then `rename` and the session-local selection path (`ctx.sessionController.agents.resolveAgent` + `selectForNextRequest`, validated through `ctx.llm.resolveCallConfig`) when requested. It does not save `agentDefaultModel` or rewrite the profile patch; `controller.selectModel` remains the compatibility fallback when the DSH agent selection API is absent. |
| `readSessionEvents` | `ctx.sessionQuery.readSession` (complete durable log, cold or live). |
| `prompt`, `cancel`, `renameSession`, `selectModel`, `modelCatalog` | `ctx.sessionController.prompt` (`mode: 'queue'`, request id from the adapter), `.cancel`, `.rename`, `.modelCatalog`; `selectModel` uses the session-local agent path above (validating through `ctx.llm.resolveCallConfig`) so AgentLAN selections never rewrite the DSH saved default/profile, with `controller.selectModel` as the compatibility fallback; `cancel` checks `ctx.agents.get(id).status === 'running'`. |
| `archiveSession`, `pinSession`, `listWorkspaces`, `resolveWorkspace` | `ctx.workspaceRegistry.list/resolveByPath/create/archiveSession/unarchiveSession/pinSession/unpinSession`; archive passes `stopActivity: true`. |
| `browseDirectories` | `ctx.directoryPickerController.list` when `ctx.directoryPicker.capability().kind` is `browse` (or the seam is absent, as in the fake). When the composed picker serves `native` (an OS chooser on the host display that a phone cannot drive), or `list` throws `directory-picker/unavailable`, falls back to `createWorkspaceBrowser({ roots, home })` from the shared package (directories only, bounds-safe, dot-folders hidden). |
| `saveUpload`, `buildPromptContent` | Images are staged by `writeUploadFile` under `<dataDir>/uploads/<session hash>/` and sent as DSH image prompt parts; files go through `ctx.fileUploads.uploadStream` and are sent as DSH file-receipt prompt parts. |
| `subscribe` | Cordis events `session/event` (durable events), `agent/assistant-stream` (transient text/reasoning deltas), `agent/status` (running state); catalog-change events `llm/adapters-updated`, `settings/document-updated`, `credentials/record-updated`, `credentials/reference-updated` and `permission-presets/catalog-changed`. |
| `subscribeInteractions` | Prepend/global Cordis waterfall listeners for `approval/request` and `user-questions/request`; returns an unsubscribe function used on stop. |
| `cancelForwardedInteraction` | Guarded `ctx.typertGateway.pendingRemoteEvents` + `cancelRemoteEvent` (DSH 0.2.1-rc.2) to close the DSH web pending copy after an AgentLAN answer; returns `false` when the gateway or a unique exact match is unavailable. |
| `answerContinuedQuestion` | `ctx.userQuestions.answer(agent, callId, answer)` for continued timed questions; `REPLY_QUEUED` → `interaction-closed` (`reason: "reply-queued"`), `BAD_ANSWER` → `bad-request`, `CALLER_NOT_LIVE`/`DELEGATED_CALLER` → `interaction-closed`. |
| `hostSandboxPolicy`, `sessionSandboxPolicy` | `ctx.sandboxPolicy` (`defaultMode`, `workspaceRoot`, `resolve({ session })`, `overrideOf(session)`) + `ctx.approval` (`config.policy`, `overrideOf(session)`) + `ctx.permissionPresets` (`defaultPreset`, `catalog()`, `resolve(name)`, `current(session)`, `optionOf(name)`). A live Session comes from `ctx.agents.get(id).session` (or `ctx.sessions.get(id)`); a cold session resolves from the `permissions` projection hint or the durable `sandbox/mode`/`approval/policy`/`permission/preset` events supplied by `sessions.open`. `available.sandbox` is true only when `ctx.sandboxPolicy` is mounted. |

The `DshServices` seam contract (also implemented by the test fixture in
`test-support/fixtures.js`):

- `listSessions({ signal? })` → rows `{ sessionId, title, cwd, workspaceId, workspacePath, workspaceTitle, createdAt, updatedAt, running, pinned, archived, blank, selectedModel?, sandbox? }` (`sandbox` is an already-normalized `SandboxPolicy` for the session when known)
- `getSession(sessionId, { signal? })` → row or `null`
- `hostSandboxPolicy()` → the host default read-only `SandboxPolicy` (with `presets`) or `null` when unsupported
- `sessionSandboxPolicy(sessionId, { events?, cwd? })` → the session's effective read-only `SandboxPolicy` or `null`; live sessions resolve from DSH services, cold sessions from the supplied durable `events` (and `cwd`)
- `searchSessions(query)` → `[{ sessionId, snippet }]` (DSH full-text search when enabled, otherwise the literal event scan; never throws for a disabled index)
- `createSession({ workspaceId?, cwd?, selection? })` → `{ sessionId }` (`selection` is `{ provider, model, reasoningEffort? }`)
- `readSessionEvents(sessionId)` → `{ events: DshEvent[] }` (DSH session event log)
- `prompt(sessionId, { requestId, content })` → `{ accepted: true }` (content is DSH `PromptContentPart[]`)
- `cancel(sessionId)` → `{ stopped: boolean }`
- `renameSession(sessionId, title)` → `{ title }`
- `archiveSession(sessionId, archived)`, `pinSession(sessionId, pinned)` → `{ archived }` / `{ pinned }`
- `isRunning(sessionId)` → boolean
- `modelCatalog()` → DSH `ModelCatalog` (`{ default, groups: [{ id, name, models: [{ id, name, reasoning?: { efforts, defaultEffort } }] }] }`)
- `selectModel({ sessionId, provider, model, reasoningEffort? })` → `{ selected }`
- `listWorkspaces()` → `[{ id, path, title }]`
- `browseDirectories(path?)` → `{ path, home, crumbs, entries: [{ name, path, hidden }], truncated }` (DSH browse picker or the host-side bounds-safe browser; `roots`/`home` options bound the latter)
- `resolveWorkspace(path)` → `{ workspaceId, path, title }` (creates the DSH workspace record for a valid folder)
- `saveUpload({ sessionId, kind, filename, mime, data })` → `{ attachment, ref }` (opaque `ref` for the prompt)
- `buildPromptContent({ sessionId, text, refs })` → DSH `PromptContentPart[]`
- `subscribe({ onSessionEvent, onAssistantStream, onAgentStatus, onError })` → unsubscribe function
- `subscribeInteractions({ onApprovalRequest, onQuestionRequest })` → unsubscribe function (each handler receives `(request, next)` and returns the DSH waterfall result)
- `cancelForwardedInteraction({ event, request })` → boolean (best-effort close of the forwarded DSH web pending copy; never throws)
- `answerContinuedQuestion({ sessionId, callId, answer })` → `true` when accepted, `false` when the question is no longer answerable; throws protocol `HostError`s for `REPLY_QUEUED`/`BAD_ANSWER`/`CALLER_NOT_LIVE`
- `available` → optional booleans (`rename`, `workspace`, `browse`, `files`, `images`, `uploads`, `search`, `interactions`, `sandbox`) used to disable capabilities whose DSH services are not mounted.

Expected failures are translated in `mapDshError` (`session/not-found` →
`not-found`, `session/agent-busy` → `busy`, workspace errors →
`workspace-invalid`/`not-found`, `agent-preset/*`/model/title/attachment
errors → `bad-request`); unexpected errors surface as the protocol's
`Internal host error.` without leaking details.

## Source layout

| File | Purpose |
| --- | --- |
| `src/config.js` | Defaults, env/config resolution, DSH capability defaults and availability merging. |
| `src/transcript.js` | DSH session events + assistant stream frames → normalized transcript items and AgentLAN events. |
| `src/agent-updates.js` | Subagent and Agent Teams main-session records → collapsed `agentUpdate` rows (member reports, team notices, team creation cards, subagent settlements, relayed agent/team messages). |
| `src/interactions.js` | DSH approvals and user questions → normalized `confirm`/`choice`/`text`/`editor`/`questions` interactions and answers in both directions; plan-review and continued-reply parsing. |
| `src/adapter.js` | AgentLAN host adapter over the `DshServices` seam: commands, live follow, runs, uploads, workspace boundaries, interaction lifecycle, alerts, read-only sandbox policy. |
| `src/cordis-services.js` | Real DSH Cordis service binding and DSH error translation. |
| `src/sandbox.js` | DSH sandbox/permission policy helpers shared by the Cordis binding and the test fixture: mode/approval/preset labels, durable permission-event fold, preset catalog and matching, `SandboxPolicy` builder. |
| `src/pairing.js` | Pairing info, loopback pairing page HTML/handler, console pairing block. |
| `src/host.js` | Composes adapter + shared AgentLAN host server + pairing page + console output. |
| `src/plugin.js` | Cordis plugin entry (`name`, `inject`, `apply`). |
| `src/index.js` | Package entry; exports the plugin and library surface. |
| `cordis.patch.yml` | Bundle patch fragment inserting the plugin row into a DSH profile. |
| `scripts/install-into-profile.sh` | Links the package into a DSH profile and adds the plugin row without restarting DSH; validates the profile patch before and after the edit and rolls back a failed edit. |
| `scripts/dsh-launch-diag.mjs` | Read-only launch diagnostic: profile patch and helper links, DSH's boot-free profile parse, launcher-log failure signatures (including the external port 8080 conflict) and recovery steps. |

## Tests

```sh
cd hosts/dsh
node --test
```

No live DSH, no model and no install are needed. `test/` covers transcript
normalization round-trips (including agentUpdate history/live parity),
subagent and Agent Teams update normalization, main-chat thinking/tool
completeness and ordering from a sanitized saved Agent Teams transcript
(`test-support/saved-agent-team-transcript.json`, including events arriving
during `sessions.open` and a notice landing mid-stream), Running/activeRun
settlement (stale `agent/status` idle after `turn/end`, settled list/open
summaries, and live-status gating of a durable open turn so history-only opens
have no phantom run), the adapter over
fixture DSH services through the
real shared HTTP/WebSocket server, interaction normalization and the
interaction lifecycle (approval/question kinds, concurrent answers, web
answers, timeouts and continued questions, reconnect snapshots and capability
gates), the Cordis service binding over a fake DSH Cordis context (including
the fake DSH waterfall/gateway and plugin disposal), the live DSH service shapes
from DSH 0.2.1-rc.2 (search with `SESSION_QUERY_SEARCH_DISABLED` and a `native`
directory picker, end-to-end through the plugin), helper unload/reload after an
abandoned WebSocket client (bounded stop, port released, same-port restart),
the plugin entry, the pairing page/handler, configuration and the
documentation/package contract. `install-profile.test.js` covers the installer's
links, validation, backup and rollback with a fake DSH CLI and pnpm;
`launch-diag.test.js` covers the launch diagnostic against profile and
launcher-log fixtures, including the external port-conflict signature and a
synthetic listening port.

## Known limitations

- No permanent chat deletion (`delete` is not advertised): DSH host services
  offer archive/hide, not deletion. `sessions.delete` returns `not-supported`
  and the helper never deletes DSH session files.
- No message edit or retry (`editMessage`/`retryMessage` false).
- No queue/steer: prompts while running are rejected as `busy`.
- When DSH full-text search is disabled (the shipped `openAt: "never"` web
  profile), message search is a literal scan of up to 200 visible sessions and
  returns up to 20 content hits; it is not FTS-ranked and can be slower on very
  large histories. Enabling DSH's session-query index (`openAt: "first-search"`
  or `"startup"` with a durable `path` in the user's DSH profile) switches the
  helper back to DSH's ranked search automatically.
- With DSH's `native` directory picker, folder browsing is served by the
  helper's host-side browser under the configured `roots`; the DSH desktop OS
  chooser itself cannot be driven from the phone.
- Immediate desktop sheet cleanup after a phone answer relies on the guarded
  DSH gateway internal `typertGateway.cancelRemoteEvent` (DSH 0.2.1-rc.2). If a
  future DSH version changes that internal, the answer still settles and the
  web copy closes through DSH's own request lifecycle; ambiguous duplicate
  pending requests are left untouched rather than guessing.
- Streaming text for a step already in flight when the phone opens the chat
  appears at commit rather than mid-step (see Live follow above).
- **Upstream DSH new-chat stall/hang (observed with DSH 0.2.1-rc.2).** With the
  Android app connected and auto-reconnecting across an isolated DSH restart,
  the first new chat could leave `storages/workspace.json` unchanged, a complete
  `storages/.<uuid>.tmp` workspace record containing the new session id, and
  only `session.lock` in the new session directory. In the direct repro DSH's
  main thread stopped answering both DSH web and the AgentLAN host, and the V8
  inspector could not service `Runtime.enable` or `Debugger.pause`, so the block
  was not JavaScript on the AgentLAN plugin path. A proxy run showed a second
  variant where creation stalled asynchronously while `/info` and
  `sessions.list` still answered, then recovered. Protocol-only creates
  (single, concurrent, with `alerts.watch`), app-like main+alerts WebSocket
  reconnect simulators, and starting from the preserved hung homes did not
  reproduce it. The exact DSH-internal native trigger was not identified; treat
  it as an upstream DSH/Node or host filesystem issue rather than an AgentLAN
  helper deadlock. Workaround: stop the Android app (or let it finish
  reconnecting) before starting an isolated DSH host and before creating the
  first chat; after a stall, restart DSH and remove stale `storages/.*.tmp` and
  an empty half-created session directory only if the chat never appears.
  `sessionCreateTimeoutMs` bounds the responsive-event-loop variant with a
  `busy` error and a stage log; an event-loop block cannot be timed out
  in-process because timers run on the same loop.
- The pairing page shows the pairing URI and QR fields, not a rendered QR
  bitmap; the launch banner therefore prints only the LAN address and PIN.
