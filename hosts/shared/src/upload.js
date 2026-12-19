/**
 * Multipart parsing and upload storage helpers shared by harness hosts.
 *
 * The authenticated upload endpoint accepts multipart/form-data with a
 * `sessionId` field and one or more file parts. Adapters decide where files
 * live (for example a host-managed folder inside the Pi workspace) and use
 * writeUploadFile() to store them safely.
 */

import { createHash, randomBytes } from 'node:crypto';
import { mkdir, open } from 'node:fs/promises';
import path from 'node:path';
import { HostError } from './protocol.js';

const BOUNDARY_PATTERN = /^[0-9A-Za-z'()+_,\-./:=? ]{1,70}$/;
const MIME_PATTERN = /^[A-Za-z0-9!#$&^_.+-]+\/[A-Za-z0-9!#$&^_.+-]+$/;
const UPLOAD_ID_PATTERN = /^[A-Za-z0-9_-]{1,64}$/;

/** Error thrown for malformed multipart bodies. */
export class MultipartError extends Error {
  constructor(message) {
    super(message);
    this.name = 'MultipartError';
  }
}

/** Extract and validate the multipart boundary from a Content-Type header. */
export function extractBoundary(contentType) {
  if (typeof contentType !== 'string') return null;
  const parts = contentType.split(';');
  if (parts[0].trim().toLowerCase() !== 'multipart/form-data') return null;
  for (const part of parts.slice(1)) {
    const index = part.indexOf('=');
    if (index === -1) continue;
    const key = part.slice(0, index).trim().toLowerCase();
    if (key !== 'boundary') continue;
    let value = part.slice(index + 1).trim();
    if (value.startsWith('"') && value.endsWith('"') && value.length >= 2) value = value.slice(1, -1);
    if (!BOUNDARY_PATTERN.test(value)) throw new MultipartError('Invalid multipart boundary');
    return value;
  }
  return null;
}

function normalizeMime(value) {
  if (typeof value !== 'string') return 'application/octet-stream';
  const mime = value.split(';')[0].trim().toLowerCase();
  return MIME_PATTERN.test(mime) ? mime : 'application/octet-stream';
}

function parseDisposition(value) {
  const semi = value.indexOf(';');
  const type = (semi === -1 ? value : value.slice(0, semi)).trim().toLowerCase();
  const params = {};
  if (semi !== -1) {
    const pattern = /;\s*([!#$%&'*+\-.^_`|~0-9A-Za-z]+)\s*=\s*(?:"((?:[^"\\]|\\.)*)"|([^;\s]+))/g;
    let match;
    while ((match = pattern.exec(value.slice(semi))) !== null) {
      const name = match[1].toLowerCase();
      params[name] = match[2] !== undefined ? match[2].replace(/\\(.)/g, '$1') : match[3];
    }
  }
  return { type, params };
}

function decodeRfc5987(value) {
  const match = /^[^']*'[^']*'(.*)$/.exec(value);
  if (!match) return value;
  try {
    return decodeURIComponent(match[1]);
  } catch {
    return match[1];
  }
}

function parseHeaders(headerText) {
  const headers = {};
  for (const line of headerText.split('\r\n')) {
    if (line.length === 0) continue;
    const index = line.indexOf(':');
    if (index === -1) throw new MultipartError('Malformed multipart part header');
    headers[line.slice(0, index).trim().toLowerCase()] = line.slice(index + 1).trim();
  }
  return headers;
}

function findFirstBoundary(body, delimiter) {
  let index = body.indexOf(delimiter);
  while (index > 0) {
    if (body[index - 2] === 0x0d && body[index - 1] === 0x0a) return index;
    index = body.indexOf(delimiter, index + 1);
  }
  return index;
}

function findPartBoundary(body, from, delimiter) {
  let index = body.indexOf(delimiter, from);
  while (index !== -1) {
    const precededByCrlf = index >= 2 && body[index - 2] === 0x0d && body[index - 1] === 0x0a;
    const after = index + delimiter.length;
    const followedOk =
      after + 2 <= body.length &&
      ((body[after] === 0x0d && body[after + 1] === 0x0a) || (body[after] === 0x2d && body[after + 1] === 0x2d));
    if (precededByCrlf && followedOk) return index;
    index = body.indexOf(delimiter, index + delimiter.length);
  }
  return -1;
}

/**
 * Parse a multipart/form-data body.
 *
 * @param {Buffer} body
 * @param {string} contentType
 * @param {{ maxParts?: number, maxFieldBytes?: number }} [options]
 * @returns {{ fields: Record<string, string>, files: Array<{ field: string, filename: string, mime: string, data: Buffer }> }}
 */
export function parseMultipart(body, contentType, { maxParts = 32, maxFieldBytes = 64 * 1024 } = {}) {
  if (!Buffer.isBuffer(body)) throw new TypeError('body must be a Buffer');
  const boundary = extractBoundary(contentType);
  if (!boundary) throw new MultipartError('Content-Type must be multipart/form-data with a boundary');
  const delimiter = Buffer.from(`--${boundary}`, 'latin1');
  let cursor = findFirstBoundary(body, delimiter);
  if (cursor === -1) throw new MultipartError('Multipart body has no boundary delimiter');
  cursor += delimiter.length;

  const fields = {};
  const files = [];
  let parts = 0;

  for (;;) {
    if (cursor + 2 > body.length) throw new MultipartError('Malformed multipart body');
    if (body[cursor] === 0x2d && body[cursor + 1] === 0x2d) return { fields, files };
    if (body[cursor] !== 0x0d || body[cursor + 1] !== 0x0a) {
      throw new MultipartError('Malformed multipart boundary line');
    }
    cursor += 2;
    const headerEnd = body.indexOf('\r\n\r\n', cursor);
    if (headerEnd === -1) throw new MultipartError('Malformed multipart part headers');
    const headers = parseHeaders(body.subarray(cursor, headerEnd).toString('utf8'));
    const dataStart = headerEnd + 4;
    const boundaryStart = findPartBoundary(body, dataStart, delimiter);
    if (boundaryStart === -1) throw new MultipartError('Unterminated multipart part');
    const data = body.subarray(dataStart, boundaryStart - 2);
    cursor = boundaryStart + delimiter.length;

    parts += 1;
    if (parts > maxParts) throw new MultipartError('Too many multipart parts');

    const disposition = headers['content-disposition'];
    if (typeof disposition !== 'string' || disposition.length === 0) {
      throw new MultipartError('Multipart part is missing Content-Disposition');
    }
    const { type, params } = parseDisposition(disposition);
    if (type !== 'form-data') throw new MultipartError('Unsupported multipart disposition');
    const name = params.name;
    if (typeof name !== 'string' || name.length === 0) throw new MultipartError('Multipart part is missing a name');

    const filename =
      typeof params['filename*'] === 'string'
        ? decodeRfc5987(params['filename*'])
        : typeof params.filename === 'string'
          ? params.filename
          : undefined;

    if (filename !== undefined) {
      if (filename.length === 0) continue; // empty file input
      files.push({
        field: name,
        filename,
        mime: normalizeMime(headers['content-type']),
        data: Buffer.from(data),
      });
    } else {
      if (data.length > maxFieldBytes) throw new MultipartError(`Multipart field ${name} is too large`);
      if (!(name in fields)) fields[name] = data.toString('utf8');
    }
  }
}

/** True for image/* MIME types. */
export function isImageMime(mime) {
  return normalizeMime(mime).startsWith('image/');
}

/** Map a MIME type to the protocol upload kind: "image" or "file". */
export function mimeKind(mime) {
  return isImageMime(mime) ? 'image' : 'file';
}

/** Strip directory components and unsafe characters from an uploaded filename. */
export function sanitizeFilename(filename) {
  if (typeof filename !== 'string' || filename.length === 0) return 'file';
  let base = filename.replace(/\\/g, '/');
  const slash = base.lastIndexOf('/');
  if (slash !== -1) base = base.slice(slash + 1);
  base = base.replace(/[\u0000-\u001f\u007f]/g, '');
  base = base.replace(/[<>:"|?*]/g, '_').replace(/\s+/g, ' ').trim();
  base = base.replace(/^\.+/, '').replace(/[. ]+$/, '');
  if (base.length === 0 || base === '.' || base === '..') return 'file';
  if (base.length > 120) {
    const dot = base.lastIndexOf('.');
    const extension = dot > 0 && base.length - dot <= 16 ? base.slice(dot) : '';
    base = `${base.slice(0, 120 - extension.length).trim()}${extension}`;
  }
  return base;
}

/** Generate an opaque upload id (used as the prompt attachment reference). */
export function createUploadId() {
  return `up_${randomBytes(12).toString('base64url')}`;
}

/**
 * Store uploaded bytes as `<directory>/<uploadId>-<sanitized name>` with mode 0600.
 * Creates the directory when needed and never overwrites an existing file.
 *
 * @param {{
 *   data: Buffer,
 *   directory: string,
 *   filename: string,
 *   uploadId?: string,
 *   workspaceRoot?: string,
 *   mime?: string,
 * }} options
 * @returns {Promise<{ id: string, name: string, mime: string, kind: 'image' | 'file', size: number, sha256: string, localPath: string, relativePath?: string }>}
 */
export async function writeUploadFile({ data, directory, filename, uploadId, workspaceRoot, mime }) {
  if (!Buffer.isBuffer(data)) throw new TypeError('data must be a Buffer');
  if (typeof directory !== 'string' || directory.length === 0) throw new TypeError('directory is required');
  const id = uploadId ?? createUploadId();
  if (!UPLOAD_ID_PATTERN.test(id)) throw new TypeError('uploadId must match [A-Za-z0-9_-]{1,64}');
  const safeName = sanitizeFilename(filename);
  const normalizedMime = normalizeMime(mime);
  const resolvedDirectory = path.resolve(directory);
  const localPath = path.join(resolvedDirectory, `${id}-${safeName}`);
  if (path.dirname(localPath) !== resolvedDirectory) {
    throw new HostError('upload-failed', 'Upload filename escapes its directory.');
  }

  let handle;
  try {
    await mkdir(resolvedDirectory, { recursive: true, mode: 0o700 });
    handle = await open(localPath, 'wx', 0o600);
    await handle.writeFile(data);
  } catch (error) {
    throw new HostError('upload-failed', `Could not store upload: ${error?.code ?? 'write error'}`);
  } finally {
    await handle?.close().catch(() => {});
  }

  const result = {
    id,
    name: safeName,
    mime: normalizedMime,
    kind: mimeKind(normalizedMime),
    size: data.length,
    sha256: createHash('sha256').update(data).digest('hex'),
    localPath,
  };
  if (typeof workspaceRoot === 'string' && workspaceRoot.length > 0) {
    const relative = path.relative(path.resolve(workspaceRoot), localPath);
    if (relative.length > 0 && !relative.startsWith('..') && !path.isAbsolute(relative)) {
      result.relativePath = relative.split(path.sep).join('/');
    }
  }
  return result;
}
