import test from 'node:test';
import assert from 'node:assert/strict';
import { stat } from 'node:fs/promises';
import { apply, inject, name, PAIRING_BANNER_PRINTED, startDshPlugin } from '../src/plugin.js';
import { createFakeDshCordis } from '../test-support/cordis-fixture.js';
import { connectWs, httpRequest, login, uploadFiles } from '../../shared/test-support/harness.js';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function pluginConfig(fixture) {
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
  };
}

test('plugin entry starts the host over DSH Cordis services and disposes cleanly', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  assert.equal(name, 'agentlan-dsh-host');
  assert.deepEqual(inject, ['sessionController', 'workspaceRegistry', 'agents']);
  // apply() is the Cordis entrypoint and must not return the host-state promise.
  assert.equal(typeof apply, 'function');

  const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
  t.after(() => state.stop());
  assert.equal(state.host.port > 0, true);
  assert.equal(state.host.name, (await import('node:os')).hostname());
  assert.equal(state.adapter.capabilities.rename, true);
  assert.equal(state.adapter.capabilities.pin, true);
  assert.equal(state.adapter.capabilities.archive, true);
  assert.equal(state.adapter.capabilities.browse, true);
  assert.equal(state.adapter.capabilities.files, true);
  assert.equal(state.adapter.capabilities.delete, false);
  assert.equal(state.adapter.capabilities.interactions, true);

  const pinPath = pluginConfig(fixture).pinFile;
  assert.match(await (await import('node:fs/promises')).readFile(pinPath, 'utf8').then((text) => text.trim()), /^\d{6}$/);
  assert.equal((await stat(pinPath)).mode & 0o777, 0o600);
  const pin = state.host.auth.getPin();

  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  const info = await httpRequest(baseUrl, '/agentlan/v1/info');
  assert.equal(info.status, 200);
  assert.equal(info.body.harness, 'dsh');
  assert.equal(info.body.capabilities.rename, true);
  assert.equal(info.body.capabilities.delete, false);

  const auth = await login(baseUrl, pin);
  assert.equal(auth.status, 200);
  const client = await connectWs(`ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`, auth.cookie);
  t.after(() => client.close());
  const hello = await client.waitFor((message) => message.type === 'hello');
  assert.equal(hello.harness, 'dsh');
  assert.equal(hello.name, state.host.name);
  assert.equal(hello.capabilities.rename, true);
  assert.deepEqual(hello.models.map((model) => model.id), ['deepseek-official/deepseek-flash', 'deepseek-official/deepseek-pro']);
  assert.deepEqual(hello.thinking.map((level) => level.id), ['low', 'medium', 'high']);

  const listed = await client.request('sessions.list', {});
  assert.deepEqual(listed.sessions.map((session) => session.id), ['dsh_s2', 'dsh_s1']);

  const opened = await client.request('sessions.open', { sessionId: 'dsh_s1' });
  assert.deepEqual(
    opened.transcript.items.map((item) => [item.id, item.kind, item.status]),
    [
      ['user_req_seed', 'message', 'complete'],
      ['think_1_1', 'thinking', 'complete'],
      ['asst_1_1', 'message', 'complete'],
      ['tool_call_seed', 'tool', 'complete'],
    ],
  );
  assert.equal(opened.transcript.items[2].text, 'Hi from DSH');
  assert.equal(opened.session.title, 'DSH first chat');
  assert.equal(opened.session.model, 'deepseek-official/deepseek-flash');
  assert.equal(opened.session.thinking, 'low');

  // Prompt flow driven through the fake DSH services and Cordis events.
  const promptResult = await client.request('session.prompt', { sessionId: 'dsh_s1', text: 'Hello from AgentLAN' });
  assert.match(promptResult.runId, /^run_req_/);
  const requestId = promptResult.runId.slice('run_'.length);
  assert.equal(fixture.calls.prompt.at(-1).requestId, requestId);
  assert.deepEqual(fixture.calls.prompt.at(-1).content, [{ type: 'text', text: 'Hello from AgentLAN' }]);
  const started = await client.waitFor((message) => message.type === 'run' && message.status === 'started');
  assert.equal(started.runId, promptResult.runId);

  fixture.beginTurn('dsh_s1', { turn: 2, rpcId: requestId, text: 'Hello from AgentLAN' });
  const transcript = await client.waitFor((message) => message.type === 'transcript' && message.items.some((item) => item.id === promptResult.userItemId));
  assert.equal(transcript.items.at(-1).text, 'Hello from AgentLAN');
  fixture.appendAssistant('dsh_s1', { turn: 2, step: 1, text: 'Answer from DSH', reasoning: 'Thinking from DSH' });
  const thinking = await client.waitFor((message) => message.type === 'thinking' && message.done === true);
  assert.equal(thinking.itemId, 'think_2_1');
  assert.equal(thinking.item.text, 'Thinking from DSH');
  const answer = await client.waitFor((message) => message.type === 'assistant' && message.done === true && message.itemId === 'asst_2_1');
  assert.equal(answer.item.text, 'Answer from DSH');
  fixture.endTurn('dsh_s1', { turn: 2 });
  const finished = await client.waitFor((message) => message.type === 'run' && message.status === 'finished');
  assert.equal(finished.runId, promptResult.runId);

  // Rename through the DSH controller and the shared session event.
  const renamed = await client.request('sessions.rename', { sessionId: 'dsh_s2', title: 'Renamed cold chat' });
  assert.equal(renamed.session.title, 'Renamed cold chat');
  assert.equal(fixture.sessions.get('dsh_s2').title, 'Renamed cold chat');

  // Upload an image through the AgentLAN endpoint (staged under uploadsDir).
  const upload = await uploadFiles(baseUrl, auth.cookie, {
    sessionId: 'dsh_s1',
    files: [{ name: 'photo.png', mime: 'image/png', data: Buffer.from([0x89, 0x50, 0x4e, 0x47, 4, 5]) }],
  });
  assert.equal(upload.status, 200);
  assert.equal(upload.body.attachments[0].kind, 'image');

  // Logs captured via the DSH logger must not contain the PIN or cookie.
  await sleep(50);
  const allLogs = fixture.logs.join('\n');
  assert.ok(allLogs.length > 0);
  assert.ok(allLogs.includes('listening'));
  assert.ok(!allLogs.includes(pin), 'PIN leaked into DSH logger output');
  assert.ok(!allLogs.includes(auth.cookie), 'cookie leaked into DSH logger output');

  // Disposing the plugin effect stops the AgentLAN host.
  await fixture.ctx.dispose();
  await assert.rejects(() => fetch(`${baseUrl}/agentlan/v1/info`));
});

test('plugin disables capabilities whose optional DSH services are missing', async (t) => {
  const fixture = await createFakeDshCordis({ omit: ['sessionTitle', 'workspaceRegistry', 'directoryPickerController', 'fileUploads', 'sessionSkillCatalog'] });
  t.after(() => fixture.cleanup());
  const state = await startDshPlugin(fixture.ctx, pluginConfig(fixture));
  t.after(() => state.stop());
  assert.equal(state.adapter.capabilities.rename, false);
  assert.equal(state.adapter.capabilities.pin, false);
  assert.equal(state.adapter.capabilities.archive, false);
  // Browse is backed by the bounded host-side browser, so it does not depend
  // on the optional (and timing-dependent) DSH directory-picker controller.
  assert.equal(state.adapter.capabilities.browse, true);
  assert.equal(state.adapter.capabilities.files, false);
  assert.equal(state.adapter.capabilities.images, true);
  assert.equal(state.adapter.capabilities.modelPicker, true);
  assert.equal(state.adapter.capabilities.thinkingPicker, true);
  assert.equal(state.adapter.capabilities.delete, false);
  assert.equal(state.adapter.capabilities.search, true);
  assert.equal(state.adapter.capabilities.interactions, true);
  assert.equal(state.adapter.capabilities.autocomplete, false);

  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  const auth = await login(baseUrl, state.host.auth.getPin());
  const client = await connectWs(`ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`, auth.cookie);
  t.after(() => client.close());
  await client.waitFor((message) => message.type === 'hello');

  const rename = await client.sendCommand('sessions.rename', { sessionId: 'dsh_s1', title: 'x' });
  assert.equal(rename.code, 'not-supported');
  assert.equal(rename.message, 'Not supported yet: renaming chats.');
  const pin = await client.sendCommand('sessions.pin', { sessionId: 'dsh_s1', pinned: true });
  assert.equal(pin.code, 'not-supported');
  const archive = await client.sendCommand('sessions.archive', { sessionId: 'dsh_s1', archived: true });
  assert.equal(archive.code, 'not-supported');
  const autocomplete = await client.sendCommand('session.autocomplete', { sessionId: 'dsh_s1' });
  assert.equal(autocomplete.code, 'not-supported');
  assert.equal(autocomplete.message, 'Not supported yet: skill and tool autocomplete.');
  const browse = await client.request('workspace.browse', {});
  assert.equal(browse.path, fixture.home);
  assert.deepEqual(browse.entries.map((entry) => entry.name), ['proj-a', 'proj-b']);

  const fileUpload = await uploadFiles(baseUrl, auth.cookie, {
    sessionId: 'dsh_s1',
    files: [{ name: 'note.txt', mime: 'text/plain', data: Buffer.from('x') }],
  });
  assert.equal(fileUpload.status, 403);
  assert.equal(fileUpload.body.code, 'not-supported');
  assert.equal(fileUpload.body.message, 'Not supported yet: file attachments.');
  const imageUpload = await uploadFiles(baseUrl, auth.cookie, {
    sessionId: 'dsh_s1',
    files: [{ name: 'pic.png', mime: 'image/png', data: Buffer.from([1, 2, 3]) }],
  });
  assert.equal(imageUpload.status, 200);

  // Session listing still works without a workspace registry.
  const listed = await client.request('sessions.list', {});
  assert.equal(listed.sessions.length, 2);
});

test('helper configuration errors are reported and never escape plugin activation', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const messages = [];
  const originalError = console.error;
  console.error = (...args) => {
    messages.push(args.map((value) => String(value)).join(' '));
  };
  try {
    assert.doesNotThrow(() => apply(fixture.ctx, { ...pluginConfig(fixture), port: 'not-a-port' }));
  } finally {
    console.error = originalError;
  }
  assert.ok(
    messages.some((line) => line.includes('agentlan-dsh: host failed to start:') && line.includes('port')),
    `expected a reported start failure, got: ${messages.join(' | ')}`,
  );
});

test('a plugin reload re-applies the host but prints the brief pairing banner only once per process', async (t) => {
  const fixture = await createFakeDshCordis();
  t.after(() => fixture.cleanup());
  const previousBanner = globalThis[PAIRING_BANNER_PRINTED];
  delete globalThis[PAIRING_BANNER_PRINTED];
  const writes = [];
  const originalWrite = process.stdout.write;
  process.stdout.write = (chunk) => {
    writes.push(String(chunk));
    return true;
  };
  t.after(() => {
    process.stdout.write = originalWrite;
    if (previousBanner === undefined) delete globalThis[PAIRING_BANNER_PRINTED];
    else globalThis[PAIRING_BANNER_PRINTED] = previousBanner;
  });

  const config = {
    ...pluginConfig(fixture),
    printPairing: true,
    mdns: { enabled: false, addresses: ['192.168.0.15'] },
  };
  const first = await startDshPlugin(fixture.ctx, config);
  const firstPort = first.host.port;
  await first.stop();
  // DSH profile reloads dispose and re-apply the plugin row in the same
  // process; the host restarts, but the launch banner must not repeat.
  const second = await startDshPlugin(fixture.ctx, config);
  await second.stop();
  assert.notEqual(second.host.port, 0);

  const printed = writes.join('');
  // Exactly two lines, once across a reload: one LAN address line and the PIN.
  assert.match(
    printed,
    new RegExp(`^  Address: 192\\.168\\.0\\.15:${firstPort}\\n  PIN: \\d{6}\\n$`),
    'banner must print exactly the address and PIN lines once across a reload',
  );
  assert.equal(printed.split('Address: ').length - 1, 1, 'banner must print once across a reload');
  assert.equal(printed.trim().split('\n').length, 2, 'the printed banner is address and PIN only');
  for (const verbose of ['AgentLAN DSH host', 'mDNS:', 'Pairing URI', 'QR fields', 'Pairing page', '/pair']) {
    assert.ok(!printed.includes(verbose), `banner must not print ${verbose}`);
  }
});
