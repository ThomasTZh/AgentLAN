# AgentLAN Pi host

Part of [AgentLAN](../../README.md) · [Documentation](../../docs/README.md) · [Install and run](../../docs/install.md) · [Host protocol v1](../../docs/host-protocol.md)

`hosts/pi` owns live Pi sessions for AgentLAN v1: one local-network-only host process that runs one `pi --mode rpc` child per live session, multiplexes every connected client onto that session, stops idle children and resumes them from the Pi session store later. Transport, auth, PIN handling, validation, upload limits, subscriptions and mDNS come from [`hosts/shared`](../shared); the wire contract is [docs/host-protocol.md](../../docs/host-protocol.md).

```sh
cd hosts/pi && node --test
```

## Run the host

```sh
node hosts/pi/src/cli.js
```

| Item | Default |
| --- | --- |
| Port / bind | `7691` / `0.0.0.0`; harness `pi` |
| PIN file | `~/.config/agentlan/pi/pin`, random six-digit PIN on first run, mode `0600` |
| Session store | `~/.pi/agent/sessions` (or `PI_CODING_AGENT_SESSION_DIR`) |
| Workspace roots | `[home]`; idle child stops after 5 minutes |
| mDNS | `_agentlan._tcp` with TXT `version=1`, `harness=pi`, `name=<display name>`; announced on the interface that owns the detected private LAN IPv4, so a Tailscale/WireGuard overlay default route does not hide the host. `mdns: { addresses }` overrides detection; `--no-mdns` disables |
| Banner | PIN, LAN pairing URI (`agentlan://pair?v=1&host=...&port=7691&pin=<six digits>&harness=pi&name=...`) and loopback page URL; `--no-banner` suppresses it; never in logs, `/info`, `hello`, events or errors |

Flags: `--port`, `--host`, `--name`, `--pin-file`, `--session-dir`, `--root` (repeatable), `--pi-bin`, `--runtime-dir`, `--idle-ms`, `--log-level`, `--no-mdns`, `--no-banner`, `--help`, `--version`. Environment: `AGENTLAN_PI_PORT`, `AGENTLAN_PI_HOST`, `AGENTLAN_PI_NAME`, `AGENTLAN_PI_PIN_FILE`, `AGENTLAN_PI_SESSION_DIR`, `AGENTLAN_PI_ROOTS` (colon-separated), `AGENTLAN_PI_IDLE_MS`, `AGENTLAN_PI_RUNTIME_DIR`, `PI_BIN`, and Pi's `PI_CODING_AGENT_DIR`/`PI_CODING_AGENT_SESSION_DIR`. If discovery fails, run `node hosts/shared/scripts/mdns-diag.mjs --probe`; typed address/port/PIN and the QR still work without mDNS.

## Desktop page and launcher

The loopback-only page at `http://127.0.0.1:7691/` (also `/pairing`, `/index.html`) is a small desktop web client on the same AgentLAN WebSocket protocol as the phone: session list/search, workspace picker, streaming transcript with thinking/tool cards and delivery ticks, model/thinking pickers, prompt/Stop (running prompts without `delivery` are still `busy`; queue/steer follow-ups are accepted) and approval/question sheets (`confirm`, `choice`, `text`, `editor`, `questions`). It shows the six-digit PIN, `agentlan://pair?...&harness=pi` URI(s), LAN addresses and an inline SVG QR (`src/qr.js`, byte mode, ECC L, versions 1-10; drops `name` if the URI is too long). It logs in with the loopback PIN, opens `/agentlan/v1/ws` and renders normalized state; assets come from `web/` at `/desktop/app.js`, `/desktop/client.js` and `/desktop/app.css`. Page and asset routes are loopback-only (`403` without PIN or JavaScript to LAN peers). `web/client.js` is the shared `DesktopClient`; `web/app.js` renders DOM; a run started on the desktop appears on the phone and vice versa.

| Launcher file | Purpose |
| --- | --- |
| `scripts/agentlan-pi-live.sh` | Terminal entry: starts via `serve.sh`, prints page URL/pairing info, opens the loopback page, stops the host on Ctrl+C, close or SIGTERM; `--no-browser` (or `AGENTLAN_PI_LAUNCHER_NO_BROWSER=1`) only prints; a second launch reuses the running host |
| `scripts/serve.sh`, `scripts/stop.sh`, `scripts/status.sh`, `scripts/common.sh` | Background start (`--no-banner`, runtime dir) with readiness wait and exit `3` if running; stop (SIGTERM, wait, SIGKILL) and remove `host.json`; status (exit `0` running, `3` stopped); shared path/JSON/PIN helpers |
| `launcher/install.sh` | `install` (default), `uninstall`, `status`: generates `agentlan-pi.desktop` from `launcher/agentlan-pi.desktop.in` with this checkout's absolute paths and a detected terminal (`konsole`, `x-terminal-emulator`, `xfce4-terminal`, `xterm`, `gnome-terminal`; `AGENTLAN_PI_TERMINAL` overrides), validates with `desktop-file-validate` when available, installs to `$XDG_DATA_HOME/applications/agentlan-pi.desktop` and links `AgentLAN Pi.desktop` on the desktop (`xdg-user-dir DESKTOP` or `AGENTLAN_PI_DESKTOP_DIR`); no root or changes to existing entries |
| `launcher/agentlan-pi.desktop.in`, `launcher/agentlan-pi.svg` | Desktop entry template and neutral AgentLAN icon |

```sh
bash hosts/pi/launcher/install.sh            # install "AgentLAN Pi"
bash hosts/pi/launcher/install.sh uninstall  # remove menu + desktop entry
bash hosts/pi/launcher/install.sh status
```

Runtime state is in `~/.config/agentlan/pi/run` (`AGENTLAN_PI_RUNTIME_DIR` override): `host.json` (mode `0600` in a `0700` directory) holds PID, port, loopback URL, PIN, name/version, addresses and pairing URIs; logs are mode `0600` and never contain the PIN. The launcher starts the host **without loading a model**: the probe uses control commands only, and a Pi child spawns only when a chat is prompted (composer autocomplete may run a short-lived `pi --mode rpc --no-session` probe for a cold chat; it never prompts). A standalone Pi terminal session is not live-followed by the desktop page or the phone: only sessions owned or opened under the AgentLAN Pi host appear live (a persisted terminal session enters the list and the host resumes it when prompted).

## Pairing page (loopback only)

`GET /` (also `/pairing`) serves the page with PIN, LAN pairing URIs, private IPv4 addresses and an inline SVG QR; non-loopback peers get `403` HTML with no PIN. It uses the adapter's `handleHttp` hook; protocol endpoints stay under `/agentlan/v1/`.

## Architecture

Modules: `pi-host` (adapter, session cache, commands, uploads, workspaces, alerts, idle timers, banner), `pi-session` and `pi-rpc` (transcript, runs, ticks, interactions, one Pi child with LF JSONL framing), `pi-catalog` and `session-catalog` (model/thinking probe with control commands only, JSONL scan, active-branch reconstruction, root/realpath checks), `autocomplete` (`get_commands` candidates, Pi source tags and `/` query matching), `normalize`, `desktop-page`, `qr` (zero-dependency encoder), `cli`; `web/` holds the desktop shell and shared `DesktopClient`, `scripts/` and `launcher/` the launcher, and `test-support/`/`test/fixtures/` the stub Pi and session fixtures.

### Session ownership and lifecycle

| Topic | Summary |
| --- | --- |
| One child per live session | All `sessions.open` connections subscribe; a prompt from any client runs on the same child. |
| New chat | `sessions.create` validates the workspace inside allowed roots and generates the id; `--session <file>` resumes, `--session-id <id>` creates; no child or model starts until a prompt, and no Pi settings or session files are written. |
| New-chat default thinking (v1.5) | The start-up probe reads Pi's per-model level via control commands (`set_model`, `get_state`, `get_available_thinking_levels`) after restoring the original model/level; it is `defaultThinking`, and the default model's value is `hello.defaultThinking`. No other chat's level is reused; no-reasoning models get `thinking: []`. Without a probe, the host default clamps with `clampThinkingLevel` rules (keep, nearest above, below, first). |
| Cold history and idle stop | A non-live `sessions.open` rebuilds the active branch from the session file; abandoned branches are excluded. An idle child closes (stdin, SIGTERM, SIGKILL) after `idleTimeoutMs`; the next prompt respawns with `--session <path>`; host restart reloads from files. |
| Busy, queue/steer, stop and exit | Prompts during a run without `delivery` get `busy`/`The chat is already working.` With `delivery: "queue"`/`"steer"` the host sends Pi RPC `prompt` with `streamingBehavior: "followUp"`/`"steer"`, maps Pi's `queued`/`handled`/`started` disposition, returns the active `runId` plus the minted `userItemId`, and keeps the active run; on `queued` the host records a pending entry and publishes the user item with the returned id when Pi's user `message_start` arrives (`queue_update` moves entries to a delivering FIFO first). A `handled` follow-up returns `queued: false` with no user item; `started` adopts the prompt as a new run with the same minted identity. `session.stop` cancels dialogs, sends Pi `clear_queue` before `abort`, clears pending/delivering host records, finalizes items as `stopped` and is idempotent (clearing pending input on an idle runtime reports `stopped: false`); unexpected exit finalizes `error`/`stopped` and publishes a session error alert when idle. |

### Events, delivery ticks and dialogs

`message_*` and `tool_execution_*` become `assistant`, `thinking`, `tool`, `run`, `delivery`, `interaction` and `transcript` events. Text and thinking stream monotonically (`*_end`/`message_end` authoritative). Tool items are keyed `tool_<callId>` with `callId/name/input/output/status`, updated by `toolcall_*`, `tool_execution_*` and the final `toolResult` message, with `done: true` once. Each assistant message ends with final `done: true`; runs end at `agent_settled` (not `agent_end`, because retries/compaction can follow); `stopReason: "error"` gives a failed item, an error item and a terminal run error. The host creates the user item at prompt time (`userItemId`) and publishes a snapshot, so Pi's echo is not duplicated. Metadata entries (`session_info_changed`, `thinking_level_changed`, `model_change`, `thinking_level_change`, `session_info`) update the summary.

**Delivery ticks:** public Pi events suffice, no status extension. **Sent** at the first assistant `message_start` (after model loading, as prefill begins); nothing at prompt submission, `agent_start` or `turn_start`, so a loading model shows no tick and a long prefill shows only Sent. **Read** at the first thinking, text or tool-call output (`thinking_start`/`text_start`/`toolcall_start`/delta or `tool_execution_start`); output without a prior `message_start` emits Sent first. At most one Sent and one Read per run; later steps or retries add none; never downgrade; a failure before Read emits `delivery failed`. `delivery` is live-only and omitted on reloaded history.

| Pi method | AgentLAN kind | Answer routing |
| --- | --- | --- |
| `confirm` | `confirm` (`yes`/`no`) | `confirmed: true/false` |
| `select` | `choice` (`opt_0`, `opt_1`, ...) | `value: <original option string>` |
| `input` | `text` (`allowEmpty: true`, placeholder in `detail`) | `value: <text>` |
| `editor` | `editor` (`defaultValue: prefill`, `allowEmpty: true`) | `value: <text>` |
| `notify`, `setStatus`, `setWidget`, `setTitle`, `set_editor_text` | ignored (fire-and-forget) | no response |

A `timeout` becomes `expiresAt` (fires `expired` and cancels the Pi dialog). Stop, delete and child exit cancel pending dialogs and publish `interaction resolved`. First accepted answer wins; later answers `interaction-closed`, invalid answers `bad-request` without closing the dialog. Pending interactions feed `sessions.open.pendingInteractions`, `SessionSummary.pendingInteractions` and `alerts.watch.pending`.

### Uploads, workspaces and capabilities

- Files go to `.agentlan/uploads/<sessionId>/<uploadId>-<sanitized name>` in the workspace (mode `0600`, directory `0700`) via `writeUploadFile`; deleting a session removes its uploads. Images use `prompt.images` (base64 + MIME); files are referenced as `Attached files:\n- <workspacePath>` and in `attachments`; image-only prompts keep empty text. Unknown session `not-found`, outside roots `workspace-invalid`, foreign attachment `bad-request`. `workspace.list` offers recent session folders inside the allowed roots (default home, `--root`/`AGENTLAN_PI_ROOTS`); `workspace.browse` uses the shared boundary browser; `sessions.create` requires an existing folder inside the roots.
- True capabilities: `rename`, `delete`, `search`, `create`, `browse`, `modelPicker`, `thinkingPicker`, `images`, `files`, `stop`, `interactions`, `alerts`, `deliveryTicks`, `liveFollow`, `fileDownload`, `autocomplete`, `hostCommands`, `queue`, `steer`. False: `pin`, `archive`, `editMessage`, `retryMessage`, `sandboxPolicy`, `agentUpdates`, `questionCustomAnswers`, `agentTeams`. `fileDownload` serves the authenticated `GET /agentlan/v1/download` endpoint for any regular file readable by the host account (protocol section 5.5). Pi has no custom/multi-select question fields, no sandbox object, no built-in Agent Teams state and no `agentUpdate` rows; clients show those as unsupported.
- Composer autocomplete (v1.5.1, host commands v1.5.2): `session.autocomplete` serves Pi's prompt-capable `/` candidates from the `get_commands` RPC — prompt templates first, then extension commands, then skills (`/skill:name ` insertion; `get_commands` names skills `skill:<name>`). With `include: ["commands"]` and `hostCommands`, the one Pi built-in host command is prepended: `compact` (`Manually compact the session context`, `/compact `); a prompt-capable row named `compact` is dropped so the single row routes to the built-in. Descriptions carry Pi TUI source tags (`[u]`, `[p]`, `[t]`, `[u:npm:<source>]`; other package sources collapse to their scope tag); the built-in has no tag. The installed `/plan` extension command stays an ordinary prompt-capable candidate (`[u] Toggle plan mode (read-only exploration)`). The first request asks a live child directly; a cold session uses a short-lived `--mode rpc --no-session` probe in the session workspace. Either result is cached briefly (`autocompleteCacheMs`, default 30 s) so a typed query neither respawns Pi nor re-sends the whole command list per keystroke. Query matching mirrors the TUI: case-insensitive ordered subsequence, skill names tried by bare name before full `skill:name`; whitespace yields no candidates. Failures yield an empty candidate list; no session, model or prompt work happens. Pi's other built-in TUI commands (`/model`, `/hotkeys`, ...) and argument completions are not served because they cannot run through `session.prompt` or have no phone surface.
- Host commands (`session.command`, v1.5.2): only `/compact` or `/compact <instructions>` (exact name, trimmed) is executable; every other line — including prompt templates, extension commands, skills and the installed `/plan` — returns `matched: false` without spawning a Pi child so the phone sends it through `session.prompt`. Attachments cannot accompany `/compact` (matched error `Attachments cannot accompany /compact.`, uploads kept); an active run returns `busy`. Otherwise the host starts/reuses the session child and sends the Pi RPC `compact` command `{ customInstructions? }` with a 120 s timeout (`commandTimeoutMs`), returning `Compacted the session context (~N → ~M tokens).` when Pi reports `tokensBefore`/`estimatedTokensAfter`, else `Compacted the session context.`. Pi RPC compaction rejections (`Nothing to compact`, `Already compacted`, compaction cancelled/failed) return as matched command errors with Pi's message; spawn/infrastructure failures are protocol errors.
- Thinking levels are model-driven: `thinkingLevelMap` or an explicit per-model list applies (`null` removes a level; `xhigh`/`max` only when mapped), a thinking-capable model without one uses the catalog-wide list, and no-reasoning models get `[]`; top-level `thinking` is the deduplicated union for old clients. `session.setThinking` validates against the current model; `session.setModel`/`sessions.create` normalize invalid levels, and create uses the model default when `thinking` is omitted. Disabled commands fail with `Not supported yet: ...` (`pinning chats`, `archiving chats`, `editing messages`, `retrying messages`, `model selection`, `thinking selection`).

### Security

- Shared private-LAN peer guard on every HTTP request and WebSocket upgrade; loopback is accepted for the desktop client/tests and can be disabled with `allowLoopback:false`.
- PIN from `~/.config/agentlan/pi/pin` (or `--pin-file`), constant-time compare, per-IP login lockout and HTTP rate limiting from `hosts/shared`; redacted from all logs.
- The desktop/pairing page and assets enforce loopback themselves and return `403` without PIN or JavaScript to LAN peers. It uses a strict same-origin CSP (`default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self' ws:; img-src 'self' data:; base-uri 'none'; form-action 'self'; frame-ancestors 'none'`), has no inline scripts and renders with `textContent`/DOM APIs.
- Launcher runtime state (`~/.config/agentlan/pi/run`) is `0700` with `host.json` and logs at `0600`; `host.json` holds the PIN and has the same local-only protection as the PIN file. Session files are read or deleted only inside the configured session root (realpath-checked); browse/upload paths stay inside allowed roots.

## Tests

`node --test` runs the deterministic suite with a Node stub Pi process (`test-support/stub-pi.js`) and committed session fixtures; no real Pi, model or local LLM starts. Prompt markers (`TRIGGER_HOLD`, `TRIGGER_ERROR`, `TRIGGER_HANDLED`, `TRIGGER_STARTED`, `TRIGGER_INTERACTION_CONFIRM/SELECT/INPUT/EDITOR`, `TRIGGER_INTERACTION_TIMEOUT`) select scripted behavior. Coverage includes auth/PIN/rate limits, loopback page, capabilities, session list/open/search/rename/delete, workspace boundaries, uploads and image input, model/thinking catalog and selection, composer autocomplete (cold probe, live child, source tags, query matching, capability gate, empty/failing `get_commands`, `compact` include order/conflict and include gating), `session.command` (`/compact` success text/instructions, unmatched lines without spawn, attachment refusal with upload kept, busy run, RPC rejections, validation), multi-client live sessions, re-entry during a streaming step (`sessions.open` keeps the in-flight thinking row, later events settle it and `activeRun` clears), busy rejection, queue/steer follow-ups (`queued` result and user item mapping, `handled`/`started` dispositions, stop clearing Pi's queue before abort), stop, delivery ticks, dialog routing, timeouts, alerts, idle stop/resume and host restart history. Desktop tests cover QR encoder round-trip/Reed-Solomon checks, page/assets loopback and CSP, two `DesktopClient` instances sharing a live session, and launcher scripts (temp-home install/uninstall with `desktop-file-validate`, `serve.sh`/`status.sh`/`stop.sh`, launcher SIGTERM with a stub Pi and no prompt). Full commands and coverage: [docs/testing.md](../../docs/testing.md).

## Limitations

- No message edit, retry, pin or archive (capabilities are false); queue/steer cover follow-up prompts only, not edits or retries. AgentLAN `session.command` lines remain unqueued and return `busy` while a run is active.
- Autocomplete lists `get_commands` rows plus, only with `include: ["commands"]`, the `compact` built-in. Pi's other built-in TUI commands (session topology, auth, model/thinking/name pickers, export/import, stats, quit) and `/model`/`/thinking` argument completions are TUI-only and absent; the TUI's `enableSkillCommands` discovery toggle is not read (skills stay listed and `/skill:name` remains valid prompt text either way). Other `@` file/symbol providers are not served. `/plan` is the installed plan-mode extension command (a prompt-capable candidate), not a host command.
- The desktop page is intentionally minimal: no uploads, rename/delete, notifications or offline reading (use the Android app) and no Markdown rendering beyond preserved text/whitespace.
- Pi session files are shared with the Pi CLI and other Pi hosts; no writer lease is enforced. A standalone Pi terminal session is not live-followed: it appears in the list once persisted, and the host starts its own child when it is prompted/resumed.
- The model/thinking catalog and per-model new-chat defaults are read at host start; restart the Pi host to pick up changes (no live `catalog` events or re-probe per `hello`). Per-model `thinkingLevelMap` differences are honoured when Pi reports them; a reasoning model without its own map falls back to the catalog-wide list, and Pi clamps unsupported levels. The probe is bounded (64 models, 4 s).
- **Work details timing (v1.2):** live runs attach `turn: { startedAt, endedAt?, status }` from host run boundaries; reloaded history derives each turn from persisted user-to-latest-assistant entry timestamps. A turn without an assistant completion carries no timing; `stopReason` error/aborted maps to `error`/`stopped`; no duration is fabricated.
- The installed desktop entry embeds this checkout's absolute path (generated by `launcher/install.sh`); rerun the installer after moving the repository. No machine-specific absolute paths are stored in the repository itself.
