/**
 * Authenticated host-file download primitives.
 *
 * The user explicitly allows downloading any regular file readable by the
 * host account (not only workspace files). The HTTP endpoint still enforces
 * the shared LAN peer guard, login session cookie and request rate limit; this
 * module only parses the path, opens the file safely and formats headers.
 */

import { constants as fsConstants } from 'node:fs';
import { open } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { HostError } from './protocol.js';

const MAX_PATH_LENGTH = 4096;
const READ_FLAGS = fsConstants.O_RDONLY | (fsConstants.O_NONBLOCK ?? 0);

function badRequest(message) {
  return new HostError('bad-request', message);
}

function mapFileError(error) {
  if (error instanceof HostError) return error;
  if (error?.code === 'ENOENT' || error?.code === 'ENOTDIR') {
    return new HostError('not-found', 'File not found.');
  }
  if (error?.code === 'EACCES' || error?.code === 'EPERM') {
    return badRequest('That file is not readable by the host account.');
  }
  if (error?.code === 'EISDIR') {
    return badRequest('That path is a directory, not a file.');
  }
  if (error?.code === 'ELOOP') {
    return badRequest('That path is a symbolic-link loop.');
  }
  if (error?.code === 'ENAMETOOLONG') {
    return badRequest('That path is too long.');
  }
  if (['ENXIO', 'ENODEV', 'EOPNOTSUPP', 'ENOTSUP'].includes(error?.code)) {
    return badRequest('That path is not a regular file.');
  }
  return badRequest('That file cannot be read.');
}

/**
 * Validate and normalize a download path. Accepts an absolute filesystem
 * path or an absolute `file://` URI; relative paths, empty values, NUL bytes
 * and over-long paths are rejected with `bad-request`.
 *
 * @param {unknown} rawPath `path` query parameter
 * @returns {string} absolute filesystem path
 */
export function resolveDownloadPath(rawPath) {
  if (typeof rawPath !== 'string' || rawPath.length === 0) {
    throw badRequest('The path query parameter is required.');
  }
  if (rawPath.length > MAX_PATH_LENGTH) {
    throw badRequest('That path is too long.');
  }
  if (rawPath.includes('\0')) {
    throw badRequest('The path contains a NUL character.');
  }
  let value = rawPath;
  if (/^file:/i.test(value)) {
    try {
      value = fileURLToPath(value);
    } catch {
      throw badRequest('The path must be an absolute filesystem path or a file:// URI.');
    }
  }
  if (!path.isAbsolute(value)) {
    throw badRequest('The path must be an absolute filesystem path or a file:// URI.');
  }
  return path.resolve(value);
}

/**
 * Encode an RFC 5987 `filename*` value (UTF-8). Keeps the result a safe
 * HTTP header token: spaces/unicode/quotes are percent-encoded.
 *
 * @param {string} value
 * @returns {string}
 */
function encodeRfc5987(value) {
  return encodeURIComponent(value).replace(/['()*]/g, (character) => {
    const hex = character.charCodeAt(0).toString(16).toUpperCase();
    return `%${hex}`;
  });
}

/**
 * Build a safe `Content-Disposition` header with an ASCII fallback and an
 * RFC 5987 UTF-8 filename for spaces/unicode.
 *
 * @param {string} filename
 * @returns {string}
 */
export function contentDispositionHeader(filename) {
  const name = typeof filename === 'string' && filename.length > 0 ? filename : 'download';
  const fallback =
    name
      .replace(/[^\x20-\x7e]/gu, '_')
      .replace(/["\\]/g, '_')
      .slice(0, 180) || 'download';
  let encoded;
  try {
    encoded = encodeRfc5987(name);
  } catch {
    encoded = encodeRfc5987(fallback);
  }
  return `attachment; filename="${fallback}"; filename*=UTF-8''${encoded}`;
}

/**
 * Open a regular, readable host file for streaming. The file is opened with
 * non-blocking flags and checked by descriptor so FIFOs, sockets, devices and
 * directories are rejected without blocking request handling; symlinks that
 * resolve to a regular file are allowed.
 *
 * @param {unknown} rawPath `path` query parameter (absolute path or file:// URI)
 * @returns {Promise<{ path: string, filename: string, size: number, handle: import('node:fs/promises').FileHandle }>}
 */
export async function openDownloadFile(rawPath) {
  const resolved = resolveDownloadPath(rawPath);
  let handle;
  try {
    handle = await open(resolved, READ_FLAGS);
  } catch (error) {
    throw mapFileError(error);
  }
  try {
    const info = await handle.stat();
    if (!info.isFile()) {
      throw badRequest(info.isDirectory() ? 'That path is a directory, not a file.' : 'That path is not a regular file.');
    }
    return {
      path: resolved,
      filename: path.basename(resolved) || 'download',
      size: info.size,
      handle,
    };
  } catch (error) {
    await handle.close().catch(() => {});
    throw mapFileError(error);
  }
}
