import test from 'node:test';
import assert from 'node:assert/strict';
import { startTestPiHost, TEST_PIN } from '../test-support/pi-harness.js';
import { handleDesktopPage, renderPairingPage } from '../src/desktop-page.js';

function makeResponse() {
  const headers = new Map();
  return {
    statusCode: 0,
    headers,
    body: '',
    setHeader(name, value) { headers.set(name.toLowerCase(), value); },
    end(chunk) { this.body = Buffer.isBuffer(chunk) ? chunk.toString('utf8') : String(chunk ?? ''); },
  };
}

const SAMPLE_INFO = Object.freeze({
  name: 'Test Pi',
  version: '0.1.0',
  port: 7691,
  pin: TEST_PIN,
  addresses: ['192.168.1.9'],
  pairingUris: ['agentlan://pair?v=1&host=192.168.1.9&port=7691&pin=123456&harness=pi&name=Test%20Pi'],
});

test('the loopback page renders the desktop client shell, pairing info and QR code', async () => {
  const t = await startTestPiHost();
  try {
    const page = await t.http('/');
    assert.equal(page.status, 200);
    assert.match(page.headers.get('content-type'), /text\/html/);
    assert.equal(page.headers.get('cache-control'), 'no-store');
    assert.equal(page.headers.get('x-content-type-options'), 'nosniff');
    const csp = page.headers.get('content-security-policy');
    assert.match(csp, /default-src 'self'/);
    assert.match(csp, /script-src 'self'/);
    assert.match(csp, /style-src 'self'/);
    assert.match(csp, /connect-src 'self' ws:/);
    assert.equal(csp.includes('unsafe-inline'), false);

    for (const id of [
      'session-list', 'new-chat-button', 'session-search', 'transcript', 'prompt-input',
      'send-button', 'stop-button', 'model-select', 'thinking-select', 'interaction-layer',
      'new-chat-layer', 'pairing-pin', 'pairing-qr', 'connection-status',
    ]) {
      assert.ok(page.text.includes(`id="${id}"`), `page should contain #${id}`);
    }
    assert.ok(page.text.includes('data-pin="123456"'));
    assert.ok(page.text.includes('data-harness="pi"'));
    assert.ok(page.text.includes(`data-name="Test Pi"`));
    assert.ok(page.text.includes(`data-port="${t.host.port}"`));
    assert.ok(page.text.includes('agentlan://pair?'));
    assert.ok(page.text.includes('harness=pi'));
    assert.ok(page.text.includes('<svg class="qr"'));
    assert.ok(page.text.includes('aria-label="Pairing QR code"'));
    assert.ok(page.text.includes('/desktop/app.js'));
    assert.ok(page.text.includes('/desktop/app.css'));
    assert.ok(page.text.includes('not live-followed'));
    // No inline executable script: CSP allows only same-origin assets.
    assert.equal(/<script(?![^>]*\bsrc=)/i.test(page.text), false);
    assert.ok(page.text.includes('<script type="module" src="/desktop/app.js"></script>'));

    const pairing = await t.http('/pairing');
    assert.equal(pairing.status, 200);
    assert.ok(pairing.text.includes('id="pairing-pin"'));
    assert.ok(pairing.text.includes(TEST_PIN));
    const index = await t.http('/index.html');
    assert.equal(index.status, 200);
    assert.equal(index.text, page.text);
  } finally {
    await t.cleanup();
  }
});

test('desktop static assets are loopback-only, same-origin and speak the AgentLAN protocol', async () => {
  const t = await startTestPiHost();
  try {
    const assets = [
      ['/desktop/app.js', /javascript/],
      ['/desktop/client.js', /javascript/],
      ['/desktop/app.css', /text\/css/],
    ];
    for (const [pathname, type] of assets) {
      const response = await t.http(pathname);
      assert.equal(response.status, 200, pathname);
      assert.match(response.headers.get('content-type'), type);
      assert.equal(response.headers.get('cache-control'), 'no-store');
      assert.equal(response.headers.get('x-content-type-options'), 'nosniff');
      assert.equal(response.headers.get('content-security-policy'), "default-src 'none'");
      assert.ok(response.text.length > 100);
    }
    const app = (await t.http('/desktop/app.js')).text;
    const client = (await t.http('/desktop/client.js')).text;
    const css = (await t.http('/desktop/app.css')).text;
    for (const endpoint of ['/agentlan/v1/login', '/agentlan/v1/ws']) {
      assert.ok(app.includes(endpoint), `app.js references ${endpoint}`);
    }
    for (const command of [
      'sessions.list', 'sessions.search', 'sessions.create', 'sessions.open',
      'session.prompt', 'session.stop', 'session.setModel', 'session.setThinking',
      'workspace.list', 'workspace.browse', 'interactions.answer',
    ]) {
      assert.ok(client.includes(command), `client.js sends ${command}`);
    }
    for (const eventType of ['hello', 'transcript', 'assistant', 'thinking', 'tool', 'delivery', 'run', 'interaction', 'session', 'error']) {
      assert.ok(client.includes(`'${eventType}'`), `client.js handles ${eventType}`);
    }
    for (const kind of ['confirm', 'choice', 'text', 'editor', 'questions']) {
      assert.ok(app.includes(`'${kind}'`), `app.js renders ${kind} interactions`);
    }
    assert.ok(app.includes('workspaceList'));
    assert.ok(app.includes('workspaceBrowse'));
    assert.ok(app.includes('pairingPin'));
    assert.ok(css.includes('prefers-color-scheme: dark'));
    assert.ok(css.includes('#000000'));

    const missing = await t.http('/desktop/missing.js');
    assert.equal(missing.status, 404);
  } finally {
    await t.cleanup();
  }
});

test('desktop sidebar gives chat rows their own scroll area so pairing cannot overlap them', async () => {
  const t = await startTestPiHost();
  try {
    const css = (await t.http('/desktop/app.css')).text;
    const navRule = /\.session-nav\s*\{([^}]*)\}/.exec(css)?.[1] ?? '';
    assert.match(navRule, /flex:\s*1 1 auto/);
    assert.match(navRule, /min-height:\s*160px/);
    assert.match(navRule, /overflow-y:\s*auto/);
    assert.match(navRule, /overscroll-behavior:\s*contain/);
    // Fixed sidebar blocks must not shrink while the chat list consumes the
    // remaining height; otherwise the list overflows over the pairing panel.
    assert.match(
      css,
      /\.sidebar-actions,\s*\.search-row,\s*\.pairing,\s*\.sidebar-footer\s*\{[^}]*flex:\s*0 0 auto/,
    );
    // Narrow windows keep enough sidebar height for the QR while the list
    // still owns its own scroll region.
    assert.match(
      css,
      /@media \(max-width: 860px\)[\s\S]*?\.sidebar\s*\{[^}]*max-height:\s*min\(62vh, 520px\)/,
    );
  } finally {
    await t.cleanup();
  }
});

test('desktop page and assets deny non-loopback peers without leaking the PIN or JavaScript', () => {
  const req = { method: 'GET' };
  const isLoopback = (address) => address === '127.0.0.1';
  for (const pathname of ['/', '/pairing', '/desktop/app.js', '/desktop/client.js', '/desktop/app.css']) {
    const res = makeResponse();
    const handled = handleDesktopPage({
      req,
      res,
      url: new URL(`http://agentlan.local${pathname}`),
      remoteAddress: '192.168.1.50',
      isLoopback,
      buildInfo: () => SAMPLE_INFO,
    });
    assert.equal(handled, true, pathname);
    assert.equal(res.statusCode, 403, pathname);
    assert.equal(res.body.includes(TEST_PIN), false, `${pathname} must not leak PIN`);
    assert.equal(res.body.includes('isMainThread'), false);
    assert.match(res.body, /Loopback only/);
  }

  const assetRes = makeResponse();
  assert.equal(handleDesktopPage({
    req,
    res: assetRes,
    url: new URL('http://agentlan.local/desktop/app.css'),
    remoteAddress: '127.0.0.1',
    isLoopback,
    buildInfo: () => SAMPLE_INFO,
  }), true);
  assert.equal(assetRes.statusCode, 200);
  assert.match(assetRes.headers.get('content-type'), /text\/css/);

  const postRes = makeResponse();
  assert.equal(handleDesktopPage({
    req: { method: 'POST' },
    res: postRes,
    url: new URL('http://agentlan.local/'),
    remoteAddress: '127.0.0.1',
    isLoopback,
    buildInfo: () => SAMPLE_INFO,
  }), true);
  assert.equal(postRes.statusCode, 405);
  assert.equal(postRes.headers.get('allow'), 'GET');

  const unknownRes = makeResponse();
  assert.equal(handleDesktopPage({
    req,
    res: unknownRes,
    url: new URL('http://agentlan.local/not-a-page'),
    remoteAddress: '127.0.0.1',
    isLoopback,
    buildInfo: () => SAMPLE_INFO,
  }), false);
});

test('renderPairingPage escapes pairing data and handles very long pairing URIs', () => {
  const hostile = renderPairingPage({
    name: '<script>alert(1)</script>',
    version: '0.1.0"',
    port: 7691,
    pin: '123456',
    addresses: ['192.168.1.9<script>'],
    pairingUris: ['agentlan://pair?v=1&host=192.168.1.9&port=7691&pin=123456&harness=pi&name=<b>x</b>'],
  });
  assert.equal(hostile.includes('<script>alert(1)</script>'), false);
  assert.ok(hostile.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
  assert.ok(hostile.includes('192.168.1.9&lt;script&gt;:7691'));
  assert.ok(hostile.includes('<svg class="qr"'));

  const longPage = renderPairingPage({
    name: 'Pi',
    version: '0.1.0',
    port: 7691,
    pin: '123456',
    addresses: [],
    pairingUris: [`agentlan://pair?v=1&host=192.168.1.9&port=7691&pin=123456&harness=pi&name=${'a'.repeat(240)}`],
  });
  assert.ok(longPage.includes('<svg class="qr"'), 'drops the optional name to fit the QR encoder');
  assert.ok(longPage.includes('a'.repeat(40)));

  const tooLong = renderPairingPage({
    name: 'Pi',
    version: '0.1.0',
    port: 7691,
    pin: '123456',
    addresses: [],
    pairingUris: [`agentlan://pair?${'x'.repeat(400)}`],
  });
  assert.equal(tooLong.includes('<svg class="qr"'), false);
  assert.match(tooLong, /too long for the QR encoder/);
  assert.ok(tooLong.includes('x'.repeat(40)));
});
