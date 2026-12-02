# `android-acp` — dsh profile for the Android harness

Template for the profile the app installs into `$DSH_HOME/profiles/android-acp`
inside the Ubuntu rootfs. A dsh **profile** is a named composition: ordered
bundles + out-of-tree plugins + `cordis.patch.yml` overrides.

Composition (applied by `RuntimeInstaller` at runtime setup):

1. `dsh-base` — model adapters, tools, persistence, approval policy, settings,
   credentials (includes the DeepSeek account service).
2. `dsh-acp-app` — the automation-only ACP server (JSON-RPC over stdio) the
   native `AcpRuntimeBridge` speaks to.
3. The `dsh-android-*` plugin pack from `dsh-plugins/`, installed via
   `dsh plugin` at pinned versions. This includes the REA-style tool surface:
   `dsh-android-rea` (`rea_capabilities`, `rea_analyze`) and
   `dsh-android-dev` (`dev_build`, `dev_test`, `dev_lint`, `dev_git`,
   `dev_search`, `dev_tree`, `dev_format`, `dev_run`, `dev_deps`, `dev_apk`,
   `dev_logs`, `dev_server`, `dev_profile`). Both share one contract: bounded
   wall-clock budget, capped output, read/write approval class.
4. `cordis.patch.yml` (this directory) — overrides generated/merged by the
   native Settings UI: permission mode, budgets, provider routes, plugin
   toggles. HMR stays off.

The app regenerates `$DSH_HOME/settings.yaml` (default model, provider routes)
from native Settings; API keys travel only in the spawn environment, never in
files inside the rootfs.

Claude Code does **not** use this profile — it is a separate engine driven by
`ClaudeRuntimeBridge` (stream-json CLI mode).
