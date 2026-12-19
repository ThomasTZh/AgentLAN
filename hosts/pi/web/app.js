/**
 * AgentLAN Pi desktop page.
 *
 * Renders the loopback-only web client on top of the shared DesktopClient
 * state machine (`client.js`). All host interaction uses the frozen AgentLAN
 * WebSocket protocol; no direct host state is embedded beyond the loopback
 * pairing PIN used to log in.
 */

import { DesktopClient } from './client.js';

const body = document.body;
const pairingPin = body.dataset.pin || '';
const hostName = body.dataset.name || 'Pi host';
const hostVersion = body.dataset.version || '';

const el = {};
for (const id of [
  'connection-status', 'new-chat-button', 'session-search', 'session-list', 'session-empty',
  'empty-state', 'chat-view', 'chat-title', 'chat-meta', 'chat-status', 'error-banner',
  'error-banner-text', 'error-dismiss', 'transcript', 'composer', 'model-picker-wrap',
  'model-select', 'thinking-picker-wrap', 'thinking-select', 'prompt-input', 'send-button',
  'stop-button', 'new-chat-layer', 'interaction-layer',
]) {
  el[id.replace(/-([a-z])/g, (_, letter) => letter.toUpperCase())] = document.getElementById(id);
}

const drafts = new Map();
const interactionDrafts = new Map();

const ui = {
  localError: null,
  sending: false,
  stopping: false,
  modelSignature: null,
  thinkingSignature: null,
  previousSessionForDraft: undefined,
  lastRunId: null,
  lastPendingCount: 0,
  newChatOpen: false,
  newChatLoading: false,
  newChatCreating: false,
  newChatError: null,
  newChatTitle: '',
  newChatWorkspace: null,
  newChatWorkspaces: [],
  newChatBrowse: null,
  newChatSignature: null,
  interactionError: null,
  interactionSignature: null,
  answering: false,
};

// ------------------------------------------------------------------ helpers

function h(tag, props, ...children) {
  const node = document.createElement(tag);
  if (props) {
    for (const [key, value] of Object.entries(props)) {
      if (value === undefined || value === null || value === false) continue;
      if (key === 'class') node.className = value;
      else if (key === 'text') node.textContent = value;
      else if (key === 'dataset') Object.assign(node.dataset, value);
      else if (key.startsWith('on') && typeof value === 'function') node.addEventListener(key.slice(2).toLowerCase(), value);
      else if (key === 'value') node.value = value;
      else if (key === 'disabled' || key === 'hidden' || key === 'open' || key === 'selected' || key === 'checked') node[key] = Boolean(value);
      else node.setAttribute(key, String(value));
    }
  }
  for (const child of children.flat()) {
    if (child === null || child === undefined || child === false) continue;
    node.append(child.nodeType ? child : document.createTextNode(String(child)));
  }
  return node;
}

function formatTime(value) {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '';
  try {
    return new Date(value).toLocaleString();
  } catch {
    return '';
  }
}

function basename(value) {
  if (typeof value !== 'string' || value.length === 0) return '';
  const trimmed = value.replace(/[\\/]+$/, '');
  const index = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
  return index === -1 ? trimmed : trimmed.slice(index + 1);
}

function setLocalError(message) {
  ui.localError = typeof message === 'string' && message.length > 0 ? message : null;
  scheduleRender();
}

function createBrowserTransport(pinValue) {
  return {
    async open({ onMessage, onClose, onError }) {
      const response = await fetch('/agentlan/v1/login', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ pin: pinValue }),
      });
      if (!response.ok) {
        let message = `Login failed (${response.status}).`;
        try {
          const payload = await response.json();
          if (payload && typeof payload.message === 'string') message = payload.message;
        } catch {
          // keep generic message
        }
        throw new Error(message);
      }
      const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
      const ws = new WebSocket(`${scheme}://${location.host}/agentlan/v1/ws`);
      await new Promise((resolve, reject) => {
        const onOpen = () => {
          ws.removeEventListener('error', onOpenError);
          resolve();
        };
        const onOpenError = () => {
          ws.removeEventListener('open', onOpen);
          reject(new Error('WebSocket connection failed.'));
        };
        ws.addEventListener('open', onOpen, { once: true });
        ws.addEventListener('error', onOpenError, { once: true });
      });
      ws.addEventListener('message', (event) => {
        let message;
        try {
          message = JSON.parse(String(event.data));
        } catch {
          return;
        }
        onMessage(message);
      });
      ws.addEventListener('close', (event) => onClose?.({ code: event.code, reason: event.reason }));
      ws.addEventListener('error', () => onError?.(new Error('WebSocket error.')));
      return {
        send(text) {
          ws.send(text);
        },
        close() {
          try {
            ws.close();
          } catch {
            // ignore
          }
        },
      };
    },
  };
}

const client = new DesktopClient(createBrowserTransport(pairingPin), {
  onChange: () => scheduleRender(),
});

// --------------------------------------------------------------- rendering

let renderScheduled = false;

function scheduleRender() {
  if (renderScheduled) return;
  renderScheduled = true;
  const run = () => {
    renderScheduled = false;
    render();
  };
  if (typeof requestAnimationFrame === 'function') requestAnimationFrame(run);
  else setTimeout(run, 0);
}

function render() {
  const state = client.state;
  renderConnection(state);
  renderErrorBanner(state);
  renderSessionList(state);
  renderChatHeader(state);
  renderTranscript(state);
  renderComposer(state);
  renderInteraction(state);
  renderNewChatLayer(state);
  handleCompletionRefresh(state);
}

function renderConnection(state) {
  const labels = {
    idle: 'Connecting…',
    connecting: 'Connecting…',
    connected: 'Connected',
    disconnected: 'Disconnected · Reconnect',
    error: 'Connection error · Retry',
  };
  el.connectionStatus.textContent = labels[state.connection] ?? state.connection;
  el.connectionStatus.dataset.state = state.connection;
  el.connectionStatus.title = state.connection === 'connected'
    ? `Connected to ${hostName}`
    : 'Click to reconnect to the local Pi host.';
  el.newChatButton.disabled = state.connection !== 'connected';
}

function renderErrorBanner(state) {
  const message = ui.localError ?? state.errorBanner?.message ?? null;
  el.errorBanner.hidden = !message;
  el.errorBannerText.textContent = message ?? '';
}

function renderSessionList(state) {
  let entries;
  if (Array.isArray(state.searchResults)) {
    entries = state.searchResults.map((result) => ({
      session: result.session,
      preview: result.snippet,
      matchLabel: result.match === 'title' ? 'title match' : 'message match',
    }));
  } else {
    entries = state.sessions.map((session) => ({
      session,
      preview: session.preview || '',
      matchLabel: null,
    }));
  }
  const items = entries.map(({ session, preview, matchLabel }) => {
    const title = session.title && session.title.length > 0 ? session.title : 'Untitled chat';
    const badges = [];
    if (session.running) badges.push(h('span', { class: 'session-badge running' }, 'Working'));
    if (session.pendingInteractions > 0) badges.push(h('span', { class: 'session-badge pending' }, `${session.pendingInteractions} waiting`));
    if (matchLabel) badges.push(h('span', { class: 'session-badge' }, matchLabel));
    const metaParts = [];
    if (session.workspaceName) metaParts.push(session.workspaceName);
    if (session.model) metaParts.push(session.model);
    const button = h(
      'button',
      {
        class: `session-item${session.id === state.currentSessionId ? ' active' : ''}`,
        type: 'button',
        onclick: () => selectSession(session.id),
      },
      h('span', { class: 'session-top' }, h('span', { class: 'session-title' }, title), ...badges),
      preview ? h('span', { class: 'session-preview' }, preview) : null,
      metaParts.length > 0 ? h('span', { class: 'session-meta' }, metaParts.join(' · ')) : null,
    );
    return h('li', null, button);
  });
  el.sessionList.replaceChildren(...items);
  const isEmpty = entries.length === 0;
  el.sessionEmpty.hidden = !isEmpty;
  el.sessionEmpty.textContent = state.searchResults !== null
    ? 'No chats match this search.'
    : 'No chats yet. Start one with New chat.';
}

function renderChatHeader(state) {
  const showChat = Boolean(state.currentSessionId);
  el.emptyState.hidden = showChat;
  el.chatView.hidden = !showChat;
  if (!showChat) return;
  const session = state.session;
  el.chatTitle.textContent = session && session.title ? session.title : 'Untitled chat';
  const meta = [];
  if (session?.workspaceName) meta.push(session.workspaceName);
  else if (session?.workspaceId) meta.push(session.workspaceId);
  if (session?.model) meta.push(session.model);
  if (session?.thinking) meta.push(`thinking ${session.thinking}`);
  if (session?.updatedAt) meta.push(`updated ${formatTime(session.updatedAt)}`);
  el.chatMeta.textContent = meta.join(' · ');
  let status = null;
  if (state.activeRun) status = { text: 'Working…', state: 'running' };
  else if (state.pendingInteractions.length > 0) {
    status = { text: `${state.pendingInteractions.length} waiting`, state: 'pending' };
  }
  el.chatStatus.hidden = !status;
  if (status) {
    el.chatStatus.textContent = status.text;
    el.chatStatus.dataset.state = status.state;
  }
}

function renderDelivery(item) {
  const delivery = item.delivery;
  if (!delivery) return null;
  let status = null;
  if (delivery.readAt) status = 'read';
  else if (delivery.failedAt) status = 'failed';
  else if (delivery.sentAt) status = 'sent';
  if (!status) return null;
  const wrap = h('span', { class: `delivery ${status}`, title: status === 'read' ? 'Read' : status === 'sent' ? 'Sent' : 'Failed' });
  if (status === 'read') {
    wrap.append(h('span', { class: 'tick sent', 'aria-hidden': 'true' }), h('span', { class: 'tick read', 'aria-hidden': 'true' }), document.createTextNode('Read'));
  } else if (status === 'sent') {
    wrap.append(h('span', { class: 'tick sent', 'aria-hidden': 'true' }), document.createTextNode('Sent'));
  } else {
    wrap.append(h('span', { class: 'tick failed', 'aria-hidden': 'true' }), document.createTextNode('Failed'));
  }
  return wrap;
}

function renderItem(item) {
  if (item.kind === 'thinking') {
    const text = item.text && item.text.length > 0 ? item.text : item.status === 'streaming' ? 'Thinking…' : '';
    return h(
      'div',
      { class: 'item item-thinking' },
      h(
        'details',
        { class: 'thinking', open: item.status === 'streaming' },
        h('summary', null, item.status === 'streaming' ? 'Thinking…' : 'Thinking'),
        h('div', { class: 'item-text' }, text),
      ),
    );
  }
  if (item.kind === 'tool') {
    const tool = item.tool ?? {};
    const status = tool.status ?? 'running';
    const card = h('div', { class: 'tool-card' });
    card.append(
      h(
        'div',
        { class: 'tool-head' },
        h('span', { class: 'tool-name' }, tool.name || 'tool'),
        h('span', { class: `tool-status ${status}` }, item.status === 'stopped' ? 'stopped' : item.status === 'failed' ? 'failed' : status),
      ),
    );
    if (tool.input !== undefined && tool.input !== null) {
      card.append(h('pre', { class: 'tool-input' }, JSON.stringify(tool.input, null, 2)));
    }
    const output = typeof tool.output === 'string' && tool.output.length > 0 ? tool.output : item.text;
    if (output && output.length > 0) card.append(h('pre', { class: 'tool-output' }, output));
    else if (status === 'running') card.append(h('p', { class: 'note' }, 'Running…'));
    return h('div', { class: 'item item-tool' }, card);
  }
  if (item.kind === 'error') {
    return h('div', { class: 'item item-error' }, h('div', { class: 'bubble' }, item.text || 'The model request failed.'));
  }
  if (item.kind === 'notice') {
    return h('div', { class: 'item item-notice' }, h('div', { class: 'bubble' }, item.text || ''));
  }
  if (item.role === 'user') {
    const bubble = h('div', { class: 'bubble' }, item.text || '');
    const wrapper = h('div', { class: 'item item-user' }, bubble);
    if (Array.isArray(item.attachments) && item.attachments.length > 0) {
      wrapper.append(
        h(
          'div',
          { class: 'attachments' },
          ...item.attachments.map((attachment) => h('span', { class: 'attachment', title: attachment.mime || '' }, attachment.name || 'file')),
        ),
      );
    }
    const delivery = renderDelivery(item);
    if (delivery) wrapper.append(h('div', { class: 'item-meta' }, delivery));
    return wrapper;
  }
  const bubbleClass = `bubble${item.status === 'failed' ? ' failed' : item.status === 'stopped' ? ' stopped' : ''}`;
  const wrapper = h('div', { class: 'item item-assistant' }, h('div', { class: bubbleClass }, item.text || ''));
  if (item.status === 'streaming') wrapper.append(h('div', { class: 'item-meta' }, 'Streaming…'));
  return wrapper;
}

function renderTranscript(state) {
  const container = el.transcript;
  const stick = container.scrollHeight - container.scrollTop - container.clientHeight < 90;
  const fragment = document.createDocumentFragment();
  if (state.transcript.length === 0) {
    fragment.append(h('p', { class: 'empty-note' }, 'No messages yet. Send a prompt below.'));
  } else {
    for (const item of state.transcript) fragment.append(renderItem(item));
  }
  container.replaceChildren(fragment);
  if (stick || state.transcript.length <= 1) container.scrollTop = container.scrollHeight;
}

function rebuildSelect(select, entries, desired) {
  select.replaceChildren(...entries.map((entry) => h('option', { value: entry.id }, entry.label)));
  if (desired && !entries.some((entry) => entry.id === desired)) {
    select.append(h('option', { value: desired }, desired));
  }
  select.value = desired && (entries.some((entry) => entry.id === desired) || desired) ? desired : '';
}

function renderComposer(state) {
  const sessionId = state.currentSessionId;
  if (sessionId !== ui.previousSessionForDraft) {
    ui.previousSessionForDraft = sessionId;
    el.promptInput.value = sessionId ? drafts.get(sessionId) ?? '' : '';
  }
  const connected = state.connection === 'connected';
  const running = Boolean(state.activeRun);
  el.promptInput.disabled = !sessionId || !connected;
  el.sendButton.hidden = running;
  el.sendButton.disabled = !sessionId || !connected || ui.sending;
  el.stopButton.hidden = !running;
  el.stopButton.disabled = !sessionId || !connected || ui.stopping;

  const modelSignature = state.models.map((model) => `${model.id}:${model.label}`).join('|');
  if (modelSignature !== ui.modelSignature) {
    ui.modelSignature = modelSignature;
    rebuildSelect(el.modelSelect, state.models.map((model) => ({ id: model.id, label: model.label || model.id })), state.session?.model ?? state.defaultModel);
  }
  const thinkingSignature = state.thinking.map((level) => `${level.id}:${level.label}`).join('|');
  if (thinkingSignature !== ui.thinkingSignature) {
    ui.thinkingSignature = thinkingSignature;
    rebuildSelect(el.thinkingSelect, state.thinking.map((level) => ({ id: level.id, label: level.label || level.id })), state.session?.thinking ?? state.defaultThinking);
  }
  const showModel = state.capabilities.modelPicker === true && state.models.length > 0;
  const showThinking = state.capabilities.thinkingPicker === true && state.thinking.length > 0;
  el.modelPickerWrap.hidden = !showModel;
  el.thinkingPickerWrap.hidden = !showThinking;
  if (showModel) {
    const desired = state.session?.model ?? state.defaultModel ?? '';
    if (document.activeElement !== el.modelSelect) {
      if (desired && ![...el.modelSelect.options].some((option) => option.value === desired)) {
        rebuildSelect(el.modelSelect, state.models.map((model) => ({ id: model.id, label: model.label || model.id })), desired);
      }
      el.modelSelect.value = desired;
    }
    el.modelSelect.disabled = !sessionId || !connected;
  }
  if (showThinking) {
    const desired = state.session?.thinking ?? state.defaultThinking ?? '';
    if (document.activeElement !== el.thinkingSelect) {
      if (desired && ![...el.thinkingSelect.options].some((option) => option.value === desired)) {
        rebuildSelect(el.thinkingSelect, state.thinking.map((level) => ({ id: level.id, label: level.label || level.id })), desired);
      }
      el.thinkingSelect.value = desired;
    }
    el.thinkingSelect.disabled = !sessionId || !connected;
  }
}

function handleCompletionRefresh(state) {
  const runId = state.activeRun?.runId ?? null;
  if (ui.lastRunId !== null && runId === null) {
    client.refreshSessions().catch(() => {});
  }
  ui.lastRunId = runId;
  const pendingCount = state.pendingInteractions.length;
  if (ui.lastPendingCount !== pendingCount) {
    ui.lastPendingCount = pendingCount;
    if (pendingCount === 0) client.refreshSessions().catch(() => {});
  }
}

// --------------------------------------------------------------- actions

async function selectSession(sessionId) {
  setLocalError(null);
  ui.interactionError = null;
  ui.interactionSignature = null;
  try {
    await client.openSession(sessionId);
  } catch (error) {
    setLocalError(error?.message ?? 'Could not open the chat.');
  }
  scheduleRender();
}

async function connectClient() {
  ui.localError = null;
  try {
    await client.connect();
    await client.refreshSessions();
    if (client.state.currentSessionId) {
      try {
        await client.openSession(client.state.currentSessionId);
      } catch {
        // current session may have been deleted; list refresh already happened
      }
    }
  } catch {
    // client state exposes the connection error banner
  }
  scheduleRender();
}

async function onPromptSubmit(event) {
  event.preventDefault();
  if (ui.sending || client.state.activeRun || client.state.connection !== 'connected') return;
  const sessionId = client.state.currentSessionId;
  if (!sessionId) return;
  const text = el.promptInput.value;
  if (text.trim().length === 0) return;
  ui.sending = true;
  ui.localError = null;
  scheduleRender();
  try {
    await client.prompt(text);
    drafts.set(sessionId, '');
    if (client.state.currentSessionId === sessionId) el.promptInput.value = '';
  } catch (error) {
    setLocalError(error?.message ?? 'Could not send the prompt.');
  } finally {
    ui.sending = false;
    scheduleRender();
  }
}

async function onStop() {
  if (ui.stopping) return;
  ui.stopping = true;
  ui.localError = null;
  scheduleRender();
  try {
    await client.stop();
  } catch (error) {
    setLocalError(error?.message ?? 'Could not stop the run.');
  } finally {
    ui.stopping = false;
    scheduleRender();
  }
}

async function onModelChange() {
  const value = el.modelSelect.value;
  if (!value) return;
  ui.localError = null;
  try {
    await client.setModel(value);
  } catch (error) {
    setLocalError(error?.message ?? 'Could not select the model.');
  }
  scheduleRender();
}

async function onThinkingChange() {
  const value = el.thinkingSelect.value;
  if (!value) return;
  ui.localError = null;
  try {
    await client.setThinking(value);
  } catch (error) {
    setLocalError(error?.message ?? 'Could not select the thinking level.');
  }
  scheduleRender();
}

async function onSearchInput() {
  const query = el.sessionSearch.value;
  clearTimeout(ui.searchTimer);
  ui.searchTimer = setTimeout(async () => {
    try {
      if (query.trim().length === 0) {
        await client.searchSessions('');
        await client.refreshSessions();
      } else {
        await client.searchSessions(query);
      }
    } catch (error) {
      setLocalError(error?.message ?? 'Search failed.');
    }
  }, 180);
}

// ------------------------------------------------------------- new chat

function closeNewChat() {
  ui.newChatOpen = false;
  ui.newChatCreating = false;
  ui.newChatError = null;
  ui.newChatSignature = null;
  renderNewChatLayer(client.state);
}

async function openNewChat() {
  if (client.state.connection !== 'connected') {
    setLocalError('Not connected to the Pi host.');
    return;
  }
  ui.newChatOpen = true;
  ui.newChatLoading = true;
  ui.newChatCreating = false;
  ui.newChatError = null;
  ui.newChatTitle = '';
  ui.newChatWorkspace = null;
  ui.newChatWorkspaces = [];
  ui.newChatBrowse = null;
  ui.newChatSignature = null;
  setLocalError(null);
  renderNewChatLayer(client.state);
  try {
    const [workspaces, browse] = await Promise.all([client.workspaceList(), client.workspaceBrowse(undefined)]);
    ui.newChatWorkspaces = Array.isArray(workspaces) ? workspaces : [];
    ui.newChatBrowse = browse;
  } catch (error) {
    ui.newChatError = error?.message ?? 'Could not load workspaces.';
  } finally {
    ui.newChatLoading = false;
    ui.newChatSignature = null;
    renderNewChatLayer(client.state);
  }
}

async function browseNewChat(path) {
  if (ui.newChatLoading) return;
  ui.newChatLoading = true;
  ui.newChatError = null;
  ui.newChatWorkspace = null;
  ui.newChatSignature = null;
  renderNewChatLayer(client.state);
  try {
    ui.newChatBrowse = await client.workspaceBrowse(path);
  } catch (error) {
    ui.newChatError = error?.message ?? 'Could not browse that folder.';
  } finally {
    ui.newChatLoading = false;
    ui.newChatSignature = null;
    renderNewChatLayer(client.state);
  }
}

async function createNewChat() {
  if (!ui.newChatWorkspace || ui.newChatCreating) return;
  ui.newChatCreating = true;
  ui.newChatError = null;
  ui.newChatSignature = null;
  renderNewChatLayer(client.state);
  try {
    const title = ui.newChatTitle.trim();
    const session = await client.createSession({ workspaceId: ui.newChatWorkspace, title: title.length > 0 ? title : undefined });
    ui.newChatOpen = false;
    ui.newChatCreating = false;
    ui.newChatSignature = null;
    renderNewChatLayer(client.state);
    if (session?.id) await selectSession(session.id);
  } catch (error) {
    ui.newChatCreating = false;
    ui.newChatError = error?.message ?? 'Could not create the chat.';
    ui.newChatSignature = null;
    renderNewChatLayer(client.state);
  }
}

function renderNewChatLayer(state) {
  const signature = JSON.stringify({
    open: ui.newChatOpen,
    loading: ui.newChatLoading,
    creating: ui.newChatCreating,
    error: ui.newChatError,
    workspace: ui.newChatWorkspace,
    workspaces: ui.newChatWorkspaces.map((workspace) => workspace.id),
    browse: ui.newChatBrowse ? {
      path: ui.newChatBrowse.path,
      parent: ui.newChatBrowse.parent,
      entries: (ui.newChatBrowse.entries ?? []).map((entry) => entry.path),
      truncated: Boolean(ui.newChatBrowse.truncated),
    } : null,
  });
  if (signature === ui.newChatSignature) return;
  ui.newChatSignature = signature;
  const layer = el.newChatLayer;
  if (!ui.newChatOpen) {
    layer.hidden = true;
    layer.replaceChildren();
    return;
  }
  layer.hidden = false;

  const titleInput = h('input', {
    id: 'new-chat-title-input',
    type: 'text',
    value: ui.newChatTitle,
    placeholder: 'Optional chat title',
    autocomplete: 'off',
  });
  titleInput.addEventListener('input', () => {
    ui.newChatTitle = titleInput.value;
  });
  const bodyNode = h('div', { class: 'sheet-body' });
  bodyNode.append(h('label', { class: 'field' }, 'Chat title', titleInput));
  if (ui.newChatWorkspace) {
    bodyNode.append(h('p', { class: 'note' }, 'Selected workspace: ', h('code', null, ui.newChatWorkspace)));
  }
  if (ui.newChatError) bodyNode.append(h('div', { class: 'banner error-banner' }, ui.newChatError));

  bodyNode.append(h('h3', { class: 'section-title' }, 'Known workspaces'));
  if (ui.newChatWorkspaces.length === 0) {
    bodyNode.append(h('p', { class: 'empty-note' }, ui.newChatLoading ? 'Loading…' : 'No known workspaces yet. Browse below.'));
  } else {
    const list = h('div', { class: 'workspace-list' });
    for (const workspace of ui.newChatWorkspaces) {
      const selected = ui.newChatWorkspace === workspace.id;
      const button = h(
        'button',
        {
          class: 'workspace-button',
          type: 'button',
          disabled: ui.newChatCreating,
          onclick: () => {
            ui.newChatWorkspace = workspace.id;
            ui.newChatSignature = null;
            renderNewChatLayer(client.state);
          },
        },
        h('span', { class: 'workspace-name' }, `${selected ? '✓ ' : ''}${workspace.name || basename(workspace.path) || workspace.id}`),
        h('span', { class: 'workspace-path' }, workspace.path || workspace.id),
      );
      list.append(button);
    }
    bodyNode.append(list);
  }

  bodyNode.append(h('h3', { class: 'section-title' }, 'Browse computer folders'));
  if (ui.newChatBrowse) {
    const browse = ui.newChatBrowse;
    bodyNode.append(h('div', { class: 'browse-path' }, browse.path || ''));
    const browseButtons = [];
    if (browse.parent) {
      browseButtons.push(h('button', {
        class: 'ghost small',
        type: 'button',
        disabled: ui.newChatLoading || ui.newChatCreating,
        onclick: () => browseNewChat(browse.parent),
      }, '↑ Parent folder'));
    }
    if (browse.path && ui.newChatWorkspace !== browse.path) {
      browseButtons.push(h('button', {
        class: 'ghost small',
        type: 'button',
        disabled: ui.newChatLoading || ui.newChatCreating,
        onclick: () => {
          ui.newChatWorkspace = browse.path;
          ui.newChatSignature = null;
          renderNewChatLayer(client.state);
        },
      }, 'Use this folder'));
    }
    if (browseButtons.length > 0) bodyNode.append(h('div', { class: 'picker-row' }, ...browseButtons));
    const entries = Array.isArray(browse.entries) ? browse.entries : [];
    if (entries.length === 0) {
      bodyNode.append(h('p', { class: 'empty-note' }, ui.newChatLoading ? 'Browsing…' : 'No sub-folders here.'));
    } else {
      const folders = h('div', { class: 'folder-list' });
      for (const entry of entries) {
        folders.append(h('button', {
          class: 'folder-button',
          type: 'button',
          disabled: ui.newChatLoading || ui.newChatCreating,
          onclick: () => browseNewChat(entry.path),
        }, `📁 ${entry.name}`));
      }
      bodyNode.append(folders);
    }
    if (browse.truncated) bodyNode.append(h('p', { class: 'note' }, 'Folder list was truncated.'));
    if (ui.newChatLoading) bodyNode.append(h('p', { class: 'note' }, 'Loading…'));
  } else {
    bodyNode.append(h('p', { class: 'empty-note' }, ui.newChatLoading ? 'Loading folders…' : 'No folder listing available.'));
  }

  const head = h(
    'div',
    { class: 'sheet-head' },
    h('h2', { id: 'new-chat-heading' }, 'New chat'),
    h('p', null, 'Choose a workspace folder on the computer for this chat.'),
  );
  const actions = h(
    'div',
    { class: 'sheet-actions' },
    h('button', { class: 'ghost', type: 'button', disabled: ui.newChatCreating, onclick: closeNewChat }, 'Cancel'),
    h('button', {
      class: 'primary',
      type: 'button',
      id: 'new-chat-create',
      disabled: !ui.newChatWorkspace || ui.newChatCreating,
      onclick: createNewChat,
    }, ui.newChatCreating ? 'Creating…' : 'Create chat'),
  );
  const sheet = h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': 'new-chat-heading' }, head, bodyNode, actions);
  layer.replaceChildren(sheet);
}

// ------------------------------------------------------------- interactions

function interactionKindLabel(kind) {
  switch (kind) {
    case 'confirm': return 'Confirm';
    case 'choice': return 'Choose an option';
    case 'text': return 'Input';
    case 'editor': return 'Edit content';
    case 'questions': return 'Questions';
    default: return 'Approval or question';
  }
}

async function answerInteraction(interaction, answer) {
  if (ui.answering) return;
  ui.answering = true;
  ui.interactionError = null;
  ui.interactionSignature = null;
  renderInteraction(client.state);
  try {
    await client.answerInteraction(interaction.id, answer);
    interactionDrafts.delete(interaction.id);
  } catch (error) {
    if (error?.code === 'interaction-closed' || error?.code === 'not-found') {
      interactionDrafts.delete(interaction.id);
    } else {
      ui.interactionError = error?.message ?? 'Could not answer.';
    }
  } finally {
    ui.answering = false;
    ui.interactionSignature = null;
    renderInteraction(client.state);
    scheduleRender();
  }
}

function questionOptions(question) {
  if (Array.isArray(question.options) && question.options.length > 0) return question.options;
  if (question.kind === 'confirm') return [{ id: 'yes', label: 'Yes' }, { id: 'no', label: 'No' }];
  return [];
}

function renderInteraction(state) {
  const pending = state.pendingInteractions;
  const liveIds = new Set(pending.map((interaction) => interaction.id));
  for (const key of [...interactionDrafts.keys()]) {
    if (!liveIds.has(key)) interactionDrafts.delete(key);
  }
  const signature = JSON.stringify({
    ids: pending.map((interaction) => `${interaction.id}:${interaction.kind}`),
    error: ui.interactionError,
    answering: ui.answering,
    session: state.currentSessionId,
  });
  if (signature === ui.interactionSignature) return;
  ui.interactionSignature = signature;
  const layer = el.interactionLayer;
  if (pending.length === 0) {
    layer.hidden = true;
    layer.replaceChildren();
    ui.interactionError = null;
    return;
  }
  layer.hidden = false;
  const interaction = pending[0];
  let draft = interactionDrafts.get(interaction.id);
  if (!draft) {
    draft = { text: '', answers: {} };
    interactionDrafts.set(interaction.id, draft);
  }
  if (interaction.kind === 'text' || interaction.kind === 'editor') {
    if (draft.text === undefined) draft.text = interaction.defaultValue ?? '';
  }
  if (interaction.kind === 'questions') {
    for (const question of interaction.questions ?? []) {
      if (draft.answers[question.id] === undefined && typeof question.defaultValue === 'string' && question.defaultValue.length > 0) {
        draft.answers[question.id] = { text: question.defaultValue };
      }
    }
  }

  const head = h('div', { class: 'sheet-head' }, h('h2', null, interaction.title || interactionKindLabel(interaction.kind)));
  if (interaction.prompt && interaction.prompt !== interaction.title) head.append(h('p', null, interaction.prompt));
  if (pending.length > 1) head.append(h('p', { class: 'note' }, `${pending.length - 1} more waiting`));
  const bodyNode = h('div', { class: 'sheet-body' });
  if (interaction.detail) bodyNode.append(h('p', { class: 'note' }, interaction.detail));
  if (ui.interactionError) bodyNode.append(h('div', { class: 'banner error-banner' }, ui.interactionError));

  const actions = h('div', { class: 'sheet-actions' });
  if (interaction.kind === 'confirm' || interaction.kind === 'choice') {
    const options = Array.isArray(interaction.options) ? interaction.options : [];
    const list = h('div', { class: 'option-list' });
    for (const option of options) {
      const button = h(
        'button',
        {
          class: 'option-button',
          type: 'button',
          disabled: ui.answering,
          onclick: () => answerInteraction(interaction, { optionId: option.id }),
        },
        h('span', { class: 'option-label' }, option.label || option.id),
        option.description ? h('span', { class: 'option-description' }, option.description) : null,
      );
      list.append(button);
    }
    bodyNode.append(list);
  } else if (interaction.kind === 'text') {
    const input = h('input', {
      id: 'interaction-text-input',
      type: 'text',
      value: draft.text ?? '',
      placeholder: interaction.allowEmpty ? '' : 'Your answer',
      autocomplete: 'off',
    });
    input.addEventListener('input', () => {
      draft.text = input.value;
    });
    bodyNode.append(h('label', { class: 'field' }, interaction.allowEmpty ? 'Answer' : 'Answer (required)', input));
    actions.append(h('button', {
      class: 'primary',
      type: 'button',
      disabled: ui.answering,
      onclick: () => {
        if (!interaction.allowEmpty && String(draft.text ?? '').trim().length === 0) {
          ui.interactionError = 'Enter an answer.';
          ui.interactionSignature = null;
          renderInteraction(client.state);
          return;
        }
        answerInteraction(interaction, { text: draft.text ?? '' });
      },
    }, ui.answering ? 'Sending…' : 'Send answer'));
  } else if (interaction.kind === 'editor') {
    const area = h('textarea', { id: 'interaction-editor-input', rows: 6 });
    area.value = draft.text ?? '';
    area.addEventListener('input', () => {
      draft.text = area.value;
    });
    bodyNode.append(h('label', { class: 'field' }, 'Content', area));
    actions.append(h('button', {
      class: 'primary',
      type: 'button',
      disabled: ui.answering,
      onclick: () => answerInteraction(interaction, { text: draft.text ?? '' }),
    }, ui.answering ? 'Sending…' : 'Send content'));
  } else if (interaction.kind === 'questions') {
    const blocks = [];
    for (const question of interaction.questions ?? []) {
      const options = questionOptions(question);
      const block = h('div', { class: 'question-block' });
      const requiredLabel = question.required === false ? 'optional' : 'required';
      block.append(h('h3', null, `${question.prompt || question.id} (${requiredLabel})`));
      if (question.kind === 'confirm' || question.kind === 'choice') {
        const select = h('select', { id: `question-${question.id}` });
        select.append(h('option', { value: '' }, 'Select…'));
        for (const option of options) select.append(h('option', { value: option.id }, option.label || option.id));
        select.value = draft.answers[question.id]?.optionId ?? '';
        select.addEventListener('change', () => {
          if (select.value) draft.answers[question.id] = { optionId: select.value };
          else delete draft.answers[question.id];
        });
        block.append(select);
      } else {
        const control = question.kind === 'editor'
          ? h('textarea', { id: `question-${question.id}`, rows: 3 })
          : h('input', { id: `question-${question.id}`, type: 'text', autocomplete: 'off' });
        control.value = draft.answers[question.id]?.text ?? question.defaultValue ?? '';
        control.addEventListener('input', () => {
          draft.answers[question.id] = { ...(draft.answers[question.id] ?? {}), text: control.value };
        });
        block.append(control);
      }
      blocks.push(block);
    }
    bodyNode.append(...blocks);
    actions.append(h('button', {
      class: 'primary',
      type: 'button',
      disabled: ui.answering,
      onclick: () => {
        const answers = [];
        for (const question of interaction.questions ?? []) {
          const given = draft.answers[question.id];
          const required = question.required !== false;
          if (question.kind === 'confirm' || question.kind === 'choice') {
            if (given?.optionId) answers.push({ questionId: question.id, optionId: given.optionId });
            else if (required) {
              ui.interactionError = `Answer question: ${question.prompt || question.id}`;
              ui.interactionSignature = null;
              renderInteraction(client.state);
              return;
            }
          } else {
            if (given?.text !== undefined) {
              if (question.allowEmpty !== true && required && String(given.text).trim().length === 0) {
                ui.interactionError = `Answer question: ${question.prompt || question.id}`;
                ui.interactionSignature = null;
                renderInteraction(client.state);
                return;
              }
              answers.push({ questionId: question.id, text: given.text });
            } else if (required) {
              ui.interactionError = `Answer question: ${question.prompt || question.id}`;
              ui.interactionSignature = null;
              renderInteraction(client.state);
              return;
            }
          }
        }
        if (answers.length === 0) {
          ui.interactionError = 'Answer at least one question.';
          ui.interactionSignature = null;
          renderInteraction(client.state);
          return;
        }
        answerInteraction(interaction, { answers });
      },
    }, ui.answering ? 'Sending…' : 'Send answers'));
  } else {
    bodyNode.append(h('p', { class: 'empty-note' }, 'Unsupported interaction kind.'));
  }

  const sheet = h('div', { class: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'Approval or question' }, head, bodyNode, actions);
  layer.replaceChildren(sheet);
  if (!ui.answering) {
    const focusable = sheet.querySelector('button:not([disabled]), input, textarea, select');
    focusable?.focus?.({ preventScroll: true });
  }
}

// ------------------------------------------------------------------ events

function bindEvents() {
  el.connectionStatus.addEventListener('click', () => {
    if (client.state.connection === 'disconnected' || client.state.connection === 'error' || client.state.connection === 'idle') connectClient();
  });
  el.newChatButton.addEventListener('click', openNewChat);
  el.errorDismiss.addEventListener('click', () => {
    ui.localError = null;
    client.dismissError();
    scheduleRender();
  });
  el.composer.addEventListener('submit', onPromptSubmit);
  el.stopButton.addEventListener('click', onStop);
  el.modelSelect.addEventListener('change', onModelChange);
  el.thinkingSelect.addEventListener('change', onThinkingChange);
  el.sessionSearch.addEventListener('input', onSearchInput);
  el.promptInput.addEventListener('input', () => {
    if (client.state.currentSessionId) drafts.set(client.state.currentSessionId, el.promptInput.value);
  });
  el.promptInput.addEventListener('keydown', (event) => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      el.composer.requestSubmit?.();
    }
  });
}

async function boot() {
  bindEvents();
  render();
  await connectClient();
}

boot();
