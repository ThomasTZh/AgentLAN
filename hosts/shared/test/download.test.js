import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { chmod, mkdir, mkdtemp, rm, symlink, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { login, startTestServer } from '../test-support/harness.js';
import { HostError, contentDispositionHeader, resolveDownloadPath } from '../src/index.js';

const sha256 = (data) => createHash('sha256').update(data).digest('hex');

async function download(baseUrl, rawPath, cookie) {
  const query = rawPath === undefined ? '' : `?path=${encodeURIComponent(rawPath)}`;
  return fetch(`${baseUrl}/agentlan/v1/download${query}`, {
    headers: cookie ? { Cookie: cookie } : {},
  });
}

test('download path validation accepts absolute paths and file:// URIs and rejects unsafe forms', () => {
  const absolute = path.join(os.tmpdir(), 'agentlan download file.txt');
  assert.equal(resolveDownloadPath(absolute), absolute);
  assert.equal(resolveDownloadPath(pathToFileURL(absolute).href), absolute);
  assert.equal(resolveDownloadPath('/tmp/a/../b.txt'), '/tmp/b.txt');

  for (const value of [undefined, null, '', 'relative/file.txt', './file.txt', 'file://remote-host/tmp/x']) {
    assert.throws(
      () => resolveDownloadPath(value),
      (error) => error instanceof HostError && error.code === 'bad-request',
      `expected bad-request for ${String(value)}`,
    );
  }
  assert.throws(() => resolveDownloadPath('/tmp/with\0nul'), (error) => error.code === 'bad-request');
  assert.throws(() => resolveDownloadPath(`/${'a'.repeat(5000)}`), (error) => error.code === 'bad-request');
});

test('content disposition safely carries spaces, quotes and unicode filenames', () => {
  const header = contentDispositionHeader('résumé 2026 "final"\n.pdf');
  assert.match(header, /^attachment; filename="[\x20-\x7e]+"; filename\*=UTF-8''[\x21-\x7e]+$/);
  assert.ok(!header.includes('\n'));
  assert.ok(!header.includes('\r'));
  assert.ok(header.includes('filename="r_sum_ 2026 _final__.pdf"'));
  assert.ok(header.includes('filename*=UTF-8\'\'r%C3%A9sum%C3%A9%202026%20%22final%22%0A.pdf'));
  assert.equal(contentDispositionHeader(''), 'attachment; filename="download"; filename*=UTF-8\'\'download');
  const emoji = contentDispositionHeader('📦 APK.bin');
  assert.match(emoji, /^[\x20-\x7e]+$/, 'the whole header value stays ASCII-safe');
  assert.ok(emoji.includes('filename="_ APK.bin"'));
  assert.ok(emoji.includes('filename*=UTF-8\'\'%F0%9F%93%A6%20APK.bin'));
});

test('authenticated download streams any readable host file with safe headers and clear errors', async (t) => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-download-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const file = path.join(root, 'Release résumé 2026 #1.bin');
  const data = Buffer.alloc(2 * 1024 * 1024, 0x5a);
  data[0] = 0x00;
  data[data.length - 1] = 0xff;
  await writeFile(file, data);
  await writeFile(path.join(root, 'empty.txt'), '');
  const dir = path.join(root, 'a directory');
  await mkdir(dir);

  const server = await startTestServer();
  t.after(() => server.close());
  const session = await login(server.baseUrl, server.pin);

  // Every request needs the session cookie; unauthenticated access never sees bytes.
  const unauth = await download(server.baseUrl, file);
  assert.equal(unauth.status, 401);
  assert.equal((await unauth.json()).code, 'unauthorized');

  const ok = await download(server.baseUrl, file, session.cookie);
  assert.equal(ok.status, 200);
  assert.equal(ok.headers.get('content-type'), 'application/octet-stream');
  assert.equal(ok.headers.get('content-length'), String(data.length));
  assert.equal(ok.headers.get('cache-control'), 'no-store');
  assert.equal(ok.headers.get('x-content-type-options'), 'nosniff');
  const disposition = ok.headers.get('content-disposition');
  assert.match(disposition, /^attachment; filename="Release r_sum_ 2026 #1\.bin"; filename\*=UTF-8''Release%20r%C3%A9sum%C3%A9%202026%20%231\.bin$/);
  const body = Buffer.from(await ok.arrayBuffer());
  assert.equal(body.length, data.length);
  assert.equal(sha256(body), sha256(data), 'large file bytes are streamed unchanged');

  // A file:// URI works too and an empty file yields a valid zero-length 200.
  const uriRes = await download(server.baseUrl, pathToFileURL(file).href, session.cookie);
  assert.equal(uriRes.status, 200);
  assert.equal(sha256(Buffer.from(await uriRes.arrayBuffer())), sha256(data));
  const emptyRes = await download(server.baseUrl, path.join(root, 'empty.txt'), session.cookie);
  assert.equal(emptyRes.status, 200);
  assert.equal(emptyRes.headers.get('content-length'), '0');
  assert.equal((await emptyRes.arrayBuffer()).byteLength, 0);

  // A symlink resolving to a regular file is allowed.
  const link = path.join(root, 'linked.bin');
  await symlink(file, link);
  const linkRes = await download(server.baseUrl, link, session.cookie);
  assert.equal(linkRes.status, 200);
  assert.equal(sha256(Buffer.from(await linkRes.arrayBuffer())), sha256(data));

  const missing = await download(server.baseUrl, path.join(root, 'missing.txt'), session.cookie);
  assert.equal(missing.status, 404);
  assert.deepEqual(await missing.json(), { type: 'error', code: 'not-found', message: 'File not found.' });

  for (const [label, rawPath, pattern] of [
    ['relative', 'relative/file.txt', /absolute filesystem path or a file:\/\/ URI/],
    ['missing query', undefined, /path query parameter is required/],
    ['directory', dir, /directory, not a file/],
    ['non-regular', '/dev/null', /not a regular file/],
  ]) {
    const response = await download(server.baseUrl, rawPath, session.cookie);
    assert.equal(response.status, 400, label);
    const payload = await response.json();
    assert.equal(payload.code, 'bad-request', label);
    assert.match(payload.message, pattern, label);
  }

  const wrongMethod = await fetch(`${server.baseUrl}/agentlan/v1/download?path=${encodeURIComponent(file)}`, {
    method: 'POST',
    headers: { Cookie: session.cookie },
  });
  assert.equal(wrongMethod.status, 405);
  assert.equal(wrongMethod.headers.get('allow'), 'GET');
  assert.equal((await wrongMethod.json()).code, 'bad-request');

  // Logout revokes the session for subsequent download requests.
  const logout = await fetch(`${server.baseUrl}/agentlan/v1/logout`, {
    method: 'POST',
    headers: { Cookie: session.cookie },
  });
  assert.equal(logout.status, 200);
  const revoked = await download(server.baseUrl, file, session.cookie);
  assert.equal(revoked.status, 401);
  assert.equal((await revoked.json()).code, 'unauthorized');
});

test('download rejects unreadable files when the host account cannot read them', { skip: typeof process.getuid === 'function' && process.getuid() === 0 }, async (t) => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-download-unreadable-'));
  const file = path.join(root, 'private.txt');
  await writeFile(file, 'secret');
  await chmod(file, 0o000);
  t.after(async () => {
    await chmod(file, 0o600).catch(() => {});
    await rm(root, { recursive: true, force: true });
  });
  const server = await startTestServer();
  t.after(() => server.close());
  const session = await login(server.baseUrl, server.pin);
  const response = await download(server.baseUrl, file, session.cookie);
  assert.equal(response.status, 400);
  const payload = await response.json();
  assert.equal(payload.code, 'bad-request');
  assert.match(payload.message, /not readable by the host account/);
});

test('download capability gates the endpoint with not-supported', async (t) => {
  const root = await mkdtemp(path.join(os.tmpdir(), 'agentlan-download-disabled-'));
  const file = path.join(root, 'file.txt');
  await writeFile(file, 'ok');
  t.after(() => rm(root, { recursive: true, force: true }));
  const server = await startTestServer({ capabilities: { fileDownload: false } });
  t.after(() => server.close());
  const info = await (await fetch(`${server.baseUrl}/agentlan/v1/info`)).json();
  assert.equal(info.capabilities.fileDownload, false);
  assert.equal(info.endpoints.download, '/agentlan/v1/download');
  const session = await login(server.baseUrl, server.pin);
  const response = await download(server.baseUrl, file, session.cookie);
  assert.equal(response.status, 403);
  assert.deepEqual(await response.json(), {
    type: 'error',
    code: 'not-supported',
    message: 'Not supported yet: downloading host files.',
  });
  const unauth = await download(server.baseUrl, file);
  assert.equal(unauth.status, 401, 'authentication is checked before capability');
});
