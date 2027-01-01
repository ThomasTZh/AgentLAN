/**
 * Contract checks: the frozen protocol document, the settled product brief and
 * the shared package constants must describe the same protocol.
 */

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import {
  CAPABILITY_KEYS,
  COMMAND_CAPABILITIES,
  COMMAND_METHODS,
  COMMAND_NAMES,
  ERROR_CODES,
  EVENT_TYPES,
  MDNS_SERVICE_NAME,
  MDNS_SERVICE_TYPE,
  MDNS_TXT_KEYS,
  PAIRING_URI_SCHEME,
  PATHS,
  PROTOCOL_VERSION,
  PUBLISHABLE_EVENT_TYPES,
  SESSION_COOKIE,
  normalizeModelOption,
  resolveModelThinking,
} from '../src/index.js';

const protocolDocUrl = new URL('../../../docs/host-protocol.md', import.meta.url);
const briefUrl = new URL('../../../docs/product-brief.md', import.meta.url);
const readmeUrl = new URL('../README.md', import.meta.url);
const packageUrl = new URL('../package.json', import.meta.url);

async function loadDocs() {
  const [protocolDoc, brief, readme, packageJson] = await Promise.all([
    readFile(protocolDocUrl, 'utf8'),
    readFile(briefUrl, 'utf8'),
    readFile(readmeUrl, 'utf8'),
    readFile(packageUrl, 'utf8'),
  ]);
  return { protocolDoc, brief, readme, packageJson: JSON.parse(packageJson) };
}

function escapeRegExp(value) {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function includesToken(doc, token) {
  assert.ok(doc.includes(`\`${token}\``), `protocol doc must mention \`${token}\``);
}

function includesTableRow(doc, token) {
  const pattern = new RegExp(`^\\| \`${escapeRegExp(token)}\` \\|`, 'm');
  assert.match(doc, pattern, `protocol doc table must have a row for \`${token}\``);
}

function normalizeMarkdown(text) {
  return text
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/[*`_]/g, '')
    .replace(/\s+/g, ' ')
    .toLowerCase();
}

test('protocol document documents every protocol constant', async () => {
  const { protocolDoc } = await loadDocs();
  assert.match(protocolDoc, /Status: \*\*frozen v1\*\* \(protocol version `1`\)/);
  assert.equal(PROTOCOL_VERSION, 1);

  for (const [name, route] of Object.entries(PATHS)) {
    assert.ok(protocolDoc.includes(route), `protocol doc must mention ${name} path ${route}`);
  }
  includesToken(protocolDoc, SESSION_COOKIE);
  includesToken(protocolDoc, MDNS_SERVICE_TYPE);
  assert.ok(protocolDoc.includes(MDNS_SERVICE_NAME));
  for (const key of MDNS_TXT_KEYS) assert.ok(protocolDoc.includes(`${key}=`), `protocol doc must document TXT ${key}=...`);
  assert.ok(protocolDoc.includes(`${PAIRING_URI_SCHEME}://pair?`), 'protocol doc must show the pairing URI');
  assert.ok(protocolDoc.includes('version=1'), 'protocol doc must define TXT version=1');
});

test('protocol document lists every command with a table row and body text', async () => {
  const { protocolDoc } = await loadDocs();
  for (const command of COMMAND_NAMES) {
    includesToken(protocolDoc, command);
    includesTableRow(protocolDoc, command);
    const method = COMMAND_METHODS[command];
    assert.ok(method, `command ${command} must have an adapter method`);
    assert.ok(command in COMMAND_CAPABILITIES, `command ${command} must have a capability mapping`);
  }
  // Every adapter method is documented in the adapter contract section.
  for (const command of COMMAND_NAMES) {
    if (command === 'alerts.watch') continue;
    assert.ok(protocolDoc.includes(`${COMMAND_METHODS[command]}(`), `protocol doc must show adapter method ${COMMAND_METHODS[command]}`);
  }
  assert.ok(protocolDoc.includes('`alerts.watch`'), 'alerts.watch is built into the shared server');
});

test('protocol document lists every error code, capability and event type', async () => {
  const { protocolDoc } = await loadDocs();
  for (const code of ERROR_CODES) {
    includesToken(protocolDoc, code);
    includesTableRow(protocolDoc, code);
  }
  for (const capability of CAPABILITY_KEYS) {
    includesToken(protocolDoc, capability);
    includesTableRow(protocolDoc, capability);
  }
  for (const eventType of EVENT_TYPES) includesToken(protocolDoc, eventType);
  for (const eventType of PUBLISHABLE_EVENT_TYPES) includesToken(protocolDoc, eventType);
  assert.ok(protocolDoc.includes('Not supported yet:'), 'protocol doc must define the not-supported message prefix');
  assert.ok(protocolDoc.includes('Internal host error.'), 'protocol doc must define the unexpected failure message');
});

test('protocol document matches command capabilities and frozen transport details', async () => {
  const { protocolDoc } = await loadDocs();
  // Command to capability table rows match COMMAND_CAPABILITIES.
  for (const command of COMMAND_NAMES) {
    const capability = COMMAND_CAPABILITIES[command];
    const pattern = capability
      ? new RegExp(`^\\| \`${escapeRegExp(command)}\` \\| \`${capability}\``, 'm')
      : new RegExp(`^\\| \`${escapeRegExp(command)}\` \\| none`, 'm');
    assert.match(protocolDoc, pattern, `command ${command} capability row`);
  }
  // Transport and security facts present in both code defaults and doc.
  for (const text of [
    '3083',
    '7691',
    '26214400',
    '100.64.0.0/10',
    '169.254.0.0/16',
    'fc00::/7',
    'fe80::/10',
    'Sec-WebSocket-Version',
    '1002',
    '1003',
    '1007',
    '1009',
    '1001',
    'Retry-After',
    '5 failed attempts within 60 seconds',
    '300 HTTP requests/upgrades within',
    'mode `0600`',
    '1 MiB',
    '30 seconds',
    'HttpOnly',
    'SameSite=Strict',
    '~/.config/agentlan/<harness>/pin',
  ]) {
    assert.ok(protocolDoc.includes(text), `protocol doc must state: ${text}`);
  }
});

test('product brief records every settled v1 product decision', async () => {
  const { brief } = await loadDocs();
  const text = normalizeMarkdown(brief);
  const phrases = [
    'one local-network-only android chat app',
    'replaces two separate apps',
    'dsh mobile',
    'pi mobile',
    'future harnesses are added as host adapters',
    'not supported yet',
    'adding-harness guide',
    'flat list of named entries',
    'lan address and port',
    'auto-detect',
    'wi-fi discovery',
    'typed address and pin',
    'qr scan',
    'chat list opens on launch',
    "only the active connection's chats",
    'message text',
    'shared live sessions',
    'same conversation history as the desktop',
    'live-follow',
    'standalone pi terminal',
    'not live-followed',
    'computer desktop page',
    'helper plugin',
    'no dsh web view',
    'rename',
    'delete',
    'dsh yes, pi no',
    'new chat always asks for a workspace',
    'browse computer folders',
    'compact model and thinking picker',
    'gallery or camera',
    'steer',
    'no voice',
    'action row sits under each message',
    'edit and retry',
    'code blocks',
    "android's native text selection on selected text",
    'prefill start',
    'prefill ends',
    'loading into memory',
    'thumb-height bottom sheets',
    'connection name',
    'chat title',
    'event kind',
    'short preview',
    'exact chat with the decision ready',
    'last opened chats stay readable',
    'drafts persist',
    'send is disabled',
    'auto-sends',
    'follows the system theme',
    'manual override',
    'pure black',
    'deep green',
    '#c8e3ce',
    'deepseek flash',
    'explicit user approval',
    'machine owner',
  ];
  for (const phrase of phrases) {
    assert.ok(text.includes(phrase), `product brief must record: ${phrase}`);
  }
  assert.equal(text.includes('deepseek flash for dsh'), true);
  assert.equal(text.includes('pi local llm'), true);
});

test('protocol document and shared schema cover the additive per-model thinking fields', async () => {
  const { protocolDoc } = await loadDocs();
  includesToken(protocolDoc, 'models[].thinking');
  includesToken(protocolDoc, 'models[].defaultThinking');
  assert.ok(protocolDoc.includes('"thinking": []'), 'doc shows an explicit empty per-model thinking list');
  assert.ok(protocolDoc.includes('Valid pair invariant'), 'doc states the session summary model/thinking invariant');

  const model = normalizeModelOption({
    id: 'm1',
    label: 'Model 1',
    supportsThinking: true,
    thinking: [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }],
    defaultThinking: 'low',
  });
  assert.deepEqual(model.thinking, [{ id: 'low', label: 'Low' }, { id: 'high', label: 'High' }]);
  assert.equal(model.defaultThinking, 'low');
  assert.equal(resolveModelThinking(model, 'high'), 'high');
  assert.equal(resolveModelThinking(model, 'medium'), 'low');
});

test('protocol document and shared schema cover the additive read-only sandbox policy', async () => {
  const { protocolDoc } = await loadDocs();
  includesToken(protocolDoc, 'sandboxPolicy');
  for (const token of ['hello.sandbox', 'catalog.sandbox', 'SessionSummary.sandbox', 'SandboxPolicy']) {
    assert.ok(protocolDoc.includes(token), `protocol doc must mention ${token}`);
  }
  for (const field of ['modeLabel', 'workspaceRoot', 'approval', 'approvalLabel', 'preset', 'presetLabel', 'presets', 'editable']) {
    assert.ok(protocolDoc.includes(`\`${field}\``), `protocol doc must document the sandbox field ${field}`);
  }
  assert.ok(protocolDoc.includes('### 8.8 SandboxPolicy'), 'protocol doc has the SandboxPolicy section');
  assert.ok(protocolDoc.includes('Always `false` in v1.3'), 'protocol doc states the policy is read-only');
  assert.ok(protocolDoc.includes('twenty-seven capability keys'), 'protocol doc records the additive capability count');
  assert.ok(/never in `\/info`|Never in `\/info`/.test(protocolDoc), 'protocol doc keeps sandbox paths out of /info');
});

test('protocol document and shared schema cover the additive agent update payload', async () => {
  const { protocolDoc } = await loadDocs();
  includesToken(protocolDoc, 'agentUpdates');
  includesToken(protocolDoc, 'agentUpdate');
  assert.ok(protocolDoc.includes('### 8.9 Agent updates'), 'protocol doc has the agent updates section');
  for (const token of [
    'memberMessage',
    'teamNotice',
    'teamCreated',
    'subagentSettled',
    'agentMessage',
    'teamMessage',
    'update_<n>',
  ]) {
    assert.ok(protocolDoc.includes(token), `protocol doc must mention agent update token ${token}`);
  }
  for (const field of [
    'family',
    'type',
    'title',
    'label',
    'summary',
    'status',
    'statusLabel',
    'actor',
    'team',
    'task',
    'members',
    'tasks',
    'turn',
    'groupId',
    'order',
    'startedAt',
  ]) {
    assert.ok(protocolDoc.includes(`\`${field}\``), `protocol doc must document the agent update field ${field}`);
  }
  assert.ok(protocolDoc.includes('`kind: "notice"`'), 'agent updates stay notice rows (no new item kind)');
  assert.ok(protocolDoc.includes('`agentUpdates: false`'), 'protocol doc defines the unsupported-host state');
  assert.ok(protocolDoc.includes('no new command, item kind or'), 'protocol doc records the additive limits');
});

test('protocol document and shared schema cover authenticated host file downloads', async () => {
  const { protocolDoc } = await loadDocs();
  includesToken(protocolDoc, 'fileDownload');
  includesToken(protocolDoc, 'GET /agentlan/v1/download');
  assert.ok(protocolDoc.includes('### 5.5 `GET /agentlan/v1/download`'), 'protocol doc has the download section');
  for (const token of [
    'absolute host filesystem path',
    'file://',
    'any regular file readable by the host account',
    'Content-Disposition',
    'filename*=UTF-8',
    'Content-Length',
    'application/octet-stream',
    'not-supported',
    'not-found',
    'no artificial',
    'Range',
  ]) {
    assert.ok(protocolDoc.includes(token), `protocol doc must document download token ${token}`);
  }
  assert.ok(protocolDoc.includes('endpoints.download'), 'protocol doc records the advertised download endpoint path');
});

test('protocol document and shared schema cover custom question answers and multi-select', async () => {
  const { protocolDoc } = await loadDocs();
  includesToken(protocolDoc, 'questionCustomAnswers');
  for (const token of ['allowCustom', 'multiSelect', 'custom', 'selected', 'allowEmpty']) {
    assert.ok(protocolDoc.includes(`\`${token}\``), `protocol doc must document question answer field ${token}`);
  }
  assert.ok(protocolDoc.includes("DSH web's exclusive custom row"), 'protocol doc states single-select custom override');
  assert.ok(protocolDoc.includes('DSH web keeps selected labels'), 'protocol doc describes multi-select custom alongside selection');
  assert.ok(protocolDoc.includes("DSH web's Skip"), 'protocol doc describes skip via empty selected');
  assert.ok(protocolDoc.includes('`questionCustomAnswers` capability key'), 'protocol doc records the additive v1.5 capability');
});

test('protocol document and shared schema cover composer autocomplete', async () => {
  const { protocolDoc } = await loadDocs();
  includesToken(protocolDoc, 'autocomplete');
  includesToken(protocolDoc, 'session.autocomplete');
  includesToken(protocolDoc, 'AutocompleteCandidate');
  assert.ok(protocolDoc.includes('### 8.10 Autocomplete candidates'), 'protocol doc has the autocomplete object section');
  assert.ok(protocolDoc.includes('### 9.13 `session.autocomplete`'), 'protocol doc has the autocomplete command section');
  for (const token of ['kind', 'name', 'description', 'insertText', 'candidates', 'trigger', 'query']) {
    assert.ok(protocolDoc.includes(`\`${token}\``), `protocol doc must document the autocomplete field ${token}`);
  }
  assert.ok(protocolDoc.includes('`/skill:name`'), 'protocol doc documents the Pi skill token');
  assert.ok(protocolDoc.includes('`user-only · `'), 'protocol doc documents the DSH user-only description marker');
  assert.ok(protocolDoc.includes('`get_commands`'), 'protocol doc names the Pi command source');
  assert.ok(protocolDoc.includes('`--no-session`'), 'protocol doc documents the cold Pi command probe');
  assert.ok(protocolDoc.includes('prompt templates, extension commands and skills'), 'protocol doc lists Pi sources');
  assert.ok(protocolDoc.includes('DSH host commands'), 'protocol doc records the DSH host-command exclusion');
  assert.ok(protocolDoc.includes('built-in TUI commands'), 'protocol doc records the Pi built-in exclusion');
  assert.ok(protocolDoc.includes('Tool-name completion'), 'protocol doc records the tool-completion limitation');
  assert.ok(protocolDoc.includes('`@` file/session references'), 'protocol doc records the reference limitation');
  assert.ok(protocolDoc.includes('`autocomplete: true`'), 'protocol doc gates the command on the capability');
  assert.ok(protocolDoc.includes('Unknown command: session.autocomplete'), 'protocol doc explains old-host compatibility');
});

test('protocol document and shared schema cover host commands and plan markdown data', async () => {
  const { protocolDoc, readme } = await loadDocs();
  for (const token of ['hostCommands', 'session.command', 'include', 'label', 'detailFormat']) {
    includesToken(protocolDoc, token);
    assert.ok(readme.includes(token), `shared README must document ${token}`);
  }
  assert.ok(protocolDoc.includes('### 9.18 `session.command`'), 'protocol doc has the session.command section');
  assert.ok(protocolDoc.includes('sessionCommand('), 'protocol doc shows the sessionCommand adapter method');
  assert.ok(protocolDoc.includes('`session.command` | `hostCommands`'), 'capability table maps session.command to hostCommands');
  assert.ok(protocolDoc.includes('Session log ZIP download is not available in AgentLAN'), 'protocol doc records the DSH export refusal');
  assert.ok(protocolDoc.includes('Attachments cannot accompany /compact.'), 'protocol doc records the Pi compact attachment refusal');
  assert.ok(protocolDoc.includes('`^#\\s+(\\S[^\\r\\n]*)`'), 'protocol doc records the whole-plan heading rule');
  assert.ok(protocolDoc.includes('`tool.input`'), 'protocol doc records the complete tool.input rule');
  assert.ok(protocolDoc.includes('`exit_plan_mode`'), 'protocol doc names the DSH plan-mode tool');
  assert.ok(protocolDoc.includes('`matched: false`'), 'protocol doc explains the session.command fall-through');
  assert.ok(protocolDoc.includes('`Goal`'), 'protocol doc records DSH host command labels');
  assert.ok(protocolDoc.includes('`compact`'), 'protocol doc records the Pi compact built-in');
  assert.ok(protocolDoc.includes('v1.5.2'), 'protocol doc marks the additive v1.5.2 fields');
  assert.ok(protocolDoc.includes('twenty-seven capability keys'), 'protocol doc records the capability count');
  assert.ok(protocolDoc.includes('eighteen commands'), 'protocol doc records the command count');
});

test('protocol document and shared schema cover Agent Teams and tool result enrichment (v1.6)', async () => {
  const { protocolDoc, readme } = await loadDocs();
  for (const token of ['agentTeams', 'team', 'TeamState', 'attachments', 'outputTruncated', 'outputSize']) {
    includesToken(protocolDoc, token);
    assert.ok(readme.includes(token), `shared README must document ${token}`);
  }
  assert.ok(protocolDoc.includes('### 8.11 TeamState'), 'protocol doc has the TeamState section');
  assert.ok(protocolDoc.includes('### 10.10 `team`'), 'protocol doc has the team event section');
  assert.ok(protocolDoc.includes('sessions.open.team'), 'protocol doc documents the open team field');
  assert.ok(protocolDoc.includes('non-alert'), 'protocol doc records team events are non-alert');
  assert.ok(protocolDoc.includes('262144'), 'protocol doc records the tool output cap');
  assert.ok(protocolDoc.includes('error.reason'), 'protocol doc records the failed-tool reason fallback');
  assert.ok(protocolDoc.includes('twenty-seven capability keys'), 'protocol doc records the capability count');
  assert.ok(protocolDoc.includes('ten event types'), 'protocol doc records the event type count with team');
  assert.ok(protocolDoc.includes('v1.6'), 'protocol doc marks v1.6 additions');
  assert.equal(CAPABILITY_KEYS.length, 27);
  assert.deepEqual(CAPABILITY_KEYS.slice(-3), ['agentTeams', 'queue', 'steer']);
  assert.equal(CAPABILITY_KEYS.at(-1), 'steer');
  assert.ok(EVENT_TYPES.includes('team'));
  assert.ok(PUBLISHABLE_EVENT_TYPES.includes('team'));
  for (const token of ['normalizeTeamState', 'agentTeams', 'outputTruncated', 'outputSize']) {
    assert.ok(readme.includes(token), `shared README must document ${token}`);
  }
});

test('protocol document and shared schema cover v1.6.1 queue/steer follow-ups', async () => {
  const { protocolDoc, readme } = await loadDocs();
  for (const token of ['queue', 'steer', 'delivery', 'queued', 'session.prompt', 'session.stop']) {
    includesToken(protocolDoc, token);
  }
  for (const token of ['queue', 'steer', 'delivery', 'queued', 'validateSessionPromptParams', 'CAPABILITY_LABELS']) {
    assert.ok(readme.includes(token), `shared README must document ${token}`);
  }
  assert.ok(protocolDoc.includes('### 9.9 `session.prompt`'), 'protocol doc has the prompt section');
  assert.ok(protocolDoc.includes('### 9.10 `session.stop`'), 'protocol doc has the stop section');
  assert.ok(protocolDoc.includes('Not supported yet: queueing messages.'), 'protocol doc records the queue gate message');
  assert.ok(protocolDoc.includes('Not supported yet: steering the running reply.'), 'protocol doc records the steer gate message');
  assert.ok(
    protocolDoc.includes('params.delivery is not allowed together with'),
    'protocol doc records delivery/edit/retry mutual exclusion',
  );
  assert.ok(protocolDoc.includes('queued: true'), 'protocol doc shows the queued result field');
  assert.ok(protocolDoc.includes('discard pending follow-up inputs'), 'protocol doc says stop discards pending follow-ups');
  assert.ok(protocolDoc.includes('Follow-up items (v1.6.1)'), 'protocol doc records follow-up delivery tick rules');
  assert.ok(protocolDoc.includes('v1.6.1 adds the additive `queue` and `steer` capability keys'), 'protocol doc records v1.6.1 versioning');
  assert.equal(CAPABILITY_KEYS.length, 27);
  assert.equal(CAPABILITY_KEYS.at(-2), 'queue');
  assert.equal(CAPABILITY_KEYS.at(-1), 'steer');
});

test('shared package is dependency-free Node 22 ESM and its README documents the adapter API', async () => {
  const { packageJson, readme } = await loadDocs();
  assert.equal(packageJson.type, 'module');
  assert.equal(packageJson.engines.node, '>=22');
  assert.equal(packageJson.scripts.test, 'node --test');
  assert.equal(packageJson.dependencies, undefined, 'hosts/shared must not have third-party dependencies');
  for (const token of [
    'createHostServer',
    'createLogger',
    'defaultPinPath',
    'createWorkspaceBrowser',
    'writeUploadFile',
    'normalizeAttachment',
    'alertsSnapshot',
    'getSessionSummary',
    'saveUpload',
    'handleHttp',
    'validateInteractionAnswer',
    'InteractionStore',
    'host.publish',
    'publishError',
    'normalizeSandboxPolicy',
    'SandboxPolicy',
    'sandboxPolicy',
    'normalizeAgentUpdate',
    'agentUpdate',
    'agentUpdates',
    'fileDownload',
    'openDownloadFile',
    'resolveDownloadPath',
    'contentDispositionHeader',
    'questionCustomAnswers',
    'allowCustom',
    'multiSelect',
    'autocomplete',
    'sessionAutocomplete',
    'validateSessionAutocompleteParams',
    'insertText',
  ]) {
    assert.ok(readme.includes(token), `hosts/shared README must document ${token}`);
  }
});
