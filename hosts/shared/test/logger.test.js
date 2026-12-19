import test from 'node:test';
import assert from 'node:assert/strict';
import { createLogger, redactSecrets } from '../src/index.js';

test('redactSecrets hides cookie, PIN patterns and known secrets', () => {
  const pin = '482913';
  const text = `login pin=${pin} cookie agentlan_session=abcdef123456 {"pin":"482913"} Set-Cookie: agentlan_session=secret; Path=/`;
  const redacted = redactSecrets(text, [pin]);
  assert.ok(!redacted.includes(pin), redacted);
  assert.ok(!redacted.includes('abcdef123456'), redacted);
  assert.ok(!redacted.includes('agentlan_session=secret'), redacted);
  assert.match(redacted, /agentlan_session=\[redacted\]/);
  assert.match(redacted, /pin=\[redacted\]/);
  assert.equal(redactSecrets('plain text', []), 'plain text');
});

test('createLogger filters levels, formats metadata and redacts secrets', () => {
  const lines = [];
  const logger = createLogger({
    name: 'test-host',
    level: 'info',
    sink: (line) => lines.push(line),
    secrets: () => ['135790'],
  });
  logger.debug('hidden debug');
  logger.info('started', { port: 3083 });
  logger.warn('login failed', { pin: '135790', cookie: 'agentlan_session=topsecret' });
  logger.error('failure', { message: 'PIN was 135790' });
  assert.equal(lines.length, 3);
  assert.match(lines[0], /INFO test-host started \{"port":3083\}$/);
  assert.match(lines[1], /WARN test-host login failed/);
  assert.ok(!lines[1].includes('135790'));
  assert.ok(!lines[1].includes('topsecret'));
  assert.ok(!lines[2].includes('135790'));
  assert.equal(createLogger({ level: 'silent', sink: () => { throw new Error('must not be called'); } }).error('x'), undefined);
  assert.throws(() => createLogger({ level: 'loud' }), TypeError);

  const lenient = [];
  const safe = createLogger({ level: 'info', sink: (line) => lenient.push(line), secrets: ['777777'] });
  safe.info('pin 777777', { nested: { pin: '777777' } });
  assert.ok(!lenient[0].includes('777777'));
  const brokenSink = createLogger({ level: 'info', sink: () => { throw new Error('sink down'); } });
  assert.doesNotThrow(() => brokenSink.info('still alive'));
});
