import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DSH_EXPORT_DEFINITION_ID,
  buildDshAutocompleteCandidates,
  buildDshCommandCandidates,
  buildDshComposerCandidates,
  dshAutocompleteResult,
  filterDshAutocompleteCandidates,
} from '../src/index.js';
import { connectWs, login, startDshTestHost, uploadFiles } from '../test-support/fixtures.js';

const COMMANDS = [
  { name: 'compact', description: 'Compact older conversation history', definitionId: '@deepseek-ai/dsh-command-compact' },
  { name: 'enhance', description: 'Improve the prompt.', definitionId: '@me/custom-enhance' },
  { name: 'export', description: 'Download this Session log as a ZIP archive', definitionId: DSH_EXPORT_DEFINITION_ID },
  { name: 'feedback', description: 'Record feedback about this session', definitionId: '@deepseek-ai/dsh-command-feedback' },
  { name: 'goal', description: 'Set or view the goal for a long-running task', definitionId: '@deepseek-ai/dsh-command-goal' },
  { name: 'permission', description: 'Switch the permission preset (sandbox mode + approval policy)', definitionId: '@deepseek-ai/dsh-permission-presets' },
  { name: 'plan', description: 'Enter or leave plan mode', definitionId: '@deepseek-ai/dsh-plan-mode' },
];

const EXPECTED_COMMAND_CANDIDATES = [
  {
    kind: 'command',
    name: 'goal',
    label: 'Goal',
    description: 'Set or view the goal for a long-running task',
    insertText: '/goal ',
  },
  { kind: 'command', name: 'plan', label: 'Plan', description: 'Enter or leave plan mode', insertText: '/plan ' },
  {
    kind: 'command',
    name: 'feedback',
    label: 'Feedback',
    description: 'Record feedback about this session',
    insertText: '/feedback ',
  },
  {
    kind: 'command',
    name: 'compact',
    label: 'Compact',
    description: 'Compact older conversation history',
    insertText: '/compact ',
  },
  {
    kind: 'command',
    name: 'permission',
    label: 'Permission',
    description: 'Switch the permission preset (sandbox mode + approval policy)',
    insertText: '/permission ',
  },
  { kind: 'command', name: 'enhance', description: 'Improve the prompt.', insertText: '/enhance ' },
];

const SKILLS = [
  { name: 'code-review', description: 'Review the changes since a fixed point.', modelInvocable: true },
  { name: 'brainstorm', description: 'Expand and refine ideas.', modelInvocable: true },
  { name: 'user-only-runbook', description: 'Operator-only runbook.', modelInvocable: false },
];

test('DSH skill candidates use the skill name, description and /name insertion text', () => {
  const candidates = buildDshAutocompleteCandidates([
    ...SKILLS,
    { name: 'code-review', description: 'Duplicate name is ignored.', modelInvocable: true },
    { name: '', description: 'Missing name.' },
    null,
  ]);
  assert.deepEqual(candidates, [
    {
      kind: 'skill',
      name: 'code-review',
      description: 'Review the changes since a fixed point.',
      insertText: '/code-review ',
    },
    { kind: 'skill', name: 'brainstorm', description: 'Expand and refine ideas.', insertText: '/brainstorm ' },
    {
      kind: 'skill',
      name: 'user-only-runbook',
      description: 'user-only · Operator-only runbook.',
      insertText: '/user-only-runbook ',
    },
  ]);

  // Host commands are not prompt text and never become DSH candidates.
  assert.deepEqual(buildDshAutocompleteCandidates(undefined), []);
});

test('DSH autocomplete filters by ordered case-insensitive subsequence with prefix hits first', () => {
  const candidates = buildDshAutocompleteCandidates(SKILLS);
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, '').map((item) => item.name), [
    'code-review',
    'brainstorm',
    'user-only-runbook',
  ]);
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'rev').map((item) => item.name), ['code-review']);
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'ru').map((item) => item.name), ['user-only-runbook']);
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'CODE').map((item) => item.name), ['code-review']);
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'bs').map((item) => item.name), ['brainstorm']);
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'zzz'), []);
  // Whitespace ends a live `/` token, so it never filters the command list.
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'code review'), []);

  // A prefix match ranks before an earlier host-order subsequence-only match.
  const ranked = filterDshAutocompleteCandidates(
    buildDshAutocompleteCandidates([
      { name: 'x-code', description: 'Subsequence match.', modelInvocable: true },
      { name: 'code', description: 'Prefix match.', modelInvocable: true },
    ]),
    'code',
  );
  assert.deepEqual(ranked.map((item) => item.name), ['code', 'x-code']);
});

test('DSH autocomplete result carries the trigger and session scope', () => {
  assert.deepEqual(dshAutocompleteResult('s1', SKILLS, 'br'), {
    sessionId: 's1',
    trigger: '/',
    candidates: [{ kind: 'skill', name: 'brainstorm', description: 'Expand and refine ideas.', insertText: '/brainstorm ' }],
  });
});

test('session.autocomplete lists DSH user-invocable skills with the autocomplete capability', async (t) => {
  const fixture = await createDshSkilledHost(t);
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.autocomplete, true);

  const all = await client.request('session.autocomplete', { sessionId: 's1' });
  assert.equal(all.sessionId, 's1');
  assert.equal(all.trigger, '/');
  assert.deepEqual(all.candidates, [
    {
      kind: 'skill',
      name: 'code-review',
      description: 'Review the changes since a fixed point.',
      insertText: '/code-review ',
    },
    { kind: 'skill', name: 'brainstorm', description: 'Expand and refine ideas.', insertText: '/brainstorm ' },
    {
      kind: 'skill',
      name: 'user-only-runbook',
      description: 'user-only · Operator-only runbook.',
      insertText: '/user-only-runbook ',
    },
  ]);

  const filtered = await client.request('session.autocomplete', { sessionId: 's1', query: 'review' });
  assert.deepEqual(filtered.candidates.map((item) => item.name), ['code-review']);
  const none = await client.request('session.autocomplete', { sessionId: 's1', query: 'missing' });
  assert.deepEqual(none.candidates, []);

  await assert.rejects(
    client.request('session.autocomplete', { sessionId: 'missing' }),
    (error) => error.code === 'not-found',
  );
  assert.equal(fixture.fixture.calls.listSkills >= 3, true);
});

test('session.autocomplete returns the empty group when DSH cannot read the skill catalog', async (t) => {
  const fixture = await createDshSkilledHost(t);
  fixture.fixture.setSkillError('bad-request', 'The DSH host could not complete that request.');
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');

  const result = await client.request('session.autocomplete', { sessionId: 's1' });
  assert.deepEqual(result, { sessionId: 's1', trigger: '/', candidates: [] });
});

test('session.autocomplete is capability-gated and honours an explicit disable', async (t) => {
  const fixture = await createDshSkilledHost(t, { config: { capabilities: { autocomplete: false } } });
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.autocomplete, false);

  await assert.rejects(
    client.request('session.autocomplete', { sessionId: 's1' }),
    (error) =>
      error.code === 'not-supported' && error.message === 'Not supported yet: skill and tool autocomplete.',
  );
  // Validation still comes after the capability gate.
  await assert.rejects(
    client.request('session.autocomplete', {}),
    (error) => error.code === 'not-supported',
  );
  assert.equal(fixture.fixture.calls.listSkills, 0);
});

test('session.autocomplete requires the session id and validates the query', async (t) => {
  const fixture = await createDshSkilledHost(t);
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');

  await assert.rejects(client.request('session.autocomplete', {}), (error) => error.code === 'bad-request');
  await assert.rejects(
    client.request('session.autocomplete', { sessionId: 's1', query: 5 }),
    (error) => error.code === 'bad-request',
  );
  await assert.rejects(
    client.request('session.autocomplete', { sessionId: 's1', query: 'q'.repeat(257) }),
    (error) => error.code === 'bad-request',
  );
});

test('DSH host command candidates follow DSH web order, labels and exclusions', () => {
  assert.deepEqual(buildDshCommandCandidates(COMMANDS), EXPECTED_COMMAND_CANDIDATES);

  // The built-in export row is never offered; a custom command named export
  // keeps its name position with its catalog description and no label.
  const customExport = buildDshCommandCandidates([
    { name: 'export', description: 'Export my notes.', definitionId: '@me/export' },
    { name: 'file', description: 'Attach a host file.', definitionId: '@me/file' },
    { name: 'model', description: 'Choose a model.', definitionId: '@me/model' },
    { name: 'goal', description: 'ignored duplicate', definitionId: '@deepseek-ai/dsh-command-goal' },
    null,
    { name: '', description: 'missing name' },
  ]);
  assert.deepEqual(customExport, [
    { kind: 'command', name: 'file', description: 'Attach a host file.', insertText: '/file ' },
    { kind: 'command', name: 'goal', label: 'Goal', description: 'Set or view the goal for a long-running task', insertText: '/goal ' },
    { kind: 'command', name: 'model', description: 'Choose a model.', insertText: '/model ' },
    { kind: 'command', name: 'export', description: 'Export my notes.', insertText: '/export ' },
  ]);

  // An empty or malformed catalog yields no commands; the built-in export is
  // excluded even when it is the only row.
  assert.deepEqual(buildDshCommandCandidates(undefined), []);
  assert.deepEqual(buildDshCommandCandidates([COMMANDS[2]]), []);
});

test('DSH composer candidates put commands before skills and rank the groups independently', () => {
  const candidates = buildDshComposerCandidates(
    [
      { name: 'plan-notes', description: 'Skill about plans.', modelInvocable: true },
      { name: 'goal-setting', description: 'Skill about goals.', modelInvocable: true },
    ],
    COMMANDS,
  );
  assert.deepEqual(candidates.map((item) => `${item.kind}:${item.name}`), [
    'command:goal',
    'command:plan',
    'command:feedback',
    'command:compact',
    'command:permission',
    'command:enhance',
    'skill:plan-notes',
    'skill:goal-setting',
  ]);

  // A query that matches a skill exactly still keeps every matching command first.
  const filtered = filterDshAutocompleteCandidates(candidates, 'plan-notes');
  assert.deepEqual(filtered.map((item) => `${item.kind}:${item.name}`), ['skill:plan-notes']);
  assert.deepEqual(
    filterDshAutocompleteCandidates(candidates, 'pl').map((item) => `${item.kind}:${item.name}`),
    ['command:plan', 'skill:plan-notes'],
  );
  assert.deepEqual(
    filterDshAutocompleteCandidates(candidates, 'go').map((item) => `${item.kind}:${item.name}`),
    ['command:goal', 'skill:goal-setting'],
  );
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'comp').map((item) => item.name), ['compact']);
  // Whitespace ends the `/` token: no candidates.
  assert.deepEqual(filterDshAutocompleteCandidates(candidates, 'go '), []);

  // A label match works even when the name does not contain the query.
  const labeled = [{ kind: 'command', name: 'goal', label: 'Goal', description: 'x', insertText: '/goal ' }];
  assert.deepEqual(filterDshAutocompleteCandidates(labeled, 'oa').map((item) => item.name), ['goal']);
});

test('DSH autocomplete includes host commands only with include and the capability', async (t) => {
  const fixture = await createDshSkilledHost(t);
  fixture.fixture.setCommands(COMMANDS);
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.hostCommands, true);

  // Omitted include stays the v1.5.1 skill-only catalog.
  const skillsOnly = await client.request('session.autocomplete', { sessionId: 's1' });
  assert.deepEqual(skillsOnly.candidates.map((item) => `${item.kind}:${item.name}`), [
    'skill:code-review',
    'skill:brainstorm',
    'skill:user-only-runbook',
  ]);
  assert.equal(fixture.fixture.calls.listCommands, 0);

  // Unknown include values are ignored.
  const unknownInclude = await client.request('session.autocomplete', { sessionId: 's1', include: ['future'] });
  assert.deepEqual(unknownInclude.candidates.map((item) => item.name), ['code-review', 'brainstorm', 'user-only-runbook']);

  const withCommands = await client.request('session.autocomplete', { sessionId: 's1', include: ['commands'] });
  assert.deepEqual(withCommands.candidates, [
    ...EXPECTED_COMMAND_CANDIDATES,
    {
      kind: 'skill',
      name: 'code-review',
      description: 'Review the changes since a fixed point.',
      insertText: '/code-review ',
    },
    { kind: 'skill', name: 'brainstorm', description: 'Expand and refine ideas.', insertText: '/brainstorm ' },
    {
      kind: 'skill',
      name: 'user-only-runbook',
      description: 'user-only · Operator-only runbook.',
      insertText: '/user-only-runbook ',
    },
  ]);

  const filtered = await client.request('session.autocomplete', { sessionId: 's1', query: 'pl', include: ['commands'] });
  assert.deepEqual(filtered.candidates.map((item) => item.name), ['plan']);

  await assert.rejects(
    client.request('session.autocomplete', { sessionId: 'missing', include: ['commands'] }),
    (error) => error.code === 'not-found',
  );

  // An unreadable command catalog yields an empty command group plus skills.
  fixture.fixture.setCommandError('bad-request', 'The DSH command catalog failed.');
  const degraded = await client.request('session.autocomplete', { sessionId: 's1', include: ['commands'] });
  assert.deepEqual(degraded.candidates.map((item) => `${item.kind}:${item.name}`), [
    'skill:code-review',
    'skill:brainstorm',
    'skill:user-only-runbook',
  ]);
});

test('DSH autocomplete omits host commands when hostCommands is disabled', async (t) => {
  const server = await startDshTestHost({ config: { capabilities: { hostCommands: false } } });
  t.after(() => server.close());
  server.fixture.setSkills(SKILLS);
  server.fixture.setCommands(COMMANDS);
  const auth = await login(server.baseUrl, server.pin);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.hostCommands, false);

  const result = await client.request('session.autocomplete', { sessionId: 's1', include: ['commands'] });
  assert.deepEqual(result.candidates.map((item) => `${item.kind}:${item.name}`), [
    'skill:code-review',
    'skill:brainstorm',
    'skill:user-only-runbook',
  ]);
  assert.equal(server.fixture.calls.listCommands, 0);
  const reply = await client.sendCommand('session.command', { sessionId: 's1', line: '/plan' });
  assert.equal(reply.type, 'error');
  assert.equal(reply.code, 'not-supported');
  assert.equal(reply.message, 'Not supported yet: host commands.');
});

test('session.command executes matched DSH commands and returns unmatched lines untouched', async (t) => {
  const fixture = await createDshSkilledHost(t);
  fixture.fixture.setCommands(withResults({
    plan: { kind: 'success', text: 'Plan mode enabled.' },
    compact: { kind: 'error', text: 'Nothing to compact.' },
  }));
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');

  const planned = await client.request('session.command', { sessionId: 's1', line: '  /plan  ' });
  assert.deepEqual(planned, {
    sessionId: 's1',
    matched: true,
    command: { name: 'plan', kind: 'success', text: 'Plan mode enabled.' },
  });
  assert.deepEqual(fixture.fixture.calls.executeCommand.at(-1), { sessionId: 's1', line: '/plan', attachments: [] });

  const failed = await client.request('session.command', { sessionId: 's1', line: '/compact' });
  assert.deepEqual(failed, {
    sessionId: 's1',
    matched: true,
    command: { name: 'compact', kind: 'error', text: 'Nothing to compact.' },
  });

  // A skill/unknown line is not a host command: matched false, no execution.
  const executedBefore = fixture.fixture.calls.executeCommand.length;
  const skillLine = await client.request('session.command', { sessionId: 's1', line: '/code-review' });
  assert.deepEqual(skillLine, { sessionId: 's1', matched: false });
  const plainLine = await client.request('session.command', { sessionId: 's1', line: 'hello' });
  assert.deepEqual(plainLine, { sessionId: 's1', matched: false });
  assert.equal(fixture.fixture.calls.executeCommand.length, executedBefore);

  // The built-in export is matched but refused without running DSH's handler.
  const exported = await client.request('session.command', { sessionId: 's1', line: '/export' });
  assert.deepEqual(exported, {
    sessionId: 's1',
    matched: true,
    command: {
      name: 'export',
      kind: 'error',
      text: 'Session log ZIP download is not available in AgentLAN; use DSH web to export this session.',
    },
  });
  assert.equal(fixture.fixture.calls.executeCommand.length, executedBefore);

  await assert.rejects(
    client.request('session.command', { sessionId: 'missing', line: '/plan' }),
    (error) => error.code === 'not-found',
  );
  await assert.rejects(
    client.request('session.command', { sessionId: 's1', line: '' }),
    (error) => error.code === 'bad-request',
  );
});

test('session.command forwards DSH upload attachments and consumes them only on success', async (t) => {
  const fixture = await createDshSkilledHost(t);
  fixture.fixture.setCommands(withResults({
    plan: { kind: 'success', text: 'Plan mode enabled.' },
    compact: { kind: 'error', text: 'Nothing to compact.' },
  }));
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');

  const uploaded = await uploadFiles(fixture.server.baseUrl, auth.cookie, {
    sessionId: 's1',
    files: [{ name: 'notes.txt', mime: 'text/plain', data: Buffer.from('notes') }],
  });
  assert.equal(uploaded.status, 200);
  const uploadId = uploaded.body.attachments[0].id;

  // A command error keeps the upload for a later send.
  const failed = await client.request('session.command', {
    sessionId: 's1',
    line: '/compact',
    attachments: [{ uploadId }],
  });
  assert.equal(failed.matched, true);
  assert.equal(failed.command.kind, 'error');
  assert.deepEqual(fixture.fixture.calls.buildPromptContent.at(-1).refs, [{ type: 'file', receiptId: 'rcpt_1' }]);
  assert.deepEqual(fixture.fixture.calls.executeCommand.at(-1).attachments, [{ type: 'file', receiptId: 'rcpt_1' }]);

  // The same upload is still known and is consumed by a successful command.
  const ok = await client.request('session.command', {
    sessionId: 's1',
    line: '/plan',
    attachments: [{ uploadId }],
  });
  assert.equal(ok.command.kind, 'success');
  const missing = await client.sendCommand('session.command', {
    sessionId: 's1',
    line: '/plan',
    attachments: [{ uploadId }],
  });
  assert.equal(missing.type, 'error');
  assert.equal(missing.code, 'bad-request');
  assert.equal(missing.message, `Unknown attachment: ${uploadId}`);

  // Unmatched lines keep uploads too (they are sent on as a prompt).
  const second = await uploadFiles(fixture.server.baseUrl, auth.cookie, {
    sessionId: 's1',
    files: [{ name: 'more.txt', mime: 'text/plain', data: Buffer.from('more') }],
  });
  const secondId = second.body.attachments[0].id;
  const unmatched = await client.request('session.command', {
    sessionId: 's1',
    line: '/my-skill',
    attachments: [{ uploadId: secondId }],
  });
  assert.deepEqual(unmatched, { sessionId: 's1', matched: false });
  const prompt = await client.request('session.prompt', {
    sessionId: 's1',
    text: '/my-skill',
    attachments: [{ uploadId: secondId }],
  });
  assert.equal(typeof prompt.runId, 'string');
});

test('session.command maps execution failures to protocol errors and values', async (t) => {
  const fixture = await createDshSkilledHost(t);
  fixture.fixture.setCommands([
    { name: 'plan', description: 'Enter or leave plan mode', definitionId: '@deepseek-ai/dsh-plan-mode', throwError: true },
    { name: 'goal', description: 'Set or view the goal', definitionId: '@deepseek-ai/dsh-command-goal', failure: { code: 'busy', message: 'The chat is already working.' } },
    { name: 'feedback', description: 'Record feedback', definitionId: '@deepseek-ai/dsh-command-feedback', handler: () => undefined },
  ]);
  const auth = await login(fixture.server.baseUrl, fixture.server.pin);
  const client = await connectWs(fixture.server.wsUrl, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');

  const thrown = await client.sendCommand('session.command', { sessionId: 's1', line: '/plan' });
  assert.equal(thrown.type, 'error');
  assert.equal(thrown.code, 'bad-request');
  assert.equal(thrown.message, 'DSH command handler exploded');

  const busy = await client.sendCommand('session.command', { sessionId: 's1', line: '/goal' });
  assert.equal(busy.type, 'error');
  assert.equal(busy.code, 'busy');
  assert.equal(busy.message, 'The chat is already working.');

  const none = await client.request('session.command', { sessionId: 's1', line: '/feedback' });
  assert.deepEqual(none, { sessionId: 's1', matched: false });

  // An unreadable catalog surfaces as a protocol error instead of being sent
  // to the model as a prompt.
  fixture.fixture.setCommandError('bad-request', 'The DSH command catalog failed.');
  const degraded = await client.sendCommand('session.command', { sessionId: 's1', line: '/plan' });
  assert.equal(degraded.type, 'error');
  assert.equal(degraded.code, 'bad-request');
  assert.equal(degraded.message, 'The DSH command catalog failed.');
});

/** The default DSH catalog with per-command execution results merged in. */
function withResults(results = {}) {
  return COMMANDS.map((command) => ({
    ...command,
    ...(results[command.name] !== undefined ? { result: results[command.name] } : {}),
  }));
}

async function createDshSkilledHost(t, { config = {} } = {}) {
  const server = await startDshTestHost({ config });
  t.after(() => server.close());
  server.fixture.setSkills(SKILLS);
  return { server, fixture: server.fixture };
}
