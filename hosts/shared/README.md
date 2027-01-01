# @agentlan/host-shared

Part of [AgentLAN](../../README.md) · [Documentation](../../docs/README.md) · [Host protocol v1](../../docs/host-protocol.md) · [Adding a harness](../../docs/adding-harnesses.md)

Zero-dependency Node 22 ESM toolkit that implements AgentLAN host protocol v1 for every harness host. The adapter supplies command handlers and optional hooks; this package owns transport, security, validation and routing. Run `node --test` in `hosts/shared`.

## Module map

| Module | Exports |
| --- | --- |
| `src/protocol.js` | Protocol constants, `PATHS`, `ERROR_CODES`, `CAPABILITY_KEYS`, `COMMAND_NAMES`, `HostError`, validation |
| `src/models.js` | Normalizers for sessions, transcript, attachments, workspaces, interactions, models and Team state (`normalizeTeamState`/`normalizeTeamTask`/`normalizeTeamMember`); `createHello`; `modelThinkingIds`/`resolveModelThinking`; `normalizeSandboxPolicy`; `normalizeAgentUpdate`; `validateInteractionAnswer`; tool attachment/truncation normalizers; event validation |
| `src/interactions.js` | `InteractionStore` (pending/settled lifecycle, first-answer-wins, timeouts, cancellation) |
| `src/auth.js` | `loadOrCreatePin`, `defaultPinPath`, `AuthStore` (constant-time PIN check, per-IP lockout, session tokens), cookie helpers, `RateLimiter` |
| `src/network.js`, `src/pairing.js` | `normalizeIp`, `isPrivateIp`, `createPeerGuard`; `formatPairingUri`, `parsePairingUri` |
| `src/upload.js`, `src/download.js`, `src/workspace.js` | Multipart parser, `writeUploadFile`, `createUploadId`; `resolveDownloadPath`, `openDownloadFile`, `contentDispositionHeader`; `createWorkspaceBrowser` |
| `src/mdns.js`, `scripts/mdns-diag.mjs` | `_agentlan._tcp` responder, interface-bound multicast, `detectLanAddresses`, `detectDefaultRouteInterfaces`, `resolveMdnsInterfaces`; diagnostic `--probe` |
| `src/websocket.js`, `src/server.js` | RFC 6455 codec (`FrameParser`, `WebSocketConnection`, `acceptWebSocket`); `HostServer`/`createHostServer` (routes, sessions, subscriptions, broadcasts) |
| `src/logger.js` | `createLogger`, `redactSecrets` so PINs and cookies stay out of logs |

## Quick start

```js
import { createHostServer, createLogger, defaultPinPath } from '../shared/src/index.js';

const host = createHostServer({
  harness: 'dsh', name: 'Desk DSH', port: 3083,
  pinFile: defaultPinPath('dsh'),
  capabilities: {
    rename: true, delete: true, pin: true, archive: true, search: true, create: true, browse: true,
    modelPicker: true, thinkingPicker: true, images: true, files: true,
    editMessage: true, retryMessage: false, stop: true, interactions: true, alerts: true,
    deliveryTicks: false, liveFollow: true, sandboxPolicy: true, agentUpdates: true,
    fileDownload: true, questionCustomAnswers: true, autocomplete: true, hostCommands: true,
    agentTeams: true, queue: true, steer: true,
  },
  sandbox: { mode: 'workspace-write', workspaceRoot: '/home/me/project', approval: 'ask', editable: false },
  logger: createLogger({ name: 'agentlan:dsh' }),
  adapter: {
    sessionsList(params, ctx) { /* return { sessions: SessionSummary[] } */ },
    sessionsOpen(params, ctx) { /* ... every advertised command, see below */ },
  },
});

await host.start(); // PIN file, HTTP/WS listener, mDNS
await host.stop();
```

The PIN file gets a random six-digit PIN on first start; print it on the console and loopback pairing page with the pairing URI/QR fields (`formatPairingUri`). `host.stop()` closes WebSockets, destroys upgraded sockets, stops mDNS and closes the listener with `server.close()` bounded to 2 s (plugin unload/HMR cannot hang). `createWorkspaceBrowser({ roots })` gives symlink-safe browsing.

## Adapter commands and hooks

Each command maps to one camelCase adapter method (`alerts.watch` is built in):

| Command | Method | Command | Method |
| --- | --- | --- | --- |
| `sessions.list` | `sessionsList` | `sessions.create` | `sessionsCreate` |
| `sessions.search` | `sessionsSearch` | `sessions.open` | `sessionsOpen` |
| `sessions.rename` | `sessionsRename` | `sessions.delete` | `sessionsDelete` |
| `sessions.archive` | `sessionsArchive` | `sessions.pin` | `sessionsPin` |
| `session.prompt` | `sessionPrompt` | `session.stop` | `sessionStop` |
| `session.setModel` | `sessionSetModel` | `session.setThinking` | `sessionSetThinking` |
| `session.autocomplete` | `sessionAutocomplete` | `session.command` | `sessionCommand` |
| `workspace.list` | `workspaceList` | `workspace.browse` | `workspaceBrowse` |
| `interactions.answer` | `interactionsAnswer` | | |

Handlers receive validated `params` and `ctx` (`{ connectionId, remoteAddress, sessionId, server }`), return the protocol `data` object, or throw `new HostError(code, message, data?)`; a missing handler returns `not-supported`.

| Hook | Purpose |
| --- | --- |
| `alertsSnapshot(ctx)` | `{ pending, activeRuns }` for `alerts.watch` reconnect snapshots |
| `getSessionSummary(sessionId)` | Synchronous `SessionSummary` or null to enrich alert copies and `session` events |
| `refreshCatalog({ context })` | Async hook awaited before `hello` and `/info` (8 s bound, cached on failure); call `host.applyCatalog(...)` with the result |
| `saveUpload({ sessionId, kind, filename, mime, data, fields, ctx })` | Stores one upload and returns an `Attachment` for the authenticated `/agentlan/v1/upload` endpoint |
| `handleHttp(req, res, url, ctx)` | Return `true` to serve an extra page (loopback pairing page, Pi desktop page) that enforces its own access policy |

## Publishing events

```js
host.publish(sessionId, { type: 'assistant', itemId, runId, item, delta, done }); // thinking, tool likewise
host.publish(sessionId, { type: 'run', runId, status: 'finished', endedAt });
host.publish(sessionId, { type: 'delivery', itemId, runId, phase: 'sent', at });
host.publish(sessionId, { type: 'interaction', action: 'requested', interaction }); // resolved likewise
host.publish(sessionId, { type: 'transcript', items });
host.publish(sessionId, { type: 'team', team }); // full TeamState replacement; opened sessions only, never alert-only
host.publishError({ code: 'bad-request', message: 'Provider failed.', sessionId });
host.applyCatalog({ models, thinking, defaultModel, defaultThinking, capabilities, sandbox });
host.broadcastSession(sessionId, 'updated', summary);
```

`publish()` validates the event and sends it to connections that opened the session; interaction/terminal run events and `publishError` also go to `alerts.watch` with the summary attached. `team` events are validated as `TeamState`, routed only to opened sessions and are non-alert. `catalog` is not published via `publish()`: `applyCatalog()` validates the replacement, updates `/info` and future `hello`, and broadcasts the additive `catalog` event when something changed. In a catalog update, omit `sandbox` to keep the policy, pass `null` to clear it, or pass a `SandboxPolicy` to replace it. `broadcastSession` covers rename/pin/archive/delete and adapter updates such as selected-model or sandbox-policy changes.

## Uploads, downloads and workspaces

`handleUpload` (built in) enforces auth, multipart parsing, count/size limits and image/file capabilities before calling `saveUpload`. A disk-backed host calls `writeUploadFile({ data, directory, filename, mime, workspaceRoot })` inside the session workspace and returns `normalizeAttachment({ id, name, mime, size, kind, sha256, workspacePath })`; Pi stores general files in a host-managed folder inside the workspace so prompt attachment references resolve, DSH uses a host-managed directory. Uploads are never served back over HTTP.

`GET /agentlan/v1/download` is built into `HostServer` and gated by `fileDownload`. It requires the session cookie on every request, runs behind the LAN guard and HTTP rate limit, and accepts an absolute host path or `file://` URI in `path`. `resolveDownloadPath` parses the path; `openDownloadFile` opens non-blocking and `fstat`-checks, so directories, FIFOs, sockets, devices and unreadable files are rejected while symlinks to a regular file are allowed. `contentDispositionHeader` gives the ASCII fallback plus RFC 5987 UTF-8 filename. Responses stream with exact `Content-Length`, `application/octet-stream`, no-store/nosniff headers and no size cap. Errors: `401 unauthorized`, `403 not-supported`, `404 not-found`, `400 bad-request` for invalid paths, `file://` URIs, directories and non-regular or unreadable files. Any regular file readable by the host account is allowed (the chosen behaviour); the PIN and session are the gate. No download hook is needed. Contract: [protocol](../../docs/host-protocol.md) section 5.5, [security](../../docs/security.md) section 5.2.

## Interaction answers

`InteractionStore` keeps lifecycle rules consistent across hosts:

```js
import { InteractionStore } from '../shared/src/index.js';

const interactions = new InteractionStore();
const interaction = interactions.add(normalizedRequest, { sessionId });
host.publish(sessionId, { type: 'interaction', action: 'requested', interaction });
const resolved = interactions.answer({ sessionId, interactionId, answer, answeredBy: 'pixel-8' });
host.publish(sessionId, { type: 'interaction', action: 'resolved', interaction: resolved });
const expired = interactions.resolve(interactionId, { status: 'expired' });
```

`answer()` validates with `validateInteractionAnswer`, settles the first accepted answer, and throws `not-found` or `interaction-closed`; `resolve()` returns `null` when an answer already won, so a timeout never overwrites a decision. `pendingInteractions(sessionId)` feeds `sessions.open.pendingInteractions`; `listPending()` feeds `alertsSnapshot`.

With `questionCustomAnswers`, `choice` interactions and nested `choice` questions may carry `allowCustom: true` (typed `custom`), `multiSelect: true` (a `selected` array, optionally with `custom`) and `allowEmpty: true` (the `{ "selected": [] }` skip). Single-select custom overrides `optionId` and resolves as `{ custom }`; multi-select resolves as `{ selected, custom? }`; `text`/`editor` keep `text`. `normalizeAnswerShape` trims custom text; `validateInteractionAnswer` rejects `custom` unless allowed. DSH maps the fields to `{ answers: [{ id, selected, custom? }] }`; Pi advertises `false` and keeps option-only dialogs.

## Protocol additions

| Area | Shared support |
| --- | --- |
| Model thinking levels | `normalizeModelOption` preserves and validates per-model `thinking`/`defaultThinking` (arbitrary ids/labels/order; explicit `[]` is a no-level model; unknown default ignored; duplicate ids removed). `modelThinkingIds`/`resolveModelThinking` implement keep-current, else default, else first. Top-level `thinking` stays the union for old clients; `normalizeCatalogUpdate` and `HostServer.applyCatalog()` operate the live `catalog` replacement. |
| Turn timing | `normalizeTurnTiming` validates user-item `turn: { startedAt, endedAt?, status }` (`endedAt` not before `startedAt`; status `running`/`finished`/`stopped`/`error`); `normalizeTranscriptItem` preserves `item.turn`; adapters supply only real host boundaries and omit unknown timing. |
| Read-only sandbox | `sandboxPolicy` capability; `SandboxPolicy` on `hello.sandbox`, `catalog.sandbox` and `SessionSummary.sandbox`; `normalizeSandboxPolicy` requires `mode` and defaults `editable` to `false`. `createHostServer({ sandbox })` drops it when the capability is false; `/info` carries only the flag; `normalizeCatalogUpdate` clears a policy turned off. |
| Agent updates | `agentUpdates` capability; `normalizeAgentUpdate` validates the optional `agentUpdate` payload on `notice` items (`family`, `type`, `title` required; `label`, `summary`, `status`, `actor`, `team`, `task`, `members`, `tasks`, `turn`, `groupId`, `order`, `startedAt` optional); no new command, item kind or event type. Wire shape: [protocol](../../docs/host-protocol.md) section 8.9. |
| Composer autocomplete | `autocomplete` capability and the capability-gated `session.autocomplete` command (`sessionAutocomplete`). `validateSessionAutocompleteParams` requires `sessionId` and accepts an optional 0-256 character `query` (raw text after `/`, not trimmed) plus the v1.5.2 optional `include` array (at most 8 strings of 64 characters; `"commands"` is the only recognized value, unknown values pass through and are ignored); the server result check requires a string `trigger` and a `candidates` array. Each adapter owns its harness's candidate shape, display order and query matching: candidates are `{ kind, name, label?, description?, insertText }` with `insertText` the complete `/name ` replacement and `label` the optional visible title (old clients show `name`); no shared candidate builder, no new event type or item kind. Wire shape, trigger rule and limits: [protocol](../../docs/host-protocol.md) sections 8.10 and 9.13. |
| Host commands | `hostCommands` capability and the capability-gated `session.command` command (`sessionCommand`). `validateSessionCommandParams` requires `sessionId` and a 1-200000 character `line`, plus optional `attachments` (same upload shape as `session.prompt`); the server result check requires a boolean `matched`, no `command` when false, and `{ name, kind: "success" | "error", text? }` when true. The shared server only validates and routes: adapters decide whether the trimmed line is an executable host command and own the harness mapping; `matched: false` has no side effects so clients fall through to `session.prompt`. `notSupportedError('hostCommands')` is `Not supported yet: host commands.`. Wire shape and host rules: [protocol](../../docs/host-protocol.md) sections 8.10 and 9.18. |
| Plan markdown data | Additive interaction `detailFormat` (`normalizeInteraction` passes it through; only `"markdown"` is defined, absent/unknown means plain text) and the complete `tool.input` rule (section 8.4). The DSH adapter marks the plan-review `detail` as `detailFormat: "markdown"`; whole-plan detection (`exit_plan_mode` with a `#` heading in `input.plan`) is a client-side rule, so the shared package adds no plan field or event. |
| Agent Teams (v1.6) | `agentTeams` capability key (25th), `team` publishable event type, `TeamState` (`enabled`, `tasks[]`, optional `members[]`/`failure`/`teamId`/`updatedAt`), `normalizeTeamState`/`normalizeTeamTask`/`normalizeTeamMember`, optional `sessions.open.team` object validation and `team` event validation/routing. Full replacement only; non-alert; no new command and no Team mutation. Wire shape: [protocol](../../docs/host-protocol.md) sections 8.11, 9.4 and 10.10. |
| Queue and steer (v1.6.1) | `queue` and `steer` capability keys (26th and 27th, appended after `agentTeams`; `CAPABILITY_LABELS` `queueing messages` / `steering the running reply`), optional `session.prompt` request `delivery: "queue" | "steer"`. `validateSessionPromptParams` validates `delivery` after existing request parsing, rejects other values, rejects `delivery` with `editOf`/`retryOf` (`params.delivery is not allowed together with params.editOf or params.retryOf`), gates queue/steer with `not-supported`, then applies content rules; omitted `delivery` keeps the v1 shape. `RESULT_VALIDATORS['session.prompt']` requires string `runId`/`userItemId` and optional boolean `queued` plus optional `delivery` (`queue`/`steer`). Adapters advertise both when they accept running follow-ups; on `session.stop` they clear pending follow-ups (harness queue plus host records). No new command, error code, event type or item kind. Wire shape: [protocol](../../docs/host-protocol.md) sections 9.9, 9.10, 10.4 and 10.5. |
| Tool result enrichment (v1.6) | Optional `tool.attachments` metadata array (`{ id, name, mime, size, kind }`), `tool.outputTruncated` and `tool.outputSize` normalized by `normalizeToolAttachment`/`normalizeTool`; metadata only (no bytes), 262144-character host cap with an in-text marker, and `error.reason` output fallback. Wire shape: [protocol](../../docs/host-protocol.md) section 8.4. |
| Deliveries and alerts | Interaction and terminal run events route to `alerts.watch` subscribers; `publishError` carries a session-scoped error; `catalog` events go to every connection that received `hello`. |

## mDNS advertisement and LAN interface selection

- `startMdnsAdvertiser` advertises `_agentlan._tcp.local` with TXT `version=1`/`harness`/`name` and A records. One UDP socket per owning interface binds `0.0.0.0:5353` with `SO_REUSEADDR`, joins `224.0.0.251`, sets the outgoing interface and announces only its A records, so a VPN/overlay route cannot capture mDNS.
- `detectLanAddresses()` prefers the physical interface with the main IPv4 default route (`/proc/net/route` on Linux), skipping virtual interfaces (`utun`, `tailscale`, `wg`, `tun`, `docker`, `br-*`, `virbr`, `veth`) and CGNAT `100.64.0.0/10`; virtual ones are used only when no physical private IPv4 exists. `resolveMdnsInterfaces(addresses)` maps addresses to interfaces, else the OS default multicast route; override with `mdns: { addresses: [...] }`.
- Send failures (`EPERM` etc.) log once per interface as `mDNS send failed`; other sockets continue. A QU question is answered directly to the querier even on port 5353, as Android `NsdManager` does.
- `node scripts/mdns-diag.mjs` lists interfaces, bindings and the multicast route; `--probe` queries `_agentlan._tcp.local` per interface; tests inject `networkInterfaces` and `defaultRouteInterfaces`.

## Testing

`test-support/harness.js` (not discovered by `node --test`) provides `createFakeAdapter`, `startTestServer`, `login`, `uploadFiles`, `connectWs` and `rawUpgrade`. `test/contract.test.js` reads [docs/host-protocol.md](../../docs/host-protocol.md) and [docs/product-brief.md](../../docs/product-brief.md) and checks that every command, error code, capability, event type, endpoint and discovery key in the code is documented, and that the product brief records the settled decisions. Commands and coverage: [docs/testing.md](../../docs/testing.md).
