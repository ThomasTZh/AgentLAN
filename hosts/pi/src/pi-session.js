/**
 * Live Pi session state.
 *
 * One PiSession owns (at most) one `pi --mode rpc` child and the normalized
 * transcript that every connected client follows. It maps Pi events to
 * AgentLAN assistant/thinking/tool/run/delivery/interaction events, runs the
 * delivery tick state machine (Sent when the provider stream starts after any
 * prefill preparation such as model loading; Read when prefill is done and the
 * first thinking/tool/text output begins; never during model loading) and
 * routes extension_ui dialog answers back to the child.
 */

import { HostError } from '../../shared/src/index.js';
import {
  cancelInteractionRecord,
  errorItem,
  mapExtensionUiRequest,
  piModelId,
  routeInteractionAnswer as buildInteractionAnswerRecord,
  toolItemId,
  toolOutputText,
  toolResultText,
  parseToolArguments,
  previewSnippet,
} from './normalize.js';

function nowMs() {
  return Date.now();
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

/** Clone a transcript item for event payloads so later mutations stay local. */
export function snapshotItem(item) {
  const copy = { ...item };
  if (item.tool !== undefined) copy.tool = { ...item.tool };
  if (item.delivery !== undefined) copy.delivery = { ...item.delivery };
  if (item.turn !== undefined) copy.turn = { ...item.turn };
  if (Array.isArray(item.attachments)) copy.attachments = item.attachments.map((attachment) => ({ ...attachment }));
  return copy;
}

/**
 * Keep streamed text monotonic: the next snapshot must extend the previous
 * one. A shorter authoritative snapshot never shrinks the emitted text.
 */
export function advanceStreamText(previous, next) {
  const prev = typeof previous === 'string' ? previous : '';
  const candidate = typeof next === 'string' ? next : '';
  if (candidate.startsWith(prev)) return { text: candidate, delta: candidate.slice(prev.length) };
  if (prev.startsWith(candidate)) return { text: prev, delta: '' };
  return { text: prev + candidate, delta: candidate };
}

/**
 * Build the Pi prompt message text for general-file attachments. General files
 * are stored inside the workspace; the model receives workspace-relative path
 * references.
 */
export function composePromptText(text, fileAttachments = []) {
  const base = typeof text === 'string' ? text : '';
  if (!Array.isArray(fileAttachments) || fileAttachments.length === 0) return base;
  const lines = fileAttachments.map((attachment) => {
    const reference = attachment.workspacePath ?? attachment.name ?? attachment.id;
    return `- ${reference}`;
  });
  const block = `Attached files:\n${lines.join('\n')}`;
  const trimmed = base.replace(/\s+$/, '');
  return trimmed.length > 0 ? `${trimmed}\n\n${block}` : block;
}

export class PiSession {
  /**
   * @param {{
   *   id: string,
   *   workspaceId: string | null,
   *   explicitTitle?: string,
   *   createdAt: number,
   *   updatedAt: number,
   *   transcript?: object[],
   *   initialDelivery?: object,
   *   store: import('../../shared/src/index.js').InteractionStore,
   *   publish: (event: object) => void,
   *   publishError: (error: object) => void,
   *   nextInteractionId: () => string,
   *   onRunFinished?: () => void,
   *   onActivity?: () => void,
   *   onTitleChanged?: (name: string | undefined) => void,
   *   logger?: object,
   * }} options
   */
  constructor(options) {
    if (!options || typeof options !== 'object') throw new TypeError('PiSession options are required');
    if (typeof options.id !== 'string' || options.id.length === 0) throw new TypeError('PiSession id is required');
    this.id = options.id;
    this.workspaceId = options.workspaceId ?? null;
    this.explicitTitle = typeof options.explicitTitle === 'string' && options.explicitTitle.length > 0 ? options.explicitTitle : undefined;
    this.createdAt = typeof options.createdAt === 'number' ? options.createdAt : nowMs();
    this.updatedAt = typeof options.updatedAt === 'number' ? options.updatedAt : this.createdAt;
    this.firstPrompt = undefined;
    this.preview = undefined;
    this.model = options.model;
    this.thinking = options.thinking;
    this.modelOverride = false;
    this.thinkingOverride = false;

    this.store = options.store;
    this.publish = options.publish;
    this.publishError = options.publishError;
    this.nextInteractionId = options.nextInteractionId;
    this.onRunFinished = options.onRunFinished ?? (() => {});
    this.onActivity = options.onActivity ?? (() => {});
    this.onTitleChanged = options.onTitleChanged ?? (() => {});
    this.logger = options.logger;

    this.child = null;
    this.filePath = options.filePath ?? null;
    this.transcript = [];
    this.itemMap = new Map();
    this.doneItems = new Set();
    for (const item of Array.isArray(options.transcript) ? options.transcript : []) {
      const copy = snapshotItem(item);
      this.transcript.push(copy);
      this.itemMap.set(copy.id, copy);
    }

    this.activeRun = null;
    this.promptReservation = false;
    this.currentAssistant = null;
    this.interactionRoutes = new Map();
    this.interactionTimers = new Map();
    this.localSeq = 0;
    // v1.6.1 follow-up support: events are gated while a follow-up prompt
    // command is outstanding so Pi's queue_update / user echo can be mapped
    // after the disposition is known, and pending entries are tracked until
    // Pi delivers them.
    this.eventGate = 0;
    this.gatedEvents = [];
    this.pendingFollowUps = { steer: [], followUp: [] };
    this.deliveringFollowUps = [];
    this.queueSnapshots = { steer: [], followUp: [] };
    this.pendingFollowUpSeq = 0;
    this.lastActivityAt = nowMs();
    this.abortTimeoutMs = options.abortTimeoutMs ?? 10_000;
  }

  /** True while a run is active or a prompt is being accepted. */
  busy() {
    return this.activeRun !== null || this.promptReservation;
  }

  hasActiveRun() {
    return this.activeRun !== null;
  }

  hasLiveChild() {
    return Boolean(this.child && this.child.alive);
  }

  attachChild(child) {
    this.child = child;
    this.touch();
  }

  detachChild() {
    this.child = null;
  }

  touch() {
    this.lastActivityAt = nowMs();
    this.updatedAt = Math.max(this.updatedAt, this.lastActivityAt);
    this.onActivity();
  }

  nextLocalItemId(prefix) {
    this.localSeq += 1;
    return `${prefix}_l${this.localSeq}`;
  }

  addItem(item) {
    this.transcript.push(item);
    this.itemMap.set(item.id, item);
    return item;
  }

  emit(event) {
    this.publish(event);
  }

  emitTranscriptSnapshot() {
    this.emit({ type: 'transcript', items: this.transcript.map(snapshotItem) });
  }

  // --------------------------------------------------------------- prompting

  /**
   * Reserve a prompt run and insert the host-created user item. Called before
   * the Pi `prompt` command is sent, with events buffered while the run is in
   * the `starting` state so `run started` precedes item events.
   */
  preparePrompt({ runId, text, attachments, userItemId: explicitUserItemId }) {
    if (this.activeRun !== null) throw new HostError('busy', 'The chat is already working.');
    const now = nowMs();
    const userItemId = explicitUserItemId ?? this.nextLocalItemId('u');
    const userItem = compact({
      id: userItemId,
      role: 'user',
      kind: 'message',
      text: typeof text === 'string' ? text : '',
      createdAt: now,
      status: 'complete',
      runId,
      attachments: Array.isArray(attachments) && attachments.length > 0 ? attachments : undefined,
      turn: { startedAt: now, status: 'running' },
    });
    this.addItem(userItem);
    this.activeRun = {
      runId,
      startedAt: now,
      userItemId,
      userItem,
      state: 'starting',
      queue: [],
      abortRequested: false,
      sentAt: undefined,
      readAt: undefined,
      userEchoSeen: false,
      lastAssistantStopReason: undefined,
      lastAssistantError: undefined,
      errorItemAdded: false,
    };
    this.touch();
    return { runId, userItemId, userItem };
  }

  /** Undo preparePrompt when Pi rejects the prompt before acceptance. */
  rollbackPrompt(run) {
    if (!run || this.activeRun !== run) return;
    const index = this.transcript.indexOf(run.userItem);
    if (index !== -1) this.transcript.splice(index, 1);
    this.itemMap.delete(run.userItemId);
    this.activeRun = null;
    this.currentAssistant = null;
    this.doneItems.delete(run.userItemId);
  }

  /**
   * Publish `run started` and the transcript snapshot, then process events
   * buffered while Pi was accepting the prompt.
   */
  activateRun(run, { handled = false } = {}) {
    if (!run || this.activeRun !== run) return false;
    this.emit({ type: 'run', runId: run.runId, status: 'started', startedAt: run.startedAt });
    this.emitTranscriptSnapshot();
    run.state = 'active';
    const queued = run.queue;
    run.queue = [];
    for (const record of queued) {
      if (this.activeRun !== run) break;
      this.handleEvent(record);
    }
    if (run.settledRecord && this.activeRun === run) {
      const settledRecord = run.settledRecord;
      run.settledRecord = undefined;
      this.handleAgentSettled(settledRecord);
    }
    if (handled && this.activeRun === run) {
      this.finishRun('finished');
    } else if (run.abortRequested && this.activeRun === run) {
      this.finishRun('stopped');
    }
    return true;
  }

  // ------------------------------------------------------- follow-up inputs

  /** Record a follow-up Pi accepted into its queue (no transcript item yet). */
  recordPendingFollowUp({ mode, userItemId, text }) {
    const list = this.pendingFollowUps[mode];
    if (!list) throw new Error(`Unknown follow-up mode: ${String(mode)}`);
    this.pendingFollowUpSeq += 1;
    list.push({
      mode,
      userItemId,
      text: typeof text === 'string' ? text : '',
      seq: this.pendingFollowUpSeq,
    });
  }

  hasPendingFollowUps() {
    return (
      this.pendingFollowUps.steer.length > 0 ||
      this.pendingFollowUps.followUp.length > 0 ||
      this.deliveringFollowUps.length > 0
    );
  }

  /** Discard pending/delivering follow-up records (Stop clears the queue). */
  clearPendingFollowUps() {
    const cleared = {
      steer: this.pendingFollowUps.steer.splice(0),
      followUp: this.pendingFollowUps.followUp.splice(0),
      delivering: this.deliveringFollowUps.splice(0),
    };
    this.queueSnapshots = { steer: [], followUp: [] };
    return cleared;
  }

  /**
   * Pi's queue_update lists the full pending texts for steering and follow-up.
   * A text that disappeared moved to delivery; move the oldest host pending
   * entry of that mode to the delivering FIFO so the following user
   * message_start can be mapped to the returned userItemId without guessing.
   */
  handleQueueUpdate(record) {
    const steering = Array.isArray(record.steering) ? record.steering.filter((text) => typeof text === 'string') : [];
    const followUp = Array.isArray(record.followUp) ? record.followUp.filter((text) => typeof text === 'string') : [];
    this.reconcileQueue('steer', steering);
    this.reconcileQueue('followUp', followUp);
  }

  reconcileQueue(mode, next) {
    const previous = this.queueSnapshots[mode];
    if (Array.isArray(previous)) {
      let removed = 0;
      const remaining = new Map();
      for (const text of next) remaining.set(text, (remaining.get(text) ?? 0) + 1);
      for (const text of previous) {
        const count = remaining.get(text) ?? 0;
        if (count > 0) remaining.set(text, count - 1);
        else removed += 1;
      }
      const pending = this.pendingFollowUps[mode];
      for (let index = 0; index < removed && pending.length > 0; index += 1) {
        this.deliveringFollowUps.push(pending.shift());
      }
    }
    this.queueSnapshots[mode] = next;
  }

  takePendingFollowUpForUserMessage(text) {
    const candidates = [...this.deliveringFollowUps];
    for (const mode of ['steer', 'followUp']) candidates.push(...this.pendingFollowUps[mode]);
    if (candidates.length === 0) return null;

    const exact = candidates
      .filter((entry) => entry.text === text)
      .sort((left, right) => left.seq - right.seq)[0];
    if (exact) return this.removePendingFollowUpEntry(exact);

    if (this.deliveringFollowUps.length > 0) return this.deliveringFollowUps.shift();

    let oldest = null;
    for (const mode of ['steer', 'followUp']) {
      const entry = this.pendingFollowUps[mode][0];
      if (entry && (!oldest || entry.seq < oldest.seq)) oldest = entry;
    }
    if (!oldest) return null;
    return this.removePendingFollowUpEntry(oldest);
  }

  removePendingFollowUpEntry(entry) {
    const deliveringIndex = this.deliveringFollowUps.indexOf(entry);
    if (deliveringIndex !== -1) {
      this.deliveringFollowUps.splice(deliveringIndex, 1);
      return entry;
    }
    const list = this.pendingFollowUps[entry.mode];
    if (!list) return entry;
    const index = list.indexOf(entry);
    if (index !== -1) list.splice(index, 1);
    return entry;
  }

  // ------------------------------------------------------------- child events

  /** Buffer incoming Pi events while one follow-up prompt command is pending. */
  beginEventGate() {
    this.eventGate += 1;
  }

  /** Release one pending-attempt gate; the last release replays buffered events. */
  endEventGate() {
    if (this.eventGate === 0) return;
    this.eventGate -= 1;
    if (this.eventGate === 0) this.flushGatedEvents();
  }

  /**
   * Process currently buffered events. Called by the `started` follow-up path
   * to settle the previous run before adopting the new one while the gate is
   * still held; remaining events belong to the new run and replay on release.
   */
  flushGatedEvents() {
    while (this.gatedEvents.length > 0) {
      const events = this.gatedEvents;
      this.gatedEvents = [];
      for (const record of events) this.processEvent(record);
    }
  }

  /**
   * Process buffered events up to the point where the old active run settles
   * or the new run starts (agent_start). Remaining records stay gated for the
   * caller to release after preparing the new run.
   */
  flushSettlingEvents() {
    while (this.gatedEvents.length > 0 && this.activeRun !== null) {
      const next = this.gatedEvents[0];
      if (next && next.type === 'agent_start') break;
      this.gatedEvents.shift();
      this.processEvent(next);
      if (this.activeRun === null) break;
    }
  }

  /** Feed one Pi stdout record for this session. */
  handleEvent(record) {
    if (this.eventGate > 0) {
      this.gatedEvents.push(record);
      return;
    }
    this.processEvent(record);
  }

  processEvent(record) {
    if (!record || typeof record !== 'object') return;
    if (this.activeRun && this.activeRun.state === 'starting') {
      this.activeRun.queue.push(record);
      return;
    }
    this.touch();
    switch (record.type) {
      case 'message_start':
        this.handleMessageStart(record);
        break;
      case 'message_update':
        this.handleMessageUpdate(record);
        break;
      case 'message_end':
        this.handleMessageEnd(record);
        break;
      case 'tool_execution_start':
        this.handleToolExecutionStart(record);
        break;
      case 'tool_execution_update':
        this.handleToolExecutionUpdate(record);
        break;
      case 'tool_execution_end':
        this.handleToolExecutionEnd(record);
        break;
      case 'agent_settled':
        this.handleAgentSettled(record);
        break;
      case 'queue_update':
        this.handleQueueUpdate(record);
        break;
      case 'extension_ui_request':
        this.handleExtensionUiRequest(record);
        break;
      case 'session_info_changed': {
        const name = typeof record.name === 'string' && record.name.trim().length > 0 ? record.name.trim() : undefined;
        this.explicitTitle = name;
        this.onTitleChanged(name);
        break;
      }
      case 'thinking_level_changed': {
        if (typeof record.level === 'string' && record.level.length > 0) {
          this.thinking = record.level;
          this.thinkingOverride = true;
        }
        break;
      }
      case 'extension_error':
        this.logger?.warn?.('Pi extension reported an error', { event: typeof record.event === 'string' ? record.event : 'unknown' });
        break;
      default:
        // agent_start, turn_start, turn_end, agent_end, compaction/retry
        // notifications and bash_execution_update need no normalized event
        // of their own.
        break;
    }
  }

  ensureCurrentAssistant(record) {
    if (this.currentAssistant !== null) {
      if (!this.currentAssistant.model && record?.message) {
        const model = piModelId(record.message);
        if (model) this.currentAssistant.model = model;
      }
      return this.currentAssistant;
    }
    this.currentAssistant = {
      blocks: new Map(),
      model: record?.message ? piModelId(record.message) : undefined,
    };
    return this.currentAssistant;
  }

  handleMessageStart(record) {
    const message = record.message;
    if (!message || typeof message !== 'object') return;
    if (message.role === 'assistant') {
      this.ensureCurrentAssistant(record);
      this.emitSent();
      return;
    }
    if (message.role === 'user') {
      if (this.activeRun && !this.activeRun.userEchoSeen) {
        this.activeRun.userEchoSeen = true;
        return;
      }
      const text = typeof message.content === 'string' ? message.content : Array.isArray(message.content)
        ? message.content.filter((block) => block && block.type === 'text' && typeof block.text === 'string').map((block) => block.text).join('\n')
        : '';
      // A follow-up delivered from Pi's queue maps to the userItemId returned
      // when the prompt was accepted; the host publishes the item only now.
      const pending = this.takePendingFollowUpForUserMessage(text);
      if (pending) {
        const item = {
          id: pending.userItemId,
          role: 'user',
          kind: 'message',
          text,
          createdAt: nowMs(),
          status: 'complete',
          ...(this.activeRun ? { runId: this.activeRun.runId } : {}),
        };
        this.addItem(item);
        this.emitTranscriptSnapshot();
        return;
      }
      // A user message not created by the host (for example an extension
      // sending a message): add it and publish a transcript snapshot.
      if (text.length === 0) return;
      const item = {
        id: this.nextLocalItemId('u'),
        role: 'user',
        kind: 'message',
        text,
        createdAt: nowMs(),
        status: 'complete',
      };
      this.addItem(item);
      this.emitTranscriptSnapshot();
    }
  }

  handleMessageUpdate(record) {
    const event = record.assistantMessageEvent;
    if (!event || typeof event !== 'object') return;
    const assistant = this.ensureCurrentAssistant(record);
    this.emitSent();
    switch (event.type) {
      case 'start':
        return;
      case 'text_start':
      case 'text_delta':
      case 'text_end':
        this.handleTextBlockDelta(assistant, event, 'text');
        return;
      case 'thinking_start':
      case 'thinking_delta':
      case 'thinking_end':
        this.handleTextBlockDelta(assistant, event, 'thinking');
        return;
      case 'toolcall_start':
        this.handleToolCallStart(assistant, event);
        return;
      case 'toolcall_delta':
        this.handleToolCallDelta(assistant, event);
        return;
      case 'toolcall_end':
        this.handleToolCallEnd(assistant, event);
        return;
      default:
        return;
    }
  }

  handleTextBlockDelta(assistant, event, kind) {
    const contentIndex = Number.isInteger(event.contentIndex) ? event.contentIndex : 0;
    const blockKind = kind === 'thinking' ? 'thinking' : 'text';
    let block = assistant.blocks.get(contentIndex);
    if (!block || (block.kind !== 'text' && block.kind !== 'thinking')) {
      const itemId = this.nextLocalItemId(kind === 'thinking' ? 'k' : 'a');
      const item = {
        id: itemId,
        role: 'assistant',
        kind: kind === 'thinking' ? 'thinking' : 'message',
        text: '',
        createdAt: nowMs(),
        updatedAt: nowMs(),
        status: 'streaming',
        model: assistant.model,
        runId: this.activeRun?.runId,
      };
      this.addItem(item);
      block = { kind, itemId, lastEmitted: '', finalized: false };
      assistant.blocks.set(contentIndex, block);
      this.emitRead();
    }
    const item = this.itemMap.get(block.itemId);
    if (!item) return;
    if (event.type === 'text_start' || event.type === 'thinking_start') {
      item.status = 'streaming';
      item.updatedAt = nowMs();
      this.emitItemEvent(kind === 'thinking' ? 'thinking' : 'assistant', item, '', false);
      return;
    }
    const chunk = event.type === 'text_end' || event.type === 'thinking_end'
      ? (kind === 'thinking' ? event.content : event.content)
      : typeof event.delta === 'string' ? event.delta : '';
    const previous = block.lastEmitted;
    const next = event.type === 'text_end' || event.type === 'thinking_end' ? chunk : previous + chunk;
    const advanced = advanceStreamText(previous, next);
    block.lastEmitted = advanced.text;
    item.text = advanced.text;
    item.updatedAt = nowMs();
    if (advanced.delta.length > 0 || event.type === 'text_start' || event.type === 'thinking_start') {
      this.emitItemEvent(kind === 'thinking' ? 'thinking' : 'assistant', item, advanced.delta, false);
    } else if (event.type === 'text_end' || event.type === 'thinking_end') {
      // Confirm the authoritative end without a delta when nothing changed.
      this.emitItemEvent(kind === 'thinking' ? 'thinking' : 'assistant', item, '', false);
    }
  }

  ensureToolItem(callId, name) {
    const id = toolItemId(callId ?? this.nextLocalItemId('toolcall'));
    let item = this.itemMap.get(id);
    if (!item) {
      item = {
        id,
        role: 'assistant',
        kind: 'tool',
        text: '',
        createdAt: nowMs(),
        updatedAt: nowMs(),
        status: 'streaming',
        runId: this.activeRun?.runId,
        tool: {
          callId: typeof callId === 'string' ? callId : undefined,
          name: typeof name === 'string' && name.length > 0 ? name : 'tool',
          input: undefined,
          output: undefined,
          status: 'running',
        },
      };
      this.addItem(item);
    }
    return item;
  }

  handleToolCallStart(assistant, event) {
    const contentIndex = Number.isInteger(event.contentIndex) ? event.contentIndex : 0;
    let block = assistant.blocks.get(contentIndex);
    if (!block || block.kind !== 'toolcall') {
      const callId = typeof event.id === 'string' ? event.id : undefined;
      const name = typeof event.toolName === 'string' ? event.toolName : 'tool';
      const item = this.ensureToolItem(callId, name);
      block = { kind: 'toolcall', itemId: item.id, callId, name, argsJson: '', finalized: false };
      assistant.blocks.set(contentIndex, block);
      item.tool.name = name;
      item.updatedAt = nowMs();
      this.emitRead();
      this.emitItemEvent('tool', item, '', false);
    }
  }

  handleToolCallDelta(assistant, event) {
    const contentIndex = Number.isInteger(event.contentIndex) ? event.contentIndex : 0;
    let block = assistant.blocks.get(contentIndex);
    if (!block || block.kind !== 'toolcall') {
      this.handleToolCallStart(assistant, event);
      block = assistant.blocks.get(contentIndex);
    }
    if (!block) return;
    if (typeof event.delta === 'string') block.argsJson += event.delta;
    const item = this.itemMap.get(block.itemId);
    const parsed = parseToolArguments(block.argsJson);
    if (item && parsed !== undefined) {
      item.tool = { ...item.tool, input: parsed };
      item.updatedAt = nowMs();
    }
  }

  handleToolCallEnd(assistant, event) {
    const contentIndex = Number.isInteger(event.contentIndex) ? event.contentIndex : 0;
    const toolCall = event.toolCall && typeof event.toolCall === 'object' ? event.toolCall : {};
    let block = assistant.blocks.get(contentIndex);
    if (!block || block.kind !== 'toolcall') {
      this.handleToolCallStart(assistant, { ...event, id: toolCall.id, toolName: toolCall.name });
      block = assistant.blocks.get(contentIndex);
    }
    if (!block) return;
    const item = this.itemMap.get(block.itemId);
    if (!item) return;
    item.tool = {
      ...item.tool,
      callId: typeof toolCall.id === 'string' ? toolCall.id : item.tool.callId,
      name: typeof toolCall.name === 'string' && toolCall.name.length > 0 ? toolCall.name : item.tool.name,
      input: toolCall.arguments !== undefined ? toolCall.arguments : item.tool.input,
      status: 'running',
    };
    item.updatedAt = nowMs();
    this.emitItemEvent('tool', item, '', false);
  }

  handleToolExecutionStart(record) {
    const callId = typeof record.toolCallId === 'string' ? record.toolCallId : undefined;
    const name = typeof record.toolName === 'string' && record.toolName.length > 0 ? record.toolName : 'tool';
    if (!callId) return;
    const item = this.ensureToolItem(callId, name);
    item.tool = {
      ...item.tool,
      callId,
      name,
      input: record.args !== undefined ? record.args : item.tool.input,
      status: 'running',
    };
    if (item.status === 'complete') {
      // A duplicate start after finalization is ignored for status purposes.
      item.status = 'streaming';
    }
    item.updatedAt = nowMs();
    this.emitRead();
    this.emitItemEvent('tool', item, '', false);
  }

  handleToolExecutionUpdate(record) {
    const callId = typeof record.toolCallId === 'string' ? record.toolCallId : undefined;
    if (!callId) return;
    const item = this.ensureToolItem(callId, record.toolName);
    const output = toolOutputText(record.partialResult);
    const advanced = advanceStreamText(item.tool.output ?? '', output);
    // Keep item.text and tool.output in sync with the accumulated tool output.
    item.text = advanced.text;
    item.tool = {
      ...item.tool,
      name: typeof record.toolName === 'string' && record.toolName.length > 0 ? record.toolName : item.tool.name,
      input: record.args !== undefined ? record.args : item.tool.input,
      output: advanced.text,
      status: 'running',
    };
    item.updatedAt = nowMs();
    this.emitRead();
    this.emitItemEvent('tool', item, advanced.delta, false);
  }

  handleToolExecutionEnd(record) {
    const callId = typeof record.toolCallId === 'string' ? record.toolCallId : undefined;
    if (!callId) return;
    const item = this.ensureToolItem(callId, record.toolName);
    const output = toolOutputText(record.result);
    const previous = item.tool.output ?? item.text ?? '';
    const advanced = advanceStreamText(previous, output);
    item.text = advanced.text;
    item.tool = {
      ...item.tool,
      name: typeof record.toolName === 'string' && record.toolName.length > 0 ? record.toolName : item.tool.name,
      input: record.args !== undefined ? record.args : item.tool.input,
      output: advanced.text,
      status: record.isError === true ? 'error' : 'completed',
    };
    item.status = 'complete';
    item.updatedAt = nowMs();
    this.emitRead();
    this.emitItemDone('tool', item, advanced.delta);
  }

  handleMessageEnd(record) {
    const message = record.message;
    if (!message || typeof message !== 'object') return;
    if (message.role === 'assistant') {
      this.handleAssistantMessageEnd(message);
    } else if (message.role === 'toolResult') {
      const callId = typeof message.toolCallId === 'string' ? message.toolCallId : undefined;
      if (!callId) return;
      const item = this.ensureToolItem(callId, message.toolName);
      const output = toolResultText(message.content);
      const previous = item.tool.output ?? item.text ?? '';
      const advanced = advanceStreamText(previous, output);
      item.text = advanced.text;
      item.tool = {
        ...item.tool,
        name: typeof message.toolName === 'string' && message.toolName.length > 0 ? message.toolName : item.tool.name,
        output: advanced.text,
        status: message.isError === true ? 'error' : 'completed',
      };
      item.status = 'complete';
      item.updatedAt = nowMs();
      if (!this.doneItems.has(item.id)) {
        this.emitRead();
        this.emitItemDone('tool', item, advanced.delta);
      }
    } else if (message.role === 'user') {
      if (this.activeRun && !this.activeRun.userEchoSeen) {
        this.activeRun.userEchoSeen = true;
      }
    }
  }

  handleAssistantMessageEnd(message) {
    const assistant = this.ensureCurrentAssistant({ message });
    const stopReason = message.stopReason;
    const finalStatus = stopReason === 'error' ? 'failed' : stopReason === 'aborted' ? 'stopped' : 'complete';
    const blocks = Array.isArray(message.content) ? message.content : [];
    const seenTextOrThinking = new Set();
    const seenToolCalls = new Set();

    for (let index = 0; index < blocks.length; index += 1) {
      const block = blocks[index];
      if (!block || typeof block !== 'object') continue;
      if (block.type === 'text' || block.type === 'thinking') {
        seenTextOrThinking.add(index);
        const key = index;
        let state = assistant.blocks.get(key);
        if (!state) {
          const itemId = this.nextLocalItemId(block.type === 'thinking' ? 'k' : 'a');
          const item = {
            id: itemId,
            role: 'assistant',
            kind: block.type === 'thinking' ? 'thinking' : 'message',
            text: '',
            createdAt: nowMs(),
            updatedAt: nowMs(),
            status: 'streaming',
            model: assistant.model,
            runId: this.activeRun?.runId,
          };
          this.addItem(item);
          state = { kind: block.type, itemId, lastEmitted: '', finalized: false };
          assistant.blocks.set(key, state);
          this.emitRead();
        }
        const item = this.itemMap.get(state.itemId);
        if (!item) continue;
        const content = block.type === 'thinking' ? (typeof block.thinking === 'string' ? block.thinking : '') : (typeof block.text === 'string' ? block.text : '');
        const advanced = advanceStreamText(state.lastEmitted, content);
        state.lastEmitted = advanced.text;
        item.text = advanced.text;
        item.status = finalStatus;
        item.updatedAt = nowMs();
        if (!state.finalized) {
          state.finalized = true;
          this.emitRead();
          this.emitItemDone(block.type === 'thinking' ? 'thinking' : 'assistant', item, advanced.delta);
        } else if (advanced.delta.length > 0) {
          this.emitItemEvent(block.type === 'thinking' ? 'thinking' : 'assistant', item, advanced.delta, false);
        }
      } else if (block.type === 'toolCall') {
        seenToolCalls.add(index);
        const callId = typeof block.id === 'string' ? block.id : undefined;
        let state = assistant.blocks.get(index);
        if (!state || state.kind !== 'toolcall') {
          const item = this.ensureToolItem(callId, block.name);
          state = { kind: 'toolcall', itemId: item.id, callId, name: block.name, argsJson: '', finalized: false };
          assistant.blocks.set(index, state);
        }
        const item = this.itemMap.get(state.itemId);
        if (!item) continue;
        item.tool = {
          ...item.tool,
          callId: callId ?? item.tool.callId,
          name: typeof block.name === 'string' && block.name.length > 0 ? block.name : item.tool.name,
          input: block.arguments !== undefined ? block.arguments : item.tool.input,
        };
        item.updatedAt = nowMs();
        if (finalStatus !== 'complete' && !this.doneItems.has(item.id)) {
          item.status = finalStatus;
          item.tool = { ...item.tool, status: 'error' };
          this.emitItemDone('tool', item, '');
        }
      }
    }

    // Finalize any streamed blocks that are no longer present in the final
    // message (defensive: authoritative message_end wins).
    for (const [key, state] of assistant.blocks) {
      if (state.kind === 'toolcall' || seenTextOrThinking.has(key)) continue;
      if (state.finalized) continue;
      const item = this.itemMap.get(state.itemId);
      if (!item) continue;
      item.status = finalStatus;
      item.updatedAt = nowMs();
      state.finalized = true;
      this.emitItemDone(state.kind === 'thinking' ? 'thinking' : 'assistant', item, '');
    }
    for (const [key, state] of assistant.blocks) {
      if (state.kind !== 'toolcall' || seenToolCalls.has(key)) continue;
      if (state.finalized) continue;
      const item = this.itemMap.get(state.itemId);
      if (!item) continue;
      if (finalStatus !== 'complete' && !this.doneItems.has(item.id)) {
        item.status = finalStatus;
        item.tool = { ...item.tool, status: 'error' };
        state.finalized = true;
        this.emitItemDone('tool', item, '');
      }
    }

    if (stopReason === 'error' && typeof message.errorMessage === 'string' && message.errorMessage.length > 0) {
      const runId = this.activeRun?.runId;
      const already = this.transcript.some((item) => item.kind === 'error' && item.runId === runId && item.text === message.errorMessage);
      if (!already && !this.activeRun?.errorItemAdded) {
        const item = errorItem({
          id: this.nextLocalItemId('e'),
          text: message.errorMessage,
          createdAt: nowMs(),
          runId,
        });
        this.addItem(item);
        if (this.activeRun) this.activeRun.errorItemAdded = true;
        this.emitTranscriptSnapshot();
      }
    }

    if (this.activeRun) {
      this.activeRun.lastAssistantStopReason = stopReason;
      this.activeRun.lastAssistantError = typeof message.errorMessage === 'string' ? message.errorMessage : undefined;
    }
    this.currentAssistant = null;
  }

  emitItemEvent(type, item, delta, done) {
    const payload = {
      type,
      itemId: item.id,
      item: snapshotItem(item),
      delta: typeof delta === 'string' ? delta : '',
      done: done === true,
    };
    if (item.runId ?? this.activeRun?.runId) payload.runId = item.runId ?? this.activeRun.runId;
    this.emit(payload);
  }

  emitItemDone(type, item, delta) {
    if (this.doneItems.has(item.id)) return;
    this.doneItems.add(item.id);
    item.status = item.status === 'streaming' ? 'complete' : item.status;
    this.emitItemEvent(type, item, delta, true);
  }

  // ------------------------------------------------------------- delivery

  emitSent() {
    const run = this.activeRun;
    if (!run || run.sentAt !== undefined) return;
    const at = nowMs();
    run.sentAt = at;
    run.userItem.delivery = { ...(run.userItem.delivery ?? {}), sentAt: at };
    this.emit({ type: 'delivery', itemId: run.userItemId, runId: run.runId, phase: 'sent', at });
  }

  emitRead() {
    const run = this.activeRun;
    if (!run) return;
    if (run.sentAt === undefined) this.emitSent();
    if (run.readAt !== undefined) return;
    const at = nowMs();
    run.readAt = at;
    run.userItem.delivery = { ...(run.userItem.delivery ?? {}), readAt: at };
    this.emit({ type: 'delivery', itemId: run.userItemId, runId: run.runId, phase: 'read', at });
  }

  emitFailed(at, message) {
    const run = this.activeRun;
    if (!run) return;
    if (run.readAt !== undefined) return; // never downgrade a read item
    run.userItem.delivery = { ...(run.userItem.delivery ?? {}), failedAt: at, error: message };
    const payload = { type: 'delivery', itemId: run.userItemId, runId: run.runId, phase: 'failed', at };
    if (typeof message === 'string' && message.length > 0) payload.error = message;
    this.emit(payload);
  }

  // ---------------------------------------------------------------- run end

  handleAgentSettled(record) {
    const run = this.activeRun;
    if (!run) return;
    if (run.state === 'starting') {
      // The prompt handler owns activation; replay this settlement after the
      // starting events have been flushed.
      run.settledRecord = record;
      return;
    }
    const aborted = record.aborted === true;
    if (run.abortRequested || aborted) {
      this.finishRun('stopped');
      return;
    }
    if (run.lastAssistantStopReason === 'error' || run.lastAssistantStopReason === 'aborted') {
      if (run.lastAssistantStopReason === 'aborted') {
        this.finishRun('stopped');
        return;
      }
      this.finishRun('error', { error: run.lastAssistantError ?? 'The model request failed.' });
      return;
    }
    this.finishRun('finished');
  }

  /**
   * End the active run, finalizing streaming items and publishing the
   * terminal run event.
   */
  finishRun(status, { error } = {}) {
    const run = this.activeRun;
    if (!run) return;
    const itemStatus = status === 'finished' ? 'complete' : status === 'stopped' ? 'stopped' : 'failed';
    for (const item of [...this.transcript]) {
      if (item.status !== 'streaming' || this.doneItems.has(item.id)) continue;
      if (item.runId !== run.runId) continue;
      if (item.kind === 'message' || item.kind === 'thinking') {
        if (item.role !== 'assistant') continue;
        item.status = itemStatus;
        item.updatedAt = nowMs();
        this.doneItems.add(item.id);
        this.emitItemEvent(item.kind === 'thinking' ? 'thinking' : 'assistant', item, '', true);
      } else if (item.kind === 'tool') {
        item.status = itemStatus;
        item.tool = { ...item.tool, status: itemStatus === 'complete' ? 'completed' : 'error' };
        item.updatedAt = nowMs();
        this.doneItems.add(item.id);
        this.emitItemEvent('tool', item, '', true);
      }
    }
    this.cancelPendingInteractions('cancelled', { notifyChild: this.hasLiveChild() });
    const endedAt = nowMs();
    if (run.userItem) {
      run.userItem.turn = { startedAt: run.startedAt, endedAt, status };
    }
    if (status === 'error') {
      const message = typeof error === 'string' && error.length > 0 ? error : 'The model request failed.';
      const already = this.transcript.some((item) => item.kind === 'error' && item.runId === run.runId);
      if (!already) {
        const item = errorItem({ id: this.nextLocalItemId('e'), text: message, createdAt: endedAt, runId: run.runId });
        this.addItem(item);
        this.emitTranscriptSnapshot();
      }
      this.emitFailed(endedAt, message);
      this.emit({ type: 'run', runId: run.runId, status: 'error', error: { code: 'bad-request', message }, endedAt });
    } else {
      this.emit({ type: 'run', runId: run.runId, status, endedAt });
    }
    this.activeRun = null;
    this.currentAssistant = null;
    this.clearPendingFollowUps();
    this.touch();
    try {
      this.onRunFinished();
    } catch (error2) {
      this.logger?.warn?.('onRunFinished failed', { message: error2?.message ?? String(error2) });
    }
  }

  /** Stop the current run (idempotent). Returns `{ stopped, runId? }`. */
  async stopRun() {
    const run = this.activeRun;
    if (!run) {
      const hadPending = this.hasPendingFollowUps();
      this.clearPendingFollowUps();
      if (hadPending && this.hasLiveChild()) {
        try {
          await this.child.sendCommand('clear_queue', {}, { timeoutMs: this.abortTimeoutMs });
        } catch {
          // Pi may already be idle; no queued inputs remain.
        }
      }
      return { stopped: false };
    }
    run.abortRequested = true;
    this.cancelPendingInteractions('cancelled', { notifyChild: this.hasLiveChild() });
    // AgentLAN Stop discards queued follow-ups. Clear host records first so
    // discarded messages can never be mapped later, then ask Pi to drop its
    // own steering/follow-up queue before abort (Pi abort alone would keep
    // those queued messages).
    this.clearPendingFollowUps();
    if (this.hasLiveChild()) {
      try {
        await this.child.sendCommand('clear_queue', {}, { timeoutMs: this.abortTimeoutMs });
      } catch (error) {
        this.logger?.debug?.('Pi clear_queue command failed', { code: error?.code ?? 'error' });
      }
    }
    if (run.state === 'starting') {
      // The prompt handler will activate and immediately settle the run.
      if (this.hasLiveChild()) {
        try {
          await this.child.sendCommand('abort', {}, { timeoutMs: this.abortTimeoutMs });
        } catch {
          // The child may have exited; the prompt handler settles on failure.
        }
      }
      return { stopped: true, runId: run.runId };
    }
    if (this.hasLiveChild()) {
      try {
        await this.child.sendCommand('abort', {}, { timeoutMs: this.abortTimeoutMs });
      } catch (error) {
        this.logger?.warn?.('Pi abort command failed', { code: error?.code ?? 'error' });
      }
    }
    if (this.activeRun === run) this.finishRun('stopped');
    return { stopped: true, runId: run.runId };
  }

  // ----------------------------------------------------------- interactions

  handleExtensionUiRequest(record) {
    const id = this.nextInteractionId();
    const now = nowMs();
    const mapped = mapExtensionUiRequest(record, { id, now });
    if (mapped === null) return; // fire-and-forget extension UI method
    if (mapped.cancel === true) {
      this.sendChildRecord(cancelInteractionRecord(mapped.route));
      return;
    }
    let interaction;
    try {
      interaction = this.store.add(mapped.interaction, { sessionId: this.id });
    } catch (error) {
      this.logger?.warn?.('Could not register Pi interaction', { message: error?.message ?? String(error) });
      this.sendChildRecord(cancelInteractionRecord(mapped.route));
      return;
    }
    this.interactionRoutes.set(interaction.id, mapped.route);
    if (typeof interaction.expiresAt === 'number') {
      const delay = Math.max(0, interaction.expiresAt - now);
      const timer = setTimeout(() => this.expireInteraction(interaction.id), delay);
      timer.unref?.();
      this.interactionTimers.set(interaction.id, timer);
    }
    this.emit({ type: 'interaction', action: 'requested', interaction });
  }

  expireInteraction(interactionId) {
    if (!this.interactionRoutes.has(interactionId)) return;
    const route = this.interactionRoutes.get(interactionId);
    this.clearInteractionTimer(interactionId);
    this.interactionRoutes.delete(interactionId);
    const resolved = this.store.resolve(interactionId, { status: 'expired' });
    if (this.hasLiveChild()) this.sendChildRecord(cancelInteractionRecord(route));
    if (resolved) this.emit({ type: 'interaction', action: 'resolved', interaction: resolved });
  }

  clearInteractionTimer(interactionId) {
    const timer = this.interactionTimers.get(interactionId);
    if (timer) clearTimeout(timer);
    this.interactionTimers.delete(interactionId);
  }

  /**
   * Route a settled interaction answer to the live child and publish the
   * resolved event. Called after InteractionStore.answer() succeeded.
   */
  routeInteractionAnswer(resolved) {
    const route = this.interactionRoutes.get(resolved.id);
    this.clearInteractionTimer(resolved.id);
    this.interactionRoutes.delete(resolved.id);
    if (route) {
      try {
        const record = buildInteractionAnswerRecord(route, resolved.resolution?.answer);
        this.sendChildRecord(record);
      } catch (error) {
        this.logger?.warn?.('Could not route interaction answer to Pi', { message: error?.message ?? String(error) });
      }
    }
    this.emit({ type: 'interaction', action: 'resolved', interaction: resolved });
  }

  cancelPendingInteractions(settlement = 'cancelled', { notifyChild = false } = {}) {
    const pending = this.store.pendingInteractions(this.id);
    for (const interaction of pending) {
      const route = this.interactionRoutes.get(interaction.id);
      this.clearInteractionTimer(interaction.id);
      this.interactionRoutes.delete(interaction.id);
      const resolved = this.store.resolve(interaction.id, { status: settlement });
      if (notifyChild && this.hasLiveChild() && route) this.sendChildRecord(cancelInteractionRecord(route));
      if (resolved) this.emit({ type: 'interaction', action: 'resolved', interaction: resolved });
    }
  }

  sendChildRecord(record) {
    if (!record || !this.hasLiveChild()) return false;
    try {
      this.child.sendRecord(record);
      return true;
    } catch (error) {
      this.logger?.debug?.('Could not write to Pi child', { message: error?.message ?? String(error) });
      return false;
    }
  }

  // ------------------------------------------------------------- child exit

  handleChildExit(info = {}) {
    const hadChild = this.child !== null;
    this.child = null;
    if (!hadChild) return;
    if (this.activeRun && this.activeRun.state === 'starting') {
      // The prompt handler will observe the rejected command and roll back.
      this.cancelPendingInteractions('cancelled', { notifyChild: false });
      this.clearPendingFollowUps();
      return;
    }
    this.cancelPendingInteractions('cancelled', { notifyChild: false });
    this.clearPendingFollowUps();
    if (this.activeRun) {
      const status = this.activeRun.abortRequested || info.expected === true ? 'stopped' : 'error';
      this.finishRun(status, { error: status === 'error' ? 'The Pi process exited unexpectedly.' : undefined });
    } else if (info.expected !== true) {
      try {
        this.publishError({
          code: 'bad-request',
          message: 'The Pi process exited unexpectedly.',
          sessionId: this.id,
          scope: 'session',
        });
      } catch {
        // ignore
      }
    }
  }

  // ----------------------------------------------------------------- summary

  summarizedTitle() {
    return this.explicitTitle ?? this.firstPrompt ?? '';
  }

  summaryBase() {
    return {
      id: this.id,
      title: this.summarizedTitle(),
      workspaceId: this.workspaceId,
      createdAt: this.createdAt,
      updatedAt: this.updatedAt,
      pinned: false,
      archived: false,
      running: this.activeRun !== null,
      pendingInteractions: this.store.pendingCount(this.id),
      preview: this.preview,
      model: this.model,
      thinking: this.thinking,
    };
  }

  refreshDerivedFieldsFromTranscript() {
    let first = this.firstPrompt;
    let preview = this.preview;
    for (const item of this.transcript) {
      if (first === undefined && item.role === 'user' && item.kind === 'message' && item.text.trim().length > 0) {
        first = previewSnippet(item.text, 120).replace(/…$/, '');
      }
      if ((item.role === 'user' || item.role === 'assistant') && (item.kind === 'message' || item.kind === 'thinking') && item.text.trim().length > 0) {
        preview = previewSnippet(item.text);
      }
    }
    if (first !== undefined) this.firstPrompt = first;
    if (preview !== undefined) this.preview = preview;
  }

  dispose() {
    for (const timer of this.interactionTimers.values()) clearTimeout(timer);
    this.interactionTimers.clear();
    this.interactionRoutes.clear();
    this.child = null;
  }
}
