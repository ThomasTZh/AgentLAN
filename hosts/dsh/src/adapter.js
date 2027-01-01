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
  normalizeSandboxPolicy,
  normalizeSessionSummary,
  normalizeTeamState,
  normalizeWorkspace,
  resolveModelThinking,
  notSupportedError,
  validateInteractionAnswer,
} from '../../shared/src/index.js';
import { computeDshCapabilities, resolveDshConfig } from './config.js';
import { DSH_EXPORT_DEFINITION_ID, dshAutocompleteResult } from './autocomplete.js';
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
  userItemIdForEvent,
  userItemIdForRequest,
  mapTurnEndReason,
} from './transcript.js';

export const DEFAULT_LIST_LIMIT = 100;
export const DEFAULT_SEARCH_LIMIT = 20;
export const MAX_PENDING_UPLOADS = 64;
/** Upper bound for a DSH catalog refresh before falling back to the cached catalog. */
const CATALOG_REFRESH_TIMEOUT_MS = 6000;
/** Coalesce bursts of DSH catalog-change events into one refresh. */
const CATALOG_REFRESH_DEBOUNCE_MS = 25;
const SESSION_CREATE_TIMEOUT_MESSAGE = 'DSH session creation timed out';

function withTimeout(promise, ms, message = 'The DSH model catalog refresh timed out.') {
  let timer;
  return Promise.race([
    Promise.resolve(promise),
    new Promise((_, reject) => {
      timer = setTimeout(() => reject(new Error(message)), ms);
      timer.unref?.();
    }),
  ]).finally(() => clearTimeout(timer));
}

/** Chunk markers that carry no model output; every other assistant chunk marks output start. */
const NON_OUTPUT_CHUNK_TYPES = new Set(['usage', 'finish']);

/** True for a model-output stream chunk (reasoning, tool call or answer text). */
function isEngineOutputChunk(chunk) {
  return isPlainObject(chunk) && typeof chunk.type === 'string' && !NON_OUTPUT_CHUNK_TYPES.has(chunk.type);
}

/** True for a durable DSH user message created by a person (not injected context or a reply). */
function isUserPromptEvent(event) {
  const message = event?.data;
  return isPlainObject(message) && message.role === 'user' && message.source?.kind === 'user';
}

/**
 * True when a durable DSH event proves assistant output began without relying
 * on transient assistant-stream frames. Used as the read-tick fallback.
 */
function isDurableOutputEvent(event) {
  if (!isPlainObject(event)) return false;
  if (event.type === 'assistant/message') {
    const content = event.data?.message?.content;
    return (
      Array.isArray(content) &&
      content.some(
        (block) =>
          isPlainObject(block) && (block.type === 'text' || block.type === 'reasoning' || block.type === 'tool-call'),
      )
    );
  }
  if (event.type === 'tool/call') return true;
  if (event.type === 'assistant/attempt') {
    const stream = event.data?.stream;
    return Array.isArray(stream) && stream.length > 0;
  }
  return false;
}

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

  const defaultModel = defaultSelection ? encodeDshModelId(defaultSelection.provider, defaultSelection.model) : undefined;
  const defaultInfo = defaultModel ? modelMap.get(defaultModel) : undefined;
  return {
    models,
    thinking,
    modelMap,
    defaultSelection,
    defaultModel,
    // The new-chat default follows DSH's own selection: agentDefaultModel's
    // reasoningEffort when valid for the default model, otherwise that model's
    // reasoning.defaultEffort. A provider-default model advertises no level.
    defaultThinking: defaultInfo
      ? resolveDshSessionThinking(defaultInfo, defaultSelection?.reasoningEffort)
      : defaultSelection?.reasoningEffort,
  };
}

/**
 * Resolve the thinking level a DSH session summary reports for one model.
 *
 * DSH call config uses an explicit selection effort when valid; without one it
 * materializes the model's `reasoning.defaultEffort`; a model with neither
 * keeps the provider default and reports no level. An explicit effort
 * invalidated by a catalog change degrades to the model default and then the
 * first level so a summary never advertises an invalid pair.
 *
 * @param {object} modelInfo catalog model-map entry
 * @param {string} [explicitEffort] DSH's recorded model/selection reasoningEffort
 */
function resolveDshSessionThinking(modelInfo, explicitEffort) {
  const ids = modelThinkingIds(modelInfo);
  if (ids.length === 0) return undefined;
  if (typeof explicitEffort === 'string' && explicitEffort.length > 0) {
    return ids.includes(explicitEffort) ? explicitEffort : resolveModelThinking(modelInfo, undefined);
  }
  return typeof modelInfo.defaultThinking === 'string' && ids.includes(modelInfo.defaultThinking)
    ? modelInfo.defaultThinking
    : undefined;
}

/** A DSH row's optional sandbox policy; malformed policy data is ignored, never fatal. */
function normalizeInfoSandbox(raw) {
  if (!isPlainObject(raw)) return undefined;
  try {
    return normalizeSandboxPolicy(raw);
  } catch {
    return undefined;
  }
}

/** True when two compact policy objects describe the same state. */
function sameSandbox(left, right) {
  return JSON.stringify(left ?? null) === JSON.stringify(right ?? null);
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
    sandbox: normalizeInfoSandbox(raw.sandbox),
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
    this.hostSandbox = undefined;
    this.available = {};
    this.catalog = buildCatalogPresentation(null);
    this.catalogRefreshQueue = Promise.resolve();
    this.catalogRefreshTimer = null;
    this.started = false;
    this.subscription = null;
    this.pairingHandler = null;

    this.infoCache = new Map();
    this.transcripts = new Map();
    // Sessions whose transcript state was created only from live stream frames
    // (before any sessions.open). They are pruned at turn end; opening the
    // session merges their in-flight state into the log rebuild first.
    this.transientTranscripts = new Set();
    this.runs = new Map();
    this.turnRuns = new Map();
    // Sessions whose latest turn ended (or whose live agent reported idle).
    // DSH's list row and cached info.running can lag behind turn/end; a settled
    // session must not be advertised as Running until a new turn starts.
    this.settledSessions = new Set();
    // Delivery state that survives a reconnect/session reopen inside this host
    // process: sessionId -> Map(userItemId -> delivery block).
    this.deliveries = new Map();
    this.lastSeq = new Map();
    this.uploads = new Map();
    this.queues = new Map();
    // Live events/frames that arrive while sessions.open is rebuilding history
    // from the durable log. They are replayed after the log snapshot is
    // installed so an event that lands during the read is never dropped.
    this.opening = new Map();
    this.interactions = new InteractionStore({ now });
    this.interactionRecords = new Map();
    this.interactionSubscription = null;
    // Last normalized built-in Agent Teams state per root Session (protocol
    // 1 additive v1.6) and the serialized key used for change detection.
    this.teamStates = new Map();
    this.teamKeys = new Map();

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
      sessionAutocomplete: (params, ctx) => this.sessionAutocomplete(params, ctx),
      sessionCommand: (params, ctx) => this.sessionCommand(params, ctx),
      workspaceList: (params, ctx) => this.workspaceList(params, ctx),
      workspaceBrowse: (params, ctx) => this.workspaceBrowse(params, ctx),
      interactionsAnswer: (params, ctx) => this.interactionsAnswer(params, ctx),
      alertsSnapshot: (ctx) => this.alertsSnapshot(ctx),
      getSessionSummary: (sessionId) => this.getSessionSummary(sessionId),
      saveUpload: (input) => this.saveUpload(input),
      handleHttp: (req, res, url, ctx) => this.handleHttp(req, res, url, ctx),
      refreshCatalog: (options) => this.refreshCatalog(options),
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
    if (typeof this.services.listSkills !== 'function') available.autocomplete = false;
    if (typeof this.services.listCommands !== 'function' || typeof this.services.executeCommand !== 'function') {
      available.hostCommands = false;
    }
    if (typeof this.services.readTeamState !== 'function') {
      available.agentTeams = false;
    } else if (available.agentTeams === undefined) {
      available.agentTeams = true;
    }
    this.available = available;
    this.capabilities = computeDshCapabilities({
      available,
      capabilities: this.config.capabilities,
      models: this.catalog.models,
      thinking: this.catalog.thinking,
    });
    this.hostSandbox = this.readHostSandbox();
    if (typeof this.services.subscribe === 'function') {
      this.subscription = this.services.subscribe({
        onSessionEvent: (sessionId, event) => this.handleIncomingEvent(sessionId, event),
        onAssistantStream: (sessionId, frame) => this.handleIncomingFrame(sessionId, frame),
        onAgentStatus: (sessionId, running) => this.handleIncomingStatus(sessionId, running),
        onCatalogChanged: () => this.scheduleCatalogRefresh(),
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

  /** Catalogs, capabilities and the host sandbox policy for the shared host server. */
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
      // Present only when the helper advertises sandboxPolicy; absent otherwise.
      ...(this.hostSandbox ? { sandbox: this.hostSandbox } : {}),
    };
  }

  // ------------------------------------------------------ sandbox policy --

  /** True when the helper advertises the read-only sandbox-policy capability. */
  sandboxEnabled() {
    return this.capabilities?.sandboxPolicy === true;
  }

  /** Read the host default policy from DSH services, or undefined when unsupported. */
  readHostSandbox() {
    if (!this.sandboxEnabled()) return undefined;
    try {
      if (typeof this.services.hostSandboxPolicy !== 'function') return undefined;
      const raw = this.services.hostSandboxPolicy();
      return raw ? normalizeSandboxPolicy(raw) : undefined;
    } catch (error) {
      this.logger.warn('DSH host sandbox policy unavailable', { message: error?.message ?? String(error) });
      return undefined;
    }
  }

  /**
   * Read one session's effective policy. Live sessions resolve from DSH's
   * services; a cold session needs its durable `events` (sessions.open reads
   * them) or a list-row hint, so callers without either get undefined.
   */
  readSessionSandbox(sessionId, options = {}) {
    if (!this.sandboxEnabled()) return undefined;
    try {
      const raw =
        typeof this.services.sessionSandboxPolicy === 'function'
          ? this.services.sessionSandboxPolicy(sessionId, options)
          : undefined;
      return raw ? normalizeSandboxPolicy(raw) : undefined;
    } catch (error) {
      this.logger.warn('DSH session sandbox policy unavailable', {
        message: error?.message ?? String(error),
      });
      return undefined;
    }
  }

  /**
   * Update one remembered session's sandbox policy and publish the refreshed
   * summary to open clients when it actually changed.
   */
  async applySessionSandbox(sessionId, sandbox) {
    if (!sandbox) return false;
    const info = await this.getInfo(sessionId).catch(() => null);
    if (!info) return false;
    if (sameSandbox(info.sandbox, sandbox)) return false;
    info.sandbox = sandbox;
    this.infoCache.set(sessionId, info);
    const summary = this.summaryFromInfo(info);
    if (summary && this.host && typeof this.host.broadcastSession === 'function') {
      this.host.broadcastSession(sessionId, 'updated', summary);
    }
    return true;
  }

  /** DSH recorded a permission preset/mode/approval change for this session. */
  async handlePermissionEvent(sessionId) {
    const sandbox = this.readSessionSandbox(sessionId);
    if (sandbox) await this.applySessionSandbox(sessionId, sandbox);
  }

  // ------------------------------------------------------------ catalogs --

  /**
   * Refresh the model/thinking catalog from the same DSH runtime source the
   * DSH picker uses (the DshServices `modelCatalog` seam: DSH 0.4
   * `ctx.modelController.catalog()`, with legacy fallbacks). The current
   * catalog is kept when the runtime call fails or times out.
   *
   * @param {{ context?: string, broadcast?: boolean, refreshSessions?: boolean }} [options]
   * @returns {Promise<boolean>} true when the host catalog changed
   */
  refreshCatalog({ context = 'manual', broadcast = true, refreshSessions = true } = {}) {
    if (typeof this.services.modelCatalog !== 'function') return Promise.resolve(false);
    const run = () => this.performCatalogRefresh({ context, broadcast, refreshSessions });
    this.catalogRefreshQueue = this.catalogRefreshQueue.then(run, run);
    return this.catalogRefreshQueue;
  }

  async performCatalogRefresh({ context, broadcast, refreshSessions }) {
    let rawCatalog;
    try {
      rawCatalog = await withTimeout(this.services.modelCatalog(), CATALOG_REFRESH_TIMEOUT_MS);
    } catch (error) {
      this.logger.warn('DSH model catalog refresh failed', {
        context,
        message: error?.message ?? String(error),
      });
      return false;
    }
    this.catalog = buildCatalogPresentation(rawCatalog);
    this.capabilities = computeDshCapabilities({
      available: this.available,
      capabilities: this.config.capabilities,
      models: this.catalog.models,
      thinking: this.catalog.thinking,
    });
    this.hostSandbox = this.readHostSandbox();
    const description = this.describe();
    if (this.host && typeof this.host.applyCatalog === 'function') {
      const result = this.host.applyCatalog(
        { ...description, capabilities: this.capabilities },
        { broadcast },
      );
      const changed = result?.changed === true;
      if (changed && refreshSessions && typeof this.host.broadcastSession === 'function') {
        // A catalog change can make stored thinking levels invalid for the
        // selected model; republish every session summary we already loaded so
        // open clients see the refreshed valid pair after the catalog event.
        // A host-default sandbox change can likewise move a session without its
        // own permission override, so re-read the policy for live sessions.
        for (const [sessionId, info] of [...this.infoCache]) {
          const sandbox = this.readSessionSandbox(sessionId);
          if (sandbox) info.sandbox = sandbox;
          const summary = this.summaryFromInfo(info);
          if (summary) this.host.broadcastSession(sessionId, 'updated', summary);
        }
      }
      return changed;
    }
    return false;
  }

  /**
   * DSH recorded a session model/thinking selection (from AgentLAN, the DSH
   * desktop or another client). Refresh the runtime catalog, then publish the
   * session summary so every open client sees the new valid model/thinking
   * pair and the levels currently available for the selected model.
   */
  async handleModelSelection(sessionId, selection) {
    const info = this.infoCache.get(sessionId);
    if (
      info &&
      isPlainObject(selection) &&
      typeof selection.provider === 'string' &&
      typeof selection.model === 'string'
    ) {
      info.selectedModel = {
        provider: selection.provider,
        model: selection.model,
        ...(typeof selection.reasoningEffort === 'string' && selection.reasoningEffort.length > 0
          ? { reasoningEffort: selection.reasoningEffort }
          : {}),
      };
    }
    await this.refreshCatalog({ context: 'model-selection' });
    if (!info) return;
    // No cached row means no client has opened/listed this session through the
    // helper; avoid a full listSessions lookup just for a selection event
    // (for example the event emitted by AgentLAN's own new-chat selection).
    // The next list/open reads the actual DSH selection.
    const summary = this.summaryFromInfo(info);
    if (summary && this.host && typeof this.host.broadcastSession === 'function') {
      this.host.broadcastSession(sessionId, 'updated', summary);
    }
  }

  /** Coalesce DSH catalog-change events into one background refresh. */
  scheduleCatalogRefresh() {
    if (this.catalogRefreshTimer !== null) return;
    this.catalogRefreshTimer = setTimeout(() => {
      this.catalogRefreshTimer = null;
      this.enqueue('_catalog', () => this.refreshCatalog({ context: 'dsh-event' }));
    }, CATALOG_REFRESH_DEBOUNCE_MS);
    this.catalogRefreshTimer.unref?.();
  }

  /** Attach the shared host server used for publishing events. */
  attachHost(host) {
    this.host = host;
  }

  /**
   * Refresh one root Session's built-in Agent Teams state from DSH's
   * projections and publish a full-replacement `team` event when the wire
   * value changed. Returns the current normalized state, or undefined when
   * the deployment cannot serve team state or the Session is a child.
   */
  async refreshTeamState(sessionId, { broadcast = true, updatedAt } = {}) {
    if (this.capabilities?.agentTeams !== true || typeof this.services.readTeamState !== 'function') {
      return undefined;
    }
    let raw;
    try {
      raw = await this.services.readTeamState(sessionId, {
        ...(updatedAt === undefined ? {} : { updatedAt }),
      });
    } catch (error) {
      this.logger.warn('DSH Agent Teams state read failed', {
        sessionId,
        message: error?.message ?? String(error),
      });
      return undefined;
    }
    if (raw === undefined || raw === null) {
      this.teamStates.delete(sessionId);
      this.teamKeys.delete(sessionId);
      return undefined;
    }
    let team;
    try {
      team = normalizeTeamState(raw);
    } catch (error) {
      this.logger.warn('DSH Agent Teams state normalization failed', {
        sessionId,
        message: error?.message ?? String(error),
      });
      return undefined;
    }
    const key = JSON.stringify(team);
    const changed = this.teamKeys.get(sessionId) !== key;
    this.teamStates.set(sessionId, team);
    this.teamKeys.set(sessionId, key);
    if (changed && broadcast) this.publish(sessionId, { type: 'team', team });
    return team;
  }

  /** Register the loopback pairing page handler (served through handleHttp). */
  setPairingHandler(handler) {
    this.pairingHandler = typeof handler === 'function' ? handler : null;
  }

  /** Stop live subscriptions, cancel pending interactions and drop queued work. */
  async stop() {
    if (this.catalogRefreshTimer !== null) {
      clearTimeout(this.catalogRefreshTimer);
      this.catalogRefreshTimer = null;
    }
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
    this.teamStates.clear();
    this.teamKeys.clear();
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

  // ------------------------------------------------------ delivery ticks --

  /** True when the host advertises delivery ticks and must publish them. */
  deliveryEnabled() {
    return this.capabilities?.deliveryTicks === true;
  }

  /** Build run bookkeeping shared by AgentLAN prompts and desktop-started turns. */
  createRun({ runId, turn, startedAt, userItemId }) {
    return {
      runId,
      turn,
      startedAt,
      ...(typeof userItemId === 'string' && userItemId.length > 0 ? { userItemId } : {}),
      delivery: {},
      delivered: new Set(),
      // attemptId -> { turn, step }, from assistant-stream start frames, so
      // chunk frames (which carry only attemptId) resolve to this run's turn.
      attempts: new Map(),
    };
  }

  /** Compact delivery block for the transcript item; undefined when no tick yet. */
  deliveryBlockFor(run) {
    const delivery = run?.delivery ?? {};
    const block = {};
    if (delivery.sentAt !== undefined) block.sentAt = delivery.sentAt;
    if (delivery.readAt !== undefined) block.readAt = delivery.readAt;
    if (delivery.failedAt !== undefined) block.failedAt = delivery.failedAt;
    if (delivery.error !== undefined) block.error = delivery.error;
    return Object.keys(block).length > 0 ? block : undefined;
  }

  /** Per-session map from user item id to the strongest known delivery block. */
  sessionDeliveries(sessionId) {
    let map = this.deliveries.get(sessionId);
    if (!map) {
      map = new Map();
      this.deliveries.set(sessionId, map);
    }
    return map;
  }

  /** Refresh the user item's delivery block in the transcript and reopen map. */
  syncRunDelivery(sessionId, run) {
    if (!run?.userItemId) return;
    const block = this.deliveryBlockFor(run);
    if (!block) return;
    this.sessionDeliveries(sessionId).set(run.userItemId, { ...block });
    const state = this.transcripts.get(sessionId);
    if (state) state.setDelivery(run.userItemId, block);
  }

  /** Publish each observed phase once, in sent -> read -> failed order. */
  flushRunDelivery(sessionId, run) {
    if (!this.deliveryEnabled() || !run?.userItemId) return;
    const delivery = run.delivery ?? {};
    const publishPhase = (phase, at, error) => {
      if (at === undefined || run.delivered.has(phase)) return;
      run.delivered.add(phase);
      const payload = { type: 'delivery', itemId: run.userItemId, runId: run.runId, phase, at };
      if (phase === 'failed' && typeof error === 'string' && error.length > 0) payload.error = error;
      this.publish(sessionId, payload);
    };
    publishPhase('sent', delivery.sentAt);
    publishPhase('read', delivery.readAt);
    publishPhase('failed', delivery.failedAt, delivery.error);
  }

  /**
   * Cloud `sent`: DSH just issued the engine request (assistant-stream start).
   * Prompt submission and turn start are not used: they can include
   * preparation before the engine request.
   */
  recordSent(sessionId, run, at = this.now()) {
    if (!this.deliveryEnabled() || !run || run.delivery.sentAt !== undefined) return false;
    run.delivery.sentAt = at;
    this.syncRunDelivery(sessionId, run);
    this.flushRunDelivery(sessionId, run);
    return true;
  }

  /**
   * Cloud `read`: the first model output chunk (or durable output) arrived,
   * approximating the cloud prefill boundary. Emits sent first when absent.
   */
  recordRead(sessionId, run, at = this.now()) {
    if (!this.deliveryEnabled() || !run) return false;
    if (run.delivery.readAt !== undefined || run.delivery.failedAt !== undefined) return false;
    if (run.delivery.sentAt === undefined) run.delivery.sentAt = at;
    run.delivery.readAt = at;
    this.syncRunDelivery(sessionId, run);
    this.flushRunDelivery(sessionId, run);
    return true;
  }

  /** `failed` only while the item is still at sent/none: never downgrade a read item. */
  recordFailed(sessionId, run, message, at = this.now()) {
    if (!this.deliveryEnabled() || !run) return false;
    if (run.delivery.readAt !== undefined || run.delivery.failedAt !== undefined) return false;
    run.delivery.failedAt = at;
    if (typeof message === 'string' && message.length > 0) run.delivery.error = message;
    this.syncRunDelivery(sessionId, run);
    this.flushRunDelivery(sessionId, run);
    return true;
  }

  /** Bind a run to the durable user item for its prompt, then flush pending ticks. */
  bindRunUserItem(sessionId, itemId) {
    const run = this.runs.get(sessionId);
    if (!run || typeof itemId !== 'string' || itemId.length === 0) return;
    if (run.userItemId !== itemId) {
      if (run.userItemId !== undefined) this.deliveries.get(sessionId)?.delete(run.userItemId);
      run.userItemId = itemId;
    }
    this.syncRunDelivery(sessionId, run);
    this.flushRunDelivery(sessionId, run);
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
    const opening = this.opening.get(sessionId);
    if (opening) {
      opening.entries.push({ kind: 'event', event });
      return;
    }
    this.enqueue(sessionId, () => this.processSessionEvent(sessionId, event));
  }

  handleIncomingFrame(sessionId, frame) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return;
    const opening = this.opening.get(sessionId);
    if (opening) {
      opening.entries.push({ kind: 'frame', frame });
      return;
    }
    this.enqueue(sessionId, async () => this.processStreamFrame(sessionId, frame));
  }

  handleIncomingStatus(sessionId, running) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return;
    this.enqueue(sessionId, async () => {
      const info = this.infoCache.get(sessionId);
      const next = running === true;
      const changed = info ? info.running !== next : false;
      if (info) info.running = next;
      if (!next) this.settledSessions.add(sessionId);
      // agent/status idle can land after turn/end. The terminal run already
      // carries and broadcasts the settled summary when a tracked run ends;
      // for an untracked status flip (for example a session the helper only
      // knows from DSH's list) publish the corrected summary here.
      if (
        info &&
        (changed || (this.runs.has(sessionId) && !this.isSessionRunning(sessionId, info))) &&
        this.host &&
        typeof this.host.broadcastSession === 'function'
      ) {
        const summary = this.summaryFromInfo(info);
        if (summary) this.host.broadcastSession(sessionId, 'updated', summary);
      }
      // Member activity in TeamState may change when a child Agent's status
      // flips (running -> idle); refresh any root whose roster names it.
      if (this.capabilities?.agentTeams === true) {
        for (const [rootId, team] of [...this.teamStates]) {
          if (rootId === sessionId) continue;
          if (!Array.isArray(team.members) || !team.members.some((member) => member.id === sessionId)) continue;
          await this.refreshTeamState(rootId, { broadcast: true });
        }
      }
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

    if (event.type === 'team/mode' || event.type === 'team/task') {
      // Durable built-in Agent Teams records are log-only and never transcript
      // rows; they drive the Session's TeamState instead.
      await this.refreshTeamState(sessionId, {
        ...(typeof event.time === 'number' ? { updatedAt: event.time } : {}),
      });
      return;
    }
    if (event.type === 'subagent/catalog') {
      // The parent-owned catalog feeds both the Team roster and the transcript
      // agentUpdate label resolution (the latter runs in the fallthrough).
      await this.refreshTeamState(sessionId, {
        ...(typeof event.time === 'number' ? { updatedAt: event.time } : {}),
      });
    }

    if (event.type === 'session/title') {
      const title = typeof event.data?.title === 'string' ? event.data.title : undefined;
      if (title !== undefined) {
        const info = this.infoCache.get(sessionId);
        if (info) info.title = title;
      }
      return;
    }
    if (event.type === 'model/selection') {
      await this.handleModelSelection(sessionId, event.data);
      return;
    }
    if (event.type === 'permission/preset' || event.type === 'sandbox/mode' || event.type === 'approval/policy') {
      // DSH's durable permission policy events (log-only, never transcript).
      await this.handlePermissionEvent(sessionId);
      return;
    }
    if (event.type === 'user/message') {
      const reply = parseQuestionReply(event.data);
      if (reply) {
        await this.handleQuestionReplyEvent(sessionId, reply);
        return;
      }
      // A person's prompt: ingest the transcript item, then bind the active
      // run to its deterministic item id so delivery ticks target that item.
      const prompt = isUserPromptEvent(event);
      const events = state ? state.ingestDurable(event, { live: true }) : [];
      if (prompt) {
        const run = this.runs.get(sessionId);
        if (run) {
          const itemId = (state ? state.findUserItemIdForRun(run.runId) : undefined) ?? userItemIdForEvent(event);
          this.bindRunUserItem(sessionId, itemId);
        }
      }
      for (const outgoing of events) this.publish(sessionId, outgoing);
      return;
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
      if (this.transientTranscripts.has(sessionId)) {
        this.transientTranscripts.delete(sessionId);
        if (this.transcripts.get(sessionId) === state) this.transcripts.delete(sessionId);
      }
      return;
    }
    // Durable assistant output is the read-tick fallback when no stream chunk
    // was observed. It is recorded before the item events are published.
    const run = this.runs.get(sessionId);
    if (run && isDurableOutputEvent(event)) this.recordRead(sessionId, run);
    if (state) {
      const events = state.ingestDurable(event, { live: true });
      for (const outgoing of events) this.publish(sessionId, outgoing);
    }
  }

  async processStreamFrame(sessionId, frame) {
    // Delivery ticks track the engine request/response even when no client has
    // the session open; item events still need a transcript state.
    if (isPlainObject(frame)) {
      const run = this.runs.get(sessionId);
      if (run) {
        const attemptId =
          typeof frame.attemptId === 'string' || typeof frame.attemptId === 'number' ? String(frame.attemptId) : undefined;
        if (frame.type === 'start') {
          if (attemptId) run.attempts.set(attemptId, { turn: frame.turn, step: frame.step });
          if (Number.isFinite(frame.turn) && run.turn === frame.turn) this.recordSent(sessionId, run);
        } else if (frame.type === 'chunk' && isEngineOutputChunk(frame.chunk)) {
          const attempt = attemptId ? run.attempts.get(attemptId) : undefined;
          const turn = attempt?.turn ?? frame.turn;
          if (Number.isFinite(turn) && run.turn === turn) this.recordRead(sessionId, run);
        }
      }
    }
    let state = this.transcripts.get(sessionId);
    if (!state) {
      // An assistant attempt can start before the session's first open (for
      // example from the desktop). Track its in-flight stream from the start
      // frame so the first sessions.open can carry it over the log rebuild;
      // chunks alone cannot register an attempt without that state.
      if (!isPlainObject(frame) || frame.type !== 'start') return;
      state = new TranscriptState(sessionId, {
        now: this.now,
        runIdForTurn: (turn) => this.lookupRunId(sessionId, turn),
        agentUpdates: this.capabilities?.agentUpdates !== false,
        teamEnabled: () => this.teamStates.get(sessionId)?.enabled === true,
        rootSessionId: sessionId,
      });
      this.transcripts.set(sessionId, state);
      this.transientTranscripts.add(sessionId);
    }
    const events = state.handleStreamFrame(frame);
    for (const outgoing of events) this.publish(sessionId, outgoing);
  }

  async handleTurnStart(sessionId, event) {
    const turn = event.data?.turn;
    if (typeof turn !== 'number' || !Number.isFinite(turn)) return;
    // A durable turn start clears the settled marker before any summary is
    // computed, including a late agent/status idle from the previous turn.
    this.settledSessions.delete(sessionId);
    const existing = this.runs.get(sessionId);
    if (existing) {
      if (existing.turn === null || existing.turn === undefined) {
        existing.turn = turn;
        this.rememberTurn(sessionId, turn, existing.runId);
      }
      return;
    }
    const run = this.createRun({
      runId: `run_turn_${turn}`,
      turn,
      startedAt: typeof event.time === 'number' ? event.time : this.now(),
    });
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
    const mapped = mapTurnEndReason(data.reason);
    // A failed run that never reached output gets a failed tick; a read item
    // is never downgraded, and a stopped run keeps the tick state it had.
    if (run && mapped.status === 'error') {
      this.recordFailed(sessionId, run, mapped.error?.message, this.now());
    }
    this.runs.delete(sessionId);
    // turn/end is authoritative that this run is settled. DSH's cached
    // info.running and live agent status can still flip idle a moment later, so
    // do not let either produce a Running summary for the terminal event.
    this.settledSessions.add(sessionId);
    const cached = this.infoCache.get(sessionId);
    if (cached) cached.running = false;
    const summary = await this.refreshSummary(sessionId);
    this.publish(sessionId, {
      type: 'run',
      runId,
      status: mapped.status,
      endedAt: typeof event.time === 'number' ? event.time : this.now(),
      ...(mapped.error ? { error: mapped.error } : {}),
      ...(summary ? { session: summary } : {}),
    });
    // Also reconcile chat-list/other subscribers that update rows from
    // `session updated` events rather than only terminal run events.
    if (summary && this.host && typeof this.host.broadcastSession === 'function') {
      this.host.broadcastSession(sessionId, 'updated', summary);
    }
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

  rememberInfo(row) {
    const info = normalizeInfoRow(row);
    if (!info) return null;
    // A cold list row may carry no sandbox hint (for example a `custom` preset
    // only resolvable from the durable log). Keep the policy already learned
    // for this session instead of dropping it on the next list refresh.
    const existing = this.infoCache.get(info.sessionId);
    if (!info.sandbox && existing?.sandbox) info.sandbox = existing.sandbox;
    this.infoCache.set(info.sessionId, info);
    return info;
  }

  rememberInfos(rows) {
    for (const row of Array.isArray(rows) ? rows : []) this.rememberInfo(row);
  }

  async getInfo(sessionId) {
    // The list command remembers every session row it returned. Opening a chat,
    // sending a prompt or changing model/thinking should not pay for another full
    // session list through services.getSession(); the live session events keep
    // the remembered title/running/model selection current. Only a miss (for
    // example a deep link opened before the list arrived) asks DSH directly.
    const cached = this.infoCache.get(sessionId);
    if (cached) return cached;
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

  /** Live agent status from DSH, or undefined when the harness has no probe. */
  liveRunning(sessionId) {
    if (typeof this.services.isRunning !== 'function') return undefined;
    try {
      return this.services.isRunning(sessionId) === true;
    } catch {
      return false;
    }
  }

  /**
   * Whether a session should be advertised as running.
   *
   * `this.runs` is the host's own active run; otherwise live DSH agent status
   * is authoritative over a possibly stale cached list row. Once a turn ends
   * (or the agent reports idle), the session stays settled until a new turn
   * starts, even while a late agent/status or list result still carries true.
   */
  isSessionRunning(sessionId, info) {
    const live = this.liveRunning(sessionId);
    if (this.runs.has(sessionId)) {
      // If DSH's live agent already reports idle after an idle status event,
      // the run is ending even if its terminal turn/end is still in flight.
      if (this.settledSessions.has(sessionId) && live === false) return false;
      return true;
    }
    if (this.settledSessions.has(sessionId)) return false;
    if (live !== undefined) return live;
    return info?.running === true;
  }

  /**
   * The run that may currently be exposed as activeRun, or null when a status
   * idle already settled it and its turn/end is still in flight.
   */
  activeRunFor(sessionId) {
    const run = this.runs.get(sessionId);
    if (!run) return null;
    if (this.settledSessions.has(sessionId) && this.liveRunning(sessionId) === false) return null;
    return run;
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
    const thinking = modelInfo ? resolveDshSessionThinking(modelInfo, selectedThinking) : selectedThinking;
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
        running: this.isSessionRunning(info.sessionId, info),
        pendingInteractions: this.interactions.pendingCount(info.sessionId),
        model,
        thinking,
        // Only advertise a policy when the helper advertises the capability.
        sandbox: this.sandboxEnabled() ? info.sandbox : undefined,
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
    const sessions = page
      .map((row) => this.summaryFromInfo(this.infoCache.get(row.sessionId) ?? normalizeInfoRow(row)))
      .filter(Boolean);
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
      const summary = this.summaryFromInfo(this.infoCache.get(row.sessionId) ?? normalizeInfoRow(row));
      if (!summary || included.has(row.sessionId)) continue;
      included.add(row.sessionId);
      results.push({ session: summary, match: 'title', snippet: row.title.slice(0, 240) });
    }
    for (const hit of Array.isArray(hits) ? hits : []) {
      if (results.length >= limit) break;
      if (!isPlainObject(hit) || typeof hit.sessionId !== 'string' || included.has(hit.sessionId)) continue;
      const row = byId.get(hit.sessionId);
      if (!row) continue;
      const summary = this.summaryFromInfo(this.infoCache.get(hit.sessionId) ?? normalizeInfoRow(row));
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
    const requestStartedAt = this.now();
    const workspacePath = this.resolvePathInput(params.workspaceId);
    const known = await this.services.listWorkspaces();
    const knownMatch = (Array.isArray(known) ? known : []).find(
      (workspace) => typeof workspace?.path === 'string' && path.resolve(workspace.path) === workspacePath,
    );
    if (!knownMatch && !this.isWithinRoots(workspacePath)) {
      throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
    }

    await this.refreshCatalog({ context: 'sessions.create' });
    let selection = null;
    const defaultInfo = this.catalog.defaultModel
      ? this.catalog.modelMap.get(this.catalog.defaultModel)
      : undefined;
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
        // DSH's own picker selects a model with that model's
        // reasoning.defaultEffort; a model without one keeps the provider
        // default, so no explicit effort is sent.
        reasoningEffort = modelInfo.defaultThinking;
      }
      selection = { provider: modelInfo.provider, model: modelInfo.model, ...(reasoningEffort ? { reasoningEffort } : {}) };
    } else if (defaultInfo) {
      // Follow DSH's own new-chat default selection (agentDefaultModel) exactly
      // while it is valid for the current catalog. Passing no selection lets
      // DSH create from its own default and avoids selectModel rewriting that
      // default with a different level. A stale effort left by a catalog
      // change is normalized to the model's own default instead.
      const defaultEffort = this.catalog.defaultSelection?.reasoningEffort;
      const defaultValid =
        defaultEffort === undefined || modelThinkingIds(defaultInfo).includes(defaultEffort);
      if (!defaultValid) {
        const reasoningEffort = defaultInfo.defaultThinking;
        selection = {
          provider: defaultInfo.provider,
          model: defaultInfo.model,
          ...(reasoningEffort ? { reasoningEffort } : {}),
        };
      }
    }

    const createStage = { phase: 'resolve-workspace', workspaceId: null, sessionId: null };
    let creationTimedOut = false;
    const creation = (async () => {
      const resolvedWorkspace = await this.services.resolveWorkspace(workspacePath);
      createStage.workspaceId = typeof resolvedWorkspace?.workspaceId === 'string' ? resolvedWorkspace.workspaceId : null;
      createStage.phase = 'create-session';
      const createdSession = await this.services.createSession({
        workspaceId: resolvedWorkspace?.workspaceId,
        cwd: resolvedWorkspace?.cwd ?? workspacePath,
        selection,
      });
      createStage.sessionId = typeof createdSession?.sessionId === 'string' ? createdSession.sessionId : null;
      createStage.phase = 'created';
      return { resolved: resolvedWorkspace, created: createdSession };
    })();
    creation.then(
      () => {
        const elapsedMs = this.now() - requestStartedAt;
        if (creationTimedOut) {
          this.logger.warn('DSH session creation completed after timeout', {
            elapsedMs,
            stage: createStage.phase,
            workspacePath,
            workspaceId: createStage.workspaceId,
            sessionId: createStage.sessionId,
          });
        } else if (elapsedMs > 2000) {
          this.logger.warn('DSH session creation was slow', {
            elapsedMs,
            stage: createStage.phase,
            workspacePath,
            workspaceId: createStage.workspaceId,
            sessionId: createStage.sessionId,
          });
        }
      },
      (error) => {
        if (!creationTimedOut) return;
        this.logger.warn('DSH session creation failed after timeout', {
          elapsedMs: this.now() - requestStartedAt,
          stage: createStage.phase,
          workspacePath,
          workspaceId: createStage.workspaceId,
          message: error?.message ?? String(error),
        });
      },
    );
    let resolved;
    let created;
    try {
      const remainingMs = Math.max(1000, this.config.sessionCreateTimeoutMs - (this.now() - requestStartedAt));
      const outcome = await withTimeout(creation, remainingMs, SESSION_CREATE_TIMEOUT_MESSAGE);
      resolved = outcome.resolved;
      created = outcome.created;
    } catch (error) {
      const elapsedMs = this.now() - requestStartedAt;
      if (error?.message === SESSION_CREATE_TIMEOUT_MESSAGE) {
        creationTimedOut = true;
        this.logger.warn('DSH session creation timed out', {
          elapsedMs,
          stage: createStage.phase,
          workspacePath,
          workspaceId: createStage.workspaceId,
          sessionId: createStage.sessionId,
        });
        throw new HostError(
          'busy',
          'The DSH host did not finish creating the chat in time. It may still be finishing; check the chat list before retrying.',
        );
      }
      this.logger.warn('DSH session creation failed', {
        elapsedMs,
        stage: createStage.phase,
        workspacePath,
        workspaceId: createStage.workspaceId,
        message: error?.message ?? String(error),
      });
      throw error;
    }
    const sessionId = created?.sessionId;
    if (typeof sessionId !== 'string' || sessionId.length === 0) {
      throw new Error('DSH services returned an invalid session id');
    }
    let appliedTitle = '';
    if (params.title !== undefined) {
      try {
        await this.services.renameSession(sessionId, params.title);
        appliedTitle = params.title;
      } catch (error) {
        this.logger.warn('DSH new chat title was not applied', { message: error?.message ?? String(error) });
      }
    }
    // Build the new chat's summary from what creation already knows instead of
    // calling getSession/listSessions: a full DSH session list over a large
    // store takes seconds and used to run inside sessions.create before the
    // response could be sent.
    let info = this.infoCache.get(sessionId);
    if (!info) {
      const now = this.now();
      info = normalizeInfoRow({
        sessionId,
        title: appliedTitle,
        cwd: workspacePath,
        workspacePath,
        workspaceId: resolved?.workspaceId ?? knownMatch?.id,
        workspaceTitle: resolved?.title ?? knownMatch?.title,
        createdAt: now,
        updatedAt: now,
        running: false,
        pinned: false,
        archived: false,
        // The selection we sent, or DSH's own default when none was sent, is
        // the truthful seed until a list/open refresh replaces it.
        selectedModel: selection ?? this.catalog.defaultSelection ?? undefined,
      });
      if (info) this.infoCache.set(sessionId, info);
    }
    if (info && !info.sandbox) {
      // A brand-new session's list row can predate its projection cache; ask
      // the live DSH services (or the row hint) for the current policy.
      const sandbox = this.readSessionSandbox(sessionId);
      if (sandbox) info.sandbox = sandbox;
    }
    return { session: this.summaryFromInfo(info) };
  }

  async sessionsOpen(params) {
    const sessionId = params.sessionId;
    // Events/frames can arrive while getInfo/readSessionEvents are awaiting.
    // Buffer them from the very start of the open and replay them after the
    // durable snapshot is installed; otherwise they are processed against the
    // previous (or no) transcript state and are missing from both the returned
    // snapshot and later live updates. Agent Teams chats are especially prone
    // to this because a long running captain session keeps emitting main-chat
    // thinking/tool events and team updates while the log is being read.
    let opening = this.opening.get(sessionId);
    if (!opening) {
      opening = { count: 0, entries: [] };
      this.opening.set(sessionId, opening);
    }
    opening.count += 1;
    try {
      const info = await this.getInfo(sessionId);
      if (!info) throw new HostError('not-found', 'Chat not found.');
      const log = await this.services.readSessionEvents(sessionId);
      const events = Array.isArray(log?.events) ? log.events : [];

      // Load the root Session's built-in Agent Teams state before rebuilding
      // the transcript so reopened history and live updates classify
      // agentUpdate rows with the same Team context.
      await this.refreshTeamState(sessionId, { broadcast: true });

      // A cold session's list row only carries its preset hint; the durable log
      // read for this open resolves the exact effective policy (notably for a
      // `custom` preset with no matching bundle). A live session resolves from
      // DSH's services instead of the log.
      const refinedSandbox = this.readSessionSandbox(sessionId, { events, cwd: info.cwd });
      if (refinedSandbox) await this.applySessionSandbox(sessionId, refinedSandbox);

      const maxSeq = maxEventSeq(events);
      const previous = this.lastSeq.get(sessionId);
      if (previous === undefined || maxSeq > previous) this.lastSeq.set(sessionId, maxSeq);

      const openTurn = openTurnFromEvents(events);
      // A durable open turn alone does not prove the session is live: a crash,
      // forced stop or history-only copy can leave turn/start without turn/end.
      // Reconstruct an active run only when DSH's live agent is actually
      // running; otherwise sessions.open must report activeRun: null and a
      // settled summary instead of a phantom run_turn_N.
      const liveRunning = this.liveRunning(sessionId);
      if (openTurn && liveRunning === true && !this.runs.has(sessionId)) {
        this.settledSessions.delete(sessionId);
        const run = this.createRun({
          runId: `run_turn_${openTurn.turn}`,
          turn: openTurn.turn,
          startedAt: openTurn.startedAt ?? this.now(),
        });
        this.runs.set(sessionId, run);
        this.rememberTurn(sessionId, openTurn.turn, run.runId);
      }

      const previousState = this.transcripts.get(sessionId);
      const state = TranscriptState.fromEvents(sessionId, events, {
        now: this.now,
        runIdForTurn: (turn) => this.lookupRunId(sessionId, turn),
        agentUpdates: this.capabilities?.agentUpdates !== false,
        teamEnabled: () => this.teamStates.get(sessionId)?.enabled === true,
        rootSessionId: sessionId,
      });
      // The durable log has no in-flight assistant stream until the attempt
      // settles. Carry the live thinking/answer rows and attempt registrations
      // from the previous state so a reopen during a streaming step keeps its
      // work details and later chunks keep updating them.
      state.carryLiveStateFrom(previousState, { events });
      this.transcripts.set(sessionId, state);
      this.transientTranscripts.delete(sessionId);

      // Replay the live events/frames that landed during the log read, in
      // arrival order, so they are part of this snapshot and the live state.
      while (opening.entries.length > 0) {
        const entry = opening.entries.shift();
        if (entry.kind === 'frame') await this.processStreamFrame(sessionId, entry.frame);
        else await this.processSessionEvent(sessionId, entry.event);
      }

      // Restore the strongest delivery state this host process still tracks:
      // reconnect reopens are rebuilt from the durable log, which has no ticks.
      const deliveryMap = this.deliveries.get(sessionId);
      if (deliveryMap && this.deliveryEnabled()) {
        for (const [itemId, block] of deliveryMap) state.setDelivery(itemId, block);
      }
      const run = this.runs.get(sessionId);
      if (run) {
        if (run.userItemId === undefined) {
          const itemId = state.findUserItemIdForRun(run.runId);
          if (itemId) run.userItemId = itemId;
        }
        this.syncRunDelivery(sessionId, run);
        this.flushRunDelivery(sessionId, run);
      }
      const activeRun = this.activeRunFor(sessionId);
      // Recompute after replaying buffered events so the snapshot reflects
      // team changes that landed while the durable log was being read.
      const team = await this.refreshTeamState(sessionId, { broadcast: true });
      const result = {
        session: this.summaryFromInfo(info),
        transcript: { items: state.snapshot() },
        pendingInteractions: this.interactions.pendingInteractions(sessionId),
        activeRun: activeRun ? { runId: activeRun.runId, startedAt: activeRun.startedAt } : null,
      };
      if (this.capabilities?.agentTeams === true && team !== undefined) result.team = team;
      return result;
    } finally {
      opening.count -= 1;
      if (opening.count === 0) {
        this.opening.delete(sessionId);
        // Any entry that arrived after the replay loop (or before an open
        // failure) goes through the normal live queue now.
        const remaining = opening.entries.splice(0);
        for (const entry of remaining) {
          if (entry.kind === 'frame') this.handleIncomingFrame(sessionId, entry.frame);
          else this.handleIncomingEvent(sessionId, entry.event);
        }
      }
    }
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

    const consumeUploads = () => {
      if (uploadIds.length === 0) return;
      for (const uploadId of uploadIds) uploadMap.delete(uploadId);
      if (uploadMap.size === 0) this.uploads.delete(sessionId);
    };

    // Busy check and reservation are synchronous: no await between them, so two
    // clients cannot both start a run on one session.
    const running = this.isSessionRunning(sessionId, info);
    const delivery = params.delivery;
    if (delivery !== undefined && running) {
      // v1.6.1 follow-up into the active DSH run. The host accepts it into
      // DSH's inbox, keeps the current AgentLAN run, and publishes the user
      // item later when DSH admits the durable user/message (its source.rpcId
      // matches the returned deterministic userItemId).
      const requestId = `req_${randomBytes(12).toString('base64url')}`;
      const activeRunId = this.runs.get(sessionId)?.runId ?? '';
      await this.services.prompt(sessionId, { requestId, content, mode: delivery });
      consumeUploads();
      return {
        sessionId,
        runId: activeRunId,
        userItemId: userItemIdForRequest(requestId),
        queued: true,
        delivery,
      };
    }
    if (running) throw new HostError('busy', 'The chat is already working.');

    const requestId = `req_${randomBytes(12).toString('base64url')}`;
    const run = this.createRun({
      runId: `run_${requestId}`,
      turn: null,
      startedAt: this.now(),
      userItemId: userItemIdForRequest(requestId),
    });
    this.settledSessions.delete(sessionId);
    this.runs.set(sessionId, run);
    try {
      await this.services.prompt(sessionId, {
        requestId,
        content,
        ...(delivery !== undefined ? { mode: delivery } : {}),
      });
    } catch (error) {
      if (this.runs.get(sessionId) === run) this.runs.delete(sessionId);
      throw error;
    }
    consumeUploads();
    const summary = this.getSessionSummary(sessionId);
    this.publish(sessionId, {
      type: 'run',
      runId: run.runId,
      status: 'started',
      startedAt: run.startedAt,
      ...(summary ? { session: summary } : {}),
    });
    return {
      sessionId,
      runId: run.runId,
      userItemId: userItemIdForRequest(requestId),
      ...(delivery !== undefined ? { queued: false, delivery } : {}),
    };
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
    await this.refreshCatalog({ context: 'session.setModel' });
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
    await this.refreshCatalog({ context: 'session.setThinking' });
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

  /**
   * Composer autocomplete for the `/` trigger.
   *
   * Without `include: ["commands"]` this is the v1.5.1 skill-only catalog.
   * With it, and when the host advertises `hostCommands`, DSH's host command
   * catalog comes first in DSH web's usage order, then the skills. A catalog
   * that cannot be read yields the same empty group DSH web shows for a failed
   * fetch; an unknown session is still `not-found`.
   */
  async sessionAutocomplete(params) {
    if (this.capabilities?.autocomplete !== true || typeof this.services.listSkills !== 'function') {
      throw notSupportedError('autocomplete');
    }
    const includeCommands =
      this.capabilities?.hostCommands === true &&
      typeof this.services.listCommands === 'function' &&
      Array.isArray(params.include) &&
      params.include.includes('commands');
    let commands = [];
    if (includeCommands) {
      try {
        commands = await this.services.listCommands(params.sessionId);
      } catch (error) {
        if (error instanceof HostError && (error.code === 'not-found' || error.code === 'not-supported')) throw error;
        this.logger.warn('DSH command catalog unavailable for autocomplete', {
          sessionId: params.sessionId,
          message: error?.message ?? String(error),
        });
        commands = [];
      }
    }
    let skills;
    try {
      skills = await this.services.listSkills(params.sessionId);
    } catch (error) {
      if (error instanceof HostError && (error.code === 'not-found' || error.code === 'not-supported')) throw error;
      this.logger.warn('DSH skill catalog unavailable for autocomplete', {
        sessionId: params.sessionId,
        message: error?.message ?? String(error),
      });
      skills = [];
    }
    return dshAutocompleteResult(params.sessionId, skills, params.query, commands);
  }

  /**
   * `session.command`: run one complete slash-command line through DSH's own
   * command registry.
   *
   * The line is trimmed and parsed first; a line that is not a slash command,
   * or names no command in the session's effective catalog, returns
   * `matched: false` without activating a cold session or touching uploads so
   * the client can send the same text through `session.prompt`. DSH's built-in
   * session log export is matched but refused with a command error instead of
   * running its web-download handler. A matched command executes against the
   * live (or resolved) agent; uploads are consumed only on command success.
   */
  async sessionCommand(params) {
    if (
      this.capabilities?.hostCommands !== true ||
      typeof this.services.listCommands !== 'function' ||
      typeof this.services.executeCommand !== 'function'
    ) {
      throw notSupportedError('hostCommands');
    }
    const sessionId = params.sessionId;
    const trimmed = params.line.trim();
    const match = /^\/([a-z][a-z0-9_-]*)(?=$|[\t\n\r ])/u.exec(trimmed);
    if (!match) return { sessionId, matched: false };
    const name = match[1];

    let commands;
    try {
      commands = await this.services.listCommands(sessionId);
    } catch (error) {
      if (error instanceof HostError) throw error;
      this.logger.warn('DSH command catalog unavailable for session.command', {
        sessionId,
        message: error?.message ?? String(error),
      });
      return { sessionId, matched: false };
    }
    const descriptor = (Array.isArray(commands) ? commands : []).find((entry) => entry?.name === name);
    if (!descriptor) return { sessionId, matched: false };

    if (descriptor.definitionId === DSH_EXPORT_DEFINITION_ID) {
      return {
        sessionId,
        matched: true,
        command: {
          name,
          kind: 'error',
          text: 'Session log ZIP download is not available in AgentLAN; use DSH web to export this session.',
        },
      };
    }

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
    let attachments = [];
    if (refs.length > 0) {
      try {
        attachments = await this.services.buildPromptContent({ sessionId, text: '', refs });
      } catch (error) {
        if (error instanceof HostError) throw error;
        throw new HostError(
          'bad-request',
          typeof error?.message === 'string' && error.message.length > 0
            ? error.message
            : 'An attachment is no longer available; attach it again.',
        );
      }
      if (!Array.isArray(attachments)) attachments = [];
    }

    let result;
    try {
      result = await this.services.executeCommand({ sessionId, line: trimmed, attachments });
    } catch (error) {
      if (error instanceof HostError) throw error;
      throw new HostError(
        'bad-request',
        typeof error?.message === 'string' && error.message.length > 0
          ? error.message
          : 'The DSH host could not run that command.',
      );
    }
    if (result === undefined || result === null) return { sessionId, matched: false };
    const kind = result.kind === 'success' || result.kind === 'error' ? result.kind : undefined;
    if (kind === undefined) throw new Error('DSH command execution returned an invalid result');
    if (kind === 'success' && uploadIds.length > 0) {
      for (const uploadId of uploadIds) uploadMap.delete(uploadId);
      if (uploadMap.size === 0) this.uploads.delete(sessionId);
    }
    return {
      sessionId,
      matched: true,
      command: { name, kind, ...(typeof result.text === 'string' ? { text: result.text } : {}) },
    };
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
    const descriptor = normalizeQuestionRequest(request, {
      id,
      now: this.now(),
      allowCustom: this.capabilities?.questionCustomAnswers !== false,
    });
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
      if (!this.activeRunFor(sessionId)) continue;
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
