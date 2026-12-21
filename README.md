# AgentLAN

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network, and the phone shares the same live conversation as the computer, so you
can answer questions and stop work from either screen. The repository contains
the phone app, the computer-side programs it talks to, and the tests and
instructions needed to run them. The current release is **v1.5**; the v1.5
changes are listed in [`RELEASE-NOTES.md`](RELEASE-NOTES.md) and the settled
behaviour is in [`docs/product-brief.md`](docs/product-brief.md) section 22.
The v1.4, v1.3 and v1.2 additions are recorded in sections 21, 20 and 19; the
v1.1 colour, chat-presentation, permission, shutdown and thinking contracts
remain in [`docs/v1.1-interaction-spec.md`](docs/v1.1-interaction-spec.md),
with the v1.2, v1.3, v1.4 and v1.5 element-to-colour and typography mappings
in [`docs/theme.md`](docs/theme.md) sections 7, 8, 9 and 10.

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
  Compose, minSdk 29, targetSdk 37).
- **The keyboard opens only when you ask.** Opening a chat and returning to
  the app from another app never raises the soft keyboard by itself: leaving
  the foreground and coming back (including after Android recreates the
  activity) clears text-entry focus and hides the IME, while the chat draft,
  composer edit state and chat-list search text are preserved. Tapping the
  composer or the search field opens the keyboard again. The same guard
  applies to the rename dialog and the connection/approval sheets.
  From v1.4 the chat **lifts above the open keyboard**: the transcript
  viewport, composer and newest content end just above the keyboard, and a
  newest reply taller than the screen shows its **end** above the composer
  instead of its beginning. This relies on the platform reporting
  `WindowInsets.ime`; a floating or hardware keyboard that reports no IME
  inset leaves the layout in place (the best available behaviour), and if the
  OS resizes the window instead, the viewport-change observer still pins the
  bottom.
- **Connections** are a flat list of named LAN address-and-port entries. Add a
  connection by Wi-Fi discovery (mDNS `_agentlan._tcp`), by typing the LAN
  address and the six-digit PIN printed by the host, or by scanning a pairing
  QR offered by the host (the Pi desktop page renders one; the DSH pairing page
  shows the pairing URI and QR fields). The app fetches `/agentlan/v1/info`,
  detects DSH or Pi automatically and never asks for a harness type. Edit,
  remove and switch connections; only the active connection's chats are shown.
- **Local-network and nearby-device permissions and auto-discovery.** From
  v1.5 the app targets Android 17 (API 37) and requests local network access
  explicitly on Android 17+. The first time the Connect screen is active, an
  in-app `Allow local network access` rationale explains that Android 17
  blocks apps until local network access is allowed; `Allow` opens the system
  `ACCESS_LOCAL_NETWORK` request and `Not now` launches no request. A denial
  shows an inline banner `Local network access is off. Allow it to connect to
  AgentLAN hosts on your Wi-Fi.` with `Allow local network` (which re-shows the
  rationale) or `Open settings` after a permanent denial; Settings has a
  **Local network** section with the status, description and the same actions.
  Discovery is gated on that permission, manual entry and QR pairing open the
  audience first, and a cold start with saved hosts but no permission lands on
  the Connect screen with guidance instead of timing out; on Android 10 to 16
  the local-network section shows `No local-network permission is needed on
  this Android version.` and no local-network UI or request appears.
  On Android 13+ the nearby-device flow is unchanged: after local network
  access is allowed (or when it is not applicable), an in-app `Allow nearby
  devices` rationale explains the permission before the system
  `NEARBY_WIFI_DEVICES` dialog; the permission is declared with
  `neverForLocation`, and no location permission is requested. `Not now`
  launches no request; `Find hosts on Wi-Fi` launches the system dialog. A
  denial shows an inline banner with `Allow nearby devices`; a permanent
  denial shows `Open settings`. Settings has a **Nearby devices** section with
  the permission status, its description and the same actions. Android 10-12
  needs no nearby-device permission and auto-starts discovery.
  Discovery auto-starts when the Connect screen is active and the permissions
  are granted, stops when the screen leaves, and shows `Found on this network`
  results with a `Use` action that opens the manual PIN sheet prefilled with
  host and port. Manual entry and QR scanning never need the nearby permission
  and stay available in every permission state. The hosts advertise
  `_agentlan._tcp` on the private LAN interfaces, excluding overlay/CGNAT
  interfaces; after a host update, reload or restart the host so the new host
  code (the v1.5 file download, custom question answers, new-chat defaults and
  reliability, DSH banner, running and transcript fixes and Pi desktop page,
  the v1.4 DSH helper activation guard and installer validation, the v1.3
  read-only sandbox policy and agent/team update rows, the v1.2 delivery
  ticks, turn timing and runtime thinking catalog and the v1.1 mDNS binding) is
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
  From v1.5 a row shows `Working` only while a live run is confirmed: a
  terminal run event settles the row even if the host summary still says
  running, a history load or reconnect uses the host's `activeRun` rather than
  the summary flag, cached lists never confirm `Working` on their own, and a
  later stale summary cannot rekindle it until a fresh refresh. The last known
  list is cached for offline reading.
- **Native chat** renders the normalized transcript DSH-style: user messages
  as a right-aligned restful green bubble (v1.5: light `#DCF2E0` / dark
  `#1E3A2B`) with the unchanged Body text (`#202124` / `#E8EAED`); a long user
  bubble grows to 17/20 (85%) of the transcript's available width without the
  old fixed 340 dp cap and with no blank strip above the ticks, and a short
  bubble stays just text plus the tick pair;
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
  neutral Subtle. It adds no boxes or cards. From v1.5 the thinking member row
  is titled `Think` (it was `Thought Process`), a thin 1 dp neutral-gray
  separator (`outlineVariant` `#DADCE0` light / `#3C4043` dark) marks a Work
  details group before its assistant answer, and each Work details group
  starts at a host run boundary so the captain's main-session thinking and
  tool calls in Agent Teams chats stay with their own update rows and answer
  instead of being folded into an older group. Thinking and tool member rows
  exist only inside an expanded group and show full thinking text,
  pretty-printed tool arguments, output and one-line briefs according to the
  selected mode. Streaming items update live over the WebSocket; the history
  is the host's shared desktop history.
  **Chat scrolling follows ChatGPT/Gemini behaviour.** A chat opens at the
  newest message. While you are at the bottom, the view stays pinned to the
  bottom as messages, streaming text, thinking, tool calls and Work details
  content grow, as rows change height, and when the keyboard, viewport or
  rotation changes the layout (v1.4 makes this pinning positional and
  layout-observed rather than tied to a newest-content marker). Once you
  scroll up, none of these move the view and the messages you are reading keep
  their exact positions and bounds, including while new content arrives. From
  v1.4 an icon-only `Jump to latest` circular button (48dp touch target, 24dp
  downward arrow, accessible label `Jump to latest`, no visible text) overlays
  the bottom of the transcript whenever you are at least roughly **half a
  screen** away from the bottom, whether or not new content has arrived; it is
  hidden when you are closer than half a screen, at the bottom, while pinned,
  or when the chat is empty. Tapping it scrolls to the latest and pins new
  content; sending a prompt (or retrying) always jumps to the latest. The
  distance is exact when the newest entry is composed or its height was
  measured before, and uses a 56dp estimate for never-composed new rows, so
  the half-viewport boundary is approximate in that edge. A reconnect that
  replaces the history keeps your place or stays pinned at the bottom.
  From v1.5 two bare up/down arrow glyphs (36 dp wide x 7.5 dp high, 2 dp
  round stroke, black in light mode and white in dark mode, dimmed when
  disabled) float over the right edge of the chat, vertically centred as a
  pair with no background, no ripple and no reserved gutter, on 48 dp touch
  targets labelled `Previous user message` / `Next user message`. Up jumps to
  the closest user message above the first visible entry (so a long assistant
  answer goes to the prompt that produced it) and Down to the closest below;
  both align that user message's top with the transcript top. The ends are
  disabled when there is no target, and a jump from the freshly opened,
  bottom-pinned state no longer snaps back to the bottom (v1.5).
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
  **Symbols are sized like the surrounding text:** content actions (Copy
  message/response/code/thought/tool/notice/error, Edit, Retry) use a 16dp
  glyph and composer actions (Add attachment, Send, Stop, Remove attachment)
  an 18dp glyph at the default Small text size, while every action keeps its
  48dp touch target, alignment, gating and exact accessibility label. From
  v1.4 the glyphs follow the selected whole-app text size (20.8dp content and
  23.4dp composer glyphs at Large); the 48dp touch targets, labels and
  placement do not change. From v1.5 every message whose host data carries a
  real timestamp also shows it in the action row in Subtle: for user messages
  the row is right-aligned with the time immediately left of Copy/Edit (toward
  the centre); for assistant messages the actions are on the left and the time
  is immediately to their right. The format follows DSH web: `HH:mm` on the
  same day, `M/d HH:mm` earlier the same year, `y-M-d HH:mm` in another year;
  a missing timestamp shows no time rather than an invented one.
  Long-press uses Android's native text selection.
- **Subagent and Agent Teams updates as collapsed rows.** When the host
  advertises `agentUpdates` (DSH), subagent settlements, Agent Teams member
  reports, plan notices and team creation cards render as collapsed, unboxed
  inline rows in the main conversation: an 18dp disclosure chevron, the host
  title, a `label · summary` line and a right-aligned status. Tapping a row
  expands its full durable text plus `Members` and `Tasks` snapshots inline;
  `Copy notice` appears only while expanded, and collapsed rows have no
  content actions. Rows are top-level transcript entries (never Work details
  members), start collapsed on history and reconnect, survive scrolling and
  live additions while expanded, and live updates arrive collapsed. Hosts
  without the capability (Pi) keep the plain notice cards.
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
  A new chat uses the host harness's own new-chat default level (DSH's saved
  `agentDefaultModel` selection or the chosen model's DSH default; Pi's saved
  per-model/global default clamped to the chosen model's levels), never a level
  retained from another chat.
  From v1.5 the composer Add and Send/Stop glyphs share the exact vertical
  centre of the rounded composer box and the message input, with their 48dp
  touch targets and text-sized glyph rules unchanged.
  While a run is active, the Stop
  symbol replaces Send (Send is disabled while working): there is no queue, no
  steer and no voice input. Send is disabled while offline or while uploads are
  pending or failed. Drafts auto-save per chat.
- **Delivery ticks** are always visible at the bottom-right of every user
  bubble, inside the green bubble: two check glyphs (`Sent` then `Read`,
  11 dp each, 19 dp together with a slight 3 dp overlap from v1.5), gray when
  off (Subtle `#3C4043` light / `#BDC1C6` dark) and accent blue when on
  (`#1967D2` / `#8AB4F8`), with a red exclamation (`Delivery failed`, Error
  `#C5221F` / `#F28B82`) replacing them when sending failed. Each glyph has an
  exact content description and On/Off state description. With no delivery
  signal, or on a host that does not advertise delivery state, both ticks are
  shown gray/off rather than hidden. The delivery semantics are unchanged:
  Pi/local is exact (Sent when the message reaches the LLM engine after any
  prefill preparation such as model loading has finished and prefill has just
  begun, Read when prefill is done and the model starts thinking, calling a
  tool or answering; no tick while the model loads and a long prefill shows
  only Sent), and DSH/cloud approximates (Sent when the request is sent to the
  engine, Read at the first thinking, tool-calling or answering output). Per
  run at most one of each tick and ticks never downgrade.
- **Approvals and questions** arrive as blocking thumb-height bottom sheets over
  the chat, queued FIFO with an "N more waiting" indicator. Supported kinds are
  confirm, choice, free text, editor content and question batches (plan review
  is a generic question batch); sheets show an expiry countdown or "Timed out"
  and inline errors. Any attached device or the desktop can answer; the first
  accepted answer settles the interaction and every device clears it. Offline, a
  waiting banner replaces the sheet. Pending interactions are part of the
  session snapshot, so reconnecting shows them again. From v1.5 a choice or
  question sheet on a host advertising `questionCustomAnswers` (DSH) matches
  DSH web: radio rows for single-select, checkbox rows for multi-select, a
  `Type your answer` text row (single-select custom replaces the option;
  multi-select keeps the selected options and adds the trimmed custom text),
  a `Skip` action only when the question allows an empty answer (sent as
  `{selected: []}`), and the same per question in a batch; a blank answer
  disables Submit, and host validation errors stay inline for retry. Hosts
  without the capability (Pi) keep the earlier option-only sheets.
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
  From v1.5 viewing a chat (opening it from the list, a deep link, a
  notification, a new chat, or returning to the app with the chat open)
  automatically withdraws that chat's pending approvals, questions, runs and
  chat errors: only that chat's notifications are cleared, other chats,
  connections and host-level alerts are untouched, a dismissed pending
  interaction is not reposted on later snapshots, reconnects or service
  restarts, and new interactions after leaving the chat notify again.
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
  Chat display, Notifications, Local network (v1.5), Nearby devices, Alerts,
  Sandbox permissions, Background, Battery. The **Local network** section
  shows the Android 17+ permission status (allowed, off with `Allow local
  network` and `Open settings`, or `No local-network permission is needed on
  this Android version.` on Android 10 to 16) with the explanation that
  Android 17 requires local network access and AgentLAN never sends
  information off the network.
  It holds the theme and, from v1.4, the **whole-app text size**: Appearance
  has a `Text size` heading, a description (`Small is the current default`),
  `Small` / `Normal` / `Large` radio rows and a live preview card showing
  `Preview · <preset>`, a chat text sample, a monospace code sample and a
  caption. Selecting a preset applies it immediately across the whole app
  (chat, Markdown and code, lists, settings labels, dialogs, sheets and
  controls) and persists it; Small is the default and the existing size. The
  presets multiply Material typography by 1.0, 1.15 and 1.30; the platform
  font scale still applies on top when sp converts to pixels, while dp
  geometry and all 48dp touch targets stay unchanged. The choice is stored in
  `settings.json` (`textSize`; omitted at Small and unknown or missing values
  fall back to Small without losing other settings). It also holds the two
  **Chat display** settings (`Work details` and
  `When to Collapse Work Details`, see above); notification state with an
  explanation dialog before the system permission prompt ("Allow
  notifications?" explains that alerts include connection, chat, kind and a
  short preview and never PINs, cookies or full transcripts) and shortcuts to
  notification settings and battery optimization when relevant; the **Nearby
  devices** status, description and `Allow nearby devices` / `Open settings`
  actions; per-connection alert switches (default on; connections without a
  saved PIN show "Alerts need a saved PIN for this host." and are not watched);
  the read-only **Sandbox permissions** section for the active host (see
  below); the **Background** status, supporting texts and `Stop AgentLAN`
  button; and the alert service summary. Turning alerts off for a connection
  withdraws its notifications while the service keeps watching other eligible
  hosts; the same switch is in the connection edit sheet. The footer reads
  "AgentLAN is local-network only. No cloud, no accounts, no telemetry."
  The **Sandbox permissions** section shows the active host's current policy
  when the host advertises `sandboxPolicy`: `Host default for new chats on
  <name>`, then Mode, Approval, Preset and Workspace root using the host's own
  labels and ids verbatim, followed by "Read-only. Sandbox permissions are
  controlled by the host." A host with no sandbox layer (Pi) shows `Not
  supported by this host`; a capability-true host with no policy shows
  `Sandbox permissions unavailable`, and offline, connecting and no-connection
  states have their own messages. It updates live from `hello`/`catalog`
  changes without reconnecting and offers no edit control in any state.
- **Theme and identity:** follows the system theme with a manual override
  (System, Light, Dark). The app uses the exact dual-mode palette from the
  [v1.1 interaction specification](docs/v1.1-interaction-spec.md), with the
  v1.2, v1.3, v1.4 and v1.5 element-to-colour and typography mappings in
  [docs/theme.md](docs/theme.md) sections 7, 8, 9 and 10.
  **Light:** page `#FFFFFF`, surfaces `#F8F9FA` and `#F1F3F4`, Body `#202124`,
  Accent `#1967D2`, Success `#188038`, Error `#C5221F`, Subtle `#3C4043`, Muted
  `#80868B`, user bubble `#DCF2E0` (green, v1.5; it was `#E8EAED` in
  v1.1-v1.4). **Dark:** page `#000000`, surfaces `#121214` and `#1E1F22`, Body
  `#E8EAED`, Accent `#8AB4F8`, Success `#81C995`, Error `#F28B82`, Subtle
  `#BDC1C6`, Muted `#80868B`, user bubble `#1E3A2B` (green, v1.5; it was
  `#2A2B2E`). Every Material 3 colour role is defined explicitly in both modes,
  so no baseline palette colour leaks into cards, sheets, dialogs, menus or
  fields. From v1.2 assistant prose uses Body (`#202124`/`#E8EAED`) instead of
  Success; from v1.5 the user bubble is the restful green above with Body text
  (13.66:1 light / 10.28:1 dark), and the Sent/Read ticks use Accent blue when
  on and Subtle gray when off (>=4.5:1 on both greens), with Error red for a
  failed send; fenced code uses `codeBackground` (`#FFFFFF` / `#1A1A1D`) with
  the five exact code token colours. The Work details header is Accent only
  while running and Subtle when completed, stopped or failed. v1.3 adds no
  tokens: agent update rows are unboxed with
  Body titles, Subtle summaries and status tones (Accent while running,
  Success when completed, Error when failed, Subtle for neutral states such as
  Staged); the v1.3 `Jump to latest` pill record is `surface` with a 3dp
  primary tonal elevation, Body label and Accent arrow. v1.4 adds no tokens
  either: the Jump to latest control is now an icon-only 48dp circular
  `surface` button with a 3dp primary tonal elevation (and 3dp shadow) and an
  Accent 24dp down arrow; the text-size preview card is `surface` with an
  Accent label, Body sample and Subtle code/caption; the selected text size
  scales the existing typography. v1.5 adds the green user bubble, the
  black/white user-navigation arrow glyphs (enabled `#000000` light /
  `#FFFFFF` dark, disabled `#5F6368` / `#9AA0A6`; no background) and the
  `outlineVariant` separator (`#DADCE0` light / `#3C4043` dark); the exact
  mappings and contrasts are in [docs/theme.md](docs/theme.md) section 10.
  Body reaches AAA (16.10:1 light / 17.42:1 dark, and 13.66:1 / 10.28:1 on
  the green bubble); other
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
  AgentLAN host protocol for every host. It provides protocol validation
  (22 capability keys, 9 event types), normalized models (including the
  additive per-model `thinking` / `defaultThinking` fields, arbitrary level
  ids/labels/order and the live `catalog` replacement event with its
  `refreshCatalog` hook and `host.applyCatalog()`, the additive read-only
  `SandboxPolicy` / `normalizeSandboxPolicy` on `hello`, `catalog` and session
  summaries, the additive `AgentUpdate` payload on notice items with
  `normalizeAgentUpdate`, optional user-item `turn` timing with its
  `normalizeTurnTiming` validator, authenticated host-file downloads
  through `fileDownload` / `GET /agentlan/v1/download`, and DSH web-style
  custom question answers / multi-select choice fields through
  `questionCustomAnswers`; `/info` never carries a sandbox policy), the
  interaction store, the mode-0600 PIN file and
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
  delivery state. It advertises `sandboxPolicy` when DSH's own policy services
  are mounted and reports their current read-only policy (mode, approval,
  preset, workspace root and DSH's own labels) on `hello`, `catalog` and
  session summaries; it never writes a permission, and `/info` carries only
  the capability flag. It also advertises `agentUpdates` and folds the main
  session's durable log into collapsed `agentUpdate` notice rows: Agent Teams
  member reports and plan notices, `agent_teams_create` team cards with
  members and tasks, and `subagent-settled` settlements. Rows rebuild
  identically from live events, history and reconnects and are never folded
  into Work details. It validates and normalizes `session.setThinking`,
  `session.setModel` and `sessions.create` against the selected model. A new
  chat without `model`/`thinking` follows DSH's own `agentDefaultModel`
  selection (the same default as the DSH web/TUI new chat) and does not call
  `selectModel`, so it cannot overwrite DSH's saved default or inherit a level
  from another chat; an explicit model uses that model's
  `reasoning.defaultEffort` when DSH advertises one, otherwise DSH's provider
  default. It builds the new-chat summary from the creation data instead of
  scanning the full session list, and installs AgentLAN model/thinking
  selections session-locally (`selectForNextRequest`) so creating a chat or
  changing model/thinking does not save DSH's global default or rewrite the
  profile patch that triggers a live reload and drops connected clients. Its
  DSH console launch banner is brief and single: the full LAN
  `Address: <host>:<port>` line(s) and `PIN: <pin>` only (no title line),
  printed once per DSH process even when DSH re-applies the plugin on a live
  profile reload. It keeps the captain's main-session thinking/tool items complete and
  ordered alongside collapsed Agent Teams update rows: live events and stream
  frames arriving during `sessions.open` are buffered and replayed, and
  streamed thinking/answer items keep their stream start `createdAt` in both
  live and history. DSH Running/activeRun summaries follow the host's tracked
  run and DSH live status, not a stale list row: `turn/end` settles and
  broadcasts the corrected summary, and `sessions.open` reconstructs a durable
  open turn only when the live agent is actually running. It
  serves a loopback-only
  pairing page at `http://127.0.0.1:3083/pair` with the PIN and pairing
  URI/QR fields. From v1.4 the installer treats DSH launchability as a
  precondition: it validates the existing profile with DSH's boot-free
  `dsh --profile web --dump-config` before changing anything, writes
  `cordis.patch.yml` atomically with a timestamped backup, and validates the
  profile after the edit, restoring the previous patch if the edit would stop
  DSH from starting. A synchronous helper configuration error is caught and
  logged (`agentlan-dsh: host failed to start:`) so a bad helper row cannot
  break DSH plugin activation, and `hosts/dsh/scripts/dsh-launch-diag.mjs`
  diagnoses a DSH launch failure (profile parse, helper links, launcher-log
  signatures and recovery steps). The full behaviour and the external
  port-8080 router conflict are documented in
  [`hosts/dsh/README.md`](hosts/dsh/README.md#dsh-launch-preflight-and-recovery).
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
  and order) and normalizes model/thinking changes the same way as DSH. The
  catalog probe also asks Pi for each model's new-chat thinking default
  (`set_model`/`get_state` control commands only), so a new chat uses the same
  per-model/global Pi default clamped to the chosen model's levels as the Pi
  TUI, never the first level by accident or a level from another chat. Live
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
  if the helper does not return; a restart ends active DSH sessions) so the
  v1.5 file download, custom question answers, new-chat default and
  reliability, DSH banner, running and transcript fixes, the v1.4 helper
  activation guard and installer validation, the v1.3 read-only sandbox policy
  and agent/team update rows, the v1.2 delivery ticks, turn timing and runtime
  thinking catalog and the v1.1 mDNS binding are loaded; Pi's v1.5 host code
  (file download, new-chat default, Pi desktop page) and its earlier code load
  after `hosts/pi/scripts/stop.sh` then `serve.sh`.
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
- **Sandbox permissions are read-only (v1.3 and later).** The app shows the
  active host's current policy from `hello.sandbox`/`catalog.sandbox` and
  offers no
  edit control; the v1 protocol has no setter command. DSH's sandbox
  vocabulary covers file effects for confined commands and file tools and does
  not manage network access, so no network field is sent. Hosts that cannot
  read their policy (Pi) advertise `sandboxPolicy: false` and the section
  shows `Not supported by this host`.
- **Agent update rows follow the host.** DSH folds subagent and Agent Teams
  records from the main session's durable log; Agent Teams board state held
  only in the plugin's own state files is not read, so the inline `Tasks` plan
  comes from the team creation call and later notices. The app adds no side
  window or task board, and hosts without `agentUpdates` (Pi) show plain
  notice cards. Expanding a row while pinned at the bottom keeps the view
  pinned to the new bottom (v1.4 positional pinning); a scrolled-up reader is
  never moved.
- **DSH launch reliability is partly outside the app.** The `dsh` wrapper
  starts `ai-mode server router` before DSH itself. v1.4 adds the helper
  activation guard, the installer's profile validation/backup/rollback and
  `hosts/dsh/scripts/dsh-launch-diag.mjs`. The port-8080 orphaned-router cause
  is fixed in the external local-ai router manager (`swift_inference.py`:
  verified stop that never signals an unverified process, adoption of a
  compatible live router, and no deletion of tracking state while the router
  is alive). Manual `ss -ltnp 'sport = :8080'` and `fuser -k 8080/tcp` remain
  the fallback for an incompatible port owner and before the installed copy is
  updated. In a sandbox that mounts `~/.dsh` read-only, the diagnostic's
  `dsh --dump-config` step cannot run against the live profile; the profile
  itself can be checked from an isolated copy.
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
- **Jump to latest and keyboard-lift limits (v1.4).** The half-viewport
  threshold is exact when the newest entry is composed or its height was
  measured, and uses a 56dp estimate for never-composed new rows, so the
  boundary is approximate in that edge. The floating 48dp arrow can overlap
  part of the newest visible row near the bottom of the transcript.
  Keyboard-lift relies on the platform reporting `WindowInsets.ime`: a
  floating or hardware keyboard that reports no IME inset leaves the layout in
  place; if the OS resizes the window instead, the viewport-change observer
  still pins the bottom. Only Gboard was exercised.
- **Whole-app text size limits (v1.4).** The presets multiply Material
  typography (1.0, 1.15, 1.30) plus text-adjacent chat action glyphs and
  Markdown layout widths; dp geometry, non-chat icons, 48dp touch targets and
  the platform font scale are unchanged. Wide Markdown tables scroll
  horizontally at Large. Small is the default and omits `textSize` from
  `settings.json`; missing, null, unknown or wrong-typed values fall back to
  Small without losing other settings.
- **No Play Store release.** Install the signed release APK from the GitHub
  Release (`AgentLAN-v1.5.apk` with its `.sha256`; v1.4, v1.3, v1.2, v1.1 and
  v1.0 remain available), or build and install the debug APK from this
  repository.
- **Local-file downloads reach any file the host account can read (v1.5).**
  The user explicitly chose this over a workspace-only restriction. The
  download endpoint requires the session cookie, the private-LAN peer guard
  and the general HTTP rate limit, and rejects directories, non-regular files
  and unreadable paths; the PIN and session are the confidentiality gate, so
  do not share them or expose the host port. Downloads are saved to Android's
  Download folder through MediaStore. `HEAD` and Range requests are not part
  of v1.
- **A DSH new-chat stall remains possible in one upstream case (v1.5).** When
  an isolated or freshly restarted DSH is being used while the app is
  auto-reconnecting, the first `sessions.create` can block DSH's Node main
  thread; the app's 18 s DSH-side `busy` bound covers responsive stalls only
  and the app's own 20 s timeout then shows "The host did not answer in 20s."
  Restart DSH, stop the app or wait for it to finish reconnecting before
  starting an isolated DSH and before the first new chat, and remove stale
  `storages/.*.tmp` and an empty half-created session directory only if the
  chat never appears. See [docs/testing.md](docs/testing.md) section 5.8.
- **Android 17 local-network permission is verified on the user's phone only
  (v1.5).** QA has no Android 17 device; the Android 15 runs confirm the
  Android 10-16 gating and the Android 17 code paths compile and pass unit and
  Compose tests, while the first-run `ACCESS_LOCAL_NETWORK` prompt, grant,
  denial and Settings recovery on Android 17 were verified by the user on the
  Android 17 daily phone. `NEARBY_WIFI_DEVICES` and `ACCESS_LOCAL_NETWORK` are
  still the only network-related runtime permissions; no location permission
  is requested.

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
`~/.dsh/profiles/web/cordis.patch.yml`; it does not restart DSH. It validates
the profile with DSH's boot-free `dsh --profile web --dump-config` before and
after the edit, writes the patch atomically with a backup, and restores the
previous patch if the edit would break DSH. Then start or
reload `dsh web` as described in
[`hosts/dsh/README.md`](hosts/dsh/README.md) and
[docs/install.md](docs/install.md) (which also lists the equivalent manual
steps and the uninstall commands). If DSH itself does not start, run
`node hosts/dsh/scripts/dsh-launch-diag.mjs`; it separates a broken profile or
helper install from external launch failures such as the local model router
holding port 8080. The helper then listens on port 3083 by
default:

- Address: `http://<computer-lan-ip>:3083`
- Pairing page (host computer only): `http://127.0.0.1:3083/pair`
- PIN: printed on the DSH console launch banner (which shows only the full LAN
  address and PIN, once) and on the pairing page; stored in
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

The app version is **1.5** (`versionCode` 7, targetSdk 37) and the app label is
AgentLAN (package `dev.agentlan.mobile`). The v1.5 GitHub Release publishes the
signed release APK `AgentLAN-v1.5.apk` together with its
`AgentLAN-v1.5.apk.sha256` checksum file; the v1.4, v1.3, v1.2, v1.1 and v1.0
releases and their artifacts remain available and unchanged. The debug APK
above is the artifact exercised by the test suites; the release APK is built
from the same source with the release signing key. To build it yourself, see
[Release build](docs/install.md#release-build).

For unit tests, lint and the full verification commands, see
[docs/testing.md](docs/testing.md).

### 5. Pair the phone

1. Put the phone on the same Wi-Fi as the computer and open AgentLAN. With no
   saved connections the app opens the connect screen; otherwise it opens the
   chat list of the last-used connection.
2. On Android 17+, the first time the connect screen is active, an in-app
   **Allow local network access** rationale appears first; `Allow` opens the
   system `ACCESS_LOCAL_NETWORK` request and `Not now` skips it. If it is
   denied, an inline banner offers `Allow local network` (which re-shows the
   rationale) or `Open settings` after a permanent denial; Settings > Local
   network shows the same status and actions. Discovery, manual entry and QR
   pairing are gated on that permission, and a cold start with saved hosts but
   no permission opens the connect screen with guidance. On Android 10-16 the
   local-network section says no permission is needed and no local-network
   prompt appears.
3. On Android 13+, after local network access is allowed (or when it is not
   needed), an in-app **Allow nearby devices** rationale appears before any
   system dialog. It explains that AgentLAN uses nearby devices to find
   AgentLAN hosts on the same Wi-Fi and does not track location or send
   anything off the network. Choose `Allow` to show the system
   `NEARBY_WIFI_DEVICES` dialog, or `Not now` to keep manual entry and QR
   available without a request. If the system dialog is denied, an inline
   banner offers `Allow nearby devices`; a permanent denial shows
   `Open settings`. Settings > Nearby devices shows the same status and
   actions. Android 10-12 needs no nearby permission and starts discovery
   automatically.
4. Add the connection in one of three ways:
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
5. For a new chat, choose a workspace (known workspace or browse computer
   folders within the host's allowed roots), then send a prompt. Attachments
   use the gallery, camera or file picker depending on the host's capabilities.
   In the chat, the composer's model and thinking chips list only the levels
   currently advertised for the selected model (and refresh when the host
   catalog or selected model changes); the Thinking chip is hidden for a model
   with no levels, and a new chat uses the harness's own new-chat default
   rather than a level from another chat. The `Work details` header shows the
   live activity title while working and `Completed in ...` when the turn
   finishes, and a thinking member row is titled `Think`. `Settings` > `Chat
   display` sets `Work details` and `When to Collapse Work Details`.

If discovery finds nothing while the typed address and PIN work, run the
host-side diagnostic on the computer (`node hosts/shared/scripts/mdns-diag.mjs
--probe`) and compare the listed interfaces and multicast route with the
phone's Wi-Fi. After updating host code, run
`bash hosts/dsh/scripts/install-into-profile.sh` for the DSH helper (it links
both `hosts/dsh` and `hosts/shared` and triggers a live reload; restart `dsh web`
only if the helper does not return), and run `hosts/pi/scripts/stop.sh` then
`serve.sh` for Pi, so the new host code (v1.5 file download, custom question
answers, new-chat defaults and reliability, DSH banner, running and transcript
fixes and Pi desktop page; v1.4 DSH helper activation guard and installer
validation; v1.3 sandbox policy and agent/team update rows; v1.2 delivery
ticks, timing and thinking; and the v1.1 mDNS binding) is loaded; the DSH
launcher's external local-ai router-state fix takes effect once the updated
`~/.config/local-ai/swift_inference.py` is installed (see
[docs/install.md](docs/install.md#if-dsh-does-not-start)). If the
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
  `hosts/dsh/README.md`); it validates the profile patch with DSH's boot-free
  `--dump-config` before and after the edit and restores the previous patch if
  the edit would break DSH, links both the helper and its `hosts/shared`
  toolkit so a running DSH's live reload replaces both together, then start or
  reload `dsh web`. If DSH itself does not start, run
  `node hosts/dsh/scripts/dsh-launch-diag.mjs` before touching the helper; it
  reports external launch failures (for example the local model router holding
  port 8080) separately from profile parse errors. The host runs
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
the PIN). The launcher starts the host without loading a model. The monitored AgentLAN
Pi desktop launcher used with this release prints the started host's
`Address:` and `PIN:` lines in its terminal once the host is ready (the same
brief two-line form as the DSH banner; the launcher log never contains the
PIN), while the in-repository `scripts/agentlan-pi-live.sh` keeps its page URL,
pairing URI and PIN summary. The DSH helper
has no launcher: it is loaded by DSH itself when the DSH web profile starts.
See [docs/install.md](docs/install.md) and
[`hosts/pi/README.md`](hosts/pi/README.md) for the full launcher reference.

## Layout

| Component | Path | Contents | Class |
| --- | --- | --- | --- |
| Android app | `app/` | Kotlin/Jetpack Compose client `dev.agentlan.mobile`: protocol client, connections, chat, alerts, settings, UI and tests. | Original |
| Shared host toolkit | `hosts/shared/` | `@agentlan/host-shared`: protocol validation and models, auth, LAN guard, mDNS, WebSocket server, host server, uploads, workspaces. | Original |
| DSH host | `hosts/dsh/` | `@agentlan/dsh-host`: DSH plugin helper, pairing page, install script with profile validation/rollback, launch diagnostic, fixtures and tests. | Original |
| Pi host | `hosts/pi/` | `@agentlan/host-pi`: Pi RPC host, loopback desktop web client, QR encoder, launcher scripts, tests and fixtures. | Original |
| Documentation | `docs/`, `README.md`, `RELEASE-NOTES.md`, `THIRD_PARTY.md`, `LICENSE` | Product brief, v1.1 interaction specification, theme tokens (v1.0 record and v1.2/v1.3/v1.4/v1.5 mappings), host protocol, install, adding-harness, security, testing and release-notes guides, attribution and licence. | Original |
| Launcher icon assets | `assets/icon/` | Original monochrome lazy-robot icon artwork in dark-surface and light-surface variants, adaptive layer masters and density exports, previews, `generation.json` and the generation record. Unchanged in v1.1, v1.2, v1.3, v1.4 and v1.5. | Original |
| Verification screenshots | `docs/verification/` | Sanitised v1.5 device screenshots of the fresh-install nearby prompt and Settings > Local network (Android 10-16 state), the green user bubble with ticks and arrows, the local-file download confirmation/completion/duplicate/unicode/large/failure/invalid/unsupported/offline states, the custom typed single-, multi-select and batched question sheets, plus the retained monochrome launcher icon checks, with the measured values. | Original |
| Verification | `tests/conformance/`, `tools/` | Host conformance suite, protocol client and fake harness fixtures. | Original |
| Build helpers | `scripts/`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `app/build.gradle.kts` | `scripts/env.sh` and the Gradle root/module build configuration. | Original |
| Gradle wrapper | `gradlew`, `gradlew.bat`, `gradle/wrapper/` | Gradle 9.6.0 wrapper used for reproducible builds. | Third-party (Apache-2.0; see [THIRD_PARTY.md](THIRD_PARTY.md)) |

Gradle's root is the repository root and the app module is `:app`. Each
component directory also has its own README: `hosts/shared/README.md`,
`hosts/dsh/README.md`, `hosts/pi/README.md`, `tests/conformance/README.md`,
`app/README.md`, `tools/README.md` and `scripts/README.md`.

## Verification results

All automated checks use fixtures or stub harnesses and never start a real
harness, a real DSH or a language model; one isolated real-DSH default-thinking
check in v1.5 sent two short turns to the cloud model through an isolated
copied profile, and no prompt was sent to a live session. Commands run from the
repository root unless a `cd` is shown. The v1.4, v1.3, v1.2, v1.1 and v1.0
records are kept in [docs/testing.md](docs/testing.md) sections 5.1, 5.2, 5.3,
5.4 and 5.5 and in their releases; sections 5.6 and 5.7 record the v1.4 DSH
launch investigation and local-ai router-state fix, 5.8 the v1.5 isolated DSH
new-chat stall investigation and 5.9 the v1.5 device record.

| Check | Outcome |
| --- | --- |
| Host suites: `cd hosts/shared && node --test`; `cd hosts/dsh && node --test`; `cd hosts/pi && node --test` | **Passed:** 122, 132 and 79 tests, 0 failures (fake DSH services and a stub Pi process; no live harness or model). v1.5 adds the shared download endpoint tests and the 22-key protocol/custom-answer validation, the DSH download/custom-answer/default/banner/running/transcript tests, and the Pi default/download/desktop-page tests. |
| Host conformance: `node --test tests/conformance/*.test.mjs` | **Passed:** 22 tests, 0 failures; real DSH and Pi hosts over HTTP/WebSocket against fake harnesses, including the v1.5 download endpoint and custom answer flow. |
| All discovered Node tests: `node --test` | **Passed:** 355 tests, 0 failures (shared 122 + DSH 132 + Pi 79 + conformance 22). |
| Android JVM unit tests: `source scripts/env.sh && ./gradlew :app:testDebugUnitTest` | **Passed:** 738 tests in 62 classes, 0 failures, 0 errors, 0 skipped. |
| Android lint: `./gradlew :app:lintDebug` | **Passed:** 28 issues: 0 errors, 26 warnings, 2 hints. The warnings are pre-existing baseline categories (`NewerVersionAvailable` 8, `GradleDependency` 8, `UseKtx` 5, `ApplySharedPref` 2, `AndroidGradlePluginVersion` 2, `ObsoleteSdkInt` 1); no v1.5-touched file adds an error or new warning. |
| Android APK builds: `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` | **Passed:** debug APK 41,643,229 bytes (SHA-256 `ef4af535705edbab2ea992250e557bfd9f362ba3c7614e4d45dd268311c25792`, identical to the device-verified test APK) and instrumented test APK 3,138,472 bytes (SHA-256 `594f567e1a579df0f268479d7f360758ce3e7258833fe03c068fb7ac37d03e8b` in the device-verified QA build; the clean release tree rebuilds it at 3,138,460 bytes / `0d1ae3278f4e17d703034ed0f553761c81be790a773cbec893e8ec89e441359e` after the release-hygiene genericisation of test-only fixture paths and ids, with no product or assertion change) built; package `dev.agentlan.mobile`, label AgentLAN, versionName 1.5, versionCode 7, minSdk 29, targetSdk 37, compileSdk 37. |
| Instrumented Compose UI tests on the Android 15 phone: `adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner` | **Passed:** `OK (254 tests)`, 0 failures, Time 219.765s, 27 classes: `AgentTeamTranscriptUiTest` 2, `AgentUpdateUiTest` 7, `AlertNotificationsTest` 3, `ApprovalSheetContentTest` 14, `ChatActionSymbolSizeTest` 6, `ChatContentTest` 27, `ChatDownloadUiTest` 5, `ChatListContentTest` 17, `ChatListScreenNotificationTest` 2, `ChatScreenDeepLinkTest` 1, `ChatScrollUiTest` 30, `ConnectContentTest` 18, `GalleryQrDecoderTest` 1, `KeyboardResumeUiTest` 3, `MarkdownViewTest` 6, `MediaStoreDownloadsTest` 1, `MessageChromeUiTest` 7, `QuestionCustomAnswersUiTest` 8, `SandboxPolicyContentTest` 7, `SettingsContentTest` 28, `TextSizeUiTest` 9, `ThemeContentColorTest` 2, `ThinkingUiTest` 8, `UserBubbleLayoutUiTest` 2, `UserMessageNavigationUiTest` 10, `WorkDetailsUiTest` 17 and `WorkspacePickerContentTest` 13. The one earlier test-side failure (`UserMessageNavigationUiTest.arrowGlyphsAreThreeTimesWiderUnclippedCentredAndKeepHeight`, a merged-tree tag lookup) was fixed and the full suite re-ran green. |
| v1.5 device verification on the Android 15 phone (ASUS testing phone; fixture hosts plus read-only real DSH/Pi hosts); Android 17 permission path verified by the user | **Passed with the limitations below.** Android 17 flow: on Android 15 no local-network rationale, request, banner or Settings actions appear; nearby/discovery/manual DSH+Pi/Pi QR/saved-PIN reconnect work; no FATAL. Local downloads: Cancel makes no request; `qa-file.txt` saves as `qa-file.txt (1)` 36 B with matching pulled SHA-256; missing file, unicode name, space name, 3 MiB, `/etc/hostname`, `file://` URI, invalid authority, capability-off, offline, external link and dialog states verified. Custom questions: single typed `CustomOK` submitted; multi-select/custom+batch verified; capability-off legacy sheets. New chats use the harness defaults; DSH create 62 ms/37 ms and profile mtime unchanged with session-local selections; DSH `turn/end` settlement and history-only `activeRun` null; the main-session Agent Teams thinking/tool order from the saved real transcript. Working state, viewed-chat notifications, composer centring and `Think` verified. Chat: green bubble at 17/20 width (860 px vs 861.9 px measured), closer overlapping ticks (8 dp offset, 19 dp pair, 3 dp overlap), 36 dp x 7.3 dp overlay arrows (492 px, 48 dp boxes), fresh-open Previous jump staying top-aligned, separator and action-row times. DSH banner one Address/PIN block; Pi desktop page 24-chat layout no overlap; Pi new-chat defaults. v1.4 regressions kept. Version 1.5/7. Screenshots and measurements: [docs/verification/](docs/verification/). |
| Theme on the Android 15 phone (v1.5) | **Passed:** the new mappings measured on 17 dark-mode public captures: green user bubble `#1E3A2B` 71,520 px, ticks gray/off `#BDC1C6` 372 px in a 52 x 26 px pair, disabled arrows `#9AA0A6` 492 px each (99 x 20 px), `#1A1A1D` download dialogs and `#121214` question sheets, page `#000000` with Accent `#8AB4F8`; **0 px** of the v1.0 mint/green palette in all 17; enabled arrows `#FFFFFF` dark / `#000000` light and the on-tick `#8AB4F8` measured in the QA live run; Body on the green 13.66:1 light / 10.28:1 dark and tick roles >=4.5:1 (token tests). Values and mappings: [docs/verification/](docs/verification/) and [docs/theme.md](docs/theme.md) section 10. |
| Monochrome launcher icon (v1.5: retained unchanged) | **Passed:** the icon assets were unchanged in v1.5 (identical to the v1.4 tree); the adaptive icon XML carries `background`, `foreground` and `<monochrome>` layers, 15 PNG layers in 5 densities, and all 5 monochrome PNGs are gray-only (0 non-gray of 47,873 px). The v1.5 release APK's 15 launcher layers render identically to the monochrome/dark assets (0 archived-artwork matches). The v1.0 device checks remain the icon verification. |
| Signed v1.5 release APK (built from the clean release tree) | **Passed:** `AgentLAN-v1.5.apk` (32,773,850 bytes), SHA-256 `32fecca5621342c44c2b98ed277631d397bbe6f8844bb9eb14274632ebb238aa`, byte-identical across independent clean builds from the release tree; APK Signature Scheme v2 verified with the release certificate (`CN=AgentLAN Release, OU=AgentLAN, O=AgentLAN contributors, C=XX`, certificate SHA-256 `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`; same key as v1.4, v1.3, v1.2, v1.1 and v1.0); `zipalign` passed; `aapt2 dump badging` reports versionCode 7, versionName 1.5, minSdk 29, targetSdk 37 and a non-debuggable build; the same 15 release launcher layers render identically to the monochrome/dark assets. |
| Clean release tree (fresh copy of the publication allowlist) | **Passed:** 427 files; `node --test` 355/355; `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease` BUILD SUCCESSFUL in 1m 53s (132 tasks), with 738 JVM tests in 62 classes (0 failures), lint 0 errors/26 warnings/2 hints, a debug APK identical to the device-verified `ef4af535...5792`, an androidTest APK rebuilt at 3,138,460 bytes / `0d1ae327...359e` after the test-only fixture-path genericisation, and the signed release APK above; `SHA256SUMS.txt` verifies every file; file list matches; documentation link/fence, shell/Node syntax and hygiene checks passed. |
| v1.0, v1.1, v1.2, v1.3 and v1.4 release artifacts and history | **Preserved:** `AgentLAN-v1.0.apk` (32,001,106 bytes; SHA-256 `85dd418fed4f3c3f84665460d6ad7100d7cbc97fad4486a2e7ec4967b564b92b`), `AgentLAN-v1.1.apk` (32,282,326 bytes; SHA-256 `fac3b5082f53da38c33bbe4d0dffa87ac7a2dff6b78e6f138725a1e7224c50b9`), `AgentLAN-v1.2.apk` (32,364,246 bytes; SHA-256 `27f3b5b26be0ffaa71f276e8eb461333dce6dc284ef80f3063f4ac15d2a722ad`), `AgentLAN-v1.3.apk` (32,495,322 bytes; SHA-256 `597afcb2bec36cf2f8071772b305504f4b03a71ea6190bf0b33f89736371f2cf`) and `AgentLAN-v1.4.apk` (32,528,090 bytes; SHA-256 `dc7971d2deca47c2aacab99b150a958b804f1673b1242daf90e7bdeb9b5910df`) and their `.sha256` files remain in the private release area and on their GitHub Releases; their source trees, tags and screenshots remain in repository history. The v1.5 release reuses the same signing key so v1.5 installs as an update over v1.4, v1.3, v1.2, v1.1 or v1.0. |

The release tree was re-checked from fresh copies: `node --test` in the release
tree passed 355/355, and
`./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease`
finished with BUILD SUCCESSFUL (1m 53s, 132 tasks; 738 JVM tests in 62 classes,
0 failures; lint 0 errors/26 warnings/2 hints; debug APK identical to the
device build; androidTest APK rebuilt at 3,138,460 bytes after the test-only
fixture-path genericisation; signed release APK 32,773,850 bytes) from one
fresh copy, with an independent `:app:assembleRelease` build from another fresh
copy producing the same release APK SHA-256. The instrumented and device rows
above are the recorded results from the ASUS testing phone runs and the user's
Android 17 verification; the fresh-copy recheck covered the host tests, Android
build, JVM tests, lint, release signing and launcher-layer checks.

Limitations recorded during verification:

- **Daily phone unavailable to QA.** Every QA device check ran on the ASUS
  Android 15 (API 35) testing phone; the daily Android 17 phone was not
  available to QA. The Android 17 first-run local-network prompt, system grant,
  denial/Settings recovery and connection were verified by the user on the
  Android 17 phone; there is no controlled QA capture or logcat of the Android
  17 system UI. The device serial is not recorded.
- **Fixture-driven cases and read-only live hosts in v1.5.** Downloads, custom
  typed answers, Working-state, viewed-chat notifications, bubble width and
  arrow geometry ran against protocol-faithful fixture hosts (an isolated DSH
  host over the fake `DshServices` seam and a stub Pi) with no real harness and
  no local model loaded. Real live DSH (3083) and Pi (7691) hosts were connected
  and real chats opened read-only; no prompt was sent to a live session. One
  isolated real-DSH default-thinking/reload check sent two short turns to the
  cloud `deepseek-official/deepseek-flash` model. The device-verified artifact
  is the debug build; the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging, launcher-layer and checksum
  checks and was not installed on the phone.
- **Upstream DSH new-chat stall remains (v1.5).** An isolated or freshly
  restarted DSH while the app is auto-reconnecting can block DSH's Node main
  thread on the first `sessions.create`; the 18 s DSH-side `busy` bound covers
  responsive stalls only, and the app then shows "The host did not answer in
  20s." Restart DSH, stop the app or wait for it to finish reconnecting before
  starting an isolated DSH and before the first new chat, and remove stale
  `storages/.*.tmp` and an empty half-created session directory only if the
  chat never appears; see [docs/testing.md](docs/testing.md) section 5.8. The
  live DSH helper did not include the timeout change at QA time.
- **Local-file downloads are host-wide (v1.5).** Any regular file readable by
  the host account can be downloaded by a paired client (the user's explicit
  choice); the PIN and session cookie are the gate. The endpoint requires
  authentication on every request, rejects directories, non-regular and
  unreadable paths and logs no path or filename; `HEAD`/Range are not part of
  v1 and there is no artificial size cap.
- **Floating user-message arrows.** The bare glyphs overlay the right edge of
  the chat and can cover a small part of a row's trailing content; taps use
  their 48 dp targets. The raw uiautomator tree still shows the clickable 48 dp
  node with an empty content-desc and a labelled child at the glyph bounds;
  Compose's merged node in the fixed test carries label, click and disabled
  state. A TalkBack voice check was not directly testable in QA (low residual
  observation).
- **DSH banner and pairing page.** The `/pair` page still draws no scannable
  QR bitmap, so the banner omits its URL; the PIN is printed only in the brief
  console banner and shown on the loopback page. The Pi host's own console
  banner is unchanged (`--no-banner` suppresses it for the launcher); the
  in-repository launcher is unchanged in v1.5.
- **Host reload/restart note.** The v1.5 host changes (file download, custom
  typed answers, new-chat defaults and reliability, DSH banner, DSH
  running/transcript fixes and the Pi desktop page) and the earlier host
  changes load only after the host code is reloaded or restarted. For DSH run
  `bash hosts/dsh/scripts/install-into-profile.sh` (links both packages,
  triggers a live reload and validates the profile; it never restarts DSH);
  restart `dsh web` once only if the helper does not return, which ends active
  DSH sessions. For Pi run `hosts/pi/scripts/stop.sh` then `serve.sh` (or the
  AgentLAN Pi launcher). Old hosts show "This host doesn't support file
  downloads." for local links. Restart both hosts once after updating.
  Discovery also needs the phone's Wi-Fi to forward multicast; typed
  address/PIN and QR do not depend on discovery, and
  `node hosts/shared/scripts/mdns-diag.mjs --probe` compares the host
  interfaces and multicast route with the phone.
- **Scroll, keyboard and text-size limits.** The half-viewport Jump-to-latest
  threshold is exact when the newest entry is composed or was measured and
  uses a 56dp estimate for never-composed new rows, so that edge is
  approximate; the floating 48dp down arrow can overlap part of the newest
  visible row near the bottom. Keyboard lift relies on the platform reporting
  `WindowInsets.ime`: a floating or hardware keyboard that reports no IME
  inset leaves the layout in place, and only Gboard was exercised. Whole-app
  text sizes scale Material typography and text-adjacent chat action glyphs;
  dp geometry, non-chat icons, 48dp touch targets and the platform font scale
  are unchanged, and wide Markdown tables scroll horizontally at Large. The
  user-bubble/arrow layout is tested at 280/320/360 dp and Dark+Large.
- **Heads-up and capture observations.** System heads-up notifications were
  temporarily disabled for deterministic navigation in the QA runs and
  restored; the final public v1.5 set has no heads-up banner. The QA ASUS
  keeps the fixture connections and test package; those are test-phone data,
  not part of the release. Raw QA homes and hung-state copies contain test
  PINs/session data and are private evidence only.
- **No new performance profiling in v1.5.** v1.5 adds no performance claim and
  did not repeat the v1.2 profiling run; the v1.2 stability and latency record
  remains in [docs/testing.md](docs/testing.md) section 5.3. The v1.5 new-chat
  and download timings are in section 5.9.
- **Camera QR scanning with a physical QR target was not exercised** in v1.0,
  v1.1, v1.2, v1.3, v1.4 or v1.5; Pi QR pairing was verified with the exact
  `/pairing` QR image through the gallery/pick path and the decode path is
  covered by gallery-QR unit and instrumented tests.
- **Wireless debugging serial caveat:** a serial containing `:` makes Gradle's
  `connectedDebugAndroidTest` exit non-zero even when every instrumented test
  passed (AGP 9.4.0 / UTP key mismatch); the raw `adb shell am instrument` run
  above showed `OK (254 tests)` and is authoritative on such a serial.
- **Documented token exceptions:** light Muted `#80868B` is 3.68:1 on white and
  is used only for code line numbers/comments; light `outline` is a non-text
  boundary. The v1.1-v1.5 palette applies to the Android app; host web pairing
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
- **Network permissions are narrowly scoped.** From v1.5 the app targets
  Android 17 (API 37) and declares `ACCESS_LOCAL_NETWORK`, requested at
  runtime through the first-run local-network rationale, banner and Settings >
  Local network. Android 13+ discovery also uses `NEARBY_WIFI_DEVICES` with
  `android:usesPermissionFlags="neverForLocation"` (and
  `CHANGE_WIFI_MULTICAST`); no location permission is requested or used.
  Local network access is required on Android 17 for connections to hosts on
  the Wi-Fi; the nearby permission only enables local mDNS discovery. Every
  discovered result still passes the LAN address policy and is confirmed
  through `/info` before a connection is saved, and manual entry/QR never need
  the nearby permission.
- **Notifications and background stop:** the ongoing `AgentLAN alerts`
  notification has a `Stop AgentLAN` action (a service command, not a
  broadcast payload) that performs the same complete stop as Settings, and
  swiping AgentLAN from Recents performs that stop too; Back/Home do not. On
  stop, all AgentLAN notifications are withdrawn from the persistent ledger,
  watchers and reconnects are cancelled, the user-stopped mark keeps the
  service from restarting until the next app open, and persisted data is left
  intact. See [docs/security.md](docs/security.md) section 3.6.
- **Sandbox and agent-update data stay on the authenticated channel.** The
  read-only sandbox policy (including the host workspace root) and agent update
  rows (background agent/team report text, closing messages and team metadata)
  are sent only over the authenticated WebSocket (`hello`, `catalog`, session
  snapshots and transcript items); the unauthenticated `/info` response carries
  only the `sandboxPolicy` and `agentUpdates` capability flags.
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
| [RELEASE-NOTES.md](RELEASE-NOTES.md) | Concise public release notes for the current v1.5 release: assets, checksum, what changed and notes. |
| [docs/product-brief.md](docs/product-brief.md) | Settled v1 product decisions, features, non-goals and platform policy, plus the settled v1.1, v1.2, v1.3, v1.4 and v1.5 additions (section 22 for v1.5, 21 for v1.4, 20 for v1.3, 19 for v1.2). |
| [docs/v1.1-interaction-spec.md](docs/v1.1-interaction-spec.md) | v1.1 source of truth: exact dual-mode palette and neutral surfaces, work-details grouping and settings, symbol-only actions, nearby permission UX, background shutdown, per-model thinking contract and acceptance checklist; v1.4 supersedes its v1.3 Jump to latest pill record and v1.5 revises its delivery ticks and user bubble. |
| [docs/theme.md](docs/theme.md) | v1.0 dark and light colour token record, with the v1.2, v1.3, v1.4 and v1.5 element-to-colour and typography mappings and measurements in sections 7, 8, 9 and 10. |
| [docs/host-protocol.md](docs/host-protocol.md) | Frozen v1 wire contract: endpoints, auth, commands, data objects, per-model thinking fields, the live `catalog` event, durable turn timing, delivery ticks, the read-only sandbox policy, collapsed `agentUpdate` rows, the additive `fileDownload` endpoint and `questionCustomAnswers` custom/multi-select fields, events, adapter contract and conformance list. |
| [docs/install.md](docs/install.md) | Reproduction environment, install/run/uninstall for the hosts and app, DSH launch diagnostics and recovery, Pi launcher, first-run local-network and nearby permissions, pairing, discovery diagnostics, the refused-connection troubleshooting and the v1.5 app/host behaviour. |
| [docs/adding-harnesses.md](docs/adding-harnesses.md) | How to add a new harness adapter: protocol, capability flags, per-model thinking, catalog refresh, turn timing, delivery ticks, the read-only sandbox policy, collapsed agent/team updates, normalized events, auth/discovery/upload/interaction handling, server options, tests and "not supported yet" behavior. |
| [docs/security.md](docs/security.md) | Security model, controls, residual risks and operator guidance. |
| [docs/testing.md](docs/testing.md) | Test policy, commands, coverage map, v1.5 verified results, device limits and artifact hygiene. |
| [docs/verification/README.md](docs/verification/README.md) | Sanitised v1.5 device screenshots of the fresh-install nearby prompt and Settings > Local network (Android 10-16 state), the green user bubble with ticks and bare arrows, the local-file download dialog and its completion/duplicate/unicode/large/failure/invalid/unsupported/offline states, the custom typed single-, multi-select and batched question sheets, plus the retained monochrome icon checks, with measured values. |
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
