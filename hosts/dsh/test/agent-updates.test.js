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
  settlementForStopReason,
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

test('DSH 0.4 stopReason settlement titles and status pairs follow DSH web', () => {
  assert.deepEqual(settlementForStopReason('completed'), {
    title: 'Subagent run completed',
    status: 'completed',
    statusLabel: 'Completed',
  });
  assert.deepEqual(settlementForStopReason('aborted'), {
    title: 'Subagent run stopped',
    status: 'stopped',
    statusLabel: 'Stopped',
  });
  assert.deepEqual(settlementForStopReason('error'), {
    title: 'Subagent run failed',
    status: 'failed',
    statusLabel: 'Failed',
  });
  assert.deepEqual(settlementForStopReason('max-tokens'), {
    title: 'Subagent reached the token limit',
    status: 'stopped',
    statusLabel: 'Out of room',
  });
  assert.deepEqual(settlementForStopReason('refusal'), {
    title: 'Subagent declined the task',
    status: 'stopped',
    statusLabel: 'Declined',
  });
  assert.deepEqual(settlementForStopReason('some-future-reason'), { title: 'Subagent run ended unexpectedly' });
  assert.equal(settlementForStopReason(undefined), undefined);
  assert.equal(settlementForStopReason(''), undefined);
});

test('DSH 0.4 catalog v3 names, relay messages and team-aware grouping', () => {
  const tracker = new AgentUpdates({
    teamEnabled: () => true,
    rootSessionId: 'root-1',
  });
  assert.equal(
    tracker.recordCatalog({ data: { version: 3, childId: 'child-a', label: 'Review the patch', name: 'reviewer', childCreatedAt: 10 } }),
    true,
  );
  assert.equal(tracker.childOf('child-a').name, 'reviewer');

  const relay = tracker.userMessageUpdate(
    {
      type: 'user/message',
      seq: 21,
      time: 5000,
      data: {
        id: 'm1',
        role: 'user',
        source: { kind: 'agent-message', form: 'relay', senderSessionId: 'child-a' },
        content: [{ type: 'text', text: 'Agent reviewer sent a message: \n\nPlease check the diff.\nSecond line.' }],
      },
    },
    { turn: 3 },
  );
  assert.equal(relay.agentUpdate.family, 'agentTeam');
  assert.equal(relay.agentUpdate.type, 'agentMessage');
  assert.equal(relay.agentUpdate.title, 'Task message received');
  assert.equal(relay.agentUpdate.label, 'reviewer');
  assert.equal(relay.agentUpdate.summary, 'Please check the diff.');
  assert.deepEqual(relay.agentUpdate.actor, { name: 'reviewer', sessionId: 'child-a' });
  assert.equal(relay.agentUpdate.groupId, 'team:root-1');
  assert.equal(relay.agentUpdate.turn, 3);
  assert.equal(relay.agentUpdate.order, 21);
  assert.equal(relay.agentUpdate.startedAt, 10);
  assert.match(relay.text, /Agent reviewer sent a message:/);

  // Relay without a catalog entry still obtains the sender name from the prefix.
  const unknown = tracker.userMessageUpdate(
    {
      type: 'user/message',
      seq: 22,
      time: 6000,
      data: {
        id: 'm2',
        role: 'user',
        source: { kind: 'agent-message', form: 'relay', senderSessionId: 'child-unknown' },
        content: [{ type: 'text', text: 'Agent scout sent a message: \n\nFound three candidates.' }],
      },
    },
    { turn: 3 },
  );
  assert.equal(unknown.agentUpdate.label, 'scout');
  assert.equal(unknown.agentUpdate.summary, 'Found three candidates.');
  assert.equal(unknown.agentUpdate.groupId, 'team:root-1');

  const settled = tracker.userMessageUpdate(
    {
      type: 'user/message',
      seq: 23,
      time: 7000,
      data: {
        id: 'm3',
        role: 'user',
        source: {
          kind: 'subagent-settled',
          form: 'notice',
          summary: 'Background subagent reviewer failed before it finished.',
          stopReason: 'error',
          senderSessionId: 'child-a',
        },
        content: [{ type: 'text', text: 'Background subagent reviewer failed before it finished.\nIt left no closing message.' }],
      },
    },
    { turn: 3 },
  );
  assert.equal(settled.agentUpdate.family, 'agentTeam');
  assert.equal(settled.agentUpdate.type, 'subagentSettled');
  assert.equal(settled.agentUpdate.title, 'Subagent run failed');
  assert.equal(settled.agentUpdate.label, 'reviewer');
  assert.equal(settled.agentUpdate.status, 'failed');
  assert.equal(settled.agentUpdate.statusLabel, 'Failed');
  assert.equal(settled.agentUpdate.groupId, 'team:root-1');

  const unknownReason = tracker.userMessageUpdate(
    {
      type: 'user/message',
      seq: 24,
      time: 8000,
      data: {
        id: 'm4',
        role: 'user',
        source: { kind: 'subagent-settled', form: 'notice', summary: 'Background subagent ended.', stopReason: 'future-reason', senderSessionId: 'child-a' },
        content: [{ type: 'text', text: 'Background subagent ended.' }],
      },
    },
    { turn: 3 },
  );
  assert.equal(unknownReason.agentUpdate.title, 'Subagent run ended unexpectedly');
  assert.equal('status' in unknownReason.agentUpdate, false);
  assert.equal('statusLabel' in unknownReason.agentUpdate, false);

  // Team mode off keeps the subagent family/grouping but still uses catalog names.
  const off = new AgentUpdates({ teamEnabled: () => false });
  off.recordCatalog({ data: { version: 3, childId: 'child-a', label: 'Review the patch', name: 'reviewer', childCreatedAt: 10 } });
  const settledOff = off.userMessageUpdate(
    {
      type: 'user/message',
      seq: 25,
      time: 9000,
      data: {
        id: 'm5',
        role: 'user',
        source: { kind: 'subagent-settled', form: 'notice', stopReason: 'completed', senderSessionId: 'child-a' },
        content: [{ type: 'text', text: 'Background subagent reviewer finished.' }],
      },
    },
    { turn: 3 },
  );
  assert.equal(settledOff.agentUpdate.family, 'subagent');
  assert.equal(settledOff.agentUpdate.label, 'reviewer');
  assert.equal(settledOff.agentUpdate.groupId, 'subagent:child-a');
  assert.equal(settledOff.agentUpdate.title, 'Subagent run completed');
});
