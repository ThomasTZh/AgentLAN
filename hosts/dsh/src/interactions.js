/**
 * DSH approval and user-question normalization for the AgentLAN interaction
 * model.
 *
 * DSH exposes two interaction seams as Cordis waterfalls:
 *   - `approval/request`: one readonly permission decision. Outcome vocabulary:
 *     'allowed-once' | 'rejected' | 'cancelled' | 'unavailable'.
 *   - `user-questions/request`: one batch of questions with optional choices,
 *     optional multi-select, optional detail/intent. Answer shape:
 *     `{ answers: [{ id, selected: string[], custom?: string }] }`.
 *
 * This module maps those requests to the protocol's normalized interactions
 * (confirm, choice, text, questions) and translates answers in both
 * directions. Plan review (`intent.kind === 'plan-review'`) is presented as a
 * generic one-question batch. DSH has no editor request kind; the shared
 * model still supports editor/text kinds for adapters that need them.
 */

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

/** Extract the owning Session id from a DSH -> AgentLAN Agent reference. */
export function sessionIdOfRequest(request) {
  const agent = request?.agent;
  if (typeof agent?.session?.id === 'string' && agent.session.id.length > 0) return agent.session.id;
  if (typeof agent?.id === 'string' && agent.id.length > 0) return agent.id;
  return null;
}

/** Pick a display reason from a DSH request (localized en text first). */
export function reasonTextOf(request) {
  const localized = request?.displayReason;
  if (localized && typeof localized === 'object') {
    if (typeof localized.en === 'string' && localized.en.trim().length > 0) return localized.en.trim();
    for (const value of Object.values(localized)) {
      if (typeof value === 'string' && value.trim().length > 0) return value.trim();
    }
  }
  if (typeof request?.reason === 'string' && request.reason.trim().length > 0) return request.reason.trim();
  return undefined;
}

function optionLabels(question) {
  if (!Array.isArray(question?.options)) return [];
  const labels = [];
  for (const option of question.options) {
    if (typeof option?.label !== 'string' || option.label.length === 0) continue;
    if (labels.includes(option.label)) continue;
    labels.push(option.label);
  }
  return labels;
}

function protocolOptions(question) {
  const options = [];
  for (const option of Array.isArray(question?.options) ? question.options : []) {
    if (typeof option?.label !== 'string' || option.label.length === 0) continue;
    if (options.some((entry) => entry.id === option.label)) continue;
    options.push(
      compact({
        id: option.label,
        label: option.label,
        description: typeof option.description === 'string' && option.description.length > 0 ? option.description : undefined,
      }),
    );
  }
  return options;
}

export const APPROVAL_OPTIONS = Object.freeze([
  Object.freeze({ id: 'allow', label: 'Allow once' }),
  Object.freeze({ id: 'deny', label: 'Reject' }),
]);

/**
 * Build the normalized confirm interaction for one DSH approval request.
 *
 * @param {object} request DSH approval/request payload (agent, toolName, callId?, reason?, displayReason?)
 * @param {{ id: string, now?: number }} options
 */
export function normalizeApprovalRequest(request, { id, now = Date.now() } = {}) {
  if (typeof id !== 'string' || id.length === 0) throw new TypeError('approval interaction needs an id');
  if (request === null || typeof request !== 'object') throw new TypeError('approval request must be an object');
  const toolName = typeof request.toolName === 'string' && request.toolName.length > 0 ? request.toolName : 'tool';
  const reason = reasonTextOf(request);
  const prompt = reason ?? `Allow ${toolName} to run?`;
  const detailParts = [`Tool: ${toolName}`];
  if (typeof request.callId === 'string' && request.callId.length > 0) detailParts.push(`Call: ${request.callId}`);
  return {
    event: 'approval/request',
    interaction: {
      id,
      kind: 'confirm',
      title: 'Approval needed',
      prompt,
      detail: detailParts.join('\n'),
      options: APPROVAL_OPTIONS.map((option) => ({ ...option })),
      createdAt: now,
    },
  };
}

/** Map a normalized confirm answer to the DSH approval outcome. */
export function approvalOutcomeFromAnswer(answer) {
  const optionId = answer?.optionId;
  if (optionId === 'allow') return 'allowed-once';
  if (optionId === 'deny') return 'rejected';
  return null;
}

/** Map a DSH approval outcome to a normalized confirm answer, or null when it is not a decision. */
export function approvalAnswerFromOutcome(outcome) {
  if (outcome === 'allowed-once') return { optionId: 'allow' };
  if (outcome === 'rejected') return { optionId: 'deny' };
  return null;
}

function parseMultiChoice(text, labels) {
  const raw = typeof text === 'string' ? text.trim() : '';
  if (raw.length === 0) return { selected: [] };
  const lowerLabels = labels.map((label) => ({ label, lower: label.toLowerCase() }));
  const tokens = raw
    .split(/[,;\n]+/)
    .map((token) => token.trim())
    .filter((token) => token.length > 0);
  const selected = [];
  const leftovers = [];
  for (const token of tokens) {
    const match = lowerLabels.find((entry) => entry.lower === token.toLowerCase());
    if (match) {
      if (!selected.includes(match.label)) selected.push(match.label);
    } else {
      leftovers.push(token);
    }
  }
  if (selected.length === 0) return { selected: [], custom: raw };
  return compact({ selected, custom: leftovers.length > 0 ? leftovers.join(', ') : undefined });
}

function skippedAnswer(id) {
  return { id, selected: [] };
}

/**
 * Build the normalized interaction for one DSH user-questions request.
 *
 * Mapping (with the additive `questionCustomAnswers` capability):
 *  - single question, plan-review intent -> generic `questions` batch with one
 *    nested choice (detail carries the plan Markdown with `detailFormat:
 *    "markdown"`; no custom row)
 *  - single single-select question with options -> `choice` with
 *    `allowCustom: true` and `allowEmpty: true`
 *  - single multi-select question with options -> `choice` with
 *    `multiSelect: true`, `allowCustom: true` and `allowEmpty: true`
 *  - single question without options -> `text`/`editor` (allowEmpty: skip)
 *  - several questions -> `questions` batch (nested choice/text; optional)
 * When `allowCustom` is false (host capability disabled), single/multi choice
 * questions fall back to the pre-v1.5 shape (plan text or a text input with
 * options listed in the prompt) so clients do not receive rich fields they
 * cannot use.
 *
 * @param {object} request DSH user-questions/request payload (questions, agent?, wait?, signal?)
 * @param {{ id: string, now?: number, allowCustom?: boolean }} options
 * @returns {{ event: string, interaction: object, mapping: object } | null}
 */
export function normalizeQuestionRequest(request, { id, now = Date.now(), allowCustom = true } = {}) {
  if (typeof id !== 'string' || id.length === 0) throw new TypeError('question interaction needs an id');
  const questions = Array.isArray(request?.questions)
    ? request.questions.filter((question) => question && typeof question === 'object' && typeof question.id === 'string' && question.id.length > 0)
    : [];
  if (questions.length === 0) return null;

  if (questions.length === 1) {
    const question = questions[0];
    const labels = optionLabels(question);
    const options = protocolOptions(question);
    const prompt = typeof question.question === 'string' && question.question.length > 0 ? question.question : 'Question from DSH';
    const header = typeof question.header === 'string' && question.header.length > 0 ? question.header : undefined;
    const detail = typeof question.detail === 'string' && question.detail.length > 0 ? question.detail : undefined;

    if (question.intent?.kind === 'plan-review') {
      return {
        event: 'user-questions/request',
        interaction: {
          id,
          kind: 'questions',
          title: header ?? 'Plan review',
          prompt,
          // Additive v1.5.2: the plan-review detail is the full plan Markdown
          // from exit_plan_mode; clients that know detailFormat render it as
          // Markdown, old clients keep the plain-text rendering.
          ...(detail === undefined ? {} : { detail, detailFormat: 'markdown' }),
          questions: [{ id: question.id, prompt, kind: 'choice', options, required: true }],
          createdAt: now,
        },
        mapping: { mode: 'batch', questions: [{ id: question.id, mode: 'choice', options: labels, allowCustom: false }] },
      };
    }
    // DSH 0.4 computer-use approvals arrive as a blocking question carrying
    // `intent.kind = 'approval'` with fixed action labels. Present the fixed
    // choices without a custom "Other" row; option labels stay answer values.
    if (question.intent?.kind === 'approval' && labels.length > 0) {
      return {
        event: 'user-questions/request',
        interaction: {
          id,
          kind: 'choice',
          title: header ?? 'Approval needed',
          prompt,
          ...(detail === undefined ? {} : { detail }),
          options,
          createdAt: now,
        },
        mapping: {
          mode: 'single',
          single: { mode: 'choice', questionId: question.id, options: labels, allowCustom: false },
        },
      };
    }
    if (labels.length > 0 && question.multiSelect !== true) {
      return {
        event: 'user-questions/request',
        interaction: {
          id,
          kind: 'choice',
          title: header ?? 'Question',
          prompt,
          ...(detail === undefined ? {} : { detail }),
          options,
          ...(allowCustom ? { allowCustom: true, allowEmpty: true } : {}),
          createdAt: now,
        },
        mapping: {
          mode: 'single',
          single: { mode: 'choice', questionId: question.id, options: labels, allowCustom: allowCustom === true },
        },
      };
    }
    if (labels.length > 0 && question.multiSelect === true) {
      if (allowCustom) {
        return {
          event: 'user-questions/request',
          interaction: {
            id,
            kind: 'choice',
            title: header ?? 'Question',
            prompt,
            ...(detail === undefined ? {} : { detail }),
            options,
            multiSelect: true,
            allowCustom: true,
            allowEmpty: true,
            createdAt: now,
          },
          mapping: {
            mode: 'single',
            single: { mode: 'multi-choice', questionId: question.id, options: labels, allowCustom: true },
          },
        };
      }
      const guide = `Options: ${labels.join(', ')}. Name one or more options (separate with commas), or type your own answer.`;
      return {
        event: 'user-questions/request',
        interaction: {
          id,
          kind: 'text',
          title: header ?? 'Question',
          prompt,
          detail: [detail, guide].filter(Boolean).join('\n\n'),
          allowEmpty: true,
          createdAt: now,
        },
        mapping: { mode: 'single', single: { mode: 'multi-text', questionId: question.id, options: labels } },
      };
    }
    // A free-form question with supporting content is presented as a
    // multi-line editor; a plain free-text question as a single-line text input.
    if (detail !== undefined) {
      return {
        event: 'user-questions/request',
        interaction: {
          id,
          kind: 'editor',
          title: header ?? 'Question',
          prompt,
          detail,
          allowEmpty: true,
          createdAt: now,
        },
        mapping: { mode: 'single', single: { mode: 'text', questionId: question.id } },
      };
    }
    return {
      event: 'user-questions/request',
      interaction: {
        id,
        kind: 'text',
        title: header ?? 'Question',
        prompt,
        allowEmpty: true,
        createdAt: now,
      },
      mapping: { mode: 'single', single: { mode: 'text', questionId: question.id } },
    };
  }

  const nested = [];
  const mappingQuestions = [];
  let title;
  for (const question of questions) {
    if (title === undefined && typeof question.header === 'string' && question.header.length > 0) title = question.header;
    const labels = optionLabels(question);
    const promptBase = typeof question.question === 'string' && question.question.length > 0 ? question.question : 'Question from DSH';
    const detailSuffix = typeof question.detail === 'string' && question.detail.length > 0 ? `\n\n${question.detail}` : '';
    const customAllowed =
      allowCustom === true &&
      question.intent?.kind !== 'plan-review' &&
      question.intent?.kind !== 'approval';
    if (labels.length > 0 && question.multiSelect !== true) {
      nested.push({
        id: question.id,
        prompt: `${promptBase}${detailSuffix}`,
        kind: 'choice',
        options: protocolOptions(question),
        required: false,
        ...(customAllowed ? { allowCustom: true, allowEmpty: true } : {}),
      });
      mappingQuestions.push({ id: question.id, mode: 'choice', options: labels, allowCustom: customAllowed });
    } else if (labels.length > 0 && question.multiSelect === true) {
      if (customAllowed) {
        nested.push({
          id: question.id,
          prompt: `${promptBase}${detailSuffix}`,
          kind: 'choice',
          options: protocolOptions(question),
          required: false,
          multiSelect: true,
          allowCustom: true,
          allowEmpty: true,
        });
        mappingQuestions.push({ id: question.id, mode: 'multi-choice', options: labels, allowCustom: true });
      } else {
        const guide = `Options: ${labels.join(', ')}. Name one or more options (separate with commas), or type your own answer.`;
        nested.push({
          id: question.id,
          prompt: `${promptBase}${detailSuffix}\n\n${guide}`,
          kind: 'text',
          required: false,
          allowEmpty: true,
        });
        mappingQuestions.push({ id: question.id, mode: 'multi-text', options: labels });
      }
    } else {
      nested.push({
        id: question.id,
        prompt: `${promptBase}${detailSuffix}`,
        kind: detailSuffix.length > 0 ? 'editor' : 'text',
        required: false,
        allowEmpty: true,
      });
      mappingQuestions.push({ id: question.id, mode: 'text' });
    }
  }
  return {
    event: 'user-questions/request',
    interaction: {
      id,
      kind: 'questions',
      title: title ?? 'Questions',
      prompt: `${questions.length} questions from DSH`,
      questions: nested,
      createdAt: now,
    },
    mapping: { mode: 'batch', questions: mappingQuestions },
  };
}

function cleanCustom(value) {
  return typeof value === 'string' ? value.trim() : '';
}

function answerForMapping(mode, options, entry) {
  if (mode === 'choice') {
    const custom = cleanCustom(entry?.custom);
    if (custom.length > 0) return { selected: [], custom };
    if (typeof entry?.optionId === 'string' && entry.optionId.length > 0) {
      return { selected: [entry.optionId] };
    }
    return { selected: [], custom: undefined, skipped: true };
  }
  if (mode === 'multi-choice') {
    const custom = cleanCustom(entry?.custom);
    const selected = Array.isArray(entry?.selected)
      ? entry.selected.filter((label) => typeof label === 'string')
      : (typeof entry?.optionId === 'string' && entry.optionId.length > 0 ? [entry.optionId] : []);
    if (selected.length === 0 && custom.length === 0) return { selected: [], skipped: true };
    return compact({ selected, ...(custom.length > 0 ? { custom } : {}) });
  }
  const text = typeof entry?.text === 'string' ? entry.text : '';
  if (mode === 'multi-text') {
    const parsed = parseMultiChoice(text, options ?? []);
    if (parsed.selected.length === 0 && parsed.custom === undefined) return { selected: [], skipped: true };
    return compact({ selected: parsed.selected, custom: parsed.custom });
  }
  const trimmed = text.trim();
  if (trimmed.length === 0) return { selected: [], skipped: true };
  return { selected: [], custom: trimmed };
}

/**
 * Translate a normalized AgentLAN answer into the DSH user-questions answer
 * batch. The normalized answer is expected to have passed shared validation.
 */
export function questionAnswerToDsh(mapping, answer) {
  if (!mapping || typeof mapping !== 'object') throw new TypeError('question mapping is required');
  if (mapping.mode === 'single') {
    const single = mapping.single;
    const result = answerForMapping(single.mode, single.options, answer);
    const item = compact({
      id: single.questionId,
      selected: result.selected ?? [],
      ...(result.custom !== undefined ? { custom: result.custom } : {}),
    });
    return { answers: [item] };
  }
  const entries = new Map();
  for (const entry of Array.isArray(answer?.answers) ? answer.answers : []) {
    if (entry && typeof entry.questionId === 'string') entries.set(entry.questionId, entry);
  }
  const answers = [];
  for (const question of mapping.questions) {
    const entry = entries.get(question.id);
    if (!entry) {
      answers.push(skippedAnswer(question.id));
      continue;
    }
    const result = answerForMapping(question.mode, question.options, entry);
    answers.push(
      compact({
        id: question.id,
        selected: result.selected ?? [],
        ...(result.custom !== undefined ? { custom: result.custom } : {}),
      }),
    );
  }
  return { answers };
}

function singleDshAnswerToNormalized(mode, single, item) {
  if (!item) return {};
  const custom = cleanCustom(item.custom);
  if (mode === 'choice') {
    if (custom.length > 0) return single.allowCustom === false ? { text: custom } : { custom };
    const selected = Array.isArray(item.selected) ? item.selected : [];
    const first = selected.find((label) => (single.options ?? []).includes(label));
    if (first !== undefined) return { optionId: first };
    return single.allowCustom === false ? { text: '' } : { selected: [] };
  }
  if (mode === 'multi-choice') {
    const selected = (Array.isArray(item.selected) ? item.selected : []).filter((label) => (single.options ?? []).includes(label));
    if (selected.length === 0 && custom.length === 0) return { selected: [] };
    return compact({ selected, ...(custom.length > 0 ? { custom } : {}) });
  }
  if (mode === 'multi-text') {
    const parts = [...(Array.isArray(item.selected) ? item.selected : []), ...(typeof item.custom === 'string' && item.custom.length > 0 ? [item.custom] : [])];
    return { text: parts.join(', ') };
  }
  return { text: typeof item.custom === 'string' ? item.custom : '' };
}

/**
 * Translate a DSH user-questions answer (for example one typed in the DSH web
 * UI) into a best-effort normalized AgentLAN answer for the resolved event.
 */
export function questionAnswerFromDsh(mapping, dshAnswer) {
  if (!mapping || typeof mapping !== 'object') return { text: '' };
  const items = new Map();
  for (const item of Array.isArray(dshAnswer?.answers) ? dshAnswer.answers : []) {
    if (item && typeof item.id === 'string') {
      items.set(item.id, {
        id: item.id,
        selected: Array.isArray(item.selected) ? item.selected.filter((label) => typeof label === 'string') : [],
        ...(typeof item.custom === 'string' ? { custom: item.custom } : {}),
      });
    }
  }
  if (mapping.mode === 'single') {
    const single = mapping.single;
    return singleDshAnswerToNormalized(single.mode, single, items.get(single.questionId));
  }
  const answers = [];
  for (const question of mapping.questions) {
    const item = items.get(question.id);
    if (!item) continue;
    if (question.mode === 'choice') {
      const custom = cleanCustom(item.custom);
      if (custom.length > 0) {
        answers.push(question.allowCustom === false
          ? { questionId: question.id, text: custom }
          : { questionId: question.id, custom });
        continue;
      }
      const selected = item.selected.find((label) => (question.options ?? []).includes(label));
      if (selected !== undefined) answers.push({ questionId: question.id, optionId: selected });
      continue;
    }
    if (question.mode === 'multi-choice') {
      const selected = item.selected.filter((label) => (question.options ?? []).includes(label));
      const custom = cleanCustom(item.custom);
      if (selected.length === 0 && custom.length === 0) continue;
      answers.push(compact({ questionId: question.id, selected, ...(custom.length > 0 ? { custom } : {}) }));
      continue;
    }
    if (question.mode === 'multi-text') {
      const parts = [...item.selected, ...(typeof item.custom === 'string' && item.custom.length > 0 ? [item.custom] : [])];
      if (parts.length > 0) answers.push({ questionId: question.id, text: parts.join(', ') });
      continue;
    }
    if (typeof item.custom === 'string' && item.custom.length > 0) answers.push({ questionId: question.id, text: item.custom });
  }
  return { answers };
}

/**
 * Parse a DSH `user-question-reply` user message (the durable record written
 * when a continued timed question is answered outside the foreground wait).
 *
 * @param {object} message DSH UserMessage
 * @returns {{ callId: string, answers: Array<{ id: string, selected: string[], custom?: string }> } | null}
 */
export function parseQuestionReply(message) {
  if (!message || typeof message !== 'object') return null;
  if (message.source?.kind !== 'user-question-reply') return null;
  const callId = message.source.callId;
  if (typeof callId !== 'string' || callId.length === 0) return null;
  const content = Array.isArray(message.content) ? message.content : [];
  const text = content
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('');
  if (text.trim().length === 0) return { callId, answers: [] };
  try {
    const payload = JSON.parse(text);
    if (!payload || typeof payload !== 'object' || payload.callId !== callId || !Array.isArray(payload.answers)) {
      return { callId, answers: [] };
    }
    const answers = [];
    for (const item of payload.answers) {
      if (!item || typeof item.id !== 'string') continue;
      answers.push(
        compact({
          id: item.id,
          selected: Array.isArray(item.selected) ? item.selected.filter((label) => typeof label === 'string') : [],
          custom: typeof item.custom === 'string' ? item.custom : undefined,
        }),
      );
    }
    return { callId, answers };
  } catch {
    return { callId, answers: [] };
  }
}

/** Deterministic interaction id for one DSH user-question request. */
export function questionInteractionId(request, randomSuffix) {
  const callId = request?.wait?.callId ?? request?.questions?.[0]?.intent?.callId;
  if (typeof callId === 'string' && callId.length > 0) return `dsh_question_${callId}`;
  return `dsh_question_${randomSuffix}`;
}
