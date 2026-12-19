import test from 'node:test';
import assert from 'node:assert/strict';
import { HostError } from '../../shared/src/index.js';
import { connectWs, login } from '../../shared/test-support/harness.js';
import { createCordisServices } from '../src/cordis-services.js';
import { startDshPlugin } from '../src/plugin.js';
import { createFakeDshCordis } from '../test-support/cordis-fixture.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const PLAN = '# Plan\n\n1. First step';

function pluginConfig(fixture) {
  return {
    port: 0,
    bind: '127.0.0.1',
    home: fixture.home,
    roots: [fixture.home],
    pinFile: fixture.home + '/.config/agentlan/dsh/pin',
    dataDir: fixture.home + '/.config/agentlan/dsh',
    printPairing: false,
    mdns: false,
    logLevel: 'info',
  };
}

async function startPluginHost(t, options = {}) {
  const fixture = await createFakeDshCordis(options);
  t.after(() => fixture.cleanup());
  const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
  t.after(() => state.stop());
  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  const wsUrl = `ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`;
  return { fixture, state, baseUrl, wsUrl, pin: state.host.auth.getPin() };
}

async function connect(server, t) {
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  return { client, hello };
}

function isRequested(predicate = () => true) {
  return (message) => message.type === 'interaction' && message.action === 'requested' && predicate(message);
}

function isResolved(predicate = () => true) {
  return (message) => message.type === 'interaction' && message.action === 'resolved' && predicate(message);
}

function timedOutError() {
  return Object.assign(new Error('ask_user_question timed out before the user answered'), { name: 'UserQuestionError', code: 'ASK_TIMED_OUT' });
}

test('plugin listeners race phone and web answers through the fake Cordis gateway', async (t) => {
  const server = await startPluginHost(t);
  const { client, hello } = await connect(server, t);
  assert.equal(hello.capabilities.interactions, true);
  await client.request('sessions.open', { sessionId: 'dsh_s1' });

  // Phone answers first: the forwarded web pending request is cancelled through the gateway.
  const phoneOutcome = server.fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_1', reason: 'Run the tests' });
  const requested = await client.waitFor(isRequested());
  assert.equal(requested.interaction.kind, 'confirm');
  assert.equal(requested.interaction.prompt, 'Run the tests');
  assert.equal(server.fixture.webPending.length, 1);
  assert.equal(server.fixture.ctx.get('typertGateway').pendingRemoteEvents.size, 1);
  const phoneAnswer = await client.request('interactions.answer', {
    sessionId: 'dsh_s1',
    interactionId: requested.interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(phoneAnswer.status, 'answered');
  const resolved = await client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, requested.interaction.id);
  assert.equal(resolved.interaction.resolution.answeredBy, 'agentlan');
  assert.equal(await phoneOutcome, 'allowed-once');
  assert.equal(server.fixture.webPending.length, 0);
  assert.equal(server.fixture.ctx.get('typertGateway').pendingRemoteEvents.size, 0);
  assert.deepEqual(server.fixture.calls.webCancelled.map((entry) => [entry.event, entry.agentId]), [
    ['approval/request', 'dsh_s1'],
  ]);

  // Web answers first: the phone sees the resolved event and cannot answer again.
  const webOutcome = server.fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'fs_write', callId: 'call_2', reason: 'Write output' });
  const webRequested = await client.waitFor(isRequested());
  assert.equal(server.fixture.webAnswerApproval('rejected'), true);
  const webResolved = await client.waitFor(isResolved());
  assert.equal(webResolved.interaction.id, webRequested.interaction.id);
  assert.deepEqual(webResolved.interaction.resolution.answer, { optionId: 'deny' });
  assert.equal(webResolved.interaction.resolution.answeredBy, 'dsh');
  assert.equal(await webOutcome, 'rejected');
  const latePhone = await client.sendCommand('interactions.answer', {
    sessionId: 'dsh_s1',
    interactionId: webRequested.interaction.id,
    answer: { optionId: 'allow' },
  });
  assert.equal(latePhone.code, 'interaction-closed');

  // Plan review over Cordis: a generic question batch answered by the phone.
  const planOutcome = server.fixture.requestQuestion({
    sessionId: 'dsh_s1',
    questions: [
      {
        id: 'plan-review',
        header: 'Plan review',
        question: 'Approve this plan?',
        detail: PLAN,
        options: [{ label: 'Approve' }, { label: 'Keep planning' }],
        intent: { kind: 'plan-review', approve: 'Approve' },
      },
    ],
  });
  const planRequested = await client.waitFor(isRequested());
  assert.equal(planRequested.interaction.kind, 'questions');
  assert.equal(planRequested.interaction.detail, PLAN);
  assert.equal(planRequested.interaction.questions[0].kind, 'choice');
  await client.request('interactions.answer', {
    sessionId: 'dsh_s1',
    interactionId: planRequested.interaction.id,
    answer: { answers: [{ questionId: 'plan-review', optionId: 'Approve' }] },
  });
  assert.deepEqual(await planOutcome, { answers: [{ id: 'plan-review', selected: ['Approve'] }] });
  await client.waitFor(isResolved((message) => message.interaction.id === planRequested.interaction.id));
  assert.equal(server.fixture.webPending.length, 0);
  await sleep(30);
  assert.equal(client.pending(), 0);
});

test('timed questions continue through ctx.userQuestions.answer and replies settle externally', async (t) => {
  const server = await startPluginHost(t);
  const { client } = await connect(server, t);
  await client.request('sessions.open', { sessionId: 'dsh_s1' });

  // Timeout keeps the interaction pending; a phone answer goes through userQuestions.answer.
  const controller = new AbortController();
  const outcome = server.fixture.requestQuestion({
    sessionId: 'dsh_s1',
    questions: [{ id: 'env', question: 'Which env?', options: [{ label: 'Staging' }, { label: 'Prod' }] }],
    callId: 'call_t1',
    timed: true,
    signal: controller.signal,
  });
  const requested = await client.waitFor(isRequested());
  assert.equal(requested.interaction.id, 'dsh_question_call_t1');
  controller.abort(timedOutError());
  await assert.rejects(outcome, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(40);
  assert.equal(client.pending(), 0);
  assert.deepEqual(
    (await client.request('sessions.open', { sessionId: 'dsh_s1' })).pendingInteractions.map((item) => item.id),
    ['dsh_question_call_t1'],
  );
  assert.equal(server.fixture.webPending.length, 0);
  await client.request('interactions.answer', {
    sessionId: 'dsh_s1',
    interactionId: 'dsh_question_call_t1',
    answer: { optionId: 'Prod' },
  });
  assert.deepEqual(server.fixture.calls.continuedAnswers, [
    { sessionId: 'dsh_s1', callId: 'call_t1', answer: { answers: [{ id: 'env', selected: ['Prod'] }] } },
  ]);
  const resolved = await client.waitFor(isResolved());
  assert.equal(resolved.interaction.id, 'dsh_question_call_t1');
  assert.deepEqual(resolved.interaction.resolution.answer, { optionId: 'Prod' });

  // A reply already queued elsewhere reports interaction-closed; the durable reply event settles it.
  server.fixture.continuedError = Object.assign(new Error('a reply is already queued'), {
    name: 'UserQuestionError',
    code: 'REPLY_QUEUED',
  });
  const controller2 = new AbortController();
  const outcome2 = server.fixture.requestQuestion({
    sessionId: 'dsh_s1',
    questions: [{ id: 'q2', question: 'Which?', options: [{ label: 'Yes' }, { label: 'No' }] }],
    callId: 'call_t2',
    timed: true,
    signal: controller2.signal,
  });
  const requested2 = await client.waitFor(isRequested());
  controller2.abort(timedOutError());
  await assert.rejects(outcome2, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(30);
  const queued = await client.sendCommand('interactions.answer', {
    sessionId: 'dsh_s1',
    interactionId: requested2.interaction.id,
    answer: { optionId: 'Yes' },
  });
  assert.equal(queued.code, 'interaction-closed');
  assert.deepEqual(
    (await client.request('sessions.open', { sessionId: 'dsh_s1' })).pendingInteractions.map((item) => item.id),
    [requested2.interaction.id],
  );
  server.fixture.emitQuestionReply({ sessionId: 'dsh_s1', callId: 'call_t2', answers: [{ id: 'q2', selected: ['No'] }] });
  const resolved2 = await client.waitFor(isResolved((message) => message.interaction.id === requested2.interaction.id));
  assert.deepEqual(resolved2.interaction.resolution.answer, { optionId: 'No' });
  assert.equal(resolved2.interaction.resolution.answeredBy, 'dsh');
  assert.deepEqual((await client.request('sessions.open', { sessionId: 'dsh_s1' })).pendingInteractions, []);
  server.fixture.continuedError = undefined;

  // A rejected continued answer (false) withdraws the pending interaction.
  server.fixture.continuedResult = false;
  const controller3 = new AbortController();
  const outcome3 = server.fixture.requestQuestion({
    sessionId: 'dsh_s1',
    questions: [{ id: 'q3', question: 'Which?', options: [{ label: 'X' }, { label: 'Y' }] }],
    callId: 'call_t3',
    timed: true,
    signal: controller3.signal,
  });
  const requested3 = await client.waitFor(isRequested());
  controller3.abort(timedOutError());
  await assert.rejects(outcome3, (error) => error.code === 'ASK_TIMED_OUT');
  await sleep(30);
  const closed = await client.sendCommand('interactions.answer', {
    sessionId: 'dsh_s1',
    interactionId: requested3.interaction.id,
    answer: { optionId: 'X' },
  });
  assert.equal(closed.code, 'interaction-closed');
  const resolved3 = await client.waitFor(isResolved((message) => message.interaction.id === requested3.interaction.id));
  assert.equal(resolved3.interaction.status, 'cancelled');
  server.fixture.continuedResult = undefined;
});

test('approval/asked, approval/decided and question-reply session events never create duplicate prompts', async (t) => {
  const server = await startPluginHost(t);
  const { client } = await connect(server, t);
  await client.request('sessions.open', { sessionId: 'dsh_s1' });

  server.fixture.appendEvent('dsh_s1', 'approval/asked', { id: 'appr_1', toolName: 'bash', callId: 'call_audit', reason: 'Audit only' });
  server.fixture.appendEvent('dsh_s1', 'approval/decided', { id: 'appr_1', outcome: 'allowed-once' });
  server.fixture.appendEvent('dsh_s1', 'user/message', {
    id: 'msg_reply_audit',
    role: 'user',
    source: { kind: 'user-question-reply', callId: 'call_unknown', outcome: 'answered' },
    content: [{ type: 'text', text: JSON.stringify({ kind: 'answer_to_pending_question', tool: 'ask_user_question', callId: 'call_unknown', questions: [], answers: [] }) }],
  });
  await sleep(50);
  assert.equal(client.pending(), 0);
  const opened = await client.request('sessions.open', { sessionId: 'dsh_s1' });
  assert.deepEqual(opened.pendingInteractions, []);
  // The question-reply user message is not a chat item.
  assert.deepEqual(
    opened.transcript.items.map((item) => item.id),
    ['user_req_seed', 'think_1_1', 'asst_1_1', 'tool_call_seed'],
  );
});

test('cancelForwardedInteraction is guarded and matches the exact forwarded request', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: fixture.home + '/uploads' });
  const captured = {};
  const unsubscribe = services.subscribeInteractions({
    onApprovalRequest: async (request, next) => {
      captured[request.callId ?? 'no-call'] = request;
      const downstream = next();
      downstream.catch(() => {});
      return downstream;
    },
    onQuestionRequest: async (request, next) => {
      captured[request.wait?.callId ?? 'no-call'] = request;
      const downstream = next();
      downstream.catch(() => {});
      return downstream;
    },
  });

  // Missing gateway/cancel capability degrades to false without throwing.
  const noGatewayCtx = { ...fixture.ctx, get: (name) => (name === 'typertGateway' ? undefined : fixture.ctx.get(name)) };
  const noGateway = createCordisServices(noGatewayCtx, { uploadsDir: fixture.home + '/uploads' });
  const pendingApproval = fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_c1', reason: 'Cancel me' });
  // The gateway cancel rejects the forwarded waterfall promise; observe it
  // immediately so the rejection is exercised, not reported as unhandled.
  pendingApproval.catch(() => {});
  await sleep(20);
  const approvalRequest = captured.call_c1;
  assert.equal(noGateway.cancelForwardedInteraction({ event: 'approval/request', request: approvalRequest }), false);
  // Wrong agent does not match.
  const wrongAgent = { ...approvalRequest, agent: { ...approvalRequest.agent, id: 'dsh_s2' } };
  assert.equal(services.cancelForwardedInteraction({ event: 'approval/request', request: wrongAgent }), false);
  // Wrong tool/call does not match.
  assert.equal(services.cancelForwardedInteraction({ event: 'approval/request', request: { ...approvalRequest, callId: 'other' } }), false);
  assert.equal(services.cancelForwardedInteraction({ event: 'approval/request', request: { ...approvalRequest, toolName: 'fs_read' } }), false);
  // Unknown event does not match.
  assert.equal(services.cancelForwardedInteraction({ event: 'other/request', request: approvalRequest }), false);
  assert.equal(fixture.webPending.length, 1);
  assert.equal(services.cancelForwardedInteraction({ event: 'approval/request', request: approvalRequest }), true);
  assert.equal(fixture.webPending.length, 0);
  assert.equal(services.cancelForwardedInteraction({ event: 'approval/request', request: approvalRequest }), false);
  await sleep(20);
  assert.equal(await pendingApproval.catch((error) => error.message), 'AgentLAN answered the interaction');

  // Ambiguous identical pending requests are left alone (no wrong prompt cancelled).
  const p1 = fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_same', reason: 'One' });
  const p2 = fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_same', reason: 'Two' });
  p1.catch(() => {});
  p2.catch(() => {});
  await sleep(20);
  assert.equal(fixture.webPending.length, 2);
  const firstSame = fixture.webPending[0].request;
  assert.equal(services.cancelForwardedInteraction({ event: 'approval/request', request: firstSame }), false);
  assert.equal(fixture.webPending.length, 2);
  // Resolve both web pending entries so no promise stays pending.
  while (fixture.webPending.length > 0) fixture.webAnswerApproval('rejected');
  await sleep(20);

  // Questions match by wait.callId, or by question ids when there is no call id.
  const questionPromise = fixture.requestQuestion({
    sessionId: 'dsh_s1',
    questions: [{ id: 'q1', question: 'Which?', options: [{ label: 'A' }, { label: 'B' }] }],
    callId: 'call_q1',
  });
  questionPromise.catch(() => {});
  await sleep(20);
  const questionRequest = captured.call_q1;
  assert.equal(services.cancelForwardedInteraction({ event: 'user-questions/request', request: { ...questionRequest, wait: { callId: 'other' } } }), false);
  assert.equal(services.cancelForwardedInteraction({ event: 'user-questions/request', request: questionRequest }), true);
  assert.equal(fixture.webPending.length, 0);

  const noWaitPromise = fixture.requestQuestion({ sessionId: 'dsh_s1', questions: [{ id: 'q2', question: 'Which?' }] });
  noWaitPromise.catch(() => {});
  await sleep(20);
  const noWaitRequest = captured['no-call'];
  assert.equal(services.cancelForwardedInteraction({ event: 'user-questions/request', request: noWaitRequest }), true);
  assert.equal(fixture.webPending.length, 0);
  unsubscribe();
});

test('answerContinuedQuestion maps DSH user-question errors to protocol errors', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: fixture.home + '/uploads' });
  const answer = { answers: [{ id: 'q', selected: ['A'] }] };
  assert.equal(await services.answerContinuedQuestion({ sessionId: 'dsh_s1', callId: 'call_1', answer }), true);
  assert.deepEqual(fixture.calls.continuedAnswers.at(-1), { sessionId: 'dsh_s1', callId: 'call_1', answer });

  fixture.continuedError = Object.assign(new Error('queued'), { name: 'UserQuestionError', code: 'REPLY_QUEUED' });
  await assert.rejects(
    () => services.answerContinuedQuestion({ sessionId: 'dsh_s1', callId: 'call_1', answer }),
    (error) => error instanceof HostError && error.code === 'interaction-closed' && error.data?.reason === 'reply-queued',
  );
  fixture.continuedError = Object.assign(new Error('bad batch'), { name: 'UserQuestionError', code: 'BAD_ANSWER' });
  await assert.rejects(
    () => services.answerContinuedQuestion({ sessionId: 'dsh_s1', callId: 'call_1', answer }),
    (error) => error instanceof HostError && error.code === 'bad-request',
  );
  fixture.continuedError = Object.assign(new Error('not live'), { name: 'UserQuestionError', code: 'CALLER_NOT_LIVE' });
  await assert.rejects(
    () => services.answerContinuedQuestion({ sessionId: 'dsh_s1', callId: 'call_1', answer }),
    (error) => error instanceof HostError && error.code === 'interaction-closed',
  );
  fixture.continuedError = undefined;
  fixture.continuedResult = false;
  assert.equal(await services.answerContinuedQuestion({ sessionId: 'dsh_s1', callId: 'call_1', answer }), false);
  fixture.continuedResult = undefined;
  await assert.rejects(
    () => services.answerContinuedQuestion({ sessionId: 'missing', callId: 'call_1', answer }),
    (error) => error instanceof HostError && error.code === 'interaction-closed',
  );
});

test('plugin disposal withdraws pending interactions and stops answering DSH requests', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  const auth = await login(baseUrl, state.host.auth.getPin());
  const client = await connectWs(`ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`, auth.cookie);
  await client.waitFor((message) => message.type === 'hello');
  await client.request('sessions.open', { sessionId: 'dsh_s1' });

  const pendingOutcome = fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_p1', reason: 'Pending at shutdown' });
  const requested = await client.waitFor(isRequested());
  assert.equal(requested.interaction.kind, 'confirm');
  assert.equal(fixture.webPending.length, 1);

  await fixture.ctx.dispose();
  assert.equal(await pendingOutcome, 'cancelled');
  await assert.rejects(() => fetch(`${baseUrl}/agentlan/v1/info`));
  await client.close();

  // After disposal the plugin no longer answers: the request goes to the web bridge only.
  const afterDispose = fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_p2', reason: 'After shutdown' });
  await sleep(20);
  assert.equal(fixture.webPending.length, 1);
  assert.equal(fixture.webAnswerApproval('allowed-once'), true);
  assert.equal(await afterDispose, 'allowed-once');
});

test('requests fail closed through the Cordis binding without clients or a web answerer', async (t) => {
  const server = await startPluginHost(t);
  server.fixture.setWebMode('unavailable');
  const outcome = await server.fixture.requestApproval({ sessionId: 'dsh_s1', toolName: 'bash', callId: 'call_none', reason: 'Nobody attached' });
  assert.equal(outcome, 'unavailable');
  await assert.rejects(
    server.fixture.requestQuestion({ sessionId: 'dsh_s1', questions: [{ id: 'q', question: 'Anyone?' }], callId: 'call_none_q' }),
    (error) => error.code === 'NO_PROVIDER',
  );
  assert.equal(server.fixture.webPending.length, 0);
});
