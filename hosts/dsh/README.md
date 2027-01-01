# AgentLAN DSH host (`@agentlan/dsh-host`)

Part of [AgentLAN](../../README.md) · [Documentation](../../docs/README.md) · [Install and run](../../docs/install.md) · [Host protocol v1](../../docs/host-protocol.md)

The DSH helper host: a **DSH plugin** loaded into the DSH `web` profile. Inside `dsh web` it reads DSH host services (sessions, history, prompts, models, workspaces, uploads, approvals and user questions) and exposes them to the AgentLAN app on the local network over the AgentLAN host protocol. DSH keeps its web UI and shared sessions; the phone gets native AgentLAN chat on default port **3083**. The plugin needs the services mounted by the web profile (`sessionController`, `workspaceRegistry`, `agents`, plus optional `sessionQuery`, `sessionTitle`, `fileUploads`, `directoryPickerController`, `agentDefaultModel`, `modelController`, `sessionSearch` and `agentTeams`). It does not start, stop or restart DSH. Tested with DSH `0.4.0-rc.2` (DSH 0.4 requires Node `^24.22.3 || >=26.13.1`); the package declares `engines.node` and `engines.dsh: ">=0.4.0-rc.2 <0.5.0"` for DSH's plugin compatibility preflight.

## What it advertises

| Capability | Value | Notes |
| --- | --- | --- |
| `rename`, `pin`, `archive` | `true` | `sessionController.rename` and `workspaceRegistry` archive/pin; archive is DSH's "hide" operation |
| `delete` | `false` | DSH host services expose no session-deletion seam; `sessions.delete` returns `Not supported yet: deleting chats.` |
| `search`, `create` | `true` | Title and message search through DSH 0.4 `ctx.sessionSearch` (substring/ranked provider), with `sessionController.searchStream`/`search` and a bounded literal `sessionQuery.filterEvents` fallback; new chats in a workspace |
| `browse` | `true` | `directoryPickerController.list` when it serves `browse`, else a host-side bounds-safe browser over `roots` |
| `modelPicker`, `thinkingPicker` | catalog-dependent | Per-model levels from DSH's live `ctx.modelController.catalog()` (legacy `sessionController.modelCatalog()`/`llm` fallback): `reasoning.efforts` ids/names in DSH order and `reasoning.defaultEffort`; a model without reasoning advertises `thinking: []`; top-level `thinking` stays the union for old clients |
| `images`, `files` | `true` when the DSH services exist | Images become DSH image prompt parts; files become DSH upload receipts |
| `editMessage`, `retryMessage` | `false` | Not exposed by the DSH host controller |
| `stop`, `alerts`, `liveFollow` | `true` | Stop cancels the active turn; alert subscribers get terminal run events |
| `interactions` | `true` | Approvals become `confirm`; questions become `choice` (single or multi-select with custom answers), `text`, `editor` or question batches (plan review is a question batch); first accepted answer settles |
| `questionCustomAnswers` | `true` | Additive `allowCustom`, `multiSelect` and `allowEmpty` fields with `custom`/`selected` answers, mapped to `{ answers: [{ id, selected, custom? }] }`. `capabilities: { questionCustomAnswers: false }` hides the rich fields and keeps the legacy multi-select text fallback |
| `deliveryTicks` | `true` | Cloud approximation of the Sent/Read phases (below) |
| `sandboxPolicy` | `true` when DSH's `sandboxPolicy` service is mounted | Read-only current policy on `hello.sandbox`, `catalog.sandbox` and `SessionSummary.sandbox` |
| `agentUpdates` | `true` | Collapsed main-chat subagent and Agent Teams rows (`notice` items with `agentUpdate`); see below |
| `fileDownload` | `true` | Authenticated `GET /agentlan/v1/download` streams any regular file readable by the host account (absolute path or `file://`); LAN peer guard and session cookie required; not limited to workspace roots |
| `autocomplete` | `true` when DSH's `sessionSkillCatalog` service is mounted | `session.autocomplete` lists the session's user-invocable skills with `/name ` insert text; with `include: ["commands"]` it adds the host-command group in DSH web order (below) |
| `hostCommands` | `true` when DSH's `commands` service and `sessionController` are mounted | `session.autocomplete` accepts `include: ["commands"]` (labels/order from DSH web, built-in `/export` excluded, custom commands included) and `session.command` runs a matched line through DSH's command registry; `/export` is refused (below) |
| `agentTeams` | `true` when DSH 0.4's built-in `agentTeams` service and `sessionQuery` are mounted | Additive v1.6: root Sessions' `sessions.open.team` TeamState from the `agentTeam`/`subagentCatalog` projections and non-alert full-replacement `team` events; child/subagent Sessions omit team; absent on older DSH and disabled by `capabilities.agentTeams: false` |
| `queue`, `steer` | `true` | Additive v1.6.1: `session.prompt` with `delivery: "queue"` / `"steer"` while running maps to DSH `sessionController.prompt` `mode: "queue"` (next-turn follow-up inbox) / `mode: "steer"` (next-step input); active run is kept, the user item is published when DSH admits the durable `user/message`, and `session.stop` clears the pending inbox; disabled by `capabilities.queue` / `capabilities.steer` |

## Behaviour

| Topic | Summary |
| --- | --- |
| Queue and steer (v1.6.1) | A running turn keeps rejecting a `session.prompt` without `delivery` as `busy`. With `delivery: "queue"` or `"steer"`, the prompt is forwarded to DSH `prompt` with the matching `mode`, returns `queued: true` with the active run id and deterministic `userItemId` (`user_<requestId>`), and starts no new AgentLAN run; no transcript item is invented at acceptance. When DSH admits the durable `user/message`, its `source.rpcId` maps to that returned id. A steered item stays inside the current run (its delivery ticks stay bound to the opening user item); a queued follow-up that opens a new DSH turn starts a normal AgentLAN run at `turn/start`. Stop cancels the turn and clears pending DSH inbox input (`agent.inbox.clear()`); an idle agent with pending input is cleared and reports `stopped: false`, so Stop leaves the chat idle with no queued follow-ups. |
| Live follow | Normalized `assistant`, `thinking`, `tool`, `transcript`, `run`, `delivery` events from durable events and `agent/assistant-stream`, with stable ids (`user_*`, `think_*`, `asst_*`, `tool_*`, `update_*`). |
| Delivery ticks | `sent` at assistant stream attempt start; `read` at the first reasoning/tool/text output (or first durable message/tool call); no model-load distinction; one each per run and user item, never downgraded; an error before `read` emits `failed`. The strongest block per item stays in memory for this host process, so `sessions.open` returns `delivery` after reconnect. |
| Running state and activeRun (v1.5) | `running` derives from the tracked run or DSH live `isRunning`, never a stale list row or cached value; `turn/end` settles and broadcasts the corrected summary, and a late `agent/status` idle cannot rekindle it. `sessions.open` reconstructs an open turn only when DSH's live agent runs (otherwise `activeRun: null`); list and alert copies follow the same rule. |
| Agent Teams main-session work (v1.5) | Main-session thinking/tool items stay interleaved with `update_*` rows: `sessions.open` buffers live events and stream frames arriving while `readSessionEvents` is pending and replays them; streamed items keep stream start `createdAt` (history rebuilds it from `assistant/message.data.stream`). `test/agent-team-transcript.test.js` covers the saved transcript. |
| Re-entry during an active stream (v1.5.1) | `sessions.open` rebuilds the transcript from the durable log, then carries in-flight live state the log does not contain: streaming `think_*`/`asst_*` items and `attemptId -> { turn, step }` registrations for open turns and unsettled steps, inserted at their previous positions relative to shared rows. Later chunks for an attempt started before the reopen keep updating the same item; the durable commit settles it in place with the original `createdAt`. A `start` frame before any open creates a live-only transcript whose in-flight state the first open merges; `turn/end` prunes it. Streaming `tool_*` items come from durable `tool/call`/`tool/result` and are rebuilt from the log. Tests: `test/reentry-workdetails.test.js`. |
| Sandbox permissions (v1.3) | Read-only from `ctx.sandboxPolicy` (mode, workspace root), `ctx.approval` (`ask`/`never`) and `ctx.permissionPresets` (`hostSandboxPolicy`, `sessionSandboxPolicy`, DSH labels `Read Only`, `Workspace Write`, `Full access`, `Auto review`, `Custom`). `hello.sandbox` is the default with presets; `SessionSummary.sandbox` is the effective policy. Live permission events republish the open summary; a changed default broadcasts `catalog`; cold rows use the `permissions` projection or durable log. File effects only; `editable` is always `false`. |
| Agent and team updates (v1.3, DSH 0.4 mapping v1.6) | The main durable log folds into `notice` items with `agentUpdate`: legacy `agent-teams` `memberMessage`/`teamNotice`, `agent_teams_create` `teamCreated` (historical Sessions only), `subagent/catalog` labels (v3 `name` preferred as label, creation `label` as role), `subagent-settled` `subagentSettled` (DSH 0.4 `stopReason` titles/statuses: `Subagent run completed`/`Subagent run stopped`/`Subagent run failed`/`Subagent reached the token limit`/`Subagent declined the task`/`Subagent run ended unexpectedly`, absent reason keeps `Subtask status updated` plus summary-text fallback and the closing message in `text`), native `agentMessage` (`Task message received`, stripping the `Agent <name> sent a message: ` prefix from `summary` while keeping full text) and legacy `teamMessage`. Rows carry `turn`, `order`, `groupId`, `startedAt`; while root Team mode is enabled they use `family: "agentTeam"` and `groupId: "team:<rootSessionId>"`, otherwise `family: "subagent"` and child grouping; other non-human messages stay out; `agentUpdates: false` disables rows. |
| Built-in Agent Teams (v1.6) | DSH 0.4 `agentTeams` service: root Sessions' `agentTeam` projection (`enabled`, `tasks` with `ready`/`writeScopeWarnings`, `failure`) plus `subagentCatalog` roster map to `TeamState` (`enabled`, `tasks`, optional `members`/`failure`/`teamId` from root session id/`updatedAt` from the latest team event). `sessions.open` includes `team` for root Sessions when the capability is true; `team/mode`/`team/task`/`subagent/catalog` events refresh and publish a non-alert full-replacement `team` event only when the wire state changes. Child/subagent Sessions never include `team`; member activity status is omitted unless a live child is running; there is no Team mutation command. |
| Tool result enrichment (v1.6) | DSH image/file content blocks become metadata-only `tool.attachments` (`id`, `name`, `mime`, `size`, `kind`); `tool.output` and item `text` are capped at 262144 characters with `\n\n[Output truncated by AgentLAN: showing first 262144 of <M> characters.]` plus `outputTruncated`/`outputSize`; a failed result with no text blocks uses its `error.reason`. Raw bytes are never sent. |
| Model and thinking catalogs (v1.2, DSH 0.4 source v1.6) | Model-driven from DSH 0.4 `ctx.modelController.catalog()` (legacy `sessionController.modelCatalog()` and minimal `llm.listProviders`/`listModels`/`resolveModelInfo` fallbacks) -> arbitrary ids/labels/order; no reasoning means `thinking: []`; no hardcoded sets. Refresh before `hello`/`/info`, create/setModel/setThinking, on `model/selection`, and on `llm/adapters-updated`, `settings/document-updated`, `credentials/record-updated`, `credentials/reference-updated`. A changed catalog or picker capability broadcasts `catalog` and republishes changed sessions; failures keep the last catalog. |
| New-chat defaults (v1.5) | No `model`/`thinking` passes no selection, so DSH uses `agentDefaultModel.currentSelection()` and the helper never calls `selectModel`; an explicit model uses its `reasoning.defaultEffort` when advertised, else the provider default. `hello.defaultThinking` is the default model's new-chat level; `models[].defaultThinking` is each model's own default. |
| Fast create and session-local selection (v1.5, DSH 0.4 API v1.6) | New-chat summaries come from creation data, not a session-list scan. AgentLAN model/thinking changes resolve the Agent through `sessionController.resolveAgent` and use DSH 0.4's `agent.model.select` (validated via `llm.resolveCallConfig`, serialized through `agents.serializeImageAdmission`), with legacy `selectForNextRequest` and last-resort `controller.selectModel` fallbacks, so on DSH 0.4 they never save the global default or rewrite `cordis.patch.yml`. Slow create returns on the open socket; failure returns the protocol error and keeps the connection usable. |
| Work details timing (v1.2) | `turn/start` and `turn/end` times attach as user-item `turn: { startedAt, endedAt?, status }`; `mapTurnEndReason` maps completed cases to `finished`, aborted/interrupted to `stopped`, error to `error`; no invented duration. |
| Search and browse fallbacks | Search prefers DSH 0.4 `ctx.sessionSearch.search` with sidebar-style filters (`origins: [null, "rewind"]`, `requireCwd: true`, 20 hits); then `sessionController.searchStream` (DSH 0.4; `done.available: false` falls through) and legacy `sessionController.search`; finally a bounded `sessionQuery.filterEvents` literal scan (200 sessions, 4 concurrent reads, 20 hits). Browse prefers `directoryPickerController.list`; a `native` picker falls back to a host-side browser over `roots`. Capabilities reflect what is mounted. |
| Composer autocomplete (v1.5.1, host commands v1.5.2) | Without `include`, `session.autocomplete` serves the v1.5.1 prompt-capable part of DSH web's `/` menu: the session-addressed `sessionSkillCatalog.list({ sessionId })` rows (same catalog as `skills/list`, `isUserInvocable` filtered, cold-readable) as `{ kind: "skill", name, description, insertText: "/name " }` in host order, with `user-only · ` prefixed when `modelInvocable` is false. With `include: ["commands"]` and `hostCommands`, the effective command catalog comes first in DSH web's order: `goal`, `plan`, `feedback`, `compact`, `permission` (with `file`/`model` keeping those name positions when a plugin registers them) using DSH web's labels and descriptions keyed by `definitionId`, then remaining host catalog rows (custom commands) name-sorted with their descriptor description; the built-in `/export` is excluded. A live agent's catalog is read directly; a cold session observes its `agentPreset` projection and reads the preset scope through a short-lived `agentPresets.acquireScope` lease (released in `finally`), falling back to the global catalog. Commands and skills are ranked independently (ordered case-insensitive subsequence of `name`, or `label` when present, prefix hits first) so a skill never outranks a command; whitespace yields no candidates. A failed catalog read returns an empty group for that source; `available.autocomplete` is true only when `ctx.sessionSkillCatalog` is mounted, `available.hostCommands` only when `ctx.commands` and `ctx.sessionController` are mounted. |
| Host commands (`session.command`, v1.5.2) | Trimmed line parsed as `^/([a-z][a-z0-9_-]*)(?=$|[ \t\n\r])`; a non-command or a name outside the session's effective catalog returns `matched: false` without activating anything. The built-in export definition is matched but refused with `"Session log ZIP download is not available in AgentLAN; use DSH web to export this session."` without running its handler. Other matched commands resolve the live agent (or `sessionController.resolveAgent` for a cold session), convert uploads to submitted attachments through `buildPromptContent`, and call `commands.execute(agent, line, attachments, signal)`; `undefined` returns `matched: false`, `{ kind, text? }` becomes the command result, and thrown errors map to `bad-request`/DSH codes. Uploads are consumed only on a matched success. |
| Plan review (v1.5.2) | The single-question `plan-review` interaction keeps `detail` as the full `exit_plan_mode` plan Markdown and now also sets `detailFormat: "markdown"` (additive); plan-review mapping is unchanged. Whole-plan detection is client-side from the durable `tool/call` input (`exit_plan_mode`, `input.plan` with a `#` heading); DSH records `tool/input` from the complete parsed durable arguments. |
| Approvals and questions | Prepended global waterfall listeners for `approval/request` and `user-questions/request`; the web bridge stays downstream and the first accepted answer wins. Approvals map to `confirm` (`allowed-once`/`rejected`); questions map to `choice` with `allowCustom`/`allowEmpty`, `text`, `editor` or `questions`; `plan-review` is a one-question batch. DSH 0.4 `intent.kind: "approval"` questions (blocking, fixed labels) map to fixed `choice` questions with `allowCustom` absent and no custom row; a blocking request without `wait` uses `intent.callId` for a deterministic interaction id. Answers map to `{ answers: [{ id, selected, custom? }] }`: single-select custom is `selected: []` plus `custom`, multi-select keeps selected labels plus optional custom. Timed `ask_user_question` stays answerable after `ASK_TIMED_OUT`; `REPLY_QUEUED` maps to `interaction-closed`. AgentLAN answers cancel the forwarded web copy through guarded `typertGateway.cancelRemoteEvent` (present in DSH 0.4.0-rc.2) when a unique match exists. Pending interactions feed `sessions.open`, list counts and `alerts.watch`; durable approval/question events only settle existing interactions; with no answerer, approvals resolve `unavailable` and questions reject `NO_PROVIDER`. |

## Install, start and stop

The helper runs inside `dsh web`; there is no separate daemon. Installing writes under `~/.dsh` and activates via the profile patch reload or the next `dsh --profile web` start. **Do not restart a running `dsh web` just to install this** while a session is active: a restart ends that session. The helper never restarts DSH.

```sh
bash hosts/dsh/scripts/install-into-profile.sh
```

`DSH_HOME` (default `~/.dsh`) and `DSH_PROFILE` (default `web`) override the target. The script links both `hosts/dsh` and `hosts/shared` into the profile (`@agentlan/dsh-host` and `@agentlan/host-shared`), selects `@agentlan/dsh-host` in `dsh.profile.bundles`, removes any legacy manual `agentlan-dsh-host` insert row, refreshes the marker comment in `cordis.patch.yml`, and re-running repairs an inactive helper without touching sessions. The plugin's own bundle patch supplies the host row (default port 3083), so the **DSH plugin switch now controls whether port 3083 is active**. It validates the profile with `dsh --profile web --dump-config` before the edit, writes `package.json` and `cordis.patch.yml` atomically with `package.json.bak-agentlan-<timestamp>` and `cordis.patch.yml.bak-agentlan-<timestamp>` backups, validates candidate YAML when a parser exists, and restores both files if the post-edit check fails. Manual steps (also in [docs/install.md](../../docs/install.md)): link `hosts/dsh` into `$DSH_HOME/local-plugins/agentlan-dsh-host`, `pnpm add -w` both `link:` packages in the profile, and select `@agentlan/dsh-host` in `dsh.profile.bundles`; do not add a manual insert. Linking only `hosts/dsh` lets a live reload re-import the helper against a stale cached `hosts/shared`, leaving port 3083 inactive; the installer links both, so rerun it once on an older install.

DSH 0.4 HMR watches the profile patch/manifest and the module targets behind the profile's direct links automatically; the legacy `patchReload: live` manifest field is not read by 0.4, but changing `cordis.patch.yml` still triggers reconciliation. DSH 0.4's plugin compatibility preflight evaluates the plugin's `engines.dsh` range against the exact runtime version (`0.4.0-rc.2` satisfies `>=0.4.0-rc.2 <0.5.0`); an incompatible future/older runtime denies the row until `dsh plugin --profile web allow-version @agentlan/dsh-host@<version> --dsh-version <runtime> --accept-risk` records an exact-version exemption in the profile's `compatibility.json`. If the DSH 0.4 update is rolled back, restore backups of `$DSH_HOME/storages/workspace.json`, `schedule.json` and the session data taken before the first 0.4 start: workspace storage v3 and sessions with `environment/change`/`subagent/catalog` v3 are refused by earlier releases.

**Start / activate:** start `dsh web` normally (`dsh --profile web`), or let the live patch reload load the row. Verify from the computer (the PIN is read from its file, not echoed):

```sh
curl -s http://127.0.0.1:3083/agentlan/v1/info
PIN=$(tr -d '\r\n' < "$HOME/.config/agentlan/dsh/pin")
curl -s -X POST http://127.0.0.1:3083/agentlan/v1/login \
  -H 'Content-Type: application/json' -d "{\"pin\":\"$PIN\"}" -i | head -1
```

Open `http://127.0.0.1:3083/pair` (loopback only). The DSH console banner prints only the LAN address and PIN, once per DSH process; the page shows the pairing URI and QR fields.

**Stop:** switch `@agentlan/dsh-host` off in DSH's Plugins page (or remove it from `dsh.profile.bundles`) and let the live reload unload it; the listener stops. A legacy manual `agentlan-dsh-host` insert bypasses this switch; re-run the installer to migrate it. Stopping `dsh web` also stops the listener with it.

**Uninstall:** with `DSH_HOME="${DSH_HOME:-$HOME/.dsh}"` and `PROFILE_DIR="$DSH_HOME/profiles/web"`, remove `@agentlan/dsh-host` from `dsh.profile.bundles`, remove the `# AgentLAN DSH host links:` marker from `$PROFILE_DIR/cordis.patch.yml`, then `(cd "$PROFILE_DIR" && pnpm remove -w @agentlan/dsh-host @agentlan/host-shared)`, `rm -f "$DSH_HOME/local-plugins/agentlan-dsh-host"` and `rm -f "$PROFILE_DIR/node_modules/@agentlan/host-shared"`; optionally `rm -rf "$HOME/.config/agentlan/dsh"` for the PIN and staged uploads. The helper does not change DSH settings, sessions or the web UI; removing it leaves DSH sessions intact.

**Reloading helper code without restarting DSH:** make a real content change to `~/.dsh/profiles/web/cordis.patch.yml` (e.g. a comment in the `agentlan-dsh-host` row); DSH HMR reconciles linked modules and restarts only the AgentLAN plugin entry. Limits: HMR watches the linked `hosts/dsh` package only; `hosts/shared` changes need a DSH restart. Plugin unload waits up to 3 s for the shared server to stop, then force-closes its transport. If DSH reports old code still running or HMR is disabled, restart `dsh --profile web` at a safe time, never during a run you care about.

## DSH launch preflight and recovery

The helper never starts, stops or restarts DSH. A helper start failure is caught and logged (`agentlan-dsh: host failed to start: ...`), so a missing service, a port 3083 conflict or another fault leaves DSH running. Installing must not stop DSH from starting, so the installer checks the profile before editing (refusing to edit an already unparseable profile), writes and validates atomically, and rolls back a failed post-edit check.

`AGENTLAN_DSH_BIN` selects the DSH command (default `dsh`). `AGENTLAN_SKIP_DSH_VALIDATE=1` skips the DSH CLI check for a build without `--dump-config`; YAML and structural checks still run. `--dump-config` is boot-free: it does not start DSH or the helper or load a model (it does rewrite the profile's generated `cordis.yml`).

Diagnose a launch failure from the repository root:

```sh
node hosts/dsh/scripts/dsh-launch-diag.mjs
# optional: include managed-router state
node hosts/dsh/scripts/dsh-launch-diag.mjs --router-state ../runtime/swift-server.json
```

`dsh-launch-diag.mjs` reports the profile, the helper bundle selection (and flags a legacy manual row or double activation), package links, whether DSH parses the profile, and the newest launcher log (`~/.local/state/dsh-web/launcher/logs/launcher-*.log`); on failure it names the signature and prints recovery steps. `--json` emits the report for scripts; it never prints the DSH auth token. Exit 0: no blocker; 1: blocker; 2: usage error.

### Known external failure: port 8080 occupied before DSH starts

The DSH Web launcher can exit during startup with

```text
[dsh-web]   File ".../bin/ai-mode", line 301, in main
[dsh-web] RuntimeError: Port 8080 is occupied by an unmanaged server
```

The cause is outside AgentLAN. The `dsh` wrapper (`~/.local/bin/dsh`) runs `ai-mode server router` for `dsh web` via `swift_inference.start_router_from_value`. A llama.cpp router from the previous DSH session still listened on `127.0.0.1:8080` after its tracking file `runtime/swift-server.json` was deleted: an `ai-mode image start` inside a DSH agent's bwrap sandbox (`--unshare-pid`) could not see the host router PID, while `swift_inference.stop()` still unlinked the tracking file. The router stayed up untracked and the next `start()` refused at its port probe. The helper, installer and patch row did not contribute: the traceback is in the wrapper before the DSH Node process runs. The Pi session `01a293f5-33e7-7113-bc95-0bc8f4afc0b6` diagnosed it from logs and process state and made no file changes.

Recovery in a normal terminal (not inside a DSH agent sandbox):

```sh
ss -ltnp 'sport = :8080'   # identify the owner; only stop it if you recognise it
fuser -k 8080/tcp          # stop the orphaned local llama.cpp router
# then relaunch DSH (the DSH Web launcher or `dsh web`)
```

`ai-mode server stop` cannot remove an orphan whose tracking file is missing. The durable fix is in the localLLMsetup source (`integration/swift_inference.py`), deployed to `~/.config/local-ai/swift_inference.py` with `python3 scripts/deploy-integration.py install` (verify with `verify`): `stop()` keeps tracking state when an invisible router owns the port and never signals an unverified process, while `start()` adopts a compatible router already serving on the port. Manual `fuser -k 8080/tcp` recovery remains the fallback before deployment and for an incompatible owner. The helper-side guard is installer validation/rollback plus this diagnostic; the helper cannot repair the external wrapper.

## Configuration

The plugin bundle patch supplies the defaults; the installer selects the bundle
and does not add a manual `- insert:` row. The supported keys and defaults are:

| Key | Default | Meaning |
| --- | --- | --- |
| `port` | `3083` | AgentLAN HTTP/WebSocket port (0 picks an ephemeral port, for tests) |
| `bind` | `0.0.0.0` | Listen address; the peer guard still rejects non-LAN peers |
| `name` | `os.hostname()` | Display name in mDNS, `hello` and the pairing page |
| `pinFile` | `~/.config/agentlan/dsh/pin` | Six-digit PIN, created mode `0600` in a `0700` directory |
| `dataDir` | `~/.config/agentlan/dsh` | Helper data; `uploads/` holds staged images for prompts |
| `roots` | `[home]` | Allowed folders for `workspace.browse` and new workspaces; existing DSH workspaces are always listed |
| `pairingPage` | `true` | Serve the loopback pairing page at `/pair` |
| `printPairing` | `true` | Brief launch banner (LAN address `host:port`(s) and PIN only, no title) once per DSH process; re-applies on live reload do not reprint it; logs stay redacted |
| `mdns` | `true` | Advertise `_agentlan._tcp` with TXT `version=1`, `harness=dsh`, `name=<name>`; an object may set `hostLabel`, `addresses` or `enabled: false`. Each address is announced on the interface that owns it |
| `capabilities` | `{}` | Capability overrides (booleans); catalog-dependent flags still follow the catalog |
| `logLevel` | `info` | `debug`, `info`, `warn`, `error` or `silent` |
| `httpRateLimit` | shared default (300/min) | Per-IP HTTP/upgrade limit, e.g. `{ limit: 600, windowMs: 60000 }` |
| `upload` | shared default | Upload limits (`maxFileBytes`, `maxFiles`, `maxRequestBytes`) |
| `sessionCreateTimeoutMs` | `18000` | Bound for workspace resolution plus DSH session creation before `sessions.create` answers `busy`; below the Android 20 s command timeout and only applies while the DSH event loop is responsive |
| `allowLoopback` | `true` | Accept loopback peers (desktop/tests) |

Environment overrides: `AGENTLAN_DSH_PORT`, `AGENTLAN_DSH_BIND`, `AGENTLAN_DSH_NAME`, `AGENTLAN_DSH_PIN_FILE`, `AGENTLAN_DSH_DATA_DIR`. If Wi-Fi discovery fails, run `node hosts/shared/scripts/mdns-diag.mjs --probe`; manual address/port/PIN and QR do not depend on mDNS.

## Pairing and security

- **Launch banner:** exactly one `Address: <host>:<port>` line per detected LAN address (or `<no private LAN address detected>`) and `PIN: <pin>`, with no title line and no mDNS, pairing URI, QR fields or page URL. It prints once per DSH process: a process-wide `PAIRING_BANNER_PRINTED` (`Symbol.for`) guard suppresses repeats on live profile reloads.
- **PIN:** six digits in `~/.config/agentlan/dsh/pin` (mode `0600`). It is printed in the brief launch banner and shown on the loopback pairing page; it is never written to logs, `hello`, `/info` or error messages.
- **Pairing page:** `GET http://127.0.0.1:3083/pair` responds only to loopback peers (loopback only); LAN peers receive `403` with no PIN. It shows name, harness, LAN address/port rows, PIN, the `agentlan://pair?...` pairing URI and the QR fields (`host`, `port`, `pin`, `harness`, `name`). This host does not render a QR bitmap; the Pi desktop page renders the QR. Because there is no scannable QR code, the launch banner omits the page URL.
- **Peer guard:** HTTP and WebSocket peers must be private LAN or loopback addresses; public and overlay (CGNAT) addresses are refused.
- **Auth:** `POST /agentlan/v1/login` exchanges the PIN for an HttpOnly, SameSite=Strict `agentlan_session` cookie; sessions are in memory and lost on restart (the app re-logins with its stored PIN). Login failures and HTTP requests are rate limited by the shared host server.
- **Logs:** the logger redacts PIN values, cookies and credential patterns; prompt text, upload bytes and session cookies are never logged.

## DSH host services used

`src/cordis-services.js` binds the `DshServices` seam to the Cordis services mounted by the web profile (`@deepseek-ai/dsh` 0.4.0-rc.2). It imports no DSH package; services resolve from the Cordis context by name.

| Seam method | DSH host service |
| --- | --- |
| `listSessions`, `getSession` | `ctx.sessionController.list` + `ctx.sessionQuery.listSessions` + `ctx.workspaceRegistry` (`archivedSessionIds`, `pinnedSessionIds`, `list`, `resolveBySession`, `environments.mainDirectory(workspace.defaultEnvironmentId)`; legacy `workspace.path` fallback) + title projections; subagent sessions filtered; rows carry the session `sandbox` from the `permissions` projection or live services |
| `searchSessions` | `ctx.sessionSearch.search({ query, origins: [null, "rewind"], requireCwd: true, limit: 20 }, { preferContentExcerpt: true })` (DSH 0.4; sidebar row scope); then `ctx.sessionController.searchStream` (`archived: "include"`; `done.available: false` falls through) and legacy `ctx.sessionController.search`; finally `ctx.sessionQuery.listSessions` + `ctx.sessionQuery.filterEvents` bounded literal scans (200 sessions, 4 concurrent, 20 hits) |
| `createSession`, `prompt`, `cancel`, `renameSession`, `selectModel`, `modelCatalog` | `ctx.sessionController.create/prompt/cancel/rename`; `prompt` passes `mode` (`queue` default, `steer` for steering); `ctx.modelController.catalog()` (DSH 0.4 `models` Remote owner; legacy `sessionController.modelCatalog()` and minimal `ctx.llm` provider/model fallback); session-local selection via `ctx.sessionController.resolveAgent` + DSH 0.4 `agent.model.select(selected)`, validated through `ctx.llm.resolveCallConfig` and serialized through `ctx.sessionController.agents.serializeImageAdmission`, with legacy `selectForNextRequest` and last-resort `controller.selectModel` fallbacks; `cancel` checks `ctx.agents.get(id).status === 'running'`, calls the controller cancel and clears the agent's pending inbox (`agent.inbox.clear()`, including an idle agent with pending input) so AgentLAN Stop discards queued follow-ups |
| `readSessionEvents` | `ctx.sessionQuery.readSession` (complete durable log, cold or live) |
| `archiveSession`, `pinSession`, `listWorkspaces`, `resolveWorkspace` | `ctx.workspaceRegistry.*`; archive passes `stopActivity: true`; workspace paths come from `ctx.workspaceRegistry.environments.mainDirectory` (DSH 0.4 environments) with legacy `path` fallback when present |
| `browseDirectories` | `ctx.directoryPickerController.list` when the picker serves `browse`; on `native` or `directory-picker/unavailable`, `createWorkspaceBrowser({ roots, home })` from the shared package |
| `saveUpload`, `buildPromptContent` | Images staged by `writeUploadFile` under `<dataDir>/uploads/<session hash>/` and sent as DSH image prompt parts; files through `ctx.fileUploads.uploadStream` as DSH file-receipt parts |
| `subscribe` | Cordis `session/event` (durable), `agent/assistant-stream` (transient deltas), `agent/status`; catalog events `llm/adapters-updated`, `settings/document-updated`, `credentials/record-updated`, `credentials/reference-updated`, `permission-presets/catalog-changed` |
| `subscribeInteractions` | Prepend/global waterfall listeners for `approval/request` and `user-questions/request`; returns an unsubscribe for stop |
| `cancelForwardedInteraction` | Guarded `ctx.typertGateway.pendingRemoteEvents` + `cancelRemoteEvent` (present in DSH 0.4.0-rc.2); `false` when the gateway or a unique match is unavailable |
| `answerContinuedQuestion` | `ctx.userQuestions.answer(agent, callId, answer)`; `REPLY_QUEUED` -> `interaction-closed` (`reason: "reply-queued"`), `BAD_ANSWER` -> `bad-request`, `CALLER_NOT_LIVE`/`DELEGATED_CALLER` -> `interaction-closed`; DSH 0.4 approval-intent questions map to fixed choices without custom answers and blocking `timeout` requests use `intent.callId` for deterministic ids |
| `hostSandboxPolicy`, `sessionSandboxPolicy` | `ctx.sandboxPolicy` (`defaultMode`, `workspaceRoot`, `resolve`, `overrideOf`), `ctx.approval` (`config.policy`, `overrideOf`), `ctx.permissionPresets` (`defaultPreset`, `catalog`, `resolve`, `current`, `optionOf`); live sessions via `ctx.agents.get(id).session`, cold sessions via the `permissions` projection or durable `sandbox/mode`/`approval/policy`/`permission/preset` events; `available.sandbox` only when `ctx.sandboxPolicy` is mounted |
| `listSkills` | `ctx.sessionSkillCatalog.list({ sessionId })` (the same user-invocable `skills/list` catalog DSH web uses); rows `{ name, description, modelInvocable, path?, whenToUse? }`; `available.autocomplete` only when `ctx.sessionSkillCatalog` is mounted |
| `listCommands` | Effective DSH command descriptors `{ name, description, definitionId? }` for a session without activating a cold agent: live `ctx.agents.get(id)` -> `ctx.commands.list(agent)`, else `sessionQuery.observeSession` (`agentPreset` projection) + `agentPresets.acquireScope` lease -> `ctx.commands.list(lease.key)`, else the global catalog; `available.hostCommands` only when `ctx.commands` and `ctx.sessionController` are mounted |
| `executeCommand` | `{ sessionId, line, attachments }` -> DSH `{ kind, text? }` or `undefined`: live agent or `sessionController.resolveAgent(sessionId)` (cold activation), then `ctx.commands.execute(agent, line, attachments, signal)`; DSH errors are mapped by `mapDshError`, other thrown errors become `bad-request` |
| `readTeamState` (v1.6) | `ctx.sessionQuery.observeSession(sessionId)` (lease disposed in `finally`) -> root Session check (`origin !== "subagent"` and no `parentSession`), `projections.values.agentTeam` + `subagentCatalog` -> `TeamState` through `src/team-state.js`; `available.agentTeams` only when `ctx.agentTeams` and `ctx.sessionQuery` are mounted; child/missing projection returns `null` |

The `DshServices` seam contract (also implemented by `test-support/fixtures.js`):

```text
listSessions({ signal? }) -> rows { sessionId, title, cwd, workspaceId, workspacePath, workspaceTitle, createdAt, updatedAt, running, pinned, archived, blank, selectedModel?, sandbox? }
getSession(sessionId, { signal? }) -> row | null
listSkills(sessionId) -> [{ name, description, modelInvocable, path?, whenToUse? }]
listCommands(sessionId) -> [{ name, description, definitionId? }]
executeCommand({ sessionId, line, attachments }) -> { kind, text? } | undefined
hostSandboxPolicy() -> SandboxPolicy | null
sessionSandboxPolicy(sessionId, { events?, cwd? }) -> SandboxPolicy | null
searchSessions(query) -> [{ sessionId, snippet }]
createSession({ workspaceId?, cwd?, selection? }) -> { sessionId }
readSessionEvents(sessionId) -> { events: DshEvent[] }
readTeamState(sessionId, { updatedAt? }) -> TeamState | null
prompt(sessionId, { requestId, content, mode? }) -> { accepted: true }
cancel(sessionId) -> { stopped: boolean }   # clears pending inbox input
renameSession(sessionId, title) -> { title }
archiveSession(sessionId, archived) -> { archived }
pinSession(sessionId, pinned) -> { pinned }
isRunning(sessionId) -> boolean
modelCatalog() -> DSH ModelCatalog
selectModel({ sessionId, provider, model, reasoningEffort? }) -> { selected }
listWorkspaces() -> [{ id, path, title }]
browseDirectories(path?) -> { path, home, crumbs, entries: [{ name, path, hidden }], truncated }
resolveWorkspace(path) -> { workspaceId, path, title }
saveUpload({ sessionId, kind, filename, mime, data }) -> { attachment, ref }
buildPromptContent({ sessionId, text, refs }) -> PromptContentPart[]
subscribe({ onSessionEvent, onAssistantStream, onAgentStatus, onError }) -> unsubscribe
subscribeInteractions({ onApprovalRequest, onQuestionRequest }) -> unsubscribe
cancelForwardedInteraction({ event, request }) -> boolean
answerContinuedQuestion({ sessionId, callId, answer }) -> true | false
available -> optional booleans { rename, workspace, browse, files, images, uploads, search, interactions, sandbox, autocomplete, hostCommands, agentTeams }
```

Expected failures are translated in `mapDshError` (`session/not-found` -> `not-found`, `session/agent-busy` -> `busy`, workspace errors -> `workspace-invalid`/`not-found`, `agent-preset/*`/model/title/attachment errors -> `bad-request`; unexpected errors surface as `Internal host error.` without details).

## Source layout

| File | Purpose |
| --- | --- |
| `src/config.js` | Defaults, env/config resolution, DSH capability defaults (including `agentTeams`, `queue`, `steer`) and availability merging |
| `src/autocomplete.js` | DSH `/` host-command (v1.5.2) and skill candidates, DSH web order/labels, `/name ` insertion text and independent command/skill query matching |
| `src/transcript.js` | DSH session events and assistant stream frames -> normalized transcript items and AgentLAN events |
| `src/agent-updates.js` | Subagent and Agent Teams main-session records -> collapsed `agentUpdate` rows (legacy member reports, team notices, team cards, subagent settlements, relays plus DSH 0.4 catalog v3 names, `agent-message` prefix parsing, `subagent-settled.stopReason` titles/status pairs and team-aware grouping) |
| `src/team-state.js` | DSH 0.4 `agentTeam`/`subagentCatalog` projections -> wire `TeamState` (deleted-task filtering, owner/warning mapping, root-session check, change key) |
| `src/tool-results.js` | DSH `tool/result` normalization: text join, metadata-only image/file attachments, 262144-character output cap with marker/flags, failed-result `error.reason` fallback |
| `src/interactions.js` | DSH approvals and questions <-> normalized `confirm`/`choice`/`text`/`editor`/`questions` interactions and answers; plan-review, approval-intent fixed choices and continued-reply parsing |
| `src/adapter.js` | Adapter over `DshServices`: commands, live follow, runs, uploads, workspace boundaries, interaction lifecycle, alerts, read-only sandbox |
| `src/cordis-services.js` | Real Cordis service binding and DSH error translation |
| `src/sandbox.js` | Mode/approval/preset labels, durable permission-event fold, preset catalog and matching, `SandboxPolicy` builder |
| `src/pairing.js` | Pairing info, loopback pairing page HTML/handler, console pairing block |
| `src/host.js`, `src/plugin.js`, `src/index.js` | Host composition (adapter + shared server + pairing page), Cordis plugin entry, package exports |
| `cordis.patch.yml` | Plugin bundle patch inserting the host row (default port 3083) |
| `scripts/install-into-profile.sh` | Links both packages, selects the helper as a DSH bundle and removes legacy manual inserts without restarting DSH; validates before and after and rolls back a failed edit |
| `scripts/configure-dsh-profile.mjs` | Profile bundle migration: adds `@agentlan/dsh-host` to `dsh.profile.bundles`, removes the legacy insert, refreshes the marker and validates/rolls back the profile files |
| `scripts/dsh-launch-diag.mjs` | Read-only launch diagnostic: profile patch and helper links, boot-free DSH parse, launcher-log signatures (including the port 8080 conflict) and recovery steps |

## Tests

```sh
cd hosts/dsh
node --test
```

No live DSH, model or install is needed for the default suite. `test/` covers re-entry during an active stream (in-flight thinking carried over the open rebuild, attempt registration kept for later chunks, previous-position ordering with agent update rows, durable settlement/closed-turn exclusions, first open mid-stream, live-only transcript pruning), composer autocomplete (skill and host-command candidates, DSH web order/labels, independent command/skill query matching, include/capability gating, empty-catalog and capability-gate paths), `session.command` (matched/unmatched, export refusal, attachments, errors), cold-safe command listing through a preset scope lease, plan-review `detailFormat`, DSH 0.4 approval-intent questions, transcript normalization round-trips (including agentUpdate history/live parity and DSH 0.4 `stopReason`/catalog v3/team-aware grouping), tool result enrichment (attachments, output cap/marker/flags, error.reason fallback), `TeamState` mapping and sessions.open/team event protocol, queue/steer follow-ups (mode forwarding, queued result/user-item mapping, stop clearing pending inbox, idle pending clear), main-chat thinking/tool completeness and ordering from the saved sanitized transcript (`test-support/saved-agent-team-transcript.json`), Running/activeRun settlement, the adapter over fixture DSH services through the real shared server, interaction lifecycle (kinds, concurrent answers, web answers, timeouts, continued questions, reconnect snapshots, capability gates), the Cordis binding over a fake 0.4 context (modelController catalog, sessionSearch/searchStream/fallback, workspace environments, `agent.model.select`, `readTeamState`, waterfall/gateway and plugin disposal), live shapes (`SESSION_QUERY_SEARCH_DISABLED`-style provider disable, `native` picker, end to end through the plugin), unload/reload after an abandoned WebSocket, the plugin entry, pairing page, configuration and the documentation/package contract. `install-profile.test.js` covers installer links, validation, backup and rollback with a fake DSH CLI and pnpm; `launch-diag.test.js` covers the diagnostic against fixtures including the port-conflict signature. `test/real-dsh-0.4.test.js` is an opt-in isolated validation against a real installed DSH 0.4 (enabled with `AGENTLAN_REAL_DSH=/path/to/dsh` or `AGENTLAN_RUN_REAL_DSH=1`; it creates its own temporary profile/home and never touches `~/.dsh`). Full commands and coverage: [docs/testing.md](../../docs/testing.md).

## Known limitations

- No permanent chat deletion (`delete` is not advertised): DSH services offer archive/hide, not deletion; `sessions.delete` returns `not-supported` and the helper never deletes DSH session files.
- Built-in Agent Teams is read-only in v1.6: the helper publishes root Session Team state and task board, but exposes no command to create/claim/complete/edit tasks or switch Team mode. `agentTeam` projection carries no `teamId`/`updatedAt` (the helper synthesizes `teamId` from the root Session id and derives `updatedAt` from the latest `team/mode`/`team/task` event when available); member activity (`status`) is omitted unless a live child Agent is running because DSH does not persist it in `subagentCatalog`. Workspaces sharing one main directory collapse to one path-keyed workspace on the AgentLAN wire, and a Session's workspace is resolved by `workspaceRegistry.resolveBySession` with cwd fallback.
- Automated DSH `goal` and `schedule` user messages (`source.kind: "goal"` / `"schedule"`) are still outside the generic agent-update mapping and stay out of the phone transcript, so automated goal continuation rounds or scheduled deliveries can run model turns without a visible phone prompt. This is a recorded known limitation for a future goal/schedule surface, not a v1.6 addition.
- No message edit or retry (`editMessage`/`retryMessage` false). Queue/steer are follow-up text or attachment prompts on the running turn; AgentLAN `session.command` lines remain unqueued and return `busy` while a run is active.
- DSH host commands run only through the additive v1.5.2 `session.command` path (`commands.execute`), not `session.prompt`; the composer menu lists them (plus custom catalog commands) only when the phone asks for `include: ["commands"]`, and the built-in `/export` is excluded because a phone cannot receive the web ZIP download. Tool-name completion is not served. Older hosts stay on the skill-only catalog.
- A cold session's host-command catalog needs `sessionQuery.observeSession` and the `agentPresets` registry to show preset-mounted commands (`/plan`, `/compact`); without them the global catalog is listed (the phone still runs only commands the host resolves at send time).
- DSH 0.4 moved content search to `ctx.sessionSearch` (substring/ranked provider mounted by `dsh-base`); the helper queries that provider first with sidebar-style filters. Only when the provider is absent/disabled and `searchStream` reports `available: false` does the bounded `sessionQuery.filterEvents` literal scan (200 sessions, 4 concurrent reads, 20 hits) run. The old session-query FTS `openAt` setting no longer controls content search in 0.4.
- With DSH's `native` directory picker, folder browsing is the helper's host-side browser under `roots`; the desktop OS chooser cannot be driven from the phone.
- Immediate desktop sheet cleanup after a phone answer relies on the guarded DSH gateway internal `typertGateway.cancelRemoteEvent` (present in DSH 0.4.0-rc.2). If a future DSH changes that internal, the answer still settles and the web copy closes through DSH's own request lifecycle; ambiguous duplicate pending requests are left untouched.
- A helper that starts (or reloads) after an assistant attempt's stream has begun cannot reconstruct that attempt's pre-start text, because DSH only makes the compact stream durable when the attempt settles. That step appears when it settles durably; the next steps stream live, and any stream observed from its `start` frame (including before the chat's first open) is preserved across `sessions.open`.
- **Upstream DSH new-chat stall/hang (observed with 0.2.1-rc.2).** With the app connected and auto-reconnecting across an isolated DSH restart, the first new chat could leave `storages/workspace.json` unchanged, a complete `storages/.<uuid>.tmp` workspace record and only `session.lock` in the new session directory. In the direct repro DSH's main thread stopped answering both DSH web and the AgentLAN host, and the V8 inspector could not service `Runtime.enable`/`Debugger.pause`, so the block was not JavaScript on the AgentLAN plugin path. Protocol-only creates and reconnect simulators did not reproduce it; treat it as an upstream DSH/Node or host filesystem issue rather than a helper deadlock. Workaround: stop the Android app (or let it finish reconnecting) before starting an isolated DSH and before creating the first chat; after a stall restart DSH and remove stale `storages/.*.tmp` and an empty half-created session directory only if the chat never appears. `sessionCreateTimeoutMs` bounds the responsive-event-loop variant with `busy`; an event-loop block cannot be timed out in-process because timers run on the same loop. See [docs/testing.md](../../docs/testing.md) section 5.8.
- The pairing page shows the pairing URI and QR fields, not a rendered QR bitmap; the launch banner therefore prints only the LAN address and PIN.
