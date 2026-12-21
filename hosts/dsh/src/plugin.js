/**
 * Cordis plugin entry for the AgentLAN DSH host.
 *
 * Loaded by DSH from the web profile (see cordis.patch.yml). It builds the
 * real DSH host-services binding and starts the AgentLAN listener inside the
 * `dsh web` process. The plugin does not start, stop or restart DSH itself.
 */

import { createLogger, isPlainObject } from '../../shared/src/index.js';
import { resolveDshConfig } from './config.js';
import { createCordisServices } from './cordis-services.js';
import { createDshHost } from './host.js';

export const name = 'agentlan-dsh-host';

/** DSH services that must exist before the plugin starts (all mounted by the web profile). */
export const inject = ['sessionController', 'workspaceRegistry', 'agents'];

/**
 * Process-wide marker for the console pairing banner.
 *
 * DSH re-applies a plugin row on a live profile reload (for example after a
 * config-editor write or a host update). The helper host restarts on each
 * apply, but the launch banner must be printed only once per DSH process.
 * A process-global symbol also survives an HMR re-import of this module.
 */
export const PAIRING_BANNER_PRINTED = Symbol.for('agentlan.dsh-host.pairing-banner-printed');

function printPairingBannerOnce(text) {
  if (globalThis[PAIRING_BANNER_PRINTED] === true) return;
  try {
    process.stdout.write(String(text));
    globalThis[PAIRING_BANNER_PRINTED] = true;
  } catch {
    // Console pairing output must never break host startup.
  }
}

/**
 * Start the plugin and return the host state. Used by `apply` and by tests.
 * Cordis plugin callbacks must not return a promise that resolves to a
 * non-function object, so `apply` ignores this promise.
 *
 * @param {object} ctx DSH Cordis context
 * @param {object} [rawConfig] plugin row config from the DSH profile
 * @returns {Promise<object>} resolves to the started host state
 */
export function startDshPlugin(ctx, rawConfig = {}) {
  const config = isPlainObject(rawConfig) ? rawConfig : {};
  const resolved = resolveDshConfig(config);
  const secrets = { values: [] };
  let dshLogger = null;
  try {
    dshLogger = typeof ctx.logger === 'function' ? ctx.logger('agentlan-dsh') : null;
  } catch {
    dshLogger = null;
  }
  const sink = (line) => {
    try {
      if (dshLogger && typeof dshLogger.info === 'function') {
        dshLogger.info(line);
        return;
      }
    } catch {
      // fall through to the console
    }
    try {
      console.log(line);
    } catch {
      // ignore console failures
    }
  };
  const log = createLogger({
    name: 'agentlan:dsh',
    level: resolved.logLevel,
    sink,
    secrets: () => secrets.values,
  });

  let disposed = false;
  const start = async () => {
    const services = createCordisServices(ctx, {
      uploadsDir: resolved.uploadsDir,
      logger: log,
      roots: resolved.roots,
      home: resolved.home,
    });
    const hostState = await createDshHost({
      services,
      config,
      env: process.env,
      deps: { logger: log, print: printPairingBannerOnce },
    });
    if (disposed) {
      await hostState.stop();
      return hostState;
    }
    try {
      secrets.values = [hostState.host.auth.getPin()];
    } catch {
      // PIN secrets are best-effort log redaction.
    }
    log.info('listening', { port: hostState.host.port, name: hostState.host.name, harness: 'dsh' });
    return hostState;
  };

  const reportStartFailure = (error) => {
    const message = error?.message ?? String(error);
    try {
      log.warn('agentlan DSH host failed to start', { message });
    } catch {
      // logging must not mask the original failure
    }
    // DSH's runtime logger can have no exporter after boot, so make a failed
    // helper activation visible in the DSH launcher log. The message is a host
    // error (never the PIN or a prompt).
    try {
      console.error(`agentlan-dsh: host failed to start: ${message}`);
    } catch {
      // ignore console failures
    }
  };

  let ready;
  if (typeof ctx.effect === 'function') {
    ctx.effect(
      () => {
        ready = start();
        ready.catch(reportStartFailure);
        return async () => {
          disposed = true;
          try {
            const state = await ready;
            await state?.stop?.();
          } catch {
            // startup already reported its failure
          }
        };
      },
      'agentlan-dsh-host',
    );
  } else {
    ready = start();
    ready.catch(reportStartFailure);
  }
  return ready;
}

/**
 * Cordis plugin entrypoint. Registers the startup effect and returns nothing
 * (`apply` must not return the host-state promise).
 */
export function apply(ctx, rawConfig = {}) {
  try {
    const ready = startDshPlugin(ctx, rawConfig);
    // Startup failures are logged inside startDshPlugin; keep the rejection observed.
    ready.catch(() => {});
  } catch (error) {
    // Even a synchronous configuration error (for example an invalid port in
    // the plugin row) must not escape into DSH's plugin activation and prevent
    // DSH from starting. Report it the same way as an asynchronous start error.
    try {
      console.error(`agentlan-dsh: host failed to start: ${error?.message ?? String(error)}`);
    } catch {
      // ignore console failures
    }
  }
}
