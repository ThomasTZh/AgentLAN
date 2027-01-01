/**
 * Test helpers for hosts/shared: a fake harness adapter, server launcher,
 * HTTP/WebSocket clients. Lives outside test/ so node --test does not treat it
 * as a test file.
 */

import http from 'node:http';
import { HostError, createHostServer, workspaceFromPath } from '../src/index.js';

export const TEST_PIN = '123456';
export const BASE_TIME = 1_700_000_000_000;

export const DEFAULT_TEST_CAPABILITIES = Object.freeze({
  rename: true,
  delete: true,
  pin: true,
  archive: true,
  search: true,
  create: true,
  browse: true,
  modelPicker: true,
  thinkingPicker: true,
  images: true,
  files: true,
  editMessage: true,
  retryMessage: true,
  stop: true,
  interactions: true,
  alerts: true,
  deliveryTicks: false,
  liveFollow: true,
  fileDownload: true,
  autocomplete: true,
  hostCommands: true,
  queue: true,
  steer: true,
});

/**
 * In-memory fake adapter implementing every command.
 * Overrides replace individual handlers.
 */
export function createFakeAdapter(overrides = {}) {
  const sessions = new Map();
  const makeSession = (id, title, extra = {}) => ({
    id,
    title,
    workspaceId: '/home/test/proj',
    workspaceName: 'proj',
    createdAt: BASE_TIME,
    updatedAt: BASE_TIME + 1000,
    pinned: false,
    archived: false,
    running: false,
    pendingInteractions: 0,
    ...extra,
  });
  sessions.set('s1', makeSession('s1', 'First chat'));
  sessions.set('s2', makeSession('s2', 'Second chat'));

  const calls = [];
  const record = (name, params) => calls.push({ name, params });
  let uploadSeq = 0;

  const adapter = {
    calls,
    sessions,
    sessionsList(params) {
      record('sessionsList', params);
      return { sessions: [...sessions.values()].map((session) => ({ ...session })) };
    },
    sessionsSearch(params) {
      record('sessionsSearch', params);
      const found = [...sessions.values()].filter((session) => session.title.toLowerCase().includes(params.query.toLowerCase()));
      return { results: found.map((session) => ({ session: { ...session }, match: 'title', snippet: session.title })) };
    },
    sessionsCreate(params) {
      record('sessionsCreate', params);
      const id = `s${sessions.size + 1}`;
      const session = makeSession(id, params.title ?? 'New chat', {
        workspaceId: params.workspaceId,
        workspaceName: params.workspaceId.split('/').pop(),
      });
      sessions.set(id, session);
      return { session: { ...session } };
    },
    sessionsOpen(params) {
      record('sessionsOpen', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      return {
        session: { ...session },
        transcript: {
          items: [
            { id: 'm1', role: 'user', kind: 'message', text: 'Hello', createdAt: BASE_TIME, status: 'complete' },
            { id: 'm2', role: 'assistant', kind: 'message', text: 'Hi there', createdAt: BASE_TIME + 1, status: 'complete' },
          ],
        },
        pendingInteractions: [],
        activeRun: null,
      };
    },
    sessionsRename(params) {
      record('sessionsRename', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      session.title = params.title;
      session.updatedAt += 1;
      return { session: { ...session } };
    },
    sessionsDelete(params) {
      record('sessionsDelete', params);
      if (!sessions.delete(params.sessionId)) throw new HostError('not-found', 'Chat not found.');
      return { sessionId: params.sessionId, deleted: true };
    },
    sessionsArchive(params) {
      record('sessionsArchive', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      session.archived = params.archived;
      return { session: { ...session } };
    },
    sessionsPin(params) {
      record('sessionsPin', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      session.pinned = params.pinned;
      return { session: { ...session } };
    },
    sessionPrompt(params) {
      record('sessionPrompt', params);
      if (!sessions.has(params.sessionId)) throw new HostError('not-found', 'Chat not found.');
      const session = sessions.get(params.sessionId);
      if (session.running) {
        if (!params.delivery) throw new HostError('busy', 'The chat is already working.');
        return {
          sessionId: params.sessionId,
          runId: 'r1',
          userItemId: 'u-queued',
          queued: true,
          delivery: params.delivery,
        };
      }
      return {
        sessionId: params.sessionId,
        runId: 'r1',
        userItemId: 'u1',
        ...(params.delivery ? { queued: false, delivery: params.delivery } : {}),
      };
    },
    sessionStop(params) {
      record('sessionStop', params);
      return { sessionId: params.sessionId, stopped: true };
    },
    sessionSetModel(params) {
      record('sessionSetModel', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      session.model = params.model;
      return { session: { ...session } };
    },
    sessionSetThinking(params) {
      record('sessionSetThinking', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      session.thinking = params.thinking;
      return { session: { ...session } };
    },
    sessionAutocomplete(params) {
      record('sessionAutocomplete', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      const candidates = [
        { kind: 'skill', name: 'code-review', description: 'Review changes.', insertText: '/code-review ' },
        { kind: 'skill', name: 'brainstorm', description: 'Explore ideas.', insertText: '/brainstorm ' },
      ];
      const query = typeof params.query === 'string' ? params.query.toLowerCase() : '';
      const matched = query.length === 0
        ? candidates
        : /\s/u.test(query)
          ? []
          : candidates.filter((candidate) => candidate.name.includes(query));
      return { sessionId: session.id, trigger: '/', candidates: matched };
    },
    sessionCommand(params) {
      record('sessionCommand', params);
      const session = sessions.get(params.sessionId);
      if (!session) throw new HostError('not-found', 'Chat not found.');
      const trimmed = params.line.trim();
      if (trimmed === '/compact') {
        return { sessionId: session.id, matched: true, command: { name: 'compact', kind: 'success', text: 'Compacted.' } };
      }
      if (trimmed === '/plan') {
        return { sessionId: session.id, matched: true, command: { name: 'plan', kind: 'success' } };
      }
      if (trimmed === '/explode') {
        return { sessionId: session.id, matched: true, command: { name: 'explode', kind: 'error', text: 'Boom.' } };
      }
      return { sessionId: session.id, matched: false };
    },
    workspaceList() {
      record('workspaceList', {});
      return { workspaces: [workspaceFromPath('/home/test/proj', { known: true, exists: true })] };
    },
    workspaceBrowse(params) {
      record('workspaceBrowse', params);
      return {
        path: params.path ?? '/home/test',
        parent: null,
        entries: [{ name: 'proj', path: '/home/test/proj', isDirectory: true }],
      };
    },
    interactionsAnswer(params) {
      record('interactionsAnswer', params);
      return { sessionId: params.sessionId, interactionId: params.interactionId, status: 'answered', answer: params.answer };
    },
    alertsSnapshot() {
      return { pending: [], activeRuns: [] };
    },
    getSessionSummary(sessionId) {
      const session = sessions.get(sessionId);
      return session ? { ...session } : null;
    },
    saveUpload({ sessionId, kind, filename, mime, data }) {
      record('saveUpload', { sessionId, kind, filename, mime, size: data.length });
      uploadSeq += 1;
      return {
        id: `up_${uploadSeq}`,
        name: filename,
        mime,
        size: data.length,
        kind,
        sha256: 'test-sha256',
      };
    },
    ...overrides,
  };
  return adapter;
}

export async function startTestServer({ adapter = createFakeAdapter(), capabilities = {}, ...options } = {}) {
  const pin = options.pin ?? TEST_PIN;
  const host = createHostServer({
    harness: 'dsh',
    name: 'Test DSH',
    version: '1.2.3',
    pin,
    host: '127.0.0.1',
    port: 0,
    mdns: false,
    logLevel: 'silent',
    models: [
      { id: 'model-one', label: 'Model One' },
      { id: 'model-two', label: 'Model Two', supportsVision: true },
    ],
    thinking: [
      { id: 'low', label: 'Low' },
      { id: 'high', label: 'High' },
    ],
    defaultModel: 'model-one',
    defaultThinking: 'low',
    ...options,
    adapter,
    capabilities: { ...DEFAULT_TEST_CAPABILITIES, ...capabilities },
  });
  await host.start();
  const baseUrl = `http://127.0.0.1:${host.port}`;
  const wsUrl = `ws://127.0.0.1:${host.port}/agentlan/v1/ws`;
  return {
    host,
    adapter,
    pin,
    baseUrl,
    wsUrl,
    close: () => host.stop(),
  };
}

export async function httpRequest(baseUrl, path, { method = 'GET', body, headers = {} } = {}) {
  const init = { method, headers: { ...headers } };
  if (body !== undefined) {
    if (typeof body === 'string' || Buffer.isBuffer(body)) {
      init.body = body;
      if (!('Content-Type' in init.headers) && typeof body === 'string') init.headers['Content-Type'] = 'application/json';
    } else {
      init.body = JSON.stringify(body);
      init.headers['Content-Type'] = 'application/json';
    }
  }
  const response = await fetch(`${baseUrl}${path}`, init);
  const text = await response.text();
  let json = null;
  try {
    json = text.length > 0 ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  const setCookies = typeof response.headers.getSetCookie === 'function' ? response.headers.getSetCookie() : [];
  return { status: response.status, headers: response.headers, body: json, text, setCookies };
}

/**
 * Raw node:http request for cases where the server intentionally responds
 * before reading the request body. Node 24 fetch rejects with EPIPE when the
 * server closes the socket after an early response; node:http can still read
 * the response and late socket errors are ignored once it has started.
 */
export function rawHttpRequest(baseUrl, path, { method = 'GET', body, headers = {} } = {}) {
  const url = new URL(path, baseUrl);
  const headerNames = new Set(Object.keys(headers).map((name) => name.toLowerCase()));
  const requestHeaders = { ...headers };
  let payload;
  if (body !== undefined) {
    if (typeof body === 'string' || Buffer.isBuffer(body)) {
      payload = Buffer.isBuffer(body) ? body : Buffer.from(body, 'utf8');
      if (!headerNames.has('content-type') && typeof body === 'string') {
        requestHeaders['Content-Type'] = 'application/json';
      }
    } else {
      payload = Buffer.from(JSON.stringify(body), 'utf8');
      requestHeaders['Content-Type'] = 'application/json';
    }
    if (!headerNames.has('content-length')) requestHeaders['Content-Length'] = String(payload.length);
  }
  return new Promise((resolve, reject) => {
    let settled = false;
    let responseStarted = false;
    const request = http.request(url, { method, headers: requestHeaders, agent: false });
    request.on('response', (response) => {
      responseStarted = true;
      const chunks = [];
      response.on('data', (chunk) => chunks.push(chunk));
      response.on('error', (error) => {
        if (settled) return;
        settled = true;
        reject(error);
      });
      response.on('end', () => {
        if (settled) return;
        settled = true;
        const text = Buffer.concat(chunks).toString('utf8');
        let json = null;
        try {
          json = text.length > 0 ? JSON.parse(text) : null;
        } catch {
          json = null;
        }
        const setCookie = response.headers['set-cookie'];
        const setCookies = Array.isArray(setCookie) ? setCookie : [];
        resolve({ status: response.statusCode, headers: response.headers, body: json, text, setCookies });
      });
    });
    request.on('error', (error) => {
      if (settled || responseStarted) return;
      settled = true;
      reject(error);
    });
    request.end(payload);
  });
}

export async function login(baseUrl, pin = TEST_PIN) {
  const response = await httpRequest(baseUrl, '/agentlan/v1/login', { method: 'POST', body: { pin } });
  let cookie = null;
  for (const header of response.setCookies) {
    const match = /^agentlan_session=([^;]+)/.exec(header);
    if (match) cookie = `agentlan_session=${match[1]}`;
  }
  return { ...response, cookie };
}

function buildMultipartBody({ sessionId, files, extraFields, boundary }) {
  const parts = [];
  if (sessionId !== undefined) {
    parts.push(`--${boundary}\r\nContent-Disposition: form-data; name="sessionId"\r\n\r\n${sessionId}\r\n`);
  }
  for (const field of Object.entries(extraFields)) {
    parts.push(`--${boundary}\r\nContent-Disposition: form-data; name="${field[0]}"\r\n\r\n${field[1]}\r\n`);
  }
  for (const file of files) {
    parts.push(
      `--${boundary}\r\nContent-Disposition: form-data; name="${file.field ?? 'file'}"; filename="${file.name}"\r\nContent-Type: ${file.mime}\r\n\r\n`,
    );
    parts.push(file.data);
    parts.push('\r\n');
  }
  parts.push(`--${boundary}--\r\n`);
  const chunks = parts.map((part) => (Buffer.isBuffer(part) ? part : Buffer.from(part, 'utf8')));
  return Buffer.concat(chunks);
}

export async function uploadFiles(baseUrl, cookie, { sessionId, files, extraFields = {}, boundary, raw = false }) {
  if (raw) {
    const selectedBoundary = boundary ?? `----agentlanTestBoundary${Math.random().toString(16).slice(2)}`;
    const body = buildMultipartBody({ sessionId, files, extraFields, boundary: selectedBoundary });
    return rawHttpRequest(baseUrl, '/agentlan/v1/upload', {
      method: 'POST',
      body,
      headers: {
        Cookie: cookie ?? '',
        'Content-Type': `multipart/form-data; boundary=${selectedBoundary}`,
        'Content-Length': String(body.length),
      },
    });
  }
  if (boundary) {
    // Manual multipart body for edge cases.
    const body = buildMultipartBody({ sessionId, files, extraFields, boundary });
    return httpRequest(baseUrl, '/agentlan/v1/upload', {
      method: 'POST',
      body,
      headers: {
        Cookie: cookie ?? '',
        'Content-Type': `multipart/form-data; boundary=${boundary}`,
        'Content-Length': String(body.length),
      },
    });
  }
  const form = new FormData();
  if (sessionId !== undefined) form.set('sessionId', sessionId);
  for (const [name, value] of Object.entries(extraFields)) form.set(name, value);
  for (const file of files) {
    const blob = new Blob([file.data], { type: file.mime });
    form.append(file.field ?? 'file', blob, file.name);
  }
  const response = await fetch(`${baseUrl}/agentlan/v1/upload`, {
    method: 'POST',
    headers: cookie ? { Cookie: cookie } : {},
    body: form,
  });
  const text = await response.text();
  let json = null;
  try {
    json = text.length > 0 ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  return { status: response.status, body: json, text };
}

/** Open an authenticated WebSocket and collect JSON messages. */
export async function connectWs(wsUrl, cookie) {
  const ws = new WebSocket(wsUrl, cookie ? { headers: { Cookie: cookie } } : undefined);
  const queue = [];
  const messages = [];
  const waiters = [];
  const closed = new Promise((resolve) => {
    ws.addEventListener('close', (event) => resolve({ code: event.code, reason: event.reason }), { once: true });
  });

  ws.addEventListener('message', (event) => {
    let message;
    try {
      message = JSON.parse(String(event.data));
    } catch {
      message = { type: '__unparsed__', raw: String(event.data) };
    }
    messages.push(message);
    for (let index = 0; index < waiters.length; index += 1) {
      if (waiters[index].predicate(message)) {
        const [waiter] = waiters.splice(index, 1);
        waiter.resolve(message);
        return;
      }
    }
    queue.push(message);
  });

  await new Promise((resolve, reject) => {
    const onOpen = () => {
      ws.removeEventListener('error', onError);
      resolve();
    };
    const onError = () => {
      ws.removeEventListener('open', onOpen);
      reject(new Error('WebSocket connection failed'));
    };
    ws.addEventListener('open', onOpen, { once: true });
    ws.addEventListener('error', onError, { once: true });
  });

  let idSeq = 0;
  const client = {
    ws,
    closed,
    /** Every message received so far, including ones already consumed by waitFor. */
    messages,
    waitFor(predicate = () => true, timeoutMs = 3000) {
      const existing = queue.findIndex(predicate);
      if (existing !== -1) return Promise.resolve(queue.splice(existing, 1)[0]);
      return new Promise((resolve, reject) => {
        const entry = { predicate, resolve: null };
        const timer = setTimeout(() => {
          const index = waiters.indexOf(entry);
          if (index !== -1) waiters.splice(index, 1);
          reject(new Error('Timed out waiting for a WebSocket message'));
        }, timeoutMs);
        entry.resolve = (message) => {
          clearTimeout(timer);
          resolve(message);
        };
        waiters.push(entry);
      });
    },
    pending() {
      return queue.length;
    },
    lastMessage() {
      return queue[queue.length - 1];
    },
    allMessages() {
      return [...messages];
    },
    sendRaw(text) {
      ws.send(text);
    },
    sendCommand(command, params = {}, id = `c${(idSeq += 1)}`) {
      ws.send(JSON.stringify({ type: 'command', id, command, params }));
      return client.waitFor((message) => message.id === id && (message.type === 'result' || message.type === 'error'));
    },
    async request(command, params = {}) {
      const reply = await client.sendCommand(command, params);
      if (reply.type === 'error') {
        const error = new Error(reply.message);
        error.code = reply.code;
        error.data = reply.data;
        throw error;
      }
      return reply.data;
    },
    async close() {
      if (ws.readyState === WebSocket.CLOSED) return;
      ws.close();
      await Promise.race([closed, new Promise((resolve) => setTimeout(resolve, 1000))]);
    },
  };
  return client;
}

/** Perform a raw WebSocket upgrade attempt and report the HTTP result. */
export function rawUpgrade(wsUrl, headers = {}) {
  return new Promise((resolve, reject) => {
    const request = http.request(wsUrl.replace(/^ws:/, 'http:'), {
      headers: {
        Connection: 'Upgrade',
        Upgrade: 'websocket',
        'Sec-WebSocket-Key': 'dGhlIHNhbXBsZSBub25jZQ==',
        'Sec-WebSocket-Version': '13',
        ...headers,
      },
    });
    request.on('upgrade', (response, socket) => {
      const result = { upgraded: true, status: response.statusCode };
      socket.destroy();
      resolve(result);
    });
    request.on('response', (response) => {
      let body = '';
      response.on('data', (chunk) => {
        body += chunk;
      });
      response.on('end', () => {
        let json = null;
        try {
          json = JSON.parse(body);
        } catch {
          json = null;
        }
        resolve({ upgraded: false, status: response.statusCode, body: json, text: body });
      });
    });
    request.on('error', reject);
    request.end();
  });
}
