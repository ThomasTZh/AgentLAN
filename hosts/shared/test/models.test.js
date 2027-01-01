import test from 'node:test';
import assert from 'node:assert/strict';
import {
  HostError,
  createHello,
  isAlertEvent,
  modelThinkingIds,
  normalizeAgentUpdate,
  normalizeAttachment,
  normalizeCatalogUpdate,
  normalizeInteraction,
  normalizeModelOption,
  normalizeSandboxPolicy,
  normalizeSessionSummary,
  normalizeTeamState,
  normalizeToolAttachment,
  normalizeTranscriptItem,
  normalizeTurnTiming,
  normalizeWorkspace,
  resolveModelThinking,
  validateInteractionAnswer,
  validatePublishableEvent,
  workspaceFromPath,
} from '../src/index.js';

test('createHello builds the protocol hello message', () => {
  const hello = createHello({
    harness: 'dsh',
    name: 'Desk DSH',
    version: '1.0.0',
    capabilities: { pin: true },
    models: [
      { id: 'm1', label: 'Model 1', supportsVision: true, ignored: 'x' },
      {
        id: 'm2',
        label: 'Model 2',
        supportsThinking: true,
        thinking: [{ id: 'low', label: 'Low' }],
        defaultThinking: 'low',
      },
    ],
    thinking: [{ id: 'low', label: 'Low' }],
    defaultModel: 'm1',
    defaultThinking: 'low',
    now: 1234,
  });
  assert.equal(hello.type, 'hello');
  assert.equal(hello.protocol, 1);
  assert.equal(hello.harness, 'dsh');
  assert.equal(hello.name, 'Desk DSH');
  assert.equal(hello.version, '1.0.0');
  assert.equal(hello.serverTime, 1234);
  assert.equal(hello.capabilities.pin, true);
  assert.equal(hello.capabilities.archive, false);
  assert.equal(hello.models.length, 2);
  assert.deepEqual(hello.models[0], { id: 'm1', label: 'Model 1', supportsVision: true });
  assert.deepEqual(hello.models[1], {
    id: 'm2',
    label: 'Model 2',
    supportsThinking: true,
    thinking: [{ id: 'low', label: 'Low' }],
    defaultThinking: 'low',
  });
  assert.deepEqual(hello.thinking, [{ id: 'low', label: 'Low' }]);
  assert.equal(hello.defaultModel, 'm1');
  assert.equal(hello.defaultThinking, 'low');
  assert.throws(() => createHello({ harness: '', name: 'x', version: '1', capabilities: {} }), TypeError);
  assert.throws(() => createHello({ harness: 'dsh', name: 'x', version: '1', capabilities: {}, models: [{ id: 'm' }] }), TypeError);
});

test('per-model thinking fields are normalized, preserved and resolved', () => {
  const model = normalizeModelOption({
    id: 'm1',
    label: 'Model 1',
    supportsThinking: true,
    thinking: [
      { id: 'low', label: 'Low' },
      { id: 'high', label: 'High' },
      { id: 'low', label: 'Duplicate' },
    ],
    defaultThinking: 'high',
  });
  assert.deepEqual(model.thinking, [
    { id: 'low', label: 'Low' },
    { id: 'high', label: 'High' },
  ]);
  assert.equal(model.defaultThinking, 'high');
  assert.deepEqual(modelThinkingIds(model), ['low', 'high']);
  assert.equal(resolveModelThinking(model, 'low'), 'low');
  assert.equal(resolveModelThinking(model, 'medium'), 'high');
  assert.equal(resolveModelThinking({ ...model, defaultThinking: undefined }, 'medium'), 'low');
  assert.equal(resolveModelThinking({ id: 'm2', label: 'No levels', thinking: [] }, 'high'), undefined);
  assert.equal(resolveModelThinking({ id: 'm3', label: 'Legacy' }, 'high'), undefined);

  // Invalid defaultThinking is ignored; an explicit empty list is preserved.
  const ignored = normalizeModelOption({
    id: 'm4',
    label: 'M4',
    supportsThinking: true,
    thinking: [{ id: 'low', label: 'Low' }],
    defaultThinking: 'high',
  });
  assert.equal(ignored.defaultThinking, undefined);
  assert.deepEqual(modelThinkingIds(ignored), ['low']);
  const noLevels = normalizeModelOption({ id: 'm5', label: 'M5', supportsThinking: false, thinking: [] });
  assert.deepEqual(noLevels.thinking, []);
  assert.equal(noLevels.supportsThinking, false);
  const legacy = normalizeModelOption({ id: 'm6', label: 'M6' });
  assert.ok(!('thinking' in legacy));
  assert.throws(() => normalizeModelOption({ id: 'm7', label: 'M7', thinking: 'low' }), TypeError);
  assert.throws(() => normalizeModelOption({ id: 'm8', label: 'M8', thinking: [{ id: 'low' }] }), TypeError);
});

test('session summaries are normalized with defaults', () => {
  const summary = normalizeSessionSummary({ id: 's1', title: 'Chat', workspaceId: '/home/me/proj', createdAt: 10 });
  assert.equal(summary.id, 's1');
  assert.equal(summary.workspaceName, 'proj');
  assert.equal(summary.updatedAt, 10);
  assert.equal(summary.pinned, false);
  assert.equal(summary.archived, false);
  assert.equal(summary.running, false);
  assert.equal(summary.pendingInteractions, 0);
  assert.ok(!('preview' in summary));
  const loose = normalizeSessionSummary({
    id: 's2',
    title: '',
    workspaceId: null,
    createdAt: 1,
    updatedAt: 2,
    pinned: true,
    archived: true,
    running: true,
    pendingInteractions: 2.9,
    preview: 'hi',
    model: 'm1',
    thinking: 'high',
  });
  assert.equal(loose.title, '');
  assert.equal(loose.workspaceId, null);
  assert.equal(loose.workspaceName, null);
  assert.equal(loose.pendingInteractions, 2);
  assert.equal(loose.preview, 'hi');
  assert.equal(loose.model, 'm1');
  assert.equal(loose.thinking, 'high');
  assert.throws(() => normalizeSessionSummary({ title: 'x', createdAt: 1 }), TypeError);
  assert.throws(() => normalizeSessionSummary({ id: 'x', createdAt: 'soon' }), TypeError);
  assert.throws(() => normalizeSessionSummary('nope'), TypeError);
});

test('transcript items normalize attachments, tools and delivery blocks', () => {
  const item = normalizeTranscriptItem({
    id: 'm1',
    role: 'assistant',
    kind: 'tool',
    text: 'output',
    createdAt: 5,
    status: 'streaming',
    runId: 'r1',
    tool: { name: 'bash', callId: 'c1', input: { cmd: 'ls' }, output: 'a', status: 'running' },
    attachments: [{ id: 'up1', name: 'a.png', mime: 'image/png', size: 10, kind: 'image' }],
    delivery: { sentAt: 1, readAt: 2 },
    meta: { hidden: true },
  });
  assert.equal(item.id, 'm1');
  assert.equal(item.role, 'assistant');
  assert.equal(item.kind, 'tool');
  assert.equal(item.status, 'streaming');
  assert.deepEqual(item.tool, { name: 'bash', callId: 'c1', input: { cmd: 'ls' }, output: 'a', status: 'running' });
  assert.deepEqual(item.attachments, [{ id: 'up1', name: 'a.png', mime: 'image/png', size: 10, kind: 'image' }]);
  assert.deepEqual(item.delivery, { sentAt: 1, readAt: 2 });
  assert.deepEqual(item.meta, { hidden: true });
  const user = normalizeTranscriptItem({ id: 'u1', role: 'user', kind: 'message', text: 'Hi', createdAt: 1 });
  assert.equal(user.kind, 'message');
  assert.equal(user.status, undefined);
  assert.throws(() => normalizeTranscriptItem({ id: 'x', role: 'robot', kind: 'message', createdAt: 1 }), TypeError);
  assert.throws(() => normalizeTranscriptItem({ id: 'x', role: 'user', kind: 'bogus', createdAt: 1 }), TypeError);
  assert.throws(() => normalizeTranscriptItem({ id: 'x', role: 'user', kind: 'message', createdAt: 1, tool: { name: 't', status: 'weird' } }), TypeError);
});

test('attachments and workspaces normalize', () => {
  assert.deepEqual(normalizeAttachment({ id: 'up1', name: 'doc.pdf', mime: 'application/pdf', size: 3 }), {
    id: 'up1',
    name: 'doc.pdf',
    mime: 'application/pdf',
    size: 3,
    kind: 'file',
  });
  assert.equal(normalizeAttachment({ id: 'up2', name: 'a.jpg', mime: 'image/jpeg', size: 1 }).kind, 'image');
  assert.equal(normalizeAttachment({ id: 'up3', name: 'a.jpg', mime: 'image/jpeg', size: 1, kind: 'file' }).kind, 'file');
  assert.deepEqual(workspaceFromPath('/home/me/proj', { known: true, exists: true }), {
    id: '/home/me/proj',
    name: 'proj',
    path: '/home/me/proj',
    known: true,
    exists: true,
  });
  assert.deepEqual(normalizeWorkspace('/home/me/proj'), { id: '/home/me/proj', name: 'proj', path: '/home/me/proj', known: false });
  assert.throws(() => normalizeAttachment({ id: 'x', name: 'a', mime: 'x/y' }), TypeError);
});

test('interactions normalize with confirm defaults and validate answers', () => {
  const confirm = normalizeInteraction({
    id: 'i1',
    kind: 'confirm',
    title: 'Run command',
    prompt: 'Allow bash?',
    createdAt: 100,
  });
  assert.deepEqual(confirm.options, [
    { id: 'yes', label: 'Yes' },
    { id: 'no', label: 'No' },
  ]);
  assert.equal(confirm.status, 'pending');
  assert.equal(confirm.allowEmpty, undefined);

  assert.deepEqual(validateInteractionAnswer(confirm, { optionId: 'yes' }), { optionId: 'yes' });
  assert.throws(() => validateInteractionAnswer(confirm, { optionId: 'maybe' }), (error) => error instanceof HostError && error.code === 'bad-request');
  assert.throws(() => validateInteractionAnswer(confirm, { text: 'yes' }), (error) => error instanceof HostError && error.code === 'bad-request');

  const choice = normalizeInteraction({
    id: 'i2',
    kind: 'choice',
    prompt: 'Pick one',
    options: [
      { id: 'a', label: 'Alpha', description: 'first' },
      { id: 'b', label: 'Beta' },
    ],
    createdAt: 1,
  });
  assert.deepEqual(validateInteractionAnswer(choice, { optionId: 'b' }), { optionId: 'b' });
  assert.throws(() => validateInteractionAnswer(choice, { optionId: 'c' }), HostError);
  assert.throws(() => normalizeInteraction({ id: 'x', kind: 'choice', prompt: 'p', createdAt: 1 }), TypeError);
  assert.throws(() => normalizeInteraction({ id: 'x', kind: 'choice', prompt: 'p', options: [{ id: 'a', label: 'A' }], createdAt: 1 }), TypeError);

  const text = normalizeInteraction({ id: 'i3', kind: 'text', prompt: 'Name?', createdAt: 1 });
  assert.deepEqual(validateInteractionAnswer(text, { text: 'AgentLAN' }), { text: 'AgentLAN' });
  assert.throws(() => validateInteractionAnswer(text, { text: '   ' }), HostError);
  assert.throws(() => validateInteractionAnswer(text, { optionId: 'yes' }), HostError);

  const editor = normalizeInteraction({ id: 'i4', kind: 'editor', prompt: 'Edit', detail: 'draft', defaultValue: 'draft', allowEmpty: true, createdAt: 1 });
  assert.equal(editor.defaultValue, 'draft');
  assert.deepEqual(validateInteractionAnswer(editor, { text: '' }), { text: '' });
  assert.throws(() => validateInteractionAnswer(editor, {}), HostError);

  const questions = normalizeInteraction({
    id: 'i5',
    kind: 'questions',
    title: 'Plan review',
    prompt: 'Answer the plan questions',
    createdAt: 1,
    questions: [
      { id: 'q1', prompt: 'Proceed?', kind: 'confirm' },
      { id: 'q2', prompt: 'Target', kind: 'choice', options: [{ id: 'staging', label: 'Staging' }, { id: 'prod', label: 'Prod' }] },
      { id: 'q3', prompt: 'Note', kind: 'text', required: false },
    ],
  });
  assert.equal(questions.questions[0].options[0].id, 'yes');
  const answered = validateInteractionAnswer(questions, {
    answers: [
      { questionId: 'q1', optionId: 'yes' },
      { questionId: 'q2', optionId: 'staging' },
    ],
  });
  assert.deepEqual(answered, {
    answers: [
      { questionId: 'q1', optionId: 'yes' },
      { questionId: 'q2', optionId: 'staging' },
    ],
  });
  assert.deepEqual(
    validateInteractionAnswer(questions, {
      answers: [
        { questionId: 'q1', optionId: 'no' },
        { questionId: 'q2', optionId: 'prod' },
        { questionId: 'q3', text: 'note' },
      ],
    }).answers.length,
    3,
  );
  assert.throws(() => validateInteractionAnswer(questions, { answers: [{ questionId: 'q3', text: 'note' }] }), HostError);
  assert.throws(() => validateInteractionAnswer(questions, { answers: [{ questionId: 'q1', optionId: 'yes' }] }), HostError);
  assert.throws(() => validateInteractionAnswer(questions, { answers: [{ questionId: 'q9', text: 'x' }] }), HostError);
  assert.throws(
    () => validateInteractionAnswer(questions, { answers: [{ questionId: 'q1', optionId: 'yes' }, { questionId: 'q1', optionId: 'no' }] }),
    HostError,
  );
  assert.throws(() => validateInteractionAnswer(questions, { answers: [{ questionId: 'q2', optionId: 'nowhere' }] }), HostError);
  assert.throws(() => validateInteractionAnswer(questions, { optionId: 'yes' }), HostError);
});

test('interaction detailFormat passes through additively', () => {
  const withFormat = normalizeInteraction({
    id: 'i-df1',
    kind: 'questions',
    prompt: 'Approve this plan and leave plan mode?',
    detail: '# Plan',
    detailFormat: 'markdown',
    questions: [{ id: 'plan-review', prompt: 'Approve?', kind: 'confirm' }],
    createdAt: 1,
  });
  assert.equal(withFormat.detailFormat, 'markdown');
  assert.equal(withFormat.detail, '# Plan');

  // Absent or unknown formats stay omitted/passed through; clients treat them as plain.
  const plain = normalizeInteraction({ id: 'i-df2', kind: 'text', prompt: 'p', detail: 'text', createdAt: 1 });
  assert.equal(plain.detailFormat, undefined);
  const unknown = normalizeInteraction({
    id: 'i-df3',
    kind: 'text',
    prompt: 'p',
    detail: 'text',
    detailFormat: 'future-format',
    createdAt: 1,
  });
  assert.equal(unknown.detailFormat, 'future-format');
  assert.throws(
    () => normalizeInteraction({ id: 'i-df4', kind: 'text', prompt: 'p', detailFormat: 5, createdAt: 1 }),
    TypeError,
  );
});

test('choice custom answers and multiSelect validate like DSH web', () => {
  const single = normalizeInteraction({
    id: 'i6',
    kind: 'choice',
    prompt: 'Where?',
    options: [{ id: 'a', label: 'Alpha' }, { id: 'b', label: 'Beta' }],
    allowCustom: true,
    allowEmpty: true,
    createdAt: 1,
  });
  assert.equal(single.allowCustom, true);
  assert.equal(single.allowEmpty, true);
  assert.equal(single.multiSelect, undefined);
  assert.deepEqual(validateInteractionAnswer(single, { optionId: 'b' }), { optionId: 'b' });
  assert.deepEqual(validateInteractionAnswer(single, { custom: '  Custom place  ' }), { custom: 'Custom place' });
  // DSH web semantics: a single-select custom answer overrides the option.
  assert.deepEqual(validateInteractionAnswer(single, { optionId: 'b', custom: 'Other' }), { custom: 'Other' });
  // Skip is an empty selected list when allowEmpty is true.
  assert.deepEqual(validateInteractionAnswer(single, { selected: [] }), { selected: [] });
  assert.throws(() => validateInteractionAnswer(single, { optionId: 'zzz' }), HostError);
  assert.throws(() => validateInteractionAnswer(single, { selected: ['a'] }), HostError);
  assert.throws(() => validateInteractionAnswer(single, { custom: '   ' }), HostError);
  assert.throws(() => validateInteractionAnswer(single, { text: 'wrong field' }), HostError);
  assert.throws(() => validateInteractionAnswer(single, {}), HostError);

  const plain = normalizeInteraction({
    id: 'i7',
    kind: 'choice',
    prompt: 'Pick',
    options: [{ id: 'a', label: 'A' }, { id: 'b', label: 'B' }],
    createdAt: 1,
  });
  assert.throws(() => validateInteractionAnswer(plain, { custom: 'x' }), HostError);
  assert.throws(() => validateInteractionAnswer(plain, { selected: [] }), HostError);

  const multi = normalizeInteraction({
    id: 'i8',
    kind: 'choice',
    prompt: 'Which?',
    options: [{ id: 'a', label: 'Alpha' }, { id: 'b', label: 'Beta' }],
    allowCustom: true,
    multiSelect: true,
    allowEmpty: true,
    createdAt: 1,
  });
  assert.equal(multi.multiSelect, true);
  assert.deepEqual(validateInteractionAnswer(multi, { selected: ['a', 'b'], custom: '  extra  ' }), {
    selected: ['a', 'b'],
    custom: 'extra',
  });
  assert.deepEqual(validateInteractionAnswer(multi, { custom: 'only other' }), { selected: [], custom: 'only other' });
  assert.deepEqual(validateInteractionAnswer(multi, { selected: [] }), { selected: [] });
  // An optionId is accepted as a backward-compatible one-item selection.
  assert.deepEqual(validateInteractionAnswer(multi, { optionId: 'a' }), { selected: ['a'] });
  assert.throws(() => validateInteractionAnswer(multi, { selected: ['a', 'a'] }), HostError);
  assert.throws(() => validateInteractionAnswer(multi, { selected: ['missing'] }), HostError);
  assert.throws(() => validateInteractionAnswer(multi, { optionId: 'a', selected: ['b'] }), HostError);

  const requiredMulti = normalizeInteraction({
    id: 'i9',
    kind: 'choice',
    prompt: 'Required',
    options: [{ id: 'a', label: 'A' }, { id: 'b', label: 'B' }],
    multiSelect: true,
    allowCustom: true,
    createdAt: 1,
  });
  assert.throws(() => validateInteractionAnswer(requiredMulti, { selected: [] }), HostError);
  assert.deepEqual(validateInteractionAnswer(requiredMulti, { custom: 'other' }), { selected: [], custom: 'other' });

  // Nested questions support the same additive fields and answer shapes.
  const batch = normalizeInteraction({
    id: 'i10',
    kind: 'questions',
    prompt: 'Questions',
    createdAt: 1,
    questions: [
      { id: 'q1', prompt: 'One', kind: 'choice', options: [{ id: 'a', label: 'A' }, { id: 'b', label: 'B' }], allowCustom: true, allowEmpty: true },
      { id: 'q2', prompt: 'Many', kind: 'choice', options: [{ id: 'x', label: 'X' }, { id: 'y', label: 'Y' }], allowCustom: true, multiSelect: true, allowEmpty: true },
      { id: 'q3', prompt: 'Free', kind: 'text', required: false, allowEmpty: true },
      { id: 'q4', prompt: 'Note', kind: 'text', required: false },
    ],
  });
  assert.equal(batch.questions[0].allowCustom, true);
  assert.equal(batch.questions[1].multiSelect, true);
  assert.deepEqual(
    validateInteractionAnswer(batch, {
      answers: [
        { questionId: 'q1', custom: 'typed one' },
        { questionId: 'q2', selected: ['y'], custom: 'typed many' },
        { questionId: 'q3', text: '' },
        { questionId: 'q4', text: 'note' },
      ],
    }),
    {
      answers: [
        { questionId: 'q1', custom: 'typed one' },
        { questionId: 'q2', selected: ['y'], custom: 'typed many' },
        { questionId: 'q3', text: '' },
        { questionId: 'q4', text: 'note' },
      ],
    },
  );
  // Optional questions can be omitted; q1/q2 explicit empty selected lists are skips.
  assert.deepEqual(
    validateInteractionAnswer(batch, {
      answers: [
        { questionId: 'q1', selected: [] },
        { questionId: 'q2', selected: [] },
      ],
    }),
    { answers: [{ questionId: 'q1', selected: [] }, { questionId: 'q2', selected: [] }] },
  );
  assert.throws(
    () => validateInteractionAnswer(batch, { answers: [{ questionId: 'q1', selected: ['a'] }] }),
    HostError,
  );
  assert.throws(
    () => validateInteractionAnswer(batch, { answers: [{ questionId: 'q2', selected: ['x'], optionId: 'y' }] }),
    HostError,
  );
  // Missing required q2 is rejected; a custom q1 still counts as answered.
  assert.throws(
    () => validateInteractionAnswer(batch, { answers: [{ questionId: 'q1', custom: 'typed' }] }),
    (error) => error instanceof HostError && error.code === 'bad-request' && error.message.includes('q2 requires an answer'),
  );
  // A single-select custom answer wins over a concurrently supplied optionId.
  assert.deepEqual(
    validateInteractionAnswer(batch, {
      answers: [
        { questionId: 'q1', optionId: 'a', custom: 'typed' },
        { questionId: 'q2', selected: [] },
        { questionId: 'q3', text: '' },
      ],
    }),
    {
      answers: [
        { questionId: 'q1', custom: 'typed' },
        { questionId: 'q2', selected: [] },
        { questionId: 'q3', text: '' },
      ],
    },
  );
  // Rich fields are only valid on choice questions.
  assert.throws(
    () => normalizeInteraction({ id: 'x', kind: 'questions', prompt: 'p', createdAt: 1, questions: [{ id: 'q', prompt: 'Q', kind: 'text', allowCustom: true }] }),
    TypeError,
  );
  assert.throws(
    () => normalizeInteraction({ id: 'x', kind: 'questions', prompt: 'p', createdAt: 1, questions: [{ id: 'q', prompt: 'Q', kind: 'confirm', multiSelect: true }] }),
    TypeError,
  );
  assert.throws(
    () => normalizeInteraction({ id: 'x', kind: 'text', prompt: 'p', allowCustom: true, createdAt: 1 }),
    TypeError,
  );
});

test('publishable events and alert classification', () => {
  const item = { id: 'm2', role: 'assistant', kind: 'message', text: 'Hi', createdAt: 1 };
  const valid = [
    { type: 'transcript', items: [item] },
    { type: 'assistant', itemId: 'm2', item, delta: '!', done: false },
    { type: 'thinking', itemId: 't1', item, delta: '', done: true },
    { type: 'tool', itemId: 't2', item, delta: 'out', done: true },
    { type: 'run', runId: 'r1', status: 'started' },
    { type: 'run', runId: 'r1', status: 'finished' },
    { type: 'delivery', itemId: 'u1', phase: 'sent' },
    { type: 'interaction', action: 'requested', interaction: { id: 'i1', kind: 'confirm', prompt: 'p', createdAt: 1 } },
  ];
  for (const event of valid) assert.equal(validatePublishableEvent(event), event);
  assert.throws(() => validatePublishableEvent({ type: 'hello' }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'session', action: 'updated', sessionId: 's' }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'assistant', itemId: 'm', item, done: false }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'run', runId: 'r1', status: 'exploded' }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'delivery', itemId: 'u1', phase: 'thinking' }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'interaction', action: 'pending', interaction: { id: 'i1' } }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'team' }), TypeError);
  assert.throws(() => validatePublishableEvent({ type: 'team', team: { enabled: true } }), TypeError);
  assert.throws(() => validatePublishableEvent('assistant'), TypeError);

  const alertKinds = [
    [{ type: 'interaction', action: 'requested', interaction: { id: 'i' } }, true],
    [{ type: 'interaction', action: 'resolved', interaction: { id: 'i' } }, true],
    [{ type: 'run', status: 'started' }, false],
    [{ type: 'run', status: 'finished' }, true],
    [{ type: 'run', status: 'stopped' }, true],
    [{ type: 'run', status: 'error' }, true],
    [{ type: 'assistant' }, false],
    [{ type: 'delivery' }, false],
    [{ type: 'transcript' }, false],
  ];
  for (const [event, expected] of alertKinds) assert.equal(isAlertEvent(event), expected, `${event.type}/${event.status ?? event.action}`);
  assert.equal(isAlertEvent({ type: 'team', team: { enabled: true, tasks: [] } }), false);
});

test('normalizeCatalogUpdate preserves arbitrary model thinking ids, labels and order', () => {
  const previous = {
    models: [{ id: 'old-model', label: 'Old Model', thinking: [{ id: 'legacy', label: 'Legacy' }] }],
    thinking: [{ id: 'legacy', label: 'Legacy' }],
    defaultModel: 'old-model',
    defaultThinking: 'legacy',
    capabilities: { rename: true, pin: true, search: true, deliveryTicks: true },
  };
  const next = normalizeCatalogUpdate(
    {
      models: [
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
      ],
      thinking: [
        { id: 'turbo', label: 'Turbo' },
        { id: 'zen', label: 'Zen' },
        { id: 'quantum', label: 'Quantum' },
      ],
      defaultModel: 'acme/unseen-1',
      defaultThinking: 'zen',
      capabilities: { rename: true, modelPicker: true, thinkingPicker: true, deliveryTicks: true },
    },
    previous,
  );
  assert.deepEqual(next.models, [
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
    {
      id: 'acme/no-levels',
      label: 'No Levels',
      supportsThinking: false,
      thinking: [],
    },
  ]);
  assert.deepEqual(next.thinking.map((level) => [level.id, level.label]), [
    ['turbo', 'Turbo'],
    ['zen', 'Zen'],
    ['quantum', 'Quantum'],
  ]);
  assert.equal(next.defaultModel, 'acme/unseen-1');
  assert.equal(next.defaultThinking, 'zen');
  assert.equal(next.capabilities.rename, true);
  assert.equal(next.capabilities.modelPicker, true);
  assert.equal(next.capabilities.thinkingPicker, true);
  assert.equal(next.capabilities.deliveryTicks, true);
  assert.equal(next.capabilities.pin, false);

  // Omitted fields keep their previous values; null/undefined/'' clears a default.
  const kept = normalizeCatalogUpdate({ defaultModel: null, defaultThinking: '' }, previous);
  assert.deepEqual(kept.models, previous.models);
  assert.deepEqual(kept.thinking, previous.thinking);
  assert.equal(kept.defaultModel, undefined);
  assert.equal(kept.defaultThinking, undefined);
  assert.equal(kept.capabilities.rename, true);
  assert.equal(kept.capabilities.search, true);

  // Empty catalogs are valid replacements (models with no levels or no models).
  const empty = normalizeCatalogUpdate({ models: [], thinking: [] }, previous);
  assert.deepEqual(empty.models, []);
  assert.deepEqual(empty.thinking, []);

  assert.throws(() => normalizeCatalogUpdate({ models: 'nope' }, previous), TypeError);
  assert.throws(() => normalizeCatalogUpdate({ thinking: 'nope' }, previous), TypeError);
  assert.throws(() => normalizeCatalogUpdate({ defaultModel: 42 }, previous), TypeError);
  assert.throws(() => normalizeCatalogUpdate('nope', previous), TypeError);
});

test('sandbox policy objects normalize, default editable false and stay additive', () => {
  assert.deepEqual(normalizeSandboxPolicy({ mode: 'workspace-write' }), {
    mode: 'workspace-write',
    editable: false,
  });
  const host = normalizeSandboxPolicy({
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: '/home/me/project',
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    presets: [
      { id: 'read-only', label: 'Read Only', description: 'View files only' },
      { id: 'workspace-write', label: 'Workspace Write' },
      { id: 'workspace-write', label: 'Duplicate' },
    ],
    editable: false,
    ignored: 'x',
  });
  assert.deepEqual(host, {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: '/home/me/project',
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    presets: [
      { id: 'read-only', label: 'Read Only', description: 'View files only' },
      { id: 'workspace-write', label: 'Workspace Write' },
    ],
    editable: false,
  });
  assert.equal(host.ignored, undefined);
  assert.equal(normalizeSandboxPolicy({ mode: 'custom-mode', editable: true }).editable, true);
  // A preset without a label falls back to its id.
  assert.deepEqual(normalizeSandboxPolicy({ mode: 'read-only', presets: [{ id: 'read-only' }] }).presets, [
    { id: 'read-only', label: 'read-only' },
  ]);

  // Session summaries carry the optional sandbox object; absent/null is omitted.
  const summary = normalizeSessionSummary({
    id: 's1',
    title: 'T',
    createdAt: 1,
    sandbox: { mode: 'read-only', approval: 'never', preset: 'custom' },
  });
  assert.deepEqual(summary.sandbox, { mode: 'read-only', approval: 'never', preset: 'custom', editable: false });
  assert.equal('sandbox' in normalizeSessionSummary({ id: 's1', title: 'T', createdAt: 1 }), false);
  assert.equal('sandbox' in normalizeSessionSummary({ id: 's1', title: 'T', createdAt: 1, sandbox: null }), false);

  // hello only includes the sandbox policy when a host supplies it.
  const hello = createHello({
    harness: 'dsh',
    name: 'x',
    version: '1',
    capabilities: { sandboxPolicy: true },
    sandbox: { mode: 'read-only' },
  });
  assert.deepEqual(hello.sandbox, { mode: 'read-only', editable: false });
  assert.equal('sandbox' in createHello({ harness: 'dsh', name: 'x', version: '1', capabilities: {} }), false);

  // Malformed policy data is a host programming error, never silently accepted.
  assert.throws(() => normalizeSandboxPolicy({}), TypeError);
  assert.throws(() => normalizeSandboxPolicy({ mode: '' }), TypeError);
  assert.throws(() => normalizeSandboxPolicy({ mode: 'read-only', editable: 'yes' }), TypeError);
  assert.throws(() => normalizeSandboxPolicy({ mode: 'read-only', presets: 'nope' }), TypeError);
  assert.throws(() => normalizeSandboxPolicy({ mode: 'read-only', presets: [{ label: 'No id' }] }), TypeError);
  assert.throws(() => normalizeSandboxPolicy('read-only'), TypeError);
});

test('normalizeCatalogUpdate replaces, keeps and clears the host sandbox policy', () => {
  const previous = {
    models: [],
    thinking: [],
    capabilities: { sandboxPolicy: true },
    sandbox: { mode: 'workspace-write', preset: 'workspace-write', editable: false },
  };
  const replaced = normalizeCatalogUpdate(
    { sandbox: { mode: 'read-only', preset: 'read-only' }, capabilities: { sandboxPolicy: true } },
    previous,
  );
  assert.deepEqual(replaced.sandbox, { mode: 'read-only', preset: 'read-only', editable: false });
  const kept = normalizeCatalogUpdate({ models: [] }, previous);
  assert.deepEqual(kept.sandbox, previous.sandbox);
  const cleared = normalizeCatalogUpdate({ sandbox: null }, previous);
  assert.equal(cleared.sandbox, undefined);
  const disabled = normalizeCatalogUpdate({ capabilities: { sandboxPolicy: false } }, previous);
  assert.equal(disabled.sandbox, undefined);
  assert.equal(disabled.capabilities.sandboxPolicy, false);
  assert.throws(() => normalizeCatalogUpdate({ sandbox: { mode: 7 } }, previous), TypeError);
});

test('agentUpdate payloads normalize only their documented additive fields', () => {
  const minimal = normalizeAgentUpdate({
    family: 'subagent',
    type: 'subagentSettled',
    title: 'Subtask status updated',
    ignored: true,
  });
  assert.deepEqual(minimal, { family: 'subagent', type: 'subagentSettled', title: 'Subtask status updated' });

  const full = normalizeAgentUpdate({
    family: 'agentTeam',
    type: 'memberMessage',
    title: 'Agent Teams message',
    label: 'dsh-host',
    summary: 't1 completed (attempt 1)',
    status: 'completed',
    statusLabel: 'Completed',
    actor: { name: 'dsh-host', sessionId: 'child-1' },
    team: { id: 'sample-team', name: 'sample-team' },
    task: { id: 't1', attemptId: 'att-1', status: 'completed' },
    members: [{ id: 'm1', name: 'host', role: 'Host engineer', status: 'idle' }, { name: 'android' }],
    tasks: [{ id: 'host-sandbox-permissions', subject: 'Expose sandbox', assignee: 'host' }],
    turn: 7,
    groupId: 'team:sample-team',
    order: 855,
    startedAt: 1797615292718,
    extra: 'ignored',
  });
  assert.deepEqual(full, {
    family: 'agentTeam',
    type: 'memberMessage',
    title: 'Agent Teams message',
    label: 'dsh-host',
    summary: 't1 completed (attempt 1)',
    status: 'completed',
    statusLabel: 'Completed',
    actor: { name: 'dsh-host', sessionId: 'child-1' },
    team: { id: 'sample-team', name: 'sample-team' },
    task: { id: 't1', attemptId: 'att-1', status: 'completed' },
    members: [{ id: 'm1', name: 'host', role: 'Host engineer', status: 'idle' }, { name: 'android' }],
    tasks: [{ id: 'host-sandbox-permissions', subject: 'Expose sandbox', assignee: 'host' }],
    turn: 7,
    groupId: 'team:sample-team',
    order: 855,
    startedAt: 1797615292718,
  });
  assert.equal('extra' in full, false);

  // A team object may carry only its name (for example a plan-approval notice).
  assert.deepEqual(normalizeAgentUpdate({ family: 'agentTeam', type: 'teamNotice', title: 'Notice', team: { name: 't' } }).team, {
    name: 't',
  });

  // Agent updates are `notice` items with the additive payload, so v1 clients
  // that do not know `agentUpdate` keep rendering the notice text.
  const item = normalizeTranscriptItem({
    id: 'update_9',
    role: 'system',
    kind: 'notice',
    text: 'full body',
    createdAt: 100,
    status: 'complete',
    agentUpdate: minimal,
  });
  assert.equal(item.kind, 'notice');
  assert.equal(item.role, 'system');
  assert.equal(item.text, 'full body');
  assert.deepEqual(item.agentUpdate, minimal);
  // A malformed payload on an otherwise valid notice item still throws.
  assert.throws(
    () => normalizeTranscriptItem({ id: 'u', role: 'system', kind: 'notice', createdAt: 1, agentUpdate: { family: 'x' } }),
    TypeError,
  );
  assert.equal('agentUpdate' in normalizeTranscriptItem({ id: 'u', role: 'system', kind: 'notice', createdAt: 1 }), false);

  // Malformed payloads are host programming errors, never silently accepted.
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', title: 'x' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ type: 'x', title: 'x' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: '' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', status: '' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', actor: {} }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', team: {} }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', task: {} }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', members: 'nope' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', members: [{}] }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', tasks: [{ subject: 'no id' }] }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', turn: '7' }), TypeError);
  assert.throws(() => normalizeAgentUpdate({ family: 'subagent', type: 'x', title: 'x', order: Infinity }), TypeError);
  assert.throws(() => normalizeAgentUpdate('nope'), TypeError);
});

test('normalizeTurnTiming validates and preserves turn timing on user items', () => {
  assert.deepEqual(normalizeTurnTiming({ startedAt: 1000 }), { startedAt: 1000, status: 'running' });
  assert.deepEqual(normalizeTurnTiming({ startedAt: 1000, endedAt: 2500, status: 'finished' }), {
    startedAt: 1000,
    endedAt: 2500,
    status: 'finished',
  });
  assert.deepEqual(normalizeTurnTiming({ startedAt: 1000, endedAt: 2500 }), {
    startedAt: 1000,
    endedAt: 2500,
    status: 'finished',
  });
  for (const status of ['running', 'finished', 'stopped', 'error']) {
    assert.equal(normalizeTurnTiming({ startedAt: 1, endedAt: 2, status }).status, status);
  }
  assert.throws(() => normalizeTurnTiming({ startedAt: 2000, endedAt: 1000 }), /endedAt must not be before/);
  assert.throws(() => normalizeTurnTiming({ startedAt: 1000, status: 'done' }), /status must be one of/);
  assert.throws(() => normalizeTurnTiming({ endedAt: 1000 }), /startedAt must be a finite number/);
  assert.throws(() => normalizeTurnTiming('nope'), TypeError);

  const user = normalizeTranscriptItem({
    id: 'u1',
    role: 'user',
    kind: 'message',
    text: 'Hello',
    createdAt: 1000,
    turn: { startedAt: 1000, endedAt: 2600, status: 'finished' },
  });
  assert.deepEqual(user.turn, { startedAt: 1000, endedAt: 2600, status: 'finished' });
  const withoutTurn = normalizeTranscriptItem({ id: 'u2', role: 'user', kind: 'message', text: 'Hi', createdAt: 1 });
  assert.equal(withoutTurn.turn, undefined);
});

test('normalizeTeamState validates TeamState, task and member fields with documented defaults', () => {
  const team = normalizeTeamState({
    enabled: true,
    tasks: [
      {
        id: 'task-1',
        revision: 2,
        subject: '',
        description: 'Do the work',
        status: 'in_progress',
        owner: 'reviewer',
        ownerId: 'child-1',
        blockedBy: ['task-0'],
        writeScopes: ['hosts/dsh'],
        ready: false,
        warnings: ['scope overlap'],
        unknown: 'ignored',
      },
      { id: 'task-2', subject: 'Defaults', status: 'pending' },
    ],
    members: [{ id: 'child-1', name: 'reviewer', role: 'Review the patch', status: 'running', extra: 1 }],
    failure: 'board warning',
    teamId: 'root-1',
    updatedAt: 1234,
    unknown: 'ignored',
  });
  assert.deepEqual(team, {
    enabled: true,
    tasks: [
      {
        id: 'task-1',
        revision: 2,
        subject: '',
        description: 'Do the work',
        status: 'in_progress',
        owner: 'reviewer',
        ownerId: 'child-1',
        blockedBy: ['task-0'],
        writeScopes: ['hosts/dsh'],
        ready: false,
        warnings: ['scope overlap'],
      },
      {
        id: 'task-2',
        subject: 'Defaults',
        status: 'pending',
        blockedBy: [],
        writeScopes: [],
        warnings: [],
      },
    ],
    members: [{ id: 'child-1', name: 'reviewer', role: 'Review the patch', status: 'running' }],
    failure: 'board warning',
    teamId: 'root-1',
    updatedAt: 1234,
  });
  assert.deepEqual(normalizeTeamState({ enabled: false, tasks: [] }), { enabled: false, tasks: [] });
  assert.throws(() => normalizeTeamState(null), TypeError);
  assert.throws(() => normalizeTeamState({ tasks: [] }), TypeError);
  assert.throws(() => normalizeTeamState({ enabled: true }), TypeError);
  assert.throws(() => normalizeTeamState({ enabled: true, tasks: [{ subject: 'no id', status: 'pending' }] }), TypeError);
  assert.throws(() => normalizeTeamState({ enabled: true, tasks: [{ id: 't', subject: 's', status: 'pending', blockedBy: [1] }] }), TypeError);
  assert.throws(() => normalizeTeamState({ enabled: true, tasks: [{ id: 't', subject: 's', status: 'pending', revision: 1.5 }] }), TypeError);
  assert.throws(() => normalizeTeamState({ enabled: true, tasks: [], members: [{ name: 'ok', status: 'unknown' }] }), TypeError);
});

test('normalizeTranscriptItem preserves additive tool attachments, truncation and outputSize', () => {
  const item = normalizeTranscriptItem({
    id: 'tool_call_1',
    role: 'system',
    kind: 'tool',
    createdAt: 10,
    text: 'rendered',
    status: 'complete',
    tool: {
      callId: 'call_1',
      name: 'document_render',
      output: 'rendered',
      attachments: [
        { id: 'sha256:img', name: 'page.png', mime: 'image/png', size: 44, kind: 'image' },
        { id: 'sha256:file', name: 'report.pdf', size: 100, kind: 'file' },
      ],
      outputTruncated: true,
      outputSize: 300000,
      status: 'completed',
    },
  });
  assert.deepEqual(item.tool.attachments, [
    { id: 'sha256:img', name: 'page.png', mime: 'image/png', size: 44, kind: 'image' },
    { id: 'sha256:file', name: 'report.pdf', mime: 'application/octet-stream', size: 100, kind: 'file' },
  ]);
  assert.equal(item.tool.outputTruncated, true);
  assert.equal(item.tool.outputSize, 300000);

  const plain = normalizeTranscriptItem({
    id: 'tool_call_2',
    role: 'system',
    kind: 'tool',
    createdAt: 11,
    text: 'x',
    status: 'complete',
    tool: { callId: 'call_2', name: 'bash', status: 'completed' },
  });
  assert.equal('attachments' in plain.tool, false);
  assert.equal('outputTruncated' in plain.tool, false);
  assert.equal('outputSize' in plain.tool, false);
  assert.deepEqual(normalizeToolAttachment({ id: 'a', name: 'b', mime: 'image/png', size: 1, kind: 'image' }), {
    id: 'a',
    name: 'b',
    mime: 'image/png',
    size: 1,
    kind: 'image',
  });
  assert.throws(() => normalizeToolAttachment({ id: '', name: 'b', size: 1 }), TypeError);
  assert.throws(() => normalizeTranscriptItem({
    id: 'tool_call_3', role: 'system', kind: 'tool', createdAt: 12, text: 'x', status: 'complete',
    tool: { callId: 'c', name: 'n', status: 'completed', outputTruncated: 'yes' },
  }), TypeError);
});
