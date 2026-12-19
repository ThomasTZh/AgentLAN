# Verification screenshots

This directory holds the sanitised device screenshots from the v1.2
verification run on the ASUS Android testing phone. They show complete
Markdown, the neutral assistant text colours, sent/read delivery ticks with
their local and cloud semantics, DSH-style Work details headers with live
activity titles and `Completed in ...` durations, dynamic per-model thinking
levels, and the v1.1 permission and settings regressions. They are the public
copy of the evidence; raw captures, private live-host captures, device logs and
analysis dumps are not published.

The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`
and `themed-icon.png`) are retained from the v1.0 icon verification: the
launcher icon and its assets are unchanged in v1.1 and v1.2. The
`appinfo-version.png` capture is new for v1.2 and shows `Version 1.2`.

## What was verified

- Build under test: the final v1.2 debug APK (`versionName` 1.2,
  `versionCode` 4, targetSdk 36, minSdk 29), built at 21:34:50 UTC, 42,040,363
  bytes, SHA-256
  `03fa7834ab35c7c387b950bda6d7042bdebbe9bca1d77ab62bfe2c0e8c70a4de`. Version
  metadata was confirmed with `adb shell dumpsys package dev.agentlan.mobile`
  (`versionName=1.2`, `versionCode=4`) and in the system App info screen.
- Device: an ASUS `ASUS_AI2302` Android 15 (API 35) phone, 1080 x 2400 at
  440 dpi. The device serial is not recorded. **Limitation:** the daily phone
  was unavailable; every device check ran on this ASUS testing phone only.
- Screen data: the ticks, synthetic unseen models and catalog refresh, Work
  details live/stopped/failed states, Markdown showcase, permission and
  settings captures use protocol-faithful fixture hosts (`AgentLAN QA DSH` and
  `AgentLAN QA Pi`) with fixture chats and a test PIN; no real harness, no
  language model, no real PIN, transcript or account is shown. Real live DSH
  and Pi hosts were connected and real chats opened read-only; their captures
  contain the user's real chat content and are not published.
- Suites on the final source: 526 JVM tests in 43 classes (0 failures, 0
  errors, 0 skipped), lint 0 errors (26 warnings, 2 hints), `OK (137 tests)`
  from 13 instrumented classes on the phone, and 287 Node tests, 0 failures.
  The signed release APK was built separately from the clean release tree (see
  the root [README](../../README.md) and [testing.md](../testing.md)).
- Device runs did not restart, stop or reload the live DSH or Pi hosts; both
  live endpoints stayed up. The device-verified artifact is the debug build;
  the signed release APK is verified by signature, `zipalign`, badging and
  launcher-layer checks.

## Screenshots: complete Markdown and assistant text colours

| File | Shows |
| --- | --- |
| `screenshots/md-open.png` | Full Markdown, Light: heading `Release notes`, bold/italic/inline code/link, bullet and nested lists, task list with a checked Accent box, blockquote, GFM table `Surface | Status | Score` with bold and inline-code cells, `kotlin` fenced code with language label, line-number gutter, syntax colours and symbol-only Copy code, horizontal rule, collapsed Work details header `Completed in 3 seconds` (neutral Subtle), model/thinking chips. Assistant prose is Body `#202124`; links are Accent `#1967D2`. |
| `screenshots/md-open-dark.png` | Same chat, Dark: page `#000000`, assistant prose `#E8EAED`, link `#8AB4F8`, inline-code chip `#1E1F22`, Work details header `#BDC1C6`, code block `#1A1A1D` with the token colours. |
| `screenshots/md-group-expanded.png` | Work details group expanded: `Thought Process` and `Tool · bash` member rows collapsed with one-line briefs and row status; the assistant answer stays outside the group. |

## Screenshots: delivery ticks

| File | Shows |
| --- | --- |
| `screenshots/tick-dsh-sent-only.png` | DSH cloud capture after sending, before any output: a single Subtle grey check inside the user bubble (Sent), `Working` in the top bar, the composer's Stop symbol in place of Send, and no Read tick yet. |
| `screenshots/tick-dsh-read.png` | DSH cloud capture after output began: the double green Success check (Read) inside the bubble and a live Work details header. |
| `screenshots/tick-dsh-reopen-read.png` | DSH chat reopened: the Read tick is still shown on the user bubble (no downgrade). |
| `screenshots/tick-dsh-failed.png` | DSH error-before-output run: the red Error exclamation (`Delivery failed`) tick on the bubble and the `Run failed: Provider failed.` card; no Read tick and no Work details group. |
| `screenshots/tick-pi-sent-only.png` | Pi local-exact capture during the 2.5 s prefill: a single Subtle grey check (Sent), no Read tick yet. |
| `screenshots/tick-pi-read.png` | Pi capture after prefill/output: the double green Success check (Read) and the Work details header `Completed in 3 seconds`. |

## Screenshots: Work details headers

| File | Shows |
| --- | --- |
| `screenshots/wd-live-analyzing.png` | Live header `Analyzing the request` in Accent, with the Read tick on the user bubble. |
| `screenshots/wd-live-running-commands.png` | Live header `Running commands`, a running `Tool · bash` row with its one-line brief and `Running` status, the collapsed `Thought Process` row, and the composer Stop symbol. |
| `screenshots/wd-live-reading-files.png` | Live header `Reading files` while the run continues. |
| `screenshots/wd-hold-reading-files.png` | Held run header `Reading files` immediately before the Stop response was tapped. |
| `screenshots/wd-hold-stopped.png` | After Stop response: the group header `Stopped` collapsed (neutral Subtle, no duration, no separate status label), the Read tick on the bubble, and no tick on the seeded history prompt. |
| `screenshots/wd-failed.png` | Two failed runs after output: each turn shows a collapsed neutral `Failed` header with no duration and the `Run failed: Provider failed.` card; the bubbles keep their Read ticks. |
| `screenshots/wd-history-reopen.png` | Reopened chat: the history header `Completed in 17 seconds` restored from the host's durable turn timing, collapsed; the Read tick persists on the bubble. |
| `screenshots/wd-pi-completed.png` | Pi run completed: `Completed in 3 seconds` from the live host run timing. |
| `screenshots/pi-history-reopen.png` | Reopened Pi chat: the Read tick persisted, the live run header `Completed in 3 seconds`, and the stub's reloaded history `Completed in 1 second` (the stub writes all turn entries with one timestamp, so this is its 1-second floor). |
| `screenshots/qa-pi-connected.png` | QA Pi chat list connected to the fixture host (endpoint line painted out), showing the fixture chat `Pi ticks QA` and the New chat action. |

## Screenshots: dynamic per-model thinking levels

| File | Shows |
| --- | --- |
| `screenshots/thinking-flash-sheet.png` | DSH DeepSeek Flash thinking sheet: exactly Off, Low, High, Max. |
| `screenshots/thinking-model-sheet.png` | DSH model sheet from the verification fixture catalog: DeepSeek Flash, DeepSeek Pro, DeepSeek Chat, Unseen One, Silent Model. |
| `screenshots/thinking-unseen-sheet.png` | Synthetic unseen model Unseen One thinking sheet: Turbo, Zen, Quantum (novel labels and order kept verbatim). |
| `screenshots/thinking-v2-model-sheet.png` | Model sheet after a live catalog replacement: the new model Nova Niner appears without reconnecting. |
| `screenshots/thinking-nova-sheet.png` | Nova Niner thinking sheet: Spark, Orbit. |

The live real DSH host's DeepSeek-V4.1-Flash thinking sheet listed exactly
Off, Low, High, Max too (captured read-only, not published). DeepSeek Pro
listed only Low/High, DeepSeek Chat and Silent Model hid the Thinking chip,
Max became High after the v2 catalog removed it, and the restored catalog
brought back Off/Low/High/Max and removed Nova Niner; see
[testing.md](../testing.md) section 5.1.

## Screenshots: permission regression, settings and version

| File | Shows |
| --- | --- |
| `screenshots/perm-revoked.png` | Nearby permission revoked: the permanent-denied banner "Nearby devices permission is off. Turn it on in Android settings to find hosts automatically." with `Open settings`; `Scan pairing code`, `Enter address and PIN` and `Find hosts on Wi-Fi` remain available. Saved connection labels and endpoints are painted out (the fixture `AgentLAN QA DSH` name remains). |
| `screenshots/perm-granted.png` | After granting: the banner is gone, discovery runs, and `Found on this network` lists the two discovered hosts with `Use` actions (host labels and endpoints are painted out). |
| `screenshots/settings-top.png` | Settings top: Appearance (System/Light/Dark), the Chat display defaults `Work details = Detailed` and `When to Collapse Work Details = On completion`, Notifications off, Nearby devices allowed. |
| `screenshots/appinfo-version.png` | System App info for `dev.agentlan.mobile` at **Version 1.2**, with the permissions row `Nearby devices` and Notifications Off. Captured on the same ASUS phone after the verification run. |
| `screenshots/launcher-icon.png` | Retained v1.0 icon check: default launcher icon (app-drawer cell, 160 px circle, cropped), monochrome lazy-robot glyph `#57c896` on the dark surface `#0b1a14`. |
| `screenshots/appinfo-icon.png` | Retained v1.0 icon check: the same icon in the system App-info header (126 px circle, cropped). |
| `screenshots/themed-icon.png` | Retained v1.0 icon check: Android 13+ themed icons enabled, the white-alpha monochrome layer tinted `#d8e2ff` on the launcher's themed circle `#474747`. |

## Measured values

The public screenshots were measured pixel by pixel with Pillow; contrast
ratios use the WCAG 2.x formula and are recorded for the v1.1 token set in
[the interaction specification](../v1.1-interaction-spec.md) section 2 and the
v1.2 mappings in [theme.md](../theme.md) section 7.

| Item | Expected | Measured |
| --- | --- | --- |
| Assistant prose, Light (`md-open.png`) | Body `#202124` | `#202124` — 5,431 px in the assistant paragraph region `[33,636][1047,746]` (4.9% of the region); 34,566 px in the whole image. |
| Assistant prose, Dark (`md-open-dark.png`) | Body `#E8EAED` | `#E8EAED` — 5,431 px in the same region (4.9%); 34,561 px in the whole image. |
| Old assistant green inside the assistant paragraph | 0 px (`#188038` light, `#81C995` dark) | **0 px** in the paragraph region for both. The only `#188038` in `md-open.png` is the `Connected` label (771 px); the dark `#81C995` count is also the `Connected` label (771 px). |
| Link text (`docs links`) | Accent `#1967D2` / `#8AB4F8` | `#1967D2` 1,159 px light; `#8AB4F8` 1,159 px dark in the paragraph region (5.37:1 / 9.96:1 on the page). |
| Inline-code chip background | `surfaceVariant` `#F1F3F4` / `#1E1F22` | `#F1F3F4` 12,189 px light; `#1E1F22` 12,189 px dark in the paragraph region. |
| Page background | `#FFFFFF` light / `#000000` dark | `#FFFFFF` 1,942,072 px in `md-open.png`; `#000000` 1,705,617 px in `md-open-dark.png`; `#FFFFFF` 2,323,662 px in `settings-top.png`. |
| Work details completed header text (`Completed in 3 seconds`, y 380–520) | Subtle `#3C4043` / `#BDC1C6` | `#3C4043` 2,371 px light; `#BDC1C6` 2,371 px dark; 10.47:1 / 11.61:1 on the page. |
| Read tick glyph on the user bubble | Success `#188038` | `#188038` 345 px in `tick-pi-read.png` and `tick-dsh-reopen-read.png` (bbox 50 x 26 px) on the `#E8EAED` bubble; 4.16:1 light non-text contrast (3:1 target). The DSH Read capture has the same glyph; its other green pixels are the `Connected` label and a checked task box. |
| Sent tick glyph on the user bubble | Subtle `#3C4043` | A single Subtle check inside the bubble in `tick-dsh-sent-only.png` and `tick-pi-sent-only.png`; 8.68:1 light on the bubble. |
| Failed delivery tick glyph | Error `#C5221F` | `#C5221F` 88 px in `tick-dsh-failed.png` (the exclamation, bbox 5 x 21 px); 4.81:1 light on the bubble. |
| User bubble | `#E8EAED` light / `#2A2B2E` dark with Body text | `#E8EAED` bubble 29,701 px in `tick-dsh-read.png`; Body on the bubble 13.36:1 light / 11.75:1 dark (token matrix). |
| Accent running header | `#1967D2` / `#8AB4F8` | `Running commands` and the other live headers render in Accent; the completed/stopped/failed headers render in Subtle. |
| Old v1.0 mint/green palette in app screens | 0 px | **0 px** of `#C8E3CE`, `#0B5D3B`, `#234F3B`, `#B7D4C1`, `#0B100D`, `#141C17`, `#DCF2E2`, `#0E1F14`, `#00210F`, `#57C896` in all 27 v1.2 app screenshots (the launcher icon and the three retained icon screenshots keep the documented icon colours). |
| System App info | Version 1.2, package `dev.agentlan.mobile` | `Version 1.2` / `dev.agentlan.mobile`; permissions row `Nearby devices`; Notifications Off. |
| Default launcher icon (v1.0 check, icon unchanged) | Mint glyph on dark surface | Exact `#0b1a14` surface (12,403 px) and `#57c896` glyph (4,462 px + antialiasing); legible, no clipping in the circle mask. |
| App-info icon (v1.0 check) | Same glyph and colours | Exact `#0b1a14` (7,327 px) and `#57c896` (1,822 px); same glyph. |
| Android 13+ themed icon (v1.0 check) | White-alpha monochrome layer tinted by launcher | AgentLAN rendered as the monochrome glyph tinted `#d8e2ff` on `#474747`; mask IoU 0.99 against the normal icon glyph; restored to `#0b1a14` + `#57c896` when themed icons are turned off. |
| Icon provenance in the installed APK (v1.2 check) | All layers match `assets/icon/generation.json` | 15/15 launcher PNG layers match (dark-surface foreground/background and the shared monochrome layer); `assets/icon` holds the 42 PNGs listed in `generation.json`; the adaptive icon XML still carries `background`, `foreground` and `<monochrome>` layers; the icon assets were untouched in v1.1 and v1.2. |

Contrast values are the recorded ratios from the token tables and the v1.2
mapping table in [theme.md](../theme.md) section 7. `ThemeTest` (14 tests)
checks the Material 3 roles, extra tokens, contrast pairs, the v1.2
assistant-prose Body roles and the delivery-tick non-text contrast on the user
bubble; the instrumented `ThemeContentColorTest` (2 tests) checks inherited
Body content colour in both modes. The two documented token exceptions stay as
recorded in the specification: light Muted `#80868B` is 3.68:1 on white and is
used only for code line numbers/comments, and the light `outline` role is a
non-text boundary. The system keyboard, status bar and any heads-up shown in
some screenshots are Android UI, not AgentLAN colours.

## Verified behaviour in this set

- **No refused connections:** the saved real `pc-4080` connected to the live
  DSH helper at 3083 and the real `Pi on pc-4080` connected to the live
  AgentLAN Pi host at 7691 (both `/agentlan/v1/info` answered 200 before and
  after); real DSH and Pi sessions listed and real chats opened read-only with
  no Offline card or "host refused" message. The real Pi reloaded history
  showed `Completed in 41 seconds`; a real DSH turn group showed `Stopped`
  (neutral, no duration); the live DeepSeek-V4.1-Flash thinking sheet listed
  exactly Off/Low/High/Max. The verification run did not restart, stop or
  reload any live host and changed no model/thinking selection on a live
  session.
- **Ticks:** DSH cloud capture: `content-desc="Sent"` at +2.28 s before any
  output, Read only after the first output, Read persists on reopen, failed
  error-before-output gives `Delivery failed` with no Read and no group,
  history prompts without delivery state show no tick. Pi capture:
  `content-desc="Sent"` only at +2.23 s during the 2.5 s prefill, Read after
  prefill/first output, `Completed in 3 seconds`; the stub's reloaded history
  falls back to its 1-second floor and real Pi history is exact.
- **Markdown:** headings, bold/italic, inline code, links, nested and task
  lists, blockquote, GFM table, fenced code with gutter and Copy code, and a
  horizontal rule all rendered on the phone. Links were rendered as underlined
  Accent text but not tapped to open a browser.
- **Work details:** live titles `Analyzing the request` → `Running commands` →
  `Reading files` → `Completed in 17 seconds` against a host run of
  17,735 ms; the same `Completed in 17 seconds` header restored after reopening
  the chat; `Stopped` after Stop response and `Failed` after an error run, both
  neutral and without duration; no separate group status label; expand/collapse
  and action gating; Settings Verbose made the group always expanded and not
  clickable, Detailed collapsed it again.
- **Thinking:** the sheets listed only the selected model's current levels at
  every step; Unseen One (Turbo/Zen/Quantum) and Nova Niner (Spark/Orbit)
  showed arbitrary unseen labels and order; the live catalog replacement
  refreshed the chip Max→High and added Nova Niner without a reconnect; the
  restored catalog reverted both; Pi's stub model showed Off/Low/High and
  Stub Fast hid the chip.
- **Regressions:** revoked nearby permission showed the permanent-denied
  banner with `Open settings` while manual connect and QR stayed available;
  granting the permission removed the banner and started discovery, which
  found the real mDNS-advertised Pi host; Settings defaults, sections and
  persistence, the alert service, Settings `Stop AgentLAN`, HOME persistence,
  reopen recovery and the notification `Stop AgentLAN` action in `dumpsys`
  were verified (the shade action itself was not re-tapped on v1.2; it was
  verified on v1.1 and is unchanged); the icon layers are unchanged; Light and
  Dark switching and the exact v1.2 colours matched.
- **Stability:** no `FATAL EXCEPTION`, ANR or app crash in the crash buffer or
  logcat across the run; cold-start median 480 ms, warm median 46 ms; heavy
  real-DSH scroll jank median 3.44% (warmed 3.35%), comparable to v1.1 within
  device noise. Full device record and limitations:
  [testing.md](../testing.md) section 5.1.

## Sanitisation

- The 27 app captures come from the sanitised verification set. The
  automatic capture sanitiser paints private values with the solid `#202124` privacy colour; in
  `perm-granted.png`, `perm-revoked.png` and `qa-pi-connected.png` those
  rectangles were repainted with the surrounding background colour
  (`#F8F9FA` card or `#FFFFFF` page) in release preparation, so values are
  painted out with no dark blocks, as in the v1.1 set.
- Painted out: private LAN addresses, ports and host labels of the real saved
  and discovered hosts in the permission and connection captures. The fixture
  connection names `AgentLAN QA DSH` and `AgentLAN QA Pi` remain; the fixture
  endpoint lines are painted out.
- Chat content is fixture data (`tickcheck`, `pitick2`, `[fail]`, `[error]`,
  `Markdown showcase`, `Work details QA`, `Hold and stop QA`, `Error run QA`,
  `Seed prompt for ticks`, `Echo: QA`, and similar). No PIN, cookie, token,
  serial, real transcript, account or local machine name appears. Test PINs
  are never shown.
- Raw captures, the verification harness, device logs, UI dumps with LAN
  endpoints and the private live-host captures remain outside the public
  repository under the gitignored `.local/` directory.
- The launcher-icon screenshots are cropped to the AgentLAN icon or its
  App-info header; the full app drawer, which shows unrelated third-party
  apps, is not published. The App info capture contains only AgentLAN's own
  system screen.

## History

v1.0 verification screenshots (the green `#c8e3ce` light theme, the mint dark
theme, the approval sheet and the five-screen theme set) and the v1.1 set
(palette, work details, permission, shutdown and thinking screens) were
published in their releases and remain in the repository history. The v1.2 set
replaces them for the current release: 27 sanitised v1.2 app captures + the
new v1.2 App info version capture + the 3 retained v1.0 icon checks (31 PNGs).
No screenshot from the v1.0 or v1.1 theme set is presented as a v1.2 screen.
