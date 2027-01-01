import { AgentUpdates } from './agent-updates.js';
import { normalizeToolResult } from './tool-results.js';

/**
 * Normalized AgentLAN transcript built from DSH session events.
 *
 * DSH records every model-visible fact as a typed session event in an
 * append-only log (`user/message`, `assistant/message`, `tool/call`,
 * `tool/result`, `turn/start`, `turn/end`, ...), and streams transient model
 * deltas as `agent/assistant-stream` frames. This module turns that stream into
 * the normalized TranscriptItem list and AgentLAN events defined by
 * docs/host-protocol.md.
 *
 * Item ids are deterministic so a transcript rebuilt from the durable log
 * matches live updates:
 *   user_<rpcId|messageId>   user prompts
 *   think_<turn>_<step>      reasoning/thinking of one assistant step
 *   asst_<turn>_<step>       assistant text of one assistant step
 *   tool_<callId>            one tool call and its result
 *   update_<seq>             subagent/agent-team update rows (agentUpdate)
 */

function compact(object) {
  const output = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) output[key] = value;
  }
  return output;
}

/** Concatenate the text blocks of a DSH message/content list. */
export function joinTextBlocks(content) {
  if (!Array.isArray(content)) return '';
  return content
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('');
}

/** Concatenate the reasoning blocks of a DSH message/content list. */
export function joinReasoningBlocks(content) {
  if (!Array.isArray(content)) return '';
  return content
    .filter((block) => block && block.type === 'reasoning' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('');
}

/**
 * First streamed delta time for each streamed block kind in a DSH
 * `assistant/message` compact stream. DSH stores the same timestamps on the
 * live transient frames, so a cold/history rebuild can keep the same createdAt
 * as the live streamed item instead of the later durable commit time.
 */
function streamStartTimes(stream) {
  const starts = {};
  if (!Array.isArray(stream)) return starts;
  for (const entry of stream) {
    if (!entry || typeof entry !== 'object') continue;
    if (entry.type === 'reasoning-chunks' && starts.thinking === undefined && typeof entry.time0 === 'number') {
      starts.thinking = entry.time0;
    } else if (entry.type === 'text-chunks' && starts.text === undefined && typeof entry.time0 === 'number') {
      starts.text = entry.time0;
    } else if (entry.type === 'chunk' && entry.chunk && typeof entry.time === 'number') {
      if (entry.chunk.type === 'reasoning-delta' && starts.thinking === undefined) starts.thinking = entry.time;
      else if (entry.chunk.type === 'text-delta' && starts.text === undefined) starts.text = entry.time;
    }
  }
  return starts;
}

/** Deterministic user item id for one request id minted by the host. */
export function userItemIdForRequest(requestId) {
  return `user_${requestId}`;
}

/**
 * Deterministic user item id for one durable DSH `user/message` event.
 *
 * A prompt admitted through `sessionController.prompt` carries its `requestId`
 * as `source.rpcId`, so its item id matches `userItemIdForRequest(requestId)`.
 * Prompts started outside AgentLAN use the message id, then the event seq.
 */
export function userItemIdForEvent(event) {
  const message = event?.data;
  const rpcId = message?.source?.rpcId;
  if (typeof rpcId === 'string' && rpcId.length > 0) return `user_${rpcId}`;
  if (typeof message?.id === 'string' && message.id.length > 0) return `user_${message.id}`;
  return `user_evt_${event?.seq}`;
}

function attachmentsFromContent(content) {
  if (!Array.isArray(content)) return undefined;
  const attachments = [];
  let index = 0;
  for (const block of content) {
    if (!block || !block.attachment) continue;
    if (block.type === 'image') {
      const ref = block.attachment;
      attachments.push({
        id: typeof ref.attachmentId === 'string' && ref.attachmentId.length > 0 ? ref.attachmentId : `img_${index}`,
        name: typeof ref.name === 'string' && ref.name.length > 0 ? ref.name : 'image',
        mime: typeof ref.mediaType === 'string' && ref.mediaType.length > 0 ? ref.mediaType : 'image/*',
        size: Number.isFinite(ref.bytes) ? ref.bytes : 0,
        kind: 'image',
      });
      index += 1;
    } else if (block.type === 'file') {
      const ref = block.attachment;
      attachments.push({
        id: typeof ref.attachmentId === 'string' && ref.attachmentId.length > 0 ? ref.attachmentId : `file_${index}`,
        name: typeof ref.name === 'string' && ref.name.length > 0 ? ref.name : 'file',
        mime: 'application/octet-stream',
        size: Number.isFinite(ref.bytes) ? ref.bytes : 0,
        kind: 'file',
      });
      index += 1;
    }
  }
  return attachments.length > 0 ? attachments : undefined;
}

function parseToolInput(args) {
  if (typeof args !== 'string' || args.trim().length === 0) return undefined;
  try {
    return JSON.parse(args);
  } catch {
    return args;
  }
}

const APPROVED_ITEM_STATUSES = new Set(['streaming', 'complete', 'failed', 'stopped']);

/** Map a DSH turn end reason to the AgentLAN terminal run status and error. */
export function mapTurnEndReason(reason) {
  const kind = reason?.kind;
  switch (kind) {
    case 'completed':
    case 'max-tokens':
    case 'blocked':
    case 'forked':
      return { status: 'finished' };
    case 'aborted':
      return { status: 'stopped' };
    case 'interrupted':
      return { status: 'stopped' };
    case 'error': {
      const failure = reason?.error;
      const message =
        typeof failure?.message === 'string' && failure.message.trim().length > 0
          ? failure.message
          : 'The DSH run failed.';
      return { status: 'error', error: { code: 'bad-request', message } };
    }
    default:
      return { status: 'finished' };
  }
}

/** Map a DSH turn end reason to the status of unfinished transcript items. */
export function itemStatusForTurnEnd(reason) {
  switch (reason?.kind) {
    case 'aborted':
    case 'interrupted':
      return 'stopped';
    case 'error':
      return 'failed';
    default:
      return 'complete';
  }
}

/**
 * Mutable transcript state for one session. Handles durable DSH events and
 * transient assistant stream frames, and produces AgentLAN events for live
 * publishing.
 */
export class TranscriptState {
  /**
   * @param {string} sessionId
   * @param {{
   *   now?: () => number,
   *   runIdForTurn?: (turn: number) => string,
   *   agentUpdates?: boolean,
   *   teamEnabled?: () => boolean,
   *   rootSessionId?: string,
   * }} [options]
   */
  constructor(sessionId, { now = Date.now, runIdForTurn, agentUpdates, teamEnabled, rootSessionId } = {}) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) throw new TypeError('sessionId is required');
    this.sessionId = sessionId;
    this.now = now;
    this.runIdForTurn = typeof runIdForTurn === 'function' ? runIdForTurn : (turn) => `run_turn_${turn}`;
    this.items = new Map();
    this.order = [];
    this.turnOfItem = new Map();
    this.attempts = new Map();
    this.turns = new Map();
    this.lastSeq = -1;
    this.currentTurn = null;
    // Subagent/Agent Teams main-chat normalization (protocol 1 additive, v1.3).
    this.agentUpdates =
      agentUpdates === false ? null : new AgentUpdates({ teamEnabled, rootSessionId: rootSessionId ?? sessionId });
  }

  /** Build a transcript from a complete durable event log (cold or live). */
  static fromEvents(sessionId, events, options = {}) {
    const state = new TranscriptState(sessionId, options);
    for (const event of Array.isArray(events) ? events : []) {
      state.ingestDurable(event, { live: false });
    }
    return state;
  }

  /**
   * Preserve in-flight live presentation state when this state was rebuilt
   * from the durable log.
   *
   * DSH's transient `agent/assistant-stream` frames are not durable until the
   * attempt settles as `assistant/message` or `assistant/attempt`. A rebuild
   * for `sessions.open` therefore starts without the streaming thinking/answer
   * items and without the `attemptId -> { turn, step }` registrations that let
   * later chunks address them. Without this transfer, opening a chat while a
   * step streams drops the in-flight thinking row and ignores every later
   * chunk for that attempt until its durable commit, when the details reappear
   * all at once.
   *
   * Only live state the durable log does not already settle is carried:
   * attempts and streaming thinking/answer items whose turn is still open in
   * the log and whose turn/step has no durable settlement. Items already
   * present in this state (from the durable log) win, and carried items are
   * inserted at their previous position relative to shared items so
   * interleaved rows (for example agent updates) keep their order.
   *
   * @param {TranscriptState | undefined} previous the state installed before this rebuild
   * @param {{ events?: unknown[] }} [options] durable log this state was built from
   */
  carryLiveStateFrom(previous, { events = [] } = {}) {
    if (!(previous instanceof TranscriptState) || previous === this) return;
    const openTurns = new Set();
    const settledSteps = new Set();
    for (const event of Array.isArray(events) ? events : []) {
      if (!event || typeof event !== 'object') continue;
      const turn = event.data?.turn;
      const step = event.data?.step;
      if (event.type === 'turn/start' && Number.isFinite(turn)) openTurns.add(turn);
      else if (event.type === 'turn/end' && Number.isFinite(turn)) openTurns.delete(turn);
      else if (
        (event.type === 'assistant/message' || event.type === 'assistant/attempt') &&
        Number.isFinite(turn) &&
        Number.isFinite(step)
      ) {
        settledSteps.add(`${turn}:${step}`);
      }
    }
    for (const [attemptId, attempt] of previous.attempts) {
      if (!attempt || !Number.isFinite(attempt.turn) || !Number.isFinite(attempt.step)) continue;
      if (!openTurns.has(attempt.turn) || settledSteps.has(`${attempt.turn}:${attempt.step}`)) continue;
      if (!this.attempts.has(attemptId)) this.attempts.set(attemptId, { ...attempt });
    }
    const carried = [];
    for (const id of previous.order) {
      const item = previous.items.get(id);
      if (!item || item.status !== 'streaming') continue;
      if (item.kind !== 'thinking' && item.kind !== 'message') continue;
      if (this.items.has(id)) continue;
      const match = /^(?:think|asst)_(\d+)_(\d+)$/u.exec(id);
      if (!match) continue;
      const turn = Number(match[1]);
      const step = Number(match[2]);
      if (!openTurns.has(turn) || settledSteps.has(`${turn}:${step}`)) continue;
      this.items.set(id, item);
      this.turnOfItem.set(id, previous.turnOfItem.get(id) ?? turn);
      carried.push(id);
    }
    if (carried.length === 0) return;
    const carriedSet = new Set(carried);
    const currentOrder = new Set(this.order);
    const groups = new Map();
    for (const id of carried) {
      let anchor = null;
      const start = previous.order.indexOf(id);
      for (let index = start + 1; index < previous.order.length; index += 1) {
        const candidate = previous.order[index];
        if (carriedSet.has(candidate)) continue;
        if (currentOrder.has(candidate)) {
          anchor = candidate;
          break;
        }
      }
      const group = groups.get(anchor);
      if (group) group.push(id);
      else groups.set(anchor, [id]);
    }
    const order = [];
    for (const id of this.order) {
      const group = groups.get(id);
      if (group) order.push(...group);
      order.push(id);
    }
    const tail = groups.get(null);
    if (tail) order.push(...tail);
    this.order = order;
  }

  /** Current normalized transcript items in display order. */
  snapshot() {
    return this.order.map((id) => this.items.get(id)).filter(Boolean);
  }

  /** Current item text (used for delta computation). */
  textOf(itemId) {
    return this.items.get(itemId)?.text ?? '';
  }

  /** Turn-timing block for one DSH turn, or undefined when its start is unknown. */
  turnTimingFor(turn) {
    if (!Number.isFinite(turn)) return undefined;
    const record = this.turns.get(turn);
    if (!record || typeof record.startedAt !== 'number') return undefined;
    return compact({
      startedAt: record.startedAt,
      ...(typeof record.endedAt === 'number' ? { endedAt: record.endedAt } : {}),
      status: record.status,
    });
  }

  /** Record a durable `turn/start` timestamp (events without a time add no timing). */
  startTurn(turn, time) {
    if (!Number.isFinite(turn) || typeof time !== 'number' || !Number.isFinite(time)) return;
    this.turns.set(turn, { turn, startedAt: time, status: 'running' });
  }

  /** Record a durable `turn/end` timestamp and refresh that turn's user item. */
  finishTurn(turn, reason, time) {
    if (!Number.isFinite(turn)) return;
    const existing = this.turns.get(turn);
    if (!existing || typeof existing.startedAt !== 'number') return;
    const status = mapTurnEndReason(reason).status;
    const next = { ...existing, status };
    if (typeof time === 'number' && Number.isFinite(time)) next.endedAt = time;
    this.turns.set(turn, next);
    const block = this.turnTimingFor(turn);
    for (const id of [...this.order]) {
      const item = this.items.get(id);
      if (!item || item.role !== 'user' || item.kind !== 'message') continue;
      if (this.turnOfItem.get(id) !== turn) continue;
      this.touch({ ...item, turn: { ...block } });
    }
  }

  /**
   * Attach or merge a delivery block on a user item in place. Delivery state
   * is live information carried in transcript snapshots/sessions.open so a
   * reconnecting client sees the strongest state the host still knows.
   *
   * @param {string} itemId
   * @param {object} delivery partial or complete delivery block
   * @returns {boolean} true when a user item was updated
   */
  setDelivery(itemId, delivery) {
    const existing = this.items.get(itemId);
    if (!existing || existing.role !== 'user') return false;
    const merged = compact({ ...(existing.delivery ?? {}), ...(delivery ?? {}) });
    if (Object.keys(merged).length === 0) return false;
    existing.delivery = merged;
    return true;
  }

  /**
   * Id of the first (prompt) user item belonging to a run, or undefined.
   * A DSH turn can hold queued follow-up user messages; delivery ticks always
   * target the prompt that created the run.
   */
  findUserItemIdForRun(runId) {
    if (typeof runId !== 'string' || runId.length === 0) return undefined;
    for (const id of this.order) {
      const item = this.items.get(id);
      if (item && item.role === 'user' && item.runId === runId) return item.id;
    }
    return undefined;
  }

  touch(item) {
    if (!this.items.has(item.id)) this.order.push(item.id);
    this.items.set(item.id, item);
  }

  remove(itemId) {
    if (!this.items.has(itemId)) return;
    this.items.delete(itemId);
    this.turnOfItem.delete(itemId);
    const index = this.order.indexOf(itemId);
    if (index !== -1) this.order.splice(index, 1);
  }

  forgetAttempts(turn, step) {
    for (const [attemptId, attempt] of this.attempts) {
      if (attempt.turn === turn && attempt.step === step) this.attempts.delete(attemptId);
    }
  }

  /**
   * Apply one durable DSH session event.
   *
   * @param {object} event DSH wire event: { type, seq, time, data, surfaceOp? }
   * @param {{ live?: boolean }} [options]
   * @returns {object[]} AgentLAN events to publish when live
   */
  ingestDurable(event, { live = false } = {}) {
    if (!event || typeof event !== 'object' || typeof event.type !== 'string') return [];
    if (typeof event.seq === 'number') {
      if (event.seq <= this.lastSeq) return [];
      this.lastSeq = event.seq;
    }
    // Surface replacements (compaction, pruning) change only the model-visible
    // view; the chat transcript keeps the original messages.
    if (event.surfaceOp !== undefined && event.surfaceOp !== 'append') return [];

    const data = event.data;
    switch (event.type) {
      case 'turn/start':
        if (typeof data?.turn === 'number') {
          this.currentTurn = data.turn;
          this.startTurn(data.turn, event.time);
        }
        return [];
      case 'turn/end': {
        this.finishTurn(data?.turn, data?.reason, event.time);
        const events = this.finalizeTurn(data?.turn, itemStatusForTurnEnd(data?.reason));
        return live ? events : [];
      }
      case 'subagent/catalog':
        if (this.agentUpdates) this.agentUpdates.recordCatalog(event);
        return [];
      case 'user/message':
        return this.handleUserMessage(event, live);
      case 'assistant/message':
        return this.handleAssistantMessage(event, live);
      case 'assistant/attempt':
        return this.handleAssistantAttempt(event, live);
      case 'tool/call':
        return this.handleToolCall(event, live);
      case 'tool/result':
        return this.handleToolResult(event, live);
      default:
        return [];
    }
  }

  handleUserMessage(event, emit = true) {
    const message = event.data;
    if (!message || typeof message !== 'object' || message.role !== 'user') return [];
    if (message.source?.kind !== 'user') return this.handleAgentUpdateMessage(event, emit);
    const id = userItemIdForEvent(event);
    if (this.items.has(id)) return [];
    const text = joinTextBlocks(message.content);
    const attachments = attachmentsFromContent(message.content);
    const turn = this.currentTurn;
    const item = compact({
      id,
      role: 'user',
      kind: 'message',
      text,
      createdAt: typeof event.time === 'number' ? event.time : this.now(),
      status: 'complete',
      runId: turn === null ? undefined : this.runIdForTurn(turn),
      attachments,
      turn: turn === null ? undefined : this.turnTimingFor(turn),
    });
    this.touch(item);
    if (turn !== null) this.turnOfItem.set(id, turn);
    return emit ? [{ type: 'transcript', sessionId: this.sessionId, items: this.snapshot() }] : [];
  }

  /**
   * A non-human `user/message` (Agent Teams report/notice, subagent
   * settlement or relayed agent message) becomes a collapsed `agentUpdate`
   * transcript row. Other non-user sources (runtime context, skill catalogs,
   * plan-mode notices, ...) stay out of the transcript.
   */
  handleAgentUpdateMessage(event, emit = true) {
    if (!this.agentUpdates) return [];
    const turn = this.currentTurn;
    const item = this.agentUpdates.userMessageUpdate(event, {
      turn,
      runId: turn === null ? undefined : this.runIdForTurn(turn),
      time: this.now(),
    });
    if (!item || this.items.has(item.id)) return [];
    this.touch(item);
    if (turn !== null) this.turnOfItem.set(item.id, turn);
    return emit ? [{ type: 'transcript', sessionId: this.sessionId, items: this.snapshot() }] : [];
  }

  handleAssistantMessage(event, emit = true) {
    const data = event.data ?? {};
    const message = data.message;
    const turn = data.turn;
    const step = data.step;
    if (!message || typeof message !== 'object' || !Number.isFinite(turn) || !Number.isFinite(step)) return [];
    const time = typeof event.time === 'number' ? event.time : this.now();
    const runId = this.runIdForTurn(turn);
    const status = data.interrupted === true || message.interrupted === true ? 'stopped' : 'complete';
    const text = joinTextBlocks(message.content);
    const reasoning = joinReasoningBlocks(message.content);
    const model = typeof message.source?.model === 'string' ? message.source.model : undefined;
    const events = [];

    const thinkingId = `think_${turn}_${step}`;
    const textId = `asst_${turn}_${step}`;
    const existingThinking = this.items.get(thinkingId);
    const existingText = this.items.get(textId);
    const streamStarts = streamStartTimes(data.stream);
    if (reasoning.length > 0 || existingThinking) {
      const previousText = existingThinking?.text ?? '';
      const delta = reasoning.startsWith(previousText) ? reasoning.slice(previousText.length) : reasoning;
      const item = compact({
        ...(existingThinking ?? {}),
        id: thinkingId,
        role: 'assistant',
        kind: 'thinking',
        text: reasoning,
        // Keep the start time of a streamed item. The durable commit can land
        // after an Agent Teams update row that arrived while the model was
        // thinking; using the commit time here would make createdAt-based
        // client ordering move the thinking row after that update. A rebuild
        // from the durable log uses the same stored stream start time.
        createdAt: existingThinking?.createdAt ?? streamStarts.thinking ?? time,
        updatedAt: time,
        status,
        runId: existingThinking?.runId ?? runId,
        model: existingThinking?.model ?? model,
      });
      this.touch(item);
      this.turnOfItem.set(thinkingId, turn);
      // A step's thinking item is shown before its answer even when only the
      // answer streamed before the commit.
      const thinkingIndex = this.order.indexOf(thinkingId);
      const textIndex = this.order.indexOf(textId);
      if (textIndex !== -1 && thinkingIndex > textIndex) {
        this.order.splice(thinkingIndex, 1);
        this.order.splice(textIndex, 0, thinkingId);
      }
      if (emit) events.push({
        type: 'thinking',
        sessionId: this.sessionId,
        itemId: thinkingId,
        runId: item.runId,
        item,
        delta,
        done: true,
      });
    }

    if (text.length > 0 || existingText) {
      const previousText = existingText?.text ?? '';
      const delta = text.startsWith(previousText) ? text.slice(previousText.length) : text;
      const item = compact({
        ...(existingText ?? {}),
        id: textId,
        role: 'assistant',
        kind: 'message',
        text,
        createdAt: existingText?.createdAt ?? streamStarts.text ?? time,
        updatedAt: time,
        status,
        runId: existingText?.runId ?? runId,
        model,
      });
      this.touch(item);
      this.turnOfItem.set(textId, turn);
      if (emit) events.push({
        type: 'assistant',
        sessionId: this.sessionId,
        itemId: textId,
        runId: item.runId,
        item,
        delta,
        done: true,
      });
    }

    this.forgetAttempts(turn, step);
    return events;
  }

  handleAssistantAttempt(event, emit = true) {
    const data = event.data ?? {};
    const turn = data.turn;
    const step = data.step;
    if (!Number.isFinite(turn) || !Number.isFinite(step)) return [];
    const time = typeof event.time === 'number' ? event.time : this.now();
    const events = [];
    for (const [itemId, kind] of [
      [`think_${turn}_${step}`, 'thinking'],
      [`asst_${turn}_${step}`, 'assistant'],
    ]) {
      const existing = this.items.get(itemId);
      if (!existing || existing.status !== 'streaming') continue;
      const item = { ...existing, status: 'failed', updatedAt: time };
      this.touch(item);
      if (emit) events.push({ type: kind, sessionId: this.sessionId, itemId, runId: item.runId, item, delta: '', done: true });
    }
    this.forgetAttempts(turn, step);
    return events;
  }

  handleToolCall(event, emit = true) {
    const data = event.data ?? {};
    const callId = data.callId;
    if (typeof callId !== 'string' || callId.length === 0) return [];
    const time = typeof event.time === 'number' ? event.time : this.now();
    const turn = Number.isFinite(data.turn) ? data.turn : this.currentTurn;
    const id = `tool_${callId}`;
    const existing = this.items.get(id);
    const tool = compact({
      callId,
      name: typeof data.name === 'string' && data.name.length > 0 ? data.name : 'tool',
      input: parseToolInput(data.arguments),
      status: 'running',
    });
    const item = compact({
      id,
      role: 'assistant',
      kind: 'tool',
      text: '',
      createdAt: existing?.createdAt ?? time,
      updatedAt: time,
      status: 'streaming',
      runId: existing?.runId ?? (Number.isFinite(turn) ? this.runIdForTurn(turn) : undefined),
      tool,
    });
    this.touch(item);
    if (Number.isFinite(turn)) this.turnOfItem.set(id, turn);
    return emit ? [{ type: 'tool', sessionId: this.sessionId, itemId: id, runId: item.runId, item, delta: '', done: false }] : [];
  }

  handleToolResult(event, emit = true) {
    const data = event.data ?? {};
    const message = data.message;
    const callId = typeof message?.toolCallId === 'string' ? message.toolCallId : data.callId;
    if (typeof callId !== 'string' || callId.length === 0) return [];
    const time = typeof event.time === 'number' ? event.time : this.now();
    const id = `tool_${callId}`;
    const existing = this.items.get(id);
    const knownTurn = this.turnOfItem.get(id);
    const turn = Number.isFinite(data.turn) ? data.turn : knownTurn ?? this.currentTurn;
    const result = normalizeToolResult({ message, error: data.error });
    const output = result.text;
    const isError = message?.isError === true || data.error !== undefined;
    const tool = compact({
      callId,
      name: existing?.tool?.name ?? 'tool',
      input: existing?.tool?.input,
      output,
      ...(result.attachments.length > 0 ? { attachments: result.attachments } : {}),
      ...(result.outputTruncated ? { outputTruncated: true, outputSize: result.outputSize } : {}),
      status: isError ? 'error' : 'completed',
    });
    const item = compact({
      id,
      role: 'assistant',
      kind: 'tool',
      text: output,
      createdAt: existing?.createdAt ?? time,
      updatedAt: time,
      status: isError ? 'failed' : 'complete',
      runId: existing?.runId ?? (Number.isFinite(turn) ? this.runIdForTurn(turn) : undefined),
      tool,
    });
    this.touch(item);
    if (Number.isFinite(turn)) this.turnOfItem.set(id, turn);
    const previousText = existing?.text ?? '';
    const delta = output.startsWith(previousText) ? output.slice(previousText.length) : output;
    const events = emit
      ? [{ type: 'tool', sessionId: this.sessionId, itemId: id, runId: item.runId, item, delta, done: true }]
      : [];
    // A successful Agent Teams team creation also becomes an inline main-chat
    // team card row (DSH web renders the same tool result as its team card).
    if (this.agentUpdates && tool.name === 'agent_teams_create') {
      const update = this.agentUpdates.toolResultUpdate(event, {
        input: existing?.tool?.input,
        output,
        isError,
        turn,
        runId: item.runId,
        time,
        startedAt: existing?.createdAt,
      });
      if (update && !this.items.has(update.id)) {
        this.touch(update);
        if (emit) events.push({ type: 'transcript', sessionId: this.sessionId, items: this.snapshot() });
      }
    }
    return events;
  }

  /**
   * Apply one transient assistant-stream frame (start/chunk/end) from DSH.
   * Streaming text and reasoning become assistant/thinking item events; tool
   * call items are driven by the durable tool/call and tool/result events.
   */
  handleStreamFrame(frame) {
    if (!frame || typeof frame !== 'object') return [];
    if (frame.type === 'start') {
      if (typeof frame.attemptId === 'string' || typeof frame.attemptId === 'number') {
        this.attempts.set(String(frame.attemptId), { turn: frame.turn, step: frame.step });
      }
      return [];
    }
    if (frame.type !== 'chunk') return [];
    const attempt = this.attempts.get(String(frame.attemptId));
    const chunk = frame.chunk;
    if (!attempt || !chunk || typeof chunk !== 'object') return [];
    const turn = attempt.turn;
    const step = attempt.step;
    if (!Number.isFinite(turn) || !Number.isFinite(step)) return [];
    const time = typeof frame.time === 'number' ? frame.time : this.now();

    if (chunk.type === 'text-delta' || chunk.type === 'reasoning-delta') {
      const text = typeof chunk.text === 'string' ? chunk.text : '';
      if (text.length === 0) return [];
      const isThinking = chunk.type === 'reasoning-delta';
      const itemId = isThinking ? `think_${turn}_${step}` : `asst_${turn}_${step}`;
      let existing = this.items.get(itemId);
      if (existing && existing.status !== 'streaming') existing = undefined;
      const runId = existing?.runId ?? this.runIdForTurn(turn);
      const item = compact({
        ...(existing ?? {}),
        id: itemId,
        role: 'assistant',
        kind: isThinking ? 'thinking' : 'message',
        text: `${existing?.text ?? ''}${text}`,
        createdAt: existing?.createdAt ?? time,
        updatedAt: time,
        status: 'streaming',
        runId,
      });
      this.touch(item);
      this.turnOfItem.set(itemId, turn);
      return [
        {
          type: isThinking ? 'thinking' : 'assistant',
          sessionId: this.sessionId,
          itemId,
          runId,
          item,
          delta: text,
          done: false,
        },
      ];
    }
    return [];
  }

  /**
   * Close every streaming item belonging to a turn (turn end, cancellation or
   * abrupt stop). Returns AgentLAN item events so clients receive done frames
   * before the terminal run event.
   */
  finalizeTurn(turn, status) {
    if (!Number.isFinite(turn)) return [];
    const finalStatus = APPROVED_ITEM_STATUSES.has(status) ? status : 'complete';
    const time = this.now();
    const events = [];
    for (const itemId of [...this.order]) {
      const existing = this.items.get(itemId);
      if (!existing || existing.status !== 'streaming') continue;
      if (this.turnOfItem.get(itemId) !== turn) continue;
      let item;
      if (existing.kind === 'tool') {
        item = {
          ...existing,
          updatedAt: time,
          status: finalStatus === 'stopped' ? 'stopped' : 'failed',
          tool: { ...(existing.tool ?? { callId: itemId, name: 'tool' }), status: 'error' },
        };
        this.touch(item);
        events.push({ type: 'tool', sessionId: this.sessionId, itemId, runId: item.runId, item, delta: '', done: true });
      } else {
        item = { ...existing, updatedAt: time, status: finalStatus };
        this.touch(item);
        events.push({
          type: existing.kind === 'thinking' ? 'thinking' : 'assistant',
          sessionId: this.sessionId,
          itemId,
          runId: item.runId,
          item,
          delta: '',
          done: true,
        });
      }
    }
    return events;
  }
}

/** Find the open turn in a DSH event log (a turn/start without a matching turn/end). */
export function openTurnFromEvents(events) {
  let open = null;
  for (const event of Array.isArray(events) ? events : []) {
    if (!event || typeof event !== 'object') continue;
    if (event.type === 'turn/start' && typeof event.data?.turn === 'number') {
      open = { turn: event.data.turn, startedAt: typeof event.time === 'number' ? event.time : undefined };
    } else if (event.type === 'turn/end' && open && event.data?.turn === open.turn) {
      open = null;
    }
  }
  return open;
}

/** Highest event sequence number in a DSH event log, or -1 for an empty log. */
export function maxEventSeq(events) {
  let max = -1;
  for (const event of Array.isArray(events) ? events : []) {
    if (typeof event?.seq === 'number' && event.seq > max) max = event.seq;
  }
  return max;
}
