import test from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { mkdtemp, readFile, rm, stat } from 'node:fs/promises';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import {
  connectWs,
  createFakeAdapter,
  httpRequest,
  login,
  rawHttpRequest,
  rawUpgrade,
  startTestServer,
  uploadFiles,
} from '../test-support/harness.js';
import { CAPABILITY_KEYS, HostError, createHostServer } from '../src/index.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function makeClock(start = 1_700_000_000_000) {
  let now = start;
  const fn = () => now;
  fn.advance = (ms) => {
    now += ms;
  };
  return fn;
}

async function openClient(server, t) {
  const session = await login(server.baseUrl, server.pin);
  assert.equal(session.status, 200);
  const client = await connectWs(server.wsUrl, session.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');
  return { client, cookie: session.cookie };
}

test('info endpoint advertises the host and unknown routes return not-found', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());

  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.match(info.headers.get('content-type'), /^application\/json/);
  assert.equal(info.headers.get('cache-control'), 'no-store');
  assert.equal(info.body.protocol, 1);
  assert.equal(info.body.harness, 'dsh');
  assert.equal(info.body.name, 'Test DSH');
  assert.equal(info.body.version, '1.2.3');
  assert.equal(info.body.auth.cookie, 'agentlan_session');
  assert.equal(info.body.auth.pinLength, 6);
  assert.deepEqual(info.body.endpoints, {
    info: '/agentlan/v1/info',
    login: '/agentlan/v1/login',
    logout: '/agentlan/v1/logout',
    upload: '/agentlan/v1/upload',
    download: '/agentlan/v1/download',
    ws: '/agentlan/v1/ws',
  });
  assert.equal(info.body.upload.maxFileBytes, 25 * 1024 * 1024);
  assert.equal(info.body.upload.maxFiles, 4);
  assert.deepEqual(Object.keys(info.body.capabilities).sort(), [...CAPABILITY_KEYS].sort());
  assert.equal(info.body.capabilities.pin, true);
  assert.ok(!JSON.stringify(info.body).includes(server.pin));

  const wrongMethod = await httpRequest(server.baseUrl, '/agentlan/v1/info', { method: 'POST', body: {} });
  assert.equal(wrongMethod.status, 405);
  assert.equal(wrongMethod.body.code, 'bad-request');

  const unknown = await httpRequest(server.baseUrl, '/agentlan/v1/nope');
  assert.equal(unknown.status, 404);
  assert.deepEqual(unknown.body, { type: 'error', code: 'not-found', message: 'Unknown endpoint.' });
});

test('peer guard refuses loopback when loopback peers are disabled', async () => {
  const server = await startTestServer({ allowLoopback: false });
  try {
    const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
    assert.equal(info.status, 403);
    assert.equal(info.body.code, 'unauthorized');
    assert.match(info.body.message, /private LAN peers only/);
    const upgrade = await rawUpgrade(server.wsUrl);
    assert.equal(upgrade.upgraded, false);
    assert.equal(upgrade.status, 403);
    assert.equal(upgrade.body.code, 'unauthorized');
  } finally {
    await server.close();
  }
});

test('login sets an HttpOnly session cookie, logout revokes it, malformed bodies are rejected', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());

  const wrong = await login(server.baseUrl, '000000');
  assert.equal(wrong.status, 401);
  assert.equal(wrong.body.code, 'unauthorized');
  assert.equal(wrong.body.message, 'Incorrect PIN.');
  assert.equal(wrong.body.data.remainingAttempts, 4);
  assert.equal(wrong.cookie, null);

  const good = await login(server.baseUrl, server.pin);
  assert.equal(good.status, 200);
  assert.equal(good.body.ok, true);
  assert.equal(good.body.protocol, 1);
  assert.equal(good.body.harness, 'dsh');
  assert.equal(good.body.name, 'Test DSH');
  assert.equal(typeof good.body.expiresAt, 'number');
  assert.ok(good.cookie);
  const setCookie = good.setCookies.join(';');
  assert.match(setCookie, /agentlan_session=[A-Za-z0-9_-]{40,}/);
  assert.match(setCookie, /HttpOnly/);
  assert.match(setCookie, /SameSite=Strict/);
  assert.match(setCookie, /Path=\//);
  assert.match(setCookie, /Max-Age=\d+/);

  // The cookie authenticates uploads.
  const uploaded = await uploadFiles(server.baseUrl, good.cookie, {
    sessionId: 's1',
    files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('hello') }],
  });
  assert.equal(uploaded.status, 200);

  const logout = await httpRequest(server.baseUrl, '/agentlan/v1/logout', { method: 'POST', headers: { Cookie: good.cookie } });
  assert.equal(logout.status, 200);
  assert.equal(logout.body.ok, true);
  assert.match(logout.setCookies.join(';'), /Max-Age=0/);

  // Signed-out uploads are rejected before the server reads or drains the body.
  const afterLogout = await httpRequest(server.baseUrl, '/agentlan/v1/upload', {
    method: 'POST',
    headers: { Cookie: good.cookie, 'Content-Type': 'multipart/form-data; boundary=abc' },
  });
  assert.equal(afterLogout.status, 401);
  assert.equal(afterLogout.body.code, 'unauthorized');
  assert.equal(server.adapter.calls.filter((call) => call.name === 'saveUpload').length, 1);

  const unauthenticatedLogout = await httpRequest(server.baseUrl, '/agentlan/v1/logout', { method: 'POST' });
  assert.equal(unauthenticatedLogout.status, 401);

  const badJson = await httpRequest(server.baseUrl, '/agentlan/v1/login', {
    method: 'POST',
    body: 'not json',
    headers: { 'Content-Type': 'application/json' },
  });
  assert.equal(badJson.status, 400);
  assert.equal(badJson.body.code, 'bad-request');

  const badPin = await httpRequest(server.baseUrl, '/agentlan/v1/login', { method: 'POST', body: { pin: 123456 } });
  assert.equal(badPin.status, 400);
  assert.equal(badPin.body.code, 'bad-request');

  const getLogin = await httpRequest(server.baseUrl, '/agentlan/v1/login');
  assert.equal(getLogin.status, 405);
});

test('failed logins lock out the peer IP and unlock after the lockout window', async () => {
  const clock = makeClock();
  const server = await startTestServer({ maxFailedAttempts: 3, lockoutMs: 30_000, now: clock });
  try {
    assert.equal((await login(server.baseUrl, '111111')).status, 401);
    assert.equal((await login(server.baseUrl, '111111')).status, 401);
    const locked = await login(server.baseUrl, '111111');
    assert.equal(locked.status, 429);
    assert.equal(locked.body.code, 'unauthorized');
    assert.equal(locked.body.data.remainingAttempts, 0);
    assert.match(locked.body.message, /Too many attempts/);
    assert.equal(locked.headers.get('retry-after'), '30');
    // Correct PIN is refused while locked.
    assert.equal((await login(server.baseUrl, server.pin)).status, 429);
    clock.advance(30_001);
    assert.equal((await login(server.baseUrl, server.pin)).status, 200);
    // Success clears the failure history.
    assert.equal((await login(server.baseUrl, '111111')).body.data.remainingAttempts, 2);
  } finally {
    await server.close();
  }
});

test('general HTTP rate limiting returns 429 with Retry-After', async () => {
  const server = await startTestServer({ httpRateLimit: { limit: 4, windowMs: 60_000 } });
  try {
    for (let index = 0; index < 4; index += 1) {
      assert.equal((await httpRequest(server.baseUrl, '/agentlan/v1/info')).status, 200);
    }
    const denied = await httpRequest(server.baseUrl, '/agentlan/v1/info');
    assert.equal(denied.status, 429);
    assert.equal(denied.body.code, 'unauthorized');
    assert.ok(denied.body.data.retryAfterMs > 59_000 && denied.body.data.retryAfterMs <= 60_000);
    assert.equal(denied.headers.get('retry-after'), '60');
  } finally {
    await server.close();
  }
});

test('upload endpoint authenticates, classifies files, and reports errors', async () => {
  const server = await startTestServer({ upload: { maxFileBytes: 16, maxFiles: 2, maxRequestBytes: 1024 } });
  try {
    // Signed-out uploads are rejected before the server reads or drains the body.
    const anonymous = await httpRequest(server.baseUrl, '/agentlan/v1/upload', {
      method: 'POST',
      headers: { 'Content-Type': 'multipart/form-data; boundary=abc' },
    });
    assert.equal(anonymous.status, 401);
    assert.equal(anonymous.body.code, 'unauthorized');
    assert.equal(server.adapter.calls.filter((call) => call.name === 'saveUpload').length, 0);

    const { cookie } = await login(server.baseUrl, server.pin);
    const ok = await uploadFiles(server.baseUrl, cookie, {
      sessionId: 's1',
      files: [
        { name: '../photo.png', mime: 'image/png', data: Buffer.from([1, 2, 3]) },
        { name: 'note.txt', mime: 'text/plain', data: Buffer.from('hello') },
      ],
    });
    assert.equal(ok.status, 200);
    assert.equal(ok.body.attachments.length, 2);
    assert.deepEqual(ok.body.attachments[0], {
      id: 'up_1',
      name: '../photo.png',
      mime: 'image/png',
      size: 3,
      kind: 'image',
      sha256: 'test-sha256',
    });
    assert.equal(ok.body.attachments[1].kind, 'file');
    const saveCalls = server.adapter.calls.filter((call) => call.name === 'saveUpload');
    assert.equal(saveCalls.length, 2);
    assert.equal(saveCalls[0].params.kind, 'image');
    assert.equal(saveCalls[0].params.sessionId, 's1');
    assert.equal(saveCalls[1].params.filename, 'note.txt');
    assert.equal(saveCalls[1].params.size, 5);

    const missingSession = await uploadFiles(server.baseUrl, cookie, {
      files: [{ name: 'a.txt', mime: 'text/plain', data: Buffer.from('x') }],
    });
    assert.equal(missingSession.status, 400);
    assert.equal(missingSession.body.code, 'bad-request');

    const noFiles = await uploadFiles(server.baseUrl, cookie, { sessionId: 's1', files: [] });
    assert.equal(noFiles.status, 400);
    assert.equal(noFiles.body.code, 'bad-request');

    const tooLarge = await uploadFiles(server.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'big.txt', mime: 'text/plain', data: Buffer.alloc(32, 1) }],
    });
    assert.equal(tooLarge.status, 413);
    assert.equal(tooLarge.body.code, 'upload-failed');

    const tooMany = await uploadFiles(server.baseUrl, cookie, {
      sessionId: 's1',
      files: [1, 2, 3].map((index) => ({ name: `f${index}.txt`, mime: 'text/plain', data: Buffer.from('x') })),
    });
    assert.equal(tooMany.status, 413);
    assert.equal(tooMany.body.code, 'upload-failed');

    // The server rejects this from the declared Content-Length before reading
    // the body, so send it without Node 24 fetch's early-close EPIPE behavior.
    const hugeRequest = await uploadFiles(server.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'huge.txt', mime: 'text/plain', data: Buffer.alloc(2000, 1) }],
      raw: true,
    });
    assert.equal(hugeRequest.status, 413);
    assert.equal(hugeRequest.body.code, 'upload-failed');

    const malformed = await httpRequest(server.baseUrl, '/agentlan/v1/upload', {
      method: 'POST',
      body: 'garbage',
      headers: { Cookie: cookie, 'Content-Type': 'multipart/form-data; boundary=abc' },
    });
    assert.equal(malformed.status, 400);
    assert.equal(malformed.body.code, 'bad-request');

    const notMultipart = await rawHttpRequest(server.baseUrl, '/agentlan/v1/upload', {
      method: 'POST',
      body: { hello: true },
      headers: { Cookie: cookie },
    });
    assert.equal(notMultipart.status, 400);
    assert.equal(notMultipart.body.code, 'bad-request');

    const getUpload = await httpRequest(server.baseUrl, '/agentlan/v1/upload', { headers: { Cookie: cookie } });
    assert.equal(getUpload.status, 405);
  } finally {
    await server.close();
  }
});

test('upload honours capabilities and maps adapter failures', async () => {
  const imageServer = await startTestServer({ capabilities: { images: false } });
  try {
    const { cookie } = await login(imageServer.baseUrl, imageServer.pin);
    const rejected = await uploadFiles(imageServer.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'pic.png', mime: 'image/png', data: Buffer.from([1, 2]) }],
    });
    assert.equal(rejected.status, 403);
    assert.equal(rejected.body.code, 'not-supported');
    assert.equal(rejected.body.message, 'Not supported yet: image attachments.');
    const ok = await uploadFiles(imageServer.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('x') }],
    });
    assert.equal(ok.status, 200);
  } finally {
    await imageServer.close();
  }

  const fileServer = await startTestServer({
    capabilities: { files: false },
    adapter: createFakeAdapter({
      saveUpload() {
        throw Object.assign(new Error('workspace missing'), { name: 'Error' });
      },
    }),
  });
  try {
    const { cookie } = await login(fileServer.baseUrl, fileServer.pin);
    const rejected = await uploadFiles(fileServer.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('x') }],
    });
    assert.equal(rejected.status, 403);
    assert.equal(rejected.body.code, 'not-supported');
    assert.equal(rejected.body.message, 'Not supported yet: file attachments.');
  } finally {
    await fileServer.close();
  }

  const workspaceErrorServer = await startTestServer({
    adapter: createFakeAdapter({
      saveUpload() {
        throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
      },
    }),
  });
  try {
    const { cookie } = await login(workspaceErrorServer.baseUrl, workspaceErrorServer.pin);
    const rejected = await uploadFiles(workspaceErrorServer.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('x') }],
    });
    assert.equal(rejected.status, 400);
    assert.equal(rejected.body.code, 'workspace-invalid');
  } finally {
    await workspaceErrorServer.close();
  }

  const crashServer = await startTestServer({
    adapter: createFakeAdapter({
      saveUpload() {
        throw new Error('disk on fire');
      },
    }),
  });
  try {
    const { cookie } = await login(crashServer.baseUrl, crashServer.pin);
    const rejected = await uploadFiles(crashServer.baseUrl, cookie, {
      sessionId: 's1',
      files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('x') }],
    });
    assert.equal(rejected.status, 500);
    assert.equal(rejected.body.code, 'upload-failed');
    assert.equal(rejected.body.message, 'Upload failed.');
  } finally {
    await crashServer.close();
  }
});

test('WebSocket upgrade requires authentication, a session cookie and the ws path', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());

  const noCookie = await rawUpgrade(server.wsUrl);
  assert.equal(noCookie.upgraded, false);
  assert.equal(noCookie.status, 401);
  assert.equal(noCookie.body.code, 'unauthorized');

  const badCookie = await rawUpgrade(server.wsUrl, { Cookie: 'agentlan_session=not-a-token' });
  assert.equal(badCookie.upgraded, false);
  assert.equal(badCookie.status, 401);

  const wrongPath = await rawUpgrade(server.wsUrl.replace('/agentlan/v1/ws', '/agentlan/v1/other'));
  assert.equal(wrongPath.upgraded, false);
  assert.equal(wrongPath.status, 404);

  const { cookie } = await login(server.baseUrl, server.pin);
  const badVersion = await rawUpgrade(server.wsUrl, { Cookie: cookie, 'Sec-WebSocket-Version': '8' });
  assert.equal(badVersion.upgraded, false);
  assert.equal(badVersion.status, 426);

  const ok = await rawUpgrade(server.wsUrl, { Cookie: cookie });
  assert.equal(ok.upgraded, true);
  assert.equal(ok.status, 101);
});

test('hello advertises protocol, capabilities, catalogs and clock', async (t) => {
  const now = makeClock(1_800_000_000_000);
  const server = await startTestServer({ now });
  t.after(() => server.close());
  const { cookie } = await login(server.baseUrl, server.pin);
  const client = await connectWs(server.wsUrl, cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.protocol, 1);
  assert.equal(hello.harness, 'dsh');
  assert.equal(hello.name, 'Test DSH');
  assert.equal(hello.version, '1.2.3');
  assert.equal(hello.serverTime, 1_800_000_000_000);
  assert.equal(hello.capabilities.pin, true);
  assert.equal(hello.capabilities.deliveryTicks, false);
  assert.deepEqual(hello.models, [
    { id: 'model-one', label: 'Model One' },
    { id: 'model-two', label: 'Model Two', supportsVision: true },
  ]);
  assert.deepEqual(hello.thinking, [
    { id: 'low', label: 'Low' },
    { id: 'high', label: 'High' },
  ]);
  assert.equal(hello.defaultModel, 'model-one');
  assert.equal(hello.defaultThinking, 'low');
  const serialized = JSON.stringify(hello);
  assert.ok(!serialized.includes(server.pin));
  assert.ok(!serialized.includes(cookie));
});

test('hello carries the host sandbox policy only when advertised and /info never exposes it', async (t) => {
  const sandbox = {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: '/home/test/project',
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    presets: [
      { id: 'read-only', label: 'Read Only' },
      { id: 'workspace-write', label: 'Workspace Write' },
    ],
    editable: false,
  };
  const server = await startTestServer({ capabilities: { sandboxPolicy: true }, sandbox });
  t.after(() => server.close());
  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.body.capabilities.sandboxPolicy, true);
  assert.equal('sandbox' in info.body, false, '/info is unauthenticated and carries no workspace paths');
  const { cookie } = await login(server.baseUrl, server.pin);
  const client = await connectWs(server.wsUrl, cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.sandboxPolicy, true);
  assert.deepEqual(hello.sandbox, sandbox);

  // A policy supplied without the capability is never sent on hello.
  const plain = await startTestServer({ sandbox });
  t.after(() => plain.close());
  const plainAuth = await login(plain.baseUrl, plain.pin);
  const plainClient = await connectWs(plain.wsUrl, plainAuth.cookie);
  t.after(() => plainClient.close());
  const plainHello = await plainClient.waitFor((message) => message.type === 'hello');
  assert.equal(plainHello.capabilities.sandboxPolicy, false);
  assert.equal('sandbox' in plainHello, false);
  assert.equal('sandbox' in (await httpRequest(plain.baseUrl, '/agentlan/v1/info')).body, false);
  // A malformed policy with the capability on fails at construction.
  await assert.rejects(() => startTestServer({ capabilities: { sandboxPolicy: true }, sandbox: { mode: '' } }), TypeError);
});

test('sandbox policies flow through session summaries, alerts and catalog updates', async (t) => {
  const adapter = createFakeAdapter();
  for (const session of adapter.sessions.values()) {
    session.sandbox = { mode: 'read-only', preset: 'read-only', editable: false };
  }
  const server = await startTestServer({
    adapter,
    capabilities: { sandboxPolicy: true, alerts: true },
    sandbox: { mode: 'workspace-write', preset: 'workspace-write', editable: false },
  });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const expectedSessionPolicy = { mode: 'read-only', preset: 'read-only', editable: false };
  const listed = await client.request('sessions.list', {});
  assert.deepEqual(listed.sessions.find((session) => session.id === 's1').sandbox, expectedSessionPolicy);
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(opened.session.sandbox, expectedSessionPolicy);

  // Alert copies enrich with the normalized session summary, sandbox included.
  const alertClient = await openClient(server, t);
  await alertClient.client.request('alerts.watch', { enabled: true });
  server.host.publish('s1', { type: 'run', runId: 'r1', status: 'finished', endedAt: 2000 });
  const runAlert = await alertClient.client.waitFor(
    (message) => message.type === 'run' && message.runId === 'r1',
    1000,
  );
  assert.deepEqual(runAlert.session.sandbox, expectedSessionPolicy);

  // A catalog update replaces the host policy; disabling the capability clears it.
  const replaced = server.host.applyCatalog({
    sandbox: { mode: 'danger-full-access', preset: 'danger-full-access', approval: 'never' },
    capabilities: { ...server.host.capabilities, sandboxPolicy: true },
  });
  assert.equal(replaced.changed, true);
  assert.equal(replaced.payload.sandbox.approval, 'never');
  const catalogEvent = await client.waitFor((message) => message.type === 'catalog', 1000);
  assert.deepEqual(catalogEvent.sandbox, {
    mode: 'danger-full-access',
    approval: 'never',
    preset: 'danger-full-access',
    editable: false,
  });
  const cleared = server.host.applyCatalog({
    capabilities: { ...server.host.capabilities, sandboxPolicy: false },
  });
  assert.equal(cleared.changed, true);
  assert.equal('sandbox' in cleared.payload, false);
  assert.equal(server.host.sandbox, undefined);
  const reconnected = await connectWs(server.wsUrl, (await login(server.baseUrl, server.pin)).cookie);
  t.after(() => reconnected.close());
  const hello = await reconnected.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.sandboxPolicy, false);
  assert.equal('sandbox' in hello, false);
});

test('command round-trips cover sessions, workspaces, prompt, stop and interactions', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const list = await client.request('sessions.list', {});
  assert.equal(list.sessions.length, 2);
  assert.equal(list.sessions[0].id, 's1');

  const search = await client.request('sessions.search', { query: 'first' });
  assert.equal(search.results.length, 1);
  assert.equal(search.results[0].match, 'title');

  const created = await client.request('sessions.create', { workspaceId: '/home/test/new', title: 'Brand new' });
  assert.equal(created.session.title, 'Brand new');
  assert.equal(created.session.workspaceId, '/home/test/new');

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.id, 's1');
  assert.equal(opened.transcript.items.length, 2);
  assert.deepEqual(opened.pendingInteractions, []);
  assert.equal(opened.activeRun, null);

  const renamed = await client.request('sessions.rename', { sessionId: 's1', title: 'Renamed chat' });
  assert.equal(renamed.session.title, 'Renamed chat');
  const renameEvent = await client.waitFor((message) => message.type === 'session');
  assert.equal(renameEvent.action, 'updated');
  assert.equal(renameEvent.sessionId, 's1');
  assert.equal(renameEvent.session.title, 'Renamed chat');

  const pinned = await client.request('sessions.pin', { sessionId: 's1', pinned: true });
  assert.equal(pinned.session.pinned, true);
  assert.equal((await client.waitFor((message) => message.type === 'session')).action, 'updated');

  const archived = await client.request('sessions.archive', { sessionId: 's1', archived: true });
  assert.equal(archived.session.archived, true);
  assert.equal((await client.waitFor((message) => message.type === 'session')).action, 'updated');

  const model = await client.request('session.setModel', { sessionId: 's1', model: 'model-two' });
  assert.equal(model.session.model, 'model-two');
  const thinking = await client.request('session.setThinking', { sessionId: 's1', thinking: 'high' });
  assert.equal(thinking.session.thinking, 'high');
  const autocomplete = await client.request('session.autocomplete', { sessionId: 's1', query: 'rev' });
  assert.deepEqual(autocomplete, {
    sessionId: 's1',
    trigger: '/',
    candidates: [{ kind: 'skill', name: 'code-review', description: 'Review changes.', insertText: '/code-review ' }],
  });
  const autocompleteCall = server.adapter.calls.find((call) => call.name === 'sessionAutocomplete');
  assert.deepEqual(autocompleteCall.params, { sessionId: 's1', query: 'rev' });

  const workspaces = await client.request('workspace.list', {});
  assert.deepEqual(workspaces.workspaces.map((entry) => entry.path), ['/home/test/proj']);
  const browse = await client.request('workspace.browse', { path: '/home/test' });
  assert.equal(browse.path, '/home/test');
  assert.equal(browse.entries[0].name, 'proj');

  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'Hello there' });
  assert.deepEqual(prompted, { sessionId: 's1', runId: 'r1', userItemId: 'u1' });
  const promptCall = server.adapter.calls.find((call) => call.name === 'sessionPrompt');
  assert.deepEqual(promptCall.params, { sessionId: 's1', text: 'Hello there', attachments: [] });

  server.adapter.sessions.get('s1').running = true;
  const queued = await client.request('session.prompt', { sessionId: 's1', text: 'Later', delivery: 'queue' });
  assert.deepEqual(queued, {
    sessionId: 's1',
    runId: 'r1',
    userItemId: 'u-queued',
    queued: true,
    delivery: 'queue',
  });
  const queueCall = server.adapter.calls.filter((call) => call.name === 'sessionPrompt').at(-1);
  assert.deepEqual(queueCall.params, { sessionId: 's1', text: 'Later', attachments: [], delivery: 'queue' });
  await assert.rejects(
    async () => client.request('session.prompt', { sessionId: 's1', text: 'Another' }),
    (error) => error.code === 'busy' && error.message === 'The chat is already working.',
  );
  server.adapter.sessions.get('s1').running = false;

  const stopped = await client.request('session.stop', { sessionId: 's1' });
  assert.equal(stopped.stopped, true);

  const answered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: 'i1',
    answer: { optionId: 'yes' },
  });
  assert.equal(answered.interactionId, 'i1');
  assert.deepEqual(answered.answer, { optionId: 'yes' });

  await client.request('sessions.open', { sessionId: 's2' });
  const deleted = await client.request('sessions.delete', { sessionId: 's2' });
  assert.equal(deleted.deleted, true);
  const deleteEvent = await client.waitFor((message) => message.type === 'session' && message.action === 'deleted');
  assert.equal(deleteEvent.sessionId, 's2');

  server.host.publish('s2', {
    type: 'assistant',
    itemId: 'm9',
    item: { id: 'm9', role: 'assistant', kind: 'message', text: 'x', createdAt: 1 },
    delta: 'x',
    done: true,
  });
  await sleep(50);
  assert.equal(client.pending(), 0);
});

test('session.command routes a complete line and validates the handler result', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const success = await client.request('session.command', {
    sessionId: 's1',
    line: '/compact',
    attachments: [{ uploadId: 'up_1' }],
  });
  assert.deepEqual(success, {
    sessionId: 's1',
    matched: true,
    command: { name: 'compact', kind: 'success', text: 'Compacted.' },
  });
  const successCall = server.adapter.calls.find((call) => call.name === 'sessionCommand');
  assert.deepEqual(successCall.params, { sessionId: 's1', line: '/compact', attachments: [{ uploadId: 'up_1' }] });

  const failed = await client.request('session.command', { sessionId: 's1', line: '/explode' });
  assert.deepEqual(failed, {
    sessionId: 's1',
    matched: true,
    command: { name: 'explode', kind: 'error', text: 'Boom.' },
  });

  const unmatched = await client.request('session.command', { sessionId: 's1', line: '/code-review' });
  assert.deepEqual(unmatched, { sessionId: 's1', matched: false });

  await assert.rejects(
    async () => client.request('session.command', { sessionId: 'missing', line: '/compact' }),
    (error) => error.code === 'not-found',
  );
  await assert.rejects(
    async () => client.request('session.command', { sessionId: 's1', line: '' }),
    (error) => error.code === 'bad-request',
  );

  // `include` passes through unchanged so hosts can gate the extra catalog.
  const withInclude = await client.request('session.autocomplete', {
    sessionId: 's1',
    query: 'co',
    include: ['commands', 'future'],
  });
  assert.equal(withInclude.trigger, '/');
  const includeCall = server.adapter.calls.filter((call) => call.name === 'sessionAutocomplete').at(-1);
  assert.deepEqual(includeCall.params, { sessionId: 's1', query: 'co', include: ['commands', 'future'] });
});

test('session.command result validators reject malformed host replies', async (t) => {
  for (const [label, reply] of [
    ['missing matched', { sessionId: 's1' }],
    ['matched false with command', { sessionId: 's1', matched: false, command: { name: 'x', kind: 'success' } }],
    ['matched true without command', { sessionId: 's1', matched: true }],
    ['unknown kind', { sessionId: 's1', matched: true, command: { name: 'x', kind: 'pending' } }],
    ['non-string text', { sessionId: 's1', matched: true, command: { name: 'x', kind: 'error', text: 5 } }],
    ['missing name', { sessionId: 's1', matched: true, command: { kind: 'success' } }],
  ]) {
    const adapter = createFakeAdapter({
      sessionCommand: () => reply,
    });
    const server = await startTestServer({ adapter });
    t.after(() => server.close());
    const { client } = await openClient(server, t);
    const problem = await client.sendCommand('session.command', { sessionId: 's1', line: '/x' });
    assert.equal(problem.type, 'error', label);
    assert.equal(problem.code, 'bad-request', label);
    client.close();
  }
});

test('session.prompt result validator requires strings and validates additive queued/delivery', async (t) => {
  const valid = [
    { sessionId: 's1', runId: 'r1', userItemId: 'u1' },
    { sessionId: 's1', runId: 'r1', userItemId: 'u1', queued: false },
    { sessionId: 's1', runId: '', userItemId: '', queued: true, delivery: 'queue' },
    { sessionId: 's1', runId: 'r1', userItemId: 'u1', delivery: 'steer' },
  ];
  for (const reply of valid) {
    const server = await startTestServer({ adapter: createFakeAdapter({ sessionPrompt: () => reply }) });
    t.after(() => server.close());
    const { client } = await openClient(server, t);
    assert.deepEqual(await client.request('session.prompt', { sessionId: 's1', text: 'x' }), reply);
    client.close();
  }
  for (const [label, reply] of [
    ['missing runId', { sessionId: 's1', userItemId: 'u1' }],
    ['missing userItemId', { sessionId: 's1', runId: 'r1' }],
    ['non-string runId', { sessionId: 's1', runId: 5, userItemId: 'u1' }],
    ['non-string userItemId', { sessionId: 's1', runId: 'r1', userItemId: null }],
    ['non-boolean queued', { sessionId: 's1', runId: 'r1', userItemId: 'u1', queued: 'yes' }],
    ['non-boolean queued null', { sessionId: 's1', runId: 'r1', userItemId: 'u1', queued: null }],
    ['unknown delivery', { sessionId: 's1', runId: 'r1', userItemId: 'u1', delivery: 'followUp' }],
    ['non-string delivery', { sessionId: 's1', runId: 'r1', userItemId: 'u1', delivery: 5 }],
    ['null delivery', { sessionId: 's1', runId: 'r1', userItemId: 'u1', delivery: null }],
  ]) {
    const server = await startTestServer({ adapter: createFakeAdapter({ sessionPrompt: () => reply }) });
    t.after(() => server.close());
    const { client } = await openClient(server, t);
    const problem = await client.sendCommand('session.prompt', { sessionId: 's1', text: 'x' });
    assert.equal(problem.type, 'error', label);
    assert.equal(problem.code, 'bad-request', label);
    assert.equal(problem.message, 'Internal host error.', label);
    client.close();
  }
});

test('capability gates and missing handlers return not-supported', async (t) => {
  const server = await startTestServer({
    capabilities: {
      pin: false,
      archive: false,
      thinkingPicker: false,
      modelPicker: false,
      interactions: false,
      alerts: false,
      browse: false,
      search: false,
      create: false,
      stop: false,
      editMessage: false,
      retryMessage: false,
      autocomplete: false,
      hostCommands: false,
      queue: false,
      steer: false,
    },
  });
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const cases = [
    ['sessions.pin', { sessionId: 's1', pinned: true }, 'Not supported yet: pinning chats.'],
    ['sessions.archive', { sessionId: 's1', archived: true }, 'Not supported yet: archiving chats.'],
    ['sessions.search', { query: 'x' }, 'Not supported yet: searching chats.'],
    ['sessions.create', { workspaceId: '/w' }, 'Not supported yet: creating chats.'],
    ['session.stop', { sessionId: 's1' }, 'Not supported yet: stopping a run.'],
    ['session.setModel', { sessionId: 's1', model: 'm' }, 'Not supported yet: model selection.'],
    ['session.setThinking', { sessionId: 's1', thinking: 'high' }, 'Not supported yet: thinking selection.'],
    ['session.autocomplete', { sessionId: 's1' }, 'Not supported yet: skill and tool autocomplete.'],
    ['session.command', { sessionId: 's1', line: '/plan' }, 'Not supported yet: host commands.'],
    ['workspace.browse', {}, 'Not supported yet: browsing computer folders.'],
    ['interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { optionId: 'yes' } }, 'Not supported yet: approvals and questions.'],
    ['alerts.watch', {}, 'Not supported yet: alert subscriptions.'],
    ['session.prompt', { sessionId: 's1', text: 'x', editOf: 'u1' }, 'Not supported yet: editing messages.'],
    ['session.prompt', { sessionId: 's1', retryOf: 'a1' }, 'Not supported yet: retrying messages.'],
    ['session.prompt', { sessionId: 's1', text: 'x', delivery: 'queue' }, 'Not supported yet: queueing messages.'],
    ['session.prompt', { sessionId: 's1', text: 'x', delivery: 'steer' }, 'Not supported yet: steering the running reply.'],
  ];
  for (const [command, params, message] of cases) {
    const reply = await client.sendCommand(command, params);
    assert.equal(reply.type, 'error', `${command} should fail`);
    assert.equal(reply.code, 'not-supported', command);
    assert.equal(reply.message, message, command);
  }

  // Commands without a capability gate still work.
  assert.equal((await client.request('sessions.rename', { sessionId: 's1', title: 'Still works' })).session.title, 'Still works');
  assert.equal((await client.request('sessions.list', {})).sessions.length, 2);
  assert.equal((await client.request('workspace.list', {})).workspaces.length, 1);
  assert.equal((await client.request('session.prompt', { sessionId: 's1', text: 'ok' })).runId, 'r1');

  const missingServer = await startTestServer({
    adapter: createFakeAdapter({ sessionsSearch: undefined }),
  });
  t.after(() => missingServer.close());
  const missing = await openClient(missingServer, t);
  const reply = await missing.client.sendCommand('sessions.search', { query: 'x' });
  assert.equal(reply.type, 'error');
  assert.equal(reply.code, 'not-supported');
  assert.equal(reply.message, 'Not supported yet: searching chats.');
});

test('invalid adapter results and adapter errors map to protocol errors', async (t) => {
  const server = await startTestServer({
    adapter: createFakeAdapter({
      sessionsList: () => ({ nope: true }),
      sessionsRename: () => {
        throw new HostError('not-found', 'Chat not found.');
      },
      sessionsDelete: () => 'not-an-object',
      sessionStop: () => {
        throw new Error('adapter exploded');
      },
    }),
  });
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const invalid = await client.sendCommand('sessions.list', {});
  assert.equal(invalid.type, 'error');
  assert.equal(invalid.code, 'bad-request');
  assert.equal(invalid.message, 'Internal host error.');

  const notFound = await client.sendCommand('sessions.rename', { sessionId: 's1', title: 'T' });
  assert.equal(notFound.code, 'not-found');
  assert.equal(notFound.message, 'Chat not found.');

  const nonObject = await client.sendCommand('sessions.delete', { sessionId: 's1' });
  assert.equal(nonObject.code, 'bad-request');
  assert.equal(nonObject.message, 'Internal host error.');

  const crash = await client.sendCommand('session.stop', { sessionId: 's1' });
  assert.equal(crash.code, 'bad-request');
  assert.equal(crash.message, 'Internal host error.');
});

test('malformed frames, unknown commands and JSONL batches are handled safely', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  client.sendRaw('not json');
  const malformed = await client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(malformed.code, 'bad-request');
  assert.equal(malformed.scope, 'connection');
  assert.equal(malformed.message, 'Malformed JSON.');

  client.sendRaw(JSON.stringify([1, 2, 3]));
  const notObject = await client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(notObject.message, 'Messages must be JSON objects.');

  client.sendRaw(JSON.stringify({ type: 'command', command: 'sessions.list' }));
  const missingId = await client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(missingId.code, 'bad-request');
  assert.match(missingId.message, /string id/);

  client.sendRaw(JSON.stringify({ type: 'command', id: 'bad id', command: 'sessions.list' }));
  const badId = await client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(badId.code, 'bad-request');

  client.sendRaw(JSON.stringify({ type: 'command', id: 'id1', command: 'sessions.list', params: {} }));
  const result1 = await client.waitFor((message) => message.id === 'id1');
  assert.equal(result1.type, 'result');
  client.sendRaw(JSON.stringify({ type: 'weird', id: 'id2' }));
  const weird = await client.waitFor((message) => message.id === 'id2');
  assert.equal(weird.type, 'error');
  assert.equal(weird.message, 'Unsupported message type.');

  const unknownCommand = await client.sendCommand('sessions.explode', {});
  assert.equal(unknownCommand.type, 'error');
  assert.equal(unknownCommand.code, 'bad-request');
  assert.equal(unknownCommand.message, 'Unknown command: sessions.explode');

  const badParams = await client.sendCommand('sessions.open', { sessionId: 42 });
  assert.equal(badParams.type, 'error');
  assert.equal(badParams.code, 'bad-request');
  assert.match(badParams.message, /params\.sessionId/);

  // Two JSONL commands in one WebSocket text frame are both executed in order.
  const batch = [
    JSON.stringify({ type: 'command', id: 'b1', command: 'sessions.list', params: {} }),
    JSON.stringify({ type: 'command', id: 'b2', command: 'workspace.list', params: {} }),
  ].join('\n');
  client.sendRaw(batch);
  const b1 = await client.waitFor((message) => message.id === 'b1');
  const b2 = await client.waitFor((message) => message.id === 'b2');
  assert.equal(b1.type, 'result');
  assert.equal(b2.type, 'result');
  assert.equal(b2.data.workspaces.length, 1);
});

test('opened sessions receive live events; alert subscribers receive alert events only', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const a = await openClient(server, t);
  const b = await openClient(server, t);
  const c = await openClient(server, t);

  await a.client.request('sessions.open', { sessionId: 's1' });
  await b.client.request('sessions.open', { sessionId: 's2' });
  server.adapter.alertsSnapshot = () => ({
    pending: [
      {
        session: server.adapter.sessions.get('s1'),
        interaction: { id: 'i-pending', kind: 'confirm', prompt: 'Allow?', createdAt: 1 },
      },
    ],
    activeRuns: [{ session: server.adapter.sessions.get('s2'), runId: 'r-live', startedAt: 5 }],
  });
  const watch = await c.client.request('alerts.watch', { enabled: true });
  assert.equal(watch.watching, true);
  assert.equal(watch.pending.length, 1);
  assert.equal(watch.pending[0].interaction.id, 'i-pending');
  assert.equal(watch.pending[0].session.title, 'First chat');
  assert.equal(watch.activeRuns.length, 1);
  assert.equal(watch.activeRuns[0].runId, 'r-live');

  const item = { id: 'm5', role: 'assistant', kind: 'message', text: 'Stream', createdAt: 10, status: 'streaming' };
  server.host.publish('s1', { type: 'assistant', itemId: 'm5', runId: 'r1', item, delta: 'Stream', done: false });
  server.host.publish('s1', { type: 'thinking', itemId: 't5', runId: 'r1', item: { ...item, id: 't5', kind: 'thinking', text: 'hmm' }, delta: 'hmm', done: true });
  server.host.publish('s1', { type: 'delivery', itemId: 'u5', runId: 'r1', phase: 'sent', at: 11 });
  server.host.publish('s1', { type: 'transcript', items: [item] });

  const assistant = await a.client.waitFor((message) => message.type === 'assistant');
  assert.equal(assistant.sessionId, 's1');
  assert.equal(assistant.delta, 'Stream');
  assert.equal(assistant.item.id, 'm5');
  assert.equal(assistant.session, undefined);
  assert.equal((await a.client.waitFor((message) => message.type === 'thinking')).delta, 'hmm');
  const delivery = await a.client.waitFor((message) => message.type === 'delivery');
  assert.equal(delivery.phase, 'sent');
  assert.equal((await a.client.waitFor((message) => message.type === 'transcript')).items.length, 1);
  await sleep(50);
  assert.equal(b.client.pending(), 0);
  assert.equal(c.client.pending(), 0);

  // Alerts: requested interaction and terminal runs reach the alert subscriber with the session summary.
  server.host.publish('s1', {
    type: 'interaction',
    action: 'requested',
    interaction: { id: 'i1', kind: 'confirm', prompt: 'Run the command?', createdAt: 20 },
  });
  const alertInteraction = await c.client.waitFor((message) => message.type === 'interaction');
  assert.equal(alertInteraction.interaction.id, 'i1');
  assert.equal(alertInteraction.session.id, 's1');
  assert.equal(alertInteraction.session.title, 'First chat');
  const openedInteraction = await a.client.waitFor((message) => message.type === 'interaction');
  assert.equal(openedInteraction.session, undefined);

  server.host.publish('s1', { type: 'run', runId: 'r1', status: 'started' });
  assert.equal((await a.client.waitFor((message) => message.type === 'run')).status, 'started');
  await sleep(50);
  assert.equal(c.client.pending(), 0);

  server.host.publish('s1', { type: 'run', runId: 'r1', status: 'finished', endedAt: 30 });
  const alertRun = await c.client.waitFor((message) => message.type === 'run');
  assert.equal(alertRun.status, 'finished');
  assert.equal(alertRun.session.id, 's1');
  assert.equal((await a.client.waitFor((message) => message.type === 'run' && message.status === 'finished')).runId, 'r1');

  server.host.publish('s1', { type: 'run', runId: 'r2', status: 'error', error: { code: 'bad-request', message: 'Boom' } });
  assert.equal((await c.client.waitFor((message) => message.type === 'run' && message.runId === 'r2')).status, 'error');
  await a.client.waitFor((message) => message.type === 'run' && message.runId === 'r2');

  // Unsolicited errors: session scoped reaches watchers and alert subscribers; global errors reach alerts only.
  server.host.publishError({ code: 'upload-failed', message: 'Disk full.', sessionId: 's1' });
  const openedError = await a.client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(openedError.code, 'upload-failed');
  assert.equal(openedError.scope, 'session');
  assert.equal(openedError.sessionId, 's1');
  const alertError = await c.client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(alertError.session.id, 's1');
  assert.equal(alertError.scope, 'session');

  server.host.publishError({ code: 'busy', message: 'Host overloaded.' });
  const globalError = await c.client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(globalError.scope, 'alerts');
  assert.equal(globalError.sessionId, undefined);
  await sleep(50);
  assert.equal(b.client.pending(), 0);
  assert.equal(a.client.pending(), 0);

  // Disabling alerts stops alert delivery.
  const off = await c.client.request('alerts.watch', { enabled: false });
  assert.deepEqual(off, { watching: false, pending: [], activeRuns: [] });
  server.host.publish('s1', {
    type: 'interaction',
    action: 'requested',
    interaction: { id: 'i2', kind: 'text', prompt: 'Name?', createdAt: 40 },
  });
  await a.client.waitFor((message) => message.type === 'interaction' && message.interaction.id === 'i2');
  await sleep(50);
  assert.equal(c.client.pending(), 0);

  // A connection that both opened a session and watches alerts receives an event only once.
  await a.client.request('alerts.watch', { enabled: true });
  server.host.publish('s1', { type: 'run', runId: 'r3', status: 'stopped' });
  await a.client.waitFor((message) => message.type === 'run' && message.runId === 'r3');
  await sleep(50);
  assert.equal(a.client.pending(), 0);

  assert.throws(() => server.host.publish('s1', { type: 'hello' }), TypeError);
  assert.throws(() => server.host.publish('s1', { type: 'run', runId: 'r', status: 'bogus' }), TypeError);
  assert.throws(() => server.host.publish('', { type: 'transcript', items: [] }), TypeError);
  assert.throws(() => server.host.publishError({ code: 'teapot', message: 'x' }), TypeError);
  assert.throws(() => server.host.publishError({ code: 'busy' }), TypeError);
});

test('team events replace state for opened sessions only and are never alert events', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const opened = await openClient(server, t);
  const alerts = await openClient(server, t);
  await opened.client.request('sessions.open', { sessionId: 's1' });
  await alerts.client.request('alerts.watch', { enabled: true });

  const team = {
    enabled: true,
    tasks: [{ id: 'task-1', subject: 'Ship it', status: 'pending', blockedBy: [], writeScopes: [], warnings: [] }],
    members: [{ id: 'child-1', name: 'reviewer' }],
    teamId: 's1',
  };
  server.host.publish('s1', { type: 'team', team });
  const event = await opened.client.waitFor((message) => message.type === 'team');
  assert.equal(event.sessionId, 's1');
  assert.deepEqual(event.team, team);
  await sleep(40);
  assert.equal(alerts.client.allMessages().some((message) => message.type === 'team'), false);
  assert.equal(alerts.client.pending(), 0);

  // Malformed team payloads fail loud at the publish boundary.
  assert.throws(() => server.host.publish('s1', { type: 'team' }), TypeError);
  assert.throws(() => server.host.publish('s1', { type: 'team', team: { enabled: true } }), TypeError);
});

test('rename, pin and delete broadcast session events to every opened connection', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const a = await openClient(server, t);
  const b = await openClient(server, t);
  const c = await openClient(server, t);

  await a.client.request('sessions.open', { sessionId: 's1' });
  await c.client.request('sessions.open', { sessionId: 's1' });
  await c.client.request('alerts.watch', { enabled: true });

  // Rename from a connection that did not open the session: watchers are notified.
  await b.client.request('sessions.rename', { sessionId: 's1', title: 'From B' });
  const aEvent = await a.client.waitFor((message) => message.type === 'session');
  const cEvent = await c.client.waitFor((message) => message.type === 'session');
  assert.equal(aEvent.session.title, 'From B');
  assert.equal(cEvent.session.title, 'From B');
  await sleep(50);
  assert.equal(b.client.pending(), 0);

  await b.client.request('sessions.pin', { sessionId: 's1', pinned: true });
  assert.equal((await a.client.waitFor((message) => message.type === 'session')).session.pinned, true);
  await c.client.waitFor((message) => message.type === 'session');
  await b.client.request('sessions.archive', { sessionId: 's1', archived: true });
  assert.equal((await a.client.waitFor((message) => message.type === 'session')).session.archived, true);
  await c.client.waitFor((message) => message.type === 'session');

  await b.client.request('sessions.delete', { sessionId: 's1' });
  const aDeleted = await a.client.waitFor((message) => message.type === 'session' && message.action === 'deleted');
  const cDeleted = await c.client.waitFor((message) => message.type === 'session' && message.action === 'deleted');
  assert.equal(aDeleted.sessionId, 's1');
  assert.equal(cDeleted.sessionId, 's1');

  // Deleted sessions are unsubscribed everywhere.
  server.host.publish('s1', {
    type: 'assistant',
    itemId: 'm1',
    item: { id: 'm1', role: 'assistant', kind: 'message', text: 'later', createdAt: 1 },
    delta: 'later',
    done: true,
  });
  await sleep(50);
  assert.equal(a.client.pending(), 0);
  assert.equal(c.client.pending(), 0);
});

test('alerts.watch works without an alertsSnapshot hook and rejects when unsupported', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  server.adapter.alertsSnapshot = undefined;
  const watched = await client.request('alerts.watch', {});
  assert.deepEqual(watched, { watching: true, pending: [], activeRuns: [] });
  server.adapter.alertsSnapshot = () => ({ pending: 'bad', activeRuns: [{ runId: 5 }, { runId: 'ok', startedAt: 1 }] });
  const filtered = await client.request('alerts.watch', { enabled: true });
  assert.deepEqual(filtered.activeRuns, [{ runId: 'ok', startedAt: 1 }]);
  assert.deepEqual(filtered.pending, []);
});

test('adapter handleHttp can serve extra pages before the 404 fallback', async (t) => {
  const server = await startTestServer({
    adapter: createFakeAdapter({
      handleHttp(req, res, url) {
        if (url.pathname === '/pair') {
          res.statusCode = 200;
          res.setHeader('Content-Type', 'text/plain; charset=utf-8');
          res.end('AgentLAN pairing');
          return true;
        }
        return false;
      },
    }),
  });
  t.after(() => server.close());
  const pair = await httpRequest(server.baseUrl, '/pair');
  assert.equal(pair.status, 200);
  assert.equal(pair.text, 'AgentLAN pairing');
  const other = await httpRequest(server.baseUrl, '/other');
  assert.equal(other.status, 404);
  assert.equal(other.body.code, 'not-found');
});

test('stopping the server closes open WebSockets and the HTTP listener', async () => {
  const server = await startTestServer();
  const { cookie } = await login(server.baseUrl, server.pin);
  const client = await connectWs(server.wsUrl, cookie);
  await client.waitFor((message) => message.type === 'hello');
  assert.equal(server.host.connectionCount, 1);
  await server.close();
  const closed = await client.closed;
  assert.ok([1001, 1005].includes(closed.code), `close code ${closed.code}`);
  assert.equal(server.host.connectionCount, 0);
  await assert.rejects(() => fetch(`${server.baseUrl}/agentlan/v1/info`));
});

test('logs never contain the PIN, cookies or upload bytes', async (t) => {
  const lines = [];
  const logger = {
    debug: (...args) => lines.push(JSON.stringify(args)),
    info: (...args) => lines.push(JSON.stringify(args)),
    warn: (...args) => lines.push(JSON.stringify(args)),
    error: (...args) => lines.push(JSON.stringify(args)),
  };
  const server = await startTestServer({ logger, pin: '654321' });
  t.after(() => server.close());
  await login(server.baseUrl, '000000');
  const good = await login(server.baseUrl, '654321');
  const uploaded = await uploadFiles(server.baseUrl, good.cookie, {
    sessionId: 's1',
    files: [{ name: 'secret.txt', mime: 'text/plain', data: Buffer.from('TOP-SECRET-BODY') }],
  });
  assert.equal(uploaded.status, 200);
  const client = await connectWs(server.wsUrl, good.cookie);
  await client.waitFor((message) => message.type === 'hello');
  await client.request('sessions.list', {});
  await client.request('sessions.open', { sessionId: 's1' });
  await client.close();
  await sleep(50);
  assert.ok(lines.length > 0);
  const all = lines.join('\n');
  assert.ok(!all.includes('654321'), 'PIN leaked into logs');
  assert.ok(!all.includes(good.cookie), 'cookie leaked into logs');
  assert.ok(!all.includes('TOP-SECRET-BODY'), 'upload body leaked into logs');
  assert.match(all, /login succeeded/);
  assert.match(all, /login failed/);
});

test('a host started with pinFile creates a mode-0600 PIN file and accepts that PIN', async (t) => {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'agentlan-host-pin-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const pinFile = path.join(dir, 'agentlan', 'dsh', 'pin');
  const host = createHostServer({
    harness: 'dsh',
    name: 'Pin File Host',
    pinFile,
    adapter: createFakeAdapter(),
    host: '127.0.0.1',
    port: 0,
    mdns: false,
    logLevel: 'silent',
  });
  await host.start();
  t.after(() => host.stop());
  const pin = (await readFile(pinFile, 'utf8')).trim();
  assert.match(pin, /^\d{6}$/);
  assert.equal((await stat(pinFile)).mode & 0o777, 0o600);
  assert.equal((await stat(path.dirname(pinFile))).mode & 0o777, 0o700);
  assert.equal(host.auth.getPin(), pin);
  assert.equal(host.port > 0, true);

  const baseUrl = `http://127.0.0.1:${host.port}`;
  assert.equal((await login(baseUrl, pin)).status, 200);
  assert.equal((await login(baseUrl, '000000')).status, 401);
});

test('heartbeat pings connections and drops peers that stop answering pong', async (t) => {
  const server = await startTestServer({ ws: { pingIntervalMs: 0 } });
  try {
    const { client } = await openClient(server, t);
    const connection = [...server.host.connections][0];
    assert.ok(connection);
    assert.equal(connection.ws.pongOutstanding, false);

    server.host.heartbeat();
    assert.equal(connection.ws.pongOutstanding, true);
    // Node's WebSocket client answers automatically with a pong.
    const deadline = Date.now() + 1000;
    while (connection.ws.pongOutstanding && Date.now() < deadline) await sleep(10);
    assert.equal(connection.ws.pongOutstanding, false);

    // A peer that never answers is destroyed on the next heartbeat.
    connection.ws.pongOutstanding = true;
    server.host.heartbeat();
    const closed = await client.closed;
    assert.equal(closed.code, 1006);
    const removeDeadline = Date.now() + 500;
    while (server.host.connectionCount > 0 && Date.now() < removeDeadline) await sleep(10);
    assert.equal(server.host.connectionCount, 0);
  } finally {
    await server.close();
  }
});

test('stop completes after a WebSocket client vanished without a close frame', async () => {
  const server = await startTestServer();
  let stopped = false;
  try {
    const session = await login(server.baseUrl, server.pin);
    assert.equal(session.status, 200);
    const port = Number(new URL(server.baseUrl).port);
    const socket = net.connect(port, '127.0.0.1');
    await new Promise((resolve, reject) => {
      socket.once('connect', resolve);
      socket.once('error', reject);
    });
    socket.write(
      [
        'GET /agentlan/v1/ws HTTP/1.1',
        `Host: 127.0.0.1:${port}`,
        'Upgrade: websocket',
        'Connection: Upgrade',
        `Sec-WebSocket-Key: ${randomBytes(16).toString('base64')}`,
        'Sec-WebSocket-Version: 13',
        `Cookie: ${session.cookie}`,
        '',
        '',
      ].join('\r\n'),
    );
    const handshake = await new Promise((resolve, reject) => {
      let buffer = '';
      const onData = (chunk) => {
        buffer += chunk.toString('utf8');
        if (buffer.includes('\r\n\r\n')) {
          socket.off('data', onData);
          resolve(buffer);
        }
      };
      socket.on('data', onData);
      socket.once('error', reject);
    });
    assert.match(handshake, /^HTTP\/1\.1 101 /);
    const connected = Date.now() + 1000;
    while (server.host.connectionCount < 1 && Date.now() < connected) await sleep(10);
    assert.equal(server.host.connectionCount, 1);

    // Abrupt peer death: TCP FIN without a WebSocket close frame. The server
    // must not leave its upgraded socket half-open (CLOSE-WAIT), because
    // http.Server.close() would then never call back.
    socket.end();
    const ended = Date.now() + 1000;
    while (server.host.connectionCount > 0 && Date.now() < ended) await sleep(10);
    assert.equal(server.host.connectionCount, 0);
    const closed = Date.now() + 1000;
    while ((server.host.upgradedSockets?.size ?? 0) > 0 && Date.now() < closed) await sleep(10);
    assert.equal(server.host.upgradedSockets?.size ?? 0, 0, 'finished WebSocket sockets must be destroyed');

    const outcome = await Promise.race([
      server.close().then(() => 'stopped'),
      sleep(1500).then(() => 'timeout'),
    ]);
    stopped = outcome === 'stopped';
    assert.equal(outcome, 'stopped', 'host stop must not wait on an abandoned upgraded socket');
    socket.destroy();
  } finally {
    if (!stopped) await server.close();
  }
});

test('catalog updates broadcast an additive catalog event and refresh hello/info', async (t) => {
  const server = await startTestServer();
  t.after(() => server.close());
  const a = await openClient(server, t);
  const b = await openClient(server, t);
  const nextCapabilities = { ...server.host.capabilities, search: false, thinkingPicker: true };
  const models = [
    {
      id: 'acme/unseen-1',
      label: 'Unseen One',
      provider: 'Acme',
      supportsThinking: true,
      thinking: [
        { id: 'turbo', label: 'Turbo' },
        { id: 'zen', label: 'Zen' },
        { id: 'quantum', label: 'Quantum' },
      ],
      defaultThinking: 'zen',
    },
    { id: 'acme/no-levels', label: 'No Levels', supportsThinking: false, thinking: [] },
  ];
  const thinking = [
    { id: 'turbo', label: 'Turbo' },
    { id: 'zen', label: 'Zen' },
    { id: 'quantum', label: 'Quantum' },
  ];
  const result = server.host.applyCatalog({
    models,
    thinking,
    defaultModel: 'acme/unseen-1',
    defaultThinking: 'zen',
    capabilities: nextCapabilities,
  });
  assert.equal(result.changed, true);
  assert.equal(result.payload.type, 'catalog');
  assert.equal('sessionId' in result.payload, false);
  for (const { client } of [a, b]) {
    const event = await client.waitFor((message) => message.type === 'catalog', 1000);
    assert.deepEqual(event.models, models);
    assert.deepEqual(event.thinking, thinking);
    assert.equal(event.defaultModel, 'acme/unseen-1');
    assert.equal(event.defaultThinking, 'zen');
    assert.equal(event.capabilities.search, false);
    assert.equal(event.capabilities.thinkingPicker, true);
    assert.equal('sessionId' in event, false /* connection-wide, not session-scoped */);
  }

  // Re-applying the same catalog is a no-op and does not notify clients again.
  const beforeA = a.client.messages.length;
  const again = server.host.applyCatalog({
    models,
    thinking,
    defaultModel: 'acme/unseen-1',
    defaultThinking: 'zen',
    capabilities: nextCapabilities,
  });
  assert.equal(again.changed, false);
  assert.equal(again.payload, null);
  await sleep(30);
  assert.equal(a.client.messages.slice(beforeA).some((message) => message.type === 'catalog'), false);

  // /info reflects refreshed capability flags, and new connections get the new hello.
  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.body.capabilities.search, false);
  const auth = await login(server.baseUrl, server.pin);
  const fresh = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => fresh.close());
  const hello = await fresh.waitFor((message) => message.type === 'hello');
  assert.deepEqual(hello.models, models);
  assert.deepEqual(hello.thinking, thinking);
  assert.equal(hello.defaultModel, 'acme/unseen-1');
  assert.equal(hello.defaultThinking, 'zen');
  assert.equal(hello.capabilities.search, false);
  assert.equal(hello.capabilities.thinkingPicker, true);
});

test('an adapter refreshCatalog hook runs before /info and hello and updates the advertised catalog', async (t) => {
  const adapter = createFakeAdapter();
  const contexts = [];
  let serverRef = null;
  let generation = 0;
  adapter.refreshCatalog = async ({ context } = {}) => {
    contexts.push(context);
    generation += 1;
    serverRef.host.applyCatalog(
      {
        models: [
          {
            id: 'acme/one',
            label: 'One',
            supportsThinking: true,
            thinking: [
              { id: 'alpha', label: 'Alpha' },
              { id: 'beta', label: 'Beta' },
            ],
            defaultThinking: 'alpha',
          },
          ...(generation >= 2 ? [{ id: 'acme/two', label: 'Two', supportsThinking: false, thinking: [] }] : []),
        ],
        thinking: [
          { id: 'alpha', label: 'Alpha' },
          { id: 'beta', label: 'Beta' },
        ],
        defaultModel: 'acme/one',
        defaultThinking: 'alpha',
        capabilities: { ...serverRef.host.capabilities, modelPicker: true, thinkingPicker: true },
      },
      { broadcast: false },
    );
  };
  const server = await startTestServer({ adapter });
  serverRef = server;
  t.after(() => server.close());

  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.deepEqual(contexts, ['info']);
  assert.equal(info.body.capabilities.modelPicker, true);

  const auth = await login(server.baseUrl, server.pin);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.deepEqual(contexts, ['info', 'hello']);
  assert.deepEqual(hello.models.map((model) => model.id), ['acme/one', 'acme/two']);
  assert.deepEqual(hello.models[0].thinking.map((level) => [level.id, level.label]), [
    ['alpha', 'Alpha'],
    ['beta', 'Beta'],
  ]);
  assert.deepEqual(hello.models[1].thinking, []);
  assert.equal(hello.models[0].defaultThinking, 'alpha');
  assert.deepEqual(hello.thinking.map((level) => level.id), ['alpha', 'beta']);
  assert.equal(hello.defaultModel, 'acme/one');
  assert.equal(hello.defaultThinking, 'alpha');
  assert.equal(hello.capabilities.thinkingPicker, true);
});

test('a failing adapter catalog refresh falls back to the cached catalog', async (t) => {
  const adapter = createFakeAdapter();
  const contexts = [];
  adapter.refreshCatalog = async ({ context } = {}) => {
    contexts.push(context);
    throw new Error('provider registry unavailable');
  };
  const server = await startTestServer({ adapter });
  t.after(() => server.close());

  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.deepEqual(contexts, ['info']);
  assert.equal(info.body.capabilities.pin, true);

  const auth = await login(server.baseUrl, server.pin);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.deepEqual(contexts, ['info', 'hello']);
  assert.deepEqual(hello.models.map((model) => model.id), ['model-one', 'model-two']);
  assert.equal(hello.defaultModel, 'model-one');
});

test('a slow or failing sessions.create keeps the connection open with a clear response', async (t) => {
  const adapter = createFakeAdapter();
  const originalCreate = adapter.sessionsCreate.bind(adapter);
  adapter.sessionsCreate = async (params) => {
    await sleep(300);
    return originalCreate(params);
  };
  const server = await startTestServer({ adapter, ws: { pingIntervalMs: 30 } });
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  // A slow command with heartbeats still running returns its normal result on
  // the same WebSocket instead of closing the connection.
  const slow = await client.request('sessions.create', { workspaceId: '/home/test/proj' });
  assert.equal(slow.session.workspaceId, '/home/test/proj');
  assert.equal(client.ws.readyState, 1);
  await sleep(120);
  assert.equal(client.ws.readyState, 1);

  // A failure after a wait is a clear protocol error, not a dropped socket.
  adapter.sessionsCreate = async () => {
    await sleep(120);
    throw new HostError('bad-request', 'DSH session creation failed for the test.');
  };
  const failed = await client.sendCommand('sessions.create', { workspaceId: '/home/test/proj' });
  assert.equal(failed.type, 'error');
  assert.equal(failed.code, 'bad-request');
  assert.match(failed.message, /DSH session creation failed for the test/);
  assert.equal(client.ws.readyState, 1);

  adapter.sessionsCreate = originalCreate;
  const after = await client.request('sessions.create', { workspaceId: '/home/test/proj', title: 'After failure' });
  assert.equal(after.session.title, 'After failure');
  assert.equal(client.ws.readyState, 1);
});
