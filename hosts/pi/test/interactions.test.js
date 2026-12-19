import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestPiHost } from '../test-support/pi-harness.js';

const CASES = [
  {
    method: 'confirm',
    trigger: 'TRIGGER_INTERACTION_CONFIRM',
    expected: {
      kind: 'confirm',
      title: 'Allow tool?',
      prompt: 'Run a dangerous command?',
      options: [{ id: 'yes', label: 'Yes' }, { id: 'no', label: 'No' }],
    },
    answer: { optionId: 'yes' },
    expectedAnswer: { optionId: 'yes' },
    expectedResponse: { confirmed: true },
    expectedReplyText: 'Echo: decision:allowed',
  },
  {
    method: 'select',
    trigger: 'TRIGGER_INTERACTION_SELECT',
    expected: {
      kind: 'choice',
      title: 'Choose one',
      prompt: 'Choose one',
      options: [{ id: 'opt_0', label: 'Alpha' }, { id: 'opt_1', label: 'Beta' }],
    },
    answer: { optionId: 'opt_1' },
    expectedAnswer: { optionId: 'opt_1' },
    expectedResponse: { value: 'Beta' },
    expectedReplyText: 'Echo: selected:Beta',
  },
  {
    method: 'input',
    trigger: 'TRIGGER_INTERACTION_INPUT',
    expected: {
      kind: 'text',
      title: 'Your name',
      prompt: 'Your name',
      allowEmpty: true,
    },
    answer: { text: 'Ada' },
    expectedAnswer: { text: 'Ada' },
    expectedResponse: { value: 'Ada' },
    expectedReplyText: 'Echo: input:Ada',
  },
  {
    method: 'editor',
    trigger: 'TRIGGER_INTERACTION_EDITOR',
    expected: {
      kind: 'editor',
      title: 'Edit notes',
      prompt: 'Edit notes',
      defaultValue: 'initial',
      allowEmpty: true,
    },
    answer: { text: 'changed notes' },
    expectedAnswer: { text: 'changed notes' },
    expectedResponse: { value: 'changed notes' },
    expectedReplyText: 'Echo: edited:changed notes',
  },
];

for (const testCase of CASES) {
  test(`Pi ${testCase.method} dialog maps to a normalized interaction and routes the answer`, async () => {
    const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
    try {
      const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: `Dialog ${testCase.method}` });
      const sessionId = created.session.id;
      const cookie = (await t.login()).cookie;
      const a = await t.connectCollector(cookie);
      const b = await t.connectCollector(cookie);
      await a.client.waitFor((message) => message.type === 'hello');
      await b.client.waitFor((message) => message.type === 'hello');
      await a.client.request('sessions.open', { sessionId });
      await b.client.request('sessions.open', { sessionId });
      await b.client.request('alerts.watch', { enabled: true });

      const prompt = await a.client.request('session.prompt', { sessionId, text: `${testCase.trigger} please` });
      const requestedA = await a.client.waitFor((message) => message.type === 'interaction' && message.action === 'requested', 3000);
      const requestedB = await b.client.waitFor((message) => message.type === 'interaction' && message.action === 'requested', 3000);
      assert.equal(requestedA.interaction.id, requestedB.interaction.id);
      const interaction = requestedA.interaction;
      assert.equal(interaction.status, 'pending');
      assert.equal(interaction.kind, testCase.expected.kind);
      assert.equal(interaction.title, testCase.expected.title);
      assert.equal(interaction.prompt, testCase.expected.prompt);
      if (testCase.expected.options) assert.deepEqual(interaction.options, testCase.expected.options);
      if (testCase.expected.defaultValue !== undefined) assert.equal(interaction.defaultValue, testCase.expected.defaultValue);
      if (testCase.expected.allowEmpty !== undefined) assert.equal(interaction.allowEmpty, testCase.expected.allowEmpty);
      if (testCase.method === 'input') assert.match(interaction.detail, /Placeholder: type here/);
      assert.equal(typeof interaction.createdAt, 'number');
      assert.equal(interaction.resolution, undefined);

      const openPending = await b.client.request('sessions.open', { sessionId });
      assert.equal(openPending.pendingInteractions.length, 1);
      assert.equal(openPending.pendingInteractions[0].id, interaction.id);
      assert.equal(openPending.session.pendingInteractions, 1);
      assert.equal(openPending.activeRun.runId, prompt.runId);
      const alertSnapshot = await b.client.request('alerts.watch', { enabled: true });
      assert.equal(alertSnapshot.pending.length, 1);
      assert.equal(alertSnapshot.pending[0].interaction.id, interaction.id);
      assert.equal(alertSnapshot.pending[0].session.id, sessionId);
      assert.equal(alertSnapshot.pending[0].session.title, `Dialog ${testCase.method}`);

      // Invalid answers fail without closing the interaction.
      const invalidAnswer = testCase.method === 'confirm' || testCase.method === 'select'
        ? { optionId: 'not-an-option' }
        : { optionId: 'yes' };
      await assert.rejects(
        a.client.request('interactions.answer', { sessionId, interactionId: interaction.id, answer: invalidAnswer }),
        (error) => error.code === 'bad-request',
      );
      assert.equal((await a.client.request('sessions.open', { sessionId })).pendingInteractions.length, 1);

      const answerResult = await b.client.request('interactions.answer', {
        sessionId,
        interactionId: interaction.id,
        answer: testCase.answer,
      });
      assert.equal(answerResult.status, 'answered');
      assert.equal(answerResult.sessionId, sessionId);
      assert.equal(answerResult.interactionId, interaction.id);
      assert.deepEqual(answerResult.answer, testCase.expectedAnswer);

      const resolvedA = await a.client.waitFor((message) => message.type === 'interaction' && message.action === 'resolved', 3000);
      assert.equal(resolvedA.interaction.id, interaction.id);
      assert.equal(resolvedA.interaction.status, 'answered');
      assert.equal(resolvedA.interaction.resolution.status, 'answered');
      assert.deepEqual(resolvedA.interaction.resolution.answer, testCase.expectedAnswer);
      assert.equal(typeof resolvedA.interaction.resolution.answeredAt, 'number');

      // The first accepted answer wins for every device.
      await assert.rejects(
        a.client.request('interactions.answer', { sessionId, interactionId: interaction.id, answer: testCase.answer }),
        (error) => error.code === 'interaction-closed',
      );
      await assert.rejects(
        a.client.request('interactions.answer', { sessionId, interactionId: 'i_missing', answer: testCase.answer }),
        (error) => error.code === 'not-found',
      );
      await assert.rejects(
        a.client.request('interactions.answer', { sessionId: 'missing-session', interactionId: interaction.id, answer: testCase.answer }),
        (error) => error.code === 'not-found',
      );

      const finished = await a.client.waitFor((message) => message.type === 'run' && message.runId === prompt.runId && message.status === 'finished', 5000);
      assert.equal(finished.status, 'finished');
      assert.equal((await t.readStubLog()).filter((record) => record.event === 'extension_ui_response_received' && record.method === testCase.method).length, 1);
      const routed = (await t.readStubLog()).filter((record) => record.event === 'extension_ui_response_received').at(-1);
      assert.equal(routed.id.startsWith(`ui-${testCase.method}-`), true);
      for (const [key, value] of Object.entries(testCase.expectedResponse)) {
        assert.equal(routed.response[key], value, `routed ${key}`);
      }
      const openAfter = await a.client.request('sessions.open', { sessionId });
      assert.deepEqual(openAfter.pendingInteractions, []);
      assert.equal(openAfter.session.pendingInteractions, 0);
      assert.ok(openAfter.transcript.items.some((item) => item.text.includes(testCase.expectedReplyText)));
      await a.client.close();
      await b.client.close();
    } finally {
      await t.cleanup();
    }
  });
}

test('interaction timeouts expire and cancel the Pi dialog', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Timeout chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const collector = await t.connectCollector(cookie);
    await collector.client.waitFor((message) => message.type === 'hello');
    await collector.client.request('sessions.open', { sessionId });
    const prompt = await collector.client.request('session.prompt', {
      sessionId,
      text: 'TRIGGER_INTERACTION_CONFIRM TRIGGER_INTERACTION_TIMEOUT',
    });
    const requested = await collector.client.waitFor((message) => message.type === 'interaction' && message.action === 'requested', 3000);
    assert.equal(typeof requested.interaction.expiresAt, 'number');
    assert.ok(requested.interaction.expiresAt > requested.interaction.createdAt);
    const resolved = await collector.client.waitFor((message) => message.type === 'interaction' && message.action === 'resolved', 3000);
    assert.equal(resolved.interaction.status, 'expired');
    assert.deepEqual(resolved.interaction.resolution, { status: 'expired' });

    await assert.rejects(
      collector.client.request('interactions.answer', { sessionId, interactionId: requested.interaction.id, answer: { optionId: 'yes' } }),
      (error) => error.code === 'interaction-closed',
    );
    const finished = await collector.client.waitFor((message) => message.type === 'run' && message.runId === prompt.runId && message.status === 'finished', 5000);
    assert.equal(finished.status, 'finished');
    const cancelled = (await t.readStubLog()).filter((record) => record.event === 'extension_ui_response_received').at(-1);
    assert.equal(cancelled.response.cancelled, true);
    const openAfter = await collector.client.request('sessions.open', { sessionId });
    assert.deepEqual(openAfter.pendingInteractions, []);
    await collector.client.close();
  } finally {
    await t.cleanup();
  }
});

test('stopping a run cancels its pending interaction and resolves every watcher', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Cancel chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const a = await t.connectCollector(cookie);
    const b = await t.connectCollector(cookie);
    await a.client.waitFor((message) => message.type === 'hello');
    await b.client.waitFor((message) => message.type === 'hello');
    await a.client.request('sessions.open', { sessionId });
    await b.client.request('sessions.open', { sessionId });
    const prompt = await a.client.request('session.prompt', { sessionId, text: 'TRIGGER_INTERACTION_CONFIRM' });
    const requested = await a.client.waitFor((message) => message.type === 'interaction' && message.action === 'requested', 3000);
    const stopped = await b.client.request('session.stop', { sessionId });
    assert.equal(stopped.stopped, true);
    assert.equal(stopped.runId, prompt.runId);
    const resolvedA = await a.client.waitFor((message) => message.type === 'interaction' && message.action === 'resolved', 3000);
    const resolvedB = await b.client.waitFor((message) => message.type === 'interaction' && message.action === 'resolved', 3000);
    assert.equal(resolvedA.interaction.id, requested.interaction.id);
    assert.equal(resolvedA.interaction.status, 'cancelled');
    assert.deepEqual(resolvedB.interaction.resolution, { status: 'cancelled' });
    const stoppedRun = await a.client.waitFor((message) => message.type === 'run' && message.status === 'stopped', 3000);
    assert.equal(stoppedRun.runId, prompt.runId);
    const openAfter = await a.client.request('sessions.open', { sessionId });
    assert.deepEqual(openAfter.pendingInteractions, []);
    await a.client.close();
    await b.client.close();
  } finally {
    await t.cleanup();
  }
});
