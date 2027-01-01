<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/icon/monochrome/dark/lazy-robot-monochrome-dark-1024.png">
    <source media="(prefers-color-scheme: light)" srcset="assets/icon/monochrome/light/lazy-robot-monochrome-light-1024.png">
    <img src="assets/icon/monochrome/light/lazy-robot-monochrome-light-1024.png" alt="AgentLAN logo" width="200">
  </picture>

# AgentLAN

</div>

AgentLAN lets a phone follow and answer work that AI assistants are doing on a computer in the same home network. The repository contains the phone app, the programs that run on the computer, and the tests and instructions needed to run them. The automated checks pass with stand-in programs, and the app has been tested on a real phone.

## Purpose and gaps

AgentLAN is for following and answering AI coding assistant sessions running on a computer, from a phone on the same private network [1] [2].

- **Gap:** The earlier dsh-mobile and pi-mobile phone apps covered DSH and Pi separately, each with its own transport.
- **Approach:** One Android app, one frozen host protocol and one shared host toolkit, with a separate adapter for each harness. Settled decisions are in [docs/product-brief.md](docs/product-brief.md); the frozen wire contract is in [docs/host-protocol.md](docs/host-protocol.md).

### What it is

- **One app, two harnesses.** One native chat client for DSH and Pi; the app detects the harness from `/agentlan/v1/info` and never asks for a harness type. A harness it does not know shows **"not supported yet"**.
- **Shared live sessions.** The phone attaches to the computer's conversations: opening a chat loads host history and subscribes to live events; a run started on the computer appears on the phone, and an answer on any device clears everywhere.
- **Local network only.** Flat, named LAN address-and-port connections. Public and overlay (CGNAT/Tailscale-style) addresses are rejected by the hosts and by the app.
- **Built to grow by adapter.** Every optional behaviour is gated by capability flags, never by harness names; a new harness is a new host adapter.

| Aspect | Detail |
| --- | --- |
| Phone | Android 10+ (API 29+), package `dev.agentlan.mobile`, Kotlin + Jetpack Compose, minSdk 29, targetSdk 37 |
| Hosts | DSH helper on port **3083** (plugin inside `dsh web`, Node.js 24.22.3+ required by DSH 0.4) and Pi host on port **7691**, Node.js 22+ |
| Network | Private LAN/Wi-Fi only: no cloud, accounts, telemetry, relay or tunnel |
| Licence | MIT for original code, documentation, icons and assets; see [LICENSE](LICENSE) |

Current public release **v1.6.1**: see [RELEASE-NOTES.md](RELEASE-NOTES.md) and the [GitHub releases](https://github.com/ThomasTZh/AgentLAN/releases). v1.6.1 changes the composer while working, chat-list refresh, the server menu, and transcript presentation, with behaviour in [docs/product-brief.md](docs/product-brief.md) section 26 (v1.6.0 DSH 0.4 additions in section 25; v1.5.2, v1.5.1, v1.5, v1.4, v1.3 and v1.2 additions in sections 24, 23, 22, 21, 20 and 19), the v1.1 contracts in [docs/v1.1-interaction-spec.md](docs/v1.1-interaction-spec.md), and the v1.2-v1.6.1 theme mappings in [docs/theme.md](docs/theme.md) sections 7-14. v1.6.1 adds the Send/Stop composer matrix, `Send while working` (Queue default) and a long-press Queue/Steer/Stop menu, capability-gated queue and steer follow-ups, pull-to-refresh and a syncing refresh arrow, removal of the Theme row from the server menu, chronological Work details groups interleaved with assistant replies, and `Replies After Collapse` (Final answer only default). The additive protocol additions are the `queue`/`steer` capabilities and `session.prompt` `delivery`/`queued` (app versionName `1.6.1`, versionCode 11; host package versions stay `0.1.0`), with no new colour tokens ([docs/theme.md](docs/theme.md) section 14) and no new command, error, event or transcript item kind. See [docs/product-brief.md](docs/product-brief.md) section 26, [docs/theme.md](docs/theme.md) section 14, [docs/host-protocol.md](docs/host-protocol.md) sections 7, 9.9, 9.10, 10.4, 10.5 and 14, [docs/testing.md](docs/testing.md) section 5.13, and [docs/verification/](docs/verification/README.md).

Previous release **v1.6.0**: it rebuilds the DSH helper for DSH `0.4.0-rc.2` and Node 24, shows built-in Agent Teams read-only (Team mode, members and shared task board), renders new DSH tool results as safe bounded cards, and adds the `agentTeams` capability, `TeamState` and `team` event to protocol v1 (app versionName `1.6.0`, versionCode 10; host package versions stay `0.1.0`), with no new colour tokens ([docs/theme.md](docs/theme.md) section 13). See the [v1.6.0 release](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.6.0), [docs/product-brief.md](docs/product-brief.md) section 25, [docs/dsh-0.4-tools.md](docs/dsh-0.4-tools.md), [docs/host-protocol.md](docs/host-protocol.md) sections 8.4, 8.11, 9.4, 10.10 and 14, and [docs/testing.md](docs/testing.md) section 5.12.

## Features

| Area | What you get | Details |
| --- | --- | --- |
| Connections | Named LAN hosts; add by Wi-Fi discovery, LAN address + six-digit PIN, or pairing QR; edit, remove and switch; only the active connection's chats are shown | [protocol](docs/host-protocol.md) |
| Permissions | Android 17+: `ACCESS_LOCAL_NETWORK` with in-app rationale, banner, Settings recovery and gating of discovery, manual entry, QR and saved-host reconnects (a cold start with saved hosts but no permission lands on Connect with guidance); Android 13+: `NEARBY_WIFI_DEVICES` (`neverForLocation`) for discovery; no location permission; Android 10-16 needs no local-network permission | [first run and pairing](docs/install.md#first-run-and-pairing) |
| Chat list | Search titles and message text; capability-gated rename/pin/archive/delete; `Working` only while a live run is confirmed; offline cache and per-chat drafts | [docs/product-brief.md](docs/product-brief.md) |
| Chat list refresh (v1.6.1) | Pull down at the top of the online, non-search chat list (populated or empty) to sync with the host; the top-right Refresh arrow rotates while syncing and announces `Refreshing chats`; both paths share one in-flight refresh and pull-to-refresh has a 500 ms cooldown | [docs/product-brief.md](docs/product-brief.md) section 26 |
| Native chat | Green right-aligned user bubbles, unlabelled Markdown (headings, lists, quotes, GFM tables, fenced code with per-line numbers and copy, links), safe generic tool cards (v1.6), system cards and timestamps; a whole plan presented by a plan-mode tool (`exit_plan_mode`) renders as Markdown at its transcript position instead of a raw tool row; opens at the newest message; positional bottom pinning, `Jump to latest`, bare previous/next user-message arrows; from v1.6.1 work groups and assistant replies keep their true chronological order, with temporary replies hidden by default while a normally finished turn is folded | [product brief](docs/product-brief.md) sections 19-26, [theme](docs/theme.md) sections 7-14 |
| Work details | Maximal adjacent thinking/tool items grouped chronologically within a turn, interleaved with assistant replies and split by every user/steering message, plan, notice, agent update or turn/run boundary; a live activity title while running, `Completed` on earlier split groups and `Completed in <duration>` from real host timing only on the final split group; `Think` member row; Compact/Standard/Detailed/Verbose and collapse modes; v1.6.1 `Replies After Collapse` (Final answer only by default, or All replies) | [docs/product-brief.md](docs/product-brief.md) section 26 |
| Delivery ticks | Always-visible Sent/Read checks on every user bubble: Pi exact (prefill start to first output), DSH cloud approximation | [protocol](docs/host-protocol.md) section 10.5 |
| Composer | Floating input with no placeholder; `/` autocomplete for skills, commands and (v1.5.2) host commands such as `Goal`, `Plan`, `Feedback`, `Compact`, `Permission` and Pi `compact` when the host advertises it; a sent `/` line runs a host command first (with a dismissible output notice and draft-preserving errors) and falls through to a prompt when it is not a command; `Expand`/`Collapse` for drafts over five visual rows; gallery/camera/file attachments when advertised; model and per-model thinking pickers; drafts auto-save; v1.6.1 while working: empty draft shows Stop, ready non-empty draft shows Send, `Send while working` defaults to Queue (or Steer, persisted), and long-press opens a one-shot Queue/Steer/Stop menu on hosts advertising queue/steer; queued/steered prompts get a host-published user bubble and a confirmation notice; Stop discards pending follow-ups; legacy hosts without queue/steer keep Stop-replacing-Send with no menu; no voice | [docs/product-brief.md](docs/product-brief.md) sections 23-26 |
| Approvals and questions | Blocking FIFO sheets: confirm, choice (single/multi-select, typed custom answer, Skip where allowed), free text, editor and question batches; the DSH plan-review sheet renders its full plan as Markdown when the host marks the detail format (v1.5.2); DSH 0.4 approval-intent questions are fixed choices with no custom/Skip row; first answer wins; pending survives reconnect | [product brief](docs/product-brief.md) sections 22-25 |
| Agent updates | DSH 0.4 subagent and built-in Agent Teams records as collapsed expandable rows in the main chat (DSH 0.4 catalog names, native task messages and stop reasons; historical Agent Teams records remain readable); Pi keeps plain notice cards | [hosts/dsh/README.md](hosts/dsh/README.md) |
| Agent Teams (v1.6) | Read-only `Team` chip and bottom sheet for DSH 0.4 root chats: Team mode On/Off status, failure, members, counts and shared task board with owner, status, blockers, readiness, warnings, descriptions and write scopes; live replacement, reconnect snapshot and offline cache; no task edits or Team-mode toggle | [product brief](docs/product-brief.md) section 25, [protocol](docs/host-protocol.md) section 8.11 |
| Tool cards (v1.6) | Every unknown or new DSH 0.4 tool call still renders as a collapsed tool row with bounded brief, Arguments/Output previews and Show all, host truncation notice, image/file attachment metadata and ANSI/control sanitisation; plan Markdown and Team tooling keep their dedicated views | [product brief](docs/product-brief.md) section 25, [protocol](docs/host-protocol.md) section 8.4 |
| Local-file downloads | Host path or `file://` link asks first, then downloads through authenticated `GET /agentlan/v1/download` into Android Downloads (MediaStore), with progress, duplicate names, unicode/spaces and large files; explicit missing/invalid/offline/unsupported states | [security](docs/security.md), [protocol](docs/host-protocol.md) section 5.5 |
| Background alerts | One foreground service watching saved connections with alerts on and a saved PIN; channels for approvals/questions, finished runs and errors; private notifications with no PINs, cookies or transcripts; tapping opens the exact chat; viewing a chat clears that chat's notifications; Recents swipe or `Stop AgentLAN` stops everything | [security](docs/security.md) section 3.6 |
| Settings | Appearance (System/Light/Dark, text size Small/Normal/Large), Chat display (Work details, When to Collapse Work Details, v1.6.1 `Replies After Collapse`), Composer (v1.6.1 `Send while working`), Notifications, Local network, Nearby devices, Alerts, read-only Sandbox permissions, Background, Battery | [docs/product-brief.md](docs/product-brief.md) section 26 |
| Theme and icon | Dual-mode v1.1 palette with explicit Material 3 roles; v1.2-v1.5.1 mappings and the v1.5.2/v1.6/v1.6.1 control reuse in the theme doc (sections 7-14); the Theme controls live only in Settings > Appearance from v1.6.1 (removed from the server menu); dark-surface lazy-robot launcher icon with Android 13+ monochrome layer (light alternative kept, not wired) | [theme](docs/theme.md), [assets/icon/README.md](assets/icon/README.md) |
| Offline | Last opened chats readable from a private read-only cache; drafts persist; Send disabled offline; nothing auto-sent on reconnect | |

### Supported hosts

| Host | Runs as | Default port | Notes | README |
| --- | --- | --- | --- | --- |
| DSH helper (`@agentlan/dsh-host`) | DSH plugin loaded inside `dsh web` (tested DSH 0.4.0-rc.2; requires Node 24.22.3+); DSH keeps its web UI and shared sessions | **3083** | Full DSH set: rename/pin/archive, search, browse, model/thinking pickers, images/files, approvals/questions (plan review `detailFormat: "markdown"`), read-only sandbox policy, collapsed Agent Teams/subagent rows, delivery ticks, skill and host-command autocomplete (`Goal`/`Plan`/`Feedback`/`Compact`/`Permission`/custom in DSH web order, `/export` excluded, `/export` refused if typed) and `session.command`; read-only built-in Agent Teams state and safe new-tool output in v1.6; v1.6.1 queue/steer follow-ups (`queue`, `steer` capabilities), with Stop clearing DSH's pending inbox | [hosts/dsh/README.md](hosts/dsh/README.md) |
| Pi host (`@agentlan/host-pi`) | Node host owning live Pi sessions: one `pi --mode rpc` child per live session (Pi 1.4.0 tested), plus a loopback desktop page | **7691** | Rename/delete, search, browse, model/thinking pickers, images/files, extension-dialog approvals/questions, exact delivery ticks, command/skill autocomplete plus the `compact` built-in and `session.command` (`/compact` only, 120 s timeout); no pin/archive, sandbox policy, agent updates, custom typed question answers or other built-ins; v1.6.1 queue/steer follow-ups (`followUp`/`steer` streaming behavior), with Stop sending `clear_queue` before abort | [hosts/pi/README.md](hosts/pi/README.md) |
| Shared toolkit (`@agentlan/host-shared`) | Zero-dependency Node 22 ESM library used by both hosts | - | Protocol validation (including v1.6.1 `delivery` and `queued`/`delivery` result checks and queue/steer capability gates), PIN auth and cookies, private-LAN guard, mDNS, RFC 6455 WebSocket/HTTP server, uploads, downloads, workspace browser, interactions, catalog refresh | [hosts/shared/README.md](hosts/shared/README.md) |

Both hosts: mDNS `_agentlan._tcp` (TXT `version=1`, `harness`, `name`) on private LAN interfaces only; PIN in `~/.config/agentlan/<harness>/pin` (mode `0600`); private-LAN peers only; rate-limited PIN login with an `HttpOnly; SameSite=Strict` session cookie; upload limits and workspace boundaries; address and PIN printed on the host console at startup.

## Architecture

The phone talks only to the local hosts; each host shares the desktop sessions on the computer:

```mermaid
flowchart LR
    phone["AgentLAN Android app"]
    subgraph computer["Computer (private LAN)"]
        dsh["DSH helper :3083<br/>plugin inside dsh web"]
        pi["Pi host :7691"]
        shared["hosts/shared<br/>protocol, auth, mDNS, WebSocket"]
        dshweb["DSH web UI<br/>shares live sessions"]
        piengine["pi --mode rpc<br/>one child per live session"]
        piweb["Pi desktop page<br/>loopback only"]
    end
    phone -->|"HTTP/1.1 + WebSocket, PIN login"| dsh
    phone -->|"HTTP/1.1 + WebSocket, PIN login"| pi
    dsh --> shared
    pi --> shared
    dsh <-->|"Cordis services"| dshweb
    pi <-->|"JSONL over stdio"| piengine
    pi ---|"serves (loopback)"| piweb
    dsh -.->|"mDNS _agentlan._tcp"| phone
    pi -.->|"mDNS _agentlan._tcp"| phone
```

Connection and pairing flow used by Quick start:

```mermaid
flowchart TD
    A["Open AgentLAN"] --> B{"Saved connection?"}
    B -->|"Yes"| C["Chat list of the last-used connection"]
    B -->|"No"| D["Connect screen"]
    D --> E{"Grant permissions if asked"}
    E --> F{"Add a host"}
    F -->|"Wi-Fi discovery"| G["Pick a host found on this network"]
    F -->|"Address + PIN"| H["Enter LAN address, port and six-digit PIN"]
    F -->|"Pairing QR"| I["Scan or pick the host QR image"]
    G --> J["Fetch /agentlan/v1/info, detect DSH or Pi"]
    H --> J
    I --> J
    J --> K["Save connection and open the chat list"]
    K --> L["New chat: choose a workspace, send a prompt"]
    C --> L
```

## Not for / limitations

| Limit / non-goal | Detail |
| --- | --- |
| No cloud, accounts, telemetry, remote access, relay or tunnel | Hosts and clients are local-network only; public and overlay/CGNAT addresses are rejected before any request |
| No TLS in v1 | Plain HTTP/1.1 and WebSocket; use on a trusted LAN only ([Security](docs/security.md)) |
| No DSH web view in the app | Native chat client, not a browser shell; DSH desktop features (plugins, fleet, terminal, trajectory/context tabs, background job screens, downloads) stay on the desktop |
| Voice, follow-up scope and queue management | No voice input or voice chat. Queue/steer follow-ups (v1.6.1) appear only on hosts advertising `queue`/`steer`, cover text or attachment prompts only (never edits, retries or host-command lines), and are discarded together by Stop. There is no pending-follow-up list, reorder or cancel-one control. The DSH helper clears DSH's pending inbox on Stop so AgentLAN leaves the session idle; DSH Web's own Stop keeps its inbox. Legacy hosts without the capabilities keep Stop-before-Send. |
| No language model on the phone | The phone chats only with harnesses running on the computer |
| Android only | No iOS client; no merging of several connections into one chat list in v1 |
| Standalone Pi terminal sessions | Not live-followed; only sessions owned by the AgentLAN Pi host are followed (a terminal session appears once persisted, and the host resumes it) |
| Capability limits | Pi has no pin/archive; the DSH helper has no permanent deletion (use archive); neither advertises edit/retry; features appear only where the host advertises the capability |
| Work-details limits (v1.6.1) | Groups are maximal adjacent thinking/tool runs split at every non-work item and turn/run boundary, not DSH's step/process tree; DSH's whole-Turn control, per-group category summaries, separate completed-duration row, per-step counts and arbitrary activity lines are not reproduced. Within a turn only the final split group shows `Completed in <duration>`; earlier groups show `Completed`; turns with unknown timing show no duration. The syntax lexer is small, unknown languages stay uncoloured, inline code is not highlighted. |
| Replies After Collapse limits (v1.6.1) | Default `Final answer only` hides only temporary replies with an owner group, and only for normally finished exchanges with no interleaved user input at the existing collapse timing: `On completion` or `On next message` (the latest exchange stays open). Stopped, failed and steered exchanges, Verbose mode, and exchanges without a Work details group keep all replies visible. Hidden replies stay at their chronological position and are revealed by expanding the adjacent Work details group; they are not group members. This is AgentLAN's mapping of DSH's folded replies; DSH Web defaults to All replies and has a whole-Turn control. |
| Read-only sandbox (v1.3+) | The app shows the host's current policy; there is no edit control and no setter command; DSH's vocabulary covers file effects only (no network field); Pi shows `Not supported by this host` |
| Agent updates follow the host | DSH 0.4 folds built-in Agent Teams and subagent records from the main session's durable log into the Team sheet and inline update rows; legacy third-party Agent Teams records remain readable; Pi shows plain notice cards |
| Built-in Agent Teams is read-only | The Team chip/sheet is shown only for DSH 0.4 root Sessions when the host advertises `agentTeams` and has state. The phone cannot claim, edit or delete tasks or toggle Team mode; member activity is omitted unless reported by DSH. Workspaces that share a main directory collapse to the same workspace in the host protocol. |
| DSH 0.4 support window | The v1.6 helper requires DSH 0.4.0-rc.2 (`engines.dsh >=0.4.0-rc.2 <0.5.0`) and Node `^24.22.3 || >=26.13.1`; the DSH 0.2.x host API is no longer supported. DSH 0.4 upgraded workspace/session storage to v3/v4; do not roll back DSH without pre-0.4 backups. |
| New DSH 0.4 tools | Terminal/terminal-panel, goal, schedule, document, present, worktree, exec-host, plugin manager/market, LSP, PTC nested calls, IM, browser-use and computer-use tools have generic rows only in this update; no dedicated phone UI, attachment preview/download or auto-action. `todo_write` is currently not exposed by the DSH 0.4 runtime despite configuration. |
| Automated goal/schedule turns | DSH 0.4 goal and schedule wake-up `user/message` records are not part of the AgentLAN agent-update mapping yet, so their assistant turns can appear without a visible automated prompt. This is a recorded limitation; dedicated goal/schedule surfaces are future candidates. |
| DSH launch reliability partly external | The port-8080 orphaned local-ai router cause is fixed in the external `swift_inference.py` (installed at `~/.config/local-ai/swift_inference.py`); the helper adds installer validation/rollback and `dsh-launch-diag.mjs`; manual `ss -ltnp 'sport = :8080'` and `fuser -k 8080/tcp` remain the fallback for an incompatible owner and before deployment; in a sandbox with `~/.dsh` read-only, `dsh --dump-config` cannot run against the live profile |
| Host-command autocomplete and `session.command` (v1.5.2) | With `autocomplete` and `hostCommands` the menu first lists the host commands (DSH web order `Goal`/`Plan`/`Feedback`/`Compact`/`Permission` plus custom catalog rows, built-in `/export` excluded; Pi's `compact` built-in only, `/plan` stays the installed extension command), then the v1.5.1 skills/commands; the host's order is kept without extra sorting, no section headers, no tool-name completion or `@` references, and hosts without the capabilities keep the v1.5.1 menu/request/send path. `/permission <preset>` applies directly on Send (no extra phone confirmation); command output is a dismissible notice, not a transcript row; matched errors keep the draft and attachments; protocol errors never fall back to a prompt; no plan-mode chip |
| Plan Markdown (v1.5.2) | A whole `exit_plan_mode` plan (`tool.input.plan` string starting with a `#` heading) renders as Markdown at its transcript position and leaves Work details; partial/raw/heading-less payloads keep the ordinary tool row, and plans are never inferred from output or prose; the DSH plan-review sheet renders `detailFormat: "markdown"` detail as Markdown (absent/unknown format stays plain text); no new colour tokens |
| Composer expansion (v1.5.1) | `Expand` appears after more than five visual rows and caps the input at 75% of the remaining input-area height, never below the compact five-row height (in a short window or with the keyboard open it stays compact and scrolls internally); the expanded state is saved per chat |
| DSH live-follow nuance (v1.5.1) | In-flight streaming thinking/answer rows are kept when a chat is opened or re-entered while a step streams, and later chunks keep updating the same rows; a DSH helper that starts or reloads after an attempt's stream began cannot recover that attempt's pre-start text, so that step appears when it settles durably and later steps stream live |
| Pairing pages | The DSH page shows the URI and QR fields but no QR bitmap; the Pi page renders an inline SVG QR (drops the optional `name` if the URI would be too long) |
| Unknown harnesses | Shown as "not supported yet"; the host still serves discovery, `/info` and `hello` |
| Jump to latest and keyboard (v1.4) | The half-viewport threshold uses a 56 dp estimate for uncomposed rows (approximate in that edge); the floating arrow can overlap the newest row; keyboard lift relies on the platform reporting `WindowInsets.ime`, and only Gboard was exercised |
| Floating user-message arrows (v1.5) | The bare glyphs overlay the right edge and can cover a small part of a row's trailing content; taps use their 48 dp targets; TalkBack voice output was not directly testable in QA |
| Whole-app text size (v1.4) | Presets multiply Material typography (1.0, 1.15, 1.30) plus text-adjacent chat glyphs and Markdown widths; dp geometry, non-chat icons, 48 dp targets and the platform font scale are unchanged; wide tables scroll at Large; Small is the default and omits `textSize` |
| Local-file downloads (v1.5) | Host-wide regular files (the chosen behaviour); the PIN and session cookie are the confidentiality gate; saved to Android Downloads through MediaStore; `HEAD` and Range are not in v1; no artificial size cap |
| Upstream DSH new-chat stall (v1.5) | With an isolated or freshly restarted DSH while the app auto-reconnects, the first `sessions.create` can block DSH's Node main thread; the app's 18 s `busy` bound covers responsive stalls only and its 20 s timeout then shows "The host did not answer in 20s." Restart DSH, stop the app or wait for reconnecting before an isolated DSH and the first new chat; remove stale `storages/.*.tmp` and an empty half-created session directory only if the chat never appears ([docs/testing.md](docs/testing.md) section 5.8). The live DSH helper did not include the timeout change at QA time. |
| No Play Store release | Install the signed release APK from the GitHub release, or build and install the debug APK from this repository |
| Documented token exceptions | Light Muted `#80868B` is 3.68:1 on white and is used only for code line numbers/comments; light `outline` is a non-text boundary. The v1.1-v1.5.1 palette applies to the Android app (v1.5.2 and v1.6 add no tokens); host web pairing and desktop pages keep their existing styling. The launcher icon keeps its documented `#57c896` / `#0b1a14` colours. |

## Security

- **Local only:** every host enforces a private-LAN peer guard on HTTP requests and WebSocket upgrades; the app applies the same policy before any request; public and CGNAT/overlay addresses are rejected.
- **Login:** six-digit PIN in a mode-`0600` file, compared in constant time, exchanged for an opaque `HttpOnly; SameSite=Strict` session cookie. Per-IP login lockout defaults to 5 failures in 60 s then a 30 s lock; general HTTP limit 300 per 60 s.
- **Phone:** PINs are sealed with an Android Keystore AES-GCM key, app backup is disabled, the session cookie lives in memory only, and secrets stay out of logs and notifications.
- **Permissions:** Android 17+ `ACCESS_LOCAL_NETWORK` is requested through the first-run rationale, banner and Settings > Local network; Android 13+ discovery uses `NEARBY_WIFI_DEVICES` with `android:usesPermissionFlags="neverForLocation"` and `CHANGE_WIFI_MULTICAST_STATE`; no location permission is requested or used. Discovered hosts still pass the LAN address policy and `/info` confirmation; manual entry and QR never need the nearby permission.
- **Background stop:** the ongoing `AgentLAN alerts` notification has a `Stop AgentLAN` action (a service command, not a broadcast payload) doing the same complete stop as Settings > Background; swiping from Recents also stops; Back/Home do not. Stop withdraws all AgentLAN notifications via the persistent ledger, cancels watchers and reconnects, and leaves persisted data intact ([docs/security.md](docs/security.md) section 3.6).
- **Authenticated-only data:** the read-only sandbox policy (including the workspace root) and agent update rows travel only over the authenticated WebSocket; the unauthenticated `/info` response carries only the capability flags.
- **Uploads:** authenticated, limited (default 4 files, 25 MiB each), stored mode `0600`, never served back over HTTP, kept inside allowed workspace roots; workspace browsing checks symlinks and roots.
- **Pairing pages and Pi desktop page:** loopback only; they never show the PIN to LAN peers. The PIN and pairing QR are secrets.
- **Limits:** no TLS in v1; the six-digit PIN and per-IP lockout are not internet-grade authentication; one PIN grants full access to that host's sessions; uploads are not malware-scanned. Use AgentLAN only on a network and computer you trust, and do not expose a host port to the internet or set up a tunnel.

Complete threat model, controls and residual risks: [docs/security.md](docs/security.md).

## Screenshots

Sanitised fixture captures from the v1.6.1 verification run (no real account, transcript or PIN); more in [docs/verification/README.md](docs/verification/README.md).

| Composer while working | Replies After Collapse |
| --- | --- |
| ![A running fixture chat with a ready draft and the long-press Queue, Steer and Stop menu open above the composer](docs/verification/screenshots/v1.6.1-menu-draft.png) | ![A completed fixture chat with final answers visible and temporary replies hidden under collapsed chronological work groups](docs/verification/screenshots/v1.6.1-completed-default.png) |

*Left: the v1.6.1 long-press menu with Queue, Steer and Stop over a running transcript whose work groups and temporary reply stay in chronological order. Right: the default Final answer only setting after completion, with earlier split groups showing `Completed` and the final group showing `Completed in 1 second`.*

Retained v1.6.0 captures:

| Read-only Agent Teams | Safe generic tool rows |
| --- | --- |
| ![The read-only Agent Teams sheet over a fixture chat showing Team mode On, members, task counts and the shared task board with owner, status, blockers and warnings](docs/verification/screenshots/v1.6-team-sheet3.png) | ![Expanded generic tool rows in a fixture chat showing terminal arguments and sanitised output, an image attachment row and error/unknown tool rows](docs/verification/screenshots/v1.6-tool-terminal.png) |

*Left: the read-only Team chip and sheet from DSH 0.4 built-in Agent Teams on a root fixture chat, with no edit or toggle controls. Right: generic tool rows for a terminal call (ANSI/CRLF sanitised output) alongside `read_image`, `run_code`, `bash` error and unknown-tool rows.*

## Quick start

### Reproduction environment

| Component | Requirement |
| --- | --- |
| Operating system | POSIX-like (Linux/macOS); host suites verified with Node.js 22.22.2 on Linux; DSH 0.4 requires Node `^24.22.3 || >=26.13.1`; the PIN file uses POSIX modes |
| Hosts runtime | Node.js 22+ for the shared toolkit and Pi host (tested 22.22.2); Node.js 24.22.3+ for the DSH 0.4 host; no `npm install` is needed for the hosts |
| DSH host | Installed DSH with the `web` profile (tested 0.4.0-rc.2) plus the AgentLAN helper; DSH 0.4 requires Node `^24.22.3 || >=26.13.1`; a model provider is needed only for real conversations |
| Pi host | `pi` on `PATH` (tested 1.4.0, or `--pi-bin`) and a model configured in Pi for real conversations; the host starts without loading a model |
| Android build | JDK 17, Android SDK platform 37, build-tools 36.0.0; Gradle 9.6.0 via the included wrapper (first build needs network); Android 10+ (API 29+) phone or emulator |
| Network | Phone and computer on the same private LAN/Wi-Fi; mDNS needs multicast, but address + PIN and QR work without it |
| Test data | Fixtures, mocks and stub harness processes; no local model or live harness in the automated tests |

### Install and run

```sh
# All commands run from the repository root.

# 1. Shared host toolkit tests (no install step)
(cd hosts/shared && node --test)

# 2. Install the DSH helper into the DSH web profile
bash hosts/dsh/scripts/install-into-profile.sh
# then start or reload dsh web; the helper listens on port 3083

# 3. Start the Pi host
node hosts/pi/src/cli.js        # port 7691, prints its address and PIN

# 4. Build and install the Android app
source scripts/env.sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Expected output: the shared suite reports all tests passing; the DSH helper listens on port 3083 and prints its LAN address and PIN; the Pi host prints its address, PIN and pairing info on port 7691; the debug APK installs as AgentLAN (`dev.agentlan.mobile`).

### Host details

| | DSH helper | Pi host |
| --- | --- | --- |
| Start | `dsh web` (or `dsh --profile web`); `install-into-profile.sh` selects the helper as a DSH bundle, controlled by the DSH Plugins switch | `node hosts/pi/src/cli.js`; or the desktop launcher (`bash hosts/pi/launcher/install.sh`) |
| Default port | 3083 | 7691 |
| Pairing page | `http://127.0.0.1:3083/pair` (loopback only); shows PIN, `agentlan://pair?...` URI and QR fields, no QR bitmap | `http://127.0.0.1:7691/` (loopback only; also `/pairing`, `/index.html`); renders an inline SVG QR |
| PIN | `~/.config/agentlan/dsh/pin` (mode `0600`) | `~/.config/agentlan/pi/pin` (mode `0600`) |
| Config | Plugin bundle defaults (`port`, `bind`, `name`, `pinFile`, `dataDir`, `roots`, `pairingPage`, `printPairing`, `mdns`, `logLevel`, `httpRateLimit`, `upload`, `allowLoopback`); `AGENTLAN_DSH_*` environment overrides | Flags `--port`, `--host`, `--name`, `--pin-file`, `--session-dir`, `--root`, `--pi-bin`, `--runtime-dir`, `--idle-ms`, `--no-mdns`, `--no-banner`, `--log-level`; `AGENTLAN_PI_*` environment equivalents; sessions in `~/.pi/agent/sessions`; allowed roots default to home |
| Launch diagnostic | `node hosts/dsh/scripts/dsh-launch-diag.mjs` (separates profile/helper faults from external launch failures such as port 8080; see [If DSH does not start](docs/install.md#if-dsh-does-not-start) and [DSH launch preflight and recovery](hosts/dsh/README.md#dsh-launch-preflight-and-recovery)) | `node hosts/shared/scripts/mdns-diag.mjs --probe` for discovery |
| After updating host code | `bash hosts/dsh/scripts/install-into-profile.sh` (validates the profile and links both packages; it never restarts DSH); restart `dsh web` once only if the helper does not return (a restart ends active sessions) | `hosts/pi/scripts/stop.sh` then `hosts/pi/scripts/serve.sh` (or relaunch the launcher) |

### Pair the phone

1. Put the phone on the same Wi-Fi and open AgentLAN. With no saved connections the connect screen opens; otherwise the last-used chat list.
2. Android 17+: allow local network access in the first-run rationale (or Settings > Local network). Android 13+: allow nearby devices for discovery; `Not now` leaves manual entry and QR available. Android 10-12: discovery starts automatically.
3. Add the host: **Wi-Fi discovery** (`Found on this network` -> pick -> PIN sheet prefilled with host and port), **address and PIN** (port `3083` or `7691`), or **pairing QR** (the Pi page QR, or the `agentlan://pair?...` URI shown on the DSH pairing page).
4. New chat: choose a workspace (known workspaces or computer folders inside the host's allowed roots), then send a prompt.

The phone seals PINs with an Android Keystore key; the session cookie is kept in memory only and re-obtained from the saved PIN after a host restart or expiry. Full paths, config snippets and troubleshooting: [docs/install.md](docs/install.md), including [first run and pairing](docs/install.md#first-run-and-pairing) and [the refused-connection troubleshooting](docs/install.md#the-host-refused-the-connection-on-the-phone). If the phone says "The host refused the connection", nothing is listening at the saved address and port: start or repair the host and tap `Retry`. The old dsh-mobile and pi-mobile host servers are separate services and do not serve AgentLAN.

### Launcher (Pi host)

```sh
bash hosts/pi/launcher/install.sh            # install "AgentLAN Pi"
bash hosts/pi/launcher/install.sh status     # show installed paths
bash hosts/pi/launcher/install.sh uninstall  # remove menu + desktop entries
```

Writes `$XDG_DATA_HOME/applications/agentlan-pi.desktop` and links `~/Desktop/AgentLAN Pi.desktop`; it uses this checkout's absolute path, so rerun after moving the repository. Launching **AgentLAN Pi** starts the host through `serve.sh`, prints the page URL and pairing info, opens the loopback page and stops the host on Ctrl+C, window close or SIGTERM; a second launch reuses the running host. Runtime state is in `~/.config/agentlan/pi/run` (`host.json` and logs mode `0600`, never the PIN). The DSH helper has no launcher; DSH loads it. Full launcher reference: [docs/install.md](docs/install.md) and [hosts/pi/README.md](hosts/pi/README.md).

### Uninstall

| Component | Command / action |
| --- | --- |
| Android app | `adb uninstall dev.agentlan.mobile` (removes sealed PINs, cached transcripts and drafts) |
| Pi launcher | `bash hosts/pi/launcher/install.sh uninstall`, stop the host, delete the `hosts/pi` directory; remove `~/.config/agentlan/pi/` for PIN, runtime state and host data; Pi's own session files stay |
| DSH helper | Remove the `agentlan-dsh-host` row and marker from `~/.dsh/profiles/web/cordis.patch.yml`, run `pnpm remove -w @agentlan/dsh-host @agentlan/host-shared`, remove `~/.dsh/local-plugins/agentlan-dsh-host`; optionally delete `~/.config/agentlan/dsh/`; restart or reload DSH |
| Shared toolkit | Delete the checkout; it installs nothing on the system |

Full procedures: [docs/install.md](docs/install.md).

## Releases

| Release | Assets | Summary |
| --- | --- | --- |
| [v1.6.1](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.6.1) (current) | `AgentLAN-v1.6.1.apk`, `AgentLAN-v1.6.1.apk.sha256` | Send/Stop composer matrix, Send while working and long-press Queue/Steer/Stop menu, queue/steer follow-ups, chat-list pull-to-refresh and syncing arrow, server-menu Theme removal, chronological Work details and Replies After Collapse; versionCode 11 |
| [v1.6.0](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.6.0) | `AgentLAN-v1.6.0.apk`, `AgentLAN-v1.6.0.apk.sha256` | DSH 0.4.0-rc.2 and Node 24 helper, read-only built-in Agent Teams, safe generic tool cards, protocol `agentTeams`/`TeamState`/`team`; versionCode 10 |
| [v1.5.2](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.5.2) | `AgentLAN-v1.5.2.apk`, `AgentLAN-v1.5.2.apk.sha256` | Host-command `/` autocomplete and `session.command` routing, whole-plan Markdown rendering and plan-review Markdown sheet, DSH bundle-managed helper install; versionCode 9 |
| [v1.5.1](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.5.1) | `AgentLAN-v1.5.1.apk`, `AgentLAN-v1.5.1.apk.sha256` | `/` skills and commands autocomplete, per-line code-block numbers, composer placeholder removal and long-input expansion, re-entry work-details fix; versionCode 8 |
| [v1.5](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.5) | `AgentLAN-v1.5.apk`, `AgentLAN-v1.5.apk.sha256` | Android 17 local-network access, local-file downloads, typed question answers, new-chat defaults, Working state, viewed-chat notifications, green user bubbles, ticks, arrows and Agent Teams work; versionCode 7 |
| [v1.4](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.4) | `AgentLAN-v1.4.apk` + `.sha256` | Whole-app text sizes, positional scroll and half-screen Jump to latest, keyboard lift, DSH launch reliability |
| [v1.3](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.3), [v1.2](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.2), [v1.1](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.1), [v1.0](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.0) | `AgentLAN-v1.3.apk` and earlier artifacts | Earlier releases and artifacts remain available and unchanged |

[v1.6.1 release notes](RELEASE-NOTES.md) list the assets, APK SHA-256 `1f238410d1491ac322998b2f54b247f2d2bfcfc78d9b173d5fbebe0797b245d3`, release certificate SHA-256 `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`, what changed and notes. v1.6.1 is signed with the same release key as v1.6.0-v1.0, so it installs as a normal update and keeps saved connections, PINs, drafts, cache and settings; verify with `sha256sum -c AgentLAN-v1.6.1.apk.sha256`. The signed v1.6.1 APK was built from clean exports and was byte-identical across three independent clean builds, including the final release tree; no v1.6.0-release to v1.6.1-release in-place update was run, and QA's device checks used the debug build. The debug APK built above is the artifact exercised by the device suites; the release APK is signed from the same source (see [Release build](docs/install.md#release-build)). There is no Play Store release.

The [v1.6.0 release notes](https://github.com/ThomasTZh/AgentLAN/releases/tag/v1.6.0) list its assets, APK SHA-256 `1b88fc1f674053f3ec6f325897f4c74cdfcf43f3cfb1eba9572c7a8bc6bd6d43` and notes. v1.6.0 is signed with the same key as v1.5.2-v1.0, so it installs as an update and keeps saved connections, PINs, drafts, cache and settings. The official v1.5.2 release to v1.6.0 release in-place update was checked on the ASUS Android 15 testing phone (original `firstInstallTime`, saved connection with sealed PIN and Dark theme preserved; the new Team chip and sheet rendered for the fixture chat).

## Layout

| Component | Path | Contents | Class |
| --- | --- | --- | --- |
| Android app | `app/` | Kotlin/Jetpack Compose client `dev.agentlan.mobile`: protocol client, connections, chat, alerts, settings, UI and tests | Original |
| Shared host toolkit | `hosts/shared/` | `@agentlan/host-shared`: protocol validation, models, auth, LAN guard, mDNS, WebSocket server, host server, uploads, downloads, workspaces, interactions | Original |
| DSH host | `hosts/dsh/` | `@agentlan/dsh-host`: DSH plugin helper, pairing page, install script with profile validation/rollback, launch diagnostic, fixtures and tests | Original |
| Pi host | `hosts/pi/` | `@agentlan/host-pi`: Pi RPC host, loopback desktop web client, QR encoder, launcher scripts, tests and fixtures | Original |
| Documentation | `docs/`, `README.md`, `RELEASE-NOTES.md`, `THIRD_PARTY.md`, `LICENSE` | Product brief, v1.1 interaction specification, theme tokens, host protocol, install, adding-harness, security, testing and release-notes guides, attribution and licence | Original |
| Launcher icon assets | `assets/icon/` | Original monochrome lazy-robot artwork in dark-surface and light-surface variants, adaptive layer masters and density exports, previews, provenance | Original |
| Verification | `tests/conformance/`, `tools/` | Host conformance suite, protocol client and fake harness fixtures | Original |
| Build helpers | `scripts/`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `app/build.gradle.kts` | `scripts/env.sh` and the Gradle root/module build configuration | Original |
| Gradle wrapper | `gradlew`, `gradlew.bat`, `gradle/wrapper/` | Gradle 9.6.0 wrapper for reproducible builds | Third-party (Apache-2.0; [THIRD_PARTY.md](THIRD_PARTY.md)) |

Gradle's root is the repository root and the app module is `:app`. Each component directory also has its own README, linked from the [Documentation](#documentation) table.

Third-party attribution, licences and provenance are in [THIRD_PARTY.md](THIRD_PARTY.md).

## Results

**v1.6.1 release verification record (full record in [docs/testing.md](docs/testing.md) section 5.13):**

| Check | Outcome |
| --- | --- |
| Host suites under Node 24.22.3 | **Passed:** shared 137, DSH 181 (including the isolated real DSH 0.4 boot/capability check asserting `queue`/`steer`), Pi 104, conformance 32. Protocol counts: 8 errors, 18 commands, 27 capability keys (last `queue`, `steer`), 10 event types; no new command, error or event. |
| All Node tests | **Passed:** root 454/454 with the real-DSH opt-in enabled, 0 failures, 0 skipped. |
| Android JVM tests and lint | **Passed:** 833 tests in 69 classes, 0 failures, 0 errors, 0 skipped; lint 0 errors (26 warnings, 2 hints). |
| APK builds | **Passed:** debug APK 42,020,069 bytes, SHA-256 `4c6f900ae864db375083a8f3d7dae9749ba7215fcd14ffee9b219458ccf473c4`; final androidTest APK 3,859,022 bytes, SHA-256 `f1abca7f52ce6b631773e2284ea92fd62db24a02f75ba5ca89faadcb34609b16`; version 1.6.1/versionCode 11. The debug APK did not change during the final test-only fixes. |
| Signed v1.6.1 release APK | **Passed:** 33,035,990 bytes, SHA-256 `1f238410d1491ac322998b2f54b247f2d2bfcfc78d9b173d5fbebe0797b245d3`, byte-identical across three independent clean builds; APK Signature Scheme v2 with release certificate `ff761f60...ee63`; `zipalign`, badging (1.6.1/versionCode 11, package `dev.agentlan.mobile`, minSdk 29, targetSdk 37) and `NO_SUPPORTED_VCS_FOUND` checks passed. |
| Instrumented Compose UI on ASUS Android 15 phone | **Passed:** `OK (321 tests)` in 34 classes, 0 failures, Time 285.206 s, on the final androidTest APK. Four device-only test assumptions were corrected in androidTest code (per-id `Think` assertion, unmerged `refresh-icon` tag, no cross-window popup bounds comparison, no outside-tap injection into the popup window); no product code changed. |
| Device manual QA | **Passed on fixtures:** idle/running Send/Stop matrix, persisted `Send while working`, one-shot long-press Queue/Steer/Stop menu and dismissal, queue/steer delivery and notices, busy error keeping the draft, Stop discarding pending follow-ups; pull-to-refresh single flight, arrow `Refreshing chats`/`Refresh chats` descriptions and search exclusion; server-menu Theme row removed while Settings > Appearance theme rows remain; chronological Work details, `Replies After Collapse` modes and eligibility, reveal via the owning group, stopped/failed/steered turns, plan/agent-update rows, history/offline/reconnect; settings and Verbose behaviour. |
| v1.6.1 public screenshots | **Published:** 6 sanitised v1.6.1 app captures in [docs/verification/](docs/verification/README.md), alongside the retained 15 v1.6.0 app captures and 3 v1.0 icon checks (24 PNGs); no PIN, LAN endpoint, local path or heads-up banner. |

**v1.6.1 verification limits:** QA ran only on the ASUS Android 15 phone (Android 17 was not re-run). Feature checks were fixture-driven (current-source DSH host over the fake `DshServices` seam) with synthetic chats and timings; no live DSH/Pi host was reloaded, restarted or prompted and no model was loaded. The live DSH Web profile still runs the v1.6.0 helper; v1.6.1 was not activated there. The legacy host without queue/steer fallback is covered by JVM/Compose tests, not a separate legacy device run. The long-press menu's custom accessibility actions and the refresh arrow's rotation are covered by Compose tests; device dumps expose the button/menu descriptions, enabled states and the syncing indication but not Compose custom actions or rotation. The release APK was verified by three clean builds, signature, `zipalign`, badging and checksum; no v1.6.0 to v1.6.1 release-key update check was run, and no live profile activation or model load was performed. The ASUS phone was uninstalled and installed fresh for the v1.6.1 debug/test build because the v1.6.0 release signing key differs, so debug app data was not preserved. Raw QA evidence is local under `.local/dsh-0.4/qa-v161/`; six sanitised screenshots are published. Full limits are in [docs/testing.md](docs/testing.md) section 5.13.

**v1.6.0 DSH 0.4 release (full record in [docs/testing.md](docs/testing.md) section 5.12):**

| Check | Outcome |
| --- | --- |
| Host suites under Node 24.22.3 | **Passed:** shared 134, DSH 179 (including isolated real DSH 0.4.0-rc.2 boot/capability checks), Pi 100, conformance 29 |
| All Node tests | **Passed:** 442/442 with the real-DSH opt-in enabled; task-8 Node 24 upload-auth test fix was test-side only and also passes under Node 22 |
| Android JVM tests | **Passed:** 792 tests in 67 classes, 0 failures; lint 0 errors (26 warnings, 2 hints) |
| APK builds | **Passed:** debug APK 41,905,377 bytes, SHA-256 `d3ca7cdd76f6fe7edbc7fcd1fb7ef5c8e77ff39dbc93ebe1fbf9bc3127b8a6fa`; androidTest APK 3,897,610 bytes, SHA-256 `f24f8dab9da1516ffc48f3252cde00edde9c7aeecdfc97bc397e222d43a46b7a`; version 1.6.0/10 |
| Instrumented Compose UI on ASUS Android 15 phone | **Passed:** `OK (296 tests)`, 0 failures, Time 260.995 s; a stale `pending` vs `Pending` test expectation was corrected and the test APK rebuilt |
| Device manual QA | **Passed on fixtures:** read-only Team chip/sheet with live, warning, offline and reconnect states; whole-plan and plan-review Markdown; host-command autocomplete/sending; search, workspace and new-chat flows; generic tool rows with attachments, truncation, ANSI sanitisation and unknown tools |
| DSH 0.4 tool audit | **Complete:** all 37 packages and 84 unique model-facing tool names covered in [docs/dsh-0.4-tools.md](docs/dsh-0.4-tools.md) |
| Signed v1.6.0 release APK | **Passed:** 32,954,070 bytes, SHA-256 `1b88fc1f674053f3ec6f325897f4c74cdfcf43f3cfb1eba9572c7a8bc6bd6d43`, byte-identical across two clean builds; APK Signature Scheme v2 with release certificate `ff761f60...ee63`, `zipalign`, badging (1.6.0/10, package `dev.agentlan.mobile`, minSdk 29, targetSdk 37) and `NO_SUPPORTED_VCS_FOUND` checks passed |
| v1.5.2-release → v1.6.0-release update (ASUS phone) | **Passed:** official `AgentLAN-v1.5.2.apk` installed fresh after removing the QA debug/test packages, a fixture connection saved and Theme changed to Dark; `adb install -r AgentLAN-v1.6.0.apk` succeeded with the original `firstInstallTime`, version 1.6.0/10, pulled `base.apk` SHA-256 identical to the release asset and the same release certificate; the saved connection connected with its sealed PIN without re-entry, Dark theme persisted, and the fixture `Release checklist` chat rendered the Team chip/sheet and whole-plan Markdown |
| Public screenshots | **Published:** 15 sanitised v1.6.0 QA app captures plus the 3 retained v1.0 icon checks in [docs/verification/](docs/verification/README.md); no PIN, real host label or endpoint, local path or heads-up banner |
| Live profile activation (after QA) | **Passed:** the real installer linked the helper into the DSH 0.4 web profile with backups and real pnpm, without restarting DSH Web; `http://127.0.0.1:3083/agentlan/v1/info` returned 200 with 25 capabilities including `agentTeams`, `modelPicker`, `thinkingPicker` and `search`; the DSH Web listener remained up |

**v1.6.0 verification limits:** Android 15 testing phone only (Android 17 not re-run); feature checks were fixture-driven, QA did not reload or prompt a live DSH/Pi host and no model was loaded; QA's read-only pnpm store blocked its installer run (the lead's post-QA live activation used the real installer and succeeded); the debug signing key differed from the earlier v1.5.2 debug install so QA installed fresh and did not preserve debug app data, while the release-key update path was verified separately over the official v1.5.2 release. Read-only Agent Teams has no task edits or toggle; new DSH 0.4 tools outside the first-class scope are generic rows or future candidates; details in [docs/testing.md](docs/testing.md) section 5.12 and [RELEASE-NOTES.md](RELEASE-NOTES.md).

Previous release **v1.5.2** verification record (clean release tree and ASUS Android 15 testing phone; full commands and evidence in [docs/testing.md](docs/testing.md) section 5.11 and [docs/verification/README.md](docs/verification/README.md)):

| Check | Outcome |
| --- | --- |
| Host suites (`cd hosts/shared && node --test`, then `hosts/dsh`, `hosts/pi`) | **Passed:** 130, 159 and 100 tests; fake DSH services and a stub Pi child, no live harness or model |
| Conformance (`node --test tests/conformance/*.test.mjs`) | **Passed:** 27 tests against the real hosts over HTTP/WebSocket |
| All Node tests (`node --test`) | **Passed:** 416 tests, 0 failures |
| Android JVM tests (`./gradlew :app:testDebugUnitTest`) | **Passed:** 765 tests in 65 classes, 0 failures, 0 errors, 0 skipped |
| Android lint (`./gradlew :app:lintDebug`) | **Passed:** 0 errors, 26 warnings, 2 hints |
| APK builds (`./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`) | **Passed:** debug APK 41,757,925 bytes (SHA-256 `decc1871a78e5b95a0443658bbfcbbbc1272eaac32fa631be586c2c1dc163b51`), instrumented test APK 3,236,652 bytes (SHA-256 `481db3917da82343faf97d98caedfed0e360c2592dbf5eaf1079fac8dccea875`); both identical in the device QA and clean release-tree builds; package `dev.agentlan.mobile`, label AgentLAN, versionName 1.5.2, versionCode 9, minSdk 29, targetSdk 37, compileSdk 37 |
| Instrumented Compose UI (Android 15 phone) | **Passed:** `OK (281 tests)`, 30 classes, 0 failures, Time 251.889 s; the connected XML also reports 281 tests, 0 failures, 0 errors, 0 skipped (Gradle exit 1 is the documented wireless-serial `:` caveat) |
| Signed v1.5.2 release APK | **Passed:** 32,855,766 bytes, SHA-256 `ce32c55b7ddbcf40d3993b89ffdd4610470cbf7ab4583918b527a3d09eb4bef7`, byte-identical across clean builds; APK Signature Scheme v2 and `zipalign` checks passed, versionCode 9, versionName 1.5.2, package `dev.agentlan.mobile` |
| v1.5.1-release → v1.5.2-release update (ASUS phone) | **Passed:** official `AgentLAN-v1.5.1.apk` installed fresh, a fixture connection saved and Theme changed to Dark, then `adb install -r AgentLAN-v1.5.2.apk` succeeded; `firstInstallTime` unchanged (2026-12-22 13:44:05), `lastUpdateTime` updated (13:45:10), version 1.5.2/9, pulled `base.apk` SHA-256 identical to the release asset and signer release certificate `ff761f60...`; the saved connection and sealed PIN connected without re-entry, the Dark theme persisted (restored to System after), and the fixture whole-plan chat rendered as Markdown |
| Clean release tree | **Passed:** 439 files; 416 Node tests; full Gradle build (JVM 765 tests, lint 0 errors, debug/androidTest/release APKs); `SHA256SUMS.txt`, link/fence, syntax and hygiene checks |
| v1.5.2 device verification | **Passed with limits** (below); screenshots and measurements in [docs/verification/](docs/verification/README.md) |
| Monochrome launcher icon | **Passed:** unchanged from v1.5.1; 15 adaptive layers in 5 densities; monochrome layers gray-only; release layers render identically to the assets |
| v1.0-v1.5.1 artifacts and history | **Preserved:** release APKs and `.sha256` files on their GitHub Releases; source trees, tags and screenshots in history |

**Verification limits** (full record in [docs/testing.md](docs/testing.md) sections 5.11-5.13 and [docs/verification/README.md](docs/verification/README.md)):

- **Android 17 verified on the user's phone only.** QA had an ASUS Android 15 phone only; the user verified the Android 17 first-run `ACCESS_LOCAL_NETWORK` prompt, grant, denial/Settings recovery and connection in v1.5. Android 15 runs confirm the Android 10-16 gating; unit and Compose tests cover both branches. There is no QA capture of the Android 17 system UI, and the v1.5.2, v1.6.0 and v1.6.1 device checks ran on the ASUS Android 15 phone.
- **Fixture-driven device cases.** The v1.6.1 composer/queue-steer, refresh, server-menu and chronological/folded transcript checks, like the v1.6.0 Team chip/sheet, generic tool rows, host-command paths, search/workspace/new-chat and Markdown checks, ran against a current-source fixture host on test ports (fake DSH `DshServices` seam); v1.5.2 also used a stub Pi host. No live DSH/Pi host was reloaded, restarted or prompted and no model was loaded. The device-verified artifact for the new features is the debug build; the signed v1.6.1 release APK was verified by clean builds, signature, `zipalign`, badging and checksum checks, without a release-key device update. The signed v1.6.0 release APK was verified by the v1.5.2-release → v1.6.0-release in-place update on the phone (which also rendered the fixture Team chip/sheet and whole-plan chat), not by a full feature re-run.
- **Debug-key changes in the QA passes.** The v1.5.1 debug install had an older debug key, so the v1.5.2 QA pass installed fresh; the v1.6.0 QA debug key again differed from the v1.5.2 QA install, and the v1.6.1 debug build also differed from the v1.6.0 release key, so the app and test packages were uninstalled and installed fresh and QA debug app data was not preserved. The release-key update path was verified separately over the official v1.5.2 release with data preserved; no v1.6.1 release-key update was run.
- **No camera QR scanning with a physical target** in v1.0-v1.6.1; Pi QR pairing was verified with the exact `/pairing` QR image through the gallery/pick path and the decode path is covered by unit and instrumented tests.
- **No new performance profiling in v1.6.0 or v1.6.1.** The v1.2 stability and latency record is in [docs/testing.md](docs/testing.md) section 5.3; v1.5 timings are in section 5.9.
- **Wireless debugging serial caveat.** A serial containing `:` makes Gradle's `connectedDebugAndroidTest` exit non-zero even when every test passes (AGP 9.4.0 / UTP key mismatch); the raw `adb shell am instrument` run above is authoritative.
- **Recorded device state.** The published v1.6.1 and v1.6.0 sets have no heads-up banner; captures that carried the Android System `Wireless debugging connected` banner, local paths or write scopes, LAN endpoints, the workspace-picker temp path, connect-screen captures and the launcher/other-app capture are not published. QA's ASUS test phone was left with the signed v1.6.0 release app installed, the `AgentLAN QA DSH` fixture connection saved and selected, Theme System, the test package absent and the fixture host stopped (none of this is part of the release). The v1.6.1 QA left the ASUS phone with the debug app and test package at 1.6.1/11, the fixture host stopped and Theme System; the signed v1.6.1 release was not installed. TalkBack voice output was not directly testable in QA. The v1.5.2 expanded partial-plan capture was not published because the system banner covered its top; its rows remain recorded in the v1.5.2 verification history.

## Documentation

| Document | Contents |
| --- | --- |
| [RELEASE-NOTES.md](RELEASE-NOTES.md) | Current v1.6.1 assets, checksum, what changed and notes |
| [docs/README.md](docs/README.md) | Documentation index and suggested reading order |
| [docs/product-brief.md](docs/product-brief.md) | Settled v1 product decisions and features, non-goals and platform policy; v1.6.1 additions in section 26, v1.6 DSH 0.4 in 25, v1.5.2 in 24, v1.5.1 in 23, v1.5 in 22, v1.4 in 21, v1.3 in 20, v1.2 in 19 |
| [docs/v1.1-interaction-spec.md](docs/v1.1-interaction-spec.md) | v1.1 source of truth: palette, Work details, symbol-only actions, nearby permission UX, shutdown and per-model thinking; v1.4 supersedes its Jump-to-latest record and v1.5 revises its ticks and user bubble; v1.5.2 notes plan Markdown rendering and v1.6 notes DSH 0.4 Agent Teams and generic tool cards; v1.6.1 supersedes its Work details grouping and stop-before-send composer rules (section 26) |
| [docs/theme.md](docs/theme.md) | Colour token record with v1.2-v1.5.1 element-to-colour and typography mappings in sections 7-11; v1.5.2, v1.6 and v1.6.1 add no tokens (sections 12-14) |
| [docs/host-protocol.md](docs/host-protocol.md) | Frozen v1 wire contract: endpoints, auth, commands (including `session.autocomplete`, `session.command` and `sessions.open` team state), data objects, per-model thinking, `catalog`, turn timing, delivery ticks, read-only sandbox, `agentUpdate` rows, `fileDownload`, `questionCustomAnswers`, `autocomplete`, `hostCommands`, `agentTeams`/`TeamState`, `team` event, tool attachments/truncation, `include`/`label`, `detailFormat`, v1.6.1 `queue`/`steer` capabilities and `session.prompt` `delivery`/`queued`, events, adapter contract and conformance list |
| [docs/install.md](docs/install.md) | Reproduction environment, install/run/uninstall, DSH launch diagnostics and recovery, Pi launcher, first-run permissions, pairing, discovery and refused-connection troubleshooting |
| [docs/adding-harnesses.md](docs/adding-harnesses.md) | How to add a harness adapter: protocol, capabilities, thinking, catalog, timing, ticks, sandbox, agent updates, events, auth/discovery/upload/interaction handling, server options, tests and "not supported yet" |
| [docs/security.md](docs/security.md) | Security model, controls, residual risks and operator guidance |
| [docs/dsh-0.4-tools.md](docs/dsh-0.4-tools.md) | Audit of all 37 DSH 0.4 tool packages: phone relevance, generic rendering, safety notes and future candidates |
| [docs/testing.md](docs/testing.md) | Test policy, commands, coverage map, v1.6.1 verification and device record (section 5.13), v1.6.0 verified results and device record (section 5.12), v1.5.2 verified results and device record (section 5.11; v1.5.1 record in 5.10), device limits and artifact hygiene |
| [docs/verification/README.md](docs/verification/README.md) | Sanitised v1.6.1 screenshots and measurements, retained v1.6.0 set and v1.0 icon checks; earlier sets in repository history |
| Component READMEs | [app](app/README.md), [hosts/shared](hosts/shared/README.md), [hosts/dsh](hosts/dsh/README.md), [hosts/pi](hosts/pi/README.md), [assets/icon](assets/icon/README.md), [tests/conformance](tests/conformance/README.md), [tools](tools/README.md), [scripts](scripts/README.md) |
| [THIRD_PARTY.md](THIRD_PARTY.md), [LICENSE](LICENSE) | Third-party notices and the project licence |

## Acknowledgements

- Pi coding agent by Mario Zechner and contributors [1] (MIT), which the Pi host drives in RPC mode.
- DeepSeek Harness (DSH) [2], installed separately and driven through its host services; not bundled here.
- Node.js, AndroidX and Jetpack Compose, OkHttp and Okio, CameraX, ZXing, Kotlin and kotlinx, JUnit 4, Gradle and Qwen Image 2.1 Turbo [3]-[10]. Full attribution, versions, modification records and licence notes are in [THIRD_PARTY.md](THIRD_PARTY.md).

## References

1. Pi coding agent 1.4.0, https://github.com/earendil-works/pi (project site: https://pi.dev), MIT.
2. DeepSeek Harness (DSH) 0.4.0-rc.2, installed separately and not distributed with AgentLAN; see its own distribution for its licence and terms.
3. Node.js 22 for the shared toolkit/Pi host and Node.js 24.22.3+ for the DSH 0.4 host, https://nodejs.org/, MIT.
4. AndroidX and Jetpack Compose, https://developer.android.com/jetpack/androidx, Apache-2.0.
5. OkHttp and Okio, https://lysine.dev/okhttp/ and https://lysine.dev/okio/, Apache-2.0.
6. CameraX, https://developer.android.com/jetpack/androidx/releases/camera, and ZXing core, https://github.com/zxing/zxing, Apache-2.0.
7. Kotlin, kotlinx.coroutines and kotlinx.serialization, https://kotlinlang.org/, Apache-2.0.
8. Gradle 9.6.0, https://gradle.org/, Apache-2.0.
9. JUnit 4 (tests), EPL-1.0; see [THIRD_PARTY.md](THIRD_PARTY.md).
10. Qwen Image 2.1 Turbo, the local image model used for the launcher artwork (local Sakura Qwen Image 2.1 Turbo deployment; Qwen Research License); weights are not distributed with AgentLAN; see [THIRD_PARTY.md](THIRD_PARTY.md).

## Licenses

- **Original files:** MIT licence covering the original AgentLAN code, documentation, icons and assets; see [LICENSE](LICENSE).
- **Third-party components:** Apache-2.0 (Gradle wrapper, AndroidX, OkHttp/Okio, CameraX, ZXing, Kotlin, Gradle), MIT (Pi, Node.js), EPL-1.0 (JUnit 4) and the Qwen Research License (icon source model). Notices, versions and modification records are in [THIRD_PARTY.md](THIRD_PARTY.md).
- **Obtained separately:** Pi, DSH and Node.js are not distributed in this repository; DSH and Pi must be installed separately under their own terms.
