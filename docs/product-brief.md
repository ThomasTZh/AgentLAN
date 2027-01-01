# AgentLAN Product Brief (settled v1)

Status: **settled**. This brief records the product decisions that AgentLAN v1
implements, followed by the settled **v1.1 additions** in section 18, the
**v1.2 additions** in section 19, the **v1.3 additions** in section 20, the
**v1.4 additions** in section 21, the **v1.5 additions** in section 22, the
**v1.5.1 additions** in section 23, the **v1.5.2 additions** in section 24, the
**v1.6 DSH 0.4 additions** in section 25, and the **v1.6.1 additions**
in section 26. The wire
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
- No message queue, steer or follow-up while a run is active in v1, and no voice
  input or voice chat. Stop before Send. (v1.6.1 adds opt-in, capability-gated
  queue/steer follow-ups and changes the Send/Stop composer matrix; see
  section 26. Voice remains out of scope.)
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
- **Local-network access (v1.5):** the app targets Android 17 (API 37) and
  declares `ACCESS_LOCAL_NETWORK`. On Android 17+ the first time the connect
  screen is active, an in-app `Allow local network access` rationale appears
  first and `Allow` opens the system `ACCESS_LOCAL_NETWORK` request (`Not now`
  launches no request); a denial shows an inline banner
  `Local network access is off. Allow it to connect to AgentLAN hosts on your
  Wi-Fi.` with `Allow local network` (which re-shows the rationale) or
  `Open settings` after a permanent denial, and Settings has a Local network
  section with the same status and actions. Discovery is gated on the
  permission, manual entry and QR pairing open the audience first, and a cold
  start with saved hosts but no permission opens the connect screen with
  guidance instead of timing out. Android 10-16 shows `No local-network
  permission is needed on this Android version.` and no local-network prompt.
- **Nearby-device permission (v1.1):** on Android 13+ the first time the
  connect screen is active (after local network access is allowed on Android
  17+), an in-app rationale explains the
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
  hidden for DSH connections because the current DSH helper (DSH 0.4.0-rc.2)
  offers archiving, not permanent deletion, while Pi keeps permanent Delete.
  More generally, for future harnesses or future DSH versions, each connection
  offers whatever actions its host advertises through capabilities.
- **New chat** always asks for a workspace first (section 8), even if the host
  has a recent workspace list.
- **Working state (v1.5):** a row shows `Working` only while a live run is
  confirmed. A terminal run event (finished, stopped, error) settles the row
  even when the host summary still carries `running`, a history load or
  reconnect uses the host's `activeRun` rather than the summary flag, a cached
  list never confirms `Working`, a late stale summary cannot rekindle it
  until a fresh refresh, and the list refreshes on focus and on returning from
  a chat. The DSH host settles on `turn/end`, broadcasts the corrected
  summary, and reconstructs an `activeRun` from a durable open turn only when
  the live agent is actually running.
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
  numbers and Copy code (from v1.5.1 each logical code line is its own row
  with its own aligned gutter number, a soft-wrapped line keeps its number on
  its first visual row and continuation rows carry none, a blank logical line
  keeps its full numbered row, and the gutter is excluded from selection and
  copying; section 23), inline code, bold, italic, strikethrough, links,
  autolinks and bare URLs; unknown constructs stay literal. **Work details**
  follow DSH: all thinking/tool items of one assistant turn are grouped under
  exactly one
  collapsible `Work details` group with no boxes, and member rows appear only
  inside an expanded group. From v1.2 the header is DSH-style: while the turn
  runs it shows a live activity title derived from the current thinking/tool
  events (`Analyzing the request`, `Running commands`, `Calling tools`, and
  similar), and when the turn finishes it shows `Completed in <duration>` from
  the host's real turn timing. Stopped and failed turns show `Stopped` or
  `Failed` with no duration. Notices and errors are system items. v1.6.1
  revises the grouping: work items of a turn form multiple chronological groups
  split at every assistant reply, user/steering message, plan, notice, agent
  update or turn/run boundary, and temporary replies can fold with their
  adjacent group under `Replies After Collapse`; only the final split group
  shows the turn duration. See section 26.
  From v1.3 the transcript **opens at the newest message and follows
  ChatGPT/Gemini scroll behaviour**; v1.4 makes the bottom pinning positional
  and layout-observed. While the reader is at the bottom, appended or streamed
  content, thinking, tool calls and Work details growth, dynamic row heights,
  active-run changes, keyboard/IME viewport changes and rotation keep the view
  pinned to the bottom; while scrolled up, none of these scroll and the viewed
  messages keep their exact positions and bounds (including when a burst of
  updates arrives). From v1.4 an **icon-only `Jump to latest` button** (24dp
  downward arrow in a 48dp circular `surface` button, accessible label
  `Jump to latest`, no visible text) overlays the bottom of the transcript
  whenever the reader is at least roughly half a visible viewport from the
  bottom, whether or not new content has arrived; it is hidden when closer
  than half, at the bottom, while pinned, or when the chat is empty. Tapping
  it scrolls to the latest and pins new content; prompt submission (send or
  retry) always jumps to the latest. Reconnect history replacement preserves
  the scrolled-up position or stays pinned at the bottom. At the bottom the
  transcript and composer **lift above the open keyboard** (v1.4): a newest
  reply taller than the viewport shows its end above the composer/chips; a
  floating or hardware keyboard that reports no IME inset leaves the layout in
  place, and a window resize still pins the bottom. The distance threshold is
  exact when the newest entry is composed or was measured; never-composed new
  rows use a 56dp estimate. From v1.3, `agentUpdates` notices (below) render
  as collapsed expandable rows inline in the same transcript. The v1.3
  additions are recorded in section 20, the v1.4 additions in section 21 and
  the v1.5 additions in section 22 (green user bubbles at 17/20 width with
  always-visible ticks, floating user-message arrows, the Work details
  separator, action-row timestamps and the `Think` label) and the v1.5.1
  additions in section 23 (per-line code numbers, composer autocomplete and
  long-input expansion).
- **Chat-display settings** (device-local JSON, global across chats,
  defaults Detailed + On completion): `Work details` (Compact, Standard,
  Detailed, Verbose) and `When to Collapse Work Details` (On completion, On
  next message). Detailed/Standard/Compact control briefs and tool
  Arguments/Output; Verbose starts all groups and rows expanded and its header
  does not toggle. The group is the primary auto-collapse unit; collapsing it
  hides and resets its member rows. v1.6.1 adds a third setting, `Replies
  After Collapse` (All replies, Final answer only; default Final answer only),
  hidden in Verbose; see section 26.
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
  next tap on a field focuses it and opens the keyboard as before. From v1.4
  the chat **lifts above the open keyboard**: the transcript viewport,
  composer and newest content end just above the keyboard ("chat above the
  keyboard"). The lift relies on the platform reporting `WindowInsets.ime`. A
  floating or hardware keyboard that reports no IME inset leaves the layout in
  place as the best available behaviour.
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
  more internal padding beside the 14sp composer text. From v1.4 those glyph
  sizes follow the selected whole-app text size (16dp/18dp at Small,
  18.4dp/20.7dp at Normal and 20.8dp/23.4dp at Large); the 48dp touch targets,
  labels and placement stay. Navigation and other non-chat icons are
  unchanged. From v1.5 each action row also shows the message's real time in
  Subtle when the host gives one: the user row is right-aligned with the time
  immediately left of Copy/Edit (toward the centre), and the assistant row is
  left-aligned with Copy/Retry followed immediately by the time; the format is
  `HH:mm` on the same day, `M/d HH:mm` earlier the same year and
  `y-M-d HH:mm` in another year, and a missing timestamp shows nothing rather
  than an invented time.
- **Long-press** uses Android's native text selection on selected text; there
  is no custom long-press context menu replacing text selection.

### Composer

- One minimal floating input field, with a compact toolbar. v1 has no queue, no
  steer and no voice input; v1.6.1 adds capability-gated queue/steer follow-ups
  while keeping voice out of scope (section 26). From v1.5 the Add and Send/Stop symbols share the exact
  vertical centre of the composer box and the message input, with their 48dp
  touch targets and text-sized glyph rules unchanged. From v1.5.1 the empty
  composer has no placeholder and long drafts (more than five visual rows) get
  `Expand`/`Collapse`, and typing `/` at the start offers the host's skills and
  commands (section 23).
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
  result of that mechanism, not a special case. From v1.5 a new chat uses the
  host harness's own new-chat default level (the DSH saved selection or model
  default; Pi's saved per-model/global default clamped to the chosen model's
  levels), matching the DSH web/TUI and Pi TUI, and never inherits a level
  from another chat.
- **Send** sends the prompt. In v1, while the assistant is working, **Stop**
  replaces Send; the user stops before sending anything else and there is no
  message queueing or steering. v1.6.1 supersedes that matrix on hosts that
  advertise queue/steer: an empty draft shows Stop, a non-empty ready draft
  shows Send, and long-press offers Queue/Steer/Stop (section 26). Hosts without
  those capabilities keep the v1 behaviour. Send returns once the run is
  stopped or finished.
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
- **From v1.5 both check glyphs are always visible** at the bottom-right of
  every user bubble, inside the green bubble: Sent then Read, each 11dp, 19dp
  together with a slight 3dp overlap. Each glyph is gray when off (Subtle
  `#3C4043` light / `#BDC1C6` dark) and Accent blue when on (`#1967D2` /
  `#8AB4F8`); a failed send replaces them with the red Error exclamation
  (`#C5221F` / `#F28B82`). With no signal, or on a host that does not
  advertise delivery state, both are shown gray/off instead of hidden. The
  delivery semantics above, the per-run limit and the no-downgrade rule are
  unchanged.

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
- **Custom typed answers (v1.5).** On a host advertising
  `questionCustomAnswers` (DSH), choice and question sheets match DSH web: a
  `Type your answer` row for single- and multi-select questions, checkbox rows
  for multi-select, a `Skip` action only when the question allows an empty
  answer (sent as `{selected: []}`), and the same per question in a batch. A
  single-select custom answer replaces the option; a multi-select custom
  answer is sent with the selected option ids; a blank answer disables Submit;
  host validation errors stay inline for retry. Hosts without the capability
  (Pi) keep the earlier option-only behaviour.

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
  levels. From v1.5, `sessions.create` without `model`/`thinking` follows the
  harness's own new-chat default selection (DSH `agentDefaultModel` without
  rewriting it; Pi's per-model/global default clamped to the chosen model's
  levels) and never carries a level from another chat; see
  [host-protocol.md](host-protocol.md) section 9.3. The app filters the picker
  to the selected model's current levels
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
- **DSH console banner (v1.5):** the launch print is exactly one
  `Address: <host>:<port>` line per detected LAN address (or the no-address
  fallback) and one `PIN: <pin>` line, with no title line, mDNS line, pairing
  URI, QR fields or pairing-page URL (the loopback `/pair` page draws no
  scannable QR bitmap, so its URL is omitted). It prints at most once per DSH
  process even when DSH re-applies the plugin on a live profile reload; the
  pairing page and host logs are unchanged.
- **Pi desktop page (v1.5):** the chat list keeps its own scrolling area
  with a 160px minimum and the sidebar/actions/pairing/footer blocks no longer
  shrink, so the list never paints over the Pair phone/QR/PIN/URI/LAN block at
  desktop or narrow (<=860px, sidebar capped at `min(62vh, 520px)`) widths.
- **Local-file downloads (v1.5):** both hosts advertise `fileDownload` and
  serve authenticated `GET /agentlan/v1/download?path=...` for any regular
  file readable by the host account (an absolute path or `file://` URI).
  Unauthenticated requests are rejected first, capability-false hosts return
  `not-supported`, and directories, non-regular or unreadable files, relative
  paths and bad methods are rejected with clear errors. Responses stream with
  exact length, a safe Unicode `Content-Disposition`, no-store and nosniff
  headers; paths and filenames are never logged. The security boundary is in
  [security.md](security.md) section 5.2.
- **Question custom answers (v1.5):** both hosts advertise the additive
  `questionCustomAnswers` flag; DSH is `true` and maps DSH web's
  `{id, selected, custom?}` answer shape in both directions (single-select
  custom is exclusive, multi-select keeps selected plus custom, skip is
  `{selected: []}`), while Pi is `false` and sends no rich fields.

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
- **Viewed-chat auto-dismiss (v1.5).** Viewing a chat (from the list, a deep
  link, a notification, a new chat, or returning to the app with the chat
  open) automatically withdraws that chat's pending approvals, questions, runs
  and chat errors. Only that chat's notifications are cleared; other chats,
  other connections and host-level alerts are untouched. A dismissed pending
  interaction is not reposted on later snapshots, reconnects or service
  restarts, and new interactions after leaving the chat notify again.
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
- **v1.4 typography and control mappings (recorded in [theme.md](theme.md)
  section 9).** v1.4 adds no tokens, surfaces or palette changes either.
  Whole-app text sizes scale the existing Material typography (All 15 Material
  3 styles' font size, line height and letter spacing multiplied by 1.0, 1.15
  or 1.30) and the text-adjacent chat action glyphs; dp geometry and 48dp
  touch targets stay. Each text-size radio row uses the ordinary Settings
  RadioButton colours (Accent selected, `outline` unselected) and Body label;
  the live preview card is `surface` with an Accent labelSmall
  `Preview · <preset>`, Body chat sample, Subtle monospace code sample and
  Subtle caption. The v1.4 `Jump to latest` control is an icon-only 48dp
  circular `surface` button with a 3dp primary tonal elevation (and 3dp
  shadow) and an Accent 24dp down arrow; the v1.3 pill record is kept in
  section 20. Chat action glyphs changed sizes with the preset, not colours.
- **v1.5 colour changes (recorded in [theme.md](theme.md) section 10).** The
  user bubble becomes a restful green (light `#DCF2E0`, dark `#1E3A2B`) with
  the Body text `#202124` / `#E8EAED` unchanged (13.66:1 light, 10.28:1 dark);
  the Sent/Read ticks use Accent blue when on and Subtle gray when off (both
  at least 4.5:1 on the greens) with Error red for a failed send; the
  user-message navigation arrows are bare black (light) / white (dark)
  glyphs overlaid on the content with no background or shadow, dimmed with
  `disabledText` (`#5F6368` / `#9AA0A6`) when disabled; and the Work details
  separator is 1dp `outlineVariant` (`#DADCE0` light / `#3C4043` dark).
  Action-row times use Subtle. No other token changes.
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
  v1.2, v1.3, v1.4 and v1.5.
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
  37 (Android 17; v1.5), compileSdk 37, JDK 17, Jetpack Compose, OkHttp,
  kotlinx.serialization.
- **Hosts** (`hosts/`): zero-dependency Node ESM; Node 22 for the shared toolkit
  and Pi host, Node 24.22.3+ for the DSH 0.4 host.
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
- The DSH installer, launch diagnostic, helper activation guard and Pi launcher
  are covered with fixtures: a fake DSH CLI, a fake pnpm, temporary profiles,
  synthetic launcher logs and a synthetic listening port. No automated test
  edits a live DSH profile or touches a live router. The DSH launch
  investigation and router-state regressions use dummy HTTP routers, private
  tracking/preset files and simulated PID-namespace invisibility; no live host
  or router is started, stopped or reloaded.
- Whole-app text sizes are covered at JVM and Compose level: typography for
  every Material 3 style at Small/Normal/Large, tolerant settings decode and
  persistence, live preview and apply, dialog scaling and clickability,
  Markdown table/code widths, picker sheets, settings rows/toggles and
  composer chips, and text-scaled chat action glyphs. Device checks confirm the
  measured 1.15x and 1.30x text growth.
- v1.5 adds JVM and Compose coverage for the Android 17 local-network
  permission rules and Settings/Connect states (and a manifest/targetSdk 37
  check), host-file link classification, download names/streams/MediaStore,
  the download dialog and fallbacks, custom/multi/skip question answer
  builders and sheets, always-visible tick states and theme roles, user-bubble
  width/ticks layout, previous/next user-message targets and geometry,
  separator/timestamp helpers, Agent Teams transcript grouping and rendering,
  the viewed-chat notification ledger/state, and chat-list Working-state
  transitions. Host suites cover file download, custom question answers,
  new-chat defaults/reliability, the brief DSH banner, running/activeRun
  settlement, transcript completeness/ordering and the Pi desktop page. v1.5.1
  adds JVM and Compose coverage for the composer autocomplete query/insertion
  contract, the expanded-composer height floor, per-logical-line code
  highlighting and MarkdownView row layout, plus host Node coverage for the
  additive `autocomplete` capability/command and the DSH/Pi re-entry
  streaming transcript rules; the recorded counts are in
  [testing.md](testing.md) section 5.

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
| While working | v1: Stop replaces Send; no queue/steer; no voice. v1.6.1 changes the composer matrix and adds capability-gated queue/steer follow-ups (section 26); voice remains out of scope |
| Keyboard resume and lift (v1.3, v1.4) | The keyboard opens only on user request: ON_PAUSE/ON_STOP and ON_START/ON_RESUME clear text-entry focus and hide the IME in the app root and dialog/sheet windows, including the first resume of a recreated activity; draft, edit state and chat-list search survive; tapping a field reopens the keyboard. v1.4: at the bottom the transcript, composer and newest content lift above the open keyboard, a tall newest reply showing its end above the composer; relies on the platform's IME inset (floating/hardware keyboards that report none leave the layout in place); a window resize still pins the bottom |
| Chat scrolling and Jump to latest (v1.3, revised v1.4) | ChatGPT/Gemini behaviour: open at the bottom; v1.4 pinning is positional and layout-observed while at the bottom (appends, streaming, thinking/tool/Work details growth, row heights, active-run/outcome changes, IME/viewport changes, rotation, reconnect); scrolled-up content and bounds never move when new content arrives; icon-only 48dp circular `Jump to latest` button (24dp Accent down arrow, accessible label `Jump to latest`, no visible text) shown when at least roughly half a visible viewport from the bottom regardless of new content (56dp estimate for never-composed rows); hidden closer than half, at the bottom, pinned or empty; tap scrolls to latest and pins new content; prompt submit always jumps to the latest; reconnect keeps the place or pins; the v1.3 pill record is in section 20 |
| Chat action sizing (v1.3, v1.4) | Content glyphs 16dp (Copy message/response/code/thought/tool/notice/error, Edit, Retry); composer glyphs 18dp (Add attachment, Send, Stop, Remove attachment); 48dp touch targets, alignment, gating and labels unchanged; v1.4 sizes follow the text-size preset (16dp/18dp at Small, 18.4dp/20.7dp at Normal, 20.8dp/23.4dp at Large) |
| Whole-app text size (v1.4) | Settings > Appearance after the theme rows: `Text size` heading, description, Small/Normal/Large radio rows and a live preview card (`Preview · <preset>`, chat sample, monospace code sample, caption); Small (1.0) is the current default, Normal 1.15, Large 1.30; scales all 15 Material 3 typography styles (font size, line height, letter spacing) and text-adjacent chat action glyphs across the whole app, including dialogs, sheets and controls; applies immediately without touching the connection and persists in `settings.json` as `textSize` (`small`/`normal`/`large`; omitted at Small; missing, null, unknown or wrong-typed values fall back to Small without losing other settings); platform font scale still applies; dp geometry and 48dp touch targets unchanged |
| DSH launch reliability (v1.4) | Installer validates the existing DSH profile with the boot-free `dsh --profile web --dump-config` before changing anything and after the edit, writes `cordis.patch.yml` atomically with a timestamped backup, and restores the previous patch on failure; a synchronous helper configuration error is caught and logged (`agentlan-dsh: host failed to start:`) so it cannot break DSH plugin activation; `hosts/dsh/scripts/dsh-launch-diag.mjs` reports profile/helper/launcher-log failures and recovery steps; the external port-8080 orphaned-router cause is fixed in local-ai `swift_inference.py` (never signal an unverified process, keep tracking state while an invisible router owns the port, adopt a compatible router on start, refuse an incompatible owner without deleting state); manual `ss`/`fuser -k` recovery stays the fallback |
| Sandbox permissions (v1.3) | Read-only Settings section for the active host: `Host default for new chats on <name>`, Mode, Approval, Preset, Workspace root and host labels/ids verbatim; `Not supported by this host` for hosts without the capability (Pi); unavailable/offline/connecting states; updates live from `hello`/`catalog` without reconnect; no edit control in any state; `/info` carries only the flag |
| Agent updates (v1.3) | DSH subagent and Agent Teams updates as collapsed expandable inline rows when `agentUpdates` is advertised: title, `label · summary`, status; tap expands full durable text plus Members/Tasks and Copy notice only while expanded; top-level transcript items, never Work details members; start collapsed on history/reconnect; live rows arrive collapsed; Pi and plain-notice fallback |
| Message actions | v1.1: symbol-only with accessibility labels; Copy message/response, Copy code, Copy thought/tool/notice/error, Edit message/Retry response only where supported, composer Stop response; no actions on collapsed groups, collapsed member rows or streaming content; code-block copy; long-press = Android text selection; v1.3: content glyphs 16dp, composer glyphs 18dp, 48dp touch targets kept; v1.4: glyph sizes follow the text-size preset (20.8dp/23.4dp at Large) |
| Chat presentation (v1.1) | DSH style: user right-aligned bubble; unlabelled assistant Markdown (Success in v1.1, Body from v1.2; complete Markdown from v1.2); v1.1 had one collapsible no-box `Work details` group per assistant turn (v1.6.1 splits groups chronologically, section 26); two chat-display settings in v1.1 (Work details Compact/Standard/Detailed/Verbose, default Detailed; When to Collapse Work Details On completion/On next message, default On completion); v1.6.1 adds the third `Replies After Collapse` setting (section 26) |
| Markdown and assistant text (v1.2) | Complete Markdown: ATX/setext headings, ordered/unordered/nested/task lists, blockquotes, GFM tables with column alignment (horizontal scroll), horizontal rules, fenced code with gutter + syntax colours + Copy code, inline code, bold/italic/strikethrough, links/autolinks; assistant prose uses Body `#202124`/`#E8EAED`; Success stays for real status markers |
| Work details timing (v1.2) | DSH-style header: live activity title while running, `Completed in <duration>` when finished (from real host timing), `Stopped`/`Failed` without duration otherwise; live timing from exact `run` startedAt/endedAt plus the user item's turn start, reconnect/history from the additive `turn: {startedAt, endedAt?, status}` block on the user item; hosts omit unknown timing instead of faking it; no new host activity field (title derived from live thinking/tool events). Running header uses Accent; completed/stopped/failed headers are neutral Subtle |
| Connection reliability (v1.2) | DSH live reload must replace the helper and its shared toolkit together: the installer links both `@agentlan/host-shared` and `@agentlan/dsh-host`, refreshes shared mtimes and touches a profile marker; it never restarts DSH. The agent never restarts user hosts. Refused connection means nothing is listening: start/repair the AgentLAN host (old dsh-mobile/pi-mobile servers are separate), then Retry. Host-side v1.2 changes load after a reload/restart |
| Stability and latency (v1.2) | Cache-first DSH host info removes a redundant session list per chat open (large-chat host open −56.7% to −98.8% depending on history size); app large-chat open −41% with JSON decode off the main thread; foreground recovery after offline ~4× faster; duplicate cached loads/opens removed (one per connection epoch); bounded Markdown parse cache; lazy cold-start init. Limits: DSH list ~1.4–1.6 s, huge cold open ~1.8 s, scroll jank comparable to v1.1 |
| Nearby devices (v1.1) | Android 13+: in-app rationale then system NEARBY_WIFI_DEVICES dialog (`neverForLocation`), deny/permanent-deny banners, Settings status/actions, auto-discovery on connect, discovered host prefills the manual PIN sheet; manual and QR never need the permission |
| Background stop (v1.1) | Recents swipe or explicit `Stop AgentLAN` (Settings > Background and ongoing notification) fully stops the service, watchers and all AgentLAN notifications; Back/Home do not; reopening restores alerts; persisted data survives |
| Delivery ticks (v1.2, revised v1.5) | Pi/local exact: Sent at prefill start after any model loading, Read at prefill end and thinking/tool/answering start, neither while the model loads into memory. DSH/cloud approximation: Sent when the request is sent to the engine, Read at the first thinking/tool/answering output. v1.5: both check glyphs are always visible at the bottom-right of every user bubble (Sent then Read, 11dp each, 19dp together with a slight 3dp overlap), gray off (Subtle) and Accent blue on, a red Error exclamation when failed, both gray/off with no signal or on an unsupported host |
| Approvals/questions | Thumb-height sheets; any client may answer; first accepted answer settles; pending resync |
| Notifications | Every alert-enabled connection; connection + chat + event kind + short preview; tap opens the exact chat with the decision ready; v1.1 adds the ongoing `Stop AgentLAN` action and complete withdrawal on stop |
| Offline | Last opened chats readable; drafts persist; Send disabled; nothing auto-sends |
| Theme | Follows system with manual override; v1.1 exact dual-mode palette: light page `#FFFFFF` with near-white surfaces and Body `#202124`, Accent `#1967D2`, Success `#188038`; dark pure black `#000000` with Body `#E8EAED`, Accent `#8AB4F8`, Success `#81C995`; all Material 3 roles defined; Body at AAA; v1.2: assistant prose uses Body (not Success), ticks use Subtle/Success/Error inside the bubble, Work details header Accent only while running and neutral Subtle otherwise; v1.3 adds no tokens: agent update rows use Body/Subtle with Accent/Success/Error/Subtle status tones and the Jump to latest pill uses `surface` with a 3dp primary tonal elevation; v1.4 adds no tokens either: the Jump to latest control is an icon-only 48dp circular `surface` button with a 3dp primary tonal elevation and an Accent 24dp down arrow, the text-size preview card uses `surface` with Accent/Body/Subtle, and text sizes scale the existing Material typography (mappings in theme.md sections 7, 8 and 9); v1.5: green user bubble `#DCF2E0`/`#1E3A2B`, Sent/Read ticks Accent blue on and Subtle gray off with Error red failure, black/white user-navigation arrows with no background, 1dp `outlineVariant` Work details separator, Subtle action-row times (mappings in theme.md section 10); v1.0 used mint `#c8e3ce` and light deep green `#0b5d3b` and is kept as the v1.0 record in theme.md; v1.5.1 adds no tokens: the autocomplete menu, `Expand`/`Collapse` and per-line code rows reuse `surface`, `outlineVariant`, `onSurface`, `onSurfaceVariant`, `primary` and `muted` (mappings in theme.md section 11); v1.5.2, v1.6 and v1.6.1 add no tokens (theme.md sections 12-14) |
| Desktop side | DSH web UI kept + helper plugin; Pi desktop page attached to the Pi host; standalone Pi terminal not live-followed |
| Pi sessions | Live under the AgentLAN Pi host, one RPC child per live session, multiplexed, idle stop/resume |
| Device tests | DeepSeek Flash for DSH allowed for device tests when the operator supplies the endpoint; Pi local LLM only after explicit user approval from the machine owner |
| Local network access (v1.5) | The app targets Android 17 (API 37) and declares `ACCESS_LOCAL_NETWORK`; Android 17+ shows an `Allow local network access` rationale first, then the system request, with a denied/dismissed inline banner (`Allow local network` / `Open settings`) and Settings > Local network status/actions; discovery, manual entry and QR are gated on it and a cold start with saved hosts but no permission opens Connect with guidance; Android 10-16 shows `No local-network permission is needed on this Android version.` and no local-network prompt; the nearby-devices flow follows after local network access |
| Local-file downloads (v1.5) | DSH and Pi advertise `fileDownload` (`GET /agentlan/v1/download`); tapping an absolute host path or `file://` link in an answer asks first (`Download file?` with filename, path, Save to Downloads, Cancel, Download), then streams through the authenticated host endpoint into Android's Download folder via MediaStore with progress, duplicate-name numbering, unicode/space names and large files; Cancel makes no request; missing files, invalid local links, offline and unsupported hosts show clear messages; http(s) links open as before; any regular file readable by the host account is allowed |
| Custom question answers (v1.5) | DSH `questionCustomAnswers` capability; DSH-web-style `Type your answer`, multi-select checkboxes and Skip on choice and batch questions with `custom`/`selected` answer fields and inline validation errors; Pi capability false keeps legacy option-only sheets |
| New-chat defaults and connection (v1.5) | New chats use the harness's own new-chat default model/thinking (DSH saved `agentDefaultModel` selection or model default; Pi probed per-model/global default clamped to the model levels), never a level from another chat; DSH creates the chat without `selectModel`/saving the global default or rewriting the profile patch, builds the summary without a full list scan, and bounds creation at 18 s with a clear `busy` error for a responsive stall |
| Working state and viewed-chat notifications (v1.5) | Chat-list `Working` only while a live run is confirmed: terminal events settle the row despite a stale summary, history/reconnect uses `activeRun`, cached lists never confirm Working, late stale summaries do not rekindle it; DSH host summaries and `activeRun` follow live status and settle on `turn/end`. Viewing a chat clears only that chat's pending notifications, suppresses reposts of dismissed internal interactions and still notifies for new ones; other chats/connections stay |
| Composer and labels (v1.5) | Composer Add and Send/Stop symbols are vertically centred in the composer box and input with 48dp targets and text-sized glyphs unchanged; the thinking Work-details member row is titled `Think` (was `Thought Process`); accessibility description `Copy thought process` stays |
| Agent Teams main-session work (v1.5) | DSH buffers and replays events/stream frames arriving during `sessions.open` and keeps stream-start `createdAt`, so the captain's thinking/tool items are complete and ordered with update rows; the app starts a new Work details group at each host run (not only at human prompts), so agent-team work stays with its update rows and answer |
| Chat presentation (v1.5) | User bubbles are green (`#DCF2E0` / `#1E3A2B`) and grow to 17/20 (85%) of transcript width with no blank strip and 12dp side margins; bare up/down user-message arrows (36dp x 7.5dp glyph, 2dp stroke, black/white, no background/gutter, 48dp targets, labels `Previous user message` / `Next user message`, disabled at ends) jump to the previous/next user message top-aligned, including from a fresh bottom-pinned open; 1dp neutral separator from Work details group to answer; action-row times (`HH:mm`, `M/d HH:mm`, `y-M-d HH:mm`); the v1.4 text sizes, scroll pinning, Jump to latest and keyboard lift are kept |
| Host banner and Pi desktop page (v1.5) | DSH console launch banner prints only the full LAN `Address:` line(s) and `PIN:` line, once per DSH process, with no title/mDNS/pairing URI/QR fields/page URL (the loopback `/pair` page is unchanged and draws no QR bitmap); the Pi desktop page keeps the chat list in its own scroll area (minimum 160px, narrower sidebar cap `min(62vh, 520px)` at <=860px) so it never overlaps the Pair phone/QR/PIN block |
| Composer autocomplete (v1.5.1) | Additive `autocomplete` capability and `session.autocomplete`; typing `/` at position 0 with the caret in the first token shows host-ordered skill/command candidates (DSH user-invocable skills; Pi prompt templates, extension commands and skills with `/skill:<name> `) with descriptions, host-side filtering, loading/no-match/empty/unavailable states, tap or Arrow/Enter/Tab insertion of the complete `/name ` with trailing space and the caret after it, and Escape dismissal; capability-gated; excludes DSH host commands, Pi built-in TUI commands, tool names and `@` references |
| Code-block line numbers (v1.5.1) | One row per logical source line with its own top-aligned gutter number and highlighted code; soft-wrapped lines keep their number on the first visual row with unnumbered continuation rows; blank logical lines keep a full numbered row; double digits align; the gutter is excluded from selection and `Copy code` copies the raw source |
| Composer placeholder and expansion (v1.5.1) | No placeholder in write or edit mode; more than five visual rows shows `Expand` above the composer; the expanded input uses up to 75% of the remaining input-area height with a compact five-row floor (never shrinks, including in a short window or with the IME), scrolls internally and keeps Add/Send/Stop and the transcript in the window; `Collapse` returns to compact; the state resets at five rows or fewer and is saved per chat |
| Re-entry work details (v1.5.1) | Reopening while a step streams keeps in-flight DSH streaming thinking/answer rows and attempt registrations across the `sessions.open` durable rebuild (previous positions, settlement/closed-turn exclusions, first-open live-only transcript, pruning at turn end); tool rows are rebuilt from the durable log; Pi is unchanged; a helper that starts or reloads mid-stream cannot recover that attempt's pre-start text |
| Host-command autocomplete and plan Markdown (v1.5.2) | Additive `hostCommands` capability, `session.autocomplete` `include` and candidate `label`, and `session.command`; the composer offers DSH host commands in DSH web order (`Goal`, `Plan`, `Feedback`, `Compact`, `Permission`, custom rows; built-in `/export` excluded) and Pi `/compact`, with the existing skills/commands menu, tap/keyboard insertion and capability gating unchanged; Send tries a `/` line through `session.command` when advertised (`matched: false` falls through to `session.prompt`, success clears the draft and shows a dismissible notice, command errors keep the draft and attachments, protocol errors keep the draft without fallback); a whole `exit_plan_mode` plan (`tool.input.plan` starting with a `#` heading) renders as Markdown at its transcript position and leaves Work details; the DSH plan-review sheet renders its `detailFormat: "markdown"` plan as Markdown; no new colour tokens |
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
  (v1.6.1 replaces the one-group-per-turn rule with chronological split groups
  and adds `Replies After Collapse` with default Final answer only; see
  section 26.)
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
  the root README and [testing.md](testing.md) section 5.4; automated tests
  cover them.

---

## 19. v1.2 additions (settled)

v1.2 changes the user-visible behaviour below. The token values are in
[theme.md](theme.md) section 7; the wire additions are in
[host-protocol.md](host-protocol.md) and the adapter guide; the v1.2
verification record is in [testing.md](testing.md) section 5.3 and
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
  list are in the root README and [testing.md](testing.md) section 5.3.

---

## 20. v1.3 additions (settled)

v1.3 changes the user-visible behaviour below. The token values are in
[theme.md](theme.md) section 8; the wire additions are in
[host-protocol.md](host-protocol.md) sections 8.8 and 8.9 and the adapter
guide; the v1.3 verification record is in [testing.md](testing.md) section 5.2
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
  [testing.md](testing.md) section 5.2.

---

## 21. v1.4 additions (settled)

v1.4 changes the user-visible behaviour below. It adds no colour tokens and no
wire-protocol or capability changes; the typography and control mappings are in
[theme.md](theme.md) section 9; the v1.4 verification record is in
[testing.md](testing.md) section 5.1 and
[verification/README.md](verification/README.md).

- **Whole-app text sizes.** Settings > Appearance gains a `Text size` section
  after the theme rows: heading `Text size`, description `Choose how large
  text appears across AgentLAN. Small is the current default.`, `Small` /
  `Normal` / `Large` radio rows (test tags `text-size-small`,
  `text-size-normal`, `text-size-large`; callback `onTextSizeChange`) and a
  live preview card (`text-size-preview`) showing `Preview · <preset>`, a
  chat body sample, a monospace code sample `val textSize = "<preset>"` and a
  caption. `TextSizePreset` wire values are `small` (label Small, scale 1.0,
  the current default), `normal` (Normal, 1.15) and `large` (Large, 1.30).
  `AgentLanTheme(themeMode, textSize)` passes a Material 3 `Typography` with
  every one of the 15 styles' `fontSize`, `lineHeight` and `letterSpacing`
  multiplied by the preset to `MaterialTheme` (Small returns the base
  Typography unchanged), so chat, Markdown and code, lists, settings labels,
  dialogs, sheets and controls scale together; dialog and popup windows
  inherit the `MaterialTheme` typography even though they use their own window
  density. `LocalAgentLanTextScale` carries the multiplier to text-adjacent
  symbols and Markdown layout widths. The platform font scale still applies on
  top when sp converts to pixels; dp geometry and all 48dp touch targets are
  unchanged. `ChatActionSizing.scaled` multiplies the content 16dp and
  composer 18dp chat action glyphs (20.8dp / 23.4dp at Large) while the 48dp
  IconButtons, labels and placement stay. Selecting a preset applies
  immediately without touching the connection runtime and persists it through
  `SettingsStore.setTextSize` in `settings.json` as `textSize`; Small (the
  default) is omitted from storage, and missing, null, unknown or
  wrong-typed values decode to Small without losing other settings.
- **Chat scrolling and Jump to latest (revised).** Bottom pinning is now
  positional and layout-observed instead of keyed to a newest-content marker
  (the v1.3 `contentMarker` / `lastSeenMarker` / `shouldFollowLatest` machinery
  is removed). A single `snapshotFlow` observer pins to the bottom whenever
  the reader is pinned and removed from the bottom by layout growth —
  messages, streaming text, thinking, tool calls, Work details growth, dynamic
  row heights, IME/viewport changes, rotation and reconnect — and unpins only
  for a scroll the app did not start. All app-initiated scrolls are marked
  programmatic with an expected landing anchor so fast programmatic scrolls
  and manual scroll-backs settle correctly. `Jump to latest` is now an
  icon-only 24dp downward arrow in a 48dp circular `surface` button (3dp
  primary tonal elevation, 3dp shadow, test tag `jump-to-latest`, retained
  accessible label `Jump to latest`, no visible text). Visibility depends
  only on position: shown when not pinned and at least roughly half the visible
  chat viewport height from the bottom (distance exact from the newest entry
  when composed, otherwise cached entry heights plus spacing, with a 56dp
  fallback for never-composed new rows); hidden when closer than half, at the
  bottom, while pinned/following, or empty. New content no longer gates it.
  Tapping the arrow, sending or retrying scrolls to the bottom, hides the
  arrow and pins new content; incoming updates while scrolled up leave the
  viewed content and bounds unchanged unless the arrow is tapped. The 8dp
  bottom content padding, keyboard/IME padding, rotation and dynamic row
  heights are preserved. The floating arrow can overlap part of the newest
  visible row near the bottom of the transcript. The v1.3 pill record is kept
  in section 20.
- **Chat above the keyboard.** The chat root keeps the edge-to-edge
  `imePadding()` layout so the composer and transcript viewport move up with
  the keyboard. Programmatic pinning now scrolls the newest entry with a large
  positive index offset so the list targets the end of that entry and clamps
  at the true bottom; the v1.3 `scrollToItem(lastIndex)` offset 0 placed the
  top of a newest reply taller than the viewport at the viewport start. This
  applies to initial open, the Jump-to-latest arrow (animated), prompt/send
  and pinned follow on layout growth including the keyboard/IME viewport
  shrink. A tall newest reply ends just above the composer/chips with the 8dp
  content padding; a scrolled-up reader is never moved. Platform limitation:
  the lift relies on the platform reporting `WindowInsets.ime`; a floating or
  hardware keyboard that reports no IME inset leaves the layout in place (the
  best available behaviour), and if the OS resizes the window instead, the
  viewport-change observer still pins the bottom. Only Gboard was exercised.
  The v1.3 keyboard-resume rule is unchanged (no changes to
  `KeyboardResumeGuard`/`MainActivity`).
- **DSH launch root cause and long-term fix.** The DSH launch failure of
  2026-12-20 was outside AgentLAN. A llama.cpp local model router from the
  previous DSH session was still listening on `127.0.0.1:8080` after its
  tracking file `runtime/swift-server.json` had been deleted: `ai-mode image
  start` had run inside a DSH agent bwrap sandbox (`--unshare-pid`), where
  `swift_inference.process_info()` could not see the host router PID while
  `stop()` still unlinked the tracking file. The router stayed up untracked
  and the next `start()` refused at its port probe with `RuntimeError: Port
  8080 is occupied by an unmanaged server` in the `dsh` wrapper, so DSH and
  the AgentLAN helper never started. The supplied Pi session made 40 read-only
  bash calls, changed no file and reached the same diagnosis. The durable fix
  is in localLLMsetup's `integration/swift_inference.py`, deployed to
  `~/.config/local-ai/swift_inference.py` and verified with
  `python3 scripts/deploy-integration.py verify`: `stop()` signals only a
  process it can verify and keeps tracking state when an invisible router owns
  the port; `start()` adopts a compatible router already on the port
  (recreating tracking state with `adopted: true` when the PID is visible and
  logically adopting without touching host state in a PID-isolated sandbox);
  an incompatible port owner fails with a clear `ss`/owner message and leaves
  state untouched. `integration/test_router_state.py` adds 7 isolated
  regression tests. The AgentLAN-side safeguards are the DSH installer's
  boot-free `dsh --profile web --dump-config` validation before and after
  editing, atomic patch write with a timestamped backup and rollback on
  failure, the helper `apply` guard that catches synchronous configuration
  errors (`agentlan-dsh: host failed to start:`), and the read-only
  `hosts/dsh/scripts/dsh-launch-diag.mjs` diagnostic (profile, helper links,
  DSH parse, newest launcher log, failure signature and recovery). Manual
  `ss -ltnp 'sport = :8080'` / `fuser -k 8080/tcp` recovery remains the
  fallback for an incompatible port owner and before the installed copy is
  updated. The helper cannot repair the external wrapper.
- **Version and release.** The app is version 1.4 (`versionCode` 6); the
  public release adds `AgentLAN-v1.4.apk` with a SHA-256 checksum on the
  existing repository, signed with the same release key as v1.3, v1.2, v1.1
  and v1.0 so it installs as an update. `RELEASE-NOTES.md` lists the v1.4
  changes in short bullets; v1.3, v1.2, v1.1 and v1.0 releases, artifacts and
  history are preserved. Host-side v1.4 changes (the DSH helper activation
  guard, installer validation and launch diagnostic) load after a host reload
  or restart as before; the Pi host has no v1.4 change.
- **Verification limitation recorded for v1.4.** The daily phone was
  unavailable; all device checks ran on the ASUS Android 15 testing phone. The
  device-verified artifact is the debug build (final `versionName` 1.4,
  `versionCode` 6); the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging and launcher-layer checks. Real
  DSH and Pi hosts were connected and real chats opened read-only, with no
  prompt sent to a live session and no model loaded; new content, sends and
  agent updates ran against protocol-faithful fixture hosts. The DSH launch
  fix was verified with the Pi session audit, isolated DSH profile copies
  (the QA sandbox mounts `~/.dsh` read-only), an installer run with a sandbox
  `pnpm` stub, and a dummy HTTP router with simulated PID isolation; the live
  router was not touched, and no host was stopped, restarted or reloaded. The
  half-viewport threshold is exact in the unit/device tests and uses a 56dp
  estimate for never-composed rows; the floating arrow can overlap the newest
  visible row; only Gboard was exercised (floating/hardware keyboards that do
  not report an IME inset are the documented platform limitation). A system
  heads-up banner intercepted two top-bar taps and was temporarily disabled
  for deterministic captures (restored afterwards; the final public set has no
  banner). The full list is in the root README and
  [testing.md](testing.md) section 5.1.

---

## 22. v1.5 additions (settled)

v1.5 changes the user-visible behaviour below. The v1.5 colour and control
mappings are in [theme.md](theme.md) section 10; the additive wire changes
(`fileDownload`, `questionCustomAnswers` and the custom/multi-select question
fields) are in [host-protocol.md](host-protocol.md) sections 5.5, 8.6 and 9;
the v1.5 verification record is in [testing.md](testing.md) section 5.9 and
[verification/README.md](verification/README.md).

- **Android 17 local network access.** The app targets Android 17 (API 37) and
  declares `ACCESS_LOCAL_NETWORK`. On Android 17+ the first-run flow shows an
  in-app `Allow local network access` rationale before the nearby-devices
  prompt; `Allow` opens the system `ACCESS_LOCAL_NETWORK` request and `Not now`
  launches none. A denied or dismissed permission shows the inline banner
  `Local network access is off. Allow it to connect to AgentLAN hosts on your
  Wi-Fi.` with `Allow local network` (re-shows the rationale) or `Open
  settings` after a permanent denial, and Settings > Local network shows the
  allowed/off/not-applicable state with the same actions. Discovery is gated
  on the permission, manual entry, QR pairing, saved-host reconnects and
  `Find hosts on Wi-Fi` open the audience first, and a cold start with saved
  hosts but no permission lands on the connect screen with guidance; an
  attempt while the permission is missing shows the blocked message instead of
  waiting out a socket timeout. Discovery start failures from the permission
  denied error (NSD code 7) are prevented by the gate. On Android 10-16 the
  Local network section shows `No local-network permission is needed on this
  Android version.` and no local-network UI, request or banner appears; the
  nearby-devices flow, manual entry, QR pairing and discovery are unchanged.
  The nearby rationale follows the local-network flow (or is auto-granted by
  the same permission group).
- **Local-file links download to Downloads.** An assistant answer link to an
  absolute host path or a `file://` URI is classified as a local-file link and
  opens a `Download file?` confirmation showing the filename, the host path,
  `Save to Downloads`, `Cancel` and `Download`; nothing is fetched before
  `Download`, and `Cancel` makes no request. `Download` streams through the
  active host's authenticated `GET /agentlan/v1/download` endpoint (DSH and
  Pi advertise `fileDownload`) with determinate progress in bytes where the
  length is known, and saves to Android's Download folder through MediaStore
  (`RELATIVE_PATH=Download`, pending then committed), numbering duplicate names
  `(1)`, `(2)`, ... without overwriting, and preserving unicode and spaces.
  Success shows `Download complete` with the saved name and size and `Find it
  in the Downloads app.`; failures show `Download failed` with the host
  message; an offline host shows `Download unavailable` with
  `Connect to <name> to download files.`; a host without the capability shows
  `This host doesn't support file downloads.`; a malformed or unsupported
  `file://` authority shows `That file link is not a valid local file:// path.`
  and opens no browser. `http(s)` links open externally as before; plain text
  has no link action. A 401 re-logins once and retries; sink and host errors
  abort the pending MediaStore row. The endpoint serves any regular file
  readable by the host account (the user's explicit choice, section 5.2 of
  [security.md](security.md)); `HEAD`/Range are not part of v1.
- **Custom typed answers to ask-questions.** On a host advertising
  `questionCustomAnswers` (DSH; Pi is `false`), choice and question sheets
  match DSH web: radio rows for single-select, checkbox rows for multi-select,
  a `Type your answer` row (single-select custom overrides the option;
  multi-select sends selected ids plus optional trimmed custom; custom alone
  sends `selected: []` plus custom), `Skip` only when the question allows an
  empty answer (sent as `{selected: []}`), and the same per question in a
  batch with a per-question Skip marker and optional omission. Blank or
  whitespace custom input disables Submit unless an option is selected or the
  question is skipped; duplicates collapse; selected ids must exist and be
  unique; custom is trimmed and capped at 65,536 characters. Host validation
  errors (for example `bad-request`) stay inline and keep the pending request
  for retry. Confirm, free text and editor interactions are unchanged. With
  `questionCustomAnswers: false` or rich fields absent, the legacy option-only
  sheets remain.
- **New-chat defaults and connection reliability.** A new chat without
  `model`/`thinking` follows the harness's own new-chat default: DSH's saved
  `agentDefaultModel` selection (or the chosen model's
  `reasoning.defaultEffort`, otherwise the provider default) without calling
  `selectModel` or saving a global default, and Pi's saved per-model/global
  default clamped to the chosen model's advertised levels. A level from
  another chat is never inherited. DSH model/thinking selections are installed
  session-locally (`selectForNextRequest`), so creating a chat or changing
  model/thinking no longer rewrites `cordis.patch.yml`, triggers a live
  profile reload or closes connected clients. The new-chat summary is built
  from creation data and cached instead of scanning the full session list;
  uncached selection events update the cached row without a list refresh.
  `sessions.create` is bounded by `sessionCreateTimeoutMs` (default 18 s) and
  returns `busy` with a clear message and stage log for a responsive-event-loop
  stall (the app's own command timeout is 20 s). A DSH `/info`, `/login` and
  WS remain usable through slow and failed creates.
- **Working state, viewed-chat notifications and labels.** A chat-list row
  shows `Working` only while a live run is confirmed: terminal run events
  settle the row even when the summary still says running, `run started`
  marks it in place, history load/reconnect uses the host's `activeRun`
  (summary `running` normalized to `activeRun != null`), cached lists clear
  unconfirmed flags, refresh/reconnect reconciles with a version counter and a
  just-finished chat is protected from a stale reload, and a late stale
  `session updated` cannot rekindle `Working` until a fresh refresh. The DSH
  host settles on `turn/end`, sets the cached running flag false, broadcasts
  the corrected summary, derives running/`activeRun` from live agent status,
  and reconstructs a durable open turn only when the live agent is actually
  running (history-only opens report `activeRun: null`). Viewing a chat (from
  the list, a deep link, a notification, a new chat, or returning to the app
  with the chat open) withdraws that chat's pending approvals, questions, runs
  and chat errors through the persisted ledger and marks it viewed; only that
  chat's notifications are cleared, other chats/connections and host-level
  alerts are untouched, posts for the viewed chat are suppressed, dismissed
  interactions are not reposted on resync/reconnect/service restart and new
  interactions after leaving notify again. The composer Add and Send/Stop
  symbols are vertically centred in the composer box and message input
  (Alignment.CenterVertically, no extra bottom padding) with 48dp targets and
  text-sized glyphs unchanged. The thinking Work-details member row is titled
  `Think` (it was `Thought Process`); `Copy thought process` stays as the
  accessibility description.
- **Agent Teams main-session thinking and tool calls.** The DSH host buffers
  live events and stream frames that arrive while `sessions.open` reads
  history, installs the durable snapshot and replays the buffered entries in
  order before returning, so the captain's main-session thinking and tool
  items are complete and ordered with the collapsed `agentUpdate` rows. Streamed
  thinking/answer items keep their stream-start `createdAt` in both live and
  history (update rows keep the durable event time), and thinking sorts before
  its answer. The app's `WorkDetailsBuilder` starts a new group whenever the
  host run id changes as well as after a human user message, resetting at each
  prompt; a run-woken Agent Teams turn gets its own Work details group next to
  its update rows and answer, with real run timing when live and no fabricated
  duration in history, instead of being merged into an older collapsed group.
- **Chat presentation (v1.5).** User bubbles use a restful green (light
  `#DCF2E0`, dark `#1E3A2B`) with the unchanged Body text; the fixed 340dp cap
  and the reserved tick column are removed, so a long user bubble grows to
  17/20 (85%) of the transcript's available width (normal 12dp side margins
  preserved) with no internal blank strip; ticks sit inline at the bottom-right
  when they fit without reserving a column, otherwise on a bottom-right row
  below the full-width text; a short single-line bubble stays text plus the
  tick pair. Both Sent and Read ticks are always visible (see Delivery ticks
  above) and sit closer with a 3dp overlap (19dp pair). Two bare up/down
  arrows (custom 36dp x 7.5dp chevrons, 2dp round stroke, black light / white
  dark, dimmed disabled, no surface, background, ripple or gutter) float
  vertically centred at the right edge (8dp margin, 48dp touch targets,
  labels `Previous user message` / `Next user message`, merged accessibility
  semantics). Up/Down target the closest user message above/below the first
  visible entry and align its top with the transcript top; a jump from a
  fresh, bottom-pinned open is marked as an app scroll so it does not re-pin
  and snap back. A 1dp `outlineVariant` separator marks a Work details group
  before its assistant answer (only in that position). Each message action row
  shows the message's real time in Subtle: user row right-aligned with the
  time left of Copy/Edit; assistant row left-aligned with the time right of
  Copy/Retry; `HH:mm` same day, `M/d HH:mm` same year, `y-M-d HH:mm` earlier
  year; no time when the host gives none. The v1.4 whole-app text sizes,
  positional scrolling, icon-only Jump to latest and keyboard lift are kept;
  the v1.4 verification record is section 21 and the v1.4 screenshots remain in
  the history.
- **DSH launch banner and Pi desktop page.** The DSH console launch banner
  prints exactly one `Address: <lan-host>:<port>` line per detected LAN address
  (or the no-address fallback) and `PIN: <pin>`, no title, mDNS, pairing URI,
  QR fields or pairing-page URL (the loopback `/pair` page draws no scannable
  QR bitmap), at most once per DSH process even when DSH re-applies the plugin
  on a profile reload. The pairing page, `pairingInfo` and host logs are
  unchanged (PINs redacted). The Pi desktop page's `.session-nav` owns its
  scroll area (`flex: 1 1 auto; min-height: 160px; overflow-y: auto;
  overscroll-behavior: contain`) while `.sidebar-actions`, `.search-row`,
  `.pairing` and `.sidebar-footer` are `flex: 0 0 auto`, and the narrow
  (<=860px) sidebar cap is `min(62vh, 520px)`, so the session list no longer
  overlaps the Pair phone/QR/PIN/URI/LAN block at desktop or narrow widths.
- **Version and release.** The app is version 1.5 (`versionCode` 7, targetSdk
  37); the public release adds `AgentLAN-v1.5.apk` with a SHA-256 checksum on
  the existing repository, signed with the same release key as v1.4, v1.3,
  v1.2, v1.1 and v1.0 so it installs as an update. `RELEASE-NOTES.md` lists the
  v1.5 changes in short bullets; v1.4, v1.3, v1.2, v1.1 and v1.0 releases,
  artifacts and history are preserved. Host-side v1.5 changes (file download,
  custom question answers, new-chat defaults/reliability, DSH banner, running
  and transcript fixes, Pi desktop page) load after a host reload or restart:
  DSH `bash hosts/dsh/scripts/install-into-profile.sh` (never restarts DSH;
  restart `dsh web` once only if needed), Pi `hosts/pi/scripts/stop.sh` then
  `serve.sh`.
- **Verification limitation recorded for v1.5.** QA's device checks ran on the
  ASUS Android 15 (API 35) testing phone; the Android 17 daily phone was
  unavailable to QA, so the Android 17 first-run local-network prompt, grant,
  denial and Settings recovery were verified by the user on the Android 17
  phone while QA verified the Android 10-16 gating (no local-network UI or
  request) and the Android 17 code paths by unit/Compose tests. The
  device-verified artifact is the debug build (`versionName` 1.5,
  `versionCode` 7, SHA-256 `ef4af535...5792`); the signed release APK is built
  from the same source and verified by signature, `zipalign`, badging,
  launcher-layer and checksum checks and was not installed on the phone. Real
  DSH and Pi hosts were connected and real chats opened read-only; download,
  custom-answer, notification, Working-state, width and arrow checks used
  protocol-faithful fixture hosts with no model loaded (one isolated real DSH
  default-thinking/reload check sent two short cloud-model turns). The
  isolated-DSH new-chat event-loop stall is upstream and remains; restart DSH
  and follow section 5.8 of [testing.md](testing.md). Floating arrows can
  overlay content; tick/bubble/arrow colours are in [theme.md](theme.md)
  section 10. The full list is in the root README and
  [testing.md](testing.md) section 5.9.

## 23. v1.5.1 additions (settled)

v1.5.1 changes the user-visible behaviour below. The wire additions
(`autocomplete` and `session.autocomplete`) are in
[host-protocol.md](host-protocol.md) sections 7, 8.10 and 9.13-9.17; the
v1.5.1 verification record is in [testing.md](testing.md) section 5.10 and
[verification/README.md](verification/README.md). v1.5.1 adds no colour
tokens; its controls reuse the existing roles recorded in
[theme.md](theme.md) section 11.

- **Skills and commands autocomplete.** On a host advertising
  `capabilities.autocomplete` (DSH and Pi do; old hosts do not), typing `/`
  at position 0 of the composer with a collapsed caret inside the first token
  opens a candidate menu above the input. The query is the raw text between
  `/` and the caret; a whitespace, newline or caret past the first token
  closes the menu, the query is at most 256 characters, and it is sent to the
  host as `session.autocomplete`; longer input never sends a request. The list
  renders candidates in the host's order with the candidate name and optional
  description (unknown kinds render generically), scrolls inside a bounded
  height for large catalogs, and shows explicit `Searching skills and
  commands…` (loading), `No skills or commands available` (empty catalog),
  `No matching skills or commands` (no match) and `Autocomplete unavailable`
  (offline, host/capability unavailable or error) states instead of staying
  silent. A tap selects a row; hardware ArrowUp/ArrowDown moves the selected
  row; Enter, NumPadEnter or Tab inserts the highlighted candidate; Escape
  dismisses until the query changes. Selecting replaces exactly the `/query`
  span with the candidate's `insertText` (the complete `/name ` replacement
  including the leading slash and trailing space; Pi skills use
  `/skill:<name> `), places the caret after it and keeps any text after the
  old caret. Focus and normal Enter/newline behaviour are unchanged. The
  request is gated on an online, non-deleted session and the `autocomplete`
  capability, so capability-off or offline chats never request or show the
  menu, and errors do not post a chat notice. DSH lists
  user-invocable skills from its session-addressed `skills/list` catalog (the
  `user-only · ` annotation marks skills a prompt alone cannot invoke); DSH
  host commands (compact, plan, goal and so on) are excluded because
  `session.prompt` cannot execute them. Pi lists `get_commands` rows in the
  harness order: prompt templates, extension commands and skills, from a live
  child or a cached `pi --mode rpc --no-session` probe without prompt, model
  or session side effects; Pi built-in TUI commands are excluded. Tool-name
  completion and `@` references are out of scope for v1.5.1.
- **Code-block line numbers.** A fenced code block with two or more logical
  lines renders one row per logical source line inside one selection
  container: the gutter number and that line's highlighted code share the
  row, top-aligned. A line that soft-wraps therefore keeps its number on its
  first visual row and its continuation rows sit under the code column with
  no number, instead of consuming the next number; a blank logical line
  occupies its full row with its number; double-digit numbers align; no line
  is dropped. The gutter is wrapped in `DisableSelection`, so selection and
  the Copy code action still copy the exact raw block source without numbers.
  Per-line highlighting preserves the plain/diff colours and the language
  label, and the existing code-block layout (background, border, language
  label, Copy code, horizontal sizing at text presets) is unchanged.
- **Composer without placeholder.** An empty composer shows no `Message`
  placeholder in write mode or edit mode; the edit banner still shows
  `Editing message` above the field. Existing focus, draft persistence, Send
  and attachment behaviour is unchanged.
- **Composer long-input expansion.** The composer measures the visual input
  rows of the draft with the measured TextField width and the current text
  style, counting both explicit newlines and soft wrapping. When the draft
  needs more than five visual rows, a right-aligned `Expand` text button
  appears above the composer. Expanding removes the five-line `maxLines` cap
  (`maxLines` unlimited) and caps the input height to at most 75% of the
  vertical space remaining for the input Surface in a `BoxWithConstraints`
  (so it uses the available height and shrinks with a resizing window/IME),
  with a floor at the measured compact five-row height:
  `expandedComposerInputCap(availableHeight, compactHeight) =
  maxOf(availableHeight * 0.75, compactHeight)`. In a short or bounded window
  or with the IME open where the available space is below the compact height,
  the expanded input therefore stays at the compact height instead of
  shrinking; Send/Add and the transcript stay in the window and the input
  scrolls internally. `Collapse` returns to the five-row compact layout;
  when the draft drops to five rows or fewer the button hides and the state
  resets to compact. A restored expanded state before a compact height has
  been measured collapses once so the floor can be measured. Focus is
  preserved across toggle taps and typing after expansion still reaches the
  draft; the expanded state is saveable per session.
- **Work details across chat re-entry.** Reopening a chat while an assistant
  step streams keeps the in-flight streaming thinking/answer rows and their
  attempt registrations across the host's history rebuild: on DSH,
  `TranscriptState.carryLiveStateFrom` carries the previous live
  streaming `think_*`/`asst_*` items and `attemptId -> {turn, step}` mappings
  for still-open turns and unsettled steps and inserts them at their previous
  positions relative to the durable rows; durable settlements and closed
  turns are excluded so stale state never resurrects. The DSH adapter also
  tracks a live-only transcript from a stream `start` frame before the first
  open (so a desktop-started step is visible on the first open) and prunes it
  at `turn/end`; tool items are still rebuilt from durable
  `tool/call`/`tool/result`. Streaming rows keep their original `createdAt`
  and later chunks keep updating the same rows. Pi's `sessions.open` already
  returned its live runtime transcript including streaming items and is
  unchanged. The app applies the host snapshot and live updates without
  change. Remaining limitation: a DSH helper that starts or reloads after an
  attempt's stream began cannot recover that attempt's pre-start text; the
  step appears when it settles durably and later steps stream live.
- **Version and release.** The app is version 1.5.1 (`versionName` "1.5.1",
  `versionCode` 8, minSdk 29, targetSdk 37, compileSdk 37); the public release
  adds `AgentLAN-v1.5.1.apk` with a SHA-256 checksum on the existing
  repository, signed with the same release key as v1.5, v1.4, v1.3, v1.2, v1.1
  and v1.0 so it installs as an update over any of them. `RELEASE-NOTES.md`
  lists the v1.5.1 changes in short bullets; v1.5, v1.4, v1.3, v1.2, v1.1 and
  v1.0 releases, artifacts and history are preserved. Host-side v1.5.1
  changes (autocomplete and the DSH re-entry fix) load after a host reload or
  restart: DSH `bash hosts/dsh/scripts/install-into-profile.sh` (never
  restarts DSH; restart `dsh web` once only if needed), Pi
  `hosts/pi/scripts/stop.sh` then `serve.sh`.
- **Verification limitation recorded for v1.5.1.** QA's device checks ran on
  the ASUS Android 15 (API 35) testing phone; the daily Android 17 phone was
  unavailable to QA. The v1.5 Android 17 local-network path was verified by
  the user on the Android 17 phone and is unchanged in v1.5.1. The
  device-verified artifact is the debug build (`versionName` 1.5.1,
  `versionCode` 8, SHA-256 `11d82a25...0547a`); the signed release APK is
  built from the same source and verified by signature, `zipalign`, badging,
  launcher-layer and checksum checks and was not installed on the phone.
  Autocomplete (DSH and Pi), re-entry work details, code-block numbering and
  composer checks ran against protocol-faithful fixture hosts with no model
  loaded; both live hosts were reloaded for v1.5.1 and connected read-only
  with no prompts. A DSH helper that starts or reloads mid-stream cannot
  recover that attempt's pre-start text. The wrapped four-line screenshot
  case was measured on the device but its capture contains a local path and
  is not published. The full list is in the root README and
  [testing.md](testing.md) section 5.10.

## 24. v1.5.2 additions (settled)

v1.5.2 extends the v1.5.1 composer autocomplete beyond prompt-capable
skills/templates and renders whole plans as Markdown. The additive wire
changes (`hostCommands`, `session.command`, `session.autocomplete` `include`,
candidate `label`, interaction `detailFormat`) are in
[host-protocol.md](host-protocol.md) sections 7, 8.4, 8.6, 8.10, 9.13, 9.18
and 14. Host package/hello versions stay `0.1.0`; the app is `1.5.2`
(versionCode 9, released as GitHub release `v1.5.2`). v1.5.2 adds no colour
tokens, adds no transcript item kind or event type, and keeps older hosts safe
because every new field/command is additive and capability-gated.

- **Composer autocomplete includes host commands.** On a host advertising
  `autocomplete` and `hostCommands` (DSH and Pi do; old hosts do not), the
  composer's existing `/` trigger requests `include: ["commands"]` and the menu
  lists the host-command group first, then the v1.5.1 catalog. DSH shows DSH
  web's faces and descriptions in its usage order — `Goal` (`/goal `),
  `Plan` (`/plan `), `Feedback` (`/feedback `), `Compact` (`/compact `),
  `Permission` (`/permission `) — then remaining host catalog rows (custom
  profile commands such as `/enhance`, `/pr`, `/review`, `/issue`) in DSH's
  name-sorted order. DSH's built-in `/export` is excluded from the menu
  (a phone cannot receive the browser ZIP download) and is refused with a
  clear error when typed; a plugin command named `file` or `model` keeps the
  same name-position rule. Pi shows only the new built-in `compact`
  (`Manually compact the session context`, `/compact `) before prompt
  templates, extension commands and skills; the installed `/plan` extension
  command remains an ordinary prompt-capable candidate, and a prompt/template
  row named `compact` is dropped while the built-in is offered. The menu keeps
  its flat host-ordered list (no section headers), renders `label` as the row
  title when present (otherwise `name`) with the description below, keeps tap
  and hardware Arrow/Enter/Tab insertion of the complete `/name ` with the
  caret after it, Escape dismissal, the bounded scroll, the explicit
  loading/empty/no-match/unavailable states and the `/` at position 0 trigger.
  Command and skill groups are ranked independently (a skill never outranks a
  command); with no query the host order is kept. Without `hostCommands`, or
  with `include` omitted, the request and catalog are exactly v1.5.1.
- **Sending a `/` line runs host commands.** With `hostCommands`, a normal
  Send (never an edit or retry) whose trimmed draft starts with `/` first
  calls `session.command(sessionId, trimmed, readyUploadIds)` (120 s timeout,
  because `/compact` summarizes a model context). `matched: false` has no side
  effects and the same original text and attachments are sent through
  `session.prompt`, so skills, templates and plain text behave exactly as
  before. A matched `success` clears the composer text and attachments, does
  not start a run, does not increment the prompt-submit counter, and shows the
  command's text as a dismissible notice; a matched `error` keeps the draft
  and attachments (the host also keeps the uploads) and surfaces the command's
  text (or `/<name> failed`); a protocol error (`not-supported`, `not-found`,
  `bad-request`, `busy`, timeout, or a matched reply without a `command`
  object) keeps the draft and is shown without silently falling back to a
  prompt. `/permission <preset>` applies directly on Send (no extra phone
  confirmation); command output is a transient notice, not a transcript row,
  and no plan-mode chip is added. Older hosts receive no `session.command`
  call and their send path is byte-identical to v1.5.1.
- **Whole plans render as Markdown.** When a plan-mode tool presents the whole
  plan, the Android chat renders the plan Markdown at its transcript position:
  an `exit_plan_mode` tool item whose complete `tool.input` is an object with
  a non-blank string `plan` starting with a level-1 Markdown heading
  (`^#\s+(\S[^\r\n]*)` on the trimmed plan) is a whole plan. Its exact `plan`
  string renders through the existing `MarkdownView` (headings, lists, code
  blocks with Copy code, tables, quotes, links, selection) with test tags
  `plan-<itemId>` and `plan-markdown-<itemId>`; raw JSON arguments, the tool
  output and the tool name are never shown, and the plan's own `#` heading is
  the title with no duplicate chrome. The rule has no status gate: a complete
  plan in a `streaming`/`running` item renders immediately (DSH keeps the tool
  running while the review is pending) and an approved, failed or dismissed
  call keeps its plan; a partial/raw arguments string, missing input,
  non-string/blank `plan` or heading-less plan keeps the ordinary tool row, so
  an incomplete plan is never shown as a plan and a plan is never inferred from
  `output` or prose. A whole-plan item is not folded into Work details (a turn
  with only a plan has no Work details group); partial/unrecognized
  `exit_plan_mode` items stay Work details members with today's raw tool row.
  Multiple plan calls render independently at their positions.
- **The DSH plan-review sheet renders the plan as Markdown.** DSH sets the
  additive interaction `detailFormat: "markdown"` for the single-question plan
  review whose `detail` is the full plan Markdown. The approval sheet renders
  that `detail` with `MarkdownView` (including code Copy and link handling)
  instead of plain small text; an absent or unknown `detailFormat` keeps the
  existing plain text, so old hosts and non-plan interactions are unchanged.
  The sheet stays one vertical scroll with the review options after the plan
  and no content heuristic.
- **Verification.** Focused Node tests (`hosts/shared`, `hosts/dsh`,
  `hosts/pi`), cross-host conformance (DSH host commands/`include`/export
  refusal/plan-review `detailFormat`; Pi `compact` include/command), Android
  JVM tests (protocol counts 24/18, `include`/label/`session.command`
  encoding, `PlanMarkdown` detection and Work details exclusion, controller
  command routing, version metadata) and Compose tests (candidate label row,
  plan Markdown row, approval-sheet Markdown vs plain detail) are added.
  `docs/testing.md` section 5.11 records the v1.5.2 verification commands,
  the ASUS Android 15 device results (281 instrumented tests plus the
  fixture-host host-command and plan-Markdown checks), the v1.5.1-release →
  v1.5.2-release in-place update and the release build; `v1.5.2` is the
  published tag and GitHub release with `AgentLAN-v1.5.2.apk`/`.sha256`.

## 25. v1.6 DSH 0.4 additions

v1.6 adapts the DSH helper and Android client to **DSH 0.4.0-rc.2** and adds
read-only support for DSH's **built-in Agent Teams**. The app is `1.6.0`
(versionCode 10); host package and `hello` versions stay `0.1.0`. v1.6.0 is
published as tag `v1.6.0` and a GitHub release with `AgentLAN-v1.6.0.apk` and
`AgentLAN-v1.6.0.apk.sha256` (see [RELEASE-NOTES.md](../RELEASE-NOTES.md)).
The Pi host is unchanged and keeps its v1.5.2 behavior. The additive v1.6 wire
fields are in
[host-protocol.md](host-protocol.md) sections 8.4, 8.11, 9.4, 10.10, 12, 13
and 14; the complete DSH 0.4 tool review is in
[dsh-0.4-tools.md](dsh-0.4-tools.md).

- **DSH 0.4 service migration.** The helper uses DSH 0.4's
  `modelController.catalog()` (with legacy fallbacks), `ctx.sessionSearch`
  search (with `searchStream` and bounded literal fallbacks), the workspace
  environment model (`environments.mainDirectory` and
  `workspaceRegistry.resolveBySession`), and DSH's current session, command,
  approval and query services. Session-local model and thinking changes use
  `resolveAgent` + `agent.model.select` without rewriting the profile or the
  global default. The helper requires DSH
  `>=0.4.0-rc.2 <0.5.0` and Node `^24.22.3 || >=26.13.1`; DSH 0.2.x host
  support is retired. DSH 0.4's workspace/session storage is not
  downgrade-safe without pre-0.4 backups.
- **Read-only built-in Agent Teams.** DSH 0.4's built-in Team mode and shared
  task board replace the removed third-party Agent Teams plugin. A host
  advertising the additive `agentTeams` capability supplies an optional
  `TeamState` on root `sessions.open` and replaces it with non-alert full
  `team` events. The Android app shows a `Team` chip only when the root chat
  has Team state and opens a bottom sheet with Team mode On/Off status (no
  switch), a failure banner, members, counts and the shared task board
  (status, subject, owner/unassigned, Ready/Blocked, blockers, readiness,
  write scopes, warnings, descriptions and metadata). Task descriptions and
  expanded text are bounded; the sheet updates live, restores from
  `sessions.open`, caches offline and clears when the capability is false or
  the chat is deleted. There are **no** claim, edit, complete, assign, delete
  or Team-mode toggle controls in the phone. Child/subagent sessions omit Team
  state; member activity is omitted unless DSH reports it.
- **Agent update and interaction mapping.** DSH 0.4 `subagent/catalog` v3
  names become the update labels, native agent messages become `Task message
  received`, and `subagent-settled` stop reasons map to the DSH web titles and
  statuses (including Out of room and Declined); historical third-party Agent
  Teams records remain readable. `intent.kind: "approval"` questions map to
  fixed-choice questions with no custom or Skip row. Plan review keeps
  `detailFormat: "markdown"` and the v1.5.2 whole-plan rule. Timed questions
  remain pending/answerable after expiry when the host uses that mode.
- **Safe generic rendering for every DSH 0.4 tool.** Unknown and new tools
  appear as ordinary collapsible tool rows with bounded briefs, Arguments and
  Output previews with Show all, host truncation notice, extra runtime
  arguments (including `sandbox_permissions`/`justification`) and metadata-only
  image/file attachment references. The host caps tool output at 262,144
  characters with an in-text marker and `outputTruncated`/`outputSize`, and
  falls back to the error reason when a failed result has no text. The app
  strips ANSI/control noise for display/copy and never auto-opens or
  auto-downloads tool output. Plan Markdown, plan-review Markdown, Team state
  and existing tool cards keep dedicated presentation.
- **Tool audit.** All 37 DSH 0.4 tool packages and 86 tool entries were
  reviewed. First-class phone scope remains read-only Agent Teams plus the
  existing plan, question/approval and session flows. Terminal, goal,
  schedule, document, present, PTC nested calls, worktree, exec-host, IM,
  browser/computer-use, plugin manager/market and LSP are generic rows or
  future candidates; no dedicated phone UI is added in v1.6. `todo_write` is
  configured but not exposed by the DSH 0.4 runtime observed here and stays on
  the generic path. Automated goal/schedule wake-up turns remain outside the
  AgentLAN agent-update mapping and can appear without a visible automated
  prompt; this is a recorded limitation for a later goal/schedule surface.
  Terminal output and other untrusted tool content remain untrusted text.
- **Verification.** See [testing.md](testing.md) section 5.12 and
  [dsh-0.4-tools.md](dsh-0.4-tools.md). The DSH 0.4 helper and protocol changes
  are verified with isolated real-DSH tests; Android version 1.6.0/10 has
  JVM/lint/build checks and device QA recorded there. The signed release APK
  (clean export, byte-identical across two clean builds, v2-signed,
  `zipalign`-verified, checksum recorded in the release notes) and the
  official v1.5.2 → v1.6.0 in-place update were verified as part of the
  release; public-safe device screenshots are in
  [verification/README.md](verification/README.md).

## 26. v1.6.1 additions (settled)

v1.6.1 changes the composer while a run is active, chat-list refresh, the
server menu, and transcript presentation. The app is **1.6.1** (versionCode 11);
host package and hello versions stay 0.1.0. v1.6.1 is published as tag `v1.6.1`
and a GitHub release with `AgentLAN-v1.6.1.apk` and
`AgentLAN-v1.6.1.apk.sha256` (see [RELEASE-NOTES.md](../RELEASE-NOTES.md)); the
previous public release remains v1.6.0. The additive wire changes are in
[host-protocol.md](host-protocol.md) sections 7, 9.9, 9.10, 10.4, 10.5 and 14;
verification is in [testing.md](testing.md) section 5.13; no colour tokens are
added ([theme.md](theme.md) section 14). No command, error code, event type or
transcript item kind is added.

- **Composer while working.** While idle the primary button is Send as before.
  While a run is active, an empty draft (no non-blank text and no attachments)
  shows **Stop**, and a non-empty draft shows **Send**. Normal Send while
  working uses the new device-local **Send while working** setting
  (`sendWhileWorking`, options **Queue** and **Steer**, default **Queue**,
  persisted). If the saved mode is not advertised, the action falls back to
  the other advertised mode without overwriting the saved preference. Hosts
  with neither capability keep the v1 behaviour: Stop stays on the primary
  button while running, the draft is preserved, and there is no long-press
  menu. Clients never send a follow-up to a host that did not advertise the
  mode. If Stop is not advertised, an empty running composer shows a disabled
  Send instead of Stop.
- **Long-press menu and accessibility.** On an active run, when the host
  advertises `queue` or `steer`, long-pressing the primary button opens a small
  vertical Material 3 menu above the button, end-aligned to its trailing edge,
  with **Queue**, **Steer**, **Stop** in that order. Unsupported rows are
  hidden; Queue/Steer are enabled only when the draft is ready to send (online,
  writable chat, not editing, no uploading or failed attachments, within the
  text limit, and non-blank text or a ready attachment), and Stop is disabled
  while stopping. Stop remains available when the draft is blocked or a send
  is in flight, and the menu is available while the primary button is disabled
  for those reasons. Tapping an enabled row performs Queue or Steer for that
  one message without changing `Send while working`; Stop ends the run. The
  menu dismisses on item tap, outside tap or Back, and long-press does not also
  trigger the primary action. The primary button's content description names
  the effective action (`Send, queue for after the current reply`,
  `Send, steer the running reply`, `Stop response`, or `Send`), and it exposes
  a long-click `Send options` action plus enabled/disabled Queue, Steer and
  Stop custom actions for TalkBack. Menu rows carry the host-independent
  descriptions `Queue. Send after the current reply.`, `Steer. Redirect the
  running reply now.` and `Stop. Stop the running reply.` There is no menu
  while idle or on a legacy host.
- **Follow-up delivery.** A running prompt is sent with
  `delivery: "queue"` or `"steer"` only when the host advertises that mode;
  idle prompts, edits and retries never carry `delivery`, and edits/retries
  are never queued or steered. Queue is delivered after the current reply or
  turn; Steer is delivered into the running turn before the next model call.
  Neither starts a new run at acceptance. The app does not invent a transcript
  bubble: the host publishes the user item later with the returned
  `userItemId`. On acceptance the composer clears and shows
  `Queued for after the current reply.` or `Sent to steer the running reply.`
  (unless the host started a new run or handled it immediately, in which case
  no queued notice is shown); errors keep the draft and attachments and never
  fall back to the other mode, Stop or a plain prompt. A queued acceptance
  keeps the active run; if the run ended before the host handled the prompt,
  the client follows the returned run identity. Uploads are consumed on
  acceptance and limits are unchanged. A sent `/` line while running still
  tries `session.command` first: a matched success clears the draft and keeps
  the active run, a matched error or protocol error keeps the draft, and only
  `matched: false` falls through to the follow-up prompt with the chosen
  delivery. There is no pending-follow-up list, count, reorder or cancel-one
  control.
- **Stop discards pending follow-ups.** `session.stop` cancels the run and
  discards pending follow-ups accepted with `delivery` for that session, on
  both DSH and Pi. The DSH helper clears DSH's pending inbox; Pi sends
  `clear_queue` before `abort` because abort alone would continue queued
  messages. An idle agent holding pending follow-ups is cleared and reports
  `stopped: false`. Discarded inputs never appear in the transcript later.
  This differs from DSH Web's own Stop, which keeps its inbox, so the helper
  gives AgentLAN a clean stop with no queue/resume surface; see the protocol
  and DSH README for the host contract.
- **Host protocol additions.** `session.prompt` gains an optional additive
  `delivery` (`"queue"` or `"steer"`) and optional result fields `queued` and
  `delivery`; `queue` and `steer` are appended after `agentTeams` (27 capability
  keys total). A running prompt without `delivery` is still `busy` on old
  clients, and delivery is rejected with `editOf`/`retryOf` or when the mode is
  not advertised. No command, error code, event type or transcript item kind is
  added. On DSH, queue/steer forward the mode to the session controller and
  start no new run; the returned deterministic user item id matches the
  durable item later. On Pi, follow-ups use the RPC prompt
  `streamingBehavior` values `followUp`/`steer`, and queued/handled/started
  dispositions and `queue_update`/user `message_start` map to the returned
  user item. Follow-up items may omit delivery ticks when the host cannot
  attribute a separate engine request; ticks never move from the opening user
  item to a follow-up.
- **Chat-list refresh (v1.6.1).** The online, non-search chat list, both
  populated and empty, can be pulled down at the top; the gesture uses
  Material 3 pull-to-refresh and calls the same refresh as the top-right
  Refresh arrow. Pull-triggered refreshes have a 500 ms cooldown, the refresh
  path is single-flight (a second arrow, pull, focus or lifecycle refresh while
  one is in flight makes no extra request), and the pull gesture is not attached
  offline, while connecting or while search is showing. A failed refresh keeps
  the previous list and cached time and shows the existing error/Retry row.
  While loading or refreshing, the top-right arrow rotates 0→360° over 800 ms
  with linear easing and repeats only while syncing; it stays static otherwise
  with its fixed 48dp touch target. Its content description is
  `Refreshing chats` while syncing and `Refresh chats` otherwise; the animation
  itself is not announced.
- **Server menu cleanup (v1.6.1).** The Connections sheet opened from the
  top-left server name no longer has a Theme title or System/Light/Dark rows;
  Add connection and Settings remain. Theme is set only in Settings >
  Appearance and is unchanged there.
- **Chronological Work details (v1.6.1).** Work items keep the existing
  definition (thinking, or tool rows that are not a complete whole-plan
  Markdown row). A Work details group is now a maximal adjacent run of work
  items within the same assistant turn/run: every non-work item and every
  turn/run change ends the group. Assistant replies, user/steering messages,
  whole-plan rows, notices and errors, and agent updates therefore keep their
  true positions and interleave with work groups instead of all work appearing
  at the top. A tool call does not split its group; a work item after an
  assistant reply starts a new group at its original position. Group keys,
  member order, `Think` rows and member behavior are unchanged. All split
  groups of a turn share its status and timing: while running each shows its
  own live activity title; finished turns show `Completed` on every earlier
  split group and the existing `Completed in <duration>` (or `Completed` when
  timing is unknown) only on the final split group; stopped/failed groups keep
  `Stopped`/`Failed` without a duration. The existing collapse timing applies
  to all groups of a turn together; Verbose still never auto-collapses, and the
  existing 1dp separator appears before an assistant message following a group
  at each chronological boundary. DSH's step/process tree, per-group category
  summaries, separate completion-duration row and whole-Turn control are not
  reproduced.
- **Replies After Collapse setting (v1.6.1).** Settings > Chat display gains
  **Replies After Collapse** immediately after `When to Collapse Work Details`:
  description `Choose which assistant replies stay visible when work details
  collapse`, options **All replies** and **Final answer only**, default **Final
  answer only** (`foldedReplies`, persisted; missing, unknown or wrong-typed
  values fall back to Final answer only without losing other settings). The row
  is hidden while Work details is Verbose, and the saved value remains and
  applies again when leaving Verbose. `All replies` keeps every assistant reply
  visible outside folding, as before. `Final answer only` folds temporary
  replies once their exchange is eligible; the setting applies live to the open
  chat.
- **Final answer, temporary replies and eligibility.** An exchange is the
  contiguous span of items sharing a non-blank `runId` (falling back to the
  assistant-turn span when no run id is present); a new run id starts a new
  exchange, and steering/user items with the same run id stay in it. A visible
  assistant reply is an assistant message with non-blank text or an attachment.
  The final answer is the last visible assistant reply in the exchange when it
  is settled and no work item occurs after it; every other visible assistant
  reply is temporary. With no such candidate, all visible replies are
  temporary. While the exchange is active nothing is hidden. Temporary replies
  fold only when the setting is Final answer only, the mode is not Verbose, the
  exchange finished normally (not active, a finished terminal outcome or a
  closed history turn with no stopped/failed marker, not stopped/error), and
  there is no interleaved user input in the exchange (a user message after
  process evidence, i.e. after work or a visible assistant reply; consecutive
  opening user messages before any process evidence do not count), and at
  least one temporary reply has an owner. Timing follows the existing
  `When to Collapse Work Details` setting: **On completion** makes an exchange
  eligible when it finishes normally; **On next message** keeps the latest
  exchange open (including in history) until a later opening user
  message/exchange exists, while older finished exchanges fold; a queued or
  steered input not yet published as a user item does not end the exemption.
  Stopped, failed or steered turns and exchanges with no Work details group
  keep all replies visible. No synthetic group is created. Notices, errors,
  plan rows and agent updates are never temporary assistant replies; a plan row
  after the last reply prevents that reply from being a final answer, and
  agent updates remain top-level and do not invalidate a final answer.
  History, reconnect and offline-cache presentation uses the same rules; no
  extra persisted fold state is added, and manual group expansion remains
  view-lifetime and resets on reopen.
- **Reveal rules.** A temporary reply's owner is the nearest preceding Work
  details group in the same exchange, else the nearest following group; an
  exchange with no group has no owner and keeps all replies visible. When an
  eligible exchange's owner group is collapsed, its temporary replies are
  omitted at their original positions and absent from semantics; expanding the
  owner reveals them immediately as normal top-level assistant messages at the
  same chronological positions. They never become group members and are never
  duplicated inside a group. This is AgentLAN's mapping of DSH's folded
  replies: DSH Web defaults to All replies and has a whole-Turn control, while
  AgentLAN defaults to Final answer only by user decision and reveals temporary
  replies through the adjacent Work details group.
- **Version and verification.** The app is 1.6.1/versionCode 11 and is published
  as tag `v1.6.1` with the signed `AgentLAN-v1.6.1.apk` and its `.sha256`
  checksum. [testing.md](testing.md) section 5.13 records the suites and device
  QA: shared 137, DSH 181, Pi 104, conformance 32 and root 454 Node tests,
  Android JVM 833 in 69 classes, lint 0 errors, instrumented `OK (321 tests)`
  in 34 classes, and fixture-host manual QA on the ASUS Android 15 phone. The
  signed release APK was built from clean exports and verified by signature,
  `zipalign`, badging, checksum and byte-identical clean builds (including the final
  release tree). No live DSH/Pi
  host or model was used, no release-key v1.6.0 → v1.6.1 update was run, and the
  live DSH profile was not reloaded (it remains on the v1.6.0 helper); the
  legacy-host fallback and custom accessibility actions are covered by
  automated tests.
