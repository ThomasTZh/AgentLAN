/**
 * DSH helper unload/reload regression tests.
 *
 * DSH's HMR awaits plugin disposal while replacing changed helper modules. A
 * WebSocket client that vanished without a close frame used to leave a
 * half-open upgraded socket; the shared host server then waited forever in
 * http.Server.close(), the plugin fiber stayed "unloading", and the whole HMR
 * reload queue wedged. These tests exercise the real activation -> disposal ->
 * restart path through the plugin and over the real HTTP/WebSocket host.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import net from 'node:net';
import { connectWs, login } from '../../shared/test-support/harness.js';
import { startDshPlugin } from '../src/plugin.js';
import { createFakeDshCordis } from '../test-support/cordis-fixture.js';
import { startDshTestHost } from '../test-support/fixtures.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function pluginConfig(fixture, overrides = {}) {
  return {
    port: 0,
    bind: '127.0.0.1',
    home: fixture.home,
    roots: [fixture.home],
    pinFile: fixture.home + '/.config/agentlan/dsh/pin',
    dataDir: fixture.home + '/.config/agentlan/dsh',
    printPairing: false,
    mdns: false,
    logLevel: 'info',
    ...overrides,
  };
}

async function waitFor(predicate, timeoutMs = 1500) {
  const deadline = Date.now() + timeoutMs;
  while (!predicate() && Date.now() < deadline) await sleep(10);
  return predicate();
}

/** Open a raw WebSocket upgrade, then end the TCP side without a close frame. */
async function abandonWebSocket(port, cookie) {
  const socket = net.connect(port, '127.0.0.1');
  await new Promise((resolve, reject) => {
    socket.once('connect', resolve);
    socket.once('error', reject);
  });
  socket.write(
    [
      'GET /agentlan/v1/ws HTTP/1.1',
      `Host: 127.0.0.1:${port}`,
      'Upgrade: websocket',
      'Connection: Upgrade',
      `Sec-WebSocket-Key: ${randomBytes(16).toString('base64')}`,
      'Sec-WebSocket-Version: 13',
      `Cookie: ${cookie}`,
      '',
      '',
    ].join('\r\n'),
  );
  const handshake = await new Promise((resolve, reject) => {
    let buffer = '';
    const onData = (chunk) => {
      buffer += chunk.toString('utf8');
      if (buffer.includes('\r\n\r\n')) {
        socket.off('data', onData);
        resolve(buffer);
      }
    };
    socket.on('data', onData);
    socket.once('error', reject);
  });
  assert.match(handshake, /^HTTP\/1\.1 101 /);
  // Abrupt peer death: FIN without the WebSocket close frame.
  socket.end();
  return socket;
}

test('plugin disposal completes after an abandoned WebSocket and the helper restarts on the same port', async () => {
  const fixture = await createFakeDshCordis();
  try {
    const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
    const port = state.host.port;
    const baseUrl = `http://127.0.0.1:${port}`;
    const auth = await login(baseUrl, state.host.auth.getPin());
    assert.equal(auth.status, 200);

    const client = await connectWs(`ws://127.0.0.1:${port}/agentlan/v1/ws`, auth.cookie);
    await client.waitFor((message) => message.type === 'hello');
    const abandoned = await abandonWebSocket(port, auth.cookie);
    assert.equal(
      await waitFor(() => state.host.connectionCount === 1 && (state.host.upgradedSockets?.size ?? 0) === 1),
      true,
      'the server must drop and destroy the socket of the client that vanished',
    );
    await client.close();
    assert.equal(
      await waitFor(() => state.host.connectionCount === 0 && (state.host.upgradedSockets?.size ?? 0) === 0),
      true,
    );

    // HMR's plugin disposal must settle promptly; a hang here wedges the whole reload queue.
    const outcome = await Promise.race([
      fixture.ctx.dispose().then(() => 'stopped'),
      sleep(1500).then(() => 'timeout'),
    ]);
    assert.equal(outcome, 'stopped', 'plugin disposal must not hang on an abandoned WebSocket');

    // A reload replaces the plugin entry in the same process on the same port.
    const restarted = await startDshPlugin(fixture.ctx, pluginConfig(fixture, { port }));
    const info = await fetch(`${baseUrl}/agentlan/v1/info`);
    assert.equal(info.status, 200);
    const hello = await info.json();
    assert.equal(hello.harness, 'dsh');
    await restarted.stop();
    await state.stop();
    abandoned.destroy();
  } finally {
    await fixture.cleanup();
  }
});

test('DSH host stop is bounded and logged when the shared server stop never settles', async (t) => {
  const server = await startDshTestHost({ stopTimeoutMs: 120 });
  t.after(() => server.close());
  const port = server.host.port;
  const originalStop = server.host.stop.bind(server.host);
  try {
    server.host.stop = () => new Promise(() => {});
    const started = Date.now();
    const outcome = await Promise.race([
      server.stop().then(() => 'stopped'),
      sleep(1500).then(() => 'timeout'),
    ]);
    assert.equal(outcome, 'stopped', 'the DSH helper stop must be bounded');
    assert.ok(Date.now() - started < 1000);
    assert.ok(
      server.logs.some((line) => line.includes('host stop timed out')),
      'a bounded stop is logged',
    );
  } finally {
    server.host.stop = originalStop;
  }
  await originalStop();

  // The port is usable again after a bounded stop, as an HMR replacement needs.
  const restarted = await startDshTestHost({ fixture: server.fixture, config: { port }, stopTimeoutMs: 120 });
  const info = await fetch(`http://127.0.0.1:${port}/agentlan/v1/info`);
  assert.equal(info.status, 200);
  await restarted.stop();
});
