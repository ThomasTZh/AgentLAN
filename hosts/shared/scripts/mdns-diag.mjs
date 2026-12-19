#!/usr/bin/env node
/**
 * AgentLAN mDNS diagnostics.
 *
 * Shows which private IPv4 addresses and interfaces the hosts advertise, which
 * interface each mDNS socket binds to, and what the OS multicast route to
 * 224.0.0.251 currently selects (a VPN/overlay route there is a common cause of
 * discovery failures). With --probe it sends PTR queries for
 * `_agentlan._tcp.local` on every selected LAN interface and prints the
 * AgentLAN services that answer.
 *
 * Usage:
 *   node hosts/shared/scripts/mdns-diag.mjs
 *   node hosts/shared/scripts/mdns-diag.mjs --probe [--seconds 4]
 *   node hosts/shared/scripts/mdns-diag.mjs --json
 */

import { execFileSync } from 'node:child_process';
import dgram from 'node:dgram';
import os from 'node:os';
import process from 'node:process';
import {
  MDNS_ADDRESS,
  MDNS_PORT,
  MDNS_SERVICE_NAME,
  decodeDnsName,
  detectDefaultRouteInterfaces,
  detectLanAddresses,
  encodeDnsQuery,
  resolveMdnsInterfaces,
} from '../src/index.js';

const HELP = `AgentLAN mDNS diagnostics

Usage:
  node hosts/shared/scripts/mdns-diag.mjs [--probe] [--seconds N] [--json]

Options:
  --probe       Query _agentlan._tcp.local on every selected LAN interface
  --seconds N   How long to collect probe responses (default 4)
  --json        Print the report as JSON
  --help        Show this help
`;

function parseArgs(argv) {
  const options = { probe: false, seconds: 4, json: false, help: false };
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index];
    if (arg === '--probe') options.probe = true;
    else if (arg === '--json') options.json = true;
    else if (arg === '--help' || arg === '-h') options.help = true;
    else if (arg === '--seconds') {
      index += 1;
      const value = Number(argv[index]);
      if (!Number.isFinite(value) || value <= 0) throw new Error('--seconds needs a positive number');
      options.seconds = value;
    } else {
      throw new Error(`Unknown option: ${arg}`);
    }
  }
  return options;
}

function osMulticastRoute(address) {
  try {
    const output = execFileSync('ip', ['route', 'get', address], { encoding: 'utf8', timeout: 2000 });
    return output.trim().split('\n')[0] || null;
  } catch {
    return null;
  }
}

function routeDevice(route) {
  if (typeof route !== 'string') return null;
  const match = /\bdev\s+(\S+)/.exec(route);
  return match ? match[1] : null;
}

function parseDnsRecord(buffer, offset) {
  const decoded = decodeDnsName(buffer, offset);
  const position = decoded.offset;
  if (position + 10 > buffer.length) throw new Error('truncated record');
  const type = buffer.readUInt16BE(position);
  const klass = buffer.readUInt16BE(position + 2) & 0x7fff;
  const ttl = buffer.readUInt32BE(position + 4);
  const length = buffer.readUInt16BE(position + 8);
  const dataStart = position + 10;
  if (dataStart + length > buffer.length) throw new Error('record data out of bounds');
  let data = null;
  if (type === 1 && length === 4) {
    data = [...buffer.subarray(dataStart, dataStart + 4)].join('.');
  } else if (type === 12) {
    data = decodeDnsName(buffer, dataStart).name;
  } else if (type === 33 && length >= 7) {
    data = {
      priority: buffer.readUInt16BE(dataStart),
      weight: buffer.readUInt16BE(dataStart + 2),
      port: buffer.readUInt16BE(dataStart + 4),
      target: decodeDnsName(buffer, dataStart + 6).name,
    };
  } else if (type === 16) {
    const strings = [];
    let cursor = dataStart;
    while (cursor < dataStart + length) {
      const size = buffer[cursor];
      strings.push(buffer.subarray(cursor + 1, cursor + 1 + size).toString('utf8'));
      cursor += 1 + size;
    }
    data = strings;
  }
  return { record: { name: decoded.name, type, class: klass, ttl, data }, nextOffset: dataStart + length };
}

function parseResponse(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 12) return null;
  const flags = buffer.readUInt16BE(2);
  if ((flags & 0x8000) === 0) return null; // not a response
  const questionCount = buffer.readUInt16BE(4);
  const answerCount = buffer.readUInt16BE(6);
  const additionalCount = buffer.readUInt16BE(10);
  try {
    let offset = 12;
    for (let index = 0; index < questionCount; index += 1) {
      offset = decodeDnsName(buffer, offset).offset + 4;
    }
    const records = [];
    for (let index = 0; index < answerCount + additionalCount; index += 1) {
      const parsed = parseDnsRecord(buffer, offset);
      records.push({ section: index < answerCount ? 'answer' : 'additional', ...parsed.record });
      offset = parsed.nextOffset;
    }
    return records;
  } catch {
    return null;
  }
}

const TYPE_NAMES = { 1: 'A', 12: 'PTR', 16: 'TXT', 28: 'AAAA', 33: 'SRV' };

function formatRecord(record) {
  const type = TYPE_NAMES[record.type] ?? `TYPE${record.type}`;
  let data = record.data;
  if (record.type === 33 && data) data = `${data.target}:${data.port}`;
  if (Array.isArray(data)) data = data.join(' ');
  return `${record.name} ${type} ${record.ttl}s ${data ?? '(data omitted)'}`;
}

function collectReport() {
  const networkInterfaces = os.networkInterfaces();
  const defaultRouteInterfaces = detectDefaultRouteInterfaces();
  const lanAddresses = detectLanAddresses({ networkInterfaces, defaultRouteInterfaces });
  const bindings = resolveMdnsInterfaces(lanAddresses, networkInterfaces).map((binding) => ({
    interface: binding.interface,
    localAddress: binding.interface ? binding.localAddress : null,
    addresses: binding.addresses,
  }));
  const interfaces = [];
  for (const [name, entries] of Object.entries(networkInterfaces ?? {})) {
    for (const entry of entries ?? []) {
      if (entry.family !== 'IPv4' && entry.family !== 4) continue;
      interfaces.push({
        name,
        address: entry.address,
        internal: Boolean(entry.internal),
        selected: lanAddresses.includes(entry.address),
      });
    }
  }
  const multicastRoute = osMulticastRoute(MDNS_ADDRESS);
  return {
    hostname: os.hostname(),
    defaultRouteInterfaces,
    lanAddresses,
    bindings,
    interfaces,
    multicastRoute,
    multicastRouteInterface: routeDevice(multicastRoute),
  };
}

function probe(options, bindings) {
  return new Promise((resolve) => {
    const responses = [];
    const socket = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    const query = encodeDnsQuery({ name: MDNS_SERVICE_NAME, type: 12 });
    const targets = bindings.some((binding) => binding.localAddress)
      ? bindings.filter((binding) => binding.localAddress)
      : bindings;
    let done = false;
    const finish = () => {
      if (done) return;
      done = true;
      try {
        socket.close();
      } catch {
        // already closed
      }
      resolve(responses);
    };
    socket.on('error', (error) => {
      responses.push({ error: error?.message ?? String(error) });
      finish();
    });
    socket.on('message', (message, rinfo) => {
      const records = parseResponse(message);
      if (!records) return;
      if (!records.some((record) => /_agentlan/i.test(record.name))) return;
      responses.push({ from: `${rinfo.address}:${rinfo.port}`, records });
    });
    socket.bind(0, () => {
      try {
        socket.setMulticastTTL(255);
      } catch {
        // not fatal
      }
      const sendRound = () => {
        if (done) return;
        for (const binding of targets) {
          try {
            if (binding.localAddress) socket.setMulticastInterface(binding.localAddress);
            socket.send(query, 0, query.length, MDNS_PORT, MDNS_ADDRESS, (error) => {
              if (error) responses.push({ error: `send via ${binding.interface ?? 'default route'}: ${error.message}` });
            });
          } catch (error) {
            responses.push({ error: `send via ${binding.interface ?? 'default route'}: ${error?.message ?? String(error)}` });
          }
        }
      };
      sendRound();
      setTimeout(sendRound, 1200);
      setTimeout(finish, Math.max(1500, options.seconds * 1000));
    });
  });
}

function printReport(report, options, responses) {
  const lines = [`AgentLAN mDNS diagnostics for ${report.hostname}`, '', 'IPv4 interfaces:'];
  if (report.interfaces.length === 0) lines.push('  (none)');
  for (const entry of report.interfaces) {
    const state = entry.internal ? 'loopback' : entry.selected ? 'selected' : 'skipped';
    lines.push(`  ${entry.name.padEnd(12)} ${entry.address.padEnd(15)} ${state}`);
  }
  lines.push(`Default IPv4 route interfaces (main table): ${report.defaultRouteInterfaces.join(', ') || '(none detected)'}`);
  lines.push(`OS multicast route to ${MDNS_ADDRESS}: ${report.multicastRoute ?? '(ip route unavailable)'}`);
  if (
    report.multicastRouteInterface &&
    !report.bindings.some((binding) => binding.interface === report.multicastRouteInterface)
  ) {
    lines.push(`  Note: the OS multicast route uses ${report.multicastRouteInterface}, which is not an advertised LAN interface.`);
    lines.push('  AgentLAN binds each mDNS socket to the advertised interface explicitly, so this route is bypassed.');
  }
  lines.push('mDNS bindings:');
  for (const binding of report.bindings) {
    if (binding.addresses.length === 0) {
      lines.push('  (no private LAN addresses detected; OS default route, no A records)');
    } else if (binding.interface) {
      lines.push(`  ${binding.interface} -> ${binding.localAddress}: A ${binding.addresses.join(', ')}`);
    } else {
      lines.push(`  OS default route: A ${binding.addresses.join(', ')}`);
    }
  }
  if (options.probe) {
    lines.push('', 'Probe responses for _agentlan._tcp.local:');
    if (responses.length === 0) lines.push('  (no AgentLAN host answered)');
    for (const response of responses) {
      if (response.error) {
        lines.push(`  error: ${response.error}`);
        continue;
      }
      lines.push(`  from ${response.from}`);
      for (const record of response.records) lines.push(`    ${formatRecord(record)}`);
    }
  } else {
    lines.push('', 'Run with --probe to query _agentlan._tcp.local on each selected interface.');
  }
  process.stdout.write(`${lines.join('\n')}\n`);
}

async function main(argv) {
  let options;
  try {
    options = parseArgs(argv);
  } catch (error) {
    process.stderr.write(`${error.message}\n\n${HELP}\n`);
    process.exitCode = 2;
    return;
  }
  if (options.help) {
    process.stdout.write(`${HELP}\n`);
    return;
  }
  const report = collectReport();
  const responses = options.probe ? await probe(options, report.bindings) : [];
  if (options.json) {
    process.stdout.write(`${JSON.stringify({ ...report, ...(options.probe ? { probe: responses } : {}) }, null, 2)}\n`);
  } else {
    printReport(report, options, responses);
  }
}

await main(process.argv.slice(2));
