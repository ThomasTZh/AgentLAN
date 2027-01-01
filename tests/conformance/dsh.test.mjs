/**
 * Cross-host conformance: the DSH host (production adapter) over the
 * independent fake DshServices seam (tools/fixtures/fake-dsh-services.mjs).
 *
 * Every check goes through HTTP/WebSocket with tools/protocol-client.mjs, i.e.
 * the same wire contract the Android app and the desktop page use. No real
 * DSH, model or user configuration is involved.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdir, mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { decodeDnsName, encodeDnsQuery } from '../../hosts/shared/src/index.js';
import {
  CAPABILITY_KEYS,
  installFakeDgram,
  loginOrThrow,
  openClient,
  parseDnsRecords,
  startDsh,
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

async function openSession(client, sessionId) {
  return client.request('sessions.open', { sessionId });
}

function assertErrorReply(reply, code, messagePattern) {
  assert.equal(reply.type, 'error', `expected error, got ${reply.type}`);
  assert.equal(reply.code, code);
  if (messagePattern) assert.match(reply.message, messagePattern);
}

// ------------------------------------------------------------------ auth ---

test('DSH: info, PIN auth, session cookie, hello and logout follow the protocol', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());

  const info = await getInfo(env.baseUrl);
  assert.equal(info.status, 200);
  assert.match(info.headers.get('content-type'), /^application\/json; charset=utf-8$/i);
  assert.equal(info.headers.get('cache-control'), 'no-store');
  assert.equal(Number(info.headers.get('content-length')), Buffer.byteLength(info.text));
  assert.equal(info.body.protocol, 1);
  assert.equal(info.body.harness, 'dsh');
  assert.equal(info.body.name, 'Conformance DSH');
  assert.equal(info.body.version, '0.1.0');
  assert.deepEqual(Object.keys(info.body.capabilities).sort(), [...CAPABILITY_KEYS].sort());
  for (const key of CAPABILITY_KEYS) assert.equal(typeof info.body.capabilities[key], 'boolean', `capability ${key}`);
  assert.equal(info.body.capabilities.delete, false);
  assert.equal(info.body.capabilities.pin, true);
  assert.equal(info.body.capabilities.archive, true);
  assert.equal(info.body.capabilities.search, true);
  assert.equal(info.body.capabilities.modelPicker, true);
  assert.equal(info.body.capabilities.thinkingPicker, true);
  assert.equal(info.body.capabilities.editMessage, false);
  assert.equal(info.body.capabilities.retryMessage, false);
  assert.equal(info.body.capabilities.interactions, true);
  assert.equal(info.body.capabilities.deliveryTicks, true);
  assert.equal(info.body.capabilities.sandboxPolicy, true);
  assert.equal(info.body.capabilities.agentUpdates, true);
  assert.equal(info.body.capabilities.fileDownload, true);
  assert.equal(info.body.capabilities.questionCustomAnswers, true);
  assert.equal(info.body.capabilities.autocomplete, true);
  assert.equal(info.body.capabilities.hostCommands, true);
  assert.equal(info.body.capabilities.agentTeams, true);
  assert.equal(info.body.capabilities.queue, true);
  assert.equal(info.body.capabilities.steer, true);
  assert.equal('sandbox' in info.body, false, '/info never carries the sandbox policy (workspace paths)');
  assert.deepEqual(info.body.auth, { cookie: 'agentlan_session', pinLength: 6 });
  assert.deepEqual(info.body.endpoints, {
    info: '/agentlan/v1/info',
    login: '/agentlan/v1/login',
    logout: '/agentlan/v1/logout',
    upload: '/agentlan/v1/upload',
    download: '/agentlan/v1/download',
    ws: '/agentlan/v1/ws',
  });
  assert.ok(info.body.upload.maxFileBytes > 0);
  assert.ok(info.body.upload.maxFiles > 0);
  assert.equal(info.text.includes(env.pin), false, '/info must never contain the PIN');

  // Unknown path and wrong method use the frozen error shape.
  const unknown = await httpRequest(env.baseUrl, '/agentlan/v1/nope');
  assert.equal(unknown.status, 404);
  assert.equal(unknown.body.type, 'error');
  assert.equal(unknown.body.code, 'not-found');
  const wrongMethod = await httpRequest(env.baseUrl, '/agentlan/v1/info', { method: 'POST' });
  assert.equal(wrongMethod.status, 405);
  assert.equal(wrongMethod.body.code, 'bad-request');
  assert.equal(wrongMethod.headers.get('allow'), 'GET');

  // Wrong PIN: 401 + remainingAttempts; numeric PIN and malformed JSON: 400.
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

  // Correct PIN: 200 body + HttpOnly SameSite=Strict session cookie.
  const ok = await login(env.baseUrl, env.pin);
  assert.equal(ok.status, 200);
  assert.equal(ok.body.ok, true);
  assert.equal(ok.body.protocol, 1);
  assert.equal(ok.body.harness, 'dsh');
  assert.equal(ok.body.name, 'Conformance DSH');
  assert.equal(ok.body.version, '0.1.0');
  assert.equal(typeof ok.body.expiresAt, 'number');
  const sessionCookie = ok.cookies.find((entry) => entry.name === 'agentlan_session');
  assert.ok(sessionCookie, 'login must set agentlan_session');
  assert.match(sessionCookie.header, /^agentlan_session=[^;]+; Path=\/; HttpOnly; SameSite=Strict; Max-Age=\d+$/);
  assert.match(sessionCookie.value, /^[A-Za-z0-9_-]{40,}$/, 'opaque 32-byte base64url token');
  assert.equal(ok.text.includes('Set-Cookie'), false);
  const cookie = `agentlan_session=${sessionCookie.value}`;

  // Protected endpoints reject a missing cookie before anything else.
  const uploadNoCookie = await httpRequest(env.baseUrl, '/agentlan/v1/upload', {
    method: 'POST',
    body: 'x',
    headers: { 'Content-Type': 'multipart/form-data; boundary=x' },
  });
  assert.equal(uploadNoCookie.status, 401);
  assert.equal(uploadNoCookie.body.code, 'unauthorized');
  const logoutNoCookie = await logout(env.baseUrl, null);
  assert.equal(logoutNoCookie.status, 401);
  assert.equal(logoutNoCookie.body.code, 'unauthorized');
  const upgradeNoCookie = await rawUpgrade(env.wsUrl);
  assert.equal(upgradeNoCookie.upgraded, false, 'WS without cookie must not complete a handshake');
  assert.equal(upgradeNoCookie.status, 401);
  assert.equal(upgradeNoCookie.body.code, 'unauthorized');

  // Local-file downloads: authenticated stream of an arbitrary readable file,
  // unauthenticated rejection and directory rejection.
  const downloadDir = await mkdtemp(path.join(os.tmpdir(), 'agentlan-dsh-conformance-'));
  t.after(() => rm(downloadDir, { recursive: true, force: true }));
  const downloadFile = path.join(downloadDir, 'Conformance résumé.txt');
  const downloadText = 'DSH conformance download outside workspace\n';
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

  // Hello is the very first WebSocket message and matches /info.
  const ws = await connectHello(env.wsUrl, cookie);
  t.after(() => ws.close());
  const hello = ws.hello;
  assert.equal(hello.type, 'hello');
  assert.equal(hello.protocol, 1);
  assert.equal(hello.harness, 'dsh');
  assert.equal(hello.name, 'Conformance DSH');
  assert.equal(hello.version, '0.1.0');
  assert.equal(typeof hello.serverTime, 'number');
  assert.deepEqual(hello.capabilities, info.body.capabilities);
  assert.ok(Array.isArray(hello.models) && hello.models.length >= 2);
  for (const model of hello.models) {
    assert.equal(typeof model.id, 'string');
    assert.equal(typeof model.label, 'string');
    assert.ok(Array.isArray(model.thinking), 'each model carries its per-model thinking list');
    for (const level of model.thinking) {
      assert.equal(typeof level.id, 'string');
      assert.equal(typeof level.label, 'string');
    }
    assert.equal(model.supportsThinking, model.thinking.length > 0);
    if (model.defaultThinking !== undefined) {
      assert.ok(model.thinking.some((level) => level.id === model.defaultThinking));
    }
  }
  assert.ok(hello.models.some((model) => model.thinking.length === 0), 'a model with no levels is represented by []');
  assert.ok(Array.isArray(hello.thinking) && hello.thinking.length >= 2);
  assert.deepEqual(
    [...new Set(hello.models.flatMap((model) => model.thinking.map((level) => level.id)))].sort(),
    hello.thinking.map((level) => level.id).sort(),
    'top-level thinking stays the union of model levels',
  );
  assert.equal(typeof hello.defaultModel, 'string');
  assert.ok(hello.models.some((model) => model.id === hello.defaultModel));
  assert.equal(typeof hello.defaultThinking, 'string');
  assert.ok(hello.thinking.some((level) => level.id === hello.defaultThinking));
  // The authenticated hello carries the read-only host sandbox policy.
  assert.deepEqual(hello.sandbox, {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: env.fixture.home,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    presets: [
      { id: 'read-only', label: 'Read Only' },
      { id: 'workspace-write', label: 'Workspace Write' },
      { id: 'danger-full-access', label: 'Full access' },
    ],
    editable: false,
  });
  assert.equal(JSON.stringify(hello).includes(env.pin), false, 'hello must never contain the PIN');
  assert.equal(ws.messages[0].type, 'hello', 'hello must precede every other message');

  // Logout revokes the token and clears the cookie.
  const loggedOut = await logout(env.baseUrl, cookie);
  assert.equal(loggedOut.status, 200);
  assert.deepEqual(loggedOut.body, { ok: true });
  const cleared = loggedOut.cookies.find((entry) => entry.name === 'agentlan_session');
  assert.ok(cleared);
  assert.match(cleared.header, /Max-Age=0/);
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

  // PIN file: 0600 in a 0700 directory, six digits; PIN/token never logged.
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

// ------------------------------------------------------- sandbox policy ---

test('DSH: sandbox policy is reported read-only and follows permission switches and default changes', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const { client } = await openClient(env);

  const listed = await client.request('sessions.list', { filter: 'all' });
  const s1 = listed.sessions.find((session) => session.id === 's1');
  const s2 = listed.sessions.find((session) => session.id === 's2');
  assert.deepEqual(s1.sandbox, {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: env.fixture.projectA,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    editable: false,
  });
  // Each summary carries its own session workspace, read-only.
  assert.equal(s2.sandbox.workspaceRoot, env.fixture.projectB);
  assert.equal(s2.sandbox.editable, false);

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(opened.session.sandbox, s1.sandbox);

  // A live permission switch republishes the opened summary and reaches alert copies.
  const watcher = await openClient(env, { alerts: true });
  t.after(() => watcher.client.close());
  env.fixture.setSessionPermission('s1', { preset: 'danger-full-access', mode: 'danger-full-access', approval: 'never' });
  const updated = await waitForEvent(
    client,
    (message) => message.type === 'session' && message.action === 'updated' && message.sessionId === 's1',
  );
  assert.equal(updated.session.sandbox.mode, 'danger-full-access');
  assert.equal(updated.session.sandbox.approval, 'never');
  assert.equal(updated.session.sandbox.presetLabel, 'Full access');
  assert.equal(updated.session.sandbox.editable, false);

  await client.request('session.prompt', { sessionId: 's1', text: 'Alert sandbox summary' });
  const alertRun = await waitForEvent(
    watcher.client,
    (message) => message.type === 'run' && message.status === 'finished',
  );
  assert.equal(alertRun.session.sandbox.mode, 'danger-full-access');
  assert.equal(alertRun.session.sandbox.approval, 'never');

  // A host-default change broadcasts a catalog replacement and a fresh hello.
  env.fixture.setPermissionDefaults({ mode: 'read-only', approval: 'ask' });
  env.fixture.emitCatalogChanged();
  const catalog = await waitForEvent(client, (message) => message.type === 'catalog', 3000);
  assert.equal(catalog.capabilities.sandboxPolicy, true);
  assert.equal(catalog.sandbox.mode, 'read-only');
  assert.equal(catalog.sandbox.preset, 'read-only');
  assert.equal(catalog.sandbox.presetLabel, 'Read Only');
  assert.equal(catalog.sandbox.editable, false);
  const fresh = await openClient(env);
  t.after(() => fresh.client.close());
  assert.equal(fresh.client.hello.sandbox.preset, 'read-only');
});

// ------------------------------------------------------ agent updates ---

test('DSH: subagent and Agent Teams updates are collapsed agentUpdate rows in live and historical sessions', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const fixture = env.fixture;

  // Events recorded before any AgentLAN client opens the chat: a team card, a
  // member report and a subagent settlement in the durable log.
  const createArgs = {
    name: 'hist-team',
    description: 'Historical agent team',
    plan: {
      members: [{ name: 'dev', role: 'Developer' }],
      tasks: [{ id: 't1', subject: 'Work', assignee: 'dev' }],
    },
  };
  fixture.emit('s1', 'turn/start', { turn: 2 });
  fixture.emit('s1', 'tool/call', {
    turn: 2,
    step: 1,
    callId: 'call_hist_create',
    name: 'agent_teams_create',
    arguments: JSON.stringify(createArgs),
  });
  const histResult = fixture.emit('s1', 'tool/result', {
    turn: 2,
    step: 1,
    message: {
      id: 'tr_hist_create',
      role: 'tool',
      source: { kind: 'tool', callId: 'call_hist_create' },
      toolCallId: 'call_hist_create',
      content: [{ type: 'text', text: 'Team "hist-team" plan created. It is staged.' }],
    },
    meta: {
      team_id: 'hist-team',
      team_name: 'hist-team',
      captain_session_id: 's1',
      phase: 'staged',
      members: [{ id: '', name: 'dev', role: 'Developer', status: 'idle' }],
    },
  });
  fixture.emit('s1', 'subagent/catalog', {
    version: 0,
    childId: 'child-dev',
    childCreatedAt: fixture.baseTime + 2000,
    mode: 'continuable',
    label: 'agent-teams:hist-team:dev',
  });
  const histReport = fixture.emit('s1', 'user/message', {
    id: 'msg_hist_report',
    role: 'user',
    source: { kind: 'agent-teams' },
    content: [
      {
        type: 'text',
        text: 'AgentTeams message from member dev:\n\n[Source task t1, attempt_id att-1, status=completed]\nDone.',
      },
    ],
  });
  const histSettled = fixture.emit('s1', 'user/message', {
    id: 'msg_hist_settled',
    role: 'user',
    source: {
      kind: 'subagent-settled',
      form: 'notice',
      summary: 'Background subagent child-dev finished and will do no further work unless you send it more.',
      senderSessionId: 'child-dev',
    },
    content: [
      { type: 'text', text: 'Background subagent child-dev finished and will do no further work unless you send it more.' },
      { type: 'text', text: 'Its closing message:\nTask t1 complete.' },
    ],
  });
  fixture.emit('s1', 'turn/end', { turn: 2, reason: { kind: 'completed' } });

  const viewer = await openClient(env);
  t.after(() => viewer.client.close());
  const opened = await viewer.client.request('sessions.open', { sessionId: 's1' });
  const historyItems = opened.transcript.items;
  const teamCard = historyItems.find((item) => item.id === `update_${histResult.seq}`);
  assert.equal(teamCard.kind, 'notice');
  assert.equal(teamCard.role, 'system');
  assert.equal(teamCard.agentUpdate !== undefined, true);
  assert.equal(teamCard.agentUpdate.type, 'teamCreated');
  assert.equal(teamCard.agentUpdate.title, 'Agent team created');
  assert.equal(teamCard.agentUpdate.label, 'hist-team');
  assert.equal(teamCard.agentUpdate.summary, 'Historical agent team');
  assert.equal(teamCard.agentUpdate.status, 'pending');
  assert.equal(teamCard.agentUpdate.statusLabel, 'Staged');
  assert.deepEqual(teamCard.agentUpdate.members, [{ name: 'dev', role: 'Developer', status: 'idle' }]);
  assert.deepEqual(teamCard.agentUpdate.tasks, [{ id: 't1', subject: 'Work', assignee: 'dev' }]);
  assert.equal(teamCard.agentUpdate.groupId, 'team:hist-team');

  const report = historyItems.find((item) => item.id === `update_${histReport.seq}`);
  assert.equal(report.agentUpdate.type, 'memberMessage');
  assert.equal(report.agentUpdate.label, 'dev');
  assert.equal(report.agentUpdate.summary, 'Done.');
  assert.equal(report.agentUpdate.status, 'completed');
  assert.deepEqual(report.agentUpdate.task, { id: 't1', attemptId: 'att-1', status: 'completed' });
  assert.deepEqual(report.agentUpdate.actor, { name: 'dev', sessionId: 'child-dev' });
  assert.equal(report.agentUpdate.team.id, 'hist-team');
  assert.equal(report.agentUpdate.startedAt, fixture.baseTime + 2000);

  const settled = historyItems.find((item) => item.id === `update_${histSettled.seq}`);
  assert.equal(settled.agentUpdate.type, 'subagentSettled');
  assert.equal(settled.agentUpdate.title, 'Subtask status updated');
  assert.equal(settled.agentUpdate.label, 'dev');
  assert.equal(settled.agentUpdate.status, 'completed');
  assert.equal(
    settled.agentUpdate.summary,
    'Background subagent dev finished and will do no further work unless you send it more.',
  );
  assert.match(settled.text, /Its closing message:\nTask t1 complete\./);

  // The three rows keep their durable order after the seeded turn items.
  const ids = historyItems.map((item) => item.id);
  assert.ok(ids.indexOf(teamCard.id) < ids.indexOf(report.id));
  assert.ok(ids.indexOf(report.id) < ids.indexOf(settled.id));

  // Live updates: a member message while the chat is open is published as a
  // transcript snapshot carrying the new collapsed row.
  fixture.emit('s1', 'turn/start', { turn: 3 });
  const liveReport = fixture.emit('s1', 'user/message', {
    id: 'msg_live_report',
    role: 'user',
    source: { kind: 'agent-teams' },
    content: [
      {
        type: 'text',
        text: 'AgentTeams message from member dev:\n\n[Source task t1, attempt_id att-2, status=in_progress]\nStill working.',
      },
    ],
  });
  const liveEvent = await waitForEvent(
    viewer.client,
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === `update_${liveReport.seq}`),
  );
  const liveItem = liveEvent.items.find((item) => item.id === `update_${liveReport.seq}`);
  assert.equal(liveItem.agentUpdate.type, 'memberMessage');
  assert.equal(liveItem.agentUpdate.status, 'running');
  assert.equal(liveItem.agentUpdate.statusLabel, 'In progress');
  assert.equal(liveItem.agentUpdate.summary, 'Still working.');
  assert.equal(liveItem.agentUpdate.team.id, 'hist-team');
  assert.equal(liveItem.agentUpdate.actor.sessionId, 'child-dev');
  fixture.emit('s1', 'turn/end', { turn: 3, reason: { kind: 'completed' } });

  // A reconnect rebuilds the same rows from the durable log.
  const fresh = await openClient(env);
  t.after(() => fresh.client.close());
  const reopened = await fresh.client.request('sessions.open', { sessionId: 's1' });
  for (const itemId of [teamCard.id, report.id, settled.id, liveItem.id]) {
    const expected = itemId === liveItem.id ? liveItem : historyItems.find((item) => item.id === itemId);
    assert.deepEqual(reopened.transcript.items.find((item) => item.id === itemId), expected);
  }
  // Work-details items are still tool items; updates keep their own kind.
  assert.equal(reopened.transcript.items.some((item) => item.agentUpdate !== undefined), true);
  assert.equal(reopened.transcript.items.find((item) => item.id === 'tool_call_hist_create').kind, 'tool');
});

// -------------------------------------------------- guard + rate limiting ---

test('DSH: peer guard rejects non-LAN peers and HTTP/login rate limits use 429 + Retry-After', async (t) => {
  // 1. A host with loopback peers disabled rejects every HTTP/WS request with
  //    the peer-guard error before auth runs (the guard also rejects public
  //    and CGNAT peers; address classification is checked in the shared
  //    contract and reproduced by the fake peer address path).
  const blocked = await startDsh({ config: { allowLoopback: false } });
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

  // 2. General HTTP rate limit: per-IP sliding window, 429 + Retry-After.
  const limited = await startDsh({ config: { httpRateLimit: { limit: 2, windowMs: 60_000 } } });
  t.after(() => limited.stop());
  assert.equal((await getInfo(limited.baseUrl)).status, 200);
  assert.equal((await getInfo(limited.baseUrl)).status, 200);
  const throttled = await getInfo(limited.baseUrl);
  assert.equal(throttled.status, 429);
  assert.equal(throttled.body.type, 'error');
  assert.equal(throttled.body.code, 'unauthorized');
  assert.match(throttled.body.message, /Too many requests/);
  assert.equal(typeof throttled.body.data.retryAfterMs, 'number');
  assert.ok(throttled.body.data.retryAfterMs > 0 && throttled.body.data.retryAfterMs <= 60_000);
  const retryAfter = throttled.headers.get('retry-after');
  assert.ok(retryAfter && /^\d+$/.test(retryAfter));
  assert.ok(Number(retryAfter) >= 1);

  // 3. Login lockout (DSH defaults: 5 failures, 30 s): the 5th failure locks
  //    the IP; the correct PIN is then refused with 429 until the lockout ends.
  const locked = await startDsh();
  t.after(() => locked.stop());
  const wrong = wrongPin(locked.pin);
  for (let attempt = 1; attempt <= 4; attempt += 1) {
    const response = await login(locked.baseUrl, wrong);
    assert.equal(response.status, 401, `attempt ${attempt}`);
    assert.equal(response.body.code, 'unauthorized');
    assert.equal(response.body.data.remainingAttempts, 5 - attempt);
  }
  const fifth = await login(locked.baseUrl, wrong);
  assert.equal(fifth.status, 429);
  assert.equal(fifth.body.type, 'error');
  assert.equal(fifth.body.code, 'unauthorized');
  assert.equal(fifth.body.data.remainingAttempts, 0);
  assert.equal(typeof fifth.body.data.retryAfterMs, 'number');
  assert.ok(fifth.body.data.retryAfterMs > 0);
  const lockRetryAfter = fifth.headers.get('retry-after');
  assert.ok(lockRetryAfter && Number(lockRetryAfter) >= 1);
  const whileLocked = await login(locked.baseUrl, locked.pin);
  assert.equal(whileLocked.status, 429);
  assert.equal(whileLocked.body.code, 'unauthorized');
  assert.equal(whileLocked.cookie, null);
});

// ------------------------------------------------------------------ mDNS ---

test('DSH: mDNS advertises _agentlan._tcp with version/harness/name and answers queries with TTL-0 goodbye', async (t) => {
  const fake = installFakeDgram();
  let env = null;
  t.after(async () => {
    fake.restore();
    if (env) await env.stop();
  });
  env = await startDsh({ config: { mdns: { addresses: ['192.168.0.15'], hostLabel: 'conformance-dsh' } } });
  assert.equal(fake.sockets.length, 1, 'host must create one mDNS socket');
  const socket = fake.sockets[0];
  assert.equal(socket.boundPort, 5353);
  assert.deepEqual(socket.memberships, ['224.0.0.251']);
  assert.equal(socket.ttl, 255);
  assert.ok(socket.sent.length >= 1, 'host must announce on startup');

  const announcement = socket.sent[0];
  assert.equal(announcement.address, '224.0.0.251');
  assert.equal(announcement.port, 5353);
  const records = parseDnsRecords(announcement.buffer, { decodeDnsName });
  assert.equal(records.header.isResponse, true);
  const ptr = records.answers.find((record) => record.type === 12);
  assert.ok(ptr, 'PTR record');
  assert.equal(ptr.name, '_agentlan._tcp.local');
  assert.equal(ptr.data, 'Conformance DSH._agentlan._tcp.local');
  assert.equal(ptr.ttl, 120);
  const srv = records.answers.find((record) => record.type === 33);
  assert.ok(srv, 'SRV record');
  assert.equal(srv.name, 'Conformance DSH._agentlan._tcp.local');
  assert.equal(srv.data.target, 'conformance-dsh.local');
  assert.equal(srv.data.port, env.host.port);
  assert.equal(srv.ttl, 120);
  const txt = records.answers.find((record) => record.type === 16);
  assert.ok(txt, 'TXT record');
  assert.equal(txt.name, 'Conformance DSH._agentlan._tcp.local');
  assert.ok(txt.data.includes('version=1'));
  assert.ok(txt.data.includes('harness=dsh'));
  assert.ok(txt.data.includes('name=Conformance DSH'));
  const aRecords = records.answers.filter((record) => record.type === 1);
  assert.ok(aRecords.some((record) => record.data === '192.168.0.15'), 'A record with the configured address');

  // PTR query from a legacy (non-5353) source port is answered unicast to the querier.
  const ptrQuery = encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 });
  const beforeQuery = socket.sent.length;
  socket.emit('message', ptrQuery, { port: 40000, address: '192.168.0.15' });
  assert.ok(socket.sent.length > beforeQuery, 'PTR query must be answered');
  const ptrReply = socket.sent[socket.sent.length - 1];
  assert.equal(ptrReply.port, 40000);
  assert.equal(ptrReply.address, '192.168.0.15');
  const parsedReply = parseDnsRecords(ptrReply.buffer, { decodeDnsName });
  assert.ok(parsedReply.answers.some((record) => record.type === 12 && record.data === 'Conformance DSH._agentlan._tcp.local'));
  // PTR answers carry SRV/TXT/A in the additional section (mDNS).
  assert.ok(parsedReply.additionals.some((record) => record.type === 33 && record.data.port === env.host.port));
  assert.ok(parsedReply.additionals.some((record) => record.type === 16 && record.data.includes('harness=dsh')));
  assert.ok(parsedReply.additionals.some((record) => record.type === 1 && record.data === '192.168.0.15'));

  // SRV query for the instance name is answered with the SRV record (+ A additional).
  const srvQuery = encodeDnsQuery({ name: 'Conformance DSH._agentlan._tcp.local', type: 33 });
  const beforeSrv = socket.sent.length;
  socket.emit('message', srvQuery, { port: 5353, address: '192.168.0.15' });
  assert.ok(socket.sent.length > beforeSrv);
  const srvReply = parseDnsRecords(socket.sent[socket.sent.length - 1].buffer, { decodeDnsName });
  assert.equal(srvReply.answers.length, 1);
  assert.equal(srvReply.answers[0].type, 33);
  assert.equal(srvReply.answers[0].data.port, env.host.port);
  assert.ok(srvReply.additionals.some((record) => record.type === 1));

  // TXT query for the instance name returns the three required TXT keys.
  const txtQuery = encodeDnsQuery({ name: 'Conformance DSH._agentlan._tcp.local', type: 16 });
  const beforeTxt = socket.sent.length;
  socket.emit('message', txtQuery, { port: 5353, address: '192.168.0.15' });
  assert.ok(socket.sent.length > beforeTxt);
  const txtReply = parseDnsRecords(socket.sent[socket.sent.length - 1].buffer, { decodeDnsName });
  assert.equal(txtReply.answers.length, 1);
  assert.equal(txtReply.answers[0].type, 16);
  assert.ok(txtReply.answers[0].data.includes('version=1'));
  assert.ok(txtReply.answers[0].data.includes('name=Conformance DSH'));

  // Unrelated and malformed messages are ignored.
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

test('DSH: uploads are authenticated multipart with kind/size/count limits and feed session.prompt', async (t) => {
  const env = await startDsh({ config: { upload: { maxFileBytes: 16, maxFiles: 2 } } });
  t.after(() => env.stop());
  const { client, cookie } = await openClient(env);
  t.after(() => client.close());
  await openSession(client, 's1');

  // No session cookie.
  const noCookie = await uploadFiles(env.baseUrl, null, {
    sessionId: 's1',
    files: [{ name: 'a.txt', mime: 'text/plain', data: 'hello' }],
  });
  assert.equal(noCookie.status, 401);
  assert.equal(noCookie.body.code, 'unauthorized');

  // Malformed multipart, missing sessionId, no files and unknown session.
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
  assert.equal(noSession.body.code, 'bad-request');
  assert.match(noSession.body.message, /sessionId/);
  const noFiles = await uploadFiles(env.baseUrl, cookie, { sessionId: 's1', files: [] });
  assert.equal(noFiles.status, 400);
  assert.equal(noFiles.body.code, 'bad-request');
  const unknownSession = await uploadFiles(env.baseUrl, cookie, {
    sessionId: 'does-not-exist',
    files: [{ name: 'a.txt', mime: 'text/plain', data: 'hello' }],
  });
  assert.equal(unknownSession.status, 404);
  assert.equal(unknownSession.body.code, 'not-found');

  // Valid image and file uploads.
  const imageBytes = Buffer.from('PNGDATA');
  const image = await uploadFiles(env.baseUrl, cookie, {
    sessionId: 's1',
    files: [{ name: 'dot.png', mime: 'image/png', data: imageBytes }],
  });
  assert.equal(image.status, 200);
  assert.equal(image.body.attachments.length, 1);
  const imageAttachment = image.body.attachments[0];
  assert.equal(imageAttachment.kind, 'image');
  assert.equal(imageAttachment.name, 'dot.png');
  assert.equal(imageAttachment.mime, 'image/png');
  assert.equal(imageAttachment.size, imageBytes.length);
  assert.equal(typeof imageAttachment.id, 'string');
  assert.equal(imageAttachment.sha256.length, 64);
  assert.deepEqual(env.fixture.calls.saveUpload.at(-1), {
    sessionId: 's1',
    kind: 'image',
    filename: 'dot.png',
    mime: 'image/png',
    size: imageBytes.length,
  });

  const file = await uploadFiles(env.baseUrl, cookie, {
    sessionId: 's1',
    files: [{ name: 'note.txt', mime: 'text/plain', data: 'notes' }],
  });
  assert.equal(file.status, 200);
  const fileAttachment = file.body.attachments[0];
  assert.equal(fileAttachment.kind, 'file');
  assert.equal(fileAttachment.name, 'note.txt');
  assert.notEqual(fileAttachment.id, imageAttachment.id);

  // Count and size limits.
  const tooMany = await uploadFiles(env.baseUrl, cookie, {
    sessionId: 's1',
    files: [
      { name: 'a.txt', mime: 'text/plain', data: 'a' },
      { name: 'b.txt', mime: 'text/plain', data: 'b' },
      { name: 'c.txt', mime: 'text/plain', data: 'c' },
    ],
  });
  assert.equal(tooMany.status, 413);
  assert.equal(tooMany.body.code, 'upload-failed');
  assert.match(tooMany.body.message, /Too many files/);
  const tooLarge = await uploadFiles(env.baseUrl, cookie, {
    sessionId: 's1',
    files: [{ name: 'big.txt', mime: 'text/plain', data: Buffer.alloc(17, 'x') }],
  });
  assert.equal(tooLarge.status, 413);
  assert.equal(tooLarge.body.code, 'upload-failed');
  assert.match(tooLarge.body.message, /too large/i);

  // Upload ids feed session.prompt; the adapter resolves each to a DSH prompt part.
  const prompted = await client.request('session.prompt', {
    sessionId: 's1',
    text: 'see attached',
    attachments: [{ uploadId: imageAttachment.id }, { uploadId: fileAttachment.id }],
  });
  assert.equal(typeof prompted.runId, 'string');
  const buildCall = env.fixture.calls.buildPromptContent.at(-1);
  assert.equal(buildCall.sessionId, 's1');
  assert.equal(buildCall.text, 'see attached');
  assert.equal(buildCall.refs.length, 2);
  assert.equal(buildCall.refs[0].type, 'image');
  assert.equal(buildCall.refs[0].data, imageBytes.toString('base64'));
  assert.equal(buildCall.refs[1].type, 'file');
  assert.match(buildCall.refs[1].receiptId, /^rcpt_/);
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'finished');

  const unknownUpload = await client.sendCommand('session.prompt', {
    sessionId: 's1',
    text: 'nope',
    attachments: [{ uploadId: 'up_missing' }],
  });
  assertErrorReply(unknownUpload, 'bad-request', /Unknown attachment/);

  // Kind gating follows capabilities.images/files.
  const gated = await startDsh({ config: { capabilities: { images: false, files: false } } });
  t.after(() => gated.stop());
  const gatedClient = await openClient(gated);
  t.after(() => gatedClient.client.close());
  const gatedImage = await uploadFiles(gated.baseUrl, gatedClient.cookie, {
    sessionId: 's1',
    files: [{ name: 'dot.png', mime: 'image/png', data: 'x' }],
  });
  assert.equal(gatedImage.status, 403);
  assert.equal(gatedImage.body.code, 'not-supported');
  assert.equal(gatedImage.body.message, 'Not supported yet: image attachments.');
  const gatedFile = await uploadFiles(gated.baseUrl, gatedClient.cookie, {
    sessionId: 's1',
    files: [{ name: 'note.txt', mime: 'text/plain', data: 'x' }],
  });
  assert.equal(gatedFile.status, 403);
  assert.equal(gatedFile.body.code, 'not-supported');
  assert.equal(gatedFile.body.message, 'Not supported yet: file attachments.');
});

// ------------------------------------------------------------- workspaces ---

test('DSH: workspace list/browse and sessions.create stay inside allowed roots', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());

  const listed = await client.request('workspace.list', {});
  const ids = listed.workspaces.map((workspace) => workspace.id);
  assert.ok(ids.includes(env.fixture.projectA));
  assert.ok(ids.includes(env.fixture.projectB));
  for (const workspace of listed.workspaces) {
    assert.equal(workspace.id, workspace.path);
    assert.equal(workspace.known, true);
    assert.equal(workspace.exists, true);
  }
  const a = listed.workspaces.find((workspace) => workspace.id === env.fixture.projectA);
  assert.equal(a.name, 'proj-a');

  // Default browse starts at the first allowed root; hidden dot-folders and
  // non-directories are omitted, entries are sorted, parent is null at the root.
  const rootBrowse = await client.request('workspace.browse', {});
  assert.equal(rootBrowse.path, env.fixture.home);
  assert.equal(rootBrowse.parent, null);
  assert.deepEqual(rootBrowse.entries.map((entry) => entry.name), ['proj-a', 'proj-b']);
  for (const entry of rootBrowse.entries) {
    assert.equal(entry.isDirectory, true);
    assert.equal(entry.path, path.join(env.fixture.home, entry.name));
  }

  await mkdir(path.join(env.fixture.projectA, 'docs'), { recursive: true });
  const nested = await client.request('workspace.browse', { path: env.fixture.projectA });
  assert.equal(nested.path, env.fixture.projectA);
  assert.equal(nested.parent, env.fixture.home);
  assert.deepEqual(nested.entries.map((entry) => entry.name), ['docs', 'nested']);

  // "~" is expanded to the host home.
  const tilde = await client.request('workspace.browse', { path: '~/proj-b' });
  assert.equal(tilde.path, env.fixture.projectB);

  // Entries outside the allowed roots returned by the harness picker are filtered.
  const originalBrowse = env.fixture.services.browseDirectories;
  env.fixture.services.browseDirectories = async (requested) => {
    const listing = await originalBrowse(requested);
    listing.entries.push({ name: 'outside-entry', path: env.fixture.outside, hidden: false });
    return listing;
  };
  try {
    const filtered = await client.request('workspace.browse', { path: env.fixture.home });
    assert.equal(filtered.entries.some((entry) => entry.name === 'outside-entry'), false);
  } finally {
    env.fixture.services.browseDirectories = originalBrowse;
  }

  // Path boundary errors.
  const outside = await client.sendCommand('workspace.browse', { path: env.fixture.outside });
  assertErrorReply(outside, 'workspace-invalid', /outside the allowed workspace roots/);
  const missing = await client.sendCommand('workspace.browse', { path: path.join(env.fixture.home, 'missing-dir') });
  assertErrorReply(missing, 'not-found');
  await writeFile(path.join(env.fixture.projectA, 'file.txt'), 'x', 'utf8');
  const filePath = await client.sendCommand('workspace.browse', { path: path.join(env.fixture.projectA, 'file.txt') });
  assertErrorReply(filePath, 'workspace-invalid', /not a folder/);

  // sessions.create requires an allowed, existing folder; then the chat opens empty.
  const before = [...env.fixture.sessions.keys()].length;
  const created = await client.request('sessions.create', { workspaceId: env.fixture.projectA, title: 'New conformance chat' });
  assert.equal(env.fixture.sessions.size, before + 1);
  assert.equal(created.session.title, 'New conformance chat');
  assert.equal(created.session.workspaceId, env.fixture.projectA);
  assert.equal(created.session.workspaceName, 'proj-a');
  const opened = await openSession(client, created.session.id);
  assert.deepEqual(opened.transcript.items, []);
  assert.deepEqual(opened.pendingInteractions, []);
  assert.equal(opened.activeRun, null);

  const badCreate = await client.sendCommand('sessions.create', { workspaceId: env.fixture.outside });
  assertErrorReply(badCreate, 'workspace-invalid', /outside the allowed workspace roots/);
  const missingCreate = await client.sendCommand('sessions.create', { workspaceId: path.join(env.fixture.home, 'nope') });
  assertErrorReply(missingCreate, 'not-found');
  // Symlink escape: a symlink that stays lexically inside the allowed roots
  // but resolves outside them must not be browsable. The DSH picker reports
  // the resolved target folder; the adapter must reject that listing path.
  const escape = path.join(env.fixture.home, 'escape-link');
  const escapeBrowse = await client.sendCommand('workspace.browse', { path: escape });
  assertErrorReply(escapeBrowse, 'workspace-invalid', /outside the allowed workspace roots/);
});

// ------------------------------------------------------- search and list ---

test('DSH: sessions.search covers titles and message content; sessions.list filters and orders', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());

  const content = await client.request('sessions.search', { query: 'banana' });
  assert.equal(content.results.length, 1);
  assert.equal(content.results[0].session.id, 's2');
  assert.equal(content.results[0].session.title, 'Fix login bug');
  assert.equal(content.results[0].match, 'content');
  assert.match(content.results[0].snippet, /banana/);
  assert.equal(env.fixture.calls.searchSessions.at(-1), 'banana');

  const title = await client.request('sessions.search', { query: 'Release' });
  assert.equal(title.results.length, 1);
  assert.equal(title.results[0].session.id, 's1');
  assert.equal(title.results[0].match, 'title');
  assert.equal(title.results[0].snippet, 'Release checklist');

  const none = await client.request('sessions.search', { query: 'zebra' });
  assert.deepEqual(none.results, []);
  const empty = await client.sendCommand('sessions.search', { query: '   ' });
  assertErrorReply(empty, 'bad-request');
  const tooLong = await client.sendCommand('sessions.search', { query: 'a'.repeat(513) });
  assertErrorReply(tooLong, 'bad-request');
  const one = await client.request('sessions.search', { query: 'chat', limit: 1 });
  assert.ok(one.results.length <= 1);

  const active = await client.request('sessions.list', {});
  assert.deepEqual(active.sessions.map((session) => session.id), ['s2', 's1'], 'active excludes archived and sorts by updatedAt desc');
  for (const session of active.sessions) {
    assert.equal(session.title.length > 0, true);
    assert.equal(typeof session.createdAt, 'number');
    assert.equal(typeof session.updatedAt, 'number');
    assert.equal(typeof session.pinned, 'boolean');
    assert.equal(typeof session.archived, 'boolean');
    assert.equal(typeof session.running, 'boolean');
    assert.equal(typeof session.pendingInteractions, 'number');
  }
  const archived = await client.request('sessions.list', { filter: 'archived' });
  assert.deepEqual(archived.sessions.map((session) => session.id), ['s3']);
  const all = await client.request('sessions.list', { filter: 'all' });
  assert.deepEqual(all.sessions.map((session) => session.id).sort(), ['s1', 's2', 's3']);

  const pinned = await client.request('sessions.pin', { sessionId: 's2', pinned: true });
  assert.equal(pinned.session.pinned, true);
  const pinnedList = await client.request('sessions.list', { filter: 'pinned' });
  assert.deepEqual(pinnedList.sessions.map((session) => session.id), ['s2']);
  const badFilter = await client.sendCommand('sessions.list', { filter: 'recent' });
  assertErrorReply(badFilter, 'bad-request');
  const badCursor = await client.sendCommand('sessions.list', { cursor: 'abc' });
  assertErrorReply(badCursor, 'bad-request');

  // Rename and archive are supported on DSH; archive clears a pin.
  const renamed = await client.request('sessions.rename', { sessionId: 's1', title: 'Renamed release chat' });
  assert.equal(renamed.session.title, 'Renamed release chat');
  assert.equal(env.fixture.calls.renameSession.at(-1).title, 'Renamed release chat');
  const archivedPinned = await client.request('sessions.archive', { sessionId: 's2', archived: true });
  assert.equal(archivedPinned.session.archived, true);
  assert.equal(archivedPinned.session.pinned, false);
  assert.deepEqual((await client.request('sessions.list', { filter: 'pinned' })).sessions, []);
  assert.deepEqual((await client.request('sessions.list', { filter: 'archived' })).sessions.map((session) => session.id).sort(), ['s2', 's3']);

  // Model and thinking selection use per-model hello levels (protocol 1, additive).
  const defaultModelInfo = client.hello.models.find((entry) => entry.id === client.hello.defaultModel);
  const otherModelInfo = client.hello.models.find((entry) => entry.id !== client.hello.defaultModel) ?? client.hello.models[0];
  const otherModel = otherModelInfo.id;
  assert.ok(defaultModelInfo.thinking.length > 0);
  const setModel = await client.request('session.setModel', { sessionId: 's1', model: otherModel });
  assert.equal(setModel.session.model, otherModel);
  // The current level is kept when the new model supports it.
  assert.equal(setModel.session.thinking, 'low');
  assert.equal(env.fixture.calls.selectModel.at(-1).sessionId, 's1');
  assert.equal(env.fixture.calls.selectModel.at(-1).reasoningEffort, 'low');
  const thinkingId = otherModelInfo.thinking.find((entry) => entry.id !== 'low')?.id ?? otherModelInfo.thinking[0].id;
  const setThinking = await client.request('session.setThinking', { sessionId: 's1', thinking: thinkingId });
  assert.equal(setThinking.session.thinking, thinkingId);
  // A union level that this model does not support is rejected.
  const foreignLevel = client.hello.thinking.find(
    (level) => !otherModelInfo.thinking.some((entry) => entry.id === level.id),
  );
  if (foreignLevel) {
    assertErrorReply(
      await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: foreignLevel.id }),
      'bad-request',
    );
  }

  // A model with no levels never gets thinking; switching to it clears the pair.
  const noLevelModel = client.hello.models.find((model) => model.thinking.length === 0);
  assert.ok(noLevelModel);
  const noLevels = await client.request('session.setModel', { sessionId: 's1', model: noLevelModel.id });
  assert.equal(noLevels.session.model, noLevelModel.id);
  assert.equal(noLevels.session.thinking, undefined);
  assertErrorReply(await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: thinkingId }), 'bad-request');

  // From no level, the default model falls back to its default/first level.
  const back = await client.request('session.setModel', { sessionId: 's1', model: defaultModelInfo.id });
  assert.equal(back.session.model, defaultModelInfo.id);
  assert.equal(
    back.session.thinking,
    defaultModelInfo.defaultThinking ?? defaultModelInfo.thinking[0].id,
  );
  assertErrorReply(await client.sendCommand('session.setModel', { sessionId: 's1', model: 'nope' }), 'bad-request');
  assertErrorReply(await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: 'ultra' }), 'bad-request');
});

test('DSH: catalog changes broadcast catalog events and model selection refreshes open chats', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const a = await openClient(env);
  const b = await openClient(env);
  t.after(async () => {
    await a.client.close();
    await b.client.close();
  });
  await a.client.request('sessions.open', { sessionId: 's1' });
  await b.client.request('sessions.open', { sessionId: 's1' });

  const flashId = 'deepseek-official/deepseek-flash';
  const flash = a.client.hello.models.find((model) => model.id === flashId);
  assert.ok(flash, 'default DeepSeek Flash is advertised');
  assert.deepEqual(flash.thinking.map((level) => [level.id, level.label]), [
    ['off', 'Off'],
    ['low', 'Low'],
    ['high', 'High'],
    ['max', 'Max'],
  ]);
  assert.equal(flash.defaultThinking, 'low');

  // Select the flash level first; the other open client sees the session update.
  const atMax = await a.client.request('session.setThinking', { sessionId: 's1', thinking: 'max' });
  assert.equal(atMax.session.thinking, 'max');
  const maxUpdate = await waitForEvent(
    b.client,
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.thinking === 'max',
  );
  assert.equal(maxUpdate.session.model, flashId);

  // Runtime catalog change: flash loses off/max and gains an unseen level;
  // a wholly new provider/model with a novel list appears.
  const next = env.fixture.getModelCatalog();
  const nextFlash = next.groups.find((group) => group.id === 'deepseek-official').models.find((model) => model.id === 'deepseek-flash');
  nextFlash.reasoning.efforts = [
    { id: 'low', name: 'Low' },
    { id: 'high', name: 'High' },
    { id: 'ultra', name: 'Ultra' },
  ];
  nextFlash.reasoning.defaultEffort = 'high';
  next.groups.push({
    id: 'acme-cloud',
    name: 'Acme Cloud',
    models: [
      {
        id: 'unseen-1',
        name: 'Unseen One',
        reasoning: {
          efforts: [
            { id: 'turbo', name: 'Turbo' },
            { id: 'zen', name: 'Zen' },
            { id: 'quantum', name: 'Quantum' },
          ],
          defaultEffort: 'zen',
        },
      },
    ],
  });
  env.fixture.setModelCatalog(next);
  env.fixture.emitCatalogChanged();

  for (const { client } of [a, b]) {
    const catalogEvent = await waitForEvent(client, (message) => message.type === 'catalog');
    assert.equal('sessionId' in catalogEvent, false);
    const updatedFlash = catalogEvent.models.find((model) => model.id === flashId);
    assert.deepEqual(updatedFlash.thinking.map((level) => [level.id, level.label]), [
      ['low', 'Low'],
      ['high', 'High'],
      ['ultra', 'Ultra'],
    ]);
    assert.equal(updatedFlash.defaultThinking, 'high');
    const unseen = catalogEvent.models.find((model) => model.id === 'acme-cloud/unseen-1');
    assert.deepEqual(unseen.thinking.map((level) => [level.id, level.label]), [
      ['turbo', 'Turbo'],
      ['zen', 'Zen'],
      ['quantum', 'Quantum'],
    ]);
    assert.equal(unseen.defaultThinking, 'zen');
    assert.equal(catalogEvent.capabilities.modelPicker, true);
    assert.equal(catalogEvent.capabilities.thinkingPicker, true);
  }

  // The stored max level is no longer valid for flash: summaries re-resolve
  // to the refreshed model default, announced after the catalog event.
  const fallbackUpdate = await waitForEvent(
    b.client,
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.thinking === 'high',
  );
  assert.equal(fallbackUpdate.session.model, flashId);

  // Selecting the unseen model from one client notifies the other open chat.
  const unseenId = 'acme-cloud/unseen-1';
  const switched = await a.client.request('session.setModel', { sessionId: 's1', model: unseenId });
  assert.equal(switched.session.model, unseenId);
  assert.equal(switched.session.thinking, 'zen');
  const unseenUpdate = await waitForEvent(
    b.client,
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.model === unseenId,
  );
  assert.equal(unseenUpdate.session.thinking, 'zen');

  // A fresh connection sees the refreshed catalog in hello, and /info carries
  // the refreshed capability flags.
  const auth = await login(env.baseUrl, env.pin);
  const fresh = await connectHello(env.wsUrl, auth.cookie);
  assert.deepEqual(
    fresh.hello.models.find((model) => model.id === unseenId).thinking.map((level) => [level.id, level.label]),
    [
      ['turbo', 'Turbo'],
      ['zen', 'Zen'],
      ['quantum', 'Quantum'],
    ],
  );
  assert.equal(fresh.hello.capabilities.modelPicker, true);
  assert.equal(fresh.hello.capabilities.thinkingPicker, true);
  await fresh.close();
});

// ------------------------------------- open / live events / alert routing ---

test('DSH: sessions.open + live events are normalized, ordered and routed only to opened and alert connections', async (t) => {
  const env = await startDsh();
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

  const opened = await openSession(a.client, 's1');
  assert.equal(opened.session.id, 's1');
  assert.equal(opened.session.title, 'Release checklist');
  assert.deepEqual(opened.transcript.items.map((item) => [item.role, item.kind, item.text]), [
    ['user', 'message', 'Please check the release checklist'],
    ['assistant', 'message', 'The release checklist looks good.'],
  ]);
  assert.deepEqual(opened.pendingInteractions, []);
  assert.equal(opened.activeRun, null);
  const seededEvents = env.fixture.sessions.get('s1').events;
  const seededStart = seededEvents.find((event) => event.type === 'turn/start');
  const seededEnd = seededEvents.find((event) => event.type === 'turn/end');
  assert.deepEqual(opened.transcript.items[0].turn, {
    startedAt: seededStart.time,
    endedAt: seededEnd.time,
    status: 'finished',
  });

  const prompted = await a.client.request('session.prompt', { sessionId: 's1', text: 'Hello live' });
  assert.equal(prompted.sessionId, 's1');
  assert.match(prompted.runId, /^run_/);
  assert.equal(typeof prompted.userItemId, 'string');

  const runStarted = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'started');
  assert.equal(runStarted.runId, prompted.runId);
  assert.equal(runStarted.sessionId, 's1');
  assert.equal(typeof runStarted.startedAt, 'number');

  // User item appears in a transcript snapshot with the predicted item id.
  const transcriptEvent = await waitForEvent(
    a.client,
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId),
  );
  const userItem = transcriptEvent.items.find((item) => item.id === prompted.userItemId);
  assert.equal(userItem.role, 'user');
  assert.equal(userItem.kind, 'message');
  assert.equal(userItem.text, 'Hello live');
  assert.equal(userItem.status, 'complete');
  const liveTurnStart = env.fixture.sessions.get('s1').events.filter((event) => event.type === 'turn/start').at(-1);
  assert.deepEqual(userItem.turn, { startedAt: liveTurnStart.time, status: 'running' });
  assert.equal('endedAt' in userItem.turn, false);

  // Streaming assistant text: deltas grow monotonically to the committed text.
  const streamed = [];
  await waitForEvent(a.client, (message) => message.type === 'assistant' && message.done === true && message.item.text === 'Echo: Hello live');
  for (const message of a.client.allMessages()) {
    if (message.type === 'assistant' && message.sessionId === 's1' && message.item?.text?.startsWith('Echo:')) streamed.push(message);
  }
  assert.ok(streamed.length >= 2, 'expected streaming and committed assistant events');
  let accumulated = '';
  for (const message of streamed) {
    assert.equal(typeof message.itemId, 'string');
    assert.equal(message.sessionId, 's1');
    assert.equal(typeof message.done, 'boolean');
    accumulated += message.delta;
    assert.equal(accumulated, message.item.text, 'delta must grow the item text monotonically');
    assert.match(message.runId ?? '', /^run_/);
  }
  assert.equal(accumulated, 'Echo: Hello live');
  const committed = streamed.find((message) => message.done === true);
  assert.equal(committed.item.status, 'complete');

  const thinking = await waitForEvent(a.client, (message) => message.type === 'thinking' && message.done === true);
  assert.equal(thinking.item.role, 'assistant');
  assert.equal(thinking.item.kind, 'thinking');
  assert.equal(thinking.item.text, 'Considering the request.');
  assert.equal(thinking.item.status, 'complete');
  assert.equal(thinking.delta, 'Considering the request.');

  const toolRunning = await waitForEvent(a.client, (message) => message.type === 'tool' && message.done === false);
  assert.equal(toolRunning.item.kind, 'tool');
  assert.equal(toolRunning.item.tool.name, 'bash');
  assert.deepEqual(toolRunning.item.tool.input, { command: 'ls' });
  assert.equal(toolRunning.item.tool.status, 'running');
  assert.equal(toolRunning.done, false);
  const toolDone = await waitForEvent(a.client, (message) => message.type === 'tool' && message.done === true);
  assert.equal(toolDone.item.tool.status, 'completed');
  assert.equal(toolDone.item.text, 'file.txt');
  assert.equal(toolDone.delta, 'file.txt');
  assert.equal(toolDone.item.status, 'complete');

  const finished = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'finished');
  assert.equal(finished.runId, prompted.runId);
  assert.equal(typeof finished.endedAt, 'number');
  const liveTurnEnd = env.fixture.sessions.get('s1').events.filter((event) => event.type === 'turn/end').at(-1);
  assert.equal(finished.endedAt, liveTurnEnd.time);

  // Delivery ticks (cloud approximation): Sent when the DSH engine request
  // starts, Read before the first thinking/assistant/tool output. One each per
  // run, targeted at the prompt's user item.
  const deliveries = a.client
    .allMessages()
    .filter((message) => message.type === 'delivery' && message.runId === prompted.runId);
  assert.deepEqual(deliveries.map((event) => event.phase), ['sent', 'read']);
  for (const delivery of deliveries) {
    assert.equal(delivery.sessionId, 's1');
    assert.equal(delivery.itemId, prompted.userItemId);
    assert.equal(typeof delivery.at, 'number');
  }
  const deliveryMessages = a.client.allMessages();
  const sentIndex = deliveryMessages.findIndex(
    (message) => message.type === 'delivery' && message.phase === 'sent' && message.runId === prompted.runId,
  );
  const readIndex = deliveryMessages.findIndex(
    (message) => message.type === 'delivery' && message.phase === 'read' && message.runId === prompted.runId,
  );
  const firstOutputIndex = deliveryMessages.findIndex(
    (message) => ['thinking', 'assistant', 'tool'].includes(message.type) && message.runId === prompted.runId,
  );
  const userItemIndex = deliveryMessages.findIndex(
    (message) => message.type === 'transcript' && message.items?.some((item) => item.id === prompted.userItemId),
  );
  assert.ok(userItemIndex !== -1 && userItemIndex < sentIndex, 'the user item precedes the first tick');
  assert.ok(sentIndex < readIndex && readIndex < firstOutputIndex, 'Sent -> Read -> first output event');
  if (deliveries.length === 2) {
    assert.ok(deliveries[1].at >= deliveries[0].at);
  }
  const reopenedAfterRun = await a.client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(
    reopenedAfterRun.transcript.items.find((item) => item.id === prompted.userItemId).delivery,
    { sentAt: deliveries[0].at, readAt: deliveries[1].at },
  );
  assert.deepEqual(reopenedAfterRun.transcript.items.find((item) => item.id === prompted.userItemId).turn, {
    startedAt: liveTurnStart.time,
    endedAt: finished.endedAt,
    status: 'finished',
  });

  // Ordering: run started precedes every item event; terminal run follows the
  // final done item event; every published event carries the sessionId.
  const messages = a.client.allMessages();
  const indexOf = (predicate) => messages.findIndex(predicate);
  const startedIndex = indexOf((message) => message.type === 'run' && message.status === 'started' && message.runId === prompted.runId);
  const finishedIndex = indexOf((message) => message.type === 'run' && message.status === 'finished' && message.runId === prompted.runId);
  const lastDoneItem = Math.max(
    ...messages.map((message, index) => (['assistant', 'thinking', 'tool'].includes(message.type) && message.done === true ? index : -1)),
  );
  assert.ok(startedIndex !== -1 && finishedIndex !== -1);
  assert.ok(startedIndex < finishedIndex);
  assert.ok(lastDoneItem < finishedIndex, 'terminal run must follow the last done item event');
  for (const message of messages) {
    if (['assistant', 'thinking', 'tool', 'transcript', 'run', 'delivery', 'interaction', 'session'].includes(message.type)) {
      assert.equal(message.sessionId, 's1', `${message.type} event needs sessionId`);
    }
  }

  // Alert watcher: only terminal run + interaction + errors, with a session summary.
  const alertRun = await waitForEvent(
    watcher.client,
    (message) => message.type === 'run' && message.status === 'finished' && message.runId === prompted.runId,
  );
  await sleep(20);
  const alertMessages = watcher.client.allMessages();
  assert.equal(alertMessages.some((message) => ['assistant', 'thinking', 'tool', 'transcript', 'delivery'].includes(message.type)), false);
  assert.equal(alertMessages.some((message) => message.type === 'run' && message.status === 'started'), false);
  assert.equal(alertRun.session.id, 's1');
  assert.equal(alertRun.session.title, 'Release checklist');
  assert.equal(alertRun.sessionId, 's1');

  // A connection that both opened the session and watches alerts gets the event once.
  const both = await openClient(env);
  t.after(() => both.client.close());
  await openSession(both.client, 's1');
  await both.client.request('alerts.watch', { enabled: true });
  await both.client.request('session.prompt', { sessionId: 's1', text: 'Once only' });
  const finish = await waitForEvent(both.client, (message) => message.type === 'run' && message.status === 'finished' && message.sessionId === 's1');
  assert.equal(typeof finish.runId, 'string');
  assert.equal(both.client.allMessages().filter((message) => message.type === 'run' && message.status === 'finished' && message.runId === finish.runId).length, 1);

  // A connection that neither opened the session nor watches alerts gets nothing.
  assert.equal(bystander.client.allMessages().length, 1, 'bystander only received hello');
});

// ------------------------------------------------------ busy/stop/errors ----

test('DSH: busy rejection, stop idempotency, failed runs and not-supported gates', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const a = await openClient(env);
  const watcher = await openClient(env, { alerts: true });
  t.after(async () => {
    await a.client.close();
    await watcher.client.close();
  });
  await openSession(a.client, 's1');

  // Hold a run open.
  const held = await a.client.request('session.prompt', { sessionId: 's1', text: '[hold] Busy check' });
  await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'started' && message.runId === held.runId);
  await waitForEvent(a.client, (message) => message.type === 'transcript' && message.items.some((item) => item.id === held.userItemId));

  const busy = await a.client.sendCommand('session.prompt', { sessionId: 's1', text: 'Too soon' });
  assertErrorReply(busy, 'busy', /^The chat is already working\.$/);
  assert.equal(env.fixture.calls.prompt.filter((call) => call.sessionId === 's1').length, 1, 'busy prompt must not reach DSH services');

  // Alert snapshot shows the active run; pending is empty.
  const runningSnapshot = await watcher.client.request('alerts.watch', { enabled: true });
  assert.equal(runningSnapshot.activeRuns.length, 1);
  assert.equal(runningSnapshot.activeRuns[0].runId, held.runId);
  assert.equal(runningSnapshot.activeRuns[0].session.id, 's1');
  assert.equal(typeof runningSnapshot.activeRuns[0].startedAt, 'number');
  assert.deepEqual(runningSnapshot.pending, []);
  assert.equal(watcher.client.allMessages().some((message) => message.type === 'run' && message.status === 'started'), false);

  // Stop: returns the active run id, emits a terminal stopped run; then idempotent.
  const stopped = await a.client.request('session.stop', { sessionId: 's1' });
  assert.deepEqual(stopped, { sessionId: 's1', stopped: true, runId: held.runId });
  assert.deepEqual(env.fixture.calls.cancel, ['s1']);
  const stoppedRun = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'stopped');
  assert.equal(stoppedRun.runId, held.runId);
  const alertStopped = await waitForEvent(watcher.client, (message) => message.type === 'run' && message.status === 'stopped');
  assert.equal(alertStopped.runId, held.runId);
  assert.equal(alertStopped.session.id, 's1');
  const idleStop = await a.client.request('session.stop', { sessionId: 's1' });
  assert.deepEqual(idleStop, { sessionId: 's1', stopped: false });
  const unknownStop = await a.client.sendCommand('session.stop', { sessionId: 'missing' });
  assertErrorReply(unknownStop, 'not-found');

  // Failed run: terminal error with the frozen error shape and message.
  const failing = await a.client.request('session.prompt', { sessionId: 's1', text: '[error] Fail please' });
  const errored = await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'error');
  assert.equal(errored.runId, failing.runId);
  assert.equal(errored.error.code, 'bad-request');
  assert.equal(errored.error.message, 'Provider failed.');
  const alertError = await waitForEvent(watcher.client, (message) => message.type === 'run' && message.status === 'error');
  assert.equal(alertError.runId, failing.runId);
  assert.equal(alertError.session.id, 's1');

  // Capability gates precede parameter validation and use the frozen wording.
  const deleteChat = await a.client.sendCommand('sessions.delete', {});
  assertErrorReply(deleteChat, 'not-supported', /^Not supported yet: deleting chats\.$/);
  const edit = await a.client.sendCommand('session.prompt', { sessionId: 's1', text: 'x', editOf: 'msg_1' });
  assertErrorReply(edit, 'not-supported', /^Not supported yet: editing messages\.$/);
  const retry = await a.client.sendCommand('session.prompt', { sessionId: 's1', retryOf: 'msg_asst_1_1' });
  assertErrorReply(retry, 'not-supported', /^Not supported yet: retrying messages\.$/);

  // Generic protocol errors: unknown command, malformed frame, invalid params.
  const unknownCommand = await a.client.sendCommand('sessions.frobnicate', {});
  assertErrorReply(unknownCommand, 'bad-request', /Unknown command: sessions\.frobnicate/);
  const badId = await rawCommand(a.client, '{not json');
  assert.equal(badId.type, 'error');
  assert.equal(badId.code, 'bad-request');
  assert.equal(badId.scope, 'connection');
  assert.equal(badId.id, undefined);
  const missingSession = await a.client.sendCommand('sessions.open', {});
  assertErrorReply(missingSession, 'bad-request');
  const unknownSession = await a.client.sendCommand('sessions.open', { sessionId: 'missing' });
  assertErrorReply(unknownSession, 'not-found');
  // The connection stays usable after malformed input.
  const stillAlive = await a.client.request('sessions.list', {});
  assert.ok(Array.isArray(stillAlive.sessions));
});

async function rawCommand(client, rawText) {
  const seen = client.messages.length;
  client.sendRaw(rawText);
  // malformed frames have no id; wait for the next error frame without id
  return waitForEvent(
    client,
    (message) => message.type === 'error' && message.scope === 'connection' && client.messages.indexOf(message) >= seen,
  );
}

// ------------------------------------------ interactions + reconnect snap ---

test('DSH: interaction lifecycle, pending snapshots and reconnect resync', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const a = await openClient(env);
  const watcher = await openClient(env, { alerts: true });
  t.after(async () => {
    await a.client.close();
    await watcher.client.close();
  });
  await openSession(a.client, 's1');

  // Start a run that stays active, then request an approval from DSH services.
  const held = await a.client.request('session.prompt', { sessionId: 's1', text: '[hold] Waiting for approval' });
  await waitForEvent(a.client, (message) => message.type === 'run' && message.status === 'started' && message.runId === held.runId);

  const approvalOutcome = env.fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_approval', reason: 'Allow bash to run ls?' });
  const requested = await waitForEvent(a.client, (message) => message.type === 'interaction' && message.action === 'requested');
  assert.equal(requested.sessionId, 's1');
  assert.equal(requested.session.id, 's1');
  const interaction = requested.interaction;
  assert.equal(interaction.kind, 'confirm');
  assert.equal(interaction.title, 'Approval needed');
  assert.equal(interaction.prompt, 'Allow bash to run ls?');
  assert.equal(interaction.status, 'pending');
  assert.deepEqual(interaction.options, [
    { id: 'allow', label: 'Allow once' },
    { id: 'deny', label: 'Reject' },
  ]);
  assert.equal(typeof interaction.createdAt, 'number');

  // Reconnect snapshots: sessions.open carries the pending interaction and
  // active run; alerts.watch carries both with session summaries.
  const openSnapshot = await openSession(a.client, 's1');
  assert.equal(openSnapshot.pendingInteractions.length, 1);
  assert.equal(openSnapshot.pendingInteractions[0].id, interaction.id);
  assert.equal(openSnapshot.activeRun.runId, held.runId);
  assert.equal(typeof openSnapshot.activeRun.startedAt, 'number');
  assert.ok(openSnapshot.transcript.items.some((item) => item.id === held.userItemId && item.text === '[hold] Waiting for approval'));

  const alertSnapshot = await watcher.client.request('alerts.watch', { enabled: true });
  assert.equal(alertSnapshot.pending.length, 1);
  assert.equal(alertSnapshot.pending[0].interaction.id, interaction.id);
  assert.equal(alertSnapshot.pending[0].session.id, 's1');
  assert.equal(alertSnapshot.activeRuns.length, 1);
  assert.equal(alertSnapshot.activeRuns[0].runId, held.runId);

  // Simulate a client reconnect: new connection, new login cookie, snapshots.
  const reconnected = await openClient(env);
  t.after(() => reconnected.client.close());
  const afterReconnect = await openSession(reconnected.client, 's1');
  assert.equal(afterReconnect.pendingInteractions.length, 1);
  assert.equal(afterReconnect.pendingInteractions[0].id, interaction.id);
  assert.equal(afterReconnect.activeRun.runId, held.runId);
  assert.equal(afterReconnect.session.id, 's1');
  const alertsAfterReconnect = await reconnected.client.request('alerts.watch', { enabled: true });
  assert.equal(alertsAfterReconnect.pending.length, 1);
  assert.equal(alertsAfterReconnect.pending[0].interaction.id, interaction.id);
  assert.equal(alertsAfterReconnect.activeRuns[0].runId, held.runId);

  // Invalid answer: bad-request and the interaction stays pending.
  const invalid = await reconnected.client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: { optionId: 'bogus' },
  });
  assertErrorReply(invalid, 'bad-request');
  assert.equal((await openSession(reconnected.client, 's1')).pendingInteractions.length, 1);

  // First valid answer wins and resolves the interaction for every watcher.
  const answered = await reconnected.client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(answered.sessionId, 's1');
  assert.equal(answered.interactionId, interaction.id);
  assert.equal(answered.status, 'answered');
  assert.deepEqual(answered.answer, { optionId: 'allow' });
  assert.equal(await approvalOutcome, 'allowed-once', 'the answer must be routed to the DSH request');
  const resolved = await waitForEvent(reconnected.client, (message) => message.type === 'interaction' && message.action === 'resolved');
  assert.equal(resolved.interaction.id, interaction.id);
  assert.equal(resolved.interaction.status, 'answered');
  assert.equal(resolved.interaction.resolution.status, 'answered');
  assert.deepEqual(resolved.interaction.resolution.answer, { optionId: 'allow' });
  assert.equal(resolved.interaction.resolution.answeredBy, 'agentlan');
  assert.equal(typeof resolved.interaction.resolution.answeredAt, 'number');
  assert.equal(resolved.session.id, 's1');
  const watcherResolved = await waitForEvent(watcher.client, (message) => message.type === 'interaction' && message.action === 'resolved');
  assert.equal(watcherResolved.interaction.id, interaction.id);
  assert.equal(watcherResolved.session.id, 's1');
  assert.equal((await openSession(reconnected.client, 's1')).pendingInteractions.length, 0);

  // Late answer: interaction-closed; unknown interaction: not-found.
  const late = await reconnected.client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: { optionId: 'deny' },
  });
  assertErrorReply(late, 'interaction-closed');
  const unknown = await reconnected.client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: 'missing',
    answer: { optionId: 'allow' },
  });
  assertErrorReply(unknown, 'not-found');

  env.fixture.finishHeld('s1');
  const finishedRun = await waitForEvent(reconnected.client, (message) => message.type === 'run' && message.status === 'finished');
  assert.equal(finishedRun.runId, held.runId);
  const lingering = await openSession(reconnected.client, 's1');
  assert.equal(lingering.activeRun, null);
  assert.deepEqual(lingering.pendingInteractions, []);

  // Question batch lifecycle: normalized questions + validated batch answer
  // routed to DSH in its own answer shape.
  const questionOutcome = env.fixture.requestQuestion({ sessionId: 's1' });
  const questionRequested = await waitForEvent(reconnected.client, (message) => message.type === 'interaction' && message.action === 'requested');
  const questionInteraction = questionRequested.interaction;
  assert.equal(questionInteraction.kind, 'questions');
  assert.equal(questionInteraction.questions.length, 2);
  assert.equal(questionInteraction.questions[0].id, 'q1');
  assert.equal(questionInteraction.questions[0].kind, 'choice');
  assert.equal(questionInteraction.questions[0].allowCustom, true);
  assert.equal(questionInteraction.questions[0].allowEmpty, true);
  assert.deepEqual(questionInteraction.questions[0].options.map((option) => option.id), ['Stable', 'Beta']);
  assert.equal(questionInteraction.questions[1].id, 'q2');
  assert.equal(questionInteraction.questions[1].kind, 'text');

  const wrongShape = await reconnected.client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: questionInteraction.id,
    answer: { optionId: 'Stable' },
  });
  assertErrorReply(wrongShape, 'bad-request');

  const answeredQuestions = await reconnected.client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: questionInteraction.id,
    answer: {
      answers: [
        { questionId: 'q1', optionId: 'Stable' },
        { questionId: 'q2', text: 'Ship notes' },
      ],
    },
  });
  assert.equal(answeredQuestions.status, 'answered');
  assert.deepEqual(answeredQuestions.answer, {
    answers: [
      { questionId: 'q1', optionId: 'Stable' },
      { questionId: 'q2', text: 'Ship notes' },
    ],
  });
  const dshAnswer = await questionOutcome;
  assert.deepEqual(dshAnswer, {
    answers: [
      { id: 'q1', selected: ['Stable'] },
      { id: 'q2', selected: [], custom: 'Ship notes' },
    ],
  });
  const questionResolved = await waitForEvent(reconnected.client, (message) => message.type === 'interaction' && message.action === 'resolved');
  assert.equal(questionResolved.interaction.id, questionInteraction.id);
  assert.equal(questionResolved.interaction.status, 'answered');

  // Custom typed answer on a single-choice question maps to DSH's custom shape.
  const customOutcome = env.fixture.requestQuestion({
    sessionId: 's1',
    callId: 'call_custom_question',
    questions: [{ id: 'env', header: 'Target', question: 'Which env?', options: [{ label: 'Staging' }, { label: 'Production' }] }],
  });
  const customRequested = await waitForEvent(reconnected.client, (message) => message.type === 'interaction' && message.action === 'requested');
  const customInteraction = customRequested.interaction;
  assert.equal(customInteraction.kind, 'choice');
  assert.equal(customInteraction.allowCustom, true);
  assert.equal(customInteraction.allowEmpty, true);
  const customAnswered = await reconnected.client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: customInteraction.id,
    answer: { custom: '  Canary  ' },
  });
  assert.deepEqual(customAnswered.answer, { custom: 'Canary' });
  assert.deepEqual(await customOutcome, { answers: [{ id: 'env', selected: [], custom: 'Canary' }] });
  const customResolved = await waitForEvent(reconnected.client, (message) => message.type === 'interaction' && message.action === 'resolved');
  assert.equal(customResolved.interaction.id, customInteraction.id);
  assert.deepEqual(customResolved.interaction.resolution.answer, { custom: 'Canary' });
});

// ---------------------------------------------------------- autocomplete ---

test('DSH: session.autocomplete lists user-invocable skills and is capability-gated', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  env.fixture.setSkills([
    { name: 'code-review', description: 'Review the changes since a fixed point.', modelInvocable: true },
    { name: 'brainstorm', description: 'Expand and refine ideas.', modelInvocable: true },
    { name: 'operator-runbook', description: 'Operator-only runbook.', modelInvocable: false },
  ]);
  const { client } = await openClient(env);
  t.after(() => client.close());
  assert.equal(client.hello.capabilities.autocomplete, true);

  const all = await client.request('session.autocomplete', { sessionId: 's1' });
  assert.equal(all.sessionId, 's1');
  assert.equal(all.trigger, '/');
  assert.deepEqual(all.candidates, [
    {
      kind: 'skill',
      name: 'code-review',
      description: 'Review the changes since a fixed point.',
      insertText: '/code-review ',
    },
    { kind: 'skill', name: 'brainstorm', description: 'Expand and refine ideas.', insertText: '/brainstorm ' },
    {
      kind: 'skill',
      name: 'operator-runbook',
      description: 'user-only · Operator-only runbook.',
      insertText: '/operator-runbook ',
    },
  ]);

  const filtered = await client.request('session.autocomplete', { sessionId: 's1', query: 'rev' });
  assert.deepEqual(filtered.candidates.map((item) => item.name), ['code-review']);
  const none = await client.request('session.autocomplete', { sessionId: 's1', query: 'not-a-skill' });
  assert.deepEqual(none.candidates, []);
  assertErrorReply(await client.sendCommand('session.autocomplete', { sessionId: 'missing' }), 'not-found');
  assertErrorReply(await client.sendCommand('session.autocomplete', {}), 'bad-request');

  // An explicit disable keeps the capability false and the command gated
  // before parameter validation; autocomplete itself lists no host commands.
  const gated = await startDsh({ config: { capabilities: { autocomplete: false } } });
  t.after(() => gated.stop());
  const gatedClient = await openClient(gated);
  t.after(() => gatedClient.client.close());
  assert.equal(gatedClient.client.hello.capabilities.autocomplete, false);
  assertErrorReply(
    await gatedClient.client.sendCommand('session.autocomplete', { sessionId: 's1' }),
    'not-supported',
    /Not supported yet: skill and tool autocomplete\./,
  );
  assertErrorReply(await gatedClient.client.sendCommand('session.autocomplete', {}), 'not-supported');
});

test('DSH: autocomplete include lists host commands in web order and session.command runs them', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  env.fixture.setSkills([
    { name: 'code-review', description: 'Review the changes since a fixed point.', modelInvocable: true },
  ]);
  const { client } = await openClient(env);
  t.after(() => client.close());
  assert.equal(client.hello.capabilities.hostCommands, true);

  // Omitted include stays the v1.5.1 skill-only catalog.
  const skillsOnly = await client.request('session.autocomplete', { sessionId: 's1' });
  assert.deepEqual(skillsOnly.candidates.map((item) => item.name), ['code-review']);
  assert.equal(env.fixture.calls.listCommands, 0);

  const withCommands = await client.request('session.autocomplete', { sessionId: 's1', include: ['commands'] });
  assert.deepEqual(withCommands.candidates, [
    {
      kind: 'command',
      name: 'goal',
      label: 'Goal',
      description: 'Set or view the goal for a long-running task',
      insertText: '/goal ',
    },
    { kind: 'command', name: 'plan', label: 'Plan', description: 'Enter or leave plan mode', insertText: '/plan ' },
    {
      kind: 'command',
      name: 'feedback',
      label: 'Feedback',
      description: 'Record feedback about this session',
      insertText: '/feedback ',
    },
    {
      kind: 'command',
      name: 'compact',
      label: 'Compact',
      description: 'Compact older conversation history',
      insertText: '/compact ',
    },
    {
      kind: 'command',
      name: 'permission',
      label: 'Permission',
      description: 'Switch the permission preset (sandbox mode + approval policy)',
      insertText: '/permission ',
    },
    {
      kind: 'skill',
      name: 'code-review',
      description: 'Review the changes since a fixed point.',
      insertText: '/code-review ',
    },
  ]);

  const filtered = await client.request('session.autocomplete', {
    sessionId: 's1',
    query: 'pl',
    include: ['commands'],
  });
  assert.deepEqual(filtered.candidates.map((item) => item.name), ['plan']);
  // Unknown include values are ignored; the request still lists the v1.5.1 catalog.
  const unknown = await client.request('session.autocomplete', { sessionId: 's1', include: ['future'] });
  assert.deepEqual(unknown.candidates.map((item) => item.name), ['code-review']);
  assertErrorReply(
    await client.sendCommand('session.autocomplete', { sessionId: 'missing', include: ['commands'] }),
    'not-found',
  );
  assertErrorReply(
    await client.sendCommand('session.autocomplete', { sessionId: 's1', include: 'commands' }),
    'bad-request',
  );

  const planned = await client.request('session.command', { sessionId: 's1', line: '  /plan  ' });
  assert.deepEqual(planned, {
    sessionId: 's1',
    matched: true,
    command: { name: 'plan', kind: 'success', text: 'Plan mode updated.' },
  });
  const compacted = await client.request('session.command', { sessionId: 's1', line: '/compact' });
  assert.deepEqual(compacted.command, { name: 'compact', kind: 'success', text: 'Compacted the conversation.' });
  const skillLine = await client.request('session.command', { sessionId: 's1', line: '/code-review' });
  assert.deepEqual(skillLine, { sessionId: 's1', matched: false });
  const exported = await client.request('session.command', { sessionId: 's1', line: '/export' });
  assert.deepEqual(exported, {
    sessionId: 's1',
    matched: true,
    command: {
      name: 'export',
      kind: 'error',
      text: 'Session log ZIP download is not available in AgentLAN; use DSH web to export this session.',
    },
  });
  assertErrorReply(await client.sendCommand('session.command', { sessionId: 'missing', line: '/plan' }), 'not-found');
  assertErrorReply(await client.sendCommand('session.command', { sessionId: 's1', line: '' }), 'bad-request');

  // A scripted command error is a matched result, not a protocol error.
  env.fixture.setCommands([
    { name: 'compact', description: 'Compact older conversation history', definitionId: '@deepseek-ai/dsh-command-compact', result: { kind: 'error', text: 'Nothing to compact.' } },
  ]);
  const failed = await client.request('session.command', { sessionId: 's1', line: '/compact' });
  assert.deepEqual(failed, {
    sessionId: 's1',
    matched: true,
    command: { name: 'compact', kind: 'error', text: 'Nothing to compact.' },
  });
});

test('DSH: plan review carries detailFormat markdown and hostCommands is capability-gated', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  await openSession(client, 's1');

  const plan = '# Ship the plan\n\n1. Build\n2. Test';
  const reviewPromise = env.fixture.requestQuestion({
    sessionId: 's1',
    callId: 'call_plan',
    questions: [
      {
        id: 'plan-review',
        header: 'Plan review',
        question: 'Approve this plan and leave plan mode?',
        detail: plan,
        options: [
          { label: 'Approve', description: 'Leave plan mode; the plan is carried out from the next step.' },
          { label: 'Keep planning', description: 'Stay in plan mode; feedback goes back to the model.' },
        ],
        intent: { kind: 'plan-review', approve: 'Approve', callId: 'call_plan' },
      },
    ],
  });
  const requested = await waitForEvent(client, (message) => message.type === 'interaction' && message.action === 'requested');
  const review = requested.interaction;
  assert.equal(review.kind, 'questions');
  assert.equal(review.title, 'Plan review');
  assert.equal(review.detail, plan);
  assert.equal(review.detailFormat, 'markdown');
  const answered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: review.id,
    answer: { answers: [{ questionId: 'plan-review', optionId: 'Approve' }] },
  });
  assert.equal(answered.interactionId, review.id);
  const outcome = await reviewPromise;
  assert.deepEqual(outcome, { answers: [{ id: 'plan-review', selected: ['Approve'] }] });

  // Explicit disable: no host command capability, include yields skills only.
  const gated = await startDsh({ config: { capabilities: { hostCommands: false } } });
  t.after(() => gated.stop());
  const gatedClient = await openClient(gated);
  t.after(() => gatedClient.client.close());
  assert.equal(gatedClient.client.hello.capabilities.hostCommands, false);
  const gatedAutocomplete = await gatedClient.client.request('session.autocomplete', {
    sessionId: 's1',
    include: ['commands'],
  });
  assert.deepEqual(gatedAutocomplete.candidates.map((item) => item.name), ['code-review', 'brainstorm']);
  assertErrorReply(
    await gatedClient.client.sendCommand('session.command', { sessionId: 's1', line: '/plan' }),
    'not-supported',
    /^Not supported yet: host commands\.$/,
  );
});

test('DSH: built-in Agent Teams state is root-only snapshots and non-alert replacement events', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  const alerts = await openClient(env);
  t.after(() => alerts.client.close());
  await alerts.client.request('alerts.watch', { enabled: true });

  const team = {
    enabled: true,
    tasks: [
      {
        id: 'task-1',
        revision: 2,
        subject: 'Ship the host migration',
        description: 'Read-only phone board',
        status: 'in_progress',
        owner: 'reviewer',
        ownerId: 'child-1',
        blockedBy: [],
        writeScopes: ['hosts/dsh'],
        ready: true,
        warnings: [],
      },
    ],
    members: [{ id: 'child-1', name: 'reviewer', role: 'Review the patch' }],
    teamId: 's1',
    updatedAt: 2000,
  };
  env.fixture.setTeamState('s1', team);
  const opened = await openSession(client, 's1');
  assert.deepEqual(opened.team, team);
  // A session without team state omits the field rather than sending null.
  const plain = await openSession(client, 's2');
  assert.equal('team' in plain, false);

  const changed = { ...team, enabled: false, tasks: [] };
  env.fixture.setTeamState('s1', changed);
  env.fixture.emit('s1', 'team/mode', { enabled: false });
  const event = await waitForEvent(client, (message) => message.type === 'team');
  assert.equal(event.sessionId, 's1');
  assert.deepEqual(event.team, changed);
  await sleep(60);
  assert.equal(alerts.client.allMessages().some((message) => message.type === 'team'), false);
  assert.equal(client.allMessages().filter((message) => message.type === 'team').length, 1);

  // Capability false omits team and suppresses events.
  const gated = await startDsh({ config: { capabilities: { agentTeams: false } } });
  t.after(() => gated.stop());
  const gatedClient = await openClient(gated);
  t.after(() => gatedClient.client.close());
  assert.equal(gatedClient.client.hello.capabilities.agentTeams, false);
  gated.fixture.setTeamState('s1', team);
  const gatedOpened = await openSession(gatedClient.client, 's1');
  assert.equal('team' in gatedOpened, false);
  gated.fixture.emit('s1', 'team/mode', { enabled: true });
  await sleep(60);
  assert.equal(gatedClient.client.allMessages().some((message) => message.type === 'team'), false);
});

test('DSH: tool result attachment metadata, bounded output and error.reason reach the wire', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  env.fixture.emit('s1', 'tool/call', { turn: 1, step: 1, callId: 'call_att', name: 'document_render', arguments: '{}' });
  env.fixture.emit('s1', 'tool/result', {
    turn: 1,
    step: 1,
    message: {
      id: 'msg_tool_att',
      role: 'tool',
      source: { kind: 'tool', callId: 'call_att' },
      toolCallId: 'call_att',
      content: [
        { type: 'text', text: 'rendered 1 page' },
        { type: 'image', attachment: { attachmentId: 'sha256:img', mediaType: 'image/png', bytes: 44, name: 'page.png' } },
      ],
    },
  });
  env.fixture.emit('s1', 'tool/call', { turn: 1, step: 1, callId: 'call_err', name: 'read', arguments: '{}' });
  env.fixture.emit('s1', 'tool/result', {
    turn: 1,
    step: 1,
    message: { id: 'msg_tool_err', role: 'tool', source: { kind: 'tool', callId: 'call_err' }, toolCallId: 'call_err', isError: true, content: [] },
    error: { name: 'FsError', code: 'ENOENT', reason: 'That file does not exist.' },
  });
  env.fixture.emit('s1', 'tool/call', { turn: 1, step: 1, callId: 'call_big', name: 'bash', arguments: '{}' });
  env.fixture.emit('s1', 'tool/result', {
    turn: 1,
    step: 1,
    message: { id: 'msg_tool_big', role: 'tool', source: { kind: 'tool', callId: 'call_big' }, toolCallId: 'call_big', content: [{ type: 'text', text: 'z'.repeat(262150) }] },
  });
  const { client } = await openClient(env);
  t.after(() => client.close());
  const opened = await openSession(client, 's1');
  const render = opened.transcript.items.find((item) => item.id === 'tool_call_att');
  assert.equal(render.text, 'rendered 1 page');
  assert.deepEqual(render.tool.attachments, [{ id: 'sha256:img', name: 'page.png', mime: 'image/png', size: 44, kind: 'image' }]);
  assert.equal('outputTruncated' in render.tool, false);
  const failed = opened.transcript.items.find((item) => item.id === 'tool_call_err');
  assert.equal(failed.tool.status, 'error');
  assert.equal(failed.text, 'That file does not exist.');
  assert.equal(failed.tool.output, 'That file does not exist.');
  const big = opened.transcript.items.find((item) => item.id === 'tool_call_big');
  assert.equal(big.tool.outputTruncated, true);
  assert.equal(big.tool.outputSize, 262150);
  assert.match(big.text, /\[Output truncated by AgentLAN: showing first 262144 of 262150 characters\.\]$/);
  assert.equal(big.tool.output, big.text);
});

test('DSH: queue/steer follow-ups keep the active run, map user items and stop discards pending input', async (t) => {
  const env = await startDsh();
  t.after(() => env.stop());
  const { client } = await openClient(env);
  t.after(() => client.close());
  assert.equal(client.hello.capabilities.queue, true);
  assert.equal(client.hello.capabilities.steer, true);
  await openSession(client, 's1');

  const first = await client.request('session.prompt', { sessionId: 's1', text: '[hold] first run' });
  await waitForEvent(client, (message) => message.type === 'run' && message.status === 'started' && message.runId === first.runId);
  while (!env.fixture.holds('s1')) await sleep(5);

  const queued = await client.request('session.prompt', {
    sessionId: 's1',
    text: 'queued follow-up',
    delivery: 'queue',
  });
  assert.equal(queued.sessionId, 's1');
  assert.equal(queued.runId, first.runId);
  assert.equal(queued.queued, true);
  assert.equal(queued.delivery, 'queue');
  assert.match(queued.userItemId, /^user_req_/);
  assert.equal(env.fixture.calls.prompt.at(-1).mode, 'queue');

  const steered = await client.request('session.prompt', {
    sessionId: 's1',
    text: 'steer follow-up',
    delivery: 'steer',
  });
  assert.equal(steered.runId, first.runId);
  assert.equal(steered.queued, true);
  assert.equal(steered.delivery, 'steer');
  assert.equal(env.fixture.calls.prompt.at(-1).mode, 'steer');
  assert.equal(env.fixture.inbox('s1').nextTurn.length, 1);
  assert.equal(env.fixture.inbox('s1').nextStep.length, 1);

  // No optimistic item and no new run at acceptance.
  await sleep(30);
  const during = await openSession(client, 's1');
  assert.equal(during.activeRun.runId, first.runId);
  assert.equal(
    during.transcript.items.some((item) => item.id === queued.userItemId || item.id === steered.userItemId),
    false,
  );
  assert.deepEqual(
    client.allMessages().filter((message) => message.type === 'run' && message.status === 'started').map((message) => message.runId),
    [first.runId],
  );

  // Steer delivers into the same turn/run and publishes the returned id.
  env.fixture.deliverFollowUp('s1', { mode: 'steer' });
  const steerTranscript = await waitForEvent(
    client,
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === steered.userItemId),
  );
  const steerItem = steerTranscript.items.find((item) => item.id === steered.userItemId);
  assert.equal(steerItem.text, 'steer follow-up');
  assert.equal(steerItem.runId, first.runId);
  assert.equal('delivery' in steerItem, false, 'follow-up items do not retarget the active run tick');

  // Queue admitted after the first turn starts a new DSH turn/AgentLAN run.
  env.fixture.finishHeld('s1');
  await waitForEvent(client, (message) => message.type === 'run' && message.runId === first.runId && message.status === 'finished');
  env.fixture.deliverFollowUp('s1', { mode: 'queue' });
  const queuedStart = await waitForEvent(
    client,
    (message) => message.type === 'run' && message.status === 'started' && message.runId !== first.runId,
  );
  // The seeded session already contains turn 1, the held prompt used turn 2,
  // and the queued follow-up starts a new DSH turn 3 / AgentLAN run.
  assert.equal(queuedStart.runId, 'run_turn_3');
  const queuedTranscript = await waitForEvent(
    client,
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === queued.userItemId),
  );
  const queuedItem = queuedTranscript.items.find((item) => item.id === queued.userItemId);
  assert.equal(queuedItem.text, 'queued follow-up');
  assert.equal(queuedItem.runId, queuedStart.runId);
  env.fixture.endTurn('s1', { turn: 3 });
  await waitForEvent(client, (message) => message.type === 'run' && message.runId === queuedStart.runId && message.status === 'finished');

  // Stop clears pending queue/steer input and leaves the chat idle.
  const heldAgain = await client.request('session.prompt', { sessionId: 's1', text: '[hold] stop target' });
  await waitForEvent(
    client,
    (message) => message.type === 'run' && message.status === 'started' && message.runId === heldAgain.runId,
  );
  while (!env.fixture.holds('s1')) await sleep(5);
  const pendingQueue = await client.request('session.prompt', {
    sessionId: 's1',
    text: 'discard queued',
    delivery: 'queue',
  });
  const pendingSteer = await client.request('session.prompt', {
    sessionId: 's1',
    text: 'discard steer',
    delivery: 'steer',
  });
  assert.equal(env.fixture.inbox('s1').nextTurn.length, 1);
  assert.equal(env.fixture.inbox('s1').nextStep.length, 1);
  const stopped = await client.request('session.stop', { sessionId: 's1' });
  assert.equal(stopped.stopped, true);
  assert.equal(stopped.runId, heldAgain.runId);
  assert.deepEqual(env.fixture.inbox('s1'), { nextTurn: [], nextStep: [] });
  await waitForEvent(client, (message) => message.type === 'run' && message.runId === heldAgain.runId && message.status === 'stopped');
  const after = await openSession(client, 's1');
  assert.equal(after.activeRun, null);
  assert.equal(
    after.transcript.items.some((item) => item.id === pendingQueue.userItemId || item.id === pendingSteer.userItemId),
    false,
  );

  // Requests without delivery retain the legacy busy rejection.
  await assert.rejects(
    async () => {
      const hold = await client.request('session.prompt', { sessionId: 's1', text: '[hold] busy check' });
      while (!env.fixture.holds('s1')) await sleep(5);
      try {
        await client.request('session.prompt', { sessionId: 's1', text: 'legacy busy' });
      } finally {
        env.fixture.finishHeld('s1');
        await waitForEvent(client, (message) => message.type === 'run' && message.runId === hold.runId && message.status === 'finished');
      }
    },
    (error) => error.code === 'busy' && error.message === 'The chat is already working.',
  );
});
