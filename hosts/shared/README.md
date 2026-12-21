# @agentlan/host-shared

Zero-dependency Node 22 ESM toolkit that implements the AgentLAN host protocol
v1 ([`docs/host-protocol.md`](../../docs/host-protocol.md)) for every harness
host. A harness adapter supplies command handlers and a few optional hooks;
this package owns transport, security, validation and routing.

```sh
cd hosts/shared
node --test
```

## Module map

| Module | Exports |
| --- | --- |
| `src/protocol.js` | Protocol constants, `PATHS`, `ERROR_CODES`, `CAPABILITY_KEYS`, `COMMAND_NAMES`, `HostError`, capability and parameter validation. |
| `src/models.js` | Normalizers for sessions, transcript items, attachments, workspaces, interactions and models (including optional per-model `thinking`/`defaultThinking`, user-item `turn` timing, the additive `SandboxPolicy` and the additive `agentUpdate` payload); `createHello`; `modelThinkingIds`/`resolveModelThinking`; `normalizeSandboxPolicy`; `normalizeAgentUpdate`; `validateInteractionAnswer`; event validation. |
| `src/interactions.js` | `InteractionStore`: pending/settled interaction lifecycle with first-answer-wins semantics, timeouts and cancellation. |
| `src/auth.js` | PIN file helpers (`loadOrCreatePin`, `defaultPinPath`), `AuthStore` (constant-time PIN check, per-IP lockout, session tokens), cookie helpers, `RateLimiter`. |
| `src/network.js` | `normalizeIp`, `isPrivateIp`, `createPeerGuard` (private-LAN peer guard). |
| `src/pairing.js` | `formatPairingUri`, `parsePairingUri` for QR pairing codes. |
| `src/upload.js` | Binary-safe multipart parser, filename sanitizing, `writeUploadFile`, `createUploadId`, `mimeKind`. |
| `src/download.js` | Authenticated host-file download helpers: `resolveDownloadPath` (absolute path or `file://` URI), `openDownloadFile` (regular-file/fstat validation), `contentDispositionHeader` (ASCII fallback plus RFC 5987 UTF-8 filename). |
| `src/workspace.js` | `createWorkspaceBrowser` (allowed roots, symlink-safe folder browse), path helpers. |
| `src/mdns.js` | Minimal mDNS responder for `_agentlan._tcp` (TXT `version`, `harness`, `name`), interface-bound multicast sockets, LAN address detection (`detectLanAddresses`, `detectDefaultRouteInterfaces`, `resolveMdnsInterfaces`). |
| `scripts/mdns-diag.mjs` | Diagnostic: shows detected LAN interfaces/bindings and the OS multicast route; `--probe` queries `_agentlan._tcp.local` on each selected interface. |
| `src/websocket.js` | RFC 6455 server codec (`FrameParser`, `WebSocketConnection`, `acceptWebSocket`). |
| `src/server.js` | `HostServer` / `createHostServer`: HTTP routes, WebSocket sessions, subscriptions, broadcasts. |
| `src/logger.js` | `createLogger` and `redactSecrets` so PINs and cookies stay out of logs. |

## Quick start

```js
import {
  createHostServer,
  createLogger,
  createWorkspaceBrowser,
  defaultPinPath,
  writeUploadFile,
  normalizeAttachment,
} from '../shared/src/index.js';

const browser = createWorkspaceBrowser({ roots: [process.env.HOME] });

const host = createHostServer({
  harness: 'dsh',
  name: 'Desk DSH',
  version: '0.1.0',
  port: 3083,
  pinFile: defaultPinPath('dsh'),
  capabilities: {
    rename: true, delete: true, pin: true, archive: true,
    search: true, create: true, browse: true,
    modelPicker: true, thinkingPicker: true,
    images: true, files: true,
    editMessage: true, retryMessage: false,
    stop: true, interactions: true, alerts: true,
    deliveryTicks: false, liveFollow: true, sandboxPolicy: true, agentUpdates: true,
    fileDownload: true, questionCustomAnswers: true,
  },
  sandbox: {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: '/home/me/project',
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    presets: [{ id: 'read-only', label: 'Read Only' }, { id: 'workspace-write', label: 'Workspace Write' }],
    editable: false,
  },
  models: [
    {
      id: 'deepseek-flash',
      label: 'DeepSeek Flash',
      supportsThinking: true,
      thinking: [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }],
      defaultThinking: 'low',
    },
  ],
  thinking: [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }],
  defaultModel: 'deepseek-flash',
  defaultThinking: 'low',
  logger: createLogger({ name: 'agentlan:dsh' }),
  adapter: {
    sessionsList(params, ctx) { /* { sessions: SessionSummary[] } */ },
    sessionsSearch(params, ctx) { /* { results: [...] } */ },
    // ... every command the host advertises, see below
  },
});

await host.start();      // PIN file, HTTP/WS listener, mDNS
// host.publish('s1', { type: 'assistant', itemId: 'm2', item, delta: 'Hi', done: false });
// await host.stop();
```

The PIN file is created with a random six-digit PIN on first start. Hosts
should print it on the console and the loopback pairing page alongside the
pairing URI/QR fields (`formatPairingUri`).

`host.stop()` closes WebSocket connections, destroys every upgraded socket
(including clients that vanished without a close frame), stops mDNS and closes
the HTTP listener. Its wait for `server.close()` is bounded to 2 seconds, so a
host stop can never hang forever on a lingering transport; this matters for
hosts embedded in a process that awaits plugin unload (DSH HMR). A
`WebSocketConnection` also destroys its socket as soon as the peer ends, so a
half-open upgraded socket is not left behind in the first place.

## Model-specific thinking levels

Protocol 1 optionally adds per-model `thinking` arrays and `defaultThinking` on
`hello.models[]` (see `docs/host-protocol.md` section 7). `normalizeModelOption`
preserves and validates them: arbitrary level ids and labels keep their host
order, an explicit `thinking: []` is kept as a no-levels model, an unknown
`defaultThinking` is ignored, and duplicate level ids are removed.
`modelThinkingIds(model)` returns the valid ids; `resolveModelThinking(model,
current)` implements the host fallback order: keep the current level when
valid, else the model's `defaultThinking`, else the first level, else
`undefined`. Adapters use the helper so `session.setModel`, `sessions.create`
and every SessionSummary keep a valid model/thinking pair; top-level `thinking`
stays the union catalog for old clients. `normalizeCatalogUpdate(raw,
previous)` applies the same normalizers to live `catalog` updates, and
`HostServer.applyCatalog()` replaces the catalog/capabilities and broadcasts the
additive `catalog` event when something changed.

## Turn timing on user items

Protocol 1 optionally adds `turn: { startedAt, endedAt?, status }` to the user
message item that starts an assistant turn (see `docs/host-protocol.md` section
8.7). `normalizeTurnTiming` validates it: `startedAt` is required, `endedAt` is
optional and must not precede `startedAt`, and `status` is `running`,
`finished`, `stopped` or `error` (defaulting to `finished` when `endedAt` is
present, otherwise `running`). `normalizeTranscriptItem` preserves the block as
`item.turn`. Adapters put only real host boundaries there (DSH `turn/start` and
`turn/end` event times; Pi run start/end or persisted user-to-final-assistant
message entry times for history) and omit it when timing is unknown. Live run
events already carry `startedAt`/`endedAt`; the user item's `turn` block makes
the same timing available in `sessions.open` and `transcript` snapshots after
reconnect. Client derivation of the DSH-style header is documented in the
protocol document; no host activity string is added.

## Read-only sandbox policy

Protocol 1 optionally adds the read-only `sandboxPolicy` capability and the
`SandboxPolicy` object attached to `hello.sandbox` (host default for new
sessions), `catalog.sandbox` (full replacement when the default changes) and
`SessionSummary.sandbox` (effective policy for that session). See
`docs/host-protocol.md` section 8.8. `normalizeSandboxPolicy(raw)` validates
the object: `mode` is required, `workspaceRoot`, `approval`, `preset`, their
display labels and the host-level `presets` list are optional host data, and
`editable` defaults to `false`. Unknown fields are ignored. The server sends
`sandbox` only when the capability is true: `createHostServer({ sandbox })`
drops it otherwise, `/info` carries only the capability flag (it is
unauthenticated and must not expose workspace paths), and
`normalizeCatalogUpdate` clears a policy when a `catalog` update turns the
capability off. Adapters keep every `SessionSummary` they return (and every
summary used for alerts or `session` events) carrying the session's current
policy; a host without an analogous policy advertises `sandboxPolicy: false`
and sends no `sandbox` fields.

## Agent updates (v1.3, additive)

A host that normalizes subagent or agent-team activity advertises
`agentUpdates: true` and includes collapsed main-chat update rows as `notice`
transcript items (`role: "system"`, stable `id`, `text` = full expandable
detail, optional `runId`) carrying the optional `agentUpdate` object.
`normalizeAgentUpdate(raw)` validates the payload: `family`, `type` and
`title` are required; `label`, `summary`, `status`, `statusLabel`, `actor`,
`team`, `task`, `members`, `tasks`, `turn`, `groupId`, `order` and `startedAt`
are optional; unknown fields are ignored. `normalizeTranscriptItem` validates
it on any item. The shared server relays `sessions.open` snapshots and
`transcript` events without inspecting item kinds, so the rows add no command,
item kind or event type. The wire shape, DSH mapping and grouping/order rules
are in `docs/host-protocol.md` section 8.9; hosts without an analogous runtime
advertise `agentUpdates: false` and send no `agentUpdate` payloads.

## mDNS advertisement and LAN interface selection

`startMdnsAdvertiser` advertises `_agentlan._tcp.local` with TXT `version=1`,
`harness`, `name` and A records for the advertised private IPv4 addresses. It
creates one UDP socket per local interface that owns an advertised address:
each socket binds `0.0.0.0:5353` with `SO_REUSEADDR` (sharing the port with
Avahi and systemd-resolved), joins `224.0.0.251` on that interface, sets the
outgoing multicast interface to the interface address, and announces only that
interface's A records. A host with several LAN interfaces therefore advertises
each address on the interface that can reach it; a VPN/overlay default route
cannot capture the mDNS traffic.

`detectLanAddresses()` picks the intended LAN address first: the physical
interface holding the main IPv4 default route (from `/proc/net/route` on
Linux), skipping virtual interfaces (`utun`, `tailscale`, `wg`, `tun`, `docker`,
`br-*`, `virbr`, `veth`, and similar) and CGNAT `100.64.0.0/10` overlay
addresses. Virtual interfaces are used only when no physical interface has a
private IPv4 address. `resolveMdnsInterfaces(addresses)` maps each advertised
address back to its interface; addresses that are not assigned locally fall
back to the OS default multicast route. Pass `mdns: { addresses: [...] }` (DSH
config or `HostServer` options) to override detection.

Send failures (for example `EPERM` from an overlay device) are reported once
per interface as `mDNS send failed` log warnings instead of being swallowed; a
failing socket does not silence the other interfaces. A QU (unicast-response)
question is answered directly to the querier even when it uses port 5353, as
Android's `NsdManager` does for its first discovery query.

Useful diagnostics on a real host:

```sh
node scripts/mdns-diag.mjs           # interfaces, bindings, OS multicast route
node scripts/mdns-diag.mjs --probe   # query _agentlan._tcp.local on each LAN interface
```

Tests inject `networkInterfaces` and `defaultRouteInterfaces` fixtures so
detection and per-interface bindings are covered without depending on the
machine's real network (`test/mdns.test.js`).

## Adapter shape

Each command maps to one adapter method (camelCase of the command name;
`alerts.watch` is built in and does not need a handler):

| Command | Adapter method |
| --- | --- |
| `sessions.list` | `sessionsList(params, ctx)` |
| `sessions.search` | `sessionsSearch(params, ctx)` |
| `sessions.create` | `sessionsCreate(params, ctx)` |
| `sessions.open` | `sessionsOpen(params, ctx)` |
| `sessions.rename` | `sessionsRename(params, ctx)` |
| `sessions.delete` | `sessionsDelete(params, ctx)` |
| `sessions.archive` | `sessionsArchive(params, ctx)` |
| `sessions.pin` | `sessionsPin(params, ctx)` |
| `session.prompt` | `sessionPrompt(params, ctx)` |
| `session.stop` | `sessionStop(params, ctx)` |
| `session.setModel` | `sessionSetModel(params, ctx)` |
| `session.setThinking` | `sessionSetThinking(params, ctx)` |
| `workspace.list` | `workspaceList(params, ctx)` |
| `workspace.browse` | `workspaceBrowse(params, ctx)` |
| `interactions.answer` | `interactionsAnswer(params, ctx)` |

Handlers receive validated, normalized `params` and `ctx`
(`{ connectionId, remoteAddress, sessionId, server }`), return the result
`data` object from the protocol document, or throw
`new HostError(code, message, data?)` with one of the frozen error codes. A
missing handler returns `not-supported`.

Optional hooks:

| Hook | Purpose |
| --- | --- |
| `alertsSnapshot(ctx)` | Returns `{ pending: [{ session, interaction }], activeRuns: [{ session, runId, startedAt }] }` for `alerts.watch` snapshots (reconnect resync). |
| `getSessionSummary(sessionId)` | Synchronous; returns a `SessionSummary` or null. Used to enrich alert copies and `session` events. |
| `refreshCatalog({ context })` | Optional async hook awaited before `hello` and `/info` (8 s bound; failures fall back to the cached catalog). Refresh the adapter's runtime catalog, then call `host.applyCatalog(...)`. |
| `saveUpload({ sessionId, kind, filename, mime, data, fields, ctx })` | Stores one upload and returns an `Attachment`. Access it through the authenticated `/agentlan/v1/upload` endpoint. |
| `handleHttp(req, res, url, ctx)` | Return `true` to serve an extra page (loopback pairing page, Pi desktop page) on non-protocol paths. These pages must enforce their own access policy. |

## Publishing events

Call from adapter code whenever the harness reports progress:

```js
host.publish(sessionId, { type: 'assistant', itemId, runId, item, delta, done });
host.publish(sessionId, { type: 'thinking', itemId, runId, item, delta, done });
host.publish(sessionId, { type: 'tool', itemId, runId, item, delta, done });
host.publish(sessionId, { type: 'run', runId, status: 'finished', endedAt });
host.publish(sessionId, { type: 'delivery', itemId, runId, phase: 'sent', at });
host.publish(sessionId, { type: 'interaction', action: 'requested', interaction });
host.publish(sessionId, { type: 'interaction', action: 'resolved', interaction });
host.publish(sessionId, { type: 'transcript', items });
host.publishError({ code: 'bad-request', message: 'Provider failed.', sessionId });

// Model/thinking catalog, capability or host sandbox-policy change (server managed):
host.applyCatalog({ models, thinking, defaultModel, defaultThinking, capabilities, sandbox });
// Non-command session summary update (for example a selected-model change):
host.broadcastSession(sessionId, 'updated', summary);
```

`publish()` validates the event type and shape, sends all events to connections
that opened the session, and sends alert events (interaction events, terminal
run events) plus `publishError` events to `alerts.watch` subscribers with the
session summary attached. `catalog` is not published through `publish()`;
`applyCatalog()` validates/normalizes the full replacement, updates `/info` and
future `hello`, and broadcasts the additive `catalog` event to every connection
that already received `hello` when anything changed. `sandbox` is optional in a
catalog update: omit it to keep the previous host policy, pass `null` to clear
it, or pass a `SandboxPolicy` to replace it; the event carries `sandbox` when
one is known. `host.broadcastSession` is used internally for
rename/pin/archive/delete and by adapters for non-command session updates such
as a selected-model change or a changed sandbox policy.

## Uploads and workspaces

`handleUpload` (built into the server) enforces auth, multipart parsing, file
count/size limits and image/file capabilities before calling `saveUpload`. A
host that wants files on disk uses:

```js
async saveUpload({ sessionId, kind, filename, mime, data, fields, ctx }) {
  const session = sessions.get(sessionId);
  if (!session) throw new HostError('not-found', 'Chat not found.');
  const stored = await writeUploadFile({
    data,
    directory: path.join(session.workspace, '.agentlan', 'uploads', session.id),
    filename,
    mime,
    workspaceRoot: session.workspace,
  });
  return normalizeAttachment({
    id: stored.id, name: stored.name, mime: stored.mime, size: stored.size,
    kind: stored.kind, sha256: stored.sha256, workspacePath: stored.relativePath,
  });
}
```

For Pi, general files go into a host-managed folder inside the chosen
workspace; store the workspace path so prompt attachment references and the
model's path reference resolve. For DSH, store uploads in a host-managed
directory and hand them to the DSH session.

## Host file downloads (v1.5, additive)

`GET /agentlan/v1/download` is built into `HostServer` and gated by the
`fileDownload` capability. It requires the session cookie on every request and
runs behind the LAN peer guard and HTTP rate limit. The `path` query parameter
accepts an absolute host filesystem path or a `file://` URI (URL-encoded by the
client); the user explicitly allows any regular file readable by the host
account, not only workspace files. `openDownloadFile` opens with non-blocking
flags and checks the descriptor with `fstat`, so directories, FIFOs, sockets,
devices and unreadable files are rejected; symlinks that resolve to a regular
file are allowed. Successful responses stream bytes with exact
`Content-Length`, `Content-Type: application/octet-stream`, a safe
`Content-Disposition` from `contentDispositionHeader` and no-store/nosniff
headers; there is no artificial size cap. Errors use the frozen codes:
`401 unauthorized`, `403 not-supported`, `404 not-found` for a missing file and
`400 bad-request` for invalid paths/invalid `file://` URIs/directories/
non-regular/unreadable files. Adapters need no download hook; advertise
`fileDownload: true` to clients. See `docs/host-protocol.md` section 5.5 and
`docs/security.md` section 5.2 for the full contract and trust boundary.

## Interaction answers

`InteractionStore` keeps the lifecycle rules consistent across hosts:

```js
import { InteractionStore } from '../shared/src/index.js';

const interactions = new InteractionStore();
// Harness asks:
const interaction = interactions.add(normalizedRequest, { sessionId });
host.publish(sessionId, { type: 'interaction', action: 'requested', interaction });

// interactionsAnswer(params, ctx):
const resolved = interactions.answer({
  sessionId: params.sessionId,
  interactionId: params.interactionId,
  answer: params.answer,
  answeredBy: 'pixel-8',            // optional device label
});
routeToHarness(resolved);            // deliver the answer to DSH / the Pi child
host.publish(params.sessionId, { type: 'interaction', action: 'resolved', interaction: resolved });
return { sessionId: params.sessionId, interactionId: resolved.id, status: 'answered', answer: resolved.resolution.answer };

// Harness timed out or the session is going away:
const expired = interactions.resolve(interactionId, { status: 'expired' });
if (expired) host.publish(sessionId, { type: 'interaction', action: 'resolved', interaction: expired });
```

`answer()` validates with `validateInteractionAnswer`, settles the first
accepted answer and throws `HostError('not-found', ...)` for unknown sessions
or `HostError('interaction-closed', ...)` for already settled interactions.
`resolve()` returns `null` when an answer already won the race, so a timeout
never overwrites a decision. `pendingInteractions(sessionId)` fills
`sessions.open.pendingInteractions`; `listPending()` feeds `alertsSnapshot`
(join each entry's `sessionId` with your session summary).

With the additive `questionCustomAnswers` capability, `choice` interactions and
nested `choice` questions may carry `allowCustom: true` (accept an
"Other"/typed `custom` answer), `multiSelect: true` (accept a `selected` array
of option ids; `custom` may accompany it), and `allowEmpty: true` (accept the
`{ "selected": [] }` skip answer). For a single-select choice, a non-empty
`custom` answer overrides `optionId` and resolves as `{ custom }`; multi-select
answers resolve as `{ selected, custom? }`; `text`/`editor` keep using `text`.
`normalizeAnswerShape` trims custom text; `validateInteractionAnswer` rejects
`custom` unless the interaction allows it. DSH advertises this capability and maps the fields to
DSH's `{ answers: [{ id, selected, custom? }] }` shape; Pi advertises `false`
and keeps its plain choice/text/editor dialogs.

## Testing

`test-support/harness.js` in this package (not discovered by `node --test`)
provides `createFakeAdapter`, `startTestServer`, `login`, `uploadFiles`,
`connectWs` and `rawUpgrade`. Host test suites can import them through a
relative path, or implement their own harness fixtures.

`test/contract.test.js` reads `docs/host-protocol.md` and
`docs/product-brief.md` and checks that every command, error code, capability,
event type, endpoint and discovery key in the code is documented, and that the
product brief still records the settled product decisions.
