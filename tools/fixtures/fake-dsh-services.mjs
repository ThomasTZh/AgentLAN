/**
 * Independent fake DshServices for the cross-host conformance suite.
 *
 * Implements the documented DshServices seam (hosts/dsh/README.md) over an
 * in-memory session store and a real temporary workspace tree. The real
 * hosts/dsh adapter runs on top of it and is reached only through HTTP and
 * WebSocket by the conformance tests.
 *
 * The fixture is intentionally independent from hosts/dsh/test-support: a fake
 * written against the seam (not the host's own test helper) checks the host
 * where a shared helper could mask a wiring defect.
 *
 * Scripted prompt markers (prefix of the prompt text):
 *   "[hold]"  -> starts a turn and leaves it running until finishHeld()/cancel()
 *   "[error]" -> starts a turn and ends it with an error reason
 *   default   -> streaming frames + thinking + assistant text + tool call/result + completed turn
 */

import { createHash, randomBytes } from 'node:crypto';
import { mkdir, mkdtemp, readdir, realpath, rm, stat, symlink } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { HostError } from '../../hosts/shared/src/index.js';

export { encodeDshModelId, decodeDshModelId } from '../../hosts/dsh/src/index.js';

const BASE_TIME = 1_700_000_000_000;

const MODEL_CATALOG = Object.freeze({
  default: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' },
  groups: [
    {
      id: 'deepseek-official',
      name: 'DeepSeek',
      models: [
        {
          id: 'deepseek-flash',
          name: 'DeepSeek Flash',
          reasoning: {
            efforts: [
              { id: 'off', name: 'Off' },
              { id: 'low', name: 'Low' },
              { id: 'high', name: 'High' },
              { id: 'max', name: 'Max' },
            ],
            defaultEffort: 'low',
          },
        },
        {
          id: 'deepseek-pro',
          name: 'DeepSeek Pro',
          reasoning: {
            efforts: [
              { id: 'off', name: 'Off' },
              { id: 'low', name: 'Low' },
              { id: 'max', name: 'Max' },
            ],
          },
        },
        {
          id: 'deepseek-chat',
          name: 'DeepSeek Chat',
        },
      ],
    },
  ],
});

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function cloneCatalog(catalog = MODEL_CATALOG) {
  return JSON.parse(JSON.stringify(catalog));
}

function textParts(content) {
  return (Array.isArray(content) ? content : [])
    .filter((part) => part && part.type === 'text' && typeof part.text === 'string')
    .map((part) => part.text)
    .join('');
}

function sha256(data) {
  return createHash('sha256').update(data).digest('hex');
}

export async function createFakeDshServices({ keep = false } = {}) {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-conformance-dsh-'));
  const home = root;
  const projectA = path.join(root, 'proj-a');
  const projectB = path.join(root, 'proj-b');
  const hidden = path.join(root, '.hidden');
  const outside = await mkdtemp(path.join(os.tmpdir(), 'agentlan-conformance-outside-'));
  await mkdir(path.join(projectA, 'docs'), { recursive: true });
  await mkdir(path.join(projectA, 'nested', 'deeper'), { recursive: true });
  await mkdir(projectB, { recursive: true });
  await mkdir(hidden, { recursive: true });
  await mkdir(path.join(outside, 'secret'), { recursive: true });
  await symlink(path.join(outside, 'secret'), path.join(root, 'escape-link')).catch(() => {});

  const sessions = new Map();
  const workspaces = new Map();
  const subscribers = new Set();
  const interactionHandlers = new Set();
  let modelCatalog = cloneCatalog();
  const calls = {
    listSessions: 0,
    searchSessions: [],
    createSession: [],
    prompt: [],
    cancel: [],
    renameSession: [],
    archiveSession: [],
    pinSession: [],
    selectModel: [],
    saveUpload: [],
    buildPromptContent: [],
    browseDirectories: [],
    listSkills: 0,
    listCommands: 0,
    executeCommand: [],
  };
  // A small user-invocable catalog so a fixture host shows composer
  // autocomplete candidates without extra setup; tests can replace it.
  let skills = [
    { name: 'code-review', description: 'Review the changes since a fixed point.', modelInvocable: true },
    { name: 'brainstorm', description: 'Expand and refine ideas.', modelInvocable: true },
  ];
  // DSH's host command catalog (global built-ins; `/plan` and `/compact` are
  // mounted in the general agent preset in the real web profile). Tests can
  // replace rows or their scripted results.
  let commands = [
    { name: 'compact', description: 'Compact older conversation history', definitionId: '@deepseek-ai/dsh-command-compact', result: { kind: 'success', text: 'Compacted the conversation.' } },
    { name: 'export', description: 'Download this Session log as a ZIP archive', definitionId: '@deepseek-ai/dsh-session-log-export' },
    { name: 'feedback', description: 'Record feedback about this session', definitionId: '@deepseek-ai/dsh-command-feedback', result: { kind: 'success', text: 'Feedback recorded.' } },
    { name: 'goal', description: 'Set or view the goal for a long-running task', definitionId: '@deepseek-ai/dsh-command-goal', result: { kind: 'success' } },
    { name: 'permission', description: 'Switch the permission preset (sandbox mode + approval policy)', definitionId: '@deepseek-ai/dsh-permission-presets', result: { kind: 'success', text: 'Permission preset applied.' } },
    { name: 'plan', description: 'Enter or leave plan mode', definitionId: '@deepseek-ai/dsh-plan-mode', result: { kind: 'success', text: 'Plan mode updated.' } },
  ];
  let sessionSeq = 0;
  let workspaceSeq = 0;
  let uploadSeq = 0;
  let receiptSeq = 0;
  let replySeq = 0;
  const held = new Map(); // sessionId -> active held turn
  const inboxes = new Map(); // sessionId -> { nextTurn: [], nextStep: [] }
  let disposed = false;

  function inboxOf(sessionId) {
    let inbox = inboxes.get(sessionId);
    if (!inbox) {
      inbox = { nextTurn: [], nextStep: [] };
      inboxes.set(sessionId, inbox);
    }
    return inbox;
  }

  function registerWorkspace(workspacePath, title) {
    const resolved = path.resolve(workspacePath);
    for (const workspace of workspaces.values()) {
      if (path.resolve(workspace.path) === resolved) return workspace;
    }
    workspaceSeq += 1;
    const workspace = { id: `ws_${workspaceSeq}`, path: resolved, title: title ?? path.basename(resolved) };
    workspaces.set(workspace.id, workspace);
    return workspace;
  }

  function nextTurn(sessionId) {
    const row = rowOf(sessionId);
    let turn = 0;
    for (const event of row.events) {
      if (event.type === 'turn/start' && typeof event.data?.turn === 'number') {
        turn = Math.max(turn, event.data.turn);
      }
    }
    return turn + 1;
  }

  function lastSeq(sessionId) {
    const row = sessions.get(sessionId);
    return row ? row.seq : -1;
  }

  function notify(sessionId, event) {
    for (const handlers of [...subscribers]) {
      try {
        handlers.onSessionEvent?.(sessionId, event);
      } catch {
        // adapter callbacks report their own failures
      }
    }
  }

  function emit(sessionId, type, data, { time, notify: shouldNotify = true } = {}) {
    const row = sessions.get(sessionId);
    if (!row) throw new Error(`fixture: unknown session ${sessionId}`);
    row.seq += 1;
    row.time = Math.max(row.time + 1, typeof time === 'number' ? time : 0);
    const event = { type, seq: row.seq, time: typeof time === 'number' ? time : row.time, data };
    row.events.push(event);
    row.updatedAt = Math.max(row.updatedAt, event.time);
    if (shouldNotify) notify(sessionId, event);
    return event;
  }

  function emitStream(sessionId, frame) {
    for (const handlers of [...subscribers]) {
      try {
        handlers.onAssistantStream?.(sessionId, frame);
      } catch {
        // ignore
      }
    }
  }

  function rowOf(sessionId) {
    const row = sessions.get(sessionId);
    if (!row) throw new HostError('not-found', 'Chat not found.');
    return row;
  }

  function setRunning(sessionId, running) {
    const row = sessions.get(sessionId);
    if (!row) return;
    row.running = running === true;
    for (const handlers of [...subscribers]) {
      try {
        handlers.onAgentStatus?.(sessionId, row.running);
      } catch {
        // ignore
      }
    }
  }

  function emitCatalogChanged() {
    for (const handlers of [...subscribers]) {
      try {
        handlers.onCatalogChanged?.();
      } catch {
        // adapter callbacks report their own failures
      }
    }
  }

  // DSH's read-only permission policy in miniature: deployment defaults,
  // bundled presets and the durable per-session override events. The protocol
  // labels match DSH's permission UI.
  const SANDBOX_PRESETS = Object.freeze({
    'read-only': { sandbox: 'read-only', approval: 'ask' },
    'workspace-write': { sandbox: 'workspace-write', approval: 'ask' },
    'danger-full-access': { sandbox: 'danger-full-access', approval: 'never' },
  });
  const SANDBOX_LABELS = Object.freeze({
    'read-only': 'Read Only',
    'workspace-write': 'Workspace Write',
    'danger-full-access': 'Full access',
  });
  const APPROVAL_LABELS = Object.freeze({
    ask: 'Ask when approval is needed',
    never: 'Auto-reject approval requests',
  });
  const permissionState = { defaultMode: 'workspace-write', defaultApproval: 'ask' };

  function permissionKnobsOf(events) {
    const knobs = { preset: null, mode: undefined, approval: undefined };
    for (const event of events) {
      const data = event.data && typeof event.data === 'object' ? event.data : {};
      if (event.type === 'permission/preset' && typeof data.preset === 'string') knobs.preset = data.preset;
      else if (event.type === 'sandbox/mode' && typeof data.mode === 'string') knobs.mode = data.mode;
      else if (event.type === 'approval/policy' && typeof data.policy === 'string') knobs.approval = data.policy;
    }
    return knobs;
  }

  function derivePreset(knobs) {
    const sandbox = knobs.mode ?? permissionState.defaultMode;
    const approval = knobs.approval ?? permissionState.defaultApproval;
    const matches = (spec) => spec.sandbox === sandbox && spec.approval === approval;
    if (knobs.preset !== null && SANDBOX_PRESETS[knobs.preset] && matches(SANDBOX_PRESETS[knobs.preset])) return knobs.preset;
    for (const [name, spec] of Object.entries(SANDBOX_PRESETS)) if (matches(spec)) return name;
    return 'custom';
  }

  function presetLabel(preset) {
    if (preset === 'custom') return 'Custom';
    if (preset === 'auto') return 'Auto review';
    return SANDBOX_LABELS[preset] ?? preset;
  }

  function buildSandbox({ mode, workspaceRoot, approval, preset, presets }) {
    return {
      mode,
      modeLabel: SANDBOX_LABELS[mode] ?? mode,
      ...(workspaceRoot ? { workspaceRoot } : {}),
      ...(approval ? { approval, approvalLabel: APPROVAL_LABELS[approval] ?? approval } : {}),
      ...(preset ? { preset, presetLabel: presetLabel(preset) } : {}),
      ...(presets ? { presets } : {}),
      editable: false,
    };
  }

  function sandboxForEvents(events, cwd) {
    const knobs = permissionKnobsOf(events);
    const mode = knobs.mode ?? permissionState.defaultMode;
    const approval = knobs.approval ?? permissionState.defaultApproval;
    return buildSandbox({ mode, workspaceRoot: cwd, approval, preset: derivePreset({ ...knobs, mode, approval }) });
  }

  function hostSandbox() {
    const preset = derivePreset({});
    const spec = SANDBOX_PRESETS[preset] ?? {
      sandbox: permissionState.defaultMode,
      approval: permissionState.defaultApproval,
    };
    return buildSandbox({
      mode: spec.sandbox,
      workspaceRoot: home,
      approval: spec.approval,
      preset,
      presets: Object.keys(SANDBOX_PRESETS).map((name) => ({ id: name, label: SANDBOX_LABELS[name] ?? name })),
    });
  }

  function publicRow(row) {
    const { events = [], seq: _seq, time: _time, ...rest } = row;
    return { ...rest, sandbox: sandboxForEvents(events, row.cwd) };
  }

  function addSession({ sessionId, title = '', workspacePath = projectA, createdAt, updatedAt, pinned = false, archived = false, events = [] } = {}) {
    sessionSeq += 1;
    const id = sessionId ?? `s_${sessionSeq}`;
    const workspace = registerWorkspace(workspacePath);
    const row = {
      sessionId: id,
      title,
      cwd: workspace.path,
      workspaceId: workspace.id,
      workspacePath: workspace.path,
      workspaceTitle: workspace.title,
      createdAt: createdAt ?? BASE_TIME,
      updatedAt: updatedAt ?? BASE_TIME,
      running: false,
      pinned,
      archived,
      blank: false,
      selectedModel: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' },
      events: [],
      seq: -1,
      time: BASE_TIME,
    };
    sessions.set(id, row);
    for (const event of events) {
      emit(id, event.type, event.data, { time: event.time, notify: false });
    }
    return row;
  }

  function dispatchInteraction(eventName, request) {
    const callbacks = [];
    for (const handlers of interactionHandlers) {
      const fn = eventName === 'approval/request' ? handlers.onApprovalRequest : handlers.onQuestionRequest;
      if (typeof fn === 'function') callbacks.push(fn);
    }
    const next = () => {
      const callback = callbacks.shift();
      if (callback) return Promise.resolve().then(() => callback(request, next));
      return Promise.resolve(eventName === 'approval/request' ? 'unavailable' : undefined);
    };
    return next();
  }

  // ---------------------------------------------------------------- seeding

  registerWorkspace(projectA, 'proj-a');
  registerWorkspace(projectB, 'proj-b');
  addSession({
    sessionId: 's1',
    title: 'Release checklist',
    workspacePath: projectA,
    createdAt: BASE_TIME,
    updatedAt: BASE_TIME + 5000,
    events: [
      { type: 'turn/start', data: { turn: 1 }, time: BASE_TIME + 10 },
      {
        type: 'user/message',
        data: {
          id: 'msg_user_seed',
          role: 'user',
          source: { kind: 'user', rpcId: 'seed' },
          content: [{ type: 'text', text: 'Please check the release checklist' }],
        },
        time: BASE_TIME + 20,
      },
      {
        type: 'assistant/message',
        data: {
          turn: 1,
          step: 1,
          message: {
            id: 'msg_asst_seed',
            role: 'assistant',
            source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
            content: [{ type: 'text', text: 'The release checklist looks good.' }],
          },
          stream: [],
        },
        time: BASE_TIME + 30,
      },
      { type: 'turn/end', data: { turn: 1, reason: { kind: 'completed' } }, time: BASE_TIME + 40 },
    ],
  });
  addSession({
    sessionId: 's2',
    title: 'Fix login bug',
    workspacePath: projectB,
    createdAt: BASE_TIME + 1000,
    updatedAt: BASE_TIME + 6000,
    events: [
      { type: 'turn/start', data: { turn: 1 }, time: BASE_TIME + 1010 },
      {
        type: 'user/message',
        data: { id: 'msg_user_s2', role: 'user', source: { kind: 'user' }, content: [{ type: 'text', text: 'Where is the banana?' }] },
        time: BASE_TIME + 1020,
      },
      {
        type: 'assistant/message',
        data: {
          turn: 1,
          step: 1,
          message: {
            id: 'msg_asst_s2',
            role: 'assistant',
            source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
            content: [{ type: 'text', text: 'In the fruit bowl.' }],
          },
          stream: [],
        },
        time: BASE_TIME + 1030,
      },
      { type: 'turn/end', data: { turn: 1, reason: { kind: 'completed' } }, time: BASE_TIME + 1040 },
    ],
  });
  addSession({
    sessionId: 's3',
    title: 'Old prototype notes',
    workspacePath: projectA,
    createdAt: BASE_TIME + 2000,
    updatedAt: BASE_TIME + 3000,
    archived: true,
  });

  // ------------------------------------------------------------ seam methods

  const services = {
    available: {
      rename: true,
      workspace: true,
      browse: true,
      files: true,
      images: true,
      uploads: true,
      search: true,
      interactions: true,
      sandbox: true,
      autocomplete: true,
      hostCommands: true,
    },

    async listSkills(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      calls.listSkills += 1;
      return skills.map((skill) => ({ ...skill }));
    },

    async listCommands(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      calls.listCommands += 1;
      return commands.map((command) => ({
        name: command.name,
        description: command.description ?? '',
        ...(typeof command.definitionId === 'string' ? { definitionId: command.definitionId } : {}),
      }));
    },

    async executeCommand({ sessionId, line, attachments = [] } = {}) {
      calls.executeCommand.push({ sessionId, line, attachments: structuredClone(attachments) });
      rowOf(sessionId);
      const trimmed = String(line ?? '').trim();
      const match = /^\/([a-z][a-z0-9_-]*)(?=$|[\t\n\r ])/u.exec(trimmed);
      if (!match) return undefined;
      const command = commands.find((candidate) => candidate.name === match[1]);
      if (!command) return undefined;
      if (command.failure) throw new HostError(command.failure.code ?? 'bad-request', command.failure.message ?? 'The DSH command failed.');
      const result = command.result ?? { kind: 'success' };
      return { kind: result.kind, ...(typeof result.text === 'string' ? { text: result.text } : {}) };
    },

    async listSessions() {
      calls.listSessions += 1;
      return [...sessions.values()].map(publicRow);
    },

    async getSession(sessionId) {
      const row = sessions.get(sessionId);
      return row ? publicRow(row) : null;
    },

    hostSandboxPolicy() {
      return hostSandbox();
    },

    sessionSandboxPolicy(sessionId, { events, cwd } = {}) {
      const row = sessions.get(sessionId);
      const log = Array.isArray(events) ? events : row?.events;
      const root = typeof cwd === 'string' && cwd.length > 0 ? cwd : row?.cwd;
      if (!Array.isArray(log)) return null;
      return sandboxForEvents(log, root);
    },

    async searchSessions(query) {
      calls.searchSessions.push(query);
      const needle = String(query ?? '').toLowerCase();
      if (needle.length === 0) return [];
      const hits = [];
      for (const row of sessions.values()) {
        for (const event of row.events) {
          let text;
          if (event.type === 'user/message') text = textParts(event.data?.content);
          else if (event.type === 'assistant/message') text = textParts(event.data?.message?.content);
          else continue;
          const index = text.toLowerCase().indexOf(needle);
          if (index === -1) continue;
          hits.push({ sessionId: row.sessionId, snippet: text.slice(Math.max(0, index - 20), index + needle.length + 40) });
          break;
        }
      }
      return hits;
    },

    async createSession({ workspaceId, cwd, selection } = {}) {
      calls.createSession.push({ workspaceId, cwd, selection });
      let workspace;
      if (workspaceId) {
        workspace = workspaces.get(workspaceId);
        if (!workspace) throw new HostError('not-found', 'That workspace no longer exists.');
      } else if (cwd) {
        for (const candidate of workspaces.values()) {
          if (path.resolve(candidate.path) === path.resolve(cwd)) workspace = candidate;
        }
        if (!workspace) workspace = registerWorkspace(cwd);
      } else {
        throw new HostError('workspace-invalid', 'A workspace is required.');
      }
      const sessionId = `s_${sessionSeq + 1}`;
      const row = addSession({ sessionId, title: '', workspacePath: workspace.path, createdAt: Date.now(), updatedAt: Date.now() });
      row.blank = true;
      if (selection) row.selectedModel = { ...selection };
      return { sessionId };
    },

    async readSessionEvents(sessionId) {
      const row = rowOf(sessionId);
      return { events: row.events.map((event) => ({ ...event })) };
    },

    async prompt(sessionId, { requestId, content, mode = 'queue' }) {
      const row = rowOf(sessionId);
      const normalizedMode = mode === 'steer' ? 'steer' : 'queue';
      calls.prompt.push({ sessionId, requestId, mode: normalizedMode, content });
      if (row.running) {
        const inbox = inboxOf(sessionId);
        const queue = normalizedMode === 'steer' ? inbox.nextStep : inbox.nextTurn;
        queue.push({ requestId, mode: normalizedMode, content: content.map((part) => ({ ...part })) });
        return { accepted: true };
      }
      const text = textParts(content).trim();
      setImmediate(() => {
        if (disposed) return;
        const run = text.startsWith('[hold]')
          ? holdRun(sessionId, requestId, text)
          : text.startsWith('[error]')
            ? errorRun(sessionId, requestId, text)
            : defaultRun(sessionId, requestId, text);
        run.catch(() => {});
      });
      void row;
      return { accepted: true };
    },

    async cancel(sessionId) {
      calls.cancel.push(sessionId);
      const row = rowOf(sessionId);
      const inbox = inboxOf(sessionId);
      inbox.nextTurn = [];
      inbox.nextStep = [];
      if (held.has(sessionId)) {
        const turn = held.get(sessionId);
        held.delete(sessionId);
        endTurn(sessionId, { turn, reason: { kind: 'aborted', reason: { kind: 'user' } } });
        return { stopped: true };
      }
      return { stopped: row.running === true };
    },

    async renameSession(sessionId, title) {
      calls.renameSession.push({ sessionId, title });
      const row = rowOf(sessionId);
      const normalized = String(title ?? '').trim();
      if (normalized.length === 0) throw new HostError('bad-request', 'title must not be empty');
      row.title = normalized;
      emit(sessionId, 'session/title', { title: normalized, messageSeqs: [], source: 'user' });
      return { title: normalized };
    },

    async archiveSession(sessionId, archived) {
      calls.archiveSession.push({ sessionId, archived });
      const row = rowOf(sessionId);
      row.archived = archived === true;
      if (row.archived) row.pinned = false;
      return { archived: row.archived };
    },

    async pinSession(sessionId, pinned) {
      calls.pinSession.push({ sessionId, pinned });
      const row = rowOf(sessionId);
      if (pinned && row.archived) throw new HostError('bad-request', 'Archived chats cannot be pinned.');
      row.pinned = pinned === true;
      return { pinned: row.pinned };
    },

    isRunning(sessionId) {
      return sessions.get(sessionId)?.running === true;
    },

    async modelCatalog() {
      return cloneCatalog(modelCatalog);
    },

    async selectModel({ sessionId, provider, model, reasoningEffort }) {
      calls.selectModel.push({ sessionId, provider, model, reasoningEffort });
      const row = rowOf(sessionId);
      const group = modelCatalog.groups.find((entry) => entry.id === provider);
      const entry = group?.models.find((candidate) => candidate.id === model);
      if (!entry) throw new HostError('bad-request', `Unknown model: ${provider}/${model}`);
      if (reasoningEffort !== undefined && !(entry.reasoning?.efforts ?? []).some((effort) => effort.id === reasoningEffort)) {
        throw new HostError('bad-request', `Unknown thinking level: ${reasoningEffort}`);
      }
      const selected = {
        provider,
        model,
        ...(reasoningEffort ?? entry.reasoning?.defaultEffort ? { reasoningEffort: reasoningEffort ?? entry.reasoning?.defaultEffort } : {}),
      };
      row.selectedModel = { ...selected };
      emit(sessionId, 'model/selection', { ...selected });
      return { selected: { ...selected } };
    },

    async listWorkspaces() {
      return [...workspaces.values()].map((workspace) => ({ ...workspace }));
    },

    async browseDirectories(requestedPath) {
      calls.browseDirectories.push(requestedPath);
      const lexical = path.resolve(requestedPath ?? home);
      let target;
      let info;
      try {
        info = await stat(lexical);
        if (!info.isDirectory()) throw new HostError('workspace-invalid', 'That path is not a folder.');
        // A DSH folder picker reports the resolved folder it actually lists.
        target = await realpath(lexical);
      } catch (error) {
        if (error instanceof HostError) throw error;
        if (error?.code === 'ENOTDIR') throw new HostError('workspace-invalid', 'That path is not a folder.');
        if (error?.code === 'EINVAL' || error?.code === 'ELOOP') throw new HostError('workspace-invalid', 'That folder cannot be opened.');
        throw new HostError('not-found', 'That folder does not exist.');
      }
      const entries = [];
      for (const entry of await readdir(target, { withFileTypes: true })) {
        if (!entry.isDirectory()) continue;
        entries.push({ name: entry.name, path: path.join(target, entry.name), hidden: entry.name.startsWith('.') });
      }
      entries.sort((left, right) => left.name.localeCompare(right.name, 'en', { sensitivity: 'base' }));
      const crumbs = [];
      let current = target;
      for (;;) {
        crumbs.unshift({ name: path.basename(current) || current, path: current, hidden: false });
        const parent = path.dirname(current);
        if (parent === current) break;
        current = parent;
      }
      return { path: target, home, crumbs, entries, truncated: false };
    },

    async resolveWorkspace(workspacePath) {
      const resolved = path.resolve(workspacePath);
      let info;
      try {
        info = await stat(resolved);
      } catch {
        throw new HostError('not-found', 'That folder does not exist.');
      }
      if (!info.isDirectory()) throw new HostError('workspace-invalid', 'That path is not a folder.');
      let workspace;
      for (const candidate of workspaces.values()) {
        if (path.resolve(candidate.path) === resolved) workspace = candidate;
      }
      if (!workspace) workspace = registerWorkspace(resolved);
      return { workspaceId: workspace.id, path: workspace.path, title: workspace.title };
    },

    async saveUpload({ sessionId, kind, filename, mime, data }) {
      rowOf(sessionId);
      calls.saveUpload.push({ sessionId, kind, filename, mime, size: data.length });
      uploadSeq += 1;
      const id = `up_conformance_${uploadSeq}`;
      const name = path.basename(filename || 'file');
      const attachment = {
        id,
        name,
        mime: mime || (kind === 'image' ? 'image/png' : 'application/octet-stream'),
        size: data.length,
        kind,
        sha256: sha256(data),
      };
      if (kind === 'image') {
        return {
          attachment,
          ref: { type: 'image', data: data.toString('base64'), mediaType: attachment.mime, name },
        };
      }
      receiptSeq += 1;
      return { attachment, ref: { type: 'file', receiptId: `rcpt_${receiptSeq}` } };
    },

    async buildPromptContent({ sessionId, text, refs }) {
      rowOf(sessionId);
      calls.buildPromptContent.push({ sessionId, text, refs });
      const parts = [];
      if (typeof text === 'string' && text.trim().length > 0) parts.push({ type: 'text', text });
      for (const ref of refs ?? []) {
        if (ref.type === 'image') parts.push({ type: 'image', mediaType: ref.mediaType, data: ref.data, name: ref.name });
        else if (ref.type === 'file') parts.push({ type: 'file', receiptId: ref.receiptId });
      }
      return parts;
    },

    subscribe(handlers) {
      subscribers.add(handlers);
      return () => {
        subscribers.delete(handlers);
      };
    },

    subscribeInteractions(handlers) {
      interactionHandlers.add(handlers);
      return () => {
        interactionHandlers.delete(handlers);
      };
    },

    cancelForwardedInteraction() {
      return false;
    },

    async answerContinuedQuestion() {
      return true;
    },
  };

  // ------------------------------------------------------- run script helpers

  function beginTurn(sessionId, { turn, rpcId, text = '', attachments, time } = {}) {
    setRunning(sessionId, true);
    emit(sessionId, 'turn/start', { turn });
    const content = [];
    if (text) content.push({ type: 'text', text });
    for (const attachment of attachments ?? []) content.push(attachment);
    emit(sessionId, 'user/message', {
      id: `msg_user_${turn}_${randomBytes(4).toString('hex')}`,
      role: 'user',
      source: { kind: 'user', ...(rpcId ? { rpcId } : {}) },
      content,
    }, time !== undefined ? { time } : undefined);
  }

  function appendAssistant(sessionId, { turn, step, messageId, text = '', reasoning = '', toolCalls = [], provider = 'deepseek-official', model = 'deepseek-flash', interrupted = false } = {}) {
    const content = [];
    if (reasoning) content.push({ type: 'reasoning', text: reasoning });
    if (text) content.push({ type: 'text', text });
    for (const call of toolCalls) {
      content.push({ type: 'tool-call', id: call.callId, name: call.name, arguments: call.arguments });
    }
    return emit(sessionId, 'assistant/message', {
      turn,
      step,
      message: {
        id: messageId ?? `msg_asst_${turn}_${step}`,
        role: 'assistant',
        source: { kind: 'model', provider, model },
        content,
      },
      stream: [],
      ...(interrupted ? { interrupted: true } : {}),
    });
  }

  function appendToolCall(sessionId, { turn, step, callId, name, args = '{}' } = {}) {
    return emit(sessionId, 'tool/call', { turn, step, callId, name, arguments: typeof args === 'string' ? args : JSON.stringify(args) });
  }

  function appendToolResult(sessionId, { turn, step, callId, output = '', isError = false, meta } = {}) {
    return emit(sessionId, 'tool/result', {
      turn,
      step,
      message: {
        id: `msg_tool_${callId}`,
        role: 'tool',
        source: { kind: 'tool', callId },
        toolCallId: callId,
        ...(isError ? { isError: true } : {}),
        content: [{ type: 'text', text: output }],
      },
      ...(meta !== undefined ? { meta } : {}),
    });
  }

  function endTurn(sessionId, { turn, reason = { kind: 'completed' } } = {}) {
    setRunning(sessionId, false);
    return emit(sessionId, 'turn/end', { turn, reason });
  }

  async function defaultRun(sessionId, requestId, text) {
    const turn = nextTurn(sessionId);
    beginTurn(sessionId, { turn, rpcId: requestId, text });
    await sleep(5);
    const attemptId = `att_${turn}_${randomBytes(3).toString('hex')}`;
    const base = BASE_TIME + 100_000;
    emitStream(sessionId, { type: 'start', attemptId, revision: 1, turn, step: 1, startedAfterSeq: lastSeq(sessionId) });
    emitStream(sessionId, { type: 'chunk', attemptId, revision: 1, index: 0, time: base, chunk: { type: 'block-start', index: 0, blockType: 'text' } });
    emitStream(sessionId, { type: 'chunk', attemptId, revision: 1, index: 1, time: base + 1, chunk: { type: 'text-delta', index: 0, text: 'Echo: ' } });
    emitStream(sessionId, { type: 'chunk', attemptId, revision: 1, index: 2, time: base + 2, chunk: { type: 'text-delta', index: 0, text } });
    emitStream(sessionId, {
      type: 'end',
      attemptId,
      revision: 1,
      index: 3,
      outcome: { kind: 'committed', eventType: 'assistant/message', seq: lastSeq(sessionId) + 1 },
    });
    await sleep(5);
    appendAssistant(sessionId, { turn, step: 1, reasoning: 'Considering the request.', text: `Echo: ${text}` });
    await sleep(5);
    appendToolCall(sessionId, { turn, step: 1, callId: `call_${turn}`, name: 'bash', args: { command: 'ls' } });
    await sleep(5);
    appendToolResult(sessionId, { turn, step: 1, callId: `call_${turn}`, output: 'file.txt' });
    await sleep(5);
    endTurn(sessionId, { turn, reason: { kind: 'completed' } });
  }

  async function holdRun(sessionId, requestId, text) {
    const turn = nextTurn(sessionId);
    beginTurn(sessionId, { turn, rpcId: requestId, text });
    held.set(sessionId, turn);
    void requestId;
  }

  async function errorRun(sessionId, requestId, text) {
    const turn = nextTurn(sessionId);
    beginTurn(sessionId, { turn, rpcId: requestId, text });
    await sleep(5);
    endTurn(sessionId, { turn, reason: { kind: 'error', error: { message: 'Provider failed.' } } });
  }

  // ------------------------------------------------------- fixture-only API

  const fixture = {
    home,
    root,
    projectA,
    projectB,
    outside,
    hidden,
    baseTime: BASE_TIME,
    sessions,
    workspaces,
    calls,
    services,
    payload: textParts,
    emit,
    emitStream,
    setRunning,
    /** Replace the user-invocable skill catalog `listSkills` reports. */
    setSkills(next) {
      skills = Array.isArray(next)
        ? next
            .filter((skill) => skill && typeof skill === 'object' && typeof skill.name === 'string' && skill.name.length > 0)
            .map((skill) => ({
              name: skill.name,
              description: typeof skill.description === 'string' ? skill.description : '',
              modelInvocable: skill.modelInvocable !== false,
            }))
        : [];
    },
    /** Replace the DSH host command catalog `listCommands`/`executeCommand` use. */
    setCommands(next) {
      commands = Array.isArray(next)
        ? next
            .filter((command) => command && typeof command === 'object' && typeof command.name === 'string' && command.name.length > 0)
            .map((command) => ({ ...command }))
        : [];
    },
    setModelCatalog(next) {
      modelCatalog = cloneCatalog(next ?? MODEL_CATALOG);
    },
    getModelCatalog() {
      return cloneCatalog(modelCatalog);
    },
    /** Change the deployment sandbox/approval defaults (host default policy). */
    setPermissionDefaults({ mode, approval } = {}) {
      if (typeof mode === 'string' && mode.length > 0) permissionState.defaultMode = mode;
      if (typeof approval === 'string' && approval.length > 0) permissionState.defaultApproval = approval;
    },
    /** Record a DSH permission switch: preset + knob events, like /permission. */
    setSessionPermission(sessionId, { preset, mode, approval } = {}) {
      rowOf(sessionId);
      if (typeof preset === 'string') emit(sessionId, 'permission/preset', { preset });
      if (typeof mode === 'string') emit(sessionId, 'sandbox/mode', { mode });
      if (typeof approval === 'string') emit(sessionId, 'approval/policy', { policy: approval });
      return sandboxForEvents(rowOf(sessionId).events, rowOf(sessionId).cwd);
    },
    hostSandboxPolicy() {
      return hostSandbox();
    },
    emitCatalogChanged,
    beginTurn,
    appendAssistant,
    appendToolCall,
    appendToolResult,
    endTurn,
    requestApproval({ sessionId = 's1', toolName = 'bash', callId = 'call_approval', reason = 'Allow bash to run ls?' } = {}) {
      rowOf(sessionId);
      const request = { agent: { id: sessionId, session: { id: sessionId } }, toolName, callId, reason };
      return dispatchInteraction('approval/request', request);
    },
    requestQuestion({
      sessionId = 's1',
      callId = 'call_question',
      questions = [
        { id: 'q1', header: 'Release', question: 'Which channel should ship first?', options: [{ label: 'Stable' }, { label: 'Beta' }] },
        { id: 'q2', question: 'Add a note for the release?' },
      ],
    } = {}) {
      rowOf(sessionId);
      const request = { questions, agent: { id: sessionId, session: { id: sessionId } }, wait: { callId, timed: false } };
      return dispatchInteraction('user-questions/request', request);
    },
    async requestQuestionReply({ sessionId = 's1', callId = 'call_question', answers = [] } = {}) {
      rowOf(sessionId);
      replySeq += 1;
      return emit(sessionId, 'user/message', {
        id: `msg_reply_${replySeq}`,
        role: 'user',
        source: { kind: 'user-question-reply', callId, outcome: 'answered' },
        content: [
          {
            type: 'text',
            text: JSON.stringify({ kind: 'answer_to_pending_question', tool: 'ask_user_question', callId, questions: [], answers }),
          },
        ],
      });
    },
    holds(sessionId) {
      return held.has(sessionId);
    },
    finishHeld(sessionId, reason = { kind: 'completed' }) {
      if (!held.has(sessionId)) return false;
      const turn = held.get(sessionId);
      held.delete(sessionId);
      endTurn(sessionId, { turn, reason });
      return true;
    },
    /** Pending follow-up inbox (queue = next turn, steer = next step). */
    inbox(sessionId) {
      const inbox = inboxOf(sessionId);
      return JSON.parse(JSON.stringify(inbox));
    },
    /**
     * Deliver the oldest pending follow-up as DSH would: steer enters the
     * open turn without a new turn/start; queue starts a new turn first.
     */
    deliverFollowUp(sessionId, { mode = 'queue', turn } = {}) {
      const row = rowOf(sessionId);
      const inbox = inboxOf(sessionId);
      const queue = mode === 'steer' ? inbox.nextStep : inbox.nextTurn;
      const entry = queue.shift();
      if (!entry) throw new Error(`fixture: no pending ${mode} follow-up for ${sessionId}`);
      let targetTurn = turn;
      if (mode === 'queue') {
        if (!Number.isFinite(targetTurn)) targetTurn = nextTurn(sessionId);
        setRunning(sessionId, true);
        emit(sessionId, 'turn/start', { turn: targetTurn });
      } else {
        if (!Number.isFinite(targetTurn)) {
          let openTurn = null;
          for (const event of row.events) {
            if (event.type === 'turn/start' && Number.isFinite(event.data?.turn)) openTurn = event.data.turn;
            else if (event.type === 'turn/end' && event.data?.turn === openTurn) openTurn = null;
          }
          targetTurn = openTurn;
        }
        if (!Number.isFinite(targetTurn)) throw new Error(`fixture: no open turn for steered follow-up in ${sessionId}`);
      }
      emit(sessionId, 'user/message', {
        id: `msg_${entry.requestId}`,
        role: 'user',
        source: { kind: 'user', rpcId: entry.requestId },
        content: entry.content,
      });
      return { sessionId, mode, turn: targetTurn, requestId: entry.requestId, text: textParts(entry.content) };
    },
    async cleanup() {
      disposed = true;
      if (keep) return;
      await rm(root, { recursive: true, force: true }).catch(() => {});
      await rm(outside, { recursive: true, force: true }).catch(() => {});
    },
  };

  return fixture;
}
