/**
 * Compose the DSH helper: adapter + shared AgentLAN host server + loopback
 * pairing page + console pairing output.
 */

import { createHostServer, createLogger, detectLanAddresses } from '../../shared/src/index.js';
import { DSH_HARNESS, resolveDshConfig } from './config.js';
import { createDshAdapter } from './adapter.js';
import { createPairingHttpHandler, createPairingInfo, renderConsolePairing } from './pairing.js';

/** Upper bound for stopping the shared host server during plugin unload. */
const HOST_STOP_TIMEOUT_MS = 3000;

/**
 * Stop the shared host server without letting plugin unload hang forever.
 * DSH's HMR awaits plugin disposal, so a host stop that waits on a transport
 * (for example an upgraded WebSocket socket whose client vanished) would wedge
 * the whole reload queue. Wait a bounded time, then force-close whatever
 * transport remains and return.
 */
async function stopHostServer(server, timeoutMs, log) {
  let timer;
  let timedOut = false;
  try {
    await Promise.race([
      server.stop(),
      new Promise((resolve) => {
        timer = setTimeout(() => {
          timedOut = true;
          resolve();
        }, timeoutMs);
        timer.unref?.();
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
  if (timedOut) {
    try {
      log.warn('AgentLAN DSH host stop timed out; force-closing remaining transport', { timeoutMs });
    } catch {
      // logging must not block unload
    }
  }
  // Idempotent cleanup; a completed stop has already cleared these.
  for (const connection of [...(server.connections ?? [])]) {
    try {
      connection?.ws?.destroy?.();
    } catch {
      // already gone
    }
  }
  for (const socket of [...(server.upgradedSockets ?? [])]) {
    try {
      socket?.destroy?.();
    } catch {
      // already gone
    }
  }
  try {
    server.httpServer?.closeAllConnections?.();
  } catch {
    // ignore
  }
  try {
    server.httpServer?.close?.();
  } catch {
    // ignore
  }
  try {
    server.mdns?.close?.();
  } catch {
    // ignore
  }
}

/**
 * Start the AgentLAN DSH host over a `DshServices` implementation.
 *
 * @param {{
 *   services: object,
 *   config?: object,
 *   env?: NodeJS.ProcessEnv,
 *   now?: () => number,
 *   deps?: { logger?: object, print?: (text: string) => void, stopTimeoutMs?: number },
 * }} options
 */
export async function createDshHost({ services, config = {}, env = process.env, now = Date.now, deps = {} } = {}) {
  const resolved = resolveDshConfig(config, env);
  const stopTimeoutMs =
    Number.isFinite(deps.stopTimeoutMs) && deps.stopTimeoutMs > 0 ? deps.stopTimeoutMs : HOST_STOP_TIMEOUT_MS;
  let host = null;
  const log =
    deps.logger ??
    createLogger({
      name: `agentlan:${DSH_HARNESS}`,
      level: resolved.logLevel,
      secrets: () => {
        try {
          return host?.auth?.secrets?.() ?? [];
        } catch {
          return [];
        }
      },
    });

  const adapter = createDshAdapter({ services, config: resolved, logger: log, now });
  const description = await adapter.init();

  const mdnsOption =
    resolved.mdns === false
      ? false
      : resolved.mdns === true
        ? { enabled: true }
        : { enabled: resolved.mdns.enabled !== false, ...resolved.mdns };

  try {
    host = createHostServer({
      harness: DSH_HARNESS,
      name: resolved.name,
      version: resolved.hostVersion,
      host: resolved.bind,
      port: resolved.port,
      pinFile: resolved.pinFile,
      capabilities: description.capabilities,
      models: description.models,
      thinking: description.thinking,
      ...(description.defaultModel ? { defaultModel: description.defaultModel } : {}),
      ...(description.defaultThinking ? { defaultThinking: description.defaultThinking } : {}),
      ...(description.sandbox ? { sandbox: description.sandbox } : {}),
      logger: log,
      mdns: mdnsOption,
      ...(resolved.upload ? { upload: resolved.upload } : {}),
      ...(resolved.httpRateLimit !== undefined ? { httpRateLimit: resolved.httpRateLimit } : {}),
      ...(resolved.allowLoopback === false ? { allowLoopback: false } : {}),
      adapter: adapter.hostAdapter,
    });
    adapter.attachHost(host);

    const pairingAddresses = () =>
      resolved.mdns && typeof resolved.mdns === 'object' && Array.isArray(resolved.mdns.addresses)
        ? resolved.mdns.addresses
        : detectLanAddresses();
    const getPairingInfo = () => {
      if (!host || !host.port || !host.auth) return null;
      let pin;
      try {
        pin = host.auth.getPin();
      } catch {
        return null;
      }
      return createPairingInfo({
        name: host.name,
        harness: DSH_HARNESS,
        port: host.port,
        pin,
        addresses: pairingAddresses(),
        pinFile: resolved.pinFile,
        mdns: resolved.mdns !== false,
      });
    };
    adapter.setPairingHandler(createPairingHttpHandler({ getInfo: getPairingInfo }));

    await host.start();
    const pairingInfo = getPairingInfo();
    let pairingText = null;
    if (resolved.printPairing && pairingInfo) {
      pairingText = renderConsolePairing(pairingInfo);
      const print = deps.print ?? ((text) => process.stdout.write(text));
      try {
        print(pairingText);
      } catch {
        // Console pairing output must never break host startup.
      }
    }

    return {
      host,
      adapter,
      config: resolved,
      logger: log,
      pairingInfo,
      pairingText,
      getPairingInfo() {
        return getPairingInfo();
      },
      async stop() {
        await adapter.stop();
        await stopHostServer(host, stopTimeoutMs, log);
      },
    };
  } catch (error) {
    try {
      await adapter.stop();
    } catch {
      // ignore cleanup failure
    }
    throw error;
  }
}
