#!/usr/bin/env node
/**
 * Install the AgentLAN DSH host as a normal DSH profile bundle.
 *
 * The DSH plugin manager's on/off switch controls whether a package is listed
 * in `dsh.profile.bundles`. A manual `- insert:` row in cordis.patch.yml is
 * always loaded, so it bypasses that switch. This script therefore:
 *   - selects `@agentlan/dsh-host` in dsh.profile.bundles;
 *   - removes the legacy manual `agentlan-dsh-host` insert row;
 *   - refreshes the profile patch marker so DSH's live reload reconciles the
 *     plugin links;
 *   - validates the DSH profile before and after the edit, backing up both
 *     files and restoring them if the post-edit check fails.
 *
 * Verified against DSH 0.4.0-rc.2: `--profile <name> --dump-config` remains
 * boot-free, DSH 0.4 HMR reconciles profile patch/manifest changes without the
 * legacy `patchReload: live` field, and DSH 0.4's plugin compatibility
 * preflight reads the helper package's `engines.dsh` declaration.
 *
 * The plugin's own package carries the bundle patch that inserts the host row
 * (including its default port 3083). The profile manifest still has to list
 * the package as a dependency; the install-into-profile.sh shell wrapper adds
 * both `@agentlan/dsh-host` and `@agentlan/host-shared` before calling us.
 */
import { createRequire } from 'node:module';
import { spawnSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import {
  readFileSync,
  renameSync,
  rmSync,
  statSync,
  unlinkSync,
  writeFileSync,
} from 'node:fs';
import { basename, dirname, join } from 'node:path';

const profileDir = required('PROFILE_DIR');
const profile = required('PROFILE');
const dshHome = required('DSH_HOME_DIR');
const dshBin = required('DSH_BIN');
const skipDshValidate = process.env.SKIP_DSH_VALIDATE === '1';
const prevalidated = process.env.PREVALIDATED === '1';

const patchFile = join(profileDir, 'cordis.patch.yml');
const packageFile = join(profileDir, 'package.json');

const PLUGIN = '@agentlan/dsh-host';
const SHARED = '@agentlan/host-shared';
const ID_ROW = /^\s+- id:\s*agentlan-dsh-host\s*$/gm;
const NAME_ROW = /^\s+name:\s*['"]?@agentlan\/dsh-host['"]?\s*$/gm;
const MARKER = /^# AgentLAN DSH host links:.*$/gm;

function required(name) {
  const value = process.env[name];
  if (!value) fail(`missing required environment variable ${name}`);
  return value;
}

function fail(message) {
  console.error(message);
  process.exit(1);
}

function count(text, pattern) {
  return text.match(pattern)?.length ?? 0;
}

function readOptional(file) {
  try {
    return readFileSync(file, 'utf8');
  } catch (error) {
    if (error?.code === 'ENOENT') return null;
    throw error;
  }
}

function modeOf(file) {
  try {
    return statSync(file).mode & 0o777;
  } catch {
    return 0o600;
  }
}

function atomicWrite(file, content, mode) {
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

function parseManifest(text, label) {
  let manifest;
  try {
    manifest = JSON.parse(text);
  } catch (error) {
    throw new Error(`${label} is not valid JSON: ${error?.message ?? String(error)}`);
  }
  if (manifest === null || typeof manifest !== 'object' || Array.isArray(manifest)) {
    throw new Error(`${label} must contain a JSON object`);
  }
  return manifest;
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
    const compatibilityHint = /incompatible with dsh|allow-version|Plugin .* is incompatible/i.test(detail)
      ? '\nDSH 0.4 plugin compatibility denied an entry; grant the exact-version exemption only after reviewing the risk: ' +
        `dsh plugin --profile ${profile} allow-version @agentlan/dsh-host@<version> --dsh-version <runtime> --accept-risk`
      : '';
    throw new Error(
      `DSH cannot parse the ${profile} profile (${label}): ` +
        `'${dshBin} --profile ${profile} --dump-config' exited with status ${result.status}` +
        (detail ? `\n${detail}` : '') +
        compatibilityHint,
    );
  }
  console.log(`validated the DSH profile composition (${label}) with: ${dshBin} --profile ${profile} --dump-config`);
}

function validateManifest(manifest, label) {
  const dependencies = manifest.dependencies ?? {};
  if (typeof dependencies[PLUGIN] !== 'string') {
    throw new Error(`${label} does not depend on ${PLUGIN}; run the installer links first`);
  }
  if (typeof dependencies[SHARED] !== 'string') {
    throw new Error(`${label} does not depend on ${SHARED}; run the installer links first`);
  }
  const bundles = manifest.dsh?.profile?.bundles;
  if (!Array.isArray(bundles)) {
    throw new Error(`${label} has no dsh.profile.bundles array; the DSH plugin switch needs one`);
  }
  if (!bundles.includes(PLUGIN)) {
    throw new Error(`${label} does not select ${PLUGIN} in dsh.profile.bundles`);
  }
}

function manifestWithBundle(text, label) {
  const manifest = parseManifest(text, label);
  const bundles = manifest.dsh?.profile?.bundles;
  if (!Array.isArray(bundles)) {
    throw new Error(`${label} has no dsh.profile.bundles array; the DSH plugin switch needs one`);
  }
  let changed = false;
  if (!bundles.includes(PLUGIN)) {
    bundles.push(PLUGIN);
    changed = true;
  }
  return {
    text: changed ? `${JSON.stringify(manifest, null, 2)}\n` : text,
    changed,
  };
}

/**
 * Remove legacy profile-patch rows inserted by older AgentLAN installers. A
 * top-level `- insert:` item may hold more than one row in hand-edited
 * profiles; refuse to drop the whole item in that case.
 */
function removeLegacyHostInsert(text, label) {
  const lines = text.split('\n');
  const output = [];
  let removed = false;
  let index = 0;
  while (index < lines.length) {
    if (/^-\s/.test(lines[index])) {
      let end = index + 1;
      while (end < lines.length && (lines[end] === '' || /^\s/.test(lines[end]))) end += 1;
      const block = lines.slice(index, end);
      const ids = block.filter((line) => /^\s+- id:\s*/.test(line));
      const hostIds = ids.filter((line) => /^\s+- id:\s*agentlan-dsh-host\s*$/.test(line));
      if (hostIds.length > 0) {
        if (ids.length !== hostIds.length) {
          throw new Error(`${label}: the legacy agentlan-dsh-host insert shares its block with other rows; remove it manually`);
        }
        while (
          output.length > 0 &&
          /^#/.test(output[output.length - 1]) &&
          /AgentLAN DSH host/i.test(output[output.length - 1])
        ) {
          output.pop();
        }
        index = end;
        removed = true;
        continue;
      }
    }
    output.push(lines[index]);
    index += 1;
  }
  return { text: output.join('\n'), removed };
}

function mergePatch(text, label) {
  const removal = removeLegacyHostInsert(text, label);
  let next = removal.text;
  const marker = `# AgentLAN DSH host links: @agentlan/dsh-host + @agentlan/host-shared (refresh ${new Date().toISOString()})`;
  if (MARKER.test(next)) next = next.replace(MARKER, () => marker);
  else next = `${next}${next.endsWith('\n') ? '' : '\n'}\n${marker}\n`;
  return { text: next, removedLegacyInsert: removal.removed };
}

function validatePatch(text, label) {
  if (count(text, ID_ROW) !== 0 || count(text, NAME_ROW) !== 0) {
    throw new Error(`${label}: legacy manual @agentlan/dsh-host row must be removed so the DSH plugin switch controls the helper`);
  }
  const markers = count(text, MARKER);
  if (markers !== 1) throw new Error(`${label}: expected exactly one AgentLAN links marker, found ${markers}`);
}

let originalPatch = null;
let originalPackage = null;
let backupPatch = null;
let backupPackage = null;

try {
  originalPatch = readOptional(patchFile);
  originalPackage = readOptional(packageFile);
  if (originalPackage === null) throw new Error(`profile manifest not found: ${packageFile}`);

  if (prevalidated) {
    if (originalPatch !== null) parsePatch(originalPatch, 'the existing cordis.patch.yml');
    parseManifest(originalPackage, 'the existing package.json');
    console.log('the existing DSH profile composition was validated before linking');
  } else {
    if (originalPatch !== null) parsePatch(originalPatch, 'the existing cordis.patch.yml');
    parseManifest(originalPackage, 'the existing package.json');
    runDshDump('before the edit');
  }
} catch (error) {
  fail(
    `${error.message}\n\n` +
      `The AgentLAN installer did not change ${patchFile}.\n` +
      'Fix DSH first (restore a cordis.patch.yml backup or inspect the profile), then re-run the installer.',
  );
}

let converged = false;
try {
  // Re-read both files until they are stable, so a concurrent profile writer
  // (DSH itself or another tool) is not silently overwritten. The profile
  // patch, its marker and the bundle selection are written together.
  for (let attempt = 0; attempt < 5; attempt += 1) {
    const currentPatch = readOptional(patchFile) ?? '';
    const currentPackage = readOptional(packageFile);
    if (currentPackage === null) throw new Error(`profile manifest not found: ${packageFile}`);

    const packageUpdate = manifestWithBundle(currentPackage, 'the updated package.json');
    const patchUpdate = mergePatch(currentPatch, 'the updated cordis.patch.yml');
    validatePatch(patchUpdate.text, 'the updated cordis.patch.yml');
    parsePatch(patchUpdate.text, 'the updated cordis.patch.yml');
    parseManifest(packageUpdate.text, 'the updated package.json');
    validateManifest(parseManifest(packageUpdate.text, 'the updated package.json'), 'the updated package.json');

    const packageChanged = packageUpdate.text !== currentPackage;
    const patchChanged = patchUpdate.text !== currentPatch;
    if (!packageChanged && !patchChanged) {
      console.log('the DSH profile already uses the AgentLAN host bundle and the marker is current');
      converged = true;
      break;
    }
    if (readOptional(patchFile) !== currentPatch || readOptional(packageFile) !== currentPackage) continue;

    const stamp = new Date().toISOString().replace(/[-:.]/g, '');
    if (patchChanged) {
      backupPatch = `${patchFile}.bak-agentlan-${stamp}`;
      writeFileSync(backupPatch, currentPatch, { mode: modeOf(patchFile) });
    }
    if (packageChanged) {
      backupPackage = `${packageFile}.bak-agentlan-${stamp}`;
      writeFileSync(backupPackage, currentPackage, { mode: modeOf(packageFile) });
    }
    if (packageChanged) atomicWrite(packageFile, packageUpdate.text, modeOf(packageFile));
    if (patchChanged) atomicWrite(patchFile, patchUpdate.text, modeOf(patchFile));

    originalPatch = currentPatch;
    originalPackage = currentPackage;
    converged = true;
    if (patchUpdate.removedLegacyInsert) {
      console.log('removed the legacy agentlan-dsh-host insert from cordis.patch.yml; the DSH plugin switch now controls the helper');
    }
    if (packageChanged) {
      console.log('selected @agentlan/dsh-host in dsh.profile.bundles; the DSH plugin switch now controls the helper');
    }
    if (!packageChanged) {
      console.log('@agentlan/dsh-host is already selected in dsh.profile.bundles');
    }
    if (!patchChanged) {
      console.log('cordis.patch.yml is already up to date');
    }
    break;
  }
  if (!converged) {
    throw new Error('the DSH profile kept changing while the installer was updating it; re-run the installer');
  }
  if (backupPatch) console.log(`backed up the previous profile patch to: ${backupPatch}`);
  if (backupPackage) console.log(`backed up the previous profile manifest to: ${backupPackage}`);
  if (backupPatch || backupPackage) runDshDump('after the edit');
  else console.log('the DSH profile was not changed; the DSH profile parse check is unchanged');
} catch (error) {
  // Put both files back if the edit or post-edit validation failed. DSH must
  // remain launchable even when an install fails.
  if (originalPatch !== null || originalPackage !== null) {
    try {
      if (backupPatch || backupPackage) {
        if (originalPatch !== null && readOptional(patchFile) !== originalPatch) {
          if (backupPatch) {
            atomicWrite(patchFile, originalPatch, modeOf(patchFile));
          }
        }
        if (originalPackage !== null && readOptional(packageFile) !== originalPackage) {
          if (backupPackage) {
            atomicWrite(packageFile, originalPackage, modeOf(packageFile));
          }
        }
        console.error(`restored ${patchFile} and ${packageFile} to their previous content`);
      }
    } catch (restoreError) {
      console.error(`could not restore the profile: ${restoreError?.message ?? String(restoreError)}`);
      if (backupPatch) console.error(`the previous profile patch is saved at: ${backupPatch}`);
      if (backupPackage) console.error(`the previous profile manifest is saved at: ${backupPackage}`);
    }
  }
  fail(backupPatch || backupPackage ? error.message : `${error.message}\nThe DSH profile was not changed.`);
}
