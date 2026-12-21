import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { TranscriptState } from '../src/transcript.js';
import {
  connectWs,
  createDshFixture,
  login,
  startDshTestHost,
} from '../test-support/fixtures.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function loadSavedTranscript() {
  const raw = await readFile(new URL('../test-support/saved-agent-team-transcript.json', import.meta.url), 'utf8');
  return JSON.parse(raw);
}

function countsByKind(items) {
  const counts = {};
  for (const item of items) counts[item.kind] = (counts[item.kind] ?? 0) + 1;
  return counts;
}

function sortedByCreatedAt(items) {
  // Mirrors the Android client's stable createdAt ordering.
  return [...items].sort((a, b) => a.createdAt - b.createdAt);
}

async function preloadFixtureSession(fixture, events) {
  const row = fixture.sessions.get('s1');
  row.events = events.map((event) => ({ ...event }));
  row.seq = events.length > 0 ? events[events.length - 1].seq : -1;
  row.time = events.length > 0 ? events[events.length - 1].time : 0;
  row.updatedAt = row.time;
  row.running = true;
  return row;
}

async function openTestClient(server, t) {
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');
  return client;
}

test('saved real Agent Teams transcript keeps main thinking and tool calls complete and ordered with update rows', async () => {
  const saved = await loadSavedTranscript();
  const items = TranscriptState.fromEvents(saved.sessionId, saved.events).snapshot();
  assert.deepEqual(
    items.map((item) => item.id),
    [
      'update_3512',
      'think_147_1',
      'tool_call_00_vALnW0KpITAn1zi7oBUs4768',
      'update_3520',
      'think_147_2',
      'tool_call_00_GUSzpt2cMLmhLaqtzEJV9293',
      'think_147_3',
      'asst_147_3',
    ],
  );
  assert.deepEqual(countsByKind(items), { message: 1, thinking: 3, tool: 2, notice: 2 });

  // Every main-session thinking row and tool row is complete, not a streaming
  // or placeholder item hidden behind the collapsed Agent Teams update rows.
  const base = 1797803696800;
  for (const [id, streamStart] of [
    ['think_147_1', base + 8911],
    ['think_147_2', base + 31228],
    ['think_147_3', base + 45617],
  ]) {
    const thinking = items.find((item) => item.id === id);
    assert.equal(thinking.kind, 'thinking');
    assert.equal(thinking.role, 'assistant');
    assert.equal(thinking.status, 'complete');
    assert.ok(thinking.text.length > 0);
    // History uses the same stream start time the live thinking item had,
    // not the later durable assistant/message commit time.
    assert.equal(thinking.createdAt, streamStart);
  }
  assert.equal(items.find((item) => item.id === 'asst_147_3').createdAt, base + 46617);
  assert.equal(
    items.find((item) => item.id === 'tool_call_00_vALnW0KpITAn1zi7oBUs4768').createdAt,
    base + 22180,
  );
  const createTask = items.find((item) => item.id === 'tool_call_00_vALnW0KpITAn1zi7oBUs4768');
  assert.equal(createTask.kind, 'tool');
  assert.equal(createTask.tool.name, 'agent_teams_create_task');
  assert.equal(createTask.tool.status, 'completed');
  assert.equal(createTask.status, 'complete');
  assert.match(createTask.text, /Task created as t13/);
  const editPlan = items.find((item) => item.id === 'tool_call_00_GUSzpt2cMLmhLaqtzEJV9293');
  assert.equal(editPlan.tool.name, 'agent_teams_edit_plan');
  assert.equal(editPlan.tool.status, 'completed');

  // The Agent Teams rows stay in place between the main-session work items.
  const report = items.find((item) => item.id === 'update_3512');
  assert.equal(report.agentUpdate.type, 'memberMessage');
  assert.equal(report.agentUpdate.label, 'host');
  assert.equal(report.agentUpdate.status, 'completed');
  const settled = items.find((item) => item.id === 'update_3520');
  assert.equal(settled.agentUpdate.type, 'subagentSettled');
  assert.equal(settled.agentUpdate.label, 'host');
  assert.deepEqual(
    sortedByCreatedAt(items).map((item) => item.id),
    items.map((item) => item.id),
    'host order must also satisfy createdAt ordering',
  );
});

test('events emitted while sessions.open reads history are not dropped from the snapshot or live state', async (t) => {
  const saved = await loadSavedTranscript();
  // Open from a saved log that ends after the first thinking item and its
  // report row; the rest of the real turn arrives while readSessionEvents is
  // still pending (as happens when opening a busy Agent Teams captain chat).
  const preloaded = saved.events.filter((event) => event.seq <= 3514);
  const late = saved.events.filter((event) => event.seq > 3514);
  const fixture = await createDshFixture();
  await preloadFixtureSession(fixture, preloaded);

  const originalRead = fixture.services.readSessionEvents.bind(fixture.services);
  let readStarted;
  const readStartedPromise = new Promise((resolve) => {
    readStarted = resolve;
  });
  let releaseRead;
  const releasePromise = new Promise((resolve) => {
    releaseRead = resolve;
  });
  fixture.services.readSessionEvents = async (sessionId) => {
    const result = await originalRead(sessionId);
    const frozen = { ...result, events: [...(result.events ?? [])] };
    readStarted();
    await releasePromise;
    return frozen;
  };

  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const client = await openTestClient(server, t);

  const pendingOpen = client.request('sessions.open', { sessionId: 's1' });
  await readStartedPromise;
  // Emit the rest of the real turn during the log read. Fixture seqs are
  // re-numbered consecutively after the saved prefix; keep the real times.
  const emitted = [];
  for (const event of late) {
    emitted.push(fixture.emit('s1', event.type, event.data, { time: event.time }));
  }
  releaseRead();
  const opened = await pendingOpen;

  const expected = TranscriptState.fromEvents('s1', [...preloaded, ...emitted], { agentUpdates: true }).snapshot();
  assert.equal(opened.transcript.items.length, expected.length);
  assert.deepEqual(
    opened.transcript.items.map((item) => item.id),
    expected.map((item) => item.id),
    'sessions.open must include events that arrived during the history read',
  );
  const ids = new Set(opened.transcript.items.map((item) => item.id));
  for (const id of [
    'think_147_1',
    'think_147_2',
    'think_147_3',
    'tool_call_00_vALnW0KpITAn1zi7oBUs4768',
    'tool_call_00_GUSzpt2cMLmhLaqtzEJV9293',
    'update_3512',
  ]) {
    assert.ok(ids.has(id), `open snapshot is missing ${id}`);
  }
  // Update row ids use the fixture's assigned seqs for the two late notices.
  const lateUpdateIds = emitted
    .filter((event) => event.type === 'user/message' && event.data?.source?.kind === 'subagent-settled')
    .map((event) => `update_${event.seq}`);
  for (const id of lateUpdateIds) assert.ok(ids.has(id), `open snapshot is missing ${id}`);

  await sleep(20);
  const live = server.adapter.transcripts.get('s1').snapshot();
  assert.equal(live.length, expected.length);
  assert.deepEqual(live.map((item) => item.id), expected.map((item) => item.id));
});

test('Agent Teams notices arriving during main-session streaming keep thinking/tool ordering by createdAt', async (t) => {
  const saved = await loadSavedTranscript();
  const preloaded = saved.events.filter((event) => event.seq <= 3512);
  const fixture = await createDshFixture();
  await preloadFixtureSession(fixture, preloaded);
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const client = await openTestClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const base = 1797803720000;
  // The model starts streaming thinking and text, then an Agent Teams member
  // report lands mid-stream, then the durable assistant/message commits later.
  fixture.emitStream('s1', { type: 'start', attemptId: 'attempt-147-1', revision: 1, turn: 147, step: 1 });
  fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'attempt-147-1',
    revision: 2,
    index: 0,
    time: base + 10,
    chunk: { type: 'reasoning-delta', index: 0, text: 'A member report arrived; ' },
  });
  fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'attempt-147-1',
    revision: 3,
    index: 1,
    time: base + 20,
    chunk: { type: 'text-delta', index: 1, text: 'Working on the follow-up.' },
  });
  const streamedNotice = fixture.emit(
    's1',
    'user/message',
    {
      id: 'msg-agent-team-midstream',
      role: 'user',
      source: { kind: 'agent-teams' },
      content: [
        {
          type: 'text',
          text: 'AgentTeams message from member host:\n\n[Source task t4, status=completed]\nt4 completed while the captain was streaming.',
        },
      ],
    },
    { time: base + 50 },
  );
  fixture.emitStream('s1', {
    type: 'chunk',
    attemptId: 'attempt-147-1',
    revision: 4,
    index: 0,
    time: base + 80,
    chunk: { type: 'reasoning-delta', index: 0, text: 'schedule the next follow-up task.' },
  });
  const committed = fixture.emit(
    's1',
    'assistant/message',
    {
      turn: 147,
      step: 1,
      message: {
        role: 'assistant',
        id: 'msg-assistant-147-1',
        source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
        content: [
          { type: 'reasoning', text: 'A member report arrived; schedule the next follow-up task.' },
          { type: 'text', text: 'Working on the follow-up.' },
        ],
      },
    },
    { time: base + 100 },
  );
  await sleep(50);

  const items = server.adapter.transcripts.get('s1').snapshot();
  const ids = items.map((item) => item.id);
  const noticeId = `update_${streamedNotice.seq}`;
  const noticeIndex = ids.indexOf(noticeId);
  const thinkingIndex = ids.indexOf('think_147_1');
  const textIndex = ids.indexOf('asst_147_1');
  assert.ok(noticeIndex >= 0 && thinkingIndex >= 0 && textIndex >= 0);
  assert.ok(thinkingIndex < noticeIndex, 'thinking started before the mid-stream report');
  assert.ok(textIndex < noticeIndex, 'text streamed before the mid-stream report');
  assert.ok(thinkingIndex < textIndex, 'thinking stays before the answer');
  assert.equal(items[thinkingIndex].status, 'complete');
  assert.equal(items[thinkingIndex].createdAt, base + 10, 'streamed thinking keeps its start time');
  assert.equal(items[textIndex].createdAt, base + 20, 'streamed answer keeps its start time');
  assert.equal(items[thinkingIndex].text, 'A member report arrived; schedule the next follow-up task.');
  assert.equal(items[textIndex].text, 'Working on the follow-up.');
  assert.equal(items[noticeIndex].createdAt, base + 50);
  assert.equal(committed.data.turn, 147);

  // Android sorts transcript items by createdAt; the ordering must agree with
  // the host's display order even when a notice landed mid-stream.
  assert.deepEqual(sortedByCreatedAt(items).map((item) => item.id), ids);
  assert.ok(ids.indexOf('think_147_1') < ids.indexOf('asst_147_1'));
});
