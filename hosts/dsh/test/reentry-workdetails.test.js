import test from 'node:test';
import assert from 'node:assert/strict';
import { TranscriptState } from '../src/transcript.js';
import { connectWs, login, startDshTestHost } from '../test-support/fixtures.js';

const T0 = 1_700_000_000_000;

async function waitUntil(predicate, { timeoutMs = 2000, intervalMs = 5, label = 'condition' } = {}) {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    if (await predicate()) return;
    if (Date.now() > deadline) throw new Error(`Timed out waiting for ${label}`);
    await new Promise((resolve) => setTimeout(resolve, intervalMs));
  }
}

function ev(type, seq, data, time = T0 + seq * 100) {
  return { type, seq, time, data };
}

function turnStart(seq, turn = 1) {
  return ev('turn/start', seq, { turn });
}

function turnEnd(seq, turn = 1, reason = { kind: 'completed' }) {
  return ev('turn/end', seq, { turn, reason });
}

function userMessage(seq, { id = `u${seq}`, rpcId = 'req_1', text = 'Go' } = {}) {
  return ev('user/message', seq, {
    id,
    role: 'user',
    source: { kind: 'user', ...(rpcId ? { rpcId } : {}) },
    content: [{ type: 'text', text }],
  });
}

function assistantMessage(seq, { turn = 1, step = 1, reasoning = '', text = '' } = {}) {
  const content = [];
  if (reasoning) content.push({ type: 'reasoning', text: reasoning });
  if (text) content.push({ type: 'text', text });
  return ev('assistant/message', seq, {
    turn,
    step,
    message: {
      id: `a_${turn}_${step}`,
      role: 'assistant',
      source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
      content,
    },
    stream: [],
  });
}

function agentRelay(seq) {
  return ev('user/message', seq, {
    id: `agent_${seq}`,
    role: 'user',
    source: { kind: 'agent-message', form: 'relay', senderSessionId: 'child-native' },
    content: [{ type: 'text', text: 'Docs notes.' }],
  });
}

function catalog(seq) {
  return ev('subagent/catalog', seq, {
    version: 0,
    childId: 'child-native',
    childCreatedAt: T0 + seq * 100,
    mode: 'continuable',
    label: 'Research the docs',
  });
}

function startFrame(attemptId = 'att_1', turn = 1, step = 1) {
  return { type: 'start', attemptId, revision: 1, turn, step };
}

function reasoningChunk(attemptId, text, index = 0, time = T0 + 500) {
  return {
    type: 'chunk',
    attemptId,
    revision: 1,
    index,
    time,
    chunk: { type: 'reasoning-delta', index: 0, text },
  };
}

function baseEvents({ turn = 1 } = {}) {
  return [turnStart(0, turn), userMessage(1, { rpcId: 'req_1' })];
}

test('carryLiveStateFrom keeps in-flight streaming thinking and attempt registration across a log rebuild', () => {
  const events = baseEvents();
  const previous = TranscriptState.fromEvents('s1', events, { runIdForTurn: (turn) => `run_turn_${turn}` });
  previous.handleStreamFrame(startFrame('att_1'));
  previous.handleStreamFrame(reasoningChunk('att_1', 'Inspecting '));

  const rebuilt = TranscriptState.fromEvents('s1', events, { runIdForTurn: (turn) => `run_turn_${turn}` });
  rebuilt.carryLiveStateFrom(previous, { events });
  assert.deepEqual(
    rebuilt.snapshot().map((item) => [item.id, item.kind, item.status, item.text]),
    [
      ['user_req_1', 'message', 'complete', 'Go'],
      ['think_1_1', 'thinking', 'streaming', 'Inspecting '],
    ],
  );

  // The attempt registration survived, so a later chunk still addresses the item.
  const continued = rebuilt.handleStreamFrame(reasoningChunk('att_1', 'the repo', 1, T0 + 600));
  assert.equal(continued.length, 1);
  assert.equal(continued[0].type, 'thinking');
  assert.equal(continued[0].delta, 'the repo');
  assert.equal(continued[0].item.text, 'Inspecting the repo');
  assert.equal(continued[0].item.status, 'streaming');
  assert.equal(continued[0].item.createdAt, T0 + 500);

  // The settled commit replaces the carried streaming item without duplicating it.
  const committed = rebuilt.ingestDurable(
    assistantMessage(2, { reasoning: 'Inspecting the repo', text: '' }),
    { live: true },
  );
  assert.equal(committed.length, 1);
  assert.equal(committed[0].type, 'thinking');
  assert.equal(committed[0].done, true);
  assert.equal(committed[0].item.status, 'complete');
  assert.equal(committed[0].item.createdAt, T0 + 500);
  assert.deepEqual(rebuilt.snapshot().map((item) => item.id), ['user_req_1', 'think_1_1']);
});

test('carryLiveStateFrom inserts a carried streaming item at its previous position relative to shared items', () => {
  const base = [...baseEvents(), catalog(2)];
  const update = agentRelay(3);
  const previous = TranscriptState.fromEvents('s1', base, { runIdForTurn: (turn) => `run_turn_${turn}` });
  previous.handleStreamFrame(startFrame('att_1'));
  previous.handleStreamFrame(reasoningChunk('att_1', 'Working'));
  previous.ingestDurable(update, { live: true });
  assert.deepEqual(previous.snapshot().map((item) => item.id), ['user_req_1', 'think_1_1', 'update_3']);

  const events = [...base, update];
  const rebuilt = TranscriptState.fromEvents('s1', events, { runIdForTurn: (turn) => `run_turn_${turn}` });
  assert.deepEqual(rebuilt.snapshot().map((item) => item.id), ['user_req_1', 'update_3']);
  rebuilt.carryLiveStateFrom(previous, { events });
  // The carried thinking row stays before the update row it streamed ahead of.
  assert.deepEqual(rebuilt.snapshot().map((item) => item.id), ['user_req_1', 'think_1_1', 'update_3']);
});

test('carryLiveStateFrom drops live state the durable log already settled or closed', () => {
  const base = baseEvents();
  const previous = TranscriptState.fromEvents('s1', base, { runIdForTurn: (turn) => `run_turn_${turn}` });
  previous.handleStreamFrame(startFrame('att_1'));
  previous.handleStreamFrame(reasoningChunk('att_1', 'Draft'));

  // A durable assistant/message settles turn 1 step 1: its streaming item and
  // attempt registration must not be carried into the new state.
  const committedEvents = [...base, assistantMessage(2, { reasoning: 'Draft', text: '' })];
  const committed = TranscriptState.fromEvents('s1', committedEvents, { runIdForTurn: (turn) => `run_turn_${turn}` });
  committed.carryLiveStateFrom(previous, { events: committedEvents });
  assert.deepEqual(committed.snapshot().map((item) => [item.id, item.status, item.text]), [
    ['user_req_1', 'complete', 'Go'],
    ['think_1_1', 'complete', 'Draft'],
  ]);
  assert.equal(committed.handleStreamFrame(reasoningChunk('att_1', 'late', 1)).length, 0);
  assert.equal(committed.snapshot().find((item) => item.id === 'think_1_1').text, 'Draft');

  // A durable assistant/attempt settles a failed step without creating an
  // item; the old streaming item must not resurrect as streaming.
  const failedEvents = [...base, ev('assistant/attempt', 2, { turn: 1, step: 1, stream: [] })];
  const failed = TranscriptState.fromEvents('s1', failedEvents, { runIdForTurn: (turn) => `run_turn_${turn}` });
  failed.carryLiveStateFrom(previous, { events: failedEvents });
  assert.deepEqual(failed.snapshot().map((item) => item.id), ['user_req_1']);
  assert.equal(failed.handleStreamFrame(reasoningChunk('att_1', 'late', 1)).length, 0);

  // A closed turn also drops the attempt; its streaming item was closed by
  // the turn boundary even though the durable log carries no assistant item.
  const closedEvents = [...base, turnEnd(2, 1, { kind: 'aborted', reason: { kind: 'user' } })];
  const closed = TranscriptState.fromEvents('s1', closedEvents, { runIdForTurn: (turn) => `run_turn_${turn}` });
  closed.carryLiveStateFrom(previous, { events: closedEvents });
  assert.deepEqual(closed.snapshot().map((item) => item.id), ['user_req_1']);
  assert.equal(closed.handleStreamFrame(reasoningChunk('att_1', 'late', 1)).length, 0);
});

async function openClient(server, t) {
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');
  return client;
}

test('reopening an active chat during a streaming step keeps thinking details and later chunks', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const client = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const prompted = await client.request('session.prompt', { sessionId: 's1', text: 'Do the work' });
  await client.waitFor((message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'started');
  server.fixture.beginTurn('s1', { turn: 1, rpcId: prompted.runId.slice('run_'.length), text: 'Do the work' });
  await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === prompted.userItemId));

  server.fixture.emitStream('s1', startFrame('att_stream', 1, 1));
  server.fixture.emitStream('s1', reasoningChunk('att_stream', 'Inspecting the repo...', 0, T0 + 500));
  const live = await client.waitFor((message) => message.type === 'thinking');
  assert.equal(live.done, false);
  assert.equal(live.item.text, 'Inspecting the repo...');

  // The user leaves the chat list and reopens it while the step still streams.
  const reopened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(reopened.activeRun?.runId, prompted.runId);
  const snapshotThinking = reopened.transcript.items.find((item) => item.id === 'think_1_1');
  assert.ok(snapshotThinking, 'open snapshot must still contain the in-flight thinking row');
  assert.equal(snapshotThinking.kind, 'thinking');
  assert.equal(snapshotThinking.status, 'streaming');
  assert.equal(snapshotThinking.text, 'Inspecting the repo...');
  assert.equal(snapshotThinking.createdAt, live.item.createdAt);
  assert.equal(snapshotThinking.runId, prompted.runId);
  assert.deepEqual(reopened.transcript.items.map((item) => item.id), [prompted.userItemId, 'think_1_1']);

  // Chunks after the reopen continue the same item instead of being ignored as
  // an unknown attempt.
  server.fixture.emitStream('s1', reasoningChunk('att_stream', ' more thoughts', 1, T0 + 600));
  const continued = await client.waitFor((message) => message.type === 'thinking' && message.delta === ' more thoughts');
  assert.equal(continued.item.id, 'think_1_1');
  assert.equal(continued.item.text, 'Inspecting the repo... more thoughts');
  assert.equal(continued.done, false);

  // The durable commit settles the same item; the work details do not vanish
  // or duplicate on the way to the tool call.
  server.fixture.appendAssistant('s1', {
    turn: 1,
    step: 1,
    reasoning: 'Inspecting the repo... more thoughts',
    text: '',
    toolCalls: [{ callId: 'call_1', name: 'bash', arguments: '{"cmd":"ls"}' }],
  });
  const committed = await client.waitFor((message) => message.type === 'thinking' && message.done === true);
  assert.equal(committed.item.status, 'complete');
  assert.equal(committed.item.createdAt, live.item.createdAt);
  server.fixture.appendToolCall('s1', { turn: 1, step: 1, callId: 'call_1', name: 'bash', args: { cmd: 'ls' } });
  const tool = await client.waitFor((message) => message.type === 'tool');
  assert.equal(tool.item.id, 'tool_call_1');
  assert.equal(tool.item.tool.name, 'bash');
  assert.equal(tool.item.status, 'streaming');

  const afterTool = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(
    afterTool.transcript.items.map((item) => [item.id, item.kind, item.status]),
    [
      [prompted.userItemId, 'message', 'complete'],
      ['think_1_1', 'thinking', 'complete'],
      ['tool_call_1', 'tool', 'streaming'],
    ],
  );
});

test('first opening a chat while the desktop streams a step shows the in-flight thinking', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const client = await openClient(server, t);

  // Nothing was opened yet: the helper sees the desktop-driven turn's stream
  // from its start frame.
  server.fixture.beginTurn('s1', { turn: 1, rpcId: 'req_desktop', text: 'Desktop work' });
  server.fixture.setRunning('s1', true);
  server.fixture.emitStream('s1', startFrame('att_desktop', 1, 1));
  server.fixture.emitStream('s1', reasoningChunk('att_desktop', 'Desktop planning...', 0, T0 + 500));
  await waitUntil(
    () => server.adapter.transcripts.get('s1')?.items.get('think_1_1')?.text === 'Desktop planning...',
    { label: 'the desktop stream to enter the transient transcript' },
  );

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal(opened.activeRun?.runId, 'run_turn_1');
  const thinking = opened.transcript.items.find((item) => item.id === 'think_1_1');
  assert.ok(thinking, 'first open during a stream must include the in-flight thinking row');
  assert.equal(thinking.text, 'Desktop planning...');
  assert.equal(thinking.status, 'streaming');

  server.fixture.emitStream('s1', reasoningChunk('att_desktop', ' next', 1, T0 + 600));
  const continued = await client.waitFor((message) => message.type === 'thinking' && message.item.text === 'Desktop planning... next');
  assert.equal(continued.done, false);
});

test('a live-only transcript for an unopened chat is pruned at turn end', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const client = await openClient(server, t);

  server.fixture.beginTurn('s1', { turn: 1, rpcId: 'req_background', text: 'Background work' });
  server.fixture.emitStream('s1', startFrame('att_bg', 1, 1));
  server.fixture.emitStream('s1', reasoningChunk('att_bg', 'Background thinking', 0, T0 + 500));
  await waitUntil(
    () => server.adapter.transcripts.get('s1')?.items.get('think_1_1')?.text === 'Background thinking',
    { label: 'the background stream to enter the transient transcript' },
  );
  assert.equal(server.adapter.transcripts.has('s1'), true);
  assert.equal(server.adapter.transientTranscripts.has('s1'), true);

  server.fixture.endTurn('s1', { turn: 1, reason: { kind: 'completed' } });
  await waitUntil(() => !server.adapter.transcripts.has('s1'), { label: 'the transient transcript to be pruned' });
  assert.equal(server.adapter.transcripts.has('s1'), false);
  assert.equal(server.adapter.transientTranscripts.has('s1'), false);

  // The next open still rebuilds the durable history; only the transient live
  // state was dropped.
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(opened.transcript.items.map((item) => [item.id, item.kind]), [
    ['user_req_background', 'message'],
  ]);
});
