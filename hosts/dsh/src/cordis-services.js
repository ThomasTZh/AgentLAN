/**
 * Real DSH host-services binding for the AgentLAN DSH adapter.
 *
 * This module is loaded inside the DSH process by the Cordis plugin and maps
 * the DSH host services (SessionController, WorkspaceRegistry,
 * DirectoryPickerController, FileUploads, AgentRegistry, SessionQuery and the
 * session/agent event bus) onto the `DshServices` seam consumed by
 * `adapter.js`. It does not import any @deepseek-ai package: services are read
 * from the Cordis context by name so hosts/dsh can be tested standalone.
 *
 * DSH reference version: @deepseek-ai/dsh 0.4.0-rc.2 (web profile), with
 * backward-compatible fallbacks for older DSH host shapes.
 */

import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import path from 'node:path';
import {
  HostError,
  createUploadId,
  createWorkspaceBrowser,
  normalizeAttachment,
  writeUploadFile,
} from '../../shared/src/index.js';
import {
  buildSandboxPolicy,
  matchSandboxPreset,
  sandboxKnobsFromEvents,
  sandboxPresetOptions,
} from './sandbox.js';
import { buildTeamState, isRootSessionHeader } from './team-state.js';

// DSH 0.4 serves search through ctx.sessionSearch (dsh-base mounts
// session-search-sqlite). Older deployments had no provider and their
// sessionController.search failed with gateway/internal
// (SESSION_QUERY_SEARCH_DISABLED); the provider-independent
// sessionQuery.filterEvents scan below keeps agentlan search working there.
const SEARCH_FALLBACK_MAX_SESSIONS = 200;
const SEARCH_FALLBACK_CONCURRENCY = 4;
const SEARCH_FALLBACK_LIMIT = 20;
const SEARCH_SNIPPET_LENGTH = 240;
const SEARCH_DISABLED_PATTERN = /SESSION_QUERY_SEARCH_DISABLED|search is disabled|session-query index/i;

function escapeRegexLiteral(value) {
  return value.replace(/[.*+?^${}()|[\]\\]/gu, '\\$&');
}

/**
 * Build a bounded plain-text snippet centered on the first literal match of
 * the query in a semantic document's text (case-insensitive, whitespace
 * flexible), mirroring DSH's snippet role for fallback search hits.
 */
function searchSnippet(text, query) {
  const collapsed = String(text ?? '').replace(/\s+/gu, ' ').trim();
  if (collapsed.length === 0) return '';
  const normalizedQuery = String(query ?? '').trim().replace(/\s+/gu, ' ');
  let matchIndex = 0;
  if (normalizedQuery.length > 0) {
    try {
      const pattern = new RegExp(normalizedQuery.split(' ').map(escapeRegexLiteral).join('\\s+'), 'iu');
      const match = pattern.exec(collapsed);
      if (match) matchIndex = match.index;
    } catch {
      matchIndex = 0;
    }
  }
  const room = SEARCH_SNIPPET_LENGTH - 2;
  let end = Math.min(collapsed.length, matchIndex + Math.floor(room / 2));
  let start = Math.max(0, end - room);
  end = Math.min(collapsed.length, start + room);
  start = Math.max(0, end - room);
  const prefix = start > 0 ? '…' : '';
  const suffix = end < collapsed.length ? '…' : '';
  return `${prefix}${collapsed.slice(start, end)}${suffix}`;
}

function ancestryCrumbs(target) {
  const crumbs = [];
  let current = target;
  for (;;) {
    const parent = path.dirname(current);
    crumbs.unshift({ name: parent === current ? current : path.basename(current), path: current, hidden: false });
    if (parent === current) return crumbs;
    current = parent;
  }
}

/** Adapt the shared workspace browser's listing to the DSH controller.list shape. */
function listingFromHostBrowser(listing, homeDir) {
  const target = path.resolve(listing.path);
  const entries = [];
  for (const entry of Array.isArray(listing.entries) ? listing.entries : []) {
    if (!entry || typeof entry.name !== 'string' || typeof entry.path !== 'string') continue;
    if (entry.isDirectory === false) continue;
    entries.push({ name: entry.name, path: path.resolve(entry.path), hidden: entry.name.startsWith('.') });
  }
  const result = { path: target, home: homeDir, crumbs: ancestryCrumbs(target), entries };
  if (listing.truncated === true) result.truncated = true;
  return result;
}

/**
 * DSH 0.4 moved a Workspace's directory into its default environment;
 * `workspace.path` and `workspace.status()` no longer exist. Prefer the
 * environment main directory and fall back to the legacy `path` property only
 * for older DSH shapes.
 */
function workspaceMainDirectory(reg, workspace) {
  if (!workspace || typeof workspace !== 'object') return undefined;
  try {
    const environments = reg && reg.environments;
    const environmentId = workspace.defaultEnvironmentId;
    if (
      environmentId !== undefined &&
      environments &&
      typeof environments.mainDirectory === 'function'
    ) {
      const directory = environments.mainDirectory(environmentId);
      if (typeof directory === 'string' && directory.length > 0) return directory;
    }
  } catch {
    // fall through to the legacy workspace shape
  }
  return typeof workspace.path === 'string' && workspace.path.length > 0 ? workspace.path : undefined;
}

/** Marker for DSH RemoteError-like failures (name + slash code). */
export function isDshRemoteError(error) {
  return Boolean(error && typeof error === 'object' && typeof error.code === 'string' && error.name === 'RemoteError');
}

function isWorkspaceError(error) {
  return Boolean(error && typeof error === 'object' && typeof error.name === 'string' && error.name.startsWith('Workspace') && error.name.endsWith('Error'));
}

/**
 * Translate a DSH RemoteError or workspace error into a protocol HostError.
 * Anything else is returned unchanged so the shared server reports an
 * unexpected host failure instead of leaking internals.
 */
export function mapDshError(error) {
  if (error instanceof HostError) return error;
  if (!isDshRemoteError(error) && !isWorkspaceError(error)) return error;
  const code = typeof error.code === 'string' ? error.code : '';
  const message = typeof error.message === 'string' && error.message.length > 0 ? error.message : 'The DSH host rejected the request.';

  if (error.name === 'WorkspaceUnknownSessionError') return new HostError('not-found', 'Chat not found.');
  if (error.name === 'WorkspaceArchivedSessionPinError') return new HostError('bad-request', 'Archived chats cannot be pinned.');
  if (error.name === 'WorkspaceActiveSessionError') return new HostError('busy', 'Stop the running work in DSH before archiving this chat.');

  switch (code) {
    case 'session/not-found':
    case 'subagent/not-found':
      return new HostError('not-found', 'Chat not found.');
    case 'workspace/not-found':
      return new HostError('not-found', 'That workspace no longer exists.');
    case 'session/agent-busy':
    case 'session/writer-held':
      return new HostError('busy', 'The chat is already working.');
    case 'workspace/session-active':
      return new HostError('busy', 'Stop the running work in DSH before archiving this chat.');
    case 'directory-picker/unreadable':
      if (/\bENOENT\b|\bENOTDIR\b/.test(message)) return new HostError('not-found', 'That folder does not exist.');
      return new HostError('workspace-invalid', 'That folder cannot be opened.');
    case 'gateway/cancelled':
      return new HostError('bad-request', 'The DSH request was cancelled.');
    case 'gateway/internal':
      return new HostError('bad-request', 'The DSH host could not complete that request.');
    default:
      break;
  }
  if (code.startsWith('workspace/') || code.startsWith('directory-picker/')) {
    return new HostError('workspace-invalid', message);
  }
  if (
    code === 'gateway/bad-request' ||
    code === 'session/model-unavailable' ||
    code === 'session/attachment-invalid' ||
    code === 'session/title-invalid' ||
    code === 'session/invalid-time-zone' ||
    code === 'session/queue-item-not-found' ||
    code === 'session/steer-unavailable' ||
    code === 'session/conflict' ||
    code === 'session/migration-required' ||
    code.startsWith('agent-preset/') ||
    code.startsWith('session/provider-')
  ) {
    return new HostError('bad-request', message);
  }
  return new HostError('bad-request', message);
}

function readService(ctx, name) {
  if (!ctx) return undefined;
  try {
    if (typeof ctx.get === 'function') return ctx.get(name);
  } catch {
    return undefined;
  }
  return ctx[name];
}

function requireService(ctx, name) {
  const service = readService(ctx, name);
  if (!service) throw new HostError('not-supported', `Not supported yet: DSH service ${name} is not available.`);
  return service;
}

function selectionFromProjection(value) {
  if (!value || typeof value !== 'object') return undefined;
  const candidate =
    value.next && typeof value.next === 'object'
      ? value.next
      : value.lastUsed && typeof value.lastUsed === 'object'
        ? value.lastUsed
        : value;
  if (typeof candidate.provider === 'string' && candidate.provider.length > 0 && typeof candidate.model === 'string' && candidate.model.length > 0) {
    return {
      provider: candidate.provider,
      model: candidate.model,
      ...(typeof candidate.reasoningEffort === 'string' && candidate.reasoningEffort.length > 0
        ? { reasoningEffort: candidate.reasoningEffort }
        : {}),
    };
  }
  return undefined;
}

function titleFromProjection(value) {
  if (typeof value === 'string' && value.length > 0) return value;
  if (value && typeof value === 'object' && typeof value.title === 'string' && value.title.length > 0) return value.title;
  return undefined;
}

function uploadDirectoryName(sessionId) {
  return createHash('sha256').update(String(sessionId), 'utf8').digest('hex').slice(0, 24);
}

/**
 * Build the `DshServices` seam from a live DSH Cordis context.
 *
 * `roots`/`home` bound the host-side folder browser used when the composed DSH
 * directory picker serves the native OS chooser (no listing API for remote
 * clients). The DSH browse backend is still preferred when it is mounted.
 *
 * @param {object} ctx DSH Cordis context inside the web profile
 * @param {{ uploadsDir: string, logger?: object, roots?: string[], home?: string, now?: () => number }} options
 */
export function createCordisServices(ctx, { uploadsDir, logger, roots, home } = {}) {
  if (!ctx) throw new TypeError('createCordisServices needs a Cordis context');
  if (typeof uploadsDir !== 'string' || uploadsDir.length === 0) throw new TypeError('uploadsDir is required');

  const controller = () => requireService(ctx, 'sessionController');
  const registry = () => requireService(ctx, 'workspaceRegistry');
  const sessionQuery = () => readService(ctx, 'sessionQuery');
  const signalOf = (signal) => signal ?? new AbortController().signal;
  const browseRoots = Array.isArray(roots)
    ? roots.filter((root) => typeof root === 'string' && root.length > 0).map((root) => path.resolve(root))
    : [];
  const browseHome = typeof home === 'string' && home.length > 0 ? path.resolve(home) : homedir();
  let hostBrowser;
  let searchPrimaryUsable = true;

  /** The DSH directory-picker seam capability kind, or undefined when unavailable. */
  function pickerCapabilityKind() {
    const picker = readService(ctx, 'directoryPicker');
    try {
      const capability = picker && typeof picker.capability === 'function' ? picker.capability() : undefined;
      return typeof capability?.kind === 'string' ? capability.kind : undefined;
    } catch {
      return undefined;
    }
  }

  /** Host-side bounds-safe browser over the configured workspace roots. */
  function hostBrowserForBrowse() {
    if (hostBrowser !== undefined) return hostBrowser;
    if (browseRoots.length === 0) {
      hostBrowser = null;
      return null;
    }
    try {
      hostBrowser = createWorkspaceBrowser({ roots: browseRoots, home: browseHome, includeHidden: false, maxEntries: 1000 });
    } catch (error) {
      logger?.warn?.('agentlan: host folder browser unavailable', { message: error?.message ?? String(error) });
      hostBrowser = null;
    }
    return hostBrowser;
  }

  function browseCapability() {
    const picker = readService(ctx, 'directoryPickerController');
    // DSH serves directoryPicker.list only when its composed picker is browse.
    if (picker && typeof picker.list === 'function') {
      const kind = pickerCapabilityKind();
      if (kind === undefined || kind === 'browse') return true;
    }
    // Otherwise fold in the host-side browser when it is bounded by roots. The
    // DSH picker controller is an optional timing-dependent service: the helper
    // can start before it is mounted (observed on an isolated real DSH host),
    // so browse must not depend on that service being present at init.
    return Boolean(hostBrowserForBrowse());
  }

  function searchCapability() {
    const query = sessionQuery();
    const provider = readService(ctx, 'sessionSearch');
    // DSH 0.4 serves search through ctx.sessionSearch; older deployments have
    // no provider and use the bounded sessionQuery.filterEvents scan.
    return (
      Boolean(readService(ctx, 'sessionController')) &&
      (Boolean(provider) ||
        (Boolean(query) &&
          typeof query.listSessions === 'function' &&
          typeof query.filterEvents === 'function'))
    );
  }

  // ------------------------------------------------------ sandbox policy --

  /** The attached Session for a session id (Agent registry, then the session store). */
  function liveSessionOf(sessionId) {
    const agents = readService(ctx, 'agents');
    try {
      const agent = agents && typeof agents.get === 'function' ? agents.get(sessionId) : undefined;
      if (agent && agent.session && typeof agent.session === 'object') return agent.session;
    } catch {
      // fall through to the session store
    }
    const sessions = readService(ctx, 'sessions');
    try {
      if (sessions && typeof sessions.get === 'function') return sessions.get(sessionId);
    } catch {
      return undefined;
    }
    return undefined;
  }

  /** Host default policy for new sessions (DSH default preset + fallback root). */
  function hostSandboxPolicy() {
    const policyService = readService(ctx, 'sandboxPolicy');
    if (!policyService || typeof policyService !== 'object') return null;
    const presetsService = readService(ctx, 'permissionPresets');
    const approvalService = readService(ctx, 'approval');
    let mode =
      typeof policyService.defaultMode === 'string' && policyService.defaultMode.length > 0
        ? policyService.defaultMode
        : undefined;
    let approval =
      approvalService && approvalService.config && typeof approvalService.config.policy === 'string'
        ? approvalService.config.policy
        : undefined;
    let preset;
    let presets;
    if (presetsService && typeof presetsService === 'object') {
      presets = sandboxPresetOptions(presetsService);
      try {
        if (typeof presetsService.defaultPreset === 'string' && presetsService.defaultPreset.length > 0) {
          preset = presetsService.defaultPreset;
        }
      } catch {
        preset = undefined;
      }
      if (preset === undefined) {
        try {
          const catalog = typeof presetsService.catalog === 'function' ? presetsService.catalog() : undefined;
          if (catalog && typeof catalog.defaultPreset === 'string' && catalog.defaultPreset.length > 0) {
            preset = catalog.defaultPreset;
          }
        } catch {
          preset = undefined;
        }
      }
      if (preset !== undefined) {
        try {
          const spec = typeof presetsService.resolve === 'function' ? presetsService.resolve(preset) : undefined;
          if (spec && typeof spec.sandbox === 'string' && spec.sandbox.length > 0) mode = spec.sandbox;
          if (spec && typeof spec.approval === 'string' && spec.approval.length > 0) approval = spec.approval;
        } catch {
          // keep the deployment fallback knobs
        }
      }
    }
    const workspaceRoot =
      typeof policyService.workspaceRoot === 'string' && policyService.workspaceRoot.length > 0
        ? policyService.workspaceRoot
        : undefined;
    return buildSandboxPolicy({
      mode,
      workspaceRoot,
      approval,
      preset,
      presets,
      presetsService,
    });
  }

  /** Effective policy for one attached live Session, from DSH's own services. */
  function sandboxPolicyFromLiveSession(live) {
    const policyService = readService(ctx, 'sandboxPolicy');
    if (!policyService || typeof policyService !== 'object') return null;
    const presetsService = readService(ctx, 'permissionPresets');
    const approvalService = readService(ctx, 'approval');
    let mode;
    let workspaceRoot;
    try {
      const resolved = typeof policyService.resolve === 'function' ? policyService.resolve({ session: live }) : undefined;
      if (resolved && typeof resolved.mode === 'string' && resolved.mode.length > 0) mode = resolved.mode;
      if (resolved && typeof resolved.workspaceRoot === 'string' && resolved.workspaceRoot.length > 0) {
        workspaceRoot = resolved.workspaceRoot;
      }
    } catch {
      mode = undefined;
    }
    if (mode === undefined) {
      try {
        if (typeof policyService.overrideOf === 'function') mode = policyService.overrideOf(live);
      } catch {
        mode = undefined;
      }
      if (mode === undefined && typeof policyService.defaultMode === 'string' && policyService.defaultMode.length > 0) {
        mode = policyService.defaultMode;
      }
    }
    if (workspaceRoot === undefined) {
      const cwd =
        live && live.header && typeof live.header.cwd === 'string' && live.header.cwd.length > 0 ? live.header.cwd : undefined;
      workspaceRoot = cwd ?? (typeof policyService.workspaceRoot === 'string' ? policyService.workspaceRoot : undefined);
    }
    let approval;
    try {
      if (approvalService && typeof approvalService.overrideOf === 'function') approval = approvalService.overrideOf(live);
    } catch {
      approval = undefined;
    }
    if (
      approval === undefined &&
      approvalService &&
      approvalService.config &&
      typeof approvalService.config.policy === 'string'
    ) {
      approval = approvalService.config.policy;
    }
    let preset;
    try {
      if (presetsService && typeof presetsService.current === 'function') preset = presetsService.current(live);
    } catch {
      preset = undefined;
    }
    return buildSandboxPolicy({ mode, workspaceRoot, approval, preset, presetsService });
  }

  /**
   * Policy for a cold session from the list row's `permissions` projection
   * hint: exact when the preset resolves to its knob bundle, otherwise unknown
   * (a `custom` session needs its durable log, which sessions.open supplies).
   */
  function sandboxPolicyFromPresetHint(preset, cwd) {
    const policyService = readService(ctx, 'sandboxPolicy');
    if (!policyService || typeof policyService !== 'object') return null;
    const presetsService = readService(ctx, 'permissionPresets');
    if (!presetsService || typeof presetsService.resolve !== 'function') return null;
    let spec;
    try {
      spec = presetsService.resolve(preset);
    } catch {
      return null;
    }
    if (!spec || typeof spec.sandbox !== 'string' || spec.sandbox.length === 0) return null;
    const workspaceRoot =
      typeof cwd === 'string' && cwd.length > 0
        ? cwd
        : typeof policyService.workspaceRoot === 'string' && policyService.workspaceRoot.length > 0
          ? policyService.workspaceRoot
          : undefined;
    return buildSandboxPolicy({
      mode: spec.sandbox,
      workspaceRoot,
      approval: typeof spec.approval === 'string' ? spec.approval : undefined,
      preset,
      presetsService,
    });
  }

  /** One listed/looked-up DSH session row's effective sandbox policy, or null. */
  function listedSessionSandbox(sessionId, hint = {}) {
    const live = liveSessionOf(sessionId);
    if (live) return sandboxPolicyFromLiveSession(live);
    if (typeof hint.preset === 'string' && hint.preset.length > 0) return sandboxPolicyFromPresetHint(hint.preset, hint.cwd);
    return null;
  }

  /**
   * Effective sandbox policy for one session. A live Session is read from
   * DSH's services; a cold session is resolved from its complete durable event
   * log when the caller supplies `events` (sessions.open already reads it).
   */
  function sessionSandboxPolicy(sessionId, { events, cwd } = {}) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return null;
    const live = liveSessionOf(sessionId);
    if (live) return sandboxPolicyFromLiveSession(live);
    const policyService = readService(ctx, 'sandboxPolicy');
    if (!policyService || typeof policyService !== 'object') return null;
    if (!Array.isArray(events)) return null;
    const presetsService = readService(ctx, 'permissionPresets');
    const approvalService = readService(ctx, 'approval');
    const knobs = sandboxKnobsFromEvents(events) ?? {};
    const mode =
      knobs.mode ??
      (typeof policyService.defaultMode === 'string' && policyService.defaultMode.length > 0
        ? policyService.defaultMode
        : undefined);
    const approval =
      knobs.approval ??
      (approvalService && approvalService.config && typeof approvalService.config.policy === 'string'
        ? approvalService.config.policy
        : undefined);
    const preset =
      presetsService && typeof presetsService === 'object'
        ? matchSandboxPreset(presetsService, mode, approval, knobs.preset)
        : knobs.preset;
    const workspaceRoot =
      typeof cwd === 'string' && cwd.length > 0
        ? cwd
        : typeof policyService.workspaceRoot === 'string' && policyService.workspaceRoot.length > 0
          ? policyService.workspaceRoot
          : undefined;
    return buildSandboxPolicy({ mode, workspaceRoot, approval, preset, presetsService });
  }

  const available = {
    rename: Boolean(readService(ctx, 'sessionTitle')) && Boolean(readService(ctx, 'sessionController')),
    workspace: Boolean(readService(ctx, 'workspaceRegistry')),
    browse: browseCapability(),
    files: Boolean(readService(ctx, 'fileUploads')),
    images: Boolean(readService(ctx, 'sessionController')),
    uploads: Boolean(readService(ctx, 'sessionController')),
    search: searchCapability(),
    interactions:
      typeof ctx.on === 'function' && Boolean(readService(ctx, 'approval') || readService(ctx, 'userQuestions')),
    // DSH's sandbox-policy service is the single owner of the file-effect
    // policy; approval and preset services add their own fields when mounted.
    sandbox: Boolean(readService(ctx, 'sandboxPolicy')),
    // The session-addressed skill catalog is the prompt-capable part of DSH
    // web's `/` menu; without it the composer has no DSH candidates.
    autocomplete: Boolean(readService(ctx, 'sessionSkillCatalog')),
    // Host commands need DSH's command registry and an agent-resolution path
    // (`sessionController.resolveAgent` activates a cold session like a prompt).
    hostCommands: Boolean(readService(ctx, 'commands')) && Boolean(readService(ctx, 'sessionController')),
    // DSH 0.4 built-in Agent Teams: the TeamService owns the `agentTeam`
    // projection and the session query exposes it (and `subagentCatalog`).
    agentTeams:
      Boolean(readService(ctx, 'agentTeams')) && Boolean(readService(ctx, 'sessionQuery')),
  };

  async function listSessions({ signal } = {}) {
    const list = controller();
    const reg = readService(ctx, 'workspaceRegistry');
    const query = sessionQuery();
    const useSignal = signalOf(signal);
    let items;
    try {
      items = (await list.list({}, useSignal)).items;
    } catch (error) {
      throw mapDshError(error);
    }
    let records = [];
    if (query && typeof query.listSessions === 'function') {
      try {
        records = await query.listSessions(useSignal);
      } catch {
        records = [];
      }
    }
    const headers = new Map();
    for (const record of Array.isArray(records) ? records : []) {
      if (record?.header?.id) headers.set(record.header.id, record.header);
    }
    const archived = new Set(Array.isArray(reg?.archivedSessionIds) ? reg.archivedSessionIds : []);
    const pinned = new Set(Array.isArray(reg?.pinnedSessionIds) ? reg.pinnedSessionIds : []);
    const workspaces = reg && typeof reg.list === 'function' ? reg.list() : [];
    const workspaceByPath = new Map();
    for (const workspace of Array.isArray(workspaces) ? workspaces : []) {
      const mainDirectory = workspaceMainDirectory(reg, workspace);
      if (mainDirectory) workspaceByPath.set(mainDirectory, workspace);
    }

    const titles = new Map();
    const missingTitles = [];
    for (const item of Array.isArray(items) ? items : []) {
      const title = titleFromProjection(item?.projections?.values?.title);
      if (title !== undefined) titles.set(item.sessionId, title);
      else missingTitles.push(item.sessionId);
    }
    if (missingTitles.length > 0 && query && typeof query.readTitleSnapshots === 'function') {
      try {
        const observations = await query.readTitleSnapshots(missingTitles, useSignal);
        for (const observation of Array.isArray(observations) ? observations : []) {
          if (observation?.status !== 'fulfilled') continue;
          const snapshot = observation.value?.title?.title ?? observation.value?.title;
          if (typeof snapshot === 'string' && snapshot.length > 0) titles.set(observation.sessionId, snapshot);
        }
      } catch {
        // Title hints are optional; rows keep their fallback title.
      }
    }
    const defaultSelection = selectionFromProjection(readService(ctx, 'agentDefaultModel')?.currentSelection?.());

    const rows = [];
    for (const item of Array.isArray(items) ? items : []) {
      if (!item || typeof item.sessionId !== 'string' || item.sessionId.length === 0) continue;
      if (item.origin === 'subagent' || (typeof item.parentSessionId === 'string' && item.parentSessionId.length > 0)) continue;
      const header = headers.get(item.sessionId);
      const cwd = typeof item.cwd === 'string' ? item.cwd : typeof header?.cwd === 'string' ? header.cwd : undefined;
      // DSH 0.4 accounts Session membership by workspace id, not by directory.
      // Prefer resolveBySession and fall back to the main-directory map for
      // legacy shapes or registries without that read.
      let workspace;
      if (reg && typeof reg.resolveBySession === 'function') {
        try {
          workspace = reg.resolveBySession(item.sessionId);
        } catch {
          workspace = undefined;
        }
      }
      if (!workspace && cwd) workspace = workspaceByPath.get(cwd);
      const workspaceDirectory = workspace ? workspaceMainDirectory(reg, workspace) : undefined;
      const selectedModel =
        selectionFromProjection(item.projections?.values?.modelSelection) ?? defaultSelection;
      const permissions = item.projections?.values?.permissions;
      const sandbox = listedSessionSandbox(item.sessionId, {
        cwd,
        preset:
          permissions && typeof permissions === 'object' && typeof permissions.currentValue === 'string'
            ? permissions.currentValue
            : undefined,
      });
      rows.push({
        sessionId: item.sessionId,
        title: titles.get(item.sessionId) ?? '',
        cwd,
        workspaceId: workspace?.id,
        workspacePath: workspaceDirectory ?? cwd,
        workspaceTitle: workspace?.title,
        createdAt: typeof header?.createdAt === 'number' ? header.createdAt : item.updatedAt,
        updatedAt: item.updatedAt,
        running: item.running === true,
        pinned: pinned.has(item.sessionId),
        archived: archived.has(item.sessionId),
        blank: item.blank === true,
        selectedModel,
        ...(sandbox ? { sandbox } : {}),
      });
    }
    return rows;
  }

  async function getSession(sessionId, options = {}) {
    const rows = await listSessions(options);
    return rows.find((row) => row.sessionId === sessionId) ?? null;
  }

  /**
   * Literal content scan over the provider-independent sessionQuery API.
   * Used when DSH's FTS search is disabled (the shipped web profile mounts
   * session-query-sqlite with openAt "never") or fails with gateway/internal.
   * Returns null when the query service cannot serve it, so the caller can
   * surface the original controller error.
   */
  async function scanSessionsForQuery(query, useSignal) {
    const queryApi = sessionQuery();
    if (!queryApi || typeof queryApi.listSessions !== 'function' || typeof queryApi.filterEvents !== 'function') return null;
    let records;
    try {
      records = await queryApi.listSessions(useSignal);
    } catch (error) {
      logger?.warn?.('agentlan: DSH search fallback could not list sessions', { message: error?.message ?? String(error) });
      return null;
    }
    const ids = [];
    for (const record of Array.isArray(records) ? records : []) {
      const header = record?.header;
      if (!header || typeof header.id !== 'string' || header.id.length === 0) continue;
      if (header.cwd === undefined || header.cwd === null) continue;
      if (header.parentSession !== undefined && header.parentSession !== null) continue;
      if (header.origin === 'subagent') continue;
      ids.push(header.id);
    }
    const usable = ids.slice(0, SEARCH_FALLBACK_MAX_SESSIONS);
    const filters = [
      { kind: 'type', values: ['user/message', 'assistant/message'] },
      { kind: 'surface', values: ['current'] },
      { kind: 'text', text: query },
    ];
    const found = [];
    let nextIndex = 0;
    let limitReached = false;
    const worker = async () => {
      for (;;) {
        if (limitReached) return;
        const index = nextIndex;
        nextIndex += 1;
        if (index >= usable.length) return;
        const sessionId = usable[index];
        let documents;
        try {
          documents = await queryApi.filterEvents(sessionId, filters);
        } catch (error) {
          logger?.debug?.('agentlan: DSH session skipped by search fallback', { sessionId, message: error?.message ?? String(error) });
          continue;
        }
        const first = Array.isArray(documents) ? documents.find((document) => document && typeof document.text === 'string') : undefined;
        if (!first) continue;
        found.push({ sessionId, snippet: searchSnippet(first.text, query), index });
        if (found.length >= SEARCH_FALLBACK_LIMIT) limitReached = true;
      }
    };
    const workers = [];
    for (let index = 0; index < Math.min(SEARCH_FALLBACK_CONCURRENCY, usable.length); index += 1) workers.push(worker());
    await Promise.all(workers);
    found.sort((left, right) => left.index - right.index);
    return found.slice(0, SEARCH_FALLBACK_LIMIT).map(({ sessionId, snippet }) => ({ sessionId, snippet }));
  }

  /**
   * List the user-invocable skills DSH's own `skills/list` Remote would serve
   * for one Session composition. This is the prompt-capable `/` source the
   * AgentLAN composer autocompletes; it never activates a cold Agent or loads
   * a skill body.
   *
   * @param {string} sessionId
   * @returns {Promise<{ name: string, description: string, modelInvocable: boolean, path?: string, whenToUse?: string }[]>}
   */
  async function listSkills(sessionId) {
    const catalog = readService(ctx, 'sessionSkillCatalog');
    if (!catalog || typeof catalog.list !== 'function') {
      throw new HostError('not-supported', 'Not supported yet: skill and tool autocomplete.');
    }
    let result;
    try {
      result = await catalog.list({ sessionId });
    } catch (error) {
      throw mapDshError(error);
    }
    if (!Array.isArray(result?.skills)) return [];
    return result.skills
      .filter((skill) => skill && typeof skill === 'object' && typeof skill.name === 'string' && skill.name.length > 0)
      .map((skill) => ({
        name: skill.name,
        description: typeof skill.description === 'string' ? skill.description : '',
        modelInvocable: skill.modelInvocable !== false,
        ...(typeof skill.path === 'string' && skill.path.length > 0 ? { path: skill.path } : {}),
        ...(typeof skill.whenToUse === 'string' && skill.whenToUse.length > 0 ? { whenToUse: skill.whenToUse } : {}),
      }));
  }

  /** Normalize DSH `commands/list` descriptors to the seam shape. */
  function normalizeCommandDescriptors(raw) {
    const rows = [];
    for (const descriptor of Array.isArray(raw) ? raw : []) {
      if (!descriptor || typeof descriptor !== 'object') continue;
      if (typeof descriptor.name !== 'string' || descriptor.name.length === 0) continue;
      rows.push({
        name: descriptor.name,
        description: typeof descriptor.description === 'string' ? descriptor.description : '',
        ...(typeof descriptor.definitionId === 'string' && descriptor.definitionId.length > 0
          ? { definitionId: descriptor.definitionId }
          : {}),
      });
    }
    return rows;
  }

  /** The attached DSH Agent for a session id, or undefined when it is cold. */
  function liveAgentOf(sessionId) {
    const agents = readService(ctx, 'agents');
    try {
      return agents && typeof agents.get === 'function' ? agents.get(sessionId) : undefined;
    } catch {
      return undefined;
    }
  }

  /**
   * List the effective host command descriptors for one session without
   * activating a cold Agent.
   *
   * A live Agent's scoped catalog is read directly. For a cold session the
   * session projections give the agent preset, a short-lived preset scope
   * lease provides that preset's mounted commands (the same cold-read pattern
   * DSH's `skills/list` uses), and the lease is released in `finally`. A
   * preset lease is opened only when the observation yields a non-empty
   * preset string: a failed or missing observation/projection never passes
   * `undefined` to `acquireScope`, because `acquireScope(undefined)` would
   * silently open DSH's default preset and advertise commands the session may
   * not have. Those cases, a missing preset registry, and an unavailable
   * lease all fall back to the explicit `commands.list(undefined)` global
   * catalog.
   *
   * @param {string} sessionId
   * @returns {Promise<{ name: string, description: string, definitionId?: string }[]>}
   */
  async function listCommands(sessionId) {
    const commands = readService(ctx, 'commands');
    if (!commands || typeof commands.list !== 'function') {
      throw new HostError('not-supported', 'Not supported yet: host commands.');
    }
    const live = liveAgentOf(sessionId);
    if (live !== undefined) return normalizeCommandDescriptors(commands.list(live));

    let observation;
    let agentPreset;
    let unresolvedReason;
    try {
      const query = sessionQuery();
      if (query && typeof query.observeSession === 'function') {
        observation = await query.observeSession(sessionId);
        const projections = observation?.projections;
        const values = projections && typeof projections === 'object' ? projections.values : undefined;
        const preset = values && typeof values === 'object' ? values.agentPreset : undefined;
        if (typeof preset === 'string' && preset.length > 0) agentPreset = preset;
        else unresolvedReason = 'missing agentPreset projection';
      } else {
        unresolvedReason = 'sessionQuery unavailable';
      }
    } catch (error) {
      if (error?.code === 'SESSION_QUERY_SESSION_NOT_FOUND') throw new HostError('not-found', 'Chat not found.');
      unresolvedReason = `observation failed: ${error?.message ?? String(error)}`;
    } finally {
      try {
        observation?.[Symbol.dispose]?.();
      } catch {
        // observation release is best effort
      }
    }
    if (unresolvedReason !== undefined) {
      logger?.warn?.('agentlan: DSH agent preset unresolved for command catalog; using the global catalog', {
        sessionId,
        reason: unresolvedReason,
      });
    }

    const presets = readService(ctx, 'agentPresets');
    let lease;
    if (agentPreset !== undefined && presets && typeof presets.acquireScope === 'function') {
      try {
        lease = await presets.acquireScope(agentPreset);
      } catch (error) {
        logger?.warn?.('agentlan: DSH preset scope unavailable for command catalog; using the global catalog', {
          sessionId,
          agentPreset,
          message: error?.message ?? String(error),
        });
        lease = undefined;
      }
    }
    try {
      // list(undefined) is DSH's explicit global catalog; a lease key adds the preset scope.
      return normalizeCommandDescriptors(commands.list(lease?.key));
    } catch (error) {
      throw mapDshError(error);
    } finally {
      try {
        await lease?.[Symbol.asyncDispose]?.();
      } catch {
        // lease release is best effort
      }
    }
  }

  /**
   * Execute one complete DSH slash-command line against a session.
   *
   * The Agent is resolved from the live registry, or resumed through
   * `sessionController.resolveAgent` when the session is cold (the same
   * activation a prompt performs). The returned result is DSH's
   * `{ kind, text? }` command result, or undefined when the line does not
   * resolve to an executable command.
   *
   * @param {{ sessionId: string, line: string, attachments?: object[], signal?: AbortSignal }} input
   * @returns {Promise<{ kind: 'success' | 'error', text?: string } | undefined>}
   */
  async function executeCommand({ sessionId, line, attachments = [], signal } = {}) {
    const commands = readService(ctx, 'commands');
    if (!commands || typeof commands.execute !== 'function') {
      throw new HostError('not-supported', 'Not supported yet: host commands.');
    }
    const useSignal = signalOf(signal);
    let agent = liveAgentOf(sessionId);
    if (agent === undefined) {
      const ctrl = controller();
      if (typeof ctrl.resolveAgent !== 'function') {
        throw new HostError('not-supported', 'Not supported yet: host commands.');
      }
      let found;
      try {
        found = await ctrl.resolveAgent(sessionId);
      } catch (error) {
        throw mapDshError(error);
      }
      if (found && found.error) throw mapDshError(found.error);
      agent = found?.agent ?? found;
      if (!agent) throw new HostError('not-found', 'Chat not found.');
    }
    let outcome;
    try {
      outcome = await commands.execute(agent, line, Array.isArray(attachments) ? attachments : [], useSignal);
    } catch (error) {
      const mapped = mapDshError(error);
      if (mapped !== error) throw mapped;
      throw new HostError(
        'bad-request',
        typeof error?.message === 'string' && error.message.length > 0
          ? error.message
          : 'The DSH command failed.',
      );
    }
    if (outcome === undefined || outcome === null) return undefined;
    const result = outcome.result ?? outcome;
    if (!result || typeof result !== 'object' || (result.kind !== 'success' && result.kind !== 'error')) {
      throw new Error('DSH commands.execute returned an invalid result');
    }
    return { kind: result.kind, ...(typeof result.text === 'string' ? { text: result.text } : {}) };
  }

  async function searchSessions(query) {
    const useSignal = new AbortController().signal;
    // DSH 0.4: session content search moved to ctx.sessionSearch (the base and
    // web bundles mount session-search-sqlite). Query options mirror the
    // sidebar row scope: exclude subagent children, side conversations and
    // cwd-less Sessions, while keeping rewind children.
    const searchProvider = readService(ctx, 'sessionSearch');
    if (searchProvider && typeof searchProvider.search === 'function') {
      try {
        const caps =
          typeof searchProvider.capabilities === 'function' ? searchProvider.capabilities() : undefined;
        if (caps === undefined || caps.enabled !== false) {
          const result = await searchProvider.search(
            {
              query,
              origins: [null, 'rewind'],
              requireCwd: true,
              limit: SEARCH_FALLBACK_LIMIT,
            },
            { signal: useSignal, preferContentExcerpt: true },
          );
          return Array.isArray(result?.items)
            ? result.items
                .filter((item) => item && typeof item.sessionId === 'string')
                .map((item) => ({
                  sessionId: item.sessionId,
                  snippet: typeof item.match?.snippet === 'string' ? item.match.snippet : '',
                }))
            : [];
        }
      } catch (error) {
        logger?.warn?.('agentlan: DSH session search failed; using the fallback scan', {
          message: error?.message ?? String(error),
        });
      }
    }
    // DSH 0.4 exposes sessionController.searchStream; older DSH releases had
    // the unary sessionController.search. Keep both, then the literal scan.
    let primaryError = null;
    const ctrl = controller();
    if (searchPrimaryUsable) {
      try {
        if (typeof ctrl.searchStream === 'function') {
          const items = [];
          let available = true;
          let sawDone = false;
          for await (const frame of ctrl.searchStream({ query, archived: 'include' }, useSignal)) {
            if (frame?.type === 'done') {
              sawDone = true;
              available = frame.available !== false;
              break;
            }
            if (frame?.type === 'matches') {
              for (const item of Array.isArray(frame.items) ? frame.items : []) {
                if (!item || typeof item.sessionId !== 'string') continue;
                items.push({
                  sessionId: item.sessionId,
                  snippet: typeof item.snippet === 'string' ? item.snippet : '',
                });
              }
            }
          }
          // `done.available: false` means the provider is not serving search
          // (for example a disabled index); use the literal scan fallback.
          if (sawDone && available) return items.slice(0, SEARCH_FALLBACK_LIMIT);
        }
        if (typeof ctrl.searchStream !== 'function' && typeof ctrl.search === 'function') {
          const result = await ctrl.search({ query }, useSignal);
          return Array.isArray(result?.items)
            ? result.items
                .filter((item) => item && typeof item.sessionId === 'string')
                .map((item) => ({ sessionId: item.sessionId, snippet: item.snippet }))
            : [];
        }
      } catch (error) {
        primaryError = error;
        if (error?.code !== 'gateway/internal') throw mapDshError(error);
        if (typeof error?.message === 'string' && SEARCH_DISABLED_PATTERN.test(error.message)) searchPrimaryUsable = false;
      }
    }
    const fallback = await scanSessionsForQuery(query, useSignal);
    if (fallback !== null) return fallback;
    if (primaryError !== null) throw mapDshError(primaryError);
    throw new HostError('bad-request', 'The DSH host could not complete that request.');
  }

  /**
   * Resolve one AgentLAN selection against the live DSH LLM registry the same
   * way DSH's controller does, materializing adapter defaults without touching
   * the saved default selection.
   */
  async function resolveSessionSelection({ provider, model, reasoningEffort }) {
    const request = {
      provider,
      model,
      ...(typeof reasoningEffort === 'string' && reasoningEffort.length > 0 ? { reasoningEffort } : {}),
    };
    const llm = readService(ctx, 'llm');
    if (!llm || typeof llm.resolveCallConfig !== 'function') return request;
    try {
      const resolved = await llm.resolveCallConfig(request);
      return {
        provider: typeof resolved?.provider === 'string' && resolved.provider.length > 0 ? resolved.provider : provider,
        model: typeof resolved?.model === 'string' && resolved.model.length > 0 ? resolved.model : model,
        ...(typeof resolved?.reasoningEffort === 'string' && resolved.reasoningEffort.length > 0
          ? { reasoningEffort: resolved.reasoningEffort }
          : {}),
      };
    } catch (error) {
      const mapped = mapDshError(error);
      if (mapped !== error) throw mapped;
      throw new HostError(
        'bad-request',
        typeof error?.message === 'string' && error.message.length > 0
          ? error.message
          : 'The DSH model selection is unavailable.',
      );
    }
  }

  /**
   * Install a session-local model/thinking selection.
   *
   * DSH's public `sessionController.selectModel` also persists the selection as
   * the global `agentDefaultModel`, which rewrites the profile patch file and
   * makes DSH live-reload the profile (dropping connected clients) while the
   * new-chat command is still in flight. The controller's agent service has
   * the same session-local install (`selectForNextRequest`, which appends the
   * durable `model/selection` event) without saving the default. Prefer that
   * path; fall back to the controller only when the runtime does not expose it.
   */
  async function selectSessionModel({ sessionId, provider, model, reasoningEffort }) {
    const ctrl = controller();
    const selected = await resolveSessionSelection({ provider, model, reasoningEffort });
    const sessionAgents = ctrl?.agents;
    let found;
    try {
      found =
        typeof ctrl.resolveAgent === 'function'
          ? await ctrl.resolveAgent(sessionId)
          : sessionAgents && typeof sessionAgents.resolveAgent === 'function'
            ? await sessionAgents.resolveAgent(sessionId)
            : undefined;
    } catch (error) {
      throw mapDshError(error);
    }
    if (found && found.error) throw mapDshError(found.error);
    const agent = found?.agent ?? found;
    if (agent) {
      if (agent.model && typeof agent.model.select === 'function') {
        // DSH 0.4: AgentModel.select appends the durable model/selection event
        // without saving the global agentDefaultModel default (which would
        // rewrite the profile patch and can trigger a live profile reload).
        const install = () => {
          agent.model.select(selected);
          return { selected: { ...selected } };
        };
        return sessionAgents && typeof sessionAgents.serializeImageAdmission === 'function'
          ? sessionAgents.serializeImageAdmission(agent, install)
          : install();
      }
      if (sessionAgents && typeof sessionAgents.selectForNextRequest === 'function') {
        const install = () => {
          sessionAgents.selectForNextRequest(agent, selected);
          return { selected: { ...selected } };
        };
        return typeof sessionAgents.serializeImageAdmission === 'function'
          ? sessionAgents.serializeImageAdmission(agent, install)
          : install();
      }
    }
    // Last-resort legacy path: older controllers expose selectModel but no
    // session-local API. DSH 0.4 never reaches this because Agent.model.select
    // exists on every resolved Agent.
    if (typeof ctrl.selectModel === 'function') {
      try {
        const result = await ctrl.selectModel({
          sessionId,
          provider: selected.provider,
          model: selected.model,
          ...(selected.reasoningEffort ? { reasoningEffort: selected.reasoningEffort } : {}),
        });
        return { selected: result?.selected };
      } catch (error) {
        throw mapDshError(error);
      }
    }
    if (!agent) throw new HostError('not-found', 'Chat not found.');
    throw new HostError('not-supported', 'Not supported yet: model selection.');
  }

  async function createSession({ workspaceId, cwd, selection } = {}) {
    let created;
    try {
      const request = {};
      if (typeof workspaceId === 'string' && workspaceId.length > 0) request.workspaceId = workspaceId;
      else if (typeof cwd === 'string' && cwd.length > 0) request.cwd = cwd;
      created = await controller().create(request);
    } catch (error) {
      throw mapDshError(error);
    }
    const sessionId = created?.sessionId;
    if (typeof sessionId !== 'string' || sessionId.length === 0) throw new Error('DSH session creation returned no session id');
    if (selection && typeof selection.provider === 'string' && typeof selection.model === 'string') {
      try {
        await selectSessionModel({
          sessionId,
          provider: selection.provider,
          model: selection.model,
          reasoningEffort: selection.reasoningEffort,
        });
      } catch (error) {
        logger?.warn?.('agentlan: model selection on new DSH session failed', { message: error?.message ?? String(error) });
      }
    }
    return { sessionId };
  }

  async function readSessionEvents(sessionId) {
    const query = sessionQuery();
    if (!query || typeof query.readSession !== 'function') {
      throw new HostError('not-supported', 'Not supported yet: DSH session history is unavailable.');
    }
    try {
      const snapshot = await query.readSession(sessionId);
      return { events: Array.isArray(snapshot?.events) ? snapshot.events : [], header: snapshot?.session };
    } catch (error) {
      if (error?.code === 'SESSION_QUERY_SESSION_NOT_FOUND') throw new HostError('not-found', 'Chat not found.');
      if (typeof error?.code === 'string' && error.code.startsWith('SESSION_QUERY_')) {
        throw new HostError('bad-request', 'The DSH session history could not be read.');
      }
      throw mapDshError(error);
    }
  }

  async function prompt(sessionId, { requestId, content, mode = 'queue' }) {
    try {
      await controller().prompt({ requestId, sessionId, mode, content }, new AbortController().signal);
    } catch (error) {
      throw mapDshError(error);
    }
    return { accepted: true };
  }

  async function cancel(sessionId) {
    const agents = readService(ctx, 'agents');
    const agent = agents && typeof agents.get === 'function' ? agents.get(sessionId) : undefined;
    if (!agent) return { stopped: false };
    // AgentLAN Stop is a clean stop: DSH's controller.cancel keeps the queue
    // (keepInbox: true) for DSH Web's resume UI, so clear the pending inbox
    // here as well. An idle agent with pending input is cleared and reports
    // stopped: false.
    const clearPendingInbox = () => {
      try {
        if (agent.inbox && typeof agent.inbox.clear === 'function') agent.inbox.clear();
      } catch (error) {
        logger?.warn?.('agentlan: DSH pending inbox clear failed', {
          sessionId,
          message: error?.message ?? String(error),
        });
      }
    };
    if (agent.status !== 'running') {
      clearPendingInbox();
      return { stopped: false };
    }
    try {
      controller().cancel({ sessionId });
    } catch (error) {
      throw mapDshError(error);
    } finally {
      clearPendingInbox();
    }
    return { stopped: true };
  }

  async function renameSession(sessionId, title) {
    try {
      const result = await controller().rename({ sessionId, title });
      return { title: typeof result?.title === 'string' ? result.title : title };
    } catch (error) {
      throw mapDshError(error);
    }
  }

  async function archiveSession(sessionId, archived) {
    const reg = registry();
    try {
      if (archived) await reg.archiveSession(sessionId, { stopActivity: true });
      else await reg.unarchiveSession(sessionId);
    } catch (error) {
      throw mapDshError(error);
    }
    return { archived };
  }

  async function pinSession(sessionId, pinned) {
    const reg = registry();
    try {
      if (pinned) await reg.pinSession(sessionId);
      else await reg.unpinSession(sessionId);
    } catch (error) {
      throw mapDshError(error);
    }
    return { pinned };
  }

  function isRunning(sessionId) {
    const agents = readService(ctx, 'agents');
    return agents && typeof agents.get === 'function' ? agents.get(sessionId)?.status === 'running' : false;
  }

  async function modelCatalog() {
    // DSH 0.4: the model catalog moved from sessionController.modelCatalog to
    // the api-settings-controller modelController service (models Remote).
    const modelController = readService(ctx, 'modelController');
    if (modelController && typeof modelController.catalog === 'function') {
      try {
        return await modelController.catalog();
      } catch (error) {
        throw mapDshError(error);
      }
    }
    const ctrl = controller();
    if (typeof ctrl.modelCatalog === 'function') {
      try {
        return await ctrl.modelCatalog();
      } catch (error) {
        throw mapDshError(error);
      }
    }
    // Minimal LLM-registry fallback for custom profiles that mount neither
    // settings-controller nor the legacy session-controller catalog.
    const llm = readService(ctx, 'llm');
    if (llm && typeof llm.listProviders === 'function' && typeof llm.listModels === 'function') {
      const defaultSelection = readService(ctx, 'agentDefaultModel')?.currentSelection?.();
      const failures = [];
      const groups = [];
      for (const provider of llm.listProviders() ?? []) {
        try {
          const models = [];
          for (const model of await llm.listModels(provider.id)) {
            let reasoning;
            if (typeof llm.resolveModelInfo === 'function') {
              const info = await llm.resolveModelInfo(provider.id, model.id);
              if (info?.reasoning) {
                reasoning = {
                  efforts: (info.reasoning.efforts ?? []).map((effort) => ({
                    id: effort.id,
                    name: effort.name,
                    ...(effort.description === undefined ? {} : { description: effort.description }),
                  })),
                  ...(info.reasoning.defaultEffort === undefined
                    ? {}
                    : { defaultEffort: info.reasoning.defaultEffort }),
                };
              }
            }
            models.push({
              id: model.id,
              name: model.name,
              ...(model.description === undefined ? {} : { description: model.description }),
              ...(reasoning === undefined ? {} : { reasoning }),
            });
          }
          if (models.length > 0) groups.push({ id: provider.id, name: provider.name, models });
        } catch (error) {
          failures.push({
            id: provider.id,
            name: provider.name,
            message: error instanceof Error ? error.message : String(error),
          });
        }
      }
      return {
        ...(defaultSelection ? { default: { ...defaultSelection } } : {}),
        groups,
        failures,
        routableProviders: groups.map((group) => group.id),
      };
    }
    throw new HostError('not-supported', 'Not supported yet: DSH model catalog is unavailable.');
  }

  async function selectModel({ sessionId, provider, model, reasoningEffort }) {
    return selectSessionModel({ sessionId, provider, model, reasoningEffort });
  }

  async function listWorkspaces() {
    const reg = registry();
    return (typeof reg.list === 'function' ? reg.list() : []).map((workspace) => ({
      id: workspace.id,
      path: workspaceMainDirectory(reg, workspace),
      title: workspace.title,
    }));
  }

  async function browseDirectories(requestedPath) {
    const picker = readService(ctx, 'directoryPickerController');
    const kind = pickerCapabilityKind();
    const browser = hostBrowserForBrowse();
    // DSH serves directoryPicker.list only when its composed picker is browse.
    // In the shipped web profile the adaptive picker can mount "native" (an OS
    // chooser on the host display, unusable by a phone); then list() refuses
    // with directory-picker/unavailable, so fall back to a host-side browser
    // bounded by the configured workspace roots. The same fallback applies to
    // any other non-browse picker kind, and to a helper that started before the
    // DSH picker controller was mounted at all.
    const dshBrowse = Boolean(picker && typeof picker.list === 'function' && (kind === undefined || kind === 'browse'));
    const hostFallback = Boolean(browser);
    if (dshBrowse) {
      try {
        return await picker.list(requestedPath, new AbortController().signal);
      } catch (error) {
        if (error?.code !== 'directory-picker/unavailable' || !hostFallback) throw mapDshError(error);
        logger?.debug?.('agentlan: DSH directory picker does not serve browse; using the host-side browser', {
          message: error?.message ?? String(error),
        });
      }
    }
    if (hostFallback) return listingFromHostBrowser(browser.browse({ path: requestedPath }), browseHome);
    throw new HostError('not-supported', 'Not supported yet: DSH folder browsing is unavailable in this deployment.');
  }

  async function resolveWorkspace(workspacePath) {
    const reg = registry();
    let workspace;
    try {
      workspace = await reg.resolveByPath(workspacePath);
      if (!workspace) workspace = await reg.create(workspacePath);
    } catch (error) {
      if (error?.code === 'ENOENT') throw new HostError('not-found', 'That folder does not exist.');
      if (error?.code === 'ENOTDIR' || error?.code === 'EINVAL') throw new HostError('workspace-invalid', 'That path is not a folder.');
      throw mapDshError(error);
    }
    return {
      workspaceId: workspace.id,
      path: workspaceMainDirectory(reg, workspace),
      title: workspace.title,
    };
  }

  async function saveUpload({ sessionId, kind, filename, mime, data }) {
    if (kind === 'image') {
      const stored = await writeUploadFile({
        data,
        directory: path.join(uploadsDir, uploadDirectoryName(sessionId)),
        filename,
        mime,
      });
      return {
        attachment: normalizeAttachment({
          id: stored.id,
          name: stored.name,
          mime: stored.mime,
          size: stored.size,
          kind: 'image',
          sha256: stored.sha256,
        }),
        ref: { type: 'image', localPath: stored.localPath, name: stored.name, mediaType: stored.mime },
      };
    }
    const uploads = readService(ctx, 'fileUploads');
    if (!uploads || typeof uploads.uploadStream !== 'function') {
      throw new HostError('not-supported', 'Not supported yet: file attachments.');
    }
    let value;
    try {
      value = await uploads.uploadStream({
        sessionId,
        name: filename,
        data: (async function* bytes() {
          yield data;
        })(),
      });
    } catch (error) {
      throw mapDshError(error);
    }
    if (!value || typeof value.receiptId !== 'string') throw new Error('DSH file upload returned no receipt');
    return {
      attachment: normalizeAttachment({
        id: createUploadId(),
        name: typeof value.file?.name === 'string' && value.file.name.length > 0 ? value.file.name : path.basename(filename || 'file'),
        mime: typeof mime === 'string' && mime.length > 0 ? mime : 'application/octet-stream',
        size: data.length,
        kind: 'file',
        sha256: createHash('sha256').update(data).digest('hex'),
      }),
      ref: { type: 'file', receiptId: value.receiptId },
    };
  }

  async function buildPromptContent({ sessionId, text, refs }) {
    void sessionId;
    const parts = [];
    if (typeof text === 'string' && text.trim().length > 0) parts.push({ type: 'text', text });
    for (const ref of Array.isArray(refs) ? refs : []) {
      if (!ref || typeof ref !== 'object') continue;
      if (ref.type === 'file' && typeof ref.receiptId === 'string') {
        parts.push({ type: 'file', receiptId: ref.receiptId });
      } else if (ref.type === 'image' && typeof ref.localPath === 'string') {
        let bytes;
        try {
          bytes = await readFile(ref.localPath);
        } catch {
          throw new HostError('bad-request', 'An attached image is no longer available; attach it again.');
        }
        parts.push({
          type: 'image',
          mediaType: typeof ref.mediaType === 'string' && ref.mediaType.length > 0 ? ref.mediaType : 'image/png',
          data: bytes.toString('base64'),
          ...(typeof ref.name === 'string' && ref.name.length > 0 ? { name: ref.name } : {}),
        });
      } else {
        throw new HostError('bad-request', 'Unknown attachment reference.');
      }
    }
    return parts;
  }

  /**
   * Register prepended, global waterfall listeners for DSH approval and user
   * question requests. AgentLAN answers first-answer-wins together with the
   * downstream web bridge (see adapter.js).
   */
  function subscribeInteractions(handlers = {}) {
    if (typeof ctx.on !== 'function') return () => {};
    const disposers = [];
    const register = (eventName, key, label) => {
      if (typeof handlers[key] !== 'function') return;
      try {
        const dispose = ctx.on(
          eventName,
          function (request, next) {
            return handlers[key](request, next);
          },
          { prepend: true, global: true },
        );
        if (typeof dispose === 'function') disposers.push(dispose);
      } catch (error) {
        logger?.warn?.(`agentlan: failed to subscribe to DSH ${label}`, { message: error?.message ?? String(error) });
      }
    };
    register('approval/request', 'onApprovalRequest', 'approval requests');
    register('user-questions/request', 'onQuestionRequest', 'user questions');
    return () => {
      for (const dispose of disposers) {
        try {
          dispose();
        } catch {
          // ignore teardown errors
        }
      }
    };
  }

  /**
   * Best-effort cleanup of the DSH web pending copy of a forwarded waterfall
   * request once AgentLAN answers it first. The gateway cancels the pending
   * event and sends a cancel frame to connected web pages, which closes their
   * approval/question sheet. Uses the gateway pending-event registry behind
   * capability guards (present in DSH 0.4.0-rc.2); returns false when unavailable.
   */
  function cancelForwardedInteraction({ event, request } = {}) {
    if (event !== 'approval/request' && event !== 'user-questions/request') return false;
    const gateway = readService(ctx, 'typertGateway');
    if (!gateway || !(gateway.pendingRemoteEvents instanceof Map) || typeof gateway.cancelRemoteEvent !== 'function') return false;
    const agentId = request?.agent?.id;
    if (typeof agentId !== 'string' || agentId.length === 0) return false;
    const matches = [];
    for (const pending of gateway.pendingRemoteEvents.values()) {
      const frame = pending?.frame;
      if (!frame || frame.event !== event || frame.agentId !== agentId) continue;
      const projected = frame.request && typeof frame.request === 'object' ? frame.request : {};
      if (event === 'approval/request') {
        if (projected.toolName !== request.toolName) continue;
        if ((projected.callId ?? null) !== (request.callId ?? null)) continue;
      } else {
        const projectedCallId = projected.wait?.callId ?? null;
        const requestCallId = request?.wait?.callId ?? null;
        if (projectedCallId !== requestCallId) continue;
        if (projectedCallId === null) {
          const projectedIds = Array.isArray(projected.questions) ? projected.questions.map((question) => question?.id) : [];
          const requestIds = Array.isArray(request.questions) ? request.questions.map((question) => question?.id) : [];
          if (projectedIds.length !== requestIds.length || projectedIds.some((id, index) => id !== requestIds[index])) continue;
        }
      }
      matches.push(pending);
    }
    if (matches.length !== 1) return false;
    try {
      gateway.cancelRemoteEvent(matches[0], new Error('AgentLAN answered the interaction'));
      return true;
    } catch {
      return false;
    }
  }

  /**
   * Answer a continued timed user question (askTimed whose foreground wait
   * ended) through UserQuestionService.answer, which steers a durable
   * user-question-reply message into the live root agent.
   */
  async function answerContinuedQuestion({ sessionId, callId, answer } = {}) {
    const questions = readService(ctx, 'userQuestions');
    if (!questions || typeof questions.answer !== 'function') {
      throw new HostError('not-supported', 'Not supported yet: answering continued questions.');
    }
    const agents = readService(ctx, 'agents');
    const agent = agents && typeof agents.get === 'function' ? agents.get(sessionId) : undefined;
    if (!agent) throw new HostError('interaction-closed', 'This question is no longer answerable.');
    let accepted;
    try {
      accepted = questions.answer(agent, callId, answer);
    } catch (error) {
      const code = typeof error?.code === 'string' ? error.code : '';
      if (code === 'REPLY_QUEUED') {
        throw new HostError('interaction-closed', 'This question was already answered.', { reason: 'reply-queued' });
      }
      if (code === 'BAD_ANSWER') throw new HostError('bad-request', 'The answer does not match the question.');
      if (code === 'CALLER_NOT_LIVE' || code === 'DELEGATED_CALLER') {
        throw new HostError('interaction-closed', 'This question is no longer answerable.');
      }
      throw error;
    }
    return accepted === true;
  }

  /**
   * Read the built-in Agent Teams state for one root Session from the
   * `agentTeam` and `subagentCatalog` projections. Returns null when the
   * deployment cannot serve team state or the Session is a child/subagent.
   *
   * Rich member activity is not persisted by DSH; only a live running child is
   * reported, and inactivity/completion is omitted rather than guessed.
   */
  async function readTeamState(sessionId, { updatedAt } = {}) {
    if (!available.agentTeams) return null;
    if (typeof sessionId !== 'string' || sessionId.length === 0) return null;
    const query = sessionQuery();
    if (!query || typeof query.observeSession !== 'function') return null;
    let observation;
    try {
      observation = await query.observeSession(sessionId);
    } catch {
      return null;
    }
    try {
      if (!isRootSessionHeader(observation?.header)) return null;
      const values = observation?.projections?.values;
      if (!values || !Object.prototype.hasOwnProperty.call(values, 'agentTeam')) return null;
      let stateUpdatedAt = updatedAt;
      if (stateUpdatedAt === undefined && Array.isArray(observation.events)) {
        for (let index = observation.events.length - 1; index >= 0; index -= 1) {
          const event = observation.events[index];
          if (event && (event.type === 'team/mode' || event.type === 'team/task')) {
            stateUpdatedAt = typeof event.time === 'number' ? event.time : stateUpdatedAt;
            break;
          }
        }
      }
      const team = buildTeamState({
        sessionId,
        agentTeam: values.agentTeam,
        subagentCatalog: values.subagentCatalog,
        memberStatus: (childId) => {
          const agents = readService(ctx, 'agents');
          try {
            const agent = agents && typeof agents.get === 'function' ? agents.get(childId) : undefined;
            return agent && agent.status === 'running' ? 'running' : undefined;
          } catch {
            return undefined;
          }
        },
        updatedAt: stateUpdatedAt,
      });
      return team;
    } catch (error) {
      logger?.warn?.('agentlan: DSH Agent Teams state unavailable', {
        sessionId,
        message: error?.message ?? String(error),
      });
      return null;
    } finally {
      try {
        observation?.[Symbol.dispose]?.();
      } catch {
        // observation release is best effort
      }
    }
  }

  function subscribe(handlers = {}) {
    if (typeof ctx.on !== 'function') return () => {};
    const disposers = [];
    const register = (name, listener) => {
      try {
        const dispose = ctx.on(name, listener, { global: true });
        if (typeof dispose === 'function') disposers.push(dispose);
      } catch (error) {
        logger?.warn?.('agentlan: failed to subscribe to DSH event', { event: name, message: error?.message ?? String(error) });
      }
    };
    if (typeof handlers.onSessionEvent === 'function') {
      register('session/event', (session, event) => {
        try {
          handlers.onSessionEvent(session?.id, event);
        } catch (error) {
          logger?.warn?.('agentlan: session event handler failed', { message: error?.message ?? String(error) });
        }
      });
    }
    if (typeof handlers.onAssistantStream === 'function') {
      register('agent/assistant-stream', (payload) => {
        try {
          const sessionId = payload?.agent?.session?.id;
          if (sessionId) handlers.onAssistantStream(sessionId, payload.frame);
        } catch (error) {
          logger?.warn?.('agentlan: assistant stream handler failed', { message: error?.message ?? String(error) });
        }
      });
    }
    if (typeof handlers.onAgentStatus === 'function') {
      register('agent/status', (payload) => {
        try {
          const sessionId = payload?.agent?.session?.id ?? payload?.agent?.id;
          if (sessionId) handlers.onAgentStatus(sessionId, payload.status === 'running');
        } catch (error) {
          logger?.warn?.('agentlan: agent status handler failed', { message: error?.message ?? String(error) });
        }
      });
    }
    if (typeof handlers.onCatalogChanged === 'function') {
      // The same host events that make the DSH web model picker reload its
      // catalog (see dsh-client-ui-model-selection ModelDirectoryResolver),
      // plus the permission catalog invalidation so a changed default preset
      // reaches hello/catalog.
      for (const name of [
        'llm/adapters-updated',
        'settings/document-updated',
        'credentials/record-updated',
        'credentials/reference-updated',
        'permission-presets/catalog-changed',
      ]) {
        register(name, () => {
          try {
            handlers.onCatalogChanged();
          } catch (error) {
            logger?.warn?.('agentlan: catalog change handler failed', { event: name, message: error?.message ?? String(error) });
          }
        });
      }
    }
    return () => {
      for (const dispose of disposers) {
        try {
          dispose();
        } catch {
          // ignore teardown errors
        }
      }
    };
  }

  return {
    available,
    listSessions,
    getSession,
    listSkills,
    listCommands,
    executeCommand,
    searchSessions,
    createSession,
    readSessionEvents,
    prompt,
    cancel,
    renameSession,
    archiveSession,
    pinSession,
    isRunning,
    modelCatalog,
    selectModel,
    listWorkspaces,
    browseDirectories,
    resolveWorkspace,
    saveUpload,
    buildPromptContent,
    subscribe,
    subscribeInteractions,
    cancelForwardedInteraction,
    answerContinuedQuestion,
    hostSandboxPolicy,
    sessionSandboxPolicy,
    readTeamState,
  };
}
