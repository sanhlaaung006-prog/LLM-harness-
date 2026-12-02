/**
 * dsh-android-rea — agent-facing REA tools.
 *
 * The native app ships an on-device REA companion (OnDeviceRea) that runs
 * analysis commands inside the Ubuntu runtime and emits evidence.json with
 * size limits. This plugin registers dsh tools so the agent can request an
 * analysis instead of improvising shell pipelines:
 *
 *   rea_capabilities()                -> installed companion version + modes
 *   rea_analyze(path, mode)           -> bounded evidence JSON for a workspace file
 *
 * Both calls route through the harness control channel to the native side,
 * which enforces target-size and evidence-size limits and the approval class
 * (analysis is read-only but can be slow; policy treats it as a normal
 * approval-free read tool with a wall-clock budget).
 *
 * STATUS: Slice 0 scaffold; registrations land in Slice 2 against the pinned
 * dsh version's tool-registry API.
 */

export const name = 'dsh-android-rea'

export interface Config {
  /** Hard cap on evidence bytes returned to the model (native side truncates too). */
  maxEvidenceBytes?: number
}

export function apply(ctx: any, config: Config = {}) {
  ctx.logger?.('android-rea')?.info?.('dsh-android-rea scaffold mounted')
  // TODO(slice-2): register rea_capabilities / rea_analyze tools via ctx.effect().
}
