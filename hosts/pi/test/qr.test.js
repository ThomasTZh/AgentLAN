import test from 'node:test';
import assert from 'node:assert/strict';
import { QR_MAX_BYTES, encodeQr, renderQrSvg } from '../src/qr.js';

// Independent QR reader helpers used only by this test to round-trip the
// encoder through the ISO/IEC 18004 placement and Reed-Solomon rules.

const BLOCKS_L = {
  1: [[1, 26, 19]],
  2: [[1, 44, 34]],
  3: [[1, 70, 55]],
  4: [[1, 100, 80]],
  5: [[1, 134, 108]],
  6: [[2, 86, 68]],
  7: [[2, 98, 78]],
  8: [[2, 121, 97]],
  9: [[2, 146, 116]],
  10: [[2, 86, 68], [2, 87, 69]],
};

const ALIGNMENT_CENTERS = {
  1: [], 2: [6, 18], 3: [6, 22], 4: [6, 26], 5: [6, 30],
  6: [6, 34], 7: [6, 22, 38], 8: [6, 24, 42], 9: [6, 26, 46], 10: [6, 28, 50],
};

const FORMAT_L = [0x77c4, 0x72f3, 0x7daa, 0x789d, 0x662f, 0x6318, 0x6c41, 0x6976];

const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
{
  let x = 1;
  for (let i = 0; i < 255; i += 1) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i += 1) GF_EXP[i] = GF_EXP[i - 255];
}
function gfMul(a, b) {
  if (a === 0 || b === 0) return 0;
  return GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

function masks(mask, row, col) {
  switch (mask) {
    case 0: return (row + col) % 2 === 0;
    case 1: return row % 2 === 0;
    case 2: return col % 3 === 0;
    case 3: return (row + col) % 3 === 0;
    case 4: return (Math.floor(row / 2) + Math.floor(col / 3)) % 2 === 0;
    case 5: return ((row * col) % 2) + ((row * col) % 3) === 0;
    case 6: return (((row * col) % 2) + ((row * col) % 3)) % 2 === 0;
    case 7: return (((row + col) % 2) + ((row * col) % 3)) % 2 === 0;
    default: throw new Error('bad mask');
  }
}

function functionMap(version) {
  const size = version * 4 + 17;
  const map = Array.from({ length: size }, () => new Array(size).fill(false));
  const mark = (row, col) => {
    if (row >= 0 && col >= 0 && row < size && col < size) map[row][col] = true;
  };
  for (const [top, left] of [[0, 0], [0, size - 7], [size - 7, 0]]) {
    for (let dr = -1; dr <= 7; dr += 1) for (let dc = -1; dc <= 7; dc += 1) mark(top + dr, left + dc);
  }
  for (let i = 0; i < size; i += 1) {
    mark(6, i);
    mark(i, 6);
  }
  const centers = ALIGNMENT_CENTERS[version];
  for (const r of centers) {
    for (const c of centers) {
      if ((r === 6 && c === 6) || (r === 6 && c === size - 7) || (r === size - 7 && c === 6)) continue;
      for (let dr = -2; dr <= 2; dr += 1) for (let dc = -2; dc <= 2; dc += 1) mark(r + dr, c + dc);
    }
  }
  for (let i = 0; i < 15; i += 1) {
    const vr = i < 6 ? i : i < 8 ? i + 1 : size - 15 + i;
    const hc = i < 8 ? size - i - 1 : i < 9 ? 15 - i - 1 + 1 : 15 - i - 1;
    mark(vr, 8);
    mark(8, hc);
  }
  mark(size - 8, 8);
  if (version >= 7) {
    for (let i = 0; i < 18; i += 1) {
      mark(Math.floor(i / 3), i % 3 + size - 8 - 3);
      mark(i % 3 + size - 8 - 3, Math.floor(i / 3));
    }
  }
  return map;
}

function decodeQr(modules) {
  const size = modules.length;
  const version = (size - 17) / 4;
  assert.equal(Number.isInteger(version), true);
  // Both format copies must agree and match the known L table.
  let verticalBits = 0;
  let horizontalBits = 0;
  for (let i = 0; i < 15; i += 1) {
    const vr = i < 6 ? i : i < 8 ? i + 1 : size - 15 + i;
    const hc = i < 8 ? size - i - 1 : i < 9 ? 15 - i - 1 + 1 : 15 - i - 1;
    if (modules[vr][8]) verticalBits |= 1 << i;
    if (modules[8][hc]) horizontalBits |= 1 << i;
  }
  assert.equal(verticalBits, horizontalBits, 'format information copies agree');
  const mask = FORMAT_L.indexOf(verticalBits);
  assert.notEqual(mask, -1, 'format information matches ECC level L');
  assert.equal(modules[size - 8][8], true, 'dark module');

  // Finder patterns and timing patterns.
  for (const [top, left] of [[0, 0], [0, size - 7], [size - 7, 0]]) {
    for (let r = 0; r < 7; r += 1) {
      for (let c = 0; c < 7; c += 1) {
        const expected = r === 0 || r === 6 || c === 0 || c === 6 || (r >= 2 && r <= 4 && c >= 2 && c <= 4);
        assert.equal(modules[top + r][left + c], expected);
      }
    }
  }
  for (let i = 8; i < size - 8; i += 1) {
    assert.equal(modules[6][i], i % 2 === 0, 'horizontal timing');
    assert.equal(modules[i][6], i % 2 === 0, 'vertical timing');
  }

  // Read mask-unmapped codewords in placement order.
  const fn = functionMap(version);
  const bits = [];
  let row = size - 1;
  let direction = -1;
  for (let col = size - 1; col > 0; col -= 2) {
    if (col === 6) col -= 1;
    for (;;) {
      for (let offset = 0; offset < 2; offset += 1) {
        const c = col - offset;
        if (fn[row][c]) continue;
        let value = modules[row][c];
        if (masks(mask, row, c)) value = !value;
        bits.push(value ? 1 : 0);
      }
      row += direction;
      if (row < 0 || row >= size) {
        row -= direction;
        direction = -direction;
        break;
      }
    }
  }
  const finalBytes = [];
  for (let i = 0; i + 8 <= bits.length; i += 8) {
    let byte = 0;
    for (let j = 0; j < 8; j += 1) byte = (byte << 1) | bits[i + j];
    finalBytes.push(byte);
  }

  const specs = [];
  for (const [count, total, data] of BLOCKS_L[version]) {
    for (let i = 0; i < count; i += 1) specs.push({ total, data });
  }
  const totalCodewords = specs.reduce((sum, spec) => sum + spec.total, 0);
  assert.equal(finalBytes.length >= totalCodewords, true);
  const stream = finalBytes.slice(0, totalCodewords);
  const dataBlocks = specs.map((spec) => new Uint8Array(spec.data));
  const eccBlocks = specs.map((spec) => new Uint8Array(spec.total - spec.data));
  let cursor = 0;
  const maxData = Math.max(...specs.map((spec) => spec.data));
  for (let i = 0; i < maxData; i += 1) {
    for (let b = 0; b < specs.length; b += 1) {
      if (i < specs[b].data) dataBlocks[b][i] = stream[cursor++];
    }
  }
  const maxEcc = Math.max(...specs.map((spec) => spec.total - spec.data));
  for (let i = 0; i < maxEcc; i += 1) {
    for (let b = 0; b < specs.length; b += 1) {
      if (i < specs[b].total - specs[b].data) eccBlocks[b][i] = stream[cursor++];
    }
  }
  assert.equal(cursor, totalCodewords);

  // Reed-Solomon syndromes: data+ecc must be divisible by ∏(x - α^i).
  for (let b = 0; b < specs.length; b += 1) {
    const block = new Uint8Array(specs[b].data + specs[b].total - specs[b].data);
    block.set(dataBlocks[b], 0);
    block.set(eccBlocks[b], specs[b].data);
    const eccCount = specs[b].total - specs[b].data;
    for (let rootIndex = 0; rootIndex < eccCount; rootIndex += 1) {
      const root = GF_EXP[rootIndex];
      let value = 0;
      for (const byte of block) value = gfMul(value, root) ^ byte;
      assert.equal(value, 0, `RS syndrome ${rootIndex} block ${b}`);
    }
  }

  // Parse byte-mode segments from the concatenated data codewords.
  const dataBits = [];
  for (const block of dataBlocks) {
    for (const byte of block) for (let i = 7; i >= 0; i -= 1) dataBits.push((byte >>> i) & 1);
  }
  let position = 0;
  const read = (length) => {
    let value = 0;
    for (let i = 0; i < length; i += 1) value = (value << 1) | dataBits[position++];
    return value;
  };
  const mode = read(4);
  assert.equal(mode, 0b0100, 'byte mode');
  const count = read(version <= 9 ? 8 : 16);
  const bytes = [];
  for (let i = 0; i < count; i += 1) bytes.push(read(8));
  return { version, mask, text: new TextDecoder().decode(Uint8Array.from(bytes)) };
}

test('QR encoder round-trips byte-mode text at ECC L', () => {
  for (const text of [
    'A',
    'HELLO WORLD',
    'agentlan://pair?v=1&host=192.168.0.15&port=7691&pin=123456&harness=pi&name=AgentLAN%20Pi',
    'π→漢字 pairing URI with non-ASCII bytes',
  ]) {
    const matrix = encodeQr(text);
    assert.equal(matrix.size, matrix.version * 4 + 17);
    assert.ok(matrix.version >= 1 && matrix.version <= 10);
    assert.ok(matrix.mask >= 0 && matrix.mask <= 7);
    const decoded = decodeQr(matrix.modules);
    assert.equal(decoded.version, matrix.version);
    assert.equal(decoded.mask, matrix.mask);
    assert.equal(decoded.text, text);
    assert.equal(FORMAT_L[matrix.mask] !== undefined, true);
  }
});

test('QR encoder reports capacity limits and rejects invalid input', () => {
  assert.throws(() => encodeQr(''), /must not be empty/);
  assert.throws(() => encodeQr(null), /must be a string/);
  assert.equal(QR_MAX_BYTES, 271);
  const maxText = 'a'.repeat(QR_MAX_BYTES);
  const matrix = encodeQr(maxText);
  assert.equal(matrix.version, 10);
  assert.equal(decodeQr(matrix.modules).text, maxText);
  assert.throws(() => encodeQr('a'.repeat(QR_MAX_BYTES + 1)), /too long/);
});

test('QR encoder picks the smallest version that fits', () => {
  assert.equal(encodeQr('A').version, 1);
  assert.equal(encodeQr('A'.repeat(17)).version, 1);
  assert.equal(encodeQr('A'.repeat(18)).version, 2);
  assert.equal(encodeQr('A'.repeat(106)).version, 5);
  assert.equal(encodeQr('A'.repeat(107)).version, 6);
  assert.equal(encodeQr('A'.repeat(271)).version, 10);
});

test('renderQrSvg emits a compact monochrome SVG with a quiet zone', () => {
  const text = 'agentlan://pair?v=1&host=192.168.1.5&port=7691&pin=123456&harness=pi';
  const { size, modules } = encodeQr(text);
  const svg = renderQrSvg(text);
  assert.match(svg, /^<svg class="qr" xmlns="http:\/\/www\.w3\.org\/2000\/svg" viewBox="0 0 \d+ \d+"/);
  assert.ok(svg.includes(`viewBox="0 0 ${size + 8} ${size + 8}"`));
  assert.ok(svg.includes('role="img"'));
  assert.ok(svg.includes('aria-label="Pairing QR code"'));
  assert.ok(svg.includes('fill="#ffffff"'));
  assert.ok(svg.includes('fill="#000000"'));
  let dark = 0;
  for (const row of modules) for (const module of row) if (module) dark += 1;
  const segments = (svg.match(/M/g) ?? []).length;
  assert.equal(segments, dark);
  assert.equal(svg.includes('<script'), false);
});
