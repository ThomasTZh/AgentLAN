import test from 'node:test';
import assert from 'node:assert/strict';
import {
  TranscriptState,
  itemStatusForTurnEnd,
  joinReasoningBlocks,
  joinTextBlocks,
  mapTurnEndReason,
  maxEventSeq,
  openTurnFromEvents,
  userItemIdForEvent,
  userItemIdForRequest,
} from '../src/transcript.js';

const T0 = 1_700_000_000_000;

function ev(type, seq, data, time = T0 + seq * 100) {
  return { type, seq, time, data };
}

function userMessage(seq, { id = `u${seq}`, rpcId, text = 'Hello', source = { kind: 'user' }, content } = {}) {
  return ev('user/message', seq, {
    id,
    role: 'user',
    source: { ...source, ...(rpcId ? { rpcId } : {}) },
    content: content ?? [{ type: 'text', text }],
  });
}

function assistantMessage(seq, { turn = 1, step = 1, text = 'Hi', reasoning = '', toolCalls = [], model = 'deepseek-flash', provider = 'deepseek-official', interrupted = false, id = `a_${turn}_${step}`, stream = [] } = {}) {
  const content = [];
  if (reasoning) content.push({ type: 'reasoning', text: reasoning });
  if (text) content.push({ type: 'text', text });
  for (const call of toolCalls) content.push({ type: 'tool-call', id: call.callId, name: call.name, arguments: call.arguments ?? '{}' });
  return ev('assistant/message', seq, {
    turn,
    step,
    message: { id, role: 'assistant', source: { kind: 'model', provider, model }, content },
    stream,
    ...(interrupted ? { interrupted: true } : {}),
  });
}

function toolCall(seq, { turn = 1, step = 1, callId = 'call_1', name = 'bash', args = '{"cmd":"ls"}' } = {}) {
  return ev('tool/call', seq, { turn, step, callId, name, arguments: args });
}

function toolResult(seq, { turn = 1, step = 1, callId = 'call_1', output = 'file.txt', isError = false } = {}) {
  return ev('tool/result', seq, {
    turn,
    step,
    message: { id: `tr_${callId}`, role: 'tool', toolCallId: callId, ...(isError ? { isError: true } : {}), content: [{ type: 'text', text: output }] },
  });
}

function turnStart(seq, turn = 1) {
  return ev('turn/start', seq, { turn });
}

function turnEnd(seq, turn = 1, reason = { kind: 'completed' }) {
  return ev('turn/end', seq, { turn, reason });
}

function streamFrames(attemptId, turn, step, { reasoning = [], text = [] } = {}) {
  const frames = [{ type: 'start', attemptId, revision: 1, startedAfterSeq: -1, turn, step }];
  let index = 0;
  for (const chunk of reasoning) {
    frames.push({ type: 'chunk', attemptId, revision: 1, index: index++, time: T0, chunk });
  }
  for (const chunk of text) {
    frames.push({ type: 'chunk', attemptId, revision: 1, index: index++, time: T0, chunk });
  }
  frames.push({ type: 'end', attemptId, revision: 1, index, outcome: { kind: 'committed', eventType: 'assistant/message', seq: 0 } });
  return frames;
}

/** Minimal client-side transcript reducer matching the AgentLAN protocol. */
function createClientTranscript() {
  const items = new Map();
  let order = [];
  return {
    apply(event) {
      if (event.type === 'transcript') {
        items.clear();
        order = [];
        for (const item of event.items) {
          items.set(item.id, item);
          order.push(item.id);
        }
        return;
      }
      if (event.type === 'assistant' || event.type === 'thinking' || event.type === 'tool') {
        if (!items.has(event.itemId)) order.push(event.itemId);
        items.set(event.itemId, event.item);
        return;
      }
      if (event.type === 'run' && ['finished', 'stopped', 'error'].includes(event.status)) {
        // A live client completes the turn timing from the terminal run event.
        for (const [id, item] of [...items]) {
          if (item.role !== 'user' || item.kind !== 'message' || item.runId !== event.runId) continue;
          const turn = {
            ...(item.turn ?? { startedAt: event.startedAt ?? item.createdAt }),
            ...(typeof event.endedAt === 'number' ? { endedAt: event.endedAt } : {}),
            status: event.status,
          };
          items.set(id, { ...item, turn });
        }
      }
    },
    snapshot() {
      return order.map((id) => items.get(id));
    },
  };
}

test('content helpers join text and reasoning blocks', () => {
  assert.equal(joinTextBlocks([{ type: 'text', text: 'a' }, { type: 'reasoning', text: 'r' }, { type: 'text', text: 'b' }]), 'ab');
  assert.equal(joinReasoningBlocks([{ type: 'text', text: 'a' }, { type: 'reasoning', text: 'r1' }, { type: 'reasoning', text: 'r2' }]), 'r1r2');
  assert.equal(joinTextBlocks(undefined), '');
  assert.equal(joinReasoningBlocks('nope'), '');
  assert.equal(userItemIdForRequest('req_abc'), 'user_req_abc');
});

test('historical transcript normalizes user, thinking, assistant, tool and error items', () => {
  const events = [
    turnStart(0, 1),
    // Injected context user messages and system/developer events are not chat items.
    ev('system/message', 1, { turn: 1, step: 1, message: { id: 's1', role: 'system', content: [{ type: 'text', text: 'system' }], source: { kind: 'system-prompt' } } }),
    ev('user/message', 2, { id: 'ctx1', role: 'user', source: { kind: 'instructions', form: 'instructions' }, content: [{ type: 'text', text: 'AGENTS.md content' }] }),
    userMessage(3, { id: 'msg_u1', rpcId: 'req_1', text: 'List files' }),
    assistantMessage(4, { turn: 1, step: 1, reasoning: 'Need the directory listing.', text: 'Sure, listing now.', toolCalls: [{ callId: 'call_1', name: 'bash', arguments: '{"cmd":"ls"}' }] }),
    toolCall(5, { turn: 1, step: 1, callId: 'call_1', name: 'bash', args: '{"cmd":"ls"}' }),
    toolResult(6, { turn: 1, step: 1, callId: 'call_1', output: 'file.txt' }),
    assistantMessage(7, { turn: 1, step: 2, text: 'Done: file.txt.' }),
    turnEnd(8, 1),
    // Compaction replacement events must not duplicate the original messages.
    ev('assistant/message', 9, { turn: 1, step: 1, message: { id: 'compact', role: 'assistant', source: { kind: 'model', provider: 'p', model: 'm' }, content: [{ type: 'text', text: 'summary' }] }, stream: [] }, T0 + 900),
    // Second turn with an error tool result.
    turnStart(10, 2),
    userMessage(11, { id: 'msg_u2', text: 'Run failing tool', source: { kind: 'user', rpcId: 'req_2' } }),
    toolCall(12, { turn: 2, step: 1, callId: 'call_2', name: 'fs_read', args: 'not-json' }),
    toolResult(13, { turn: 2, step: 1, callId: 'call_2', output: 'Permission denied', isError: true }),
    turnEnd(14, 2, { kind: 'error', error: { message: 'boom' } }),
  ];
  events[9].surfaceOp = { op: 'replace', startSeq: 4, endSeq: 4 };

  const state = TranscriptState.fromEvents('sess_1', events, { runIdForTurn: (turn) => `run_turn_${turn}` });
  const items = state.snapshot();
  assert.deepEqual(
    items.map((item) => [item.id, item.role, item.kind, item.status]),
    [
      ['user_req_1', 'user', 'message', 'complete'],
      ['think_1_1', 'assistant', 'thinking', 'complete'],
      ['asst_1_1', 'assistant', 'message', 'complete'],
      ['tool_call_1', 'assistant', 'tool', 'complete'],
      ['asst_1_2', 'assistant', 'message', 'complete'],
      ['user_req_2', 'user', 'message', 'complete'],
      ['tool_call_2', 'assistant', 'tool', 'failed'],
    ],
  );
  const [user1, think1, asst1, tool1, asst2, user2, tool2] = items;
  assert.equal(user1.text, 'List files');
  assert.equal(user1.runId, 'run_turn_1');
  assert.equal(think1.text, 'Need the directory listing.');
  assert.equal(asst1.text, 'Sure, listing now.');
  assert.equal(asst1.model, 'deepseek-flash');
  assert.deepEqual(tool1.tool, { callId: 'call_1', name: 'bash', input: { cmd: 'ls' }, output: 'file.txt', status: 'completed' });
  assert.equal(tool1.text, 'file.txt');
  assert.equal(asst2.text, 'Done: file.txt.');
  assert.equal(user2.text, 'Run failing tool');
  assert.equal(tool2.text, 'Permission denied');
  assert.equal(tool2.status, 'failed');
  assert.deepEqual(tool2.tool, { callId: 'call_2', name: 'fs_read', input: 'not-json', output: 'Permission denied', status: 'error' });
  assert.equal(state.lastSeq, 14);
});

test('user messages carry attachment descriptors and stable ids', () => {
  const events = [
    turnStart(0, 1),
    ev('user/message', 1, {
      id: 'msg_u1',
      role: 'user',
      source: { kind: 'user', rpcId: 'req_attach' },
      content: [
        { type: 'text', text: 'Look at these' },
        { type: 'image', attachment: { attachmentId: 'att_img', mediaType: 'image/png', bytes: 123, width: 10, height: 10, name: 'photo.png' } },
        { type: 'file', attachment: { attachmentId: 'att_file', name: 'report.pdf', bytes: 456 } },
      ],
    }),
    turnEnd(2, 1),
  ];
  const items = TranscriptState.fromEvents('s1', events).snapshot();
  assert.equal(items.length, 1);
  assert.equal(items[0].id, 'user_req_attach');
  assert.deepEqual(items[0].attachments, [
    { id: 'att_img', name: 'photo.png', mime: 'image/png', size: 123, kind: 'image' },
    { id: 'att_file', name: 'report.pdf', mime: 'application/octet-stream', size: 456, kind: 'file' },
  ]);
  const plain = TranscriptState.fromEvents('s1', [turnStart(0, 1), userMessage(1, { id: 'msg_plain', text: 'no rpc' }), turnEnd(2, 1)]).snapshot();
  assert.equal(plain[0].id, 'user_msg_plain');
  assert.equal(plain[0].attachments, undefined);
});

test('live event flow emits transcript, assistant, thinking and tool events', () => {
  const state = new TranscriptState('s1', { now: () => T0 + 9999 });
  state.ingestDurable(turnStart(0, 1));
  const userEvents = state.ingestDurable(userMessage(1, { rpcId: 'req_live', text: 'Hi there' }), { live: true });
  assert.equal(userEvents.length, 1);
  assert.equal(userEvents[0].type, 'transcript');
  assert.deepEqual(userEvents[0].items.map((item) => item.id), ['user_req_live']);
  // Replayed durable events are ignored by seq.
  assert.deepEqual(state.ingestDurable(userMessage(1, { rpcId: 'req_live', text: 'duplicate' }), { live: true }), []);

  const frames = [
    ...streamFrames('att_1', 1, 1, {
      reasoning: [{ type: 'block-start', index: 0, blockType: 'reasoning' }, { type: 'reasoning-delta', index: 0, text: 'Thinking ' }, { type: 'reasoning-delta', index: 0, text: 'hard' }],
      text: [{ type: 'block-start', index: 1, blockType: 'text' }, { type: 'text-delta', index: 1, text: 'Hel' }, { type: 'text-delta', index: 1, text: 'lo' }],
    }),
  ];
  const streamed = frames.flatMap((frame) => state.handleStreamFrame(frame));
  assert.deepEqual(
    streamed.map((event) => [event.type, event.itemId, event.delta, event.done]),
    [
      ['thinking', 'think_1_1', 'Thinking ', false],
      ['thinking', 'think_1_1', 'hard', false],
      ['assistant', 'asst_1_1', 'Hel', false],
      ['assistant', 'asst_1_1', 'lo', false],
    ],
  );
  assert.equal(streamed.at(-1).item.text, 'Hello');

  const committed = state.ingestDurable(assistantMessage(2, { turn: 1, step: 1, reasoning: 'Thinking hard', text: 'Hello', toolCalls: [{ callId: 'call_1', name: 'bash' }] }), { live: true });
  assert.deepEqual(committed.map((event) => [event.type, event.delta, event.done, event.item.status]), [
    ['thinking', '', true, 'complete'],
    ['assistant', '', true, 'complete'],
  ]);

  const callEvents = state.ingestDurable(toolCall(3, { callId: 'call_1', name: 'bash', args: '{"cmd":"pwd"}' }), { live: true });
  assert.equal(callEvents.length, 1);
  assert.equal(callEvents[0].type, 'tool');
  assert.equal(callEvents[0].done, false);
  assert.equal(callEvents[0].delta, '');
  assert.equal(callEvents[0].item.status, 'streaming');
  assert.deepEqual(callEvents[0].item.tool, { callId: 'call_1', name: 'bash', input: { cmd: 'pwd' }, status: 'running' });

  const resultEvents = state.ingestDurable(toolResult(4, { callId: 'call_1', output: '/home/me' }), { live: true });
  assert.equal(resultEvents.length, 1);
  assert.equal(resultEvents[0].done, true);
  assert.equal(resultEvents[0].delta, '/home/me');
  assert.equal(resultEvents[0].item.status, 'complete');
  assert.equal(resultEvents[0].item.tool.output, '/home/me');
  assert.equal(resultEvents[0].item.tool.status, 'completed');

  const endEvents = state.ingestDurable(turnEnd(5, 1), { live: true });
  assert.deepEqual(endEvents, []);
  assert.deepEqual(state.snapshot().map((item) => item.id), ['user_req_live', 'think_1_1', 'asst_1_1', 'tool_call_1']);
});

test('aborted turns and failed attempts close open streaming items', () => {
  const state = new TranscriptState('s1', { now: () => T0 + 500 });
  state.ingestDurable(turnStart(0, 1));
  state.ingestDurable(userMessage(1, { rpcId: 'req_x', text: 'go' }), { live: true });
  const frames = streamFrames('att_a', 1, 1, { text: [{ type: 'block-start', index: 0, blockType: 'text' }, { type: 'text-delta', index: 0, text: 'Partial' }] });
  for (const frame of frames) state.handleStreamFrame(frame);
  const aborted = state.ingestDurable(turnEnd(2, 1, { kind: 'aborted', reason: { kind: 'user' } }), { live: true });
  assert.equal(aborted.length, 1);
  assert.equal(aborted[0].type, 'assistant');
  assert.equal(aborted[0].done, true);
  assert.equal(aborted[0].item.status, 'stopped');
  assert.equal(aborted[0].item.text, 'Partial');

  // A failed attempt marks its open streaming item failed; a later retry may reuse the item id.
  const retry = new TranscriptState('s1', { now: () => T0 });
  retry.ingestDurable(turnStart(0, 1));
  for (const frame of streamFrames('att_b', 1, 1, { text: [{ type: 'block-start', index: 0, blockType: 'text' }, { type: 'text-delta', index: 0, text: 'Draft' }] })) retry.handleStreamFrame(frame);
  const failed = retry.ingestDurable(ev('assistant/attempt', 1, { turn: 1, step: 1, stream: [] }), { live: true });
  assert.equal(failed.length, 1);
  assert.equal(failed[0].done, true);
  assert.equal(failed[0].item.status, 'failed');
  assert.equal(failed[0].delta, '');
  // New attempt for the same step resets the stale failed text when streaming restarts.
  retry.handleStreamFrame({ type: 'start', attemptId: 'att_c', revision: 1, turn: 1, step: 1 });
  const restarted = retry.handleStreamFrame({ type: 'chunk', attemptId: 'att_c', revision: 1, index: 0, time: T0, chunk: { type: 'text-delta', index: 0, text: 'Fresh' } });
  assert.equal(restarted[0].item.text, 'Fresh');
  assert.equal(restarted[0].item.status, 'streaming');
  // Turn ends with an error: remaining streaming items fail.
  const endFail = retry.ingestDurable(turnEnd(2, 1, { kind: 'error', error: { message: 'nope' } }), { live: true });
  assert.equal(endFail.length, 1);
  assert.equal(endFail[0].item.status, 'failed');
});

test('stream frames for unknown attempts and non-delta chunks are ignored', () => {
  const state = new TranscriptState('s1');
  assert.deepEqual(state.handleStreamFrame(null), []);
  assert.deepEqual(state.handleStreamFrame({ type: 'start', attemptId: 'a', turn: 1, step: 1 }), []);
  assert.deepEqual(state.handleStreamFrame({ type: 'chunk', attemptId: 'unknown', revision: 1, index: 0, time: T0, chunk: { type: 'text-delta', index: 0, text: 'x' } }), []);
  assert.deepEqual(
    state.handleStreamFrame({ type: 'chunk', attemptId: 'a', revision: 1, index: 0, time: T0, chunk: { type: 'text-delta', index: 0, text: '' } }),
    [],
  );
  assert.deepEqual(
    state.handleStreamFrame({ type: 'chunk', attemptId: 'a', revision: 1, index: 1, time: T0, chunk: { type: 'tool-call-delta', index: 1, id: 'c1', argumentsDelta: '{}' } }),
    [],
  );
  assert.deepEqual(state.handleStreamFrame({ type: 'end', attemptId: 'a', revision: 1, index: 2, outcome: { kind: 'abandoned' } }), []);
  assert.equal(state.snapshot().length, 0);
});

test('turn-end reason mapping, open turn detection and max seq', () => {
  assert.deepEqual(mapTurnEndReason({ kind: 'completed' }), { status: 'finished' });
  assert.deepEqual(mapTurnEndReason({ kind: 'max-tokens' }), { status: 'finished' });
  assert.deepEqual(mapTurnEndReason({ kind: 'blocked' }), { status: 'finished' });
  assert.deepEqual(mapTurnEndReason({ kind: 'aborted', reason: { kind: 'user' } }), { status: 'stopped' });
  assert.deepEqual(mapTurnEndReason({ kind: 'interrupted' }), { status: 'stopped' });
  assert.deepEqual(mapTurnEndReason({ kind: 'error', error: { message: 'provider down' } }), {
    status: 'error',
    error: { code: 'bad-request', message: 'provider down' },
  });
  assert.deepEqual(mapTurnEndReason({ kind: 'error' }), { status: 'error', error: { code: 'bad-request', message: 'The DSH run failed.' } });
  assert.deepEqual(mapTurnEndReason(undefined), { status: 'finished' });

  assert.equal(itemStatusForTurnEnd({ kind: 'aborted' }), 'stopped');
  assert.equal(itemStatusForTurnEnd({ kind: 'error' }), 'failed');
  assert.equal(itemStatusForTurnEnd({ kind: 'completed' }), 'complete');

  assert.equal(openTurnFromEvents([turnStart(0, 1), turnEnd(1, 1)]), null);
  const open = openTurnFromEvents([turnStart(0, 1), turnEnd(1, 1), turnStart(2, 2), userMessage(3), turnStart(4, 2.5)]);
  assert.equal(open.turn, 2.5);
  assert.equal(open.startedAt, T0 + 400);
  assert.equal(openTurnFromEvents([turnStart(0, 3), ev('turn/end', 1, { turn: 2, reason: { kind: 'completed' } })]).turn, 3);
  assert.equal(maxEventSeq([]), -1);
  assert.equal(maxEventSeq([{ seq: 2 }, { seq: 9 }, { seq: 4 }]), 9);
});

test('live replay round-trips to the historical transcript (normalized events round-trip)', () => {
  const historyBeforeTurn2Answer = [
    turnStart(0, 1),
    userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'Please check the folder' }),
    assistantMessage(2, { turn: 1, step: 1, reasoning: 'I should inspect it first.', text: 'Sure.', toolCalls: [{ callId: 'call_1', name: 'bash', arguments: '{"cmd":"ls"}' }] }),
    toolCall(3, { turn: 1, step: 1, callId: 'call_1', name: 'bash', args: '{"cmd":"ls"}' }),
    toolResult(4, { turn: 1, step: 1, callId: 'call_1', output: 'one.txt\ntwo.txt' }),
    assistantMessage(5, { turn: 1, step: 2, text: 'There are two files: one.txt and two.txt.' }),
    turnEnd(6, 1, { kind: 'completed' }),
    turnStart(7, 2),
    userMessage(8, { id: 'msg_u2', rpcId: 'req_2', text: 'Now a long streamed answer' }),
  ];
  // Turn 2's answer arrives through streaming frames followed by the durable commit.
  const frames = streamFrames('att_2', 2, 1, {
    reasoning: [{ type: 'block-start', index: 0, blockType: 'reasoning' }, { type: 'reasoning-delta', index: 0, text: 'planning ' }, { type: 'reasoning-delta', index: 0, text: 'answer' }],
    text: [{ type: 'block-start', index: 1, blockType: 'text' }, { type: 'text-delta', index: 1, text: 'Streamed ' }, { type: 'text-delta', index: 1, text: 'answer' }],
  });
  // Real DSH assistant/message events carry the compact stream with the same
  // chunk timestamps as the live frames; a history rebuild uses these start
  // times so live and historical items round-trip exactly.
  const turn2Stream = [
    { type: 'chunk', time: T0, chunk: { type: 'block-start', index: 0, blockType: 'reasoning' } },
    { type: 'reasoning-chunks', time0: T0, index: 0, dt: [0, 0], texts: ['planning ', 'answer'] },
    { type: 'chunk', time: T0, chunk: { type: 'block-start', index: 1, blockType: 'text' } },
    { type: 'text-chunks', time0: T0, index: 1, dt: [0, 0], texts: ['Streamed ', 'answer'] },
  ];
  const fullEvents = [
    ...historyBeforeTurn2Answer,
    assistantMessage(9, { turn: 2, step: 1, reasoning: 'planning answer', text: 'Streamed answer', stream: turn2Stream }),
    turnEnd(10, 2, { kind: 'completed' }),
  ];
  const historical = TranscriptState.fromEvents('s1', fullEvents, { runIdForTurn: (turn) => `run_turn_${turn}` }).snapshot();

  const live = new TranscriptState('s1', { now: () => T0 + 5000, runIdForTurn: (turn) => `run_turn_${turn}` });
  const client = createClientTranscript();
  for (const event of fullEvents) {
    if (event.type === 'assistant/message' && event.data.turn === 2) {
      for (const frame of frames) {
        for (const outgoing of live.handleStreamFrame(frame)) client.apply(outgoing);
      }
    }
    for (const outgoing of live.ingestDurable(event, { live: true })) client.apply(outgoing);
    if (event.type === 'turn/end') {
      client.apply({
        type: 'run',
        runId: `run_turn_${event.data.turn}`,
        status: mapTurnEndReason(event.data.reason).status,
        endedAt: event.time,
      });
    }
  }
  assert.deepEqual(client.snapshot(), historical);
  assert.deepEqual(live.snapshot(), historical);
  assert.equal(historical.length, 8);
  assert.deepEqual(
    historical.map((item) => [item.id, item.kind]),
    [
      ['user_req_1', 'message'],
      ['think_1_1', 'thinking'],
      ['asst_1_1', 'message'],
      ['tool_call_1', 'tool'],
      ['asst_1_2', 'message'],
      ['user_req_2', 'message'],
      ['think_2_1', 'thinking'],
      ['asst_2_1', 'message'],
    ],
  );
});

test('user item ids from durable events and delivery overlays on transcript state', () => {
  assert.equal(userItemIdForEvent(userMessage(3, { id: 'msg_u1', rpcId: 'req_1' })), 'user_req_1');
  assert.equal(userItemIdForEvent(userMessage(4, { id: 'msg_u2' })), 'user_msg_u2');
  assert.equal(userItemIdForEvent(ev('user/message', 7, { role: 'user', source: { kind: 'user' }, content: [] })), 'user_evt_7');

  const state = new TranscriptState('s1', { runIdForTurn: (turn) => `run_${turn}` });
  state.ingestDurable(turnStart(0, 1));
  state.ingestDurable(userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'First' }));
  state.ingestDurable(turnEnd(2, 1));
  state.ingestDurable(turnStart(3, 2));
  state.ingestDurable(userMessage(4, { id: 'msg_u2', rpcId: 'req_2', text: 'Second' }));
  assert.equal(state.findUserItemIdForRun('run_1'), 'user_req_1');
  assert.equal(state.findUserItemIdForRun('run_2'), 'user_req_2');
  assert.equal(state.findUserItemIdForRun('run_missing'), undefined);

  // Delivery overlays merge in place and untouched non-user items are ignored.
  assert.equal(state.setDelivery('asst_1_1', { sentAt: 1 }), false);
  assert.equal(state.setDelivery('user_req_1', { sentAt: 10 }), true);
  assert.equal(state.setDelivery('user_req_1', { readAt: 20 }), true);
  assert.deepEqual(state.snapshot().find((item) => item.id === 'user_req_1').delivery, { sentAt: 10, readAt: 20 });
  assert.equal(state.snapshot().find((item) => item.id === 'user_req_2').delivery, undefined);
  assert.equal(state.setDelivery('user_req_1', {}), true);
  assert.deepEqual(state.snapshot().find((item) => item.id === 'user_req_1').delivery, { sentAt: 10, readAt: 20 });
});

test('turn timing is attached to user items from durable turn start/end events', () => {
  const events = [
    turnStart(0, 1),
    userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'First' }),
    assistantMessage(2, { turn: 1, step: 1, text: 'Answer one' }),
    turnEnd(3, 1, { kind: 'completed' }),
    turnStart(4, 2),
    userMessage(5, { id: 'msg_u2', rpcId: 'req_2', text: 'Second' }),
    turnEnd(6, 2, { kind: 'error', error: { message: 'boom' } }),
    turnStart(7, 3),
    userMessage(8, { id: 'msg_u3', rpcId: 'req_3', text: 'Third' }),
    turnEnd(9, 3, { kind: 'aborted', reason: { kind: 'user' } }),
    turnStart(10, 4),
    userMessage(11, { id: 'msg_u4', rpcId: 'req_4', text: 'Still running' }),
  ];
  const users = TranscriptState.fromEvents('s1', events).snapshot().filter((item) => item.role === 'user');
  assert.deepEqual(users.map((item) => item.turn), [
    { startedAt: T0, endedAt: T0 + 300, status: 'finished' },
    { startedAt: T0 + 400, endedAt: T0 + 600, status: 'error' },
    { startedAt: T0 + 700, endedAt: T0 + 900, status: 'stopped' },
    { startedAt: T0 + 1000, status: 'running' },
  ]);

  // Further end reasons map through the same run-status vocabulary.
  const maxTokens = TranscriptState.fromEvents('s2', [
    turnStart(0, 1),
    userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'Long answer' }),
    turnEnd(2, 1, { kind: 'max-tokens' }),
  ]);
  assert.deepEqual(maxTokens.snapshot()[0].turn, { startedAt: T0, endedAt: T0 + 200, status: 'finished' });

  // A live state updates the existing user item when the turn ends.
  const live = new TranscriptState('s1');
  live.ingestDurable(turnStart(0, 1));
  live.ingestDurable(userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'Live' }));
  assert.deepEqual(live.snapshot()[0].turn, { startedAt: T0, status: 'running' });
  live.ingestDurable(turnEnd(2, 1, { kind: 'completed' }));
  assert.deepEqual(live.snapshot()[0].turn, { startedAt: T0, endedAt: T0 + 200, status: 'finished' });

  // Without a turn/start timestamp the host does not invent timing.
  const untimed = TranscriptState.fromEvents('s3', [userMessage(0, { id: 'msg_u1', rpcId: 'req_1', text: 'No turn start' })]);
  assert.equal(untimed.snapshot()[0].turn, undefined);
  const noEndTime = TranscriptState.fromEvents('s4', [
    { type: 'turn/start', seq: 0, data: { turn: 1 } },
    { type: 'user/message', seq: 1, data: { id: 'msg_u1', role: 'user', source: { kind: 'user', rpcId: 'req_1' }, content: [{ type: 'text', text: 'No times' }] } },
  ]);
  assert.equal(noEndTime.snapshot()[0].turn, undefined);
});

// ----------------------------------------------------- agent updates (v1.3) --

function agentMessageEvent(seq, source, content, { id = `agent_${seq}` } = {}) {
  return ev('user/message', seq, {
    id,
    role: 'user',
    source,
    content: Array.isArray(content) ? content : [{ type: 'text', text: content }],
  });
}

function catalogEvent(seq, { childId, label, childCreatedAt = T0 + seq * 100, mode = 'continuable' }) {
  return ev('subagent/catalog', seq, { version: 0, childId, childCreatedAt, mode, label });
}

function teamCreateEvents(
  callSeq,
  resultSeq,
  { callId = 'call_create', teamId = 'sample-team', teamName = 'sample-team', phase = 'staged', members, description = 'Ship AgentLAN v1.3', output, isError = false, meta } = {},
) {
  const planMembers = members ?? [
    { name: 'host', role: 'Host protocol and harness engineer' },
    { name: 'android', role: 'Android app engineer' },
  ];
  const planTasks = [{ id: 'host-agent-team-updates', subject: 'Expose agent updates', assignee: 'host' }];
  const args = JSON.stringify({
    name: teamName,
    description,
    approval: 'required',
    plan: { members: planMembers, tasks: planTasks },
  });
  return [
    toolCall(callSeq, { turn: 1, step: 1, callId, name: 'agent_teams_create', args }),
    ev('tool/result', resultSeq, {
      turn: 1,
      step: 1,
      message: {
        id: `tr_${callId}`,
        role: 'tool',
        source: { kind: 'tool', callId },
        toolCallId: callId,
        ...(isError ? { isError: true } : {}),
        content: [
          {
            type: 'text',
            text:
              output ??
              `Team "${teamName}" plan created under /repo/.agent-teams/${teamId}. It is staged: finish the roster and DAG, then wait for the user to edit and approve it.`,
          },
        ],
      },
      ...(isError
        ? {}
        : {
            meta: meta ?? {
              team_id: teamId,
              team_name: teamName,
              captain_session_id: 'sess_1',
              phase,
              members: planMembers.map((member) => ({ id: '', name: member.name, role: member.role, status: 'idle' })),
            },
          }),
    }),
  ];
}

test('subagent and Agent Teams events normalize into collapsed agentUpdate rows in history and live', () => {
  const events = [
    turnStart(0, 1),
    userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'Start the team' }),
    ...teamCreateEvents(2, 3),
    assistantMessage(4, { turn: 1, step: 1, text: 'Plan created.' }),
    turnEnd(5, 1),
    catalogEvent(6, { childId: 'child-host', label: 'agent-teams:sample-team:host' }),
    catalogEvent(7, { childId: 'child-native', label: 'Research the docs' }),
    turnStart(8, 2),
    agentMessageEvent(
      9,
      { kind: 'agent-teams' },
      'AgentTeams message from member host:\n\n[Source task t1, attempt_id att-1, status=completed]\nt1 completed (attempt 1).\n\nDelivered the sandbox policy.',
    ),
    agentMessageEvent(
      10,
      {
        kind: 'subagent-settled',
        form: 'notice',
        summary: 'Background subagent child-host finished and will do no further work unless you send it more.',
        senderSessionId: 'child-host',
      },
      'Background subagent child-host finished and will do no further work unless you send it more.\nIts closing message:\nTask t1 complete.',
    ),
    agentMessageEvent(
      11,
      { kind: 'agent-teams' },
      'The user approved the staged AgentTeams plan "sample-team" from the pre-run review UI.\nApproval has committed.',
    ),
    agentMessageEvent(12, { kind: 'agent-message', form: 'relay', senderSessionId: 'child-native' }, 'Docs research notes.'),
    agentMessageEvent(
      13,
      { kind: 'team-message', teamId: 'native-team', messageId: 'tm_1', senderId: 'child-host', senderName: 'host' },
      'Please check the release notes.',
    ),
    agentMessageEvent(
      14,
      {
        kind: 'subagent-settled',
        form: 'notice',
        summary: 'Background subagent child-native failed before it finished.',
        senderSessionId: 'child-native',
      },
      'Background subagent child-native failed before it finished.\nIt left no closing message.',
    ),
    // Non-agent injected context stays out of the transcript.
    agentMessageEvent(15, { kind: 'runtime-context', form: 'snapshot' }, 'Current runtime context.'),
    assistantMessage(16, { turn: 2, step: 1, text: 'Coordinated.' }),
    turnEnd(17, 2),
  ];
  const options = { runIdForTurn: (turn) => `run_turn_${turn}` };
  const history = TranscriptState.fromEvents('s1', events, options);
  const items = history.snapshot();

  const updates = items.filter((item) => item.agentUpdate !== undefined);
  assert.deepEqual(updates.map((item) => item.agentUpdate.type), [
    'teamCreated',
    'memberMessage',
    'subagentSettled',
    'teamNotice',
    'agentMessage',
    'teamMessage',
    'subagentSettled',
  ]);
  // Update rows are system items outside the human/assistant messages.
  assert.ok(updates.every((item) => item.role === 'system' && item.kind === 'notice' && item.status === 'complete'));
  assert.ok(updates.every((item) => item.id.startsWith('update_')));
  // The non-agent runtime-context message produced no row.
  assert.equal(items.some((item) => item.text.includes('Current runtime context')), false);

  const [teamCreated, member, settled, approval, agentMsg, teamMsg, failed] = updates;
  assert.equal(teamCreated.id, 'update_3');
  assert.equal(teamCreated.runId, 'run_turn_1');
  assert.deepEqual(teamCreated.agentUpdate, {
    family: 'agentTeam',
    type: 'teamCreated',
    title: 'Agent team created',
    label: 'sample-team',
    summary: 'Ship AgentLAN v1.3',
    status: 'pending',
    statusLabel: 'Staged',
    team: { id: 'sample-team', name: 'sample-team' },
    members: [
      { name: 'host', role: 'Host protocol and harness engineer', status: 'idle' },
      { name: 'android', role: 'Android app engineer', status: 'idle' },
    ],
    tasks: [{ id: 'host-agent-team-updates', subject: 'Expose agent updates', assignee: 'host' }],
    turn: 1,
    groupId: 'team:sample-team',
    order: 3,
    startedAt: T0 + 200,
  });
  assert.match(teamCreated.text, /^Team "sample-team" plan created/);

  assert.equal(member.id, 'update_9');
  assert.equal(member.runId, 'run_turn_2');
  assert.deepEqual(member.agentUpdate, {
    family: 'agentTeam',
    type: 'memberMessage',
    title: 'Agent Teams message',
    label: 'host',
    summary: 't1 completed (attempt 1).',
    status: 'completed',
    statusLabel: 'Completed',
    actor: { name: 'host', sessionId: 'child-host' },
    team: { id: 'sample-team', name: 'sample-team' },
    task: { id: 't1', attemptId: 'att-1', status: 'completed' },
    turn: 2,
    groupId: 'team:sample-team',
    order: 9,
    startedAt: T0 + 600,
  });
  assert.match(member.text, /^AgentTeams message from member host:/);

  assert.equal(settled.id, 'update_10');
  assert.deepEqual(settled.agentUpdate, {
    family: 'subagent',
    type: 'subagentSettled',
    title: 'Subtask status updated',
    label: 'host',
    summary: 'Background subagent host finished and will do no further work unless you send it more.',
    status: 'completed',
    statusLabel: 'Completed',
    actor: { name: 'host', sessionId: 'child-host' },
    team: { id: 'sample-team', name: 'sample-team' },
    turn: 2,
    groupId: 'team:sample-team',
    order: 10,
    startedAt: T0 + 600,
  });
  assert.match(settled.text, /Its closing message:\nTask t1 complete\./);

  assert.deepEqual(approval.agentUpdate, {
    family: 'agentTeam',
    type: 'teamNotice',
    title: 'Agent Teams notice',
    label: 'sample-team',
    summary: 'The user approved the staged AgentTeams plan "sample-team" from the pre-run review UI.',
    status: 'running',
    statusLabel: 'Approved',
    team: { name: 'sample-team' },
    turn: 2,
    groupId: 'team:sample-team',
    order: 11,
  });

  assert.deepEqual(agentMsg.agentUpdate, {
    family: 'subagent',
    type: 'agentMessage',
    title: 'Task message received',
    label: 'Research the docs',
    summary: 'Docs research notes.',
    actor: { name: 'Research the docs', sessionId: 'child-native' },
    turn: 2,
    groupId: 'subagent:child-native',
    order: 12,
    startedAt: T0 + 700,
  });

  assert.deepEqual(teamMsg.agentUpdate, {
    family: 'agentTeam',
    type: 'teamMessage',
    title: 'Team message received',
    label: 'host',
    summary: 'Please check the release notes.',
    actor: { name: 'host', sessionId: 'child-host' },
    team: { id: 'native-team' },
    turn: 2,
    groupId: 'team:native-team',
    order: 13,
  });

  assert.equal(failed.agentUpdate.status, 'failed');
  assert.equal(failed.agentUpdate.statusLabel, 'Failed');
  assert.equal(failed.agentUpdate.label, 'Research the docs');
  assert.equal(failed.agentUpdate.summary, 'Background subagent Research the docs failed before it finished.');

  // Live ingestion produces the same snapshot as history and emits transcript
  // snapshots for message updates and the team card.
  const live = new TranscriptState('s1', options);
  const emitted = [];
  for (const event of events) emitted.push(...live.ingestDurable(event, { live: true }));
  assert.deepEqual(live.snapshot(), items);
  const transcriptEvents = emitted.filter((event) => event.type === 'transcript');
  assert.equal(
    transcriptEvents.some((event) => event.items.some((item) => item.id === 'update_3')),
    true,
  );
  assert.equal(
    transcriptEvents.some((event) => event.items.some((item) => item.id === 'update_9')),
    true,
  );
  assert.equal(emitted.some((event) => event.type === 'tool' && event.itemId === 'tool_call_create'), true);
});

test('agent updates are omitted when the capability is disabled or the update is not useful', () => {
  const events = [
    turnStart(0, 1),
    userMessage(1, { id: 'msg_u1', rpcId: 'req_1', text: 'Hello' }),
    ...teamCreateEvents(2, 3, { isError: true }),
    agentMessageEvent(
      4,
      { kind: 'subagent-settled', form: 'notice', summary: 'Background subagent c1 was stopped before it finished.', senderSessionId: 'c1' },
      'Background subagent c1 was stopped before it finished.',
    ),
    agentMessageEvent(5, { kind: 'agent-teams' }, 'AgentTeams message from member dev:\n\nNo source task.'),
    turnEnd(6, 1),
  ];
  const disabled = TranscriptState.fromEvents('s1', events, { agentUpdates: false });
  assert.equal(disabled.snapshot().some((item) => item.agentUpdate !== undefined), false);
  assert.equal(disabled.snapshot().filter((item) => item.kind === 'message').length, 1);

  const enabled = TranscriptState.fromEvents('s1', events);
  const updates = enabled.snapshot().filter((item) => item.agentUpdate !== undefined);
  // An errored create produces no team card.
  assert.equal(updates.some((item) => item.agentUpdate.type === 'teamCreated'), false);
  // The stopped settlement is reported as stopped, not completed.
  const stopped = updates.find((item) => item.agentUpdate.type === 'subagentSettled');
  assert.equal(stopped.agentUpdate.status, 'stopped');
  assert.equal(stopped.agentUpdate.statusLabel, 'Stopped');
  assert.equal(stopped.agentUpdate.label, undefined);
  assert.equal(stopped.agentUpdate.actor.sessionId, 'c1');
  // A member message without a source-task header still yields a row, without status/task.
  const member = updates.find((item) => item.agentUpdate.type === 'memberMessage');
  assert.equal(member.agentUpdate.label, 'dev');
  assert.equal(member.agentUpdate.summary, 'No source task.');
  assert.equal(member.agentUpdate.status, undefined);
  assert.equal(member.agentUpdate.task, undefined);
  assert.equal(member.agentUpdate.groupId, 'member:dev');

  // A successful create without a session catalog still produces the card.
  const noCatalog = TranscriptState.fromEvents('s2', [
    turnStart(0, 1),
    ...teamCreateEvents(1, 2, { phase: 'running', teamId: 'auto-team', teamName: 'Auto Team' }),
  ]);
  const card = noCatalog.snapshot().find((item) => item.agentUpdate !== undefined);
  assert.equal(card.agentUpdate.status, 'running');
  assert.equal(card.agentUpdate.statusLabel, 'Running');
  assert.equal(card.agentUpdate.label, 'Auto Team');
});

test('tool results preserve attachment metadata, bound large output and fall back to error.reason', () => {
  const attachmentContent = [
    { type: 'text', text: '<path>/tmp/render.png</path>' },
    { type: 'image', attachment: { attachmentId: 'sha256:img', mediaType: 'image/png', bytes: 44, name: 'render.png' } },
    { type: 'file', attachment: { attachmentId: 'sha256:file', name: 'report.pdf', bytes: 100 } },
  ];
  const state = TranscriptState.fromEvents('s1', [
    toolCall(1, { callId: 'call_att', name: 'document_render' }),
    ev('tool/result', 2, {
      turn: 1,
      step: 1,
      message: { id: 'tr_att', role: 'tool', toolCallId: 'call_att', content: attachmentContent },
    }),
    toolCall(3, { callId: 'call_err', name: 'read' }),
    ev('tool/result', 4, {
      turn: 1,
      step: 1,
      message: { id: 'tr_err', role: 'tool', toolCallId: 'call_err', isError: true, content: [] },
      error: { name: 'FsError', code: 'ENOENT', reason: 'That file does not exist.' },
    }),
    toolCall(5, { callId: 'call_big', name: 'bash' }),
    ev('tool/result', 6, {
      turn: 1,
      step: 1,
      message: { id: 'tr_big', role: 'tool', toolCallId: 'call_big', content: [{ type: 'text', text: 'y'.repeat(262150) }] },
    }),
  ]);
  const items = state.snapshot();
  const render = items.find((item) => item.id === 'tool_call_att');
  assert.equal(render.text, '<path>/tmp/render.png</path>');
  assert.deepEqual(render.tool.attachments, [
    { id: 'sha256:img', name: 'render.png', mime: 'image/png', size: 44, kind: 'image' },
    { id: 'sha256:file', name: 'report.pdf', mime: 'application/octet-stream', size: 100, kind: 'file' },
  ]);
  assert.equal('outputTruncated' in render.tool, false);

  const failed = items.find((item) => item.id === 'tool_call_err');
  assert.equal(failed.status, 'failed');
  assert.equal(failed.tool.status, 'error');
  assert.equal(failed.text, 'That file does not exist.');
  assert.equal(failed.tool.output, 'That file does not exist.');

  const big = items.find((item) => item.id === 'tool_call_big');
  assert.equal(big.tool.outputTruncated, true);
  assert.equal(big.tool.outputSize, 262150);
  assert.ok(big.text.length > 262144);
  assert.match(big.text, /\[Output truncated by AgentLAN: showing first 262144 of 262150 characters\.\]$/);
  assert.equal(big.tool.output, big.text);
});

test('DSH 0.4 team mode classifies agent updates from the root Session', () => {
  const events = [
    ev('subagent/catalog', 1, { version: 3, childId: 'child-a', label: 'Review the patch', name: 'reviewer', childCreatedAt: T0 + 50 }),
    turnStart(2, 1),
    agentMessageEvent(
      3,
      { kind: 'agent-message', form: 'relay', senderSessionId: 'child-a' },
      'Agent reviewer sent a message: \n\nPlease check the diff.',
    ),
    agentMessageEvent(
      4,
      {
        kind: 'subagent-settled',
        form: 'notice',
        summary: 'Background subagent reviewer finished and will do no further work unless you send it more.',
        stopReason: 'completed',
        senderSessionId: 'child-a',
      },
      'Background subagent reviewer finished and will do no further work unless you send it more.\nIt left no closing message.',
    ),
    turnEnd(5, 1),
  ];
  const teamOn = TranscriptState.fromEvents('root-1', events, {
    teamEnabled: () => true,
    rootSessionId: 'root-1',
  }).snapshot();
  const relay = teamOn.find((item) => item.agentUpdate?.type === 'agentMessage');
  assert.equal(relay.agentUpdate.family, 'agentTeam');
  assert.equal(relay.agentUpdate.groupId, 'team:root-1');
  assert.equal(relay.agentUpdate.label, 'reviewer');
  const settled = teamOn.find((item) => item.agentUpdate?.type === 'subagentSettled');
  assert.equal(settled.agentUpdate.family, 'agentTeam');
  assert.equal(settled.agentUpdate.groupId, 'team:root-1');
  assert.equal(settled.agentUpdate.title, 'Subagent run completed');
  assert.equal(settled.agentUpdate.status, 'completed');

  const teamOff = TranscriptState.fromEvents('root-1', events, {
    teamEnabled: () => false,
    rootSessionId: 'root-1',
  }).snapshot();
  const offRelay = teamOff.find((item) => item.agentUpdate?.type === 'agentMessage');
  assert.equal(offRelay.agentUpdate.family, 'subagent');
  assert.equal(offRelay.agentUpdate.groupId, 'subagent:child-a');
});
