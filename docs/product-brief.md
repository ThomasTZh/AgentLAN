# AgentLAN Product Brief (settled v1)

Status: **settled**. This brief records the product decisions that AgentLAN v1
implements, followed by the settled **v1.1 additions** in section 18. The wire
mechanics are defined by [`docs/host-protocol.md`](host-protocol.md); this brief
describes what the product is and how it must behave for the user. If a detail
here and the protocol document ever disagree on transport or message mechanics,
the protocol document governs; on user-visible behavior this brief governs. For
the v1.1 colour palette, chat presentation, nearby-device permission flow,
background shutdown and per-model thinking, the
[v1.1 interaction specification](v1.1-interaction-spec.md) is the detailed
source of truth and supersedes sections 7, 8, 11 and 13 where they differ.

---

## 1. What AgentLAN is

AgentLAN is **one local-network-only Android chat app** for the harnesses
running on the user's computer. In v1 it replaces two separate apps, **DSH
Mobile** (a web-view shell around the DSH web UI) and **Pi Mobile** (a native
chat client for the Pi LAN host), with a single native, minimal chat product.

- One Android app, package `dev.agentlan.mobile`, neutral **AgentLAN**
  identity and assets.
- One shared host protocol and one shared host toolkit (`hosts/shared`), used
  by the **DSH host** (`hosts/dsh`) and the **Pi host** (`hosts/pi`).
- Conversations are shared with the desktop: the phone attaches to the same
  sessions, follows them live, and can answer the same approvals and questions
  from any device.
- Connections are flat, named LAN address-and-port entries. The app talks only
  to the local network.

AgentLAN supersedes DSH Mobile and Pi Mobile as the phone product for DSH and
Pi.

---

## 2. Goals

1. One native, minimal, fast chat app for every supported harness on the LAN.
2. Shared live sessions: the same conversation history as the desktop, live
   follow from any device, including approvals and questions.
3. A single frozen host protocol with capability flags and adapters, so a new
   harness can be added without changing the app's transport or auth.
4. Works on real devices over Wi-Fi: discovery, PIN pairing, uploads,
   streaming, notifications, approvals, offline reading and drafts.
5. Public open-source quality: truthful docs, an adding-a-harness guide,
   third-party attribution and a clean publication tree.

## 3. Non-goals for v1

- No cloud, accounts, telemetry, remote access, relay or tunnel. Local network
  only; public and overlay (CGNAT/Tailscale-style) addresses are rejected.
- No DSH web view in the app. The app is a native chat client, not a browser
  shell. Desktop power features (plugins, fleet, terminal, trajectory/context
  tabs, background job screens, downloads, browser-only features) stay on the
  desktop.
- No message queue, steer or follow-up while a run is active, and no voice
  input or voice chat. Stop before Send.
- No local language model on the phone. The phone only chats with harnesses
  running on the computer.
- No iOS client and no multi-connection chat merge in v1.
- No live-follow of a standalone Pi terminal session. Pi live sessions live
  under the AgentLAN Pi host (with a computer desktop page attached); sessions
  in the standalone Pi terminal are not followed.

---

## 4. Harness support and future harnesses

- v1 supports two harnesses: **DSH** and **Pi**. The app detects which one is
  behind a connection from `GET /agentlan/v1/info` (and `hello`): `harness`
  plus `capabilities`.
- Every optional behavior is gated by capability flags, never by hard-coded
  harness names. The app's UI decides what to show from capabilities such as
  `rename`, `delete`, `pin`, `archive`, `editMessage`, `retryMessage`,
  `deliveryTicks`, `modelPicker`, `thinkingPicker`, `browse`, `images`, `files`,
  `interactions` and `alerts`. Each connection therefore offers whatever
  actions its host advertises: for example, Delete is hidden for a DSH
  connection whose helper advertises `delete: false` and shown for a Pi
  connection that advertises `delete: true`.
- A host reporting a harness the app does not know is identified and then shows
  a clear **"not supported yet"** message; the app does not attempt to chat.
  Likewise a command or feature disabled by capabilities fails with a
  `not-supported` error whose message the app can show directly
  (`Not supported yet: ...`).
- Future harnesses are added as host adapters implementing the same protocol
  and the same capability/command/event model. A general **adding-harness
  guide** is a final deliverable (`docs/adding-harnesses.md`), covering the
  protocol, capability flags, normalized events, auth, discovery, uploads,
  interactions, adapter steps, conformance tests and the "not supported yet"
  behavior.

---

## 5. Connections and pairing

- Connections are a **flat list of named entries**, each a LAN address and
  port. There is no account, no grouping tree, no cloud sync. Each entry has a
  user-visible name, host, port, harness (auto-detected), and the stored PIN
  and session state.
- Adding a connection:
  1. **Wi-Fi discovery** via mDNS `_agentlan._tcp` on the same network; the app
     lists discovered hosts and fetches `/agentlan/v1/info` to auto-detect
     DSH or Pi and the display name.
  2. **Typed address and PIN**: the user enters LAN address, port and the
     six-digit PIN printed by the host. The app validates the address is a
     private LAN address, fetches `/info`, detects the harness, then logs in.
  3. **QR scan** where a host offers it (DSH loopback pairing page, Pi desktop
     page); the QR carries the pairing URI from the protocol document.
- **Nearby-device permission (v1.1):** on Android 13+ the first time the
  connect screen is active, an in-app rationale explains the
  `NEARBY_WIFI_DEVICES` permission (`neverForLocation`; no location is used,
  requested or tracked) before the system dialog. `Not now` launches no request
  and keeps manual entry and QR available; a denial shows an inline banner with
  `Allow nearby devices`; a permanent denial shows `Open settings`; Settings has
  a Nearby devices section with the status and actions. Android 10-12 needs no
  nearby permission and auto-starts discovery. Discovery auto-starts while the
  connect screen is active and the permission is granted, cancels when the
  screen leaves, and never blocks manual address/PIN or QR pairing. A discovered
  host prefills the manual PIN sheet with host and port.
- The app auto-detects DSH/Pi from `/info`; the user never picks a harness
  type manually.
- Connection management: edit name/address/port/PIN, remove a connection, and
  choose the active connection. The active connection's chats are the only
  chats shown.
- The PIN is stored sealed with an Android Keystore key; the session cookie is
  kept for the connection and forgotten or re-obtained on expiry (the app
  re-logins with the stored PIN on `401`). No plaintext secrets in storage or
  logs. Public addresses are rejected before any request.

---

## 6. Chat list

- The **chat list opens on launch**: if there are saved connections, the app
  opens the chat list of the last-used connection; if there are none, it routes
  to the connect screen.
- It shows **only the active connection's chats**. A connection chip in the
  header opens a connection sheet to switch (or manage) connections.
- **Search** searches session titles **and message text** through the host
  (`sessions.search`).
- **Pinned** and **archived** sections or filters appear only when the host
  advertises `pin` / `archive` (DSH yes, Pi no). Pinned chats are grouped first
  when supported.
- **Chat actions are capability-gated per connection.** The app offers
  **Rename**, **Pin**, **Archive** or **Delete** for a chat only when the active
  host advertises the matching `rename`, `pin`, `archive` or `delete`
  capability. In v1, **Rename** works on both DSH and Pi; **Pin** and
  **archive** appear only where supported (DSH yes, Pi no); **Delete** is
  hidden for DSH connections because the current DSH helper (DSH 0.2.1-rc.2)
  offers archiving, not permanent deletion, while Pi keeps permanent Delete.
  More generally, for future harnesses or future DSH versions, each connection
  offers whatever actions its host advertises through capabilities.
- **New chat** always asks for a workspace first (section 8), even if the host
  has a recent workspace list.
- The list is cached so the last known list is readable offline; a refresh
  happens on focus and on reconnect.

---

## 7. Chat screen

The chat is a native, minimal chat UI rendering the normalized transcript from
the protocol:

- **User messages** keep the existing right-aligned bubble (Body text on the
  neutral `primaryContainer`); **assistant prose** is unlabelled Markdown in
  Body colours (`#202124` light / `#E8EAED` dark from v1.2; Success stays for
  real success markers). The renderer covers headings (ATX and setext),
  paragraphs, ordered and unordered lists (nested, with start numbers and task
  items), blockquotes, GFM pipe tables (per-column alignment, horizontally
  scrollable), horizontal rules, fenced code blocks with syntax colours, line
  numbers and Copy code, inline code, bold, italic, strikethrough, links,
  autolinks and bare URLs; unknown constructs stay literal. **Work details**
  follow DSH: all thinking/tool items of one assistant turn are grouped under
  exactly one
  collapsible `Work details` group with no boxes, and member rows appear only
  inside an expanded group. From v1.2 the header is DSH-style: while the turn
  runs it shows a live activity title derived from the current thinking/tool
  events (`Analyzing the request`, `Running commands`, `Calling tools`, and
  similar), and when the turn finishes it shows `Completed in <duration>` from
  the host's real turn timing. Stopped and failed turns show `Stopped` or
  `Failed` with no duration. Notices and errors are system items.
  From v1.3 the transcript **opens at the newest message and follows
  ChatGPT/Gemini scroll behaviour**: while the reader is at the bottom,
  appended or streamed content, active-run changes, keyboard/IME changes and
  rotation keep the newest entry pinned; while scrolled up, none of these
  scroll and the viewed messages keep their exact place (including when a
  burst of updates arrives). A small `Jump to latest` pill overlays the bottom
  of the transcript only while scrolled up and newer content has arrived since
  the bottom was last seen; tapping it scrolls to the latest and hides it, and
  returning to the bottom hides it too. Prompt submission (send or retry)
  always jumps to the latest. Reconnect history replacement preserves the
  scrolled-up position or stays pinned at the bottom. From v1.3, `agentUpdates`
  notices (below) render as collapsed expandable rows inline in the same
  transcript. The v1.3 additions are recorded in section 20.
- **Two chat-display settings** (device-local JSON, global across chats,
  defaults Detailed + On completion): `Work details` (Compact, Standard,
  Detailed, Verbose) and `When to Collapse Work Details` (On completion, On
  next message). Detailed/Standard/Compact control briefs and tool
  Arguments/Output; Verbose starts all groups and rows expanded and its header
  does not toggle. The group is the primary auto-collapse unit; collapsing it
  hides and resets its member rows.
- Streaming items update live as `assistant`, `thinking` and `tool` events
  arrive. History is the host's shared desktop history; opening a chat loads
  the transcript snapshot and subscribes to live events. Multiple devices
  (and the desktop) follow the same session live.
- Work details timing is real host data, never faked: live elapsed and
  `Completed in` use the `run` event `startedAt`/`endedAt` and the user item's
  start time; history and reconnects use the additive
  `turn: { startedAt, endedAt?, status }` block on the user message that starts
  the turn. Hosts omit `turn` when they cannot determine exact boundaries, so
  the app hides the duration for those turns. The live activity title needs no
  new host field because it is derived from the already-streamed
  thinking/tool events.
- A compact top bar shows chat title, connection and running/pending state; no
  decorative chrome. Opening a chat does not automatically raise the keyboard;
  tapping the composer does. From v1.3 the keyboard **never reopens by itself
  on app resume**: leaving the foreground (ON_PAUSE/ON_STOP) and coming back
  (ON_START/ON_RESUME, including the first resume of a recreated activity)
  clears text-entry focus and hides the IME in every window that can hold text
  focus (the app root and dialog/sheet windows). The draft, composer edit
  state and chat-list search text live outside focus state and survive; the
  next tap on a field focuses it and opens the keyboard as before.
- **Subagent and Agent Teams updates (v1.3)** appear as collapsed, expandable
  rows inline in the main conversation when the host advertises
  `agentUpdates`: a row header shows the host title, a `label · summary` line
  and a right-aligned status; tapping expands the full durable text plus
  `Members`/`Tasks` snapshots and keeps `Copy notice` available only while
  expanded. Rows never become Work details members. The details are in
  section 20.

### Message actions

- A compact **action row sits under each message** and is **symbol-only**: no
  visible text labels, exact accessibility descriptions. `Copy message` is
  under each user bubble and `Copy response` under each settled assistant
  message; **edit** and **retry** (`Edit message` / `Retry response`) appear
  only when the host advertises `editMessage` / `retryMessage` (and the message
  is of the matching kind: edit a user message, retry an assistant message).
  `Copy thought process` and `Copy tool output` appear only on an expanded
  settled member row; `Copy notice` / `Copy error` appear on system items.
  Actions never appear on a collapsed `Work details` group, a collapsed member
  row or streaming content.
- Fenced **code blocks** have their own symbol-only `Copy code` action in the
  block header; the composer Stop symbol (`Stop response`) replaces Send while
  a run is active.
- From v1.3 the **glyphs are sized like the surrounding text** while every
  action keeps its 48dp touch target, alignment, gating and exact
  accessibility label: Copy message/response/code/thought/tool/notice/error,
  Edit and Retry use a 16dp glyph; the composer's Add attachment, Send, Stop
  and Remove attachment use an 18dp glyph because their Material paths leave
  more internal padding beside the 14sp composer text. Navigation and other
  non-chat icons are unchanged.
- **Long-press** uses Android's native text selection on selected text; there
  is no custom long-press context menu replacing text selection.

### Composer

- One minimal floating input field, with a compact toolbar. No queue, no steer
  and no voice input.
- **Attachments:** images from gallery or camera and files from the file picker
  on both harnesses (section 9). Attached items show a preview and can be
  removed before sending; upload progress and failures are visible.
- A compact **model and thinking picker** sits near the composer, powered by the
  catalog from `hello` and refreshed by live `catalog` events; it is shown only
  when the host advertises `modelPicker` / `thinkingPicker`, and the selection
  is stored on the session with `session.setModel` / `session.setThinking`.
  From v1.1 the thinking picker lists only the levels valid for the selected
  model (the additive per-model `thinking` / `defaultThinking` fields, with the
  top-level catalog as the legacy fallback), resolves an invalid level to the
  model default or first level, hides the chip for a model with no levels, and
  never displays or sends an invalid level. From v1.2 the list is fully
  model-driven: each model's current levels come from the host's runtime
  source with arbitrary ids, labels and order preserved, the picker refreshes
  when the model catalog or the selected model changes, and known level sets
  are never hardcoded. DeepSeek Flash showing exactly Off/Low/High/Max is a
  result of that mechanism, not a special case.
- **Send** sends the prompt. While the assistant is working, **Stop** replaces
  Send; the user stops before sending anything else. There is no message
  queueing or steering. Send returns once the run is stopped or finished.
- Drafts persist per chat on the device.

### Delivery ticks

- For hosts that advertise `deliveryTicks` (Pi and DSH in v1.2):
  - **Sent** (one tick) appears at prefill start. Pi/local emits it when the
    message reaches the LLM engine after any prefill preparation such as model
    loading has finished and prefill has just begun; DSH/cloud does not expose
    the prefill boundary, so it emits Sent when the request is sent to the
    engine.
  - **Read** (two ticks) appears when prefill ends and the next stage begins:
    Pi/local emits it when prefill is done and the model starts thinking,
    calling a tool or answering with text; DSH/cloud approximates prefill
    completion with the first thinking, tool-calling or answering output.
  - Neither tick appears while a local model is loading into memory, and a
    long prefill shows only Sent.
  - Ticks never downgrade, are per run, and a restored transcript does not
    invent ticks the host cannot reconstruct.

### Approvals and questions

- Approvals and questions arrive as **thumb-height bottom sheets** over the
  chat, with the pending ones queued FIFO and a "N more waiting" indicator; a
  blocking request cannot be dismissed without deciding (a waiting banner
  reopens it). They can be answered from any attached device or the desktop;
  the first accepted answer settles the interaction and every device clears it.
- Supported kinds: confirm (allow/deny with host labels), choice, free text,
  editor content, and question batches (plan-review is a generic question
  batch). Host timeouts are shown and expired interactions are removed.
- A pending interaction is part of the session snapshot, so reconnecting or
  opening the chat shows it again with the decision ready.

---

## 8. New chat, workspaces, model and thinking

- **New chat always asks for a workspace.** The workspace picker lists known
  workspaces from the host and lets the user browse computer folders
  (`workspace.browse`), staying inside the host's allowed roots. The chosen
  folder becomes the session's workspace; there is no implicit default.
- The picker shows folder names and paths, allows going up/down, and cannot
  leave the allowed roots.
- Model and thinking choices come from the connection's catalog and are set on
  the session; the picker sits compactly near the composer in the chat. From
  v1.1, each model entry in `hello` may carry its own ordered `thinking` levels
  (an explicit empty list means no levels) and an optional `defaultThinking`;
  hosts validate and normalize the pair on `session.setThinking`,
  `session.setModel` and `sessions.create`. From v1.2, hosts derive each
  model's levels from the harness's own runtime picker source (DSH's model
  catalog; Pi's per-model reasoning/thinking map), preserve arbitrary
  ids/labels/order, refresh before `hello`/`/info` and on catalog or
  selected-model changes, and broadcast a full `catalog` replacement; session
  summaries are republished when a catalog refresh changes a model's valid
  levels. The app filters the picker to the selected model's current levels
  and falls back safely on older hosts or rejected changes.

---

## 9. Attachments and uploads

- **Images** (gallery or camera) and **general files** can be attached on both
  harnesses.
- Uploads use the authenticated multipart endpoint (`POST /agentlan/v1/upload`)
  with the session id; the resulting attachment ids are referenced in
  `session.prompt`.
- On **Pi**, general files are stored in a host-managed folder inside the chosen
  workspace and the model receives a path reference to the file (images are
  passed as image input). On **DSH**, uploads are stored by the DSH host and
  handed to DSH as attachments.
- Capability gating (`images`, `files`) hides or rejects disabled kinds with a
  clear message. Upload failures are shown on the composer and never silently
  dropped.

---

## 10. Pi sessions, DSH web UI and the desktop side

- **Pi:** live Pi sessions live under the AgentLAN Pi host. The host owns one
  Pi RPC child per live session, multiplexes all phones and the computer
  desktop page onto that session, stops idle children and resumes later. A
  **computer desktop page** (loopback-only web page served by the Pi host) is
  attached to the same host and uses the same protocol, so a run started on
  the computer appears live on the phone and vice versa. The standalone Pi
  terminal is **not** live-followed.
- **DSH:** DSH keeps its own web UI on the desktop and gains a **helper
  plugin**/host that exposes DSH sessions, history, prompts, approvals and
  questions through the AgentLAN protocol. The phone never embeds the DSH web
  UI; it renders native chat from normalized events.
- Both hosts: PIN auth with a mode-0600 PIN file, mDNS advertisement, private
  LAN peers only, loopback pairing/desktop interfaces restricted to loopback,
  default ports (DSH 3083, Pi 7691), and a pairing page/console output with the
  PIN and QR fields.

---

## 11. Notifications

- One Android **foreground service** connects to **every saved connection with
  alerts enabled** using `alerts.watch`, so approvals, questions, finished
  runs and errors still arrive while the app is in the background.
- Notification channels: approvals/questions (high importance), finished runs,
  and errors. A low-importance ongoing notification shows the alert service is
  connected.
- Every alert notification shows the **connection name**, **chat title**,
  **event kind**, and a **short preview** of the prompt or question. It never
  contains full transcripts, secrets or PINs.
- Tapping a notification opens the **exact chat with the decision ready**: the
  pending interaction sheet is shown for approvals/questions, or the chat at
  its current state for finished runs/errors.
- Pending interactions are resynced after every reconnect (`alerts.watch`
  snapshot) so nothing is lost offline. Per-connection alert toggles are in
  connection settings; notification permission is requested with a clear
  explanation, and a battery-optimization shortcut is offered when needed.
- Nothing is auto-sent from a notification. Answering an interaction happens in
  the sheet, not as a chat prompt.
- **Full background stop (v1.1):** removing AgentLAN from Android's Recents
  screen, or the explicit `Stop AgentLAN` action in Settings > Background or on
  the ongoing notification, stops the alert service and every watcher, withdraws
  all AgentLAN notifications, closes the in-app connection and marks background
  alerts stopped until AgentLAN is opened again. Back from the root and Home do
  **not** stop alerts. Reopening restores the chat list and restarts alerts for
  eligible connections; saved connections, PINs, drafts, cache and settings
  survive. Settings shows `Background alerts are running for N connections.`
  with the Stop button, or `Background alerts are off.` without it.

---

## 12. Offline behavior

- The **last opened chats stay readable** from a local cache while offline (or
  when the host is unreachable). Cached transcripts are read-only.
- **Drafts persist** per chat and survive app restarts.
- While offline, **Send is disabled** and nothing auto-sends when the
  connection returns. The user sends explicitly after reconnecting.
- Reconnecting refreshes the chat list, re-opens the visible chat (transcript,
  pending interactions, active run) and re-subscribes alerts; snapshots replace
  cached state. A clear offline banner/connection state is shown.

---

## 13. Theme and identity

- The app **follows the system theme** with a **manual override** (System,
  Light, Dark) in settings. All Material 3 colour roles are defined explicitly
  in both modes, so no baseline palette colour appears in cards, sheets,
  dialogs, menus or text fields.
- **v1.1 exact dual-mode palette** (the detailed token tables, role mapping and
  contrast matrix are in [v1.1-interaction-spec.md](v1.1-interaction-spec.md)
  section 2): **Light** uses page `#FFFFFF` with near-white surfaces `#F8F9FA`
  and `#F1F3F4`, Body `#202124`, Accent `#1967D2`, Success `#188038`, Error
  `#C5221F`, Subtle `#3C4043`, Muted `#80868B` and a neutral user bubble
  `#E8EAED`; **Dark** uses a pure black `#000000` page with neutral surfaces
  `#121214` and `#1E1F22`, Body `#E8EAED`, Accent `#8AB4F8`, Success `#81C995`,
  Error `#F28B82`, Subtle `#BDC1C6`, Muted `#80868B` and a neutral user bubble
  `#2A2B2E`. The user bubble is Body on the neutral `primaryContainer`
  (13.36:1 light / 11.75:1 dark); fenced code uses `codeBackground` with the
  exact keyword/string/function/variable/punctuation colours. Body reaches AAA
  in both modes; all other text tokens meet AA except the user-fixed light
  Muted `#80868B` (3.68:1 on white, used only for code line numbers/comments),
  and `outline` is a non-text boundary.
- **v1.2 colour changes (recorded in [theme.md](theme.md) section 7).**
  Assistant prose moves from Success to Body (`#202124`/`#E8EAED`); Success
  stays for real success markers (Connected label, expanded row `completed`
  status, Read tick, diff additions), while the checked task-list box is
  Accent. Delivery ticks are drawn inside the user bubble:
  Sent Subtle, Read Success, `Delivery failed` Error, with 3:1 non-text
  contrast on the bubble (light Success 4.16:1, which is why the ticks are
  glyphs rather than text). The Work details header is Accent only while live
  running; completed, stopped and failed headers are neutral Subtle and never
  Success/Error marked. Light and dark tokens, surfaces and the launcher icon
  are otherwise unchanged from v1.1.
- **v1.3 colour changes (recorded in [theme.md](theme.md) section 8).** v1.3
  adds no tokens, surfaces or palette changes: the light/dark v1.1 tokens
  remain. Agent update rows are unboxed with Body titles, Subtle summaries and
  status tones (Accent for running/claimed/in progress, Success for completed,
  Error for failed, Subtle for neutral states such as Staged, Pending or
  Stopped); the expanded body is Body text with Subtle `Members`/`Tasks`
  headings. The `Jump to latest` pill uses `surface` with a 3dp primary tonal
  elevation, a Body label and an Accent arrow; sandbox permissions use the
  ordinary Settings section colours (Accent heading, `surface` card, Subtle
  labels, Body values). Action glyph sizes changed, not colours.
- **v1.0 record:** the v1.0 green theme used the `#c8e3ce` page in light mode
  with `#0e1f14` text and deep green `#0b5d3b` actions, and a pure black dark
  page with mint `#c8e3ce` text; its token record is kept in
  [theme.md](theme.md) and is superseded by the v1.1 palette above.
- Neutral **AgentLAN** identity: name, icon and assets contain no DSH or Pi
  branding, no whale-girl icon and no copied app identity. The launcher icon is
  an original, locally generated monochrome lazy-robot glyph, packaged as an
  adaptive icon whose default is the dark-surface variant (mint `#57c896` on
  `#0b1a14`) with a themed monochrome layer; the light-surface alternative is
  kept in `assets/icon/` but is not wired because Android does not switch app
  icons with the system theme. The icon and its assets are unchanged in v1.1,
  v1.2 and v1.3.
  The chat surface is minimal and content-first, with accessible contrast and
  touch targets.

---

## 14. Security and privacy

- LAN only: hosts enforce a private-LAN peer guard; the app enforces the same
  address policy and rejects public and overlay addresses before any request.
- Hosts protect every endpoint except `/info` and `/login` with an HttpOnly,
  SameSite=Strict session cookie; login and general requests are rate limited;
  PIN comparison is constant time.
- PINs are stored in Android Keystore-backed storage; host PINs live in
  mode-0600 files. Neither PINs, cookies, nor uploaded content appear in logs
  or notification text.
- Pairing pages and the Pi desktop page are loopback-only. No credentials in
  URLs. No cloud calls.
- Workspace browsing, workspace selection and uploads stay inside the host's
  allowed roots, including symlink checks.

---

## 15. Platform and repository shape

- **Android app** (`app/`): package `dev.agentlan.mobile`, minSdk 29, targetSdk
  36, compileSdk 37, JDK 17, Jetpack Compose, OkHttp, kotlinx.serialization.
- **Hosts** (`hosts/`): Node 22 ESM, zero third-party dependencies.
  - `hosts/shared`: protocol validation/models, auth and session helpers, LAN
    peer guard, mDNS advertiser, WebSocket server, upload helpers, workspace
    browser, pairing URIs, logging redaction, tests (`node --test`).
  - `hosts/dsh`: DSH adapter and helper host (default port 3083), loopback
    pairing page, tests with DSH fixtures.
  - `hosts/pi`: Pi adapter/owner host (default port 7691), loopback desktop
    page and launcher, tests with a stub Pi process.
- **Verification** (`tools/`, `tests/`): fake harness fixtures, protocol
  client, conformance suite, device test artifacts.
- **Docs** (`docs/`, `README.md`, `THIRD_PARTY.md`): product brief, frozen host
  protocol, user/install/run/testing docs, adding-harness guide, attribution.
- **Scripts** (`scripts/`): development and build helpers.

---

## 16. Verification and test policy

- Host unit tests run with `node --test`; the shared package's tests include a
  contract check that the frozen protocol document matches the code.
- Hosts are tested with fixtures, not live harnesses: DSH tests use service
  fixtures/mocks and Pi tests use a stub Pi process. **No test loads a local
  LLM** or starts a real model.
- Android: JVM unit tests, Compose UI tests, lint, debug APK build, and
  instrumented runs on the testing phone with fake hosts.
- **Device tests may use DeepSeek Flash for DSH** (the operator supplies the
  DSH endpoint for a simple prompt). **A Pi local LLM may be loaded only after
  the machine owner gives explicit user approval** for that load; without
  approval the Pi local-model check is recorded as blocked. No one loads a
  local model without that approval.
- Artifacts and logs from verification must not contain PINs, cookies, tokens,
  private endpoints or full transcript dumps.
- Testing and installation must not restart the DSH web server or install into
  user DSH configuration without approval.

---

## 17. Settled decisions summary

| Area | Decision |
| --- | --- |
| Product | One LAN-only Android app replacing DSH Mobile and Pi Mobile |
| Harnesses in v1 | DSH and Pi; future harnesses via capability/adapter model with clear "not supported yet" |
| Identity | Neutral AgentLAN name and original generated monochrome lazy-robot icon (dark-surface default, themed layer); no DSH or Pi branding; no DSH web view |
| Connections | Flat named LAN address+port entries; auto-detect DSH/Pi; add via Wi-Fi discovery, typed address+PIN, or QR where offered |
| Launch | Chat list opens on launch for the last-used connection; connect screen when no connections exist |
| Chat list | Active connection's chats only; search titles and message text |
| Rename / delete | Rename on both DSH and Pi; Delete only where the host advertises it (Pi yes in v1; hidden for DSH, whose helper offers archive, not permanent delete). Each connection offers the chat actions its host advertises through capabilities. |
| Pin / archive | Only where supported: DSH yes, Pi no |
| New chat | Always asks for a workspace; can browse computer folders |
| Model / thinking | Compact picker near the composer, from host catalog, capability-gated; v1.1: per-model thinking levels with fallback and a hidden chip for no-level models; v1.2: fully model-driven from each model's runtime-advertised levels, arbitrary ids/labels/order preserved, live `catalog` refresh, no hardcoded sets (DS Flash's Off/Low/High/Max follows from the mechanism) |
| Attachments | Images (gallery/camera) and files on both; Pi general files go into the chosen workspace |
| While working | Stop replaces Send; no queue/steer; no voice |
| Keyboard resume (v1.3) | The keyboard opens only on user request: ON_PAUSE/ON_STOP and ON_START/ON_RESUME clear text-entry focus and hide the IME in the app root and dialog/sheet windows, including the first resume of a recreated activity; draft, edit state and chat-list search survive; tapping a field reopens the keyboard |
| Chat scrolling (v1.3) | ChatGPT/Gemini behaviour: open at the bottom; pinned while at the bottom (appends, streaming, active-run/outcome changes, IME changes, rotation); scrolled-up content never moves when new content arrives; `Jump to latest` pill only when scrolled up with unseen content (tap scrolls to latest, hides at the bottom); prompt submit always jumps to the latest; reconnect keeps the place or pins |
| Chat action sizing (v1.3) | Content glyphs 16dp (Copy message/response/code/thought/tool/notice/error, Edit, Retry); composer glyphs 18dp (Add attachment, Send, Stop, Remove attachment); 48dp touch targets, alignment, gating and labels unchanged |
| Sandbox permissions (v1.3) | Read-only Settings section for the active host: `Host default for new chats on <name>`, Mode, Approval, Preset, Workspace root and host labels/ids verbatim; `Not supported by this host` for hosts without the capability (Pi); unavailable/offline/connecting states; updates live from `hello`/`catalog` without reconnect; no edit control in any state; `/info` carries only the flag |
| Agent updates (v1.3) | DSH subagent and Agent Teams updates as collapsed expandable inline rows when `agentUpdates` is advertised: title, `label · summary`, status; tap expands full durable text plus Members/Tasks and Copy notice only while expanded; top-level transcript items, never Work details members; start collapsed on history/reconnect; live rows arrive collapsed; Pi and plain-notice fallback |
| Message actions | v1.1: symbol-only with accessibility labels; Copy message/response, Copy code, Copy thought/tool/notice/error, Edit message/Retry response only where supported, composer Stop response; no actions on collapsed groups, collapsed member rows or streaming content; code-block copy; long-press = Android text selection; v1.3: content glyphs 16dp, composer glyphs 18dp, 48dp touch targets kept |
| Chat presentation (v1.1) | DSH style: user right-aligned bubble; unlabelled assistant Markdown (Success in v1.1, Body from v1.2; complete Markdown from v1.2); one collapsible no-box `Work details` group per assistant turn; two chat-display settings (Work details Compact/Standard/Detailed/Verbose, default Detailed; When to Collapse Work Details On completion/On next message, default On completion) |
| Markdown and assistant text (v1.2) | Complete Markdown: ATX/setext headings, ordered/unordered/nested/task lists, blockquotes, GFM tables with column alignment (horizontal scroll), horizontal rules, fenced code with gutter + syntax colours + Copy code, inline code, bold/italic/strikethrough, links/autolinks; assistant prose uses Body `#202124`/`#E8EAED`; Success stays for real status markers |
| Work details timing (v1.2) | DSH-style header: live activity title while running, `Completed in <duration>` when finished (from real host timing), `Stopped`/`Failed` without duration otherwise; live timing from exact `run` startedAt/endedAt plus the user item's turn start, reconnect/history from the additive `turn: {startedAt, endedAt?, status}` block on the user item; hosts omit unknown timing instead of faking it; no new host activity field (title derived from live thinking/tool events). Running header uses Accent; completed/stopped/failed headers are neutral Subtle |
| Connection reliability (v1.2) | DSH live reload must replace the helper and its shared toolkit together: the installer links both `@agentlan/host-shared` and `@agentlan/dsh-host`, refreshes shared mtimes and touches a profile marker; it never restarts DSH. The agent never restarts user hosts. Refused connection means nothing is listening: start/repair the AgentLAN host (old dsh-mobile/pi-mobile servers are separate), then Retry. Host-side v1.2 changes load after a reload/restart |
| Stability and latency (v1.2) | Cache-first DSH host info removes a redundant session list per chat open (large-chat host open −56.7% to −98.8% depending on history size); app large-chat open −41% with JSON decode off the main thread; foreground recovery after offline ~4× faster; duplicate cached loads/opens removed (one per connection epoch); bounded Markdown parse cache; lazy cold-start init. Limits: DSH list ~1.4–1.6 s, huge cold open ~1.8 s, scroll jank comparable to v1.1 |
| Nearby devices (v1.1) | Android 13+: in-app rationale then system NEARBY_WIFI_DEVICES dialog (`neverForLocation`), deny/permanent-deny banners, Settings status/actions, auto-discovery on connect, discovered host prefills the manual PIN sheet; manual and QR never need the permission |
| Background stop (v1.1) | Recents swipe or explicit `Stop AgentLAN` (Settings > Background and ongoing notification) fully stops the service, watchers and all AgentLAN notifications; Back/Home do not; reopening restores alerts; persisted data survives |
| Delivery ticks (v1.2) | Pi/local exact: Sent at prefill start after any model loading, Read at prefill end and thinking/tool/answering start, neither while the model loads into memory. DSH/cloud approximation: Sent when the request is sent to the engine, Read at the first thinking/tool/answering output |
| Approvals/questions | Thumb-height sheets; any client may answer; first accepted answer settles; pending resync |
| Notifications | Every alert-enabled connection; connection + chat + event kind + short preview; tap opens the exact chat with the decision ready; v1.1 adds the ongoing `Stop AgentLAN` action and complete withdrawal on stop |
| Offline | Last opened chats readable; drafts persist; Send disabled; nothing auto-sends |
| Theme | Follows system with manual override; v1.1 exact dual-mode palette: light page `#FFFFFF` with near-white surfaces and Body `#202124`, Accent `#1967D2`, Success `#188038`; dark pure black `#000000` with Body `#E8EAED`, Accent `#8AB4F8`, Success `#81C995`; all Material 3 roles defined; Body at AAA; v1.2: assistant prose uses Body (not Success), ticks use Subtle/Success/Error inside the bubble, Work details header Accent only while running and neutral Subtle otherwise; v1.3 adds no tokens: agent update rows use Body/Subtle with Accent/Success/Error/Subtle status tones and the Jump to latest pill uses `surface` with a 3dp primary tonal elevation (mappings in theme.md sections 7 and 8); v1.0 used mint `#c8e3ce` and light deep green `#0b5d3b` and is kept as the v1.0 record in theme.md |
| Desktop side | DSH web UI kept + helper plugin; Pi desktop page attached to the Pi host; standalone Pi terminal not live-followed |
| Pi sessions | Live under the AgentLAN Pi host, one RPC child per live session, multiplexed, idle stop/resume |
| Device tests | DeepSeek Flash for DSH allowed for device tests when the operator supplies the endpoint; Pi local LLM only after explicit user approval from the machine owner |
| Deliverables | Android app, shared host package, DSH host, Pi host + launcher, verification fixtures, docs, adding-harness guide, third-party attribution, clean publication tree |

---

## 18. v1.1 additions (settled)

v1.1 changes the user-visible behaviour below. The exact values, copy, states
and acceptance checks are in the
[v1.1 interaction specification](v1.1-interaction-spec.md); this section records
the settled product decisions.

- **Exact dual-mode palette.** Light mode moves to a white page `#FFFFFF` with
  neutral near-white surfaces (`#F8F9FA`, `#F1F3F4`); dark mode keeps the pure
  black `#000000` page with neutral surfaces (`#121214`, `#1E1F22`). Body
  `#202124`/`#E8EAED`, Accent `#1967D2`/`#8AB4F8`, Success `#188038`/`#81C995`,
  Error `#C5221F`/`#F28B82`, Subtle `#3C4043`/`#BDC1C6`, Muted `#80868B` in
  both modes, and the five exact code token colours replace the v1.0 green
  tokens. Assistant prose uses Success; the user bubble stays right-aligned on
  the neutral `primaryContainer` with Body text. The monochrome launcher icon
  is unchanged.
- **DSH-style chat and Work details.** User messages keep the right-aligned
  bubble; assistant prose is unlabelled Success Markdown. All thinking/tool
  items of one assistant turn are grouped under exactly one collapsible
  `Work details` group with no boxes, and member rows that exist only inside an
  expanded group. `Work details` defaults to **Detailed** and `When to Collapse
  Work Details` defaults to **On completion**; both are device-local settings
  under Settings > Chat display. The group is the primary auto-collapse unit;
  On next message collapses the previous group when the next prompt is sent;
  Verbose does not auto-collapse and its header does not toggle.
- **Symbol-only chat actions.** Copy, code copy, thought/tool copy, notice/error
  copy, edit, retry and the composer stop are symbol-only buttons with exact
  accessibility labels and no visible text, shown only when their content is
  fully shown/settled and never on a collapsed group or row or streaming
  content.
- **First-run nearby-device permission and auto-discovery.** Android 13+ shows a
  rationale before the `NEARBY_WIFI_DEVICES` system request
  (`neverForLocation`; no location access), handles deny and permanent deny with
  inline banners and Settings recovery, auto-starts discovery while the connect
  screen is active, and keeps manual address/PIN and QR pairing fully available
  in every permission state. Tapping a discovered host prefills the manual PIN
  sheet. Android 10-12 needs no nearby permission. Hosts advertise on the
  private LAN interfaces and exclude overlay/CGNAT routes.
- **Full background shutdown.** Removing AgentLAN from Recents, or the explicit
  `Stop AgentLAN` action (Settings > Background and the ongoing notification),
  stops the alert service, watchers/reconnects and all AgentLAN notifications
  and keeps background work stopped until the app is opened again. Back from
  the root and Home do not stop alerts. Reopening restores the chat list and
  alerts; saved connections, PINs, drafts, cache and settings are untouched.
- **Model-specific thinking levels.** `hello.models[]` gains optional
  `thinking` (ordered `{id,label}` list; `[]` means none) and
  `defaultThinking`; the top-level catalog remains for older clients. Hosts
  validate `session.setThinking` and normalize `session.setModel` /
  `sessions.create` to a valid pair. The app lists only the current model's
  levels, falls back keep/default/first/none, hides the Thinking chip for a
  model with no levels and never displays or sends an invalid level.
- **Version and release.** The app is version 1.1 (`versionCode` 3); the public
  release adds `AgentLAN-v1.1.apk` with a SHA-256 checksum on the existing
  repository, signed with the same release key as v1.0 so it installs as an
  update. The v1.0 release, artifacts and history are preserved.
- **Verification limitation recorded for v1.1.** The daily phone was
  unavailable; all device checks ran on the ASUS Android 15 testing phone with
  fake DSH/Pi hosts and no local models. Items not covered live are listed in
  the root README and [testing.md](testing.md) section 5.2; automated tests
  cover them.

---

## 19. v1.2 additions (settled)

v1.2 changes the user-visible behaviour below. The token values are in
[theme.md](theme.md) section 7; the wire additions are in
[host-protocol.md](host-protocol.md) and the adapter guide; the v1.2
verification record is in [testing.md](testing.md) section 5.2 and
[verification/README.md](verification/README.md).

- **Neutral assistant text and complete Markdown.** Assistant prose is
  unlabelled Markdown in Body colours (`#202124` light / `#E8EAED` dark);
  Success stays for real success markers. The renderer adds GFM pipe tables
  with per-column alignment and horizontal scrolling, nested ordered/unordered
  lists with start numbers and task items, blockquotes, horizontal rules,
  ATX/setext headings, tilde fences, strikethrough, triple emphasis, backslash
  escapes, multi-backtick code spans, links with titles, autolinks and bare
  URLs; unknown constructs stay literal. Fenced code keeps its language label,
  line-number gutter, five token colours and symbol-only Copy code.
- **Delivery ticks for local and cloud hosts.** One tick (`Sent`), two ticks
  (`Read`) and an exclamation (`Delivery failed`) are drawn inside the user
  bubble at its bottom-right. Pi/local keeps the exact semantics: Sent when the
  message reaches the engine after any prefill preparation such as model
  loading (prefill start), Read when prefill ends and the model starts
  thinking, calling a tool or answering, and no tick while the model loads into
  memory. DSH/cloud does not expose the prefill boundary, so Sent is emitted
  when the request is sent to the engine and Read at the first thinking,
  tool-calling or answering output (approximating prefill completion). Ticks
  appear only when the host advertises `deliveryTicks`; per run at most one of
  each, never downgraded, and a restored transcript shows only delivery state
  the host can reconstruct.
- **DSH-style Work details headers.** While a turn runs the single collapsible
  group header shows a live activity title derived from the current
  thinking/tool events (`Analyzing the request`, `Running commands`, `Reading
  files/images`, `Writing/Editing files`, `Searching code`, `Running code`,
  `Searching the web`, `Visiting web pages`, `Coordinating subagents`,
  `Updating the plan`, `Waiting for your action`, `Calling tools`); when it
  finishes it shows `Completed in <duration>` from the host's real turn timing
  (DSH `turn/start` to `turn/end`, Pi run start/end, or persisted message
  timestamps for reloaded history); stopped/error turns show `Stopped`/`Failed`
  without a duration. The duration requires status `finished` and both real
  timestamps, uses `max(1000, endedAt - startedAt)` and hours/minutes/seconds
  with seconds always shown. Live timing uses `run` `startedAt`/terminal
  `endedAt` and the user item's turn start; reconnect and history use the
  additive `turn: { startedAt, endedAt?, status }` block on the user message
  that starts the turn. Hosts omit `turn` when they cannot determine real
  timing; the app never fakes a duration. There is no separate group status
  label; the header is Accent only while live running and neutral Subtle when
  completed, stopped or failed.
- **Model-driven thinking levels.** Hosts derive each model's levels from the
  harness's own runtime source: DSH's model catalog (efforts with ids, names
  and order; a model without reasoning gets `[]`) and Pi's per-model
  `thinkingLevelMap` / explicit lists with Pi's support rules and a probed
  fallback. Arbitrary ids, labels and order pass through `hello` and the
  additive connection-wide `catalog` event (full replacement of models,
  thinking, optional defaults and complete capabilities, no session); the
  catalog refreshes before `hello`/`/info`, on provider/settings/credentials
  or selected-model changes, and catalog changes republish affected session
  summaries. The app replaces the live catalog without reconnecting, keeps the
  selected model's own levels, resolves an invalid level to the model default
  or first level, and hides the Thinking chip for a model with no levels.
  Level sets are never hardcoded by model or provider name; DeepSeek Flash
  shows exactly Off/Low/High/Max because that is what the DSH runtime
  advertises for that model.
- **Host-refused connection fix.** DSH's live reload split the linked helper:
  it watched `hosts/dsh` but not the sibling `hosts/shared`, so updating host
  code could leave the helper enabled with no listener and the phone correctly
  reported "The host refused the connection". The DSH installer now links
  `@agentlan/host-shared` into the profile as well, refreshes shared mtimes and
  updates a timestamped marker in `cordis.patch.yml`, so a running DSH
  reconciles and reloads both module trees; it never restarts DSH. The Pi
  AgentLAN host (7691) must be running; the old pi-mobile (7690) and dsh-mobile
  (3081/3082) servers are separate services and do not serve AgentLAN. The
  install guide has a refused-connection troubleshooting section. After
  updating host code, reload the DSH helper with the installer (restart `dsh
  web` once only if the helper does not return; that ends active DSH sessions)
  and stop/start the AgentLAN Pi host; the v1.2 host-side delivery ticks, turn
  timing, runtime thinking catalog and the v1.1 mDNS binding load only after
  that reload/restart.
- **Stability and latency.** The DSH host's `getInfo` is cache-first, removing
  a redundant full session list from every chat open; `sessions.open` dropped
  from 2730.7 to 1183.7 ms for a 1997-item chat, 2239.0 to 794.7 ms for 845
  items and 1470.7 to 17.4 ms for 27 items, while `sessions.list` stays
  ~1.4–1.6 s. In the app, large-transcript JSON decode runs off the main
  thread (DSH 1997-item first open 3099 to 1818 ms, −41%), a foreground return
  retries an offline backoff immediately (recovery after the host comes back
  1.92 to 0.48 s, ~4×), cached loads and opens/refreshes run once per
  connection epoch, live items upsert incrementally, the Markdown parser has a
  bounded LRU cache (17 main-thread parses >1 ms on re-scroll to 0), and cold
  start initializes heavy singletons lazily (median 470 to 451 ms in the
  measurement run, 480 ms on the final build, warm ~40–47 ms). Scroll jank is
  comparable to v1.1 and unchanged within device noise. Remaining gaps: DSH
  `sessions.list` still ~1.4–1.6 s, a huge DSH chat cold open still ~1.8 s,
  Compose layout/frame scheduling dominates scroll cost, and the
  network-return callback is not device-measured.
- **Version and release.** The app is version 1.2 (`versionCode` 4); the public
  release adds `AgentLAN-v1.2.apk` with a SHA-256 checksum on the existing
  repository, signed with the same release key as v1.0 and v1.1 so it installs
  as an update. `RELEASE-NOTES.md` lists the v1.2 changes in short bullets;
  v1.0 and v1.1 releases, artifacts and history are preserved.
- **Verification limitation recorded for v1.2.** The daily phone was
  unavailable; all device checks ran on the ASUS Android 15 testing phone. The
  device-verified artifact is the debug build (final `versionName` 1.2,
  `versionCode` 4); the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging and launcher-layer checks. Real
  DSH and Pi hosts were connected and real chats opened read-only, with no
  prompt sent to a live session and no model or thinking selection changed;
  ticks, synthetic unseen models/catalog refresh and live/stopped/failed Work
  details ran against protocol-faithful fixture hosts with no local or cloud
  model loaded. The first-run nearby rationale and the notification-shade
  `Stop AgentLAN` action were not re-exercised on v1.2 (automated tests cover
  them); a Markdown link was rendered but not tapped. Details and the full
  list are in the root README and [testing.md](testing.md) section 5.2.

---

## 20. v1.3 additions (settled)

v1.3 changes the user-visible behaviour below. The token values are in
[theme.md](theme.md) section 8; the wire additions are in
[host-protocol.md](host-protocol.md) sections 8.8 and 8.9 and the adapter
guide; the v1.3 verification record is in [testing.md](testing.md) section 5.1
and [verification/README.md](verification/README.md).

- **Keyboard resume guard.** The soft keyboard opens only when the user taps a
  text field. Lifecycle changes ON_PAUSE, ON_STOP, ON_START and ON_RESUME
  (including the first resume of a recreated activity) clear text-entry focus
  and hide the IME in the app root and in dialog/sheet windows, so returning
  from another app never reopens the keyboard. Drafts, composer edit state and
  chat-list search text are not stored in focus state and survive; the next
  tap focuses the field and opens the keyboard. Opening a chat does not raise
  the keyboard.
- **Chat scrolling and Jump to latest.** The transcript opens at the bottom.
  A pure policy defines the newest-content marker, at-bottom detection (the
  list cannot scroll forward, or the newest entry is fully visible including
  the 8dp bottom content padding), the follow-latest decision and the
  Jump-to-latest visibility rule. While at the bottom, appended and streamed
  content, active-run/run-outcome changes, IME inset changes and rotation keep
  the newest entry pinned; while scrolled up none of these scroll, and the
  viewed messages keep their exact positions and bounds (bulk and
  frame-by-frame updates included). The small `Jump to latest` pill (48dp
  touch target, downward arrow and label, `surface` with 3dp primary tonal
  elevation) overlays the bottom of the transcript only while scrolled up and
  the current content marker differs from the marker last acknowledged at the
  bottom. Tapping it scrolls to the latest and hides it; returning to the
  bottom manually acknowledges the content and hides it. Prompt submission
  (send or retry accepted) always jumps to the latest. A reconnect that
  replaces history keeps a scrolled-up position or keeps an at-bottom chat
  pinned; the acknowledged marker and initial-scroll state are saveable across
  recreation.
- **Action glyph sizing.** Chat action symbols read at text size while every
  action keeps its 48dp touch target, placement, capability gating and exact
  accessibility label: content actions (Copy message/response/code/thought/
  tool/notice/error, Edit, Retry) use a 16dp glyph; composer actions (Add
  attachment, Send, Stop, Remove attachment) use an 18dp glyph because their
  Material paths leave more internal padding beside the 14sp composer text.
  `ic_stop.xml` draws a 14x14 rounded square in the 24dp viewport so the 18dp
  Stop box keeps a text-sized ink square. The top-bar Back arrow, delivery
  ticks, Work details chevrons, the Jump to latest arrow, the camera close and
  all non-chat icons are unchanged.
- **Read-only sandbox permissions.** DSH's helper reads DSH's own permission
  policy and reports it additively: `capabilities.sandboxPolicy` (the 19th
  capability key), `hello.sandbox` (host default for new sessions) with the
  selectable `presets` list, `SessionSummary.sandbox` (effective session
  policy) and `catalog.sandbox` (live host-default replacement; omitted keeps
  and `null` clears). `/info` carries only the capability flag and never the
  policy. The model has `mode` (required), optional `modeLabel`,
  `workspaceRoot`, `approval`, `approvalLabel`, `preset`, `presetLabel`,
  `presets`, and `editable` (always false in v1.3; no host sets it true and
  there is no setter command). DSH sends file-effect and approval policy only
  (no network field). The app's Settings `Sandbox permissions` section (between
  Alerts and Background) maps the active connection phase: supported hosts
  show `Host default for new chats on <name>`, Mode, Approval, Preset,
  Workspace root and the host's labels/ids verbatim followed by `Read-only.
  Sandbox permissions are controlled by the host.`; capability false (Pi)
  shows `Not supported by this host` / `This host does not report sandbox
  permissions.`; capability true without a valid policy shows `Sandbox
  permissions unavailable`; offline, connecting and no-active-connection
  states have their own messages. `editable: true` is still rendered read-only
  with no edit control. The display updates live from `hello`/`catalog`
  changes without reconnecting and never exposes editing.
- **Collapsed expandable subagent and Agent Teams updates.** The shared
  protocol adds `capabilities.agentUpdates` (the 20th key) and an optional
  `agentUpdate` payload on `notice` transcript items (`family`, `type`,
  `title`, optional `label`, `summary`, `status`, `statusLabel`, `actor`,
  `team`, `task`, `members`, `tasks`, turn/group/order/startedAt timing). The
  DSH helper folds the main session's durable log into those rows: Agent Teams
  member reports and plan notices, `agent_teams_create` team cards (with
  `Members` and `Tasks`), `subagent-settled` settlements, native
  `agent-message` relays and `team-message` peer messages, with stable
  `update_<seq>` ids and live/history/reconnect parity. Only notices with the
  payload on a host advertising `agentUpdates` render as the new collapsed row;
  plain notices and old hosts keep the existing notice card. The row is
  unboxed: an 18dp disclosure chevron, the host title (one line), a
  `label · summary` line (host summary or first detail line), right-aligned
  status (host `statusLabel` or a readable token; Accent for active, Success
  for completed, Error for failed, Subtle otherwise) and a 48dp header; no
  content actions while collapsed. Tapping expands the full selectable durable
  text inline plus `Members` and `Tasks` snapshots and the existing `Copy
  notice` action. Rows are top-level transcript items and never Work details
  members; expansion is held per chat view, survives scroll/recomposition and
  live additions, starts collapsed on history/reconnect and resets on session
  change. Agent update rows share the transcript scroll policy.
- **Version and release.** The app is version 1.3 (`versionCode` 5); the public
  release adds `AgentLAN-v1.3.apk` with a SHA-256 checksum on the existing
  repository, signed with the same release key as v1.2, v1.1 and v1.0 so it
  installs as an update. `RELEASE-NOTES.md` lists the v1.3 changes in short
  bullets; v1.2, v1.1 and v1.0 releases, artifacts and history are preserved.
- **Verification limitation recorded for v1.3.** The daily phone was
  unavailable; all device checks ran on the ASUS Android 15 testing phone. The
  device-verified artifact is the debug build (final `versionName` 1.3,
  `versionCode` 5); the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging and launcher-layer checks. Real
  DSH and Pi hosts were connected and real chats opened read-only, with no
  prompt sent to a live session and no model or thinking selection changed;
  sending, live updates, the host-policy change and the control states ran
  against protocol-faithful fixture hosts with no local or cloud model loaded.
  Streaming and the expandable-row edge cases were covered by on-device
  instrumented tests. The first-run nearby rationale, the notification-shade
  `Stop AgentLAN` action and tapping a rendered Markdown link were not
  re-exercised on v1.3 (unchanged from v1.2; automated tests cover them).
  Details and the full list are in the root README and
  [testing.md](testing.md) section 5.1.
