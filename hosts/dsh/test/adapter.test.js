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
    deliveryTicks: false,
    liveFollow: true,
  });
  assert.ok(!JSON.stringify(hello).includes(server.pin));

  const info = await httpRequest(server.baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.equal(info.body.harness, 'dsh');
  assert.equal(info.body.name, 'Test DSH');
  assert.equal(info.body.capabilities.delete, false);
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

  // An explicit model without thinking uses that model's default/first level.
  const proDefault = await client.request('sessions.create', { workspaceId: server.fixture.projectA, model: proId });
  assert.equal(proDefault.session.model, proId);
  assert.equal(proDefault.session.thinking, 'low');
  assert.deepEqual(server.fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-pro',
    reasoningEffort: 'low',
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
  assert.deepEqual(server.fixture.calls.createSession.at(-1).selection, {
    provider: 'deepseek-official',
    model: 'deepseek-flash',
    reasoningEffort: 'low',
  });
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
  assert.match(pairingText, /AgentLAN DSH host: Test DSH/);
  assert.match(pairingText, new RegExp(`PIN: ${server.pin}`));
  assert.match(pairingText, /192\.168\.0\.15:\d+/);
  assert.match(pairingText, /agentlan:\/\/pair\?v=1&host=192\.168\.0\.15&port=\d+&pin=\d{6}&harness=dsh&name=Test\+DSH/);
  assert.match(pairingText, /QR fields: host=192\.168\.0\.15 port=\d+ pin=\d{6} harness=dsh name=Test DSH/);
  assert.match(pairingText, /http:\/\/127\.0\.0\.1:\d+\/pair/);
  assert.match(pairingText, /mDNS: _agentlan\._tcp\.local TXT version=1 harness=dsh name=Test DSH/);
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
