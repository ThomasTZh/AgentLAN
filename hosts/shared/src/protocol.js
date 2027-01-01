/**
 * AgentLAN host protocol v1: constants, message envelopes, capability flags,
 * error codes and parameter validation shared by every harness host.
 *
 * The normative description of the wire contract lives in
 * docs/host-protocol.md. This module is the executable form of that contract.
 */

/** Protocol version advertised in mDNS TXT, /info, hello and pairing URIs. */
export const PROTOCOL_VERSION = 1;

/** Prefix for every HTTP and WebSocket endpoint. */
export const API_PREFIX = '/agentlan/v1';

/** HTTP and WebSocket endpoint paths. */
export const PATHS = Object.freeze({
  info: '/agentlan/v1/info',
  login: '/agentlan/v1/login',
  logout: '/agentlan/v1/logout',
  upload: '/agentlan/v1/upload',
  download: '/agentlan/v1/download',
  ws: '/agentlan/v1/ws',
});

/** Session cookie name used by the login endpoint and the WebSocket upgrade. */
export const SESSION_COOKIE = 'agentlan_session';

/** URI scheme and version of the pairing QR payload. */
export const PAIRING_URI_SCHEME = 'agentlan';
export const PAIRING_URI_VERSION = 1;

/** mDNS service type, full service name and the required TXT keys. */
export const MDNS_SERVICE_TYPE = '_agentlan._tcp';
export const MDNS_SERVICE_NAME = '_agentlan._tcp.local';
export const MDNS_TXT_KEYS = Object.freeze(['version', 'harness', 'name']);

/** Harness identifiers known to v1 clients. Other identifiers are valid on the wire. */
export const KNOWN_HARNESSES = Object.freeze(['dsh', 'pi']);

/** Default host ports for the v1 harnesses. */
export const DEFAULT_PORTS = Object.freeze({ dsh: 3083, pi: 7691 });

/** The only error codes a v1 host may emit. */
export const ERROR_CODES = Object.freeze([
  'unauthorized',
  'not-supported',
  'not-found',
  'busy',
  'bad-request',
  'interaction-closed',
  'workspace-invalid',
  'upload-failed',
]);

/** Default HTTP status for each error code; hosts may override (for example 413 for upload-failed). */
export const ERROR_HTTP_STATUS = Object.freeze({
  unauthorized: 401,
  'not-supported': 403,
  'not-found': 404,
  busy: 409,
  'bad-request': 400,
  'interaction-closed': 409,
  'workspace-invalid': 400,
  'upload-failed': 400,
});

/** Event message types a host can publish (session events plus the connection-wide catalog event). */
export const EVENT_TYPES = Object.freeze([
  'session',
  'transcript',
  'assistant',
  'thinking',
  'tool',
  'run',
  'delivery',
  'interaction',
  'team',
  'catalog',
]);

/** Event types a host adapter may publish with host.publish(). `session` is server managed. */
export const PUBLISHABLE_EVENT_TYPES = Object.freeze([
  'transcript',
  'assistant',
  'thinking',
  'tool',
  'run',
  'delivery',
  'interaction',
  'team',
]);

/** Run statuses that count as finished and wake alert subscribers. */
export const TERMINAL_RUN_STATUSES = Object.freeze(['finished', 'stopped', 'error']);

/** Interaction kinds. */
export const INTERACTION_KINDS = Object.freeze(['confirm', 'choice', 'text', 'editor', 'questions']);

/** Delivery phases emitted by hosts that advertise `deliveryTicks`. */
export const DELIVERY_PHASES = Object.freeze(['sent', 'read', 'failed']);

/** Session list filters. */
export const SESSION_FILTERS = Object.freeze(['all', 'active', 'archived', 'pinned']);

/** Upload kinds. */
export const UPLOAD_KINDS = Object.freeze(['image', 'file']);

/** Capability flags, all booleans, all present in every capabilities object. */
export const CAPABILITY_KEYS = Object.freeze([
  'rename',
  'delete',
  'pin',
  'archive',
  'search',
  'create',
  'browse',
  'modelPicker',
  'thinkingPicker',
  'images',
  'files',
  'editMessage',
  'retryMessage',
  'stop',
  'interactions',
  'alerts',
  'deliveryTicks',
  'liveFollow',
  'sandboxPolicy',
  'agentUpdates',
  'fileDownload',
  'questionCustomAnswers',
  'autocomplete',
  'hostCommands',
  'agentTeams',
  'queue',
  'steer',
]);

/** Human labels used in "Not supported yet" messages. */
export const CAPABILITY_LABELS = Object.freeze({
  rename: 'renaming chats',
  delete: 'deleting chats',
  pin: 'pinning chats',
  archive: 'archiving chats',
  search: 'searching chats',
  create: 'creating chats',
  browse: 'browsing computer folders',
  modelPicker: 'model selection',
  thinkingPicker: 'thinking selection',
  images: 'image attachments',
  files: 'file attachments',
  editMessage: 'editing messages',
  retryMessage: 'retrying messages',
  stop: 'stopping a run',
  interactions: 'approvals and questions',
  alerts: 'alert subscriptions',
  deliveryTicks: 'delivery ticks',
  liveFollow: 'live session following',
  sandboxPolicy: 'sandbox policy',
  agentUpdates: 'agent updates',
  fileDownload: 'downloading host files',
  questionCustomAnswers: 'custom question answers',
  autocomplete: 'skill and tool autocomplete',
  hostCommands: 'host commands',
  agentTeams: 'Agent Teams',
  queue: 'queueing messages',
  steer: 'steering the running reply',
});

/** Commands accepted in a `command` message, in protocol documentation order. */
export const COMMAND_NAMES = Object.freeze([
  'sessions.list',
  'sessions.search',
  'sessions.create',
  'sessions.open',
  'sessions.rename',
  'sessions.delete',
  'sessions.archive',
  'sessions.pin',
  'session.prompt',
  'session.stop',
  'session.setModel',
  'session.setThinking',
  'session.autocomplete',
  'workspace.list',
  'workspace.browse',
  'interactions.answer',
  'alerts.watch',
  'session.command',
]);

/** Adapter method name for each command. `alerts.watch` is handled by the shared server. */
export const COMMAND_METHODS = Object.freeze({
  'sessions.list': 'sessionsList',
  'sessions.search': 'sessionsSearch',
  'sessions.create': 'sessionsCreate',
  'sessions.open': 'sessionsOpen',
  'sessions.rename': 'sessionsRename',
  'sessions.delete': 'sessionsDelete',
  'sessions.archive': 'sessionsArchive',
  'sessions.pin': 'sessionsPin',
  'session.prompt': 'sessionPrompt',
  'session.stop': 'sessionStop',
  'session.setModel': 'sessionSetModel',
  'session.setThinking': 'sessionSetThinking',
  'session.autocomplete': 'sessionAutocomplete',
  'workspace.list': 'workspaceList',
  'workspace.browse': 'workspaceBrowse',
  'interactions.answer': 'interactionsAnswer',
  'alerts.watch': 'alertsWatch',
  'session.command': 'sessionCommand',
});

/** Capability required by each command; null means the command is always available. */
export const COMMAND_CAPABILITIES = Object.freeze({
  'sessions.list': null,
  'sessions.search': 'search',
  'sessions.create': 'create',
  'sessions.open': null,
  'sessions.rename': 'rename',
  'sessions.delete': 'delete',
  'sessions.archive': 'archive',
  'sessions.pin': 'pin',
  'session.prompt': null,
  'session.stop': 'stop',
  'session.setModel': 'modelPicker',
  'session.setThinking': 'thinkingPicker',
  'session.autocomplete': 'autocomplete',
  'workspace.list': null,
  'workspace.browse': 'browse',
  'interactions.answer': 'interactions',
  'alerts.watch': 'alerts',
  'session.command': 'hostCommands',
});

/** Error raised by hosts and the shared server; always carries a protocol error code. */
export class HostError extends Error {
  /**
   * @param {string} code one of ERROR_CODES
   * @param {string} message human readable text shown to the user when useful
   * @param {unknown} [data] optional structured details
   */
  constructor(code, message, data) {
    if (!ERROR_CODES.includes(code)) {
      throw new TypeError(`Unknown AgentLAN error code: ${code}`);
    }
    super(message);
    this.name = 'HostError';
    this.code = code;
    if (data !== undefined) this.data = data;
  }

  toJSON() {
    const payload = { code: this.code, message: this.message };
    if (this.data !== undefined) payload.data = this.data;
    return payload;
  }
}

/** Build a "Not supported yet" error for a disabled capability. */
export function notSupportedError(capability) {
  const label = CAPABILITY_LABELS[capability] ?? String(capability);
  return new HostError('not-supported', `Not supported yet: ${label}.`);
}

/** Return a plain object describing the error code/message/data triple. */
export function errorPayload(code, message, data) {
  const payload = { code, message };
  if (data !== undefined) payload.data = data;
  return payload;
}

/** True for JSON-style plain objects (null prototype allowed). */
export function isPlainObject(value) {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) return false;
  const proto = Object.getPrototypeOf(value);
  return proto === Object.prototype || proto === null;
}

/** Normalize a capabilities input to the complete set of known flags. Unknown keys are ignored. */
export function normalizeCapabilities(input) {
  const source = isPlainObject(input) ? input : {};
  const out = {};
  for (const key of CAPABILITY_KEYS) out[key] = source[key] === true;
  return out;
}

function bad(message) {
  throw new HostError('bad-request', message);
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

function asParams(raw, command) {
  if (raw === undefined || raw === null) return {};
  if (!isPlainObject(raw)) bad(`params for ${command} must be an object`);
  return raw;
}

function normalizeString(value, name, { minLength = 1, maxLength = 65536, trim = false, pattern } = {}) {
  if (typeof value !== 'string') bad(`${name} must be a string`);
  const candidate = trim ? value.trim() : value;
  if (candidate.length < minLength) {
    bad(minLength <= 1 ? `${name} must not be empty` : `${name} must be at least ${minLength} characters long`);
  }
  if (candidate.length > maxLength) bad(`${name} must be at most ${maxLength} characters long`);
  if (pattern && !pattern.test(candidate)) bad(`${name} has an invalid format`);
  return candidate;
}

function optionalString(value, name, options) {
  if (value === undefined || value === null) return undefined;
  return normalizeString(value, name, options);
}

function normalizeStringList(value, name, { maxItems = 256, maxLength = 512 } = {}) {
  if (!Array.isArray(value)) bad(`${name} must be an array`);
  if (value.length > maxItems) bad(`${name} must contain at most ${maxItems} entries`);
  return value.map((item, index) => normalizeString(item, `${name}[${index}]`, { maxLength }));
}

function normalizeBoolean(value, name) {
  if (typeof value !== 'boolean') bad(`${name} must be true or false`);
  return value;
}

function normalizeInteger(value, name, min, max) {
  if (typeof value !== 'number' || !Number.isInteger(value)) bad(`${name} must be an integer`);
  if (value < min || value > max) bad(`${name} must be between ${min} and ${max}`);
  return value;
}

function optionalInteger(value, name, min, max) {
  if (value === undefined || value === null) return undefined;
  return normalizeInteger(value, name, min, max);
}

/** Validate and normalize `sessions.list` params. */
export function validateSessionsListParams(raw) {
  const p = asParams(raw, 'sessions.list');
  const filter = p.filter === undefined || p.filter === null ? 'active' : p.filter;
  if (!SESSION_FILTERS.includes(filter)) bad(`params.filter must be one of: ${SESSION_FILTERS.join(', ')}`);
  const limit = optionalInteger(p.limit, 'params.limit', 1, 500);
  const cursor = optionalString(p.cursor, 'params.cursor', { maxLength: 512 });
  return compact({ filter, limit, cursor });
}

/** Validate and normalize `sessions.search` params. */
export function validateSessionsSearchParams(raw) {
  const p = asParams(raw, 'sessions.search');
  const query = normalizeString(p.query, 'params.query', { maxLength: 512, trim: true });
  const limit = optionalInteger(p.limit, 'params.limit', 1, 100);
  return compact({ query, limit });
}

/** Validate and normalize `sessions.create` params. */
export function validateSessionsCreateParams(raw) {
  const p = asParams(raw, 'sessions.create');
  const workspaceId = normalizeString(p.workspaceId, 'params.workspaceId', { maxLength: 4096 });
  const title = optionalString(p.title, 'params.title', { maxLength: 512, trim: true });
  const model = optionalString(p.model, 'params.model', { maxLength: 256 });
  const thinking = optionalString(p.thinking, 'params.thinking', { maxLength: 128 });
  return compact({ workspaceId, title, model, thinking });
}

/** Validate and normalize `sessions.open` params. */
export function validateSessionsOpenParams(raw) {
  const p = asParams(raw, 'sessions.open');
  return { sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }) };
}

/** Validate and normalize `sessions.rename` params. */
export function validateSessionsRenameParams(raw) {
  const p = asParams(raw, 'sessions.rename');
  return {
    sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }),
    title: normalizeString(p.title, 'params.title', { maxLength: 512, trim: true }),
  };
}

/** Validate and normalize `sessions.delete` params. */
export function validateSessionsDeleteParams(raw) {
  const p = asParams(raw, 'sessions.delete');
  return { sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }) };
}

/** Validate and normalize `sessions.archive` params. */
export function validateSessionsArchiveParams(raw) {
  const p = asParams(raw, 'sessions.archive');
  return {
    sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }),
    archived: normalizeBoolean(p.archived, 'params.archived'),
  };
}

/** Validate and normalize `sessions.pin` params. */
export function validateSessionsPinParams(raw) {
  const p = asParams(raw, 'sessions.pin');
  return {
    sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }),
    pinned: normalizeBoolean(p.pinned, 'params.pinned'),
  };
}

/**
 * Validate and normalize `session.prompt` params, including edit/retry and
 * v1.6.1 queue/steer delivery capability gates.
 */
export function validateSessionPromptParams(raw, capabilities) {
  const caps = normalizeCapabilities(capabilities);
  const p = asParams(raw, 'session.prompt');
  const sessionId = normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 });

  const textRaw = p.text === undefined || p.text === null ? '' : p.text;
  const text = normalizeString(textRaw, 'params.text', { minLength: 0, maxLength: 200000 });

  const attachmentsRaw = p.attachments === undefined || p.attachments === null ? [] : p.attachments;
  if (!Array.isArray(attachmentsRaw)) bad('params.attachments must be an array');
  if (attachmentsRaw.length > 8) bad('params.attachments must contain at most 8 entries');
  const attachments = attachmentsRaw.map((entry, index) => {
    if (!isPlainObject(entry)) bad(`params.attachments[${index}] must be an object`);
    return { uploadId: normalizeString(entry.uploadId, `params.attachments[${index}].uploadId`, { maxLength: 256 }) };
  });

  const editOf = optionalString(p.editOf, 'params.editOf', { maxLength: 512 });
  const retryOf = optionalString(p.retryOf, 'params.retryOf', { maxLength: 512 });
  if (editOf !== undefined && retryOf !== undefined) bad('params.editOf and params.retryOf are mutually exclusive');

  // Additive v1.6.1 follow-up delivery. Omitted keeps the v1 behavior.
  const delivery = p.delivery;
  if (delivery !== undefined && delivery !== 'queue' && delivery !== 'steer') {
    bad('params.delivery must be "queue" or "steer"');
  }
  if (delivery !== undefined && (editOf !== undefined || retryOf !== undefined)) {
    bad('params.delivery is not allowed together with params.editOf or params.retryOf');
  }

  if (editOf !== undefined && !caps.editMessage) throw notSupportedError('editMessage');
  if (retryOf !== undefined && !caps.retryMessage) throw notSupportedError('retryMessage');
  if (delivery === 'queue' && !caps.queue) throw notSupportedError('queue');
  if (delivery === 'steer' && !caps.steer) throw notSupportedError('steer');

  if (retryOf !== undefined) {
    if (text.trim().length > 0 || attachments.length > 0) {
      bad('params.text and params.attachments are not allowed together with params.retryOf');
    }
  } else if (text.trim().length === 0 && attachments.length === 0) {
    bad('params.text or params.attachments is required');
  }

  return compact({ sessionId, text, attachments, editOf, retryOf, delivery });
}

/** Validate and normalize `session.stop` params. */
export function validateSessionStopParams(raw) {
  const p = asParams(raw, 'session.stop');
  return { sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }) };
}

/** Validate and normalize `session.setModel` params. */
export function validateSessionSetModelParams(raw) {
  const p = asParams(raw, 'session.setModel');
  return {
    sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }),
    model: normalizeString(p.model, 'params.model', { maxLength: 256 }),
  };
}

/** Validate and normalize `session.setThinking` params. */
export function validateSessionSetThinkingParams(raw) {
  const p = asParams(raw, 'session.setThinking');
  return {
    sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }),
    thinking: normalizeString(p.thinking, 'params.thinking', { maxLength: 128 }),
  };
}

/**
 * Validate and normalize `session.autocomplete` params.
 * `query` is the raw text typed after the `/` trigger (no leading slash);
 * an omitted or empty query asks for the full catalog. Hosts treat a query
 * containing whitespace as no match, mirroring both harness input surfaces.
 */
export function validateSessionAutocompleteParams(raw) {
  const p = asParams(raw, 'session.autocomplete');
  const sessionId = normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 });
  const query = optionalString(p.query, 'params.query', { minLength: 0, maxLength: 256 });
  // Additive v1.5.2: catalogs to include in addition to the v1.5.1 prompt-capable
  // list. `"commands"` is the only recognized value; unknown values are accepted
  // and ignored so future values stay backward compatible.
  const include =
    p.include === undefined || p.include === null
      ? undefined
      : normalizeStringList(p.include, 'params.include', { maxItems: 8, maxLength: 64 });
  return compact({ sessionId, query, include });
}

/**
 * Validate and normalize `session.command` params.
 * `line` is the complete slash-command line the user typed; hosts trim it and
 * decide whether it names an executable host command. `attachments` uses the
 * same upload reference shape as `session.prompt`.
 */
export function validateSessionCommandParams(raw) {
  const p = asParams(raw, 'session.command');
  const sessionId = normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 });
  const line = normalizeString(p.line, 'params.line', { maxLength: 200000 });
  const attachmentsRaw = p.attachments === undefined || p.attachments === null ? [] : p.attachments;
  if (!Array.isArray(attachmentsRaw)) bad('params.attachments must be an array');
  if (attachmentsRaw.length > 8) bad('params.attachments must contain at most 8 entries');
  const attachments = attachmentsRaw.map((entry, index) => {
    if (!isPlainObject(entry)) bad(`params.attachments[${index}] must be an object`);
    return { uploadId: normalizeString(entry.uploadId, `params.attachments[${index}].uploadId`, { maxLength: 256 }) };
  });
  return { sessionId, line, attachments };
}

/** Validate and normalize `workspace.list` params. */
export function validateWorkspaceListParams(raw) {
  asParams(raw, 'workspace.list');
  return {};
}

/** Validate and normalize `workspace.browse` params. */
export function validateWorkspaceBrowseParams(raw) {
  const p = asParams(raw, 'workspace.browse');
  const path = optionalString(p.path, 'params.path', { maxLength: 4096 });
  return compact({ path });
}

/** Validate the generic shape of an interaction answer. Kind-specific checks use validateInteractionAnswer. */
export function normalizeAnswerShape(raw) {
  if (!isPlainObject(raw)) bad('params.answer must be an object');
  const answer = {};
  if (raw.optionId !== undefined && raw.optionId !== null) {
    answer.optionId = normalizeString(raw.optionId, 'params.answer.optionId', { maxLength: 512 });
  }
  if (raw.text !== undefined && raw.text !== null) {
    answer.text = normalizeString(raw.text, 'params.answer.text', { minLength: 0, maxLength: 65536 });
  }
  if (raw.selected !== undefined && raw.selected !== null) {
    answer.selected = normalizeStringList(raw.selected, 'params.answer.selected');
  }
  if (raw.custom !== undefined && raw.custom !== null) {
    const custom = normalizeString(raw.custom, 'params.answer.custom', { minLength: 0, maxLength: 65536, trim: true });
    if (custom.length > 0) answer.custom = custom;
  }
  if (raw.answers !== undefined && raw.answers !== null) {
    if (!Array.isArray(raw.answers)) bad('params.answer.answers must be an array');
    if (raw.answers.length < 1 || raw.answers.length > 64) bad('params.answer.answers must contain 1-64 entries');
    answer.answers = raw.answers.map((item, index) => {
      const name = `params.answer.answers[${index}]`;
      if (!isPlainObject(item)) bad(`${name} must be an object`);
      const entry = { questionId: normalizeString(item.questionId, `${name}.questionId`, { maxLength: 256 }) };
      if (item.optionId !== undefined && item.optionId !== null) {
        entry.optionId = normalizeString(item.optionId, `${name}.optionId`, { maxLength: 512 });
      }
      if (item.text !== undefined && item.text !== null) {
        entry.text = normalizeString(item.text, `${name}.text`, { minLength: 0, maxLength: 65536 });
      }
      if (item.selected !== undefined && item.selected !== null) {
        entry.selected = normalizeStringList(item.selected, `${name}.selected`);
      }
      if (item.custom !== undefined && item.custom !== null) {
        const custom = normalizeString(item.custom, `${name}.custom`, { minLength: 0, maxLength: 65536, trim: true });
        if (custom.length > 0) entry.custom = custom;
      }
      if (entry.optionId === undefined && entry.text === undefined && entry.selected === undefined && entry.custom === undefined) {
        bad(`${name} needs optionId, text, selected or custom`);
      }
      return entry;
    });
  }
  if (Object.keys(answer).length === 0) {
    bad('params.answer must contain optionId, text, selected, custom or answers');
  }
  return answer;
}

/** Validate and normalize `interactions.answer` params. */
export function validateInteractionsAnswerParams(raw) {
  const p = asParams(raw, 'interactions.answer');
  return {
    sessionId: normalizeString(p.sessionId, 'params.sessionId', { maxLength: 512 }),
    interactionId: normalizeString(p.interactionId, 'params.interactionId', { maxLength: 512 }),
    answer: normalizeAnswerShape(p.answer),
  };
}

/** Validate and normalize `alerts.watch` params. `enabled` defaults to true. */
export function validateAlertsWatchParams(raw) {
  const p = asParams(raw, 'alerts.watch');
  const enabled = p.enabled === undefined || p.enabled === null ? true : normalizeBoolean(p.enabled, 'params.enabled');
  return { enabled };
}

/**
 * Validate a command name and its params.
 * Capability gates run before parameter validation so disabled features always report not-supported.
 *
 * @param {string} command
 * @param {unknown} rawParams
 * @param {object} capabilities raw or normalized capabilities
 * @returns {object} normalized params for the adapter
 */
export function validateCommandParams(command, rawParams, capabilities) {
  const caps = normalizeCapabilities(capabilities);
  if (typeof command !== 'string' || !COMMAND_NAMES.includes(command)) {
    throw new HostError('bad-request', `Unknown command: ${String(command)}`);
  }
  const required = COMMAND_CAPABILITIES[command];
  if (required !== null && !caps[required]) throw notSupportedError(required);

  switch (command) {
    case 'sessions.list':
      return validateSessionsListParams(rawParams);
    case 'sessions.search':
      return validateSessionsSearchParams(rawParams);
    case 'sessions.create':
      return validateSessionsCreateParams(rawParams);
    case 'sessions.open':
      return validateSessionsOpenParams(rawParams);
    case 'sessions.rename':
      return validateSessionsRenameParams(rawParams);
    case 'sessions.delete':
      return validateSessionsDeleteParams(rawParams);
    case 'sessions.archive':
      return validateSessionsArchiveParams(rawParams);
    case 'sessions.pin':
      return validateSessionsPinParams(rawParams);
    case 'session.prompt':
      return validateSessionPromptParams(rawParams, caps);
    case 'session.stop':
      return validateSessionStopParams(rawParams);
    case 'session.setModel':
      return validateSessionSetModelParams(rawParams);
    case 'session.setThinking':
      return validateSessionSetThinkingParams(rawParams);
    case 'session.autocomplete':
      return validateSessionAutocompleteParams(rawParams);
    case 'workspace.list':
      return validateWorkspaceListParams(rawParams);
    case 'workspace.browse':
      return validateWorkspaceBrowseParams(rawParams);
    case 'interactions.answer':
      return validateInteractionsAnswerParams(rawParams);
    case 'alerts.watch':
      return validateAlertsWatchParams(rawParams);
    case 'session.command':
      return validateSessionCommandParams(rawParams);
    default:
      throw new HostError('bad-request', `Unknown command: ${command}`);
  }
}
