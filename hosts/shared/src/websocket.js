/**
 * Minimal RFC 6455 WebSocket server implementation used by AgentLAN hosts.
 *
 * Only what the protocol needs is implemented: text messages, fragmentation,
 * ping/pong, close frames, UTF-8 validation and a message size cap. There are
 * no extensions or subprotocols, and no third-party dependencies.
 */

import { createHash, randomBytes } from 'node:crypto';
import { STATUS_CODES } from 'node:http';

export const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';

export const WS_OPCODES = Object.freeze({
  continuation: 0x0,
  text: 0x1,
  binary: 0x2,
  close: 0x8,
  ping: 0x9,
  pong: 0xa,
});

export const WS_CLOSE_CODES = Object.freeze({
  normal: 1000,
  goingAway: 1001,
  protocolError: 1002,
  unsupportedData: 1003,
  invalidPayload: 1007,
  policyViolation: 1008,
  messageTooBig: 1009,
  internalError: 1011,
});

const utf8Decoder = new TextDecoder('utf-8', { fatal: true });

/** Compute Sec-WebSocket-Accept for a Sec-WebSocket-Key. */
export function computeAcceptKey(key) {
  return createHash('sha1').update(`${key}${WS_GUID}`).digest('base64');
}

/** True for a syntactically valid WebSocket upgrade request. */
export function isWebSocketUpgrade(req) {
  if (!req || req.method !== 'GET') return false;
  const headers = req.headers ?? {};
  const upgrade = String(headers.upgrade ?? '').toLowerCase();
  const connection = String(headers.connection ?? '').toLowerCase();
  return upgrade === 'websocket' && connection.split(',').some((part) => part.trim() === 'upgrade');
}

/** Encode a single WebSocket frame. Server frames are unmasked by default. */
export function encodeFrame(opcode, payload = Buffer.alloc(0), { fin = true, mask = false, maskKey } = {}) {
  const data = Buffer.isBuffer(payload) ? payload : Buffer.from(payload);
  const length = data.length;
  const header = [(fin ? 0x80 : 0) | (opcode & 0x0f)];
  if (length < 126) {
    header.push((mask ? 0x80 : 0) | length);
  } else if (length <= 0xffff) {
    header.push((mask ? 0x80 : 0) | 126, (length >> 8) & 0xff, length & 0xff);
  } else {
    header.push((mask ? 0x80 : 0) | 127);
    const big = Buffer.alloc(8);
    big.writeBigUInt64BE(BigInt(length));
    for (const byte of big) header.push(byte);
  }
  const headerBuffer = Buffer.from(header);
  if (!mask) return Buffer.concat([headerBuffer, data]);
  const key = maskKey ?? randomBytes(4);
  if (!Buffer.isBuffer(key) || key.length !== 4) throw new TypeError('maskKey must be a 4-byte Buffer');
  let masked = data;
  if (length > 0) {
    masked = Buffer.allocUnsafe(length);
    for (let index = 0; index < length; index += 1) masked[index] = data[index] ^ key[index & 3];
  }
  return Buffer.concat([headerBuffer, key, masked]);
}

function decodeUtf8(buffer) {
  try {
    return utf8Decoder.decode(buffer);
  } catch {
    return null;
  }
}

/**
 * Incremental parser for masked client frames.
 * push() returns decoded messages and, on protocol violations, a close error.
 */
export class FrameParser {
  constructor({ maxMessageBytes = 1024 * 1024 } = {}) {
    this.maxMessageBytes = maxMessageBytes;
    this.buffer = Buffer.alloc(0);
    this.fragment = null;
    this.terminal = false;
    this.error = null;
  }

  fail(closeCode, reason) {
    this.error = { closeCode, reason };
    this.terminal = true;
    this.buffer = Buffer.alloc(0);
    return { messages: [], error: this.error };
  }

  /**
   * @param {Buffer} chunk
   * @returns {{ messages: Array<object>, error?: { closeCode: number, reason: string } }}
   */
  push(chunk) {
    const messages = [];
    if (this.terminal) return { messages, ...(this.error ? { error: this.error } : {}) };
    this.buffer = this.buffer.length === 0 ? Buffer.from(chunk) : Buffer.concat([this.buffer, chunk]);

    for (;;) {
      if (this.buffer.length < 2) break;
      const first = this.buffer[0];
      const second = this.buffer[1];
      const fin = (first & 0x80) !== 0;
      const rsv = first & 0x70;
      const opcode = first & 0x0f;
      const masked = (second & 0x80) !== 0;
      let length = second & 0x7f;
      let offset = 2;

      if (rsv !== 0) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'RSV bits must be zero'), messages };
      if (!masked) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Client frames must be masked'), messages };

      if (length === 126) {
        if (this.buffer.length < offset + 2) break;
        length = this.buffer.readUInt16BE(offset);
        offset += 2;
      } else if (length === 127) {
        if (this.buffer.length < offset + 8) break;
        const big = this.buffer.readBigUInt64BE(offset);
        offset += 8;
        if (big > BigInt(this.maxMessageBytes)) return { ...this.fail(WS_CLOSE_CODES.messageTooBig, 'Message too large'), messages };
        length = Number(big);
      }

      const isControl = (opcode & 0x08) !== 0;
      if (isControl) {
        if (!fin) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Control frames must not be fragmented'), messages };
        if (length > 125) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Control frame payload too long'), messages };
      }
      if (length > this.maxMessageBytes) {
        return { ...this.fail(WS_CLOSE_CODES.messageTooBig, 'Message too large'), messages };
      }
      if (this.buffer.length < offset + 4 + length) break;

      const maskKey = this.buffer.subarray(offset, offset + 4);
      offset += 4;
      const payload = Buffer.allocUnsafe(length);
      for (let index = 0; index < length; index += 1) {
        payload[index] = this.buffer[offset + index] ^ maskKey[index & 3];
      }
      offset += length;
      this.buffer = this.buffer.subarray(offset);

      switch (opcode) {
        case WS_OPCODES.continuation: {
          if (!this.fragment) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Unexpected continuation frame'), messages };
          if (this.fragment.length + payload.length > this.maxMessageBytes) {
            return { ...this.fail(WS_CLOSE_CODES.messageTooBig, 'Message too large'), messages };
          }
          this.fragment.chunks.push(payload);
          this.fragment.length += payload.length;
          if (fin) {
            const full = Buffer.concat(this.fragment.chunks);
            const fragmentOpcode = this.fragment.opcode;
            this.fragment = null;
            if (fragmentOpcode !== WS_OPCODES.text) {
              return { ...this.fail(WS_CLOSE_CODES.unsupportedData, 'Binary frames are not supported'), messages };
            }
            const text = decodeUtf8(full);
            if (text === null) return { ...this.fail(WS_CLOSE_CODES.invalidPayload, 'Invalid UTF-8'), messages };
            messages.push({ type: 'text', data: text });
          }
          break;
        }
        case WS_OPCODES.text: {
          if (this.fragment) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Expected continuation frame'), messages };
          if (fin) {
            const text = decodeUtf8(payload);
            if (text === null) return { ...this.fail(WS_CLOSE_CODES.invalidPayload, 'Invalid UTF-8'), messages };
            messages.push({ type: 'text', data: text });
          } else {
            this.fragment = { opcode: WS_OPCODES.text, chunks: [payload], length: payload.length };
          }
          break;
        }
        case WS_OPCODES.binary:
          return { ...this.fail(WS_CLOSE_CODES.unsupportedData, 'Binary frames are not supported'), messages };
        case WS_OPCODES.close: {
          if (length === 1) return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Invalid close payload'), messages };
          if (length === 0) {
            messages.push({ type: 'close', code: WS_CLOSE_CODES.normal, reason: '' });
          } else {
            const code = payload.readUInt16BE(0);
            const reason = payload.subarray(2).toString('utf8');
            messages.push({ type: 'close', code, reason });
          }
          this.terminal = true;
          return { messages };
        }
        case WS_OPCODES.ping:
          messages.push({ type: 'ping', payload });
          break;
        case WS_OPCODES.pong:
          messages.push({ type: 'pong', payload });
          break;
        default:
          return { ...this.fail(WS_CLOSE_CODES.protocolError, 'Unsupported opcode'), messages };
      }
    }

    return { messages };
  }
}

function closePayload(code, reason) {
  let reasonBytes = Buffer.from(String(reason ?? ''), 'utf8');
  if (reasonBytes.length > 123) {
    reasonBytes = reasonBytes.subarray(0, 123);
    while (reasonBytes.length > 0 && (reasonBytes[reasonBytes.length - 1] & 0xc0) === 0x80) {
      reasonBytes = reasonBytes.subarray(0, reasonBytes.length - 1);
    }
  }
  const payload = Buffer.alloc(2 + reasonBytes.length);
  payload.writeUInt16BE(code & 0xffff, 0);
  reasonBytes.copy(payload, 2);
  return payload;
}

/** One accepted WebSocket connection. */
export class WebSocketConnection {
  /**
   * @param {import('node:stream').Duplex} socket
   * @param {{
   *   maxMessageBytes?: number,
   *   onText?: (text: string) => void,
   *   onClose?: (info: { code: number, reason: string }) => void,
   *   onError?: (error: Error) => void,
   * }} [handlers]
   * @param {Buffer | null} [head] bytes already read after the HTTP upgrade
   */
  constructor(socket, handlers = {}, head = null) {
    this.socket = socket;
    this.handlers = handlers;
    this.parser = new FrameParser({ maxMessageBytes: handlers.maxMessageBytes ?? 1024 * 1024 });
    this.closed = false;
    this.closeSent = false;
    this.finished = false;
    this.pongOutstanding = false;
    this.closeTimer = null;
    this.lastClose = { code: 1006, reason: '' };

    socket.setNoDelay?.(true);
    socket.on('data', (chunk) => this.handleData(chunk));
    socket.on('close', () => this.finish());
    socket.on('end', () => this.finish());
    socket.on('error', (error) => {
      handlers.onError?.(error);
      this.finish();
    });
    if (head && head.length > 0) this.handleData(head);
  }

  get open() {
    return !this.closed && !this.finished && !this.socket.destroyed;
  }

  handleData(chunk) {
    if (this.finished || this.closed) return;
    if (!Buffer.isBuffer(chunk) || chunk.length === 0) return;
    const { messages, error } = this.parser.push(chunk);
    if (error) {
      this.fail(error.closeCode, error.reason);
      return;
    }
    for (const message of messages) {
      if (this.finished) return;
      if (message.type === 'text') {
        try {
          this.handlers.onText?.(message.data);
        } catch (handlerError) {
          this.handlers.onError?.(handlerError);
        }
      } else if (message.type === 'ping') {
        this.writeFrame(WS_OPCODES.pong, message.payload);
      } else if (message.type === 'pong') {
        this.pongOutstanding = false;
      } else if (message.type === 'close') {
        this.handlePeerClose(message);
        return;
      }
    }
  }

  handlePeerClose({ code, reason }) {
    this.lastClose = { code, reason };
    if (!this.closeSent) {
      this.closeSent = true;
      this.writeFrame(WS_OPCODES.close, closePayload(code === 1005 ? 1000 : code, ''));
    }
    this.closed = true;
    this.socket.end?.();
    this.closeTimer = setTimeout(() => this.socket.destroy?.(), 1000);
    this.closeTimer.unref?.();
  }

  writeFrame(opcode, payload) {
    if (this.finished || this.socket.destroyed) return false;
    try {
      this.socket.write(encodeFrame(opcode, payload));
      return true;
    } catch (error) {
      this.handlers.onError?.(error);
      return false;
    }
  }

  /** Send a text message. Returns false when the connection is no longer writable. */
  sendText(text) {
    if (this.closed || this.closeSent || this.finished || this.socket.destroyed) return false;
    return this.writeFrame(WS_OPCODES.text, Buffer.from(String(text), 'utf8'));
  }

  /** Serialize an object as one JSON text frame. */
  sendJson(value) {
    return this.sendText(JSON.stringify(value));
  }

  /** Send a WebSocket ping frame and mark a pong as outstanding. */
  ping(payload = Buffer.from('agentlan')) {
    if (this.closed || this.closeSent || this.finished) return false;
    this.pongOutstanding = true;
    return this.writeFrame(WS_OPCODES.ping, payload);
  }

  /** Send a close frame and end the socket. */
  close(code = WS_CLOSE_CODES.normal, reason = '') {
    if (this.closeSent || this.finished) {
      this.closed = true;
      return;
    }
    this.closeSent = true;
    this.closed = true;
    this.lastClose = { code, reason };
    this.writeFrame(WS_OPCODES.close, closePayload(code, reason));
    this.socket.end?.();
    this.closeTimer = setTimeout(() => this.socket.destroy?.(), 1000);
    this.closeTimer.unref?.();
  }

  fail(code, reason) {
    this.handlers.onError?.(new Error(`WebSocket protocol error: ${reason}`));
    this.close(code, reason);
  }

  destroy() {
    try {
      this.socket.destroy?.();
    } catch {
      // already destroyed
    }
    this.finish();
  }

  finish() {
    if (this.finished) return;
    this.finished = true;
    this.closed = true;
    if (this.closeTimer) clearTimeout(this.closeTimer);
    // A WebSocket cannot be half-closed: once the peer ends or the connection
    // fails, close our side too. Otherwise an abruptly killed client leaves the
    // upgraded server socket in CLOSE-WAIT, which keeps http.Server.close()
    // pending forever and wedges a host unload/reload.
    try {
      this.socket.destroy?.();
    } catch {
      // already destroyed
    }
    this.handlers.onClose?.(this.lastClose);
  }
}

/**
 * Write a plain HTTP error response on an upgrade socket (before the 101).
 *
 * @param {import('node:stream').Duplex} socket
 * @param {number} status
 * @param {string} code protocol error code
 * @param {string} message
 * @param {Record<string, string>} [extraHeaders]
 */
export function writeHttpError(socket, status, code, message, extraHeaders = {}) {
  const body = JSON.stringify({ type: 'error', code, message });
  const headers = {
    Connection: 'close',
    'Content-Type': 'application/json; charset=utf-8',
    ...extraHeaders,
  };
  const lines = [
    `HTTP/1.1 ${status} ${STATUS_CODES[status] ?? 'Error'}`,
    ...Object.entries(headers).map(([name, value]) => `${name}: ${value}`),
    `Content-Length: ${Buffer.byteLength(body)}`,
    '',
    body,
  ];
  try {
    socket.write(lines.join('\r\n'));
    socket.end?.();
  } catch {
    try {
      socket.destroy?.();
    } catch {
      // ignore
    }
  }
}

/**
 * Complete the WebSocket handshake and wrap the socket in a WebSocketConnection.
 * Returns null after writing an HTTP error for an invalid upgrade request.
 *
 * @param {import('node:http').IncomingMessage} req
 * @param {import('node:stream').Duplex} socket
 * @param {Buffer | null} head
 * @param {object} handlers WebSocketConnection handlers
 */
export function acceptWebSocket(req, socket, head, handlers = {}) {
  const key = req.headers['sec-websocket-key'];
  const version = req.headers['sec-websocket-version'];
  if (!isWebSocketUpgrade(req)) {
    writeHttpError(socket, 400, 'bad-request', 'Expected a WebSocket upgrade request.');
    return null;
  }
  if (version !== '13') {
    writeHttpError(socket, 426, 'bad-request', 'Unsupported WebSocket version.', { 'Sec-WebSocket-Version': '13' });
    return null;
  }
  if (typeof key !== 'string' || !/^[A-Za-z0-9+/]{22}==$/.test(key)) {
    writeHttpError(socket, 400, 'bad-request', 'Invalid Sec-WebSocket-Key.');
    return null;
  }
  const accept = computeAcceptKey(key);
  socket.write(
    `HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`,
  );
  return new WebSocketConnection(socket, handlers, head);
}
