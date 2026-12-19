# Testing AgentLAN

This document explains how AgentLAN is tested, which commands verify each
part, what the automated suites cover, the verification results recorded for
this release, and how to keep verification artifacts free of secrets.

## 1. Test policy

- **Hosts are tested with fixtures and stubs.** Automated host tests use fake
  harness adapters, fake DSH services or a stub Pi process. They never start a
  real harness, never start DSH, never login to a real model and never load a
  local language model.
- **The phone app is tested at three levels:** JVM unit tests, Compose UI tests
  and lint, and instrumented tests on a device or emulator. The verified
  artifact is a debug APK built from this repository.
- **Optional live device checks** verify end-to-end behaviour with a real host.
  A DSH check may use a remote DeepSeek Flash endpoint. A Pi conversation
  against a real local model must not be run unless the machine owner has
  explicitly approved loading that model; without that approval the Pi
  local-model check is recorded as not run. No automated test loads a local
  model.
- **Never put secrets or full transcripts in test artifacts.** PINs, session
  cookies, tokens, private endpoints and full conversation dumps must not
  appear in logs, reports, screenshots, issues or commits. The host logs
  redact PINs and cookies, but artifact review is still required.
- **Do not weaken tests to make a change pass.** Fix the code or report the
  failure with an exact reproduction command.

## 2. Verified environment

The checks recorded in this repository were run in this environment:

| Component | Version used |
| --- | --- |
| OS | Linux (Fedora-based distribution) |
| Node.js | 22.22.2 |
| Android build JDK | Temurin 17.20.1 (`JAVA_HOME`) |
| Android SDK | Platform 37 (`android-37.0`), build-tools 36.0.0 |
| Gradle | 9.6.0 (via the included wrapper) |
| Android device | ASUS Android 15 (API 35) testing phone for v1.1 (the daily phone was unavailable); Android 15 (API 35) phone for the v1.0 record |
| DSH (v1.0 live check only) | DSH 0.2.1-rc.2, isolated fresh host |
| Pi (v1.0 live check only) | Pi 1.4.0, local model used only after owner approval |
| Launcher-icon generation (offline, not part of app tests) | Local Qwen Image 2.1 Turbo model (Sakura Qwen Image 2.1 Turbo deployment, ComfyUI 0.37.0); source glyph M2, seed 20261241; weights not distributed with AgentLAN |

The Android build is pinned by `gradle/libs.versions.toml` and
`gradle/wrapper/gradle-wrapper.properties`. `scripts/env.sh` keeps Gradle/JDK/
SDK caches inside the repository's `.local/` directory, so a sandboxed shell
with a read-only home still builds. Use any JDK 17 and Android SDK with
platform 37 and build-tools 36.0.0 if yours are installed elsewhere; export
`JAVA_HOME` and `ANDROID_HOME` before sourcing `scripts/env.sh`.

Hosts need only Node.js 22 or newer. They have no third-party npm
dependencies, so there is no `npm install` step and no lockfile to restore.

## 3. Commands

### 3.1 Shared host toolkit

```sh
cd hosts/shared
node --test
```

The same suite is discovered from the repository root with `node --test` (it
also picks up the DSH and Pi host suites and the conformance suite). The shared
package's tests include `test/contract.test.js`, which reads
`docs/host-protocol.md`, `docs/product-brief.md` and `hosts/shared/README.md`
and fails if the frozen protocol constants, capability/command tables, settled
product decisions or adapter API documentation drift out of sync.

### 3.2 Host adapter suites

```sh
cd hosts/dsh
node --test

cd hosts/pi
node --test
```

Each adapter suite starts a real `HostServer` on a loopback ephemeral port
with mDNS disabled, a fixed test PIN and a fake/stub harness. No test loads a
model or touches user DSH or Pi configuration. The Pi suite also covers the
loopback desktop client's shared state machine (`web/client.js`), the
loopback-only page and asset routes with their Content Security Policy, the
zero-dependency QR encoder (`src/qr.js`), and the launcher/serve/stop/status
scripts in a temporary HOME (no user desktop or Pi configuration is touched).

### 3.3 Repository conformance suite

The cross-host conformance suite lives under `tests/conformance/` (fixtures and
the protocol client are under `tools/`). It starts the real DSH and Pi hosts
against fake harness integrations and talks to them only over HTTP and
WebSocket: auth/PIN, private-LAN rejection, rate limiting, mDNS discovery,
uploads, workspace browse, search, session open/live subscriptions, busy
rejection, normalized events, interaction lifecycle and reconnect snapshots.

```sh
node --test tests/conformance/*.test.mjs   # this suite only
node --test                                # every host and conformance test
```

See [`tests/conformance/README.md`](../tests/conformance/README.md) for the
coverage map, fixture names and per-file runs. No real DSH, Pi, model or user
configuration is involved.

### 3.4 Android build and tests

```sh
source scripts/env.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:lintDebug
```

- **JVM unit tests** (`:app:testDebugUnitTest`): the LAN address policy,
  protocol encoding/decoding (including the additive per-model thinking
  fields), auth and PIN storage, connection store, offline cache and drafts,
  discovery parsing/tracker/diagnostics/errors, UI state, chat state and
  controller logic (including work-details grouping and thinking resolution),
  the Markdown parser, code highlighter and tool text, upload progress, theme
  contrast, routing, a no-logging guard, alert session/hub/settings logic, the
  notification ledger, background shutdown, chat deep links and notification
  content/privacy, nearby permission rules, and the v1.1 theme contrast and
  inherited-content-colour guards. Verified: **476 tests in 42 test classes**,
  0 failures/errors/skipped. v1.1 added `ui/theme/ThemeTest` coverage for the
  exact palette, `ui/chat/WorkDetailsTest`, `CodeHighlighterTest`,
  `ToolTextTest`, `ThinkingLevelsTest`, `discovery/DiscoveryTrackerTest`,
  `DiscoveryDiagnosticsTest`, `DiscoveryErrorsTest`,
  `service/BackgroundShutdownTest`, `alerts/AlertNotificationLedgerTest` and
  `ui/connect/NearbyPermissionTest`, and extended `ChatControllerTest`,
  `ChatStateTest`, `SettingsStoreTest`, `ProtocolTest`, `AlertHubTest`,
  `AlertSettingsTest`, `DiscoveryParserTest`, `AppVersionTest` and
  `SourceSecretsTest`.
- **Lint** (`:app:lintDebug`): runs with `abortOnError = true`; verified 0
  errors (26 warnings, 2 hints).
- **Debug and test APKs** (`:app:assembleDebug`, `:app:assembleDebugAndroidTest`):
  `app/build/outputs/apk/debug/app-debug.apk` (40,922,329 bytes in the clean
  release-tree build; the 15:57 device build was 43,096,963 bytes) and
  `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` (2,711,715
  bytes; sizes vary slightly between builds). Android's application id is
  `dev.agentlan.mobile` (label AgentLAN, versionName 1.1, versionCode 3, minSdk
  29, targetSdk 36, compileSdk 37).
- **Instrumented Compose UI tests** (`app/src/androidTest/kotlin/dev/agentlan/mobile/`):
  129 tests in 13 classes: chat list (`ui/chats/ChatListContentTest.kt`, 16),
  workspace picker (`ui/workspaces/WorkspacePickerContentTest.kt`, 13), native
  chat (`ui/chat/ChatContentTest.kt`, 23), approval sheet
  (`ui/chat/ApprovalSheetContentTest.kt`, 14), settings
  (`ui/settings/SettingsContentTest.kt`, 22), chat deep links
  (`ui/chat/ChatScreenDeepLinkTest.kt`, 1), gallery QR decoding
  (`ui/scanner/GalleryQrDecoderTest.kt`, 1), theme content colour
  (`ui/theme/ThemeContentColorTest.kt`, 2), markdown view
  (`ui/chat/MarkdownViewTest.kt`, 4), thinking UI (`ui/chat/ThinkingUiTest.kt`,
  7), work details UI (`ui/chat/WorkDetailsUiTest.kt`, 14), connect/nearby
  permission (`ui/connect/ConnectContentTest.kt`, 10) and alert notifications
  (`service/AlertNotificationsTest.kt`, 2); fixtures are in `ui/Fixtures.kt`
  and `ui/chat/ChatFixtures.kt`. They run on a connected device or emulator
  with the runner `androidx.test.runner.AndroidJUnitRunner`. On the ASUS
  Android 15 testing phone the authoritative raw run for the final v1.1 build
  was:

  ```sh
  adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner
  ```

  Result: `OK (129 tests)`, 0 failures, Time 102.1s. **Tooling caveat:**
  Gradle's `:app:connectedDebugAndroidTest` can exit non-zero for a wireless
  debugging serial that contains `:` (AGP 9.4.0 / UTP percent-encoding
  mismatch); the device XML/report and the raw `am instrument` run show all
  tests passing. Use the raw run or the XML for the result on such a serial.

**Launcher icon.** The app icon is the monochrome lazy-robot adaptive icon,
unchanged in v1.1: the dark-surface variant (mint `#57c896` glyph on `#0b1a14`)
is shipped as the 15
`app/src/main/res/drawable-*/ic_launcher_agentlan_{foreground,background,monochrome}.png`
layers wired by `app/src/main/res/drawable-v26/ic_launcher_agentlan.xml`, and
the white-alpha `monochrome` layer serves Android 13+ themed icons. The
light-surface alternative (`#082a1c` on `#e8eee9`) is kept in
`assets/icon/monochrome/light/` and is not wired, because Android does not
switch app icons with the system theme. See
[assets/icon/README.md](../assets/icon/README.md). The v1.1 build still carries
the `background`, `foreground` and `<monochrome>` layers and the white/gray-alpha
monochrome PNGs; the v1.0 device icon check remains the device verification.

Install and uninstall the debug APK on a connected device:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb uninstall dev.agentlan.mobile
```

#### Release build and signing

```sh
source scripts/env.sh
export AGENTLAN_RELEASE_STORE_FILE=/path/outside/the/repository/agentlan-release.jks
export AGENTLAN_RELEASE_STORE_PASSWORD=...   # never commit or paste into a file in the repository
export AGENTLAN_RELEASE_KEY_ALIAS=agentlan-release
export AGENTLAN_RELEASE_KEY_PASSWORD=...
./gradlew :app:assembleRelease
```

`:app:assembleRelease` builds the non-debuggable release variant (versionName
1.1, versionCode 3) at `app/build/outputs/apk/release/app-release.apk`. The
release signing config is defined in `app/build.gradle.kts` and reads the four
`AGENTLAN_RELEASE_*` environment variables; when any of them is missing, the
release APK is built unsigned, so no key material or password is stored in the
repository. Keep the keystore and its passwords outside the repository; losing
the key prevents future APKs from installing as updates over this build (the
user would have to uninstall first). The v1.1 release publishes
`AgentLAN-v1.1.apk` with an `AgentLAN-v1.1.apk.sha256` checksum file, signed
with the same release key as v1.0. From a clean copy of the release tree the
release APK is 32,282,326 bytes, SHA-256
`fac3b5082f53da38c33bbe4d0dffa87ac7a2dff6b78e6f138725a1e7224c50b9`; two
independent clean builds produced byte-identical APKs. The v1.0 release and its
`AgentLAN-v1.0.apk` remain available and unchanged.

```sh
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
zipalign -c -v 4 app/build/outputs/apk/release/app-release.apk
```

### 3.5 Running the hosts for a manual check

- Shared host toolkit: there is no standalone server in `hosts/shared`; use the
  example adapter in [`docs/adding-harnesses.md`](adding-harnesses.md) section 7
  as a runnable reference, or the DSH/Pi hosts.
- DSH host: start or reload DSH as described in
  [`hosts/dsh/README.md`](../hosts/dsh/README.md) and
  [`docs/install.md`](install.md). The helper starts with the DSH web process.
- Pi host: `node hosts/pi/src/cli.js` (or the launcher wrapper) as described in
  [`docs/install.md`](install.md).

Manual protocol checks (with a host running and its PIN printed) are in
[`docs/adding-harnesses.md`](adding-harnesses.md) section 8.3. Never put a real
PIN, cookie or token into a command you save or share.

## 4. Coverage map: shared host toolkit

| Test file | What it checks |
| --- | --- |
| `hosts/shared/test/protocol.test.js` | Frozen protocol constants; every command has an adapter method and capability mapping; capability normalization; frozen error codes; capability gates run before parameter validation; unknown commands and malformed params; parameter validation for every command including prompt/edit/retry rules and the interaction answer shape. |
| `hosts/shared/test/models.test.js` | `hello` construction including optional per-model `thinking`/`defaultThinking`; `modelThinkingIds`/`resolveModelThinking` fallback order (keep/default/first/none) and invalid default handling; session summary defaults; transcript item, attachment, workspace, interaction and question normalization; interaction answer validation; publishable event validation and alert classification. |
| `hosts/shared/test/interactions.test.js` | Pending registration per session; first accepted answer wins; late answers get `interaction-closed`; invalid answers do not settle; timeouts and cancellation never override an answer; question batches. |
| `hosts/shared/test/auth.test.js` | PIN format; PIN file creation with `0600` in a `0700` directory; loose permission tightening and bad-file rejection; per-IP lockout; session token opacity, sliding expiry and revocation; cookie helpers; per-key rate limiter. |
| `hosts/shared/test/network.test.js` | Address normalization (mapped IPv6, zones, brackets); IPv4 and loopback detection; private ranges accepted and public/overlay rejected; customizable peer guard. |
| `hosts/shared/test/pairing.test.js` | Pairing URI round-trips (IPv4, IPv6, name) and validation of malformed values. |
| `hosts/shared/test/logger.test.js` | Secret and credential redaction; level filtering and metadata formatting. |
| `hosts/shared/test/upload.test.js` | Multipart boundary extraction; fields and binary files; RFC 5987 names; malformed body and limit rejection; filename sanitizing and MIME kinds; `writeUploadFile` mode `0600` and safe storage. |
| `hosts/shared/test/workspace.test.js` | Path helpers; folder-only browsing within allowed roots; symlink escapes rejected; workspace resolution for new chats; browse-result normalization. |
| `hosts/shared/test/mdns.test.js` | DNS encoding/decoding and compression pointers; mDNS config and TXT records; announcements and TTL-0 goodbye; PTR/SRV/TXT/A/ANY responses; QU unicast replies; LAN detection preferring the main-route physical interface and skipping overlays/CGNAT; per-interface socket binding, membership and A-record subsets; send/membership failure logging; advertiser announce/answer/close; socket error survival. `hosts/shared/scripts/mdns-diag.mjs --probe` checks the same paths on a real host and ASUS device discovery. |
| `hosts/shared/test/websocket.test.js` | Handshake helpers; frame encoding for each length class; incremental masked text frames; extended lengths and fragmentation; close codes for protocol violations; ping/pong/close; server connection reads and writes. |
| `hosts/shared/test/server.test.js` | `/info` and unknown routes; loopback guard option; login cookie/logout/malformed bodies; login lockout and unlock; general rate limiting; upload auth/kinds/limits/errors and capability mapping; WebSocket auth and path checks; `hello`; command round-trips; capability gates and missing handlers; invalid results and adapter errors; malformed frames and JSONL batches; live-event routing to opened sessions and alert subscribers; rename/pin/delete broadcasts; `alerts.watch`; `handleHttp`; shutdown; log redaction; PIN-file startup; heartbeat and pong timeout. |
| `hosts/shared/test/contract.test.js` | Document-to-code contract: protocol constants, command/error/capability/event tables, frozen transport details, per-model thinking fields and valid-pair invariant, settled product-brief phrases, dependency-free Node 22 ESM package and documented adapter API. |

Host adapter suites (DSH and Pi) cover their own translation layer against
fixtures: session mapping, event normalization, capability gating, per-model
thinking catalogs and setModel/setThinking/sessions.create normalization, upload
storage, workspace boundaries, interaction lifecycle, alert snapshots and
reconnect behaviour; see [`hosts/dsh/README.md`](../hosts/dsh/README.md) and
[`hosts/pi/README.md`](../hosts/pi/README.md). The conformance suite covers both
hosts over the real wire with a client, including the additive per-model
thinking fields; see [`tests/conformance/README.md`](../tests/conformance/README.md).

### 4.1 Android test coverage (v1.1 additions)

The Android suites were extended in v1.1. The full runs are 476 JVM tests in 42
classes and 129 instrumented tests in 13 classes; the new and extended
coverage is:

| Test file | What it checks |
| --- | --- |
| `app/src/test/.../ui/theme/ThemeTest.kt` | Every exact v1.1 light/dark token for all 36 Material 3 roles and the extra tokens (muted, code, disabled, success, warning); the WCAG contrast pairs including the user bubble 13.36:1/11.75:1 and the light Muted 3.68:1 exception; no v1.0 green tokens. |
| `app/src/test/.../ui/chat/WorkDetailsTest.kt` | One group per assistant turn (turn boundaries at user messages, leading turn); Detailed/Standard/Compact/Verbose rows; On completion and On next message collapse; member-row reset; action visibility on collapsed/streaming content. |
| `app/src/test/.../ui/chat/CodeHighlighterTest.kt`, `ToolTextTest.kt`, `MarkdownParserTest.kt` | Deterministic fenced-code lexer and token colours, diff rules, tool briefs and Arguments/Output formatting. |
| `app/src/test/.../ui/chat/ThinkingLevelsTest.kt` | `levelsFor` per-model/explicit empty/`supportsThinking=false`/legacy fallback; keep/default/first/none resolution; `resolveForCreate`. |
| `app/src/test/.../ui/chat/ChatControllerTest.kt`, `ChatStateTest.kt` | Model-change reconciliation (`setThinking` only when needed, bad-request recovery, retry once), chip visibility, live display-settings updates without recreating the controller, work-details state. |
| `app/src/test/.../ui/connect/NearbyPermissionTest.kt` | First-run rationale/Not now/Allow, deny and permanent-deny states, Settings status, Android 10-12 not-applicable, in-flight and revoked handling. |
| `app/src/test/.../discovery/DiscoveryTrackerTest.kt`, `DiscoveryParserTest.kt`, `DiscoveryDiagnosticsTest.kt`, `DiscoveryErrorsTest.kt` | Resolved `NsdServiceInfo` acceptance (the port-0 fix), retry/dedupe/timeout/drop diagnostics, LAN-policy filtering, error mapping and redacted diagnostics. |
| `app/src/test/.../service/BackgroundShutdownTest.kt`, `alerts/AlertNotificationLedgerTest.kt`, `AlertHubTest.kt`, `AlertSettingsTest.kt` | Complete stop on Recents and Stop AgentLAN, Back-exit mark not stopping, user-stopped mark, notification ledger withdrawal, Hub close/cancel, alert settings summary. |
| `app/src/test/.../data/SettingsStoreTest.kt`, `proto/ProtocolTest.kt`, `AppVersionTest.kt`, `SourceSecretsTest.kt` | Work-details/collapse-timing persistence and fallback per field; per-model `thinking`/`defaultThinking` parsing and explicit `[]`; version 1.1/3; no secrets. |
| `app/src/androidTest/.../ui/settings/SettingsContentTest.kt` (22) | Chat display rows/options, Nearby devices status/actions, Background status/supporting text/Stop button, exact copy and test tags. |
| `app/src/androidTest/.../ui/chat/WorkDetailsUiTest.kt` (14), `ThinkingUiTest.kt` (7), `MarkdownViewTest.kt` (4), `ChatContentTest.kt` (23), `ThemeContentColorTest.kt` (2) | Symbol-only actions and accessibility labels, no actions on collapsed/streaming content, group/member rendering, Verbose/Compact, thinking chip/sheet filtering and stale-sheet handling, code block Copy gating, inherited Body and Success roles. |
| `app/src/androidTest/.../ui/connect/ConnectContentTest.kt` (10), `service/AlertNotificationsTest.kt` (2) | Permission rationale/banners and manual/QR buttons active; the ongoing notification's `Stop AgentLAN` action and notification privacy. |

## 5. Verification record

The following results were observed for the **v1.1** release on the final
source (after the auto-discovery fix at 15:57 UTC). Commands are run from the
repository root unless a `cd` is shown. The v1.0 record is kept in section 5.2.

| Check | Command | Result |
| --- | --- | --- |
| Shared host toolkit | `cd hosts/shared && node --test` | **Passed:** 101 tests, 101 pass, 0 fail (Node.js 22.22.2). |
| DSH host suite | `cd hosts/dsh && node --test` | **Passed:** 71 tests, 71 pass, 0 fail with fixture DSH services; no live DSH or model. |
| Pi host suite | `cd hosts/pi && node --test` | **Passed:** 71 tests, 71 pass, 0 fail with a stub Pi process; no live Pi or model. |
| Host conformance suite | `node --test tests/conformance/*.test.mjs` | **Passed:** 19 tests, 19 pass, 0 fail; real DSH and Pi hosts over HTTP/WebSocket against fake harnesses, including the per-model thinking fields. |
| All discovered tests | `node --test` (repository root) | **Passed:** 262 tests, 262 pass, 0 fail (shared 101 + DSH 71 + Pi 71 + conformance 19). |
| Android JVM unit tests | `source scripts/env.sh && ./gradlew :app:testDebugUnitTest --rerun` | **Passed:** 476 tests in 42 test classes, 0 failures/errors/skipped. |
| Android lint | `source scripts/env.sh && ./gradlew :app:lintDebug` | **Passed:** 0 errors, 26 warnings, 2 hints. |
| Android debug and test APK builds | `source scripts/env.sh && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` | **Passed:** BUILD SUCCESSFUL; in the clean release-tree copy `app-debug.apk` is 40,922,329 bytes and `app-debug-androidTest.apk` is 2,711,715 bytes (sizes vary slightly between builds; the 15:57 device build was 43,096,963 bytes); package `dev.agentlan.mobile`, label AgentLAN, versionName 1.1, versionCode 3, minSdk 29, targetSdk 36, compileSdk 37. |
| Instrumented Compose UI tests on the ASUS Android 15 testing phone | `adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner` | **Passed:** `OK (129 tests)`, 0 failures, Time 102.1s, exit 0; 13 test classes (counts in section 3.4) including `ThemeContentColorTest`, `ThinkingUiTest`, `WorkDetailsUiTest` and `ConnectContentTest`. Gradle's `connectedDebugAndroidTest` exit-code caveat for a wireless serial containing `:` is described in section 3.4. |
| Theme on the ASUS Android 15 testing phone (v1.1) | Installed final debug APK (versionName 1.1, versionCode 3); light and dark device screenshots of chat list, chat, work details, settings and connect; pixel and WCAG measurements | **Passed:** light page `#FFFFFF` with `#F8F9FA` cards and `#F1F3F4` chips; dark page `#000000` with `#121214` cards and `#1E1F22` chips; Body `#202124`/`#E8EAED`; Accent `#1967D2`/`#8AB4F8`; Success `#188038`/`#81C995`; Subtle `#3C4043`/`#BDC1C6`; user bubble `#E8EAED`+`#202124` / `#2A2B2E`+`#E8EAED`; dark code block `#1A1A1D` with `#97C67B`/`#B5BCC5`/`#E8EAED` tokens; **0 px** of the v1.0 mint/green palette in all 29 v1.1 app screenshots. Contrasts: Body 16.10:1/17.42:1, bubble 13.36:1/11.75:1, code string 4.64:1/8.83:1; light Muted 3.68:1 line-number/comment-only as specified. Screenshots and full measurements: [verification/README.md](verification/README.md). |
| Monochrome launcher icon (v1.1: retained unchanged) | v1.1 adaptive icon XML and monochrome PNG inspection; v1.0 device icon checks retained | **Passed:** icon assets untouched; adaptive icon XML carries `background`, `foreground` and `<monochrome>` layers; monochrome density PNGs are white/gray alpha glyphs. The v1.0 device checks remain the icon verification: exact `#57c896` on `#0b1a14` at 160 px and 126 px, Android 13+ themed layer `#d8e2ff` on `#474747` (mask IoU 0.99), no automatic dark/light switch, 15/15 launcher layers match `assets/icon/generation.json`, 42/42 assets match. |
| Signed v1.1 release APK | `./gradlew :app:assembleRelease` with the four `AGENTLAN_RELEASE_*` variables from the private key area; two independent clean builds; `apksigner verify --verbose --print-certs`; `zipalign -c -v 4`; `aapt2 dump badging`; launcher-layer check | **Passed:** `AgentLAN-v1.1.apk` 32,282,326 bytes, SHA-256 `fac3b5082f53da38c33bbe4d0dffa87ac7a2dff6b78e6f138725a1e7224c50b9`, byte-identical across both clean builds; APK Signature Scheme v2 verified with signer `CN=AgentLAN Release, OU=AgentLAN, O=AgentLAN contributors, C=XX` and certificate SHA-256 `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63` (same key as v1.0); `zipalign` passed; versionCode 3, versionName 1.1, minSdk 29, targetSdk 36, not debuggable; release launcher layers render identically to the monochrome/dark assets. |
| Clean release tree (fresh copies of the publication allowlist) | `node --test` in the release tree; `source scripts/env.sh && ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease` from a fresh copy; second independent `:app:assembleRelease` from another fresh copy | **Passed:** 372 files; Node 262/262; Gradle BUILD SUCCESSFUL; 476 JVM tests in 42 classes, 0 failures; lint 0 errors, 26 warnings, 2 hints; debug APK 40,922,329 bytes, test APK 2,711,715 bytes, signed release APK 32,282,326 bytes and identical in both builds; `SHA256SUMS.txt` 372/372 OK; documentation link/fence check passed; hygiene scans passed. |
| v1.1 device verification summary (fake DSH/Pi hosts) | ASUS Android 15 (API 35) testing phone; final 15:57 debug APK; full report in the gitignored `.local/` verification evidence | **Passed, with the limitations in 5.1:** first-run nearby permission and deny/permanent-deny/settings recovery; auto-discovery after the resolved-`NsdServiceInfo` fix plus manual/QR fallback; Back/Home keep alerts while Recents swipe, Settings `Stop AgentLAN` and notification `Stop AgentLAN` fully stop and reopening restores; Work details defaults and modes, one no-box group per turn, auto-collapse, symbol-only actions and settled visibility; model-specific thinking on DSH and Pi with fallback and hidden chip; exact v1.1 colours; version 1.1/3; monochrome icon retained. |
| Reference harness adapter (documentation example) | run the section 7 adapter from `docs/adding-harnesses.md` against `hosts/shared` | **Passed** (v1.0 record; the adapter guide and host toolkit are unchanged in the paths that example uses, except the additive per-model thinking documentation). |
| v1.0 record | see section 5.2 | **Passed** for v1.0; artifacts and history preserved. |

### 5.1 v1.1 device verification and limitations

- **Device and build.** ASUS Android 15 (API 35) testing phone, 1080 x 2400 at
  440 dpi, on the same Wi-Fi as the desktop. Final debug APK built at 15:57 UTC
  and installed at 15:59 UTC; `versionName` 1.1, `versionCode` 3, targetSdk 36,
  minSdk 29. The daily phone was unavailable; every v1.1 device check ran on
  this ASUS testing phone. No local models were loaded; the hosts were the
  repository's fake DSH services and stub Pi host.
- **Blocking defect found and fixed.** Auto-discovery returned an empty list on
  the first 1.1 build. Root cause: `DiscoveryTracker` / `MdnsDiscovery` built
  the discovery candidate from the unresolved `onServiceFound` service, whose
  port is 0 and TXT empty on Android 15, so every resolved host was rejected.
  The fix uses the resolved `NsdServiceInfo` (name/port/attributes); 4 JVM
  tests were added; the 15:57 APK was reinstalled and re-verified:
  `resolve_accepted` count=2 and both test hosts appeared under **Found on this
  network**, with no rejected/dropped events. Manual address/PIN and QR
  fallback had worked throughout and connected on the final build.
- **Per-criterion result (all passed).** 1) first-run nearby-device permission
  and deny/allow recovery; 2) auto-find and manual fallback; 3) full background
  stop, Stop AgentLAN, no lingering alert, predictable reopen; 4) work details
  defaults, DSH-style no-box group, auto-collapse, modes/timings, action
  gating; 5) model-specific thinking on DSH and Pi with fallback/hidden chip;
  6) exact dual-mode colours with white/near-white light and pure-black dark;
  7) version 1.1 / versionCode 3; 8) monochrome icon retained; 9) JVM, lint,
  build and instrumented suites. Details and 40 sanitised verification screenshots are in
  the gitignored `.local/` verification evidence; 29 of them are published (sanitised) in
  [verification/](verification/README.md), together with the new App info
  version capture and the three retained v1.0 icon screenshots (33 PNGs).
- **Not covered live on the device (covered by automated tests):** a failed
  work-details run's `Failed` group status; live `Retry response` / `Edit
  message` symbols (neither test host advertised `retryMessage`/`editMessage`;
  the instrumented `ChatContentTest` covers their rendering and gating); an
  invalid session thinking id delivered by a host (both hosts normalize
  summaries; `ThinkingUiTest`, `ThinkingLevelsTest` and `ChatControllerTest`
  cover it); the retry-once `bad-request` path where the summary lacks a valid
  level (JVM tests); while-running expanded rows in Compact (the completed
  turn's expanded row was checked on the phone).
- **Discovery and host restart.** The host mDNS fix (bind the physical LAN
  interfaces, exclude overlay/CGNAT routes) is loaded only after the host
  process restarts: reload/restart `dsh web` for the DSH helper, or run
  `hosts/pi/scripts/stop.sh` and `serve.sh` for Pi. Discovery also needs the
  Wi-Fi access point to forward multicast; use
  `node hosts/shared/scripts/mdns-diag.mjs --probe` to compare the computer's
  interfaces and multicast route with the phone. Typed address/PIN and QR do
  not depend on discovery. `adb logcat -s AgentLANDiscovery` shows the app's
  redacted discovery events.
- **Other environment notes.** `pm grant` was used only to simulate enabling
  the nearby permission in Android settings for the permanent-denied recovery
  check. The test phone's "Wireless debugging connected" heads-up intercepts
  touches on the app's top bar; system heads-up notifications were disabled
  during the run and restored afterwards. The run ended with one saved test
  connection, nearby permission granted, notifications not allowed, and the
  test hosts stopped.
- **Documented product limits.** Camera QR scanning with a physical QR target
  was not exercised in v1.0 or v1.1 (the shared decode path is covered by
  gallery-QR unit and instrumented tests). No automated test loads a language
  model. The v1.1 palette applies to the Android app; host web pairing/desktop
  pages keep their existing styling. Light Muted `#80868B` is 3.68:1 on white
  and is used only for code line numbers/comments; light `outline` is a
  non-text boundary. The v1.0 live DSH/Pi checks (search/browse fixed and
  re-verified; DSH approvals/questions not triggered; Pi local model manual and
  owner-approved) were not repeated as a full matrix for v1.1.

### 5.2 v1.0 record (kept)

The v1.0 release was verified in this environment with Node 252 tests
(shared 92, DSH 70, Pi 71, conformance 19), 343 JVM tests in 32 classes, lint 0
errors/26 warnings/2 hints, 81 instrumented tests in 8 classes on an Android 15
phone, and a signed `AgentLAN-v1.0.apk` of 32,001,106 bytes (SHA-256
`85dd418fed4f3c3f84665460d6ad7100d7cbc97fad4486a2e7ec4967b564b92b`,
byte-identical across two clean builds, same certificate as v1.1). The v1.0
theme check found and fixed a dark-mode inherited-colour defect; the monochrome
icon was verified on device including Android 13+ themed icons; light/dark
pages were `#c8e3ce`/`#000000`; 0 baseline `#1d1b20` pixels. Live checks found
and fixed DSH search/folder-browse and an approval-notification deep link; DSH
approvals/questions were not triggered live; the Pi local model was loaded only
after owner approval; in-place DSH conversation/upload/Stop/notification checks
were not repeated after the final helper changes. Camera QR scanning with a
physical target was not exercised. The v1.0 release, its artifacts, tag and
screenshots remain preserved.

## 6. Device and live verification rules

- **Fake hosts first.** Deterministic device checks use fake DSH and Pi hosts
  (the conformance fixtures and test-support helpers) for discovery, manual
  pairing, QR pairing, chat list, search, workspace picker and browse, composer,
  uploads, message actions, text selection, Pi tick states, approvals and
  questions, notifications and deep links, offline transcripts and drafts. For
  v1.1 they also cover the first-run nearby permission states (rationale, Not
  now, system deny, permanent deny, settings grant/recovery), auto-discovery,
  the Back/Home versus Recents/Stop AgentLAN shutdown paths, work-details
  modes/timings, symbol-only action visibility, per-model thinking filtering
  and fallback, and the exact light/dark palette.
- **Daily phone limitation.** The daily phone was unavailable for v1.1; all
  device checks ran on the ASUS Android 15 testing phone. Record this
  limitation in verification notes and do not claim daily-phone coverage.
- **Nearby permission and discovery checks.** Use a test PIN and the fake/stub
  hosts; a denial or `pm grant` may be used only to exercise the app's states
  and must be recorded. Discovery needs multicast on the phone's Wi-Fi and a
  host restarted after mDNS changes; use
  `node hosts/shared/scripts/mdns-diag.mjs --probe` and
  `adb logcat -s AgentLANDiscovery` to compare host and phone before treating a
  discovery result as a defect.
- **Background stop checks.** Verify with `dumpsys activity services
  dev.agentlan.mobile` and the notification records: Back and Home must keep
  the alert service and ongoing notification; a Recents swipe and both Stop
  AgentLAN entries must leave no AgentLAN service or notifications; reopening
  must restore the chat list and alerts, with saved connections, PINs, drafts
  and settings intact.
- **DSH live check:** optional, using a remote DeepSeek Flash endpoint; simple
  prompt only. Do not restart a running DSH web server without the owner's
  approval; a restart ends active DSH sessions. When the long-running DSH
  process cannot be restarted, use an isolated fresh DSH instance for protocol
  and UI rechecks and record the limitation.
- **Pi live check:** a real Pi conversation requires a configured model. If the
  model is local, load it only after the machine owner explicitly approves that
  load; otherwise record the Pi local-model check as not run. The host and its
  launcher must be able to start without loading a model.
- **Instrumented test exit codes:** with a wireless debugging serial containing
  `:`, Gradle's `connectedDebugAndroidTest` can exit non-zero while every test
  passed (AGP 9.4.0 / UTP key mismatch). Check the device XML/report and use
  the raw `am instrument` run as the authoritative result.
- **No agent installs into user configuration or restarts DSH** as part of
  automated tests. Installing the DSH helper or the Pi launcher is an explicit
  user action documented in [docs/install.md](install.md).
- **Evidence:** record the command, outcome and sanitized screenshots or logs.
  Never include PINs, cookies, tokens, private endpoints, device serials or
  full transcripts. Review logs before sharing; the host logger redacts known
  secrets but is not a substitute for review.

## 7. Artifact hygiene

- `.gitignore` excludes build outputs (`app/build/`, `.gradle/`, `.kotlin/`,
  `.local/`, `local.properties`, `*.apk`, `*.aab`) and host runtime state
  (`hosts/**/data/`, `hosts/**/.data/`, `hosts/**/pin`, `*.pin`, `*.log`).
- Verification artifacts, raw screenshots, device logs and local test
  harnesses live under the gitignored `.local/` directory and are not part of
  the public release tree. The sanitised screenshots referenced by the docs
  are the only device images in the release; they live in
  `docs/verification/`, with private LAN addresses and ports painted out with
  the surrounding background colour, the Wi-Fi network name painted out in the
  notification-shade capture, and no PINs, cookies, tokens, serials or real
  transcripts. The v1.1 connection names are fixture test-host names
  (`AgentLAN QA DSH`, `AgentLAN QA Pi`); the icon screenshots are carried over
  from the v1.0 check. Only original source, build files, minimal scripts,
  tests, docs, the icon assets and those sanitised screenshots are released.
- Release preparation artifacts (the staged release tree, its
  `SHA256SUMS.txt`/file list, clean-build logs, the built
  `AgentLAN-v1.1.apk`/`.sha256`, the v1.0 artifact/record and the private
  signing key/credentials) live under `.local/` and are never copied into the
  release tree. The v1.0 `AgentLAN-v1.0.apk`, its checksum and the v1.0
  manifest are kept unchanged; the v1.1 release reuses the same signing key.
- Do not commit `node_modules`, test dumps, captured WebSocket frames with
  real conversation content, screenshots containing a pairing QR or PIN, or
  device logs containing private addresses.
- PIN files are created at runtime with mode `0600`; keep them out of commits,
  archives and backup tooling when sharing the repository.
- When in doubt, reproduce the check in a scratch directory or with a test PIN
  and a fake host instead of using real credentials.
