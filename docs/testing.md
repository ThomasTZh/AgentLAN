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
| Android device | Android 15 (API 35) phone |
| DSH (live check only) | DSH 0.2.1-rc.2, isolated fresh host |
| Pi (live check only) | Pi 1.4.0, local model used only after owner approval |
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
  protocol encoding/decoding, auth and PIN storage, connection store, offline
  cache and drafts, discovery and pairing URI parsing, UI state, chat state and
  controller logic, the Markdown parser, upload progress, theme contrast,
  routing, a no-logging guard, alert session/hub/settings logic, chat deep
  links and notification content/privacy, and the theme contrast and
  inherited-content-colour guards (`ui/theme/ThemeTest.kt`). Verified: 343
  tests in 32 test classes, 0 failures/errors/skipped.
- **Lint** (`:app:lintDebug`): runs with `abortOnError = true`; verified 0
  errors (26 warnings, 2 hints).
- **Debug and test APKs** (`:app:assembleDebug`, `:app:assembleDebugAndroidTest`):
  `app/build/outputs/apk/debug/app-debug.apk` (~40 MB) and
  `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
  (~2.6 MB; sizes vary slightly between builds). Android's application id is
  `dev.agentlan.mobile` (label AgentLAN, versionName 1.0, versionCode 2,
  minSdk 29, targetSdk 36, compileSdk 37).
- **Instrumented Compose UI tests** (`app/src/androidTest/kotlin/dev/agentlan/mobile/ui/`):
  81 tests in 8 classes: chat list (`chats/ChatListContentTest.kt`, 16),
  workspace picker (`workspaces/WorkspacePickerContentTest.kt`, 13), native
  chat (`chat/ChatContentTest.kt`, 23), approval sheet
  (`chat/ApprovalSheetContentTest.kt`, 14), settings
  (`settings/SettingsContentTest.kt`, 11), chat deep links
  (`chat/ChatScreenDeepLinkTest.kt`, 1), gallery QR decoding
  (`scanner/GalleryQrDecoderTest.kt`, 1) and theme content colour
  (`theme/ThemeContentColorTest.kt`, 2); fixtures are in `ui/Fixtures.kt`
  and `ui/chat/ChatFixtures.kt`. They run on a connected device or emulator
  with the runner `androidx.test.runner.AndroidJUnitRunner`. On the Android 15
  phone the authoritative raw run was:

  ```sh
  adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner
  ```

  Result: `OK (81 tests)`, 0 failures. **Tooling caveat:** Gradle's
  `:app:connectedDebugAndroidTest` can exit non-zero for a wireless debugging
  serial that contains `:` (AGP 9.4.0 / UTP percent-encoding mismatch); the
  device XML/report and the raw `am instrument` run show all tests passing. Use
  the raw run or the XML for the result on such a serial.

**Launcher icon.** The app icon is the monochrome lazy-robot adaptive icon:
the dark-surface variant (mint `#57c896` glyph on `#0b1a14`) is shipped as the
15 `app/src/main/res/drawable-*/ic_launcher_agentlan_{foreground,background,monochrome}.png`
layers wired by `app/src/main/res/drawable-v26/ic_launcher_agentlan.xml`, and
the white-alpha `monochrome` layer serves Android 13+ themed icons. The
light-surface alternative (`#082a1c` on `#e8eee9`) is kept in
`assets/icon/monochrome/light/` and is not wired, because Android does not
switch app icons with the system theme. See
[assets/icon/README.md](../assets/icon/README.md).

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
1.0, versionCode 2) at `app/build/outputs/apk/release/app-release.apk`. The
release signing config is defined in `app/build.gradle.kts` and reads the four
`AGENTLAN_RELEASE_*` environment variables; when any of them is missing, the
release APK is built unsigned, so no key material or password is stored in the
repository. Keep the keystore and its passwords outside the repository; losing
the key prevents future APKs from installing as updates over this build (the
user would have to uninstall first). The published v1.0 asset is
`AgentLAN-v1.0.apk` with an `AgentLAN-v1.0.apk.sha256` checksum file.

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
| `hosts/shared/test/models.test.js` | `hello` construction; session summary defaults; transcript item, attachment, workspace, interaction and question normalization; interaction answer validation; publishable event validation and alert classification. |
| `hosts/shared/test/interactions.test.js` | Pending registration per session; first accepted answer wins; late answers get `interaction-closed`; invalid answers do not settle; timeouts and cancellation never override an answer; question batches. |
| `hosts/shared/test/auth.test.js` | PIN format; PIN file creation with `0600` in a `0700` directory; loose permission tightening and bad-file rejection; per-IP lockout; session token opacity, sliding expiry and revocation; cookie helpers; per-key rate limiter. |
| `hosts/shared/test/network.test.js` | Address normalization (mapped IPv6, zones, brackets); IPv4 and loopback detection; private ranges accepted and public/overlay rejected; customizable peer guard. |
| `hosts/shared/test/pairing.test.js` | Pairing URI round-trips (IPv4, IPv6, name) and validation of malformed values. |
| `hosts/shared/test/logger.test.js` | Secret and credential redaction; level filtering and metadata formatting. |
| `hosts/shared/test/upload.test.js` | Multipart boundary extraction; fields and binary files; RFC 5987 names; malformed body and limit rejection; filename sanitizing and MIME kinds; `writeUploadFile` mode `0600` and safe storage. |
| `hosts/shared/test/workspace.test.js` | Path helpers; folder-only browsing within allowed roots; symlink escapes rejected; workspace resolution for new chats; browse-result normalization. |
| `hosts/shared/test/mdns.test.js` | DNS encoding/decoding and compression pointers; mDNS config and TXT records; announcements and TTL-0 goodbye; PTR/SRV/TXT/A/ANY responses; advertiser announce/answer/close; socket error survival. |
| `hosts/shared/test/websocket.test.js` | Handshake helpers; frame encoding for each length class; incremental masked text frames; extended lengths and fragmentation; close codes for protocol violations; ping/pong/close; server connection reads and writes. |
| `hosts/shared/test/server.test.js` | `/info` and unknown routes; loopback guard option; login cookie/logout/malformed bodies; login lockout and unlock; general rate limiting; upload auth/kinds/limits/errors and capability mapping; WebSocket auth and path checks; `hello`; command round-trips; capability gates and missing handlers; invalid results and adapter errors; malformed frames and JSONL batches; live-event routing to opened sessions and alert subscribers; rename/pin/delete broadcasts; `alerts.watch`; `handleHttp`; shutdown; log redaction; PIN-file startup; heartbeat and pong timeout. |
| `hosts/shared/test/contract.test.js` | Document-to-code contract: protocol constants, command/error/capability/event tables, frozen transport details, settled product-brief phrases, dependency-free Node 22 ESM package and documented adapter API. |

Host adapter suites (DSH and Pi) cover their own translation layer against
fixtures: session mapping, event normalization, capability gating, upload
storage, workspace boundaries, interaction lifecycle, alert snapshots and
reconnect behaviour; see [`hosts/dsh/README.md`](../hosts/dsh/README.md) and
[`hosts/pi/README.md`](../hosts/pi/README.md). The conformance suite covers both
hosts over the real wire with a client; see
[`tests/conformance/README.md`](../tests/conformance/README.md).

## 5. Verification record

The following results were observed for this release. Commands are run from
the repository root unless a `cd` is shown.

| Check | Command | Result |
| --- | --- | --- |
| Shared host toolkit | `cd hosts/shared && node --test` | **Passed:** 92 tests, 92 pass, 0 fail (Node.js 22.22.2). |
| DSH host suite | `cd hosts/dsh && node --test` | **Passed:** 70 tests, 70 pass, 0 fail with fixture DSH services; no live DSH or model. |
| Pi host suite | `cd hosts/pi && node --test` | **Passed:** 71 tests, 71 pass, 0 fail with a stub Pi process; no live Pi or model. |
| Host conformance suite | `node --test tests/conformance/*.test.mjs` | **Passed:** 19 tests, 19 pass, 0 fail; real DSH and Pi hosts over HTTP/WebSocket against fake harnesses. |
| All discovered tests | `node --test` (repository root) | **Passed:** 252 tests, 252 pass, 0 fail at the time of writing (shared + DSH + Pi + conformance). |
| Android JVM unit tests | `source scripts/env.sh && ./gradlew :app:testDebugUnitTest` | **Passed:** 343 tests in 32 test classes, 0 failures/errors/skipped. |
| Android lint | `source scripts/env.sh && ./gradlew :app:lintDebug` | **Passed:** 0 errors, 26 warnings, 2 hints. |
| Android debug and test APK builds | `source scripts/env.sh && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` | **Passed:** BUILD SUCCESSFUL; in the recorded device build `app-debug.apk` is 40,526,208 bytes and `app-debug-androidTest.apk` is 2,592,592 bytes (sizes vary slightly between builds); package `dev.agentlan.mobile`, label AgentLAN, versionName 1.0, versionCode 2, minSdk 29, targetSdk 36, compileSdk 37. |
| Instrumented Compose UI tests on the Android 15 phone | `adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner` | **Passed:** `OK (81 tests)`, 0 failures; 8 test classes including `ThemeContentColorTest`. Gradle's `connectedDebugAndroidTest` exit-code caveat for a wireless serial containing `:` is described in section 3.4. |
| Theme on the Android 15 phone (v1.0) | Installed debug APK (versionName 1.0, versionCode 2); light and dark screenshots of the chat list, chat/composer, approval sheet, settings and connect screens; pixel and WCAG measurements | **Passed:** backgrounds `#000000` (dark) and `#c8e3ce` (light); inherited text/icons `#c8e3ce` on `#000000` = 15.33:1 (dark) and `#0e1f14` on `#c8e3ce` = 12.52:1 (light); inline code 12.69:1 dark / 14.07:1 light; dark user bubble 7.92:1; dark approval sheet 14.02:1; 0 pixels of baseline `#1d1b20` in all 12 screenshots. Screenshots and full measurements: [verification/README.md](verification/README.md). |
| Monochrome launcher icon on the Android 15 phone (v1.0) | Installed debug APK (versionName 1.0, versionCode 2); app-drawer icon, App-info icon, Android 13+ themed icons on and off, system colour scheme Light and Dark, 15 launcher PNG layers compared with `assets/icon/generation.json`, 42 assets checked | **Passed:** the default app-drawer icon (160 px) and App-info icon (126 px) show the monochrome lazy-robot glyph in exact `#57c896` on `#0b1a14`; the icon stayed unchanged when the system colour scheme was switched to Light (dark/light icon switching is not supported or wired; the light-surface set is an alternative asset); with Android 13+ themed icons on, the launcher rendered the monochrome layer tinted `#d8e2ff` on `#474747` (glyph mask IoU 0.99 with the normal icon and 0.919 against the glyph asset at normalised bounding box) and restored the normal icon when turned off; 15/15 launcher PNG layers in the installed APK and app resources match `assets/icon/generation.json`; 42/42 PNGs in `assets/icon` match `generation.json`; no other artwork is present. Screenshots and measurements: [verification/README.md](verification/README.md). |
| Signed v1.0 release APK | `./gradlew :app:assembleRelease` with `AGENTLAN_RELEASE_*` signing variables; `apksigner verify --verbose --print-certs`; `zipalign -c -v 4`; `aapt2 dump badging`; launcher-layer check | **Passed:** `AgentLAN-v1.0.apk` 32,001,106 bytes, SHA-256 `85dd418fed4f3c3f84665460d6ad7100d7cbc97fad4486a2e7ec4967b564b92b`, byte-identical across two independent clean builds; APK Signature Scheme v2 verified (signer `CN=AgentLAN Release, OU=AgentLAN, O=AgentLAN contributors, C=XX`, certificate SHA-256 `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`); `zipalign` passed; versionCode 2, versionName 1.0, minSdk 29, targetSdk 36, not debuggable; 15/15 launcher layers render identically to the monochrome/dark assets and no archived artwork matches. |
| Deterministic device flows (fake DSH/Pi hosts) | UI flows on the Android 15 phone | **Passed:** manual connect; mDNS discovery connect; gallery QR pairing (and non-QR rejection); chat list sections and Rename/Pin/Archive/Delete; host search; workspace picker/browse/create; composer send + Stop; model/thinking pickers; file and image uploads; message actions and Android text selection; Pi Sent/Read ticks and capability gating; confirm and question-batch approvals reaching the host; notification permission, foreground service, notifications and deep links; offline cached transcript, drafts and reconnect. Camera QR scanning was not exercised (no physical QR target); the shared decode path is covered by the gallery-QR unit and instrumented tests. |
| Live end-to-end checks (DSH and Pi) | see section 5.1 | **Passed with limitations** (see section 5.1). |
| Reference harness adapter (documentation example) | run the section 7 adapter from `docs/adding-harnesses.md` against `hosts/shared` and exercise `/info`, login, WebSocket `hello`, workspace list/browse, session create/open/prompt, streaming and terminal run events, stop, capability gating, upload plus prompt, search, `alerts.watch`, the loopback pairing page and rename broadcast | **Passed** in a scratch directory outside the repository; the adapter code in the guide is the tested code. |
| Clean release tree (fresh copy of the publication allowlist) | `node --test` in the release tree; `source scripts/env.sh && ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease` (with an existing Gradle cache; no files outside the copy were changed except the cache) | **Passed:** Node 252 tests, 252 pass, 0 fail (92 + 70 + 71 + 19); Gradle BUILD SUCCESSFUL; 343 JVM tests in 32 classes, 0 failures; lint 0 errors, 26 warnings, 2 hints; debug APK 40,526,208 bytes, test APK 2,592,592 bytes, signed release APK 32,001,106 bytes; 15/15 release launcher layers render identically to the monochrome/dark assets. |

### 5.1 Live verification and limitations

- **DSH live check.** The first live device run used a simple DeepSeek Flash
  conversation and checked live-follow, Stop-before-Send, message actions,
  search, the workspace picker, upload and notifications. It found two
  DSH-host defects (search and folder browse) and one app defect (the
  approval-notification deep link when the same chat was already open).
- **Retest after fixes.** The approval-notification deep link, the derived
  title freshness and the run-finished deep link with the keyboard open were
  fixed and verified on the phone. DSH search and DSH folder browse were fixed
  and re-verified both over the LAN protocol and in the phone app against an
  isolated fresh real DSH 0.2.1-rc.2 host. The isolated host was stopped after
  the check. The final phone build passed 81/81 instrumented tests and 343 JVM
  tests.
- **Theme and icon re-verification (v1.0).** The first theme check on the
  phone found one dark-mode defect: text and icons that inherit their colour
  rendered in Material's baseline `#1d1b20` because `AgentLanTheme` did not
  provide `LocalContentColor` and a root `Surface` sat outside the theme. The
  fix provides `LocalContentColor` from the mode's `onBackground`, moves the
  root surface inside the theme, and adds JVM (`ThemeTest`) and instrumented
  (`ThemeContentColorTest`) regression tests. The fixed build passed 343 JVM
  tests and 81/81 instrumented tests; the re-run on the phone measured the
  expected backgrounds and text colours and found 0 baseline pixels in any of
  the 12 light/dark screenshots (see [verification/README.md](verification/README.md)).
  The final icon check on the same device verified the monochrome lazy-robot
  adaptive icon with no defects: the default app-drawer and App-info icons
  render exact `#57c896` on `#0b1a14`; Android 13+ themed icons render the
  white-alpha monochrome layer tinted by the launcher; switching the system
  colour scheme to Light did not change the icon (Android does not switch app
  icons with the system theme, so the light-surface alternative in
  `assets/icon/monochrome/light/` is not wired); 15/15 launcher layers in the
  installed APK match `assets/icon/generation.json`; 42/42 assets match; no
  other artwork is present. The source glyph was generated locally for this
  project; see
  [assets/icon/generation-record.md](../assets/icon/generation-record.md).
- **Release build (v1.0).** The signed release APK was built from a fresh copy
  of the clean release tree with the project release key held outside the
  repository; the key and its passwords are not in the repository or the
  release. `AgentLAN-v1.0.apk` is 32,001,106 bytes with SHA-256
  `85dd418fed4f3c3f84665460d6ad7100d7cbc97fad4486a2e7ec4967b564b92b`;
  two independent clean builds produced byte-identical release APKs. The build
  disables the Play-only SDK dependency metadata block
  (`android.includeDependencyInfoInApks=false` in `gradle.properties`), which
  is what makes the release APK reproducible; debug and test APKs are
  unaffected. `apksigner` verified APK Signature Scheme v2 with signer
  `CN=AgentLAN Release, OU=AgentLAN, O=AgentLAN contributors, C=XX`
  (certificate SHA-256
  `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`),
  `zipalign` passed, and `aapt2 dump badging` reported versionCode 2,
  versionName 1.0, minSdk 29, targetSdk 36 and a non-debuggable build. All 15
  launcher layers in the release APK render identically to the monochrome/dark
  assets (release PNG crunching only clears hidden colour under fully
  transparent pixels). The debug APK from the same clean copy is byte-identical
  to the verified device build (SHA-256
  `3ee4d6c7390ddb93cb6a6e2a9ca8418d08c7173744c8f58ba65c280673b20a9f`).
- **DSH approvals live are blocked:** no approval or question interaction was
  triggered against the live DSH hosts (the isolated profile disables LLM
  providers, and the attempt-1 harmless echo was auto-approved by DSH). This
  item is recorded as blocked, not as a pass; the interaction lifecycle itself
  is covered by the fake-host device flows and the host suites.
- **DSH live recheck after restart:** the fixed helper loaded after the owner
  restarted the DSH web process. In-place `sessions.search` and
  `workspace.browse` checks passed against the real DSH 0.2.1-rc.2 host, as
  did the earlier isolated fresh-DSH LAN checks. In-place DSH conversation,
  upload, Stop and notification checks were not repeated after the final
  helper changes.
- **Pi live check.** Pi live checks (live-follow, ticks, Stop, interactions,
  desktop-page-started run visible on the phone, notifications) passed in the
  first live run; the local model was loaded only after the machine owner
  explicitly approved it. The final build's changed flows were rechecked on
  the phone (title freshness, deep links, approval sheet) and by the full
  instrumented and JVM suites; not every Pi flow was repeated as a complete
  matrix on the final build.
- **Not run at all:** camera QR scanning with a physical QR target; a live DSH
  approval/question interaction (see above); any automated test that loads a
  language model (by policy). The Pi local-model checks are manual, owner
  approved and not part of the automated suites.

## 6. Device and live verification rules

- **Fake hosts first.** Deterministic device checks use fake DSH and Pi hosts
  (the conformance fixtures and test-support helpers) for discovery, manual
  pairing, QR pairing, chat list, search, workspace picker and browse, composer,
  uploads, message actions, text selection, Pi tick states, approvals and
  questions, notifications and deep links, offline transcripts and drafts.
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
  `docs/verification/`, with private LAN addresses painted out and no PINs,
  cookies, tokens, serials or real transcripts. Only original source, build
  files, minimal scripts, tests, docs, the icon assets and those sanitised
  screenshots are released.
- Do not commit `node_modules`, test dumps, captured WebSocket frames with
  real conversation content, screenshots containing a pairing QR or PIN, or
  device logs containing private addresses.
- PIN files are created at runtime with mode `0600`; keep them out of commits,
  archives and backup tooling when sharing the repository.
- When in doubt, reproduce the check in a scratch directory or with a test PIN
  and a fake host instead of using real credentials.
