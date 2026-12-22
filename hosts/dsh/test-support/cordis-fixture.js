/**
 * Fake DSH Cordis context for testing src/cordis-services.js and the plugin
 * entry without a live DSH installation.
 *
 * The fake services mimic the host services the web profile mounts in
 * @deepseek-ai/dsh 0.2.1-rc.2:
 *   ctx.sessionController (list/search/create/prompt/cancel/rename/selectModel/modelCatalog)
 *   ctx.workspaceRegistry (list/get/resolveByPath/create/archive/pin...)
 *   ctx.directoryPickerController.list
 *   ctx.fileUploads.uploadStream
 *   ctx.agents (get/status)
 *   ctx.sessionQuery (listSessions/readSession/readTitleSnapshots)
 *   ctx.sessionTitle, ctx.agentDefaultModel
 *   Cordis events: session/event, agent/assistant-stream, agent/status
 */

import { mkdir, mkdtemp, readdir, rm, stat } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';

class RemoteError extends Error {
  constructor(code, message, details) {
    super(message);
    this.name = 'RemoteError';
    this.code = code;
    this.details = details;
  }
}

class WorkspaceUnknownSessionError extends Error {
  constructor(sessionId) {
    super(`session "${sessionId}" is not known`);
    this.name = 'WorkspaceUnknownSessionError';
    this.sessionId = sessionId;
  }
}

class WorkspaceArchivedSessionPinError extends Error {
  constructor(sessionId) {
    super(`session "${sessionId}" is archived`);
    this.name = 'WorkspaceArchivedSessionPinError';
    this.sessionId = sessionId;
  }
}

class WorkspaceActiveSessionError extends Error {
  constructor(sessionId) {
    super(`session "${sessionId}" has active work`);
    this.name = 'WorkspaceActiveSessionError';
    this.sessionId = sessionId;
  }
}

export const FAKE_MODEL_CATALOG = Object.freeze({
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
              { id: 'low', name: 'Low' },
              { id: 'medium', name: 'Medium' },
              { id: 'high', name: 'High' },
            ],
            defaultEffort: 'low',
          },
        },
        { id: 'deepseek-pro', name: 'DeepSeek Pro', reasoning: { efforts: [{ id: 'low', name: 'Low' }, { id: 'high', name: 'High' }] } },
      ],
    },
  ],
});

function clone(value) {
  return value === undefined ? undefined : JSON.parse(JSON.stringify(value));
}

function textOfContent(content) {
  return (Array.isArray(content) ? content : [])
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('');
}

/** Mirrors DSH's extractSessionEventText for the first-party message events. */
function searchableContentText(content) {
  const parts = [];
  for (const block of Array.isArray(content) ? content : []) {
    if (!block || typeof block !== 'object') continue;
    if (block.type === 'text' && typeof block.text === 'string') parts.push(block.text.trim());
    else if (block.type === 'tool-call') {
      if (typeof block.name === 'string') parts.push(block.name.trim());
      if (typeof block.arguments === 'string') parts.push(block.arguments.trim());
    }
  }
  return parts.filter(Boolean).join('\n');
}

/** Mirrors DSH's provider-independent filterSessionEventDocuments for text/type/surface. */
function matchesEventFilters(document, filters) {
  for (const filter of Array.isArray(filters) ? filters : []) {
    if (!filter || typeof filter !== 'object') continue;
    if (filter.kind === 'type' && !(Array.isArray(filter.values) ? filter.values : []).includes(document.type)) return false;
    if (filter.kind === 'surface' && !(Array.isArray(filter.values) ? filter.values : []).includes(document.surface)) return false;
    if (filter.kind === 'text') {
      const trimmed = typeof filter.text === 'string' ? filter.text.trim() : '';
      if (trimmed.length === 0) {
        const error = new Error('session text filter must contain non-whitespace text');
        error.name = 'SessionQueryError';
        error.code = 'SESSION_QUERY_INVALID_FILTER';
        throw error;
      }
      const pattern = new RegExp(trimmed.split(/\s+/u).map((part) => part.replace(/[.*+?^${}()|[\]\\]/gu, '\\$&')).join('\\s+'), 'iu');
      if (!pattern.test(document.text)) return false;
    }
  }
  return true;
}

/**
 * Create a fake DSH Cordis environment with real temp directories.
 *
 * @param {{ omit?: string[] }} [options] service names to omit from ctx.get (plugin capability tests)
 */
export async function createFakeDshCordis({ omit = [] } = {}) {
  const home = await mkdtemp(path.join(os.tmpdir(), 'agentlan-dsh-cordis-'));
  const projectA = path.join(home, 'proj-a');
  const projectB = path.join(home, 'proj-b');
  await mkdir(path.join(projectA, 'nested'), { recursive: true });
  await mkdir(path.join(projectB, 'deep'), { recursive: true });
  await mkdir(path.join(home, '.hidden'), { recursive: true });
  const baseTime = 1_700_000_000_000;

  const sessions = new Map();
  let modelCatalog = clone(FAKE_MODEL_CATALOG);
  const workspaces = new Map();
  const workspaceByPath = new Map();
  const archivedSessions = [];
  const pinnedSessions = [];
  const agentsMap = new Map();
  const receipts = new Map();
  const listeners = new Map();
  const logs = [];
  const effects = [];
  const calls = {
    prompt: [],
    cancel: [],
    rename: [],
    selectModel: [],
    sessionLocalSelections: [],
    listSkills: [],
    listCommands: [],
    executeCommands: [],
    acquireScopes: [],
    disposeScopes: [],
    observeSessions: [],
    observationDisposals: [],
    resolveAgent: [],
    agentDefaultSaves: 0,
    create: [],
    archive: [],
    pin: [],
    uploadStream: [],
    list: 0,
    search: 0,
    directoryPickerList: 0,
    continuedAnswers: [],
    webCancelled: [],
  };
  let sessionSeq = 0;
  let workspaceSeq = 0;
  let receiptSeq = 0;
  let webSeq = 0;
  let replySeq = 0;
  const webPending = [];
  const pendingRemoteEvents = new Map();
  const webState = { mode: 'pending' };
  // Real DSH web profile defaults: session-query-sqlite runs with openAt
  // "never" (searchSessions fails with SESSION_QUERY_SEARCH_DISABLED), and the
  // adaptive directory picker can mount the native OS chooser instead of browse.
  const searchState = { mode: 'enabled' };
  const directoryPickerState = { kind: 'browse' };

  function userQuestionError(code, message) {
    return Object.assign(new Error(message), { name: 'UserQuestionError', code });
  }

  function projectRequest(request) {
    const out = {};
    for (const [key, value] of Object.entries(request ?? {})) {
      if (key === 'agent' || key === 'signal' || value === undefined) continue;
      out[key] = clone(value);
    }
    return out;
  }

  function dispatchWaterfall(eventName, request) {
    const callbacks = [...(listeners.get(eventName) ?? [])];
    const inner = () =>
      eventName === 'approval/request'
        ? Promise.resolve('unavailable')
        : Promise.reject(userQuestionError('NO_PROVIDER', 'no user-questions answerer accepted the request'));
    const next = () => {
      const callback = callbacks.shift();
      if (callback) return Promise.resolve().then(() => callback(request, next));
      return Promise.resolve().then(inner);
    };
    return next();
  }

  function webForward(eventName, request) {
    if (webState.mode === 'unavailable') {
      if (eventName === 'approval/request') return Promise.resolve('unavailable');
      return Promise.reject(userQuestionError('NO_PROVIDER', 'no user-questions answerer accepted the request'));
    }
    return new Promise((resolve, reject) => {
      webSeq += 1;
      const eventId = `evt_${webSeq}`;
      const pending = {
        frame: { type: 'waterfall', event: eventName, eventId, agentId: request?.agent?.id, request: projectRequest(request) },
        source: {
          resolve: (outcome) => {
            pendingRemoteEvents.delete(eventId);
            resolve(outcome);
          },
          reject: (error) => {
            pendingRemoteEvents.delete(eventId);
            reject(error);
          },
        },
      };
      pendingRemoteEvents.set(eventId, pending);
      const entry = { event: eventName, request, pending };
      webPending.push(entry);
      const signal = request?.signal;
      if (signal) {
        const onAbort = () => {
          if (!pendingRemoteEvents.has(eventId)) return;
          typertGateway.cancelRemoteEvent(pending, signal.reason ?? new Error('request aborted'));
        };
        if (signal.aborted) onAbort();
        else signal.addEventListener('abort', onAbort, { once: true });
      }
    });
  }

  function addWorkspace(workspacePath, title) {
    const resolved = path.resolve(workspacePath);
    if (workspaceByPath.has(resolved)) return workspaceByPath.get(resolved);
    workspaceSeq += 1;
    const workspace = { id: `ws_${workspaceSeq}`, path: resolved, title: title ?? path.basename(resolved), sessionIds: [] };
    workspaces.set(workspace.id, workspace);
    workspaceByPath.set(resolved, workspace);
    return workspace;
  }

  // DSH's permission model: the sandbox-policy service owns the file-effect
  // mode + workspace root, the approval service owns ask/never, and the
  // permission-presets service bundles the two into selectable presets. A
  // session's durable `sandbox/mode`, `approval/policy` and `permission/preset`
  // events are its overrides; effective = override ?? deployment default.
  const SANDBOX_PRESETS = Object.freeze({
    'read-only': { sandbox: 'read-only', approval: 'ask' },
    'workspace-write': { sandbox: 'workspace-write', approval: 'ask' },
    'danger-full-access': { sandbox: 'danger-full-access', approval: 'never' },
  });
  const permissionState = { defaultMode: 'workspace-write', defaultApproval: 'ask' };

  function permissionKnobs(row) {
    const knobs = { preset: null, sandbox: null, approval: null };
    for (const event of row.events) {
      const data = event.data && typeof event.data === 'object' ? event.data : {};
      if (event.type === 'permission/preset' && typeof data.preset === 'string') knobs.preset = data.preset;
      else if (event.type === 'sandbox/mode' && typeof data.mode === 'string') knobs.sandbox = data.mode;
      else if (event.type === 'approval/policy' && typeof data.policy === 'string') knobs.approval = data.policy;
    }
    return knobs;
  }

  function derivePreset(knobs) {
    const sandbox = knobs.sandbox ?? permissionState.defaultMode;
    const approval = knobs.approval ?? permissionState.defaultApproval;
    const matches = (spec) => spec.sandbox === sandbox && spec.approval === approval;
    if (knobs.preset !== null) {
      const spec = SANDBOX_PRESETS[knobs.preset];
      if (spec && matches(spec)) return knobs.preset;
    }
    for (const [name, spec] of Object.entries(SANDBOX_PRESETS)) if (matches(spec)) return name;
    return 'custom';
  }

  function rowPermissionValue(row) {
    return derivePreset(permissionKnobs(row));
  }

  function addSession({ id, title, cwd, createdAt = baseTime, updatedAt = baseTime, running = false, origin, parentSession, events = [], modelSelection, blank = false, agentPreset = 'general' } = {}) {
    sessionSeq += 1;
    const sessionId = id ?? `dsh_s_${sessionSeq}`;
    const resolvedCwd = path.resolve(cwd ?? projectA);
    const header = {
      version: 1,
      id: sessionId,
      createdAt,
      cwd: resolvedCwd,
      isSeeded: false,
      ...(origin ? { origin } : {}),
      ...(parentSession ? { parentSession } : {}),
    };
    const row = {
      sessionId,
      header,
      title: title ?? '',
      updatedAt,
      running,
      blank,
      origin,
      parentSession,
      events: Array.isArray(events) ? events.map((event) => ({ ...event })) : [],
      seq: -1,
      time: baseTime,
      agentPreset,
      modelSelection: modelSelection ?? { lastUsed: null, next: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' } },
    };
    for (const event of row.events) {
      if (typeof event.seq === 'number' && event.seq > row.seq) row.seq = event.seq;
      if (typeof event.time === 'number' && event.time > row.time) row.time = event.time;
    }
    sessions.set(sessionId, row);
    const workspace = workspaceByPath.get(resolvedCwd);
    if (workspace) workspace.sessionIds.push(sessionId);
    agentsMap.set(sessionId, {
      id: sessionId,
      // A live DSH Agent borrows its Session object; the sandbox/approval
      // services read the session's immutable header cwd.
      session: { id: sessionId, header: { id: sessionId, cwd: resolvedCwd } },
      status: running ? 'running' : 'idle',
      agentPreset,
    });
    return row;
  }

  const wsA = addWorkspace(projectA, 'proj-a');
  addWorkspace(projectB, 'proj-b');

  // Seeded sessions:
  // dsh_s1: live with projections (string title) and a complete turn.
  const seededEvents = [
    { type: 'turn/start', seq: 0, time: baseTime + 1, data: { turn: 1 } },
    {
      type: 'user/message',
      seq: 1,
      time: baseTime + 2,
      data: { id: 'msg_seed_u', role: 'user', source: { kind: 'user', rpcId: 'req_seed' }, content: [{ type: 'text', text: 'Hello from DSH' }] },
    },
    {
      type: 'assistant/message',
      seq: 2,
      time: baseTime + 3,
      data: {
        turn: 1,
        step: 1,
        message: {
          id: 'msg_seed_a',
          role: 'assistant',
          source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' },
          content: [{ type: 'reasoning', text: 'Greet back' }, { type: 'text', text: 'Hi from DSH' }, { type: 'tool-call', id: 'call_seed', name: 'bash', arguments: '{"cmd":"ls"}' }],
        },
        stream: [],
      },
    },
    { type: 'tool/call', seq: 3, time: baseTime + 4, data: { turn: 1, step: 1, callId: 'call_seed', name: 'bash', arguments: '{"cmd":"ls"}' } },
    {
      type: 'tool/result',
      seq: 4,
      time: baseTime + 5,
      data: { turn: 1, step: 1, message: { id: 'msg_seed_t', role: 'tool', toolCallId: 'call_seed', content: [{ type: 'text', text: 'file.txt' }] } },
    },
    { type: 'turn/end', seq: 5, time: baseTime + 6, data: { turn: 1, reason: { kind: 'completed' } } },
  ];
  addSession({
    id: 'dsh_s1',
    title: 'DSH first chat',
    cwd: projectA,
    createdAt: baseTime,
    updatedAt: baseTime + 7000,
    events: seededEvents,
    modelSelection: { lastUsed: null, next: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' } },
  });
  // dsh_s2: cold session whose title only comes from readTitleSnapshots; no projection title.
  addSession({
    id: 'dsh_s2',
    title: 'Cold chat',
    cwd: projectB,
    createdAt: baseTime + 1000,
    updatedAt: baseTime + 8000,
    modelSelection: { lastUsed: { provider: 'deepseek-official', model: 'deepseek-pro', reasoningEffort: 'high' }, next: null },
  });
  // dsh_sub: subagent child that must never be listed.
  addSession({ id: 'dsh_sub', title: 'Subagent work', cwd: projectA, origin: 'subagent', parentSession: 'dsh_s1', updatedAt: baseTime + 9000 });

  function emit(eventName, ...args) {
    for (const listener of [...(listeners.get(eventName) ?? [])]) {
      try {
        listener(...args);
      } catch {
        // fixture listeners are adapter callbacks
      }
    }
  }

  function emitSessionEvent(sessionId, event) {
    const row = sessions.get(sessionId);
    if (!row) throw new Error(`unknown fake DSH session ${sessionId}`);
    emit('session/event', { id: sessionId }, event);
  }

  function appendEvent(sessionId, type, data) {
    const row = sessions.get(sessionId);
    row.seq += 1;
    row.time += 1;
    row.updatedAt = row.time;
    const event = { type, seq: row.seq, time: row.time, data };
    row.events.push(event);
    emitSessionEvent(sessionId, event);
    return event;
  }

  function setRunning(sessionId, running) {
    const row = sessions.get(sessionId);
    const agent = agentsMap.get(sessionId);
    if (row) row.running = running;
    if (agent) agent.status = running ? 'running' : 'idle';
    if (agent) emit('agent/status', { agent, status: running ? 'running' : 'idle' });
  }

  function emitAssistantStream(sessionId, frame) {
    const agent = agentsMap.get(sessionId);
    emit('agent/assistant-stream', { agent, frame });
  }

  function sessionHeaderOf(row) {
    return { ...row.header };
  }

  function selectionValue(row) {
    return row.modelSelection ? clone(row.modelSelection) : null;
  }

  const sessionController = {
    async list(_request, signal) {
      calls.list += 1;
      void signal;
      const items = [];
      for (const row of sessions.values()) {
        const values = {};
        // dsh_s1 carries a string title projection; dsh_s2 intentionally omits it.
        if (row.sessionId === 'dsh_s1') values.title = row.title;
        if (row.sessionId !== 'dsh_sub') {
          values.modelSelection = selectionValue(row);
          // The live web profile registers the `permissions` wire projection.
          values.permissions = { currentValue: rowPermissionValue(row) };
        }
        const item = {
          sessionId: row.sessionId,
          updatedAt: row.updatedAt,
          agentAvailable: true,
          running: row.running,
          blank: row.blank,
          cwd: row.header.cwd,
          ...(row.origin ? { origin: row.origin } : {}),
          ...(row.parentSession ? { parentSessionId: row.parentSession } : {}),
          ...(Object.keys(values).length > 0 ? { projections: { kind: 'sequenced', asOfSeq: row.seq, values } } : {}),
        };
        items.push(item);
      }
      items.sort((left, right) => right.updatedAt - left.updatedAt);
      return { items };
    },
    async search(request, signal) {
      void signal;
      calls.search += 1;
      if (searchState.mode === 'disabled') {
        // The real controller wraps SESSION_QUERY_SEARCH_DISABLED this way.
        throw new RemoteError(
          'gateway/internal',
          'session search failed: SessionQueryError: session search is disabled: this deployment configures the session-query index with openAt "never"',
          {},
        );
      }
      const needle = request.query.toLowerCase();
      const items = [];
      for (const row of sessions.values()) {
        if (row.origin === 'subagent') continue;
        for (const event of row.events) {
          let text = '';
          if (event.type === 'user/message') text = textOfContent(event.data?.content);
          else if (event.type === 'assistant/message') text = textOfContent(event.data?.message?.content);
          else if (event.type === 'tool/result') text = textOfContent(event.data?.message?.content);
          const index = text.toLowerCase().indexOf(needle);
          if (index === -1) continue;
          items.push({ sessionId: row.sessionId, snippet: text.slice(Math.max(0, index - 40), index + 120) });
          break;
        }
      }
      return { items: items.slice(0, 20), hasMore: false };
    },
    async create(request) {
      calls.create.push(clone(request));
      if (request.workspaceId !== undefined && request.cwd !== undefined) {
        throw new RemoteError('gateway/bad-request', 'session.create accepts workspaceId or cwd, not both', {});
      }
      let workspace;
      if (request.workspaceId !== undefined) {
        workspace = workspaces.get(request.workspaceId);
        if (!workspace) throw new RemoteError('workspace/not-found', `workspace "${request.workspaceId}" not found`, { workspaceId: request.workspaceId });
      }
      const cwd = workspace?.path ?? request.cwd;
      if (!cwd) throw new RemoteError('gateway/bad-request', 'session.create needs a workspace', {});
      const row = addSession({ cwd, createdAt: Date.now(), updatedAt: Date.now(), blank: true });
      row.title = '';
      row.modelSelection = { lastUsed: null, next: null };
      if (workspace) workspace.sessionIds.push(row.sessionId);
      return { sessionId: row.sessionId };
    },
    async selectModel(request) {
      calls.selectModel.push(clone(request));
      const row = sessions.get(request.sessionId);
      if (!row) throw new RemoteError('session/not-found', `session "${request.sessionId}" not found`, { sessionId: request.sessionId });
      const group = modelCatalog.groups.find((entry) => entry.id === request.provider);
      const model = group?.models.find((entry) => entry.id === request.model);
      if (!model) throw new RemoteError('session/model-unavailable', `model "${request.provider}/${request.model}" is unavailable`, { provider: request.provider, model: request.model });
      const effort = request.reasoningEffort ?? model.reasoning?.defaultEffort;
      if (effort !== undefined && !(model.reasoning?.efforts ?? []).some((entry) => entry.id === effort)) {
        throw new RemoteError('session/model-unavailable', `reasoning effort "${effort}" is unavailable for ${request.model}`, { provider: request.provider, model: request.model });
      }
      const selected = { provider: request.provider, model: request.model, ...(effort === undefined ? {} : { reasoningEffort: effort }) };
      row.modelSelection = { lastUsed: null, next: selected };
      appendEvent(request.sessionId, 'model/selection', clone(selected));
      return { selected: clone(selected) };
    },
    async modelCatalog() {
      return clone(modelCatalog);
    },
    async prompt(request, signal) {
      void signal;
      calls.prompt.push(clone(request));
      const row = sessions.get(request.sessionId);
      if (!row) throw new RemoteError('session/not-found', `session "${request.sessionId}" not found`, { sessionId: request.sessionId });
      return { accepted: true };
    },
    cancel(request) {
      calls.cancel.push(request.sessionId);
      const agent = agentsMap.get(request.sessionId);
      if (!agent) throw new RemoteError('session/not-found', `session "${request.sessionId}" not found (not attached)`, { sessionId: request.sessionId });
      return { accepted: true };
    },
    // Resolve or resume one ordinary Session: the command path activates a
    // cold session like a prompt does. Real DSH throws the session error.
    async resolveAgent(sessionId) {
      calls.resolveAgent.push(sessionId);
      const row = sessions.get(sessionId);
      if (!row) throw new RemoteError('session/not-found', `session "${sessionId}" not found`, { sessionId });
      let agent = agentsMap.get(sessionId);
      if (!agent) {
        agent = {
          id: sessionId,
          session: { id: sessionId, header: { id: sessionId, cwd: row.header.cwd } },
          status: row.running ? 'running' : 'idle',
          agentPreset: row.agentPreset,
        };
        agentsMap.set(sessionId, agent);
      }
      return agent;
    },
    async rename(request) {
      calls.rename.push({ sessionId: request.sessionId, title: request.title });
      const row = sessions.get(request.sessionId);
      if (!row) throw new RemoteError('session/not-found', `session "${request.sessionId}" not found`, { sessionId: request.sessionId });
      const title = String(request.title ?? '').trim();
      if (title.length === 0) throw new RemoteError('session/title-invalid', 'title must not be empty', { sessionId: request.sessionId });
      row.title = title;
      row.updatedAt += 1;
      return { title, seq: row.seq + 1 };
    },
  };

  const workspaceRegistry = {
    list() {
      return [...workspaces.values()]
        .sort((left, right) => (left.id < right.id ? -1 : 1))
        .map((workspace) => ({ id: workspace.id, path: workspace.path, title: workspace.title, sessionIds: [...workspace.sessionIds], createdAt: new Date(baseTime).toISOString(), updatedAt: new Date(baseTime).toISOString() }));
    },
    get(id) {
      return workspaces.get(id);
    },
    async resolveByPath(workspacePath) {
      const resolved = path.resolve(workspacePath);
      const info = await stat(resolved);
      if (!info.isDirectory()) {
        const error = new Error(`ENOTDIR: not a directory, realpath '${resolved}'`);
        error.code = 'ENOTDIR';
        throw error;
      }
      return workspaceByPath.get(resolved);
    },
    async create(workspacePath, title) {
      const resolved = path.resolve(workspacePath);
      const info = await stat(resolved);
      if (!info.isDirectory()) {
        const error = new Error(`ENOTDIR: not a directory, realpath '${resolved}'`);
        error.code = 'ENOTDIR';
        throw error;
      }
      const workspace = addWorkspace(resolved, title);
      return { id: workspace.id, path: workspace.path, title: workspace.title };
    },
    async archiveSession(sessionId, options = {}) {
      calls.archive.push({ sessionId, stopActivity: options.stopActivity === true });
      const row = sessions.get(sessionId);
      if (!row) throw new WorkspaceUnknownSessionError(sessionId);
      if (row.running && options.stopActivity !== true) throw new WorkspaceActiveSessionError(sessionId);
      if (!archivedSessions.includes(sessionId)) archivedSessions.push(sessionId);
      const pinIndex = pinnedSessions.indexOf(sessionId);
      if (pinIndex !== -1) pinnedSessions.splice(pinIndex, 1);
      if (row.running && options.stopActivity === true) setRunning(sessionId, false);
    },
    async unarchiveSession(sessionId) {
      const index = archivedSessions.indexOf(sessionId);
      if (index !== -1) archivedSessions.splice(index, 1);
    },
    async pinSession(sessionId) {
      calls.pin.push({ sessionId, pinned: true });
      const row = sessions.get(sessionId);
      if (!row) throw new WorkspaceUnknownSessionError(sessionId);
      if (archivedSessions.includes(sessionId)) throw new WorkspaceArchivedSessionPinError(sessionId);
      if (!pinnedSessions.includes(sessionId)) pinnedSessions.unshift(sessionId);
    },
    async unpinSession(sessionId) {
      calls.pin.push({ sessionId, pinned: false });
      const index = pinnedSessions.indexOf(sessionId);
      if (index !== -1) pinnedSessions.splice(index, 1);
    },
    get archivedSessionIds() {
      return [...archivedSessions];
    },
    get pinnedSessionIds() {
      return [...pinnedSessions];
    },
  };

  const directoryPickerController = {
    async list(requestedPath, signal) {
      void signal;
      if (directoryPickerState.kind !== 'browse') {
        throw new RemoteError(
          'directory-picker/unavailable',
          `directoryPicker.list needs the browse capability; the composed picker serves "${directoryPickerState.kind}"`,
          { capability: directoryPickerState.kind },
        );
      }
      calls.directoryPickerList += 1;
      const target = path.resolve(requestedPath ?? home);
      let info;
      try {
        info = await stat(target);
      } catch {
        throw new RemoteError('directory-picker/unreadable', `cannot list ${target}: ENOENT: no such file or directory`, { path: target });
      }
      if (!info.isDirectory()) {
        throw new RemoteError('directory-picker/unreadable', `cannot list ${target}: ENOTDIR: not a directory`, { path: target });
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
  };

  const fileUploads = {
    async uploadStream({ sessionId, data, name }) {
      const chunks = [];
      for await (const chunk of data) chunks.push(Buffer.from(chunk));
      const buffer = Buffer.concat(chunks);
      receiptSeq += 1;
      const receiptId = `rcpt_${receiptSeq}`;
      const file = { attachmentId: `att_file_${receiptSeq}`, name: typeof name === 'string' && name.length > 0 ? name : `file_${receiptSeq}`, bytes: buffer.length };
      receipts.set(receiptId, { sessionId, file, data: buffer });
      calls.uploadStream.push({ sessionId, name, bytes: buffer.length });
      return { receiptId, file: { ...file } };
    },
    resolve(agent, receiptId) {
      const receipt = receipts.get(receiptId);
      if (!receipt) return undefined;
      if (agent?.session?.id !== receipt.sessionId && agent?.id !== receipt.sessionId) return undefined;
      return { ...receipt.file };
    },
  };

  // DSH's `commands` registry in miniature: a global layer plus per-preset
  // scope layers (the `general` preset mounts `/plan` and `/compact`), merged
  // by the exact scope passed to `list`/`execute`. `list(undefined)` is the
  // global catalog only; a live Agent or a preset scope lease key sees both.
  const commandCatalog = {
    global: [
      { name: 'feedback', description: 'Record feedback about this session', definitionId: '@deepseek-ai/dsh-command-feedback' },
      { name: 'goal', description: 'Set or view the goal for a long-running task', definitionId: '@deepseek-ai/dsh-command-goal' },
      { name: 'permission', description: 'Switch the permission preset (sandbox mode + approval policy)', definitionId: '@deepseek-ai/dsh-permission-presets' },
      { name: 'export', description: 'Download this Session log as a ZIP archive', definitionId: '@deepseek-ai/dsh-session-log-export' },
    ],
    presets: {
      general: [
        { name: 'compact', description: 'Compact older conversation history', definitionId: '@deepseek-ai/dsh-command-compact' },
        { name: 'plan', description: 'Enter or leave plan mode', definitionId: '@deepseek-ai/dsh-plan-mode' },
      ],
    },
    error: null,
    executeError: null,
    presetError: null,
    results: new Map(),
  };
  const leasePresets = new Map();

  function commandScopePreset(scope) {
    if (scope === undefined) return undefined;
    if (leasePresets.has(scope)) return leasePresets.get(scope);
    if (scope && typeof scope === 'object' && typeof scope.id === 'string' && agentsMap.get(scope.id) === scope) {
      return sessions.get(scope.id)?.agentPreset;
    }
    return undefined;
  }

  /** Effective name-sorted command descriptors for one scope, like DSH's `commands.list`. */
  function commandRowsFor(scope) {
    const presetId = commandScopePreset(scope);
    const rows = [
      ...clone(commandCatalog.global),
      ...(presetId !== undefined ? clone(commandCatalog.presets[presetId] ?? []) : []),
    ];
    return rows.sort((left, right) => (left.name < right.name ? -1 : left.name > right.name ? 1 : 0));
  }

  const commands = {
    list(scope) {
      calls.listCommands.push(scope === undefined ? null : `preset:${commandScopePreset(scope) ?? 'none'}`);
      if (commandCatalog.error !== null) throw commandCatalog.error;
      return commandRowsFor(scope);
    },
    find(agent, name) {
      return commandRowsFor(agent).find((row) => row.name === name);
    },
    async execute(agent, line, attachments = [], signal) {
      calls.executeCommands.push({ sessionId: agent?.id ?? null, line, attachments: clone(attachments), hasSignal: Boolean(signal) });
      if (commandCatalog.executeError !== null) throw commandCatalog.executeError;
      if (signal?.aborted) throw new Error('command aborted');
      const trimmed = String(line ?? '').trim();
      const match = /^\/([a-z][a-z0-9_-]*)(?=$|[\t\n\r ])/u.exec(trimmed);
      if (match === null) return undefined;
      const row = commandRowsFor(agent).find((entry) => entry.name === match[1]);
      if (row === undefined) return undefined;
      const configured = commandCatalog.results.get(row.name);
      if (typeof configured === 'function') return configured({ agent, line: trimmed, attachments });
      return { commandId: `cmd-${row.name}`, result: clone(configured ?? { kind: 'success' }) };
    },
  };

  const agentPresets = {
    defaultId: 'general',
    async acquireScope(id) {
      const presetId = id ?? this.defaultId;
      calls.acquireScopes.push(presetId);
      if (commandCatalog.presetError) throw commandCatalog.presetError;
      const key = { presetId };
      leasePresets.set(key, presetId);
      return {
        key,
        async [Symbol.asyncDispose]() {
          calls.disposeScopes.push(presetId);
          leasePresets.delete(key);
        },
      };
    },
  };

  const sessionQuery = {
    async listSessions(signal) {
      void signal;
      return [...sessions.values()].map((row) => ({ header: sessionHeaderOf(row), live: true, persisted: true }));
    },
    // Cold-read observation lease: the caller reads projections (incl. the
    // session's agent preset) and releases it with Symbol.dispose.
    async observeSession(sessionId) {
      calls.observeSessions.push(sessionId);
      const row = sessions.get(sessionId);
      if (!row) {
        const error = new Error(`session "${sessionId}" not found`);
        error.name = 'SessionQueryError';
        error.code = 'SESSION_QUERY_SESSION_NOT_FOUND';
        throw error;
      }
      return {
        header: sessionHeaderOf(row),
        projections: { values: { agentPreset: row.agentPreset, workingDirectory: row.header.cwd } },
        [Symbol.dispose]: () => {
          calls.observationDisposals.push(sessionId);
        },
      };
    },
    async readSession(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) {
        const error = new Error(`session "${sessionId}" not found`);
        error.name = 'SessionQueryError';
        error.code = 'SESSION_QUERY_SESSION_NOT_FOUND';
        throw error;
      }
      return { session: sessionHeaderOf(row), inheritedEventCount: 0, events: clone(row.events) };
    },
    async readTitleSnapshots(sessionIds) {
      return sessionIds.map((sessionId) => {
        const row = sessions.get(sessionId);
        if (!row) return { sessionId, status: 'rejected', reason: new Error('missing') };
        return {
          sessionId,
          status: 'fulfilled',
          value: { header: sessionHeaderOf(row), title: row.title ? { title: row.title, messageSeqs: [], source: 'user', eventSeq: row.seq, updatedAt: row.time } : undefined },
        };
      });
    },
    // Provider-independent literal event scan, available even when SQLite FTS
    // is disabled (openAt: "never") in the real DSH web profile.
    async filterEvents(sessionId, filters = []) {
      const row = sessions.get(sessionId);
      if (!row) {
        const error = new Error(`session "${sessionId}" not found`);
        error.name = 'SessionQueryError';
        error.code = 'SESSION_QUERY_SESSION_NOT_FOUND';
        throw error;
      }
      const documents = [];
      for (const event of row.events) {
        let text = '';
        if (event.type === 'user/message') text = searchableContentText(event.data?.content);
        else if (event.type === 'assistant/message') text = searchableContentText(event.data?.message?.content);
        if (text.length === 0) continue;
        documents.push({ sessionId, seq: event.seq, type: event.type, time: event.time, surface: 'current', text });
      }
      return documents.filter((document) => matchesEventFilters(document, filters));
    },
  };

  // The composed DSH directory-picker seam: native serves an OS chooser on the
  // host display (no list for remote clients); browse serves listing.
  const directoryPicker = {
    capability() {
      if (directoryPickerState.kind === 'native') return { kind: 'native', pick: async () => null };
      return { kind: directoryPickerState.kind };
    },
  };

  // Real DSH sessionSkillCatalog: session-addressed, cold-readable, and
  // filtered to user-invocable skills. Tests replace the catalog or inject
  // the same RemoteError shapes DSH raises.
  const skillCatalogState = {
    skills: [
      { name: 'code-review', description: 'Review the changes since a fixed point.', modelInvocable: true },
      { name: 'brainstorm', description: 'Explore and refine ideas.', modelInvocable: true },
      { name: 'user-only-runbook', description: 'Operator-only runbook.', modelInvocable: false },
    ],
    error: null,
  };
  const sessionSkillCatalog = {
    async list(request) {
      calls.listSkills.push(clone(request));
      const row = sessions.get(request?.sessionId);
      if (!row) {
        throw new RemoteError('session/not-found', `session "${request?.sessionId}" not found`, { sessionId: request?.sessionId });
      }
      if (skillCatalogState.error !== null) {
        throw new RemoteError(skillCatalogState.error.code, skillCatalogState.error.message, {});
      }
      return { skills: clone(skillCatalogState.skills) };
    },
  };

  const sessionTitle = {};
  const agentDefaultModel = {
    currentSelection: () => ({ provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' }),
    saveSelection: async () => {
      calls.agentDefaultSaves += 1;
    },
  };
  const agentRegistry = {
    get(id) {
      return agentsMap.get(id);
    },
    list() {
      return [...agentsMap.values()];
    },
  };

  // The LLM registry's call-config validation (no saved default side effect).
  const llm = {
    async resolveCallConfig(request) {
      const group = modelCatalog.groups.find((entry) => entry.id === request.provider);
      const model = group?.models.find((entry) => entry.id === request.model);
      if (!model) {
        throw new RemoteError('session/model-unavailable', `model "${request.provider}/${request.model}" is unavailable`, {
          provider: request.provider,
          model: request.model,
        });
      }
      const effort = request.reasoningEffort ?? model.reasoning?.defaultEffort;
      if (
        request.reasoningEffort !== undefined &&
        !(model.reasoning?.efforts ?? []).some((entry) => entry.id === request.reasoningEffort)
      ) {
        throw new RemoteError(
          'session/model-unavailable',
          `reasoning effort "${request.reasoningEffort}" is unavailable for ${request.model}`,
          { provider: request.provider, model: request.model },
        );
      }
      return {
        provider: request.provider,
        model: request.model,
        ...(effort === undefined ? {} : { reasoningEffort: effort }),
      };
    },
  };

  // Session-local selection API exposed by the real DSH session controller as
  // `sessionController.agents` (ApiSessionAgentController): it appends the
  // durable model/selection event and installs the pending selection without
  // saving the global agentDefaultModel default (which would rewrite the DSH
  // profile patch and trigger a live reload).
  function sessionLocalAgentApi() {
    return {
      async resolveAgent(sessionId) {
        const row = sessions.get(sessionId);
        if (!row) {
          return { error: new RemoteError('session/not-found', `session "${sessionId}" not found`, { sessionId }) };
        }
        let agent = agentsMap.get(sessionId);
        if (!agent) {
          agent = {
            id: sessionId,
            session: { id: sessionId, header: { id: sessionId, cwd: row.header.cwd } },
            status: row.running ? 'running' : 'idle',
          };
          agentsMap.set(sessionId, agent);
        }
        return { agent };
      },
      selectForNextRequest(agent, selection) {
        calls.sessionLocalSelections.push({ sessionId: agent.id, selection: clone(selection) });
        const row = sessions.get(agent.id);
        if (!row) throw new RemoteError('session/not-found', `session "${agent.id}" not found`, { sessionId: agent.id });
        row.modelSelection = { lastUsed: null, next: clone(selection) };
        appendEvent(agent.id, 'model/selection', clone(selection));
      },
      serializeImageAdmission(agent, operation) {
        void agent;
        return Promise.resolve().then(operation);
      },
    };
  }

  const sandboxPolicy = {
    get defaultMode() {
      return permissionState.defaultMode;
    },
    get workspaceRoot() {
      return home;
    },
    resolve(request = {}) {
      const session = request && typeof request === 'object' ? request.session : undefined;
      const row = session ? sessions.get(session.id) : undefined;
      const override = row ? permissionKnobs(row).sandbox : undefined;
      const mode = request.mode ?? override ?? permissionState.defaultMode;
      const cwd =
        session && session.header && typeof session.header.cwd === 'string' && session.header.cwd.length > 0
          ? session.header.cwd
          : undefined;
      return { mode, workspaceRoot: cwd ?? home, ...(session ? { sessionId: session.id } : {}) };
    },
    overrideOf(session) {
      const row = session ? sessions.get(session.id) : undefined;
      if (!row) return undefined;
      return permissionKnobs(row).sandbox ?? undefined;
    },
  };

  const approval = {
    get config() {
      return { policy: permissionState.defaultApproval };
    },
    overrideOf(session) {
      const row = session ? sessions.get(session.id) : undefined;
      if (!row) return undefined;
      return permissionKnobs(row).approval ?? undefined;
    },
  };

  const permissionPresets = {
    get defaultPreset() {
      return derivePreset({ preset: null, sandbox: null, approval: null });
    },
    get names() {
      return Object.keys(SANDBOX_PRESETS);
    },
    catalog() {
      return {
        options: this.names.map((name) => ({ value: name, name })),
        defaultOptions: this.names.map((name) => ({ value: name, name })),
        defaultPreset: this.defaultPreset,
      };
    },
    resolve(name) {
      const spec = SANDBOX_PRESETS[name];
      if (!spec) throw new Error(`permission: unknown preset "${name}" (known: ${this.names.join(', ')})`);
      return { ...spec };
    },
    optionOf(name) {
      if (name === 'custom') {
        return { value: 'custom', name: 'Custom', description: 'Current sandbox and approval settings do not match a preset.' };
      }
      this.resolve(name);
      return { value: name, name };
    },
    current(session) {
      const row = session ? sessions.get(session.id) : undefined;
      if (!row) throw new Error('permission: session is not known to the fake projection');
      return rowPermissionValue(row);
    },
  };

  const userQuestions = {
    answer(agent, callId, answer) {
      calls.continuedAnswers.push({ sessionId: agent?.id, callId, answer: clone(answer) });
      if (fixture.continuedError !== undefined) throw fixture.continuedError;
      if (fixture.continuedResult !== undefined) return fixture.continuedResult;
      return true;
    },
  };
  const typertGateway = {
    pendingRemoteEvents,
    hasLiveClient: () => webPending.length > 0,
    cancelRemoteEvent(pending, error) {
      const eventId = pending?.frame?.eventId;
      if (!pendingRemoteEvents.has(eventId)) return;
      pendingRemoteEvents.delete(eventId);
      const index = webPending.findIndex((entry) => entry.pending === pending);
      if (index !== -1) webPending.splice(index, 1);
      calls.webCancelled.push({ event: pending.frame.event, eventId, agentId: pending.frame.agentId });
      pending.source.reject(error ?? new Error('cancelled'));
    },
  };

  const allServices = {
    sessionController,
    workspaceRegistry,
    directoryPickerController,
    directoryPicker,
    fileUploads,
    llm,
    agents: agentRegistry,
    sessionQuery,
    sessionSkillCatalog,
    commands,
    agentPresets,
    sessionTitle,
    agentDefaultModel,
    approval,
    sandboxPolicy,
    permissionPresets,
    userQuestions,
    typertGateway,
  };
  const omitted = new Set(omit);

  const ctx = {
    get(name) {
      if (omitted.has(name)) return undefined;
      return allServices[name];
    },
    on(eventName, listener, options = {}) {
      if (!listeners.has(eventName)) listeners.set(eventName, []);
      const list = listeners.get(eventName);
      if (options && options.prepend) list.unshift(listener);
      else list.push(listener);
      return () => {
        const current = listeners.get(eventName);
        if (!current) return;
        const index = current.indexOf(listener);
        if (index !== -1) current.splice(index, 1);
      };
    },
    effect(fn) {
      const disposer = fn();
      effects.push(disposer);
      return () => {};
    },
    logger(name) {
      return {
        debug: (...args) => logs.push(`[${name}] ${args.join(' ')}`),
        info: (...args) => logs.push(`[${name}] ${args.join(' ')}`),
        warn: (...args) => logs.push(`[${name}] ${args.join(' ')}`),
        error: (...args) => logs.push(`[${name}] ${args.join(' ')}`),
      };
    },
    async dispose() {
      for (const disposer of effects.splice(0).reverse()) {
        if (typeof disposer === 'function') await disposer();
      }
    },
  };

  // Registered before the plugin so its prepended listener runs first and
  // can call next() to forward to this web answerer (mimics dsh-api-remotes).
  ctx.on('approval/request', function (request, next) {
    if (!request?.agent) return next();
    return webForward('approval/request', request);
  });
  ctx.on('user-questions/request', function (request, next) {
    if (!request?.agent) return next();
    return webForward('user-questions/request', request);
  });

  const fixture = {
    home,
    projectA,
    projectB,
    baseTime,
    sessions,
    workspaces,
    archivedSessions,
    pinnedSessions,
    receipts,
    calls,
    logs,
    services: allServices,
    ctx,
    addWorkspace,
    addSession,
    appendEvent,
    setRunning,
    emitAssistantStream,
    setModelCatalog(next) {
      modelCatalog = clone(next ?? FAKE_MODEL_CATALOG);
    },
    setPermissionDefaults({ mode, approval: defaultApproval } = {}) {
      if (typeof mode === 'string' && mode.length > 0) permissionState.defaultMode = mode;
      if (typeof defaultApproval === 'string' && defaultApproval.length > 0) permissionState.defaultApproval = defaultApproval;
    },
    /** Simulate a cold/persisted session with no attached DSH Agent or Session. */
    detachAgent(sessionId) {
      agentsMap.delete(sessionId);
    },
    /**
     * Expose the real DSH session controller's `agents` selection API
     * (resolveAgent / selectForNextRequest / serializeImageAdmission) on the
     * fake sessionController. Tests that expect the session-local selection
     * path call this; otherwise the helper uses the controller.selectModel
     * compatibility fallback.
     */
    enableSessionLocalSelection() {
      sessionController.agents = sessionLocalAgentApi();
    },
    /** Re-attach a live DSH Agent/Session for a fixture session. */
    attachAgent(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) return;
      agentsMap.set(sessionId, {
        id: sessionId,
        session: { id: sessionId, header: { id: sessionId, cwd: row.header.cwd } },
        status: row.running ? 'running' : 'idle',
        agentPreset: row.agentPreset,
      });
    },
    /** Change the agent preset a (cold or live) session's scope resolves to. */
    setAgentPreset(sessionId, agentPreset) {
      const row = sessions.get(sessionId);
      if (!row) return;
      row.agentPreset = agentPreset;
      const agent = agentsMap.get(sessionId);
      if (agent) agent.agentPreset = agentPreset;
    },
    /** Fixture-only DSH command registry state (`global`, `presets`, `error`, `executeError`, `results`). */
    commandCatalog,
    permissionOf(sessionId) {
      const row = sessions.get(sessionId);
      return row ? { ...permissionKnobs(row), preset: rowPermissionValue(row) } : undefined;
    },
    /** Replace the user-invocable skill catalog the fake DSH skill service reports. */
    setSkills(next) {
      skillCatalogState.skills = Array.isArray(next)
        ? next
            .filter((skill) => skill && typeof skill === 'object' && typeof skill.name === 'string' && skill.name.length > 0)
            .map((skill) => ({
              name: skill.name,
              description: typeof skill.description === 'string' ? skill.description : '',
              modelInvocable: skill.modelInvocable !== false,
            }))
        : [];
    },
    /** Make the skill catalog throw a DSH RemoteError (null clears it). */
    setSkillCatalogError(code, message = 'skill listing failed') {
      skillCatalogState.error = typeof code === 'string' && code.length > 0 ? { code, message } : null;
    },
    emitCordisEvent(eventName, ...args) {
      emit(eventName, ...args);
    },
    beginTurn(sessionId, { turn, rpcId, text = '' } = {}) {
      setRunning(sessionId, true);
      appendEvent(sessionId, 'turn/start', { turn });
      appendEvent(sessionId, 'user/message', {
        id: `msg_u_${turn}`,
        role: 'user',
        source: { kind: 'user', ...(rpcId ? { rpcId } : {}) },
        content: text ? [{ type: 'text', text }] : [],
      });
    },
    appendAssistant(sessionId, { turn, step, text = '', reasoning = '', toolCalls = [] } = {}) {
      const content = [];
      if (reasoning) content.push({ type: 'reasoning', text: reasoning });
      if (text) content.push({ type: 'text', text });
      for (const call of toolCalls) content.push({ type: 'tool-call', id: call.callId, name: call.name, arguments: call.arguments ?? '{}' });
      return appendEvent(sessionId, 'assistant/message', {
        turn,
        step,
        message: { id: `msg_a_${turn}_${step}`, role: 'assistant', source: { kind: 'model', provider: 'deepseek-official', model: 'deepseek-flash' }, content },
        stream: [],
      });
    },
    appendToolCall(sessionId, { turn, step, callId, name, args = '{}' } = {}) {
      return appendEvent(sessionId, 'tool/call', { turn, step, callId, name, arguments: typeof args === 'string' ? args : JSON.stringify(args) });
    },
    appendToolResult(sessionId, { turn, step, callId, output = '', isError = false } = {}) {
      return appendEvent(sessionId, 'tool/result', {
        turn,
        step,
        message: { id: `msg_tr_${callId}`, role: 'tool', toolCallId: callId, ...(isError ? { isError: true } : {}), content: [{ type: 'text', text: output }] },
      });
    },
    endTurn(sessionId, { turn, reason = { kind: 'completed' } } = {}) {
      setRunning(sessionId, false);
      return appendEvent(sessionId, 'turn/end', { turn, reason });
    },
    requestApproval({ sessionId, toolName = 'bash', callId, reason, displayReason, signal } = {}) {
      const agent = agentsMap.get(sessionId);
      if (!agent) throw new Error(`unknown fake DSH session ${sessionId}`);
      const request = {
        agent,
        toolName,
        ...(callId !== undefined ? { callId } : {}),
        ...(reason !== undefined ? { reason } : {}),
        ...(displayReason !== undefined ? { displayReason } : {}),
        ...(signal !== undefined ? { signal } : {}),
      };
      return dispatchWaterfall('approval/request', request);
    },
    requestQuestion({ sessionId, questions, callId, timed = false, signal } = {}) {
      const agent = agentsMap.get(sessionId);
      if (!agent) throw new Error(`unknown fake DSH session ${sessionId}`);
      const request = {
        questions,
        agent,
        ...(callId !== undefined ? { wait: { callId, timed: timed === true } } : {}),
        ...(signal !== undefined ? { signal } : {}),
      };
      return dispatchWaterfall('user-questions/request', request);
    },
    webPending,
    setWebMode(mode) {
      webState.mode = mode;
    },
    setSearchMode(mode) {
      searchState.mode = mode;
    },
    setDirectoryPickerKind(kind) {
      directoryPickerState.kind = kind;
    },
    webAnswerApproval(outcome) {
      const index = webPending.findIndex((entry) => entry.event === 'approval/request');
      if (index === -1) return false;
      const [entry] = webPending.splice(index, 1);
      entry.pending.source.resolve(outcome);
      return true;
    },
    webAnswerQuestion(answer) {
      const index = webPending.findIndex((entry) => entry.event === 'user-questions/request');
      if (index === -1) return false;
      const [entry] = webPending.splice(index, 1);
      entry.pending.source.resolve(answer);
      return true;
    },
    emitQuestionReply({ sessionId, callId, answers = [] } = {}) {
      replySeq += 1;
      return appendEvent(sessionId, 'user/message', {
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
    continuedError: undefined,
    continuedResult: undefined,
    async cleanup() {
      await rm(home, { recursive: true, force: true });
    },
  };
  void wsA;
  return fixture;
}
