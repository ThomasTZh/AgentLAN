# AgentLAN documentation

Part of [AgentLAN](../README.md)

AgentLAN is one local-network-only Android chat app for the DSH and Pi harnesses. These documents are the source of truth for the product, the wire contract and the development workflow. The latest public release is **v1.6.1**.

| Document | What it covers |
| --- | --- |
| [Release notes](../RELEASE-NOTES.md) | Current public v1.6.1 assets, checksum, what changed and notes |
| [Product brief](product-brief.md) | Settled v1 and v1.1-v1.6.1 decisions; v1.6.1 additions in section 26, v1.6 DSH 0.4 additions in 25, v1.5.2 in 24, v1.5.1 in 23, v1.5 in 22, v1.4 in 21, v1.3 in 20, v1.2 in 19 |
| [Theme tokens](theme.md) | v1.0 token record, WCAG ratios, Material 3 mapping; v1.2-v1.5.1 mappings in sections 7-11; v1.5.2, v1.6 and v1.6.1 control reuse with no new tokens (sections 12-14) |
| [v1.1 interaction specification](v1.1-interaction-spec.md) | v1.1 source of truth (palette, Work details, symbol-only actions, nearby permission UX, shutdown, per-model thinking); v1.4 supersedes Jump to latest, v1.5 revises ticks and bubbles, v1.5.1 adds composer autocomplete, code line numbers and expansion, v1.5.2 adds host-command autocomplete and plan Markdown rendering; v1.6 adds DSH 0.4 Agent Teams and generic tool cards per the product brief; v1.6.1 supersedes Work details grouping and the stop-before-send composer rule (product brief section 26) |
| [Host protocol v1](host-protocol.md) | Frozen wire contract: discovery, pairing, auth, HTTP API, WebSocket commands, data objects, events, adapter contract, conformance list; v1.6 adds `agentTeams`, `TeamState`, `team` and tool attachment/truncation fields; v1.6.1 adds `queue`/`steer` capabilities and `session.prompt` `delivery`/`queued` |
| [DSH 0.4 tool review](dsh-0.4-tools.md) | All 37 DSH 0.4.0-rc.2 tool packages, phone relevance, generic rendering and future candidates |
| [Install and run](install.md) | Environment (DSH 0.4, Node 24.22.3+ for the DSH host), install/run/uninstall, DSH launch diagnostics and recovery, Pi launcher, first-run permissions, pairing, discovery, refused-connection troubleshooting |
| [Adding a harness](adding-harnesses.md) | Adding an adapter: protocol, capabilities, thinking, catalog, timing, ticks, sandbox, agent updates, events, auth/upload/interaction handling, server options, tests and "not supported yet" |
| [Security](security.md) | Trust model, LAN guard, PIN and sessions, nearby permission, rate limits, uploads and workspace boundaries, logging, background stop, residual risks |
| [Testing](testing.md) | Policy, commands for every suite, coverage map, v1.6.1 verification (section 5.13), v1.6.0 verification (section 5.12), v1.5.2 results and device record (section 5.11; v1.5.1 record in 5.10), device checks and artifact hygiene |
| [Verification screenshots](verification/README.md) | Sanitised v1.6.1 screenshots, retained v1.6.0 set and v1.0 icon checks; earlier sets in repository history |
| [Third-party notices](../THIRD_PARTY.md) | Attribution and licences for Pi, Android libraries, the Gradle wrapper and other components |
| [License](../LICENSE) | MIT licence for original AgentLAN files (third-party exceptions in THIRD_PARTY.md) |
| [README](../README.md) | Product overview, features, non-goals, install/run, verification and documentation map |

## Suggested reading order

| Goal | Start with |
| --- | --- |
| Using AgentLAN on a phone | [README](../README.md), [Release notes](../RELEASE-NOTES.md), [Install and run](install.md) |
| Writing or reviewing a host adapter | [Host protocol v1](host-protocol.md), [Adding a harness](adding-harnesses.md), [hosts/shared README](../hosts/shared/README.md) |
| Reviewing security | [Security](security.md), host protocol sections 4-5 |
| Building and verifying | [Testing](testing.md), [Install and run](install.md) |
| Checking v1.6.1 changes (current release) | [Release notes](../RELEASE-NOTES.md), [Product brief](product-brief.md) section 26, [Theme tokens](theme.md) section 14, [Testing](testing.md) section 5.13, [Verification screenshots](verification/README.md), host protocol sections 7, 9.9, 9.10, 10.4, 10.5 and 14, host READMEs |
| Checking v1.6.0 changes (previous release) | [Product brief](product-brief.md) section 25, [DSH 0.4 tool review](dsh-0.4-tools.md), [Testing](testing.md) section 5.12, [Verification screenshots](verification/README.md), host protocol sections 8.4, 8.11, 9.4, 10.10 and 14, host READMEs |
| Checking v1.5.2 changes | [Product brief](product-brief.md) section 24, [Theme tokens](theme.md) section 12, [Testing](testing.md) section 5.11, [Verification history](verification/README.md#history), host protocol sections 7, 8.4, 8.6, 8.10, 9.13, 9.18 and 14, host READMEs |
| Checking v1.5.1 changes | [Product brief](product-brief.md) section 23, [Theme tokens](theme.md) section 11, [Testing](testing.md) section 5.10, [Verification history](verification/README.md#history), host protocol sections 7, 8.10 and 9.13-9.17, [Install and run](install.md), host READMEs |
| Checking v1.5 changes | [Product brief](product-brief.md) section 22, [Theme tokens](theme.md) section 10, [Testing](testing.md) section 5.9, [Verification history](verification/README.md#history), host protocol sections 5.5 and 8.6, [Install and run](install.md), host READMEs |
| Checking v1.4 changes | [Product brief](product-brief.md) section 21, [Theme tokens](theme.md) section 9, [Testing](testing.md) sections 5.1, 5.6, 5.7, [Verification history](verification/README.md#history), [Install and run](install.md#if-dsh-does-not-start), [hosts/dsh README](../hosts/dsh/README.md#dsh-launch-preflight-and-recovery) |
| Checking v1.3 and v1.2 changes | [Product brief](product-brief.md) sections 20-19, [Theme tokens](theme.md) sections 8-7, [Testing](testing.md) sections 5.2-5.3, [Verification history](verification/README.md#history) |
| Checking the v1.1 contract | [v1.1 interaction specification](v1.1-interaction-spec.md), then [Theme tokens](theme.md) (v1.0 record) |

If two documents disagree: the [host protocol](host-protocol.md) governs wire mechanics, the [product brief](product-brief.md) governs user-visible behaviour, and the executable contract lives in [`hosts/shared`](../hosts/shared) with [`hosts/shared/test/contract.test.js`](../hosts/shared/test/contract.test.js) checking that code and documents stay in sync.
