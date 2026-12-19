/**
 * Minimal multicast DNS responder that advertises the AgentLAN service.
 *
 * Service type: _agentlan._tcp.local
 * TXT keys: version, harness, name
 *
 * The responder answers PTR queries for the service type and SRV/TXT/A/ANY
 * queries for its instance and target host, sends an announcement at startup
 * and a goodbye on close. No third-party dependencies are used.
 */

import dgram from 'node:dgram';
import os from 'node:os';
import { MDNS_SERVICE_NAME, PROTOCOL_VERSION } from './protocol.js';
import { isIPv4, isPrivateIPv4 } from './network.js';

export const MDNS_ADDRESS = '224.0.0.251';
export const MDNS_PORT = 5353;
export const MDNS_DEFAULT_TTL = 120;

const TYPE = Object.freeze({ A: 1, PTR: 12, TXT: 16, SRV: 33, ANY: 255 });
const CLASS_IN = 1;
const CLASS_CACHE_FLUSH = 0x8001;

function uint16(value) {
  const buffer = Buffer.alloc(2);
  buffer.writeUInt16BE(value & 0xffff, 0);
  return buffer;
}

/** Encode a dotted domain name as DNS labels (no compression). */
export function encodeDnsName(name) {
  if (typeof name !== 'string') throw new TypeError('DNS name must be a string');
  const labels = name.split('.').filter((label) => label.length > 0);
  const chunks = [];
  for (const label of labels) {
    const bytes = Buffer.from(label, 'utf8');
    if (bytes.length === 0 || bytes.length > 63) throw new TypeError(`Invalid DNS label: ${label}`);
    chunks.push(Buffer.from([bytes.length]), bytes);
  }
  chunks.push(Buffer.from([0]));
  return Buffer.concat(chunks);
}

/** Decode a DNS name at `offset`, following compression pointers. */
export function decodeDnsName(buffer, offset) {
  const labels = [];
  let position = offset;
  let endOffset = offset;
  let jumped = false;
  let hops = 0;
  for (;;) {
    if (position >= buffer.length) throw new Error('DNS name is out of bounds');
    const length = buffer[position];
    if (length === 0) {
      position += 1;
      if (!jumped) endOffset = position;
      break;
    }
    if ((length & 0xc0) === 0xc0) {
      if (position + 1 >= buffer.length) throw new Error('DNS compression pointer is out of bounds');
      const pointer = ((length & 0x3f) << 8) | buffer[position + 1];
      if (!jumped) endOffset = position + 2;
      position = pointer;
      jumped = true;
      hops += 1;
      if (hops > 32) throw new Error('DNS compression loop');
      continue;
    }
    if ((length & 0xc0) !== 0) throw new Error('Unsupported DNS label type');
    const next = position + 1 + length;
    if (next > buffer.length) throw new Error('DNS label is out of bounds');
    labels.push(buffer.subarray(position + 1, next).toString('utf8'));
    position = next;
  }
  return { name: labels.join('.'), offset: endOffset };
}

/** Build a DNS query message (used by tests and diagnostic clients). */
export function encodeDnsQuery({ name, type = TYPE.PTR, id = 0 } = {}) {
  const header = Buffer.alloc(12);
  header.writeUInt16BE(id, 0);
  header.writeUInt16BE(0, 2); // standard query
  header.writeUInt16BE(1, 4); // QDCOUNT
  header.writeUInt16BE(0, 6);
  header.writeUInt16BE(0, 8);
  header.writeUInt16BE(0, 10);
  const question = Buffer.concat([encodeDnsName(name), uint16(type), uint16(CLASS_IN)]);
  return Buffer.concat([header, question]);
}

/** Parse a DNS message header and questions. Returns null for malformed input. */
export function parseDnsMessage(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 12) return null;
  try {
    const id = buffer.readUInt16BE(0);
    const flags = buffer.readUInt16BE(2);
    const questionCount = buffer.readUInt16BE(4);
    const answerCount = buffer.readUInt16BE(6);
    let offset = 12;
    const questions = [];
    for (let index = 0; index < questionCount; index += 1) {
      const decoded = decodeDnsName(buffer, offset);
      offset = decoded.offset;
      if (offset + 4 > buffer.length) return null;
      const type = buffer.readUInt16BE(offset);
      const klass = buffer.readUInt16BE(offset + 2);
      offset += 4;
      questions.push({ name: decoded.name, type, class: klass & 0x7fff });
    }
    return { id, flags, isResponse: (flags & 0x8000) !== 0, questions, answerCount };
  } catch {
    return null;
  }
}

function sanitizeInstanceLabel(name) {
  const cleaned = String(name ?? '')
    .replace(/[\u0000-\u001f\u007f]/g, '')
    .replace(/\./g, '-')
    .trim();
  const label = cleaned.length > 0 ? cleaned : 'AgentLAN';
  let bytes = Buffer.from(label, 'utf8');
  if (bytes.length > 63) bytes = bytes.subarray(0, 63);
  return bytes.toString('utf8').replace(/\uFFFD+$/g, '') || 'AgentLAN';
}

function sanitizeHostLabel(hostLabel) {
  const cleaned = String(hostLabel ?? '')
    .toLowerCase()
    .replace(/[^a-z0-9-]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 63);
  return cleaned.length > 0 ? cleaned : 'agentlan';
}

/** Detect private IPv4 LAN addresses on this machine. */
export function detectLanAddresses() {
  const addresses = [];
  const interfaces = os.networkInterfaces();
  for (const entries of Object.values(interfaces)) {
    for (const entry of entries ?? []) {
      if (entry.family !== 'IPv4' || entry.internal) continue;
      if (!isPrivateIPv4(entry.address)) continue;
      if (!addresses.includes(entry.address)) addresses.push(entry.address);
    }
  }
  return addresses;
}

/**
 * Normalize mDNS advertiser configuration.
 *
 * @param {{
 *   name?: string,
 *   harness: string,
 *   port: number,
 *   version?: number,
 *   hostLabel?: string,
 *   addresses?: string[],
 * }} config
 */
export function normalizeMdnsConfig(config) {
  if (config === null || typeof config !== 'object') throw new TypeError('mDNS config must be an object');
  const name = typeof config.name === 'string' && config.name.trim().length > 0 ? config.name.trim() : os.hostname();
  if (typeof config.harness !== 'string' || config.harness.length === 0) throw new TypeError('mDNS config needs a harness');
  if (!Number.isInteger(config.port) || config.port < 1 || config.port > 65535) {
    throw new TypeError('mDNS config needs a port between 1 and 65535');
  }
  const version = config.version ?? PROTOCOL_VERSION;
  const instanceLabel = sanitizeInstanceLabel(name);
  const hostLabel = sanitizeHostLabel(config.hostLabel ?? os.hostname());
  const addresses = Array.isArray(config.addresses) ? config.addresses : detectLanAddresses();
  for (const address of addresses) {
    if (!isIPv4(address)) throw new TypeError(`mDNS addresses must be IPv4: ${address}`);
  }
  return {
    name,
    harness: config.harness,
    port: config.port,
    version,
    instanceLabel,
    instanceName: `${instanceLabel}.${MDNS_SERVICE_NAME}`,
    targetName: `${hostLabel}.local`,
    addresses: [...addresses],
    txt: {
      version: String(version),
      harness: config.harness,
      name,
    },
  };
}

function encodeTxtStrings(entries) {
  const chunks = [];
  for (const entry of entries) {
    let bytes = Buffer.from(entry, 'utf8');
    if (bytes.length > 255) bytes = bytes.subarray(0, 255);
    chunks.push(Buffer.from([bytes.length]), bytes);
  }
  if (chunks.length === 0) chunks.push(Buffer.from([0]));
  return Buffer.concat(chunks);
}

function buildRecord({ name, type, ttl, data, cacheFlush = false }) {
  return Buffer.concat([
    encodeDnsName(name),
    uint16(type),
    uint16(cacheFlush ? CLASS_CACHE_FLUSH : CLASS_IN),
    Buffer.from([(ttl >>> 24) & 0xff, (ttl >>> 16) & 0xff, (ttl >>> 8) & 0xff, ttl & 0xff]),
    uint16(data.length),
    data,
  ]);
}

function buildMessage({ id = 0, flags = 0x8400, answers = [], additionals = [] }) {
  const header = Buffer.alloc(12);
  header.writeUInt16BE(id, 0);
  header.writeUInt16BE(flags, 2);
  header.writeUInt16BE(0, 4);
  header.writeUInt16BE(answers.length, 6);
  header.writeUInt16BE(0, 8);
  header.writeUInt16BE(additionals.length, 10);
  return Buffer.concat([header, ...answers, ...additionals]);
}

function buildRecordSet(config, ttl) {
  const txtEntries = [
    `version=${config.txt.version}`,
    `harness=${config.txt.harness}`,
    `name=${config.txt.name}`,
  ];
  const ptr = buildRecord({
    name: MDNS_SERVICE_NAME,
    type: TYPE.PTR,
    ttl,
    cacheFlush: false,
    data: encodeDnsName(config.instanceName),
  });
  const srv = buildRecord({
    name: config.instanceName,
    type: TYPE.SRV,
    ttl,
    cacheFlush: true,
    data: Buffer.concat([uint16(0), uint16(0), uint16(config.port), encodeDnsName(config.targetName)]),
  });
  const txt = buildRecord({
    name: config.instanceName,
    type: TYPE.TXT,
    ttl,
    cacheFlush: true,
    data: encodeTxtStrings(txtEntries),
  });
  const a = config.addresses.map((address) =>
    buildRecord({
      name: config.targetName,
      type: TYPE.A,
      ttl,
      cacheFlush: true,
      data: Buffer.from(address.split('.').map((part) => Number(part))),
    }),
  );
  return { ptr, srv, txt, a };
}

/** Build the announcement (or goodbye) message for a config. */
export function buildAnnouncement(config, { ttl = MDNS_DEFAULT_TTL, goodbye = false } = {}) {
  const normalized = config.instanceName ? config : normalizeMdnsConfig(config);
  const records = buildRecordSet(normalized, goodbye ? 0 : ttl);
  return buildMessage({ answers: [records.ptr, records.srv, records.txt, ...records.a] });
}

/**
 * Build the DNS response for a query message, or null when the query is not for
 * the advertised AgentLAN service.
 *
 * @param {object} config normalized or raw mDNS config
 * @param {Buffer} queryBuffer
 */
export function buildResponse(config, queryBuffer, { ttl = MDNS_DEFAULT_TTL } = {}) {
  const normalized = config.instanceName ? config : normalizeMdnsConfig(config);
  const message = parseDnsMessage(queryBuffer);
  if (!message || message.isResponse) return null;
  const records = buildRecordSet(normalized, ttl);
  const answers = [];
  const additionals = [];
  let matched = false;

  for (const question of message.questions) {
    const name = question.name.toLowerCase().replace(/\.$/, '');
    const service = MDNS_SERVICE_NAME.toLowerCase();
    const instance = normalized.instanceName.toLowerCase();
    const target = normalized.targetName.toLowerCase();
    const wants = (type) => question.type === type || question.type === TYPE.ANY || question.type === 255;

    if (name === service) {
      if (wants(TYPE.PTR)) {
        answers.push(records.ptr);
        additionals.push(records.srv, records.txt, ...records.a);
        matched = true;
      }
    } else if (name === instance) {
      if (question.type === TYPE.SRV) {
        answers.push(records.srv);
        additionals.push(...records.a);
        matched = true;
      } else if (question.type === TYPE.TXT) {
        answers.push(records.txt);
        matched = true;
      } else if (wants(TYPE.SRV) || wants(TYPE.TXT)) {
        answers.push(records.srv, records.txt);
        additionals.push(...records.a);
        matched = true;
      }
    } else if (name === target) {
      if (wants(TYPE.A) && records.a.length > 0) {
        answers.push(...records.a);
        matched = true;
      }
    }
  }

  if (!matched) return null;
  return buildMessage({ id: message.id, answers, additionals });
}

/**
 * Start the mDNS advertiser.
 *
 * @param {object} config mDNS configuration (name, harness, port, version, hostLabel, addresses)
 * @param {{ createSocket?: () => import('node:dgram').Socket, logger?: { warn: Function, info?: Function } }} [deps]
 * @returns {{ service: string, instanceName: string, targetName: string, port: number, close: () => void }}
 */
export function startMdnsAdvertiser(config, { createSocket, logger } = {}) {
  const normalized = config.instanceName ? config : normalizeMdnsConfig(config);
  const makeSocket = createSocket ?? (() => dgram.createSocket({ type: 'udp4', reuseAddr: true }));
  const socket = makeSocket();
  let closed = false;
  const timers = [];

  const send = (buffer, port = MDNS_PORT, address = MDNS_ADDRESS) => {
    try {
      socket.send(buffer, 0, buffer.length, port, address, () => {});
    } catch (error) {
      logger?.warn?.('mDNS send failed', { message: error?.message ?? String(error) });
    }
  };

  const announce = (goodbye = false) => {
    if (closed && !goodbye) return;
    send(buildAnnouncement(normalized, { goodbye }));
  };

  socket.on('message', (message, rinfo) => {
    if (closed) return;
    try {
      const response = buildResponse(normalized, message);
      if (!response) return;
      if (rinfo && rinfo.port && rinfo.port !== MDNS_PORT && rinfo.address) {
        send(response, rinfo.port, rinfo.address);
      } else {
        send(response);
      }
    } catch (error) {
      logger?.warn?.('mDNS query handling failed', { message: error?.message ?? String(error) });
    }
  });

  socket.on('error', (error) => {
    logger?.warn?.('mDNS socket error', { code: error?.code ?? error?.message ?? String(error) });
    if (!closed) {
      closed = true;
      try {
        socket.close();
      } catch {
        // already closed
      }
    }
  });

  socket.bind(MDNS_PORT, () => {
    if (closed) return;
    try {
      socket.addMembership(MDNS_ADDRESS);
    } catch (error) {
      logger?.warn?.('mDNS membership failed', { message: error?.message ?? String(error) });
    }
    try {
      socket.setMulticastTTL(255);
    } catch {
      // not fatal
    }
    announce();
    const timer = setTimeout(() => announce(), 1000);
    timer.unref?.();
    timers.push(timer);
  });

  return {
    service: MDNS_SERVICE_NAME,
    instanceName: normalized.instanceName,
    targetName: normalized.targetName,
    port: normalized.port,
    address: MDNS_ADDRESS,
    close() {
      if (closed) return;
      announce(true);
      closed = true;
      for (const timer of timers) clearTimeout(timer);
      try {
        socket.dropMembership(MDNS_ADDRESS);
      } catch {
        // membership may not exist
      }
      try {
        socket.close();
      } catch {
        // already closed
      }
    },
  };
}
