import test from 'node:test';
import assert from 'node:assert/strict';
import { connectWs, createDshFixture, login, startDshTestHost } from '../test-support/fixtures.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function openClient(server, t) {
  const auth = await login(server.baseUrl, server.pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(server.wsUrl, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  return { client, hello };
}

const TEAM_STATE = {
  enabled: true,
  tasks: [
    {
      id: 'task-1',
      revision: 1,
      subject: 'Ship the host migration',
      description: 'Read-only phone board',
      status: 'in_progress',
      owner: 'reviewer',
      ownerId: 'child-1',
      blockedBy: [],
      writeScopes: ['hosts/dsh'],
      ready: true,
      warnings: [],
    },
  ],
  members: [{ id: 'child-1', name: 'reviewer', role: 'Review the patch', status: 'running' }],
  teamId: 's1',
  updatedAt: 2000,
};

test('DSH 0.4 sessions.open includes root Team state only when the host has it', async (t) => {
  const fixture = await createDshFixture();
  fixture.setTeamState('s1', TEAM_STATE);
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.agentTeams, true);

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.deepEqual(opened.team, TEAM_STATE);

  // Sessions without a TeamState omit the field (never an explicit null).
  const plain = await client.request('sessions.open', { sessionId: 's2' });
  assert.equal('team' in plain, false);
});

test('DSH 0.4 team capability can be disabled by configuration and omits team data', async (t) => {
  const fixture = await createDshFixture();
  fixture.setTeamState('s1', TEAM_STATE);
  const server = await startDshTestHost({ fixture, config: { capabilities: { agentTeams: false } } });
  t.after(() => server.close());
  const { client, hello } = await openClient(server, t);
  assert.equal(hello.capabilities.agentTeams, false);
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal('team' in opened, false);
});

test('DSH 0.4 team events replace state for opened Sessions and are not alert-worthy', async (t) => {
  const fixture = await createDshFixture();
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const alertsLogin = await login(server.baseUrl, server.pin);
  const alertClient = await connectWs(server.wsUrl, alertsLogin.cookie);
  t.after(() => alertClient.close());
  await alertClient.waitFor((message) => message.type === 'hello');
  await alertClient.request('alerts.watch', { enabled: true });

  const opened = await client.request('sessions.open', { sessionId: 's1' });
  assert.equal('team' in opened, false);

  fixture.setTeamState('s1', TEAM_STATE);
  fixture.emit('s1', 'team/mode', { enabled: true });
  const event = await client.waitFor((message) => message.type === 'team');
  assert.equal(event.sessionId, 's1');
  assert.deepEqual(event.team, TEAM_STATE);

  // A repeated event with no wire-state change does not publish again.
  fixture.emit('s1', 'team/task', { version: 2, teamId: 's1', task: { id: 'task-1', revision: 1, subject: 'x', description: '', status: 'in_progress', blockedBy: [], writeScopes: [] } });
  await sleep(60);
  assert.equal(client.allMessages().filter((message) => message.type === 'team').length, 1);

  // An alert-only connection that did not open the Session receives no team event.
  await sleep(40);
  assert.equal(alertClient.allMessages().some((message) => message.type === 'team'), false);

  // A changed board publishes a full replacement.
  const changed = { ...TEAM_STATE, enabled: false, tasks: [] };
  fixture.setTeamState('s1', changed);
  fixture.emit('s1', 'team/mode', { enabled: false });
  const second = await client.waitFor((message) => message.type === 'team');
  assert.deepEqual(second.team, changed);
});

test('DSH 0.4 tool results carry attachments, bounded output and error.reason on the wire', async (t) => {
  const fixture = await createDshFixture();
  fixture.emit('s1', 'tool/call', { turn: 1, step: 1, callId: 'call_att', name: 'document_render', arguments: '{}' });
  fixture.appendToolResult('s1', {
    turn: 1,
    step: 1,
    callId: 'call_att',
    content: [
      { type: 'text', text: 'rendered' },
      { type: 'image', attachment: { attachmentId: 'sha256:img', mediaType: 'image/png', bytes: 44, name: 'page.png' } },
    ],
  });
  fixture.emit('s1', 'tool/call', { turn: 1, step: 1, callId: 'call_err', name: 'read', arguments: '{}' });
  fixture.emit('s1', 'tool/result', {
    turn: 1,
    step: 1,
    message: { id: 'tr_err', role: 'tool', toolCallId: 'call_err', isError: true, content: [] },
    error: { name: 'FsError', code: 'ENOENT', reason: 'That file does not exist.' },
  });
  const server = await startDshTestHost({ fixture });
  t.after(() => server.close());
  const { client } = await openClient(server, t);
  const opened = await client.request('sessions.open', { sessionId: 's1' });
  const render = opened.transcript.items.find((item) => item.id === 'tool_call_att');
  assert.equal(render.tool.output, 'rendered');
  assert.deepEqual(render.tool.attachments, [
    { id: 'sha256:img', name: 'page.png', mime: 'image/png', size: 44, kind: 'image' },
  ]);
  assert.equal(render.text, 'rendered');
  const failed = opened.transcript.items.find((item) => item.id === 'tool_call_err');
  assert.equal(failed.tool.status, 'error');
  assert.equal(failed.tool.output, 'That file does not exist.');
  assert.equal(failed.text, 'That file does not exist.');
});
