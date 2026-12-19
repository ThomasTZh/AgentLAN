/**
 * AgentLAN host adapter for DSH.
 *
 * Sits between the shared AgentLAN host server (`hosts/shared`) and a
 * `DshServices` object that exposes the DSH host services (session
 * controller, workspace registry, directory picker, file uploads, live events).
 * The Cordis binding lives in `cordis-services.js`; tests supply fixture
 * services with the same shape.
 */

import { randomBytes } from 'node:crypto';
import path from 'node:path';
import {
  HostError,
  InteractionStore,
  createLogger,
  expandHome,
  isPathInside,
  isPlainObject,
  modelThinkingIds,
  normalizeAttachment,
  normalizeSessionSummary,
  normalizeWorkspace,
  resolveModelThinking,
  notSupportedError,
  validateInteractionAnswer,
} from '../../shared/src/index.js';
import { computeDshCapabilities, resolveDshConfig } from './config.js';
import {
  approvalAnswerFromOutcome,
  approvalOutcomeFromAnswer,
  normalizeApprovalRequest,
  normalizeQuestionRequest,
  parseQuestionReply,
  questionAnswerFromDsh,
  questionAnswerToDsh,
  questionInteractionId,
  sessionIdOfRequest,
} from './interactions.js';
import {
  TranscriptState,
  maxEventSeq,
  openTurnFromEvents,
  userItemIdForRequest,
  mapTurnEndReason,
} from './transcript.js';

export const DEFAULT_LIST_LIMIT = 100;
export const DEFAULT_SEARCH_LIMIT = 20;
export const MAX_PENDING_UPLOADS = 64;

function createDeferred() {
  let resolveFn;
  let rejectFn;
  const promise = new Promise((resolve, reject) => {
    resolveFn = resolve;
    rejectFn = reject;
  });
  let done = false;
  return {
    promise,
    resolve(value) {
      if (done) return;
      done = true;
      resolveFn(value);
    },
    reject(error) {
      if (done) return;
      done = true;
      rejectFn(error);
    },
  };
}

/** Encode a DSH provider/model pair as an AgentLAN model id. */
export function encodeDshModelId(provider, model) {
  return `${encodeURIComponent(String(provider))}/${encodeURIComponent(String(model))}`;
}

/** Decode an AgentLAN model id into a DSH provider/model pair, or null. */
export function decodeDshModelId(id) {
  if (typeof id !== 'string') return null;
  const slash = id.indexOf('/');
  if (slash <= 0 || slash === id.length - 1) return null;
  try {
    const provider = decodeURIComponent(id.slice(0, slash));
    const model = decodeURIComponent(id.slice(slash + 1));
    if (provider.length === 0 || model.length === 0) return null;
    return { provider, model };
  } catch {
    return null;
  }
}

/**
 * Convert the DSH model catalog into AgentLAN hello catalogs and lookup maps.
 *
 * @param {object} rawCatalog DSH ModelCatalog: { default, groups: [{id, name, models: [{id, name, reasoning?: {efforts, defaultEffort}}]}] }
 */
export function buildCatalogPresentation(rawCatalog) {
  const groups = Array.isArray(rawCatalog?.groups) ? rawCatalog.groups : [];
  const models = [];
  const modelMap = new Map();
  const thinking = [];
  const thinkingIds = new Set();

  for (const group of groups) {
    if (!isPlainObject(group) || typeof group.id !== 'string' || group.id.length === 0) continue;
    const providerLabel = typeof group.name === 'string' && group.name.length > 0 ? group.name : group.id;
    for (const model of Array.isArray(group.models) ? group.models : []) {
      if (!isPlainObject(model) || typeof model.id !== 'string' || model.id.length === 0) continue;
      const id = encodeDshModelId(group.id, model.id);
      if (modelMap.has(id)) continue;
      const efforts = Array.isArray(model.reasoning?.efforts)
        ? model.reasoning.efforts.filter((effort) => isPlainObject(effort) && typeof effort.id === 'string' && effort.id.length > 0)
        : [];
      const label = typeof model.name === 'string' && model.name.length > 0 ? model.name : model.id;
      const modelThinking = efforts.map((effort) => ({
        id: effort.id,
        label: typeof effort.name === 'string' && effort.name.length > 0 ? effort.name : effort.id,
      }));
      const defaultEffort =
        typeof model.reasoning?.defaultEffort === 'string' &&
        modelThinking.some((level) => level.id === model.reasoning.defaultEffort)
          ? model.reasoning.defaultEffort
          : undefined;
      const entry = {
        id,
        label,
        provider: providerLabel,
        supportsThinking: modelThinking.length > 0,
        thinking: modelThinking,
        ...(defaultEffort ? { defaultThinking: defaultEffort } : {}),
      };
      models.push(entry);
      modelMap.set(id, {
        provider: group.id,
        model: model.id,
        providerLabel,
        label,
        thinking: modelThinking,
        ...(defaultEffort ? { defaultThinking: defaultEffort } : {}),
      });
      for (const level of modelThinking) {
        if (thinkingIds.has(level.id)) continue;
        thinkingIds.add(level.id);
        thinking.push({ ...level });
      }
    }
  }

  let defaultSelection = null;
  if (
    isPlainObject(rawCatalog?.default) &&
    typeof rawCatalog.default.provider === 'string' &&
    rawCatalog.default.provider.length > 0 &&
    typeof rawCatalog.default.model === 'string' &&
    rawCatalog.default.model.length > 0
  ) {
    defaultSelection = {
      provider: rawCatalog.default.provider,
      model: rawCatalog.default.model,
      ...(typeof rawCatalog.default.reasoningEffort === 'string' && rawCatalog.default.reasoningEffort.length > 0
        ? { reasoningEffort: rawCatalog.default.reasoningEffort }
        : {}),
    };
  }

  return {
    models,
    thinking,
    modelMap,
    defaultSelection,
    defaultModel: defaultSelection ? encodeDshModelId(defaultSelection.provider, defaultSelection.model) : undefined,
    defaultThinking: defaultSelection?.reasoningEffort,
  };
}

/** DSH host session row consumed by the adapter (see README for the seam contract). */
function normalizeInfoRow(raw) {
  if (!isPlainObject(raw) || typeof raw.sessionId !== 'string' || raw.sessionId.length === 0) return null;
  return {
    sessionId: raw.sessionId,
    title: typeof raw.title === 'string' ? raw.title : '',
    cwd: typeof raw.cwd === 'string' ? raw.cwd : undefined,
    workspaceId: typeof raw.workspaceId === 'string' ? raw.workspaceId : undefined,
    workspacePath: typeof raw.workspacePath === 'string' ? raw.workspacePath : undefined,
    workspaceTitle: typeof raw.workspaceTitle === 'string' ? raw.workspaceTitle : undefined,
    createdAt: typeof raw.createdAt === 'number' ? raw.createdAt : undefined,
    updatedAt: typeof raw.updatedAt === 'number' ? raw.updatedAt : undefined,
    running: raw.running === true,
    pinned: raw.pinned === true,
    archived: raw.archived === true,
    blank: raw.blank === true,
    selectedModel: isPlainObject(raw.selectedModel) ? { ...raw.selectedModel } : undefined,
  };
}

/** The AgentLAN host adapter over DSH host services. */
export class DshAdapter {
  /**
   * @param {{
   *   services: object,
   *   config?: object,
   *   env?: NodeJS.ProcessEnv,
   *   logger?: object,
   *   now?: () => number,
   * }} options
   */
  constructor({ services, config, env, logger, now = Date.now } = {}) {
    if (!services || typeof services !== 'object') throw new TypeError('DshAdapter needs a services object');
    this.services = services;
    this.config = resolveDshConfig(config ?? {}, env ?? process.env);
    this.now = now;
    this.logger = logger ?? createLogger({ name: 'agentlan:dsh', level: 'silent' });
    this.home = this.config.home;
    this.roots = this.config.roots;
    this.host = null;
    this.capabilities = null;
    this.catalog = buildCatalogPresentation(null);
    this.started = false;
    this.subscription = null;
    this.pairingHandler = null;

    this.infoCache = new Map();
    this.transcripts = new Map();
    this.runs = new Map();
    this.turnRuns = new Map();
    this.lastSeq = new Map();
    this.uploads = new Map();
    this.queues = new Map();
    this.interactions = new InteractionStore({ now });
    this.interactionRecords = new Map();
    this.interactionSubscription = null;

    // The shared host server validates that the adapter is a plain object, so
    // it receives this bound handler map instead of the class instance.
    this.hostAdapter = {
      sessionsList: (params, ctx) => this.sessionsList(params, ctx),
      sessionsSearch: (params, ctx) => this.sessionsSearch(params, ctx),
      sessionsCreate: (params, ctx) => this.sessionsCreate(params, ctx),
      sessionsOpen: (params, ctx) => this.sessionsOpen(params, ctx),
      sessionsRename: (params, ctx) => this.sessionsRename(params, ctx),
      sessionsDelete: (params, ctx) => this.sessionsDelete(params, ctx),
      sessionsArchive: (params, ctx) => this.sessionsArchive(params, ctx),
      sessionsPin: (params, ctx) => this.sessionsPin(params, ctx),
      sessionPrompt: (params, ctx) => this.sessionPrompt(params, ctx),
      sessionStop: (params, ctx) => this.sessionStop(params, ctx),
      sessionSetModel: (params, ctx) => this.sessionSetModel(params, ctx),
      sessionSetThinking: (params, ctx) => this.sessionSetThinking(params, ctx),
      workspaceList: (params, ctx) => this.workspaceList(params, ctx),
      workspaceBrowse: (params, ctx) => this.workspaceBrowse(params, ctx),
      interactionsAnswer: (params, ctx) => this.interactionsAnswer(params, ctx),
      alertsSnapshot: (ctx) => this.alertsSnapshot(ctx),
      getSessionSummary: (sessionId) => this.getSessionSummary(sessionId),
      saveUpload: (input) => this.saveUpload(input),
      handleHttp: (req, res, url, ctx) => this.handleHttp(req, res, url, ctx),
    };
  }

  /** Fetch the model catalog, compute capabilities and subscribe to live events. */
  async init() {
    if (this.started) return this.describe();
    let rawCatalog = null;
    try {
      rawCatalog = await this.services.modelCatalog();
    } catch (error) {
      this.logger.warn('DSH model catalog unavailable', { message: error?.message ?? String(error) });
    }
    this.catalog = buildCatalogPresentation(rawCatalog);
    const available = { ...(this.services.available ?? {}) };
    if (typeof this.services.subscribeInteractions !== 'function') available.interactions = false;
    this.capabilities = computeDshCapabilities({
      available,
      capabilities: this.config.capabilities,
      models: this.catalog.models,
      thinking: this.catalog.thinking,
    });
    if (typeof this.services.subscribe === 'function') {
      this.subscription = this.services.subscribe({
        onSessionEvent: (sessionId, event) => this.handleIncomingEvent(sessionId, event),
        onAssistantStream: (sessionId, frame) => this.handleIncomingFrame(sessionId, frame),
        onAgentStatus: (sessionId, running) => this.handleIncomingStatus(sessionId, running),
        onError: (error, context) => this.handleIncomingError(error, context),
      });
    }
    if (available.interactions !== false && typeof this.services.subscribeInteractions === 'function') {
      this.interactionSubscription = this.services.subscribeInteractions({
        onApprovalRequest: (request, next) => this.handleApprovalRequest(request, next),
        onQuestionRequest: (request, next) => this.handleQuestionRequest(request, next),
      });
    }
    this.started = true;
    return this.describe();
  }

  /** Catalogs and capabilities for constructing the shared host server. */
  describe() {
    return {
      capabilities: { ...this.capabilities },
      models: this.catalog.models.map((model) => ({
        ...model,
        ...(Array.isArray(model.thinking) ? { thinking: model.thinking.map((level) => ({ ...level })) } : {}),
      })),
      thinking: this.catalog.thinking.map((level) => ({ ...level })),
      defaultModel: this.catalog.defaultModel,
      defaultThinking: this.catalog.defaultThinking,
    };
  }

  /** Attach the shared host server used for publishing events. */
  attachHost(host) {
    this.host = host;
  }

  /** Register the loopback pairing page handler (served through handleHttp). */
  setPairingHandler(handler) {
    this.pairingHandler = typeof handler === 'function' ? handler : null;
  }

  /** Stop live subscriptions, cancel pending interactions and drop queued work. */
  async stop() {
    if (this.interactionSubscription) {
      try {
        this.interactionSubscription();
      } catch {
        // ignore teardown errors
      }
      this.interactionSubscription = null;
    }
    this.shutdownInteractions();
    if (this.subscription) {
      try {
        this.subscription();
      } catch {
        // ignore teardown errors
      }
      this.subscription = null;
    }
    this.started = false;
  }

  // ------------------------------------------------------------ publishing --

  publish(sessionId, event) {
    if (!this.host) return;
    try {
      this.host.publish(sessionId, event);
    } catch (error) {
      this.logger.warn('DSH event publish failed', { type: event?.type, message: error?.message ?? String(error) });
    }
  }

  publishError(error) {
    if (!this.host) return;
    try {
      this.host.publishError(error);
    } catch (publishError) {
      this.logger.warn('DSH error publish failed', { message: publishError?.message ?? String(publishError) });
    }
  }

  // -------------------------------------------------------------- live pipe --

  enqueue(sessionId, task) {
    const key = sessionId ?? '_global';
    const previous = this.queues.get(key) ?? Promise.resolve();
    const next = previous.then(task).catch((error) => {
      this.logger.warn('DSH live event failed', { message: error?.message ?? String(error) });
    });
    this.queues.set(key, next);
    const cleanup = () => {
      if (this.queues.get(key) === next) this.queues.delete(key);
    };
    next.then(cleanup, cleanup);
  }

  handleIncomingEvent(sessionId, event) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return;
    this.enqueue(sessionId, () => this.processSessionEvent(sessionId, event));
  }

  handleIncomingFrame(sessionId, frame) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return;
    this.enqueue(sessionId, async () => this.processStreamFrame(sessionId, frame));
  }

  handleIncomingStatus(sessionId, running) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return;
    this.enqueue(sessionId, async () => {
      const info = this.infoCache.get(sessionId);
      if (info) info.running = running === true;
    });
  }

  handleIncomingError(error, context) {
    this.logger.warn('DSH service stream error', { message: error?.message ?? String(error) });
    this.publishError({
      code: 'bad-request',
      message: 'The DSH session stream reported an error.',
      ...(typeof context?.sessionId === 'string' && context.sessionId.length > 0 ? { sessionId: context.sessionId } : {}),
    });
  }

  async processSessionEvent(sessionId, event) {
    if (!isPlainObject(event) || typeof event.type !== 'string') return;
    if (typeof event.seq === 'number') {
      const last = this.lastSeq.get(sessionId);
      if (last !== undefined && event.seq <= last) return;
      this.lastSeq.set(sessionId, event.seq);
    }
    const state = this.transcripts.get(sessionId);

    if (event.type === 'session/title') {
      const title = typeof event.data?.title === 'string' ? event.data.title : undefined;
      if (title !== undefined) {
        const info = this.infoCache.get(sessionId);
        if (info) info.title = title;
      }
      return;
    }
    if (event.type === 'user/message') {
      const reply = parseQuestionReply(event.data);
      if (reply) {
        await this.handleQuestionReplyEvent(sessionId, reply);
        return;
      }
    }
    if (event.type === 'turn/start') {
      if (state) state.ingestDurable(event, { live: true });
      await this.handleTurnStart(sessionId, event);
      return;
    }
    if (event.type === 'turn/end') {
      const itemEvents = state ? state.ingestDurable(event, { live: true }) : [];
      for (const outgoing of itemEvents) this.publish(sessionId, outgoing);
      await this.handleTurnEnd(sessionId, event);
      return;
    }
    if (state) {
      const events = state.ingestDurable(event, { live: true });
      for (const outgoing of events) this.publish(sessionId, outgoing);
    }
  }

  async processStreamFrame(sessionId, frame) {
    const state = this.transcripts.get(sessionId);
    if (!state) return;
    const events = state.handleStreamFrame(frame);
    for (const outgoing of events) this.publish(sessionId, outgoing);
  }

  async handleTurnStart(sessionId, event) {
    const turn = event.data?.turn;
    if (typeof turn !== 'number' || !Number.isFinite(turn)) return;
    const existing = this.runs.get(sessionId);
    if (existing) {
      if (existing.turn === null || existing.turn === undefined) {
        existing.turn = turn;
        this.rememberTurn(sessionId, turn, existing.runId);
      }
      return;
    }
    const run = {
      runId: `run_turn_${turn}`,
      turn,
      startedAt: typeof event.time === 'number' ? event.time : this.now(),
    };
    this.runs.set(sessionId, run);
    this.rememberTurn(sessionId, turn, run.runId);
    const summary = await this.refreshSummary(sessionId);
    this.publish(sessionId, {
      type: 'run',
      runId: run.runId,
      status: 'started',
      startedAt: run.startedAt,
      ...(summary ? { session: summary } : {}),
    });
  }

  async handleTurnEnd(sessionId, event) {
    const data = isPlainObject(event?.data) ? event.data : {};
    const turn = data.turn;
    const run = this.runs.get(sessionId);
    if (run && run.turn !== null && run.turn !== undefined && run.turn !== turn) return;
    const runId = run?.runId ?? this.lookupRunId(sessionId, turn);
    this.runs.delete(sessionId);
    const mapped = mapTurnEndReason(data.reason);
    const summary = await this.refreshSummary(sessionId);
    this.publish(sessionId, {
      type: 'run',
      runId,
      status: mapped.status,
      endedAt: typeof event.time === 'number' ? event.time : this.now(),
      ...(mapped.error ? { error: mapped.error } : {}),
      ...(summary ? { session: summary } : {}),
    });
  }

  // ---------------------------------------------------------------- lookup --

  rememberTurn(sessionId, turn, runId) {
    const key = typeof turn === 'number' && Number.isFinite(turn) ? turn : null;
    if (key === null) return;
    let map = this.turnRuns.get(sessionId);
    if (!map) {
      map = new Map();
      this.turnRuns.set(sessionId, map);
    }
    map.set(key, runId);
    if (map.size > 100) {
      const oldest = map.keys().next().value;
      map.delete(oldest);
    }
  }

  lookupRunId(sessionId, turn) {
    return this.turnRuns.get(sessionId)?.get(turn) ?? `run_turn_${turn}`;
  }

  rememberInfos(rows) {
    for (const row of Array.isArray(rows) ? rows : []) {
      const info = normalizeInfoRow(row);
      if (info) this.infoCache.set(info.sessionId, info);
    }
  }

  async getInfo(sessionId) {
    const info = await this.services.getSession(sessionId);
    const normalized = normalizeInfoRow(info);
    if (normalized) {
      this.infoCache.set(sessionId, normalized);
      return normalized;
    }
    return null;
  }

  async refreshSummary(sessionId) {
    try {
      const info = await this.getInfo(sessionId);
      if (info) return this.summaryFromInfo(info);
    } catch (error) {
      this.logger.warn('DSH session refresh failed', { message: error?.message ?? String(error) });
    }
    const cached = this.infoCache.get(sessionId);
    return cached ? this.summaryFromInfo(cached) : null;
  }

  summaryFromInfo(info) {
    if (!info || typeof info.sessionId !== 'string') return null;
    const selected = isPlainObject(info.selectedModel) ? info.selectedModel : null;
    const model =
      selected && typeof selected.provider === 'string' && typeof selected.model === 'string'
        ? encodeDshModelId(selected.provider, selected.model)
        : undefined;
    const modelInfo = model ? this.catalog.modelMap.get(model) : undefined;
    const selectedThinking =
      selected && typeof selected.reasoningEffort === 'string' && selected.reasoningEffort.length > 0
        ? selected.reasoningEffort
        : undefined;
    const thinking = modelInfo ? resolveModelThinking(modelInfo, selectedThinking) : selectedThinking;
    try {
      return normalizeSessionSummary({
        id: info.sessionId,
        title: typeof info.title === 'string' ? info.title : '',
        workspaceId:
          typeof info.workspacePath === 'string' && info.workspacePath.length > 0
            ? info.workspacePath
            : typeof info.cwd === 'string' && info.cwd.length > 0
              ? info.cwd
              : null,
        workspaceName: typeof info.workspaceTitle === 'string' && info.workspaceTitle.length > 0 ? info.workspaceTitle : undefined,
        createdAt: typeof info.createdAt === 'number' ? info.createdAt : typeof info.updatedAt === 'number' ? info.updatedAt : this.now(),
        updatedAt: typeof info.updatedAt === 'number' ? info.updatedAt : this.now(),
        pinned: info.pinned === true,
        archived: info.archived === true,
        running: this.runs.has(info.sessionId) || info.running === true,
        pendingInteractions: this.interactions.pendingCount(info.sessionId),
        model,
        thinking,
      });
    } catch (error) {
      this.logger.warn('DSH session summary failed', { message: error?.message ?? String(error) });
      return null;
    }
  }

  /** Synchronous summary for alert enrichment (shared protocol hook). */
  getSessionSummary(sessionId) {
    const cached = this.infoCache.get(sessionId);
    return cached ? this.summaryFromInfo(cached) : null;
  }

  // ------------------------------------------------------------ workspaces --

  resolvePathInput(input) {
    const expanded = expandHome(String(input ?? ''), this.home);
    return path.isAbsolute(expanded) ? path.resolve(expanded) : path.resolve(this.home, expanded);
  }

  isWithinRoots(candidate) {
    return this.roots.some((root) => isPathInside(root, candidate));
  }

  // ------------------------------------------------------- host handlers ---

  async sessionsList(params) {
    const rows = await this.services.listSessions();
    if (!Array.isArray(rows)) throw new Error('DSH services returned an invalid session list');
    this.rememberInfos(rows);
    const filter = params.filter ?? 'active';
    const filtered = rows.filter((row) => {
      if (filter === 'active') return row.archived !== true;
      if (filter === 'archived') return row.archived === true;
      if (filter === 'pinned') return row.pinned === true;
      return true;
    });
    filtered.sort((left, right) => (right.updatedAt ?? 0) - (left.updatedAt ?? 0));

    let offset = 0;
    if (params.cursor !== undefined) {
      if (!/^\d+$/.test(params.cursor)) throw new HostError('bad-request', 'params.cursor is invalid.');
      offset = Number(params.cursor);
      if (!Number.isSafeInteger(offset) || offset < 0) throw new HostError('bad-request', 'params.cursor is invalid.');
    }
    const limit = params.limit ?? DEFAULT_LIST_LIMIT;
    const page = filtered.slice(offset, offset + limit);
    const sessions = page.map((row) => this.summaryFromInfo(normalizeInfoRow(row))).filter(Boolean);
    const nextOffset = offset + page.length;
    const result = { sessions };
    if (nextOffset < filtered.length) result.nextCursor = String(nextOffset);
    return result;
  }

  async sessionsSearch(params) {
    const needle = params.query.toLowerCase();
    const limit = params.limit ?? DEFAULT_SEARCH_LIMIT;
    const [rows, hits] = await Promise.all([this.services.listSessions(), this.services.searchSessions(params.query)]);
    if (!Array.isArray(rows)) throw new Error('DSH services returned an invalid session list');
    this.rememberInfos(rows);
    const byId = new Map(rows.map((row) => [row?.sessionId, row]));
    const results = [];
    const included = new Set();

    const titleRows = rows
      .filter((row) => typeof row?.title === 'string' && row.title.toLowerCase().includes(needle))
      .sort((left, right) => (right.updatedAt ?? 0) - (left.updatedAt ?? 0));
    for (const row of titleRows) {
      if (results.length >= limit) break;
      const summary = this.summaryFromInfo(normalizeInfoRow(row));
      if (!summary || included.has(row.sessionId)) continue;
      included.add(row.sessionId);
      results.push({ session: summary, match: 'title', snippet: row.title.slice(0, 240) });
    }
    for (const hit of Array.isArray(hits) ? hits : []) {
      if (results.length >= limit) break;
      if (!isPlainObject(hit) || typeof hit.sessionId !== 'string' || included.has(hit.sessionId)) continue;
      const row = byId.get(hit.sessionId);
      if (!row) continue;
      const summary = this.summaryFromInfo(normalizeInfoRow(row));
      if (!summary) continue;
      included.add(hit.sessionId);
      results.push({
        session: summary,
        match: 'content',
        snippet: typeof hit.snippet === 'string' ? hit.snippet.slice(0, 240) : '',
      });
    }
    return { results };
  }

  async sessionsCreate(params) {
    const workspacePath = this.resolvePathInput(params.workspaceId);
    const known = await this.services.listWorkspaces();
    const knownMatch = (Array.isArray(known) ? known : []).find(
      (workspace) => typeof workspace?.path === 'string' && path.resolve(workspace.path) === workspacePath,
    );
    if (!knownMatch && !this.isWithinRoots(workspacePath)) {
      throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
    }

    let selection = null;
    if (params.model !== undefined || params.thinking !== undefined) {
      const modelId = params.model ?? this.catalog.defaultModel;
      if (!modelId) throw new HostError('bad-request', 'No DSH model catalog is available.');
      const modelInfo = this.catalog.modelMap.get(modelId);
      if (!modelInfo) throw new HostError('bad-request', `Unknown model: ${modelId}`);
      let reasoningEffort;
      if (params.thinking !== undefined) {
        if (!modelThinkingIds(modelInfo).includes(params.thinking)) {
          throw new HostError('bad-request', `Unknown thinking level for this model: ${params.thinking}`);
        }
        reasoningEffort = params.thinking;
      } else {
        reasoningEffort = resolveModelThinking(modelInfo, undefined);
      }
      selection = { provider: modelInfo.provider, model: modelInfo.model, ...(reasoningEffort ? { reasoningEffort } : {}) };
    } else if (this.catalog.defaultModel) {
      // The host chooses the default model: use its default/first level when
      // it supports thinking, otherwise omit thinking.
      const modelInfo = this.catalog.modelMap.get(this.catalog.defaultModel);
      if (modelInfo) {
        const reasoningEffort = resolveModelThinking(modelInfo, undefined);
        selection = { provider: modelInfo.provider, model: modelInfo.model, ...(reasoningEffort ? { reasoningEffort } : {}) };
      }
    }

    const resolved = await this.services.resolveWorkspace(workspacePath);
    const created = await this.services.createSession({
      workspaceId: resolved?.workspaceId,
      cwd: resolved?.cwd ?? workspacePath,
      selection,
    });
    const sessionId = created?.sessionId;
    if (typeof sessionId !== 'string' || sessionId.length === 0) {
      throw new Error('DSH services returned an invalid session id');
    }
    if (params.title !== undefined) {
      try {
        await this.services.renameSession(sessionId, params.title);
      } catch (error) {
        this.logger.warn('DSH new chat title was not applied', { message: error?.message ?? String(error) });
      }
    }
    let info = await this.getInfo(sessionId);
    if (!info) {
      info = normalizeInfoRow({
        sessionId,
        title: params.title ?? '',
        cwd: workspacePath,
        workspacePath,
        workspaceId: resolved?.workspaceId ?? knownMatch?.id,
        workspaceTitle: resolved?.title ?? knownMatch?.title,
        createdAt: this.now(),
        updatedAt: this.now(),
        running: false,
        pinned: false,
        archived: false,
        selectedModel: selection ?? undefined,
      });
      if (info) this.infoCache.set(sessionId, info);
    }
    return { session: this.summaryFromInfo(info) };
  }

  async sessionsOpen(params) {
    const sessionId = params.sessionId;
    const info = await this.getInfo(sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    const log = await this.services.readSessionEvents(sessionId);
    const events = Array.isArray(log?.events) ? log.events : [];
    const maxSeq = maxEventSeq(events);
    const previous = this.lastSeq.get(sessionId);
    if (previous === undefined || maxSeq > previous) this.lastSeq.set(sessionId, maxSeq);

    const openTurn = openTurnFromEvents(events);
    if (openTurn && !this.runs.has(sessionId)) {
      const run = {
        runId: `run_turn_${openTurn.turn}`,
        turn: openTurn.turn,
        startedAt: openTurn.startedAt ?? this.now(),
      };
      this.runs.set(sessionId, run);
      this.rememberTurn(sessionId, openTurn.turn, run.runId);
    }

    const state = TranscriptState.fromEvents(sessionId, events, {
      now: this.now,
      runIdForTurn: (turn) => this.lookupRunId(sessionId, turn),
    });
    this.transcripts.set(sessionId, state);

    const run = this.runs.get(sessionId);
    return {
      session: this.summaryFromInfo(info),
      transcript: { items: state.snapshot() },
      pendingInteractions: this.interactions.pendingInteractions(sessionId),
      activeRun: run ? { runId: run.runId, startedAt: run.startedAt } : null,
    };
  }

  async sessionsRename(params) {
    const result = await this.services.renameSession(params.sessionId, params.title);
    const info = await this.getInfo(params.sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    info.title = typeof result?.title === 'string' && result.title.length > 0 ? result.title : params.title;
    this.infoCache.set(params.sessionId, info);
    return { session: this.summaryFromInfo(info) };
  }

  async sessionsDelete() {
    throw notSupportedError('delete');
  }

  async sessionsArchive(params) {
    await this.services.archiveSession(params.sessionId, params.archived);
    const info = await this.getInfo(params.sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    info.archived = params.archived;
    if (params.archived) info.pinned = false;
    this.infoCache.set(params.sessionId, info);
    return { session: this.summaryFromInfo(info) };
  }

  async sessionsPin(params) {
    await this.services.pinSession(params.sessionId, params.pinned);
    const info = await this.getInfo(params.sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    info.pinned = params.pinned;
    this.infoCache.set(params.sessionId, info);
    return { session: this.summaryFromInfo(info) };
  }

  async sessionPrompt(params) {
    const sessionId = params.sessionId;
    if (params.editOf !== undefined) throw notSupportedError('editMessage');
    if (params.retryOf !== undefined) throw notSupportedError('retryMessage');
    const info = await this.getInfo(sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');

    const uploadMap = this.uploads.get(sessionId) ?? new Map();
    const uploadIds = [];
    const refs = [];
    for (const attachment of params.attachments ?? []) {
      const record = uploadMap.get(attachment.uploadId);
      if (!record) throw new HostError('bad-request', `Unknown attachment: ${attachment.uploadId}`);
      if (uploadIds.includes(attachment.uploadId)) continue;
      uploadIds.push(attachment.uploadId);
      refs.push(record.ref);
    }
    const content = await this.services.buildPromptContent({ sessionId, text: params.text ?? '', refs });
    if (!Array.isArray(content) || content.length === 0) throw new HostError('bad-request', 'The prompt is empty.');

    // Busy check and reservation are synchronous: no await between them, so two
    // clients cannot both start a run on one session.
    const running =
      this.runs.has(sessionId) || info.running === true || (typeof this.services.isRunning === 'function' && this.services.isRunning(sessionId) === true);
    if (running) throw new HostError('busy', 'The chat is already working.');

    const requestId = `req_${randomBytes(12).toString('base64url')}`;
    const run = { runId: `run_${requestId}`, turn: null, startedAt: this.now() };
    this.runs.set(sessionId, run);
    try {
      await this.services.prompt(sessionId, { requestId, content });
    } catch (error) {
      if (this.runs.get(sessionId) === run) this.runs.delete(sessionId);
      throw error;
    }
    if (uploadIds.length > 0) {
      for (const uploadId of uploadIds) uploadMap.delete(uploadId);
      if (uploadMap.size === 0) this.uploads.delete(sessionId);
    }
    const summary = this.getSessionSummary(sessionId);
    this.publish(sessionId, {
      type: 'run',
      runId: run.runId,
      status: 'started',
      startedAt: run.startedAt,
      ...(summary ? { session: summary } : {}),
    });
    return { sessionId, runId: run.runId, userItemId: userItemIdForRequest(requestId) };
  }

  async sessionStop(params) {
    const sessionId = params.sessionId;
    const info = await this.getInfo(sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    const result = await this.services.cancel(sessionId);
    if (result?.stopped !== true) return { sessionId, stopped: false };
    const run = this.runs.get(sessionId);
    return { sessionId, stopped: true, ...(run ? { runId: run.runId } : {}) };
  }

  async sessionSetModel(params) {
    const sessionId = params.sessionId;
    const info = await this.getInfo(sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    const modelInfo = this.catalog.modelMap.get(params.model);
    if (!modelInfo) throw new HostError('bad-request', `Unknown model: ${params.model}`);
    const currentThinking =
      typeof info.selectedModel?.reasoningEffort === 'string' && info.selectedModel.reasoningEffort.length > 0
        ? info.selectedModel.reasoningEffort
        : undefined;
    // Keep the current level when the new model supports it; otherwise use the
    // new model's default, then its first level, then omit thinking.
    const targetThinking = resolveModelThinking(modelInfo, currentThinking);
    const result = await this.services.selectModel({
      sessionId,
      provider: modelInfo.provider,
      model: modelInfo.model,
      ...(targetThinking ? { reasoningEffort: targetThinking } : {}),
    });
    const selected = isPlainObject(result?.selected)
      ? result.selected
      : { provider: modelInfo.provider, model: modelInfo.model };
    const returnedThinking =
      typeof selected.reasoningEffort === 'string' && selected.reasoningEffort.length > 0
        ? selected.reasoningEffort
        : undefined;
    const thinking =
      returnedThinking && modelThinkingIds(modelInfo).includes(returnedThinking)
        ? returnedThinking
        : targetThinking;
    info.selectedModel = {
      provider: typeof selected.provider === 'string' ? selected.provider : modelInfo.provider,
      model: typeof selected.model === 'string' ? selected.model : modelInfo.model,
      ...(thinking ? { reasoningEffort: thinking } : {}),
    };
    this.infoCache.set(sessionId, info);
    return { session: this.summaryFromInfo(info) };
  }

  async sessionSetThinking(params) {
    const sessionId = params.sessionId;
    const info = await this.getInfo(sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    let selection = info.selectedModel;
    if (!selection || typeof selection.provider !== 'string' || typeof selection.model !== 'string') {
      if (!this.catalog.defaultSelection) throw new HostError('bad-request', 'Select a model first.');
      selection = this.catalog.defaultSelection;
    }
    const effort = params.thinking;
    if (!this.catalog.thinking.some((level) => level.id === effort)) {
      throw new HostError('bad-request', `Unknown thinking level: ${effort}`);
    }
    const modelId = encodeDshModelId(selection.provider, selection.model);
    const modelInfo = this.catalog.modelMap.get(modelId);
    if (modelInfo && !modelThinkingIds(modelInfo).includes(effort)) {
      throw new HostError('bad-request', `Unknown thinking level for this model: ${effort}`);
    }
    const result = await this.services.selectModel({
      sessionId,
      provider: selection.provider,
      model: selection.model,
      reasoningEffort: effort,
    });
    const selected = isPlainObject(result?.selected) ? result.selected : {};
    info.selectedModel = {
      provider: typeof selected.provider === 'string' ? selected.provider : selection.provider,
      model: typeof selected.model === 'string' ? selected.model : selection.model,
      ...(typeof selected.reasoningEffort === 'string' && selected.reasoningEffort.length > 0
        ? { reasoningEffort: selected.reasoningEffort }
        : { reasoningEffort: effort }),
    };
    this.infoCache.set(sessionId, info);
    return { session: this.summaryFromInfo(info) };
  }

  async workspaceList() {
    const workspaces = await this.services.listWorkspaces();
    const workspacesOut = [];
    const seen = new Set();
    for (const workspace of Array.isArray(workspaces) ? workspaces : []) {
      if (!isPlainObject(workspace) || typeof workspace.path !== 'string' || workspace.path.length === 0) continue;
      const resolved = path.resolve(workspace.path);
      if (seen.has(resolved)) continue;
      seen.add(resolved);
      workspacesOut.push(
        normalizeWorkspace({
          id: resolved,
          name: typeof workspace.title === 'string' && workspace.title.length > 0 ? workspace.title : undefined,
          path: resolved,
          known: true,
          exists: true,
        }),
      );
    }
    return { workspaces: workspacesOut };
  }

  async workspaceBrowse(params) {
    let start;
    if (typeof params.path === 'string') {
      const resolved = this.resolvePathInput(params.path);
      if (!this.isWithinRoots(resolved)) {
        throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
      }
      start = resolved;
    } else {
      start = this.roots[0] ?? this.home;
    }
    const listing = await this.services.browseDirectories(start);
    const listingPath = typeof listing?.path === 'string' && listing.path.length > 0 ? path.resolve(listing.path) : start;
    if (!this.isWithinRoots(listingPath)) {
      throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
    }
    const entries = [];
    for (const entry of Array.isArray(listing?.entries) ? listing.entries : []) {
      if (!isPlainObject(entry) || typeof entry.path !== 'string' || typeof entry.name !== 'string') continue;
      if (entry.hidden === true) continue;
      const resolvedEntry = path.resolve(entry.path);
      if (!this.isWithinRoots(resolvedEntry)) continue;
      entries.push({ name: entry.name, path: resolvedEntry, isDirectory: true });
    }
    const crumbs = Array.isArray(listing?.crumbs) ? listing.crumbs : [];
    let parent = null;
    for (let index = crumbs.length - 2; index >= 0; index -= 1) {
      const candidate = crumbs[index]?.path;
      if (typeof candidate !== 'string' || candidate.length === 0) continue;
      const resolvedCandidate = path.resolve(candidate);
      if (this.isWithinRoots(resolvedCandidate)) {
        parent = resolvedCandidate;
        break;
      }
    }
    const result = { path: listingPath, parent, entries };
    if (listing?.truncated === true) result.truncated = true;
    return result;
  }

  // ------------------------------------------------------- interactions ---

  async handleApprovalRequest(request, next) {
    const sessionId = sessionIdOfRequest(request);
    if (!sessionId) return next();
    const id = `dsh_approval_${randomBytes(9).toString('base64url')}`;
    const descriptor = normalizeApprovalRequest(request, { id, now: this.now() });
    return this.startInteraction({
      kind: 'approval',
      sessionId,
      event: 'approval/request',
      descriptor,
      request,
      next,
      signal: request?.signal,
    });
  }

  async handleQuestionRequest(request, next) {
    const sessionId = sessionIdOfRequest(request);
    if (!sessionId) return next();
    const id = questionInteractionId(request, randomBytes(9).toString('base64url'));
    const descriptor = normalizeQuestionRequest(request, { id, now: this.now() });
    if (!descriptor) return next();
    return this.startInteraction({
      kind: 'question',
      sessionId,
      event: 'user-questions/request',
      descriptor,
      request,
      next,
      signal: request?.signal,
      callId: typeof request?.wait?.callId === 'string' && request.wait.callId.length > 0 ? request.wait.callId : undefined,
      timed: request?.wait?.timed === true,
    });
  }

  async startInteraction({ kind, sessionId, event, descriptor, request, next, signal, callId, timed = false }) {
    let interaction;
    try {
      interaction = this.interactions.add(descriptor.interaction, { sessionId });
    } catch (error) {
      this.logger.warn('DSH interaction registration failed', { message: error?.message ?? String(error) });
      if (kind === 'approval') return 'unavailable';
      throw Object.assign(new Error('AgentLAN could not present the question.'), { name: 'UserQuestionError', code: 'NO_PROVIDER' });
    }
    const record = {
      id: interaction.id,
      kind,
      sessionId,
      event,
      request,
      mapping: descriptor.mapping,
      callId,
      timed: timed === true,
      signal,
      interaction,
      phase: 'pending',
      requestedPublished: false,
      deferred: createDeferred(),
      signalCleanup: null,
    };
    this.interactionRecords.set(record.id, record);

    if (signal) {
      const onAbort = () => this.handleInteractionAbort(record);
      if (signal.aborted) onAbort();
      else {
        signal.addEventListener('abort', onAbort, { once: true });
        record.signalCleanup = () => signal.removeEventListener('abort', onAbort);
      }
    }

    // Downstream DSH answerers (the web bridge and any local answerer) see the
    // request too; the first accepted answer settles it.
    const downstream =
      typeof next === 'function'
        ? Promise.resolve().then(() => next())
        : Promise.resolve(kind === 'approval' ? 'unavailable' : undefined);
    record.downstream = downstream.then(
      (value) => this.handleInteractionDownstreamValue(record, value),
      (error) => this.handleInteractionDownstreamError(record, error),
    );
    record.downstream.catch(() => {});

    let summary = this.getSessionSummary(sessionId);
    if (!summary) {
      try {
        summary = await this.refreshSummary(sessionId);
      } catch {
        summary = null;
      }
    }
    if (record.phase === 'pending') this.publishInteractionRequested(record, summary);

    const result = record.deferred.promise;
    result.catch(() => {});
    return result;
  }

  publishInteractionRequested(record, summary) {
    if (record.requestedPublished) return;
    record.requestedPublished = true;
    const resolvedSummary = summary ?? this.getSessionSummary(record.sessionId);
    this.publish(record.sessionId, {
      type: 'interaction',
      action: 'requested',
      interaction: record.interaction,
      ...(resolvedSummary ? { session: resolvedSummary } : {}),
    });
  }

  publishInteractionResolved(record, interaction) {
    this.publishInteractionRequested(record, this.getSessionSummary(record.sessionId));
    const summary = this.getSessionSummary(record.sessionId);
    this.publish(record.sessionId, {
      type: 'interaction',
      action: 'resolved',
      interaction,
      ...(summary ? { session: summary } : {}),
    });
  }

  finishInteractionRecord(record, phase = 'settled') {
    record.phase = phase;
    if (record.signalCleanup) {
      try {
        record.signalCleanup();
      } catch {
        // ignore listener cleanup errors
      }
      record.signalCleanup = null;
    }
    if (phase === 'settled' && this.interactionRecords.get(record.id) === record) {
      this.interactionRecords.delete(record.id);
    }
  }

  settleInteractionCancelled(record) {
    const resolved = this.interactions.resolve(record.id, { status: 'cancelled', sessionId: record.sessionId });
    if (resolved) this.publishInteractionResolved(record, resolved);
    this.finishInteractionRecord(record, 'settled');
    return resolved;
  }

  /**
   * Settle an interaction with an answer produced outside AgentLAN (the DSH
   * web UI or the durable user-question-reply event). The shared store has no
   * external-answer entry point, so the pending entry is updated in place; the
   * fallback path uses the validating answer method.
   */
  settleInteractionExternal(record, normalizedAnswer) {
    let resolved = null;
    if (this.interactions.entries instanceof Map) {
      const entry = this.interactions.entries.get(record.id);
      if (entry && entry.interaction.status === 'pending') {
        resolved = {
          ...entry.interaction,
          status: 'answered',
          resolution: {
            status: 'answered',
            answer: normalizedAnswer,
            answeredAt: this.now(),
            answeredBy: 'dsh',
          },
        };
        entry.interaction = resolved;
      }
    } else {
      try {
        resolved = this.interactions.answer({
          sessionId: record.sessionId,
          interactionId: record.id,
          answer: normalizedAnswer,
          answeredBy: 'dsh',
        });
      } catch {
        resolved = this.interactions.resolve(record.id, { status: 'cancelled', sessionId: record.sessionId });
      }
    }
    if (resolved) this.publishInteractionResolved(record, resolved);
    return resolved;
  }

  cancelForwardedInteraction(record) {
    if (typeof this.services.cancelForwardedInteraction !== 'function') return false;
    try {
      return this.services.cancelForwardedInteraction({ event: record.event, request: record.request }) === true;
    } catch (error) {
      this.logger.warn('DSH web interaction cancel failed', { message: error?.message ?? String(error) });
      return false;
    }
  }

  handleInteractionAbort(record) {
    if (record.phase === 'settled' || record.phase === 'continued') return;
    const reason = record.signal?.reason;
    if (record.kind === 'approval') {
      this.settleInteractionCancelled(record);
      record.deferred.resolve('cancelled');
      return;
    }
    const timedOut =
      record.timed === true &&
      record.callId !== undefined &&
      (reason?.code === 'ASK_TIMED_OUT' ||
        (reason?.name === 'UserQuestionError' && /timed out/i.test(String(reason?.message ?? ''))));
    if (timedOut) {
      // The foreground wait ended; DSH keeps the question answerable as a
      // continued question, so the interaction stays pending.
      record.phase = 'continued';
      if (record.signalCleanup) {
        try {
          record.signalCleanup();
        } catch {
          // ignore
        }
        record.signalCleanup = null;
      }
      record.deferred.reject(
        reason ?? Object.assign(new Error('The question timed out before an answer arrived.'), { name: 'UserQuestionError', code: 'ASK_TIMED_OUT' }),
      );
      return;
    }
    this.settleInteractionCancelled(record);
    record.deferred.reject(reason ?? Object.assign(new Error('The question was cancelled.'), { name: 'UserQuestionError', code: 'ASK_CANCELLED' }));
  }

  handleInteractionDownstreamValue(record, value) {
    if (record.phase === 'settled' || record.phase === 'continued') return;
    if (record.kind === 'approval') {
      const outcome = typeof value === 'string' ? value : 'unavailable';
      if (outcome === 'unavailable') {
        this.handleInteractionDownstreamFailure(record, null, 'unavailable');
        return;
      }
      if (outcome === 'cancelled') {
        this.settleInteractionCancelled(record);
        record.deferred.resolve('cancelled');
        return;
      }
      const normalized = approvalAnswerFromOutcome(outcome);
      if (!normalized) {
        this.handleInteractionDownstreamFailure(record, null, 'unavailable');
        return;
      }
      this.settleInteractionExternal(record, normalized);
      this.finishInteractionRecord(record, 'settled');
      record.deferred.resolve(outcome);
      return;
    }
    if (!isPlainObject(value) || !Array.isArray(value.answers)) {
      this.handleInteractionDownstreamFailure(record, new Error('The DSH question answerer returned an invalid answer.'), 'question');
      return;
    }
    const normalized = questionAnswerFromDsh(record.mapping, value);
    this.settleInteractionExternal(record, normalized);
    this.finishInteractionRecord(record, 'settled');
    record.deferred.resolve(value);
  }

  handleInteractionDownstreamError(record, error) {
    if (record.phase === 'settled' || record.phase === 'continued') return;
    const code = typeof error?.code === 'string' ? error.code : '';
    if (record.kind === 'question' && code === 'ASK_TIMED_OUT' && record.timed && record.callId !== undefined) {
      record.phase = 'continued';
      if (record.signalCleanup) {
        try {
          record.signalCleanup();
        } catch {
          // ignore
        }
        record.signalCleanup = null;
      }
      record.deferred.reject(error);
      return;
    }
    if (record.signal?.aborted) return;
    this.handleInteractionDownstreamFailure(record, error, record.kind === 'approval' ? 'unavailable' : 'question');
  }

  handleInteractionDownstreamFailure(record, error, fallback) {
    if (record.phase === 'settled' || record.phase === 'continued') return;
    const clients = this.host?.connectionCount ?? 0;
    if (clients > 0) {
      if (error) {
        this.logger.warn('DSH downstream answerer failed; waiting for an AgentLAN answer', {
          message: error?.message ?? String(error),
        });
      }
      return;
    }
    this.settleInteractionCancelled(record);
    if (record.kind === 'approval') {
      record.deferred.resolve('unavailable');
      return;
    }
    record.deferred.reject(
      error ?? Object.assign(new Error('no user-questions answerer accepted the request'), { name: 'UserQuestionError', code: 'NO_PROVIDER' }),
    );
  }

  async handleQuestionReplyEvent(sessionId, reply) {
    for (const record of [...this.interactionRecords.values()]) {
      if (record.kind !== 'question' || record.sessionId !== sessionId || record.callId !== reply.callId || record.phase === 'settled') {
        continue;
      }
      const wasContinued = record.phase === 'continued';
      const normalized = questionAnswerFromDsh(record.mapping, { answers: reply.answers });
      this.settleInteractionExternal(record, normalized);
      this.finishInteractionRecord(record, 'settled');
      if (!wasContinued) record.deferred.resolve({ answers: reply.answers });
    }
  }

  shutdownInteractions() {
    for (const record of [...this.interactionRecords.values()]) {
      // Settling AgentLAN's copy must not leave the DSH web copy dangling: close
      // the forwarded pending request too so a web sheet cannot answer a
      // withdrawn interaction (and no stale web pending entry survives shutdown).
      this.cancelForwardedInteraction(record);
      this.interactions.resolve(record.id, { status: 'cancelled', sessionId: record.sessionId });
      if (record.kind === 'approval') record.deferred.resolve('cancelled');
      else {
        record.deferred.reject(
          Object.assign(new Error('The AgentLAN host stopped.'), { name: 'UserQuestionError', code: 'ASK_CANCELLED' }),
        );
      }
      this.finishInteractionRecord(record, 'settled');
    }
  }

  async interactionsAnswer(params) {
    const { sessionId, interactionId, answer } = params;
    const interaction = this.interactions.get(interactionId);
    if (!interaction) throw new HostError('not-found', 'Unknown interaction.');
    const record = this.interactionRecords.get(interactionId);
    if (interaction.status !== 'pending' || !record || record.phase === 'settled') {
      throw new HostError('interaction-closed', 'This approval or question is already closed.');
    }
    if (record.sessionId !== sessionId) throw new HostError('not-found', 'Unknown interaction.');

    if (record.kind === 'approval') {
      const outcome = approvalOutcomeFromAnswer(answer);
      if (outcome === null) throw new HostError('bad-request', 'answer.optionId must be "allow" or "deny".');
      const settled = this.interactions.answer({ sessionId, interactionId, answer, answeredBy: 'agentlan' });
      this.cancelForwardedInteraction(record);
      this.finishInteractionRecord(record, 'settled');
      this.publishInteractionResolved(record, settled);
      record.deferred.resolve(outcome);
      return { sessionId, interactionId, status: 'answered', answer: settled.resolution.answer };
    }

    const normalizedAnswer = validateInteractionAnswer(record.interaction, answer);
    const dshAnswer = questionAnswerToDsh(record.mapping, normalizedAnswer);

    if (record.phase === 'continued') {
      if (!record.callId) throw new HostError('interaction-closed', 'This question is no longer answerable.');
      if (typeof this.services.answerContinuedQuestion !== 'function') throw notSupportedError('interactions');
      let accepted;
      try {
        accepted = await this.services.answerContinuedQuestion({ sessionId, callId: record.callId, answer: dshAnswer });
      } catch (error) {
        if (error instanceof HostError) {
          if (error.code === 'interaction-closed' && error.data?.reason === 'reply-queued') throw error;
          if (error.code === 'interaction-closed') this.settleInteractionCancelled(record);
        }
        throw error;
      }
      if (accepted !== true) {
        this.settleInteractionCancelled(record);
        throw new HostError('interaction-closed', 'This question is no longer answerable.');
      }
      const settled = this.interactions.answer({ sessionId, interactionId, answer: normalizedAnswer, answeredBy: 'agentlan' });
      this.publishInteractionResolved(record, settled);
      this.finishInteractionRecord(record, 'settled');
      return { sessionId, interactionId, status: 'answered', answer: settled.resolution.answer };
    }

    const settled = this.interactions.answer({ sessionId, interactionId, answer: normalizedAnswer, answeredBy: 'agentlan' });
    this.cancelForwardedInteraction(record);
    this.finishInteractionRecord(record, 'settled');
    this.publishInteractionResolved(record, settled);
    record.deferred.resolve(dshAnswer);
    return { sessionId, interactionId, status: 'answered', answer: settled.resolution.answer };
  }

  async alertsSnapshot() {
    const activeRuns = [];
    for (const [sessionId, run] of [...this.runs]) {
      const summary = await this.refreshSummary(sessionId);
      if (!summary) continue;
      activeRuns.push({ session: summary, runId: run.runId, startedAt: run.startedAt });
    }
    const pending = [];
    for (const entry of this.interactions.listPending()) {
      const summary = await this.refreshSummary(entry.sessionId);
      if (summary) pending.push({ session: summary, interaction: entry.interaction });
    }
    return { pending, activeRuns };
  }

  async saveUpload({ sessionId, kind, filename, mime, data }) {
    const info = await this.getInfo(sessionId);
    if (!info) throw new HostError('not-found', 'Chat not found.');
    const saved = await this.services.saveUpload({ sessionId, kind, filename, mime, data });
    if (!isPlainObject(saved) || !isPlainObject(saved.attachment)) {
      throw new Error('DSH services returned an invalid upload');
    }
    const attachment = normalizeAttachment(saved.attachment);
    let map = this.uploads.get(sessionId);
    if (!map) {
      map = new Map();
      this.uploads.set(sessionId, map);
    }
    map.set(attachment.id, { attachment, ref: saved.ref });
    while (map.size > MAX_PENDING_UPLOADS) {
      const oldest = map.keys().next().value;
      map.delete(oldest);
    }
    return attachment;
  }

  handleHttp(req, res, url, ctx) {
    if (!this.pairingHandler || this.config.pairingPage === false) return false;
    return this.pairingHandler(req, res, url, ctx);
  }
}

/** Create a DSH adapter over DSH host services. */
export function createDshAdapter(options) {
  return new DshAdapter(options);
}
