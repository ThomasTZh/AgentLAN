import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile, stat, symlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { HostError } from '../../shared/src/index.js';
import { createCordisServices, mapDshError } from '../src/cordis-services.js';
import { createFakeDshCordis } from '../test-support/cordis-fixture.js';

function remoteError(code, message = 'dsh failure', name = 'RemoteError') {
  const error = new Error(message);
  error.name = name;
  error.code = code;
  return error;
}

test('mapDshError translates DSH failures and leaves unexpected errors alone', () => {
  assert.equal(mapDshError(remoteError('session/not-found')).code, 'not-found');
  assert.equal(mapDshError(remoteError('subagent/not-found')).code, 'not-found');
  assert.equal(mapDshError(remoteError('workspace/not-found')).code, 'not-found');
  assert.equal(mapDshError(remoteError('session/agent-busy')).code, 'busy');
  assert.equal(mapDshError(remoteError('session/writer-held')).code, 'busy');
  assert.equal(mapDshError(remoteError('workspace/session-active')).code, 'busy');
  const missingFolder = mapDshError(remoteError('directory-picker/unreadable', 'cannot list /x: ENOENT: no such file'));
  assert.equal(missingFolder.code, 'not-found');
  const unreadable = mapDshError(remoteError('directory-picker/unreadable', 'cannot list /x: EACCES: denied'));
  assert.equal(unreadable.code, 'workspace-invalid');
  assert.equal(mapDshError(remoteError('gateway/bad-request', 'bad payload')).code, 'bad-request');
  assert.equal(mapDshError(remoteError('gateway/bad-request', 'bad payload')).message, 'bad payload');
  assert.equal(mapDshError(remoteError('gateway/internal', 'internal detail')).message, 'The DSH host could not complete that request.');
  assert.equal(mapDshError(remoteError('agent-preset/not-found', 'preset missing')).code, 'bad-request');
  assert.equal(mapDshError(remoteError('session/model-unavailable', 'Select an available model before sending a message.')).message, 'Select an available model before sending a message.');
  assert.equal(mapDshError(remoteError('some/unmapped', 'wording')).code, 'bad-request');

  const unknownSession = new Error('not known');
  unknownSession.name = 'WorkspaceUnknownSessionError';
  assert.equal(mapDshError(unknownSession).code, 'not-found');
  const archivedPin = new Error('archived');
  archivedPin.name = 'WorkspaceArchivedSessionPinError';
  assert.equal(mapDshError(archivedPin).code, 'bad-request');
  const active = new Error('running');
  active.name = 'WorkspaceActiveSessionError';
  assert.equal(mapDshError(active).code, 'busy');

  const already = new HostError('not-supported', 'already mapped');
  assert.equal(mapDshError(already), already);
  const plain = new Error('unexpected bug');
  assert.equal(mapDshError(plain), plain);
});

test('listSessions maps DSH session summaries, workspace flags, titles and selection', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  assert.deepEqual(services.available, {
    rename: true,
    workspace: true,
    browse: true,
    files: true,
    images: true,
    uploads: true,
    search: true,
    interactions: true,
    sandbox: true,
    autocomplete: true,
    hostCommands: true,
    agentTeams: true,
  });

  fixture.archivedSessions.push('dsh_s1');
  fixture.pinnedSessions.push('dsh_s2');
  const rows = await services.listSessions();
  // Subagent session dsh_sub is excluded; newest updatedAt first.
  assert.deepEqual(rows.map((row) => row.sessionId), ['dsh_s2', 'dsh_s1']);
  const cold = rows[0];
  assert.equal(cold.title, 'Cold chat'); // from readTitleSnapshots fallback
  assert.equal(cold.workspacePath, fixture.projectB);
  assert.equal(cold.workspaceTitle, 'proj-b');
  assert.equal(cold.createdAt, fixture.baseTime + 1000); // from sessionQuery header
  assert.equal(cold.pinned, true);
  assert.equal(cold.archived, false);
  assert.equal(cold.selectedModel.model, 'deepseek-pro');
  assert.equal(cold.selectedModel.reasoningEffort, 'high');
  // Cold rows resolve their policy from the `permissions` projection hint.
  assert.deepEqual(cold.sandbox, {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: fixture.projectB,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    editable: false,
  });

  const live = rows[1];
  assert.equal(live.title, 'DSH first chat'); // string title projection
  assert.equal(live.workspaceId, 'ws_1');
  assert.equal(live.workspacePath, fixture.projectA);
  assert.equal(live.workspaceTitle, 'proj-a');
  assert.equal(live.archived, true);
  assert.equal(live.pinned, false);
  assert.equal(live.running, false);
  assert.equal(live.selectedModel.model, 'deepseek-flash');
  assert.equal(live.sandbox.mode, 'workspace-write');
  assert.equal(live.sandbox.workspaceRoot, fixture.projectA);

  const found = await services.getSession('dsh_s1');
  assert.equal(found.sessionId, 'dsh_s1');
  assert.equal(await services.getSession('missing'), null);
  assert.equal(await services.getSession('dsh_sub'), null);

  // A running session reports running, and a new session is listed too.
  fixture.setRunning('dsh_s1', true);
  const running = (await services.listSessions()).find((row) => row.sessionId === 'dsh_s1');
  assert.equal(running.running, true);
});

test('sandbox policy reads DSH mode, approval and presets read-only for host and sessions', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  assert.equal(services.available.sandbox, true);

  assert.deepEqual(services.hostSandboxPolicy(), {
    mode: 'workspace-write',
    modeLabel: 'Workspace Write',
    workspaceRoot: fixture.home,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'workspace-write',
    presetLabel: 'Workspace Write',
    presets: [
      { id: 'read-only', label: 'Read Only' },
      { id: 'workspace-write', label: 'Workspace Write' },
      { id: 'danger-full-access', label: 'Full access' },
    ],
    editable: false,
  });

  // Live session: mode/approval/preset come from the attached DSH Session.
  fixture.appendEvent('dsh_s1', 'permission/preset', { preset: 'read-only' });
  fixture.appendEvent('dsh_s1', 'sandbox/mode', { mode: 'read-only' });
  fixture.appendEvent('dsh_s1', 'approval/policy', { policy: 'ask' });
  assert.deepEqual(services.sessionSandboxPolicy('dsh_s1'), {
    mode: 'read-only',
    modeLabel: 'Read Only',
    workspaceRoot: fixture.projectA,
    approval: 'ask',
    approvalLabel: 'Ask when approval is needed',
    preset: 'read-only',
    presetLabel: 'Read Only',
    editable: false,
  });
  const row = (await services.listSessions()).find((entry) => entry.sessionId === 'dsh_s1');
  assert.equal(row.sandbox.mode, 'read-only');
  assert.equal(row.sandbox.preset, 'read-only');

  // Knobs that match no configured preset derive `custom`.
  fixture.appendEvent('dsh_s1', 'approval/policy', { policy: 'never' });
  const custom = services.sessionSandboxPolicy('dsh_s1');
  assert.equal(custom.preset, 'custom');
  assert.equal(custom.presetLabel, 'Custom');
  assert.equal(custom.mode, 'read-only');
  assert.equal(custom.approval, 'never');

  // Cold session (no attached DSH Session): exact only from the durable events
  // that sessions.open supplies; without them the policy is unknown.
  fixture.detachAgent('dsh_s2');
  assert.equal(services.sessionSandboxPolicy('dsh_s2'), null);
  assert.equal(services.sessionSandboxPolicy('dsh_s2', { events: [], cwd: fixture.projectB }).preset, 'workspace-write');
  const cold = services.sessionSandboxPolicy('cold_custom', {
    cwd: fixture.projectB,
    events: [
      { type: 'permission/preset', data: { preset: 'workspace-write' } },
      { type: 'sandbox/mode', data: { mode: 'read-only' } },
      { type: 'approval/policy', data: { policy: 'never' } },
    ],
  });
  assert.deepEqual(cold, {
    mode: 'read-only',
    modeLabel: 'Read Only',
    workspaceRoot: fixture.projectB,
    approval: 'never',
    approvalLabel: 'Auto-reject approval requests',
    preset: 'custom',
    presetLabel: 'Custom',
    editable: false,
  });
  // A cold row whose knobs match no preset has only a `custom` hint: no mode
  // is derivable from the bundle table, so the row omits the policy until open.
  fixture.appendEvent('dsh_s2', 'permission/preset', { preset: 'workspace-write' });
  fixture.appendEvent('dsh_s2', 'sandbox/mode', { mode: 'read-only' });
  fixture.appendEvent('dsh_s2', 'approval/policy', { policy: 'never' });
  const coldRows = await services.listSessions();
  const coldRow = coldRows.find((entry) => entry.sessionId === 'dsh_s2');
  assert.equal(coldRow.sandbox, undefined, 'a cold custom row has no mode to report from its hint');

  // Deployment default changes flow into the host policy.
  fixture.setPermissionDefaults({ mode: 'read-only', approval: 'ask' });
  const host = services.hostSandboxPolicy();
  assert.equal(host.mode, 'read-only');
  assert.equal(host.preset, 'read-only');
  assert.equal(host.presetLabel, 'Read Only');
});

test('sandbox capability is unsupported when the DSH sandbox-policy service is absent', async (t) => {
  const fixture = await createFakeDshCordis({ omit: ['sandboxPolicy'] });
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  assert.equal(services.available.sandbox, false);
  assert.equal(services.hostSandboxPolicy(), null);
  assert.equal(services.sessionSandboxPolicy('dsh_s1'), null);
  const rows = await services.listSessions();
  assert.ok(rows.every((row) => !('sandbox' in row)));
});

test('session search, creation, history, prompts, stop and model commands map DSH controller calls', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads'), logger: { warn() {} } });

  const hits = await services.searchSessions('Hi from DSH');
  assert.deepEqual(hits.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.match(hits[0].snippet, /Hi from DSH/);
  assert.deepEqual(await services.searchSessions('not in any session'), []);

  const snapshot = await services.readSessionEvents('dsh_s1');
  assert.equal(snapshot.events.length, 6);
  assert.equal(snapshot.events[1].type, 'user/message');
  assert.equal(snapshot.header.id, 'dsh_s1');
  await assert.rejects(() => services.readSessionEvents('missing'), (error) => error instanceof HostError && error.code === 'not-found');

  const catalog = await services.modelCatalog();
  assert.equal(catalog.default.model, 'deepseek-flash');
  assert.equal(catalog.groups.length, 1);

  // Create in an existing DSH workspace, then apply a selection.
  const workspace = await services.resolveWorkspace(fixture.projectA);
  assert.equal(workspace.workspaceId, 'ws_1');
  const created = await services.createSession({ workspaceId: workspace.workspaceId, selection: { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'high' } });
  assert.match(created.sessionId, /^dsh_s_\d+$/);
  assert.equal(fixture.calls.create.at(-1).workspaceId, 'ws_1');
  assert.deepEqual(fixture.calls.sessionLocalSelections.at(-1), {
    sessionId: created.sessionId,
    selection: {
      provider: 'deepseek-official',
      model: 'deepseek-pro',
      reasoningEffort: 'high',
    },
  });
  assert.equal(fixture.calls.selectModel.length, 0, 'DSH 0.4 selection must not write the global default');
  const createdRow = (await services.listSessions()).find((row) => row.sessionId === created.sessionId);
  assert.equal(createdRow.title, '');
  assert.equal(createdRow.workspacePath, fixture.projectA);
  assert.equal(createdRow.selectedModel.model, 'deepseek-pro');

  const viaCwd = await services.createSession({ cwd: fixture.projectB });
  assert.equal(fixture.calls.create.at(-1).cwd, fixture.projectB);
  assert.equal(fixture.calls.create.at(-1).workspaceId, undefined);
  assert.match(viaCwd.sessionId, /^dsh_s_\d+$/);

  const selected = await services.selectModel({ sessionId: 'dsh_s1', provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'high' });
  assert.deepEqual(selected.selected, { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'high' });
  await assert.rejects(
    () => services.selectModel({ sessionId: 'dsh_s1', provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'ultra' }),
    (error) => error instanceof HostError && error.code === 'bad-request',
  );
  await assert.rejects(
    () => services.selectModel({ sessionId: 'missing', provider: 'deepseek-official', model: 'deepseek-flash' }),
    (error) => error instanceof HostError && error.code === 'not-found',
  );

  const result = await services.prompt('dsh_s1', { requestId: 'req_1', content: [{ type: 'text', text: 'Hello' }] });
  assert.deepEqual(result, { accepted: true });
  assert.deepEqual(fixture.calls.prompt.at(-1), { requestId: 'req_1', sessionId: 'dsh_s1', mode: 'queue', content: [{ type: 'text', text: 'Hello' }] });
  assert.deepEqual(
    await services.prompt('dsh_s1', { requestId: 'req_steer', mode: 'steer', content: [{ type: 'text', text: 'Steer now' }] }),
    { accepted: true },
  );
  assert.deepEqual(fixture.calls.prompt.at(-1), {
    requestId: 'req_steer',
    sessionId: 'dsh_s1',
    mode: 'steer',
    content: [{ type: 'text', text: 'Steer now' }],
  });
  await assert.rejects(
    () => services.prompt('missing', { requestId: 'req_2', content: [{ type: 'text', text: 'x' }] }),
    (error) => error instanceof HostError && error.code === 'not-found',
  );

  // Cancel only reports stopped when the DSH agent is running; pending inbox
  // input is discarded in both the idle and running cases.
  fixture.setPendingInput('dsh_s1', { nextTurn: ['queued later'], nextStep: ['steer now'] });
  assert.deepEqual(await services.cancel('dsh_s1'), { stopped: false });
  assert.deepEqual(fixture.inboxOf('dsh_s1'), { nextTurn: [], nextStep: [], hasPending: false });
  fixture.setRunning('dsh_s1', true);
  fixture.setPendingInput('dsh_s1', { nextTurn: ['queued later'] });
  assert.deepEqual(await services.cancel('dsh_s1'), { stopped: true });
  assert.deepEqual(fixture.inboxOf('dsh_s1'), { nextTurn: [], nextStep: [], hasPending: false });
  assert.equal(fixture.calls.cancel.at(-1), 'dsh_s1');
  assert.deepEqual(await services.cancel('missing'), { stopped: false });

  assert.deepEqual(await services.renameSession('dsh_s1', '  Renamed in DSH  '), { title: 'Renamed in DSH' });
  assert.equal(fixture.sessions.get('dsh_s1').title, 'Renamed in DSH');
  await assert.rejects(() => services.renameSession('dsh_s1', '   '), (error) => error instanceof HostError && error.code === 'bad-request');
  await assert.rejects(() => services.renameSession('missing', 'x'), (error) => error instanceof HostError && error.code === 'not-found');
});

test('session-local model selection avoids the saved default and profile rewrite', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  fixture.enableSessionLocalSelection();
  const services = createCordisServices(fixture.ctx, {
    uploadsDir: path.join(fixture.home, 'uploads'),
    logger: { warn() {} },
  });

  const selected = await services.selectModel({
    sessionId: 'dsh_s1',
    provider: 'deepseek-official',
    model: 'deepseek-pro',
    reasoningEffort: 'high',
  });
  assert.deepEqual(selected.selected, {
    provider: 'deepseek-official',
    model: 'deepseek-pro',
    reasoningEffort: 'high',
  });
  assert.equal(fixture.calls.selectModel.length, 0, 'controller.selectModel must not rewrite the global default');
  assert.equal(fixture.calls.agentDefaultSaves, 0, 'the saved agentDefaultModel must not be written');
  assert.deepEqual(fixture.calls.sessionLocalSelections.at(-1), {
    sessionId: 'dsh_s1',
    selection: { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'high' },
  });
  const listed = await services.listSessions();
  const row = listed.find((entry) => entry.sessionId === 'dsh_s1');
  assert.equal(row.selectedModel.model, 'deepseek-pro');
  assert.equal(row.selectedModel.reasoningEffort, 'high');

  // The LLM registry still validates the pair before installing it.
  await assert.rejects(
    () => services.selectModel({
      sessionId: 'dsh_s1',
      provider: 'deepseek-official',
      model: 'deepseek-flash',
      reasoningEffort: 'ultra',
    }),
    (error) => error instanceof HostError && error.code === 'bad-request',
  );
  await assert.rejects(
    () => services.selectModel({ sessionId: 'missing', provider: 'deepseek-official', model: 'deepseek-flash' }),
    (error) => error instanceof HostError && error.code === 'not-found',
  );
  assert.equal(fixture.calls.agentDefaultSaves, 0);

  // Creating a chat with an explicit selection uses the same session-local path.
  const workspace = await services.resolveWorkspace(fixture.projectA);
  const created = await services.createSession({
    workspaceId: workspace.workspaceId,
    selection: { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'high' },
  });
  assert.deepEqual(fixture.calls.sessionLocalSelections.at(-1), {
    sessionId: created.sessionId,
    selection: { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'high' },
  });
  assert.equal(fixture.calls.selectModel.length, 0);
  assert.equal(fixture.calls.agentDefaultSaves, 0);
});

test('workspace services: list, resolve/create, browse and archive/pin errors', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });

  assert.deepEqual(
    (await services.listWorkspaces()).map((workspace) => [workspace.id, workspace.path, workspace.title]),
    [
      ['ws_1', fixture.projectA, 'proj-a'],
      ['ws_2', fixture.projectB, 'proj-b'],
    ],
  );

  const existing = await services.resolveWorkspace(fixture.projectA);
  assert.deepEqual(existing, { workspaceId: 'ws_1', path: fixture.projectA, title: 'proj-a' });
  const deepPath = path.join(fixture.projectB, 'deep');
  const created = await services.resolveWorkspace(deepPath);
  assert.match(created.workspaceId, /^ws_\d+$/);
  assert.equal(created.path, deepPath);
  assert.equal(created.title, 'deep');
  await assert.rejects(() => services.resolveWorkspace(path.join(fixture.home, 'missing')), (error) => error instanceof HostError && error.code === 'not-found');

  const listing = await services.browseDirectories(fixture.home);
  assert.equal(listing.path, fixture.home);
  assert.equal(listing.home, fixture.home);
  assert.deepEqual(listing.entries.map((entry) => [entry.name, entry.hidden]), [
    ['.hidden', true],
    ['proj-a', false],
    ['proj-b', false],
  ]);
  assert.equal(listing.crumbs.at(-1).path, fixture.home);
  await assert.rejects(() => services.browseDirectories(path.join(fixture.home, 'missing')), (error) => error instanceof HostError && error.code === 'not-found');

  // Archive and pin through the workspace registry.
  await services.pinSession('dsh_s1', true);
  assert.deepEqual(fixture.pinnedSessions, ['dsh_s1']);
  await services.archiveSession('dsh_s1', true);
  assert.deepEqual(fixture.archivedSessions, ['dsh_s1']);
  assert.deepEqual(fixture.pinnedSessions, []);
  assert.equal(fixture.calls.archive.at(-1).stopActivity, true);
  await assert.rejects(() => services.pinSession('dsh_s1', true), (error) => error instanceof HostError && error.code === 'bad-request');
  await services.archiveSession('dsh_s1', false);
  assert.deepEqual(fixture.archivedSessions, []);
  await services.pinSession('dsh_s1', true);
  await services.pinSession('dsh_s1', false);
  assert.deepEqual(fixture.pinnedSessions, []);
  await assert.rejects(() => services.pinSession('missing', true), (error) => error instanceof HostError && error.code === 'not-found');
  await assert.rejects(() => services.archiveSession('missing', true), (error) => error instanceof HostError && error.code === 'not-found');

  // Archiving a running session stops its activity first.
  fixture.setRunning('dsh_s1', true);
  await services.archiveSession('dsh_s1', true);
  assert.equal(fixture.sessions.get('dsh_s1').running, false);
  assert.equal(fixture.calls.archive.at(-1).stopActivity, true);
});

test('uploads are staged under uploadsDir and prompt content uses DSH parts', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const uploadsDir = path.join(fixture.home, 'uploads');
  const services = createCordisServices(fixture.ctx, { uploadsDir });

  const imageBytes = Buffer.from([0x89, 0x50, 0x4e, 0x47, 9, 8, 7]);
  const imageUpload = await services.saveUpload({ sessionId: 'dsh_s1', kind: 'image', filename: 'photo.png', mime: 'image/png', data: imageBytes });
  assert.equal(imageUpload.attachment.kind, 'image');
  assert.equal(imageUpload.attachment.name, 'photo.png');
  assert.equal(imageUpload.attachment.size, imageBytes.length);
  assert.equal(imageUpload.ref.type, 'image');
  assert.equal(imageUpload.ref.mediaType, 'image/png');
  assert.ok(imageUpload.ref.localPath.startsWith(uploadsDir + path.sep));
  assert.deepEqual(await readFile(imageUpload.ref.localPath), imageBytes);
  assert.equal((await stat(imageUpload.ref.localPath)).mode & 0o777, 0o600);

  const fileBytes = Buffer.from('quarterly report');
  const fileUpload = await services.saveUpload({ sessionId: 'dsh_s1', kind: 'file', filename: 'report.txt', mime: 'text/plain', data: fileBytes });
  assert.equal(fileUpload.attachment.kind, 'file');
  assert.equal(fileUpload.attachment.name, 'report.txt');
  assert.equal(fileUpload.attachment.size, fileBytes.length);
  assert.deepEqual(fileUpload.ref, { type: 'file', receiptId: 'rcpt_1' });
  assert.deepEqual(fixture.calls.uploadStream, [{ sessionId: 'dsh_s1', name: 'report.txt', bytes: fileBytes.length }]);
  assert.equal(fixture.receipts.get('rcpt_1').data.toString(), 'quarterly report');

  const parts = await services.buildPromptContent({
    sessionId: 'dsh_s1',
    text: '  check these  ',
    refs: [imageUpload.ref, fileUpload.ref],
  });
  assert.deepEqual(parts, [
    { type: 'text', text: '  check these  ' },
    { type: 'image', mediaType: 'image/png', data: imageBytes.toString('base64'), name: 'photo.png' },
    { type: 'file', receiptId: 'rcpt_1' },
  ]);
  const emptyText = await services.buildPromptContent({ sessionId: 'dsh_s1', text: '   ', refs: [fileUpload.ref] });
  assert.deepEqual(emptyText, [{ type: 'file', receiptId: 'rcpt_1' }]);

  await assert.rejects(
    () => services.buildPromptContent({ sessionId: 'dsh_s1', text: 'x', refs: [{ type: 'image', localPath: path.join(uploadsDir, 'gone.png'), mediaType: 'image/png' }] }),
    (error) => error instanceof HostError && error.code === 'bad-request',
  );
  await assert.rejects(
    () => services.buildPromptContent({ sessionId: 'dsh_s1', text: 'x', refs: [{ type: 'unknown' }] }),
    (error) => error instanceof HostError && error.code === 'bad-request',
  );
});

test('subscribe forwards DSH Cordis events, isolates handler errors and unsubscribes', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const warnings = [];
  const services = createCordisServices(fixture.ctx, {
    uploadsDir: path.join(fixture.home, 'uploads'),
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
  });
  const seen = { events: [], streams: [], statuses: [], catalogs: [] };
  const unsubscribe = services.subscribe({
    onSessionEvent(sessionId, event) {
      seen.events.push([sessionId, event.type, event.seq]);
      if (event.type === 'user/message') throw new Error('handler boom');
    },
    onAssistantStream(sessionId, frame) {
      seen.streams.push([sessionId, frame.type]);
    },
    onAgentStatus(sessionId, running) {
      seen.statuses.push([sessionId, running]);
    },
    onCatalogChanged() {
      seen.catalogs.push('changed');
    },
  });

  fixture.beginTurn('dsh_s1', { turn: 2, rpcId: 'req_b', text: 'hi' });
  fixture.emitAssistantStream('dsh_s1', { type: 'start', attemptId: 'att', revision: 1, turn: 2, step: 1 });
  fixture.emitAssistantStream('dsh_s1', { type: 'chunk', attemptId: 'att', revision: 1, index: 0, time: fixture.baseTime + 10, chunk: { type: 'text-delta', index: 0, text: 'x' } });
  fixture.endTurn('dsh_s1', { turn: 2 });
  // The DSH host events that make its own picker reload its catalog.
  fixture.emitCordisEvent('llm/adapters-updated');
  fixture.emitCordisEvent('settings/document-updated', 'llm-deepseek', 1);
  fixture.emitCordisEvent('credentials/record-updated', 'DEEPSEEK_API_KEY');
  fixture.emitCordisEvent('credentials/reference-updated', 'DEEPSEEK_API_KEY');

  assert.deepEqual(seen.events, [
    ['dsh_s1', 'turn/start', 6],
    ['dsh_s1', 'user/message', 7],
    ['dsh_s1', 'turn/end', 8],
  ]);
  assert.deepEqual(seen.streams, [
    ['dsh_s1', 'start'],
    ['dsh_s1', 'chunk'],
  ]);
  assert.deepEqual(seen.statuses, [
    ['dsh_s1', true],
    ['dsh_s1', false],
  ]);
  assert.equal(seen.catalogs.length, 4);
  assert.equal(warnings.length, 1);
  assert.match(warnings[0].message, /session event handler failed/);

  unsubscribe();
  fixture.appendEvent('dsh_s1', 'turn/start', { turn: 3 });
  fixture.emitCordisEvent('llm/adapters-updated');
  assert.equal(seen.events.length, 3);
  assert.equal(seen.catalogs.length, 4);
});

test('session search falls back to provider-independent event scans when DSH full-text search is disabled', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  // The real web profile mounts session-query-sqlite with openAt "never":
  // controller.search throws gateway/internal (SESSION_QUERY_SEARCH_DISABLED).
  fixture.setSearchMode('disabled');
  const services = createCordisServices(fixture.ctx, {
    uploadsDir: path.join(fixture.home, 'uploads'),
    roots: [fixture.home],
    home: fixture.home,
    logger: { warn() {}, debug() {} },
  });
  assert.equal(services.available.search, true);

  const hits = await services.searchSessions('hi from dsh');
  assert.deepEqual(hits.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.match(hits[0].snippet, /Hi from DSH/i);
  assert.equal(fixture.calls.searchProvider, 0, 'a disabled provider is not called');
  assert.equal(fixture.calls.search, 0, 'the legacy controller.search path is not used');

  // Literal matching (regex characters inert), whitespace flexibility, bounded snippets.
  fixture.appendEvent('dsh_s1', 'user/message', {
    id: 'msg_search_1',
    role: 'user',
    source: { kind: 'user' },
    content: [{ type: 'text', text: 'Please verify cost: $5 (approx) [ok] in the report' }],
  });
  const literal = await services.searchSessions('$5 (approx) [ok]');
  assert.deepEqual(literal.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.match(literal[0].snippet, /\$5 \(approx\) \[ok\]/);
  assert.ok(literal[0].snippet.length <= 240);
  const spaced = await services.searchSessions('cost:    $5');
  assert.deepEqual(spaced.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.equal(fixture.calls.searchProvider, 0, 'the disabled provider is never called');
  assert.equal(fixture.calls.search, 0);

  // Subagent sessions never surface as chat search hits.
  fixture.appendEvent('dsh_sub', 'user/message', {
    id: 'msg_sub_search',
    role: 'user',
    source: { kind: 'user' },
    content: [{ type: 'text', text: 'Subagent-only needle zz_unique_sub' }],
  });
  assert.deepEqual(await services.searchSessions('zz_unique_sub'), []);
  assert.deepEqual(await services.searchSessions('needle-that-does-not-exist'), []);

  // With the DSH 0.4 search provider enabled, ctx.sessionSearch is preferred.
  fixture.setSearchMode('enabled');
  const enabled = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  const enabledHits = await enabled.searchSessions('Hi from DSH');
  assert.deepEqual(enabledHits.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.equal(fixture.calls.searchProvider, 1, 'ctx.sessionSearch served the enabled search');
  assert.equal(fixture.calls.search, 0, 'the legacy controller.search is not used when the provider answers');
});

test('browse falls back to the bounds-safe host browser when the composed DSH picker serves native', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  fixture.setDirectoryPickerKind('native');
  await writeFile(path.join(fixture.home, 'note.txt'), 'not a folder');
  await symlink(os.tmpdir(), path.join(fixture.home, 'escape-link'));
  const services = createCordisServices(fixture.ctx, {
    uploadsDir: path.join(fixture.home, 'uploads'),
    roots: [fixture.home],
    home: fixture.home,
  });

  assert.equal(services.available.browse, true);
  const root = await services.browseDirectories(fixture.home);
  assert.equal(root.path, fixture.home);
  assert.equal(root.home, fixture.home);
  assert.deepEqual(root.entries.map((entry) => entry.name), ['proj-a', 'proj-b']);
  assert.ok(root.entries.every((entry) => entry.hidden === false));
  assert.equal(root.crumbs.at(-1).path, fixture.home);
  assert.equal(fixture.calls.directoryPickerList, 0, 'the native picker is never asked to list');

  const project = await services.browseDirectories(fixture.projectA);
  assert.deepEqual(project.entries.map((entry) => entry.name), ['nested']);
  assert.equal(project.crumbs.at(-1).path, fixture.projectA);

  // Bounds: outside roots, a file and a missing folder are refused, and a
  // symlink escaping the roots is never listed as enterable.
  await assert.rejects(() => services.browseDirectories(os.tmpdir()), (error) => error instanceof HostError && error.code === 'workspace-invalid');
  await assert.rejects(() => services.browseDirectories(path.join(fixture.home, 'note.txt')), (error) => error instanceof HostError && error.code === 'workspace-invalid');
  await assert.rejects(() => services.browseDirectories(path.join(fixture.home, 'missing')), (error) => error instanceof HostError && error.code === 'not-found');

  // Without configured roots there is no safe fallback: browse is not advertised.
  const unbounded = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads2') });
  assert.equal(unbounded.available.browse, false);
  await assert.rejects(() => unbounded.browseDirectories(fixture.home), (error) => error instanceof HostError && error.code === 'not-supported');

  // If the seam kind is not visible but DSH's controller still refuses with
  // directory-picker/unavailable, the host browser takes over reactively.
  const seamless = { ...fixture.ctx, get: (name) => (name === 'directoryPicker' ? undefined : fixture.ctx.get(name)) };
  const reactive = createCordisServices(seamless, {
    uploadsDir: path.join(fixture.home, 'uploads3'),
    roots: [fixture.home],
    home: fixture.home,
  });
  assert.equal(reactive.available.browse, true);
  const reactiveListing = await reactive.browseDirectories(fixture.home);
  assert.deepEqual(reactiveListing.entries.map((entry) => entry.name), ['proj-a', 'proj-b']);
  assert.equal(fixture.calls.directoryPickerList, 0);

  // Observed in the isolated real-DSH host: the helper can start before DSH's
  // directory-picker controller is mounted. The bounded host browser still
  // serves browse and the capability stays true.
  const noController = { ...fixture.ctx, get: (name) => (name === 'directoryPickerController' ? undefined : fixture.ctx.get(name)) };
  const hostOnly = createCordisServices(noController, {
    uploadsDir: path.join(fixture.home, 'uploads4'),
    roots: [fixture.home],
    home: fixture.home,
  });
  assert.equal(hostOnly.available.browse, true);
  const hostOnlyListing = await hostOnly.browseDirectories(fixture.home);
  assert.deepEqual(hostOnlyListing.entries.map((entry) => entry.name), ['proj-a', 'proj-b']);

  // A browse-capable DSH picker is still preferred when mounted.
  fixture.setDirectoryPickerKind('browse');
  const dshListing = await services.browseDirectories(fixture.home);
  assert.equal(fixture.calls.directoryPickerList, 1);
  assert.ok(dshListing.entries.some((entry) => entry.name === '.hidden'));
});

test('listSkills maps DSH sessionSkillCatalog rows for the autocomplete source', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  assert.equal(services.available.autocomplete, true);

  const skills = await services.listSkills('dsh_s1');
  assert.deepEqual(skills, [
    { name: 'code-review', description: 'Review the changes since a fixed point.', modelInvocable: true },
    { name: 'brainstorm', description: 'Explore and refine ideas.', modelInvocable: true },
    { name: 'user-only-runbook', description: 'Operator-only runbook.', modelInvocable: false },
  ]);
  assert.deepEqual(fixture.calls.listSkills.at(-1), { sessionId: 'dsh_s1' });

  // Unknown session, DSH listing failure and a missing service map to protocol errors.
  await assert.rejects(
    () => services.listSkills('dsh_missing'),
    (error) => error instanceof HostError && error.code === 'not-found',
  );
  fixture.setSkillCatalogError('gateway/internal', 'skill listing failed');
  await assert.rejects(
    () => services.listSkills('dsh_s1'),
    (error) => error instanceof HostError && error.code === 'bad-request',
  );
  fixture.setSkillCatalogError(null);

  const partial = await services.listSkills('dsh_s1');
  assert.equal(partial.length, 3);

  const noCatalog = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'sessionSkillCatalog' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads2') },
  );
  assert.equal(noCatalog.available.autocomplete, false);
  await assert.rejects(
    () => noCatalog.listSkills('dsh_s1'),
    (error) => error instanceof HostError && error.code === 'not-supported',
  );
});

test('listCommands reads the effective catalog live and through a cold preset scope lease', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  assert.equal(services.available.hostCommands, true);

  // A live Agent sees its preset's commands merged with the global catalog.
  const live = await services.listCommands('dsh_s1');
  assert.deepEqual(live.map((row) => row.name), ['compact', 'export', 'feedback', 'goal', 'permission', 'plan']);
  assert.equal(live.find((row) => row.name === 'plan').definitionId, '@deepseek-ai/dsh-plan-mode');
  assert.equal(fixture.calls.listCommands.at(-1), 'preset:general');
  assert.equal(fixture.calls.acquireScopes.length, 0);

  // A cold session is read from projections + a preset scope lease, never activating.
  fixture.detachAgent('dsh_s2');
  const cold = await services.listCommands('dsh_s2');
  assert.deepEqual(cold.map((row) => row.name), ['compact', 'export', 'feedback', 'goal', 'permission', 'plan']);
  assert.deepEqual(fixture.calls.observeSessions.at(-1), 'dsh_s2');
  assert.deepEqual(fixture.calls.observationDisposals.at(-1), 'dsh_s2');
  assert.deepEqual(fixture.calls.acquireScopes.at(-1), 'general');
  assert.deepEqual(fixture.calls.disposeScopes.at(-1), 'general');
  assert.equal(fixture.ctx.get('agents').get('dsh_s2'), undefined, 'cold listing must not activate the agent');

  // A session in another preset only sees the commands mounted in that preset.
  fixture.detachAgent('dsh_s2');
  fixture.setAgentPreset('dsh_s2', 'minimal');
  const minimal = await services.listCommands('dsh_s2');
  assert.deepEqual(minimal.map((row) => row.name), ['export', 'feedback', 'goal', 'permission']);
  assert.deepEqual(fixture.calls.acquireScopes.at(-1), 'minimal');

  // No preset registry: fall back to the global catalog.
  const globalOnly = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'agentPresets' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-global') },
  );
  const globalRows = await globalOnly.listCommands('dsh_s2');
  assert.deepEqual(globalRows.map((row) => row.name), ['export', 'feedback', 'goal', 'permission']);
  assert.equal(fixture.calls.listCommands.at(-1), null, 'global catalog read without a scope');

  // Unknown session and missing registry map to protocol errors.
  await assert.rejects(
    () => services.listCommands('dsh_missing'),
    (error) => error instanceof HostError && error.code === 'not-found',
  );
  const noCommands = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'commands' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-nocmd') },
  );
  assert.equal(noCommands.available.hostCommands, false);
  await assert.rejects(
    () => noCommands.listCommands('dsh_s1'),
    (error) => error instanceof HostError && error.code === 'not-supported',
  );
});

test('listCommands uses the explicit global catalog when the cold observation has no preset', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  fixture.detachAgent('dsh_s2');
  const baseQuery = fixture.ctx.get('sessionQuery');
  const withQuery = (observeSession) =>
    createCordisServices(
      {
        ...fixture.ctx,
        get: (name) => (name === 'sessionQuery' ? { ...baseQuery, observeSession } : fixture.ctx.get(name)),
      },
      { uploadsDir: path.join(fixture.home, 'uploads-observe') },
    );
  const globalNames = ['export', 'feedback', 'goal', 'permission'];

  // A generic observation failure falls back to the global catalog and never
  // passes undefined to acquireScope (which would open DSH's default preset).
  const failing = withQuery(async () => {
    throw new Error('index unavailable');
  });
  const failed = await failing.listCommands('dsh_s2');
  assert.deepEqual(failed.map((row) => row.name), globalNames);
  assert.equal(fixture.calls.acquireScopes.length, 0, 'a failed observation must not open the default preset scope');
  assert.equal(fixture.calls.listCommands.at(-1), null, 'the global catalog is read without a preset scope');
  assert.equal(
    failed.some((row) => row.name === 'plan' || row.name === 'compact'),
    false,
    'default-preset-only commands must not leak into the catalog',
  );

  // An observation with no agentPreset projection is equally global-only.
  const projectionless = withQuery(async (sessionId) => ({
    header: { id: sessionId },
    projections: { values: {} },
    [Symbol.dispose]: () => {},
  }));
  const missing = await projectionless.listCommands('dsh_s2');
  assert.deepEqual(missing.map((row) => row.name), globalNames);
  assert.equal(fixture.calls.acquireScopes.length, 0);
  assert.equal(fixture.calls.listCommands.at(-1), null);

  // An observation without a projections block at all is global-only too.
  const noProjection = withQuery(async (sessionId) => ({
    header: { id: sessionId },
    [Symbol.dispose]: () => {},
  }));
  assert.deepEqual((await noProjection.listCommands('dsh_s2')).map((row) => row.name), globalNames);
  assert.equal(fixture.calls.acquireScopes.length, 0);
  assert.equal(fixture.calls.listCommands.at(-1), null);

  // Without the sessionQuery service there is no preset either: explicit global read.
  const noQuery = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'sessionQuery' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-noquery') },
  );
  assert.deepEqual((await noQuery.listCommands('dsh_s2')).map((row) => row.name), globalNames);
  assert.equal(fixture.calls.acquireScopes.length, 0);
  assert.equal(fixture.calls.listCommands.at(-1), null);

  // The real unknown-session error still maps to not-found, not the global fallback.
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads-real') });
  await assert.rejects(
    () => services.listCommands('dsh_missing'),
    (error) => error instanceof HostError && error.code === 'not-found',
  );
});

test('executeCommand resolves the live or cold agent and maps DSH command results', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });

  // Live agent: DSH's execute returns { commandId, result }.
  fixture.commandCatalog.results.set('plan', { kind: 'success', text: 'Plan mode enabled.' });
  const live = await services.executeCommand({ sessionId: 'dsh_s1', line: '/plan' });
  assert.deepEqual(live, { kind: 'success', text: 'Plan mode enabled.' });
  assert.deepEqual(fixture.calls.executeCommands.at(-1), {
    sessionId: 'dsh_s1',
    line: '/plan',
    attachments: [],
    hasSignal: true,
  });

  // Cold session: resolveAgent activates the agent (like a prompt) and executes.
  fixture.detachAgent('dsh_s1');
  const cold = await services.executeCommand({ sessionId: 'dsh_s1', line: '/goal', attachments: [] });
  assert.deepEqual(cold, { kind: 'success' });
  assert.ok(fixture.ctx.get('agents').get('dsh_s1'), 'cold execution resolves the agent');

  // Handler errors pass through as earlier results; unknown lines are undefined.
  fixture.commandCatalog.results.set('goal', { kind: 'error', text: 'Goal is empty.' });
  const failed = await services.executeCommand({ sessionId: 'dsh_s1', line: '/goal' });
  assert.deepEqual(failed, { kind: 'error', text: 'Goal is empty.' });
  assert.equal(await services.executeCommand({ sessionId: 'dsh_s1', line: '/unknown' }), undefined);
  assert.equal(await services.executeCommand({ sessionId: 'dsh_s1', line: 'hello' }), undefined);
  fixture.commandCatalog.results.set('plan', () => undefined);
  assert.equal(await services.executeCommand({ sessionId: 'dsh_s1', line: '/plan' }), undefined);

  // Thrown handler errors become bad-request; DSH RemoteErrors map by code.
  fixture.commandCatalog.results.set('plan', () => {
    throw new Error('handler exploded');
  });
  await assert.rejects(
    () => services.executeCommand({ sessionId: 'dsh_s1', line: '/plan' }),
    (error) => error instanceof HostError && error.code === 'bad-request' && error.message === 'handler exploded',
  );
  fixture.commandCatalog.results.set('plan', () => {
    const error = new Error('session is busy');
    error.name = 'RemoteError';
    error.code = 'session/agent-busy';
    throw error;
  });
  await assert.rejects(
    () => services.executeCommand({ sessionId: 'dsh_s1', line: '/plan' }),
    (error) => error instanceof HostError && error.code === 'busy',
  );

  // Unknown session maps to not-found.
  await assert.rejects(
    () => services.executeCommand({ sessionId: 'dsh_missing', line: '/plan' }),
    (error) => error instanceof HostError && error.code === 'not-found',
  );

  const noCommands = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'commands' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-nocmd') },
  );
  await assert.rejects(
    () => noCommands.executeCommand({ sessionId: 'dsh_s1', line: '/plan' }),
    (error) => error instanceof HostError && error.code === 'not-supported',
  );
});

test('DSH 0.4 model catalog prefers modelController and falls back to legacy sessionController.modelCatalog', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  const catalog = await services.modelCatalog();
  assert.equal(catalog.default.model, 'deepseek-flash');
  assert.equal(catalog.groups[0].id, 'deepseek-official');

  const legacy = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'modelController' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-legacy-catalog') },
  );
  const legacyCatalog = await legacy.modelCatalog();
  assert.equal(legacyCatalog.default.model, 'deepseek-flash');
  assert.equal(legacyCatalog.groups[0].id, 'deepseek-official');
});

test('DSH 0.4 workspace membership follows resolveBySession and the default environment main directory', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  // The session is accounted by ws_1, but its cwd is changed to another
  // workspace's directory: DSH 0.4 membership is by workspace account, not cwd.
  fixture.sessions.get('dsh_s1').header.cwd = fixture.projectB;
  const rows = await services.listSessions();
  const row = rows.find((entry) => entry.sessionId === 'dsh_s1');
  assert.equal(row.workspaceId, 'ws_1');
  assert.equal(row.workspacePath, fixture.projectA);
  assert.equal(row.workspaceTitle, 'proj-a');

  // Workspace list and resolution expose the environment main directory.
  const workspaces = await services.listWorkspaces();
  assert.deepEqual(workspaces.map((workspace) => [workspace.id, workspace.path, workspace.title]), [
    ['ws_1', fixture.projectA, 'proj-a'],
    ['ws_2', fixture.projectB, 'proj-b'],
  ]);
  const resolved = await services.resolveWorkspace(fixture.projectA);
  assert.equal(resolved.path, fixture.projectA);
});

test('DSH 0.4 search uses ctx.sessionSearch and falls back to searchStream when the provider is absent', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  const hits = await services.searchSessions('hi from dsh');
  assert.deepEqual(hits.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.equal(fixture.calls.searchProvider, 1);
  assert.equal(fixture.calls.search, 0);
  assert.equal(fixture.calls.searchStream, 0);

  // Without ctx.sessionSearch, the DSH 0.4 streamed controller search answers.
  const streamOnly = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'sessionSearch' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-stream') },
  );
  const streamHits = await streamOnly.searchSessions('hi from dsh');
  assert.deepEqual(streamHits.map((hit) => hit.sessionId), ['dsh_s1']);
  assert.equal(fixture.calls.searchStream, 1);
  assert.equal(fixture.calls.search, 0);

  // With neither provider nor streamed controller search, the bounded literal
  // scan still answers (custom/legacy compositions).
  const scanOnly = createCordisServices(
    {
      ...fixture.ctx,
      get: (name) => {
        if (name === 'sessionSearch') return undefined;
        if (name === 'sessionController') {
          const ctrl = { ...fixture.ctx.get('sessionController') };
          delete ctrl.search;
          delete ctrl.searchStream;
          return ctrl;
        }
        return fixture.ctx.get(name);
      },
    },
    { uploadsDir: path.join(fixture.home, 'uploads-scan') },
  );
  const scanHits = await scanOnly.searchSessions('hi from dsh');
  assert.deepEqual(scanHits.map((hit) => hit.sessionId), ['dsh_s1']);
});

test('DSH 0.4 Agent Teams state reads root projections and excludes child sessions', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const services = createCordisServices(fixture.ctx, { uploadsDir: path.join(fixture.home, 'uploads') });
  assert.equal(services.available.agentTeams, true);
  // A root Session with the default DSH 0.4 projection reads as a disabled,
  // empty TeamState (never absent when the projection exists).
  assert.deepEqual(await services.readTeamState('dsh_s1'), { enabled: false, tasks: [], teamId: 'dsh_s1' });
  fixture.sessions.get('dsh_s1').agentTeam = undefined;
  assert.equal(await services.readTeamState('dsh_s1'), null, 'missing projection reads as null');

  fixture.setTeamProjection('dsh_s1', {
    agentTeam: {
      enabled: true,
      tasks: [
        {
          id: 'task-1',
          revision: 2,
          subject: 'Ship 0.4 host',
          description: 'Migrate services',
          status: 'in_progress',
          ownerId: 'child-1',
          ownerName: 'reviewer',
          blockedBy: [],
          writeScopes: ['hosts/dsh'],
          ready: true,
          writeScopeWarnings: ['advisory overlap'],
        },
        { id: 'task-2', revision: 1, subject: 'Gone', description: '', status: 'deleted', blockedBy: [], writeScopes: [] },
      ],
      failure: undefined,
    },
    subagentCatalog: [{ id: 'child-1', created: 1, mode: 'continuable', label: 'Review the patch', name: 'reviewer' }],
  });
  const modeEvent = fixture.appendEvent('dsh_s1', 'team/mode', { enabled: true });
  const team = await services.readTeamState('dsh_s1');
  assert.deepEqual(team, {
    enabled: true,
    tasks: [
      {
        id: 'task-1',
        revision: 2,
        subject: 'Ship 0.4 host',
        description: 'Migrate services',
        status: 'in_progress',
        owner: 'reviewer',
        ownerId: 'child-1',
        blockedBy: [],
        writeScopes: ['hosts/dsh'],
        ready: true,
        warnings: ['advisory overlap'],
      },
    ],
    members: [{ id: 'child-1', name: 'reviewer', role: 'Review the patch' }],
    teamId: 'dsh_s1',
    updatedAt: modeEvent.time,
  });

  // Child/subagent Sessions never publish team state.
  fixture.setTeamProjection('dsh_sub', {
    agentTeam: { enabled: true, tasks: [] },
    subagentCatalog: [],
  });
  assert.equal(await services.readTeamState('dsh_sub'), null);
  assert.equal(await services.readTeamState('missing'), null);

  const noTeams = createCordisServices(
    { ...fixture.ctx, get: (name) => (name === 'agentTeams' ? undefined : fixture.ctx.get(name)) },
    { uploadsDir: path.join(fixture.home, 'uploads-noteams') },
  );
  assert.equal(noTeams.available.agentTeams, false);
  assert.equal(await noTeams.readTeamState('dsh_s1'), null);
});
