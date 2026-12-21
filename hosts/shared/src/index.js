/**
 * AgentLAN shared host package public API.
 *
 * Hosts/dsh and hosts/pi import from here (relative path or package name) and
 * implement the adapter hooks described in README.md and
 * docs/host-protocol.md.
 */

export * from './protocol.js';
export * from './models.js';
export * from './interactions.js';
export * from './auth.js';
export * from './network.js';
export * from './pairing.js';
export * from './logger.js';
export * from './upload.js';
export * from './download.js';
export * from './workspace.js';
export * from './mdns.js';
export * from './websocket.js';
export { HostServer, createHostServer } from './server.js';
