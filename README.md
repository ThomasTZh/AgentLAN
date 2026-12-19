# AgentLAN

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network, and the phone shares the same live conversation as the computer, so you
can answer questions and stop work from either screen. The repository contains
the phone app, the computer-side programs it talks to, and the tests and
instructions needed to run them. The current release is **v1.2**; the v1.2
changes are listed in [`RELEASE-NOTES.md`](RELEASE-NOTES.md) and the settled
behaviour is in [`docs/product-brief.md`](docs/product-brief.md) section 19.
The v1.1 colour, chat-presentation, permission, shutdown and thinking contracts
remain in [`docs/v1.1-interaction-spec.md`](docs/v1.1-interaction-spec.md),
with the v1.2 element-to-colour mappings in
[`docs/theme.md`](docs/theme.md) section 7.

## Purpose and gaps

AgentLAN connects an Android phone to AI coding harnesses running on a computer
on the same local network: **DSH** and **Pi** in v1. Two earlier phone apps
covered those harnesses separately with separate transports; AgentLAN replaces
both with one app, one frozen host protocol and one shared host toolkit, with a
separate adapter for each harness. The settled product decisions are in
[`docs/product-brief.md`](docs/product-brief.md); the frozen wire contract is in
[`docs/host-protocol.md`](docs/host-protocol.md).

- **Shared live sessions.** The phone attaches to the conversations the
  desktop already has. Opening a chat loads the host's history and subscribes
  to live events; a run started on the computer appears on the phone, and an
  answer given on the phone clears on every device.
- **Local network only.** Connections are flat, named LAN address-and-port
  entries. There is no account, no cloud and no internet path. Public and
  overlay addresses (for example carrier-grade NAT or Tailscale-style
  addresses) are rejected by the hosts and by the app.
- **Built to grow by adapter.** Every optional behavior is gated by capability
  flags, never by harness names. A new harness is a new host adapter; a client
  that knows the harness id then gets the same commands, events and UI. A
  harness the app does not know is identified and shown as **"not supported
  yet"** instead of being sent chat commands.

## Features

### Phone app (`app/`, Android)

- **One native, minimal chat client** (package `dev.agentlan.mobile`, Jetpack
  Compose, minSdk 29, targetSdk 36).
- **Connections** are a flat list of named LAN address-and-port entries. Add a
  connection by Wi-Fi discovery (mDNS `_agentlan._tcp`), by typing the LAN
  address and the six-digit PIN printed by the host, or by scanning a pairing
  QR offered by the host (the Pi desktop page renders one; the DSH pairing page
  shows the pairing URI and QR fields). The app fetches `/agentlan/v1/info`,
  detects DSH or Pi automatically and never asks for a harness type. Edit,
  remove and switch connections; only the active connection's chats are shown.
- **Nearby-device permission and auto-discovery.** On Android 13+ the first
  time the Connect screen is active, an in-app `Allow nearby devices` rationale
  explains the permission before the system `NEARBY_WIFI_DEVICES` dialog; the
  permission is declared with `neverForLocation`, and no location permission is
  requested. `Not now` launches no request; `Find hosts on Wi-Fi` launches the
  system dialog. A denial shows an inline banner with `Allow nearby devices`; a
  permanent denial shows `Open settings`. Settings has a **Nearby devices**
  section with the permission status, its description and the same actions.
  Android 10-12 needs no nearby-device permission and auto-starts discovery.
  Discovery auto-starts when the Connect screen is active and the permission is
  granted, stops when the screen leaves, and shows `Found on this network`
  results with a `Use` action that opens the manual PIN sheet prefilled with
  host and port. Manual entry and QR scanning never need the permission and
  stay available in every permission state. The hosts advertise `_agentlan._tcp`
  on the private LAN interfaces, excluding overlay/CGNAT interfaces; after a
  host update, reload or restart the host so the new host code (v1.2 delivery
  ticks, turn timing, runtime thinking catalog and the v1.1 mDNS binding) is
  loaded. See [Install and run](docs/install.md#first-run-and-pairing) and the
  [refused-connection troubleshooting](docs/install.md#the-host-refused-the-connection-on-the-phone).
- **Chat list** opens on launch for the last-used connection (or the connect
  screen when there are no connections yet). Search searches chat titles and
  message text through the host. Chat actions follow the connection's
  advertised capabilities: rename works on both v1 harnesses; pin and archive
  are available on DSH but not Pi; Delete is hidden for DSH connections (the
  v1 DSH helper offers archiving, not permanent deletion, and archive hides
  the chat) while Pi keeps permanent Delete. More generally, each connection
  offers whatever chat actions its host advertises through capabilities.
  The last known list is cached for offline reading.
- **Native chat** renders the normalized transcript DSH-style: user messages
  as a right-aligned bubble in the neutral `primaryContainer` with Body text;
  assistant prose as unlabelled Markdown in Body colours (`#202124` light /
  `#E8EAED` dark) covering ATX and setext headings, ordered/unordered and
  nested lists with start numbers and task items, blockquotes, GFM tables with
  per-column alignment and horizontal scroll, horizontal rules, fenced code
  blocks with language label, line-number gutter, syntax colours and
  symbol-only `Copy code`, inline code, bold, italic, strikethrough, links and
  autolinks (unknown constructs stay literal); notices and errors as system
  cards; and each assistant turn's thinking and tool work as exactly one
  collapsible **Work details** group.
  The DSH-style group header shows a live activity title while the turn runs
  (`Analyzing the request`, `Running commands`, `Calling tools`, ...) and
  `Completed in <duration>` when it finishes from real host timing (including
  after reopening the chat); `Stopped`/`Failed` turns show no duration. Only the
  live running header is Accent; completed, stopped and failed headers are
  neutral Subtle. It adds no boxes or cards. Thinking and tool member rows
  exist only inside an expanded group and show full thinking text,
  pretty-printed tool arguments, output and one-line briefs according to the
  selected mode. Streaming items update live over the WebSocket; the history
  is the host's shared desktop history.
- **Work details settings.** The Settings **Chat display** section has two
  device-local options: `Work details` (Compact, Standard, Detailed, Verbose;
  default **Detailed**) and `When to Collapse Work Details` (On completion, On
  next message; default **On completion**). Detailed shows briefs and full tool
  Arguments/Output; Standard shows briefs with Summary/Output and no Arguments;
  Compact shows only title and status on rows and Summary/Output in the body;
  Verbose starts every group and member expanded and the group header does not
  fold. With On completion, the group auto-collapses when its turn finishes or
  stops; with On next message, it stays expanded until the next prompt is sent.
  Collapsing a group hides its member rows and resets their expansion.
- **Message actions are symbols only**, with exact accessibility descriptions
  and no visible text: `Copy message` under each user bubble, `Copy response`
  under each settled assistant message, `Copy code` in each settled fenced code
  block header, `Copy thought process` / `Copy tool output` only on an expanded
  settled member row, `Copy notice` / `Copy error` on system items, `Edit
  message` on user messages only when the host advertises `editMessage`, `Retry
  response` on assistant messages only when it advertises `retryMessage`, and
  `Stop response` in the composer while a run is active. Actions never appear
  on a collapsed Work details group, a collapsed member row or streaming
  content. Edit and Retry are disabled while a run is active or offline.
  Long-press uses Android's native text selection.
- **Composer:** one floating input. Its Add menu offers Photo from gallery, Take
  photo and Choose file only when the host advertises `images` / `files`.
  Attachments upload immediately with percent progress; failures are visible and
  can be retried or removed. Model and thinking chips and picker sheets appear
  only when the host advertises `modelPicker` / `thinkingPicker`. The thinking
  picker is fully model-driven: it lists the levels the selected model
  currently advertises (from the additive per-model `thinking` /
  `defaultThinking` fields in `hello` and live `catalog` replacements, with the
  top-level catalog as the legacy fallback), with the host's arbitrary level
  ids, labels and order preserved. It refreshes when the host catalog or the
  selected model changes, keeps a valid session level or resolves to that
  model's default/first level, hides the chip entirely for a model with no
  levels, calls `session.setThinking` when a model change needs the fallback,
  and never displays or sends an invalid level. Known sets are not hardcoded;
  DeepSeek Flash showing exactly Off/Low/High/Max follows from the mechanism.
  While a run is active, the Stop
  symbol replaces Send (Send is disabled while working): there is no queue, no
  steer and no voice input. Send is disabled while offline or while uploads are
  pending or failed. Drafts auto-save per chat.
- **Delivery ticks** are drawn inside the user bubble at its bottom-right: one
  check (`Sent`, Subtle), two checks (`Read`, Success) and an exclamation
  (`Delivery failed`, Error), with exact accessibility descriptions. They are
  shown only when the host advertises `deliveryTicks` and only from host
  delivery state. Pi/local keeps the exact semantics: Sent when the message
  reaches the LLM engine after any prefill preparation such as model loading
  has finished and prefill has just begun, Read when prefill is done and the
  model starts thinking, calling a tool or answering; no tick appears while
  the model loads into memory and a long prefill shows only Sent. DSH/cloud
  does not expose the prefill boundary, so Sent is emitted when the request is
  sent to the engine and Read at the first thinking, tool-calling or answering
  output (approximating cloud prefill completion). Per run at most one of each
  tick, ticks never downgrade, and a restored transcript without
  reconstructable delivery state shows no ticks.
- **Approvals and questions** arrive as blocking thumb-height bottom sheets over
  the chat, queued FIFO with an "N more waiting" indicator. Supported kinds are
  confirm, choice, free text, editor content and question batches (plan review
  is a generic question batch); sheets show an expiry countdown or "Timed out"
  and inline errors. Any attached device or the desktop can answer; the first
  accepted answer settles the interaction and every device clears it. Offline, a
  waiting banner replaces the sheet. Pending interactions are part of the
  session snapshot, so reconnecting shows them again.
- **New chat always asks for a workspace.** The picker lists known workspaces
  from the host and can browse computer folders within the host's allowed
  roots; there is no implicit default workspace.
- **Background alerts** through one foreground service that watches every saved
  connection with alerts enabled and a saved PIN (connections without a saved
  PIN are not watched). Channels are "Approvals and questions" (high
  importance), "Finished runs", "Errors" and a low-importance ongoing "Alert
  service" notification ("AgentLAN alerts", showing how many hosts are
  watched). Alerts show "<connection name> · <chat title>" with an event kind
  (Approval needed, Choice requested, Text requested, Editor requested,
  Questions waiting, Run finished, Run stopped, Run failed, Host error, Chat
  error) and a single-line preview capped at 120 characters; they never contain
  full transcripts, PINs, cookies or tokens and use private notification
  visibility. The service only calls `alerts.watch` and reads events: it never
  sends prompts or answers and nothing is auto-sent from a notification.
  Tapping opens the exact chat (selecting the connection if needed) and orders
  the pending interaction so its sheet appears first; run and error
  notifications open the chat at its current state, and an unknown or removed
  connection is ignored safely. After every reconnect the service resyncs
  pending interactions from the `alerts.watch` snapshot. A persistent
  notification ledger lets the service withdraw every pending approval,
  question, run and error notification, including after a service restart.
- **Full background stop and Stop AgentLAN.** Two actions stop background work
  completely: removing AgentLAN from the Android **Recents** screen, and the
  explicit **Stop AgentLAN** action in Settings > Background or on the ongoing
  `AgentLAN alerts` notification. Either stops the alert service and its
  watchers/reconnects, withdraws all AgentLAN notifications, closes the in-app
  connection and marks background alerts stopped, so the service does not
  restart until AgentLAN is opened again. Back from the root and Home do **not**
  stop alerts: a Back-exit mark distinguishes a Back finish (which Android can
  report as task removal) from a Recents swipe. Reopening clears the mark,
  restores the chat list for the last connection and restarts alerts for
  connections with alerts on and a saved PIN; saved connections, PINs, drafts,
  cache and settings are untouched. The Settings Background section shows
  `Background alerts are running for N connection(s).` with both supporting
  texts and the `Stop AgentLAN` button only while background alerts run, or
  `Background alerts are off.` with no button.
- **Offline behaviour:** the last opened chats stay readable from a private
  cache as a read-only transcript, drafts persist, Send is disabled while
  offline, and nothing is auto-sent when the connection returns. Reconnecting
  refreshes the chat list and reopens the visible chat with a fresh snapshot
  (transcript, pending interactions and active run).
- **Settings:** reachable from the gear on the connect screen and "Settings" in
  the chat-list connection sheet. Sections appear in this order: Appearance,
  Chat display, Notifications, Nearby devices, Alerts, Background, Battery.
  It holds the theme; the two **Chat display** settings (`Work details` and
  `When to Collapse Work Details`, see above); notification state with an
  explanation dialog before the system permission prompt ("Allow
  notifications?" explains that alerts include connection, chat, kind and a
  short preview and never PINs, cookies or full transcripts) and shortcuts to
  notification settings and battery optimization when relevant; the **Nearby
  devices** status, description and `Allow nearby devices` / `Open settings`
  actions; per-connection alert switches (default on; connections without a
  saved PIN show "Alerts need a saved PIN for this host." and are not watched);
  the **Background** status, supporting texts and `Stop AgentLAN` button; and
  the alert service summary. Turning alerts off for a connection withdraws its
  notifications while the service keeps watching other eligible hosts; the same
  switch is in the connection edit sheet. The footer reads "AgentLAN is
  local-network only. No cloud, no accounts, no telemetry."
- **Theme and identity:** follows the system theme with a manual override
  (System, Light, Dark). The app uses the exact dual-mode palette from the
  [v1.1 interaction specification](docs/v1.1-interaction-spec.md), with the
  v1.2 element-to-colour mappings in [docs/theme.md](docs/theme.md) section 7.
  **Light:** page `#FFFFFF`, surfaces `#F8F9FA` and `#F1F3F4`, Body `#202124`,
  Accent `#1967D2`, Success `#188038`, Error `#C5221F`, Subtle `#3C4043`, Muted
  `#80868B`, neutral user bubble `#E8EAED`. **Dark:** page `#000000`, surfaces
  `#121214` and `#1E1F22`, Body `#E8EAED`, Accent `#8AB4F8`, Success `#81C995`,
  Error `#F28B82`, Subtle `#BDC1C6`, Muted `#80868B`, neutral user bubble
  `#2A2B2E`. Every Material 3 colour role is defined explicitly in both modes,
  so no baseline palette colour leaks into cards, sheets, dialogs, menus or
  fields. From v1.2 assistant prose uses Body (`#202124`/`#E8EAED`) instead of
  Success; the user bubble is Body on the neutral `primaryContainer` (13.36:1
  light / 11.75:1 dark); fenced code uses `codeBackground` (`#FFFFFF` /
  `#1A1A1D`) with the five exact code token colours. Delivery ticks use Subtle
  (Sent), Success (Read) and Error (Delivery failed) on the bubble, and the Work
  details header is Accent only while running and Subtle when completed,
  stopped or failed. Body reaches AAA (16.10:1 light / 17.42:1 dark); other
  text tokens meet AA except the user-fixed light Muted `#80868B` (3.68:1 on
  white), which is used only for code line numbers/comments, and `outline` is
  a non-text boundary. The v1.0 green theme (`#c8e3ce` page, mint text, deep
  green actions) is kept only as the v1.0 record in [docs/theme.md](docs/theme.md);
  the full token tables and contrast matrix are in
  [docs/v1.1-interaction-spec.md](docs/v1.1-interaction-spec.md). The launcher
  icon is unchanged from v1.0: an original, locally generated monochrome
  line-art lazy robot; the shipped adaptive icon is the dark-surface variant
  (mint glyph `#57c896` on `#0b1a14`), a light-surface alternative (`#082a1c`
  on `#e8eee9`) is kept in `assets/icon/` but not wired, and the white-alpha
  monochrome layer serves Android 13+ themed icons. Android does not switch app
  icons with the system theme, so there is no automatic dark/light icon switch.
  The name, icon and assets are neutral AgentLAN identity with no DSH or Pi
  branding. Icon provenance is in [assets/icon/README.md](assets/icon/README.md).

### Hosts (`hosts/`)

- **`hosts/shared`**: zero-dependency Node 22 ESM toolkit that implements the
  AgentLAN host protocol for every host. It provides protocol validation,
  normalized models (including the additive per-model `thinking` /
  `defaultThinking` fields, arbitrary level ids/labels/order and the live
  `catalog` replacement event with its `refreshCatalog` hook and
  `host.applyCatalog()`, and optional user-item `turn` timing with its
  `normalizeTurnTiming` validator), the interaction store, the mode-0600 PIN file and
  cookie authentication, per-IP rate limiting, the private-LAN peer guard,
  pairing URIs, log redaction, multipart upload and file storage, the workspace
  browser, the mDNS `_agentlan._tcp` responder (binding the physical LAN
  interfaces and excluding overlay/CGNAT routes), an RFC 6455 WebSocket server
  and the HTTP/WebSocket host server with subscriptions and alert routing.
- **`hosts/dsh`**: the DSH helper host (default port **3083**). It runs as a
  DSH plugin inside the `dsh web` profile and exposes DSH sessions, history,
  prompts, approvals, questions, workspaces, models and uploads over the
  AgentLAN protocol while the DSH web UI stays usable on the desktop. Its
  `hello` model catalog mirrors each model's current DSH reasoning levels and
  default from the same live runtime catalog the DSH web picker reads (with
  arbitrary effort ids/names/order; a model without reasoning gets `[]`), and
  refreshes before `hello`/`/info`, on DSH provider/settings/credential
  changes, on model selection and before model commands, broadcasting the
  additive `catalog` event and republishing valid session summaries. Transcript
  user items carry the `turn` block from durable `turn/start` and `turn/end`
  event times, so Work details durations reproduce for live and reconnected
  history. It advertises `deliveryTicks` and emits the cloud approximation
  described above: `sent` when an assistant stream attempt starts (the engine
  request), `read` when the first thinking/tool/answering output begins, and
  `failed` only for an errored run before read, kept per run and retained per
  host process so `sessions.open` returns the strongest reconstructable
  delivery state. It validates and normalizes `session.setThinking`,
  `session.setModel` and `sessions.create` against the selected model. It
  serves a loopback-only
  pairing page at `http://127.0.0.1:3083/pair` with the PIN and pairing
  URI/QR fields.
- **`hosts/pi`**: the Pi owner host (default port **7691**). It owns live Pi
  sessions: one `pi --mode rpc` child per live session, multiplexed across the
  phone and the computer desktop web client, with idle children stopped and
  resumed later. It serves a full loopback-only desktop web client and pairing
  page on the same port using the same AgentLAN protocol (session list and
  search, workspace picker, streaming chat, approvals/questions, model and
  thinking pickers, inline SVG QR for the pairing URI). Its `hello` catalog
  carries per-model thinking levels (each Pi model's `thinkingLevelMap` rules
  or explicit per-model list when reported, otherwise the global list on
  thinking-capable models and `[]` on others, preserving arbitrary ids, labels
  and order) and normalizes model/thinking changes the same way as DSH. Live
  runs carry the real host run boundaries as user-item `turn` timing; reloaded
  history derives it from persisted user/assistant message entry timestamps.
  Pi live sessions live under this host; a session in the standalone Pi
  terminal is not live-followed.
- **Both hosts**: mDNS advertisement (`_agentlan._tcp` with TXT `version=1`,
  `harness`, `name`) on the private LAN interfaces, PIN file in
  `~/.config/agentlan/<harness>/pin` (mode `0600`), private-LAN peers only,
  rate-limited PIN login with an `HttpOnly; SameSite=Strict` session cookie,
  uploads with limits, workspace path boundaries, and a console printout of
  the address and PIN at startup. The per-model thinking additions keep
  protocol version `1` and the existing command shapes; old clients keep the
  top-level union catalog and old hosts keep working through the client
  fallback. After updating host code, reload the DSH helper with
  `bash hosts/dsh/scripts/install-into-profile.sh` (restart `dsh web` once only
  if the helper does not return; a restart ends active DSH sessions) and
  stop/start the AgentLAN Pi host, so the v1.2 delivery ticks, turn timing,
  runtime thinking catalog and the v1.1 mDNS binding are loaded.
  `node hosts/shared/scripts/mdns-diag.mjs --probe` lists interfaces, the
  multicast route and answering services.

## What v1 does not do (non-goals and limitations)

- **No cloud, accounts, telemetry, remote access, relay or tunnel.** Hosts and
  clients are local-network only. Public addresses and overlay/CGNAT addresses
  are rejected before any request.
- **No TLS in v1.** The LAN link is plain HTTP/1.1 and WebSocket. Use AgentLAN
  on a trusted LAN only; see [Security](docs/security.md).
- **No DSH web view in the app.** The app is a native chat client, not a
  browser shell. DSH desktop features (plugins, fleet, terminal,
  trajectory/context tabs, background job screens, downloads and other
  desktop-only features) stay on the desktop.
- **No message queue, steer or follow-up while a run is active, and no voice
  input or voice chat.** Stop before Send.
- **No language model on the phone.** The phone chats only with harnesses
  running on the computer.
- **Android only.** No iOS client and no merging of several connections into
  one chat list in v1.
- **No live-follow of a standalone Pi terminal session.** Pi live sessions are
  owned by the AgentLAN Pi host; only the Pi host's sessions are followed.
- **Capability limits:** Pi does not support pinning or archiving chats in v1;
  the v1 DSH helper does not offer permanent session deletion (use archive) and
  neither v1 harness advertises message editing or retrying. Features appear
  only where the host advertises the corresponding capability.
- **Work-details presentation limits:** v1.2 shows one `Work details` group per
  assistant turn with a DSH-style header: a live activity title while running
  and `Completed in <duration>` when the turn finishes, using real host timing
  live and from the additive `turn` block on the user item after reconnect or
  reopen. Hosts omit timing they do not know, so some historical turns have no
  duration rather than a fake one. DSH's separate completed-duration row,
  per-step counts and arbitrary per-activity detail lines are not reproduced.
  Syntax highlighting is a small deterministic lexer for fenced code blocks;
  unrecognised languages stay uncoloured and inline code is not highlighted.
- **No location access.** Wi-Fi discovery uses the nearby-devices permission
  with `neverForLocation` (Android 13+) and never requests location. Manual
  address/PIN entry and QR scanning need no nearby permission at all.
- **DSH live-follow nuance:** if the phone opens a DSH chat while a step is
  already streaming, text produced before the open appears when that step
  commits; later steps stream live. The DSH helper's README documents this
  limitation.
- **Pairing pages:** the DSH pairing page shows the pairing URI (the QR
  payload) and QR fields but does not draw a QR bitmap; the Pi desktop page
  renders an inline SVG QR for the pairing URI (dropping the optional `name`
  if the URI would be too long for the QR).
- **Unknown harnesses show "not supported yet".** The app identifies a host
  from `/info` and `hello`, but a harness id it does not know is not chatted
  with. The host still serves discovery, `/info` and `hello`.
- **No Play Store release.** Install the signed release APK from the GitHub
  Release (`AgentLAN-v1.2.apk` with its `.sha256`; v1.1 and v1.0 remain
  available), or build and install the debug APK from this repository.

## Reproduction environment

What the v1 development and verification setup used:

- **Hosts:** Node.js 22 or newer (verified with Node.js 22.22.2 on Linux). No
  `npm install` is needed: the host packages have no third-party Node
  dependencies. The PIN file uses POSIX modes (`0600`/`0700`), so Linux, macOS
  and other POSIX-like systems are the natural targets. The examples below use
  a POSIX shell.
- **DSH host:** an installed DSH with its web profile (tested with DSH
  0.2.1-rc.2), plus the AgentLAN DSH helper installed into that profile (see
  [docs/install.md](docs/install.md) and
  [`hosts/dsh/README.md`](hosts/dsh/README.md)). A configured DSH model provider
  is only needed for real conversations, not for the host tests.
- **Pi host:** the Pi coding agent (`pi`, tested with 1.4.0) on `PATH` (or
  passed with `--pi-bin`) and a model configured in Pi for real
  conversations. The host itself starts without loading a model.
- **Android build:** JDK 17, an Android SDK with platform 37
  (`compileSdk = 37`) and build-tools `36.0.0`. Gradle is fetched by the
  included wrapper (Gradle 9.6.0) on first run, so that first build needs
  network access to the dependency repositories. A phone or emulator running
  Android 10+ (API 29+, `minSdk = 29`) is needed to install the app.
- **Network:** the phone and computer must be on the same private LAN/Wi-Fi for
  LAN connections. mDNS discovery also needs multicast to work on that network
  and the host to advertise on its physical LAN interface (v1.1 excludes
  overlay/CGNAT routes); typing the address and PIN works without discovery.
  On Android 13+ discovery also needs the nearby-devices permission; Android
  10-12 needs no such permission.
- **No language model on the phone, and no local model in tests.** All
  automated host and app tests use fixtures, mocks and stub harness processes.
  Real Pi conversations need a model configured in Pi; check the testing
  policy in [docs/testing.md](docs/testing.md) before starting one.

## Install and run

### 1. Run the shared host toolkit tests

No install step is needed for the Node side.

```sh
cd hosts/shared
node --test
```

This runs the shared suite with Node's built-in test runner: protocol
validation, models, interactions, auth/PIN, the LAN guard, pairing URIs,
uploads, workspaces, mDNS, the WebSocket codec, the integrated host server and
the doc-to-code contract check. Run it from the repository root
(`node --test`) to discover every host test suite instead.

### 2. Start the DSH host

The DSH host is a DSH plugin that runs inside the `dsh web` process. From the
repository root, install the helper into the DSH web profile with the provided
script:

```sh
bash hosts/dsh/scripts/install-into-profile.sh
```

The script links `hosts/dsh` into `~/.dsh/local-plugins/agentlan-dsh-host`,
adds the package to the web profile with `pnpm` and appends the plugin row to
`~/.dsh/profiles/web/cordis.patch.yml`; it does not restart DSH. Then start or
reload `dsh web` as described in
[`hosts/dsh/README.md`](hosts/dsh/README.md) and
[docs/install.md](docs/install.md) (which also lists the equivalent manual
steps and the uninstall commands). The helper then listens on port 3083 by
default:

- Address: `http://<computer-lan-ip>:3083`
- Pairing page (host computer only): `http://127.0.0.1:3083/pair`
- PIN: printed on the DSH console and the pairing page; stored in
  `~/.config/agentlan/dsh/pin` (mode `0600`)
- Config: the plugin row in the DSH web profile (`port`, `bind`, `name`,
  `pinFile`, `dataDir`, `roots`, `pairingPage`, `printPairing`, `mdns`,
  `logLevel`, `httpRateLimit`, `upload`, `allowLoopback`), with optional
  `AGENTLAN_DSH_PORT`, `AGENTLAN_DSH_BIND`, `AGENTLAN_DSH_NAME`,
  `AGENTLAN_DSH_PIN_FILE` and `AGENTLAN_DSH_DATA_DIR` environment overrides.
  The pairing page shows the PIN, the `agentlan://pair?...` URI and the QR
  fields; it does not render a QR bitmap itself.

Stop it by stopping `dsh web`; uninstall by removing the helper from the DSH
profile and its linked plugin directory. The DSH web UI keeps working on the
desktop while the helper is loaded. Do not restart a user's DSH web server
without warning: a restart drops any live runs and sessions.

### 3. Start the Pi host

From the repository root:

```sh
node hosts/pi/src/cli.js
```

The host listens on port 7691 by default and prints its address and PIN at
startup. Useful flags: `--port`, `--host`, `--name`, `--pin-file`,
`--session-dir`, `--root` (repeatable allowed workspace root), `--pi-bin`,
`--runtime-dir` (write `host.json` for the launcher/status scripts),
`--idle-ms`, `--no-mdns`, `--no-banner` and `--log-level`. The PIN is stored in
`~/.config/agentlan/pi/pin` (mode `0600`). The Pi host serves its full
loopback-only desktop web client and pairing page at `http://127.0.0.1:7691/`
(also `/pairing` and `/index.html`) on the same port. Pi session files default
to `~/.pi/agent/sessions` (or `PI_CODING_AGENT_SESSION_DIR`), and the allowed
workspace root defaults to your home directory. The host spawns `pi --mode rpc`
per live session; it does not start a model by itself. For day-to-day use,
install the desktop launcher with `bash hosts/pi/launcher/install.sh` (see
[Launcher](#launcher)). Uninstall with `bash hosts/pi/launcher/install.sh
uninstall`, then stop the host and delete the host directory; session files
stay in Pi's own session location.

### 4. Build and install the Android app

From the repository root:

```sh
source scripts/env.sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`scripts/env.sh` points Gradle, the Android SDK and the JDK caches inside the
repository's `.local/` directory (gitignored) and falls back to common JDK 17
and Android SDK locations under your home directory when `JAVA_HOME` and
`ANDROID_HOME` are not already set. Run `source scripts/env.sh` first, and
export your own `JAVA_HOME` (JDK 17) and `ANDROID_HOME` (SDK with platform 37
and build-tools 36.0.0) before sourcing it if they live elsewhere. Uninstall
with `adb uninstall dev.agentlan.mobile`.

The app version is **1.2** (`versionCode` 4) and the app label is AgentLAN
(package `dev.agentlan.mobile`). The v1.2 GitHub Release publishes the signed
release APK `AgentLAN-v1.2.apk` together with its `AgentLAN-v1.2.apk.sha256`
checksum file; the v1.1 and v1.0 releases and their artifacts remain available
and unchanged. The debug APK above is the artifact exercised by the test
suites; the release APK is built from the same source with the release signing
key. To build it yourself, see [Release build](docs/install.md#release-build).

For unit tests, lint and the full verification commands, see
[docs/testing.md](docs/testing.md).

### 5. Pair the phone

1. Put the phone on the same Wi-Fi as the computer and open AgentLAN. With no
   saved connections the app opens the connect screen; otherwise it opens the
   chat list of the last-used connection.
2. On Android 13+, the first time the connect screen is active, an in-app
   **Allow nearby devices** rationale appears before any system dialog. It
   explains that AgentLAN uses nearby devices to find AgentLAN hosts on the
   same Wi-Fi and does not track location or send anything off the network.
   Choose `Allow` to show the system `NEARBY_WIFI_DEVICES` dialog, or `Not now`
   to keep manual entry and QR available without a request. If the system
   dialog is denied, an inline banner offers `Allow nearby devices`; a permanent
   denial shows `Open settings`. Settings > Nearby devices shows the same
   status and actions. Android 10-12 needs no nearby permission and starts
   discovery automatically.
3. Add the connection in one of three ways:
   - **Wi-Fi discovery:** with the permission granted (or not applicable),
     discovery starts automatically while the connect screen is active and
     lists hosts under **Found on this network**. Pick a discovered host; the
     app confirms its harness and name from `/info` and prefills the manual PIN
     sheet with host and port.
   - **Address and PIN:** type the LAN address, port (`3083` for DSH, `7691` for
     Pi) and the six-digit PIN printed by the host. This works without the
     nearby permission and without multicast.
   - **Pairing QR:** scan the Pi desktop page's inline QR (or a QR made from
     the host's `agentlan://pair?...` pairing URI, which the DSH pairing page
     also shows with its QR fields). The URI carries the address, port, PIN,
     harness and optional name. The DSH pairing page does not render a QR
     bitmap itself.
4. For a new chat, choose a workspace (known workspace or browse computer
   folders within the host's allowed roots), then send a prompt. Attachments
   use the gallery, camera or file picker depending on the host's capabilities.
   In the chat, the composer's model and thinking chips list only the levels
   currently advertised for the selected model (and refresh when the host
   catalog or selected model changes); the Thinking chip is hidden for a model
   with no levels. The `Work details` header shows the live activity title
   while working and `Completed in ...` when the turn finishes. `Settings` >
   `Chat display` sets `Work details` and `When to Collapse Work Details`.

If discovery finds nothing while the typed address and PIN work, run the
host-side diagnostic on the computer (`node hosts/shared/scripts/mdns-diag.mjs
--probe`) and compare the listed interfaces and multicast route with the
phone's Wi-Fi. After updating host code, run
`bash hosts/dsh/scripts/install-into-profile.sh` for the DSH helper (it links
both `hosts/dsh` and `hosts/shared` and triggers a live reload; restart `dsh web`
only if the helper does not return), and run `hosts/pi/scripts/stop.sh` then
`serve.sh` for Pi, so the new host code and mDNS binding are loaded. If the
phone says "The host refused the
connection", nothing is listening at the saved address and port: start or repair
the AgentLAN host and tap `Retry`. The old dsh-mobile and pi-mobile host servers
are separate services and do not serve AgentLAN. See
[First run and pairing](docs/install.md#first-run-and-pairing) and
[the refused-connection troubleshooting](docs/install.md#the-host-refused-the-connection-on-the-phone).

The PIN is sealed with an Android Keystore key. The session cookie is kept in
memory only and re-obtained from the sealed PIN after a host restart or expiry.

## Uninstall

- **Android app:** `adb uninstall dev.agentlan.mobile` removes the app and its
  private data (sealed PINs, cached transcripts and drafts).
- **Pi host launcher:** `bash hosts/pi/launcher/install.sh uninstall` removes
  the menu and desktop entries; the install/uninstall pair is exercised in a
  temporary HOME by the Pi launcher tests. Then stop the host and delete the
  `hosts/pi` directory. Remove `~/.config/agentlan/pi/` to delete the PIN,
  runtime state and host data; Pi's own session files stay where Pi keeps them.
- **DSH helper:** remove the helper row from the DSH profile, remove the profile
  package and local plugin link as described in
  [`hosts/dsh/README.md`](hosts/dsh/README.md), then restart or reload DSH.
  Optionally delete `~/.config/agentlan/dsh/` to remove the PIN and staged
  uploads. DSH's sessions and settings stay in DSH's own locations.
- **Shared host toolkit:** delete the checkout; it installs nothing on the
  system.

The full procedures are in [docs/install.md](docs/install.md).

## DSH and Pi host setup

The full install, run, stop and uninstall procedures, including exact paths and
config snippets for both hosts, are in [docs/install.md](docs/install.md). In
short:

- **DSH**: install the AgentLAN DSH helper plugin into the DSH web profile
  with `bash hosts/dsh/scripts/install-into-profile.sh` (manual steps are in
  `hosts/dsh/README.md`); it links both the helper and its `hosts/shared`
  toolkit so a running DSH's live reload replaces both together, then start or
  reload `dsh web`. The host runs
  in-process on port 3083, advertises mDNS, prints the PIN to the DSH console
  and serves the loopback pairing page at `http://127.0.0.1:3083/pair`.
  Uninstall by removing the helper row, the profile package and the local
  plugin link as described in `hosts/dsh/README.md`, then restarting or
  reloading DSH. The DSH web UI is untouched and remains the desktop
  interface; the helper only exposes sessions through AgentLAN.
- **Pi**: run `node hosts/pi/src/cli.js` (or install and use the desktop
  launcher with `bash hosts/pi/launcher/install.sh`) on port 7691. The host owns
  live Pi sessions, multiplexes phones and the loopback desktop web client onto
  one `pi --mode rpc` child per session, stops idle children and resumes them
  when a client asks again. The desktop client and pairing page are at
  `http://127.0.0.1:7691/` (also `/pairing` and `/index.html`), loopback only.
  Stop with Ctrl+C or `bash hosts/pi/scripts/stop.sh`; uninstall with
  `bash hosts/pi/launcher/install.sh uninstall`, stop the host and remove the
  `hosts/pi` directory. Pi's own session files stay where Pi keeps them.

Both hosts allow only private-LAN peers, reject public and overlay peers,
rate-limit logins, keep the PIN out of logs, and enforce workspace boundaries
for browsing and uploads. See [Security](docs/security.md) for the full model
and its limits.

## Launcher

The Pi host includes a desktop launcher that starts the host and opens the
loopback desktop page without loading a model. Install, inspect and remove it
from the repository root:

```sh
bash hosts/pi/launcher/install.sh            # install "AgentLAN Pi"
bash hosts/pi/launcher/install.sh status     # show installed paths
bash hosts/pi/launcher/install.sh uninstall  # remove menu + desktop entries
```

The installer writes `$XDG_DATA_HOME/applications/agentlan-pi.desktop` (default
`~/.local/share/applications/`) and links `~/Desktop/AgentLAN Pi.desktop`; it
detects an available terminal (`AGENTLAN_PI_TERMINAL` overrides) and does not
modify existing desktop entries. The generated entry uses this checkout's
absolute path, so rerun the installer after moving the repository. Launching
**AgentLAN Pi** runs `hosts/pi/scripts/agentlan-pi-live.sh`, which starts the
host through `serve.sh` (`--no-banner`), prints the page URL and pairing info,
opens the page (`--no-browser` only prints it), and stops the host on Ctrl+C,
window close or SIGTERM. A second launch reports the running host and opens
the page without starting another host. `scripts/stop.sh` and `scripts/status.sh`
control and inspect a background host; runtime state lives in
`~/.config/agentlan/pi/run` (`host.json` mode `0600`, logs mode `0600`, never
the PIN). The launcher starts the host without loading a model. The DSH helper
has no launcher: it is loaded by DSH itself when the DSH web profile starts.
See [docs/install.md](docs/install.md) and
[`hosts/pi/README.md`](hosts/pi/README.md) for the full launcher reference.

## Layout

| Component | Path | Contents | Class |
| --- | --- | --- | --- |
| Android app | `app/` | Kotlin/Jetpack Compose client `dev.agentlan.mobile`: protocol client, connections, chat, alerts, settings, UI and tests. | Original |
| Shared host toolkit | `hosts/shared/` | `@agentlan/host-shared`: protocol validation and models, auth, LAN guard, mDNS, WebSocket server, host server, uploads, workspaces. | Original |
| DSH host | `hosts/dsh/` | `@agentlan/dsh-host`: DSH plugin helper, pairing page, install script, fixtures and tests. | Original |
| Pi host | `hosts/pi/` | `@agentlan/host-pi`: Pi RPC host, loopback desktop web client, QR encoder, launcher scripts, tests and fixtures. | Original |
| Documentation | `docs/`, `README.md`, `RELEASE-NOTES.md`, `THIRD_PARTY.md`, `LICENSE` | Product brief, v1.1 interaction specification, theme tokens (v1.0 record and v1.2 mappings), host protocol, install, adding-harness, security, testing and release-notes guides, attribution and licence. | Original |
| Launcher icon assets | `assets/icon/` | Original monochrome lazy-robot icon artwork in dark-surface and light-surface variants, adaptive layer masters and density exports, previews, `generation.json` and the generation record. Unchanged in v1.1 and v1.2. | Original |
| Verification screenshots | `docs/verification/` | Sanitised v1.2 device screenshots of full Markdown, assistant text colours, delivery ticks, dynamic thinking, Work details headers, permission states and settings, plus the v1.2 App info capture and the retained monochrome launcher icon checks, with the measured values. | Original |
| Verification | `tests/conformance/`, `tools/` | Host conformance suite, protocol client and fake harness fixtures. | Original |
| Build helpers | `scripts/`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `app/build.gradle.kts` | `scripts/env.sh` and the Gradle root/module build configuration. | Original |
| Gradle wrapper | `gradlew`, `gradlew.bat`, `gradle/wrapper/` | Gradle 9.6.0 wrapper used for reproducible builds. | Third-party (Apache-2.0; see [THIRD_PARTY.md](THIRD_PARTY.md)) |

Gradle's root is the repository root and the app module is `:app`. Each
component directory also has its own README: `hosts/shared/README.md`,
`hosts/dsh/README.md`, `hosts/pi/README.md`, `tests/conformance/README.md`,
`app/README.md`, `tools/README.md` and `scripts/README.md`.

## Verification results

All automated checks use fixtures or stub harnesses and never start a real
harness, real DSH, or a language model. Commands run from the repository root
unless a `cd` is shown. The v1.0 and v1.1 records are kept in
[docs/testing.md](docs/testing.md) sections 5.3 and 5.2 and in their releases.

| Check | Outcome |
| --- | --- |
| Host suites: `cd hosts/shared && node --test`; `cd hosts/dsh && node --test`; `cd hosts/pi && node --test` | **Passed:** 106, 87 and 74 tests, 0 failures (fake DSH services and a stub Pi process; no live harness or model). |
| Host conformance: `node --test tests/conformance/*.test.mjs` | **Passed:** 20 tests, 0 failures; real DSH and Pi hosts over HTTP/WebSocket against fake harnesses, including catalog replacement, durable turn timing and delivery ticks. |
| All discovered Node tests: `node --test` | **Passed:** 287 tests, 0 failures (shared 106 + DSH 87 + Pi 74 + conformance 20). |
| Android JVM unit tests: `source scripts/env.sh && ./gradlew :app:testDebugUnitTest` | **Passed:** 526 tests in 43 classes, 0 failures, 0 errors, 0 skipped. |
| Android lint: `./gradlew :app:lintDebug` | **Passed:** 0 errors, 26 warnings, 2 hints. |
| Android APK builds: `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` | **Passed:** debug APK (42,040,363 bytes in the final 21:34:50 device build; SHA-256 `03fa7834ab35c7c387b950bda6d7042bdebbe9bca1d77ab62bfe2c0e8c70a4de`) and instrumented test APK (2,840,332 bytes; SHA-256 `38f5fcfb…c98b`) built; package `dev.agentlan.mobile`, label AgentLAN, versionName 1.2, versionCode 4, minSdk 29, targetSdk 36, compileSdk 37. |
| Instrumented Compose UI tests on the Android 15 phone: `adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner` | **Passed:** `OK (137 tests)`, 0 failures, Time 109.649s, 13 classes: `AlertNotificationsTest` 2, `ApprovalSheetContentTest` 14, `ChatContentTest` 25, `ChatScreenDeepLinkTest` 1, `MarkdownViewTest` 6, `ChatListContentTest` 16, `ThinkingUiTest` 8, `WorkDetailsUiTest` 17, `ConnectContentTest` 10, `GalleryQrDecoderTest` 1, `SettingsContentTest` 22, `ThemeContentColorTest` 2, `WorkspacePickerContentTest` 13. |
| v1.2 device verification on the Android 15 phone (ASUS testing phone; fixture hosts plus read-only real DSH/Pi hosts) | **Passed with the limitations below.** No refused connection on live DSH `pc-4080` (3083) and live Pi `Pi on pc-4080` (7691); real chats opened read-only (real Pi history `Completed in 41 seconds`; a real DSH group `Stopped`); DSH cloud ticks (Sent-only at +2.28 s before output, Read after output, failed red tick, Read persists on reopen) and Pi exact ticks (Sent-only at +2.23 s during the 2.5 s prefill, Read after, `Completed in 3 seconds`); full Markdown (headings, lists incl. nested/task, blockquote, GFM table, link, code with gutter + Copy code, rule); assistant prose `#202124`/`#E8EAED` (5,431 px each); DSH Flash exactly Off/Low/High/Max, Pro Low/High, Chat/Silent hidden, synthetic unseen models and a live catalog replacement without reconnect, per-model sheets and Max→High refresh; Work details `Analyzing the request`→`Running commands`→`Reading files`→`Completed in 17 seconds` (host 17,735 ms), history/reconnect persistence, neutral `Stopped`/`Failed` headers with no group status label; v1.1 permission, shutdown, settings, icon and theme regressions; version 1.2/4. Screenshots and measurements: [docs/verification/](docs/verification/). |
| Theme on the Android 15 phone (v1.2) | **Passed:** assistant prose `#202124` light / `#E8EAED` dark (5,431 px each in the assistant paragraph region; no old assistant green `#188038`/`#81C995` there); link `#1967D2`/`#8AB4F8` (1,159 px); inline-code chip `#F1F3F4`/`#1E1F22` (12,189 px); page `#FFFFFF`/`#000000`; Work details completed header `#3C4043`/`#BDC1C6`; Read tick `#188038` 345 px and failed tick `#C5221F` 88 px on the `#E8EAED` bubble; **0 px** of the v1.0 mint/green palette (`#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896`) in all 27 v1.2 app screenshots. Contrast follows the recorded token matrix (Body 16.10:1 light / 17.42:1 dark; user bubble 13.36:1 / 11.75:1; links 5.37:1 / 9.96:1; Subtle header 10.47:1 / 11.61:1; Read tick on the bubble 4.16:1 / 7.23:1, non-text 3:1 target; light Muted 3.68:1 is line-number/comment-only as specified). Values and mappings: [docs/verification/](docs/verification/) and [docs/theme.md](docs/theme.md) section 7. |
| Monochrome launcher icon (v1.2: retained unchanged) | **Passed:** the icon assets were not changed in v1.2 (asset mtimes 11:13–11:14 UTC, before v1.2 work began); the adaptive icon XML in the v1.2 build carries `background`, `foreground` and `<monochrome>` layers, 15 PNG layers in 5 densities, and every non-transparent pixel of all 5 monochrome PNGs is gray (0 non-gray of 47,873 px). The v1.0 device checks remain the icon verification: exact `#57c896` on `#0b1a14` in the app-drawer (160 px) and App-info (126 px) icons; Android 13+ themed layer tinted `#d8e2ff` on `#474747` (mask IoU 0.99); no automatic dark/light icon switch; 15/15 launcher layers match `assets/icon/generation.json` (42 assets). Screenshots: [docs/verification/](docs/verification/). |
| Signed v1.2 release APK (built from the clean release tree) | **Passed:** `AgentLAN-v1.2.apk` (32,364,246 bytes), SHA-256 `27f3b5b26be0ffaa71f276e8eb461333dce6dc284ef80f3063f4ac15d2a722ad`, byte-identical across two independent clean builds from the release tree; APK Signature Scheme v2 verified with the release certificate (`CN=AgentLAN Release, OU=AgentLAN, O=AgentLAN contributors, C=XX`, certificate SHA-256 `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`; same key as v1.0 and v1.1); `zipalign` passed; `aapt2 dump badging` reports versionCode 4, versionName 1.2, minSdk 29, targetSdk 36 and a non-debuggable build; the same release launcher layers render identically to the monochrome/dark assets. |
| Clean release tree (fresh copy of the publication allowlist) | **Passed:** 374 files; `node --test` 287/287; `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease` BUILD SUCCESSFUL with 526 JVM tests in 43 classes (0 failures), lint 0 errors/26 warnings/2 hints, and the signed release APK above; `SHA256SUMS.txt` 374/374 OK; file list matches; documentation link/fence, shell/Node syntax and hygiene checks passed. |
| Stability and latency (v1.2, measured on the ASUS phone and live hosts) | **Recorded:** DSH host `sessions.open` 2730.7→1183.7 ms (1997 items, −56.7%), 2239.0→794.7 ms (845 items, −64.5%), 1470.7→17.4 ms (27 items, −98.8%), with `sessions.list` still ~1.4–1.6 s; app DSH 1997-item first open 3099→1818 ms (−41%) with JSON decode moved off the main thread; Pi long chat first open 243→214 ms; foreground recovery after background offline 1.92→0.48 s (~4×); duplicate cached loads and opens/refreshes removed; repeated Markdown parses on re-scroll 17→0; cold-start median 470→451 ms in the measurement run (480 ms on the final build; warm ~40–47 ms); heavy DSH scroll jank median 3.44% (warmed 3.35%), comparable to v1.1 within device noise. Limits and the full method are in [docs/testing.md](docs/testing.md) section 5.1. |
| v1.0 and v1.1 release artifacts and history | **Preserved:** `AgentLAN-v1.0.apk` (32,001,106 bytes; SHA-256 `85dd418fed4f3c3f84665460d6ad7100d7cbc97fad4486a2e7ec4967b564b92b`), `AgentLAN-v1.1.apk` (32,282,326 bytes; SHA-256 `fac3b5082f53da38c33bbe4d0dffa87ac7a2dff6b78e6f138725a1e7224c50b9`) and their `.sha256` files remain in the private release area and on their GitHub Releases; the v1.0 and v1.1 source trees, tags and screenshots remain in repository history. The v1.2 release reuses the same signing key so v1.2 installs as an update over v1.1 and v1.0. |

The release tree was re-checked from fresh copies: `node --test` in the release
tree passed 287/287, and
`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease`
finished with BUILD SUCCESSFUL (526 JVM tests in 43 classes, 0 failures; lint 0
errors/26 warnings/2 hints; signed release APK 32,364,246 bytes) from
one fresh copy, with a second independent `:app:assembleRelease` build from
another fresh copy producing the same release APK SHA-256. The instrumented and
device rows above are the recorded results from the ASUS testing phone runs;
the fresh-copy recheck covered the host tests, Android build, JVM tests, lint,
release signing and launcher-layer checks.

Limitations recorded during verification:

- **Daily phone unavailable.** Every v1.2 device check ran on the ASUS
  Android 15 (API 35) testing phone; the daily phone was unavailable. The
  device serial is not recorded.
- **Fixture-driven cases and read-only live hosts in v1.2.** Ticks,
  synthetic unseen models and live catalog refresh, and live/stopped/failed
  Work details ran against protocol-faithful verification fixture hosts (DSH on 3999,
  Pi on 7692 with the repository's stub Pi) with no real harness and no local
  or cloud model loaded. Real live DSH (3083) and Pi (7691) hosts were connected
  and real chats opened read-only; no prompt was sent to a live session and no
  model or thinking selection was changed on one. Real tick production from a
  live cloud or Pi model was not exercised. The device-verified artifact is the
  debug build; the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging and launcher-layer checks.
- **Not re-exercised on v1.2 (covered by automated tests):** the first-run
  nearby-device rationale flow (app data preserved, prompt already seen; the
  denied/granted/permanent-denied banners and recovery were exercised live and
  `ConnectContentTest` covers the rationale), the notification-shade
  `Stop AgentLAN` action (present in `dumpsys`, unchanged from v1.1 where it
  was tapped; Settings Stop, HOME persistence, reopen recovery and
  `AlertNotificationsTest` pass), and tapping a rendered Markdown link to open
  an external browser.
- **Host reload/restart note.** The host-side v1.2 changes (DSH delivery ticks,
  durable turn timing, the runtime thinking catalog and live `catalog`
  broadcasts) and the v1.1 mDNS binding load only after the host code is
  reloaded or restarted. For DSH run
  `bash hosts/dsh/scripts/install-into-profile.sh` (links both packages and
  triggers a live reload); restart `dsh web` once only if the helper does not
  return, which ends active DSH sessions. For Pi run `hosts/pi/scripts/stop.sh`
  then `serve.sh` (or the AgentLAN Pi launcher). The old dsh-mobile (DSH Pocket
  3081/3082) and pi-mobile (pi-rpc-web 7690) servers are separate services and
  do not serve AgentLAN. A refused connection means nothing is listening at the
  saved address and port; start or repair the AgentLAN host and tap `Retry`
  (no PIN re-entry when the saved PIN is still valid). Discovery also needs the
  phone's Wi-Fi to forward multicast; typed address/PIN and QR do not depend on
  discovery, and `node hosts/shared/scripts/mdns-diag.mjs --probe` compares the
  host interfaces and multicast route with the phone.
- **Pi reloaded-history duration floor.** The stub Pi writes all turn entries
  with one flush timestamp, so its reloaded history shows the 1-second minimum;
  the live Pi run header was exact (3 seconds) and the real Pi host's reloaded
  history showed `Completed in 41 seconds`.
- **Scroll and start noise.** Cold start varies by roughly ±20–30 ms between
  runs (470→451 ms in the measurement run, 480 ms median on the final build,
  5 trials each; v1.1 463 ms; the old single-purpose dsh-mobile/pi-mobile apps
  cold-start faster at 359/206 ms). Heavy-chat scroll jank is comparable to v1.1
  within device noise (verification median 3.44%, warmed 3.35%); the remaining cost is
  Compose text/selection/table layout and frame scheduling. The network-return
  (`onAvailable`) retry callback is unit-covered but not device-measured
  because measuring it would drop adb.
- **No local or cloud model loaded in v1.2.** For the failure-on-bubble
  capture, a leftover persisted draft made the prompt bubble read
  `[error] [error]`; it still took the error-before-output path, and the red
  `Delivery failed` tick, absence of Read and the failed-run card are valid.
- **Camera QR scanning with a physical QR target was not exercised** in v1.0,
  v1.1 or v1.2; the shared decode path is covered by gallery-QR unit and
  instrumented tests.
- **Wireless debugging serial caveat:** a serial containing `:` makes Gradle's
  `connectedDebugAndroidTest` exit non-zero even when every instrumented test
  passed (AGP 9.4.0 / UTP key mismatch); the raw `adb shell am instrument` run
  above showed `OK (137 tests)` and is authoritative on such a serial.
- **Documented token exceptions:** light Muted `#80868B` is 3.68:1 on white and
  is used only for code line numbers/comments; light `outline` is a non-text
  boundary. The v1.1/v1.2 palette applies to the Android app; host web pairing
  and desktop pages keep their existing styling. The launcher icon keeps its
  documented `#57c896` / `#0b1a14` colours as an exception.

See [docs/testing.md](docs/testing.md) for commands, coverage maps and the full
verification record, and [docs/install.md](docs/install.md) for setup.

## Security notes

AgentLAN is designed for a trusted local network:

- Hosts enforce a private-LAN peer guard on every HTTP request and WebSocket
  upgrade; the app applies the same policy before making any request. Public
  and CGNAT/Tailscale-style overlay addresses are rejected.
- Login uses a six-digit PIN stored in a mode-`0600` file, compared in constant
  time, exchanged for an opaque `HttpOnly; SameSite=Strict` session cookie.
  Failed logins are rate limited per IP (5 failures in 60 seconds lock that IP
  for 30 seconds by default), as are general requests (300 per 60 seconds).
- The phone seals PINs with an Android Keystore AES-GCM key, disables app
  backup, keeps the session cookie in memory only and keeps secrets out of
  logs and notifications.
- **Nearby-devices permission is narrowly scoped.** Android 13+ discovery uses
  `NEARBY_WIFI_DEVICES` with `android:usesPermissionFlags="neverForLocation"`
  (and `CHANGE_WIFI_MULTICAST`); no location permission is requested or used.
  `ACCESS_LOCAL_NETWORK` is declared for future target API 37. The permission
  only enables local mDNS discovery; every discovered result still passes the
  LAN address policy and is confirmed through `/info` before a connection is
  saved, and manual entry/QR never need the permission.
- **Notifications and background stop:** the ongoing `AgentLAN alerts`
  notification has a `Stop AgentLAN` action (a service command, not a
  broadcast payload) that performs the same complete stop as Settings, and
  swiping AgentLAN from Recents performs that stop too; Back/Home do not. On
  stop, all AgentLAN notifications are withdrawn from the persistent ledger,
  watchers and reconnects are cancelled, the user-stopped mark keeps the
  service from restarting until the next app open, and persisted data is left
  intact. See [docs/security.md](docs/security.md) section 3.6.
- Uploads are authenticated, limited (default 4 files, 25 MiB each), stored
  mode `0600`, never served back over HTTP, and kept inside allowed workspace
  roots. Workspace browsing checks symlinks and roots.
- Pairing pages and the Pi desktop page are loopback-only and never show the
  PIN to LAN peers. The PIN and pairing QR are secrets.
- **Limitations:** the LAN link is plain HTTP/1.1 with no TLS in v1; the
  six-digit PIN and per-IP lockout are not internet-grade authentication; one
  PIN grants full access to that host's sessions; uploaded files are not
  malware-scanned. Use AgentLAN only on a network and host computer you trust,
  and do not expose a host port to the internet or set up a tunnel.

The complete threat model, controls and residual risks are in
[docs/security.md](docs/security.md).

## Documentation

| Document | Contents |
| --- | --- |
| [RELEASE-NOTES.md](RELEASE-NOTES.md) | Concise public release notes for the current v1.2 release: assets, checksum, what changed and limitations. |
| [docs/product-brief.md](docs/product-brief.md) | Settled v1 product decisions, features, non-goals and platform policy, plus the settled v1.1 and v1.2 additions (section 19 for v1.2). |
| [docs/v1.1-interaction-spec.md](docs/v1.1-interaction-spec.md) | v1.1 source of truth: exact dual-mode palette and neutral surfaces, work-details grouping and settings, symbol-only actions, nearby permission UX, background shutdown, per-model thinking contract and acceptance checklist. |
| [docs/theme.md](docs/theme.md) | v1.0 dark and light colour token record, with the v1.2 element-to-colour mappings and measurements in section 7. |
| [docs/host-protocol.md](docs/host-protocol.md) | Frozen v1 wire contract: endpoints, auth, commands, data objects, per-model thinking fields, the live `catalog` event, durable turn timing, delivery ticks, events, adapter contract and conformance list. |
| [docs/install.md](docs/install.md) | Reproduction environment, install/run/uninstall for the hosts and app, launcher, first-run nearby permission, pairing, discovery diagnostics and the refused-connection troubleshooting. |
| [docs/adding-harnesses.md](docs/adding-harnesses.md) | How to add a new harness adapter: protocol, capability flags, per-model thinking, catalog refresh, turn timing, delivery ticks, normalized events, auth/discovery/upload/interaction handling, server options, tests and "not supported yet" behavior. |
| [docs/security.md](docs/security.md) | Security model, controls, residual risks and operator guidance. |
| [docs/testing.md](docs/testing.md) | Test policy, commands, coverage map, v1.2 verified results, device limits and artifact hygiene. |
| [docs/verification/README.md](docs/verification/README.md) | Sanitised v1.2 device screenshots of full Markdown, assistant colours, delivery ticks, dynamic thinking, Work details headers, permission states and settings, plus the v1.2 App info capture and retained monochrome icon checks, with measured values. |
| [docs/README.md](docs/README.md) | Documentation index and suggested reading order. |
| [hosts/shared/README.md](hosts/shared/README.md), [hosts/dsh/README.md](hosts/dsh/README.md), [hosts/pi/README.md](hosts/pi/README.md) | Component READMEs for the host packages. |
| [app/README.md](app/README.md), [tools/README.md](tools/README.md), [scripts/README.md](scripts/README.md), [tests/conformance/README.md](tests/conformance/README.md) | Component READMEs for the app, tools, scripts and conformance suite. |
| [THIRD_PARTY.md](THIRD_PARTY.md), [LICENSE](LICENSE) | Third-party notices and the project licence. |

## Acknowledgements

AgentLAN's hosts, app, desktop client, launcher and documentation were written
from scratch for this project; the only third-party files in the release are
the unmodified Gradle wrapper files (Apache License 2.0). The project builds on
and talks to open-source software:

- The **Pi coding agent** by Mario Zechner and contributors (MIT), which the Pi
  host drives in RPC mode [1].
- **DSH** (DeepSeek Harness), installed separately and driven through its host
  services by the DSH helper; not bundled here [2].
- **Node.js** (MIT) as the host runtime [3].
- **AndroidX / Jetpack Compose** [4], **OkHttp / Okio** [5], **CameraX** and
  **ZXing** [6], **Kotlin / kotlinx.coroutines / kotlinx.serialization** [7],
  all under the Apache License 2.0, and **JUnit 4** (EPL-1.0) for tests.
- **Gradle** (Apache License 2.0) for the wrapper and build tooling [8].
- **Qwen Image 2.1 Turbo** (local Sakura Qwen Image 2.1 Turbo deployment), the
  local image model used to generate the original source glyph for the
  launcher icon; the model weights are not distributed with AgentLAN [9].

Full attribution, versions and licence notes are in
[THIRD_PARTY.md](THIRD_PARTY.md).

## References

1. Pi coding agent, https://github.com/earendil-works/pi (project site:
   https://pi.dev); version 1.4.0 tested; MIT.
2. DeepSeek Harness (DSH) 0.2.1-rc.2, installed separately; not distributed
   with AgentLAN; see its own distribution for licence and terms.
3. Node.js 22, https://nodejs.org/; MIT.
4. AndroidX and Jetpack Compose, https://developer.android.com/jetpack/androidx;
   Apache License 2.0.
5. OkHttp and Okio, https://square.github.io/okhttp/ and
   https://square.github.io/okio/; Apache License 2.0.
6. CameraX, https://developer.android.com/jetpack/androidx/releases/camera, and
   ZXing core, https://github.com/zxing/zxing; Apache License 2.0.
7. Kotlin, kotlinx.coroutines and kotlinx.serialization,
   https://kotlinlang.org/; Apache License 2.0.
8. Gradle, https://gradle.org/; Apache License 2.0.
9. Qwen Image 2.1 Turbo, local image model used for the launcher artwork
   (`Qwen/Qwen-Image-2.1-Turbo`; local Sakura Qwen Image 2.1 Turbo deployment,
   repository `webmp3/Sakura-Qwen-Image-2.1-Turbo-Uncensored-GGUF`); weights not
   distributed with AgentLAN; Qwen Research License.

## License

Original AgentLAN code, documentation, icons and assets are licensed under the
MIT License; see [LICENSE](LICENSE). The Gradle wrapper files included for
reproducible builds are third-party build tooling under the Apache License 2.0.
The Android libraries, Pi, DSH and Node.js are separate programs with their own
licences; Pi, DSH and Node.js are not distributed in this repository. Full
third-party attribution is in [THIRD_PARTY.md](THIRD_PARTY.md).
