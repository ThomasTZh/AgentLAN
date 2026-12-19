/**
 * Normalization helpers: Pi messages/interactions to AgentLAN models.
 *
 * Pi RPC values are documented in the Pi coding-agent docs (message-types.md,
 * rpc-extension-ui.md). This module is deliberately side-effect free so both
 * history loading and live event handling can share the same rules.
 */

import { normalizeInteraction } from '../../shared/src/index.js';

const FALLBACK_TIMESTAMP = 0;

/** Collapse runs of whitespace so snippets stay on one line. */
export function collapseWhitespace(value) {
  return String(value ?? '').replace(/\s+/g, ' ').trim();
}

/** Truncate text for titles, previews and search snippets. */
export function truncateText(value, max = 160) {
  const text = String(value ?? '');
  if (text.length <= max) return text;
  return `${text.slice(0, Math.max(0, max - 1)).trimEnd()}…`;
}

/** One-line title/preview snippet from arbitrary text. */
export function textSnippet(value, max = 120) {
  return truncateText(collapseWhitespace(value), max);
}

/** Single-line preview from arbitrary text. */
export function previewSnippet(value, max = 180) {
  return truncateText(collapseWhitespace(value), max);
}

function mimeExtension(mime) {
  const map = {
    'image/png': 'png',
    'image/jpeg': 'jpg',
    'image/webp': 'webp',
    'image/gif': 'gif',
  };
  return map[String(mime ?? '').toLowerCase()] ?? 'img';
}

/** Decode the byte length of base64 image data without keeping the payload. */
function base64ByteLength(data) {
  if (typeof data !== 'string' || data.length === 0) return 0;
  const padding = data.endsWith('==') ? 2 : data.endsWith('=') ? 1 : 0;
  return Math.max(0, Math.floor((data.length * 3) / 4) - padding);
}

/**
 * Convert a Pi message content value (string or content-block array) into
 * display text. Image blocks are not inlined; use imageAttachments() for them.
 */
export function contentToText(content, { separator = '\n' } = {}) {
  if (typeof content === 'string') return content;
  if (!Array.isArray(content)) return '';
  const parts = [];
  for (const block of content) {
    if (!block || typeof block !== 'object') continue;
    if (block.type === 'text' && typeof block.text === 'string') parts.push(block.text);
  }
  return parts.join(separator);
}

/**
 * Build Attachment descriptors for image content blocks without exposing the
 * base64 payload in the normalized transcript.
 */
export function imageAttachments(content, idPrefix = 'pi_image') {
  if (!Array.isArray(content)) return undefined;
  const attachments = [];
  let index = 0;
  for (const block of content) {
    if (!block || typeof block !== 'object' || block.type !== 'image') continue;
    const mime = typeof block.mimeType === 'string' && block.mimeType.length > 0 ? block.mimeType : 'image/png';
    index += 1;
    attachments.push({
      id: `${idPrefix}_${index}`,
      name: `image-${index}.${mimeExtension(mime)}`,
      mime,
      size: base64ByteLength(block.data),
      kind: 'image',
    });
  }
  return attachments.length > 0 ? attachments : undefined;
}

/** Extract the display text of a Pi ToolResultMessage content value. */
export function toolResultText(content) {
  if (typeof content === 'string') return content;
  if (!Array.isArray(content)) return '';
  const parts = [];
  for (const block of content) {
    if (!block || typeof block !== 'object') continue;
    if (block.type === 'text' && typeof block.text === 'string') parts.push(block.text);
    else if (block.type === 'image') parts.push('[image]');
  }
  return parts.join('\n');
}

/** Extract text from a Pi tool partialResult/result value. */
export function toolOutputText(result) {
  if (result === undefined || result === null) return '';
  if (typeof result === 'string') return result;
  if (typeof result === 'object') {
    if (typeof result.text === 'string') return result.text;
    if (result.content !== undefined) return toolResultText(result.content);
  }
  return '';
}

/** Parse accumulated toolcall argument JSON when it is complete. */
export function parseToolArguments(jsonText) {
  if (typeof jsonText !== 'string' || jsonText.trim().length === 0) return undefined;
  try {
    const parsed = JSON.parse(jsonText);
    if (parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)) return parsed;
    return { value: parsed };
  } catch {
    return undefined;
  }
}

/** Pi model catalog id: provider/modelId when a provider is known. */
export function piModelId(model) {
  if (!model || typeof model !== 'object') return undefined;
  const id = typeof model.id === 'string' && model.id.length > 0
    ? model.id
    : typeof model.model === 'string' && model.model.length > 0
      ? model.model
      : undefined;
  const provider = typeof model.provider === 'string' && model.provider.length > 0 ? model.provider : undefined;
  if (!id) return provider;
  if (!provider) return id;
  return `${provider}/${id}`;
}

/** Human label for a Pi thinking level. */
export function thinkingLabel(level) {
  const labels = {
    off: 'Off',
    minimal: 'Minimal',
    low: 'Low',
    medium: 'Medium',
    high: 'High',
    xhigh: 'Extra high',
    max: 'Max',
  };
  return labels[level] ?? String(level);
}

/**
 * Normalize a Pi assistant message's content blocks into AgentLAN transcript
 * items. Tool-call blocks become tool items with status running; callers merge
 * later tool results into the same item ids.
 *
 * @param {object} message Pi AssistantMessage
 * @param {{ idBase: string, createdAt?: number, model?: string, status?: string, runId?: string }} options
 * @returns {Array<object>} items and toolCalls metadata
 */
export function normalizeAssistantMessage(message, { idBase, createdAt, model, runId } = {}) {
  const timestamp = typeof createdAt === 'number' ? createdAt : timestampOf(message, FALLBACK_TIMESTAMP);
  const status = message?.stopReason === 'error'
    ? 'failed'
    : message?.stopReason === 'aborted'
      ? 'stopped'
      : 'complete';
  const items = [];
  const toolCalls = [];
  const blocks = Array.isArray(message?.content) ? message.content : [];
  const modelId = model ?? piModelId(message);
  let index = 0;
  for (const block of blocks) {
    if (!block || typeof block !== 'object') continue;
    if (block.type === 'thinking') {
      items.push(compactItem({
        id: `${idBase}_k${index}`,
        role: 'assistant',
        kind: 'thinking',
        text: typeof block.thinking === 'string' ? block.thinking : '',
        createdAt: timestamp,
        status,
        model: modelId,
        runId,
      }));
    } else if (block.type === 'text') {
      items.push(compactItem({
        id: `${idBase}_a${index}`,
        role: 'assistant',
        kind: 'message',
        text: typeof block.text === 'string' ? block.text : '',
        createdAt: timestamp,
        status,
        model: modelId,
        runId,
      }));
    } else if (block.type === 'toolCall') {
      const item = compactItem({
        id: toolItemId(block.id ?? `${idBase}_tc${index}`),
        role: 'assistant',
        kind: 'tool',
        text: '',
        createdAt: timestamp,
        status: status === 'failed' || status === 'stopped' ? status : undefined,
        model: modelId,
        runId,
        tool: compactItem({
          callId: typeof block.id === 'string' ? block.id : undefined,
          name: typeof block.name === 'string' && block.name.length > 0 ? block.name : 'tool',
          input: block.arguments,
          output: undefined,
          status: 'running',
        }),
      });
      items.push(item);
      toolCalls.push({ callId: block.id, itemId: item.id });
    }
    index += 1;
  }
  if (status === 'failed' && items.length === 0 && typeof message?.errorMessage === 'string' && message.errorMessage.length > 0) {
    items.push(errorItem({ id: `${idBase}_err`, text: message.errorMessage, createdAt: timestamp, runId }));
  }
  return { items, toolCalls, status };
}

/** Build an error transcript item. */
export function errorItem({ id, text, createdAt, runId, status = 'complete' }) {
  return compactItem({
    id,
    role: 'system',
    kind: 'error',
    text: text && String(text).length > 0 ? String(text) : 'The model request failed.',
    createdAt: typeof createdAt === 'number' ? createdAt : Date.now(),
    status,
    runId,
  });
}

/** Normalize a Pi UserMessage into one AgentLAN user item. */
export function normalizeUserMessage(message, { idBase, createdAt, runId, attachments } = {}) {
  const timestamp = typeof createdAt === 'number' ? createdAt : timestampOf(message, FALLBACK_TIMESTAMP);
  const content = message?.content;
  const text = contentToText(content);
  return compactItem({
    id: idBase,
    role: 'user',
    kind: 'message',
    text,
    createdAt: timestamp,
    status: 'complete',
    runId,
    attachments: attachments ?? imageAttachments(content, `pi_image_${idBase}`),
  });
}

/** Stable transcript id for a Pi tool call. */
export function toolItemId(callId) {
  return `tool_${String(callId)}`;
}

/** Pi message timestamp fallback. */
export function timestampOf(message, fallback = Date.now()) {
  if (message && typeof message.timestamp === 'number' && Number.isFinite(message.timestamp)) return message.timestamp;
  return fallback;
}

function compactItem(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

// ------------------------------------------------------------ interactions

function stringOrUndefined(value) {
  return typeof value === 'string' && value.length > 0 ? value : undefined;
}

/**
 * Map a Pi `extension_ui_request` dialog to an AgentLAN interaction plus the
 * metadata needed to route the answer back to the live child.
 *
 * Fire-and-forget methods (notify, setStatus, setWidget, setTitle,
 * set_editor_text) return null and need no response.
 *
 * @param {object} record Pi extension_ui_request record
 * @param {{ id: string, now?: number }} options
 * @returns {{ interaction: object, route: object } | { cancel: true, route: object } | null}
 */
export function mapExtensionUiRequest(record, { id, now = Date.now() } = {}) {
  if (!record || typeof record !== 'object') return null;
  const method = record.method;
  const requestId = typeof record.id === 'string' ? record.id : undefined;
  if (method !== 'confirm' && method !== 'select' && method !== 'input' && method !== 'editor') return null;
  if (requestId === undefined) return null;

  const timeout = typeof record.timeout === 'number' && Number.isFinite(record.timeout) && record.timeout > 0
    ? record.timeout
    : undefined;
  const expiresAt = timeout !== undefined ? now + timeout : undefined;
  const title = stringOrUndefined(record.title);

  if (method === 'confirm') {
    const prompt = stringOrUndefined(record.message) ?? title ?? 'Confirm?';
    const interaction = normalizeInteraction({
      id,
      kind: 'confirm',
      title: title ?? 'Confirm',
      prompt,
      options: [
        { id: 'yes', label: 'Yes' },
        { id: 'no', label: 'No' },
      ],
      createdAt: now,
      expiresAt,
    });
    return { interaction, route: { requestId, method: 'confirm' } };
  }

  if (method === 'select') {
    const labels = Array.isArray(record.options) ? record.options.filter((value) => typeof value === 'string') : [];
    if (labels.length < 2) {
      // The AgentLAN choice model requires at least two options. Do not invent
      // a dialog the client cannot answer; cancel the extension request.
      return { cancel: true, route: { requestId, method: 'select' } };
    }
    const interaction = normalizeInteraction({
      id,
      kind: 'choice',
      title: title ?? 'Choose an option',
      prompt: title ?? 'Choose an option',
      options: labels.map((label, index) => ({ id: `opt_${index}`, label })),
      createdAt: now,
      expiresAt,
    });
    return { interaction, route: { requestId, method: 'select', values: labels } };
  }

  if (method === 'input') {
    const placeholder = stringOrUndefined(record.placeholder);
    const interaction = normalizeInteraction({
      id,
      kind: 'text',
      title: title ?? 'Input',
      prompt: title ?? 'Enter a value',
      detail: placeholder !== undefined ? `Placeholder: ${placeholder}` : undefined,
      allowEmpty: true,
      createdAt: now,
      expiresAt,
    });
    return { interaction, route: { requestId, method: 'input' } };
  }

  // editor
  const prefill = typeof record.prefill === 'string' ? record.prefill : undefined;
  const interaction = normalizeInteraction({
    id,
    kind: 'editor',
    title: title ?? 'Editor',
    prompt: title ?? 'Edit the content',
    defaultValue: prefill,
    allowEmpty: true,
    createdAt: now,
    expiresAt,
  });
  return { interaction, route: { requestId, method: 'editor' } };
}

/**
 * Build the Pi `extension_ui_response` record for a settled interaction answer.
 *
 * @param {object} route route from mapExtensionUiRequest
 * @param {object} answer normalized answer from InteractionStore
 */
export function routeInteractionAnswer(route, answer) {
  if (!route || typeof route.requestId !== 'string') throw new TypeError('interaction route is missing');
  if (route.method === 'confirm') {
    return {
      type: 'extension_ui_response',
      id: route.requestId,
      confirmed: answer?.optionId === 'yes',
    };
  }
  if (route.method === 'select') {
    const optionId = answer?.optionId;
    const match = /^opt_(\d+)$/.exec(typeof optionId === 'string' ? optionId : '');
    const index = match ? Number(match[1]) : -1;
    const values = Array.isArray(route.values) ? route.values : [];
    if (index < 0 || index >= values.length) throw new TypeError('interaction answer does not map to a select option');
    return { type: 'extension_ui_response', id: route.requestId, value: values[index] };
  }
  // input / editor
  return { type: 'extension_ui_response', id: route.requestId, value: typeof answer?.text === 'string' ? answer.text : '' };
}

/** Build the Pi cancellation record for a pending dialog. */
export function cancelInteractionRecord(route) {
  if (!route || typeof route.requestId !== 'string') return null;
  return { type: 'extension_ui_response', id: route.requestId, cancelled: true };
}
