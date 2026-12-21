# AgentLAN Android app (`app/`)

The AgentLAN phone client, package `dev.agentlan.mobile`: a native, minimal
chat client for the AgentLAN host protocol. Kotlin, Jetpack Compose, OkHttp and
kotlinx.serialization, with no local language model.

## What it does

- Flat list of named LAN connections; add by Wi-Fi discovery (mDNS), typed LAN
  address and six-digit PIN, or a pairing QR (scan or gallery image). From
  v1.5 the app targets Android 17 and requests `ACCESS_LOCAL_NETWORK`: on
  Android 17+ an `Allow local network access` rationale comes first, then the
  system request, with a denied/dismissed inline banner (`Allow local network`
  / `Open settings`) and a Settings > Local network section; discovery, manual
  entry, QR pairing and saved-host reconnects are gated on it and a cold start
  with saved hosts but no permission lands on Connect with guidance. On
  Android 10-16 the section shows `No local-network permission is needed on
  this Android version.` and no local-network prompt appears. On Android 13+
  the nearby-device rationale follows before the `NEARBY_WIFI_DEVICES` system
  dialog (`neverForLocation`; no location); deny/permanent-deny banners,
  Settings status/actions and auto-discovery follow the v1.1 permission flow,
  while manual entry and QR never need the nearby permission. The app fetches
  `/agentlan/v1/info` to detect DSH or Pi and gates every optional action on
  the host's capabilities.
- The keyboard opens only when you tap a field (v1.3): leaving the foreground
  and coming back, including after Android recreates the activity, clears
  text-entry focus and hides the IME in the app root and in dialog/sheet
  windows while the chat draft, composer edit state and chat-list search text
  survive; the next tap reopens the keyboard. From v1.4 the chat lifts above
  the open keyboard: the transcript viewport, composer and newest content end
  just above the keyboard, and a newest reply taller than the viewport shows
  its end above the composer. The lift relies on the platform reporting
  `WindowInsets.ime`; a floating or hardware keyboard that reports no IME
  inset leaves the layout in place (best available), and a window resize still
  pins the bottom.
- Chat list with search, capability-gated Rename / Pin / Archive / Delete,
  offline cache and per-chat drafts. From v1.5 a row shows `Working` only
  while a live run is confirmed (terminal run events settle it despite a stale
  summary; history/reconnect uses `activeRun`; cached lists never confirm it;
  a late stale summary cannot rekindle it; refresh on focus and on returning
  from a chat).
- Native chat: right-aligned restful green user bubble (v1.5: `#DCF2E0`
  light / `#1E3A2B` dark, unchanged Body text) that can grow to 17/20 (85%)
  of the transcript width with no blank strip and no fixed 340dp cap;
  unlabelled Markdown assistant prose in Body colours (`#202124`/`#E8EAED` from
  v1.2) covering headings, ordered/unordered/nested/task lists, blockquotes,
  GFM tables with column alignment and horizontal scroll, horizontal rules,
  fenced code with gutter/syntax colours/Copy code, inline code, bold, italic,
  strikethrough, links and autolinks; one collapsible no-box `Work details`
  group per assistant turn (thinking and tool rows only inside an expanded
  group) with the DSH-style header: live activity title while running, or
  `Completed in <duration>` from real host turn timing, `Stopped`/`Failed`
  without a duration (only the live running header is Accent; the others are
  neutral Subtle; the v1.5 thinking member row is titled `Think`, a 1dp
  `outlineVariant` separator precedes an answer that follows a Work details
  group, and each Work details group starts at a host run boundary so the
  captain's agent-team thinking/tool calls stay with their own update rows and
  answer); system notices/errors, symbol-only message actions (Copy
  message/response, Copy code, Copy thought process/tool output, Copy
  notice/error, Edit message / Retry response only where advertised, composer
  Stop response) with settled/expanded visibility gating, real action-row
  timestamps (`HH:mm`, `M/d HH:mm`, `y-M-d HH:mm` in Subtle; user row
  right-aligned with the time left of the actions, assistant row left-aligned
  with the time right of them), and Android text selection on long press. From v1.3 the chat **opens at the newest message and
  follows ChatGPT/Gemini scroll behaviour**; from v1.4 the bottom pinning is
  positional and layout-observed: while at the bottom, new or streamed
  content, thinking, tool calls and Work details growth, row-height changes,
  keyboard/IME changes and rotation keep the view pinned to the bottom; once
  scrolled up, new content never moves the view and the viewed messages keep
  their exact positions and bounds. From v1.4 the `Jump to latest` control is
  an icon-only 48dp circular `surface` button with a 24dp Accent down arrow
  (accessible label `Jump to latest`, no visible text), shown whenever the
  reader is at least roughly half a visible viewport from the bottom (with a
  56dp estimate for never-composed rows) regardless of new content; tapping
  it scrolls to the latest and pins new content, and sending a prompt always
  jumps to the latest. From v1.5 two bare 36dp x 7.5dp up/down chevrons
  (black light / white dark, no background, no gutter, 48dp targets, labels
  `Previous user message` / `Next user message`, dimmed when disabled) float
  vertically centred at the right edge and jump to the previous/next user
  message top-aligned; a fresh-open jump no longer snaps back to the bottom.
  Action glyphs are sized like the text (16dp content, 18dp composer at Small;
  20.8dp / 23.4dp at Large) while keeping 48dp touch targets and exact labels.
  When the host advertises `agentUpdates`, subagent and Agent Teams updates
  render as collapsed, expandable inline rows (title, `label · summary`,
  status; tap shows the durable text, `Members`/`Tasks` and `Copy notice`).
  From v1.5 the Sent and Read ticks are always visible at the bottom-right of
  every user bubble (two 11dp checks in a 19dp pair with a 3dp overlap;
  Accent blue when on, Subtle gray when off, Error red exclamation on a failed
  send; both gray/off with no signal or on an unsupported host). The delivery
  semantics are unchanged: Pi/local exact (Sent at prefill start after any
  model loading, Read when prefill ends and the model starts
  thinking/tool/answering) and DSH/cloud approximation (Sent when the request
  is sent to the engine, Read at the first output).
- Composer with gallery/camera/file attachments (only when `images` / `files`
  are advertised), percent upload progress and retry/remove, model and
  per-model thinking pickers (the Thinking sheet lists only the selected
  model's current levels, refreshes when the host catalog or selected model
  changes, hides the chip for a no-level model, and resolves an invalid level
  to the model default/first), the Stop symbol replacing Send while a run is
  active, and Send disabled while offline or while uploads are pending/failed.
  From v1.5 the Add and Send/Stop symbols are vertically centred in the
  composer box and input; a new chat uses the harness's own new-chat default
  thinking level and never inherits one from another chat.
- Blocking approval and question sheets (confirm, choice, text, editor,
  question batches), first accepted answer wins, offline waiting banner. From
  v1.5 a host advertising `questionCustomAnswers` (DSH) gets DSH-web-style
  `Type your answer`, multi-select checkboxes and `Skip` (where the question
  allows an empty answer) on choice and batch questions, with `custom`/
  `selected` answer fields, blank-answer Submit gating and inline host errors;
  Pi keeps the option-only sheets.
- Local-file links (v1.5): an absolute host path or `file://` link in an
  answer opens a `Download file?` confirmation (filename, path, Save to
  Downloads, Cancel, Download); Cancel makes no request; Download streams
  through the active host's authenticated `fileDownload` endpoint into
  Android's Download folder (MediaStore) with progress, duplicate-name
  numbering, unicode/spaces and large files; missing/invalid/offline/
  unsupported-host states are explicit; http(s) links open externally.
- One foreground service (`AlertService`, `connectedDevice`) watches every
  saved connection with alerts enabled and a saved PIN. Channels: "Approvals
  and questions", "Finished runs", "Errors" and "Alert service". Notifications
  are `VISIBILITY_PRIVATE`, show "<connection name> · <chat title>" plus an
  event kind and a single-line preview capped at 120 characters, and never
  contain PINs, cookies, tokens or full transcripts. The service only sends
  `alerts.watch`; nothing is auto-sent. Tapping a notification opens the exact
  chat and orders the pending interaction sheet first. The ongoing
  "AgentLAN alerts" notification has a `Stop AgentLAN` action; Recents swipe
  and both Stop entries (Settings > Background and the notification) fully stop
  the service, watchers and all AgentLAN notifications, while Back/Home keep
  them running; reopening restarts alerts and keeps saved data. From v1.5
  viewing a chat (list, deep link, notification, new chat or return with a
  chat open) automatically withdraws that chat's pending notifications only,
  suppresses reposts of dismissed interactions and still notifies for new
  ones.
- Settings (order): Appearance (theme and, from v1.4, whole-app `Text size`:
  `Small` default/current, `Normal`, `Large` radio rows plus a live preview
  card; the selected preset scales all Material typography across the app and
  persists in `settings.json` as `textSize`, omitted at Small; missing,
  unknown or wrong-typed values fall back to Small; the platform font scale
  still applies and dp geometry/48dp touch targets stay), Chat display (`Work
  details`: Compact/Standard/Detailed/Verbose, default Detailed; `When to
  Collapse Work Details`: On completion/On next message, default On
  completion), Notifications
  (explanation and shortcuts), Local network (v1.5: Android 17 permission
  status with `Allow local network` / `Open settings`, or the not-applicable
  text on Android 10-16), Nearby devices (permission status and actions),
  Alerts (per-connection switches, default on; a saved PIN is required),
  Sandbox permissions (v1.3: the read-only current policy of the active host,
  with clear unavailable/offline/connecting and `Not supported by this host`
  states, live updates from `hello`/`catalog` and no edit control), the
  Background section (status, supporting texts, `Stop AgentLAN`), the alert
  service summary and the battery-optimization shortcut. Theme, text size and
  both chat-display settings are device-local JSON and are never sent to the
  host.
- Theme: the exact v1.1 dual-mode palette: light page `#FFFFFF` with near-white
  surfaces (`#F8F9FA`, `#F1F3F4`), Body `#202124`, Accent `#1967D2`, Success
  `#188038`, Subtle `#3C4043`, green user bubble `#DCF2E0` (v1.5; it was
  neutral `#E8EAED`); dark page `#000000` with `#121214`/`#1E1F22` surfaces,
  Body `#E8EAED`, Accent `#8AB4F8`, Success `#81C995`, Subtle `#BDC1C6`,
  green user bubble `#1E3A2B` (v1.5; it was `#2A2B2E`); Muted `#80868B` and
  the five exact code token colours. Every Material 3 colour role is defined
  explicitly, so no baseline palette colour leaks through cards, sheets,
  dialogs or fields; Body reaches AAA, the other text tokens meet AA except
  the documented light Muted line-number/comment value. The v1.2 mappings
  (assistant prose Body, Work details header Accent only when running) are in
  [docs/theme.md](../docs/theme.md) section 7, the v1.3 mappings (agent update
  status tones, the Jump to latest pill, the sandbox section) in section 8,
  the v1.4 typography and control mappings (whole-app text sizes, the
  icon-only Jump to latest button, the text-size preview card) in section 9
  and the v1.5 mappings (green bubble, gray/blue ticks with Error failure,
  black/white navigation arrows, `outlineVariant` separator, Subtle times) in
  section 10. Full token specification:
  [docs/v1.1-interaction-spec.md](../docs/v1.1-interaction-spec.md) (v1.0
  record: [docs/theme.md](../docs/theme.md)).
- Launcher icon (unchanged from v1.0): an original, locally generated
  monochrome lazy-robot glyph, wired as an adaptive icon: the dark-surface
  default (mint `#57c896` glyph on `#0b1a14`) with a white-alpha monochrome
  layer for Android 13+ themed icons. A light-surface alternative (`#082a1c` on
  `#e8eee9`) is kept in `assets/icon/monochrome/light/` but not wired; Android
  does not switch app icons with the system theme. See
  [assets/icon/README.md](../assets/icon/README.md).

The complete user-facing description is in the root [README](../README.md) and
[docs/product-brief.md](../docs/product-brief.md).

## Build, install and test

From the repository root:

```sh
source scripts/env.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Outputs: `app/build/outputs/apk/debug/app-debug.apk` and
`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`. The app
version is 1.5 (`versionCode` 7, targetSdk 37). `:app:assembleRelease` builds
the signed release variant when the four `AGENTLAN_RELEASE_*` signing
variables are set (see [docs/install.md](../docs/install.md#release-build));
without them the release APK is unsigned. The v1.5 release asset is
`AgentLAN-v1.5.apk` (32,773,850 bytes; SHA-256
`32fecca5621342c44c2b98ed277631d397bbe6f8844bb9eb14274632ebb238aa`); the
v1.4, v1.3, v1.2, v1.1 and v1.0 assets are `AgentLAN-v1.4.apk`,
`AgentLAN-v1.3.apk`, `AgentLAN-v1.2.apk`, `AgentLAN-v1.1.apk` and
`AgentLAN-v1.0.apk` on their releases.
Requirements: JDK 17, Android SDK platform 37 (`compileSdk = 37`), build-tools
36.0.0; Gradle 9.6.0 is fetched by the included wrapper. The launcher host and
Android version details are in [docs/install.md](../docs/install.md); test
results and the wireless-serial `connectedDebugAndroidTest` caveat are in
[docs/testing.md](../docs/testing.md).

## Security and privacy

- The LAN policy rejects public and overlay/CGNAT addresses before any request;
  connections are re-validated when loaded.
- PINs are sealed with an Android Keystore AES-GCM key in app-private
  preferences; app backup is disabled. The session cookie is kept in memory
  only and re-obtained with the stored PIN after a host restart.
- Cleartext HTTP/WebSocket is intentional because the v1 LAN protocol has no
  TLS; use only on a trusted network. See [docs/security.md](../docs/security.md).

## Licences

Original AgentLAN code (Kotlin sources, resources, icons) is MIT-licensed; see
[LICENSE](../LICENSE). Android libraries and test dependencies are attributed in
[THIRD_PARTY.md](../THIRD_PARTY.md).
