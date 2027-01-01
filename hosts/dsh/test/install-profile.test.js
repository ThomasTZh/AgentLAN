/**
 * Installer regression for the DSH helper's live-reload links and launch safety.
 *
 * DSH's profile reload watches the real directories behind linked packages in
 * the profile's node_modules (`profileRoots(profile.dir)` follows the direct
 * symlinks there). The helper imports `hosts/shared` from the sibling
 * `../shared` directory. When only `@agentlan/dsh-host` was linked, a live
 * reload re-imported the helper against a cached older shared module and the
 * helper entry stayed without a fiber: its HTTP/WebSocket listener stopped and
 * the phone reported "The host refused the connection."
 *
 * Installing the helper must also never leave DSH unable to start: the profile
 * patch is validated with DSH's boot-free `--dump-config` before and after the
 * edit, written atomically with a backup, and rolled back when the post-edit
 * check fails. These tests run the real installer script against a temporary
 * DSH home and stand in for pnpm and the DSH CLI, so they touch neither the
 * developer's ~/.dsh nor the repository's shared source files.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import {
  chmodSync,
  cpSync,
  existsSync,
  lstatSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  realpathSync,
  rmSync,
  statSync,
  utimesSync,
  writeFileSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import path, { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const repoScript = fileURLToPath(new URL('../scripts/install-into-profile.sh', import.meta.url));
const repoProfileScript = fileURLToPath(new URL('../scripts/configure-dsh-profile.mjs', import.meta.url));

const LEGACY_AGENTLAN_BLOCK =
  '\n# AgentLAN DSH host: exposes DSH sessions to the AgentLAN Android app on port 3083\n' +
  '- insert:\n' +
  '    - id: agentlan-dsh-host\n' +
  "      name: '@agentlan/dsh-host'\n" +
  '      config:\n' +
  '        port: 3083\n';

/** Minimal pnpm stand-in: records `add -w link:<dir>` calls, writes the dependency, creates the node_modules symlink. */
const FAKE_PNPM = `#!/usr/bin/env node
import { lstatSync, mkdirSync, readFileSync, rmSync, symlinkSync, writeFileSync, appendFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

const args = process.argv.slice(2);
const cwd = process.cwd();
appendFileSync(join(cwd, 'pnpm-calls.log'), JSON.stringify(args) + '\\n');
const linkArg = args.find((arg) => arg.startsWith('link:'));
if (!linkArg) {
  console.error('fake pnpm only supports: add -w link:<path>');
  process.exit(2);
}
const target = resolve(linkArg.slice('link:'.length));
const manifest = JSON.parse(readFileSync(join(target, 'package.json'), 'utf8'));
const depFile = join(cwd, 'package.json');
const dep = JSON.parse(readFileSync(depFile, 'utf8'));
dep.dependencies = { ...(dep.dependencies ?? {}), [manifest.name]: 'link:' + target };
writeFileSync(depFile, JSON.stringify(dep, null, 2) + '\\n');
const linkPath = join(cwd, 'node_modules', ...manifest.name.split('/'));
mkdirSync(dirname(linkPath), { recursive: true });
try {
  lstatSync(linkPath);
  rmSync(linkPath, { recursive: true, force: true });
} catch {
  // no existing link
}
symlinkSync(target, linkPath, 'dir');
`;

/** Fake DSH CLI: records `--profile web --dump-config`, optionally fails on invocation N. */
const FAKE_DSH = `#!/usr/bin/env bash
set -u
printf '%s\\n' "$*" >> "\${DSH_TEST_LOG:?}"
count_file="\${DSH_TEST_LOG}.count"
count=0
if [[ -f "$count_file" ]]; then count=$(cat "$count_file"); fi
count=$((count + 1))
printf '%s' "$count" > "$count_file"
if [[ -n "\${DSH_TEST_FAIL_ON:-}" && "$count" == "$DSH_TEST_FAIL_ON" ]]; then
  echo "synthetic dsh --dump-config failure" >&2
  exit 2
fi
exit 0
`;

function writeJson(file, value) {
  mkdirSync(path.dirname(file), { recursive: true });
  writeFileSync(file, JSON.stringify(value, null, 2) + '\n');
}

function countMatches(text, pattern) {
  return text.match(pattern)?.length ?? 0;
}

function backups(profileDir, fileName = 'cordis.patch.yml') {
  return readdirSync(profileDir)
    .filter((name) => name.startsWith(`${fileName}.bak-agentlan-`))
    .sort();
}

function dshCalls(logFile) {
  if (!existsSync(logFile)) return [];
  return readFileSync(logFile, 'utf8').trim().split('\n').filter(Boolean);
}

const FIXTURE_PATCH = '# fixture profile patch\n- id: fixture-row\n  disabled: true\n';

function makeFixture(t, { patch = FIXTURE_PATCH, yamlSource = null } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'agentlan-install-profile-'));
  t.after(() => rmSync(tmp, { recursive: true, force: true }));

  const fixtureRoot = join(tmp, 'AgentLAN');
  const sourceDsh = join(fixtureRoot, 'hosts', 'dsh');
  const sourceShared = join(fixtureRoot, 'hosts', 'shared');
  const scriptDir = join(sourceDsh, 'scripts');
  mkdirSync(scriptDir, { recursive: true });
  mkdirSync(join(sourceDsh, 'src'), { recursive: true });
  mkdirSync(join(sourceShared, 'src'), { recursive: true });
  writeJson(join(sourceDsh, 'package.json'), {
    name: '@agentlan/dsh-host',
    version: '0.1.0',
    private: true,
    type: 'module',
    main: './src/index.js',
  });
  writeJson(join(sourceShared, 'package.json'), {
    name: '@agentlan/host-shared',
    version: '1.0.0',
    private: true,
    type: 'module',
    main: './src/index.js',
  });
  writeFileSync(join(sourceDsh, 'src', 'index.js'), 'export const helper = true;\n');
  const sharedIndex = join(sourceShared, 'src', 'index.js');
  writeFileSync(sharedIndex, 'export const shared = true;\n');
  // Make the shared source look older than any DSH HMR observation: the
  // installer must refresh it so the running DSH treats it as changed.
  const oldTime = new Date('2001-01-01T00:00:00.000Z');
  utimesSync(sharedIndex, oldTime, oldTime);

  const copiedScript = join(scriptDir, 'install-into-profile.sh');
  cpSync(repoScript, copiedScript);
  chmodSync(copiedScript, 0o755);
  cpSync(repoProfileScript, join(scriptDir, 'configure-dsh-profile.mjs'));

  const binDir = join(tmp, 'bin');
  mkdirSync(binDir, { recursive: true });
  writeFileSync(join(binDir, 'pnpm'), FAKE_PNPM);
  chmodSync(join(binDir, 'pnpm'), 0o755);
  writeFileSync(join(binDir, 'dsh'), FAKE_DSH);
  chmodSync(join(binDir, 'dsh'), 0o755);

  const dshHome = join(tmp, 'dsh-home');
  const profileDir = join(dshHome, 'profiles', 'web');
  const patchFile = join(profileDir, 'cordis.patch.yml');
  writeJson(join(profileDir, 'package.json'), {
    name: 'dsh-profile-web',
    private: true,
    dependencies: {},
    dsh: { profile: { bundles: ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app'], patchReload: 'live' } },
  });
  writeFileSync(patchFile, patch);
  if (yamlSource !== null) {
    const yamlDir = join(profileDir, 'node_modules', 'yaml');
    mkdirSync(yamlDir, { recursive: true });
    writeJson(join(yamlDir, 'package.json'), { name: 'yaml', version: '0.0.0', main: 'index.js' });
    writeFileSync(join(yamlDir, 'index.js'), yamlSource);
  }
  const home = join(tmp, 'home');
  mkdirSync(home, { recursive: true });
  const dshLog = join(tmp, 'dsh-calls.log');

  const env = {
    ...process.env,
    HOME: home,
    DSH_HOME: dshHome,
    DSH_PROFILE: 'web',
    PATH: `${binDir}${path.delimiter}${process.env.PATH ?? ''}`,
    AGENTLAN_DSH_BIN: join(binDir, 'dsh'),
    DSH_TEST_LOG: dshLog,
  };
  const run = (extraEnv = {}) => spawnSync('bash', [copiedScript], { env: { ...env, ...extraEnv }, encoding: 'utf8' });

  return { tmp, binDir, sourceDsh, sourceShared, sharedIndex, dshHome, profileDir, patchFile, dshLog, env, run };
}

test('installer links the DSH helper and the shared toolkit so DSH live reload watches both', (t) => {
  const fixture = makeFixture(t);
  const { dshHome, profileDir, patchFile, dshLog, sourceDsh, sourceShared, sharedIndex } = fixture;

  const first = fixture.run();
  assert.equal(first.status, 0, `installer failed:\nstdout:\n${first.stdout}\nstderr:\n${first.stderr}`);
  assert.match(first.stdout, /linked .*agentlan-dsh-host/);
  assert.match(first.stdout, /linked @agentlan\/host-shared/);
  assert.match(first.stdout, /validated the existing DSH profile composition/);
  assert.match(first.stdout, /backed up the previous profile patch/);
  assert.match(first.stdout, /validated the DSH profile composition \(after the edit\)/);

  const dshLink = join(profileDir, 'node_modules', '@agentlan', 'dsh-host');
  const sharedLink = join(profileDir, 'node_modules', '@agentlan', 'host-shared');
  assert.equal(lstatSync(dshLink).isSymbolicLink(), true, 'profile must link @agentlan/dsh-host');
  assert.equal(lstatSync(sharedLink).isSymbolicLink(), true, 'profile must link @agentlan/host-shared');
  assert.equal(realpathSync(dshLink), realpathSync(sourceDsh));
  assert.equal(realpathSync(sharedLink), realpathSync(sourceShared));

  // DSH profile reload watches the real directory behind every direct
  // node_modules symlink; both module trees must therefore be reachable.
  const watchedTargets = [dshLink, sharedLink].map((link) => realpathSync(link));
  assert.deepEqual(watchedTargets.sort(), [realpathSync(sourceDsh), realpathSync(sourceShared)].sort());

  const deps = JSON.parse(readFileSync(join(profileDir, 'package.json'), 'utf8')).dependencies;
  assert.equal(deps['@agentlan/dsh-host'], `link:${join(dshHome, 'local-plugins', 'agentlan-dsh-host')}`);
  assert.equal(deps['@agentlan/host-shared'], `link:${sourceShared}`);

  assert.ok(statSync(sharedIndex).mtimeMs > Date.now() - 60_000, 'shared sources must be refreshed for DSH HMR');
  assert.ok(existsSync(patchFile));
  const patchAfterFirst = readFileSync(patchFile, 'utf8');
  assert.equal(countMatches(patchAfterFirst, /^\s+- id: agentlan-dsh-host$/gm), 0, 'the helper must not remain a manual insert');
  assert.equal(countMatches(patchAfterFirst, /^\s+name:\s*['"]?@agentlan\/dsh-host['"]?\s*$/gm), 0);
  assert.equal(countMatches(patchAfterFirst, /^# AgentLAN DSH host links:.*$/gm), 1);
  assert.match(patchAfterFirst, /@agentlan\/dsh-host \+ @agentlan\/host-shared/);
  assert.match(patchAfterFirst, /- id: fixture-row/, 'unrelated profile rows must be kept');
  const manifestAfterFirst = JSON.parse(readFileSync(join(profileDir, 'package.json'), 'utf8'));
  assert.ok(
    manifestAfterFirst.dsh.profile.bundles.includes('@agentlan/dsh-host'),
    'the helper must be selected as a DSH bundle so the plugin switch controls it',
  );
  assert.deepEqual(
    readFileSync(join(profileDir, 'pnpm-calls.log'), 'utf8').trim().split('\n').map((line) => JSON.parse(line)),
    [
      ['add', '-w', `link:${join(dshHome, 'local-plugins', 'agentlan-dsh-host')}`],
      ['add', '-w', `link:${sourceShared}`],
    ],
  );

  // A backup of the untouched profile patch exists, and DSH was asked to
  // validate both the existing composition and the final one.
  const firstBackups = backups(profileDir);
  assert.equal(firstBackups.length, 1);
  assert.equal(readFileSync(join(profileDir, firstBackups[0]), 'utf8'), FIXTURE_PATCH);
  const firstPackageBackups = backups(profileDir, 'package.json');
  assert.equal(firstPackageBackups.length, 1);
  assert.deepEqual(dshCalls(dshLog), ['--profile web --dump-config', '--profile web --dump-config']);

  const second = fixture.run();
  assert.equal(second.status, 0, `second installer run failed:\n${second.stderr}`);
  assert.match(second.stdout, /already selected in dsh\.profile\.bundles/);
  const patchAfterSecond = readFileSync(patchFile, 'utf8');
  assert.equal(countMatches(patchAfterSecond, /^\s+- id: agentlan-dsh-host$/gm), 0, 'must not add a manual helper row');
  assert.equal(countMatches(patchAfterSecond, /^# AgentLAN DSH host links:.*$/gm), 1, 'must not duplicate the marker');
  assert.match(patchAfterSecond, /- id: fixture-row/);
  assert.equal(readFileSync(join(profileDir, 'pnpm-calls.log'), 'utf8').trim().split('\n').length, 4);
  assert.equal(readFileSync(dshLog, 'utf8').trim().split('\n').length, 4);
});

test('installer restores the profile patch when DSH cannot parse the edited profile', (t) => {
  const fixture = makeFixture(t);
  const { profileDir, patchFile, dshLog } = fixture;

  // First call (preflight) succeeds; second call (after the edit) fails.
  const result = fixture.run({ DSH_TEST_FAIL_ON: '2' });
  assert.notEqual(result.status, 0, 'installer must fail when the post-edit validation fails');
  assert.match(result.stderr, /DSH cannot parse the web profile/);
  assert.match(result.stderr, /restored .*cordis\.patch\.yml and .*package\.json/);
  assert.match(result.stderr, /synthetic dsh --dump-config failure/);
  assert.equal(readFileSync(patchFile, 'utf8'), FIXTURE_PATCH, 'the previous patch must be restored byte for byte');
  assert.equal(countMatches(readFileSync(patchFile, 'utf8'), /agentlan-dsh-host/g), 0, 'no helper row may remain');
  const restoredManifest = JSON.parse(readFileSync(join(profileDir, 'package.json'), 'utf8'));
  assert.ok(!restoredManifest.dsh.profile.bundles.includes('@agentlan/dsh-host'), 'the failed edit must not leave the helper bundle selected');
  const saved = backups(profileDir);
  assert.equal(saved.length, 1);
  assert.equal(readFileSync(join(profileDir, saved[0]), 'utf8'), FIXTURE_PATCH);
  assert.equal(backups(profileDir, 'package.json').length, 1);
  assert.equal(dshCalls(dshLog).length, 2, 'preflight and post-edit validation both ran');
});

test('installer refuses to touch a profile DSH already cannot parse', (t) => {
  const fixture = makeFixture(t);
  const { dshHome, profileDir, patchFile, dshLog } = fixture;

  const result = fixture.run({ DSH_TEST_FAIL_ON: '1' });
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /will not change it/);
  assert.match(result.stderr, /synthetic dsh --dump-config failure/);
  assert.equal(readFileSync(patchFile, 'utf8'), FIXTURE_PATCH);
  assert.equal(countMatches(readFileSync(patchFile, 'utf8'), /agentlan-dsh-host/g), 0);
  assert.equal(existsSync(join(profileDir, 'pnpm-calls.log')), false, 'pnpm must not have modified the profile');
  assert.equal(existsSync(join(dshHome, 'local-plugins')), false, 'nothing may be linked when the preflight fails');
  assert.equal(dshCalls(dshLog).length, 1);
});

test('installer validates YAML before writing when the DSH CLI check is skipped', (t) => {
  const yamlSource =
    "exports.parse = function (text) {\n" +
    "  if (text.includes('AgentLAN DSH host links')) throw new Error('synthetic yaml parse error');\n" +
    '  return [];\n' +
    '};\n';
  const fixture = makeFixture(t, { yamlSource });
  const { profileDir, patchFile, dshLog } = fixture;

  const result = fixture.run({ AGENTLAN_SKIP_DSH_VALIDATE: '1' });
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /not valid YAML: synthetic yaml parse error/);
  assert.match(result.stderr, /The DSH profile was not changed/);
  assert.equal(readFileSync(patchFile, 'utf8'), FIXTURE_PATCH, 'candidate must not be written when YAML is invalid');
  assert.equal(backups(profileDir).length, 0, 'no patch backup is made when the candidate fails validation');
  assert.equal(backups(profileDir, 'package.json').length, 0, 'no manifest backup is made when the candidate fails validation');
  assert.equal(dshCalls(dshLog).length, 0, 'the DSH CLI must be skipped when validation is disabled');
});

test('installer accepts candidate YAML when the DSH CLI check is skipped', (t) => {
  const yamlSource =
    "exports.parse = function (text) {\n" +
    "  return text.includes('AgentLAN DSH host links') ? [{ id: 'fixture-row' }] : [];\n" +
    '};\n';
  const fixture = makeFixture(t, { yamlSource });
  const { profileDir, patchFile, dshLog } = fixture;

  const result = fixture.run({ AGENTLAN_SKIP_DSH_VALIDATE: '1' });
  assert.equal(result.status, 0, `installer failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /skipped the DSH profile parse check/);
  assert.equal(countMatches(readFileSync(patchFile, 'utf8'), /^\s+- id: agentlan-dsh-host$/gm), 0);
  assert.equal(backups(profileDir).length, 1);
  assert.equal(backups(profileDir, 'package.json').length, 1);
  assert.equal(dshCalls(dshLog).length, 0);
});

test('installer migrates a legacy manual helper row into normal bundle selection', (t) => {
  const fixture = makeFixture(t, { patch: FIXTURE_PATCH + LEGACY_AGENTLAN_BLOCK });
  const { profileDir, patchFile, dshLog } = fixture;

  const result = fixture.run();
  assert.equal(result.status, 0, `installer failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /removed the legacy agentlan-dsh-host insert/);
  assert.match(result.stdout, /selected @agentlan\/dsh-host in dsh\.profile\.bundles/);

  const patch = readFileSync(patchFile, 'utf8');
  assert.equal(countMatches(patch, /^\s+- id: agentlan-dsh-host$/gm), 0);
  assert.equal(countMatches(patch, /@agentlan\/host-shared/g), 1, 'the links marker must remain');
  assert.match(patch, /- id: fixture-row/);
  const manifest = JSON.parse(readFileSync(join(profileDir, 'package.json'), 'utf8'));
  assert.ok(manifest.dsh.profile.bundles.includes('@agentlan/dsh-host'));
  assert.equal(backups(profileDir).length, 1);
  assert.equal(backups(profileDir, 'package.json').length, 1);
  assert.equal(dshCalls(dshLog).length, 2);
});

test('installer re-enables the helper bundle on a DSH 0.4 profile that already links the packages', (t) => {
  const fixture = makeFixture(t);
  const { dshHome, profileDir, patchFile } = fixture;
  // Mimic the upgraded live profile: dependencies exist, the bundle is
  // disabled pending the DSH 0.4 patch, and the patch carries a disabled note.
  const manifestPath = join(profileDir, 'package.json');
  const manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
  manifest.dependencies = {
    '@agentlan/dsh-host': `link:${join(dshHome, 'local-plugins', 'agentlan-dsh-host')}`,
    '@agentlan/host-shared': `link:${fixture.sourceShared}`,
  };
  writeFileSync(manifestPath, JSON.stringify(manifest, null, 2) + '\n');
  writeFileSync(
    patchFile,
    FIXTURE_PATCH + '\n# AgentLAN DSH host is intentionally disabled until it is patched for DSH 0.4.0.\n',
  );

  const result = fixture.run();
  assert.equal(result.status, 0, `installer failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /selected @agentlan\/dsh-host in dsh\.profile\.bundles/);
  const after = JSON.parse(readFileSync(manifestPath, 'utf8'));
  assert.ok(after.dsh.profile.bundles.includes('@agentlan/dsh-host'), 'the approved patch re-enables the bundle');
  const patch = readFileSync(patchFile, 'utf8');
  assert.match(patch, /intentionally disabled/, 'the informational disabled note is preserved');
  assert.equal(countMatches(patch, /^# AgentLAN DSH host links:.*$/gm), 1);
  assert.equal(countMatches(patch, /^\s+- id: agentlan-dsh-host$/gm), 0, 'no manual row is added');
});

test('installer still installs safely when no DSH CLI is available and notes the skipped parse check', (t) => {
  const fixture = makeFixture(t);
  const { profileDir, patchFile, dshLog } = fixture;

  const result = fixture.run({ AGENTLAN_DSH_BIN: join(fixture.tmp, 'no-such-dsh') });
  assert.equal(result.status, 0, `installer failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /was not found; skipped the DSH profile parse check/);
  assert.equal(countMatches(readFileSync(patchFile, 'utf8'), /^\s+- id: agentlan-dsh-host$/gm), 0);
  assert.equal(backups(profileDir).length, 1);
  assert.equal(backups(profileDir, 'package.json').length, 1);
  assert.equal(dshCalls(dshLog).length, 0);
});
