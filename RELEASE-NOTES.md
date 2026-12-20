# AgentLAN v1.3

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.3.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.3 (`versionCode` 5), minSdk 29, targetSdk 36, 32,495,322 bytes.
- `AgentLAN-v1.3.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `597afcb2bec36cf2f8071772b305504f4b03a71ea6190bf0b33f89736371f2cf`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.2, v1.1 and v1.0, so v1.3
installs as a normal update over any of them and keeps saved connections, PINs,
drafts, cache and settings. Verify a download with
`sha256sum -c AgentLAN-v1.3.apk.sha256` or by comparing the hash above.

## What is new in 1.3

- **The keyboard no longer opens by itself when you return to the app.**
  Switching away and back, or Android recreating the screen, clears text-entry
  focus and hides the keyboard while the draft, chat-list search text and edit
  state are kept. Tapping the composer or the search field opens the keyboard
  again, and dialogs and sheets follow the same rule.
- **Chat scrolling behaves like ChatGPT and Gemini.** A chat opens at the
  newest message and stays pinned there while new content arrives or streams
  in, or when the keyboard opens or the screen rotates. Once you scroll up, new
  content never moves the view and the messages you are reading stay exactly
  in place. A small `Jump to latest` control appears over the bottom of the
  chat only when newer content arrived while you were scrolled up; tapping it
  goes to the latest, and it hides again at the bottom. Sending a prompt
  always jumps to the latest.
- **Chat action symbols are sized like text.** Copy, Edit and Retry glyphs
  under messages, notices and Work details are 16 dp; the composer's
  add-attachment, Send, Stop and remove-attachment glyphs are 18 dp. Every
  action keeps its 48 dp touch target, alignment, capability gating and
  accessibility label.
- **Sandbox permissions in Settings.** A new read-only `Sandbox permissions`
  section shows the active host's current policy: mode, approval, preset, the
  workspace root and the host's own labels. DSH reports its policy; a host
  with no sandbox layer (Pi) shows `Not supported by this host`. The section
  updates live when the host changes its policy, without reconnecting, and
  never offers editing: the app only displays what the host reports.
- **Subagent and Agent Teams updates as collapsed rows.** DSH subagent
  settlements, Agent Teams member reports and team creation cards now appear
  as collapsed, expandable rows inline in the main chat (title, short summary
  and status) instead of plain notice cards. Tapping a row expands the full
  durable text plus the team's `Members` roster and `Tasks` plan; `Copy
  notice` appears only while expanded. Rows start collapsed on history and
  reconnect, live updates arrive collapsed, and an expanded row stays open.
  Hosts without the capability keep the previous notice rendering.
- **Version 1.3** (`versionName` 1.3, `versionCode` 5) with updated
  documentation, verification screenshots and the signed release build.

## Notes

- **Restart or reload the host after updating.** Host-side v1.3 changes (the
  DSH helper's read-only sandbox policy and subagent/Agent Teams update rows,
  and the shared toolkit's additive fields) load only when the host code
  reloads. For DSH run `bash hosts/dsh/scripts/install-into-profile.sh`; it
  links both packages and triggers a live reload, and never restarts DSH.
  Restart `dsh web` once only if the helper does not return (this ends active
  DSH sessions). For Pi run `hosts/pi/scripts/stop.sh` then `serve.sh`, or use
  the AgentLAN Pi launcher. Older hosts keep working: the chat keeps the plain
  notice fallback and the sandbox section shows `Not supported by this host`.
  If the phone says "The host refused the connection", nothing is listening at
  the saved address and port: start or repair the AgentLAN host and tap Retry;
  a still-valid saved PIN needs no re-entry.
- **Verification scope.** Device checks ran on the ASUS Android 15 testing
  phone only; the daily phone was unavailable. Real DSH and Pi hosts were
  connected and real chats opened read-only; sending, live updates, policy
  changes and the control states were exercised against protocol-faithful
  fixture hosts with no local or cloud model loaded. Streaming and the
  expandable-row edge cases were covered by the on-device instrumented tests.
  Details are in `docs/testing.md` and `docs/verification/`.
- **Known limits.** Sandbox permissions are display-only in v1.3: there is no
  edit command, and DSH reports file and approval policy only (no network
  field). Agent update rows show what the host folds from the main session's
  durable record; Agent Teams board state kept only in the plugin's own state
  files is not read, and a host without the capability shows plain notices.
  Expanding an update row at the very bottom can extend its body below the
  viewport; the next new content then shows `Jump to latest` until you scroll
  or collapse the row. The phone and computer need the same trusted local
  network (no TLS, cloud, accounts or telemetry).
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1 and v1.2 releases, tags,
  artifacts and source trees remain unchanged; v1.3 is a normal update on the
  same repository with no history rewritten.
