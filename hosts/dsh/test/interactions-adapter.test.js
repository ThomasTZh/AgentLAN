import test from 'node:test';
import assert from 'node:assert/strict';
import { HostError } from '../../shared/src/index.js';
import { connectWs, createDshFixture, login, startDshTestHost } from '../test-support/fixtures.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const PLAN = '# Ship it\n\n1. Build\n2. Deploy';

async function openClient(server, t) {
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  return { client, hello, cookie: auth.cookie };
}

function isRequested(predicate = () => true) {
  return (message) => message.type === 'interaction' && message.action === 'requested' && predicate(message);
}

function isResolved(predicate = () => true) {
  return (message) => message.type === 'interaction' && message.action === 'resolved' && predicate(message);
}

function planQuestions() {
  return [
    {
      id: 'plan-review',
      header: 'Plan review',
      question: 'Approve this plan and leave plan mode?',
      detail: PLAN,
      options: [
        { label: 'Approve', description: 'Leave plan mode; the plan is carried out from the next step.' },
        { label: 'Keep planning', description: 'Stay in plan mode; feedback goes back to the model.' },
      ],
      intent: { kind: 'plan-review', approve: 'Approve', callId: 'call_plan' },
    },
  ];
}

test('approval lifecycle: requested, pending snapshots, first answer settles and clears snapshots', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const alert = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });
  const watched = await alert.client.request('alerts.watch', { enabled: true });
  assert.deepEqual(watched.pending, []);

  const outcomePromise = server.fixture.requestApproval({
    sessionId: 's1',
    toolName: 'bash',
    callId: 'call_9',
    reason: 'Run rm -rf build',
  });
  const requested = await client.waitFor(isRequested());
  const interaction = requested.interaction;
  assert.match(interaction.id, /^dsh_approval_/);
  assert.equal(interaction.kind, 'confirm');
  assert.equal(interaction.title, 'Approval needed');
  assert.equal(interaction.prompt, 'Run rm -rf build');
  assert.match(interaction.detail, /Tool: bash/);
  assert.match(interaction.detail, /Call: call_9/);
  assert.deepEqual(interaction.options.map((option) => option.id), ['allow', 'deny']);
  assert.equal(interaction.status, 'pending');

  // Alert subscribers receive the request with the session summary but have not opened the chat.
  const alertRequested = await alert.client.waitFor(isRequested());
  assert.equal(alertRequested.interaction.id, interaction.id);
  assert.equal(alertRequested.session.id, 's1');
  assert.equal(alertRequested.session.title, 'First chat');

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(opened.pendingInteractions.map((item) => item.id), [interaction.id]);
  const listed = await client.request('sessions.list', {});
  assert.equal(listed.sessions.find((session) => session.id === 's1').pendingInteractions, 1);
  assert.equal(listed.sessions.find((session) => session.id === 's2').pendingInteractions, 0);
  const snapshot = await alert.client.request('alerts.watch', { enabled: true });
  assert.equal(snapshot.pending.length, 1);
  assert.equal(snapshot.pending[0].interaction.id, interaction.id);
  assert.equal(snapshot.pending[0].session.title, 'First chat');
  assert.equal(snapshot.pending[0].session.id, 's1');

  // Invalid or foreign answers leave the interaction pending.
  const invalid = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: { optionId: 'maybe' },
  });
  assert.equal(invalid.type, 'error');
  assert.equal(invalid.code, 'bad-request');
  const wrongSession = await client.sendCommand('interactions.answer', {
    sessionId: 's2',
    interactionId: interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(wrongSession.code, 'not-found');
  const missingAnswer = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: {},
  });
  assert.equal(missingAnswer.code, 'bad-request');
  assert.equal(server.fixture.webPending.length, 1);

  const answered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.deepEqual(answered, {
    sessionId: 's1',
    interactionId: interaction.id,
    status: 'answered',
    answer: { optionId: 'allow' },
  });
  const resolved = await client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, interaction.id);
  assert.equal(resolved.interaction.status, 'answered');
  assert.deepEqual(resolved.interaction.resolution.answer, { optionId: 'allow' });
  assert.equal(resolved.interaction.resolution.answeredBy, 'agentlan');
  assert.equal(typeof resolved.interaction.resolution.answeredAt, 'number');
  const alertResolved = await alert.client.waitFor(isResolved());
  assert.equal(alertResolved.interaction.id, interaction.id);
  assert.equal(alertResolved.session.title, 'First chat');
  assert.equal(await outcomePromise, 'allowed-once');

  // The DSH web pending copy was cancelled; snapshots clear.
  assert.deepEqual(server.fixture.calls.cancelledForwarded, [{ event: 'approval/request', agentId: 's1' }]);
  assert.equal(server.fixture.webPending.length, 0);
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  assert.deepEqual((await alert.client.request('alerts.watch', { enabled: true })).pending, []);
  assert.equal((await client.request('sessions.list', {})).sessions.find((session) => session.id === 's1').pendingInteractions, 0);

  const duplicate = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: interaction.id,
    answer: { optionId: 'deny' },
  });
  assert.equal(duplicate.type, 'error');
  assert.equal(duplicate.code, 'interaction-closed');
  const unknown = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: 'dsh_approval_missing',
    answer: { optionId: 'allow' },
  });
  assert.equal(unknown.code, 'not-found');
  await sleep(30);
  assert.equal(client.pending(), 0);
  assert.equal(alert.client.pending(), 0);

  // Deny maps to 'rejected'; several pending interactions resolve independently in registration order.
  const firstOutcome = server.fixture.requestApproval({ sessionId: 's1', toolName: 'fs_write', callId: 'call_10', reason: 'Write file' });
  const secondOutcome = server.fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_11', reason: 'Run tests' });
  const requestOne = await client.waitFor(isRequested());
  const requestTwo = await client.waitFor(isRequested());
  const pending = (await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions;
  assert.deepEqual(pending.map((item) => item.id), [requestOne.interaction.id, requestTwo.interaction.id]);
  const denied = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: requestTwo.interaction.id,
    answer: { optionId: 'deny' },
  });
  assert.deepEqual(denied.answer, { optionId: 'deny' });
  assert.equal(await secondOutcome, 'rejected');
  assert.deepEqual(
    (await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions.map((item) => item.id),
    [requestOne.interaction.id],
  );
  await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: requestOne.interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(await firstOutcome, 'allowed-once');
});

test('concurrent answers: first accepted answer settles, losers get interaction-closed, one resolved event each', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const a = await openClient(server, t);
  const b = await openClient(server, t);
  await a.client.request('sessions.open', { sessionId: 's1' });
  await b.client.request('sessions.open', { sessionId: 's1' });

  // Approval race.
  const approvalOutcome = server.fixture.requestApproval({
    sessionId: 's1',
    toolName: 'bash',
    callId: 'call_race',
    reason: 'Race the approval',
  });
  const [requestedA, requestedB] = await Promise.all([a.client.waitFor(isRequested()), b.client.waitFor(isRequested())]);
  assert.equal(requestedA.interaction.id, requestedB.interaction.id);
  const approvalId = requestedA.interaction.id;
  const results = await Promise.allSettled([
    a.client.request('interactions.answer', { sessionId: 's1', interactionId: approvalId, answer: { optionId: 'allow' } }),
    b.client.request('interactions.answer', { sessionId: 's1', interactionId: approvalId, answer: { optionId: 'deny' } }),
  ]);
  const fulfilled = results.filter((result) => result.status === 'fulfilled');
  const rejected = results.filter((result) => result.status === 'rejected');
  assert.equal(fulfilled.length, 1);
  assert.equal(rejected.length, 1);
  assert.equal(rejected[0].reason.code, 'interaction-closed');
  const winningOption = fulfilled[0].value.answer.optionId;
  assert.equal(await approvalOutcome, winningOption === 'allow' ? 'allowed-once' : 'rejected');
  const resolvedA = await a.client.waitFor(isResolved());
  const resolvedB = await b.client.waitFor(isResolved());
  assert.equal(resolvedA.interaction.id, approvalId);
  assert.equal(resolvedB.interaction.id, approvalId);
  assert.deepEqual(resolvedA.interaction.resolution.answer, { optionId: winningOption });
  assert.equal(resolvedB.interaction.resolution.answeredBy, 'agentlan');
  await sleep(40);
  assert.equal(a.client.pending(), 0);
  assert.equal(b.client.pending(), 0);
  assert.equal(server.fixture.webPending.length, 0);

  // Question race.
  const questionOutcome = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'pick', question: 'Pick one', options: [{ label: 'A' }, { label: 'B' }] }],
  });
  const [qRequestedA, qRequestedB] = await Promise.all([a.client.waitFor(isRequested()), b.client.waitFor(isRequested())]);
  const questionId = qRequestedA.interaction.id;
  assert.equal(qRequestedA.interaction.id, qRequestedB.interaction.id);
  const qResults = await Promise.allSettled([
    a.client.request('interactions.answer', { sessionId: 's1', interactionId: questionId, answer: { optionId: 'A' } }),
    b.client.request('interactions.answer', { sessionId: 's1', interactionId: questionId, answer: { optionId: 'B' } }),
  ]);
  const qFulfilled = qResults.filter((result) => result.status === 'fulfilled');
  const qRejected = qResults.filter((result) => result.status === 'rejected');
  assert.equal(qFulfilled.length, 1);
  assert.equal(qRejected.length, 1);
  assert.equal(qRejected[0].reason.code, 'interaction-closed');
  const picked = qFulfilled[0].value.answer.optionId;
  assert.deepEqual(await questionOutcome, { answers: [{ id: 'pick', selected: [picked] }] });
  const qResolvedA = await a.client.waitFor(isResolved());
  const qResolvedB = await b.client.waitFor(isResolved());
  assert.deepEqual(qResolvedA.interaction.resolution.answer, { optionId: picked });
  assert.equal(qResolvedB.interaction.id, questionId);
  await sleep(40);
  assert.equal(a.client.pending(), 0);
  assert.equal(b.client.pending(), 0);
});

test('DSH web answers settle interactions and phone late answers are interaction-closed', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  // Web rejects an approval.
  const rejectPromise = server.fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_w1', reason: 'Web deny' });
  const rejectRequested = await client.waitFor(isRequested());
  assert.equal(server.fixture.webPending.length, 1);
  assert.equal(server.fixture.webAnswerApproval('rejected'), true);
  const rejectResolved = await client.waitFor(isResolved());
  assert.equal(rejectResolved.interaction.id, rejectRequested.interaction.id);
  assert.equal(rejectResolved.interaction.status, 'answered');
  assert.deepEqual(rejectResolved.interaction.resolution.answer, { optionId: 'deny' });
  assert.equal(rejectResolved.interaction.resolution.answeredBy, 'dsh');
  assert.equal(await rejectPromise, 'rejected');
  const lateReject = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: rejectRequested.interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(lateReject.code, 'interaction-closed');

  // Web allows an approval.
  const allowPromise = server.fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_w2', reason: 'Web allow' });
  const allowRequested = await client.waitFor(isRequested());
  assert.equal(server.fixture.webAnswerApproval('allowed-once'), true);
  const allowResolved = await client.waitFor(isResolved());
  assert.equal(allowResolved.interaction.id, allowRequested.interaction.id);
  assert.deepEqual(allowResolved.interaction.resolution.answer, { optionId: 'allow' });
  assert.equal(allowResolved.interaction.resolution.answeredBy, 'dsh');
  assert.equal(await allowPromise, 'allowed-once');

  // Web answers a choice question.
  const questionPromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'env', question: 'Which env?', options: [{ label: 'Staging' }, { label: 'Prod' }] }],
  });
  const questionRequested = await client.waitFor(isRequested());
  const dshAnswer = { answers: [{ id: 'env', selected: ['Prod'] }] };
  assert.equal(server.fixture.webAnswerQuestion(dshAnswer), true);
  const questionResolved = await client.waitFor(isResolved());
  assert.equal(questionResolved.interaction.id, questionRequested.interaction.id);
  assert.deepEqual(questionResolved.interaction.resolution.answer, { optionId: 'Prod' });
  assert.equal(questionResolved.interaction.resolution.answeredBy, 'dsh');
  assert.deepEqual(await questionPromise, dshAnswer);
  const lateQuestion = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: questionRequested.interaction.id,
    answer: { optionId: 'Staging' },
  });
  assert.equal(lateQuestion.code, 'interaction-closed');

  // Web types a custom single-choice answer: custom overrides selected and the
  // resolved AgentLAN answer carries the additive custom field.
  const customPromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'env', question: 'Which env?', options: [{ label: 'Staging' }, { label: 'Prod' }] }],
  });
  const customRequested = await client.waitFor(isRequested());
  const customDshAnswer = { answers: [{ id: 'env', selected: [], custom: 'Web typed environment' }] };
  assert.equal(server.fixture.webAnswerQuestion(customDshAnswer), true);
  const customResolved = await client.waitFor(isResolved());
  assert.equal(customResolved.interaction.id, customRequested.interaction.id);
  assert.deepEqual(customResolved.interaction.resolution.answer, { custom: 'Web typed environment' });
  assert.equal(customResolved.interaction.resolution.answeredBy, 'dsh');
  assert.deepEqual(await customPromise, customDshAnswer);

  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  await sleep(30);
  assert.equal(client.pending(), 0);
});

test('question kinds answer through AgentLAN: plan review, choice, text, editor and batches', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  // Plan review is a generic one-question batch with the plan in detail.
  const planPromise = server.fixture.requestQuestion({ sessionId: 's1', questions: planQuestions(), callId: 'call_plan' });
  const planRequested = await client.waitFor(isRequested());
  const plan = planRequested.interaction;
  assert.equal(plan.kind, 'questions');
  assert.equal(plan.title, 'Plan review');
  assert.equal(plan.prompt, 'Approve this plan and leave plan mode?');
  assert.equal(plan.detail, PLAN);
  assert.equal(plan.detailFormat, 'markdown');
  assert.equal(plan.questions.length, 1);
  assert.equal(plan.questions[0].id, 'plan-review');
  assert.equal(plan.questions[0].kind, 'choice');
  assert.equal(plan.questions[0].required, true);
  assert.deepEqual(plan.questions[0].options.map((option) => option.id), ['Approve', 'Keep planning']);
  const wrongShape = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: plan.id,
    answer: { optionId: 'Approve' },
  });
  assert.equal(wrongShape.code, 'bad-request');
  const planAnswered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: plan.id,
    answer: { answers: [{ questionId: 'plan-review', optionId: 'Approve' }] },
  });
  assert.deepEqual(planAnswered.answer, { answers: [{ questionId: 'plan-review', optionId: 'Approve' }] });
  assert.deepEqual(await planPromise, { answers: [{ id: 'plan-review', selected: ['Approve'] }] });
  await client.waitFor(isResolved((message) => message.interaction.id === plan.id));

  // Single-choice question accepts a DSH web-style custom typed answer, which
  // is sent as selected: [] + custom (and overrides an option if both arrive).
  const choicePromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'env', header: 'Target', question: 'Which environment?', options: [{ label: 'Staging' }, { label: 'Production' }] }],
  });
  const choiceRequested = await client.waitFor(isRequested());
  assert.equal(choiceRequested.interaction.kind, 'choice');
  assert.equal(choiceRequested.interaction.allowCustom, true);
  assert.equal(choiceRequested.interaction.allowEmpty, true);
  assert.equal(choiceRequested.interaction.multiSelect, undefined);
  const choiceAnswered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: choiceRequested.interaction.id,
    answer: { custom: '  Canary  ' },
  });
  assert.deepEqual(choiceAnswered.answer, { custom: 'Canary' });
  assert.deepEqual(await choicePromise, { answers: [{ id: 'env', selected: [], custom: 'Canary' }] });
  const choiceResolved = await client.waitFor(isResolved((message) => message.interaction.id === choiceRequested.interaction.id));
  assert.deepEqual(choiceResolved.interaction.resolution.answer, { custom: 'Canary' });

  // Free-text question.
  const textPromise = server.fixture.requestQuestion({ sessionId: 's1', questions: [{ id: 'name', question: 'What should we call it?' }] });
  const textRequested = await client.waitFor(isRequested());
  assert.equal(textRequested.interaction.kind, 'text');
  assert.equal(textRequested.interaction.allowEmpty, true);
  await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: textRequested.interaction.id,
    answer: { text: 'AgentLAN' },
  });
  assert.deepEqual(await textPromise, { answers: [{ id: 'name', selected: [], custom: 'AgentLAN' }] });
  await client.waitFor(isResolved((message) => message.interaction.id === textRequested.interaction.id));

  // Free-form question with content -> editor interaction.
  const editorPromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'doc', header: 'Edit', question: 'Update the notice', detail: 'Old notice text' }],
  });
  const editorRequested = await client.waitFor(isRequested());
  assert.equal(editorRequested.interaction.kind, 'editor');
  assert.equal(editorRequested.interaction.detail, 'Old notice text');
  await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: editorRequested.interaction.id,
    answer: { text: 'New notice text' },
  });
  assert.deepEqual(await editorPromise, { answers: [{ id: 'doc', selected: [], custom: 'New notice text' }] });
  await client.waitFor(isResolved((message) => message.interaction.id === editorRequested.interaction.id));

  // Multi-select question: options plus selected labels and a custom answer.
  const multiPromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'tags', question: 'Pick tags', options: [{ label: 'Alpha' }, { label: 'Beta' }], multiSelect: true }],
  });
  const multiRequested = await client.waitFor(isRequested());
  assert.equal(multiRequested.interaction.kind, 'choice');
  assert.equal(multiRequested.interaction.multiSelect, true);
  assert.equal(multiRequested.interaction.allowCustom, true);
  assert.equal(multiRequested.interaction.allowEmpty, true);
  assert.deepEqual(multiRequested.interaction.options.map((option) => option.id), ['Alpha', 'Beta']);
  const multiAnswered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: multiRequested.interaction.id,
    answer: { selected: ['Alpha', 'Beta'], custom: 'extra notes' },
  });
  assert.deepEqual(multiAnswered.answer, { selected: ['Alpha', 'Beta'], custom: 'extra notes' });
  assert.deepEqual(await multiPromise, { answers: [{ id: 'tags', selected: ['Alpha', 'Beta'], custom: 'extra notes' }] });
  const multiResolved = await client.waitFor(isResolved((message) => message.interaction.id === multiRequested.interaction.id));
  assert.deepEqual(multiResolved.interaction.resolution.answer, { selected: ['Alpha', 'Beta'], custom: 'extra notes' });

  // Question batch with optional questions omitted.
  const batchPromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [
      { id: 'mode', header: 'Mode', question: 'Which mode?', options: [{ label: 'Fast' }, { label: 'Careful' }] },
      { id: 'note', question: 'Add a note', detail: 'Shown to the model' },
      { id: 'tags', question: 'Pick tags', options: [{ label: 'api' }, { label: 'ui' }], multiSelect: true },
    ],
  });
  const batchRequested = await client.waitFor(isRequested());
  assert.equal(batchRequested.interaction.kind, 'questions');
  assert.equal(batchRequested.interaction.title, 'Mode');
  assert.deepEqual(batchRequested.interaction.questions.map((question) => question.kind), ['choice', 'editor', 'choice']);
  assert.equal(batchRequested.interaction.questions[0].allowCustom, true);
  assert.equal(batchRequested.interaction.questions[2].multiSelect, true);
  assert.equal(batchRequested.interaction.questions[2].allowCustom, true);
  const batchInvalid = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: batchRequested.interaction.id,
    answer: { answers: [{ questionId: 'mode', optionId: 'Nope' }] },
  });
  assert.equal(batchInvalid.code, 'bad-request');
  const batchAnswered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: batchRequested.interaction.id,
    answer: {
      answers: [
        { questionId: 'mode', custom: 'Custom mode' },
        { questionId: 'tags', selected: ['api'], custom: 'extra' },
      ],
    },
  });
  assert.deepEqual(batchAnswered.answer, {
    answers: [
      { questionId: 'mode', custom: 'Custom mode' },
      { questionId: 'tags', selected: ['api'], custom: 'extra' },
    ],
  });
  assert.deepEqual(await batchPromise, {
    answers: [
      { id: 'mode', selected: [], custom: 'Custom mode' },
      { id: 'note', selected: [] },
      { id: 'tags', selected: ['api'], custom: 'extra' },
    ],
  });
  await client.waitFor(isResolved((message) => message.interaction.id === batchRequested.interaction.id));
  await sleep(30);
  assert.equal(client.pending(), 0);
});

test('questionCustomAnswers capability gates rich choice fields', async (t) => {
  const server = await startDshTestHost({ config: { capabilities: { questionCustomAnswers: false } } });
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.questionCustomAnswers, false);
  await client.request('sessions.open', { sessionId: 's1' });

  const choicePromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'env', question: 'Which env?', options: [{ label: 'Staging' }, { label: 'Prod' }] }],
  });
  const choiceRequested = await client.waitFor(isRequested());
  assert.equal(choiceRequested.interaction.kind, 'choice');
  assert.equal(choiceRequested.interaction.allowCustom, undefined);
  assert.equal(choiceRequested.interaction.allowEmpty, undefined);
  const customRejected = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: choiceRequested.interaction.id,
    answer: { custom: 'typed' },
  });
  assert.equal(customRejected.code, 'bad-request');
  await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: choiceRequested.interaction.id,
    answer: { optionId: 'Prod' },
  });
  assert.deepEqual(await choicePromise, { answers: [{ id: 'env', selected: ['Prod'] }] });
  await client.waitFor(isResolved((message) => message.interaction.id === choiceRequested.interaction.id));

  // Without the capability, multi-select keeps the legacy text/comma fallback.
  const multiPromise = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'tags', question: 'Pick tags', options: [{ label: 'Alpha' }, { label: 'Beta' }], multiSelect: true }],
  });
  const multiRequested = await client.waitFor(isRequested());
  assert.equal(multiRequested.interaction.kind, 'text');
  assert.match(multiRequested.interaction.detail, /Options: Alpha, Beta/);
  await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: multiRequested.interaction.id,
    answer: { text: 'alpha, extra notes' },
  });
  assert.deepEqual(await multiPromise, { answers: [{ id: 'tags', selected: ['Alpha'], custom: 'extra notes' }] });
  await client.waitFor(isResolved((message) => message.interaction.id === multiRequested.interaction.id));
});

test('timed questions: timeout keeps the interaction pending as continued and answers route through the DSH continued API', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const alert = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });
  await alert.client.request('alerts.watch', { enabled: true });

  const controller = new AbortController();
  const outcome = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'env', question: 'Which env?', options: [{ label: 'Staging' }, { label: 'Prod' }] }],
    callId: 'call_t1',
    timed: true,
    signal: controller.signal,
  });
  const requested = await client.waitFor(isRequested());
  const alertRequested = await alert.client.waitFor(isRequested());
  assert.equal(requested.interaction.id, 'dsh_question_call_t1');
  assert.equal(alertRequested.interaction.id, requested.interaction.id);
  assert.equal(alertRequested.session.title, 'First chat');

  controller.abort(Object.assign(new Error('ask_user_question timed out before the user answered'), { name: 'UserQuestionError', code: 'ASK_TIMED_OUT' }));
  await assert.rejects(outcome, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(50);

  // Timeout did not resolve or withdraw the interaction; it stays pending for a late answer.
  assert.equal(client.pending(), 0);
  assert.equal(alert.client.pending(), 0);
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(opened.pendingInteractions.map((item) => item.id), ['dsh_question_call_t1']);
  const snapshot = await alert.client.request('alerts.watch', { enabled: true });
  assert.equal(snapshot.pending.length, 1);
  assert.equal(snapshot.pending[0].interaction.id, 'dsh_question_call_t1');
  assert.equal((await client.request('sessions.list', {})).sessions.find((session) => session.id === 's1').pendingInteractions, 1);
  assert.equal(server.fixture.webPending.length, 0);

  const answered = await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: 'dsh_question_call_t1',
    answer: { optionId: 'Prod' },
  });
  assert.deepEqual(answered, {
    sessionId: 's1',
    interactionId: 'dsh_question_call_t1',
    status: 'answered',
    answer: { optionId: 'Prod' },
  });
  assert.deepEqual(server.fixture.calls.continuedAnswers, [
    { sessionId: 's1', callId: 'call_t1', answer: { answers: [{ id: 'env', selected: ['Prod'] }] } },
  ]);
  const resolved = await client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, 'dsh_question_call_t1');
  assert.equal(resolved.interaction.status, 'answered');
  assert.deepEqual(resolved.interaction.resolution.answer, { optionId: 'Prod' });
  assert.equal(resolved.interaction.resolution.answeredBy, 'agentlan');
  const alertResolved = await alert.client.waitFor(isResolved());
  assert.equal(alertResolved.session.title, 'First chat');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  assert.deepEqual((await alert.client.request('alerts.watch', { enabled: true })).pending, []);

  const again = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: 'dsh_question_call_t1',
    answer: { optionId: 'Staging' },
  });
  assert.equal(again.code, 'interaction-closed');
});

test('continued question replies settle externally and reply-queued answers report interaction-closed', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  // A web/DAEMON reply (durable user-question-reply message) settles a timed-out question.
  const controller = new AbortController();
  const outcome = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'q', question: 'Which?', options: [{ label: 'A' }, { label: 'B' }] }],
    callId: 'call_t2',
    timed: true,
    signal: controller.signal,
  });
  const requested = await client.waitFor(isRequested());
  controller.abort(Object.assign(new Error('timed out'), { name: 'UserQuestionError', code: 'ASK_TIMED_OUT' }));
  await assert.rejects(outcome, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(30);
  server.fixture.emitQuestionReply({ sessionId: 's1', callId: 'call_t2', answers: [{ id: 'q', selected: ['B'] }] });
  const resolved = await client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, requested.interaction.id);
  assert.equal(resolved.interaction.status, 'answered');
  assert.deepEqual(resolved.interaction.resolution.answer, { optionId: 'B' });
  assert.equal(resolved.interaction.resolution.answeredBy, 'dsh');
  const late = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: requested.interaction.id,
    answer: { optionId: 'A' },
  });
  assert.equal(late.code, 'interaction-closed');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);

  // A reply queued elsewhere makes the phone answer interaction-closed; the pending
  // interaction stays until the reply message settles it.
  server.fixture.continuedAnswerError = new HostError('interaction-closed', 'This question was already answered.', { reason: 'reply-queued' });
  const controller2 = new AbortController();
  const outcome2 = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'q2', question: 'Which?', options: [{ label: 'Yes' }, { label: 'No' }] }],
    callId: 'call_t3',
    timed: true,
    signal: controller2.signal,
  });
  const requested2 = await client.waitFor(isRequested());
  controller2.abort(Object.assign(new Error('timed out'), { name: 'UserQuestionError', code: 'ASK_TIMED_OUT' }));
  await assert.rejects(outcome2, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(30);
  const queued = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: requested2.interaction.id,
    answer: { optionId: 'Yes' },
  });
  assert.equal(queued.type, 'error');
  assert.equal(queued.code, 'interaction-closed');
  assert.deepEqual(
    (await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions.map((item) => item.id),
    [requested2.interaction.id],
  );
  server.fixture.emitQuestionReply({ sessionId: 's1', callId: 'call_t3', answers: [{ id: 'q2', selected: ['No'] }] });
  const resolved2 = await client.waitFor(isResolved((message) => message.interaction.id === requested2.interaction.id));
  assert.deepEqual(resolved2.interaction.resolution.answer, { optionId: 'No' });
  assert.equal(resolved2.interaction.resolution.answeredBy, 'dsh');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  server.fixture.continuedAnswerError = undefined;

  // A rejected continued answer (question no longer answerable) withdraws the pending interaction.
  server.fixture.continuedAnswerResult = false;
  const controller3 = new AbortController();
  const outcome3 = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'q3', question: 'Which?', options: [{ label: 'X' }, { label: 'Y' }] }],
    callId: 'call_t4',
    timed: true,
    signal: controller3.signal,
  });
  const requested3 = await client.waitFor(isRequested());
  controller3.abort(Object.assign(new Error('timed out'), { name: 'UserQuestionError', code: 'ASK_TIMED_OUT' }));
  await assert.rejects(outcome3, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(30);
  const closed = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: requested3.interaction.id,
    answer: { optionId: 'X' },
  });
  assert.equal(closed.code, 'interaction-closed');
  const resolved3 = await client.waitFor(isResolved((message) => message.interaction.id === requested3.interaction.id));
  assert.equal(resolved3.interaction.status, 'cancelled');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  server.fixture.continuedAnswerResult = undefined;
});

test('question cancellation withdraws the pending interaction', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });

  const controller = new AbortController();
  const outcome = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'q', question: 'Which?', options: [{ label: 'A' }, { label: 'B' }] }],
    callId: 'call_cancel',
    timed: true,
    signal: controller.signal,
  });
  const requested = await client.waitFor(isRequested());
  controller.abort(Object.assign(new Error('turn cancelled'), { name: 'UserQuestionError', code: 'ASK_CANCELLED' }));
  await assert.rejects(outcome, (error) => error.code === 'ASK_CANCELLED');
  const resolved = await client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, requested.interaction.id);
  assert.equal(resolved.interaction.status, 'cancelled');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  assert.equal(server.fixture.webPending.length, 0);

  // Approval request aborts are also withdrawn.
  const approvalController = new AbortController();
  const approvalOutcome = server.fixture.requestApproval({
    sessionId: 's1',
    toolName: 'bash',
    callId: 'call_abort',
    reason: 'Withdrawn',
    signal: approvalController.signal,
  });
  const approvalRequested = await client.waitFor(isRequested());
  approvalController.abort(new Error('tool cancelled'));
  assert.equal(await approvalOutcome, 'cancelled');
  const approvalResolved = await client.waitFor(isResolved((message) => message.interaction.id === approvalRequested.interaction.id));
  assert.equal(approvalResolved.interaction.status, 'cancelled');
  const late = await client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: approvalRequested.interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(late.code, 'interaction-closed');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
});

test('reconnect snapshots relink pending interactions without duplicate prompts', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const first = await openClient(server, t);
  const alert = await openClient(server, t);
  await first.client.request('sessions.open', { sessionId: 's1' });
  await alert.client.request('alerts.watch', { enabled: true });

  const approvalOutcome = server.fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_r1', reason: 'First pending' });
  const questionOutcome = server.fixture.requestQuestion({
    sessionId: 's1',
    questions: [{ id: 'q', question: 'Second pending?', options: [{ label: 'Yes' }, { label: 'No' }] }],
    callId: 'call_rq',
  });
  const approvalRequested = await first.client.waitFor(isRequested());
  const questionRequested = await first.client.waitFor(isRequested());
  const approvalId = approvalRequested.interaction.id;
  const questionId = questionRequested.interaction.id;
  await alert.client.waitFor(isRequested((message) => message.interaction.id === approvalId));
  await alert.client.waitFor(isRequested((message) => message.interaction.id === questionId));

  // Both original clients go away.
  await first.client.close();
  await alert.client.close();

  // A new client gets both pending interactions from snapshots only.
  const second = await openClient(server, t);
  const watch = await second.client.request('alerts.watch', { enabled: true });
  assert.deepEqual(watch.pending.map((entry) => entry.interaction.id), [approvalId, questionId]);
  assert.equal(watch.pending[0].session.title, 'First chat');
  assert.equal(watch.pending[0].interaction.prompt, 'First pending');
  const open = await second.client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(open.pendingInteractions.map((item) => item.id), [approvalId, questionId]);
  await sleep(40);
  assert.equal(second.client.pending(), 0);

  // Answer the approval; the question stays pending in the next snapshot.
  await second.client.request('interactions.answer', { sessionId: 's1', interactionId: approvalId, answer: { optionId: 'allow' } });
  const resolved = await second.client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, approvalId);
  assert.equal(await approvalOutcome, 'allowed-once');
  const afterApproval = await second.client.request('alerts.watch', { enabled: true });
  assert.deepEqual(afterApproval.pending.map((entry) => entry.interaction.id), [questionId]);

  // A third client answers the remaining question.
  const third = await openClient(server, t);
  const openThird = await third.client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(openThird.pendingInteractions.map((item) => item.id), [questionId]);
  await third.client.request('interactions.answer', { sessionId: 's1', interactionId: questionId, answer: { optionId: 'Yes' } });
  assert.deepEqual(await questionOutcome, { answers: [{ id: 'q', selected: ['Yes'] }] });
  await second.client.waitFor(isResolved((message) => message.interaction.id === questionId));
  await third.client.waitFor(isResolved((message) => message.interaction.id === questionId));

  // A later client sees no pending interactions and no duplicate prompts.
  const last = await openClient(server, t);
  assert.deepEqual((await last.client.request('alerts.watch', { enabled: true })).pending, []);
  assert.deepEqual((await last.client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
  assert.equal((await last.client.request('sessions.list', {})).sessions.find((session) => session.id === 's1').pendingInteractions, 0);
  await sleep(40);
  assert.equal(last.client.pending(), 0);
});

test('interaction capability gates: disabled interactions return not-supported and requests go downstream only', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.interactions, true);
  await client.request('sessions.open', { sessionId: 's1' });
  // Rename/pin/archive remain available; delete is still not offered by DSH.
  assert.equal((await client.request('sessions.pin', { sessionId: 's1', pinned: true })).session.pinned, true);
  const deleted = await client.sendCommand('sessions.delete', { sessionId: 's1' });
  assert.equal(deleted.code, 'not-supported');

  const fixture = await createDshFixture();
  fixture.services.available.interactions = false;
  const disabled = await startDshTestHost({ fixture });
  t.after(() => disabled.close());
  const off = await openClient(disabled, t);
  assert.equal(off.hello.capabilities.interactions, false);
  const rejected = await off.client.sendCommand('interactions.answer', {
    sessionId: 's1',
    interactionId: 'dsh_approval_x',
    answer: { optionId: 'allow' },
  });
  assert.equal(rejected.type, 'error');
  assert.equal(rejected.code, 'not-supported');
  assert.equal(rejected.message, 'Not supported yet: approvals and questions.');

  // DSH requests reach the web answerer only; the AgentLAN host publishes nothing.
  const outcome = fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_off', reason: 'Disabled' });
  await sleep(30);
  assert.equal(off.client.pending(), 0);
  assert.equal(fixture.webPending.length, 1);
  assert.equal(fixture.webAnswerApproval('allowed-once'), true);
  assert.equal(await outcome, 'allowed-once');
  assert.deepEqual((await off.client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
});

test('without attached clients or a web answerer DSH requests fail closed instead of hanging', async (t) => {
  const server = await startDshTestHost();
  t.after(() => server.close());
  server.fixture.setWebMode('unavailable');

  // No WebSocket clients attached: approval resolves 'unavailable', questions reject NO_PROVIDER.
  const approvalOutcome = await server.fixture.requestApproval({ sessionId: 's1', toolName: 'bash', callId: 'call_none', reason: 'Nobody is attached' });
  assert.equal(approvalOutcome, 'unavailable');
  await assert.rejects(
    server.fixture.requestQuestion({ sessionId: 's1', questions: [{ id: 'q', question: 'Anybody?' }], callId: 'call_none_q' }),
    (error) => error.code === 'NO_PROVIDER',
  );
  assert.equal(server.fixture.webPending.length, 0);

  // With a client attached the same downstream failure waits for the AgentLAN answer.
  const { client } = await openClient(server, t);
  await client.request('sessions.open', { sessionId: 's1' });
  const pendingOutcome = server.fixture.requestApproval({
    sessionId: 's1',
    toolName: 'bash',
    callId: 'call_wait',
    reason: 'The phone can answer',
  });
  const requested = await client.waitFor(isRequested());
  await sleep(30);
  assert.deepEqual(
    (await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions.map((item) => item.id),
    [requested.interaction.id],
  );
  await client.request('interactions.answer', {
    sessionId: 's1',
    interactionId: requested.interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(await pendingOutcome, 'allowed-once');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 's1' })).pendingInteractions, []);
});
