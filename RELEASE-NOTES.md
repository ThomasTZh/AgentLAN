# AgentLAN v1.4

AgentLAN is a phone app for following and answering conversations with AI
assistants that run on your own computer. Everything stays on your home
network: the phone shares the same live conversation as the computer, for the
DSH and Pi harnesses.

## Release assets

- `AgentLAN-v1.4.apk` — signed Android app, package `dev.agentlan.mobile`,
  version 1.4 (`versionCode` 6), minSdk 29, targetSdk 36, 32,528,090 bytes.
- `AgentLAN-v1.4.apk.sha256` — SHA-256 checksum for the APK.

APK SHA-256: `dc7971d2deca47c2aacab99b150a958b804f1673b1242daf90e7bdeb9b5910df`
Signing certificate SHA-256: `ff761f6032de70378fd7c7fc0b56e1bc1d1efa3cd6871b2907d08ad5c324ee63`

The APK is signed with the same release key as v1.3, v1.2, v1.1 and v1.0, so
v1.4 installs as a normal update over any of them and keeps saved connections,
PINs, drafts, cache and settings. Verify a download with
`sha256sum -c AgentLAN-v1.4.apk.sha256` or by comparing the hash above.

## What is new in 1.4

- **Whole-app text size.** Settings > Appearance now has a `Text size` section
  with `Small` (the current default), `Normal` and `Large`, plus a live
  preview. Text across the app (chat, Markdown and code, lists, settings
  labels, dialogs and controls) scales as soon as you choose, stays set after
  a restart, and leaves spacing and 48 dp touch targets unchanged.
- **Chat scrolling and Jump to latest.** A chat still opens at the bottom and
  stays pinned while content grows, including thinking, tool calls and Work
  details. When you scroll up, new content never moves the view. The
  `Jump to latest` control is now an icon-only down arrow in a round button
  that appears once you are about half a screen from the bottom, whether or
  not new content has arrived; tapping it, or sending a prompt, returns to the
  latest.
- **Chat above the keyboard.** With the keyboard open, the newest content and
  a long newest reply lift above the composer, so you see the end of the reply
  instead of its beginning. A floating or hardware keyboard that does not
  report an input inset leaves the layout in place.
- **DSH launch reliability.** A DSH launch failure caused outside AgentLAN by
  a local model router left on port 8080 is handled: the router manager now
  keeps and adopts a live router instead of losing its tracking file, and the
  DSH helper installer validates the DSH profile before and after editing with
  a backup and rollback. A new diagnostic
  (`node hosts/dsh/scripts/dsh-launch-diag.mjs`) reports launch problems and
  recovery steps.

## Notes

- **Update the host after installing.** The host-side v1.4 changes (the DSH
  helper activation guard, installer validation/rollback and launch
  diagnostic) load after a reload: run
  `bash hosts/dsh/scripts/install-into-profile.sh`; it never restarts DSH, so
  restart `dsh web` only if the helper does not return (a restart ends active
  DSH sessions). Pi has no v1.4 host change; its earlier host code loads after
  `hosts/pi/scripts/stop.sh` then `serve.sh`. The local-ai router-state fix is
  installed with `python3 scripts/deploy-integration.py install` and checked
  with `verify`; if port 8080 is already held by an orphaned router, recover
  in a normal terminal with `ss -ltnp 'sport = :8080'` and `fuser -k 8080/tcp`
  before relaunching DSH. See
  [docs/install.md](docs/install.md#if-dsh-does-not-start).
- **Verification scope.** Device checks ran on the ASUS Android 15 testing
  phone only; the daily phone was unavailable. The debug build was
  device-verified; the signed release APK is built from the same source and
  verified by signature, `zipalign`, badging and launcher-layer checks. No
  local or cloud model was loaded and no prompt was sent to a live host.
  Details are in [docs/testing.md](docs/testing.md) section 5.1 and
  [docs/verification/](docs/verification/).
- **Known limits.** The half-viewport threshold is approximate only for
  never-composed rows; the floating arrow can overlap part of the newest
  visible row near the bottom; keyboard lift depends on the keyboard reporting
  an input inset (only Gboard was tested); wide Markdown tables scroll
  horizontally at Large. The phone and computer need the same trusted local
  network (no TLS, cloud, accounts or telemetry).
- **Licence:** MIT for the original AgentLAN files (see `LICENSE`);
  third-party notices are in `THIRD_PARTY.md`. The release signing key is held
  separately and is not distributed.
- **Earlier releases preserved:** the v1.0, v1.1, v1.2 and v1.3 releases, tags,
  artifacts and source trees remain unchanged; v1.4 is a normal update on the
  same repository with no history rewritten.
