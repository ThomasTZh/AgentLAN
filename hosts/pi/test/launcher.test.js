import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { chmod, lstat, mkdir, mkdtemp, readFile, readdir, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';
import { createTestEnv, STUB_PATH } from '../test-support/pi-harness.js';

const HOSTS_PI = fileURLToPath(new URL('..', import.meta.url)).replace(/\/$/, '');
const SCRIPTS = path.join(HOSTS_PI, 'scripts');
const INSTALL = path.join(HOSTS_PI, 'launcher', 'install.sh');
const LIVE = path.join(SCRIPTS, 'agentlan-pi-live.sh');

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitUntil(predicate, { timeoutMs = 7000, intervalMs = 30, label = 'condition' } = {}) {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    if (await predicate()) return;
    if (Date.now() > deadline) throw new Error(`Timed out waiting for ${label}`);
    await sleep(intervalMs);
  }
}

function run(command, args, { env = process.env, cwd = HOSTS_PI, timeoutMs = 20_000 } = {}) {
  return new Promise((resolve) => {
    const child = spawn(command, args, { env, cwd, stdio: ['ignore', 'pipe', 'pipe'] });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (chunk) => { stdout += String(chunk); });
    child.stderr.on('data', (chunk) => { stderr += String(chunk); });
    const timer = setTimeout(() => {
      try { child.kill('SIGKILL'); } catch { /* ignore */ }
    }, timeoutMs);
    child.on('error', (error) => {
      clearTimeout(timer);
      resolve({ code: -1, signal: null, stdout, stderr: `${stderr}${error.message}` });
    });
    child.on('close', (code, signal) => {
      clearTimeout(timer);
      resolve({ code, signal, stdout, stderr });
    });
  });
}

function readStubLog(logPath) {
  return readFile(logPath, 'utf8').then((text) => text.split('\n').filter((line) => line.trim().length > 0).map((line) => {
    try { return JSON.parse(line); } catch { return null; }
  }).filter(Boolean)).catch(() => []);
}

function processAlive(pid) {
  if (!Number.isInteger(pid) || pid <= 0) return false;
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
}

test('launcher scripts pass bash syntax checks and repo files contain no machine-specific paths', async () => {
  const scripts = [
    ...(await readdir(SCRIPTS)).filter((name) => name.endsWith('.sh')).map((name) => path.join(SCRIPTS, name)),
    INSTALL,
  ];
  assert.ok(scripts.some((file) => file.endsWith('serve.sh')));
  assert.ok(scripts.some((file) => file.endsWith('stop.sh')));
  assert.ok(scripts.some((file) => file.endsWith('status.sh')));
  assert.ok(scripts.some((file) => file.endsWith('agentlan-pi-live.sh')));
  for (const file of scripts) {
    const checked = spawnSync('bash', ['-n', file], { encoding: 'utf8' });
    assert.equal(checked.status, 0, `bash -n ${path.basename(file)}: ${checked.stderr}`);
  }
  for (const executable of [
    path.join(SCRIPTS, 'serve.sh'),
    path.join(SCRIPTS, 'stop.sh'),
    path.join(SCRIPTS, 'status.sh'),
    LIVE,
    INSTALL,
  ]) {
    const info = await stat(executable);
    assert.ok((info.mode & 0o111) !== 0, `${path.basename(executable)} should be executable`);
  }

  const repoFiles = [
    ...(await readdir(SCRIPTS)).filter((name) => name.endsWith('.sh')).map((name) => path.join(SCRIPTS, name)),
    INSTALL,
    path.join(HOSTS_PI, 'launcher', 'agentlan-pi.desktop.in'),
    path.join(HOSTS_PI, 'launcher', 'agentlan-pi.svg'),
    path.join(HOSTS_PI, 'web', 'page.html'),
    path.join(HOSTS_PI, 'web', 'app.js'),
    path.join(HOSTS_PI, 'web', 'client.js'),
    path.join(HOSTS_PI, 'src', 'desktop-page.js'),
    path.join(HOSTS_PI, 'README.md'),
  ];
  for (const file of repoFiles) {
    const content = await readFile(file, 'utf8');
    assert.equal(/\/home\/[A-Za-z0-9._-]+/.test(content), false, `${path.basename(file)} must not hardcode a home path`);
    assert.equal(content.includes('/Users/'), false, `${path.basename(file)} must not hardcode a macOS path`);
  }
  assert.equal(path.isAbsolute(path.join(SCRIPTS, 'serve.sh')), true);
  assert.equal(path.join(SCRIPTS, 'serve.sh').startsWith('/'), true);
});

test('standalone Pi terminal behavior is documented as not live-followed', async () => {
  const readme = await readFile(path.join(HOSTS_PI, 'README.md'), 'utf8');
  assert.match(readme, /standalone Pi terminal/i);
  assert.match(readme, /not live-followed/i);
  const page = await readFile(path.join(HOSTS_PI, 'web', 'page.html'), 'utf8');
  assert.match(page, /not live-followed/i);
});

test('launcher install/uninstall writes a valid AgentLAN Pi desktop entry in a temp home', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-launcher-install-'));
  try {
    const home = path.join(root, 'home');
    const dataHome = path.join(root, 'share');
    const desktopDir = path.join(root, 'Desktop');
    const binDir = path.join(root, 'bin');
    await mkdir(home, { recursive: true });
    await mkdir(binDir, { recursive: true });
    const fakeTerminal = path.join(binDir, 'fake-terminal');
    await writeFile(fakeTerminal, '#!/bin/sh\nexit 0\n', 'utf8');
    await chmod(fakeTerminal, 0o755);
    const env = {
      ...process.env,
      HOME: home,
      XDG_DATA_HOME: dataHome,
      AGENTLAN_PI_DESKTOP_DIR: desktopDir,
      AGENTLAN_PI_TERMINAL: fakeTerminal,
    };
    const menuLink = path.join(dataHome, 'applications', 'agentlan-pi.desktop');
    const desktopLink = path.join(desktopDir, 'AgentLAN Pi.desktop');

    const installed = await run('bash', [INSTALL], { env });
    assert.equal(installed.code, 0, installed.stderr);
    assert.match(installed.stdout, /Installed:/);
    assert.match(installed.stdout, /AgentLAN Pi/);
    const desktopFile = await readFile(menuLink, 'utf8');
    assert.match(desktopFile, /^\[Desktop Entry\]/);
    assert.match(desktopFile, /^Name=AgentLAN Pi$/m);
    assert.match(desktopFile, /^Terminal=false$/m);
    assert.match(desktopFile, /^Type=Application$/m);
    assert.ok(desktopFile.includes(`Exec=${fakeTerminal} -e "${LIVE}"`));
    assert.ok(desktopFile.includes(`Path=${HOSTS_PI}`));
    assert.ok(desktopFile.includes(`Icon=${path.join(HOSTS_PI, 'launcher', 'agentlan-pi.svg')}`));
    assert.equal((await lstat(desktopLink)).isSymbolicLink(), true);
    assert.equal(await readFile(desktopLink, 'utf8'), desktopFile);

    const validate = spawnSync('desktop-file-validate', [menuLink], { encoding: 'utf8' });
    if (validate.error === undefined) assert.equal(validate.status, 0, validate.stderr);

    const status = await run('bash', [INSTALL, 'status'], { env });
    assert.equal(status.code, 0);
    assert.ok(status.stdout.includes(menuLink));
    assert.ok(status.stdout.includes(desktopLink));

    const removed = await run('bash', [INSTALL, 'uninstall'], { env });
    assert.equal(removed.code, 0, removed.stderr);
    await assert.rejects(stat(menuLink), (error) => error.code === 'ENOENT');
    await assert.rejects(stat(desktopLink), (error) => error.code === 'ENOENT');
    const statusAfter = await run('bash', [INSTALL, 'status'], { env });
    assert.match(statusAfter.stdout, /not installed/);
    // Install/uninstall stayed inside the temporary HOME tree.
    assert.ok((await readdir(root)).includes('home'));
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

async function createLauncherEnvironment() {
  const env = await createTestEnv();
  const home = path.join(env.root, 'home');
  await mkdir(home, { recursive: true });
  const runtimeDir = path.join(env.root, 'run');
  const pinFile = path.join(env.root, 'pin');
  const wrapper = path.join(env.root, 'pi-wrapper.sh');
  const escapedNode = process.execPath.replace(/'/g, "'\\''");
  const escapedStub = STUB_PATH.replace(/'/g, "'\\''");
  await writeFile(wrapper, `#!/bin/sh\nexec '${escapedNode}' '${escapedStub}' "$@"\n`, 'utf8');
  await chmod(wrapper, 0o755);
  const scriptEnv = {
    ...process.env,
    HOME: home,
    AGENTLAN_PI_RUNTIME_DIR: runtimeDir,
    AGENTLAN_PI_PIN_FILE: pinFile,
    AGENTLAN_PI_SESSION_DIR: env.sessionDir,
    AGENTLAN_PI_PORT: '0',
    AGENTLAN_PI_HOST: '127.0.0.1',
    AGENTLAN_PI_ROOTS: env.root,
    AGENTLAN_PI_NAME: 'Launcher Pi',
    AGENTLAN_PI_IDLE_MS: '60000',
    PI_BIN: wrapper,
    STUB_PI_LOG: env.logPath,
    STUB_PI_SESSION_DIR: env.sessionDir,
    STUB_PI_MODELS: JSON.stringify([{ id: 'stub-model', name: 'Stub Model', provider: 'stub', reasoning: true, input: ['text', 'image'] }]),
    STUB_PI_THINKING: JSON.stringify(['off', 'low', 'medium', 'high']),
    STUB_PI_STATE_MODEL: JSON.stringify({ id: 'stub-model', provider: 'stub' }),
  };
  return {
    env,
    home,
    runtimeDir,
    pinFile,
    wrapper,
    scriptEnv,
    statePath: path.join(runtimeDir, 'host.json'),
    async cleanup() {
      await run('bash', [path.join(SCRIPTS, 'stop.sh')], { env: scriptEnv }).catch(() => {});
      await env.cleanup();
    },
  };
}

test('serve/status/stop scripts start the host with a stub Pi and never prompt a model', async () => {
  const setup = await createLauncherEnvironment();
  try {
    const served = await run('bash', [path.join(SCRIPTS, 'serve.sh'), '--log-level', 'warn'], { env: setup.scriptEnv });
    assert.equal(served.code, 0, `${served.stdout}\n${served.stderr}`);
    assert.match(served.stdout, /AgentLAN Pi host running/);
    assert.match(served.stdout, /Desktop page: http:\/\/127\.0\.0\.1:\d+\//);
    assert.match(served.stdout, /Pairing URI:/);

    const stateText = await readFile(setup.statePath, 'utf8');
    const state = JSON.parse(stateText);
    assert.equal(Number.isInteger(state.pid) && state.pid > 0, true);
    assert.equal(processAlive(state.pid), true);
    assert.equal(Number.isInteger(state.port) && state.port > 0, true);
    assert.equal(state.loopbackUrl, `http://127.0.0.1:${state.port}/`);
    assert.equal(state.host, '127.0.0.1');
    assert.equal(state.name, 'Launcher Pi');
    assert.equal(state.version, '0.1.0');
    assert.match(state.pin, /^\d{6}$/);
    assert.equal(state.pin, (await readFile(setup.pinFile, 'utf8')).trim());
    assert.equal(Array.isArray(state.pairingUris) && state.pairingUris.length > 0, true);
    assert.ok(state.pairingUris[0].includes('harness=pi'));
    assert.ok(state.pairingUris[0].includes(`port=${state.port}`));
    assert.equal((await stat(setup.statePath)).mode & 0o777, 0o600);
    assert.equal((await stat(setup.runtimeDir)).mode & 0o777, 0o700);
    assert.equal((await stat(setup.pinFile)).mode & 0o777, 0o600);

    const info = await (await fetch(`${state.loopbackUrl}agentlan/v1/info`)).json();
    assert.equal(info.harness, 'pi');
    assert.equal(info.name, 'Launcher Pi');
    const page = await (await fetch(state.loopbackUrl)).text();
    assert.ok(page.includes('id="new-chat-button"'));
    assert.ok(page.includes('data-pin'));
    assert.ok(page.includes('<svg class="qr"'));

    const stubRecords = await readStubLog(setup.env.logPath);
    const spawns = stubRecords.filter((record) => record.event === 'spawn');
    assert.ok(spawns.length >= 1, 'the catalog probe used the stub Pi process');
    assert.equal(spawns.every((record) => record.probe === true), true, 'no session child starts before a prompt');
    const commands = stubRecords.filter((record) => record.event === 'command');
    // The catalog probe also asks Pi for each model's new-chat thinking level
    // through set_model/get_state (control commands only, never a prompt).
    assert.deepEqual(
      [...new Set(commands.map((record) => record.command))].sort(),
      ['get_available_models', 'get_available_thinking_levels', 'get_state', 'set_model', 'set_thinking_level'],
    );
    assert.equal(commands.some((record) => record.command === 'prompt'), false);
    assert.equal(stubRecords.some((record) => record.event === 'run_end'), false);

    const outLog = await readFile(path.join(setup.runtimeDir, 'host.out.log'), 'utf8');
    const errLog = await readFile(path.join(setup.runtimeDir, 'host.err.log'), 'utf8');
    assert.equal(outLog.includes(state.pin), false, 'stdout log must not contain the PIN');
    assert.equal(errLog.includes(state.pin), false, 'stderr log must not contain the PIN');
    assert.equal((await stat(path.join(setup.runtimeDir, 'host.err.log'))).mode & 0o777, 0o600);

    const status = await run('bash', [path.join(SCRIPTS, 'status.sh')], { env: setup.scriptEnv });
    assert.equal(status.code, 0);
    assert.match(status.stdout, /AgentLAN Pi host: running/);
    assert.ok(status.stdout.includes(state.loopbackUrl));

    const again = await run('bash', [path.join(SCRIPTS, 'serve.sh')], { env: setup.scriptEnv });
    assert.equal(again.code, 3);
    assert.match(again.stdout, /already running/);
    assert.equal(JSON.parse(await readFile(setup.statePath, 'utf8')).pid, state.pid);

    const stopped = await run('bash', [path.join(SCRIPTS, 'stop.sh')], { env: setup.scriptEnv });
    assert.equal(stopped.code, 0, stopped.stderr);
    assert.match(stopped.stdout, /stopped/);
    await assert.rejects(stat(setup.statePath), (error) => error.code === 'ENOENT');
    await waitUntil(() => !processAlive(state.pid), { label: 'host process exit' });
    const statusAfter = await run('bash', [path.join(SCRIPTS, 'status.sh')], { env: setup.scriptEnv });
    assert.equal(statusAfter.code, 3);
    assert.match(statusAfter.stdout, /stopped/);
    const stoppedAgain = await run('bash', [path.join(SCRIPTS, 'stop.sh')], { env: setup.scriptEnv });
    assert.equal(stoppedAgain.code, 0);
    assert.match(stoppedAgain.stdout, /not running/);
    const stubAfter = await readStubLog(setup.env.logPath);
    assert.equal(stubAfter.some((record) => record.event === 'command' && record.command === 'prompt'), false);
  } finally {
    await setup.cleanup();
  }
});

test('the desktop launcher starts the host without a model prompt and stops it on SIGTERM', async () => {
  const setup = await createLauncherEnvironment();
  let launcher = null;
  try {
    launcher = spawn('bash', [LIVE, '--no-browser', '--log-level', 'warn'], {
      env: setup.scriptEnv,
      cwd: HOSTS_PI,
      stdio: ['ignore', 'pipe', 'pipe'],
    });
    let launcherOut = '';
    let launcherErr = '';
    launcher.stdout.on('data', (chunk) => { launcherOut += String(chunk); });
    launcher.stderr.on('data', (chunk) => { launcherErr += String(chunk); });

    await waitUntil(async () => {
      try {
        const state = JSON.parse(await readFile(setup.statePath, 'utf8'));
        return processAlive(state.pid);
      } catch {
        return false;
      }
    }, { label: 'launcher-started host state' });
    const state = JSON.parse(await readFile(setup.statePath, 'utf8'));
    assert.equal(state.name, 'Launcher Pi');
    assert.equal(processAlive(state.pid), true);
    assert.match(state.loopbackUrl, /^http:\/\/127\.0\.0\.1:\d+\/$/);
    await waitUntil(() => launcherOut.includes('Opening the AgentLAN Pi desktop page'), { label: 'launcher page message' });
    assert.match(launcherOut, /Desktop page: http:\/\/127\.0\.0\.1:\d+\//);
    assert.equal(launcherErr.includes(state.pin), false);

    const launchStub = await readStubLog(setup.env.logPath);
    assert.equal(launchStub.some((record) => record.event === 'command' && record.command === 'prompt'), false);
    assert.equal(launchStub.filter((record) => record.event === 'spawn' && record.probe !== true).length, 0);

    // A second launcher while the host is running reports the existing host
    // and does not start another one.
    const second = await run('bash', [LIVE, '--no-browser'], { env: setup.scriptEnv });
    assert.equal(second.code, 0, second.stderr);
    assert.match(second.stdout, /already running/);
    assert.equal(JSON.parse(await readFile(setup.statePath, 'utf8')).pid, state.pid);
    const afterSecond = await readStubLog(setup.env.logPath);
    assert.equal(afterSecond.filter((record) => record.event === 'spawn').length, launchStub.filter((record) => record.event === 'spawn').length);

    const exitPromise = new Promise((resolve) => {
      launcher.once('close', (code, signal) => resolve({ code, signal }));
    });
    launcher.kill('SIGTERM');
    const exit = await Promise.race([
      exitPromise,
      sleep(8000).then(() => ({ code: 'timeout', signal: null })),
    ]);
    assert.notEqual(exit.code, 'timeout', 'launcher should exit after SIGTERM');
    assert.equal(exit.code === 130 || exit.signal === 'SIGTERM', true, `unexpected launcher exit: ${JSON.stringify(exit)}`);
    launcher = null;
    await waitUntil(() => !processAlive(state.pid), { label: 'host stopped by launcher cleanup' });
    await assert.rejects(stat(setup.statePath), (error) => error.code === 'ENOENT');
    const status = await run('bash', [path.join(SCRIPTS, 'status.sh')], { env: setup.scriptEnv });
    assert.equal(status.code, 3);
  } finally {
    if (launcher) {
      try { launcher.kill('SIGKILL'); } catch { /* ignore */ }
    }
    await setup.cleanup();
  }
});
