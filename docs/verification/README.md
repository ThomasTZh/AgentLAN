# Verification screenshots

This directory holds the sanitised device screenshots from the v1.0
verification runs that checked the corrected dark and light theme and the
monochrome lazy-robot launcher icon. They are the public copy of the evidence;
raw captures, device logs and analysis dumps are not published.

## What was verified

- Build under test: the v1.0 debug APK from this source (`versionName` 1.0,
  `versionCode` 2). The theme check ran on the build that includes the
  `LocalContentColor` fix; the icon check ran on the later build that carries
  the monochrome icon. Theme colours and other behaviour are unchanged between
  the two checks.
- Device: an ASUS Android 15 (API 35) phone, 1080 x 2400 at 440 dpi, ASUS
  launcher 11.5.0.67_260710. The device serial is not recorded.
- Screen data for the app screens: a deterministic fake DSH host with a test
  PIN and fixture chats (for example "Release checklist", "Welcome" and "Run
  command"). No real harness, model, PIN, transcript or account is shown. The
  temporary connection was removed and the settings restored after the run.
- Suites on the same source: 343 JVM tests in 32 classes (0 failures), lint 0
  errors (26 warnings, 2 hints), and `OK (81 tests)` from 8 instrumented
  classes on the phone, including `ThemeContentColorTest`.

## Screenshots

| File | Shows |
| --- | --- |
| `screenshots/chat-list-light.png` | Chat list, Light: `#c8e3ce` page, `#0e1f14` text and icons, `#f2f9f3` cards. |
| `screenshots/chat-list-dark.png` | Chat list, Dark: `#000000` page, `#c8e3ce` title and icons, `#0b100d` cards, `#234f3b` New chat button. |
| `screenshots/chat-light.png` | Chat and composer, Light: Markdown heading, list, code block, inline code, thinking and tool cards. |
| `screenshots/chat-dark.png` | Chat and composer, Dark: `#c8e3ce` inherited text on `#000000`, `#c8e3ce` on `#141c17` code, `#dcf2e2` user bubble on `#234f3b`. |
| `screenshots/chat-dark-top.png` | Chat header, Dark: back arrow and title inherit `#c8e3ce` instead of Material's baseline `#1d1b20`. |
| `screenshots/approval-light.png` | Approval bottom sheet, Light: `#f2f9f3` sheet, `#0e1f14` text, `#0b5d3b` Allow button. |
| `screenshots/approval-dark.png` | Approval bottom sheet, Dark: `#0b100d` sheet, `#c8e3ce` text, `#c8e3ce` Allow button with `#00210f` label. |
| `screenshots/settings-light.png` | Settings, Light: theme radios, notification and alert sections. Private LAN addresses in the alert rows are painted out. |
| `screenshots/settings-dark.png` | Settings, Dark: `#000000` page, `#c8e3ce` title, radio labels and status lines. Private LAN addresses are painted out. |
| `screenshots/settings-dark-lower.png` | Settings lower section, Dark: alert rows and switches. Private LAN addresses are painted out. |
| `screenshots/launcher-icon.png` | Default launcher icon (app-drawer cell, 160 px circle, cropped): monochrome lazy-robot glyph `#57c896` on the dark surface `#0b1a14`. |
| `screenshots/appinfo-icon.png` | The same icon in the system App-info header (126 px circle, cropped). |
| `screenshots/themed-icon.png` | The icon with Android 13+ themed icons enabled: the white-alpha monochrome layer tinted `#d8e2ff` on the launcher's themed circle `#474747`. |
| `screenshots/appinfo-version.png` | System App info showing the installed app at **Version 1.0** (`dev.agentlan.mobile`). |

## Measured values

The full screenshots were measured pixel by pixel; the contrast ratios use the
WCAG 2.x formula.

| Item | Expected | Measured |
| --- | --- | --- |
| Page background, Dark | `#000000` | `#000000` on chat list, chat, settings, connect and approval screens. |
| Page background, Light | `#c8e3ce` | `#c8e3ce` on chat list, chat, settings and connect screens. |
| Inherited text and icons, Dark (chat title and back arrow, Markdown heading/paragraph/list item, system notice, settings title/back/radio labels/status/alerts summary, chat-list refresh icon, connect header and gear) | `#c8e3ce` on `#000000` | `#c8e3ce` on `#000000` = 15.33:1 (AAA). |
| Inherited text and icons, Light | `#0e1f14` on `#c8e3ce` | `#0e1f14` on `#c8e3ce` = 12.52:1 (AAA). |
| Inline code, Dark | `#c8e3ce` on `#141c17` | `#c8e3ce` on `#141c17` = 12.69:1. |
| Inline code, Light | `#0e1f14` on `#dcede0` | `#0e1f14` on `#dcede0` = 14.07:1. |
| Secondary text, Dark | `#b7d4c1` | `#b7d4c1` on `#000000` = 13.20:1. |
| User bubble, Dark | `#dcf2e2` on `#234f3b` | `#dcf2e2` on `#234f3b` = 7.92:1. |
| Approval sheet, Dark | `#c8e3ce` on `#0b100d` | `#c8e3ce` on `#0b100d` = 14.02:1; Allow label `#00210f` on `#c8e3ce` = 12.52:1. |
| Baseline `#1d1b20` pixels | 0 | 0 in every light and dark screenshot. |
| Default launcher icon (app drawer) | Mint glyph on dark surface | Exact `#0b1a14` surface (12,403 px) and `#57c896` glyph (4,462 px + antialiasing); legible, no clipping in the circle mask. |
| App-info icon | Same glyph and colours | Exact `#0b1a14` (7,327 px) and `#57c896` (1,822 px); same glyph. |
| System colour scheme Light | Icon does not switch (not supported) | Icon stayed `#0b1a14` + `#57c896` (same counts) while the drawer background changed to `#f1f1f1`; system restored to Dark. |
| Android 13+ themed icon | White-alpha monochrome layer tinted by launcher | AgentLAN rendered as the monochrome glyph tinted `#d8e2ff` on `#474747`; mask IoU 0.99 against the normal icon glyph (same bounding box) and 0.919 against the glyph asset at normalised bounding box. Restored themed icons off: back to `#0b1a14` + `#57c896`. |
| Icon provenance in the installed APK | All layers match `assets/icon/generation.json` | 15/15 launcher PNG layers match (dark-surface foreground/background and the shared monochrome layer); `assets/icon` holds the 42 PNGs listed in `generation.json`; no artwork outside the monochrome glyph. |

The launcher checks compared the launcher PNG layers inside the installed APK
with `assets/icon/generation.json`; the adaptive icon XML is the app icon. The
token definitions and expected ratios are in [docs/theme.md](../theme.md); the
icon provenance is in [assets/icon/README.md](../../assets/icon/README.md) and
[assets/icon/generation-record.md](../../assets/icon/generation-record.md).

## Icon variants and themed icons

- **Default (shipped):** the dark-surface variant, mint `#57c896` glyph on
  `#0b1a14`, wired through `app/src/main/res/drawable-v26/ic_launcher_agentlan.xml`
  with the density PNGs in `app/src/main/res/drawable-*/`.
- **Alternative (not wired):** the light-surface variant, dark-green `#082a1c`
  glyph on `#e8eee9`, is included under `assets/icon/monochrome/light/`. The app
  has no night-qualified icon resources and the device check confirms the
  launcher does not switch app icons when the system colour scheme changes, so
  the light variant is kept as an alternative asset rather than wired.
- **Android 13+ themed icons:** the `<monochrome>` adaptive-icon layer is a
  white alpha glyph; the launcher tints it with the system theme colour. This
  was verified on the ASUS launcher as shown above.
- Readability: the icon reads clearly at the 160 px drawer and 126 px App-info
  sizes, and the asset size sheet remains recognisable down to 48 px
  (`assets/icon/previews/monochrome-sizes.png`).

## History

The first theme check found one defect: text and icons that inherit their
colour rendered in Material's baseline `#1d1b20` on the dark page because
`AgentLanTheme` did not provide `LocalContentColor` and a root `Surface` sat
outside the theme. The theme now provides the mode's `onBackground` and the
root surface was moved inside the theme; JVM and instrumented regression tests
guard it. The theme screenshots here are from the re-verification after that
fix. The icon screenshots are from the final verification of the monochrome
lazy-robot icon, which found no defects. In a follow-up sanitisation pass the
connection display names in the ten app screenshots were replaced with neutral
labels (`Work laptop`, `Home computer`, `Spare laptop`); image dimensions,
colours outside those text areas and the recorded measurements are unchanged.

## Sanitisation

- Connection display names in the chat list, chat headers and settings rows
  have been replaced with neutral labels (`Work laptop`, `Home computer`,
  `Spare laptop`). No local machine name, test-host name or user name is
  readable in the published images.
- Private LAN addresses in the settings screenshots are painted over with the
  surrounding background colour; no host address or port is readable.
- The icon and App-info screenshots are cropped to the AgentLAN icon, its
  version row or system UI. The full app drawer, which shows unrelated
  third-party apps, is not published.
- No PINs, session cookies, tokens, device serials, user accounts or full real
  transcripts appear in the images.
- The original full-size captures and the raw log files remain outside the
  public repository.
