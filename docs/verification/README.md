# Verification screenshots

This directory holds the sanitised device screenshots from the v1.4
verification run on the ASUS Android testing phone. They show the revised chat
scroll states and the icon-only half-viewport `Jump to latest` arrow, the
whole-app `Small` / `Normal` / `Large` text-size settings and preview, Large
Markdown/code/table and dialog layouts, the keyboard lifting the newest chat
content above the composer, and the keyboard-resume behaviour. They are the
public copy of the evidence; raw captures, private live-host captures, device
logs and analysis dumps are not published.

The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`
and `themed-icon.png`) are retained from the v1.0 icon verification: the
launcher icon and its assets are unchanged in v1.1, v1.2, v1.3 and v1.4. The
`appinfo-version.png` capture is new for v1.4 and shows `Version 1.4`.

## What was verified

- Build under test: the final v1.4 debug APK (`versionName` 1.4,
  `versionCode` 6, targetSdk 36, minSdk 29), 41,282,785 bytes, SHA-256
  `285a7334ed26e4ca8fad6560b72e57d7c4d111769e59122ef516b4e4dc6c5119`, built
  from this working tree after `./gradlew clean`; the installed `base.apk`
  read back from the phone had the identical SHA-256. Version metadata was
  confirmed with `adb shell dumpsys package dev.agentlan.mobile`
  (`versionName=1.4`, `versionCode=6`), the on-device `AppVersionTest` and the
  system App info screen.
- Device: an ASUS `ASUS_AI2302` Android 15 (API 35) phone, 1080 x 2400 at
  440 dpi. The device serial is not recorded. **Limitation:** the daily phone
  was unavailable; every device check ran on this ASUS testing phone only.
- Screen data: all app captures use the protocol-faithful fixture host
  (`AgentLAN QA DSH` on 3999; an isolated Pi fixture on 7692 was used for the
  fallback checks but none of its captures are in this set) with synthetic
  fixture chats (`Release checklist`, `Tall reply`, `Fix login bug`) and test
  PINs; no real harness, no language model, no real PIN, transcript or account
  is shown. Real live DSH and Pi hosts were connected and real chats opened
  read-only; their captures contain the user's real chat content and are not
  published. The DSH launch verification (Pi session audit, launcher log,
  isolated profile/installer checks, router-state reproduction) has no public
  screenshots; its evidence is in the private `.local/` area and is summarised
  in [testing.md](../testing.md) sections 5.1, 5.6 and 5.7.
- Suites on the final source: 601 JVM tests in 49 classes (0 failures, 0
  errors, 0 skipped), lint 29 issues (0 errors, 27 warnings, 2 hints; the only
  finding in a v1.4-touched file is the pre-existing `AutoboxingStateCreation`
  hint on `SettingsScreen.kt` line 62), `OK (200 tests)` from 19 instrumented
  classes on the phone, and 326 Node tests, 0 failures. The signed release
  candidate was built separately from the clean release tree (see the root
  [README](../../README.md) and [testing.md](../testing.md)).
- Device runs did not restart, stop or reload the live DSH or Pi hosts, and
  did not touch the live local model router; live ports stayed up. The
  device-verified artifact is the debug build; the signed release APK is the
  candidate verified by signature, `zipalign`, badging, launcher-layer and
  checksum checks and was not installed on the phone.

## Screenshots: chat scrolling and Jump to latest

| File | Shows |
| --- | --- |
| `screenshots/chat-open-bottom.png` | Chat `Release checklist` opened at the true bottom (Small): the newest reply (`QA history closing reply: the checklist is complete.`) is visible, the icon-only arrow is absent, content action glyphs are 16 dp and the composer shows the model/thinking chips. |
| `screenshots/jump-to-latest-arrow.png` | Scrolled up past half the visible viewport with no new content: the icon-only 48 dp circular down-arrow button overlays the bottom of the transcript (one node with content-description `Jump to latest`, zero visible text nodes, bounds `[474,1881][606,2013]`), with the newest visible row (`QA reply 12: acknowledged item 12 on the test phone.`) partly behind it. |
| `screenshots/scrolled-up-new-content.png` | The same scrolled-up reader after a live turn `B1` was appended below: the visible message and control nodes and their bounds are identical to before the append, and `B1` is not visible. |
| `screenshots/after-jump-bottom.png` | After tapping the arrow: the appended `QA live prompt B1` / `QA live reply B1` turn is visible at the bottom, the arrow is gone, and earlier turns and Read ticks are above it. |
| `screenshots/new-content-pinned-large.png` | At Large text size, new content `A1` arrived while pinned: the new reply is at the bottom with no arrow, and the earlier text is at 1.30x. |
| `screenshots/send-while-up.png` | After sending `QA send while scrolled up` while scrolled up: the view jumped to the bottom, showing the sent bubble with its green Read tick, the collapsed `Completed in 1 second` Work details group and the echo reply; the composer is cleared and the arrow is absent. |
| `screenshots/work-details-expanded.png` | The Work details group expanded at the bottom with the keyboard open: the view stays pinned to the new bottom, showing the `Tool · bash` / `Completed` / echo content with no arrow. |
| `screenshots/agent-update-at-bottom.png` | A live agent update row `U1` arrived collapsed at the bottom while pinned: the unboxed `Agent Teams message` header (`dev · QA live member report U1: live update received.`, `Completed`) sits above the composer with no arrow. |

## Screenshots: whole-app text sizes

| File | Shows |
| --- | --- |
| `screenshots/settings-text-size-small.png` | Settings > Appearance at Small (the default): the `Text size` heading, description ("Choose how large text appears across AgentLAN. Small is the current default."), Small/Normal/Large radio rows and the live preview card `Preview · Small` with chat body sample, monospace `val textSize = "Small"` code sample and caption. |
| `screenshots/settings-text-size-large.png` | The same Settings view at Large (1.30x): Large selected, `Preview · Large`, `val textSize = "Large"`, wrapped description and caption, all content readable and every row still 48 dp. |
| `screenshots/chat-large-bottom.png` | Chat `Tall reply` at Large opened at the end of the long newest reply: the bottom of the reply is visible above the composer/chips with no arrow. |
| `screenshots/chat-large-markdown.png` | `Tall reply` at Large: scaled Markdown heading, wrapped paragraphs and checklist rows; the arrow is visible while scrolled up. |
| `screenshots/chat-large-table-code.png` | `Tall reply` at Large: scaled code block `fun followLatest(...)` and the Markdown table columns `Preset` / `Scale` / `Heading` with the arrow visible. |
| `screenshots/chat-large-table-scrolled.png` | The same table after a horizontal scroll: `Heading` / `Body` / `Code` columns and row values (`16sp`, `18.4sp`, `20.8sp`, `16.1sp`, `18.2sp`, ...) are fully readable instead of clipped. |
| `screenshots/dialog-large.png` | The `Rename chat` dialog over the fixture chat list at Large: scaled title, `Title` label and `Tall reply` field, and clickable `Cancel` / `Rename` actions. The QA fixture endpoint line behind the dimmed dialog was painted out with the surrounding dimmed background. |

## Screenshots: keyboard lift and resume

| File | Shows |
| --- | --- |
| `screenshots/keyboard-lift-large.png` | `Tall reply` at Large with Gboard open: the transcript viewport shrank and the end paragraph (`QA tall reply end: the bottom of this long reply stays visible above the composer with the keyboard open.`) stays visible above the composer/chips; no arrow. |
| `screenshots/keyboard-pinned-new-content.png` | At Large with the keyboard open and the view pinned: newly appended `A2` reply is visible inside the shrunken transcript with no arrow. |
| `screenshots/keyboard-scrolled-up-large.png` | At Large, scrolled up with the keyboard open: the leading content stays at the same place and the arrow stays visible at the keyboard's top edge. |
| `screenshots/keyboard-resume-large.png` | Returning from HOME with a draft at Large: the composer holds `QA resume draft`, is not focused, and the keyboard is closed (`mInputShown=false`). |

## Screenshots: version and retained icon checks

| File | Shows |
| --- | --- |
| `screenshots/appinfo-version.png` | System App info for `dev.agentlan.mobile` at **Version 1.4** / `dev.agentlan.mobile`. Captured on the same ASUS phone. |
| `screenshots/launcher-icon.png` | Retained v1.0 icon check: default launcher icon (app-drawer cell, 160 px circle, cropped), monochrome lazy-robot glyph `#57c896` on the dark surface `#0b1a14`. |
| `screenshots/appinfo-icon.png` | Retained v1.0 icon check: the same icon in the system App-info header (126 px circle, cropped). |
| `screenshots/themed-icon.png` | Retained v1.0 icon check: Android 13+ themed icons enabled, the white-alpha monochrome layer tinted `#d8e2ff` on the launcher's themed circle `#474747`. |

## Measured values

The public screenshots were measured pixel by pixel with Pillow; contrast
ratios use the WCAG 2.x formula and are recorded for the v1.1 token set in
[the interaction specification](../v1.1-interaction-spec.md) section 2 and the
v1.2, v1.3 and v1.4 mappings in [theme.md](../theme.md) sections 7, 8 and 9.
The 19 v1.4 app captures are light mode only; the dark values quoted below are
the recorded token ratios, not re-measured in v1.4.

| Item | Expected | Measured |
| --- | --- | --- |
| Old v1.0 mint/green palette in app screens | 0 px | **0 px** of `#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896` in all 19 v1.4 app screenshots (the App info capture is Android system UI; the launcher icon and the three retained icon screenshots keep the documented icon colours). |
| Page background | `#FFFFFF` light / `#000000` dark | `#FFFFFF` 2,068,543 px in `chat-open-bottom.png`; 1,818,223 px in `jump-to-latest-arrow.png`; 2,147,184 px in `settings-text-size-small.png`; 2,083,641 px in `settings-text-size-large.png`; 1,162,269 px in `keyboard-lift-large.png`; 2,061,583 px in `chat-large-bottom.png`. |
| User bubble | `#E8EAED` light / `#2A2B2E` dark with Body text | `#E8EAED` 195,005 px in `chat-open-bottom.png`; 430,833 px in `jump-to-latest-arrow.png`; Body on the bubble 13.36:1 light / 11.75:1 dark (token matrix). |
| Body text | `#202124` light / `#E8EAED` dark | `#202124` 27,764 px in `chat-open-bottom.png`; 37,823 px in `jump-to-latest-arrow.png`; 16,943 px in `settings-text-size-small.png`; 25,169 px in `settings-text-size-large.png`; 138,781 px in `chat-large-bottom.png`; 62,368 px in `keyboard-lift-large.png`; 9,648 px in `dialog-large.png`. |
| Subtle text | `#3C4043` light / `#BDC1C6` dark | `#3C4043` 20,648 px in `chat-open-bottom.png`; 9,075 px in `jump-to-latest-arrow.png`; 16,693 px in `settings-text-size-small.png`; 25,666 px in `settings-text-size-large.png`; 12,244 px in `chat-large-bottom.png`; 12,265 px in `keyboard-lift-large.png`; 10.47:1 light / 11.61:1 dark on the page. |
| Accent | `#1967D2` light / `#8AB4F8` dark | `#1967D2` 178 px in `jump-to-latest-arrow.png` (the arrow icon); 6,828 px in `settings-text-size-small.png` (headings, selected radio, preview label); 10,211 px in `settings-text-size-large.png`; 3,610 px in `dialog-large.png` (Cancel/Rename); 5.37:1 light / 9.96:1 dark on the page. |
| Success | `#188038` light / `#81C995` dark | `#188038` 2,455 px in `chat-open-bottom.png` (the Connected label, a Read tick and the `Completed` agent-update statuses); 1,441 px in `chat-large-bottom.png` and `keyboard-lift-large.png`; 5.02:1 light / 10.72:1 dark on the page. |
| Jump to latest button | `surface` + 3dp primary tonal elevation, Accent 24dp arrow, 48dp circle | Region `[474,1881][606,2013]` (132 x 132 px = 48dp): fill `#E6EDF7` 13,198 px (`surface` `#F8F9FA` plus the 3dp primary tonal elevation), arrow icon `#1967D2` 178 px; one node with content-description `Jump to latest`, zero visible text nodes. |
| Text size preview card | `surface` `#F8F9FA`; Accent label; Body sample; Subtle code/caption | Card region `[56,1500][1048,1900]` in `settings-text-size-small.png`: `#F8F9FA` 330,000 px, `#1967D2` 963 px, `#202124` 1,657 px, `#3C4043` 5,532 px; full screenshot cards `#F8F9FA` 330,320 px (Small) and 390,924 px (Large). |
| Cards and chips | `surface` `#F8F9FA`, `surfaceVariant` `#F1F3F4` | `#F8F9FA` 330,320 px in `settings-text-size-small.png`, 390,924 px in `settings-text-size-large.png`; `#F1F3F4` 47,842 px in the Small chat captures and 68,075 px in the Large chat captures (model/thinking chips), 559,914 px in the Rename dialog of `dialog-large.png` (`surfaceContainerHigh`). |
| Dialog at Large | Dialog surface `#F1F3F4`, Body `#202124`, Accent `#1967D2` | `#F1F3F4` 559,914 px; `#202124` 9,648 px; `#1967D2` 3,610 px; `Cancel` at `[449,1391][606,1463]` and `Rename` at `[694,1391][881,1463]` clickable. |
| System App info | Version 1.4, package `dev.agentlan.mobile` | `Version 1.4` / `dev.agentlan.mobile`. |
| Default launcher icon (v1.0 check, icon unchanged) | Mint glyph on dark surface | Exact `#0b1a14` surface (12,403 px) and `#57c896` glyph (4,462 px + antialiasing); legible, no clipping in the circle mask. |
| App-info icon (v1.0 check) | Same glyph and colours | Exact `#0b1a14` (7,327 px) and `#57c896` (1,822 px); same glyph. |
| Android 13+ themed icon (v1.0 check) | White-alpha monochrome layer tinted by launcher | AgentLAN rendered as the monochrome glyph tinted `#d8e2ff` on `#474747`; mask IoU 0.99 against the normal icon glyph; restored to `#0b1a14` + `#57c896` when themed icons are turned off. |
| Icon provenance in the installed APK (v1.4 check) | All layers match `assets/icon/generation.json` | The v1.4 release candidate's 15/15 launcher layers render identically to the monochrome/dark assets (0 archived previous-artwork matches); `assets/icon` holds the 42 PNGs listed in `generation.json`; the adaptive icon XML still carries `background`, `foreground` and `<monochrome>` layers; the icon assets were untouched in v1.1, v1.2, v1.3 and v1.4. |

Contrast values are the recorded ratios from the token tables and the mapping
tables in [theme.md](../theme.md) sections 7, 8 and 9. `ThemeTest` (14 tests)
checks the Material 3 roles, extra tokens, contrast pairs, the v1.2
assistant-prose Body roles and the delivery-tick non-text contrast on the user
bubble; `TextSizeTest` (6 tests) checks the v1.4 preset labels, wire values,
scales, Small fallback and typography scaling of all 15 Material styles; the
instrumented `ThemeContentColorTest` (2 tests) checks inherited Body content
colour in both modes. The v1.4 additions reuse the existing roles, so no new
token test was added. The two documented token exceptions stay as recorded in
the specification: light Muted `#80868B` is 3.68:1 on white and is used only
for code line numbers/comments, and the light `outline` role is a non-text
boundary. The system keyboard, status bar and the App info chrome are Android
UI, not AgentLAN colours.

## Verified behaviour in this set

- **Chat scrolling and Jump to latest:** the chat opened at the true bottom;
  with the fixture viewport `[0,263][1080,2035]` (height 1,772 px, half = 886
  px) a 392 px scroll-up stayed below half and the arrow was absent, and a
  further 713 px (total ~1,105 px, past half) showed the icon-only arrow with
  no new content. A live turn appended while scrolled up left the visible
  message/control nodes and bounds identical; tapping the arrow reached the
  bottom, hid it and showed the new turn; new content while pinned stayed at
  the bottom; Work details expansion at the bottom and a live agent update
  row stayed pinned to the new bottom with no arrow; sending while scrolled up
  jumped to the latest and cleared the composer. `ChatScrollUiTest` (30
  on-device) and `ChatScrollPolicyTest` (28 JVM) cover the streaming,
  thinking/tool growth, older-item Work details growth, bursts, viewport,
  recreation and threshold edge cases (499/500/501 px at 1,000 px viewport).
- **Whole-app text sizes:** Small is the default and has no `textSize` key in
  `settings.json`; Normal applied live to `Preview · Normal` / `val textSize =
  "Normal"`, wrote `"textSize":"normal"` and measured 1.15x text (`Settings`
  title `224x77` -> `256x89`, code sample `465` -> `535`, preview label
  `226x44` -> `283x51`); Large wrote `"textSize":"large"` and measured 1.30x
  (`Settings` title `290x101`, Appearance `272x72`, preview label `294x58`,
  code sample `604x58`) with wrapped description/caption fully visible.
  Large survived force-stop and relaunch, and selecting Small removed the key
  and restored the baseline bounds. At Large, Markdown heading, checklist,
  code block, horizontally scrollable table (`Preset`/`Scale`/`Heading` with
  cell values including `16sp`, `18.4sp`, `20.8sp`, `16.1sp`, `18.2sp`),
  composer chips and the `Rename chat` dialog all rendered and stayed usable;
  `Copy response` glyphs measured `44x44` px = 16 dp at Small and `57x57` px =
  20.8 dp at Large, composer Add attachment/Send `50x50` px = 18 dp and
  `64x64` px = 23.4 dp, with `132x132` px = 48 dp clickable parents.
  `TextSizeUiTest` (9 on-device) and `ChatActionSymbolSizeTest` (5 on-device)
  pass on the same build.
- **Keyboard lift and resume:** at Large, `Tall reply` closed at the bottom
  showed the end paragraph (`QA tall reply end: ...`) at `[33,1625][1047,1841]`
  in viewport `[0,275][1080,2001]`; with Gboard open (`mInputShown=true`) the
  viewport shrank to `[0,275][1080,1118]`, the composer moved to
  `[171,1249][909,1423]`, and the same end paragraph was visible at
  `[33,758][1047,974]` with no arrow. `A2` appended while the keyboard was
  open stayed visible at `[33,814][1047,958]`; scrolled-up content kept its
  top-left `(33,275)` and the arrow stayed visible (moving from
  `[474,1847][606,1979]` to `[474,964][606,1096]`). The v1.3 keyboard-resume
  rule held: the `QA resume draft` composer draft survived HOME -> relaunch
  unfocused with `mInputShown=false`, no focused node, at the bottom with no
  arrow; tapping reopened the keyboard and clearing the draft left
  `drafts.json` `{}`. `KeyboardResumeUiTest` (3 on-device) passes unchanged.
- **Version and regressions:** `versionName` 1.4, `versionCode` 6, App info
  `Version 1.4`; all 172 prior instrumented tests, all 574 prior JVM tests and
  all 313 prior Node tests passed inside the v1.4 runs (200 instrumented, 601
  JVM, 326 Node). v1.3 features observed on the device: agent update rows
  collapsed inline and expanded read-only, Read ticks, Work details groups,
  saved connections with sealed PINs, live DSH/Pi hosts opened read-only; no
  model loaded and no prompt sent to a live session.
- **Device state:** the temporary QA hosts were stopped, `settings.json` and
  `drafts.json` were restored, the saved connection ids and active connection
  were restored, heads-up notifications were restored after the captures, and
  the device returned to the home screen with the v1.4 debug build and app data
  present. Opening chats updated the app's offline caches; caches were not
  restored.

## Sanitisation

- The 19 v1.4 app captures and the v1.4 App info capture come from the
  public-safe QA set: only synthetic fixture chats (`AgentLAN QA DSH`;
  `Release checklist`, `Tall reply`, `Fix login bug`), fixture host names and
  Settings/App info chrome are shown. Chat content is fixture data (`QA note
  01..12`, `QA reply 01..12`, `QA live prompt/reply A1/B1`, `QA send while
  scrolled up`, `QA tall reply end: ...` and similar). No PIN, cookie, token,
  serial, real transcript, account, local machine name or live host label
  appears.
- In the public copy, the QA fixture endpoint line behind the dimmed dialog in
  `dialog-large.png` was painted out with the surrounding dimmed background.
  The raw capture in the private `.local/` evidence area still carries it.
- The final set has no Android heads-up banner: four captures were retaken
  after the system `Wireless debugging connected` notification was
  temporarily disabled (and restored afterwards). The status bar, keyboard and
  navigation bar visible in some captures are Android UI, not AgentLAN.
- One search-resume capture is private because it showed live chat search
  results; it is not in the public set. Raw captures, the verification
  harness, device logs, UI dumps and private live-host captures remain outside
  the public repository under the gitignored `.local/` directory.
- The launcher-icon screenshots are cropped to the AgentLAN icon or its
  App-info header; the full app drawer, which shows unrelated third-party
  apps, is not published. The App info capture contains only AgentLAN's own
  system screen.

## History

v1.0 verification screenshots (the green `#c8e3ce` light theme, the mint dark
theme, the approval sheet and the five-screen theme set), the v1.1 set
(palette, work details, permission, shutdown and thinking screens), the v1.2
set (full Markdown, assistant colours, delivery ticks, dynamic thinking,
Work details headers, permission and settings) and the v1.3 set (keyboard
resume, chat scrolling and the Jump to latest pill, action symbols, collapsed
and expanded agent/team rows, read-only sandbox permissions, App info
`Version 1.3`) were published in their releases and remain in the repository
history. The v1.4 set replaces them for the current release: 19 sanitised v1.4
app captures + the v1.4 App info capture + the 3 retained v1.0 icon checks
(23 PNGs). No screenshot from the v1.0, v1.1, v1.2 or v1.3 set is presented as
a v1.4 screen.
