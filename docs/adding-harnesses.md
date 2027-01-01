# Adding a harness to AgentLAN

This guide explains how to make a new AI coding harness work with AgentLAN v1
without changing the Android app's transport, authentication or UI structure.

Read it alongside:

- [`docs/host-protocol.md`](host-protocol.md): the normative v1 wire contract.
  If this guide and the protocol document disagree on the wire, the protocol
  document wins.
- [`hosts/shared/README.md`](../hosts/shared/README.md): the adapter API of the
  shared Node package that implements the protocol for every host.
- [`docs/product-brief.md`](product-brief.md): what the product promises to the
  user.

## 1. What a harness adapter is

AgentLAN separates two things:

- **The shared host toolkit** (`hosts/shared`) owns the wire: HTTP endpoints,
  the private-LAN peer guard, PIN login and session cookies, rate limits, mDNS
  discovery, the WebSocket codec, JSONL envelopes, capability gating,
  parameter validation, upload limits, subscriptions and alert routing.
- **A harness adapter** (`hosts/<harness>`) owns the harness: it tracks
  sessions, workspace roots, prompts and runs, translates harness output into
  normalized items and events, and routes approvals and questions to and from
  the harness process.

The Android app and the loopback desktop page only speak the AgentLAN protocol.
They identify the harness from `GET /agentlan/v1/info` and the WebSocket
`hello` message, and they decide what to show from **capability flags**, never
from the harness name.

```text
Android app ─┐
             ├─ HTTP + WebSocket (AgentLAN v1) ─ hosts/shared HostServer ─ adapter ─ harness
desktop page ┘                                         │
                                                    mDNS, PIN file, uploads
```

A new harness is therefore a new adapter package plus a new `harness`
identifier, for example `acme`. You do not change the app's transport or auth,
and you do not add commands or event types beyond the documented set: v1.6.1
has 18 commands (the additive, capability-gated `session.autocomplete` and
`session.command` joined the frozen base set), 8 error codes, 27 capability
keys and 10 event types (v1.6 adds the additive `agentTeams` capability and
the non-alert `team` event; v1.6.1 adds the `queue` and `steer` capabilities
and the optional `session.prompt` `delivery`/`queued` fields, with no new
command).

Adding a harness has two parts:

1. **The host adapter** described in this guide. It serves the AgentLAN
   protocol for the new harness.
2. **Client recognition of the harness id.** A v1 client shows a clear
   "not supported yet" message for a harness id it does not know, even though
   pairing and identification succeed. To let the Android app chat with your
   harness, add the new id to the client's supported-harness list (for v1 the
   app knows `dsh` and `pi`). This is a small client data change; the app's
   transport, auth, protocol client and chat rendering stay the same because
   UI behavior is capability-driven.

Do not edit `docs/host-protocol.md` or `hosts/shared` for a new harness. If you
believe the protocol itself is wrong, report it; breaking wire changes require
protocol version `2`.

## 2. The protocol at a glance

The full contract is in [`docs/host-protocol.md`](host-protocol.md). This is the
minimum an adapter author must know.

### 2.1 Endpoints and discovery

| Endpoint | Auth | Purpose |
| --- | --- | --- |
| `GET /agentlan/v1/info` | none | Protocol version, harness id, display name, version, capabilities, auth details, endpoint paths and upload limits. Used to identify a host before pairing. |
| `POST /agentlan/v1/login` | none | Exchange the six-digit PIN for a session cookie. |
| `POST /agentlan/v1/logout` | cookie | Revoke the session and clear the cookie. |
| `POST /agentlan/v1/upload` | cookie | Multipart upload of images and files for a session. |
| `GET /agentlan/v1/ws` | cookie | WebSocket upgrade; JSON Lines commands, results and events. |

All HTTP responses are JSON (`application/json; charset=utf-8`,
`Cache-Control: no-store`). Errors have the shape
`{ "type": "error", "code": "...", "message": "...", "data"?: ... }`.

Discovery uses mDNS service `_agentlan._tcp.local` with TXT records
`version=1`, `harness=<id>` and `name=<display name>`. Discovery only yields a
host and port; clients fetch `/info` to confirm the harness and display name.
Pairing QR codes use the `agentlan://pair?...` URI from the protocol document
(section 3).

Most of this is automatic when you use `createHostServer`:

```js
const host = createHostServer({
  harness: 'acme',
  name: 'Desk Acme',
  port: 3091,                 // your chosen default port
  pinFile: defaultPinPath('acme'),
  capabilities: { /* section 3 */ },
  adapter: { /* section 6 */ },
});
await host.start();
```

`start()` creates the PIN file if it does not exist (mode `0600` in a `0700`
directory), listens on the port, starts the mDNS advertiser and the WebSocket
heartbeat. `stop()` sends the mDNS goodbye, closes WebSockets with code `1001`
and closes the listener.

### 2.2 Authentication and peers

- **PIN file:** `~/.config/agentlan/<harness>/pin`, six ASCII digits, leading
  zeros significant, mode `0600` inside a `0700` directory. It is created on
  first start. Read it with `host.auth.getPin()` *after* `start()` when you
  need to print it on the console or a loopback pairing page.
- **Session cookie:** login returns
  `agentlan_session=<token>; Path=/; HttpOnly; SameSite=Strict; Max-Age=<seconds>`.
  Tokens are 32 random bytes (base64url), live in host memory, have a sliding
  expiry (default 30 days) and disappear when the host restarts. Clients
  re-login with their stored PIN on `401`.
- **Rate limits:** 5 failed logins from one IP in 60 seconds lock that IP for
  30 seconds; general HTTP requests and WebSocket upgrades are limited to 300
  per IP per 60 seconds (all configurable through server options).
- **Private-LAN peer guard:** only RFC 1918 IPv4, IPv4 link-local, IPv6 ULA,
  IPv6 link-local and (by default) loopback peers are accepted. Public
  addresses, carrier-grade NAT (`100.64.0.0/10`) and unparseable addresses are
  rejected before routing. The guard applies to every HTTP request and every
  WebSocket upgrade.
- **Loopback pages:** extra pages served through `handleHttp` (a pairing page,
  a desktop page) must enforce their own access policy. Check
  `isLoopback(ctx.remoteAddress)` and refuse other peers, especially before
  showing the PIN.

### 2.3 WebSocket envelopes

Client to host, one JSON object per line:

```json
{ "type": "command", "id": "c17", "command": "sessions.list", "params": { "filter": "active" } }
```

Host to client:

```json
{ "type": "result", "id": "c17", "data": { "sessions": [] } }
{ "type": "error", "id": "c18", "code": "busy", "message": "The chat is already working." }
{ "type": "error", "code": "bad-request", "message": "Malformed JSON.", "scope": "connection" }
```

- The host sends exactly one compact JSON object per text frame.
- A client frame may contain several command lines; commands run sequentially
  per connection in arrival order. Different connections run concurrently.
- `hello` is the first message on every connection, sent by the shared server
  before any result, error or event.
- An error with no `id` and `scope: "connection"` reports a malformed frame; the
  connection stays open. An error with an `id` answers that command.
- Event messages have no `id` and their `type` is one of `session`,
  `transcript`, `assistant`, `thinking`, `tool`, `run`, `delivery`,
  `interaction`, `catalog`, or an unsolicited `error` with a `scope`.
- Events may arrive before the result of the command that caused them. Clients
  must tolerate this. The shared server keeps the documented ordering (run
  started before item events, terminal run after final item events).

The shared server implements all of this. As an adapter author you mostly
return the documented `data` objects and call `host.publish()`.

### 2.4 Commands at a glance

| Command | Adapter method | Required capability | Result `data` |
| --- | --- | --- | --- |
| `sessions.list` | `sessionsList` | none | `{ sessions, nextCursor? }` |
| `sessions.search` | `sessionsSearch` | `search` | `{ results }` |
| `sessions.create` | `sessionsCreate` | `create` | `{ session }` |
| `sessions.open` | `sessionsOpen` | none | `{ session, transcript, pendingInteractions, activeRun, team? }` |
| `sessions.rename` | `sessionsRename` | `rename` | `{ session }` |
| `sessions.delete` | `sessionsDelete` | `delete` | `{ sessionId, deleted }` |
| `sessions.archive` | `sessionsArchive` | `archive` | `{ session }` |
| `sessions.pin` | `sessionsPin` | `pin` | `{ session }` |
| `session.prompt` | `sessionPrompt` | none (plus `editMessage` for `editOf`, `retryMessage` for `retryOf`; `queue`/`steer` for `delivery`) | `{ sessionId, runId, userItemId, queued?, delivery? }` |
| `session.stop` | `sessionStop` | `stop` | `{ sessionId, stopped, runId? }` |
| `session.setModel` | `sessionSetModel` | `modelPicker` | `{ session }` |
| `session.setThinking` | `sessionSetThinking` | `thinkingPicker` | `{ session }` |
| `session.autocomplete` | `sessionAutocomplete` | `autocomplete` | `{ sessionId, trigger, candidates }` |
| `workspace.list` | `workspaceList` | none | `{ workspaces }` |
| `workspace.browse` | `workspaceBrowse` | `browse` | `{ path, parent, entries, truncated? }` |
| `interactions.answer` | `interactionsAnswer` | `interactions` | `{ sessionId, interactionId, status, answer }` |
| `alerts.watch` | built in (`alertsSnapshot` hook) | `alerts` | `{ watching, pending, activeRuns }` |
| `session.command` | `sessionCommand` | `hostCommands` | `{ sessionId, matched, command? }` |

The server validates parameters before your handler runs. Handler parameters
are already normalized, for example `params.filter` defaults to `active` and
`params.enabled` defaults to `true`. Unknown extra parameters are ignored.

`session.autocomplete` (v1.5.1) is optional: advertise
`capabilities.autocomplete: true` only when your harness has prompt-capable `/`
candidates and implement `sessionAutocomplete(params, ctx)` returning
`{ sessionId, trigger: '/', candidates: [{ kind, name, label?, description?, insertText }] }`
for the session scope, with `insertText` the complete replacement text
including the leading `/` and trailing space and `label` the optional visible
row title. Without `include`, list only candidates a sent prompt can expand or
execute (DSH user-invocable skills; Pi prompt templates, extension commands and
skills). Adapters without candidates advertise `autocomplete: false` and omit
the handler. Contract:
[`docs/host-protocol.md`](host-protocol.md) sections 8.10 and 9.13.

`session.command` and host-command autocomplete (v1.5.2) are optional:
advertise `capabilities.hostCommands: true` only when your harness can
enumerate its non-skill composer commands and run one complete slash-command
line itself, then implement `sessionCommand(params, ctx)` returning
`{ sessionId, matched, command? }`. With `include: ["commands"]` the
`sessionAutocomplete` handler prepends its host-command group (DSH web order
and labels; Pi's `compact` built-in) before the v1.5.1 catalog and ranks the
groups independently. `matched: false` must have no side effects and no
consumed uploads so the client falls through to `session.prompt`; matched
success/error results carry `{ name, kind, text? }`. Hosts without such
commands advertise `hostCommands: false` (old hosts omit the key) and clients
then never send `include` or `session.command`. `normalizeInteraction` passes
the additive `detailFormat` field through; hosts that present a Markdown
`detail` (DSH's plan review) set `detailFormat: "markdown"`, and the
whole-plan client rule relies on the complete parsed `tool.input` rule
(protocol sections 8.4 and 8.6). Contract:
[`docs/host-protocol.md`](host-protocol.md) sections 8.4, 8.6, 8.10, 9.13 and
9.18.

After the handler returns, the server also checks the result shape. A handler
that returns an object of the wrong shape, or throws a non-`HostError`, becomes
`bad-request` with message `Internal host error.` and a server-side log line.
Return the documented shape and nothing leaks to the client.

Handler context (`ctx`) carries:

```text
connectionId    the shared server's connection id (for logs)
remoteAddress   normalized remote IP address of the peer
sessionId       params.sessionId when the command has one, otherwise undefined
server          the HostServer instance (never serialize it into a response or log)
```

Handlers may be synchronous or return a promise, and run with `this` bound to
the adapter object.

## 3. Capability flags: declare what the harness supports

Every optional behavior is gated by a boolean capability. The client gates UI
on flags and never on the harness name. The shared server gates commands on
flags before validating parameters, so a disabled feature always fails with
`not-supported` and the message `Not supported yet: <label>.` even if the
request is also malformed.

Capabilities are normalised to the complete set below. Missing keys become
`false`; unknown keys are ignored. `/info` and `hello` always contain all 27
keys.

| Capability | Meaning | Implement when | v1 harnesses |
| --- | --- | --- | --- |
| `rename` | `sessions.rename` works | You implement `sessionsRename` | DSH, Pi: `true` |
| `delete` | `sessions.delete` works | You implement `sessionsDelete` | Pi: `true`; DSH helper with DSH 0.4.0-rc.2: `false` (DSH exposes archiving, not permanent deletion) |
| `pin` | `sessions.pin` works | You implement `sessionsPin` | DSH: `true`, Pi: `false` |
| `archive` | `sessions.archive` works | You implement `sessionsArchive` | DSH: `true`, Pi: `false` |
| `search` | `sessions.search` searches titles and message text | You implement `sessionsSearch` | DSH, Pi: `true` |
| `create` | `sessions.create` works | You implement `sessionsCreate` | DSH, Pi: `true` |
| `browse` | `workspace.browse` works | You implement `workspaceBrowse` | DSH, Pi: `true` |
| `modelPicker` | `session.setModel` works and `hello.models` is non-empty | You implement `sessionSetModel` and a catalog | DSH, Pi: `true` |
| `thinkingPicker` | `session.setThinking` works and `hello.thinking` is non-empty | You implement `sessionSetThinking` and a model-driven catalog from the harness runtime | DSH, Pi: `true` |
| `images` | Image uploads and image prompt attachments | `saveUpload` handles images (and the harness accepts image input) | DSH, Pi: `true` |
| `files` | General file uploads | `saveUpload` handles files | DSH, Pi: `true` |
| `editMessage` | `session.prompt` with `editOf` | Your harness can replace an earlier user message | DSH helper v1: `false`, Pi: `false` |
| `retryMessage` | `session.prompt` with `retryOf` | Your harness can regenerate an assistant response | DSH helper v1: `false`, Pi: `false` |
| `stop` | `session.stop` works | You implement `sessionStop` | DSH, Pi: `true` |
| `interactions` | `interactions.answer` and interaction events | You implement `interactionsAnswer` and publish interactions | DSH, Pi: `true` |
| `alerts` | `alerts.watch` works | Your `alertsSnapshot` hook and `getSessionSummary` are ready | DSH, Pi: `true` |
| `deliveryTicks` | `delivery` events with `sent` / `read` phases | Your harness can report prefill/generation boundaries, or approximate them (cloud) | Pi: `true` (local exact), DSH: `true` (cloud approximation) |
| `liveFollow` | Opened sessions receive live events | You publish live events for opened sessions | DSH, Pi: `true` |
| `sandboxPolicy` | Host reports its current read-only sandbox/permission policy (`hello.sandbox`, `catalog.sandbox`, `SessionSummary.sandbox`) | You can read your harness's current execution/file/approval policy and map it to `SandboxPolicy` (section 4); never invent a policy | DSH: `true`; Pi: `false` (no sandbox/permission layer) |
| `agentUpdates` | Host emits normalized subagent and Agent Teams updates as collapsed `notice` transcript items with an `agentUpdate` payload (host-protocol section 8.9) | You can read your harness's durable main-session records for subagent settlements, agent/team messages or team creation cards and normalize them with `normalizeTranscriptItem` | DSH: `true`; Pi: `false` (no subagent/agent-team runtime) |
| `fileDownload` | `GET /agentlan/v1/download` streams any regular readable host file to an authenticated LAN client | Built into `HostServer`; advertise `true` when the host should offer local-file downloads | DSH, Pi: `true` (shared server) |
| `questionCustomAnswers` | Option-based question interactions may carry `allowCustom`/`multiSelect`/`allowEmpty` and accept `custom` typed answers plus `selected` option ids (host-protocol section 8.6) | Advertise `true` only if your harness accepts DSH web-style custom option answers, multi-select labels and skip; emit the additive fields on `choice` interactions/questions and map answers to your harness | DSH: `true`; Pi: `false` (no ask-questions batch/custom option row) |
| `hostCommands` | The composer offers non-skill host commands (`session.autocomplete` with `include: ["commands"]` and `session.command`); v1.5.2 additive | You can enumerate the session's command catalog without activating a cold agent/session and execute one complete slash-command line; implement `sessionCommand` and prepend host candidates when `include` contains `"commands"` | DSH: `true` when its `commands` service and agent-resolution path are mounted (DSH web order, `/export` excluded); Pi: `true` (`/compact` built-in only) |
| `agentTeams` | Host serves built-in Agent Teams state through optional `sessions.open.team` (`TeamState`) and non-alert full-replacement `team` events; v1.6 additive | You can read root-session team state (mode, shared task board and roster) and publish it read-only; include `team` in `sessionsOpen` for root Sessions with state and call `host.publish(sessionId, { type: "team", team })` when the wire state changes; never for child/subagent Sessions | DSH: `true` when DSH 0.4's `agentTeams` service and Session query are mounted; Pi: `false` (no agent-team runtime) |
| `queue` | `session.prompt` with `delivery: "queue"` is accepted while a run is active and runs after the current reply/turn; v1.6.1 additive | Your harness can accept prompt input into a next-turn/pending queue for the active run; keep the active run, return `queued: true` with the active `runId` and the future `userItemId`, and publish that user item later | DSH 0.4 and Pi: `true` (DSH `mode: "queue"`; Pi `streamingBehavior: "followUp"`); old hosts omit/false |
| `steer` | `session.prompt` with `delivery: "steer"` is accepted while a run is active and delivered into the running turn before the next model call; v1.6.1 additive | Your harness can inject prompt input into the active turn between steps; keep the active run and the same `queued`/future-`userItemId` contract (or handle it immediately with `queued: false` when the harness reports that) | DSH 0.4 and Pi: `true` (DSH `mode: "steer"`; Pi `streamingBehavior: "steer"`); old hosts omit/false |

The "v1 harnesses" column describes the shipped adapters. For any connection,
the actions a client offers are exactly those its host advertises through
capabilities. In v1, the DSH helper with DSH 0.4.0-rc.2 does not advertise
`delete` (its DSH host services expose archiving rather than permanent
deletion), while Pi advertises `delete`; future harnesses or future DSH
versions get Delete when their host advertises it.

Rules:

1. **Advertise only what works.** A capability set to `true` tells the client to
   show the feature and send the command. If the handler is missing or throws
   `not-supported`, the feature is broken for the user.
2. **Do not branch on harness names.** Apart from recognising the harness id
   as supported (see section 1), a client's behavior and UI must be driven by
   capability flags, never by `harness === "dsh"`-style checks. If you need a
   behavior the flags do not cover, propose a new capability for the next
   protocol version; do not overload an existing flag.
3. **Gating order is fixed.** Capability gate first, then parameter
   validation, then the handler. `session.prompt` is always available; its
   `editOf` and `retryOf` parameters are gated by `editMessage` and
   `retryMessage`.
4. **Commands with no capability** (`sessions.list`, `sessions.open`,
   `session.prompt`, `workspace.list`) are available whenever their handler
   exists. If the handler is missing, the server returns `not-supported` with
   `Not supported yet: <command>.`
5. **`alerts.watch` is built in.** The server handles subscription flags and
   the snapshot call; you provide `alertsSnapshot` and `getSessionSummary`.
6. **Sessions list filtering:** even with `pin` / `archive` false, the client
   can still send `sessions.list` with any documented filter. Filtering is
   validated and passed to your handler. Return an empty list for filters your
   harness cannot satisfy, or ignore unsupported filters consistently.

### 3.1 `Not supported yet` behavior

The message prefix is fixed: `Not supported yet: <label>.` Labels come from the
shared capability table:

| Capability | Label in the error message |
| --- | --- |
| `rename` | `renaming chats` |
| `delete` | `deleting chats` |
| `pin` | `pinning chats` |
| `archive` | `archiving chats` |
| `search` | `searching chats` |
| `create` | `creating chats` |
| `browse` | `browsing computer folders` |
| `modelPicker` | `model selection` |
| `thinkingPicker` | `thinking selection` |
| `images` | `image attachments` |
| `files` | `file attachments` |
| `editMessage` | `editing messages` |
| `retryMessage` | `retrying messages` |
| `stop` | `stopping a run` |
| `interactions` | `approvals and questions` |
| `alerts` | `alert subscriptions` |
| `deliveryTicks` | `delivery ticks` |
| `liveFollow` | `live session following` |
| `sandboxPolicy` | `sandbox policy` |
| `agentUpdates` | `agent updates` |
| `fileDownload` | `downloading host files` |
| `questionCustomAnswers` | `custom question answers` |
| `autocomplete` | `skill and tool autocomplete` |
| `hostCommands` | `host commands` |

Examples:

- `sessions.pin` when `pin: false` → `403` / `not-supported` /
  `Not supported yet: pinning chats.`
- `session.prompt` with `editOf` when `editMessage: false` →
  `Not supported yet: editing messages.`
- Uploading a PDF when `files: false` → `403` / `not-supported` /
  `Not supported yet: file attachments.`
- A host without a `saveUpload` hook receiving any upload →
  `403` / `not-supported` / `Not supported yet: uploads.`
- Missing handler for a command with a capability → that capability's label;
  a command with no capability → `Not supported yet: <command>.`

Client behavior for unknown harnesses: `/info` and `hello` still work for any
harness id so the client can identify the host. A v1 client that does not know
the harness shows a clear **"not supported yet"** message and does not attempt
to chat. `hosts/shared` exports `KNOWN_HARNESSES` (`['dsh', 'pi']` in v1) and
`parsePairingUri()` returns `knownHarness`; clients use their own supported
list for this decision. To chat with the new harness, add its id to that list
and keep every feature decision capability-driven. Unknown command names are a
different case: they return `bad-request` with `Unknown command: <name>`, not
`not-supported`.

An adapter must not return `not-supported` for a capability it advertised as
`true`. If you cannot implement a command, set its flag to `false` and let the
server gate it. Adapters may still throw `HostError('not-supported', ...)` for
harness-side restrictions that do not have a capability flag (for example an
upload of a kind the harness cannot accept for this session), but the message
should still explain the limitation.

## 4. Normalized data objects

Use the normalizers from `hosts/shared/src/models.js` (re-exported by
`hosts/shared/src/index.js`) for data you return or publish. They fill
documented defaults and throw `TypeError` for malformed adapter data. A
`TypeError` inside a handler becomes `Internal host error.` for the client.

| Object | Normalizer | Required fields | Defaults and notes |
| --- | --- | --- | --- |
| `SessionSummary` | `normalizeSessionSummary` | `id`, `createdAt` | `title` defaults to `Untitled` if it is not a string (an empty string is kept), `workspaceId`/`workspaceName` become `null` when absent, `updatedAt` defaults to `createdAt`, booleans default `false`, `pendingInteractions` defaults `0`. Optional: `preview`, `model`, `thinking`, `sandbox` (v1.3 effective `SandboxPolicy`). |
| `SandboxPolicy` | `normalizeSandboxPolicy` | `mode` | Optional `modeLabel`, `workspaceRoot`, `approval`, `approvalLabel`, `preset`, `presetLabel`, and host-level `presets` (`[{ id, label, description? }]`, never per session); `editable` defaults `false` and no v1.3 host sets it `true`. Sent as `hello.sandbox`/`catalog.sandbox` (host default for new sessions) and `SessionSummary.sandbox` (session effective) only when `sandboxPolicy: true`; `/info` never carries it. |
| `TranscriptItem` | `normalizeTranscriptItem` | `id`, `role`, `kind`, `createdAt` | `role`: `user`/`assistant`/`system`; `kind`: `message`/`thinking`/`tool`/`notice`/`error`; `text` defaults to `""`; optional `status` (`streaming`/`complete`/`failed`/`stopped`), `runId`, `model`, `attachments`, `tool`, `delivery`, `turn` (`{ startedAt, endedAt?, status }` on user items), `editOf`, `retryOf`, `meta`, and (v1.3) `agentUpdate` (the structured payload on a `notice` row). v1.6 adds optional `tool.attachments` (`{ id, name, mime, size, kind }` metadata only), `tool.outputTruncated` and `tool.outputSize`; cap displayed output at 262144 characters with the protocol marker and use `error.reason` when a failed result has no text. |
| `TeamState` | `normalizeTeamState` (plus `normalizeTeamTask`/`normalizeTeamMember`) | `enabled` (boolean), `tasks` (array) | Optional `members`, `failure`, `teamId`, `updatedAt`; task `id`/`subject`/`status` required, `blockedBy`/`writeScopes`/`warnings` default `[]`, `revision` optional integer, `owner`/`ownerId`/`description`/`ready` optional; member `name` required, `id`/`role`/`status` optional. Sent as `sessions.open.team` (root Sessions only) and `team` events; read-only in v1.6. |
| `Workspace` | `workspaceFromPath` / `normalizeWorkspace` | `path` (or `id`) | `id` equals the absolute folder path, `name` is the folder name, `known` marks a host-curated recent workspace, `exists` optional. |
| `Attachment` | `normalizeAttachment` | `id`, `name`, `size` | `mime` defaults to `application/octet-stream`, `kind` is `image` or `file`. Optional `sha256`, `workspacePath`. |
| `Interaction` | `normalizeInteraction` | `id`, `kind`, `createdAt` | `status` defaults to `pending`; `confirm` gets `yes`/`no` options when omitted; `choice` needs at least two options; `questions` needs at least one question; `resolution` is present once settled. |
| Transcript snapshot | `normalizeTranscriptItem` per item | `items` array | `transcript: { items }` is the full replacement history. |

`hello` catalogs use `normalizeModelOption` and `normalizeThinkingOption`.
Each model needs `id` and `label`; optional `provider`, `supportsVision`,
`supportsThinking`, and (v1.1 addition) a per-model `thinking` array of
`{ id, label }` levels valid for that model in display order and an optional
`defaultThinking` that must be one of that model's ids. An explicit
`thinking: []` means the model has no levels; an omitted `thinking` keeps the
legacy top-level `hello.thinking` fallback. The top-level `thinking` and
`defaultThinking` keys and the existing command shapes are unchanged.
Thinking levels are model-driven (v1.2): derive each model's list from the
harness's own runtime picker source, preserve arbitrary level ids, labels and
order verbatim, and never hardcode level sets by model id or provider name. A
new adapter must validate `session.setThinking` against the session's current
model (`bad-request` for an invalid pair) and normalize `session.setModel` /
`sessions.create` in the order keep the current level if valid, else the new
model's `defaultThinking` if valid, else its first level, else no thinking;
the returned session summary must already carry the normalized pair. Each
thinking level needs `id` and `label`.
`normalizeCatalogUpdate` applies the same model/thinking normalizers to live
catalog updates and keeps omitted fields from the previous catalog. It also
applies `normalizeSandboxPolicy` to an optional `catalog.sandbox` (v1.3):
omit it to keep the previous host policy, pass `null` to clear it, and a
`catalog` update that turns `sandboxPolicy` off clears the policy. Pass the
host policy to `createHostServer({ sandbox })` so `hello` carries it, and keep
every `SessionSummary` you return (plus `getSessionSummary` for alert copies
and `session` events) current with the session's effective `sandbox`. Publish
a permission change that happens outside a command response with
`host.broadcastSession(sessionId, 'updated', summary)`. A host without an
analogous policy advertises `sandboxPolicy: false` and sends no `sandbox`
fields; the client then shows the feature as unsupported.
Agent updates (v1.3) use the same additive pattern: when your harness records
subagent settlements, agent/team messages or team creation cards in the main
session log, advertise `agentUpdates: true` and append a `notice` transcript
item (`role: "system"`, stable `id`, `text` = full expandable detail, optional
`runId`) carrying the `agentUpdate` payload (`family`, `type`, `title` plus
optional `label`, `summary`, `status`/`statusLabel`, `actor`, `team`, `task`,
`members`, `tasks`, `turn`, `groupId`, `order`, `startedAt`). `normalizeAgentUpdate`
validates that payload. Publish a full `transcript` snapshot when such a row is
appended, and return the same rows from `sessions.open` history; do not add a
new item `kind` or event type, and never invent rows or statuses you cannot
read from the harness. A host without an analogous runtime advertises
`agentUpdates: false` and sends no `agentUpdate` payloads. The normative shape,
DSH mapping and grouping/order rules are in host-protocol section 8.9.

When in doubt, look at the tables and examples in
[`docs/host-protocol.md`](host-protocol.md) sections 7 and 8. The normalizers
are tested in `hosts/shared/test/models.test.js`; the per-model thinking
contract and client resolution algorithm are in
[`v1.1-interaction-spec.md`](v1.1-interaction-spec.md) section 6.

## 5. Events: publish normalized progress

Events are how live sessions work. Call `host.publish(sessionId, event)` from
adapter code whenever the harness reports progress. The server validates the
event type and basic shape, then routes it:

- Connections that called `sessions.open` for the session receive **every**
  event for that session, exactly as published.
- Connections that enabled `alerts.watch` receive **alert events only**
  (`interaction` requested/resolved, terminal `run` events and unsolicited
  errors), with a `session` summary attached using `getSessionSummary`.
- A connection that both opened the session and watches alerts receives the
  event once, as the opened-session copy (without the extra summary).
- Non-alert events (`assistant`, `thinking`, `tool`, `transcript`, `delivery`
  and non-terminal `run`; plus the v1.6 `team` event) never go to alert-only
  connections.
- `session` events are generated by the server after successful
  `sessions.rename`, `sessions.archive`, `sessions.pin` and `sessions.delete`
  commands. Do not publish `session` yourself; `host.publish` rejects it.

### 5.1 Publishable events

| Type | Required shape | When to publish |
| --- | --- | --- |
| `transcript` | `{ type, items: TranscriptItem[] }` | Full replacement snapshot when history changes outside incremental item events (session resumed, external edit, rewind), and when a subagent or agent-team update row is appended with `agentUpdates: true` (v1.3). |
| `assistant` | `{ type, itemId, runId?, item, delta, done }` | Streaming assistant prose. `item` is the complete current snapshot; `item.text` is the accumulated text; `delta` is the newly appended chunk; `done: true` on the final event with a terminal `status`. |
| `thinking` | same as `assistant` | Streaming thinking content. |
| `tool` | same as `assistant`, with `item.kind: "tool"` and `item.tool` | Tool call progress. Stream output in `item.text`/`delta`; set `item.tool.status` to `running`, `completed` or `error`. |
| `run` | `{ type, runId, status, startedAt? | endedAt? | error? }` | `started` when a prompt is accepted; `finished`, `stopped` or `error` when the run ends. `error` carries `{ code, message, data? }` with a frozen code. |
| `delivery` | `{ type, itemId, runId?, phase, at, error? }` | Only if `deliveryTicks: true` (Pi and DSH in v1.2). `phase`: `sent`, `read` or `failed`. |
| `interaction` | `{ type, action: "requested" | "resolved", interaction }` | When the harness asks an approval/question, and when the interaction settles (answer, expiry or cancellation). |
| `team` | `{ type, team: TeamState }` (v1.6) | Full replacement of a root Session's Team state when it changes; routed only to connections that opened the Session and never to alert-only connections. |

Unsolicited errors use `host.publishError({ code, message, sessionId?, data? })`.
With a `sessionId` the payload is delivered to connections that opened the
session and to alert subscribers (with the session summary attached to the
alert copy); without one it is delivered only to alert subscribers with
`scope: "alerts"`.

### 5.1.1 Catalog refresh (v1.2, additive)

Do not publish `catalog` through `host.publish()`; it is connection-wide and
server managed. Replace the model/thinking catalog or capabilities with
`host.applyCatalog({ models, thinking, defaultModel?, defaultThinking?,
capabilities? })` (or implement the optional `refreshCatalog({ context })`
hook, which the server awaits before `hello` and `/info`). `applyCatalog`
normalizes the full replacement, updates `/info` and future `hello` messages,
and broadcasts the additive `catalog` event to every connection that already
received `hello` when anything changed. Omitted `models`, `thinking` and
`capabilities` keep the previous value; a present default of `null`,
`undefined` or `""` clears it. A catalog refresh that changes a model's valid
levels should be followed by `host.broadcastSession(sessionId, 'updated',
summary)` for sessions whose valid model/thinking pair changed. When the
harness reports a selected-model change outside a command response, publish
the session update the same way. Clients must handle `catalog` as a full
replacement and re-resolve the current model's levels within the new list.

### 5.2 Event ordering rules

Per session, preserve this order on the wire:

- `run` `started` precedes item events for that run.
- Text for one item grows monotonically; `delta` is the new text only.
- `delivery` `sent` precedes `delivery` `read`, and `read` precedes the first
  output item event (`assistant`, `thinking` or `tool`) for that run.
- The terminal `run` event follows the final `done` item events.
- `interaction` `requested` precedes `interaction` `resolved`.
- `session` `deleted` follows the last event for that session.

A run starts when a normal `session.prompt` is accepted and ends with a
terminal event after all item events for the run are done. `runId` matches the
value returned by `session.prompt`. Exception (v1.6.1): a prompt accepted with
`queued: true` starts no run at acceptance; publish `run` events as the
harness executes the queued/steered work (a new harness turn may start a new
run; a steered message inside the current run does not). For `session.stop`,
mark the active assistant item `stopped`, publish a terminal `run` event with
status `stopped`, and discard pending follow-ups (host queue and harness
queue); stop is idempotent and must not return `busy`.

`session.prompt` without `delivery` is rejected with `busy` when a run is
active, preserving v1 behavior. With `delivery: "queue"` or `"steer"` and the
matching capability advertised, a running prompt is accepted into pending
input; return `queued: true` with the active `runId` and the future
`userItemId`, publish the user item with that id when the harness admits it,
and do not create an optimistic item or new run at acceptance. A host without
the capability advertises it false and the shared server rejects the delivery
with `not-supported`; old clients that omit `delivery` keep the `busy` path.

### 5.3 Delivery ticks

If your harness advertises `deliveryTicks: true`, publish `delivery` events for
the prompt's user item (`itemId` from `session.prompt`, `runId` matching the
run):

The initiating prompt's user item keeps its ticks. Follow-up items from
`delivery` may omit ticks when no separate engine request can be attributed;
never retarget the active run's ticks to a follow-up item. See the protocol
section 10.5.

- `sent` when the message reaches the LLM engine and prefill begins: for a
  local harness, after any prefill preparation such as model loading has
  finished; for a cloud harness that does not expose the prefill boundary, when
  the request is sent to the engine. Prompt acceptance, agent/turn start and
  step start are not the boundary when they can include preparation.
- `read` when prefill ends and the next stage begins: the first thinking, tool
  calling or answering output. A cloud harness that cannot observe prefill
  completion approximates it with the first thinking/tool/answering output.
- neither while a local model is still loading into memory; a long prefill
  shows only `sent`;
- `failed` with a short `error` when the run fails before `read`.

Common guarantees: per run and user item there is at most one `sent`, one
`read` and one `failed`; `sent` precedes `read`; `read` precedes the first
output item event; ticks never downgrade (no `failed` after `read`); a `read`
observed without a prior `sent` emits `sent` first; `at` values are
non-decreasing. A restored transcript includes `delivery` only when the host
can reconstruct it. If your harness cannot report these phases, advertise
`deliveryTicks: false` and emit no `delivery` events.

### 5.3.1 Turn timing for Work details headers (v1.2, additive)

Work details groups show a DSH-style live activity title while running and
`Completed in <duration>` when finished. Two host responsibilities:

- **Timing on user items.** Emit `turn: { startedAt, endedAt?, status }` on the
  user message item that starts a turn whenever your harness knows the real
  boundaries. DSH uses durable `turn/start` and `turn/end` event times; Pi uses
  the live run start/end and persisted user-to-final-assistant entry timestamps
  for reloaded history. Include the block in `sessions.open` transcripts and
  `transcript` snapshots so reconnect/history reproduces it. `status` is
  `running`, `finished`, `stopped` or `error`; omit `endedAt` while running.
  Omit `turn` when the harness cannot determine exact timing, and never
  fabricate a duration.
- **Exact live run events.** `run started` must carry the host `startedAt` and
  terminal run events must carry the host `endedAt` and terminal status. Live
  clients use these for the running elapsed/completed duration, with the user
  item's `turn.startedAt` preferred as the DSH turn start when present.
- **No host activity field.** The live activity title (`Analyzing the request`,
  `Running commands`, `Calling tools`, and similar) is derived client-side from
  the live `thinking`/`tool` item events (tool name/input/status and streaming
  text). Emit `tool.name`, `tool.input`, `tool.status` and item updates as they
  happen; do not add a separate activity string. The full display rule and
  mapping are in [`host-protocol.md`](host-protocol.md) section 8.7.

### 5.4 Alert snapshots and session summaries

Alert-only connections (the Android foreground service) need enough data to
show notifications and restore pending decisions after a reconnect:

- `getSessionSummary(sessionId)` must synchronously return a
  `SessionSummary` (or `null`) for the session. The server uses it to enrich
  alert copies and `session` events. It must not throw for unknown sessions.
- `alertsSnapshot(ctx)` returns `{ pending, activeRuns }`:
  - `pending`: `[{ session: SessionSummary, interaction: Interaction }]` for
    every unanswered interaction on the host;
  - `activeRuns`: `[{ session: SessionSummary, runId, startedAt }]` for every
    running session.
  The server filters malformed entries and returns the snapshot as the
  `alerts.watch` result. `getSessionSummary` is not used to build this
  snapshot; the adapter supplies the summaries itself.
- Pending interactions are also part of `sessions.open.pendingInteractions`,
  so reconnecting or opening a chat shows them again.
- `SessionSummary.pendingInteractions` should be the number of pending
  interactions for that session (0 when none).

## 6. Build the adapter step by step

The worked example below is a fictional harness called `echo`. It is small but
complete for sessions, workspaces, prompts, stop, uploads, alerts and a pairing
page. The full file is in section 7; this section explains each decision. The
interactions additions are in Step 7 below.

### Step 1: choose the harness identity

- **Harness id:** lowercase, matches `[a-z0-9][a-z0-9-]{0,31}`. Do not reuse
  `dsh` or `pi`. Remember that a v1 Android app will show "not supported yet"
  for a new id until the client knows it; `/info`, mDNS and `hello` still work
  so the harness can be identified.
- **Default port:** choose a free port for your harness. The v1 defaults are
  `3083` for DSH and `7691` for Pi; the example uses `3083` only because it is
  a standalone demo. Make the port configurable.
- **Display name and version:** shown in `/info`, `hello`, mDNS and pairing
  pages. Use a name that tells the user which computer and harness it is.
- **PIN file:** `defaultPinPath('<harness>')` gives
  `~/.config/agentlan/<harness>/pin`.

### Step 2: create the package skeleton

```text
hosts/<harness>/
  package.json          "type": "module", "engines": { "node": ">=22" }, no dependencies
  host.js               entry point: state, adapter handlers, host.start()
  test/
    host.test.js        node:test tests with a stub harness
  README.md             install/run/uninstall, config, limitations
```

DSH 0.4 host packages additionally declare the DSH runtime requirements in
`engines`: `node: "^24.22.3 || >=26.13.1"` and `dsh: ">=0.4.0-rc.2 <0.5.0"` (see
`hosts/dsh/package.json`). DSH evaluates `engines.dsh` in its plugin
compatibility preflight; a mismatch denies the plugin row at boot until an
exact-version exemption is recorded with `dsh plugin --profile <name>
allow-version`.

`hosts/shared` is imported by relative path from adapters in this repository:

```js
import {
  createHostServer,
  createLogger,
  createWorkspaceBrowser,
  defaultPinPath,
  HostError,
} from '../shared/src/index.js';
```

There are no third-party Node dependencies. Use only Node built-ins plus
`hosts/shared` unless you have a strong reason and update `THIRD_PARTY.md`.
Add a `"test": "node --test"` script so host tests run the same way as the
shared package.

### Step 3: model your harness state

Keep the session store, item store and run state in memory (or in harness
files/APIs) and write one synchronous `summarize(session)` function that
produces a `SessionSummary`. Every handler that returns a session uses it, and
so do `getSessionSummary` and `alertsSnapshot`. Keep the summary cheap: the
server calls it for alert enrichment.

```js
function summarize(session) {
  return {
    id: session.id,
    title: session.title,
    workspaceId: session.workspace,
    workspaceName: path.basename(session.workspace),
    createdAt: session.createdAt,
    updatedAt: session.updatedAt,
    running: session.running,
    pendingInteractions: 0, // use interactions.pendingCount(session.id) once Step 7 is wired in
    model: session.model,
    thinking: session.thinking,
  };
}
```

Session ids are opaque strings chosen by your adapter. Never reuse an id for a
different chat within the lifetime of a host process. Chat titles may be empty;
the normalizer keeps `""` and uses `Untitled` only when `title` is not a
string. That is fine because clients show their own placeholder for untitled
chats.

### Step 4: implement the session and workspace handlers

The core handlers the app needs on every host:

- `sessionsList`: apply `params.filter` (`all`, `active`, `archived`,
  `pinned`; default `active`), sort by `updatedAt` descending, apply
  `params.limit` and `params.cursor` if you paginate. Return
  `{ sessions, nextCursor? }`.
- `sessionsSearch`: case-insensitive search of titles and message text.
  Return at most one result per session, best match first:
  `{ results: [{ session, match: "title" | "content", snippet }] }`.
- `sessionsCreate`: call `browser.resolveWorkspace(params.workspaceId)`. This
  throws `workspace-invalid` or `not-found` for bad folders; do not duplicate
  the boundary check. There is no implicit default workspace in v1: the app
  always asks for a workspace first. Accept optional `title`, `model`,
  `thinking`. Return `{ session }`.
- `sessionsOpen`: return `{ session, transcript: { items }, pendingInteractions,
  activeRun }`. `items` is the complete normalized history the harness knows,
  including streaming items with their current text and status. The server
  subscribes the connection to live events only after this handler succeeds.
- `sessionsRename` / `sessionsDelete`: update/remove the session and return the
  documented shapes (only implement delete if the harness can really delete;
  archive may be the closest operation some harnesses provide). The server
  broadcasts `session` `updated`/`deleted` events itself after the handler
  returns; do not publish them yourself.
- `sessionsArchive` / `sessionsPin`: return `{ session }` with the new flags;
  only implement these and set the capability flags when the harness can
  really do it.
- `workspaceList`: return a short, stable list of existing known folders
  (`{ workspaces }`). Each entry is a `Workspace` object; `known: true` marks
  it as host-curated.
- `workspaceBrowse`: delegate to `browser.browse({ path: params.path })`. The
  shared browser enforces allowed roots, hidden-folder filtering, symlink
  resolution and the entry cap. Do not list files or write your own path
  checks.

The shared workspace browser is the security boundary for folder browsing and
workspace selection. Create one per host process with the roots the user
allows (normally their home directory plus configured project roots):

```js
const browser = createWorkspaceBrowser({ roots: [os.homedir()] });
const workspace = browser.resolveWorkspace(params.workspaceId); // validated absolute folder path
```

Errors from the browser are `HostError` instances with `workspace-invalid` or
`not-found`, exactly the codes the protocol expects.

### Step 5: prompts, runs and stop

`session.prompt` is the core of the live experience:

1. Look up the session; unknown sessions are `not-found`.
2. If a run is active, throw `HostError('busy', 'The chat is already working.')`.
3. Resolve `params.attachments` (`[{ uploadId }]`) against uploads stored for
   this session. Unknown, foreign or expired ids are `bad-request`. With no
   text and no attachments, validation already rejected the prompt; with
   `retryOf`, neither text nor attachments are allowed.
4. Create a user item and an assistant item, publish `run` `started` and the
   first item event, and return
   `{ sessionId, runId, userItemId }` (the validator requires string `runId`
   and `userItemId`).
5. When the harness reports text, publish `assistant` / `thinking` / `tool`
   events with the complete item snapshot and the new `delta`, ending with
   `done: true`. Then publish a terminal `run` event.

`session.stop` must be idempotent: return `{ sessionId, stopped: false }` when
nothing is running, otherwise stop the harness run, mark the assistant item
`stopped`, publish its final event and a terminal `run` with status `stopped`,
and return `{ sessionId, stopped: true, runId }`. Never return `busy`.

For `editMessage` / `retryMessage`, gate the flags on what the harness can
actually honor. When enabled, `params.editOf` and `params.retryOf` arrive
validated; `retryOf` has no text or attachments, and `editOf` requires new
content. Publish a `transcript` replacement snapshot if the edit changes
history outside incremental item events.

### Step 6: uploads

Uploads are authenticated multipart requests handled by the shared server. The
server checks the session cookie, parses multipart, enforces file count and
size limits, rejects disabled kinds using `images` / `files`, then calls your
`saveUpload` hook once per file. If you do not implement `saveUpload`, uploads
return `Not supported yet: uploads.`

```js
async saveUpload({ sessionId, kind, filename, mime, data, fields, ctx }) {
  const session = requireSession(sessionId);
  const stored = await writeUploadFile({
    data,
    directory: path.join(session.workspace, '.agentlan', 'uploads', session.id),
    filename,
    mime,
    workspaceRoot: session.workspace,
  });
  const attachment = normalizeAttachment({
    id: stored.id,
    name: stored.name,
    mime: stored.mime,
    size: stored.size,
    kind: stored.kind,
    sha256: stored.sha256,
    ...(kind === 'file' && stored.relativePath ? { workspacePath: stored.relativePath } : {}),
  });
  session.uploads.set(stored.id, { localPath: stored.localPath, attachment });
  return attachment;
}
```

Points to get right:

- `writeUploadFile` stores bytes as `<directory>/<uploadId>-<sanitized name>`
  with mode `0600`, creates the directory with mode `0700`, never overwrites an
  existing file and returns `localPath` plus, when `workspaceRoot` contains it,
  `relativePath`.
- The upload `id` is the reference used later in `session.prompt`
  (`attachments[].uploadId`). `name` is the original filename for display.
- `workspacePath` is the host-relative path inside the session workspace. Pi
  general files are stored in a host-managed folder in the chosen workspace
  and referenced by this path; DSH keeps uploads in its own store and hands
  them to DSH. Do not return `localPath` to clients.
- Keep `localPath` server-side so the harness can read the file when the
  prompt arrives. Store `kind`, `mime` and `workspacePath` with the upload if
  the harness needs them.
- `kind` is derived from the part MIME type: `image/*` is `image`, everything
  else is `file`. The capability check used that same derivation, so
  `saveUpload` only sees enabled kinds.
- `fields` contains the multipart form fields too (including `sessionId` and
  any adapter-specific fields). The protocol ignores unknown fields, so your
  adapter may use them.
- Hosts must not serve uploaded files back over HTTP in v1.
- Keep uploads inside allowed roots. Using the session workspace returned by
  `browser.resolveWorkspace()` is the simplest way; never join untrusted names
  into paths yourself (`writeUploadFile` sanitizes the filename and refuses
  directory escapes).

Upload flow in the client: create or open the session, `POST /upload` with
`sessionId` and the file, then call `session.prompt` with
`attachments: [{ uploadId: <returned id> }]`.

### Step 7: interactions (approvals and questions)

Interactions are how the harness asks the user something while a run is
blocked. Use `InteractionStore` from `hosts/shared/src/interactions.js`; it
enforces the shared lifecycle rules (first accepted answer wins, later answers
get `interaction-closed`, timeouts never overwrite an answer). Adapters still
route the answer to the harness and publish the resolved event themselves.

Kinds: `confirm` (default options `yes`/`no`), `choice` (two or more options),
`text` (free text, `allowEmpty` optional), `editor` (multi-line content) and
`questions` (a batch of `confirm`/`choice`/`text`/`editor` entries). Plan
review is a generic `questions` interaction, not a special kind.
With `questionCustomAnswers: true`, a `choice` (or nested choice question) may
also set `allowCustom: true` for a typed "Other" answer, `multiSelect: true`
for multiple selected option ids, and `allowEmpty: true` for the
`{ "selected": [] }` skip answer; answers then use `custom` and/or `selected`
in addition to the existing `optionId`/`text`. Single-select `custom` overrides
`optionId`, multi-select `custom` may accompany `selected`, and
`validateInteractionAnswer` rejects `custom` when `allowCustom` is not set.
See host-protocol section 8.6 and the DSH adapter's DSH web mapping.

Wire in five places:

1. **Create the store:** `const interactions = new InteractionStore();`
2. **When the harness asks:** add the interaction, publish
   `interaction` `requested`, and arrange expiry if the harness has a timeout:

```js
function requestApproval(sessionId, command) {
  const now = Date.now();
  const interaction = interactions.add(
    {
      id: nextId('i'),
      kind: 'confirm',
      title: 'Run command',
      prompt: `Allow the harness to run \`${command}\`?`,
      createdAt: now,
      expiresAt: now + 60_000,
    },
    { sessionId },
  );
  host.publish(sessionId, { type: 'interaction', action: 'requested', interaction });

  const timer = setTimeout(() => {
    const expired = interactions.resolve(interaction.id, { status: 'expired' });
    if (expired) host.publish(sessionId, { type: 'interaction', action: 'resolved', interaction: expired });
  }, 60_000);
  timer.unref?.();
  return interaction;
}
```

   `InteractionStore.add()` normalizes the interaction and requires `status` to
   be `pending` (the default when omitted) and no `resolution`. Every pending
   interaction must have a unique `id`; an existing id throws.

3. **In `interactionsAnswer`:** validate and settle with `answer()`, route the
   answer to the harness, then publish the resolved event:

```js
interactionsAnswer(params) {
  const resolved = interactions.answer({
    sessionId: params.sessionId,
    interactionId: params.interactionId,
    answer: params.answer,
    // answeredBy: optional device label if your host knows one
  });
  deliverAnswerToHarness(resolved); // hand resolved.resolution.answer to the harness
  host.publish(params.sessionId, { type: 'interaction', action: 'resolved', interaction: resolved });
  return {
    sessionId: params.sessionId,
    interactionId: resolved.id,
    status: resolved.status,
    answer: resolved.resolution.answer,
  };
}
```

   `answer()` throws `not-found` for an unknown session/interaction or a
   session mismatch, `bad-request` for an invalid answer (unknown option,
   missing required question, empty text when not allowed), and
   `interaction-closed` when the interaction is already settled. It validates
   with `validateInteractionAnswer`; do not accept answers without it.

4. **In `sessionsOpen` / `summarize`:** expose pending interactions with
   `interactions.pendingInteractions(session.id)` and count them with
   `pendingCount(session.id)` so a reconnect or a freshly opened chat shows
   the decision again.

5. **In `sessionsDelete` (and when a session is abandoned):** cancel pending
   interactions and publish their resolved events before the session is
   deleted. The server broadcasts `session` `deleted` after the handler
   returns, so these events are the last events for the session:

```js
for (const cancelled of interactions.cancelSession(params.sessionId)) {
  host.publish(params.sessionId, { type: 'interaction', action: 'resolved', interaction: cancelled });
}
```

Also add pending interactions to `alertsSnapshot`:

```js
alertsSnapshot() {
  const pending = [];
  for (const { sessionId, interaction } of interactions.listPending()) {
    const session = sessions.get(sessionId);
    if (session) pending.push({ session: summarize(session), interaction });
  }
  const activeRuns = [...sessions.values()]
    .filter((session) => session.run)
    .map((session) => ({
      session: summarize(session),
      runId: session.run.runId,
      startedAt: session.run.startedAt,
    }));
  return { pending, activeRuns };
}
```

Alert copies of interaction events carry a `session` summary so a notification
can show connection, chat title and event kind. If a connection has the
session open it receives the event once as the opened-session copy (without an
added summary). Test with two connections: one with `sessions.open`, one with
only `alerts.watch`.

Set `capabilities.interactions` to `true` only once all five places are wired.
`interactions.answer` is gated by that flag; an unknown or closed interaction
returns `not-found` / `interaction-closed`.

### Step 8: loopback pairing page (optional)

The DSH and Pi hosts offer a pairing page showing the address, PIN and
`agentlan://pair?...` URI (and QR fields where the host renders a QR). A host
serves extra pages through `handleHttp`, which is called for paths outside the
protocol endpoints after the peer guard and rate limit. These pages must
enforce their own access policy:

```js
async handleHttp(req, res, url, ctx) {
  if (req.method !== 'GET' || url.pathname !== '/') return false;
  if (!isLoopback(ctx.remoteAddress)) {
    res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('The pairing page is available on the host computer only.');
    return true;
  }
  const address = detectLanAddresses()[0] ?? '127.0.0.1';
  const uri = formatPairingUri({
    host: address,
    port: host.port,
    pin: host.auth.getPin(),
    harness: HARNESS,
    name: host.name,
  });
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(`<!doctype html><meta charset="utf-8"><title>AgentLAN</title>
<h1>AgentLAN pairing</h1>
<p>Address: ${address}:${host.port}</p>
<p>PIN: <code>${host.auth.getPin()}</code></p>
<p>Pairing URI: <code>${uri}</code></p>`);
  return true;
}
```

- Return `true` after writing the response; return `false` (or leave the
  response untouched) to fall through to the server's `404 not-found`.
- Never expose the PIN or pairing URI to non-loopback peers. The page is
  loopback-only even though LAN clients can use the protocol. Escape any
  untrusted text you interpolate into HTML (the display name is user
  configuration; this example does not interpolate it).
- `host.port` is the actual bound port after `start()`; use it instead of the
  configured port when port `0` is used.
- `formatPairingUri` accepts `host` (IPv4, IPv6 in brackets, or LAN hostname),
  `port` (1-65535), `pin` (six digits), `harness` and optional `name`. The URI
  carries the PIN; treat it as a secret.
- The pairing page is not part of the frozen wire contract, but it must be
  loopback-restricted and must not weaken the protocol's security.

### Step 9: start the host and show the PIN

```js
host = createHostServer({
  harness: 'acme',
  name: 'Desk Acme',
  version: '0.1.0',
  port: Number(process.env.ACME_PORT ?? 3091),
  pinFile: defaultPinPath('acme'),
  capabilities: { /* all 27 flags */ },
  models: [{ id: 'acme-small', label: 'Acme Small' }],
  thinking: [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }],
  defaultModel: 'acme-small',
  defaultThinking: 'low',
  // Omit `logger` to use the server's redacting logger, which knows the PIN.
  adapter,
});

await host.start();
console.log(`AgentLAN acme host on port ${host.port}`);
const pin = host.auth.getPin();
console.log(`PIN: ${pin.split('').join(' ')}  (from ${defaultPinPath('acme')})`);
```

- `models` and `thinking` are the picker catalogs; set `defaultModel` /
  `defaultThinking` when you have defaults. Only set `modelPicker` /
  `thinkingPicker` when `sessionSetModel` / `sessionSetThinking` work and the
  corresponding catalog is non-empty.
- Derive per-model `thinking` lists from your harness's runtime source (the
  same catalogue its own picker uses) and implement `refreshCatalog` when that
  source can change. Preserve arbitrary level ids, labels and order, support
  models with no levels (`thinking: []`), and use `host.applyCatalog` on
  changes so clients receive `catalog` updates.
- **Logging and redaction:** omit `logger` to let the server create its
  redacting logger with `secrets: () => host.auth.secrets()`, which knows the
  PIN. If you pass your own logger, build it with
  `createLogger({ name: 'agentlan:acme', secrets: () => host.auth.secrets() })`
  so the PIN value is redacted too. The logger also redacts common credential
  patterns (`agentlan_session=...`, `"pin":"..."`, `pin=123456`, `Cookie:`
  headers), but never rely on patterns alone: do not log the PIN, cookies,
  request bodies or uploaded file contents.
- mDNS advertising is on by default. `mdns: false` disables it (use it in
  tests). On a machine with no multicast network the advertiser logs a warning
  and the host still serves HTTP/WebSocket; discovery just will not work.
- Call `await host.stop()` on `SIGINT`/`SIGTERM` for a clean shutdown: it sends
  the mDNS goodbye, closes WebSockets with code `1001` and closes the listener.

### Step 10: test and check conformance

See section 8 for the test helpers, the repository conformance suite and the
checklist. At minimum:

- Unit-test each handler with a stub harness; do not call a real harness or
  load a language model in automated tests.
- Test capability gating: a disabled feature must return
  `Not supported yet: <label>.` before the handler runs.
- Test live events with two WebSocket clients: one with `sessions.open`, one
  with only `alerts.watch`. Opened clients get every event; alert-only clients
  get only interactions, terminal runs and errors, with a `session` summary.
- Test the interaction lifecycle: request, answer, late answer
  (`interaction-closed`), unknown interaction (`not-found`), invalid answer
  (`bad-request`), expiry/cancellation clearing pending state.
- Test reconnect resync: `sessions.open` returns transcript, pending
  interactions and active run; `alerts.watch` returns pending and active runs.
- Test uploads with a stub harness storage directory: size/count limits,
  disabled kinds, filename sanitization, workspace path and prompt references.
- Assert logs never contain the PIN, cookies or upload bytes.

## 7. Reference adapter

This is the complete `hosts/echo/host.js` used for the walk-through. It was
run live against `hosts/shared` with these checks: `/info`, login, WebSocket
`hello`, `workspace.list`, `workspace.browse`, `sessions.create`,
`sessions.open`, two sequential prompts (second rejected `busy`), streaming
assistant and terminal run events, `session.stop`, capability gating
(`Not supported yet: pinning chats.`), multipart upload plus a prompt with the
upload id, `sessions.search`, `alerts.watch`, the loopback pairing page, and
rename broadcast. Interactions are deliberately not in this file; add them as
described in Step 7 of section 6.

```js
/**
 * Minimal AgentLAN host adapter for a fictional "echo" harness.
 *
 * Start: node hosts/echo/host.js
 * Pairing page: http://127.0.0.1:3083/ (on the host computer only)
 */
import os from 'node:os';
import path from 'node:path';
import {
  createHostServer,
  createWorkspaceBrowser,
  defaultPinPath,
  detectLanAddresses,
  formatPairingUri,
  HostError,
  isLoopback,
  normalizeAttachment,
  writeUploadFile,
} from '../shared/src/index.js';

const HARNESS = 'echo';
const browser = createWorkspaceBrowser({ roots: [os.homedir()] });
const sessions = new Map();
let sequence = 0;
let host;

function nextId(prefix) {
  sequence += 1;
  return `${prefix}_${sequence.toString(36)}`;
}

function requireSession(sessionId) {
  const session = sessions.get(sessionId);
  if (!session) throw new HostError('not-found', 'Chat not found.');
  return session;
}

function summarize(session) {
  return {
    id: session.id,
    title: session.title,
    workspaceId: session.workspace,
    workspaceName: path.basename(session.workspace),
    createdAt: session.createdAt,
    updatedAt: session.updatedAt,
    running: session.running,
    pendingInteractions: 0,
    model: session.model,
    thinking: session.thinking,
  };
}

function activeRunOf(session) {
  return session.run ? { runId: session.run.runId, startedAt: session.run.startedAt } : null;
}

function finishRun(session) {
  const run = session.run;
  if (!run) return;
  clearTimeout(run.timer);
  const item = run.item;
  item.text = `Echo: ${run.prompt}`;
  item.status = 'complete';
  item.updatedAt = Date.now();
  session.run = null;
  session.running = false;
  session.updatedAt = item.updatedAt;
  host.publish(session.id, { type: 'assistant', itemId: item.id, runId: run.runId, item, delta: item.text, done: true });
  host.publish(session.id, { type: 'run', runId: run.runId, status: 'finished', endedAt: item.updatedAt });
}

const adapter = {
  sessionsList(params) {
    const list = [...sessions.values()].filter((session) => {
      if (params.filter === 'active') return !session.archived;
      if (params.filter === 'archived') return session.archived;
      if (params.filter === 'pinned') return session.pinned;
      return true;
    });
    list.sort((a, b) => b.updatedAt - a.updatedAt);
    return { sessions: list.map(summarize) };
  },

  sessionsSearch(params) {
    const needle = params.query.toLowerCase();
    const results = [];
    for (const session of sessions.values()) {
      const titleMatch = session.title.toLowerCase().includes(needle);
      const message = session.items.find((item) => item.text.toLowerCase().includes(needle));
      if (!titleMatch && !message) continue;
      results.push({
        session: summarize(session),
        match: titleMatch ? 'title' : 'content',
        snippet: titleMatch ? session.title : message.text.slice(0, 140),
      });
    }
    return { results: results.slice(0, params.limit ?? 50) };
  },

  sessionsCreate(params) {
    const workspace = browser.resolveWorkspace(params.workspaceId);
    const now = Date.now();
    const session = {
      id: nextId('s'),
      title: params.title ?? 'New chat',
      workspace,
      createdAt: now,
      updatedAt: now,
      archived: false,
      pinned: false,
      running: false,
      run: null,
      items: [],
      uploads: new Map(),
      model: params.model,
      thinking: params.thinking,
    };
    sessions.set(session.id, session);
    return { session: summarize(session) };
  },

  sessionsOpen(params) {
    const session = requireSession(params.sessionId);
    return {
      session: summarize(session),
      transcript: { items: session.items },
      pendingInteractions: [],
      activeRun: activeRunOf(session),
    };
  },

  sessionsRename(params) {
    const session = requireSession(params.sessionId);
    session.title = params.title;
    session.updatedAt = Date.now();
    return { session: summarize(session) };
  },

  sessionsDelete(params) {
    requireSession(params.sessionId);
    sessions.delete(params.sessionId);
    return { sessionId: params.sessionId, deleted: true };
  },

  sessionPrompt(params) {
    const session = requireSession(params.sessionId);
    if (session.running) throw new HostError('busy', 'The chat is already working.');

    const attachments = (params.attachments ?? []).map(({ uploadId }) => {
      const upload = session.uploads.get(uploadId);
      if (!upload) throw new HostError('bad-request', 'Unknown attachment.');
      return upload;
    });

    const now = Date.now();
    const runId = nextId('r');
    const userItemId = nextId('u');
    const promptText = params.text ?? '';
    const userItem = {
      id: userItemId,
      role: 'user',
      kind: 'message',
      text: promptText,
      createdAt: now,
      status: 'complete',
      ...(attachments.length > 0 ? { attachments: attachments.map((upload) => upload.attachment) } : {}),
    };
    const item = {
      id: nextId('m'),
      role: 'assistant',
      kind: 'message',
      text: '',
      createdAt: now,
      status: 'streaming',
      runId,
    };
    session.items.push(userItem, item);
    const run = { runId, prompt: promptText, item, startedAt: now, timer: null };
    session.run = run;
    session.running = true;
    session.updatedAt = now;

    host.publish(session.id, { type: 'run', runId, status: 'started', startedAt: now });
    host.publish(session.id, { type: 'assistant', itemId: item.id, runId, item, delta: '', done: false });
    run.timer = setTimeout(() => finishRun(session), 25);
    run.timer.unref?.();
    return { sessionId: session.id, runId, userItemId };
  },

  sessionStop(params) {
    const session = requireSession(params.sessionId);
    const run = session.run;
    if (!run) return { sessionId: session.id, stopped: false };
    clearTimeout(run.timer);
    const item = run.item;
    item.status = 'stopped';
    item.updatedAt = Date.now();
    session.run = null;
    session.running = false;
    session.updatedAt = item.updatedAt;
    host.publish(session.id, { type: 'assistant', itemId: item.id, runId: run.runId, item, delta: '', done: true });
    host.publish(session.id, { type: 'run', runId: run.runId, status: 'stopped' });
    return { sessionId: session.id, stopped: true, runId: run.runId };
  },

  workspaceList() {
    const workspaces = [];
    for (const root of browser.roots) {
      try {
        workspaces.push(browser.toWorkspace(root, { known: true }));
      } catch {
        // Skip configured roots that do not exist on this machine.
      }
    }
    return { workspaces };
  },

  workspaceBrowse(params) {
    return browser.browse({ path: params.path });
  },

  async saveUpload({ sessionId, kind, filename, mime, data }) {
    const session = requireSession(sessionId);
    const stored = await writeUploadFile({
      data,
      directory: path.join(session.workspace, '.agentlan', 'uploads', session.id),
      filename,
      mime,
      workspaceRoot: session.workspace,
    });
    const attachment = normalizeAttachment({
      id: stored.id,
      name: stored.name,
      mime: stored.mime,
      size: stored.size,
      kind: stored.kind,
      sha256: stored.sha256,
      ...(kind === 'file' && stored.relativePath ? { workspacePath: stored.relativePath } : {}),
    });
    session.uploads.set(stored.id, { localPath: stored.localPath, attachment });
    return attachment;
  },

  getSessionSummary(sessionId) {
    const session = sessions.get(sessionId);
    return session ? summarize(session) : null;
  },

  alertsSnapshot() {
    const activeRuns = [];
    for (const session of sessions.values()) {
      if (!session.run) continue;
      activeRuns.push({ session: summarize(session), runId: session.run.runId, startedAt: session.run.startedAt });
    }
    return { pending: [], activeRuns };
  },

  async handleHttp(req, res, url, ctx) {
    if (req.method !== 'GET' || url.pathname !== '/') return false;
    if (!isLoopback(ctx.remoteAddress)) {
      res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('The pairing page is available on the host computer only.');
      return true;
    }
    const address = detectLanAddresses()[0] ?? '127.0.0.1';
    const uri = formatPairingUri({
      host: address,
      port: host.port,
      pin: host.auth.getPin(),
      harness: HARNESS,
      name: host.name,
    });
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
    res.end(`<!doctype html>
<meta charset="utf-8">
<title>AgentLAN echo host</title>
<h1>AgentLAN echo host</h1>
<p>Address: ${address}:${host.port}</p>
<p>PIN: <code>${host.auth.getPin()}</code></p>
<p>Pairing URI: <code>${uri}</code></p>`);
    return true;
  },
};

host = createHostServer({
  harness: HARNESS,
  name: 'Echo Host',
  version: '0.1.0',
  port: Number(process.env.PORT ?? 3083),
  pinFile: defaultPinPath(HARNESS),
  capabilities: {
    rename: true,
    delete: true,
    pin: false,
    archive: false,
    search: true,
    create: true,
    browse: true,
    modelPicker: false,
    thinkingPicker: false,
    images: true,
    files: true,
    editMessage: false,
    retryMessage: false,
    stop: true,
    interactions: false,
    alerts: true,
    deliveryTicks: false,
    liveFollow: true,
    sandboxPolicy: false,
  },
  // Omit `logger` to use the server's redacting logger (it knows the PIN).
  adapter,
});

await host.start();
console.log(`AgentLAN echo host listening on port ${host.port}`);
console.log(`PIN file: ${defaultPinPath(HARNESS)}`);
console.log(`Pairing page (loopback only): http://127.0.0.1:${host.port}/`);
```

To use it in this repository, save it as `hosts/echo/host.js`, add a
`hosts/echo/package.json` with `"type": "module"`, `"engines": { "node": ">=22" }`,
`"private": true` and `"scripts": { "test": "node --test" }`, then run
`node hosts/echo/host.js`. The default port in the example is only illustrative;
choose and document a real default for your harness.

## 8. Tests and conformance

### 8.1 What to test in your adapter

Automated tests must not start a real harness, load a local language model or
touch user configuration. Use a stub harness process or an in-memory fake for
your adapter's own handlers. The repository's shared tests run with
`node --test` (see [`docs/testing.md`](testing.md)).

Test at three levels:

1. **Handler units.** Call your adapter methods directly with normalized
   params and a stub harness, or boot a real `HostServer` with `mdns: false`,
   `host: '127.0.0.1'`, `port: 0`, a fixed test `pin` and `logLevel: 'silent'`.
   Assert results and `HostError` codes/messages.
2. **Wire behaviour.** Use the shared test client to log in, open a WebSocket
   and send real `command` envelopes. Assert `hello`, capability gating,
   error codes, event routing and ordering, and reconnect snapshots.
3. **Conformance checklist.** Walk section 8.4 and the protocol's section 13;
   the repository conformance suite under `tests/` and `tools/` is the
   cross-host check (see [`docs/testing.md`](testing.md)).

`hosts/shared/test-support/harness.js` provides a fake adapter and clients you
can import from a host test by relative path (it lives outside `test/`, so
`node --test` does not treat it as a test file):

```js
import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestServer, login, connectWs } from '../../shared/test-support/harness.js';

test('host exposes hello and refuses a disabled capability', async (t) => {
  const server = await startTestServer({ capabilities: { pin: false } });
  t.after(() => server.close());

  const { cookie } = await login(server.baseUrl, server.pin);
  assert.ok(cookie.startsWith('agentlan_session='));

  const client = await connectWs(server.wsUrl, cookie);
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.protocol, 1);
  assert.equal(hello.capabilities.pin, false);

  const reply = await client.sendCommand('sessions.pin', { sessionId: 's1', pinned: true });
  assert.equal(reply.type, 'error');
  assert.equal(reply.code, 'not-supported');
  assert.match(reply.message, /^Not supported yet: pinning chats\./);
  await client.close();
});
```

`startTestServer` boots a real server on a loopback ephemeral port with a fake
adapter (`createFakeAdapter`), a fixed PIN and mDNS off; pass `adapter` to
replace the fake, `capabilities` to override flags, or any other
`createHostServer` option. `login`, `uploadFiles`, `connectWs` and
`rawUpgrade` cover the HTTP and WebSocket flows. `createFakeAdapter` records
calls in `adapter.calls` so you can assert which handler the server reached.

### 8.2 Server options useful in adapters and tests

`createHostServer(options)` accepts:

| Option | Default | Notes |
| --- | --- | --- |
| `harness` | required | Lowercase id matching `[a-z0-9][a-z0-9-]{0,31}`. |
| `name` | `os.hostname()` | Display name in `/info`, `hello` and mDNS. |
| `version` | `'0.1.0'` | Display version. |
| `host` | `'0.0.0.0'` | Bind address. Tests use `127.0.0.1`. |
| `port` | `0` | TCP port. Hosts pass their default (DSH `3083`, Pi `7691`); tests use `0`. |
| `pinFile` or `pin` | one required | PIN file mode `0600`; `pin` is a fixed six-digit string for tests/ephemeral hosts. |
| `capabilities` | all false | Normalized to the full 27-key set. |
| `models`, `thinking`, `defaultModel`, `defaultThinking` | empty | Surfaced in `hello` (and capabilities in both `/info` and `hello`); set picker capabilities only with a working catalog. |
| `adapter` | required | Command handlers and optional hooks. |
| `mdns` | enabled | `false` disables; object accepts `name`, `hostLabel`, `addresses`. |
| `logger` / `logLevel` | redacting logger at `info` | `logLevel`: `debug`, `info`, `warn`, `error`, `silent`. |
| `httpRateLimit` | `{ limit: 300, windowMs: 60000 }` | Per-IP HTTP/upgrades; `false` disables (not recommended). |
| `upload` | `{ maxFileBytes: 26214400, maxFiles: 4, maxRequestBytes: 105906176 }` | Count/size limits; `maxRequestBytes` defaults to `maxFileBytes * maxFiles + 1 MiB`. |
| `ws` | `{ maxMessageBytes: 1048576, pingIntervalMs: 30000, maxPendingCommands: 64 }` | WebSocket codec, heartbeat and per-connection command queue. |
| `allowLoopback` | `true` | Set `false` to reject loopback peers (the desktop client and local tests then cannot connect). |
| `sessionTtlMs` | 30 days | Sliding session expiry. |
| `maxFailedAttempts`, `failureWindowMs`, `lockoutMs` | `5`, `60000`, `30000` | Login failure lockout. |
| `now` | `Date.now` | Clock injection for tests. |

Defaults are frozen in `hosts/shared/src/server.js`, `auth.js` and
`protocol.js`. The server's public surface is:

- `await host.start()` and `await host.stop()`
- `host.port` (actual bound port), `host.connectionCount`
- `host.publish(sessionId, event)`, `host.publishError(error)`
- `host.auth.getPin()`, `host.auth.secrets()` for display/redaction only
- handlers supplied as `adapter.<method>` (section 2.4) and hooks
  `alertsSnapshot`, `getSessionSummary`, `saveUpload`, `handleHttp`.

`saveUpload` and `handleHttp` are optional hooks: without `saveUpload`, uploads
return `Not supported yet: uploads.`; without `handleHttp`, non-protocol paths
return `404 not-found`. Missing command handlers return `not-supported` as
described in section 3.

### 8.3 Manual smoke test

With a host running on the LAN and the printed PIN:

```sh
curl -s http://192.168.0.15:3083/agentlan/v1/info
curl -s -c cookies.txt -H 'Content-Type: application/json' \
  -d '{"pin":"123456"}' http://192.168.0.15:3083/agentlan/v1/login
curl -s -b cookies.txt http://192.168.0.15:3083/agentlan/v1/logout -X POST
```

Then connect a WebSocket client to `ws://192.168.0.15:3083/agentlan/v1/ws`
with the `agentlan_session` cookie and send `hello`-driven commands. The
example PIN `123456` is the protocol document's placeholder; never put a real
PIN in commands, logs, issues or test artifacts. `curl` cannot hold a
WebSocket; use the shared test client, a small Node script or the Android app.
The host rejects non-private peers with `403 unauthorized`; test that from a
public interface if you have one (or with a unit test for the peer guard).

### 8.4 Conformance checklist

A new host conforms to v1 when every item holds:

- [ ] mDNS advertises `_agentlan._tcp` with TXT `version=1`, `harness` and
      `name`; PTR/SRV/TXT/A queries are answered; goodbye uses TTL 0.
- [ ] PIN file is mode `0600` in a `0700` directory; the PIN is never logged,
      never in `/info`, `hello`, events or error messages.
- [ ] Private-LAN peer guard rejects public, CGNAT and unparseable peers on
      HTTP requests and WebSocket upgrades.
- [ ] `/agentlan/v1/info`, `/login`, `/logout`, `/upload` and `/ws` behave as
      specified; wrong methods return `405` with `Allow`, unknown paths `404`.
- [ ] Login failures and general requests are rate limited; lockout and
      general limits return `429 unauthorized` with `Retry-After` and
      `data.retryAfterMs`.
- [ ] WebSocket upgrade requires the session cookie (never `101` on failure);
      `hello` is first and contains protocol, harness, name, version,
      capabilities, models, thinking, defaults and serverTime.
- [ ] Every command in section 2.4 is implemented when its capability is
      `true`, or returns `not-supported`; every error uses one of the 8 frozen
      codes; capability gating happens before parameter validation.
- [ ] Model/thinking catalogs are derived from the harness runtime with
      per-model levels, arbitrary ids/labels/order and empty lists preserved;
      `refreshCatalog`/`host.applyCatalog` refresh before `hello`/`/info` and
      on runtime changes, emit `catalog` and republish changed session pairs.
- [ ] Opened sessions receive all events; alert subscribers receive only
      interaction, terminal run and error events, with a `session` summary;
      non-alert events never reach alert-only connections.
- [ ] `session.prompt` without `delivery` rejects a second prompt during an
      active run with `busy`; with `delivery: "queue"`/`"steer"` and the
      matching capability it returns `queued: true` with the active run id
      and the future `userItemId`, starts no new run at acceptance, and the
      user item is published later with that id; `session.stop` is idempotent,
      publishes a terminal `stopped` run after the final done item and
      discards pending follow-ups.
- [ ] Delivery ticks are emitted only when `deliveryTicks: true`, use the
      exact local boundaries or the documented cloud approximation, never
      downgrade or duplicate, and never appear for a restored transcript that
      cannot reconstruct them.
- [ ] Work details timing: user items carry `turn` only for real host
      boundaries (`startedAt`, optional `endedAt`, `status`), `sessions.open`
      and `transcript` snapshots preserve it for reconnect/history, and `run`
      `startedAt`/terminal `endedAt` are exact; no duration is invented when
      timing is unknown.
- [ ] Agent updates: hosts with subagent or agent-team activity advertise
      `agentUpdates: true` and send collapsed `notice` items carrying
      `agentUpdate` (host-protocol section 8.9) in `sessions.open` and live
      `transcript` events with stable ids, label/title/summary/status,
      grouping/order and timing; history, live and reconnect agree; other hosts
      advertise `false` and send no `agentUpdate` payloads.
- [ ] Agent Teams (v1.6): hosts with built-in team state advertise
      `agentTeams: true` and return the optional `sessions.open.team`
      `TeamState` for root Sessions only; `team` events are full replacements
      routed only to opened Sessions, never alert-only connections, and child
      Sessions never carry team state. Hosts without the runtime advertise
      `false` and send no `team` data. Tool items may carry metadata-only
      `attachments` and bounded-output flags (`outputTruncated`/`outputSize`)
      with the 262144-character cap and failed-result `error.reason` fallback.
- [ ] Uploads are authenticated multipart uploads with kind, size and count
      limits; Pi general files land inside the chosen workspace and carry
      `workspacePath`; uploaded bytes are not served back over HTTP.
- [ ] `sessions.open` and `alerts.watch` snapshots are sufficient for
      reconnect resync without duplicate prompts or lost resolutions.
- [ ] Interactions settle once: the first accepted answer wins; later answers
      get `interaction-closed`; invalid answers get `bad-request`; expiry and
      cancellation emit resolved events and clear pending state.
- [ ] Workspace browsing, workspace selection, uploads and loopback pages stay
      inside their boundaries, including symlink checks and loopback-only
      access.
- [ ] The host serves `/info`, mDNS and `hello` for its harness id. A client
      that recognises the id can pair (discovery, typed address and PIN, or
      pairing QR), list and open chats, prompt, stop, follow live events and
      answer interactions with no transport or auth changes. A client that
      does not recognise the id shows "not supported yet" and does not chat.
- [ ] No automated test starts a real harness or loads a local language model.

## 9. Versioning and compatibility

- The protocol version is `1`, carried in mDNS `version`, `/info.protocol`,
  `hello.protocol` and pairing `v`. All four must agree.
- A new harness uses a new `harness` id and the existing commands, events,
  capabilities and error codes. v1 has no per-harness wire extensions. If the
  harness needs a feature that no capability covers, request a new capability
  for protocol version 2; do not overload a flag or add commands.
- Additive optional fields are allowed within v1: senders may add fields that
  v1 receivers ignore, and receivers must ignore unknown fields. Do not change
  the meaning of an existing field. v1.3's `agentUpdates` capability and the
  optional `agentUpdate` payload on `notice` transcript items follow this rule;
  a new harness advertises `agentUpdates: false` unless it normalizes those
  rows.
- v1.6 adds the additive `agentTeams` capability, the optional
  `sessions.open.team` `TeamState` object, the non-alert `team` event and the
  additive tool-result fields `attachments`, `outputTruncated` and
  `outputSize`; it adds no command, error code or transcript item kind. A new
  harness advertises `agentTeams: false` and sends no `team` data unless it
  can read its own Agent Teams state.
- A v1 Android app that does not know your harness id shows a clear
  "not supported yet" message. Your host must still serve `/info`, mDNS and
  `hello` so the client can identify it.
- Hosts may extend the protocol with HTTP paths outside `/agentlan/v1/`
  through `handleHttp` (pairing and desktop pages). These are not part of the
  wire contract; keep them loopback-only or otherwise access-controlled, and
  never expose the PIN to LAN peers.

## 10. Where to look next

- [`docs/host-protocol.md`](host-protocol.md): normative wire contract,
  including every parameter, error, event shape and the conformance list.
- [`hosts/shared/README.md`](../hosts/shared/README.md): module map, adapter
  shape, uploads, interactions and testing helpers.
- [`hosts/shared/src/protocol.js`](../hosts/shared/src/protocol.js): constants,
  capability labels and validators (the executable contract).
- [`hosts/shared/src/models.js`](../hosts/shared/src/models.js): normalizers,
  answer validation and event validation.
- [`hosts/shared/test/server.test.js`](../hosts/shared/test/server.test.js):
  executable examples of auth, gating, live routing, alerts, HTTP hooks and
  redaction.
- [`docs/testing.md`](testing.md): test policy and how to run all suites.
- [`docs/security.md`](security.md): the security model you must preserve.
