/**
 * Opt-in isolated validation against a real installed DSH 0.4.
 *
 * Skipped unless AGENTLAN_REAL_DSH points to the installed DSH CLI entry
 * (`.../@deepseek-ai/dsh/lib/bin.js`). The test creates its own temporary
 * DSH_HOME and web-profile composition, boots DSH on loopback ephemeral ports,
 * and exercises the real AgentLAN host over HTTP/WebSocket. It never reads or
 * writes ~/.dsh, never touches the live profile and never calls a model
 * provider (the static llm-pi-ai provider config is used only for catalog
 * discovery).
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, rm, symlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  connectWs,
  getInfo,
  login,
  uploadFiles,
} from '../../../tools/protocol-client.mjs';

const REAL_DSH = process.env.AGENTLAN_REAL_DSH ?? '';
const DSH_AVAILABLE = REAL_DSH.length > 0 && existsSync(REAL_DSH);
const HOST_DSH = fileURLToPath(new URL('..', import.meta.url));
const HOST_SHARED = fileURLToPath(new URL('../../shared', import.meta.url));
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function yamlQuote(value) {
  return JSON.stringify(String(value));
}

function profilePatch({ home, pinFile, dataDir, projectDir }) {
  return `# Isolated DSH 0.4 validation profile (no live ~/.dsh paths).
- id: desktop-product-telemetry
  disabled: true
- id: product-analytics
  disabled: true
- id: mcp-manager
  disabled: true
- id: mcp-account
  disabled: true
- id: open-in-app
  disabled: true
- id: schedule
  disabled: true
- id: terminal-controller
  disabled: true
- id: workspace-files
  disabled: true
- id: job-controller
  disabled: true
- id: ui-settings-account
  disabled: true
- id: ui-account-notifications
  disabled: true
- id: session-log-download
  disabled: true
- id: message-feedback
  disabled: true
- id: agentlan-dsh-host
  config:
    port: 0
    bind: 127.0.0.1
    home: ${yamlQuote(home)}
    roots:
      - ${yamlQuote(projectDir)}
    pinFile: ${yamlQuote(pinFile)}
    dataDir: ${yamlQuote(dataDir)}
- id: llm-pi-ai
  config:
    providers:
      strata:
        displayName: Strata test provider
        api: openai-completions
        headers:
          Authorization: Bearer local-strata
        baseURL: http://127.0.0.1:9/v1
        timeoutMs: 120000
        streamIdleTimeoutMs: 120000
        compat:
          supportsStore: false
          supportsDeveloperRole: false
          supportsReasoningEffort: true
          maxTokensField: max_tokens
          supportsUsageInStreaming: true
          thinkingFormat: chat-template
          requiresThinkingAsText: false
          chatTemplateKwargs:
            reasoning_effort:
              $var: thinking.effort
              omitWhenOff: true
        reasoning: high
        models:
          - id: test-model
            name: Strata Test Model
            input:
              - text
              - image
            contextWindow: 131072
            maxTokens: 131072
            reasoningEfforts:
              'off': none
              low: low
              high: high
`;
}

async function waitFor(check, { timeoutMs = 30000, intervalMs = 100, label = 'condition' } = {}) {
  const deadline = Date.now() + timeoutMs;
  let lastError;
  while (Date.now() < deadline) {
    try {
      const value = await check();
      if (value) return value;
    } catch (error) {
      lastError = error;
    }
    await sleep(intervalMs);
  }
  throw new Error(`Timed out waiting for ${label}${lastError ? `: ${lastError.message}` : ''}`);
}

test('real DSH 0.4 isolated host: DSH 0.4 service migrations and v1.6 protocol', { skip: !DSH_AVAILABLE && 'set AGENTLAN_REAL_DSH to the installed DSH lib/bin.js' }, async (t) => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-real-dsh04-'));
  const dshHome = path.join(root, 'dsh-home');
  const profileDir = path.join(dshHome, 'profiles', 'real04');
  const agentlanDir = path.join(root, 'agentlan');
  const projectDir = path.join(root, 'project');
  await mkdir(path.join(profileDir, 'node_modules', '@agentlan'), { recursive: true });
  await mkdir(projectDir, { recursive: true });
  await symlink(HOST_DSH, path.join(profileDir, 'node_modules', '@agentlan', 'dsh-host'), 'dir');
  await symlink(HOST_SHARED, path.join(profileDir, 'node_modules', '@agentlan', 'host-shared'), 'dir');
  const pinFile = path.join(agentlanDir, 'pin');
  const dataDir = path.join(agentlanDir, 'data');
  await writeFile(
    path.join(profileDir, 'package.json'),
    JSON.stringify(
      {
        name: 'dsh-profile-real04',
        private: true,
        dependencies: {
          '@agentlan/dsh-host': `link:${HOST_DSH}`,
          '@agentlan/host-shared': `link:${HOST_SHARED}`,
        },
        dsh: {
          profile: {
            bundles: ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app', '@agentlan/dsh-host'],
          },
        },
      },
      null,
      2,
    ) + '\n',
  );
  const patchFile = path.join(profileDir, 'cordis.patch.yml');
  const patchBefore = profilePatch({ home: root, pinFile, dataDir, projectDir });
  await writeFile(patchFile, patchBefore);

  const child = spawn(
    process.execPath,
    [REAL_DSH, '--profile', 'real04', '--port', '0', '--no-open', '--host', '127.0.0.1'],
    {
      env: { ...process.env, DSH_HOME: dshHome },
      stdio: ['ignore', 'pipe', 'pipe'],
    },
  );
  let stdout = '';
  let stderr = '';
  child.stdout.setEncoding('utf8');
  child.stderr.setEncoding('utf8');
  child.stdout.on('data', (chunk) => { stdout += chunk; });
  child.stderr.on('data', (chunk) => { stderr += chunk; });
  t.after(async () => {
    if (child.exitCode === null) {
      child.kill('SIGTERM');
      await Promise.race([
        new Promise((resolve) => child.once('exit', resolve)),
        sleep(4000).then(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }),
      ]);
    }
    await rm(root, { recursive: true, force: true });
  });

  // The helper prints its pairing banner (Address/PIN) once its listener is
  // bound; the DSH web URL confirms DSH itself reached the web server.
  const helper = await waitFor(() => {
    const address = /^\s*Address: .*:(\d+)\s*$/m.exec(stdout);
    const pin = /^\s*PIN: (\d{6})\s*$/m.exec(stdout);
    const web = /dsh web: (http:\/\/\S+)/.exec(stdout);
    if (address && pin && web) return { port: Number(address[1]), pin: pin[1], web: web[1] };
    if (child.exitCode !== null) {
      throw new Error(`DSH exited with ${child.exitCode}\nstdout:\n${stdout}\nstderr:\n${stderr}`);
    }
    return null;
  }, { timeoutMs: 45000, label: 'isolated DSH 0.4 web boot' });

  const baseUrl = `http://127.0.0.1:${helper.port}`;
  const info = await waitFor(async () => {
    const response = await getInfo(baseUrl);
    return response.status === 200 ? response : null;
  }, { label: 'AgentLAN /info' });
  assert.equal(info.body.harness, 'dsh');
  assert.equal(info.body.capabilities.search, true);
  assert.equal(info.body.capabilities.modelPicker, true);
  assert.equal(info.body.capabilities.thinkingPicker, true);
  assert.equal(info.body.capabilities.agentTeams, true);
  assert.equal(info.body.capabilities.autocomplete, true);
  assert.equal(info.body.capabilities.hostCommands, true);
  assert.equal(info.body.capabilities.queue, true);
  assert.equal(info.body.capabilities.steer, true);

  const auth = await login(baseUrl, helper.pin);
  assert.equal(auth.status, 200);
  const ws = await connectWs(baseUrl.replace('http', 'ws') + '/agentlan/v1/ws', auth.cookie);
  t.after(() => ws.close());
  const hello = await ws.waitFor((message) => message.type === 'hello');
  assert.equal(hello.capabilities.agentTeams, true);
  assert.equal(hello.capabilities.queue, true);
  assert.equal(hello.capabilities.steer, true);
  assert.ok(hello.models.some((model) => model.id === 'strata/test-model'), 'modelController catalog reached hello');
  assert.ok(hello.models.some((model) => model.thinking.length > 0), 'per-model thinking levels reached hello');

  const created = await ws.request('sessions.create', { workspaceId: projectDir });
  const sessionId = created.session.id;
  assert.match(sessionId, /^session-/);
  assert.equal(created.session.workspaceId, projectDir);
  const listed = await ws.request('sessions.list', {});
  assert.ok(listed.sessions.some((session) => session.id === sessionId));
  const workspaces = await ws.request('workspace.list', {});
  assert.ok(workspaces.workspaces.some((workspace) => workspace.path === projectDir), 'DSH 0.4 workspace main directory listed');

  const opened = await ws.request('sessions.open', { sessionId });
  assert.equal(opened.session.id, sessionId);
  assert.ok('team' in opened, 'root Session carries TeamState (possibly disabled/empty) on DSH 0.4');
  assert.equal(typeof opened.team.enabled, 'boolean');
  assert.ok(Array.isArray(opened.team.tasks));

  // Search must answer without the old Internal host error.
  await ws.request('sessions.rename', { sessionId, title: 'Real DSH 0.4 search title' });
  const search = await waitFor(async () => {
    const result = await ws.request('sessions.search', { query: 'Real DSH 0.4 search title' });
    return Array.isArray(result.results) && result.results.some((hit) => hit.session.id === sessionId) ? result : null;
  }, { timeoutMs: 10000, label: 'DSH 0.4 session search index' });
  assert.ok(search.results.some((result) => result.session.id === sessionId), 'title search finds the DSH 0.4 session');

  // Model selection is session-local and must not rewrite the profile or
  // change the global new-chat default.
  const selected = await ws.request('session.setModel', { sessionId, model: 'strata/test-model' });
  assert.equal(selected.session.model, 'strata/test-model');
  const thinking = await ws.request('session.setThinking', { sessionId, thinking: 'low' });
  assert.equal(thinking.session.thinking, 'low');
  assert.equal(await readFile(patchFile, 'utf8'), patchBefore, 'session-local selection must not rewrite cordis.patch.yml');
  const second = await ws.request('sessions.create', { workspaceId: projectDir });
  assert.notEqual(second.session.model, 'strata/test-model', 'global default model must remain unchanged');
  assert.equal(await readFile(patchFile, 'utf8'), patchBefore);

  // Uploads, autocomplete and host commands stay on the DSH 0.4 services.
  const uploaded = await uploadFiles(baseUrl, auth.cookie, {
    sessionId,
    files: [{ name: 'real-dsh.txt', mime: 'text/plain', data: 'hello from real DSH 0.4' }],
  });
  assert.equal(uploaded.status, 200);
  assert.equal(uploaded.body.attachments[0].name, 'real-dsh.txt');
  const autocomplete = await ws.request('session.autocomplete', { sessionId, include: ['commands'] });
  assert.ok(autocomplete.candidates.some((candidate) => candidate.kind === 'command' && candidate.name === 'goal'));
  const command = await ws.request('session.command', { sessionId, line: '/goal' });
  assert.equal(command.matched, true);
  assert.ok(command.command.kind === 'success' || command.command.kind === 'error');
});
