import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { HostError } from '../../shared/src/index.js';
import {
  connectWs,
  createDshFixture,
  encodeDshModelId,
  httpRequest,
  login,
  startDshTestHost,
  uploadFiles,
} from '../test-support/fixtures.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function openClient(server, t) {
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  return { client, hello, cookie: auth.cookie };
}

function seedHistory(fixture, sessionId, { turn = 1, rpcId = 'req_seed', text = 'Seed prompt', reply = 'Seed reply', reasoning = 'Seed think', withTool = true } = {}) {
  fixture.beginTurn(sessionId, { turn, rpcId, text });
  fixture.appendAssistant(sessionId, {
    turn,
    step: 1,
    text: reply,
    reasoning,
    toolCalls: withTool ? [{ callId: `call_${turn}`, name: 'bash', arguments: '{"cmd":"ls"}' }] : [],
  });
  if (withTool) {
    fixture.appendToolCall(sessionId, { turn, step: 1, callId: `call_${turn}`, name: 'bash', args: { cmd: 'ls' } });
    fixture.appendToolResult(sessionId, { turn, step: 1, callId: `call_${turn}`, output: `${sessionId}.txt` });
  }
  fixture.endTurn(sessionId, { turn, reason: { kind: 'completed' } });
}

test('hello advertises DSH, the model catalog and the core capability set', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { hello } = await openClient(server, t);

  assert.equal(hello.protocol, 1);
  assert.equal(hello.harness, 'dsh');
  assert.equal(hello.name, 'Test DSH');
  assert.equal(hello.version, '0.1.0');
  assert.equal(typeof hello.serverTime, 'number');
  assert.deepEqual(
    hello.models.map((model) => model.id),
    ['deepseek-official/deepseek-flash', 'deepseek-official/deepseek-pro', 'deepseek-official/deepseek-chat'],
  );
  assert.deepEqual(hello.models[0], {
    id: 'deepseek-official/deepseek-flash',
    label: 'DeepSeek Flash',
    provider: 'DeepSeek',
    supportsThinking: true,
    thinking: [
      { id: 'low', label: 'Low' },
      { id: 'medium', label: 'Medium' },
      { id: 'high', label: 'High' },
    ],
    defaultThinking: 'low',
  });
  assert.deepEqual(hello.models[1], {
    id: 'deepseek-official/deepseek-pro',
    label: 'DeepSeek Pro',
    provider: 'DeepSeek',
    supportsThinking: true,
    thinking: [
      { id: 'low', label: 'Low' },
      { id: 'high', label: 'High' },
    ],
  });
  assert.deepEqual(hello.models[2], {
    id: 'deepseek-official/deepseek-chat',
    label: 'DeepSeek Chat',
    provider: 'DeepSeek',
    supportsThinking: false,
    thinking: [],
  });
  assert.deepEqual(hello.thinking, [
    { id: 'low', label: 'Low' },
    { id: 'medium', label: 'Medium' },
    { id: 'high', label: 'High' },
  ]);
  assert.equal(hello.defaultModel, 'deepseek-official/deepseek-flash');
  assert.equal(hello.defaultThinking, 'low');
  assert.deepEqual(hello.capabilities, {
    rename: true,
    delete: false,
    pin: true,
    archive: true,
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
    sandboxPolicy: true,
    agentUpdates: true,
    fileDownload: true,
    questionCustomAnswers: true,
    autocomplete: true,
    hostCommands: true,
    agentTeams: true,
    queue: true,
    steer: true,
  });
  // The host default policy for new sessions travels on the authenticated hello.
  assert.deepEqual(hello.sandbox, {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: server.fixture.home,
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
  assert.ok(!JSON.stringify(hello).includes(server.pin));

  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.equal(info.body.harness, 'dsh');
  assert.equal(info.body.name, 'Test DSH');
  assert.equal(info.body.capabilities.sandboxPolicy, true);
  assert.equal('sandbox' in info.body, false, '/info is unauthenticated and carries no workspace paths');
  assert.equal(info.body.capabilities.delete, false);
  assert.equal(info.body.capabilities.fileDownload, true);
  assert.equal(info.body.endpoints.download, '/agentlan/v1/download');
});

test('authenticated host download streams a readable file outside workspace roots', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { cookie } = await openClient(server, t);
  const outside = await mkdtemp(path.join(os.tmpdir(), 'agentlan-dsh-download-'));
  const file = path.join(outside, 'Release résumé 2026.txt');
  const content = 'DSH host download outside workspace roots\n';
  await writeFile(file, content);
  t.after(() => rm(outside, { recursive: true, force: true }));

  const url = `${server.baseUrl}/agentlan/v1/download?path=${encodeURIComponent(file)}`;
  const unauth = await fetch(url);
  assert.equal(unauth.status, 401);
  const response = await fetch(url, { headers: { Cookie: cookie } });
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('content-type'), 'application/octet-stream');
  assert.equal(response.headers.get('content-length'), String(Buffer.byteLength(content)));
  assert.match(response.headers.get('content-disposition'), /filename\*=UTF-8''Release%20r%C3%A9sum%C3%A9%202026\.txt/);
  assert.equal(await response.text(), content);

  const directory = await fetch(
    `${server.baseUrl}/agentlan/v1/download?path=${encodeURIComponent(server.fixture.home)}`,
    { headers: { Cookie: cookie } },
  );
  assert.equal(directory.status, 400);
  assert.equal((await directory.json()).code, 'bad-request');
});

test('sessions.list sorts by activity, applies filters and paginates', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const active = await client.request('sessions.list', {});
  assert.deepEqual(active.sessions.map((session) => session.id), ['s2', 's1']);
  const s1 = active.sessions[1];
  assert.equal(s1.title, 'First chat');
  assert.equal(s1.workspaceId, server.fixture.projectA);
  assert.equal(s1.workspaceName, 'proj-a');
  assert.equal(s1.createdAt, server.fixture.baseTime);
  assert.equal(s1.updatedAt, server.fixture.baseTime + 5000);
  assert.equal(s1.pinned, false);
  assert.equal(s1.archived, false);
  assert.equal(s1.running, false);
  assert.equal(s1.pendingInteractions, 0);
  assert.equal(s1.model, encodeDshModelId('deepseek-official', 'deepseek-flash'));
  assert.equal(s1.thinking, 'low');

  const page1 = await client.request('sessions.list', { limit: 1 });
  assert.deepEqual(page1.sessions.map((session) => session.id), ['s2']);
  assert.equal(page1.nextCursor, '1');
  const page2 = await client.request('sessions.list', { limit: 1, cursor: page1.nextCursor });
  assert.deepEqual(page2.sessions.map((session) => session.id), ['s1']);
  assert.equal(page2.nextCursor, undefined);
  const beyond = await client.request('sessions.list', { limit: 1, cursor: '5' });
  assert.deepEqual(beyond.sessions, []);

  server.fixture.sessions.get('s1').pinned = true;
  server.fixture.sessions.get('s2').archived = true;
  assert.deepEqual((await client.request('sessions.list', { filter: 'pinned' })).sessions.map((session) => session.id), ['s1']);
  assert.deepEqual((await client.request('sessions.list', { filter: 'archived' })).sessions.map((session) => session.id), ['s2']);
  assert.deepEqual((await client.request('sessions.list', { filter: 'active' })).sessions.map((session) => session.id), ['s1']);
  assert.deepEqual((await client.request('sessions.list', { filter: 'all' })).sessions.map((session) => session.id), ['s2', 's1']);
  assert.deepEqual((await client.request('sessions.list', { filter: 'pinned' })).sessions[0].pinned, true);

  const badCursor = await client.sendCommand('sessions.list', { cursor: 'not-a-cursor' });
  assert.equal(badCursor.type, 'error');
  assert.equal(badCursor.code, 'bad-request');
});

test('sessions.open reuses the session info remembered by sessions.list (no second full list)', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  // DSH's fixture getSession() is implemented through listSessions(): every
  // uncached getInfo would increase this count and cost a full list in a real
  // deployment (the live 100-session host takes ~1.5 s per list).
  const listed = await client.request('sessions.list', { filter: 'all' });
  assert.ok(listed.sessions.length >= 2);
  const callsAfterList = server.fixture.calls.listSessions;

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.id, 's1');
  assert.equal(opened.session.title, 'First chat');
  assert.equal(
    server.fixture.calls.listSessions,
    callsAfterList,
    'sessions.open must use the cached session info from sessions.list',
  );

  // A cache miss still asks DSH (deep links/open before the list arrived, as
  // covered by the other open tests) and an unknown session fails not-found
  // instead of using stale info.
  const missing = await client.sendCommand('sessions.open', { sessionId: 'nope' });
  assert.equal(missing.type, 'error');
  assert.equal(missing.code, 'not-found');

  // Pin/archive/model changes made through the adapter update the remembered
  // info, so the next open sees the new state without another list.
  await client.request('sessions.pin', { sessionId: 's1', pinned: true });
  const beforePinnedOpen = server.fixture.calls.listSessions;
  const pinnedOpen = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(pinnedOpen.session.pinned, true);
  assert.equal(server.fixture.calls.listSessions, beforePinnedOpen, 'pin kept the remembered info current');
});

test('sessions.search merges title matches and DSH content hits', async (t) => {
  const fixture = await createDshFixture();
  fixture.sessions.get('s1').title = 'Deploy notes';
  // Content is searchable through DSH session events; no live notification needed before start.
  fixture.emit('s1', 'turn/start', { turn: 1 }, { notify: false });
  fixture.emit(
    's1',
    'assistant/message',
    {
      turn: 1,
      step: 1,
      message: {
        id: 'm_search_1',
        role: 'assistant',
        source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
        content: [{ type: 'text', text: 'remember the needle in the haystack for deploy' }],
      },
      stream: [],
    },
    { notify: false },
  );
  fixture.emit('s1', 'turn/end', { turn: 1, reason: { kind: 'completed' } }, { notify: false });
  fixture.emit('s2', 'turn/start', { turn: 1 }, { notify: false });
  fixture.emit(
    's2',
    'assistant/message',
    {
      turn: 1,
      step: 1,
      message: {
        id: 'm_search_2',
        role: 'assistant',
        source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
        content: [{ type: 'text', text: 'another needle in this chat' }],
      },
      stream: [],
    },
    { notify: false },
  );
  fixture.emit('s2', 'turn/end', { turn: 1, reason: { kind: 'completed' } }, { notify: false });
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const titleHit = await client.request('sessions.search', { query: 'deploy' });
  assert.equal(titleHit.results.length, 1);
  assert.equal(titleHit.results[0].match, 'title');
  assert.equal(titleHit.results[0].session.id, 's1');
  assert.equal(titleHit.results[0].snippet, 'Deploy notes');

  const contentHits = await client.request('sessions.search', { query: 'needle' });
  assert.deepEqual(contentHits.results.map((hit) => [hit.session.id, hit.match]), [
    ['s1', 'content'],
    ['s2', 'content'],
  ]);
  assert.match(contentHits.results[0].snippet, /needle/);
  assert.ok(server.fixture.calls.searchSessions.includes('needle'));

  // A query matching both the title and the content of s1 yields one result per session.
  const both = await client.request('sessions.search', { query: 'deploy' });
  assert.equal(both.results.filter((hit) => hit.session.id === 's1').length, 1);

  const limited = await client.request('sessions.search', { query: 'needle', limit: 1 });
  assert.equal(limited.results.length, 1);

  const none = await client.request('sessions.search', { query: 'zzz-not-present' });
  assert.deepEqual(none.results, []);

  const caseInsensitive = await client.request('sessions.search', { query: 'NEEDLE', limit: 1 });
  assert.equal(caseInsensitive.results.length, 1);
});

test('sessions.open returns the normalized transcript and live-follows new events', async (t) => {
  const fixture = await createDshFixture();
  seedHistory(fixture, 's1', { turn: 1, rpcId: 'req_seed', text: 'Seed prompt', reply: 'Seed reply', reasoning: 'Seed think' });
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.id, 's1');
  assert.equal(opened.session.title, 'First chat');
  assert.deepEqual(opened.pendingInteractions, []);
  assert.equal(opened.activeRun, null);
  assert.deepEqual(
    opened.transcript.items.map((item) => [item.id, item.kind, item.status]),
    [
      ['user_req_seed', 'message', 'complete'],
      ['think_1_1', 'thinking', 'complete'],
      ['asst_1_1', 'message', 'complete'],
      ['tool_call_1', 'tool', 'complete'],
    ],
  );
  assert.equal(opened.transcript.items[0].text, 'Seed prompt');
  assert.equal(opened.transcript.items[1].text, 'Seed think');
  assert.equal(opened.transcript.items[2].text, 'Seed reply');
  assert.equal(opened.transcript.items[2].model, 'deepseek-flash');
  assert.deepEqual(opened.transcript.items[3].tool, {
    callId: 'call_1',
    name: 'bash',
    input: { cmd: 'ls' },
    output: 's1.txt',
    status: 'completed',
  });

  const missing = await client.sendCommand('sessions.open', { sessionId: 'nope' });
  assert.equal(missing.type, 'error');
  assert.equal(missing.code, 'not-found');

  // Desktop-started turn 2: run lifecycle plus transcript, streaming and tool events.
  fixture.beginTurn('s1', { turn: 2, rpcId: 'req_live2', text: 'Live prompt' });
  const runStarted = await client.waitFor((message) => message.type === 'run');
  assert.equal(runStarted.runId, 'run_turn_2');
  assert.equal(runStarted.status, 'started');
  assert.equal(typeof runStarted.startedAt, 'number');
  assert.equal(runStarted.session.id, 's1');

  const transcriptEvent = await client.waitFor((message) => message.type === 'transcript');
  assert.deepEqual(transcriptEvent.items.map((item) => item.id).slice(-1), ['user_req_live2']);
  assert.equal(transcriptEvent.items.at(-1).text, 'Live prompt');

  // Streaming text delta: start frame gives turn/step, chunks carry text, commit finalizes.
  fixture.emitStream('s1', { type: 'start', attemptId: 'att_live', revision: 1, turn: 2, step: 1, startedAfterSeq: 3 });
  fixture.emitStream('s1', { type: 'chunk', attemptId: 'att_live', revision: 1, index: 0, time: fixture.baseTime + 700, chunk: { type: 'block-start', index: 0, blockType: 'text' } });
  fixture.emitStream('s1', { type: 'chunk', attemptId: 'att_live', revision: 1, index: 1, time: fixture.baseTime + 710, chunk: { type: 'text-delta', index: 0, text: 'Hel' } });
  fixture.emitStream('s1', { type: 'chunk', attemptId: 'att_live', revision: 1, index: 2, time: fixture.baseTime + 720, chunk: { type: 'text-delta', index: 0, text: 'lo' } });
  const firstAssistant = await client.waitFor((message) => message.type === 'assistant');
  assert.equal(firstAssistant.itemId, 'asst_2_1');
  assert.equal(firstAssistant.delta, 'Hel');
  assert.equal(firstAssistant.done, false);
  assert.equal(firstAssistant.item.status, 'streaming');
  const secondAssistant = await client.waitFor((message) => message.type === 'assistant');
  assert.equal(secondAssistant.delta, 'lo');
  assert.equal(secondAssistant.item.text, 'Hello');
  fixture.emitStream('s1', { type: 'end', attemptId: 'att_live', revision: 1, index: 3, outcome: { kind: 'committed', eventType: 'assistant/message', seq: 6 } });
  fixture.appendAssistant('s1', { turn: 2, step: 1, text: 'Hello', reasoning: 'Live think' });
  const committedThinking = await client.waitFor((message) => message.type === 'thinking');
  assert.equal(committedThinking.itemId, 'think_2_1');
  assert.equal(committedThinking.done, true);
  assert.equal(committedThinking.item.status, 'complete');
  const committedAssistant = await client.waitFor((message) => message.type === 'assistant' && message.done === true);
  assert.equal(committedAssistant.itemId, 'asst_2_1');
  assert.equal(committedAssistant.item.text, 'Hello');
  assert.equal(committedAssistant.delta, '');

  fixture.appendToolCall('s1', { turn: 2, step: 1, callId: 'call_live', name: 'fs_read', args: { path: 'a.txt' } });
  const toolStarted = await client.waitFor((message) => message.type === 'tool' && message.itemId === 'tool_call_live');
  assert.equal(toolStarted.done, false);
  assert.equal(toolStarted.item.tool.status, 'running');
  fixture.appendToolResult('s1', { turn: 2, step: 1, callId: 'call_live', output: 'file content' });
  const toolDone = await client.waitFor((message) => message.type === 'tool' && message.itemId === 'tool_call_live' && message.done === true);
  assert.equal(toolDone.item.tool.status, 'completed');
  assert.equal(toolDone.item.text, 'file content');
  assert.equal(toolDone.delta, 'file content');

  fixture.endTurn('s1', { turn: 2, reason: { kind: 'completed' } });
  const runFinished = await client.waitFor((message) => message.type === 'run' && message.status === 'finished');
  assert.equal(runFinished.runId, 'run_turn_2');
  assert.equal(typeof runFinished.endedAt, 'number');

  // Re-open shows the same normalized items built from the durable log.
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(
    reopened.transcript.items.map((item) => item.id),
    ['user_req_seed', 'think_1_1', 'asst_1_1', 'tool_call_1', 'user_req_live2', 'think_2_1', 'asst_2_1', 'tool_call_live'],
  );
  assert.equal(reopened.activeRun, null);
});

test('turn/end settles the DSH summary even when agent/status idle arrives later', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.list', {});
  await client.request('sessions.open', { sessionId: 's1' });

  // DSH starts the turn and reports the agent running. The durable turn/end is
  // processed before the delayed agent/status idle updates the cached row.
  server.fixture.beginTurn('s1', { turn: 2, text: 'Team wake-up' });
  const started = await client.waitFor(
    (message) => message.type === 'run' && message.runId === 'run_turn_2' && message.status === 'started',
  );
  assert.equal(started.session.running, true);

  server.fixture.emit('s1', 'turn/end', { turn: 2, reason: { kind: 'completed' } });
  const finished = await client.waitFor(
    (message) => message.type === 'run' && message.runId === 'run_turn_2' && message.status === 'finished',
  );
  assert.equal(finished.session.running, false, 'terminal run summary must not carry stale running=true');
  const updated = await client.waitFor(
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.running === false,
    1000,
  );
  assert.equal(updated.session.running, false);

  // Even while the delayed idle status still leaves row.running/live isRunning
  // true, list/open report the settled session and activeRun stays null.
  assert.equal(server.fixture.sessions.get('s1').running, true);
  const listed = await client.request('sessions.list', {});
  assert.equal(listed.sessions.find((session) => session.id === 's1').running, false);
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.running, false);
  assert.equal(opened.activeRun, null);

  // The delayed agent/status idle must not rekindle Running or create a run.
  server.fixture.setRunning('s1', false);
  await sleep(50);
  const after = await client.request('sessions.list', {});
  assert.equal(after.sessions.find((session) => session.id === 's1').running, false);
  assert.equal((await client.request('sessions.open', { sessionId: 's1' })).activeRun, null);
});

test('an idle agent/status settles list and activeRun before turn/end arrives', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.list', {});
  await client.request('sessions.open', { sessionId: 's1' });

  server.fixture.beginTurn('s1', { turn: 2, text: 'Idle status first' });
  const started = await client.waitFor(
    (message) => message.type === 'run' && message.runId === 'run_turn_2' && message.status === 'started',
  );
  assert.equal(started.session.running, true);

  // DSH's live agent reports idle; the durable turn/end is still in flight.
  server.fixture.setRunning('s1', false);
  const updated = await client.waitFor(
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.running === false,
    1000,
  );
  assert.equal(updated.session.running, false);
  const listed = await client.request('sessions.list', {});
  assert.equal(listed.sessions.find((session) => session.id === 's1').running, false);
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.running, false);
  assert.equal(opened.activeRun, null, 'an idle agent must not be reported as an active run');

  // The terminal turn/end still arrives with a settled summary.
  server.fixture.emit('s1', 'turn/end', { turn: 2, reason: { kind: 'completed' } });
  const finished = await client.waitFor(
    (message) => message.type === 'run' && message.runId === 'run_turn_2' && message.status === 'finished',
  );
  assert.equal(finished.session.running, false);
});

test('sessions.open and sessions.list use live status instead of a durable open turn', async (t) => {
  const fixture = await createDshFixture();
  // s1: history-only/unclean stop (turn/start with no turn/end). Its list row
  // still says running=true (stale cache), but DSH's live agent is idle.
  fixture.beginTurn('s1', { turn: 2, text: 'Interrupted history' });
  fixture.sessions.get('s1').running = true;
  // s2: same durable shape, but DSH's live agent is actually running.
  fixture.beginTurn('s2', { turn: 2, text: 'Live history' });
  fixture.sessions.get('s2').running = true;
  const originalIsRunning = fixture.services.isRunning.bind(fixture.services);
  fixture.services.isRunning = (sessionId) => sessionId === 's2';
  t.after(() => {
    fixture.services.isRunning = originalIsRunning;
  });

  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  assert.equal(fixture.sessions.get('s1').running, true, 'list row is stale true while the live agent is idle');
  const historyOnly = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(historyOnly.activeRun, null, 'a durable open turn alone must not create a phantom run');
  assert.equal(historyOnly.session.running, false);

  const live = await client.request('sessions.open', { sessionId: 's2' });
  assert.equal(live.activeRun.runId, 'run_turn_2');
  assert.equal(live.session.running, true);

  const listed = await client.request('sessions.list', {});
  assert.equal(listed.sessions.find((session) => session.id === 's1').running, false);
  assert.equal(listed.sessions.find((session) => session.id === 's2').running, true);
  // Reconnect/history reopen of the settled session stays settled.
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(reopened.activeRun, null);
  assert.equal(reopened.session.running, false);
});

test('session.prompt starts a run, rejects busy prompts, publishes user items and stops', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const alert = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });
  const watch = await alert.client.request('alerts.watch', { enabled: true });
  assert.deepEqual(watch, { watching: true, pending: [], activeRuns: [] });

  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'Hello DSH' });
  assert.equal(prompted.sessionId, 's1');
  assert.match(prompted.runId, /^run_req_[A-Za-z0-9_-]+$/);
  const requestId = prompted.runId.slice('run_'.length);
  assert.equal(prompted.userItemId, `user_${requestId}`);
  assert.equal(server.fixture.calls.prompt.length, 1);
  assert.equal(server.fixture.calls.prompt[0].requestId, requestId);
  assert.deepEqual(server.fixture.calls.prompt[0].content, [{ type: 'text', text: 'Hello DSH' }]);

  const started = await client.waitFor((message) => message.type === 'run' && message.status === 'started');
  assert.equal(started.runId, prompted.runId);
  // Alert subscribers only get terminal runs; run started is not an alert event.
  await sleep(30);
  assert.equal(alert.client.pending(), 0);

  const busy = await client.sendCommand('session.prompt', { sessionId: 's1', text: 'Too soon' });
  assert.equal(busy.type, 'error');
  assert.equal(busy.code, 'busy');
  assert.equal(busy.message, 'The chat is already working.');

  // The snapshot reports the active run for reconnect resync.
  const snapshot = await alert.client.request('alerts.watch', { enabled: true });
  assert.equal(snapshot.activeRuns.length, 1);
  assert.equal(snapshot.activeRuns[0].runId, prompted.runId);
  assert.equal(snapshot.activeRuns[0].session.title, 'First chat');
  assert.deepEqual(snapshot.pending, []);

  // DSH claims the prompt at the next turn: the user item uses the prompt request id.
  server.fixture.beginTurn('s1', { turn: 1, rpcId: requestId, text: 'Hello DSH' });
  const userTranscript = await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId));
  assert.equal(userTranscript.items.find((item) => item.id === prompted.userItemId).text, 'Hello DSH');
  await sleep(30);
  assert.equal(alert.client.pending(), 0);

  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'Hi, I am DSH.' });
  const assistant = await client.waitFor((message) => message.type === 'assistant' && message.done === true);
  assert.equal(assistant.itemId, 'asst_1_1');
  assert.equal(assistant.item.text, 'Hi, I am DSH.');
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  const finished = await client.waitFor((message) => message.type === 'run' && message.status === 'finished');
  assert.equal(finished.runId, prompted.runId);
  const alertFinished = await alert.client.waitFor((message) => message.type === 'run' && message.status === 'finished');
  assert.equal(alertFinished.runId, prompted.runId);
  assert.equal(alertFinished.session.title, 'First chat');

  const afterFinish = await alert.client.request('alerts.watch', { enabled: true });
  assert.deepEqual(afterFinish.activeRuns, []);

  // A second run can start after the first finished; Stop cancels it.
  const second = await client.request('session.prompt', { sessionId: 's1', text: 'Second prompt' });
  assert.notEqual(second.runId, prompted.runId);
  const secondRequestId = second.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.status === 'started' && message.runId === second.runId);
  server.fixture.beginTurn('s1', { turn: 2, rpcId: secondRequestId, text: 'Second prompt' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === second.userItemId));
  const stopped = await client.request('session.stop', { sessionId: 's1' });
  assert.deepEqual(stopped, { sessionId: 's1', stopped: true, runId: second.runId });
  assert.deepEqual(server.fixture.calls.cancel, ['s1']);
  server.fixture.endTurn('s1', { turn: 2, reason: { kind: 'aborted', reason: { kind: 'user' } } });
  const stoppedRun = await client.waitFor((message) => message.type === 'run' && message.status === 'stopped');
  assert.equal(stoppedRun.runId, second.runId);
  const alertStopped = await alert.client.waitFor((message) => message.type === 'run' && message.status === 'stopped');
  assert.equal(alertStopped.runId, second.runId);

  // Stop is idempotent when nothing runs.
  const idleStop = await client.request('session.stop', { sessionId: 's1' });
  assert.deepEqual(idleStop, { sessionId: 's1', stopped: false });
  const unknownStop = await client.sendCommand('session.stop', { sessionId: 'missing' });
  assert.equal(unknownStop.code, 'not-found');
  const unknownPrompt = await client.sendCommand('session.prompt', { sessionId: 'missing', text: 'x' });
  assert.equal(unknownPrompt.code, 'not-found');

  const editPrompt = await client.sendCommand('session.prompt', { sessionId: 's1', text: 'x', editOf: 'user_1' });
  assert.equal(editPrompt.code, 'not-supported');
  assert.equal(editPrompt.message, 'Not supported yet: editing messages.');
  const retryPrompt = await client.sendCommand('session.prompt', { sessionId: 's1', retryOf: 'asst_1_1' });
  assert.equal(retryPrompt.code, 'not-supported');
  assert.equal(retryPrompt.message, 'Not supported yet: retrying messages.');
});

test('session.prompt queue/steer follow-ups keep the active run and publish durable user items; stop discards pending input', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const first = await client.request('session.prompt', { sessionId: 's1', text: 'Opening prompt' });
  const firstRequestId = first.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === first.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 1, rpcId: firstRequestId, text: 'Opening prompt' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === first.userItemId));

  // Queue while running: accepted into DSH's next-turn inbox, active run kept.
  const queued = await client.request('session.prompt', { sessionId: 's1', text: 'After this reply', delivery: 'queue' });
  assert.equal(queued.sessionId, 's1');
  assert.equal(queued.runId, first.runId);
  assert.equal(queued.queued, true);
  assert.equal(queued.delivery, 'queue');
  assert.match(queued.userItemId, /^user_req_/);
  const queueCall = server.fixture.calls.prompt.at(-1);
  assert.equal(queueCall.mode, 'queue');
  assert.deepEqual(queueCall.content, [{ type: 'text', text: 'After this reply' }]);
  assert.deepEqual(server.fixture.inbox('s1').nextTurn.map((entry) => entry.requestId), [queued.userItemId.slice('user_'.length)]);

  // No optimistic transcript item or new AgentLAN run at acceptance.
  await sleep(30);
  const afterQueue = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(afterQueue.activeRun.runId, first.runId);
  assert.equal(afterQueue.transcript.items.some((item) => item.id === queued.userItemId), false);
  assert.equal(client.allMessages().filter((message) => message.type === 'run' && message.status === 'started').length, 1);

  // Steer while running: accepted into DSH's next-step inbox for the same turn.
  const steered = await client.request('session.prompt', { sessionId: 's1', text: 'Change course', delivery: 'steer' });
  assert.equal(steered.runId, first.runId);
  assert.equal(steered.queued, true);
  assert.equal(steered.delivery, 'steer');
  assert.equal(server.fixture.calls.prompt.at(-1).mode, 'steer');
  assert.deepEqual(server.fixture.inbox('s1').nextStep.map((entry) => entry.requestId), [steered.userItemId.slice('user_'.length)]);

  server.fixture.deliverFollowUp('s1', { mode: 'steer', turn: 1 });
  const steerTranscript = await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === steered.userItemId),
  );
  const steerItem = steerTranscript.items.find((item) => item.id === steered.userItemId);
  assert.equal(steerItem.text, 'Change course');
  assert.equal(steerItem.role, 'user');
  assert.equal(steerItem.kind, 'message');
  assert.equal(steerItem.runId, first.runId);

  // Finish the turn, then let DSH admit the queued follow-up as turn 2. It
  // starts a new AgentLAN run at turn/start and carries the returned id.
  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'First answer.' });
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.runId === first.runId && message.status === 'finished');

  server.fixture.deliverFollowUp('s1', { mode: 'queue' });
  const secondStarted = await client.waitFor(
    (message) => message.type === 'run' && message.status === 'started' && message.runId === 'run_turn_2',
  );
  assert.equal(secondStarted.runId, 'run_turn_2');
  const queueTranscript = await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === queued.userItemId),
  );
  const queuedItem = queueTranscript.items.find((item) => item.id === queued.userItemId);
  assert.equal(queuedItem.text, 'After this reply');
  assert.equal(queuedItem.runId, 'run_turn_2');

  // Stop discards every pending follow-up accepted for the session.
  const pendingQueue = await client.request('session.prompt', { sessionId: 's1', text: 'Discard queue', delivery: 'queue' });
  const pendingSteer = await client.request('session.prompt', { sessionId: 's1', text: 'Discard steer', delivery: 'steer' });
  assert.equal(pendingQueue.queued, true);
  assert.equal(pendingSteer.queued, true);
  assert.equal(server.fixture.inbox('s1').nextTurn.length, 1);
  assert.equal(server.fixture.inbox('s1').nextStep.length, 1);
  const stopped = await client.request('session.stop', { sessionId: 's1' });
  assert.deepEqual(stopped, { sessionId: 's1', stopped: true, runId: 'run_turn_2' });
  assert.deepEqual(server.fixture.inbox('s1'), { nextTurn: [], nextStep: [] });
  server.fixture.endTurn('s1', { turn: 2, reason: { kind: 'aborted', reason: { kind: 'user' } } });
  await client.waitFor((message) => message.type === 'run' && message.runId === 'run_turn_2' && message.status === 'stopped');
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(
    reopened.transcript.items.some((item) => item.id === pendingQueue.userItemId || item.id === pendingSteer.userItemId),
    false,
  );
});

test('session.stop clears pending DSH inbox input for an idle agent and reports stopped:false', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  // A live but idle DSH agent with pending inbox input and no AgentLAN run.
  server.fixture.setRunning('s1', true);
  const idlePending = await client.request('session.prompt', { sessionId: 's1', text: 'Idle pending', delivery: 'queue' });
  assert.equal(idlePending.queued, true);
  assert.equal(idlePending.runId, '');
  assert.equal(server.fixture.inbox('s1').nextTurn.length, 1);
  server.fixture.setRunning('s1', false);
  const idleStop = await client.request('session.stop', { sessionId: 's1' });
  assert.deepEqual(idleStop, { sessionId: 's1', stopped: false });
  assert.deepEqual(server.fixture.inbox('s1'), { nextTurn: [], nextStep: [] });
});

test('rename, pin and archive update sessions and publish session events to open chats', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const renamed = await client.request('sessions.rename', { sessionId: 's1', title: 'Renamed chat' });
  assert.equal(renamed.session.id, 's1');
  assert.equal(renamed.session.title, 'Renamed chat');
  assert.deepEqual(server.fixture.calls.renameSession, [{ sessionId: 's1', title: 'Renamed chat' }]);
  const updated = await client.waitFor((message) => message.type === 'session' && message.action === 'updated');
  assert.equal(updated.sessionId, 's1');
  assert.equal(updated.session.title, 'Renamed chat');

  const renameMissing = await client.sendCommand('sessions.rename', { sessionId: 'missing', title: 'x' });
  assert.equal(renameMissing.code, 'not-found');

  const pinned = await client.request('sessions.pin', { sessionId: 's1', pinned: true });
  assert.equal(pinned.session.pinned, true);
  assert.equal((await client.waitFor((message) => message.type === 'session' && message.action === 'updated')).session.pinned, true);
  const unpinned = await client.request('sessions.pin', { sessionId: 's1', pinned: false });
  assert.equal(unpinned.session.pinned, false);
  await client.waitFor((message) => message.type === 'session' && message.action === 'updated');

  await client.request('sessions.pin', { sessionId: 's1', pinned: true });
  await client.waitFor((message) => message.type === 'session' && message.action === 'updated');
  const archived = await client.request('sessions.archive', { sessionId: 's1', archived: true });
  assert.equal(archived.session.archived, true);
  assert.equal(archived.session.pinned, false);
  await client.waitFor((message) => message.type === 'session' && message.action === 'updated');
  const restored = await client.request('sessions.archive', { sessionId: 's1', archived: false });
  assert.equal(restored.session.archived, false);
  await client.waitFor((message) => message.type === 'session' && message.action === 'updated');

  // Pinning an archived chat is rejected by the workspace registry.
  await client.request('sessions.archive', { sessionId: 's2', archived: true });
  const pinArchived = await client.sendCommand('sessions.pin', { sessionId: 's2', pinned: true });
  assert.equal(pinArchived.type, 'error');
  assert.equal(pinArchived.code, 'bad-request');
  assert.match(pinArchived.message, /Archived chats cannot be pinned/);

  const archiveMissing = await client.sendCommand('sessions.archive', { sessionId: 'missing', archived: true });
  assert.equal(archiveMissing.code, 'not-found');

  // Delete is not offered by DSH host services.
  const deleted = await client.sendCommand('sessions.delete', { sessionId: 's1' });
  assert.equal(deleted.type, 'error');
  assert.equal(deleted.code, 'not-supported');
  assert.equal(deleted.message, 'Not supported yet: deleting chats.');
});

test('model and thinking selection use per-model DSH levels and keep valid pairs', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const proId = encodeDshModelId('deepseek-official', 'deepseek-pro');
  const chatId = encodeDshModelId('deepseek-official', 'deepseek-chat');
  await client.request('sessions.open', { sessionId: 's1' });

  // Flash has low/medium/high (default low); s1 starts at flash/low.
  const switched = await client.request('session.setModel', { sessionId: 's1', model: proId });
  assert.equal(switched.session.model, proId);
  // Pro has low/high: the current low stays valid and is kept.
  assert.equal(switched.session.thinking, 'low');
  assert.deepEqual(server.fixture.calls.selectModel.at(-1), {
    sessionId: 's1',
    provider: 'deepseek-official',
    model: 'deepseek-pro',
    reasoningEffort: 'low',
  });

  const thinking = await client.request('session.setThinking', { sessionId: 's1', thinking: 'high' });
  assert.equal(thinking.session.model, proId);
  assert.equal(thinking.session.thinking, 'high');
  assert.equal(server.fixture.calls.selectModel.at(-1).reasoningEffort, 'high');
  assert.equal(server.fixture.sessions.get('s1').selectedModel.model, 'deepseek-pro');
  assert.equal(server.fixture.sessions.get('s1').selectedModel.reasoningEffort, 'high');

  // medium is a valid union level (flash) but not valid for pro.
  const unsupportedEffort = await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: 'medium' });
  assert.equal(unsupportedEffort.type, 'error');
  assert.equal(unsupportedEffort.code, 'bad-request');
  assert.match(unsupportedEffort.message, /Unknown thinking level for this model: medium/);
  const unknownEffort = await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: 'ultra' });
  assert.equal(unknownEffort.code, 'bad-request');
  assert.match(unknownEffort.message, /Unknown thinking level: ultra/);

  const unknownModel = await client.sendCommand('session.setModel', { sessionId: 's1', model: 'nope/nope' });
  assert.equal(unknownModel.code, 'bad-request');
  assert.match(unknownModel.message, /Unknown model: nope\/nope/);
  const missingSession = await client.sendCommand('session.setModel', { sessionId: 'missing', model: flashId });
  assert.equal(missingSession.code, 'not-found');

  // Returning to flash keeps high because flash supports it.
  const back = await client.request('session.setModel', { sessionId: 's1', model: flashId });
  assert.equal(back.session.model, flashId);
  assert.equal(back.session.thinking, 'high');
  assert.equal(server.fixture.calls.selectModel.at(-1).reasoningEffort, 'high');

  // The chat model has no levels: thinking is omitted and setting one is rejected.
  const chat = await client.request('session.setModel', { sessionId: 's1', model: chatId });
  assert.equal(chat.session.model, chatId);
  assert.equal(chat.session.thinking, undefined);
  assert.equal(server.fixture.calls.selectModel.at(-1).reasoningEffort, undefined);
  const chatThinking = await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: 'high' });
  assert.equal(chatThinking.type, 'error');
  assert.equal(chatThinking.code, 'bad-request');
  assert.match(chatThinking.message, /Unknown thinking level for this model: high/);

  // From a model with no levels, flash falls back to its defaultThinking (low).
  const fromNoLevels = await client.request('session.setModel', { sessionId: 's1', model: flashId });
  assert.equal(fromNoLevels.session.model, flashId);
  assert.equal(fromNoLevels.session.thinking, 'low');

  const listed = await client.request('sessions.list', {});
  const summary = listed.sessions.find((session) => session.id === 's1');
  assert.equal(summary.model, flashId);
  assert.equal(summary.thinking, 'low');
});

test('setModel and sessions.create normalize model-specific thinking without invalid pairs', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const proId = encodeDshModelId('deepseek-official', 'deepseek-pro');
  const chatId = encodeDshModelId('deepseek-official', 'deepseek-chat');
  await client.request('sessions.open', { sessionId: 's1' });

  // medium is valid on flash; switching to pro (levels low/high, no default)
  // falls back to pro's first level, low.
  await client.request('session.setThinking', { sessionId: 's1', thinking: 'medium' });
  const fallbackFirst = await client.request('session.setModel', { sessionId: 's1', model: proId });
  assert.equal(fallbackFirst.session.model, proId);
  assert.equal(fallbackFirst.session.thinking, 'low');
  assert.equal(server.fixture.calls.selectModel.at(-1).reasoningEffort, 'low');

  // Flash's defaultThinking is used when the current level is absent.
  const fresh = await client.request('sessions.create', { workspaceId: server.fixture.projectA, model: flashId });
  assert.equal(fresh.session.model, flashId);
  assert.equal(fresh.session.thinking, 'low');
  assert.deepEqual(server.fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-flash',
    reasoningEffort: 'low',
  });

  // An explicit model without thinking uses that model's own default. Pro has
  // no reasoning.defaultEffort, so DSH keeps its provider default: no explicit
  // effort is sent and the summary carries no level (never the first level).
  const proDefault = await client.request('sessions.create', { workspaceId: server.fixture.projectA, model: proId });
  assert.equal(proDefault.session.model, proId);
  assert.equal(proDefault.session.thinking, undefined);
  assert.deepEqual(server.fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-pro',
  });
  const proHigh = await client.request('sessions.create', {
    workspaceId: server.fixture.projectA,
    model: proId,
    thinking: 'high',
  });
  assert.equal(proHigh.session.model, proId);
  assert.equal(proHigh.session.thinking, 'high');

  // A model with no levels never gets thinking, and invalid model pairs fail.
  const noLevels = await client.request('sessions.create', { workspaceId: server.fixture.projectA, model: chatId });
  assert.equal(noLevels.session.model, chatId);
  assert.equal(noLevels.session.thinking, undefined);
  assert.deepEqual(server.fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-chat',
  });
  const badPair = await client.sendCommand('sessions.create', {
    workspaceId: server.fixture.projectA,
    model: chatId,
    thinking: 'high',
  });
  assert.equal(badPair.code, 'bad-request');
  assert.match(badPair.message, /Unknown thinking level for this model: high/);
  const wrongModelLevel = await client.sendCommand('sessions.create', {
    workspaceId: server.fixture.projectA,
    model: proId,
    thinking: 'medium',
  });
  assert.equal(wrongModelLevel.code, 'bad-request');
  assert.match(wrongModelLevel.message, /Unknown thinking level for this model: medium/);

  // The host never exposes an invalid stored pair in a session summary.
  const stale = server.fixture.sessions.get('s1');
  stale.selectedModel = { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'medium' };
  const listed = await client.request('sessions.list', {});
  const summary = listed.sessions.find((session) => session.id === 's1');
  assert.equal(summary.model, proId);
  assert.equal(summary.thinking, 'low');
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.thinking, 'low');
});

test('workspace.list and workspace.browse stay inside allowed roots', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await writeFile(path.join(server.fixture.home, 'note.txt'), 'not a folder');

  const listed = await client.request('workspace.list', {});
  assert.deepEqual(listed.workspaces, [
    { id: server.fixture.projectA, name: 'proj-a', path: server.fixture.projectA, known: true, exists: true },
    { id: server.fixture.projectB, name: 'proj-b', path: server.fixture.projectB, known: true, exists: true },
  ]);

  const root = await client.request('workspace.browse', {});
  assert.equal(root.path, server.fixture.home);
  assert.equal(root.parent, null);
  assert.deepEqual(root.entries, [
    { name: 'proj-a', path: server.fixture.projectA, isDirectory: true },
    { name: 'proj-b', path: server.fixture.projectB, isDirectory: true },
  ]);
  assert.equal(root.truncated, undefined);

  const project = await client.request('workspace.browse', { path: server.fixture.projectA });
  assert.equal(project.path, server.fixture.projectA);
  assert.equal(project.parent, server.fixture.home);
  assert.deepEqual(project.entries, [{ name: 'nested', path: path.join(server.fixture.projectA, 'nested'), isDirectory: true }]);

  const nested = await client.request('workspace.browse', { path: path.join(server.fixture.projectA, 'nested') });
  assert.equal(nested.path, path.join(server.fixture.projectA, 'nested'));
  assert.equal(nested.parent, server.fixture.projectA);
  assert.deepEqual(nested.entries, []);

  const tilde = await client.request('workspace.browse', { path: '~/proj-b' });
  assert.equal(tilde.path, server.fixture.projectB);
  assert.equal(tilde.parent, server.fixture.home);

  for (const badPath of [os.tmpdir(), path.dirname(server.fixture.home), path.join(server.fixture.home, '..', 'elsewhere')]) {
    const outside = await client.sendCommand('workspace.browse', { path: badPath });
    assert.equal(outside.type, 'error', badPath);
    assert.equal(outside.code, 'workspace-invalid', badPath);
  }
  const missing = await client.sendCommand('workspace.browse', { path: path.join(server.fixture.home, 'missing') });
  assert.equal(missing.code, 'not-found');
  const file = await client.sendCommand('workspace.browse', { path: path.join(server.fixture.home, 'note.txt') });
  assert.equal(file.code, 'workspace-invalid');
});

test('sessions.create resolves the workspace, applies title and selection, and rejects invalid folders', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const proId = encodeDshModelId('deepseek-official', 'deepseek-pro');

  const deepPath = path.join(server.fixture.projectB, 'deep');
  const created = await client.request('sessions.create', {
    workspaceId: deepPath,
    title: 'Brand new chat',
    model: proId,
    thinking: 'high',
  });
  assert.equal(created.session.title, 'Brand new chat');
  assert.equal(created.session.workspaceId, deepPath);
  assert.equal(created.session.workspaceName, 'deep');
  assert.equal(created.session.model, proId);
  assert.equal(created.session.thinking, 'high');
  assert.equal(created.session.pinned, false);
  assert.equal(created.session.archived, false);
  const createCall = server.fixture.calls.createSession.at(-1);
  assert.match(createCall.workspaceId, /^ws_\d+$/);
  assert.deepEqual(createCall.selection, { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'high' });
  assert.deepEqual(server.fixture.calls.renameSession.at(-1), { sessionId: created.session.id, title: 'Brand new chat' });
  // The chosen folder is now a known DSH workspace.
  const listed = await client.request('workspace.list', {});
  assert.ok(listed.workspaces.some((workspace) => workspace.path === deepPath && workspace.name === 'deep'));

  // A folder outside the allowed roots is rejected and no DSH workspace is created.
  const outsideDir = await mkdtemp(path.join(os.tmpdir(), 'agentlan-dsh-outside-'));
  t.after(() => rm(outsideDir, { recursive: true, force: true }));
  const rejectedOutside = await client.sendCommand('sessions.create', { workspaceId: outsideDir });
  assert.equal(rejectedOutside.type, 'error');
  assert.equal(rejectedOutside.code, 'workspace-invalid');

  const missing = await client.sendCommand('sessions.create', { workspaceId: path.join(server.fixture.home, 'does-not-exist') });
  assert.equal(missing.code, 'not-found');
  const file = await writeFile(path.join(server.fixture.home, 'plain.txt'), 'x').then(() =>
    client.sendCommand('sessions.create', { workspaceId: path.join(server.fixture.home, 'plain.txt') }),
  );
  assert.equal(file.code, 'workspace-invalid');

  const badModel = await client.sendCommand('sessions.create', { workspaceId: server.fixture.projectA, model: 'nope/nope' });
  assert.equal(badModel.code, 'bad-request');
  const badThinking = await client.sendCommand('sessions.create', { workspaceId: server.fixture.projectA, model: proId, thinking: 'medium' });
  assert.equal(badThinking.code, 'bad-request');
  const noWorkspace = await client.sendCommand('sessions.create', {});
  assert.equal(noWorkspace.code, 'bad-request');
  const flashDefault = await client.request('sessions.create', { workspaceId: server.fixture.projectA });
  assert.equal(flashDefault.session.title, '');
  assert.equal(flashDefault.session.model, flashId);
  assert.equal(flashDefault.session.thinking, 'low');
  // No model/thinking params: the host passes no selection and lets DSH create
  // the chat from its own agentDefaultModel default (exactly like DSH's web).
  assert.equal(server.fixture.calls.createSession.at(-1).selection, null);
  assert.equal(server.fixture.calls.selectModel.length, 0);
});

test('new chats follow the DSH default selection instead of the model default or a previous chat', async (t) => {
  const fixture = await createDshFixture();
  const catalog = fixture.getModelCatalog();
  // DSH's saved default is deepseek-flash at high; the model's own default is low.
  catalog.default = { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'high' };
  fixture.setModelCatalog(catalog);
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const proId = encodeDshModelId('deepseek-official', 'deepseek-pro');

  // hello advertises the saved agent default; the model entry keeps its own default.
  assert.equal(hello.defaultModel, flashId);
  assert.equal(hello.defaultThinking, 'high');
  assert.equal(hello.models.find((model) => model.id === flashId).defaultThinking, 'low');

  const first = await client.request('sessions.create', { workspaceId: fixture.projectA });
  assert.equal(first.session.model, flashId);
  assert.equal(first.session.thinking, 'high');
  assert.equal(fixture.calls.createSession.at(-1).selection, null);

  // A chat created with an explicit model and level never becomes the next new chat's default.
  const explicit = await client.request('sessions.create', {
    workspaceId: fixture.projectA,
    model: proId,
    thinking: 'high',
  });
  assert.equal(explicit.session.model, proId);
  assert.equal(explicit.session.thinking, 'high');
  const second = await client.request('sessions.create', { workspaceId: fixture.projectA });
  assert.equal(second.session.model, flashId);
  assert.equal(second.session.thinking, 'high');
  assert.equal(fixture.calls.createSession.at(-1).selection, null);
});

test('stale DSH default efforts and provider-default or no-level models normalize new-chat thinking', async (t) => {
  const fixture = await createDshFixture();
  const catalog = fixture.getModelCatalog();
  // The saved default effort is no longer one of flash's levels.
  catalog.default = { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'ultra' };
  fixture.setModelCatalog(catalog);
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const proId = encodeDshModelId('deepseek-official', 'deepseek-pro');
  const chatId = encodeDshModelId('deepseek-official', 'deepseek-chat');

  // A stale effort normalizes to the model's own default instead of leaking.
  const normalized = await client.request('sessions.create', { workspaceId: fixture.projectA });
  assert.equal(normalized.session.model, flashId);
  assert.equal(normalized.session.thinking, 'low');
  assert.deepEqual(fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-flash',
    reasoningEffort: 'low',
  });

  // Catalog change to a model with no reasoning.defaultEffort: DSH's provider
  // default is kept (no explicit effort) and the summary omits thinking.
  const proCatalog = fixture.getModelCatalog();
  proCatalog.default = { provider: 'deepseek-official', model: 'deepseek-pro' };
  fixture.setModelCatalog(proCatalog);
  fixture.emitCatalogChanged();
  const proEvent = await client.waitFor((message) => message.type === 'catalog' && message.defaultModel === proId, 2000);
  assert.equal(proEvent.defaultThinking, undefined);
  const providerDefault = await client.request('sessions.create', { workspaceId: fixture.projectA });
  assert.equal(providerDefault.session.model, proId);
  assert.equal(providerDefault.session.thinking, undefined);
  assert.equal(fixture.calls.createSession.at(-1).selection, null);

  // Catalog change to a model with no thinking levels: no default level exists
  // and an otherwise invalid saved effort is dropped.
  const chatCatalog = fixture.getModelCatalog();
  chatCatalog.default = { provider: 'deepseek-official', model: 'deepseek-chat', reasoningEffort: 'high' };
  fixture.setModelCatalog(chatCatalog);
  fixture.emitCatalogChanged();
  const chatEvent = await client.waitFor((message) => message.type === 'catalog' && message.defaultModel === chatId, 2000);
  assert.equal(chatEvent.defaultThinking, undefined);
  const noLevels = await client.request('sessions.create', { workspaceId: fixture.projectA });
  assert.equal(noLevels.session.model, chatId);
  assert.equal(noLevels.session.thinking, undefined);
  assert.deepEqual(fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-chat',
  });
});

test('sessions.create builds the new-chat summary without a full session list', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const originalList = server.fixture.services.listSessions.bind(server.fixture.services);
  const listBefore = server.fixture.calls.listSessions;
  server.fixture.services.listSessions = async (...args) => {
    await sleep(800);
    return originalList(...args);
  };
  t.after(() => {
    server.fixture.services.listSessions = originalList;
  });

  const started = Date.now();
  const created = await client.request('sessions.create', { workspaceId: server.fixture.projectA });
  const elapsed = Date.now() - started;
  assert.equal(created.session.model, flashId);
  assert.equal(created.session.thinking, 'low');
  assert.ok(elapsed < 400, `sessions.create waited ${elapsed}ms on the slow session list`);
  assert.equal(server.fixture.calls.listSessions, listBefore, 'sessions.create must not call listSessions');

  // A selection event for a session the helper has not cached also skips the
  // full session-list lookup (the next list/open will read the actual state).
  server.fixture.emit('s1', 'model/selection', {
    provider: 'deepseek-official',
    model: 'deepseek-pro',
    reasoningEffort: 'high',
  });
  await sleep(60);
  assert.equal(server.fixture.calls.listSessions, listBefore);
});

test('new chats stay connected through slow DSH creates and recover from a failed create', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const originalCreate = server.fixture.services.createSession.bind(server.fixture.services);
  t.after(() => {
    server.fixture.services.createSession = originalCreate;
  });

  server.fixture.services.createSession = async (args) => {
    await sleep(500);
    return originalCreate(args);
  };
  const started = Date.now();
  const created = await client.request('sessions.create', {
    workspaceId: server.fixture.projectA,
    title: 'Slow but fine',
  });
  assert.ok(Date.now() - started >= 400);
  assert.equal(created.session.title, 'Slow but fine');
  assert.equal(client.ws.readyState, 1, 'the WebSocket stays open after a slow create');

  // A create that fails after the wait must return a clear error envelope and
  // leave the same connection usable for the next new chat.
  server.fixture.services.createSession = async () => {
    await sleep(100);
    throw new HostError('bad-request', 'DSH session creation failed for the test.');
  };
  const failed = await client.sendCommand('sessions.create', { workspaceId: server.fixture.projectA });
  assert.equal(failed.type, 'error');
  assert.equal(failed.code, 'bad-request');
  assert.match(failed.message, /DSH session creation failed for the test/);
  assert.equal(client.ws.readyState, 1);

  server.fixture.services.createSession = originalCreate;
  const after = await client.request('sessions.create', { workspaceId: server.fixture.projectA });
  assert.match(after.session.id, /^s_\d+$/);
  assert.equal(client.ws.readyState, 1);
});

test('sessions.create returns busy when DSH creation stalls while the host stays responsive', async (t) => {
  const server = await startDshTestHost({ config: { sessionCreateTimeoutMs: 150 } });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const originalCreate = server.fixture.services.createSession.bind(server.fixture.services);
  t.after(() => {
    server.fixture.services.createSession = originalCreate;
  });

  let settleCreate;
  server.fixture.services.createSession = () =>
    new Promise((resolve) => {
      settleCreate = resolve;
    });

  const started = Date.now();
  const failed = await client.sendCommand('sessions.create', { workspaceId: server.fixture.projectA });
  const elapsed = Date.now() - started;
  assert.equal(failed.type, 'error');
  assert.equal(failed.code, 'busy');
  assert.match(failed.message, /did not finish creating the chat in time/);
  assert.ok(elapsed >= 100 && elapsed < 1500, `timed out after ${elapsed}ms`);
  assert.ok(
    server.logs.some((line) => line.includes('DSH session creation timed out')),
    'the timeout is logged with its creation stage',
  );
  assert.equal(client.ws.readyState, 1, 'the WebSocket stays open after a creation timeout');

  // A stalled DSH create does not wedge the helper: the next create succeeds.
  server.fixture.services.createSession = originalCreate;
  const retry = await client.request('sessions.create', { workspaceId: server.fixture.projectA });
  assert.match(retry.session.id, /^s_\d+$/);

  // If the abandoned DSH call settles later, it is only logged, never applied.
  settleCreate({ sessionId: 's_late' });
  await sleep(20);
  assert.ok(
    server.logs.some((line) => line.includes('DSH session creation completed after timeout')),
    'late settlement is logged for diagnostics',
  );
});

test('uploads become DSH prompt content and are consumed by the prompt', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client, cookie } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const imageBytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 1, 2, 3]);
  const uploaded = await uploadFiles(server.baseUrl, cookie, {
    sessionId: 's1',
    files: [
      { name: 'photo.png', mime: 'image/png', data: imageBytes },
      { name: 'report.txt', mime: 'text/plain', data: Buffer.from('quarterly report') },
    ],
  });
  assert.equal(uploaded.status, 200);
  assert.deepEqual(
    uploaded.body.attachments.map((attachment) => [attachment.name, attachment.kind, attachment.mime, attachment.size]),
    [
      ['photo.png', 'image', 'image/png', imageBytes.length],
      ['report.txt', 'file', 'text/plain', 16],
    ],
  );
  const [imageAttachment, fileAttachment] = uploaded.body.attachments;
  assert.equal(server.fixture.calls.saveUpload.length, 2);
  assert.equal(server.fixture.calls.saveUpload[0].kind, 'image');
  assert.equal(server.fixture.calls.saveUpload[1].kind, 'file');

  const prompted = await client.request('session.prompt', {
    sessionId: 's1',
    text: 'See attached',
    attachments: [{ uploadId: imageAttachment.id }, { uploadId: fileAttachment.id }],
  });
  assert.match(prompted.runId, /^run_req_/);
  const promptCall = server.fixture.calls.prompt.at(-1);
  assert.deepEqual(promptCall.content, [
    { type: 'text', text: 'See attached' },
    { type: 'image', mediaType: 'image/png', data: imageBytes.toString('base64'), name: 'photo.png' },
    { type: 'file', receiptId: 'rcpt_1' },
  ]);
  assert.equal(server.fixture.calls.buildPromptContent.at(-1).refs.length, 2);

  // The prompt's run is active; end it so the next prompt is not busy.
  const requestId = prompted.runId.slice('run_'.length);
  server.fixture.beginTurn('s1', {
    turn: 1,
    rpcId: requestId,
    text: 'See attached',
    attachments: [
      { type: 'image', attachment: { attachmentId: 'att_img', mediaType: 'image/png', bytes: imageBytes.length, width: 1, height: 1, name: 'photo.png' } },
      { type: 'file', attachment: { attachmentId: 'att_file', name: 'report.txt', bytes: 16 } },
    ],
  });
  const transcript = await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId));
  const userItem = transcript.items.find((item) => item.id === prompted.userItemId);
  assert.deepEqual(userItem.attachments, [
    { id: 'att_img', name: 'photo.png', mime: 'image/png', size: imageBytes.length, kind: 'image' },
    { id: 'att_file', name: 'report.txt', mime: 'application/octet-stream', size: 16, kind: 'file' },
  ]);
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.status === 'finished');

  // Uploads are consumed after a successful prompt.
  const reused = await client.sendCommand('session.prompt', {
    sessionId: 's1',
    text: 'Again',
    attachments: [{ uploadId: imageAttachment.id }],
  });
  assert.equal(reused.type, 'error');
  assert.equal(reused.code, 'bad-request');
  assert.match(reused.message, /Unknown attachment/);
  const unknown = await client.sendCommand('session.prompt', {
    sessionId: 's1',
    attachments: [{ uploadId: 'up_missing' }],
  });
  assert.equal(unknown.code, 'bad-request');

  // Attachment-only prompt content omits the text part.
  const second = await uploadFiles(server.baseUrl, cookie, {
    sessionId: 's1',
    files: [{ name: 'only.txt', mime: 'text/plain', data: Buffer.from('only attachment') }],
  });
  assert.equal(second.status, 200);
  const attachmentOnly = await client.request('session.prompt', {
    sessionId: 's1',
    attachments: [{ uploadId: second.body.attachments[0].id }],
  });
  assert.match(attachmentOnly.runId, /^run_req_/);
  assert.deepEqual(server.fixture.calls.prompt.at(-1).content, [{ type: 'file', receiptId: 'rcpt_2' }]);
  server.fixture.endTurn('s1', { turn: 2, reason: { kind: 'completed' } });

  // Upload to an unknown session is not-found and leaves no attachment behind.
  const missingSession = await uploadFiles(server.baseUrl, cookie, {
    sessionId: 'missing',
    files: [{ name: 'a.txt', mime: 'text/plain', data: Buffer.from('x') }],
  });
  assert.equal(missingSession.status, 404);
  assert.equal(missingSession.body.code, 'not-found');
});

test('alerts cover run lifecycle, snapshots, stream errors and unexpected failures', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const alert = await openClient(server, t);
  const watched = await alert.client.request('alerts.watch', { enabled: true });
  assert.deepEqual(watched, { watching: true, pending: [], activeRuns: [] });

  // Desktop-started run: the alert subscriber gets the terminal run event with the
  // session summary, while the reconnect snapshot reports the active run.
  server.fixture.beginTurn('s1', { turn: 1, text: 'From the desktop' });
  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'Desktop answer', reasoning: 'Desktop thinking' });
  await sleep(30);
  assert.equal(alert.client.pending(), 0);
  const snapshot = await alert.client.request('alerts.watch', { enabled: true });
  assert.equal(snapshot.activeRuns.length, 1);
  assert.equal(snapshot.activeRuns[0].runId, 'run_turn_1');
  assert.equal(snapshot.activeRuns[0].session.id, 's1');
  assert.equal(snapshot.activeRuns[0].session.title, 'First chat');
  assert.equal(snapshot.activeRuns[0].session.workspaceId, server.fixture.projectA);
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  const finished = await alert.client.waitFor((message) => message.type === 'run' && message.status === 'finished');
  assert.equal(finished.runId, 'run_turn_1');
  assert.equal(finished.session.title, 'First chat');
  assert.deepEqual((await alert.client.request('alerts.watch', { enabled: true })).activeRuns, []);

  // A provider failure becomes an error run event with a message and no secrets.
  server.fixture.beginTurn('s2', { turn: 1, text: 'Fail please' });
  await sleep(20);
  assert.equal(alert.client.pending(), 0);
  server.fixture.endTurn('s2', { turn: 1, reason: { kind: 'error', error: { message: 'provider exploded' } } });
  const failed = await alert.client.waitFor((message) => message.type === 'run' && message.status === 'error');
  assert.equal(failed.runId, 'run_turn_1');
  assert.deepEqual(failed.error, { code: 'bad-request', message: 'provider exploded' });
  assert.equal(failed.session.id, 's2');

  // The non-alert client that never opened a chat receives none of these events.
  await sleep(30);
  assert.equal(client.pending(), 0);

  // A stream error is published as an unsolicited session error to alert subscribers.
  server.fixture.emitError(new Error('stream broke'), { sessionId: 's1' });
  const streamError = await alert.client.waitFor((message) => message.type === 'error' && !message.id);
  assert.equal(streamError.code, 'bad-request');
  assert.equal(streamError.scope, 'session');
  assert.equal(streamError.sessionId, 's1');
  assert.equal(streamError.session.title, 'First chat');

  // Unexpected service failures become the protocol's generic internal error.
  const originalList = server.fixture.services.listSessions;
  server.fixture.services.listSessions = async () => {
    throw new Error('database exploded');
  };
  const internal = await client.sendCommand('sessions.list', {});
  assert.equal(internal.type, 'error');
  assert.equal(internal.code, 'bad-request');
  assert.equal(internal.message, 'Internal host error.');
  server.fixture.services.listSessions = originalList;

  // Expected DSH errors keep their code and message.
  const originalRename = server.fixture.services.renameSession;
  server.fixture.services.renameSession = async () => {
    throw new HostError('busy', 'The chat is already working.');
  };
  const busyRename = await client.sendCommand('sessions.rename', { sessionId: 's1', title: 'x' });
  assert.equal(busyRename.code, 'busy');
  assert.equal(busyRename.message, 'The chat is already working.');
  server.fixture.services.renameSession = originalRename;
});

test('logs never contain the PIN, cookie or upload bytes; pairing output is separate', async (t) => {
  const server = await startDshTestHost({
    config: {
      printPairing: true,
      mdns: { enabled: false, addresses: ['192.168.0.15'] },
    },
  });
  t.after(() => server.close());
  assert.equal(server.printed.length, 1);
  const pairingText = server.printed[0];
  const bannerLines = pairingText.trimEnd().split('\n');
  assert.equal(bannerLines.length, 2, 'the launch banner is the address and PIN lines only');
  assert.match(bannerLines[0], /^  Address: 192\.168\.0\.15:\d+$/);
  assert.equal(bannerLines[1], `  PIN: ${server.pin}`);
  assert.ok(!pairingText.includes('AgentLAN DSH host'), 'the launch banner has no title line');
  for (const verbose of ['mDNS:', 'Pairing URI', 'QR fields', 'Pairing page', '/pair', 'stored in']) {
    assert.ok(!pairingText.includes(verbose), `launch banner must not contain ${verbose}`);
  }
  assert.equal(server.pairingInfo.primaryUri, server.pairingInfo.uris[0].uri);

  // Loopback pairing page includes the pairing fields.
  const page = await httpRequest(server.baseUrl, '/pair');
  assert.equal(page.status, 200);
  assert.match(page.headers.get('content-type'), /^text\/html/);
  assert.match(page.headers.get('content-security-policy'), /default-src 'none'/);
  assert.ok(page.text.includes(`data-pin="${server.pin}"`));
  assert.ok(page.text.includes(server.pairingInfo.primaryUri.replace(/&/g, '&amp;')));
  assert.ok(page.text.includes('192.168.0.15'));

  const failedLogin = await login(server.baseUrl, '000000');
  assert.equal(failedLogin.status, 401);
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const secretBody = 'TOP-SECRET-BODY';
  const uploaded = await uploadFiles(server.baseUrl, auth.cookie, {
    sessionId: 's1',
    files: [{ name: 'secret.txt', mime: 'text/plain', data: Buffer.from(secretBody) }],
  });
  assert.equal(uploaded.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  await client.waitFor((message) => message.type === 'hello');
  await client.request('sessions.open', { sessionId: 's1' });
  await client.request('session.prompt', { sessionId: 's1', text: 'A private prompt text' });
  await client.close();
  await sleep(50);

  const allLogs = server.logs.join('\n');
  assert.ok(server.logs.length > 0);
  assert.ok(!allLogs.includes(server.pin), 'PIN leaked into logs');
  assert.ok(!allLogs.includes(auth.cookie), 'cookie leaked into logs');
  assert.ok(!allLogs.includes(secretBody), 'upload bytes leaked into logs');
  assert.ok(!allLogs.includes(Buffer.from(secretBody).toString('base64')), 'upload base64 leaked into logs');
  assert.ok(!allLogs.includes('A private prompt text'), 'prompt text leaked into logs');
  assert.match(allLogs, /login succeeded/);
  assert.match(allLogs, /login failed/);
  // The pairing block is printed separately and is the only place the PIN appears.
  assert.ok(pairingText.includes(server.pin));
});

test('delivery ticks: Sent when the DSH engine request starts, Read at the first output (cloud approximation)', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.deliveryTicks, true);
  await client.request('sessions.open', { sessionId: 's1' });

  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'Cloud tick' });
  const requestId = prompted.runId.slice('run_'.length);
  assert.equal(prompted.userItemId, `user_${requestId}`);
  await client.waitFor((message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'started');

  // Prompt accepted and the turn started, but the engine request has not been
  // issued yet. DSH exposes no prefill boundary, so no tick may appear here.
  server.fixture.beginTurn('s1', { turn: 1, rpcId: requestId, text: 'Cloud tick' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId));
  await sleep(40);
  assert.equal(client.allMessages().some((message) => message.type === 'delivery'), false);

  // Sent: DSH starts the assistant stream attempt (the engine request).
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_cloud_1', revision: 1, turn: 1, step: 1 });
  const sent = await client.waitFor((message) => message.type === 'delivery' && message.phase === 'sent');
  assert.equal(sent.itemId, prompted.userItemId);
  assert.equal(sent.runId, prompted.runId);
  assert.equal(typeof sent.at, 'number');

  // Between the request start and the first chunk (cloud prefill) only Sent
  // exists, and no assistant/thinking/tool item has started.
  await sleep(40);
  assert.equal(client.allMessages().some((message) => message.type === 'delivery' && message.phase === 'read'), false);
  assert.equal(client.allMessages().some((message) => ['assistant', 'thinking', 'tool'].includes(message.type)), false);

  // Read: the first model output (thinking) begins; the tick precedes the item.
  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_cloud_1',
    revision: 1,
    index: 0,
    chunk: { type: 'reasoning-delta', index: 0, text: 'Think' },
  });
  const read = await client.waitFor((message) => message.type === 'delivery' && message.phase === 'read');
  const thinking = await client.waitFor((message) => message.type === 'thinking');
  assert.equal(read.itemId, prompted.userItemId);
  assert.equal(read.runId, prompted.runId);
  assert.equal(typeof read.at, 'number');
  assert.ok(read.at >= sent.at);
  let messages = client.allMessages();
  assert.ok(messages.indexOf(sent) < messages.indexOf(read));
  assert.ok(messages.indexOf(read) < messages.indexOf(thinking), 'Read precedes the first output item event');

  // A second step/attempt in the same run adds no duplicate ticks.
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_cloud_2', revision: 1, turn: 1, step: 2 });
  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_cloud_2',
    revision: 1,
    index: 0,
    chunk: { type: 'text-delta', index: 0, text: 'Answer' },
  });
  server.fixture.emitStream('s1', {
    type: 'end',
    attemptId: 'att_cloud_2',
    revision: 1,
    index: 1,
    outcome: { kind: 'committed', eventType: 'assistant/message', seq: 99 },
  });
  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'Answer', reasoning: 'Think' });
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'finished');

  let deliveries = client.allMessages().filter((message) => message.type === 'delivery' && message.runId === prompted.runId);
  assert.deepEqual(deliveries.map((event) => event.phase), ['sent', 'read']);

  // Reconnect/reopen keeps the delivery block this host process tracked.
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  const userItem = reopened.transcript.items.find((item) => item.id === prompted.userItemId);
  assert.deepEqual(userItem.delivery, { sentAt: sent.at, readAt: read.at });

  // A later run gets its own ticks on its own user item.
  const second = await client.request('session.prompt', { sessionId: 's1', text: 'Second cloud tick' });
  const secondRequestId = second.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === second.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 2, rpcId: secondRequestId, text: 'Second cloud tick' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === second.userItemId));
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_cloud_3', revision: 1, turn: 2, step: 1 });
  const secondSent = await client.waitFor(
    (message) => message.type === 'delivery' && message.phase === 'sent' && message.runId === second.runId,
  );
  assert.equal(secondSent.itemId, second.userItemId);
  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_cloud_3',
    revision: 1,
    index: 0,
    chunk: { type: 'text-delta', index: 0, text: 'Second answer' },
  });
  const secondRead = await client.waitFor(
    (message) => message.type === 'delivery' && message.phase === 'read' && message.runId === second.runId,
  );
  assert.equal(secondRead.itemId, second.userItemId);
  server.fixture.endTurn('s1', { turn: 2, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.runId === second.runId && message.status === 'finished');
  deliveries = client.allMessages().filter((message) => message.type === 'delivery' && message.runId === second.runId);
  assert.deepEqual(deliveries.map((event) => event.phase), ['sent', 'read']);
  const reopenedAgain = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(
    reopenedAgain.transcript.items.find((item) => item.id === second.userItemId).delivery,
    { sentAt: secondSent.at, readAt: secondRead.at },
  );
});

test('delivery ticks cover a desktop-started DSH turn bound to its durable user item', async (t) => {
  const fixture = await createDshFixture();
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  server.fixture.beginTurn('s1', { turn: 1, rpcId: 'req_desktop', text: 'Desktop prompt' });
  const runStarted = await client.waitFor((message) => message.type === 'run' && message.status === 'started');
  assert.equal(runStarted.runId, 'run_turn_1');
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === 'user_req_desktop'));

  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_desktop', revision: 1, turn: 1, step: 1 });
  const sent = await client.waitFor((message) => message.type === 'delivery' && message.phase === 'sent');
  assert.equal(sent.itemId, 'user_req_desktop');
  assert.equal(sent.runId, 'run_turn_1');

  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_desktop',
    revision: 1,
    index: 0,
    chunk: { type: 'text-delta', index: 0, text: 'Desktop answer' },
  });
  const read = await client.waitFor((message) => message.type === 'delivery' && message.phase === 'read');
  assert.equal(read.itemId, 'user_req_desktop');
  assert.equal(read.runId, 'run_turn_1');
  const assistant = await client.waitFor((message) => message.type === 'assistant');
  assert.equal(assistant.itemId, 'asst_1_1');
  const messages = client.allMessages();
  assert.ok(messages.indexOf(sent) < messages.indexOf(read));
  assert.ok(messages.indexOf(read) < messages.indexOf(assistant));

  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.runId === 'run_turn_1' && message.status === 'finished');
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(
    reopened.transcript.items.find((item) => item.id === 'user_req_desktop').delivery,
    { sentAt: sent.at, readAt: read.at },
  );
});

test('DSH delivery fallback from durable output, failed ticks, and no downgrade after Read', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  // Fallback: durable assistant output without observed stream frames marks
  // sent + read together before the assistant item event.
  const fallback = await client.request('session.prompt', { sessionId: 's1', text: 'Fallback tick' });
  const fallbackRequestId = fallback.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === fallback.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 1, rpcId: fallbackRequestId, text: 'Fallback tick' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === fallback.userItemId));
  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'Durable answer' });
  const fallbackSent = await client.waitFor(
    (message) => message.type === 'delivery' && message.phase === 'sent' && message.runId === fallback.runId,
  );
  const fallbackRead = await client.waitFor(
    (message) => message.type === 'delivery' && message.phase === 'read' && message.runId === fallback.runId,
  );
  const fallbackAssistant = await client.waitFor((message) => message.type === 'assistant' && message.done === true);
  assert.equal(fallbackSent.itemId, fallback.userItemId);
  assert.equal(fallbackRead.itemId, fallback.userItemId);
  assert.equal(fallbackAssistant.item.text, 'Durable answer');
  let messages = client.allMessages();
  assert.ok(messages.indexOf(fallbackSent) < messages.indexOf(fallbackRead));
  assert.ok(messages.indexOf(fallbackRead) < messages.indexOf(fallbackAssistant));
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.runId === fallback.runId && message.status === 'finished');
  assert.deepEqual(
    client.allMessages().filter((message) => message.type === 'delivery' && message.runId === fallback.runId).map((event) => event.phase),
    ['sent', 'read'],
  );

  // Failure before Read: sent then failed, with the run's error message.
  const failing = await client.request('session.prompt', { sessionId: 's1', text: 'Fail before read' });
  const failingRequestId = failing.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === failing.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 2, rpcId: failingRequestId, text: 'Fail before read' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === failing.userItemId));
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_fail', revision: 1, turn: 2, step: 1 });
  const failingSent = await client.waitFor(
    (message) => message.type === 'delivery' && message.phase === 'sent' && message.runId === failing.runId,
  );
  server.fixture.endTurn('s1', { turn: 2, reason: { kind: 'error', error: { message: 'Provider failed.' } } });
  const failed = await client.waitFor(
    (message) => message.type === 'delivery' && message.phase === 'failed' && message.runId === failing.runId,
  );
  const failedRun = await client.waitFor((message) => message.type === 'run' && message.runId === failing.runId && message.status === 'error');
  assert.equal(failed.itemId, failing.userItemId);
  assert.equal(failed.error, 'Provider failed.');
  assert.ok(failed.at >= failingSent.at);
  messages = client.allMessages();
  assert.ok(messages.indexOf(failed) < messages.indexOf(failedRun), 'failed tick precedes the terminal run event');
  assert.deepEqual(
    client.allMessages().filter((message) => message.type === 'delivery' && message.runId === failing.runId).map((event) => event.phase),
    ['sent', 'failed'],
  );
  const afterFail = await client.request('sessions.open', { sessionId: 's1' });
  const failedItem = afterFail.transcript.items.find((item) => item.id === failing.userItemId);
  assert.equal(failedItem.delivery.sentAt, failingSent.at);
  assert.equal(failedItem.delivery.failedAt, failed.at);
  assert.equal(failedItem.delivery.error, 'Provider failed.');
  assert.equal(failedItem.delivery.readAt, undefined);

  // Failure after Read never downgrades the tick: no failed delivery follows.
  const readThenFail = await client.request('session.prompt', { sessionId: 's1', text: 'Read then fail' });
  const readThenFailRequestId = readThenFail.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === readThenFail.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 3, rpcId: readThenFailRequestId, text: 'Read then fail' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === readThenFail.userItemId));
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_rf', revision: 1, turn: 3, step: 1 });
  await client.waitFor((message) => message.type === 'delivery' && message.phase === 'sent' && message.runId === readThenFail.runId);
  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_rf',
    revision: 1,
    index: 0,
    chunk: { type: 'reasoning-delta', index: 0, text: 'Thinking' },
  });
  await client.waitFor((message) => message.type === 'delivery' && message.phase === 'read' && message.runId === readThenFail.runId);
  server.fixture.endTurn('s1', { turn: 3, reason: { kind: 'error', error: { message: 'Failed after output.' } } });
  await client.waitFor((message) => message.type === 'run' && message.runId === readThenFail.runId && message.status === 'error');
  await sleep(30);
  assert.deepEqual(
    client.allMessages().filter((message) => message.type === 'delivery' && message.runId === readThenFail.runId).map((event) => event.phase),
    ['sent', 'read'],
  );
  const afterReadFail = await client.request('sessions.open', { sessionId: 's1' });
  const readItem = afterReadFail.transcript.items.find((item) => item.id === readThenFail.userItemId);
  assert.equal(readItem.delivery.readAt !== undefined, true);
  assert.equal(readItem.delivery.failedAt, undefined);
});

test('DSH delivery ticks are gated by the deliveryTicks capability', async (t) => {
  const server = await startDshTestHost({ config: { capabilities: { deliveryTicks: false } } });
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.deliveryTicks, false);
  await client.request('sessions.open', { sessionId: 's1' });

  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'No ticks please' });
  const requestId = prompted.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 1, rpcId: requestId, text: 'No ticks please' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId));
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_off', revision: 1, turn: 1, step: 1 });
  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_off',
    revision: 1,
    index: 0,
    chunk: { type: 'reasoning-delta', index: 0, text: 'Thinking' },
  });
  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'Answer' });
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await client.waitFor((message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'finished');
  await sleep(30);
  assert.equal(client.allMessages().some((message) => message.type === 'delivery'), false);
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(reopened.transcript.items.find((item) => item.id === prompted.userItemId).delivery, undefined);
});

test('DSH delivery state is tracked for reconnect before any client opens the session', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);

  // No sessions.open yet: events are not delivered, but the host still tracks
  // the run's ticks and the durable user item id.
  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'Background ticks' });
  const requestId = prompted.runId.slice('run_'.length);
  server.fixture.beginTurn('s1', { turn: 1, rpcId: requestId, text: 'Background ticks' });
  server.fixture.emitStream('s1', { type: 'start', attemptId: 'att_bg', revision: 1, turn: 1, step: 1 });
  server.fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_bg',
    revision: 1,
    index: 0,
    chunk: { type: 'text-delta', index: 0, text: 'Background answer' },
  });
  server.fixture.appendAssistant('s1', { turn: 1, step: 1, text: 'Background answer' });
  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });

  let userItem;
  for (let attempt = 0; attempt < 50; attempt += 1) {
    const opened = await client.request('sessions.open', { sessionId: 's1' });
    userItem = opened.transcript.items.find((item) => item.id === prompted.userItemId);
    if (userItem?.delivery?.readAt !== undefined) break;
    await sleep(10);
  }
  assert.ok(userItem, 'the user item appears in the opened transcript');
  assert.equal(typeof userItem.delivery?.sentAt, 'number');
  assert.equal(typeof userItem.delivery?.readAt, 'number');
  assert.ok(userItem.delivery.readAt >= userItem.delivery.sentAt);
});

function realisticThinkingCatalog() {
  return {
    default: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' },
    groups: [
      {
        id: 'deepseek-official',
        name: 'DeepSeek',
        models: [
          {
            id: 'deepseek-flash',
            name: 'DeepSeek Flash',
            reasoning: {
              efforts: [
                { id: 'off', name: 'Off' },
                { id: 'low', name: 'Low' },
                { id: 'high', name: 'High' },
                { id: 'max', name: 'Max' },
              ],
              defaultEffort: 'low',
            },
          },
          { id: 'deepseek-chat', name: 'DeepSeek Chat' },
        ],
      },
      {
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
          { id: 'silent', name: 'Silent Model' },
        ],
      },
    ],
  };
}

test('DSH catalog mirrors per-model runtime levels, including unseen models with novel level lists', async (t) => {
  const fixture = await createDshFixture();
  fixture.setModelCatalog(realisticThinkingCatalog());
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  const flashId = encodeDshModelId('deepseek-official', 'deepseek-flash');
  const unseenId = encodeDshModelId('acme-cloud', 'unseen-1');
  const silentId = encodeDshModelId('acme-cloud', 'silent');

  const flash = hello.models.find((model) => model.id === flashId);
  assert.deepEqual(flash.thinking, [
    { id: 'off', label: 'Off' },
    { id: 'low', label: 'Low' },
    { id: 'high', label: 'High' },
    { id: 'max', label: 'Max' },
  ]);
  assert.equal(flash.defaultThinking, 'low');
  assert.equal(flash.supportsThinking, true);

  const unseen = hello.models.find((model) => model.id === unseenId);
  assert.deepEqual(unseen.thinking.map((level) => [level.id, level.label]), [
    ['turbo', 'Turbo'],
    ['zen', 'Zen'],
    ['quantum', 'Quantum'],
  ]);
  assert.equal(unseen.defaultThinking, 'zen');

  const silent = hello.models.find((model) => model.id === silentId);
  assert.deepEqual(silent.thinking, []);
  assert.equal(silent.supportsThinking, false);
  assert.equal(silent.defaultThinking, undefined);

  // Top-level union remains the deduplicated model-order list for old clients.
  assert.deepEqual(hello.thinking.map((level) => [level.id, level.label]), [
    ['off', 'Off'],
    ['low', 'Low'],
    ['high', 'High'],
    ['max', 'Max'],
    ['turbo', 'Turbo'],
    ['zen', 'Zen'],
    ['quantum', 'Quantum'],
  ]);
  assert.equal(hello.defaultModel, flashId);
  assert.equal(hello.defaultThinking, 'low');

  // A wholly unseen model drives its own validated thinking pair.
  const switched = await client.request('session.setModel', { sessionId: 's1', model: unseenId });
  assert.equal(switched.session.model, unseenId);
  assert.equal(switched.session.thinking, 'zen');
  assert.equal(server.fixture.calls.selectModel.at(-1).reasoningEffort, 'zen');
  const chosen = await client.request('session.setThinking', { sessionId: 's1', thinking: 'quantum' });
  assert.equal(chosen.session.thinking, 'quantum');
  const foreign = await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: 'high' });
  assert.equal(foreign.code, 'bad-request');
  assert.match(foreign.message, /Unknown thinking level for this model: high/);

  // A model with no runtime reasoning advertises no levels and clears thinking.
  const noLevels = await client.request('session.setModel', { sessionId: 's1', model: silentId });
  assert.equal(noLevels.session.model, silentId);
  assert.equal(noLevels.session.thinking, undefined);
  assert.equal(server.fixture.calls.selectModel.at(-1).reasoningEffort, undefined);
  const noLevelThinking = await client.sendCommand('session.setThinking', { sessionId: 's1', thinking: 'low' });
  assert.equal(noLevelThinking.code, 'bad-request');
  assert.match(noLevelThinking.message, /Unknown thinking level for this model: low/);
});

test('DSH host refreshes its catalog before /info and hello when providers arrive after startup', async (t) => {
  const fixture = await createDshFixture();
  fixture.setModelCatalog({
    default: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' },
    groups: [],
  });
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());

  // Startup saw no provider models: picker capabilities start false.
  let info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.equal(info.body.capabilities.modelPicker, false);
  assert.equal(info.body.capabilities.thinkingPicker, false);

  // Providers become available without a live event the host observed.
  fixture.setModelCatalog(realisticThinkingCatalog());
  info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.body.capabilities.modelPicker, true);
  assert.equal(info.body.capabilities.thinkingPicker, true);

  const { hello } = await openClient(server, t);
  assert.equal(hello.capabilities.modelPicker, true);
  const flash = hello.models.find((model) => model.id === encodeDshModelId('deepseek-official', 'deepseek-flash'));
  assert.deepEqual(flash.thinking.map((level) => [level.id, level.label]), [
    ['off', 'Off'],
    ['low', 'Low'],
    ['high', 'High'],
    ['max', 'Max'],
  ]);
});

test('DSH catalog change events broadcast a catalog event and refresh open session summaries', async (t) => {
  const fixture = await createDshFixture();
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  // Start at medium on the default fixture catalog (low/medium/high).
  const before = await client.request('session.setThinking', { sessionId: 's1', thinking: 'medium' });
  assert.equal(before.session.thinking, 'medium');
  await client.waitFor(
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.thinking === 'medium',
  );

  // Runtime catalog changes: flash becomes Off/Low/High/Max and a new provider
  // with a novel level list appears. The DSH catalog-change event notifies the host.
  fixture.setModelCatalog(realisticThinkingCatalog());
  fixture.emitCatalogChanged();
  const catalogEvent = await client.waitFor((message) => message.type === 'catalog', 2000);
  const flash = catalogEvent.models.find((model) => model.id === encodeDshModelId('deepseek-official', 'deepseek-flash'));
  assert.deepEqual(flash.thinking.map((level) => [level.id, level.label]), [
    ['off', 'Off'],
    ['low', 'Low'],
    ['high', 'High'],
    ['max', 'Max'],
  ]);
  const unseen = catalogEvent.models.find((model) => model.id === encodeDshModelId('acme-cloud', 'unseen-1'));
  assert.deepEqual(unseen.thinking.map((level) => [level.id, level.label]), [
    ['turbo', 'Turbo'],
    ['zen', 'Zen'],
    ['quantum', 'Quantum'],
  ]);
  assert.equal(catalogEvent.capabilities.modelPicker, true);
  assert.equal(catalogEvent.capabilities.thinkingPicker, true);
  assert.equal('sessionId' in catalogEvent, false);

  // The open session's stale medium level resolves to flash's valid default.
  const updated = await client.waitFor(
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.model === encodeDshModelId('deepseek-official', 'deepseek-flash') &&
      message.session.thinking === 'low',
    2000,
  );
  assert.equal(updated.session.thinking, 'low');
  const listed = await client.request('sessions.list', {});
  assert.equal(listed.sessions.find((session) => session.id === 's1').thinking, 'low');
});

test('DSH model selection from another client publishes an updated session summary to open chats', async (t) => {
  const fixture = await createDshFixture();
  fixture.setModelCatalog(realisticThinkingCatalog());
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const a = await openClient(server, t);
  const b = await openClient(server, t);
  await a.client.request('sessions.open', { sessionId: 's1' });
  await b.client.request('sessions.open', { sessionId: 's1' });

  const unseenId = encodeDshModelId('acme-cloud', 'unseen-1');
  const switched = await a.client.request('session.setModel', { sessionId: 's1', model: unseenId });
  assert.equal(switched.session.model, unseenId);
  assert.equal(switched.session.thinking, 'zen');
  const updated = await b.client.waitFor(
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.model === unseenId,
    2000,
  );
  assert.equal(updated.session.thinking, 'zen');
});

test('DSH model commands refresh the runtime catalog even when no catalog-change event was observed', async (t) => {
  const fixture = await createDshFixture();
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const next = fixture.getModelCatalog();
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
  fixture.setModelCatalog(next);
  // No fixture.emitCatalogChanged(): the command itself must refresh before validation.
  const unseenId = encodeDshModelId('acme-cloud', 'unseen-1');
  const switched = await client.request('session.setModel', { sessionId: 's1', model: unseenId });
  assert.equal(switched.session.model, unseenId);
  assert.equal(switched.session.thinking, 'zen');
  const catalogEvent = await client.waitFor((message) => message.type === 'catalog', 2000);
  assert.ok(catalogEvent.models.some((model) => model.id === unseenId));
  const created = await client.request('sessions.create', {
    workspaceId: server.fixture.projectA,
    model: unseenId,
    thinking: 'quantum',
  });
  assert.equal(created.session.model, unseenId);
  assert.equal(created.session.thinking, 'quantum');
});

test('work-details turn timing is exact live and on reconnect for completed, failed and stopped turns', async (t) => {
  const fixture = await createDshFixture();
  seedHistory(fixture, 's1', { turn: 1, rpcId: 'req_seed', text: 'Seed prompt', reply: 'Seed reply', reasoning: 'Seed think' });
  const seedEvents = fixture.sessions.get('s1').events;
  const seedStart = seedEvents.find((event) => event.type === 'turn/start').time;
  const seedEnd = seedEvents.find((event) => event.type === 'turn/end').time;
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const second = await openClient(server, t);

  // History/reconnect timing comes from the durable turn boundaries, identically
  // for every connection that opens the session.
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  const seedUser = opened.transcript.items.find((item) => item.role === 'user');
  assert.deepEqual(seedUser.turn, { startedAt: seedStart, endedAt: seedEnd, status: 'finished' });
  const openedAgain = await second.client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(openedAgain.transcript.items.find((item) => item.role === 'user').turn, seedUser.turn);

  // Live prompt: the user item starts with the host turn start, not prompt acceptance.
  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'Time this turn' });
  const requestId = prompted.runId.slice('run_'.length);
  const runStarted = await client.waitFor(
    (message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'started',
  );
  assert.equal(typeof runStarted.startedAt, 'number');
  fixture.beginTurn('s1', { turn: 2, rpcId: requestId, text: 'Time this turn' });
  const transcript = await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId),
  );
  const liveUser = transcript.items.find((item) => item.id === prompted.userItemId);
  const liveTurnStart = fixture.sessions.get('s1').events.filter((event) => event.type === 'turn/start').at(-1);
  assert.deepEqual(liveUser.turn, { startedAt: liveTurnStart.time, status: 'running' });
  assert.equal('endedAt' in liveUser.turn, false);

  // Work items stream while the turn is live, then the terminal run event
  // carries the exact turn end that a live client uses for the duration.
  fixture.emitStream('s1', { type: 'start', attemptId: 'att_timing', revision: 1, turn: 2, step: 1 });
  fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'att_timing',
    revision: 1,
    index: 0,
    chunk: { type: 'reasoning-delta', index: 0, text: 'Thinking about timing' },
  });
  const thinking = await client.waitFor((message) => message.type === 'thinking');
  assert.equal(thinking.runId, prompted.runId);
  fixture.endTurn('s1', { turn: 2, reason: { kind: 'completed' } });
  const finished = await client.waitFor(
    (message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'finished',
  );
  const liveTurnEnd = fixture.sessions.get('s1').events.filter((event) => event.type === 'turn/end').at(-1);
  assert.equal(finished.endedAt, liveTurnEnd.time);

  // A client that connects only after the turn ended (reconnect/reopen) reads the same timing.
  const late = await openClient(server, t);
  const reopened = await late.client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(reopened.transcript.items.find((item) => item.id === prompted.userItemId).turn, {
    startedAt: liveTurnStart.time,
    endedAt: finished.endedAt,
    status: 'finished',
  });

  // Error turn: the host records terminal error status and real end time.
  const failing = await client.request('session.prompt', { sessionId: 's1', text: 'Fail this turn' });
  const failingRequestId = failing.runId.slice('run_'.length);
  await client.waitFor((message) => message.type === 'run' && message.runId === failing.runId && message.status === 'started');
  fixture.beginTurn('s1', { turn: 3, rpcId: failingRequestId, text: 'Fail this turn' });
  const failingStart = fixture.sessions.get('s1').events.filter((event) => event.type === 'turn/start').at(-1);
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === failing.userItemId));
  fixture.endTurn('s1', { turn: 3, reason: { kind: 'error', error: { message: 'Provider failed.' } } });
  const failed = await client.waitFor(
    (message) => message.type === 'run' && message.runId === failing.runId && message.status === 'error',
  );
  const afterError = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(afterError.transcript.items.find((item) => item.id === failing.userItemId).turn, {
    startedAt: failingStart.time,
    endedAt: failed.endedAt,
    status: 'error',
  });

  // Stopped turn: terminal stopped status, no fabricated duration.
  const stoppedPrompt = await client.request('session.prompt', { sessionId: 's1', text: 'Stop this turn' });
  const stoppedRequestId = stoppedPrompt.runId.slice('run_'.length);
  await client.waitFor(
    (message) => message.type === 'run' && message.runId === stoppedPrompt.runId && message.status === 'started',
  );
  fixture.beginTurn('s1', { turn: 4, rpcId: stoppedRequestId, text: 'Stop this turn' });
  const stoppedStart = fixture.sessions.get('s1').events.filter((event) => event.type === 'turn/start').at(-1);
  await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === stoppedPrompt.userItemId),
  );
  fixture.endTurn('s1', { turn: 4, reason: { kind: 'aborted', reason: { kind: 'user' } } });
  const stopped = await client.waitFor(
    (message) => message.type === 'run' && message.runId === stoppedPrompt.runId && message.status === 'stopped',
  );
  const afterStop = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(afterStop.transcript.items.find((item) => item.id === stoppedPrompt.userItemId).turn, {
    startedAt: stoppedStart.time,
    endedAt: stopped.endedAt,
    status: 'stopped',
  });
});

test('session summaries expose the effective DSH sandbox policy and permission switches republish them', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const fixture = server.fixture;
  const { client } = await openClient(server, t);

  const listed = await client.request('sessions.list', {});
  const s1 = listed.sessions.find((session) => session.id === 's1');
  const s2 = listed.sessions.find((session) => session.id === 's2');
  assert.deepEqual(s1.sandbox, {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: fixture.projectA,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    editable: false,
  });
  // Each summary carries its own session workspace, read-only.
  assert.equal(s2.sandbox.workspaceRoot, fixture.projectB);
  assert.equal(s2.sandbox.editable, false);

  const searched = await client.request('sessions.search', { query: 'first' });
  assert.equal(searched.results[0].session.sandbox.preset, 'workspace-write');

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.session.sandbox.workspaceRoot, fixture.projectA);
  assert.equal(opened.session.sandbox.mode, 'workspace-write');

  // Alert copies enrich with the current summary, sandbox included.
  const alertClient = await openClient(server, t);
  await alertClient.client.request('alerts.watch', { enabled: true });

  // DSH records a permission switch (preset + knob events); the host coalesces
  // them into one updated summary carrying the final effective policy.
  fixture.setSessionPermission('s1', { preset: 'danger-full-access', mode: 'danger-full-access', approval: 'never' });
  const updated = await client.waitFor(
    (message) => message.type === 'session' && message.action === 'updated' && message.sessionId === 's1',
    2000,
  );
  assert.deepEqual(updated.session.sandbox, {
    mode: 'danger-full-access',
    modeLabel: 'Full access',
    workspaceRoot: fixture.projectA,
    approval: 'never',
    approvalLabel: 'Auto-reject approval requests',
    preset: 'danger-full-access',
    presetLabel: 'Full access',
    editable: false,
  });
  await sleep(30);
  assert.equal(
    client.messages.filter((message) => message.type === 'session' && message.action === 'updated').length,
    1,
    'one permission switch republishes one final summary',
  );

  // Later list results and alert copies use the refreshed policy.
  const afterSwitch = await client.request('sessions.list', {});
  assert.equal(afterSwitch.sessions.find((session) => session.id === 's1').sandbox.mode, 'danger-full-access');
  server.host.publish('s1', { type: 'run', runId: 'run_policy', status: 'finished', endedAt: fixture.baseTime + 20_000 });
  const alert = await alertClient.client.waitFor(
    (message) => message.type === 'run' && message.runId === 'run_policy',
    1000,
  );
  assert.equal(alert.session.sandbox.mode, 'danger-full-access');
  assert.equal(alert.session.sandbox.approval, 'never');

  // A second switch updates again; host labels follow the DSH ids.
  fixture.setSessionPermission('s1', { preset: 'read-only', mode: 'read-only', approval: 'ask' });
  const readOnly = await client.waitFor(
    (message) =>
      message.type === 'session' &&
      message.action === 'updated' &&
      message.sessionId === 's1' &&
      message.session.sandbox.mode === 'read-only',
    2000,
  );
  assert.equal(readOnly.session.sandbox.presetLabel, 'Read Only');
  assert.equal(readOnly.session.sandbox.approvalLabel, 'Ask when approval is needed');
});

test('a cold DSH session with a custom policy resolves its exact sandbox on sessions.open', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const fixture = server.fixture;
  fixture.addSession({
    sessionId: 's_custom',
    title: 'Custom policy',
    workspacePath: fixture.projectA,
    createdAt: fixture.baseTime + 2000,
    updatedAt: fixture.baseTime + 3000,
    // The cold list row has no permissions projection hint: its preset cannot
    // be resolved from the bundle table (custom knobs don't match a preset).
    sandboxListHidden: true,
    events: [
      { type: 'permission/preset', seq: 0, time: fixture.baseTime + 2001, data: { preset: 'workspace-write' } },
      { type: 'sandbox/mode', seq: 1, time: fixture.baseTime + 2002, data: { mode: 'read-only' } },
      { type: 'approval/policy', seq: 2, time: fixture.baseTime + 2003, data: { policy: 'never' } },
    ],
  });
  const { client } = await openClient(server, t);
  const listed = await client.request('sessions.list', {});
  const row = listed.sessions.find((session) => session.id === 's_custom');
  assert.equal(row.sandbox, undefined, 'a cold row with no hint omits the policy');

  // sessions.open folds the durable log it already reads and returns the exact policy.
  const opened = await client.request('sessions.open', { sessionId: 's_custom' });
  assert.deepEqual(opened.session.sandbox, {
    mode: 'read-only',
    modeLabel: 'Read Only',
    workspaceRoot: fixture.projectA,
    approval: 'never',
    approvalLabel: 'Auto-reject approval requests',
    preset: 'custom',
    presetLabel: 'Custom',
    editable: false,
  });
  // The learned policy survives a later list refresh even when the row has no hint.
  const relisted = await client.request('sessions.list', {});
  assert.equal(relisted.sessions.find((session) => session.id === 's_custom').sandbox.mode, 'read-only');
  const searched = await client.request('sessions.search', { query: 'Custom policy' });
  assert.equal(searched.results[0].session.sandbox.preset, 'custom');
});

test('DSH host default sandbox changes broadcast on catalog and capability can be disabled', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const fixture = server.fixture;
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.sandbox.preset, 'workspace-write');

  // The default preset changes in DSH (settings/permission catalog change).
  fixture.setPermissionDefaults({ mode: 'read-only', approval: 'ask' });
  fixture.emitCatalogChanged();
  const catalog = await client.waitFor((message) => message.type === 'catalog', 3000);
  assert.deepEqual(catalog.sandbox, {
    mode: 'read-only',
    modeLabel: 'Read Only',
    workspaceRoot: fixture.home,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'read-only',
    presetLabel: 'Read Only',
    presets: [
      { id: 'read-only', label: 'Read Only' },
      { id: 'workspace-write', label: 'Workspace Write' },
      { id: 'danger-full-access', label: 'Full access' },
    ],
    editable: false,
  });
  assert.equal(catalog.capabilities.sandboxPolicy, true);
  // A reconnect sees the refreshed host policy in hello.
  const reconnected = await openClient(server, t);
  assert.equal(reconnected.hello.sandbox.preset, 'read-only');

  // Config can turn the capability off; no sandbox fields are then sent.
  const disabled = await startDshTestHost({ config: { capabilities: { sandboxPolicy: false } } });
  t.after(() => disabled.close());
  const off = await openClient(disabled, t);
  assert.equal(off.hello.capabilities.sandboxPolicy, false);
  assert.equal('sandbox' in off.hello, false);
  const offList = await off.client.request('sessions.list', {});
  assert.ok(offList.sessions.every((session) => !('sandbox' in session)));
  const offOpen = await off.client.request('sessions.open', { sessionId: 's1' });
  assert.equal('sandbox' in offOpen.session, false);
  const info = await httpRequest(disabled.baseUrl, '/agentlan/v1/info');
  assert.equal(info.body.capabilities.sandboxPolicy, false);
  assert.equal('sandbox' in info.body, false);
});

test('DSH agent and team updates become collapsed inline rows live and after reconnect', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const fixture = server.fixture;
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  // Turn 2 is woken by background agent/team events (no human prompt).
  fixture.emit('s1', 'turn/start', { turn: 2 });
  const catalog = fixture.emit('s1', 'subagent/catalog', {
    version: 0,
    childId: 'child-host',
    childCreatedAt: fixture.baseTime + 2_500,
    mode: 'continuable',
    label: 'agent-teams:sample-team:host',
  });
  assert.equal(catalog.type, 'subagent/catalog');

  const report = fixture.emit('s1', 'user/message', {
    id: 'msg_agent_report',
    role: 'user',
    source: { kind: 'agent-teams' },
    content: [
      {
        type: 'text',
        text: 'AgentTeams message from member host:\n\n[Source task t1, attempt_id att-1, status=completed]\nt1 completed (attempt 1).\n\nDelivered the sandbox policy.',
      },
    ],
  });
  const reportEvent = await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === `update_${report.seq}`),
    2000,
  );
  const reportItem = reportEvent.items.find((item) => item.id === `update_${report.seq}`);
  assert.equal(reportItem.role, 'system');
  assert.equal(reportItem.kind, 'notice');
  assert.equal(reportItem.role, 'system');
  assert.equal(reportItem.agentUpdate.family, 'agentTeam');
  assert.equal(reportItem.agentUpdate.type, 'memberMessage');
  assert.equal(reportItem.agentUpdate.title, 'Agent Teams message');
  assert.equal(reportItem.agentUpdate.label, 'host');
  assert.equal(reportItem.agentUpdate.summary, 't1 completed (attempt 1).');
  assert.equal(reportItem.agentUpdate.status, 'completed');
  assert.equal(reportItem.agentUpdate.statusLabel, 'Completed');
  assert.deepEqual(reportItem.agentUpdate.actor, { name: 'host', sessionId: 'child-host' });
  assert.deepEqual(reportItem.agentUpdate.task, { id: 't1', attemptId: 'att-1', status: 'completed' });
  assert.equal(reportItem.agentUpdate.groupId, 'team:sample-team');
  assert.equal(reportItem.agentUpdate.order, report.seq);
  assert.equal(reportItem.agentUpdate.turn, 2);
  assert.equal(reportItem.agentUpdate.startedAt, fixture.baseTime + 2_500);
  assert.match(reportItem.text, /^AgentTeams message from member host:/);

  // A native subagent settlement resolves the same child label and status.
  const settled = fixture.emit('s1', 'user/message', {
    id: 'msg_agent_settled',
    role: 'user',
    source: {
      kind: 'subagent-settled',
      form: 'notice',
      summary: 'Background subagent child-host finished and will do no further work unless you send it more.',
      senderSessionId: 'child-host',
    },
    content: [
      { type: 'text', text: 'Background subagent child-host finished and will do no further work unless you send it more.' },
      { type: 'text', text: 'Its closing message:\nTask t1 complete.' },
    ],
  });
  const settledEvent = await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === `update_${settled.seq}`),
    2000,
  );
  const settledItem = settledEvent.items.find((item) => item.id === `update_${settled.seq}`);
  assert.equal(settledItem.agentUpdate.type, 'subagentSettled');
  assert.equal(settledItem.agentUpdate.title, 'Subtask status updated');
  assert.equal(settledItem.agentUpdate.label, 'host');
  assert.equal(settledItem.agentUpdate.status, 'completed');
  assert.equal(
    settledItem.agentUpdate.summary,
    'Background subagent host finished and will do no further work unless you send it more.',
  );
  assert.equal(settledItem.agentUpdate.actor.sessionId, 'child-host');
  assert.equal(settledItem.agentUpdate.groupId, 'team:sample-team');

  // The Agent Teams create result also yields a team card row after its tool row.
  const call = fixture.appendToolCall('s1', {
    turn: 2,
    step: 1,
    callId: 'call_team_create',
    name: 'agent_teams_create',
    args: {
      name: 'sample-team',
      description: 'Build AgentLAN v1.3',
      plan: {
        members: [{ name: 'host', role: 'Host protocol and harness engineer' }],
        tasks: [{ id: 'host-agent-team-updates', subject: 'Expose agent updates', assignee: 'host' }],
      },
    },
  });
  const result = fixture.appendToolResult('s1', {
    turn: 2,
    step: 1,
    callId: 'call_team_create',
    output: 'Team "sample-team" plan created under /repo/.agent-teams/sample-team. It is staged.',
    meta: {
      team_id: 'sample-team',
      team_name: 'sample-team',
      captain_session_id: 's1',
      phase: 'staged',
      members: [{ id: '', name: 'host', role: 'Host protocol and harness engineer', status: 'idle' }],
    },
  });
  const teamEvent = await client.waitFor(
    (message) => message.type === 'transcript' && message.items.some((item) => item.id === `update_${result.seq}`),
    2000,
  );
  const teamItem = teamEvent.items.find((item) => item.id === `update_${result.seq}`);
  assert.equal(teamItem.agentUpdate.type, 'teamCreated');
  assert.equal(teamItem.agentUpdate.title, 'Agent team created');
  assert.equal(teamItem.agentUpdate.label, 'sample-team');
  assert.equal(teamItem.agentUpdate.summary, 'Build AgentLAN v1.3');
  assert.equal(teamItem.agentUpdate.status, 'pending');
  assert.equal(teamItem.agentUpdate.statusLabel, 'Staged');
  assert.deepEqual(teamItem.agentUpdate.team, { id: 'sample-team', name: 'sample-team' });
  assert.deepEqual(teamItem.agentUpdate.members, [
    { name: 'host', role: 'Host protocol and harness engineer', status: 'idle' },
  ]);
  assert.deepEqual(teamItem.agentUpdate.tasks, [
    { id: 'host-agent-team-updates', subject: 'Expose agent updates', assignee: 'host' },
  ]);
  assert.equal(teamItem.agentUpdate.order, result.seq);
  assert.equal(teamItem.agentUpdate.turn, 2);
  assert.equal(teamItem.agentUpdate.startedAt, call.time);
  assert.match(teamItem.text, /^Team "sample-team" plan created/);
  // The tool row itself still exists and is not an agentUpdate item.
  const toolItem = teamEvent.items.find((item) => item.id === 'tool_call_team_create');
  assert.equal(toolItem.kind, 'tool');
  assert.equal(toolItem.tool.status, 'completed');

  // Reconnect/reopen rebuilds the same normalized rows from the durable log.
  const reopened = await openClient(server, t);
  const open = await reopened.client.request('sessions.open', { sessionId: 's1' });
  const historyItems = open.transcript.items;
  for (const id of [`update_${report.seq}`, `update_${settled.seq}`, `update_${result.seq}`]) {
    const liveItem = teamEvent.items.find((item) => item.id === id);
    const historyItem = historyItems.find((item) => item.id === id);
    assert.ok(historyItem, `history must include ${id}`);
    assert.deepEqual(historyItem, liveItem);
  }
  // Updates keep conversation order relative to the other items.
  const orderedIds = historyItems.map((item) => item.id);
  const reportIndex = orderedIds.indexOf(`update_${report.seq}`);
  const settledIndex = orderedIds.indexOf(`update_${settled.seq}`);
  const toolIndex = orderedIds.indexOf('tool_call_team_create');
  const teamIndex = orderedIds.indexOf(`update_${result.seq}`);
  assert.ok(reportIndex >= 0 && settledIndex > reportIndex);
  assert.ok(toolIndex > settledIndex);
  assert.ok(teamIndex > toolIndex);
});

test('DSH agent updates follow the agentUpdates capability and ignore non-agent context', async (t) => {
  const server = await startDshTestHost({ config: { capabilities: { agentUpdates: false } } });
  t.after(() => server.close());
  const fixture = server.fixture;
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.agentUpdates, false);
  await client.request('sessions.open', { sessionId: 's1' });

  fixture.emit('s1', 'turn/start', { turn: 2 });
  const before = fixture.sessions.get('s1').seq;
  fixture.emit('s1', 'user/message', {
    id: 'msg_off_report',
    role: 'user',
    source: { kind: 'agent-teams' },
    content: [{ type: 'text', text: 'AgentTeams message from member host:\n\nHidden.' }],
  });
  fixture.appendToolCall('s1', {
    turn: 2,
    step: 1,
    callId: 'call_off_create',
    name: 'agent_teams_create',
    args: { name: 'off-team', description: 'Disabled capability' },
  });
  const result = fixture.appendToolResult('s1', {
    turn: 2,
    step: 1,
    callId: 'call_off_create',
    output: 'Team "off-team" plan created under /x. It is staged.',
    meta: {
      team_id: 'off-team',
      team_name: 'off-team',
      phase: 'staged',
      members: [{ name: 'dev', role: 'Dev', status: 'idle' }],
    },
  });
  await sleep(50);
  assert.equal(fixture.sessions.get('s1').seq > before, true);

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.transcript.items.some((item) => item.agentUpdate !== undefined), false);
  const reopened = await openClient(server, t);
  const history = await reopened.client.request('sessions.open', { sessionId: 's1' });
  assert.equal(history.transcript.items.some((item) => item.agentUpdate !== undefined), false);

  // With the capability on, a non-agent context message alone still creates no row.
  const enabled = await startDshTestHost();
  t.after(() => enabled.close());
  const on = await openClient(enabled, t);
  await on.client.request('sessions.open', { sessionId: 's1' });
  enabled.fixture.emit('s1', 'turn/start', { turn: 2 });
  enabled.fixture.emit('s1', 'user/message', {
    id: 'msg_runtime',
    role: 'user',
    source: { kind: 'runtime-context', form: 'snapshot' },
    content: [{ type: 'text', text: 'Current runtime context.' }],
  });
  await sleep(40);
  const onOpen = await on.client.request('sessions.open', { sessionId: 's1' });
  assert.equal(onOpen.transcript.items.some((item) => item.agentUpdate !== undefined), false);
  assert.equal(onOpen.transcript.items.some((item) => item.text === 'Current runtime context.'), false);
});
