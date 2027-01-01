import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildTeamState,
  isRootSessionHeader,
  teamStateKey,
} from '../src/team-state.js';

test('buildTeamState maps the DSH agentTeam projection and subagentCatalog roster', () => {
  const team = buildTeamState({
    sessionId: 'root-1',
    updatedAt: 1800,
    agentTeam: {
      enabled: true,
      failure: 'persisted Agent Teams record was invalid; retained the last valid board',
      tasks: [
        {
          id: 'task-1',
          revision: 2,
          subject: 'Implement host migration',
          description: 'DSH 0.4 services and protocol',
          status: 'in_progress',
          ownerId: 'child-1',
          ownerName: 'reviewer/checker',
          blockedBy: ['task-0'],
          writeScopes: ['hosts/dsh'],
          ready: false,
          writeScopeWarnings: ['scope overlaps task-0'],
        },
        { id: 'task-2', revision: 1, subject: 'Deleted', description: '', status: 'deleted', blockedBy: [], writeScopes: [] },
        {
          id: 'task-3',
          revision: 1,
          subject: 'Pending',
          description: '',
          status: 'pending',
          blockedBy: [],
          writeScopes: [],
          ready: true,
          writeScopeWarnings: [],
        },
      ],
    },
    subagentCatalog: [
      { id: 'child-1', createdAt: 1, mode: 'continuable', label: 'Review the patch', name: 'reviewer/checker' },
      { id: 'child-2', createdAt: 2, mode: 'one-shot', label: 'Research the docs' },
      { id: 'child-1', createdAt: 3, mode: 'continuable', label: 'duplicate id', name: 'duplicate' },
      { id: '', createdAt: 4, mode: 'one-shot' },
    ],
  });
  assert.deepEqual(team, {
    enabled: true,
    tasks: [
      {
        id: 'task-1',
        revision: 2,
        subject: 'Implement host migration',
        description: 'DSH 0.4 services and protocol',
        status: 'in_progress',
        owner: 'reviewer/checker',
        ownerId: 'child-1',
        blockedBy: ['task-0'],
        writeScopes: ['hosts/dsh'],
        ready: false,
        warnings: ['scope overlaps task-0'],
      },
      {
        id: 'task-3',
        revision: 1,
        subject: 'Pending',
        description: '',
        status: 'pending',
        blockedBy: [],
        writeScopes: [],
        ready: true,
        warnings: [],
      },
    ],
    members: [
      { id: 'child-1', name: 'reviewer/checker', role: 'Review the patch' },
      { id: 'child-2', name: 'Research the docs' },
    ],
    failure: 'persisted Agent Teams record was invalid; retained the last valid board',
    teamId: 'root-1',
    updatedAt: 1800,
  });
});

test('buildTeamState keeps an empty disabled board and omits unavailable data', () => {
  assert.deepEqual(buildTeamState({ sessionId: 'root-2', agentTeam: { enabled: false, tasks: [] }, subagentCatalog: [] }), {
    enabled: false,
    tasks: [],
    teamId: 'root-2',
  });
  // No readable projection -> no TeamState at all (child sessions, old hosts).
  assert.equal(buildTeamState({ sessionId: 'root-2', agentTeam: undefined }), null);
  assert.equal(buildTeamState({ sessionId: 'root-2', agentTeam: { enabled: true } }), null);
  assert.equal(buildTeamState({ sessionId: 'root-2', agentTeam: { enabled: 'yes', tasks: [] } }), null);
  assert.equal(buildTeamState(), null);

  // An optional live member status provider is honored when valid.
  const withStatus = buildTeamState({
    sessionId: 'root-3',
    agentTeam: { enabled: true, tasks: [] },
    subagentCatalog: [{ id: 'c1', name: 'worker', mode: 'continuable', label: 'Work' }],
    memberStatus: (id) => (id === 'c1' ? 'running' : undefined),
  });
  assert.deepEqual(withStatus.members, [{ id: 'c1', name: 'worker', role: 'Work', status: 'running' }]);

  // Historical tasks keep owner id when no owner name exists; unknown revisions are dropped.
  const historical = buildTeamState({
    sessionId: 'root-4',
    agentTeam: {
      enabled: true,
      tasks: [
        { id: 'task-9', revision: 'two', subject: '', description: 7, status: 'completed', ownerId: 'old-child', blockedBy: 'bad', writeScopes: [1], ready: 'no', writeScopeWarnings: 'x' },
        'not-a-task',
      ],
    },
  });
  assert.deepEqual(historical, {
    enabled: true,
    tasks: [
      {
        id: 'task-9',
        subject: '',
        status: 'completed',
        owner: 'old-child',
        ownerId: 'old-child',
        blockedBy: [],
        writeScopes: [],
        warnings: [],
      },
    ],
    teamId: 'root-4',
  });
});

test('teamStateKey changes with wire state and root headers exclude children', () => {
  const a = buildTeamState({ sessionId: 'root', agentTeam: { enabled: true, tasks: [] } });
  const b = buildTeamState({ sessionId: 'root', agentTeam: { enabled: false, tasks: [] } });
  assert.notEqual(teamStateKey(a), teamStateKey(b));
  assert.equal(teamStateKey(a), teamStateKey(buildTeamState({ sessionId: 'root', agentTeam: { enabled: true, tasks: [] } })));

  assert.equal(isRootSessionHeader({ id: 's1', cwd: '/x' }), true);
  assert.equal(isRootSessionHeader({ id: 's2', cwd: '/x', origin: 'subagent' }), false);
  assert.equal(isRootSessionHeader({ id: 's3', cwd: '/x', parentSession: 's1' }), false);
  assert.equal(isRootSessionHeader({ id: 's4', cwd: '/x', parentSession: null }), true);
  assert.equal(isRootSessionHeader(undefined), false);
});
