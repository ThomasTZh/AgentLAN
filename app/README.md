# AgentLAN Android app (`app/`)

Part of [AgentLAN](../README.md) · [Documentation](../docs/README.md) · [Product brief](../docs/product-brief.md)

The phone client, package `dev.agentlan.mobile`: a native, minimal chat client for the AgentLAN host protocol. Kotlin, Jetpack Compose, OkHttp and kotlinx.serialization; no language model on the phone.

## Features

| Area | Behaviour | Details |
| --- | --- | --- |
| Connections | Named LAN hosts by Wi-Fi discovery, LAN address + six-digit PIN, or pairing QR; `/agentlan/v1/info` detects DSH or Pi; actions follow advertised capabilities. | [protocol](../docs/host-protocol.md) |
| Permissions | Android 17+: `ACCESS_LOCAL_NETWORK` rationale, request, denial banner and Settings > Local network recovery; discovery, manual entry, QR pairing and saved-host reconnects are gated on it, and a cold start with saved hosts but no permission lands on Connect with guidance. Android 13+: `NEARBY_WIFI_DEVICES` (`neverForLocation`, no location) for discovery. Android 10-16 needs no local-network permission; manual entry and QR never need nearby. | [install](../docs/install.md#first-run-and-pairing) |
| Keyboard | Opens only when a field is tapped; returning hides the IME and keeps draft, composer and search text; chat lifts above the keyboard (v1.4, needs `WindowInsets.ime`). | [brief](../docs/product-brief.md) |
| Chat list | Title and message search; Rename/Pin/Archive/Delete by capability; offline cache; per-chat drafts; `Working` only while a live run is confirmed (v1.5). | [brief](../docs/product-brief.md) |
| Native chat | Green user bubble (v1.5 `#DCF2E0` light / `#1E3A2B` dark, up to 17/20 width); unlabelled Markdown with per-line code numbers (v1.5.1); a whole plan from a plan-mode tool (`exit_plan_mode`, complete `tool.input.plan` starting with a `#` heading) renders as Markdown at its transcript position and leaves Work details (v1.5.2); one collapsible `Work details` group per turn with live activity or `Completed in <duration>`, `Think` row and 1 dp separator (v1.5), in-flight rows kept across re-entry (v1.5.1, host-side); system cards; real action-row timestamps. | [brief](../docs/product-brief.md) sections 19-24, [theme](../docs/theme.md) sections 7-12 |
| Message actions | Symbols only with exact labels and 48 dp targets; glyphs scale with text size; Copy message/response/code/thought/tool/notice/error, Edit and Retry only where advertised and disabled while busy/offline, Stop in the composer; settled/expanded gating; no invented times. | [v1.1 spec](../docs/v1.1-interaction-spec.md) |
| Scroll and navigation | Opens at newest; positional bottom pinning; icon-only 48 dp `Jump to latest` at about half a viewport; v1.5 bare 36 x 7.5 dp up/down arrows (`Previous` / `Next user message`, 48 dp targets) jump to the previous/next user message top-aligned. | [brief](../docs/product-brief.md) sections 21-22 |
| Work details settings | Compact, Standard, Detailed (default), Verbose; collapse On completion (default) or On next message; collapsing hides member rows and resets expansion. | [v1.1 spec](../docs/v1.1-interaction-spec.md) |
| Delivery ticks | Always visible: two 11 dp checks in a 19 dp pair (3 dp overlap); Accent blue on, Subtle gray off, Error exclamation on failed send; both gray/off without a signal. Pi/local exact (prefill start to first output); DSH/cloud approximation; one of each per run, never downgrade. | [protocol](../docs/host-protocol.md) section 10.5 |
| Composer | `/` autocomplete when the host advertises `autocomplete`: v1.5.1 host order, filter, `name` row and tap/arrow/Enter/Tab insertion, Escape, load/no-match/empty/unavailable states; v1.5.2 adds the host-command group when `hostCommands` is advertised (DSH web labels/order, Pi `compact`; `label` as the row title) and routes a sent `/` line through `session.command` first (`matched: false` falls through to the prompt, success clears the draft and shows a dismissible notice, command/protocol errors keep the draft and attachments); no placeholder; `Expand`/`Collapse` above five visual rows (up to 75% of remaining input height, never below the compact height); attachments only when `images`/`files` are advertised, with percent progress and retry/remove; model and model-driven thinking pickers; harness new-chat defaults; Stop replaces Send; Send disabled offline or with pending/failed uploads; drafts auto-save; no queue, steer or voice. | [protocol](../docs/host-protocol.md), [brief](../docs/product-brief.md) sections 23-24 |
| Approvals and questions | Blocking FIFO sheets: confirm, choice, text, editor, question batches; expiry countdown, inline errors; first answer wins everywhere; pending survives reconnect; offline waiting banner. v1.5 DSH `questionCustomAnswers`: typed answer, multi-select, Skip where allowed, blank-answer Submit gating; Pi option-only. v1.5.2: a DSH plan-review detail marked `detailFormat: "markdown"` renders as Markdown with code Copy/link handling; absent/unknown format stays plain text. | [brief](../docs/product-brief.md) sections 22-24 |
| Agent updates | DSH `agentUpdates`: subagent and Agent Teams records as collapsed, expandable rows with durable text and `Members`/`Tasks`; Pi keeps plain notice cards. | [hosts/dsh/README.md](../hosts/dsh/README.md) |
| Local-file downloads | Host path or `file://` link opens `Download file?`; Cancel makes no request; Download streams through `fileDownload` into Android Downloads (MediaStore) with progress, duplicate-name numbering, unicode/spaces and large files; explicit missing/invalid/offline/unsupported states; http(s) links open externally. | [security](../docs/security.md) section 5.2 |
| Alerts and background | One foreground service watches connections with alerts on and a saved PIN; channels Approvals and questions (high), Finished runs, Errors, low Alert service; private notifications show connection + chat, kind and a 120-character one-line preview, never PINs, cookies, tokens or transcripts; only `alerts.watch` is sent; tap opens the exact chat; ledger withdraws all notifications; v1.5 viewing a chat clears its own; Recents or `Stop AgentLAN` stops all, Back/Home do not. | [security](../docs/security.md) section 3.6 |
| Settings | Appearance (theme; v1.4 text size Small default / Normal / Large, `settings.json` `textSize`), Chat display, Notifications, Local network, Nearby devices, Alerts, read-only Sandbox permissions (live, no edit control; Pi `Not supported by this host`), Background, Battery; device-local, never sent. | [brief](../docs/product-brief.md) |
| Theme and icon | Dual-mode v1.1 palette; v1.2-v1.5.1 mappings in [theme](../docs/theme.md) (v1.5.1 and v1.5.2 add no tokens; v1.5.2 section 12 records the plan/command reuse); Body AAA, light Muted `#80868B` only for code line numbers/comments. Icon unchanged from v1.0: dark-surface lazy robot with white-alpha monochrome layer for Android 13+ themed icons; light alternative not wired. | [theme](../docs/theme.md), [assets/icon/README.md](../assets/icon/README.md) |
| Offline | Read-only private cache; drafts persist; Send disabled; nothing auto-sent; reconnect refreshes list and visible chat. | |

## Build, install and test

```sh
source scripts/env.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

| Item | Value |
| --- | --- |
| Outputs | `app/build/outputs/apk/debug/app-debug.apk` and `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` |
| Version | 1.5.2 (`versionCode` 9), minSdk 29, targetSdk 37, compileSdk 37, label AgentLAN |
| Requirements | JDK 17, Android SDK platform 37, build-tools 36.0.0; Gradle 9.6.0 via the included wrapper |
| Release build | `:app:assembleRelease` signs when the four `AGENTLAN_RELEASE_*` variables are set ([Release build](../docs/install.md#release-build)); unsigned otherwise |
| Release asset | Latest published: `AgentLAN-v1.5.2.apk` (32,855,766 bytes; SHA-256 `ce32c55b7ddbcf40d3993b89ffdd4610470cbf7ab4583918b527a3d09eb4bef7`); v1.5.1-v1.0 assets remain on their releases |
| Tests | v1.5.2: 765 JVM tests in 65 classes, 0 failures; 416 Node tests; lint 0 errors (26 warnings, 2 hints); `OK (281 tests)` in 30 instrumented Compose classes on the ASUS Android 15 phone; the signed release APK passed signature, `zipalign`, badging, checksum and the v1.5.1-release → v1.5.2-release in-place update; commands and the wireless-serial caveat in [docs/testing.md](../docs/testing.md) |

Host installation and Android version details are in [docs/install.md](../docs/install.md); test results and the wireless-serial caveat are in [docs/testing.md](../docs/testing.md).

## Security and privacy

- The LAN policy rejects public and overlay/CGNAT addresses before any request; connections are re-validated when loaded.
- PINs are sealed with an Android Keystore AES-GCM key in app-private preferences; app backup is disabled. The session cookie is kept in memory only and re-obtained with the stored PIN after a host restart.
- Cleartext HTTP/WebSocket is intentional because the v1 LAN protocol has no TLS; use on a trusted network. Full model: [docs/security.md](../docs/security.md).

## Licences

Original AgentLAN code (Kotlin sources, resources, icons) is MIT-licensed; see [LICENSE](../LICENSE). Android libraries and test dependencies are attributed in [THIRD_PARTY.md](../THIRD_PARTY.md).
