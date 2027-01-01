/**
 * AgentLAN DSH host package.
 *
 * The module is both a DSH plugin entry (`name`, `inject`, `apply`) and the
 * library surface used by hosts/dsh tests and by the documentation:
 * config resolution, the DSH services seam, transcript normalization, the
 * adapter and the loopback pairing page.
 */

export { apply, inject, name, startDshPlugin } from './plugin.js';
export * from './config.js';
export * from './autocomplete.js';
export * from './sandbox.js';
export * from './agent-updates.js';
export * from './transcript.js';
export * from './team-state.js';
export * from './tool-results.js';
export * from './adapter.js';
export * from './pairing.js';
export * from './cordis-services.js';
export * from './host.js';
