/**
 * DSH live-shape regression tests for two shipped-profile conditions:
 *   1. The real DSH 0.2.1-rc.2 web profile mounts session-query-sqlite with
 *      openAt "never", so sessionController.search throws gateway/internal
 *      (SESSION_QUERY_SEARCH_DISABLED). AgentLAN search must still work.
 *   2. The adaptive directory picker resolves to "native" on a desktop host,
 *      so directoryPickerController.list refuses with directory-picker/unavailable
 *      ("the composed picker serves native"). AgentLAN browse must still work.
 *
 * These run the real Cordis service shapes (fixture) through the real plugin,
 * HTTP/WebSocket host and protocol client. No live DSH or model is needed.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import os from 'node:os';
import path from 'node:path';
import { connectWs, login } from '../../shared/test-support/harness.js';
import { startDshPlugin } from '../src/plugin.js';
import { createFakeDshCordis } from '../test-support/cordis-fixture.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function pluginConfig(fixture) {
  return {
    port: 0,
    bind: '127.0.0.1',
    home: fixture.home,
    roots: [fixture.home],
    pinFile: fixture.home + '/.config/agentlan/dsh/pin',
    dataDir: fixture.home + '/.config/agentlan/dsh',
    printPairing: false,
    mdns: false,
    logLevel: 'info',
  };
}

test('live DSH shapes: disabled FTS search and a native picker still serve search and workspace browse', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  fixture.setSearchMode('disabled');
  fixture.setDirectoryPickerKind('native');
  const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
  t.after(() => state.stop());

  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  const auth = await login(baseUrl, state.host.auth.getPin());
  assert.equal(auth.status, 200);
  const client = await connectWs(`ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.search, true);
  assert.equal(hello.capabilities.browse, true);

  // Content search works without DSH full-text search via the
  // provider-independent sessionQuery.filterEvents scan.
  const content = await client.request('sessions.search', { query: 'Hi from DSH' });
  assert.deepEqual(content.results.map((result) => [result.session.id, result.match]), [['dsh_s1', 'content']]);
  assert.match(content.results[0].snippet, /Hi from DSH/);
  const caseInsensitive = await client.request('sessions.search', { query: 'hello from dsh' });
  assert.deepEqual(caseInsensitive.results.map((result) => result.session.id), ['dsh_s1']);
  const title = await client.request('sessions.search', { query: 'first chat' });
  assert.equal(title.results[0].session.id, 'dsh_s1');
  assert.equal(title.results[0].match, 'title');
  const none = await client.request('sessions.search', { query: 'zz-no-such-text' });
  assert.deepEqual(none.results, []);
  assert.equal(fixture.calls.search, 1, 'the disabled DSH search is attempted once, then the fallback scan is used');

  // workspace.browse works without the DSH browse picker, bounded by roots.
  const root = await client.request('workspace.browse', {});
  assert.equal(root.path, fixture.home);
  assert.equal(root.parent, null);
  assert.deepEqual(root.entries.map((entry) => entry.name), ['proj-a', 'proj-b']);
  const project = await client.request('workspace.browse', { path: fixture.projectA });
  assert.equal(project.path, fixture.projectA);
  assert.equal(project.parent, fixture.home);
  assert.deepEqual(project.entries.map((entry) => entry.name), ['nested']);
  const outside = await client.sendCommand('workspace.browse', { path: os.tmpdir() });
  assert.equal(outside.type, 'error');
  assert.equal(outside.code, 'workspace-invalid');
  const missing = await client.sendCommand('workspace.browse', { path: path.join(fixture.home, 'missing') });
  assert.equal(missing.code, 'not-found');
  assert.equal(fixture.calls.directoryPickerList, 0, 'the native DSH picker is never asked to list');

  // A folder reached through the host-side browser still creates chats.
  const created = await client.request('sessions.create', { workspaceId: fixture.projectA });
  assert.equal(created.session.workspaceId, fixture.projectA);
  await sleep(20);
  assert.equal(client.pending(), 0);
});
