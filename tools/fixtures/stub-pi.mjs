#!/usr/bin/env node
/**
 * Stub `pi --mode rpc` child used only by the cross-host conformance suite.
 *
 * Speaks the Pi RPC JSONL contract that hosts/pi drives: command responses on
 * stdout and unsolicited events between them. It never loads a model, never
 * opens a socket and never touches a real Pi configuration or session store;
 * session files are written only below the explicitly passed `--session-dir`
 * (or `--session`) in the test's temporary directory.
 *
 * Prompt text triggers:
 *   HOLD    -> starts a run that stays active until an `abort` command
 *   CONFIRM -> asks an `extension_ui_request` confirm dialog, then answers
 *   ERROR   -> ends the run with a failed assistant message
 *   default -> streams thinking, text, a bash tool call and a closing answer
 *
 * Environment:
 *   STUB_PI_MODELS / STUB_PI_THINKING / STUB_PI_STATE_MODEL  catalogs (JSON)
 *   STUB_PI_STEP_MS    delay between streamed events (default 3)
 *   STUB_PI_PREFILL_MS delay between the assistant message_start and first output (default 0)
 *   STUB_PI_HOLD_MS    safety timeout for HOLD runs (default 30000)
 */

import { appendFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import { StringDecoder } from 'node:string_decoder';
import path from 'node:path';

const argv = process.argv.slice(2);

function argValue(name) {
  const index = argv.indexOf(name);
  if (index !== -1 && index + 1 < argv.length) return argv[index + 1];
  const prefixed = argv.find((arg) => arg.startsWith(`${name}=`));
  return prefixed ? prefixed.slice(name.length + 1) : undefined;
}

function readJsonEnv(name, fallback) {
  try {
    const raw = process.env[name];
    if (!raw) return fallback;
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const STEP_MS = Number.isInteger(Number(process.env.STUB_PI_STEP_MS)) && process.env.STUB_PI_STEP_MS !== undefined
  ? Number(process.env.STUB_PI_STEP_MS)
  : 3;
const PREFILL_MS = Number.isInteger(Number(process.env.STUB_PI_PREFILL_MS)) && process.env.STUB_PI_PREFILL_MS !== undefined
  ? Number(process.env.STUB_PI_PREFILL_MS)
  : 0;
const HOLD_MS = Number.isInteger(Number(process.env.STUB_PI_HOLD_MS)) && process.env.STUB_PI_HOLD_MS !== undefined
  ? Number(process.env.STUB_PI_HOLD_MS)
  : 30_000;
/** Pi `compact` RPC outcome: a CompactionResult JSON value or an error message. */
const COMPACT_ERROR = typeof process.env.STUB_PI_COMPACT_ERROR === 'string' ? process.env.STUB_PI_COMPACT_ERROR : '';
const COMPACT_RESULT = readJsonEnv('STUB_PI_COMPACT_RESULT', {
  summary: 'Compacted the session context.',
  firstKeptEntryId: 'entry_compacted',
  tokensBefore: 1200,
  estimatedTokensAfter: 300,
});
const COMMANDS = readJsonEnv('STUB_PI_COMMANDS', [
  {
    name: 'fix-tests',
    description: 'Fix failing tests',
    source: 'prompt',
    sourceInfo: { path: '/home/me/.pi/agent/prompts/fix-tests.md', source: 'local', scope: 'project', origin: 'top-level' },
  },
  {
    name: 'deploy',
    description: 'Deploy the app',
    source: 'extension',
    sourceInfo: { path: '/home/me/.pi/agent/extensions/deploy.ts', source: 'local', scope: 'user', origin: 'top-level' },
  },
  {
    name: 'skill:pdf-tools',
    description: 'Extract text from PDFs',
    source: 'skill',
    sourceInfo: { path: '/home/me/.pi/agent/skills/pdf-tools/SKILL.md', source: 'auto', scope: 'user', origin: 'top-level' },
  },
]);

const models = readJsonEnv('STUB_PI_MODELS', [
  { id: 'stub-model', name: 'Stub Model', provider: 'stub', reasoning: true, input: ['text', 'image'] },
  { id: 'stub-fast', name: 'Stub Fast', provider: 'stub', reasoning: false, input: ['text'] },
]);
const thinkingLevels = readJsonEnv('STUB_PI_THINKING', ['off', 'low', 'medium', 'high']);
const stateModel = readJsonEnv('STUB_PI_STATE_MODEL', models[0] ?? null);

const noSession = argv.includes('--no-session');
const sessionDir = argValue('--session-dir') ?? null;
let sessionFile = argValue('--session') ?? null;
let sessionId = argValue('--session-id') ?? null;
let sessionName = argValue('--name') ?? null;
const cwd = process.cwd();

function randomId() {
  return randomBytes(6).toString('hex');
}

function readSessionFile(filePath) {
  const result = { header: null, entries: [], lastId: null, name: undefined };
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
      if (!result.header && record.type === 'session') {
        result.header = record;
        continue;
      }
      if (typeof record.id === 'string') result.lastId = record.id;
      if (record.type === 'session_info' && typeof record.name === 'string') result.name = record.name;
      result.entries.push(record);
    }
  } catch {
    // no existing file yet
  }
  return result;
}

let lastEntryId = null;
let header = null;
let wroteHeader = false;

if (!noSession) {
  if (sessionFile) {
    const existing = readSessionFile(sessionFile);
    header = existing.header ?? { type: 'session', version: 3, id: sessionId ?? randomId(), timestamp: new Date().toISOString(), cwd };
    sessionId = header.id;
    lastEntryId = existing.lastId;
    sessionName = sessionName ?? existing.name;
    wroteHeader = existing.header !== null;
  } else {
    sessionId = sessionId ?? randomId();
    if (sessionDir) {
      sessionFile = path.join(sessionDir, `${new Date().toISOString().replace(/[:.]/g, '-')}_${sessionId}.jsonl`);
    }
    header = { type: 'session', version: 3, id: sessionId, timestamp: new Date().toISOString(), cwd };
  }
} else {
  sessionId = 'stub-probe';
}

function ensureDir(dir) {
  if (dir) mkdirSync(dir, { recursive: true });
}

function appendEntries(fieldsList) {
  if (noSession || !sessionFile) return;
  ensureDir(path.dirname(sessionFile));
  const lines = [];
  if (!wroteHeader) {
    lines.push(JSON.stringify(header));
    if (sessionName) {
      lastEntryId = randomId();
      lines.push(JSON.stringify({ type: 'session_info', id: lastEntryId, parentId: null, timestamp: new Date().toISOString(), name: sessionName }));
    }
    wroteHeader = true;
  } else if (!existsSync(sessionFile)) {
    lines.push(JSON.stringify(header));
    wroteHeader = true;
  }
  for (const fields of fieldsList) {
    const id = randomId();
    lines.push(JSON.stringify({ ...fields, id, parentId: lastEntryId, timestamp: new Date().toISOString() }));
    lastEntryId = id;
  }
  appendFileSync(sessionFile, `${lines.join('\n')}\n`, 'utf8');
}

function appendSessionInfo(name) {
  sessionName = name;
  if (noSession || !sessionFile) return;
  appendEntries([{ type: 'session_info', name }]);
}

// ------------------------------------------------------------- RPC plumbing

const state = {
  model: stateModel ? { ...stateModel } : null,
  thinking: 'low',
  activeRun: null,
  abortRequested: false,
  queue: { steering: [], followUp: [] },
  pendingUi: new Map(),
  uiCounter: 0,
};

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

function userMessage(text, images = []) {
  const content = [{ type: 'text', text }];
  for (const image of images) content.push({ type: 'image', data: image.data, mimeType: image.mimeType });
  return { role: 'user', content, timestamp: Date.now() };
}

function queueUpdate() {
  emit({
    type: 'queue_update',
    steering: state.queue.steering.map((entry) => entry.text),
    followUp: state.queue.followUp.map((entry) => entry.text),
  });
}

function enqueueQueued(text, images, behavior) {
  const entry = { text, message: userMessage(text, images) };
  if (behavior === 'steer') state.queue.steering.push(entry);
  else state.queue.followUp.push(entry);
  queueUpdate();
}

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

function finishAborted() {
  emit({ type: 'agent_end', messages: [], willRetry: false });
  emit({ type: 'agent_settled', aborted: true });
}

// -------------------------------------------------------------------- runs

async function holdRun(userMessageRecord) {
  emit({ type: 'agent_start' });
  emit({ type: 'turn_start' });
  emit({ type: 'message_start', message: userMessageRecord });
  emit({ type: 'message_end', message: userMessageRecord });
  await waitForAbortOr(HOLD_MS);
  appendEntries([{ type: 'message', message: userMessageRecord }]);
  finishAborted();
}

async function confirmRun(userMessageRecord) {
  emit({ type: 'agent_start' });
  emit({ type: 'turn_start' });
  emit({ type: 'message_start', message: userMessageRecord });
  emit({ type: 'message_end', message: userMessageRecord });
  const response = await uiRequest('confirm', { title: 'Allow command?', message: 'Run a dangerous command?' });
  if (state.abortRequested) return finishAborted();
  const decision = response.cancelled ? 'cancelled' : response.confirmed ? 'allowed' : 'denied';
  const thinkingText = 'Waiting for the dialog.';
  emit({ type: 'message_start', message: { role: 'assistant', content: [], provider: state.model?.provider ?? 'stub', model: state.model?.id ?? 'stub-model', stopReason: 'pending', timestamp: Date.now() } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_start', contentIndex: 0 } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_delta', contentIndex: 0, delta: thinkingText } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_end', contentIndex: 0, content: thinkingText } });
  if (state.abortRequested) return finishAborted();
  const text = `Echo: decision:${decision}`;
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_start', contentIndex: 1 } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_delta', contentIndex: 1, delta: text } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_end', contentIndex: 1, content: text } });
  const assistant = {
    role: 'assistant',
    content: [{ type: 'thinking', thinking: thinkingText }, { type: 'text', text }],
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'stop',
    timestamp: Date.now(),
  };
  emit({ type: 'message_end', message: assistant });
  emit({ type: 'turn_end', message: assistant, toolResults: [] });
  appendEntries([{ type: 'message', message: userMessageRecord }, { type: 'message', message: assistant }]);
  emit({ type: 'agent_end', messages: [assistant], willRetry: false });
  emit({ type: 'agent_settled', aborted: false });
}

async function errorRun(userMessageRecord) {
  emit({ type: 'agent_start' });
  emit({ type: 'turn_start' });
  emit({ type: 'message_start', message: userMessageRecord });
  emit({ type: 'message_end', message: userMessageRecord });
  await sleep(STEP_MS);
  const failed = {
    role: 'assistant',
    content: [],
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'error',
    errorMessage: 'Simulated provider failure.',
    timestamp: Date.now(),
  };
  emit({ type: 'message_start', message: { ...failed, stopReason: 'pending' } });
  emit({ type: 'message_end', message: failed });
  emit({ type: 'turn_end', message: failed, toolResults: [] });
  appendEntries([{ type: 'message', message: userMessageRecord }, { type: 'message', message: failed }]);
  emit({ type: 'agent_end', messages: [failed], willRetry: false });
  emit({ type: 'agent_settled', aborted: false });
}

async function defaultRun(userMessageRecord) {
  emit({ type: 'agent_start' });
  emit({ type: 'turn_start' });
  emit({ type: 'message_start', message: userMessageRecord });
  emit({ type: 'message_end', message: userMessageRecord });
  await sleep(STEP_MS);
  if (state.abortRequested) return finishAborted();
  const firstAssistant = {
    role: 'assistant',
    content: [
      { type: 'thinking', thinking: 'Thinking...' },
      { type: 'text', text: 'Hello ' },
      { type: 'toolCall', id: 'call_1', name: 'bash', arguments: { command: 'ls -la' } },
    ],
    provider: state.model?.provider ?? 'stub',
    model: state.model?.id ?? 'stub-model',
    stopReason: 'toolUse',
    timestamp: Date.now(),
  };
  emit({ type: 'message_start', message: { role: 'assistant', content: [], provider: firstAssistant.provider, model: firstAssistant.model, stopReason: 'pending', timestamp: Date.now() } });
  // The provider stream started (Sent); a long prefill delays the first output (Read).
  await sleep(PREFILL_MS);
  if (state.abortRequested) return finishAborted();
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_start', contentIndex: 0 } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_delta', contentIndex: 0, delta: 'Thinking...' } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'thinking_end', contentIndex: 0, content: 'Thinking...' } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_start', contentIndex: 1 } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_delta', contentIndex: 1, delta: 'Hello ' } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_end', contentIndex: 1, content: 'Hello ' } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'toolcall_start', contentIndex: 2 } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'toolcall_delta', contentIndex: 2, delta: '{"command":"ls -la"}' } });
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'toolcall_end', contentIndex: 2, toolCall: { id: 'call_1', name: 'bash', arguments: { command: 'ls -la' } } } });
  await sleep(STEP_MS);
  if (state.abortRequested) return finishAborted();
  emit({ type: 'message_end', message: firstAssistant });
  emit({ type: 'turn_end', message: firstAssistant, toolResults: [] });
  await sleep(STEP_MS);
  emit({ type: 'tool_execution_start', toolCallId: 'call_1', toolName: 'bash', args: { command: 'ls -la' } });
  await sleep(STEP_MS);
  emit({ type: 'tool_execution_update', toolCallId: 'call_1', toolName: 'bash', args: { command: 'ls -la' }, partialResult: { content: [{ type: 'text', text: 'file1\n' }], details: {} } });
  await sleep(STEP_MS);
  emit({ type: 'tool_execution_update', toolCallId: 'call_1', toolName: 'bash', args: { command: 'ls -la' }, partialResult: { content: [{ type: 'text', text: 'file1\nfile2\n' }], details: {} } });
  await sleep(STEP_MS);
  const toolOutput = 'file1\nfile2\n';
  const toolResult = { role: 'toolResult', toolCallId: 'call_1', toolName: 'bash', content: [{ type: 'text', text: toolOutput }], isError: false, timestamp: Date.now() };
  emit({ type: 'tool_execution_end', toolCallId: 'call_1', toolName: 'bash', result: { content: [{ type: 'text', text: toolOutput }], details: {} }, isError: false, durationMs: 3 });
  emit({ type: 'message_start', message: toolResult });
  emit({ type: 'message_end', message: toolResult });
  await sleep(STEP_MS);
  if (state.abortRequested) return finishAborted();
  // Steering is delivered after the current turn's tool calls, before the
  // next LLM call.
  await deliverQueued('steering');
  if (state.abortRequested) return finishAborted();
  const finalText = 'Done.';
  const finalAssistant = { role: 'assistant', content: [{ type: 'text', text: finalText }], provider: firstAssistant.provider, model: firstAssistant.model, stopReason: 'stop', timestamp: Date.now() };
  emit({ type: 'turn_start' });
  emit({ type: 'message_start', message: { ...finalAssistant, content: [], stopReason: 'pending' } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_start', contentIndex: 0 } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_delta', contentIndex: 0, delta: finalText } });
  await sleep(STEP_MS);
  emit({ type: 'message_update', usage: {}, assistantMessageEvent: { type: 'text_end', contentIndex: 0, content: finalText } });
  await sleep(STEP_MS);
  emit({ type: 'message_end', message: finalAssistant });
  emit({ type: 'turn_end', message: finalAssistant, toolResults: [] });
  // Follow-ups are delivered when the agent would otherwise stop.
  await deliverQueued('followUp');
  appendEntries([
    { type: 'message', message: userMessageRecord },
    { type: 'message', message: firstAssistant },
    { type: 'message', message: toolResult },
    { type: 'message', message: finalAssistant },
  ]);
  emit({ type: 'agent_end', messages: [finalAssistant], willRetry: false });
  emit({ type: 'agent_settled', aborted: false });
}

async function handlePrompt(command) {
  const text = typeof command.message === 'string' ? command.message : '';
  const images = Array.isArray(command.images) ? command.images : [];
  if (state.activeRun !== null) {
    if (command.streamingBehavior === 'steer' || command.streamingBehavior === 'followUp') {
      enqueueQueued(text, images, command.streamingBehavior);
      respond(command.id, 'prompt', { disposition: 'queued' });
      return;
    }
    respondError(command.id, 'prompt', 'Agent is already processing. Specify streamingBehavior.');
    return;
  }
  const userMessageRecord = userMessage(text, images);
  state.abortRequested = false;
  // Respond before any event so the host correlates the prompt and buffers events.
  respond(command.id, 'prompt', { disposition: 'started' });
  const run = text.includes('HOLD')
    ? holdRun(userMessageRecord)
    : text.includes('CONFIRM')
      ? confirmRun(userMessageRecord)
      : text.includes('ERROR')
        ? errorRun(userMessageRecord)
        : defaultRun(userMessageRecord);
  state.activeRun = run;
  try {
    await run;
  } finally {
    state.activeRun = null;
    state.abortRequested = false;
  }
}

async function handleCommand(command) {
  const type = command.type;
  switch (type) {
    case 'get_state':
      respond(command.id, 'get_state', {
        model: state.model,
        thinkingLevel: state.thinking,
        isStreaming: state.activeRun !== null,
        isCompacting: false,
        steeringMode: 'one-at-a-time',
        followUpMode: 'one-at-a-time',
        sessionFile: noSession ? null : sessionFile,
        sessionId,
        sessionName,
        autoCompactionEnabled: true,
        messageCount: 0,
        pendingMessageCount: state.queue.steering.length + state.queue.followUp.length,
      });
      return;
    case 'get_available_models':
      respond(command.id, 'get_available_models', { models });
      return;
    case 'get_available_thinking_levels':
      respond(command.id, 'get_available_thinking_levels', { levels: thinkingLevels });
      return;
    case 'get_messages':
      respond(command.id, 'get_messages', { messages: [] });
      return;
    case 'get_commands':
      respond(command.id, 'get_commands', { commands: COMMANDS });
      return;
    case 'compact':
      if (COMPACT_ERROR) {
        respondError(command.id, 'compact', COMPACT_ERROR);
        return;
      }
      respond(command.id, 'compact', COMPACT_RESULT);
      return;
    case 'prompt':
      void handlePrompt(command);
      return;
    case 'abort': {
      state.abortRequested = true;
      if (state.activeRun) {
        try {
          await state.activeRun;
        } catch {
          // ignore
        }
      }
      respond(command.id, 'abort', {});
      return;
    }
    case 'clear_queue': {
      const steering = state.queue.steering.map((entry) => entry.text);
      const followUp = state.queue.followUp.map((entry) => entry.text);
      state.queue.steering = [];
      state.queue.followUp = [];
      queueUpdate();
      respond(command.id, 'clear_queue', { steering, followUp });
      return;
    }
    case 'set_model': {
      const found = models.find((model) => model.id === command.modelId && (!command.provider || model.provider === command.provider));
      if (!found) {
        respondError(command.id, 'set_model', `Model not found: ${command.provider ?? ''}/${command.modelId ?? ''}`);
        return;
      }
      state.model = { ...found };
      respond(command.id, 'set_model', state.model);
      return;
    }
    case 'set_thinking_level': {
      if (!thinkingLevels.includes(command.level)) {
        respondError(command.id, 'set_thinking_level', `Thinking level not supported: ${command.level}`);
        return;
      }
      state.thinking = command.level;
      emit({ type: 'thinking_level_changed', level: command.level });
      respond(command.id, 'set_thinking_level', {});
      return;
    }
    case 'set_session_name': {
      appendSessionInfo(String(command.name ?? ''));
      emit({ type: 'session_info_changed', name: String(command.name ?? '') });
      respond(command.id, 'set_session_name', {});
      return;
    }
    case 'extension_ui_response': {
      const pending = state.pendingUi.get(command.id);
      if (pending) {
        state.pendingUi.delete(command.id);
        pending(command);
      }
      return;
    }
    default:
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
        record = null;
      }
      if (record && typeof record === 'object') {
        void handleCommand(record).catch((error) => {
          respondError(record.id, record.type ?? 'command', error?.message ?? String(error));
        });
      }
    }
    index = buffer.indexOf('\n');
  }
});
process.stdin.on('end', () => process.exit(0));
process.stdin.on('error', () => process.exit(0));
