import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestPiHost } from '../test-support/pi-harness.js';

const COMMANDS = [
  {
    name: 'plan',
    description: 'Toggle plan mode (read-only exploration)',
    source: 'extension',
    sourceInfo: { path: '/home/me/.pi/agent/extensions/plan.ts', source: 'local', scope: 'user', origin: 'top-level' },
  },
  {
    name: 'deploy',
    description: 'Deploy the app',
    source: 'extension',
    sourceInfo: { path: '/home/me/.pi/agent/extensions/deploy.ts', source: 'local', scope: 'user', origin: 'top-level' },
  },
];

async function createPiHost(t, { stubEnv = {}, idleTimeoutMs } = {}) {
  const host = await startTestPiHost({
    stubEnv: { STUB_PI_COMMANDS: JSON.stringify(COMMANDS), ...stubEnv },
    ...(idleTimeoutMs !== undefined ? { idleTimeoutMs } : {}),
  });
  t.after(() => host.cleanup());
  const created = await host.host.sessionsCreate({ workspaceId: host.env.workspace, title: 'Command chat' });
  const { cookie } = await host.login();
  const ws = await host.connect(cookie);
  t.after(() => ws.close());
  const hello = await ws.waitFor((message) => message.type === 'hello');
  return { host, sessionId: created.session.id, ws, hello, cookie };
}

async function waitForCondition(predicate, timeoutMs = 3000) {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    if (predicate()) return true;
    if (Date.now() >= deadline) return false;
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
}

test('session.command runs Pi /compact with a 120 s command timeout and reports token counts', async (t) => {
  const env = await createPiHost(t);
  await env.host.clearStubLog();

  const result = await env.ws.request('session.command', { sessionId: env.sessionId, line: '  /compact  ' });
  assert.deepEqual(result, {
    sessionId: env.sessionId,
    matched: true,
    command: { name: 'compact', kind: 'success', text: 'Compacted the session context (~1200 → ~300 tokens).' },
  });
  const compactCalls = (await env.host.commands('compact')).filter((record) => record.event === 'command');
  assert.equal(compactCalls.length, 1);
  assert.equal(compactCalls[0].sessionId, env.sessionId);
  assert.equal(compactCalls[0].customInstructions, undefined);
  assert.equal((await env.host.commands('prompt')).length, 0);

  // `/compact <instructions>` passes the trimmed instructions to Pi.
  const instructed = await env.ws.request('session.command', {
    sessionId: env.sessionId,
    line: '/compact focus on the API changes',
  });
  assert.equal(instructed.command.kind, 'success');
  const last = (await env.host.commands('compact')).filter((record) => record.event === 'command').at(-1);
  assert.equal(last.customInstructions, 'focus on the API changes');
});

test('session.command reports Pi compaction without token counts plainly', async (t) => {
  const env = await createPiHost(t, { stubEnv: { STUB_PI_COMPACT_RESULT: JSON.stringify({ summary: 'done' }) } });
  const result = await env.ws.request('session.command', { sessionId: env.sessionId, line: '/compact' });
  assert.deepEqual(result.command, {
    name: 'compact',
    kind: 'success',
    text: 'Compacted the session context.',
  });
});

test('session.command returns matched false for every other line without spawning Pi', async (t) => {
  const env = await createPiHost(t);
  await env.host.clearStubLog();

  for (const line of ['/plan', '/deploy', '/compact-other', 'hello']) {
    const result = await env.ws.request('session.command', { sessionId: env.sessionId, line });
    assert.deepEqual(result, { sessionId: env.sessionId, matched: false }, line);
  }
  assert.equal((await env.host.spawnRecords()).length, 0);
  assert.equal((await env.host.commands('compact')).length, 0);
});

test('session.command rejects attachments on /compact and keeps the upload', async (t) => {
  const env = await createPiHost(t);
  const uploaded = await env.host.upload(env.cookie, {
    sessionId: env.sessionId,
    files: [{ name: 'notes.txt', mime: 'text/plain', data: Buffer.from('notes') }],
  });
  assert.equal(uploaded.status, 200);
  const uploadId = uploaded.body.attachments[0].id;

  const rejected = await env.ws.request('session.command', {
    sessionId: env.sessionId,
    line: '/compact',
    attachments: [{ uploadId }],
  });
  assert.deepEqual(rejected, {
    sessionId: env.sessionId,
    matched: true,
    command: { name: 'compact', kind: 'error', text: 'Attachments cannot accompany /compact.' },
  });
  assert.equal((await env.host.commands('compact')).length, 0);

  // The upload was kept and still resolves on a prompt.
  await env.ws.request('sessions.open', { sessionId: env.sessionId });
  const prompt = await env.ws.request('session.prompt', {
    sessionId: env.sessionId,
    text: 'Use the notes',
    attachments: [{ uploadId }],
  });
  assert.equal(typeof prompt.runId, 'string');
  await env.ws.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
});

test('session.command reports busy while a Pi run is active', async (t) => {
  const env = await createPiHost(t);
  await env.ws.request('sessions.open', { sessionId: env.sessionId });
  await env.ws.request('session.prompt', { sessionId: env.sessionId, text: 'TRIGGER_HOLD wait' });
  await env.ws.waitFor((message) => message.type === 'run' && message.status === 'started');

  await assert.rejects(
    env.ws.request('session.command', { sessionId: env.sessionId, line: '/compact' }),
    (error) => error.code === 'busy' && error.message === 'The chat is already working.',
  );
  assert.equal((await env.host.commands('compact')).length, 0);

  await env.ws.request('session.stop', { sessionId: env.sessionId });
  await env.ws.waitFor((message) => message.type === 'run' && message.status === 'stopped', 3000);
});

test('session.command returns Pi RPC rejection messages as matched command errors', async (t) => {
  const env = await createPiHost(t, { stubEnv: { STUB_PI_COMPACT_ERROR: 'Nothing to compact (session too small)' } });
  const result = await env.ws.request('session.command', { sessionId: env.sessionId, line: '/compact' });
  assert.deepEqual(result, {
    sessionId: env.sessionId,
    matched: true,
    command: { name: 'compact', kind: 'error', text: 'Nothing to compact (session too small)' },
  });

  const already = await createPiHost(t, { stubEnv: { STUB_PI_COMPACT_ERROR: 'Already compacted' } });
  const again = await already.ws.request('session.command', { sessionId: already.sessionId, line: '/compact' });
  assert.deepEqual(again.command, { name: 'compact', kind: 'error', text: 'Already compacted' });

  // An unrelated Pi failure is a protocol error, not a command result.
  const broken = await createPiHost(t, { stubEnv: { STUB_PI_COMPACT_ERROR: 'internal failure' } });
  await assert.rejects(
    broken.ws.request('session.command', { sessionId: broken.sessionId, line: '/compact' }),
    (error) => error.code === 'bad-request' && error.message === 'Pi rejected the compaction: internal failure',
  );
});

test('session.command releases a child spawned for /compact through the idle policy', async (t) => {
  const env = await createPiHost(t, { idleTimeoutMs: 300 });
  const runtime = env.host.host.sessions.get(env.sessionId);
  assert.equal(runtime.hasLiveChild(), false, 'a cold session starts without a Pi child');

  const result = await env.ws.request('session.command', { sessionId: env.sessionId, line: '/compact' });
  assert.equal(result.command.kind, 'success');
  assert.equal(runtime.hasLiveChild(), true, '/compact spawned the session child');
  assert.equal(
    await waitForCondition(() => !runtime.hasLiveChild()),
    true,
    'the idle policy stops the child after /compact',
  );
});

test('session.command releases a child spawned on the matched-error path', async (t) => {
  const env = await createPiHost(t, {
    idleTimeoutMs: 300,
    stubEnv: { STUB_PI_COMPACT_ERROR: 'Nothing to compact (session too small)' },
  });
  const runtime = env.host.host.sessions.get(env.sessionId);
  assert.equal(runtime.hasLiveChild(), false, 'a cold session starts without a Pi child');

  const result = await env.ws.request('session.command', { sessionId: env.sessionId, line: '/compact' });
  assert.equal(result.command.kind, 'error');
  assert.equal(runtime.hasLiveChild(), true, 'the error result still came from a spawned child');
  assert.equal(
    await waitForCondition(() => !runtime.hasLiveChild()),
    true,
    'the idle policy stops the child after a matched command error',
  );
});

test('session.command validates the session and line', async (t) => {
  const env = await createPiHost(t);
  await assert.rejects(
    env.ws.request('session.command', { sessionId: 'missing-session', line: '/compact' }),
    (error) => error.code === 'not-found',
  );
  await assert.rejects(
    env.ws.request('session.command', { sessionId: env.sessionId, line: '' }),
    (error) => error.code === 'bad-request',
  );
  await assert.rejects(
    env.ws.request('session.command', { sessionId: env.sessionId, line: 5 }),
    (error) => error.code === 'bad-request',
  );
});
