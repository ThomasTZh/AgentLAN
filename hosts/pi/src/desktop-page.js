/**
 * Loopback-only desktop page and static assets for the Pi host.
 *
 * The page is a small single-page client that speaks the same AgentLAN
 * WebSocket protocol as the phone (`/desktop/app.js` + `/desktop/client.js`).
 * It also shows the pairing PIN, pairing URI and an inline SVG QR code. None
 * of this is exposed to non-loopback peers.
 */

import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { renderQrSvg } from './qr.js';

const WEB_DIR = fileURLToPath(new URL('../web/', import.meta.url));

const PAGE_CSP = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self'",
  "connect-src 'self' ws:",
  "img-src 'self' data:",
  "base-uri 'none'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ');

const LOOPBACK_DENIED_HTML = `<!doctype html>
<html lang="en">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>AgentLAN Pi host</title></head>
<body>
<main>
<h1>Loopback only</h1>
<p>This page is available only on the computer running the AgentLAN Pi host.</p>
<p>Open it from the host itself at <code>http://127.0.0.1:&lt;port&gt;/</code>.</p>
</main>
</body>
</html>
`;

const ASSETS = new Map([
  ['/desktop/app.js', { file: 'app.js', type: 'text/javascript; charset=utf-8' }],
  ['/desktop/client.js', { file: 'client.js', type: 'text/javascript; charset=utf-8' }],
  ['/desktop/app.css', { file: 'app.css', type: 'text/css; charset=utf-8' }],
]);

const PAGE_PATHS = new Set(['/', '/pairing', '/index.html']);

const cache = new Map();

function readWebFile(name) {
  if (cache.has(name)) return cache.get(name);
  let content;
  try {
    content = readFileSync(`${WEB_DIR}${name}`, 'utf8');
  } catch {
    content = null;
  }
  cache.set(name, content);
  return content;
}

/** Escape text for safe HTML insertion. */
export function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function replaceAll(template, key, value) {
  return template.split(`{{${key}}}`).join(value);
}

function pairingQrHtml(pairingUris) {
  if (pairingUris.length === 0) {
    return '<p class="note">Start the host on a private LAN address to generate a pairing QR code.</p>';
  }
  for (const uri of pairingUris) {
    try {
      return renderQrSvg(uri);
    } catch {
      // try the next URI, then a URI without the optional display name
    }
  }
  try {
    const withoutName = pairingUris[0].replace(/&name=[^&]*/, '');
    return renderQrSvg(withoutName);
  } catch {
    return '<p class="note">Pairing URI is too long for the QR encoder; use the URI above.</p>';
  }
}

/**
 * Render the loopback desktop/pairing page shown on the host computer.
 *
 * @param {{
 *   name: string,
 *   version: string,
 *   port: number,
 *   pin: string,
 *   addresses?: string[],
 *   pairingUris?: string[],
 * }} info
 */
export function renderPairingPage(info) {
  const template = readWebFile('page.html');
  if (template === null) throw new Error('Desktop page template is missing.');
  const name = escapeHtml(info.name ?? 'Pi host');
  const version = escapeHtml(info.version ?? '');
  const port = escapeHtml(info.port ?? '');
  const pin = escapeHtml(info.pin ?? '');
  const addresses = Array.isArray(info.addresses) ? info.addresses : [];
  const pairingUris = Array.isArray(info.pairingUris) ? info.pairingUris : [];
  const addressItems = addresses.length > 0
    ? addresses.map((address) => `<li><code>${escapeHtml(address)}:${port}</code></li>`).join('\n')
    : '<li>No private LAN address detected.</li>';
  const uriItems = pairingUris.length > 0
    ? pairingUris.map((uri) => `<li><code>${escapeHtml(uri)}</code></li>`).join('\n')
    : '<li>Start the host on a private LAN address to generate a pairing URI.</li>';
  let html = template;
  html = replaceAll(html, 'NAME', name);
  html = replaceAll(html, 'VERSION', version);
  html = replaceAll(html, 'PORT', port);
  html = replaceAll(html, 'PIN', pin);
  html = replaceAll(html, 'ADDRESSES_HTML', addressItems);
  html = replaceAll(html, 'PAIRING_URIS_HTML', uriItems);
  html = replaceAll(html, 'QR_HTML', pairingQrHtml(pairingUris));
  return html;
}

/** Alias used by newer callers. */
export const renderDesktopPage = renderPairingPage;

function assetFor(pathname) {
  const asset = ASSETS.get(pathname);
  if (!asset) return null;
  const content = readWebFile(asset.file);
  if (content === null) return null;
  return { ...asset, content };
}

/**
 * Handle the loopback-only desktop page and its static assets. Returns true
 * when the request was handled (including the non-loopback denial), false to
 * let the shared server answer 404.
 *
 * @param {{
 *   req: import('node:http').IncomingMessage,
 *   res: import('node:http').ServerResponse,
 *   url: URL,
 *   remoteAddress: string | undefined,
 *   isLoopback: (address: string | undefined) => boolean,
 *   buildInfo: () => object,
 * }} options
 */
export function handleDesktopPage({ req, res, url, remoteAddress, isLoopback, buildInfo }) {
  const isPage = PAGE_PATHS.has(url.pathname);
  const isAsset = ASSETS.has(url.pathname);
  if (!isPage && !isAsset) return false;
  if (!isLoopback(remoteAddress)) {
    sendHtml(res, 403, LOOPBACK_DENIED_HTML);
    return true;
  }
  if (req.method !== 'GET') {
    sendHtml(res, 405, '<!doctype html><html><body><h1>Use GET</h1></body></html>', { Allow: 'GET' });
    return true;
  }
  if (isAsset) {
    const asset = assetFor(url.pathname);
    if (asset === null) {
      sendHtml(res, 404, '<!doctype html><html><body><h1>Not found</h1></body></html>');
      return true;
    }
    sendAsset(res, 200, asset.content, asset.type);
    return true;
  }
  sendHtml(res, 200, renderPairingPage(buildInfo()));
  return true;
}

/** Send an HTML response with no-store and conservative security headers. */
export function sendHtml(res, status, html, extraHeaders = {}) {
  const body = Buffer.from(html, 'utf8');
  res.statusCode = status;
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Content-Length', String(body.length));
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Content-Security-Policy', PAGE_CSP);
  for (const [name, value] of Object.entries(extraHeaders)) res.setHeader(name, value);
  res.end(body);
}

/** Send a static asset response (loopback-only page JS/CSS). */
export function sendAsset(res, status, content, contentType, extraHeaders = {}) {
  const body = Buffer.from(content, 'utf8');
  res.statusCode = status;
  res.setHeader('Content-Type', contentType);
  res.setHeader('Content-Length', String(body.length));
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Content-Security-Policy', "default-src 'none'");
  for (const [name, value] of Object.entries(extraHeaders)) res.setHeader(name, value);
  res.end(body);
}
