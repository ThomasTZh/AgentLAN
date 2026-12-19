import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm, stat } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  HostError,
  MultipartError,
  createUploadId,
  extractBoundary,
  isImageMime,
  mimeKind,
  parseMultipart,
  sanitizeFilename,
  writeUploadFile,
} from '../src/index.js';

function multipartBody({ boundary, fields = [], files = [] }) {
  const chunks = [];
  for (const [name, value] of fields) {
    chunks.push(Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="${name}"\r\n\r\n${value}\r\n`, 'utf8'));
  }
  for (const file of files) {
    chunks.push(
      Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="${file.field ?? 'file'}"; filename="${file.name}"\r\nContent-Type: ${file.mime ?? 'application/octet-stream'}\r\n\r\n`,
        'utf8',
      ),
    );
    chunks.push(Buffer.isBuffer(file.data) ? file.data : Buffer.from(file.data, 'utf8'));
    chunks.push(Buffer.from('\r\n'));
  }
  chunks.push(Buffer.from(`--${boundary}--\r\n`, 'utf8'));
  return Buffer.concat(chunks);
}

test('extractBoundary handles quoted, unquoted and invalid content types', () => {
  assert.equal(extractBoundary('multipart/form-data; boundary=abc123'), 'abc123');
  assert.equal(extractBoundary('multipart/form-data; boundary="quoted-boundary"'), 'quoted-boundary');
  assert.equal(extractBoundary('multipart/form-data; charset=utf-8; boundary=xyz'), 'xyz');
  assert.equal(extractBoundary('application/json'), null);
  assert.equal(extractBoundary('multipart/form-data'), null);
  assert.equal(extractBoundary(undefined), null);
  assert.throws(() => extractBoundary('multipart/form-data; boundary=bad$char'), MultipartError);
  assert.throws(() => extractBoundary('multipart/form-data; boundary='), MultipartError);
});

test('parseMultipart reads fields and files including binary boundary-like content', () => {
  const boundary = '----agentlan-boundary';
  const binary = Buffer.concat([Buffer.from([0x00, 0xff, 0x0d, 0x0a]), Buffer.from('--not-boundary\r\n'), Buffer.from([0x80, 0x81])]);
  const body = multipartBody({
    boundary,
    fields: [
      ['sessionId', 's1'],
      ['note', 'hello world'],
      ['note', 'ignored duplicate'],
    ],
    files: [
      { name: 'photo.png', mime: 'image/png', data: binary },
      { field: 'extra', name: 'report.txt', mime: 'text/plain', data: 'line1\r\nline2' },
    ],
  });
  const parsed = parseMultipart(body, `multipart/form-data; boundary=${boundary}`);
  assert.deepEqual(parsed.fields, { sessionId: 's1', note: 'hello world' });
  assert.equal(parsed.files.length, 2);
  assert.equal(parsed.files[0].field, 'file');
  assert.equal(parsed.files[0].filename, 'photo.png');
  assert.equal(parsed.files[0].mime, 'image/png');
  assert.deepEqual(parsed.files[0].data, binary);
  assert.equal(parsed.files[1].field, 'extra');
  assert.equal(parsed.files[1].data.toString('utf8'), 'line1\r\nline2');
});

test('parseMultipart handles empty files, RFC 5987 names and latin-1 zero bytes', () => {
  const boundary = 'b0undary';
  const longName = `%E6%8A%A5%E5%91%8A.txt`;
  const body = Buffer.concat([
    Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="empty"; filename=""\r\nContent-Type: text/plain\r\n\r\n\r\n`, 'utf8'),
    Buffer.from(
      `--${boundary}\r\nContent-Disposition: form-data; name="doc"; filename*=UTF-8''${longName}\r\nContent-Type: text/plain\r\n\r\n`,
      'utf8',
    ),
    Buffer.from('data'),
    Buffer.from(`\r\n--${boundary}--`, 'utf8'),
  ]);
  const parsed = parseMultipart(body, `multipart/form-data; boundary=${boundary}`);
  assert.equal(parsed.files.length, 1);
  assert.equal(parsed.files[0].filename, '报告.txt');
  assert.equal(parsed.files[0].data.toString(), 'data');
});

test('parseMultipart rejects malformed bodies and enforces limits', () => {
  assert.throws(() => parseMultipart(Buffer.from('x'), 'application/json'), MultipartError);
  assert.throws(() => parseMultipart(Buffer.from('no boundary here'), 'multipart/form-data; boundary=zzz'), MultipartError);
  const boundary = 'abc';
  const unterminated = Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="a"\r\n\r\nvalue`, 'utf8');
  assert.throws(() => parseMultipart(unterminated, `multipart/form-data; boundary=${boundary}`), MultipartError);
  const missingName = Buffer.from(`--${boundary}\r\nContent-Disposition: form-data\r\n\r\nv\r\n--${boundary}--\r\n`, 'utf8');
  assert.throws(() => parseMultipart(missingName, `multipart/form-data; boundary=${boundary}`), MultipartError);
  const missingDisposition = Buffer.from(`--${boundary}\r\nContent-Type: text/plain\r\n\r\nv\r\n--${boundary}--\r\n`, 'utf8');
  assert.throws(() => parseMultipart(missingDisposition, `multipart/form-data; boundary=${boundary}`), MultipartError);
  const badBoundaryLine = Buffer.from(`--${boundary}XX\r\n`, 'utf8');
  assert.throws(() => parseMultipart(badBoundaryLine, `multipart/form-data; boundary=${boundary}`), MultipartError);

  const many = multipartBody({ boundary, fields: Array.from({ length: 5 }, (_, index) => [`f${index}`, 'v']) });
  assert.throws(() => parseMultipart(many, `multipart/form-data; boundary=${boundary}`, { maxParts: 3 }), MultipartError);
  const twoParts = multipartBody({ boundary, fields: [['sessionId', 's1']], files: [{ name: 'a', mime: 'text/plain', data: 'x' }] });
  assert.throws(() => parseMultipart(twoParts, `multipart/form-data; boundary=${boundary}`, { maxParts: 1 }), MultipartError);
  const bigField = multipartBody({ boundary, fields: [['sessionId', 'x'.repeat(50)]] });
  assert.throws(() => parseMultipart(bigField, `multipart/form-data; boundary=${boundary}`, { maxFieldBytes: 10 }), MultipartError);
  assert.throws(() => parseMultipart('not-a-buffer', `multipart/form-data; boundary=${boundary}`), TypeError);
});

test('filename sanitizing and MIME helpers', () => {
  assert.equal(sanitizeFilename('report.pdf'), 'report.pdf');
  assert.equal(sanitizeFilename('../../etc/passwd'), 'passwd');
  assert.equal(sanitizeFilename('C:\\Users\\me\\photo.jpg'), 'photo.jpg');
  assert.equal(sanitizeFilename('..'), 'file');
  assert.equal(sanitizeFilename(''), 'file');
  assert.equal(sanitizeFilename('bad<name>:"|?*.txt'), 'bad_name______.txt');
  assert.equal(sanitizeFilename('control\u0000\u001fchars.txt'), 'controlchars.txt');
  assert.equal(sanitizeFilename('.hidden'), 'hidden');
  assert.equal(sanitizeFilename('  spaced name.txt  '), 'spaced name.txt');
  const long = sanitizeFilename(`${'a'.repeat(200)}.md`);
  assert.ok(long.length <= 120);
  assert.ok(long.endsWith('.md'));
  assert.equal(sanitizeFilename(undefined), 'file');
  assert.equal(mimeKind('image/png'), 'image');
  assert.equal(mimeKind('IMAGE/JPEG'), 'image');
  assert.equal(mimeKind('text/plain'), 'file');
  assert.equal(mimeKind(''), 'file');
  assert.equal(isImageMime('image/webp'), true);
  assert.equal(isImageMime('application/pdf'), false);
  const id = createUploadId();
  assert.match(id, /^up_[A-Za-z0-9_-]{16}$/);
  assert.notEqual(createUploadId(), id);
});

test('writeUploadFile stores files safely with mode 0600', async (t) => {
  const base = await mkdtemp(path.join(os.tmpdir(), 'agentlan-upload-'));
  t.after(() => rm(base, { recursive: true, force: true }));
  const directory = path.join(base, 'workspace', '.agentlan', 'uploads', 's1');
  const data = Buffer.from('hello agentlan');
  const stored = await writeUploadFile({
    data,
    directory,
    filename: '../../evil name.txt',
    uploadId: 'up_fixed',
    workspaceRoot: path.join(base, 'workspace'),
    mime: 'text/plain',
  });
  assert.equal(stored.id, 'up_fixed');
  assert.equal(stored.name, 'evil name.txt');
  assert.equal(stored.localPath, path.join(directory, 'up_fixed-evil name.txt'));
  assert.equal(stored.size, data.length);
  assert.equal(stored.sha256, createHash('sha256').update(data).digest('hex'));
  assert.equal(stored.kind, 'file');
  assert.equal(stored.mime, 'text/plain');
  assert.equal(stored.relativePath, '.agentlan/uploads/s1/up_fixed-evil name.txt');
  assert.equal(await readFile(stored.localPath, 'utf8'), 'hello agentlan');
  assert.equal((await stat(stored.localPath)).mode & 0o777, 0o600);
  assert.deepEqual(await readdir(directory), ['up_fixed-evil name.txt']);

  // Never overwrite an existing upload id.
  await assert.rejects(
    () => writeUploadFile({ data, directory, filename: 'evil name.txt', uploadId: 'up_fixed' }),
    (error) => error instanceof HostError && error.code === 'upload-failed',
  );
  await assert.rejects(
    () => writeUploadFile({ data, directory, filename: 'x.txt', uploadId: '../bad' }),
    TypeError,
  );
  await assert.rejects(() => writeUploadFile({ data: 'text', directory, filename: 'x.txt' }), TypeError);
  const image = await writeUploadFile({ data: Buffer.from([1, 2, 3]), directory, filename: 'pic.png', mime: 'image/png' });
  assert.equal(image.kind, 'image');
  assert.match(image.id, /^up_/);
});
