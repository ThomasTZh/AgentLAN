# Verification screenshots

Part of [AgentLAN](../../README.md) · [Documentation](../README.md) · [Testing](../testing.md)

This directory holds the sanitised device screenshots from the v1.5.1 verification runs on the ASUS Android 15 testing phone: DSH and Pi `/` skills/commands autocomplete, per-line code-block numbering, the empty composer with no placeholder and its Expand/Collapse long-input layout at Large text and in a short window, work details kept across chat re-entry, and Working-state, scroll/`Jump to latest` and Settings-permission regression captures. They are the public copy of the evidence; raw captures, live-host captures, device logs and analysis dumps are not published. The three monochrome icon screenshots (`launcher-icon.png`, `appinfo-icon.png`, `themed-icon.png`) are retained from the v1.0 icon verification: the icon is unchanged in v1.1-v1.5.1.

## What was verified

| Item | Value |
| --- | --- |
| Build under test | Final v1.5.1 debug APK (`versionName` 1.5.1, `versionCode` 8, targetSdk 37, minSdk 29), 41,725,157 bytes, SHA-256 `11d82a254e3d7f6449abebed76b162d3ab507eb0eefceb452940cadee740547a`; the installed `base.apk` read back identical. Device-verified instrumented test APK 3,220,900 bytes (SHA-256 `cd5a198a5579bd15db5054c835eb0521321461956558e3fa0c85a739cb64de5d`); the clean-tree rebuild after the release-hygiene genericisation of one fixture path is 3,220,896 bytes, SHA-256 `94d59ffd20c5f9a87b431df76e97875b616e58640ec2f105ff8fbc731171cc77` (no product or assertion change), recorded in [testing.md](../testing.md) section 5.10. |
| Capture builds | Final v1.5.1 build (`11d82a25...0547a`): `autocomplete-dsh-skills.png`, `autocomplete-dsh-inserted.png`, `autocomplete-pi-commands.png`, `autocomplete-pi-inserted.png`, `composer-empty.png`, `composer-expanded-large.png`, `composer-short-window.png`, `reentry-reopened.png`, `settings-permissions.png`. Preceding QA build (`45d5cc2e...6789a`, same product code except the short-window expansion floor and its test): `autocomplete-dsh-filter.png`, `autocomplete-dsh-no-match.png`, `autocomplete-pi-filter.png`, `reentry-live-open.png`, `reentry-settled.png`, `reentry-durable-expanded.png`, `scroll-jump-latest.png`, `settings-notifications.png`. The checks shown on those captures were repeated on the final build. |
| Device | ASUS `ASUS_AI2302`, Android 15 (API 35), 1080 x 2400 at 440 dpi; serial not recorded. Limitation: the daily Android 17 phone was unavailable to QA; the v1.5 Android 17 local-network prompt, grant, denial/Settings recovery and connection were verified by the user on that phone and are unchanged in v1.5.1. The device-verified artifact is the debug build (the release APK passed signature, `zipalign`, badging, launcher-layer and checksum checks but was not installed on a phone). |
| Screen data | Fixture hosts `AgentLAN QA DSH` (port 3999) and `AgentLAN QA Pi` (port 7692) with synthetic chats `Code line numbers`, `QA reentry work details`, `QA Pi autocomplete session` and `Release checklist`; no real harness, model, PIN, transcript or account. Live DSH/Pi chats were opened read-only and their captures are not published. |
| Suites on the final source | 751 JVM tests in 64 classes, lint 28 issues (0 errors, 26 warnings, 2 hints), `OK (274 tests)` from 29 instrumented classes, 383 Node tests, 0 failures. The signed release candidate is built separately from the clean tree. |

## Screenshots

**Skills and commands autocomplete**

| File | Shows |
| --- | --- |
| `screenshots/autocomplete-dsh-skills.png` | Dark-mode chat `Code line numbers` (Small text) with `/` in the composer: the candidate menu above the input lists `code-review` (`Review the changes since a fixed point.`) and `brainstorm` (`Expand and refine ideas.`) in host order, with the numbered code block (`val line08`-`val line12`) behind it and Add/Send visible. |
| `screenshots/autocomplete-dsh-filter.png` | `/co` filtered by the host: the menu shows only `code-review` with its description. |
| `screenshots/autocomplete-dsh-inserted.png` | After tapping `code-review`: the composer reads `/code-review ` (trailing space, caret after it), the menu is closed and the numbered 12-line block is visible above. |
| `screenshots/autocomplete-dsh-no-match.png` | `/zzz`: the menu shows `No matching skills or commands`; no candidates and no error. |
| `screenshots/autocomplete-pi-commands.png` | Pi chat `QA Pi autocomplete session` with `/`: the menu lists `fix-tests` (`[p] Fix failing tests`), `deploy` (`[u] Deploy the app`) and `skill:pdf-tools` (`[u] Extract text from PDFs`) in host order. |
| `screenshots/autocomplete-pi-filter.png` | `/pdf` filters the Pi menu to `skill:pdf-tools` with its description. |
| `screenshots/autocomplete-pi-inserted.png` | After tapping the Pi skill: the composer reads `/skill:pdf-tools ` and the menu is closed. |

**Code-block line numbers and the composer**

| File | Shows |
| --- | --- |
| `screenshots/composer-empty.png` | The `Code line numbers` chat at Small text: the empty composer has no `Message` placeholder; wrapped continuation rows carry no number; the blank logical line is numbered (`1`, `2`, `3` with a full row for `2`); the 12-line `kotlin` block shows aligned `1`-`12` numbers with per-line syntax colours and `Copy code`. |
| `screenshots/composer-expanded-large.png` | Large text with Gboard open and an 8-line draft: `Collapse` above the expanded composer, the input grown from 448 px to 664 px (1.48x), Add and Send visible, the transcript and chips still in the window. |
| `screenshots/composer-short-window.png` | The same draft in a short `1080x1150` window (418 dp tall, Large text, keyboard hidden) while expanded: `Collapse` is shown and the input stays at the compact 448 px height (no shrink); Add and Send stay inside the window. |

The wrapped four-line shell screenshot case (4 logical lines over 8 visual rows) was measured on the device, but its capture contains a local path in the fixture and is not published; see "Measured values".

**Work details on chat re-entry**

| File | Shows |
| --- | --- |
| `screenshots/reentry-live-open.png` | `QA reentry work details` while a step streams: the live `Analyzing the request` Work details group with the `Think · Considering the re-entry devQA:` row and the streaming answer, `Working` in the top bar and Stop in the composer. |
| `screenshots/reentry-reopened.png` | After leaving the chat and streaming more while away, re-entering shows the carried `Think · Considering the re-entry retest: and more ...` row and the streaming answer immediately, still `Working`, with the fixed line state and the answer's `Streaming...` time. |
| `screenshots/reentry-settled.png` | After the turn settles: `Completed in 1 second` for both turns, the full answers, `Working` cleared and Send back in the composer. |
| `screenshots/reentry-durable-expanded.png` | A durable reopen with the settled group expanded: `Think` shows the complete text `Considering the re-entry devQA: and more work for whileAway and more work for liveGrow settled reasoning.` |

**Kept v1.5 regressions**

| File | Shows |
| --- | --- |
| `screenshots/scroll-jump-latest.png` | Scrolled-up `Release checklist` chat with the icon-only `Jump to latest` pill and the bare previous/next user-message arrows; user bubbles stay green with ticks and real timestamps. |
| `screenshots/settings-notifications.png` | Settings: `Notifications are allowed.`, `Local network` says `No local-network permission is needed on this Android version.` (API 35) and `Nearby devices permission is allowed.` |
| `screenshots/settings-permissions.png` | Settings after the retest: the same permission rows persisted through the APK update, with Accent `#8AB4F8` headings and the `AgentLAN QA DSH` alert row. |

**Retained icon checks**

| File | Shows |
| --- | --- |
| `screenshots/launcher-icon.png` | v1.0 default launcher icon (app drawer cell, cropped): monochrome lazy-robot glyph `#57c896` on `#0b1a14`. |
| `screenshots/appinfo-icon.png` | v1.0 icon in the system App-info header (cropped). |
| `screenshots/themed-icon.png` | v1.0 Android 13+ themed icon: white-alpha monochrome layer tinted `#d8e2ff` on the launcher's `#474747` circle. |

## Measured values

Geometry was measured from the device UI dumps and screenshots; colour values were sampled with Pillow. Contrast ratios use the WCAG 2.x formula and are the recorded token values in [theme.md](../theme.md) sections 2 and 7-11.

| Item | Expected | Measured |
| --- | --- | --- |
| DSH autocomplete menu | host order, name + description, selected row highlight | `/` showed 2 candidates at Small (`code-review`, `brainstorm`); `/co` showed 1; `/zzz` showed `No matching skills or commands`; tapping inserted `/code-review ` and closed the menu. Menu background `#1E1F22`, selected row `#1C1F27`, candidate name `#E8EAED`, description/status `#BDC1C6`, page `#000000`. |
| Pi autocomplete menu | `get_commands` rows with `[p]`/`[u]` tags, `/skill:<name> ` for skills | `/` showed 3 candidates (`fix-tests [p]`, `deploy [u]`, `skill:pdf-tools [u]`); `/pdf` showed 1; tapping inserted `/skill:pdf-tools `. Same dark-mode tokens. |
| Code-block line numbers | one number per logical line on its first visual row; blank lines full rows; double digits aligned | Wrapped 4-line shell case: numbers at `907`, `995`, `1083`, `1171` px, each equal to its logical line's top across 8 visual rows; continuation rows carry no number; blank logical line row `1552..1596`; 12-line block `1`-`12` aligned. `Copy code` copies the raw block without numbers. |
| Empty composer | no placeholder | Empty `EditText` in write mode: no `Message` placeholder node; edit mode still shows `Editing message`. |
| Expanded composer at Large + Gboard | grows to use available height, Send/Add visible | Collapsed EditText `[171,975][909,1423]` (448 px = 163 dp) -> expanded `[171,759][909,1423]` (664 px, 1.48x); `Collapse` shown; Add `[73,1059][137,1123]`, Send `[943,1059][1007,1123]`; Collapse returned to 448 px. Composer card `#1A1D24`, Collapse `#8AB4F8`. |
| Short-window expansion floor | expanded never shorter than compact | `wm size 1080x1150` (418 dp, Large, keyboard hidden, 8-line draft): collapsed `[171,608][909,1056]` (448 px) -> expanded `[171,608][909,1056]` (448 px) - no shrink (the superseded build shrank to 253 px); `Collapse` shown; Add `[73,800][137,864]` and Send `[943,800][1007,864]` inside the window; Collapse returned to compact; `wm size reset` restored 1080 x 2400. |
| Re-entry work details | in-flight rows present immediately on reopen and updated by later chunks | Re-entered mid-stream: carried `Think` row `Considering the re-entry retest: and more work for away` and streaming answer `... plus more answer away` shown immediately; settled `Completed in 1 second`; durable reopen/expand showed `... settled reasoning.`; `Working` live and cleared within 2.6 s after `turn/end`. |
| Kept v1.5 regressions | Working/notifications/scroll/permissions | Approval, question and run-finished notifications posted; viewing `Fix login bug` dismissed only its notifications while `Release checklist` stayed; both resolved; no AgentLAN alerts left; `Jump to latest` and arrows worked; permission rows persisted through the update. |
| Icon checks (v1.0) and v1.5.1 provenance | mint glyph on dark surface; themed layer tinted by launcher; all layers match `assets/icon/generation.json` | Default icon `#0b1a14` 12,403 px / `#57c896` 4,462 px unclipped; App-info 7,327 / 1,822 px; themed `#d8e2ff` on `#474747`, mask IoU 0.99. The v1.5.1 release candidate's 15/15 launcher layers match the monochrome/dark assets; `assets/icon` has the 42 PNGs listed; assets untouched in v1.1-v1.5.1. |

`ThemeTest` (16), `ChatStateTest` (21) and `ThemeContentColorTest` (2) cover the unchanged tokens; v1.5.1 adds no colour tokens. Documented exceptions: light Muted `#80868B` (3.68:1 on white, code line numbers/comments only) and light `outline` (non-text boundary). System keyboard/status/navigation bars are Android UI.

## Verified behaviour

- **Autocomplete:** DSH and Pi catalogs, host-order ranking, query filtering, tap insertion with trailing space and caret, menu closing, no-match, capability-off/offline gating and keyboard selection are covered by the device checks above plus `AutocompleteUiTest` (11), `ComposerAutocompleteTest` (6), `ChatControllerTest` (71), `HostCommandsTest` (14), `ProtocolTest` (26) and the shared/DSH/Pi/conformance Node suites. The isolated current-code fixture hosts also passed the protocol limits: whitespace yields no candidates, 257 characters returns `bad-request`, unknown session returns `not-found`, and `hello` advertises `autocomplete` among 23 keys.
- **Code-block numbering:** the wrapped case, continuation rows, blank logical line, 12-line alignment, per-line syntax colours, diff/plain blocks and raw `Copy code` are covered by the device check, `MarkdownViewTest` (9) and `CodeHighlighterTest` (15). Long lines still soft-wrap inside their own row.
- **Composer:** no placeholder in write/edit mode; the five-row threshold; Expand/Collapse; Large + Gboard growth; focus/typing retention; the short-window floor; and the reset at five rows or fewer are covered by the device checks, `ComposerUiTest` (6) and `ComposerHeightCapTest` (2).
- **Re-entry:** live streaming rows, leave-and-stream-more, reopen, settle, durable expand and `Working` settlement are covered by the device checks and the 7 new re-entry tests (6 DSH, 1 Pi) in the host suites; Pi's `sessions.open` already returned its live transcript and is unchanged.
- **Kept behaviour and state:** v1.5 regressions (Working state, notifications, `Jump to latest`, scroll, permission rows and the saved connection through the APK update) passed; the QA fixture hosts were stopped and their ports closed; the device was left with heads-up notifications restored to one, text size Small and the QA DSH connection selected.

## Sanitisation

- The 17 v1.5.1 app captures come from the public-safe QA set: synthetic fixture chats (`Code line numbers`, `QA reentry work details`, `QA Pi autocomplete session`, `Release checklist`), fixture host labels `AgentLAN QA DSH` and `AgentLAN QA Pi`, and Settings/chat chrome. No PIN, cookie, token, serial, real transcript, account, local machine name, LAN address or live host label appears.
- Not published: the QA connect capture (shows the saved LAN endpoint and a real host label), the download-confirm capture (shows a local host path) and the wrapped-code screenshot capture (its fixture contains a local path); their results are recorded above and in [testing.md](../testing.md) section 5.10. Raw captures, the harness, device logs, UI dumps and live-host captures stay in the gitignored `.local/` directory.
- No Android heads-up banner is present; status, keyboard and navigation bars are Android UI. Icon screenshots are cropped to the AgentLAN icon or App-info header; the full app drawer is not published.

## History

The v1.0-v1.5 screenshot sets were published in their releases and remain in repository history; the v1.5 set covered the Android 17/Android 10-16 gating, green bubble and ticks, arrows, download states and typed question sheets (20 PNGs). The v1.5.1 set replaces the v1.5 app captures: 17 sanitised app captures plus 3 retained v1.0 icon checks (20 PNGs). No v1.0-v1.5 screenshot is presented as a v1.5.1 screen.
