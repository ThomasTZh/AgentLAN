/**
 * Pi `/` autocomplete candidates for the AgentLAN composer.
 *
 * Pi's RPC `get_commands` reports the prompt-capable part of the Pi TUI `/`
 * menu: extension commands, prompt templates and skills (`skill:name`).
 * Built-in TUI commands are absent from `get_commands` because they are handled
 * by the TUI itself, not by prompt text. Since v1.5.2 AgentLAN also offers the
 * one built-in with a safe RPC mapping, `/compact`, through `session.command`;
 * the host command candidate is prepended when `include: ["commands"]` is
 * requested and the host advertises `hostCommands`.
 *
 * Candidate ordering and the source-tag annotations mirror Pi's own command
 * menu: built-in host commands, then prompt templates, then extension
 * commands, then skills; descriptions carry the `[u]`/`[p]`/`[t]` (plus
 * `npm:`/`git:` for package sources) prefix Pi's autocomplete adds. Filtering
 * is a case-insensitive ordered subsequence match where skill names are tried
 * by their bare name before their full `skill:name`, as Pi's TUI does.
 */

import os from 'node:os';
import { PiRpcClient } from './pi-rpc.js';

/** Menu order for the prompt-capable command groups (Pi's TUI order). */
const SOURCE_ORDER = Object.freeze({ prompt: 0, extension: 1, skill: 2 });

/**
 * Pi built-in TUI commands AgentLAN offers as composer candidates.
 *
 * `/compact` is the only built-in with a direct, safe RPC mapping (`compact`)
 * and no phone duplicate. Pi's other built-ins are TUI/host-admin surfaces or
 * duplicate the phone's Model/Thinking/Rename/session controls and stay out.
 * Built-ins carry no autocomplete source tag in Pi's menu.
 */
export const PI_HOST_COMMANDS = Object.freeze([
  Object.freeze({
    kind: 'command',
    name: 'compact',
    description: 'Manually compact the session context',
    insertText: '/compact ',
  }),
]);

function normalizeSource(command) {
  if (command?.source === 'prompt' || command?.source === 'extension' || command?.source === 'skill') return command.source;
  return 'extension';
}

/**
 * Pi's autocomplete source tag for one command, or undefined for built-in
 * commands. Local/auto/cli sources use the scope letter; npm packages keep
 * their package source; other package locations collapse to the scope letter.
 */
export function piAutocompleteSourceTag(sourceInfo) {
  if (!sourceInfo || typeof sourceInfo !== 'object' || sourceInfo.source === 'builtin') return undefined;
  const scope = sourceInfo.scope === 'user' ? 'u' : sourceInfo.scope === 'project' ? 'p' : 't';
  const source = typeof sourceInfo.source === 'string' ? sourceInfo.source.trim() : '';
  if (source.length === 0 || source === 'auto' || source === 'local' || source === 'cli') return scope;
  if (source.startsWith('npm:')) return `${scope}:${source}`;
  return scope;
}

function annotatedDescription(description, sourceInfo) {
  const tag = piAutocompleteSourceTag(sourceInfo);
  const text = typeof description === 'string' ? description.trim() : '';
  if (tag === undefined) return text;
  return text.length > 0 ? `[${tag}] ${text}` : `[${tag}]`;
}

/**
 * Build Pi candidates from `get_commands` rows. Rows keep their prompt-
 * template/extension/skill order and duplicate names keep the first row.
 * With `includeCommands`, the Pi built-in host command candidates come first
 * (Pi TUI order: built-ins before prompt templates, extensions and skills);
 * a prompt-capable row with the same name as a built-in is dropped so one row
 * remains and it routes to the built-in, as Pi TUI does for conflicting
 * extension commands.
 *
 * @param {unknown} rawCommands
 * @param {{ includeCommands?: boolean }} [options]
 * @returns {{ kind: string, name: string, description?: string, insertText: string }[]}
 */
export function buildPiAutocompleteCandidates(rawCommands, { includeCommands = false } = {}) {
  const candidates = includeCommands ? PI_HOST_COMMANDS.map((candidate) => ({ ...candidate })) : [];
  const seen = new Set(candidates.map((candidate) => candidate.name));
  const rows = [];
  let index = 0;
  for (const command of Array.isArray(rawCommands) ? rawCommands : []) {
    if (!command || typeof command !== 'object') continue;
    const name = typeof command.name === 'string' ? command.name : '';
    if (name.length === 0) continue;
    rows.push({ command, name, source: normalizeSource(command), index });
    index += 1;
  }
  rows.sort((left, right) =>
    (SOURCE_ORDER[left.source] ?? 1) - (SOURCE_ORDER[right.source] ?? 1) || left.index - right.index,
  );
  for (const row of rows) {
    if (seen.has(row.name)) continue;
    seen.add(row.name);
    const description = annotatedDescription(row.command.description, row.command.sourceInfo);
    candidates.push({
      kind: row.source === 'skill' ? 'skill' : 'command',
      name: row.name,
      ...(description.length > 0 ? { description } : {}),
      insertText: `/${row.name} `,
    });
  }
  return candidates;
}

/** Lower score is better; undefined means the query is not an ordered subsequence. */
function fuzzyMatchScore(text, needle) {
  if (needle.length === 0) return 0;
  if (needle.length > text.length) return undefined;
  let score = 0;
  let previous = -2;
  let from = 0;
  for (const char of needle) {
    const index = text.indexOf(char, from);
    if (index === -1) return undefined;
    if (index === previous + 1) score -= 5;
    else if (previous >= 0) score += (index - previous - 1) * 2;
    if (index === 0 || /[\s\-_./:]/u.test(text[index - 1])) score -= 10;
    score += index * 0.1;
    previous = index;
    from = index + 1;
  }
  if (text === needle) score -= 100;
  return score;
}

function fuzzyScoreTokens(text, tokens) {
  let total = 0;
  for (const token of tokens) {
    const score = fuzzyMatchScore(text, token);
    if (score === undefined) return undefined;
    total += score;
  }
  return total;
}

/**
 * Filter and rank candidates for a typed `/` query.
 *
 * An omitted or empty query returns the full catalog in TUI order. A query
 * containing whitespace returns no candidates because both harness inputs end
 * the `/` token at whitespace. `query` tokens split on `/` (Pi's fuzzy filter
 * treats a slash as a token separator); every token must match in order. The
 * query matches a skill by its bare name first, then by its full `skill:name`.
 *
 * @param {{ kind: string, name: string, description?: string, insertText: string }[]} candidates
 * @param {unknown} rawQuery
 */
export function filterPiAutocompleteCandidates(candidates, rawQuery) {
  const list = Array.isArray(candidates) ? candidates : [];
  const query = typeof rawQuery === 'string' ? rawQuery : '';
  if (query.length === 0) return list.slice();
  if (/\s/u.test(query)) return [];
  const needle = query.toLowerCase();
  const tokens = needle.split('/').filter((token) => token.length > 0);
  if (tokens.length === 0) return list.slice();
  const matched = [];
  const fullNameOnly = [];
  list.forEach((candidate, index) => {
    const fullName = candidate.name.toLowerCase();
    const isSkill = candidate.kind === 'skill' && fullName.startsWith('skill:');
    const bareName = isSkill ? fullName.slice('skill:'.length) : fullName;
    const bareScore = fuzzyScoreTokens(bareName, tokens);
    if (bareScore !== undefined) {
      matched.push({ candidate, index, score: bareScore });
      return;
    }
    if (!isSkill) return;
    const fullScore = fuzzyScoreTokens(fullName, tokens);
    if (fullScore !== undefined) fullNameOnly.push({ candidate, index, score: fullScore });
  });
  const byScore = (left, right) => left.score - right.score || left.index - right.index;
  matched.sort(byScore);
  fullNameOnly.sort(byScore);
  return [...matched, ...fullNameOnly].map((entry) => entry.candidate);
}

/**
 * Fetch Pi's prompt-capable commands with a short-lived `pi --mode rpc
 * --no-session` probe. This never prompts, loads a model or opens a session;
 * the probe's cwd selects the project-local prompt templates, extensions and
 * skills Pi would load for that workspace.
 *
 * @returns {Promise<object[] | null>} command rows, or null when Pi could not
 *   be probed or does not support `get_commands`.
 */
export async function probePiCommands({
  binary = 'pi',
  argsPrefix = [],
  env = process.env,
  cwd = os.homedir(),
  extraArgs = [],
  logger,
  timeoutMs = 8000,
} = {}) {
  const client = new PiRpcClient({
    command: binary,
    args: [...argsPrefix, '--mode', 'rpc', '--no-session', ...extraArgs],
    cwd: typeof cwd === 'string' && cwd.length > 0 ? cwd : os.homedir(),
    env,
    logger,
    requestTimeoutMs: timeoutMs,
    onEvent: () => {},
  });
  try {
    await client.start();
  } catch (error) {
    logger?.warn?.('Pi command probe could not start', { code: error?.code ?? 'error' });
    return null;
  }
  try {
    const response = await client.sendCommand('get_commands', {}, { timeoutMs });
    return Array.isArray(response?.commands) ? response.commands : [];
  } catch (error) {
    logger?.warn?.('Pi command probe failed', { message: error?.message ?? String(error) });
    return null;
  } finally {
    try {
      await client.close({ graceMs: 500 });
    } catch {
      // ignore
    }
  }
}

/**
 * The `session.autocomplete` result for a Pi session.
 *
 * @param {string} sessionId
 * @param {unknown} rawCommands
 * @param {string | undefined} query
 * @param {{ includeCommands?: boolean }} [options]
 */
export function piAutocompleteResult(sessionId, rawCommands, query, options = {}) {
  return {
    sessionId,
    trigger: '/',
    candidates: filterPiAutocompleteCandidates(buildPiAutocompleteCandidates(rawCommands, options), query),
  };
}
