# Third-party notices

This file records the third-party software that AgentLAN uses or interacts
with and their licences. AgentLAN's original files are MIT-licensed (see
`LICENSE`); third-party components remain under their own licences. The Gradle
wrapper files included for reproducible builds (`gradlew`, `gradlew.bat` and
`gradle/wrapper/gradle-wrapper.jar`) are third-party build tooling under the
Apache License 2.0 and are covered by the build-tooling entry below, not by the
MIT licence.

AgentLAN is not affiliated with, endorsed by or sponsored by DeepSeek, the Pi
project, or any other upstream project named here.

## 1. Separate programs that AgentLAN talks to (not distributed with AgentLAN)

AgentLAN's host adapters connect to a harness that the user installs and runs
separately. The harness is not bundled, copied or modified by this repository.

### Pi coding agent

| Item | Value |
| --- | --- |
| Name | Pi coding agent (npm package `@earendil-works/pi-coding-agent`) |
| Version used for development and verification | 1.4.0 |
| Upstream | https://github.com/earendil-works/pi (project site: https://pi.dev) |
| Author | Mario Zechner |
| Licence | MIT |
| Relationship to AgentLAN | Required only for the Pi host. `hosts/pi` launches `pi --mode rpc` as a child process and talks to its public RPC/event protocol; Pi's source code is not copied or bundled in this repository. |
| Attribution | Pi is Copyright (c) Mario Zechner and contributors, MIT-licensed. See the upstream `LICENSE` file in the `@earendil-works/pi-coding-agent` package for the full licence text. |

The Pi host interacts with Pi's model providers only through the user's own Pi
configuration. AgentLAN does not include any Pi models, model weights or
provider credentials.

### DeepSeek Harness (DSH)

DeepSeek Harness (DSH) is a separate application that the user installs and
runs. The DSH host adapter (`hosts/dsh`) integrates with DSH's own host
services and keeps the DSH web UI; DSH itself is not bundled or redistributed
by AgentLAN. Version used for the v1.6 update: DSH `0.4.0-rc.2`. Check the DSH
distribution for its own licence and terms.

### Node.js

The shared toolkit and Pi host run on Node.js 22 or newer; the DSH 0.4 host
requires Node.js `^24.22.3 || >=26.13.1` (DSH's own runtime requirement).
Node.js is a prerequisite installed by the user in this repository's setup; it
is not redistributed here. Node.js is MIT-licensed and includes its own
third-party notices in the Node distribution.

## 2. Third-party code adapted or vendored into AgentLAN

No third-party source code is adapted or vendored in AgentLAN v1.

The v1 hosts (`hosts/shared`, `hosts/dsh`, `hosts/pi`) are original code. The
Android app (`app/`) is an original native Jetpack Compose client. The Pi host
talks directly to `pi --mode rpc`; it does not use the earlier `pi-rpc-web`
extension and copies no code from it or from any earlier separate application.
The Pi desktop web client (`hosts/pi/web/`), its
zero-dependency QR encoder (`hosts/pi/src/qr.js`) and the Pi launcher scripts
and desktop entry (`hosts/pi/scripts/`, `hosts/pi/launcher/`) are original code
and assets; no third-party JavaScript, QR library or desktop entry is copied
into the repository.

### pi-rpc-web (checked, not used)

| Item | Value |
| --- | --- |
| Upstream | https://github.com/tohlh/pi-rpc-web |
| Version checked for reference | 0.1.1, commit `f8a1ba42d23e88ebcd6d44e8352e79ad4cdf4df6` |
| Licence | MIT |
| Status in AgentLAN v1 | **Not adapted, not vendored, not required.** No source files, UI assets or build inputs from pi-rpc-web are present in this repository or used by the Pi host. |

If a future version of AgentLAN adapts or vendors pi-rpc-web, add its MIT
licence text, copyright line (from the upstream `LICENSE` file) and a
provenance record to this file before distribution.

## 3. Node.js dependencies of the hosts

The host packages are designed to have **no third-party npm dependencies**:

| Package | Location | Third-party dependencies |
| --- | --- | --- |
| `@agentlan/host-shared` | `hosts/shared` | None. Uses Node.js built-in modules only (`node:http`, `node:crypto`, `node:fs`, `node:dgram`, `node:os`, `node:path`, etc.). |
| `@agentlan/host-pi` | `hosts/pi` | None. Uses Node.js built-ins and `hosts/shared`. |
| `@agentlan/dsh-host` | `hosts/dsh` | No third-party npm dependencies; it runs inside DSH and uses DSH host services plus `hosts/shared`. |

There is no `package-lock.json` or `node_modules` requirement for the hosts.
Tests use the built-in `node:test` runner. `test-support/harness.js` is original
test code, not a third-party package.

## 4. Android libraries

The Android app resolves its libraries from Google Maven and Maven Central at
build time through the Gradle wrapper. They are not copied into this
repository. Versions are pinned in `gradle/libs.versions.toml`.

### Shipped in the app (runtime dependencies)

| Component | Version | Licence | Upstream |
| --- | --- | --- | --- |
| Jetpack Compose BOM: `androidx.compose.ui:ui`, `androidx.compose.foundation:foundation`, `androidx.compose.material3:material3`, `androidx.compose.material:material-icons-core` | BOM `2025.08.00` | Apache License 2.0 | https://developer.android.com/jetpack/androidx/releases/compose |
| `androidx.activity:activity-compose` | 1.12.0 | Apache License 2.0 | https://developer.android.com/jetpack/androidx/releases/activity |
| `androidx.lifecycle:lifecycle-runtime-compose`, `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.9.4 | Apache License 2.0 | https://developer.android.com/jetpack/androidx/releases/lifecycle |
| `androidx.core:core-ktx` | 1.17.0 | Apache License 2.0 | https://developer.android.com/jetpack/androidx/releases/core |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.10.2 | Apache License 2.0 | https://github.com/Kotlin/kotlinx.coroutines |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.9.0 | Apache License 2.0 | https://github.com/Kotlin/kotlinx.serialization |
| `com.squareup.okhttp3:okhttp` (HTTP/WebSocket client) and its transitive `com.squareup.okio` dependency | 4.12.0 (Okio resolved transitively) | Apache License 2.0 | https://lysine.dev/okhttp/ , https://lysine.dev/okio/ |
| AndroidX Camera: `androidx.camera:camera-camera2`, `androidx.camera:camera-lifecycle`, `androidx.camera:camera-view` | 1.6.2 | Apache License 2.0 | https://developer.android.com/jetpack/androidx/releases/camera |
| ZXing core (`com.google.zxing:core`, QR scanning) | 3.5.4 | Apache License 2.0 | https://github.com/zxing/zxing |
| Kotlin standard library (`org.jetbrains.kotlin:kotlin-stdlib`, resolved from the Kotlin plugin) | 2.4.20 | Apache License 2.0 | https://kotlinlang.org/ |

### Test and debug-only dependencies (not part of release app code)

| Component | Version | Licence | Use |
| --- | --- | --- | --- |
| `junit:junit` | 4.13.2 | Eclipse Public License 1.0 | JVM unit tests |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.10.2 | Apache License 2.0 | Coroutine tests |
| `com.squareup.okhttp3:mockwebserver` | 4.12.0 | Apache License 2.0 | HTTP/WebSocket test server |
| `androidx.compose.ui:ui-test-junit4` (Compose BOM) | BOM `2025.08.00` | Apache License 2.0 | Instrumented Compose UI tests |
| `androidx.compose.ui:ui-test-manifest` (debug implementation only) | BOM `2025.08.00` | Apache License 2.0 | Instrumented Compose UI test manifest |
| `androidx.test.ext:junit` | 1.3.0 | Apache License 2.0 | Instrumented test JUnit support |
| `androidx.test:runner` | 1.7.0 | Apache License 2.0 | Instrumentation runner (`androidx.test.runner.AndroidJUnitRunner`) for instrumented Compose UI tests |
| `androidx.test:core` | 1.7.0 | Apache License 2.0 | Instrumented test core APIs |
| `com.google.zxing:core` (test classpath) | 3.5.4 | Apache License 2.0 | Unit tests for QR parsing |

### Build tooling (not shipped in the app APK)

| Component | Version | Licence | Notes |
| --- | --- | --- | --- |
| Gradle and the Gradle wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) | 9.6.0 | Apache License 2.0 | The wrapper script, properties, `gradle-wrapper.jar` and the Gradle distribution's `LICENSE` and `NOTICE` files (in `gradle/wrapper/`) are included so the build is reproducible; the wrapper is third-party tooling and is not covered by the MIT licence in `LICENSE`. |
| Android Gradle Plugin (`com.android.application`) | 9.4.0 | Apache License 2.0 | Build-time only. |
| Kotlin Gradle plugin and Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`) | 2.4.20 | Apache License 2.0 | Build-time only. |
| Kotlin serialization Gradle plugin (`org.jetbrains.kotlin.plugin.serialization`) | 2.4.20 | Apache License 2.0 | Build-time only. |

The Gradle wrapper's Apache License 2.0 text and NOTICE are bundled in
`gradle/wrapper/LICENSE` and `gradle/wrapper/NOTICE`. The Apache License 2.0
text is also at https://www.apache.org/licenses/LICENSE-2.0 and the Eclipse
Public License 1.0 text at https://www.eclipse.org/legal/epl-v10.html. Full
licence and NOTICE files for each Android artifact are included in the
artifacts that Gradle resolves from Google Maven and Maven Central; rebuild or
inspect the Gradle cache to retrieve them. Transitive dependencies of the
listed libraries (for example AndroidX annotation, collection and lifecycle
runtime modules, and Kotlin stdlib) are resolved by Gradle under their own
Apache-2.0 (or otherwise stated) licences.

## 5. AgentLAN assets

The AgentLAN name, launcher icon, colour resources and written documentation
are original to this project and contain no DSH or Pi branding and no
third-party artwork or logos.

The launcher icon is an original, single-colour line-art glyph of a lazy robot
reclining on a sofa. The source glyph (white line art on black) was generated
locally for this project from a text prompt with the local Qwen Image 2.1
Turbo model (Sakura Qwen Image 2.1 Turbo deployment; no reference images,
stock images, character art, logos, watermarks or UI copy were used) and then
converted deterministically with Pillow into Android adaptive-icon layers in
two surface variants: a dark-surface default (mint `#57c896` glyph on
`#0b1a14`) and a light-surface alternative (dark-green `#082a1c` on
`#e8eee9`). The app ships the dark-surface variant and the white-alpha
`<monochrome>` layer used by Android 13+ themed icons; the light-surface set
is an alternative asset in `assets/icon/monochrome/light/` and is not wired
(Android does not switch app icons with the system theme). It is not a copy of
third-party character art. The source glyph, both variant sets, density
exports, previews, the generation record and asset hashes are in
[`assets/icon/`](assets/icon/); the app's adaptive icon is wired through
`app/src/main/res/drawable-v26/ic_launcher_agentlan.xml` with foreground,
background and monochrome PNG layers in
`app/src/main/res/drawable-*/ic_launcher_agentlan_*.png`. The small
notification status glyph (`app/src/main/res/drawable/ic_stat_agentlan.xml`) is
an original vector asset.

The image model used to generate the source glyph is not distributed with
AgentLAN and no model weights or image-gen configuration are included. The
model (`Qwen/Qwen-Image-2.1-Turbo`; local deployment derived from
`webmp3/Sakura-Qwen-Image-2.1-Turbo-Uncensored-GGUF`, revision
`583e2bf97f2df7b6e194df07a2f4d8185d7989c1`) remains available under its own
Qwen Research License separately from this repository. The generated source
glyph and its derivatives are released with AgentLAN under the project MIT
licence, as recorded in `LICENSE`.

## 6. Reporting and changes

If a dependency changes or a new third-party component is added, update this
file in the same change. When a component is redistributed (vendored), include
its full licence text and copyright line here, and keep the upstream version
and source recorded. When a component is only a runtime prerequisite installed
by the user (Pi, DSH, Node.js), keep the attribution, version tested and
licence reference above and do not copy its files into this repository.
