# Verification screenshots

This directory holds the sanitised device screenshots from the v1.1
verification run (the v1.1 device verification pass) on the ASUS Android testing phone. They show the
v1.1 palette, work details and chat actions, the two chat-display settings,
the first-run nearby-device permission flow, auto-discovery, the background
shutdown actions and per-model thinking levels. They are the public copy of the
evidence; raw captures, device logs and analysis dumps are not published.

The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`
and `themed-icon.png`) are retained from the v1.0 icon verification: the
launcher icon and its assets are unchanged in v1.1. `appinfo-version.png` is a
new v1.1 capture and also shows the `Nearby devices and Notifications` app
permissions.

## What was verified

- Build under test: the final v1.1 debug APK (`versionName` 1.1,
  `versionCode` 3, targetSdk 36, minSdk 29) built at 15:57 UTC after the
  auto-discovery fix. Version metadata was confirmed with
  `adb shell dumpsys package dev.agentlan.mobile` (`versionName=1.1`,
  `versionCode=3`) and in the system App info screen.
- Device: an ASUS Android 15 (API 35) phone, 1080 x 2400 at 440 dpi, ASUS
  launcher 11.5.0.67_260710. The device serial is not recorded. **Limitation:**
  the daily phone was unavailable; every device check ran on this ASUS testing
  phone only.
- Screen data: deterministic fake DSH and Pi hosts (repository fixtures/stub
  harnesses) with a test PIN and fixture chats (for example "Fix login bug",
  "Release checklist", "Old prototype notes"). No real harness, no language
  model, no real PIN, transcript or account is shown. The temporary connections
  and settings used for the checks were removed or restored afterwards.
- Suites on the final source: 476 JVM tests in 42 classes (0 failures, 0
  errors, 0 skipped), lint 0 errors (26 warnings, 2 hints), and
  `OK (129 tests)` from 13 instrumented classes on the phone. Host suites:
  262 Node tests, 0 failures. The signed release APK was built separately from
  the clean release tree (see the root [README](../../README.md) and
  [testing.md](../testing.md)).

## Screenshots: palette, chat and work details

| File | Shows |
| --- | --- |
| `screenshots/chat-list-light.png` | Chat list, Light: `#FFFFFF` page, `#F8F9FA` cards, `#F1F3F4` connection chip, Accent `#1967D2` section labels and New chat FAB. |
| `screenshots/chat-list-dark.png` | Chat list, Dark: `#000000` page, `#121214` cards, `#1E1F22` connection chip, Accent `#8AB4F8`. |
| `screenshots/chat-light.png` | Chat, Light: white page, Body `#202124` user bubble on neutral `#E8EAED`, unlabelled Success `#188038` assistant prose, symbol-only Copy actions, model and thinking chips. |
| `screenshots/chat-work-details-collapsed-dark.png` | Completed turn, Dark, default **Detailed** + **On completion**: one collapsed `Work details` group with status `Completed`, assistant Markdown (`Echo: QA`, `Done. The fixture turn is complete.`), a fenced code block on `#1A1A1D` with coloured tokens and the Copy symbol. |
| `screenshots/work-details-expanded-dark.png` | Same completed turn with the group expanded: member rows (`Thought Process`, `Tool · bash`, `Tool · read`) collapsed with one-line briefs, statuses and no per-row actions until expanded. |
| `screenshots/tool-expanded-dark.png` | `Tool · bash` and `Thought Process` rows expanded: full thinking text, pretty-printed Arguments, Output, and Copy thought/tool symbols only on the expanded content. |
| `screenshots/chat-running-dark.png` | Running turn, Dark: `Working`, one expanded `Work details` group with status `Running`, live member rows, and the composer Stop symbol in place of Send. |
| `screenshots/chat-stopped-dark.png` | Stopped turn, Dark: the group header shows `Stopped` (neutral Subtle) and no member rows while collapsed. |
| `screenshots/work-details-on-next-expanded-light.png` | **On next message** timing, Light: the new turn's group stays expanded at completion. |
| `screenshots/work-details-on-next-collapsed-light.png` | Same chat: sending the next prompt collapsed the previous turn's group; the earlier group is a collapsed header with `Completed`. |
| `screenshots/work-details-compact-light.png` | **Compact** mode, Light: expanded tool row shows title, status, Summary and Output only (no Arguments, no briefs); the group collapsed after completion. The system keyboard is visible and is outside the app palette. |
| `screenshots/settings-top-dark.png` | Settings top, Dark: Appearance followed by the new **Chat display** section with `Work details = Detailed` and `When to Collapse Work Details = On completion` (the defaults), then Notifications and Nearby devices. |
| `screenshots/settings-collapse-next-light.png` | Settings top, Light: **Chat display** with `Work details = Detailed` and `When to Collapse Work Details = On next message`; white page, Accent section labels and `#F1F3F4` value pills. |
| `screenshots/settings-verbose-light.png` | Settings top, Light: `Work details = Verbose`; the second row still reads `On completion`. |
| `screenshots/thinking-low-dark.png` | Per-model thinking on DSH, Dark: chat with `Model: DeepSeek Flash` and `Thinking: Low` (the model default) and the stopped `Work details` group; the user bubble is `#E8EAED` on `#2A2B2E`. |
| `screenshots/thinking-fallback-dark.png` | Thinking rejection fallback, Dark: host notice `Unknown thinking level for this model: medium` with Dismiss; the Thinking sheet lists only `Low`, `Medium`, `High` (the model's levels) and keeps `Low` selected. |

## Screenshots: first-run nearby-device permission and discovery

| File | Shows |
| --- | --- |
| `screenshots/nearby-rationale-dark.png` | Fresh app data: the first-run `Allow nearby devices` rationale with its exact body text, filled `Allow`, text `Not now`. |
| `screenshots/connect-dark.png` | Connect screen after `Not now`: no system request was launched; `Find hosts on Wi-Fi`, `Enter address and PIN` and `Scan pairing code` stay active. |
| `screenshots/nearby-system-request-dark.png` | The system `NEARBY_WIFI_DEVICES` dialog (`Allow AgentLAN to find, connect to and determine the relative position of nearby devices?`). |
| `screenshots/nearby-denied-banner-dark.png` | After `Don't allow`: the inline denied banner with the exact text and `Allow nearby devices`; manual entry and QR stay active. |
| `screenshots/nearby-permanent-denied-dark.png` | After a second denial: the permanent-denied banner with `Open settings`. |
| `screenshots/settings-nearby-off-dark.png` | Settings while the permission is off: `Nearby devices permission is off.`, its description and `Open settings`; the Background section shows `Background alerts are off.` and no Stop button (no eligible connection). |
| `screenshots/discovery-results-dark.png` | After the permission is granted: `Found on this network` lists the discovered DSH and Pi hosts with their `Use` actions; the LAN endpoint lines are painted out. |
| `screenshots/discovery-manual-prefill-dark.png` | Tapping a discovered host opens the manual sheet prefilled with that host's Port; the LAN address field is painted out. |

## Screenshots: background shutdown and Stop AgentLAN

| File | Shows |
| --- | --- |
| `screenshots/settings-background-light.png` | Settings lower section, Light: Nearby devices allowed, Alerts rows, **Background** with `Background alerts are running for 2 connections.`, both supporting texts and the filled primary `Stop AgentLAN` button; Battery card on `#FEF7E0`. |
| `screenshots/settings-background-one-dark.png` | Settings lower section, Dark: `Background alerts are running for 1 connection.` (exact singular) with the Stop button; the alerts row and endpoint line are painted out. |
| `screenshots/notification-stop-agentlan.png` | Notification shade: `AgentLAN alerts` / `Watching 2 of 2 hosts` with the exact `Stop AgentLAN` action. The Wi-Fi network name in the quick-settings area is painted out; the other notifications are system/PowerMaster UI, not AgentLAN. |
| `screenshots/reopened-after-stop-light.png` | Reopened after **Stop AgentLAN**: the chat list for the last connection is restored and alerts restart (`Watching 2 of 2 hosts` in the verification log); saved connection, PIN and settings survive. |
| `screenshots/reopened-after-recents-light.png` | Reopened after a Recents swipe: the chat list is restored and background alerts restart; the endpoint line is painted out. |

## Screenshots: version and launcher icon

| File | Shows |
| --- | --- |
| `screenshots/appinfo-version.png` | System App info for `dev.agentlan.mobile` at **Version 1.1**, with `Permissions: Nearby devices and Notifications`. |
| `screenshots/launcher-icon.png` | Retained v1.0 icon check: default launcher icon (app-drawer cell, 160 px circle, cropped), monochrome lazy-robot glyph `#57c896` on the dark surface `#0b1a14`. |
| `screenshots/appinfo-icon.png` | Retained v1.0 icon check: the same icon in the system App-info header (126 px circle, cropped). |
| `screenshots/themed-icon.png` | Retained v1.0 icon check: Android 13+ themed icons enabled, the white-alpha monochrome layer tinted `#d8e2ff` on the launcher's themed circle `#474747`. |

## Measured values

The public screenshots were measured pixel by pixel; the contrast ratios use
the WCAG 2.x formula and are the values recorded for the v1.1 token set in
[the interaction specification](../v1.1-interaction-spec.md) section 2.5.

| Item | Expected | Measured |
| --- | --- | --- |
| Page background, Light | `#FFFFFF` | `#FFFFFF` on chat list (1,739,583 px), chat, settings and connect screens. |
| Page background, Dark | `#000000` | `#000000` on chat list (1,768,498 px), chat, settings and connect screens. |
| Cards / surfaces, Light | `#F8F9FA` | `#F8F9FA` (661,270 px in `chat-list-light.png`; `#F8F9FA` in settings). |
| Cards / surfaces, Dark | `#121214` | `#121214` (661,198 px in `chat-list-dark.png`). |
| Chips / `surfaceVariant`, Light | `#F1F3F4` | `#F1F3F4` (46,352 px in the chat list; 47,842 px in `chat-light.png`). |
| Chips / `surfaceVariant`, Dark | `#1E1F22` | `#1E1F22` (46,312 px in the chat list). |
| Body text, Light | `#202124` | `#202124` (5,348 px in `chat-light.png`); 16.10:1 on white. |
| Body text, Dark | `#E8EAED` | `#E8EAED` (10,149 px in the chat list); 17.42:1 on black. |
| Accent, Light | `#1967D2` | `#1967D2` (52,893 px in `chat-list-light.png`); 5.37:1 on white. |
| Accent, Dark | `#8AB4F8` | `#8AB4F8` (52,893 px in `chat-list-dark.png`); 9.96:1 on black. |
| Assistant response (Success), Light | `#188038` | `#188038` (2,277 px in `chat-light.png`); 5.02:1 on white. |
| Assistant response (Success), Dark | `#81C995` | `#81C995` (7,313 px in `chat-work-details-collapsed-dark.png`); 10.72:1 on black. |
| Subtle / secondary text, Light | `#3C4043` | `#3C4043` (13,541 px in the chat list); 10.47:1 on white. |
| Subtle / secondary text, Dark | `#BDC1C6` | `#BDC1C6` (13,568 px in the chat list); 11.61:1 on black. |
| User bubble, Light | `#E8EAED` with Body `#202124` | `#E8EAED` bubble (43,573 px in `chat-light.png`) with `#202124` text; 13.36:1. |
| User bubble, Dark | `#2A2B2E` with Body `#E8EAED` | `#2A2B2E` bubble (60,104 px in `thinking-low-dark.png`) with `#E8EAED` text; 11.75:1. |
| Code block, Dark | `#1A1A1D` background, token colours | `#1A1A1D` (194,122 px in `chat-work-details-collapsed-dark.png`); string `#97C67B` (1,239 px), variable `#B5BCC5` (287 px), punctuation/Body `#E8EAED`; 4.71:1 to 14.41:1 on the code background (spec table). |
| Composer surface | `surface` with the existing 2 dp tonal elevation | Renders `#E8EFF7` light / `#1A1D24` dark: the base `surface` `#F8F9FA`/`#121214` with the Accent `surfaceTint` (`#1967D2`/`#8AB4F8`) applied by Material 3 tonal elevation. It is derived from the theme roles, not a hardcoded colour. |
| Old v1.0 mint/green colours in the app screens | 0 | **0 px** in all 29 v1.1 app screenshots for `#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F` and `#57C896` (the launcher icon and the retained icon screenshots keep the documented icon colours). |
| System App info | Version 1.1, package `dev.agentlan.mobile` | `Version 1.1` / `dev.agentlan.mobile`; permissions row `Nearby devices and Notifications`. |
| Default launcher icon (v1.0 check, icon unchanged) | Mint glyph on dark surface | Exact `#0b1a14` surface (12,403 px) and `#57c896` glyph (4,462 px + antialiasing); legible, no clipping in the circle mask. |
| App-info icon (v1.0 check) | Same glyph and colours | Exact `#0b1a14` (7,327 px) and `#57c896` (1,822 px); same glyph. |
| Android 13+ themed icon (v1.0 check) | White-alpha monochrome layer tinted by launcher | AgentLAN rendered as the monochrome glyph tinted `#d8e2ff` on `#474747`; mask IoU 0.99 against the normal icon glyph; restored to `#0b1a14` + `#57c896` when themed icons are turned off. |
| Icon provenance in the installed APK (v1.0 check) | All layers match `assets/icon/generation.json` | 15/15 launcher PNG layers match (dark-surface foreground/background and the shared monochrome layer); `assets/icon` holds the 42 PNGs listed in `generation.json`; no artwork outside the monochrome glyph. The icon assets were untouched in v1.1 and the adaptive icon XML in the v1.1 build still carries `background`, `foreground` and `<monochrome>` layers. |

Contrast values above are the recorded ratios from the v1.1 token tables;
`ThemeTest` (12 tests) and the instrumented `ThemeContentColorTest` (2 tests)
check all Material 3 roles, the extra tokens and the contrast pairs. The two
documented token exceptions stay as recorded in the specification: light Muted
`#80868B` is 3.68:1 on white and is used only for code line numbers/comments,
and the light `outline` role is a non-text boundary. The system keyboard,
status bar and notification shade shown in some screenshots are Android UI, not
AgentLAN colours.

## Verified behaviour in this set

- **First-run permission:** fresh data showed the rationale on the Connect
  screen; `Not now` launched no request; `Find hosts on Wi-Fi` launched the
  `NEARBY_WIFI_DEVICES` dialog; deny showed the exact banner; a second deny
  showed the permanent-denied banner with `Open settings`; Settings showed the
  off status and `Open settings`; after granting the permission (simulated with
  `pm grant` after the app's settings action) the banner cleared, discovery
  auto-started and both test hosts appeared; Settings then read "Nearby devices
  permission is allowed."
- **Auto-discovery and manual fallback:** the first 1.1 build returned no
  hosts. The root cause was in the app: `DiscoveryTracker`/`MdnsDiscovery`
  passed the unresolved `onServiceFound` service (port 0 and empty TXT on
  Android 15) into the candidate and rejected every resolved host. The fix
  uses the resolved `NsdServiceInfo`; on the rebuilt 15:57 APK both test hosts
  were accepted and shown. Manual entry and QR stayed active in every
  permission state, and tapping a result prefilled the manual sheet.
- **Background stop:** Back and Home kept the alert service, the ongoing
  notification and the watchers running; swiping AgentLAN from Recents, the
  Settings `Stop AgentLAN` button and the notification `Stop AgentLAN` action
  each left no AgentLAN foreground service and no AgentLAN notifications; the
  task closed on the two explicit stops; reopening restored the chat list and
  alerts; saved connections, PINs, drafts/cache and settings survived.
- **Work details:** Detailed + On completion defaults; one group per assistant
  turn with no boxes; collapsed at completion with no member rows or actions;
  member rows appear only inside an expanded group, reset to collapsed when the
  group collapses; Verbose starts expanded and its header does not toggle;
  Compact shows title/status/Summary/Output only; On next message collapses the
  previous group when the next prompt is sent; the tool/thought Copy symbols
  appear only on expanded content. A failed run's group status, live Retry/Edit
  symbols and running Compact rows were not exercised live (unit and
  instrumented tests cover them; no test host advertised `retryMessage` or
  `editMessage`).
- **Thinking:** DSH Flash showed `Thinking: Low` (model default) with only
  Low/Medium/High in the sheet; selecting Medium sent `setThinking` and updated
  the label; switching to Pro resolved to Low (Pro's first level) and listed
  only Low/High; DeepSeek Chat (no levels) hid the chip; back to Flash returned
  to Low. A one-shot host rejection of `setThinking("medium")` showed the error
  notice and kept the valid `Low` selection. Pi showed the same filtering with
  its stub models (Stub Model Low/Off/Low/High; Stub Fast no chip). Invalid
  session thinking ids delivered by a host are covered by `ThinkingUiTest` and
  the `ThinkingLevelsTest`/`ChatControllerTest` JVM tests because both hosts
  normalize summaries.
- **Version and icon:** `dumpsys` and the system App info screen show 1.1/3;
  the monochrome adaptive icon layers are unchanged in source and in the build.

## Sanitisation

- Private LAN addresses and ports in the app screens are painted out with the
  surrounding background colour (chat-list connection lines, settings connection
  rows and the saved-connection line in `discovery-manual-prefill-dark.png`,
  which the automatic sanitisation pass had missed). No host address or port is readable in
  the public images.
- The Wi-Fi network name in the notification-shade capture is painted out.
  Test PINs are not shown; the manual-sheet screenshots show only the keyboard
  PIN dots or the PIN field placeholder.
- Connection display names are the fixture test-host names `AgentLAN QA DSH`
  and `AgentLAN QA Pi`; chat titles and prompts are fixture data
  (`Fix login bug`, `Release checklist`, `Old prototype notes`, "Where is the
  banana?", "In the fruit bowl.", `HOLD`, `Echo: QA`, `Echo: second`). No local
  machine name, user name, real transcript, account, PIN, session cookie or
  token appears.
- The launcher-icon screenshots are cropped to the AgentLAN icon or its
  App-info header; the full app drawer, which shows unrelated third-party apps,
  is not published. The notification-shade capture includes unrelated system
  and PowerMaster notifications; they are not AgentLAN UI.
- Raw captures, device logs, the UI dumps and the analysis scripts remain
  outside the public repository under the gitignored `.local/` directory.

## History

v1.0 verification screenshots (the green `#c8e3ce` light theme, the mint dark
theme, the approval sheet and the five-screen theme set) were published in the
v1.0 release and remain in the repository history. The v1.1 set replaces them
for the current release; the three icon screenshots are carried over unchanged
because the icon did not change. The v1.0 measurements and limitations are
recorded in the v1.0 release notes and in [testing.md](../testing.md). No
screenshot from the v1.0 theme set is presented as a v1.1 screen.
