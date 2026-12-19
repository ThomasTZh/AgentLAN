import test from 'node:test';
import assert from 'node:assert/strict';
import { chmod, mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  AuthStore,
  DEFAULT_SESSION_TTL_MS,
  RateLimiter,
  buildSessionCookie,
  clearSessionCookie,
  defaultPinPath,
  generatePin,
  isValidPin,
  loadOrCreatePin,
  parseCookies,
  sessionTokenFromCookieHeader,
  unauthorizedError,
} from '../src/index.js';

async function tempDir(t) {
  const dir = await mkdtemp(path.join(os.tmpdir(), 'agentlan-auth-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  return dir;
}

function createClock(start = 1_000_000) {
  let now = start;
  const clock = () => now;
  clock.advance = (ms) => {
    now += ms;
  };
  clock.set = (value) => {
    now = value;
  };
  return clock;
}

test('PIN format helpers', () => {
  assert.equal(isValidPin('123456'), true);
  assert.equal(isValidPin('000000'), true);
  assert.equal(isValidPin('12345'), false);
  assert.equal(isValidPin('1234567'), false);
  assert.equal(isValidPin('12345a'), false);
  assert.equal(isValidPin(123456), false);
  for (let index = 0; index < 200; index += 1) {
    const pin = generatePin();
    assert.match(pin, /^\d{6}$/);
  }
  assert.equal(defaultPinPath('dsh'), path.join(os.homedir(), '.config', 'agentlan', 'dsh', 'pin'));
  assert.equal(defaultPinPath('pi'), path.join(os.homedir(), '.config', 'agentlan', 'pi', 'pin'));
  assert.throws(() => defaultPinPath('../evil'), TypeError);
});

test('PIN files are created with mode 0600 inside a 0700 directory', async (t) => {
  const dir = await tempDir(t);
  const filePath = path.join(dir, 'host', 'pin');
  const first = await loadOrCreatePin({ filePath });
  assert.equal(first.created, true);
  assert.match(first.pin, /^\d{6}$/);
  const fileInfo = await stat(filePath);
  assert.equal(fileInfo.mode & 0o777, 0o600);
  const dirInfo = await stat(path.dirname(filePath));
  assert.equal(dirInfo.mode & 0o777, 0o700);
  assert.equal((await readFile(filePath, 'utf8')).trim(), first.pin);

  const second = await loadOrCreatePin({ filePath });
  assert.equal(second.created, false);
  assert.equal(second.pin, first.pin);

  const regenerated = await loadOrCreatePin({ filePath, regenerate: true });
  assert.equal(regenerated.created, true);
  assert.match(regenerated.pin, /^\d{6}$/);
  assert.equal((await loadOrCreatePin({ filePath })).pin, regenerated.pin);
});

test('existing loose PIN file permissions are tightened and bad files rejected', async (t) => {
  const dir = await tempDir(t);
  const filePath = path.join(dir, 'pin');
  await writeFile(filePath, '654321\n', { mode: 0o644 });
  await chmod(filePath, 0o644);
  const loaded = await loadOrCreatePin({ filePath });
  assert.equal(loaded.pin, '654321');
  assert.equal((await stat(filePath)).mode & 0o777, 0o600);

  const badPath = path.join(dir, 'bad-pin');
  await writeFile(badPath, 'not-a-pin\n');
  await assert.rejects(() => loadOrCreatePin({ filePath: badPath }), /six-digit PIN/);
});

test('AuthStore verifies PINs and locks out an IP after repeated failures', async () => {
  const clock = createClock();
  const auth = new AuthStore({ pin: '246810', now: clock });
  await auth.init();
  assert.equal(auth.getPin(), '246810');
  assert.deepEqual(auth.secrets(), ['246810']);
  assert.deepEqual(auth.verifyPin('246810', '192.168.0.9'), { ok: true });
  assert.equal(auth.verifyPin('111111', '192.168.0.9').ok, false);
  assert.equal(auth.verifyPin('111111', '192.168.0.9').remainingAttempts, 3);
  assert.equal(auth.verifyPin('111111', '192.168.0.9').remainingAttempts, 2);
  assert.equal(auth.verifyPin('111111', '192.168.0.9').remainingAttempts, 1);
  const locked = auth.verifyPin('111111', '192.168.0.9');
  assert.equal(locked.ok, false);
  assert.equal(locked.locked, true);
  assert.equal(locked.retryAfterMs, 30_000);
  // Locked even for the right PIN until the lockout expires.
  const duringLock = auth.verifyPin('246810', '192.168.0.9');
  assert.equal(duringLock.ok, false);
  assert.equal(duringLock.locked, true);
  // Another IP is unaffected.
  assert.equal(auth.verifyPin('246810', '192.168.0.10').ok, true);
  clock.advance(30_001);
  assert.equal(auth.verifyPin('246810', '192.168.0.9').ok, true);
  // Success cleared failures: a fresh failure has full remaining attempts.
  assert.equal(auth.verifyPin('000000', '192.168.0.9').remainingAttempts, 4);
  assert.throws(() => new AuthStore({ pin: '12345' }), TypeError);
});

test('AuthStore loads a PIN file and refuses use before init', async (t) => {
  const dir = await tempDir(t);
  const filePath = path.join(dir, 'pin');
  const created = await loadOrCreatePin({ filePath });
  const auth = new AuthStore({ pinFile: filePath });
  assert.throws(() => auth.getPin(), /not initialized/);
  await auth.init();
  assert.equal(auth.getPin(), created.pin);
  assert.deepEqual(auth.secrets(), [created.pin]);
  assert.equal(auth.verifyPin(created.pin).ok, true);
});

test('session tokens are opaque, verify, refresh sliding expiry and can be revoked', async () => {
  const clock = createClock();
  const auth = new AuthStore({ pin: '123456', sessionTtlMs: 10_000, now: clock });
  await auth.init();
  const session = auth.createSession({ ip: '192.168.0.5' });
  assert.ok(session.token.length >= 40);
  assert.equal(session.expiresAt, 1_010_000);
  assert.equal(auth.sessionCount(), 1);
  const verified = auth.verifyToken(session.token);
  assert.equal(verified.token, session.token);
  assert.equal(auth.verifyToken('nope'), null);
  assert.equal(auth.verifyToken(undefined), null);

  clock.advance(9_000);
  assert.ok(auth.verifyToken(session.token));
  assert.equal(auth.verifyToken(session.token).expiresAt, 1_019_000);
  clock.advance(9_500);
  // Refreshed on the previous lookup, so still valid.
  assert.ok(auth.verifyToken(session.token));
  clock.advance(10_001);
  assert.equal(auth.verifyToken(session.token), null);
  assert.equal(auth.sessionCount(), 0);

  const other = auth.createSession();
  assert.equal(auth.revokeToken(other.token), true);
  assert.equal(auth.revokeToken(other.token), false);
  const third = auth.createSession();
  auth.revokeAll();
  assert.equal(auth.verifyToken(third.token), null);
  assert.equal(DEFAULT_SESSION_TTL_MS, 30 * 24 * 60 * 60 * 1000);
});

test('cookie helpers build and parse the session cookie', () => {
  const cookie = buildSessionCookie('tok_123', { maxAgeSeconds: 60 });
  assert.equal(cookie, 'agentlan_session=tok_123; Path=/; HttpOnly; SameSite=Strict; Max-Age=60');
  const cleared = clearSessionCookie();
  assert.equal(cleared, 'agentlan_session=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0');
  assert.deepEqual(parseCookies('a=1; agentlan_session=tok_123; other="x y"'), { a: '1', agentlan_session: 'tok_123', other: 'x y' });
  assert.equal(sessionTokenFromCookieHeader('a=1; agentlan_session=tok_123'), 'tok_123');
  assert.equal(sessionTokenFromCookieHeader('a=1'), null);
  assert.equal(sessionTokenFromCookieHeader(undefined), null);
  assert.deepEqual(parseCookies(undefined), {});
  assert.equal(unauthorizedError().code, 'unauthorized');
});

test('RateLimiter enforces a sliding window per key', () => {
  const clock = createClock();
  const limiter = new RateLimiter({ limit: 3, windowMs: 1_000, now: clock });
  assert.equal(limiter.check('a').allowed, true);
  assert.equal(limiter.check('a').allowed, true);
  assert.equal(limiter.check('a').allowed, true);
  const denied = limiter.check('a');
  assert.equal(denied.allowed, false);
  assert.equal(denied.retryAfterMs, 1_000);
  assert.equal(limiter.check('b').allowed, true);
  clock.advance(600);
  assert.equal(limiter.check('a').allowed, false);
  assert.equal(limiter.check('a').retryAfterMs, 400);
  clock.advance(401);
  assert.equal(limiter.check('a').allowed, true);
  limiter.reset('a');
  assert.equal(limiter.check('a').allowed, true);
  limiter.reset();
  assert.throws(() => new RateLimiter({ limit: 0, windowMs: 1000 }), TypeError);
});
