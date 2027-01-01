#!/usr/bin/env node
/**
 * Stub Pi RPC process for AgentLAN Pi host tests.
 *
 * Speaks the public Pi RPC JSONL protocol (commands/responses/events and
 * extension_ui dialogs) without ever loading a model or calling the network.
 * Prompt text can contain TRIGGER_* markers to select a scripted behavior.
 *
 * Test-only environment:
 *   STUB_PI_LOG             JSONL file receiving spawn/command/ui records.
 *   STUB_PI_SESSION_DIR     Directory where scripted session files are written.
 *   STUB_PI_LOAD_MS         Delay before the assistant stream starts (default 15).
 *   STUB_PI_PREFILL_MS      Delay between the assistant message_start and the
 *                           first output event, simulating a long prefill (default 0).
 *   STUB_PI_STEP_MS         Delay between scripted stream events (default 5).
 *   STUB_PI_HOLD_MS         Safety timeout for a held prompt (default 30000).
 *   STUB_PI_MODELS          JSON array of available models.
 *   STUB_PI_THINKING        JSON array of thinking levels (for models without
 *                           a thinkingLevelMap and as the catalog-wide list).
 *   STUB_PI_DEFAULT_THINKING  Pi settings defaultThinkingLevel (optional).
 *   STUB_PI_MODEL_THINKING  JSON object of Pi per-model thinking settings,
 *                           keyed by "provider/modelId".
 */

import { appendFileSync, existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import path from 'node:path';
import process from 'node:process';
import { StringDecoder } from 'node:string_decoder';

const argv = process.argv.slice(2);
const LOG_PATH = process.env.STUB_PI_LOG || '';
const LOAD_MS = Number.isInteger(Number(process.env.STUB_PI_LOAD_MS)) && process.env.STUB_PI_LOAD_MS !== undefined
  ? Number(process.env.STUB_PI_LOAD_MS)
  : 15;
const PREFILL_MS = Number.isInteger(Number(process.env.STUB_PI_PREFILL_MS)) && process.env.STUB_PI_PREFILL_MS !== undefined
  ? Number(process.env.STUB_PI_PREFILL_MS)
  : 0;
const STEP_MS = Number.isInteger(Number(process.env.STUB_PI_STEP_MS)) && process.env.STUB_PI_STEP_MS !== undefined
  ? Number(process.env.STUB_PI_STEP_MS)
  : 5;
const HOLD_MS = Number.isInteger(Number(process.env.STUB_PI_HOLD_MS)) && process.env.STUB_PI_HOLD_MS !== undefined
  ? Number(process.env.STUB_PI_HOLD_MS)
  : 30_000;
const COMMANDS = readJsonEnv('STUB_PI_COMMANDS', []);
const COMMANDS_ERROR = typeof process.env.STUB_PI_COMMANDS_ERROR === 'string' ? process.env.STUB_PI_COMMANDS_ERROR : '';
/** Pi `compact` RPC scripted outcome: a CompactionResult JSON value or an error message. */
const COMPACT_ERROR = typeof process.env.STUB_PI_COMPACT_ERROR === 'string' ? process.env.STUB_PI_COMPACT_ERROR : '';
const COMPACT_RESULT = readJsonEnv('STUB_PI_COMPACT_RESULT', {
  summary: 'Compacted the session context.',
  firstKeptEntryId: 'entry_compacted',
  tokensBefore: 1200,
  estimatedTokensAfter: 300,
});

function log(record) {
  if (!LOG_PATH) return;
  try {
    appendFileSync(LOG_PATH, `${JSON.stringify(record)}\n`);
  } catch {
    // tests should not fail the stub because of logging
  }
}

function argValue(name) {
  const index = argv.indexOf(name);
  if (index !== -1 && index + 1 < argv.length) return argv[index + 1];
  const prefixed = argv.find((arg) => arg.startsWith(`${name}=`));
  if (prefixed) return prefixed.slice(name.length + 1);
  return undefined;
}

function readJsonEnv(name, fallback) {
  try {
    const raw = process.env[name];
    if (!raw) return fallback;
    const parsed = JSON.parse(raw);
    return parsed;
  } catch {
    return fallback;
  }
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const delay = (ms) => (ms > 0 ? sleep(ms) : Promise.resolve());

function emit(record) {
  process.stdout.write(`${JSON.stringify(record)}\n`);
}

function respond(id, command, data) {
  const record = { type: 'response', id, command, success: true };
  if (data !== undefined) record.data = data;
  emit(record);
}

function respondError(id, command, message) {
  emit({ type: 'response', id, command, success: false, error: message });
}

function randomId() {
  return randomBytes(4).toString('hex');
}

// ------------------------------------------------------------ session store

function resolvedSessionDir() {
  return argValue('--session-dir') || process.env.STUB_PI_SESSION_DIR || null;
}

function fileTimestamp() {
  return new Date().toISOString().replace(/[:.]/g, '-');
}

function readSessionFile(filePath) {
  const entries = [];
  let header = null;
  let lastId = null;
  let name;
  try {
    const text = readFileSync(filePath, 'utf8');
    for (const rawLine of text.split('\n')) {
      const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
      if (line.trim().length === 0) continue;
      let record;
      try {
        record = JSON.parse(line);
      } catch {
        continue;
      }
      if (!header && record.type === 'session') {
        header = record;
        continue;
      }
      if (typeof record.id === 'string') lastId = record.id;
      if (record.type === 'session_info') name = typeof record.name === 'string' ? record.name : undefined;
      entries.push(record);
    }
  } catch {
    return { header: null, entries: [], lastId: null, name: undefined };
  }
  return { header, entries, lastId, name };
}

const models = readJsonEnv('STUB_PI_MODELS', [
  { id: 'stub-model', name: 'Stub Model', provider: 'stub', reasoning: true, input: ['text', 'image'] },
]);
const thinkingLevels = readJsonEnv('STUB_PI_THINKING', ['off', 'low', 'medium', 'high']);
const defaultThinkingSetting = typeof process.env.STUB_PI_DEFAULT_THINKING === 'string' && process.env.STUB_PI_DEFAULT_THINKING.length > 0
  ? process.env.STUB_PI_DEFAULT_THINKING
  : undefined;
const modelThinkingSettings = readJsonEnv('STUB_PI_MODEL_THINKING', {});
const stateModel = readJsonEnv('STUB_PI_STATE_MODEL', models[0] ?? null);

// Pi's canonical thinking ordering and clamp rules (pi-ai getSupportedThinkingLevels
// / clampThinkingLevel), so the stub selects the same per-model default in tests.
const EXTENDED_THINKING_LEVELS = ['off', 'minimal', 'low', 'medium', 'high', 'xhigh', 'max'];

function supportedThinkingLevelsForModel(model) {
  if (!model) return [...thinkingLevels];
  if (model.reasoning === false) return ['off'];
  const map = model.thinkingLevelMap;
  if (map && typeof map === 'object' && !Array.isArray(map)) {
    return EXTENDED_THINKING_LEVELS.filter((level) => {
      const mapped = map[level];
      if (mapped === null) return false;
      if (level === 'xhigh' || level === 'max') return mapped !== undefined;
      return true;
    });
  }
  return [...thinkingLevels];
}

function clampThinkingLevel(level, levels) {
  const available = Array.isArray(levels) ? levels : [];
  if (available.length === 0) return 'off';
  if (available.includes(level)) return level;
  const requestedIndex = EXTENDED_THINKING_LEVELS.indexOf(level);
  if (requestedIndex === -1) return available[0];
  for (let index = requestedIndex; index < EXTENDED_THINKING_LEVELS.length; index += 1) {
    if (available.includes(EXTENDED_THINKING_LEVELS[index])) return EXTENDED_THINKING_LEVELS[index];
  }
  for (let index = requestedIndex - 1; index >= 0; index -= 1) {
    if (available.includes(EXTENDED_THINKING_LEVELS[index])) return EXTENDED_THINKING_LEVELS[index];
  }
  return available[0];
}

function thinkingLevelForModelSwitch(model, currentLevel) {
  if (!model) return clampThinkingLevel(defaultThinkingSetting ?? currentLevel ?? 'low', thinkingLevels);
  const perModel = modelThinkingSettings && typeof modelThinkingSettings === 'object'
    ? modelThinkingSettings[`${model.provider}/${model.id}`]
    : undefined;
  const requested = perModel ?? defaultThinkingSetting ?? currentLevel ?? 'medium';
  return clampThinkingLevel(requested, supportedThinkingLevelsForModel(model));
}

const noSession = argv.includes('--no-session');
const sessionIdArg = argValue('--session-id');
const sessionFileArg = argValue('--session');
const nameArg = argValue('--name');

const sessionDir = resolvedSessionDir();

const state = {
  probe: noSession,
  sessionId: null,
  sessionFile: null,
  sessionName: nameArg,
  cwd: process.cwd(),
  lastEntryId: null,
  header: null,
  activeRun: null,
  abortRequested: false,
  queue: { steering: [], followUp: [] },
  model: stateModel ? { ...stateModel } : null,
  thinkingLevel: thinkingLevelForModelSwitch(stateModel, 'low'),
  sessionInfoWritten: false,
  uiCounter: 0,
  pendingUi: new Map(),
};

function initializeSession() {
  if (noSession) {
    state.sessionId = 'stub-probe';
    return;
  }
  if (sessionFileArg) {
    const existing = readSessionFile(sessionFileArg);
    state.sessionFile = sessionFileArg;
    state.header = existing.header ?? {
      type: 'session',
      version: 3,
      id: existing.header?.id ?? randomId(),
      timestamp: new Date().toISOString(),
      cwd: process.cwd(),
    };
    state.sessionId = state.header.id;
    state.cwd = state.header.cwd ?? process.cwd();
    state.lastEntryId = existing.lastId;
    state.sessionName = nameArg ?? existing.name;
    state.sessionInfoWritten = existing.entries.some((entry) => entry.type === 'session_info');
    return;
  }
  let sessionId = sessionIdArg;
  if (!sessionId) sessionId = randomId();
  if (sessionDir) {
    // Match Pi's --session-id behavior: reuse a project session with this id.
    let found = null;
    try {
      const dirEntries = existsSync(sessionDir) ? readdirSync(sessionDir) : [];
      for (const name of dirEntries) {
        if (!name.endsWith('.jsonl')) continue;
        const candidate = path.join(sessionDir, name);
        const parsed = readSessionFile(candidate);
        if (parsed.header?.id === sessionId) {
          found = candidate;
          break;
        }
      }
    } catch {
      found = null;
    }
    if (found) {
      const existing = readSessionFile(found);
      state.sessionFile = found;
      state.header = existing.header;
      state.sessionId = sessionId;
      state.cwd = existing.header?.cwd ?? process.cwd();
      state.lastEntryId = existing.lastId;
      state.sessionName = nameArg ?? existing.name;
      state.sessionInfoWritten = existing.entries.some((entry) => entry.type === 'session_info');
      return;
    }
    state.sessionId = sessionId;
    state.cwd = process.cwd();
    state.sessionFile = path.join(sessionDir, `${fileTimestamp()}_${sessionId}.jsonl`);
    state.header = {
      type: 'session',
      version: 3,
      id: sessionId,
      timestamp: new Date().toISOString(),
      cwd: state.cwd,
    };
    return;
  }
  state.sessionId = sessionId;
  state.cwd = process.cwd();
}

function ensureDirectory(dir) {
  if (!dir) return;
  try {
    mkdirSync(dir, { recursive: true });
  } catch {
    // ignore
  }
}

function writeNewSessionFile() {
  if (noSession || !state.sessionFile || existsSync(state.sessionFile)) return;
  ensureDirectory(path.dirname(state.sessionFile));
  const lines = [JSON.stringify(state.header)];
  if (state.sessionName) {
    state.lastEntryId = randomId();
    lines.push(JSON.stringify({
      type: 'session_info',
      id: state.lastEntryId,
      parentId: null,
      timestamp: new Date().toISOString(),
      name: state.sessionName,
    }));
    state.sessionInfoWritten = true;
  }
  writeFileSync(state.sessionFile, `${lines.join('\n')}\n`, 'utf8');
}

function appendSessionEntries(entryFields) {
  if (noSession || !state.sessionFile) return;
  writeNewSessionFile();
  if (!existsSync(state.sessionFile)) return;
  const lines = [];
  for (const fields of entryFields) {
    const id = randomId();
    const entry = {
      type: fields.type,
      id,
      parentId: state.lastEntryId,
      timestamp: new Date().toISOString(),
      ...fields,
    };
    state.lastEntryId = id;
    lines.push(JSON.stringify(entry));
  }
  try {
    appendFileSync(state.sessionFile, `${lines.join('\n')}\n`, 'utf8');
  } catch {
    // ignore
  }
}

function appendSessionInfo(name) {
  state.sessionName = name;
  if (noSession || !state.sessionFile || !existsSync(state.sessionFile)) return;
  appendSessionEntries([{ type: 'session_info', name }]);
  state.sessionInfoWritten = true;
}

initializeSession();

const spawnRecord = {
  event: 'spawn',
  pid: process.pid,
  argv,
  cwd: process.cwd(),
  probe: noSession,
  sessionId: state.sessionId,
  sessionFile: state.sessionFile,
  sessionDir,
};
log(spawnRecord);

// --------------------------------------------------------------- run logic

function uiRequest(method, fields) {
  state.uiCounter += 1;
  const id = `ui-${method}-${state.uiCounter}`;
  return new Promise((resolve) => {
    state.pendingUi.set(id, resolve);
    emit({ type: 'extension_ui_request', id, method, ...fields });
  });
}

async function waitForAbortOr(ms) {
  const deadline = Date.now() + Math.max(0, ms);
  while (!state.abortRequested && Date.now() < deadline) {
    await sleep(Math.min(10, Math.max(1, deadline - Date.now())));
  }
}

function userMessageRecord(text, images = []) {
  const content = [{ type: 'text', text }];
  for (const image of images) content.push({ type: 'image', data: image.data, mimeType: image.mimeType });
  return {
    role: 'user',
    content,
    timestamp: Date.now(),
  };
}

function queueUpdate() {
  emit({
    type: 'queue_update',
    steering: state.queue.steering.map((entry) => entry.text),
    followUp: state.queue.followUp.map((entry) => entry.text),
  });
}

function enqueueQueued(text, images, behavior) {
  const entry = { text, message: userMessageRecord(text, images) };
  if (behavior === 'steer') state.queue.steering.push(entry);
  else state.queue.followUp.push(entry);
  queueUpdate();
}

/** Move all queued entries of one mode into delivery, queue_update first. */
async function deliverQueued(kind) {
  const entries = state.queue[kind].splice(0);
  if (entries.length === 0) return false;
  queueUpdate();
  for (const entry of entries) {
    emit({ type: 'message_start', message: entry.message });
    emit({ type: 'message_end', message: entry.message });
  }
  return true;
}

async function defaultRun(prompt, command) {
  const startedAt = Date.now();
  const trigger = prompt.message ?? '';
  const images = Array.isArray(command.images) ? command.images : [];
  emit({ type: 'agent_start' });
  emit({ type: 'turn_start' });
  const userMessage = userMessageRecord(trigger, images);
  emit({ type: 'message_start', message: userMessage });
  emit({ type: 'message_end', message: userMessage });
  await delay(LOAD_MS);
  if (state.abortRequested) return finishAborted();
  const assistantPending = {
    role: 'assistant',
    content: [],
    api: 'stub',
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'pending',
    timestamp: Date.now(),
  };
  emit({ type: 'message_start', message: assistantPending });
  // The provider stream has started (Sent). A long prefill delays the first
  // output event (Read) without moving the message_start.
  await delay(PREFILL_MS);
  if (state.abortRequested) return finishAborted();
  if (trigger.includes('TRIGGER_ERROR')) {
    await delay(STEP_MS);
    const errorMessage = 'Simulated provider failure.';
    const failed = {
      role: 'assistant',
      content: [],
      api: 'stub',
      provider: state.model?.provider ?? 'stub',
      model: state.model?.id ?? 'stub-model',
      stopReason: 'error',
      errorMessage,
      timestamp: Date.now(),
    };
    emit({ type: 'message_end', message: failed });
    emit({ type: 'turn_end', message: failed, toolResults: [] });
    emit({ type: 'agent_end', messages: [failed], willRetry: false });
    emit({ type: 'agent_settled', aborted: false });
    appendSessionEntries([{ type: 'message', message: failed }]);
    log({ event: 'run_end', kind: 'error', message: errorMessage, sessionId: state.sessionId });
    void startedAt;
    return;
  }

  let uiAnswerText = '';
  const uiTimeout = trigger.includes('TRIGGER_INTERACTION_TIMEOUT') ? { timeout: 80 } : {};
  const uiRequestFor = (method, fields, transform) => uiRequest(method, fields).then((response) => {
    log({ event: 'extension_ui_response_received', method, id: response.id, response });
    return transform(response);
  });

  if (trigger.includes('TRIGGER_INTERACTION_CONFIRM')) {
    const result = await uiRequestFor('confirm', { title: 'Allow tool?', message: 'Run a dangerous command?', ...uiTimeout }, (r) => (r.cancelled ? 'cancelled' : r.confirmed ? 'allowed' : 'denied'));
    uiAnswerText = `decision:${result}`;
  } else if (trigger.includes('TRIGGER_INTERACTION_SELECT')) {
    const result = await uiRequestFor('select', { title: 'Choose one', options: ['Alpha', 'Beta'], ...uiTimeout }, (r) => (r.cancelled ? 'cancelled' : String(r.value)));
    uiAnswerText = `selected:${result}`;
  } else if (trigger.includes('TRIGGER_INTERACTION_INPUT')) {
    const result = await uiRequestFor('input', { title: 'Your name', placeholder: 'type here', ...uiTimeout }, (r) => (r.cancelled ? 'cancelled' : String(r.value)));
    uiAnswerText = `input:${result}`;
  } else if (trigger.includes('TRIGGER_INTERACTION_EDITOR')) {
    const result = await uiRequestFor('editor', { title: 'Edit notes', prefill: 'initial', ...uiTimeout }, (r) => (r.cancelled ? 'cancelled' : String(r.value)));
    uiAnswerText = `edited:${result}`;
  }
  if (state.abortRequested) return finishAborted();

  const thinkingText = 'Thinking...';
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_start', contentIndex: 0 } });
  await delay(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_delta', contentIndex: 0, delta: thinkingText } });
  await delay(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_end', contentIndex: 0, content: thinkingText } });
  await delay(STEP_MS);
  if (state.abortRequested) return finishAborted();

  const text1 = uiAnswerText.length > 0 ? `Echo: ${uiAnswerText}` : 'Hello ';
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_start', contentIndex: 1 } });
  await delay(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_delta', contentIndex: 1, delta: text1 } });
  await delay(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_end', contentIndex: 1, content: text1 } });
  await delay(STEP_MS);
  if (state.abortRequested) return finishAborted();

  const argsText = '{"command":"ls -la"}';
  emit({
    type: 'message_update',
    usage: {},
    assistantMessageEvent: { type: 'toolcall_start', contentIndex: 2, id: 'call_1', toolName: 'bash' },
  });
  await delay(STEP_MS);
  emit({
    type: 'message_update',
    usage: {},
    assistantMessageEvent: { type: 'toolcall_delta', contentIndex: 2, delta: argsText },
  });
  await delay(STEP_MS);
  emit({
    type: 'message_update',
    usage: {},
    assistantMessageEvent: {
      type: 'toolcall_end',
      contentIndex: 2,
      toolCall: { id: 'call_1', name: 'bash', arguments: { command: 'ls -la' } },
    },
  });
  await delay(STEP_MS);

  const firstAssistant = {
    role: 'assistant',
    content: [
      { type: 'thinking', thinking: thinkingText },
      { type: 'text', text: text1 },
      { type: 'toolCall', id: 'call_1', name: 'bash', arguments: { command: 'ls -la' } },
    ],
    api: 'stub',
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'toolUse',
    timestamp: Date.now(),
  };
  emit({ type: 'message_end', message: firstAssistant });
  emit({ type: 'turn_end', message: firstAssistant, toolResults: [] });
  await delay(STEP_MS);
  if (state.abortRequested) return finishAborted();

  emit({
    type: 'tool_execution_start',
    toolCallId: 'call_1',
    toolName: 'bash',
    args: { command: 'ls -la' },
  });
  await delay(STEP_MS);
  emit({
    type: 'tool_execution_update',
    toolCallId: 'call_1',
    toolName: 'bash',
    args: { command: 'ls -la' },
    partialResult: { content: [{ type: 'text', text: 'file1\n' }], details: {} },
  });
  await delay(STEP_MS);
  emit({
    type: 'tool_execution_update',
    toolCallId: 'call_1',
    toolName: 'bash',
    args: { command: 'ls -la' },
    partialResult: { content: [{ type: 'text', text: 'file1\nfile2\n' }], details: {} },
  });
  await delay(STEP_MS);
  const toolOutput = 'file1\nfile2\n';
  const toolResult = {
    role: 'toolResult',
    toolCallId: 'call_1',
    toolName: 'bash',
    content: [{ type: 'text', text: toolOutput }],
    isError: false,
    timestamp: Date.now(),
  };
  emit({
    type: 'tool_execution_end',
    toolCallId: 'call_1',
    toolName: 'bash',
    result: { content: [{ type: 'text', text: toolOutput }], details: {} },
    isError: false,
    durationMs: 3,
  });
  emit({ type: 'message_start', message: toolResult });
  emit({ type: 'message_end', message: toolResult });
  await delay(STEP_MS);
  if (state.abortRequested) return finishAborted();

  // Steering is delivered after the current turn's tool calls, before the
  // next LLM call.
  await deliverQueued('steering');
  if (state.abortRequested) return finishAborted();

  const secondPending = {
    role: 'assistant',
    content: [],
    api: 'stub',
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'pending',
    timestamp: Date.now(),
  };
  emit({ type: 'turn_start' });
  emit({ type: 'message_start', message: secondPending });
  await delay(STEP_MS);
  const finalText = 'Done.';
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_start', contentIndex: 0 } });
  await delay(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_delta', contentIndex: 0, delta: finalText } });
  await delay(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_end', contentIndex: 0, content: finalText } });
  await delay(STEP_MS);
  const finalAssistant = {
    role: 'assistant',
    content: [{ type: 'text', text: finalText }],
    api: 'stub',
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'stop',
    timestamp: Date.now(),
  };
  emit({ type: 'message_end', message: finalAssistant });
  emit({ type: 'turn_end', message: finalAssistant, toolResults: [] });

  // A follow-up is delivered when the agent would otherwise stop; the Pi run
  // continues with one more assistant response before settling.
  const followedUp = await deliverQueued('followUp');
  if (followedUp) {
    const followAssistant = {
      role: 'assistant',
      content: [{ type: 'text', text: 'Followed up.' }],
      api: 'stub',
      provider: state.model?.provider ?? 'stub',
      model: state.model?.id ?? 'stub-model',
      stopReason: 'stop',
      timestamp: Date.now(),
    };
    emit({ type: 'turn_start' });
    emit({ type: 'message_start', message: { ...followAssistant, content: [], stopReason: 'pending' } });
    await delay(STEP_MS);
    if (state.abortRequested) return finishAborted();
    emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_start', contentIndex: 0 } });
    await delay(STEP_MS);
    emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_delta', contentIndex: 0, delta: 'Followed up.' } });
    await delay(STEP_MS);
    emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_end', contentIndex: 0, content: 'Followed up.' } });
    await delay(STEP_MS);
    emit({ type: 'message_end', message: followAssistant });
    emit({ type: 'turn_end', message: followAssistant, toolResults: [] });
  }
  emit({ type: 'agent_end', messages: [finalAssistant], willRetry: false });
  emit({ type: 'agent_settled', aborted: false });
  appendSessionEntries([
    { type: 'message', message: userMessage },
    { type: 'message', message: firstAssistant },
    { type: 'message', message: toolResult },
    { type: 'message', message: finalAssistant },
  ]);
  log({ event: 'run_end', kind: 'completed', sessionId: state.sessionId });
  void startedAt;
}

function finishAborted() {
  emit({ type: 'agent_end', messages: [], willRetry: false });
  emit({ type: 'agent_settled', aborted: true });
  log({ event: 'run_end', kind: 'aborted', sessionId: state.sessionId });
}

async function holdRun(prompt, command) {
  emit({ type: 'agent_start' });
  emit({ type: 'turn_start' });
  const userMessage = userMessageRecord(prompt.message ?? '', Array.isArray(command.images) ? command.images : []);
  emit({ type: 'message_start', message: userMessage });
  emit({ type: 'message_end', message: userMessage });
  log({ event: 'run_held', sessionId: state.sessionId });
  const deadline = Date.now() + HOLD_MS;
  while (!state.abortRequested && Date.now() < deadline) {
    await sleep(10);
  }
  appendSessionEntries([{ type: 'message', message: userMessage }]);
  finishAborted();
}

async function handlePrompt(command) {
  const prompt = { message: typeof command.message === 'string' ? command.message : '' };
  if (
    state.activeRun !== null &&
    (command.streamingBehavior === 'steer' || command.streamingBehavior === 'followUp') &&
    !prompt.message.includes('TRIGGER_STARTED')
  ) {
    log({
      event: 'command',
      command: 'prompt',
      id: command.id,
      message: prompt.message,
      messageLength: prompt.message.length,
      imageCount: Array.isArray(command.images) ? command.images.length : 0,
      images: Array.isArray(command.images)
        ? command.images.map((image) => ({ mimeType: image.mimeType, dataLength: typeof image.data === 'string' ? image.data.length : 0 }))
        : [],
      streamingBehavior: command.streamingBehavior,
      sessionId: state.sessionId,
    });
    if (prompt.message.includes('TRIGGER_HANDLED')) {
      respond(command.id, 'prompt', { disposition: 'handled' });
      return;
    }
    enqueueQueued(prompt.message, Array.isArray(command.images) ? command.images : [], command.streamingBehavior);
    respond(command.id, 'prompt', { disposition: 'queued' });
    return;
  }
  if (state.activeRun !== null && prompt.message.includes('TRIGGER_STARTED') && command.streamingBehavior) {
    // Simulate the race where Pi's run ended between the host's busy check
    // and this prompt: let the old run settle, then start a fresh run.
    const prior = state.activeRun;
    try {
      await prior.promise;
    } catch {
      // ignore
    }
    while (state.activeRun !== null) await sleep(2);
  }
  if (state.activeRun !== null) {
    respondError(command.id, 'prompt', 'Agent is already processing. Specify streamingBehavior.');
    return;
  }
  log({
    event: 'command',
    command: 'prompt',
    id: command.id,
    message: prompt.message,
    messageLength: prompt.message.length,
    imageCount: Array.isArray(command.images) ? command.images.length : 0,
    images: Array.isArray(command.images)
      ? command.images.map((image) => ({ mimeType: image.mimeType, dataLength: typeof image.data === 'string' ? image.data.length : 0 }))
      : [],
    streamingBehavior: command.streamingBehavior,
    sessionId: state.sessionId,
  });
  state.abortRequested = false;
  let settle;
  const runPromise = (async () => {
    if (prompt.message.includes('TRIGGER_HOLD')) {
      await holdRun(prompt, command);
    } else {
      await defaultRun(prompt, command);
    }
  })();
  state.activeRun = { promise: runPromise, settle };
  // The prompt response is emitted after preflight acceptance, before events.
  respond(command.id, 'prompt', { disposition: 'started' });
  try {
    await runPromise;
  } finally {
    state.activeRun = null;
    state.abortRequested = false;
  }
}

async function handleCommand(command) {
  const type = command.type;
  switch (type) {
    case 'get_state':
      log({ event: 'command', command: 'get_state', id: command.id, sessionId: state.sessionId });
      respond(command.id, 'get_state', {
        model: state.model,
        thinkingLevel: state.thinkingLevel,
        isStreaming: state.activeRun !== null,
        isCompacting: false,
        steeringMode: 'one-at-a-time',
        followUpMode: 'one-at-a-time',
        sessionFile: state.sessionFile,
        sessionId: state.sessionId,
        sessionName: state.sessionName,
        autoCompactionEnabled: true,
        messageCount: 0,
        pendingMessageCount: state.queue.steering.length + state.queue.followUp.length,
      });
      return;
    case 'get_available_models':
      log({ event: 'command', command: 'get_available_models', id: command.id });
      respond(command.id, 'get_available_models', { models });
      return;
    case 'get_available_thinking_levels':
      log({ event: 'command', command: 'get_available_thinking_levels', id: command.id });
      respond(command.id, 'get_available_thinking_levels', { levels: supportedThinkingLevelsForModel(state.model) });
      return;
    case 'get_messages':
      log({ event: 'command', command: 'get_messages', id: command.id });
      respond(command.id, 'get_messages', { messages: [] });
      return;
    case 'get_commands':
      log({ event: 'command', command: 'get_commands', id: command.id, sessionId: state.sessionId, probe: state.probe });
      if (COMMANDS_ERROR) {
        respondError(command.id, 'get_commands', COMMANDS_ERROR);
        return;
      }
      respond(command.id, 'get_commands', { commands: COMMANDS });
      return;
    case 'compact':
      log({ event: 'command', command: 'compact', id: command.id, sessionId: state.sessionId, customInstructions: command.customInstructions });
      if (COMPACT_ERROR) {
        respondError(command.id, 'compact', COMPACT_ERROR);
        return;
      }
      respond(command.id, 'compact', COMPACT_RESULT);
      return;
    case 'prompt':
      void handlePrompt(command).catch((error) => {
        respondError(command.id, 'prompt', error?.message ?? String(error));
      });
      return;
    case 'abort': {
      log({ event: 'command', command: 'abort', id: command.id, sessionId: state.sessionId });
      state.abortRequested = true;
      if (state.activeRun) {
        try {
          await state.activeRun.promise;
        } catch {
          // ignore
        }
      }
      respond(command.id, 'abort', undefined);
      return;
    }
    case 'clear_queue': {
      log({ event: 'command', command: 'clear_queue', id: command.id, sessionId: state.sessionId });
      const steering = state.queue.steering.map((entry) => entry.text);
      const followUp = state.queue.followUp.map((entry) => entry.text);
      state.queue.steering = [];
      state.queue.followUp = [];
      queueUpdate();
      respond(command.id, 'clear_queue', { steering, followUp });
      return;
    }
    case 'set_model': {
      log({ event: 'command', command: 'set_model', id: command.id, provider: command.provider, modelId: command.modelId });
      const found = Array.isArray(models)
        ? models.find((model) => model.id === command.modelId && (!command.provider || model.provider === command.provider))
        : null;
      if (!found) {
        respondError(command.id, 'set_model', `Model not found: ${command.provider ?? ''}/${command.modelId ?? ''}`);
        return;
      }
      state.model = { ...found };
      // Pi's setModel picks the target model's new-chat default (per-model
      // setting, else the settings/current default), clamped to that model.
      state.thinkingLevel = thinkingLevelForModelSwitch(found, state.thinkingLevel);
      respond(command.id, 'set_model', state.model);
      return;
    }
    case 'set_thinking_level': {
      log({ event: 'command', command: 'set_thinking_level', id: command.id, level: command.level });
      const available = supportedThinkingLevelsForModel(state.model);
      const effective = clampThinkingLevel(command.level, available);
      state.thinkingLevel = effective;
      emit({ type: 'thinking_level_changed', level: effective });
      respond(command.id, 'set_thinking_level', undefined);
      return;
    }
    case 'set_session_name': {
      log({ event: 'command', command: 'set_session_name', id: command.id, name: command.name });
      appendSessionInfo(command.name);
      emit({ type: 'session_info_changed', name: command.name });
      respond(command.id, 'set_session_name', undefined);
      return;
    }
    case 'extension_ui_response': {
      log({ event: 'extension_ui_response', response: command });
      const pending = state.pendingUi.get(command.id);
      if (pending) {
        state.pendingUi.delete(command.id);
        pending(command);
      }
      return;
    }
    default:
      log({ event: 'command', command: type, id: command.id });
      respondError(command.id, type, `Unsupported stub command: ${type}`);
  }
}

// --------------------------------------------------------------- stdin loop

const decoder = new StringDecoder('utf8');
let buffer = '';
process.stdin.on('data', (chunk) => {
  buffer += decoder.write(chunk);
  let index = buffer.indexOf('\n');
  while (index !== -1) {
    let line = buffer.slice(0, index);
    buffer = buffer.slice(index + 1);
    if (line.endsWith('\r')) line = line.slice(0, -1);
    if (line.trim().length > 0) {
      let record;
      try {
        record = JSON.parse(line);
      } catch {
        respondError(undefined, 'parse', 'Failed to parse command');
        record = null;
      }
      if (record && typeof record === 'object') {
        if (record.type === 'extension_ui_response') {
          void handleCommand(record);
        } else {
          void handleCommand(record).catch((error) => {
            respondError(record.id, record.type, error?.message ?? String(error));
          });
        }
      }
    }
    index = buffer.indexOf('\n');
  }
});
process.stdin.on('end', () => {
  process.exit(0);
});
process.stdin.on('error', () => {
  process.exit(0);
});
