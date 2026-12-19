/**
 * Test harness for hosts/pi: temporary workspace/session directories, a PiHost
 * wired to the stub Pi process, fixture session copies and client helpers.
 * Never spawns a real Pi binary or a model.
 */

import { mkdir, mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';
import {
  connectWs,
  httpRequest,
  login as sharedLogin,
  uploadFiles,
} from '../../shared/test-support/harness.js';
import { PiHost } from '../src/pi-host.js';

export const TEST_PIN = '123456';
export const STUB_PATH = fileURLToPath(new URL('./stub-pi.js', import.meta.url));
const FIXTURES_DIR = fileURLToPath(new URL('../test/fixtures/sessions', import.meta.url));

export const STUB_MODELS = [
  { id: 'stub-model', name: 'Stub Model', provider: 'stub', reasoning: true, input: ['text', 'image'] },
  { id: 'stub-fast', name: 'Stub Fast', provider: 'stub', reasoning: false, input: ['text'] },
];

export const STUB_THINKING = ['off', 'low', 'medium', 'high'];

/** Create a temporary workspace/session/log environment. */
export async function createTestEnv({ fixtures = false, workspaceName = 'workspace' } = {}) {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-pi-'));
  const workspace = path.join(root, workspaceName);
  const sessionDir = path.join(root, 'sessions');
  const logPath = path.join(root, 'stub-pi.log');
  await mkdir(workspace, { recursive: true });
  await mkdir(sessionDir, { recursive: true });
  if (fixtures) await copyFixtureSessions(sessionDir, workspace);
  return {
    root,
    workspace,
    sessionDir,
    logPath,
    cleanup: () => rm(root, { recursive: true, force: true }),
  };
}

async function listFixtureFiles(dir, base = dir) {
  const result = [];
  let entries = [];
  try {
    entries = await readdir(dir, { withFileTypes: true });
  } catch {
    return result;
  }
  for (const entry of entries) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) result.push(...await listFixtureFiles(full, base));
    else if (entry.name.endsWith('.jsonl')) result.push({ full, relative: path.relative(base, full) });
  }
  return result;
}

/** Copy the committed JSONL fixtures into a temp session dir, binding the placeholder workspace. */
export async function copyFixtureSessions(sessionDir, workspace) {
  const files = await listFixtureFiles(FIXTURES_DIR);
  for (const file of files) {
    const raw = await readFile(file.full, 'utf8');
    const escapedWorkspace = JSON.stringify(workspace).slice(1, -1);
    const content = raw.split('__FIXTURE_WORKSPACE__').join(escapedWorkspace);
    const destination = path.join(sessionDir, file.relative);
    await mkdir(path.dirname(destination), { recursive: true });
    await writeFile(destination, content, 'utf8');
  }
  return files.length;
}

/**
 * Start a PiHost wired to the stub Pi process.
 *
 * @param {{
 *   fixtures?: boolean,
 *   pin?: string,
 *   stubEnv?: object,
 *   logLevel?: string,
 *   idleTimeoutMs?: number,
 *   hostEnv?: object,
 *   piOptions?: object,
 * }} [options]
 */
export async function startTestPiHost(options = {}) {
  const env = options.hostEnv ?? await createTestEnv({ fixtures: options.fixtures === true });
  const logs = [];
  const pin = options.pin ?? TEST_PIN;
  const stubEnv = {
    STUB_PI_LOG: env.logPath,
    STUB_PI_SESSION_DIR: env.sessionDir,
    STUB_PI_MODELS: JSON.stringify(options.stubModels ?? STUB_MODELS),
    STUB_PI_THINKING: JSON.stringify(options.stubThinking ?? STUB_THINKING),
    STUB_PI_STATE_MODEL: JSON.stringify((options.stubModels ?? STUB_MODELS)[0] ?? null),
    ...(options.stubEnv ?? {}),
  };
  const hostOptions = {
    name: options.name ?? 'Test Pi',
    version: '0.1.0',
    host: '127.0.0.1',
    port: 0,
    pin,
    home: env.root,
    workspaceRoots: [env.root],
    sessionDir: env.sessionDir,
    piBinary: process.execPath,
    piArgsPrefix: [STUB_PATH],
    piEnv: stubEnv,
    mdns: false,
    printBanner: false,
    idleTimeoutMs: options.idleTimeoutMs ?? 60_000,
    logLevel: options.logLevel ?? 'warn',
    logSink: (line) => logs.push(line),
    ...(options.piOptions ?? {}),
  };
  if (options.hostEnv !== undefined) hostOptions.home = env.root;
  const host = new PiHost(hostOptions);
  await host.start();
  const baseUrl = `http://127.0.0.1:${host.port}`;
  const wsUrl = `ws://127.0.0.1:${host.port}/agentlan/v1/ws`;

  const readStubLog = async () => {
    let text = '';
    try {
      text = await readFile(env.logPath, 'utf8');
    } catch {
      return [];
    }
    const records = [];
    for (const rawLine of text.split('\n')) {
      const line = rawLine.replace(/\r$/, '');
      if (line.trim().length === 0) continue;
      try {
        records.push(JSON.parse(line));
      } catch {
        // ignore partial line
      }
    }
    return records;
  };

  const client = {
    host,
    env,
    pin,
    baseUrl,
    wsUrl,
    logs,
    readStubLog,
    async clearStubLog() {
      await writeFile(env.logPath, '', 'utf8');
    },
    async spawnRecords() {
      return (await readStubLog()).filter((record) => record.event === 'spawn');
    },
    async sessionSpawns(sessionId) {
      return (await readStubLog()).filter((record) => record.event === 'spawn' && record.probe !== true && (!sessionId || record.sessionId === sessionId));
    },
    async commands(command) {
      return (await readStubLog()).filter((record) => record.event === 'command' && (!command || record.command === command));
    },
    async uiResponses() {
      return (await readStubLog()).filter((record) => record.event === 'extension_ui_response' || record.event === 'extension_ui_response_received');
    },
    http(pathname, requestOptions) {
      return httpRequest(baseUrl, pathname, requestOptions);
    },
    login(candidatePin = pin) {
      return sharedLogin(baseUrl, candidatePin);
    },
    async connect(cookie) {
      return connectWs(wsUrl, cookie);
    },
    /** Connect and also record every message received from that point on. */
    async connectCollector(cookie) {
      const client = await connectWs(wsUrl, cookie);
      const messages = [];
      client.ws.addEventListener('message', (event) => {
        try {
          messages.push(JSON.parse(String(event.data)));
        } catch {
          messages.push({ type: '__unparsed__', raw: String(event.data) });
        }
      });
      return { client, messages };
    },
    upload(cookie, optionsUpload) {
      return uploadFiles(baseUrl, cookie, optionsUpload);
    },
    async cleanup() {
      try {
        await host.stop();
      } finally {
        if (options.hostEnv === undefined) await env.cleanup();
      }
    },
  };
  return client;
}

/** Write arbitrary files under a workspace (test helper). */
export async function writeWorkspaceFile(workspace, relativePath, content = 'x') {
  const full = path.join(workspace, relativePath);
  await mkdir(path.dirname(full), { recursive: true });
  await writeFile(full, content, 'utf8');
  return full;
}

export { connectWs, httpRequest, uploadFiles };
