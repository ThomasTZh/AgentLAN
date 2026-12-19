/**
 * Pi session store access: scan session JSONL files, reconstruct the active
 * branch transcript and metadata, and append metadata entries for rename /
 * model / thinking changes.
 *
 * Pi stores sessions as JSONL under `<agent dir>/sessions/<encoded-project>/`
 * by default, or flat in an explicitly configured session directory. Both
 * layouts are scanned. Only files that resolve inside the configured session
 * root are read or modified.
 */

import { createReadStream } from 'node:fs';
import { appendFile, open, readdir, realpath, stat, unlink } from 'node:fs/promises';
import { randomBytes } from 'node:crypto';
import os from 'node:os';
import path from 'node:path';
import { StringDecoder } from 'node:string_decoder';
import {
  contentToText,
  errorItem,
  normalizeAssistantMessage,
  normalizeUserMessage,
  piModelId,
  previewSnippet,
  textSnippet,
  timestampOf,
  toolItemId,
  toolResultText,
} from './normalize.js';

const MAX_SCAN_LINES = 20_000;
const MAX_LOAD_LINES = 200_000;
const UUID_RE = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;

/** Default Pi session directory (honors Pi's environment overrides). */
export function defaultSessionDir({ env = process.env, home = os.homedir() } = {}) {
  if (typeof env.PI_CODING_AGENT_SESSION_DIR === 'string' && env.PI_CODING_AGENT_SESSION_DIR.length > 0) {
    return path.resolve(env.PI_CODING_AGENT_SESSION_DIR);
  }
  const agentDir = typeof env.PI_CODING_AGENT_DIR === 'string' && env.PI_CODING_AGENT_DIR.length > 0
    ? path.resolve(env.PI_CODING_AGENT_DIR)
    : path.join(home, '.pi', 'agent');
  return path.join(agentDir, 'sessions');
}

/** Stream JSON objects from a JSONL file, splitting only on LF. */
export async function* readJsonlRecords(filePath, { maxLines = Infinity } = {}) {
  const stream = createReadStream(filePath, { encoding: null });
  const decoder = new StringDecoder('utf8');
  let buffer = '';
  let count = 0;
  const parseLine = (rawLine) => {
    let line = rawLine;
    if (line.endsWith('\r')) line = line.slice(0, -1);
    if (line.trim().length === 0) return undefined;
    try {
      const parsed = JSON.parse(line);
      if (parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)) return parsed;
    } catch {
      // Defensive: skip unparseable lines instead of failing the whole file.
    }
    return undefined;
  };
  try {
    for await (const chunk of stream) {
      buffer += decoder.write(chunk);
      let index = buffer.indexOf('\n');
      while (index !== -1) {
        const record = parseLine(buffer.slice(0, index));
        buffer = buffer.slice(index + 1);
        if (record !== undefined) {
          count += 1;
          yield record;
          if (count >= maxLines) return;
        }
        index = buffer.indexOf('\n');
      }
    }
    buffer += decoder.end();
    const tail = parseLine(buffer);
    if (tail !== undefined && count < maxLines) yield tail;
  } finally {
    stream.destroy();
  }
}

function isInsideRoot(realRoot, candidate) {
  const relative = path.relative(realRoot, candidate);
  return relative === '' || (!relative.startsWith('..') && !path.isAbsolute(relative));
}

function parseIsoTimestamp(value) {
  if (typeof value !== 'string' || value.length === 0) return undefined;
  const parsed = Date.parse(value);
  return Number.isFinite(parsed) ? parsed : undefined;
}

function sessionIdFromFileName(filePath) {
  const base = path.basename(filePath, '.jsonl');
  const match = UUID_RE.exec(base);
  if (match) return match[0];
  const underscore = base.lastIndexOf('_');
  if (underscore !== -1 && underscore + 1 < base.length) return base.slice(underscore + 1);
  return base;
}

function compact(object) {
  const out = {};
  for (const [key, value] of Object.entries(object)) {
    if (value !== undefined) out[key] = value;
  }
  return out;
}

/** Reconstruct the active branch (leaf → root) from tree entries. */
export function activeBranchEntries(entries) {
  if (!Array.isArray(entries) || entries.length === 0) return [];
  const byId = new Map();
  for (const entry of entries) {
    if (entry && typeof entry.id === 'string') byId.set(entry.id, entry);
  }
  const leaf = entries[entries.length - 1];
  if (!leaf || typeof leaf.id !== 'string') return entries;
  const chain = [];
  const seen = new Set();
  let current = leaf;
  while (current && typeof current.id === 'string' && !seen.has(current.id)) {
    seen.add(current.id);
    chain.push(current);
    current = current.parentId !== null && current.parentId !== undefined ? byId.get(current.parentId) : null;
  }
  return chain.length > 0 ? chain.reverse() : entries;
}

/**
 * Parse one session file. Returns normalized metadata and, when requested,
 * the transcript items for the active branch.
 */
export async function parseSessionFile(filePath, { includeTranscript = false, maxLines } = {}) {
  const info = await stat(filePath);
  if (!info.isFile()) throw new Error('Not a session file');
  let header = null;
  const entries = [];
  const lineLimit = maxLines ?? (includeTranscript ? MAX_LOAD_LINES : MAX_SCAN_LINES);
  for await (const record of readJsonlRecords(filePath, { maxLines: lineLimit })) {
    if (record.type === 'session' && header === null) {
      header = record;
      continue;
    }
    entries.push(record);
  }
  const fallbackTimestamp = Number.isFinite(info.birthtimeMs) && info.birthtimeMs > 0
    ? info.birthtimeMs
    : info.mtimeMs;
  const createdAt = parseIsoTimestamp(header?.timestamp) ?? fallbackTimestamp;
  const updatedAt = info.mtimeMs;
  const id = typeof header?.id === 'string' && header.id.length > 0 ? header.id : sessionIdFromFileName(filePath);
  const workspaceId = typeof header?.cwd === 'string' && header.cwd.length > 0 ? header.cwd : undefined;

  // Session name: the latest session_info entry in the file wins (an empty
  // name clears it). Older headers may carry a name directly.
  let explicitTitle = typeof header?.name === 'string' && header.name.trim().length > 0 ? header.name.trim() : undefined;
  for (const entry of entries) {
    if (entry.type !== 'session_info') continue;
    if (typeof entry.name === 'string' && entry.name.trim().length > 0) explicitTitle = entry.name.trim();
    else explicitTitle = undefined;
  }

  const branch = activeBranchEntries(entries);
  let model;
  let thinking;
  for (const entry of branch) {
    if (entry.type === 'model_change') {
      const provider = typeof entry.provider === 'string' && entry.provider.length > 0 ? entry.provider : undefined;
      const modelId = typeof entry.modelId === 'string' && entry.modelId.length > 0 ? entry.modelId : undefined;
      if (modelId) model = provider ? `${provider}/${modelId}` : modelId;
    } else if (entry.type === 'thinking_level_change') {
      if (typeof entry.thinkingLevel === 'string' && entry.thinkingLevel.length > 0) thinking = entry.thinkingLevel;
    }
  }

  let firstPrompt;
  let preview;
  const items = [];
  let messageCount = 0;

  if (includeTranscript) {
    // Persisted entry timestamps bound each user prompt's turn: a user message
    // opens a turn and the latest assistant message's persisted timestamp ends
    // it. Turns without an assistant completion keep no invented timing.
    const turns = [];
    let currentTurn = null;
    for (const entry of branch) {
      if (entry.type !== 'message' || !entry.message || typeof entry.message !== 'object') continue;
      messageCount += 1;
      const message = entry.message;
      const entryTimestamp = parseIsoTimestamp(entry.timestamp);
      const timestamp = timestampOf(message, entryTimestamp ?? createdAt);
      const entryId = typeof entry.id === 'string' && entry.id.length > 0 ? entry.id : randomBytes(4).toString('hex');
      if (message.role === 'user') {
        const text = contentToText(message.content);
        if (firstPrompt === undefined && text.trim().length > 0) firstPrompt = textSnippet(text, 120);
        if (text.trim().length > 0) preview = previewSnippet(text);
        const userItem = normalizeUserMessage(message, { idBase: `u_${entryId}`, createdAt: timestamp });
        items.push(userItem);
        currentTurn = {
          userItem,
          startedAt: entryTimestamp ?? timestamp,
          endedAt: undefined,
          status: 'running',
        };
        turns.push(currentTurn);
      } else if (message.role === 'assistant') {
        if (currentTurn) {
          currentTurn.endedAt = entryTimestamp ?? timestamp;
          currentTurn.status =
            message.stopReason === 'error'
              ? 'error'
              : message.stopReason === 'aborted'
                ? 'stopped'
                : message.stopReason === 'toolUse'
                  ? 'stopped'
                  : 'finished';
        }
        const modelId = piModelId(message);
        const normalized = normalizeAssistantMessage(message, {
          idBase: `a_${entryId}`,
          createdAt: timestamp,
          model: modelId,
        });
        items.push(...normalized.items);
        const textBlocks = Array.isArray(message.content)
          ? message.content.filter((block) => block && block.type === 'text' && typeof block.text === 'string').map((block) => block.text).join('\n')
          : '';
        if (textBlocks.trim().length > 0) preview = previewSnippet(textBlocks);
        if (message.stopReason === 'error' && typeof message.errorMessage === 'string' && message.errorMessage.length > 0
          && !normalized.items.some((item) => item.kind === 'error')) {
          items.push(errorItem({ id: `e_${entryId}`, text: message.errorMessage, createdAt: timestamp }));
        }
      } else if (message.role === 'toolResult') {
        const callId = typeof message.toolCallId === 'string' ? message.toolCallId : undefined;
        const output = toolResultText(message.content);
        const toolStatus = message.isError === true ? 'error' : 'completed';
        let item = callId ? items.find((candidate) => candidate.kind === 'tool' && candidate.tool?.callId === callId) : undefined;
        if (!item) {
          item = {
            id: toolItemId(callId ?? entryId),
            role: 'assistant',
            kind: 'tool',
            text: output,
            createdAt: timestamp,
            tool: {
              callId,
              name: typeof message.toolName === 'string' && message.toolName.length > 0 ? message.toolName : 'tool',
              output,
              status: toolStatus,
            },
          };
          items.push(item);
        } else {
          item.text = output;
          item.tool = { ...item.tool, output, status: toolStatus };
          item.updatedAt = timestamp;
        }
        if (output.trim().length > 0) preview = previewSnippet(output);
      }
    }
    for (const turn of turns) {
      if (typeof turn.startedAt !== 'number' || typeof turn.endedAt !== 'number') continue;
      turn.userItem.turn = {
        startedAt: turn.startedAt,
        endedAt: turn.endedAt,
        status: turn.status,
      };
    }
    // A tool call without a result in persisted history was interrupted.
    for (const item of items) {
      if (item.kind === 'tool' && item.tool?.status === 'running') {
        item.tool = { ...item.tool, status: 'error' };
        item.status = 'stopped';
      }
    }
  } else {
    // Listing mode: only derive first prompt/preview from branch messages.
    for (const entry of branch) {
      if (entry.type !== 'message' || !entry.message || typeof entry.message !== 'object') continue;
      const message = entry.message;
      if (message.role === 'user') {
        const text = contentToText(message.content);
        if (firstPrompt === undefined && text.trim().length > 0) firstPrompt = textSnippet(text, 120);
        if (text.trim().length > 0) preview = previewSnippet(text);
      } else if (message.role === 'assistant') {
        const text = Array.isArray(message.content)
          ? message.content.filter((block) => block && block.type === 'text' && typeof block.text === 'string').map((block) => block.text).join('\n')
          : '';
        if (text.trim().length > 0) preview = previewSnippet(text);
      }
    }
  }

  return compact({
    id,
    filePath,
    workspaceId,
    createdAt,
    updatedAt,
    explicitTitle,
    firstPrompt,
    preview,
    model,
    thinking,
    messageCount,
    transcriptItems: includeTranscript ? items : undefined,
  });
}

/** Append a metadata/profile entry to an existing Pi session file. */
export async function appendSessionEntry(filePath, fields) {
  if (!fields || typeof fields !== 'object' || typeof fields.type !== 'string') {
    throw new TypeError('appendSessionEntry needs fields with a type');
  }
  const seen = new Set();
  let lastId = null;
  for await (const record of readJsonlRecords(filePath, { maxLines: MAX_LOAD_LINES })) {
    if (record.type === 'session') continue;
    if (typeof record.id === 'string' && record.id.length > 0) {
      seen.add(record.id);
      lastId = record.id;
    }
  }
  let id;
  do {
    id = randomBytes(4).toString('hex');
  } while (seen.has(id));
  const { type, ...rest } = fields;
  const entry = {
    type,
    id,
    parentId: lastId,
    timestamp: new Date().toISOString(),
    ...rest,
  };
  const handle = await open(filePath, 'r');
  let prefix = '';
  try {
    const statInfo = await handle.stat();
    if (statInfo.size > 0) {
      const lastByte = Buffer.alloc(1);
      await handle.read(lastByte, 0, 1, statInfo.size - 1);
      if (lastByte[0] !== 0x0a) prefix = '\n';
    }
  } finally {
    await handle.close();
  }
  await appendFile(filePath, `${prefix}${JSON.stringify(entry)}\n`, 'utf8');
  return entry;
}

/** Session file catalog rooted at one Pi session directory. */
export class SessionCatalog {
  /**
   * @param {{ root: string, includeHidden?: boolean }} options
   */
  constructor({ root }) {
    if (typeof root !== 'string' || root.length === 0) throw new TypeError('session catalog root is required');
    this.root = path.resolve(root);
    this._realRoot = null;
  }

  async realRoot() {
    if (this._realRoot !== null) return this._realRoot;
    try {
      this._realRoot = await realpath(this.root);
    } catch {
      this._realRoot = this.root;
    }
    return this._realRoot;
  }

  /** Resolve a path and verify it stays inside the session root. */
  async containsPath(candidate) {
    if (typeof candidate !== 'string' || candidate.length === 0) return false;
    const root = await this.realRoot();
    let real;
    try {
      real = await realpath(candidate);
    } catch {
      return false;
    }
    return isInsideRoot(root, real);
  }

  /** Discover session JSONL files in the root and one project level below it. */
  async listFiles() {
    const root = await this.realRoot();
    const files = [];
    const addFile = async (candidate) => {
      if (!candidate.endsWith('.jsonl')) return;
      if (!(await this.containsPath(candidate))) return;
      try {
        const info = await stat(candidate);
        if (info.isFile()) files.push(candidate);
      } catch {
        // vanished between readdir and stat
      }
    };

    let rootEntries = [];
    try {
      rootEntries = await readdir(root, { withFileTypes: true });
    } catch {
      return [];
    }
    for (const entry of rootEntries) {
      const full = path.join(root, entry.name);
      if (entry.isFile() && entry.name.endsWith('.jsonl')) {
        await addFile(full);
        continue;
      }
      if (entry.name.startsWith('--') && entry.name.endsWith('--')) {
        let isDir = entry.isDirectory();
        if (!isDir && entry.isSymbolicLink()) {
          try {
            isDir = (await stat(full)).isDirectory();
          } catch {
            isDir = false;
          }
        }
        if (!isDir) continue;
        let children = [];
        try {
          children = await readdir(full, { withFileTypes: true });
        } catch {
          continue;
        }
        for (const child of children) {
          if (!child.isFile() && !child.isSymbolicLink()) continue;
          await addFile(path.join(full, child.name));
        }
      }
    }
    return files;
  }

  /**
   * Scan and summarize every session file, ordered by updatedAt descending.
   * Duplicate session ids keep the most recently modified file.
   */
  async scan({ maxLines } = {}) {
    const files = await this.listFiles();
    const byId = new Map();
    for (const filePath of files) {
      let meta;
      try {
        meta = await parseSessionFile(filePath, { includeTranscript: false, maxLines });
      } catch {
        continue;
      }
      const existing = byId.get(meta.id);
      if (!existing || meta.updatedAt > existing.updatedAt) byId.set(meta.id, meta);
    }
    return [...byId.values()].sort((a, b) => b.updatedAt - a.updatedAt);
  }

  /** Find a session summary by id. */
  async find(id) {
    const sessions = await this.scan();
    return sessions.find((session) => session.id === id) ?? null;
  }

  /** Load one session file with its active-branch transcript. */
  async loadFile(filePath, { includeTranscript = true } = {}) {
    if (!(await this.containsPath(filePath))) return null;
    return parseSessionFile(filePath, { includeTranscript });
  }

  /** Load a session by id (scans for its current file). */
  async load(id) {
    const sessions = await this.scan();
    const match = sessions.find((session) => session.id === id);
    if (!match) return null;
    return this.loadFile(match.filePath, { includeTranscript: true });
  }

  /** Append a metadata entry to a session file that belongs to this root. */
  async appendEntry(filePath, fields) {
    if (!(await this.containsPath(filePath))) throw new Error('Session file is outside the session root');
    return appendSessionEntry(filePath, fields);
  }

  /** Delete a session file inside the session root. */
  async deleteFile(filePath) {
    if (!(await this.containsPath(filePath))) return false;
    try {
      await unlink(filePath);
      return true;
    } catch (error) {
      if (error?.code === 'ENOENT') return false;
      throw error;
    }
  }
}
