import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdir, mkdtemp, rm, symlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  HostError,
  createWorkspaceBrowser,
  expandHome,
  isPathInside,
  normalizeBrowseResult,
  workspaceFromPath,
} from '../src/index.js';

async function fixture(t) {
  const base = await mkdtemp(path.join(os.tmpdir(), 'agentlan-ws-'));
  t.after(() => rm(base, { recursive: true, force: true }));
  const root = path.join(base, 'root');
  const outside = path.join(base, 'outside');
  await mkdir(path.join(root, 'beta'), { recursive: true });
  await mkdir(path.join(root, 'Alpha'), { recursive: true });
  await mkdir(path.join(root, '.hidden'), { recursive: true });
  await mkdir(path.join(root, 'beta', 'nested'), { recursive: true });
  await mkdir(outside, { recursive: true });
  await writeFile(path.join(root, 'notes.txt'), 'x');
  await symlink(outside, path.join(root, 'escape-link'));
  return { base, root, outside };
}

function expectHostError(fn, code) {
  assert.throws(fn, (error) => {
    assert.ok(error instanceof HostError, `expected HostError, got ${error}`);
    assert.equal(error.code, code);
    return true;
  });
}

test('path helpers expand home and test containment', () => {
  assert.equal(expandHome('~', '/home/me'), '/home/me');
  assert.equal(expandHome('~/proj', '/home/me'), '/home/me/proj');
  assert.equal(expandHome('/abs', '/home/me'), '/abs');
  assert.equal(expandHome('rel', '/home/me'), 'rel');
  expectHostError(() => expandHome('', '/home/me'), 'bad-request');
  assert.equal(isPathInside('/a/b', '/a/b'), true);
  assert.equal(isPathInside('/a/b', '/a/b/c'), true);
  assert.equal(isPathInside('/a/b', '/a/bc'), false);
  assert.equal(isPathInside('/a/b', '/a'), false);
  assert.equal(isPathInside('/a/b', '/a/b/../c'), false);
  assert.equal(isPathInside(42, '/a'), false);
});

test('browser lists only folders inside allowed roots', async (t) => {
  const { root, outside } = await fixture(t);
  const browser = createWorkspaceBrowser({ roots: [root] });
  const listing = browser.browse();
  assert.equal(listing.path, root);
  assert.equal(listing.parent, null);
  assert.deepEqual(
    listing.entries.map((entry) => entry.name),
    ['Alpha', 'beta'],
  );
  for (const entry of listing.entries) {
    assert.equal(entry.isDirectory, true);
    assert.equal(entry.path, path.join(root, entry.name));
  }
  const nested = browser.browse({ path: path.join(root, 'beta') });
  assert.equal(nested.path, path.join(root, 'beta'));
  assert.equal(nested.parent, root);
  assert.deepEqual(nested.entries, [{ name: 'nested', path: path.join(root, 'beta', 'nested'), isDirectory: true }]);

  // Hidden folders are opt-in.
  const withHidden = createWorkspaceBrowser({ roots: [root], includeHidden: true });
  assert.ok(withHidden.browse().entries.some((entry) => entry.name === '.hidden'));

  // Truncation flag when the entry limit is exceeded.
  const limited = createWorkspaceBrowser({ roots: [root], maxEntries: 1 });
  const capped = limited.browse();
  assert.equal(capped.entries.length, 1);
  assert.equal(capped.truncated, true);
  assert.equal(browser.browse().truncated, undefined);

  // Rejections: outside roots, traversal, non-directories, missing paths, escaping symlinks.
  expectHostError(() => browser.browse({ path: outside }), 'workspace-invalid');
  expectHostError(() => browser.browse({ path: path.join(root, '..', 'outside') }), 'workspace-invalid');
  expectHostError(() => browser.browse({ path: path.join(root, 'notes.txt') }), 'workspace-invalid');
  expectHostError(() => browser.browse({ path: path.join(root, 'missing') }), 'not-found');
  expectHostError(() => browser.browse({ path: path.join(root, 'escape-link') }), 'workspace-invalid');
  // The escaping symlink is not even listed.
  assert.ok(!listing.entries.some((entry) => entry.name === 'escape-link'));
});

test('workspace resolution validates paths for new chats', async (t) => {
  const { root, outside } = await fixture(t);
  const browser = createWorkspaceBrowser({ roots: [root], home: root });
  assert.equal(browser.resolveWorkspace(root), root);
  assert.equal(browser.resolveWorkspace(path.join(root, 'Alpha')), path.join(root, 'Alpha'));
  assert.equal(browser.resolveWorkspace('~/beta'), path.join(root, 'beta'));
  expectHostError(() => browser.resolveWorkspace(outside), 'workspace-invalid');
  expectHostError(() => browser.resolveWorkspace(path.join(root, 'nope')), 'not-found');
  assert.equal(browser.isAllowed(path.join(root, 'x', '..', 'Alpha')), true);
  assert.equal(browser.isAllowed(outside), false);
  assert.equal(browser.isAllowed(''), false);
  const workspace = browser.toWorkspace(path.join(root, 'beta'), { known: true });
  assert.deepEqual(workspace, workspaceFromPath(path.join(root, 'beta'), { known: true, exists: true }));
  assert.deepEqual(browser.roots, [root]);

  // Default browse root falls back to the first configured root when home is outside.
  const other = createWorkspaceBrowser({ roots: [root], home: outside });
  assert.equal(other.browse().path, root);

  // Multiple roots: a directory in the second root is allowed, a parent crossing is null.
  const multi = createWorkspaceBrowser({ roots: [root, outside], home: root });
  assert.equal(multi.browse({ path: outside }).path, outside);
  assert.equal(multi.browse({ path: outside }).parent, null);

  assert.throws(() => createWorkspaceBrowser({ roots: [] }), TypeError);
  assert.throws(() => createWorkspaceBrowser({ roots: [root], maxEntries: 0 }), TypeError);
});

test('browse results normalize', () => {
  assert.deepEqual(normalizeBrowseResult({ path: '/home/me', parent: null, entries: [{ name: 'a', path: '/home/me/a', isDirectory: true }] }), {
    path: '/home/me',
    parent: null,
    entries: [{ name: 'a', path: '/home/me/a', isDirectory: true }],
  });
  assert.equal(normalizeBrowseResult({ path: '/x', entries: [], truncated: true }).truncated, true);
  assert.throws(() => normalizeBrowseResult({ entries: [] }), TypeError);
  assert.throws(() => normalizeBrowseResult({ path: '/x', entries: [{}] }), TypeError);
});
