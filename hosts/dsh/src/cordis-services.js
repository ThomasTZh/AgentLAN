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
 * DSH reference version: @deepseek-ai/dsh 0.2.1-rc.2 (web profile).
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

// DSH's shipped web profile mounts session-query-sqlite with openAt "never", so
// full-text search is disabled and sessionController.search fails with
// gateway/internal (SESSION_QUERY_SEARCH_DISABLED). The provider-independent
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
    // FTS needs the session-query service, and the filterEvents fallback does
    // too; without either, search cannot answer in this deployment.
    return (
      Boolean(readService(ctx, 'sessionController')) &&
      Boolean(query) &&
      typeof query.listSessions === 'function' &&
      typeof query.filterEvents === 'function'
    );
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
      if (typeof workspace?.path === 'string') workspaceByPath.set(workspace.path, workspace);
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
      const workspace = cwd ? workspaceByPath.get(cwd) : undefined;
      const selectedModel =
        selectionFromProjection(item.projections?.values?.modelSelection) ?? defaultSelection;
      rows.push({
        sessionId: item.sessionId,
        title: titles.get(item.sessionId) ?? '',
        cwd,
        workspaceId: workspace?.id,
        workspacePath: workspace?.path ?? cwd,
        workspaceTitle: workspace?.title,
        createdAt: typeof header?.createdAt === 'number' ? header.createdAt : item.updatedAt,
        updatedAt: item.updatedAt,
        running: item.running === true,
        pinned: pinned.has(item.sessionId),
        archived: archived.has(item.sessionId),
        blank: item.blank === true,
        selectedModel,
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

  async function searchSessions(query) {
    const useSignal = new AbortController().signal;
    let primaryError = null;
    if (searchPrimaryUsable) {
      try {
        const result = await controller().search({ query }, useSignal);
        return Array.isArray(result?.items)
          ? result.items.filter((item) => item && typeof item.sessionId === 'string').map((item) => ({ sessionId: item.sessionId, snippet: item.snippet }))
          : [];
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
        await controller().selectModel({
          sessionId,
          provider: selection.provider,
          model: selection.model,
          ...(typeof selection.reasoningEffort === 'string' && selection.reasoningEffort.length > 0
            ? { reasoningEffort: selection.reasoningEffort }
            : {}),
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

  async function prompt(sessionId, { requestId, content }) {
    try {
      await controller().prompt({ requestId, sessionId, mode: 'queue', content }, new AbortController().signal);
    } catch (error) {
      throw mapDshError(error);
    }
    return { accepted: true };
  }

  async function cancel(sessionId) {
    const agents = readService(ctx, 'agents');
    const agent = agents && typeof agents.get === 'function' ? agents.get(sessionId) : undefined;
    if (!agent) return { stopped: false };
    if (agent.status !== 'running') return { stopped: false };
    try {
      controller().cancel({ sessionId });
    } catch (error) {
      throw mapDshError(error);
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
    try {
      return await controller().modelCatalog();
    } catch (error) {
      throw mapDshError(error);
    }
  }

  async function selectModel({ sessionId, provider, model, reasoningEffort }) {
    try {
      const result = await controller().selectModel({
        sessionId,
        provider,
        model,
        ...(typeof reasoningEffort === 'string' && reasoningEffort.length > 0 ? { reasoningEffort } : {}),
      });
      return { selected: result?.selected };
    } catch (error) {
      throw mapDshError(error);
    }
  }

  async function listWorkspaces() {
    const reg = registry();
    return (typeof reg.list === 'function' ? reg.list() : []).map((workspace) => ({
      id: workspace.id,
      path: workspace.path,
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
    return { workspaceId: workspace.id, path: workspace.path, title: workspace.title };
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
   * capability guards (DSH 0.2.1-rc.2); returns false when unavailable.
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
      // catalog (see dsh-client-ui-model-selection ModelDirectoryResolver).
      for (const name of [
        'llm/adapters-updated',
        'settings/document-updated',
        'credentials/record-updated',
        'credentials/reference-updated',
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
  };
}
