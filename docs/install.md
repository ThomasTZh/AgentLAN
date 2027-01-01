# Installing and running AgentLAN

This guide covers the reproduction environment, how to run the shared host
toolkit, how to install and run the DSH and Pi hosts, how to build and install
the Android app, how to pair a phone (including the first-run local-network
and nearby-device permissions), and how to stop and uninstall each part. The
latest public app release is **1.6.1** (`versionCode` 11, targetSdk 37); the
previous release is v1.6.0. This guide describes the v1.6.1 release; v1.6.0 and
earlier behavior is kept below where it differs.

Commands that change your system or your DSH/Pi configuration are written to be
run by you, deliberately. Nothing in the automated test suites restarts DSH,
installs a plugin, edits your Pi configuration or loads a language model.

## 1. Reproduction environment

What was used to develop and verify v1, v1.1, v1.2, v1.3, v1.4, v1.5, v1.5.1,
v1.5.2, v1.6.0 and v1.6.1:

| Part | Requirement | Verified with |
| --- | --- | --- |
| Hosts (shared, Pi) | Node.js 22 or newer; no third-party npm dependencies; no `npm install` | Node.js 22.22.2 on Linux |
| DSH host | Node.js `^24.22.3 || >=26.13.1` for DSH 0.4; no third-party npm dependencies | DSH 0.4.0-rc.2 runtime; host suites also exercised with Node.js 22.22.2 fixtures |
| Android build | JDK 17; Android SDK platform 37 (`compileSdk = 37`); build-tools `36.0.0`; network access on first Gradle run | Temurin 17.0.20.1; Gradle 9.6.0 (wrapper); platform `android-37.0`, build-tools `36.0.0` |
| Android device | Android 10+ (`minSdk = 29`); camera optional for QR scanning and camera attachments; Android 13+ for the nearby-device discovery permission; Android 17+ for the local-network permission | ASUS Android 15 (API 35) testing phone for v1.6.1, v1.6.0, v1.5.2, v1.5.1, v1.5, v1.4, v1.3, v1.2 and v1.1 (daily phone unavailable to QA; the user verified the v1.5 Android 17 flow on the Android 17 phone); Android 15 testing phone for v1.0 |
| DSH host | Installed DSH **0.4.0-rc.2** with the `web` profile (Node `^24.22.3 || >=26.13.1`); the AgentLAN DSH helper installed into that profile | See [`hosts/dsh/README.md`](../hosts/dsh/README.md) |
| Pi host | The Pi coding agent (`pi`) installed and on `PATH` (or passed with `--pi-bin`), tested with Pi 1.4.0; a model configured in Pi only for real conversations | Pi 1.4.0 |
| Network | Phone and computer on the same private LAN/Wi-Fi; multicast working for mDNS discovery (typed address does not need it). Hosts bind mDNS to the detected LAN interface, so a VPN/overlay default route (Tailscale, WireGuard) does not hide them. | Private LAN |

The examples use a bash-compatible shell. The hosts use POSIX file modes for
PIN and upload files (`0600`/`0700`), so Linux, macOS and other POSIX-like
systems are the natural targets. Node.js 22+ for the shared toolkit/Pi host,
Node.js 24.22.3+ for the DSH 0.4 host, and `pi`/DSH are runtime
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
protocol listener; it is not a separate daemon. The current helper supports
**DSH 0.4.0-rc.2** (`engines.dsh >=0.4.0-rc.2 <0.5.0`) and DSH 0.4's Node
requirement; the DSH 0.2.x host API is retired. DSH 0.4 stores workspaces and
sessions in v3/v4 formats that older DSH releases refuse, so keep pre-0.4
backups before any downgrade.

### What it exposes

- AgentLAN protocol on port **3083** by default (change with the plugin config or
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
- Console launch banner (v1.5): exactly one `Address: <lan-host>:<port>` line
  per detected LAN address (or the no-address fallback) and one `PIN: <pin>`
  line, with no title line, mDNS line, pairing URI, QR fields or pairing-page
  URL (the loopback `/pair` page has no scannable QR bitmap). It prints at most
  once per DSH process even when DSH re-applies the plugin on a profile
  reload; `/pair` and the logs keep their existing content (PINs redacted).
- Capabilities (see [`hosts/dsh/README.md`](../hosts/dsh/README.md) for the
  exact table of your installed helper version): rename, pin, archive, search,
  create, browse, model and thinking pickers (catalog-dependent), images and
  files (when the DSH services exist), stop, alerts and live follow are
  advertised. `interactions` is advertised for approvals and questions (it is
  gated `false` only when the DSH Cordis interaction seam is unavailable).
  Delivery ticks are on (Sent when DSH sends the request to the engine, Read at
  the first thinking/tool/answering output; the cloud host exposes no prefill
  boundary). Per-model thinking levels come from the same live DSH model
  catalog the DSH web picker uses and refresh when that catalog changes.
  DSH host services expose no
  permanent session deletion and no message edit/retry seam, so the helper does
  not advertise `delete`, `editMessage` or `retryMessage`; archive hides a
  chat. Search and folder browsing fall back to a bounded host-side
  implementation when DSH's own query/picker service is unavailable (see
  `hosts/dsh/README.md`).
- From v1.5 the helper advertises `fileDownload` (authenticated
  `GET /agentlan/v1/download` serving any readable regular file) and
  `questionCustomAnswers` (DSH-web-style `Type your answer`, multi-select and
  Skip answers), and a new chat follows DSH's own `agentDefaultModel`
  default without saving or rewriting the profile patch. From v1.5.1 the
  helper advertises `autocomplete` and serves `session.autocomplete` with the
  session's user-invocable skills (`/name ` insertion). From v1.5.2 it also
  advertises `hostCommands`: `session.autocomplete` with `include: ["commands"]`
  lists DSH web's commands in its order (`Goal`, `Plan`, `Feedback`, `Compact`,
  `Permission`, then custom catalog rows; built-in `/export` excluded), and
  `session.command` runs a matched `/` line (refusing `/export` with a clear
  message) while `matched: false` falls through to `session.prompt`. See
  [`hosts/dsh/README.md`](../hosts/dsh/README.md).
- From v1.6 the helper advertises `agentTeams` when DSH 0.4's built-in
  Agent Teams service and Session query are mounted. For root Sessions,
  `sessions.open` can carry a read-only `TeamState` (Team mode, shared task
  board and optional members) and changed state arrives as non-alert `team`
  events. The phone cannot mutate task state or toggle Team mode. See
  [product-brief.md](product-brief.md) section 25 and
  [host-protocol.md](host-protocol.md) section 8.11.

### Install the helper

The helper is installed into a DSH `web` profile. It requires a working DSH
0.4.0-rc.2 installation with a `web` profile and `pnpm` available (the profile
manages plugins as a pnpm workspace). From the AgentLAN checkout, run:

```sh
bash hosts/dsh/scripts/install-into-profile.sh
```

`DSH_HOME` (default `~/.dsh`) and `DSH_PROFILE` (default `web`) override the
target. The script symlinks `hosts/dsh` into
`$DSH_HOME/local-plugins/agentlan-dsh-host`, links both `@agentlan/dsh-host`
and its `@agentlan/host-shared` toolkit into the profile with
`pnpm add -w link:...`, and selects `@agentlan/dsh-host` in
`$DSH_HOME/profiles/web/package.json`'s `dsh.profile.bundles` list. It removes
any legacy manual `- insert:` row for the helper from `cordis.patch.yml` and
refreshes a marker comment there (and the shared files' mtimes) so a running
DSH's live profile reload reconciles both module trees. The plugin's own bundle
patch supplies the host row on default port 3083, so the DSH Plugins switch for
`@agentlan/dsh-host` controls whether the host is active. It does not restart
DSH.

Installing must never stop DSH from launching. Before changing anything, the
script asks DSH to parse the existing profile with the boot-free
`dsh --profile web --dump-config` and refuses to edit a profile DSH already
cannot parse. It writes `package.json` and `cordis.patch.yml` atomically with
timestamped `*.bak-agentlan-*` backups, validates the candidate YAML when the
profile provides a parser, and runs the same DSH parse check after the edit; if
that fails it restores both files. `AGENTLAN_DSH_BIN` selects the DSH command
and `AGENTLAN_SKIP_DSH_VALIDATE=1` skips the DSH CLI check (the YAML and
structural checks still run). `--dump-config` never starts DSH, the helper or a
model; it does rewrite the profile's generated `cordis.yml`.

The helper imports the shared toolkit from `hosts/shared`, and DSH's live
profile reload watches the real directories behind linked packages in the
profile's `node_modules`. Link both packages: if only `hosts/dsh` is linked, a
live reload can re-import the helper against a cached older `hosts/shared`
module; the import fails, the helper entry stays inactive and port 3083 stops
answering, which the phone reports as "The host refused the connection."
Re-running the install script repairs an affected running DSH without restarting
it; if the helper still does not answer, restart `dsh web` once.

The equivalent manual steps (from
[`hosts/dsh/README.md`](../hosts/dsh/README.md)) are:

```sh
DSH_HOME="${DSH_HOME:-$HOME/.dsh}"
PROFILE_DIR="$DSH_HOME/profiles/web"

# 1. Link the plugin package into the DSH local plugins directory.
mkdir -p "$DSH_HOME/local-plugins"
ln -sfn "$PWD/hosts/dsh" "$DSH_HOME/local-plugins/agentlan-dsh-host"

# 2. Add the linked plugin and shared packages to the web profile.
(cd "$PROFILE_DIR" && pnpm add -w "link:$DSH_HOME/local-plugins/agentlan-dsh-host")
(cd "$PROFILE_DIR" && pnpm add -w "link:$PWD/hosts/shared")

# 3. Select the plugin as a DSH bundle in $PROFILE_DIR/package.json:
#    add "@agentlan/dsh-host" to dsh.profile.bundles. Do not add a manual
#    insert row; the plugin's own bundle patch supplies the host row.
#    (The installer removes a legacy helper insert automatically.)
```

Installing writes under `~/.dsh` and activates with the profile's live reload
(`patchReload: live`) or at the next `dsh --profile web` start. A running
`dsh web` may pick the bundle up immediately; if it does not, the helper becomes
active the next time DSH starts. Turn the DSH Plugins switch for
`@agentlan/dsh-host` off to stop port 3083 without removing the package. A DSH
restart ends active DSH sessions and runs, so do not restart a running `dsh web`
just to install the helper when a session you care about is active. The helper
uses DSH host services in-process and needs no DSH API token or separate network
service.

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

The plugin bundle patch supplies the defaults; do not add a manual `- insert:`
row for `@agentlan/dsh-host`, which would bypass the DSH Plugins switch. The
supported keys and defaults are:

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

### If DSH does not start

The helper runs inside `dsh web` and never starts, stops or restarts DSH; a
helper start failure is caught and logged (`agentlan-dsh: host failed to
start: ...`) while DSH keeps running. If DSH itself does not start, run the
launch diagnostic from the repository root:

```sh
node hosts/dsh/scripts/dsh-launch-diag.mjs
```

It reports the profile patch and helper links, checks that DSH can parse the
profile without booting it, reads the newest launcher log
(`~/.local/state/dsh-web/launcher/logs/launcher-*.log`), and prints recovery
steps for the failure it finds. `--json` prints the report as JSON. The
diagnostic never prints the DSH auth token and does not load a model.

A known external failure on the current setup is the local model router
holding port 8080 while its tracking file is missing, so the `dsh` wrapper's
`ai-mode server router` step exits before DSH starts:

```text
RuntimeError: Port 8080 is occupied by an unmanaged server
```

Root cause (observed 2026-12-20): a llama.cpp router from the previous DSH
session stayed on `127.0.0.1:8080` after its tracking file
(`runtime/swift-server.json`) had been deleted. `ai-mode image start` had run
inside a DSH agent bwrap sandbox (`--unshare-pid`): `swift_inference.process_info()`
could not see the host router PID, while `stop()` still unlinked the tracking
file. The router stayed up untracked, and the next `start()` refused at its
port probe, so DSH never launched. The AgentLAN helper is not involved: the
failure happens in the `dsh` wrapper before DSH or the helper starts, and the
profile patch and helper row were valid before and after. The Pi session that
diagnosed the incident made read-only inspections only and changed no file.

Recovery, in a normal terminal on the computer and not inside a DSH agent
sandbox:

```sh
ss -ltnp 'sport = :8080'   # identify the owner; only stop it if you recognise it
fuser -k 8080/tcp          # stop the orphaned local llama.cpp router
# then relaunch DSH (the DSH Web launcher or `dsh web`)
```

`ai-mode server stop` cannot help when the tracking file
(`runtime/swift-server.json`) is missing. The long-term fix for this cause is
implemented in localLLMsetup's `integration/swift_inference.py` and deployed to
`~/.config/local-ai/swift_inference.py` with
`python3 scripts/deploy-integration.py install` (or a targeted copy of that
file; verify with `python3 scripts/deploy-integration.py verify`, which reports
the installed copy as matching the source). That version signals only a
process it can verify, keeps tracking state when an invisible router owns the
port, adopts a compatible existing router on the next start, and refuses an
incompatible port owner without deleting state. After the installed copy is
updated, relaunching DSH no longer needs the manual `fuser -k 8080/tcp`
cleanup for this lost-state/compatible-router cause; the manual recovery above
remains the fallback before deployment and when an incompatible service owns
port 8080. The AgentLAN-side guards are the installer validation/backup/
rollback, the helper activation guard and the launch diagnostic; the helper
cannot repair the external wrapper. Full details and evidence are in
[`hosts/dsh/README.md`](../hosts/dsh/README.md#dsh-launch-preflight-and-recovery).

### Run, stop, uninstall

- **Run:** started automatically by `dsh web` (`dsh --profile web`) when the
  profile has the `@agentlan/dsh-host` bundle enabled. There is no separate
  daemon.
- **Stop:** turn `@agentlan/dsh-host` off in DSH's Plugins page (or remove it
  from `dsh.profile.bundles`) and let the live reload unload it, or stop the DSH
  web process. Stopping sends the mDNS goodbye and closes WebSockets with code
  `1001`. A restart loses the host's in-memory session cookies and any live
  runs; the helper never restarts DSH itself.
- **Uninstall:** remove `@agentlan/dsh-host` from `dsh.profile.bundles` and the
  `AgentLAN DSH host links` marker from `$PROFILE_DIR/cordis.patch.yml`, then
  run:

```sh
DSH_HOME="${DSH_HOME:-$HOME/.dsh}"
PROFILE_DIR="$DSH_HOME/profiles/web"
(cd "$PROFILE_DIR" && pnpm remove -w @agentlan/dsh-host @agentlan/host-shared)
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
- From v1.5 the chat list owns its own scrolling area (minimum 160px) and the
  search, pairing, footer and action blocks no longer shrink, so the list does
  not overlap the Pair phone/QR/PIN/URI/LAN block at desktop or narrow widths
  (<=860px; sidebar capped at `min(62vh, 520px)`). The Pi host also advertises
  `fileDownload` and `questionCustomAnswers: false` in v1.5, and from v1.5.1
  `autocomplete` with prompt templates, extension commands and skills from
  `get_commands` (a skill inserts `/skill:<name> `; Pi built-in TUI commands
  are excluded). Reload the page after updating the host; the served assets
  are no-store.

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
- A monitored AgentLAN Pi desktop launcher (a local launcher entry that
  supervises the host) prints the started host's `Address:` and `PIN:` lines in
  its terminal once it is ready, matching the DSH banner's two-line form; the
  log never contains the PIN. The in-repository launcher above
  (`hosts/pi/scripts/agentlan-pi-live.sh`) keeps its page URL, pairing URI and
  PIN summary.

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
`dev.agentlan.mobile`, label **AgentLAN**, versionName `1.6.1`, versionCode 11,
minSdk 29, targetSdk 37).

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

The latest public release is **1.6.1** (`versionCode` 11, targetSdk 37). Its
GitHub Release publishes a signed APK named `AgentLAN-v1.6.1.apk` with an
`AgentLAN-v1.6.1.apk.sha256` checksum file; the v1.6.0, v1.5.2, v1.5.1, v1.5,
v1.4, v1.3, v1.2, v1.1 and v1.0 releases and their artifacts remain available
and unchanged. All releases are signed with the same release key, so v1.6.1
installs as an update over v1.6.0, v1.5.2, v1.5.1, v1.5, v1.4, v1.3, v1.2,
v1.1 or v1.0. The official v1.5.2 release to v1.6.0 release update was checked
on the ASUS Android 15 testing phone: `adb install -r` succeeded with the
original `firstInstallTime`, and the saved connection with its sealed PIN, the
changed Dark appearance setting and the new Team chip/sheet were preserved. The
v1.6.1 release APK is 33,035,990 bytes, SHA-256
`1f238410d1491ac322998b2f54b247f2d2bfcfc78d9b173d5fbebe0797b245d3`, signed
with release certificate `ff761f60...ee63` (APK Signature Scheme v2) and
`zipalign`-verified; it was byte-identical across three independent clean builds.
No v1.6.0 release to v1.6.1 release in-place update was run. Build a release
APK from source with:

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
APK is built from the same source and signed with the release key. The release
disables the Play-only SDK dependency metadata block
(`android.includeDependencyInfoInApks=false` in `gradle.properties`), so two
clean builds of the same source produce the same release APK. The published
v1.6.1 source produced 33,035,990 bytes, SHA-256
`1f238410d1491ac322998b2f54b247f2d2bfcfc78d9b173d5fbebe0797b245d3`, identical
across three independent clean builds; the published v1.6.0 source produced
32,954,070 bytes, SHA-256
`1b88fc1f674053f3ec6f325897f4c74cdfcf43f3cfb1eba9572c7a8bc6bd6d43`. Release
assets are built from a clean export without
`.git` (the v1.5.1, v1.5.2, v1.6.0 and v1.6.1 assets record
`NO_SUPPORTED_VCS_FOUND` in `META-INF/version-control-info.textproto`); a
build inside a git checkout embeds the checkout revision in that entry and has
a different APK hash.
The app icon is the monochrome lazy-robot adaptive icon, unchanged from v1.0:
the dark-surface variant (mint `#57c896` glyph on `#0b1a14`) is wired into the
app, with the white-alpha themed-icon layer for Android 13+. The light-surface
alternative (`#082a1c` on `#e8eee9`) is kept in
`assets/icon/monochrome/light/` and is not wired, because Android does not
switch app icons with the system theme. The v1.6.1 app uses the v1.1 theme
palette specified in [v1.1-interaction-spec.md](v1.1-interaction-spec.md)
section 2 with the v1.2, v1.3, v1.4, v1.5 and v1.5.1 element mappings in
[theme.md](theme.md) sections 7-11 and the v1.5.2-v1.6.1 control reuse in
sections 12-14 (v1.0 record is sections 1-6 of [theme.md](theme.md)); the
launcher icon provenance is in [assets/icon/README.md](../assets/icon/README.md).
v1.5.2, v1.6.0 and v1.6.1 add no colour tokens.

### App behaviour (v1.6.1 current release; v1.6.0 and earlier kept)

- **Composer while working (v1.6.1):** with a run active, an empty
  draft shows **Stop** and a ready non-empty draft shows **Send**. Normal Send
  uses the new device-local `Send while working` setting (`Queue` default,
  or `Steer`); if only one mode is advertised the action uses that mode
  without changing the saved preference. On hosts with `queue`/`steer`, a
  long-press opens a small menu above and end-aligned to the primary button
  with **Queue**, **Steer**, **Stop** in that order (unsupported rows hidden;
  Queue/Steer disabled unless the draft is ready; Stop disabled while
  stopping). A menu choice applies to that one message without changing the
  setting. Queue sends after the current reply, Steer redirects the running
  reply; the app adds no optimistic bubble and waits for the host-published
  user item, showing `Queued for after the current reply.` or `Sent to steer
  the running reply.` on acceptance. Errors keep the draft and attachments.
  Stop discards pending follow-ups on DSH (clears DSH's pending inbox) and Pi
  (`clear_queue` before abort). Legacy hosts without queue/steer keep
  Stop-replacing-Send with no long-press menu. Voice remains unsupported.
- **Chat-list refresh (v1.6.1):** pulling down at the top of the
  online, non-search chat list (populated or empty) refreshes from the host;
  pull-to-refresh shares the top-right Refresh arrow's single-flight refresh
  and has a 500 ms cooldown, so a second gesture, arrow, focus or reconnect
  refresh while one is in flight makes no duplicate request. The arrow rotates
  once per 800 ms while loading or refreshing and announces `Refreshing chats`
  (otherwise `Refresh chats`). Search, offline and connecting states do not
  attach the pull gesture. A failed refresh keeps the previous list and shows
  the existing error/Retry row.
- **Server menu (v1.6.1):** the Connections sheet opened from the
  top-left server name no longer has a Theme row. Theme is changed only in
  Settings > Appearance, unchanged.
- **Chronological Work details and Replies After Collapse (v1.6.1):**
  thinking/tool items form groups only while adjacent, so
  assistant replies, user/steering messages, whole-plan rows, notices/errors
  and agent updates interleave with work in transcript order and split groups.
  Only the final split group of a finished turn shows `Completed in
  <duration>`; earlier groups show `Completed`; running groups keep their own
  live activity title. Settings > Chat display adds `Replies After Collapse`
  (All replies or Final answer only; default **Final answer only**, hidden in
  Verbose). With Final answer only, temporary replies fold when the normally
  finished exchange has no interleaved user input and it reaches the existing
  collapse timing; they are hidden only while their nearest preceding (else
  following) Work details group is collapsed, and expanding that group reveals
  them at their chronological positions. Stopped, failed and steered
  exchanges, Verbose, and exchanges with no work group keep all replies
  visible. History, reconnect and offline cache use the same rules.
- **DSH 0.4 built-in Agent Teams (v1.6, read-only):** on a DSH 0.4 root chat
  whose host advertises `agentTeams`, the top bar shows a `Team` chip. It opens
  a modal sheet with Team mode On/Off status (no switch), any board failure,
  members, counts and the shared task board: subject, status, owner or
  unassigned, Ready/Blocked, blockers, write scopes, warnings, descriptions and
  metadata, with bounded expanded text. The sheet updates live from `team`
  events, restores from `sessions.open`, is cached offline, and disappears
  when the host no longer advertises `agentTeams` or the chat is deleted.
  Claiming, editing, completing, assigning or deleting tasks and toggling Team
  mode remain DSH web/agent actions. Subagent/child chats never show Team
  state.
- **Safe generic rendering for new DSH 0.4 tools (v1.6):** tool rows show a
  bounded brief, Arguments and Output previews with Show all, an in-text host
  truncation notice when the 262,144-character cap applies, and metadata-only
  image/file attachment rows. Unknown tools and extra arguments such as
  `sandbox_permissions`/`justification` are rendered safely; terminal-style
  output has ANSI/control sequences stripped for display/copy and stays
  untrusted text. Plan Markdown, plan-review Markdown, Team data and existing
  tool cards keep their dedicated views. No attachment bytes, preview or
  auto-download are added. See [product-brief.md](product-brief.md) section 25
  and [dsh-0.4-tools.md](dsh-0.4-tools.md).
- **DSH 0.4 host update (v1.6):** the helper uses DSH 0.4's model catalog,
  session search, workspace environments and session-local model selection,
  and maps the built-in Agent Teams data. DSH 0.4 requires Node
  `^24.22.3 || >=26.13.1`; the DSH 0.2.x host API is retired. Goal/schedule
  wake-up turns are not yet part of the phone transcript mapping; other new
  tool surfaces are generic/future, as recorded in
  [product-brief.md](product-brief.md) section 25.

- **Host-command autocomplete and command routing (v1.5.2):** on a host that
  advertises `autocomplete` and `hostCommands`, the `/` menu lists the host's
  commands before the v1.5.1 skills/commands. DSH shows `Goal`, `Plan`,
  `Feedback`, `Compact` and `Permission` in DSH web's order with its labels and
  descriptions, then custom catalog rows such as `enhance`, `pr` and `review`;
  the browser-only `/export` is excluded from the menu. Pi shows its built-in
  `compact`; its installed `plan` extension command remains an ordinary
  prompt-capable row (`[u]` description and `/plan ` insertion). The menu
  keeps the host order with no
  section headers, shows the host `label` as the row title when present
  (otherwise the name) with the description below, filters command and skill
  groups independently, and inserts the complete `/name ` text at the caret by
  tap or hardware Enter/Tab, keeping bounded scroll, Escape and the explicit
  loading/empty/no-match/unavailable states. Sending a trimmed draft that
  starts with `/` calls `session.command` first: `matched: false` (a skill line
  such as `/code-review`, an unknown name or plain text) falls through to
  `session.prompt` with the original text and attachments; a matched success
  clears the composer text and attachments, starts no run and shows the
  command's output as a dismissible notice (not a transcript row); a matched
  error keeps the draft and attachments and shows the host's message; a
  protocol error keeps the draft and never falls back to a prompt.
  `/permission <preset>` applies directly on Send (no extra phone
  confirmation), `/export` is refused with a clear message and keeps the draft,
  and there is no plan-mode chip. Without `hostCommands`, requests, the menu
  and the send path are the v1.5.1 ones. See [product-brief.md](product-brief.md)
  section 24 and [host-protocol.md](host-protocol.md) sections 8.10, 9.13 and
  9.18.
- **Whole-plan Markdown (v1.5.2):** an `exit_plan_mode` tool item whose
  complete input is an object with a string `plan` starting with a `#` heading
  renders the exact plan through the chat's Markdown view at its transcript
  position (headings, lists, quotes, GFM tables, fenced code with per-line
  numbers and `Copy code`, links, selection); raw JSON arguments, the tool
  output and the tool name are not shown and the plan does not enter Work
  details (a plan-only turn has no Work details group). A partial or raw
  arguments string, a missing or non-string `plan`, a heading-less plan or a
  plan inferred only from output/prose keeps the ordinary tool row. See
  [product-brief.md](product-brief.md) section 24.
- **Plan-review Markdown detail (v1.5.2):** a DSH plan-review interaction
  whose detail is marked `detailFormat: "markdown"` renders the full plan as
  Markdown in the approval sheet (code `Copy code`, links) above its
  `Approve` / `Keep planning` choices in the same vertical scroll; an absent
  or unknown format keeps the previous plain-text detail. See
  [product-brief.md](product-brief.md) section 24.
- **Skills and commands autocomplete (v1.5.1):** typing `/` at the start of
  the message opens candidates from the active host (DSH user-invocable
  skills; Pi prompt templates, extension commands and skills, where a skill
  inserts `/skill:<name> `). Host order and descriptions are kept, typing
  filters through the host, tapping a row or ArrowUp/ArrowDown then Enter/Tab
  inserts the complete `/name ` text at the caret and keeps any text after
  it, and Escape dismisses until the query changes. The menu scrolls for
  large catalogs and shows `Searching…`, no-match, empty and unavailable
  states. Hosts without the `autocomplete` capability show no menu. With only
  v1.5.1 behaviour (no `hostCommands`), DSH host commands and Pi built-in TUI
  commands were excluded; v1.5.2 lists them as above when advertised. Tool
  names and `@` references are out of scope. See [product-brief.md](product-brief.md)
  section 23.
- **Code-block line numbers (v1.5.1):** each logical code line is its own row
  with its own aligned gutter number; a soft-wrapped line keeps its number on
  its first visual row with unnumbered continuation rows, a blank logical
  line keeps its full numbered row, and double-digit numbers align. `Copy
  code` still copies the exact raw source without numbers.
- **Composer placeholder and expansion (v1.5.1):** an empty composer has no
  `Message` placeholder (edit mode still shows `Editing message`). More than
  five visual rows shows `Expand` above the composer; the expanded input uses
  up to 75% of the remaining input-area height (never below the compact
  five-row height, including in a short window or with the keyboard open),
  scrolls internally, and keeps Add/Send/Stop and the transcript in the
  window. `Collapse` returns to five rows; the state resets at five rows or
  fewer and is saved per chat.
- **Work details on re-entry (v1.5.1):** reopening a DSH chat while a step
  streams keeps the in-flight thinking/answer rows and later chunks keep
  updating them (Pi already returned its live transcript). A DSH helper that
  starts or reloads after a stream began cannot recover that attempt's
  pre-start text; the step appears when it settles and later steps stream
  live.
- **Android 17 local network access (v1.5):** the app targets Android 17 and
  requests `ACCESS_LOCAL_NETWORK` from its own `Allow local network access`
  rationale before the nearby-devices flow. A denial or dismissal shows the
  inline `Local network access is off...` banner with `Allow local network` or
  `Open settings`; Settings > Local network shows the status and actions.
  Discovery, manual entry, QR pairing, saved-host reconnects and `Find hosts on
  Wi-Fi` are gated on it, and a cold start with saved hosts but no permission
  opens the connect screen with guidance. On Android 10-16 the Local network
  section says no permission is needed and no local-network UI appears. The
  nearby-device flow follows (or is auto-granted through the same permission
  group).
- **Local-file downloads (v1.5):** tapping an absolute host path or `file://`
  link in an answer opens a confirmation (`Download file?`, filename, host
  path, `Save to Downloads`, `Cancel`, `Download`). Cancel makes no request;
  Download streams from the active host's authenticated endpoint with
  progress and saves to Android's Download folder, numbering duplicate names
  `(1)`, `(2)`, ... and supporting unicode, spaces and large files. Clear
  states cover download complete (saved name/size), failed (host message),
  offline (`Connect to <name> to download files.`), unsupported host (`This
  host doesn't support file downloads.`) and an invalid `file://` authority.
  Web links open externally as before. The host can read any file its account
  can read; see [security.md](security.md) section 5.2.
- **Custom typed question answers (v1.5):** on a host with
  `questionCustomAnswers` (DSH), choice and batch sheets show a `Type your
  answer` row, multi-select checkboxes and `Skip` where the question allows an
  empty answer; blank answers disable Submit, host errors stay inline. Pi
  keeps the earlier option-only sheets. See
  [host-protocol.md](host-protocol.md) section 8.6.
- **Working state and viewed-chat notifications (v1.5):** a chat-list row no
  longer stays `Working` for a settled session (terminal events, history
  `activeRun`, reconnect, refresh and cached lists are reconciled, and the DSH
  host settles and broadcasts on `turn/end`). Viewing a chat clears only that
  chat's notifications, suppresses reposts of dismissed pending interactions
  and still notifies for new ones. The composer Add/Send/Stop icons are
  vertically centred; the thinking member row is titled `Think`.
- **Agent Teams main-session work (v1.5):** the DSH host replays events that
  arrive during `sessions.open` and keeps stream-start times, so the main
  session's thinking/tool calls stay complete and ordered; the app starts a
  new Work details group at each host run, so agent-team work stays with its
  update rows and answer.
- **Chat presentation (v1.5):** green user bubbles (light `#DCF2E0`, dark
  `#1E3A2B`), 17/20 width with no blank strip, always-visible Sent/Read ticks
  (gray off, Accent blue on, red exclamation on failure; 19dp pair with 3dp
  overlap), bare black/white floating up/down user-message arrows with 48dp
  targets and no background or gutter, a 1dp neutral separator before an
  answer that follows Work details, real action-row timestamps (`HH:mm`,
  `M/d HH:mm`, `y-M-d HH:mm`) and a fresh-open Previous jump that stays
  top-aligned. Jump to latest, positional scrolling, keyboard lift and the
  whole-app text sizes remain.
- **Palette:** light page `#FFFFFF` with neutral near-white surfaces; dark page
  `#000000`; exact Body/Accent/Success/Error/Subtle/Muted and code tokens; the
  user bubble is the v1.5 green (`#DCF2E0` light / `#1E3A2B` dark) with
  unchanged Body text, and the Sent/Read ticks use Accent blue on / Subtle
  gray off / Error red failed. From v1.2 assistant prose is unlabelled
  Markdown in Body colours (`#202124` light / `#E8EAED` dark), not Success.
  Tokens: [v1.1-interaction-spec.md](v1.1-interaction-spec.md); current
  mappings: [theme.md](theme.md) sections 7-14 (v1.5.2, v1.6.0 and v1.6.1 add no
  tokens).
- **Whole-app text size (v1.4):** Settings > Appearance has a `Text size`
  section with `Small` (the current default), `Normal` and `Large` radio rows
  and a live preview card. The choice applies immediately across the whole app
  (chat, Markdown and code, lists, settings labels, dialogs, sheets and
  controls) and persists in `settings.json`; the presets multiply Material
  typography by 1.0, 1.15 and 1.30. The platform font scale still applies on
  top, while dp geometry and every 48dp touch target stay unchanged. `Small`
  is stored by omitting `textSize`; a missing, null, unknown or wrong-typed
  value falls back to `Small` without losing other settings. Chat action
  glyphs follow the preset (20.8dp content / 23.4dp composer at Large).
- **Complete Markdown:** headings, ordered/unordered/nested/task lists,
  blockquotes, GFM tables with per-column alignment and horizontal scroll,
  horizontal rules, fenced code with language label, per-line numbered gutter
  (v1.5.1), syntax colours and symbol-only `Copy code`, inline code, bold,
  italic, strikethrough, links and autolinks.
- **Delivery ticks:** both check glyphs (`Sent` then `Read`) are always
  visible at the bottom-right of every user bubble, inside the green bubble:
  gray when off (Subtle), Accent blue when on, and a red exclamation when a
  send failed. With no signal, or on a host that does not advertise delivery
  state, both stay visible gray/off instead of being hidden. Pi/local is
  exact: Sent at prefill start after any model loading, Read when prefill ends
  and the model starts thinking, calling a tool or answering; no tick while
  the model loads into memory. DSH/cloud is approximate: Sent when the request
  is sent to the engine and Read at the first thinking, tool-calling or
  answering output. Ticks never downgrade; each run has at most one of each;
  a restored transcript only shows delivery state the host can reconstruct.
- **Chat display:** Settings > Chat display has `Work details` (Compact,
  Standard, Detailed, Verbose; default Detailed), `When to Collapse Work
  Details` (On completion, On next message; default On completion) and, from
  v1.6.1, `Replies After Collapse` (All replies, Final answer only; default
  Final answer only, hidden while Work details is Verbose). From v1.6.1
  thinking/tool items form chronological maximal adjacent groups, interleaved
  with assistant replies and split by user/steering messages, plan rows,
  notices/errors, agent updates and turn/run boundaries. Only the final split
  group of a finished turn shows the turn's duration; earlier split groups
  show `Completed`. With Final answer only, temporary replies in a normally
  finished exchange with no interleaved user input fold when their owning
  group collapses, and expanding that group reveals them at their original
  transcript positions; stopped, failed and steered exchanges, Verbose and
  exchanges without a work group keep all replies. See
  [product-brief.md](product-brief.md) section 26. Member rows appear only
  inside an expanded group. The group header is DSH-style: while running it shows a live activity title
  derived from the thinking/tool events (`Analyzing the request`, `Running
  commands`, `Calling tools`, ...); when finished it shows
  `Completed in <duration>` from real host turn timing (live run boundaries or
  the persisted timing on the user message after reconnect). Stopped and
  failed turns show `Stopped`/`Failed` without a duration, and no duration is
  faked when the host has no timing. Only the live running header is Accent;
  completed, stopped and failed headers are neutral Subtle. Chat actions are
  symbol-only with accessibility labels and appear only on fully shown,
  settled content.
- **Model-specific thinking (v1.2):** the composer Thinking chip lists only
  the levels currently offered for the selected model, from the host's live
  per-model catalog with the host's ids, labels and order preserved. The host
  refreshes that catalog from the harness runtime and broadcasts a full
  `catalog` replacement when it changes (the DSH helper also refreshes before
  `/info`/`hello`, on model selection and on DSH provider/settings changes);
  a model with no levels hides the chip; an invalid session level resolves to
  that model's default or first valid level. DeepSeek Flash showing exactly
  Off/Low/High/Max is the result of this mechanism, not a hardcoded list.
  Legacy hosts without per-model fields use the top-level catalog. A new chat
  uses the harness's own new-chat default (DSH's saved selection or model
  default; Pi's saved per-model/global default clamped to the chosen model's
  levels), never a level from another chat, and creating a DSH chat no longer
  rewrites the DSH profile.
- **Background stop:** swiping AgentLAN from Recents, or `Stop AgentLAN` in
  Settings > Background or the ongoing notification, fully stops background
  alerts and withdraws all AgentLAN notifications; Back and Home do not stop
  them. Reopening restarts alerts. Saved connections, PINs, drafts, cache and
  settings are kept.
- **Keyboard resume and lift (v1.3, v1.4):** the soft keyboard never opens by
  itself when you return to the app. Leaving the foreground and coming back,
  or Android recreating the activity, clears text-entry focus and hides the IME
  while the chat draft, composer edit state and chat-list search text survive;
  tapping the composer or search field opens the keyboard again. The rename
  dialog and the connection/approval sheets follow the same rule. From v1.4
  the transcript, composer and newest content lift above the open keyboard;
  a newest reply taller than the viewport shows its **end** above the
  composer/chips, not its beginning. The lift relies on the platform reporting
  `WindowInsets.ime`: a floating or hardware keyboard that reports no IME
  inset leaves the layout in place (best available), and if the OS resizes the
  window instead, the viewport-change observer still pins the bottom. Only
  Gboard was exercised.
- **Chat scrolling (v1.3, v1.4):** a chat opens at the newest message and
  stays pinned to the bottom while content grows (messages, streaming text,
  thinking, tool calls, Work details content, dynamic row heights) and when the
  keyboard or viewport changes; from v1.4 the pinning is positional and
  layout-observed instead of keyed to a newest-content marker. Once you scroll
  up, new content never moves the view and the messages you are reading keep
  their exact positions and bounds. From v1.4 an icon-only `Jump to latest`
  circular button (48dp target, 24dp downward arrow, accessible label
  `Jump to latest`, no visible text) appears whenever you are at least roughly
  half a viewport away from the bottom, whether or not new content has
  arrived; it is hidden closer than half a screen, at the bottom, while
  pinned, or when the chat is empty. Tapping it scrolls to the latest and
  pins new content; sending or retrying always jumps to the latest. The
  threshold is exact when the newest entry is composed or was measured, with a
  56dp estimate for never-composed new rows. From v1.5 two bare up/down
  arrows float over the right edge (black light / white dark, no background
  or gutter, 48dp targets, `Previous user message` / `Next user message`)
  and jump to the previous/next user message top-aligned; a fresh-open
  Previous jump stays put instead of snapping back.
- **Chat action sizing (v1.3, v1.4):** Copy, Edit and Retry glyphs under
  messages, notices and Work details are 16dp, and Add attachment, Send, Stop
  and Remove attachment in the composer are 18dp, at the default Small text
  size; from v1.4 they scale with the selected text size (20.8dp / 23.4dp at
  Large). Every action keeps its 48dp touch target, alignment, gating and
  accessibility label. From v1.5 the composer Add and Send/Stop glyphs are
  vertically centred on the composer box and the message input; every message
  action row also shows the message's real time in Subtle (user: right-aligned
  time then Copy/Edit; assistant: Copy/Retry then time).
- **Sandbox permissions (v1.3):** Settings has a read-only
  `Sandbox permissions` section (between Alerts and Background) for the active
  host. A supported host shows `Host default for new chats on <name>`, Mode,
  Approval, Preset, Workspace root and the host's own labels verbatim plus
  "Read-only. Sandbox permissions are controlled by the host."; a host without
  a sandbox layer (Pi) shows `Not supported by this host`. It updates live
  when the host changes its policy, without reconnecting, and never offers
  editing.
- **Subagent and Agent Teams updates (v1.3):** when the host advertises
  `agentUpdates` (DSH), subagent settlements, Agent Teams member reports and
  team creation cards appear as collapsed, expandable rows inline in the chat
  (title, `label · summary` line and status). Tapping expands the full durable
  text plus `Members`/`Tasks` and `Copy notice`; rows start collapsed on
  history/reconnect and live rows arrive collapsed. Hosts without the
  capability keep plain notice cards. Expanding a row at the bottom while
  pinned stays at the new bottom (v1.4).

### First run and pairing

1. Open **AgentLAN** on the phone. With no saved connections the connect
   screen opens; otherwise the chat list of the last-used connection opens.
2. Start the host (DSH or Pi) on the computer and note the address and
   six-digit PIN from its console or loopback pairing page.
3. On Android 17+, the first time the connect screen is active, the app shows
   the in-app **Allow local network access** rationale first. It explains that
   Android 17 requires local network access to connect to AgentLAN hosts on
   the Wi-Fi and that AgentLAN never sends information off the network.
   - `Allow` opens the system `ACCESS_LOCAL_NETWORK` request. If granted,
     discovery, manual entry and QR pairing are usable.
   - `Not now` closes the rationale without a request. Manual entry, QR
     pairing and `Find hosts on Wi-Fi` re-open the rationale while the
     permission is missing, and a saved-host cold start lands on the connect
     screen with guidance.
   - A denial shows the inline banner `Local network access is off. Allow it
     to connect to AgentLAN hosts on your Wi-Fi.` with `Allow local network`;
     a permanent denial changes the action to `Open settings`. Settings >
     **Local network** shows the allowed/off/not-applicable state and the
     same actions. Returning after a grant makes connections work.
   - Android 10-16 shows `No local-network permission is needed on this
     Android version.` in Settings and no local-network prompt, banner or
     request appears.
4. On Android 13+, after local network access is allowed (or when it is not
   needed), the app shows the in-app **Allow nearby devices** rationale before
   the system permission dialog. The permission is `NEARBY_WIFI_DEVICES` with
   `neverForLocation`; no location permission is requested and AgentLAN does
   not track location.
   - `Allow` launches the system dialog. If granted, discovery starts and
     results appear under **Found on this network**.
   - `Not now` closes the rationale without launching a request; manual entry
     and QR stay active. Tapping `Find hosts on Wi-Fi` launches the system
     dialog directly.
   - A denial shows the inline banner "Nearby devices permission is off. Allow
     it to find hosts automatically." with `Allow nearby devices`. A permanent
     denial shows "Nearby devices permission is off. Turn it on in Android
     settings to find hosts automatically." with `Open settings`.
   - Settings > **Nearby devices** shows `Nearby devices permission is
     allowed.` / `Nearby devices permission is off.` (or the no-permission
     message on Android 10-12) with the same actions. Returning to the connect
     screen after a grant auto-starts discovery; a revoked permission shows the
     banner and stops auto-discovery.
   - Android 10-12 needs no nearby permission and auto-starts discovery while
     the connect screen is active.
5. On the same Wi-Fi, add the connection:
   - **Wi-Fi discovery:** with the permission granted (or not needed), tap a
     host under **Found on this network**; the app fetches `/agentlan/v1/info`
     to detect `dsh` or `pi` and the display name and prefills the manual PIN
     sheet with that host and port. Results are deduplicated by endpoint and
     update as services resolve or are lost.
   - **Address and PIN:** type the LAN address and port (`3083` for DSH, `7691`
     for Pi) and the PIN. The app rejects public and overlay addresses before
     any request. Pi users enter port 7691 explicitly if it is not the default
     shown by the host. This path needs no nearby permission and no multicast.
   - **Pairing QR:** scan the Pi desktop page's inline QR, or a QR made from
     the `agentlan://pair?...` URI that both pairing pages show (the DSH
     pairing page shows the URI and QR fields without drawing a QR bitmap). The
     app validates the URI and applies its LAN address policy before creating
     the connection.
6. The PIN is sealed in Android Keystore-backed storage. The session cookie is
   kept in memory and re-obtained from the sealed PIN after a host restart or
   expiry.
7. In a chat, the composer's Model and Thinking chips appear only when the host
   advertises `modelPicker` / `thinkingPicker`; the Thinking sheet lists only
   the selected model's levels. The `Work details` group header shows a live
   activity title while the turn runs and `Completed in ...` when it finishes
   (including after reopening the chat). `Settings` > `Chat display` sets
   `Work details` and `When to Collapse Work Details`. `Settings` > `Background`
   and the ongoing `AgentLAN alerts` notification both have `Stop AgentLAN`.

A newly added harness id that the app does not know is identified and shown as
"not supported yet"; the v1 app knows `dsh` and `pi`.

If Wi-Fi discovery finds nothing while the typed address and PIN work, run the
host-side diagnostic on the computer and compare it with the phone's network:

```sh
node hosts/shared/scripts/mdns-diag.mjs --probe
```

It lists the interfaces and addresses the hosts advertise, the mDNS interface
each socket binds to, the OS multicast route for `224.0.0.251` (a VPN or
overlay route there is a common cause), and the `_agentlan._tcp.local` services
that answer on each selected interface. Hosts now bind their advertiser to the
physical LAN interfaces and exclude overlay/CGNAT routes, so a VPN default
route no longer hides them. Discovery also needs the Wi-Fi access point to
forward multicast between the phone and the computer; typed address entries and
QR pairing do not. After updating host code, run
`bash hosts/dsh/scripts/install-into-profile.sh` for the DSH helper (it
validates the profile and links both packages without restarting DSH); restart
`dsh web` once only if the helper does not return (that ends active DSH
sessions); for Pi run `hosts/pi/scripts/stop.sh` and `serve.sh` only if you
updated the Pi host (updated in v1.6.1 for queue/steer follow-ups). The v1.6.1
host changes (queue/steer capabilities and validation, follow-up prompts that
keep the run active, and Stop discarding pending follow-ups on DSH and Pi) load
only after that reload/restart. The v1.6 DSH 0.4 changes (model
catalog, session search, workspace environments, session-local model/thinking
selection, read-only built-in Agent Teams, generic tool result enrichment,
DSH 0.4 installer/diagnostic and Node `^24.22.3 || >=26.13.1` requirement;
DSH 0.2.x is no longer supported) load only after that reload/restart. The
host-side v1.5.2 changes
(host-command catalog and `session.command`, plan-review `detailFormat`, DSH
bundle-managed helper install), the v1.5.1 changes (skill autocomplete and DSH
re-entry work details), the v1.5 changes (file
download, custom question answers, new-chat defaults and reliability, DSH
banner, running and transcript fixes and the Pi desktop page), the v1.4
changes (the DSH helper activation guard, installer validation/rollback and
launch diagnostic), the v1.3 changes (the DSH helper's read-only sandbox
policy and subagent/Agent Teams update rows, and the shared toolkit's additive
fields) and the v1.2/v1.1 host changes load only after that reload/restart. An
old host shows `This host doesn't support file downloads.` for local links.
On the phone, discovery results are logged in redacted form by the app's
`AgentLANDiscovery` tag; `adb logcat -s AgentLANDiscovery` helps compare the
scan with the host diagnostic. QA's v1.5 device checks ran on the ASUS Android
15 testing phone; the Android 17 daily phone was verified by the user (see the
root README and [testing.md](testing.md) section 5.9).

### "The host refused the connection" on the phone

The chat list shows `Offline` with the specific reason and a `Retry` button;
tapping `Retry` reconnects without re-entering anything when the saved PIN and
host are still correct. A refused connection means nothing is listening at the
saved LAN address and port. It is not an auth failure: a wrong PIN says "That
PIN was not accepted", and a rejected non-LAN device says "The host refused this
device". The old dsh-mobile (DSH Pocket) and pi-mobile (pi-rpc-web) host servers
are separate services; AgentLAN talks only to its own hosts:

| Saved connection | What must be running | Check on the computer |
| --- | --- | --- |
| DSH (default 3083) | `dsh web` with the AgentLAN DSH helper active (`@agentlan/dsh-host` in the `web` profile) | `curl -s http://127.0.0.1:3083/agentlan/v1/info` |
| Pi (default 7691) | AgentLAN Pi host (`bash hosts/pi/scripts/serve.sh` or the AgentLAN Pi launcher) | `curl -s http://127.0.0.1:7691/agentlan/v1/info` |

These are different host programs from the old dsh-mobile and pi-mobile apps. If
an old app's launcher is still what starts on the computer, AgentLAN has no
host to connect to: start the AgentLAN DSH helper (inside DSH) and/or install
and start the AgentLAN Pi launcher (`bash hosts/pi/launcher/install.sh`, then
open **AgentLAN Pi**; `hosts/pi/scripts/serve.sh` starts the same host directly).

DSH:

If DSH itself is not running (no launcher banner), run
`node hosts/dsh/scripts/dsh-launch-diag.mjs` first. It distinguishes a DSH
launch blocker (including the external port 8080 orphaned-router failure in
"If DSH does not start" above) from a missing or inactive AgentLAN helper.

1. Check the DSH launcher log (`~/.local/state/dsh-web/launcher/logs/launcher-*.log`)
   for the startup `Address:` and `PIN:` banner lines (v1.5 prints only those,
   once, with no title). If the helper was
   active earlier and later started refusing connections, the usual cause is a
   live profile reload after host code changed while `hosts/shared` was not
   watched. Run `bash hosts/dsh/scripts/install-into-profile.sh` once: it links
   both packages and triggers a live reload, and `/agentlan/v1/info` should
   answer `200` again.
2. If the helper was never active after installation, restart `dsh web` once
   (this ends active DSH sessions) or look for an `agentlan-dsh: host failed to
   start:` error in the launcher log.
3. Do not point an AgentLAN DSH connection at the old DSH Pocket port (3081):
   that server is the old dsh-mobile host and does not speak the AgentLAN
   protocol.

Pi:

1. Start the AgentLAN Pi host with `bash hosts/pi/scripts/serve.sh` (default
   port 7691) or the installed AgentLAN Pi launcher. The
   `hosts/pi/scripts/status.sh` script reports running or stopped.
2. The old Pi LAN host on port 7690 (pi-rpc-web) is not an AgentLAN host;
   AgentLAN Pi connections use 7691.

After the host answers `/agentlan/v1/info`, tap `Retry` on the phone. A saved
PIN that is still valid needs no re-entry; if the host's PIN file changed, use
the connection's Edit sheet to update the PIN.

## 7. Uninstall summary

| Part | How to remove | What stays |
| --- | --- | --- |
| Shared host toolkit | Delete the checkout. | Nothing installed. |
| DSH helper | Switch off or remove the `@agentlan/dsh-host` bundle, remove the `AgentLAN DSH host links` marker line and both linked packages (`@agentlan/dsh-host`, `@agentlan/host-shared`) and local plugin link from the DSH profile, reload DSH; optionally delete `~/.config/agentlan/dsh/`. | DSH itself, its sessions and its web UI. |
| Pi host | Stop the host, run the launcher uninstall step, delete the `hosts/pi` directory; optionally delete `~/.config/agentlan/pi/`. | Pi itself, its configuration and its session files. |
| Android app | `adb uninstall dev.agentlan.mobile`. | Nothing on the phone; host-side sessions end at the host restart or TTL. |

Rotating or deleting the PIN file is done while the host is stopped; the host
generates a new six-digit PIN on the next start. All hosts read the PIN from
`~/.config/agentlan/<harness>/pin` by default.

## 8. Verification notes for this guide

- The shared toolkit commands are verified (see
  [docs/testing.md](testing.md) section 5.13 for the v1.6.1 release record,
  section 5.12 for the v1.6.0 release record,
  section 5.11 for the v1.5.2 record and
  release checks, section 5.10 for the v1.5.1 record, section 5.9 for v1.5,
  section 5.1 for v1.4, section 5.2 for v1.3 and sections 5.3, 5.4 and 5.5
  for the kept v1.2, v1.1 and v1.0 records).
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
- The v1.5 Android 17 local-network permission flow (first-run rationale and
  request, denial/dismissal banner, Settings > Local network, discovery and
  connection gating) was verified by the user on the Android 17 daily phone;
  QA's device runs were on the ASUS Android 15 testing phone with
  protocol-faithful fixture hosts and read-only real DSH and Pi connections.
  The ASUS runs verified Android 10-16 gating and the v1.5 regressions: local
  file downloads (dialog, cancel, duplicate/unicode names, missing file,
  invalid link, unsupported host, offline), custom/multi/skip typed question
  answers, the new-chat defaults and connection fixes, viewed-chat
  notification dismissal, Working-state settlement, composer centring and
  `Think`, Agent Teams main-session thinking/tool calls, green user bubbles at
  17/20 width with closer overlapping ticks, the bare black/white arrows, the
  Work details separator and action-row timestamps, plus v1.4 text sizes,
  scroll pinning, Jump to latest, keyboard lift and the v1.3/v1.2/v1.1
  features. See the root [README](../README.md) and
  [testing.md](testing.md) section 5.9 for the recorded limitations, and
  [verification/README.md](verification/README.md#history) for the screenshot
  history.
- The v1.5.1 device checks ran on the same ASUS Android 15 testing phone:
  DSH and Pi `/` autocomplete (catalog, filtering, insertion, no-match and
  capability-off states), per-line code numbering (wrapped rows, blank lines,
  double digits), the empty composer with no placeholder, Expand/Collapse at
  Large text with Gboard (448 px to 664 px) and in a short `1080x1150` window
  (expanded stays at 448 px, no shrink), re-entry work details (streaming row
  kept, later chunks update it, settle and durable reopen), Working state,
  notifications, scroll/Jump to latest and the Settings permission rows. Both
  live hosts were reloaded for v1.5.1 and connected read-only; autocomplete,
  re-entry and composer checks used protocol-faithful fixture hosts with no
  model loaded. The Android 17 local-network path is unchanged from v1.5 and
  was not re-verified on a device. See [testing.md](testing.md) section 5.10
  and [verification/README.md](verification/README.md#history).
- The v1.5.2 device checks ran on the same ASUS Android 15 testing phone with
  the final debug APK: the full instrumented suite passed `OK (281 tests)` in
  30 classes (Time 251.889 s), and current-source fixture hosts drove the DSH
  and Pi host-command `/` menus (order, labels, filtering, tap and hardware
  Enter/Tab insertion), the `/plan` success notice and cleared composer, the
  `/compact` and `/export` errors keeping the draft, `/code-review` falling
  through to a prompt, the whole-plan top-level Markdown row, partial/raw plan
  tool rows and the Markdown plan-review sheet answered `Keep planning`. No
  live DSH or Pi host was reloaded, restarted or prompted and no model was
  loaded. The signed release APK (same source) was verified by APK Signature
  Scheme v2, `zipalign`, badging and checksum checks, and installed with
  `adb install -r` over the official v1.5.1 release on the phone: version
  1.5.2/9, original `firstInstallTime`, saved connection with sealed PIN and
  changed appearance setting preserved, and the fixture whole-plan chat
  rendered as Markdown. The Android 17 local-network path is unchanged from
  v1.5 and was not re-run on a device. See [testing.md](testing.md) section
  5.11 and [verification/README.md](verification/README.md).
- The v1.6.1 release was verified on the ASUS Android 15 testing phone
  with a current-source fixture host over the fake DSH services seam and no
  live host or model. The debug/test APKs are 1.6.1/11; the raw instrumented
  suite passed `OK (321 tests)` in 34 classes (Time 285.206 s); host suites
  passed shared 137, DSH 181, Pi 104, conformance 32 and root 454/454 under
  Node 24.22.3; Android JVM 833/69 and lint 0 errors. Manual checks covered
  the Send/Stop matrix, persisted `Send while working`, one-shot Queue/Steer/
  Stop long-press menu and dismissal, queue/steer delivery, Stop discarding
  pending follow-ups, pull-to-refresh/arrow syncing, server-menu Theme removal,
  chronological Work details, all `Replies After Collapse` modes and reveal
  rules, stopped/failed/steered turns, plan/agent-update rows and
  history/offline/reconnect. The signed release APK (33,035,990 bytes, SHA-256
  `1f2384...245d3`, release certificate `ff761f60...`) was built from clean
  exports and byte-identical across three independent clean builds, and passed
  signature, `zipalign`, badging and `NO_SUPPORTED_VCS_FOUND` checks; no
  v1.6.0 to v1.6.1 release-key update was run, and the live DSH profile was not
  reloaded (it remains on the v1.6.0 helper). The legacy-host fallback
  and custom accessibility actions are covered by automated tests, not a
  separate device run. The debug build was installed fresh after uninstalling
  the v1.6.0 release app because the signing keys differ. Six public-safe
  v1.6.1 screenshots are in [verification/README.md](verification/README.md).
  Full record and limits: [testing.md](testing.md) section 5.13.
- The v1.6.0 release was verified on the ASUS Android 15 testing phone with
  the 1.6.0/10 debug/test APKs and a current-source fixture host: the raw
  instrumented suite passed `OK (296 tests)` (Time 260.995 s); the read-only
  Team chip/sheet, live Team updates, failure state, offline and reconnect
  behavior, whole-plan and plan-review Markdown, host-command
  autocomplete/send path, search/workspace/new-chat and generic tool rows
  (attachment metadata, truncation, ANSI sanitisation, error fallback, unknown
  tools) were checked. Host suites passed shared 134, DSH 179 (isolated real
  DSH 0.4 included), Pi 100, conformance 29 and root 442/442 under Node
  24.22.3; Android JVM 792/792 and lint 0 errors; the test-only fix for the
  Node 24 upload-auth EPIPE is covered in section 5.12 of
  [testing.md](testing.md). No live DSH/Pi host was reloaded or prompted and no
  local model was loaded. The QA sandbox's read-only pnpm store blocked the
  real `pnpm add` installer step; installer checks used stubs and an isolated
  real-DSH `--dump-config` pass; the post-QA live profile activation with the
  real installer succeeded. The debug signing key differs from QA's v1.5.2
  install, so the phone was installed fresh for the debug QA (app data not
  preserved). The signed release APK (32,954,070 bytes, SHA-256
  `1b88fc1f...bd6d43`, release certificate `ff761f60...`) was built from a
  clean export, verified by APK Signature Scheme v2, `zipalign`, badging,
  checksum and `NO_SUPPORTED_VCS_FOUND` checks, and installed with
  `adb install -r` over the official v1.5.2 release on the phone: version
  1.6.0/10, original `firstInstallTime`, saved connection with sealed PIN and
  Dark theme preserved, pulled `base.apk` identical to the release asset, and
  the fixture `Release checklist` chat rendered the Team chip/sheet and
  whole-plan Markdown. Full limits are in [testing.md](testing.md) section
  5.12.
- `app/build.gradle.kts` and `gradle.properties` are the source for the version
  (1.6.1/11 current release; the previous release is 1.6.0/10; targetSdk 37),
  the release signing variables and
  `android.includeDependencyInfoInApks=false`. The current public release is
  v1.6.1; the release APK named in section 6 is that v1.6.1 artifact. The
  v1.5.2, v1.5.1, v1.5, v1.4, v1.3, v1.2, v1.1 and v1.0 records are in their
  releases and in repository history.
