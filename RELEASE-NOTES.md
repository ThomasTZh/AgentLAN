# AgentLAN v1.6.1

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.6.1.apk`: signed Android app, package `dev.agentlan.mobile`,
  version 1.6.1 (`versionCode` 11), minSdk 29, targetSdk 37, 33,035,990 bytes.
- `AgentLAN-v1.6.1.apk.sha256`: SHA-256 checksum for the APK.

APK SHA-256: `1f238410d1491ac322998b2f54b247f2d2bfcfc78d9b173d5fbebe0797b245d3`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.6.0, v1.5.2, v1.5.1, v1.5,
v1.4, v1.3, v1.2, v1.1 and v1.0, so v1.6.1 installs as a normal update over any
of them and keeps saved connections, PINs, drafts, cache and settings. Verify a
download with `sha256sum -c AgentLAN-v1.6.1.apk.sha256` or by comparing the
hash above.

## What is new in 1.6.1

- **Send, Stop, Queue and Steer while working.** With no run active the
  composer's primary button is Send. While a run is active, an empty draft
  shows **Stop** and a ready non-empty draft shows **Send**. Normal Send while
  working follows the new device-local `Send while working` setting, with
  **Queue** (default) and **Steer** options. If the saved mode is not
  advertised, the action falls back to the other advertised mode without
  changing the preference. On DSH and Pi hosts that advertise `queue`/`steer`,
  long-pressing the primary button opens a small menu above and end-aligned to
  it with **Queue**, **Steer**, **Stop** in that order. Queue sends after the
  current reply; Steer redirects the running reply. A Queue or Steer menu
  choice applies to that one message without changing the setting; Stop ends
  the run. Queue/Steer are disabled when
  the draft is not ready and Stop is disabled while stopping. The app adds no
  optimistic user bubble: the host publishes the follow-up user item later,
  and acceptance shows `Queued for after the current reply.` or `Sent to steer
  the running reply.` Errors keep the draft and attachments. Stop discards
  pending follow-ups accepted through AgentLAN on both hosts. Hosts without
  queue/steer keep Stop-replacing-Send with no long-press menu. Voice remains
  unsupported.
- **Queue/steer host support and protocol.** DSH forwards follow-ups with its
  queue or steer prompt mode, keeps the active run, returns a deterministic
  user item id and clears its pending inbox on Stop. Pi maps follow-ups to its
  `followUp`/`steer` streaming behavior, returns queued/handled/started
  dispositions, maps the later user item to the returned id, and sends
  `clear_queue` before abort so Stop leaves no queued messages. The additive
  protocol 1 changes are the `queue` and `steer` capability keys (27 capability
  keys total) plus optional `session.prompt` request `delivery` and result
  `queued`/`delivery` fields. There is no new command, error code, event type
  or transcript item kind. A running prompt without `delivery` is still
  rejected as `busy`, old clients and hosts ignore the additions, and edits
  and retries are never queued or steered. DSH Web's own Stop keeps its inbox;
  the AgentLAN helper clears DSH's pending inbox so the AgentLAN session is
  idle with no follow-ups.
- **Chat-list refresh.** Pulling down at the top of the online, non-search chat
  list refreshes from the host, including when the list is empty. Pull-to-
  refresh shares the top-right Refresh arrow's single-flight path and has a
  500 ms cooldown, so a second pull, arrow, focus or reconnect refresh while
  one is in flight makes no duplicate request. The arrow rotates 0 to 360
  degrees over 800 ms while syncing and announces `Refreshing chats` (otherwise
  `Refresh chats`). The pull gesture is not attached during search, offline or
  connecting states; a failed refresh keeps the previous list and shows the
  existing error/Retry row.
- **Server menu cleanup.** The Connections sheet opened from the top-left
  server name no longer has a Theme row. Theme is changed only in Settings >
  Appearance, where it is unchanged.
- **Chronological Work details.** Work items form groups only while they are
  adjacent within the same turn/run, so assistant replies, user/steering
  messages, whole-plan rows, notices/errors and agent updates interleave with
  work in transcript order and split groups. A running group shows its own
  live activity title. On a finished turn, earlier split groups show
  `Completed` and only the final split group shows `Completed in <duration>`
  from real host timing (or `Completed` when timing is unknown);
  stopped/failed groups keep `Stopped`/`Failed` without a duration. Existing
  collapse timing applies to all split groups of a turn together, and the 1 dp
  separator appears at each chronological group/message boundary. DSH's step
  tree, per-group category summaries, separate duration row and whole-Turn
  control are not reproduced.
- **Replies After Collapse.** Settings > Chat display adds `Replies After
  Collapse`: **All replies** or **Final answer only** (default **Final answer
  only**), stored as `foldedReplies` and hidden while Work details is Verbose.
  Final answer only hides temporary assistant replies only for an exchange
  that finished normally, has no interleaved user input, is not running,
  stopped or failed, and has reached the existing collapse timing. Temporary
  replies stay at their chronological position and are revealed by expanding
  the nearest preceding (or, if none, the following) Work details group; they
  never become group members. Exchanges with no work group, stopped, failed
  and steered turns, Verbose mode and all replies under All replies keep every
  reply visible. The setting applies to both DSH and Pi, and history,
  reconnect and offline cache use the same rules. DSH Web defaults to All
  replies and uses its own whole-Turn folding; AgentLAN defaults to Final
  answer only by user decision.
- **Version.** The app is 1.6.1 (`versionCode` 11); host package and hello
  versions stay `0.1.0`. Protocol version remains 1 with 8 error codes, 18
  commands, 27 capability keys and 10 event types.

## Notes

- **Requirements and updating the host.** DSH 0.4 support is unchanged: the
  helper requires DSH `>=0.4.0-rc.2 <0.5.0` and Node
  `^24.22.3 || >=26.13.1`. Install or update the helper from the updated
  checkout with `bash hosts/dsh/scripts/install-into-profile.sh` (it validates
  the profile and links both packages; it never restarts DSH). Restart
  `dsh web` once only if the helper does not return; a restart ends active DSH
  sessions. The Pi host also has v1.6.1 changes for queue/steer follow-ups and
  Stop clearing the queue; update it with `hosts/pi/scripts/stop.sh` then
  `serve.sh` (or the AgentLAN Pi launcher). The phone app keeps older hosts
  working through capability gating: without `queue`/`steer` the long-press
  menu is absent and Stop replaces Send while working. The live DSH profile
  was not reloaded by this release's verification and continues to run the
  v1.6.0 helper until the installer is run.
- **Verification scope.** QA ran on the ASUS Android 15 testing phone
  (`ASUS_AI2302`, API 35) with the final v1.6.1 debug APK (42,020,069 bytes,
  SHA-256
  `4c6f900ae864db375083a8f3d7dae9749ba7215fcd14ffee9b219458ccf473c4`) and
  fixture hosts over fake DSH services. The full instrumented suite passed
  `OK (321 tests)` in 34 classes (Time 285.206 s, 0 failures). Manual checks
  covered the Send/Stop matrix, persisted `Send while working`, the one-shot
  Queue/Steer/Stop menu and dismissal, queue/steer delivery and notices,
  Stop discarding pending follow-ups, pull-to-refresh and the syncing arrow,
  server-menu Theme removal, chronological Work details, all `Replies After
  Collapse` modes and reveal rules, stopped/failed/steered turns,
  plan/agent-update rows, and history/offline/reconnect. Automated suites
  under Node 24.22.3 passed shared 137, DSH 181 (including the isolated real
  DSH 0.4 boot/capability check), Pi 104, conformance 32 and the repository
  root 454/454; Android JVM passed 833 tests in 69 classes and lint reported 0
  errors (26 warnings, 2 hints). No live DSH/Pi host or model was used. The
  signed release APK was built from clean exports without `.git` or build
  caches and was byte-identical across three independent clean builds,
  including a clean export of the final release tree:
  33,035,990 bytes, SHA-256
  `1f238410d1491ac322998b2f54b247f2d2bfcfc78d9b173d5fbebe0797b245d3`,
  APK Signature Scheme v2 with release certificate `ff761f60...ee63`,
  `zipalign`, badging (package `dev.agentlan.mobile`, version 1.6.1,
  versionCode 11, minSdk 29, targetSdk 37) and `NO_SUPPORTED_VCS_FOUND` checks
  passed. No release-key device update check was run. Six public-safe v1.6.1
  captures (composer menu, steer notice, folded/revealed replies and settings)
  were published in [docs/verification/](docs/verification/README.md) beside
  the retained v1.6.0 and v1.0 sets.
- **Known limits.** Device QA ran only on the ASUS Android 15 phone; the daily
  Android 17 phone was unavailable and its unchanged local-network path was
  not re-run. Feature checks were fixture-driven with synthetic chats and
  timings; no live DSH/Pi host was reloaded or prompted and no model was
  loaded. The legacy host without queue/steer, the menu's custom accessibility
  actions and the refresh-arrow rotation were covered by automated tests
  rather than separate device measurements; the menu's outside-tap dismissal
  was verified manually. Queue/steer are available only with an updated host;
  Stop discards all pending follow-ups accepted through AgentLAN, so DSH's
  pending inbox is cleared too, while DSH Web's own Stop keeps its inbox.
  There is no pending-follow-up list, reorder or cancel-one control, and there
  is no voice input. `Replies After Collapse` is AgentLAN's mapping of folded
  replies, not DSH's whole-Turn control; temporary replies are revealed only by
  expanding the adjacent Work details group and never become members. Earlier
  limits remain: Android 17 was not re-run; no camera QR scanning with a
  physical target; no new performance profiling in v1.6.0 or v1.6.1; the
  wireless debugging serial `:` connected-test caveat; the DSH helper cannot
  recover pre-start text of an attempt that began before it loaded; keyboard
  lift relies on `WindowInsets.ime` (Gboard only); wide Markdown tables scroll
  at Large; the documented token exceptions and the other v1.5.2/v1.6.0 limits
  in [docs/testing.md](docs/testing.md) sections 5.12 and 5.11-5.9.
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1, v1.2, v1.3, v1.4, v1.5,
  v1.5.1, v1.5.2 and v1.6.0 releases, tags, artifacts and source trees remain
  unchanged; v1.6.1 is a normal update on the same repository with no history
  rewritten.
