/**
 * Cross-host conformance: the private-LAN peer policy shared by the DSH and
 * Pi hosts (both construct HostServer with hosts/shared createPeerGuard).
 *
 * The host tests above prove a host actually applies the guard to HTTP and
 * WebSocket upgrades (loopback disabled); this test pins the address classes
 * the guard must accept and reject for public/CGNAT/overlay peers.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { createPeerGuard, isPrivateIp } from '../../hosts/shared/src/index.js';

test('shared peer guard accepts private LAN ranges and rejects public, CGNAT, multicast and malformed peers', () => {
  const guard = createPeerGuard({ allowLoopback: true });
  const allowed = [
    '192.168.0.15',
    '10.1.2.3',
    '172.16.5.4',
    '172.31.255.254',
    '169.254.10.20',
    '127.0.0.1',
    '::1',
    'fd12:3456::1',
    'fe80::1',
    '::ffff:192.168.0.15',
    '::ffff:10.0.0.1',
  ];
  for (const address of allowed) assert.equal(guard(address), true, `${address} should be accepted`);

  const rejected = [
    '8.8.8.8',
    '1.1.1.1',
    '100.64.0.1', // CGNAT / overlay range
    '100.127.1.2', // CGNAT end of range
    '172.15.255.255', // just below 172.16.0.0/12
    '172.32.0.1', // just above 172.31.255.255
    '224.0.0.251', // multicast (mDNS)
    '0.0.0.0', // unspecified
    '255.255.255.255', // broadcast
    'not-an-ip',
    '',
  ];
  for (const address of rejected) assert.equal(guard(address), false, `${address} should be rejected`);

  // Loopback is allowed by default and can be disabled per host (the DSH and
  // Pi conformance tests start such hosts and observe HTTP/WS 403 rejections).
  const noLoopback = createPeerGuard({ allowLoopback: false });
  for (const address of ['127.0.0.1', '::1', '::ffff:127.0.0.1']) {
    assert.equal(noLoopback(address), false, `${address} must be rejected when loopback is disabled`);
  }
  assert.equal(noLoopback('192.168.0.15'), true);
  assert.equal(noLoopback('::ffff:10.0.0.5'), true);
  assert.equal(noLoopback('100.64.0.1'), false);

  // IPv4-mapped IPv6 addresses are unwrapped before the check.
  assert.equal(isPrivateIp('::ffff:192.168.0.15'), true);
  assert.equal(isPrivateIp('::ffff:8.8.8.8'), false);
  assert.equal(isPrivateIp('100.64.0.1'), false);
});
