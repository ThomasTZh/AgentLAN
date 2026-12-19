import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, readFile, rm, symlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  SessionCatalog,
  activeBranchEntries,
  appendSessionEntry,
  defaultSessionDir,
  parseSessionFile,
  readJsonlRecords,
} from '../src/session-catalog.js';
import { copyFixtureSessions } from '../test-support/pi-harness.js';

async function setupFixtures() {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-catalog-'));
  const workspace = path.join(root, 'workspace');
  const sessionDir = path.join(root, 'sessions');
  await mkdir(workspace, { recursive: true });
  await mkdir(sessionDir, { recursive: true });
  const count = await copyFixtureSessions(sessionDir, workspace);
  assert.equal(count, 2);
  return {
    root,
    workspace,
    sessionDir,
    cleanup: () => rm(root, { recursive: true, force: true }),
  };
}

test('defaultSessionDir honors Pi environment overrides', () => {
  assert.equal(
    defaultSessionDir({ env: { PI_CODING_AGENT_SESSION_DIR: '/tmp/custom-sessions' }, home: '/home/u' }),
    path.resolve('/tmp/custom-sessions'),
  );
  assert.equal(
    defaultSessionDir({ env: { PI_CODING_AGENT_DIR: '/tmp/agent-dir' }, home: '/home/u' }),
    path.join('/tmp/agent-dir', 'sessions'),
  );
  assert.equal(defaultSessionDir({ env: {}, home: '/home/u' }), path.join('/home/u', '.pi', 'agent', 'sessions'));
});

test('readJsonlRecords splits only on LF and keeps U+2028 inside strings', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-jsonl-'));
  try {
    const file = path.join(root, 'sample.jsonl');
    const text = `{"type":"a","text":"line\u2028separator"}\r\nnot json\n{"type":"b","value":2}\n`;
    await writeFile(file, text, 'utf8');
    const records = [];
    for await (const record of readJsonlRecords(file)) records.push(record);
    assert.equal(records.length, 2);
    assert.equal(records[0].type, 'a');
    assert.equal(records[0].text, 'line\u2028separator');
    assert.equal(records[1].value, 2);
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});

test('activeBranchEntries follows parent links and excludes abandoned branches', () => {
  const entries = [
    { id: 'a', parentId: null },
    { id: 'b', parentId: 'a' },
    { id: 'c', parentId: 'a' },
    { id: 'd', parentId: 'b' },
  ];
  assert.deepEqual(activeBranchEntries(entries).map((entry) => entry.id), ['a', 'b', 'd']);
  assert.deepEqual(activeBranchEntries([{ id: 'only', parentId: null }]).map((entry) => entry.id), ['only']);
  assert.deepEqual(activeBranchEntries([]), []);
});

test('catalog scans fixture sessions with metadata', async () => {
  const env = await setupFixtures();
  try {
    const catalog = new SessionCatalog({ root: env.sessionDir });
    const sessions = await catalog.scan();
    assert.equal(sessions.length, 2);
    const first = sessions.find((session) => session.id === '11111111-1111-4111-8111-111111111111');
    assert.ok(first);
    assert.equal(first.workspaceId, env.workspace);
    assert.equal(first.explicitTitle, undefined);
    assert.equal(first.firstPrompt, 'Explain the login flow');
    assert.equal(first.model, 'stub/stub-model');
    assert.equal(first.thinking, 'low');
    assert.equal(first.createdAt, Date.parse('2026-01-01T10:00:00.000Z'));
    assert.match(first.preview, /It returns true/);

    const second = sessions.find((session) => session.id === '22222222-2222-4222-8222-222222222222');
    assert.ok(second);
    assert.equal(second.explicitTitle, 'Fix login bug');
    assert.equal(second.firstPrompt, 'Look at this screenshot');
    assert.equal(second.model, 'stub/stub-model');
    assert.equal(second.thinking, 'high');
    assert.equal(second.preview, 'Fixed the login bug.');
  } finally {
    await env.cleanup();
  }
});

test('parseSessionFile reconstructs normalized transcript from the active branch', async () => {
  const env = await setupFixtures();
  try {
    const catalog = new SessionCatalog({ root: env.sessionDir });
    const loadedFirst = await catalog.load('11111111-1111-4111-8111-111111111111');
    assert.ok(loadedFirst);
    const items = loadedFirst.transcriptItems;
    assert.deepEqual(items.map((item) => `${item.role}:${item.kind}`), [
      'user:message',
      'assistant:thinking',
      'assistant:message',
      'assistant:tool',
      'assistant:message',
    ]);
    const user = items[0];
    assert.equal(user.text, 'Explain the login flow');
    assert.equal(user.delivery, undefined);
    assert.deepEqual(user.turn, {
      startedAt: Date.parse('2026-01-01T10:00:01.000Z'),
      endedAt: Date.parse('2026-01-01T10:00:04.000Z'),
      status: 'finished',
    });
    const thinking = items[1];
    assert.equal(thinking.text, 'I should inspect the login handler.');
    assert.equal(thinking.model, 'stub/stub-model');
    const prose = items[2];
    assert.equal(prose.text, 'The login flow starts in the router.');
    const tool = items[3];
    assert.equal(tool.id, 'tool_call_fix_1');
    assert.equal(tool.tool.name, 'read');
    assert.deepEqual(tool.tool.input, { path: 'src/login.js' });
    assert.equal(tool.tool.output, 'export function login() { return true; }');
    assert.equal(tool.tool.status, 'completed');
    assert.equal(tool.text, 'export function login() { return true; }');
    const final = items[4];
    assert.equal(final.text, 'It returns true after checking the session.');

    const loadedSecond = await catalog.load('22222222-2222-4222-8222-222222222222');
    assert.ok(loadedSecond);
    const secondItems = loadedSecond.transcriptItems;
    assert.equal(secondItems.some((item) => item.text.includes('Abandoned branch')), false);
    assert.deepEqual(secondItems.map((item) => item.kind), ['message', 'thinking', 'message', 'message', 'message']);
    const imageUser = secondItems[0];
    assert.equal(imageUser.text, 'Look at this screenshot');
    assert.equal(imageUser.attachments.length, 1);
    assert.equal(imageUser.attachments[0].mime, 'image/png');
    assert.equal(imageUser.attachments[0].kind, 'image');
    assert.equal(imageUser.attachments[0].size, 70);
    assert.equal(JSON.stringify(secondItems).includes('iVBORw0KGgo'), false);
    assert.equal(secondItems.at(-1).text, 'Fixed the login bug.');
  } finally {
    await env.cleanup();
  }
});

test('appendSessionEntry appends valid lineage entries for rename/model/thinking', async () => {
  const env = await setupFixtures();
  try {
    const catalog = new SessionCatalog({ root: env.sessionDir });
    const meta = await catalog.find('11111111-1111-4111-8111-111111111111');
    assert.ok(meta);
    const before = (await readFile(meta.filePath, 'utf8')).trim().split('\n').map((line) => JSON.parse(line));
    const previousLastId = before.at(-1).id;

    const renameEntry = await appendSessionEntry(meta.filePath, { type: 'session_info', name: 'Renamed in store' });
    assert.equal(renameEntry.parentId, previousLastId);
    assert.match(renameEntry.id, /^[0-9a-f]{8}$/);
    await appendSessionEntry(meta.filePath, { type: 'model_change', provider: 'stub', modelId: 'stub-fast' });
    await appendSessionEntry(meta.filePath, { type: 'thinking_level_change', thinkingLevel: 'high' });

    const parsed = await parseSessionFile(meta.filePath, { includeTranscript: false });
    assert.equal(parsed.explicitTitle, 'Renamed in store');
    assert.equal(parsed.model, 'stub/stub-fast');
    assert.equal(parsed.thinking, 'high');
    const after = (await readFile(meta.filePath, 'utf8')).trim().split('\n').map((line) => JSON.parse(line));
    assert.equal(after.length, before.length + 3);
    assert.equal(after.at(-1).parentId, after.at(-2).id);
  } finally {
    await env.cleanup();
  }
});

test('catalog refuses files outside its root and supports deletion', async () => {
  const env = await setupFixtures();
  const outside = await mkdtemp(path.join(os.tmpdir(), 'agentlan-outside-'));
  try {
    const outsideFile = path.join(outside, 'evil.jsonl');
    await writeFile(outsideFile, '{"type":"session","id":"evil"}\n', 'utf8');
    const link = path.join(env.sessionDir, 'evil.jsonl');
    await symlink(outsideFile, link);
    const catalog = new SessionCatalog({ root: env.sessionDir });
    assert.equal(await catalog.containsPath(outsideFile), false);
    assert.equal(await catalog.containsPath(link), false);
    assert.equal(await catalog.loadFile(outsideFile), null);
    assert.equal(await catalog.deleteFile(outsideFile), false);
    assert.equal((await catalog.scan()).some((session) => session.id === 'evil'), false);

    const meta = await catalog.find('11111111-1111-4111-8111-111111111111');
    assert.ok(meta);
    assert.equal(await catalog.deleteFile(meta.filePath), true);
    assert.equal(await catalog.find('11111111-1111-4111-8111-111111111111'), null);
  } finally {
    await env.cleanup();
    await rm(outside, { recursive: true, force: true });
  }
});

test('catalog handles corrupt lines and missing roots defensively', async () => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-catalog-bad-'));
  try {
    const sessionDir = path.join(root, 'sessions');
    await mkdir(sessionDir, { recursive: true });
    const file = path.join(sessionDir, 'broken.jsonl');
    await writeFile(
      file,
      [
        '{"type":"session","version":3,"id":"33333333-3333-4333-8333-333333333333","timestamp":"2026-01-03T00:00:00.000Z","cwd":"/tmp"}',
        'this is not json',
        '{"type":"message","id":"e1","parentId":null,"timestamp":"2026-01-03T00:00:01.000Z","message":{"role":"user","content":"Still readable","timestamp":1767398401000}}',
      ].join('\n') + '\n',
      'utf8',
    );
    const catalog = new SessionCatalog({ root: sessionDir });
    const sessions = await catalog.scan();
    assert.equal(sessions.length, 1);
    assert.equal(sessions[0].id, '33333333-3333-4333-8333-333333333333');
    assert.equal(sessions[0].firstPrompt, 'Still readable');
    const missing = new SessionCatalog({ root: path.join(root, 'missing') });
    assert.deepEqual(await missing.scan(), []);
  } finally {
    await rm(root, { recursive: true, force: true });
  }
});
