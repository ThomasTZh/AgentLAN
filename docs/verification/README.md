# Verification screenshots

This directory holds the sanitised device screenshots from the v1.3
verification run on the ASUS Android testing phone. They show the keyboard
staying closed while a draft is preserved on resume, ChatGPT/Gemini-style chat
scrolling with the `Jump to latest` control, text-sized chat action symbols,
read-only host sandbox permissions for DSH and the unsupported Pi state,
collapsed and expanded inline subagent/Agent Teams update rows, and the version
screen. They are the public copy of the evidence; raw captures, private
live-host captures, device logs and analysis dumps are not published.

The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`
and `themed-icon.png`) are retained from the v1.0 icon verification: the
launcher icon and its assets are unchanged in v1.1, v1.2 and v1.3. The
`appinfo-version.png` capture is new for v1.3 and shows `Version 1.3`.

## What was verified

- Build under test: the final v1.3 debug APK (`versionName` 1.3,
  `versionCode` 5, targetSdk 36, minSdk 29), 41,233,637 bytes, SHA-256
  `efadcb316ff8493d8366ef2809ee22da87e8c81e21e1640f28f4424c2744e8ea`, built
  from this working tree after `./gradlew clean`. Version metadata was
  confirmed with `adb shell dumpsys package dev.agentlan.mobile`
  (`versionName=1.3`, `versionCode=5`), the on-device `AppVersionTest` and the
  system App info screen.
- Device: an ASUS `ASUS_AI2302` Android 15 (API 35) phone, 1080 x 2400 at
  440 dpi. The device serial is not recorded. **Limitation:** the daily phone
  was unavailable; every device check ran on this ASUS testing phone only.
- Screen data: the keyboard, scroll, update-row, sandbox and App info captures
  use protocol-faithful fixture hosts (an isolated `AgentLAN QA DSH` on 3999
  and an isolated `AgentLAN QA Pi` on 7692) with synthetic fixture chats and a
  test PIN; no real harness, no language model, no real PIN, transcript or
  account is shown. Real live DSH and Pi hosts were connected and real chats
  opened read-only; their captures contain the user's real chat content and
  are not published.
- Suites on the final source: 574 JVM tests in 48 classes (0 failures, 0
  errors, 0 skipped), lint 0 errors (27 warnings, 2 hints), `OK (172 tests)`
  from 18 instrumented classes on the phone, and 313 Node tests, 0 failures.
  The signed release APK was built separately from the clean release tree (see
  the root [README](../../README.md) and [testing.md](../testing.md)).
- Device runs did not restart, stop or reload the live DSH or Pi hosts; both
  live endpoints stayed up. The device-verified artifact is the debug build;
  the signed release APK is verified by signature, `zipalign`, badging and
  launcher-layer checks and was not installed on the phone.

## Screenshots: keyboard stays closed on resume

| File | Shows |
| --- | --- |
| `screenshots/keyboard-resume-draft.png` | Chat `Fix login bug` after HOME, Android Settings and returning with `am start`: the draft `QA resume draft` is preserved in an unfocused composer and the keyboard is closed (`mInputShown=false`). |
| `screenshots/keyboard-recreate-draft.png` | The same chat after activity recreation (`always_finish_activities=1`): the draft `QA recreate draft` is preserved, the composer is unfocused and the keyboard stays closed; tapping the composer reopened it. |
| `screenshots/keyboard-search-resume.png` | Chat list after returning from another app: the search text `QA` is preserved, the field is unfocused and the keyboard is closed, with the one matching chat (`Release checklist`, `Message match`) listed. The private endpoint line is painted out; the fixture connection name remains. |

## Screenshots: chat scrolling and Jump to latest

| File | Shows |
| --- | --- |
| `screenshots/chat-open-bottom.png` | Chat `Release checklist` opened at the bottom: the newest reply (`QA history closing reply: the checklist is complete.`) is visible, three collapsed agent-update rows appear inline (`Completed in 1 second` Work details group above them), `Jump to latest` is absent, the Copy icons are text-sized, and the composer shows the model/thinking chips. |
| `screenshots/jump-to-latest.png` | Scrolled up in the fixture chat while unseen content waits below: the small `Jump to latest` pill (downward arrow and label, `surface` fill with primary tonal elevation) overlays the bottom of the transcript over the newest visible row (`QA note 09`). |
| `screenshots/after-jump-bottom.png` | After tapping the pill: the appended `QA live prompt B1` / `QA live reply B1` turn is visible at the bottom, the pill is gone, and the earlier `A1` turn and read ticks are above it. |
| `screenshots/send-from-scrolled-up.png` | After sending `QA send while scrolled up` while scrolled up: the view jumped to the newest content, showing the sent bubble with its green Read tick, the collapsed `Completed in 1 second` Work details group and `Echo: QA send while scrolled up`; the control is absent and the composer is cleared. |

## Screenshots: collapsed and expanded agent/team updates

| File | Shows |
| --- | --- |
| `screenshots/agent-expanded-history.png` | History team row expanded inline: the durable text `Team "qa-team" plan created. It is staged.`, `Members` (`dev · Developer · idle`), `Tasks` (`Check the release notes · dev`) and the `Copy notice` symbol; the other two rows stay collapsed with `Completed` statuses and the team row keeps `Staged`. |
| `screenshots/agent-live-collapsed.png` | A live `Agent Teams message` update arrived while the chat was open: a new collapsed row (`dev · QA live member report U1: live update received.`, `Completed`) at the bottom, with no `Copy notice` while collapsed; the `Agent team created`, `Agent Teams message` and `Subtask status updated` rows and the read ticks are visible above. |
| `screenshots/agent-live-expanded.png` | The live `Agent Teams message` row expanded: full durable text with `[Source task t1, attempt_id att-U1, status=completed]`, the report text and the `Copy notice` symbol; the live settlement row (`Subtask status updated`, `Completed`) is visible collapsed below. |
| `screenshots/live-expanded-pill.png` | The expanded live row plus the resulting `Jump to latest` pill after a second live update arrived. This captures the recorded observation that expanding a row sitting at the very bottom can extend its body below the viewport, so the next new content shows the control while the row stays expanded. |

## Screenshots: read-only sandbox permissions

| File | Shows |
| --- | --- |
| `screenshots/sandbox-dsh-readonly.png` | Settings `Sandbox permissions` for the supported fixture DSH host: `Host default for new chats on AgentLAN QA DSH`, Mode `Workspace Write`, Approval `Ask when approval is needed`, Preset `Workspace Write`, Workspace root `/tmp/agentlan-conformance-dsh-...` and `Read-only. Sandbox permissions are controlled by the host.` No node in the section is clickable. The private LAN endpoints and the real saved host labels in the Alerts list are painted out with the card background; Android's `Wireless debugging connected` heads-up banner is visible at the top. |
| `screenshots/sandbox-pi-unsupported.png` | Settings `Sandbox permissions` for the unsupported fixture Pi host: `Host: AgentLAN QA Pi`, `Not supported by this host`, `This host does not report sandbox permissions.`, with no controls. The private LAN endpoints and the real saved host labels in the Alerts list are painted out; the `AgentLAN QA DSH` and `AgentLAN QA Pi` fixture names remain. |

## Screenshots: version and retained icon checks

| File | Shows |
| --- | --- |
| `screenshots/appinfo-version.png` | System App info for `dev.agentlan.mobile` at **Version 1.3** (bottom of the page), permissions `Nearby devices`, Notifications Off. Captured on the same ASUS phone after the verification run. |
| `screenshots/launcher-icon.png` | Retained v1.0 icon check: default launcher icon (app-drawer cell, 160 px circle, cropped), monochrome lazy-robot glyph `#57c896` on the dark surface `#0b1a14`. |
| `screenshots/appinfo-icon.png` | Retained v1.0 icon check: the same icon in the system App-info header (126 px circle, cropped). |
| `screenshots/themed-icon.png` | Retained v1.0 icon check: Android 13+ themed icons enabled, the white-alpha monochrome layer tinted `#d8e2ff` on the launcher's themed circle `#474747`. |

## Measured values

The public screenshots were measured pixel by pixel with Pillow; contrast
ratios use the WCAG 2.x formula and are recorded for the v1.1 token set in
[the interaction specification](../v1.1-interaction-spec.md) section 2 and the
v1.2 and v1.3 mappings in [theme.md](../theme.md) sections 7 and 8. The 13
v1.3 app captures are light mode only; the dark values quoted below are the
recorded token ratios, not re-measured in v1.3.

| Item | Expected | Measured |
| --- | --- | --- |
| Old v1.0 mint/green palette in app screens | 0 px | **0 px** of `#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896` in all 13 v1.3 app screenshots (the launcher icon and the three retained icon screenshots keep the documented icon colours). |
| Page background | `#FFFFFF` light / `#000000` dark | `#FFFFFF` 2,068,720 px in `chat-open-bottom.png`; 1,064,644 px in `sandbox-dsh-readonly.png`; 1,807,753 px in `sandbox-pi-unsupported.png`; 2,191,774 px in `keyboard-search-resume.png`. |
| User bubble | `#E8EAED` light / `#2A2B2E` dark with Body text | `#E8EAED` 195,008 px in `chat-open-bottom.png`; Body on the bubble 13.36:1 light / 11.75:1 dark (token matrix). |
| Body text | `#202124` light / `#E8EAED` dark | `#202124` 27,740 px in `chat-open-bottom.png`; 18,725 px in `sandbox-dsh-readonly.png`; 24,942 px in `sandbox-pi-unsupported.png`; 29,090 px in `agent-live-expanded.png`. |
| Subtle text | `#3C4043` light / `#BDC1C6` dark | `#3C4043` 20,648 px in `chat-open-bottom.png`; 22,687 px in `sandbox-dsh-readonly.png`; 26,198 px in `sandbox-pi-unsupported.png`; 10.47:1 light / 11.61:1 dark on the page. |
| Accent | `#1967D2` light / `#8AB4F8` dark | `#1967D2` 27,158 px in `sandbox-dsh-readonly.png` (section headings); 39,075 px in `sandbox-pi-unsupported.png`; 52,086 px in `keyboard-search-resume.png` (New chat button, `Message match`, clear icon); 5.37:1 light / 9.96:1 dark on the page. |
| Success | `#188038` light / `#81C995` dark | `#188038` 2,455 px in `chat-open-bottom.png` (the `Connected` label, a Read tick and the two `Completed` agent-update statuses); 3,145 px in `agent-live-expanded.png`; 5.02:1 light / 10.72:1 dark on the page. |
| Agent update status column, `Completed` | Success `#188038` | `#188038` 1,389 px in the status column of `chat-open-bottom.png`; the `Completed` labels in `agent-expanded-history.png` and `agent-live-collapsed.png` are the same Success colour. |
| Agent update status column, `Staged` | Subtle `#3C4043` | `#3C4043` 470 px in the status column of `chat-open-bottom.png` (`Staged`, neutral tone). |
| Agent update rows | Body title, Subtle summary, no box | Title and summary in `#202124`/`#3C4043` (6666 / 5875 px in the row region of `chat-open-bottom.png`); expanded body and roster/task lines in Body `#202124` and Subtle `#3C4043` (7345 / 4860 px in `agent-expanded-history.png`). |
| `Jump to latest` pill | `surface` with 3dp primary tonal elevation, Body label, Accent arrow | Fill `#E6EDF7` 38,065 px in the pill region of `jump-to-latest.png`; label `#202124` 2,044 px; arrow `#1967D2` 84 px. |
| Cards and chips | `surface` `#F8F9FA`, `surfaceVariant` `#F1F3F4` | `#F8F9FA` 866,606 px in `sandbox-dsh-readonly.png`, 624,743 px in `sandbox-pi-unsupported.png`, 231,085 px in `keyboard-search-resume.png`; `#F1F3F4` 47,842 px in the chat captures (model/thinking chips) and 46,352 px in `keyboard-search-resume.png`. |
| System heads-up | Android UI, not AgentLAN | The dark `#2A2A2A` 201,255 px in `sandbox-dsh-readonly.png` is Android's `Wireless debugging connected` heads-up banner. |
| System App info | Version 1.3, package `dev.agentlan.mobile` | `Version 1.3` / `dev.agentlan.mobile`; permissions row `Nearby devices`; Notifications Off. |
| Default launcher icon (v1.0 check, icon unchanged) | Mint glyph on dark surface | Exact `#0b1a14` surface (12,403 px) and `#57c896` glyph (4,462 px + antialiasing); legible, no clipping in the circle mask. |
| App-info icon (v1.0 check) | Same glyph and colours | Exact `#0b1a14` (7,327 px) and `#57c896` (1,822 px); same glyph. |
| Android 13+ themed icon (v1.0 check) | White-alpha monochrome layer tinted by launcher | AgentLAN rendered as the monochrome glyph tinted `#d8e2ff` on `#474747`; mask IoU 0.99 against the normal icon glyph; restored to `#0b1a14` + `#57c896` when themed icons are turned off. |
| Icon provenance in the installed APK (v1.3 check) | All layers match `assets/icon/generation.json` | The v1.3 release APK's 15/15 launcher layers render identically to the monochrome/dark assets (0 archived previous-artwork matches); `assets/icon` holds the 42 PNGs listed in `generation.json`; the adaptive icon XML still carries `background`, `foreground` and `<monochrome>` layers; the icon assets were untouched in v1.1, v1.2 and v1.3. |

Contrast values are the recorded ratios from the token tables and the mapping
tables in [theme.md](../theme.md) sections 7 and 8. `ThemeTest` (14 tests)
checks the Material 3 roles, extra tokens, contrast pairs, the v1.2
assistant-prose Body roles and the delivery-tick non-text contrast on the user
bubble; the instrumented `ThemeContentColorTest` (2 tests) checks inherited
Body content colour in both modes. The v1.3 additions reuse those roles, so no
new token test was added. The two documented token exceptions stay as recorded
in the specification: light Muted `#80868B` is 3.68:1 on white and is used only
for code line numbers/comments, and the light `outline` role is a non-text
boundary. The system keyboard, status bar and the heads-up banner shown in one
screenshot are Android UI, not AgentLAN colours.

## Verified behaviour in this set

- **Keyboard:** returning from another app (`HOME` -> Android Settings ->
  `am start`) left `mInputShown=false`, restored the chat with `QA resume
  draft` in an unfocused composer, and reopened the keyboard only on tap;
  the same held with `always_finish_activities=1` recreation (`QA recreate
  draft`) and for the chat-list search field (`QA`). `drafts.json` was `{}`
  afterwards. `KeyboardResumeUiTest` (3 on-device) also covers the composer
  edit state and focus restored before the first resume; the dialog/sheet
  guards were verified during the keyboard implementation work and are covered
  by the JVM policy tests.
- **Scrolling:** the chat opened at the bottom; a turn appended while at the
  bottom stayed pinned with no control; a turn appended while scrolled up left
  the visible message set and bounds exactly identical (UI dumps compared);
  `Jump to latest` appeared only with unseen content (one node, bounds
  `[446,1920][696,1975]`) and hid on tap and at the bottom; sending while
  scrolled up jumped to the latest; reopened chats started at the bottom.
  Streaming token-by-token behaviour and the 8-update bursts are covered by
  `ChatScrollUiTest` (14 on-device tests) rather than manual captures.
- **Action symbols:** `ChatActionSymbolSizeTest` (4 on-device tests) confirms
  16 dp content glyphs and 18 dp composer glyphs, `touchBoundsInRoot` at least
  48 dp in both directions, centred glyphs inside their buttons, no adjacent
  overlap, exact content descriptions, disabled Edit/Retry keeping their glyph
  and Stop swapping to Send on settle. The manual check was visual: the Copy
  icons and composer `+`/Send read at body-text size with no clipping.
- **Sandbox permissions:** the fixture DSH and live DSH `pc-4080` both showed
  the read-only policy (`Host default for new chats on ...`, Mode `Workspace
  Write`, Approval `Ask when approval is needed`, Preset `Workspace Write`, a
  workspace root and the read-only sentence) with 0 clickable nodes; changing
  the fixture host's defaults to `read-only`/`ask` updated Settings in place to
  Mode/Preset `Read Only` and back with no reconnect; the QA Pi and live Pi
  showed `Not supported by this host` / `This host does not report sandbox
  permissions.`; `SandboxPolicyContentTest` (7 on-device) includes a host
  reporting `editable: true` and confirms no edit control is offered.
- **Agent updates:** history rows (`Agent team created` `Staged`, `Agent Teams
  message` `Completed`, `Subtask status updated` `Completed`) were collapsed
  inline with `Copy notice` absent; tapping expanded the durable text,
  `Members`, `Tasks` and `Copy notice`, and tapping again collapsed them. A
  live update arrived collapsed; expanding one row and appending another kept
  the expanded row open and delivered the new row collapsed. Real live DSH
  rows rendered collapsed and expanded read-only; `AgentUpdateUiTest` (7
  on-device) covers the ordering, expansion persistence, Work details
  coexistence and the Pi-like plain-notice fallback.
- **Version and regressions:** `versionName` 1.3, `versionCode` 5, App info
  `Version 1.3`; all 137 prior instrumented tests, all 526 prior JVM tests and
  all 287 prior Node tests passed inside the v1.3 runs; the Read tick,
  `Completed in 1 second` Work details header, Stop-to-Send swap, saved
  connections with sealed PINs and the restored settings were observed on the
  device.
- **Device state:** the temporary QA Pi connection was removed, the saved
  connections, drafts (`{}`), caches and settings were restored,
  `always_finish_activities` is `null`, heads-up notifications are back on and
  both fixture hosts were stopped.

## Sanitisation

- The 13 v1.3 app captures and the v1.3 App info capture come from the
  public-safe QA set: only synthetic fixture chats, the fixture host names
  (`AgentLAN QA DSH`, `AgentLAN QA Pi`) and the Settings/App info chrome are
  shown.
- In release preparation the private LAN endpoint lines and the real saved host
  labels in the Alerts list of `sandbox-dsh-readonly.png` and
  `sandbox-pi-unsupported.png`, and the private endpoint line in
  `keyboard-search-resume.png`, were painted out with the surrounding page or
  card background (the same rule as the v1.2 public set). The fixture
  connection names remain; the fixture endpoint lines are painted out.
- `sandbox-dsh-readonly.png` still shows Android's `Wireless debugging
  connected` heads-up banner at the top (system UI, not AgentLAN). The system
  status bar, keyboard and navigation bar visible in some captures are Android
  UI as well.
- Chat content is fixture data (`QA note 01..12`, `QA reply 01..12`, `QA live
  prompt/reply A1/B1`, `QA send while scrolled up`, `QA member report`,
  `QA history closing prompt/reply`, `Fix login bug`, `Where is the banana?`,
  and similar). No PIN, cookie, token, serial, real transcript, account or
  local machine name appears. Test PINs are never shown.
- Raw captures, the verification harness, device logs, UI dumps with LAN
  endpoints and the private live-host captures remain outside the public
  repository under the gitignored `.local/` directory.
- The launcher-icon screenshots are cropped to the AgentLAN icon or its
  App-info header; the full app drawer, which shows unrelated third-party
  apps, is not published. The App info capture contains only AgentLAN's own
  system screen.

## History

v1.0 verification screenshots (the green `#c8e3ce` light theme, the mint dark
theme, the approval sheet and the five-screen theme set), the v1.1 set
(palette, work details, permission, shutdown and thinking screens) and the
v1.2 set (full Markdown, assistant colours, delivery ticks, dynamic thinking,
Work details headers, permission and settings) were published in their
releases and remain in the repository history. The v1.3 set replaces them for
the current release: 13 sanitised v1.3 app captures + the new v1.3 App info
version capture + the 3 retained v1.0 icon checks (17 PNGs). No screenshot from
the v1.0, v1.1 or v1.2 set is presented as a v1.3 screen.
