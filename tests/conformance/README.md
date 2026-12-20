# Host conformance suite

Cross-host verification of the AgentLAN Host Protocol v1
(`docs/host-protocol.md`). The suite starts the real DSH and Pi hosts against
fake harness integrations and talks to them only over HTTP and WebSocket, the
same way the Android app and the loopback desktop pages do.

No real DSH, Pi, model or user configuration is involved. Every host runs on an
ephemeral loopback port with a temporary home/workspace/session directory and a
test-only PIN.

## Run

From the repository root (`AgentLAN/`):

```sh
node --test                                               # every host and conformance test
node --test tests/conformance/*.test.mjs                    # this suite only
node --test tests/conformance/dsh.test.mjs                 # one host file
node --test tests/conformance/pi.test.mjs
node --test tests/conformance/shared.test.mjs
```

The suite is discovered by the same `node --test` command that runs the host
unit suites, so the repository-wide pass covers everything. It is written for
`node:test` and has no dependencies beyond Node 22.

## Files

| Path | Purpose |
| --- | --- |
| `tools/protocol-client.mjs` | Small Node protocol client: HTTP info/login/logout, multipart upload, raw upgrade probe, WebSocket JSONL client with hello, command correlation, event queue and `waitFor`. |
| `tools/fixtures/fake-dsh-services.mjs` | Independent fake `DshServices` seam for the DSH host: in-memory sessions plus a real temporary workspace tree; scripted prompt markers and approval/question request helpers. |
| `tools/fixtures/stub-pi.mjs` | Stub `pi --mode rpc` child: responds to `get_state`/model/thinking/prompt/abort/set_model/set_thinking_level/set_session_name/extension_ui_response` and streams normalized events. Never loads a model. |
| `tests/conformance/support.mjs` | Starts the real hosts with the fixtures, PIN file/cookie helpers, deterministic fake `dgram` socket for mDNS, DNS record parser. |
| `tests/conformance/dsh.test.mjs` | DSH host checks (fake DSH services seam). |
| `tests/conformance/pi.test.mjs` | Pi host checks (stub Pi RPC child). |
| `tests/conformance/shared.test.mjs` | Private-LAN peer guard address policy shared by both hosts. |

## Fixture names

- **DSH**: `hosts/dsh` `createDshHost` over `createFakeDshServices()`.
  Prompt text markers: `[hold]` keeps a turn running; `[error]` ends a turn
  with an error; default streams text/thinking/tool events. Approval and
  question requests are injected with `fixture.requestApproval()` and
  `fixture.requestQuestion()`; answers settle through the AgentLAN
  `interactions.answer` command and are routed back to the request promise.
  The model/thinking catalog is mutable for refresh tests:
  `fixture.setModelCatalog()` replaces it, `fixture.emitCatalogChanged()`
  notifies the host's catalog-change hook, and `selectModel` emits a
  `model/selection` session event like DSH. The fixture also emulates DSH's
  read-only permission policy: `fixture.setSessionPermission()` records
  `permission/preset` + `sandbox/mode` + `approval/policy` events like
  `/permission` and `fixture.setPermissionDefaults()` changes the host default
  policy (then `emitCatalogChanged()` broadcasts the replacement).
- **Pi**: `hosts/pi` `PiHost` over the stub child (`piBinary: process.execPath`,
  `piArgsPrefix: [tools/fixtures/stub-pi.mjs]`). Prompt text markers: `HOLD`
  keeps the run active until `abort`, `CONFIRM` opens an `extension_ui_request`
  confirm dialog, `ERROR` ends with a failed assistant message; default
  streams thinking/text/a bash tool call/closing text. Session files are
  written only under the temporary `sessionDir` (and read back for
  `sessions.list`/`search`).
- **mDNS**: `installFakeDgram()` replaces `node:dgram.createSocket` with a
  recording socket so the host's real `startMdnsAdvertiser` wiring can be
  checked without multicast; restore in `finally`/`t.after`.

## Coverage map

| Requirement | DSH (`dsh.test.mjs`) | Pi (`pi.test.mjs`) |
| --- | --- | --- |
| Auth/PIN | `/info` shape, no-secret checks, wrong/numeric/malformed login, cookie attributes, WS/upload/logout cookie enforcement, hello-first, PIN file `0600`/dir `0700`, no PIN/token in logs | same |
| Hello / model catalogs | per-model `thinking` and `defaultThinking` (including a model with `thinking: []`), DeepSeek Flash mirrors runtime Off/Low/High/Max with names/order, top-level union for old clients, setModel keep/default/first/omit normalization, invalid per-model setThinking, setThinking on a no-level model rejected; live `catalog` refresh with an unseen model/novel levels, republished valid session summaries after catalog and selected-model changes, refreshed hello/info | reasoning models get the per-model Pi levels (thinkingLevelMap/explicit list or the global list) plus defaultThinking, non-reasoning models get `thinking: []`; model switch to/from a no-level model clears/defaults thinking; invalid setThinking rejected |
| Sandbox policy (v1.3) | `sandboxPolicy: true` in `/info`/`hello` with no policy object on `/info`; read-only `hello.sandbox` host default + preset list; per-session `sandbox` on list/search/open; a live permission switch republishes the opened summary and reaches alert copies; a host-default change broadcasts `catalog.sandbox` and a fresh `hello` shows it | `sandboxPolicy: false`; no `sandbox` on `/info`, `hello` or session summaries (clear unsupported state) |
| Agent updates (v1.3) | `agentUpdates: true`; historical `agent_teams_create` team card, Agent Teams member report and `subagent-settled` notice in `sessions.open`; live member report published as a `transcript` snapshot whose `notice` row carries `agentUpdate` with member/task/status/team/group/start and resolved child labels; reconnect reproduces identical rows | `agentUpdates: false`; no `agentUpdate` rows in `/info`, `hello` or opened transcripts (clear unsupported state) |
| Private-LAN rejection | host with `allowLoopback:false`: HTTP `/info`, `/login` and WS upgrade `403 unauthorized` | same |
| Rate limiting | HTTP limit `429` + `Retry-After`; login lockout by default limits (`429`, `remainingAttempts:0`, correct PIN refused while locked) | HTTP limit `429`; login lockout with explicit limits + clock advance and unlock |
| mDNS discovery | announcement PTR/SRV/TXT/A (version=1, harness=dsh, name, port, TTL 120), PTR/SRV/TXT queries, legacy unicast reply, unrelated/malformed ignored, TTL-0 goodbye, socket closed | same (harness=pi) |
| Uploads | auth, malformed multipart, missing sessionId/files, unknown session, image+file attachments, count/size `413 upload-failed`, capability gates (`images`/`files` off `403 not-supported`), upload ids in `session.prompt` | auth, malformed/missing/unknown, general file lands in workspace `.agentlan/uploads/<session>/` with `workspacePath`, image kind, limits, uploads in prompt + user item attachments |
| Workspace browse | `workspace.list`, default/nested/`~` browse, hidden+non-directory omission, outside-root entry filtering, outside/missing/non-folder `workspace-invalid`/`not-found`, symlink escape rejected via resolved listing path, `sessions.create` boundaries | same using the shared workspace browser; symlink entry/path realpath escapes rejected; known workspace grows from session history |
| Search | content match (`banana`), title match (`Release`), empty/too-long `bad-request`, limit, `sessions.list` filters/order/error params | content match (`Done.`), derived/explicit title match, rename then title search, delete |
| Session open / live subscriptions | snapshot (seeded transcript with durable `turn` timing, no pending/active), prompt live events, streaming/committed assistant with monotonic deltas, thinking, tool running/completed, DSH delivery ticks `sent`→`read` (cloud approximation) ordered after the user item and before first output, live user item `turn` running at `turn/start`, terminal run `endedAt` equal to `turn/end`, reopened `delivery` and completed `turn` blocks, terminal run ordering, event `sessionId` | snapshot, prompt live events, delivery ticks `sent`→`read` for the prompt item, monotonic item text, done items, live user item `turn` started at the run start, reopened transcript with completed `turn` timing |
| Busy rejection | second prompt while held `busy` "The chat is already working." without reaching services | same |
| Normalized events | run started/finished/stopped/error, assistant/thinking/tool items, terminal-after-done ordering, alert-only routing excludes non-alert events | same plus `delivery` and error transcript item |
| Interaction lifecycle | confirm approval requested → invalid answer `bad-request` → answer → resolved to requester+watcher → routed outcome `allowed-once`; late answer `interaction-closed`; unknown `not-found`; questions batch normalized and answered in DSH shape | confirm dialog via `extension_ui_request`: requested → invalid → answered → resolved → child gets `extension_ui_response` and run finishes with `Echo: decision:allowed`; late/unknown answers |
| Reconnect snapshots | new connection after disconnect: `sessions.open` pending interaction + active run + transcript; `alerts.watch` pending+activeRuns with session summaries; resolve after reconnect; pending clears | same |
| Commands/capability gates | `sessions.rename`/`pin`/`archive`/`setModel`/`setThinking` work; `sessions.delete` gated before validation; `editOf`/`retryOf` gated; unknown command/malformed frame errors | `sessions.rename`/`delete`/`setModel`/`setThinking` work; `sessions.pin`/`archive` gated before validation; `editOf`/`retryOf` gated; unknown command/malformed frame errors |

Every error assertion uses one of the frozen codes (`unauthorized`,
`not-supported`, `not-found`, `busy`, `bad-request`, `interaction-closed`,
`workspace-invalid`, `upload-failed`).

## Notes / known boundaries

- The DSH host applies allowed-root checks lexically and delegates realpath
  policy to DSH's `directoryPickerController`; the conformance fixture's fake
  picker reports the resolved folder path so the adapter's resolved-path
  boundary check is exercised (a symlink whose target leaves the roots is
  rejected with `workspace-invalid`).
- The DSH host only forwards the HTTP rate limit and loopback switches from
  host config; login lockout uses the shared defaults (5 failures, 30 s). The
  test asserts the lockout and does not wait 30 s. The Pi host passes explicit
  lockout options and a controllable clock for its unlock check.
- Tests never send a real prompt to a model, never touch the user's DSH/Pi
  configuration and never use a real PIN. Noise from the fake hosts is
  captured in memory per test; nothing is written under the repository.
