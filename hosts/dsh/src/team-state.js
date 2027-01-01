/**
 * Pure mapping from DSH 0.4 built-in Agent Teams projections to the AgentLAN
 * additive `TeamState` object (protocol 1, v1.6).
 *
 * The DSH `agentTeam` projection owns the client-visible semantics: deleted
 * tombstones are filtered, `ready` and `writeScopeWarnings` are derived, and a
 * historical task board without a saved mode selection projects as enabled.
 * This module only reshapes that projection (plus the parent-owned
 * `subagentCatalog` roster) into the wire vocabulary; it does not re-derive
 * board state from raw events.
 */

function isObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

function nonEmptyString(value) {
  return typeof value === 'string' && value.length > 0 ? value : undefined;
}

function stringList(value) {
  return Array.isArray(value) ? value.filter((entry) => typeof entry === 'string') : [];
}

/** True when a DSH Session header describes a root Session (never a child/subagent). */
export function isRootSessionHeader(header) {
  if (!isObject(header)) return false;
  if (header.origin === 'subagent') return false;
  if (header.parentSession !== undefined && header.parentSession !== null) return false;
  return true;
}

function memberFromCatalog(entry, memberStatus) {
  if (!isObject(entry)) return undefined;
  const id = nonEmptyString(entry.id);
  if (!id) return undefined;
  const label = nonEmptyString(entry.label);
  const name = nonEmptyString(entry.name) ?? label ?? id;
  const role = label !== undefined && label !== name ? label : undefined;
  let status;
  if (typeof memberStatus === 'function') {
    try {
      const raw = memberStatus(id);
      if (raw === 'running' || raw === 'completed' || raw === 'inactive') status = raw;
    } catch {
      status = undefined;
    }
  }
  return compact({ id, name, role, status });
}

/**
 * Map one root Session's projections to `TeamState`, or `null` when the
 * deployment has no readable `agentTeam` projection for it.
 *
 * @param {{
 *   sessionId?: string,
 *   agentTeam?: object,
 *   subagentCatalog?: object[],
 *   memberStatus?: (sessionId: string) => 'running'|'completed'|'inactive'|undefined,
 *   updatedAt?: number,
 * }} input
 * @returns {object | null}
 */
export function buildTeamState({ sessionId, agentTeam, subagentCatalog, memberStatus, updatedAt } = {}) {
  if (!isObject(agentTeam) || typeof agentTeam.enabled !== 'boolean' || !Array.isArray(agentTeam.tasks)) return null;
  const tasks = [];
  for (const raw of agentTeam.tasks) {
    if (!isObject(raw)) continue;
    if (raw.status === 'deleted') continue;
    const id = nonEmptyString(raw.id);
    if (!id) continue;
    const ownerId = nonEmptyString(raw.ownerId);
    const ownerName = nonEmptyString(raw.ownerName);
    const owner = ownerName ?? ownerId;
    tasks.push(
      compact({
        id,
        ...(Number.isInteger(raw.revision) && raw.revision >= 0 ? { revision: raw.revision } : {}),
        subject: typeof raw.subject === 'string' ? raw.subject : '',
        ...(typeof raw.description === 'string' ? { description: raw.description } : {}),
        status: nonEmptyString(raw.status) ?? 'pending',
        ...(owner !== undefined ? { owner } : {}),
        ...(ownerId !== undefined ? { ownerId } : {}),
        blockedBy: stringList(raw.blockedBy),
        writeScopes: stringList(raw.writeScopes),
        ...(typeof raw.ready === 'boolean' ? { ready: raw.ready } : {}),
        warnings: stringList(raw.writeScopeWarnings),
      }),
    );
  }
  const catalog = Array.isArray(subagentCatalog) ? subagentCatalog : [];
  const members = [];
  const seen = new Set();
  for (const entry of catalog) {
    const member = memberFromCatalog(entry, memberStatus);
    if (!member || seen.has(member.id)) continue;
    seen.add(member.id);
    members.push(member);
  }
  return compact({
    enabled: agentTeam.enabled,
    tasks,
    ...(members.length > 0 ? { members } : {}),
    ...(nonEmptyString(agentTeam.failure) !== undefined ? { failure: agentTeam.failure } : {}),
    ...(nonEmptyString(sessionId) !== undefined ? { teamId: sessionId } : {}),
    ...(typeof updatedAt === 'number' && Number.isFinite(updatedAt) ? { updatedAt } : {}),
  });
}

/** Stable comparison key for change detection between published TeamState values. */
export function teamStateKey(team) {
  return JSON.stringify(team ?? null);
}
