/**
 * Workspace path boundaries and computer-folder browsing.
 *
 * Hosts restrict browsing and workspace selection to explicitly allowed roots
 * (normally the user's home directory plus any configured project roots).
 * Symlinks that resolve outside the allowed roots are rejected, so a client
 * cannot walk out of the boundary through a link.
 */

import { readdirSync, realpathSync, statSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { HostError, isPlainObject } from './protocol.js';
import { workspaceFromPath } from './models.js';

/** Expand a leading `~` against the home directory. */
export function expandHome(input, home = os.homedir()) {
  if (typeof input !== 'string') throw new HostError('bad-request', 'path must be a string');
  const trimmed = input.trim();
  if (trimmed.length === 0) throw new HostError('bad-request', 'path must not be empty');
  if (trimmed === '~') return home;
  if (trimmed.startsWith('~/') || trimmed.startsWith('~\\')) return path.join(home, trimmed.slice(2));
  return trimmed;
}

/** True when candidate is the root or inside it (lexical check on resolved paths). */
export function isPathInside(root, candidate) {
  if (typeof root !== 'string' || typeof candidate !== 'string') return false;
  const resolvedRoot = path.resolve(root);
  const resolvedCandidate = path.resolve(candidate);
  const relative = path.relative(resolvedRoot, resolvedCandidate);
  return relative === '' || (!relative.startsWith('..') && !path.isAbsolute(relative));
}

function realpathOrNull(target) {
  try {
    return realpathSync(target);
  } catch {
    return null;
  }
}

/**
 * Create a directory browser restricted to allowed roots.
 *
 * @param {{
 *   roots: string[],
 *   home?: string,
 *   includeHidden?: boolean,
 *   maxEntries?: number,
 * }} options
 */
export function createWorkspaceBrowser({
  roots,
  home = os.homedir(),
  includeHidden = false,
  maxEntries = 500,
} = {}) {
  if (!Array.isArray(roots) || roots.length === 0) throw new TypeError('roots must be a non-empty array');
  if (!Number.isInteger(maxEntries) || maxEntries < 1) throw new TypeError('maxEntries must be a positive integer');

  const normalizedRoots = [];
  for (const root of roots) {
    if (typeof root !== 'string' || root.length === 0) throw new TypeError('each root must be a non-empty string');
    const resolved = path.resolve(expandHome(root, home));
    if (!normalizedRoots.includes(resolved)) normalizedRoots.push(resolved);
  }

  const realRoots = () =>
    normalizedRoots.map((root) => ({ lexical: root, real: realpathOrNull(root) })).filter((entry) => entry.real !== null);

  const insideAnyRoot = (candidate) => normalizedRoots.some((root) => isPathInside(root, candidate));

  /**
   * Resolve a path that must be an allowed, existing directory.
   *
   * @param {string | undefined | null} requested
   * @param {{ allowMissing?: boolean }} [options]
   * @returns {{ path: string, realPath: string, root: string, info: import('node:fs').Stats }}
   */
  function resolveAllowed(requested, { allowMissing = false } = {}) {
    let raw;
    if (requested === undefined || requested === null || requested === '') {
      raw = insideAnyRoot(home) ? home : normalizedRoots[0];
    } else {
      const expanded = expandHome(requested, home);
      raw = path.isAbsolute(expanded) ? expanded : path.resolve(home, expanded);
    }
    const resolved = path.resolve(raw);
    if (!insideAnyRoot(resolved)) {
      throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
    }
    let info;
    try {
      info = statSync(resolved);
    } catch (error) {
      if (error?.code === 'ENOENT' && allowMissing) {
        return { path: resolved, realPath: resolved, root: normalizedRoots.find((root) => isPathInside(root, resolved)), info: null };
      }
      if (error?.code === 'ENOENT') throw new HostError('not-found', 'That folder does not exist.');
      throw new HostError('workspace-invalid', 'That folder cannot be opened.');
    }
    if (!info.isDirectory()) throw new HostError('workspace-invalid', 'That path is not a folder.');
    const real = realpathOrNull(resolved);
    if (real === null) throw new HostError('workspace-invalid', 'That folder cannot be opened.');
    const insideRealRoot = realRoots().some((entry) => isPathInside(entry.real, real));
    if (!insideRealRoot) {
      throw new HostError('workspace-invalid', 'That folder is outside the allowed workspace roots.');
    }
    const root = normalizedRoots.find((candidate) => isPathInside(candidate, resolved)) ?? resolved;
    return { path: resolved, realPath: real, root, info };
  }

  /**
   * List sub-folders of an allowed directory. Only directories are returned:
   * the workspace picker selects folders, never files.
   *
   * @param {{ path?: string }} [params]
   */
  function browse({ path: requested } = {}) {
    const { path: resolved, root } = resolveAllowed(requested);
    let dirents;
    try {
      dirents = readdirSync(resolved, { withFileTypes: true });
    } catch {
      throw new HostError('workspace-invalid', 'That folder cannot be read.');
    }
    const entries = [];
    for (const dirent of dirents) {
      const name = dirent.name;
      if (!includeHidden && name.startsWith('.')) continue;
      const entryPath = path.join(resolved, name);
      let isDirectory = dirent.isDirectory();
      if (!isDirectory && dirent.isSymbolicLink()) {
        try {
          isDirectory = statSync(entryPath).isDirectory();
        } catch {
          isDirectory = false;
        }
      }
      if (!isDirectory) continue;
      if (dirent.isSymbolicLink()) {
        const real = realpathOrNull(entryPath);
        if (real === null || !realRoots().some((entry) => isPathInside(entry.real, real))) continue;
      }
      entries.push({ name, path: entryPath, isDirectory: true });
    }
    entries.sort((a, b) => a.name.localeCompare(b.name, 'en', { sensitivity: 'base' }));
    const truncated = entries.length > maxEntries;
    const limited = truncated ? entries.slice(0, maxEntries) : entries;
    const parent = resolved === root ? null : path.dirname(resolved);
    return {
      path: resolved,
      parent: parent !== null && insideAnyRoot(parent) ? parent : null,
      entries: limited,
      ...(truncated ? { truncated: true } : {}),
    };
  }

  /** True when the path is lexically inside an allowed root (does not require existence). */
  function isAllowed(candidate) {
    if (typeof candidate !== 'string' || candidate.length === 0) return false;
    const expanded = expandHome(candidate, home);
    const resolved = path.isAbsolute(expanded) ? expanded : path.resolve(home, expanded);
    return insideAnyRoot(resolved);
  }

  /** Validate a workspace path for sessions.create; must be an allowed existing folder. */
  function resolveWorkspace(candidate) {
    return resolveAllowed(candidate).path;
  }

  /** Build a Workspace object for a validated path. */
  function toWorkspace(candidate, { known = false } = {}) {
    const resolved = resolveAllowed(candidate).path;
    return workspaceFromPath(resolved, { known, exists: true });
  }

  return {
    roots: normalizedRoots,
    home,
    resolveWorkspace,
    resolveAllowed,
    browse,
    isAllowed,
    toWorkspace,
  };
}

/** Validate and normalize a browsing result object returned by workspace.browse. */
export function normalizeBrowseResult(raw) {
  if (!isPlainObject(raw)) throw new TypeError('workspace.browse result must be an object');
  if (typeof raw.path !== 'string' || raw.path.length === 0) throw new TypeError('workspace.browse result needs a path');
  if (!Array.isArray(raw.entries)) throw new TypeError('workspace.browse result needs an entries array');
  const entries = raw.entries.map((entry, index) => {
    if (!isPlainObject(entry)) throw new TypeError(`entries[${index}] must be an object`);
    if (typeof entry.name !== 'string' || typeof entry.path !== 'string') {
      throw new TypeError(`entries[${index}] needs name and path strings`);
    }
    return { name: entry.name, path: entry.path, isDirectory: entry.isDirectory !== false };
  });
  const result = {
    path: raw.path,
    parent: typeof raw.parent === 'string' && raw.parent.length > 0 ? raw.parent : null,
    entries,
  };
  if (raw.truncated === true) result.truncated = true;
  return result;
}
