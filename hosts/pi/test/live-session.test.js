import test from 'node:test';
import assert from 'node:assert/strict';
import { readdir } from 'node:fs/promises';
import path from 'node:path';
import { createTestEnv, startTestPiHost } from '../test-support/pi-harness.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitUntil(predicate, { timeoutMs = 3000, intervalMs = 15, label = 'condition' } = {}) {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    if (await predicate()) return;
    if (Date.now() > deadline) throw new Error(`Timed out waiting for ${label}`);
    await sleep(intervalMs);
  }
}

function eventsFor(messages, predicate) {
  return messages.filter(predicate);
}

test('two clients follow one live session through a single Pi child', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '30', STUB_PI_STEP_MS: '2' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Shared chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const a = await t.connectCollector(cookie);
    const b = await t.connectCollector(cookie);
    await a.client.waitFor((message) => message.type === 'hello');
    await b.client.waitFor((message) => message.type === 'hello');

    const openA = await a.client.request('sessions.open', { sessionId });
    const openB = await b.client.request('sessions.open', { sessionId });
    assert.deepEqual(openA.transcript.items, []);
    assert.deepEqual(openB.transcript.items, []);

    const prompt = await a.client.request('session.prompt', { sessionId, text: 'Hello everyone' });
    const startedA = await a.client.waitFor((message) => message.type === 'run' && message.status === 'started');
    const startedB = await b.client.waitFor((message) => message.type === 'run' && message.status === 'started');
    assert.equal(startedA.runId, prompt.runId);
    assert.equal(startedB.runId, prompt.runId);
    const finishedA = await a.client.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    const finishedB = await b.client.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    assert.equal(finishedA.runId, prompt.runId);
    assert.equal(finishedB.runId, prompt.runId);

    for (const collector of [a, b]) {
      const types = new Set(collector.messages.map((message) => message.type));
      for (const type of ['transcript', 'run', 'delivery', 'thinking', 'assistant', 'tool']) {
        assert.equal(types.has(type), true, `client should receive ${type} events`);
      }
      const deliveries = eventsFor(collector.messages, (message) => message.type === 'delivery' && message.runId === prompt.runId);
      assert.deepEqual(deliveries.map((event) => event.phase), ['sent', 'read']);
      assert.equal(deliveries[0].itemId, prompt.userItemId);
      const thinkingDone = eventsFor(collector.messages, (message) => message.type === 'thinking' && message.done);
      assert.equal(thinkingDone.length, 1);
      assert.equal(thinkingDone[0].item.text, 'Thinking...');
      assert.ok(collector.messages.some((message) => message.type === 'assistant' && message.done && message.item.text === 'Hello '));
      const toolDone = eventsFor(collector.messages, (message) => message.type === 'tool' && message.done);
      assert.equal(toolDone.length, 1);
      assert.equal(toolDone[0].item.tool.status, 'completed');
      assert.equal(toolDone[0].item.tool.output, 'file1\nfile2\n');
      assert.equal(toolDone[0].item.text, 'file1\nfile2\n');
      assert.ok(collector.messages.some((message) => message.type === 'assistant' && message.done && message.item.text === 'Done.'));
    }

    // Text snapshots for one item grow monotonically.
    const assistantEvents = eventsFor(b.messages, (message) => message.type === 'assistant' && message.itemId === 'a_l3');
    let previous = '';
    for (const event of assistantEvents) {
      assert.ok(event.item.text.startsWith(previous));
      previous = event.item.text;
      assert.ok(event.delta.length >= 0);
    }
    assert.equal(previous, 'Hello ');

    assert.equal((await t.sessionSpawns(sessionId)).length, 1);

    // Second prompt from the other client reuses the same live child.
    const prompt2 = await b.client.request('session.prompt', { sessionId, text: 'Second message' });
    await b.client.waitFor((message) => message.type === 'run' && message.runId === prompt2.runId && message.status === 'finished', 5000);
    await a.client.waitFor((message) => message.type === 'run' && message.runId === prompt2.runId && message.status === 'finished', 5000);
    assert.equal((await t.sessionSpawns(sessionId)).length, 1);
    const openAfter = await a.client.request('sessions.open', { sessionId });
    assert.equal(openAfter.session.running, false);
    assert.ok(openAfter.transcript.items.some((item) => item.text === 'Second message'));
    await a.client.close();
    await b.client.close();
  } finally {
    await t.cleanup();
  }
});

test('busy rejection, alert snapshots and idempotent stop', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Busy chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const a = await t.connectCollector(cookie);
    const b = await t.connectCollector(cookie);
    await a.client.waitFor((message) => message.type === 'hello');
    await b.client.waitFor((message) => message.type === 'hello');
    await a.client.request('sessions.open', { sessionId });
    await b.client.request('sessions.open', { sessionId });

    const watcher = await b.client.request('alerts.watch', { enabled: true });
    assert.equal(watcher.watching, true);
    assert.deepEqual(watcher.pending, []);
    assert.deepEqual(watcher.activeRuns, []);

    const held = await a.client.request('session.prompt', { sessionId, text: 'TRIGGER_HOLD wait for stop' });
    await a.client.waitFor((message) => message.type === 'run' && message.status === 'started');
    const snapshot = await b.client.request('alerts.watch', { enabled: true });
    assert.equal(snapshot.activeRuns.length, 1);
    assert.equal(snapshot.activeRuns[0].runId, held.runId);
    assert.equal(snapshot.activeRuns[0].session.id, sessionId);
    assert.equal(snapshot.activeRuns[0].session.running, true);

    await assert.rejects(
      b.client.request('session.prompt', { sessionId, text: 'too soon' }),
      (error) => error.code === 'busy' && error.message === 'The chat is already working.',
    );
    const openDuring = await b.client.request('sessions.open', { sessionId });
    assert.equal(openDuring.activeRun.runId, held.runId);
    assert.equal(openDuring.session.running, true);

    const stopped = await b.client.request('session.stop', { sessionId });
    assert.equal(stopped.stopped, true);
    assert.equal(stopped.runId, held.runId);
    const stoppedA = await a.client.waitFor((message) => message.type === 'run' && message.status === 'stopped', 3000);
    const stoppedB = await b.client.waitFor((message) => message.type === 'run' && message.status === 'stopped', 3000);
    assert.equal(stoppedA.runId, held.runId);
    assert.equal(stoppedB.runId, held.runId);
    assert.equal((await t.commands('abort')).length >= 1, true);

    const again = await a.client.request('session.stop', { sessionId });
    assert.deepEqual(again, { sessionId, stopped: false });
    const openAfter = await a.client.request('sessions.open', { sessionId });
    assert.equal(openAfter.activeRun, null);
    assert.equal(openAfter.session.running, false);
    const heldUser = openAfter.transcript.items.find((item) => item.id === held.userItemId);
    assert.equal(heldUser.delivery, undefined);

    const after = await b.client.request('session.prompt', { sessionId, text: 'After stop' });
    await b.client.waitFor((message) => message.type === 'run' && message.runId === after.runId && message.status === 'finished', 5000);
    await a.client.close();
    await b.client.close();
  } finally {
    await t.cleanup();
  }
});

test('delivery ticks: Sent at provider stream start after loading, Read at first output after prefill', async () => {
  const t = await startTestPiHost({
    stubEnv: { STUB_PI_LOAD_MS: '250', STUB_PI_PREFILL_MS: '400', STUB_PI_STEP_MS: '3' },
  });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Ticks' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const collector = await t.connectCollector(cookie);
    await collector.client.waitFor((message) => message.type === 'hello');
    await collector.client.request('sessions.open', { sessionId });
    const before = collector.messages.length;
    const prompt = await collector.client.request('session.prompt', { sessionId, text: 'Tick test' });

    // While the stub "loads the model" no delivery event and no output may appear:
    // the prompt has reached the host, the run started, but the engine stream has not.
    await sleep(80);
    const early = collector.messages.slice(before);
    assert.equal(early.some((message) => message.type === 'delivery'), false);
    assert.equal(early.some((message) => ['thinking', 'assistant', 'tool'].includes(message.type)), false);
    assert.equal(early.some((message) => message.type === 'run' && message.status === 'started'), true);
    assert.equal(early.some((message) => message.type === 'transcript'), true);

    // Sent arrives when the provider stream starts (after loading). During the
    // long prefill only Sent exists: Read waits for the first output event.
    const sent = await collector.client.waitFor((message) => message.type === 'delivery' && message.phase === 'sent', 3000);
    assert.equal(sent.itemId, prompt.userItemId);
    assert.equal(collector.messages.some((message) => message.type === 'delivery' && message.phase === 'read'), false);
    assert.equal(collector.messages.some((message) => ['thinking', 'assistant', 'tool'].includes(message.type)), false);
    await sleep(90);
    assert.equal(collector.messages.some((message) => message.type === 'delivery' && message.phase === 'read'), false);
    assert.equal(collector.messages.some((message) => ['thinking', 'assistant', 'tool'].includes(message.type)), false);

    const read = await collector.client.waitFor((message) => message.type === 'delivery' && message.phase === 'read', 3000);
    assert.equal(sent.itemId, prompt.userItemId);
    assert.equal(read.itemId, prompt.userItemId);
    assert.equal(sent.runId, prompt.runId);
    assert.equal(read.runId, prompt.runId);
    assert.ok(read.at >= sent.at);

    await collector.client.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    const deliveries = collector.messages.filter((message) => message.type === 'delivery');
    assert.deepEqual(deliveries.map((event) => event.phase), ['sent', 'read']);
    const sentIndex = collector.messages.findIndex((message) => message.type === 'delivery' && message.phase === 'sent');
    const readIndex = collector.messages.findIndex((message) => message.type === 'delivery' && message.phase === 'read');
    const firstOutputIndex = collector.messages.findIndex((message) => ['thinking', 'assistant', 'tool'].includes(message.type));
    assert.ok(sentIndex > 0);
    assert.ok(readIndex > sentIndex);
    assert.ok(firstOutputIndex > readIndex, 'Read precedes the first output event');
    const beforeSent = collector.messages.slice(0, sentIndex);
    assert.equal(beforeSent.some((message) => ['thinking', 'assistant', 'tool'].includes(message.type)), false);

    const opened = await collector.client.request('sessions.open', { sessionId });
    const userItem = opened.transcript.items.find((item) => item.id === prompt.userItemId);
    assert.deepEqual(userItem.delivery, { sentAt: sent.at, readAt: read.at });
    await collector.client.close();
  } finally {
    await t.cleanup();
  }
});

test('provider failure ends the run with an error item, failed tick and alert event', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '10', STUB_PI_STEP_MS: '2' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Failure chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const opened = await t.connectCollector(cookie);
    const alerts = await t.connectCollector(cookie);
    await opened.client.waitFor((message) => message.type === 'hello');
    await alerts.client.waitFor((message) => message.type === 'hello');
    await opened.client.request('sessions.open', { sessionId });
    await alerts.client.request('alerts.watch', { enabled: true });
    const alertStart = alerts.messages.length;

    const prompt = await opened.client.request('session.prompt', { sessionId, text: 'TRIGGER_ERROR now' });
    const failedRun = await opened.client.waitFor((message) => message.type === 'run' && message.status === 'error', 5000);
    assert.equal(failedRun.runId, prompt.runId);
    assert.equal(failedRun.error.code, 'bad-request');
    assert.match(failedRun.error.message, /Simulated provider failure/);
    const deliveries = opened.messages.filter((message) => message.type === 'delivery' && message.runId === prompt.runId);
    assert.deepEqual(deliveries.map((event) => event.phase), ['sent', 'failed']);
    assert.match(deliveries[1].error, /Simulated provider failure/);

    const openAfter = await opened.client.request('sessions.open', { sessionId });
    const errorItems = openAfter.transcript.items.filter((item) => item.kind === 'error');
    assert.equal(errorItems.length, 1);
    assert.equal(errorItems[0].text, 'Simulated provider failure.');
    const userItem = openAfter.transcript.items.find((item) => item.id === prompt.userItemId);
    assert.equal(userItem.delivery.readAt, undefined);
    assert.ok(userItem.delivery.sentAt > 0);
    assert.ok(userItem.delivery.failedAt >= userItem.delivery.sentAt);
    assert.equal(userItem.delivery.error, 'Simulated provider failure.');

    const alertEvents = await alerts.client.waitFor((message) => message.type === 'run' && message.status === 'error', 3000);
    assert.equal(alertEvents.session.id, sessionId);
    assert.equal(alertEvents.session.title, 'Failure chat');
    const alertMessages = alerts.messages.slice(alertStart);
    assert.equal(alertMessages.some((message) => ['delivery', 'assistant', 'thinking', 'tool'].includes(message.type)), false);
    await opened.client.close();
    await alerts.client.close();
  } finally {
    await t.cleanup();
  }
});

test('an unexpected Pi child exit clears the run and publishes a session-scoped alert error', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Crash chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const alerts = await t.connectCollector(cookie);
    await alerts.client.waitFor((message) => message.type === 'hello');
    await alerts.client.request('alerts.watch', { enabled: true });
    const opened = await t.connectCollector(cookie);
    await opened.client.waitFor((message) => message.type === 'hello');
    await opened.client.request('sessions.open', { sessionId });
    const run = await opened.client.request('session.prompt', { sessionId, text: 'Crash after this' });
    await opened.client.waitFor((message) => message.type === 'run' && message.runId === run.runId && message.status === 'finished', 5000);
    const runtime = t.host.sessions.get(sessionId);
    assert.ok(runtime.child);
    process.kill(runtime.child.pid, 'SIGKILL');
    const errorEvent = await opened.client.waitFor((message) => message.type === 'error' && message.scope === 'session', 3000);
    assert.equal(errorEvent.code, 'bad-request');
    assert.equal(errorEvent.sessionId, sessionId);
    assert.match(errorEvent.message, /Pi process exited unexpectedly/);
    const alertError = await alerts.client.waitFor((message) => message.type === 'error' && message.scope === 'session', 3000);
    assert.equal(alertError.sessionId, sessionId);
    assert.equal(alertError.session.title, 'Crash chat');
    const openAfter = await opened.client.request('sessions.open', { sessionId });
    assert.equal(openAfter.activeRun, null);
    assert.equal(openAfter.session.running, false);
    await opened.client.close();
    await alerts.client.close();
  } finally {
    await t.cleanup();
  }
});

test('an old child exit during resume does not detach or leak the new child', async () => {
  const t = await startTestPiHost({
    idleTimeoutMs: 70,
    stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' },
  });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Race chat' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const ws = await t.connectCollector(cookie);
    await ws.client.waitFor((message) => message.type === 'hello');
    await ws.client.request('sessions.open', { sessionId });
    const first = await ws.client.request('session.prompt', { sessionId, text: 'First run' });
    await ws.client.waitFor((message) => message.type === 'run' && message.runId === first.runId && message.status === 'finished', 5000);
    const runtime = t.host.sessions.get(sessionId);
    const oldChild = runtime.child;
    assert.ok(oldChild);
    assert.equal(oldChild.pid > 0, true);

    // Delay the idle close so the next prompt resumes while the old child is
    // still exiting (the window that used to leak a child).
    let releaseClose;
    const closeGate = new Promise((resolve) => { releaseClose = resolve; });
    const originalClose = oldChild.close.bind(oldChild);
    let oldCloseFinished = false;
    oldChild.close = async (options) => {
      await closeGate;
      const result = await originalClose(options);
      oldCloseFinished = true;
      return result;
    };

    await waitUntil(() => runtime.child === null, { timeoutMs: 3000, label: 'old child detached for idle stop' });
    assert.equal(oldChild.exited, false);
    const second = await ws.client.request('session.prompt', { sessionId, text: 'Resume while old exits' });
    await ws.client.waitFor((message) => message.type === 'run' && message.runId === second.runId && message.status === 'finished', 5000);
    const newChild = runtime.child;
    assert.ok(newChild);
    assert.notEqual(newChild, oldChild);
    assert.equal(runtime.hasLiveChild(), true);

    releaseClose();
    await waitUntil(() => oldCloseFinished && oldChild.exited, { timeoutMs: 3000, label: 'old child exit' });
    await sleep(30);
    assert.equal(runtime.child, newChild, 'old child exit must not detach the resumed child');
    assert.equal(newChild.exited, false);
    assert.equal(runtime.hasLiveChild(), true);
    const spawns = await t.sessionSpawns(sessionId);
    assert.equal(spawns.length, 2);

    await ws.client.close();
    await t.host.stop();
    assert.equal(newChild.exited, true);
    assert.equal(oldChild.exited, true);
  } finally {
    await t.cleanup();
  }
});

test('idle children stop, resume with --session, and restored transcripts invent no ticks', async () => {
  const env = await createTestEnv();
  const firstHost = await startTestPiHost({
    hostEnv: env,
    idleTimeoutMs: 80,
    stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' },
  });
  try {
    const created = await firstHost.host.sessionsCreate({ workspaceId: env.workspace, title: 'Idle chat' });
    const sessionId = created.session.id;
    const cookie = (await firstHost.login()).cookie;
    const ws = await firstHost.connectCollector(cookie);
    await ws.client.waitFor((message) => message.type === 'hello');
    await ws.client.request('sessions.open', { sessionId });
    const prompt = await ws.client.request('session.prompt', { sessionId, text: 'Hello idle' });
    await ws.client.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    const runtime = firstHost.host.sessions.get(sessionId);
    assert.equal(runtime.hasLiveChild(), true);

    await waitUntil(() => !runtime.hasLiveChild(), { timeoutMs: 3000, label: 'idle child stop' });
    assert.ok(runtime.filePath);
    const files = await readdir(env.sessionDir);
    assert.equal(files.some((name) => name.endsWith(`${sessionId}.jsonl`)), true);
    const openAfterIdle = await ws.client.request('sessions.open', { sessionId });
    const liveUser = openAfterIdle.transcript.items.find((item) => item.id === prompt.userItemId);
    assert.ok(liveUser.delivery.sentAt > 0);

    const prompt2 = await ws.client.request('session.prompt', { sessionId, text: 'Resume me' });
    await ws.client.waitFor((message) => message.type === 'run' && message.runId === prompt2.runId && message.status === 'finished', 5000);
    const spawns = await firstHost.sessionSpawns(sessionId);
    assert.equal(spawns.length, 2);
    assert.equal(spawns[1].argv.includes('--session'), true);
    assert.equal(spawns[1].argv.includes('--session-id'), false);
    assert.equal(spawns[1].argv[spawns[1].argv.indexOf('--session') + 1], runtime.filePath);
    await ws.client.close();
    await firstHost.host.stop();

    // Fresh host against the same session store: history comes from the file
    // and never invents delivery ticks.
    const secondHost = await startTestPiHost({ hostEnv: env, stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
    try {
      const login2 = await secondHost.login();
      const ws2 = await secondHost.connectCollector(login2.cookie);
      await ws2.client.waitFor((message) => message.type === 'hello');
      const restored = await ws2.client.request('sessions.open', { sessionId });
      assert.equal(restored.session.title, 'Idle chat');
      assert.equal(restored.transcript.items.some((item) => item.kind === 'tool'), true);
      for (const item of restored.transcript.items.filter((entry) => entry.role === 'user')) {
        assert.equal(item.delivery, undefined);
      }
      const restoredUser = restored.transcript.items.find((item) => item.text.includes('Hello idle'));
      assert.ok(restoredUser);
      assert.equal(restoredUser.delivery, undefined);
      await ws2.client.close();
    } finally {
      await secondHost.host.stop();
    }
  } finally {
    await firstHost.host.stop().catch(() => {});
    await env.cleanup();
  }
});

test('work-details turn timing is exact live and survives reopen/reconnect', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Timing' });
    const sessionId = created.session.id;
    const cookie = (await t.login()).cookie;
    const collector = await t.connectCollector(cookie);
    await collector.client.waitFor((message) => message.type === 'hello');
    await collector.client.request('sessions.open', { sessionId });

    const prompt = await collector.client.request('session.prompt', { sessionId, text: 'Time this run' });
    const runStarted = await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === prompt.runId && message.status === 'started',
      3000,
    );
    const transcript = await collector.client.waitFor(
      (message) => message.type === 'transcript' && message.items.some((item) => item.id === prompt.userItemId),
      3000,
    );
    const liveUser = transcript.items.find((item) => item.id === prompt.userItemId);
    assert.deepEqual(liveUser.turn, { startedAt: runStarted.startedAt, status: 'running' });
    assert.equal('endedAt' in liveUser.turn, false);

    const finished = await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === prompt.runId && message.status === 'finished',
      5000,
    );
    assert.ok(finished.endedAt >= runStarted.startedAt);
    const opened = await collector.client.request('sessions.open', { sessionId });
    const userItem = opened.transcript.items.find((item) => item.id === prompt.userItemId);
    assert.deepEqual(userItem.turn, {
      startedAt: runStarted.startedAt,
      endedAt: finished.endedAt,
      status: 'finished',
    });

    // A fresh connection sees identical history timing after reconnect.
    const second = await t.connectCollector(cookie);
    await second.client.waitFor((message) => message.type === 'hello');
    const openedAgain = await second.client.request('sessions.open', { sessionId });
    assert.deepEqual(openedAgain.transcript.items.find((item) => item.id === prompt.userItemId).turn, userItem.turn);
    await second.client.close();

    // A failed run carries real start/end and error status, not a fake duration.
    const failing = await collector.client.request('session.prompt', { sessionId, text: 'TRIGGER_ERROR timing' });
    const failStarted = await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === failing.runId && message.status === 'started',
      3000,
    );
    const failFinished = await collector.client.waitFor(
      (message) => message.type === 'run' && message.runId === failing.runId && message.status === 'error',
      5000,
    );
    const afterFail = await collector.client.request('sessions.open', { sessionId });
    assert.deepEqual(afterFail.transcript.items.find((item) => item.id === failing.userItemId).turn, {
      startedAt: failStarted.startedAt,
      endedAt: failFinished.endedAt,
      status: 'error',
    });
    await collector.client.close();
  } finally {
    await t.cleanup();
  }
});
