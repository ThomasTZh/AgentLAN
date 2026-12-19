/**
 * Small logger with secret redaction.
 *
 * Hosts must never write PINs, session cookies or other credentials to logs.
 * createLogger redacts known secrets (the PIN) and common credential patterns
 * before text reaches the sink.
 */

const LEVELS = Object.freeze({ debug: 10, info: 20, warn: 30, error: 40, silent: 100 });

const DEFAULT_PATTERNS = Object.freeze([
  { pattern: /agentlan_session=[A-Za-z0-9_-]+/g, replacement: 'agentlan_session=[redacted]' },
  { pattern: /("pin"\s*:\s*)"[^"]*"/g, replacement: '$1"[redacted]"' },
  { pattern: /\bpin=\d{4,}/gi, replacement: 'pin=[redacted]' },
  { pattern: /\b(cookie|set-cookie)\s*:\s*[^\r\n]+/gi, replacement: '$1: [redacted]' },
]);

function defaultSink(line) {
  process.stderr.write(`${line}\n`);
}

/**
 * Redact credential patterns and known secret values from a string.
 *
 * @param {string} text
 * @param {Iterable<string>} [secrets] known secret values (PIN, tokens)
 */
export function redactSecrets(text, secrets = []) {
  let output = String(text);
  for (const { pattern, replacement } of DEFAULT_PATTERNS) {
    output = output.replace(pattern, replacement);
  }
  for (const secret of secrets) {
    if (typeof secret !== 'string' || secret.length === 0) continue;
    output = output.split(secret).join('[redacted]');
  }
  return output;
}

/**
 * Create a redacting logger.
 *
 * @param {{
 *   name?: string,
 *   level?: 'debug' | 'info' | 'warn' | 'error' | 'silent',
 *   sink?: (line: string) => void,
 *   secrets?: string[] | (() => string[]),
 * }} [options]
 */
export function createLogger({ name = 'agentlan', level = 'info', sink = defaultSink, secrets = [] } = {}) {
  if (!(level in LEVELS)) throw new TypeError(`Unknown log level: ${level}`);
  const threshold = LEVELS[level];

  const write = (methodLevel, methodName, message, meta) => {
    if (methodLevel < threshold) return;
    const secretValues = typeof secrets === 'function' ? secrets() : secrets;
    const list = Array.isArray(secretValues) ? secretValues : [];
    let line = `[${new Date().toISOString()}] ${methodName.toUpperCase()} ${name} ${message}`;
    if (meta !== undefined) {
      let rendered;
      try {
        rendered = JSON.stringify(meta);
      } catch {
        rendered = String(meta);
      }
      line += ` ${rendered}`;
    }
    try {
      sink(redactSecrets(line, list));
    } catch {
      // Logging must never crash a host.
    }
  };

  return {
    name,
    level,
    debug: (message, meta) => write(LEVELS.debug, 'debug', message, meta),
    info: (message, meta) => write(LEVELS.info, 'info', message, meta),
    warn: (message, meta) => write(LEVELS.warn, 'warn', message, meta),
    error: (message, meta) => write(LEVELS.error, 'error', message, meta),
  };
}
