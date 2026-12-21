/**
 * DSH `/` autocomplete candidates for the AgentLAN composer.
 *
 * DSH web's `/` menu offers two prompt-capable sources: host commands and
 * user-invocable skills. Host commands run through DSH's own `commands/execute`
 * RPC and are not prompt text, so an AgentLAN message input (which sends
 * `session.prompt`) can only use skills: DSH loads a skill when the sent user
 * message carries a `/name` gesture. This module mirrors that skill source.
 *
 * The matching is a compact ordered, case-insensitive subsequence rank with
 * prefix hits first and the host order kept for ties, which is the DSH `/`
 * menu's observable ordering for the skills group.
 */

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
 * Filter and rank candidates for a typed `/` query.
 *
 * An omitted or empty query returns the full catalog in host order. A query
 * containing whitespace returns no candidates: both DSH web and Pi's message
 * input end the token at whitespace instead of filtering a command list.
 * Matching is a case-insensitive ordered subsequence of the candidate name;
 * prefix hits rank before other subsequence hits and ties keep host order.
 *
 * @param {{ kind: string, name: string, description?: string, insertText: string }[]} candidates
 * @param {unknown} rawQuery
 */
export function filterDshAutocompleteCandidates(candidates, rawQuery) {
  const list = Array.isArray(candidates) ? candidates : [];
  const query = typeof rawQuery === 'string' ? rawQuery : '';
  if (query.length === 0) return list.slice();
  if (/\s/u.test(query)) return [];
  const needle = query.toLowerCase();
  const ranked = [];
  list.forEach((candidate, index) => {
    const name = candidate.name.toLowerCase();
    const score = subsequenceScore(name, needle);
    if (score === undefined) return;
    ranked.push({ candidate, index, prefix: name.startsWith(needle), score });
  });
  ranked.sort((left, right) =>
    Number(right.prefix) - Number(left.prefix) || right.score - left.score || left.index - right.index,
  );
  return ranked.map((entry) => entry.candidate);
}

/**
 * The `session.autocomplete` result for a DSH session.
 *
 * @param {string} sessionId
 * @param {unknown} rawSkills
 * @param {string | undefined} query
 */
export function dshAutocompleteResult(sessionId, rawSkills, query) {
  return {
    sessionId,
    trigger: '/',
    candidates: filterDshAutocompleteCandidates(buildDshAutocompleteCandidates(rawSkills), query),
  };
}
