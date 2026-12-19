import test from 'node:test';
import assert from 'node:assert/strict';
import { createPeerGuard, isIPv4, isLoopback, isPrivateIp, normalizeIp } from '../src/index.js';

test('address normalization unwraps mapped IPv6, zones and brackets', () => {
  assert.equal(normalizeIp('::ffff:192.168.1.5'), '192.168.1.5');
  assert.equal(normalizeIp('::FFFF:10.0.0.2'), '10.0.0.2');
  assert.equal(normalizeIp('[fe80::1]'), 'fe80::1');
  assert.equal(normalizeIp('fe80::1%eth0'), 'fe80::1');
  assert.equal(normalizeIp('192.168.0.15'), '192.168.0.15');
  assert.equal(normalizeIp(undefined), null);
  assert.equal(normalizeIp(42), null);
});

test('IPv4 and loopback detection', () => {
  assert.equal(isIPv4('192.168.0.15'), true);
  assert.equal(isIPv4('0.0.0.0'), true);
  assert.equal(isIPv4('255.255.255.255'), true);
  assert.equal(isIPv4('192.168.01.1'), false);
  assert.equal(isIPv4('192.168.0.256'), false);
  assert.equal(isIPv4('192.168.0'), false);
  assert.equal(isLoopback('127.0.0.1'), true);
  assert.equal(isLoopback('127.9.9.9'), true);
  assert.equal(isLoopback('::1'), true);
  assert.equal(isLoopback('::ffff:127.0.0.1'), true);
  assert.equal(isLoopback('192.168.0.1'), false);
  assert.equal(isLoopback('fe80::1'), false);
});

test('private LAN addresses are accepted and public or overlay addresses rejected', () => {
  const accepted = [
    '10.0.0.1',
    '10.255.255.254',
    '172.16.0.1',
    '172.31.255.254',
    '192.168.0.1',
    '192.168.255.254',
    '169.254.10.20',
    '127.0.0.1',
    '::1',
    'fe80::1',
    'fd12:3456:789a::1',
    'fc00::1',
    '::ffff:192.168.1.4',
    '::ffff:10.1.2.3',
  ];
  for (const address of accepted) assert.equal(isPrivateIp(address), true, address);

  const rejected = [
    '8.8.8.8',
    '1.1.1.1',
    '192.169.0.1',
    '172.15.255.255',
    '172.32.0.1',
    '11.0.0.1',
    '100.64.0.1',
    '100.71.43.252',
    '203.0.113.5',
    '0.0.0.0',
    '224.0.0.251',
    '2001:db8::1',
    '2606:4700::1',
    '::ffff:8.8.8.8',
    '::ffff:100.64.0.1',
    'not-an-ip',
    '',
    undefined,
    null,
  ];
  for (const address of rejected) assert.equal(isPrivateIp(address), false, String(address));
});

test('peer guard rejects loopback when disabled and supports custom allow lists', () => {
  const guard = createPeerGuard();
  assert.equal(guard('192.168.0.15'), true);
  assert.equal(guard('::ffff:10.0.0.4'), true);
  assert.equal(guard('127.0.0.1'), true);
  assert.equal(guard('8.8.8.8'), false);
  assert.equal(guard(undefined), false);

  const strict = createPeerGuard({ allowLoopback: false });
  assert.equal(strict('127.0.0.1'), false);
  assert.equal(strict('::1'), false);
  assert.equal(strict('192.168.0.15'), true);

  const custom = createPeerGuard({ allowLoopback: false, allow: (ip) => ip === '100.64.1.2' });
  assert.equal(custom('100.64.1.2'), true);
  assert.equal(custom('100.64.1.3'), false);
  const throwing = createPeerGuard({ allow: () => { throw new Error('boom'); } });
  assert.equal(throwing('192.168.0.15'), true);
  assert.equal(throwing('8.8.8.8'), false);
});
