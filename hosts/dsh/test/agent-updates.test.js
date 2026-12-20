import test from 'node:test';
import assert from 'node:assert/strict';
import {
  AgentUpdates,
  contentText,
  firstLine,
  normalizeAgentTeamsTaskStatus,
  parseAgentTeamsCreate,
  parseAgentTeamsLabel,
  parseAgentTeamsMessage,
  settlementStatus,
} from '../src/agent-updates.js';

test('agent update text helpers keep paragraphs, bound summaries and parse labels', () => {
  assert.equal(contentText([{ type: 'text', text: 'one' }, { type: 'text', text: 'two' }, { type: 'image' }]), 'one\ntwo');
  assert.equal(contentText('not-an-array'), '');
  assert.equal(firstLine('\n  hello   world  \nsecond'), 'hello world');
  assert.equal(firstLine('x'.repeat(250)).length, 200);
  assert.match(firstLine('x'.repeat(250)), /…$/);
  assert.equal(firstLine(''), '');

  assert.deepEqual(parseAgentTeamsLabel('agent-teams:sample-team:host'), {
    teamId: 'sample-team',
    memberName: 'host',
  });
  assert.deepEqual(parseAgentTeamsLabel('agent-teams:team:with:colon:name'), {
    teamId: 'team:with:colon',
    memberName: 'name',
  });
  assert.equal(parseAgentTeamsLabel('Research the docs'), undefined);
  assert.equal(parseAgentTeamsLabel('agent-teams:missing-member:'), undefined);
  assert.equal(parseAgentTeamsLabel('agent-teams::member'), undefined);
  assert.equal(parseAgentTeamsLabel(undefined), undefined);
});

test('Agent Teams task statuses map to the normalized update status vocabulary', () => {
  assert.deepEqual(normalizeAgentTeamsTaskStatus('pending'), { status: 'pending', statusLabel: 'Pending' });
  assert.deepEqual(normalizeAgentTeamsTaskStatus('claimed'), { status: 'running', statusLabel: 'Claimed' });
  assert.deepEqual(normalizeAgentTeamsTaskStatus('in_progress'), { status: 'running', statusLabel: 'In progress' });
  assert.deepEqual(normalizeAgentTeamsTaskStatus('completed'), { status: 'completed', statusLabel: 'Completed' });
  assert.deepEqual(normalizeAgentTeamsTaskStatus('failed'), { status: 'failed', statusLabel: 'Failed' });
  assert.deepEqual(normalizeAgentTeamsTaskStatus('cancelled'), { status: 'cancelled', statusLabel: 'Cancelled' });
  assert.equal(normalizeAgentTeamsTaskStatus('unknown-state'), undefined);
  assert.equal(normalizeAgentTeamsTaskStatus(''), undefined);
  assert.equal(normalizeAgentTeamsTaskStatus(7), undefined);
});

test('Agent Teams message parsing covers member reports, receipts and control notices', () => {
  const report = parseAgentTeamsMessage(
    'AgentTeams message from member host:\n\n[Source task t1, attempt_id att-1, status=completed]\nt1 completed (attempt 1).\n\nDelivered sandbox policy.',
  );
  assert.deepEqual(report, {
    kind: 'member',
    memberName: 'host',
    task: { id: 't1', attemptId: 'att-1', status: 'completed' },
    body: 't1 completed (attempt 1).\n\nDelivered sandbox policy.',
    summary: 't1 completed (attempt 1).',
  });

  // Recipient form without "member" and without a trailing task status.
  const relay = parseAgentTeamsMessage('AgentTeams message from android for task t2, attempt_id att-2:\n\nDone.');
  assert.equal(relay.kind, 'member');
  assert.equal(relay.memberName, 'android');
  assert.equal(relay.task, undefined);
  assert.equal(relay.summary, 'Done.');

  // A mailbox receipt prefix is skipped for parsing; the raw text stays the body.
  const receipt = parseAgentTeamsMessage(
    'AgentTeams inbox receipt: {"teamId":"agentlan","recipient":"lead","ids":["m1"]}\n\nAgentTeams message from member qa:\n\nTests passed.',
  );
  assert.equal(receipt.kind, 'member');
  assert.equal(receipt.memberName, 'qa');
  assert.equal(receipt.summary, 'Tests passed.');

  const approval = parseAgentTeamsMessage(
    'The user approved the staged AgentTeams plan "sample-team" from the pre-run review UI.\nApproval has committed.',
  );
  assert.equal(approval.kind, 'planApproved');
  assert.equal(approval.teamName, 'sample-team');
  assert.equal(approval.summary, 'The user approved the staged AgentTeams plan "sample-team" from the pre-run review UI.');

  const notice = parseAgentTeamsMessage('Something else from AgentTeams.\nSecond line.');
  assert.equal(notice.kind, 'notice');
  assert.equal(notice.summary, 'Something else from AgentTeams.');
});

test('subagent settlement status uses only the runtime summary', () => {
  assert.deepEqual(settlementStatus('Background subagent x finished and will do no further work unless you send it more.'), {
    status: 'completed',
    statusLabel: 'Completed',
  });
  assert.deepEqual(settlementStatus('Background subagent x failed before it finished.'), {
    status: 'failed',
    statusLabel: 'Failed',
  });
  assert.deepEqual(settlementStatus('Background subagent x was stopped before it finished.'), {
    status: 'stopped',
    statusLabel: 'Stopped',
  });
  assert.equal(settlementStatus('Background subagent x is thinking'), undefined);
  // A closing message with the word "failed" never reclassifies a finished child.
  assert.deepEqual(settlementStatus('', 'finished'), { status: 'completed', statusLabel: 'Completed' });
});

test('agent_teams_create metadata extracts the team card, members and plan tasks', () => {
  const input = {
    name: 'sample-team',
    description: 'Build AgentLAN v1.3 with collapsed agent and team updates.',
    plan: {
      members: [{ name: 'host', role: 'Host engineer' }, { name: 'android', role: 'Android engineer' }],
      tasks: [{ id: 'host-agent-team-updates', subject: 'Expose agent updates', assignee: 'host' }],
    },
  };
  const meta = {
    team_id: 'sample-team',
    team_name: 'sample-team',
    captain_session_id: 'sess',
    phase: 'staged',
    members: [{ id: '', name: 'host', role: '', status: 'idle' }, { name: 'android', role: 'Android engineer', status: 'idle' }],
  };
  const parsed = parseAgentTeamsCreate(input, meta);
  assert.deepEqual(parsed, {
    teamId: 'sample-team',
    teamName: 'sample-team',
    phase: 'staged',
    description: 'Build AgentLAN v1.3 with collapsed agent and team updates.',
    members: [
      { name: 'host', role: 'Host engineer', status: 'idle' },
      { name: 'android', role: 'Android engineer', status: 'idle' },
    ],
    tasks: [{ id: 'host-agent-team-updates', subject: 'Expose agent updates', assignee: 'host' }],
  });

  // Running teams without plan arguments still yield meta members and name.
  const running = parseAgentTeamsCreate(undefined, {
    team_id: 'auto',
    team_name: 'Auto Team',
    phase: 'running',
    members: [{ id: 'child-1', name: 'dev', role: 'Developer', status: 'working' }],
  });
  assert.deepEqual(running, {
    teamId: 'auto',
    teamName: 'Auto Team',
    phase: 'running',
    description: undefined,
    members: [{ id: 'child-1', name: 'dev', role: 'Developer', status: 'working' }],
    tasks: [],
  });
  // Missing/blank identity or a non-object meta is not a team card.
  assert.equal(parseAgentTeamsCreate(input, undefined), undefined);
  assert.equal(parseAgentTeamsCreate(input, { team_id: '   ' }), undefined);
  assert.equal(parseAgentTeamsCreate(input, 'nope'), undefined);
});

test('AgentUpdates prefers the current team child for a member name', () => {
  const tracker = new AgentUpdates();
  assert.equal(tracker.recordCatalog({ data: { childId: 'old-child', label: 'agent-teams:old-team:host', childCreatedAt: 10 } }), true);
  assert.equal(tracker.recordCatalog({ data: { childId: 'new-child', label: 'agent-teams:new-team:host', childCreatedAt: 20 } }), true);
  assert.equal(tracker.recordCatalog({ data: { label: 'missing id' } }), false);

  assert.deepEqual(tracker.childForMember('host', 'new-team'), {
    sessionId: 'new-child',
    label: 'agent-teams:new-team:host',
    teamId: 'new-team',
    memberName: 'host',
    createdAt: 20,
  });
  // Without a team match the most recent same-name child is used.
  assert.equal(tracker.childForMember('host', 'unrelated').sessionId, 'new-child');
  assert.equal(tracker.childForMember('nobody', 'new-team'), undefined);
  assert.equal(tracker.childOf('missing'), undefined);
});
