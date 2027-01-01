/**
 * DSH sandbox/permission policy helpers shared by the Cordis service binding
 * (`cordis-services.js`) and the test fixture.
 *
 * DSH's `ctx.sandboxPolicy` owns the file-effect mode (`read-only`,
 * `workspace-write`, `danger-full-access`) and the workspace root; the
 * `ctx.approval` service owns the approval policy (`ask`, `never`); and
 * `ctx.permissionPresets` bundles both into selectable presets. A session's
 * durable `sandbox/mode`, `approval/policy` and `permission/preset` events are
 * its overrides, so effective = override ?? deployment default. These helpers
 * turn that state into the AgentLAN `SandboxPolicy` object; they never write
 * the policy (v1.3 hosts expose it read-only).
 */

/** Display labels DSH's permission UI uses for the shipped sandbox modes. */
export const DSH_SANDBOX_MODE_LABELS = Object.freeze({
  'read-only': 'Read Only',
  'workspace-write': 'Workspace Write',
  'danger-full-access': 'Full access',
});

/** Display labels for the derived DSH preset ids (`custom`, and `auto` while live). */
export const DSH_SANDBOX_PRESET_LABELS = Object.freeze({
  ...DSH_SANDBOX_MODE_LABELS,
  auto: 'Auto review',
  custom: 'Custom',
});

/** Display labels for DSH approval policies. */
export const DSH_APPROVAL_POLICY_LABELS = Object.freeze({
  ask: 'Ask when approval is needed',
  never: 'Auto-reject approval requests',
});

/** Display label for a sandbox mode id; unknown ids are shown verbatim. */
export function sandboxModeLabel(mode) {
  if (typeof mode !== 'string' || mode.length === 0) return undefined;
  return DSH_SANDBOX_MODE_LABELS[mode] ?? mode;
}

/** Display label for an approval policy id; unknown ids are shown verbatim. */
export function sandboxApprovalLabel(policy) {
  if (typeof policy !== 'string' || policy.length === 0) return undefined;
  return DSH_APPROVAL_POLICY_LABELS[policy] ?? policy;
}

/**
 * Display label for one DSH permission preset: built-in ids keep DSH's product
 * labels, a configured preset keeps its host-provided name, and any other id
 * is shown verbatim.
 */
export function sandboxPresetLabel(preset, presetsService) {
  if (typeof preset !== 'string' || preset.length === 0) return undefined;
  const builtin = DSH_SANDBOX_PRESET_LABELS[preset];
  if (preset === 'auto' || preset === 'custom') return builtin;
  let name = preset;
  try {
    const option =
      presetsService && typeof presetsService.optionOf === 'function' ? presetsService.optionOf(preset) : undefined;
    if (option && typeof option.name === 'string' && option.name.length > 0) name = option.name;
  } catch {
    name = preset;
  }
  if (builtin !== undefined && (name === preset || name === builtin)) return builtin;
  return name;
}

/** Build the protocol SandboxPolicy object from resolved DSH policy fields. */
export function buildSandboxPolicy({ mode, workspaceRoot, approval, preset, presets, presetsService }) {
  if (typeof mode !== 'string' || mode.length === 0) return null;
  const policy = { mode, modeLabel: sandboxModeLabel(mode) };
  if (typeof workspaceRoot === 'string' && workspaceRoot.length > 0) policy.workspaceRoot = workspaceRoot;
  if (typeof approval === 'string' && approval.length > 0) {
    policy.approval = approval;
    policy.approvalLabel = sandboxApprovalLabel(approval);
  }
  if (typeof preset === 'string' && preset.length > 0) {
    policy.preset = preset;
    policy.presetLabel = sandboxPresetLabel(preset, presetsService);
  }
  if (Array.isArray(presets)) policy.presets = presets;
  // v1.3 hosts expose the policy read-only; no host has a trivial safe setter.
  policy.editable = false;
  return policy;
}

/** Fold DSH's durable permission events; the last event of each type wins. */
export function sandboxKnobsFromEvents(events) {
  if (!Array.isArray(events)) return undefined;
  const knobs = {};
  for (const event of events) {
    if (!event || typeof event !== 'object') continue;
    const data = event.data && typeof event.data === 'object' ? event.data : {};
    if (event.type === 'permission/preset' && typeof data.preset === 'string' && data.preset.length > 0) knobs.preset = data.preset;
    else if (event.type === 'sandbox/mode' && typeof data.mode === 'string' && data.mode.length > 0) knobs.mode = data.mode;
    else if (event.type === 'approval/policy' && typeof data.policy === 'string' && data.policy.length > 0) knobs.approval = data.policy;
  }
  return knobs;
}

/** Advertised permission presets in host order, with display labels. */
export function sandboxPresetOptions(presetsService) {
  try {
    const catalog = typeof presetsService?.catalog === 'function' ? presetsService.catalog() : undefined;
    if (!Array.isArray(catalog?.options)) return undefined;
    const options = [];
    for (const option of catalog.options) {
      if (!option || typeof option.value !== 'string' || option.value.length === 0) continue;
      const optionName = typeof option.name === 'string' && option.name.length > 0 ? option.name : undefined;
      const label =
        optionName !== undefined && optionName !== option.value
          ? optionName
          : sandboxPresetLabel(option.value, presetsService);
      const entry = { id: option.value, label };
      if (typeof option.description === 'string' && option.description.length > 0) entry.description = option.description;
      options.push(entry);
    }
    return options;
  } catch {
    return undefined;
  }
}

/**
 * Match effective sandbox+approval knobs to an advertised preset in DSH
 * derive order: a still-matching last selection wins, otherwise the first
 * configured preset whose bundle matches, otherwise `custom`.
 */
export function matchSandboxPreset(presetsService, mode, approval, preferred) {
  if (!presetsService || typeof presetsService.resolve !== 'function') return preferred;
  let names = [];
  try {
    const catalog = typeof presetsService.catalog === 'function' ? presetsService.catalog() : undefined;
    if (Array.isArray(catalog?.options)) {
      names = catalog.options
        .map((option) => (option && typeof option.value === 'string' ? option.value : undefined))
        .filter((name) => typeof name === 'string' && name.length > 0);
    }
  } catch {
    names = [];
  }
  const order = [];
  if (typeof preferred === 'string' && preferred.length > 0) order.push(preferred);
  for (const name of names) if (!order.includes(name)) order.push(name);
  for (const name of order) {
    try {
      const spec = presetsService.resolve(name);
      if (spec && spec.sandbox === mode && spec.approval === approval) return name;
    } catch {
      // unknown or not-live preset: try the next advertised option
    }
  }
  return 'custom';
}
