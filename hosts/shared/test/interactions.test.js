import test from 'node:test';
import assert from 'node:assert/strict';
import { HostError, InteractionStore, normalizeInteraction } from '../src/index.js';

function makeClock(start = 1_000) {
  let now = start;
  const fn = () => now;
  fn.advance = (ms) => {
    now += ms;
  };
  return fn;
}

function confirmRequest(id, extra = {}) {
  return {
    id,
    kind: 'confirm',
    title: 'Run command',
    prompt: 'Allow bash?',
    createdAt: 500,
    ...extra,
  };
}

test('InteractionStore registers pending interactions per session', () => {
  const store = new InteractionStore();
  const added = store.add(confirmRequest('i1'), { sessionId: 's1' });
  assert.equal(added.status, 'pending');
  assert.deepEqual(added.options, [
    { id: 'yes', label: 'Yes' },
    { id: 'no', label: 'No' },
  ]);
  store.add(
    {
      id: 'i2',
      kind: 'questions',
      prompt: 'Plan',
      createdAt: 501,
      questions: [{ id: 'q1', prompt: 'Proceed?', kind: 'confirm' }],
    },
    { sessionId: 's2' },
  );
  const text = store.add({ id: 'i3', kind: 'text', prompt: 'Name?', createdAt: 502 }, { sessionId: 's1' });
  assert.equal(text.status, 'pending');

  assert.equal(store.get('i1').id, 'i1');
  assert.equal(store.get('missing'), null);
  assert.equal(store.isPending('i1'), true);
  assert.equal(store.pendingCount('s1'), 2);
  assert.equal(store.pendingCount('s2'), 1);
  assert.deepEqual(store.pendingInteractions('s1').map((item) => item.id), ['i1', 'i3']);
  assert.deepEqual(
    store.listPending().map((entry) => [entry.sessionId, entry.interaction.id]),
    [
      ['s1', 'i1'],
      ['s2', 'i2'],
      ['s1', 'i3'],
    ],
  );
  assert.deepEqual(store.listPending({ sessionId: 's2' }).map((entry) => entry.interaction.id), ['i2']);

  assert.throws(() => store.add(confirmRequest('i1'), { sessionId: 's1' }), /already exists/);
  assert.throws(() => store.add(confirmRequest('i4')), TypeError);
  assert.throws(() => store.add(confirmRequest('i5', { status: 'answered' }), { sessionId: 's1' }), TypeError);
  assert.throws(() => store.add(confirmRequest('i6', { resolution: { status: 'answered' } }), { sessionId: 's1' }), TypeError);
  assert.throws(() => store.add(null, { sessionId: 's1' }), TypeError);
  assert.throws(() => store.add({ id: 'bad', kind: 'choice', prompt: 'p', createdAt: 1 }, { sessionId: 's1' }), TypeError);
});

test('the first accepted answer settles an interaction, later answers are interaction-closed', () => {
  const clock = makeClock(2_000);
  const store = new InteractionStore({ now: clock });
  store.add(confirmRequest('i1'), { sessionId: 's1' });

  const settled = store.answer({ sessionId: 's1', interactionId: 'i1', answer: { optionId: 'yes' }, answeredBy: 'Pixel' });
  assert.equal(settled.status, 'answered');
  assert.deepEqual(settled.resolution, {
    status: 'answered',
    answer: { optionId: 'yes' },
    answeredAt: 2_000,
    answeredBy: 'Pixel',
  });
  assert.equal(store.pendingCount('s1'), 0);
  assert.equal(store.isPending('i1'), false);
  assert.deepEqual(store.pendingInteractions('s1'), []);

  // A competing client (second answer) loses deterministically.
  assert.throws(
    () => store.answer({ sessionId: 's1', interactionId: 'i1', answer: { optionId: 'no' } }),
    (error) => error instanceof HostError && error.code === 'interaction-closed',
  );
  assert.equal(store.get('i1').resolution.answer.optionId, 'yes');

  // Wrong session and unknown ids are not-found.
  assert.throws(
    () => store.answer({ sessionId: 's2', interactionId: 'i1', answer: { optionId: 'yes' } }),
    (error) => error instanceof HostError && error.code === 'not-found',
  );
  assert.throws(
    () => store.answer({ sessionId: 's1', interactionId: 'nope', answer: { optionId: 'yes' } }),
    (error) => error instanceof HostError && error.code === 'not-found',
  );
});

test('invalid answers do not settle an interaction', () => {
  const store = new InteractionStore();
  store.add(confirmRequest('i1', { options: [{ id: 'allow', label: 'Allow' }, { id: 'deny', label: 'Deny' }] }), { sessionId: 's1' });
  store.add({ id: 'i2', kind: 'questions', prompt: 'Plan', createdAt: 1, questions: [{ id: 'q1', prompt: 'Proceed?', kind: 'confirm' }] }, { sessionId: 's1' });
  store.add({ id: 'i3', kind: 'editor', prompt: 'Edit', createdAt: 1, allowEmpty: true }, { sessionId: 's1' });

  for (const [interactionId, answer] of [
    ['i1', { optionId: 'yes' }],
    ['i1', { text: 'allow' }],
    ['i2', { answers: [{ questionId: 'q9', optionId: 'yes' }] }],
    ['i2', { optionId: 'yes' }],
    ['i3', { optionId: 'yes' }],
  ]) {
    assert.throws(
      () => store.answer({ sessionId: 's1', interactionId, answer }),
      (error) => error instanceof HostError && error.code === 'bad-request',
      `${interactionId} ${JSON.stringify(answer)}`,
    );
    assert.equal(store.isPending(interactionId), true);
  }
  assert.equal(store.answer({ sessionId: 's1', interactionId: 'i3', answer: { text: '' } }).status, 'answered');
  assert.equal(
    store.answer({
      sessionId: 's1',
      interactionId: 'i2',
      answer: { answers: [{ questionId: 'q1', optionId: 'yes' }] },
    }).resolution.answer.answers[0].questionId,
    'q1',
  );
  assert.equal(store.pendingCount('s1'), 1);
});

test('timeouts and cancellation settle pending interactions without overriding answers', () => {
  const store = new InteractionStore();
  store.add(confirmRequest('i1'), { sessionId: 's1' });
  store.add(confirmRequest('i2'), { sessionId: 's1' });
  store.add(confirmRequest('i3'), { sessionId: 's2' });

  const expired = store.resolve('i1', { status: 'expired' });
  assert.equal(expired.status, 'expired');
  assert.deepEqual(expired.resolution, { status: 'expired' });
  assert.equal(store.isPending('i1'), false);
  // A timed-out interaction cannot be answered afterwards.
  assert.throws(
    () => store.answer({ sessionId: 's1', interactionId: 'i1', answer: { optionId: 'yes' } }),
    (error) => error instanceof HostError && error.code === 'interaction-closed',
  );
  // Resolving an already settled interaction changes nothing.
  assert.equal(store.resolve('i1', { status: 'expired' }), null);
  assert.equal(store.resolve('missing'), null);
  assert.equal(store.resolve('i3', { status: 'cancelled', sessionId: 's1' }), null);
  assert.equal(store.isPending('i3'), true);
  assert.throws(() => store.resolve('i3', { status: 'answered' }), TypeError);

  // An answer that wins before a timeout is not overwritten by the timeout.
  const answered = store.answer({ sessionId: 's1', interactionId: 'i2', answer: { optionId: 'no' } });
  assert.equal(answered.status, 'answered');
  assert.equal(store.resolve('i2', { status: 'expired' }), null);
  assert.equal(store.get('i2').status, 'answered');

  const cancelled = store.cancelSession('s2');
  assert.equal(cancelled.length, 1);
  assert.equal(cancelled[0].id, 'i3');
  assert.deepEqual(cancelled[0].resolution, { status: 'cancelled' });
  assert.deepEqual(store.cancelSession('s2'), []);
  assert.equal(store.pendingCount('s2'), 0);
  assert.equal(store.listPending().length, 0);
});

test('normalizeInteraction and InteractionStore agree on question batches', () => {
  const raw = {
    id: 'i9',
    kind: 'questions',
    title: 'Plan review',
    prompt: 'Review the plan',
    createdAt: 10,
    questions: [
      { id: 'q1', prompt: 'Ship?', kind: 'confirm', options: [{ id: 'ship', label: 'Ship it' }, { id: 'hold', label: 'Hold' }] },
      { id: 'q2', prompt: 'Note', kind: 'text', required: false },
    ],
  };
  const store = new InteractionStore();
  const normalized = store.add(raw, { sessionId: 's1' });
  assert.deepEqual(normalized, normalizeInteraction(raw));
  const settled = store.answer({
    sessionId: 's1',
    interactionId: 'i9',
    answer: { answers: [{ questionId: 'q1', optionId: 'ship' }] },
  });
  assert.deepEqual(settled.resolution.answer, { answers: [{ questionId: 'q1', optionId: 'ship' }] });
});
