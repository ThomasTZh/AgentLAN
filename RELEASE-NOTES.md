# AgentLAN v1.6.0

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.6.0.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.6.0 (`versionCode` 10), minSdk 29, targetSdk 37, 32,954,070 bytes.
- `AgentLAN-v1.6.0.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `1b88fc1f674053f3ec6f325897f4c74cdfcf43f3cfb1eba9572c7a8bc6bd6d43`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.5.2, v1.5.1, v1.5, v1.4,
v1.3, v1.2, v1.1 and v1.0, so v1.6.0 installs as a normal update over any of
them and keeps saved connections, PINs, drafts, cache and settings. Verify a
download with `sha256sum -c AgentLAN-v1.6.0.apk.sha256` or by comparing the
hash above. The official v1.5.2 release to v1.6.0 release update was checked
on the ASUS Android 15 testing phone: `adb install -r` succeeded with the
original `firstInstallTime`, the saved connection connected with its sealed
PIN without re-entering it, a changed appearance setting (Dark) survived, and
the new Team chip and sheet rendered for the fixture chat.

## What is new in 1.6.0

- **DSH 0.4 support and Node 24.** The DSH helper now targets DSH
  `0.4.0-rc.2` (`engines.dsh` `>=0.4.0-rc.2 <0.5.0`) and Node
  `^24.22.3 || >=26.13.1`. It uses DSH 0.4's model catalog
  (`modelController.catalog()`), session search, workspace environments and
  session-local model/thinking selection (through `resolveAgent` and
  `agent.model.select`, without rewriting the profile or global default). The
  installer, profile validation, launch diagnostic and compatibility metadata
  are updated for DSH 0.4, including bundle selection, backups and rollback.
  The DSH 0.2.x host API is retired and is no longer supported by the v1.6
  helper. The Pi host is unchanged and keeps its v1.5.2 behavior.
- **Read-only built-in Agent Teams.** DSH 0.4's built-in Team mode and shared
  task board replace the removed third-party Agent Teams plugin. On a host
  advertising the additive `agentTeams` capability, a DSH 0.4 root chat gets a
  `Team` chip that opens a bottom sheet with Team mode On/Off status (no
  switch), any failure banner, members, counts and the shared task board:
  status, subject, owner or Unassigned, Ready/Blocked, blockers, readiness,
  write scopes, warnings, bounded and expandable descriptions, and revision
  metadata. The sheet updates live from full-replacement non-alert `team`
  events, restores from `sessions.open`, caches offline, and clears when the
  capability is false or the chat is deleted. There are no claim, edit,
  complete, assign, delete or Team-mode toggle controls on the phone. Child
  and subagent sessions omit Team state. The protocol adds the `agentTeams`
  capability (the 25th capability key), optional `sessions.open.team`
  `TeamState` and the `team` event type; there is no new command or error
  code.
- **Safe generic rendering for every new DSH 0.4 tool.** Unknown and new
  tools render as ordinary collapsed tool rows with bounded briefs,
  Arguments and Output previews with `Show all`, an in-text host truncation
  notice when the 262,144-character cap applies, metadata-only image/file
  attachment rows, extra runtime arguments such as
  `sandbox_permissions`/`justification`, ANSI/control sanitisation for
  terminal and command output, and `error.reason` fallback when a failed
  result has no text. Tool output never becomes an action, download or
  approval bypass; attachment bytes are never sent. Plan Markdown,
  plan-review Markdown, Team state and the existing tool cards keep their
  dedicated views. The public tool review
  [docs/dsh-0.4-tools.md](docs/dsh-0.4-tools.md) covers all 37 DSH 0.4 tool
  packages, 86 tool entries and 84 unique model-facing tool names.
- **Agent updates and interactions.** DSH 0.4 `subagent/catalog` v3 names
  become the update labels, native agent messages become `Task message
  received`, and `subagent-settled` stop reasons map to the DSH web titles
  and statuses (including Out of room and Declined); historical third-party
  Agent Teams records remain readable. `intent.kind: "approval"` questions
  render as fixed choices with no custom or Skip row. Plan review keeps
  `detailFormat: "markdown"` and the v1.5.2 whole-plan rule; timed questions
  remain answerable after expiry when the host uses that mode. DSH 0.4
  goal/schedule wake-up `user/message` records are not part of the phone
  transcript mapping yet, so their automated turns can appear without a
  visible prompt.
- **Host and protocol updates.** The additive `agentTeams` capability,
  `TeamState`, `team` event and tool `attachments`/`outputTruncated`/
  `outputSize` fields are documented in
  [docs/host-protocol.md](docs/host-protocol.md) sections 8.4, 8.11, 9.4,
  10.10, 12, 13 and 14, the host READMEs and the harness guide. Protocol
  counts remain protocol 1, 8 error codes, 18 commands, 25 capability keys
  and 10 event types. App version is `1.6.0` (`versionCode` 10); host package
  and `hello.version` values stay `0.1.0`.

## Notes

- **Requirements and updating the host.** The v1.6 DSH helper requires DSH
  `0.4.0-rc.2` (`>=0.4.0-rc.2 <0.5.0`) and Node `^24.22.3 || >=26.13.1`. DSH
  0.4 upgraded workspace/session storage to v3/v4; do not roll back DSH
  without pre-0.4 backups. Install or update the helper from the updated
  checkout with `bash hosts/dsh/scripts/install-into-profile.sh` (it validates
  the profile and links both packages; it never restarts DSH). Restart
  `dsh web` once only if the helper does not return; a restart ends active
  DSH sessions. The Pi host is unchanged in v1.6.0, so an existing v1.5.2 Pi
  host needs no update; if updating it, run `hosts/pi/scripts/stop.sh` then
  `serve.sh` (or the AgentLAN Pi launcher). The Android app keeps older hosts
  working through capability gating: without `agentTeams` there is no Team
  chip, Pi advertises `agentTeams: false` and emits no team fields or events,
  and older tool cards keep their existing rendering. The v1.6 helper itself
  requires DSH 0.4 and no longer supports DSH 0.2.x.
- **Verification scope.** QA ran on the ASUS Android 15 testing phone
  (`ASUS_AI2302`, API 35) with the final v1.6.0 debug APK (41,905,377 bytes,
  SHA-256
  `d3ca7cdd76f6fe7edbc7fcd1fb7ef5c8e77ff39dbc93ebe1fbf9bc3127b8a6fa`). The
  full instrumented suite passed: `OK (296 tests)`, 0 failures/errors, Time
  260.995 s. Manual device checks against a current-source
  fixture host covered the read-only Team chip and sheet (mode, failure and
  warning state, members, counts, task board, live replacement, offline cache
  and reconnect), whole-plan and plan-review Markdown, host-command
  autocomplete and `/plan`, `/compact`, `/export`, `/code-review` paths,
  search, workspace and new-chat flows, and generic tool rows with JSON,
  terminal ANSI/CRLF, image attachment, truncation, error fallback and
  unknown-tool cases. Automated suites on the final source under Node
  24.22.3: shared 134, DSH 179 (including an isolated real DSH 0.4.0-rc.2
  helper boot/capability test), Pi 100 and conformance 29 (442 Node tests
  total, 0 failures); Gradle 792 JVM tests in 67 classes, 0 failures; lint 0
  errors (26 warnings, 2 hints). After QA, the real installer was used to
  install the helper into the live DSH 0.4 web profile without restarting DSH
  Web; `http://127.0.0.1:3083/agentlan/v1/info` returned 200 with 25
  capabilities including `agentTeams`, `modelPicker`, `thinkingPicker` and
  `search`, and the DSH Web listener on 3080 remained up. The signed release
  APK was built from a clean export (no `.git`; VCS metadata
  `NO_SUPPORTED_VCS_FOUND`) and was byte-identical across two clean builds;
  APK Signature Scheme v2 with the release certificate, `zipalign`, badging
  (package `dev.agentlan.mobile`, version 1.6.0, versionCode 10, minSdk 29,
  targetSdk 37) and checksum checks passed. The official v1.5.2 release to
  v1.6.0 release update was verified on the ASUS phone: `adb install -r`
  succeeded with the original `firstInstallTime`, the saved connection with
  its sealed PIN and the Dark theme were preserved, the pulled `base.apk`
  hash matched the release asset and the fixture chat rendered the new Team
  chip and sheet. Public-safe captures are in
  [docs/verification/](docs/verification/) (15 app captures plus 3 retained
  icon checks); raw QA evidence stays local. No local or cloud model was
  loaded by the v1.6 suites. Details are in
  [docs/testing.md](docs/testing.md) section 5.12 and
  [docs/verification/](docs/verification/).
- **Known limits.** The device checks ran only on the ASUS Android 15
  testing phone; the daily Android 17 phone was unavailable and its unchanged
  local-network path was not re-run. v1.6 feature checks were fixture-driven
  (fake DSH services on test ports); no real harness or model was used and no
  live DSH/Pi host was restarted or prompted by QA (the separate post-QA
  helper activation is recorded above). The QA sandbox's read-only pnpm store
  blocked the installer's real `pnpm add` step there; installer behavior was
  covered by stubs and an isolated real-DSH `--dump-config` pass, and the
  post-QA live activation used the real installer successfully. The QA debug
  signing key differed from the earlier v1.5.2 debug install, so QA installed
  the app fresh and debug app data was not preserved; the release-key update
  path was verified separately over the official v1.5.2 release. Read-only
  Agent Teams has no task edits or Team-mode toggle. Terminal,
  terminal-panel, goal, schedule, document, present, worktree, exec-host,
  plugin manager/market, LSP, PTC nested calls, IM, browser-use and
  computer-use tools are generic rows or future candidates in this release;
  `todo_write` is configured but not exposed by the DSH 0.4 runtime observed
  here. Automated goal/schedule wake-up turns are outside the agent-update
  mapping. A cold offline app start hides the Team chip because capabilities
  are unknown (the cache retains state); the `run_code` truncation banner text
  was verified by `GenericToolUiTest` and the protocol fields because its
  manual capture was taller than the viewport; the collapsed `team_task_list`
  brief has a cosmetic `{` for an empty object input; pre-existing
  user-message arrows can overlay a plan code block. Plan Markdown applies
  only to a complete `exit_plan_mode` object whose `plan` starts with a `#`
  heading. v1.5.2 limits are kept: Android 17 was not re-run, no camera QR
  scanning with a physical target, no new performance profiling, the wireless
  serial `:` Gradle connected-test caveat, a DSH helper starting mid-attempt
  cannot recover earlier text, the short-window expanded composer floor,
  soft-wrapped code lines and the small syntax lexer, the isolated-DSH
  new-chat stall, floating arrow overlays, host-wide local downloads, the
  half-viewport Jump estimator, keyboard lift relying on `WindowInsets.ime`
  (Gboard only), wide Markdown tables at Large and the documented token
  exceptions; see [docs/testing.md](docs/testing.md) sections 5.12 and
  5.11-5.9.
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1, v1.2, v1.3, v1.4, v1.5,
  v1.5.1 and v1.5.2 releases, tags, artifacts and source trees remain
  unchanged; v1.6.0 is a normal update on the same repository with no history
  rewritten.
