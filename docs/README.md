# AgentLAN documentation

AgentLAN is one local-network-only Android chat app for the DSH and Pi
harnesses. These documents are the source of truth for the product, the wire
contract and the development workflow.

| Document | What it covers |
| --- | --- |
| [Product brief](product-brief.md) | Settled v1 product decisions: what AgentLAN is, how it behaves for the user, non-goals, platform and testing policy. |
| [Theme tokens](theme.md) | Corrected dark and light colour tokens, WCAG contrast ratios and the mapping to the Material 3 colour scheme. |
| [Host protocol v1](host-protocol.md) | Frozen v1 wire contract between the app, loopback desktop pages and every host: discovery, pairing, auth, HTTP API, WebSocket commands, data objects, events, adapter contract and conformance list. |
| [Install and run](install.md) | Reproduction environment, install/run/uninstall for the hosts and the Android app, DSH and Pi host setup, the Pi launcher, pairing and first start. |
| [Adding a harness](adding-harnesses.md) | How to add a new harness adapter: protocol summary, capability flags, normalized events, auth/discovery/upload/interaction handling, server options, tests and the "not supported yet" behavior. |
| [Security](security.md) | Trust model, LAN guard, PIN and sessions, rate limits, uploads and workspace boundaries, logging, residual risks and operator guidance. |
| [Testing](testing.md) | Test policy, commands for every suite, coverage map, verified results, device checks and artifact hygiene. |
| [Verification screenshots](verification/README.md) | Sanitised v1.0 device screenshots of the dark and light theme and the monochrome launcher icon, with measured values. |
| [Third-party notices](../THIRD_PARTY.md) | Attribution and licences for Pi, Android libraries, the Gradle wrapper and other third-party components. |
| [License](../LICENSE) | MIT licence for the original AgentLAN files (third-party exceptions are listed in THIRD_PARTY.md). |
| [README](../README.md) | Product overview, features, non-goals, install/run, verification results and documentation map. |

## Suggested reading order

- **Using AgentLAN on a phone:** [README](../README.md) then
  [Install and run](install.md).
- **Writing or reviewing a host adapter:** [Host protocol v1](host-protocol.md),
  [Adding a harness](adding-harnesses.md) and
  [`hosts/shared/README.md`](../hosts/shared/README.md).
- **Reviewing security:** [Security](security.md) and the frozen requirements
  in [Host protocol v1](host-protocol.md) sections 4 and 5.
- **Building and verifying changes:** [Testing](testing.md) and
  [Install and run](install.md).
- **Checking the dark and light colours or the monochrome launcher icon:**
  [Theme tokens](theme.md), [verification screenshots](verification/README.md)
  and [icon provenance](../assets/icon/README.md).

If two documents disagree: the [host protocol](host-protocol.md) governs wire
mechanics, the [product brief](product-brief.md) governs user-visible
behavior, and the executable contract lives in
[`hosts/shared`](../hosts/shared) with
[`hosts/shared/test/contract.test.js`](../hosts/shared/test/contract.test.js)
checking that code and documents stay in sync.
