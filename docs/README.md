# AgentLAN documentation

AgentLAN is one local-network-only Android chat app for the DSH and Pi
harnesses. These documents are the source of truth for the product, the wire
contract and the development workflow.

| Document | What it covers |
| --- | --- |
| [Release notes](../RELEASE-NOTES.md) | Concise public notes for the current v1.5 release: assets, checksum and what changed. |
| [Product brief](product-brief.md) | Settled v1 product decisions and the settled v1.1, v1.2, v1.3, v1.4 and v1.5 additions: what AgentLAN is, how it behaves for the user, non-goals, platform and testing policy. |
| [Theme tokens](theme.md) | v1.0 dark and light colour token record, WCAG contrast ratios and the mapping to the Material 3 colour scheme; section 7 records the v1.2 element-to-colour mappings (assistant prose, ticks, Work details headers), section 8 the v1.3 mappings (agent update status tones, the Jump to latest pill), section 9 the v1.4 typography and control mappings (whole-app text sizes, the icon-only Jump to latest arrow, the text-size preview card) and section 10 the v1.5 mappings (green user bubble, always-visible ticks, black/white navigation arrows, separator, times). |
| [v1.1 interaction specification](v1.1-interaction-spec.md) | v1.1 source of truth for the token set and interaction: exact colour palette and neutral surfaces, work-details presentation and settings, symbol-only chat actions, nearby-device permission UX, background shutdown UX and the per-model thinking contract. The v1.2, v1.3, v1.4 and v1.5 changes supersede its assistant-prose Success colour, Work details status header, delivery ticks and Jump to latest control and add the read-only sandbox display, collapsed update rows, whole-app text sizes, the green user bubble, always-visible ticks and floating user-message navigation; the v1.1 token set is otherwise unchanged. |
| [Host protocol v1](host-protocol.md) | Frozen v1 wire contract between the app, loopback desktop pages and every host: discovery, pairing, auth, HTTP API, WebSocket commands, data objects (including per-model thinking fields, the live `catalog` event, user-item `turn` timing, the read-only `SandboxPolicy` and collapsed `agentUpdate` rows), events including delivery ticks, adapter contract and conformance list. |
| [Install and run](install.md) | Reproduction environment, install/run/uninstall for the hosts and the Android app, DSH and Pi host setup, DSH launch diagnostics and recovery, the Pi launcher, first-run local-network and nearby permission, pairing, discovery diagnostics, the refused-connection troubleshooting and the v1.5 app/host behaviour. |
| [Adding a harness](adding-harnesses.md) | How to add a new harness adapter: protocol summary, capability flags, per-model thinking, catalog refresh, turn timing, delivery ticks, the read-only sandbox policy, collapsed agent/team updates, normalized events, auth/discovery/upload/interaction handling, server options, tests and the "not supported yet" behavior. |
| [Security](security.md) | Trust model, LAN guard, PIN and sessions, nearby-device permission, rate limits, uploads and workspace boundaries, logging, background-stop and notification rules, residual risks and operator guidance. |
| [Testing](testing.md) | Test policy, commands for every suite, coverage map, v1.5 verified results, device checks and artifact hygiene. |
| [Verification screenshots](verification/README.md) | Sanitised v1.5 device screenshots of the fresh-install nearby prompt and Settings > Local network (Android 10-16 not-applicable state), the green user bubble with closer always-visible ticks, the local-file download confirmation, completion, duplicate/unicode/large, failure, invalid-link and unsupported-host states, the custom typed single-, multi-select and batched question sheets, plus the retained monochrome icon checks, with measured values. |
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
- **Checking the v1.5 Android 17 local-network flow, local-file downloads,
  custom typed question answers, new-chat defaults and connection fixes,
  Working state, viewed-chat notification dismissal, composer and `Think`,
  Agent Teams main-session work, green bubbles, ticks, arrows, separator,
  timestamps, the DSH banner or the Pi desktop page:** [Product brief](product-brief.md)
  section 22, [Theme tokens](theme.md) section 10,
  [testing](testing.md) section 5.9, [verification screenshots](verification/README.md),
  [host-protocol](host-protocol.md) sections 5.5 and 8.6 and
  [Install and run](install.md) and the host READMEs.
- **Checking the v1.4 whole-app text sizes, chat scroll and Jump to latest,
  keyboard lift or the DSH launch fix:** [Product brief](product-brief.md)
  section 21, [Theme tokens](theme.md) section 9,
  [testing](testing.md) section 5.1 and the v1.4 records in sections 5.6 and
  5.7, [verification history](verification/README.md#history) and the DSH launch
  notes in [Install and run](install.md#if-dsh-does-not-start) and
  [`hosts/dsh/README.md`](../hosts/dsh/README.md#dsh-launch-preflight-and-recovery).
- **Checking the v1.3 keyboard resume, action sizing, sandbox display or
  agent update rows:** [Product brief](product-brief.md) section 20,
  [Theme tokens](theme.md) section 8, and the v1.3 records in
  [testing](testing.md) section 5.2 and
  [verification history](verification/README.md#history).
- **Checking the v1.2 colours, Markdown, ticks, Work details headers or
  thinking levels:** [Product brief](product-brief.md) section 19,
  [Theme tokens](theme.md) section 7, and the v1.2 record in
  [testing](testing.md) section 5.3.
- **Checking the v1.1 token set and interaction contract:**
  [v1.1 interaction specification](v1.1-interaction-spec.md), then
  [Theme tokens](theme.md) (v1.0 record).

If two documents disagree: the [host protocol](host-protocol.md) governs wire
mechanics, the [product brief](product-brief.md) governs user-visible
behavior, and the executable contract lives in
[`hosts/shared`](../hosts/shared) with
[`hosts/shared/test/contract.test.js`](../hosts/shared/test/contract.test.js)
checking that code and documents stay in sync.
