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
import { readFileSync } from 'node:fs';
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

/**
 * Build a DNS query message (used by tests and diagnostic clients).
 *
 * `unicastResponse: true` sets the QU bit (the top bit of QCLASS), which asks
 * responders to answer the querier directly. Android's NsdManager sends its
 * first discovery query with QU set, then retries with QM (multicast).
 */
export function encodeDnsQuery({ name, type = TYPE.PTR, id = 0, unicastResponse = false } = {}) {
  const header = Buffer.alloc(12);
  header.writeUInt16BE(id, 0);
  header.writeUInt16BE(0, 2); // standard query
  header.writeUInt16BE(1, 4); // QDCOUNT
  header.writeUInt16BE(0, 6);
  header.writeUInt16BE(0, 8);
  header.writeUInt16BE(0, 10);
  const question = Buffer.concat([
    encodeDnsName(name),
    uint16(type),
    uint16(unicastResponse ? CLASS_IN | 0x8000 : CLASS_IN),
  ]);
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
      questions.push({
        name: decoded.name,
        type,
        class: klass & 0x7fff,
        unicastResponse: (klass & 0x8000) !== 0,
      });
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

/**
 * Interface names that are not the phone's LAN: loopback, container bridges,
 * tunnels and overlays (Tailscale `utun`/`tailscale`, WireGuard, OpenVPN,
 * ZeroTier and similar). A host that also has a physical LAN interface must
 * not auto-detect addresses on these.
 */
const VIRTUAL_INTERFACE_PATTERN =
  /^(?:lo|docker|br-|veth|virbr|vmnet|vboxnet|tun|tap|utun|wg|tailscale|zt|ppp|nordlynx|mullvad|proton|surfshark|warp)/i;

function ipv4InterfaceEntry(entry) {
  return (
    entry !== null &&
    typeof entry === 'object' &&
    (entry.family === 'IPv4' || entry.family === 4) &&
    typeof entry.address === 'string' &&
    isIPv4(entry.address)
  );
}

function isIpv4LinkLocal(address) {
  return typeof address === 'string' && address.startsWith('169.254.');
}

/**
 * Default-route interface names from the main IPv4 routing table (Linux
 * /proc/net/route), lowest metric first. Tailscale-style policy tables are not
 * shown here, which is what lets us pick the LAN interface rather than the
 * overlay. Returns an empty array when the file is unavailable.
 */
export function detectDefaultRouteInterfaces() {
  try {
    const rows = readFileSync('/proc/net/route', 'utf8').trim().split('\n').slice(1);
    const routes = [];
    for (const row of rows) {
      const columns = row.trim().split(/\s+/);
      if (columns.length < 8) continue;
      const [name, destination, , flagsText, , , metricText] = columns;
      if (destination !== '00000000') continue;
      const flags = Number.parseInt(flagsText, 16);
      if (!Number.isFinite(flags) || (flags & 0x1) === 0) continue; // RTF_UP
      routes.push({ name, metric: Number.parseInt(metricText, 10) || 0 });
    }
    routes.sort((left, right) => left.metric - right.metric);
    return [...new Set(routes.map((route) => route.name))];
  } catch {
    return [];
  }
}

/**
 * Detect private IPv4 LAN addresses on this machine, primary first.
 *
 * Auto-detection prefers the physical interface holding the main IPv4 default
 * route (normally the Wi-Fi/Ethernet LAN shared with the phone) and skips
 * loopback, VPN/overlay and container-bridge interfaces when a physical
 * interface has an address. CGNAT overlay addresses (100.64.0.0/10) are
 * rejected by `isPrivateIPv4` regardless. Virtual interfaces are used only as
 * a fallback when no physical interface has a private IPv4 address (for
 * example inside a container). Parameters exist so tests can inject fixtures.
 *
 * @param {{
 *   networkInterfaces?: ReturnType<typeof os.networkInterfaces>,
 *   defaultRouteInterfaces?: string[],
 * }} [options]
 * @returns {string[]}
 */
export function detectLanAddresses({
  networkInterfaces = os.networkInterfaces(),
  defaultRouteInterfaces = detectDefaultRouteInterfaces(),
} = {}) {
  const routeRank = new Map();
  for (const name of Array.isArray(defaultRouteInterfaces) ? defaultRouteInterfaces : []) {
    if (typeof name === 'string' && !routeRank.has(name)) routeRank.set(name, routeRank.size);
  }
  const physical = [];
  const virtual = [];
  for (const [name, entries] of Object.entries(networkInterfaces ?? {})) {
    const addresses = [];
    let hasHardwareAddress = false;
    for (const entry of entries ?? []) {
      if (!ipv4InterfaceEntry(entry) || entry.internal) continue;
      if (typeof entry.mac === 'string' && /^[0-9a-f]{2}(?::[0-9a-f]{2}){5}$/i.test(entry.mac) && entry.mac !== '00:00:00:00:00:00') {
        hasHardwareAddress = true;
      }
      if (!isPrivateIPv4(entry.address)) continue;
      if (!addresses.includes(entry.address)) addresses.push(entry.address);
    }
    if (addresses.length === 0) continue;
    const rfc1918 = addresses.filter((address) => !isIpv4LinkLocal(address));
    const candidate = {
      name,
      addresses: rfc1918.length > 0 ? rfc1918 : addresses,
      // Tunnels and overlays have no hardware MAC even when their name is
      // unusual (custom WireGuard/OpenVPN interface names).
      virtual: VIRTUAL_INTERFACE_PATTERN.test(name) || !hasHardwareAddress,
    };
    (candidate.virtual ? virtual : physical).push(candidate);
  }
  const ordered = physical.length > 0 ? physical : virtual;
  ordered.sort((left, right) => {
    const leftLinkLocal = left.addresses.every(isIpv4LinkLocal);
    const rightLinkLocal = right.addresses.every(isIpv4LinkLocal);
    if (leftLinkLocal !== rightLinkLocal) return leftLinkLocal ? 1 : -1;
    const leftRoute = routeRank.has(left.name) ? routeRank.get(left.name) : Number.MAX_SAFE_INTEGER;
    const rightRoute = routeRank.has(right.name) ? routeRank.get(right.name) : Number.MAX_SAFE_INTEGER;
    return leftRoute - rightRoute;
  });
  const addresses = [];
  for (const candidate of ordered) {
    for (const address of candidate.addresses) {
      if (!addresses.includes(address)) addresses.push(address);
    }
  }
  return addresses;
}

/**
 * Group advertised IPv4 addresses by the local interface that owns them.
 *
 * Each group becomes one multicast socket joined to `224.0.0.251` on that
 * interface, with the socket's outgoing multicast interface set to the group's
 * primary address. This is what keeps mDNS on the LAN when the OS routing
 * table sends 224.0.0.251 somewhere else, for example a Tailscale `utun`
 * device that captured the default route. Addresses that are not assigned to
 * any local interface fall into a fallback group that uses the OS default
 * multicast route.
 *
 * @param {string[]} addresses
 * @param {ReturnType<typeof os.networkInterfaces>} [networkInterfaces]
 * @returns {{ interface: string | null, localAddress: string | null, addresses: string[] }[]}
 */
export function resolveMdnsInterfaces(addresses, networkInterfaces = os.networkInterfaces()) {
  const owners = new Map();
  for (const [name, entries] of Object.entries(networkInterfaces ?? {})) {
    for (const entry of entries ?? []) {
      if (ipv4InterfaceEntry(entry) && !owners.has(entry.address)) owners.set(entry.address, name);
    }
  }
  const groups = new Map();
  for (const address of Array.isArray(addresses) ? addresses : []) {
    const name = owners.get(address) ?? null;
    const key = name ?? '';
    if (!groups.has(key)) groups.set(key, { interface: name, localAddress: null, addresses: [] });
    const group = groups.get(key);
    if (!group.addresses.includes(address)) group.addresses.push(address);
  }
  if (groups.size === 0) return [{ interface: null, localAddress: null, addresses: [] }];
  return [...groups.values()].map((group) => ({
    interface: group.interface,
    localAddress: group.addresses.find((address) => !isIpv4LinkLocal(address)) ?? group.addresses[0] ?? null,
    addresses: group.addresses,
  }));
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
  const rawAddresses = Array.isArray(config.addresses) ? config.addresses : detectLanAddresses();
  const addresses = [];
  for (const address of rawAddresses) {
    if (!isIPv4(address)) throw new TypeError(`mDNS addresses must be IPv4: ${address}`);
    if (!addresses.includes(address)) addresses.push(address);
  }
  return {
    name,
    harness: config.harness,
    port: config.port,
    version,
    instanceLabel,
    instanceName: `${instanceLabel}.${MDNS_SERVICE_NAME}`,
    targetName: `${hostLabel}.local`,
    addresses,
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
 * the advertised AgentLAN service. `id` defaults to the query ID; pass 0 for a
 * multicast response (RFC 6762 requires multicast responses to use ID 0).
 *
 * @param {object} config normalized or raw mDNS config
 * @param {Buffer} queryBuffer
 */
export function buildResponse(config, queryBuffer, { ttl = MDNS_DEFAULT_TTL, id } = {}) {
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
  return buildMessage({ id: id ?? message.id, answers, additionals });
}

/**
 * Start the mDNS advertiser.
 *
 * One UDP socket is created per local interface that owns an advertised
 * address. Each socket binds wildcard port 5353 (SO_REUSEADDR), joins
 * 224.0.0.251 on its own interface and sets the outgoing multicast interface
 * to that interface's address, so announcements and query responses cannot be
 * steered into a VPN/overlay by the OS multicast route. Announcements from a
 * socket carry only that interface's A records.
 *
 * @param {object} config mDNS configuration (name, harness, port, version, hostLabel, addresses)
 * @param {{
 *   createSocket?: (group?: object) => import('node:dgram').Socket,
 *   logger?: { warn: Function, info?: Function },
 *   networkInterfaces?: ReturnType<typeof os.networkInterfaces>,
 * }} [deps]
 * @returns {{
 *   service: string,
 *   instanceName: string,
 *   targetName: string,
 *   port: number,
 *   address: string,
 *   bindings: { interface: string | null, address: string | null, addresses: string[] }[],
 *   close: () => void,
 * }}
 */
export function startMdnsAdvertiser(config, { createSocket, logger, networkInterfaces } = {}) {
  const normalized = config.instanceName ? config : normalizeMdnsConfig(config);
  const makeSocket = createSocket ?? (() => dgram.createSocket({ type: 'udp4', reuseAddr: true }));
  const groups = resolveMdnsInterfaces(normalized.addresses, networkInterfaces ?? os.networkInterfaces());
  let closed = false;
  const timers = [];
  const sockets = [];
  const warned = new Set();

  const warnOnce = (key, message, meta) => {
    if (warned.has(key)) return;
    warned.add(key);
    logger?.warn?.(message, meta);
  };

  for (const group of groups) {
    const groupConfig = { ...normalized, addresses: [...group.addresses] };
    let socket;
    try {
      socket = makeSocket(group);
    } catch (error) {
      logger?.warn?.('mDNS socket creation failed', {
        message: error?.message ?? String(error),
        interface: group.interface ?? undefined,
      });
      continue;
    }
    const state = { socket, group, config: groupConfig, closed: false, announce: null };
    sockets.push(state);

    const send = (buffer, port = MDNS_PORT, address = MDNS_ADDRESS) => {
      const failureKey = `send:${group.interface ?? 'default'}:${group.localAddress ?? ''}`;
      try {
        socket.send(buffer, 0, buffer.length, port, address, (error) => {
          if (!error) return;
          warnOnce(failureKey, 'mDNS send failed', {
            code: error?.code ?? undefined,
            message: error?.message ?? String(error),
            interface: group.interface ?? undefined,
            localAddress: group.localAddress ?? undefined,
            destination: `${address}:${port}`,
          });
        });
      } catch (error) {
        warnOnce(failureKey, 'mDNS send failed', {
          code: error?.code ?? undefined,
          message: error?.message ?? String(error),
          interface: group.interface ?? undefined,
          localAddress: group.localAddress ?? undefined,
          destination: `${address}:${port}`,
        });
      }
    };

    const announce = (goodbye = false) => {
      if ((closed && !goodbye) || state.closed) return;
      send(buildAnnouncement(groupConfig, { goodbye }));
    };
    state.announce = announce;

    socket.on('message', (message, rinfo) => {
      if (closed || state.closed) return;
      try {
        const query = parseDnsMessage(message);
        if (!query || query.isResponse) return;
        // A QU question asks for a direct unicast reply even when the querier
        // uses port 5353 (Android's NsdManager does this for its first query).
        const unicastResponse = query.questions.some((question) => question.unicastResponse);
        const direct = Boolean(rinfo && rinfo.port && rinfo.address && (rinfo.port !== MDNS_PORT || unicastResponse));
        const response = buildResponse(groupConfig, message, { id: direct ? query.id : 0 });
        if (!response) return;
        if (direct) send(response, rinfo.port, rinfo.address);
        else send(response);
      } catch (error) {
        logger?.warn?.('mDNS query handling failed', { message: error?.message ?? String(error) });
      }
    });

    socket.on('error', (error) => {
      logger?.warn?.('mDNS socket error', {
        code: error?.code ?? error?.message ?? String(error),
        interface: group.interface ?? undefined,
      });
      if (!state.closed) {
        state.closed = true;
        try {
          socket.close();
        } catch {
          // already closed
        }
      }
    });

    const interfaceBound = Boolean(group.interface && group.localAddress);
    try {
      socket.bind(MDNS_PORT, () => {
        if (closed || state.closed) return;
        if (interfaceBound) {
          try {
            socket.setMulticastInterface(group.localAddress);
          } catch (error) {
            logger?.warn?.('mDNS interface selection failed', {
              message: error?.message ?? String(error),
              interface: group.interface,
              address: group.localAddress,
            });
          }
        }
        try {
          if (interfaceBound) socket.addMembership(MDNS_ADDRESS, group.localAddress);
          else socket.addMembership(MDNS_ADDRESS);
        } catch (error) {
          logger?.warn?.('mDNS membership failed', {
            message: error?.message ?? String(error),
            interface: group.interface ?? undefined,
            address: group.localAddress ?? undefined,
          });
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
    } catch (error) {
      state.closed = true;
      logger?.warn?.('mDNS bind failed', {
        message: error?.message ?? String(error),
        interface: group.interface ?? undefined,
      });
      try {
        socket.close();
      } catch {
        // already closed
      }
    }
  }

  return {
    service: MDNS_SERVICE_NAME,
    instanceName: normalized.instanceName,
    targetName: normalized.targetName,
    port: normalized.port,
    address: MDNS_ADDRESS,
    bindings: groups.map((group) => ({
      interface: group.interface,
      address: group.interface ? group.localAddress : null,
      addresses: [...group.addresses],
    })),
    close() {
      if (closed) return;
      closed = true;
      for (const timer of timers) clearTimeout(timer);
      for (const state of sockets) {
        if (!state.closed) state.announce?.(true);
        try {
          if (state.group.interface && state.group.localAddress) {
            state.socket.dropMembership(MDNS_ADDRESS, state.group.localAddress);
          } else {
            state.socket.dropMembership(MDNS_ADDRESS);
          }
        } catch {
          // membership may not exist
        }
        try {
          state.socket.close();
        } catch {
          // already closed
        }
      }
    },
  };
}
