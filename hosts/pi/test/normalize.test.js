import test from 'node:test';
import assert from 'node:assert/strict';
import {
  cancelInteractionRecord,
  imageAttachments,
  mapExtensionUiRequest,
  normalizeAssistantMessage,
  normalizeUserMessage,
  parseToolArguments,
  piModelId,
  routeInteractionAnswer,
  toolOutputText,
  toolResultText,
} from '../src/normalize.js';
import { advanceStreamText, composePromptText } from '../src/pi-session.js';

test('advanceStreamText keeps text monotonic', () => {
  assert.deepEqual(advanceStreamText('', 'Hello'), { text: 'Hello', delta: 'Hello' });
  assert.deepEqual(advanceStreamText('Hello', 'Hello world'), { text: 'Hello world', delta: ' world' });
  assert.deepEqual(advanceStreamText('Hello world', 'Hello'), { text: 'Hello world', delta: '' });
  assert.deepEqual(advanceStreamText('Hello', 'Other'), { text: 'HelloOther', delta: 'Other' });
});

test('composePromptText appends general file path references', () => {
  const attachment = { workspacePath: '.agentlan/uploads/s1/up_x-report.txt', name: 'report.txt', id: 'up_x' };
  assert.equal(composePromptText('Please read', []), 'Please read');
  assert.equal(composePromptText('', []), '');
  const composed = composePromptText('Please read', [attachment]);
  assert.match(composed, /^Please read\n\nAttached files:\n- \.agentlan\/uploads\/s1\/up_x-report\.txt$/);
  assert.equal(composePromptText('   ', [attachment]), 'Attached files:\n- .agentlan/uploads/s1/up_x-report.txt');
});

test('piModelId handles model objects and assistant messages', () => {
  assert.equal(piModelId({ id: 'stub-model', provider: 'stub' }), 'stub/stub-model');
  assert.equal(piModelId({ model: 'stub-model', provider: 'stub' }), 'stub/stub-model');
  assert.equal(piModelId({ id: 'bare' }), 'bare');
  assert.equal(piModelId(null), undefined);
});

test('imageAttachments describes images without exposing base64 data', () => {
  const data = Buffer.from('hello image').toString('base64');
  const attachments = imageAttachments([
    { type: 'text', text: 'look' },
    { type: 'image', data, mimeType: 'image/png' },
    { type: 'image', data, mimeType: 'image/jpeg' },
  ], 'prefix');
  assert.equal(attachments.length, 2);
  assert.deepEqual(attachments[0], { id: 'prefix_1', name: 'image-1.png', mime: 'image/png', size: 11, kind: 'image' });
  assert.equal(attachments[1].name, 'image-2.jpg');
  assert.equal(JSON.stringify(attachments).includes(data), false);
  assert.equal(imageAttachments([{ type: 'text', text: 'no images' }]), undefined);
});

test('normalizeUserMessage keeps text and image attachments', () => {
  const data = Buffer.from('abc').toString('base64');
  const item = normalizeUserMessage(
    { role: 'user', content: [{ type: 'text', text: 'Hi' }, { type: 'image', data, mimeType: 'image/png' }], timestamp: 1234 },
    { idBase: 'u_1' },
  );
  assert.equal(item.id, 'u_1');
  assert.equal(item.text, 'Hi');
  assert.equal(item.createdAt, 1234);
  assert.equal(item.attachments.length, 1);
  assert.equal(item.attachments[0].kind, 'image');
});

test('normalizeAssistantMessage maps thinking, text and tool calls', () => {
  const result = normalizeAssistantMessage({
    role: 'assistant',
    provider: 'stub',
    model: 'stub-model',
    content: [
      { type: 'thinking', thinking: 'Plan' },
      { type: 'text', text: 'Answer' },
      { type: 'toolCall', id: 'call_1', name: 'bash', arguments: { command: 'ls' } },
    ],
    stopReason: 'toolUse',
    timestamp: 2000,
  }, { idBase: 'a_e1' });
  assert.equal(result.items.length, 3);
  assert.equal(result.items[0].kind, 'thinking');
  assert.equal(result.items[0].text, 'Plan');
  assert.equal(result.items[0].model, 'stub/stub-model');
  assert.equal(result.items[1].kind, 'message');
  assert.equal(result.items[1].text, 'Answer');
  assert.equal(result.items[2].kind, 'tool');
  assert.equal(result.items[2].id, 'tool_call_1');
  assert.deepEqual(result.items[2].tool, {
    callId: 'call_1',
    name: 'bash',
    input: { command: 'ls' },
    status: 'running',
  });
  assert.equal(result.status, 'complete');
});

test('normalizeAssistantMessage marks errors and creates an error item only when empty', () => {
  const empty = normalizeAssistantMessage({
    role: 'assistant',
    provider: 'stub',
    model: 'stub-model',
    content: [],
    stopReason: 'error',
    errorMessage: 'Provider failed.',
    timestamp: 3000,
  }, { idBase: 'a_e2' });
  assert.equal(empty.items.length, 1);
  assert.equal(empty.items[0].kind, 'error');
  assert.equal(empty.items[0].text, 'Provider failed.');
  const partial = normalizeAssistantMessage({
    role: 'assistant',
    provider: 'stub',
    model: 'stub-model',
    content: [{ type: 'text', text: 'Partial' }],
    stopReason: 'error',
    errorMessage: 'Provider failed.',
  }, { idBase: 'a_e3' });
  assert.equal(partial.items[0].status, 'failed');
  assert.equal(partial.items.some((item) => item.kind === 'error'), false);
  const aborted = normalizeAssistantMessage({
    role: 'assistant', provider: 'stub', model: 'stub-model', content: [{ type: 'text', text: 'Cut' }], stopReason: 'aborted',
  }, { idBase: 'a_e4' });
  assert.equal(aborted.items[0].status, 'stopped');
});

test('tool helpers extract text and parse arguments', () => {
  assert.equal(toolResultText([{ type: 'text', text: 'a' }, { type: 'image' }, { type: 'text', text: 'b' }]), 'a\n[image]\nb');
  assert.equal(toolResultText('plain'), 'plain');
  assert.equal(toolOutputText({ content: [{ type: 'text', text: 'out' }] }), 'out');
  assert.equal(toolOutputText({ text: 'direct' }), 'direct');
  assert.equal(toolOutputText(null), '');
  assert.deepEqual(parseToolArguments('{"command":"ls"}'), { command: 'ls' });
  assert.equal(parseToolArguments('{bad'), undefined);
  assert.deepEqual(parseToolArguments('42'), { value: 42 });
});

test('mapExtensionUiRequest maps confirm with yes/no options and routes the answer', () => {
  const now = 1_000;
  const mapped = mapExtensionUiRequest({
    type: 'extension_ui_request',
    id: 'ui-1',
    method: 'confirm',
    title: 'Allow tool?',
    message: 'Run a dangerous command?',
  }, { id: 'i_1', now });
  assert.equal(mapped.interaction.id, 'i_1');
  assert.equal(mapped.interaction.kind, 'confirm');
  assert.equal(mapped.interaction.title, 'Allow tool?');
  assert.equal(mapped.interaction.prompt, 'Run a dangerous command?');
  assert.deepEqual(mapped.interaction.options, [{ id: 'yes', label: 'Yes' }, { id: 'no', label: 'No' }]);
  assert.equal(mapped.interaction.createdAt, now);
  assert.equal(mapped.interaction.expiresAt, undefined);
  assert.deepEqual(routeInteractionAnswer(mapped.route, { optionId: 'yes' }), {
    type: 'extension_ui_response', id: 'ui-1', confirmed: true,
  });
  assert.deepEqual(routeInteractionAnswer(mapped.route, { optionId: 'no' }), {
    type: 'extension_ui_response', id: 'ui-1', confirmed: false,
  });
  assert.deepEqual(cancelInteractionRecord(mapped.route), {
    type: 'extension_ui_response', id: 'ui-1', cancelled: true,
  });
});

test('mapExtensionUiRequest maps select, input and editor dialogs', () => {
  const select = mapExtensionUiRequest({
    type: 'extension_ui_request', id: 'ui-2', method: 'select', title: 'Choose', options: ['Alpha', 'Beta'], timeout: 500,
  }, { id: 'i_2', now: 1000 });
  assert.equal(select.interaction.kind, 'choice');
  assert.equal(select.interaction.allowCustom, undefined);
  assert.equal(select.interaction.multiSelect, undefined);
  assert.deepEqual(select.interaction.options, [
    { id: 'opt_0', label: 'Alpha' },
    { id: 'opt_1', label: 'Beta' },
  ]);
  assert.equal(select.interaction.expiresAt, 1500);
  assert.deepEqual(routeInteractionAnswer(select.route, { optionId: 'opt_1' }), {
    type: 'extension_ui_response', id: 'ui-2', value: 'Beta',
  });

  const input = mapExtensionUiRequest({
    type: 'extension_ui_request', id: 'ui-3', method: 'input', title: 'Your name', placeholder: 'type here',
  }, { id: 'i_3', now: 1000 });
  assert.equal(input.interaction.kind, 'text');
  assert.equal(input.interaction.allowEmpty, true);
  assert.match(input.interaction.detail, /Placeholder: type here/);
  assert.deepEqual(routeInteractionAnswer(input.route, { text: 'Ada' }), {
    type: 'extension_ui_response', id: 'ui-3', value: 'Ada',
  });

  const editor = mapExtensionUiRequest({
    type: 'extension_ui_request', id: 'ui-4', method: 'editor', title: 'Edit notes', prefill: 'line 1\nline 2',
  }, { id: 'i_4', now: 1000 });
  assert.equal(editor.interaction.kind, 'editor');
  assert.equal(editor.interaction.defaultValue, 'line 1\nline 2');
  assert.equal(editor.interaction.allowEmpty, true);
  assert.deepEqual(routeInteractionAnswer(editor.route, { text: 'changed' }), {
    type: 'extension_ui_response', id: 'ui-4', value: 'changed',
  });
});

test('mapExtensionUiRequest ignores fire-and-forget methods and cancels unusable selects', () => {
  for (const method of ['notify', 'setStatus', 'setWidget', 'setTitle', 'set_editor_text']) {
    assert.equal(mapExtensionUiRequest({ type: 'extension_ui_request', id: 'ui-x', method }, { id: 'i_x' }), null);
  }
  const tooSmall = mapExtensionUiRequest({
    type: 'extension_ui_request', id: 'ui-5', method: 'select', title: 'Only one', options: ['Solo'],
  }, { id: 'i_5' });
  assert.equal(tooSmall.cancel, true);
  assert.equal(tooSmall.interaction, undefined);
  assert.deepEqual(cancelInteractionRecord(tooSmall.route), {
    type: 'extension_ui_response', id: 'ui-5', cancelled: true,
  });
});
