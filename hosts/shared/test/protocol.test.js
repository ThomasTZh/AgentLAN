import test from 'node:test';
import assert from 'node:assert/strict';
import {
  CAPABILITY_KEYS,
  COMMAND_CAPABILITIES,
  COMMAND_METHODS,
  COMMAND_NAMES,
  ERROR_CODES,
  ERROR_HTTP_STATUS,
  EVENT_TYPES,
  HostError,
  MDNS_SERVICE_NAME,
  MDNS_TXT_KEYS,
  PATHS,
  PROTOCOL_VERSION,
  PUBLISHABLE_EVENT_TYPES,
  SESSION_COOKIE,
  normalizeCapabilities,
  notSupportedError,
  validateCommandParams,
} from '../src/index.js';

const ALL_CAPS = Object.fromEntries(CAPABILITY_KEYS.map((key) => [key, true]));

function expectError(fn, code) {
  assert.throws(fn, (error) => {
    assert.ok(error instanceof HostError, `expected HostError, got ${error}`);
    assert.equal(error.code, code);
    return true;
  });
}

test('protocol constants are frozen v1 values', () => {
  assert.equal(PROTOCOL_VERSION, 1);
  assert.deepEqual(PATHS, {
    info: '/agentlan/v1/info',
    login: '/agentlan/v1/login',
    logout: '/agentlan/v1/logout',
    upload: '/agentlan/v1/upload',
    download: '/agentlan/v1/download',
    ws: '/agentlan/v1/ws',
  });
  assert.equal(SESSION_COOKIE, 'agentlan_session');
  assert.equal(MDNS_SERVICE_NAME, '_agentlan._tcp.local');
  assert.deepEqual([...MDNS_TXT_KEYS], ['version', 'harness', 'name']);
  assert.deepEqual([...ERROR_CODES], [
    'unauthorized',
    'not-supported',
    'not-found',
    'busy',
    'bad-request',
    'interaction-closed',
    'workspace-invalid',
    'upload-failed',
  ]);
  for (const code of ERROR_CODES) assert.ok(ERROR_HTTP_STATUS[code] >= 400, `status for ${code}`);
  assert.deepEqual([...EVENT_TYPES], ['session', 'transcript', 'assistant', 'thinking', 'tool', 'run', 'delivery', 'interaction', 'team', 'catalog']);
  assert.ok(PUBLISHABLE_EVENT_TYPES.includes('assistant'));
  assert.ok(PUBLISHABLE_EVENT_TYPES.includes('team'));
  assert.ok(!PUBLISHABLE_EVENT_TYPES.includes('session'));
  assert.ok(!PUBLISHABLE_EVENT_TYPES.includes('catalog'));
});

test('every command has a handler method and capability mapping', () => {
  assert.deepEqual([...COMMAND_NAMES], [
    'sessions.list',
    'sessions.search',
    'sessions.create',
    'sessions.open',
    'sessions.rename',
    'sessions.delete',
    'sessions.archive',
    'sessions.pin',
    'session.prompt',
    'session.stop',
    'session.setModel',
    'session.setThinking',
    'session.autocomplete',
    'workspace.list',
    'workspace.browse',
    'interactions.answer',
    'alerts.watch',
    'session.command',
  ]);
  for (const command of COMMAND_NAMES) {
    assert.equal(typeof COMMAND_METHODS[command], 'string', `method for ${command}`);
    assert.ok(command in COMMAND_CAPABILITIES, `capability mapping for ${command}`);
  }
  assert.equal(COMMAND_METHODS['session.command'], 'sessionCommand');
  assert.equal(COMMAND_CAPABILITIES['session.command'], 'hostCommands');
  assert.equal(COMMAND_NAMES.length, 18);
  assert.equal(Object.keys(COMMAND_METHODS).length, 18);
  assert.equal(Object.keys(COMMAND_CAPABILITIES).length, 18);
});

test('capabilities normalize to the complete known set', () => {
  const caps = normalizeCapabilities({ pin: true, deliveryTicks: true, unknownFlag: true, archive: 'yes' });
  assert.equal(caps.pin, true);
  assert.equal(caps.deliveryTicks, true);
  assert.equal(caps.archive, false);
  assert.equal(caps.rename, false);
  // The v1.3 additive sandbox-policy/agent-update flags, the v1.5 download
  // flag and custom-question-answer flag, the v1.5.1 autocomplete flag, the
  // v1.5.2 host-command flag and the v1.6/v1.6.1 Agent Teams/queue/steer flags
  // are part of the set.
  assert.equal(caps.sandboxPolicy, false);
  assert.equal(caps.agentUpdates, false);
  assert.equal(caps.fileDownload, false);
  assert.equal(caps.questionCustomAnswers, false);
  assert.equal(caps.autocomplete, false);
  assert.equal(caps.hostCommands, false);
  assert.equal(caps.agentTeams, false);
  assert.equal(caps.queue, false);
  assert.equal(caps.steer, false);
  assert.ok(!('unknownFlag' in caps));
  assert.equal(Object.keys(caps).length, CAPABILITY_KEYS.length);
  assert.equal(CAPABILITY_KEYS.length, 27);
  assert.deepEqual(CAPABILITY_KEYS.slice(-3), ['agentTeams', 'queue', 'steer']);
  assert.equal(CAPABILITY_KEYS.at(-1), 'steer');
  assert.deepEqual(normalizeCapabilities(undefined), Object.fromEntries(CAPABILITY_KEYS.map((key) => [key, false])));
});

test('HostError enforces the frozen error code list and serializes', () => {
  const error = new HostError('busy', 'Already working.');
  assert.deepEqual(error.toJSON(), { code: 'busy', message: 'Already working.' });
  assert.deepEqual(new HostError('not-found', 'Missing.', { id: 's1' }).toJSON(), {
    code: 'not-found',
    message: 'Missing.',
    data: { id: 's1' },
  });
  assert.throws(() => new HostError('teapot', 'nope'), TypeError);
  const unsupported = notSupportedError('archive');
  assert.equal(unsupported.code, 'not-supported');
  assert.match(unsupported.message, /^Not supported yet: archiving chats\.$/);
  assert.equal(notSupportedError('sandboxPolicy').message, 'Not supported yet: sandbox policy.');
  assert.equal(notSupportedError('agentUpdates').message, 'Not supported yet: agent updates.');
  assert.equal(notSupportedError('fileDownload').message, 'Not supported yet: downloading host files.');
  assert.equal(notSupportedError('questionCustomAnswers').message, 'Not supported yet: custom question answers.');
  assert.equal(notSupportedError('autocomplete').message, 'Not supported yet: skill and tool autocomplete.');
  assert.equal(notSupportedError('hostCommands').message, 'Not supported yet: host commands.');
  assert.equal(notSupportedError('agentTeams').message, 'Not supported yet: Agent Teams.');
  assert.equal(notSupportedError('queue').message, 'Not supported yet: queueing messages.');
  assert.equal(notSupportedError('steer').message, 'Not supported yet: steering the running reply.');
});

test('capability gates reject disabled commands before parameter validation', () => {
  const caps = normalizeCapabilities({});
  for (const [command, params] of [
    ['sessions.search', { query: 'x' }],
    ['sessions.create', { workspaceId: '/w' }],
    ['sessions.rename', { sessionId: 's1', title: 'T' }],
    ['sessions.delete', { sessionId: 's1' }],
    ['sessions.archive', { sessionId: 's1', archived: true }],
    ['sessions.pin', { sessionId: 's1', pinned: true }],
    ['session.stop', { sessionId: 's1' }],
    ['session.setModel', { sessionId: 's1', model: 'm' }],
    ['session.setThinking', { sessionId: 's1', thinking: 'high' }],
    ['session.autocomplete', { sessionId: 's1' }],
    ['session.command', { sessionId: 's1', line: '/plan' }],
    ['workspace.browse', {}],
    ['interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { optionId: 'yes' } }],
    ['alerts.watch', {}],
  ]) {
    expectError(() => validateCommandParams(command, params, caps), 'not-supported');
  }
  expectError(() => validateCommandParams('sessions.pin', { sessionId: 's1', pinned: true }, { archive: true }), 'not-supported');
});

test('unknown commands and malformed params are bad-request', () => {
  expectError(() => validateCommandParams('sessions.explode', {}, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.list', [], ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.list', 'x', ALL_CAPS), 'bad-request');
  assert.deepEqual(validateCommandParams('sessions.list', undefined, ALL_CAPS), { filter: 'active' });
  assert.deepEqual(validateCommandParams('sessions.list', null, ALL_CAPS), { filter: 'active' });
});

test('sessions.list validates filter, limit and cursor', () => {
  assert.deepEqual(validateCommandParams('sessions.list', {}, ALL_CAPS), { filter: 'active' });
  assert.deepEqual(validateCommandParams('sessions.list', { filter: 'all', limit: 10, cursor: 'abc' }, ALL_CAPS), {
    filter: 'all',
    limit: 10,
    cursor: 'abc',
  });
  expectError(() => validateCommandParams('sessions.list', { filter: 'recent' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.list', { limit: 0 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.list', { limit: 501 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.list', { limit: 1.5 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.list', { cursor: 5 }, ALL_CAPS), 'bad-request');
});

test('sessions.search requires a non-empty query', () => {
  assert.deepEqual(validateCommandParams('sessions.search', { query: '  deploy  ' }, ALL_CAPS), { query: 'deploy' });
  assert.deepEqual(validateCommandParams('sessions.search', { query: 'deploy', limit: 5 }, ALL_CAPS), { query: 'deploy', limit: 5 });
  expectError(() => validateCommandParams('sessions.search', {}, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.search', { query: '   ' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.search', { query: 'x'.repeat(513) }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.search', { query: 'x', limit: 101 }, ALL_CAPS), 'bad-request');
});

test('sessions.create always requires a workspace', () => {
  assert.deepEqual(validateCommandParams('sessions.create', { workspaceId: '/home/me/proj' }, ALL_CAPS), {
    workspaceId: '/home/me/proj',
  });
  assert.deepEqual(
    validateCommandParams('sessions.create', { workspaceId: '/w', title: ' New ', model: 'm1', thinking: 'low', extra: 1 }, ALL_CAPS),
    { workspaceId: '/w', title: 'New', model: 'm1', thinking: 'low' },
  );
  expectError(() => validateCommandParams('sessions.create', {}, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.create', { workspaceId: '' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.create', { workspaceId: 5 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.create', { workspaceId: '/w', title: 5 }, ALL_CAPS), 'bad-request');
});

test('session id commands validate their required fields', () => {
  assert.deepEqual(validateCommandParams('sessions.open', { sessionId: 's1' }, ALL_CAPS), { sessionId: 's1' });
  assert.deepEqual(validateCommandParams('sessions.delete', { sessionId: 's1' }, ALL_CAPS), { sessionId: 's1' });
  assert.deepEqual(validateCommandParams('session.stop', { sessionId: 's1' }, ALL_CAPS), { sessionId: 's1' });
  assert.deepEqual(validateCommandParams('sessions.rename', { sessionId: 's1', title: '  New title ' }, ALL_CAPS), {
    sessionId: 's1',
    title: 'New title',
  });
  assert.deepEqual(validateCommandParams('sessions.archive', { sessionId: 's1', archived: false }, ALL_CAPS), {
    sessionId: 's1',
    archived: false,
  });
  assert.deepEqual(validateCommandParams('sessions.pin', { sessionId: 's1', pinned: true }, ALL_CAPS), {
    sessionId: 's1',
    pinned: true,
  });
  assert.deepEqual(validateCommandParams('session.setModel', { sessionId: 's1', model: 'gpt' }, ALL_CAPS), {
    sessionId: 's1',
    model: 'gpt',
  });
  assert.deepEqual(validateCommandParams('session.setThinking', { sessionId: 's1', thinking: 'high' }, ALL_CAPS), {
    sessionId: 's1',
    thinking: 'high',
  });
  expectError(() => validateCommandParams('sessions.open', {}, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.open', { sessionId: 7 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.rename', { sessionId: 's1', title: '   ' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.archive', { sessionId: 's1', archived: 'yes' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('sessions.pin', { sessionId: 's1' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.setModel', { sessionId: 's1' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.setThinking', { sessionId: 's1', thinking: '' }, ALL_CAPS), 'bad-request');
});

test('session.autocomplete validates the session and optional non-whitespace-trimmed query', () => {
  assert.deepEqual(validateCommandParams('session.autocomplete', { sessionId: 's1' }, ALL_CAPS), { sessionId: 's1' });
  assert.deepEqual(validateCommandParams('session.autocomplete', { sessionId: 's1', query: '' }, ALL_CAPS), {
    sessionId: 's1',
    query: '',
  });
  assert.deepEqual(validateCommandParams('session.autocomplete', { sessionId: 's1', query: 'code' }, ALL_CAPS), {
    sessionId: 's1',
    query: 'code',
  });
  // The query is raw text after the trigger: it is not trimmed or rewritten.
  assert.deepEqual(validateCommandParams('session.autocomplete', { sessionId: 's1', query: 'sk ' }, ALL_CAPS), {
    sessionId: 's1',
    query: 'sk ',
  });
  assert.deepEqual(validateCommandParams('session.autocomplete', { sessionId: 's1', query: null, extra: 1 }, ALL_CAPS), {
    sessionId: 's1',
  });
  expectError(() => validateCommandParams('session.autocomplete', {}, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.autocomplete', { sessionId: 7 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.autocomplete', { sessionId: 's1', query: 5 }, ALL_CAPS), 'bad-request');
  expectError(
    () => validateCommandParams('session.autocomplete', { sessionId: 's1', query: 'q'.repeat(257) }, ALL_CAPS),
    'bad-request',
  );
});

test('session.autocomplete accepts an optional include catalog list', () => {
  assert.deepEqual(validateCommandParams('session.autocomplete', { sessionId: 's1', include: [] }, ALL_CAPS), {
    sessionId: 's1',
    include: [],
  });
  assert.deepEqual(
    validateCommandParams('session.autocomplete', { sessionId: 's1', query: 'pl', include: ['commands'] }, ALL_CAPS),
    { sessionId: 's1', query: 'pl', include: ['commands'] },
  );
  // Unknown values are accepted and passed through for hosts to ignore.
  assert.deepEqual(
    validateCommandParams('session.autocomplete', { sessionId: 's1', include: ['commands', 'future'] }, ALL_CAPS),
    { sessionId: 's1', include: ['commands', 'future'] },
  );
  expectError(
    () => validateCommandParams('session.autocomplete', { sessionId: 's1', include: 'commands' }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.autocomplete', { sessionId: 's1', include: [5] }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.autocomplete', { sessionId: 's1', include: ['x'.repeat(65)] }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.autocomplete', { sessionId: 's1', include: new Array(9).fill('commands') }, ALL_CAPS),
    'bad-request',
  );
});

test('session.command validates the session, line and attachments', () => {
  assert.deepEqual(validateCommandParams('session.command', { sessionId: 's1', line: '/plan' }, ALL_CAPS), {
    sessionId: 's1',
    line: '/plan',
    attachments: [],
  });
  assert.deepEqual(
    validateCommandParams(
      'session.command',
      { sessionId: 's1', line: '/permission workspace-write', attachments: [{ uploadId: 'up_1' }], extra: 1 },
      ALL_CAPS,
    ),
    { sessionId: 's1', line: '/permission workspace-write', attachments: [{ uploadId: 'up_1' }] },
  );
  // The line is the complete user line: hosts trim and parse it themselves.
  assert.deepEqual(validateCommandParams('session.command', { sessionId: 's1', line: '  /compact  ' }, ALL_CAPS), {
    sessionId: 's1',
    line: '  /compact  ',
    attachments: [],
  });
  expectError(() => validateCommandParams('session.command', { sessionId: 's1' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.command', { sessionId: 's1', line: '' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.command', { sessionId: 's1', line: 5 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.command', {}, ALL_CAPS), 'bad-request');
  expectError(
    () => validateCommandParams('session.command', { sessionId: 's1', line: '/x', attachments: [{ nope: 1 }] }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.command', { sessionId: 's1', line: '/x', attachments: new Array(9).fill({ uploadId: 'u' }) }, ALL_CAPS),
    'bad-request',
  );
});

test('session.prompt validates text, attachments, edit and retry rules', () => {
  assert.deepEqual(validateCommandParams('session.prompt', { sessionId: 's1', text: 'Hello' }, ALL_CAPS), {
    sessionId: 's1',
    text: 'Hello',
    attachments: [],
  });
  assert.deepEqual(
    validateCommandParams(
      'session.prompt',
      { sessionId: 's1', text: '', attachments: [{ uploadId: 'up_1' }, { uploadId: 'up_2' }] },
      ALL_CAPS,
    ),
    { sessionId: 's1', text: '', attachments: [{ uploadId: 'up_1' }, { uploadId: 'up_2' }] },
  );
  assert.deepEqual(validateCommandParams('session.prompt', { sessionId: 's1', text: 'Hi', editOf: 'u1' }, ALL_CAPS), {
    sessionId: 's1',
    text: 'Hi',
    attachments: [],
    editOf: 'u1',
  });
  assert.deepEqual(validateCommandParams('session.prompt', { sessionId: 's1', retryOf: 'a1' }, ALL_CAPS), {
    sessionId: 's1',
    text: '',
    attachments: [],
    retryOf: 'a1',
  });
  expectError(() => validateCommandParams('session.prompt', { sessionId: 's1' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.prompt', { sessionId: 's1', text: '   ' }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', editOf: 'u1', retryOf: 'a1' }, ALL_CAPS), 'bad-request');
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', retryOf: 'a1' }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', attachments: [{ uploadId: 'u' }], retryOf: 'a1' }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', attachments: [{ nope: 1 }] }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', attachments: new Array(9).fill({ uploadId: 'u' }) }, ALL_CAPS),
    'bad-request',
  );
  expectError(() => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x'.repeat(200001) }, ALL_CAPS), 'bad-request');
  const noEdit = normalizeCapabilities({ ...ALL_CAPS, editMessage: false });
  expectError(() => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', editOf: 'u1' }, noEdit), 'not-supported');
  const noRetry = normalizeCapabilities({ ...ALL_CAPS, retryMessage: false });
  expectError(() => validateCommandParams('session.prompt', { sessionId: 's1', retryOf: 'a1' }, noRetry), 'not-supported');
});

test('session.prompt validates additive queue/steer delivery and capability gates', () => {
  assert.deepEqual(
    validateCommandParams('session.prompt', { sessionId: 's1', text: 'Later', delivery: 'queue' }, ALL_CAPS),
    { sessionId: 's1', text: 'Later', attachments: [], delivery: 'queue' },
  );
  assert.deepEqual(
    validateCommandParams('session.prompt', { sessionId: 's1', text: 'Now', delivery: 'steer' }, ALL_CAPS),
    { sessionId: 's1', text: 'Now', attachments: [], delivery: 'steer' },
  );
  assert.equal('delivery' in validateCommandParams('session.prompt', { sessionId: 's1', text: 'Legacy' }, ALL_CAPS), false);

  for (const delivery of ['', 'followUp', 'QUEUE', null, 5, true, []]) {
    expectError(
      () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', delivery }, ALL_CAPS),
      'bad-request',
    );
  }
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', editOf: 'u1', delivery: 'queue' }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', retryOf: 'a1', delivery: 'steer' }, ALL_CAPS),
    'bad-request',
  );

  // Delivery + edit/retry is rejected as a request-shape error before the
  // edit/retry capability gate.
  const noEdit = normalizeCapabilities({ ...ALL_CAPS, editMessage: false });
  assert.throws(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', editOf: 'u1', delivery: 'queue' }, noEdit),
    (error) =>
      error instanceof HostError &&
      error.code === 'bad-request' &&
      error.message === 'params.delivery is not allowed together with params.editOf or params.retryOf',
  );

  const noQueue = normalizeCapabilities({ ...ALL_CAPS, queue: false });
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', delivery: 'queue' }, noQueue),
    'not-supported',
  );
  assert.throws(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', delivery: 'queue' }, noQueue),
    (error) => error.message === 'Not supported yet: queueing messages.',
  );
  // Steer remains available when only queue is disabled.
  assert.equal(
    validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', delivery: 'steer' }, noQueue).delivery,
    'steer',
  );

  const noSteer = normalizeCapabilities({ ...ALL_CAPS, steer: false });
  expectError(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', delivery: 'steer' }, noSteer),
    'not-supported',
  );
  assert.throws(
    () => validateCommandParams('session.prompt', { sessionId: 's1', text: 'x', delivery: 'steer' }, noSteer),
    (error) => error.message === 'Not supported yet: steering the running reply.',
  );
});

test('workspace.browse and workspace.list validation', () => {
  assert.deepEqual(validateCommandParams('workspace.list', undefined, ALL_CAPS), {});
  assert.deepEqual(validateCommandParams('workspace.browse', {}, ALL_CAPS), {});
  assert.deepEqual(validateCommandParams('workspace.browse', { path: '/home/me' }, ALL_CAPS), { path: '/home/me' });
  expectError(() => validateCommandParams('workspace.browse', { path: 5 }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('workspace.browse', { path: '' }, ALL_CAPS), 'bad-request');
});

test('interactions.answer validates the generic answer shape', () => {
  assert.deepEqual(
    validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { optionId: 'yes' } }, ALL_CAPS),
    { sessionId: 's1', interactionId: 'i1', answer: { optionId: 'yes' } },
  );
  assert.deepEqual(
    validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { text: '' } }, ALL_CAPS),
    { sessionId: 's1', interactionId: 'i1', answer: { text: '' } },
  );
  assert.deepEqual(
    validateCommandParams(
      'interactions.answer',
      { sessionId: 's1', interactionId: 'i1', answer: { answers: [{ questionId: 'q1', optionId: 'yes' }, { questionId: 'q2', text: 'ok' }] } },
      ALL_CAPS,
    ),
    {
      sessionId: 's1',
      interactionId: 'i1',
      answer: { answers: [{ questionId: 'q1', optionId: 'yes' }, { questionId: 'q2', text: 'ok' }] },
    },
  );
  expectError(() => validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: {} }, ALL_CAPS), 'bad-request');
  expectError(() => validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1' }, ALL_CAPS), 'bad-request');
  expectError(
    () => validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { answers: [] } }, ALL_CAPS),
    'bad-request',
  );
  expectError(
    () => validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { answers: [{ questionId: 'q1' }] } }, ALL_CAPS),
    'bad-request',
  );
  expectError(() => validateCommandParams('interactions.answer', { sessionId: 's1', interactionId: 'i1', answer: { optionId: 1 } }, ALL_CAPS), 'bad-request');
});

test('alerts.watch defaults to enabled and validates the flag', () => {
  assert.deepEqual(validateCommandParams('alerts.watch', {}, ALL_CAPS), { enabled: true });
  assert.deepEqual(validateCommandParams('alerts.watch', { enabled: false }, ALL_CAPS), { enabled: false });
  assert.deepEqual(validateCommandParams('alerts.watch', { enabled: true }, ALL_CAPS), { enabled: true });
  expectError(() => validateCommandParams('alerts.watch', { enabled: 'yes' }, ALL_CAPS), 'bad-request');
});
