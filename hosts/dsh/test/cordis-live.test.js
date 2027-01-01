/**
 * DSH live-shape regression tests for two shipped-profile conditions:
 *   1. DSH 0.4 mounts ctx.sessionSearch, but a deployment can leave the
 *      provider disabled/unavailable; the controller searchStream then ends
 *      with `available: false` (and legacy controller.search throws
 *      gateway/internal SESSION_QUERY_SEARCH_DISABLED). AgentLAN search must
 *      still work through the bounded literal fallback.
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

test('live DSH shapes: disabled search provider and a native picker still serve search and workspace browse', async (t) => {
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
  assert.equal(fixture.calls.searchProvider, 0, 'the disabled search provider is not called');
  assert.equal(fixture.calls.search, 0, 'the fallback scan answers without a legacy controller.search');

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

test('live DSH catalog events refresh the catalog and broadcast a catalog event through the plugin', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
  t.after(() => state.stop());

  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  const auth = await login(baseUrl, state.host.auth.getPin());
  assert.equal(auth.status, 200);
  const client = await connectWs(`ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  const flash = hello.models.find((model) => model.id === 'deepseek-official/deepseek-flash');
  assert.deepEqual(flash.thinking.map((level) => [level.id, level.label]), [
    ['low', 'Low'],
    ['medium', 'Medium'],
    ['high', 'High'],
  ]);

  fixture.setModelCatalog({
    default: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'off' },
    groups: [
      {
        id: 'deepseek-official',
        name: 'DeepSeek',
        models: [
          {
            id: 'deepseek-flash',
            name: 'DeepSeek Flash',
            reasoning: {
              efforts: [
                { id: 'off', name: 'Off' },
                { id: 'low', name: 'Low' },
                { id: 'high', name: 'High' },
                { id: 'max', name: 'Max' },
              ],
              defaultEffort: 'low',
            },
          },
        ],
      },
      {
        id: 'acme-cloud',
        name: 'Acme Cloud',
        models: [
          {
            id: 'unseen-1',
            name: 'Unseen One',
            reasoning: {
              efforts: [
                { id: 'turbo', name: 'Turbo' },
                { id: 'zen', name: 'Zen' },
                { id: 'quantum', name: 'Quantum' },
              ],
              defaultEffort: 'zen',
            },
          },
          { id: 'silent', name: 'Silent Model' },
        ],
      },
    ],
  });
  fixture.emitCordisEvent('llm/adapters-updated');

  const catalogEvent = await client.waitFor((message) => message.type === 'catalog', 3000);
  assert.equal('sessionId' in catalogEvent, false);
  assert.deepEqual(
    catalogEvent.models.find((model) => model.id === 'deepseek-official/deepseek-flash').thinking.map((level) => [level.id, level.label]),
    [
      ['off', 'Off'],
      ['low', 'Low'],
      ['high', 'High'],
      ['max', 'Max'],
    ],
  );
  assert.deepEqual(
    catalogEvent.models.find((model) => model.id === 'acme-cloud/unseen-1').thinking.map((level) => [level.id, level.label]),
    [
      ['turbo', 'Turbo'],
      ['zen', 'Zen'],
      ['quantum', 'Quantum'],
    ],
  );
  assert.deepEqual(
    catalogEvent.models.find((model) => model.id === 'acme-cloud/silent').thinking,
    [],
  );
  assert.equal(catalogEvent.capabilities.modelPicker, true);
  assert.equal(catalogEvent.capabilities.thinkingPicker, true);

  // /info reflects the refreshed capabilities and a fresh connection sees the new hello catalog.
  const info = await fetch(`${baseUrl}/agentlan/v1/info`).then((response) => response.json());
  assert.equal(info.capabilities.modelPicker, true);
  const second = await connectWs(`ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`, auth.cookie);
  t.after(() => second.close());
  const secondHello = await second.waitFor((message) => message.type === 'hello');
  assert.deepEqual(
    secondHello.models.find((model) => model.id === 'deepseek-official/deepseek-flash').thinking.map((level) => level.id),
    ['off', 'low', 'high', 'max'],
  );
  assert.deepEqual(
    secondHello.models.find((model) => model.id === 'acme-cloud/unseen-1').thinking.map((level) => [level.id, level.label]),
    [
      ['turbo', 'Turbo'],
      ['zen', 'Zen'],
      ['quantum', 'Quantum'],
    ],
  );
  await second.close();
});
