/**
 * Private-LAN peer guard.
 *
 * AgentLAN is LAN-only. Hosts accept TCP peers only when the remote address is
 * a private LAN address: RFC 1918 IPv4, IPv4 link-local, IPv6 ULA or IPv6
 * link-local. Loopback is accepted for the desktop client, the loopback
 * pairing page and tests, but can be disabled.
 *
 * Public addresses, carrier-grade NAT (100.64.0.0/10, used by Tailscale and
 * similar overlays) and anything unparseable are rejected.
 */

/** Strip IPv4-mapped IPv6 prefixes, zone identifiers and brackets. */
export function normalizeIp(address) {
  if (typeof address !== 'string') return null;
  let value = address.trim();
  if (value.startsWith('[') && value.endsWith(']')) value = value.slice(1, -1);
  const zone = value.indexOf('%');
  if (zone !== -1) value = value.slice(0, zone);
  if (value.toLowerCase().startsWith('::ffff:')) {
    const mapped = value.slice(7);
    if (isIPv4(mapped)) return mapped;
  }
  return value;
}

/** True for dotted-quad IPv4 strings with each octet 0-255 (no leading zeros). */
export function isIPv4(address) {
  if (typeof address !== 'string') return false;
  const parts = address.split('.');
  if (parts.length !== 4) return false;
  for (const part of parts) {
    if (!/^(0|[1-9]\d{0,2})$/.test(part)) return false;
    if (Number(part) > 255) return false;
  }
  return true;
}

function ipv4ToInt(address) {
  return address.split('.').reduce((acc, part) => ((acc << 8) | Number(part)) >>> 0, 0);
}

function inIpv4Cidr(address, base, prefixLength) {
  const mask = prefixLength === 0 ? 0 : (~0 << (32 - prefixLength)) >>> 0;
  return (ipv4ToInt(address) & mask) === (ipv4ToInt(base) & mask);
}

/** True for 127.0.0.1-127.255.255.254 and ::1. */
export function isLoopback(address) {
  const ip = normalizeIp(address);
  if (ip === null) return false;
  if (isIPv4(ip)) return inIpv4Cidr(ip, '127.0.0.0', 8);
  return ip === '::1' || ip === '0:0:0:0:0:0:0:1';
}

/** True for RFC 1918 and IPv4 link-local addresses (loopback excluded). */
export function isPrivateIPv4(address) {
  if (!isIPv4(address)) return false;
  return (
    inIpv4Cidr(address, '10.0.0.0', 8) ||
    inIpv4Cidr(address, '172.16.0.0', 12) ||
    inIpv4Cidr(address, '192.168.0.0', 16) ||
    inIpv4Cidr(address, '169.254.0.0', 16)
  );
}

function parseIpv6Hextets(address) {
  // Returns the first hextet as an integer for prefix checks, or null.
  const value = address.toLowerCase();
  if (!value.includes(':')) return null;
  const first = value.split(':')[0];
  if (first === '') return 0; // "::" forms
  if (!/^[0-9a-f]{1,4}$/.test(first)) return null;
  return Number.parseInt(first, 16);
}

/**
 * True when the address is a private LAN address.
 * Loopback counts as private only when allowLoopback is true.
 */
export function isPrivateIp(address, { allowLoopback = true } = {}) {
  const ip = normalizeIp(address);
  if (ip === null) return false;
  if (isIPv4(ip)) {
    if (isLoopback(ip)) return allowLoopback;
    return isPrivateIPv4(ip);
  }
  // IPv6
  const value = ip.toLowerCase();
  if (value === '::1' || value === '0:0:0:0:0:0:0:1') return allowLoopback;
  const first = parseIpv6Hextets(value);
  if (first === null) return false;
  // fc00::/7 unique local addresses
  if ((first & 0xfe00) === 0xfc00) return true;
  // fe80::/10 link-local
  if ((first & 0xffc0) === 0xfe80) return true;
  return false;
}

/**
 * Create a peer guard function for HTTP requests and WebSocket upgrades.
 *
 * @param {{ allowLoopback?: boolean, allow?: (ip: string) => boolean }} [options]
 * @returns {(remoteAddress: string | undefined | null) => boolean}
 */
export function createPeerGuard({ allowLoopback = true, allow } = {}) {
  return (remoteAddress) => {
    const ip = normalizeIp(remoteAddress);
    if (ip === null) return false;
    if (typeof allow === 'function') {
      try {
        if (allow(ip) === true) return true;
      } catch {
        // A failing custom rule falls back to the default private-LAN rule.
      }
    }
    return isPrivateIp(ip, { allowLoopback });
  };
}
