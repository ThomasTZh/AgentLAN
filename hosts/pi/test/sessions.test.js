import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile, stat } from 'node:fs/promises';
import path from 'node:path';
import { startTestPiHost } from '../test-support/pi-harness.js';

const FIXTURE_ONE = '11111111-1111-4111-8111-111111111111';
const FIXTURE_TWO = '22222222-2222-4222-8222-222222222222';

test('sessions.list lists fixture chats with filters, limits and cursor pagination', async () => {
  const t = await startTestPiHost({ fixtures: true });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');

    const active = await ws.request('sessions.list', {});
    assert.equal(active.sessions.length, 2);
    for (let index = 1; index < active.sessions.length; index += 1) {
      assert.ok(active.sessions[index - 1].updatedAt >= active.sessions[index].updatedAt);
    }
    const byId = new Map(active.sessions.map((session) => [session.id, session]));
    const first = byId.get(FIXTURE_ONE);
    assert.ok(first);
    assert.equal(first.title, 'Explain the login flow');
    assert.equal(first.workspaceId, t.env.workspace);
    assert.equal(first.workspaceName, 'workspace');
    assert.equal(first.pinned, false);
    assert.equal(first.archived, false);
    assert.equal(first.running, false);
    assert.equal(first.pendingInteractions, 0);
    assert.equal(first.model, 'stub/stub-model');
    assert.equal(first.thinking, 'low');
    assert.match(first.preview, /It returns true/);
    const second = byId.get(FIXTURE_TWO);
    assert.equal(second.title, 'Fix login bug');
    assert.equal(second.thinking, 'high');
    assert.equal(second.preview, 'Fixed the login bug.');

    assert.equal((await ws.request('sessions.list', { filter: 'all' })).sessions.length, 2);
    assert.deepEqual((await ws.request('sessions.list', { filter: 'archived' })).sessions, []);
    assert.deepEqual((await ws.request('sessions.list', { filter: 'pinned' })).sessions, []);

    const pageOne = await ws.request('sessions.list', { limit: 1 });
    assert.equal(pageOne.sessions.length, 1);
    assert.ok(pageOne.nextCursor);
    const pageTwo = await ws.request('sessions.list', { limit: 1, cursor: pageOne.nextCursor });
    assert.equal(pageTwo.sessions.length, 1);
    assert.notEqual(pageTwo.sessions[0].id, pageOne.sessions[0].id);
    assert.equal(pageTwo.nextCursor, undefined);
    await assert.rejects(ws.request('sessions.list', { cursor: 'not-a-cursor' }), (error) => error.code === 'bad-request');
    await assert.rejects(ws.request('sessions.list', { filter: 'bogus' }), (error) => error.code === 'bad-request');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('sessions.search matches titles and message text, preferring title matches', async () => {
  const t = await startTestPiHost({ fixtures: true });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');

    const titleMatch = await ws.request('sessions.search', { query: 'Fix login' });
    assert.equal(titleMatch.results.length, 1);
    assert.equal(titleMatch.results[0].session.id, FIXTURE_TWO);
    assert.equal(titleMatch.results[0].match, 'title');
    assert.equal(titleMatch.results[0].snippet, 'Fix login bug');

    const contentMatch = await ws.request('sessions.search', { query: 'screenshot' });
    assert.equal(contentMatch.results.length, 1);
    assert.equal(contentMatch.results[0].session.id, FIXTURE_TWO);
    assert.equal(contentMatch.results[0].match, 'content');
    assert.match(contentMatch.results[0].snippet, /screenshot/);

    const assistantTextMatch = await ws.request('sessions.search', { query: 'checking the session' });
    assert.equal(assistantTextMatch.results.length, 1);
    assert.equal(assistantTextMatch.results[0].session.id, FIXTURE_ONE);
    assert.equal(assistantTextMatch.results[0].match, 'content');
    const toolTextMatch = await ws.request('sessions.search', { query: 'export function login' });
    assert.equal(toolTextMatch.results.length, 1);
    assert.equal(toolTextMatch.results[0].session.id, FIXTURE_ONE);
    const assistantText = await ws.request('sessions.search', { query: 'starts in the router' });
    assert.equal(assistantText.results.length, 1);
    assert.equal(assistantText.results[0].session.id, FIXTURE_ONE);

    const abandoned = await ws.request('sessions.search', { query: 'Abandoned branch' });
    assert.deepEqual(abandoned.results, []);

    const limit = await ws.request('sessions.search', { query: 'login', limit: 1 });
    assert.equal(limit.results.length, 1);
    assert.equal(limit.results[0].match, 'title');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('sessions.open returns the normalized transcript, pending interactions and active run', async () => {
  const t = await startTestPiHost({ fixtures: true });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');
    const opened = await ws.request('sessions.open', { sessionId: FIXTURE_TWO });
    assert.equal(opened.session.id, FIXTURE_TWO);
    assert.equal(opened.session.title, 'Fix login bug');
    assert.deepEqual(opened.pendingInteractions, []);
    assert.equal(opened.activeRun, null);
    assert.deepEqual(opened.transcript.items.map((item) => item.kind), ['message', 'thinking', 'message', 'message', 'message']);
    assert.equal(opened.transcript.items[0].attachments[0].kind, 'image');
    assert.equal(opened.transcript.items[0].delivery, undefined);
    assert.equal(opened.transcript.items.some((item) => item.text.includes('Abandoned')), false);

    const first = await ws.request('sessions.open', { sessionId: FIXTURE_ONE });
    const user = first.transcript.items[0];
    assert.equal(user.role, 'user');
    assert.equal(user.delivery, undefined);
    const tool = first.transcript.items.find((item) => item.kind === 'tool');
    assert.equal(tool.tool.status, 'completed');
    assert.equal(tool.tool.name, 'read');
    assert.equal(tool.tool.output, 'export function login() { return true; }');

    await assert.rejects(ws.request('sessions.open', { sessionId: 'missing' }), (error) => error.code === 'not-found');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('sessions.rename persists the name, broadcasts session updated and survives a host restart', async () => {
  const t = await startTestPiHost({ fixtures: true });
  try {
    const { cookie } = await t.login();
    const watcher = await t.connect(cookie);
    await watcher.waitFor((message) => message.type === 'hello');
    await watcher.request('sessions.open', { sessionId: FIXTURE_ONE });

    const actor = await t.connect(cookie);
    await actor.waitFor((message) => message.type === 'hello');
    const renamed = await actor.request('sessions.rename', { sessionId: FIXTURE_ONE, title: 'Renamed chat' });
    assert.equal(renamed.session.title, 'Renamed chat');
    const updatedEvent = await watcher.waitFor((message) => message.type === 'session' && message.action === 'updated');
    assert.equal(updatedEvent.sessionId, FIXTURE_ONE);
    assert.equal(updatedEvent.session.title, 'Renamed chat');

    const filePath = path.join(
      t.env.sessionDir,
      '--fixture-project--',
      '2026-01-01T10-00-00-000Z_11111111-1111-4111-8111-111111111111.jsonl',
    );
    const appended = await readFile(filePath, 'utf8');
    assert.ok(appended.includes('"type":"session_info"'));
    assert.ok(appended.includes('"name":"Renamed chat"'));

    await assert.rejects(actor.request('sessions.rename', { sessionId: 'missing', title: 'x' }), (error) => error.code === 'not-found');
    await watcher.close();
    await actor.close();
  } finally {
    await t.cleanup();
  }

  // Restart against the same session directory: the title comes from the file.
  const env = await (await import('../test-support/pi-harness.js')).createTestEnv({ fixtures: true });
  let firstHost;
  try {
    firstHost = await startTestPiHost({ hostEnv: env });
    const login1 = await firstHost.login();
    const ws1 = await firstHost.connect(login1.cookie);
    await ws1.waitFor((message) => message.type === 'hello');
    await ws1.request('sessions.rename', { sessionId: FIXTURE_ONE, title: 'Persisted title' });
    await ws1.close();
    await firstHost.host.stop();
    firstHost.host.server = null;

    const secondHost = await startTestPiHost({ hostEnv: env });
    const login2 = await secondHost.login();
    const ws2 = await secondHost.connect(login2.cookie);
    await ws2.waitFor((message) => message.type === 'hello');
    const opened = await ws2.request('sessions.open', { sessionId: FIXTURE_ONE });
    assert.equal(opened.session.title, 'Persisted title');
    await ws2.close();
    await secondHost.host.stop();
    secondHost.host.server = null;
  } finally {
    if (firstHost) await firstHost.host.stop().catch(() => {});
    await env.cleanup();
  }
});

test('sessions.delete removes the Pi session file and broadcasts deleted to opened clients', async () => {
  const t = await startTestPiHost({ fixtures: true });
  try {
    const { cookie } = await t.login();
    const watcher = await t.connect(cookie);
    await watcher.waitFor((message) => message.type === 'hello');
    await watcher.request('sessions.open', { sessionId: FIXTURE_ONE });
    const actor = await t.connect(cookie);
    await actor.waitFor((message) => message.type === 'hello');
    const deleted = await actor.request('sessions.delete', { sessionId: FIXTURE_ONE });
    assert.deepEqual(deleted, { sessionId: FIXTURE_ONE, deleted: true });
    const deletedEvent = await watcher.waitFor((message) => message.type === 'session' && message.action === 'deleted');
    assert.equal(deletedEvent.sessionId, FIXTURE_ONE);
    const filePath = path.join(
      t.env.sessionDir,
      '--fixture-project--',
      '2026-01-01T10-00-00-000Z_11111111-1111-4111-8111-111111111111.jsonl',
    );
    await assert.rejects(stat(filePath), (error) => error.code === 'ENOENT');
    const list = await actor.request('sessions.list', {});
    assert.equal(list.sessions.some((session) => session.id === FIXTURE_ONE), false);
    await assert.rejects(actor.request('sessions.delete', { sessionId: FIXTURE_ONE }), (error) => error.code === 'not-found');
    await watcher.close();
    await actor.close();
  } finally {
    await t.cleanup();
  }
});

test('new chats use default model/thinking, can be renamed before prompting, and derive titles from the first prompt', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');

    const created = await ws.request('sessions.create', { workspaceId: t.env.workspace });
    assert.equal(created.session.title, '');
    assert.equal(created.session.model, 'stub/stub-model');
    assert.equal(created.session.thinking, 'low');
    assert.equal(created.session.running, false);
    const sessionId = created.session.id;
    await assert.rejects(
      ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'nope/none' }),
      (error) => error.code === 'bad-request',
    );
    await assert.rejects(
      ws.request('sessions.create', { workspaceId: t.env.workspace, thinking: 'extreme' }),
      (error) => error.code === 'bad-request',
    );
    const chosen = await ws.request('sessions.create', { workspaceId: t.env.workspace, title: 'Chosen', model: 'stub/stub-model', thinking: 'high' });
    assert.equal(chosen.session.title, 'Chosen');
    assert.equal(chosen.session.model, 'stub/stub-model');
    assert.equal(chosen.session.thinking, 'high');
    const chosenNoLevels = await ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'stub/stub-fast' });
    assert.equal(chosenNoLevels.session.model, 'stub/stub-fast');
    assert.equal(chosenNoLevels.session.thinking, undefined);
    await assert.rejects(
      ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'stub/stub-fast', thinking: 'high' }),
      (error) => error.code === 'bad-request' && /for this model/.test(error.message),
    );

    const opened = await ws.request('sessions.open', { sessionId });
    assert.deepEqual(opened.transcript.items, []);
    assert.equal(opened.activeRun, null);

    const unnamed = await ws.request('sessions.create', { workspaceId: t.env.workspace });
    const renamed = await ws.request('sessions.rename', { sessionId: unnamed.session.id, title: 'Named before prompt' });
    assert.equal(renamed.session.title, 'Named before prompt');
    await ws.request('sessions.open', { sessionId: unnamed.session.id });
    const prompt = await ws.request('session.prompt', { sessionId: unnamed.session.id, text: 'First prompt title' });
    await ws.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    const openAfter = await ws.request('sessions.open', { sessionId: unnamed.session.id });
    assert.equal(openAfter.session.title, 'Named before prompt');
    assert.equal(openAfter.transcript.items[0].id, prompt.userItemId);
    assert.equal(openAfter.transcript.items[0].text, 'First prompt title');

    const prompt2 = await ws.request('session.prompt', { sessionId, text: 'Derived title prompt' });
    await ws.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    const list = await ws.request('sessions.list', {});
    const derived = list.sessions.find((session) => session.id === sessionId);
    assert.ok(derived);
    assert.equal(derived.title, 'Derived title prompt');
    assert.equal(derived.preview, 'Done.');
    const search = await ws.request('sessions.search', { query: 'Named before' });
    assert.equal(search.results.length, 1);
    assert.equal(search.results[0].session.id, unnamed.session.id);
    assert.equal(search.results[0].match, 'title');

    const deleted = await ws.request('sessions.delete', { sessionId });
    assert.equal(deleted.deleted, true);
    const listAfter = await ws.request('sessions.list', {});
    assert.equal(listAfter.sessions.some((session) => session.id === sessionId), false);
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('new chat creation is local, fast, and keeps the connection usable after an error', async () => {
  const t = await startTestPiHost();
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');
    const spawnsBefore = (await t.readStubLog()).filter((record) => record.event === 'spawn').length;

    const started = Date.now();
    const created = await ws.request('sessions.create', {
      workspaceId: t.env.workspace,
      title: 'Fast new chat',
    });
    const elapsed = Date.now() - started;
    assert.equal(created.session.title, 'Fast new chat');
    assert.ok(elapsed < 500, `Pi new chat took ${elapsed}ms`);
    assert.equal(
      (await t.readStubLog()).filter((record) => record.event === 'spawn').length,
      spawnsBefore,
      'creating a chat must not start a Pi child or load a model',
    );

    await assert.rejects(
      ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'nope/none' }),
      (error) => error.code === 'bad-request',
    );
    assert.equal(ws.ws.readyState, 1, 'a rejected create keeps the same WebSocket open');
    const after = await ws.request('sessions.create', { workspaceId: t.env.workspace });
    assert.equal(after.session.model, 'stub/stub-model');
    assert.equal(ws.ws.readyState, 1);
    await ws.close();
  } finally {
    await t.cleanup();
  }
});
