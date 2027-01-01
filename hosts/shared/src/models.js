/**
 * Normalized AgentLAN data objects: sessions, transcript items, interactions,
 * attachments, workspaces, model/thinking options and the hello message.
 *
 * Normalizers fill documented defaults and throw TypeError for malformed host
 * data (a programming error in an adapter), while user supplied answer
 * validation throws HostError with code bad-request.
 */

import path from 'node:path';
import {
  DELIVERY_PHASES,
  EVENT_TYPES,
  HostError,
  INTERACTION_KINDS,
  PROTOCOL_VERSION,
  PUBLISHABLE_EVENT_TYPES,
  TERMINAL_RUN_STATUSES,
  UPLOAD_KINDS,
  isPlainObject,
  normalizeAnswerShape,
  normalizeCapabilities,
} from './protocol.js';

const ROLES = Object.freeze(['user', 'assistant', 'system']);
const ITEM_KINDS = Object.freeze(['message', 'thinking', 'tool', 'notice', 'error']);
const ITEM_STATUSES = Object.freeze(['streaming', 'complete', 'failed', 'stopped']);
const TOOL_STATUSES = Object.freeze(['running', 'completed', 'error']);
const TURN_STATUSES = Object.freeze(['running', 'finished', 'stopped', 'error']);
const INTERACTION_STATUSES = Object.freeze(['pending', 'answered', 'expired', 'cancelled']);
const QUESTION_KINDS = Object.freeze(['confirm', 'choice', 'text', 'editor']);

function requireString(value, name, { allowEmpty = false } = {}) {
  if (typeof value !== 'string' || (!allowEmpty && value.length === 0)) {
    throw new TypeError(`${name} must be a ${allowEmpty ? '' : 'non-empty '}string`);
  }
  return value;
}

function optionalStringValue(value, name) {
  if (value === undefined || value === null) return undefined;
  if (typeof value !== 'string') throw new TypeError(`${name} must be a string`);
  return value;
}

function requireNumber(value, name) {
  if (typeof value !== 'number' || !Number.isFinite(value)) throw new TypeError(`${name} must be a finite number`);
  return value;
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

function normalizeOptions(raw, name) {
  if (!Array.isArray(raw)) throw new TypeError(`${name} must be an array`);
  return raw.map((option, index) => {
    if (!isPlainObject(option)) throw new TypeError(`${name}[${index}] must be an object`);
    return compact({
      id: requireString(option.id, `${name}[${index}].id`),
      label: requireString(option.label, `${name}[${index}].label`),
      description: optionalStringValue(option.description, `${name}[${index}].description`),
    });
  });
}

/** Normalize a model entry's optional per-model thinking level list. */
function normalizeModelThinkingList(raw, name = 'model.thinking') {
  if (!Array.isArray(raw)) throw new TypeError(`${name} must be an array`);
  const levels = [];
  const seen = new Set();
  raw.forEach((option, index) => {
    if (!isPlainObject(option)) throw new TypeError(`${name}[${index}] must be an object`);
    const level = {
      id: requireString(option.id, `${name}[${index}].id`),
      label: requireString(option.label, `${name}[${index}].label`),
    };
    if (seen.has(level.id)) return;
    seen.add(level.id);
    levels.push(level);
  });
  return levels;
}

/**
 * Normalize a model entry advertised in hello.
 *
 * `thinking` and `defaultThinking` are optional per-model additions
 * (protocol 1, additive). An invalid or unknown `defaultThinking` is ignored
 * rather than rejected, as documented in host-protocol.md.
 */
export function normalizeModelOption(raw) {
  if (!isPlainObject(raw)) throw new TypeError('model option must be an object');
  const thinking = raw.thinking === undefined ? undefined : normalizeModelThinkingList(raw.thinking);
  const defaultThinkingValue = optionalStringValue(raw.defaultThinking, 'model.defaultThinking');
  const defaultThinking =
    defaultThinkingValue && thinking?.some((level) => level.id === defaultThinkingValue)
      ? defaultThinkingValue
      : undefined;
  return compact({
    id: requireString(raw.id, 'model.id'),
    label: requireString(raw.label, 'model.label'),
    provider: optionalStringValue(raw.provider, 'model.provider'),
    supportsVision: typeof raw.supportsVision === 'boolean' ? raw.supportsVision : undefined,
    supportsThinking: typeof raw.supportsThinking === 'boolean' ? raw.supportsThinking : undefined,
    thinking,
    defaultThinking,
  });
}

/** Normalize a thinking level entry advertised in hello. */
export function normalizeThinkingOption(raw) {
  if (!isPlainObject(raw)) throw new TypeError('thinking option must be an object');
  return {
    id: requireString(raw.id, 'thinking.id'),
    label: requireString(raw.label, 'thinking.label'),
  };
}

/** Normalize one host permission preset entry inside `sandbox.presets`. */
function normalizeSandboxPresetList(raw, name = 'sandbox.presets') {
  if (raw === undefined || raw === null) return undefined;
  if (!Array.isArray(raw)) throw new TypeError(`${name} must be an array`);
  const presets = [];
  const seen = new Set();
  raw.forEach((preset, index) => {
    if (!isPlainObject(preset)) throw new TypeError(`${name}[${index}] must be an object`);
    const id = requireString(preset.id, `${name}[${index}].id`);
    if (seen.has(id)) return;
    seen.add(id);
    presets.push(
      compact({
        id,
        label: typeof preset.label === 'string' && preset.label.length > 0 ? preset.label : id,
        description: optionalStringValue(preset.description, `${name}[${index}].description`),
      }),
    );
  });
  return presets;
}

/**
 * Normalize the additive `SandboxPolicy` object sent as `hello.sandbox`,
 * `catalog.sandbox` and `SessionSummary.sandbox` (protocol 1, additive).
 *
 * `mode` is the required host policy id. Labels, the workspace root, the
 * approval policy and the permission preset are optional host-provided values
 * that clients display verbatim. `editable` is always present and defaults to
 * `false`: v1.3 hosts expose the current policy read-only.
 */
export function normalizeSandboxPolicy(raw) {
  if (!isPlainObject(raw)) throw new TypeError('sandbox must be an object');
  const editable = raw.editable === undefined || raw.editable === null ? false : raw.editable;
  if (typeof editable !== 'boolean') throw new TypeError('sandbox.editable must be true or false');
  return compact({
    mode: requireString(raw.mode, 'sandbox.mode'),
    modeLabel: optionalStringValue(raw.modeLabel, 'sandbox.modeLabel'),
    workspaceRoot: optionalStringValue(raw.workspaceRoot, 'sandbox.workspaceRoot'),
    approval: optionalStringValue(raw.approval, 'sandbox.approval'),
    approvalLabel: optionalStringValue(raw.approvalLabel, 'sandbox.approvalLabel'),
    preset: optionalStringValue(raw.preset, 'sandbox.preset'),
    presetLabel: optionalStringValue(raw.presetLabel, 'sandbox.presetLabel'),
    presets: normalizeSandboxPresetList(raw.presets),
    editable,
  });
}

/** Valid thinking level ids for a model entry, in display order. */
export function modelThinkingIds(model) {
  if (!isPlainObject(model) || !Array.isArray(model.thinking)) return [];
  const ids = [];
  for (const level of model.thinking) {
    const id = typeof level === 'string' ? level : isPlainObject(level) ? level.id : undefined;
    if (typeof id === 'string' && id.length > 0 && !ids.includes(id)) ids.push(id);
  }
  return ids;
}

/**
 * Resolve the thinking level a model should use.
 *
 * Order: keep `currentThinking` when it is valid for the model, otherwise the
 * model's `defaultThinking` when valid, otherwise the first level in the
 * model's `thinking` list, otherwise undefined (the model has no levels).
 */
export function resolveModelThinking(model, currentThinking) {
  const ids = modelThinkingIds(model);
  if (typeof currentThinking === 'string' && ids.includes(currentThinking)) return currentThinking;
  if (typeof model?.defaultThinking === 'string' && ids.includes(model.defaultThinking)) return model.defaultThinking;
  return ids[0];
}

/** Build the hello message sent first on every WebSocket connection. */
export function createHello({
  harness,
  name,
  version,
  capabilities,
  models = [],
  thinking = [],
  defaultModel,
  defaultThinking,
  sandbox,
  now = Date.now(),
}) {
  const hello = {
    type: 'hello',
    protocol: PROTOCOL_VERSION,
    harness: requireString(harness, 'harness'),
    name: requireString(name, 'name'),
    version: requireString(version, 'version'),
    serverTime: now,
    capabilities: normalizeCapabilities(capabilities),
    models: Array.isArray(models) ? models.map(normalizeModelOption) : [],
    thinking: Array.isArray(thinking) ? thinking.map(normalizeThinkingOption) : [],
  };
  if (typeof defaultModel === 'string' && defaultModel.length > 0) hello.defaultModel = defaultModel;
  if (typeof defaultThinking === 'string' && defaultThinking.length > 0) hello.defaultThinking = defaultThinking;
  if (sandbox !== undefined && sandbox !== null) hello.sandbox = normalizeSandboxPolicy(sandbox);
  return hello;
}

/**
 * Normalize a connection-wide catalog update (`catalog` event payload).
 *
 * Omitted `models`, `thinking` and `capabilities` keep their previous value.
 * A present `defaultModel` / `defaultThinking` replaces it; null, undefined or
 * an empty string clears it. Used by HostServer.applyCatalog().
 *
 * @param {object} raw catalog update fields
 * @param {object} [previous] previous normalized catalog state
 */
export function normalizeCatalogUpdate(raw = {}, previous = {}) {
  if (!isPlainObject(raw)) throw new TypeError('catalog update must be an object');
  const prev = isPlainObject(previous) ? previous : {};
  const modelsRaw = raw.models === undefined ? prev.models ?? [] : raw.models;
  if (!Array.isArray(modelsRaw)) throw new TypeError('catalog.models must be an array');
  const thinkingRaw = raw.thinking === undefined ? prev.thinking ?? [] : raw.thinking;
  if (!Array.isArray(thinkingRaw)) throw new TypeError('catalog.thinking must be an array');
  const readDefault = (key) => {
    if (Object.hasOwn(raw, key)) {
      const value = raw[key];
      if (value === undefined || value === null || value === '') return undefined;
      if (typeof value !== 'string') throw new TypeError(`catalog.${key} must be a string`);
      return value;
    }
    const fallback = prev[key];
    return typeof fallback === 'string' && fallback.length > 0 ? fallback : undefined;
  };
  const capabilitiesRaw = raw.capabilities === undefined ? prev.capabilities : raw.capabilities;
  const capabilities = normalizeCapabilities(capabilitiesRaw);
  let sandbox;
  if (Object.hasOwn(raw, 'sandbox')) {
    sandbox = raw.sandbox === undefined || raw.sandbox === null ? undefined : normalizeSandboxPolicy(raw.sandbox);
  } else {
    sandbox = prev.sandbox === undefined || prev.sandbox === null ? undefined : normalizeSandboxPolicy(prev.sandbox);
  }
  return {
    models: modelsRaw.map(normalizeModelOption),
    thinking: thinkingRaw.map(normalizeThinkingOption),
    defaultModel: readDefault('defaultModel'),
    defaultThinking: readDefault('defaultThinking'),
    capabilities,
    // A host that stops advertising the capability stops reporting its policy.
    sandbox: capabilities.sandboxPolicy ? sandbox : undefined,
  };
}

/** Build a normalized Workspace object from a path. */
export function workspaceFromPath(workspacePath, { known = false, exists } = {}) {
  const resolved = requireString(workspacePath, 'workspace.path');
  return compact({
    id: resolved,
    name: path.basename(resolved) || resolved,
    path: resolved,
    known: known === true,
    exists: typeof exists === 'boolean' ? exists : undefined,
  });
}

/** Normalize a Workspace object. */
export function normalizeWorkspace(raw) {
  if (typeof raw === 'string') return workspaceFromPath(raw);
  if (!isPlainObject(raw)) throw new TypeError('workspace must be an object or path string');
  const workspacePath = requireString(raw.path ?? raw.id, 'workspace.path');
  return compact({
    id: typeof raw.id === 'string' && raw.id.length > 0 ? raw.id : workspacePath,
    name: typeof raw.name === 'string' && raw.name.length > 0 ? raw.name : path.basename(workspacePath) || workspacePath,
    path: workspacePath,
    known: raw.known === true,
    exists: typeof raw.exists === 'boolean' ? raw.exists : undefined,
  });
}

/** Normalize a session summary returned by list/search/create/open/rename/pin/archive handlers. */
export function normalizeSessionSummary(raw) {
  if (!isPlainObject(raw)) throw new TypeError('session summary must be an object');
  const id = requireString(raw.id, 'session.id');
  const title = typeof raw.title === 'string' ? raw.title : 'Untitled';
  const workspaceId = typeof raw.workspaceId === 'string' && raw.workspaceId.length > 0 ? raw.workspaceId : null;
  const createdAt = requireNumber(raw.createdAt, 'session.createdAt');
  const updatedAt = raw.updatedAt === undefined || raw.updatedAt === null ? createdAt : requireNumber(raw.updatedAt, 'session.updatedAt');
  const pending = typeof raw.pendingInteractions === 'number' && Number.isFinite(raw.pendingInteractions) ? Math.max(0, Math.trunc(raw.pendingInteractions)) : 0;
  return compact({
    id,
    title,
    workspaceId,
    workspaceName: workspaceId === null ? null : typeof raw.workspaceName === 'string' ? raw.workspaceName : path.basename(workspaceId) || workspaceId,
    createdAt,
    updatedAt,
    pinned: raw.pinned === true,
    archived: raw.archived === true,
    running: raw.running === true,
    pendingInteractions: pending,
    preview: optionalStringValue(raw.preview, 'session.preview'),
    model: optionalStringValue(raw.model, 'session.model'),
    thinking: optionalStringValue(raw.thinking, 'session.thinking'),
    sandbox: raw.sandbox === undefined || raw.sandbox === null ? undefined : normalizeSandboxPolicy(raw.sandbox),
  });
}

/** Normalize an attachment descriptor returned by the upload endpoint or carried by user items. */
export function normalizeAttachment(raw) {
  if (!isPlainObject(raw)) throw new TypeError('attachment must be an object');
  const mime = typeof raw.mime === 'string' && raw.mime.length > 0 ? raw.mime : 'application/octet-stream';
  const kind = UPLOAD_KINDS.includes(raw.kind) ? raw.kind : mime.startsWith('image/') ? 'image' : 'file';
  return compact({
    id: requireString(raw.id, 'attachment.id'),
    name: requireString(raw.name, 'attachment.name'),
    mime,
    size: requireNumber(raw.size, 'attachment.size'),
    kind,
    sha256: optionalStringValue(raw.sha256, 'attachment.sha256'),
    workspacePath: optionalStringValue(raw.workspacePath, 'attachment.workspacePath'),
  });
}

/** Normalize one tool-result attachment metadata descriptor (protocol 1, additive v1.6). */
export function normalizeToolAttachment(raw) {
  if (!isPlainObject(raw)) throw new TypeError('item.tool.attachments entry must be an object');
  const mime = typeof raw.mime === 'string' && raw.mime.length > 0 ? raw.mime : 'application/octet-stream';
  const kind = UPLOAD_KINDS.includes(raw.kind) ? raw.kind : mime.startsWith('image/') ? 'image' : 'file';
  const size = requireNumber(raw.size, 'item.tool.attachments.size');
  if (size < 0) throw new TypeError('item.tool.attachments.size must be non-negative');
  return compact({
    id: requireString(raw.id, 'item.tool.attachments.id'),
    name: requireString(raw.name, 'item.tool.attachments.name'),
    mime,
    size,
    kind,
  });
}

/** Normalize a tool payload inside a transcript item. */
export function normalizeTool(raw) {
  if (!isPlainObject(raw)) throw new TypeError('item.tool must be an object');
  const status = raw.status === undefined ? 'running' : raw.status;
  if (!TOOL_STATUSES.includes(status)) throw new TypeError(`item.tool.status must be one of: ${TOOL_STATUSES.join(', ')}`);
  let attachments;
  if (raw.attachments !== undefined && raw.attachments !== null) {
    if (!Array.isArray(raw.attachments)) throw new TypeError('item.tool.attachments must be an array');
    attachments = raw.attachments.map(normalizeToolAttachment);
  }
  let outputTruncated;
  if (raw.outputTruncated !== undefined && raw.outputTruncated !== null) {
    if (typeof raw.outputTruncated !== 'boolean') throw new TypeError('item.tool.outputTruncated must be true or false');
    outputTruncated = raw.outputTruncated;
  }
  let outputSize;
  if (raw.outputSize !== undefined && raw.outputSize !== null) {
    outputSize = requireNumber(raw.outputSize, 'item.tool.outputSize');
    if (outputSize < 0) throw new TypeError('item.tool.outputSize must be non-negative');
  }
  return compact({
    callId: optionalStringValue(raw.callId, 'item.tool.callId'),
    name: requireString(raw.name, 'item.tool.name'),
    input: raw.input,
    output: optionalStringValue(raw.output, 'item.tool.output'),
    attachments,
    outputTruncated,
    outputSize,
    status,
  });
}

const TEAM_MEMBER_STATUSES = Object.freeze(['running', 'completed', 'inactive']);

/** Normalize one Team roster member (protocol 1, additive v1.6). */
export function normalizeTeamMember(raw) {
  if (!isPlainObject(raw)) throw new TypeError('team.members entry must be an object');
  const id = optionalStringValue(raw.id, 'team.members.id');
  const name = requireString(raw.name, 'team.members.name');
  const role = optionalStringValue(raw.role, 'team.members.role');
  const status = optionalStringValue(raw.status, 'team.members.status');
  if (status !== undefined && !TEAM_MEMBER_STATUSES.includes(status)) {
    throw new TypeError(`team.members.status must be one of: ${TEAM_MEMBER_STATUSES.join(', ')}`);
  }
  return compact({ id, name, role, status });
}

/** Normalize one shared Team task view (protocol 1, additive v1.6). */
export function normalizeTeamTask(raw) {
  if (!isPlainObject(raw)) throw new TypeError('team.tasks entry must be an object');
  const blockedByRaw = raw.blockedBy === undefined || raw.blockedBy === null ? [] : raw.blockedBy;
  if (!Array.isArray(blockedByRaw) || blockedByRaw.some((entry) => typeof entry !== 'string')) {
    throw new TypeError('team.tasks.blockedBy must be an array of strings');
  }
  const writeScopesRaw = raw.writeScopes === undefined || raw.writeScopes === null ? [] : raw.writeScopes;
  if (!Array.isArray(writeScopesRaw) || writeScopesRaw.some((entry) => typeof entry !== 'string')) {
    throw new TypeError('team.tasks.writeScopes must be an array of strings');
  }
  const warningsRaw = raw.warnings === undefined || raw.warnings === null ? [] : raw.warnings;
  if (!Array.isArray(warningsRaw) || warningsRaw.some((entry) => typeof entry !== 'string')) {
    throw new TypeError('team.tasks.warnings must be an array of strings');
  }
  if (raw.ready !== undefined && raw.ready !== null && typeof raw.ready !== 'boolean') {
    throw new TypeError('team.tasks.ready must be true or false');
  }
  let revision;
  if (raw.revision !== undefined && raw.revision !== null) {
    revision = requireNumber(raw.revision, 'team.tasks.revision');
    if (!Number.isInteger(revision) || revision < 0) throw new TypeError('team.tasks.revision must be a non-negative integer');
  }
  return compact({
    id: requireString(raw.id, 'team.tasks.id'),
    revision,
    subject: requireString(raw.subject, 'team.tasks.subject', { allowEmpty: true }),
    description: optionalStringValue(raw.description, 'team.tasks.description'),
    status: requireString(raw.status, 'team.tasks.status'),
    owner: optionalStringValue(raw.owner, 'team.tasks.owner'),
    ownerId: optionalStringValue(raw.ownerId, 'team.tasks.ownerId'),
    blockedBy: [...blockedByRaw],
    writeScopes: [...writeScopesRaw],
    ready: raw.ready === undefined || raw.ready === null ? undefined : raw.ready,
    warnings: [...warningsRaw],
  });
}

/** Normalize the additive TeamState carried by sessions.open and team events (v1.6). */
export function normalizeTeamState(raw) {
  if (!isPlainObject(raw)) throw new TypeError('team must be an object');
  if (typeof raw.enabled !== 'boolean') throw new TypeError('team.enabled must be true or false');
  if (!Array.isArray(raw.tasks)) throw new TypeError('team.tasks must be an array');
  let members;
  if (raw.members !== undefined && raw.members !== null) {
    if (!Array.isArray(raw.members)) throw new TypeError('team.members must be an array');
    members = raw.members.map(normalizeTeamMember);
  }
  let updatedAt;
  if (raw.updatedAt !== undefined && raw.updatedAt !== null) {
    updatedAt = requireNumber(raw.updatedAt, 'team.updatedAt');
  }
  return compact({
    enabled: raw.enabled,
    tasks: raw.tasks.map(normalizeTeamTask),
    members,
    failure: optionalStringValue(raw.failure, 'team.failure'),
    teamId: optionalStringValue(raw.teamId, 'team.teamId'),
    updatedAt,
  });
}

/** Normalize a delivery block inside a user transcript item. */
export function normalizeDeliveryBlock(raw) {
  if (!isPlainObject(raw)) throw new TypeError('item.delivery must be an object');
  return compact({
    sentAt: raw.sentAt === undefined || raw.sentAt === null ? undefined : requireNumber(raw.sentAt, 'item.delivery.sentAt'),
    readAt: raw.readAt === undefined || raw.readAt === null ? undefined : requireNumber(raw.readAt, 'item.delivery.readAt'),
    failedAt: raw.failedAt === undefined || raw.failedAt === null ? undefined : requireNumber(raw.failedAt, 'item.delivery.failedAt'),
    error: optionalStringValue(raw.error, 'item.delivery.error'),
  });
}

/**
 * Normalize the optional turn-timing block carried on a user transcript item.
 * `status` follows the run status vocabulary; when omitted it is derived from
 * whether an end timestamp exists.
 */
export function normalizeTurnTiming(raw) {
  if (!isPlainObject(raw)) throw new TypeError('item.turn must be an object');
  const startedAt = requireNumber(raw.startedAt, 'item.turn.startedAt');
  const endedAt =
    raw.endedAt === undefined || raw.endedAt === null
      ? undefined
      : requireNumber(raw.endedAt, 'item.turn.endedAt');
  if (endedAt !== undefined && endedAt < startedAt) {
    throw new TypeError('item.turn.endedAt must not be before item.turn.startedAt');
  }
  const status = raw.status === undefined ? (endedAt !== undefined ? 'finished' : 'running') : raw.status;
  if (!TURN_STATUSES.includes(status)) {
    throw new TypeError(`item.turn.status must be one of: ${TURN_STATUSES.join(', ')}`);
  }
  return compact({ startedAt, endedAt, status });
}

/**
 * Normalize the additive `agentUpdate` payload carried by an `agentUpdate`
 * transcript item (protocol 1, additive, v1.3). `family`, `type` and `title`
 * are required host-provided values; every label, summary, status, actor,
 * team, task, member/task list, timing and grouping field is optional so a
 * host sends only what it knows. Unknown fields are ignored.
 */
export function normalizeAgentUpdate(raw) {
  if (!isPlainObject(raw)) throw new TypeError('item.agentUpdate must be an object');
  const optionalText = (value, name) => (value === undefined || value === null ? undefined : requireString(value, name));
  let actor;
  if (raw.actor !== undefined && raw.actor !== null) {
    if (!isPlainObject(raw.actor)) throw new TypeError('item.agentUpdate.actor must be an object');
    actor = compact({
      name: optionalStringValue(raw.actor.name, 'item.agentUpdate.actor.name'),
      sessionId: optionalStringValue(raw.actor.sessionId, 'item.agentUpdate.actor.sessionId'),
    });
    if (Object.keys(actor).length === 0) throw new TypeError('item.agentUpdate.actor needs a name or sessionId');
  }
  let team;
  if (raw.team !== undefined && raw.team !== null) {
    if (!isPlainObject(raw.team)) throw new TypeError('item.agentUpdate.team must be an object');
    team = compact({
      id: optionalStringValue(raw.team.id, 'item.agentUpdate.team.id'),
      name: optionalStringValue(raw.team.name, 'item.agentUpdate.team.name'),
    });
    if (Object.keys(team).length === 0) throw new TypeError('item.agentUpdate.team needs an id or name');
  }
  let task;
  if (raw.task !== undefined && raw.task !== null) {
    if (!isPlainObject(raw.task)) throw new TypeError('item.agentUpdate.task must be an object');
    task = compact({
      id: requireString(raw.task.id, 'item.agentUpdate.task.id'),
      attemptId: optionalStringValue(raw.task.attemptId, 'item.agentUpdate.task.attemptId'),
      status: optionalStringValue(raw.task.status, 'item.agentUpdate.task.status'),
    });
  }
  let members;
  if (raw.members !== undefined && raw.members !== null) {
    if (!Array.isArray(raw.members)) throw new TypeError('item.agentUpdate.members must be an array');
    members = raw.members.map((member, index) => {
      if (!isPlainObject(member)) throw new TypeError(`item.agentUpdate.members[${index}] must be an object`);
      return compact({
        id: optionalStringValue(member.id, `item.agentUpdate.members[${index}].id`),
        name: requireString(member.name, `item.agentUpdate.members[${index}].name`),
        role: optionalStringValue(member.role, `item.agentUpdate.members[${index}].role`),
        status: optionalStringValue(member.status, `item.agentUpdate.members[${index}].status`),
      });
    });
  }
  let tasks;
  if (raw.tasks !== undefined && raw.tasks !== null) {
    if (!Array.isArray(raw.tasks)) throw new TypeError('item.agentUpdate.tasks must be an array');
    tasks = raw.tasks.map((entry, index) => {
      if (!isPlainObject(entry)) throw new TypeError(`item.agentUpdate.tasks[${index}] must be an object`);
      return compact({
        id: requireString(entry.id, `item.agentUpdate.tasks[${index}].id`),
        subject: optionalStringValue(entry.subject, `item.agentUpdate.tasks[${index}].subject`),
        assignee: optionalStringValue(entry.assignee, `item.agentUpdate.tasks[${index}].assignee`),
        status: optionalStringValue(entry.status, `item.agentUpdate.tasks[${index}].status`),
      });
    });
  }
  const optionalNumber = (value, name) => {
    if (value === undefined || value === null) return undefined;
    if (typeof value !== 'number' || !Number.isFinite(value)) throw new TypeError(`${name} must be a finite number`);
    return value;
  };
  return compact({
    family: requireString(raw.family, 'item.agentUpdate.family'),
    type: requireString(raw.type, 'item.agentUpdate.type'),
    title: requireString(raw.title, 'item.agentUpdate.title'),
    label: optionalStringValue(raw.label, 'item.agentUpdate.label'),
    summary: optionalStringValue(raw.summary, 'item.agentUpdate.summary'),
    status: optionalText(raw.status, 'item.agentUpdate.status'),
    statusLabel: optionalText(raw.statusLabel, 'item.agentUpdate.statusLabel'),
    actor,
    team,
    task,
    members,
    tasks,
    turn: optionalNumber(raw.turn, 'item.agentUpdate.turn'),
    groupId: optionalStringValue(raw.groupId, 'item.agentUpdate.groupId'),
    order: optionalNumber(raw.order, 'item.agentUpdate.order'),
    startedAt: optionalNumber(raw.startedAt, 'item.agentUpdate.startedAt'),
  });
}

/** Normalize a transcript item (message, thinking, tool, notice, error or agentUpdate). */
export function normalizeTranscriptItem(raw) {
  if (!isPlainObject(raw)) throw new TypeError('transcript item must be an object');
  if (!ROLES.includes(raw.role)) throw new TypeError(`item.role must be one of: ${ROLES.join(', ')}`);
  if (!ITEM_KINDS.includes(raw.kind)) throw new TypeError(`item.kind must be one of: ${ITEM_KINDS.join(', ')}`);
  if (raw.status !== undefined && !ITEM_STATUSES.includes(raw.status)) {
    throw new TypeError(`item.status must be one of: ${ITEM_STATUSES.join(', ')}`);
  }
  let attachments;
  if (raw.attachments !== undefined) {
    if (!Array.isArray(raw.attachments)) throw new TypeError('item.attachments must be an array');
    attachments = raw.attachments.map(normalizeAttachment);
  }
  // Additive optional payload: an agent update is a `notice` item carrying
  // this object (section 8.9), so v1 clients that do not know it keep showing
  // the notice text.
  const agentUpdate =
    raw.agentUpdate === undefined || raw.agentUpdate === null ? undefined : normalizeAgentUpdate(raw.agentUpdate);
  return compact({
    id: requireString(raw.id, 'item.id'),
    role: raw.role,
    kind: raw.kind,
    text: typeof raw.text === 'string' ? raw.text : '',
    createdAt: requireNumber(raw.createdAt, 'item.createdAt'),
    updatedAt: raw.updatedAt === undefined || raw.updatedAt === null ? undefined : requireNumber(raw.updatedAt, 'item.updatedAt'),
    status: raw.status,
    runId: optionalStringValue(raw.runId, 'item.runId'),
    model: optionalStringValue(raw.model, 'item.model'),
    attachments,
    tool: raw.tool === undefined || raw.tool === null ? undefined : normalizeTool(raw.tool),
    delivery: raw.delivery === undefined || raw.delivery === null ? undefined : normalizeDeliveryBlock(raw.delivery),
    turn: raw.turn === undefined || raw.turn === null ? undefined : normalizeTurnTiming(raw.turn),
    editOf: optionalStringValue(raw.editOf, 'item.editOf'),
    retryOf: optionalStringValue(raw.retryOf, 'item.retryOf'),
    agentUpdate,
    meta: isPlainObject(raw.meta) ? raw.meta : undefined,
  });
}

function normalizeQuestions(raw) {
  if (!Array.isArray(raw)) throw new TypeError('interaction.questions must be an array');
  return raw.map((question, index) => {
    const name = `interaction.questions[${index}]`;
    if (!isPlainObject(question)) throw new TypeError(`${name} must be an object`);
    if (!QUESTION_KINDS.includes(question.kind)) {
      throw new TypeError(`${name}.kind must be one of: ${QUESTION_KINDS.join(', ')}`);
    }
    let options;
    if (question.kind === 'confirm' || question.kind === 'choice') {
      if (question.options === undefined || question.options === null) {
        if (question.kind !== 'confirm') throw new TypeError(`${name}.options is required for choice questions`);
        options = [
          { id: 'yes', label: 'Yes' },
          { id: 'no', label: 'No' },
        ];
      } else {
        options = normalizeOptions(question.options, `${name}.options`);
        if (options.length < 2) throw new TypeError(`${name}.options must contain at least two options`);
      }
    } else if (question.options !== undefined) {
      options = normalizeOptions(question.options, `${name}.options`);
    }
    const allowCustom = question.allowCustom === true ? true : undefined;
    const multiSelect = question.multiSelect === true ? true : undefined;
    if ((allowCustom || multiSelect) && question.kind !== 'choice') {
      throw new TypeError(`${name}.allowCustom and multiSelect are only valid for choice questions`);
    }
    return compact({
      id: requireString(question.id, `${name}.id`),
      prompt: requireString(question.prompt, `${name}.prompt`, { allowEmpty: true }),
      kind: question.kind,
      options,
      required: typeof question.required === 'boolean' ? question.required : undefined,
      allowEmpty: question.allowEmpty === true ? true : undefined,
      allowCustom,
      multiSelect,
      defaultValue: optionalStringValue(question.defaultValue, `${name}.defaultValue`),
    });
  });
}

/** Normalize an approval/question interaction object. */
export function normalizeInteraction(raw) {
  if (!isPlainObject(raw)) throw new TypeError('interaction must be an object');
  if (!INTERACTION_KINDS.includes(raw.kind)) {
    throw new TypeError(`interaction.kind must be one of: ${INTERACTION_KINDS.join(', ')}`);
  }
  const status = raw.status === undefined ? 'pending' : raw.status;
  if (!INTERACTION_STATUSES.includes(status)) {
    throw new TypeError(`interaction.status must be one of: ${INTERACTION_STATUSES.join(', ')}`);
  }
  let options;
  if (raw.kind === 'confirm' || raw.kind === 'choice') {
    if (raw.options === undefined || raw.options === null) {
      if (raw.kind !== 'confirm') throw new TypeError('interaction.options is required for choice interactions');
      options = [
        { id: 'yes', label: 'Yes' },
        { id: 'no', label: 'No' },
      ];
    } else {
      options = normalizeOptions(raw.options, 'interaction.options');
      if (options.length < 2) throw new TypeError('interaction.options must contain at least two options');
    }
  } else if (raw.options !== undefined) {
    options = normalizeOptions(raw.options, 'interaction.options');
  }
  const allowCustom = raw.allowCustom === true ? true : undefined;
  const multiSelect = raw.multiSelect === true ? true : undefined;
  if ((allowCustom || multiSelect) && raw.kind !== 'choice') {
    throw new TypeError('interaction.allowCustom and multiSelect are only valid for choice interactions');
  }
  let questions;
  if (raw.kind === 'questions') {
    questions = normalizeQuestions(raw.questions);
    if (questions.length === 0) throw new TypeError('interaction.questions must contain at least one question');
  }
  let resolution;
  if (raw.resolution !== undefined && raw.resolution !== null) {
    if (!isPlainObject(raw.resolution)) throw new TypeError('interaction.resolution must be an object');
    const resolutionStatus = raw.resolution.status;
    if (!['answered', 'expired', 'cancelled'].includes(resolutionStatus)) {
      throw new TypeError('interaction.resolution.status must be answered, expired or cancelled');
    }
    resolution = compact({
      status: resolutionStatus,
      answer: raw.resolution.answer === undefined || raw.resolution.answer === null ? undefined : raw.resolution.answer,
      answeredAt: raw.resolution.answeredAt === undefined || raw.resolution.answeredAt === null ? undefined : requireNumber(raw.resolution.answeredAt, 'interaction.resolution.answeredAt'),
      answeredBy: optionalStringValue(raw.resolution.answeredBy, 'interaction.resolution.answeredBy'),
    });
  }
  return compact({
    id: requireString(raw.id, 'interaction.id'),
    kind: raw.kind,
    title: optionalStringValue(raw.title, 'interaction.title'),
    prompt: typeof raw.prompt === 'string' ? raw.prompt : '',
    detail: optionalStringValue(raw.detail, 'interaction.detail'),
    // Additive v1.5.2: format of `detail`; only "markdown" is defined, absent or
    // unknown means plain text so old clients keep rendering it unchanged.
    detailFormat: optionalStringValue(raw.detailFormat, 'interaction.detailFormat'),
    options,
    questions,
    defaultValue: optionalStringValue(raw.defaultValue, 'interaction.defaultValue'),
    allowEmpty: raw.allowEmpty === true ? true : undefined,
    allowCustom,
    multiSelect,
    createdAt: requireNumber(raw.createdAt, 'interaction.createdAt'),
    expiresAt: raw.expiresAt === undefined || raw.expiresAt === null ? undefined : requireNumber(raw.expiresAt, 'interaction.expiresAt'),
    status,
    resolution,
  });
}

/**
 * Validate a client answer against an interaction definition.
 * Hosts MUST call this before accepting an answer so option ids, required
 * questions and empty-text rules stay consistent across adapters.
 *
 * @param {object} interaction normalized or raw interaction
 * @param {object} rawAnswer answer from interactions.answer params
 * @returns {object} normalized answer
 */
export function validateInteractionAnswer(interaction, rawAnswer) {
  const normalized = normalizeInteraction(interaction);
  const answer = normalizeAnswerShape(rawAnswer);
  const bad = (message) => {
    throw new HostError('bad-request', message);
  };
  const validateChoice = (options, value, label, { allowCustom = false, multiSelect = false, allowEmpty = false } = {}) => {
    if (value.text !== undefined) bad(`${label}.text is only valid for text/editor questions`);
    const optionIds = options.map((option) => option.id);
    const checkOptionId = (id, field = 'optionId') => {
      if (!optionIds.includes(id)) bad(`${label}.${field} must be one of: ${optionIds.join(', ')}`);
      return id;
    };
    const custom = value.custom;
    if (custom !== undefined && allowCustom !== true) {
      bad(`${label}.custom is not allowed for this question`);
    }
    if (multiSelect === true) {
      if (value.optionId !== undefined && value.selected !== undefined) {
        bad(`${label} must not combine optionId and selected for a multi-select question`);
      }
      let selected;
      if (value.selected !== undefined) {
        selected = [];
        const seen = new Set();
        for (const id of value.selected) {
          if (seen.has(id)) bad(`${label}.selected must not contain duplicate option ids`);
          seen.add(id);
          selected.push(checkOptionId(id, 'selected'));
        }
      } else if (value.optionId !== undefined) {
        selected = [checkOptionId(value.optionId, 'optionId')];
      } else {
        selected = [];
      }
      if (selected.length === 0 && custom === undefined && allowEmpty !== true) {
        bad(`${label} requires selected options or custom`);
      }
      return custom === undefined ? { selected } : { selected, custom };
    }

    // Single-select (also confirm): a non-empty custom answer wins and drops
    // any selected option, matching DSH web's custom row semantics.
    if (value.selected !== undefined) {
      if (value.selected.length > 0) {
        bad(`${label}.selected is only for multiSelect choice questions; use optionId`);
      }
      if (value.optionId !== undefined) bad(`${label} must not combine optionId and selected`);
    }
    if (custom !== undefined) return { custom };
    if (value.optionId !== undefined) {
      checkOptionId(value.optionId, 'optionId');
      return { optionId: value.optionId };
    }
    if (allowEmpty === true) return { selected: [] };
    bad(`${label} requires optionId or custom`);
  };
  const validateText = (allowEmpty, value, label) => {
    if (typeof value.text !== 'string') bad(`${label} requires text`);
    if (allowEmpty !== true && value.text.trim().length === 0) bad(`${label}.text must not be empty`);
    return { text: value.text };
  };

  if (normalized.kind === 'confirm') {
    return validateChoice(normalized.options, answer, 'answer');
  }
  if (normalized.kind === 'choice') {
    return validateChoice(normalized.options, answer, 'answer', {
      allowCustom: normalized.allowCustom === true,
      multiSelect: normalized.multiSelect === true,
      allowEmpty: normalized.allowEmpty === true,
    });
  }
  if (normalized.kind === 'text' || normalized.kind === 'editor') {
    return validateText(normalized.allowEmpty, answer, 'answer');
  }

  // questions batch
  if (!Array.isArray(answer.answers)) bad('answer.answers must be an array for a questions interaction');
  const byQuestion = new Map();
  for (const entry of answer.answers) {
    const question = normalized.questions.find((candidate) => candidate.id === entry.questionId);
    if (!question) bad(`answer refers to unknown questionId ${entry.questionId}`);
    if (byQuestion.has(entry.questionId)) bad(`duplicate answer for question ${entry.questionId}`);
    const label = `answer for question ${entry.questionId}`;
    if (question.kind === 'confirm') {
      byQuestion.set(entry.questionId, { questionId: entry.questionId, ...validateChoice(question.options, entry, label) });
    } else if (question.kind === 'choice') {
      byQuestion.set(entry.questionId, {
        questionId: entry.questionId,
        ...validateChoice(question.options, entry, label, {
          allowCustom: question.allowCustom === true,
          multiSelect: question.multiSelect === true,
          allowEmpty: question.allowEmpty === true,
        }),
      });
    } else {
      byQuestion.set(entry.questionId, { questionId: entry.questionId, ...validateText(question.allowEmpty, entry, label) });
    }
  }
  const answers = [];
  for (const question of normalized.questions) {
    const given = byQuestion.get(question.id);
    if (!given) {
      if (question.required !== false) bad(`question ${question.id} requires an answer`);
      continue;
    }
    answers.push(given);
  }
  if (answers.length === 0) bad('answer.answers must answer at least one question');
  return { answers };
}

/**
 * Validate an event before publishing it to subscribers.
 * `session` events are server managed and use broadcastSession instead.
 *
 * @param {object} event
 */
export function validatePublishableEvent(event) {
  if (!isPlainObject(event)) throw new TypeError('event must be an object');
  if (!PUBLISHABLE_EVENT_TYPES.includes(event.type)) {
    throw new TypeError(`event.type must be one of: ${PUBLISHABLE_EVENT_TYPES.join(', ')}`);
  }
  switch (event.type) {
    case 'transcript':
      if (!Array.isArray(event.items)) throw new TypeError('transcript event needs an items array');
      break;
    case 'assistant':
    case 'thinking':
    case 'tool':
      if (typeof event.itemId !== 'string' || event.itemId.length === 0) throw new TypeError(`${event.type} event needs itemId`);
      if (!isPlainObject(event.item)) throw new TypeError(`${event.type} event needs an item object`);
      if (typeof event.delta !== 'string') throw new TypeError(`${event.type} event needs a string delta`);
      if (typeof event.done !== 'boolean') throw new TypeError(`${event.type} event needs a boolean done`);
      break;
    case 'run':
      if (typeof event.runId !== 'string' || event.runId.length === 0) throw new TypeError('run event needs runId');
      if (!['started', ...TERMINAL_RUN_STATUSES].includes(event.status)) {
        throw new TypeError(`run event status must be one of: started, ${TERMINAL_RUN_STATUSES.join(', ')}`);
      }
      break;
    case 'delivery':
      if (typeof event.itemId !== 'string' || event.itemId.length === 0) throw new TypeError('delivery event needs itemId');
      if (!DELIVERY_PHASES.includes(event.phase)) {
        throw new TypeError(`delivery event phase must be one of: ${DELIVERY_PHASES.join(', ')}`);
      }
      break;
    case 'interaction':
      if (!['requested', 'resolved'].includes(event.action)) {
        throw new TypeError('interaction event action must be requested or resolved');
      }
      if (!isPlainObject(event.interaction) || typeof event.interaction.id !== 'string') {
        throw new TypeError('interaction event needs an interaction object with an id');
      }
      break;
    case 'team':
      if (!isPlainObject(event.team)) throw new TypeError('team event needs a team object');
      normalizeTeamState(event.team);
      break;
    default:
      break;
  }
  return event;
}

/** True when an event should wake connections that subscribed with alerts.watch. */
export function isAlertEvent(event) {
  if (event.type === 'interaction') return true;
  if (event.type === 'run') return TERMINAL_RUN_STATUSES.includes(event.status);
  return false;
}

/** Event types a host may publish through host.publish(). */
export const HOST_PUBLISHABLE_TYPES = PUBLISHABLE_EVENT_TYPES;

// Re-export for adapters that only import models.js.
export { EVENT_TYPES };
