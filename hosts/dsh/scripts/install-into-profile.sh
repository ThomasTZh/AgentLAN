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
#
# Installing must never leave DSH unable to start. The profile patch edit is
# therefore validated (YAML when a parser is available, and DSH's own boot-free
# `--dump-config`) and written atomically with a backup; if validation fails,
# the previous patch is restored. Set AGENTLAN_SKIP_DSH_VALIDATE=1 to skip the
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
  SKIP_DSH_VALIDATE="$SKIP_DSH_VALIDATE" PREVALIDATED="$PREVALIDATED" node --input-type=module <<'NODE'
import { createRequire } from 'node:module';
import { spawnSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { readFileSync, renameSync, rmSync, statSync, unlinkSync, writeFileSync } from 'node:fs';
import { basename, dirname, join } from 'node:path';

const profileDir = process.env.PROFILE_DIR;
const profile = process.env.PROFILE;
const dshHome = process.env.DSH_HOME_DIR;
const dshBin = process.env.DSH_BIN;
const skipDshValidate = process.env.SKIP_DSH_VALIDATE === '1';
const file = join(profileDir, 'cordis.patch.yml');

const ID_ROW = /^\s+- id:\s*agentlan-dsh-host\s*$/gm;
const NAME_ROW = /^\s+name:\s*['"]?@agentlan\/dsh-host['"]?\s*$/gm;
const MARKER = /^# AgentLAN DSH host links:.*$/gm;

function count(text, pattern) {
  return text.match(pattern)?.length ?? 0;
}

function readPatch() {
  try {
    return readFileSync(file, 'utf8');
  } catch (error) {
    if (error?.code === 'ENOENT') return null;
    throw error;
  }
}

function modeOf(path) {
  try {
    return statSync(path).mode & 0o777;
  } catch {
    return 0o600;
  }
}

function atomicWrite(content, mode) {
  const temporary = join(dirname(file), `.${basename(file)}.agentlan-${process.pid}-${randomUUID()}.tmp`);
  try {
    writeFileSync(temporary, content, { mode });
    renameSync(temporary, file);
  } finally {
    rmSync(temporary, { force: true });
  }
}

function loadYaml() {
  try {
    const require = createRequire(join(profileDir, 'package.json'));
    const yaml = require('yaml');
    if (typeof yaml?.parse === 'function') return yaml;
  } catch {
    // The profile does not always hoist a YAML package; the DSH CLI check and
    // the structural checks still run.
  }
  return null;
}

const yaml = loadYaml();

// DSH's patch dialect allows inert `!!js` scalars. The generic YAML parser
// otherwise warns or rejects the tag, so resolve it to its source text: the
// boot-free DSH CLI check below is the authoritative evaluation-free check.
const JS_TAG = { tag: 'tag:yaml.org,2002:js', resolve: (value) => (typeof value === 'string' ? value : '') };

function parsePatch(text, label) {
  if (!text || !yaml) return null;
  try {
    const parsed = yaml.parse(text, { customTags: [JS_TAG] });
    if (parsed !== null && !Array.isArray(parsed)) {
      throw new Error('the patch root is not a list');
    }
    return parsed;
  } catch (error) {
    throw new Error(`${label} is not valid YAML: ${error?.message ?? String(error)}`);
  }
}

function validateText(text, label) {
  const rows = count(text, ID_ROW);
  if (rows !== 1) throw new Error(`${label}: expected exactly one agentlan-dsh-host row, found ${rows}`);
  const names = count(text, NAME_ROW);
  if (names !== 1) throw new Error(`${label}: expected exactly one '@agentlan/dsh-host' plugin name, found ${names}`);
  const markers = count(text, MARKER);
  if (markers !== 1) throw new Error(`${label}: expected exactly one AgentLAN links marker, found ${markers}`);
}

function runDshDump(label) {
  if (skipDshValidate) {
    console.log('skipped the DSH profile parse check (AGENTLAN_SKIP_DSH_VALIDATE=1)');
    return;
  }
  const result = spawnSync(dshBin, ['--profile', profile, '--dump-config'], {
    env: { ...process.env, DSH_HOME: dshHome },
    encoding: 'utf8',
    stdio: ['ignore', 'ignore', 'pipe'],
    timeout: 120000,
  });
  if (result.error) {
    if (result.error.code === 'ENOENT') {
      console.log(`note: '${dshBin}' was not found; skipped the DSH profile parse check`);
      return;
    }
    throw new Error(`could not run '${dshBin} --profile ${profile} --dump-config' (${label}): ${result.error.message}`);
  }
  if (result.status !== 0) {
    const detail = String(result.stderr ?? '').trim().split('\n').slice(-12).join('\n');
    throw new Error(
      `DSH cannot parse the ${profile} profile (${label}): ` +
        `'${dshBin} --profile ${profile} --dump-config' exited with status ${result.status}` +
        (detail ? `\n${detail}` : ''),
    );
  }
  console.log(`validated the DSH profile composition (${label}) with: ${dshBin} --profile ${profile} --dump-config`);
}

function mergePatch(text) {
  let next = text;
  if (!text.includes('agentlan-dsh-host')) {
    console.log('adding the agentlan-dsh-host insert to cordis.patch.yml');
    const block =
      "\n# AgentLAN DSH host: exposes DSH sessions to the AgentLAN Android app on port 3083\n" +
      '- insert:\n' +
      '    - id: agentlan-dsh-host\n' +
      "      name: '@agentlan/dsh-host'\n" +
      '      config:\n' +
      '        port: 3083\n';
    next = `${next}${block}`;
  } else {
    console.log('agentlan-dsh-host insert already present in cordis.patch.yml');
  }
  // The timestamp makes every run a real content change so DSH's live patch
  // reload reconciles the profile even when the row was already present.
  const marker = `# AgentLAN DSH host links: @agentlan/dsh-host + @agentlan/host-shared (refresh ${new Date().toISOString()})`;
  if (MARKER.test(next)) next = next.replace(MARKER, () => marker);
  else next = `${next}${next.endsWith('\n') ? '' : '\n'}\n${marker}\n`;
  return next;
}

function fail(message) {
  console.error(message);
  process.exit(1);
}

let original;
try {
  original = readPatch();
  // When the shell preflight already ran DSH, only the YAML parse is repeated
  // here; a profile without the DSH CLI (or with validation skipped) is still
  // checked as far as the available parser allows.
  if (process.env.PREVALIDATED === '1') {
    if (original !== null) parsePatch(original, 'the existing cordis.patch.yml');
    console.log('the existing DSH profile composition was validated before linking');
  } else {
    if (original !== null) parsePatch(original, 'the existing cordis.patch.yml');
    runDshDump('before the edit');
  }
} catch (error) {
  fail(
    `${error.message}\n\n` +
      `The AgentLAN installer did not change ${file}.\n` +
      'Fix DSH first (restore a cordis.patch.yml backup or inspect the profile), then re-run the installer.',
  );
}

let candidate = null;
let backup = null;
let changed = false;
let converged = false;
try {
  // Re-read and re-check until the file is stable, so a concurrent profile
  // writer (DSH itself or another tool) is not silently overwritten.
  for (let attempt = 0; attempt < 5; attempt += 1) {
    const current = readPatch();
    const next = mergePatch(current ?? '');
    validateText(next, 'the updated cordis.patch.yml');
    parsePatch(next, 'the updated cordis.patch.yml');
    if (current === next) {
      console.log('cordis.patch.yml is already up to date');
      converged = true;
      break;
    }
    if (readPatch() !== current) continue;
    if (current !== null) {
      backup = `${file}.bak-agentlan-${new Date().toISOString().replace(/[-:.]/g, '')}`;
      writeFileSync(backup, current, { mode: modeOf(file) });
    }
    atomicWrite(next, modeOf(file));
    candidate = next;
    original = current;
    changed = true;
    converged = true;
    break;
  }
  if (!converged) {
    throw new Error('cordis.patch.yml kept changing while the installer was updating it; re-run the installer');
  }
  if (backup) console.log(`backed up the previous profile patch to: ${backup}`);
  if (changed) runDshDump('after the edit');
  else console.log('cordis.patch.yml was not changed; the DSH profile parse check is unchanged');
} catch (error) {
  // Put the previous patch content back if it was changed here and anything
  // failed afterwards. DSH must remain launchable even when the install fails.
  if (candidate !== null) {
    try {
      if (original === null) unlinkSync(file);
      else atomicWrite(original, modeOf(file));
      console.error(`restored ${file} to its previous content`);
    } catch (restoreError) {
      console.error(`could not restore ${file}: ${restoreError?.message ?? String(restoreError)}`);
      if (backup) console.error(`the previous content is saved at: ${backup}`);
    }
  }
  fail(candidate === null ? `${error.message}\n${file} was not changed.` : error.message);
}
NODE

echo
echo "The running dsh web may pick the links up through live patch reload."
echo "If it does not, the helper activates the next time 'dsh --profile web' starts."
echo "If DSH does not start, run the launch diagnostic:"
echo "  node $SOURCE/scripts/dsh-launch-diag.mjs"
echo "Verify the helper from this computer:"
echo "  curl -s http://127.0.0.1:3083/agentlan/v1/info"
echo "  open http://127.0.0.1:3083/pair   # loopback pairing page (shows the PIN)"
echo "The PIN is stored in ${HOME}/.config/agentlan/dsh/pin (mode 0600)."
