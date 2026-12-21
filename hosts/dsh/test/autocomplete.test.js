import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDshAutocompleteCandidates,
  dshAutocompleteResult,
  filterDshAutocompleteCandidates,
} from '../src/index.js';
import { connectWs, login, startDshTestHost } from '../test-support/fixtures.js';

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

async function createDshSkilledHost(t, { config = {} } = {}) {
  const server = await startDshTestHost({ config });
  t.after(() => server.close());
  server.fixture.setSkills(SKILLS);
  return { server, fixture: server.fixture };
}
