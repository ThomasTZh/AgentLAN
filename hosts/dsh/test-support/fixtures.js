/**
 * DSH host-services fixture for hosts/dsh tests.
 *
 * `createDshFixture()` implements the same `DshServices` seam as
 * src/cordis-services.js over in-memory sessions with real temp directories
 * for workspace browsing. Tests drive DSH session events, assistant stream
 * frames and workspace contents through the fixture helpers.
 */

import { mkdir, mkdtemp, readdir, rm, stat } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { HostError, createUploadId } from '../../shared/src/index.js';
import {
  buildSandboxPolicy,
  createDshHost,
  decodeDshModelId,
  encodeDshModelId,
  sandboxKnobsFromEvents,
  sandboxPresetOptions,
} from '../src/index.js';

export { decodeDshModelId, encodeDshModelId };

export { login, connectWs, httpRequest, uploadFiles } from '../../shared/test-support/harness.js';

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
              { id: 'low', name: 'Low' },
              { id: 'medium', name: 'Medium' },
              { id: 'high', name: 'High' },
            ],
            defaultEffort: 'low',
          },
        },
        {
          id: 'deepseek-pro',
          name: 'DeepSeek Pro',
          reasoning: {
            efforts: [
              { id: 'low', name: 'Low' },
              { id: 'high', name: 'High' },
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

function cloneCatalog(catalog = MODEL_CATALOG) {
  return JSON.parse(JSON.stringify(catalog));
}

function textOfContent(content) {
  return (Array.isArray(content) ? content : [])
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('');
}

/**
 * Create a DSH services fixture with a temp home, a workspace folder and two chats.
 *
 * @param {{ keep?: boolean }} [options]
 */
export async function createDshFixture({ keep = false } = {}) {
  const home = await mkdtemp(path.join(os.tmpdir(), 'agentlan-dsh-fixture-'));
  const projectA = path.join(home, 'proj-a');
  const projectB = path.join(home, 'proj-b');
  await mkdir(path.join(projectA, 'nested'), { recursive: true });
  await mkdir(path.join(projectB, 'deep', 'deeper'), { recursive: true });
  await mkdir(path.join(home, '.hidden'), { recursive: true });
  const dataDir = path.join(home, '.config', 'agentlan', 'dsh');
  const pinFile = path.join(dataDir, 'pin');
  const uploadsDir = path.join(dataDir, 'uploads');
  const baseTime = 1_700_000_000_000;

  const sessions = new Map();
  const workspaces = new Map(); // workspace id -> { id, path, title }
  const workspaceByPath = new Map();
  const subscribers = new Set();
  let modelCatalog = cloneCatalog();
  const calls = {
    listSessions: 0,
    searchSessions: [],
    createSession: [],
    prompt: [],
    cancel: [],
    clearedInbox: [],
    renameSession: [],
    archiveSession: [],
    pinSession: [],
    selectModel: [],
    saveUpload: [],
    buildPromptContent: [],
    readSessionEvents: [],
    cancelledForwarded: [],
    continuedAnswers: [],
    listSkills: 0,
    listCommands: 0,
    executeCommand: [],
  };
  let skills = [];
  let skillsError = null;
  let commands = [];
  let commandsError = null;
  let sessionSeq = 0;
  let workspaceSeq = 0;
  let uploadSeq = 0;
  let receiptSeq = 0;
  let webSeq = 0;
  let replySeq = 0;
  const searches = [];
  const interactionHandlers = new Set();
  const webPending = [];
  const webState = { mode: 'pending' };
  const teamStates = new Map();
  const inboxes = new Map();

  function inboxOf(sessionId) {
    let inbox = inboxes.get(sessionId);
    if (!inbox) {
      inbox = { nextTurn: [], nextStep: [] };
      inboxes.set(sessionId, inbox);
    }
    return inbox;
  }

  // DSH's permission model in miniature (see hosts/dsh/src/sandbox.js): the
  // sandbox-policy service owns the file-effect mode + workspace root, the
  // approval service owns ask/never, and permission-presets bundles both. A
  // session's durable sandbox/mode + approval/policy + permission/preset
  // events are its overrides; effective = override ?? deployment default.
  const SANDBOX_PRESETS = Object.freeze({
    'read-only': { sandbox: 'read-only', approval: 'ask' },
    'workspace-write': { sandbox: 'workspace-write', approval: 'ask' },
    'danger-full-access': { sandbox: 'danger-full-access', approval: 'never' },
  });
  const permissionState = { defaultMode: 'workspace-write', defaultApproval: 'ask' };

  function derivePreset(knobs) {
    const sandbox = knobs.mode ?? permissionState.defaultMode;
    const approval = knobs.approval ?? permissionState.defaultApproval;
    const matches = (spec) => spec.sandbox === sandbox && spec.approval === approval;
    if (typeof knobs.preset === 'string') {
      const spec = SANDBOX_PRESETS[knobs.preset];
      if (spec && matches(spec)) return knobs.preset;
    }
    for (const [name, spec] of Object.entries(SANDBOX_PRESETS)) if (matches(spec)) return name;
    return 'custom';
  }

  const fakePresets = {
    catalog() {
      const names = Object.keys(SANDBOX_PRESETS);
      return {
        options: names.map((name) => ({ value: name, name })),
        defaultOptions: names.map((name) => ({ value: name, name })),
        defaultPreset: derivePreset({}),
      };
    },
    resolve(name) {
      const spec = SANDBOX_PRESETS[name];
      if (!spec) throw new Error(`permission: unknown preset "${name}"`);
      return { ...spec };
    },
    optionOf(name) {
      if (name === 'custom') return { value: 'custom', name: 'Custom' };
      this.resolve(name);
      return { value: name, name };
    },
  };

  function sandboxFromEvents(events, cwd) {
    const knobs = sandboxKnobsFromEvents(events) ?? {};
    const mode = knobs.mode ?? permissionState.defaultMode;
    const approval = knobs.approval ?? permissionState.defaultApproval;
    const preset = derivePreset({ ...knobs, mode, approval });
    return buildSandboxPolicy({ mode, workspaceRoot: cwd, approval, preset, presetsService: fakePresets });
  }

  function hostSandboxPolicy() {
    const preset = derivePreset({});
    const spec = SANDBOX_PRESETS[preset] ?? { sandbox: permissionState.defaultMode, approval: permissionState.defaultApproval };
    return buildSandboxPolicy({
      mode: spec.sandbox,
      workspaceRoot: home,
      approval: spec.approval,
      preset,
      presets: sandboxPresetOptions(fakePresets),
      presetsService: fakePresets,
    });
  }

  function fakeWebNext(eventName, request) {
    if (webState.mode === 'unavailable') {
      if (eventName === 'approval/request') return Promise.resolve('unavailable');
      return Promise.reject(
        Object.assign(new Error('no user-questions answerer accepted the request'), { name: 'UserQuestionError', code: 'NO_PROVIDER' }),
      );
    }
    return new Promise((resolve, reject) => {
      webSeq += 1;
      const entry = { id: `web_${webSeq}`, event: eventName, request, resolve, reject, settled: false };
      webPending.push(entry);
      const signal = request?.signal;
      if (signal) {
        const onAbort = () => {
          if (entry.settled) return;
          entry.settled = true;
          const index = webPending.indexOf(entry);
          if (index !== -1) webPending.splice(index, 1);
          reject(signal.reason ?? new Error('request aborted'));
        };
        if (signal.aborted) onAbort();
        else signal.addEventListener('abort', onAbort, { once: true });
      }
    });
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
      return fakeWebNext(eventName, request);
    };
    return next();
  }

  function registerWorkspace(workspacePath, title) {
    const resolved = path.resolve(workspacePath);
    if (workspaceByPath.has(resolved)) return workspaceByPath.get(resolved);
    workspaceSeq += 1;
    const workspace = { id: `ws_${workspaceSeq}`, path: resolved, title: title ?? path.basename(resolved) };
    workspaces.set(workspace.id, workspace);
    workspaceByPath.set(resolved, workspace);
    return workspace;
  }

  function addSession({ sessionId, title, workspacePath, createdAt, updatedAt, events, sandboxListHidden = false } = {}) {
    sessionSeq += 1;
    const id = sessionId ?? `s_${sessionSeq}`;
    const resolvedPath = path.resolve(workspacePath ?? projectA);
    const workspace = workspaceByPath.get(resolvedPath) ?? registerWorkspace(resolvedPath);
    const row = {
      sessionId: id,
      title: title ?? '',
      cwd: workspace.path,
      workspaceId: workspace.id,
      workspacePath: workspace.path,
      workspaceTitle: workspace.title,
      createdAt: createdAt ?? baseTime,
      updatedAt: updatedAt ?? baseTime,
      running: false,
      pinned: false,
      archived: false,
      blank: false,
      selectedModel: { provider: 'deepseek-official', model: 'deepseek-flash', reasoningEffort: 'low' },
      events: Array.isArray(events) ? [...events] : [],
      seq: -1,
      time: baseTime,
      // Mimics a cold list row whose projection cache has no permission hint
      // (the effective policy is only known from the durable log on open).
      sandboxListHidden: sandboxListHidden === true,
    };
    for (const event of row.events) {
      if (typeof event.seq === 'number' && event.seq > row.seq) row.seq = event.seq;
      if (typeof event.time === 'number' && event.time > row.time) row.time = event.time;
    }
    sessions.set(id, row);
    return row;
  }

  const wsA = registerWorkspace(projectA, 'proj-a');
  registerWorkspace(projectB, 'proj-b');
  addSession({ sessionId: 's1', title: 'First chat', workspacePath: projectA, createdAt: baseTime, updatedAt: baseTime + 5000 });
  addSession({ sessionId: 's2', title: 'Second chat', workspacePath: projectB, createdAt: baseTime + 1000, updatedAt: baseTime + 6000 });

  function notify(sessionId, event) {
    for (const handler of [...subscribers]) {
      try {
        handler.onSessionEvent?.(sessionId, event);
      } catch {
        // fixture subscribers are adapter callbacks; failures surface in the adapter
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
    for (const handler of [...subscribers]) {
      try {
        handler.onAssistantStream?.(sessionId, frame);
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
    row.running = running;
    for (const handler of [...subscribers]) {
      try {
        handler.onAgentStatus?.(sessionId, running);
      } catch {
        // ignore
      }
    }
  }

  function contentText(content) {
    return (Array.isArray(content) ? content : [])
      .map((part) => {
        if (part?.type === 'text') return part.text ?? '';
        if (part?.type === 'image') return part.name ?? 'image';
        if (part?.type === 'file') return part.receiptId ?? 'file';
        return '';
      })
      .join('\n');
  }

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
      agentTeams: true,
    },

    async readTeamState(sessionId) {
      const state = teamStates.get(sessionId);
      return state === undefined ? null : JSON.parse(JSON.stringify(state));
    },

    async listSkills(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      calls.listSkills += 1;
      if (skillsError !== null) throw new HostError(skillsError.code, skillsError.message);
      return skills.map((skill) => ({ ...skill }));
    },

    async listCommands(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      calls.listCommands += 1;
      if (commandsError !== null) throw new HostError(commandsError.code, commandsError.message);
      return commands.map((command) => ({
        name: command.name,
        description: command.description ?? '',
        ...(typeof command.definitionId === 'string' ? { definitionId: command.definitionId } : {}),
      }));
    },

    async executeCommand({ sessionId, line, attachments = [] } = {}) {
      calls.executeCommand.push({ sessionId, line, attachments });
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      const trimmed = String(line ?? '').trim();
      const match = /^\/([a-z][a-z0-9_-]*)(?=$|[\t\n\r ])/u.exec(trimmed);
      if (!match) return undefined;
      const command = commands.find((candidate) => candidate.name === match[1]);
      if (!command) return undefined;
      if (typeof command.handler === 'function') return command.handler({ sessionId, line: trimmed, attachments });
      if (command.failure) throw new HostError(command.failure.code ?? 'bad-request', command.failure.message ?? 'The DSH command failed.');
      if (command.throwError) throw new Error('DSH command handler exploded');
      const result = command.result ?? { kind: 'success' };
      return { ...result };
    },

    async listSessions() {
      calls.listSessions += 1;
      return [...sessions.values()].map((row) => ({
        sessionId: row.sessionId,
        title: row.title,
        cwd: row.cwd,
        workspaceId: row.workspaceId,
        workspacePath: row.workspacePath,
        workspaceTitle: row.workspaceTitle,
        createdAt: row.createdAt,
        updatedAt: row.updatedAt,
        running: row.running,
        pinned: row.pinned,
        archived: row.archived,
        blank: row.blank,
        selectedModel: row.selectedModel ? { ...row.selectedModel } : undefined,
        ...(row.sandboxListHidden ? {} : { sandbox: sandboxFromEvents(row.events, row.cwd) }),
      }));
    },

    hostSandboxPolicy() {
      return hostSandboxPolicy();
    },

    sessionSandboxPolicy(sessionId, { events, cwd } = {}) {
      const row = sessions.get(sessionId);
      const log = Array.isArray(events) ? events : row?.events;
      const root = typeof cwd === 'string' && cwd.length > 0 ? cwd : row?.cwd;
      if (!Array.isArray(log)) return null;
      return sandboxFromEvents(log, root);
    },

    async getSession(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) return null;
      const all = await services.listSessions();
      return all.find((entry) => entry.sessionId === sessionId) ?? null;
    },

    async searchSessions(query) {
      calls.searchSessions.push(query);
      const needle = query.toLowerCase();
      const hits = [];
      for (const row of sessions.values()) {
        let snippet;
        for (const event of row.events) {
          let text = '';
          if (event.type === 'user/message') text = textOfContent(event.data?.content);
          else if (event.type === 'assistant/message') text = textOfContent(event.data?.message?.content);
          else if (event.type === 'tool/result') text = textOfContent(event.data?.message?.content);
          if (!text) continue;
          const index = text.toLowerCase().indexOf(needle);
          if (index === -1) continue;
          const start = Math.max(0, index - 60);
          snippet = text.slice(start, start + 200);
          break;
        }
        if (snippet !== undefined) hits.push({ sessionId: row.sessionId, snippet });
      }
      searches.push({ query, hits });
      return hits.slice(0, 20);
    },

    async createSession({ workspaceId, cwd, selection } = {}) {
      calls.createSession.push({ workspaceId, cwd, selection });
      let workspace;
      if (workspaceId) {
        workspace = [...workspaces.values()].find((entry) => entry.id === workspaceId);
        if (!workspace) throw new HostError('not-found', 'That workspace no longer exists.');
      } else if (cwd) {
        workspace = workspaceByPath.get(path.resolve(cwd));
        if (!workspace) throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
      } else {
        throw new HostError('workspace-invalid', 'A workspace is required.');
      }
      const row = addSession({ title: '', workspacePath: workspace.path, createdAt: Date.now(), updatedAt: Date.now() });
      row.blank = true;
      if (selection) {
        // Like DSH's selectModel, a missing effort materializes the model's
        // reasoning.defaultEffort when one exists.
        const group = modelCatalog.groups.find((entry) => entry.id === selection.provider);
        const entry = group?.models.find((candidate) => candidate.id === selection.model);
        const effort = selection.reasoningEffort ?? entry?.reasoning?.defaultEffort;
        row.selectedModel = {
          provider: selection.provider,
          model: selection.model,
          ...(effort ? { reasoningEffort: effort } : {}),
        };
      } else if (
        modelCatalog.default &&
        typeof modelCatalog.default.provider === 'string' &&
        typeof modelCatalog.default.model === 'string'
      ) {
        // No selection: DSH creates from its own agentDefaultModel default.
        row.selectedModel = {
          provider: modelCatalog.default.provider,
          model: modelCatalog.default.model,
          ...(modelCatalog.default.reasoningEffort ? { reasoningEffort: modelCatalog.default.reasoningEffort } : {}),
        };
      } else {
        row.selectedModel = undefined;
      }
      return { sessionId: row.sessionId };
    },

    async readSessionEvents(sessionId) {
      calls.readSessionEvents.push(sessionId);
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      return { events: row.events.map((event) => ({ ...event })) };
    },

    async prompt(sessionId, { requestId, content, mode = 'queue' }) {
      const row = rowOf(sessionId);
      const normalizedMode = mode === 'steer' ? 'steer' : 'queue';
      calls.prompt.push({ sessionId, requestId, mode: normalizedMode, content });
      // Model DSH's follow-up inbox while a turn is active: queue waits for
      // the next turn and steer waits for the next step of the open turn.
      if (row.running) {
        const inbox = inboxOf(sessionId);
        const queue = normalizedMode === 'steer' ? inbox.nextStep : inbox.nextTurn;
        queue.push({ requestId, mode: normalizedMode, content: content.map((part) => ({ ...part })) });
      }
      return { accepted: true };
    },

    async cancel(sessionId) {
      calls.cancel.push(sessionId);
      const row = sessions.get(sessionId);
      if (!row) throw new HostError('not-found', 'Chat not found.');
      const wasRunning = row.running;
      const inbox = inboxOf(sessionId);
      calls.clearedInbox.push({
        sessionId,
        nextTurn: inbox.nextTurn.map((entry) => entry.requestId),
        nextStep: inbox.nextStep.map((entry) => entry.requestId),
      });
      inbox.nextTurn = [];
      inbox.nextStep = [];
      return { stopped: wasRunning };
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
        ...(reasoningEffort ?? entry.reasoning?.defaultEffort
          ? { reasoningEffort: reasoningEffort ?? entry.reasoning?.defaultEffort }
          : {}),
      };
      row.selectedModel = { ...selected };
      // Real DSH appends a durable `model/selection` event for the new choice.
      emit(sessionId, 'model/selection', { ...selected });
      return { selected: { ...selected } };
    },

    async listWorkspaces() {
      return [...workspaces.values()].map((workspace) => ({ ...workspace }));
    },

    async browseDirectories(requestedPath) {
      const target = path.resolve(requestedPath ?? home);
      let info;
      try {
        info = await stat(target);
      } catch {
        throw new HostError('not-found', 'That folder does not exist.');
      }
      if (!info.isDirectory()) throw new HostError('workspace-invalid', 'That path is not a folder.');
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
      const workspace = workspaceByPath.get(resolved) ?? registerWorkspace(resolved);
      return { workspaceId: workspace.id, path: workspace.path, title: workspace.title };
    },

    async saveUpload({ sessionId, kind, filename, mime, data }) {
      rowOf(sessionId);
      calls.saveUpload.push({ sessionId, kind, filename, mime, size: data.length });
      uploadSeq += 1;
      const id = createUploadId();
      const name = path.basename(filename || 'file');
      if (kind === 'image') {
        return {
          attachment: { id, name, mime: mime || 'image/png', size: data.length, kind: 'image', sha256: 'fixture-sha' },
          ref: { type: 'image', data: data.toString('base64'), mediaType: mime || 'image/png', name },
        };
      }
      receiptSeq += 1;
      const receiptId = `rcpt_${receiptSeq}`;
      return {
        attachment: { id, name, mime: mime || 'application/octet-stream', size: data.length, kind: 'file', sha256: 'fixture-sha' },
        ref: { type: 'file', receiptId },
      };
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

    cancelForwardedInteraction({ event, request } = {}) {
      const index = webPending.findIndex((entry) => !entry.settled && entry.event === event && entry.request === request);
      if (index === -1) return false;
      const [entry] = webPending.splice(index, 1);
      entry.settled = true;
      calls.cancelledForwarded.push({ event, agentId: request?.agent?.id ?? null });
      entry.reject(new Error('cancelled by AgentLAN'));
      return true;
    },

    async answerContinuedQuestion({ sessionId, callId, answer } = {}) {
      calls.continuedAnswers.push({ sessionId, callId, answer });
      if (fixture.continuedAnswerError) throw fixture.continuedAnswerError;
      if (fixture.continuedAnswerResult !== undefined) return fixture.continuedAnswerResult;
      return true;
    },
  };

  // Fixture-only helpers used by tests to drive DSH behavior.
  const fixture = {
    home,
    projectA,
    projectB,
    dataDir,
    pinFile,
    uploadsDir,
    sessions,
    workspaces,
    calls,
    services,
    baseTime,
    modelId: (provider, model) => encodeDshModelId(provider, model),
    decodeModelId: decodeDshModelId,
    emit,
    emitStream,
    setRunning,
    addSession,
    /** Pending follow-up inbox (queue = next turn, steer = next step). */
    inbox(sessionId) {
      const inbox = inboxOf(sessionId);
      return JSON.parse(JSON.stringify(inbox));
    },
    /**
     * Deliver the oldest pending follow-up as DSH would: steer is admitted
     * into the open turn without a new turn/start; queue starts a new turn
     * and then appends the durable user message.
     */
    deliverFollowUp(sessionId, { mode = 'queue', turn } = {}) {
      const row = rowOf(sessionId);
      const inbox = inboxOf(sessionId);
      const queue = mode === 'steer' ? inbox.nextStep : inbox.nextTurn;
      const entry = queue.shift();
      if (!entry) throw new Error(`fixture: no pending ${mode} follow-up for ${sessionId}`);
      let targetTurn = turn;
      if (mode === 'queue') {
        if (!Number.isFinite(targetTurn)) {
          let maxTurn = 0;
          for (const event of row.events) {
            if (event.type === 'turn/start' && Number.isFinite(event.data?.turn)) {
              maxTurn = Math.max(maxTurn, event.data.turn);
            }
          }
          targetTurn = maxTurn + 1;
        }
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
      const userEvent = emit(sessionId, 'user/message', {
        id: `msg_${entry.requestId}`,
        role: 'user',
        source: { kind: 'user', rpcId: entry.requestId },
        content: entry.content,
      });
      return {
        sessionId,
        mode,
        turn: targetTurn,
        requestId: entry.requestId,
        text: contentText(entry.content),
        event: userEvent,
      };
    },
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
    /** Make `listSkills` throw a HostError of the given code (null clears it). */
    setSkillError(code, message = 'The DSH skill catalog failed.') {
      skillsError = typeof code === 'string' && code.length > 0 ? { code, message } : null;
    },
    /** Replace the DSH host command catalog `listCommands` reports. */
    setCommands(next) {
      commands = Array.isArray(next)
        ? next
            .filter((command) => command && typeof command === 'object' && typeof command.name === 'string' && command.name.length > 0)
            .map((command) => ({ ...command }))
        : [];
    },
    /** Make `listCommands` throw a HostError of the given code (null clears it). */
    setCommandError(code, message = 'The DSH command catalog failed.') {
      commandsError = typeof code === 'string' && code.length > 0 ? { code, message } : null;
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
    /** The fake host default policy, matching services.hostSandboxPolicy(). */
    hostSandboxPolicy() {
      return hostSandboxPolicy();
    },
    /** A session's current effective policy, matching its SessionSummary.sandbox. */
    sessionSandbox(sessionId) {
      const row = sessions.get(sessionId);
      if (!row) throw new Error(`fixture: unknown session ${sessionId}`);
      return sandboxFromEvents(row.events, row.cwd);
    },
    /** Append a DSH permission switch: preset + knob events, like /permission. */
    setSessionPermission(sessionId, { preset, mode, approval } = {}) {
      const row = sessions.get(sessionId);
      if (!row) throw new Error(`fixture: unknown session ${sessionId}`);
      if (typeof preset === 'string') emit(sessionId, 'permission/preset', { preset });
      if (typeof mode === 'string') emit(sessionId, 'sandbox/mode', { mode });
      if (typeof approval === 'string') emit(sessionId, 'approval/policy', { policy: approval });
      return sandboxFromEvents(row.events, row.cwd);
    },
    emitCatalogChanged() {
      for (const handler of [...subscribers]) {
        try {
          handler.onCatalogChanged?.();
        } catch {
          // fixture subscribers are adapter callbacks; failures surface in the adapter
        }
      }
    },
    emitError(error, context) {
      for (const handler of [...subscribers]) {
        try {
          handler.onError?.(error, context);
        } catch {
          // ignore
        }
      }
    },
    beginTurn(sessionId, { turn, rpcId, text = '', attachments, time } = {}) {
      setRunning(sessionId, true);
      emit(sessionId, 'turn/start', { turn });
      const content = [];
      if (text) content.push({ type: 'text', text });
      for (const attachment of attachments ?? []) content.push(attachment);
      emit(sessionId, 'user/message', {
        id: `msg_user_${turn}`,
        role: 'user',
        source: { kind: 'user', ...(rpcId ? { rpcId } : {}) },
        content,
      });
    },
    appendAssistant(sessionId, { turn, step, messageId, text = '', reasoning = '', toolCalls = [], provider = 'deepseek-official', model = 'deepseek-flash', interrupted = false, time } = {}) {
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
    },
    appendToolCall(sessionId, { turn, step, callId, name, args = '{}' } = {}) {
      return emit(sessionId, 'tool/call', { turn, step, callId, name, arguments: typeof args === 'string' ? args : JSON.stringify(args) });
    },
    appendToolResult(sessionId, { turn, step, callId, output = '', isError = false, meta, content } = {}) {
      return emit(sessionId, 'tool/result', {
        turn,
        step,
        message: {
          id: `msg_tool_${callId}`,
          role: 'tool',
          source: { kind: 'tool', callId },
          toolCallId: callId,
          ...(isError ? { isError: true } : {}),
          content: content ?? [{ type: 'text', text: output }],
        },
        ...(meta !== undefined ? { meta } : {}),
      });
    },
    /** Set or clear the fixture's built-in Agent Teams state for one Session. */
    setTeamState(sessionId, state) {
      if (state === null || state === undefined) teamStates.delete(sessionId);
      else teamStates.set(sessionId, JSON.parse(JSON.stringify(state)));
    },
    getTeamState(sessionId) {
      const state = teamStates.get(sessionId);
      return state === undefined ? null : JSON.parse(JSON.stringify(state));
    },
    appendAttempt(sessionId, { turn, step, stream = [] } = {}) {
      return emit(sessionId, 'assistant/attempt', { turn, step, stream });
    },
    endTurn(sessionId, { turn, reason = { kind: 'completed' } } = {}) {
      setRunning(sessionId, false);
      return emit(sessionId, 'turn/end', { turn, reason });
    },
    async requestApproval({ sessionId, toolName = 'bash', callId, reason, displayReason, signal } = {}) {
      rowOf(sessionId);
      const agent = { id: sessionId, session: { id: sessionId } };
      const request = {
        agent,
        toolName,
        ...(callId !== undefined ? { callId } : {}),
        ...(reason !== undefined ? { reason } : {}),
        ...(displayReason !== undefined ? { displayReason } : {}),
        ...(signal !== undefined ? { signal } : {}),
      };
      return dispatchInteraction('approval/request', request);
    },
    async requestQuestion({ sessionId, questions, callId, timed = false, signal } = {}) {
      rowOf(sessionId);
      const agent = { id: sessionId, session: { id: sessionId } };
      const request = {
        questions,
        agent,
        ...(callId !== undefined ? { wait: { callId, timed: timed === true } } : {}),
        ...(signal !== undefined ? { signal } : {}),
      };
      return dispatchInteraction('user-questions/request', request);
    },
    webPending,
    setWebMode(mode) {
      webState.mode = mode;
    },
    webAnswerApproval(outcome) {
      const entry = webPending.find((item) => !item.settled && item.event === 'approval/request');
      if (!entry) return false;
      entry.settled = true;
      webPending.splice(webPending.indexOf(entry), 1);
      entry.resolve(outcome);
      return true;
    },
    webAnswerQuestion(answer) {
      const entry = webPending.find((item) => !item.settled && item.event === 'user-questions/request');
      if (!entry) return false;
      entry.settled = true;
      webPending.splice(webPending.indexOf(entry), 1);
      entry.resolve(answer);
      return true;
    },
    emitQuestionReply({ sessionId, callId, answers = [], questions = [] } = {}) {
      replySeq += 1;
      return emit(sessionId, 'user/message', {
        id: `msg_reply_${replySeq}`,
        role: 'user',
        source: { kind: 'user-question-reply', callId, outcome: 'answered' },
        content: [
          {
            type: 'text',
            text: JSON.stringify({
              kind: 'answer_to_pending_question',
              tool: 'ask_user_question',
              callId,
              questions,
              answers,
            }),
          },
        ],
      });
    },
    continuedAnswerError: undefined,
    continuedAnswerResult: undefined,
    async cleanup() {
      if (!keep) await rm(home, { recursive: true, force: true });
    },
    rowOf,
    textOfContent,
    contentText,
  };
  return fixture;
}

/**
 * Start the DSH host over a fixture with captured logger and pairing output.
 */
export async function startDshTestHost({ fixture, config = {}, env = {}, stopTimeoutMs } = {}) {
  const dshFixture = fixture ?? (await createDshFixture());
  const logs = [];
  const printed = [];
  const logger = {
    debug: (...args) => logs.push(JSON.stringify(args)),
    info: (...args) => logs.push(JSON.stringify(args)),
    warn: (...args) => logs.push(JSON.stringify(args)),
    error: (...args) => logs.push(JSON.stringify(args)),
  };
  const state = await createDshHost({
    services: dshFixture.services,
    config: {
      port: 0,
      bind: '127.0.0.1',
      name: 'Test DSH',
      home: dshFixture.home,
      roots: [dshFixture.home],
      pinFile: dshFixture.pinFile,
      dataDir: dshFixture.dataDir,
      printPairing: false,
      mdns: false,
      ...config,
    },
    env,
    deps: { logger, print: (text) => printed.push(text), ...(stopTimeoutMs !== undefined ? { stopTimeoutMs } : {}) },
  });
  const baseUrl = `http://127.0.0.1:${state.host.port}`;
  return {
    ...state,
    fixture: dshFixture,
    pin: state.host.auth.getPin(),
    baseUrl,
    wsUrl: `ws://127.0.0.1:${state.host.port}/agentlan/v1/ws`,
    logs,
    printed,
    async close() {
      await state.stop();
      await dshFixture.cleanup();
    },
  };
}
