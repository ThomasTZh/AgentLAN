import test from 'node:test';
import assert from 'node:assert/strict';
import {
  MDNS_ADDRESS,
  MDNS_PORT,
  buildAnnouncement,
  buildResponse,
  decodeDnsName,
  detectLanAddresses,
  encodeDnsName,
  encodeDnsQuery,
  normalizeMdnsConfig,
  parseDnsMessage,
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
  for (const address of detectLanAddresses()) assert.match(address, /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|169\.254\.)/);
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
    this.ttl = null;
    this.closed = false;
    this.boundPort = null;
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

  addMembership(address) {
    this.memberships.push(address);
  }

  dropMembership(address) {
    this.memberships = this.memberships.filter((entry) => entry !== address);
  }

  setMulticastTTL(ttl) {
    this.ttl = ttl;
  }

  send(buffer, offset, length, port, address, callback) {
    this.sent.push({ buffer: Buffer.from(buffer.subarray(offset, offset + length)), port, address });
    callback?.();
  }

  close() {
    this.closed = true;
  }
}

test('advertiser announces, answers queries and says goodbye on close', () => {
  const socket = new FakeSocket();
  const warnings = [];
  const advertiser = startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta }) },
  });
  assert.equal(socket.boundPort, MDNS_PORT);
  assert.deepEqual(socket.memberships, [MDNS_ADDRESS]);
  assert.equal(socket.ttl, 255);
  assert.equal(socket.sent.length, 1);
  assert.equal(socket.sent[0].port, MDNS_PORT);
  assert.equal(socket.sent[0].address, MDNS_ADDRESS);
  assert.equal(parseResponse(socket.sent[0].buffer).answers.length, 4);

  // Multicast query from the mDNS port: reply to the multicast group.
  socket.emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }), { port: MDNS_PORT, address: '192.168.0.9' });
  assert.equal(socket.sent.length, 2);
  assert.equal(socket.sent[1].port, MDNS_PORT);
  assert.equal(socket.sent[1].address, MDNS_ADDRESS);
  assert.equal(parseResponse(socket.sent[1].buffer).answers[0].data, 'Desk DSH._agentlan._tcp.local');

  // Legacy unicast query: reply directly to the querier.
  socket.emit('message', encodeDnsQuery({ name: 'Desk DSH._agentlan._tcp.local', type: 33 }), { port: 40000, address: '192.168.0.9' });
  assert.equal(socket.sent.length, 3);
  assert.equal(socket.sent[2].port, 40000);
  assert.equal(socket.sent[2].address, '192.168.0.9');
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

test('advertiser survives socket errors', () => {
  const socket = new FakeSocket();
  const warnings = [];
  startMdnsAdvertiser(config(), {
    createSocket: () => socket,
    logger: { warn: (message, meta) => warnings.push({ message, meta, code: meta?.code }) },
  });
  socket.emit('error', Object.assign(new Error('address in use'), { code: 'EADDRINUSE' }));
  assert.equal(socket.closed, true);
  assert.equal(warnings.length, 1);
  socket.emit('message', encodeDnsQuery({ name: '_agentlan._tcp.local', type: 12 }), { port: 5353, address: '192.168.0.2' });
  assert.equal(socket.sent.length, 1);
});
