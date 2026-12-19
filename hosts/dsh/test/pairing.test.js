import test from 'node:test';
import assert from 'node:assert/strict';
import {
  createPairingHttpHandler,
  createPairingInfo,
  renderConsolePairing,
  renderPairingHtml,
} from '../src/pairing.js';

function info(overrides = {}) {
  return createPairingInfo({
    name: 'Desk DSH',
    harness: 'dsh',
    port: 3083,
    pin: '012345',
    addresses: ['192.168.0.15', '10.0.0.8', '192.168.0.15'],
    pinFile: '/home/me/.config/agentlan/dsh/pin',
    ...overrides,
  });
}

function fakeResponse() {
  return {
    statusCode: 0,
    headers: {},
    body: '',
    writableEnded: false,
    destroyed: false,
    setHeader(name, value) {
      this.headers[name.toLowerCase()] = value;
    },
    end(chunk) {
      if (chunk !== undefined) this.body += Buffer.isBuffer(chunk) ? chunk.toString('utf8') : String(chunk);
      this.writableEnded = true;
    },
  };
}

test('pairing info builds URIs and QR fields for each LAN address', () => {
  const pairing = info();
  assert.equal(pairing.name, 'Desk DSH');
  assert.equal(pairing.harness, 'dsh');
  assert.equal(pairing.protocol, 1);
  assert.equal(pairing.port, 3083);
  assert.equal(pairing.pin, '012345');
  assert.equal(pairing.pinFile, '/home/me/.config/agentlan/dsh/pin');
  assert.deepEqual(pairing.addresses, ['192.168.0.15', '10.0.0.8']);
  assert.equal(pairing.uris.length, 2);
  assert.equal(pairing.primaryUri, 'agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=012345&harness=dsh&name=Desk+DSH');
  assert.equal(pairing.uris[1].uri, 'agentlan://pair?v=1&host=10.0.0.8&port=3083&pin=012345&harness=dsh&name=Desk+DSH');
  assert.deepEqual(pairing.qrFields, [
    { uri: pairing.uris[0].uri, host: '192.168.0.15', port: 3083, pin: '012345', harness: 'dsh', name: 'Desk DSH' },
    { uri: pairing.uris[1].uri, host: '10.0.0.8', port: 3083, pin: '012345', harness: 'dsh', name: 'Desk DSH' },
  ]);
  assert.deepEqual(pairing.mdns, {
    service: '_agentlan._tcp.local',
    txt: { version: '1', harness: 'dsh', name: 'Desk DSH' },
  });

  const noAddresses = info({ addresses: [] });
  assert.deepEqual(noAddresses.uris, []);
  assert.equal(noAddresses.primaryUri, undefined);
  assert.deepEqual(noAddresses.qrFields, []);
  const noMdns = info({ mdns: false });
  assert.equal(noMdns.mdns, null);
  assert.throws(() => info({ port: 0 }), TypeError);
  assert.throws(() => info({ port: 70000 }), TypeError);
  assert.throws(() => info({ pin: '12345' }), TypeError);
});

test('pairing HTML escapes values and shows the PIN, addresses, URI and fields', () => {
  const pairing = info({ name: 'Desk <DSH> & "friends"' });
  const html = renderPairingHtml(pairing);
  assert.match(html, /^<!doctype html>/);
  assert.ok(html.includes('Desk &lt;DSH&gt; &amp; &quot;friends&quot;'));
  assert.ok(!html.includes('<DSH>'));
  assert.ok(html.includes('data-pin="012345"'));
  assert.ok(html.includes('data-port="3083"'));
  assert.ok(html.includes('data-harness="dsh"'));
  assert.ok(html.includes('192.168.0.15'));
  assert.ok(html.includes('10.0.0.8'));
  assert.ok(html.includes(pairing.primaryUri.replace(/&/g, '&amp;')));
  assert.ok(html.includes('QR fields'));
  assert.ok(html.includes('served only to this computer'));
  assert.ok(html.includes('Add this host in AgentLAN'));

  const noLan = renderPairingHtml(info({ addresses: [] }));
  assert.ok(noLan.includes('No private LAN address detected'));
  assert.ok(noLan.includes('data-pin="012345"'));
});

test('console pairing block prints address, PIN, mDNS, URI, page and QR fields', () => {
  const text = renderConsolePairing(info());
  assert.match(text, /AgentLAN DSH host: Desk DSH \(harness dsh, protocol v1\)/);
  assert.match(text, /Address: 192\.168\.0\.15:3083/);
  assert.match(text, /Address: 10\.0\.0\.8:3083/);
  assert.match(text, /PIN: 012345 \(stored in \/home\/me\/\.config\/agentlan\/dsh\/pin\)/);
  assert.match(text, /mDNS: _agentlan\._tcp\.local TXT version=1 harness=dsh name=Desk DSH/);
  assert.match(text, /Pairing URI \(QR payload\): agentlan:\/\/pair\?v=1&host=192\.168\.0\.15&port=3083&pin=012345&harness=dsh&name=Desk\+DSH/);
  assert.match(text, /Pairing page \(this computer only\): http:\/\/127\.0\.0\.1:3083\/pair/);
  assert.match(text, /QR fields: host=192\.168\.0\.15 port=3083 pin=012345 harness=dsh name=Desk DSH/);
  assert.match(text, /QR fields: host=10\.0\.0\.8 port=3083 pin=012345 harness=dsh name=Desk DSH/);

  const bare = renderConsolePairing(info({ addresses: [], mdns: false, pinFile: undefined }));
  assert.match(bare, /Address: <no private LAN address detected>:3083/);
  assert.match(bare, /PIN: 012345\n/);
  assert.ok(!bare.includes('mDNS:'));
  assert.ok(!bare.includes('Pairing URI'));
  assert.ok(!bare.includes('QR fields'));
  assert.ok(bare.includes('http://127.0.0.1:3083/pair'));
});

test('pairing handler serves only loopback GET requests and never leaks the PIN to LAN peers', () => {
  const pairing = info();
  const handler = createPairingHttpHandler({ getInfo: () => pairing });
  const url = new URL('http://127.0.0.1:3083/pair');

  const localRes = fakeResponse();
  assert.equal(handler({ method: 'GET', socket: { remoteAddress: '127.0.0.1' } }, localRes, url, { remoteAddress: '127.0.0.1' }), true);
  assert.equal(localRes.statusCode, 200);
  assert.match(localRes.headers['content-type'], /^text\/html/);
  assert.equal(localRes.headers['cache-control'], 'no-store');
  assert.equal(localRes.headers['x-content-type-options'], 'nosniff');
  assert.match(localRes.headers['content-security-policy'], /default-src 'none'/);
  assert.match(localRes.headers['content-security-policy'], /frame-ancestors 'none'/);
  assert.ok(localRes.body.includes('012345'));
  assert.equal(localRes.writableEnded, true);

  // Loopback IPv6 and mapped IPv4 loopback work too.
  for (const address of ['::1', '::ffff:127.0.0.1']) {
    const res = fakeResponse();
    handler({ method: 'GET', socket: { remoteAddress: address } }, res, url, { remoteAddress: address });
    assert.equal(res.statusCode, 200, address);
  }

  // LAN peers are refused and the response contains no PIN or URI.
  for (const address of ['192.168.0.50', '10.0.0.9', '::ffff:192.168.0.50', '8.8.8.8']) {
    const res = fakeResponse();
    handler({ method: 'GET', socket: { remoteAddress: address } }, res, url, { remoteAddress: address });
    assert.equal(res.statusCode, 403, address);
    assert.match(res.headers['content-type'], /^text\/plain/);
    assert.equal(res.body, 'AgentLAN pairing is available only on this computer.\n');
    assert.ok(!res.body.includes('012345'));
    assert.ok(!res.body.includes('agentlan://'));
  }

  const postRes = fakeResponse();
  handler({ method: 'POST', socket: { remoteAddress: '127.0.0.1' } }, postRes, url, { remoteAddress: '127.0.0.1' });
  assert.equal(postRes.statusCode, 405);
  assert.equal(postRes.headers.allow, 'GET');
  assert.ok(!postRes.body.includes('012345'));

  // Other paths are left to the shared host server.
  const otherRes = fakeResponse();
  assert.equal(handler({ method: 'GET', socket: { remoteAddress: '127.0.0.1' } }, otherRes, new URL('http://x/other'), { remoteAddress: '127.0.0.1' }), false);
  assert.equal(otherRes.writableEnded, false);

  // Trailing slash works; unavailable or failing info returns 503 without secrets.
  const slashRes = fakeResponse();
  handler({ method: 'GET', socket: { remoteAddress: '127.0.0.1' } }, slashRes, new URL('http://x/pair/'), { remoteAddress: '127.0.0.1' });
  assert.equal(slashRes.statusCode, 200);

  const unavailableRes = fakeResponse();
  createPairingHttpHandler({ getInfo: () => null })({ method: 'GET', socket: { remoteAddress: '127.0.0.1' } }, unavailableRes, url, { remoteAddress: '127.0.0.1' });
  assert.equal(unavailableRes.statusCode, 503);
  assert.ok(!unavailableRes.body.includes('012345'));

  const throwingRes = fakeResponse();
  createPairingHttpHandler({
    getInfo: () => {
      throw new Error('not ready');
    },
  })({ method: 'GET', socket: { remoteAddress: '127.0.0.1' } }, throwingRes, url, { remoteAddress: '127.0.0.1' });
  assert.equal(throwingRes.statusCode, 503);

  assert.throws(() => createPairingHttpHandler({}), TypeError);
});
