/**
 * DSH `tool/result` normalization for the additive v1.6 tool fields.
 *
 * - Text blocks are joined unchanged.
 * - Image/file content blocks become metadata-only `tool.attachments` entries
 *   (never bytes or storage paths).
 * - Oversized text is capped for the protocol and marked with an in-text
 *   truncation notice plus `outputTruncated` / `outputSize`.
 * - When a failed result carries no text blocks, its user-facing `error.reason`
 *   is used as the output so the phone shows why the tool failed.
 */

/** Protocol safety bound for one tool result's displayed text, in UTF-16 code units. */
export const TOOL_OUTPUT_MAX_CHARS = 262144;

function isObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

/** Concatenate the text blocks of a DSH message/content list. */
export function joinTextBlocks(content) {
  if (!Array.isArray(content)) return '';
  return content
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('');
}

/**
 * Extract metadata-only attachment descriptors from a DSH tool result content
 * list. Image references carry mediaType/bytes; file references carry
 * name/bytes. Invalid or empty references are skipped.
 */
export function extractToolAttachments(content) {
  if (!Array.isArray(content)) return [];
  const attachments = [];
  for (const block of content) {
    if (!isObject(block) || !isObject(block.attachment)) continue;
    const ref = block.attachment;
    const id = typeof ref.attachmentId === 'string' && ref.attachmentId.length > 0 ? ref.attachmentId : undefined;
    if (!id) continue;
    const bytes = typeof ref.bytes === 'number' && Number.isFinite(ref.bytes) && ref.bytes >= 0 ? ref.bytes : 0;
    if (block.type === 'image') {
      const mime = typeof ref.mediaType === 'string' && ref.mediaType.length > 0 ? ref.mediaType : 'image/*';
      const name = typeof ref.name === 'string' && ref.name.length > 0 ? ref.name : 'image';
      attachments.push({ id, name, mime, size: bytes, kind: 'image' });
    } else if (block.type === 'file') {
      const name = typeof ref.name === 'string' && ref.name.length > 0 ? ref.name : 'file';
      attachments.push({ id, name, mime: 'application/octet-stream', size: bytes, kind: 'file' });
    }
  }
  return attachments;
}

/**
 * Bound one tool output string to the protocol safety cap. The original
 * character count is preserved in the marker and in `outputSize`.
 *
 * @param {string} value
 * @returns {{ text: string, truncated: boolean, outputSize?: number }}
 */
export function boundToolOutput(value) {
  const text = typeof value === 'string' ? value : '';
  if (text.length <= TOOL_OUTPUT_MAX_CHARS) {
    return { text, truncated: false };
  }
  const marker = `\n\n[Output truncated by AgentLAN: showing first ${TOOL_OUTPUT_MAX_CHARS} of ${text.length} characters.]`;
  return {
    text: `${text.slice(0, TOOL_OUTPUT_MAX_CHARS)}${marker}`,
    truncated: true,
    outputSize: text.length,
  };
}

/**
 * Normalize one DSH `tool/result` event's user-visible result fields.
 *
 * @param {{ message?: { content?: unknown[], isError?: boolean }, error?: { reason?: string } }} [input]
 * @returns {{ text: string, attachments: object[], outputTruncated?: true, outputSize?: number }}
 */
export function normalizeToolResult({ message, error } = {}) {
  const content = message && Array.isArray(message.content) ? message.content : [];
  let text = joinTextBlocks(content);
  if (text.length === 0 && isObject(error) && typeof error.reason === 'string' && error.reason.trim().length > 0) {
    text = error.reason;
  }
  const attachments = extractToolAttachments(content);
  const bounded = boundToolOutput(text);
  return {
    text: bounded.text,
    attachments,
    ...(bounded.truncated ? { outputTruncated: true, outputSize: bounded.outputSize } : {}),
  };
}
