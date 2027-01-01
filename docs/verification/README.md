# Verification screenshots

Part of [AgentLAN](../../README.md) · [Documentation](../README.md) · [Testing](../testing.md)

This directory holds sanitised device screenshots from the v1.6.1 and v1.6.0 verification runs on the ASUS Android 15 testing phone. The v1.6.1 set shows the composer long-press menu, queue/steer follow-up state, folded and revealed chronological replies, and the new settings. The retained v1.6.0 set shows the read-only Agent Teams chip and sheet (including the failure/warning state), whole-plan and plan-review Markdown, the expanded Work details generic tool rows (team task JSON, terminal, image attachment, truncation, error fallback and unknown tool), and the DSH host-command `/` menu, Plan insertion and `/plan`, `/compact` and `/export` outcomes. They are the public copy of the evidence; raw captures, fixture harness, device logs and analysis dumps are not published. The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`, `themed-icon.png`) are retained from the v1.0 icon verification: the icon is unchanged in v1.1-v1.6.1.

## v1.6.0 verification

| Item | Value |
| --- | --- |
| Build under test | Final v1.6.0 debug APK (`versionName` 1.6.0, `versionCode` 10, targetSdk 37, minSdk 29), 41,905,377 bytes, SHA-256 `d3ca7cdd76f6fe7edbc7fcd1fb7ef5c8e77ff39dbc93ebe1fbf9bc3127b8a6fa`; the installed `base.apk` read back identical. Device-verified instrumented test APK 3,897,610 bytes, SHA-256 `f24f8dab9da1516ffc48f3252cde00edde9c7aeecdfc97bc397e222d43a46b7a`. The signed release asset was built separately from the same source: `AgentLAN-v1.6.0.apk` 32,954,070 bytes, SHA-256 `1b88fc1f674053f3ec6f325897f4c74cdfcf43f3cfb1eba9572c7a8bc6bd6d43`, byte-identical across two clean exports, APK Signature Scheme v2 with release certificate `ff761f60...ee63`, `zipalign` and `NO_SUPPORTED_VCS_FOUND` verified, installed with `adb install -r` over the official v1.5.2 release on the phone (original `firstInstallTime`; saved fixture connection, sealed PIN and Dark theme preserved; the `Release checklist` Team chip/sheet and whole-plan Markdown rendered). |
| Capture builds | Final v1.6.0 debug build (`d3ca7cdd...6fa`); all 15 captures listed below were taken from that build in the v1.6 QA run. |
| Device | ASUS `ASUS_AI2302`, Android 15 (API 35), 1080 x 2400 at 440 dpi; serial not recorded. Limitation: the daily Android 17 phone was unavailable to QA; the Android 17 local-network path is unchanged from v1.5 and was not re-run. The device-verified feature artifact is the debug build; the signed release APK was verified by signature, `zipalign`, badging, checksum and the v1.5.2-release → v1.6.0-release in-place update, not by a full feature re-run. |
| Screen data | Fixture host `AgentLAN QA DSH` (test port 3999): current-source DSH host adapter over the fake `DshServices` seam, with synthetic chats (`First chat`, `Team warning chat`) and synthetic plan/tool data; no real harness, model, PIN, transcript or account. The live DSH/Pi hosts were not selected, reloaded or prompted; the fixture host was stopped after QA. |
| Suites on the final source | 134 shared, 179 DSH (including isolated real DSH 0.4.0-rc.2 boot/capability checks), 100 Pi and 29 conformance Node tests (442 total, 0 failures); 792 JVM tests in 67 classes, 0 failures; lint 28 issues (0 errors, 26 warnings, 2 hints); `OK (296 tests)` in 32 instrumented classes (0 failures, Time 260.995 s); the signed release candidate is built separately from the clean tree. |
| Public set | 15 sanitised app captures plus the 3 retained v1.0 icon checks (18 PNGs). Captures that carried the Android System `Wireless debugging connected` banner, a local path or write scope, a LAN endpoint, the workspace-picker temp path, a connect screen, or the launcher/other apps are not published. The published set has no heads-up banner. |

The instrumented run is `OK (296 tests)` in **32 classes** (0 failures/errors, Time 260.995 s) on the ASUS phone. The raw runner's `INSTRUMENTATION_CODE: -1` and exit 0 are not success indicators on this device; the `OK (296 tests)` line is authoritative.

## v1.6.1 QA and release evidence

Six sanitised v1.6.1 screenshots are published below. The full local QA report
is `.local/dsh-0.4/qa-v161/qa-report.md`, with logs, dumps, the remaining
unselected screenshots and the fixture host under the same directory. The final
device-verified artifacts were the v1.6.1/11 debug APK (42,020,069 bytes,
SHA-256 `4c6f900ae864db375083a8f3d7dae9749ba7215fcd14ffee9b219458ccf473c4`)
and androidTest APK (3,859,022 bytes, SHA-256
`f1abca7f52ce6b631773e2284ea92fd62db24a02f75ba5ca89faadcb34609b16`), on the
same ASUS Android 15 phone with a fixture host over fake DSH services. The raw
instrumented suite passed `OK (321 tests)` in 34 classes (Time 285.206 s);
manual QA covered the composer queue/steer/Stop flows, chat-list refresh,
server-menu Theme removal, chronological Work details and `Replies After
Collapse`. No live DSH/Pi host or model was used, the live DSH profile was not
reloaded (it remains on the v1.6.0 helper), and no release-key device update
was run. The signed release APK was verified from clean builds separately; its
artifact details and limits are in [testing.md](../testing.md) section 5.13
and [RELEASE-NOTES.md](../../RELEASE-NOTES.md).

Measured on the ASUS phone: the long-press menu's screen bounds were
`(733,1648,1041,2088)` against the primary button's
`(909,2163,1041,2295)`, with the same right edge (`1041`) and the menu above
the button; the device was 1080 x 2400. The completed-default capture shows
collapsed groups (`Completed`, then `Completed in 1 second`) and visible final
answers; the expanded capture shows the temporary reply at its chronological
top-level position while the other exchange stays folded. No new colour tokens
exist in v1.6.1 ([theme.md](../theme.md) section 14).

## Screenshots

**v1.6.1 composer, transcript and settings**

| File | Shows |
| --- | --- |
| `screenshots/v1.6.1-menu-empty.png` | Running chat with an empty composer: the primary Stop button is shown and long-press opens the menu above it. Queue and Steer are disabled because there is no draft; Stop is enabled. Work details and `Temporary reply while running.` are interleaved in transcript order. |
| `screenshots/v1.6.1-menu-draft.png` | Running chat with a ready draft (`follow queue default`): Queue, Steer and Stop in the long-press menu are enabled. The chronological running transcript still shows work, the temporary reply and later work in order. |
| `screenshots/v1.6.1-sent-steer.png` | After a one-shot Steer: the dismissible notice `Sent to steer the running reply.`, the active `Working` state and a cleared composer. No optimistic user bubble was added; the host publishes the follow-up item. |
| `screenshots/v1.6.1-completed-default.png` | Completed two-exchange chat with final answers visible and temporary replies hidden under the default Final answer only setting. Alongside each exchange the first group shows `Completed` and the last group shows `Completed in 1 second`. |
| `screenshots/v1.6.1-completed-expanded.png` | The first exchange's owning group expanded: its tool row and the temporary reply are revealed at their chronological top-level positions. The second exchange remains folded. |
| `screenshots/v1.6.1-settings-mid.png` | Settings > Chat display with `Replies After Collapse` set to Final answer only, followed by the Composer section with `Send while working` set to Queue and the Notifications section. |

**v1.6.0: DSH 0.4 read-only Agent Teams and Markdown**

| File | Shows |
| --- | --- |
| `screenshots/v1.6-s1-open.png` | `First chat` connected to the fixture host with the read-only `Team 1/4` chip in the top bar. Turn 1's whole plan is Markdown at top level (`Ship the release candidate` H1, paragraph, ordered steps 1-3, two bullets, a `kotlin` code block with `Copy code` and `fun releasePlan(): String = "Ship it"`, and the quote `Plans are reviewed before approval.`), with no raw arguments, tool name/output or Work details group for that plan-only turn. The visible Team chip description is `Agent Teams, on, 1 of 4 tasks completed, 1 in progress, 2 pending, 1 blocked`. |
| `screenshots/v1.6-team-sheet3.png` | The Agent Teams bottom sheet over `First chat`, read-only: title `Agent Teams`, mode `On`; Members `host-engineer · DSH host migration · Running`, `qa-engineer · Device QA · Completed`, `tools-scout · Tool audit · Inactive`; counts `1 of 4 completed · 1 in progress · 2 pending`; tasks with status, subject, owner (`Owner: qa-engineer` / `Owner: Unassigned`), `Blocked` vs `Ready`, `Blocked by task-1`, a word-bounded preview ending `...`, a `Warning: scope overlaps task-1` row and revision metadata. No edit, claim or toggle controls. |
| `screenshots/v1.6-team-warning-sheet.png` | `Team warning chat` with the warning chip `Team !` (description `Agent Teams, task records invalid`) and its sheet: mode `Off`, note `Agent Teams is off. Turn it on in DSH web to use shared tasks.`, failure banner `Some saved task records are invalid. Showing the last valid board.` plus the host failure text, member `reviewer · Former teammate · Inactive` and no task rows. |
| `screenshots/v1.6-plan-review.png` | The blocking plan-review sheet over `First chat` (`Team 3/4`, `1 waiting`): `Plan review`, `Approve this plan?`, the full plan as Markdown (H1, paragraph, ordered list, bullets, `kotlin` code with `Copy code`, quote), the nested `Approve this plan?` fixed choices `Approve` / `Keep planning` and a disabled `Submit`. |
| `screenshots/v1.6-workdetails.png` | Expanded `Completed in 1 second` Work details on `First chat` listing the generic tool rows `team_task_list`, `terminal_send`, `read_image`, `run_code`, `bash` (Error) and `future_mcp_tool`; the plan Markdown remains at top level. |

**v1.6.0: generic tool rows for DSH 0.4 tools**

| File | Shows |
| --- | --- |
| `screenshots/v1.6-tool-board.png` | Expanded `team_task_list` row showing the task-board JSON output (including `task-4` with `blockedBy`, `ready` and `writeScopeWarnings`) and `Copy tool output`, above the other generic rows. |
| `screenshots/v1.6-tool-terminal.png` | Expanded `terminal_send` row with Arguments (`session`, `text`, `run_in_background`) and Output `user@host:~$ ls` / `┌── file.txt` / `[wait: stdin_read]` / `[session: running]` with no ANSI or CR bytes, above the collapsed image, run_code, bash error and unknown-tool rows. |
| `screenshots/v1.6-tool-image.png` | Expanded `read_image` row: Arguments `{"path": "shot.png"}`, Output `Read image shot.png (12 KB)` and `Attachments` `shot.png · Image · 12.1 KB` (metadata only), above `run_code`, `bash` Error and `future_mcp_tool` rows. |
| `screenshots/v1.6-tool-truncated.png` | The 12,000-character client preview of the host-truncated `run_code` output ending with an ellipsis and a `Show all` control, with `Copy` below; the host-truncation banner sits above this scrolled viewport (its text is covered by `GenericToolUiTest` and the protocol fields). |
| `screenshots/v1.6-tool-bash-future.png` | Expanded `bash` Error row with Arguments (`command`: `rm -rf /tmp/secret`, `justification`: `test error output`) and Output `Permission denied: run bash` (the `error.reason` fallback); below it the unknown `future_mcp_tool` row showing nested extra arguments (`query`, `extra.nested`) and Output `Unknown tool ok`. |

**v1.6.0: DSH host-command `/` menu and send paths**

| File | Shows |
| --- | --- |
| `screenshots/v1.6-autocomplete-slash.png` | Dark-mode `First chat` with `/` in the composer: the bounded menu shows `Goal` (`Set or view the goal for a long-running task`), `Plan` (`Enter or leave plan mode`), `Feedback` (`Record feedback about this session`) and `Compact` (`Compact older conversation history`) in host order, with the keyboard open. |
| `screenshots/v1.6-autocomplete-plan-inserted.png` | After tapping `Plan`: the composer reads `/plan` and the menu has closed. |
| `screenshots/v1.6-command-plan.png` | After sending `/plan`: the dismissible notice `Plan mode updated.` with `Dismiss`, the composer cleared and no new transcript row (the expanded `future_mcp_tool` row above is unchanged). |
| `screenshots/v1.6-command-compact.png` | After sending `/compact`: the notice `Nothing to compact.` with `Dismiss`, the draft `/compact` kept and the `Compact` candidate still shown above it. |
| `screenshots/v1.6-command-export.png` | After sending `/export`: the refusal notice `Session log ZIP download is not available in AgentLAN; use DSH web to export this session.`, the draft `/export` kept and the menu showing `No matching skills or commands`. |

**Retained icon checks**

| File | Shows |
| --- | --- |
| `screenshots/launcher-icon.png` | v1.0 default launcher icon (app drawer cell, cropped): monochrome lazy-robot glyph `#57c896` on `#0b1a14`. |
| `screenshots/appinfo-icon.png` | v1.0 icon in the system App-info header (cropped). |
| `screenshots/themed-icon.png` | v1.0 Android 13+ themed icon: white-alpha monochrome layer tinted `#d8e2ff` on the launcher's `#474747` circle. |

## Measured values

Values were read from the device UI dumps, screenshots and fixture control/protocol logs. No new colour tokens exist in v1.6.0; the Team chip/sheet and generic tool cards reuse the roles recorded in [theme.md](../theme.md) sections 2 and 7-13.

| Item | Expected | Measured |
| --- | --- | --- |
| Agent Teams chip and sheet | Read-only; mode/failure/members/counts/task board; no edit or toggle | Chat top bar `Team 1/4` with description `Agent Teams, on, 1 of 4 tasks completed, 1 in progress, 2 pending, 1 blocked`; sheet title `Agent Teams`, mode `On`, members `host-engineer · DSH host migration · Running`, `qa-engineer · Device QA · Completed`, `tools-scout · Tool audit · Inactive`; counts `1 of 4 completed · 1 in progress · 2 pending`; task rows showed status, subject, owner, `Blocked`/`Ready`, `Blocked by task-1`, word-bounded preview ending `...live…`, `Warning: scope overlaps task-1`, expanded description, resolved `task-1: Ship the host migration (In progress)`, a write-scope row (the expanded capture carrying its value is not published) and `task-2 · revision 1`; no edit/toggle controls. |
| Live Team replacement | Full-replacement non-alert `team` event updates chip and open sheet; reconnect restores state | Fixture `/team-live` event kept the open sheet and chip in sync: members added `builder · Build verification · Running`, counts `3 of 4 completed · 1 pending`, tasks completed, chip `Team 3/4` with description `Agent Teams, on, 3 of 4 tasks completed, 1 pending`. In-session disconnect kept the cached `Team 1/4` chip and sheet; reconnect re-ran `sessions.open`, replaced Team state and updated the title. A cold offline start hid the Team chip because capabilities are unknown (cache retains state). |
| Team warning state | Failure banner, Off mode, members only, no task rows | `Team warning chat` chip `Team !` / description `Agent Teams, task records invalid`; sheet mode `Off`, note `Agent Teams is off. Turn it on in DSH web to use shared tasks.`, failure banner `Some saved task records are invalid. Showing the last valid board.` plus host failure text, member `reviewer · Former teammate · Inactive`, no task rows. |
| Whole-plan and plan-review Markdown | Whole complete `exit_plan_mode` plan at top level; plan-review `detailFormat: "markdown"` | `First chat`: H1 `Ship the release candidate`, paragraph, ordered steps 1-3, bullets, `kotlin` code (`Copy code`, `fun releasePlan(): String = "Ship it"`) and quote; no raw arguments, tool name/output or Work details group for the plan-only turn. Plan review showed `Plan review`, `Approve this plan?`, the full plan Markdown, nested `Approve`/`Keep planning`, disabled `Submit`; selecting `Keep planning` then `Submit` closed the sheet; fixture recorded `{answers:[{id:'plan-review', selected:['Keep planning']}]}`. Partial/raw plans stayed ordinary Work details tool rows. |
| Generic tool rows | Safe bounded previews, metadata-only attachments, truncation, sanitisation, error fallback, unknown tools | `team_task_list` JSON output with `Copy tool output`; `terminal_send` arguments and sanitised output `user@host:~$ ls` / `┌── file.txt` / `[wait: stdin_read]` / `[session: running]` with no ANSI/CR bytes; `read_image` arguments and output plus `Attachments: shot.png · Image · 12.1 KB`; `run_code` host-bounded output (wire length 262,220, `outputTruncated: true`, `outputSize: 300,042`) shown with a 12,000-character client preview and `Show all`; `bash` error row with `error.reason` `Permission denied: run bash` and `justification`; unknown `future_mcp_tool` Arguments pretty JSON with nested `extra` and Output `Unknown tool ok`. |
| DSH host-command menu and routing | Host order, filtering, insertion, `/plan` success, `/compact`/`/export` errors keep draft, `/code-review` fall-through | Protocol catalog order `goal, plan, feedback, compact, permission, enhance, pr, review` then skills `code-review, brainstorm, release-notes`; device `/` menu showed iface `Goal`, `Plan`, `Feedback`, `Compact` with descriptions and lower rows scrolled below the viewport; `/pl` filtered to `Plan`; tapping inserted `/plan ` and closed the menu. `/plan` -> notice `Plan mode updated.`, composer cleared, no transcript row, fixture recorded `executeCommand /plan` and no prompt. `/compact` -> `Nothing to compact.`, draft and `Compact` candidate kept, `executeCommand /compact`, no prompt. `/export` -> refusal text, draft `/export` kept, `No matching skills or commands`, no command/prompt. `/code-review` fell through to `session.prompt` (`Echo: /code-review`), no `session.command`. |
| Search, workspaces and new chat | Search title/message text; workspaces proj-a/proj-b; folder browse/use | Search `release` returned `1 result`, `Release checklist`, `Message match`, snippet `Show me the release plan`, workspace `proj-a`; workspace picker listed `proj-a`/`proj-b`, current-folder browse and `Use this folder`; `Start` on `proj-b` created a chat and opened the blank chat; fixture recorded `createSession {workspaceId:'ws_2', cwd:'.../proj-b'}`. |
| v1.5.2 release → v1.6.0 release update | Same-key in-place update keeps data; new Team UI renders | Official `AgentLAN-v1.5.2.apk` (32,855,766 bytes, SHA-256 `ce32c55b...bef7`, cert `ff761f60...`) installed fresh after removing the QA debug/test packages; fixture connection `AgentLAN QA DSH` saved and Theme set to Dark; `adb install -r AgentLAN-v1.6.0.apk` -> `Success`; version 1.6.0/10; original `firstInstallTime` unchanged; `lastUpdateTime` updated; pulled `base.apk` SHA-256 `1b88fc1f...bd6d43` equal to the release asset and same release certificate; launch showed the saved connection, opening it connected with the sealed PIN (no re-entry), Connections showed `● Dark`, and `Release checklist` rendered Team chip `Team 1/4` (with full accessible description) and the read-only Team sheet plus whole-plan Markdown (Theme restored to System after). |
| Theme and tokens | No new tokens; existing roles reused | v1.6.0 adds no colour tokens and changes no existing role; Team chip/sheet and generic tool cards reuse `surface`/`surfaceVariant`/`onSurface`/`onSurfaceVariant`/`primary`/`outlineVariant` and the Markdown/code palette ([theme.md](../theme.md) sections 2 and 7-13). `ThemeTest` (16) and `ThemeContentColorTest` (2) unchanged. |
| Icon checks (v1.0) and v1.6.0 provenance | mint glyph on dark surface; themed layer tinted by launcher; all layers match `assets/icon/generation.json` | Default icon `#0b1a14` 12,403 px / `#57c896` 4,462 px unclipped; App-info 7,327 / 1,822 px; themed `#d8e2ff` on `#474747`, mask IoU 0.99. `assets/icon` has the 42 PNGs listed and is untouched in v1.1-v1.6.0; the v1.6.0 app keeps the v1.0 icon. |

`ThemeTest` (16), `ChatStateTest` and `ThemeContentColorTest` (2) cover the unchanged tokens; v1.6.0 adds no colour tokens. Documented exceptions: light Muted `#80868B` (3.68:1 on white, code line numbers/comments only) and light `outline` (non-text boundary). System keyboard/status/navigation bars are Android UI.

## Verified behaviour

- **Read-only Agent Teams:** Team mode/status, failure, members, counts and task board fields (subject, owner/unassigned, status, Ready/Blocked, blockers, write scopes, warnings, bounded/expanded descriptions, revision metadata), no edit/toggle controls, live full-replacement `team` events, reconnect snapshot, offline cache and clear on capability loss/session deletion are covered by the device checks above plus `TeamBoardTest` (9), `TeamSheetUiTest` (5), `AgentTeamV04TranscriptTest`, `ProtocolTest` additions, `ChatControllerTest` additions, `ChatStateTest` additions, `OfflineCacheTest`, `AgentTeamTranscriptUiTest` and the shared/DSH/conformance suites. Pi advertises `agentTeams: false` and emits no team fields or events; child/subagent sessions omit Team state.
- **Plan and interaction rendering:** the whole-plan Markdown row, partial/raw/heading-less plans staying tool rows, the Markdown plan-review sheet and plain fallback, and DSH 0.4 `intent.kind: "approval"` fixed choices (no custom/Skip row) are covered by the device checks and `PlanMarkdownUiTest` (4), `PlanMarkdownTest` (6), `ApprovalSheetContentTest` (18, including the v1.6 additions), `WorkDetailsBuilder`, `WorkDetailsUiTest` (17), `MarkdownViewTest` (9) and `ChatContentTest` (27).
- **Generic tool rendering:** bounded/collapsed briefs, Arguments/Output previews, `Show all`, host truncation banner, image/file attachment metadata, ANSI/control sanitisation, extra runtime arguments and unknown-tool handling are covered by the device checks and `GenericToolUiTest` (6), `ToolTextTest` (7), `WorkDetailsTest`, `AgentUpdateDisplayTest`, the shared protocol/tool tests and the DSH tool-result tests.
- **Agent updates and interactions:** DSH 0.4 subagent catalog names, native task messages, stop-reason titles/statuses and historical Agent Teams rows remain readable; Pi keeps plain notice cards. The DSH 0.4 `subagent/catalog`, native task-message and interaction changes are covered by the DSH suite (179 tests, including the isolated real DSH 0.4 test) and conformance.
- **Host-command and session flows:** the device checks above plus `AutocompleteUiTest`, `HostCommandsTest`, `ChatControllerTest`, `ProtocolTest`, the shared/DSH/Pi suites and conformance cover the host-command menu, `/plan`, `/compact`, `/export` and `/code-review` paths, search, workspace browsing/selection and new-chat defaults.
- **Release update and kept behaviour:** the v1.5.2-release → v1.6.0-release in-place update kept data and rendered the Team feature; the full instrumented suite (296/296 in 32 classes) kept the v1.5.1/v1.5/v1.5.2 regressions green; the QA fixture host was stopped and ports 3997/3999 confirmed closed; no live DSH/Pi host was reloaded, restarted or prompted and no model was loaded. QA's two test-side fixes (the Node 24 anonymous-upload auth request and the stale `pending` vs `Pending` TeamSheetUiTest expectation) changed no product behavior and passed their reruns.

## Sanitisation

- The 6 v1.6.1 app captures come from the public-safe QA set: synthetic chats (`Running chat`, `Completed chat`), synthetic transcript text and tool rows, dark mode, standard chat/Settings chrome and only the synthetic fixture label `AgentLAN QA DSH`. No PIN, cookie, token, serial, real transcript, account, local machine name, LAN address, local path, write scope or live host label appears. The chat-list refresh and Connections captures were not selected because they showed the fixture LAN endpoint; the menu, transcript and settings captures contain no endpoint.
- The 15 v1.6.0 app captures come from the public-safe QA set: synthetic fixture chats (`First chat`, `Team warning chat`), the synthetic plan `Ship the release candidate`, synthetic tool data (`shot.png`, `user@host`, test commands), workspace names `proj-a`/`proj-b`, standard chat/Settings chrome and only the synthetic fixture label `AgentLAN QA DSH`. No PIN, cookie, token, serial, real transcript, account, local machine name, LAN address, local path, write scope or live host label appears; the theme screenshots are dark-mode with the system keyboard/status/navigation bars as Android UI.
- Not published: connect-screen captures and dumps (they show the saved LAN endpoint and the live DSH host discovered on the LAN), captures carrying the Android System `Wireless debugging connected` heads-up banner (including the Team sheet and live Team captures), the expanded Team capture showing a write scope, the search capture showing a private LAN endpoint, the workspace-picker capture showing the fixture temp path, the launcher capture showing other apps, the offline/reconnect captures not selected here, the expanded truncation scrolled captures whose top banner was clipped, the v1.6.1 chat-list and Connections captures showing the fixture LAN endpoint, and non-release QA artifacts. Raw captures, the fixture harness, device logs and UI dumps stay in the gitignored QA area.
- No Android heads-up banner is present in the published set; status, keyboard and navigation bars are Android UI. Icon screenshots are cropped to the AgentLAN icon or App-info header; the full app drawer is not published.

## History

The v1.0-v1.5.2 screenshot sets were published in their releases and remain in repository history; the v1.5 set covered the Android 17/Android 10-16 gating, green bubble and ticks, arrows, download states and typed question sheets (20 PNGs), the v1.5.1 set covered DSH/Pi autocomplete, code-block numbering, the composer, re-entry work details and regressions (17 sanitised app captures plus 3 retained v1.0 icon checks, 20 PNGs), and the v1.5.2 set covered the DSH host-command `/` menu, `/plan`/`/compact`/`/export`/`/code-review` paths, whole-plan and plan-review Markdown and Pi host commands (13 sanitised app captures plus 3 retained icon checks, 16 PNGs). The v1.6.0 set replaces the v1.5.2 app captures: 15 sanitised v1.6.0 app captures plus the 3 retained v1.0 icon checks (18 PNGs). The v1.6.1 set adds 6 sanitised app captures and retains the v1.6.0 and v1.0 sets: 21 app captures plus the 3 icon checks in this directory (24 PNGs). No v1.0-v1.6.0 screenshot is presented as a v1.6.1 screen.
