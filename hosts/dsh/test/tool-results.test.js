import test from 'node:test';
import assert from 'node:assert/strict';
import {
  TOOL_OUTPUT_MAX_CHARS,
  boundToolOutput,
  extractToolAttachments,
  normalizeToolResult,
} from '../src/tool-results.js';

test('tool attachments extract metadata only from image and file blocks', () => {
  const attachments = extractToolAttachments([
    { type: 'text', text: 'rendered 2 pages' },
    {
      type: 'image',
      attachment: { attachmentId: 'sha256:img', mediaType: 'image/webp', bytes: 44, width: 1, height: 1, name: 'pixel.png' },
    },
    {
      type: 'file',
      attachment: { attachmentId: 'sha256:file', name: 'report.pdf', bytes: 1024 },
    },
    { type: 'image', attachment: { mediaType: 'image/png', bytes: 1 } },
    { type: 'image' },
    'not-a-block',
  ]);
  assert.deepEqual(attachments, [
    { id: 'sha256:img', name: 'pixel.png', mime: 'image/webp', size: 44, kind: 'image' },
    { id: 'sha256:file', name: 'report.pdf', mime: 'application/octet-stream', size: 1024, kind: 'file' },
  ]);
  assert.deepEqual(extractToolAttachments(undefined), []);
});

test('normalizeToolResult joins text, extracts attachments and caps oversized output', () => {
  const plain = normalizeToolResult({
    message: { content: [{ type: 'text', text: 'one' }, { type: 'reasoning', text: 'ignored' }, { type: 'text', text: 'two' }] },
  });
  assert.deepEqual(plain, { text: 'onetwo', attachments: [] });

  const empty = normalizeToolResult({
    message: { isError: true, content: [] },
    error: { name: 'FsError', code: 'ENOENT', reason: 'That file does not exist.' },
  });
  assert.deepEqual(empty, { text: 'That file does not exist.', attachments: [] });

  const withImage = normalizeToolResult({
    message: {
      content: [
        { type: 'text', text: '<path>/tmp/a.png</path>' },
        { type: 'image', attachment: { attachmentId: 'sha256:x', mediaType: 'image/png', bytes: 10, name: 'a.png' } },
      ],
    },
  });
  assert.equal(withImage.text, '<path>/tmp/a.png</path>');
  assert.deepEqual(withImage.attachments, [{ id: 'sha256:x', name: 'a.png', mime: 'image/png', size: 10, kind: 'image' }]);

  assert.equal(TOOL_OUTPUT_MAX_CHARS, 262144);
  const small = boundToolOutput('short');
  assert.deepEqual(small, { text: 'short', truncated: false });
  const big = 'x'.repeat(TOOL_OUTPUT_MAX_CHARS + 5);
  const bounded = normalizeToolResult({ message: { content: [{ type: 'text', text: big }] } });
  assert.equal(bounded.outputTruncated, true);
  assert.equal(bounded.outputSize, big.length);
  assert.ok(bounded.text.startsWith('x'.repeat(TOOL_OUTPUT_MAX_CHARS)));
  assert.match(bounded.text, new RegExp(`\\[Output truncated by AgentLAN: showing first ${TOOL_OUTPUT_MAX_CHARS} of ${big.length} characters\\.\\]$`));
  assert.equal(bounded.text.length, TOOL_OUTPUT_MAX_CHARS + '\n\n[Output truncated by AgentLAN: showing first 262144 of 262149 characters.]'.length);
});
