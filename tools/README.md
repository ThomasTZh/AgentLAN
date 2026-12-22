# Verification tools (`tools/`)

Part of [AgentLAN](../README.md) · [Documentation](../docs/README.md)

Test-only helpers for the [conformance suite](../tests/conformance/README.md) and host tests; nothing here runs in a released host.

| Path | Purpose |
| --- | --- |
| `protocol-client.mjs` | Node client: HTTP info/login/logout, multipart upload, upgrade probe, WebSocket JSONL client. |
| `fixtures/fake-dsh-services.mjs` | Fake `DshServices` seam: in-memory sessions, temp workspace, scripted prompt markers, approval/question helpers, skill and host-command catalogs (`setSkills`/`setCommands`, `listCommands`/`executeCommand`). |
| `fixtures/stub-pi.mjs` | Stub `pi --mode rpc` child: control/prompt/abort/compact/model/thinking/session commands, normalized events; never loads a model. `STUB_PI_COMMANDS` supplies `get_commands` rows; `STUB_PI_COMPACT_ERROR`/`STUB_PI_COMPACT_RESULT` script the `compact` RPC outcome. |

Node built-ins only. Commands: [docs/testing.md](../docs/testing.md). Original code; MIT (see [LICENSE](../LICENSE)).
