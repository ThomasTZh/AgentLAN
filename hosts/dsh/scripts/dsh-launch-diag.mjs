#!/usr/bin/env node
/**
 * AgentLAN DSH launch diagnostics.
 *
 * DSH can fail before the DSH process (and therefore before the AgentLAN
 * helper) starts. The common external case on this setup is the local model
 * router owning 127.0.0.1:8080 while its tracking state was lost, which makes
 * the `dsh` wrapper's `ai-mode server router` step exit with "Port 8080 is
 * occupied by an unmanaged server". This diagnostic separates that from a
 * broken DSH profile patch or a broken AgentLAN helper installation.
 *
 * It is read-only except for DSH's own boot-free `--dump-config` check, which
 * writes the profile's generated `cordis.yml` (never boots DSH, never restarts
 * it and never loads a plugin). It never prints the DSH auth token.
 *
 * DSH 0.4 notes: `--dump-config` remains boot-free; DSH 0.4's plugin
 * compatibility preflight (engines.dsh / compatibility.json) runs at boot and
 * is not changed by this diagnostic. The helper manifest's engines metadata is
 * reported when readable, and the current launch banner's Address line is
 * recognized as a helper start.
 *
 * Usage:
 *   node hosts/dsh/scripts/dsh-launch-diag.mjs
 *   node hosts/dsh/scripts/dsh-launch-diag.mjs --json
 *   node hosts/dsh/scripts/dsh-launch-diag.mjs --router-state ../../runtime/swift-server.json
 */

import { spawnSync } from 'node:child_process';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import process from 'node:process';

const HELP = `AgentLAN DSH launch diagnostics

Usage:
  node hosts/dsh/scripts/dsh-launch-diag.mjs [options]

Options:
  --dsh-home DIR       DSH home (default: $DSH_HOME or ~/.dsh)
  --profile NAME       DSH profile (default: $DSH_PROFILE or web)
  --log-dir DIR        Launcher log directory (default: $DSH_LAUNCH_LOG_DIR or
                       ~/.local/state/dsh-web/launcher/logs)
  --launcher-log FILE  Check this launcher log instead of the newest one
  --router-state FILE  Optional managed-router state file (for example
                       runtime/swift-server.json) to report beside a port conflict
  --dsh-bin PATH       DSH CLI used for the boot-free profile check
                       (default: $AGENTLAN_DSH_BIN or dsh)
  --skip-dsh           Skip the DSH profile composition check
  --json               Print the report as JSON
  --help               Show this help

Exit codes: 0 no blocker, 1 a DSH launch blocker was found, 2 usage error.
`;

const ROUTER_CONFLICT = /Port (\d+) is occupied by an unmanaged server/g;
const STARTUP_FAILURE = /exited during startup with code (\d+)/g;
const STARTUP_SUCCESS = /dsh web: (https?:\/\/\S+)/g;
const HELPER_FAILURE = /agentlan-dsh: host failed to start: (.+)$/gm;
const HELPER_STARTED = /AgentLAN DSH host: .* \(harness |^\s*Address: \S+:\d+\s*$/gm;

function parseArgs(argv) {
  const options = {
    dshHome: null,
    profile: null,
    logDir: null,
    launcherLog: null,
    routerState: null,
    dshBin: null,
    skipDsh: false,
    json: false,
    help: false,
  };
  const valueOptions = new Map([
    ['--dsh-home', 'dshHome'],
    ['--profile', 'profile'],
    ['--log-dir', 'logDir'],
    ['--launcher-log', 'launcherLog'],
    ['--router-state', 'routerState'],
    ['--dsh-bin', 'dshBin'],
  ]);
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index];
    if (arg === '--json') options.json = true;
    else if (arg === '--skip-dsh') options.skipDsh = true;
    else if (arg === '--help' || arg === '-h') options.help = true;
    else if (valueOptions.has(arg)) {
      index += 1;
      if (index >= argv.length) throw new Error(`${arg} needs a value`);
      options[valueOptions.get(arg)] = argv[index];
    } else if (arg.startsWith('--') && arg.includes('=')) {
      const equals = arg.indexOf('=');
      const name = arg.slice(0, equals);
      if (!valueOptions.has(name)) throw new Error(`Unknown option: ${name}`);
      options[valueOptions.get(name)] = arg.slice(equals + 1);
    } else {
      throw new Error(`Unknown option: ${arg}`);
    }
  }
  return options;
}

function redact(text) {
  return String(text).replace(/\?token=[^\s"']+/g, '?token=<redacted>').replace(/(token=)[^\s"']+/g, '$1<redacted>');
}

function lastMatch(text, pattern) {
  let found = null;
  for (const match of text.matchAll(pattern)) found = { index: match.index ?? 0, match };
  return found;
}

function tail(text, lines = 12) {
  return redact(String(text ?? ''))
    .trim()
    .split('\n')
    .slice(-lines)
    .join('\n');
}

function probePort(port) {
  return new Promise((resolve) => {
    const socket = net.connect({ host: '127.0.0.1', port });
    let settled = false;
    const finish = (value) => {
      if (settled) return;
      settled = true;
      socket.destroy();
      resolve(value);
    };
    socket.setTimeout(1000);
    socket.once('connect', () => finish('listening'));
    socket.once('timeout', () => finish('timeout'));
    socket.once('error', (error) => {
      if (error?.code === 'ECONNREFUSED') finish('closed');
      else finish(`error (${error?.code ?? error?.message ?? 'unknown'})`);
    });
  });
}

function readRouterState(file) {
  if (!file) return null;
  if (!existsSync(file)) return { path: file, exists: false };
  try {
    const value = JSON.parse(readFileSync(file, 'utf8'));
    return { path: file, exists: true, pid: value?.pid ?? null, startupMode: value?.startupMode ?? null };
  } catch (error) {
    return { path: file, exists: true, error: error?.message ?? String(error) };
  }
}

function newestLauncherLog(dir) {
  if (!dir || !existsSync(dir)) return null;
  let best = null;
  for (const name of readdirSync(dir)) {
    if (!/^launcher-.*\.log$/.test(name)) continue;
    const full = path.join(dir, name);
    try {
      const info = statSync(full);
      if (!info.isFile()) continue;
      if (!best || info.mtimeMs > best.mtimeMs || (info.mtimeMs === best.mtimeMs && name > best.name)) {
        best = { name, path: full, mtimeMs: info.mtimeMs };
      }
    } catch {
      // A log removed while scanning is not a blocker.
    }
  }
  return best?.path ?? null;
}

async function main(argv) {
  let options;
  try {
    options = parseArgs(argv);
  } catch (error) {
    process.stderr.write(`${error.message}\n\n${HELP}`);
    process.exitCode = 2;
    return;
  }
  if (options.help) {
    process.stdout.write(HELP);
    return;
  }

  const home = process.env.HOME || os.homedir();
  const dshHome = path.resolve(options.dshHome ?? process.env.DSH_HOME ?? path.join(home, '.dsh'));
  const profile = options.profile ?? process.env.DSH_PROFILE ?? 'web';
  const profileDir = path.join(dshHome, 'profiles', profile);
  const patchFile = path.join(profileDir, 'cordis.patch.yml');
  const logDir = options.logDir
    ? path.resolve(options.logDir)
    : process.env.DSH_LAUNCH_LOG_DIR
      ? path.resolve(process.env.DSH_LAUNCH_LOG_DIR)
      : path.join(home, '.local', 'state', 'dsh-web', 'launcher', 'logs');
  const launcherLog = options.launcherLog ? path.resolve(options.launcherLog) : newestLauncherLog(logDir);
  const dshBin = options.dshBin ?? process.env.AGENTLAN_DSH_BIN ?? 'dsh';
  const routerState = options.routerState ? path.resolve(options.routerState) : null;

  const report = {
    ok: true,
    dshHome,
    profile,
    profileDir,
    patchFile,
    dshBin,
    launcherLog,
    checks: [],
    blockers: [],
    warnings: [],
    recovery: [],
  };

  const add = (status, id, title, detail, recovery = []) => {
    const entry = { id, status, title, ...(detail ? { detail } : {}) };
    report.checks.push(entry);
    if (status === 'blocker') {
      report.blockers.push(entry);
      report.ok = false;
    }
    if (status === 'warn') report.warnings.push(entry);
    for (const line of recovery) if (!report.recovery.includes(line)) report.recovery.push(line);
    return entry;
  };

  // 1. DSH profile and AgentLAN helper state.
  if (!existsSync(profileDir)) {
    add(
      'warn',
      'profile-dir',
      'DSH profile directory not found',
      `${profileDir} does not exist. Start DSH once with this profile, or check --dsh-home/--profile.`,
    );
  } else {
    add('ok', 'profile-dir', 'DSH profile directory found', profileDir);
    let patchText = null;
    if (existsSync(patchFile)) {
      try {
        patchText = readFileSync(patchFile, 'utf8');
        add('ok', 'profile-patch', 'Profile patch found', patchFile);
      } catch (error) {
        add('blocker', 'profile-patch', 'Profile patch is not readable', `${patchFile}: ${error?.message ?? String(error)}`);
      }
    } else {
      add('info', 'profile-patch', 'No profile patch (cordis.patch.yml) in this profile', profileDir);
    }

    if (patchText !== null) {
      const idRows = (patchText.match(/^\s+- id: agentlan-dsh-host\s*$/gm) ?? []).length;
      const nameRows = (patchText.match(/^\s+name:\s*['"]?@agentlan\/dsh-host['"]?\s*$/gm) ?? []).length;
      const markerRows = (patchText.match(/^# AgentLAN DSH host links:.*$/gm) ?? []).length;

      const manifestFile = path.join(profileDir, 'package.json');
      let bundleSelected = false;
      if (existsSync(manifestFile)) {
        try {
          const manifest = JSON.parse(readFileSync(manifestFile, 'utf8'));
          const bundles = manifest?.dsh?.profile?.bundles;
          bundleSelected = Array.isArray(bundles) && bundles.includes('@agentlan/dsh-host');
        } catch (error) {
          add('warn', 'profile-manifest', 'DSH profile manifest is not readable', `${manifestFile}: ${error?.message ?? String(error)}`);
        }
      }

      let helperConfigured = false;
      if (idRows > 1 || nameRows > 1) {
        add(
          'blocker',
          'helper-row-duplicate',
          'AgentLAN helper row appears more than once in the profile patch',
          `${patchFile}: ${idRows} agentlan-dsh-host row(s), ${nameRows} plugin name(s). Keep at most one insert block, or migrate to the DSH bundle selection.`,
          [
            `Remove the duplicate AgentLAN insert block(s) from ${patchFile}, or restore a backup (ls -t ${patchFile}.bak*).`,
            `Confirm with: dsh --profile ${profile} --dump-config`,
          ],
        );
        helperConfigured = true;
      } else if (idRows === 1) {
        add('ok', 'helper-row', 'AgentLAN helper row present once');
        add(
          'warn',
          'helper-manual-row',
          'AgentLAN helper is enabled by a manual profile-patch row',
          'The DSH plugin switch cannot control a manual insert. Re-run the installer to migrate it to a DSH bundle.',
          ['bash hosts/dsh/scripts/install-into-profile.sh'],
        );
        helperConfigured = true;
      } else if (bundleSelected) {
        add('ok', 'helper-bundle', 'AgentLAN helper enabled as a DSH bundle');
        helperConfigured = true;
      } else {
        add('info', 'helper-row', 'AgentLAN helper is not enabled (no bundle selection or manual insert)');
      }

      if (idRows === 1 && bundleSelected) {
        add(
          'blocker',
          'helper-double-active',
          'AgentLAN helper is both a selected DSH bundle and a manual profile-patch row',
          'The manual row bypasses the DSH plugin switch and can outlive it. Remove the manual insert and keep the bundle selection.',
          ['bash hosts/dsh/scripts/install-into-profile.sh'],
        );
      }

      if (markerRows > 1) {
        add('warn', 'helper-marker-duplicate', 'AgentLAN links marker appears more than once', `${markerRows} marker lines in ${patchFile}`);
      }

      const dshLink = path.join(profileDir, 'node_modules', '@agentlan', 'dsh-host');
      const sharedLink = path.join(profileDir, 'node_modules', '@agentlan', 'host-shared');
      const dshLinkMissing = !existsSync(dshLink);
      const sharedLinkMissing = !existsSync(sharedLink);
      if (helperConfigured && dshLinkMissing) {
        add(
          'blocker',
          'helper-links',
          'DSH profile references @agentlan/dsh-host but its package link is missing',
          `Missing: ${dshLink}. The DSH profile loads the helper at startup; restore the link or remove the bundle/manual row.` +
            (sharedLinkMissing ? ` Also missing: ${sharedLink}.` : ''),
          ['Re-run: bash hosts/dsh/scripts/install-into-profile.sh (it links both packages)'],
        );
      } else if (helperConfigured && sharedLinkMissing) {
        add(
          'warn',
          'helper-shared-link',
          'AgentLAN helper links to @agentlan/host-shared are missing',
          `Missing: ${sharedLink}. The helper imports the shared toolkit by relative path, so it can still start; a live reload will not watch the shared package.`,
          ['Re-run: bash hosts/dsh/scripts/install-into-profile.sh'],
        );
      } else if (helperConfigured) {
        add('ok', 'helper-links', 'AgentLAN helper package links present', `${dshLink}, ${sharedLink}`);
      }

      const helperManifestFile = path.join(dshLink, 'package.json');
      if (existsSync(helperManifestFile)) {
        try {
          const helperManifest = JSON.parse(readFileSync(helperManifestFile, 'utf8'));
          const engines = helperManifest?.engines ?? {};
          if (typeof engines.dsh === 'string' || typeof engines.node === 'string') {
            add(
              'info',
              'helper-compat',
              'AgentLAN helper compatibility metadata',
              `engines.dsh: ${typeof engines.dsh === 'string' ? engines.dsh : 'unspecified'}; ` +
                `engines.node: ${typeof engines.node === 'string' ? engines.node : 'unspecified'}. ` +
                'DSH 0.4 evaluates engines.dsh in its plugin compatibility preflight at boot; exact-version exemptions live in the profile compatibility.json.',
            );
          }
        } catch (error) {
          add('warn', 'helper-compat', 'AgentLAN helper manifest is not readable', `${helperManifestFile}: ${error?.message ?? String(error)}`);
        }
      }
    }

    // DSH's own boot-free composition check is the authoritative parse check.
    if (options.skipDsh) {
      add('skipped', 'profile-parse', 'DSH profile composition check skipped', '--skip-dsh was given');
    } else {
      const result = spawnSync(dshBin, ['--profile', profile, '--dump-config'], {
        env: { ...process.env, DSH_HOME: dshHome },
        encoding: 'utf8',
        stdio: ['ignore', 'ignore', 'pipe'],
        timeout: 120000,
      });
      if (result.error) {
        if (result.error.code === 'ENOENT') {
          add('skipped', 'profile-parse', 'DSH profile composition check skipped', `'${dshBin}' was not found on PATH`);
        } else {
          add(
            'blocker',
            'profile-parse',
            'Could not run the DSH profile composition check',
            `'${dshBin} --profile ${profile} --dump-config': ${result.error.message}`,
            [`Run 'dsh --profile ${profile} --dump-config' on the host and fix that error first.`],
          );
        }
      } else if (result.status === 0) {
        add('ok', 'profile-parse', 'DSH parsed the profile without booting it', `dsh --profile ${profile} --dump-config`);
      } else {
        add(
          'blocker',
          'profile-parse',
          'DSH cannot parse the profile',
          `'${dshBin} --profile ${profile} --dump-config' exited with status ${result.status}` +
            (tail(result.stderr) ? `\n${tail(result.stderr)}` : ''),
          [
            `Restore a previous profile patch (ls -t ${patchFile}.bak*), fix the malformed entry, and confirm with: dsh --profile ${profile} --dump-config`,
            'The AgentLAN installer with validation writes the patch atomically with a backup and rolls back a failed edit; re-run it after DSH parses again.',
          ],
        );
      }
    }
  }

  // 2. Last DSH launcher outcome.
  if (!launcherLog || !existsSync(launcherLog)) {
    add(
      'skipped',
      'launcher-log',
      'DSH launcher log not found',
      `No launcher-*.log in ${logDir}. Use --launcher-log FILE if DSH is started another way.`,
    );
  } else {
    add('info', 'launcher-log', 'Launcher log checked', launcherLog);
    let text = '';
    try {
      text = readFileSync(launcherLog, 'utf8');
    } catch (error) {
      add('warn', 'launcher-log-read', 'Launcher log could not be read', `${launcherLog}: ${error?.message ?? String(error)}`);
    }
    if (text) {
      const failure = lastMatch(text, STARTUP_FAILURE);
      const success = lastMatch(text, STARTUP_SUCCESS);
      const conflict = lastMatch(text, ROUTER_CONFLICT);
      const helperFailure = lastMatch(text, HELPER_FAILURE);
      const helperStarted = lastMatch(text, HELPER_STARTED);
      const failureIsLatest = Boolean(failure && (!success || failure.index > success.index));

      if (failureIsLatest) {
        const portConflict = Boolean(conflict && conflict.index < failure.index && (!success || conflict.index > success.index));
        if (portConflict) {
          const port = Number(conflict.match[1]);
          const portState = port >= 1 && port <= 65535 ? await probePort(port) : 'unchecked';
          const state = readRouterState(routerState);
          const details = [
            `The last DSH launch exited during startup with code ${failure.match[1]}.`,
            `The log reports: "Port ${port} is occupied by an unmanaged server".`,
            `Probe of 127.0.0.1:${port}: ${portState}.`,
          ];
          if (state) {
            details.push(
              state.exists
                ? `Managed-router state ${state.path}: present${state.pid !== null ? ` (pid ${state.pid})` : ''}${state.error ? `, unreadable (${state.error})` : ''}.`
                : `Managed-router state ${state.path}: missing. A listening router with no tracking state is untracked/orphaned.`,
            );
          }
          details.push(
            'This failure happens in the `dsh` wrapper before DSH starts; the DSH process and the AgentLAN helper are never loaded in this attempt.',
          );
          add(
            'blocker',
            'router-port-conflict',
            `Port ${port} is occupied by an unmanaged server before DSH starts (external to the AgentLAN helper)`,
            details.join('\n'),
            [
              `From a normal terminal on this computer (not inside a DSH agent sandbox), identify the owner: ss -ltnp 'sport = :${port}'`,
              `If it is the orphaned local llama.cpp router, stop it: fuser -k ${port}/tcp`,
              'Relaunch DSH (the DSH Web launcher or `dsh web`); the next launch starts a fresh managed router and rewrites its tracking file.',
              `\`ai-mode server stop\` cannot remove an orphan whose tracking file is missing; the root cause is external local-ai code that unlinks runtime/swift-server.json when it cannot see the router PID (for example inside the DSH bwrap PID namespace).`,
            ],
          );
        } else {
          add(
            'blocker',
            'dsh-startup-failed',
            `The last DSH launch exited during startup with code ${failure.match[1]}`,
            `See ${launcherLog}. No known external port-conflict signature was found in the failing launch.`,
            [
              'Read the failing launch output in the log above. If the profile parse check is OK, the failure is outside AgentLAN.',
              `If no cause is visible, try 'dsh --profile ${profile}' in a terminal and fix the first error.`,
              'Do not restart a running DSH web server without warning: a restart ends active sessions.',
            ],
          );
        }
      } else if (success) {
        add(
          'ok',
          'launcher-last-start',
          'The last DSH launch reached the DSH web server',
          redact(success.match[1]).replace(/\?.*$/, ''),
        );
      } else {
        add('info', 'launcher-last-start', 'No DSH startup result or failure signature found in the launcher log', launcherLog);
      }

      if (helperFailure && helperFailure.index > (helperStarted?.index ?? -1)) {
        add(
          'warn',
          'helper-start-failure',
          'The AgentLAN helper reported a start failure in this launcher log',
          redact(helperFailure.match[1]).trim(),
          ['Repair the helper (bash hosts/dsh/scripts/install-into-profile.sh); DSH itself remains launchable.'],
        );
      }
    }
  }

  if (options.json) {
    process.stdout.write(`${JSON.stringify(report, null, 2)}\n`);
  } else {
    const lines = ['AgentLAN DSH launch diagnostics', `DSH home: ${report.dshHome}`, `Profile: ${report.profile} (${report.profileDir})`, ''];
    const label = { ok: 'ok', info: 'info', warn: 'warn', blocker: 'blocker', skipped: 'skipped' };
    for (const check of report.checks) {
      lines.push(`  [${label[check.status] ?? check.status}] ${check.title}`);
      if (check.detail) {
        for (const detailLine of String(check.detail).split('\n')) lines.push(`      ${detailLine}`);
      }
    }
    if (report.recovery.length > 0) {
      lines.push('', 'Recovery:');
      report.recovery.forEach((line, index) => lines.push(`  ${index + 1}. ${line}`));
    }
    lines.push(
      '',
      report.ok
        ? 'Result: OK - no DSH launch blocker found.'
        : `Result: BLOCKED - ${report.blockers.length} DSH launch blocker(s) found.`,
    );
    process.stdout.write(`${lines.join('\n')}\n`);
  }
  process.exitCode = report.ok ? 0 : 1;
}

try {
  await main(process.argv.slice(2));
} catch (error) {
  process.stderr.write(`dsh-launch-diag: ${error?.message ?? String(error)}\n`);
  process.exitCode = 1;
}
