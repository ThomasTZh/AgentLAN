import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestPiHost } from '../test-support/pi-harness.js';

test('reopening an active chat during a streaming Pi step keeps in-flight thinking in the snapshot', async (t) => {
  const host = await startTestPiHost({
    stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '30' },
  });
  t.after(() => host.cleanup());
  const created = await host.host.sessionsCreate({ workspaceId: host.env.workspace, title: 'Active chat' });
  const sessionId = created.session.id;
  const cookie = (await host.login()).cookie;
  const client = await host.connect(cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');
  await client.request('sessions.open', { sessionId });

  const prompted = await client.request('session.prompt', { sessionId, text: 'Do the work' });
  const thinking = await client.waitFor(
    (message) => message.type === 'thinking' && message.item.text === 'Thinking...',
    5000,
  );
  assert.equal(thinking.done, false);
  const itemId = thinking.item.id;

  // The user leaves the chat list and reopens while Pi still streams the step.
  const reopened = await client.request('sessions.open', { sessionId });
  assert.equal(reopened.activeRun?.runId, prompted.runId);
  const snapshot = reopened.transcript.items.find((item) => item.id === itemId);
  assert.ok(snapshot, 'open snapshot must contain the in-flight thinking row');
  assert.equal(snapshot.kind, 'thinking');
  assert.equal(snapshot.text, 'Thinking...');
  assert.equal(snapshot.status, 'streaming');
  assert.equal(snapshot.runId, prompted.runId);

  // Live events after the reopen still target the same row and settle it.
  const settled = await client.waitFor(
    (message) => message.type === 'thinking' && message.item.id === itemId && message.done === true,
    5000,
  );
  assert.equal(settled.item.text, 'Thinking...');
  await client.waitFor(
    (message) => message.type === 'run' && message.runId === prompted.runId && message.status === 'finished',
    5000,
  );
  const after = await client.request('sessions.open', { sessionId });
  const finalItem = after.transcript.items.find((item) => item.id === itemId);
  assert.equal(finalItem.status, 'complete');
  assert.equal(after.activeRun, null);
});
