/**
 * Pairing URI used by pairing pages and QR codes:
 *
 *   agentlan://pair?v=1&host=192.168.0.15&port=3083&pin=123456&harness=dsh&name=Desk%20DSH
 *
 * The URI carries everything a client needs to create a connection without
 * discovery. `host` may be an IPv4 address, an IPv6 address (in brackets) or a
 * LAN hostname; a client still applies its own private-LAN address policy.
 */

import { KNOWN_HARNESSES, PAIRING_URI_SCHEME, PAIRING_URI_VERSION } from './protocol.js';

const PIN_PATTERN = /^\d{6}$/;
const HARNESS_PATTERN = /^[a-z0-9][a-z0-9-]{0,31}$/;
const HOST_PATTERN = /^[A-Za-z0-9._:[\]-]{1,253}$/;

function assertPort(port) {
  if (!Number.isInteger(port) || port < 1 || port > 65535) {
    throw new TypeError('pairing port must be an integer between 1 and 65535');
  }
  return port;
}

function assertPin(pin) {
  if (typeof pin !== 'string' || !PIN_PATTERN.test(pin)) {
    throw new TypeError('pairing pin must be a six-digit string');
  }
  return pin;
}

function assertHarness(harness) {
  if (typeof harness !== 'string' || !HARNESS_PATTERN.test(harness)) {
    throw new TypeError('pairing harness must be a lowercase harness identifier');
  }
  return harness;
}

function assertHost(host) {
  if (typeof host !== 'string' || !HOST_PATTERN.test(host)) {
    throw new TypeError('pairing host must be a LAN IPv4, IPv6 or hostname');
  }
  return host;
}

/**
 * Format a pairing URI. Unknown harness identifiers are allowed on the wire so
 * a client can show a clear "not supported yet" message after pairing.
 *
 * @param {{ host: string, port: number, pin: string, harness: string, name?: string }} info
 */
export function formatPairingUri(info) {
  if (info === null || typeof info !== 'object') throw new TypeError('pairing info must be an object');
  const host = assertHost(info.host);
  const port = assertPort(info.port);
  const pin = assertPin(info.pin);
  const harness = assertHarness(info.harness);
  const params = new URLSearchParams();
  params.set('v', String(PAIRING_URI_VERSION));
  params.set('host', host);
  params.set('port', String(port));
  params.set('pin', pin);
  params.set('harness', harness);
  if (typeof info.name === 'string' && info.name.trim().length > 0) {
    params.set('name', info.name.trim().slice(0, 128));
  }
  return `${PAIRING_URI_SCHEME}://pair?${params.toString()}`;
}

/**
 * Parse and validate a pairing URI.
 *
 * @param {string} uri
 * @returns {{ host: string, port: number, pin: string, harness: string, name?: string, knownHarness: boolean }}
 */
export function parsePairingUri(uri) {
  if (typeof uri !== 'string') throw new TypeError('pairing URI must be a string');
  const trimmed = uri.trim();
  const prefix = `${PAIRING_URI_SCHEME}://pair?`;
  if (!trimmed.toLowerCase().startsWith(prefix)) {
    throw new TypeError('pairing URI must start with agentlan://pair?');
  }
  const params = new URLSearchParams(trimmed.slice(prefix.length));
  const version = params.get('v');
  if (version !== String(PAIRING_URI_VERSION)) {
    throw new TypeError(`unsupported pairing URI version: ${version ?? '(missing)'}`);
  }
  const host = assertHost(params.get('host') ?? '');
  const portText = params.get('port') ?? '';
  if (!/^\d{1,5}$/.test(portText)) throw new TypeError('pairing port must be numeric');
  const port = assertPort(Number(portText));
  const pin = assertPin(params.get('pin') ?? '');
  const harness = assertHarness(params.get('harness') ?? '');
  const result = { host, port, pin, harness, knownHarness: KNOWN_HARNESSES.includes(harness) };
  const name = params.get('name');
  if (typeof name === 'string' && name.trim().length > 0) result.name = name.trim().slice(0, 128);
  return result;
}
