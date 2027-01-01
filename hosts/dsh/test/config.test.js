import test from 'node:test';
import assert from 'node:assert/strict';
import os from 'node:os';
import path from 'node:path';
import { CAPABILITY_KEYS, DEFAULT_PORTS, normalizeCapabilities } from '../../shared/src/index.js';
import {
  DSH_DEFAULT_CAPABILITIES,
  DSH_HARNESS,
  DSH_HOST_VERSION,
  computeDshCapabilities,
  defaultDshPaths,
  resolveDshConfig,
} from '../src/config.js';

test('DSH config defaults point at port 3083, the dsh PIN file and the home roots', () => {
  const home = path.join(os.tmpdir(), 'agentlan-dsh-config-home');
  const config = resolveDshConfig({ home }, {});
  assert.equal(DSH_HARNESS, 'dsh');
  assert.equal(DSH_HOST_VERSION, '0.1.0');
  assert.equal(config.port, 3083);
  assert.equal(config.port, DEFAULT_PORTS.dsh);
  assert.equal(config.bind, '0.0.0.0');
  assert.equal(config.name, os.hostname());
  assert.equal(config.pinFile, path.join(home, '.config', 'agentlan', 'dsh', 'pin'));
  assert.equal(config.dataDir, path.join(home, '.config', 'agentlan', 'dsh'));
  assert.equal(config.uploadsDir, path.join(home, '.config', 'agentlan', 'dsh', 'uploads'));
  assert.deepEqual(config.roots, [home]);
  assert.equal(config.home, home);
  assert.equal(config.pairingPage, true);
  assert.equal(config.printPairing, true);
  assert.equal(config.mdns, true);
  assert.equal(config.allowLoopback, true);
  assert.equal(config.hostVersion, '0.1.0');
  assert.equal(config.sessionCreateTimeoutMs, 18_000);
  assert.deepEqual(config.capabilities, {});
  assert.deepEqual(defaultDshPaths('/home/example'), {
    dataDir: '/home/example/.config/agentlan/dsh',
    pinFile: '/home/example/.config/agentlan/dsh/pin',
    uploadsDir: '/home/example/.config/agentlan/dsh/uploads',
  });
});

test('env overrides apply and explicit config wins over env', () => {
  const home = path.join(os.tmpdir(), 'agentlan-dsh-config-env');
  const env = {
    AGENTLAN_DSH_PORT: '3999',
    AGENTLAN_DSH_BIND: '127.0.0.1',
    AGENTLAN_DSH_NAME: 'Env DSH',
    AGENTLAN_DSH_PIN_FILE: path.join(home, 'custom-pin'),
    AGENTLAN_DSH_DATA_DIR: path.join(home, 'custom-data'),
  };
  const fromEnv = resolveDshConfig({ home }, env);
  assert.equal(fromEnv.port, 3999);
  assert.equal(fromEnv.bind, '127.0.0.1');
  assert.equal(fromEnv.name, 'Env DSH');
  assert.equal(fromEnv.pinFile, path.join(home, 'custom-pin'));
  assert.equal(fromEnv.dataDir, path.join(home, 'custom-data'));
  assert.equal(fromEnv.uploadsDir, path.join(home, 'custom-data', 'uploads'));

  const fromConfig = resolveDshConfig(
    { home, port: 4000, bind: '127.0.0.1', name: 'Config DSH', pinFile: '~/my-pin', dataDir: '~/my-data' },
    env,
  );
  assert.equal(fromConfig.port, 4000);
  assert.equal(fromConfig.name, 'Config DSH');
  assert.equal(fromConfig.pinFile, path.join(home, 'my-pin'));
  assert.equal(fromConfig.dataDir, path.join(home, 'my-data'));
});

test('DH config validates ports and normalizes option shapes', () => {
  assert.equal(resolveDshConfig({ port: 0 }, {}).port, 0);
  assert.equal(resolveDshConfig({ port: '65535' }, {}).port, 65535);
  assert.throws(() => resolveDshConfig({ port: 'abc' }, {}), TypeError);
  assert.throws(() => resolveDshConfig({ port: 70000 }, {}), TypeError);
  assert.throws(() => resolveDshConfig({ port: -1 }, {}), TypeError);
  assert.throws(() => resolveDshConfig([], {}), TypeError);
  assert.throws(() => resolveDshConfig({ roots: [5] }, {}), TypeError);

  const custom = resolveDshConfig(
    {
      home: '/tmp/agentlan-home',
      mdns: false,
      printPairing: false,
      pairingPage: false,
      roots: ['~/first', '/abs/second'],
      upload: { maxFiles: 2 },
      httpRateLimit: false,
      logLevel: 'debug',
      sessionCreateTimeoutMs: 250,
      capabilities: { delete: true },
    },
    {},
  );
  assert.equal(custom.mdns, false);
  assert.equal(custom.printPairing, false);
  assert.equal(custom.pairingPage, false);
  assert.deepEqual(custom.roots, ['/tmp/agentlan-home/first', '/abs/second']);
  assert.deepEqual(custom.upload, { maxFiles: 2 });
  assert.equal(custom.httpRateLimit, false);
  assert.equal(custom.logLevel, 'debug');
  assert.equal(custom.sessionCreateTimeoutMs, 250);
  assert.deepEqual(custom.capabilities, { delete: true });
  assert.throws(() => resolveDshConfig({ sessionCreateTimeoutMs: 0 }, {}), TypeError);
  assert.throws(() => resolveDshConfig({ sessionCreateTimeoutMs: 'soon' }, {}), TypeError);

  const mdnsObject = resolveDshConfig({ mdns: { hostLabel: 'desk', addresses: ['192.168.0.15'] } }, {});
  assert.deepEqual(mdnsObject.mdns, { hostLabel: 'desk', addresses: ['192.168.0.15'] });
});

test('DSH default capabilities match the implemented core and the shared key set', () => {
  assert.deepEqual(Object.keys(DSH_DEFAULT_CAPABILITIES).sort(), [...CAPABILITY_KEYS].sort());
  const caps = normalizeCapabilities(DSH_DEFAULT_CAPABILITIES);
  assert.equal(caps.rename, true);
  assert.equal(caps.delete, false);
  assert.equal(caps.pin, true);
  assert.equal(caps.archive, true);
  assert.equal(caps.search, true);
  assert.equal(caps.create, true);
  assert.equal(caps.browse, true);
  assert.equal(caps.editMessage, false);
  assert.equal(caps.retryMessage, false);
  assert.equal(caps.stop, true);
  assert.equal(caps.interactions, true);
  assert.equal(caps.alerts, true);
  assert.equal(caps.deliveryTicks, true);
  assert.equal(caps.liveFollow, true);
  assert.equal(caps.sandboxPolicy, true);
  assert.equal(caps.agentUpdates, true);
  assert.equal(caps.autocomplete, true);
  assert.equal(caps.hostCommands, true);
  assert.equal(caps.queue, true);
  assert.equal(caps.steer, true);
  for (const value of Object.values(caps)) assert.equal(typeof value, 'boolean');
});

test('computed capabilities follow service availability, catalog and overrides', () => {
  const models = [{ id: 'p/m', label: 'M' }];
  const thinking = [{ id: 'low', label: 'Low' }];
  const all = computeDshCapabilities({ available: {}, models, thinking });
  assert.equal(all.rename, true);
  assert.equal(all.browse, true);
  assert.equal(all.files, true);
  assert.equal(all.pin, true);
  assert.equal(all.archive, true);
  assert.equal(all.modelPicker, true);
  assert.equal(all.thinkingPicker, true);
  assert.equal(all.sandboxPolicy, true);
  assert.equal(all.agentUpdates, true);
  assert.equal(all.autocomplete, true);
  assert.equal(all.hostCommands, true);
  assert.equal(all.queue, true);
  assert.equal(all.steer, true);

  const limited = computeDshCapabilities({
    available: { rename: false, workspace: false, browse: false, files: false, images: false, search: false, interactions: false, sandbox: false, autocomplete: false, hostCommands: false },
    models: [],
    thinking: [],
  });
  assert.equal(limited.rename, false);
  assert.equal(limited.pin, false);
  assert.equal(limited.archive, false);
  assert.equal(limited.browse, false);
  assert.equal(limited.files, false);
  assert.equal(limited.images, false);
  assert.equal(limited.search, false);
  assert.equal(limited.modelPicker, false);
  assert.equal(limited.thinkingPicker, false);
  assert.equal(limited.delete, false);
  assert.equal(limited.interactions, false);
  assert.equal(limited.alerts, true);
  assert.equal(limited.sandboxPolicy, false);
  assert.equal(limited.autocomplete, false);
  assert.equal(limited.hostCommands, false);
  assert.equal(limited.queue, true);
  assert.equal(limited.steer, true);

  const overridden = computeDshCapabilities({
    available: {},
    capabilities: { delete: true, rename: false, deliveryTicks: true, modelPicker: true, sandboxPolicy: false, agentUpdates: false, autocomplete: false, hostCommands: false, queue: false, steer: false, unknownFlag: true },
    models: [],
    thinking: [{ id: 'low', label: 'Low' }],
  });
  assert.equal(overridden.delete, true);
  assert.equal(overridden.rename, false);
  assert.equal(overridden.deliveryTicks, true);
  assert.equal(overridden.modelPicker, false);
  assert.equal(overridden.thinkingPicker, true);
  assert.equal(overridden.sandboxPolicy, false, 'explicit config can disable the sandbox policy capability');
  assert.equal(overridden.queue, false, 'explicit config can disable queueing');
  assert.equal(overridden.steer, false, 'explicit config can disable steering');
  assert.equal(overridden.agentUpdates, false, 'explicit config can disable agent updates');
  assert.equal(overridden.autocomplete, false, 'explicit config can disable skill autocomplete');
  assert.equal(overridden.hostCommands, false, 'explicit config can disable host commands');
  assert.ok(!('unknownFlag' in overridden));
});
