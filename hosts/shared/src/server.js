/**
 * AgentLAN host server: HTTP endpoints, authenticated WebSocket command
 * transport, subscriptions/broadcast, uploads, rate limiting and mDNS.
 *
 * Harness adapters (hosts/dsh, hosts/pi) supply the command handlers and a few
 * optional hooks; everything on the wire is handled here.
 */

import http from 'node:http';
import os from 'node:os';
import { randomBytes } from 'node:crypto';
import { pipeline } from 'node:stream/promises';
import {
  AuthStore,
  PIN_LENGTH,
  RateLimiter,
  buildSessionCookie,
  clearSessionCookie,
  sessionTokenFromCookieHeader,
} from './auth.js';
import { contentDispositionHeader, openDownloadFile } from './download.js';
import { createLogger } from './logger.js';
import { normalizeMdnsConfig, startMdnsAdvertiser } from './mdns.js';
import { createPeerGuard, normalizeIp } from './network.js';
import {
  COMMAND_CAPABILITIES,
  COMMAND_METHODS,
  COMMAND_NAMES,
  ERROR_CODES,
  ERROR_HTTP_STATUS,
  HostError,
  PATHS,
  PROTOCOL_VERSION,
  SESSION_COOKIE,
  isPlainObject,
  normalizeCapabilities,
  notSupportedError,
  validateCommandParams,
} from './protocol.js';
import {
  createHello,
  isAlertEvent,
  normalizeAttachment,
  normalizeCatalogUpdate,
  normalizeSandboxPolicy,
  normalizeSessionSummary,
  normalizeThinkingOption,
  normalizeModelOption,
  validatePublishableEvent,
} from './models.js';
import { MultipartError, mimeKind, parseMultipart } from './upload.js';
import { acceptWebSocket, writeHttpError } from './websocket.js';

const DEFAULT_HTTP_RATE_LIMIT = Object.freeze({ limit: 300, windowMs: 60_000 });
const DEFAULT_UPLOAD_LIMITS = Object.freeze({ maxFileBytes: 25 * 1024 * 1024, maxFiles: 4 });
const DEFAULT_WS_OPTIONS = Object.freeze({
  maxMessageBytes: 1024 * 1024,
  pingIntervalMs: 30_000,
  maxPendingCommands: 64,
});
const LOGIN_BODY_LIMIT = 8 * 1024;
const HARNESS_PATTERN = /^[a-z0-9][a-z0-9-]{0,31}$/;
const COMMAND_ID_PATTERN = /^[\x21-\x7e]{1,64}$/;
/** Upper bound for an adapter catalog refresh before a hello/info uses the cached catalog. */
const CATALOG_SYNC_TIMEOUT_MS = 8000;

class BodyTooLargeError extends Error {
  constructor() {
    super('Request body is too large');
    this.name = 'BodyTooLargeError';
  }
}

function readBody(req, maxBytes) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    let done = false;
    const settle = (fn, value) => {
      if (done) return;
      done = true;
      fn(value);
    };
    req.on('data', (chunk) => {
      if (done) return;
      size += chunk.length;
      if (size > maxBytes) {
        req.pause();
        settle(reject, new BodyTooLargeError());
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => settle(resolve, Buffer.concat(chunks)));
    req.on('error', (error) => settle(reject, error));
    req.on('aborted', () => settle(reject, new Error('Request aborted')));
  });
}

function sendJson(res, status, payload, headers = {}) {
  if (res.writableEnded || res.destroyed) return;
  const body = Buffer.from(JSON.stringify(payload), 'utf8');
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Content-Length', String(body.length));
  res.setHeader('Cache-Control', 'no-store');
  for (const [name, value] of Object.entries(headers)) res.setHeader(name, value);
  res.end(body);
}

function errorResponseFields(error) {
  if (error instanceof HostError) return error.toJSON();
  return { code: 'bad-request', message: 'Internal host error.' };
}

function normalizeRateLimitOption(value, fallback) {
  if (value === false) return null;
  if (value === undefined || value === null) return { ...fallback };
  if (!isPlainObject(value)) throw new TypeError('httpRateLimit must be an object or false');
  const limit = value.limit ?? fallback.limit;
  const windowMs = value.windowMs ?? fallback.windowMs;
  if (!Number.isInteger(limit) || limit < 1) throw new TypeError('httpRateLimit.limit must be a positive integer');
  if (!Number.isInteger(windowMs) || windowMs < 1) throw new TypeError('httpRateLimit.windowMs must be a positive integer');
  return { limit, windowMs };
}

function normalizeUploadLimits(value) {
  if (value === undefined || value === null) return { ...DEFAULT_UPLOAD_LIMITS, maxRequestBytes: DEFAULT_UPLOAD_LIMITS.maxFileBytes * DEFAULT_UPLOAD_LIMITS.maxFiles + 1024 * 1024 };
  if (!isPlainObject(value)) throw new TypeError('upload options must be an object');
  const maxFileBytes = value.maxFileBytes ?? DEFAULT_UPLOAD_LIMITS.maxFileBytes;
  const maxFiles = value.maxFiles ?? DEFAULT_UPLOAD_LIMITS.maxFiles;
  if (!Number.isInteger(maxFileBytes) || maxFileBytes < 1) throw new TypeError('upload.maxFileBytes must be a positive integer');
  if (!Number.isInteger(maxFiles) || maxFiles < 1) throw new TypeError('upload.maxFiles must be a positive integer');
  const maxRequestBytes = value.maxRequestBytes ?? maxFileBytes * maxFiles + 1024 * 1024;
  if (!Number.isInteger(maxRequestBytes) || maxRequestBytes < maxFileBytes) {
    throw new TypeError('upload.maxRequestBytes must be an integer at least as large as maxFileBytes');
  }
  return { maxFileBytes, maxFiles, maxRequestBytes };
}

function normalizeWsOptions(value) {
  if (value === undefined || value === null) return { ...DEFAULT_WS_OPTIONS };
  if (!isPlainObject(value)) throw new TypeError('ws options must be an object');
  const maxMessageBytes = value.maxMessageBytes ?? DEFAULT_WS_OPTIONS.maxMessageBytes;
  const pingIntervalMs = value.pingIntervalMs ?? DEFAULT_WS_OPTIONS.pingIntervalMs;
  const maxPendingCommands = value.maxPendingCommands ?? DEFAULT_WS_OPTIONS.maxPendingCommands;
  if (!Number.isInteger(maxMessageBytes) || maxMessageBytes < 1024) throw new TypeError('ws.maxMessageBytes must be an integer of at least 1024');
  if (!Number.isInteger(pingIntervalMs) || pingIntervalMs < 0) throw new TypeError('ws.pingIntervalMs must be a non-negative integer');
  if (!Number.isInteger(maxPendingCommands) || maxPendingCommands < 1) throw new TypeError('ws.maxPendingCommands must be a positive integer');
  return { maxMessageBytes, pingIntervalMs, maxPendingCommands };
}

const RESULT_VALIDATORS = Object.freeze({
  'sessions.list': (data) => Array.isArray(data.sessions),
  'sessions.search': (data) => Array.isArray(data.results),
  'sessions.create': (data) => isPlainObject(data.session),
  'sessions.open': (data) =>
    isPlainObject(data.session) &&
    isPlainObject(data.transcript) &&
    Array.isArray(data.transcript.items) &&
    Array.isArray(data.pendingInteractions) &&
    (data.team === undefined || isPlainObject(data.team)),
  'sessions.rename': (data) => isPlainObject(data.session),
  'sessions.delete': () => true,
  'sessions.archive': (data) => isPlainObject(data.session),
  'sessions.pin': (data) => isPlainObject(data.session),
  'session.prompt': (data) =>
    typeof data.runId === 'string' &&
    typeof data.userItemId === 'string' &&
    (data.queued === undefined || typeof data.queued === 'boolean') &&
    (data.delivery === undefined || data.delivery === 'queue' || data.delivery === 'steer'),
  'session.stop': (data) => typeof data.stopped === 'boolean',
  'session.setModel': (data) => isPlainObject(data.session),
  'session.setThinking': (data) => isPlainObject(data.session),
  'session.autocomplete': (data) => typeof data.trigger === 'string' && Array.isArray(data.candidates),
  'workspace.list': (data) => Array.isArray(data.workspaces),
  'workspace.browse': (data) => typeof data.path === 'string' && Array.isArray(data.entries),
  'interactions.answer': (data) => typeof data.interactionId === 'string',
  'session.command': (data) =>
    typeof data.matched === 'boolean' &&
    (data.matched === false
      ? data.command === undefined || data.command === null
      : isPlainObject(data.command) &&
        typeof data.command.name === 'string' &&
        (data.command.kind === 'success' || data.command.kind === 'error') &&
        (data.command.text === undefined || typeof data.command.text === 'string')),
});

/** Shared AgentLAN host server. See hosts/shared/README.md for the adapter contract. */
export class HostServer {
  /**
   * @param {object} options
   * @param {string} options.harness harness identifier, e.g. "dsh" or "pi"
   * @param {string} [options.name] display name advertised over mDNS and in hello
   * @param {string} [options.version] host version string
   * @param {string} [options.host] bind address, default 0.0.0.0
   * @param {number} [options.port] TCP port, default 0 (ephemeral; hosts pass 3083 / 7691)
   * @param {string} [options.pinFile] PIN file path (created with a random PIN, mode 0600)
   * @param {string} [options.pin] fixed PIN for tests or ephemeral hosts
   * @param {object} [options.capabilities] capability flags
   * @param {object[]} [options.models] model catalog for hello
   * @param {object[]} [options.thinking] thinking level catalog for hello
   * @param {object} [options.sandbox] host SandboxPolicy for hello (only when `capabilities.sandboxPolicy` is true)
   * @param {object} options.adapter harness adapter (command handlers and optional hooks)
   * @param {object|false} [options.mdns] mDNS options, false to disable
   * @param {object} [options.logger] custom logger
   * @param {string} [options.logLevel] level for the default logger
   * @param {object|false} [options.httpRateLimit] per-IP HTTP rate limit
   * @param {object} [options.upload] upload limits
   * @param {object} [options.ws] WebSocket options
   * @param {boolean} [options.allowLoopback] accept loopback peers (default true)
   */
  constructor(options = {}) {
    if (!isPlainObject(options)) throw new TypeError('HostServer options must be an object');
    if (typeof options.harness !== 'string' || !HARNESS_PATTERN.test(options.harness)) {
      throw new TypeError('harness must be a lowercase identifier such as "dsh" or "pi"');
    }
    this.harness = options.harness;
    this.name = typeof options.name === 'string' && options.name.trim().length > 0 ? options.name.trim() : os.hostname();
    this.version = typeof options.version === 'string' && options.version.length > 0 ? options.version : '0.1.0';
    this.capabilities = normalizeCapabilities(options.capabilities);
    // The sandbox policy is sent only when the host advertises the capability.
    this.sandbox =
      this.capabilities.sandboxPolicy && options.sandbox !== undefined && options.sandbox !== null
        ? normalizeSandboxPolicy(options.sandbox)
        : undefined;
    if (!isPlainObject(options.adapter)) throw new TypeError('adapter must be an object with command handlers');
    this.adapter = options.adapter;
    if (!options.pinFile && options.pin === undefined) throw new TypeError('HostServer needs pinFile or pin');
    this.now = typeof options.now === 'function' ? options.now : Date.now;
    this.options = {
      host: options.host ?? '0.0.0.0',
      port: options.port ?? 0,
      mdns: options.mdns === false ? { enabled: false } : { enabled: true, ...(isPlainObject(options.mdns) ? options.mdns : {}) },
    };
    this.uploadOptions = normalizeUploadLimits(options.upload);
    this.wsOptions = normalizeWsOptions(options.ws);
    this.peerGuard = createPeerGuard({ allowLoopback: options.allowLoopback !== false });
    const httpLimit = normalizeRateLimitOption(options.httpRateLimit, DEFAULT_HTTP_RATE_LIMIT);
    this.httpLimiter = httpLimit ? new RateLimiter({ ...httpLimit, now: this.now }) : null;
    this.auth = new AuthStore({
      pin: options.pin,
      pinFile: options.pinFile,
      sessionTtlMs: options.sessionTtlMs,
      maxFailedAttempts: options.maxFailedAttempts,
      failureWindowMs: options.failureWindowMs,
      lockoutMs: options.lockoutMs,
      now: this.now,
    });
    this.logger = options.logger ?? createLogger({
      name: `agentlan:${this.harness}`,
      level: options.logLevel ?? 'info',
      secrets: () => this.auth.secrets(),
    });
    this.models = Array.isArray(options.models) ? options.models.map(normalizeModelOption) : [];
    this.thinking = Array.isArray(options.thinking) ? options.thinking.map(normalizeThinkingOption) : [];
    this.defaultModel = typeof options.defaultModel === 'string' && options.defaultModel.length > 0 ? options.defaultModel : undefined;
    this.defaultThinking = typeof options.defaultThinking === 'string' && options.defaultThinking.length > 0 ? options.defaultThinking : undefined;
    // Validate catalog entries early so a bad adapter fails at construction time.
    createHello({
      harness: this.harness,
      name: this.name,
      version: this.version,
      capabilities: this.capabilities,
      models: this.models,
      thinking: this.thinking,
      defaultModel: this.defaultModel,
      defaultThinking: this.defaultThinking,
      sandbox: this.sandbox,
      now: this.now(),
    });

    this.httpServer = null;
    this.mdns = null;
    this.connections = new Set();
    this.upgradedSockets = new Set();
    this.pingTimer = null;
    this.started = false;
    this.stopping = false;
    this.boundPort = null;
  }

  /** Actual bound TCP port after start(). */
  get port() {
    return this.boundPort;
  }

  /** Number of open WebSocket connections. */
  get connectionCount() {
    return this.connections.size;
  }

  /** Start listening, initialize the PIN file and start mDNS. */
  async start() {
    if (this.started) return this;
    await this.auth.init();
    const server = http.createServer((req, res) => {
      this.handleRequest(req, res).catch((error) => this.handleHttpFailure(req, res, error));
    });
    server.on('upgrade', (req, socket, head) => {
      try {
        this.handleUpgrade(req, socket, head);
      } catch (error) {
        this.logger.warn('Upgrade handling failed', { message: error?.message ?? String(error) });
        try {
          socket.destroy();
        } catch {
          // ignore
        }
      }
    });
    server.on('clientError', (_error, socket) => {
      try {
        socket.end('HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n');
      } catch {
        // ignore
      }
    });
    this.httpServer = server;
    await new Promise((resolve, reject) => {
      const onError = (error) => {
        server.removeListener('listening', onListening);
        reject(error);
      };
      const onListening = () => {
        server.removeListener('error', onError);
        resolve();
      };
      server.once('error', onError);
      server.once('listening', onListening);
      server.listen(this.options.port, this.options.host);
    });
    const address = server.address();
    this.boundPort = typeof address === 'object' && address !== null ? address.port : this.options.port;

    if (this.options.mdns.enabled) {
      const mdnsConfig = normalizeMdnsConfig({
        name: this.options.mdns.name ?? this.name,
        harness: this.harness,
        port: this.boundPort,
        version: PROTOCOL_VERSION,
        hostLabel: this.options.mdns.hostLabel,
        addresses: this.options.mdns.addresses,
      });
      try {
        this.mdns = startMdnsAdvertiser(mdnsConfig, { logger: this.logger });
      } catch (error) {
        this.logger.warn('mDNS advertiser unavailable', { message: error?.message ?? String(error) });
        this.mdns = null;
      }
    }

    if (this.wsOptions.pingIntervalMs > 0) {
      this.pingTimer = setInterval(() => this.heartbeat(), this.wsOptions.pingIntervalMs);
      this.pingTimer.unref?.();
    }
    this.started = true;
    this.logger.info('listening', {
      host: this.options.host,
      port: this.boundPort,
      harness: this.harness,
      name: this.name,
      mdns: this.mdns !== null,
    });
    return this;
  }

  /** Stop listening, close WebSocket connections and stop mDNS. */
  async stop() {
    if (!this.started && this.httpServer === null) return this;
    this.stopping = true;
    if (this.pingTimer) {
      clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
    if (this.mdns) {
      try {
        this.mdns.close();
      } catch {
        // ignore
      }
      this.mdns = null;
    }
    for (const connection of [...this.connections]) {
      try {
        connection.ws.close(1001, 'host shutting down');
      } catch {
        // ignore
      }
    }
    if (this.connections.size > 0) {
      await new Promise((resolve) => setTimeout(resolve, 100));
    }
    for (const connection of [...this.connections]) connection.ws.destroy();
    // Upgraded sockets are no longer tracked by http.Server.close() or covered
    // by closeAllConnections(). Destroy any that dropped out of `connections`
    // (for example a client that vanished without a WebSocket close frame) so
    // shutdown can never wait on a half-open socket forever.
    for (const socket of [...this.upgradedSockets]) {
      try {
        socket.destroy?.();
      } catch {
        // already destroyed
      }
    }
    this.upgradedSockets.clear();

    const server = this.httpServer;
    this.httpServer = null;
    if (server) {
      await new Promise((resolve) => {
        let settled = false;
        let timer = null;
        const finish = () => {
          if (settled) return;
          settled = true;
          if (timer) clearTimeout(timer);
          resolve();
        };
        timer = setTimeout(finish, 2000);
        timer.unref?.();
        server.close(finish);
        server.closeIdleConnections?.();
        server.closeAllConnections?.();
      });
    }
    this.boundPort = null;
    this.started = false;
    this.stopping = false;
    this.logger.info('stopped');
    return this;
  }

  // ---------------------------------------------------------------- HTTP ----

  async handleRequest(req, res) {
    const remote = normalizeIp(req.socket.remoteAddress) ?? 'unknown';
    if (!this.peerGuard(remote)) {
      sendJson(res, 403, { type: 'error', code: 'unauthorized', message: 'AgentLAN hosts accept private LAN peers only.' }, { Connection: 'close' });
      return;
    }
    if (this.httpLimiter) {
      const verdict = this.httpLimiter.check(remote);
      if (!verdict.allowed) {
        sendJson(
          res,
          429,
          { type: 'error', code: 'unauthorized', message: 'Too many requests. Try again later.', data: { retryAfterMs: verdict.retryAfterMs } },
          { 'Retry-After': String(Math.ceil(verdict.retryAfterMs / 1000)) },
        );
        return;
      }
    }
    let url;
    try {
      url = new URL(req.url ?? '/', 'http://agentlan.local');
    } catch {
      sendJson(res, 400, { type: 'error', code: 'bad-request', message: 'Invalid request URL.' });
      return;
    }
    const pathname = url.pathname;

    if (pathname === PATHS.info) {
      this.requireMethod(req, res, 'GET');
      if (req.method !== 'GET') return;
      await this.syncAdapterCatalog('info');
      sendJson(res, 200, this.buildInfo());
      return;
    }
    if (pathname === PATHS.login) {
      this.requireMethod(req, res, 'POST');
      if (req.method !== 'POST') return;
      await this.handleLogin(req, res, remote);
      return;
    }
    if (pathname === PATHS.logout) {
      this.requireMethod(req, res, 'POST');
      if (req.method !== 'POST') return;
      await this.handleLogout(req, res);
      return;
    }
    if (pathname === PATHS.upload) {
      this.requireMethod(req, res, 'POST');
      if (req.method !== 'POST') return;
      await this.handleUpload(req, res, remote);
      return;
    }
    if (pathname === PATHS.download) {
      this.requireMethod(req, res, 'GET');
      if (req.method !== 'GET') return;
      await this.handleDownload(req, res, url, remote);
      return;
    }

    if (typeof this.adapter.handleHttp === 'function') {
      const handled = await this.adapter.handleHttp(req, res, url, { remoteAddress: remote, server: this });
      if (handled === true) return;
      if (res.writableEnded) return;
    }
    sendJson(res, 404, { type: 'error', code: 'not-found', message: 'Unknown endpoint.' });
  }

  requireMethod(req, res, method) {
    if (req.method === method) return;
    sendJson(res, 405, { type: 'error', code: 'bad-request', message: `Use ${method} for this endpoint.` }, { Allow: method });
  }

  handleHttpFailure(req, res, error) {
    if (res.writableEnded) return;
    if (error instanceof BodyTooLargeError) {
      sendJson(res, 413, { type: 'error', code: 'bad-request', message: 'Request body is too large.' }, { Connection: 'close' });
      res.once('finish', () => {
        if (typeof req.socket.destroySoon === 'function') req.socket.destroySoon();
        else req.socket.destroy();
      });
      return;
    }
    if (error instanceof HostError) {
      sendJson(res, ERROR_HTTP_STATUS[error.code] ?? 400, { type: 'error', ...error.toJSON() });
      return;
    }
    this.logger.error('HTTP request failed', { message: error?.message ?? String(error) });
    sendJson(res, 500, { type: 'error', code: 'bad-request', message: 'Internal host error.' });
  }

  buildInfo() {
    return {
      protocol: PROTOCOL_VERSION,
      harness: this.harness,
      name: this.name,
      version: this.version,
      capabilities: this.capabilities,
      auth: { cookie: SESSION_COOKIE, pinLength: PIN_LENGTH },
      endpoints: {
        info: PATHS.info,
        login: PATHS.login,
        logout: PATHS.logout,
        upload: PATHS.upload,
        download: PATHS.download,
        ws: PATHS.ws,
      },
      upload: { maxFileBytes: this.uploadOptions.maxFileBytes, maxFiles: this.uploadOptions.maxFiles },
    };
  }

  buildHello() {
    return createHello({
      harness: this.harness,
      name: this.name,
      version: this.version,
      capabilities: this.capabilities,
      models: this.models,
      thinking: this.thinking,
      defaultModel: this.defaultModel,
      defaultThinking: this.defaultThinking,
      sandbox: this.sandbox,
      now: this.now(),
    });
  }

  /**
   * Ask an adapter to refresh its runtime model/thinking catalog before a
   * hello or /info response. Adapters without a `refreshCatalog` hook keep
   * their startup catalog. Failures and timeouts fall back to the cached
   * catalog so a slow provider cannot block connection setup.
   *
   * @param {string} context "hello", "info" or another caller label
   * @returns {Promise<boolean>} true when the hook completed
   */
  async syncAdapterCatalog(context = 'request') {
    if (typeof this.adapter.refreshCatalog !== 'function') return false;
    let timer;
    try {
      await Promise.race([
        Promise.resolve(this.adapter.refreshCatalog({ context })),
        new Promise((_, reject) => {
          timer = setTimeout(() => reject(new Error('catalog refresh timed out')), CATALOG_SYNC_TIMEOUT_MS);
          timer.unref?.();
        }),
      ]);
      return true;
    } catch (error) {
      this.logger.warn('adapter catalog refresh failed', { context, message: error?.message ?? String(error) });
      return false;
    } finally {
      clearTimeout(timer);
    }
  }

  /**
   * Replace the connection-wide model/thinking catalog and capabilities, and
   * broadcast the additive `catalog` event when anything changed. Adapters
   * call this through the host server they attached to (or via the
   * `refreshCatalog` hook, which the server invokes before hello and /info).
   *
   * @param {object} raw `{ models?, thinking?, defaultModel?, defaultThinking?, capabilities? }`
   * @param {{ broadcast?: boolean }} [options]
   * @returns {{ changed: boolean, payload: object | null }}
   */
  applyCatalog(raw = {}, { broadcast = true } = {}) {
    if (!isPlainObject(raw)) throw new TypeError('applyCatalog expects an object');
    const previous = {
      models: this.models,
      thinking: this.thinking,
      defaultModel: this.defaultModel,
      defaultThinking: this.defaultThinking,
      capabilities: this.capabilities,
      sandbox: this.sandbox,
    };
    const next = normalizeCatalogUpdate(raw, previous);
    const changed = JSON.stringify(previous) !== JSON.stringify(next);
    this.models = next.models;
    this.thinking = next.thinking;
    this.defaultModel = next.defaultModel;
    this.defaultThinking = next.defaultThinking;
    this.capabilities = next.capabilities;
    this.sandbox = next.sandbox;
    if (!changed || !broadcast) return { changed, payload: null };
    const payload = {
      type: 'catalog',
      models: this.models,
      thinking: this.thinking,
      ...(this.defaultModel ? { defaultModel: this.defaultModel } : {}),
      ...(this.defaultThinking ? { defaultThinking: this.defaultThinking } : {}),
      capabilities: this.capabilities,
      ...(this.sandbox ? { sandbox: this.sandbox } : {}),
    };
    for (const connection of [...this.connections]) {
      if (!connection.closed && connection.helloPending !== true) connection.ws.sendJson(payload);
    }
    this.logger.info('model catalog updated', {
      models: this.models.length,
      thinking: this.thinking.length,
    });
    return { changed, payload };
  }

  async handleLogin(req, res, remote) {
    let body;
    try {
      body = await readBody(req, LOGIN_BODY_LIMIT);
    } catch (error) {
      if (error instanceof BodyTooLargeError) {
        sendJson(res, 413, { type: 'error', code: 'bad-request', message: 'Request body is too large.' }, { Connection: 'close' });
        return;
      }
      throw error;
    }
    let parsed;
    try {
      parsed = JSON.parse(body.toString('utf8'));
    } catch {
      sendJson(res, 400, { type: 'error', code: 'bad-request', message: 'Login body must be a JSON object with a pin field.' });
      return;
    }
    if (!isPlainObject(parsed) || typeof parsed.pin !== 'string') {
      sendJson(res, 400, { type: 'error', code: 'bad-request', message: 'Login body needs a string pin field.' });
      return;
    }
    const verdict = this.auth.verifyPin(parsed.pin, remote);
    if (!verdict.ok) {
      if (verdict.locked) {
        const seconds = Math.max(1, Math.ceil((verdict.retryAfterMs ?? 0) / 1000));
        this.logger.warn('login locked', { remote });
        sendJson(
          res,
          429,
          { type: 'error', code: 'unauthorized', message: `Too many attempts. Try again in ${seconds} seconds.`, data: { retryAfterMs: verdict.retryAfterMs, remainingAttempts: 0 } },
          { 'Retry-After': String(seconds) },
        );
        return;
      }
      this.logger.warn('login failed', { remote, remainingAttempts: verdict.remainingAttempts });
      sendJson(res, 401, {
        type: 'error',
        code: 'unauthorized',
        message: 'Incorrect PIN.',
        data: { remainingAttempts: verdict.remainingAttempts },
      });
      return;
    }
    const session = this.auth.createSession({ ip: remote });
    const maxAgeSeconds = Math.floor(this.auth.sessionTtlMs / 1000);
    this.logger.info('login succeeded', { remote });
    sendJson(
      res,
      200,
      { ok: true, protocol: PROTOCOL_VERSION, harness: this.harness, name: this.name, version: this.version, expiresAt: session.expiresAt },
      { 'Set-Cookie': buildSessionCookie(session.token, { maxAgeSeconds }) },
    );
  }

  async handleLogout(req, res) {
    const token = sessionTokenFromCookieHeader(req.headers.cookie);
    const session = token ? this.auth.verifyToken(token) : null;
    if (!session) {
      sendJson(res, 401, { type: 'error', code: 'unauthorized', message: 'Sign in first.' });
      return;
    }
    this.auth.revokeToken(token);
    sendJson(res, 200, { ok: true }, { 'Set-Cookie': clearSessionCookie() });
  }

  requireSession(req, res) {
    const token = sessionTokenFromCookieHeader(req.headers.cookie);
    const session = token ? this.auth.verifyToken(token) : null;
    if (!session) {
      sendJson(res, 401, { type: 'error', code: 'unauthorized', message: 'Sign in first.' });
      return null;
    }
    return { token, session };
  }

  async handleDownload(req, res, url, remote) {
    const auth = this.requireSession(req, res);
    if (!auth) return;
    if (!this.capabilities.fileDownload) {
      const error = notSupportedError('fileDownload');
      sendJson(res, 403, { type: 'error', ...error.toJSON() });
      return;
    }
    const file = await openDownloadFile(url.searchParams.get('path'));
    res.statusCode = 200;
    res.setHeader('Content-Type', 'application/octet-stream');
    res.setHeader('Content-Length', String(file.size));
    res.setHeader('Content-Disposition', contentDispositionHeader(file.filename));
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    if (file.size === 0) {
      await file.handle.close().catch(() => {});
      res.end();
      this.logger.info('download served', { remote, bytes: 0 });
      return;
    }
    const stream = file.handle.createReadStream({ start: 0, end: file.size - 1, autoClose: true });
    try {
      await pipeline(stream, res);
      this.logger.info('download served', { remote, bytes: file.size });
    } catch (error) {
      stream.destroy();
      if (!res.destroyed) res.destroy();
      if (!['ERR_STREAM_PREMATURE_CLOSE', 'ECONNRESET', 'EPIPE'].includes(error?.code)) {
        this.logger.warn('Download stream failed', { message: error?.message ?? String(error) });
      }
    } finally {
      await file.handle.close().catch(() => {});
    }
  }

  async handleUpload(req, res, remote) {
    const auth = this.requireSession(req, res);
    if (!auth) return;
    const contentType = req.headers['content-type'] ?? '';
    if (!String(contentType).toLowerCase().startsWith('multipart/form-data')) {
      sendJson(res, 400, { type: 'error', code: 'bad-request', message: 'Uploads must use multipart/form-data.' });
      return;
    }
    const declaredLength = Number(req.headers['content-length'] ?? '0');
    if (Number.isFinite(declaredLength) && declaredLength > this.uploadOptions.maxRequestBytes) {
      sendJson(res, 413, { type: 'error', code: 'upload-failed', message: 'Upload is too large.' }, { Connection: 'close' });
      res.once('finish', () => {
        if (typeof req.socket.destroySoon === 'function') req.socket.destroySoon();
        else req.socket.destroy();
      });
      return;
    }
    let body;
    try {
      body = await readBody(req, this.uploadOptions.maxRequestBytes);
    } catch (error) {
      if (error instanceof BodyTooLargeError) {
        sendJson(res, 413, { type: 'error', code: 'upload-failed', message: 'Upload is too large.' }, { Connection: 'close' });
        res.once('finish', () => {
        if (typeof req.socket.destroySoon === 'function') req.socket.destroySoon();
        else req.socket.destroy();
      });
        return;
      }
      throw error;
    }
    let parsed;
    try {
      parsed = parseMultipart(body, String(contentType));
    } catch (error) {
      if (error instanceof MultipartError) {
        sendJson(res, 400, { type: 'error', code: 'bad-request', message: `Malformed upload: ${error.message}` });
        return;
      }
      throw error;
    }
    if (typeof this.adapter.saveUpload !== 'function') {
      const error = new HostError('not-supported', 'Not supported yet: uploads.');
      sendJson(res, 403, { type: 'error', ...error.toJSON() });
      return;
    }
    const sessionId = parsed.fields.sessionId;
    if (typeof sessionId !== 'string' || sessionId.length === 0 || sessionId.length > 512) {
      sendJson(res, 400, { type: 'error', code: 'bad-request', message: 'The sessionId form field is required.' });
      return;
    }
    if (parsed.files.length === 0) {
      sendJson(res, 400, { type: 'error', code: 'bad-request', message: 'No files were uploaded.' });
      return;
    }
    if (parsed.files.length > this.uploadOptions.maxFiles) {
      sendJson(res, 413, { type: 'error', code: 'upload-failed', message: `Too many files (maximum ${this.uploadOptions.maxFiles}).` });
      return;
    }
    for (const file of parsed.files) {
      if (file.data.length > this.uploadOptions.maxFileBytes) {
        sendJson(res, 413, { type: 'error', code: 'upload-failed', message: `File is too large (maximum ${this.uploadOptions.maxFileBytes} bytes).` });
        return;
      }
      const kind = mimeKind(file.mime);
      if (kind === 'image' && !this.capabilities.images) {
        const error = notSupportedError('images');
        sendJson(res, 403, { type: 'error', ...error.toJSON() });
        return;
      }
      if (kind === 'file' && !this.capabilities.files) {
        const error = notSupportedError('files');
        sendJson(res, 403, { type: 'error', ...error.toJSON() });
        return;
      }
    }
    const attachments = [];
    const ctx = { remoteAddress: remote, sessionId, server: this };
    try {
      for (const file of parsed.files) {
        const kind = mimeKind(file.mime);
        const saved = await this.adapter.saveUpload({
          sessionId,
          kind,
          filename: file.filename,
          mime: file.mime,
          data: file.data,
          fields: parsed.fields,
          ctx,
        });
        attachments.push(normalizeAttachment(saved));
      }
    } catch (error) {
      if (error instanceof HostError) {
        sendJson(res, ERROR_HTTP_STATUS[error.code] ?? 400, { type: 'error', ...error.toJSON() });
        return;
      }
      this.logger.error('Upload handler failed', { message: error?.message ?? String(error), code: error?.code });
      sendJson(res, 500, { type: 'error', code: 'upload-failed', message: 'Upload failed.' });
      return;
    }
    this.logger.info('upload stored', { remote, sessionId, files: attachments.length });
    sendJson(res, 200, { attachments });
  }

  // ----------------------------------------------------------- WebSocket ----

  handleUpgrade(req, socket, head) {
    socket.on('error', () => {});
    const remote = normalizeIp(req.socket.remoteAddress) ?? 'unknown';
    let url;
    try {
      url = new URL(req.url ?? '/', 'http://agentlan.local');
    } catch {
      writeHttpError(socket, 400, 'bad-request', 'Invalid request URL.');
      return;
    }
    if (url.pathname !== PATHS.ws) {
      writeHttpError(socket, 404, 'not-found', 'Unknown endpoint.');
      return;
    }
    if (!this.peerGuard(remote)) {
      writeHttpError(socket, 403, 'unauthorized', 'AgentLAN hosts accept private LAN peers only.');
      return;
    }
    if (this.httpLimiter) {
      const verdict = this.httpLimiter.check(remote);
      if (!verdict.allowed) {
        writeHttpError(socket, 429, 'unauthorized', 'Too many requests. Try again later.', {
          'Retry-After': String(Math.ceil(verdict.retryAfterMs / 1000)),
        });
        return;
      }
    }
    const token = sessionTokenFromCookieHeader(req.headers.cookie);
    const session = token ? this.auth.verifyToken(token) : null;
    if (!session) {
      writeHttpError(socket, 401, 'unauthorized', 'Sign in first.');
      return;
    }
    const connection = {
      id: `c_${randomBytes(6).toString('base64url')}`,
      ws: null,
      remoteAddress: remote,
      opened: new Set(),
      alerts: false,
      pending: 0,
      chain: Promise.resolve(),
      closed: false,
      helloPending: true,
    };
    const ws = acceptWebSocket(req, socket, null, {
      maxMessageBytes: this.wsOptions.maxMessageBytes,
      onText: (text) => this.handleSocketText(connection, text),
      onClose: () => this.removeConnection(connection),
      onError: (error) => this.logger.warn('WebSocket error', { connectionId: connection.id, message: error?.message ?? String(error) }),
    });
    if (!ws) return;
    connection.ws = ws;
    this.upgradedSockets.add(socket);
    socket.once('close', () => this.upgradedSockets.delete(socket));
    this.connections.add(connection);
    // Refresh the adapter catalog before hello so a reconnecting client sees
    // current models/thinking levels; cached state is used on failure/timeout.
    const sendHello = async () => {
      await this.syncAdapterCatalog('hello');
      if (connection.closed) return;
      connection.helloPending = false;
      ws.sendJson(this.buildHello());
      this.logger.info('WebSocket connected', { connectionId: connection.id, remote });
      if (head && head.length > 0) ws.handleData(head);
    };
    void sendHello();
  }

  removeConnection(connection) {
    if (connection.closed) return;
    connection.closed = true;
    this.connections.delete(connection);
    this.logger.info('WebSocket closed', { connectionId: connection.id, remote: connection.remoteAddress });
  }

  handleSocketText(connection, text) {
    if (connection.closed || !connection.ws?.open) return;
    // Clients wait for hello before sending commands; frames that race the
    // async catalog refresh are dropped rather than processed before hello.
    if (connection.helloPending) return;
    const lines = String(text)
      .split('\n')
      .map((line) => line.trim())
      .filter((line) => line.length > 0);
    for (const line of lines) {
      let message;
      try {
        message = JSON.parse(line);
      } catch {
        this.sendWsError(connection, { code: 'bad-request', message: 'Malformed JSON.', scope: 'connection' });
        continue;
      }
      if (!isPlainObject(message)) {
        this.sendWsError(connection, { code: 'bad-request', message: 'Messages must be JSON objects.', scope: 'connection' });
        continue;
      }
      const id = typeof message.id === 'string' && COMMAND_ID_PATTERN.test(message.id) ? message.id : null;
      if (message.type !== 'command') {
        this.sendWsError(connection, { id, code: 'bad-request', message: 'Unsupported message type.' });
        continue;
      }
      if (id === null) {
        this.sendWsError(connection, { code: 'bad-request', message: 'Commands need a string id of 1-64 printable characters.', scope: 'connection' });
        continue;
      }
      if (connection.pending >= this.wsOptions.maxPendingCommands) {
        this.sendWsError(connection, { id, code: 'busy', message: 'Too many pending commands.' });
        continue;
      }
      connection.pending += 1;
      connection.chain = connection.chain
        .then(() => this.processCommand(connection, message, id))
        .catch((error) => this.logger.error('Command processing failed', { message: error?.message ?? String(error) }))
        .finally(() => {
          connection.pending -= 1;
        });
    }
  }

  async processCommand(connection, message, id) {
    if (connection.closed || !connection.ws.open) return;
    const command = message.command;
    if (typeof command !== 'string' || !COMMAND_NAMES.includes(command)) {
      this.sendWsError(connection, { id, code: 'bad-request', message: `Unknown command: ${String(command)}` });
      return;
    }
    let params;
    try {
      params = validateCommandParams(command, message.params, this.capabilities);
    } catch (error) {
      this.sendWsError(connection, { id, ...errorResponseFields(error) });
      return;
    }
    try {
      const data = await this.executeCommand(connection, command, params);
      const validator = RESULT_VALIDATORS[command];
      if (validator && !validator(data)) {
        throw new Error(`${command} handler returned an invalid result`);
      }
      connection.ws.sendJson({ type: 'result', id, data });
    } catch (error) {
      const fields = errorResponseFields(error);
      if (error instanceof HostError) {
        this.logger.warn('command rejected', { command, code: error.code, connectionId: connection.id });
      } else {
        this.logger.error('command failed', { command, message: error?.message ?? String(error), connectionId: connection.id });
      }
      this.sendWsError(connection, { id, ...fields });
    }
  }

  async executeCommand(connection, command, params) {
    const ctx = {
      connectionId: connection.id,
      remoteAddress: connection.remoteAddress,
      server: this,
      sessionId: params.sessionId,
    };
    if (command === 'alerts.watch') {
      connection.alerts = params.enabled === true;
      let snapshot = { pending: [], activeRuns: [] };
      if (connection.alerts && typeof this.adapter.alertsSnapshot === 'function') {
        const raw = await this.adapter.alertsSnapshot(ctx);
        snapshot = {
          pending: Array.isArray(raw?.pending) ? raw.pending.filter((entry) => isPlainObject(entry) && isPlainObject(entry.interaction)) : [],
          activeRuns: Array.isArray(raw?.activeRuns) ? raw.activeRuns.filter((entry) => isPlainObject(entry) && typeof entry.runId === 'string') : [],
        };
      }
      return {
        watching: connection.alerts,
        pending: connection.alerts ? snapshot.pending : [],
        activeRuns: connection.alerts ? snapshot.activeRuns : [],
      };
    }

    const methodName = COMMAND_METHODS[command];
    const handler = this.adapter[methodName];
    if (typeof handler !== 'function') {
      const capability = COMMAND_CAPABILITIES[command];
      if (capability) throw notSupportedError(capability);
      throw new HostError('not-supported', `Not supported yet: ${command}.`);
    }
    const result = await handler.call(this.adapter, params, ctx);
    if (result === undefined || result === null) return {};
    if (!isPlainObject(result)) throw new Error(`${command} handler must return an object`);

    if (command === 'sessions.open') {
      connection.opened.add(params.sessionId);
    } else if (command === 'sessions.rename' || command === 'sessions.archive' || command === 'sessions.pin') {
      if (isPlainObject(result.session)) {
        try {
          this.broadcastSession(params.sessionId, 'updated', normalizeSessionSummary(result.session));
        } catch (error) {
          this.logger.warn('session summary normalization failed', { message: error?.message ?? String(error) });
        }
      }
    } else if (command === 'sessions.delete') {
      this.broadcastSession(params.sessionId, 'deleted');
    }
    return result;
  }

  sendWsError(connection, fields) {
    if (connection.closed || !connection.ws?.open) return;
    const payload = { type: 'error' };
    if (fields.id !== undefined && fields.id !== null) payload.id = fields.id;
    payload.code = fields.code;
    payload.message = fields.message;
    if (fields.data !== undefined) payload.data = fields.data;
    if (fields.scope !== undefined) payload.scope = fields.scope;
    if (fields.sessionId !== undefined) payload.sessionId = fields.sessionId;
    connection.ws.sendJson(payload);
  }

  heartbeat() {
    for (const connection of [...this.connections]) {
      if (!connection.ws.open) continue;
      if (connection.ws.pongOutstanding) {
        this.logger.warn('WebSocket heartbeat timeout', { connectionId: connection.id });
        connection.ws.destroy();
        continue;
      }
      connection.ws.ping();
    }
  }

  // ------------------------------------------------------------- publish ----

  broadcastSession(sessionId, action, session) {
    const payload = { type: 'session', action, sessionId };
    if (session !== undefined) payload.session = session;
    for (const connection of [...this.connections]) {
      if (!connection.opened.has(sessionId)) continue;
      connection.ws.sendJson(payload);
    }
    if (action === 'deleted') {
      for (const connection of this.connections) connection.opened.delete(sessionId);
    }
  }

  /**
   * Publish a normalized session event to subscribers.
   * Connections that opened the session receive every event; connections that
   * enabled alerts.watch receive alert-worthy events (interaction requests and
   * resolutions, finished/stopped/error runs) with a session summary attached.
   *
   * @param {string} sessionId
   * @param {object} event one of the PUBLISHABLE_EVENT_TYPES
   */
  publish(sessionId, event) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) throw new TypeError('publish needs a sessionId');
    validatePublishableEvent(event);
    const payload = { ...event, sessionId };
    let alertPayload = null;
    for (const connection of [...this.connections]) {
      if (connection.closed) continue;
      if (connection.opened.has(sessionId)) {
        connection.ws.sendJson(payload);
      } else if (connection.alerts && isAlertEvent(payload)) {
        if (alertPayload === null) alertPayload = this.enrichAlertPayload(payload, sessionId);
        connection.ws.sendJson(alertPayload);
      }
    }
  }

  /**
   * Publish an unsolicited error event. Connections watching the session (when
   * sessionId is given) and alert subscribers receive it.
   *
   * @param {{ code: string, message: string, sessionId?: string, scope?: string, data?: unknown }} error
   */
  publishError(error) {
    if (!isPlainObject(error)) throw new TypeError('publishError expects an object');
    if (!ERROR_CODES.includes(error.code)) throw new TypeError(`Unknown AgentLAN error code: ${error.code}`);
    if (typeof error.message !== 'string') throw new TypeError('publishError needs a message string');
    const payload = { type: 'error', code: error.code, message: error.message };
    if (error.data !== undefined) payload.data = error.data;
    const sessionId = typeof error.sessionId === 'string' && error.sessionId.length > 0 ? error.sessionId : null;
    if (sessionId !== null) payload.sessionId = sessionId;
    payload.scope = error.scope ?? (sessionId !== null ? 'session' : 'alerts');
    const enriched = sessionId !== null ? this.enrichAlertPayload(payload, sessionId) : payload;
    for (const connection of [...this.connections]) {
      if (connection.closed) continue;
      const watchingSession = sessionId !== null && connection.opened.has(sessionId);
      if (watchingSession || connection.alerts) connection.ws.sendJson(enriched);
    }
  }

  enrichAlertPayload(payload, sessionId) {
    if (isPlainObject(payload.session)) return payload;
    const summary = this.lookupSessionSummary(sessionId);
    return summary === null ? payload : { ...payload, session: summary };
  }

  lookupSessionSummary(sessionId) {
    if (typeof this.adapter.getSessionSummary !== 'function') return null;
    try {
      const raw = this.adapter.getSessionSummary(sessionId);
      if (raw === null || raw === undefined) return null;
      return normalizeSessionSummary(raw);
    } catch (error) {
      this.logger.warn('getSessionSummary failed', { message: error?.message ?? String(error) });
      return null;
    }
  }
}

/** Factory alias for HostServer. */
export function createHostServer(options) {
  return new HostServer(options);
}
