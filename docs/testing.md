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
| Android device | ASUS `ASUS_AI2302` Android 15 (API 35) testing phone for v1.3, v1.2 and v1.1 (the daily phone was unavailable); Android 15 (API 35) phone for the v1.0 record |
| DSH (v1.3 and v1.2 connection checks; v1.0 live check) | DSH 0.2.1-rc.2: the user's live host on 3083 for the v1.3 and v1.2 read-only connection/chat checks, isolated fresh hosts for the v1.0 record and connection-fix reproduction, and for v1.3 an isolated protocol-faithful DSH QA host over the fake `DshServices` seam for live updates and host-policy changes |
| Pi (v1.3 and v1.2 connection checks; v1.0 live check) | Pi 1.4.0: the live AgentLAN Pi host on 7691 for the v1.3 and v1.2 read-only connection/history checks (no model loaded), plus an isolated Pi QA host over the stub `pi` for the v1.3 unsupported and fallback states; a local model was used in v1.0 only after owner approval |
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
  fields, the connection-wide `catalog` event, the user-item `turn` block and
  delivery state, the read-only `SandboxPolicy` and the additive `agentUpdate`
  payload, 20 capability keys), auth and PIN storage, connection store,
  offline cache and drafts, discovery parsing/tracker/diagnostics/errors, UI
  state, chat state and controller logic (work-details grouping, DSH headers
  and real run/turn timing, delivery-tick state priority, thinking resolution,
  live catalog replacement, connection epochs and offline retry), the chat
  scroll policy, keyboard resume policy, chat action sizing, sandbox display
  state and agent-update presentation helpers, the complete Markdown parser
  and table column planner, code highlighter and tool text, upload progress,
  theme contrast and the v1.2 assistant-prose/tick roles, routing, a no-logging
  guard, alert session/hub/settings logic, the notification ledger, background
  shutdown, chat deep links and notification content/privacy, and nearby
  permission rules. Verified: **574 tests in 48 test classes**, 0
  failures/errors/skipped. v1.3 added `ui/KeyboardResumeGuardTest` (4),
  `ui/chat/ChatScrollPolicyTest` (17), `ui/chat/ChatActionSizingTest` (3),
  `ui/sandbox/SandboxPolicyUiTest` (11) and `ui/chat/AgentUpdateDisplayTest`
  (9), and extended `proto.ProtocolTest` (25), `ui/chat/WorkDetailsTest` (31),
  `ui/chat/ChatControllerTest` (55), `AppVersionTest` (3) and the test
  capability helper. v1.2 added `ui/chat/MarkdownTableLayoutTest` and extended
  `MarkdownParserTest` (31), `MarkdownViewTest` (6), `WorkDetailsTest` (30),
  `ChatStateTest` (17), `ChatControllerTest` (54), `ProtocolTest` (23),
  `HostConnectionTest` (16), `ChatListControllerTest` (21),
  `OfflineCacheTest` (15), `ThemeTest` (14) and `AppVersionTest` (3).
- **Lint** (`:app:lintDebug`): runs with `abortOnError = true`; verified 0
  errors (27 warnings, 2 hints). The 27 warnings are the v1.2 baseline
  categories plus one remote-metadata `NewerVersionAvailable` for
  `com.google.zxing:core` 3.6.0; no warning is in a v1.3-changed file.
- **Debug and test APKs** (`:app:assembleDebug`, `:app:assembleDebugAndroidTest`):
  `app/build/outputs/apk/debug/app-debug.apk` (41,233,637 bytes in the final
  device build and in the clean release-tree build; SHA-256
  `efadcb316ff8493d8366ef2809ee22da87e8c81e21e1640f28f4424c2744e8ea`; sizes
  vary slightly between builds) and
  `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
  (2,839,467 bytes; SHA-256
  `5c2756c0e42584ed955c40218418b64856f3e2edd883131d92db3b2fb55ba144` in the
  clean release-tree build). Android's application id is
  `dev.agentlan.mobile` (label AgentLAN, versionName 1.3, versionCode 5,
  minSdk 29, targetSdk 36, compileSdk 37).
- **Instrumented Compose UI tests** (`app/src/androidTest/kotlin/dev/agentlan/mobile/`):
  172 tests in 18 classes: chat list (`ui/chats/ChatListContentTest.kt`, 16),
  workspace picker (`ui/workspaces/WorkspacePickerContentTest.kt`, 13), native
  chat (`ui/chat/ChatContentTest.kt`, 25), approval sheet
  (`ui/chat/ApprovalSheetContentTest.kt`, 14), settings
  (`ui/settings/SettingsContentTest.kt`, 22), chat deep links
  (`ui/chat/ChatScreenDeepLinkTest.kt`, 1), gallery QR decoding
  (`ui/scanner/GalleryQrDecoderTest.kt`, 1), theme content colour
  (`ui/theme/ThemeContentColorTest.kt`, 2), markdown view
  (`ui/chat/MarkdownViewTest.kt`, 6), thinking UI (`ui/chat/ThinkingUiTest.kt`,
  8), work details UI (`ui/chat/WorkDetailsUiTest.kt`, 17), connect/nearby
  permission (`ui/connect/ConnectContentTest.kt`, 10), alert notifications
  (`service/AlertNotificationsTest.kt`, 2), and the v1.3 additions: keyboard
  resume (`ui/KeyboardResumeUiTest.kt`, 3), chat scroll
  (`ui/chat/ChatScrollUiTest.kt`, 14), action symbol sizes
  (`ui/chat/ChatActionSymbolSizeTest.kt`, 4), sandbox display
  (`ui/settings/SandboxPolicyContentTest.kt`, 7) and agent updates
  (`ui/chat/AgentUpdateUiTest.kt`, 7); fixtures are in `ui/Fixtures.kt` and
  `ui/chat/ChatFixtures.kt`. They run on a connected device or emulator with
  the runner `androidx.test.runner.AndroidJUnitRunner`. On the ASUS Android 15
  testing phone the authoritative raw run for the final v1.3 build was:

  ```sh
  adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner
  ```

  Result: `OK (172 tests)`, 0 failures, Time 143.591s. **Tooling caveat:**
  Gradle's `:app:connectedDebugAndroidTest` can exit non-zero for a wireless
  debugging serial that contains `:` (AGP 9.4.0 / UTP percent-encoding
  mismatch); the device XML/report and the raw `am instrument` run show all
  tests passing. Use the raw run or the XML for the result on such a serial.

**Launcher icon.** The app icon is the monochrome lazy-robot adaptive icon,
unchanged in v1.1, v1.2 and v1.3: the dark-surface variant (mint `#57c896`
glyph on `#0b1a14`) is shipped as the 15
`app/src/main/res/drawable-*/ic_launcher_agentlan_{foreground,background,monochrome}.png`
layers wired by `app/src/main/res/drawable-v26/ic_launcher_agentlan.xml`, and
the white-alpha `monochrome` layer serves Android 13+ themed icons. The
light-surface alternative (`#082a1c` on `#e8eee9`) is kept in
`assets/icon/monochrome/light/` and is not wired, because Android does not
switch app icons with the system theme. See
[assets/icon/README.md](../assets/icon/README.md). The v1.3 build still carries
the `background`, `foreground` and `<monochrome>` layers, 15 PNG layers in 5
densities, and all 5 monochrome PNGs are gray-only (0 non-gray of 47,873 px);
the v1.0 device icon check remains the device verification.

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
1.3, versionCode 5) at `app/build/outputs/apk/release/app-release.apk`. The
release signing config is defined in `app/build.gradle.kts` and reads the four
`AGENTLAN_RELEASE_*` environment variables; when any of them is missing, the
release APK is built unsigned, so no key material or password is stored in the
repository. Keep the keystore and its passwords outside the repository; losing
the key prevents future APKs from installing as updates over this build (the
user would have to uninstall first). The v1.3 release publishes
`AgentLAN-v1.3.apk` with an `AgentLAN-v1.3.apk.sha256` checksum file, signed
with the same release key as v1.2, v1.1 and v1.0. From a clean copy of the
release tree the release APK is 32,495,322 bytes, SHA-256
`597afcb2bec36cf2f8071772b305504f4b03a71ea6190bf0b33f89736371f2cf`; two
independent clean builds produced byte-identical APKs. The v1.2, v1.1 and v1.0
releases and their `AgentLAN-v1.2.apk`, `AgentLAN-v1.1.apk` /
`AgentLAN-v1.0.apk` assets remain available and unchanged.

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
| `hosts/shared/test/protocol.test.js` | Frozen protocol constants; every command has an adapter method and capability mapping; capability normalization (20 keys including the additive `sandboxPolicy` and `agentUpdates`); frozen error codes; capability gates run before parameter validation; unknown commands and malformed params; parameter validation for every command including prompt/edit/retry rules and the interaction answer shape. |
| `hosts/shared/test/models.test.js` | `hello` construction including optional per-model `thinking`/`defaultThinking` with arbitrary ids/labels/order and the optional read-only `sandbox`; `normalizeSandboxPolicy` validation (mode required, labels/root/approval/preset/presets, `editable` default false); `normalizeCatalogUpdate` sandbox replace/keep/clear and capability-off clearing; `normalizeAgentUpdate` payload validation (required family/type/title, optional labels/summary/status/actor/team/task/members/tasks/timing/grouping, malformed-field errors) and its preservation on `notice` transcript items; `modelThinkingIds`/`resolveModelThinking` fallback order (keep/default/first/none) and invalid default handling; session summary defaults and optional `sandbox`; `normalizeTurnTiming` and user-item `turn` preservation/validation; transcript item, attachment, workspace, interaction and question normalization; interaction answer validation; publishable event validation and alert classification. |
| `hosts/shared/test/interactions.test.js` | Pending registration per session; first accepted answer wins; late answers get `interaction-closed`; invalid answers do not settle; timeouts and cancellation never override an answer; question batches. |
| `hosts/shared/test/auth.test.js` | PIN format; PIN file creation with `0600` in a `0700` directory; loose permission tightening and bad-file rejection; per-IP lockout; session token opacity, sliding expiry and revocation; cookie helpers; per-key rate limiter. |
| `hosts/shared/test/network.test.js` | Address normalization (mapped IPv6, zones, brackets); IPv4 and loopback detection; private ranges accepted and public/overlay rejected; customizable peer guard. |
| `hosts/shared/test/pairing.test.js` | Pairing URI round-trips (IPv4, IPv6, name) and validation of malformed values. |
| `hosts/shared/test/logger.test.js` | Secret and credential redaction; level filtering and metadata formatting. |
| `hosts/shared/test/upload.test.js` | Multipart boundary extraction; fields and binary files; RFC 5987 names; malformed body and limit rejection; filename sanitizing and MIME kinds; `writeUploadFile` mode `0600` and safe storage. |
| `hosts/shared/test/workspace.test.js` | Path helpers; folder-only browsing within allowed roots; symlink escapes rejected; workspace resolution for new chats; browse-result normalization. |
| `hosts/shared/test/mdns.test.js` | DNS encoding/decoding and compression pointers; mDNS config and TXT records; announcements and TTL-0 goodbye; PTR/SRV/TXT/A/ANY responses; QU unicast replies; LAN detection preferring the main-route physical interface and skipping overlays/CGNAT; per-interface socket binding, membership and A-record subsets; send/membership failure logging; advertiser announce/answer/close; socket error survival. `hosts/shared/scripts/mdns-diag.mjs --probe` checks the same paths on a real host and ASUS device discovery. |
| `hosts/shared/test/websocket.test.js` | Handshake helpers; frame encoding for each length class; incremental masked text frames; extended lengths and fragmentation; close codes for protocol violations; ping/pong/close; server connection reads and writes. |
| `hosts/shared/test/server.test.js` | `/info` and unknown routes; loopback guard option; login cookie/logout/malformed bodies; login lockout and unlock; general rate limiting; upload auth/kinds/limits/errors and capability mapping; WebSocket auth and path checks; `hello` (including the sandbox policy only when `sandboxPolicy` is advertised and never on `/info`); command round-trips; sandbox policy in session summaries, alert copies and `catalog` replacement/disable; capability gates and missing handlers; invalid results and adapter errors; malformed frames and JSONL batches; live-event routing to opened sessions and alert subscribers; rename/pin/delete broadcasts; `alerts.watch`; `refreshCatalog` hook before `/info`/`hello` with cached fallback; `applyCatalog` full broadcast and repeat no-op; hello-pending guards; `handleHttp`; shutdown; log redaction; PIN-file startup; heartbeat and pong timeout. |
| `hosts/shared/test/contract.test.js` | Document-to-code contract: protocol constants, command/error/capability/event tables, frozen transport details, per-model thinking fields and valid-pair invariant, the `catalog` event, the additive read-only sandbox policy (capability, fields, `/info` omission), the additive agent update payload (capability, row shape, known types/fields, notice-kind compatibility), settled product-brief phrases, dependency-free Node 22 ESM package and documented adapter API. |
| `hosts/dsh/test/install-profile.test.js` | DSH installer regression: both `@agentlan/dsh-host` and `@agentlan/host-shared` links exist and resolve to the two source trees; the profile package records both links; shared sources get fresh mtimes; the helper row and marker each appear once; unrelated rows are preserved; a second run is idempotent. |

Host adapter suites (DSH and Pi) cover their own translation layer against
fixtures: session mapping, event normalization, capability gating, per-model
thinking catalogs and setModel/setThinking/sessions.create normalization, live
catalog refresh and republishing, durable turn timing, delivery ticks (DSH
cloud approximation, Pi local-exact prefill), read-only sandbox policy (DSH
host/session mapping, live permission switches, cold-session open resolution,
catalog updates and capability-off; Pi unsupported), agent and team updates
(DSH Agent Teams member reports, plan approval notices, team creation cards,
subagent catalog resolution, `subagent-settled` and relayed agent/team
messages, live/history/reconnect parity and capability-off; Pi unsupported),
upload storage, workspace
boundaries, interaction lifecycle, alert snapshots and reconnect behaviour; see
[`hosts/dsh/README.md`](../hosts/dsh/README.md) and
[`hosts/pi/README.md`](../hosts/pi/README.md). The conformance suite covers both
hosts over the real wire with a client, including the additive per-model
thinking fields, catalog replacement, turn timing, delivery ticks, the
read-only sandbox policy and the collapsed agent/team update rows; see
[`tests/conformance/README.md`](../tests/conformance/README.md). The DSH host
suite also has a cache-first `getInfo` regression (list→open must not list
again; pin stays current).

### 4.1 Android test coverage (v1.3 additions)

The Android suites were extended in v1.3. The full runs are 574 JVM tests in 48
classes and 172 instrumented tests in 18 classes; the new and extended coverage
is:

| Test file | What it checks |
| --- | --- |
| `app/src/test/.../ui/KeyboardResumeGuardTest.kt` (4) | Lifecycle-to-policy mapping (ON_START/ON_RESUME/ON_PAUSE/ON_STOP release focus and hide the IME; other events are left alone); the guard clears focus and hides the keyboard for each releasing event; the MainActivity source keeps the window-focus guard that clears the focused editor and hides the IME when the window regains focus. |
| `app/src/test/.../ui/chat/ChatScrollPolicyTest.kt` (17) | Newest-content marker for append, streaming text/status/tool-output/attachment updates and older-item changes; at-bottom detection from cannot-scroll-forward and from a fully visible newest entry inside the 8dp bottom padding; follow-latest only for a reader already at the bottom; Jump-to-latest visibility only when scrolled up with unseen content; empty/loading and marker edge cases. |
| `app/src/test/.../ui/chat/ChatActionSizingTest.kt` (3) | Content glyph 16dp, composer glyph 18dp and the retained 48dp touch target; glyphs are text-sized, not the legacy 24dp icons. |
| `app/src/test/.../ui/sandbox/SandboxPolicyUiTest.kt` (11) | Connection-phase mapping to supported/unsupported/unavailable/offline/connecting/no-connection; host labels/ids verbatim with fallbacks; optional rows hidden when omitted; capability gate ignores a stray policy object; capability-true missing/blank policy is unavailable; `editable: true` still read-only; offline/auth states name the connection and explain how to see the policy. |
| `app/src/test/.../ui/chat/AgentUpdateDisplayTest.kt` (9) | Capability-gated row detection (only `notice` rows on a host with `agentUpdates`); title/label/summary/status fallbacks and readable tokens; status tones; member and task line formatting with safe fallbacks; toggle labels. |
| `app/src/test/.../proto/ProtocolTest.kt` (25), `ui/chat/WorkDetailsTest.kt` (31), `ui/chat/ChatControllerTest.kt` (55), `AppVersionTest.kt` (3) | 20 capability keys including `sandboxPolicy` and `agentUpdates`; `hello.sandbox`, `catalog.sandbox` replacement/clear, session-summary sandbox and the Pi capability-false shape; full `agentUpdate` parse with nested actor/team/task/members/tasks and plain-notice defaults; agent-update notices never become Work details members; agent-update rows kept through history, offline cache and live full-transcript snapshots; version 1.3/5. |
| `app/src/androidTest/.../ui/KeyboardResumeUiTest.kt` (3) | Composer draft and edit state survive background/return unfocused and re-focus on tap; chat-list search text survives and stays unfocused, then re-focuses; a focus restored before the first resume is released. |
| `app/src/androidTest/.../ui/chat/ChatScrollUiTest.kt` (14) | Opens at bottom (initial and after empty/loading); pinned at bottom for new and streamed content and for IME/container/configuration changes; scrolled-up anchors keep their bounds and show the pill; manual return to the bottom acknowledges and hides it; scrolled-up with no new content hides it; an accepted prompt before the user item arrives and sending while scrolled up jump to latest; reconnect history replacement preserves position or pins; 8-update bursts and frame-by-frame streaming; configuration change keeps the bottom pinned or the scrolled-up position. |
| `app/src/androidTest/.../ui/chat/ChatActionSymbolSizeTest.kt` (4) | Rendered glyph sizes: 16dp for Copy message/response/code/notice/error, Edit, Retry and Work details Copy thought/tool; 18dp for Add attachment, Send, Stop and Remove attachment; every action has a 48dp touch target, centred glyphs and no overlap; exact content descriptions; disabled Edit/Retry keep their glyph; Stop swaps to Send when the run settles. |
| `app/src/androidTest/.../ui/settings/SandboxPolicyContentTest.kt` (7) | Supported policy labels/root/read-only sentence and a non-clickable section; label fallback and hidden optional rows; `editable: true` still offers no edit control (`sandbox-edit`/`sandbox-save` absent); Pi-like unsupported state; capability-true missing-policy unavailable state; offline state; no-active-connection prompt. |
| `app/src/androidTest/.../ui/chat/AgentUpdateUiTest.kt` (7) | Collapsed member row title/label/summary/status, Role.Button, stateDescription and content description, no body or Copy while collapsed; expand shows full text and Copy notice; teamCreated Members/Tasks only while expanded; subagentSettled failure fallback; history plus live addition keeps an expanded row and appends a collapsed one in conversation order; Work details coexistence and top-level placement; Pi-like fallback and plain notices. |

### 4.2 Android test coverage (v1.2 additions, kept)

The Android suites were extended in v1.2 (full v1.2 runs: 526 JVM tests in 43
classes and 137 instrumented tests in 13 classes); the new and extended
coverage was:

| Test file | What it checks |
| --- | --- |
| `app/src/test/.../ui/chat/MarkdownParserTest.kt` (31), `MarkdownTableLayoutTest.kt` (7) | GFM tables (alignment, escaped pipes, padded/truncated cells), nested ordered/unordered lists, task items, blockquotes with any block, rules, setext/ATX headings, tilde fences, strikethrough, triple emphasis, escapes, multi-backtick code spans, link titles/balanced parentheses, autolinks/bare URLs, unknown constructs literal; phone column planner (96 dp minimum, 320 dp cap, proportional spare width, at least viewport width). |
| `app/src/test/.../ui/chat/WorkDetailsTest.kt` (30) | Group timing ownership and turn-status authority; live activity mapping and DSH categories; `Completed in` formats; turn-start preference over run start; stopped/failed/no-fake-duration; neutral header tone; plus the v1.1 grouping/modes/collapse/action tests. |
| `app/src/test/.../ui/chat/ChatStateTest.kt` (17), `ChatControllerTest.kt` (54) | `run` timing for finished/stopped/error/missing start/reconnect activeRun; delivery-tick priority (Read > Failed > Sent), Pi/local vs DSH/cloud transitions, history without delivery not erasing the strongest tick; catalog full replacement, refreshed hello, capability removal, suppression reconcile; model-change reconciliation; v1.1 state tests. |
| `app/src/test/.../proto/ProtocolTest.kt` (23), `data/OfflineCacheTest.kt` (15), `session/HostConnectionTest.kt` (16) | `turn` parse/cache roundtrip; catalog parse and full replacement; live catalog replacement without reconnect, cleared defaults/capabilities and event relay; `retryIfOffline` wakes a 60 s offline backoff but leaves online alone; `connectionEpoch` only changes on real reconnects. |
| `app/src/test/.../ui/chats/ChatListControllerTest.kt` (21) | Catalog events replace capabilities immediately and regroup pinned/archive sections; authoritative online/catalog capability sets; cached loads once per controller. |
| `app/src/test/.../ui/theme/ThemeTest.kt` (14), `AppVersionTest.kt` (3) | Exact v1.1 tokens plus v1.2 assistant-prose Body roles (not Success), delivery-tick non-text contrast on the user bubble (Sent Subtle, Read Success, failed Error), no v1.0 green tokens; version 1.2/4. |
| `app/src/androidTest/.../ui/chat/MarkdownViewTest.kt` (6), `ChatContentTest.kt` (25), `WorkDetailsUiTest.kt` (17), `ThinkingUiTest.kt` (8), `ThemeContentColorTest.kt` (2) | Rendered tables/nested lists/task items/strikethrough/rules/code gutter and Copy gating; bubble bottom-right tick containment and no-signal→Sent→Read→late-failure; DSH header live activity, history duration, stopped/failed and live completion; per-model thinking sheets, unseen labels, catalog refresh; inherited Body content colour and Success roles. |

### 4.3 Android test coverage (v1.1 additions, kept)

The Android suites were extended in v1.1. The v1.1 full runs were 476 JVM tests
in 42 classes and 129 instrumented tests in 13 classes; the new and extended
coverage was:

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

The following results were observed for the **v1.3** release on the final
source. Commands are run from the repository root unless a `cd` is shown. The
v1.2, v1.1 and v1.0 records are kept in sections 5.2, 5.3 and 5.4.

| Check | Command | Result |
| --- | --- | --- |
| Shared host toolkit | `cd hosts/shared && node --test` | **Passed:** 113 tests, 113 pass, 0 fail (Node.js 22.22.2), including the sandbox policy and agent-update model, protocol, server and contract checks. |
| DSH host suite | `cd hosts/dsh && node --test` | **Passed:** 104 tests, 104 pass, 0 fail with fixture DSH services; no live DSH or model. Includes read-only sandbox policy mapping and live permission switches, plus agent/team update normalization (`agent-updates.test.js`). |
| Pi host suite | `cd hosts/pi && node --test` | **Passed:** 74 tests, 74 pass, 0 fail with a stub Pi process; no live Pi or model. |
| Host conformance suite | `node --test tests/conformance/*.test.mjs` | **Passed:** 22 tests, 22 pass, 0 fail; real DSH and Pi hosts over HTTP/WebSocket against fake harnesses, including the read-only sandbox policy and the collapsed agent/team update rows. |
| All discovered tests | `node --test` (repository root) | **Passed:** 313 tests, 313 pass, 0 fail (shared 113 + DSH 104 + Pi 74 + conformance 22). |
| Android JVM unit tests | `source scripts/env.sh && ./gradlew :app:testDebugUnitTest` (clean rebuild; fresh-copy release build) | **Passed:** 574 tests in 48 test classes, 0 failures, 0 errors, 0 skipped. |
| Android lint | `source scripts/env.sh && ./gradlew :app:lintDebug` | **Passed:** 0 errors, 27 warnings, 2 hints (the v1.2 baseline categories plus one remote-metadata `NewerVersionAvailable` notice for `com.google.zxing:core` 3.6.0; no warning in a v1.3-changed file). |
| Android debug and test APK builds | `source scripts/env.sh && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` | **Passed:** BUILD SUCCESSFUL; `app-debug.apk` is 41,233,637 bytes (SHA-256 `efadcb316ff8493d8366ef2809ee22da87e8c81e21e1640f28f4424c2744e8ea`, the same in the device build and the clean release-tree build) and `app-debug-androidTest.apk` is 2,839,467 bytes (SHA-256 `5c2756c0e42584ed955c40218418b64856f3e2edd883131d92db3b2fb55ba144` in the clean release-tree build); package `dev.agentlan.mobile`, label AgentLAN, versionName 1.3, versionCode 5, minSdk 29, targetSdk 36, compileSdk 37. |
| Instrumented Compose UI tests on the ASUS Android 15 testing phone | `adb shell am instrument -w -r dev.agentlan.mobile.test/androidx.test.runner.AndroidJUnitRunner` | **Passed:** `OK (172 tests)`, 0 failures, Time 143.591s, exit 0; 18 test classes (counts in section 3.4) including the v1.3 additions `KeyboardResumeUiTest`, `ChatScrollUiTest`, `ChatActionSymbolSizeTest`, `SandboxPolicyContentTest` and `AgentUpdateUiTest`. Gradle's `connectedDebugAndroidTest` exit-code caveat for a wireless serial containing `:` is described in section 3.4. |
| v1.3 device verification summary | ASUS Android 15 (API 35) testing phone; final debug APK (versionName 1.3, versionCode 5); fixture hosts plus read-only real DSH/Pi hosts; full device record in the gitignored `.local/` evidence | **Passed, with the limitations in 5.1:** keyboard never reopens on resume and keeps draft/search text; ChatGPT/Gemini scroll (opens at bottom, pinned at bottom, exact scrolled-up position, Jump to latest only with unseen content, send jumps to latest); 16dp content / 18dp composer glyphs with 48dp targets; sandbox permissions read-only for live DSH and unsupported for Pi, live policy change without reconnect, no edit control; agent/team updates collapsed inline, expandable with Members/Tasks/Copy only expanded, live/history/order, Pi plain-notice fallback; v1.2 regressions; version 1.3/5. Screenshots: [verification/README.md](verification/README.md). |
| Theme on the ASUS Android 15 testing phone (v1.3) | 13 public v1.3 app captures; pixel measurements; recorded WCAG ratios | **Passed:** no tokens or palette changed; page `#FFFFFF`, cards `#F8F9FA`, Body `#202124`, Subtle `#3C4043`, Accent `#1967D2`, Success `#188038` and user bubble `#E8EAED`; **0 px** of the v1.0 mint/green palette in all 13 v1.3 app captures; agent-update statuses `#188038` (Completed) and `#3C4043` (Staged); the Jump to latest pill measures `#E6EDF7` with a `#202124` label and a `#1967D2` arrow; the sandbox section uses standard Settings colours (one capture carries the Android heads-up banner). Screenshots and full measurements: [verification/README.md](verification/README.md) and [theme.md](theme.md) section 8. |
| Monochrome launcher icon (v1.3: retained unchanged) | v1.3 adaptive icon XML, density layers and monochrome PNG inspection; release APK layer check; v1.0 device icon checks retained | **Passed:** icon assets untouched in v1.3 (identical to the v1.2 tree); adaptive icon XML carries `background`, `foreground` and `<monochrome>` layers; 15 PNG layers in 5 densities; every non-transparent pixel of all 5 monochrome PNGs is gray (0 non-gray of 47,873 px); the v1.3 release APK's 15/15 launcher layers render identically to the monochrome/dark assets and 0 release PNGs byte-match archived previous artwork; badging icon `res/drawable-v26/ic_launcher_agentlan.xml`. The v1.0 device checks remain the icon verification: exact `#57c896` on `#0b1a14` at 160 px and 126 px, Android 13+ themed layer `#d8e2ff` on `#474747` (mask IoU 0.99), no automatic dark/light switch, 15/15 launcher layers match `assets/icon/generation.json`, 42/42 assets match. |
| Signed v1.3 release APK | `./gradlew :app:assembleRelease` with the four `AGENTLAN_RELEASE_*` variables from the private key area; two independent clean builds; `apksigner verify --verbose --print-certs`; `zipalign -c -v 4`; `aapt2 dump badging`; launcher-layer check | **Passed:** `AgentLAN-v1.3.apk` 32,495,322 bytes, SHA-256 `597afcb2bec36cf2f8071772b305504f4b03a71ea6190bf0b33f89736371f2cf`, byte-identical across both clean builds; APK Signature Scheme v2 verified with signer `CN=AgentLAN Release, OU=AgentLAN, O=AgentLAN contributors, C=XX` and certificate SHA-256 `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63` (same key as v1.2, v1.1 and v1.0); `zipalign` passed; versionCode 5, versionName 1.3, minSdk 29, targetSdk 36, not debuggable; release launcher layers render identically to the monochrome/dark assets. |
| Clean release tree (fresh copies of the publication allowlist) | `node --test` in the release tree; `source scripts/env.sh && ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease` from a fresh copy; second independent `:app:assembleRelease` from another fresh copy | **Passed:** 380 files; Node 313/313; Gradle BUILD SUCCESSFUL (1m 55s, 132 tasks); 574 JVM tests in 48 classes, 0 failures; lint 0 errors, 27 warnings, 2 hints; signed release APK 32,495,322 bytes and identical in both builds; `SHA256SUMS.txt` 380/380 OK; documentation link/fence check passed; shell/Node syntax checks passed; hygiene scans passed. |
| v1.2 / v1.1 / v1.0 records | see sections 5.2, 5.3 and 5.4 | **Passed** for v1.2, v1.1 and v1.0; artifacts and history preserved. |

### 5.1 v1.3 device verification and limitations

- **Device and build.** ASUS `ASUS_AI2302` (EU_AI2302) Android 15 (API 35)
  testing phone, 1080 x 2400 at 440 dpi, wireless debugging. The final v1.3
  debug APK was built from this working tree after `./gradlew clean` (no
  production source was changed by QA), 41,233,637 bytes, SHA-256
  `efadcb316ff8493d8366ef2809ee22da87e8c81e21e1640f28f4424c2744e8ea`, installed
  at 13:12:54; `app-debug-androidTest.apk` 2,839,467 bytes. `versionName` 1.3,
  `versionCode` 5, minSdk 29, targetSdk 36; App info shows `Version 1.3` /
  `dev.agentlan.mobile`. The daily phone was unavailable; every v1.3 device
  check ran on this ASUS testing phone. No local model was loaded; no prompt
  was sent to a live DSH or Pi session; no live host was restarted or reloaded
  by the verification run.
- **Suites on the final source.** Clean rebuild
  `./gradlew clean :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest`
  BUILD SUCCESSFUL in 2m 27s, 86 tasks; 574 JVM tests in 48 classes, 0
  failures; lint 0 errors, 27 warnings, 2 hints; Node 313/313 (shared 113, DSH
  104, Pi 74, conformance 22); full instrumentation on the ASUS `OK (172 tests)`,
  Time 143.591 s, 18 classes (137 prior v1.2 tests plus `KeyboardResumeUiTest`
  3, `ChatScrollUiTest` 14, `ChatActionSymbolSizeTest` 4,
  `SandboxPolicyContentTest` 7, `AgentUpdateUiTest` 7). The release-preparation
  fresh-copy build re-ran the same suites (`BUILD SUCCESSFUL` in 1m 55s, 132
  tasks; Node 313/313) and built the signed release APK.
- **Hosts used.** Live DSH `pc-4080` on 3083: `/agentlan/v1/info` advertises
  all 20 capabilities including `sandboxPolicy: true` and `agentUpdates: true`;
  no sandbox object on `/info`; opened read-only. Live Pi `Pi on pc-4080` on
  7691: no `sandboxPolicy` or `agentUpdates`; opened read-only, no model
  loaded. Isolated QA DSH on 3999: the real DSH host adapter over the
  independent fake `DshServices` seam (real host protocol, fake harness; no
  model; no real DSH configuration), advertising 20 capabilities, with seeded
  synthetic chats (scrollable history, a team card with members/tasks, a
  member report and a subagent settlement) and a localhost control endpoint
  that appended live turns and agent updates and changed the host permission
  defaults. Isolated QA Pi on 7692: the real Pi host over the stub `pi` child,
  `sandboxPolicy: false` and `agentUpdates: false`, added to the phone for the
  unsupported-state and fallback checks and removed afterwards.
- **Keyboard does not auto-open on resume; draft is preserved.** On the QA DSH
  chat `Fix login bug`: tapping the composer showed the keyboard
  (`mInputShown=true`), typing `QA resume draft` set the draft; HOME and
  Android Settings showed `mInputShown=false`; returning with
  `am start -n dev.agentlan.mobile/.MainActivity` left `mInputShown=false`,
  the chat restored with `QA resume draft` in the composer and no focused
  node in the UI dump; tapping the composer again showed the keyboard. Draft
  cleared and `files/offline/drafts.json` was `{}`. With
  `always_finish_activities=1`, HOME destroyed the activity; returning
  recreated it with the chat and `QA recreate draft` preserved, composer
  unfocused and `mInputShown=false`; tapping opened the keyboard;
  `always_finish_activities` was restored to `null`. The chat-list search field
  kept `QA` across HOME -> Settings -> return with `mInputShown=false` and
  reopened the keyboard on tap; search was cleared afterwards. The on-device
  `KeyboardResumeUiTest` (3) covers the composer draft/edit state, the search
  field and focus restored before the first resume. The dialog/sheet guards
  (rename dialog, manual and edit connection sheets, approval sheet) were
  checked on the phone during the keyboard implementation work and are covered
  by the JVM policy tests and the MainActivity source check; they were not
  re-run manually in the QA round.
- **Chat scrolling and Jump to latest.** On the QA DSH chat `Release
  checklist` (32+ synthetic transcript items): opening showed the newest item
  at the bottom with `Jump to latest` absent; reopening after sending again
  started at the newest reply; opening `Fix login bug` showed its newest
  message. A control-endpoint turn (`A1`) appended while at the bottom stayed
  pinned with the new reply visible and the control absent. After two
  "view earlier" swipes, the visible message texts and bounds were captured;
  appending a turn (`B1`) while scrolled up produced an **identical visible
  message set and bounds** (UI dumps compared), with `B1` not visible. Before
  the append, scrolled up with no unseen content, the control count was 0;
  after the append one node `Jump to latest` appeared (bounds
  `[446,1920][696,1975]`) over the newest visible row; tapping it scrolled to
  the latest (control count 0, `B1` prompt/reply visible at the bottom).
  Scrolling back to the bottom without tapping also hides it (on-device
  `ChatScrollUiTest`). Sending while scrolled up (`QA send while scrolled up`)
  jumped to the newest content: the sent bubble with its green Read tick, the
  collapsed `Completed in 1 second` Work details group and
  `Echo: QA send while scrolled up` were visible at the bottom, the control was
  absent and the composer had cleared. Streaming-token pinning and the
  8-update bursts are covered by `ChatScrollUiTest` (14 on-device tests).
- **Chat action symbols sized like text.** On-device
  `ChatActionSymbolSizeTest` (4) passed in the full run: content glyphs (Copy
  message/response/code/notice/error, thinking, tool, Edit, Retry) render at
  16 dp; composer glyphs (Add attachment, Send, Stop, Remove attachment) render
  at 18 dp; every measured action has `touchBoundsInRoot` at least 48 dp in
  both directions; glyphs are centred within 2 dp and fully inside their
  buttons; adjacent Copy/Edit and Copy/Retry bounds do not overlap; labels and
  disabled states are unchanged; Stop swaps to Send when the run settles. The
  manual check was visual (screenshots read at body-text size, no clipping or
  overlap) and did not re-measure pixels.
- **Sandbox permissions (read-only, current policy, unsupported state).**
  Isolated DSH: Settings `Sandbox permissions` showed `Host default for new
  chats on AgentLAN QA DSH`, Mode `Workspace Write`, Approval `Ask when
  approval is needed`, Preset `Workspace Write`, Workspace root
  `/tmp/agentlan-conformance-dsh-...`, and `Read-only. Sandbox permissions are
  controlled by the host.` with 0 clickable nodes and no edit control. Live
  DSH `pc-4080`: the same read-only state with `Host default for new chats on
  pc-4080`, Mode/Approval/Preset and a real workspace root (the private path
  is not reproduced here), 0 clickable nodes. Changing the fixture host's
  defaults to `read-only`/`ask` republished `catalog.sandbox`; Settings updated
  in place to Mode `Read Only` and Preset `Read Only`, and back to `Workspace
  Write` after restoring, with no reconnect. The QA Pi fixture showed `Host:
  AgentLAN QA Pi`, `Not supported by this host` and `This host does not report
  sandbox permissions.` with 0 clickable nodes; the live Pi host showed the
  same for `Host: Pi on pc-4080`. Editing is not implemented in v1.3: the
  on-device `SandboxPolicyContentTest` (7) includes a host reporting
  `editable: true` and confirms it is still rendered read-only without
  `sandbox-edit`/`sandbox-save` controls.
- **Subagent and Agent Teams updates: collapsed inline rows, expand on tap.**
  History session (QA DSH `Release checklist`, opened from the chat list):
  three unboxed rows appeared inline in conversation order, collapsed, with
  `Copy notice` absent (count 0): `Agent update, Agent team created, qa-team,
  Staged, collapsed` with `qa-team · Synthetic QA verification team` and
  right-aligned `Staged`; `Agent update, Agent Teams message, dev, Completed,
  collapsed` with `dev · QA member report: release notes checked.` and
  `Completed`; `Agent update, Subtask status updated, dev, Completed,
  collapsed` with `dev · Background subagent dev finished and will do no
  further work unless you send it more.` and `Completed`. Tapping the team row
  expanded it inline: the collapsed suffix left the content description, the
  body `Team "qa-team" plan created. It is staged.` appeared, `Members` /
  `dev · Developer · idle`, `Tasks` / `Check the release notes · dev`, and
  `Copy notice` count became 1; tapping again collapsed it. The member and
  settlement rows expanded to their full durable text plus `Copy notice` and
  collapsed again. Live session: a member update `U1` appended while the chat
  was open arrived as a new collapsed row at the bottom (`Copy notice` count
  0); expanding it showed the full live text with `[Source task t1, attempt_id
  att-U1, status=completed]` and `Copy notice`. Appending a settlement `S1`
  while `U1` was expanded kept `U1` expanded and delivered `S1` collapsed;
  `S1` expanded to its full text including its closing message and collapsed
  again. A real live DSH chat (`pc-4080`, opened read-only) rendered its real
  update rows collapsed at the end of the live session and expanded a
  settlement read-only; scrolling up found a real `Agent team created`
  (`Staged`) row whose expansion showed the plan-created text, `Members` and
  `Tasks` headings and `Copy notice`. Expansion starts collapsed on
  history/reconnect, survives scroll/recomposition/new rows and resets on
  session change (`AgentUpdateUiTest`, 7 on-device tests).
- **Version.** `adb shell dumpsys package dev.agentlan.mobile` reported
  `versionCode=5`, `versionName=1.3`; the App info screen showed `Version 1.3`
  / `dev.agentlan.mobile`; `AppVersionTest` (3) passed.
- **v1.2 regression checks.** All 137 prior instrumented tests passed inside
  the 172-test run; all 526 prior JVM tests passed inside the 574-test run;
  all 287 prior Node tests passed inside the 313-test run. Live DSH `pc-4080`
  opened read-only rendered its history at the bottom with real Work details
  and update rows and no crash; a live Pi chat opened read-only rendered its
  messages and restored `Work details, Completed in 22 seconds` from history;
  no prompt, no model. Saved connections switched between four hosts (QA DSH,
  QA Pi, live DSH, live Pi) with their sealed PINs and no re-entry; the
  temporary QA Pi connection was created through the manual address/port/PIN
  sheet and removed through the confirmation dialog. On the synthetic chats
  the Read tick (green double check), the `Completed in 1 second` Work details
  header and the Stop-to-Send swap were observed; Markdown, thinking levels
  and deep links are covered by the passing existing tests. App settings
  (theme light, nearby permission flags), the saved connection set and the
  active connection were restored to their pre-QA values; no drafts remain.
- **Cleanup and final device state.** Temporary QA Pi connection removed;
  `connections.json` matches the pre-QA connection set and active id
  (`AgentLAN QA DSH`, `pc-4080`, `Pi on pc-4080`; active `pc-4080`);
  `files/offline/drafts.json` is `{}`; online/offline caches are the original
  three connection caches; `settings.json` unchanged (`themeMode: light`,
  `nearbyPermissionPromptSeen: true`, `nearbyPermissionRequested: true`);
  `always_finish_activities` is `null`; `heads_up_notifications_enabled` is
  back to `1`; both isolated fixture hosts were stopped and their ports are
  closed; the device returned to the launcher with the v1.3 debug build
  installed and app data preserved. No production source file was edited by
  QA; no docs, release notes or version files were changed by QA.
- **Limitations and observations.** The daily phone was unavailable. No model
  was loaded and no prompt was sent to a live host; live DSH and Pi chats were
  opened read-only. Sending, new content arriving while open, live agent
  updates and host-policy changes ran against the isolated fixture hosts (real
  host protocol, fake/stub harnesses). Streaming token-by-token content and
  the control during partial streaming were covered by the on-device
  `ChatScrollUiTest` rather than manually; the manual live checks appended
  complete turns. **Minor observation (not a criterion failure):** expanding
  an update row that sits at the very bottom can extend its body below the
  viewport, so the transcript then treats the view as not-at-bottom; the next
  new content shows `Jump to latest`, which scrolls to it and keeps the
  expanded row open; collapsing returns to the pinned state. A system heads-up
  notification (`Wireless debugging connected`) intercepted two automated taps
  during navigation; it is not an AgentLAN issue, heads-up notifications were
  temporarily disabled and restored to `1`, and the
  `sandbox-dsh-readonly.png` capture still shows that system banner at the
  top. App info on this Android build shows the version only at the bottom of
  the page (reachable by scrolling); the version was also verified with
  `dumpsys package` and `AppVersionTest`. Exact 16 dp / 18 dp glyph sizes and
  48 dp touch targets are device-measured by `ChatActionSymbolSizeTest`; the
  manual check was visual. Lint reports 27 warnings instead of 26 because
  remote dependency metadata now advertises `com.google.zxing:core` 3.6.0; no
  v1.3 source file has a warning.

### 5.2 v1.2 record (kept)

- **Device and build.** ASUS `ASUS_AI2302` (EU_AI2302) Android 15 (API 35)
  testing phone, 1080 x 2400 at 440 dpi, on the same Wi-Fi as the desktop.
  Final debug APK built at 21:34:50 UTC, 42,040,363 bytes, SHA-256
  `03fa7834ab35c7c387b950bda6d7042bdebbe9bca1d77ab62bfe2c0e8c70a4de`;
  the APK pulled from the phone (`pm path` → `/data/app/.../base.apk`) has the
  same hash. `versionName` 1.2, `versionCode` 4, targetSdk 36, minSdk 29. The
  daily phone was unavailable; every v1.2 device check ran on this ASUS
  testing phone. No local model was loaded; no prompt was sent to a live user
  DSH/Pi session; no live host was restarted or stopped by the verification run.
- **Live DSH and Pi hosts (no refused connection).** Desktop
  `192.168.0.15`; the user's live hosts were never restarted or stopped during
  verification and `/agentlan/v1/info` returned HTTP 200 before and after:
  DSH helper 3083 `{"harness":"dsh","name":"pc-4080"}` with
  `deliveryTicks: true`, `thinkingPicker: true`, `modelPicker: true`; Pi host
  7691 `{"harness":"pi","name":"Pi on pc-4080"}`. Saved `pc-4080` connected as
  `Connected · 192.168.0.15:3083 · DSH` with real sessions (pinned and
  archived) and no Offline card; a real DSH chat opened read-only rendered its
  real transcript, model/thinking chips `DeepSeek-V4.1-Flash` / `Thinking: Max`,
  a real `Work details, Stopped, collapsed` group, and its live thinking sheet
  listed exactly Off/Low/High/Max. Saved `Pi on pc-4080` connected as
  `Connected · 192.168.0.15:7691 · Pi` with real sessions; a real Pi chat
  opened read-only showed `Work details, Completed in 41 seconds`. Both live
  endpoints were still up at the end (DSH 200 in 3.0 ms, Pi 200 in 1.4 ms).
  The real-chat captures contain user content and are not published.
- **Sent/read ticks (verification fixture hosts; no real harness or model).** DSH cloud
  capture: the harness starts a run at 21:56:34.091; the UI dump at +2282 ms
  has `content-desc="Sent"` with no Read (single grey check while working);
  Read appears only after the first output at ~+2.5 s (double green check);
  the run ended at 21:56:41.018 (`elapsedMs=6927`) and the header showed
  `Completed in 6 seconds`; leaving and reopening kept `Read`; history prompts
  without a delivery signal show no tick; an error before output gives
  `content-desc="Delivery failed"` (red exclamation) with no Read and no Work
  details group. Pi exact capture: at +2233 ms only `content-desc="Sent"`
  during the 2.5 s prefill; Read after prefill/first output; header
  `Completed in 3 seconds`; reopen keeps `Read`; seeded history shows no tick.
  The protocol probe recorded sent 117 ms, read 2619 ms, terminal `finished`,
  user delivery `{sentAt, readAt}` and turn
  `{startedAt: …729393, endedAt: …732414, status: "finished"}`. Tick pixel
  samples (light): Read `#188038` (345 px) on the `#E8EAED` bubble; failed
  `#C5221F` (88 px); Sent is Subtle.
- **Complete Markdown.** The verification fixture chat `Markdown showcase` rendered H1/H2
  headings, bold/italic/inline code, an underlined Accent link (not tapped),
  unordered and nested bullets, a task list with accessible checkboxes, a
  blockquote with bar and background, the GFM table `Surface | Status | Score`
  with centered/right-aligned columns and bold/inline-code cells, a `kotlin`
  fenced block with language label, line-number gutter, syntax colours and
  symbol-only `Copy code`, and a horizontal rule. The live answer on the fixture DSH
  host used the same Markdown; real DSH/Pi chats rendered real Markdown
  (headings, bullets, links, emphasis) read-only. Instrumented
  `MarkdownViewTest` (6) covers tables, nested lists, task items,
  strikethrough, rules, width/overflow, code gutter/copy and streaming hiding
  copy.
- **Assistant colours.** Measured on the sanitized captures: assistant prose
  `#202124` light / `#E8EAED` dark (5,431 px each); link `#1967D2`/`#8AB4F8`
  (1,159 px); inline-code chip `#F1F3F4`/`#1E1F22` (12,189 px); page
  `#FFFFFF`/`#000000`; Work details completed header `#3C4043`/`#BDC1C6`
  (2,371 px). No old assistant green `#188038` appears in the assistant
  paragraph region (the `#188038`/`#81C995` pixels are the `Connected` label,
  the Read tick and a checked task box). App theme was switched Light → Dark →
  Light from the Connections sheet and verified in Settings. `ThemeTest` (JVM)
  and `ThemeContentColorTest` (2 instrumented) passed on the phone.
- **Dynamic per-model thinking.** On the verification fixture hosts (DeepSeek =
  Off/Low/High/Max, DeepSeek Pro = Low/High, DeepSeek Chat = none, Unseen One =
  Turbo/Zen/Quantum, Silent Model = none; catalog v2 removes Off/Max from
  Flash, makes High its default and adds Nova Niner = Spark/Orbit): the Flash
  thinking sheet listed exactly Off, Low, High, Max; selecting Max updated the
  chip; Unseen One resolved to Zen and its sheet listed Turbo, Zen, Quantum;
  Silent Model hid the chip; DeepSeek Pro listed only Low, High; a live
  `catalog` broadcast without reconnect refreshed the chip Max→High, listed
  only Low, High and added Nova Niner to the model sheet; Nova Niner listed
  Spark, Orbit and selected Orbit/Spark; restoring the catalog returned
  Off/Low/High/Max and removed Nova Niner. The live real DSH's
  DeepSeek-V4.1-Flash sheet listed Off/Low/High/Max (read-only). The Pi fixture host
  listed Off/Low/High for Stub Model, High selection worked, Stub Fast hid the
  chip. No stale level was shown; an invalid selection after a catalog change
  resolved to the model's valid default.
- **Work details.** History header on the Markdown showcase: collapsed
  `Completed in 3 seconds` from the durable host turn block (startedAt/endedAt
  3040 ms apart), accessible name `Work details, Completed in 3 seconds,
  collapsed`, text `#3C4043` (neutral Subtle); no separate group status label.
  Live run (`Work details QA`): +2179 ms Sent with no group yet; +4538 ms
  `Analyzing the request`; +9461 ms `Running commands`; +14478 ms `Reading
  files`; +19443 ms `Completed in 17 seconds, collapsed` (host run startedAt
  1797717476483, endedAt 1797717494218, elapsed 17,735 ms). Running headers are
  Accent; completed neutral Subtle. Reopening kept `Completed in 17 seconds`
  from the durable turn block and the Read tick; the seeded prompt has no tick.
  Group expand/collapse, member briefs, pretty JSON Arguments/Output, Copy
  thought/tool symbols only on expanded settled content, symbol-only message
  actions, composer Stop symbol, no Retry/Edit (not advertised) and Verbose
  always-expanded/non-clickable + Detailed collapse were verified. Stop:
  `Hold and stop QA` showed `Running commands`→`Reading files` then after Stop
  response `Stopped` (collapsed, no duration, no status label); Failure: two
  failed runs after output showed `Failed` (neutral, no duration) with
  `Run failed: Provider failed.`; an error before output gives the failed
  delivery tick and no group. Pi live run showed `Completed in 3 seconds`;
  reopened Pi kept it; the stub's reloaded history shows `Completed in 1 second`
  (one flush timestamp for all its turn entries) and the real Pi host showed
  `Completed in 41 seconds`. Settings defaults were Work details = Detailed,
  When to Collapse = On completion.
- **v1.1 regressions.** Revoking the nearby permission showed the
  permanent-denied banner with `Open settings` while manual entry and QR stayed
  available; granting it removed the banner, started discovery and found the
  real mDNS-advertised `Pi on pc-4080`; Settings showed the permission allowed.
  The first-run rationale was not re-run (app data preserved, prompt already
  seen; `ConnectContentTest` covers it). The alert service ran for the saved
  connections with ongoing `AgentLAN alerts` / `Watching N of N hosts` and the
  `Stop AgentLAN` action in `dumpsys`; HOME kept the service foreground and
  notifications; Settings → Stop AgentLAN left no AlertService and 0 AgentLAN
  notifications, closed the task and reopening restored the chat list and
  alerts. The notification-shade Stop action was not tapped on v1.2 (the
  action is present in dumpsys, unchanged from v1.1 where it was verified, and
  `AlertNotificationsTest` 2 passes). Settings sections/order/values and theme
  and Work-details mode changes applied immediately and persisted. The icon
  layers are unchanged (15 PNG layers, 5 densities, monochrome PNGs gray-only,
  icon assets dated 11:13–11:14 UTC before v1.2 work). Light/Dark switching and
  page/bubble colours matched.
- **Stability and latency.** No `FATAL EXCEPTION`, ANR or app crash in the
  crash buffer or logcat across about 35 minutes of live sessions, reconnects,
  host restarts, permission revoke/grant, theme/mode switches, notification
  permission changes and 5 gfxinfo trials; instrumented 137/137. Cold start
  (`am start -W`, 5 trials): 468, 488, 498, 462, 480 → median **480 ms** (the
  measurement run recorded 451 ms; ±~20–30 ms run-to-run). Warm start: 54, 46,
  46, 47, 46 → median **46 ms**. Heavy real DSH chat (1997 items, 12 fixed
  swipes): janky frames 4.89%, 3.95%, 3.18%, 3.25%, 3.44% → median 3.44%,
  warmed median 3.35%, p50 5–6 ms, p90 7–13 ms, p99 28–48 ms; the first trial
  after a fresh open is highest and later warmed trials are 3.18–3.44%,
  slightly above the measurement run's warmed 2.50–3.05% on the same chat,
  treated as run-to-run/thermal variation (no app code changed). Host protocol
  sanity: live `/info` DSH 3.0 ms, Pi 1.4 ms; verification fixture DSH live run elapsed
  17,735 ms and header 17 s; Pi live 3,021 ms and header 3 s.
- **Measurement method and limits.** The v1.2 profiling run (same phone, live
  hosts plus a temporary Pi host for reconnect tests) measured cold/warm starts
  with `am start -W` medians over 5 trials, scroll with `dumpsys gfxinfo reset`
  plus 12 fixed swipes on a 164-item Pi chat and the 1997-item DSH chat, host
  timings through the independent Node protocol client, and app timings with
  temporary debug-only markers that were removed before the final build (the
  final source emits no logs). DSH host `sessions.open`: 1997 items 2730.7 →
  1183.7 ms (−56.7%), 845 items 2239.0 → 794.7 ms (−64.5%), 237 items 1665.0 →
  200.2 ms (−88.0%), 296 items 1687.3 → 377.7 ms (−77.6%), 157 items 2100.0 →
  105.1 ms (−95.0%), 27 items 1470.7 → 17.4 ms (−98.8%), 17 items 1585.1 →
  111.1 ms (−93.0%); `sessions.list` unchanged at ~1.4–1.6 s. App DSH
  1997-item first open 3099 → 1818 ms (−41%), JSON decode 172 ms on main → 187
  ms on `Dispatchers.Default`, state apply 4 ms; Pi long chat first open 243 →
  214 ms (decode 35 ms off main); Pi list refresh 295 ms. Foreground recovery
  after background offline + host up: 1.92 s before (another run 2.43 s) → 0.48
  s after (online 53 ms after the immediate retry), ~4× faster in the aligned
  run; the network-return `onAvailable` callback is implemented and indirectly
  unit-covered but not device-measured (would require cycling Wi-Fi and
  dropping adb). Duplicate work removed: a connection switch ran two cached
  list loads in ~40 ms before; after, one `list.cached` and one refresh per
  `connectionEpoch`, and cached transcript/list loads once per controller.
  Repeated Markdown parses on main: 17 parses >1 ms (1.4–6.3 ms each) in one
  scroll trial before the bounded LRU parse cache → 0 on re-scroll. Cold start
  median 470 → 451 ms in the measurement run (final build 480 ms; v1.1 463 ms;
  old dsh-mobile 359 ms; old pi-mobile 206 ms; warm ~40–47 ms). Scroll jank is
  comparable to v1.1 within device noise (Pi 164-item: v1.1 2.89% median vs
  v1.2 2.41%; heavy DSH warmed 2.73% before vs 2.97% after in the measurement
  run). Remaining limitations: DSH `sessions.list` still ~1.4–1.6 s (cached
  list shown immediately; refresh completes behind it); huge DSH chat cold open
  still ~1.8 s; scroll cost dominated by Compose text/selection/table layout
  and device frame scheduling; cold/warm start noise ±~20 ms; old dsh-mobile is
  WebView (gfxinfo not countable) and old pi-mobile's host was not running, so
  old-app comparison covers start-up only.
- **Other environment notes.** `pm grant` was used only to simulate enabling
  the nearby permission in Android settings for the permanent-denied recovery
  check. The test phone's "Wireless debugging connected" heads-up intercepts
  touches on the app's top bar; system heads-up notifications were disabled
  during the run and restored afterwards. `POST_NOTIFICATIONS` was revoked
  again afterwards (prior denied state), heads-up restored to enabled, nearby
  permission left granted, theme Light, settings unchanged. The phone ended
  foreground on the live `pc-4080` connection with the original saved
  connections (`AgentLAN QA DSH`, `pc-4080`, `Pi on pc-4080`); the temporary
  `AgentLAN QA Pi` was removed through the app UI; verification fixture hosts were
  stopped and live hosts stayed up. The AlertService runs for the saved
  connections by default (unchanged behaviour).
- **Documented product limits.** Camera QR scanning with a physical QR target
  was not exercised in v1.0, v1.1 or v1.2 (the shared decode path is covered by
  gallery-QR unit and instrumented tests). No automated test loads a language
  model. The v1.1/v1.2 palette applies to the Android app; host web
  pairing/desktop pages keep their existing styling. Light Muted `#80868B` is
  3.68:1 on white and is used only for code line numbers/comments; light
  `outline` is a non-text boundary. For the failure-on-bubble capture, a
  leftover persisted draft made the prompt bubble read `[error] [error]`; it
  took the error-before-output path and the red `Delivery failed` tick, absence
  of Read and failed-run card are valid. The v1.0 live DSH/Pi checks were not
  repeated as a full matrix for v1.1 or v1.2.

### 5.3 v1.1 record (kept)

The v1.1 release was verified in this environment with 262 Node tests (shared
101, DSH 71, Pi 71, conformance 19), 476 JVM tests in 42 classes, lint 0
errors/26 warnings/2 hints, 129 instrumented tests in 13 classes on the ASUS
Android 15 testing phone, and a signed `AgentLAN-v1.1.apk` of 32,282,326 bytes
(SHA-256 `fac3b5082f53da38c33bbe4d0dffa87ac7a2dff6b78e6f138725a1e7224c50b9`,
byte-identical across two clean builds, same certificate as v1.0 and v1.2).
The v1.1 run found and fixed a blocking auto-discovery defect (the unresolved
`onServiceFound` service on Android 15; the fix uses the resolved
`NsdServiceInfo`). It verified the first-run nearby permission and
deny/permanent-deny/settings recovery, discovery and manual/QR fallback, the
Back/Home versus Recents/Stop AgentLAN shutdown paths, Work details defaults,
modes and collapse timing, symbol-only actions, model-specific thinking with
fallback and a hidden chip, and the exact v1.1 colours. Not covered live in
v1.1 (covered by automated tests): a failed run's work-details status, live
Retry/Edit symbols, an invalid session thinking id delivered by a host, the
retry-once bad-request path and while-running expanded rows in Compact. The
daily phone was unavailable; the hosts were the repository's fake DSH services
and stub Pi host; 33 screenshots (29 app captures + the v1.1 App info capture +
3 retained icon checks) were published. The v1.1 release, artifacts, tag and
screenshots remain preserved.

### 5.4 v1.0 record (kept)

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
  uploads, message actions, text selection, approvals and questions,
  notifications and deep links, offline transcripts and drafts. For v1.3 the
  protocol-faithful fake-seam hosts also drive the keyboard resume guard
  (draft and search text across background/return and recreation), the chat
  scroll states (at-bottom pinning, scrolled-up anchoring, the Jump to latest
  control and prompt jumps), the action-symbol sizes, the read-only sandbox
  states and live host-policy changes, and collapsed/expanded agent updates
  with live additions and the Pi-like fallback. For v1.2 they drove the
  delivery ticks (DSH cloud: stream start → 2.5 s prefill → first output; Pi
  stub `message_start` → 2.5 s prefill → first output), the synthetic unseen
  models and live `catalog` replacement, and the live/stopped/failed Work
  details states. For v1.1 they
  cover the first-run nearby permission states (rationale, Not now, system
  deny, permanent deny, settings grant/recovery), auto-discovery, the
  Back/Home versus Recents/Stop AgentLAN shutdown paths, work-details
  modes/timings, symbol-only action visibility, per-model thinking filtering
  and fallback, and the exact light/dark palette. Fixture-host results are
  recorded as fixture-driven; they do not claim a real harness or model.
- **Daily phone limitation.** The daily phone was unavailable for v1.3, v1.2
  and v1.1; all device checks ran on the ASUS Android 15 testing phone. Record
  this limitation in verification notes and do not claim daily-phone coverage.
- **Sandbox and agent-update checks.** Drive live host-policy changes and live
  agent updates through an isolated protocol-faithful fixture host (never by
  editing the user's DSH configuration) and open real DSH/Pi chats read-only;
  do not send prompts to live hosts during release verification. The v1.3
  fixtures are the isolated DSH QA host over the fake `DshServices` seam and
  the isolated Pi QA host over the stub `pi`; test PINs and private harness
  paths stay in `.local/`. A host that lacks `sandboxPolicy` or `agentUpdates`
  must show `Not supported by this host` and the plain notice fallback rather
  than inventing a policy or update row.
- **Nearby permission and discovery checks.** Use a test PIN and the fake/stub
  hosts; a denial or `pm grant` may be used only to exercise the app's states
  and must be recorded. Discovery needs multicast on the phone's Wi-Fi and a
  host reloaded or restarted after host-code changes; use
  `node hosts/shared/scripts/mdns-diag.mjs --probe` and
  `adb logcat -s AgentLANDiscovery` to compare host and phone before treating a
  discovery result as a defect. For the DSH helper, run
  `bash hosts/dsh/scripts/install-into-profile.sh` (it links both packages and
  triggers a live reload); restart `dsh web` once only if the helper does not
  return, because that ends active DSH sessions. For Pi run
  `hosts/pi/scripts/stop.sh` then `serve.sh`.
- **Background stop checks.** Verify with `dumpsys activity services
  dev.agentlan.mobile` and the notification records: Back and Home must keep
  the alert service and ongoing notification; a Recents swipe and both Stop
  AgentLAN entries must leave no AgentLAN service or notifications; reopening
  must restore the chat list and alerts, with saved connections, PINs, drafts
  and settings intact.
- **Connection checks.** A refused connection means nothing is listening at the
  saved LAN address and port; it is not an auth failure. Check the AgentLAN
  host's `/agentlan/v1/info` on the computer (`3083` for DSH, `7691` for Pi),
  remember that the old dsh-mobile (DSH Pocket 3081/3082) and pi-mobile
  (pi-rpc-web 7690) servers are separate services, and tap `Retry` on the phone
  once the host answers. A saved PIN that is still valid needs no re-entry. See
  [install.md](install.md) for the troubleshooting section.
- **DSH live check:** optional, using a remote DeepSeek Flash endpoint or a
  read-only connection to a running host; a simple prompt only where the owner
  allowed it. Do not restart a running DSH web server without the owner's
  approval; a restart ends active DSH sessions. Do not send prompts to or change
  model/thinking selections on a live user session during release verification;
  inspect sheets read-only and record the limitation. When the long-running DSH
  process cannot be restarted, use an isolated fresh DSH instance for protocol
  and UI rechecks and record the limitation.
- **Pi live check:** a real Pi conversation requires a configured model. If the
  model is local, load it only after the machine owner explicitly approves that
  load; otherwise record the Pi local-model check as not run and open real chats
  read-only only. The host and its launcher must be able to start without
  loading a model.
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
  `docs/verification/`, with private LAN addresses, ports and the real host
  labels of saved/discovered entries painted out with the surrounding
  background colour, and no PINs, cookies, tokens, serials or real transcripts.
  The v1.3 connection names shown are fixture test-host names (`AgentLAN QA
  DSH`, `AgentLAN QA Pi`); the icon screenshots are carried over from the v1.0
  check. One v1.3 capture still shows Android's `Wireless debugging connected`
  heads-up banner above the app content (system UI, not AgentLAN).
- Release preparation artifacts (the staged release tree, its
  `SHA256SUMS.txt`/file list, clean-build logs, the built
  `AgentLAN-v1.3.apk`/`.sha256`, the v1.2, v1.1 and v1.0 artifacts/records and
  the private signing key/credentials) live under `.local/` and are never
  copied into the release tree. The v1.0 `AgentLAN-v1.0.apk`,
  `AgentLAN-v1.1.apk` and `AgentLAN-v1.2.apk`, their checksums and their
  manifests are kept unchanged; the v1.3 release reuses the same signing key.
- Do not commit `node_modules`, test dumps, captured WebSocket frames with
  real conversation content, screenshots containing a pairing QR or PIN, or
  device logs containing private addresses.
- PIN files are created at runtime with mode `0600`; keep them out of commits,
  archives and backup tooling when sharing the repository.
- When in doubt, reproduce the check in a scratch directory or with a test PIN
  and a fake host instead of using real credentials.
