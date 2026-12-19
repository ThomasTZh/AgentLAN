# AgentLAN Android app (`app/`)

The AgentLAN phone client, package `dev.agentlan.mobile`: a native, minimal
chat client for the AgentLAN host protocol. Kotlin, Jetpack Compose, OkHttp and
kotlinx.serialization, with no local language model.

## What it does

- Flat list of named LAN connections; add by Wi-Fi discovery (mDNS), typed LAN
  address and six-digit PIN, or a pairing QR (scan or gallery image). The app
  fetches `/agentlan/v1/info` to detect DSH or Pi and gates every optional
  action on the host's capabilities.
- Chat list with search, capability-gated Rename / Pin / Archive / Delete,
  offline cache and per-chat drafts.
- Native chat: Markdown assistant prose, collapsible thinking, tool cards,
  system notices/errors, Copy / Edit / Retry where advertised, code-block copy
  and Android text selection on long press. Pi delivery ticks appear only when
  the host advertises `deliveryTicks`.
- Composer with gallery/camera/file attachments (only when `images` / `files`
  are advertised), percent upload progress and retry/remove, model and thinking
  pickers, Stop replacing Send while a run is active, and Send disabled while
  offline or while uploads are pending/failed.
- Blocking approval and question sheets (confirm, choice, text, editor,
  question batches), first accepted answer wins, offline waiting banner.
- One foreground service (`AlertService`, `connectedDevice`) watches every
  saved connection with alerts enabled and a saved PIN. Channels: "Approvals
  and questions", "Finished runs", "Errors" and "Alert service". Notifications
  are `VISIBILITY_PRIVATE`, show "<connection name> · <chat title>" plus an
  event kind and a single-line preview capped at 120 characters, and never
  contain PINs, cookies, tokens or full transcripts. The service only sends
  `alerts.watch`; nothing is auto-sent. Tapping a notification opens the exact
  chat and orders the pending interaction sheet first.
- Settings: theme (System/Light/Dark), notification explanation and shortcuts,
  per-connection alert switches (default on; a saved PIN is required),
  alert-service summary and battery-optimization shortcut.
- Theme: dark uses a pure black `#000000` page with mint `#c8e3ce` text and
  accent; light uses the `#c8e3ce` page with near-black `#0e1f14` text and deep
  green `#0b5d3b` actions. Every Material 3 colour role is defined explicitly,
  so no baseline palette colour leaks through cards, sheets, dialogs or fields;
  text tokens meet WCAG AA and primary text reaches AAA. Full specification:
  [docs/theme.md](../docs/theme.md).
- Launcher icon: an original, locally generated monochrome lazy-robot glyph,
  wired as an adaptive icon: the dark-surface default (mint `#57c896` glyph on
  `#0b1a14`) with a white-alpha monochrome layer for Android 13+ themed icons.
  A light-surface alternative (`#082a1c` on `#e8eee9`) is kept in
  `assets/icon/monochrome/light/` but not wired; Android does not switch app
  icons with the system theme. See
  [assets/icon/README.md](../assets/icon/README.md).

The complete user-facing description is in the root [README](../README.md) and
[docs/product-brief.md](../docs/product-brief.md).

## Build, install and test

From the repository root:

```sh
source scripts/env.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Outputs: `app/build/outputs/apk/debug/app-debug.apk` and
`app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`. The app
version is 1.0 (`versionCode` 2). `:app:assembleRelease` builds the signed
release variant when the four `AGENTLAN_RELEASE_*` signing variables are set
(see [docs/install.md](../docs/install.md#release-build)); without them the
release APK is unsigned. The published v1.0 asset is `AgentLAN-v1.0.apk`.
Requirements: JDK 17, Android SDK platform 37 (`compileSdk = 37`), build-tools
36.0.0; Gradle 9.6.0 is fetched by the included wrapper. The launcher host and
Android version details are in [docs/install.md](../docs/install.md); test
results and the wireless-serial `connectedDebugAndroidTest` caveat are in
[docs/testing.md](../docs/testing.md).

## Security and privacy

- The LAN policy rejects public and overlay/CGNAT addresses before any request;
  connections are re-validated when loaded.
- PINs are sealed with an Android Keystore AES-GCM key in app-private
  preferences; app backup is disabled. The session cookie is kept in memory
  only and re-obtained with the stored PIN after a host restart.
- Cleartext HTTP/WebSocket is intentional because the v1 LAN protocol has no
  TLS; use only on a trusted network. See [docs/security.md](../docs/security.md).

## Licences

Original AgentLAN code (Kotlin sources, resources, icons) is MIT-licensed; see
[LICENSE](../LICENSE). Android libraries and test dependencies are attributed in
[THIRD_PARTY.md](../THIRD_PARTY.md).
