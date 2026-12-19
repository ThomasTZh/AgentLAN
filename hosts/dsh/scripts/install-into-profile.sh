#!/usr/bin/env bash
# Link the AgentLAN DSH host plugin and its shared toolkit into a DSH profile.
#
# DSH's live profile reload (HMR) watches the real directories behind linked
# packages in the profile's node_modules. The helper imports the shared toolkit
# from ../shared. If only hosts/dsh is linked, a live reload can re-import the
# helper against a cached older shared module and leave the helper inactive:
# the phone then sees "the host refused the connection". Link both packages so
# a reload replaces both together.
#
# This writes outside the workspace ($DSH_HOME) and intentionally does NOT
# restart `dsh web`: a restart ends the current DSH sessions. The web profile
# uses `patchReload: live`, and the script refreshes a marker comment in the
# profile patch so a running DSH reconciles the profile and reloads the helper.
set -euo pipefail

SOURCE="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
SHARED_SOURCE="$(cd -- "$SOURCE/../shared" 2>/dev/null && pwd || true)"
DSH_HOME_DIR="${DSH_HOME:-$HOME/.dsh}"
PROFILE="${DSH_PROFILE:-web}"
PROFILE_DIR="$DSH_HOME_DIR/profiles/$PROFILE"
LINK="$DSH_HOME_DIR/local-plugins/agentlan-dsh-host"

if [[ ! -d "$PROFILE_DIR" ]]; then
  echo "profile directory not found: $PROFILE_DIR" >&2
  exit 1
fi
if [[ -z "$SHARED_SOURCE" || ! -f "$SHARED_SOURCE/package.json" ]]; then
  echo "shared toolkit not found next to hosts/dsh: $SOURCE/../shared" >&2
  exit 1
fi

mkdir -p "$DSH_HOME_DIR/local-plugins"
ln -sfn "$SOURCE" "$LINK"
echo "linked $LINK -> $SOURCE"

(cd "$PROFILE_DIR" && pnpm add -w "link:$LINK")
(cd "$PROFILE_DIR" && pnpm add -w "link:$SHARED_SOURCE")
echo "linked @agentlan/host-shared from $SHARED_SOURCE"

# pnpm creates these links for `link:` dependencies. Create them explicitly as
# well so both real directories are always watched by DSH's profile reload,
# even if a profile lockfile or layout skipped one of them.
mkdir -p "$PROFILE_DIR/node_modules/@agentlan"
ln -sfn "$LINK" "$PROFILE_DIR/node_modules/@agentlan/dsh-host"
ln -sfn "$SHARED_SOURCE" "$PROFILE_DIR/node_modules/@agentlan/host-shared"

# DSH compares loaded modules with their file identity. A loaded shared module
# older than the last observation would be treated as current, so the next
# reconciliation would keep the stale code cached. Refresh those mtimes; the
# marker change below then makes the running DSH replace both module trees.
if [[ -d "$SHARED_SOURCE/src" ]]; then
  find "$SHARED_SOURCE/src" -type f -exec touch {} +
fi

PROFILE_DIR="$PROFILE_DIR" node --input-type=module <<'NODE'
import { readFileSync, writeFileSync } from 'node:fs';

const file = `${process.env.PROFILE_DIR}/cordis.patch.yml`;
let text = '';
try {
  text = readFileSync(file, 'utf8');
} catch {
  text = '';
}

let next = text;
if (text.includes('agentlan-dsh-host')) {
  console.log('agentlan-dsh-host insert already present in cordis.patch.yml');
} else {
  const block = `\n# AgentLAN DSH host: exposes DSH sessions to the AgentLAN Android app on port 3083\n- insert:\n    - id: agentlan-dsh-host\n      name: '@agentlan/dsh-host'\n      config:\n        port: 3083\n`;
  next = `${next}${block}`;
  console.log('added agentlan-dsh-host insert to cordis.patch.yml');
}

// The timestamp makes every run a real content change so DSH's live patch
// reload reconciles the profile even when the row was already present.
const marker = /^# AgentLAN DSH host links:.*$/m;
const line = `# AgentLAN DSH host links: @agentlan/dsh-host + @agentlan/host-shared (refresh ${new Date().toISOString()})`;
if (marker.test(next)) next = next.replace(marker, line);
else next = `${next}${next.endsWith('\n') ? '' : '\n'}\n${line}\n`;

if (next !== text) {
  writeFileSync(file, next);
  console.log('updated the live-reload marker in cordis.patch.yml');
}
NODE

echo
echo "The running dsh web may pick the links up through live patch reload."
echo "If it does not, the helper activates the next time 'dsh --profile web' starts."
echo "Verify from this computer:"
echo "  curl -s http://127.0.0.1:3083/agentlan/v1/info"
echo "  open http://127.0.0.1:3083/pair   # loopback pairing page (shows the PIN)"
echo "The PIN is stored in ${HOME}/.config/agentlan/dsh/pin (mode 0600)."
