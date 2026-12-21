# AgentLAN security model

AgentLAN is a local-network-only product for a trusted home or office LAN. This
document describes the security controls in v1, the assumptions they rest on,
and the risks that remain. The normative wire requirements are in
[`docs/host-protocol.md`](host-protocol.md) sections 4 and 5; the product
requirements are in [`docs/product-brief.md`](product-brief.md) section 14.

## 1. Trust model and scope

AgentLAN assumes:

- The phone and the host computer are on the same private network, and the
  network is trusted. "Trusted" means you are comfortable with the devices on
  it and with the possibility that traffic on it can be observed.
- The host computer and its logged-in user account are trusted. Anyone with
  local access to the host computer can read the PIN file and the loopback
  pairing page.
- A device that has paired with the host (it knows the six-digit PIN) is
  trusted to read all of that host's sessions, send prompts, stop runs and
  answer approvals and questions. There is no multi-user separation: one PIN
  per host grants access to every session the host exposes.
- Harnesses (DSH, Pi and future adapters) and their data are trusted by the
  host adapter that runs them. AgentLAN does not sandbox a harness or scan its
  output.

AgentLAN has no cloud service, account, telemetry, remote access, relay or
tunnel. Hosts and clients talk only on the local network. A host serves plain
HTTP/1.1; v1 has **no TLS** on the LAN link. That is a deliberate scope choice,
not an oversight, and it sets the main limit of the security model: the PIN and
session cookie protect against casual access from other LAN devices that do not
know the PIN, not against someone who can capture or modify LAN traffic. Do not
use AgentLAN on public or untrusted Wi-Fi, and do not expose a host port to the
internet.

## 2. Network exposure

### 2.1 Private-LAN peer guard

Every host built with `hosts/shared` checks the remote IP of each HTTP request
and WebSocket upgrade before doing anything else. Only these peers are
accepted (`hosts/shared/src/network.js`):

- IPv4 private: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`
- IPv4 link-local: `169.254.0.0/16`
- IPv6 unique local: `fc00::/7`
- IPv6 link-local: `fe80::/10`
- Loopback: `127.0.0.0/8` and `::1`, accepted by default for the desktop client,
  the loopback pairing page and local tests. A host can disable loopback peers
  (`allowLoopback: false` on the shared server).
- IPv4-mapped IPv6 addresses (`::ffff:a.b.c.d`) are unwrapped before the check.

Rejected peers get `403` with error code `unauthorized` (a plain HTTP response
before the WebSocket handshake for upgrades). Public addresses, carrier-grade
NAT `100.64.0.0/10` (including Tailscale-style overlays), multicast, unspecified
addresses and anything that cannot be parsed are rejected. The guard only sees
the OS-provided remote address; clients cannot supply or override it.

Hosts bind to `0.0.0.0` by default so LAN devices can reach them. To restrict a
host to the computer itself, configure its bind address to `127.0.0.1` where
the host offers that option (DSH and Pi hosts expose bind/port configuration in
their own docs). Do not port-forward the host port on a router and do not rely
on UPnP. The app applies the same address policy on the phone before making a
request (see 2.3).

### 2.2 mDNS discovery

Hosts advertise `_agentlan._tcp.local` on the LAN with TXT records
`version=1`, `harness=<id>` and `name=<display name>`, plus an SRV record with
the host port and A records with private IPv4 LAN addresses. This intentionally
lets other devices on the LAN see that an AgentLAN host exists, its display
name and which harness it serves, and its LAN address and port. The PIN is not
in mDNS. Discovery is only a hint: clients fetch `GET /agentlan/v1/info` and
apply their own address policy before creating a connection. On shutdown the
host sends a goodbye with TTL 0.

v1.1 hardens the advertiser: it detects the physical LAN interfaces, binds its
mDNS socket per interface and advertises only on those, excluding
overlay/CGNAT default routes (for example a Tailscale or WireGuard route) that
previously swallowed the multicast announcement. The phone receives the
announcement over the shared Wi-Fi and resolves the service with Android's
`NsdManager`; it uses the resolved service name, port and TXT records (not the
unresolved `onServiceFound` service, whose port is 0 on Android 15). After a
host update the host process must be restarted to load the new binding; the
`node hosts/shared/scripts/mdns-diag.mjs --probe` diagnostic lists interfaces,
the multicast route and answering services, and the app logs redacted discovery
events under the `AgentLANDiscovery` tag. Discovery also requires the Wi-Fi
access point to forward multicast; typed address/PIN entry and QR pairing do not
use discovery.

### 2.3 Client-side LAN policy (Android)

The Android app applies the same LAN-only policy before any request
(`app/src/main/kotlin/dev/agentlan/mobile/net/LocalNetworkPolicy.kt`). It
accepts private IPv4 ranges (including loopback and link-local), private IPv6
ULA/link-local addresses and loopback, IPv4-mapped IPv6 literals, and local
names (`localhost`, single-label names and `.local` names). It rejects public
addresses, CGNAT/Tailscale-style overlays, multicast, unspecified addresses,
non-`http` schemes, credentials in the address and malformed input. The policy
is applied to manual entry, discovery results, pairing QR payloads and saved
connections, so the app does not contact a public or overlay address on the
user's behalf.

**Nearby-device permission (Android 13+).** The manifest declares
`android.permission.NEARBY_WIFI_DEVICES` with
`android:usesPermissionFlags="neverForLocation"`, `CHANGE_WIFI_MULTICAST_STATE` for
the multicast lock used while browsing, and `ACCESS_LOCAL_NETWORK` with
`tools:targetApi="37"` for a future target API. No location permission is
requested or used, and the app never reads or records location. The permission
only enables local mDNS discovery; the first-run flow asks with an in-app
rationale before the system dialog, handles denial and permanent denial with
inline banners and an `Open settings` path, and shows the status and actions in
Settings > Nearby devices. Android 10-12 needs no such permission. Manual
address/PIN entry and QR scanning never require it and remain available in every
permission state. Discovery is started only while the connect screen is active
and is stopped when it leaves. Addresses in discovery diagnostics are redacted,
and every discovered result is still checked by the LAN policy and confirmed
with `/info` before a connection is saved.

## 3. Authentication and sessions

### 3.1 PIN

- The PIN is six ASCII digits; leading zeros are significant. JSON numbers are
  not accepted for the PIN; it is always a string.
- The host stores it in `~/.config/agentlan/<harness>/pin`, created by the host
  on first start with mode `0600` inside a `0700` directory. Loose permissions
  are tightened when the file is loaded; a file that does not contain a
  six-digit PIN is rejected rather than used.
- The host prints the PIN on the console and on its loopback pairing page. The
  PIN never appears in `/info`, `hello`, events, error messages or logs. It is
  compared in constant time (`timingSafeEqual` over SHA-256 digests).
- To rotate the PIN, stop the host, remove the PIN file and start the host
  again; it creates a new random PIN. Sessions live only in host memory, so a
  restart also invalidates every session cookie.
- A failed login with a malformed PIN string still counts toward lockout.
  The rate limiting below is the main defence against guessing.

### 3.2 Login rate limiting and lockout

Defaults in the shared server (configurable in `createHostServer` options):

- **Login failures:** per peer IP, 5 failed attempts within 60 seconds lock the
  IP for 30 seconds. While locked, login returns `429 unauthorized` with
  `Retry-After` (seconds) and `data.retryAfterMs`; `data.remainingAttempts` is
  `0`. Other IPs are unaffected. A successful login clears the failure history
  for that IP.
- **General requests:** per peer IP, 300 HTTP requests and WebSocket upgrades
  within 60 seconds, then `429 unauthorized` with `Retry-After`.
- **WebSocket commands:** not individually rate limited. Each connection may
  queue at most 64 pending commands; further commands receive `busy`.

The login lockout is per IP and is not intended as protection against an
attacker who controls many LAN addresses; the trust model is a trusted LAN.
Keep the rate limits enabled on a shared LAN.

The PIN space is 1,000,000 values. With a trusted-LAN deployment and the login
lockout this is workable, but it is not internet-grade authentication. That is
why the peer guard, loopback-only pairing pages and the no-public-exposure rule
exist alongside it.

### 3.3 Session cookies

- `POST /agentlan/v1/login` with `{"pin":"123456"}` returns
  `Set-Cookie: agentlan_session=<token>; Path=/; HttpOnly; SameSite=Strict; Max-Age=<seconds>`.
- The token is 32 random bytes, base64url encoded. Sessions live in host memory
  with a sliding expiry (default 30 days, refreshed on authenticated use).
  Multiple devices may hold independent sessions. A host restart invalidates
  all sessions; clients re-login with their stored PIN.
- All endpoints except `GET /agentlan/v1/info` and `POST /agentlan/v1/login`
  require the cookie, including the WebSocket upgrade, the upload endpoint and
  the download endpoint. Credentials are never placed in URLs.
  `POST /agentlan/v1/logout` revokes the current token and clears the cookie.
- The login body is limited to 8 KiB and must be a JSON object with a string
  `pin`; larger bodies get `413 bad-request` with the connection closed.

### 3.4 Secrets on the phone

- Each connection's PIN is sealed with an Android Keystore AES-GCM key that
  never leaves the device, and only the sealed blob is stored in the app's
  private preferences (`app/src/main/kotlin/dev/agentlan/mobile/data/PinVault.kt`).
  A missing or undecryptable blob reads as absent so the user is asked again
  instead of crashing.
- The app disables Android backup (`android:allowBackup="false"` and data
  extraction rules) so sealed blobs are not copied off the device by backup.
- The session cookie is kept in memory only, never persisted and never logged.
  When a request or WebSocket upgrade is rejected with `401`, the app re-logins
  once with the stored PIN and reconnects
  (`app/src/main/kotlin/dev/agentlan/mobile/session/HostConnection.kt`). PINs
  and cookies are not written to logs or used in URLs. The Android app sets
  `usesCleartextTraffic="true"` because the LAN protocol is plain HTTP; it
  accepts only `http` schemes for hosts. Saved connection entries are
  re-validated against the LAN policy when loaded, so a tampered connection
  file cannot point the app at a public host.
- Removing a connection must remove its sealed PIN and any cached data for that
  connection; the app's connection management owns that cleanup.

### 3.5 Logging and redaction

`hosts/shared/src/logger.js` provides `createLogger` and `redactSecrets`.
The default sink writes to stderr and redacts:

- the host PIN value (when the logger is created with the host's
  `auth.secrets()`; the server's default logger does this),
- `agentlan_session=<token>` patterns,
- `"pin":"..."` patterns and `pin=<digits>` patterns,
- `Cookie:` / `Set-Cookie:` header text.

Server logs contain connection IDs, remote IP addresses, session IDs, command
names and error codes, file counts and timings. They do not contain request
bodies, PINs, cookies or uploaded bytes. Adapters must not log message text,
prompts, tool output, PINs, cookies or form fields. If you pass a custom logger
to `createHostServer`, include `secrets: () => host.auth.secrets()` so the PIN
value is redacted too. The repository's tests assert that logs contain no PIN,
cookie or upload bytes.

### 3.6 Notifications (Android)

Alert notifications are intentionally minimal and private
(`app/src/main/kotlin/dev/agentlan/mobile/alerts/`,
`app/src/main/kotlin/dev/agentlan/mobile/service/`):

- One foreground service (`AlertService`, `foregroundServiceType="connectedDevice"`)
  watches every saved connection with alerts enabled and a saved PIN.
  Connections without a saved PIN are not watched and say "Alerts need a saved
  PIN for this host." Its low-importance ongoing notification uses the "Alert
  service" channel (id 1001, title "AgentLAN alerts", text such as "Watching 1
  of 2 hosts").
- Channels: "Approvals and questions" (high importance), "Finished runs",
  "Errors" and "Alert service" (low, ongoing). Alert notifications use
  `VISIBILITY_PRIVATE`.
- Titles are "<connection name> · <chat title>" and bodies are "<event kind>:
  <short preview>". Event kinds are Approval needed, Choice requested, Text
  requested, Editor requested, Questions waiting, Run finished, Run stopped,
  Run failed, Host error and Chat error. Previews are single-line,
  control-cleaned and capped at 120 characters.
- PINs, cookies, tokens and full transcripts are never passed to notifications
  (unit-tested). Nothing is auto-sent: the service only calls `alerts.watch`
  and reads events. Answering an approval or question happens in the app's
  interaction sheet, never as a chat prompt from a notification.
- Notifications carry `agentlan://chat/<connectionId>/<sessionId>[?interaction=<interactionId>]`
  plus extras. Tapping opens the exact chat (selecting the connection if
  needed) and orders the pending interaction so its sheet appears first; run
  and error notifications open the chat at its current state; an unknown or
  removed connection is ignored safely.
- After every connect or reconnect the service calls `alerts.watch` and resyncs
  pending interactions from the snapshot: new pending interactions are posted
  and stale notifications are cancelled. Per-connection alert switches (default
  on) are in Settings and the connection edit sheet; turning alerts off for a
  connection withdraws its notifications while other eligible hosts keep being
  watched. The notification permission prompt is preceded by an explanation
  that alerts include the connection, chat, kind and a short preview and never
  PINs, cookies or full transcripts.
- **Background stop (v1.1).** The ongoing "AgentLAN alerts" notification adds
  a text action with the exact label `Stop AgentLAN`; it is a
  `PendingIntent` service command (`ACTION_STOP`), not a data-carrying
  broadcast, and performs the same complete stop as Settings > Background >
  `Stop AgentLAN`. Swiping AgentLAN from Recents also performs the complete
  stop. The stop cancels the foreground notification and every pending
  approval/question/run/error notification (tracked in a persistent
  `AlertNotificationLedger`, so they can be withdrawn even after a service
  restart), cancels the service scope and every `AlertHub` watcher/reconnect,
  stops the in-app WebSocket, sets a user-stopped mark, and stops the service
  with a non-sticky start so it is not resurrected. Back from the root and Home
  are ordinary leaving and keep alerts running: a short-lived Back-exit mark on
  the activity distinguishes a Back finish (which Android can report as task
  removal) from a Recents swipe. `cancelForeground` blocks late status reposts.
  Reopening the app clears the user-stopped mark and restarts the service for
  connections with alerts on and a saved PIN; saved connections, PINs, drafts,
  cache and settings are not deleted, and host-side sessions/runs are untouched.
  The stop is idempotent; notifications belonging to other apps are not
  touched.

## 4. Transport, WebSocket and framing

- Transport is plain HTTP/1.1 and WebSocket on the LAN link (no TLS in v1). See
  the trust model in section 1.
- The WebSocket upgrade is accepted only with a valid session cookie; a missing
  or invalid cookie gets a plain HTTP `401 unauthorized`, never `101`. The
  upgrade checks the path, private-LAN peer, rate limit and cookie in that
  order and writes JSON errors before the handshake on failure.
- `Sec-WebSocket-Version` must be `13` (`426 bad-request` otherwise); there are
  no subprotocols or negotiated extensions.
- RFC 6455 handling is implemented in `hosts/shared/src/websocket.js`: client
  frames must be masked; only text frames are supported (binary closes with
  `1003`); fragmentation is supported; invalid UTF-8 closes with `1007`;
  messages larger than 1 MiB close with `1009`; protocol violations close with
  `1002`; shutdown closes with `1001`.
- The server sends WebSocket pings (default every 30 seconds) and drops
  connections that do not answer with a pong. It caps pending commands per
  connection at 64 and answers extra commands with `busy`.
- A frame with malformed JSON or a non-object value produces a connection-level
  `bad-request` error and keeps the connection open. Command failures carry the
  frozen error code and a user-safe message; unexpected adapter failures are
  reported as `bad-request` with `Internal host error.` and logged server-side
  without details.

## 5. Uploads and workspace boundaries

### 5.1 Uploads

- `POST /agentlan/v1/upload` requires the session cookie and
  `multipart/form-data`. The shared server parses the body with a size limit,
  requires a non-empty `sessionId` field and at least one file part, and
  enforces limits before calling the adapter: default 4 files, 25 MiB per file
  (26214400 bytes) and a total request limit of `maxFileBytes * maxFiles + 1 MiB`
  (105906176 bytes with defaults). Limits are configurable and the per-file and
  per-count limits are advertised in `/info.upload`.
- The kind is derived from the part MIME type: `image/*` is `image`, everything
  else is `file`. Uploads whose kind is disabled by capabilities are rejected
  with `403 not-supported` and a `Not supported yet: ...` message. A host with
  no `saveUpload` handler returns `403 not-supported` (`Not supported yet: uploads.`).
- Filenames are sanitized by `writeUploadFile` (directory components and unsafe
  characters removed, length capped), bytes are stored as
  `<uploadId>-<sanitized name>` with mode `0600` in a `0700` directory and an
  existing file is never overwritten. The upload id is a random `up_...`
  reference, not a path.
- Adapters must store uploads inside allowed roots (for example the session
  workspace validated by the workspace browser). Pi stores general files in a
  host-managed folder inside the chosen workspace and returns `workspacePath`;
  DSH stores uploads in its own host-managed location and hands them to DSH.
  Uploads are not exposed through an upload-return URL in v1; the authenticated
  download endpoint can still stream any readable regular file, including an
  uploaded file, when its host path is requested (section 5.2).
- Uploaded content is not scanned for malware and is not executed by the host.
  It is passed to the harness; the harness's own sandboxing and approval rules
  apply. Treat uploads as untrusted input for the harness.
- On unexpected adapter failure during an upload the endpoint returns `500`
  with code `upload-failed` and message `Upload failed.`; the internal error is
  logged without the file bytes.

### 5.2 Local file downloads

- `GET /agentlan/v1/download` (capability `fileDownload`) requires the session
  cookie on every request, the private-LAN peer guard and the general HTTP rate
  limit. Missing or revoked cookies get `401 unauthorized`; a host with
  `fileDownload: false` gets `403 not-supported`.
- The user explicitly chose to allow **any absolute host file readable by the
  host account**, not only files under a workspace or configured root. This is
  a deliberate confidentiality boundary: a paired client with a valid session
  cookie can read any file the host user can read (documents, keys readable by
  that user, uploaded files, etc.) by supplying its absolute path. The PIN and
  sliding session cookie are the gate; hosts must stay LAN-only and must not
  expose the download endpoint to public peers.
- `path` accepts an absolute filesystem path or `file://` URI. Relative paths,
  empty values, NUL/over-long paths, directories, non-regular files (FIFOs,
  sockets, devices) and unreadable files are rejected with `400 bad-request`;
  a missing file is `404 not-found`. Files are opened with non-blocking flags
  and checked by descriptor (`fstat`) so special files cannot block or stream
  as downloads. Symlinks that resolve to a regular readable file are allowed.
- Successful responses stream the bytes with exact `Content-Length`,
  `Content-Type: application/octet-stream`, a safe `Content-Disposition`
  (ASCII fallback plus RFC 5987 UTF-8 `filename*`) and no-store/nosniff
  headers. There is no artificial size cap; files are streamed, not buffered in
  memory. `GET` only; `HEAD` and Range are not part of v1.
- Hosts must not log the download path, filename, file bytes, cookie or token.
  Clients must not put credentials in the URL. Downloaded content is untrusted
  data for the phone; hosts never execute it.

### 5.3 Workspace boundaries

- The shared workspace browser (`hosts/shared/src/workspace.js`) restricts
  browsing and workspace selection to explicit allowed roots (normally the
  user's home directory plus configured project roots). It expands a leading
  `~`, rejects paths outside the roots with `workspace-invalid`, and checks
  symlinks with `realpath` so a link cannot escape the roots. Only directories
  are listed; hidden folders are omitted by default; the listing is capped
  (default 500 entries) and marks `truncated` when capped.
- `workspace.browse` uses that browser. `sessions.create` requires a
  `workspaceId` that resolves to an existing allowed directory via
  `resolveWorkspace`; there is no implicit default workspace in v1. The
  `workspaceId` is the absolute folder path.
- `workspace.browse` paths are limited to 4096 characters by parameter
  validation; errors stay within the `workspace-invalid`, `not-found` and
  `not-supported` codes.

### 5.3 Loopback pages and pairing material

- Hosts serve extra pages through `adapter.handleHttp` after the peer guard and
  rate limit. These pages are outside the frozen wire contract but must enforce
  their own access policy. The v1 hosts restrict their pairing pages to
  loopback peers (the DSH page at `/pair` on port 3083 and the Pi pages at `/`,
  `/pairing` and `/index.html` on port 7691); non-loopback peers get `403`
  without the PIN.
  The shared helper for the check is `isLoopback(ctx.remoteAddress)`. The Pi
  desktop web client assets are served from `/desktop/app.js`,
  `/desktop/client.js` and `/desktop/app.css`; the page and every asset route
  are loopback-only (non-loopback peers get `403` without the PIN or
  JavaScript), with a strict same-origin Content Security Policy and no inline
  scripts. Its pairing QR is generated locally as inline SVG by the
  zero-dependency byte-mode encoder in `hosts/pi/src/qr.js`; no external script
  or network resource is needed. Any desktop page served by a host uses the
  same AgentLAN protocol as the phone.
- The pairing URI (`agentlan://pair?...`) and the QR code that encodes it carry
  the host, port, harness and the six-digit PIN. Treat them as secrets: do not
  screenshot or paste them publicly, and show them only on loopback pages or
  the host console. Clients apply their own LAN address policy to the host in
  the URI before connecting, and a client that cannot parse a URI rejects it
  without creating a connection. The PIN is never placed in a URL path or query
  for the HTTP API itself; the pairing URI is a separate, explicit pairing
  channel.

## 6. Data at rest and in transit

- **In transit:** everything on the LAN link is plain HTTP/WebSocket in v1:
  login PIN, session cookie, chat text, uploads and transcripts. There is no
  transport encryption and no certificate verification. This is the main
  residual risk (section 7). The v1.3 read-only sandbox policy includes a host
  workspace path; it is sent only on the authenticated WebSocket (`hello`,
  `catalog` and session summaries), never in the unauthenticated `/info`
  response (which carries only the `sandboxPolicy` capability flag). Agent
  update rows carry background agent/team report text, closing messages and
  team metadata in `sessions.open` and `transcript` snapshots on the
  authenticated WebSocket only; `/info` carries only the `agentUpdates` flag.
- **On the host:** the PIN file is mode `0600` in a `0700` directory; uploads
  are mode `0600` in `0700` directories. The Pi launcher keeps its runtime state
  under `~/.config/agentlan/pi/run` (directory `0700`): `host.json` (mode
  `0600`) holds the PID, port, loopback URL, PIN, LAN addresses and pairing
  URIs, and the launcher logs are mode `0600` and never contain the PIN because
  the launcher runs the host with `--no-banner`. `host.json` is removed on
  graceful shutdown and by `stop.sh`. Session history belongs to the harness or
  host adapter (for example DSH session storage or Pi session files) and is not
  encrypted by AgentLAN. Host logs are plain text on the host; protect them like
  any other local data. The host keeps no per-client state beyond the live
  WebSocket connection: closing the connection drops subscriptions and alert
  flags.
- **On the phone:** sealed PIN blobs are in app-private preferences under an
  Android Keystore AES-GCM key; app backup is disabled. The offline transcript
  cache and per-chat drafts live in the app's private storage; cached
  transcripts are read-only and Send is disabled while offline. Drafts persist
  across restarts. Nothing is auto-sent when a connection returns.
- **No cloud:** there is no telemetry, analytics, crash uploader or cloud sync
  in the product. Hosts and clients make no internet calls as part of the
  protocol. Dependencies are fetched at build time, not at run time (the hosts
  have no third-party Node dependencies).

## 7. Residual risks and limitations

| Risk | v1 status and mitigation |
| --- | --- |
| LAN eavesdropping or tampering | Plain HTTP/1.1 with no TLS. Use only on a trusted LAN; do not use public Wi-Fi. This is a deliberate v1 scope limit. |
| PIN guessing | Six digits (1,000,000 values) with per-IP login lockout (5 failures in 60 s → 30 s lock). An attacker with many LAN addresses or network observation is out of scope for the trusted-LAN model. |
| Loopback pages | Anyone with local access to the host computer can open a pairing page and read the PIN; the page is loopback-only, not LAN-accessible. Lock the computer; stop hosts when not needed. |
| Paired device has full access | One PIN grants all sessions on that host, including answering approvals. Remove a device's access by rotating the PIN and restarting the host; sessions are in memory and restart invalidates cookies. |
| mDNS visibility | Advertises host name, harness, address and port on the LAN by design; no PIN in mDNS. v1.1 binds the advertiser to physical LAN interfaces and excludes overlay/CGNAT routes, but the advertisement is still visible to the local network. |
| Network permission | Android 13+ needs the nearby-devices permission for Wi-Fi discovery (`neverForLocation`; no location is requested or used). Manual address/PIN and QR pairing do not need it. A denied permission disables automatic discovery only. |
| Background stop relies on app callbacks | The Back/Recents distinction uses an explicit Back-exit mark because Android can report a Back finish as task removal; a force-stop or system kill bypasses the app's stop path. Hosts keep their own sessions and runs regardless. |
| Uploads | Not malware-scanned and never served back over HTTP; storage placement and boundaries are enforced. The harness must treat them as untrusted input. |
| Harness behaviour | AgentLAN passes prompts, answers and files to the harness; what the harness runs or sends elsewhere is governed by DSH/Pi and the host adapter, not by this protocol. |
| Configurable limits | Rate limits and the peer guard are configurable in `createHostServer`. Do not disable them on a shared LAN; `allowLoopback:false` can reduce exposure for loopback pages and the desktop client. |
| Logs | Protected only by file permissions. They can reveal host addresses, session IDs and activity patterns even though PINs and cookies are redacted. Discovery diagnostics log redacted events without PINs or full endpoints. |
| No independent audit | AgentLAN v1 has not undergone an independent third-party security audit. Review the code and threat model before relying on it in a sensitive environment. |
| Availability | Sessions are in host memory; a host restart logs every device out and loses any live run on that host. There is no clustering or failover. |

## 8. Operational guidance

- Run hosts only on a private network you trust, behind a firewall that allows
  only your LAN subnet to reach the host port if possible. Never forward the
  host port to the internet, and do not set up a tunnel.
- Share the PIN and pairing QR only through the host console or its loopback
  page. Treat screenshots of the pairing page as secrets. If a PIN leaks, stop
  the host, remove `~/.config/agentlan/<harness>/pin` (or rotate it through the
  host), and start it again; the new PIN is required on every device because
  sessions do not persist across a restart.
- Keep the host computer locked. The pairing page is reachable by any local
  user or process while the host runs.
- Keep the host port bound to the LAN interface you use. If you only need the
  desktop page or local development, bind to `127.0.0.1`.
- Do not put secrets in prompts or uploaded files that you would not put in a
  plain LAN service.
- Keep logs and verification artifacts private. The protocol forbids PINs,
  cookies and upload contents in logs, but logs still contain LAN addresses and
  session IDs. Do not paste raw logs or transcripts into public issue trackers.
- Keep Node.js and the Android build dependencies current. The hosts have zero
  third-party npm dependencies; Android dependencies are listed with their
  licences in [`THIRD_PARTY.md`](../THIRD_PARTY.md).
- Report suspected vulnerabilities privately to the maintainers; do not include
  PINs, cookies, tokens, private addresses or transcripts in reports.
