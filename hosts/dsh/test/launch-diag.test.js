/**
 * DSH launch diagnostic regression: separates a broken DSH profile patch or
 * helper install from the external local-ai router port conflict that made
 * the `dsh` wrapper exit before DSH (and the AgentLAN helper) could start.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import net from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const diagScript = fileURLToPath(new URL('../scripts/dsh-launch-diag.mjs', import.meta.url));

const FAKE_DSH = `#!/usr/bin/env bash
set -u
if [[ -n "\${DSH_TEST_ARGS:-}" ]]; then printf '%s\\n' "$*" >> "\${DSH_TEST_ARGS}"; fi
if [[ -n "\${DSH_TEST_FAIL:-}" ]]; then
  echo "synthetic profile parse error" >&2
  exit 3
fi
exit 0
`;

const AGENTLAN_BLOCK =
  "\n# AgentLAN DSH host: exposes DSH sessions to the AgentLAN Android app on port 3083\n" +
  '- insert:\n' +
  '    - id: agentlan-dsh-host\n' +
  "      name: '@agentlan/dsh-host'\n" +
  '      config:\n' +
  '        port: 3083\n' +
  '\n# AgentLAN DSH host links: @agentlan/dsh-host + @agentlan/host-shared (refresh fixture)\n';

const BASE_PATCH = '# fixture profile patch\n- id: fixture-row\n  disabled: true\n';

function makeFixture(t, { patch = BASE_PATCH + AGENTLAN_BLOCK, links = true, linkDshHost = links, linkShared = links, launcherLog = null, bundles = [] } = {}) {
  const tmp = mkdtempSync(join(tmpdir(), 'agentlan-launch-diag-'));
  t.after(() => rmSync(tmp, { recursive: true, force: true }));

  const dshHome = join(tmp, 'dsh-home');
  const profileDir = join(dshHome, 'profiles', 'web');
  mkdirSync(profileDir, { recursive: true });
  writeFileSync(join(profileDir, 'cordis.patch.yml'), patch);
  writeFileSync(
    join(profileDir, 'package.json'),
    JSON.stringify(
      {
        name: 'dsh-profile-web',
        private: true,
        dependencies: {},
        dsh: { profile: { bundles, patchReload: 'live' } },
      },
      null,
      2,
    ) + '\n',
  );
  if (linkDshHost) mkdirSync(join(profileDir, 'node_modules', '@agentlan', 'dsh-host'), { recursive: true });
  if (linkShared) mkdirSync(join(profileDir, 'node_modules', '@agentlan', 'host-shared'), { recursive: true });
  const logDir = join(tmp, 'launcher-logs');
  mkdirSync(logDir, { recursive: true });
  if (launcherLog !== null) writeFileSync(join(logDir, 'launcher-20261220-151247.log'), launcherLog);

  const binDir = join(tmp, 'bin');
  mkdirSync(binDir, { recursive: true });
  const dshBin = join(binDir, 'dsh');
  writeFileSync(dshBin, FAKE_DSH);
  chmodSync(dshBin, 0o755);
  const home = join(tmp, 'home');
  mkdirSync(home, { recursive: true });
  const dshArgsLog = join(tmp, 'dsh-args.log');

  const run = (args = [], extraEnv = {}) =>
    spawnSync(
      process.execPath,
      [
        diagScript,
        '--dsh-home',
        dshHome,
        '--profile',
        'web',
        '--log-dir',
        logDir,
        '--dsh-bin',
        dshBin,
        ...args,
      ],
      {
        env: { ...process.env, HOME: home, DSH_TEST_ARGS: dshArgsLog, ...extraEnv },
        encoding: 'utf8',
      },
    );

  return { tmp, dshHome, profileDir, logDir, dshBin, dshArgsLog, run };
}

const SUCCESS_LOG =
  '2026-12-20 15:12:47 [launcher] DeepSeek Harness Web launcher\n' +
  '2026-12-20 15:13:16 [dsh-web] AgentLAN DSH host: test-host (harness dsh, protocol v1)\n' +
  '2026-12-20 15:13:16 [dsh-web] dsh web: http://127.0.0.1:3080/?token=super-secret-token\n';

test('diagnostic reports a healthy profile and a successful launcher run without printing the token', (t) => {
  const fixture = makeFixture(t, { launcherLog: SUCCESS_LOG });
  const result = fixture.run();

  assert.equal(result.status, 0, `diagnostic failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /\[ok\] AgentLAN helper row present once/);
  assert.match(result.stdout, /\[warn\] AgentLAN helper is enabled by a manual profile-patch row/);
  assert.match(result.stdout, /\[ok\] AgentLAN helper package links present/);
  assert.match(result.stdout, /\[ok\] DSH parsed the profile without booting it/);
  assert.match(result.stdout, /\[ok\] The last DSH launch reached the DSH web server/);
  assert.match(result.stdout, /Result: OK/);
  assert.doesNotMatch(result.stdout, /super-secret-token/, 'the DSH auth token must never be printed');
  assert.match(result.stdout, /http:\/\/127\.0\.0\.1:3080\//);
  assert.equal(readFileSync(fixture.dshArgsLog, 'utf8').trim(), '--profile web --dump-config');
});

test('diagnostic reports the external orphaned-router port conflict with a concrete recovery', (t) => {
  const server = net.createServer();
  return new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const port = server.address().port;
      try {
        const failureLog =
          '2026-12-20 14:56:54 [launcher] DeepSeek Harness Web launcher\n' +
          '2026-12-20 14:57:05 [dsh-web] Traceback (most recent call last):\n' +
          '2026-12-20 14:57:05 [dsh-web]   File "/home/example/.local/bin/ai-mode", line 301, in main\n' +
          '2026-12-20 14:57:05 [dsh-web] RuntimeError: Port ' +
          port +
          ' is occupied by an unmanaged server\n' +
          '2026-12-20 14:57:06 [launcher] ERROR: dsh-web exited during startup with code 1\n';
        const fixture = makeFixture(t, { launcherLog: failureLog });
        const missingState = join(fixture.tmp, 'runtime', 'swift-server.json');
        const result = fixture.run(['--router-state', missingState]);

        assert.equal(result.status, 1, 'a launch blocker must exit nonzero');
        assert.match(result.stdout, /\[ok\] AgentLAN helper row present once/);
        assert.match(
          result.stdout,
          new RegExp(`\\[blocker\\] Port ${port} is occupied by an unmanaged server before DSH starts \\(external to the AgentLAN helper\\)`),
        );
        assert.match(result.stdout, new RegExp(`Probe of 127\\.0\\.0\\.1:${port}: listening`));
        assert.match(result.stdout, /Managed-router state .*swift-server\.json: missing/);
        assert.match(result.stdout, /never loaded in this attempt/);
        assert.match(result.stdout, new RegExp(`ss -ltnp 'sport = :${port}'`));
        assert.match(result.stdout, new RegExp(`fuser -k ${port}/tcp`));
        assert.match(result.stdout, /external local-ai code/);
        assert.match(result.stdout, /Result: BLOCKED/);

        const json = fixture.run(['--router-state', missingState, '--json']);
        assert.equal(json.status, 1);
        const report = JSON.parse(json.stdout);
        assert.equal(report.ok, false);
        assert.equal(report.blockers[0].id, 'router-port-conflict');
        assert.ok(report.recovery.some((line) => line.includes(`fuser -k ${port}/tcp`)));
        resolve();
      } catch (error) {
        reject(error);
      } finally {
        server.close();
      }
    });
  });
});

test('diagnostic reports a broken DSH profile parse as a blocker even when the launcher succeeded', (t) => {
  const fixture = makeFixture(t, { launcherLog: SUCCESS_LOG });
  const result = fixture.run([], { DSH_TEST_FAIL: '1' });

  assert.equal(result.status, 1);
  assert.match(result.stdout, /\[blocker\] DSH cannot parse the profile/);
  assert.match(result.stdout, /synthetic profile parse error/);
  assert.match(result.stdout, /cordis\.patch\.yml\.bak/);
  assert.match(result.stdout, /Result: BLOCKED/);
});

test('diagnostic accepts the helper as a normal DSH bundle', (t) => {
  const fixture = makeFixture(t, {
    patch: BASE_PATCH,
    bundles: ['@agentlan/dsh-host'],
    launcherLog: SUCCESS_LOG,
  });
  const result = fixture.run();

  assert.equal(result.status, 0, `diagnostic failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /\[ok\] AgentLAN helper enabled as a DSH bundle/);
  assert.match(result.stdout, /\[ok\] AgentLAN helper package links present/);
  assert.match(result.stdout, /Result: OK/);
});

test('diagnostic blocks a manual helper row alongside a selected bundle', (t) => {
  const fixture = makeFixture(t, {
    patch: BASE_PATCH + AGENTLAN_BLOCK,
    bundles: ['@agentlan/dsh-host'],
    launcherLog: SUCCESS_LOG,
  });
  const result = fixture.run();

  assert.equal(result.status, 1);
  assert.match(result.stdout, /\[blocker\] AgentLAN helper is both a selected DSH bundle and a manual profile-patch row/);
  assert.match(result.stdout, /manual row bypasses the DSH plugin switch/);
});

test('diagnostic reports duplicate AgentLAN helper rows as a blocker', (t) => {
  const fixture = makeFixture(t, { patch: BASE_PATCH + AGENTLAN_BLOCK + AGENTLAN_BLOCK, launcherLog: SUCCESS_LOG });
  const result = fixture.run();

  assert.equal(result.status, 1);
  assert.match(result.stdout, /\[blocker\] AgentLAN helper row appears more than once in the profile patch/);
  assert.match(result.stdout, /Keep at most one insert block/);
});

test('diagnostic blocks when the helper row exists but its package link is missing', (t) => {
  const fixture = makeFixture(t, { linkDshHost: false, linkShared: false, launcherLog: SUCCESS_LOG });
  const result = fixture.run();

  assert.equal(result.status, 1);
  assert.match(result.stdout, /\[blocker\] DSH profile references @agentlan\/dsh-host but its package link is missing/);
  assert.match(result.stdout, /install-into-profile\.sh/);
});

test('diagnostic warns when only the live-reload shared link is missing', (t) => {
  const fixture = makeFixture(t, { linkShared: false, launcherLog: SUCCESS_LOG });
  const result = fixture.run();

  assert.equal(result.status, 0, `diagnostic failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /\[warn\] AgentLAN helper links to @agentlan\/host-shared are missing/);
  assert.match(result.stdout, /Result: OK/);
});

test('diagnostic does not blame DSH launch for an uninstalled helper and skips a missing launcher log', (t) => {
  const fixture = makeFixture(t, { patch: BASE_PATCH, links: false, launcherLog: null });
  const result = fixture.run();

  assert.equal(result.status, 0, `diagnostic failed:\nstdout:\n${result.stdout}\nstderr:\n${result.stderr}`);
  assert.match(result.stdout, /\[info\] AgentLAN helper is not enabled \(no bundle selection or manual insert\)/);
  assert.match(result.stdout, /\[skipped\] DSH launcher log not found/);
  assert.match(result.stdout, /Result: OK/);
  assert.equal(existsSync(fixture.dshArgsLog), true, 'the profile parse check still ran');
});
