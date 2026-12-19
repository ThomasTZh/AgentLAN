/**
 * Loopback pairing page and console pairing information for the DSH helper.
 *
 * The pairing page is served by the AgentLAN host on the same port as the
 * protocol (default 3083) at `/pair`, but only to loopback peers: a phone on
 * the LAN cannot read the PIN from it. Console output prints the same pairing
 * fields so the PIN and pairing URI (the QR payload) can be read on the
 * computer. These are intentional user-facing pairing outputs, separate from
 * the redacted logs.
 */

import { MDNS_SERVICE_NAME, formatPairingUri, isLoopback } from '../../shared/src/index.js';

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

/**
 * Build pairing information from the host state.
 *
 * @param {{ name: string, harness?: string, port: number, pin: string, addresses?: string[], pinFile?: string, mdns?: boolean }} input
 */
export function createPairingInfo({ name, harness = 'dsh', port, pin, addresses = [], pinFile, mdns = true }) {
  if (typeof port !== 'number' || !Number.isInteger(port) || port < 1 || port > 65535) {
    throw new TypeError('pairing info needs a port between 1 and 65535');
  }
  const usableAddresses = [];
  for (const address of Array.isArray(addresses) ? addresses : []) {
    if (typeof address !== 'string' || address.length === 0) continue;
    if (usableAddresses.includes(address)) continue;
    usableAddresses.push(address);
  }
  const uris = usableAddresses.map((host) => ({
    host,
    uri: formatPairingUri({ host, port, pin, harness, name }),
  }));
  return {
    name: typeof name === 'string' ? name : '',
    harness,
    protocol: 1,
    port,
    pin,
    pinFile: typeof pinFile === 'string' ? pinFile : undefined,
    addresses: usableAddresses,
    uris,
    primaryUri: uris[0]?.uri,
    mdns: mdns
      ? {
          service: MDNS_SERVICE_NAME,
          txt: { version: '1', harness, name: typeof name === 'string' ? name : '' },
        }
      : null,
    qrFields: usableAddresses.map((host) => ({
      uri: formatPairingUri({ host, port, pin, harness, name }),
      host,
      port,
      pin,
      harness,
      name,
    })),
  };
}

/** Render the loopback pairing page HTML. */
export function renderPairingHtml(info) {
  const pin = escapeHtml(info.pin);
  const name = escapeHtml(info.name);
  const harness = escapeHtml(info.harness);
  const endpointRows = info.addresses.length > 0
    ? info.addresses
        .map(
          (address) =>
            `<tr><td>${escapeHtml(address)}</td><td>${escapeHtml(info.port)}</td></tr>`,
        )
        .join('\n')
    : `<tr><td colspan="2">No private LAN address detected. Use this computer's LAN address.</td></tr>`;
  const uriBlocks = info.uris.length > 0
    ? info.uris
        .map(
          ({ host, uri }) =>
            `<p class="label">${escapeHtml(host)}</p>\n<pre data-pairing-uri="${escapeHtml(uri)}">${escapeHtml(uri)}</pre>`,
        )
        .join('\n')
    : '<p>No private LAN address detected; pairing URI is unavailable.</p>';
  const fields = info.addresses.length > 0
    ? `<dl>
<dt>host</dt><dd>${escapeHtml(info.addresses[0])}</dd>
<dt>port</dt><dd>${escapeHtml(info.port)}</dd>
<dt>pin</dt><dd>${pin}</dd>
<dt>harness</dt><dd>${harness}</dd>
<dt>name</dt><dd>${name}</dd>
</dl>`
    : '';
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>AgentLAN pairing - ${name}</title>
<style>
:root { color-scheme: light dark; }
body { margin: 0; font-family: system-ui, sans-serif; background: #c8e3ce; color: #10321f; }
main { max-width: 42rem; margin: 0 auto; padding: 2rem 1.25rem 3rem; }
h1 { font-size: 1.4rem; margin: 0 0 0.25rem; color: #0f5132; }
h2 { font-size: 1rem; margin: 1.5rem 0 0.5rem; color: #0f5132; }
.pin { font-size: 1.6rem; font-weight: 700; letter-spacing: 0.12em; margin: 1rem 0; }
pre { background: rgba(255,255,255,0.65); padding: 0.6rem 0.75rem; border-radius: 6px; overflow-wrap: anywhere; white-space: pre-wrap; }
dl { display: grid; grid-template-columns: auto 1fr; gap: 0.2rem 0.75rem; }
dt { font-weight: 600; }
dd { margin: 0; overflow-wrap: anywhere; }
table { border-collapse: collapse; margin: 0.5rem 0; }
td, th { text-align: left; padding: 0.2rem 0.6rem 0.2rem 0; }
.note { margin-top: 1.5rem; font-size: 0.9rem; }
@media (prefers-color-scheme: dark) {
  body { background: #000; color: #d9f2e2; }
  h1, h2 { color: #7fd6a4; }
  pre { background: #0b1a12; }
}
</style>
</head>
<body>
<main data-pin="${pin}" data-port="${escapeHtml(info.port)}" data-harness="${harness}" data-name="${name}">
<h1>AgentLAN pairing</h1>
<p>${name} &middot; harness <code>${harness}</code> &middot; protocol v1</p>
<p class="pin" id="pin">${pin}</p>
<h2>Connection</h2>
<table>
<thead><tr><th>LAN address</th><th>Port</th></tr></thead>
<tbody>
${endpointRows}
</tbody>
</table>
<h2>Pairing URI (QR payload)</h2>
${uriBlocks}
${fields ? `<h2>QR fields</h2>\n${fields}` : ''}
<h2>Add this host in AgentLAN</h2>
<p>On the phone, add a connection with the address, port and PIN above, scan a QR made from the pairing URI where offered, or pick the host from Wi-Fi discovery.</p>
<p class="note">This page is served only to this computer (loopback). It shows the host PIN; do not share it or expose this port to other networks.</p>
</main>
</body>
</html>
`;
}

/** Render the console pairing block printed when the helper starts. */
export function renderConsolePairing(info) {
  const lines = [];
  lines.push(`AgentLAN DSH host: ${info.name} (harness ${info.harness}, protocol v1)`);
  if (info.addresses.length > 0) {
    for (const address of info.addresses) {
      lines.push(`  Address: ${address}:${info.port}`);
    }
  } else {
    lines.push(`  Address: <no private LAN address detected>:${info.port}`);
  }
  lines.push(`  PIN: ${info.pin}${info.pinFile ? ` (stored in ${info.pinFile})` : ''}`);
  if (info.mdns) {
    lines.push(`  mDNS: ${info.mdns.service} TXT version=1 harness=${info.harness} name=${info.name}`);
  }
  for (const { uri } of info.uris) lines.push(`  Pairing URI (QR payload): ${uri}`);
  lines.push(`  Pairing page (this computer only): http://127.0.0.1:${info.port}/pair`);
  for (const fields of info.qrFields) {
    lines.push(`  QR fields: host=${fields.host} port=${fields.port} pin=${fields.pin} harness=${fields.harness} name=${fields.name}`);
  }
  return `${lines.join('\n')}\n`;
}

function send(res, status, contentType, body, extraHeaders = {}) {
  if (res.writableEnded || res.destroyed) return;
  const payload = Buffer.from(body, 'utf8');
  res.statusCode = status;
  res.setHeader('Content-Type', contentType);
  res.setHeader('Content-Length', String(payload.length));
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  for (const [name, value] of Object.entries(extraHeaders)) res.setHeader(name, value);
  res.end(payload);
}

/**
 * Create the HTTP handler for the loopback pairing page.
 *
 * @param {{ getInfo: () => object | null, isLoopbackPeer?: (address: string | undefined) => boolean }} options
 * @returns {(req: import('node:http').IncomingMessage, res: import('node:http').ServerResponse, url: URL, ctx: { remoteAddress?: string }) => boolean}
 */
export function createPairingHttpHandler({ getInfo, isLoopbackPeer = isLoopback } = {}) {
  if (typeof getInfo !== 'function') throw new TypeError('pairing handler needs getInfo');
  return (req, res, url, ctx) => {
    if (!url || (url.pathname !== '/pair' && url.pathname !== '/pair/')) return false;
    const remote = ctx?.remoteAddress ?? req.socket?.remoteAddress;
    if (!isLoopbackPeer(remote)) {
      send(res, 403, 'text/plain; charset=utf-8', 'AgentLAN pairing is available only on this computer.\n', {
        Connection: 'close',
      });
      return true;
    }
    if (req.method !== 'GET') {
      send(res, 405, 'text/plain; charset=utf-8', 'Use GET for the pairing page.\n', { Allow: 'GET' });
      return true;
    }
    let info;
    try {
      info = getInfo();
    } catch {
      info = null;
    }
    if (!info) {
      send(res, 503, 'text/plain; charset=utf-8', 'AgentLAN pairing information is not available yet.\n');
      return true;
    }
    send(res, 200, 'text/html; charset=utf-8', renderPairingHtml(info), {
      'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'",
      'Referrer-Policy': 'no-referrer',
    });
    return true;
  };
}
