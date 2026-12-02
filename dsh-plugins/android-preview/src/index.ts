/**
 * dsh-android-preview — see package.json description.
 *
 * STATUS: Slice 0 scaffold. The plugin shape follows the Cordis convention
 * (name + apply(ctx, config)); real service/tool registrations are added in
 * Slice 2 against the pinned dsh version's typed context. Do not publish.
 */

export const name = 'dsh-android-preview'

export interface Config {
  // populated in Slice 2; keep every option mirrored in the native Settings UI
}

// deliberately untyped ctx until the pinned dsh version fixes the plugin API surface
export function apply(ctx: any, config: Config = {}) {
  ctx.logger?.('android-preview')?.info?.('dsh-android-preview scaffold mounted')
  // TODO(slice-2): registrations go here, wrapped in ctx.effect() so they
  // unwind cleanly when the plugin unloads (dsh hot-reload contract).
}
