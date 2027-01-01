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
# restart `dsh web`: a restart ends the current DSH sessions. It selects
# @agentlan/dsh-host as a normal DSH profile bundle so the DSH plugin switch
# loads/unloads port 3083, removes any legacy manual profile-patch insert, and
# refreshes a marker comment in the profile patch so a running DSH reconciles
# the profile and reloads the helper.
#
# DSH 0.4 notes: profile structure and `--dump-config` validation are
# unchanged; DSH 0.4 HMR watches the profile patch/manifest and linked module
# targets automatically (`patchReload` is a legacy field). DSH 0.4 requires
# Node ^24.22.3 || >=26.13.1 and evaluates the plugin's engines.dsh range in
# its compatibility preflight. DSH 0.4 upgrades workspace storage to v3 and
# sessions to v4; do not downgrade DSH after the first 0.4 start without
# restoring pre-0.4 backups.
#
# Installing must never leave DSH unable to start. The profile files are
# validated (YAML when a parser is available, and DSH's own boot-free
# `--dump-config`) and written atomically with backups; if validation fails,
# the previous files are restored. Set AGENTLAN_SKIP_DSH_VALIDATE=1 to skip the
# DSH CLI check (for example a DSH without --dump-config) or
# AGENTLAN_DSH_BIN=/path/to/dsh to choose the DSH command.
set -euo pipefail

SOURCE="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
SHARED_SOURCE="$(cd -- "$SOURCE/../shared" 2>/dev/null && pwd || true)"
DSH_HOME_DIR="${DSH_HOME:-$HOME/.dsh}"
PROFILE="${DSH_PROFILE:-web}"
PROFILE_DIR="$DSH_HOME_DIR/profiles/$PROFILE"
LINK="$DSH_HOME_DIR/local-plugins/agentlan-dsh-host"
DSH_BIN="${AGENTLAN_DSH_BIN:-dsh}"
SKIP_DSH_VALIDATE="${AGENTLAN_SKIP_DSH_VALIDATE:-0}"

if [[ ! -d "$PROFILE_DIR" ]]; then
  echo "profile directory not found: $PROFILE_DIR" >&2
  exit 1
fi
if [[ -z "$SHARED_SOURCE" || ! -f "$SHARED_SOURCE/package.json" ]]; then
  echo "shared toolkit not found next to hosts/dsh: $SOURCE/../shared" >&2
  exit 1
fi

# Check that DSH can parse the profile before changing anything in it. A
# broken profile is reported here instead of being made worse by an install.
PREVALIDATED=0
if [[ "$SKIP_DSH_VALIDATE" != "1" ]] && command -v "$DSH_BIN" >/dev/null 2>&1; then
  if ! profile_error=$(DSH_HOME="$DSH_HOME_DIR" "$DSH_BIN" --profile "$PROFILE" --dump-config 2>&1 >/dev/null); then
    printf 'DSH cannot parse the %s profile. The AgentLAN installer will not change it.\n' "$PROFILE" >&2
    printf '%s\n' "$profile_error" | tail -20 >&2
    printf "Fix DSH first (restore a backup of %s or inspect the profile), then re-run the installer.\n" \
      "$PROFILE_DIR/cordis.patch.yml" >&2
    exit 1
  fi
  echo "validated the existing DSH profile composition with: $DSH_BIN --profile $PROFILE --dump-config"
  PREVALIDATED=1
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

PROFILE_DIR="$PROFILE_DIR" PROFILE="$PROFILE" DSH_HOME_DIR="$DSH_HOME_DIR" DSH_BIN="$DSH_BIN" \
  SKIP_DSH_VALIDATE="$SKIP_DSH_VALIDATE" PREVALIDATED="$PREVALIDATED" \
  node "$SOURCE/scripts/configure-dsh-profile.mjs"

echo
echo "The running dsh web may pick the bundle and links up through live reload."
echo "The DSH Plugins page switch for @agentlan/dsh-host now controls port 3083."
echo "If it does not activate, the helper activates the next time 'dsh --profile web' starts."
echo "If DSH does not start, run the launch diagnostic:"
echo "  node $SOURCE/scripts/dsh-launch-diag.mjs"
echo "DSH 0.4: Node ^24.22.3 || >=26.13.1 and engines.dsh >=0.4.0-rc.2 <0.5.0 are required;"
echo "if DSH denies the plugin as incompatible, inspect 'dsh plugin --profile web version-exemptions'."
echo "Verify the helper from this computer:"
echo "  curl -s http://127.0.0.1:3083/agentlan/v1/info"
echo "  open http://127.0.0.1:3083/pair   # loopback pairing page (shows the PIN)"
echo "The PIN is stored in ${HOME}/.config/agentlan/dsh/pin (mode 0600)."
