# AgentLAN Host Protocol v1

Status: **frozen v1** (protocol version `1`).

This document is the normative wire contract between the AgentLAN Android app,
the loopback desktop client, and every AgentLAN host (DSH, Pi and future
harness adapters). The executable form of the contract is the Node package in
[`hosts/shared`](../hosts/shared); `hosts/shared/test/contract.test.js` checks
that this document and the code stay in sync.

The key words MUST, MUST NOT, SHOULD and MAY are used as in RFC 2119. A change
that would break a v1 client or host requires a new protocol version.

Contents:

1. Scope and roles
2. Discovery (mDNS)
3. Pairing QR code
4. Transport, peers and authentication
5. HTTP API
6. WebSocket transport and message envelopes
7. Hello, capabilities and catalogs
8. Data objects
9. Commands
10. Events
11. Reconnect and snapshot rules
12. Host adapter contract (`hosts/shared`)
13. Conformance checklist
14. Versioning

---

## 1. Scope and roles

- A **host** runs on a computer on the local network and exposes one harness
  (`dsh` or `pi` in v1) through this protocol. The host is built with
  `hosts/shared` plus a harness adapter (`hosts/dsh`, `hosts/pi`).
- A **client** is the AgentLAN Android app, or a loopback-only desktop page
  served by a host. Clients keep a flat list of named connections; each
  connection is one host address and port.
- **Harness identifiers** are lowercase `[a-z0-9][a-z0-9-]{0,31}`, for example
  `dsh` and `pi`. A v1 client that does not know a harness MUST show a clear
  "not supported yet" message instead of attempting to chat. Harness identity
  never changes the wire format.
- **LAN only.** Hosts and clients talk only on the local network. There is no
  cloud, relay, tunnel or public endpoint. Hosts enforce a private-LAN peer
  guard (section 4).
- **Plain HTTP/1.1** is used in v1. There is no TLS on the LAN link; the PIN and
  session cookie are protected by the private-LAN peer guard and the session
  design, not by transport encryption. Hosts MUST NOT expose a public
  interface.

Default ports: DSH host `3083`, Pi host `7691`.

---

## 2. Discovery (mDNS)

A host advertises itself with a minimal multicast DNS responder:

- **Service type:** `_agentlan._tcp` (full name `_agentlan._tcp.local`).
- **Instance name:** `<name>._agentlan._tcp.local`, where `<name>` is the
  display name with `.` replaced by `-`, control characters removed and at most
  63 UTF-8 bytes.
- **SRV:** target `<host-label>.local`, port = the host HTTP/WebSocket port.
- **A records:** private IPv4 LAN addresses detected on the machine (or
  configured explicitly). Hosts SHOULD NOT advertise non-private addresses.
  v1 does not advertise AAAA records.
- **Interface selection:** announcements and query responses are sent on the
  LAN interface that owns the advertised address, with the multicast group
  joined and the outgoing multicast interface set on that interface. A host
  with several LAN interfaces advertises only the addresses of the interface
  each message goes out on. Relying on the OS default multicast route is not
  enough: a VPN or overlay route can capture 224.0.0.251 and hide the host
  from the LAN.
- **TXT records** (all three keys are required):
  - `version=1` - protocol version
  - `harness=<harness id>` - for example `harness=dsh` or `harness=pi`
  - `name=<display name>` - the name shown in the client connection list
- TTL is 120 seconds. A host announces on startup and sends a goodbye (TTL 0)
  on shutdown.
- The responder answers PTR queries for `_agentlan._tcp.local` and SRV, TXT, A
  and ANY queries for its instance and target names. Legacy unicast queries
  (source port other than 5353) are answered directly to the querier, and a
  question with the QU (unicast-response) bit set is answered directly even
  when the querier uses port 5353. Android's `NsdManager` sends its first
  discovery query with QU set and retries with QM (multicast). Multicast
  announcements and responses use DNS message ID 0; direct unicast replies
  echo the query ID.

Discovery only yields a host and port. A client MUST fetch `GET /agentlan/v1/info`
to confirm the harness and display name before creating a connection; TXT
values are a discovery hint. Clients MUST reject non-private addresses returned
by discovery.

Connections can also be added manually (LAN address, port, PIN) or by scanning
a pairing QR code (section 3).

---

## 3. Pairing QR code

Hosts that show a pairing page (DSH loopback page, Pi desktop page) MAY offer a
QR code whose payload is a pairing URI:

```
agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=Desk%20DSH
```

- `v` is required and MUST be `1`.
- `host` is required: an IPv4 address, an IPv6 address in brackets, or a LAN
  hostname (`[A-Za-z0-9._:[\]-]{1,253}`).
- `port` is required and numeric, 1-65535.
- `pin` is required and exactly six digits. Leading zeros are significant.
- `harness` is required and matches the harness identifier pattern. Unknown
  harnesses are valid on the wire; the client shows "not supported yet".
- `name` is optional, trimmed and at most 128 characters.

The host field is percent-encoded by `URLSearchParams` and decoded by the
client. Clients apply their own private-LAN address policy to `host` before
connecting. A client that cannot parse a pairing URI rejects it without
creating a connection.

---

## 4. Transport, peers and authentication

### 4.1 Private-LAN peer guard

Hosts accept TCP peers only when the remote IP address is one of:

- IPv4 private: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`
- IPv4 link-local: `169.254.0.0/16`
- IPv6 unique local: `fc00::/7`
- IPv6 link-local: `fe80::/10`
- Loopback (`127.0.0.0/8`, `::1`), accepted by default for the desktop client,
  the loopback pairing page and local tests; a host MAY disable loopback peers.
- IPv4-mapped IPv6 addresses (`::ffff:a.b.c.d`) are unwrapped before checking.

Rejected: public addresses, carrier-grade NAT `100.64.0.0/10` (including
Tailscale-style overlays), multicast, unspecified addresses and anything that
cannot be parsed.

The guard applies to every HTTP request and every WebSocket upgrade. Rejected
HTTP requests receive `403` with error code `unauthorized`; rejected upgrades
receive `403` as a plain HTTP response before the WebSocket handshake.

### 4.2 PIN

- The PIN is a six-character string of digits. Leading zeros are significant;
  JSON numbers are not accepted for the PIN.
- The host stores the PIN in a file at
  `~/.config/agentlan/<harness>/pin` (created with mode `0600` inside a `0700`
  directory). A host MUST NOT loosen those permissions; an existing loose
  permission is tightened on load; a file that does not contain a six-digit PIN
  is rejected.
- The host creates a random PIN on first run and prints it to the console and
  the loopback pairing page. `POST /agentlan/v1/login` compares the submitted
  PIN in constant time.
- The PIN is never logged and never appears in `hello`, `/info`, events or
  error messages. A host MAY rotate the PIN file while stopped.

### 4.3 Login, cookies and sessions

- The session cookie is named `agentlan_session`.
- `POST /agentlan/v1/login` with `{"pin":"123456"}` returns `200` and a
  `Set-Cookie` header:
  `agentlan_session=<token>; Path=/; HttpOnly; SameSite=Strict; Max-Age=<seconds>`.
- The token is an opaque random value (32 random bytes, base64url). Sessions
  live in host memory. They have a sliding expiry (default 30 days; refreshed
  on each authenticated use) and are lost when the host restarts. Clients store
  the PIN in Android Keystore-backed storage and re-login when a request returns
  `401 unauthorized`.
- All endpoints except `GET /agentlan/v1/info` and `POST /agentlan/v1/login`
  require the session cookie. The WebSocket upgrade requires the session
  cookie in the `Cookie` header; credentials MUST NOT be put in URLs.
- `POST /agentlan/v1/logout` revokes the session and clears the cookie.
- Multiple sessions (multiple devices) are allowed and independent.

### 4.4 Rate limiting

- **Login failures:** per peer IP, default 5 failed attempts within 60 seconds
  lock the IP for 30 seconds. While locked the host responds `429` with code
  `unauthorized`, `Retry-After` (seconds), and `data.retryAfterMs`. Malformed
  PIN strings count as failures. A successful login clears the failure history
  for that IP. Other IPs are unaffected.
- **General requests:** per peer IP, default 300 HTTP requests/upgrades within
  60 seconds, then `429` with code `unauthorized`, `Retry-After`, and
  `data.retryAfterMs`.
- **WebSocket commands:** not individually rate limited. Each connection may
  queue at most 64 pending commands; further commands receive `busy`.
- Limits are configurable in the host server and SHOULD NOT be disabled on a
  shared LAN.

### 4.5 Logging

Hosts MUST NOT write PIN values, session cookie tokens or uploaded file
contents to logs. Shared logging helpers redact known secrets and credential
patterns. Do not log request bodies, `Cookie`/`Set-Cookie` headers or query
strings containing secrets.

---

## 5. HTTP API

All HTTP responses except the streaming `GET /agentlan/v1/download` response
(section 5.5) are JSON with `Content-Type: application/json; charset=utf-8`,
`Cache-Control: no-store` and an accurate `Content-Length`. Successful
responses use the documented object shape; failures use:

```json
{ "type": "error", "code": "bad-request", "message": "Human readable detail.", "data": { } }
```

`data` is optional and only present when documented or useful. Error codes are
frozen (section 5.1). The response status follows the table below unless a
specific endpoint says otherwise.

| Error code | Meaning | Default HTTP status |
| --- | --- | --- |
| `unauthorized` | Missing/invalid session, wrong PIN, rate limited, or non-LAN peer | 401 (403 for peer guard and disabled capability, 429 for rate limits) |
| `not-supported` | The harness does not support this feature yet | 403 |
| `not-found` | Unknown session, interaction, folder or endpoint | 404 |
| `busy` | The session is already working; a prompt without `delivery` (or another busy-gated operation) is not allowed | 409 |
| `bad-request` | Malformed JSON/multipart, invalid parameters, unknown command, or an unexpected host failure (`Internal host error.`) | 400 |
| `interaction-closed` | The interaction was already answered, expired or cancelled | 409 |
| `workspace-invalid` | Workspace/folder is outside allowed roots or is not a directory | 400 |
| `upload-failed` | Upload storage failure or size/count limit | 400 (413 for size/count limits) |

Hosts MUST NOT emit error codes outside this list. Unknown paths return `404`
with code `not-found`; wrong HTTP methods return `405` with code `bad-request`
and an `Allow` header.

### 5.1 `GET /agentlan/v1/info`

Unauthenticated, peer guarded, rate limited. This is how a client detects the
harness behind a discovered or manually entered address.

```json
{
  "protocol": 1,
  "harness": "dsh",
  "name": "Desk DSH",
  "version": "0.1.0",
  "capabilities": { "rename": true, "pin": true, "archive": true, "deliveryTicks": true, "sandboxPolicy": true },
  "auth": { "cookie": "agentlan_session", "pinLength": 6 },
  "endpoints": {
    "info": "/agentlan/v1/info",
    "login": "/agentlan/v1/login",
    "logout": "/agentlan/v1/logout",
    "upload": "/agentlan/v1/upload",
    "download": "/agentlan/v1/download",
    "ws": "/agentlan/v1/ws"
  },
  "upload": { "maxFileBytes": 26214400, "maxFiles": 4 }
}
```

`capabilities` always contains every capability key from section 7 (booleans).
The response contains no secrets and no session data. Clients MUST ignore
unknown fields. `/info` is unauthenticated, so it carries the `sandboxPolicy`
capability flag but never the `sandbox` policy object (which includes a
workspace path); hosts send that only in the authenticated `hello`, `catalog`
and session summaries.

### 5.2 `POST /agentlan/v1/login`

Request body: `{"pin":"123456"}` (JSON, at most 8 KiB).

- `200` on success:
  - `Set-Cookie: agentlan_session=<token>; Path=/; HttpOnly; SameSite=Strict; Max-Age=<seconds>`
  - body: `{"ok":true,"protocol":1,"harness":"dsh","name":"Desk DSH","version":"0.1.0","expiresAt":1800000000000}`
- `400 bad-request`: body is not JSON, is not an object, or `pin` is not a
  string.
- `401 unauthorized`: wrong PIN. `data.remainingAttempts` is included while the
  IP is not locked.
- `429 unauthorized`: the IP is locked out. `Retry-After` header and
  `data.retryAfterMs` are included; `data.remainingAttempts` is `0`.
- `413 bad-request`: body larger than 8 KiB.

### 5.3 `POST /agentlan/v1/logout`

Requires the session cookie. Revokes the token, clears the cookie with
`Max-Age=0` and returns `200 {"ok":true}`. Without a valid cookie it returns
`401 unauthorized`.

### 5.4 `POST /agentlan/v1/upload`

Authenticated multipart upload for images and files.

- Requires the session cookie (`401 unauthorized` otherwise).
- `Content-Type: multipart/form-data; boundary=...`.
- Form fields:
  - `sessionId` (required): the session the upload belongs to. Clients create
    a session first, then upload, then reference the upload in
    `session.prompt`.
  - other fields are passed to the host adapter and ignored by the protocol.
- File parts: one or more parts with a `filename`; the part field name is
  ignored (clients normally use `file`). An empty `filename` is skipped.
- Kind is derived from the part MIME type: `image/*` is `image`, everything
  else is `file`. Hosts MUST reject uploads whose kind is disabled in
  `capabilities` (`403 not-supported`, for example
  `Not supported yet: image attachments.`).
- Defaults: at most 4 files, at most 25 MiB per file (26214400 bytes), total
  request at most the per-file limit times the file limit plus 1 MiB. Limits
  are advertised in `/info.upload`.
- Response `200`:

```json
{
  "attachments": [
    { "id": "up_3Qx8Zk2...", "name": "photo.jpg", "mime": "image/jpeg", "size": 12345, "kind": "image", "sha256": "..." },
    { "id": "up_9Ab1...", "name": "report.pdf", "mime": "application/pdf", "size": 2048, "kind": "file", "workspacePath": ".agentlan/uploads/s1/up_9Ab1-report.pdf" }
  ]
}
```

  `id` is the upload reference used in `session.prompt` (`attachments[].uploadId`).
  `name` is the original filename for display. `workspacePath`, when present,
  is the host-relative path where the file was stored inside the session's
  workspace (Pi general files). `sha256` may be present.
- Hosts sanitize filenames and store uploads under the session; uploads are not
  exposed through an upload-return URL in v1. The authenticated download
  endpoint (section 5.5) can still stream any regular readable file, including
  an uploaded file, when its host path is requested. On Pi, general files are
  stored in a host-managed folder inside the chosen workspace and the path
  reference is given to the model.
- Errors:
  - `400 bad-request`: malformed multipart, missing/empty `sessionId`, or no
    files.
  - `403 not-supported`: kind disabled by capability, or the host has no
    upload handler.
  - `413 upload-failed`: too many files, file too large, or request too large.
  - `400 workspace-invalid` / `404 not-found`: propagated from the host when
    the session/workspace cannot accept uploads.
  - `500 upload-failed` (`Upload failed.`): unexpected host failure.

### 5.5 `GET /agentlan/v1/download`

Authenticated streaming download of a local host file. Capability:
`capabilities.fileDownload` (section 7).

- Requires the session cookie on every request (`401 unauthorized` otherwise);
  the LAN peer guard and general HTTP rate limit apply before this handler.
- Query parameter `path` (required): an absolute host filesystem path or a
  `file://` URI. Clients MUST percent-encode the value (spaces, `#`, `?`,
  unicode). The host accepts any regular file readable by the host account,
  not only files under the workspace or configured roots; symlinks are
  followed to a regular file. Relative paths, empty values, NUL bytes,
  directories and non-regular files (FIFOs, sockets, devices) are rejected;
  unreadable files are rejected too.
- A successful `200` response streams the file bytes with:
  - `Content-Type: application/octet-stream`
  - exact `Content-Length` from the opened file's size; there is no artificial
    download size cap, and large files are streamed rather than buffered
  - `Content-Disposition: attachment; filename="<ASCII fallback>";
    filename*=UTF-8''<RFC 5987 value>` derived from the file basename, so
    spaces and unicode names download safely
  - `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`
  The body is raw file bytes, not JSON.
- Errors:
  - `400 bad-request`: missing or empty `path`, a relative path or invalid
    `file://` URI, NUL or over-long path, a directory, a non-regular file, or a
    file the host account cannot read.
  - `401 unauthorized`: missing or invalid session cookie.
  - `403 not-supported`: `capabilities.fileDownload` is false.
  - `404 not-found`: the file does not exist.
  - `405 bad-request`: any method other than `GET` (`Allow: GET`).
  - `429 unauthorized`: the general HTTP rate limit was exceeded.
- `GET` only; `HEAD` and Range requests are not part of v1.
- Hosts MUST NOT log the path, file bytes, cookie or token; clients MUST NOT
  put credentials in the URL.

### 5.6 Host HTTP extension

A host adapter MAY handle HTTP paths outside `/agentlan/v1/` through
`adapter.handleHttp`. This is how the DSH loopback pairing page and the Pi
desktop page are served. These paths are not part of the wire contract, but
they MUST enforce their own access policy (for example loopback-only) and MUST
NOT expose the PIN to non-loopback peers. Unhandled paths fall through to
`404 not-found`.

---

## 6. WebSocket transport and message envelopes

### 6.1 Connection

- Endpoint: `GET /agentlan/v1/ws` with a WebSocket upgrade.
- Before the `101` handshake the host checks, in order: endpoint path, private
  LAN peer, rate limit, session cookie. Failures are plain HTTP JSON errors
  (`404 not-found`, `403/401/429 unauthorized`). An invalid or missing cookie
  gets `401 unauthorized`; never `101`.
- `Sec-WebSocket-Version` must be `13` (`426 bad-request` otherwise). No
  subprotocols or extensions are negotiated.
- RFC 6455: client frames MUST be masked; only text frames are supported
  (binary frames close with `1003`); fragmentation is supported; invalid UTF-8
  closes with `1007`; messages larger than 1 MiB close with `1009`; protocol
  violations close with `1002`.
- The host sends WebSocket ping frames (default every 30 seconds) and closes
  connections that do not answer pong. Clients rely on protocol-level ping/pong
  (OkHttp handles this automatically). On shutdown the host closes connections
  with code `1001`.
- Immediately after the handshake the host sends exactly one `hello` message
  before any result, error or event.

### 6.2 JSON Lines

Each WebSocket text frame carries JSON Lines: one or more JSON objects
separated by newlines. The host sends exactly one compact JSON object per text
frame (no trailing newline). A client frame MAY contain several command lines;
they are processed in order. Blank lines are ignored. A frame that is not
valid JSON, or a JSON value that is not an object, produces an `error` message
with `scope: "connection"` and no `id`; the connection stays open.

### 6.3 Envelopes

Client to host:

```json
{ "type": "command", "id": "c17", "command": "sessions.list", "params": { "filter": "active" } }
```

- `id`: string of 1-64 printable ASCII characters (`0x21-0x7e`, no spaces),
  unique among in-flight commands on the connection.
- `command`: one of the names in section 9.
- `params`: object; may be omitted or null, treated as `{}`. Unknown fields are
  ignored. Parameters are validated by the host before the adapter runs.

Host to client:

```json
{ "type": "result", "id": "c17", "data": { "sessions": [] } }
```

- `result` always means success and carries `data`.
- `error` reports failure. When `id` is present it is the reply to that
  command. When `id` is absent it is an unsolicited event:

```json
{ "type": "error", "id": "c18", "code": "busy", "message": "The chat is already working." }
{ "type": "error", "code": "bad-request", "message": "Malformed JSON.", "scope": "connection" }
```

  `scope` is one of `command` (implied when `id` is present), `connection`,
  `session` or `alerts`. `data` is optional. Error codes are the frozen list in
  section 5; unexpected adapter failures are reported as `bad-request` with
  `Internal host error.`.
- Capability gating happens before parameter validation. A disabled feature
  always returns `not-supported` with a message of the form
  `Not supported yet: <label>.` (for example `Not supported yet: archiving chats.`).
  A command with no adapter handler also returns `not-supported`.
- Unknown command names return `bad-request` (`Unknown command: <name>`).
- Commands are validated and executed sequentially per connection in arrival
  order; different connections run concurrently. A host may publish events
  while a command is executing, so events can arrive before that command's
  result. Clients MUST tolerate events for a session before its
  `sessions.open` result.
- Events are host to client messages whose `type` is one of `session`,
  `transcript`, `assistant`, `thinking`, `tool`, `run`, `delivery`,
  `interaction`, `catalog` (section 10), or unsolicited `error`.

---

## 7. Hello, capabilities and catalogs

The first message on every WebSocket connection:

```json
{
  "type": "hello",
  "protocol": 1,
  "harness": "dsh",
  "name": "Desk DSH",
  "version": "0.1.0",
  "serverTime": 1800000000000,
  "capabilities": { "rename": true, "pin": true, "archive": true, "sandboxPolicy": true, "agentUpdates": true },
  "sandbox": {
    "mode": "workspace-write",
    "modeLabel": "Workspace Write",
    "workspaceRoot": "/home/me/projects/site",
    "approval": "ask",
    "approvalLabel": "Ask when approval is needed",
    "preset": "workspace-write",
    "presetLabel": "Workspace Write",
    "presets": [
      { "id": "read-only", "label": "Read Only" },
      { "id": "workspace-write", "label": "Workspace Write" },
      { "id": "danger-full-access", "label": "Full access" }
    ],
    "editable": false
  },
  "models": [
    {
      "id": "deepseek-flash",
      "label": "DeepSeek Flash",
      "provider": "deepseek",
      "supportsVision": false,
      "supportsThinking": true,
      "thinking": [
        { "id": "low", "label": "Low" },
        { "id": "high", "label": "High" }
      ],
      "defaultThinking": "low"
    },
    {
      "id": "deepseek-chat",
      "label": "DeepSeek Chat",
      "provider": "deepseek",
      "supportsVision": false,
      "supportsThinking": false,
      "thinking": []
    }
  ],
  "thinking": [
    { "id": "low", "label": "Low" },
    { "id": "high", "label": "High" }
  ],
  "defaultModel": "deepseek-flash",
  "defaultThinking": "low"
}
```

- `protocol` is `1`. A client that does not support the protocol MUST show a
  clear "not supported yet" message and close the connection.
- `harness` identifies the adapter. `name` and `version` are display values.
  `serverTime` is the host clock in milliseconds since the Unix epoch.
- `capabilities` contains every key below as a boolean. Missing keys are
  treated as `false`; unknown keys are ignored.
- `models` and `thinking` are the picker catalogs. Each model has `id`,
  `label` and optional `provider`, `supportsVision`, `supportsThinking`. Each
  thinking level has `id` and `label`. `defaultModel`/`defaultThinking` are
  optional. A session summary reports the current `model` and `thinking`.
  `hello` is the initial catalog snapshot. If the host's model/thinking
  catalog or derived capabilities change while a connection is open, the host
  publishes the additive `catalog` event (section 10.9) with a full
  replacement; reconnecting also fetches a refreshed `hello`. Hosts refresh
  their catalog from the harness's own runtime picker source before `hello`
  and `/info`, so a slow provider registration does not leave stale empty
  catalogs.
- Thinking levels are **model-driven**: the host mirrors the levels the
  selected model currently advertises at runtime and preserves their ids,
  labels and order verbatim. A client MUST NOT hardcode known level sets or
  assume the same levels apply to another model. Host adapters MUST NOT
  hardcode level sets by model id or provider name; they derive each model's
  list from the harness runtime (for DSH, the same model catalog the DSH
  picker reads) and pass arbitrary ids/labels/order through.
- `models[].thinking` (optional, additive within protocol 1): the array of
  `{ "id", "label" }` thinking levels valid for **that** model, in display
  order. Level ids and labels are arbitrary host strings and their order is
  significant. An empty array means the model has no levels. When the field is
  absent, a client uses the legacy fallback: no levels when
  `supportsThinking` is `false`, otherwise the top-level `thinking` catalog.
- `models[].defaultThinking` (optional): the model's default level id. It MUST
  be one of that model's `thinking` ids; an unknown value is ignored. It is
  absent when the harness has no model default for that model (for example a
  DSH model without `reasoning.defaultEffort`, which uses the provider
  default), and for a model with no levels.
- Top-level `thinking` remains the union catalog for old clients and is not
  removed. Top-level `defaultThinking` remains the new-chat level for the host
  default model, which can differ from that model's `models[].defaultThinking`
  when the harness has a saved default selection (DSH `agentDefaultModel`,
  Pi's saved default level). It is omitted when the harness default model has
  no level (no levels, or a provider default).
  Old clients ignore the per-model additions and keep using the union; hosts
  still reject a level that is not valid for the session's model, so an old
  client can receive `bad-request` and must not treat that as support for the
  invalid pair.
- The model catalog may contain a model with `thinking: []`; clients hide the
  thinking affordance for that model even when the top-level union is
  non-empty.
- A session summary's `model`/`thinking` pair is always valid: when `thinking`
  is present and `model` is known, `thinking` is one of that model's `thinking`
  ids in the current catalog (the initial `hello` or the latest `catalog`
  event). Hosts normalize pairs on `session.setModel`, `sessions.create` and
  every summary they return, and republish affected summaries when a catalog
  refresh changes a model's levels. A summary omits `thinking` when the model
  has no levels, and may also omit it when the harness uses its provider
  default (DSH model without `reasoning.defaultEffort`, no explicit session
  effort); clients show their model-default/first-level fallback without
  writing it back as an explicit level.
- Selected-model changes are session updates: when the session's selected model
  or its valid thinking level changes (from AgentLAN, the desktop, or a catalog
  refresh), hosts publish a `session` `updated` event to connections that have
  the session open. Open clients never keep an invalid pair.
- The app gates every UI affordance on capability flags, never on the harness
  name. A catalog refresh may change the derived `modelPicker` /
  `thinkingPicker` flags (for example when providers or credentials appear);
  the `catalog` event carries the complete refreshed capabilities.
- `sandbox` (optional, additive within protocol 1, v1.3): the host's current
  default sandbox/permission policy for new sessions, present only when
  `capabilities.sandboxPolicy` is true. It uses the `SandboxPolicy` shape in
  section 8.8. `/info` carries only the capability flag, never this object.
  The `catalog` event (section 10.9) replaces it when the host default changes,
  and every `SessionSummary.sandbox` carries the effective policy for that
  session. Hosts without an analogous policy advertise `sandboxPolicy: false`
  and send no `sandbox` fields.
- `agentUpdates` (optional, additive within protocol 1, v1.3): when true the
  host normalizes subagent and Agent Teams updates into `agentUpdate`
  transcript items (section 8.9) carried by `sessions.open` and live
  `transcript` events. DSH advertises `true`; Pi advertises `false` (it has no
  subagent or agent-team runtime). The rows are ordinary transcript items, so
  they add no command, event type or data object of their own.
- `fileDownload` (optional, additive within protocol 1, v1.5): when true the
  host serves authenticated `GET /agentlan/v1/download` (section 5.5), which
  streams any regular file readable by the host account to the phone. DSH and
  Pi advertise `true`. The capability gates only the download affordance; the
  endpoint still requires the session cookie and enforces the LAN peer guard
  on every request. Hosts without the shared download endpoint advertise
  `false` and clients MUST hide the download action.
- `questionCustomAnswers` (optional, additive within protocol 1, v1.5): when
  true, option-based ask-questions interactions may carry the additive
  `allowCustom` and `multiSelect` fields (section 8.6) and answers may carry
  `custom` and `selected`. DSH advertises `true` (its web asking-question tool
  accepts an "Other"/custom typed answer for single-select, multi-select and
  batched questions); Pi advertises `false` (Pi's extension dialogs are
  confirm/select/input/editor without a custom option row). Hosts without these
  rich fields keep the original `optionId`/`text` shape; clients MUST hide the
  custom-answer and multi-select affordances unless the capability is advertised
  and the interaction/question carries the matching field.
- `autocomplete` (optional, additive within protocol 1, v1.5.1): when true the
  host serves `session.autocomplete` (section 9.13), the `/` candidates of the
  harness message input (shape in section 8.10). Without the additive `include`
  field this is the prompt-capable catalog: DSH advertises `true` when its
  `sessionSkillCatalog` service is mounted and lists the session's
  user-invocable skills, the same catalog DSH web's `skills/list` serves
  (`/name` insertion); Pi advertises `true` and lists what its `get_commands`
  RPC reports: prompt templates, extension commands and skills
  (`skill:<name>` insertion). DSH host commands (`/compact`, `/plan`, `/goal`,
  ...) are not part of that v1.5.1 catalog because they do not run through
  `session.prompt`; v1.5.2 adds them additively through `include: ["commands"]`
  and `session.command` (section 9.18) when `hostCommands` is advertised. Pi's
  built-in TUI commands stay excluded from the prompt-capable catalog;
  `hostCommands` adds only `/compact` (v1.5.2). Hosts without the capability
  advertise `false` (older hosts may omit the key, which is read as `false`)
  and reject the command; clients MUST NOT send `session.autocomplete` unless
  the connection advertises `autocomplete: true`. Tool-name completion and `@`
  file/session references are not part of v1.5.
- `hostCommands` (optional, additive within protocol 1, v1.5.2): when true the
  host serves the non-skill composer commands: `session.autocomplete` accepts
  `include: ["commands"]` and adds the host-command candidates (section 8.10),
  and `session.command` (section 9.18) executes one complete slash-command
  line through the harness's own command registry. DSH advertises `true` when
  its `commands` registry and an agent-resolution path are mounted; Pi
  advertises `true` and maps only the `compact` built-in. A client MUST send
  `include: ["commands"]` only when the connection advertises
  `hostCommands: true`, and MUST NOT call `session.command` otherwise; older
  hosts answer `Unknown command: session.command` and the client falls back to
  `session.prompt`. Results keep the group order: host commands first, then the
  v1.5.1 prompt-capable catalog. The capability changes no existing command or
  event; old clients ignore it.
- `agentTeams` (optional, additive within protocol 1, v1.6): when true the host
  publishes built-in Agent Teams state for root Sessions through the additive
  `sessions.open.team` snapshot (section 9.4) and the non-alert `team` event
  (section 10.10), using the `TeamState` object in section 8.11. DSH 0.4
  advertises `true` when its built-in `agentTeams` service and Session query
  are mounted (the `agentTeam` and `subagentCatalog` projections are
  readable); older DSH hosts and Pi advertise `false` and omit `team`/`TeamState`.
  Child/subagent Sessions never carry `team`. Clients ignore the capability
  and fields when they do not know them; a client that advertises support for
  v1.6 clears any cached Team state when a `sessions.open` result omits `team`
  or a `catalog` event turns `agentTeams` false.
- `queue` (optional, additive within protocol 1, v1.6.1): when true the host
  accepts `session.prompt` with `delivery: "queue"` while a run is active and
  runs that message after the current reply/turn (section 9.9). DSH 0.4 and
  Pi advertise `true`; old hosts omit the key or advertise `false` and keep
  rejecting a running prompt with `busy`. Clients MUST NOT send
  `delivery: "queue"` unless the connection advertises `queue: true`.
- `steer` (optional, additive within protocol 1, v1.6.1): when true the host
  accepts `session.prompt` with `delivery: "steer"` while a run is active and
  delivers that message into the running turn before the next model call
  (section 9.9). DSH 0.4 and Pi advertise `true`; old hosts omit the key or
  advertise `false` and keep rejecting a running prompt with `busy`. Clients
  MUST NOT send `delivery: "steer"` unless the connection advertises
  `steer: true`.

| Capability | Meaning | v1 notes |
| --- | --- | --- |
| `rename` | `sessions.rename` supported | DSH and Pi advertise `true` |
| `delete` | `sessions.delete` supported | Pi advertises `true`; DSH helper with DSH 0.4.0-rc.2 advertises `false` (DSH offers archiving, not permanent deletion). Clients MUST hide Delete unless the connection advertises `delete`. |
| `pin` | `sessions.pin` supported | DSH `true`, Pi `false` |
| `archive` | `sessions.archive` supported | DSH `true`, Pi `false` |
| `search` | `sessions.search` (titles and message text) | DSH and Pi `true` |
| `create` | `sessions.create` supported | DSH and Pi `true` |
| `browse` | `workspace.browse` supported | DSH and Pi `true` |
| `modelPicker` | `session.setModel` supported and `models` non-empty | DSH and Pi `true` |
| `thinkingPicker` | `session.setThinking` supported and top-level `thinking` non-empty | DSH and Pi `true`; each model's `thinking` list is derived from the harness runtime with arbitrary ids/labels/order, and may be empty, in which case the Thinking control is hidden for that model; capability flags may change on a `catalog` refresh |
| `images` | Image uploads and image prompt attachments | DSH and Pi `true` |
| `files` | General file uploads | DSH and Pi `true` |
| `editMessage` | `session.prompt` with `editOf` | Only where the host can honor edits (v1: DSH helper `false`, Pi `false`) |
| `retryMessage` | `session.prompt` with `retryOf` | Only where the host can honor retries (v1: DSH helper `false`, Pi `false`) |
| `stop` | `session.stop` supported | DSH and Pi `true` |
| `interactions` | `interactions.answer` and interaction events | DSH and Pi `true` |
| `alerts` | `alerts.watch` supported | DSH and Pi `true` |
| `deliveryTicks` | Host emits `delivery` events with `sent`/`read` phases | Pi `true` (local exact), DSH `true` (cloud approximation); see section 10.5 |
| `liveFollow` | Live-follow events for opened sessions | DSH and Pi `true` |
| `sandboxPolicy` | Host reports its current read-only sandbox/permission policy (`hello.sandbox`, `catalog.sandbox`, `SessionSummary.sandbox`) | DSH `true` when its sandbox-policy service is mounted; Pi `false` (no sandbox/permission layer); see section 8.8 |
| `agentUpdates` | Host emits normalized subagent and Agent Teams updates as collapsed `agentUpdate` transcript rows | DSH `true` (DSH subagent settlements, native agent/team messages and the Agent Teams plugin's member reports, notices and team creation cards); Pi `false` (no subagent/agent-team runtime); see section 8.9 |
| `fileDownload` | `GET /agentlan/v1/download` streams any regular file readable by the host account to an authenticated LAN client | DSH and Pi advertise `true`; authenticated endpoint with LAN peer guard, absolute-path validation and streamed bytes; see section 5.5 |
| `questionCustomAnswers` | Option-based question interactions may advertise `allowCustom`/`multiSelect` and accept `custom` typed answers plus `selected` option ids | DSH `true`; Pi `false` (no ask-questions batch/custom option row); additive fields and answer shapes in section 8.6 |
| `autocomplete` | `session.autocomplete` lists `/` skill/command candidates for the message composer | DSH `true` when the session skill catalog is mounted (user-invocable skills only, plus host commands with `include: ["commands"]`); Pi `true` (prompt templates, extension commands, skills; plus the `compact` built-in with `include: ["commands"]`); v1.5.1 additive; see sections 8.10 and 9.13 |
| `hostCommands` | Host serves non-skill composer commands: `session.autocomplete` with `include: ["commands"]` and `session.command` | DSH `true` when its `commands` service and an agent-resolution path are mounted; Pi `true` (`/compact` only); v1.5.2 additive; see sections 8.10, 9.13 and 9.18 |
| `agentTeams` | Host serves built-in Agent Teams state through `sessions.open.team` and the non-alert `team` event | DSH `true` when its built-in `agentTeams` service and Session query are mounted (root Sessions only; DSH 0.4 `agentTeam`/`subagentCatalog` projections); Pi `false`; v1.6 additive; see sections 8.11, 9.4 and 10.10 |
| `queue` | `session.prompt` with `delivery: "queue"` is accepted while a run is active; the message runs after the current reply/turn | DSH 0.4 and Pi `true` (DSH `mode: "queue"`; Pi `streamingBehavior: "followUp"`); old hosts omit/false; v1.6.1 additive; see section 9.9 |
| `steer` | `session.prompt` with `delivery: "steer"` is accepted while a run is active; the message is delivered into the running turn before the next model call | DSH 0.4 and Pi `true` (DSH `mode: "steer"`; Pi `streamingBehavior: "steer"`); old hosts omit/false; v1.6.1 additive; see section 9.9 |

Each connection offers only the actions its host advertises through
capabilities: clients MUST hide an action whose capability is `false` and MUST
NOT derive chat actions from the harness name. In v1, Delete is shown for a Pi
connection (`delete: true`) and hidden for a DSH connection (`delete: false`,
where archive hides the chat). Future harnesses, or future DSH versions whose
helper advertises `delete: true`, get the action when their host advertises it.

Command to capability mapping (a command with no capability is always
available when its handler exists):

| Command | Required capability |
| --- | --- |
| `sessions.list` | none |
| `sessions.search` | `search` |
| `sessions.create` | `create` |
| `sessions.open` | none |
| `sessions.rename` | `rename` |
| `sessions.delete` | `delete` |
| `sessions.archive` | `archive` |
| `sessions.pin` | `pin` |
| `session.prompt` | none (plus `editMessage` for `editOf`, `retryMessage` for `retryOf`) |
| `session.stop` | `stop` |
| `session.setModel` | `modelPicker` |
| `session.setThinking` | `thinkingPicker` |
| `session.autocomplete` | `autocomplete` |
| `workspace.list` | none |
| `workspace.browse` | `browse` |
| `interactions.answer` | `interactions` |
| `alerts.watch` | `alerts` |
| `session.command` | `hostCommands` |

---

## 8. Data objects

### 8.1 Workspace

```json
{ "id": "/home/me/projects/site", "name": "site", "path": "/home/me/projects/site", "known": true, "exists": true }
```

- `id` is the absolute folder path and is what `sessions.create` accepts as
  `workspaceId`. `path` is the same value (kept for display code). `name` is
  the folder name. `known` marks a host-curated workspace (recent or project
  list); `exists` is optional.

### 8.2 SessionSummary

```json
{
  "id": "s_01HX...",
  "title": "Fix login bug",
  "workspaceId": "/home/me/projects/site",
  "workspaceName": "site",
  "createdAt": 1800000000000,
  "updatedAt": 1800000100000,
  "pinned": false,
  "archived": false,
  "running": false,
  "pendingInteractions": 0,
  "preview": "Last message preview",
  "model": "deepseek-flash",
  "thinking": "low",
  "sandbox": {
    "mode": "workspace-write",
    "modeLabel": "Workspace Write",
    "workspaceRoot": "/home/me/projects/site",
    "approval": "ask",
    "approvalLabel": "Ask when approval is needed",
    "preset": "workspace-write",
    "presetLabel": "Workspace Write",
    "editable": false
  }
}
```

- `id`, `title`, `createdAt`, `updatedAt` are required. `title` may be empty
  for an untitled chat. `workspaceId`/`workspaceName` may be `null`.
- `pinned`, `archived`, `running` default to `false`; `pendingInteractions` is
  the number of pending interactions (0 when none). `preview`, `model`,
  `thinking` are optional.
- `sandbox` (optional, additive, v1.3): the effective read-only
  `SandboxPolicy` for this session (section 8.8), present only when the
  connection advertises `sandboxPolicy: true` and the host can determine the
  policy. It is never sent when the capability is false. Hosts republish the
  summary as a `session` `updated` event when a live permission change occurs
  (section 10.1).
- **Valid pair invariant:** when `thinking` is present and `model` is known,
  `thinking` MUST be one of that model's `thinking` ids from the latest
  `hello`. When the model has no levels, hosts omit `thinking`. Hosts
  normalize the pair on `session.setModel`, `sessions.create` and in every
  summary they return, so a summary never advertises an invalid pair.

### 8.3 Attachment

```json
{ "id": "up_...", "name": "photo.jpg", "mime": "image/jpeg", "size": 12345, "kind": "image", "sha256": "...", "workspacePath": ".agentlan/uploads/s1/up_...-photo.jpg" }
```

`kind` is `image` or `file`; `sha256` and `workspacePath` are optional.

### 8.4 TranscriptItem

```json
{
  "id": "m_2",
  "role": "assistant",
  "kind": "tool",
  "text": "output so far",
  "createdAt": 1800000000000,
  "updatedAt": 1800000000100,
  "status": "streaming",
  "runId": "r_1",
  "model": "deepseek-flash",
  "attachments": [],
  "tool": { "callId": "call_1", "name": "bash", "input": { "cmd": "ls" }, "output": "file.txt", "status": "running" },
  "delivery": { "sentAt": 1800000000000, "readAt": 1800000000500 },
  "editOf": "m_1",
  "meta": {}
}
```

- `role`: `user`, `assistant` or `system`.
- `kind`: `message`, `thinking`, `tool`, `notice` or `error`.
- `text`: message body (assistant prose is Markdown), thinking text, tool
  output/summary, or notice/error text. On an `agentUpdate` row (section 8.9)
  it is the full expandable detail body.
- `status`: `streaming`, `complete`, `failed` or `stopped` (optional; absent
  means complete). Streaming items appear in `sessions.open` transcripts with
  their current text.
- `tool`: present when `kind` is `tool`: `name` required; `callId`, `input`,
  `output` optional; `status` is `running`, `completed` or `error`. Additive
  v1.6 fields: `attachments` (optional array, default `[]` or omitted, of
  metadata-only tool-result attachments `{ "id", "name", "mime", "size",
  "kind" }` with `kind: "image" | "file"` extracted from image/file content
  blocks; never bytes, base64 or storage paths); `outputTruncated` (optional
  boolean, true when the host capped the displayed output at 262144
  characters, with the marker below appended inside `output` and the item
  `text`); `outputSize` (optional original character count when
  `outputTruncated` is true). Clients render an unknown/host-capped output
  as ordinary text and may show a truncation notice; hosts MUST keep
  `tool.output` and `item.text` bounded by the same cap and MUST append
  `\n\n[Output truncated by AgentLAN: showing first 262144 of <M> characters.]`
  when truncating. When a failed tool result has no text blocks and the
  durable error reason is a non-empty string, hosts use that reason as
  `text`/`tool.output`. Hosts MUST NOT put attachment bytes in the
  transcript; `attach` URLs or file downloads remain explicit actions.
- `tool.input` (informative, v1.5.2): the host's complete parsed arguments
  object when available. Hosts MUST NOT place partial or streaming arguments
  into `input` (DSH parses the durable `tool/call.arguments`; Pi attaches only
  a complete parseable JSON object). This is the basis for client-side plan
  detection: an `exit_plan_mode` tool item whose `input.plan` is a JSON string
  that, after trimming, begins with a level-1 Markdown heading
  (`^#\s+(\S[^\r\n]*)`, title in the capture) is the whole plan and is rendered
  as Markdown at its transcript position instead of a raw tool row. A partial
  or raw arguments string, an absent or non-string or blank `plan`, or a plan
  without the heading keeps the ordinary tool row; the whole plan renders
  regardless of the item/tool status (DSH keeps the tool running while the
  plan review is pending and keeps the plan card after approval, failure or
  dismissal). Never infer a plan from `output` or prose.
- `delivery`: present on user messages when the host knows delivery state:
  `sentAt`, `readAt`, `failedAt`, `error` (all optional epoch milliseconds /
  string).
- `turn` (optional, additive within protocol 1, v1.2): present on the user
  message that starts a turn when the host knows its real timing:
  `{ "startedAt": 1800000000000, "endedAt"?: 1800000001500, "status": "running" | "finished" | "stopped" | "error" }`.
  `startedAt`/`endedAt` are host epoch milliseconds from real turn/run
  boundaries; `endedAt` is absent while running. Hosts omit `turn` when they
  cannot determine real timing (section 8.7).
- `attachments`: present on user messages that carry uploads.
- `editOf`: id of the user message this message replaces (an edit).
- `retryOf`: id of the assistant message this message regenerates (a retry).
- `meta`: optional host-specific object; clients ignore unknown content.
- `agentUpdate` (optional, additive within protocol 1, v1.3): the structured
  payload carried by a collapsed subagent or Agent Teams update row. Such a row
  uses `kind: "notice"`, `role: "system"` and this object; hosts set it only
  when `capabilities.agentUpdates` is true (section 8.9). v1 clients that do
  not know the payload keep rendering the notice `text`.
- `id` is stable within a session. Transcript ordering is by `createdAt` then
  array order.

### 8.5 Run state

`activeRun` in `sessions.open` is `{ "runId": "r_1", "startedAt": 1800000000000 }`
or `null`. Run lifecycle details are delivered with `run` events (section 10).

### 8.6 Interaction

```json
{
  "id": "i_7",
  "kind": "confirm",
  "title": "Run command",
  "prompt": "Allow bash to run `rm -rf build`?",
  "detail": "optional longer content",
  "options": [
    { "id": "yes", "label": "Allow", "description": "optional" },
    { "id": "no", "label": "Deny" }
  ],
  "createdAt": 1800000000000,
  "expiresAt": 1800000060000,
  "status": "pending"
}
```

- `kind` is one of `confirm`, `choice`, `text`, `editor`, `questions`.
- `confirm`: two options; first is affirmative, second is negative. When
  `options` is omitted the host normalizes them to
  `[{id:"yes",label:"Yes"},{id:"no",label:"No"}]`.
- `choice`: at least two `options` (`id`, `label`, optional `description`).
  With `questionCustomAnswers: true` a choice MAY also carry:
  - `allowCustom: true`: the client may show an "Other"/custom typed answer
    field in addition to the options. For a single-select choice, typing a
    custom answer is exclusive with choosing an option (DSH web clears the
    selected option); for a `multiSelect` choice, the custom answer can
    accompany selected options.
  - `multiSelect: true`: more than one option may be selected. DSH multi-select
    questions use this field instead of the old comma-separated text fallback.
  - `allowEmpty: true`: a blank `{ "selected": [] }` answer (DSH web's Skip) is
    accepted. `allowEmpty` already existed for `text`/`editor`.
  Hosts MUST omit `allowCustom`/`multiSelect` when the capability is false.
  Rich fields are only valid on `choice` interactions/questions.
- `text`: free text; `defaultValue` optional; `allowEmpty` defaults to false.
- `editor`: multi-line content; `defaultValue` carries the initial content,
  `detail` may describe it; empty is allowed only with `allowEmpty: true`.
- `questions`: `questions` holds one or more entries
  `{ id, prompt, kind, options?, required?, allowEmpty?, allowCustom?, multiSelect?, defaultValue? }`
  where the nested `kind` is `confirm`, `choice`, `text` or `editor`.
  `required` defaults to true. Nested `confirm` defaults to yes/no options;
  nested `choice` requires options and supports the same additive
  `allowCustom`, `multiSelect` and `allowEmpty` fields as a top-level `choice`.
- `title`, `detail`, `expiresAt` are optional. `status` is `pending`,
  `answered`, `expired` or `cancelled`.
- `detailFormat` (optional, additive within protocol 1, v1.5.2): the format of
  the top-level `detail`; only `"markdown"` is defined. Absent or unknown means
  plain text, so old clients keep their existing rendering. DSH sets
  `"markdown"` for the single-question plan review (`intent.kind:
  "plan-review"`), whose `detail` is the complete `exit_plan_mode` plan
  Markdown; the review is a `questions` interaction with one nested `choice`
  (`Approve` / `Keep planning`) and no custom row. Clients that know the field
  render `detail` as Markdown; it applies to the top-level `detail`, not to
  nested question prompts.
- `resolution` is present once settled:
  `{ "status": "answered" | "expired" | "cancelled", "answer"?: Answer, "answeredAt"?: 1800000001000, "answeredBy"?: "device label" }`.
- **Answer** shape:

```json
{ "optionId": "yes" }
{ "custom": "Other typed answer" }
{ "selected": ["a", "b"], "custom": "extra note" }
{ "selected": [] }
{ "text": "free form" }
{ "answers": [ { "questionId": "q1", "optionId": "yes" }, { "questionId": "q2", "text": "note" } ] }
```

  For `confirm`/`choice` an `optionId` from `options` is required, except:
  - On a `choice` with `allowCustom: true`, `custom` (a typed "Other" answer)
    is accepted in place of `optionId`. Custom text is trimmed and must be at
    most 65536 characters. If a single-select answer contains both `optionId`
    and `custom`, the custom answer wins and the option is dropped, matching
    DSH web's exclusive custom row. `custom` is rejected with `bad-request`
    when `allowCustom` is not true.
  - On a `choice` with `multiSelect: true`, `selected` is an array of option
    ids. It may be combined with `custom` (DSH web keeps selected labels while
    the custom answer is edited); `custom` alone is sent as `selected: []` plus
    `custom`. Option ids are validated against `options`, duplicates are
    rejected, and `optionId` is accepted as a backward-compatible one-item
    selection (clients MUST NOT combine `optionId` and `selected`).
  - When `allowEmpty: true`, `{ "selected": [] }` with no custom answer is the
    skip answer (DSH web's Skip); otherwise an empty selection or blank custom
    is rejected.
  For `text`/`editor` a `text` string is required (`allowEmpty` controls empty
  input). For `questions`, `answers` entries carry `questionId` plus
  `optionId`, `selected`, `custom` or `text` according to that question's
  kind; choice entries support the same `allowCustom`/`multiSelect`/
  `allowEmpty` rules as a top-level choice. Every required question needs an
  answer and optional questions may be omitted; an explicit
  `{ "questionId": "q", "selected": [] }` skip is preserved when the question
  allows empty. The shared helper `validateInteractionAnswer` enforces these
  rules; hosts MUST call it before accepting an answer.
  The shared `InteractionStore` wraps validation with the pending/settled
  lifecycle (first accepted answer wins, later answers get
  `interaction-closed`, timeouts and cancellation cannot overwrite an answer);
  hosts SHOULD use it or reproduce the same rules.
  DSH maps these fields to its user-questions answer shape
  `{ "answers": [ { "id": "q", "selected": [...], "custom"?: "..." } ] }`:
  single-select custom => `selected: []` plus `custom`; multi-select =>
  selected labels plus optional `custom`; free text => `selected: []` plus
  `custom`; batches name every question once. Resolved AgentLAN answers keep
  the normalized protocol shape (`optionId`, `custom`, `selected`, `text`).

### 8.7 Turn timing and Work details headers (v1.2, additive)

AgentLAN renders thinking/tool items in collapsible **Work details** groups; in
v1.1 one turn had one group, and from v1.6.1 the app splits them into
chronological maximal groups at non-work items and turn/run boundaries (an
app-side presentation rule with no wire additions). A DSH-style header shows a
live activity title while the turn is running and `Completed in <duration>` when
it finishes; from v1.6.1 only the final split group of a turn shows that
duration. The required data is additive and uses existing timestamps plus the
optional `turn` block.

- **Host timing data.** The user message item that starts a turn carries
  `turn: { "startedAt", "endedAt"?, "status" }` (section 8.4). Both timestamps
  are real host clock values:
  - DSH: durable `turn/start` event time to durable `turn/end` event time.
  - Pi: the live run's start/end; for reloaded history, the persisted user
    message entry timestamp to the latest persisted assistant message entry
    timestamp of that turn.
  - `status` is `running` while active and `finished`, `stopped` or `error`
    after a terminal end, matching `run` status names. Hosts MUST omit `turn`
    (and MUST NOT invent a duration) when they cannot determine the real
    boundaries; for example a historical turn with no assistant completion has
    no `turn` block.
  - `sessions.open` transcripts and `transcript` snapshots carry the block on
    the affected user item, so a reconnect or reopened chat reproduces the
    same timing the host already knows. Leading work before any user message
    has no `turn` block.
- **Live timing.** `run` `started` already carries the host `startedAt` and the
  terminal `run` event carries `endedAt` and the terminal status (section
  10.4). A live client can therefore show running elapsed time and the
  completed duration without waiting for a snapshot. For a DSH-style turn
  duration, prefer the user item's `turn.startedAt` once it has arrived (DSH
  `run.startedAt` is prompt acceptance, while `turn/start` can be later) and
  use the terminal `run.endedAt` as the end; it equals the host's turn end.
  Fall back to `run.startedAt` until the user item's `turn` block arrives. A
  reconnect while a turn is running exposes `activeRun.startedAt` and the user
  item's `turn` block with `status: "running"` and no `endedAt`.
- **Completed-in rule (DSH TurnProcessNodeView).** Show
  `Completed in <duration>` only when a turn has `status: "finished"` and both
  `startedAt` and `endedAt` are known. Compute
  `elapsedMs = max(1000, endedAt - startedAt)`. Format `total = floor(elapsedMs / 1000)`:
  hours when `total >= 3600`, minutes when `total >= 60`, and seconds always
  (for example `5 seconds`, `1 minute 0 seconds`, `1 hour 2 minutes 3 seconds`).
  `stopped` shows `Stopped` and `error` shows `Failed` with no duration.
  Running shows the live activity title below (live elapsed time is optional).
- **Live activity title (derived; no new host field).** The title is derived
  from the live events both hosts already emit: `run started`, streaming
  `thinking`/`assistant` item events, and `tool` item events with
  `tool.name`, `tool.input` and `tool.status`. No host-specific activity field
  is added. While a tool item is running, use the latest running tool:
  - `bash`, `pwsh`, `exec_command`, `write_stdin`, `terminal_*` →
    `Running commands`
  - `read` → `Reading files`; `read_image`/`view_image` → `Reading images`
  - `write` → `Writing files`; `edit`/`apply_patch` → `Editing files`
  - `grep`/`glob`/`*_inspect` → `Searching code`
  - `run_code` → `Running code`
  - `web_search` → `Searching the web`; `web_fetch` → `Visiting web pages`
  - `subagent`/`subagent_*` → `Coordinating subagents`
  - `todo_write`/`create_goal`/`update_goal`/`get_goal` → `Updating the plan`
  - `ask_user_question`/`request_user_input` → `Waiting for your action`
  - anything else → `Calling tools`
  When no tool is running, show `Analyzing the request` (the latest streaming
  thinking text may be used as an optional one-line detail). Tool input values
  such as `command`/`cmd`, `path`, `pattern`, `query`, `url` or `question` may
  provide the detail line exactly as they arrive in `tool.input`.

### 8.8 SandboxPolicy (v1.3, additive)

The read-only `SandboxPolicy` object reports the current execution
sandbox/permission policy a host applies to commands and file tools. It is
additive within protocol 1 and appears in three places:

- `hello.sandbox` (and `catalog.sandbox`, section 10.9): the host's current
  default policy for new sessions, when `capabilities.sandboxPolicy` is true.
- `SessionSummary.sandbox` (section 8.2): the effective policy for one session,
  when the host can determine it.
- Never in `/info`: that endpoint is unauthenticated and carries only the
  capability flag.

The object uses host-defined policy ids and display labels so clients render
the host's own vocabulary (as with per-model thinking levels) instead of
hardcoding known mode sets:

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `mode` | string | yes | Host policy mode id for file effects and the commands/tools the host confines. |
| `modeLabel` | string | no | Display label for `mode`. |
| `workspaceRoot` | string | no | Absolute folder `workspace-write` may write under: the host fallback root in `hello`/`catalog`, the session workspace folder in a summary. |
| `approval` | string | no | Host approval policy id. |
| `approvalLabel` | string | no | Display label for `approval`. |
| `preset` | string | no | Current/default permission preset id. |
| `presetLabel` | string | no | Display label for `preset`. |
| `presets` | array | no | Host-level only (never per session): selectable presets in host order as `{ "id", "label", "description"? }`. |
| `editable` | boolean | yes | Whether a client may change the policy. Always `false` in v1.3; clients MUST NOT offer editing unless a host sends `true`. |

- **DSH.** The object mirrors DSH's own services: `mode` is the sandbox
  file-effect policy (`read-only`, `workspace-write`, `danger-full-access`;
  labels `Read Only`, `Workspace Write`, `Full access`), `approval` is the
  approval policy (`ask`, `never`; labels `Ask when approval is needed` /
  `Auto-reject approval requests`), and `preset` is the DSH permission preset
  (`read-only`, `workspace-write`, `danger-full-access`, `auto` = `Auto
  review`, `custom` = `Custom`). `hello.sandbox` is the default preset a new
  session receives plus the deployment fallback root. `SessionSummary.sandbox`
  is the session's effective policy: its durable `sandbox/mode` and
  `approval/policy` events (or the default knobs when it has none), the session
  workspace as `workspaceRoot`, and the matching preset (`custom` when no
  preset matches). DSH's sandbox vocabulary governs file effects for confined
  commands and file tools; it does not manage network access, so no network
  field is sent.
- **Pi.** Pi has no analogous sandbox/permission layer: it advertises
  `sandboxPolicy: false` and sends no `sandbox` object. A client shows a clear
  unsupported/unavailable state for that connection instead of inventing a
  policy.
- **Read-only.** v1.3 exposes the current policy for display only. No host
  advertises `editable: true`; clients MUST NOT add an edit affordance unless
  a host later sends `true`.
- **Live changes.** When DSH records a permission preset, sandbox mode or
  approval change for a session, the host publishes a `session` `updated`
  event whose summary carries the new `sandbox` to connections that opened the
  chat. When the host default policy changes, the host publishes a `catalog`
  event with the replacement `sandbox` (section 10.9).
- **Unsupported vs unknown.** `sandboxPolicy: false` means the host cannot
  report a policy at all; clients show unsupported. With the capability true, a
  missing `hello.sandbox` or `SessionSummary.sandbox` means the host could not
  determine that policy; clients show it as unavailable (or fall back to the
  host policy) rather than guessing. `sessions.open` resolves the exact session
  policy from the durable log when its list row had no hint.
- Unknown keys and fields not listed here MUST be ignored. Labels and ids are
  host data shown verbatim; clients gate visibility on `capabilities.sandboxPolicy`,
  never on the harness name.

### 8.9 Agent updates: subagent and Agent Teams rows (v1.3, additive)

DSH web shows background agent work in the main chat as collapsed inline
notices: a turn woken by another agent's message (`Task message received`,
`Team message received`, `Subtask status updated`) or a context row with a
one-line summary, expandable to the full durable text. Its Agent Teams plugin
also renders a compact team card (team name, members and a side-panel button)
for each successful `agent_teams_create` result; the side panel itself gets
the full roster and task board from the plugin's state files, outside the
session log. AgentLAN normalizes the main-session part into additive
`agentUpdate` rows so the phone can show DSH web-style collapsed rows and
expand them inline without the side window.

- **Transport.** An agent update is a normal `TranscriptItem` with
  `kind: "notice"`, `role: "system"`, `status: "complete"`, a stable `id`
  (`update_<n>`), `createdAt`/`updatedAt` equal to the durable event time,
  optional `runId` of the turn the update belongs to, `text` equal to the full
  expandable detail body (the durable message/notice text, or the create tool
  output), and the `agentUpdate` object below. Updates arrive in
  `sessions.open` transcript snapshots and in live `transcript` events
  (section 10.2) as full replacement snapshots. They add no command, event
  type, or new `kind`, so v1 clients that do not know `agentUpdate` keep
  showing a plain notice row.
- **Ordering with main-session work (v1.5).** Agent update rows are
  interleaved with the captain/main session's ordinary `thinking`, `assistant`
  and `tool` items in durable event order; hosts MUST NOT drop or fold those
  main-session items around update rows. A streamed thinking or answer item's
  `createdAt` is its stream start time (and history rebuilds use the same
  stored stream timestamp), while update rows use the durable event time. A
  `sessions.open` built from history MUST include live events/frames that
  arrive while the history read is pending, so the snapshot and subsequent live
  state stay complete. With these rules a client that sorts transcript items by
  `createdAt` (as Android does) keeps the same order as the host across live
  follow, history open and reconnect, including when an update row arrives
  while the main session is streaming.
- **Payload.** `agentUpdate` has required `family`, `type` and `title`; every
  other field is optional so a host sends only what it knows:
  - `family`: producer family. Known values: `agentTeam`, `subagent`.
  - `type`: update kind. Known values: `memberMessage`, `teamNotice`,
    `teamCreated`, `subagentSettled`, `agentMessage`, `teamMessage`.
  - `title`: collapsed row title supplied by the host (for example
    `Agent Teams message` or `Subtask status updated`).
  - `label`: primary actor/team label (member name, child label, team name,
    sender name).
  - `summary`: one-line collapsed summary, whitespace-collapsed and bounded by
    the host.
  - `status` / `statusLabel`: normalized state token and its display label.
    Known tokens: `pending`, `running`, `completed`, `failed`, `stopped`,
    `cancelled`; hosts may pair a token with a more specific label (`Claimed`,
    `In progress`, `Staged`, `Approved`). Omit both when there is no state.
  - `actor`: `{ "name"?, "sessionId"? }` for the agent behind the update (at
    least one field).
  - `team`: `{ "id"?, "name"? }` (at least one field).
  - `task`: `{ "id", "attemptId"?, "status"? }`; `task.status` is the
    harness's own task status id (DSH Agent Teams: `pending`, `claimed`,
    `in_progress`, `completed`, `failed`, `cancelled`).
  - `members`: `[{ "id"?, "name", "role"?, "status"? }]` team roster snapshot
    for a team creation card.
  - `tasks`: `[{ "id", "subject"?, "assignee"?, "status"? }]` plan task snapshot
    for a team creation card.
  - `turn`: host turn number the update belongs to.
  - `groupId`: grouping key, `team:<teamId>` for team-scoped rows,
    `subagent:<childSessionId>` for other subagent rows, or `member:<name>`
    for an Agent Teams message whose team is not yet known.
  - `order`: host monotonic session order (DSH event sequence) within the
    transcript.
  - `startedAt`: when the underlying child/team work began (child session
    creation time or team-create call time), epoch milliseconds.
- **DSH mapping.**
  - Agent Teams member reports (`user/message` with `source.kind =
    "agent-teams"` written as `AgentTeams message from member <name>:`) become
    `memberMessage`: `label`/`actor.name` = member, `actor.sessionId` from the
    matching `subagent/catalog` child label, `task` and `status` from the
    `[Source task <id>, attempt_id <id>, status=<status>]` header when present,
    `summary` = first body line, `team`/`groupId` from the session's current
    team card or catalog label, `startedAt` = child creation time, `text` =
    full content.
  - Agent Teams control notices (`source.kind = "agent-teams"`, for example a
    staged plan approval) become `teamNotice`; a plan approval carries
    `status: "running"`, `statusLabel: "Approved"` and the team name.
  - A successful `agent_teams_create` tool result becomes `teamCreated`:
    `label`/`team` = the team, `summary` = team description (or member count),
    `status`/`statusLabel` = `pending`/`Staged` or `running`/`Running`,
    `members`/`tasks` from the result metadata and plan arguments, `text` =
    tool output, `startedAt` = tool-call time. This is the inline equivalent of
    DSH web's team card.
  - `subagent-settled` (DSH runtime settlement notice; `source.summary`,
    `source.senderSessionId`) becomes `subagentSettled`: `label` = resolved
    child label (member name for `agent-teams:<team>:<member>` labels,
    otherwise the native subagent label; omitted when the catalog has no
    entry), `status` = `completed`/`failed`/`stopped` derived from the runtime
    summary only, `summary` = `source.summary` with the child session id
    replaced by the label, `actor.sessionId` = child, `startedAt` = child
    creation time, `groupId` = `team:<teamId>` for a team member or
    `subagent:<childSessionId>` otherwise, `text` = full content including the
    closing message.
  - Native DSH `agent-message` relays become `agentMessage` (`Task message
    received`); native Agent Teams `team-message` peer messages become
    `teamMessage` (`Team message received`). Both keep the durable content as
    `text`, the sender in `actor`, and `team`/`groupId` where the source names
    a team.
  - DSH 0.4 built-in Agent Teams and subagent data (v1.6 mapping): the
    legacy `agent-teams` and `agent_teams_create` mappings above apply only
    to historical Sessions written by the old plugin. 0.4 writes
    `subagent/catalog` version 3 entries with a sibling-unique `name`; the
    host uses `name ?? label` as the update label and keeps the creation
    `label` as the member/task role. Native `agent-message` relays carry
    `source.form: "relay"`, `senderSessionId` and a leading `Agent <name> sent
    a message: ` block; the host uses the catalog name (or the prefix name)
    and strips the prefix from `summary` while keeping the full content in
    `text`. `subagent-settled` notices carry `source.stopReason`; the host
    maps it to the DSH web title/status pairs: `completed` -> `Subagent run
    completed` (`completed`/`Completed`), `aborted` -> `Subagent run stopped`
    (`stopped`/`Stopped`), `error` -> `Subagent run failed`
    (`failed`/`Failed`), `max-tokens` -> `Subagent reached the token limit`
    (`stopped`/`Out of room`), `refusal` -> `Subagent declined the task`
    (`stopped`/`Declined`); an unknown non-empty reason uses `Subagent run
    ended unexpectedly` with no status pair; an absent reason keeps the
    historical `Subtask status updated` title and summary-text fallback.
    While the root Session's Team mode is on, agent/team update rows use
    `family: "agentTeam"` and `groupId: "team:<rootSessionId>"`; otherwise
    they use `family: "subagent"` and the child-scoped `groupId`. DSH 0.4
    `team/mode` and `team/task` events are log-only and never become
    transcript rows: they drive the TeamState object and the `team` event in
    sections 8.11 and 10.10. `team_task_create`, `team_task_list`,
    `team_task_get` and `team_task_update` are ordinary tool rows.
  - Other non-human `user/message` sources (`runtime-context`, skill catalogs
    and instructions, plan-mode notices, tool-jobs, compaction checkpoints,
    `agent-teams-command`, ...) are not agent updates and stay out of the
    transcript.
- **History, live and reconnect.** `sessions.open`, live `transcript` events
  and a reconnect rebuild the same rows from the durable log. Agent Teams
  roster/task-board state that only the desktop plugin side panel reads from
  its state files (beyond the main-session events) is not part of this
  contract; inline expansion uses the update `text` and the structured fields
  above.
- **Grouping and order.** `createdAt` plus `order` keep rows in conversation
  order with the existing transcript items; `turn` and `runId` tie a row to
  its turn; `groupId` groups team-scoped or child-scoped rows; `startedAt`
  gives the underlying work start when known. Agent update rows stay top-level
  transcript items and are never folded into Work details groups (those
  contain `thinking` and `tool` items only).
- **Unsupported hosts.** A host without an analogous runtime advertises
  `agentUpdates: false` and sends no `agentUpdate` items; clients hide or
  explain the feature from the capability rather than guessing. Pi is such a
  host.

### 8.10 Autocomplete candidates (v1.5.1, additive; host commands in v1.5.2)

`session.autocomplete` (section 9.13) returns the candidates for the message
composer's `/` trigger. One candidate is:

```json
{
  "kind": "skill",
  "name": "code-review",
  "description": "Review the changes since a fixed point.",
  "insertText": "/code-review "
}
```

A host command candidate (v1.5.2, only with `include: ["commands"]`) carries
its visible title in `label`:

```json
{
  "kind": "command",
  "name": "plan",
  "label": "Plan",
  "description": "Enter or leave plan mode",
  "insertText": "/plan "
}
```

- `kind` is a display hint: `skill` for a skill invocation (`/name` on DSH,
  `/skill:name` on Pi) and `command` for a harness command, host command or
  prompt template. Future hosts may add kinds; clients MUST render an unknown
  kind as a generic candidate instead of dropping it.
- `name` is required and is the exact token name after the trigger as the
  harness menu shows it: the skill name on DSH; `skill:<name>` for a Pi skill;
  the command name for DSH host commands and Pi commands/prompt templates.
- `label` (optional, additive within protocol 1, v1.5.2): the visible row title
  when it differs from `name` (for example DSH web's `Goal`, `Plan`,
  `Feedback`, `Compact`, `Permission`). Clients render `label` when non-blank,
  otherwise `name`. Old clients keep showing `name`.
- `description` is optional and carries the harness's menu annotation where it
  has one: DSH prefixes `user-only · ` for a skill with
  `modelInvocable: false` (DSH web's user-only marker); Pi prefixes the source
  tag its TUI autocomplete adds (`[u]`, `[p]`, `[t]`, `[u:npm:<source>]`, ...;
  non-npm package sources collapse to their scope tag). Host command faces use
  the harness's own description (DSH web's `command` namespace); other DSH
  catalog rows keep their descriptor description verbatim and no `label`.
- `insertText` is required and is the complete text the client puts in place of
  the active `/` token: the leading `/`, the name and a trailing space
  (`"/code-review "`, `"/skill:pdf-tools "`, `"/plan "`). The client replaces
  the `/` plus the typed query with this text; the candidate `name` alone is
  not enough, because Pi skills insert `skill:` and every candidate reserves a
  trailing space for arguments. Selecting never executes a command; the
  composer sends the complete line and `session.command` (section 9.18) decides
  whether it is a host command.

The result of `session.autocomplete`:

```json
{
  "sessionId": "s1",
  "trigger": "/",
  "candidates": [
    { "kind": "command", "name": "plan", "label": "Plan", "description": "Enter or leave plan mode", "insertText": "/plan " },
    { "kind": "skill", "name": "brainstorm", "description": "Expand and refine ideas.", "insertText": "/brainstorm " }
  ]
}
```

- `trigger` is `/` for v1.5.x. `candidates` is in the host's display or rank
  order; an empty array means no match or an empty catalog, not an error.
- Host commands (v1.5.2, only when the request carries `include: ["commands"]`
  and the host advertises `hostCommands`) come first, then the prompt-capable
  catalog. DSH's host group follows DSH web's menu: its built-in faces in the
  order `goal`, `plan`, `feedback`, `compact`, `permission` (with `file` and
  `model` keeping those name positions if a plugin registers them), then the
  remaining host catalog rows in DSH's name-sorted order. The built-in session
  log export (`/export`) is excluded from the menu because a phone cannot
  receive the web download; `session.command` matches it but refuses it with a
  command error. Custom DSH host commands are included. Pi offers only the
  `compact` built-in in that group; Pi's other built-in TUI commands stay
  excluded and its installed `/plan` extension command remains an ordinary
  prompt-capable candidate. Tool-name completion is not offered by either
  harness message input and is not part of this object.
- Query ranking treats the command group and the v1.5.1 skill group
  independently so a skill never outranks a command; within a group an ordered,
  case-insensitive subsequence of `name` (or `label` when present, whichever
  scores best) ranks prefix hits first, keeping host order for ties.
- The object adds no transcript item kind, event type or error code; v1.5.2
  adds only the `include` request field, the `label` candidate field and the
  `hostCommands` capability key.

### 8.11 TeamState (v1.6, additive)

Built-in Agent Teams state for one root Session. DSH 0.4 exposes it through
the `agentTeam` and `subagentCatalog` projections; Pi has no analogous runtime
and advertises `agentTeams: false`. A host that advertises `agentTeams: true`
includes the object as the optional `team` field of `sessions.open` for root
Sessions and publishes it in full-replacement `team` events (section 10.10).
Child/subagent Sessions omit the field. Present state is always an object;
when the host has no Team state for a Session (or the capability is false)
the field is omitted, and clients clear any cached state on an open result
without `team`.

```json
{
  "enabled": true,
  "tasks": [
    {
      "id": "task-1",
      "revision": 2,
      "subject": "Ship the host migration",
      "description": "Read-only phone board",
      "status": "in_progress",
      "owner": "reviewer",
      "ownerId": "child-1",
      "blockedBy": ["task-0"],
      "writeScopes": ["hosts/dsh"],
      "ready": false,
      "warnings": ["scope overlaps task-0"]
    }
  ],
  "members": [
    { "id": "child-1", "name": "reviewer", "role": "Review the patch", "status": "running" }
  ],
  "failure": "persisted Agent Teams record was invalid; retained the last valid board",
  "teamId": "root-session-id",
  "updatedAt": 1800000000000
}
```

- `enabled` (required boolean): the root Session's saved Team mode selection.
  A historical task board with retained tasks and no saved selection projects
  as enabled.
- `tasks` (required array, possibly empty): the shared task board in board
  order, excluding deleted tombstones. Each task has required `id`, `subject`
  and `status` (host string, rendered verbatim; DSH uses `pending`,
  `in_progress`, `completed`), optional `revision` (non-negative integer),
  `description`, `owner` (display name; DSH maps `ownerName ?? ownerId`),
  `ownerId`, `ready` (boolean), and arrays `blockedBy`, `writeScopes` and
  `warnings` (default `[]`; DSH maps `writeScopeWarnings`). These arrays and
  unknown fields are additive; clients ignore unknown fields.
- `members` (optional array): the Team roster snapshot from the root Session's
  catalog: each entry has `name` required and optional `id`, `role` and
  `status` (`running`, `completed`, `inactive`; omitted when the host cannot
  determine activity).
- `failure` (optional string): a board warning to show to the user (DSH
  retains the last valid board when a persisted Team record is invalid).
- `teamId` (optional string): host Team identity (DSH synthesizes the root
  Session id because its projection carries no team id).
- `updatedAt` (optional epoch milliseconds): when the host last observed a
  Team mode/board change; clients may sort or display it.
- Team state is read-only in v1.6: there is no command to create, claim, edit,
  complete, reassign or delete tasks and no command to switch Team mode.
  Clients MUST NOT send mode/task mutations over this protocol.

---

## 9. Commands

General rules: capability gate first (`not-supported`), then parameter
validation (`bad-request`), then the adapter handler. Session ids are
host-opaque strings. `not-found` is returned when a session/interaction does
not exist. Unknown extra params are ignored.

| Command | Params | Result `data` |
| --- | --- | --- |
| `sessions.list` | `filter?`, `limit?`, `cursor?` | `{ sessions, nextCursor? }` |
| `sessions.search` | `query`, `limit?` | `{ results }` |
| `sessions.create` | `workspaceId`, `title?`, `model?`, `thinking?` | `{ session }` |
| `sessions.open` | `sessionId` | `{ session, transcript, pendingInteractions, activeRun, team? }` |
| `sessions.rename` | `sessionId`, `title` | `{ session }` |
| `sessions.delete` | `sessionId` | `{ sessionId, deleted }` |
| `sessions.archive` | `sessionId`, `archived` | `{ session }` |
| `sessions.pin` | `sessionId`, `pinned` | `{ session }` |
| `session.prompt` | `sessionId`, `text?`, `attachments?`, `editOf?`, `retryOf?` | `{ sessionId, runId, userItemId }` |
| `session.stop` | `sessionId` | `{ sessionId, stopped, runId? }` |
| `session.setModel` | `sessionId`, `model` | `{ session }` |
| `session.setThinking` | `sessionId`, `thinking` | `{ session }` |
| `session.autocomplete` | `sessionId`, `query?`, `include?` | `{ sessionId, trigger, candidates }` |
| `workspace.list` | none | `{ workspaces }` |
| `workspace.browse` | `path?` | `{ path, parent, entries, truncated? }` |
| `interactions.answer` | `sessionId`, `interactionId`, `answer` | `{ sessionId, interactionId, status, answer }` |
| `alerts.watch` | `enabled?` | `{ watching, pending, activeRuns }` |
| `session.command` | `sessionId`, `line`, `attachments?` | `{ sessionId, matched, command? }` |

### 9.1 `sessions.list`

- Params: `filter` in `all`, `active`, `archived`, `pinned` (default
  `active`); `limit` integer 1-500 optional; `cursor` string optional.
- Semantics: `active` excludes archived sessions, `all` returns everything,
  `archived` returns only archived sessions, `pinned` returns only pinned
  sessions. Hosts return sessions ordered by `updatedAt` descending and MAY
  paginate with `nextCursor`.
- Result: `{ "sessions": [SessionSummary...], "nextCursor"?: "..." }`.

### 9.2 `sessions.search`

- Params: `query` (trimmed, 1-512 characters), optional `limit` 1-100.
- Searches session titles and message text. Result:
  `{ "results": [ { "session": SessionSummary, "match": "title" | "content", "snippet": "short excerpt" } ] }`.
  At most one result per session; order best match first.

### 9.3 `sessions.create`

- Params: `workspaceId` (required; an existing folder inside the host's
  allowed workspace roots, normally from `workspace.list` or
  `workspace.browse`), optional `title`, `model`, `thinking`.
- Always creates a new chat in a chosen workspace. There is no implicit
  default workspace in v1: the app asks for a workspace before creating a
  chat.
- Selection: `model` defaults to the host default model. When `thinking` is
  supplied it MUST be one of the chosen model's `thinking` ids (otherwise
  `bad-request`). When `thinking` is omitted, hosts MUST use the default the
  harness's own web/TUI client uses for a new chat on the chosen model: for
  the host default model, the harness's saved default selection/level when it
  is valid (DSH `agentDefaultModel`; Pi's per-model setting and then its saved
  default level); otherwise the chosen model's own default level when the
  harness defines one, following the harness's own clamp/fallback rules (Pi
  clamps the saved default to that model's supported levels; DSH keeps the
  provider default when the model has no `reasoning.defaultEffort`). Hosts
  MUST NOT carry a level from another chat, from a previous model selection,
  or from a client's retained picker value into a new chat. A model with no
  levels (`thinking: []`) has no `thinking` in the returned summary; when the
  harness default is its provider default with no explicit level, the returned
  summary also omits `thinking`.
- Result: `{ "session": SessionSummary }`; the returned session already has
  the normalized model/thinking pair.
- Errors: `workspace-invalid` (outside roots / not a folder), `not-found`
  (folder missing), `bad-request` (unknown model id or a thinking level not
  valid for the chosen model), `not-supported`.
- Reliability: new-chat creation may take a few seconds while the harness
  starts a new agent/preset. Hosts SHOULD build the returned summary from
  creation metadata instead of forcing a full session-list scan, and MUST
  answer the command on the same WebSocket: a slow create returns its normal
  `result` (or error envelope) rather than dropping the connection, and a
  failed create leaves the connection usable for a retry. A session-local
  model/thinking selection during creation MUST NOT save the harness's global
  default or rewrite its profile as a side effect. Clients SHOULD allow at
  least 20 seconds for `sessions.create`.

### 9.4 `sessions.open`

- Params: `sessionId` (required).
- Result:

```json
{
  "session": { "id": "s1", "title": "Fix login bug" },
  "transcript": { "items": [ { "id": "m1", "role": "user", "kind": "message", "text": "Hello", "createdAt": 1 } ] },
  "pendingInteractions": [],
  "activeRun": null,
  "team": { "enabled": false, "tasks": [] }
}
```

- `transcript.items` is the normalized, complete history the host knows for
  the session, including any in-progress streaming items with their current
  text and status `streaming`. It includes `delivery` on user items only when
  the host can still reconstruct those ticks (section 10.5), and the additive
  `turn` timing block on user items when it knows the real turn boundaries
  (section 8.7); it does not invent delivery or timing state it does not know.
  `pendingInteractions` lists unanswered interactions for the session;
  `activeRun` is `{ runId, startedAt }` or `null`.
- `team` (optional, additive v1.6): present only when the host advertises
  `agentTeams: true`, the Session is a root Session, and the host has Team
  state for it; it is a full `TeamState` object (section 8.11, always an
  object, never `null`). The field is omitted when the capability is false,
  for child/subagent Sessions, or when the host has no Team projection for
  the Session; a client with v1.6 support clears its cached Team state when
  the field is absent. Hosts recompute `team` after replaying events that
  arrived while the open read was pending, so the snapshot matches the
  subsequent event stream.
- Reopening or first opening a session during an active streaming step keeps
  every in-flight `thinking`/`assistant` item the host has observed: the
  snapshot carries its current text, `status: "streaming"` and original
  `createdAt`, and live chunks for the same attempt continue to update the same
  item after the open. An open MUST NOT reset observed live stream state so
  work details vanish until the step settles. A host that only started after an
  attempt's stream began cannot recover its pre-start text; that step appears
  when it settles durably and later steps stream live.
- A successful open also subscribes the connection to live events for that
  session (section 10). The subscription ends when the connection closes or
  the session is deleted. Multiple sessions may be open on one connection.
- Errors: `not-found`.

### 9.5 `sessions.rename`

- Params: `sessionId`, `title` (trimmed, 1-512 characters).
- Result: `{ "session": SessionSummary }` with the new title.
- Hosts MUST broadcast a `session` event with `action: "updated"` to every
  connection that has the session open (including the caller). The shared
  server does this after the handler returns a valid `session`.
- Errors: `not-found`, `not-supported`.

### 9.6 `sessions.delete`

- Params: `sessionId`.
- Result: `{ "sessionId": "s1", "deleted": true }`.
- Hosts MUST broadcast `{ "type": "session", "action": "deleted", "sessionId" }`
  to connections with the session open and drop their subscriptions. Further
  published events for the deleted session are not delivered.
- Capability gating: clients send this command only when the connection's host
  advertises `delete: true`. Pi advertises `delete: true`; the DSH helper with
  DSH 0.4.0-rc.2 advertises `delete: false` and returns `not-supported`:
  `Not supported yet: deleting chats.` (DSH host services expose archiving,
  not permanent deletion; `sessions.archive` hides a chat instead).
- Errors: `not-found`, `not-supported`.

### 9.7 `sessions.archive`

- Params: `sessionId`, `archived` (boolean).
- Result: `{ "session": SessionSummary }`; broadcasts `session` updated.
- DSH supports archiving; Pi advertises `archive: false` and the command
  returns `not-supported`: `Not supported yet: archiving chats.`
- Errors: `not-found`, `not-supported`.

### 9.8 `sessions.pin`

- Params: `sessionId`, `pinned` (boolean).
- Result: `{ "session": SessionSummary }`; broadcasts `session` updated.
- DSH supports pinning; Pi advertises `pin: false` and returns `not-supported`:
  `Not supported yet: pinning chats.`
- Errors: `not-found`, `not-supported`.

### 9.9 `session.prompt`

- Params: `sessionId` (required), `text` (string, at most 200000 characters,
  optional when `attachments` is non-empty), `attachments` (array of up to 8
  `{ "uploadId": "..." }` from `/upload`), `editOf` (id of a user message to
  replace), `retryOf` (id of an assistant message to regenerate), and
  `delivery` (optional, additive v1.6.1: `"queue"` or `"steer"`).
- Rules:
  - `delivery`, when present, MUST be the string `"queue"` or `"steer"`; any
    other value (including `null`) returns `bad-request`.
  - `delivery` is not allowed together with `editOf` or `retryOf`
    (`bad-request`; message
    `params.delivery is not allowed together with params.editOf or params.retryOf`).
    Edits and retries are never queued or steered. New clients MUST omit
    `delivery` when idle and when editing or retrying.
  - `delivery: "queue"` requires `capabilities.queue`; `delivery: "steer"`
    requires `capabilities.steer`. When disabled the host returns
    `not-supported` with `Not supported yet: queueing messages.` or
    `Not supported yet: steering the running reply.` respectively.
  - Without `retryOf`, at least one of non-empty `text` (after trim) or
    `attachments` is required.
  - `editOf` and `retryOf` are mutually exclusive. `editOf` requires
    `capabilities.editMessage`; `retryOf` requires `capabilities.retryMessage`.
    When disabled the host returns `not-supported` (for example
    `Not supported yet: editing messages.`).
  - `retryOf` accepts no text and no attachments; the host regenerates the
    response for that message.
  - Without `delivery`, a prompt while a run is already active for the session
    MUST still be rejected with `busy` (`The chat is already working.`),
    preserving v1 behavior exactly. The user stops the run before sending
    again.
  - With `delivery: "queue"` while a run is active, the host accepts the
    prompt into pending input that runs after the current reply/turn. With
    `delivery: "steer"` the host accepts it into the running turn, which
    delivers it before the next model call. Neither mode starts a new run at
    acceptance, and neither publishes a user transcript item optimistically.
    A `delivery` prompt sent while idle is treated as a normal prompt that
    starts a run; new clients never send that case.
  - Unknown, foreign or expired attachment ids return `bad-request`.
- Result: `{ "sessionId": "s1", "runId": "r1", "userItemId": "u1" }`, with
  optional additive v1.6.1 fields:
  `{ "sessionId": "s1", "runId": "r1", "userItemId": "u2", "queued": true,
  "delivery": "queue" }`. The existing `sessionId`, `runId` and `userItemId`
  string fields remain required and old clients ignore the additive fields.
  - For a normal accepted prompt the host creates the user item (with
    attachments/delivery state as applicable) and publishes run, item and
    delivery events. `runId` identifies the new run; `userItemId` identifies
    the user message item that delivery ticks target
    (`{ type: "delivery", itemId: userItemId, runId, ... }`, section 10.5).
    Ticks are not emitted at prompt acceptance: local hosts emit `sent` after
    any prefill preparation when prefill begins, and cloud hosts emit `sent`
    when the engine request is sent.
  - `queued` (optional boolean, default `false`): true only when the prompt
    was accepted into the active run's pending input rather than starting a
    run now. No new run starts at acceptance; the host MUST NOT publish
    `run started` for it and MUST NOT stop the active run. `runId` is the
    currently active run id (hosts may return `""` when the active run has no
    tracked AgentLAN id); clients MUST ignore `runId` for a queued result.
    `userItemId` is the id of the user transcript item the host will publish
    when the harness admits the message; it MUST match that item's `id` when
    it appears.
  - `delivery` (optional string): echoes the accepted delivery mode, `"queue"`
    or `"steer"`, when one was supplied.
  - If `queued` is false while a run was active, the host handled the prompt
    immediately (for example a Pi extension command returning `handled`) or
    the run ended and a new run started (Pi `started`); `runId` identifies the
    current/new run and `userItemId` identifies the item when one is created
    (`""` when none).
  - Follow-up user items are published later by the host with the returned
    `userItemId`; delivery ticks for follow-up items may be omitted when the
    host cannot attribute a separate engine request to them. Any emitted
    `delivery` event MUST target the follow-up item's own `userItemId` and a
    run id the host reports; never retarget the current run's ticks to a
    follow-up item (section 10.5).
- Errors: `busy`, `not-found`, `bad-request`, `not-supported`.

### 9.10 `session.stop`

- Params: `sessionId`.
- Result: `{ "sessionId": "s1", "stopped": true, "runId": "r1" }` while a run
  was active, or `{ "sessionId": "s1", "stopped": false }` when nothing was
  running. Stop is idempotent and MUST NOT return `busy`.
- The host stops the run, marks the assistant item `stopped`, and publishes a
  terminal `run` event with status `stopped`.
- `session.stop` MUST also discard pending follow-up inputs that were accepted
  with `delivery` for that session, leaving the session idle with no queued
  follow-ups. Hosts clear their harness-side queue as well as host bookkeeping
  before aborting: DSH clears the agent inbox; Pi sends `clear_queue` before
  `abort` because Pi abort alone would continue queued messages. If the agent
  is idle but has pending follow-ups, the host clears them and returns
  `stopped: false`. Discarded follow-ups never appear in the transcript later.
- Errors: `not-found`, `not-supported`.

### 9.11 `session.setModel`

- Params: `sessionId`, `model` (id from the current catalog: `hello.models` or
  the latest `catalog` event).
- Result: `{ "session": SessionSummary }` with the updated `model` and a
  normalized `thinking`. Hosts MUST normalize in this order: keep the current
  level if it is valid for the new model; otherwise use the new model's
  `defaultThinking` if valid; otherwise the first level in the new model's
  `thinking` list; otherwise omit `thinking` (the new model has no levels).
  The returned summary MUST already reflect the normalized level.
- Errors: `not-found`, `bad-request` (unknown model id), `not-supported`.

### 9.12 `session.setThinking`

- Params: `sessionId`, `thinking` (id from the session's current model's
  `thinking` list in the current catalog; a top-level union level that is not
  valid for that model is rejected).
- Result: `{ "session": SessionSummary }` with the updated `thinking`.
- Errors: `not-found`, `bad-request` (unknown level, or a level not valid for
  the session's current model), `not-supported`. DSH keeps the messages
  `Unknown thinking level: <id>` for an unknown id and
  `Unknown thinking level for this model: <id>` for a level valid elsewhere
  but not for the current model.

### 9.13 `session.autocomplete`

- Capability: `autocomplete` (section 7). Host-command candidates additionally
  need `hostCommands` and the `include` request field (v1.5.2).
- Params: `sessionId` (required); `query` (optional, 0-256 characters); `include`
  (optional, additive within protocol 1, v1.5.2): an array of at most 8 strings
  of at most 64 characters. The only recognized value is `"commands"`; unknown
  values are accepted and ignored. `query` is the raw text typed after the `/`
  trigger with no leading slash; an omitted or empty query asks for the full
  catalog. Hosts do not trim or rewrite it; a query containing whitespace
  returns no candidates, because whitespace ends a live `/` token in both
  harness message inputs.
- Result: `{ "sessionId": "...", "trigger": "/", "candidates": [...] }`
  (section 8.10).
- Include semantics: an omitted or empty `include` request returns the exact
  v1.5.1 prompt-capable catalog. Host-command candidates are added only when
  `include` contains `"commands"` AND the host advertises `hostCommands: true`;
  otherwise the response is the v1.5.1 catalog even if the field is present.
  `include` is harmless on older hosts, which ignore unknown params. Results
  keep the group order host commands first, then the v1.5.1 prompt-capable
  catalog.
- Matching: with an empty query, candidates are the session's full catalog in
  the harness's display order: DSH host commands in DSH web's order then skills
  in host order (sorted by name); Pi built-ins (`compact`) then prompt
  templates, then extension commands, then skills. With a query, hosts filter
  and rank case-insensitively the way the harness's `/` menu does: DSH host
  commands and skills are ranked independently (never letting a skill outrank a
  command), each by an ordered subsequence of the candidate name or its display
  `label` when present, with prefix hits before other hits; Pi keeps its
  single-list fuzzy ranking with bare skill names before full `skill:name`
  matches. Non-matching candidates are omitted; no match is an empty
  `candidates` array, never an error.
- Scope and side effects: candidates are session-scoped (DSH: the session's
  cwd and agent preset; Pi: the session workspace's prompt templates,
  extensions and skills). The host MUST NOT open a session, activate a cold
  agent, prompt a model or change session state for this command. DSH reads the
  same session-addressed skill catalog DSH web's `skills/list` uses and, with
  `include: ["commands"]`, the effective command catalog for the session's
  agent preset without activating a cold agent (a short-lived preset scope
  lease, released before returning; without the preset registry it falls back
  to the global catalog). A failed catalog read yields an empty group for that
  source, while an unknown session returns `not-found`. Pi's first request asks
  a live child for `get_commands`; for a cold session it uses a short-lived
  `pi --mode rpc --no-session` probe in the workspace (never a prompt). Either
  result is cached briefly between keystrokes; a failed or unsupported probe
  yields an empty candidate list. DSH advertises the capability only when its
  `sessionSkillCatalog` service (and thus a skill source) is mounted.
- Trigger and insertion (client contract): the composer opens candidates when
  the message input starts with `/` at position 0 and the caret is in that
  first token; the query is the text between `/` and the caret, and whitespace
  or a newline ends the menu. Selecting a candidate replaces the leading
  `/query` span with `insertText` (including its trailing space) and places the
  caret after it, preserving the rest of the draft. Selection never executes a
  command: the complete `/name ...` line is sent on Send and `session.command`
  (section 9.18) decides whether it runs as a host command or falls through to
  `session.prompt`. This matches Pi TUI's slash-command context and keeps DSH
  skill tokens at the start of the message; DSH web additionally opens its `/`
  menu after punctuation, which the host accepts as a query but the v1.5.x
  client does not detect.
- Limits: `/` is the only trigger in v1.5.x. `@` file/session references and
  tool-name completion are not served.
- Errors: `not-supported` (capability false or no adapter), `not-found` (unknown
  session), `bad-request` (invalid params). Clients MUST gate the request on the
  `autocomplete` capability so older hosts (whose shared server answers
  `Unknown command: session.autocomplete`) are never called, and MUST send
  `include: ["commands"]` only when the connection advertises `hostCommands`.
  Clients use the `detailFormat` field of a plan-review interaction (section
  8.6) and the whole-plan rule in section 8.4 to render plans as Markdown; both
  are additive and older hosts keep their existing rendering.

### 9.14 `workspace.list`

- Params: none (an object may be sent and is ignored).
- Result: `{ "workspaces": [Workspace...] }`: host-curated known workspaces
  (recent projects/folders) offered for a new chat. Each entry is an existing
  folder; hosts SHOULD keep the list short and stable.

### 9.15 `workspace.browse`

- Params: `path` optional (absolute path, `~` or `~/...`; omitted starts at
  the host's home directory or first allowed root).
- Result:

```json
{
  "path": "/home/me/projects",
  "parent": "/home/me",
  "entries": [ { "name": "site", "path": "/home/me/projects/site", "isDirectory": true } ]
}
```

  - Only folders are listed (the picker chooses a workspace folder); entries
    are sorted by name. Hidden folders are omitted by default. `truncated` is
    `true` when the host capped the listing.
  - `parent` is the parent folder path, or `null` at the top of the allowed
    roots.
  - Path boundaries: paths outside the host's allowed roots and symlinks that
    resolve outside them return `workspace-invalid`; a non-directory returns
    `workspace-invalid`; a missing path returns `not-found`.
  - Browsing does not create sessions. The chosen `path` is passed to
    `sessions.create` as `workspaceId`.
- Errors: `workspace-invalid`, `not-found`, `not-supported`.

### 9.16 `interactions.answer`

- Params: `sessionId`, `interactionId`, `answer` (section 8.6).
- Result: `{ "sessionId": "s1", "interactionId": "i7", "status": "answered", "answer": { ... } }`.
- First accepted answer settles the interaction. Hosts MUST serialize
  answering so that concurrent clients cannot both win; the loser receives
  `interaction-closed`. Answering an unknown session or interaction returns
  `not-found`; an interaction that already has a resolution (answered, expired
  or cancelled) returns `interaction-closed`.
- On settlement the host publishes an `interaction` event with
  `action: "resolved"` carrying the interaction's status and `resolution`
  (see 10.7). The answer is routed to the underlying harness; any attached
  client may answer and the desktop UI remains usable.
- Invalid answers (wrong kind, unknown option, missing required question,
  empty text when not allowed) return `bad-request`. Hosts MUST validate with
  `validateInteractionAnswer`.
- Errors: `not-found`, `interaction-closed`, `bad-request`, `not-supported`.

### 9.17 `alerts.watch`

- Params: `enabled` optional boolean, default `true`.
- Result:

```json
{
  "watching": true,
  "pending": [
    { "session": SessionSummary, "interaction": Interaction }
  ],
  "activeRuns": [
    { "session": SessionSummary, "runId": "r_live", "startedAt": 1800000000000 }
  ]
}
```

- `enabled: true` subscribes the connection to alert events for every session
  on the host (section 10) and returns a snapshot for reconnect resync:
  currently pending interactions and active runs, each with its session
  summary. `enabled: false` unsubscribes and returns
  `{ "watching": false, "pending": [], "activeRuns": [] }`.
- The foreground service calls `alerts.watch` after every (re)connect so
  pending approvals/questions and finished runs are not lost while offline.
- Errors: `not-supported`.

### 9.18 `session.command`

- Capability: `hostCommands` (section 7); additive within protocol 1, v1.5.2.
- Params: `sessionId` (required); `line` (required, 1-200000 characters): the
  complete slash-command line the user typed; `attachments` (optional, at most
  8 `{ "uploadId": "..." }` entries, the same shape as `session.prompt`).
  Hosts trim leading/trailing whitespace from `line` before matching.
- Result: `{ "sessionId": "...", "matched": boolean, "command"?: { "name": "...", "kind": "success" | "error", "text"?: "..." } }`.
  - `matched: false` means the trimmed line is not an executable host command
    for that session. It has no side effects (no upload is consumed, no session
    is activated, no prompt is sent) and the client may send the same text and
    attachments through `session.prompt` (skills, prompt templates, extension
    commands, plain text).
  - `matched: true` with `kind: "success"` is a completed host command; the
    host already consumed any attachments it accepted. `command.text` is an
    optional user-facing summary.
  - `matched: true` with `kind: "error"` is a completed command whose handler
    reported an error (for example DSH's `/compact` with nothing to compact, a
    Pi RPC compaction rejection, an unsupported attachment, or AgentLAN's
    refusal of DSH's built-in `/export`). The client keeps the draft and its
    attachments (the host kept the uploads) and shows `command.text`.
- DSH: the effective command catalog is the session's agent-preset catalog
  merged with the global registry, resolved without activating a cold agent
  (live agent, else session observation + a short-lived preset scope lease,
  else the global catalog). The line is parsed as
  `^/([a-z][a-z0-9_-]*)(?=$|[ \t\n\r])`; a line that is not a slash command or
  names no command in the catalog returns `matched: false`. DSH's built-in
  session log export (`@deepseek-ai/dsh-session-log-export`) is matched but
  refused without running its handler:
  `"Session log ZIP download is not available in AgentLAN; use DSH web to export this session."`
  Any other matched command resolves the live agent, or resumes the session
  through `sessionController.resolveAgent` (the activation a prompt performs),
  builds the submitted attachments from the uploads (encoded images and staged
  file receipts, using the same conversion as `session.prompt`), and calls
  DSH's `commands.execute(agent, line, attachments, signal)`. An undefined
  execution result returns `matched: false`; `{ kind, text? }` becomes the
  command result. A thrown handler error maps to `bad-request` (or the mapped
  DSH error code).
- Pi: only the `compact` built-in is executable (`/compact` or
  `/compact <instructions>` with the exact name). Every other line, including
  prompt templates, extension commands, skills, and the installed `/plan`
  extension command, returns `matched: false` without spawning a Pi child.
  Attachments cannot accompany `/compact`: the result is a matched error
  `"Attachments cannot accompany /compact."` and the uploads stay available.
  While a Pi run is active the call returns `busy` (`The chat is already
  working.`). Otherwise the host starts/reuses the session child, sends the Pi
  RPC `compact` command `{ customInstructions? }` with a 120 second timeout and
  returns success text `Compacted the session context (~N → ~M tokens).` when
  Pi reports `tokensBefore`/`estimatedTokensAfter`, else `Compacted the session
  context.` Pi RPC rejections (`Nothing to compact`, `Already compacted`,
  compaction cancelled/failed) are matched command errors with Pi's message;
  spawn/infrastructure failures are protocol errors.
- Errors: `not-supported` (capability false or no handler), `not-found`
  (unknown session), `bad-request` (invalid params, unknown attachment or a
  failed command execution), `busy` (Pi `/compact` while a run is active).
  Clients MUST gate the call on `hostCommands` and treat a `matched: false`
  result as a fall-through to `session.prompt`, never as a failure. Command
  output is a transient notice on the phone, not a transcript row; hosts may
  still record their own lifecycle events (DSH records `command/run` and
  `command/done` in the session log).

---

## 10. Events

Events are host to client messages with a `type` and a `sessionId` (except
host-level errors and the connection-wide additive `catalog` event). The shared
server routes them:

- **Opened sessions:** a connection receives every event for a session it
  subscribed to with `sessions.open`, exactly as published by the host.
- **Alert subscribers:** a connection with `alerts.watch` enabled receives only
  alert events: every `interaction` event (requested and resolved) and every
  terminal `run` event (`finished`, `stopped`, `error`), plus unsolicited
  `error` events. These copies carry a `session` summary (chat title, workspace
  and flags) so notifications can show connection, chat and event kind. A
  connection that both opened the session and watches alerts receives the
  event once.
- **Non-alert events** (`assistant`, `thinking`, `tool`, `transcript`,
  `delivery`, `team`, non-terminal `run`) are never sent to alert-only
  connections.
- **`session` events** are generated by the shared server after successful
  `sessions.rename`, `sessions.archive`, `sessions.pin` (updated) and
  `sessions.delete` (deleted) commands, and are sent only to connections that
  have the session open. They are not sent to alert-only connections.

### 10.1 `session`

```json
{ "type": "session", "action": "updated", "sessionId": "s1", "session": SessionSummary }
{ "type": "session", "action": "deleted", "sessionId": "s1" }
```

Sent when a chat's title, pin or archive state changes or the chat is deleted.
`updated` carries the full updated summary.

### 10.2 `transcript`

```json
{ "type": "transcript", "sessionId": "s1", "items": [TranscriptItem...] }
```

A full replacement snapshot of the session transcript. Hosts publish it when
history changes outside incremental item events (session resumed, desktop
rewind, external edit). Clients replace their local list for the session.
User items carry the optional `turn` timing block (section 8.7) when the host
knows it; live clients complete a running turn's end time/status from the
terminal `run` event (section 10.4), while `sessions.open` and later snapshots
reproduce the stored timing after reconnect. When `capabilities.agentUpdates`
is true, snapshots also carry subagent and Agent Teams updates as `notice`
items with the optional `agentUpdate` payload (section 8.9); the host
publishes a new full snapshot when such an update arrives, and a reconnect
reproduces the same rows from durable history.

### 10.3 `assistant`, `thinking`, `tool`

```json
{
  "type": "assistant",
  "sessionId": "s1",
  "itemId": "m2",
  "runId": "r1",
  "item": TranscriptItem,
  "delta": "newly appended text",
  "done": false
}
```

- `type` is `assistant`, `thinking` or `tool`.
- `itemId` identifies the streaming item. `item` is the complete normalized
  item snapshot at this moment (clients upsert by `itemId`); `item.text` is
  the accumulated text. `delta` is the chunk appended since the previous event
  for this item (it may be `""`). `done` is `true` on the final event for the
  item, whose `item.status` is then `complete`, `failed` or `stopped`.
- `tool` events carry the tool object inside `item.tool` (`callId`, `name`,
  `input`, `output`, `status`) and stream output through `item.text`/`delta`.
- `runId` is optional. Events for one item have monotonically growing text.

### 10.4 `run`

```json
{ "type": "run", "sessionId": "s1", "runId": "r1", "status": "started", "startedAt": 1800000000000 }
{ "type": "run", "sessionId": "s1", "runId": "r1", "status": "finished", "endedAt": 1800000009000 }
{ "type": "run", "sessionId": "s1", "runId": "r2", "status": "error", "error": { "code": "bad-request", "message": "Provider failed." } }
{ "type": "run", "sessionId": "s1", "runId": "r1", "status": "stopped" }
```

- `status` is `started`, `finished`, `stopped` or `error`. The terminal statuses
  are `finished`, `stopped` and `error`; they are alert events.
- `startedAt` (on `started`) and `endedAt` (on terminal events) are host epoch
  milliseconds from the real run boundaries. They are the exact live clock
  source for the Work details elapsed/`Completed in` duration (section 8.7);
  history/reconnect timing is carried on the user item's `turn` block.
- `error` (only for `status: "error"`) holds `{ code, message, data? }` using
  the frozen error codes.
- A run starts when `session.prompt` is accepted and ends with a terminal event
  after all item events for that run are done. `runId` matches the value
  returned by `session.prompt`.
- Exception (v1.6.1): a prompt accepted with `queued: true` does not start a
  run at acceptance. The host publishes `run` started/terminal events for the
  later queued messages only as the harness executes them. In DSH a queued
  follow-up that becomes a new turn starts a new AgentLAN run at that turn's
  `turn/start`; a steered message inside the current turn does not start a
  new run. In Pi queued and steered follow-ups are delivered inside the
  existing Pi agent run, so no new run starts. A run's `runId` still matches
  the value returned by the prompt that started it.

### 10.5 `delivery`

```json
{ "type": "delivery", "sessionId": "s1", "itemId": "u1", "runId": "r1", "phase": "sent", "at": 1800000000000 }
{ "type": "delivery", "sessionId": "s1", "itemId": "u1", "runId": "r1", "phase": "read", "at": 1800000002500 }
```

- `phase` is `sent`, `read` or `failed`; `at` is the host timestamp in epoch
  milliseconds; `error` is an optional short message for `failed`. `itemId`
  is the prompt's user message and `runId` is the run started for that prompt.
- Common guarantees for every host that advertises `deliveryTicks: true`:
  - Per run and user item there is at most one `sent`, one `read` and one
    `failed`. Extra assistant steps, tool loops or provider retries add none.
  - `sent` precedes `read`, and `read` is published before the first
    `assistant`, `thinking` or `tool` output item event for that run.
  - Ticks never downgrade: a `read` item stays read, a failed prompt emits
    `failed`, and no `failed` follows a `read`. A `read` observed without a
    prior `sent` emits `sent` first.
  - `at` values are non-decreasing (`read.at >= sent.at`).
- **Local/exact semantics (Pi in v1.2).** Local models can load into memory, so
  the two boundaries are reported exactly:
  - `sent` when the message reaches the LLM engine after any prefill
    preparation such as model loading has finished and prefill has just begun
    (the provider stream start, Pi's first assistant `message_start`). Prompt
    submission, `agent_start` and `turn_start` emit nothing.
  - `read` when prefill is done and the next stage begins: the first thinking,
    tool-calling or answering output (`thinking_start`/`text_start`/
    `toolcall_start` or their deltas, or `tool_execution_start`).
  - Neither phase while the model is still loading into memory; a long prefill
    shows only `sent`.
  - A run that fails before `read` emits `failed` with a short `error`.
- **Follow-up items (v1.6.1).** The initiating prompt's user item keeps its
  existing ticks. A follow-up item accepted with `delivery` MAY omit
  `delivery` ticks when the host cannot attribute a separate engine request
  to it. Any emitted `delivery` event MUST target the follow-up item's own
  `userItemId` and a run id the host reports; hosts MUST NOT retarget the
  active run's ticks to a follow-up item (for example a steered message
  inside the current DSH or Pi run leaves the opening user item bound).
- **Cloud/approximate semantics (DSH in v1.2).** DSH does not expose the
  prefill boundary, so delivery ticks are enabled with the documented
  approximation:
  - `sent` when the request is sent to the engine (DSH starts an assistant
    stream attempt: the `agent/assistant-stream` start frame, emitted as the
    engine request is issued). Prompt submission, `turn/start` and `step/start`
    emit nothing because they can include preparation before the request.
  - `read` when the first thinking, tool-calling or answering output begins
    (the first reasoning/tool-call/text output chunk; the first durable
    assistant output or `tool/call` event is the fallback when no stream chunk
    was observed), approximating cloud prefill completion.
  - Cloud has no model-loading boundary to distinguish, so the host never
    claims one; a long cloud prefill shows only `sent` until output begins.
  - A run that errors before `read` emits `failed` with the run's error message.
- Hosts that advertise `deliveryTicks: false` emit no `delivery` events and no
  `delivery` block on user items.
- Delivery state is live information: after reconnect the host includes
  `delivery` on user items only when it can reconstruct it. Pi keeps it for the
  live session; the DSH helper keeps the strongest block per user item in
  memory for the host process (history from before the helper started omits
  it). Clients keep the strongest tick state they have seen for an item.
- The event shape and transcript `delivery` block are unchanged from v1: this
  is an additive capability/behavior change, and existing clients that ignore
  `delivery` events or hide ticks without `deliveryTicks` keep working.

### 10.6 `interaction`

```json
{ "type": "interaction", "sessionId": "s1", "action": "requested", "interaction": Interaction }
{ "type": "interaction", "sessionId": "s1", "action": "resolved", "interaction": Interaction }
```

- `requested`: a new pending approval or question. `interaction.status` is
  `pending`.
- `resolved`: the interaction is settled. `interaction.status` is `answered`,
  `expired` or `cancelled` and `interaction.resolution` carries the answer (if
  answered), `answeredAt` and optionally `answeredBy`. Timeouts produce
  `expired`; withdrawal produces `cancelled`.
- Both actions are alert events. The resolved event is published to every
  watcher and alert subscriber so pending sheets clear on all devices. An
  interaction is settled by the first accepted answer; later answers receive
  `interaction-closed`.
- Interaction kinds map from the harnesses: DSH approvals and user questions
  (`confirm`, choice, free text, editor content, question batches) and Pi
  `extension_ui_request` dialogs (`confirm`, `select`, `input`, `editor`).
  Plan-review questions are a generic `questions` interaction.

### 10.7 Unsolicited `error`

```json
{ "type": "error", "code": "upload-failed", "message": "Disk full.", "scope": "session", "sessionId": "s1", "session": SessionSummary }
{ "type": "error", "code": "busy", "message": "Host overloaded.", "scope": "alerts" }
```

- `scope: "session"` (with `sessionId`) is delivered to connections that have
  the session open and to alert subscribers; the copy sent to alert
  subscribers includes the `session` summary. `scope: "alerts"` (no session)
  is delivered only to alert subscribers.
- Error events carry `id`-less errors; command failures use the same `code`
  set with `id` (section 6.3).

### 10.8 Ordering and reconnect

- Messages on one connection arrive in the order the host wrote them. For one
  item, text grows monotonically; `run started` precedes item events; the
  terminal `run` event follows the final `done` item events; `interaction
  requested` precedes `interaction resolved`; `session deleted` follows the
  last event for that session.
- After a reconnect clients MUST resync instead of relying on missed events:
  `sessions.open` for the visible chat (transcript, pending interactions,
  active run) and `alerts.watch` for the foreground service (pending
  interactions and active runs). Snapshots replace the corresponding local
  cache.

### 10.9 `catalog`

```json
{
  "type": "catalog",
  "models": [ /* same ModelOption shape as hello.models */ ],
  "thinking": [ /* same ThinkingOption union as hello.thinking */ ],
  "defaultModel": "acme-cloud/unseen-1",
  "defaultThinking": "zen",
  "capabilities": { "rename": true, "thinkingPicker": true, "modelPicker": true, "sandboxPolicy": true },
  "sandbox": {
    "mode": "workspace-write",
    "modeLabel": "Workspace Write",
    "workspaceRoot": "/home/me/projects/site",
    "approval": "ask",
    "approvalLabel": "Ask when approval is needed",
    "preset": "workspace-write",
    "presetLabel": "Workspace Write",
    "presets": [{ "id": "read-only", "label": "Read Only" }, { "id": "workspace-write", "label": "Workspace Write" }],
    "editable": false
  }
}
```

- An additive, connection-wide event sent to every connected client when the
  host's model/thinking catalog, derived capabilities or host sandbox policy
  change after `hello`.
  It has no `sessionId`, is not an alert event and is not sent through
  `host.publish`; the shared server broadcasts it via `host.applyCatalog`
  (section 12). Existing v1 clients that do not know this event type ignore it
  and keep their previous catalog until reconnect.
- It is a full replacement: `models`, `thinking`, `defaultModel`,
  `defaultThinking`, `capabilities` and `sandbox` replace the values from
  `hello` and any earlier `catalog` event. `defaultModel`/`defaultThinking` are
  omitted when none; `capabilities` is the complete set of capability flags.
  `sandbox` is the host-level `SandboxPolicy` (section 8.8) and is present when
  `capabilities.sandboxPolicy` is true; if the capability becomes false or the
  host has no policy, `sandbox` is omitted and clients clear the previously
  known host policy. There is no revision field: WebSocket order is
  authoritative and the last catalog wins.
- On receipt, clients replace the catalog/capabilities and re-resolve the
  current session's `model`/`thinking` strictly within the selected model's
  new `thinking` list (keep a valid level, otherwise that model's
  `defaultThinking` or first level; hide the picker when the model has no
  levels). Session summaries that changed are also republished by the host as
  `session` `updated` events after the `catalog` event.
- Hosts invoke their optional `refreshCatalog` adapter hook before sending
  `hello` and before answering `GET /info`; a catalog refresh that changes the
  catalog broadcasts `catalog`. Hosts also refresh when the harness reports a
  catalog/provider/settings/credential change or a session model selection
  (section 12).

### 10.10 `team`

```json
{ "type": "team", "sessionId": "s1", "team": TeamState }
```

- Additive v1.6, capability-gated by `agentTeams`. A full replacement of the
  root Session's Team state (section 8.11) for connections that opened that
  Session. It is not an alert event: alert-only connections MUST NOT receive
  it, and it does not carry an alert `session` summary.
- Hosts publish it when the wire `TeamState` changes after a durable
  `team/mode`, `team/task` or parent `subagent/catalog` change (and may
  publish the initial state after open). Repeated events that produce the
  same wire object MUST NOT republish. Child/subagent Sessions never publish a
  `team` event.
- Clients replace their cached Team state for `sessionId` with the event's
  `team` object; ordering with `sessions.open` follows WebSocket order (an
  open snapshot is authoritative when it arrives after earlier events).
  Existing v1 clients that do not know this event type ignore it.

---

## 11. Reconnect and offline semantics

The protocol supports the product's offline rules:

- The last opened transcript is cached on the device and shown read-only while
  the connection is offline. Drafts remain in the composer; Send is disabled
  and nothing is auto-sent when the connection returns. Reconnect requires a
  fresh `hello`; if the cookie has expired the client re-logins with its stored
  PIN first.
- Hosts keep no per-client state beyond the current connection: closing the
  connection drops subscriptions and alert flags. `sessions.open` and
  `alerts.watch` restore everything the client needs.
- A host restart invalidates sessions (cookies) and any live runs on that
  host; the client re-logins and re-opens.
- Re-entering an active chat (open or reopen during a running turn) returns the
  host-observed in-flight streaming items in `sessions.open` (section 9.4) and
  keeps publishing their updates to the reopened subscription; work details do
  not disappear at open and reappear only when the step settles. Hosts whose
  runtime was not observing the attempt from its first stream chunk show that
  step when it settles durably (documented host limitation).

---

## 12. Host adapter contract (`hosts/shared`)

`hosts/shared` implements every transport, auth, validation, gating and
routing rule in this document. A host adapter imports `createHostServer` (and
helpers) from `hosts/shared/src/index.js` and provides:

```js
import { createHostServer, createLogger, createWorkspaceBrowser, defaultPinPath, writeUploadFile, normalizeAttachment } from '../shared/src/index.js';

const host = createHostServer({
  harness: 'dsh',                 // lowercase harness id
  name: 'Desk DSH',               // advertised display name
  version: '0.1.0',
  port: 3083,                     // default ports: dsh 3083, pi 7691
  pinFile: defaultPinPath('dsh'), // ~/.config/agentlan/dsh/pin, mode 0600
  capabilities: { /* all capability flags */ },
  models: [ /* hello catalog */ ],
  thinking: [ /* hello catalog */ ],
  defaultModel: 'deepseek-flash',
  defaultThinking: 'low',
  sandbox: { /* optional host SandboxPolicy (section 8.8); sent only when capabilities.sandboxPolicy is true */ },
  logger: createLogger({ name: 'agentlan:dsh' }),
  adapter: {
    sessionsList(params, ctx) {},
    sessionsSearch(params, ctx) {},
    sessionsCreate(params, ctx) {},
    sessionsOpen(params, ctx) {},
    sessionsRename(params, ctx) {},
    sessionsDelete(params, ctx) {},
    sessionsArchive(params, ctx) {},
    sessionsPin(params, ctx) {},
    sessionPrompt(params, ctx) {},
    sessionStop(params, ctx) {},
    sessionSetModel(params, ctx) {},
    sessionSetThinking(params, ctx) {},
    sessionAutocomplete(params, ctx) {},
    sessionCommand(params, ctx) {},
    workspaceList(params, ctx) {},
    workspaceBrowse(params, ctx) {},
    interactionsAnswer(params, ctx) {},
    // Optional hooks:
    alertsSnapshot(ctx) { return { pending: [], activeRuns: [] }; },
    getSessionSummary(sessionId) { return sessionSummaryOrNull; }, // synchronous
    async refreshCatalog({ context }) { /* refresh runtime catalogs, then host.applyCatalog(...) */ },
    async saveUpload({ sessionId, kind, filename, mime, data, fields, ctx }) { /* return Attachment */ },
    async handleHttp(req, res, url, ctx) { return false; },
  },
});
await host.start();
```

- The shared server normalizes `capabilities`, gates capabilities, validates
  params, enforces peer guard, rate limits, cookies, multipart parsing, upload
  limits, JSONL envelopes, per-connection command ordering, result-shape
  checks, session subscriptions, alert routing and session event broadcasts.
- Handlers receive already validated/normalized `params` and `ctx`
  (`connectionId`, `remoteAddress`, `sessionId`, `server`) and return the
  documented `data` object, or throw `HostError(code, message, data?)` from the
  frozen code list. Returned results must match the shapes in section 9;
  malformed results are reported as `bad-request` (`Internal host error.`).
- Handlers that need to push live data call `host.publish(sessionId, event)`
  (events from section 10 except the server-managed `session`, `catalog` and
  `error`) or `host.publishError({ code, message, sessionId?, data? })`. The
  shared server validates events, routes them to opened sessions and alert
  subscribers, and attaches session summaries for alert copies using
  `getSessionSummary`.
- Optional `refreshCatalog({ context })` is awaited before `hello` and before
  `GET /info` (bounded by an 8 second timeout; failures use the cached
  catalog). It refreshes the adapter's runtime catalog and calls
  `host.applyCatalog({ models, thinking, defaultModel?, defaultThinking?,
  capabilities? })`. `applyCatalog` validates/normalizes the full replacement,
  updates the server's catalogs and capabilities, and broadcasts the additive
  `catalog` event (section 10.9) to every connection that already received
  `hello` when anything changed. Omitted `models`/`thinking`/`capabilities`
  keep their previous value; a present `defaultModel`/`defaultThinking` of
  `null`, `undefined` or `""` clears it. Adapters may call `host.applyCatalog`
  directly when the harness reports a catalog change, and use
  `host.broadcastSession(sessionId, 'updated', summary)` when a session's
  selected-model pair changes without a command response covering it.
- `saveUpload` receives the authenticated session id, kind, sanitized-by-host
  input filename, MIME type, bytes and form fields, and returns an Attachment.
  `writeUploadFile` stores bytes as `<directory>/<uploadId>-<sanitized name>`
  with mode 0600 and returns `{ id, name, mime, kind, size, sha256, localPath,
  relativePath? }`.
- `alertsSnapshot` returns pending interactions and active runs for
  `alerts.watch` snapshots. `getSessionSummary` is synchronous and used to
  enrich alert copies and `session` events; keep its summary's `sandbox` field
  current so those copies carry the effective policy too.
- Sandbox policy (v1.3, section 8.8): the optional `sandbox` host option is
  sent as `hello.sandbox` only when `capabilities.sandboxPolicy` is true (the
  server drops it otherwise, and `/info` never includes it). Every handler
  returning a `SessionSummary` may attach the session's effective read-only
  `SandboxPolicy` as `sandbox`; hosts that cannot determine one omit the field.
  `refreshCatalog`/`host.applyCatalog({ sandbox })` replaces the host-level
  policy and broadcasts it in `catalog` (omit `sandbox` from an update to keep
  the previous one; pass `null` to clear it). Adapters publish a permission
  change outside a command response with
  `host.broadcastSession(sessionId, 'updated', summary)`; hosts whose harness
  has no analogous policy advertise `sandboxPolicy: false` and send no
  `sandbox` fields.
- `InteractionStore` (`hosts/shared/src/interactions.js`) tracks pending
  approvals/questions: `add(interaction, { sessionId })`,
  `answer({ sessionId, interactionId, answer, answeredBy? })`,
  `resolve(interactionId, { status: 'expired' | 'cancelled' })`,
  `cancelSession(sessionId)`, `pendingInteractions(sessionId)`,
  `listPending()`. `answer()` throws `not-found` / `interaction-closed` /
  `bad-request` as specified and returns the settled interaction to publish as
  a resolved `interaction` event.
- `createWorkspaceBrowser({ roots, home })` enforces path boundaries and lists
  folders for `workspace.browse`; `resolveWorkspace` validates a folder for
  `sessions.create`. Hosts MUST use it (or equivalent checks) so browsing and
  uploads stay inside allowed roots.
- Agent updates (v1.3, section 8.9): adapters whose harness exposes subagent
  or agent-team activity advertise `agentUpdates: true` and include `notice`
  transcript items with an `agentUpdate` payload in `sessions.open` snapshots
  and live `transcript` events; the shared server relays them unchanged and
  adds no state. Hosts must produce the same rows from durable history and
  live events, keep their ids/order stable, and send no `agentUpdate` payloads
  while the capability is false. `normalizeTranscriptItem` validates and
  normalizes the optional payload when a host uses it. Hosts without an
  analogous runtime advertise `agentUpdates: false`.
- Autocomplete (v1.5.1, sections 8.10 and 9.13): adapters whose harness has
  prompt-capable `/` candidates advertise `autocomplete: true` and implement
  `sessionAutocomplete(params, ctx)` returning
  `{ sessionId, trigger: '/', candidates }`. Candidates are session-scoped,
  inserted as `insertText`; the v1.5.1 catalog is limited to what the harness
  can expand or execute from sent prompt text (DSH user-invocable skills; Pi
  prompt templates, extension commands and skills). A host without such
  candidates advertises `autocomplete: false`; the shared server gates the
  command on the capability before validation, and clients must not send it
  when the capability is false. With `include: ["commands"]` (v1.5.2) and
  `hostCommands: true`, the adapter prepends its host-command group; the
  shared server validates `include` (max 8 entries, each <= 64 characters) and
  passes it through unchanged so hosts ignore unknown values.
- Host commands (v1.5.2, sections 8.10, 9.13 and 9.18): adapters whose harness
  exposes non-skill composer commands advertise `hostCommands: true` and
  implement `sessionCommand(params, ctx)` returning
  `{ sessionId, matched, command? }`. The shared server gates `session.command`
  on the capability before validation (label `host commands`), validates the
  params (`line` 1-200000 characters, optional `attachments`) and checks the
  result shape (boolean `matched`; no `command` when false; a `{ name, kind:
  "success" | "error", text? }` command when true). A host without such
  commands advertises `hostCommands: false`; older hosts omit the key (read as
  false) and their shared server answers `Unknown command: session.command`.
  Clients gate the request and `include` on the advertised capability.
- Queue and steer follow-ups (v1.6.1, section 9.9): the shared
  `validateSessionPromptParams` accepts the optional `delivery` field
  (`"queue"` / `"steer"`), rejects other values, rejects `delivery` together
  with `editOf`/`retryOf`, and gates `delivery: "queue"` on `capabilities.queue`
  and `delivery: "steer"` on `capabilities.steer` before the content rules.
  `RESULT_VALIDATORS['session.prompt']` still requires string `runId` and
  `userItemId`, and requires `queued` (when present) to be boolean and
  `delivery` (when present) to be `"queue"` or `"steer"`. Adapters that
  advertise the capabilities accept a running prompt with `delivery`, keep
  their active run bookkeeping, return `queued`/`delivery` and the user item
  id the harness will publish later, and discard pending follow-ups on
  `sessionStop` (host-harness queue plus host records). Hosts without the
  capabilities advertise them false, omit the result fields, and keep
  rejecting a running prompt without `delivery` as `busy`.
- Built-in Agent Teams (v1.6, sections 8.11, 9.4 and 10.10): adapters whose
  harness exposes root-Session team state advertise `agentTeams: true`,
  include the optional `team` field in `sessionsOpen` results only for root
  Sessions with state, and publish `{ type: "team", team }` via
  `host.publish(sessionId, event)` on full-replacement changes. The shared
  server validates the event (`normalizeTeamState`), routes it only to
  connections that opened that Session (never to alert-only connections),
  and adds `sessionId`; `sessions.open` accepts an optional object `team`.
  Adapters MUST NOT mutate Team state through this protocol (read-only in
  v1.6). Hosts without the runtime advertise `agentTeams: false`, omit
  `team`, and never publish `team` events. `normalizeTeamState`,
  `normalizeTeamTask` and `normalizeTeamMember` in `hosts/shared` validate
  or normalize the object before sending.
- Tool result enrichment (v1.6, section 8.4): adapters using
  `normalizeTranscriptItem` or sending `tool` items directly may include
  metadata-only `tool.attachments` (`{ id, name, mime, size, kind }`),
  `tool.outputTruncated` and `tool.outputSize`; hosts cap displayed text at
  262144 characters with the documented marker and use a failed tool's
  `error.reason` when no text block exists. The shared server preserves the
  additive fields and adds no state; clients that do not know them ignore
  them.
- DSH: keeps its web UI and adds a helper plugin/host; the loopback pairing
  page is served through `handleHttp` and restricted to loopback peers. It
  advertises `sandboxPolicy: true` when DSH's `sandboxPolicy` service is
  mounted and maps `hello.sandbox` from the default preset plus deployment
  fallback root and `SessionSummary.sandbox` from each session's permission
  state (see section 8.8). It advertises `agentUpdates: true` and normalizes
  DSH subagent settlements and relayed messages, native Agent Teams messages,
  the legacy Agent Teams plugin's member reports, control notices and
  `agent_teams_create` team cards, and DSH 0.4 built-in subagent/team data
  (`subagent/catalog` v3 names, `agent-message` relays, `subagent-settled`
  `stopReason` and team-aware family/grouping) into collapsed rows (see
  section 8.9); `capabilities.agentUpdates: false` disables the rows and the
  capability. It advertises `agentTeams: true` when DSH 0.4's built-in
  `agentTeams` service and Session query are mounted, maps the root
  `agentTeam`/`subagentCatalog` projections to `TeamState`, and publishes
  full-replacement `team` events; `capabilities.agentTeams: false` omits
  `team` and suppresses those events. DSH 0.4's model catalog is read from
  `ctx.modelController.catalog()`, session content search from
  `ctx.sessionSearch`, workspace directories from the workspace
  environments' main directory, and session-local model/thinking selection
  uses `agent.model.select` without saving the global default.
  It advertises `autocomplete: true` when DSH's `sessionSkillCatalog` service
  is mounted and maps its user-invocable skills (the `skills/list` catalog) to
  `session.autocomplete`; `capabilities.autocomplete: false` disables the
  command. It advertises `hostCommands: true` when its `commands` service and
  `sessionController` are mounted: with `include: ["commands"]` the command
  catalog is merged with the skills in DSH web's order (`Goal`, `Plan`,
  `Feedback`, `Compact`, `Permission`, remaining custom rows; the built-in
  `/export` is excluded), and `session.command` runs a matched line through
  DSH's command registry. `capabilities.hostCommands: false` keeps the
  v1.5.1 skill-only catalog and gates `session.command`. DSH 0.4 advertises
  `queue: true`, `steer: true` and forwards `delivery` to
  `sessionController.prompt` as `mode: "queue"`/`"steer"`; Stop cancels the
  active turn and clears the agent's pending inbox (`agent.inbox.clear()`,
  including an idle agent with pending input), so the phone's Stop discards
  queued follow-ups.
- Pi: owns live Pi sessions (one Pi RPC child per live session, multiplexed to
  all clients), default port 7691, and a loopback-only desktop page using this
  same protocol. Pi uploads of general files go into a host-managed folder in
  the selected workspace and are referenced by `workspacePath`. Pi advertises
  `sandboxPolicy: false` and sends no `sandbox` fields; it has no subagent or
  agent-team runtime, advertises `agentUpdates: false` and sends no
  `agentUpdate` payloads. It advertises `autocomplete: true` and maps the
  prompt templates, extension commands and skills reported by Pi's
  `get_commands` RPC (live child, or a cached `--no-session` probe for a cold
  session) to `session.autocomplete`; Pi built-in TUI commands stay excluded.
  It also advertises `hostCommands: true`: with `include: ["commands"]` the
  `compact` built-in (`Manually compact the session context`) is prepended and
  a prompt-capable row with the same name is dropped, and `session.command`
  maps `/compact [instructions]` to the Pi RPC `compact` command (120 second
  timeout); all other Pi built-ins remain excluded. Pi advertises
  `queue: true`, `steer: true`, sends running prompts with
  `streamingBehavior: "followUp"`/`"steer"`, maps Pi dispositions
  `queued`/`handled`/`started`, and maps the queued user echo to the returned
  `userItemId`; `sessionStop` sends Pi `clear_queue` before `abort` and
  discards host pending follow-ups.

---

## 13. Conformance checklist

A host or client conforms to v1 when:

- [ ] mDNS advertises `_agentlan._tcp` with TXT `version=1`, `harness`, `name`
      and answers PTR/SRV/TXT/A queries; goodbye uses TTL 0.
- [ ] PIN file is mode 0600 in a 0700 directory; PIN is never logged.
- [ ] Private-LAN peer guard rejects public, CGNAT and unparseable peers on
      HTTP and WebSocket upgrades.
- [ ] `/agentlan/v1/info`, `/agentlan/v1/login`, `/agentlan/v1/logout`,
      `/agentlan/v1/upload`, `/agentlan/v1/download`, `/agentlan/v1/ws` behave
      as specified.
- [ ] Login failures and general requests are rate limited; lockout and
      general limits return `429 unauthorized` with `Retry-After`.
- [ ] WebSocket upgrade requires the session cookie; `hello` is first with
      protocol, harness, name, version, capabilities, models, thinking.
- [ ] Model/thinking catalogs are refreshed from the harness runtime before
      `hello`/`/info`, carry each model's current levels with arbitrary
      ids/labels/order, support models with no levels, and broadcast `catalog`
      when they change; selected-model or catalog changes republish valid
      session summaries after the catalog event.
- [ ] Work details timing: user items carry `turn` only for real host turn/run
      boundaries (`startedAt`, optional `endedAt`, `status`), `sessions.open`
      and `transcript` snapshots reproduce that timing after reconnect, and
      `run` `startedAt`/terminal `endedAt` are exact host clock values; no
      duration is fabricated when timing is unknown.
- [ ] Every command in section 9 is implemented or returns `not-supported`;
      every error uses one of the eight frozen codes.
- [ ] Capability gating precedes parameter validation; disabled features return
      `Not supported yet: ...` messages.
- [ ] Sandbox policy: hosts with an analogous policy advertise
      `sandboxPolicy: true`, send a normalized read-only `SandboxPolicy` in
      `hello.sandbox` (and `catalog.sandbox` on change), keep
      `SessionSummary.sandbox` current in command results, `session` events and
      alert copies, and publish a `session` `updated` event when a live
      permission change occurs; other hosts advertise `false` and send no
      `sandbox` fields; `/info` never carries the policy object.
- [ ] Agent updates: hosts with subagent or agent-team activity advertise
      `agentUpdates: true` and send collapsed `notice` items carrying
      `agentUpdate` (section 8.9) in `sessions.open` and live `transcript`
      events with stable ids, label/title/summary/status, grouping/order and
      timing; history, live and reconnect agree; other hosts advertise `false`
      and send no `agentUpdate` payloads.
- [ ] Opened sessions receive all events; alert subscribers receive only
      interaction, terminal run and error events with a `session` summary.
- [ ] Uploads are authenticated multipart uploads with kind, size and count
      limits; Pi general files land in the workspace.
- [ ] File downloads: hosts with `fileDownload: true` stream readable regular
      files through `GET /agentlan/v1/download` with session authentication,
      LAN guard, absolute-path validation, exact length/disposition headers and
      clear errors; unauthenticated, relative, directory, non-regular and
      unreadable requests are rejected.
- [ ] Ask-questions custom typed answers: hosts with `questionCustomAnswers:
      true` may send `allowCustom`/`multiSelect`/`allowEmpty` on choice
      interactions and nested choice questions; `interactions.answer` accepts
      and validates `custom` and `selected`, resolved answers preserve them,
      and single-select custom overrides option selection exactly as DSH web
      does; hosts without the capability omit those fields and reject `custom`.
- [ ] Autocomplete: hosts with `autocomplete: true` implement
      `session.autocomplete` for the `/` trigger (section 8.10) with
      session-scoped candidates, `insertText` replacement text, harness display
      order and query ranking; without `include` only prompt-capable candidates
      are listed (DSH user-invocable skills; Pi prompt templates, extension
      commands and skills), and with `include: ["commands"]` plus
      `hostCommands: true` the host-command group comes first (DSH web order
      with `label` faces, built-in `/export` excluded, custom rows included; Pi
      `compact` only, conflicting prompt rows dropped); the command has no
      session/model side effects and returns an empty `candidates` list for no
      match or an unavailable catalog; hosts without the capability advertise
      `false` and clients gate on it.
- [ ] Host commands: hosts with `hostCommands: true` implement
      `session.command` (section 9.18): `matched: false` for non-commands with
      no side effects and no consumed uploads; `matched: true` command results
      with `success`/`error` kinds; built-in DSH `/export` refused without
      running its handler; Pi `/compact` mapped to the RPC with a 120 second
      timeout, attachments refused, active runs `busy`; old hosts omit the
      capability and clients fall through to `session.prompt` only on
      `matched: false`.
- [ ] Queue and steer (v1.6.1): hosts with `queue`/`steer` accept
      `session.prompt` with the matching `delivery` while a run is active,
      return `queued: true` (when accepted into pending input) with the
      active run id and the future user item id, start no new run at
      acceptance, publish the user item with that id when the harness admits
      it, and omit the additive fields for a normal prompt. Requests without
      `delivery` still return `busy` while running, invalid/unsupported
      delivery values return `bad-request`/`not-supported`, and `session.stop`
      discards pending follow-ups.
- [ ] Plan rendering data: hosts with a plan-mode tool keep the complete parsed
      `tool.input` (never partial/streaming arguments) and mark the DSH
      plan-review interaction detail with `detailFormat: "markdown"`; clients
      render an `exit_plan_mode` item whose `input.plan` starts with a `#`
      heading as Markdown regardless of status and keep partial/heading-less
      payloads as ordinary tool rows.
- [ ] Agent Teams (v1.6): hosts with built-in team state advertise
      `agentTeams: true` and send the optional `sessions.open.team`
      `TeamState` for root Sessions only (present state is always an object,
      omitted otherwise), plus full-replacement `team` events for opened
      Sessions on wire-state change; `team` events are non-alert, child
      Sessions never emit team state, and hosts without the runtime
      advertise `false`, omit `team` and publish no team events.
- [ ] Tool result enrichment (v1.6): tool items may carry metadata-only
      `attachments` (`id`, `name`, `mime`, `size`, `kind`, never bytes),
      `outputTruncated` and `outputSize`; truncated text is capped at 262144
      characters with the documented marker in both `tool.output` and item
      `text`; failed results with no text block use a non-empty
      `error.reason`; old clients ignore the additive fields.
- [ ] `sessions.open` and `alerts.watch` snapshots are sufficient for reconnect
      resync without duplicate prompts or lost resolutions.
- [ ] Workspace browsing and workspace selection stay inside allowed roots,
      including symlink checks.

---

## 14. Versioning

- The protocol version is `1`, carried in mDNS TXT `version`, `/info.protocol`,
  `hello.protocol` and pairing `v`. All four MUST agree.
- Backward-incompatible changes require protocol version `2`; v1 hosts and
  clients are frozen to this document.
- Additive optional fields are allowed within v1: senders may add fields that
  v1 receivers ignore, and receivers MUST ignore unknown fields.
- New harness adapters use new `harness` identifiers and the existing
  capability/command/event set. Clients that do not know the harness show a
  clear "not supported yet" message; hosts of unknown harnesses still serve
  `/info`, mDNS and `hello` so the client can identify them.
- The eight error codes, eighteen commands, twenty-seven capability keys and
  ten event types in this document are frozen for v1. v1.3 adds the additive
  `sandboxPolicy` and `agentUpdates` capability keys, the `SandboxPolicy`
  object on `hello`, `catalog` and `SessionSummary`, the `agentUpdate` payload
  on `notice` transcript items (section 8.9), and no new command, item kind or
  event type. v1.5 adds the additive `fileDownload` capability key, the
  `/agentlan/v1/download` endpoint and the `endpoints.download` path, plus the
  additive `questionCustomAnswers` capability key and the interaction
  `allowCustom`/`multiSelect` fields and `custom`/`selected` answer fields
  (section 8.6); it adds no command, error code, item kind or event type.
  v1.5.1 adds the additive `autocomplete` capability key and the
  capability-gated `session.autocomplete` command with the
  `AutocompleteCandidate` object (sections 8.10 and 9.13); old clients ignore
  the capability and never send the command, and clients MUST gate the command
  on the capability so older hosts (which answer it as an unknown command) are
  not called. It adds no error code, event type or item kind.
  v1.5.2 adds the additive `hostCommands` capability key, the
  `session.autocomplete` request field `include` (with `"commands"` the only
  recognized value), the optional `AutocompleteCandidate.label` field, the
  capability-gated `session.command` command, and the optional interaction
  `detailFormat` field (section 8.6). Old clients ignore the capability and
  the new fields and never call `session.command`; old hosts ignore `include`,
  omit `label`/`detailFormat` and answer `session.command` as an unknown
  command, so clients MUST gate on `hostCommands` and MUST treat only
  `matched: false` as a fall-through to `session.prompt`. v1.5.2 adds no error
  code, event type or item kind. Host package and `hello.version` values stay
  `0.1.0`; the Android app version is `1.5.2` (versionCode 9), published as
  GitHub release `v1.5.2` with the signed `AgentLAN-v1.5.2.apk` and
  `AgentLAN-v1.5.2.apk.sha256`. The contract above is unchanged by
  publication. v1.6 adds the additive `agentTeams` capability key, the
  optional `TeamState` object (`sessions.open.team`, section 8.11), the
  non-alert `team` event (section 10.10), and the additive tool-result fields
  `attachments`, `outputTruncated` and `outputSize` (section 8.4). Old
  clients ignore the capability, fields and event type and never send any
  Team mutation (there is no new command); old hosts omit `team`, send no
  `team` events and omit the tool fields, so clients MUST gate them on the
  capability/fields and treat absent values as unsupported. v1.6 adds no
  error code, command or transcript item kind. Host package and
  `hello.version` values stay `0.1.0` until the release task updates them.
  v1.6.1 adds the additive `queue` and `steer` capability keys (appended
  after `agentTeams`; 27 keys total), the optional `session.prompt` request
  field `delivery` (`"queue"` / `"steer"`), and the optional `session.prompt`
  result fields `queued` and `delivery` (section 9.9), plus the `session.stop`
  requirement to discard pending follow-ups (section 9.10) and the queued-run
  exception (section 10.4). It adds no command, error code, event type or
  transcript item kind. Old clients ignore the capability keys and additive
  fields and never send `delivery`; old hosts omit them and keep rejecting a
  running prompt without `delivery` as `busy`. Clients MUST gate
  `delivery: "queue"`/`"steer"` on the advertised capabilities and treat
  absent values as unsupported.
