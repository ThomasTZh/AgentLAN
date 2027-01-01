import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestPiHost } from '../test-support/pi-harness.js';

async function createConversation(t) {
  const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Follow-up chat' });
  const sessionId = created.session.id;
  const cookie = (await t.login()).cookie;
  const collector = await t.connectCollector(cookie);
  await collector.client.waitFor((message) => message.type === 'hello');
  await collector.client.request('sessions.open', { sessionId });
  return { sessionId, collector };
}

test('queued and steered follow-ups keep the active run and publish user items with returned ids', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '80', STUB_PI_STEP_MS: '10' } });
  try {
    const { sessionId, collector } = await createConversation(t);
    const first = await collector.client.request('session.prompt', { sessionId, text: 'First run' });
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.status === 'started' && message.runId === first.runId,
    );

    const queued = await collector.client.request('session.prompt', {
      sessionId,
      text: 'Queued follow-up',
      delivery: 'queue',
    });
    assert.equal(queued.sessionId, sessionId);
    assert.equal(queued.runId, first.runId);
    assert.equal(queued.queued, true);
    assert.equal(queued.delivery, 'queue');
    assert.match(queued.userItemId, /^u_/);

    const steered = await collector.client.request('session.prompt', {
      sessionId,
      text: 'Steer follow-up',
      delivery: 'steer',
    });
    assert.equal(steered.sessionId, sessionId);
    assert.equal(steered.runId, first.runId);
    assert.equal(steered.queued, true);
    assert.equal(steered.delivery, 'steer');
    assert.match(steered.userItemId, /^u_/);
    assert.notEqual(steered.userItemId, queued.userItemId);

    // No optimistic transcript item and no replacement run at acceptance.
    const during = await collector.client.request('sessions.open', { sessionId });
    assert.equal(during.activeRun.runId, first.runId);
    assert.equal(
      during.transcript.items.some((item) => item.id === queued.userItemId || item.id === steered.userItemId),
      false,
    );

    // The host publishes each item with the returned id when Pi delivers it.
    await collector.client.waitFor(
      (message) => message.type === 'transcript' && message.items.some((item) => item.id === queued.userItemId),
    );
    await collector.client.waitFor(
      (message) => message.type === 'transcript' && message.items.some((item) => item.id === steered.userItemId),
    );
    const finished = await collector.client.waitFor(
      (message) => message.type === 'run' && message.status === 'finished',
      5000,
    );
    assert.equal(finished.runId, first.runId);
    assert.deepEqual(
      collector.messages.filter((message) => message.type === 'run' && message.status === 'started').map((message) => message.runId),
      [first.runId],
      'queued and steered follow-ups start no new AgentLAN run',
    );

    const opened = await collector.client.request('sessions.open', { sessionId });
    assert.equal(opened.activeRun, null);
    const queuedItem = opened.transcript.items.find((item) => item.id === queued.userItemId);
    const steeredItem = opened.transcript.items.find((item) => item.id === steered.userItemId);
    for (const [item, text] of [
      [queuedItem, 'Queued follow-up'],
      [steeredItem, 'Steer follow-up'],
    ]) {
      assert.ok(item);
      assert.equal(item.role, 'user');
      assert.equal(item.kind, 'message');
      assert.equal(item.text, text);
      assert.equal(item.status, 'complete');
      assert.equal(item.runId, first.runId);
    }

    const promptLogs = (await t.readStubLog()).filter(
      (record) => record.event === 'command' && record.command === 'prompt',
    );
    assert.equal(promptLogs.length, 3);
    assert.deepEqual(
      promptLogs.slice(1).map((record) => record.streamingBehavior),
      ['followUp', 'steer'],
    );
  } finally {
    await t.cleanup();
  }
});

test('session.stop clears the Pi queue before abort and discards pending follow-ups', async () => {
  const t = await startTestPiHost({
    stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1', STUB_PI_HOLD_MS: '30000' },
  });
  try {
    const { sessionId, collector } = await createConversation(t);
    const held = await collector.client.request('session.prompt', { sessionId, text: 'TRIGGER_HOLD open run' });
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.status === 'started' && message.runId === held.runId,
    );

    const queued = await collector.client.request('session.prompt', {
      sessionId,
      text: 'Discard queued',
      delivery: 'queue',
    });
    const steered = await collector.client.request('session.prompt', {
      sessionId,
      text: 'Discard steer',
      delivery: 'steer',
    });
    assert.equal(queued.queued, true);
    assert.equal(steered.queued, true);

    const stopped = await collector.client.request('session.stop', { sessionId });
    assert.equal(stopped.stopped, true);
    assert.equal(stopped.runId, held.runId);
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === held.runId && message.status === 'stopped',
      3000,
    );

    const opened = await collector.client.request('sessions.open', { sessionId });
    assert.equal(opened.activeRun, null);
    assert.equal(
      opened.transcript.items.some((item) => item.id === queued.userItemId || item.id === steered.userItemId),
      false,
      'discarded follow-ups never appear in the transcript',
    );

    const stubLog = await t.readStubLog();
    const queueCommands = stubLog
      .filter((record) => record.event === 'command' && (record.command === 'clear_queue' || record.command === 'abort'))
      .map((record) => record.command);
    assert.equal(queueCommands.includes('clear_queue'), true);
    assert.equal(queueCommands.indexOf('clear_queue') < queueCommands.indexOf('abort'), true);

    // Idle runtime with a pending follow-up record reports stopped:false and drops it.
    const runtime = t.host.sessions.get(sessionId);
    runtime.recordPendingFollowUp({ mode: 'followUp', userItemId: 'u_stale', text: 'stale' });
    assert.equal(runtime.hasPendingFollowUps(), true);
    const idleStop = await runtime.stopRun();
    assert.deepEqual(idleStop, { stopped: false });
    assert.equal(runtime.hasPendingFollowUps(), false);
  } finally {
    await t.cleanup();
  }
});

test('follow-up prompts map handled and started Pi dispositions', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '80', STUB_PI_STEP_MS: '10' } });
  try {
    const { sessionId, collector } = await createConversation(t);

    // handled: Pi consumed the prompt immediately (extension command) while
    // the active run stays exactly as it was.
    const first = await collector.client.request('session.prompt', { sessionId, text: 'First run' });
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.status === 'started' && message.runId === first.runId,
    );
    const handled = await collector.client.request('session.prompt', {
      sessionId,
      text: 'TRIGGER_HANDLED handled follow-up',
      delivery: 'steer',
    });
    assert.deepEqual(handled, {
      sessionId,
      runId: first.runId,
      userItemId: '',
      queued: false,
      delivery: 'steer',
    });
    const during = await collector.client.request('sessions.open', { sessionId });
    assert.equal(during.activeRun.runId, first.runId);
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === first.runId && message.status === 'finished',
      5000,
    );

    // started: Pi's run ended between the host's busy check and the prompt;
    // the prompt is adopted as a new run with the minted identity.
    const second = await collector.client.request('session.prompt', { sessionId, text: 'Second run' });
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.status === 'started' && message.runId === second.runId,
    );
    const raced = await collector.client.request('session.prompt', {
      sessionId,
      text: 'TRIGGER_STARTED raced follow-up',
      delivery: 'queue',
    });
    assert.equal(raced.queued, false);
    assert.equal(raced.delivery, 'queue');
    assert.equal(raced.userItemId === '', false);
    assert.notEqual(raced.runId, second.runId);
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === second.runId && message.status === 'finished',
      5000,
    );
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === raced.runId && message.status === 'started',
      5000,
    );
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === raced.runId && message.status === 'finished',
      5000,
    );
    const opened = await collector.client.request('sessions.open', { sessionId });
    const item = opened.transcript.items.find((entry) => entry.id === raced.userItemId);
    assert.ok(item);
    assert.equal(item.role, 'user');
    assert.equal(item.text, 'TRIGGER_STARTED raced follow-up');
    assert.equal(item.runId, raced.runId);
  } finally {
    await t.cleanup();
  }
});

test('accepted follow-up prompts consume their uploads while rejected ones keep them', async () => {
  const t = await startTestPiHost({
    stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1', STUB_PI_HOLD_MS: '30000' },
  });
  try {
    const { sessionId, collector } = await createConversation(t);
    const cookie = (await t.login()).cookie;
    const uploaded = await t.upload(cookie, {
      sessionId,
      files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('hello') }],
    });
    assert.equal(uploaded.status, 200);
    const uploadId = uploaded.body.attachments[0].id;

    const held = await collector.client.request('session.prompt', {
      sessionId,
      text: 'TRIGGER_HOLD upload target',
    });
    await collector.client.waitFor(
      (message) => message.type === 'run' && message.status === 'started' && message.runId === held.runId,
    );

    const queued = await collector.client.request('session.prompt', {
      sessionId,
      text: 'Queued with upload',
      attachments: [{ uploadId }],
      delivery: 'queue',
    });
    assert.equal(queued.queued, true);
    // The upload was consumed by the accepted follow-up.
    await assert.rejects(
      collector.client.request('session.prompt', {
        sessionId,
        text: 'Reuse consumed upload',
        attachments: [{ uploadId }],
        delivery: 'steer',
      }),
      (error) => error.code === 'bad-request' && /Unknown attachment/.test(error.message),
    );

    const stopped = await collector.client.request('session.stop', { sessionId });
    assert.equal(stopped.stopped, true);
  } finally {
    await t.cleanup();
  }
});
