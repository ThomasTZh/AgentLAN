/**
 * Pi model/thinking catalog discovery for the `hello` message and the session
 * pickers. The catalog comes from a short-lived `pi --mode rpc --no-session`
 * probe (no model call) or from explicit host options.
 */

import os from 'node:os';
import { modelThinkingIds, resolveModelThinking } from '../../shared/src/index.js';
import { PiRpcClient } from './pi-rpc.js';
import { piModelId, thinkingLabel } from './normalize.js';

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
  if (typeof raw.supportsThinking === 'boolean') model.supportsThinking = raw.supportsThinking;
  else if (typeof raw.reasoning === 'boolean') model.supportsThinking = raw.reasoning;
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
 * Attach per-model thinking lists. Pi exposes one global level list for the
 * probed model, so models with supportsThinking true receive that list (and
 * the host default when valid); models without thinking support receive [].
 */
export function applyModelThinking(models, thinking, defaultThinking) {
  const levels = buildThinkingCatalog(thinking);
  const fallbackDefault = typeof defaultThinking === 'string' && levels.some((level) => level.id === defaultThinking)
    ? defaultThinking
    : undefined;
  return (Array.isArray(models) ? models : []).map((model) => {
    if (model.supportsThinking === true && levels.length > 0) {
      return {
        ...model,
        supportsThinking: true,
        thinking: levels.map((level) => ({ ...level })),
        ...(fallbackDefault ? { defaultThinking: fallbackDefault } : {}),
      };
    }
    return { ...model, supportsThinking: false, thinking: [] };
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
 * compute the top-level union for old clients, and choose a default level that
 * is valid for the default model.
 */
export function finalizePiCatalog({ models, thinking, defaultModel, defaultThinking } = {}) {
  const levels = buildThinkingCatalog(thinking);
  const requestedDefault = typeof defaultThinking === 'string' && levels.some((level) => level.id === defaultThinking)
    ? defaultThinking
    : levels[0]?.id;
  const withThinking = applyModelThinking(models, levels, requestedDefault);
  const union = unionModelThinking(withThinking);
  const defaultInfo = withThinking.find((model) => model.id === defaultModel);
  let resolvedDefaultThinking;
  if (defaultInfo) {
    resolvedDefaultThinking = modelThinkingIds(defaultInfo).length > 0
      ? resolveModelThinking(defaultInfo, requestedDefault)
      : undefined;
  } else if (requestedDefault && union.some((level) => level.id === requestedDefault)) {
    resolvedDefaultThinking = requestedDefault;
  } else {
    resolvedDefaultThinking = union[0]?.id;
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
