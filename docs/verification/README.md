# Verification screenshots

This directory holds the sanitised device screenshots from the v1.5
verification runs on the ASUS Android 15 testing phone. They show the
fresh-install state on Android 10-16 (nearby prompt only, Settings > Local
network not applicable), the green user bubble with the closer always-visible
ticks and the bare user-message arrows, the local-file download confirmation,
completion, unicode, large-file, failure, invalid-link, unsupported-host and
offline states, and the custom typed single-select, multi-select and batched
answer sheets. They are the public copy of the evidence; raw captures, private
live-host captures, device logs and analysis dumps are not published.

The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`
and `themed-icon.png`) are retained from the v1.0 icon verification: the
launcher icon and its assets are unchanged in v1.1, v1.2, v1.3, v1.4 and v1.5.

## What was verified

- **Build under test:** the final v1.5 debug APK (`versionName` 1.5,
  `versionCode` 7, targetSdk 37, minSdk 29), 41,643,229 bytes, SHA-256
  `ef4af535705edbab2ea992250e557bfd9f362ba3c7614e4d45dd268311c25792`, built
  from this working tree; the installed `base.apk` read back from the phone
  had the identical SHA-256. The clean release-tree build reproduces the same
  debug APK. The device-verified instrumented test APK is 3,138,472 bytes
  (SHA-256 `594f567e1a579df0f268479d7f360758ce3e7258833fe03c068fb7ac37d03e8b`);
  the clean release tree rebuilds it at 3,138,460 bytes / `0d1ae327...359e`
  after release hygiene genericised test-only fixture paths and sample ids
  (no product code or assertion change).
- **Capture builds:** the v1.5 fixture captures were taken on the immediately
  preceding v1.5 QA build (41,643,229 bytes, SHA-256
  `9721da31821108fed032b7f2543eb43af21f3d5cb83c3be4fdd9e30420ebff4b`), which
  differs from the final build only in the user-navigation accessibility
  semantics merge (no visual change), and the final build (`ef4af535...5792`)
  for the fresh-install, download-completion, missing-file and submitted-answer
  captures. `settings-local-network.png` was captured on the earlier v1.5 build
  `532719070f8fde18fad852ec302e8e55cc62a8ce58eac1bdfd496c3d36499d88`; that
  Settings screen is unchanged in the final build.
- **Device:** an ASUS `ASUS_AI2302` Android 15 (API 35) phone, 1080 x 2400 at
  440 dpi. The device serial is not recorded. **Limitation:** the daily
  Android 17 phone was not available to QA; the user verified the Android 17
  first-run local-network prompt, grant, denial and Settings recovery on that
  phone. QA's ASUS runs covered the Android 10-16 gating (no local-network UI
  or request) and the shared Android 15 regression.
- **Screen data:** all app captures use the protocol-faithful fixture host
  (`AgentLAN QA DSH` on port 3999, and `AgentLAN QA DSH NoDL` for the
  capability-off/offline checks) with the synthetic fixture chat
  `QA download links` (a `Download samples:` list of fixture file names and
  synthetic question sheets such as `QA question 1: which option?`). No real
  harness, no language model, no real PIN, transcript or account is shown. Real
  live DSH and Pi hosts were connected and real chats opened read-only; their
  captures contain the user's real chat content and are not published. The
  DSH banner, new-chat default, DSH running/transcript and Pi desktop-page
  verification has no public screenshots; its evidence is in the private
  `.local/` area and is summarised in [testing.md](../testing.md) section 5.9.
- **Suites on the final source:** 738 JVM tests in 62 classes (0 failures, 0
  errors, 0 skipped), lint 28 issues (0 errors, 26 warnings, 2 hints),
  `OK (254 tests)` from 27 instrumented classes on the phone, and 355 Node
  tests, 0 failures. The signed release candidate is built separately from the
  clean release tree (see the root [README](../../README.md) and
  [testing.md](../testing.md)).
- **Device runs** did not restart, stop or reload the live DSH or Pi hosts;
  live ports stayed up and read-only. The device-verified artifact is the debug
  build; the signed release APK is the candidate verified by signature,
  `zipalign`, badging, launcher-layer and checksum checks and was not installed
  on the phone.

## Screenshots: first run and the Android 17 local-network state

| File | Shows |
| --- | --- |
| `screenshots/first-run-nearby.png` | Fresh install on Android 15 (API 35): the first-run **Allow nearby devices** rationale over the connect screen (`AgentLAN`, `Add a host`, `Scan pairing code`), with `Not now` and `Allow`. No local-network rationale, banner or request appears on API 35. |
| `screenshots/settings-local-network.png` | Settings on Android 15: the **Local network** section reads `No local-network permission is needed on this Android version.` with the explanation that Android 17 requires local network access and that AgentLAN never sends information off the network; there are no allow/open-settings actions below it (API 35). Notifications, Nearby devices (allowed), Alerts and Sandbox permissions are visible around it. |

The Android 17 first-run prompt, the denied/dismissed banner (`Allow local
network` / `Open settings`) and the Settings > Local network actions were
verified by the user on the Android 17 daily phone; no Android 17 device was
available to QA, so no capture of those Android 17 states is in this set.

## Screenshots: chat, ticks, arrows and the download entry point

| File | Shows |
| --- | --- |
| `screenshots/chat-download-links.png` | Dark-mode chat `QA download links` scrolled to the bottom: the green user bubble `#1E3A2B` with both Sent/Read ticks gray/off (`#BDC1C6`, 52 x 26 px pair) at its bottom-right, the synthetic download link list (`qa-file.txt`, `QA notes (v1.5).txt`, `unicode-file-笔记.txt`, `large-qa.bin`, `missing-file.txt`, `outside hostname`, `file-uri qa-file`, `external example`, `unsupported authority`), the assistant copy/time row, and the two bare overlay user-message arrows in their disabled `#9AA0A6` state at the right edge (no background). The composer shows the Model and Thinking chips. |

The fixture chat has only the one user message, so both arrows are disabled in
this capture. The enabled white state (`#FFFFFF` dark, `#000000` light) and the
fresh-open Previous jump were measured on the QA live read-only run: the
enabled glyph is 99 x 20 px = 36.0 dp x 7.3 dp with 492 px and the 48 dp
buttons sit at `[926,1006][1058,1138]` / `[926,1160][1058,1292]`; the rest is
covered by `UserMessageNavigationUiTest` and `ThemeTest`.

## Screenshots: local-file downloads

| File | Shows |
| --- | --- |
| `screenshots/download-confirm.png` | `Download file?` over the dimmed chat: filename `qa-file.txt`, the host path line painted out (see Sanitisation), `Save to Downloads`, `Cancel` and `Download`. |
| `screenshots/download-complete.png` | `Download complete`: `qa-file.txt (1)`, `Saved to Downloads`, `36 B`, `Find it in the Downloads app.` and `Done` — the duplicate-name suffix and the size of the fixture file. |
| `screenshots/download-unicode.png` | `Download complete` for the unicode/duplicate name `unicode-file-笔记.txt (1)`, `Saved to Downloads`, `25 B`, `Done`. |
| `screenshots/download-large.png` | `Download complete` for `large-qa.bin`, `Saved to Downloads`, `3.0 MB`, `Done` — a 3 MiB streamed download. |
| `screenshots/download-failed.png` | `Download failed`: `missing-file.txt`, `File not found.` in Error red and `Close`. |
| `screenshots/download-invalid-link.png` | `Download unavailable`: `file`, `file://otherhost/tmp/x`, `That file link is not a valid local file:// path.` and `Close` — no browser opened. |
| `screenshots/download-unsupported-host.png` | `Download unavailable`: `qa-file.txt` (host path painted out), `This host doesn't support file downloads.` and `Close` — the capability-off host. |
| `screenshots/download-offline.png` | `Download unavailable`: `qa-file.txt` (host path painted out), `Connect to AgentLAN QA DSH NoDL to download files.` and `Close` — the offline host. |

The full download matrix (spaces in names, the 3 MiB file, `/etc/hostname`
outside the workspace, the `file://` URI, invalid authority, capability-off,
offline, external link, Cancel and a missing file) was exercised on the
preceding v1.5 QA build; the app code changed after that only in the navigation accessibility
semantics. The final build re-verified Cancel (no new file), `qa-file.txt`
saved as `qa-file.txt (1)` 36 B with a pulled SHA-256 equal to the source,
missing-file failure and the unicode `(1)` 25 B save, and the download/MediaStore
instrumented tests pass.

## Screenshots: typed ask-question answers

| File | Shows |
| --- | --- |
| `screenshots/question-single.png` | Single-select sheet over the chat: `QA question 1: which option?` with `Alpha`/`Beta` radio rows, a `Type your answer` row, `Skip` and `Submit`. |
| `screenshots/question-custom-typed.png` | The same single-select sheet with the `Type your answer` row focused and Gboard open; custom text typed (`My`), the option rows cleared (single-select custom is exclusive), `Skip` and `Submit`. |
| `screenshots/question-multi-select.png` | `QA question 2: which options?` as checkboxes: `Alpha` and `Gamma` checked, `Beta` unchecked, `Type your answer`, `Skip`, and `Submit` enabled (multi-select keeps the selected options with custom). |
| `screenshots/question-batch.png` | `QA` / `3 questions from DSH`: a single-select question with `Type your answer`/`Skip`, a multi-select question (`Red`/`Green`/`Blue` + `Type your answer`/`Skip`) and a note editor, each marked `Optional`. |
| `screenshots/question-batch-answered.png` | The batch sheet answered: `Red` and `Blue` checked with a custom `batchnote` in the multi row and the question-3 note typed, `Submit` ready. |
| `screenshots/question-submitted.png` | After submitting the custom single-select answer: the sheet is closed, the chat is back with its normal composer and no error. |

## Screenshots: retained icon checks

| File | Shows |
| --- | --- |
| `screenshots/launcher-icon.png` | Retained v1.0 icon check: default launcher icon (app drawer cell, cropped), monochrome lazy-robot glyph `#57c896` on the dark surface `#0b1a14`. |
| `screenshots/appinfo-icon.png` | Retained v1.0 icon check: the same icon in the system App-info header (cropped). |
| `screenshots/themed-icon.png` | Retained v1.0 icon check: Android 13+ themed icons enabled, the white-alpha monochrome layer tinted `#d8e2ff` on the launcher's themed circle `#474747`. |

## Measured values

The public screenshots were measured pixel by pixel with Pillow; contrast
ratios use the WCAG 2.x formula and are recorded in
[theme.md](../theme.md) sections 7, 8, 9 and 10 and
[v1.1-interaction-spec.md](../v1.1-interaction-spec.md) section 2. The 17 v1.5
app captures are dark mode only (the QA fixture connection's theme); the light
values quoted below are the recorded token values, not re-measured in v1.5.

| Item | Expected | Measured |
| --- | --- | --- |
| Old v1.0 mint/green palette in app screens | 0 px | **0 px** of `#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896` in all 17 v1.5 app screenshots (the three retained icon screenshots keep the documented icon colours). |
| Page background | `#000000` dark | `#000000` 2,214,574 px in `chat-download-links.png`; 1,798,948 px in `first-run-nearby.png`; 2,292,514 px in `settings-local-network.png`. |
| User bubble | dark `#1E3A2B`, light `#DCF2E0`; Body text unchanged | `#1E3A2B` 71,520 px in `chat-download-links.png`; the bubble bounding box is `[320,263][1046,373]` = 727 x 111 px (a short single-line bubble: text + ticks, not the 17/20 maximum). Body on the bubble is `#E8EAED` 9,489 px; token contrast 13.66:1 light / 10.28:1 dark. |
| Sent/Read tick pair | two 11 dp checks, 19 dp together (3 dp overlap); off Subtle `#BDC1C6`, on Accent `#8AB4F8`, failed Error `#F28B82`; always visible | In `chat-download-links.png` both are off: the pair bounding box is `[956,312][1007,337]` = 52 x 26 px = 18.9 dp x 9.5 dp with **372 px** of `#BDC1C6`; on the QA live run the on-state blue bbox measures the same 52 px with 372 px `#8AB4F8`; the glyphs are offset 8 dp with a 3 dp overlap; contrast 4.56:1 light / 5.88:1 dark on. |
| User-message arrows | 36 dp x 7.5 dp glyph, 2 dp stroke; enabled `#FFFFFF` dark / `#000000` light, disabled `#9AA0A6` / `#5F6368`; 48 dp targets, no background | Each disabled glyph in `chat-download-links.png` is `[943,1063][1041,1082]` and `[943,1216][1041,1235]` = 99 x 20 px = 36.0 dp x 7.3 dp with 492 px of `#9AA0A6`; the QA live run measured the enabled white glyph at the same 99 x 20 px / 492 px with centre `(992.0,1072.5)`, and 48 dp boxes at `[926,1006][1058,1138]` and `[926,1160][1058,1292]`. |
| Download dialog surface | dialog `#1A1A1D` (`surfaceContainerHigh` dark), Body `#E8EAED`, Accent `#8AB4F8`, Error `#F28B82` | `#1A1A1D`: 559,625 px in `download-confirm.png`, 510,294 in `download-complete.png`, 507,590 in `download-unicode.png`, 509,926 in `download-large.png`, 436,379 in `download-failed.png`, 538,115 in `download-invalid-link.png`, 591,751 in `download-unsupported-host.png`, 637,803 in `download-offline.png`; `#E8EAED` 4,942-7,504 px; `#F28B82` 1,315 px in `download-failed.png`; `#8AB4F8` 29,184 px in the confirmation (Download/Cancel) and 20,412 in the completion dialogs (Done). |
| Ask-question sheet surface | sheet `#121214` (`surface` dark) with Body/Subtle, Accent controls | `#121214`: 1,145,174 px in `question-single.png`, 1,070,212 in `question-custom-typed.png`, 1,316,455 in `question-multi-select.png`, 780,081 in `question-batch.png`, 419,532 in `question-batch-answered.png`; Accent `#8AB4F8` 666 px (single, before typing), 35,962 (typed, focused field/selected action), 29,697 (multi, Submit enabled), 1,332 (batch, initial), 18,138 (batch answered, Submit). |
| Settings > Local network | page `#000000`, Accent `#8AB4F8`, Body `#E8EAED`, Subtle `#BDC1C6` | `#000000` 2,292,514 px; `#8AB4F8` 112,415 px; `#E8EAED` 27,984 px; `#BDC1C6` 36,734 px; no Allow/Open-settings button text is present (Android 15 not-applicable state). |
| Fresh-install nearby dialog | page `#000000`, dialog `#1A1A1D`, Accent actions | `#1A1A1D` 534,237 px; `#000000` 1,798,948 px; `#8AB4F8` 22,233 px (`Not now`/`Allow` and the primary button); the local-network rationale is absent on API 35. |
| Message chrome in the chat capture | separator `#3C4043` dark; times Subtle; user time before Copy/Edit | No Work details group appears in the `QA download links` fixture chat, so `chat-download-links.png` shows the action-row copy icon and the time `2023-11-14 22:13` in Subtle; the separator was measured on the QA live run at dark `y=678-679` / `953-954` and light `y=953-954`; action-row layout: user time `810..893` -> 8 dp gap -> 48 dp Copy `915..1047`; assistant 48 dp Copy `33..165` -> 8 dp gap -> time `187..270`. |
| Default launcher icon (v1.0 check, icon unchanged) | Mint glyph on dark surface | Exact `#0b1a14` surface (12,403 px) and `#57c896` glyph (4,462 px + antialiasing); legible, no clipping in the circle mask. |
| App-info icon (v1.0 check) | Same glyph and colours | Exact `#0b1a14` (7,327 px) and `#57c896` (1,822 px); same glyph. |
| Android 13+ themed icon (v1.0 check) | White-alpha monochrome layer tinted by launcher | AgentLAN rendered as the monochrome glyph tinted `#d8e2ff` on `#474747`; mask IoU 0.99 against the normal icon glyph; restored to `#0b1a14` + `#57c896` when themed icons are turned off. |
| Icon provenance in the installed APK (v1.5 check) | All layers match `assets/icon/generation.json` | The v1.5 release candidate's 15/15 launcher layers render identically to the monochrome/dark assets (0 archived previous-artwork matches); `assets/icon` holds the 42 PNGs listed in `generation.json`; the adaptive icon XML still carries `background`, `foreground` and `<monochrome>` layers; the icon assets were untouched in v1.1-v1.5. |

Contrast values are the recorded ratios from the token tables and mapping
tables in [theme.md](../theme.md) sections 7, 8, 9 and 10. `ThemeTest` (16
tests) checks the Material 3 roles, extra tokens, the new green bubble,
ticks, black/white arrows and contrast pairs; `ChatStateTest` (21 tests)
checks the always-visible tick states and `deliveryTicks`; the instrumented
`ThemeContentColorTest` (2 tests) checks the runtime light/dark values in both
modes. The documented token exceptions stay as recorded in the specification:
light Muted `#80868B` is 3.68:1 on white and is used only for code
line numbers/comments, and the light `outline` role is a non-text boundary. The
system keyboard, status bar and navigation bar are Android UI, not AgentLAN
colours.

## Verified behaviour in this set

- **Android 17 permission flow and Android 10-16 gating:** QA's fresh install
  on the ASUS Android 15 phone showed only the nearby-devices rationale/system
  prompt, no local-network rationale, banner or request on API 35, discovery of
  both hosts, Settings > Local network not applicable, manual DSH and Pi
  connections, Pi QR pairing (exact `/pairing` QR PNG via `Pick an image`),
  saved-PIN reconnect, no FATAL/SecurityException and a clean post-test logcat.
  The user verified the Android 17 first-run `Allow local network access`
  prompt, system grant, denial/Settings recovery and connection on the
  Android 17 daily phone (the decisive Android 17 verification; QA has no
  Android 17 device). Unit and Compose tests cover both API branches.
- **Local-file downloads:** the confirmation appears before any fetch; Cancel
  leaves no new file in Downloads; `qa-file.txt` saves as `qa-file.txt (1)`
  with 36 B and a pulled SHA-256 equal to the source; `missing-file.txt` shows
  `Download failed` / `File not found.`; `unicode-file-笔记.txt` saves as
  `unicode-file-笔记.txt (1)` with 25 B. The full matrix on the preceding QA build also
  covered spaces, the 3 MiB file, `/etc/hostname` outside the workspace, the
  `file://` URI, invalid authority, capability-off host, offline, external
  link and large-file progress. `ChatDownloadUiTest`, `MediaStoreDownloadsTest`
  and the download JVM tests pass on the final build.
- **Custom typed answers:** a single custom answer `CustomOK` was typed and
  submitted on the final build (`question-submitted.png` is the state after a
  submitted custom answer); multi-select, custom-plus-selection and batch
  answers were verified on the preceding QA build; `QuestionCustomAnswersUiTest` (8)
  and `ApprovalAnswerBuilderTest` (9) pass on the final source. Single-select
  custom replaces the option; multi-select keeps selected options and adds
  custom; Skip sends `{selected: []}` only when allowed; blank input disables
  Submit.
- **Chat presentation:** the QA live run measured the tick pair (Read offset
  8 dp, 19 dp pair, 3 dp overlap, blue pixel bbox 52 px / 372 px `#8AB4F8`),
  the enabled arrow glyph (36.0 dp x 7.3 dp, 492 px, centre `(992.0,1072.5)`
  inside 48 dp boxes), the long user bubble (860 px vs 17/20 of 1014 px =
  861.9 px, no blank strip, ticks inline at bottom-right) and the fresh-open
  Previous jump (top-aligned and staying, +2.2 s/+3.4 s captures identical);
  `UserBubbleLayoutUiTest` covers 280/320/360 dp and Large text, and
  `UserMessageNavigationUiTest` checks the 36 dp x 7.5 dp glyph geometry and
  merged accessibility. The enabled arrows are white (dark) / black (light)
  with no background; disabled arrows are `#9AA0A6` / `#5F6368`.
- **Working state, notifications, composer and labels:** the chat list no
  longer keeps a settled session `Working` (terminal event, history `activeRun`,
  reconnect/refresh and cached list); a viewed chat's notifications are cleared
  without touching other chats; the composer Add/Send/Stop are centred; the
  Work details row reads `Think`. Covered by the JVM/Compose tests and the QA
  fixture runs.
- **Regressions kept:** the v1.4 whole-app text sizes (Small/Normal/Large),
  positional scrolling and icon-only `Jump to latest`, keyboard lift/resume,
  agent update rows, sandbox display, saved connections and read-only live
  DSH/Pi work; all v1.4 screenshots remain in the repository history.
- **Device state:** QA's temporary fixture hosts were stopped and the test
  ports closed; live DSH (3083) and Pi (7691) stayed up and read-only (old host
  code until the user restarts the launchers once after updating); heads-up
  notifications were restored; the ASUS test phone keeps the v1.5 fixture
  connections and test package (test-phone data, not part of the release).

## Sanitisation

- The 17 v1.5 app captures come from the public-safe QA set: only the
  synthetic fixture chats (`QA download links`, the fixture file-name list and
  the synthetic question sheets), the fixture host labels `AgentLAN QA DSH`
  and `AgentLAN QA DSH NoDL`, and Settings/connect chrome are shown. No PIN,
  cookie, token, serial, real transcript, account, local machine name or live
  host label appears. The QA fixture chat-list captures (which show the QA LAN
  endpoint) and all live-chat captures are not published.
- In three public copies the local host path line was painted out with the
  dialog background `#1A1A1D`: `download-confirm.png` (two path lines under the
  filename), `download-unsupported-host.png` and `download-offline.png`. The
  raw captures in the private `.local/` evidence area still carry the host
  path; the filename and message text remain visible.
- No Android heads-up banner is present. The status bar, keyboard and
  navigation bar visible in some captures are Android UI, not AgentLAN.
- Raw captures, the verification harness, device logs, UI dumps and the
  private live-host captures remain outside the public repository under the
  gitignored `.local/` directory. The launcher-icon screenshots are cropped to
  the AgentLAN icon or its App-info header; the full app drawer, which shows
  unrelated third-party apps, is not published.

## History

The v1.0, v1.1, v1.2, v1.3 and v1.4 screenshot sets were published in their
releases and remain in the repository history; the v1.4 set covered the chat
scroll and Jump to latest states, the Small/Normal/Large text sizes and
preview, Large Markdown/code/table and dialog layouts, keyboard lift and
resume, the App info `Version 1.4` capture and the three retained icon checks
(23 PNGs). The v1.5 set replaces them for the current release: 17 sanitised
v1.5 app captures + the 3 retained v1.0 icon checks (20 PNGs). No screenshot
from the v1.0-v1.4 sets is presented as a v1.5 screen.
