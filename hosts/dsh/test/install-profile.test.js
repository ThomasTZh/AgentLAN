/**
 * Installer regression for the DSH helper's live-reload links.
 *
 * DSH's profile reload watches the real directories behind linked packages in
 * the profile's node_modules (`profileRoots(profile.dir)` follows the direct
 * symlinks there). The helper imports `hosts/shared` from the sibling
 * `../shared` directory. When only `@agentlan/dsh-host` was linked, a live
 * reload re-imported the helper against a cached older shared module and the
 * helper entry stayed without a fiber: its HTTP/WebSocket listener stopped and
 * the phone reported "The host refused the connection."
 *
 * This test runs the real installer script against a temporary DSH home and
 * stands in for pnpm, so it checks the profile links without touching the
 * developer's ~/.dsh or the repository's shared source files.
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

function writeJson(file, value) {
  mkdirSync(path.dirname(file), { recursive: true });
  writeFileSync(file, JSON.stringify(value, null, 2) + '\n');
}

function countMatches(text, pattern) {
  return text.match(pattern)?.length ?? 0;
}

test('installer links the DSH helper and the shared toolkit so DSH live reload watches both', (t) => {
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

  const binDir = join(tmp, 'bin');
  mkdirSync(binDir, { recursive: true });
  writeFileSync(join(binDir, 'pnpm'), FAKE_PNPM);
  chmodSync(join(binDir, 'pnpm'), 0o755);

  const dshHome = join(tmp, 'dsh-home');
  const profileDir = join(dshHome, 'profiles', 'web');
  const patchFile = join(profileDir, 'cordis.patch.yml');
  writeJson(join(profileDir, 'package.json'), {
    name: 'dsh-profile-web',
    private: true,
    dependencies: {},
    dsh: { profile: { bundles: ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app'], patchReload: 'live' } },
  });
  writeFileSync(patchFile, '# fixture profile patch\n- id: fixture-row\n  disabled: true\n');
  const home = join(tmp, 'home');
  mkdirSync(home, { recursive: true });

  const env = {
    ...process.env,
    HOME: home,
    DSH_HOME: dshHome,
    DSH_PROFILE: 'web',
    PATH: `${binDir}${path.delimiter}${process.env.PATH ?? ''}`,
  };
  const run = () => spawnSync('bash', [copiedScript], { env, encoding: 'utf8' });

  const first = run();
  assert.equal(first.status, 0, `installer failed:\nstdout:\n${first.stdout}\nstderr:\n${first.stderr}`);
  assert.match(first.stdout, /linked .*agentlan-dsh-host/);
  assert.match(first.stdout, /linked @agentlan\/host-shared/);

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
  assert.equal(countMatches(patchAfterFirst, /^\s+- id: agentlan-dsh-host$/gm), 1);
  assert.match(patchAfterFirst, /name: '@agentlan\/dsh-host'/);
  assert.equal(countMatches(patchAfterFirst, /^# AgentLAN DSH host links:.*$/gm), 1);
  assert.match(patchAfterFirst, /@agentlan\/dsh-host \+ @agentlan\/host-shared/);
  assert.match(patchAfterFirst, /- id: fixture-row/, 'unrelated profile rows must be kept');
  assert.deepEqual(
    readFileSync(join(profileDir, 'pnpm-calls.log'), 'utf8').trim().split('\n').map((line) => JSON.parse(line)),
    [
      ['add', '-w', `link:${join(dshHome, 'local-plugins', 'agentlan-dsh-host')}`],
      ['add', '-w', `link:${sourceShared}`],
    ],
  );

  const second = run();
  assert.equal(second.status, 0, `second installer run failed:\n${second.stderr}`);
  assert.match(second.stdout, /already present/);
  const patchAfterSecond = readFileSync(patchFile, 'utf8');
  assert.equal(countMatches(patchAfterSecond, /^\s+- id: agentlan-dsh-host$/gm), 1, 'must not duplicate the helper row');
  assert.equal(countMatches(patchAfterSecond, /^# AgentLAN DSH host links:.*$/gm), 1, 'must not duplicate the marker');
  assert.match(patchAfterSecond, /- id: fixture-row/);
  assert.equal(readFileSync(join(profileDir, 'pnpm-calls.log'), 'utf8').trim().split('\n').length, 4);
});
