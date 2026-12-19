# Installing and running AgentLAN

This guide covers the reproduction environment, how to run the shared host
toolkit, how to install and run the DSH and Pi hosts, how to build and install
the Android app, how to pair a phone, and how to stop and uninstall each part.

Commands that change your system or your DSH/Pi configuration are written to be
run by you, deliberately. Nothing in the automated test suites restarts DSH,
installs a plugin, edits your Pi configuration or loads a language model.

## 1. Reproduction environment

What was used to develop and verify v1:

| Part | Requirement | Verified with |
| --- | --- | --- |
| Hosts (shared, DSH, Pi) | Node.js 22 or newer; no third-party npm dependencies; no `npm install` | Node.js 22.22.2 on Linux |
| Android build | JDK 17; Android SDK platform 37 (`compileSdk = 37`); build-tools `36.0.0`; network access on first Gradle run | Temurin 17.0.20.1; Gradle 9.6.0 (wrapper); platform `android-37.0`, build-tools `36.0.0` |
| Android device | Android 10+ (`minSdk = 29`); camera optional for QR scanning and camera attachments | Testing phone (Android 15 / API 35) when device verification is recorded |
| DSH host | Installed DSH with the `web` profile; the AgentLAN DSH helper installed into that profile | See [`hosts/dsh/README.md`](../hosts/dsh/README.md) |
| Pi host | The Pi coding agent (`pi`) installed and on `PATH` (or passed with `--pi-bin`), tested with Pi 1.4.0; a model configured in Pi only for real conversations | Pi 1.4.0 |
| Network | Phone and computer on the same private LAN/Wi-Fi; multicast working for mDNS discovery (typed address does not need it) | Private LAN |

The examples use a bash-compatible shell. The hosts use POSIX file modes for
PIN and upload files (`0600`/`0700`), so Linux, macOS and other POSIX-like
systems are the natural targets. Node.js 22 and `pi`/DSH are runtime
prerequisites; they are not bundled in this repository (see
[`THIRD_PARTY.md`](../THIRD_PARTY.md)).

## 2. Shared host toolkit (`hosts/shared`)

There is nothing to install. The package has no dependencies and no build
step.

```sh
cd hosts/shared
node --test
```

Uninstall by deleting the repository checkout (there are no system files,
services or packages installed by the shared toolkit).

For the full test story, see [docs/testing.md](testing.md).

## 3. DSH host setup

The DSH host is the `@agentlan/dsh-host` helper plugin in
[`hosts/dsh`](../hosts/dsh). It is a DSH plugin loaded into the DSH `web`
profile. The helper runs inside the `dsh web` process and starts the AgentLAN
protocol listener; it is not a separate daemon.

### What it exposes

- AgentLAN protocol on port **3083** by default (change with the plugin row or
  `AGENTLAN_DSH_PORT`). The same port serves the HTTP API and the WebSocket
  endpoint, and the loopback-only pairing page at
  `http://127.0.0.1:3083/pair`.
- The DSH sessions, history, prompts, runs, approvals and questions,
  workspaces, model and thinking catalogs, and uploads through the AgentLAN
  protocol. The DSH web UI stays in place and usable on the desktop; the phone
  renders native chat and never embeds the DSH web UI.
- mDNS `_agentlan._tcp` advertisement with `harness=dsh` and the host display
  name, PIN login and the usual peer guard and rate limits.
- PIN file: `~/.config/agentlan/dsh/pin` (mode `0600`), created on first start
  and printed on the DSH console and the pairing page. Helper data and staged
  uploads live under `~/.config/agentlan/dsh/`.
- Capabilities (see [`hosts/dsh/README.md`](../hosts/dsh/README.md) for the
  exact table of your installed helper version): rename, pin, archive, search,
  create, browse, model and thinking pickers (catalog-dependent), images and
  files (when the DSH services exist), stop, alerts and live follow are
  advertised. `interactions` is advertised for approvals and questions (it is
  gated `false` only when the DSH Cordis interaction seam is unavailable).
  Delivery ticks are off (they are Pi-only). DSH host services expose no
  permanent session deletion and no message edit/retry seam, so the helper does
  not advertise `delete`, `editMessage` or `retryMessage`; archive hides a
  chat. Search and folder browsing fall back to a bounded host-side
  implementation when DSH's own query/picker service is unavailable (see
  `hosts/dsh/README.md`).

### Install the helper

The helper is installed into a DSH `web` profile. It requires a working DSH
installation with a `web` profile and `pnpm` available (the profile manages
plugins as a pnpm workspace). From the AgentLAN checkout, run:

```sh
bash hosts/dsh/scripts/install-into-profile.sh
```

`DSH_HOME` (default `~/.dsh`) and `DSH_PROFILE` (default `web`) override the
target. The script symlinks `hosts/dsh` into
`$DSH_HOME/local-plugins/agentlan-dsh-host`, runs `pnpm add -w link:...` in the
profile directory, and appends the `- insert:` row for `@agentlan/dsh-host`
(port 3083) to `$DSH_HOME/profiles/web/cordis.patch.yml` if it is absent. It
does not restart DSH.

The equivalent manual steps (from
[`hosts/dsh/README.md`](../hosts/dsh/README.md)) are:

```sh
DSH_HOME="${DSH_HOME:-$HOME/.dsh}"
PROFILE_DIR="$DSH_HOME/profiles/web"

# 1. Link the plugin package into the DSH local plugins directory.
mkdir -p "$DSH_HOME/local-plugins"
ln -sfn "$PWD/hosts/dsh" "$DSH_HOME/local-plugins/agentlan-dsh-host"

# 2. Add the linked package to the web profile (pnpm workspace add).
(cd "$PROFILE_DIR" && pnpm add -w "link:$DSH_HOME/local-plugins/agentlan-dsh-host")

# 3. Add the plugin row to the profile patch: copy the insert block from
#    hosts/dsh/cordis.patch.yml into $PROFILE_DIR/cordis.patch.yml if it is
#    not already present:
#      - insert:
#          - id: agentlan-dsh-host
#            name: '@agentlan/dsh-host'
#            config:
#              port: 3083
```

Installing writes under `~/.dsh` and activates with the profile's live patch
reload (`patchReload: live`) or at the next `dsh --profile web` start. A running
`dsh web` may pick the row up immediately; if it does not, the helper becomes
active the next time DSH starts. A DSH restart ends active DSH sessions and
runs, so do not restart a running `dsh web` just to install the helper when a
session you care about is active. The helper uses DSH host services in-process
and needs no DSH API token or separate network service.

Verify from the computer (the PIN is read from its file, not echoed by the
check):

```sh
curl -s http://127.0.0.1:3083/agentlan/v1/info
PIN=$(tr -d '\r\n' < "$HOME/.config/agentlan/dsh/pin")
curl -s -X POST http://127.0.0.1:3083/agentlan/v1/login \
  -H 'Content-Type: application/json' -d "{\"pin\":\"$PIN\"}" -i | head -1
```

Open `http://127.0.0.1:3083/pair` on the computer (loopback only). The page
shows the host name, harness, LAN address/port rows, PIN, the
`agentlan://pair?...` pairing URI (the QR payload) and the QR fields (`host`,
`port`, `pin`, `harness`, `name`). The DSH host does not render a QR bitmap;
the same pairing information is printed to the DSH console when the helper
starts.

Configuration lives in the plugin row in `$PROFILE_DIR/cordis.patch.yml`:

| Key | Default | Meaning |
| --- | --- | --- |
| `port` | `3083` | AgentLAN HTTP/WebSocket port. |
| `bind` | `0.0.0.0` | Listen address; the peer guard still rejects non-LAN peers. |
| `name` | host name | Display name in mDNS, `hello` and the pairing page. |
| `pinFile` | `~/.config/agentlan/dsh/pin` | Six-digit PIN file (mode `0600`). |
| `dataDir` | `~/.config/agentlan/dsh` | Helper data; `uploads/` holds staged images for prompts. |
| `roots` | `[home]` | Folders allowed for `workspace.browse` and new workspaces; existing DSH workspaces are always listed. |
| `pairingPage` | `true` | Serve the loopback pairing page at `/pair`. |
| `printPairing` | `true` | Print pairing information (including the PIN) to the DSH console on start. Logs stay redacted. |
| `mdns` | `true` | Advertise `_agentlan._tcp`. |
| `capabilities` | `{}` | Capability overrides (booleans); catalog-dependent flags still follow the catalog. |
| `logLevel` | `info` | `debug`, `info`, `warn`, `error` or `silent` for the AgentLAN logger. |
| `httpRateLimit`, `upload`, `allowLoopback` | shared defaults | Per-IP HTTP/upgrade limit, upload limits, loopback peer acceptance. |

Environment overrides: `AGENTLAN_DSH_PORT`, `AGENTLAN_DSH_BIND`,
`AGENTLAN_DSH_NAME`, `AGENTLAN_DSH_PIN_FILE`, `AGENTLAN_DSH_DATA_DIR`. The
default bind address is `0.0.0.0` so phones on the LAN can connect; set `bind`
to `127.0.0.1` if you want the helper reachable only from the computer.

### Run, stop, uninstall

- **Run:** started automatically by `dsh web` (`dsh --profile web`) when the
  profile containing the plugin row is loaded. There is no separate daemon.
- **Stop:** stop the DSH web process, or remove the helper row and let the
  profile's patch reload unload it. Stopping sends the mDNS goodbye and closes
  WebSockets with code `1001`. A restart loses the host's in-memory session
  cookies and any live runs; the helper never restarts DSH itself.
- **Uninstall:** remove the helper row from `$PROFILE_DIR/cordis.patch.yml`,
  then run:

```sh
DSH_HOME="${DSH_HOME:-$HOME/.dsh}"
PROFILE_DIR="$DSH_HOME/profiles/web"
(cd "$PROFILE_DIR" && pnpm remove -w @agentlan/dsh-host)
rm -f "$DSH_HOME/local-plugins/agentlan-dsh-host"
# Optional: remove the helper's PIN and staged uploads.
rm -rf "$HOME/.config/agentlan/dsh"
```

The helper does not modify DSH settings, sessions or the DSH web UI; removing
it leaves DSH sessions intact.

## 4. Pi host setup

The Pi host in [`hosts/pi`](../hosts/pi) owns live Pi sessions and exposes
them over the AgentLAN protocol. It runs one `pi --mode rpc` child per live
session, multiplexes the phone and the computer desktop page onto that child,
stops idle children and resumes them later. It speaks Pi's public RPC/event
protocol directly; it does not use the separate `pi-rpc-web` extension. A
standalone Pi terminal session is not live-followed.

### Run

From the repository root:

```sh
node hosts/pi/src/cli.js
```

The default is port **7691**, bound to `0.0.0.0` so LAN devices can connect.
The host prints its address and PIN at startup. Supported flags (from the Pi
host CLI and package README):

| Flag | Default | Meaning |
| --- | --- | --- |
| `--port <n>` | `7691` | AgentLAN host port. |
| `--host <addr>` | `0.0.0.0` | Bind address. Use `127.0.0.1` for computer-only access. |
| `--name <text>` | host name | Display name in `/info`, `hello` and mDNS. |
| `--pin-file <path>` | `~/.config/agentlan/pi/pin` | Six-digit PIN file (mode `0600`). |
| `--session-dir <path>` | `$PI_CODING_AGENT_SESSION_DIR`, else `<PI_CODING_AGENT_DIR or ~/.pi/agent>/sessions` | Explicit Pi session store the host scans and resumes from. |
| `--root <path>` | home directory | Allowed workspace root; repeat to allow more roots. |
| `--pi-bin <path>` | `PI_BIN` or `pi` on `PATH` | Pi executable spawned in RPC mode. |
| `--runtime-dir <dir>` | unset; launcher scripts use `~/.config/agentlan/pi/run` | Write `host.json` (PID, port, loopback URL, PIN; mode `0600`) for launchers and status scripts. |
| `--idle-ms <ms>` | `300000` (5 minutes); `0` disables | Idle time before a live Pi child is stopped; it is resumed on the next request. |
| `--no-mdns` | mDNS enabled | Disable the mDNS advertiser. |
| `--no-banner` | banner printed | Do not print the startup pairing banner. |
| `--log-level <level>` | `info` | Logger level (`debug`, `info`, `warn`, `error`, `silent`). |
| `--help`, `--version` | | Show the help text or the host version. |

Environment overrides: `AGENTLAN_PI_PORT`, `AGENTLAN_PI_HOST`,
`AGENTLAN_PI_NAME`, `AGENTLAN_PI_PIN_FILE`, `AGENTLAN_PI_SESSION_DIR`,
`AGENTLAN_PI_IDLE_MS`, `AGENTLAN_PI_ROOTS` (path-separator list),
`AGENTLAN_PI_RUNTIME_DIR`, `PI_BIN`; `PI_CODING_AGENT_SESSION_DIR` and
`PI_CODING_AGENT_DIR` affect the default session directory.

Requirements: Node.js 22+, the Pi coding agent (`pi`, tested with 1.4.0) on
`PATH` or `--pi-bin`, and a model configured in Pi for a real conversation. The
host starts without loading a model; a model is started by Pi when a prompt
runs. The host does not edit your Pi configuration or the standalone Pi
terminal's session list. Pi sessions created or resumed through the host live
in the host-owned session flow; files are stored by Pi in its session store.

### Desktop page, pairing and launcher

On the same port, the Pi host serves a full loopback-only desktop web client
and pairing page at `http://127.0.0.1:7691/` (also `/pairing` and
`/index.html`). It uses the same AgentLAN WebSocket protocol as the phone, so
a run started there appears on the phone and vice versa:

- Session list and title/message search; New chat asks for a workspace (known
  workspaces plus folder browse); streaming assistant/thinking/tool cards,
  delivery ticks, model and thinking pickers, prompt and Stop; blocking
  approval/question sheets for `confirm`, `choice`, `text`, `editor` and
  `questions`.
- Pairing information: six-digit PIN, `agentlan://pair?...&harness=pi` URI(s),
  detected LAN addresses and an inline SVG QR code for the pairing URI. The QR
  encoder (`hosts/pi/src/qr.js`) is original zero-dependency byte-mode code
  (ECC L, versions 1-10); if a display name makes the URI too long, the QR
  uses the URI without the optional `name` parameter.
- Static assets are served at `/desktop/app.js`, `/desktop/client.js` and
  `/desktop/app.css` from `hosts/pi/web/`. Page and asset routes are
  loopback-only: non-loopback peers get `403` without the PIN or JavaScript,
  with a strict same-origin Content Security Policy and no inline scripts.
- The PIN is printed in the startup console banner; `--no-banner` suppresses
  it (the launcher uses that so logs never contain the PIN). The standalone Pi
  terminal is not live-followed: only sessions owned/opened under the AgentLAN
  Pi host appear live.

See [`hosts/pi/README.md`](../hosts/pi/README.md) for the desktop client and
launcher details.

### Stop and uninstall

- **Stop:** press Ctrl+C in the terminal running the host (the host closes its
  Pi children and sends the mDNS goodbye), or run
  `bash hosts/pi/scripts/stop.sh` for a background host started by the
  launcher. `bash hosts/pi/scripts/status.sh` reports running/stopped state
  (exit `0` running, `3` stopped).
- **Uninstall:** `bash hosts/pi/launcher/install.sh uninstall` removes the menu
  and desktop entries; stop the host, then delete the `hosts/pi` directory (or
  the checkout). Remove `~/.config/agentlan/pi/` to delete the PIN, runtime
  state and host data. Pi's own session files and configuration stay where Pi
  keeps them.

## 5. Launcher (Pi host)

The Pi host includes a desktop launcher. It starts the host and opens the
loopback desktop page without loading a model, and stops the host when the
terminal/window closes or on Ctrl+C/SIGTERM. It is installed per user and does
not modify existing desktop entries.

Install, inspect and remove it from the repository root:

```sh
bash hosts/pi/launcher/install.sh            # install the "AgentLAN Pi" entry
bash hosts/pi/launcher/install.sh status     # show installed/menu/desktop paths
bash hosts/pi/launcher/install.sh uninstall  # remove menu + desktop entries
```

- The desktop entry is named `AgentLAN Pi`; the installer writes
  `$XDG_DATA_HOME/applications/agentlan-pi.desktop` (default
  `~/.local/share/applications/agentlan-pi.desktop`) and links it as
  `~/Desktop/AgentLAN Pi.desktop` (`xdg-user-dir DESKTOP`; override with
  `AGENTLAN_PI_DESKTOP_DIR`).
- The generated entry uses this checkout's absolute path and a detected
  terminal (`konsole`, `x-terminal-emulator`, `xfce4-terminal`, `xterm`,
  `gnome-terminal`; override `AGENTLAN_PI_TERMINAL`). Rerun the installer after
  moving the repository. No root access is needed.
- Launching **AgentLAN Pi** runs `hosts/pi/scripts/agentlan-pi-live.sh`: it
  starts the host through `serve.sh`, prints the page URL and pairing info,
  opens the page in the browser (`--no-browser` only prints it), and stops the
  host on Ctrl+C, window close or SIGTERM. A second launch reports the running
  host and opens the page without starting another host.
- `hosts/pi/scripts/serve.sh` starts the host in the background
  (`--no-banner`, with the runtime directory), passes host options through and
  exits `3` if already running; `stop.sh` stops the recorded host and removes
  `host.json`; `status.sh` reports running/stopped state (exit `0`/`3`);
  `common.sh` holds the shared path/JSON/PIN helpers.
- Runtime state lives in `~/.config/agentlan/pi/run` (override
  `AGENTLAN_PI_RUNTIME_DIR`): `host.json` (mode `0600` in a `0700` directory)
  holds the PID, port, loopback URL, PIN, name/version, LAN addresses and
  pairing URIs; `host.out.log` and `host.err.log` are mode `0600` and never
  contain the PIN. `host.json` is removed on graceful shutdown and by
  `stop.sh`; stale state is handled.
- The launcher starts the host without loading a model (the Pi catalog probe
  uses control commands only; a Pi child is spawned only when a chat is
  prompted). A standalone Pi terminal session is not live-followed.

The DSH helper has no launcher: it is loaded by DSH when the DSH web profile
starts.

## 6. Android app

### Build

From the repository root:

```sh
source scripts/env.sh
./gradlew :app:assembleDebug
```

`scripts/env.sh` is a bash helper that keeps Gradle, JDK and SDK cache writes
inside the repository's `.local/` directory (gitignored) and sets
`GRADLE_USER_HOME`, `XDG_DATA_HOME`, `ANDROID_USER_HOME`, `ANDROID_HOME` and
`JAVA_HOME` when they are not already set. It expects JDK 17 and an Android SDK
with platform 37 and build-tools 36.0.0. If your JDK or SDK are installed
elsewhere, export them first:

```sh
export JAVA_HOME="$HOME/jdk-17"
export ANDROID_HOME="$HOME/Android/Sdk"
source scripts/env.sh
./gradlew :app:assembleDebug
```

(`gradle.properties` sets `org.gradle.java.installations.auto-download=false`, so
the build does not download a JDK for you.) The first build downloads Gradle
9.6.0 and the pinned Android dependencies from Google Maven and Maven Central;
see [`THIRD_PARTY.md`](../THIRD_PARTY.md) for the library list.

Output: `app/build/outputs/apk/debug/app-debug.apk` (application id
`dev.agentlan.mobile`, label **AgentLAN**, versionName `1.0`, versionCode 2,
minSdk 29, targetSdk 36).

### Install and uninstall

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

`adb` comes from the Android SDK's `platform-tools`; `scripts/env.sh` puts it
on `PATH`. Enable developer options and USB debugging (or wireless debugging
with `adb pair`/`adb connect` per your device) before installing. The debug APK
is the verified artifact; no Play Store release is part of v1.

Uninstall:

```sh
adb uninstall dev.agentlan.mobile
```

Uninstalling removes the app and its private data, including sealed PINs,
cached transcripts and drafts. The host's memory-only sessions remain until the
host restarts or expires them; rotate the PIN on the host if the device should
lose access permanently.

### Release build

The app version is **1.0** (`versionCode` 2). A tagged release publishes a
signed APK as a GitHub Release asset named `AgentLAN-v1.0.apk` with an
`AgentLAN-v1.0.apk.sha256` checksum file. Build it from source with:

```sh
source scripts/env.sh
export AGENTLAN_RELEASE_STORE_FILE=/path/outside/the/repository/agentlan-release.jks
export AGENTLAN_RELEASE_STORE_PASSWORD=...   # do not commit or paste into a repository file
export AGENTLAN_RELEASE_KEY_ALIAS=agentlan-release
export AGENTLAN_RELEASE_KEY_PASSWORD=...
./gradlew :app:assembleRelease
```

`assembleRelease` writes `app/build/outputs/apk/release/app-release.apk`
(non-debuggable, minification off). The release signing configuration in
`app/build.gradle.kts` reads the four `AGENTLAN_RELEASE_*` environment
variables and signs only when all four are present; without them the release
APK is unsigned. Keep the keystore and its passwords outside the repository and
never commit them. If the key is lost, future APKs signed with a different key
cannot install as updates over this build, and users have to uninstall first.
Verify the output before distributing it:

```sh
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
zipalign -c -v 4 app/build/outputs/apk/release/app-release.apk
```

The debug APK is the artifact exercised by the automated suites; the release
APK is built from the same source and signed with the release key. The app
icon is the monochrome lazy-robot adaptive icon: the dark-surface variant
(mint `#57c896` glyph on `#0b1a14`) is wired into the app, with the
white-alpha themed-icon layer for Android 13+. The light-surface alternative
(`#082a1c` on `#e8eee9`) is kept in `assets/icon/monochrome/light/` and is not
wired, because Android does not switch app icons with the system theme. The
theme tokens are in [theme.md](theme.md) and the launcher icon provenance is in
[assets/icon/README.md](../assets/icon/README.md).

### First run and pairing

1. Open **AgentLAN** on the phone. With no saved connections the connect
   screen opens; otherwise the chat list of the last-used connection opens.
2. Start the host (DSH or Pi) on the computer and note the address and
   six-digit PIN from its console or loopback pairing page.
3. On the same Wi-Fi, add the connection:
   - **Wi-Fi discovery:** choose the discovered host; the app fetches
     `/agentlan/v1/info` to detect `dsh` or `pi` and the display name.
   - **Address and PIN:** type the LAN address and port (`3083` for DSH, `7691`
     for Pi) and the PIN. The app rejects public and overlay addresses before
     any request. Pi users enter port 7691 explicitly if it is not the default
     shown by the host.
   - **Pairing QR:** scan the Pi desktop page's inline QR, or a QR made from
     the `agentlan://pair?...` URI that both pairing pages show (the DSH
     pairing page shows the URI and QR fields without drawing a QR bitmap). The
     app validates the URI and applies its LAN address policy before creating
     the connection.
4. The PIN is sealed in Android Keystore-backed storage. The session cookie is
   kept in memory and re-obtained from the sealed PIN after a host restart or
   expiry.

A newly added harness id that the app does not know is identified and shown as
"not supported yet"; the v1 app knows `dsh` and `pi`.

## 7. Uninstall summary

| Part | How to remove | What stays |
| --- | --- | --- |
| Shared host toolkit | Delete the checkout. | Nothing installed. |
| DSH helper | Remove the helper row and local-package link from the DSH profile, restart/reload DSH; optionally delete `~/.config/agentlan/dsh/`. | DSH itself, its sessions and its web UI. |
| Pi host | Stop the host, run the launcher uninstall step, delete the `hosts/pi` directory; optionally delete `~/.config/agentlan/pi/`. | Pi itself, its configuration and its session files. |
| Android app | `adb uninstall dev.agentlan.mobile`. | Nothing on the phone; host-side sessions end at the host restart or TTL. |

Rotating or deleting the PIN file is done while the host is stopped; the host
generates a new six-digit PIN on the next start. All hosts read the PIN from
`~/.config/agentlan/<harness>/pin` by default.

## 8. Verification notes for this guide

- The shared toolkit commands are verified (see
  [docs/testing.md](testing.md) section 5).
- The DSH and Pi host commands, launcher paths and flags above describe the
  implemented host packages; the exact current values and any host-specific
  additions are also recorded in [`hosts/dsh/README.md`](../hosts/dsh/README.md)
  and [`hosts/pi/README.md`](../hosts/pi/README.md). If a path or flag
  differs between this guide and the host README, the host README reflects the
  installed code; report the drift so this guide can be updated.
- The Android commands are taken from `scripts/env.sh`, `gradle.properties` and
  `app/build.gradle.kts`; the Android verification record notes the build and
  test results and APK path. No step in this guide requires a local language
  model; real Pi runs need a Pi model configured by you.
