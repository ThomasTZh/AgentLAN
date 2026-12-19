# AgentLAN Product Brief (settled v1)

Status: **settled**. This brief records the product decisions that AgentLAN v1
implements. The wire mechanics are defined by
[`docs/host-protocol.md`](host-protocol.md); this brief describes what the
product is and how it must behave for the user. If a detail here and the
protocol document ever disagree on transport or message mechanics, the protocol
document governs; on user-visible behavior this brief governs.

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

- User messages as bubbles; assistant prose as Markdown; collapsible thinking
  blocks; tool cards with streamed output; notices and errors as system items.
- Streaming items update live as `assistant`, `thinking` and `tool` events
  arrive. History is the host's shared desktop history; opening a chat loads
  the transcript snapshot and subscribes to live events. Multiple devices
  (and the desktop) follow the same session live.
- A compact top bar shows chat title, connection and running/pending state; no
  decorative chrome. Opening a chat does not automatically raise the keyboard;
  tapping the composer does.

### Message actions

- A compact **action row sits under each message**: copy is always available;
  **edit** and **retry** appear only when the host advertises `editMessage` /
  `retryMessage` (and the message is of the matching kind: edit a user message,
  retry an assistant message).
- Fenced **code blocks** have their own copy action.
- **Long-press** uses Android's native text selection on selected text; there
  is no custom long-press context menu replacing text selection.

### Composer

- One minimal floating input field, with a compact toolbar. No queue, no steer
  and no voice input.
- **Attachments:** images from gallery or camera and files from the file picker
  on both harnesses (section 9). Attached items show a preview and can be
  removed before sending; upload progress and failures are visible.
- A compact **model and thinking picker** sits near the composer, powered by the
  catalog from `hello`; it is shown only when the host advertises
  `modelPicker` / `thinkingPicker`, and the selection is stored on the session
  with `session.setModel` / `session.setThinking`.
- **Send** sends the prompt. While the assistant is working, **Stop** replaces
  Send; the user stops before sending anything else. There is no message
  queueing or steering. Send returns once the run is stopped or finished.
- Drafts persist per chat on the device.

### Pi delivery ticks

- For hosts that advertise `deliveryTicks` (Pi):
  - **Sent** (one tick) appears when the engine/provider request starts
    (prefill start).
  - **Read** (two ticks) appears when prefill ends and the model starts
    thinking, calling a tool or answering with text.
  - Neither tick appears while the model is loading into memory.
  - Ticks never downgrade, and a restored transcript does not invent ticks the
    host cannot reconstruct.
- DSH does not show delivery ticks (`deliveryTicks: false`).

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
  the session; the picker sits compactly near the composer in the chat.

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
- **Dark theme:** pure black `#000000` page with mint `#c8e3ce` primary text
  and accent (15.33:1); secondary text `#b7d4c1`; green-tinted surfaces
  `#0b100d` and `#141c17`; filled actions use near-black `#00210f` on mint.
- **Light theme:** page background `#c8e3ce` with near-black `#0e1f14` text
  and a deep green `#0b5d3b` accent; cards `#f2f9f3` and chips/code `#dcede0`.
- Text tokens meet WCAG AA in both modes, and primary text reaches AAA; the
  full token table and contrast matrix are in [theme.md](theme.md).
- Neutral **AgentLAN** identity: name, icon and assets contain no DSH or Pi
  branding, no whale-girl icon and no copied app identity. The launcher icon is
  an original, locally generated monochrome lazy-robot glyph, packaged as an
  adaptive icon whose default is the dark-surface variant (mint `#57c896` on
  `#0b1a14`) with a themed monochrome layer; the light-surface alternative is
  kept in `assets/icon/` but is not wired because Android does not switch app
  icons with the system theme. The chat surface is minimal and content-first,
  with accessible contrast and touch targets.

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
| Model / thinking | Compact picker near the composer, from host catalog, capability-gated |
| Attachments | Images (gallery/camera) and files on both; Pi general files go into the chosen workspace |
| While working | Stop replaces Send; no queue/steer; no voice |
| Message actions | Copy under every message; edit/retry only where supported; code-block copy; long-press = Android text selection |
| Pi ticks | Sent at engine/prefill start; Read at prefill end and thinking/tool/answering start; neither while the model loads into memory |
| Approvals/questions | Thumb-height sheets; any client may answer; first accepted answer settles; pending resync |
| Notifications | Every alert-enabled connection; connection + chat + event kind + short preview; tap opens the exact chat with the decision ready |
| Offline | Last opened chats readable; drafts persist; Send disabled; nothing auto-sends |
| Theme | Follows system with manual override; dark pure black `#000000` + mint `#c8e3ce`; light `#c8e3ce` + deep green `#0b5d3b`; all Material 3 roles defined; text at WCAG AA, primary at AAA |
| Desktop side | DSH web UI kept + helper plugin; Pi desktop page attached to the Pi host; standalone Pi terminal not live-followed |
| Pi sessions | Live under the AgentLAN Pi host, one RPC child per live session, multiplexed, idle stop/resume |
| Device tests | DeepSeek Flash for DSH allowed for device tests when the operator supplies the endpoint; Pi local LLM only after explicit user approval from the machine owner |
| Deliverables | Android app, shared host package, DSH host, Pi host + launcher, verification fixtures, docs, adding-harness guide, third-party attribution, clean publication tree |
