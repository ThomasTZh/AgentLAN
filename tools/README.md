# Verification tools (`tools/`)

Original test helpers used by the host conformance suite in `tests/conformance/`
and by the host tests. Nothing here runs as part of a released host; these
files are only loaded by tests.

| Path | Purpose |
| --- | --- |
| `protocol-client.mjs` | Small Node protocol client: HTTP info/login/logout, multipart upload, raw upgrade probe, and a WebSocket JSONL client with hello, command correlation and an event queue. |
| `fixtures/fake-dsh-services.mjs` | Independent fake `DshServices` seam for the DSH host: in-memory sessions plus a temporary workspace tree, scripted prompt markers, and approval/question request helpers. |
| `fixtures/stub-pi.mjs` | Stub `pi --mode rpc` child: responds to control, prompt, abort, model/thinking and session commands and streams normalized events. Never loads a model. |

These helpers use only Node.js built-ins and have no third-party dependencies.
See [tests/conformance/README.md](../tests/conformance/README.md) for how the
suite wires them into the real hosts, and [docs/testing.md](../docs/testing.md)
for all test commands.

Original code; MIT-licensed with AgentLAN (see [LICENSE](../LICENSE)).
