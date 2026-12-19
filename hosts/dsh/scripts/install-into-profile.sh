#!/usr/bin/env bash
# Link the AgentLAN DSH host plugin into a DSH profile.
#
# This writes outside the workspace ($DSH_HOME) and intentionally does NOT
# restart `dsh web`: a restart ends the current DSH sessions. The web profile
# uses `patchReload: live`, so the running host may pick the plugin row up
# immediately; otherwise it activates on the next `dsh --profile web` start.
set -euo pipefail

SOURCE="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
DSH_HOME_DIR="${DSH_HOME:-$HOME/.dsh}"
PROFILE="${DSH_PROFILE:-web}"
PROFILE_DIR="$DSH_HOME_DIR/profiles/$PROFILE"
LINK="$DSH_HOME_DIR/local-plugins/agentlan-dsh-host"

if [[ ! -d "$PROFILE_DIR" ]]; then
  echo "profile directory not found: $PROFILE_DIR" >&2
  exit 1
fi

mkdir -p "$DSH_HOME_DIR/local-plugins"
ln -sfn "$SOURCE" "$LINK"
echo "linked $LINK -> $SOURCE"

(cd "$PROFILE_DIR" && pnpm add -w "link:$LINK")

PROFILE_DIR="$PROFILE_DIR" node --input-type=module <<'NODE'
import { readFileSync, writeFileSync } from 'node:fs';
const file = `${process.env.PROFILE_DIR}/cordis.patch.yml`;
let text = '';
try {
  text = readFileSync(file, 'utf8');
} catch {
  text = '';
}
if (text.includes('agentlan-dsh-host')) {
  console.log('agentlan-dsh-host insert already present in cordis.patch.yml');
} else {
  const block = `\n# AgentLAN DSH host: exposes DSH sessions to the AgentLAN Android app on port 3083\n- insert:\n    - id: agentlan-dsh-host\n      name: '@agentlan/dsh-host'\n      config:\n        port: 3083\n`;
  writeFileSync(file, `${text}${block}`);
  console.log('added agentlan-dsh-host insert to cordis.patch.yml');
}
NODE

echo
echo "The running dsh web may pick the row up through live patch reload."
echo "If it does not, the helper activates the next time 'dsh --profile web' starts."
echo "Verify from this computer:"
echo "  curl -s http://127.0.0.1:3083/agentlan/v1/info"
echo "  open http://127.0.0.1:3083/pair   # loopback pairing page (shows the PIN)"
echo "The PIN is stored in ${HOME}/.config/agentlan/dsh/pin (mode 0600)."
