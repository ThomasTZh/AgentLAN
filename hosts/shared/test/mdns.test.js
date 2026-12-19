import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MDNS_ADDRESS,
  MDNS_PORT,
  buildAnnouncement,
  buildResponse,
  decodeDnsName,
  detectDefaultRouteInterfaces,
  detectLanAddresses,
  encodeDnsName,
  encodeDnsQuery,
  normalizeMdnsConfig,
  parseDnsMessage,
  resolveMdnsInterfaces,
  startMdnsAdvertiser,
} from '../src/index.js';

function config(overrides = {}) {
  return normalizeMdnsConfig({
    name: 'Desk DSH',
    harness: 'dsh',
    port: 3083,
    addresses: ['192.168.0.15'],
    hostLabel: 'Desk PC',
    ...overrides,
  });
}

/** Fake interface table used to pin advertiser tests to a LAN + overlay host. */
const FIXTURE_INTERFACES = {
  lo: [{ address: '127.0.0.1', family: 'IPv4', internal: true, mac: '00:00:00:00:00:00' }],
  enp5s0: [{ address: '192.168.0.15', family: 'IPv4', internal: false, mac: 'd8:bb:c1:8f:48:3c' }],
  utun420: [{ address: '100.71.43.252', family: 'IPv4', internal: false, mac: '00:00:00:00:00:00' }],
};

function parseRecords(buffer, offset, count) {
  const records = [];
  for (let index = 0; index < count; index += 1) {
    const decoded = decodeDnsName(buffer, offset);
    offset = decoded.offset;
    const type = buffer.readUInt16BE(offset);
    const klass = buffer.readUInt16BE(offset + 2);
    const ttl = buffer.readUInt32BE(offset + 4);
    const rdataLength = buffer.readUInt16BE(offset + 8);
    offset += 10;
    const rdataStart = offset;
    const rdata = buffer.subarray(offset, offset + rdataLength);
    offset += rdataLength;
    let data;
    if (type === 12) {
      data = decodeDnsName(buffer, rdataStart).name;
    } else if (type === 1) {
      data = [...rdata].join('.');
    } else if (type === 16) {
      data = [];
      let position = 0;
      while (position < rdata.length) {
        const length = rdata[position];
        data.push(rdata.subarray(position + 1, position + 1 + length).toString('utf8'));
        position += 1 + length;
      }
    } else if (type === 33) {
      data = {
        priority: rdata.readUInt16BE(0),
        weight: rdata.readUInt16BE(2),
        port: rdata.readUInt16BE(4),
        target: decodeDnsName(buffer, rdataStart + 6).name,
      };
    }
    records.push({ name: decoded.name, type, klass, ttl, data });
  }
  return { records, offset };
}

function parseResponse(buffer) {
  const header = {
    id: buffer.readUInt16BE(0),
    flags: buffer.readUInt16BE(2),
    questions: buffer.readUInt16BE(4),
    answers: buffer.readUInt16BE(6),
    authority: buffer.readUInt16BE(8),
    additional: buffer.readUInt16BE(10),
  };
  const answers = parseRecords(buffer, 12, header.answers);
  const additionals = parseRecords(buffer, answers.offset, header.additional);
  return { header, answers: answers.records, additionals: additionals.records };
}

test('DNS name encoding, decoding and compression pointers', () => {
  const encoded = encodeDnsName('_agentlan._tcp.local');
  assert.deepEqual([...encoded], [9, 95, 97, 103, 101, 110, 116, 108, 97, 110, 4, 95, 116, 99, 112, 5, 108, 111, 99, 97, 108, 0]);
  assert.deepEqual(decodeDnsName(encoded, 0), { name: '_agentlan._tcp.local', offset: encoded.length });

  // Compression pointer: "host" followed by a pointer to the "local" suffix after it.
  const label = Buffer.from([4, 104, 111, 115, 116]);
  const pointer = Buffer.from([0xc0, label.length + 2]);
  const suffix = encodeDnsName('local');
  const combined = Buffer.concat([label, pointer, suffix]);
  const decoded = decodeDnsName(combined, 0);
  assert.equal(decoded.name, 'host.local');
  assert.equal(decoded.offset, label.length + 2);
  assert.throws(() => encodeDnsName('a'.repeat(64) + '.local'), TypeError);
});

test('mDNS config normalizes display name, host label, TXT records and addresses', () => {
  const normalized = config();
  assert.equal(normalized.instanceName, 'Desk DSH._agentlan._tcp.local');
  assert.equal(normalized.targetName, 'desk-pc.local');
  assert.deepEqual(normalized.txt, { version: '1', harness: 'dsh', name: 'Desk DSH' });
  assert.deepEqual(normalized.addresses, ['192.168.0.15']);
  assert.deepEqual(config({ addresses: ['192.168.0.15', '192.168.0.15', '192.168.0.20'] }).addresses, [
    '192.168.0.15',
    '192.168.0.20',
  ]);
  assert.equal(normalized.port, 3083);

  const dotted = config({ name: 'Desk.DSH' });
  assert.equal(dotted.instanceName, 'Desk-DSH._agentlan._tcp.local');
  const long = config({ name: 'x'.repeat(100) });
  assert.ok(Buffer.byteLength(long.instanceLabel, 'utf8') <= 63);
  assert.throws(() => config({ port: 0 }), TypeError);
  assert.throws(() => config({ port: 70000 }), TypeError);
  assert.throws(() => normalizeMdnsConfig({ name: 'x', harness: '', port: 3083, addresses: [] }), TypeError);
  assert.throws(() => config({ addresses: ['not-an-ip'] }), TypeError);
  assert.deepEqual(normalizeMdnsConfig({ name: 'x', harness: 'pi', port: 7691, addresses: [] }).addresses, []);
  assert.ok(Array.isArray(detectLanAddresses()));
  assert.ok(Array.isArray(detectDefaultRouteInterfaces()));
  for (const name of detectDefaultRouteInterfaces()) assert.equal(typeof name, 'string');
  for (const address of detectLanAddresses()) assert.match(address, /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.)/);
});

test('LAN detection prefers the main-route physical LAN and skips overlays, containers and CGNAT', () => {
  const interfaces = {
    lo: [{ address: '127.0.0.1', family: 'IPv4', internal: true }],
    enp5s0: [{ address: '192.168.0.15', family: 'IPv4', internal: false, mac: 'd8:bb:c1:8f:48:3c' }],
    wlan0: [{ address: '10.0.0.23', family: 'IPv4', internal: false, mac: '84:14:4d:2c:b0:19' }],
    utun420: [{ address: '100.71.43.252', family: 'IPv4', internal: false }],
    wg0: [{ address: '10.8.0.2', family: 'IPv4', internal: false }],
    docker0: [{ address: '172.17.0.1', family: 'IPv4', internal: false }],
    'br-abc123': [{ address: '172.18.0.1', family: 'IPv4', internal: false }],
    apipa0: [{ address: '169.254.1.2', family: 'IPv4', internal: false, mac: '02:42:ac:11:00:01' }],
    public0: [{ address: '203.0.113.5', family: 'IPv4', internal: false, mac: '02:42:ac:11:00:02' }],
    // A custom-named WireGuard tunnel has a private address but no hardware MAC.
    myvpn0: [{ address: '10.99.0.2', family: 'IPv4', internal: false, mac: '00:00:00:00:00:00' }],
  };
  assert.deepEqual(
    detectLanAddresses({ networkInterfaces: interfaces, defaultRouteInterfaces: ['wlan0'] }),
    ['10.0.0.23', '192.168.0.15', '169.254.1.2'],
  );
  assert.deepEqual(
    detectLanAddresses({ networkInterfaces: interfaces, defaultRouteInterfaces: [] }),
    ['192.168.0.15', '10.0.0.23', '169.254.1.2'],
  );

  // Multiple addresses on one interface keep order and are deduplicated.
  const aliased = {
    enp5s0: [
      { address: '192.168.0.15', family: 'IPv4', internal: false, mac: 'd8:bb:c1:8f:48:3c' },
      { address: '169.254.9.9', family: 'IPv4', internal: false, mac: 'd8:bb:c1:8f:48:3c' },
      { address: '192.168.0.15', family: 'IPv4', internal: false, mac: 'd8:bb:c1:8f:48:3c' },
      { address: '192.168.0.20', family: 'IPv4', internal: false, mac: 'd8:bb:c1:8f:48:3c' },
    ],
  };
  assert.deepEqual(
    detectLanAddresses({ networkInterfaces: aliased, defaultRouteInterfaces: ['enp5s0'] }),
    ['192.168.0.15', '192.168.0.20'],
  );

  // Containers with only virtual interfaces still get a private address.
  const virtualOnly = {
    lo: [{ address: '127.0.0.1', family: 'IPv4', internal: true }],
    docker0: [{ address: '172.17.0.1', family: 'IPv4', internal: false }],
    utun420: [{ address: '100.71.43.252', family: 'IPv4', internal: false }],
    wg0: [{ address: '10.8.0.2', family: 'IPv4', internal: false }],
  };
  assert.deepEqual(
    detectLanAddresses({ networkInterfaces: virtualOnly, defaultRouteInterfaces: [] }),
    ['172.17.0.1', '10.8.0.2'],
  );
  assert.deepEqual(detectLanAddresses({ networkInterfaces: { lo: [] }, defaultRouteInterfaces: [] }), []);
});

test('resolveMdnsInterfaces groups addresses by owning interface with a default-route fallback', () => {
  const interfaces = {
    lo: [{ address: '127.0.0.1', family: 'IPv4', internal: true }],
    enp5s0: [{ address: '192.168.0.15', family: 'IPv4', internal: false }],
    wlan0: [{ address: '192.168.5.9', family: 'IPv4', internal: false }],
  };
  assert.deepEqual(
    resolveMdnsInterfaces(['192.168.0.15', '192.168.5.9', '192.168.0.15', '203.0.113.5'], interfaces),
    [
      { interface: 'enp5s0', localAddress: '192.168.0.15', addresses: ['192.168.0.15'] },
      { interface: 'wlan0', localAddress: '192.168.5.9', addresses: ['192.168.5.9'] },
      { interface: null, localAddress: '203.0.113.5', addresses: ['203.0.113.5'] },
    ],
  );
  assert.deepEqual(resolveMdnsInterfaces([], interfaces), [{ interface: null, localAddress: null, addresses: [] }]);
  // Link-local on a dual-address interface is never the multicast interface.
  const dual = { enp5s0: [{ address: '169.254.1.2', family: 'IPv4', internal: false }, { address: '192.168.0.15', family: 'IPv4', internal: false }] };
  assert.deepEqual(resolveMdnsInterfaces(['169.254.1.2', '192.168.0.15'], dual), [
    { interface: 'enp5s0', localAddress: '192.168.0.15', addresses: ['169.254.1.2', '192.168.0.15'] },
  ]);
});

test('announcement contains PTR, SRV, TXT and A records; goodbye uses TTL 0', () => {
  const announcement = buildAnnouncement(config());
  const parsed = parseResponse(announcement);
  assert.equal(parsed.header.flags, 0x8400);
  assert.equal(parsed.header.questions, 0);
  assert.equal(parsed.header.answers, 4);
  const [ptr, srv, txt, a] = parsed.answers;
  assert.equal(ptr.name, '_agentlan._tcp.local');
  assert.equal(ptr.type, 12);
  assert.equal(ptr.klass, 1);
  assert.equal(ptr.ttl, 120);
  assert.equal(ptr.data, 'Desk DSH._agentlan._tcp.local');
  assert.equal(srv.name, 'Desk DSH._agentlan._tcp.local');
  assert.equal(srv.type, 33);
  assert.equal(srv.klass, 0x8001);
  assert.deepEqual(srv.data, { priority: 0, weight: 0, port: 3083, target: 'desk-pc.local' });
  assert.equal(txt.name, 'Desk DSH._agentlan._tcp.local');
  assert.equal(txt.type, 16);
  assert.equal(txt.klass, 0x8001);
  assert.deepEqual(txt.data, ['version=1', 'harness=dsh', 'name=Desk DSH']);
  assert.equal(a.name, 'desk-pc.local');
  assert.equal(a.type, 1);
  assert.equal(a.data, '192.168.0.15');

  const goodbye = parseResponse(buildAnnouncement(config(), { goodbye: true }));
  assert.equal(goodbye.answers.length, 4);
  for (const record of goodbye.answers) assert.equal(record.ttl, 0);

  const multi = parseResponse(buildAnnouncement(config({ addresses: ['192.168.0.15', '10.0.0.8'] })));
  assert.equal(multi.answers.length, 5);
  assert.equal(multi.answers[0].ttl, 120);
});

test('buildResponse answers PTR, SRV, TXT, A and ANY queries', () => {
  const cfg = config();
  const instance = cfg.instanceName;
  const service = '_agentlan._tcp.local';

  const ptrQuery = parseResponse(buildResponse(cfg, encodeDnsQuery({ name: service, type: 12 })));
  assert.deepEqual(ptrQuery.answers.map((record) => record.type), [12]);
  assert.deepEqual(ptrQuery.additionals.map((record) => record.type), [33, 16, 1]);

  const srvQuery = parseResponse(buildResponse(cfg, encodeDnsQuery({ name: instance, type: 33 })));
  assert.deepEqual(srvQuery.answers.map((record) => record.type), [33]);
  assert.equal(srvQuery.answers[0].data.port, 3083);
  assert.deepEqual(srvQuery.additionals.map((record) => record.type), [1]);

  const txtQuery = parseResponse(buildResponse(cfg, encodeDnsQuery({ name: instance, type: 16 })));
  assert.deepEqual(txtQuery.answers.map((record) => record.type), [16]);
  assert.deepEqual(txtQuery.answers[0].data, ['version=1', 'harness=dsh', 'name=Desk DSH']);

  const anyQuery = parseResponse(buildResponse(cfg, encodeDnsQuery({ name: instance, type: 255 })));
  assert.deepEqual(anyQuery.answers.map((record) => record.type), [33, 16]);
  assert.deepEqual(anyQuery.additionals.map((record) => record.type), [1]);

  const aQuery = parseResponse(buildResponse(cfg, encodeDnsQuery({ name: 'desk-pc.local', type: 1 })));
  assert.deepEqual(aQuery.answers.map((record) => record.type), [1]);

  const caseInsensitive = parseResponse(buildResponse(cfg, encodeDnsQuery({ name: '_AGENTLAN._TCP.local', type: 12 })));
  assert.equal(caseInsensitive.answers.length, 1);

  assert.equal(buildResponse(cfg, encodeDnsQuery({ name: 'other._agentlan._tcp.local', type: 12 })), null);
  assert.equal(buildResponse(cfg, encodeDnsQuery({ name: service, type: 1 })), null);
  assert.equal(buildResponse(cfg, Buffer.from('garbage')), null);
  const responseMessage = buildAnnouncement(cfg);
  assert.equal(buildResponse(cfg, responseMessage), null);
  assert.equal(parseDnsMessage(Buffer.from('short')), null);
});

class FakeSocket {
  constructor() {
    this.handlers = new Map();
    this.sent = [];
    this.memberships = [];
    this.multicastInterfaces = [];
    this.ttl = null;
    this.closed = false;
    this.boundPort = null;
    this.sendError = null;
    this.membershipError = null;
  }

  on(event, handler) {
    if (!this.handlers.has(event)) this.handlers.set(event, []);
    this.handlers.get(event).push(handler);
    return this;
  }

  emit(event, ...args) {
    for (const handler of this.handlers.get(event) ?? []) handler(...args);
  }

  bind(port, callback) {
    this.boundPort = port;
    callback();
  }

  addMembership(address, multicastInterface) {
    if (this.membershipError) throw this.membershipError;
    this.memberships.push({ address, interface: multicastInterface });
  }

  dropMembership(address, multicastInterface) {
    this.memberships = this.memberships.filter(
      (entry) => !(entry.address === address && entry.interface === multicastInterface),
    );
  }

  setMulticastInterface(address) {
    this.multicastInterfaces.push(address);
  }

  setMulticastTTL(ttl) {
    this.ttl = ttl;
  }

  send(buffer, offset, length, port, address, callback) {
    if (this.sendError) {
      callback?.(this.sendError);
      return;
    }
    this.sent.push({ buffer: Buffer.from(buffer.subarray(offset, offset + length)), port, address });
    callback?.();
  }

  close() {
    this.closed = true;
  }
}

test('advertiser binds the LAN interface, announces, answers queries and says goodbye on close', () => {
  const socket = new FakeSocket();
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
    networkInterfaces: FIXTURE_INTERFACES,
  });
  assert.equal(socket.boundPort, MDNS_PORT);
  assert.deepEqual(socket.memberships, [{ address: MDNS_ADDRESS, interface: '192.168.0.15' }]);
  assert.deepEqual(socket.multicastInterfaces, ['192.168.0.15']);
  assert.equal(socket.ttl, 255);
  assert.deepEqual(advertiser.bindings, [
    { interface: 'enp5s0', address: '192.168.0.15', addresses: ['192.168.0.15'] },
  ]);
  assert.equal(socket.sent.length, 1);
  assert.equal(socket.sent[0].port, MDNS_PORT);
  assert.equal(socket.sent[0].address, MDNS_ADDRESS);
  assert.equal(parseResponse(socket.sent[0].buffer).answers.length, 4);

  // Multicast query from the mDNS port: reply to the multicast group with ID 0.
  socket.emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12, id: 7 }), { port: MDNS_PORT, address: '192.168.0.9' });
  assert.equal(socket.sent.length, 2);
  assert.equal(socket.sent[1].port, MDNS_PORT);
  assert.equal(socket.sent[1].address, MDNS_ADDRESS);
  const multicastReply = parseResponse(socket.sent[1].buffer);
  assert.equal(multicastReply.header.id, 0);
  assert.equal(multicastReply.answers[0].data, 'Desk DSH._agentlan._tcp.local');

  // Legacy unicast query: reply directly to the querier, echoing the query ID.
  socket.emit('message', encodeDnsQuery({ name: 'Desk DSH._agentlan._tcp.local', type: 33, id: 42 }), { port: 40000, address: '192.168.0.9' });
  assert.equal(socket.sent.length, 3);
  assert.equal(socket.sent[2].port, 40000);
  assert.equal(socket.sent[2].address, '192.168.0.9');
  assert.equal(parseResponse(socket.sent[2].buffer).header.id, 42);
  assert.equal(parseResponse(socket.sent[2].buffer).answers[0].data.port, 3083);

  // Unrelated and malformed messages are ignored.
  socket.emit('message', encodeDnsQuery({ name: 'other.local', type: 12 }), { port: MDNS_PORT, address: '192.168.0.9' });
  socket.emit('message', Buffer.from('nope'), { port: MDNS_PORT, address: '192.168.0.9' });
  assert.equal(socket.sent.length, 3);

  advertiser.close();
  assert.equal(socket.sent.length, 4);
  assert.equal(parseResponse(socket.sent[3].buffer).answers[0].ttl, 0);
  assert.deepEqual(socket.memberships, []);
  assert.equal(socket.closed, true);
  advertiser.close();
  assert.equal(socket.sent.length, 4);
  assert.deepEqual(warnings, []);
});

test('advertiser keeps one socket per LAN interface and advertises only that interface address', () => {
  const interfaces = {
    enp5s0: [{ address: '192.168.0.15', family: 'IPv4', internal: false }],
    wlan0: [{ address: '192.168.5.9', family: 'IPv4', internal: false }],
    utun420: [{ address: '100.71.43.252', family: 'IPv4', internal: false }],
  };
  const made = [];
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config({ addresses: ['192.168.0.15', '192.168.5.9'] }), {
    createSocket: () => {
      const socket = new FakeSocket();
      made.push(socket);
      return socket;
    },
    networkInterfaces: interfaces,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
  });
  assert.equal(made.length, 2);
  assert.deepEqual(made[0].memberships, [{ address: MDNS_ADDRESS, interface: '192.168.0.15' }]);
  assert.deepEqual(made[0].multicastInterfaces, ['192.168.0.15']);
  assert.deepEqual(made[1].memberships, [{ address: MDNS_ADDRESS, interface: '192.168.5.9' }]);
  assert.deepEqual(made[1].multicastInterfaces, ['192.168.5.9']);
  assert.deepEqual(
    advertiser.bindings.map((binding) => binding.interface),
    ['enp5s0', 'wlan0'],
  );

  const aRecords = (buffer, section) =>
    parseResponse(buffer)[section]
      .filter((record) => record.type === 1)
      .map((record) => record.data);
  assert.deepEqual(aRecords(made[0].sent[0].buffer, 'answers'), ['192.168.0.15']);
  assert.deepEqual(aRecords(made[1].sent[0].buffer, 'answers'), ['192.168.5.9']);

  // A query arriving on the wlan0 socket is answered with the wlan0 A record.
  made[1].emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }), { port: MDNS_PORT, address: '192.168.5.50' });
  assert.deepEqual(aRecords(made[1].sent[1].buffer, 'additionals'), ['192.168.5.9']);

  // One socket failing must not silence the other interface.
  made[0].emit('error', Object.assign(new Error('bad interface'), { code: 'EADDRNOTAVAIL' }));
  made[1].emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }), { port: MDNS_PORT, address: '192.168.5.50' });
  assert.equal(made[1].sent.length, 3);
  assert.ok(
    warnings.some((entry) => entry.message === 'mDNS socket error' && entry.meta.interface === 'enp5s0'),
  );

  advertiser.close();
  assert.equal(made[0].closed, true);
  assert.equal(made[1].closed, true);
  assert.equal(made[0].sent.length, 1, 'a failed socket gets no goodbye');
  assert.equal(made[1].sent.length, 4);
  assert.equal(parseResponse(made[1].sent[3].buffer).answers[0].ttl, 0);
  assert.deepEqual(made[1].memberships, []);
});

test('parseDnsMessage exposes the QU bit and the advertiser unicasts QU replies', () => {
  const qu = parseDnsMessage(encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12, unicastResponse: true }));
  assert.equal(qu.questions[0].unicastResponse, true);
  const qm = parseDnsMessage(encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }));
  assert.equal(qm.questions[0].unicastResponse, false);

  const socket = new FakeSocket();
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
    networkInterfaces: FIXTURE_INTERFACES,
  });

  // Android's NsdManager first query arrives from port 5353 with the QU bit set.
  socket.emit(
    'message',
    encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12, id: 1, unicastResponse: true }),
    { port: MDNS_PORT, address: '192.168.0.37' },
  );
  assert.equal(socket.sent.length, 2);
  assert.equal(socket.sent[1].port, MDNS_PORT);
  assert.equal(socket.sent[1].address, '192.168.0.37');
  assert.equal(parseResponse(socket.sent[1].buffer).header.id, 1);
  assert.equal(parseResponse(socket.sent[1].buffer).answers[0].data, 'Desk DSH._agentlan._tcp.local');

  // The QM retry from the same source port is answered on the multicast group.
  socket.emit(
    'message',
    encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12, id: 2 }),
    { port: MDNS_PORT, address: '192.168.0.37' },
  );
  assert.equal(socket.sent.length, 3);
  assert.equal(socket.sent[2].address, MDNS_ADDRESS);
  assert.equal(parseResponse(socket.sent[2].buffer).header.id, 0);
  assert.equal(warnings.length, 0);
  advertiser.close();
});

test('advertiser survives socket errors', () => {
  const socket = new FakeSocket();
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta, code: meta?.code }) },
    networkInterfaces: FIXTURE_INTERFACES,
  });
  socket.emit('error', Object.assign(new Error('address in use'), { code: 'EADDRINUSE' }));
  assert.equal(socket.closed, true);
  assert.equal(warnings.length, 1);
  socket.emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }), { port: 5353, address: '192.168.0.2' });
  assert.equal(socket.sent.length, 1);
  advertiser.close();
  assert.equal(socket.sent.length, 1, 'closing an advertiser whose only socket failed sends no goodbye');
});

test('advertiser reports multicast send failures instead of swallowing them', () => {
  const socket = new FakeSocket();
  socket.sendError = Object.assign(new Error('operation not permitted'), { code: 'EPERM' });
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
    networkInterfaces: FIXTURE_INTERFACES,
  });
  assert.equal(socket.sent.length, 0);
  socket.emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }), { port: MDNS_PORT, address: '192.168.0.9' });
  assert.equal(warnings.length, 1, 'repeated send failures on one interface are logged once');
  assert.equal(warnings[0].message, 'mDNS send failed');
  assert.equal(warnings[0].meta.code, 'EPERM');
  assert.equal(warnings[0].meta.interface, 'enp5s0');
  assert.equal(warnings[0].meta.localAddress, '192.168.0.15');
  advertiser.close();
});

test('advertiser logs a membership failure and still announces on the interface', () => {
  const socket = new FakeSocket();
  socket.membershipError = new Error('cannot join group');
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
    networkInterfaces: FIXTURE_INTERFACES,
  });
  assert.equal(socket.sent.length, 1);
  assert.equal(warnings.length, 1);
  assert.equal(warnings[0].message, 'mDNS membership failed');
  assert.equal(warnings[0].meta.interface, 'enp5s0');
  assert.equal(warnings[0].meta.address, '192.168.0.15');
  advertiser.close();
});

test('advertiser uses the default multicast route only for addresses not on a local interface', () => {
  const socket = new FakeSocket();
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config({ addresses: ['203.0.113.5'] }), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
    networkInterfaces: FIXTURE_INTERFACES,
  });
  assert.deepEqual(socket.memberships, [{ address: MDNS_ADDRESS, interface: undefined }]);
  assert.deepEqual(socket.multicastInterfaces, []);
  assert.deepEqual(advertiser.bindings, [{ interface: null, address: null, addresses: ['203.0.113.5'] }]);
  assert.equal(warnings.length, 0);
  advertiser.close();
});
