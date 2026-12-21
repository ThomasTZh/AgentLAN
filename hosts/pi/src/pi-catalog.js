/**
 * Pi model/thinking catalog discovery for the `hello` message and the session
 * pickers. The catalog comes from a short-lived `pi --mode rpc --no-session`
 * probe (no model call) or from explicit host options.
 */

import os from 'node:os';
import { modelThinkingIds, resolveModelThinking } from '../../shared/src/index.js';
import { PiRpcClient } from './pi-rpc.js';
import { piModelId, thinkingLabel } from './normalize.js';

/** Pi's canonical thinking-level ordering (pi-ai getSupportedThinkingLevels). */
const PI_THINKING_LEVELS = Object.freeze(['off', 'minimal', 'low', 'medium', 'high', 'xhigh', 'max']);

/** Bounds for the per-model Pi default probe so a huge catalog cannot stall startup. */
const MAX_MODEL_DEFAULT_PROBES = 64;
const MAX_MODEL_DEFAULT_PROBE_MS = 4000;

/**
 * Clamp one thinking level to a model's supported levels exactly like Pi's
 * `clampThinkingLevel`: keep the level when supported, otherwise the nearest
 * supported level at or above it, then below it, then the first level.
 * Unknown level ids (custom connector levels not in Pi's ordering) resolve to
 * the first supported level.
 *
 * @param {string} level requested level id
 * @param {{ id: string }[] | string[]} levels the model's supported levels in display order
 * @returns {string | undefined} a level id from `levels`, or undefined when it has none
 */
export function clampThinkingLevel(level, levels) {
  const ids = (Array.isArray(levels) ? levels : [])
    .map((entry) => (typeof entry === 'string' ? entry : entry?.id))
    .filter((id) => typeof id === 'string' && id.length > 0);
  if (ids.length === 0) return undefined;
  if (typeof level !== 'string' || level.length === 0) return undefined;
  if (ids.includes(level)) return level;
  const requestedIndex = PI_THINKING_LEVELS.indexOf(level);
  if (requestedIndex === -1) return ids[0];
  for (let index = requestedIndex; index < PI_THINKING_LEVELS.length; index += 1) {
    if (ids.includes(PI_THINKING_LEVELS[index])) return PI_THINKING_LEVELS[index];
  }
  for (let index = requestedIndex - 1; index >= 0; index -= 1) {
    if (ids.includes(PI_THINKING_LEVELS[index])) return PI_THINKING_LEVELS[index];
  }
  return ids[0];
}

/**
 * Derive one model's supported thinking levels from its own Pi
 * `thinkingLevelMap`, matching pi-ai's getSupportedThinkingLevels rules:
 * `null` removes a level, and xhigh/max exist only when mapped explicitly.
 * Returns undefined when the model has no map.
 */
function levelsFromThinkingLevelMap(map) {
  if (!map || typeof map !== 'object' || Array.isArray(map)) return undefined;
  const levels = [];
  for (const level of PI_THINKING_LEVELS) {
    const mapped = map[level];
    if (mapped === null) continue;
    if ((level === 'xhigh' || level === 'max') && mapped === undefined) continue;
    levels.push({ id: level, label: thinkingLabel(level) });
  }
  return levels;
}

/** Canonical AgentLAN model id for a Pi model: `provider/modelId`. */
function canonicalModel(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const rawId = typeof raw.id === 'string' && raw.id.length > 0 ? raw.id : undefined;
  if (!rawId) return null;
  let provider = typeof raw.provider === 'string' && raw.provider.length > 0 ? raw.provider : undefined;
  let modelId = rawId;
  if (provider && rawId.startsWith(`${provider}/`)) modelId = rawId.slice(provider.length + 1);
  else if (!provider && rawId.includes('/')) {
    const index = rawId.indexOf('/');
    provider = rawId.slice(0, index);
    modelId = rawId.slice(index + 1);
  }
  const id = provider ? `${provider}/${modelId}` : modelId;
  const label = typeof raw.name === 'string' && raw.name.length > 0
    ? raw.name
    : typeof raw.label === 'string' && raw.label.length > 0
      ? raw.label
      : modelId;
  const model = { id, label };
  if (provider) model.provider = provider;
  if (typeof raw.supportsVision === 'boolean') model.supportsVision = raw.supportsVision;
  else if (Array.isArray(raw.input)) model.supportsVision = raw.input.includes('image');
  // A model may carry its own levels: an explicit `thinking` list (host
  // options / synthetic catalogs) wins, otherwise Pi's per-model
  // `thinkingLevelMap` is resolved with Pi's own rules. Without either, the
  // model falls back to the catalog-wide list in applyModelThinking().
  const ownLevels = Array.isArray(raw.thinking)
    ? buildThinkingCatalog(raw.thinking)
    : levelsFromThinkingLevelMap(raw.thinkingLevelMap);
  if (ownLevels !== undefined) {
    model.thinking = ownLevels.map((level) => ({ ...level }));
    if (typeof raw.defaultThinking === 'string' && raw.defaultThinking.length > 0) {
      model.defaultThinking = raw.defaultThinking;
    }
  }
  if (typeof raw.supportsThinking === 'boolean') model.supportsThinking = raw.supportsThinking;
  else if (typeof raw.reasoning === 'boolean') model.supportsThinking = raw.reasoning;
  else if (ownLevels !== undefined) model.supportsThinking = ownLevels.length > 0;
  return { model, index: { provider, modelId } };
}

/** Build the model catalog and id→provider/modelId lookup from raw entries. */
export function buildModelCatalog(rawModels) {
  const models = [];
  const modelIndex = new Map();
  if (!Array.isArray(rawModels)) return { models, modelIndex };
  for (const raw of rawModels) {
    const normalized = canonicalModel(raw);
    if (!normalized) continue;
    if (modelIndex.has(normalized.model.id)) continue;
    models.push(normalized.model);
    modelIndex.set(normalized.model.id, normalized.index);
  }
  return { models, modelIndex };
}

/** Build the thinking catalog from Pi thinking-level strings or option objects. */
export function buildThinkingCatalog(rawLevels) {
  const thinking = [];
  const seen = new Set();
  if (!Array.isArray(rawLevels)) return thinking;
  for (const raw of rawLevels) {
    let id;
    let label;
    if (typeof raw === 'string') {
      id = raw;
      label = thinkingLabel(raw);
    } else if (raw && typeof raw === 'object') {
      id = typeof raw.id === 'string' ? raw.id : undefined;
      label = typeof raw.label === 'string' && raw.label.length > 0 ? raw.label : id ? thinkingLabel(id) : undefined;
    }
    if (!id || seen.has(id)) continue;
    seen.add(id);
    thinking.push({ id, label: label ?? id });
  }
  return thinking;
}

/**
 * Attach per-model thinking lists. A model with its own list (from an explicit
 * `thinking` option, Pi's per-model `thinkingLevelMap`, or a probed Pi model)
 * keeps that list in its host order; other models with thinking support
 * receive the catalog-wide list, and models without thinking support receive
 * []. A model's own default level wins when valid; otherwise the host default
 * is clamped to that model's levels using Pi's own rules, so a default the
 * model cannot use resolves to the nearest level Pi would pick rather than
 * dropping to the first level.
 */
export function applyModelThinking(models, thinking, defaultThinking) {
  const globalLevels = buildThinkingCatalog(thinking);
  const fallbackDefault = typeof defaultThinking === 'string' && defaultThinking.length > 0 ? defaultThinking : undefined;
  return (Array.isArray(models) ? models : []).map((model) => {
    const { defaultThinking: requestedDefault, ...base } = model;
    const ownLevels = Array.isArray(model.thinking) ? buildThinkingCatalog(model.thinking) : undefined;
    const levels = ownLevels ?? globalLevels;
    if (model.supportsThinking !== true || levels.length === 0) {
      return { ...base, supportsThinking: false, thinking: [] };
    }
    const validRequested = typeof requestedDefault === 'string' && levels.some((level) => level.id === requestedDefault)
      ? requestedDefault
      : undefined;
    const chosenDefault = validRequested ?? clampThinkingLevel(fallbackDefault, levels);
    return {
      ...base,
      supportsThinking: true,
      thinking: levels.map((level) => ({ ...level })),
      ...(chosenDefault ? { defaultThinking: chosenDefault } : {}),
    };
  });
}

/** Union of per-model thinking levels in model order, deduplicated by id. */
export function unionModelThinking(models) {
  const union = [];
  const seen = new Set();
  for (const model of Array.isArray(models) ? models : []) {
    for (const level of Array.isArray(model?.thinking) ? model.thinking : []) {
      if (typeof level?.id !== 'string' || level.id.length === 0 || seen.has(level.id)) continue;
      seen.add(level.id);
      union.push({ id: level.id, label: typeof level.label === 'string' && level.label.length > 0 ? level.label : level.id });
    }
  }
  return union;
}

/**
 * Finalize a Pi catalog: attach per-model thinking from the global list,
 * compute the top-level union for old clients, and choose the default level a
 * new chat gets for the default model. Per-model defaults follow Pi's clamp
 * rules; the returned top-level default is the default model's own default.
 */
export function finalizePiCatalog({ models, thinking, defaultModel, defaultThinking } = {}) {
  const levels = buildThinkingCatalog(thinking);
  const requestedDefault = typeof defaultThinking === 'string' && defaultThinking.length > 0 ? defaultThinking : undefined;
  const withThinking = applyModelThinking(models, levels, requestedDefault);
  const union = unionModelThinking(withThinking);
  const defaultInfo = withThinking.find((model) => model.id === defaultModel);
  let resolvedDefaultThinking;
  if (defaultInfo) {
    resolvedDefaultThinking = modelThinkingIds(defaultInfo).length > 0
      ? resolveModelThinking(defaultInfo, requestedDefault)
      : undefined;
  } else {
    resolvedDefaultThinking = clampThinkingLevel(requestedDefault, union) ?? union[0]?.id;
  }
  const finalized = applyModelThinking(withThinking, union, resolvedDefaultThinking);
  return { models: finalized, thinking: union, defaultThinking: resolvedDefaultThinking };
}

/**
 * Assemble a catalog from explicit host options (no Pi probe).
 *
 * @param {{ models?: object[], thinking?: string[] | object[], defaultModel?: string, defaultThinking?: string }} options
 */
export function catalogFromOptions({ models: rawModels, thinking: rawThinking, defaultModel, defaultThinking } = {}) {
  const { models, modelIndex } = buildModelCatalog(rawModels);
  const thinking = buildThinkingCatalog(rawThinking);
  const resolvedDefaultModel = typeof defaultModel === 'string' && models.some((model) => model.id === defaultModel)
    ? defaultModel
    : models.length > 0
      ? models[0].id
      : undefined;
  const finalized = finalizePiCatalog({
    models,
    thinking,
    defaultModel: resolvedDefaultModel,
    defaultThinking,
  });
  return {
    models: finalized.models,
    modelIndex,
    thinking: finalized.thinking,
    defaultModel: resolvedDefaultModel,
    defaultThinking: finalized.defaultThinking,
  };
}

/**
 * Ask the Pi probe child what Pi itself selects for each model.
 *
 * Pi's new-chat thinking level is its per-model setting, else the settings
 * default, else the current level, clamped to the target model's supported
 * levels. Only Pi knows those settings, so for each available model the probe
 * restores the original model/level, switches to the target through the same
 * `set_model` path the TUI uses, and reads `get_state` plus that model's
 * `get_available_thinking_levels`. No prompt or model call is made.
 *
 * @returns {Promise<Map<string, { levels?: object[], thinking?: string }>>}
 */
async function probeModelThinkingDefaults(client, { models, modelIndex, stateModel, stateThinking, timeoutMs, logger }) {
  const defaults = new Map();
  const stateModelId = stateModel ? piModelId(stateModel) : undefined;
  if (!stateModelId || !stateModel || models.length === 0) return defaults;
  const originalProvider = typeof stateModel.provider === 'string' ? stateModel.provider : undefined;
  const originalModelId = typeof stateModel.id === 'string' ? stateModel.id : undefined;
  if (!originalProvider || !originalModelId) return defaults;
  const commandTimeoutMs = Math.max(500, Math.min(Number.isInteger(timeoutMs) && timeoutMs > 0 ? timeoutMs : 2000, 2000));
  const startedAt = Date.now();
  let probes = 0;
  for (const model of models) {
    if (probes >= MAX_MODEL_DEFAULT_PROBES || Date.now() - startedAt > MAX_MODEL_DEFAULT_PROBE_MS) break;
    const index = modelIndex.get(model.id);
    if (
      !index ||
      typeof index.provider !== 'string' ||
      index.provider.length === 0 ||
      typeof index.modelId !== 'string' ||
      index.modelId.length === 0
    ) {
      continue;
    }
    try {
      // Restore the original selection before every target: Pi's fallback
      // (when no global/per-model setting exists) reads the current level, so
      // a previous target must never leak into the next model's default.
      await client.sendCommand('set_model', { provider: originalProvider, modelId: originalModelId }, { timeoutMs: commandTimeoutMs });
      if (stateThinking) {
        await client.sendCommand('set_thinking_level', { level: stateThinking }, { timeoutMs: commandTimeoutMs });
      }
      if (model.id !== stateModelId) {
        await client.sendCommand('set_model', { provider: index.provider, modelId: index.modelId }, { timeoutMs: commandTimeoutMs });
      }
      const [levelsResponse, stateResponse] = await Promise.all([
        client.sendCommand('get_available_thinking_levels', {}, { timeoutMs: commandTimeoutMs }).catch(() => null),
        client.sendCommand('get_state', {}, { timeoutMs: commandTimeoutMs }).catch(() => null),
      ]);
      const levels = Array.isArray(levelsResponse?.levels) ? buildThinkingCatalog(levelsResponse.levels) : undefined;
      const thinking = typeof stateResponse?.thinkingLevel === 'string' && stateResponse.thinkingLevel.length > 0
        ? stateResponse.thinkingLevel
        : undefined;
      defaults.set(model.id, { levels, thinking });
      probes += 1;
    } catch (error) {
      logger?.debug?.('Pi model default probe skipped a model', {
        model: model.id,
        message: error?.message ?? String(error),
      });
      // Return to the original model so the remaining models are not probed
      // from a drifted state; stop when even that reset fails.
      try {
        await client.sendCommand('set_model', { provider: originalProvider, modelId: originalModelId }, { timeoutMs: commandTimeoutMs });
      } catch {
        break;
      }
    }
  }
  return defaults;
}

/**
 * Probe a short-lived Pi RPC child for models, thinking levels and current
 * state. This never runs a prompt or loads a model.
 *
 * @returns {Promise<{ models: object[], modelIndex: Map<string, object>, thinking: object[], defaultModel?: string, defaultThinking?: string } | null>}
 */
export async function probePiCatalog({
  binary = 'pi',
  argsPrefix = [],
  env = process.env,
  cwd = os.homedir(),
  extraArgs = [],
  logger,
  timeoutMs = 8000,
} = {}) {
  const client = new PiRpcClient({
    command: binary,
    args: [...argsPrefix, '--mode', 'rpc', '--no-session', ...extraArgs],
    cwd: typeof cwd === 'string' && cwd.length > 0 ? cwd : os.homedir(),
    env,
    logger,
    requestTimeoutMs: timeoutMs,
    onEvent: () => {},
  });
  try {
    await client.start();
  } catch (error) {
    logger?.warn?.('Pi model catalog probe could not start', { code: error?.code ?? 'error' });
    return null;
  }
  try {
    const state = await client.sendCommand('get_state').catch(() => null);
    const available = await client.sendCommand('get_available_models').catch(() => null);
    const levels = await client.sendCommand('get_available_thinking_levels').catch(() => null);
    const rawModels = Array.isArray(available?.models) ? [...available.models] : [];
    const stateModel = state && state.model && typeof state.model === 'object' ? state.model : null;
    if (stateModel && piModelId(stateModel)) {
      const stateId = piModelId(stateModel);
      const { modelIndex } = buildModelCatalog(rawModels);
      if (!modelIndex.has(stateId)) rawModels.push(stateModel);
    }
    const { models, modelIndex } = buildModelCatalog(rawModels);
    const thinking = buildThinkingCatalog(levels?.levels);
    const stateModelId = stateModel ? piModelId(stateModel) : undefined;
    const defaultModel = stateModelId && modelIndex.has(stateModelId)
      ? stateModelId
      : models.length > 0
        ? models[0].id
        : undefined;
    const stateThinking = typeof state?.thinkingLevel === 'string' && state.thinkingLevel.length > 0 ? state.thinkingLevel : undefined;
    // Pi itself is the authority for each model's new-chat default level and
    // supported levels; models the probe could not switch to keep the
    // catalog-derived lists and the clamped host default.
    const probed = await probeModelThinkingDefaults(client, {
      models,
      modelIndex,
      stateModel,
      stateThinking,
      timeoutMs,
      logger,
    });
    for (const model of models) {
      const result = probed.get(model.id);
      if (!result || model.supportsThinking !== true) continue;
      if (Array.isArray(result.levels) && result.levels.length > 0) {
        model.thinking = result.levels.map((level) => ({ ...level }));
      }
      if (
        typeof result.thinking === 'string' &&
        result.thinking.length > 0 &&
        modelThinkingIds(model).includes(result.thinking)
      ) {
        model.defaultThinking = result.thinking;
      }
    }
    const finalized = finalizePiCatalog({
      models,
      thinking,
      defaultModel,
      defaultThinking: stateThinking,
    });
    return {
      models: finalized.models,
      modelIndex,
      thinking: finalized.thinking,
      defaultModel,
      defaultThinking: finalized.defaultThinking,
    };
  } finally {
    try {
      await client.close({ graceMs: 500 });
    } catch {
      // ignore
    }
  }
}

/** Default Pi binary/args from the environment. */
export function resolvePiBinary({ binary, argsPrefix, env = process.env } = {}) {
  const resolvedBinary = typeof binary === 'string' && binary.length > 0
    ? binary
    : typeof env.PI_BIN === 'string' && env.PI_BIN.length > 0
      ? env.PI_BIN
      : 'pi';
  return {
    binary: resolvedBinary,
    argsPrefix: Array.isArray(argsPrefix) ? argsPrefix : [],
  };
}
