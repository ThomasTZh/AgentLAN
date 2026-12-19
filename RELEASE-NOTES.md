# AgentLAN v1.2

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.2.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.2 (`versionCode` 4), minSdk 29, targetSdk 36, 32,364,246 bytes.
- `AgentLAN-v1.2.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `27f3b5b26be0ffaa71f276e8eb461333dce6dc284ef80f3063f4ac15d2a722ad`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.1 and v1.0, so v1.2 installs
as a normal update over either version and keeps saved connections, PINs,
drafts, cache and settings. Verify a download with
`sha256sum -c AgentLAN-v1.2.apk.sha256` or by comparing the hash above.

## What is new in 1.2

- **Neutral assistant text.** Assistant messages are body text (`#202124`
  light / `#E8EAED` dark) instead of green; green stays for real status markers
  such as Connected and the Read tick.
- **Complete Markdown.** Chats render GitHub-style tables with column alignment
  and horizontal scrolling, nested and task lists, blockquotes, headings,
  horizontal rules, strikethrough, inline code, links, autolinks and fenced code
  with syntax colours, line numbers and Copy code.
- **Sent and read ticks.** One check (Sent), two checks (Read) and an
  exclamation (Delivery failed) are drawn inside the user bubble. Pi/local
  hosts report the exact prefill boundaries: Sent when the message reaches the
  model after loading, Read when prefill ends and the model starts thinking,
  calling a tool or answering. DSH/cloud does not expose the prefill boundary,
  so Sent is emitted when the request is sent and Read at the first output.
  Ticks never downgrade, and a restored chat shows only delivery state the host
  can rebuild.
- **DSH-style Work details headers.** While a turn runs, the single Work
  details header shows a live activity title (`Analyzing the request`, `Running
  commands`, `Reading files`, ...). When it finishes it shows `Completed in 17
  seconds` from the host's real turn timing, including after reopening the
  chat; stopped and failed turns show `Stopped` or `Failed` without a duration.
  Only the live running header is Accent.
- **Model-driven thinking levels.** Hosts publish each model's current levels
  from the harness runtime. The Thinking picker lists only the selected model's
  levels, keeps arbitrary labels and order, refreshes when the host catalog
  changes without reconnecting, and hides the chip for a model with no levels.
  DeepSeek Flash's four levels (Off, Low, High, Max) are whatever the runtime
  advertises, not a hardcoded set.
- **Reliable host connections after updates.** The DSH installer now links the
  helper and its shared toolkit together, so a running DSH's live reload
  replaces both instead of leaving the helper enabled with no listener. The
  install guide has a new "The host refused the connection" troubleshooting
  section. The AgentLAN Pi host (7691) must be running; the old dsh-mobile and
  pi-mobile servers are separate services and do not serve AgentLAN.
- **Faster and steadier.** DSH chat opens are up to ~99% faster on the host
  (large histories 56–65% faster), and the app's first open of a 1997-item chat
  is 41% faster with JSON decoding off the main thread. Returning to the app
  after being offline reconnects about 4× faster. Duplicate list loads and chat
  opens are removed, repeated Markdown parsing is cached, and cold start
  initialises only what it needs.
- **Version 1.2** (`versionName` 1.2, `versionCode` 4) with updated
  documentation, verification screenshots and the signed release build.

## Notes

- **Restart or reload the host after updating.** Host-side v1.2 changes (DSH
  delivery ticks, durable turn timing, the runtime thinking catalog and the
  v1.1 mDNS binding) load only when the host code reloads. For DSH run
  `bash hosts/dsh/scripts/install-into-profile.sh`; it links both packages and
  triggers a live reload, and never restarts DSH. Restart `dsh web` once only
  if the helper does not return (this ends active DSH sessions). For Pi run
  `hosts/pi/scripts/stop.sh` then `serve.sh`, or use the AgentLAN Pi launcher.
  If the phone says "The host refused the connection", nothing is listening at
  the saved address and port: start or repair the AgentLAN host and tap Retry;
  a still-valid saved PIN needs no re-entry.
- **Verification scope.** Device checks ran on the ASUS Android 15 testing
  phone; the daily phone was unavailable. Live DSH and Pi hosts were connected
  and real chats opened read-only with no model loaded; ticks, synthetic
  thinking models and live/stopped/failed Work details were exercised against
  protocol-faithful fixture hosts. The first-run nearby permission rationale
  was covered by automated tests rather than re-run, and a rendered Markdown
  link was not tapped. Details are in `docs/testing.md` and
  `docs/verification/`.
- **Known limits.** DSH `sessions.list` still takes about 1.4–1.6 s for a large
  catalog (the cached list shows immediately); a cold open of a very large DSH
  chat is still about 1.8 s; scrolling jank is comparable to v1.1 within device
  noise; DSH does not reproduce its separate duration row or per-step counts;
  the phone and computer need the same trusted local network (no TLS, cloud,
  accounts or telemetry).
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0 and v1.1 releases, tags, artifacts
  and source trees remain unchanged; v1.2 is a normal update on the same
  repository with no history rewritten.
