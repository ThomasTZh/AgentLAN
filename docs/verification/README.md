# Verification screenshots

Part of [AgentLAN](../../README.md) · [Documentation](../README.md) · [Testing](../testing.md)

This directory holds the sanitised device screenshots from the v1.5 verification runs on the ASUS Android 15 testing phone: the fresh-install Android 10-16 state, the green user bubble with ticks and arrows, the local-file download states, and the custom typed question sheets. They are the public copy of the evidence; raw captures, private live-host captures, device logs and analysis dumps are not published. The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`, `themed-icon.png`) are retained from the v1.0 icon verification: the icon is unchanged in v1.1-v1.5.

## What was verified

| Item | Value |
| --- | --- |
| Build under test | Final v1.5 debug APK (`versionName` 1.5, `versionCode` 7, targetSdk 37, minSdk 29), 41,643,229 bytes, SHA-256 `ef4af535705edbab2ea992250e557bfd9f362ba3c7614e4d45dd268311c25792`; the installed `base.apk` read back identical. Device-verified instrumented test APK 3,138,472 bytes (SHA-256 `594f567e1a579df0f268479d7f360758ce3e7258833fe03c068fb7ac37d03e8b`); the clean tree rebuild after test-only fixture-path genericisation is recorded in [testing.md](../testing.md) section 5.9. |
| Capture builds | Fixture captures on the preceding v1.5 QA build `9721da31...` (accessibility semantics merge only, no visual change) plus the final build `ef4af535...` for fresh-install, download-completion, missing-file and submitted-answer; `settings-local-network.png` on `53271907...`, where that screen is unchanged. |
| Device | ASUS `ASUS_AI2302`, Android 15 (API 35), 1080 x 2400 at 440 dpi; serial not recorded. Limitation: the daily Android 17 phone was unavailable to QA; the user verified the Android 17 prompt, grant, denial and Settings recovery on it. Live DSH/Pi hosts were not restarted, stopped or reloaded; the device-verified artifact is the debug build (the release APK passed signature, `zipalign`, badging, launcher-layer and checksum checks but was not installed on a phone). |
| Screen data | Fixture host (`AgentLAN QA DSH`, port 3999; `AgentLAN QA DSH NoDL` for capability-off/offline) with synthetic chat `QA download links` and synthetic question sheets; no real harness, model, PIN, transcript or account. Live DSH/Pi chats were opened read-only and their captures are not published. DSH banner, new-chat default, DSH running/transcript and Pi desktop-page checks have no public screenshots; see [testing.md](../testing.md) section 5.9. |
| Suites on the final source | 738 JVM tests in 62 classes, lint 28 issues (0 errors, 26 warnings, 2 hints), `OK (254 tests)` from 27 instrumented classes, 355 Node tests, 0 failures. The signed release candidate is built separately from the clean tree. |

## Screenshots

**First run and the Android 17 local-network state**

| File | Shows |
| --- | --- |
| `screenshots/first-run-nearby.png` | Fresh install on Android 15 (API 35): the **Allow nearby devices** rationale over the connect screen (`AgentLAN`, `Add a host`, `Scan pairing code`), with `Not now` and `Allow`; no local-network rationale, banner or request on API 35. |
| `screenshots/settings-local-network.png` | Settings on Android 15: **Local network** reads `No local-network permission is needed on this Android version.` with no allow/open-settings actions; Notifications, Nearby devices, Alerts and Sandbox permissions are visible around it. |

The Android 17 prompt, denied/dismissed banner and Settings > Local network actions were verified by the user on the Android 17 phone; QA had no Android 17 device, so no capture of those states is included.

**Chat, ticks, arrows and the download entry point**

| File | Shows |
| --- | --- |
| `screenshots/chat-download-links.png` | Dark-mode chat `QA download links` at the bottom: green user bubble `#1E3A2B` with both ticks gray/off (`#BDC1C6`, 52 x 26 px pair), the synthetic download link list, the assistant copy/time row, and the two disabled `#9AA0A6` overlay arrows at the right edge with no background; Model and Thinking chips in the composer. |

The fixture chat has one user message, so both arrows are disabled here. The enabled white state (`#FFFFFF` dark, `#000000` light) and fresh-open Previous jump were measured on the read-only live run; `UserMessageNavigationUiTest` and `ThemeTest` cover the rest.

**Local-file downloads**

| File | Shows |
| --- | --- |
| `screenshots/download-confirm.png` | `Download file?` over the dimmed chat: `qa-file.txt`, host path painted out, `Save to Downloads`, `Cancel`, `Download`. |
| `screenshots/download-complete.png` | `Download complete`: `qa-file.txt (1)`, `Saved to Downloads`, `36 B`, `Find it in the Downloads app.`, `Done`. |
| `screenshots/download-unicode.png` | `Download complete` for `unicode-file-笔记.txt (1)`, `Saved to Downloads`, `25 B`, `Done`. |
| `screenshots/download-large.png` | `Download complete` for `large-qa.bin`, `Saved to Downloads`, `3.0 MB`, `Done` (3 MiB streamed download). |
| `screenshots/download-failed.png` | `Download failed`: `missing-file.txt`, `File not found.` in Error red, `Close`. |
| `screenshots/download-invalid-link.png` | `Download unavailable`: `file`, `file://otherhost/tmp/x`, `That file link is not a valid local file:// path.`, `Close`; no browser opened. |
| `screenshots/download-unsupported-host.png` | `Download unavailable`: `qa-file.txt` (path painted out), `This host doesn't support file downloads.`, `Close`. |
| `screenshots/download-offline.png` | `Download unavailable`: `qa-file.txt` (path painted out), `Connect to AgentLAN QA DSH NoDL to download files.`, `Close`. |

The full download matrix (spaces, 3 MiB file, `/etc/hostname`, `file://` URI, invalid authority, capability-off, offline, external link, Cancel, missing file) ran on the preceding build; the app changed after that only in navigation accessibility semantics. The final build re-verified Cancel, `qa-file.txt (1)` 36 B with matching pulled SHA-256, missing-file failure and unicode `(1)` 25 B; UI, MediaStore and JVM download tests pass.

**Typed ask-question answers**

| File | Shows |
| --- | --- |
| `screenshots/question-single.png` | Single-select sheet: `QA question 1: which option?`, `Alpha`/`Beta` radio rows, `Type your answer`, `Skip`, `Submit`. |
| `screenshots/question-custom-typed.png` | The same sheet with `Type your answer` focused and Gboard open; custom text `My`, option rows cleared (single-select custom is exclusive). |
| `screenshots/question-multi-select.png` | `QA question 2: which options?` as checkboxes: `Alpha` and `Gamma` checked, `Beta` unchecked, `Type your answer`, `Skip`, `Submit` enabled. |
| `screenshots/question-batch.png` | `QA` / `3 questions from DSH`: single-select with `Type your answer`/`Skip`, multi-select (`Red`/`Green`/`Blue` plus `Type your answer`/`Skip`), and a note editor, each `Optional`. |
| `screenshots/question-batch-answered.png` | The batch answered: `Red` and `Blue` checked with custom `batchnote` in the multi row, question-3 note typed, `Submit` ready. |
| `screenshots/question-submitted.png` | After submitting the custom single-select answer: sheet closed, normal composer, no error. |

**Retained icon checks**

| File | Shows |
| --- | --- |
| `screenshots/launcher-icon.png` | v1.0 default launcher icon (app drawer cell, cropped): monochrome lazy-robot glyph `#57c896` on `#0b1a14`. |
| `screenshots/appinfo-icon.png` | v1.0 icon in the system App-info header (cropped). |
| `screenshots/themed-icon.png` | v1.0 Android 13+ themed icon: white-alpha monochrome layer tinted `#d8e2ff` on the launcher's `#474747` circle. |

## Measured values

The public screenshots were measured pixel by pixel with Pillow; contrast ratios use the WCAG 2.x formula and are recorded in [theme.md](../theme.md) sections 7-10 and [v1.1-interaction-spec.md](../v1.1-interaction-spec.md) section 2. The 17 v1.5 app captures are dark mode only; light values below are recorded token values, not re-measured in v1.5.

| Item | Expected | Measured |
| --- | --- | --- |
| Old v1.0 mint/green palette in app screens | 0 px | **0 px** of `#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896` in all 17 v1.5 app captures (retained icon checks keep the icon colours). |
| User bubble, ticks and arrows | green bubble, two 11 dp checks in a 19 dp pair (3 dp overlap), 36 x 7.5 dp arrows with 48 dp targets | Bubble `#1E3A2B` 71,520 px (Body `#E8EAED` 9,489 px); ticks off 52 x 26 px with **372 px** `#BDC1C6` and on 372 px `#8AB4F8`, offset 8 dp; arrows 99 x 20 px = 36.0 x 7.3 dp with 492 px `#9AA0A6` disabled, enabled white glyph same geometry, 48 dp boxes `[926,1006][1058,1138]` / `[926,1160][1058,1292]`; contrast 13.66:1 light / 10.28:1 dark on the bubble, 4.56:1 / 5.88:1 on ticks. |
| Dialog and sheet surfaces | dialog `#1A1A1D`, sheet `#121214`, Body/Subtle, Accent `#8AB4F8`, Error `#F28B82` | `#1A1A1D` in all eight download captures (436,379-637,803 px), Error `#F28B82` 1,315 px in `download-failed.png`, Accent 29,184/20,412 px confirmation/completion; `#121214` 419,532-1,316,455 px across five question captures, Accent 666 px to 35,962 px. |
| Settings, fresh-install and chrome | page `#000000`, dialog `#1A1A1D`, separator `#3C4043` dark, Subtle times | Settings `#000000` 2,292,514 px, Accent 112,415 px, no Allow/Open-settings text on Android 15; nearby dialog `#1A1A1D` 534,237 px, no local-network rationale on API 35; fixture chat time `2023-11-14 22:13`, separator dark `y=678-679`/`953-954`, user time `810..893` + 8 dp gap + 48 dp Copy `915..1047`. |
| Icon checks (v1.0) and v1.5 provenance | mint glyph on dark surface; themed layer tinted by launcher; all layers match `assets/icon/generation.json` | Default icon `#0b1a14` 12,403 px / `#57c896` 4,462 px unclipped; App-info 7,327 / 1,822 px; themed `#d8e2ff` on `#474747`, mask IoU 0.99. The v1.5 release candidate's 15/15 launcher layers match the monochrome/dark assets; `assets/icon` has the 42 PNGs listed; assets untouched in v1.1-v1.5. |

`ThemeTest` (16), `ChatStateTest` (21) and `ThemeContentColorTest` (2) cover tokens, ticks and runtime values. Documented exceptions: light Muted `#80868B` (3.68:1 on white, code line numbers/comments only) and light `outline` (non-text boundary). System keyboard/status/navigation bars are Android UI.

## Verified behaviour

- **Android 17 flow and Android 10-16 gating:** QA's fresh install on the ASUS Android 15 phone showed only the nearby-devices rationale and prompt, no local-network UI on API 35, discovery of both hosts, manual DSH and Pi connections, Pi QR pairing (exact `/pairing` QR PNG via `Pick an image`), saved-PIN reconnect, no FATAL/SecurityException and a clean logcat. The user verified the Android 17 prompt, grant, denial/Settings recovery and connection; unit and Compose tests cover both API branches.
- **Downloads, typed answers and chat:** Cancel leaves no new file; `qa-file.txt` saves as `(1)` 36 B with matching pulled SHA-256; `missing-file.txt` shows `Download failed` / `File not found.`; `unicode-file-笔记.txt` saves as `(1)` 25 B; `CustomOK` was submitted on the final build and multi-select/custom/batch on the preceding build. Long user bubble 860 px vs 17/20 of 1014 px = 861.9 px; fresh-open Previous jump top-aligned and stable (+2.2 s/+3.4 s captures identical). UI, MediaStore, JVM and `QuestionCustomAnswersUiTest` (8) / `ApprovalAnswerBuilderTest` (9) suites pass; `UserBubbleLayoutUiTest` covers 280/320/360 dp and Dark+Large, `UserMessageNavigationUiTest` glyph geometry and merged accessibility.
- **State, regressions and device state:** settled sessions leave `Working`; viewing a chat clears only its notifications; composer Add/Send/Stop are centred; the Work details row reads `Think`. v1.4 text sizes, positional scroll, icon-only `Jump to latest`, keyboard lift/resume, agent update rows, sandbox display, saved connections and read-only live DSH/Pi work are kept. QA fixture hosts were stopped, test ports closed, notification settings restored; the ASUS phone keeps the v1.5 fixture connections and test package (not part of the release).

## Sanitisation

- The 17 v1.5 app captures come from the public-safe QA set: synthetic fixture chats, fixture host labels `AgentLAN QA DSH` and `AgentLAN QA DSH NoDL`, and Settings/connect chrome. No PIN, cookie, token, serial, real transcript, account, local machine name or live host label appears; QA chat-list captures (which show the QA LAN endpoint) and live-chat captures are not published.
- The local host path was painted out with the dialog background `#1A1A1D` in `download-confirm.png` (two path lines), `download-unsupported-host.png` and `download-offline.png`; raw captures in the private `.local/` area still carry it, while filename and message text stay visible.
- No Android heads-up banner is present; status, keyboard and navigation bars are Android UI. Raw captures, the harness, device logs, UI dumps and private live-host captures stay in the gitignored `.local/` directory. Icon screenshots are cropped to the AgentLAN icon or App-info header; the full app drawer is not published.

## History

The v1.0-v1.4 screenshot sets were published in their releases and remain in repository history; the v1.4 set covered chat scroll and Jump to latest, Small/Normal/Large text sizes and preview, Large Markdown/code/table and dialog layouts, keyboard lift and resume, App info `Version 1.4` and the three retained icon checks (23 PNGs). The v1.5 set replaces them: 17 sanitised app captures plus 3 retained v1.0 icon checks (20 PNGs). No v1.0-v1.4 screenshot is presented as a v1.5 screen.
