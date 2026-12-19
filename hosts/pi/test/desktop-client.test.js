import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestPiHost } from '../test-support/pi-harness.js';
import { createNodeTransport } from '../test-support/desktop-client-harness.js';
import { DesktopClient } from '../web/client.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitUntil(predicate, { timeoutMs = 4000, intervalMs = 10, label = 'condition' } = {}) {
  const deadline = Date.now() + timeoutMs;
  for (;;) {
    if (await predicate()) return;
    if (Date.now() > deadline) throw new Error(`Timed out waiting for ${label}`);
    await sleep(intervalMs);
  }
}

async function connectClient(t) {
  const client = new DesktopClient(createNodeTransport({ baseUrl: t.baseUrl, wsUrl: t.wsUrl, pin: t.pin }));
  await client.connect();
  await client.refreshSessions();
  return client;
}

test('desktop clients browse workspaces, create a chat, and follow live streaming together', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '25', STUB_PI_STEP_MS: '4' } });
  try {
    const a = await connectClient(t);
    const b = await connectClient(t);
    try {
      assert.equal(a.state.connection, 'connected');
      assert.equal(a.state.capabilities.deliveryTicks, true);
      assert.deepEqual(a.state.models.map((model) => model.id), ['stub/stub-model', 'stub/stub-fast']);
      assert.deepEqual(a.state.thinking.map((level) => level.id), ['off', 'low', 'medium', 'high']);

      // Workspace picker: browse the allowed root and select the workspace.
      const initialBrowse = await a.workspaceBrowse(undefined);
      assert.equal(initialBrowse.path, t.env.root);
      assert.ok(initialBrowse.entries.some((entry) => entry.name === 'workspace' && entry.isDirectory));
      const nested = await a.workspaceBrowse(t.env.workspace);
      assert.equal(nested.path, t.env.workspace);
      assert.equal(nested.parent, t.env.root);

      const created = await a.createSession({ workspaceId: t.env.workspace, title: 'Desktop chat' });
      assert.ok(created.id);
      assert.equal(created.title, 'Desktop chat');
      assert.equal(created.workspaceId, t.env.workspace);
      assert.equal(a.state.sessions.some((session) => session.id === created.id), true);
      // b has not refreshed its list yet; opening by id works and sessions.open
      // returns the summary, while workspace.list sees the new session folder.
      const known = await b.workspaceList();
      assert.equal(known.some((workspace) => workspace.id === t.env.workspace), true);

      await a.openSession(created.id);
      await b.openSession(created.id);
      assert.equal(a.state.currentSessionId, created.id);
      assert.equal(b.state.currentSessionId, created.id);
      assert.equal(b.state.session.title, 'Desktop chat');
      assert.deepEqual(a.state.transcript, []);

      const seenStreaming = [];
      b.onChange((state) => {
        if (state.transcript.some((item) => item.status === 'streaming')) seenStreaming.push(true);
      });

      const prompt = await a.prompt('Hello desktop');
      assert.equal(typeof prompt.runId, 'string');
      await waitUntil(() => a.state.activeRun?.runId === prompt.runId, { label: 'A active run' });
      await waitUntil(() => b.state.activeRun?.runId === prompt.runId, { label: 'B active run' });
      await waitUntil(() => a.state.transcript.some((item) => item.id === prompt.userItemId), { label: 'A user item' });
      await waitUntil(() => b.state.transcript.some((item) => item.id === prompt.userItemId), { label: 'B user item' });
      await waitUntil(() => a.state.activeRun === null && b.state.activeRun === null, { label: 'run finished' });

      for (const client of [a, b]) {
        const kinds = client.state.transcript.map((item) => item.kind);
        assert.deepEqual(kinds, ['message', 'thinking', 'message', 'tool', 'message']);
        const userItem = client.state.transcript[0];
        assert.equal(userItem.text, 'Hello desktop');
        assert.ok(userItem.delivery.sentAt > 0);
        assert.ok(userItem.delivery.readAt >= userItem.delivery.sentAt);
        assert.equal(client.state.transcript[1].text, 'Thinking...');
        assert.equal(client.state.transcript[2].text, 'Hello ');
        assert.equal(client.state.transcript[3].tool.name, 'bash');
        assert.equal(client.state.transcript[3].tool.status, 'completed');
        assert.equal(client.state.transcript[3].text, 'file1\nfile2\n');
        assert.equal(client.state.transcript[4].text, 'Done.');
        assert.equal(client.state.session.running, false);
      }
      assert.equal(seenStreaming.length > 0, true, 'client observes streaming item status');

      const search = await b.searchSessions('Desktop');
      assert.equal(search.some((result) => result.session.id === created.id && result.match === 'title'), true);
      const contentSearch = await b.searchSessions('Hello desktop');
      assert.equal(contentSearch.some((result) => result.session.id === created.id), true);
      await b.searchSessions('');
      assert.equal(b.state.searchResults, null);
    } finally {
      a.disconnect();
      b.disconnect();
    }
  } finally {
    await t.cleanup();
  }
});

test('two desktop clients share approval state and answers clear every device', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '2' } });
  try {
    const a = await connectClient(t);
    const b = await connectClient(t);
    try {
      const created = await a.createSession({ workspaceId: t.env.workspace, title: 'Approval chat' });
      await a.openSession(created.id);
      await b.openSession(created.id);

      const prompt = await a.prompt('TRIGGER_INTERACTION_CONFIRM please');
      await waitUntil(() => a.state.pendingInteractions.length === 1 && b.state.pendingInteractions.length === 1, { label: 'confirm pending on both clients' });
      assert.equal(a.state.pendingInteractions[0].kind, 'confirm');
      assert.equal(a.state.pendingInteractions[0].title, 'Allow tool?');
      assert.deepEqual(a.state.pendingInteractions[0].options.map((option) => option.id), ['yes', 'no']);
      assert.equal(a.state.pendingInteractions[0].id, b.state.pendingInteractions[0].id);
      assert.equal(a.state.activeRun.runId, prompt.runId);
      assert.equal(b.state.activeRun.runId, prompt.runId);

      const interactionId = a.state.pendingInteractions[0].id;
      const answer = await b.answerInteraction(interactionId, { optionId: 'yes' });
      assert.equal(answer.status, 'answered');
      assert.deepEqual(answer.answer, { optionId: 'yes' });
      await waitUntil(() => a.state.pendingInteractions.length === 0 && b.state.pendingInteractions.length === 0, { label: 'resolved on both clients' });
      assert.equal(a.state.lastResolvedInteraction.status, 'answered');
      assert.equal(b.state.lastResolvedInteraction.status, 'answered');
      assert.equal(a.state.lastResolvedInteraction.resolution.status, 'answered');
      assert.equal(a.state.session.pendingInteractions, 0);
      await waitUntil(() => a.state.activeRun === null && b.state.activeRun === null, { label: 'confirm run finished' });
      for (const client of [a, b]) {
        assert.ok(client.state.transcript.some((item) => item.text.includes('Echo: decision:allowed')));
      }
      await assert.rejects(
        a.answerInteraction(interactionId, { optionId: 'yes' }),
        (error) => error.code === 'interaction-closed',
      );

      // A free-text dialog uses the same approval sheet state on both clients.
      const second = await a.prompt('TRIGGER_INTERACTION_INPUT');
      await waitUntil(() => a.state.pendingInteractions.length === 1 && b.state.pendingInteractions.length === 1, { label: 'input pending on both clients' });
      const inputInteraction = b.state.pendingInteractions[0];
      assert.equal(inputInteraction.kind, 'text');
      assert.equal(inputInteraction.allowEmpty, true);
      await b.answerInteraction(inputInteraction.id, { text: 'Ada' });
      await waitUntil(() => a.state.pendingInteractions.length === 0 && b.state.pendingInteractions.length === 0, { label: 'input resolved' });
      await waitUntil(() => a.state.activeRun === null && b.state.activeRun === null, { label: 'input run finished' });
      for (const client of [a, b]) {
        assert.ok(client.state.transcript.some((item) => item.text.includes('Echo: input:Ada')));
      }
      assert.equal(a.state.transcript.some((item) => item.runId === second.runId && item.text.includes('Echo: input:Ada')), true);
    } finally {
      a.disconnect();
      b.disconnect();
    }
  } finally {
    await t.cleanup();
  }
});

test('desktop clients change model/thinking, reject busy prompts and stop runs', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '2' } });
  try {
    const a = await connectClient(t);
    const b = await connectClient(t);
    try {
      const created = await a.createSession({ workspaceId: t.env.workspace, title: 'Controls chat' });
      await a.openSession(created.id);
      await b.openSession(created.id);

      const model = await a.setModel('stub/stub-fast');
      assert.equal(model.model, 'stub/stub-fast');
      assert.equal(model.thinking, undefined);
      assert.equal(a.state.session.model, 'stub/stub-fast');
      assert.equal(a.state.session.thinking, undefined);
      await assert.rejects(a.setThinking('high'), (error) => error.code === 'bad-request');

      // Back to the reasoning model: default thinking is restored, then changed.
      const back = await a.setModel('stub/stub-model');
      assert.equal(back.model, 'stub/stub-model');
      assert.equal(back.thinking, 'low');
      assert.equal(a.state.session.thinking, 'low');
      const thinking = await a.setThinking('high');
      assert.equal(thinking.thinking, 'high');
      assert.equal(a.state.session.thinking, 'high');
      await a.setThinking('low');

      const hold = await a.prompt('TRIGGER_HOLD');
      await waitUntil(() => a.state.activeRun?.runId === hold.runId && b.state.activeRun?.runId === hold.runId, { label: 'held run active on both' });
      await assert.rejects(
        b.prompt('too soon'),
        (error) => error.code === 'busy' && error.message === 'The chat is already working.',
      );
      assert.equal(b.state.activeRun.runId, hold.runId);
      const stopped = await b.stop();
      assert.equal(stopped.stopped, true);
      assert.equal(stopped.runId, hold.runId);
      await waitUntil(() => a.state.activeRun === null && b.state.activeRun === null, { label: 'stopped run cleared' });
      assert.equal(a.state.session.running, false);
      assert.equal(b.state.session.running, false);

      const after = await b.prompt('After stop');
      await waitUntil(() => a.state.activeRun === null && b.state.activeRun === null && a.state.transcript.some((item) => item.runId === after.runId && item.kind === 'message' && item.role === 'assistant'), { label: 'after-stop run finished' });
      assert.ok(a.state.transcript.some((item) => item.text === 'Done.' && item.runId === after.runId));
    } finally {
      a.disconnect();
      b.disconnect();
    }
  } finally {
    await t.cleanup();
  }
});

test('desktop client surfaces login failures and disconnects cleanly', async () => {
  const t = await startTestPiHost();
  try {
    const bad = new DesktopClient(createNodeTransport({ baseUrl: t.baseUrl, wsUrl: t.wsUrl, pin: '000000' }));
    await assert.rejects(bad.connect(), /Incorrect PIN/);
    assert.equal(bad.state.connection, 'error');
    assert.match(bad.state.errorBanner.message, /Incorrect PIN/);

    const good = await connectClient(t);
    await good.openSession('11111111-1111-4111-8111-111111111111').catch(() => {});
    good.disconnect();
    assert.equal(good.state.connection, 'disconnected');
    await assert.rejects(good.refreshSessions(), (error) => error.code === 'not-connected');
    await good.connect();
    assert.equal(good.state.connection, 'connected');
    const sessions = await good.refreshSessions();
    assert.equal(Array.isArray(sessions), true);
    good.disconnect();
  } finally {
    await t.cleanup();
  }
});
