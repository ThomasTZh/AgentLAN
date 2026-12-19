import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdir, mkdtemp, rm, stat, symlink } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  copyFixtureSessions,
  createTestEnv,
  startTestPiHost,
  writeWorkspaceFile,
} from '../test-support/pi-harness.js';

test('workspace list and browse stay inside allowed roots and skip symlink escapes', async () => {
  const t = await startTestPiHost({ piOptions: { catalogProbe: false, models: [], thinking: [] } });
  const outside = await mkdtemp(path.join(os.tmpdir(), 'agentlan-outside-'));
  try {
    await mkdir(path.join(t.env.workspace, 'projects', 'alpha'), { recursive: true });
    await mkdir(path.join(t.env.workspace, 'projects', 'beta'), { recursive: true });
    await mkdir(path.join(t.env.workspace, '.hidden'), { recursive: true });
    await writeWorkspaceFile(t.env.workspace, 'projects/note.txt');
    await symlink(outside, path.join(t.env.workspace, 'escape'));

    const { cookie } = await t.login();
    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');
    const created = await ws.request('sessions.create', { workspaceId: path.join(t.env.workspace, 'projects', 'alpha') });
    assert.equal(created.session.workspaceId, path.join(t.env.workspace, 'projects', 'alpha'));
    assert.equal(created.session.workspaceName, 'alpha');

    const listed = await ws.request('workspace.list', {});
    assert.equal(listed.workspaces.length, 1);
    assert.equal(listed.workspaces[0].id, path.join(t.env.workspace, 'projects', 'alpha'));
    assert.equal(listed.workspaces[0].known, true);
    assert.equal(listed.workspaces[0].exists, true);

    const atRoot = await ws.request('workspace.browse', {});
    assert.equal(atRoot.path, t.env.root);
    assert.equal(atRoot.parent, null);
    assert.ok(atRoot.entries.some((entry) => entry.name === 'workspace' && entry.isDirectory));

    const projects = await ws.request('workspace.browse', { path: path.join(t.env.workspace, 'projects') });
    assert.equal(projects.parent, t.env.workspace);
    assert.deepEqual(projects.entries.map((entry) => entry.name), ['alpha', 'beta']);

    const workspaceBrowse = await ws.request('workspace.browse', { path: t.env.workspace });
    assert.equal(workspaceBrowse.entries.some((entry) => entry.name === '.hidden'), false);
    assert.equal(workspaceBrowse.entries.some((entry) => entry.name === 'escape'), false);
    assert.equal(workspaceBrowse.entries.some((entry) => entry.name === 'note.txt'), false);

    await assert.rejects(
      ws.request('workspace.browse', { path: outside }),
      (error) => error.code === 'workspace-invalid',
    );
    await assert.rejects(
      ws.request('workspace.browse', { path: path.join(outside, 'missing') }),
      (error) => error.code === 'workspace-invalid',
    );
    await assert.rejects(
      ws.request('workspace.browse', { path: path.join(t.env.workspace, 'escape') }),
      (error) => error.code === 'workspace-invalid',
    );
    await assert.rejects(
      ws.request('workspace.browse', { path: path.join(t.env.workspace, 'projects', 'note.txt') }),
      (error) => error.code === 'workspace-invalid',
    );
    await assert.rejects(
      ws.request('workspace.browse', { path: path.join(t.env.workspace, 'missing-folder') }),
      (error) => error.code === 'not-found',
    );
    await assert.rejects(
      ws.request('sessions.create', { workspaceId: outside }),
      (error) => error.code === 'workspace-invalid',
    );
    await assert.rejects(
      ws.request('sessions.create', { workspaceId: path.join(t.env.workspace, 'no-such-folder') }),
      (error) => error.code === 'not-found',
    );
    await ws.close();
  } finally {
    await t.cleanup();
    await rm(outside, { recursive: true, force: true });
  }
});

test('general files are stored in the workspace and referenced by path; images become image input', async () => {
  const t = await startTestPiHost({ stubEnv: { STUB_PI_LOAD_MS: '5', STUB_PI_STEP_MS: '1' } });
  try {
    const { host } = t;
    const created = await host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Uploads' });
    const sessionId = created.session.id;
    const { cookie } = await t.login();

    const uploaded = await t.upload(cookie, {
      sessionId,
      files: [
        { name: 'report.txt', mime: 'text/plain', data: Buffer.from('quarterly report') },
        { name: 'photo.png', mime: 'image/png', data: Buffer.from('fake-png-bytes') },
      ],
    });
    assert.equal(uploaded.status, 200);
    const [fileAttachment, imageAttachment] = uploaded.body.attachments;
    assert.equal(fileAttachment.kind, 'file');
    assert.equal(fileAttachment.name, 'report.txt');
    assert.equal(fileAttachment.mime, 'text/plain');
    assert.equal(fileAttachment.size, 16);
    assert.match(fileAttachment.sha256, /^[0-9a-f]{64}$/);
    assert.match(fileAttachment.workspacePath, /^\.agentlan\/uploads\//);
    assert.equal(fileAttachment.workspacePath.endsWith('-report.txt'), true);
    assert.equal(imageAttachment.kind, 'image');
    assert.equal(imageAttachment.name, 'photo.png');
    assert.equal(imageAttachment.workspacePath, undefined);

    const storedFile = path.join(t.env.workspace, fileAttachment.workspacePath);
    const storedImageName = imageAttachment.id;
    const uploadDir = path.dirname(storedFile);
    assert.equal(path.dirname(uploadDir), path.join(t.env.workspace, '.agentlan', 'uploads'));
    assert.equal((await stat(uploadDir)).mode & 0o777, 0o700);
    assert.equal((await stat(storedFile)).mode & 0o777, 0o600);
    assert.equal((await stat(path.join(uploadDir, `${storedImageName}-photo.png`))).mode & 0o777, 0o600);

    const ws = await t.connect(cookie);
    await ws.waitFor((message) => message.type === 'hello');
    await ws.request('sessions.open', { sessionId });
    const prompt = await ws.request('session.prompt', {
      sessionId,
      text: 'Please use these',
      attachments: [{ uploadId: fileAttachment.id }, { uploadId: imageAttachment.id }],
    });
    await ws.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);

    const promptLog = (await t.readStubLog()).filter((record) => record.event === 'command' && record.command === 'prompt').at(-1);
    assert.ok(promptLog);
    assert.ok(promptLog.message.startsWith('Please use these\n\nAttached files:\n- '));
    assert.ok(promptLog.message.includes(fileAttachment.workspacePath));
    assert.equal(promptLog.imageCount, 1);
    assert.equal(promptLog.images[0].mimeType, 'image/png');
    assert.equal(promptLog.images[0].dataLength, Buffer.from('fake-png-bytes').toString('base64').length);

    const open = await ws.request('sessions.open', { sessionId });
    const userItem = open.transcript.items.find((item) => item.id === prompt.userItemId);
    assert.ok(userItem);
    assert.equal(userItem.role, 'user');
    assert.ok(userItem.text.includes(fileAttachment.workspacePath));
    assert.equal(userItem.attachments.length, 2);
    assert.equal(userItem.attachments[0].workspacePath, fileAttachment.workspacePath);
    assert.equal(userItem.attachments[1].kind, 'image');
    assert.equal(userItem.delivery.sentAt > 0, true);

    // Image-only prompt keeps empty text and sends only image input.
    const imageOnly = await t.upload(cookie, {
      sessionId,
      files: [{ name: 'screen.png', mime: 'image/png', data: Buffer.from('png2') }],
    });
    assert.equal(imageOnly.status, 200);
    const prompt2 = await ws.request('session.prompt', {
      sessionId,
      attachments: [{ uploadId: imageOnly.body.attachments[0].id }],
    });
    await ws.waitFor((message) => message.type === 'run' && message.status === 'finished', 5000);
    const promptLog2 = (await t.readStubLog()).filter((record) => record.event === 'command' && record.command === 'prompt').at(-1);
    assert.equal(promptLog2.message, '');
    assert.equal(promptLog2.imageCount, 1);
    const open2 = await ws.request('sessions.open', { sessionId });
    const imageItem = open2.transcript.items.find((item) => item.id === prompt2.userItemId);
    assert.equal(imageItem.text, '');
    assert.equal(imageItem.attachments.length, 1);
    assert.equal(imageItem.attachments[0].kind, 'image');

    // Foreign and unknown upload ids are rejected with bad-request.
    const other = await host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Other' });
    const otherUpload = await t.upload(cookie, {
      sessionId: other.session.id,
      files: [{ name: 'other.txt', mime: 'text/plain', data: Buffer.from('other') }],
    });
    await assert.rejects(
      ws.request('session.prompt', { sessionId, attachments: [{ uploadId: otherUpload.body.attachments[0].id }] }),
      (error) => error.code === 'bad-request',
    );
    await assert.rejects(
      ws.request('session.prompt', { sessionId, text: 'x', attachments: [{ uploadId: 'up_missing' }] }),
      (error) => error.code === 'bad-request',
    );

    // Uploads to an unknown session are not-found.
    const unknownUpload = await t.upload(cookie, {
      sessionId: 'no-such-session',
      files: [{ name: 'x.txt', mime: 'text/plain', data: Buffer.from('x') }],
    });
    assert.equal(unknownUpload.status, 404);
    assert.equal(unknownUpload.body.code, 'not-found');

    // Deleting a session removes its host-managed upload folder.
    const deleted = await ws.request('sessions.delete', { sessionId });
    assert.equal(deleted.deleted, true);
    await assert.rejects(stat(uploadDir), (error) => error.code === 'ENOENT');
    await ws.close();
  } finally {
    await t.cleanup();
  }
});

test('uploads are rejected when the session workspace is outside allowed roots', async () => {
  const env = await createTestEnv();
  // Fixture sessions are bound to env.root, which is outside the allowed root
  // set below (only env.workspace is allowed).
  await copyFixtureSessions(env.sessionDir, env.root);
  const t = await startTestPiHost({
    hostEnv: env,
    piOptions: { workspaceRoots: [env.workspace], catalogProbe: false, models: [], thinking: [] },
  });
  try {
    const { cookie } = await t.login();
    const uploaded = await t.upload(cookie, {
      sessionId: '11111111-1111-4111-8111-111111111111',
      files: [{ name: 'blocked.txt', mime: 'text/plain', data: Buffer.from('blocked') }],
    });
    assert.equal(uploaded.status, 400);
    assert.equal(uploaded.body.code, 'workspace-invalid');
  } finally {
    await t.cleanup();
  }
});

test('uploaded filenames are sanitized and never escape the upload folder', async () => {
  const t = await startTestPiHost({ piOptions: { catalogProbe: false, models: [], thinking: [] } });
  try {
    const { host } = t;
    const created = await host.sessionsCreate({ workspaceId: t.env.workspace, title: 'Names' });
    const { cookie } = await t.login();
    const uploaded = await t.upload(cookie, {
      sessionId: created.session.id,
      files: [{ name: '../evil name.txt', mime: 'text/plain', data: Buffer.from('safe') }],
    });
    assert.equal(uploaded.status, 200);
    const attachment = uploaded.body.attachments[0];
    assert.equal(attachment.name, 'evil name.txt');
    const full = path.join(t.env.workspace, attachment.workspacePath);
    assert.equal(full.startsWith(path.join(t.env.workspace, '.agentlan', 'uploads') + path.sep), true);
    assert.equal((await stat(full)).isFile(), true);
  } finally {
    await t.cleanup();
  }
});
