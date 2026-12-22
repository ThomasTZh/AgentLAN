# AgentLAN v1.5.2

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.5.2.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.5.2 (`versionCode` 9), minSdk 29, targetSdk 37, 32,855,766 bytes.
- `AgentLAN-v1.5.2.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `ce32c55b7ddbcf40d3993b89ffdd4610470cbf7ab4583918b527a3d09eb4bef7`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.5.1, v1.5, v1.4, v1.3, v1.2,
v1.1 and v1.0, so v1.5.2 installs as a normal update over any of them and keeps
saved connections, PINs, drafts, cache and settings. Verify a download with
`sha256sum -c AgentLAN-v1.5.2.apk.sha256` or by comparing the hash above. The
official v1.5.1 release to v1.5.2 release update was checked on the ASUS
Android 15 testing phone: `adb install -r` succeeded with the original
`firstInstallTime`, the saved connection connected with its sealed PIN without
re-entering it, and a changed appearance setting survived.

## What is new in 1.5.2

- **Host-command autocomplete.** On a host that advertises the additive
  `hostCommands` capability, typing `/` at the start of a composer message now
  lists the host's own commands before the v1.5.1 skills/commands: for DSH,
  `Goal` (`/goal `), `Plan` (`/plan `), `Feedback` (`/feedback `), `Compact`
  (`/compact `) and `Permission` (`/permission `) in DSH web's order with its
  labels and descriptions, then the remaining host catalog rows such as
  `enhance`, `pr` and `review`; for Pi, the built-in `compact` (its installed
  `plan` extension command stays an ordinary prompt-capable row). The flat
  menu keeps the host's order without sections, shows the host `label` as the
  row title with the description below, filters as you type (command and skill
  groups rank independently), inserts the complete `/name ` text at the caret
  by tap or ArrowUp/ArrowDown then Enter/Tab, and keeps the bounded scroll,
  Escape dismissal and explicit load/no-match/empty/unavailable states. DSH's
  browser-only `/export` is excluded from the menu; hosts without the
  capability keep the v1.5.1 menu, request and send path.
- **A sent `/` line runs a host command first.** With `hostCommands`, Send
  calls `session.command` for a trimmed draft that starts with `/` before
  falling back to a prompt. A matched success (for example `/plan`) clears the
  composer text and attachments, starts no run and shows the command's output
  as a dismissible notice; a matched error (for example `/compact` answering
  `Nothing to compact.`) keeps the draft and attachments and surfaces the
  host's message. Only `matched: false` (a skill line such as `/code-review`,
  an unknown name or plain text) continues to `session.prompt` with the
  original text and attachments; a protocol error keeps the draft and never
  falls back to a prompt. `/permission <preset>` applies directly on Send with
  no extra phone confirmation, command output is a notice rather than a
  transcript row, and there is no plan-mode chip. A typed `/export` is refused
  with `Session log ZIP download is not available in AgentLAN; use DSH web to
  export this session.` and keeps the draft. Older hosts receive no
  `session.command` call and their send path is unchanged.
- **Whole plans render as Markdown.** When a plan-mode tool presents the whole
  plan (an `exit_plan_mode` tool call whose complete input is an object with a
  string `plan` starting with a `#` heading), the chat renders that exact plan
  as Markdown at its transcript position, with headings, lists, numbered
  steps, fenced code and `Copy code`, quotes and links, and puts the plan
  outside Work details (a plan-only turn has no Work details group). Raw JSON
  arguments, the tool name and the tool output are not shown. A partial or raw
  arguments string, a missing or non-string `plan`, or a heading-less plan
  keeps the ordinary `Work details` tool row, so an incomplete plan is never
  presented as a plan and a plan is never inferred from output or prose.
- **The DSH plan-review sheet renders the plan as Markdown.** DSH marks the
  single-question plan-review interaction's `detailFormat` as `"markdown"`, and
  the approval sheet renders the full plan with Markdown (including the code
  block's `Copy code` and links) above its `Approve` / `Keep planning` choices
  in the same vertical scroll. An absent or unknown `detailFormat` keeps the
  previous plain-text detail, so other interactions and older hosts are
  unchanged.
- **Host and protocol updates.** The additive `hostCommands` capability (the
  24th capability key), `session.command` (the 18th command),
  `session.autocomplete`'s `include` field, the candidate `label` and the
  interaction `detailFormat` are documented in
  [docs/host-protocol.md](docs/host-protocol.md), the host READMEs and the
  harness guide. Host package and `hello.version` values stay `0.1.0`. The
  DSH helper installer now manages `@agentlan/dsh-host` as a DSH bundle
  (selecting it in `dsh.profile.bundles`, supplying the host row through the
  plugin bundle patch and removing a legacy manual insert row), so the DSH
  Plugins switch controls port 3083 and re-running the installer migrates an
  older install.

## Notes

- **Update the host after installing.** The v1.5.2 host changes (host-command
  catalog and `session.command`, plan-review `detailFormat`, DSH bundle
  management) load after a reload or restart: for DSH run
  `bash hosts/dsh/scripts/install-into-profile.sh` from the updated checkout
  (it never restarts DSH; restart `dsh web` once only if the helper does not
  return, which ends active DSH sessions); for Pi run
  `hosts/pi/scripts/stop.sh` then `serve.sh` (or the AgentLAN Pi launcher). A
  host still running older code does not advertise `hostCommands`: the phone
  keeps the v1.5.1 `/` menu (skills/commands only), sends `/` lines as prompts
  and shows the plan-review detail as plain text. No live DSH or Pi host was
  reloaded, restarted or prompted by v1.5.2 QA; both feature checks used
  current-source fixture hosts on test ports.
- **Verification scope.** QA checks ran on the ASUS Android 15 testing phone
  (`ASUS_AI2302`, API 35) with the final v1.5.2 debug APK (41,757,925 bytes,
  SHA-256
  `decc1871a78e5b95a0443658bbfcbbbc1272eaac32fa631be586c2c1dc163b51`). The
  full instrumented suite passed: `OK (281 tests)` in 30 classes, 0
  failures/errors, Time 251.889 s. Manual device checks against current-source
  fixture hosts covered the DSH and Pi command menus, labels and filtering,
  tap and hardware Enter/Tab insertion, the `/plan`, `/compact`, `/export` and
  `/code-review` send paths, a whole-plan turn, partial/raw plan rows and the
  Markdown plan-review sheet. Automated suites on the final source: shared
  130, DSH 159, Pi 100 and conformance 27 tests (416 Node tests total, 0
  failures); Gradle 765 JVM tests in 65 classes, 0 failures; lint 0 errors (26
  warnings, 2 hints); the clean release tree reproduced the device debug and
  instrumented-test APKs byte-for-byte. The signed release APK is built from
  the same source and verified by APK Signature Scheme v2, `zipalign`, badging
  and checksum checks, and by the v1.5.1-release-to-v1.5.2-release in-place
  update on the ASUS phone (where the fixture plan chat also rendered the
  whole plan as Markdown). The daily Android 17 phone was not available to QA;
  the Android 17 local-network path is unchanged from v1.5 and was not re-run.
  No local or cloud model was loaded by the v1.5.2 suites. Details are in
  [docs/testing.md](docs/testing.md) section 5.11 and
  [docs/verification/](docs/verification/).
- **Known limits.** The debug QA pass could not update the previously
  installed v1.5.1 debug build because the debug signing key changed between
  QA runs (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`); the app and test packages
  were uninstalled and installed fresh, so app data was not preserved in that
  debug pass. The release-key update path was verified separately over the
  official v1.5.1 release (saved connection, sealed PIN and appearance setting
  preserved). v1.5.2 device feature checks were fixture-driven (fake DSH
  services and a stub Pi); no real harness or model was used and no live host
  was reloaded or prompted. The plan-review interaction was injected by the
  fixture's loopback control endpoint while the chat was open; the whole-plan
  transcript comes from the fixture's durable tool events. A `/` line matched
  as a host command cannot be sent as a prompt as-is; `/export` is refused in
  AgentLAN (use DSH web). Plan Markdown applies only to a complete
  `exit_plan_mode` object whose `plan` starts with a `#` heading; partial, raw
  or heading-less plans stay tool rows. The menu keeps the host order with no
  section headers, and tool-name completion and `@` references remain out of
  scope. v1.5.1 limits are kept: a DSH helper that starts or reloads after an
  attempt's stream began cannot recover that attempt's earlier text; the
  short-window expanded composer stays at the compact five-row height; code
  lines soft-wrap and the syntax lexer is small; v1.5 limits remain
  (isolated-DSH new-chat stall, floating arrows overlaying content, host-wide
  local downloads, half-viewport Jump-to-latest estimate, keyboard lift
  relying on `WindowInsets.ime` (Gboard only), wide Markdown tables at Large
  and the documented token exceptions; see [docs/testing.md](docs/testing.md)
  sections 5.10 and 5.9).
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1, v1.2, v1.3, v1.4, v1.5 and
  v1.5.1 releases, tags, artifacts and source trees remain unchanged; v1.5.2
  is a normal update on the same repository with no history rewritten.
