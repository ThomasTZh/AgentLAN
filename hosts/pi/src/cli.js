#!/usr/bin/env node
/**
 * AgentLAN Pi host command line entry.
 *
 * Usage: node hosts/pi/src/cli.js [options]
 *
 * Runs one Pi host on the local network (default port 7691). The PIN comes
 * from ~/.config/agentlan/pi/pin (created on first run, mode 0600) and is
 * printed once on the console together with the pairing URI.
 */

import process from 'node:process';
import { pathToFileURL } from 'node:url';
import { DEFAULT_PORTS } from '../../shared/src/index.js';
import { PiHost } from './pi-host.js';

export const VERSION = '0.1.0';

export const HELP_TEXT = `AgentLAN Pi host

Usage:
  node hosts/pi/src/cli.js [options]

Options:
  --port <port>          TCP port to listen on (default ${DEFAULT_PORTS.pi}; env AGENTLAN_PI_PORT)
  --host <address>       Bind address (default 0.0.0.0; env AGENTLAN_PI_HOST)
  --name <name>          Display name advertised on the LAN and in hello
  --pin-file <path>      PIN file (default ~/.config/agentlan/pi/pin; env AGENTLAN_PI_PIN_FILE)
  --session-dir <dir>    Explicit Pi session directory for host-owned sessions
  --root <dir>           Allowed workspace root; may be repeated (default home)
  --pi-bin <path>        Pi executable (default: PI_BIN or pi on PATH)
  --runtime-dir <dir>    Write host.json (PID, port, PIN; 0600) for launchers/status (env AGENTLAN_PI_RUNTIME_DIR)
  --idle-ms <ms>         Stop an idle Pi child after this many milliseconds (default 300000, 0 disables)
  --log-level <level>    debug, info, warn, error or silent (default info)
  --no-mdns              Disable mDNS advertisement
  --no-banner            Do not print the startup pairing banner
  --help                 Show this help
  --version              Print the version
`;

function parseInteger(value, name, { min = 0, max = Number.MAX_SAFE_INTEGER } = {}) {
  if (!/^\d+$/.test(String(value ?? ''))) throw new Error(`${name} must be an integer`);
  const parsed = Number(value);
  if (!Number.isInteger(parsed) || parsed < min || parsed > max) throw new Error(`${name} must be between ${min} and ${max}`);
  return parsed;
}

export function parseCliArgs(argv = []) {
  const options = {
    port: undefined,
    host: undefined,
    name: undefined,
    pinFile: undefined,
    sessionDir: undefined,
    roots: [],
    piBinary: undefined,
    runtimeDir: undefined,
    idleTimeoutMs: undefined,
    logLevel: undefined,
    mdns: undefined,
    printBanner: undefined,
    help: false,
    version: false,
  };
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index];
    const next = () => {
      if (index + 1 >= argv.length) throw new Error(`${arg} requires a value`);
      index += 1;
      return argv[index];
    };
    if (arg === '--help' || arg === '-h') options.help = true;
    else if (arg === '--version' || arg === '-v') options.version = true;
    else if (arg === '--port') options.port = parseInteger(next(), '--port', { min: 0, max: 65535 });
    else if (arg === '--host') options.host = next();
    else if (arg === '--name') options.name = next();
    else if (arg === '--pin-file') options.pinFile = next();
    else if (arg === '--session-dir') options.sessionDir = next();
    else if (arg === '--root') options.roots.push(next());
    else if (arg === '--pi-bin') options.piBinary = next();
    else if (arg === '--runtime-dir') options.runtimeDir = next();
    else if (arg === '--idle-ms') options.idleTimeoutMs = parseInteger(next(), '--idle-ms');
    else if (arg === '--log-level') options.logLevel = next();
    else if (arg === '--no-mdns') options.mdns = false;
    else if (arg === '--no-banner') options.printBanner = false;
    else throw new Error(`Unknown option: ${arg}`);
  }
  return options;
}

export function buildHostOptions(parsed, env = process.env) {
  const options = {};
  if (parsed.port !== undefined) options.port = parsed.port;
  else if (env.AGENTLAN_PI_PORT !== undefined) options.port = parseInteger(env.AGENTLAN_PI_PORT, 'AGENTLAN_PI_PORT', { min: 0, max: 65535 });
  if (parsed.host !== undefined) options.host = parsed.host;
  else if (env.AGENTLAN_PI_HOST) options.host = env.AGENTLAN_PI_HOST;
  if (parsed.name !== undefined) options.name = parsed.name;
  else if (env.AGENTLAN_PI_NAME) options.name = env.AGENTLAN_PI_NAME;
  const pinFile = parsed.pinFile ?? env.AGENTLAN_PI_PIN_FILE;
  if (pinFile) options.pinFile = pinFile;
  const sessionDir = parsed.sessionDir ?? env.AGENTLAN_PI_SESSION_DIR;
  if (sessionDir) options.sessionDir = sessionDir;
  if (parsed.roots.length > 0) options.workspaceRoots = parsed.roots;
  if (parsed.piBinary !== undefined) options.piBinary = parsed.piBinary;
  else if (env.PI_BIN) options.piBinary = env.PI_BIN;
  const runtimeDir = parsed.runtimeDir ?? env.AGENTLAN_PI_RUNTIME_DIR;
  if (runtimeDir) options.runtimeDir = runtimeDir;
  if (parsed.idleTimeoutMs !== undefined) options.idleTimeoutMs = parsed.idleTimeoutMs;
  else if (env.AGENTLAN_PI_IDLE_MS !== undefined) options.idleTimeoutMs = parseInteger(env.AGENTLAN_PI_IDLE_MS, 'AGENTLAN_PI_IDLE_MS');
  if (parsed.logLevel !== undefined) options.logLevel = parsed.logLevel;
  if (parsed.mdns !== undefined) options.mdns = parsed.mdns;
  if (parsed.printBanner !== undefined) options.printBanner = parsed.printBanner;
  options.version = VERSION;
  return options;
}

/**
 * Run the CLI. Returns the started host (or null when help/version was
 * printed) so tests can drive it without spawning a process.
 */
export async function main(argv = process.argv.slice(2), { stdout = process.stdout, stderr = process.stderr, env = process.env } = {}) {
  let parsed;
  try {
    parsed = parseCliArgs(argv);
  } catch (error) {
    stderr.write(`${error.message}\n\n${HELP_TEXT}`);
    return null;
  }
  if (parsed.help) {
    stdout.write(HELP_TEXT);
    return null;
  }
  if (parsed.version) {
    stdout.write(`${VERSION}\n`);
    return null;
  }
  const options = buildHostOptions(parsed, env);
  options.bannerSink = (line) => stdout.write(`${line}\n`);
  const host = new PiHost(options);
  await host.start();
  return host;
}

const isEntryPoint = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isEntryPoint) {
  main().then((host) => {
    if (!host) return;
    let stopping = false;
    const shutdown = async () => {
      if (stopping) return;
      stopping = true;
      try {
        await host.stop();
      } finally {
        process.exit(0);
      }
    };
    process.once('SIGINT', () => { void shutdown(); });
    process.once('SIGTERM', () => { void shutdown(); });
  }).catch((error) => {
    process.stderr.write(`Pi host failed: ${error?.message ?? String(error)}\n`);
    process.exitCode = 1;
  });
}
