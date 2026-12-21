# AgentLAN Pi host

`hosts/pi` owns live Pi sessions for AgentLAN v1: one local-network-only host
process that runs one `pi --mode rpc` child per live session, multiplexes every
connected client onto that session, stops idle children and resumes them from
the Pi session store later. Transport, auth, PIN handling, validation, upload
limits, subscriptions and mDNS come from [`hosts/shared`](../shared); the wire
contract is [`docs/host-protocol.md`](../../docs/host-protocol.md).

```sh
cd hosts/pi
node --test
```

## Run the host

```sh
node hosts/pi/src/cli.js
```

Defaults: port `7691`, bind `0.0.0.0`, harness `pi`, PIN file
`~/.config/agentlan/pi/pin` (created with a random six-digit PIN on first run,
mode `0600`), Pi session store `~/.pi/agent/sessions` (or
`PI_CODING_AGENT_SESSION_DIR`), workspace roots `[home]`, idle child stop after
5 minutes, mDNS enabled (`_agentlan._tcp` with TXT `version=1`, `harness=pi`,
`name=<display name>`). The shared advertiser announces the detected private
LAN IPv4 address on the interface that owns it, so a Tailscale/WireGuard
overlay default route does not hide the Pi host from the phone. Pass
`mdns: { addresses: [...] }` through `PiHost` options to override detection;
`--no-mdns` disables advertising. If discovery fails, run
`node hosts/shared/scripts/mdns-diag.mjs --probe`; typing the address/port/PIN
or scanning the QR code still works without mDNS.

The startup banner prints the PIN, the LAN pairing URI
(`agentlan://pair?v=1&host=...&port=7691&pin=<six digits>&harness=pi&name=...`)
and the loopback page URL. Like the loopback pairing page, the console banner is
local to the host computer; the PIN is never written to logs, `/info`, `hello`,
events or error messages. `--no-banner` suppresses the console banner for tests
or services.

Options: `--port`, `--host`, `--name`, `--pin-file`, `--session-dir`, `--root`
(repeatable), `--pi-bin`, `--runtime-dir`, `--idle-ms`, `--log-level`,
`--no-mdns`, `--no-banner`, `--help`, `--version`. Environment equivalents
include `AGENTLAN_PI_PORT`, `AGENTLAN_PI_HOST`, `AGENTLAN_PI_NAME`,
`AGENTLAN_PI_PIN_FILE`, `AGENTLAN_PI_SESSION_DIR`,
`AGENTLAN_PI_ROOTS` (colon-separated), `AGENTLAN_PI_IDLE_MS`,
`AGENTLAN_PI_RUNTIME_DIR`, `PI_BIN`, and Pi's own `PI_CODING_AGENT_DIR` /
`PI_CODING_AGENT_SESSION_DIR`.

## Desktop page and launcher

The loopback-only page at `http://127.0.0.1:7691/` (also `/pairing` and
`/index.html`) is a small desktop web client that speaks the same AgentLAN
WebSocket protocol as the phone:

- Session list and title/message search; new chat asks for a workspace folder
  (known workspaces plus a folder browser); chat transcript with streaming
  assistant, collapsible thinking and tool cards; delivery ticks; model and
  thinking pickers; prompt and Stop (busy prompts are rejected; no queue or
  steer); blocking approval/question sheets for `confirm`, `choice`, `text`,
  `editor` and `questions` interactions.
- Pairing information on the page: six-digit PIN, `agentlan://pair?...&harness=pi`
  URI(s), detected private LAN addresses, and an inline SVG QR code for the
  pairing URI. The QR encoder (`src/qr.js`) is a zero-dependency byte-mode
  implementation (ECC L, versions 1-10); if a display name makes the URI too
  long, the QR uses the same URI without the optional `name` parameter.
- The page logs in with the loopback PIN, opens a same-origin WebSocket at
  `/agentlan/v1/ws`, and renders only normalized protocol state. Static assets
  are served from `web/` at `/desktop/app.js`, `/desktop/client.js` and
  `/desktop/app.css`. All page and asset routes are loopback-only; non-loopback
  peers get `403` without the PIN or JavaScript.

The desktop client state machine is `web/client.js` (`DesktopClient`), shared
with Node integration tests. It keeps hello catalogs, sessions, transcript
items, streaming updates, delivery ticks, active runs and pending interactions
in sync; `web/app.js` only renders DOM and collects form input. A run started
here appears on the phone and vice versa.

### Launcher and runtime state

New launcher files (existing desktop entries are not modified):

| File | Purpose |
| --- | --- |
| `scripts/agentlan-pi-live.sh` | Desktop terminal entry: starts the host via `serve.sh`, prints the page URL/pairing info, opens the loopback page in the browser, and stops the host on Ctrl+C, window close or SIGTERM. `--no-browser` only prints the URL; `AGENTLAN_PI_LAUNCHER_NO_BROWSER=1` does the same. A second launch reports the running host and opens the page without starting another host. |
| `scripts/serve.sh` | Starts the host in the background (`--no-banner`, runtime dir passed) with any host options, waits for readiness, prints page/PIN/pairing info; exits `3` if already running. |
| `scripts/stop.sh` | Stops the recorded host (`SIGTERM`, waits, `SIGKILL` fallback) and removes `host.json`; idempotent. |
| `scripts/status.sh` | Prints running/stopped state and runtime info (exit `0` running, `3` stopped). |
| `scripts/common.sh` | Shared path/JSON/PIN helpers for the scripts. |
| `launcher/install.sh` | `install` (default), `uninstall`, `status`: generates `agentlan-pi.desktop` from `launcher/agentlan-pi.desktop.in` using this checkout's absolute paths and the detected terminal (`konsole`, `x-terminal-emulator`, `xfce4-terminal`, `xterm`, `gnome-terminal`; override with `AGENTLAN_PI_TERMINAL`), validates it with `desktop-file-validate` when available, installs it to `$XDG_DATA_HOME/applications/agentlan-pi.desktop` (default `~/.local/share/applications`) and links it as `AgentLAN Pi.desktop` on the desktop (`xdg-user-dir DESKTOP`, or `AGENTLAN_PI_DESKTOP_DIR`). No root access and no changes to existing desktop entries. |
| `launcher/agentlan-pi.desktop.in`, `launcher/agentlan-pi.svg` | Desktop entry template and neutral AgentLAN icon. |

Install and remove:

```sh
bash hosts/pi/launcher/install.sh            # install "AgentLAN Pi"
bash hosts/pi/launcher/install.sh uninstall  # remove menu + desktop entry
bash hosts/pi/launcher/install.sh status
```

Runtime state for the launcher lives in `~/.config/agentlan/pi/run` (override
with `AGENTLAN_PI_RUNTIME_DIR`): `host.json` (mode `0600` in a `0700` directory)
holds the PID, port, loopback URL, PIN, name/version, addresses and pairing
URIs; `host.out.log`/`host.err.log` are mode `0600` and never contain the PIN
(the launcher runs the host with `--no-banner` and prints the pairing info from
`host.json`). `host.json` is removed by `stop.sh` and by the host on graceful
shutdown. The launcher starts the host **without loading a model**: the Pi
catalog probe only runs control commands (`get_state`, model/thinking
catalogues, and `set_model`/`get_state`/`get_available_thinking_levels` per
model to read Pi's own new-chat thinking defaults), and a Pi child is spawned
only when a chat is prompted. A
standalone Pi terminal session is not live-followed by the desktop page either:
only sessions owned/open under the AgentLAN Pi host appear live.

## Pairing page (loopback only)

`GET /` (also `/pairing`) on the host port serves the desktop/pairing page with
the six-digit PIN, the LAN pairing URIs, detected private IPv4 addresses and an
inline SVG QR code. It is loopback-only: any non-loopback peer receives `403`
HTML that contains no PIN. The page is served through the adapter's
`handleHttp` hook; protocol endpoints stay under `/agentlan/v1/`.

## Architecture

| Module | Responsibility |
| --- | --- |
| `src/pi-host.js` | `PiHost`: adapter wiring, session catalog/state cache, command handlers, uploads, workspaces, alerts snapshots, idle timers, pairing banner. |
| `src/pi-session.js` | `PiSession`: one live session's transcript, run lifecycle, delivery ticks, interaction routing, child events. |
| `src/pi-rpc.js` | `PiRpcClient`: spawns one Pi child, strict LF JSONL framing (no `readline`), id-correlated commands, exit handling, graceful close. |
| `src/pi-catalog.js` | Model/thinking catalog probe (`pi --mode rpc --no-session` control commands only; no prompt/model call) and id mapping. |
| `src/session-catalog.js` | Pi session JSONL scanning, active-branch transcript reconstruction, metadata entry appends, deletion; root/realpath checks. |
| `src/normalize.js` | Pi message/event/extension-dialog normalization to AgentLAN models. |
| `src/desktop-page.js` | Loopback-only desktop/pairing page, static asset routes and HTML/asset responses. |
| `src/qr.js` | Zero-dependency QR Code Model 2 encoder (byte mode, ECC L, versions 1-10) and inline SVG renderer. |
| `src/cli.js` | Command-line entry, environment/flag parsing, runtime `host.json` handoff. |
| `web/page.html`, `web/app.css`, `web/app.js` | Desktop page shell, styles and DOM/controller bindings. |
| `web/client.js` | Shared `DesktopClient` state machine (hello/catalogs/transcript/delivery/runs/interactions), used by the page and Node tests. |
| `scripts/`, `launcher/` | Launcher/serve/stop/status/runtime scripts, desktop entry template/installer and neutral icon. |
| `test-support/stub-pi.js` | Scripted Pi RPC stub used by tests; never loads a model or calls the network. |
| `test/fixtures/sessions/` | Committed Pi session JSONL fixtures (renamed/deleted only after copying into temp dirs). |

### Session ownership and lifecycle

- **One child per live session.** All connections that called `sessions.open`
  subscribe to that session's events; the shared server delivers every
  published event to every subscribed connection. A second client never spawns
  a second child, and a prompt from any client runs on the same child.
- **New chat:** `sessions.create` validates the workspace (inside allowed roots)
  and generates the Pi session id; `pi --mode rpc --session <file>` resumes an
  existing session and `pi --mode rpc --session-id <id>` creates a new one.
  `--session-dir` is passed only when explicitly configured (otherwise Pi's
  default project layout/env is used). `--provider/--model/--thinking` come from
  the session's selection. Creating a chat is local and fast: no Pi child or
  model starts until a prompt, a rejected create returns the protocol error on
  the same WebSocket, and no Pi settings or session files are written.
- **New-chat default thinking (v1.5).** A new chat uses the same default level
  Pi's own TUI uses, never a level from another chat. At host start the catalog
  probe reads Pi's state and, for each available model, asks Pi (control
  commands only: `set_model` after restoring the original model/level, then
  `get_state` and `get_available_thinking_levels`) which level Pi selects for
  that model; this captures Pi's per-model settings, its saved default and its
  clamp behavior for each model's own levels. The observed level is advertised
  as that model's `defaultThinking` and used by `sessions.create` when
  `thinking` is omitted; the default model's value is the top-level
  `hello.defaultThinking`. `sessions.create` still uses the host default model
  unless `model` is supplied, and never reads a previous session's level. A
  model with no reasoning has `thinking: []` and no default. When probing a
  model fails (or with explicit option catalogs and no probe), the host default
  is clamped to each model's levels with Pi's `clampThinkingLevel` rules: keep
  the level when supported, otherwise the nearest supported level at or above
  it, then below it, then the first level; custom level ids with no Pi ordering
  resolve to the first level.
- **Cold history:** `sessions.open` reads the session file for a non-live
  session and reconstructs the active branch (leaf → parent chain) as
  normalized transcript items. Abandoned branches are excluded. A live session
  keeps its in-memory transcript (including streaming items and delivery
  ticks).
- **Idle stop and resume:** after a run finishes and no interaction is pending
  for `idleTimeoutMs`, the child is closed (stdin close, then SIGTERM, then
  SIGKILL). The transcript stays cached; the next prompt scans the session
  store, finds the file and respawns with `--session <path>`. A host restart
  reloads from the session files.
- **Busy rejection:** `session.prompt` rejects with `busy`/`The chat is already
  working.` while a run or prompt acceptance is in flight. There is no queue
  and no steer; clients stop before sending again. Per-session reservation makes
  concurrent prompts from different connections deterministic.
- **Stop:** `session.stop` cancels pending extension dialogs, sends Pi `abort`,
  finalizes streaming items as `stopped`, publishes the terminal run event and
  is idempotent (`{stopped:false}` when idle). Terminal events are published
  after final item events.
- **Unexpected child exit:** finalizes the run as `error` (or `stopped` if a
  stop was requested), cancels pending interactions and publishes a
  session-scoped `error` alert when idle.

### Normalized events

Pi `message_start`/`message_update`/`message_end` and `tool_execution_*`
records become AgentLAN `assistant`, `thinking`, `tool`, `run`, `delivery`,
`interaction` and `transcript` events:

- Assistant text blocks stream as `assistant` items (`kind: message`), thinking
  blocks as `thinking` items; `text_end`/`thinking_end` and `message_end` are
  authoritative and item text is kept monotonic.
- Tool calls become `tool` items keyed by Pi `callId` (`id: tool_<callId>`,
  `tool.callId/name/input/output/status`, `item.text` mirrors output).
  `toolcall_start/end`, `tool_execution_start/update/end` and the final
  `toolResult` message update the same item; `done: true` is emitted once.
- Each assistant message ends with final `done: true` item events; the run ends
  at Pi `agent_settled` (not `agent_end`, because retries/compaction can still
  follow). Provider `stopReason: "error"` produces a failed item status, an
  `error` transcript item and a terminal `run` error.
- The user item is created by the host at prompt time (`session.prompt`
  returns `userItemId`) and a transcript snapshot is published at run start so
  every device sees the prompt; Pi's user message echo is not duplicated.
- `session_info_changed`, `thinking_level_changed`, `session_info`,
  `model_change` and `thinking_level_change` entries update session metadata.

### Pi delivery ticks

Public Pi events are sufficient; no status extension is installed:

- **Sent** is emitted at the first assistant `message_start`: the point where
  the message reaches the LLM engine after any prefill preparation such as
  model loading has finished and prefill has just begun (Pi emits it when the
  provider stream starts, after the provider handshake). The host emits nothing
  at prompt submission, `agent_start` or `turn_start`, so a model still loading
  into memory shows no tick. A long prefill (after `message_start`, before the
  first output event) shows only Sent.
- **Read** is emitted when prefill is done and the next stage begins: the first
  thinking, text or tool-call output
  (`thinking_start`/`text_start`/`toolcall_start`/delta or
  `tool_execution_start`). If output arrives without a prior `message_start`,
  Sent is emitted first so ticks never invert.
- Ticks are per run: at most one Sent and one Read; later steps or provider
  retries add none. Ticks never downgrade: once Read is emitted no Failed tick
  follows. A run that fails before Read emits `delivery failed` with the error
  message. User item `delivery` is carried live and omitted when history is
  reloaded from a session file (the host cannot reconstruct it after a
  restart).

### Extension dialogs → interactions

Pi `extension_ui_request` dialogs are registered in the shared
`InteractionStore` and routed back with `extension_ui_response`:

| Pi method | AgentLAN kind | Answer routing |
| --- | --- | --- |
| `confirm` | `confirm` (`yes`/`no`) | `confirmed: true/false` |
| `select` | `choice` (`opt_0`, `opt_1`, …) | `value: <original option string>` |
| `input` | `text` (`allowEmpty: true`, placeholder in `detail`) | `value: <text>` |
| `editor` | `editor` (`defaultValue: prefill`, `allowEmpty: true`) | `value: <text>` |
| `notify`, `setStatus`, `setWidget`, `setTitle`, `set_editor_text` | ignored (fire-and-forget) | no response |

A request `timeout` becomes `expiresAt`; when it fires the interaction resolves
`expired` and the Pi dialog is cancelled. Stop/delete/child-exit cancel pending
dialogs and publish `interaction resolved`. First accepted answer wins via the
shared store; later answers get `interaction-closed`; invalid answers get
`bad-request` without closing the dialog. Pending interactions feed
`sessions.open.pendingInteractions`, `SessionSummary.pendingInteractions` and
`alerts.watch.pending`.

### Uploads

- General files are stored inside the session workspace at
  `.agentlan/uploads/<sessionId>/<uploadId>-<sanitized name>` (mode `0600`,
  directory `0700`) via `writeUploadFile`.
- `images` are passed to Pi as image input (`prompt.images` with base64 data and
  MIME type); `file` uploads are referenced in the prompt text:
  `Attached files:\n- <workspacePath>` (workspace-relative path) and listed in
  the user item's `attachments`. Image-only prompts keep empty text.
- Uploads require an existing session and a workspace inside the allowed roots;
  unknown sessions return `not-found`, workspaces outside roots return
  `workspace-invalid`, and unknown/foreign attachment ids in a prompt return
  `bad-request`.
- Deleting a session removes its host-managed upload directory.

### Workspaces

`workspace.list` offers recent existing session folders that are inside the
allowed roots (default: home; configurable via `--root`/`AGENTLAN_PI_ROOTS`).
`workspace.browse` uses the shared boundary browser (hidden folders omitted,
sorted, symlinks resolving outside roots rejected). `sessions.create` requires
an existing folder inside the roots; `workspace-invalid` / `not-found` follow
the protocol.

### Capabilities

Pi advertises: `rename`, `delete`, `search`, `create`, `browse`, `modelPicker`,
`thinkingPicker`, `images`, `files`, `stop`, `interactions`, `alerts`,
`deliveryTicks`, `liveFollow`, `fileDownload` = `true`; `pin`, `archive`,
`editMessage`, `retryMessage`, `sandboxPolicy`, `agentUpdates`,
`questionCustomAnswers` = `false`.
`fileDownload` enables authenticated `GET /agentlan/v1/download` for any
regular file readable by the host account (section 5.5 of the protocol).
`questionCustomAnswers` is `false`: Pi has confirm/select/input/editor
extension dialogs but no ask-questions batch with DSH web-style "Other"/custom
option answers or multi-select options, so Pi emits no `allowCustom` or
`multiSelect` rich choice fields and clients hide those affordances. Pi has no
sandbox/permission policy layer, so it sends no `sandbox` object on `hello`,
`catalog` or session summaries; clients show the feature as unsupported for a
Pi connection. Pi has no subagent or agent-team runtime, so it sends no
`agentUpdate` transcript rows either; clients show agent updates as
unsupported for a Pi connection. `modelPicker`/`thinkingPicker` require a non-empty
catalog (probe or explicit options). Thinking levels are model-driven: a Pi
model that carries its own `thinkingLevelMap` gets exactly the levels Pi's
`getSupportedThinkingLevels` rules allow for that model (`null` removes a
level; `xhigh`/`max` exist only when mapped), and an explicit per-model
`thinking` list in host options is preserved verbatim (arbitrary ids, labels
and order). A model with thinking support and no own list falls back to the
catalog-wide list (`get_available_thinking_levels` from the probe, or the
`thinking` option); the probe also reports each model's own levels and
new-chat default directly. The host `defaultThinking` is clamped to each
model's levels as described under "New-chat default thinking" instead of being
dropped when the model cannot use the exact saved level; models without
reasoning advertise `thinking: []`. Top-level `thinking` is the deduplicated
union in model order for old clients. `session.setThinking`
validates against the current model's list, and `session.setModel`/
`sessions.create` normalize invalid levels in the documented order (live
children receive the normalized level); `sessions.create` uses the model's
advertised default when `thinking` is omitted. Disabled commands fail before
validation with the documented `Not supported yet: ...` messages (`pinning
chats`, `archiving chats`, `editing messages`, `retrying messages`, `model
selection`, `thinking selection`).

### Security

- Shared private-LAN peer guard on every HTTP request and WS upgrade; loopback
  accepted for the desktop client and tests, can be disabled with
  `allowLoopback:false`.
- PIN from `~/.config/agentlan/pi/pin` (or `--pin-file`), constant-time compare,
  per-IP login lockout and HTTP rate limiting from `hosts/shared`; PIN redacted
  from all logs.
- The desktop/pairing page and its static assets enforce loopback themselves
  and return `403` without the PIN or JavaScript to any LAN peer. No credentials
  are put in URLs.
- The desktop page uses a strict same-origin Content Security Policy
  (`default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'
  ws:; img-src 'self' data:; base-uri 'none'; form-action 'self'; frame-ancestors
  'none'`), has no inline scripts, and renders transcript/pairing data with
  `textContent`/DOM APIs (no untrusted HTML insertion).
- Launcher runtime state (`~/.config/agentlan/pi/run`) is `0700` with
  `host.json` and logs at `0600`; `host.json` holds the PIN so it has the same
  local-only protection as the PIN file. Launcher logs use `--no-banner` and
  never contain the PIN.
- Session files are only read/deleted inside the configured session root
  (realpath-checked); browse and upload paths stay inside allowed workspace
  roots.

## Tests

`node --test` runs the deterministic suite with a Node stub Pi process
(`test-support/stub-pi.js`) and committed session fixtures; no real Pi, model or
local LLM is started. Prompt text markers (`TRIGGER_HOLD`, `TRIGGER_ERROR`,
`TRIGGER_INTERACTION_CONFIRM/SELECT/INPUT/EDITOR`, `TRIGGER_INTERACTION_TIMEOUT`)
select scripted behavior in the stub. Coverage includes auth/PIN/rate limits,
loopback page, capabilities and gating, session list/open/search/rename/delete,
workspace boundaries, uploads and image input, model/thinking catalog and
selection, multi-client live sessions, busy rejection, stop, delivery tick
timing, extension dialog routing, timeouts, alerts, idle stop/resume and host
restart history. Desktop coverage adds QR encoder round-trip/Reed-Solomon
checks, page/assets loopback+CSP tests, two `DesktopClient` instances sharing a
live session with streaming and approval/question state, and launcher tests
(`bash -n`, temp-home install/uninstall with `desktop-file-validate`,
`serve.sh`/`status.sh`/`stop.sh`, and a launcher SIGTERM run asserting the host
starts with a stub Pi and never sends a prompt).

## Limitations

- No message queue, steer, edit, retry, pin or archive (capabilities are
  false).
- The desktop page is intentionally minimal: it does not implement uploads,
  rename/delete, notifications or offline reading; use the Android app for
  uploads and session management. It does not render Markdown beyond preserving
  text/whitespace.
- Pi session files are shared with the Pi CLI and other Pi hosts; no writer
  lease is enforced. A standalone Pi terminal session is not live-followed: it
  appears in the list once persisted, and the host starts its own child when it
  is prompted/resumed.
- The model/thinking catalog and per-model new-chat defaults are read at host
  start; restart the Pi host to pick up changes in Pi's model catalogue or
  thinking settings (the Pi host does not publish live `catalog` events or
  re-probe on every `hello`). Per-model `thinkingLevelMap` differences are
  honoured when Pi reports them; a reasoning model without its own map falls
  back to the probed catalog-wide list, and Pi itself clamps any level it does
  not support for that model. The per-model probe is bounded (64 models and
  4 seconds) so a huge catalog cannot stall startup; unprobed models keep the
  clamped fallback.
- **Work details timing (v1.2):** live runs attach
  `turn: { startedAt, endedAt?, status }` to the user item from the host run
  boundaries (`run started`/terminal `run` events carry the same times).
  Reloaded history derives each turn from the persisted user message entry
  timestamp to the latest assistant message entry timestamp; a turn without an
  assistant completion carries no timing, and `stopReason` error/aborted maps
  to `error`/`stopped` (a tool-use-only unfinished turn is `stopped`, normal
  stop/length is `finished`). No duration is fabricated. The live activity
  title needs no host field; the client derives it from streaming
  thinking/tool item events.
- The installed desktop entry embeds this checkout's absolute path (generated
  by `launcher/install.sh`); rerun the installer after moving the repository.
  No machine-specific absolute paths are stored in the repository itself.
