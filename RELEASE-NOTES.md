# AgentLAN v1.5

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.5.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.5 (`versionCode` 7), minSdk 29, targetSdk 37, 32,773,850 bytes.
- `AgentLAN-v1.5.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `32fecca5621342c44c2b98ed277631d397bbe6f8844bb9eb14274632ebb238aa`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.4, v1.3, v1.2, v1.1 and
v1.0, so v1.5 installs as a normal update over any of them and keeps saved
connections, PINs, drafts, cache and settings. Verify a download with
`sha256sum -c AgentLAN-v1.5.apk.sha256` or by comparing the hash above.

## What is new in 1.5

- **Android 17 local network access.** The app now targets Android 17 (API 37).
  A fresh install on Android 17 asks for local network access first, with an
  "Allow local network access" rationale before the nearby-devices prompt, a
  banner with `Allow local network` / `Open settings` when it is off, and a
  Settings > Local network section. Discovery, manual entry and QR pairing are
  gated on it, so a fresh Android 17 install connects and no longer fails with
  "Wi-Fi discovery could not start (code 7)". Android 10 to 16 behaves as
  before.
- **Local-file links download to Downloads.** When an answer links to a host
  file (an absolute path or a `file://` URI), tapping it asks first, then
  downloads through the active host's authenticated download endpoint (DSH and
  Pi) into Android's Download folder, with progress and clear success, missing
  file, invalid link, offline and unsupported-host states. Cancel makes no
  request, duplicate names get `(1)`, `(2)`, and unicode, spaces and large
  files are supported. Web links open as before. The host serves any file its
  account can read (the chosen behaviour), so keep the host on a trusted LAN
  and its PIN private.
- **Typed answers to questions.** Ask-question sheets now follow DSH web: a
  `Type your answer` row for single- and multi-select questions, multi-select
  checkboxes, `Skip` where the question allows an empty answer, and the same
  for batched questions. Pi connections keep the earlier option-only behaviour
  because Pi's host does not advertise the capability.
- **New-chat defaults and connection fixes.** A new chat uses the same model
  and thinking default as the harness's own web/TUI (DSH's saved selection or
  the model default; Pi's saved per-model/global default), never a level from
  another chat. Creating a chat no longer rewrites DSH's saved selection or
  reloads the profile, so it is quick and does not drop the connection; an 18 s
  busy reply covers a slow DSH create.
- **Working state, notifications and labels.** A chat that finished, stopped,
  failed or was loaded from history no longer stays `Working` in the chat
  list. Viewing a chat dismisses that chat's notifications and leaves other
  chats' notifications alone. The composer's Add and Send/Stop icons are
  vertically centred, and the thinking member row is titled `Think` instead of
  `Thought Process`.
- **Agent Teams main-session work.** The host keeps the main session's
  thinking and tool calls complete and in order when they arrive during a
  history load. The app starts a new Work details group at each host run, so
  agent-team work appears with its update rows and answer instead of inside an
  older collapsed group.
- **Chat presentation.** Both Sent and Read ticks are always visible at the
  bottom-right of every user bubble (gray when off, accent blue when on, a red
  exclamation when sending failed) and sit closer with a slight overlap. User
  bubbles are a restful green in both themes, use 17/20 (85%) of the available
  width and have no blank strip. Two bare black (light) / white (dark) up and
  down arrows float over the right edge of the chat to move between user
  messages, top-aligned, with 48 dp targets and disabled ends. A thin neutral
  line separates Work details from the answer, and each message's action row
  shows its real time (`HH:mm` today, `M/d HH:mm` this year, `y-M-d HH:mm`
  older). `Jump to latest`, positional scrolling, keyboard lift and the whole-app
  text sizes from v1.4 remain.
- **DSH and Pi host side.** The DSH console launch banner prints only the full
  LAN `Address:` line(s) and `PIN:` line, once per DSH process (no title, mDNS,
  pairing URI, QR fields or page URL). The Pi desktop page keeps the chat list
  in its own scrolling area so it no longer overlaps the Pair phone/QR/PIN
  block at desktop or narrow widths. The AgentLAN Pi desktop launcher prints
  the host's `Address:` and `PIN:` lines once it is ready, matching the DSH
  banner's two-line form.

## Notes

- **Update the host after installing.** The v1.5 host changes (file download,
  typed question answers, new-chat defaults and reliability, DSH banner,
  DSH running/replay fixes, Pi desktop page CSS) load after a reload or
  restart: for DSH run `bash hosts/dsh/scripts/install-into-profile.sh` (it
  never restarts DSH; restart `dsh web` once only if the helper does not
  return, which ends active DSH sessions); for Pi run
  `hosts/pi/scripts/stop.sh` then `serve.sh` (or the AgentLAN Pi launcher).
  A host still running older code shows "This host doesn't support file
  downloads." for local links. Restart both hosts once after updating.
- **Verification scope.** Device checks ran on the ASUS Android 15 testing
  phone; the daily Android 17 phone was not available to QA. The Android 17
  first-run permission path was verified by the user on the Android 17 phone.
  The debug build was device-verified; the signed release APK is built from the
  same source and verified by signature, `zipalign`, badging, launcher-layer
  and checksum checks. No local or cloud model was loaded by the automated
  suites. Details are in [docs/testing.md](docs/testing.md) section 5.9 and
  [docs/verification/](docs/verification/).
- **Known limits.** A fresh or restarted isolated DSH while the app is
  auto-reconnecting can still hang on the first new chat (an upstream DSH/Node
  main-thread stall); restart DSH and follow the workaround in
  [docs/install.md](docs/install.md). The floating user-message arrows overlay
  content at the right edge; colours and contrasts are in
  [docs/theme.md](docs/theme.md) section 10. The download endpoint can read any
  file the host account can read. Wide Markdown tables scroll horizontally at
  Large; keyboard lift depends on the keyboard reporting an input inset (only
  Gboard was tested). The phone and computer need the same trusted local
  network (no TLS, cloud, accounts or telemetry).
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1, v1.2, v1.3 and v1.4
  releases, tags, artifacts and source trees remain unchanged; v1.5 is a
  normal update on the same repository with no history rewritten.
