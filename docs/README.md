# AgentLAN documentation

AgentLAN is one local-network-only Android chat app for the DSH and Pi
harnesses. These documents are the source of truth for the product, the wire
contract and the development workflow.

| Document | What it covers |
| --- | --- |
| [Release notes](../RELEASE-NOTES.md) | Concise public notes for the current v1.2 release: assets, checksum, what changed and limitations. |
| [Product brief](product-brief.md) | Settled v1 product decisions and the settled v1.1 and v1.2 additions: what AgentLAN is, how it behaves for the user, non-goals, platform and testing policy. |
| [Theme tokens](theme.md) | v1.0 dark and light colour token record, WCAG contrast ratios and the mapping to the Material 3 colour scheme; section 7 records the current v1.2 element-to-colour mappings (assistant prose, ticks, Work details headers). |
| [v1.1 interaction specification](v1.1-interaction-spec.md) | v1.1 source of truth for the token set and interaction: exact colour palette and neutral surfaces, work-details presentation and settings, symbol-only chat actions, nearby-device permission UX, background shutdown UX and the per-model thinking contract. The v1.2 changes supersede its assistant-prose Success colour and Work details status header; the tokens are unchanged. |
| [Host protocol v1](host-protocol.md) | Frozen v1 wire contract between the app, loopback desktop pages and every host: discovery, pairing, auth, HTTP API, WebSocket commands, data objects (including per-model thinking fields, the live `catalog` event and user-item `turn` timing), events including delivery ticks, adapter contract and conformance list. |
| [Install and run](install.md) | Reproduction environment, install/run/uninstall for the hosts and the Android app, DSH and Pi host setup, the Pi launcher, first-run nearby permission, pairing, discovery diagnostics and the refused-connection troubleshooting. |
| [Adding a harness](adding-harnesses.md) | How to add a new harness adapter: protocol summary, capability flags, per-model thinking, catalog refresh, turn timing, delivery ticks, normalized events, auth/discovery/upload/interaction handling, server options, tests and the "not supported yet" behavior. |
| [Security](security.md) | Trust model, LAN guard, PIN and sessions, nearby-device permission, rate limits, uploads and workspace boundaries, logging, background-stop and notification rules, residual risks and operator guidance. |
| [Testing](testing.md) | Test policy, commands for every suite, coverage map, v1.2 verified results, device checks and artifact hygiene. |
| [Verification screenshots](verification/README.md) | Sanitised v1.2 device screenshots of complete Markdown, assistant text colours, delivery ticks, dynamic thinking, Work details headers, permission states and settings, plus the v1.2 App info capture and the retained monochrome icon checks, with measured values. |
| [Third-party notices](../THIRD_PARTY.md) | Attribution and licences for Pi, Android libraries, the Gradle wrapper and other third-party components. |
| [License](../LICENSE) | MIT licence for the original AgentLAN files (third-party exceptions are listed in THIRD_PARTY.md). |
| [README](../README.md) | Product overview, features, non-goals, install/run, verification results and documentation map. |

## Suggested reading order

- **Using AgentLAN on a phone:** [README](../README.md),
  [Release notes](../RELEASE-NOTES.md) then [Install and run](install.md).
- **Writing or reviewing a host adapter:** [Host protocol v1](host-protocol.md),
  [Adding a harness](adding-harnesses.md) and
  [`hosts/shared/README.md`](../hosts/shared/README.md).
- **Reviewing security:** [Security](security.md) and the frozen requirements
  in [Host protocol v1](host-protocol.md) sections 4 and 5.
- **Building and verifying changes:** [Testing](testing.md) and
  [Install and run](install.md).
- **Checking the v1.2 colours, Markdown, ticks, Work details headers or
  thinking levels:** [Product brief](product-brief.md) section 19,
  [Theme tokens](theme.md) section 7,
  [verification screenshots](verification/README.md) and
  [icon provenance](../assets/icon/README.md).
- **Checking the v1.1 token set and interaction contract:**
  [v1.1 interaction specification](v1.1-interaction-spec.md), then
  [Theme tokens](theme.md) (v1.0 record).

If two documents disagree: the [host protocol](host-protocol.md) governs wire
mechanics, the [product brief](product-brief.md) governs user-visible
behavior, and the executable contract lives in
[`hosts/shared`](../hosts/shared) with
[`hosts/shared/test/contract.test.js`](../hosts/shared/test/contract.test.js)
checking that code and documents stay in sync.
