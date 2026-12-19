/**
 * Pending approval/question registry shared by harness hosts.
 *
 * DSH and Pi both have to implement the same lifecycle rules for
 * interactions: a request is pending until the first accepted answer settles
 * it (or it expires/is cancelled), later answers report interaction-closed, and
 * pending interactions feed sessions.open and alerts.watch snapshots.
 *
 * InteractionStore keeps that logic in one place. Hosts still route answers to
 * the harness and publish the resolved events themselves.
 */

import { HostError } from './protocol.js';
import { normalizeInteraction, validateInteractionAnswer } from './models.js';

function assertSessionId(sessionId) {
  if (typeof sessionId !== 'string' || sessionId.length === 0) {
    throw new TypeError('sessionId must be a non-empty string');
  }
}

/** Registry of pending and settled interactions, keyed by interaction id. */
export class InteractionStore {
  /**
   * @param {{ now?: () => number }} [options]
   */
  constructor({ now = Date.now } = {}) {
    if (typeof now !== 'function') throw new TypeError('now must be a function');
    this.now = now;
    this.entries = new Map(); // interaction id -> { sessionId, interaction }
  }

  /**
   * Register a new pending interaction.
   *
   * @param {object} rawInteraction interaction fields (section 8.6 of the protocol)
   * @param {{ sessionId: string }} options
   * @returns {object} normalized pending interaction
   */
  add(rawInteraction, { sessionId } = {}) {
    assertSessionId(sessionId);
    if (rawInteraction === null || typeof rawInteraction !== 'object') throw new TypeError('interaction must be an object');
    const interaction = normalizeInteraction(rawInteraction);
    if (interaction.status !== 'pending') throw new TypeError('new interactions must have status "pending"');
    if (interaction.resolution !== undefined) throw new TypeError('new interactions must not carry a resolution');
    if (this.entries.has(interaction.id)) throw new Error(`Interaction ${interaction.id} already exists`);
    this.entries.set(interaction.id, { sessionId, interaction });
    return interaction;
  }

  /** Look up an interaction (pending or settled). */
  get(interactionId) {
    return this.entries.get(interactionId)?.interaction ?? null;
  }

  /** True when the interaction exists and is still pending. */
  isPending(interactionId) {
    return this.entries.get(interactionId)?.interaction.status === 'pending';
  }

  /**
   * Accept an answer. The first accepted answer settles the interaction;
   * further answers throw interaction-closed. Invalid answers throw
   * bad-request without changing state.
   *
   * @param {{ sessionId: string, interactionId: string, answer: object, answeredBy?: string }} input
   * @returns {object} the settled interaction (status answered, resolution set)
   */
  answer({ sessionId, interactionId, answer, answeredBy } = {}) {
    assertSessionId(sessionId);
    if (typeof interactionId !== 'string' || interactionId.length === 0) {
      throw new TypeError('interactionId must be a non-empty string');
    }
    const entry = this.entries.get(interactionId);
    if (!entry || entry.sessionId !== sessionId) {
      throw new HostError('not-found', 'Unknown interaction.');
    }
    if (entry.interaction.status !== 'pending') {
      throw new HostError('interaction-closed', 'This approval or question is already closed.');
    }
    const normalizedAnswer = validateInteractionAnswer(entry.interaction, answer);
    const answeredAt = this.now();
    entry.interaction = {
      ...entry.interaction,
      status: 'answered',
      resolution: {
        status: 'answered',
        answer: normalizedAnswer,
        answeredAt,
        ...(typeof answeredBy === 'string' && answeredBy.length > 0 ? { answeredBy } : {}),
      },
    };
    return entry.interaction;
  }

  /**
   * Settle a pending interaction without an answer (timeout or cancellation).
   * Returns the resolved interaction, or null when the interaction is unknown
   * or already settled (for example an answer won the race with a timeout).
   *
   * @param {string} interactionId
   * @param {{ status?: 'expired' | 'cancelled', sessionId?: string }} [options]
   */
  resolve(interactionId, { status = 'expired', sessionId } = {}) {
    if (status !== 'expired' && status !== 'cancelled') {
      throw new TypeError('resolve status must be "expired" or "cancelled"');
    }
    const entry = this.entries.get(interactionId);
    if (!entry) return null;
    if (sessionId !== undefined && entry.sessionId !== sessionId) return null;
    if (entry.interaction.status !== 'pending') return null;
    entry.interaction = {
      ...entry.interaction,
      status,
      resolution: { status },
    };
    return entry.interaction;
  }

  /** Settle every pending interaction of a session as cancelled (session deleted/stopped). */
  cancelSession(sessionId) {
    assertSessionId(sessionId);
    const resolved = [];
    for (const entry of this.entries.values()) {
      if (entry.sessionId !== sessionId || entry.interaction.status !== 'pending') continue;
      entry.interaction = {
        ...entry.interaction,
        status: 'cancelled',
        resolution: { status: 'cancelled' },
      };
      resolved.push(entry.interaction);
    }
    return resolved;
  }

  /**
   * Pending interactions in registration order.
   *
   * @param {{ sessionId?: string }} [filter]
   * @returns {Array<{ sessionId: string, interaction: object }>}
   */
  listPending({ sessionId } = {}) {
    const result = [];
    for (const entry of this.entries.values()) {
      if (entry.interaction.status !== 'pending') continue;
      if (sessionId !== undefined && entry.sessionId !== sessionId) continue;
      result.push({ sessionId: entry.sessionId, interaction: entry.interaction });
    }
    return result;
  }

  /** Pending interaction objects for one session (sessions.open snapshot). */
  pendingInteractions(sessionId) {
    return this.listPending({ sessionId }).map((entry) => entry.interaction);
  }

  /** Number of pending interactions for one session (SessionSummary.pendingInteractions). */
  pendingCount(sessionId) {
    let count = 0;
    for (const entry of this.entries.values()) {
      if (entry.interaction.status === 'pending' && entry.sessionId === sessionId) count += 1;
    }
    return count;
  }
}
