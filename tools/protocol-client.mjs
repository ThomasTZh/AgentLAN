/**
 * Small AgentLAN Host Protocol v1 client used by the cross-host conformance
 * suite in tests/ and by manual protocol checks.
 *
 * It is deliberately independent of hosts/shared/test-support: the conformance
 * suite talks to real host processes over HTTP and WebSocket exactly like the
 * Android app does. Zero dependencies; Node 22 (fetch, FormData, WebSocket).
 */

import http from 'node:http';

export const INFO_PATH = '/agentlan/v1/info';
export const LOGIN_PATH = '/agentlan/v1/login';
export const LOGOUT_PATH = '/agentlan/v1/logout';
export const UPLOAD_PATH = '/agentlan/v1/upload';
export const WS_PATH = '/agentlan/v1/ws';

function parseCookies(response) {
  const headerValues = typeof response.headers.getSetCookie === 'function' ? response.headers.getSetCookie() : [];
  const cookies = [];
  for (const header of headerValues) {
    const [pair] = String(header).split(';');
    const index = pair.indexOf('=');
    if (index > 0) cookies.push({ name: pair.slice(0, index), value: pair.slice(index + 1), header });
  }
  return cookies;
}

/**
 * HTTP request helper. `body` may be a string, Buffer, or plain object (JSON).
 * Returns status, headers, parsed JSON body, raw text and Set-Cookie pairs.
 */
export async function httpRequest(baseUrl, path, { method = 'GET', body, headers = {}, cookie } = {}) {
  const init = { method, headers: { ...headers } };
  if (cookie) init.headers.Cookie = cookie;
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
  return {
    status: response.status,
    headers: response.headers,
    body: json,
    text,
    cookies: parseCookies(response),
  };
}

/** GET /agentlan/v1/info. */
export function getInfo(baseUrl) {
  return httpRequest(baseUrl, INFO_PATH);
}

/**
 * Login with a PIN. Returns `{ cookie, body, status, ... }` where `cookie` is
 * the `agentlan_session=<token>` pair, or null on failure.
 */
export async function login(baseUrl, pin) {
  const response = await httpRequest(baseUrl, LOGIN_PATH, { method: 'POST', body: { pin } });
  const session = response.cookies.find((entry) => entry.name === 'agentlan_session');
  return { ...response, cookie: session ? `agentlan_session=${session.value}` : null };
}

/** POST /agentlan/v1/logout. */
export function logout(baseUrl, cookie) {
  return httpRequest(baseUrl, LOGOUT_PATH, { method: 'POST', cookie });
}

/**
 * Multipart upload. Builds the body manually so tests can also send malformed
 * bodies, override fields and set exact sizes. `files` entries:
 * `{ field?, name, mime, data }` where data is Buffer/string/Uint8Array.
 */
export function uploadFiles(baseUrl, cookie, { sessionId, files = [], fields = {}, boundary } = {}) {
  const marker = boundary ?? `agentlan-conformance-${Math.random().toString(16).slice(2)}`;
  const parts = [];
  if (sessionId !== undefined) {
    parts.push(`--${marker}\r\nContent-Disposition: form-data; name="sessionId"\r\n\r\n${sessionId}\r\n`);
  }
  for (const [name, value] of Object.entries(fields)) {
    parts.push(`--${marker}\r\nContent-Disposition: form-data; name="${name}"\r\n\r\n${value}\r\n`);
  }
  for (const file of files) {
    parts.push(
      `--${marker}\r\nContent-Disposition: form-data; name="${file.field ?? 'file'}"; filename="${file.name}"\r\nContent-Type: ${file.mime ?? 'application/octet-stream'}\r\n\r\n`,
    );
    parts.push(Buffer.isBuffer(file.data) ? file.data : Buffer.from(file.data ?? ''));
    parts.push('\r\n');
  }
  parts.push(`--${marker}--\r\n`);
  const body = Buffer.concat(parts.map((part) => (Buffer.isBuffer(part) ? part : Buffer.from(part, 'utf8'))));
  return httpRequest(baseUrl, UPLOAD_PATH, {
    method: 'POST',
    body,
    headers: {
      ...(cookie ? { Cookie: cookie } : {}),
      'Content-Type': `multipart/form-data; boundary=${marker}`,
      'Content-Length': String(body.length),
    },
  });
}

/**
 * Perform a raw WebSocket upgrade attempt and report the HTTP result without
 * completing a session. Used to check upgrade rejection before the handshake.
 */
export function rawUpgrade(wsUrl, headers = {}) {
  const target = new URL(wsUrl);
  return new Promise((resolve, reject) => {
    const request = http.request({
      host: target.hostname,
      port: target.port,
      path: `${target.pathname}${target.search}`,
      headers: {
        Connection: 'Upgrade',
        Upgrade: 'websocket',
        'Sec-WebSocket-Key': 'dGhlIHNhbXBsZSBub25jZQ==',
        'Sec-WebSocket-Version': '13',
        ...headers,
      },
    });
    request.on('upgrade', (response, socket) => {
      socket.destroy();
      resolve({ upgraded: true, status: response.statusCode });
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
        resolve({ upgraded: false, status: response.statusCode, body: json, text: body, headers: response.headers });
      });
    });
    request.on('error', reject);
    request.end();
  });
}

/** Let the host close idle connections, then settle waits that are still pending. */
const CLOSE_WAIT_MS = 800;

/**
 * Open an authenticated WebSocket and wrap JSONL command envelopes.
 *
 * `client.hello` is the first message the host sends. `client.messages` keeps
 * every received message in arrival order for ordering assertions. `waitFor`
 * removes one matching message from the queue; `peekFor` checks the queue
 * without consuming.
 */
export async function connectWs(wsUrl, cookie) {
  const ws = new WebSocket(wsUrl, cookie ? { headers: { Cookie: cookie } } : undefined);
  const queue = [];
  const waiters = [];
  const messages = [];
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
    messages,
    hello: null,
    /** Wait for (and consume) the first message matching predicate. */
    waitFor(predicate = () => true, timeoutMs = 3000) {
      const index = queue.findIndex(predicate);
      if (index !== -1) return Promise.resolve(queue.splice(index, 1)[0]);
      return new Promise((resolve, reject) => {
        const entry = { predicate, resolve: null };
        const timer = setTimeout(() => {
          const position = waiters.indexOf(entry);
          if (position !== -1) waiters.splice(position, 1);
          reject(new Error('Timed out waiting for a WebSocket message'));
        }, timeoutMs);
        timer.unref?.();
        entry.resolve = (message) => {
          clearTimeout(timer);
          resolve(message);
        };
        waiters.push(entry);
      });
    },
    /** Check whether a matching message is queued without consuming it. */
    peekFor(predicate) {
      return queue.find(predicate);
    },
    /** Every message received so far (includes consumed ones). */
    allMessages() {
      return [...messages];
    },
    pending() {
      return queue.length;
    },
    sendRaw(text) {
      ws.send(text);
    },
    /** Send one command and resolve with the raw result/error envelope. */
    sendCommand(command, params = {}, id = `c${(idSeq += 1)}`) {
      ws.send(JSON.stringify({ type: 'command', id, command, params }));
      return client.waitFor((message) => message.id === id && (message.type === 'result' || message.type === 'error'));
    },
    /** Send one command and return `data`, throwing on an error envelope. */
    async request(command, params = {}) {
      const reply = await client.sendCommand(command, params);
      if (reply.type === 'error') {
        const error = new Error(reply.message);
        error.code = reply.code;
        error.data = reply.data;
        error.reply = reply;
        throw error;
      }
      return reply.data;
    },
    async close() {
      if (ws.readyState === WebSocket.CLOSED) return;
      ws.close();
      await Promise.race([closed, new Promise((resolve) => setTimeout(resolve, CLOSE_WAIT_MS))]);
    },
  };
  return client;
}

/**
 * Connect, wait for the hello and return a client ready for commands.
 * Verifies the hello is the very first message and exposes it on `hello`.
 */
export async function connectHello(wsUrl, cookie, { timeoutMs = 3000 } = {}) {
  const client = await connectWs(wsUrl, cookie);
  const first = await client.waitFor(() => true, timeoutMs);
  if (first?.type !== 'hello') {
    throw new Error(`Expected hello as the first WebSocket message, got ${first?.type ?? 'nothing'}`);
  }
  client.hello = first;
  return client;
}

/** Race a message queue and return immediately when predicate matches. */
export async function waitForEvent(client, predicate, timeoutMs = 3000) {
  return client.waitFor(predicate, timeoutMs);
}

/** Small sleep helper for negative assertions (nothing should arrive). */
export function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}
