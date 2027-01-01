/**
 * Shared fixtures for the cross-host conformance suite.
 *
 * Starts the real DSH and Pi hosts (production adapter code) in this process
 * or as a stub child, over a fake DSH services seam and a stub `pi --mode rpc`
 * child. The suite then talks only HTTP/WebSocket through
 * tools/protocol-client.mjs, never through host internals.
 *
 * Every host uses a temporary home/workspace/session directory and an
 * ephemeral loopback port. No real DSH, Pi, model or user configuration is
 * touched.
 */

import dgram from 'node:dgram';
import { mkdir, mkdtemp, rm, symlink } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createDshHost } from '../../hosts/dsh/src/index.js';
import { PiHost } from '../../hosts/pi/src/index.js';
import { createFakeDshServices } from '../../tools/fixtures/fake-dsh-services.mjs';
import { connectHello, login } from '../../tools/protocol-client.mjs';

/** Fixed test PIN. Ephemeral temp hosts only; never a real credential. */
export const TEST_PIN = '482913';

export const STUB_PI_PATH = fileURLToPath(new URL('../../tools/fixtures/stub-pi.mjs', import.meta.url));

export const STUB_MODELS = [
  { id: 'stub-model', name: 'Stub Model', provider: 'stub', reasoning: true, input: ['text', 'image'] },
  { id: 'stub-fast', name: 'Stub Fast', provider: 'stub', reasoning: false, input: ['text'] },
];
export const STUB_THINKING = ['off', 'low', 'high'];

/** Prompt-capable `get_commands` rows the conformance stub Pi reports. */
export const STUB_PI_COMMANDS = [
  {
    name: 'fix-tests',
    description: 'Fix failing tests',
    source: 'prompt',
    sourceInfo: { path: '/home/me/.pi/agent/prompts/fix-tests.md', source: 'local', scope: 'project', origin: 'top-level' },
  },
  {
    name: 'deploy',
    description: 'Deploy the app',
    source: 'extension',
    sourceInfo: { path: '/home/me/.pi/agent/extensions/deploy.ts', source: 'local', scope: 'user', origin: 'top-level' },
  },
  {
    name: 'skill:pdf-tools',
    description: 'Extract text from PDFs',
    source: 'skill',
    sourceInfo: { path: '/home/me/.pi/agent/skills/pdf-tools/SKILL.md', source: 'auto', scope: 'user', origin: 'top-level' },
  },
];

export const CAPABILITY_KEYS = Object.freeze([
  'rename', 'delete', 'pin', 'archive', 'search', 'create', 'browse', 'modelPicker', 'thinkingPicker',
  'images', 'files', 'editMessage', 'retryMessage', 'stop', 'interactions', 'alerts', 'deliveryTicks', 'liveFollow',
  'sandboxPolicy', 'agentUpdates', 'fileDownload', 'questionCustomAnswers', 'autocomplete', 'hostCommands',
  'agentTeams', 'queue', 'steer',
]);

function captureLogger(logs) {
  const push = (...args) => {
    try {
      logs.push(args.map((value) => (typeof value === 'string' ? value : JSON.stringify(value))).join(' '));
    } catch {
      logs.push(String(args[0] ?? ''));
    }
  };
  return { debug: push, info: push, warn: push, error: push };
}

/**
 * Start the real DSH host over the independent fake DshServices seam.
 * Returns baseUrl/wsUrl plus fixture and host handles for assertions.
 */
export async function startDsh({ config = {}, now } = {}) {
  const fixture = await createFakeDshServices();
  // DSH 0.4 seam: the real host reads Team state from its projections; the
  // independent conformance fixture exposes the equivalent service hook.
  const teamStates = new Map();
  fixture.services.available.agentTeams = true;
  fixture.services.readTeamState = async (sessionId) => {
    const state = teamStates.get(sessionId);
    return state === undefined ? null : JSON.parse(JSON.stringify(state));
  };
  fixture.setTeamState = (sessionId, state) => {
    if (state === null || state === undefined) teamStates.delete(sessionId);
    else teamStates.set(sessionId, JSON.parse(JSON.stringify(state)));
  };
  const dataDir = path.join(fixture.home, '.config', 'agentlan', 'dsh');
  const pinFile = path.join(dataDir, 'pin');
  const logs = [];
  const state = await createDshHost({
    services: fixture.services,
    config: {
      port: 0,
      bind: '127.0.0.1',
      name: 'Conformance DSH',
      home: fixture.home,
      roots: [fixture.home],
      pinFile,
      dataDir,
      printPairing: false,
      mdns: false,
      ...config,
    },
    ...(now ? { now } : {}),
    deps: { logger: captureLogger(logs), print: (text) => logs.push(`console:${text}`) },
  });
  const pin = state.host.auth.getPin();
  return {
    kind: 'dsh',
    fixture,
    state,
    host: state.host,
    pin,
    pinFile,
    dataDir,
    logs,
    baseUrl: `http://127.0.0.1:${state.host.port}`,
    wsUrl: `ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`,
    async stop() {
      await state.stop();
      await fixture.cleanup();
    },
  };
}

/**
 * Start the real PiHost wired to the stub Pi process and a temporary workspace.
 */
export async function startPi({ options = {} } = {}) {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-conformance-pi-'));
  const home = path.join(root, 'home');
  const workspaceRoot = path.join(root, 'workspaces');
  const alpha = path.join(workspaceRoot, 'alpha');
  const beta = path.join(workspaceRoot, 'beta');
  const sessionDir = path.join(root, 'sessions');
  const outside = await mkdtemp(path.join(os.tmpdir(), 'agentlan-conformance-pi-outside-'));
  await mkdir(home, { recursive: true });
  await mkdir(path.join(alpha, 'docs'), { recursive: true });
  await mkdir(path.join(alpha, 'nested', 'deeper'), { recursive: true });
  await mkdir(beta, { recursive: true });
  await mkdir(path.join(workspaceRoot, '.hidden'), { recursive: true });
  await mkdir(path.join(outside, 'secret'), { recursive: true });
  await mkdir(sessionDir, { recursive: true });
  await symlink(path.join(outside, 'secret'), path.join(workspaceRoot, 'escape-link')).catch(() => {});
  const pinFile = path.join(root, 'config', 'pi', 'pin');
  const logs = [];
  const piEnv = {
    STUB_PI_MODELS: JSON.stringify(STUB_MODELS),
    STUB_PI_THINKING: JSON.stringify(STUB_THINKING),
    STUB_PI_COMMANDS: JSON.stringify(options.piCommands ?? STUB_PI_COMMANDS),
    STUB_PI_STEP_MS: '2',
    STUB_PI_HOLD_MS: '30000',
    ...(options.piEnv ?? {}),
  };
  const host = new PiHost({
    name: 'Conformance Pi',
    version: '1.0.0',
    host: '127.0.0.1',
    port: 0,
    home,
    workspaceRoots: [workspaceRoot],
    sessionDir,
    pinFile,
    piBinary: process.execPath,
    piArgsPrefix: [STUB_PI_PATH],
    piEnv,
    mdns: false,
    printBanner: false,
    idleTimeoutMs: 60_000,
    logLevel: 'warn',
    logSink: (line) => logs.push(String(line)),
    ...options,
  });
  await host.start();
  const pin = host.server.auth.getPin();
  return {
    kind: 'pi',
    host,
    pin,
    pinFile,
    logs,
    root,
    home,
    workspaceRoot,
    alpha,
    beta,
    outside,
    sessionDir,
    baseUrl: `http://127.0.0.1:${host.port}`,
    wsUrl: `ws://127.0.0.1:${host.port}/agentlan/v1/ws`,
    async stop() {
      await host.stop();
      await rm(root, { recursive: true, force: true }).catch(() => {});
      await rm(outside, { recursive: true, force: true }).catch(() => {});
    },
  };
}

/** Login and throw on failure; returns the cookie pair. */
export async function loginOrThrow(env, pin = env.pin) {
  const response = await login(env.baseUrl, pin);
  if (response.status !== 200 || !response.cookie) {
    throw new Error(`login failed: status=${response.status} body=${JSON.stringify(response.body)}`);
  }
  return response.cookie;
}

/** Login, open the WebSocket and wait for hello. */
export async function openClient(env, { cookie, alerts = false } = {}) {
  const resolvedCookie = cookie ?? (await loginOrThrow(env));
  const client = await connectHello(env.wsUrl, resolvedCookie);
  const opened = [];
  if (alerts) {
    const snapshot = await client.request('alerts.watch', { enabled: true });
    opened.push({ kind: 'alerts', snapshot });
  }
  return { client, cookie: resolvedCookie, alertsSnapshot: opened[0]?.snapshot };
}

// ------------------------------------------------------------------ mDNS ---

class FakeMdnsSocket {
  constructor() {
    this.handlers = new Map();
    this.sent = [];
    this.closed = false;
    this.boundPort = null;
    this.memberships = [];
  }

  on(event, callback) {
    const list = this.handlers.get(event) ?? [];
    list.push(callback);
    this.handlers.set(event, list);
    return this;
  }

  bind(port, callback) {
    this.boundPort = port;
    callback?.();
    return this;
  }

  addMembership(address) {
    this.memberships.push(address);
  }

  setMulticastTTL(ttl) {
    this.ttl = ttl;
  }

  dropMembership() {}

  close() {
    this.closed = true;
  }

  send(buffer, offset, length, port, address, callback) {
    this.sent.push({ buffer: Buffer.from(buffer.subarray(offset, offset + length)), port, address });
    callback?.();
  }

  emit(event, ...args) {
    for (const callback of this.handlers.get(event) ?? []) callback(...args);
  }
}

/**
 * Patch node:dgram so the host's mDNS advertiser uses a recording fake socket.
 * Deterministic and multicast-free; restore in a finally block.
 */
export function installFakeDgram() {
  const original = dgram.createSocket;
  const sockets = [];
  dgram.createSocket = () => {
    const socket = new FakeMdnsSocket();
    sockets.push(socket);
    return socket;
  };
  return {
    sockets,
    restore() {
      dgram.createSocket = original;
    },
  };
}

// ------------------------------------------------------- DNS record parsing

/**
 * Parse DNS answers (and additionals) from a message produced by the shared
 * mDNS responder. Uses the shared name decoder for compression pointers.
 */
export function parseDnsRecords(buffer, { decodeDnsName }) {
  const header = {
    id: buffer.readUInt16BE(0),
    flags: buffer.readUInt16BE(2),
    questions: buffer.readUInt16BE(4),
    answers: buffer.readUInt16BE(6),
    authority: buffer.readUInt16BE(8),
    additional: buffer.readUInt16BE(10),
  };
  header.isResponse = (header.flags & 0x8000) !== 0;
  let offset = 12;
  for (let index = 0; index < header.questions; index += 1) {
    const decoded = decodeDnsName(buffer, offset);
    offset = decoded.offset + 4;
  }
  const parseRecords = (count) => {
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
      if (type === 12) data = decodeDnsName(buffer, rdataStart).name;
      else if (type === 1) data = [...rdata].join('.');
      else if (type === 16) {
        data = [];
        let position = 0;
        while (position < rdata.length) {
          const length = rdata[position];
          data.push(rdata.subarray(position + 1, position + 1 + length).toString('utf8'));
          position += 1 + length;
        }
      } else if (type === 33) {
        data = { priority: rdata.readUInt16BE(0), weight: rdata.readUInt16BE(2), port: rdata.readUInt16BE(4), target: decodeDnsName(buffer, rdataStart + 6).name };
      }
      records.push({ name: decoded.name, type, klass, ttl, data });
    }
    return records;
  };
  return { header, answers: parseRecords(header.answers), additionals: parseRecords(header.additional) };
}
