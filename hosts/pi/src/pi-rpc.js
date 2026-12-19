/**
 * Minimal client for a `pi --mode rpc` child process.
 *
 * Framing rules follow the Pi RPC contract: strict JSONL split only on LF
 * (an optional preceding CR is stripped), UTF-8 decoded across chunk
 * boundaries, stdout reserved for protocol records and stderr kept as a short
 * diagnostic tail. Only one command may be in flight per id; responses are
 * correlated by id.
 */

import { spawn } from 'node:child_process';
import { StringDecoder } from 'node:string_decoder';

const DEFAULT_REQUEST_TIMEOUT_MS = 30_000;
const DEFAULT_CLOSE_GRACE_MS = 1_500;
const STDERR_TAIL_LINES = 12;

/** Error raised when a Pi RPC command fails or the child cannot complete it. */
export class PiRpcError extends Error {
  constructor(message, { command, code = 'pi-rpc-error', data } = {}) {
    super(message);
    this.name = 'PiRpcError';
    this.command = command;
    this.code = code;
    if (data !== undefined) this.data = data;
  }
}

function safeJsonLine(value) {
  return `${JSON.stringify(value)}\n`;
}

/**
 * One live Pi RPC child.
 *
 * Events (records that are not correlated command responses) are delivered to
 * `onEvent` synchronously in stdout order. That ordering is what lets the
 * session layer keep run started before item events.
 */
export class PiRpcClient {
  /**
   * @param {{
   *   command: string,
   *   args: string[],
   *   cwd: string,
   *   env?: NodeJS.ProcessEnv,
   *   logger?: object,
   *   requestTimeoutMs?: number,
   *   closeGraceMs?: number,
   *   onEvent: (record: object) => void,
   *   onExit?: (info: { code: number | null, signal: string | null, expected: boolean }) => void,
   * }} options
   */
  constructor(options) {
    if (!options || typeof options !== 'object') throw new TypeError('PiRpcClient options are required');
    if (typeof options.command !== 'string' || options.command.length === 0) throw new TypeError('command must be a non-empty string');
    if (!Array.isArray(options.args) || options.args.some((arg) => typeof arg !== 'string')) {
      throw new TypeError('args must be an array of strings');
    }
    if (typeof options.cwd !== 'string' || options.cwd.length === 0) throw new TypeError('cwd is required');
    if (typeof options.onEvent !== 'function') throw new TypeError('onEvent is required');
    this.command = options.command;
    this.args = options.args;
    this.cwd = options.cwd;
    this.env = options.env ?? process.env;
    this.logger = options.logger;
    this.requestTimeoutMs = Number.isInteger(options.requestTimeoutMs) && options.requestTimeoutMs > 0
      ? options.requestTimeoutMs
      : DEFAULT_REQUEST_TIMEOUT_MS;
    this.closeGraceMs = Number.isInteger(options.closeGraceMs) && options.closeGraceMs >= 0
      ? options.closeGraceMs
      : DEFAULT_CLOSE_GRACE_MS;
    this.onEvent = options.onEvent;
    this.onExit = options.onExit ?? (() => {});

    this.child = null;
    this.pid = null;
    this.alive = false;
    this.closing = false;
    this.exited = false;
    this.exitInfo = null;
    this.stderrTail = [];
    this.pending = new Map();
    this.requestSeq = 0;
    this.decoder = new StringDecoder('utf8');
    this.stdoutBuffer = '';
    this.exitPromise = null;
    this.resolveExit = null;
    this.spawnError = null;
  }

  /** Spawn the child. Resolves once the OS reports the process started. */
  start() {
    if (this.child !== null) throw new Error('PiRpcClient already started');
    const child = spawn(this.command, this.args, {
      cwd: this.cwd,
      env: this.env,
      stdio: ['pipe', 'pipe', 'pipe'],
    });
    this.child = child;
    this.pid = child.pid ?? null;
    this.exitPromise = new Promise((resolve) => {
      this.resolveExit = resolve;
    });

    return new Promise((resolve, reject) => {
      let settled = false;
      const fail = (error) => {
        if (settled) return;
        settled = true;
        this.spawnError = error;
        reject(error);
      };
      const succeed = () => {
        if (settled) return;
        settled = true;
        this.alive = true;
        resolve(this);
      };

      child.once('spawn', () => {
        this.pid = child.pid ?? null;
        succeed();
      });
      child.once('error', (error) => {
        this.logger?.warn?.('Pi child process error', { code: error?.code ?? 'error' });
        if (!this.alive) fail(error);
      });

      child.stdout.setEncoding('utf8');
      child.stdout.on('data', (chunk) => {
        this.handleStdout(chunk);
      });
      child.stdout.on('end', () => {
        this.stdoutBuffer += this.decoder.end();
        this.flushStdoutBuffer();
      });
      child.stdout.on('error', (error) => {
        this.logger?.warn?.('Pi child stdout error', { code: error?.code ?? 'error' });
      });

      child.stderr.setEncoding('utf8');
      child.stderr.on('data', (chunk) => {
        this.collectStderr(chunk);
      });
      child.stderr.on('error', () => {});

      child.stdin.on('error', (error) => {
        // A child that exits while a command is written produces EPIPE; the
        // exit handler settles pending requests.
        this.logger?.debug?.('Pi child stdin error', { code: error?.code ?? 'error' });
      });

      child.once('exit', (code, signal) => {
        this.handleExit(code, signal);
      });
    });
  }

  collectStderr(chunk) {
    const text = String(chunk);
    for (const rawLine of text.split('\n')) {
      const line = rawLine.replace(/\r$/, '');
      if (line.length === 0) continue;
      this.stderrTail.push(line);
      if (this.stderrTail.length > STDERR_TAIL_LINES) this.stderrTail.shift();
    }
  }

  handleStdout(chunk) {
    this.stdoutBuffer += this.decoder.write(chunk);
    this.flushStdoutBuffer();
  }

  flushStdoutBuffer() {
    let index = this.stdoutBuffer.indexOf('\n');
    while (index !== -1) {
      let line = this.stdoutBuffer.slice(0, index);
      this.stdoutBuffer = this.stdoutBuffer.slice(index + 1);
      if (line.endsWith('\r')) line = line.slice(0, -1);
      if (line.length > 0) this.handleLine(line);
      index = this.stdoutBuffer.indexOf('\n');
    }
  }

  handleLine(line) {
    let record;
    try {
      record = JSON.parse(line);
    } catch {
      this.logger?.warn?.('Ignoring malformed Pi stdout record', { bytes: line.length });
      return;
    }
    if (record === null || typeof record !== 'object' || Array.isArray(record)) {
      this.logger?.warn?.('Ignoring non-object Pi stdout record');
      return;
    }
    if (record.type === 'response' && typeof record.id === 'string') {
      const pending = this.pending.get(record.id);
      if (!pending) return;
      this.pending.delete(record.id);
      clearTimeout(pending.timer);
      if (record.success === true) {
        pending.resolve(record.data);
      } else {
        pending.reject(new PiRpcError(
          typeof record.error === 'string' && record.error.length > 0 ? record.error : 'Pi command failed.',
          { command: record.command ?? pending.command, data: record.data },
        ));
      }
      return;
    }
    try {
      this.onEvent(record);
    } catch (error) {
      this.logger?.error?.('Pi event handler failed', { message: error?.message ?? String(error) });
    }
  }

  handleExit(code, signal) {
    if (this.exited) return;
    this.exited = true;
    this.alive = false;
    const expected = this.closing;
    this.exitInfo = { code, signal, expected };
    for (const [id, pending] of this.pending) {
      this.pending.delete(id);
      clearTimeout(pending.timer);
      pending.reject(new PiRpcError('Pi process exited before answering.', {
        command: pending.command,
        code: 'pi-exited',
      }));
    }
    try {
      this.resolveExit?.({ code, signal, expected });
    } catch {
      // ignore
    }
    try {
      this.onExit({ code, signal, expected });
    } catch (error) {
      this.logger?.error?.('Pi exit handler failed', { message: error?.message ?? String(error) });
    }
  }

  writeLine(payload) {
    if (!this.child || !this.alive || this.child.stdin.destroyed || this.child.stdin.writableEnded) {
      throw new PiRpcError('Pi process is not running.', { code: 'pi-not-running' });
    }
    let ok;
    try {
      ok = this.child.stdin.write(safeJsonLine(payload));
    } catch (error) {
      throw new PiRpcError('Could not write to Pi process.', { code: 'pi-write-failed' });
    }
    if (ok === false) {
      // Honor stdin backpressure without blocking stdout processing.
      this.child.stdin.once('drain', () => {});
    }
  }

  /**
   * Send a command and await its correlated response.
   *
   * @param {string} type command type (prompt, get_state, ...)
   * @param {object} [fields] extra command fields
   * @param {{ timeoutMs?: number }} [options]
   * @returns {Promise<unknown>} response data
   */
  sendCommand(type, fields = {}, { timeoutMs } = {}) {
    if (!this.alive) return Promise.reject(new PiRpcError('Pi process is not running.', { command: type, code: 'pi-not-running' }));
    this.requestSeq += 1;
    const id = `h${this.requestSeq}`;
    const timeout = Number.isInteger(timeoutMs) && timeoutMs > 0 ? timeoutMs : this.requestTimeoutMs;
    const payload = { ...fields, id, type };
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new PiRpcError(`Pi did not answer ${type} in time.`, { command: type, code: 'pi-timeout' }));
      }, timeout);
      timer.unref?.();
      this.pending.set(id, { command: type, resolve, reject, timer });
      try {
        this.writeLine(payload);
      } catch (error) {
        clearTimeout(timer);
        this.pending.delete(id);
        reject(error);
      }
    });
  }

  /** Send a record that expects no command response (extension_ui_response). */
  sendRecord(record) {
    this.writeLine(record);
  }

  /**
   * Stop the child: close stdin for an orderly shutdown, then SIGTERM and
   * finally SIGKILL after the grace period.
   */
  async close({ graceMs } = {}) {
    if (this.child === null || this.exited) return this.exitInfo;
    this.closing = true;
    const grace = Number.isInteger(graceMs) && graceMs >= 0 ? graceMs : this.closeGraceMs;
    try {
      this.child.stdin.end();
    } catch {
      // ignore
    }
    const waitForExit = (ms) => new Promise((resolve) => {
      if (this.exited) {
        resolve(true);
        return;
      }
      const timer = setTimeout(() => resolve(false), ms);
      timer.unref?.();
      this.exitPromise.then(() => {
        clearTimeout(timer);
        resolve(true);
      });
    });

    if (await waitForExit(grace)) return this.exitInfo;
    try {
      this.child.kill('SIGTERM');
    } catch {
      // ignore
    }
    if (await waitForExit(grace)) return this.exitInfo;
    try {
      this.child.kill('SIGKILL');
    } catch {
      // ignore
    }
    await waitForExit(1000);
    return this.exitInfo;
  }

  /** Force-kill without waiting (host shutdown of a wedged child). */
  kill(signal = 'SIGKILL') {
    this.closing = true;
    try {
      this.child?.kill(signal);
    } catch {
      // ignore
    }
  }

  pendingCount() {
    return this.pending.size;
  }
}
