/**
 * Minimal QR Code (Model 2) byte-mode encoder for the loopback pairing page.
 *
 * Zero-dependency implementation of ISO/IEC 18004 for byte-mode data at error
 * correction level L, versions 1-10 (enough for an `agentlan://pair?...` URI;
 * the encoder refuses data that does not fit). The matrix is rendered as an
 * inline SVG with the standard four-module quiet zone.
 */

const ECC_LEVEL_L_FORMAT_BITS = 0b01;

/**
 * RS blocks for ECC level L, versions 1-10. Each entry is either
 * [numBlocks, totalCodewords, dataCodewords] or an array of such groups.
 */
const BLOCKS_L = Object.freeze({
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
});

/** Alignment pattern center coordinates for versions 1-10. */
const ALIGNMENT_CENTERS = Object.freeze({
  1: [],
  2: [6, 18],
  3: [6, 22],
  4: [6, 26],
  5: [6, 30],
  6: [6, 34],
  7: [6, 22, 38],
  8: [6, 24, 42],
  9: [6, 26, 46],
  10: [6, 28, 50],
});

const MAX_VERSION = 10;
const QUIET_ZONE = 4;

// ---------------------------------------------------------------- GF(256)

const GF_EXP = new Uint8Array(512);
const GF_LOG = new Uint8Array(256);
(() => {
  let x = 1;
  for (let i = 0; i < 255; i += 1) {
    GF_EXP[i] = x;
    GF_LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i += 1) GF_EXP[i] = GF_EXP[i - 255];
})();

function gfMultiply(a, b) {
  if (a === 0 || b === 0) return 0;
  return GF_EXP[GF_LOG[a] + GF_LOG[b]];
}

/** Reed-Solomon generator polynomial ∏(x − α^i), highest-degree first. */
function rsGenerator(eccCount) {
  let poly = [1];
  for (let i = 0; i < eccCount; i += 1) {
    const next = new Array(poly.length + 1).fill(0);
    const root = GF_EXP[i];
    for (let j = 0; j < poly.length; j += 1) {
      next[j] ^= poly[j];
      next[j + 1] ^= gfMultiply(poly[j], root);
    }
    poly = next;
  }
  return poly;
}

function rsRemainder(data, eccCount) {
  const generator = rsGenerator(eccCount);
  const work = new Uint8Array(data.length + eccCount);
  work.set(data, 0);
  for (let i = 0; i < data.length; i += 1) {
    const coefficient = work[i];
    if (coefficient === 0) continue;
    for (let j = 0; j < generator.length; j += 1) {
      work[i + j] ^= gfMultiply(generator[j], coefficient);
    }
  }
  return work.slice(data.length);
}

// ------------------------------------------------------------ bit helpers

function appendBits(bits, value, length) {
  for (let i = length - 1; i >= 0; i -= 1) bits.push(((value >>> i) & 1) === 1);
}

function formatBits(mask) {
  const data = (ECC_LEVEL_L_FORMAT_BITS << 3) | mask;
  let remainder = data << 10;
  const generator = 0x537;
  const bitLength = (value) => {
    let length = 0;
    let v = value;
    while (v !== 0) {
      length += 1;
      v >>>= 1;
    }
    return length;
  };
  while (bitLength(remainder) >= bitLength(generator)) {
    remainder ^= generator << (bitLength(remainder) - bitLength(generator));
  }
  return ((data << 10) | remainder) ^ 0x5412;
}

function versionBits(version) {
  let remainder = version << 12;
  const generator = 0x1f25;
  const bitLength = (value) => {
    let length = 0;
    let v = value;
    while (v !== 0) {
      length += 1;
      v >>>= 1;
    }
    return length;
  };
  while (bitLength(remainder) >= bitLength(generator)) {
    remainder ^= generator << (bitLength(remainder) - bitLength(generator));
  }
  return (version << 12) | remainder;
}

// -------------------------------------------------------------- pipeline

function blockSpecs(version) {
  const groups = BLOCKS_L[version];
  if (!groups) throw new RangeError(`Unsupported QR version: ${version}`);
  const blocks = [];
  for (const [numBlocks, totalCodewords, dataCodewords] of groups) {
    for (let i = 0; i < numBlocks; i += 1) blocks.push({ totalCodewords, dataCodewords });
  }
  return blocks;
}

function dataCodewordCount(version) {
  return blockSpecs(version).reduce((sum, block) => sum + block.dataCodewords, 0);
}

function characterCountBits(version) {
  return version <= 9 ? 8 : 16;
}

function maxByteCapacity(version) {
  const dataBits = dataCodewordCount(version) * 8;
  return Math.floor((dataBits - 4 - characterCountBits(version)) / 8);
}

function chooseVersion(byteLength) {
  for (let version = 1; version <= MAX_VERSION; version += 1) {
    if (byteLength <= maxByteCapacity(version)) return version;
  }
  throw new RangeError(`Text is too long for a QR code (${byteLength} bytes; maximum ${maxByteCapacity(MAX_VERSION)}).`);
}

function buildDataCodewords(bytes, version) {
  const dataCodewords = dataCodewordCount(version);
  const capacityBits = dataCodewords * 8;
  const bits = [];
  appendBits(bits, 0b0100, 4); // byte mode
  appendBits(bits, bytes.length, characterCountBits(version));
  for (const byte of bytes) appendBits(bits, byte, 8);
  if (bits.length > capacityBits) throw new RangeError('QR data exceeds selected version capacity.');
  const terminatorLength = Math.min(4, capacityBits - bits.length);
  for (let i = 0; i < terminatorLength; i += 1) bits.push(0);
  while (bits.length % 8 !== 0) bits.push(0);
  const codewords = [];
  for (let i = 0; i < bits.length; i += 8) {
    let value = 0;
    for (let j = 0; j < 8; j += 1) value = (value << 1) | (bits[i + j] ? 1 : 0);
    codewords.push(value);
  }
  const padBytes = [0xec, 0x11];
  let padIndex = 0;
  while (codewords.length < dataCodewords) {
    codewords.push(padBytes[padIndex % 2]);
    padIndex += 1;
  }
  return Uint8Array.from(codewords);
}

function buildCodewords(bytes, version) {
  const specs = blockSpecs(version);
  const data = buildDataCodewords(bytes, version);
  const blocks = [];
  let offset = 0;
  for (const spec of specs) {
    const blockData = data.slice(offset, offset + spec.dataCodewords);
    offset += spec.dataCodewords;
    const ecc = rsRemainder(blockData, spec.totalCodewords - spec.dataCodewords);
    blocks.push({ data: blockData, ecc });
  }
  const maxData = Math.max(...blocks.map((block) => block.data.length));
  const maxEcc = Math.max(...blocks.map((block) => block.ecc.length));
  const final = new Uint8Array(specs.reduce((sum, spec) => sum + spec.totalCodewords, 0));
  let index = 0;
  for (let i = 0; i < maxData; i += 1) {
    for (const block of blocks) {
      if (i < block.data.length) final[index++] = block.data[i];
    }
  }
  for (let i = 0; i < maxEcc; i += 1) {
    for (const block of blocks) {
      if (i < block.ecc.length) final[index++] = block.ecc[i];
    }
  }
  return { totalCodewords: index, final };
}

function maskBit(mask, row, col) {
  switch (mask) {
    case 0: return (row + col) % 2 === 0;
    case 1: return row % 2 === 0;
    case 2: return col % 3 === 0;
    case 3: return (row + col) % 3 === 0;
    case 4: return (Math.floor(row / 2) + Math.floor(col / 3)) % 2 === 0;
    case 5: return ((row * col) % 2) + ((row * col) % 3) === 0;
    case 6: return (((row * col) % 2) + ((row * col) % 3)) % 2 === 0;
    case 7: return (((row + col) % 2) + ((row * col) % 3)) % 2 === 0;
    default: throw new RangeError(`Invalid QR mask: ${mask}`);
  }
}

function makeBaseMatrix(version) {
  const size = version * 4 + 17;
  const modules = Array.from({ length: size }, () => new Array(size).fill(false));
  const isFunction = Array.from({ length: size }, () => new Array(size).fill(false));
  const setFunction = (row, col, dark) => {
    if (row < 0 || col < 0 || row >= size || col >= size) return;
    modules[row][col] = dark === true;
    isFunction[row][col] = true;
  };

  const drawFinder = (top, left) => {
    for (let dr = -1; dr <= 7; dr += 1) {
      for (let dc = -1; dc <= 7; dc += 1) {
        const row = top + dr;
        const col = left + dc;
        if (row < 0 || col < 0 || row >= size || col >= size) continue;
        const inside = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
        const dark = inside && (dr === 0 || dr === 6 || dc === 0 || dc === 6 || (dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4));
        setFunction(row, col, dark);
      }
    }
  };
  drawFinder(0, 0);
  drawFinder(0, size - 7);
  drawFinder(size - 7, 0);

  // Alignment patterns are drawn before the timing pattern (they interrupt
  // the timing lines where their centers sit on row/column 6).
  const centers = ALIGNMENT_CENTERS[version] ?? [];
  for (const centerRow of centers) {
    for (const centerCol of centers) {
      if (isFunction[centerRow][centerCol]) continue;
      for (let dr = -2; dr <= 2; dr += 1) {
        for (let dc = -2; dc <= 2; dc += 1) {
          const dark = Math.abs(dr) === 2 || Math.abs(dc) === 2 || (dr === 0 && dc === 0);
          setFunction(centerRow + dr, centerCol + dc, dark);
        }
      }
    }
  }

  // Timing patterns (between the finder patterns; alignment patterns take
  // precedence where they intersect row/column 6).
  for (let i = 8; i < size - 8; i += 1) {
    if (!isFunction[6][i]) setFunction(6, i, i % 2 === 0);
    if (!isFunction[i][6]) setFunction(i, 6, i % 2 === 0);
  }

  // Reserve format information cells.
  for (let i = 0; i < 15; i += 1) {
    const verticalRow = i < 6 ? i : i < 8 ? i + 1 : size - 15 + i;
    const horizontalCol = i < 8 ? size - i - 1 : i < 9 ? 15 - i - 1 + 1 : 15 - i - 1;
    setFunction(verticalRow, 8, false);
    setFunction(8, horizontalCol, false);
  }
  setFunction(size - 8, 8, true); // fixed dark module

  // Version information (versions 7+).
  if (version >= 7) {
    const bits = versionBits(version);
    for (let i = 0; i < 18; i += 1) {
      const dark = ((bits >>> i) & 1) === 1;
      setFunction(Math.floor(i / 3), i % 3 + size - 8 - 3, dark);
      setFunction(i % 3 + size - 8 - 3, Math.floor(i / 3), dark);
    }
  }
  return { size, modules, isFunction };
}

function placeData(base, version, codewords, mask) {
  const { size, modules } = base;
  const copy = modules.map((row) => row.slice());
  let bitIndex = 7;
  let byteIndex = 0;
  let row = size - 1;
  let direction = -1;
  for (let col = size - 1; col > 0; col -= 2) {
    if (col === 6) col -= 1;
    for (;;) {
      for (let offset = 0; offset < 2; offset += 1) {
        const c = col - offset;
        if (base.isFunction[row][c]) continue;
        let dark = false;
        if (byteIndex < codewords.length) dark = ((codewords[byteIndex] >>> bitIndex) & 1) === 1;
        if (maskBit(mask, row, c)) dark = !dark;
        copy[row][c] = dark;
        bitIndex -= 1;
        if (bitIndex === -1) {
          byteIndex += 1;
          bitIndex = 7;
        }
      }
      row += direction;
      if (row < 0 || row >= size) {
        row -= direction;
        direction = -direction;
        break;
      }
    }
  }
  return copy;
}

function writeFormatInfo(matrix, size, mask) {
  const bits = formatBits(mask);
  for (let i = 0; i < 15; i += 1) {
    const dark = ((bits >>> i) & 1) === 1;
    const verticalRow = i < 6 ? i : i < 8 ? i + 1 : size - 15 + i;
    const horizontalCol = i < 8 ? size - i - 1 : i < 9 ? 15 - i - 1 + 1 : 15 - i - 1;
    matrix[verticalRow][8] = dark;
    matrix[8][horizontalCol] = dark;
  }
  matrix[size - 8][8] = true;
}

function penaltyScore(matrix) {
  const size = matrix.length;
  let penalty = 0;

  // Rule 1: runs of five or more same-colored modules.
  const scoreLine = (line) => {
    let run = 1;
    for (let i = 1; i < line.length; i += 1) {
      if (line[i] === line[i - 1]) {
        run += 1;
      } else {
        if (run >= 5) penalty += 3 + (run - 5);
        run = 1;
      }
    }
    if (run >= 5) penalty += 3 + (run - 5);
  };
  for (let row = 0; row < size; row += 1) scoreLine(matrix[row]);
  for (let col = 0; col < size; col += 1) scoreLine(matrix.map((row) => row[col]));

  // Rule 2: 2x2 blocks of one color.
  for (let row = 0; row < size - 1; row += 1) {
    for (let col = 0; col < size - 1; col += 1) {
      const value = matrix[row][col];
      if (value === matrix[row + 1][col] && value === matrix[row][col + 1] && value === matrix[row + 1][col + 1]) penalty += 3;
    }
  }

  // Rule 3: finder-like 1:1:3:1:1 patterns with four light modules.
  const patternA = [1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0];
  const patternB = [0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1];
  const matches = (line, start) => {
    for (let i = 0; i < 11; i += 1) if ((line[start + i] ? 1 : 0) !== patternA[i]) return false;
    return true;
  };
  const matchesB = (line, start) => {
    for (let i = 0; i < 11; i += 1) if ((line[start + i] ? 1 : 0) !== patternB[i]) return false;
    return true;
  };
  for (let row = 0; row < size; row += 1) {
    for (let col = 0; col <= size - 11; col += 1) {
      if (matches(matrix[row], col) || matchesB(matrix[row], col)) penalty += 40;
    }
  }
  for (let col = 0; col < size; col += 1) {
    const line = matrix.map((row) => row[col]);
    for (let row = 0; row <= size - 11; row += 1) {
      if (matches(line, row) || matchesB(line, row)) penalty += 40;
    }
  }

  // Rule 4: deviation from 50% dark modules.
  let dark = 0;
  for (const row of matrix) for (const module of row) if (module) dark += 1;
  const percent = (dark * 100) / (size * size);
  penalty += Math.floor(Math.abs(percent - 50) / 5) * 10;
  return penalty;
}

/**
 * Encode text as a QR Code Model 2 matrix (byte mode, ECC level L).
 *
 * @param {string} text
 * @returns {{ version: number, size: number, mask: number, modules: boolean[][] }}
 */
export function encodeQr(text) {
  if (typeof text !== 'string') throw new TypeError('QR text must be a string');
  const bytes = new TextEncoder().encode(text);
  if (bytes.length === 0) throw new RangeError('QR text must not be empty');
  const version = chooseVersion(bytes.length);
  const { totalCodewords, final } = buildCodewords(bytes, version);
  if (totalCodewords !== final.length) throw new Error('QR codeword count mismatch');
  const base = makeBaseMatrix(version);
  let best = null;
  for (let mask = 0; mask < 8; mask += 1) {
    const matrix = placeData(base, version, final, mask);
    writeFormatInfo(matrix, base.size, mask);
    const penalty = penaltyScore(matrix);
    if (best === null || penalty < best.penalty) best = { matrix, mask, penalty };
  }
  return { version, size: base.size, mask: best.mask, modules: best.matrix };
}

/**
 * Render text as an inline SVG QR code with a quiet zone.
 *
 * @param {string} text
 * @param {{ quietZone?: number, foreground?: string, background?: string }} [options]
 * @returns {string} SVG markup
 */
export function renderQrSvg(text, { quietZone = QUIET_ZONE, foreground = '#000000', background = '#ffffff' } = {}) {
  const { size, modules } = encodeQr(text);
  const total = size + quietZone * 2;
  const segments = [];
  for (let row = 0; row < size; row += 1) {
    for (let col = 0; col < size; col += 1) {
      if (!modules[row][col]) continue;
      segments.push(`M${col + quietZone} ${row + quietZone}h1v1h-1z`);
    }
  }
  return `<svg class="qr" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${total} ${total}" role="img" aria-label="Pairing QR code" shape-rendering="crispEdges"><rect width="${total}" height="${total}" fill="${background}"/><path d="${segments.join('')}" fill="${foreground}"/></svg>`;
}

/** Maximum byte payload supported by this encoder (version 10-L). */
export const QR_MAX_BYTES = maxByteCapacity(MAX_VERSION);
