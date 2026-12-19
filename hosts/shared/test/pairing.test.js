import test from 'node:test';
import assert from 'node:assert/strict';
import { formatPairingUri, parsePairingUri } from '../src/index.js';

test('pairing URIs round-trip with name, IPv4 and IPv6 hosts', () => {
  const uri = formatPairingUri({ host: '192.168.0.15', port: 3083, pin: '012345', harness: 'dsh', name: 'Desk DSH' });
  assert.equal(uri, 'agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=012345&harness=dsh&name=Desk+DSH');
  assert.deepEqual(parsePairingUri(uri), {
    host: '192.168.0.15',
    port: 3083,
    pin: '012345',
    harness: 'dsh',
    knownHarness: true,
    name: 'Desk DSH',
  });
  const pi = parsePairingUri(formatPairingUri({ host: '192.168.0.15', port: 7691, pin: '999999', harness: 'pi' }));
  assert.equal(pi.knownHarness, true);
  assert.ok(!('name' in pi));

  const ipv6 = parsePairingUri(formatPairingUri({ host: '[fd00::15]', port: 3083, pin: '123456', harness: 'dsh' }));
  assert.equal(ipv6.host, '[fd00::15]');

  const future = parsePairingUri(formatPairingUri({ host: 'pc.local', port: 4000, pin: '123456', harness: 'future-harness' }));
  assert.equal(future.harness, 'future-harness');
  assert.equal(future.knownHarness, false);
});

test('pairing URI validation rejects malformed values', () => {
  assert.throws(() => formatPairingUri({ host: '192.168.0.1', port: 0, pin: '123456', harness: 'dsh' }), TypeError);
  assert.throws(() => formatPairingUri({ host: '192.168.0.1', port: 3083, pin: '12345', harness: 'dsh' }), TypeError);
  assert.throws(() => formatPairingUri({ host: '192.168.0.1', port: 3083, pin: 'abcdef', harness: 'dsh' }), TypeError);
  assert.throws(() => formatPairingUri({ host: '192.168.0.1', port: 3083, pin: '123456', harness: 'DSH' }), TypeError);
  assert.throws(() => formatPairingUri({ host: 'http://192.168.0.1', port: 3083, pin: '123456', harness: 'dsh' }), TypeError);

  assert.throws(() => parsePairingUri('http://pair?host=1.2.3.4&port=1&pin=123456&harness=dsh'), TypeError);
  assert.throws(() => parsePairingUri('agentlan://pair?v=2&host=192.168.0.1&port=3083&pin=123456&harness=dsh'), TypeError);
  assert.throws(() => parsePairingUri('agentlan://pair?v=1&host=192.168.0.1&port=abc&pin=123456&harness=dsh'), TypeError);
  assert.throws(() => parsePairingUri('agentlan://pair?v=1&host=192.168.0.1&port=70000&pin=123456&harness=dsh'), TypeError);
  assert.throws(() => parsePairingUri('agentlan://pair?v=1&host=192.168.0.1&port=3083&pin=123&harness=dsh'), TypeError);
  assert.throws(() => parsePairingUri('agentlan://pair?v=1&host=192.168.0.1&port=3083&pin=123456'), TypeError);
  assert.throws(() => parsePairingUri(42), TypeError);
});
