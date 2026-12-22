/**
 * DSH `/` autocomplete candidates for the AgentLAN composer.
 *
 * DSH web's `/` menu offers two sources for a session: host commands (its
 * `commands/list` catalog, including commands mounted inside an agent preset
 * such as `/plan` and `/compact`) and user-invocable skills. Since v1.5.2 the
 * AgentLAN composer offers both, in DSH web's usage order for its built-in
 * command faces, then remaining host catalog rows name-sorted by DSH, then
 * skills. Host commands execute through `session.command`; skills stay prompt
 * text (`/name`) that DSH expands on send.
 *
 * Matching is a compact ordered, case-insensitive subsequence rank with prefix
 * hits first and the host order kept for ties, which is the DSH `/` menu's
 * observable ordering. Command and skill groups are ranked independently so a
 * skill can never outrank a command; within a group a candidate matches by
 * its `name` or its display `label` (whichever scores best).
 */

/**
 * DSH web's fixed empty-query command order (its Add then Commands sections).
 * Names come from `SECTION_ROWS`; `file` and `model` are DSH web client
 * contributions and normally absent from the host catalog, but a host command
 * with one of those names keeps the same position.
 */
export const DSH_COMMAND_ORDER = Object.freeze([
  'file',
  'goal',
  'plan',
  'feedback',
  'compact',
  'permission',
  'model',
  'export',
]);

/**
 * English menu face (title and description) of the first-party DSH commands,
 * keyed by the definition identity DSH reports in `commands/list`. Other rows
 * keep their catalog description and no label.
 */
export const DSH_COMMAND_FACES = Object.freeze({
  '@deepseek-ai/dsh-command-goal': Object.freeze({
    label: 'Goal',
    description: 'Set or view the goal for a long-running task',
  }),
  '@deepseek-ai/dsh-plan-mode': Object.freeze({
    label: 'Plan',
    description: 'Enter or leave plan mode',
  }),
  '@deepseek-ai/dsh-command-feedback': Object.freeze({
    label: 'Feedback',
    description: 'Record feedback about this session',
  }),
  '@deepseek-ai/dsh-command-compact': Object.freeze({
    label: 'Compact',
    description: 'Compact older conversation history',
  }),
  '@deepseek-ai/dsh-permission-presets': Object.freeze({
    label: 'Permission',
    description: 'Switch the permission preset (sandbox mode + approval policy)',
  }),
});

/**
 * DSH's built-in session log export definition. It is excluded from the phone
 * menu (the web client downloads the ZIP in the browser; a phone `/export`
 * cannot deliver the archive), and `session.command` refuses it with a clear
 * message instead of running the host handler.
 */
export const DSH_EXPORT_DEFINITION_ID = '@deepseek-ai/dsh-session-log-export';

/**
 * Score one ordered subsequence match of `query` inside `name`.
 *
 * Earlier, consecutive and word-start (`-`, `_`, index 0) matches score
 * higher; an exact match gets the strongest bonus. Returns undefined when the
 * query is not an ordered subsequence of the name. Both arguments are already
 * lower-cased.
 *
 * @param {string} name
 * @param {string} query
 * @returns {number | undefined}
 */
function subsequenceScore(name, query) {
  const positions = [];
  let from = 0;
  for (const char of query) {
    const index = name.indexOf(char, from);
    if (index === -1) return undefined;
    positions.push(index);
    from = index + 1;
  }
  let score = 0;
  let previous = -2;
  for (let i = 0; i < positions.length; i += 1) {
    const position = positions[i];
    if (position === previous + 1) score += 6;
    else if (i > 0) score -= (position - previous - 1) * 2;
    if (position === 0 || name[position - 1] === '-' || name[position - 1] === '_') score += 8;
    score -= position * 0.1;
    previous = position;
  }
  if (name === query) score += 100;
  return score;
}

/**
 * Build the DSH host-command candidates in DSH web's menu order.
 *
 * `rawCommands` are the descriptors from DSH's `commands/list` (name-sorted,
 * `{ name, description, definitionId?, input? }`). The built-in export row is
 * dropped; the five first-party faces get their DSH web labels and
 * descriptions; every other row keeps its catalog description and no label.
 *
 * @param {unknown} rawCommands
 * @returns {{ kind: string, name: string, label?: string, description?: string, insertText: string }[]}
 */
export function buildDshCommandCandidates(rawCommands) {
  const rows = [];
  const byName = new Map();
  for (const command of Array.isArray(rawCommands) ? rawCommands : []) {
    if (!command || typeof command !== 'object') continue;
    const name = typeof command.name === 'string' ? command.name : '';
    if (name.length === 0 || byName.has(name)) continue;
    if (command.definitionId === DSH_EXPORT_DEFINITION_ID) continue;
    const row = { name, definitionId: typeof command.definitionId === 'string' ? command.definitionId : undefined, description: typeof command.description === 'string' ? command.description : '' };
    byName.set(name, row);
    rows.push(row);
  }
  const ordered = [];
  for (const name of DSH_COMMAND_ORDER) {
    const row = byName.get(name);
    if (row) ordered.push(row);
  }
  for (const row of rows) {
    if (!DSH_COMMAND_ORDER.includes(row.name)) ordered.push(row);
  }
  return ordered.map((row) => {
    const face = row.definitionId === undefined ? undefined : DSH_COMMAND_FACES[row.definitionId];
    if (face !== undefined) {
      return { kind: 'command', name: row.name, label: face.label, description: face.description, insertText: `/${row.name} ` };
    }
    return {
      kind: 'command',
      name: row.name,
      ...(row.description.length > 0 ? { description: row.description } : {}),
      insertText: `/${row.name} `,
    };
  });
}

/**
 * Build the DSH skill candidates in the harness's order.
 *
 * @param {unknown} rawSkills rows from DSH's `skills/list` (`name`, `description`, `modelInvocable`)
 * @returns {{ kind: string, name: string, description?: string, insertText: string }[]}
 */
export function buildDshAutocompleteCandidates(rawSkills) {
  const candidates = [];
  const seen = new Set();
  for (const skill of Array.isArray(rawSkills) ? rawSkills : []) {
    if (!skill || typeof skill !== 'object') continue;
    const name = typeof skill.name === 'string' ? skill.name : '';
    if (name.length === 0 || seen.has(name)) continue;
    seen.add(name);
    const description = typeof skill.description === 'string' ? skill.description : '';
    const annotated = description.length > 0 && skill.modelInvocable === false
      ? `user-only · ${description}`
      : description;
    candidates.push({
      kind: 'skill',
      name,
      ...(annotated.length > 0 ? { description: annotated } : {}),
      insertText: `/${name} `,
    });
  }
  return candidates;
}

/**
 * Build the complete v1.5.2 DSH candidate list: host commands first, then
 * skills. `rawCommands` defaults to an empty list so v1.5.1 callers and the
 * omitted-`include` catalog stay skill-only.
 *
 * @param {unknown} rawSkills
 * @param {unknown} [rawCommands]
 */
export function buildDshComposerCandidates(rawSkills, rawCommands = []) {
  return [...buildDshCommandCandidates(rawCommands), ...buildDshAutocompleteCandidates(rawSkills)];
}

/** Rank one candidate group independently; ties keep the source order. */
function rankCandidates(list, needle) {
  const ranked = [];
  list.forEach((candidate, index) => {
    const name = candidate.name.toLowerCase();
    const label = typeof candidate.label === 'string' && candidate.label.length > 0 ? candidate.label.toLowerCase() : undefined;
    const nameScore = subsequenceScore(name, needle);
    const labelScore = label === undefined ? undefined : subsequenceScore(label, needle);
    if (nameScore === undefined && labelScore === undefined) return;
    const score = Math.max(nameScore ?? -Infinity, labelScore ?? -Infinity);
    const prefix = name.startsWith(needle) || (label !== undefined && label.startsWith(needle));
    ranked.push({ candidate, index, prefix, score });
  });
  ranked.sort((left, right) =>
    Number(right.prefix) - Number(left.prefix) || right.score - left.score || left.index - right.index,
  );
  return ranked.map((entry) => entry.candidate);
}

/**
 * Filter and rank candidates for a typed `/` query.
 *
 * An omitted or empty query returns the full catalog in host order. A query
 * containing whitespace returns no candidates: both DSH web and Pi's message
 * input end the token at whitespace instead of filtering a command list.
 * Matching is a case-insensitive ordered subsequence of the candidate name or
 * display label, whichever scores best; prefix hits rank before other
 * subsequence hits and ties keep host order. Host commands and skills are
 * ranked independently (commands first) so a skill never outranks a command.
 *
 * @param {{ kind: string, name: string, label?: string, description?: string, insertText: string }[]} candidates
 * @param {unknown} rawQuery
 */
export function filterDshAutocompleteCandidates(candidates, rawQuery) {
  const list = Array.isArray(candidates) ? candidates : [];
  const query = typeof rawQuery === 'string' ? rawQuery : '';
  if (query.length === 0) return list.slice();
  if (/\s/u.test(query)) return [];
  const needle = query.toLowerCase();
  const commands = list.filter((candidate) => candidate?.kind !== 'skill');
  const skills = list.filter((candidate) => candidate?.kind === 'skill');
  return [...rankCandidates(commands, needle), ...rankCandidates(skills, needle)];
}

/**
 * The `session.autocomplete` result for a DSH session.
 *
 * @param {string} sessionId
 * @param {unknown} rawSkills
 * @param {string | undefined} query
 * @param {unknown} [rawCommands] host command descriptors; omitted/empty keeps the v1.5.1 skill-only catalog
 */
export function dshAutocompleteResult(sessionId, rawSkills, query, rawCommands = []) {
  return {
    sessionId,
    trigger: '/',
    candidates: filterDshAutocompleteCandidates(buildDshComposerCandidates(rawSkills, rawCommands), query),
  };
}
