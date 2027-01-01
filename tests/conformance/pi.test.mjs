/**
 * Cross-host conformance: the Pi host (production PiHost + PiSession) over the
 * stub `pi --mode rpc` child (tools/fixtures/stub-pi.mjs) and a temporary
 * workspace/session directory.
 *
 * Every check goes through HTTP/WebSocket with tools/protocol-client.mjs. No
 * real Pi, model, Pi configuration or user session is involved.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readdir, readFile, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { decodeDnsName, encodeDnsQuery } from '../../hosts/shared/src/index.js';
import {
  CAPABILITY_KEYS,
  installFakeDgram,
  openClient,
  parseDnsRecords,
  startPi,
} from './support.mjs';
import {
  connectHello,
  getInfo,
  httpRequest,
  login,
  logout,
  rawUpgrade,
  sleep,
  uploadFiles,
  waitForEvent,
} from '../../tools/protocol-client.mjs';

function wrongPin(pin) {
  return String((Number(pin) + 1) % 1_000_000).padStart(6, '0');
}

function assertErrorReply(reply, code, messagePattern) {
  assert.equal(reply.type, 'error', `expected error, got ${reply.type}`);
  assert.equal(reply.code, code);
  if (messagePattern) assert.match(reply.message, messagePattern);
}

async function createSession(client, workspaceId) {
  const created = await client.request('sessions.create', { workspaceId });
  return created.session;
}

// ------------------------------------------------------------------ auth ---

test('Pi: info, PIN auth, session cookie, hello and logout follow the protocol', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());

  const info = await getInfo(env.baseUrl);
  assert.equal(info.status, 200);
  assert.match(info.headers.get('content-type'), /^application\/json; charset=utf-8$/i);
  assert.equal(info.headers.get('cache-control'), 'no-store');
  assert.equal(Number(info.headers.get('content-length')), Buffer.byteLength(info.text));
  assert.equal(info.body.protocol, 1);
  assert.equal(info.body.harness, 'pi');
  assert.equal(info.body.name, 'Conformance Pi');
  assert.equal(info.body.version, '1.0.0');
  assert.deepEqual(Object.keys(info.body.capabilities).sort(), [...CAPABILITY_KEYS].sort());
  for (const key of CAPABILITY_KEYS) assert.equal(typeof info.body.capabilities[key], 'boolean', `capability ${key}`);
  assert.equal(info.body.capabilities.rename, true);
  assert.equal(info.body.capabilities.delete, true);
  assert.equal(info.body.capabilities.pin, false);
  assert.equal(info.body.capabilities.archive, false);
  assert.equal(info.body.capabilities.search, true);
  assert.equal(info.body.capabilities.create, true);
  assert.equal(info.body.capabilities.browse, true);
  assert.equal(info.body.capabilities.modelPicker, true);
  assert.equal(info.body.capabilities.thinkingPicker, true);
  assert.equal(info.body.capabilities.images, true);
  assert.equal(info.body.capabilities.files, true);
  assert.equal(info.body.capabilities.editMessage, false);
  assert.equal(info.body.capabilities.retryMessage, false);
  assert.equal(info.body.capabilities.stop, true);
  assert.equal(info.body.capabilities.interactions, true);
  assert.equal(info.body.capabilities.alerts, true);
  assert.equal(info.body.capabilities.deliveryTicks, true);
  assert.equal(info.body.capabilities.liveFollow, true);
  // Pi has no sandbox/permission layer: the capability is false and no policy is sent.
  assert.equal(info.body.capabilities.sandboxPolicy, false);
  assert.equal(info.body.capabilities.questionCustomAnswers, false);
  assert.equal('sandbox' in info.body, false);
  // Pi has no subagent/agent-team runtime: no normalized agentUpdate rows.
  assert.equal(info.body.capabilities.agentUpdates, false);
  assert.equal(info.body.capabilities.fileDownload, true);
  assert.equal(info.body.capabilities.autocomplete, true);
  assert.equal(info.body.capabilities.hostCommands, true);
  assert.equal(info.body.capabilities.agentTeams, false);
  assert.equal(info.body.capabilities.queue, true);
  assert.equal(info.body.capabilities.steer, true);
  assert.deepEqual(info.body.auth, { cookie: 'agentlan_session', pinLength: 6 });
  assert.equal(info.body.endpoints.ws, '/agentlan/v1/ws');
  assert.equal(info.body.endpoints.download, '/agentlan/v1/download');
  assert.ok(info.body.upload.maxFileBytes > 0);
  assert.ok(info.body.upload.maxFiles > 0);
  assert.equal(info.text.includes(env.pin), false, '/info must never contain the PIN');

  const unknown = await httpRequest(env.baseUrl, '/agentlan/v1/nope');
  assert.equal(unknown.status, 404);
  assert.equal(unknown.body.code, 'not-found');
  const wrongMethod = await httpRequest(env.baseUrl, '/agentlan/v1/info', { method: 'POST' });
  assert.equal(wrongMethod.status, 405);
  assert.equal(wrongMethod.body.code, 'bad-request');
  assert.equal(wrongMethod.headers.get('allow'), 'GET');

  const bad = await login(env.baseUrl, wrongPin(env.pin));
  assert.equal(bad.status, 401);
  assert.equal(bad.body.type, 'error');
  assert.equal(bad.body.code, 'unauthorized');
  assert.equal(bad.body.message, 'Incorrect PIN.');
  assert.equal(typeof bad.body.data.remainingAttempts, 'number');
  assert.equal(bad.cookie, null);
  const numericPin = await httpRequest(env.baseUrl, '/agentlan/v1/login', { method: 'POST', body: { pin: 123456 } });
  assert.equal(numericPin.status, 400);
  assert.equal(numericPin.body.code, 'bad-request');
  const malformed = await httpRequest(env.baseUrl, '/agentlan/v1/login', {
    method: 'POST',
    body: '{',
    headers: { 'Content-Type': 'application/json' },
  });
  assert.equal(malformed.status, 400);
  assert.equal(malformed.body.code, 'bad-request');

  const ok = await login(env.baseUrl, env.pin);
  assert.equal(ok.status, 200);
  assert.equal(ok.body.ok, true);
  assert.equal(ok.body.protocol, 1);
  assert.equal(ok.body.harness, 'pi');
  assert.equal(ok.body.name, 'Conformance Pi');
  assert.equal(ok.body.version, '1.0.0');
  assert.equal(typeof ok.body.expiresAt, 'number');
  const sessionCookie = ok.cookies.find((entry) => entry.name === 'agentlan_session');
  assert.ok(sessionCookie);
  assert.match(sessionCookie.header, /^agentlan_session=[^;]+; Path=\/; HttpOnly; SameSite=Strict; Max-Age=\d+$/);
  assert.match(sessionCookie.value, /^[A-Za-z0-9_-]{40,}$/);
  const cookie = `agentlan_session=${sessionCookie.value}`;

  const uploadNoCookie = await httpRequest(env.baseUrl, '/agentlan/v1/upload', {
    method: 'POST',
    body: 'x',
    headers: { 'Content-Type': 'multipart/form-data; boundary=x' },
  });
  assert.equal(uploadNoCookie.status, 401);
  assert.equal(uploadNoCookie.body.code, 'unauthorized');
  const logoutNoCookie = await logout(env.baseUrl, null);
  assert.equal(logoutNoCookie.status, 401);
  const upgradeNoCookie = await rawUpgrade(env.wsUrl);
  assert.equal(upgradeNoCookie.upgraded, false);
  assert.equal(upgradeNoCookie.status, 401);
  assert.equal(upgradeNoCookie.body.code, 'unauthorized');

  // Local-file downloads: authenticated stream of an arbitrary readable file,
  // unauthenticated rejection and directory rejection.
  const downloadDir = await mkdtemp(path.join(os.tmpdir(), 'agentlan-pi-conformance-'));
  t.after(() => rm(downloadDir, { recursive: true, force: true }));
  const downloadFile = path.join(downloadDir, 'Conformance résumé.txt');
  const downloadText = 'Pi conformance download outside workspace\n';
  await writeFile(downloadFile, downloadText);
  const downloadUrl = `/agentlan/v1/download?path=${encodeURIComponent(downloadFile)}`;
  const downloadNoCookie = await httpRequest(env.baseUrl, downloadUrl);
  assert.equal(downloadNoCookie.status, 401);
  assert.equal(downloadNoCookie.body.code, 'unauthorized');
  const downloaded = await httpRequest(env.baseUrl, downloadUrl, { headers: { Cookie: cookie } });
  assert.equal(downloaded.status, 200);
  assert.match(downloaded.headers.get('content-type'), /^application\/octet-stream/);
  assert.equal(Number(downloaded.headers.get('content-length')), Buffer.byteLength(downloadText));
  assert.match(downloaded.headers.get('content-disposition'), /filename\*=UTF-8''Conformance%20r%C3%A9sum%C3%A9\.txt/);
  assert.equal(downloaded.text, downloadText);
  const directoryDownload = await httpRequest(
    env.baseUrl,
    `/agentlan/v1/download?path=${encodeURIComponent(downloadDir)}`,
    { headers: { Cookie: cookie } },
  );
  assert.equal(directoryDownload.status, 400);
  assert.equal(directoryDownload.body.code, 'bad-request');

  const ws = await connectHello(env.wsUrl, cookie);
  t.after(() => ws.close());
  const hello = ws.hello;
  assert.equal(hello.type, 'hello');
  assert.equal(hello.protocol, 1);
  assert.equal(hello.harness, 'pi');
  assert.equal(hello.name, 'Conformance Pi');
  assert.equal(hello.version, '1.0.0');
  assert.equal(typeof hello.serverTime, 'number');
  assert.deepEqual(hello.capabilities, info.body.capabilities);
  assert.ok(Array.isArray(hello.models) && hello.models.length >= 2);
  for (const model of hello.models) {
    assert.equal(typeof model.id, 'string');
    assert.equal(typeof model.label, 'string');
    assert.ok(Array.isArray(model.thinking), 'each Pi model carries its per-model thinking list');
    for (const level of model.thinking) {
      assert.equal(typeof level.id, 'string');
      assert.equal(typeof level.label, 'string');
    }
    assert.equal(model.supportsThinking, model.thinking.length > 0);
    if (model.defaultThinking !== undefined) {
      assert.ok(model.thinking.some((level) => level.id === model.defaultThinking));
    }
  }
  assert.ok(hello.models.some((model) => model.thinking.length === 0), 'models without reasoning get []');
  assert.ok(Array.isArray(hello.thinking) && hello.thinking.length >= 2);
  assert.deepEqual(
    [...new Set(hello.models.flatMap((model) => model.thinking.map((level) => level.id)))].sort(),
    hello.thinking.map((level) => level.id).sort(),
    'top-level thinking stays the union of model levels',
  );
  assert.equal(hello.defaultModel, 'stub/stub-model');
  assert.ok(hello.models.some((model) => model.id === hello.defaultModel));
  assert.equal(hello.defaultThinking, 'low');
  assert.equal(hello.capabilities.sandboxPolicy, false);
  assert.equal('sandbox' in hello, false, 'Pi sends no sandbox policy on hello');
  assert.equal(hello.capabilities.agentUpdates, false);
  assert.equal(JSON.stringify(hello).includes(env.pin), false, 'hello must never contain the PIN');
  assert.equal(ws.messages[0].type, 'hello');

  const loggedOut = await logout(env.baseUrl, cookie);
  assert.equal(loggedOut.status, 200);
  assert.deepEqual(loggedOut.body, { ok: true });
  const cleared = loggedOut.cookies.find((entry) => entry.name === 'agentlan_session');
  assert.ok(cleared && /Max-Age=0/.test(cleared.header));
  const afterLogoutUpgrade = await rawUpgrade(env.wsUrl, { Cookie: cookie });
  assert.equal(afterLogoutUpgrade.upgraded, false);
  assert.equal(afterLogoutUpgrade.status, 401);
  const afterLogoutUpload = await httpRequest(env.baseUrl, '/agentlan/v1/upload', {
    method: 'POST',
    body: 'x',
    headers: { 'Content-Type': 'multipart/form-data; boundary=x', Cookie: cookie },
  });
  assert.equal(afterLogoutUpload.status, 401);
  const secondLogout = await logout(env.baseUrl, cookie);
  assert.equal(secondLogout.status, 401);

  const pinStat = await stat(env.pinFile);
  assert.equal(pinStat.mode & 0o777, 0o600);
  const pinDir = await stat(path.dirname(env.pinFile));
  assert.equal(pinDir.mode & 0o777, 0o700);
  const pinText = (await readFile(env.pinFile, 'utf8')).trim();
  assert.match(pinText, /^\d{6}$/);
  assert.equal(pinText, env.pin);
  const logs = env.logs.join('\n');
  assert.equal(logs.includes(env.pin), false, 'PIN must never be logged');
  assert.equal(logs.includes(sessionCookie.value), false, 'session token must never be logged');
});

// -------------------------------------------------- guard + rate limiting ---

test('Pi: peer guard rejects non-LAN peers and HTTP/login rate limits use 429 + Retry-After', async (t) => {
  const blocked = await startPi({ options: { allowLoopback: false } });
  t.after(() => blocked.stop());
  const blockedInfo = await getInfo(blocked.baseUrl);
  assert.equal(blockedInfo.status, 403);
  assert.equal(blockedInfo.body.type, 'error');
  assert.equal(blockedInfo.body.code, 'unauthorized');
  assert.equal(blockedInfo.body.message, 'AgentLAN hosts accept private LAN peers only.');
  const blockedLogin = await login(blocked.baseUrl, blocked.pin);
  assert.equal(blockedLogin.status, 403);
  assert.equal(blockedLogin.body.code, 'unauthorized');
  const blockedUpgrade = await rawUpgrade(blocked.wsUrl);
  assert.equal(blockedUpgrade.upgraded, false);
  assert.equal(blockedUpgrade.status, 403);
  assert.equal(blockedUpgrade.body.code, 'unauthorized');

  const limited = await startPi({ options: { httpRateLimit: { limit: 2, windowMs: 60_000 } } });
  t.after(() => limited.stop());
  assert.equal((await getInfo(limited.baseUrl)).status, 200);
  assert.equal((await getInfo(limited.baseUrl)).status, 200);
  const throttled = await getInfo(limited.baseUrl);
  assert.equal(throttled.status, 429);
  assert.equal(throttled.body.type, 'error');
  assert.equal(throttled.body.code, 'unauthorized');
  assert.match(throttled.body.message, /Too many requests/);
  assert.equal(typeof throttled.body.data.retryAfterMs, 'number');
  assert.ok(throttled.body.data.retryAfterMs > 0);
  const retryAfter = throttled.headers.get('retry-after');
  assert.ok(retryAfter && /^\d+$/.test(retryAfter) && Number(retryAfter) >= 1);

  // Login lockout with explicit limits + controllable clock (Pi passes them through).
  let clock = 1_800_000_000_000;
  const locked = await startPi({
    options: { maxFailedAttempts: 3, failureWindowMs: 60_000, lockoutMs: 5_000, now: () => clock },
  });
  t.after(() => locked.stop());
  const wrong = wrongPin(locked.pin);
  for (let attempt = 1; attempt <= 2; attempt += 1) {
    const response = await login(locked.baseUrl, wrong);
    assert.equal(response.status, 401, `attempt ${attempt}`);
    assert.equal(response.body.code, 'unauthorized');
    assert.equal(response.body.data.remainingAttempts, 3 - attempt);
  }
  const third = await login(locked.baseUrl, wrong);
  assert.equal(third.status, 429);
  assert.equal(third.body.code, 'unauthorized');
  assert.equal(third.body.data.remainingAttempts, 0);
  assert.equal(third.body.data.retryAfterMs, 5_000);
  assert.equal(third.headers.get('retry-after'), '5');
  const whileLocked = await login(locked.baseUrl, locked.pin);
  assert.equal(whileLocked.status, 429);
  assert.equal(whileLocked.cookie, null);
  clock += 5_001;
  const afterLockout = await login(locked.baseUrl, locked.pin);
  assert.equal(afterLockout.status, 200);
  assert.ok(afterLockout.cookie);
});

// ------------------------------------------------------------------ mDNS ---

test('Pi: mDNS advertises _agentlan._tcp with version/harness/name and answers queries with TTL-0 goodbye', async (t) => {
  const fake = installFakeDgram();
  let env = null;
  t.after(async () => {
    fake.restore();
    if (env) await env.stop();
  });
  env = await startPi({ options: { mdns: { addresses: ['192.168.0.15'], hostLabel: 'conformance-pi' } } });
  assert.equal(fake.sockets.length, 1, 'host must create one mDNS socket');
  const socket = fake.sockets[0];
  assert.equal(socket.boundPort, 5353);
  assert.deepEqual(socket.memberships, ['224.0.0.251']);
  assert.equal(socket.ttl, 255);
  assert.ok(socket.sent.length >= 1);

  const announcement = socket.sent[0];
  assert.equal(announcement.address, '224.0.0.251');
  assert.equal(announcement.port, 5353);
  const records = parseDnsRecords(announcement.buffer, { decodeDnsName });
  assert.equal(records.header.isResponse, true);
  const ptr = records.answers.find((record) => record.type === 12);
  assert.ok(ptr, 'PTR record');
  assert.equal(ptr.name, '_agentlan._tcp.local');
  assert.equal(ptr.data, 'Conformance Pi._agentlan._tcp.local');
  assert.equal(ptr.ttl, 120);
  const srv = records.answers.find((record) => record.type === 33);
  assert.ok(srv, 'SRV record');
  assert.equal(srv.name, 'Conformance Pi._agentlan._tcp.local');
  assert.equal(srv.data.target, 'conformance-pi.local');
  assert.equal(srv.data.port, env.host.port);
  const txt = records.answers.find((record) => record.type === 16);
  assert.ok(txt, 'TXT record');
  assert.ok(txt.data.includes('version=1'));
  assert.ok(txt.data.includes('harness=pi'));
  assert.ok(txt.data.includes('name=Conformance Pi'));
  assert.ok(records.answers.some((record) => record.type === 1 && record.data === '192.168.0.15'));

  const ptrQuery = encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 });
  const beforeQuery = socket.sent.length;
  socket.emit('message', ptrQuery, { port: 40000, address: '192.168.0.15' });
  assert.ok(socket.sent.length > beforeQuery);
  const ptrReply = socket.sent[socket.sent.length - 1];
  assert.equal(ptrReply.port, 40000);
  assert.equal(ptrReply.address, '192.168.0.15');
  const parsedReply = parseDnsRecords(ptrReply.buffer, { decodeDnsName });
  assert.ok(parsedReply.answers.some((record) => record.type === 12 && record.data === 'Conformance Pi._agentlan._tcp.local'));
  assert.ok(parsedReply.additionals.some((record) => record.type === 33 && record.data.port === env.host.port));
  assert.ok(parsedReply.additionals.some((record) => record.type === 16 && record.data.includes('harness=pi')));
  assert.ok(parsedReply.additionals.some((record) => record.type === 1 && record.data === '192.168.0.15'));

  const txtQuery = encodeDnsQuery({ name: 'Conformance Pi._agentlan._tcp.local', type: 16 });
  const beforeTxt = socket.sent.length;
  socket.emit('message', txtQuery, { port: 5353, address: '192.168.0.15' });
  assert.ok(socket.sent.length > beforeTxt);
  const txtReply = parseDnsRecords(socket.sent[socket.sent.length - 1].buffer, { decodeDnsName });
  assert.equal(txtReply.answers[0].type, 16);
  assert.ok(txtReply.answers[0].data.includes('version=1'));

  const afterKnown = socket.sent.length;
  socket.emit('message', encodeDnsQuery({ name: 'other.local', type: 12 }), { port: 5353, address: '192.168.0.15' });
  socket.emit('message', Buffer.from('nope'), { port: 40000, address: '192.168.0.15' });
  assert.equal(socket.sent.length, afterKnown);

  await env.stop();
  env = null;
  assert.equal(socket.closed, true, 'mDNS socket must be closed on shutdown');
  const goodbye = parseDnsRecords(socket.sent[socket.sent.length - 1].buffer, { decodeDnsName });
  assert.ok(goodbye.answers.length > 0);
  assert.ok(goodbye.answers.every((record) => record.ttl === 0), 'goodbye records use TTL 0');
});

// --------------------------------------------------------------- uploads ---

test('Pi: uploads are authenticated multipart, land general files in the workspace and feed prompts', async (t) => {
  const env = await startPi({ options: { upload: { maxFileBytes: 16, maxFiles: 2 } } });
  t.after(() => env.stop());
  const { client, cookie } = await openClient(env);
  t.after(() => client.close());
  const session = await createSession(client, env.alpha);
  await client.request('sessions.open', { sessionId: session.id });

  const noCookie = await uploadFiles(env.baseUrl, null, {
    sessionId: session.id,
    files: [{ name: 'a.txt', mime: 'text/plain', data: 'hello' }],
  });
  assert.equal(noCookie.status, 401);
  assert.equal(noCookie.body.code, 'unauthorized');

  const malformed = await httpRequest(env.baseUrl, '/agentlan/v1/upload', {
    method: 'POST',
    body: 'not-a-multipart-body',
    headers: { 'Content-Type': 'multipart/form-data; boundary=missing', Cookie: cookie },
  });
  assert.equal(malformed.status, 400);
  assert.equal(malformed.body.code, 'bad-request');
  const noSession = await uploadFiles(env.baseUrl, cookie, {
    files: [{ name: 'a.txt', mime: 'text/plain', data: 'hello' }],
  });
  assert.equal(noSession.status, 400);
  assert.match(noSession.body.message, /sessionId/);
  const noFiles = await uploadFiles(env.baseUrl, cookie, { sessionId: session.id, files: [] });
  assert.equal(noFiles.status, 400);
  const unknownSession = await uploadFiles(env.baseUrl, cookie, {
    sessionId: 'missing-session',
    files: [{ name: 'a.txt', mime: 'text/plain', data: 'hello' }],
  });
  assert.equal(unknownSession.status, 404);
  assert.equal(unknownSession.body.code, 'not-found');

  // General file: response carries the workspace-relative path and the bytes
  // are stored under <workspace>/.agentlan/uploads/<session>/.
  const fileBytes = Buffer.from('notes');
  const fileResponse = await uploadFiles(env.baseUrl, cookie, {
    sessionId: session.id,
    files: [{ name: 'note.txt', mime: 'text/plain', data: fileBytes }],
  });
  assert.equal(fileResponse.status, 200);
  const fileAttachment = fileResponse.body.attachments[0];
  assert.equal(fileAttachment.kind, 'file');
  assert.equal(fileAttachment.name, 'note.txt');
  assert.equal(fileAttachment.size, fileBytes.length);
  assert.ok(fileAttachment.workspacePath.startsWith('.agentlan/uploads/'), 'Pi general files carry workspacePath');
  assert.ok(!path.isAbsolute(fileAttachment.workspacePath), 'workspacePath is workspace-relative');
  const storedFile = path.join(env.alpha, fileAttachment.workspacePath);
  assert.deepEqual(await readFile(storedFile), fileBytes, 'uploaded file exists inside the workspace');
  assert.ok(storedFile.startsWith(path.join(env.alpha, '.agentlan', 'uploads') + path.sep), 'stored below .agentlan/uploads');

  // Image: classified from the MIME type.
  const imageBytes = Buffer.from('PNGDATA');
  const imageResponse = await uploadFiles(env.baseUrl, cookie, {
    sessionId: session.id,
    files: [{ name: 'dot.png', mime: 'image/png', data: imageBytes }],
  });
  assert.equal(imageResponse.status, 200);
  const imageAttachment = imageResponse.body.attachments[0];
  assert.equal(imageAttachment.kind, 'image');
  assert.equal(imageAttachment.name, 'dot.png');
  assert.equal(imageAttachment.size, imageBytes.length);

  // Limits.
  const tooMany = await uploadFiles(env.baseUrl, cookie, {
    sessionId: session.id,
    files: [
      { name: 'a.txt', mime: 'text/plain', data: 'a' },
      { name: 'b.txt', mime: 'text/plain', data: 'b' },
      { name: 'c.txt', mime: 'text/plain', data: 'c' },
    ],
  });
  assert.equal(tooMany.status, 413);
  assert.equal(tooMany.body.code, 'upload-failed');
  const tooLarge = await uploadFiles(env.baseUrl, cookie, {
    sessionId: session.id,
    files: [{ name: 'big.txt', mime: 'text/plain', data: Buffer.alloc(17, 'x') }],
  });
  assert.equal(tooLarge.status, 413);
  assert.equal(tooLarge.body.code, 'upload-failed');
  assert.match(tooLarge.body.message, /too large/i);

  // Uploads feed session.prompt: the image goes to Pi as an image part, the
  // general file as a workspace-relative reference; both appear on the user item.
  const prompted = await client.request('session.prompt', {
    sessionId: session.id,
    text: 'check attached',
    attachments: [{ uploadId: imageAttachment.id }, { uploadId: fileAttachment.id }],
  });
  assert.equal(typeof prompted.runId, 'string');
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'finished');
  const opened = await client.request('sessions.open', { sessionId: session.id });
  const userItem = opened.transcript.items.find((item) => item.id === prompted.userItemId);
  assert.ok(userItem, 'user item present in the transcript');
  assert.equal(userItem.role, 'user');
  assert.ok(Array.isArray(userItem.attachments) && userItem.attachments.length === 2);
  assert.deepEqual(userItem.attachments.map((attachment) => attachment.name).sort(), ['dot.png', 'note.txt']);
  assert.ok(userItem.text.includes('check attached'));
  assert.ok(userItem.text.includes(fileAttachment.workspacePath), 'file reference is given to the model');

  const unknownUpload = await client.sendCommand('session.prompt', {
    sessionId: session.id,
    text: 'nope',
    attachments: [{ uploadId: 'up_missing' }],
  });
  assertErrorReply(unknownUpload, 'bad-request', /Unknown attachment/);
});

// ------------------------------------------------------------- workspaces ---

test('Pi: workspace list/browse and sessions.create stay inside allowed roots', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());

  const before = await client.request('workspace.list', {});
  assert.deepEqual(before.workspaces, [], 'no known workspaces before any session exists');

  await mkdirSafe(path.join(env.alpha, 'docs'));
  await mkdirSafe(path.join(env.alpha, 'nested'));
  const rootBrowse = await client.request('workspace.browse', {});
  assert.equal(rootBrowse.path, env.workspaceRoot);
  assert.equal(rootBrowse.parent, null);
  assert.deepEqual(rootBrowse.entries.map((entry) => entry.name), ['alpha', 'beta'], 'hidden folders and escaping symlinks are omitted');
  for (const entry of rootBrowse.entries) {
    assert.equal(entry.isDirectory, true);
    assert.equal(entry.path, path.join(env.workspaceRoot, entry.name));
  }
  const nested = await client.request('workspace.browse', { path: env.alpha });
  assert.equal(nested.path, env.alpha);
  assert.equal(nested.parent, env.workspaceRoot);
  assert.deepEqual(nested.entries.map((entry) => entry.name), ['docs', 'nested']);

  const outside = await client.sendCommand('workspace.browse', { path: env.outside });
  assertErrorReply(outside, 'workspace-invalid', /outside the allowed workspace roots/);
  const missing = await client.sendCommand('workspace.browse', { path: path.join(env.workspaceRoot, 'missing') });
  assertErrorReply(missing, 'not-found');
  const escape = await client.sendCommand('workspace.browse', { path: path.join(env.workspaceRoot, 'escape-link') });
  assertErrorReply(escape, 'workspace-invalid', /outside the allowed workspace roots/);
  await writeFile(path.join(env.alpha, 'file.txt'), 'x', 'utf8');
  const fileBrowse = await client.sendCommand('workspace.browse', { path: path.join(env.alpha, 'file.txt') });
  assertErrorReply(fileBrowse, 'workspace-invalid', /not a folder/);

  const created = await createSession(client, env.alpha);
  assert.equal(created.workspaceId, env.alpha);
  assert.equal(created.workspaceName, 'alpha');
  const opened = await client.request('sessions.open', { sessionId: created.id });
  assert.deepEqual(opened.transcript.items, []);
  assert.deepEqual(opened.pendingInteractions, []);
  assert.equal(opened.activeRun, null);

  const known = await client.request('workspace.list', {});
  assert.equal(known.workspaces.length, 1);
  assert.equal(known.workspaces[0].id, env.alpha);
  assert.equal(known.workspaces[0].name, 'alpha');
  assert.equal(known.workspaces[0].known, true);

  const badCreate = await client.sendCommand('sessions.create', { workspaceId: env.outside });
  assertErrorReply(badCreate, 'workspace-invalid', /outside the allowed workspace roots/);
  const missingCreate = await client.sendCommand('sessions.create', { workspaceId: path.join(env.workspaceRoot, 'nope') });
  assertErrorReply(missingCreate, 'not-found');
});

async function mkdirSafe(dir) {
  const { mkdir } = await import('node:fs/promises');
  await mkdir(dir, { recursive: true });
}

// ------------------------------------------------------- search and list ---

test('Pi: sessions.search covers derived titles and message content; rename, delete and list filters work', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());

  const first = await createSession(client, env.alpha);
  await client.request('sessions.open', { sessionId: first.id });
  await client.request('session.prompt', { sessionId: first.id, text: 'Hello Pi needle' });
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'finished');

  const second = await createSession(client, env.beta);
  await client.request('sessions.open', { sessionId: second.id });
  await client.request('session.prompt', { sessionId: second.id, text: 'Zebra crossing question' });
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'finished');

  const sessionsOnDisk = (await readdir(env.sessionDir)).filter((name) => name.endsWith('.jsonl'));
  assert.equal(sessionsOnDisk.length, 2, 'stub Pi writes one session file per prompted session');

  // The first user prompt is also the derived title; a later assistant text
  // is found as a content match only.
  const content = await client.request('sessions.search', { query: 'Done.' });
  assert.equal(content.results.length, 2, 'both default runs ended with Done.');
  for (const result of content.results) {
    assert.equal(result.match, 'content');
    assert.match(result.snippet, /Done\./);
  }

  const title = await client.request('sessions.search', { query: 'Hello Pi' });
  assert.equal(title.results.length, 1);
  assert.equal(title.results[0].session.id, first.id);
  assert.equal(title.results[0].match, 'title');
  assert.equal(title.results[0].snippet, 'Hello Pi needle');

  const none = await client.request('sessions.search', { query: 'no-such-token-here' });
  assert.deepEqual(none.results, []);
  assertErrorReply(await client.sendCommand('sessions.search', { query: '   ' }), 'bad-request');

  // Rename (live child set_session_name + session_info) and search by the new name.
  const renamed = await client.request('sessions.rename', { sessionId: first.id, title: 'Renamed Pi chat' });
  assert.equal(renamed.session.title, 'Renamed Pi chat');
  const byRenamed = await client.request('sessions.search', { query: 'Renamed Pi' });
  assert.equal(byRenamed.results.length, 1);
  assert.equal(byRenamed.results[0].match, 'title');
  assert.equal(byRenamed.results[0].session.id, first.id);

  const active = await client.request('sessions.list', {});
  assert.deepEqual(active.sessions.map((session) => session.id).sort(), [first.id, second.id].sort());
  for (const session of active.sessions) {
    assert.equal(typeof session.createdAt, 'number');
    assert.equal(typeof session.updatedAt, 'number');
    assert.equal(typeof session.pinned, 'boolean');
    assert.equal(typeof session.archived, 'boolean');
    assert.equal(typeof session.running, 'boolean');
    assert.equal(typeof session.pendingInteractions, 'number');
    assert.equal('sandbox' in session, false, 'Pi session summaries carry no sandbox policy');
  }
  assert.deepEqual((await client.request('sessions.list', { filter: 'archived' })).sessions, []);
  assert.deepEqual((await client.request('sessions.list', { filter: 'pinned' })).sessions, []);

  // Model and thinking pickers are live capabilities on Pi; levels are per model.
  const models = client.hello.models.map((model) => model.id);
  assert.ok(models.includes('stub/stub-fast'));
  const reasoningModel = client.hello.models.find((model) => model.id === 'stub/stub-model');
  const noLevelsModel = client.hello.models.find((model) => model.id === 'stub/stub-fast');
  assert.ok(reasoningModel.thinking.length > 0);
  assert.deepEqual(noLevelsModel.thinking, []);
  const modelSet = await client.request('session.setModel', { sessionId: first.id, model: 'stub/stub-fast' });
  assert.equal(modelSet.session.model, 'stub/stub-fast');
  assert.equal(modelSet.session.thinking, undefined);
  assertErrorReply(
    await client.sendCommand('session.setThinking', { sessionId: first.id, thinking: 'high' }),
    'bad-request',
  );
  const back = await client.request('session.setModel', { sessionId: first.id, model: 'stub/stub-model' });
  assert.equal(back.session.model, 'stub/stub-model');
  assert.equal(back.session.thinking, reasoningModel.defaultThinking ?? reasoningModel.thinking[0].id);
  const thinkingSet = await client.request('session.setThinking', { sessionId: first.id, thinking: 'high' });
  assert.equal(thinkingSet.session.thinking, 'high');
  assertErrorReply(await client.sendCommand('session.setModel', { sessionId: first.id, model: 'nope' }), 'bad-request');
  assertErrorReply(await client.sendCommand('session.setThinking', { sessionId: first.id, thinking: 'max' }), 'bad-request');

  // Delete is supported on Pi: removes the runtime, the file and the session.
  const deleted = await client.request('sessions.delete', { sessionId: second.id });
  assert.deepEqual(deleted, { sessionId: second.id, deleted: true });
  assertErrorReply(await client.sendCommand('sessions.open', { sessionId: second.id }), 'not-found');
  const remaining = (await readdir(env.sessionDir)).filter((name) => name.endsWith('.jsonl'));
  assert.equal(remaining.length, 1, 'delete removes the session file');
  const afterDelete = await client.request('sessions.list', {});
  assert.deepEqual(afterDelete.sessions.map((session) => session.id), [first.id]);
  assertErrorReply(await client.sendCommand('sessions.delete', { sessionId: second.id }), 'not-found');
  assertErrorReply(await client.sendCommand('sessions.delete', {}), 'bad-request');
});

// ------------------------------------- open / live events / alert routing ---

test('Pi: sessions.open + live events, delivery ticks, normalized items and alert routing', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const a = await openClient(env);
  const bystander = await openClient(env);
  const watcher = await openClient(env, { alerts: true });
  t.after(async () => {
    await a.client.close();
    await bystander.client.close();
    await watcher.client.close();
  });
  assert.deepEqual(watcher.alertsSnapshot, { watching: true, pending: [], activeRuns: [] });

  const created = await createSession(a.client, env.alpha);
  const sessionId = created.id;
  const opened = await a.client.request('sessions.open', { sessionId });
  assert.equal(opened.session.id, sessionId);
  assert.equal(opened.session.workspaceId, env.alpha);
  assert.equal(opened.session.workspaceName, 'alpha');
  assert.deepEqual(opened.transcript.items, []);
  assert.deepEqual(opened.pendingInteractions, []);
  assert.equal(opened.activeRun, null);

  const prompted = await a.client.request('session.prompt', { sessionId, text: 'Hello live' });
  assert.equal(prompted.sessionId, sessionId);
  assert.match(prompted.runId, /^r_/);
  assert.equal(typeof prompted.userItemId, 'string');

  const runStarted = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'started');
  assert.equal(runStarted.runId, prompted.runId);
  assert.equal(runStarted.sessionId, sessionId);
  assert.equal(typeof runStarted.startedAt, 'number');

  // Delivery ticks: sent when the assistant starts, read at the first output;
  // never downgraded and always for the prompt's user item.
  await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'finished');
  const deliveries = a.client.allMessages().filter((message) => message.type === 'delivery' && message.sessionId === sessionId);
  const sent = deliveries.filter((message) => message.phase === 'sent');
  const read = deliveries.filter((message) => message.phase === 'read');
  assert.ok(sent.length >= 1, 'expected a sent tick');
  assert.ok(read.length >= 1, 'expected a read tick');
  for (const delivery of deliveries) {
    assert.equal(delivery.itemId, prompted.userItemId);
    assert.equal(delivery.runId, prompted.runId);
    assert.ok(['sent', 'read', 'failed'].includes(delivery.phase));
    assert.equal(typeof delivery.at, 'number');
  }
  const firstSentIndex = a.client.allMessages().findIndex((message) => message.type === 'delivery' && message.phase === 'sent');
  const firstReadIndex = a.client.allMessages().findIndex((message) => message.type === 'delivery' && message.phase === 'read');
  assert.ok(firstSentIndex !== -1 && firstReadIndex !== -1 && firstSentIndex < firstReadIndex, 'sent precedes read');

  const userTranscript = await waitForEvent(a.client, (message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId));
  const userItem = userTranscript.items.find((item) => item.id === prompted.userItemId);
  assert.equal(userItem.role, 'user');
  assert.equal(userItem.kind, 'message');
  assert.equal(userItem.text, 'Hello live');
  assert.deepEqual(userItem.turn, { startedAt: runStarted.startedAt, status: 'running' });

  // Normalized assistant/thinking/tool items reach done state with growing text.
  const itemEvents = a.client.allMessages().filter((message) => ['assistant', 'thinking', 'tool'].includes(message.type) && message.sessionId === sessionId);
  const doneEvents = itemEvents.filter((message) => message.done === true);
  const doneTexts = new Set(doneEvents.map((message) => message.item.text));
  assert.ok(doneTexts.has('Hello '), 'streamed first assistant item');
  assert.ok(doneTexts.has('Done.'), 'final assistant item');
  assert.ok(doneEvents.some((message) => message.item.kind === 'thinking' && message.item.text === 'Thinking...'));
  const toolDone = doneEvents.find((message) => message.item.kind === 'tool' && message.item.tool?.callId === 'call_1' && message.item.tool?.status === 'completed');
  assert.ok(toolDone, 'completed bash tool item');
  assert.equal(toolDone.item.tool.name, 'bash');
  assert.equal(toolDone.item.text, 'file1\nfile2\n');
  assert.equal(toolDone.item.status, 'complete');
  const lastTextById = new Map();
  for (const message of itemEvents) {
    assert.equal(typeof message.itemId, 'string');
    assert.equal(typeof message.item.id, 'string');
    assert.equal(typeof message.item.role, 'string');
    assert.equal(typeof message.item.kind, 'string');
    assert.equal(typeof message.item.text, 'string');
    assert.equal(typeof message.delta, 'string');
    assert.equal(typeof message.done, 'boolean');
    const previous = lastTextById.get(message.itemId) ?? '';
    assert.ok(message.item.text.startsWith(previous), `text for ${message.itemId} must grow monotonically`);
    lastTextById.set(message.itemId, message.item.text);
  }

  // Ordering: run started first, terminal run last after every done item event.
  const messages = a.client.allMessages();
  const startedIndex = messages.findIndex((message) => message.type === 'run' && message.status === 'started' && message.runId === prompted.runId);
  const finishedIndex = messages.findIndex((message) => message.type === 'run' && message.status === 'finished' && message.runId === prompted.runId);
  const lastDoneIndex = Math.max(
    ...messages.map((message, index) => (['assistant', 'thinking', 'tool'].includes(message.type) && message.done === true && message.sessionId === sessionId ? index : -1)),
  );
  assert.ok(startedIndex !== -1 && finishedIndex !== -1 && startedIndex < finishedIndex);
  assert.ok(lastDoneIndex < finishedIndex, 'terminal run must follow the last done item event');
  const finished = messages[finishedIndex];
  assert.equal(typeof finished.endedAt, 'number');
  for (const message of messages) {
    if (['assistant', 'thinking', 'tool', 'delivery', 'run', 'transcript', 'interaction', 'session'].includes(message.type)) {
      assert.equal(message.sessionId, sessionId, `${message.type} event needs sessionId`);
    }
  }

  // Reopened transcript matches the normalized items.
  const reopened = await a.client.request('sessions.open', { sessionId });
  assert.ok(reopened.transcript.items.some((item) => item.role === 'user' && item.text === 'Hello live'));
  assert.ok(reopened.transcript.items.some((item) => item.role === 'assistant' && item.kind === 'message' && item.text === 'Done.'));
  assert.ok(reopened.transcript.items.some((item) => item.kind === 'tool' && item.tool?.name === 'bash'));
  assert.equal(reopened.transcript.items.some((item) => item.agentUpdate !== undefined), false);
  assert.equal(reopened.activeRun, null);
  assert.deepEqual(reopened.transcript.items.find((item) => item.id === prompted.userItemId).turn, {
    startedAt: runStarted.startedAt,
    endedAt: finished.endedAt,
    status: 'finished',
  });

  // Alert watcher: terminal run + session summary only, no item/delivery events.
  const alertRun = await waitForEvent(watcher.client, (message) => message.type === 'run' && message.status === 'finished' && message.runId === prompted.runId);
  assert.equal(alertRun.session.id, sessionId);
  assert.equal(alertRun.session.workspaceName, 'alpha');
  await sleep(20);
  const alertMessages = watcher.client.allMessages();
  assert.equal(alertMessages.some((message) => ['assistant', 'thinking', 'tool', 'delivery', 'transcript'].includes(message.type)), false);
  assert.equal(alertMessages.some((message) => message.type === 'run' && message.status === 'started'), false);

  // Bystander gets nothing but hello.
  assert.equal(bystander.client.allMessages().length, 1, 'bystander only received hello');
  assert.equal(bystander.client.pending(), 0);
});

// ------------------------------------------------------ busy/stop/errors ----

test('Pi: busy rejection, stop idempotency, failed runs and not-supported gates', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const a = await openClient(env);
  const watcher = await openClient(env, { alerts: true });
  t.after(async () => {
    await a.client.close();
    await watcher.client.close();
  });
  const created = await createSession(a.client, env.alpha);
  const sessionId = created.id;
  await a.client.request('sessions.open', { sessionId });

  const held = await a.client.request('session.prompt', { sessionId, text: 'HOLD busy check' });
  await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'started' && message.runId === held.runId);
  await waitForEvent(a.client, (message) => message.type === 'transcript' && message.items.some((item) => item.id === held.userItemId));

  const busy = await a.client.sendCommand('session.prompt', { sessionId, text: 'Too soon' });
  assertErrorReply(busy, 'busy', /^The chat is already working\.$/);

  const runningSnapshot = await watcher.client.request('alerts.watch', { enabled: true });
  assert.equal(runningSnapshot.activeRuns.length, 1);
  assert.equal(runningSnapshot.activeRuns[0].runId, held.runId);
  assert.equal(runningSnapshot.activeRuns[0].session.id, sessionId);
  assert.equal(typeof runningSnapshot.activeRuns[0].startedAt, 'number');
  assert.deepEqual(runningSnapshot.pending, []);
  assert.equal(watcher.client.allMessages().some((message) => message.type === 'run' && message.status === 'started'), false);

  const stopped = await a.client.request('session.stop', { sessionId });
  assert.deepEqual(stopped, { sessionId, stopped: true, runId: held.runId });
  const stoppedRun = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'stopped');
  assert.equal(stoppedRun.runId, held.runId);
  const alertStopped = await waitForEvent(watcher.client, (message) => message.type === 'run' && message.status === 'stopped');
  assert.equal(alertStopped.runId, held.runId);
  assert.equal(alertStopped.session.id, sessionId);
  const idleStop = await a.client.request('session.stop', { sessionId });
  assert.deepEqual(idleStop, { sessionId, stopped: false });
  assertErrorReply(await a.client.sendCommand('session.stop', { sessionId: 'missing' }), 'not-found');

  // Failed run: terminal error + error transcript item.
  const failing = await a.client.request('session.prompt', { sessionId, text: 'ERROR please' });
  const errored = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'error');
  assert.equal(errored.runId, failing.runId);
  assert.equal(errored.error.code, 'bad-request');
  assert.equal(errored.error.message, 'Simulated provider failure.');
  const alertError = await waitForEvent(watcher.client, (message) => message.type === 'run' && message.status === 'error');
  assert.equal(alertError.runId, failing.runId);
  assert.equal(alertError.session.id, sessionId);
  const failedOpen = await a.client.request('sessions.open', { sessionId });
  assert.ok(failedOpen.transcript.items.some((item) => item.kind === 'error' && item.text === 'Simulated provider failure.'));

  // Capability gates precede parameter validation, with the frozen wording.
  assertErrorReply(await a.client.sendCommand('sessions.pin', {}), 'not-supported', /^Not supported yet: pinning chats\.$/);
  assertErrorReply(await a.client.sendCommand('sessions.archive', {}), 'not-supported', /^Not supported yet: archiving chats\.$/);
  assertErrorReply(
    await a.client.sendCommand('session.prompt', { sessionId, text: 'x', editOf: 'u_1' }),
    'not-supported',
    /^Not supported yet: editing messages\.$/,
  );
  assertErrorReply(
    await a.client.sendCommand('session.prompt', { sessionId, retryOf: 'a_1' }),
    'not-supported',
    /^Not supported yet: retrying messages\.$/,
  );

  // Generic protocol errors; the connection stays usable afterwards.
  assertErrorReply(await a.client.sendCommand('sessions.frobnicate', {}), 'bad-request', /Unknown command: sessions\.frobnicate/);
  const badFrame = await rawError(a.client, '{not json');
  assert.equal(badFrame.code, 'bad-request');
  assert.equal(badFrame.scope, 'connection');
  assert.equal(badFrame.id, undefined);
  assertErrorReply(await a.client.sendCommand('sessions.open', {}), 'bad-request');
  assertErrorReply(await a.client.sendCommand('sessions.open', { sessionId: 'missing' }), 'not-found');
  assertErrorReply(await a.client.sendCommand('session.prompt', { sessionId: 'missing', text: 'x' }), 'not-found');
  const stillAlive = await a.client.request('sessions.list', {});
  assert.ok(Array.isArray(stillAlive.sessions));
});

async function rawError(client, rawText) {
  const seen = client.messages.length;
  client.sendRaw(rawText);
  return waitForEvent(client, (message) => message.type === 'error' && message.scope === 'connection' && client.messages.indexOf(message) >= seen);
}

// ------------------------------------------ interactions + reconnect snap ---

test('Pi: interaction lifecycle, pending snapshots and reconnect resync', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const a = await openClient(env);
  const watcher = await openClient(env, { alerts: true });
  t.after(async () => {
    await a.client.close();
    await watcher.client.close();
  });
  const created = await createSession(a.client, env.alpha);
  const sessionId = created.id;
  await a.client.request('sessions.open', { sessionId });

  const prompted = await a.client.request('session.prompt', { sessionId, text: 'CONFIRM please' });
  await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'started' && message.runId === prompted.runId);
  const requested = await waitForEvent(a.client, (message) => message.type === 'interaction' && message.action === 'requested');
  assert.equal(requested.sessionId, sessionId);
  const interaction = requested.interaction;
  assert.equal(interaction.kind, 'confirm');
  assert.equal(interaction.title, 'Allow command?');
  assert.equal(interaction.prompt, 'Run a dangerous command?');
  assert.equal(interaction.status, 'pending');
  assert.deepEqual(interaction.options, [
    { id: 'yes', label: 'Yes' },
    { id: 'no', label: 'No' },
  ]);
  assert.equal(typeof interaction.createdAt, 'number');

  // Snapshots while the run waits on the dialog.
  const openSnapshot = await a.client.request('sessions.open', { sessionId });
  assert.equal(openSnapshot.pendingInteractions.length, 1);
  assert.equal(openSnapshot.pendingInteractions[0].id, interaction.id);
  assert.equal(openSnapshot.activeRun.runId, prompted.runId);
  const alertSnapshot = await watcher.client.request('alerts.watch', { enabled: true });
  assert.equal(alertSnapshot.pending.length, 1);
  assert.equal(alertSnapshot.pending[0].interaction.id, interaction.id);
  assert.equal(alertSnapshot.pending[0].session.id, sessionId);
  assert.equal(alertSnapshot.activeRuns.length, 1);
  assert.equal(alertSnapshot.activeRuns[0].runId, prompted.runId);

  // Reconnect: a fresh connection gets the same pending interaction and run
  // through sessions.open and alerts.watch, then settles it.
  const reconnected = await openClient(env);
  t.after(() => reconnected.client.close());
  const afterReconnect = await reconnected.client.request('sessions.open', { sessionId });
  assert.equal(afterReconnect.pendingInteractions.length, 1);
  assert.equal(afterReconnect.pendingInteractions[0].id, interaction.id);
  assert.equal(afterReconnect.activeRun.runId, prompted.runId);
  const alertsAfterReconnect = await reconnected.client.request('alerts.watch', { enabled: true });
  assert.equal(alertsAfterReconnect.pending.length, 1);
  assert.equal(alertsAfterReconnect.pending[0].interaction.id, interaction.id);
  assert.equal(alertsAfterReconnect.activeRuns[0].runId, prompted.runId);

  const invalid = await reconnected.client.sendCommand('interactions.answer', {
    sessionId,
    interactionId: interaction.id,
    answer: { optionId: 'maybe' },
  });
  assertErrorReply(invalid, 'bad-request');
  assert.equal((await reconnected.client.request('sessions.open', { sessionId })).pendingInteractions.length, 1);

  const answered = await reconnected.client.request('interactions.answer', {
    sessionId,
    interactionId: interaction.id,
    answer: { optionId: 'yes' },
  });
  assert.equal(answered.sessionId, sessionId);
  assert.equal(answered.interactionId, interaction.id);
  assert.equal(answered.status, 'answered');
  assert.deepEqual(answered.answer, { optionId: 'yes' });

  const resolved = await waitForEvent(reconnected.client, (message) => message.type === 'interaction' && message.action === 'resolved');
  assert.equal(resolved.interaction.id, interaction.id);
  assert.equal(resolved.interaction.status, 'answered');
  assert.equal(resolved.interaction.resolution.status, 'answered');
  assert.deepEqual(resolved.interaction.resolution.answer, { optionId: 'yes' });
  assert.equal(typeof resolved.interaction.resolution.answeredAt, 'number');
  const watcherResolved = await waitForEvent(watcher.client, (message) => message.type === 'interaction' && message.action === 'resolved');
  assert.equal(watcherResolved.interaction.id, interaction.id);

  // The dialog answer reaches the Pi child: the run completes with its echo.
  const echo = await waitForEvent(
    reconnected.client,
    (message) => message.type === 'assistant' && message.done === true && message.item.text === 'Echo: decision:allowed',
  );
  assert.equal(echo.sessionId, sessionId);
  const finishedRun = await waitForEvent(reconnected.client, (message) => message.type === 'run' && message.status === 'finished');
  assert.equal(finishedRun.runId, prompted.runId);
  const finalOpen = await reconnected.client.request('sessions.open', { sessionId });
  assert.equal(finalOpen.activeRun, null);
  assert.deepEqual(finalOpen.pendingInteractions, []);

  // Late answer is rejected as interaction-closed; unknown id is not-found.
  assertErrorReply(
    await reconnected.client.sendCommand('interactions.answer', {
      sessionId,
      interactionId: interaction.id,
      answer: { optionId: 'no' },
    }),
    'interaction-closed',
  );
  assertErrorReply(
    await reconnected.client.sendCommand('interactions.answer', {
      sessionId,
      interactionId: 'missing',
      answer: { optionId: 'yes' },
    }),
    'not-found',
  );
});

// ---------------------------------------------------------- autocomplete ---

test('Pi: session.autocomplete lists prompt templates, extension commands and skills', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  assert.equal(client.hello.capabilities.autocomplete, true);
  const session = await createSession(client, env.alpha);

  const all = await client.request('session.autocomplete', { sessionId: session.id });
  assert.equal(all.sessionId, session.id);
  assert.equal(all.trigger, '/');
  assert.deepEqual(all.candidates, [
    { kind: 'command', name: 'fix-tests', description: '[p] Fix failing tests', insertText: '/fix-tests ' },
    { kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' },
    { kind: 'skill', name: 'skill:pdf-tools', description: '[u] Extract text from PDFs', insertText: '/skill:pdf-tools ' },
  ]);

  const pdf = await client.request('session.autocomplete', { sessionId: session.id, query: 'pdf' });
  assert.deepEqual(pdf.candidates.map((item) => item.name), ['skill:pdf-tools']);
  const fullName = await client.request('session.autocomplete', { sessionId: session.id, query: 'skill:pdf' });
  assert.deepEqual(fullName.candidates.map((item) => item.name), ['skill:pdf-tools']);
  const none = await client.request('session.autocomplete', { sessionId: session.id, query: 'zzz' });
  assert.deepEqual(none.candidates, []);
  const whitespace = await client.request('session.autocomplete', { sessionId: session.id, query: 'fix ' });
  assert.deepEqual(whitespace.candidates, []);
  assertErrorReply(await client.sendCommand('session.autocomplete', { sessionId: 'missing-session' }), 'not-found');
  assertErrorReply(await client.sendCommand('session.autocomplete', {}), 'bad-request');
});

test('Pi: autocomplete include offers compact first and session.command runs /compact', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  assert.equal(client.hello.capabilities.hostCommands, true);
  const session = await createSession(client, env.alpha);

  // Omitted include stays the v1.5.1 prompt-capable catalog.
  const skillsOnly = await client.request('session.autocomplete', { sessionId: session.id });
  assert.deepEqual(skillsOnly.candidates.map((item) => item.name), ['fix-tests', 'deploy', 'skill:pdf-tools']);
  const unknown = await client.request('session.autocomplete', { sessionId: session.id, include: ['future'] });
  assert.deepEqual(unknown.candidates.map((item) => item.name), ['fix-tests', 'deploy', 'skill:pdf-tools']);

  const withCommands = await client.request('session.autocomplete', { sessionId: session.id, include: ['commands'] });
  assert.deepEqual(withCommands.candidates, [
    { kind: 'command', name: 'compact', description: 'Manually compact the session context', insertText: '/compact ' },
    { kind: 'command', name: 'fix-tests', description: '[p] Fix failing tests', insertText: '/fix-tests ' },
    { kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' },
    { kind: 'skill', name: 'skill:pdf-tools', description: '[u] Extract text from PDFs', insertText: '/skill:pdf-tools ' },
  ]);
  const comp = await client.request('session.autocomplete', { sessionId: session.id, query: 'comp', include: ['commands'] });
  assert.deepEqual(comp.candidates.map((item) => item.name), ['compact']);

  const compacted = await client.request('session.command', { sessionId: session.id, line: '  /compact  ' });
  assert.deepEqual(compacted, {
    sessionId: session.id,
    matched: true,
    command: { name: 'compact', kind: 'success', text: 'Compacted the session context (~1200 → ~300 tokens).' },
  });
  // Prompt-capable lines are not host commands and stay on the prompt path.
  const planned = await client.request('session.command', { sessionId: session.id, line: '/deploy' });
  assert.deepEqual(planned, { sessionId: session.id, matched: false });
  assertErrorReply(await client.sendCommand('session.command', { sessionId: 'missing-session', line: '/compact' }), 'not-found');
  assertErrorReply(await client.sendCommand('session.command', { sessionId: session.id, line: '' }), 'bad-request');

  // A Pi compaction rejection is a matched command error with the Pi text.
  const rejecting = await startPi({ options: { piEnv: { STUB_PI_COMPACT_ERROR: 'Nothing to compact (session too small)' } } });
  t.after(() => rejecting.stop());
  const rejectingClient = await openClient(rejecting);
  t.after(() => rejectingClient.client.close());
  const rejectingSession = await createSession(rejectingClient.client, rejecting.alpha);
  const failed = await rejectingClient.client.request('session.command', {
    sessionId: rejectingSession.id,
    line: '/compact',
  });
  assert.deepEqual(failed, {
    sessionId: rejectingSession.id,
    matched: true,
    command: { name: 'compact', kind: 'error', text: 'Nothing to compact (session too small)' },
  });
});

test('Pi: queued and steered follow-ups keep the active run and publish user items with returned ids', async (t) => {
  const env = await startPi({ options: { piEnv: { STUB_PI_STEP_MS: '25' } } });
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  assert.equal(client.hello.capabilities.queue, true);
  assert.equal(client.hello.capabilities.steer, true);
  const session = await createSession(client, env.alpha);
  await client.request('sessions.open', { sessionId: session.id });

  const first = await client.request('session.prompt', { sessionId: session.id, text: 'First run' });
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'started' && message.runId === first.runId);

  const queued = await client.request('session.prompt', {
    sessionId: session.id,
    text: 'queued follow-up',
    delivery: 'queue',
  });
  assert.equal(queued.sessionId, session.id);
  assert.equal(queued.runId, first.runId);
  assert.equal(queued.queued, true);
  assert.equal(queued.delivery, 'queue');
  assert.match(queued.userItemId, /^u_/);
  const steered = await client.request('session.prompt', {
    sessionId: session.id,
    text: 'steer follow-up',
    delivery: 'steer',
  });
  assert.equal(steered.runId, first.runId);
  assert.equal(steered.queued, true);
  assert.equal(steered.delivery, 'steer');
  assert.match(steered.userItemId, /^u_/);
  assert.notEqual(steered.userItemId, queued.userItemId);

  await waitForEvent(
    client,
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === queued.userItemId),
  );
  await waitForEvent(
    client,
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === steered.userItemId),
  );
  await waitForEvent(client, (message) => message.type === 'run' && message.runId === first.runId && message.status === 'finished');
  assert.deepEqual(
    client.allMessages().filter((message) => message.type === 'run' && message.status === 'started').map((message) => message.runId),
    [first.runId],
    'queued/steered follow-ups start no new AgentLAN run',
  );
  const opened = await client.request('sessions.open', { sessionId: session.id });
  assert.equal(opened.activeRun, null);
  const queuedItem = opened.transcript.items.find((item) => item.id === queued.userItemId);
  const steeredItem = opened.transcript.items.find((item) => item.id === steered.userItemId);
  assert.equal(queuedItem.text, 'queued follow-up');
  assert.equal(queuedItem.status, 'complete');
  assert.equal(queuedItem.runId, first.runId);
  assert.equal(steeredItem.text, 'steer follow-up');
  assert.equal(steeredItem.status, 'complete');
  assert.equal(steeredItem.runId, first.runId);
});

test('Pi: stop discards pending follow-ups and leaves the chat idle', async (t) => {
  const env = await startPi();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  const session = await createSession(client, env.alpha);
  await client.request('sessions.open', { sessionId: session.id });

  const held = await client.request('session.prompt', { sessionId: session.id, text: 'HOLD stop target' });
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'started' && message.runId === held.runId);
  const queued = await client.request('session.prompt', {
    sessionId: session.id,
    text: 'discard queued',
    delivery: 'queue',
  });
  const steered = await client.request('session.prompt', {
    sessionId: session.id,
    text: 'discard steer',
    delivery: 'steer',
  });
  assert.equal(queued.queued, true);
  assert.equal(steered.queued, true);

  const stopped = await client.request('session.stop', { sessionId: session.id });
  assert.equal(stopped.stopped, true);
  assert.equal(stopped.runId, held.runId);
  await waitForEvent(client, (message) => message.type === 'run' && message.runId === held.runId && message.status === 'stopped');
  const opened = await client.request('sessions.open', { sessionId: session.id });
  assert.equal(opened.activeRun, null);
  assert.equal(
    opened.transcript.items.some((item) => item.id === queued.userItemId || item.id === steered.userItemId),
    false,
    'discarded follow-ups never appear later',
  );
  const again = await client.request('session.stop', { sessionId: session.id });
  assert.deepEqual(again, { sessionId: session.id, stopped: false });
});
