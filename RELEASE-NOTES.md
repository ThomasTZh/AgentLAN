# AgentLAN v1.5.1

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.5.1.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.5.1 (`versionCode` 8), minSdk 29, targetSdk 37, 32,839,382 bytes.
- `AgentLAN-v1.5.1.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `e7e794553877090e7badb6ebd63e14b91b7fc4e37e8a325abaaadc4e92b52d0f`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.5, v1.4, v1.3, v1.2, v1.1
and v1.0, so v1.5.1 installs as a normal update over any of them and keeps
saved connections, PINs, drafts, cache and settings. Verify a download with
`sha256sum -c AgentLAN-v1.5.1.apk.sha256` or by comparing the hash above.

## What is new in 1.5.1

- **Skills and commands autocomplete.** Typing `/` at the start of a composer
  message opens a candidate list from the active host. DSH lists its
  user-invocable skills; Pi lists prompt templates, extension commands and
  skills (a Pi skill inserts `/skill:<name> `). Names and descriptions keep the
  host's order, typing after `/` filters them, and tapping a row or pressing
  ArrowUp/ArrowDown then Enter/Tab inserts the complete `/name ` text at the
  caret while keeping any text after it. Escape dismisses the list until the
  query changes. The list scrolls for long catalogs and shows `Searching…`,
  `No matching skills or commands`, `No skills or commands available` or
  `Autocomplete unavailable` when there is nothing to pick. Hosts that do not
  advertise the new `autocomplete` capability never show the menu, so v1.5 and
  earlier hosts keep working. DSH host commands (compact, plan, goal and so
  on) and Pi built-in TUI commands are not listed because a sent prompt cannot
  run them; tool-name completion and `@` references are not part of 1.5.1.
- **Code-block line numbers.** A code block with two or more logical lines now
  draws one row per source line, each with its own gutter number and
  highlighted code. A soft-wrapped line keeps its number on its first visual
  row and its continuation rows carry no number; a blank logical line keeps
  its full row and number, and double-digit numbers line up. `Copy code`
  still copies the exact source without numbers, and the gutter is excluded
  from text selection.
- **Composer without placeholder and long-input expansion.** An empty
  composer no longer shows a `Message` placeholder (edit mode still shows
  `Editing message` above the field). When the draft needs more than five
  visual rows, whether from newlines or soft wrapping, an `Expand` button
  appears above the composer; it grows the input to at most 75% of the space
  available to the input area, keeps Add/Send/Stop and the transcript in the
  window, and scrolls the input internally. `Collapse` returns to five rows
  and the button hides once the draft needs five rows or fewer. Expanding
  never makes the input shorter than the compact five-row height, including
  in a short window or with the keyboard open. Focus stays in the field
  across taps and the expanded state is saved per chat.
- **Work details on chat re-entry.** The rare loss of in-flight work details
  when leaving and re-entering a chat while an answer streams is fixed on the
  host side. Reopening a DSH chat carries the streaming thinking/answer rows
  and their attempt tracking across the history rebuild, so the rows stay in
  place and later chunks keep updating them; Pi already returned its live
  transcript and is unchanged. Tool rows are still rebuilt from the durable
  log.
- **Host and protocol updates.** The additive `autocomplete` capability (the
  23rd capability key) and `session.autocomplete` command (the 17th command)
  are documented in [docs/host-protocol.md](docs/host-protocol.md), the host
  READMEs and the harness guide, and both live hosts were reloaded for v1.5.1.
  DSH's re-entry fix covers the in-flight rows described above. Existing
  capabilities and commands are unchanged.

## Notes

- **Update the host after installing.** The v1.5.1 host changes (autocomplete,
  DSH re-entry work details) load after a reload or restart: for DSH run
  `bash hosts/dsh/scripts/install-into-profile.sh` (it never restarts DSH;
  restart `dsh web` once only if the helper does not return, which ends active
  DSH sessions); for Pi run `hosts/pi/scripts/stop.sh` then `serve.sh` (or the
  AgentLAN Pi launcher). A host still running older code shows no `/`
  autocomplete menu; an old DSH host can still lose in-flight work rows on
  chat re-entry.
- **Verification scope.** QA checks ran on the ASUS Android 15 testing phone;
  the daily Android 17 phone was not available to QA (the v1.5 Android 17
  local-network path was verified by the user on it and is unchanged in
  v1.5.1). Automated suites on the final source: Node 383 tests, 751 JVM tests
  in 64 classes, lint 0 errors (26 warnings, 2 hints) and the full instrumented
  suite `OK (274 tests)` in 29 classes on the ASUS. The debug build was
  device-verified; the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging, launcher-layer and checksum
  checks. No local or cloud model was loaded by the automated suites. Details
  are in [docs/testing.md](docs/testing.md) section 5.10 and
  [docs/verification/](docs/verification/).
- **Known limits.** The autocomplete menu lists only skills and commands a
  sent prompt can run (no DSH host commands, Pi built-in TUI commands, tool
  names or `@` references) and keeps the host's order. A DSH helper that
  starts or reloads after an attempt's stream began cannot recover that
  attempt's earlier text; the step appears when it settles and later steps
  stream live. In a window whose remaining input space is below the compact
  five-row height, the expanded composer stays at that compact height (it
  never shrinks). Code lines soft-wrap; the syntax lexer is small and unknown
  languages stay uncoloured. v1.5 limits are kept: isolated-DSH new-chat
  stall, floating arrows overlaying content, host-wide local downloads,
  half-viewport Jump-to-latest estimate, keyboard lift relying on
  `WindowInsets.ime` (Gboard only), wide Markdown tables at Large and the
  documented token exceptions (see [docs/testing.md](docs/testing.md) section
  5.9).
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1, v1.2, v1.3, v1.4 and v1.5
  releases, tags, artifacts and source trees remain unchanged; v1.5.1 is a
  normal update on the same repository with no history rewritten.
