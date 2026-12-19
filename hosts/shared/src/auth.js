/**
 * PIN files, login rate limiting, session cookies and HTTP rate limiting.
 *
 * Security model for v1:
 * - The host owns a six-digit PIN stored in a mode-0600 file inside a
 *   host-owned directory. The PIN is compared in constant time.
 * - POST /agentlan/v1/login exchanges the PIN for an opaque random session
 *   token delivered as an HttpOnly, SameSite=Strict cookie.
 * - Failed logins are rate limited per peer IP; a successful login unlocks.
 * - Sessions live in host memory, expire after the session TTL and are lost
 *   when the host restarts (clients re-login with their stored PIN).
 */

import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import { chmod, mkdir, readFile, rename, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { HostError, SESSION_COOKIE } from './protocol.js';

export const PIN_LENGTH = 6;
const PIN_PATTERN = /^\d{6}$/;
export const DEFAULT_SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000;
export const DEFAULT_MAX_FAILED_ATTEMPTS = 5;
export const DEFAULT_FAILURE_WINDOW_MS = 60 * 1000;
export const DEFAULT_LOCKOUT_MS = 30 * 1000;

/** True for a six-digit PIN string (leading zeros are significant). */
export function isValidPin(value) {
  return typeof value === 'string' && PIN_PATTERN.test(value);
}

/** Generate a random six-digit PIN string. */
export function generatePin() {
  return String(randomInt(0, 1_000_000)).padStart(PIN_LENGTH, '0');
}

/**
 * Default PIN file location: ~/.config/agentlan/<harness>/pin (mode 0600).
 *
 * @param {string} harness e.g. "dsh" or "pi"
 */
export function defaultPinPath(harness) {
  if (typeof harness !== 'string' || !/^[a-z0-9][a-z0-9-]*$/.test(harness)) {
    throw new TypeError('harness must be a lowercase identifier');
  }
  return path.join(os.homedir(), '.config', 'agentlan', harness, 'pin');
}

function sha256(value) {
  return createHash('sha256').update(String(value), 'utf8').digest();
}

function safeEqualText(a, b) {
  return timingSafeEqual(sha256(a), sha256(b));
}

/** Read and validate an existing PIN file. */
export async function readPinFile(filePath, { mode = 0o600 } = {}) {
  const raw = await readFile(filePath, 'utf8');
  const pin = raw.trim();
  if (!isValidPin(pin)) throw new Error(`PIN file ${filePath} does not contain a six-digit PIN`);
  const info = await stat(filePath);
  if ((info.mode & 0o777) !== mode) await chmod(filePath, mode);
  return pin;
}

/** Atomically write a PIN file with restrictive permissions. */
export async function writePinFile(filePath, pin, { mode = 0o600 } = {}) {
  if (!isValidPin(pin)) throw new TypeError('PIN must be a six-digit string');
  const directory = path.dirname(filePath);
  await mkdir(directory, { recursive: true, mode: 0o700 });
  await chmod(directory, 0o700).catch(() => {});
  const tempPath = `${filePath}.tmp-${process.pid}-${randomBytes(6).toString('hex')}`;
  await writeFile(tempPath, `${pin}\n`, { mode, flag: 'wx' });
  await chmod(tempPath, mode);
  await rename(tempPath, filePath);
  await chmod(filePath, mode);
  return pin;
}

/**
 * Load the PIN file or create it with a fresh six-digit PIN.
 *
 * @param {{ filePath: string, regenerate?: boolean, mode?: number }} options
 * @returns {Promise<{ pin: string, filePath: string, created: boolean }>}
 */
export async function loadOrCreatePin({ filePath, regenerate = false, mode = 0o600 } = {}) {
  if (typeof filePath !== 'string' || filePath.length === 0) throw new TypeError('filePath is required');
  if (!regenerate) {
    try {
      const pin = await readPinFile(filePath, { mode });
      return { pin, filePath, created: false };
    } catch (error) {
      if (error?.code !== 'ENOENT') {
        if (error instanceof Error && error.message.includes('six-digit PIN')) throw error;
        throw error;
      }
    }
  }
  const pin = generatePin();
  await writePinFile(filePath, pin, { mode });
  return { pin, filePath, created: true };
}

/** Parse a Cookie request header into a plain object (last value wins). */
export function parseCookies(header) {
  const cookies = {};
  if (typeof header !== 'string' || header.length === 0) return cookies;
  for (const part of header.split(';')) {
    const index = part.indexOf('=');
    if (index === -1) continue;
    const name = part.slice(0, index).trim();
    if (name.length === 0) continue;
    let value = part.slice(index + 1).trim();
    if (value.startsWith('"') && value.endsWith('"') && value.length >= 2) value = value.slice(1, -1);
    try {
      cookies[name] = decodeURIComponent(value);
    } catch {
      cookies[name] = value;
    }
  }
  return cookies;
}

/** Extract the AgentLAN session token from a Cookie header, or null. */
export function sessionTokenFromCookieHeader(header, name = SESSION_COOKIE) {
  const token = parseCookies(header)[name];
  return typeof token === 'string' && token.length > 0 ? token : null;
}

/** Build the Set-Cookie value for a successful login. */
export function buildSessionCookie(token, { maxAgeSeconds = Math.floor(DEFAULT_SESSION_TTL_MS / 1000), name = SESSION_COOKIE } = {}) {
  return `${name}=${token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=${Math.max(0, Math.floor(maxAgeSeconds))}`;
}

/** Build the Set-Cookie value that clears the session cookie. */
export function clearSessionCookie({ name = SESSION_COOKIE } = {}) {
  return `${name}=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0`;
}

/** Sliding-window rate limiter keyed by an arbitrary string (usually a peer IP). */
export class RateLimiter {
  /**
   * @param {{ limit: number, windowMs: number, now?: () => number }} options
   */
  constructor({ limit, windowMs, now = Date.now }) {
    if (!Number.isInteger(limit) || limit < 1) throw new TypeError('limit must be a positive integer');
    if (!Number.isInteger(windowMs) || windowMs < 1) throw new TypeError('windowMs must be a positive integer');
    this.limit = limit;
    this.windowMs = windowMs;
    this.now = now;
    this.hits = new Map();
  }

  prune(now) {
    if (this.hits.size < 512) return;
    for (const [key, timestamps] of this.hits) {
      const newest = timestamps.length > 0 ? timestamps[timestamps.length - 1] : 0;
      if (now - newest > this.windowMs * 2) this.hits.delete(key);
    }
  }

  /**
   * Record one request for `key`.
   * @returns {{ allowed: true, remaining: number } | { allowed: false, retryAfterMs: number }}
   */
  check(key = 'global') {
    const now = this.now();
    this.prune(now);
    let timestamps = this.hits.get(key);
    if (!timestamps) {
      timestamps = [];
      this.hits.set(key, timestamps);
    }
    while (timestamps.length > 0 && now - timestamps[0] >= this.windowMs) timestamps.shift();
    if (timestamps.length >= this.limit) {
      const retryAfterMs = Math.max(1, timestamps[0] + this.windowMs - now);
      return { allowed: false, retryAfterMs };
    }
    timestamps.push(now);
    return { allowed: true, remaining: this.limit - timestamps.length };
  }

  reset(key) {
    if (key === undefined) this.hits.clear();
    else this.hits.delete(key);
  }
}

/**
 * Host authentication state: PIN verification, per-IP login throttling and
 * in-memory session tokens.
 */
export class AuthStore {
  /**
   * @param {{
   *   pin?: string,
   *   pinFile?: string,
   *   sessionTtlMs?: number,
   *   maxFailedAttempts?: number,
   *   failureWindowMs?: number,
   *   lockoutMs?: number,
   *   now?: () => number,
   * }} [options]
   */
  constructor({
    pin,
    pinFile,
    sessionTtlMs = DEFAULT_SESSION_TTL_MS,
    maxFailedAttempts = DEFAULT_MAX_FAILED_ATTEMPTS,
    failureWindowMs = DEFAULT_FAILURE_WINDOW_MS,
    lockoutMs = DEFAULT_LOCKOUT_MS,
    now = Date.now,
  } = {}) {
    if (!Number.isFinite(sessionTtlMs) || sessionTtlMs <= 0) throw new TypeError('sessionTtlMs must be positive');
    if (!Number.isInteger(maxFailedAttempts) || maxFailedAttempts < 1) throw new TypeError('maxFailedAttempts must be a positive integer');
    if (!Number.isFinite(failureWindowMs) || failureWindowMs <= 0) throw new TypeError('failureWindowMs must be positive');
    if (!Number.isFinite(lockoutMs) || lockoutMs <= 0) throw new TypeError('lockoutMs must be positive');
    if (pin !== undefined && !isValidPin(pin)) throw new TypeError('pin must be a six-digit string');
    this.pin = pin;
    this.pinFile = pinFile;
    this.sessionTtlMs = sessionTtlMs;
    this.maxFailedAttempts = maxFailedAttempts;
    this.failureWindowMs = failureWindowMs;
    this.lockoutMs = lockoutMs;
    this.now = now;
    this.sessions = new Map();
    this.failures = new Map();
    this.initialized = false;
  }

  /** Load or create the PIN file when configured. Must be called before use. */
  async init({ regenerate = false } = {}) {
    if (this.initialized) return this;
    if (this.pinFile) {
      const { pin } = await loadOrCreatePin({ filePath: this.pinFile, regenerate });
      this.pin = pin;
    }
    if (!isValidPin(this.pin)) throw new TypeError('AuthStore needs a pin or pinFile');
    this.initialized = true;
    return this;
  }

  getPin() {
    if (!isValidPin(this.pin)) throw new Error('AuthStore is not initialized');
    return this.pin;
  }

  /** Secret values that must never reach logs. */
  secrets() {
    return isValidPin(this.pin) ? [this.pin] : [];
  }

  pruneFailures(now) {
    if (this.failures.size < 512) return;
    for (const [ip, entry] of this.failures) {
      const last = entry.failures.length > 0 ? entry.failures[entry.failures.length - 1] : 0;
      if (now - last > this.failureWindowMs + this.lockoutMs) this.failures.delete(ip);
    }
  }

  /**
   * Check a PIN attempt for a peer IP, applying failure rate limiting.
   *
   * @param {string} candidate
   * @param {string} [ip]
   * @returns {{ ok: true } | { ok: false, locked?: boolean, retryAfterMs?: number, remainingAttempts: number }}
   */
  verifyPin(candidate, ip = 'unknown') {
    if (!isValidPin(this.pin)) throw new Error('AuthStore is not initialized');
    const now = this.now();
    this.pruneFailures(now);
    let entry = this.failures.get(ip);
    if (entry && entry.lockedUntil > now) {
      return { ok: false, locked: true, retryAfterMs: entry.lockedUntil - now, remainingAttempts: 0 };
    }
    if (entry) entry.failures = entry.failures.filter((at) => now - at < this.failureWindowMs);

    if (typeof candidate === 'string' && safeEqualText(candidate, this.pin)) {
      this.failures.delete(ip);
      return { ok: true };
    }

    if (!entry) {
      entry = { failures: [], lockedUntil: 0 };
      this.failures.set(ip, entry);
    }
    entry.failures.push(now);
    if (entry.failures.length >= this.maxFailedAttempts) {
      entry.lockedUntil = now + this.lockoutMs;
      return { ok: false, locked: true, retryAfterMs: this.lockoutMs, remainingAttempts: 0 };
    }
    return { ok: false, remainingAttempts: this.maxFailedAttempts - entry.failures.length };
  }

  pruneSessions(now) {
    for (const [token, session] of this.sessions) {
      if (session.expiresAt <= now) this.sessions.delete(token);
    }
  }

  /** Create a session token after a successful login. */
  createSession({ ip = null } = {}) {
    const now = this.now();
    this.pruneSessions(now);
    const token = randomBytes(32).toString('base64url');
    const session = {
      token,
      createdAt: now,
      lastSeenAt: now,
      expiresAt: now + this.sessionTtlMs,
      ip,
    };
    this.sessions.set(token, session);
    return session;
  }

  /** Look up a session token, refreshing its sliding expiry. Returns null when unknown or expired. */
  verifyToken(token) {
    if (typeof token !== 'string' || token.length === 0) return null;
    const session = this.sessions.get(token);
    if (!session) return null;
    const now = this.now();
    if (session.expiresAt <= now) {
      this.sessions.delete(token);
      return null;
    }
    session.lastSeenAt = now;
    session.expiresAt = now + this.sessionTtlMs;
    return session;
  }

  revokeToken(token) {
    if (typeof token !== 'string') return false;
    return this.sessions.delete(token);
  }

  revokeAll() {
    this.sessions.clear();
  }

  sessionCount() {
    this.pruneSessions(this.now());
    return this.sessions.size;
  }
}

/** Build the JSON error thrown for authentication failures that must stay generic. */
export function unauthorizedError(message = 'Incorrect PIN.') {
  return new HostError('unauthorized', message);
}
