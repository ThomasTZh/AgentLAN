import test from 'node:test';
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createTestEnv, startTestPiHost, STUB_PATH, TEST_PIN } from '../test-support/pi-harness.js';
import { login as sharedLogin, rawUpgrade } from '../../shared/test-support/harness.js';
import { DEFAULT_PORTS, CAPABILITY_KEYS, defaultPinPath } from '../../shared/src/index.js';
import { handleDesktopPage, renderPairingPage } from '../src/desktop-page.js';
import { PiHost } from '../src/pi-host.js';
import { HELP_TEXT, VERSION, buildHostOptions, parseCliArgs } from '../src/cli.js';

const execFileAsync = promisify(execFile);
const CLI_PATH = fileURLToPath(new URL('../src/cli.js', import.meta.url));

test('default port and PIN path match the protocol for Pi', () => {
  assert.equal(DEFAULT_PORTS.pi, 7691);
  assert.match(defaultPinPath('pi'), /\/\.config\/agentlan\/pi\/pin$/);
  const host = new PiHost({ pin: TEST_PIN, env: {}, home: '/tmp/agentlan-home', catalogProbe: false });
  assert.equal(host.portOption, 7691);
  assert.equal(host.sessionDir, path.join('/tmp/agentlan-home', '.pi', 'agent', 'sessions'));
  assert.equal(host.name.startsWith('Pi on '), true);
});

test('/info reports Pi harness, capabilities, auth and endpoints without secrets', async () => {
  const t = await startTestPiHost();
  try {
    const info = await t.http('/agentlan/v1/info');
    assert.equal(info.status, 200);
    assert.equal(info.body.protocol, 1);
    assert.equal(info.body.harness, 'pi');
    assert.equal(info.body.name, 'Test Pi');
    assert.equal(info.body.version, '0.1.0');
    assert.equal(info.body.auth.cookie, 'agentlan_session');
    assert.equal(info.body.auth.pinLength, 6);
    assert.equal(info.body.endpoints.ws, '/agentlan/v1/ws');
    assert.equal(info.body.endpoints.download, '/agentlan/v1/download');
    assert.equal(info.body.upload.maxFileBytes, 26214400);
    assert.equal(info.body.upload.maxFiles, 4);
    for (const key of CAPABILITY_KEYS) assert.equal(typeof info.body.capabilities[key], 'boolean', key);
    assert.deepEqual(
      {
        rename: info.body.capabilities.rename,
        delete: info.body.capabilities.delete,
        pin: info.body.capabilities.pin,
        archive: info.body.capabilities.archive,
        search: info.body.capabilities.search,
        create: info.body.capabilities.create,
        browse: info.body.capabilities.browse,
        modelPicker: info.body.capabilities.modelPicker,
        thinkingPicker: info.body.capabilities.thinkingPicker,
        images: info.body.capabilities.images,
        files: info.body.capabilities.files,
        editMessage: info.body.capabilities.editMessage,
        retryMessage: info.body.capabilities.retryMessage,
        stop: info.body.capabilities.stop,
        interactions: info.body.capabilities.interactions,
        alerts: info.body.capabilities.alerts,
        deliveryTicks: info.body.capabilities.deliveryTicks,
        liveFollow: info.body.capabilities.liveFollow,
        sandboxPolicy: info.body.capabilities.sandboxPolicy,
        agentUpdates: info.body.capabilities.agentUpdates,
        fileDownload: info.body.capabilities.fileDownload,
        questionCustomAnswers: info.body.capabilities.questionCustomAnswers,
        autocomplete: info.body.capabilities.autocomplete,
        hostCommands: info.body.capabilities.hostCommands,
        queue: info.body.capabilities.queue,
        steer: info.body.capabilities.steer,
      },
      {
        rename: true,
        delete: true,
        pin: false,
        archive: false,
        search: true,
        create: true,
        browse: true,
        modelPicker: true,
        thinkingPicker: true,
        images: true,
        files: true,
        editMessage: false,
        retryMessage: false,
        stop: true,
        interactions: true,
        alerts: true,
        deliveryTicks: true,
        liveFollow: true,
        sandboxPolicy: false,
        agentUpdates: false,
        fileDownload: true,
        questionCustomAnswers: false,
        autocomplete: true,
        hostCommands: true,
        queue: true,
        steer: true,
      },
    );
    assert.equal('sandbox' in info.body, false, 'Pi reports no sandbox policy');
    assert.equal(info.text.includes(TEST_PIN), false);
    assert.equal(info.text.includes('agentlan_session='), false);
  } finally {
    await t.cleanup();
  }
});

test('PIN login, cookie-gated WebSocket upgrade and rate limiting', async () => {
  const t = await startTestPiHost({ piOptions: { maxFailedAttempts: 2, lockoutMs: 5000 } });
  try {
    const missingCookie = await rawUpgrade(t.wsUrl);
    assert.equal(missingCookie.upgraded, false);
    assert.equal(missingCookie.status, 401);
    assert.equal(missingCookie.body.code, 'unauthorized');

    const firstFailure = await t.login('000000');
    assert.equal(firstFailure.status, 401);
    assert.equal(firstFailure.body.data.remainingAttempts, 1);
    const secondFailure = await t.login('000000');
    assert.equal(secondFailure.status, 429);
    assert.equal(secondFailure.body.code, 'unauthorized');
    assert.equal(secondFailure.body.data.remainingAttempts, 0);
    assert.ok(Number(secondFailure.headers.get('retry-after')) >= 1);
    const locked = await t.login(TEST_PIN);
    assert.equal(locked.status, 429);
  } finally {
    await t.cleanup();
  }

  const fresh = await startTestPiHost();
  try {
    const wrongOnce = await fresh.login('000000');
    assert.equal(wrongOnce.status, 401);
    const good = await fresh.login(TEST_PIN);
    assert.equal(good.status, 200);
    assert.equal(good.body.ok, true);
    assert.equal(good.body.harness, 'pi');
    assert.equal(good.body.protocol, 1);
    assert.ok(good.cookie.startsWith('agentlan_session='));
    const hello = await fresh.http('/agentlan/v1/info');
    assert.equal(hello.status, 200);
  } finally {
    await fresh.cleanup();
  }
});

test('hello advertises Pi models, thinking levels and defaults', async () => {
  const t = await startTestPiHost();
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    assert.equal(hello.protocol, 1);
    assert.equal(hello.harness, 'pi');
    assert.equal(hello.name, 'Test Pi');
    assert.equal(typeof hello.serverTime, 'number');
    assert.deepEqual(hello.models.map((model) => model.id), ['stub/stub-model', 'stub/stub-fast']);
    assert.equal(hello.models[0].label, 'Stub Model');
    assert.equal(hello.models[0].provider, 'stub');
    assert.equal(hello.models[0].supportsVision, true);
    assert.equal(hello.models[0].supportsThinking, true);
    assert.deepEqual(hello.models[0].thinking, [
      { id: 'off', label: 'Off' },
      { id: 'low', label: 'Low' },
      { id: 'medium', label: 'Medium' },
      { id: 'high', label: 'High' },
    ]);
    assert.equal(hello.models[0].defaultThinking, 'low');
    assert.equal(hello.models[1].supportsThinking, false);
    assert.deepEqual(hello.models[1].thinking, []);
    assert.deepEqual(hello.thinking.map((level) => level.id), ['off', 'low', 'medium', 'high']);
    assert.equal(hello.hello, undefined);
    assert.equal(hello.defaultModel, 'stub/stub-model');
    assert.equal(hello.defaultThinking, 'low');
    // Pi has no sandbox/permission layer: the capability is false and no policy is sent.
    assert.equal(hello.capabilities.sandboxPolicy, false);
    assert.equal('sandbox' in hello, false);
    // Pi has no subagent or agent-team runtime: no normalized agentUpdate rows.
    assert.equal(hello.capabilities.agentUpdates, false);
    assert.equal(hello.capabilities.fileDownload, true);
    // Pi's select/input/editor dialogs have no ask-questions custom option row.
    assert.equal(hello.capabilities.questionCustomAnswers, false);
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('authenticated Pi download streams a readable file outside workspace roots', async () => {
  const t = await startTestPiHost();
  const outside = await mkdtemp(path.join(os.tmpdir(), 'agentlan-pi-download-'));
  try {
    const file = path.join(outside, 'Pi report résumé 2026.txt');
    const content = 'Pi host download outside workspace roots\n';
    await writeFile(file, content);
    const { cookie } = await t.login();
    const url = `${t.baseUrl}/agentlan/v1/download?path=${encodeURIComponent(file)}`;

    const unauth = await fetch(url);
    assert.equal(unauth.status, 401);
    const response = await fetch(url, { headers: { Cookie: cookie } });
    assert.equal(response.status, 200);
    assert.equal(response.headers.get('content-type'), 'application/octet-stream');
    assert.equal(response.headers.get('content-length'), String(Buffer.byteLength(content)));
    assert.match(response.headers.get('content-disposition'), /filename\*=UTF-8''Pi%20report%20r%C3%A9sum%C3%A9%202026\.txt/);
    assert.equal(await response.text(), content);

    const directory = await fetch(`${t.baseUrl}/agentlan/v1/download?path=${encodeURIComponent(outside)}`, {
      headers: { Cookie: cookie },
    });
    assert.equal(directory.status, 400);
    assert.equal((await directory.json()).code, 'bad-request');
  } finally {
    await t.cleanup();
    await rm(outside, { recursive: true, force: true });
  }
});

test('loopback pairing page shows PIN and pairing URI, non-loopback never sees the PIN', async () => {
  const t = await startTestPiHost();
  try {
    const page = await t.http('/');
    assert.equal(page.status, 200);
    assert.match(page.headers.get('content-type'), /text\/html/);
    assert.equal(page.headers.get('cache-control'), 'no-store');
    assert.equal(page.headers.get('x-content-type-options'), 'nosniff');
    assert.ok(page.text.includes(TEST_PIN));
    assert.ok(page.text.includes('agentlan://pair?'));
    assert.ok(page.text.includes('harness=pi'));
    assert.ok(page.text.includes(String(t.host.port)));
    assert.ok(page.text.includes('Test Pi'));

    const pairing = await t.http('/pairing');
    assert.equal(pairing.status, 200);
    assert.ok(pairing.text.includes(TEST_PIN));

    const info = t.host.pairingInfo();
    assert.equal(info.pin, TEST_PIN);
    assert.ok(info.pairingUris.some((uri) => uri.includes(`port=${t.host.port}`)));

    const renderDirect = renderPairingPage({ name: 'Pi', version: '0.1.0', port: 7691, pin: '654321', addresses: ['192.168.1.9'], pairingUris: ['agentlan://pair?v=1&host=192.168.1.9&port=7691&pin=654321&harness=pi'] });
    assert.ok(renderDirect.includes('654321'));
    assert.ok(renderDirect.includes('192.168.1.9:7691'));
  } finally {
    await t.cleanup();
  }

  // Direct handler check: a LAN (non-loopback) peer is denied without the PIN.
  const makeResponse = () => {
    const headers = new Map();
    return {
      statusCode: 0,
      headers,
      body: '',
      setHeader(name, value) { headers.set(name.toLowerCase(), value); },
      end(chunk) { this.body = Buffer.isBuffer(chunk) ? chunk.toString('utf8') : String(chunk ?? ''); },
    };
  };
  const req = { method: 'GET' };
  const buildInfo = () => ({ name: 'Pi', version: '0.1.0', port: 7691, pin: '654321', addresses: [], pairingUris: [] });
  const deniedRes = makeResponse();
  const handled = handleDesktopPage({
    req,
    res: deniedRes,
    url: new URL('http://agentlan.local/'),
    remoteAddress: '192.168.1.50',
    isLoopback: (address) => address === '127.0.0.1',
    buildInfo,
  });
  assert.equal(handled, true);
  assert.equal(deniedRes.statusCode, 403);
  assert.equal(deniedRes.body.includes('654321'), false);
  assert.match(deniedRes.body, /Loopback only/);

  const allowedRes = makeResponse();
  assert.equal(handleDesktopPage({
    req,
    res: allowedRes,
    url: new URL('http://agentlan.local/'),
    remoteAddress: '127.0.0.1',
    isLoopback: (address) => address === '127.0.0.1',
    buildInfo,
  }), true);
  assert.equal(allowedRes.statusCode, 200);
  assert.ok(allowedRes.body.includes('654321'));

  const otherRes = makeResponse();
  assert.equal(handleDesktopPage({
    req,
    res: otherRes,
    url: new URL('http://agentlan.local/unknown'),
    remoteAddress: '127.0.0.1',
    isLoopback: () => true,
    buildInfo,
  }), false);
});

test('logs never contain the PIN or session cookie and the peer guard stays LAN-only', async () => {
  const t = await startTestPiHost({ logLevel: 'debug' });
  try {
    await t.http('/agentlan/v1/info');
    const wrong = await t.login('000000');
    assert.equal(wrong.status, 401);
    const good = await t.login(TEST_PIN);
    assert.equal(good.status, 200);
    const ws = await t.connect(good.cookie);
    await ws.request('sessions.list', {});
    await ws.close();
    assert.ok(t.logs.length > 0);
    const joined = t.logs.join('\n');
    assert.equal(joined.includes(TEST_PIN), false);
    assert.equal(/agentlan_session=[A-Za-z0-9_-]{10,}/.test(joined), false);
    assert.equal(t.host.server.peerGuard('8.8.8.8'), false);
    assert.equal(t.host.server.peerGuard('100.64.1.2'), false);
    assert.equal(t.host.server.peerGuard('192.168.1.20'), true);
    assert.equal(t.host.server.peerGuard('127.0.0.1'), true);
  } finally {
    await t.cleanup();
  }
});

test('a PIN file is created with mode 0600 on first start and the generated PIN logs in', async () => {
  const env = await createTestEnv();
  const pinFile = path.join(env.root, 'pin');
  const host = new PiHost({
    name: 'PIN file host',
    host: '127.0.0.1',
    port: 0,
    pinFile,
    home: env.root,
    workspaceRoots: [env.root],
    sessionDir: env.sessionDir,
    piBinary: process.execPath,
    piArgsPrefix: [STUB_PATH],
    piEnv: { STUB_PI_LOG: env.logPath, STUB_PI_SESSION_DIR: env.sessionDir },
    mdns: false,
    printBanner: false,
    logLevel: 'silent',
    catalogProbe: false,
    models: [],
    thinking: [],
  });
  try {
    await host.start();
    const pin = (await readFile(pinFile, 'utf8')).trim();
    assert.match(pin, /^\d{6}$/);
    assert.equal((await stat(pinFile)).mode & 0o777, 0o600);
    assert.equal((await stat(path.dirname(pinFile))).mode & 0o777, 0o700);
    const login = await sharedLogin(`http://127.0.0.1:${host.port}`, pin);
    assert.equal(login.status, 200);
    assert.ok(login.cookie);
    const info = await (await fetch(`http://127.0.0.1:${host.port}/agentlan/v1/info`)).json();
    assert.equal(info.auth.pinLength, 6);
    assert.equal(JSON.stringify(info).includes(pin), false);
  } finally {
    await host.stop().catch(() => {});
    await env.cleanup();
  }
});

test('unsupported Pi capabilities are rejected with the documented messages', async () => {
  const t = await startTestPiHost({ fixtures: true });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');
    const fixture = '11111111-1111-4111-8111-111111111111';
    await assert.rejects(
      ws.request('sessions.pin', { sessionId: fixture, pinned: true }),
      (error) => error.code === 'not-supported' && error.message === 'Not supported yet: pinning chats.',
    );
    await assert.rejects(
      ws.request('sessions.archive', { sessionId: fixture, archived: true }),
      (error) => error.code === 'not-supported' && error.message === 'Not supported yet: archiving chats.',
    );
    await assert.rejects(
      ws.request('session.prompt', { sessionId: fixture, text: 'edit', editOf: 'u_e1' }),
      (error) => error.code === 'not-supported' && error.message === 'Not supported yet: editing messages.',
    );
    await assert.rejects(
      ws.request('session.prompt', { sessionId: fixture, retryOf: 'a_e2_a1' }),
      (error) => error.code === 'not-supported' && error.message === 'Not supported yet: retrying messages.',
    );
    // Capability gating happens before parameter validation.
    await assert.rejects(
      ws.request('sessions.archive', {}),
      (error) => error.code === 'not-supported' && error.message === 'Not supported yet: archiving chats.',
    );
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('CLI argument parsing and help entry work without starting a host', async () => {
  const parsed = parseCliArgs(['--port', '7692', '--root', '/a', '--root', '/b', '--no-mdns', '--idle-ms', '500']);
  assert.equal(parsed.port, 7692);
  assert.deepEqual(parsed.roots, ['/a', '/b']);
  assert.equal(parsed.mdns, false);
  assert.equal(parsed.idleTimeoutMs, 500);
  const options = buildHostOptions(parsed, { PI_BIN: '/tmp/pi-bin' });
  assert.equal(options.port, 7692);
  assert.deepEqual(options.workspaceRoots, ['/a', '/b']);
  assert.equal(options.piBinary, '/tmp/pi-bin');
  assert.equal(options.mdns, false);
  assert.equal(options.version, VERSION);
  assert.throws(() => parseCliArgs(['--bogus']), /Unknown option/);
  assert.throws(() => parseCliArgs(['--port', 'abc']), /--port must be an integer/);

  const help = await execFileAsync(process.execPath, [CLI_PATH, '--help']);
  assert.equal(help.stdout, HELP_TEXT);
  const version = await execFileAsync(process.execPath, [CLI_PATH, '--version']);
  assert.equal(version.stdout.trim(), VERSION);
  assert.ok(HELP_TEXT.includes('--port'));
  assert.ok(HELP_TEXT.includes(String(DEFAULT_PORTS.pi)));
});
