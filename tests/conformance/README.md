# Host conformance suite

Part of [AgentLAN](../../README.md) · [Documentation](../../docs/README.md) · [Host protocol v1](../../docs/host-protocol.md) · [Testing](../../docs/testing.md)

Cross-host verification of the AgentLAN Host Protocol v1 ([docs/host-protocol.md](../../docs/host-protocol.md)). The suite starts the real DSH and Pi hosts against fake harness integrations and talks to them only over HTTP and WebSocket, as the Android app and the loopback desktop pages do. No real DSH, Pi, model or user configuration is involved: every host runs on an ephemeral loopback port with a temporary home/workspace/session directory and a test-only PIN.

## Run

```sh
node --test                                 # every host and conformance test
node --test tests/conformance/*.test.mjs    # this suite only
node --test tests/conformance/dsh.test.mjs  # one host file (also pi.test.mjs, shared.test.mjs)
```

Written for `node:test`, Node 22, no dependencies; the suite is discovered by the repository-wide `node --test`.

## Files

| Path | Purpose |
| --- | --- |
| `tools/protocol-client.mjs` | Node client: HTTP info/login/logout, multipart upload, upgrade probe, WebSocket JSONL client (hello, command correlation, event queue, `waitFor`) |
| `tools/fixtures/fake-dsh-services.mjs` | Fake `DshServices` seam: in-memory sessions, temporary workspace tree, scripted prompt markers, approval/question helpers |
| `tools/fixtures/stub-pi.mjs` | Stub `pi --mode rpc` child: control/prompt/abort/model/thinking/session commands, normalized events; never loads a model |
| `tests/conformance/support.mjs` | Starts the hosts with fixtures, PIN/cookie helpers, fake `dgram` for mDNS, DNS record parser |
| `tests/conformance/{dsh,pi,shared}.test.mjs` | DSH host checks, Pi host checks, private-LAN peer guard |

## Fixture names

| Fixture | Markers and helpers |
| --- | --- |
| DSH | `createDshHost` over `createFakeDshServices()`; markers `[hold]` (turn stays running), `[error]`, default streams text/thinking/tools. `prompt` accepts `mode` (`queue`/`steer`); running prompts enter the fixture inbox (`inbox()` for assertions, `deliverFollowUp()` to emit the durable `user/message`/`turn/start`), and `cancel` clears it. `requestApproval()`/`requestQuestion()` inject requests answered through `interactions.answer`; `setModelCatalog()`/`emitCatalogChanged()`/`selectModel` drive catalog refresh; `setSessionPermission()` records permission events and `setPermissionDefaults()` changes the host default; `setSkills()` replaces the user-invocable skill catalog `listSkills` reports; `setCommands()` replaces the host command catalog (default built-ins `/compact`, `/export`, `/feedback`, `/goal`, `/permission`, `/plan`, each with a scripted result); `setTeamState()` sets the fixture `readTeamState` hook for root Session Team snapshots/events. |
| Pi | `PiHost` over the stub child (`piBinary: process.execPath`, `piArgsPrefix: [tools/fixtures/stub-pi.mjs]`); markers `HOLD` (until `abort`), `CONFIRM` (`extension_ui_request`), `ERROR`, default streams thinking/text/a bash tool call/closing text. During an active run, `prompt` with `streamingBehavior: "followUp"\|\"steer"` queues and responds `{ disposition: "queued" }`; the stub emits `queue_update`, delivers queued user messages (steering before the next assistant call, follow-up before settling), and supports `clear_queue` (response lists plus empty `queue_update`); `abort` leaves queues intact unless cleared. Session files live only under the temporary `sessionDir` (read back for list/search). `STUB_PI_COMMANDS` supplies the `get_commands` rows (default `STUB_PI_COMMANDS` in `support.mjs`); `STUB_PI_COMPACT_ERROR`/`STUB_PI_COMPACT_RESULT` script the `compact` RPC outcome. |
| mDNS | `installFakeDgram()` replaces `node:dgram.createSocket` with a recording socket so the real `startMdnsAdvertiser` wiring is tested without multicast; restore in `finally`/`t.after`. |

## Coverage map

| Area | DSH (`dsh.test.mjs`) | Pi (`pi.test.mjs`) |
| --- | --- | --- |
| Auth, PIN and LAN guard | `/info` shape, no-secret checks, wrong/numeric/malformed login, cookie attributes and enforcement (WS/upload/logout), hello-first, PIN file `0600`/dir `0700`, no secrets in logs; `allowLoopback:false` gives `403 unauthorized` on `/info`, `/login` and WS upgrade | same |
| Rate limiting | HTTP `429` + `Retry-After`; login lockout by default limits (`429`, `remainingAttempts:0`, correct PIN refused while locked) | HTTP `429`; lockout with explicit limits and clock advance/unlock |
| mDNS discovery | Announcement PTR/SRV/TXT/A (`version=1`, `harness=dsh`, name, port, TTL 120), queries, legacy unicast, malformed ignored, TTL-0 goodbye, socket closed | same (`harness=pi`) |
| Catalogs and thinking | Per-model `thinking`/`defaultThinking` (including `[]`), DeepSeek Flash Off/Low/High/Max, top-level union, setModel keep/default/first/omit, invalid setThinking, live `catalog` refresh with unseen models, republished summaries, refreshed hello/info | Per-model Pi levels (`thinkingLevelMap`/explicit/global) + defaultThinking, non-reasoning `[]`, model switch clears/defaults, invalid setThinking rejected |
| Sandbox and agent updates | `sandboxPolicy: true` with no policy on `/info`, read-only `hello.sandbox` + presets, per-session `sandbox`, live permission switch republishes and reaches alerts, host-default change broadcasts `catalog.sandbox`; `agentUpdates: true` with `agent_teams_create`, member report, `subagent-settled` history, live `agentUpdate` snapshot and reconnect parity | `sandboxPolicy: false`, no `sandbox` fields; `agentUpdates: false`, no `agentUpdate` rows |
| Uploads, browse and search | auth/malformed/missing/unknown uploads, image+file, count/size `413 upload-failed`, capability gates, upload ids in prompt; `workspace.list`/browse boundaries, hidden/outside/symlink errors, `sessions.create`; content/title search, `bad-request` params | auth/malformed/missing/unknown, file in `.agentlan/uploads/<session>/` with `workspacePath`, image kind, limits, prompt attachments; shared browser and symlink escapes; content/title search, rename, delete |
| Session open and live events | snapshot with durable `turn`, streaming/committed items with monotonic deltas, thinking, tools, delivery ticks `sent` -> `read`, live user `turn`, terminal `endedAt` = `turn/end`, reopened `delivery`/`turn`, ordering and event `sessionId` | snapshot, prompt events, ticks `sent` -> `read`, monotonic text, done items, live `turn`, reopened `turn` timing |
| Interactions, reconnect and gates | Busy rejection, run/event normalization and alert-only routing, confirm/choice/text/editor/questions lifecycle, invalid/late/unknown answers, reconnect snapshots; `sessions.delete` gated before validation, `editOf`/`retryOf` gated, unknown/malformed frame errors | same plus `delivery`/error item; `sessions.pin`/`archive` gated before validation; rename/delete/setModel/setThinking work |
| Composer autocomplete | `autocomplete: true`; `session.autocomplete` lists user-invocable skills with `/name ` insert text and the `user-only · ` annotation, host order and prefix-first query ranking, empty candidates for no match/whitespace, unknown session `not-found`, missing `sessionId` `bad-request`; explicit `capabilities: { autocomplete: false }` hides the capability and gates the command before validation; v1.5.2: without `include` the catalog stays skill-only, with `include: ["commands"]` the host commands come first in DSH web order (`Goal`, `Plan`, `Feedback`, `Compact`, `Permission`, labels/descriptions, built-in `/export` excluded), unknown include values are ignored and `include` type errors are `bad-request` | `autocomplete: true`; `session.autocomplete` lists stub `get_commands` rows as prompt template -> extension command -> skill with `[p]`/`[u]` source tags and `/name ` insert text, bare-name and full `skill:name` query matching, empty candidates for no match/whitespace, unknown session `not-found`, missing `sessionId` `bad-request`; v1.5.2: `hostCommands: true`, `include: ["commands"]` prepends the `compact` built-in and query `comp` returns it; omitted/unknown include stays v1.5.1 |
| Agent Teams and tool results (v1.6) | `agentTeams: true`; root `sessions.open.team` `TeamState` (omitted for sessions without state), full-replacement non-alert `team` events on wire-state change, child/gated capability omission; tool result metadata-only `attachments`, `outputTruncated`/`outputSize` at the 262144-character cap with in-text marker, and `error.reason` fallback for failed results | `agentTeams: false`; no team fields/events; unchanged generic tool result rendering (additive fields ignored/absent) |
| Host commands and plans (v1.5.2) | `hostCommands: true`; `session.command` `/plan` and `/compact` matched success texts, `/code-review`/`deploy` unmatched without side effects, `/export` matched refusal without running the handler, scripted command error result, unknown session `not-found`, empty line `bad-request`; plan-review interaction carries `detailFormat: "markdown"` and answers normally; `capabilities: { hostCommands: false }` keeps include skill-only and gates `session.command` | `hostCommands: true`; `session.command` `/compact` returns the token-count success text, `/deploy` unmatched, unknown session `not-found`, empty line `bad-request`; `STUB_PI_COMPACT_ERROR` maps to a matched command error with Pi's text; no plan-mode tool exists on Pi |
| Queue and steer follow-ups (v1.6.1) | `queue: true`, `steer: true`; running prompts with `delivery` return `queued: true` with the active `runId` and future `userItemId`, start no new run at acceptance, and the fixture's durable `user/message` publishes the item with that id (steer in the same run, queued after `turn/start` as a new run); `session.stop` clears the inbox and pending items never appear; a prompt without `delivery` still returns `busy` | `queue: true`, `steer: true`; `prompt` with `streamingBehavior` returns `queued: true` with the active `runId` and future `userItemId`; queued and steered user items appear later with that id in the same run; `session.stop` clears the queue before abort and discarded items never appear |

Every error assertion uses a frozen code (`unauthorized`, `not-supported`, `not-found`, `busy`, `bad-request`, `interaction-closed`, `workspace-invalid`, `upload-failed`).

## Notes / known boundaries

- DSH applies allowed-root checks lexically and delegates realpath policy to DSH's `directoryPickerController`; the fake picker reports the resolved path, so the resolved-path boundary check is exercised (a symlink leaving the roots is rejected with `workspace-invalid`).
- DSH forwards only the HTTP rate limit and loopback switches from host config; login lockout uses shared defaults (5 failures, 30 s) and is asserted without waiting. Pi passes explicit lockout options and a controllable clock for its unlock check.
- No real prompt, user DSH/Pi configuration or real PIN is used; fake-host noise stays in memory per test and nothing is written under the repository.
