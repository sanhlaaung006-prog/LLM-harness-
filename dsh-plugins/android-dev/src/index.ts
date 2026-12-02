/**
 * dsh-android-dev — on-device dev tools for the agent, in the REA spirit.
 *
 * REA (dsh-android-rea) proved the pattern: instead of letting the agent
 * improvise shell pipelines, give it small, bounded, approval-classed tools
 * that run inside the Ubuntu runtime and return capped, structured output.
 * This plugin extends that pattern to everyday dev work:
 *
 *   dev_build(task?)              -> Gradle assemble/compile; exit code + tail
 *   dev_test(task?)               -> unit tests; pass/fail counts + failures
 *   dev_lint()                    -> ktlint/detekt/eslint; findings list
 *   dev_git(op, args?)            -> status/diff/log/branch (commit needs approval)
 *   dev_search(query, glob?)      -> ripgrep search with result caps
 *   dev_tree(depth?, glob?)       -> project tree with depth/file caps
 *   dev_format()                  -> ktfmt/prettier; files changed
 *   dev_run(command, timeoutMs?)  -> run a script (python/node/sh), capped output
 *   dev_deps()                    -> dependency audit (gradle deps / npm audit)
 *   dev_apk()                     -> assemble debug APK; path + size
 *   dev_logs(lines?)              -> tail app/runtime logs
 *   dev_server(action, port?)     -> start/stop a dev server, report port
 *   dev_profile()                 -> build times, APK size, rootfs size snapshot
 *
 * Execution routes through android-shell's control channel (same channel as
 * rea_analyze): every call carries a wall-clock budget, output is truncated
 * to maxOutputBytes, and mutating tools (dev_format, dev_git commit,
 * dev_server start) are approval-gated by android-policy. Read-only tools
 * are approval-free.
 *
 * STATUS: Slice 0 scaffold; registrations land in Slice 2 against the pinned
 * dsh version's tool-registry API, alongside dsh-android-rea.
 */

export const name = 'dsh-android-dev'

export interface Config {
  /** Hard cap on output bytes returned to the model per call. */
  maxOutputBytes?: number
  /** Default wall-clock budget per call (ms). */
  defaultTimeoutMs?: number
  /** Max ripgrep results per dev_search call. */
  maxSearchResults?: number
}

export interface DevToolSpec {
  name: string
  /** 'read' = approval-free; 'write' = approval-gated by android-policy. */
  approvalClass: 'read' | 'write'
  /** Wall-clock budget (ms). */
  timeoutMs: number
  description: string
}

export const DEV_TOOLS: DevToolSpec[] = [
  { name: 'dev_build', approvalClass: 'read', timeoutMs: 600_000, description: 'Run a Gradle build task; returns exit code and output tail.' },
  { name: 'dev_test', approvalClass: 'read', timeoutMs: 600_000, description: 'Run unit tests; returns pass/fail counts and failing test names.' },
  { name: 'dev_lint', approvalClass: 'read', timeoutMs: 300_000, description: 'Run ktlint/detekt/eslint; returns findings (file:line + rule).' },
  { name: 'dev_git', approvalClass: 'read', timeoutMs: 60_000, description: 'Git status/diff/log/branch. commit/push are write-class and approval-gated.' },
  { name: 'dev_search', approvalClass: 'read', timeoutMs: 60_000, description: 'Ripgrep code search with result and file-size caps.' },
  { name: 'dev_tree', approvalClass: 'read', timeoutMs: 30_000, description: 'Project tree with depth and file-count caps.' },
  { name: 'dev_format', approvalClass: 'write', timeoutMs: 300_000, description: 'Run ktfmt/prettier over the workspace; returns files changed.' },
  { name: 'dev_run', approvalClass: 'write', timeoutMs: 120_000, description: 'Run a script (python/node/sh) with a wall-clock budget; capped output.' },
  { name: 'dev_deps', approvalClass: 'read', timeoutMs: 300_000, description: 'Dependency audit: gradle dependency report or npm audit summary.' },
  { name: 'dev_apk', approvalClass: 'read', timeoutMs: 900_000, description: 'Assemble a debug APK; returns path, size, and SHA-256.' },
  { name: 'dev_logs', approvalClass: 'read', timeoutMs: 30_000, description: 'Tail app/runtime logs (last N lines, capped).' },
  { name: 'dev_server', approvalClass: 'write', timeoutMs: 60_000, description: 'Start/stop a dev server in the runtime; reports the bound port.' },
  { name: 'dev_profile', approvalClass: 'read', timeoutMs: 60_000, description: 'Perf snapshot: last build times, APK size, rootfs size, free disk.' },
]

export function apply(ctx: any, config: Config = {}) {
  ctx.logger?.('android-dev')?.info?.('dsh-android-dev scaffold mounted')
  // TODO(slice-2): register DEV_TOOLS via ctx.effect(), routing execution
  // through android-shell's control channel with per-tool budgets/caps.
}
