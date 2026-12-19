import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import {
  FrameParser,
  WS_CLOSE_CODES,
  WS_OPCODES,
  WebSocketConnection,
  computeAcceptKey,
  encodeFrame,
  isWebSocketUpgrade,
} from '../src/index.js';

function masked(opcode, payload, options = {}) {
  return encodeFrame(opcode, payload, { mask: true, maskKey: Buffer.from([1, 2, 3, 4]), ...options });
}

function decodeServerFrame(buffer) {
  const first = buffer[0];
  const second = buffer[1];
  assert.equal(second & 0x80, 0, 'server frames must not be masked');
  const opcode = first & 0x0f;
  const fin = (first & 0x80) !== 0;
  let length = second & 0x7f;
  let offset = 2;
  if (length === 126) {
    length = buffer.readUInt16BE(offset);
    offset += 2;
  } else if (length === 127) {
    length = Number(buffer.readBigUInt64BE(offset));
    offset += 8;
  }
  return { opcode, fin, payload: buffer.subarray(offset, offset + length) };
}

test('WebSocket handshake helpers', () => {
  assert.equal(computeAcceptKey('dGhlIHNhbXBsZSBub25jZQ=='), 's3pPLMBiTxaQ9kYGzzhZRbK+xOo=');
  assert.equal(isWebSocketUpgrade({ method: 'GET', headers: { upgrade: 'WebSocket', connection: 'keep-alive, Upgrade' } }), true);
  assert.equal(isWebSocketUpgrade({ method: 'POST', headers: { upgrade: 'websocket', connection: 'upgrade' } }), false);
  assert.equal(isWebSocketUpgrade({ method: 'GET', headers: { connection: 'upgrade' } }), false);
  assert.equal(isWebSocketUpgrade({ method: 'GET', headers: { upgrade: 'websocket', connection: 'keep-alive' } }), false);
});

test('encodeFrame builds masked and unmasked frames of every length class', () => {
  const small = encodeFrame(WS_OPCODES.text, 'hi');
  assert.deepEqual([...small], [0x81, 2, 0x68, 0x69]);
  const medium = encodeFrame(WS_OPCODES.binary, Buffer.alloc(300));
  assert.equal(medium[0], 0x82);
  assert.equal(medium[1], 126);
  assert.equal(medium.readUInt16BE(2), 300);
  assert.equal(medium.length, 4 + 300);
  const large = encodeFrame(WS_OPCODES.text, Buffer.alloc(70_000));
  assert.equal(large[1], 127);
  assert.equal(Number(large.readBigUInt64BE(2)), 70_000);
  assert.equal(large.length, 10 + 70_000);
  const finFalse = encodeFrame(WS_OPCODES.text, 'a', { fin: false });
  assert.equal(finFalse[0] & 0x80, 0);
  const maskedFrame = encodeFrame(WS_OPCODES.text, 'abc', { mask: true, maskKey: Buffer.from([0x11, 0x22, 0x33, 0x44]) });
  assert.equal(maskedFrame[1] & 0x80, 0x80);
  assert.deepEqual([...maskedFrame.subarray(2, 6)], [0x11, 0x22, 0x33, 0x44]);
  assert.throws(() => encodeFrame(WS_OPCODES.text, 'abc', { mask: true, maskKey: Buffer.from([1]) }), TypeError);
});

test('FrameParser decodes masked text frames incrementally', () => {
  const parser = new FrameParser();
  const frame = masked(WS_OPCODES.text, 'hello');
  assert.deepEqual(parser.push(frame).messages, [{ type: 'text', data: 'hello' }]);

  const split = masked(WS_OPCODES.text, '{"type":"command"}');
  const parts = [];
  for (let index = 0; index < split.length; index += 1) {
    const { messages, error } = parser.push(split.subarray(index, index + 1));
    assert.equal(error, undefined);
    parts.push(...messages);
  }
  assert.deepEqual(parts, [{ type: 'text', data: '{"type":"command"}' }]);

  const combined = Buffer.concat([masked(WS_OPCODES.text, 'a'), masked(WS_OPCODES.text, 'b')]);
  assert.deepEqual(parser.push(combined).messages, [
    { type: 'text', data: 'a' },
    { type: 'text', data: 'b' },
  ]);
});

test('FrameParser handles extended lengths and fragmentation', () => {
  const parser = new FrameParser({ maxMessageBytes: 200_000 });
  const medium = masked(WS_OPCODES.text, 'x'.repeat(300));
  assert.equal(parser.push(medium).messages[0].data.length, 300);
  const large = masked(WS_OPCODES.text, 'y'.repeat(70_000));
  assert.equal(parser.push(large).messages[0].data.length, 70_000);

  const fragmented = Buffer.concat([
    masked(WS_OPCODES.text, 'Hel', { fin: false }),
    masked(WS_OPCODES.ping, 'p'),
    masked(WS_OPCODES.continuation, 'lo', { fin: true }),
  ]);
  const result = parser.push(fragmented);
  assert.deepEqual(result.messages, [
    { type: 'ping', payload: Buffer.from('p') },
    { type: 'text', data: 'Hello' },
  ]);

  const unexpectedContinuation = parser.push(masked(WS_OPCODES.continuation, 'x'));
  assert.equal(unexpectedContinuation.error.closeCode, WS_CLOSE_CODES.protocolError);
  const fresh = new FrameParser();
  const badFragment = Buffer.concat([masked(WS_OPCODES.text, 'a', { fin: false }), masked(WS_OPCODES.text, 'b')]);
  assert.equal(fresh.push(badFragment).error.closeCode, WS_CLOSE_CODES.protocolError);
});

test('FrameParser rejects protocol violations with the right close codes', () => {
  assert.equal(new FrameParser().push(encodeFrame(WS_OPCODES.text, 'hi')).error.closeCode, WS_CLOSE_CODES.protocolError);
  const rsv = masked(WS_OPCODES.text, 'hi');
  rsv[0] |= 0x40;
  assert.equal(new FrameParser().push(rsv).error.closeCode, WS_CLOSE_CODES.protocolError);
  assert.equal(new FrameParser().push(masked(WS_OPCODES.binary, 'x')).error.closeCode, WS_CLOSE_CODES.unsupportedData);
  assert.equal(new FrameParser().push(masked(WS_OPCODES.text, Buffer.from([0xff, 0xfe]))).error.closeCode, WS_CLOSE_CODES.invalidPayload);
  assert.equal(new FrameParser().push(masked(0x3, 'x')).error.closeCode, WS_CLOSE_CODES.protocolError);
  assert.equal(new FrameParser().push(masked(WS_OPCODES.ping, 'x', { fin: false })).error.closeCode, WS_CLOSE_CODES.protocolError);
  assert.equal(new FrameParser().push(masked(WS_OPCODES.ping, 'x'.repeat(126))).error.closeCode, WS_CLOSE_CODES.protocolError);
  assert.equal(new FrameParser({ maxMessageBytes: 10 }).push(masked(WS_OPCODES.text, 'x'.repeat(11))).error.closeCode, WS_CLOSE_CODES.messageTooBig);
  const fragmentedBig = Buffer.concat([
    masked(WS_OPCODES.text, 'x'.repeat(6), { fin: false }),
    masked(WS_OPCODES.continuation, 'y'.repeat(6), { fin: true }),
  ]);
  assert.equal(new FrameParser({ maxMessageBytes: 10 }).push(fragmentedBig).error.closeCode, WS_CLOSE_CODES.messageTooBig);
  assert.equal(new FrameParser().push(masked(WS_OPCODES.close, Buffer.from([0x03]))).error.closeCode, WS_CLOSE_CODES.protocolError);
});

test('FrameParser handles ping, pong and close frames', () => {
  const parser = new FrameParser();
  assert.deepEqual(parser.push(masked(WS_OPCODES.pong, 'ok')).messages, [{ type: 'pong', payload: Buffer.from('ok') }]);
  const closePayload = Buffer.alloc(2 + 3);
  closePayload.writeUInt16BE(1000, 0);
  closePayload.write('bye', 2);
  const parsed = parser.push(masked(WS_OPCODES.close, closePayload));
  assert.deepEqual(parsed.messages, [{ type: 'close', code: 1000, reason: 'bye' }]);
  // After a close the parser is terminal and ignores further frames.
  assert.deepEqual(parser.push(masked(WS_OPCODES.text, 'ignored')), { messages: [] });
  assert.deepEqual(new FrameParser().push(masked(WS_OPCODES.close, Buffer.alloc(0))).messages, [{ type: 'close', code: 1000, reason: '' }]);
});

class FakeSocket extends EventEmitter {
  constructor() {
    super();
    this.writes = [];
    this.ended = false;
    this.destroyed = false;
  }

  setNoDelay() {}

  write(chunk) {
    this.writes.push(Buffer.from(chunk));
    return true;
  }

  end() {
    this.ended = true;
    this.emit('close');
  }

  destroy() {
    this.destroyed = true;
    this.emit('close');
  }
}

test('WebSocketConnection sends server frames and handles peer traffic', () => {
  const socket = new FakeSocket();
  const texts = [];
  const closes = [];
  const errors = [];
  const connection = new WebSocketConnection(socket, {
    onText: (text) => texts.push(text),
    onClose: (info) => closes.push(info),
    onError: (error) => errors.push(error),
  });
  assert.equal(connection.open, true);

  socket.emit('data', masked(WS_OPCODES.text, 'ping from client'));
  assert.deepEqual(texts, ['ping from client']);

  connection.sendJson({ type: 'hello', protocol: 1 });
  const frame = decodeServerFrame(socket.writes.pop());
  assert.equal(frame.opcode, WS_OPCODES.text);
  assert.equal(frame.fin, true);
  assert.deepEqual(JSON.parse(frame.payload.toString('utf8')), { type: 'hello', protocol: 1 });

  // Ping frames are answered with pong frames echoing the payload.
  socket.emit('data', masked(WS_OPCODES.ping, 'hb'));
  const pong = decodeServerFrame(socket.writes.pop());
  assert.equal(pong.opcode, WS_OPCODES.pong);
  assert.equal(pong.payload.toString(), 'hb');

  assert.equal(connection.ping(), true);
  assert.equal(connection.pongOutstanding, true);
  const pingFrame = decodeServerFrame(socket.writes.pop());
  assert.equal(pingFrame.opcode, WS_OPCODES.ping);
  socket.emit('data', masked(WS_OPCODES.pong, 'agentlan'));
  assert.equal(connection.pongOutstanding, false);

  // A client close frame is echoed and the connection closes.
  const closePayload = Buffer.alloc(2);
  closePayload.writeUInt16BE(1000, 0);
  socket.emit('data', masked(WS_OPCODES.close, closePayload));
  assert.equal(connection.closeSent, true);
  assert.equal(connection.closed, true);
  assert.equal(socket.ended, true);
  assert.equal(closes.length, 1);
  assert.equal(connection.sendText('after close'), false);
  assert.equal(connection.ping(), false);

  // Protocol violations close with the matching code.
  const badSocket = new FakeSocket();
  const badCloses = [];
  const bad = new WebSocketConnection(badSocket, { onClose: (info) => badCloses.push(info) });
  badSocket.emit('data', encodeFrame(WS_OPCODES.text, 'unmasked'));
  const closeFrame = decodeServerFrame(badSocket.writes.at(-1));
  assert.equal(closeFrame.opcode, WS_OPCODES.close);
  assert.equal(closeFrame.payload.readUInt16BE(0), WS_CLOSE_CODES.protocolError);
  assert.equal(badCloses.length, 1);
  bad.destroy();
  assert.equal(bad.open, false);
  assert.ok(errors.length >= 0);
});
