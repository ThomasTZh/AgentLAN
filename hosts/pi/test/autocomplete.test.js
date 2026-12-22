import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildPiAutocompleteCandidates,
  filterPiAutocompleteCandidates,
  piAutocompleteResult,
  piAutocompleteSourceTag,
} from '../src/index.js';
import { startTestPiHost } from '../test-support/pi-harness.js';

const COMMANDS = [
  {
    name: 'skill:pdf-tools',
    description: 'Extract text from PDFs',
    source: 'skill',
    sourceInfo: { path: '/home/me/.pi/agent/skills/pdf-tools/SKILL.md', source: 'auto', scope: 'user', origin: 'top-level' },
  },
  {
    name: 'deploy',
    description: 'Deploy the app',
    source: 'extension',
    sourceInfo: { path: '/home/me/.pi/agent/extensions/deploy.ts', source: 'local', scope: 'user', origin: 'top-level' },
  },
  {
    name: 'fix-tests',
    description: 'Fix failing tests',
    source: 'prompt',
    sourceInfo: { path: '/home/me/proj/.pi/prompts/fix-tests.md', source: 'local', scope: 'project', origin: 'top-level' },
  },
];

test('Pi command candidates keep the TUI group order, source tags and /name insertion text', () => {
  const candidates = buildPiAutocompleteCandidates([...COMMANDS, { name: 'deploy', description: 'Duplicate' }, null, {}]);
  assert.deepEqual(candidates, [
    {
      kind: 'command',
      name: 'fix-tests',
      description: '[p] Fix failing tests',
      insertText: '/fix-tests ',
    },
    {
      kind: 'command',
      name: 'deploy',
      description: '[u] Deploy the app',
      insertText: '/deploy ',
    },
    {
      kind: 'skill',
      name: 'skill:pdf-tools',
      description: '[u] Extract text from PDFs',
      insertText: '/skill:pdf-tools ',
    },
  ]);
});

test('Pi source tags mirror the TUI annotations', () => {
  assert.equal(piAutocompleteSourceTag({ source: 'local', scope: 'user' }), 'u');
  assert.equal(piAutocompleteSourceTag({ source: 'auto', scope: 'project' }), 'p');
  assert.equal(piAutocompleteSourceTag({ source: 'cli', scope: 'temporary' }), 't');
  assert.equal(piAutocompleteSourceTag({ source: 'npm:@scope/pkg', scope: 'user' }), 'u:npm:@scope/pkg');
  assert.equal(piAutocompleteSourceTag({ source: 'builtin', scope: 'user' }), undefined);
  assert.equal(piAutocompleteSourceTag(undefined), undefined);
  // A package command without a description still carries its tag.
  assert.deepEqual(
    buildPiAutocompleteCandidates([
      { name: 'pkg-cmd', description: '', source: 'extension', sourceInfo: { source: 'npm:@scope/pkg', scope: 'project' } },
      { name: 'bare', description: 'No source info', source: 'extension' },
    ]),
    [
      { kind: 'command', name: 'pkg-cmd', description: '[p:npm:@scope/pkg]', insertText: '/pkg-cmd ' },
      { kind: 'command', name: 'bare', description: 'No source info', insertText: '/bare ' },
    ],
  );
});

test('Pi autocomplete filters like the TUI: bare skill names first, then full names', () => {
  const candidates = buildPiAutocompleteCandidates(COMMANDS);
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, '').map((item) => item.name), [
    'fix-tests',
    'deploy',
    'skill:pdf-tools',
  ]);
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, 'fix').map((item) => item.name), ['fix-tests']);
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, 'PDF').map((item) => item.name), ['skill:pdf-tools']);
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, 'tools').map((item) => item.name), ['skill:pdf-tools']);
  // The skill also matches by its full `skill:name`, which the bare-name pass cannot.
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, 'skill:pdf').map((item) => item.name), ['skill:pdf-tools']);
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, 'zzz'), []);
  // Whitespace ends the `/` token and never filters the command list.
  assert.deepEqual(filterPiAutocompleteCandidates(candidates, 'fix tests'), []);
});

test('Pi autocomplete result carries the trigger and session scope', () => {
  assert.deepEqual(piAutocompleteResult('pi_s1', COMMANDS, 'dep'), {
    sessionId: 'pi_s1',
    trigger: '/',
    candidates: [{ kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' }],
  });
});

test('Pi host command candidate is the compact built-in, first in the menu', () => {
  const candidates = buildPiAutocompleteCandidates(COMMANDS, { includeCommands: true });
  assert.deepEqual(candidates, [
    { kind: 'command', name: 'compact', description: 'Manually compact the session context', insertText: '/compact ' },
    { kind: 'command', name: 'fix-tests', description: '[p] Fix failing tests', insertText: '/fix-tests ' },
    { kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' },
    { kind: 'skill', name: 'skill:pdf-tools', description: '[u] Extract text from PDFs', insertText: '/skill:pdf-tools ' },
  ]);

  // A prompt-capable row named compact is dropped when the built-in is offered
  // (one row, routed to the built-in), and kept when it is not.
  const conflicting = [
    { name: 'compact', description: 'Template compact', source: 'prompt', sourceInfo: { source: 'local', scope: 'user' } },
    { name: 'deploy', description: 'Deploy the app', source: 'extension', sourceInfo: { source: 'local', scope: 'user' } },
  ];
  assert.deepEqual(
    buildPiAutocompleteCandidates(conflicting, { includeCommands: true }).map((item) => item.name),
    ['compact', 'deploy'],
  );
  assert.deepEqual(
    buildPiAutocompleteCandidates(conflicting).map((item) => `${item.name}:${item.description}`),
    ['compact:[u] Template compact', 'deploy:[u] Deploy the app'],
  );
});

test('session.autocomplete offers the compact built-in only with include', async (t) => {
  const env = await createPiHost(t);
  assert.equal(env.hello.capabilities.hostCommands, true);

  const skillsOnly = await env.ws.request('session.autocomplete', { sessionId: env.sessionId });
  assert.deepEqual(skillsOnly.candidates.map((item) => item.name), ['fix-tests', 'deploy', 'skill:pdf-tools']);

  const unknownInclude = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, include: ['future'] });
  assert.deepEqual(unknownInclude.candidates.map((item) => item.name), ['fix-tests', 'deploy', 'skill:pdf-tools']);

  const withCommands = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, include: ['commands'] });
  assert.deepEqual(withCommands.candidates, [
    { kind: 'command', name: 'compact', description: 'Manually compact the session context', insertText: '/compact ' },
    { kind: 'command', name: 'fix-tests', description: '[p] Fix failing tests', insertText: '/fix-tests ' },
    { kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' },
    { kind: 'skill', name: 'skill:pdf-tools', description: '[u] Extract text from PDFs', insertText: '/skill:pdf-tools ' },
  ]);

  const comp = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 'comp', include: ['commands'] });
  assert.deepEqual(comp.candidates.map((item) => item.name), ['compact']);

  // The built-in is not offered when the advertised capability is disabled.
  env.host.host.server.applyCatalog({
    capabilities: { ...env.host.host.server.capabilities, hostCommands: false },
  });
  const gated = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, include: ['commands'] });
  assert.deepEqual(gated.candidates.map((item) => item.name), ['fix-tests', 'deploy', 'skill:pdf-tools']);
  await assert.rejects(
    env.ws.request('session.command', { sessionId: env.sessionId, line: '/compact' }),
    (error) => error.code === 'not-supported' && error.message === 'Not supported yet: host commands.',
  );
});

async function createPiHost(t, { stubEnv = {} } = {}) {
  const host = await startTestPiHost({
    stubEnv: { STUB_PI_COMMANDS: JSON.stringify(COMMANDS), ...stubEnv },
  });
  t.after(() => host.cleanup());
  const created = await host.host.sessionsCreate({ workspaceId: host.env.workspace, title: 'Autocomplete chat' });
  const { cookie } = await host.login();
  const ws = await host.connect(cookie);
  t.after(() => ws.close());
  const hello = await ws.waitFor((message) => message.type === 'hello');
  return { host, sessionId: created.session.id, ws, hello };
}

test('session.autocomplete lists Pi prompt templates, extension commands and skills through a cold probe', async (t) => {
  const env = await createPiHost(t);
  assert.equal(env.hello.capabilities.autocomplete, true);
  await env.host.clearStubLog();

  const all = await env.ws.request('session.autocomplete', { sessionId: env.sessionId });
  assert.equal(all.sessionId, env.sessionId);
  assert.equal(all.trigger, '/');
  assert.deepEqual(all.candidates, [
    { kind: 'command', name: 'fix-tests', description: '[p] Fix failing tests', insertText: '/fix-tests ' },
    { kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' },
    { kind: 'skill', name: 'skill:pdf-tools', description: '[u] Extract text from PDFs', insertText: '/skill:pdf-tools ' },
  ]);

  const pdf = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 'pdf' });
  assert.deepEqual(pdf.candidates.map((item) => item.name), ['skill:pdf-tools']);
  const fix = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 'fix' });
  assert.deepEqual(fix.candidates.map((item) => item.name), ['fix-tests']);
  const none = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 'zzz' });
  assert.deepEqual(none.candidates, []);

  // The cold path used one --no-session probe for the whole cached session
  // and never prompted or loaded a model.
  const commands = (await env.host.commands('get_commands')).filter((record) => record.event === 'command');
  assert.equal(commands.length, 1);
  assert.equal(commands[0].probe, true);
  assert.equal((await env.host.commands('prompt')).length, 0);
  assert.equal((await env.host.spawnRecords()).filter((record) => record.probe === true).length, 1);
});

test('session.autocomplete uses the live Pi child once the chat has prompted', async (t) => {
  const env = await createPiHost(t);
  await env.ws.request('sessions.open', { sessionId: env.sessionId });
  await env.ws.request('session.prompt', { sessionId: env.sessionId, text: 'Hello' });
  await env.ws.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
  await env.host.clearStubLog();

  const result = await env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 'dep' });
  assert.deepEqual(result.candidates, [
    { kind: 'command', name: 'deploy', description: '[u] Deploy the app', insertText: '/deploy ' },
  ]);
  const commands = (await env.host.commands('get_commands')).filter((record) => record.event === 'command');
  assert.equal(commands.length, 1);
  assert.equal(commands[0].probe, false);
  assert.equal(commands[0].sessionId, env.sessionId);
  assert.equal((await env.host.spawnRecords()).filter((record) => record.probe !== true).length, 0);
});

test('session.autocomplete degrades to the empty group when get_commands fails', async (t) => {
  const env = await createPiHost(t, { stubEnv: { STUB_PI_COMMANDS_ERROR: 'Unknown command: get_commands' } });
  const result = await env.ws.request('session.autocomplete', { sessionId: env.sessionId });
  assert.deepEqual(result, { sessionId: env.sessionId, trigger: '/', candidates: [] });
});

test('session.autocomplete validates the session and query', async (t) => {
  const env = await createPiHost(t);
  await assert.rejects(
    env.ws.request('session.autocomplete', { sessionId: 'missing-session' }),
    (error) => error.code === 'not-found',
  );
  await assert.rejects(env.ws.request('session.autocomplete', {}), (error) => error.code === 'bad-request');
  await assert.rejects(
    env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 5 }),
    (error) => error.code === 'bad-request',
  );
  await assert.rejects(
    env.ws.request('session.autocomplete', { sessionId: env.sessionId, query: 'q'.repeat(257) }),
    (error) => error.code === 'bad-request',
  );
});

test('session.autocomplete is capability-gated after a catalog update disables it', async (t) => {
  const env = await createPiHost(t);
  env.host.host.server.applyCatalog({
    capabilities: { ...env.host.host.server.capabilities, autocomplete: false },
  });
  await assert.rejects(
    env.ws.request('session.autocomplete', { sessionId: env.sessionId }),
    (error) =>
      error.code === 'not-supported' && error.message === 'Not supported yet: skill and tool autocomplete.',
  );
  await assert.rejects(
    env.ws.request('session.autocomplete', {}),
    (error) => error.code === 'not-supported',
  );
});
