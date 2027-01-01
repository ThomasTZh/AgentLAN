/**
 * AgentLAN Pi host.
 *
 * Owns live Pi sessions on the local network: one `pi --mode rpc` child per
 * live session, multiplexed to every connected AgentLAN client; idle children
 * are stopped and resumed from the Pi session store on the next prompt. All
 * transport, auth, validation, routing and mDNS rules come from hosts/shared.
 */

import { randomUUID } from 'node:crypto';
import { chmod, mkdir, readFile, rename, rm, stat, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  DEFAULT_PORTS,
  HostError,
  InteractionStore,
  createHostServer,
  createLogger,
  createWorkspaceBrowser,
  defaultPinPath,
  detectLanAddresses,
  formatPairingUri,
  isLoopback,
  modelThinkingIds,
  normalizeAttachment,
  notSupportedError,
  resolveModelThinking,
  writeUploadFile,
} from '../../shared/src/index.js';
import { piAutocompleteResult, probePiCommands } from './autocomplete.js';
import { SessionCatalog, defaultSessionDir } from './session-catalog.js';
import {
  buildThinkingCatalog,
  catalogFromOptions,
  finalizePiCatalog,
  probePiCatalog,
  resolvePiBinary,
} from './pi-catalog.js';
import { PiSession, composePromptText, snapshotItem } from './pi-session.js';
import { PiRpcClient } from './pi-rpc.js';
import { handleDesktopPage } from './desktop-page.js';
import { collapseWhitespace, piModelId } from './normalize.js';

const DEFAULT_IDLE_TIMEOUT_MS = 5 * 60 * 1000;
const DEFAULT_REQUEST_TIMEOUT_MS = 30_000;
const DEFAULT_STARTUP_TIMEOUT_MS = 10_000;
const DEFAULT_PROMPT_TIMEOUT_MS = 60_000;
const DEFAULT_ABORT_TIMEOUT_MS = 10_000;
/** `/compact` runs a model summarization, so it gets a longer timeout than other commands. */
const DEFAULT_COMMAND_TIMEOUT_MS = 120_000;
const DEFAULT_CHILD_CLOSE_GRACE_MS = 1_500;
const DEFAULT_CATALOG_TIMEOUT_MS = 8_000;
const DEFAULT_AUTOCOMPLETE_TIMEOUT_MS = 8_000;
/** How long a cold-session `get_commands` probe result is reused between keystrokes. */
const DEFAULT_AUTOCOMPLETE_CACHE_MS = 30_000;
const MAX_KNOWN_WORKSPACES = 12;

function safeSessionDirName(sessionId) {
  const safe = String(sessionId).replace(/[^A-Za-z0-9._-]/g, '_').slice(0, 120);
  return safe.length > 0 ? safe : 'session';
}

function positiveIntOr(value, fallback) {
  return Number.isInteger(value) && value > 0 ? value : fallback;
}

function nonNegativeIntOr(value, fallback) {
  return Number.isInteger(value) && value >= 0 ? value : fallback;
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

/** User-facing text for Pi's CompactionResult: token counts when Pi reports them. */
function piCompactionText(result) {
  const before = result && typeof result === 'object' ? result.tokensBefore : undefined;
  const after = result && typeof result === 'object' ? result.estimatedTokensAfter : undefined;
  if (typeof before === 'number' && Number.isFinite(before) && typeof after === 'number' && Number.isFinite(after)) {
    return `Compacted the session context (~${Math.round(before)} → ~${Math.round(after)} tokens).`;
  }
  return 'Compacted the session context.';
}

export class PiHost {
  /**
   * @param {object} [options]
   */
  constructor(options = {}) {
    if (options === null || typeof options !== 'object') throw new TypeError('PiHost options must be an object');
    this.options = options;
    this.env = options.env ?? process.env;
    this.home = typeof options.home === 'string' && options.home.length > 0 ? options.home : os.homedir();
    this.name = typeof options.name === 'string' && options.name.trim().length > 0
      ? options.name.trim()
      : `Pi on ${os.hostname()}`;
    this.version = typeof options.version === 'string' && options.version.length > 0 ? options.version : '0.1.0';
    this.bindAddress = typeof options.host === 'string' && options.host.length > 0 ? options.host : '0.0.0.0';
    this.portOption = options.port ?? DEFAULT_PORTS.pi;
    this.started = false;
    this.server = null;
    this.now = typeof options.now === 'function' ? options.now : Date.now;

    this.explicitSessionDir = typeof options.sessionDir === 'string' && options.sessionDir.length > 0;
    this.sessionDir = this.explicitSessionDir
      ? path.resolve(options.sessionDir)
      : defaultSessionDir({ env: this.env, home: this.home });
    this.catalog = new SessionCatalog({ root: this.sessionDir });

    const rawRoots = options.workspaceRoots ?? options.roots ?? (typeof this.env.AGENTLAN_PI_ROOTS === 'string' && this.env.AGENTLAN_PI_ROOTS.length > 0
      ? this.env.AGENTLAN_PI_ROOTS.split(path.delimiter).filter((entry) => entry.length > 0)
      : [this.home]);
    const roots = Array.isArray(rawRoots) ? rawRoots : [rawRoots];
    this.workspaceBrowser = createWorkspaceBrowser({ roots: roots.length > 0 ? roots : [this.home], home: this.home });

    const resolvedPi = resolvePiBinary({ binary: options.piBinary, argsPrefix: options.piArgsPrefix, env: this.env });
    this.pi = {
      binary: resolvedPi.binary,
      argsPrefix: resolvedPi.argsPrefix,
    };
    this.piExtraArgs = Array.isArray(options.piExtraArgs) ? [...options.piExtraArgs] : [];
    this.piEnv = options.piEnv && typeof options.piEnv === 'object' ? { ...this.env, ...options.piEnv } : this.env;

    this.idleTimeoutMs = options.idleTimeoutMs === undefined
      ? DEFAULT_IDLE_TIMEOUT_MS
      : nonNegativeIntOr(options.idleTimeoutMs, DEFAULT_IDLE_TIMEOUT_MS);
    this.requestTimeoutMs = positiveIntOr(options.requestTimeoutMs, DEFAULT_REQUEST_TIMEOUT_MS);
    this.startupTimeoutMs = positiveIntOr(options.startupTimeoutMs, DEFAULT_STARTUP_TIMEOUT_MS);
    this.promptTimeoutMs = positiveIntOr(options.promptTimeoutMs, DEFAULT_PROMPT_TIMEOUT_MS);
    this.abortTimeoutMs = positiveIntOr(options.abortTimeoutMs, DEFAULT_ABORT_TIMEOUT_MS);
    this.commandTimeoutMs = positiveIntOr(options.commandTimeoutMs, DEFAULT_COMMAND_TIMEOUT_MS);
    this.childCloseGraceMs = nonNegativeIntOr(options.childCloseGraceMs, DEFAULT_CHILD_CLOSE_GRACE_MS);
    this.catalogTimeoutMs = positiveIntOr(options.catalogTimeoutMs, DEFAULT_CATALOG_TIMEOUT_MS);
    this.autocompleteTimeoutMs = positiveIntOr(options.autocompleteTimeoutMs, DEFAULT_AUTOCOMPLETE_TIMEOUT_MS);
    this.autocompleteCacheMs = nonNegativeIntOr(options.autocompleteCacheMs, DEFAULT_AUTOCOMPLETE_CACHE_MS);

    this.logger = options.logger ?? createLogger({
      name: 'agentlan:pi',
      level: options.logLevel ?? 'info',
      sink: options.logSink,
      secrets: () => {
        const secrets = [];
        if (this.server && typeof this.server.auth?.secrets === 'function') secrets.push(...this.server.auth.secrets());
        if (typeof options.pin === 'string' && options.pin.length > 0) secrets.push(options.pin);
        return secrets;
      },
    });

    this.models = [];
    this.modelIndex = new Map();
    this.modelById = new Map();
    this.thinking = [];
    this.defaultModel = undefined;
    this.defaultThinking = undefined;
    this.capabilities = {
      rename: true,
      delete: true,
      pin: false,
      archive: false,
      search: true,
      create: true,
      browse: true,
      modelPicker: false,
      thinkingPicker: false,
      images: true,
      files: true,
      editMessage: false,
      retryMessage: false,
      stop: true,
      interactions: true,
      alerts: true,
      deliveryTicks: true,
      liveFollow: true,
      // Pi has no sandbox/permission policy layer: the host cannot report the
      // current execution permissions, so the feature stays unsupported.
      sandboxPolicy: false,
      // Pi has no subagent or agent-team runtime: no normalized agentUpdate
      // transcript rows are produced.
      agentUpdates: false,
      // Authenticated host-file downloads are implemented by the shared server
      // for both harnesses.
      fileDownload: true,
      // Pi's extension UI has confirm/select/input/editor dialogs but no
      // ask-questions batch with "Other"/free-text option answers.
      questionCustomAnswers: false,
      // `get_commands` reports Pi's prompt-capable `/` candidates (prompt
      // templates, extension commands and skills); built-in TUI commands are
      // not prompt text, so they stay out of the AgentLAN composer.
      autocomplete: true,
      // v1.5.2: `/compact` is the one Pi built-in with a direct RPC mapping;
      // `session.command` runs it and `session.autocomplete` offers it when
      // `include: ["commands"]` is requested.
      hostCommands: true,
      // v1.6.1: prompt `streamingBehavior` followUp/steer while a Pi run is
      // active; the host maps dispositions and discards the queue on stop.
      queue: true,
      steer: true,
    };

    this.runtimeDir = typeof options.runtimeDir === 'string' && options.runtimeDir.length > 0
      ? path.resolve(options.runtimeDir)
      : null;
    this.runtimeStatePath = this.runtimeDir ? path.join(this.runtimeDir, 'host.json') : null;

    this.interactions = new InteractionStore({ now: this.now });
    this.sessions = new Map();
    this.runtimeLoads = new Map();
    // sessionId -> { fetchedAt, commands } for the `get_commands` catalog.
    this.commandCache = new Map();
    this.commandLoads = new Map();
    this.uploads = new Map();
    this.idleTimers = new Map();
    this.closingChildren = new Set();
    this.stopping = false;
    this.runSeq = 0;
    this.interactionSeq = 0;
    this.followUpLocks = new Map();
  }

  /** Close one Pi child while tracking the promise so stop() can await it. */
  closeChildHandle(child) {
    const promise = child.close({ graceMs: this.childCloseGraceMs })
      .catch(() => {})
      .finally(() => {
        this.closingChildren.delete(promise);
      });
    this.closingChildren.add(promise);
    return promise;
  }

  /** Actual bound port after start(). */
  get port() {
    return this.server ? this.server.port : null;
  }

  /**
   * Live host capability flag. The shared server owns the current flags after
   * a catalog update, so read them there first and fall back to the startup
   * set when the host is used directly (tests, pre-start).
   */
  hostCapability(name) {
    const live = this.server?.capabilities;
    if (live && typeof live === 'object' && typeof live[name] === 'boolean') return live[name] === true;
    return this.capabilities?.[name] === true;
  }

  nextRunId() {
    this.runSeq += 1;
    return `r_${this.runSeq}`;
  }

  nextInteractionId() {
    this.interactionSeq += 1;
    return `i_${this.interactionSeq}`;
  }

  // ------------------------------------------------------------------ start

  async prepareCatalog() {
    const rawModels = this.options.models;
    const rawThinking = this.options.thinking;
    let catalog;
    if (Array.isArray(rawModels)) {
      catalog = catalogFromOptions({
        models: rawModels,
        thinking: Array.isArray(rawThinking) ? rawThinking : [],
        defaultModel: this.options.defaultModel,
        defaultThinking: this.options.defaultThinking,
      });
    } else {
      let probe = null;
      if (this.options.catalogProbe !== false) {
        probe = await probePiCatalog({
          binary: this.pi.binary,
          argsPrefix: this.pi.argsPrefix,
          env: this.piEnv,
          cwd: typeof this.options.catalogCwd === 'string' && this.options.catalogCwd.length > 0 ? this.options.catalogCwd : this.home,
          extraArgs: this.piExtraArgs,
          logger: this.logger,
          timeoutMs: this.catalogTimeoutMs,
        });
      }
      if (probe) {
        catalog = {
          models: probe.models,
          modelIndex: probe.modelIndex,
          thinking: Array.isArray(rawThinking) ? buildThinkingCatalog(rawThinking) : probe.thinking,
          defaultModel: probe.defaultModel,
          defaultThinking: probe.defaultThinking,
        };
      } else {
        catalog = catalogFromOptions({
          models: [],
          thinking: Array.isArray(rawThinking) ? rawThinking : [],
          defaultModel: this.options.defaultModel,
          defaultThinking: this.options.defaultThinking,
        });
      }
      if (typeof this.options.defaultModel === 'string' && catalog.modelIndex.has(this.options.defaultModel)) {
        catalog.defaultModel = this.options.defaultModel;
      }
      if (typeof this.options.defaultThinking === 'string' && catalog.thinking.some((level) => level.id === this.options.defaultThinking)) {
        catalog.defaultThinking = this.options.defaultThinking;
      }
    }
    const finalized = finalizePiCatalog({
      models: catalog.models,
      thinking: catalog.thinking,
      defaultModel: catalog.defaultModel,
      defaultThinking: catalog.defaultThinking,
    });
    this.models = finalized.models;
    this.modelIndex = catalog.modelIndex;
    this.modelById = new Map(this.models.map((model) => [model.id, model]));
    this.thinking = finalized.thinking;
    this.defaultModel = catalog.defaultModel;
    this.defaultThinking = finalized.defaultThinking;
    this.capabilities = {
      ...this.capabilities,
      modelPicker: this.models.length > 0,
      thinkingPicker: this.thinking.length > 0,
    };
  }

  async start() {
    if (this.started) return this;
    await this.prepareCatalog();
    const serverOptions = {
      harness: 'pi',
      name: this.name,
      version: this.version,
      host: this.bindAddress,
      port: this.portOption,
      capabilities: this.capabilities,
      models: this.models,
      thinking: this.thinking,
      defaultModel: this.defaultModel,
      defaultThinking: this.defaultThinking,
      adapter: this.buildAdapter(),
      mdns: this.options.mdns,
      logger: this.logger,
      logLevel: this.options.logLevel,
      httpRateLimit: this.options.httpRateLimit,
      upload: this.options.upload,
      ws: this.options.ws,
      allowLoopback: this.options.allowLoopback,
      sessionTtlMs: this.options.sessionTtlMs,
      maxFailedAttempts: this.options.maxFailedAttempts,
      failureWindowMs: this.options.failureWindowMs,
      lockoutMs: this.options.lockoutMs,
      now: this.options.now,
    };
    if (this.options.pinFile !== undefined) serverOptions.pinFile = this.options.pinFile;
    else if (this.options.pin !== undefined) serverOptions.pin = this.options.pin;
    else serverOptions.pinFile = defaultPinPath('pi');
    this.server = createHostServer(serverOptions);
    await this.server.start();
    this.started = true;
    if (this.runtimeDir) {
      try {
        await this.writeRuntimeState();
      } catch (error) {
        this.started = false;
        await this.server.stop().catch(() => {});
        this.server = null;
        throw new Error(`Could not write runtime state in ${this.runtimeDir}: ${error?.message ?? 'write error'}`);
      }
    }
    this.printBanner();
    return this;
  }

  /** Write the launcher/status runtime record (mode 0600 in a 0700 directory). */
  async writeRuntimeState() {
    if (!this.runtimeDir || !this.server) return;
    await mkdir(this.runtimeDir, { recursive: true, mode: 0o700 });
    try {
      await chmod(this.runtimeDir, 0o700);
    } catch {
      // Best effort on filesystems that do not support chmod.
    }
    const info = this.pairingInfo();
    const state = {
      pid: process.pid,
      name: this.name,
      version: this.version,
      port: this.server.port,
      host: this.bindAddress,
      loopbackUrl: `http://127.0.0.1:${this.server.port}/`,
      pin: info.pin,
      addresses: info.addresses,
      pairingUris: info.pairingUris,
      startedAt: new Date().toISOString(),
    };
    const tempPath = path.join(this.runtimeDir, `.host.json.${process.pid}.${randomUUID()}.tmp`);
    try {
      await writeFile(tempPath, `${JSON.stringify(state, null, 2)}\n`, { mode: 0o600 });
      await chmod(tempPath, 0o600);
      await rename(tempPath, this.runtimeStatePath);
      await chmod(this.runtimeStatePath, 0o600);
    } catch (error) {
      await rm(tempPath, { force: true }).catch(() => {});
      throw error;
    }
  }

  async removeRuntimeState() {
    if (!this.runtimeStatePath) return;
    try {
      const parsed = JSON.parse(await readFile(this.runtimeStatePath, 'utf8'));
      if (parsed && parsed.pid === process.pid) await rm(this.runtimeStatePath, { force: true });
    } catch {
      // absent or not ours
    }
  }

  async stop() {
    if (!this.started && this.server === null) return this;
    this.stopping = true;
    for (const timer of this.idleTimers.values()) clearTimeout(timer);
    this.idleTimers.clear();
    for (const runtime of this.sessions.values()) {
      try {
        runtime.cancelPendingInteractions('cancelled', { notifyChild: Boolean(runtime.child) });
      } catch {
        // ignore
      }
      if (runtime.child) {
        const child = runtime.child;
        runtime.detachChild();
        this.closeChildHandle(child);
      }
    }
    // In-flight idle/delete closes are tracked too; wait until every child
    // close started before or during shutdown has settled.
    for (;;) {
      const pending = [...this.closingChildren];
      if (pending.length === 0) break;
      await Promise.allSettled(pending);
    }
    for (const runtime of this.sessions.values()) runtime.dispose();
    this.sessions.clear();
    this.uploads.clear();
    this.commandCache.clear();
    this.commandLoads.clear();
    if (this.server) {
      await this.server.stop();
      this.server = null;
    }
    await this.removeRuntimeState();
    this.stopping = false;
    this.started = false;
    return this;
  }

  // ---------------------------------------------------------- pairing/page

  addresses() {
    if (Array.isArray(this.options.addresses) && this.options.addresses.length > 0) {
      return this.options.addresses.filter((address) => typeof address === 'string' && address.length > 0);
    }
    return detectLanAddresses();
  }

  pairingInfo() {
    const port = this.server ? this.server.port : this.portOption;
    const pin = this.server && typeof this.server.auth?.getPin === 'function' ? this.server.auth.getPin() : '';
    const addresses = this.addresses();
    const hosts = typeof this.options.pairingHost === 'string' && this.options.pairingHost.length > 0
      ? [this.options.pairingHost]
      : addresses.length > 0 ? addresses : ['127.0.0.1'];
    const pairingUris = hosts.map((host) => formatPairingUri({
      host,
      port,
      pin,
      harness: 'pi',
      name: this.name,
    }));
    return {
      name: this.name,
      version: this.version,
      port,
      pin,
      addresses: addresses.length > 0 ? addresses : hosts,
      pairingUris,
    };
  }

  printBanner() {
    if (this.options.printBanner === false) return;
    const sink = typeof this.options.bannerSink === 'function'
      ? this.options.bannerSink
      : (line) => process.stdout.write(`${line}\n`);
    let info;
    try {
      info = this.pairingInfo();
    } catch {
      return;
    }
    const lines = [
      `AgentLAN Pi host: ${info.name} (v${info.version})`,
      `  Port: ${info.port}`,
      `  PIN: ${info.pin}`,
      `  Pairing: ${info.pairingUris.join(' | ')}`,
      `  Loopback page: http://127.0.0.1:${info.port}/`,
    ];
    try {
      sink(lines.join('\n'));
    } catch {
      // Printing the banner must never fail the host.
    }
  }

  async handleHttp(req, res, url, ctx) {
    if (this.options.desktopPage === false) return false;
    return handleDesktopPage({
      req,
      res,
      url,
      remoteAddress: ctx.remoteAddress,
      isLoopback,
      buildInfo: () => this.pairingInfo(),
    });
  }

  // ---------------------------------------------------------------- adapter

  buildAdapter() {
    return {
      sessionsList: (params) => this.sessionsList(params),
      sessionsSearch: (params) => this.sessionsSearch(params),
      sessionsCreate: (params) => this.sessionsCreate(params),
      sessionsOpen: (params) => this.sessionsOpen(params),
      sessionsRename: (params) => this.sessionsRename(params),
      sessionsDelete: (params) => this.sessionsDelete(params),
      sessionPrompt: (params) => this.sessionPrompt(params),
      sessionStop: (params) => this.sessionStop(params),
      sessionSetModel: (params) => this.sessionSetModel(params),
      sessionSetThinking: (params) => this.sessionSetThinking(params),
      sessionAutocomplete: (params) => this.sessionAutocomplete(params),
      sessionCommand: (params) => this.sessionCommand(params),
      workspaceList: (params) => this.workspaceList(params),
      workspaceBrowse: (params) => this.workspaceBrowse(params),
      interactionsAnswer: (params) => this.interactionsAnswer(params),
      alertsSnapshot: () => this.alertsSnapshot(),
      getSessionSummary: (sessionId) => this.getSessionSummary(sessionId),
      saveUpload: (args) => this.saveUpload(args),
      handleHttp: (req, res, url, ctx) => this.handleHttp(req, res, url, ctx),
    };
  }

  // --------------------------------------------------------------- sessions

  modelInfoFor(modelId) {
    return typeof modelId === 'string' && modelId.length > 0 ? this.modelById.get(modelId) : undefined;
  }

  /**
   * Resolve a model/thinking pair against the Pi catalog. Models with no
   * levels lose any stale thinking value; models with levels keep the current
   * level when valid, else use the model default, else the first level.
   */
  normalizeSelection(model, thinking) {
    const modelId =
      typeof model === 'string' && model.length > 0
        ? model
        : typeof this.defaultModel === 'string' && this.defaultModel.length > 0
          ? this.defaultModel
          : undefined;
    const current = typeof thinking === 'string' && thinking.length > 0 ? thinking : undefined;
    const info = this.modelInfoFor(modelId);
    return { model: modelId, thinking: info ? resolveModelThinking(info, current) : current };
  }

  buildRuntime(config) {
    let runtime;
    runtime = new PiSession({
      id: config.id,
      workspaceId: config.workspaceId ?? null,
      explicitTitle: config.explicitTitle,
      createdAt: config.createdAt,
      updatedAt: config.updatedAt,
      transcript: config.transcript ?? [],
      store: this.interactions,
      publish: (event) => {
        if (this.server) this.server.publish(config.id, event);
      },
      publishError: (error) => {
        if (this.server) this.server.publishError(error);
      },
      nextInteractionId: () => this.nextInteractionId(),
      onRunFinished: () => this.scheduleIdle(runtime),
      onActivity: () => {},
      onTitleChanged: () => {},
      logger: this.logger,
      abortTimeoutMs: this.abortTimeoutMs,
    });
    runtime.filePath = config.filePath ?? null;
    const selection = this.normalizeSelection(config.model, config.thinking);
    runtime.model = selection.model;
    runtime.thinking = selection.thinking;
    runtime.modelOverride = config.modelOverride === true;
    runtime.thinkingOverride = config.thinkingOverride === true;
    runtime.firstPrompt = config.firstPrompt;
    runtime.preview = config.preview;
    runtime.refreshDerivedFieldsFromTranscript();
    this.sessions.set(config.id, runtime);
    return runtime;
  }

  createRuntimeFromLoaded(loaded) {
    return this.buildRuntime({
      id: loaded.id,
      workspaceId: loaded.workspaceId ?? null,
      explicitTitle: loaded.explicitTitle,
      createdAt: loaded.createdAt,
      updatedAt: loaded.updatedAt,
      transcript: loaded.transcriptItems ?? [],
      filePath: loaded.filePath,
      model: loaded.model ?? this.defaultModel,
      thinking: loaded.thinking ?? this.defaultThinking,
      firstPrompt: loaded.firstPrompt,
      preview: loaded.preview,
    });
  }

  async getRuntime(sessionId) {
    if (this.sessions.has(sessionId)) return this.sessions.get(sessionId);
    // Coalesce concurrent first loads so one session never gets two runtimes
    // (and two Pi children) racing each other.
    const pendingLoad = this.runtimeLoads.get(sessionId);
    if (pendingLoad) return pendingLoad;
    const promise = (async () => {
      let loaded = null;
      try {
        loaded = await this.catalog.load(sessionId);
      } catch (error) {
        this.logger.warn('Could not load Pi session', { sessionId, message: error?.message ?? String(error) });
        return null;
      }
      if (!loaded) return null;
      if (this.sessions.has(sessionId)) return this.sessions.get(sessionId);
      return this.createRuntimeFromLoaded(loaded);
    })().finally(() => {
      this.runtimeLoads.delete(sessionId);
    });
    this.runtimeLoads.set(sessionId, promise);
    return promise;
  }

  async refreshRuntimeFilePath(runtime) {
    if (runtime.filePath) {
      try {
        const info = await stat(runtime.filePath);
        if (info.isFile()) return runtime.filePath;
      } catch {
        runtime.filePath = null;
      }
    }
    try {
      const meta = await this.catalog.find(runtime.id);
      if (meta) {
        runtime.filePath = meta.filePath;
        runtime.updatedAt = Math.max(runtime.updatedAt, meta.updatedAt);
        return runtime.filePath;
      }
    } catch (error) {
      this.logger.debug?.('Could not refresh Pi session file path', { message: error?.message ?? String(error) });
    }
    return runtime.filePath;
  }

  normalizeSummary(base) {
    const workspaceId = typeof base.workspaceId === 'string' && base.workspaceId.length > 0 ? base.workspaceId : null;
    const created = Number.isFinite(base.createdAt) ? Math.trunc(base.createdAt) : 0;
    const updated = Number.isFinite(base.updatedAt) ? Math.trunc(base.updatedAt) : created;
    const summary = {
      id: base.id,
      title: typeof base.title === 'string' ? base.title : '',
      workspaceId,
      workspaceName: workspaceId === null ? null : path.basename(workspaceId) || workspaceId,
      createdAt: created,
      updatedAt: updated,
      pinned: base.pinned === true,
      archived: base.archived === true,
      running: base.running === true,
      pendingInteractions: Number.isFinite(base.pendingInteractions) ? Math.max(0, Math.trunc(base.pendingInteractions)) : 0,
    };
    if (typeof base.preview === 'string' && base.preview.length > 0) summary.preview = base.preview;
    const selection = this.normalizeSelection(base.model, base.thinking);
    if (typeof selection.model === 'string' && selection.model.length > 0) summary.model = selection.model;
    if (typeof selection.thinking === 'string' && selection.thinking.length > 0) summary.thinking = selection.thinking;
    return summary;
  }

  catalogEntrySummary(meta) {
    return this.normalizeSummary({
      id: meta.id,
      title: meta.explicitTitle ?? meta.firstPrompt ?? '',
      workspaceId: meta.workspaceId ?? null,
      createdAt: meta.createdAt,
      updatedAt: meta.updatedAt,
      preview: meta.preview,
      model: meta.model ?? this.defaultModel,
      thinking: meta.thinking ?? this.defaultThinking,
    });
  }

  summaryFromRuntime(runtime) {
    runtime.refreshDerivedFieldsFromTranscript();
    return this.normalizeSummary(runtime.summaryBase());
  }

  async collectSummaries() {
    let catalogSessions = [];
    try {
      catalogSessions = await this.catalog.scan();
    } catch (error) {
      this.logger.warn('Could not scan Pi session store', { message: error?.message ?? String(error) });
    }
    const byId = new Map();
    for (const meta of catalogSessions) {
      byId.set(meta.id, { meta, summary: this.catalogEntrySummary(meta) });
    }
    for (const runtime of this.sessions.values()) {
      const existing = byId.get(runtime.id);
      const meta = existing?.meta ?? null;
      runtime.refreshDerivedFieldsFromTranscript();
      const base = { ...runtime.summaryBase() };
      if (meta) {
        base.updatedAt = Math.max(base.updatedAt, meta.updatedAt);
        if (base.preview === undefined) base.preview = meta.preview;
        if (base.model === undefined) base.model = meta.model ?? this.defaultModel;
        if (base.thinking === undefined) base.thinking = meta.thinking ?? this.defaultThinking;
      }
      byId.set(runtime.id, { meta, summary: this.normalizeSummary(base) });
    }
    return [...byId.values()].sort((a, b) => {
      if (b.summary.updatedAt !== a.summary.updatedAt) return b.summary.updatedAt - a.summary.updatedAt;
      return a.summary.id.localeCompare(b.summary.id);
    });
  }

  async sessionsList(params = {}) {
    const all = await this.collectSummaries();
    const filter = params.filter ?? 'active';
    const filtered = all.filter(({ summary }) => {
      if (filter === 'all') return true;
      if (filter === 'active') return !summary.archived;
      if (filter === 'archived') return summary.archived === true;
      if (filter === 'pinned') return summary.pinned === true;
      return true;
    });
    let offset = 0;
    if (params.cursor !== undefined) {
      if (!/^\d+$/.test(params.cursor)) throw new HostError('bad-request', 'Invalid cursor.');
      offset = Number(params.cursor);
    }
    const limit = params.limit;
    if (limit === undefined) {
      return { sessions: filtered.slice(offset).map((entry) => entry.summary) };
    }
    const page = filtered.slice(offset, offset + limit);
    const result = { sessions: page.map((entry) => entry.summary) };
    if (offset + limit < filtered.length) result.nextCursor = String(offset + limit);
    return result;
  }

  async searchCandidates() {
    let catalogSessions = [];
    try {
      catalogSessions = await this.catalog.scan();
    } catch {
      catalogSessions = [];
    }
    const catalogById = new Map(catalogSessions.map((meta) => [meta.id, meta]));
    const candidates = [];
    const runtimeIds = new Set();
    for (const runtime of this.sessions.values()) {
      const meta = catalogById.get(runtime.id);
      runtime.refreshDerivedFieldsFromTranscript();
      const base = { ...runtime.summaryBase() };
      if (meta) {
        base.updatedAt = Math.max(base.updatedAt, meta.updatedAt);
        if (base.preview === undefined) base.preview = meta.preview;
        if (base.model === undefined) base.model = meta.model ?? this.defaultModel;
        if (base.thinking === undefined) base.thinking = meta.thinking ?? this.defaultThinking;
      }
      candidates.push({
        id: runtime.id,
        title: runtime.summarizedTitle(),
        items: runtime.transcript,
        summary: this.normalizeSummary(base),
      });
      runtimeIds.add(runtime.id);
    }
    for (const meta of catalogSessions) {
      if (runtimeIds.has(meta.id)) continue;
      let loaded = null;
      try {
        loaded = await this.catalog.loadFile(meta.filePath, { includeTranscript: true });
      } catch {
        loaded = null;
      }
      candidates.push({
        id: meta.id,
        title: meta.explicitTitle ?? meta.firstPrompt ?? '',
        items: loaded?.transcriptItems ?? [],
        summary: this.catalogEntrySummary(meta),
      });
    }
    return candidates;
  }

  async sessionsSearch(params) {
    const query = collapseWhitespace(params.query);
    const needle = query.toLowerCase();
    const limit = params.limit ?? 20;
    const candidates = await this.searchCandidates();
    const results = [];
    for (const candidate of candidates) {
      const title = candidate.title ?? '';
      let match = null;
      let snippet = '';
      if (title.toLowerCase().includes(needle)) {
        match = 'title';
        snippet = title.slice(0, 240);
      } else {
        for (const item of candidate.items) {
          if (typeof item.text !== 'string' || item.text.length === 0) continue;
          const text = collapseWhitespace(item.text);
          const index = text.toLowerCase().indexOf(needle);
          if (index === -1) continue;
          const start = Math.max(0, index - 60);
          const end = Math.min(text.length, index + query.length + 100);
          snippet = `${start > 0 ? '…' : ''}${text.slice(start, end)}${end < text.length ? '…' : ''}`;
          match = 'content';
          break;
        }
      }
      if (match === null) continue;
      results.push({ session: candidate.summary, match, snippet, updatedAt: candidate.summary.updatedAt });
    }
    results.sort((a, b) => {
      if (a.match !== b.match) return a.match === 'title' ? -1 : 1;
      return b.updatedAt - a.updatedAt;
    });
    return { results: results.slice(0, limit).map(({ updatedAt: _updatedAt, ...result }) => result) };
  }

  async sessionsCreate(params) {
    const workspaceId = this.workspaceBrowser.resolveWorkspace(params.workspaceId);
    if (params.model !== undefined && !this.modelIndex.has(params.model)) {
      throw new HostError('bad-request', `Unknown model: ${params.model}.`);
    }
    const model = params.model ?? this.defaultModel;
    const modelInfo = this.modelInfoFor(model);
    if (params.thinking !== undefined) {
      const allowed = modelInfo ? modelThinkingIds(modelInfo) : this.thinking.map((level) => level.id);
      if (!allowed.includes(params.thinking)) {
        if (modelInfo && this.thinking.some((level) => level.id === params.thinking)) {
          throw new HostError('bad-request', `Unknown thinking level for this model: ${params.thinking}.`);
        }
        throw new HostError('bad-request', `Unknown thinking level: ${params.thinking}.`);
      }
    }
    const thinking = params.thinking ?? (modelInfo ? resolveModelThinking(modelInfo, undefined) : this.defaultThinking);
    const now = this.now();
    const id = randomUUID();
    const runtime = this.buildRuntime({
      id,
      workspaceId,
      explicitTitle: params.title,
      createdAt: now,
      updatedAt: now,
      transcript: [],
      filePath: null,
      model,
      thinking,
      modelOverride: params.model !== undefined,
      thinkingOverride: params.thinking !== undefined,
    });
    return { session: this.summaryFromRuntime(runtime) };
  }

  async sessionsOpen(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    runtime.refreshDerivedFieldsFromTranscript();
    return {
      session: this.summaryFromRuntime(runtime),
      transcript: { items: runtime.transcript.map(snapshotItem) },
      pendingInteractions: this.interactions.pendingInteractions(runtime.id),
      activeRun: runtime.activeRun
        ? { runId: runtime.activeRun.runId, startedAt: runtime.activeRun.startedAt }
        : null,
    };
  }

  async sessionsRename(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    if (runtime.hasLiveChild()) {
      try {
        await runtime.child.sendCommand('set_session_name', { name: params.title }, { timeoutMs: this.requestTimeoutMs });
      } catch (error) {
        throw new HostError('bad-request', `Could not rename the chat: ${error?.message ?? 'Pi rejected the name.'}`);
      }
    } else {
      let filePath = runtime.filePath;
      if (!filePath || !(await this.fileExists(filePath))) filePath = await this.refreshRuntimeFilePath(runtime);
      if (filePath) {
        try {
          await this.catalog.appendEntry(filePath, { type: 'session_info', name: params.title });
        } catch (error) {
          if (error?.code !== 'ENOENT') {
            this.logger.warn('Could not persist session rename', { sessionId: runtime.id, code: error?.code ?? 'error' });
            throw new HostError('bad-request', 'Could not rename the chat.');
          }
          runtime.filePath = null;
        }
      }
    }
    runtime.explicitTitle = params.title;
    runtime.touch();
    return { session: this.summaryFromRuntime(runtime) };
  }

  async fileExists(filePath) {
    if (typeof filePath !== 'string' || filePath.length === 0) return false;
    try {
      const info = await stat(filePath);
      return info.isFile();
    } catch {
      return false;
    }
  }

  async sessionsDelete(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const timer = this.idleTimers.get(runtime.id);
    if (timer) {
      clearTimeout(timer);
      this.idleTimers.delete(runtime.id);
    }
    if (runtime.activeRun) {
      try {
        await runtime.stopRun();
      } catch {
        // ignore; the child is stopped below
      }
    } else {
      runtime.cancelPendingInteractions('cancelled', { notifyChild: Boolean(runtime.child) });
    }
    const child = runtime.child;
    if (child) {
      runtime.detachChild();
      await this.closeChildHandle(child);
    }
    let filePath = runtime.filePath;
    if (!filePath || !(await this.fileExists(filePath))) {
      filePath = await this.refreshRuntimeFilePath(runtime);
    }
    if (filePath) {
      try {
        await this.catalog.deleteFile(filePath);
      } catch (error) {
        this.logger.warn('Could not delete Pi session file', { sessionId: runtime.id, code: error?.code ?? 'error' });
        throw new HostError('bad-request', 'Could not delete the chat.');
      }
    }
    if (runtime.workspaceId) {
      try {
        const uploadsDir = path.join(runtime.workspaceId, '.agentlan', 'uploads', safeSessionDirName(runtime.id));
        if (uploadsDir.startsWith(path.join(runtime.workspaceId, '.agentlan', 'uploads') + path.sep)) {
          await rm(uploadsDir, { recursive: true, force: true });
        }
      } catch {
        // Upload cleanup is best effort.
      }
    }
    runtime.dispose();
    this.sessions.delete(runtime.id);
    this.uploads.delete(runtime.id);
    this.commandCache.delete(runtime.id);
    this.commandLoads.delete(runtime.id);
    return { sessionId: runtime.id, deleted: true };
  }

  // --------------------------------------------------------------- prompt

  modelArgs(modelId, thinking) {
    const args = [];
    if (typeof modelId === 'string' && modelId.length > 0) {
      const info = this.modelIndex.get(modelId);
      if (info && info.provider) {
        args.push('--provider', info.provider, '--model', info.modelId ?? modelId);
      } else if (info && info.modelId) {
        args.push('--model', info.modelId);
      } else {
        args.push('--model', modelId);
      }
    }
    if (typeof thinking === 'string' && thinking.length > 0) args.push('--thinking', thinking);
    return args;
  }

  async ensureChild(runtime) {
    if (runtime.hasLiveChild()) return runtime.child;
    if (runtime.spawnPromise) return runtime.spawnPromise;
    const promise = this.spawnChildForRuntime(runtime).finally(() => {
      runtime.spawnPromise = null;
    });
    runtime.spawnPromise = promise;
    return promise;
  }

  async spawnChildForRuntime(runtime) {
    const workspace = runtime.workspaceId;
    if (typeof workspace !== 'string' || workspace.length === 0) {
      throw new HostError('not-found', 'The chat workspace folder is missing.');
    }
    let workspaceInfo;
    try {
      workspaceInfo = await stat(workspace);
    } catch {
      throw new HostError('not-found', 'The chat workspace folder no longer exists.');
    }
    if (!workspaceInfo.isDirectory()) throw new HostError('bad-request', 'The chat workspace path is not a folder.');

    let filePath = runtime.filePath;
    if (filePath && !(await this.fileExists(filePath))) filePath = null;
    const args = [...this.pi.argsPrefix, '--mode', 'rpc'];
    if (this.explicitSessionDir) args.push('--session-dir', this.sessionDir);
    if (filePath) {
      args.push('--session', filePath);
      if (runtime.modelOverride) args.push(...this.modelArgs(runtime.model));
      if (runtime.thinkingOverride && runtime.thinking) args.push('--thinking', runtime.thinking);
    } else {
      args.push('--session-id', runtime.id);
      if (runtime.explicitTitle) args.push('--name', runtime.explicitTitle);
      args.push(...this.modelArgs(runtime.model, runtime.thinking));
    }
    if (this.piExtraArgs.length > 0) args.push(...this.piExtraArgs);

    let client;
    try {
      client = new PiRpcClient({
        command: this.pi.binary,
        args,
        cwd: workspace,
        env: this.piEnv,
        logger: this.logger,
        requestTimeoutMs: this.requestTimeoutMs,
        closeGraceMs: this.childCloseGraceMs,
        // A child that was detached (idle stop, delete, shutdown) may still
        // emit buffered records while it closes. Ignore records from a child
        // that is no longer the runtime's current child so an old exit cannot
        // detach or corrupt a freshly resumed child.
        onEvent: (record) => {
          if (runtime.child === client) runtime.handleEvent(record);
        },
        onExit: (info) => {
          if (runtime.child === client) runtime.handleChildExit(info);
        },
      });
      await client.start();
    } catch (error) {
      this.logger.error('Pi child failed to start', { sessionId: runtime.id, code: error?.code ?? 'error' });
      throw new HostError('bad-request', 'Could not start the Pi process.');
    }
    runtime.filePath = filePath;
    runtime.attachChild(client);
    try {
      const state = await client.sendCommand('get_state', {}, { timeoutMs: this.startupTimeoutMs });
      if (state && typeof state === 'object') {
        if (typeof state.sessionFile === 'string' && state.sessionFile.length > 0 && await this.fileExists(state.sessionFile)) {
          runtime.filePath = state.sessionFile;
        }
        if (typeof state.sessionName === 'string' && state.sessionName.trim().length > 0 && !runtime.explicitTitle) {
          runtime.explicitTitle = state.sessionName.trim();
        }
        if (state.model && typeof state.model === 'object') {
          const modelId = piModelId(state.model);
          if (modelId && !runtime.modelOverride) runtime.model = modelId;
        }
        if (typeof state.thinkingLevel === 'string' && state.thinkingLevel.length > 0 && !runtime.thinkingOverride) {
          runtime.thinking = state.thinkingLevel;
        }
        const normalized = this.normalizeSelection(runtime.model, runtime.thinking);
        runtime.model = normalized.model;
        runtime.thinking = normalized.thinking;
        runtime.touch();
      }
    } catch (error) {
      this.logger.debug?.('Pi get_state failed', { sessionId: runtime.id, code: error?.code ?? 'error' });
    }
    return client;
  }

  async resolvePromptAttachments(runtime, refs = []) {
    const attachments = [];
    const images = [];
    const files = [];
    const uploadMap = this.uploads.get(runtime.id);
    for (const ref of refs) {
      const record = uploadMap ? uploadMap.get(ref.uploadId) : undefined;
      if (!record) throw new HostError('bad-request', `Unknown attachment: ${ref.uploadId}.`);
      attachments.push({ ...record.attachment });
      if (record.attachment.kind === 'image') {
        let data;
        try {
          data = await readFile(record.localPath);
        } catch {
          throw new HostError('bad-request', 'An image attachment is no longer available.');
        }
        images.push({ type: 'image', data: data.toString('base64'), mimeType: record.mime || record.attachment.mime });
      } else {
        files.push(record.attachment);
      }
    }
    return { attachments, images, files };
  }

  /** Remove uploads consumed by an accepted follow-up prompt. */
  consumePromptUploads(runtime, refs = []) {
    const uploadMap = this.uploads.get(runtime.id);
    if (!uploadMap) return;
    for (const ref of refs) {
      if (ref && typeof ref.uploadId === 'string') uploadMap.delete(ref.uploadId);
    }
    if (uploadMap.size === 0) this.uploads.delete(runtime.id);
  }

  /** Serialize follow-up attempts on one runtime so their event gates do not nest. */
  async withFollowUpLock(runtime, task) {
    const previous = this.followUpLocks.get(runtime.id) ?? Promise.resolve();
    let release;
    const gate = new Promise((resolve) => {
      release = resolve;
    });
    const tail = previous.then(() => gate);
    this.followUpLocks.set(runtime.id, tail);
    await previous;
    try {
      return await task();
    } finally {
      release();
      if (this.followUpLocks.get(runtime.id) === tail) this.followUpLocks.delete(runtime.id);
    }
  }

  async sessionPrompt(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const delivery = params.delivery;
    if (delivery !== undefined && runtime.busy()) {
      return this.withFollowUpLock(runtime, () => this.sessionPromptFollowUp(runtime, params));
    }
    if (runtime.busy()) throw new HostError('busy', 'The chat is already working.');
    runtime.promptReservation = true;
    try {
      const resolved = await this.resolvePromptAttachments(runtime, params.attachments ?? []);
      const finalText = composePromptText(params.text ?? '', resolved.files);
      const client = await this.ensureChild(runtime);
      const runId = this.nextRunId();
      const prepared = runtime.preparePrompt({ runId, text: finalText, attachments: resolved.attachments });
      const run = runtime.activeRun;
      let response;
      try {
        const fields = { message: finalText };
        if (resolved.images.length > 0) fields.images = resolved.images;
        response = await client.sendCommand('prompt', fields, { timeoutMs: this.promptTimeoutMs });
      } catch (error) {
        runtime.rollbackPrompt(run);
        if (error?.code === 'pi-not-running' || error?.code === 'pi-exited') {
          throw new HostError('bad-request', 'The Pi process is not running.');
        }
        const message = typeof error?.message === 'string' && error.message.length > 0 ? error.message : 'Pi rejected the prompt.';
        if (/already processing|streaming|busy/i.test(message)) {
          throw new HostError('busy', 'The chat is already working.');
        }
        throw new HostError('bad-request', message.startsWith('Pi ') ? message : `Pi rejected the prompt: ${message}`);
      }
      const disposition = response && typeof response === 'object' ? response.disposition : undefined;
      if (disposition === 'queued') {
        runtime.rollbackPrompt(run);
        if (client.alive) {
          try {
            await client.sendCommand('abort', {}, { timeoutMs: this.abortTimeoutMs });
          } catch {
            // ignore
          }
        }
        throw new HostError('busy', 'The chat is already working.');
      }
      runtime.activateRun(run, { handled: disposition === 'handled' });
      return {
        sessionId: runtime.id,
        runId: prepared.runId,
        userItemId: prepared.userItemId,
        ...(delivery !== undefined ? { queued: false, delivery } : {}),
      };
    } finally {
      runtime.promptReservation = false;
      if (!runtime.busy() && runtime.hasLiveChild()) this.scheduleIdle(runtime);
    }
  }

  /**
   * v1.6.1 follow-up while a Pi run (or prompt admission) is active: send one
   * `prompt` with `streamingBehavior: followUp` or `steer`, gate Pi events
   * while the command is outstanding, and map `queued` / `handled` / `started`.
   */
  async sessionPromptFollowUp(runtime, params) {
    const delivery = params.delivery;
    const behavior = delivery === 'queue' ? 'followUp' : 'steer';
    const resolved = await this.resolvePromptAttachments(runtime, params.attachments ?? []);
    const finalText = composePromptText(params.text ?? '', resolved.files);
    const client = await this.ensureChild(runtime);
    const userItemId = runtime.nextLocalItemId('u');
    runtime.beginEventGate();
    try {
      let response;
      try {
        const fields = { message: finalText, streamingBehavior: behavior };
        if (resolved.images.length > 0) fields.images = resolved.images;
        response = await client.sendCommand('prompt', fields, { timeoutMs: this.promptTimeoutMs });
      } catch (error) {
        if (error?.code === 'pi-not-running' || error?.code === 'pi-exited') {
          throw new HostError('bad-request', 'The Pi process is not running.');
        }
        const message = typeof error?.message === 'string' && error.message.length > 0 ? error.message : 'Pi rejected the prompt.';
        if (/already processing|streaming|busy/i.test(message)) {
          throw new HostError('busy', 'The chat is already working.');
        }
        throw new HostError('bad-request', message.startsWith('Pi ') ? message : `Pi rejected the prompt: ${message}`);
      }
      const disposition = response && typeof response === 'object' ? response.disposition : undefined;
      if (disposition === 'queued') {
        runtime.recordPendingFollowUp({ mode: behavior, userItemId, text: finalText });
        this.consumePromptUploads(runtime, params.attachments ?? []);
        runtime.touch();
        return {
          sessionId: runtime.id,
          runId: runtime.activeRun?.runId ?? '',
          userItemId,
          queued: true,
          delivery,
        };
      }
      if (disposition === 'handled') {
        this.consumePromptUploads(runtime, params.attachments ?? []);
        runtime.touch();
        return {
          sessionId: runtime.id,
          runId: runtime.activeRun?.runId ?? '',
          userItemId: '',
          queued: false,
          delivery,
        };
      }
      if (disposition === 'started') {
        // Pi ended the previous run between the busy check and the command.
        // Settle the old AgentLAN run from buffered events, then adopt this
        // prompt as a new run with the already-minted user item identity.
        runtime.flushSettlingEvents();
        if (runtime.activeRun !== null) runtime.finishRun('stopped');
        const runId = this.nextRunId();
        runtime.preparePrompt({ runId, text: finalText, attachments: resolved.attachments, userItemId });
        runtime.activateRun(runtime.activeRun);
        this.consumePromptUploads(runtime, params.attachments ?? []);
        return {
          sessionId: runtime.id,
          runId,
          userItemId,
          queued: false,
          delivery,
        };
      }
      // Unknown successful disposition: keep the active run and report no
      // user item, matching Pi's handled/extension-command semantics.
      this.consumePromptUploads(runtime, params.attachments ?? []);
      runtime.touch();
      return {
        sessionId: runtime.id,
        runId: runtime.activeRun?.runId ?? '',
        userItemId: '',
        queued: false,
        delivery,
      };
    } finally {
      runtime.endEventGate();
      if (!runtime.busy() && runtime.hasLiveChild()) this.scheduleIdle(runtime);
    }
  }

  async sessionStop(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const result = await runtime.stopRun();
    if (result.stopped) runtime.touch();
    return compact({ sessionId: runtime.id, stopped: result.stopped, runId: result.runId });
  }

  async sessionSetModel(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const info = this.modelIndex.get(params.model);
    if (!info) throw new HostError('bad-request', `Unknown model: ${params.model}.`);
    const modelInfo = this.modelInfoFor(params.model);
    const previous = { model: runtime.model, override: runtime.modelOverride };
    // Keep the current level when the new model supports it; otherwise use
    // the new model's default, then its first level, then omit thinking.
    const targetThinking = modelInfo ? resolveModelThinking(modelInfo, runtime.thinking) : runtime.thinking;
    if (runtime.hasLiveChild()) {
      if (!info.provider) throw new HostError('bad-request', 'The model catalog does not identify a provider for this model.');
      try {
        await runtime.child.sendCommand('set_model', { provider: info.provider, modelId: info.modelId }, { timeoutMs: this.requestTimeoutMs });
      } catch (error) {
        runtime.model = previous.model;
        runtime.modelOverride = previous.override;
        throw new HostError('bad-request', `Could not select the model: ${error?.message ?? 'Pi rejected the model.'}`);
      }
      if (targetThinking) {
        try {
          await runtime.child.sendCommand('set_thinking_level', { level: targetThinking }, { timeoutMs: this.requestTimeoutMs });
        } catch (error) {
          // The model switch succeeded; the host summary stays valid and the
          // failed normalization is reported without leaving a half-updated model.
          this.logger.warn?.('Pi thinking level could not be normalized after model switch', {
            sessionId: runtime.id,
            code: error?.code ?? 'error',
            message: error?.message ?? String(error),
          });
        }
      }
    } else {
      let filePath = await this.currentFilePath(runtime);
      if (filePath) {
        const fields = { type: 'model_change' };
        if (info.provider) fields.provider = info.provider;
        fields.modelId = info.modelId;
        try {
          await this.catalog.appendEntry(filePath, fields);
        } catch (error) {
          if (error?.code !== 'ENOENT') throw new HostError('bad-request', 'Could not save the model selection.');
          runtime.filePath = null;
          filePath = null;
        }
      }
      if (filePath && targetThinking && targetThinking !== runtime.thinking) {
        try {
          await this.catalog.appendEntry(filePath, { type: 'thinking_level_change', thinkingLevel: targetThinking });
        } catch (error) {
          if (error?.code === 'ENOENT') runtime.filePath = null;
          else {
            this.logger.warn?.('Pi thinking level could not be persisted after model switch', {
              sessionId: runtime.id,
              code: error?.code ?? 'error',
              message: error?.message ?? String(error),
            });
          }
        }
      }
    }
    runtime.model = params.model;
    runtime.modelOverride = true;
    runtime.thinking = targetThinking;
    runtime.touch();
    return { session: this.summaryFromRuntime(runtime) };
  }

  async sessionSetThinking(params) {
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const modelInfo = this.modelInfoFor(runtime.model);
    const effort = params.thinking;
    const allowed = modelInfo ? modelThinkingIds(modelInfo) : this.thinking.map((level) => level.id);
    if (!allowed.includes(effort)) {
      if (modelInfo && this.thinking.some((level) => level.id === effort)) {
        throw new HostError('bad-request', `Unknown thinking level for this model: ${effort}.`);
      }
      throw new HostError('bad-request', `Unknown thinking level: ${effort}.`);
    }
    const previous = { thinking: runtime.thinking, override: runtime.thinkingOverride };
    if (runtime.hasLiveChild()) {
      try {
        await runtime.child.sendCommand('set_thinking_level', { level: params.thinking }, { timeoutMs: this.requestTimeoutMs });
      } catch (error) {
        runtime.thinking = previous.thinking;
        runtime.thinkingOverride = previous.override;
        throw new HostError('bad-request', `Could not select the thinking level: ${error?.message ?? 'Pi rejected it.'}`);
      }
    } else {
      const filePath = await this.currentFilePath(runtime);
      if (filePath) {
        try {
          await this.catalog.appendEntry(filePath, { type: 'thinking_level_change', thinkingLevel: params.thinking });
        } catch (error) {
          if (error?.code !== 'ENOENT') throw new HostError('bad-request', 'Could not save the thinking level.');
          runtime.filePath = null;
        }
      }
    }
    runtime.thinking = params.thinking;
    runtime.thinkingOverride = true;
    runtime.touch();
    return { session: this.summaryFromRuntime(runtime) };
  }

  // ----------------------------------------------------------- autocomplete

  /**
   * Read the prompt-capable `/` command rows for one session: the first request
   * asks a live Pi child for `get_commands`, otherwise a short-lived
   * `--mode rpc --no-session` probe runs in the workspace. The result is cached
   * briefly so typing a query neither respawns Pi nor re-sends the whole
   * command list per keystroke. Failures yield an empty candidate list (the
   * composer simply shows no menu), never a model call.
   */
  async readAutocompleteCommands(runtime) {
    const cached = this.commandCache.get(runtime.id);
    if (cached && Date.now() - cached.fetchedAt < this.autocompleteCacheMs) return cached.commands;
    if (runtime.hasLiveChild()) {
      try {
        const response = await runtime.child.sendCommand(
          'get_commands',
          {},
          { timeoutMs: this.autocompleteTimeoutMs },
        );
        const commands = Array.isArray(response?.commands) ? response.commands : [];
        this.commandCache.set(runtime.id, { fetchedAt: Date.now(), commands });
        return commands;
      } catch (error) {
        this.logger.warn('Pi get_commands failed on the live child', {
          sessionId: runtime.id,
          message: error?.message ?? String(error),
        });
      }
    }
    const pending = this.commandLoads.get(runtime.id);
    if (pending) return pending;
    const cwd = typeof runtime.workspaceId === 'string' && runtime.workspaceId.length > 0 ? runtime.workspaceId : this.home;
    const load = probePiCommands({
      binary: this.pi.binary,
      argsPrefix: this.pi.argsPrefix,
      env: this.piEnv,
      cwd,
      extraArgs: this.piExtraArgs,
      logger: this.logger,
      timeoutMs: this.autocompleteTimeoutMs,
    })
      .then((commands) => {
        const rows = Array.isArray(commands) ? commands : [];
        this.commandCache.set(runtime.id, { fetchedAt: Date.now(), commands: rows });
        return rows;
      })
      .finally(() => {
        this.commandLoads.delete(runtime.id);
      });
    this.commandLoads.set(runtime.id, load);
    return load;
  }

  /**
   * `session.autocomplete`: Pi's prompt templates, extension commands and
   * skills for the `/` trigger, plus the `compact` built-in when
   * `include: ["commands"]` is requested and `hostCommands` is advertised.
   * Pi's other built-in TUI commands stay excluded. Filtering uses Pi's
   * bare-name-first skill matching.
   */
  async sessionAutocomplete(params) {
    if (this.capabilities?.autocomplete !== true) throw notSupportedError('autocomplete');
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const commands = await this.readAutocompleteCommands(runtime);
    const includeCommands =
      this.hostCapability('hostCommands') &&
      Array.isArray(params.include) &&
      params.include.includes('commands');
    return piAutocompleteResult(runtime.id, commands, params.query, { includeCommands });
  }

  /**
   * `session.command`: run one complete slash-command line.
   *
   * Only Pi's `compact` built-in is executable here (`/compact` or
   * `/compact <instructions>`); any other line, including prompt templates,
   * extension commands and skills, returns `matched: false` without spawning
   * a Pi child so the client can send it through `session.prompt`. Attachments
   * cannot accompany `/compact` and stay uploaded; a compaction Pi rejects
   * ("Nothing to compact", "Already compacted", ...) is a matched command
   * error, while transport/spawn failures are protocol errors.
   */
  async sessionCommand(params) {
    if (!this.hostCapability('hostCommands')) throw notSupportedError('hostCommands');
    const trimmed = String(params.line ?? '').trim();
    if (!/^\/compact(?=$|[ \t\n\r])/u.test(trimmed)) {
      return { sessionId: params.sessionId, matched: false };
    }
    const runtime = await this.getRuntime(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    const attachments = Array.isArray(params.attachments) ? params.attachments : [];
    if (attachments.length > 0) {
      return {
        sessionId: runtime.id,
        matched: true,
        command: { name: 'compact', kind: 'error', text: 'Attachments cannot accompany /compact.' },
      };
    }
    if (runtime.busy()) throw new HostError('busy', 'The chat is already working.');
    const instructions = trimmed.slice('/compact'.length).trim();
    runtime.promptReservation = true;
    try {
      const client = await this.ensureChild(runtime);
      let result;
      try {
        result = await client.sendCommand(
          'compact',
          instructions.length > 0 ? { customInstructions: instructions } : {},
          { timeoutMs: this.commandTimeoutMs },
        );
      } catch (error) {
        if (error?.code === 'pi-not-running' || error?.code === 'pi-exited') {
          throw new HostError('bad-request', 'The Pi process is not running.');
        }
        const message = typeof error?.message === 'string' && error.message.length > 0
          ? error.message
          : 'Pi rejected the compaction.';
        if (/already processing|streaming|busy/i.test(message)) {
          throw new HostError('busy', 'The chat is already working.');
        }
        if (/nothing to compact|already compacted|compaction (?:cancelled|failed)|compaction (?:cancel|fail)/i.test(message)) {
          return { sessionId: runtime.id, matched: true, command: { name: 'compact', kind: 'error', text: message } };
        }
        throw new HostError('bad-request', message.startsWith('Pi ') ? message : `Pi rejected the compaction: ${message}`);
      }
      runtime.touch();
      return {
        sessionId: runtime.id,
        matched: true,
        command: { name: 'compact', kind: 'success', text: piCompactionText(result) },
      };
    } finally {
      runtime.promptReservation = false;
      // A matched command can spawn the session child (cold session); like
      // sessionPrompt, release it through the idle policy once the reservation
      // clears so `/compact` never leaves a Pi child running forever.
      if (!runtime.busy() && runtime.hasLiveChild()) this.scheduleIdle(runtime);
    }
  }

  async currentFilePath(runtime) {
    if (runtime.filePath && (await this.fileExists(runtime.filePath))) return runtime.filePath;
    return this.refreshRuntimeFilePath(runtime);
  }

  // ------------------------------------------------------------- workspaces

  async workspaceList() {
    const workspaces = [];
    const seen = new Set();
    const add = (cwd) => {
      if (typeof cwd !== 'string' || cwd.length === 0 || seen.has(cwd)) return;
      if (workspaces.length >= MAX_KNOWN_WORKSPACES) return;
      try {
        const workspace = this.workspaceBrowser.toWorkspace(cwd, { known: true });
        if (seen.has(workspace.id)) return;
        seen.add(cwd);
        seen.add(workspace.id);
        workspaces.push(workspace);
      } catch {
        // Outside allowed roots or missing folders are not offered.
      }
    };
    for (const runtime of this.sessions.values()) add(runtime.workspaceId);
    let catalogSessions = [];
    try {
      catalogSessions = await this.catalog.scan();
    } catch {
      catalogSessions = [];
    }
    for (const meta of catalogSessions) add(meta.workspaceId);
    return { workspaces };
  }

  async workspaceBrowse(params) {
    return this.workspaceBrowser.browse({ path: params.path });
  }

  // ----------------------------------------------------------- interactions

  async interactionsAnswer(params) {
    const runtime = this.sessions.get(params.sessionId);
    if (!runtime) throw new HostError('not-found', 'Unknown interaction.');
    const resolved = this.interactions.answer({
      sessionId: params.sessionId,
      interactionId: params.interactionId,
      answer: params.answer,
    });
    runtime.routeInteractionAnswer(resolved);
    return {
      sessionId: params.sessionId,
      interactionId: resolved.id,
      status: 'answered',
      answer: resolved.resolution.answer,
    };
  }

  getSessionSummary(sessionId) {
    const runtime = this.sessions.get(sessionId);
    if (!runtime) return null;
    return this.summaryFromRuntime(runtime);
  }

  alertsSnapshot() {
    const pending = [];
    for (const entry of this.interactions.listPending()) {
      const session = this.getSessionSummary(entry.sessionId);
      if (session) pending.push({ session, interaction: entry.interaction });
    }
    const activeRuns = [];
    for (const runtime of this.sessions.values()) {
      if (!runtime.activeRun) continue;
      const session = this.getSessionSummary(runtime.id);
      if (session) activeRuns.push({ session, runId: runtime.activeRun.runId, startedAt: runtime.activeRun.startedAt });
    }
    return { pending, activeRuns };
  }

  // --------------------------------------------------------------- uploads

  async saveUpload({ sessionId, filename, mime, data }) {
    const runtime = await this.getRuntime(sessionId);
    if (!runtime) throw new HostError('not-found', 'Chat not found.');
    if (typeof runtime.workspaceId !== 'string' || runtime.workspaceId.length === 0) {
      throw new HostError('workspace-invalid', 'The chat has no workspace folder.');
    }
    const workspace = this.workspaceBrowser.resolveWorkspace(runtime.workspaceId);
    const directory = path.join(workspace, '.agentlan', 'uploads', safeSessionDirName(runtime.id));
    const stored = await writeUploadFile({ data, directory, filename, mime, workspaceRoot: workspace });
    const attachment = normalizeAttachment({
      id: stored.id,
      name: stored.name,
      mime: stored.mime,
      size: stored.size,
      kind: stored.kind,
      sha256: stored.sha256,
      workspacePath: stored.kind === 'file' ? stored.relativePath : undefined,
    });
    let uploadMap = this.uploads.get(runtime.id);
    if (!uploadMap) {
      uploadMap = new Map();
      this.uploads.set(runtime.id, uploadMap);
    }
    uploadMap.set(attachment.id, {
      attachment,
      localPath: stored.localPath,
      kind: stored.kind,
      name: stored.name,
      mime: stored.mime,
    });
    return attachment;
  }

  // ------------------------------------------------------------------ idle

  scheduleIdle(runtime) {
    if (!(this.idleTimeoutMs > 0)) return;
    if (!this.sessions.has(runtime.id)) return;
    const existing = this.idleTimers.get(runtime.id);
    if (existing) clearTimeout(existing);
    const timer = setTimeout(() => {
      this.idleTimers.delete(runtime.id);
      this.checkIdle(runtime).catch((error) => {
        this.logger.warn('Idle session check failed', { sessionId: runtime.id, message: error?.message ?? String(error) });
      });
    }, this.idleTimeoutMs + 5);
    timer.unref?.();
    this.idleTimers.set(runtime.id, timer);
  }

  async checkIdle(runtime) {
    if (this.stopping || !this.sessions.has(runtime.id)) return;
    if (runtime.busy() || runtime.hasActiveRun() || this.interactions.pendingCount(runtime.id) > 0) {
      this.scheduleIdle(runtime);
      return;
    }
    const elapsed = Date.now() - runtime.lastActivityAt;
    if (elapsed < this.idleTimeoutMs) {
      this.scheduleIdle(runtime);
      return;
    }
    await this.refreshRuntimeFilePath(runtime);
    if (this.stopping) return;
    if (runtime.busy() || this.interactions.pendingCount(runtime.id) > 0) {
      this.scheduleIdle(runtime);
      return;
    }
    const child = runtime.child;
    if (!child) return;
    runtime.detachChild();
    await this.closeChildHandle(child);
    this.logger.info('Stopped idle Pi session child', { sessionId: runtime.id });
  }
}

/** Create an unstarted Pi host. Call `await host.start()` to listen. */
export function createPiHost(options = {}) {
  return new PiHost(options);
}
