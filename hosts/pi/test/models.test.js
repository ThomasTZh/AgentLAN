import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { startTestPiHost } from '../test-support/pi-harness.js';

const FIXTURE_ONE = '11111111-1111-4111-8111-111111111111';

test('explicit catalog options and empty catalogs drive capabilities', async () => {
  const empty = await startTestPiHost({
    piOptions: { catalogProbe: false, models: [], thinking: [] },
  });
  try {
    const info = await empty.http('/agentlan/v1/info');
    assert.equal(info.body.capabilities.modelPicker, false);
    assert.equal(info.body.capabilities.thinkingPicker, false);
    const { cookie } = await empty.login();
    const ws = await empty.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    assert.deepEqual(hello.models, []);
    assert.deepEqual(hello.thinking, []);
    const created = await ws.request('sessions.create', { workspaceId: empty.env.workspace });
    await assert.rejects(
      ws.request('session.setModel', { sessionId: created.session.id, model: 'stub/stub-model' }),
      (error) => error.code === 'not-supported' && /not supported yet: model selection/i.test(error.message),
    );
    await assert.rejects(
      ws.request('session.setThinking', { sessionId: created.session.id, thinking: 'high' }),
      (error) => error.code === 'not-supported' && /not supported yet: thinking selection/i.test(error.message),
    );
    await ws.close();
  } finally {
    await empty.cleanup();
  }

  const custom = await startTestPiHost({
    piOptions: {
      catalogProbe: false,
      models: [
        { id: 'prov/model-a', label: 'Model A', provider: 'prov', supportsVision: true, supportsThinking: true },
        { id: 'prov/model-b', label: 'Model B', provider: 'prov' },
      ],
      thinking: ['low', 'high'],
      defaultModel: 'prov/model-a',
      defaultThinking: 'high',
    },
  });
  try {
    const { cookie } = await custom.login();
    const ws = await custom.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    assert.deepEqual(hello.models, [
      {
        id: 'prov/model-a',
        label: 'Model A',
        provider: 'prov',
        supportsVision: true,
        supportsThinking: true,
        thinking: [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }],
        defaultThinking: 'high',
      },
      {
        id: 'prov/model-b',
        label: 'Model B',
        provider: 'prov',
        supportsThinking: false,
        thinking: [],
      },
    ]);
    assert.deepEqual(hello.thinking, [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }]);
    assert.equal(hello.defaultModel, 'prov/model-a');
    assert.equal(hello.defaultThinking, 'high');
    const created = await ws.request('sessions.create', { workspaceId: custom.env.workspace });
    assert.equal(created.session.model, 'prov/model-a');
    assert.equal(created.session.thinking, 'high');
    const noLevels = await ws.request('sessions.create', {
      workspaceId: custom.env.workspace,
      model: 'prov/model-b',
    });
    assert.equal(noLevels.session.model, 'prov/model-b');
    assert.equal(noLevels.session.thinking, undefined);
    await assert.rejects(
      ws.request('sessions.create', { workspaceId: custom.env.workspace, model: 'prov/model-b', thinking: 'high' }),
      (error) => error.code === 'bad-request',
    );
    await ws.close();
  } finally {
    await custom.cleanup();
  }
});

test('live sessions apply set_model and set_thinking_level through the Pi child', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const created = await t.host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Picker chat' });
    const sessionId = created.session.id;
    const { cookie } = await t.login();
    const ws = await t.connectCollector(cookie);
    await ws.client.waitFor((message) => message.type === 'hello');
    await ws.client.request('sessions.open', { sessionId });
    const first = await ws.client.request('session.prompt', { sessionId, text: 'Start the child' });
    await ws.client.waitFor((message) => message.type === 'run' && message.runId === first.runId && message.status === 'finished', 5000);

    await t.clearStubLog();
    // stub-fast has no reasoning support: its per-model thinking list is [].
    const model = await ws.client.request('session.setModel', { sessionId, model: 'stub/stub-fast' });
    assert.equal(model.session.model, 'stub/stub-fast');
    assert.equal(model.session.thinking, undefined);
    const fastCommands = (await t.readStubLog()).filter((record) => record.event === 'command');
    assert.ok(fastCommands.some((record) => record.command === 'set_model' && record.provider === 'stub' && record.modelId === 'stub-fast'));
    assert.equal(fastCommands.some((record) => record.command === 'set_thinking_level'), false);
    await assert.rejects(
      ws.client.request('session.setThinking', { sessionId, thinking: 'high' }),
      (error) => error.code === 'bad-request' && /for this model/.test(error.message),
    );

    // A stale stored level for a no-level model is never exposed in summaries.
    const fastRuntime = t.host.sessions.get(sessionId);
    fastRuntime.thinking = 'high';
    const stale = await ws.client.request('sessions.open', { sessionId });
    assert.equal(stale.session.model, 'stub/stub-fast');
    assert.equal(stale.session.thinking, undefined);
    fastRuntime.thinking = undefined;

    // Switching back to the reasoning model uses its default/first level.
    const back = await ws.client.request('session.setModel', { sessionId, model: 'stub/stub-model' });
    assert.equal(back.session.model, 'stub/stub-model');
    assert.equal(back.session.thinking, 'low');
    const thinking = await ws.client.request('session.setThinking', { sessionId, thinking: 'high' });
    assert.equal(thinking.session.thinking, 'high');
    const commands = (await t.readStubLog()).filter((record) => record.event === 'command');
    assert.ok(commands.some((record) => record.command === 'set_model' && record.provider === 'stub' && record.modelId === 'stub-model'));
    assert.ok(commands.some((record) => record.command === 'set_thinking_level' && record.level === 'low'));
    assert.ok(commands.some((record) => record.command === 'set_thinking_level' && record.level === 'high'));

    const open = await ws.client.request('sessions.open', { sessionId });
    assert.equal(open.session.model, 'stub/stub-model');
    assert.equal(open.session.thinking, 'high');
    const runtime = t.host.sessions.get(sessionId);
    assert.equal(runtime.model, 'stub/stub-model');
    assert.equal(runtime.thinking, 'high');

    await assert.rejects(
      ws.client.request('session.setModel', { sessionId, model: 'stub/missing' }),
      (error) => error.code === 'bad-request',
    );
    await assert.rejects(
      ws.client.request('session.setThinking', { sessionId, thinking: 'extreme' }),
      (error) => error.code === 'bad-request',
    );
    const unchanged = await ws.client.request('sessions.open', { sessionId });
    assert.equal(unchanged.session.model, 'stub/stub-model');
    assert.equal(unchanged.session.thinking, 'high');
    await ws.client.close();
  } finally {
    await t.cleanup();
  }
});

test('non-live model/thinking selection persists to the session file and applies on resume', async () => {
  const t = await startTestPiHost({ fixtures: true, stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');

    const filePath = path.join(
      t.env.sessionDir,
      '--fixture-project--',
      '2026-01-01T10-00-00-000Z_11111111-1111-4111-8111-111111111111.jsonl',
    );
    const readLines = async () => (await readFile(filePath, 'utf8')).trim().split('\n').map((line) => JSON.parse(line));

    // The fixture starts at stub-model/low; high is valid for that model.
    const thinking = await ws.request('session.setThinking', { sessionId: FIXTURE_ONE, thinking: 'high' });
    assert.equal(thinking.session.thinking, 'high');

    // Moving to the no-level model clears thinking without appending one.
    const model = await ws.request('session.setModel', { sessionId: FIXTURE_ONE, model: 'stub/stub-fast' });
    assert.equal(model.session.model, 'stub/stub-fast');
    assert.equal(model.session.thinking, undefined);
    let lines = await readLines();
    assert.ok(lines.some((entry) => entry.type === 'model_change' && entry.modelId === 'stub-fast' && entry.provider === 'stub'));
    assert.equal(lines.filter((entry) => entry.type === 'thinking_level_change').length, 2);
    const noLevels = await ws.request('sessions.open', { sessionId: FIXTURE_ONE });
    assert.equal(noLevels.session.model, 'stub/stub-fast');
    assert.equal(noLevels.session.thinking, undefined);

    // Back to stub-model: the current level is absent, so its default low is persisted.
    const back = await ws.request('session.setModel', { sessionId: FIXTURE_ONE, model: 'stub/stub-model' });
    assert.equal(back.session.model, 'stub/stub-model');
    assert.equal(back.session.thinking, 'low');
    lines = await readLines();
    assert.ok(lines.some((entry) => entry.type === 'model_change' && entry.modelId === 'stub-model' && entry.provider === 'stub'));
    assert.ok(lines.some((entry) => entry.type === 'thinking_level_change' && entry.thinkingLevel === 'low'));
    const high = await ws.request('session.setThinking', { sessionId: FIXTURE_ONE, thinking: 'high' });
    assert.equal(high.session.thinking, 'high');
    const opened = await ws.request('sessions.open', { sessionId: FIXTURE_ONE });
    assert.equal(opened.session.model, 'stub/stub-model');
    assert.equal(opened.session.thinking, 'high');

    const prompt = await ws.request('session.prompt', { sessionId: FIXTURE_ONE, text: 'Resume this fixture' });
    await ws.waitFor((message) => message.type === 'run' && message.runId === prompt.runId && message.status === 'finished', 5000);
    const spawn = (await t.sessionSpawns(FIXTURE_ONE))[0];
    assert.ok(spawn);
    assert.equal(spawn.argv.includes('--session'), true);
    const argv = spawn.argv;
    assert.equal(argv[argv.indexOf('--provider') + 1], 'stub');
    assert.equal(argv[argv.indexOf('--model') + 1], 'stub-model');
    assert.equal(argv[argv.indexOf('--thinking') + 1], 'high');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('explicit per-model thinking lists preserve arbitrary ids, labels, order and empty lists', async () => {
  const t = await startTestPiHost({
    piOptions: {
      catalogProbe: false,
      models: [
        {
          id: 'prov/unseen',
          label: 'Unseen',
          provider: 'prov',
          supportsThinking: true,
          thinking: [
            { id: 'turbo', label: 'Turbo' },
            { id: 'zen', label: 'Zen' },
            { id: 'quantum', label: 'Quantum' },
          ],
          defaultThinking: 'zen',
        },
        { id: 'prov/plain', label: 'Plain', provider: 'prov', supportsThinking: false, thinking: [] },
        { id: 'prov/default-list', label: 'Default List', provider: 'prov', supportsThinking: true },
      ],
      thinking: ['low', 'high'],
      defaultModel: 'prov/unseen',
      defaultThinking: 'high',
    },
  });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    assert.deepEqual(hello.models, [
      {
        id: 'prov/unseen',
        label: 'Unseen',
        provider: 'prov',
        supportsThinking: true,
        thinking: [
          { id: 'turbo', label: 'Turbo' },
          { id: 'zen', label: 'Zen' },
          { id: 'quantum', label: 'Quantum' },
        ],
        defaultThinking: 'zen',
      },
      { id: 'prov/plain', label: 'Plain', provider: 'prov', supportsThinking: false, thinking: [] },
      {
        id: 'prov/default-list',
        label: 'Default List',
        provider: 'prov',
        supportsThinking: true,
        thinking: [
          { id: 'low', label: 'Low' },
          { id: 'high', label: 'High' },
        ],
        defaultThinking: 'high',
      },
    ]);
    assert.deepEqual(hello.thinking.map((level) => [level.id, level.label]), [
      ['turbo', 'Turbo'],
      ['zen', 'Zen'],
      ['quantum', 'Quantum'],
      ['low', 'Low'],
      ['high', 'High'],
    ]);
    assert.equal(hello.defaultModel, 'prov/unseen');
    assert.equal(hello.defaultThinking, 'zen');

    const created = await ws.request('sessions.create', { workspaceId: t.env.workspace });
    assert.equal(created.session.model, 'prov/unseen');
    assert.equal(created.session.thinking, 'zen');
    const chosen = await ws.request('session.setThinking', { sessionId: created.session.id, thinking: 'quantum' });
    assert.equal(chosen.session.thinking, 'quantum');
    await assert.rejects(
      ws.request('session.setThinking', { sessionId: created.session.id, thinking: 'low' }),
      (error) => error.code === 'bad-request' && /for this model/.test(error.message),
    );
    const plain = await ws.request('session.setModel', { sessionId: created.session.id, model: 'prov/plain' });
    assert.equal(plain.session.model, 'prov/plain');
    assert.equal(plain.session.thinking, undefined);
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('Pi per-model thinkingLevelMap differences flow into hello and session validation', async () => {
  const models = [
    {
      id: 'stub-a',
      name: 'Stub A',
      provider: 'stub',
      reasoning: true,
      input: ['text'],
      thinkingLevelMap: { off: 'none', minimal: null, low: 'low', medium: null, high: 'high', xhigh: null, max: 'max' },
    },
    {
      id: 'stub-b',
      name: 'Stub B',
      provider: 'stub',
      reasoning: true,
      input: ['text'],
      thinkingLevelMap: { off: null, high: 'high', xhigh: 'xhigh' },
    },
    { id: 'stub-plain', name: 'Stub Plain', provider: 'stub', reasoning: false, input: ['text'] },
  ];
  const t = await startTestPiHost({
    stubEnv: {
      STUB_PI_MODELS: JSON.stringify(models),
      STUB_PI_THINKING: JSON.stringify(['off', 'minimal', 'low', 'medium', 'high', 'xhigh', 'max']),
      STUB_PI_STATE_MODEL: JSON.stringify(models[0]),
      STUB_PI_LOAD_MS: '5',
      STUB_PI_STEP_MS: '1',
    },
  });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    assert.deepEqual(
      hello.models.find((model) => model.id === 'stub/stub-a').thinking,
      [
        { id: 'off', label: 'Off' },
        { id: 'low', label: 'Low' },
        { id: 'high', label: 'High' },
        { id: 'max', label: 'Max' },
      ],
    );
    assert.deepEqual(
      hello.models.find((model) => model.id === 'stub/stub-b').thinking,
      [
        { id: 'minimal', label: 'Minimal' },
        { id: 'low', label: 'Low' },
        { id: 'medium', label: 'Medium' },
        { id: 'high', label: 'High' },
        { id: 'xhigh', label: 'Extra high' },
      ],
    );
    assert.deepEqual(hello.models.find((model) => model.id === 'stub/stub-plain').thinking, []);
    assert.deepEqual(hello.thinking.map((level) => level.id), ['off', 'low', 'high', 'max', 'minimal', 'medium', 'xhigh']);

    const created = await ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'stub/stub-a' });
    assert.equal(created.session.thinking, 'low');
    const chosenA = await ws.request('session.setThinking', { sessionId: created.session.id, thinking: 'max' });
    assert.equal(chosenA.session.thinking, 'max');
    // stub-b has no max level; switching keeps a valid common level or default.
    const switched = await ws.request('session.setModel', { sessionId: created.session.id, model: 'stub/stub-b' });
    assert.equal(switched.session.model, 'stub/stub-b');
    assert.equal(switched.session.thinking, 'low');
    await assert.rejects(
      ws.request('session.setThinking', { sessionId: created.session.id, thinking: 'max' }),
      (error) => error.code === 'bad-request' && /for this model/.test(error.message),
    );
    const chosenB = await ws.request('session.setThinking', { sessionId: created.session.id, thinking: 'xhigh' });
    assert.equal(chosenB.session.thinking, 'xhigh');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('Pi new-chat defaults follow Pi per-model settings and clamp rules', async () => {
  const models = [
    {
      id: 'stub-a',
      name: 'Stub A',
      provider: 'stub',
      reasoning: true,
      input: ['text'],
      thinkingLevelMap: { off: 'none', minimal: null, low: 'low', medium: null, high: 'high', xhigh: null, max: 'max' },
    },
    {
      id: 'stub-b',
      name: 'Stub B',
      provider: 'stub',
      reasoning: true,
      input: ['text'],
      thinkingLevelMap: { off: 'none', minimal: null, low: 'low', medium: 'medium', high: null, xhigh: 'xhigh', max: null },
    },
    {
      id: 'stub-c',
      name: 'Stub C',
      provider: 'stub',
      reasoning: true,
      input: ['text'],
      thinkingLevelMap: { off: 'none', minimal: null, low: null, medium: null, high: 'high', xhigh: null, max: 'max' },
    },
    {
      id: 'stub-d',
      name: 'Stub D',
      provider: 'stub',
      reasoning: true,
      input: ['text'],
      thinkingLevelMap: { off: 'none', minimal: null, low: 'low', medium: 'medium', high: null, xhigh: 'xhigh', max: null },
    },
    { id: 'stub-e', name: 'Stub E', provider: 'stub', reasoning: true, input: ['text'] },
    { id: 'stub-plain', name: 'Stub Plain', provider: 'stub', reasoning: false, input: ['text'] },
  ];
  const t = await startTestPiHost({
    stubEnv: {
      STUB_PI_MODELS: JSON.stringify(models),
      STUB_PI_THINKING: JSON.stringify(['off', 'low', 'high', 'max']),
      STUB_PI_STATE_MODEL: JSON.stringify(models[0]),
      // Pi's saved default is medium, which the default model cannot use: its
      // own new-chat level clamps to high. Per-model settings win for stub-d.
      STUB_PI_DEFAULT_THINKING: 'medium',
      STUB_PI_MODEL_THINKING: JSON.stringify({ 'stub/stub-d': 'low' }),
      STUB_PI_LOAD_MS: '5',
      STUB_PI_STEP_MS: '1',
    },
  });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    assert.equal(hello.defaultModel, 'stub/stub-a');
    assert.equal(hello.defaultThinking, 'high');
    const byId = new Map(hello.models.map((model) => [model.id, model]));
    assert.deepEqual(byId.get('stub/stub-a').thinking.map((level) => level.id), ['off', 'low', 'high', 'max']);
    assert.equal(byId.get('stub/stub-a').defaultThinking, 'high');
    // stub-b supports Pi's saved medium directly; the probe reads Pi's own
    // choice instead of clamping the default model's resolved high to xhigh.
    assert.deepEqual(byId.get('stub/stub-b').thinking.map((level) => level.id), ['off', 'low', 'medium', 'xhigh']);
    assert.equal(byId.get('stub/stub-b').defaultThinking, 'medium');
    // stub-c cannot use medium, so Pi clamps it to the nearest supported level.
    assert.deepEqual(byId.get('stub/stub-c').thinking.map((level) => level.id), ['off', 'high', 'max']);
    assert.equal(byId.get('stub/stub-c').defaultThinking, 'high');
    // stub-d's per-model setting overrides the global saved default.
    assert.equal(byId.get('stub/stub-d').defaultThinking, 'low');
    // A model without its own map uses the catalog-wide list and the clamped default.
    assert.deepEqual(byId.get('stub/stub-e').thinking.map((level) => level.id), ['off', 'low', 'high', 'max']);
    assert.equal(byId.get('stub/stub-e').defaultThinking, 'high');
    assert.deepEqual(byId.get('stub/stub-plain').thinking, []);
    assert.equal(byId.get('stub/stub-plain').defaultThinking, undefined);

    const created = [];
    for (const [model, expected] of [
      ['stub/stub-a', 'high'],
      ['stub/stub-b', 'medium'],
      ['stub/stub-c', 'high'],
      ['stub/stub-d', 'low'],
      ['stub/stub-e', 'high'],
      ['stub/stub-plain', undefined],
    ]) {
      const result = await ws.request('sessions.create', { workspaceId: t.env.workspace, model });
      assert.equal(result.session.model, model);
      assert.equal(result.session.thinking, expected, `${model} new-chat default`);
      created.push(result.session);
    }

    // Changing one chat's level never changes what the next new chat uses.
    await ws.request('session.setThinking', { sessionId: created[0].id, thinking: 'low' });
    const again = await ws.request('sessions.create', { workspaceId: t.env.workspace });
    assert.equal(again.session.model, 'stub/stub-a');
    assert.equal(again.session.thinking, 'high');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('explicit Pi option catalogs clamp the host default to each model levels', async () => {
  const t = await startTestPiHost({
    piOptions: {
      catalogProbe: false,
      models: [
        { id: 'prov/limited', label: 'Limited', provider: 'prov', supportsThinking: true, thinking: ['off', 'low'] },
        {
          id: 'prov/custom',
          label: 'Custom',
          provider: 'prov',
          supportsThinking: true,
          thinking: [
            { id: 'turbo', label: 'Turbo' },
            { id: 'zen', label: 'Zen' },
          ],
        },
        { id: 'prov/plain', label: 'Plain', provider: 'prov', supportsThinking: false, thinking: [] },
      ],
      thinking: ['low', 'medium', 'high'],
      defaultModel: 'prov/limited',
      defaultThinking: 'high',
    },
  });
  try {
    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    const hello = await ws.waitFor((message) => message.type === 'hello');
    const byId = new Map(hello.models.map((model) => [model.id, model]));
    // The host default high clamps to low on limited (nearest supported below)
    // instead of dropping the default and using the first level off.
    assert.equal(byId.get('prov/limited').defaultThinking, 'low');
    assert.deepEqual(byId.get('prov/limited').thinking.map((level) => level.id), ['off', 'low']);
    // Non-Pi custom level ids have no ordering to clamp along; the first level is used.
    assert.equal(byId.get('prov/custom').defaultThinking, 'turbo');
    assert.equal(byId.get('prov/plain').defaultThinking, undefined);
    assert.equal(hello.defaultThinking, 'low');

    const defaultChat = await ws.request('sessions.create', { workspaceId: t.env.workspace });
    assert.equal(defaultChat.session.model, 'prov/limited');
    assert.equal(defaultChat.session.thinking, 'low');
    const custom = await ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'prov/custom' });
    assert.equal(custom.session.thinking, 'turbo');
    const plain = await ws.request('sessions.create', { workspaceId: t.env.workspace, model: 'prov/plain' });
    assert.equal(plain.session.thinking, undefined);
    await ws.close();
  } finally {
    await t.cleanup();
  }
});
