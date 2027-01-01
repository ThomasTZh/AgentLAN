/**
 * Normalized main-chat updates for DSH subagent and Agent Teams activity.
 *
 * DSH and its Agent Teams plugin report background work inside the main
 * session's durable event log:
 * - non-human `user/message` events wake turns or inject context:
 *   `agent-teams` (Agent Teams member reports and control notices),
 *   `subagent-settled` (runtime settlement notices for a child session),
 *   `agent-message` (native relayed child messages) and `team-message`
 *   (native Agent Teams peer messages);
 * - `subagent/catalog` records each direct child's mode and creation label
 *   (`agent-teams:<team>:<member>` for Agent Teams members);
 * - a successful `agent_teams_create` tool result carries the team card
 *   metadata (`team_id`, `team_name`, `phase`, `members`).
 *
 * This module turns those records into the additive `agentUpdate` transcript
 * item (protocol 1, v1.3) so a phone can render DSH web-style collapsed,
 * expandable update rows without the desktop side panel. It only reads durable
 * session data: no plugin state files or extra services are consulted.
 */

function isObject(value) {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}

function compact(object) {
  const output = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) output[key] = value;
  }
  return output;
}

/** Concatenate the text blocks of a DSH message/content list, keeping paragraphs. */
export function contentText(content) {
  if (!Array.isArray(content)) return '';
  return content
    .filter((block) => block && block.type === 'text' && typeof block.text === 'string')
    .map((block) => block.text)
    .join('\n');
}

/** First non-empty line of text, whitespace-collapsed and bounded for a summary. */
export function firstLine(text, max = 200) {
  const raw = typeof text === 'string' ? text : '';
  const line = raw.split(/\r?\n/).map((entry) => entry.trim()).find((entry) => entry.length > 0) ?? '';
  const collapsed = line.replace(/\s+/g, ' ');
  if (collapsed.length <= max) return collapsed;
  return `${collapsed.slice(0, Math.max(0, max - 1)).trimEnd()}…`;
}

/**
 * Parse an Agent Teams child creation label.
 *
 * Agent Teams establishes its members as continuable subagents labelled
 * `agent-teams:<teamId>:<memberName>`. Returns `undefined` for any other
 * (native subagent) label.
 */
export function parseAgentTeamsLabel(label) {
  if (typeof label !== 'string' || !label.startsWith('agent-teams:')) return undefined;
  const rest = label.slice('agent-teams:'.length);
  const index = rest.lastIndexOf(':');
  if (index <= 0 || index === rest.length - 1) return undefined;
  return { teamId: rest.slice(0, index), memberName: rest.slice(index + 1) };
}

const AGENT_TEAMS_TASK_STATUSES = Object.freeze({
  pending: { status: 'pending', statusLabel: 'Pending' },
  claimed: { status: 'running', statusLabel: 'Claimed' },
  in_progress: { status: 'running', statusLabel: 'In progress' },
  completed: { status: 'completed', statusLabel: 'Completed' },
  failed: { status: 'failed', statusLabel: 'Failed' },
  cancelled: { status: 'cancelled', statusLabel: 'Cancelled' },
});

/** Map one Agent Teams task status to the normalized update status pair. */
export function normalizeAgentTeamsTaskStatus(raw) {
  if (typeof raw !== 'string' || raw.length === 0) return undefined;
  const mapped = AGENT_TEAMS_TASK_STATUSES[raw];
  return mapped ? { ...mapped } : undefined;
}

/**
 * Classify one Agent Teams `agent-teams` message text. The plugin writes
 * member mail as `AgentTeams message from member <name>:\n\n[Source task
 * <id>, attempt_id <id>[, status=<status>]]\n<body>` and control notices as
 * plain sentences (for example the staged-plan approval). Unknown text is a
 * generic team notice; the full original text always stays the item body.
 */
export function parseAgentTeamsMessage(text) {
  let body = typeof text === 'string' ? text : '';
  if (/^AgentTeams inbox receipt:/i.test(body)) {
    const newline = body.indexOf('\n');
    if (newline !== -1) body = body.slice(newline + 1).trimStart();
  }
  const member = /^AgentTeams message from (?:member )?([^\n:]+?)(?: for task [^:\n]+)?:[ \t]*\n?/.exec(body);
  if (member) {
    const memberName = member[1].trim();
    let rest = body.slice(member[0].length).replace(/^\s+/, '');
    let task;
    const header = /^\[Source task ([^,\]\n]+), attempt_id ([^,\]\n]+)(?:, status=([^,\]\n]+))?\]\s*\n?/.exec(rest);
    if (header) {
      task = compact({
        id: header[1].trim(),
        attemptId: header[2].trim(),
        status: header[3] ? header[3].trim() : undefined,
      });
      rest = rest.slice(header[0].length).replace(/^\s+/, '');
    }
    return {
      kind: 'member',
      memberName,
      task,
      body: rest.trim(),
      summary: firstLine(rest) || firstLine(body),
    };
  }
  const approval = /^The user approved the staged AgentTeams plan "([^"]+)"/i.exec(body);
  if (approval) {
    return { kind: 'planApproved', teamName: approval[1], body, summary: firstLine(body) };
  }
  return { kind: 'notice', body, summary: firstLine(body) };
}

/**
 * Derive the normalized settlement status from a DSH `subagent-settled`
 * summary. Only the summary (not the child's closing message) is inspected,
 * so words like "failed" inside a successful report never change the status.
 */
export function settlementStatus(summary, fallbackText) {
  const text = String(typeof summary === 'string' && summary.trim().length > 0 ? summary : fallbackText ?? '');
  if (/\bfailed\b/i.test(text)) return { status: 'failed', statusLabel: 'Failed' };
  if (/\b(stopped|interrupted|cancelled|canceled)\b/i.test(text)) return { status: 'stopped', statusLabel: 'Stopped' };
  if (/\b(finished|completed|succeeded)\b/i.test(text)) return { status: 'completed', statusLabel: 'Completed' };
  return undefined;
}

/**
 * DSH 0.4 structured subagent settlement mapping (`source.stopReason`).
 * Titles and status pairs follow DSH web's subagent update vocabulary.
 * An unrecognized non-empty reason is reported as an unexpected ending with
 * no status pair; an absent reason returns undefined so historical notices
 * keep the summary-text fallback.
 */
export const STOP_REASON_UPDATES = Object.freeze({
  completed: Object.freeze({ title: 'Subagent run completed', status: 'completed', statusLabel: 'Completed' }),
  aborted: Object.freeze({ title: 'Subagent run stopped', status: 'stopped', statusLabel: 'Stopped' }),
  error: Object.freeze({ title: 'Subagent run failed', status: 'failed', statusLabel: 'Failed' }),
  'max-tokens': Object.freeze({ title: 'Subagent reached the token limit', status: 'stopped', statusLabel: 'Out of room' }),
  refusal: Object.freeze({ title: 'Subagent declined the task', status: 'stopped', statusLabel: 'Declined' }),
});

export function settlementForStopReason(stopReason) {
  if (typeof stopReason !== 'string' || stopReason.length === 0) return undefined;
  const known = STOP_REASON_UPDATES[stopReason];
  if (known) return { ...known };
  return { title: 'Subagent run ended unexpectedly' };
}

const AGENT_MESSAGE_PREFIX = /^Agent\s+([^\n:]+?)\s+sent a message:\s*/u;

function parseAgentMessageSender(text) {
  const match = AGENT_MESSAGE_PREFIX.exec(typeof text === 'string' ? text : '');
  return match ? match[1].trim() : undefined;
}

function stripAgentMessagePrefix(text) {
  if (typeof text !== 'string') return '';
  return text.replace(AGENT_MESSAGE_PREFIX, '');
}

function replaceChildId(text, childId, label) {
  if (typeof text !== 'string' || typeof childId !== 'string' || childId.length === 0 || !label) return text;
  const escaped = childId.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return text.replace(new RegExp(escaped, 'g'), label);
}

function validString(value) {
  return typeof value === 'string' && value.trim().length > 0 ? value.trim() : undefined;
}

/**
 * Read the main-chat team card data from one `agent_teams_create` tool call
 * and its successful result metadata. Returns undefined when the result has no
 * usable team identity (for example an error result or another tool).
 */
export function parseAgentTeamsCreate(input, meta) {
  if (!isObject(meta)) return undefined;
  const teamId = validString(meta.team_id);
  if (!teamId) return undefined;
  const teamName = validString(meta.team_name) ?? teamId;
  const phase = validString(meta.phase) ?? 'running';
  const planMembers = Array.isArray(input?.plan?.members) ? input.plan.members.filter(isObject) : [];
  const planRoles = new Map();
  for (const member of planMembers) {
    const name = validString(member.name);
    if (name) planRoles.set(name, validString(member.role));
  }
  const members = [];
  if (Array.isArray(meta.members)) {
    for (const member of meta.members) {
      if (!isObject(member)) continue;
      const name = validString(member.name);
      if (!name) continue;
      members.push(
        compact({
          id: validString(member.id),
          name,
          role: validString(member.role) ?? planRoles.get(name),
          status: validString(member.status),
        }),
      );
    }
  }
  if (members.length === 0) {
    for (const member of planMembers) {
      const name = validString(member.name);
      if (name) members.push(compact({ name, role: validString(member.role) }));
    }
  }
  const tasks = [];
  if (Array.isArray(input?.plan?.tasks)) {
    for (const entry of input.plan.tasks) {
      if (!isObject(entry)) continue;
      const id = validString(entry.id);
      if (!id) continue;
      tasks.push(
        compact({
          id,
          subject: validString(entry.subject),
          assignee: validString(entry.assignee),
        }),
      );
    }
  }
  return {
    teamId,
    teamName,
    phase,
    description: validString(input?.description),
    members,
    tasks,
  };
}

/**
 * Stateful normalizer for one session transcript. Tracks the subagent catalog
 * and current Agent Teams team so later notices resolve a child session id or
 * member name to a readable label, team and start time.
 */
export class AgentUpdates {
  constructor({ enabled = true, teamEnabled, rootSessionId } = {}) {
    this.enabled = enabled !== false;
    this.teamEnabled = typeof teamEnabled === 'function' ? teamEnabled : () => false;
    this.rootSessionId = typeof rootSessionId === 'string' && rootSessionId.length > 0 ? rootSessionId : undefined;
    /** @type {Map<string, {label?: string, teamId?: string, memberName?: string, createdAt?: number, mode?: string}>} */
    this.children = new Map();
    /** @type {{id: string, name: string} | null} */
    this.currentTeam = null;
    this.fallbackSeq = 0;
  }

  /** Fold one durable `subagent/catalog` parent event. */
  recordCatalog(event) {
    const data = event?.data;
    if (!isObject(data)) return false;
    const childId = validString(data.childId);
    if (!childId) return false;
    const label = validString(data.label);
    const name = validString(data.name);
    const parsed = parseAgentTeamsLabel(label);
    this.children.set(
      childId,
      compact({
        label,
        name,
        teamId: parsed?.teamId,
        memberName: parsed?.memberName,
        createdAt:
          typeof data.childCreatedAt === 'number' && Number.isFinite(data.childCreatedAt) ? data.childCreatedAt : undefined,
        mode: validString(data.mode),
      }),
    );
    return true;
  }

  /** The catalog record for one child session, if known. */
  childOf(sessionId) {
    if (typeof sessionId !== 'string' || sessionId.length === 0) return undefined;
    const info = this.children.get(sessionId);
    return info ? { sessionId, ...info } : undefined;
  }

  /** True while the root Session's Team mode is enabled. */
  teamActive() {
    try {
      return this.teamEnabled() === true;
    } catch {
      return false;
    }
  }

  /** Display label for one catalog child: DSH 0.4 name, legacy member name, then label. */
  childDisplayName(child) {
    if (!child) return undefined;
    return child.name ?? child.memberName ?? child.label;
  }

  /** The most recent child known for one Agent Teams member name. */
  childForMember(memberName, teamId) {
    let fallback;
    let matched;
    for (const [sessionId, info] of this.children) {
      if (info.memberName !== memberName) continue;
      fallback = { sessionId, ...info };
      if (teamId !== undefined && info.teamId === teamId) matched = fallback;
    }
    return matched ?? fallback;
  }

  teamOf(teamId, name) {
    if (typeof teamId !== 'string' || teamId.length === 0) return undefined;
    const known = this.currentTeam && this.currentTeam.id === teamId ? this.currentTeam.name : undefined;
    return compact({ id: teamId, name: name ?? known });
  }

  itemFor({ id, text, time, runId, update }) {
    return compact({
      id,
      role: 'system',
      // An agent update is a notice row plus the additive `agentUpdate`
      // payload: v1 clients that do not know the payload still show the text.
      kind: 'notice',
      text,
      createdAt: time,
      updatedAt: time,
      status: 'complete',
      runId,
      agentUpdate: compact(update),
    });
  }

  updateId(event, fallback) {
    if (typeof event?.seq === 'number' && Number.isFinite(event.seq)) return `update_${event.seq}`;
    const messageId = validString(event?.data?.id);
    if (messageId) return `update_${messageId}`;
    this.fallbackSeq += 1;
    return `update_${fallback ?? 'evt'}_${this.fallbackSeq}`;
  }

  /**
   * Build the `agentUpdate` item for one non-human `user/message` event, or
   * null when the source is not a subagent/agent-team update.
   */
  userMessageUpdate(event, { turn, runId, time } = {}) {
    if (!this.enabled) return null;
    const message = event?.data;
    const source = message?.source;
    if (!isObject(source)) return null;
    const kind = validString(source.kind);
    if (kind !== 'agent-teams' && kind !== 'subagent-settled' && kind !== 'agent-message' && kind !== 'team-message') {
      return null;
    }
    const text = contentText(message.content);
    const at = typeof event.time === 'number' && Number.isFinite(event.time) ? event.time : typeof time === 'number' ? time : Date.now();
    const order = typeof event.seq === 'number' && Number.isFinite(event.seq) ? event.seq : undefined;
    const turnField = Number.isFinite(turn) ? { turn } : {};
    const orderField = order !== undefined ? { order } : {};
    let update;
    let idFallback = 'evt';

    if (kind === 'agent-teams') {
      const parsed = parseAgentTeamsMessage(text);
      idFallback = 'agent_teams';
      if (parsed.kind === 'member') {
        const child = this.childForMember(parsed.memberName, this.currentTeam?.id);
        const teamId = child?.teamId ?? this.currentTeam?.id;
        const team = this.teamOf(teamId, teamId === this.currentTeam?.id ? this.currentTeam?.name : undefined);
        const taskStatus = normalizeAgentTeamsTaskStatus(parsed.task?.status);
        update = {
          family: 'agentTeam',
          type: 'memberMessage',
          title: 'Agent Teams message',
          label: parsed.memberName,
          summary: parsed.summary || undefined,
          ...(taskStatus ?? {}),
          actor: compact({ name: parsed.memberName, sessionId: child?.sessionId }),
          ...(team ? { team } : {}),
          ...(parsed.task ? { task: parsed.task } : {}),
          ...turnField,
          groupId: team ? `team:${team.id}` : `member:${parsed.memberName}`,
          ...orderField,
          ...(child?.createdAt !== undefined ? { startedAt: child.createdAt } : {}),
        };
      } else if (parsed.kind === 'planApproved') {
        this.currentTeam = { id: parsed.teamName, name: parsed.teamName };
        update = {
          family: 'agentTeam',
          type: 'teamNotice',
          title: 'Agent Teams notice',
          label: parsed.teamName,
          summary: parsed.summary || undefined,
          status: 'running',
          statusLabel: 'Approved',
          team: { name: parsed.teamName },
          ...turnField,
          groupId: `team:${parsed.teamName}`,
          ...orderField,
        };
      } else {
        const team = this.currentTeam
          ? { id: this.currentTeam.id, ...(this.currentTeam.name ? { name: this.currentTeam.name } : {}) }
          : undefined;
        update = {
          family: 'agentTeam',
          type: 'teamNotice',
          title: 'Agent Teams notice',
          summary: parsed.summary || undefined,
          ...(team ? { team } : {}),
          ...turnField,
          ...(team ? { groupId: `team:${team.id}` } : {}),
          ...orderField,
        };
      }
    } else if (kind === 'subagent-settled') {
      idFallback = 'subagent_settled';
      const senderSessionId = validString(source.senderSessionId);
      const child = this.childOf(senderSessionId);
      const label = this.childDisplayName(child);
      const rawSummary =
        typeof source.summary === 'string' && source.summary.trim().length > 0 ? source.summary.trim() : firstLine(text);
      const summary = senderSessionId ? replaceChildId(rawSummary, senderSessionId, label) : rawSummary;
      const fromStopReason = settlementForStopReason(validString(source.stopReason));
      const state = fromStopReason
        ? fromStopReason.status
          ? { status: fromStopReason.status, statusLabel: fromStopReason.statusLabel }
          : undefined
        : settlementStatus(rawSummary, firstLine(text));
      const title = fromStopReason?.title ?? 'Subtask status updated';
      const team = child?.teamId ? this.teamOf(child.teamId) : undefined;
      const teamActive = this.teamActive();
      const groupId =
        teamActive && this.rootSessionId
          ? `team:${this.rootSessionId}`
          : team
            ? `team:${team.id}`
            : senderSessionId
              ? `subagent:${senderSessionId}`
              : undefined;
      update = {
        family: teamActive ? 'agentTeam' : 'subagent',
        type: 'subagentSettled',
        title,
        label,
        summary,
        ...(state ?? {}),
        actor: compact({ name: label, sessionId: senderSessionId }),
        ...(team ? { team } : {}),
        ...turnField,
        groupId,
        ...orderField,
        ...(child?.createdAt !== undefined ? { startedAt: child.createdAt } : {}),
      };
    } else if (kind === 'agent-message') {
      idFallback = 'agent_message';
      const senderSessionId = validString(source.senderSessionId);
      const child = this.childOf(senderSessionId);
      const label = this.childDisplayName(child) ?? parseAgentMessageSender(text);
      const messageSummary = firstLine(stripAgentMessagePrefix(text)) || undefined;
      const team = child?.teamId ? this.teamOf(child.teamId) : undefined;
      const teamActive = this.teamActive();
      const groupId =
        teamActive && this.rootSessionId
          ? `team:${this.rootSessionId}`
          : team
            ? `team:${team.id}`
            : senderSessionId
              ? `subagent:${senderSessionId}`
              : undefined;
      update = {
        family: teamActive ? 'agentTeam' : 'subagent',
        type: 'agentMessage',
        title: 'Task message received',
        label,
        summary: messageSummary,
        actor: compact({ name: label, sessionId: senderSessionId }),
        ...(team ? { team } : {}),
        ...turnField,
        groupId,
        ...orderField,
        ...(child?.createdAt !== undefined ? { startedAt: child.createdAt } : {}),
      };
    } else {
      idFallback = 'team_message';
      const teamId = validString(source.teamId);
      const senderName = validString(source.senderName);
      const senderId = validString(source.senderId);
      update = {
        family: 'agentTeam',
        type: 'teamMessage',
        title: 'Team message received',
        label: senderName,
        summary: firstLine(text) || undefined,
        actor: compact({ name: senderName, sessionId: senderId }),
        ...(teamId ? { team: { id: teamId } } : {}),
        ...turnField,
        ...(teamId ? { groupId: `team:${teamId}` } : {}),
        ...orderField,
      };
    }
    return this.itemFor({
      id: this.updateId(event, idFallback),
      text,
      time: at,
      runId,
      update,
    });
  }

  /**
   * Build the `teamCreated` item for a successful `agent_teams_create` tool
   * result, or null when this result is not a usable team card. `input` is the
   * parsed tool-call arguments; `output` is the tool-result text.
   */
  toolResultUpdate(event, { input, output, isError, turn, runId, time, startedAt } = {}) {
    if (!this.enabled || isError === true) return null;
    const parsed = parseAgentTeamsCreate(input, event?.data?.meta);
    if (!parsed) return null;
    this.currentTeam = { id: parsed.teamId, name: parsed.teamName };
    const order = typeof event.seq === 'number' && Number.isFinite(event.seq) ? event.seq : undefined;
    const staged = parsed.phase === 'staged';
    const summary = parsed.description ? firstLine(parsed.description) : `${parsed.members.length} members`;
    const update = {
      family: 'agentTeam',
      type: 'teamCreated',
      title: 'Agent team created',
      label: parsed.teamName,
      summary,
      status: staged ? 'pending' : 'running',
      statusLabel: staged ? 'Staged' : 'Running',
      team: { id: parsed.teamId, name: parsed.teamName },
      ...(parsed.members.length > 0 ? { members: parsed.members } : {}),
      ...(parsed.tasks.length > 0 ? { tasks: parsed.tasks } : {}),
      ...(Number.isFinite(turn) ? { turn } : {}),
      groupId: `team:${parsed.teamId}`,
      ...(order !== undefined ? { order } : {}),
      ...(typeof startedAt === 'number' && Number.isFinite(startedAt) ? { startedAt } : {}),
    };
    return this.itemFor({
      id: this.updateId(event, `team_${parsed.teamId}`),
      text: typeof output === 'string' ? output : '',
      time: typeof time === 'number' && Number.isFinite(time) ? time : Date.now(),
      runId,
      update,
    });
  }
}
