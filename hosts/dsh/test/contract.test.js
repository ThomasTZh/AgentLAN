/**
 * Documentation and package contract checks for hosts/dsh.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { CAPABILITY_KEYS } from '../../shared/src/index.js';
import { DSH_DEFAULT_CAPABILITIES, DSH_HARNESS } from '../src/config.js';

const readmeUrl = new URL('../README.md', import.meta.url);
const packageUrl = new URL('../package.json', import.meta.url);
const patchUrl = new URL('../cordis.patch.yml', import.meta.url);
const servicesUrl = new URL('../src/cordis-services.js', import.meta.url);
const adapterUrl = new URL('../src/adapter.js', import.meta.url);
const pluginUrl = new URL('../src/plugin.js', import.meta.url);
const hostUrl = new URL('../src/host.js', import.meta.url);

async function load() {
  const [readme, packageJson, patch, services, adapter, plugin, host] = await Promise.all([
    readFile(readmeUrl, 'utf8'),
    readFile(packageUrl, 'utf8').then((text) => JSON.parse(text)),
    readFile(patchUrl, 'utf8'),
    readFile(servicesUrl, 'utf8'),
    readFile(adapterUrl, 'utf8'),
    readFile(pluginUrl, 'utf8'),
    readFile(hostUrl, 'utf8'),
  ]);
  return { readme, packageJson, patch, services, adapter, plugin, host };
}

test('package is a dependency-free DSH bundle for the AgentLAN host', async () => {
  const { packageJson } = await load();
  assert.equal(packageJson.name, '@agentlan/dsh-host');
  assert.equal(packageJson.type, 'module');
  assert.equal(packageJson.engines.node, '>=22');
  assert.equal(packageJson.dependencies, undefined);
  assert.equal(packageJson.scripts.test, 'node --test');
  assert.equal(packageJson.dsh?.bundle?.patch, './cordis.patch.yml');
  assert.equal(packageJson.main, './src/index.js');
  assert.ok(packageJson.files.includes('cordis.patch.yml'));
  assert.ok(packageJson.files.includes('README.md'));
  assert.equal(packageJson.exports['.'], './src/index.js');
});

test('cordis.patch.yml inserts the plugin row on port 3083', async () => {
  const { patch } = await load();
  assert.match(patch, /^- insert:/m);
  assert.match(patch, /id: agentlan-dsh-host/);
  assert.match(patch, /name: '@agentlan\/dsh-host'/);
  assert.match(patch, /port: 3083/);
});

test('plugin entry exports the Cordis contract and binds the real DSH services', async () => {
  const { plugin, services, adapter, host } = await load();
  assert.match(plugin, /export const name = 'agentlan-dsh-host'/);
  assert.match(plugin, /export const inject = \['sessionController', 'workspaceRegistry', 'agents'\]/);
  assert.match(plugin, /export function apply\(ctx/);
  assert.match(plugin, /export function startDshPlugin\(ctx/);
  assert.match(plugin, /createCordisServices\(ctx/);
  assert.match(plugin, /createDshHost\(/);
  assert.match(plugin, /ctx\.effect\(/);

  for (const token of [
    "readService(ctx, 'sessionController')",
    "readService(ctx, 'workspaceRegistry')",
    "readService(ctx, 'directoryPickerController')",
    "readService(ctx, 'fileUploads')",
    "readService(ctx, 'sessionQuery')",
    "readService(ctx, 'agentDefaultModel')",
    "readService(ctx, 'agents')",
    "'session/event'",
    "'agent/assistant-stream'",
    "'agent/status'",
    'mode: \'queue\'',
    '.readSession(',
    '.listSessions(',
    '.readTitleSnapshots(',
    '.uploadStream(',
    '.archiveSession(',
    '.pinSession(',
    '.modelCatalog(',
    '.selectModel(',
  ]) {
    assert.ok(services.includes(token), `cordis-services.js must bind ${token}`);
  }
  assert.match(adapter, /export class DshAdapter/);
  assert.match(adapter, /hostAdapter = \{/);
  assert.match(host, /createHostServer\(/);
  assert.match(host, /adapter: adapter\.hostAdapter/);
  assert.match(host, /createPairingHttpHandler/);
  assert.match(host, /renderConsolePairing/);
  assert.equal(DSH_HARNESS, 'dsh');
});

test('README documents the DSH helper install, configuration, pairing and limitations accurately', async () => {
  const { readme } = await load();
  const required = [
    'default port **3083**',
    '~/.config/agentlan/dsh/pin',
    'http://127.0.0.1:3083/pair',
    '@agentlan/dsh-host',
    'cordis.patch.yml',
    'scripts/install-into-profile.sh',
    'pnpm add -w',
    'pnpm remove -w',
    'Uninstall',
    'Start / activate',
    'node --test',
    'AGENTLAN_DSH_PORT',
    'AGENTLAN_DSH_BIND',
    'AGENTLAN_DSH_NAME',
    'AGENTLAN_DSH_PIN_FILE',
    'AGENTLAN_DSH_DATA_DIR',
    'mode `0600`',
    'loopback only',
    'QR fields',
    'does not render a QR bitmap',
    'sessionController',
    'workspaceRegistry',
    'directoryPickerController',
    'fileUploads',
    'sessionQuery',
    'agent/assistant-stream',
    'session/event',
    '0.2.1-rc.2',
    'delete',
    'editMessage',
    'retryMessage',
    'deliveryTicks',
    'No queue or steer',
    'DSH keeps its web UI',
    'Confirmed',
  ];
  // Capability rows in the README table.
  for (const row of [
    '| `rename`, `pin`, `archive` | `true` |',
    '| `delete` | `false` |',
    '| `editMessage`, `retryMessage` | `false` |',
    '| `stop`, `alerts`, `liveFollow` | `true` |',
    '| `deliveryTicks` | `false` |',
  ]) {
    assert.ok(readme.includes(row), `README must document capability row ${row}`);
  }
  for (const token of required.filter((entry) => entry !== 'Confirmed')) {
    assert.ok(readme.includes(token), `hosts/dsh README must include: ${token}`);
  }
});

test('DSH capability defaults cover every shared capability key', () => {
  assert.deepEqual(Object.keys(DSH_DEFAULT_CAPABILITIES).sort(), [...CAPABILITY_KEYS].sort());
  assert.equal(DSH_DEFAULT_CAPABILITIES.delete, false);
  assert.equal(DSH_DEFAULT_CAPABILITIES.editMessage, false);
  assert.equal(DSH_DEFAULT_CAPABILITIES.retryMessage, false);
  assert.equal(DSH_DEFAULT_CAPABILITIES.interactions, true);
  assert.equal(DSH_DEFAULT_CAPABILITIES.deliveryTicks, false);
  assert.equal(DSH_DEFAULT_CAPABILITIES.rename, true);
  assert.equal(DSH_DEFAULT_CAPABILITIES.pin, true);
  assert.equal(DSH_DEFAULT_CAPABILITIES.archive, true);
});
