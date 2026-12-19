/**
 * AgentLAN desktop client state machine.
 *
 * This module is shared by the browser page (`app.js`, served from
 * `/desktop/client.js`) and the Node integration tests. It speaks only the
 * AgentLAN host protocol over a small injected transport:
 *
 *   transport.open({ onMessage, onClose, onError }) -> Promise<{ send(text), close() }>
 *
 * The browser transport logs in with the loopback PIN and opens a same-origin
 * WebSocket; the Node test transport does the same with an explicit Cookie
 * header. All protocol state (hello catalogs, transcripts, streaming items,
 * delivery ticks, runs and pending interactions) is handled here.
 */

export const DESKTOP_ENDPOINTS = Object.freeze({
  info: '/agentlan/v1/info',
  login: '/agentlan/v1/login',
  ws: '/agentlan/v1/ws',
});

function clone(value) {
  if (value === undefined) return undefined;
  return JSON.parse(JSON.stringify(value));
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined && value !== null && value !== '') out[key] = value;
  }
  return out;
}

export function createInitialDesktopState() {
  return {
    connection: 'idle', // idle | connecting | connected | disconnected | error
    hello: null,
    capabilities: {},
    models: [],
    thinking: [],
    defaultModel: null,
    defaultThinking: null,
    sessions: [],
    searchResults: null,
    currentSessionId: null,
    session: null,
    transcript: [],
    pendingInteractions: [],
    lastResolvedInteraction: null,
    activeRun: null,
    delivery: {},
    errorBanner: null,
  };
}

function commandError(message) {
  const error = new Error(message.message || message.code || 'Command failed.');
  error.code = message.code || 'bad-request';
  if (message.data !== undefined) error.data = message.data;
  return error;
}

export class DesktopClient {
  /**
   * @param {{ open: Function }} transport
   * @param {{ onChange?: Function, commandTimeoutMs?: number, helloTimeoutMs?: number }} [options]
   */
  constructor(transport, { onChange = () => {}, commandTimeoutMs = 30_000, helloTimeoutMs = 10_000 } = {}) {
    if (!transport || typeof transport.open !== 'function') throw new TypeError('transport.open is required');
    this.transport = transport;
    this.listeners = new Set([onChange]);
    this.commandTimeoutMs = commandTimeoutMs;
    this.helloTimeoutMs = helloTimeoutMs;
    this._state = createInitialDesktopState();
    this._handle = null;
    this._pending = new Map();
    this._seq = 0;
    this._helloWaiter = null;
    this._connectPromise = null;
    this._manualClose = false;
    this._attempt = null;
  }

  get state() {
    return this._state;
  }

  onChange(listener) {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  emitChange() {
    for (const listener of [...this.listeners]) {
      try {
        listener(this._state);
      } catch {
        // UI listener failures must not break protocol state.
      }
    }
  }

  // ------------------------------------------------------------- transport

  async connect() {
    if (this._connectPromise) return this._connectPromise;
    if (this._state.connection === 'connected') return this._state.hello;
    this._manualClose = false;
    this._state.connection = 'connecting';
    this._state.errorBanner = null;
    this.emitChange();
    const attempt = {};
    this._attempt = attempt;
    this._connectPromise = (async () => {
      let resolveHello;
      let rejectHello;
      const helloPromise = new Promise((resolve, reject) => {
        resolveHello = resolve;
        rejectHello = reject;
      });
      this._helloWaiter = { attempt, resolve: resolveHello, reject: rejectHello };
      try {
        const handle = await this.transport.open({
          onMessage: (message) => {
            if (this._attempt === attempt) this.handleMessage(message);
          },
          onClose: (event) => {
            if (this._attempt === attempt) this.handleClose(event, attempt);
          },
          onError: (error) => {
            if (this._attempt === attempt) this.handleTransportError(error);
          },
        });
        if (this._attempt !== attempt) {
          try {
            handle?.close?.();
          } catch {
            // ignore
          }
          throw new Error('Connection was cancelled.');
        }
        this._handle = handle;
      } catch (error) {
        if (this._attempt === attempt) {
          this._attempt = null;
          this._helloWaiter = null;
          this._state.connection = 'error';
          this._state.errorBanner = { code: 'unauthorized', message: error?.message ?? 'Could not connect to the Pi host.' };
          this.emitChange();
        }
        throw error;
      }
      let timer = null;
      try {
        timer = setTimeout(() => {
          if (this._helloWaiter?.attempt === attempt) this._helloWaiter.reject(new Error('Timed out waiting for the host hello.'));
        }, this.helloTimeoutMs);
        timer.unref?.();
        await helloPromise;
      } catch (error) {
        if (this._attempt === attempt) this.handleClose({ reason: 'hello failed' }, attempt);
        throw error;
      } finally {
        if (timer !== null) clearTimeout(timer);
        if (this._helloWaiter?.attempt === attempt) this._helloWaiter = null;
      }
      return this._state.hello;
    })().finally(() => {
      this._connectPromise = null;
    });
    return this._connectPromise;
  }

  disconnect() {
    this._manualClose = true;
    this._attempt = null;
    const handle = this._handle;
    this._handle = null;
    try {
      handle?.close?.();
    } catch {
      // ignore
    }
    this.handleClose({ reason: 'disconnected' });
  }

  handleTransportError(error) {
    if (this._state.connection === 'disconnected') return;
    this._state.errorBanner = { code: 'bad-request', message: error?.message ?? 'Connection error.' };
    this.emitChange();
  }

  handleClose(event, attempt) {
    if (attempt !== undefined && this._attempt !== attempt) return;
    const wasConnected = this._state.connection === 'connected' || this._state.connection === 'connecting';
    this._attempt = null;
    this._handle = null;
    if (this._helloWaiter && (attempt === undefined || this._helloWaiter.attempt === attempt)) {
      this._helloWaiter.reject(new Error('Connection closed before hello.'));
    }
    this._helloWaiter = null;
    for (const [id, pending] of this._pending) {
      this._pending.delete(id);
      clearTimeout(pending.timer);
      pending.reject(Object.assign(new Error('Connection closed.'), { code: 'not-connected' }));
    }
    this._state.connection = 'disconnected';
    if (!this._manualClose && wasConnected) {
      this._state.errorBanner = { code: 'not-connected', message: 'Disconnected from the Pi host. Reload or reconnect to continue.' };
    }
    this.emitChange();
    void event;
  }

  // -------------------------------------------------------------- commands

  sendCommand(command, params = {}) {
    if (!this._handle || this._state.connection !== 'connected') {
      return Promise.reject(Object.assign(new Error('Not connected to the Pi host.'), { code: 'not-connected' }));
    }
    this._seq += 1;
    const id = `c${this._seq}`;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        if (!this._pending.has(id)) return;
        this._pending.delete(id);
        reject(Object.assign(new Error(`The host did not answer ${command} in time.`), { code: 'timeout' }));
      }, this.commandTimeoutMs);
      timer.unref?.();
      this._pending.set(id, { resolve, reject, timer, command });
      try {
        this._handle.send(JSON.stringify({ type: 'command', id, command, params }));
      } catch (error) {
        clearTimeout(timer);
        this._pending.delete(id);
        reject(Object.assign(new Error('Could not send the command.'), { code: 'not-connected' }));
      }
    });
  }

  settlePending(id, error, data) {
    const pending = this._pending.get(id);
    if (!pending) return;
    this._pending.delete(id);
    clearTimeout(pending.timer);
    if (error) pending.reject(error);
    else pending.resolve(data);
  }

  async refreshSessions(filter = 'active') {
    const data = await this.sendCommand('sessions.list', { filter });
    this._state.sessions = Array.isArray(data?.sessions) ? clone(data.sessions) : [];
    if (this._state.currentSessionId) {
      const current = this._state.sessions.find((session) => session.id === this._state.currentSessionId);
      if (current) this._state.session = clone(current);
    }
    this.emitChange();
    return this._state.sessions;
  }

  async searchSessions(query) {
    const trimmed = String(query ?? '').trim();
    if (trimmed.length === 0) {
      this._state.searchResults = null;
      this.emitChange();
      return null;
    }
    const data = await this.sendCommand('sessions.search', { query: trimmed, limit: 50 });
    this._state.searchResults = Array.isArray(data?.results) ? clone(data.results) : [];
    this.emitChange();
    return this._state.searchResults;
  }

  async createSession({ workspaceId, title, model, thinking } = {}) {
    const data = await this.sendCommand('sessions.create', compact({ workspaceId, title, model, thinking }));
    const session = clone(data?.session);
    if (session) this.upsertSession(session, { prepend: true });
    this.emitChange();
    return session;
  }

  async openSession(sessionId) {
    this._state.currentSessionId = sessionId;
    this._state.session = clone(this._state.sessions.find((session) => session.id === sessionId) ?? null);
    this._state.transcript = [];
    this._state.pendingInteractions = [];
    this._state.lastResolvedInteraction = null;
    this._state.activeRun = null;
    this._state.delivery = {};
    this._state.errorBanner = null;
    this.emitChange();
    let data;
    try {
      data = await this.sendCommand('sessions.open', { sessionId });
    } catch (error) {
      if (this._state.currentSessionId === sessionId) {
        this._state.currentSessionId = null;
        this._state.session = null;
      }
      throw error;
    }
    if (this._state.currentSessionId !== sessionId) return data;
    this._state.session = clone(data.session);
    this._state.transcript = this.applyDeliveryToItems(clone(data.transcript?.items ?? []));
    this._state.pendingInteractions = Array.isArray(data.pendingInteractions) ? clone(data.pendingInteractions) : [];
    this._state.activeRun = data.activeRun ? clone(data.activeRun) : null;
    if (data.session) this.upsertSession(clone(data.session));
    this.emitChange();
    return data;
  }

  closeSession() {
    this._state.currentSessionId = null;
    this._state.session = null;
    this._state.transcript = [];
    this._state.pendingInteractions = [];
    this._state.lastResolvedInteraction = null;
    this._state.activeRun = null;
    this._state.delivery = {};
    this._state.errorBanner = null;
    this.emitChange();
  }

  requireSession() {
    if (!this._state.currentSessionId) {
      throw Object.assign(new Error('Open a chat first.'), { code: 'bad-request' });
    }
    return this._state.currentSessionId;
  }

  async prompt(text) {
    const sessionId = this.requireSession();
    const data = await this.sendCommand('session.prompt', { sessionId, text });
    this._state.errorBanner = null;
    this.emitChange();
    return data;
  }

  async stop() {
    const sessionId = this.requireSession();
    const data = await this.sendCommand('session.stop', { sessionId });
    this.emitChange();
    return data;
  }

  async setModel(model) {
    const sessionId = this.requireSession();
    const data = await this.sendCommand('session.setModel', { sessionId, model });
    this.applySessionSummary(data?.session);
    return data?.session;
  }

  async setThinking(thinking) {
    const sessionId = this.requireSession();
    const data = await this.sendCommand('session.setThinking', { sessionId, thinking });
    this.applySessionSummary(data?.session);
    return data?.session;
  }

  async answerInteraction(interactionId, answer) {
    const sessionId = this.requireSession();
    try {
      const data = await this.sendCommand('interactions.answer', { sessionId, interactionId, answer });
      this.removePendingInteraction(interactionId);
      this._state.errorBanner = null;
      this.emitChange();
      return data;
    } catch (error) {
      if (error.code === 'interaction-closed' || error.code === 'not-found') {
        this.removePendingInteraction(interactionId);
        this.emitChange();
      }
      throw error;
    }
  }

  async workspaceList() {
    const data = await this.sendCommand('workspace.list', {});
    return Array.isArray(data?.workspaces) ? data.workspaces : [];
  }

  async workspaceBrowse(path) {
    return this.sendCommand('workspace.browse', compact({ path }));
  }

  dismissError() {
    if (this._state.errorBanner === null) return;
    this._state.errorBanner = null;
    this.emitChange();
  }

  applySessionSummary(session) {
    if (!session) return;
    const summary = clone(session);
    if (this._state.currentSessionId === summary.id) this._state.session = summary;
    this.upsertSession(summary);
    this.emitChange();
  }

  upsertSession(session, { prepend = false } = {}) {
    if (!session || typeof session.id !== 'string') return;
    const index = this._state.sessions.findIndex((entry) => entry.id === session.id);
    if (index === -1) {
      if (prepend) this._state.sessions.unshift(clone(session));
      else this._state.sessions.push(clone(session));
    } else {
      this._state.sessions[index] = clone(session);
    }
  }

  removePendingInteraction(interactionId) {
    const index = this._state.pendingInteractions.findIndex((interaction) => interaction.id === interactionId);
    if (index !== -1) this._state.pendingInteractions.splice(index, 1);
  }

  // --------------------------------------------------------------- messages

  handleMessage(message) {
    if (!message || typeof message !== 'object') return;
    if (message.type === 'hello') {
      this._state.hello = clone(message);
      this._state.capabilities = { ...(message.capabilities ?? {}) };
      this._state.models = Array.isArray(message.models) ? clone(message.models) : [];
      this._state.thinking = Array.isArray(message.thinking) ? clone(message.thinking) : [];
      this._state.defaultModel = typeof message.defaultModel === 'string' ? message.defaultModel : null;
      this._state.defaultThinking = typeof message.defaultThinking === 'string' ? message.defaultThinking : null;
      this._state.connection = 'connected';
      this.emitChange();
      this._helloWaiter?.resolve(message);
      return;
    }
    if (message.type === 'result') {
      this.settlePending(message.id, null, message.data);
      return;
    }
    if (message.type === 'error') {
      if (message.id !== undefined && message.id !== null) {
        this.settlePending(message.id, commandError(message));
      } else {
        this.handleEvent(message);
      }
      return;
    }
    this.handleEvent(message);
  }

  eventForCurrentSession(message) {
    if (!message || typeof message.sessionId !== 'string') return false;
    return message.sessionId === this._state.currentSessionId;
  }

  handleEvent(message) {
    if (!message || typeof message !== 'object') return;
    switch (message.type) {
      case 'transcript':
        if (!this.eventForCurrentSession(message)) return;
        this._state.transcript = this.applyDeliveryToItems(clone(message.items ?? []));
        this.emitChange();
        return;
      case 'assistant':
      case 'thinking':
      case 'tool':
        if (!this.eventForCurrentSession(message)) return;
        if (message.item && typeof message.item.id === 'string') {
          this.upsertTranscriptItem(clone(message.item));
          this.emitChange();
        }
        return;
      case 'delivery':
        if (!this.eventForCurrentSession(message)) return;
        this.applyDeliveryEvent(message);
        return;
      case 'run':
        if (!this.eventForCurrentSession(message)) return;
        this.applyRunEvent(message);
        return;
      case 'interaction':
        if (!this.eventForCurrentSession(message)) return;
        this.applyInteractionEvent(message);
        return;
      case 'session':
        this.applySessionEvent(message);
        return;
      case 'error':
        if (message.scope === 'session' || message.sessionId === this._state.currentSessionId || !message.sessionId) {
          this._state.errorBanner = { code: message.code ?? 'bad-request', message: message.message ?? 'Host error.' };
          this.emitChange();
        }
        return;
      default:
        return;
    }
  }

  upsertTranscriptItem(item) {
    const index = this._state.transcript.findIndex((entry) => entry.id === item.id);
    if (index === -1) this._state.transcript.push(item);
    else this._state.transcript[index] = item;
  }

  applyDeliveryToItems(items) {
    return items.map((item) => {
      const known = this._state.delivery[item.id];
      if (!known) return item;
      return { ...item, delivery: { ...(item.delivery ?? {}), ...known } };
    });
  }

  applyDeliveryEvent(event) {
    const current = { ...(this._state.delivery[event.itemId] ?? {}) };
    if (event.phase === 'sent') {
      if (current.readAt === undefined) current.sentAt = event.at;
    } else if (event.phase === 'read') {
      if (current.sentAt === undefined) current.sentAt = event.at;
      current.readAt = event.at;
    } else if (event.phase === 'failed') {
      if (current.readAt === undefined) {
        current.failedAt = event.at;
        if (typeof event.error === 'string' && event.error.length > 0) current.error = event.error;
      }
    }
    this._state.delivery[event.itemId] = current;
    const item = this._state.transcript.find((entry) => entry.id === event.itemId);
    if (item) item.delivery = { ...(item.delivery ?? {}), ...current };
    this.emitChange();
  }

  applyRunEvent(event) {
    if (event.status === 'started') {
      this._state.activeRun = { runId: event.runId, startedAt: event.startedAt ?? null };
      if (this._state.session && this._state.session.id === event.sessionId) {
        this._state.session = { ...this._state.session, running: true };
      }
    } else if (['finished', 'stopped', 'error'].includes(event.status)) {
      if (!this._state.activeRun || this._state.activeRun.runId === event.runId) this._state.activeRun = null;
      if (this._state.session && this._state.session.id === event.sessionId) {
        this._state.session = { ...this._state.session, running: false };
      }
    }
    this.emitChange();
  }

  applyInteractionEvent(event) {
    const interaction = clone(event.interaction);
    if (!interaction || typeof interaction.id !== 'string') return;
    if (event.action === 'requested') {
      const index = this._state.pendingInteractions.findIndex((entry) => entry.id === interaction.id);
      if (index === -1) this._state.pendingInteractions.push(interaction);
      else this._state.pendingInteractions[index] = interaction;
    } else if (event.action === 'resolved') {
      this.removePendingInteraction(interaction.id);
      this._state.lastResolvedInteraction = interaction;
    }
    this.emitChange();
  }

  applySessionEvent(event) {
    if (event.action === 'updated' && event.session) {
      const summary = clone(event.session);
      if (this._state.currentSessionId === summary.id) this._state.session = summary;
      this.upsertSession(summary);
      this.emitChange();
    } else if (event.action === 'deleted') {
      const sessionId = event.sessionId;
      this._state.sessions = this._state.sessions.filter((session) => session.id !== sessionId);
      if (this._state.currentSessionId === sessionId) {
        this._state.currentSessionId = null;
        this._state.session = null;
        this._state.transcript = [];
        this._state.pendingInteractions = [];
        this._state.activeRun = null;
        this._state.delivery = {};
      }
      this.emitChange();
    }
  }
}
