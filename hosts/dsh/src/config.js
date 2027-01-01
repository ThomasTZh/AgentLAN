/**
 * Hosts/dsh configuration defaults and capability resolution.
 *
 * The DSH helper is a DSH plugin loaded into the web profile. It runs the
 * AgentLAN protocol on port 3083 with its own six-digit PIN file and mDNS
 * advertisement. Values come from the plugin row in the DSH profile
 * (cordis.patch.yml), then environment overrides, then these defaults.
 */

import os from 'node:os';
import path from 'node:path';
import { DEFAULT_PORTS, expandHome, isPlainObject, normalizeCapabilities } from '../../shared/src/index.js';

/** Harness identifier advertised by this host. */
export const DSH_HARNESS = 'dsh';

/** Host version reported in hello/info (AgentLAN DSH helper version). */
export const DSH_HOST_VERSION = '0.1.0';

/**
 * Upper bound for DSH workspace resolution + session creation before the host
 * answers sessions.create with a clear busy error. It sits below the Android
 * command timeout (20 s). This cannot run while DSH's own event loop is
 * blocked; it covers async DSH create stalls that leave the event loop alive.
 */
export const DSH_SESSION_CREATE_TIMEOUT_MS = 18_000;

/**
 * Capabilities advertised by the DSH helper.
 *
 * - `delete` stays false: DSH host services expose no session deletion seam
 *   (archive/hide is the supported operation).
 * - `editMessage` / `retryMessage` stay false: editing and retrying DSH
 *   messages is not exposed by the host controller.
 * - `interactions` is true: DSH approvals (`approval/request`) and user
 *   questions (`user-questions/request`) are normalized into interactions.
 * - `deliveryTicks` is true: DSH exposes no cloud prefill boundary, so the
 *   helper emits the documented approximation. `sent` when DSH starts an
 *   assistant stream attempt (the engine request is issued) and `read` when
 *   the first model output chunk arrives.
 * - `sandboxPolicy` is true: DSH's `ctx.sandboxPolicy` is the single owner of
 *   the deployment fallback and per-session file policy (`read-only`,
 *   `workspace-write`, `danger-full-access`); the helper reports it read-only.
 *   `available.sandbox === false` disables the capability when that service is
 *   not mounted.
 * - `agentUpdates` is true: the helper normalizes DSH subagent settlements,
 *   native agent/team messages and Agent Teams member reports plus team
 *   creation cards into collapsed `agentUpdate` transcript rows (v1.3,
 *   additive). No DSH service is required; DSH records these events in the
 *   main session log.
 * - `autocomplete` is true (v1.5.1, additive): the helper serves DSH's
 *   user-invocable skills through `session.autocomplete`, the prompt-capable
 *   part of DSH web's `/` menu. `available.autocomplete === false` disables
 *   it when the `sessionSkillCatalog` service is not mounted.
 * - `hostCommands` is true (v1.5.2, additive): the helper lists DSH's host
 *   command catalog for `session.autocomplete` (`include: ["commands"]`) and
 *   executes a complete slash-command line through `session.command`.
 *   `available.hostCommands === false` disables it when the `commands` service
 *   or an agent-resolution path is not mounted.
 * - `agentTeams` is true (v1.6, additive): the helper publishes built-in DSH
 *   0.4 Agent Teams state (`sessions.open.team` and the `team` event) from the
 *   `agentTeam`/`subagentCatalog` projections. `available.agentTeams === false`
 *   disables it when DSH's agent-team service or session query is not mounted.
 * - `queue` and `steer` are true (v1.6.1, additive): `session.prompt` with
 *   `delivery: "queue"` maps to DSH's `mode: "queue"` follow-up inbox and
 *   `delivery: "steer"` maps to `mode: "steer"` next-step input. Both rely on
 *   the DSH 0.4 session-controller prompt mode; explicit capability overrides
 *   still apply.
 */
export const DSH_DEFAULT_CAPABILITIES = Object.freeze({
  rename: true,
  delete: false,
  pin: true,
  archive: true,
  search: true,
  create: true,
  browse: true,
  modelPicker: true,
  thinkingPicker: true,
  images: true,
  files: true,
  editMessage: false,
  retryMessage: false,
  stop: true,
  interactions: true,
  alerts: true,
  deliveryTicks: true,
  liveFollow: true,
  sandboxPolicy: true,
  agentUpdates: true,
  fileDownload: true,
  questionCustomAnswers: true,
  autocomplete: true,
  hostCommands: true,
  agentTeams: true,
  queue: true,
  steer: true,
});

/** Default data directory and PIN file paths under the user's home. */
export function defaultDshPaths(homeDir = os.homedir()) {
  const dataDir = path.join(homeDir, '.config', 'agentlan', 'dsh');
  return {
    dataDir,
    pinFile: path.join(dataDir, 'pin'),
    uploadsDir: path.join(dataDir, 'uploads'),
  };
}

function pickText(...candidates) {
  for (const candidate of candidates) {
    if (typeof candidate === 'string' && candidate.trim().length > 0) return candidate.trim();
  }
  return undefined;
}

function parsePort(value) {
  const numeric = typeof value === 'string' && /^\d{1,5}$/.test(value.trim()) ? Number(value.trim()) : value;
  if (!Number.isInteger(numeric) || numeric < 0 || numeric > 65535) {
    throw new TypeError('agentlan dsh port must be an integer between 0 and 65535');
  }
  return numeric;
}

/**
 * Resolve the DSH helper configuration.
 *
 * @param {object} [raw] plugin row config from the DSH profile
 * @param {NodeJS.ProcessEnv} [env] environment overrides
 */
export function resolveDshConfig(raw = {}, env = process.env) {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new TypeError('DSH helper config must be an object');
  }
  const homeDir = pickText(raw.home) ? path.resolve(expandHome(raw.home, os.homedir())) : os.homedir();
  const paths = defaultDshPaths(homeDir);
  const portInput =
    raw.port !== undefined && raw.port !== null
      ? raw.port
      : env.AGENTLAN_DSH_PORT !== undefined && env.AGENTLAN_DSH_PORT !== ''
        ? env.AGENTLAN_DSH_PORT
        : DEFAULT_PORTS.dsh;
  const port = parsePort(portInput);
  const bind = pickText(raw.bind, env.AGENTLAN_DSH_BIND) ?? '0.0.0.0';
  const name = pickText(raw.name, env.AGENTLAN_DSH_NAME) ?? os.hostname();
  const pinFile = path.resolve(expandHome(pickText(raw.pinFile, env.AGENTLAN_DSH_PIN_FILE) ?? paths.pinFile, homeDir));
  const dataDir = path.resolve(expandHome(pickText(raw.dataDir, env.AGENTLAN_DSH_DATA_DIR) ?? paths.dataDir, homeDir));
  const roots = Array.isArray(raw.roots) && raw.roots.length > 0
    ? raw.roots.map((root) => {
        if (typeof root !== 'string' || root.length === 0) throw new TypeError('roots entries must be non-empty strings');
        return path.resolve(expandHome(root, homeDir));
      })
    : [homeDir];
  const mdns = raw.mdns === false ? false : isPlainObject(raw.mdns) ? { ...raw.mdns } : true;
  const upload = isPlainObject(raw.upload) ? { ...raw.upload } : undefined;
  const httpRateLimit = raw.httpRateLimit === false || isPlainObject(raw.httpRateLimit) ? raw.httpRateLimit : undefined;
  const logLevel = pickText(raw.logLevel) ?? 'info';
  const hostVersion = pickText(raw.hostVersion) ?? DSH_HOST_VERSION;
  const capabilities = isPlainObject(raw.capabilities) ? { ...raw.capabilities } : {};
  const rawCreateTimeout = raw.sessionCreateTimeoutMs;
  const sessionCreateTimeoutMs =
    rawCreateTimeout === undefined ? DSH_SESSION_CREATE_TIMEOUT_MS : Number(rawCreateTimeout);
  if (!Number.isFinite(sessionCreateTimeoutMs) || sessionCreateTimeoutMs <= 0) {
    throw new TypeError('sessionCreateTimeoutMs must be a positive finite number');
  }
  return {
    port,
    bind,
    name,
    pinFile,
    dataDir,
    uploadsDir: path.join(dataDir, 'uploads'),
    roots,
    home: homeDir,
    pairingPage: raw.pairingPage !== false,
    printPairing: raw.printPairing !== false,
    mdns,
    upload,
    httpRateLimit,
    logLevel,
    hostVersion,
    sessionCreateTimeoutMs,
    allowLoopback: raw.allowLoopback !== false,
    capabilities,
  };
}

/**
 * Merge default DSH capabilities, service availability and explicit overrides.
 * Model and thinking pickers are disabled when the catalog is empty.
 *
 * @param {{ available?: object, capabilities?: object, models?: unknown[], thinking?: unknown[] }} input
 */
export function computeDshCapabilities({ available, capabilities, models, thinking } = {}) {
  const base = { ...DSH_DEFAULT_CAPABILITIES };
  const avail = isPlainObject(available) ? available : {};
  if (avail.rename === false) base.rename = false;
  if (avail.workspace === false) {
    base.pin = false;
    base.archive = false;
  }
  if (avail.browse === false) base.browse = false;
  if (avail.files === false) base.files = false;
  if (avail.images === false) base.images = false;
  if (avail.search === false) base.search = false;
  if (avail.uploads === false) {
    base.images = false;
    base.files = false;
  }
  if (avail.interactions === false) base.interactions = false;
  // DSH's sandbox-policy service is the single owner of the session/agent file
  // policy; without it the helper cannot report a current policy.
  if (avail.sandbox === false) base.sandboxPolicy = false;
  // The session-addressed skill catalog is the only prompt-capable DSH `/`
  // source; without it the composer has nothing to offer.
  if (avail.autocomplete === false) base.autocomplete = false;
  // Host commands need DSH's command registry and an agent-resolution path to
  // list for a session and execute a line.
  if (avail.hostCommands === false) base.hostCommands = false;
  // Built-in Agent Teams state comes from DSH 0.4's agent-team service and
  // session query; older DSH hosts or a composition without the service
  // advertise the capability off.
  if (avail.agentTeams === false) base.agentTeams = false;
  const merged = { ...base, ...(isPlainObject(capabilities) ? capabilities : {}) };
  if (!Array.isArray(models) || models.length === 0) merged.modelPicker = false;
  if (!Array.isArray(thinking) || thinking.length === 0) merged.thinkingPicker = false;
  return normalizeCapabilities(merged);
}
