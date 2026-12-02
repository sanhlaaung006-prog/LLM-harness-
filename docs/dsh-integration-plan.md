# Integration Plan — AndroidHarness + Mobile-Harness UI over a DeepSeek Harness engine

Product definition confirmed with the user: **a DeepSeek Harness (dsh) with custom
settings and plugins**, wearing the native interface/skin of AndroidHarness and
Mobile-Harness, running in a single APK with the built-in Ubuntu terminal runtime.

All three upstreams were cloned and inspected (2026-12-02).

---

## 1. The upstream projects (verified)

| Project | Repo | License | What we take |
|---|---|---|---|
| **AndroidHarness** | `Sanuu7/AndroidHarness` | MIT | Native UI patterns and skin: chat with tool cards, code editor, side-by-side diff viewer, settings surfaces, skills system, GitHub integration, secret redactor, permission modes |
| **Mobile-Harness** | `techjarves/Mobile-Harness` | MIT | The app skeleton: Kotlin/Compose app with PRoot **Ubuntu 20.04 arm64 subsystem**, `RuntimeInstaller` (rootfs bootstrap, Node.js, git), `AgentDriver`/`RuntimeBridge` abstraction, an existing **`DshRuntimeBridge`**, workspace checkpoints, Keystore-backed provider profiles, web preview WebView |
| **DeepSeek Harness (dsh)** | `deepseek-ai/deepseek-harness` | MIT | The agent engine itself: Cordis plugin runtime, profiles (`web`, `headless`, `sdk`, `sdk-minimal`, `acp`), tools, session log, sandbox/approval policy, MCP client |

License compatibility is clean: everything is MIT. PRoot (GPL) is already handled by
Mobile-Harness as a separately-executed binary. Obligations: keep copyright notices,
carry `THIRD_PARTY_NOTICES`, respect DeepSeek's `BRAND_GUIDELINES.md` (our app is a
*derived product*, not "DeepSeek Harness" — name it accordingly), and note that
`deepseek-ai/deepseek-harness` accepts no external PRs — customization happens through
**their supported mechanism: profiles and plugins**, which is exactly what we want anyway.

---

## 2. Architecture: who owns what

```mermaid
flowchart TD
    subgraph APK [Native APK — Kotlin / Compose]
        UI[Skin: AndroidHarness-style chat, tool cards, editor, diff, terminal]
        SET[Native Settings → generates dsh settings.yaml + patches]
        APPR[Native approval sheets]
        RI[RuntimeInstaller: rootfs + Node + pinned dsh]
        ACPC[ACP client - JSON-RPC over stdio]
    end

    subgraph UBUNTU [Ubuntu 20.04 rootfs via PRoot]
        DSH[dsh --profile android-acp]
        PLUG[Custom plugin pack: dsh-android-*]
        TOOLS[bash, git, node, python, apt]
        WORK[/home/user/work — projects/]
    end

    UI --> ACPC
    APPR --> ACPC
    ACPC -->|sessions, prompts, tool events, permissions, cancel| DSH
    DSH --> PLUG --> TOOLS
    DSH --> WORK
    RI --> UBUNTU
    SET -->|writes $DSH_HOME config| DSH
    UI -. direct file I/O: editor, diffs, checkpoints .-> WORK
```

- **Mobile-Harness is the fork base** (it already has the PRoot subsystem, installer,
  driver abstraction and a dsh driver). AndroidHarness components are ported in for the
  richer UI skin and workflow features.
- **dsh is the brain.** We do not reimplement an agent loop in Kotlin. The native app is
  the control plane: rendering, approvals, settings, lifecycle, files.
- **Our product identity** = custom dsh profile + plugin pack + native skin.

---

## 3. The single biggest upgrade over upstream: ACP instead of stdout scraping

Mobile-Harness's `DshRuntimeBridge` (1,200 lines) runs
`dsh --profile headless "<task>"` per turn and parses merged stdout by the `dsh:`
diagnostic prefix. That costs: no structured tool events, no mid-run approvals, no
session resume, fragile parsing across dsh releases.

dsh ships an **`acp` profile**: an automation-only Agent Client Protocol server over
JSON-RPC stdio that supports exactly our needs —

- create / list / **resume** / close persistent sessions;
- send text and image prompts;
- receive **semantic updates** (tool calls, reasoning, results) → rendered as native
  AndroidHarness-style tool cards instead of parsed text;
- **permission prompts** surfaced over the wire → answered by our native approval
  sheets (this is where the policy design from the main doc plugs in);
- cancellation without killing the process.

So the fork replaces `DshRuntimeBridge`'s process-per-turn model with a persistent
`dsh --profile <ours>` ACP server per project, spoken to over stdin/stdout of the PRoot
process. The existing `RuntimeBridge` interface in Mobile-Harness stays; only the
implementation changes.

Fallback: keep the headless one-shot path as a degraded mode for dsh versions where ACP
breaks (dsh is developer-preview; **pin the dsh version** in `RuntimeInstaller` and
upgrade deliberately, never `@latest`).

---

## 4. "Custom settings and plugins" — concretely

dsh composition model (from `docs/architecture.md`): a **profile** is a named bundle
stack in `$DSH_HOME/profiles/<name>` plus out-of-tree plugins plus `cordis.patch.yml`;
patch layers override by id. Custom plugins install via `dsh plugin`.

### Our profile: `android-acp`

Stacks `dsh-base` + `dsh-acp-app` + our plugin pack; HMR off; sandbox/approval policy
tuned for the PRoot environment.

### Our plugin pack (installed into the profile by `RuntimeInstaller`)

| Plugin | Purpose |
|---|---|
| `dsh-android-shell` | Wraps the shell tool: caps build parallelism by default (phantom-process killer), detects children killed with SIGKILL/137 and reports a structured "Android killed the build" error instead of letting the model loop |
| `dsh-android-policy` | Maps dsh's approval policy to our native permission modes (confirm-all / confirm-risky / full-auto), confines writes to `/home/user/work`, blocks credential-file reads by default |
| `dsh-android-preview` | Detects dev servers started in the guest and emits an event the native app turns into a "Open preview" WebView card (Mobile-Harness feature, made agent-aware) |
| `dsh-android-device` | Optional, ported from AndroidHarness ideas: expose device-side tools (logcat reading, APK build/install helpers) as dsh tools with explicit approval classes |
| `dsh-android-skills` | Mounts the AndroidHarness markdown skill library (MIT) as dsh skills |
| `dsh-android-account` | Bridges dsh's `account` Remote namespace (sign-in, state, profile, balance, notifications) to the native app — see Section 4a |
| `dsh-android-rea` | Exposes the on-device REA (reverse-engineering/analysis) companion as agent tools: `rea_capabilities` and `rea_analyze` (bounded evidence JSON for a workspace artifact). The native `OnDeviceRea` runner and `ReaWorkspace` UI from the fork base stay; this plugin makes REA available to the agent, not just the human |
| `dsh-android-dev` | **REA-style dev tools** for everyday work: `dev_build`, `dev_test`, `dev_lint`, `dev_git`, `dev_search`, `dev_tree`, `dev_format`, `dev_run`, `dev_deps`, `dev_apk`, `dev_logs`, `dev_server`, `dev_profile`. Same contract as REA: bounded wall-clock budget, output capped at 32 KB, approval class per tool (read = free, write = `android-policy` gate). Native execution lives in `OnDeviceDevTools.kt`; the human-facing twin is the **Dev Console** screen |

Further agent tools ride on what the stack already provides rather than new
plugins: dsh base ships file/search/shell/web/subagent/MCP tools; the app's
managed MCP servers (`ManagedMcpServers`) let users attach arbitrary extra
tools; and the AndroidHarness skill library covers workflow guidance. New
native-backed tools (logcat, APK build/install) belong in `dsh-android-device`.

### Unified API key vault (implemented)

One native screen (Settings → **API keys**) manages every provider key for both
engines, on top of the fork base's Keystore AES-GCM `ApiKeyVault` (multi-key
pools, active-key selection, encrypted backup):

- per-provider key pools with label, masked storage, activate/delete;
- engine badges showing where a key applies (DeepSeek Harness · Claude Code);
- the same pool feeds both engines — an OpenRouter key entered once serves
  either; keys are injected into engine processes only via spawn environment;
- provider set extended with **Orca** (`ProviderKind.ORCA`, Anthropic-compatible
  router, user-supplied base URL, selectable wire protocol for dsh routes)
  alongside OpenRouter/DeepSeek/Anthropic/Kimi/NIM/custom;
- DeepSeek **account sign-in stays separate** (Section 4a) — it is a grant in
  dsh's credential store, not an API key in the vault.

### 4a. DeepSeek account sign-in — native support (required feature)

dsh has first-class **DeepSeek account auth**, separate from API keys, implemented in
`packages/account` (`dsh-deepseek-account`, `dsh-deepseek-auth`) on top of the
credential store in `packages/credentials`. Verified contract from
`docs/subsystems/account.md`:

- `startSignIn(client, callbackOrigin, loginSource)` opens **browser authorization
  (PKCE)**; `callbackOrigin` is a browser-accessible **loopback HTTP origin** that
  receives the OAuth redirect. `cancelSignIn(attemptId)` cancels an attempt.
- The grant is stored in dsh's local credential store; requests to the configured
  `inferenceOrigin` carry it as `x-dsh-auth-token`. Consumers never read the raw
  token. An HTTP 401 triggers `reject()`, which removes the grant.
- `ctx.deepseekAuth` **orders account sign-in vs. API key by billing** for every
  DeepSeek request — both can coexist; sign-out retains API keys.
- Client-safe Remote namespace (no credentials): `getState`, `watch` (streaming,
  includes login progress), `getProfile`, `getBalance` (recharge + bonus wallets,
  currency and decimal strings), `getNotifications` / `getNotificationContent` /
  `reportNotificationEvent` (localized via `x-client-locale`), `watchExpiry`
  (`session-expired` events), `signOut`, and `hasRunningAccountTasks()` to warn
  when sign-out would interrupt running work.

**The Android wrinkle:** our agent channel is the ACP profile, which is
*automation-only* — it does not expose the account namespace. The account surface
normally belongs to the web UI's RPC. So the native app needs its own path to it.

**Design:**

1. **`dsh-android-account` plugin** (in our `android-acp` profile) exposes the
   existing `account` Remote namespace over the app's control channel (local
   HTTP/WS endpoint bound to 127.0.0.1, or a second stdio pipe) — a thin bridge,
   no reimplementation; "everything is a plugin" makes this a supported extension
   point.
2. **Sign-in flow on Android:**
   - Native Settings → "Sign in with DeepSeek" calls `startSignIn` through the
     bridge, with `callbackOrigin` = the loopback origin the bridge serves
     (PRoot does not isolate the network namespace, so the device browser can
     reach `http://127.0.0.1:<port>`).
   - The app opens the authorization URL in **Chrome Custom Tabs** (system
     browser, per OAuth best practice — never a WebView).
   - DeepSeek redirects to the loopback callback; dsh completes the PKCE
     exchange and stores the grant; the native app observes completion through
     the `watch` stream and returns the user to Settings.
   - App handles the browser round-trip lifecycle (user may switch apps;
     the foreground service keeps dsh alive during the attempt).
3. **Native account UI** (AndroidHarness-style Settings section):
   - Account card: profile, signed-in state (live via `watch`).
   - **Balance display**: recharge + bonus wallets as reported by `getBalance`.
   - DeepSeek notifications surfaced natively (`getNotifications`, with
     `displayed` / `cta_clicked` / `dismissed` events reported back).
   - Sign-out with the `hasRunningAccountTasks()` confirmation warning.
   - `watchExpiry` → native "session expired, sign in again" prompt.
4. **Billing selector:** per dsh's `deepseekAuth` ordering, Settings shows which
   credential a DeepSeek request will bill (account vs. API key) and lets the
   user switch; other providers keep plain API keys.
5. **Keyless/anonymous tier:** dsh ships `identity/anonymous-user-id`;
   AndroidHarness additionally has a keyless built-in provider. Keep "works
   before any sign-up" as a first-run path, with account sign-in as the upgrade.
6. **Storage caveat (inherited from the runtime design):** the grant lives in
   dsh's credential store inside the rootfs — app-private but same-UID as
   everything the agent runs. Keep the main doc's rule: workspace commands are
   policy-gated; disclose that on-device agent code shares the app sandbox.
   Exclude the credential store from backups unless the user opts into an
   encrypted backup (Mobile-Harness's password-protected backup already models
   this).

**Contract-test this surface** against the pinned dsh version: sign-in happy path,
cancel, 401 → grant removal, expiry event, sign-out during a running task. It is
preview software and the account wire is a moving target.

### 4b. Token gates — the third auth pillar (implemented: Qwen)

Besides (1) DeepSeek account sign-in and (2) API keys, the harness supports
**token gates**: automatic acquisition and refresh of bearer tokens from free
or subscription account flows, with zero manual key handling.

| Gate | Flow | Status |
|---|---|---|
| **Qwen** (`QwenTokenGate`) | OAuth 2.0 device flow + PKCE against `chat.qwen.ai` (same public client as the official Qwen Code CLI); OpenAI-wire tokens for the account `resource_url` (default `portal.qwen.ai/v1`, model `qwen3-coder-plus`, free daily quota) | Implemented |
| **Cookie sessions** (`CookieSessionGate`) | WebView login → the gate automatically pulls the provider's session cookie from the WebView cookie jar (no copy/paste). Providers: Claude (`sessionKey`), ChatGPT (`__Secure-next-auth.session-token`), Gemini (`__Secure-1PSID`/`__Secure-1PSIDTS`), Perplexity (`__Secure-next-auth.session-token`), Kimi (`kimi-auth`), Copilot (`_U`) | Implemented (capture + storage + auto-refresh); per-provider web-protocol adapters are future work |
| Static tokens | Any pasted bearer token in a provider's key pool (Claude subscription token, gateway session tokens) — stored like keys, injected at spawn | Already supported by the vault |
| Future gates | Other device-flow providers can reuse the same pattern (gate class + card in API keys screen) | — |

Mechanics (all automatic after the one-tap sign-in):

- **Sign-in:** API keys screen → Qwen card → one tap. The app starts the
  device flow, opens the confirmation page in the browser with the user code,
  and polls (`authorization_pending` / `slow_down` respected) until the grant
  lands. Credentials are stored encrypted in the Keystore vault
  (`QWEN_OAUTH_STATE`), access token mirrored into the normal provider pool.
- **Auto-refresh:** every engine launch resolves secrets through a token-gate
  aware lookup (`MainViewModel.secretForProfile`); a Qwen token within 5
  minutes of expiry is refreshed transparently with the refresh token. A
  rejected refresh clears the grant and surfaces "sign in again" (mirroring
  Qwen Code's behavior); a transient network failure falls back to the last
  token.
- **Engine scope:** Qwen is OpenAI-wire, so it is offered to DeepSeek Harness
  (`mh-qwen` route, `openai-completions`) and excluded from Claude Code's
  provider picker (Anthropic wire only).
- **Cookie session mechanics:** API keys screen → provider card → one tap
  opens the login page in a WebView (`CookieLoginScreen`); the gate polls the
  cookie jar every second and captures the session cookie the moment sign-in
  completes. The encrypted vault snapshot (`COOKIE_SESSION_<PROVIDER>`) is
  what the PRoot engine reads (it cannot see Android's cookie jar);
  `ensureFreshTokenBlocking` re-pulls from the jar on every use, so sessions
  stay fresh with zero user action. WebView cookies persist across restarts —
  re-login is only needed after sign-out (which expires the WebView cookie
  too) or provider-side expiry. Caveat: Google may block Gemini login inside
  a WebView ("browser not supported"); if so, that provider's gate needs a
  different capture path. Each `ProviderDef` carries the web API base URL and
  an optional `enginePoolId` so future web-protocol adapters can consume the
  captured sessions with one-line wiring.

### Settings flow

Native Compose Settings (AndroidHarness-style screens) are the single source of truth;
on change the app regenerates `$DSH_HOME/settings.yaml` + profile patches:

- provider routes and model selection (DeepSeek-native key first-class; any
  OpenAI-compatible endpoint, Anthropic, Gemini as dsh providers);
- API keys stay in Keystore; injected into the dsh process **environment** at spawn
  (per upstream convention: `DEEPSEEK_API_KEY`, shared key var for custom routes) and
  never written to disk in the rootfs;
- permission mode, tool budgets, context limits → patch overlays;
- plugin enable/disable toggles → patch rows, applied on next session start.

---

## 5. Fork plan and repo layout

Work happens in this repository; upstreams are referenced, not vendored wholesale
(deepseek-harness alone is ~291 MB — we install the published `@deepseek-ai/dsh` npm
package at a pinned version inside the rootfs instead of building from source).

```text
app/                        Fork of Mobile-Harness app module (renamed package)
  .../runtime/              RuntimeInstaller (extended), AcpRuntimeBridge (new),
                            HeadlessDshBridge (fallback, from upstream)
  .../ui/                   Merged skin: Mobile-Harness screens + ported
                            AndroidHarness editor, diff viewer, tool cards, settings
dsh-plugins/                TypeScript workspace: dsh-android-* plugin pack
  android-shell/  android-policy/  android-preview/  android-device/  android-skills/
profiles/android-acp/       Profile template + cordis.patch.yml shipped as app assets
docs/                       These design docs
THIRD_PARTY_NOTICES.md      MIT notices for AndroidHarness, Mobile-Harness, dsh; PRoot GPL notice
```

Attribution: keep upstream copyright headers in ported files; `THIRD_PARTY_NOTICES.md`
lists each project, license, and what was derived.

### Port list from AndroidHarness (UI/skin)

1. Chat screen with streaming + collapsible tool cards and thinking blocks.
2. Code editor (syntax highlighting, search/replace, encoding-preserving saves).
3. Side-by-side diff viewer + per-chat change tracking/undo.
4. Settings information architecture (providers, models, permission modes, redaction).
5. Secret redactor applied to anything model-bound from the native side.
6. Skills browser (backed by `dsh-android-skills`).

### Kept from Mobile-Harness

Rootfs installer + guided setup UX, PRoot session management, project model,
checkpoints, preview WebView, backup/restore, F-Droid-friendly packaging.

### Dropped/changed

- **Claude Code stays as an optional second engine** (decision 2026-12-02; see
  Section 5a). Antigravity / Hermes drivers → out of scope initially (the
  `AgentDriver` registry stays, so they can return later).
- Headless stdout parsing → ACP (Section 3), for the dsh engine only; Claude Code
  keeps the upstream stream-json CLI bridge.
- App identity, package name, icons → new brand (not "DeepSeek", per brand guidelines).

---

## 5a. Two engines, one harness: DeepSeek Harness (primary) + Claude Code (optional)

Mobile-Harness's `AgentRegistry` already models exactly this: per-project engine
selection with per-engine provider sets (`providersForAgent`). We keep it with two
entries at launch:

| | **DeepSeek Harness (`dsh`)** — primary | **Claude Code** — optional |
|---|---|---|
| Process in rootfs | Persistent `dsh --profile android-acp` ACP server | `claude` CLI per turn, `--output-format stream-json` |
| Bridge | `AcpRuntimeBridge` (new) | `ClaudeRuntimeBridge` (kept from upstream, hardened) |
| Install | Pinned `@deepseek-ai/dsh` npm version via `RuntimeInstaller` | Pinned `@anthropic-ai/claude-code` npm version, installed on demand when the user enables the engine |
| Customization | Our profile + `dsh-android-*` plugin pack | `settings.json` + hooks; no plugin runtime — keep customization minimal |
| Structured events | ACP semantic updates → native tool cards, permission prompts → native approval sheets | stream-json events → tool cards; approvals via Claude Code permission prompts mapped to native sheets where the wire allows |

### Auth matrix (per the product decision)

| Engine | Primary auth | Also supported |
|---|---|---|
| DeepSeek Harness | **DeepSeek account sign-in** (browser PKCE, Section 4a) — the flagship flow | API keys: DeepSeek native (`DEEPSEEK_API_KEY`), OpenRouter/Orca/any compatible route via dsh provider config (`settings.yaml` routes; key in spawn env). dsh's `deepseekAuth` orders account vs. key by billing |
| Claude Code | **API keys**: `ANTHROPIC_API_KEY`, or gateway routing via `ANTHROPIC_BASE_URL` + auth token for Anthropic-wire-compatible providers (OpenRouter, Orca, LLM routers, Kimi-style endpoints — upstream already models these as `ProviderKind`s) | Claude account OAuth (`claude.ai` subscription login) where the CLI supports it non-interactively; upstream Mobile-Harness already carries this flow, so keep it behind the same engine settings |

Caveat to encode in Settings UX: Claude Code speaks the **Anthropic Messages wire**.
A gateway only works if it exposes that wire (OpenRouter does on its Anthropic-
compatible endpoint; pure OpenAI-wire providers need a translation route and should
be marked unsupported rather than half-working). Provider pickers are therefore
**per-engine filtered** — exactly what upstream's `providersForAgent` does.

### UX rules

- Engine is a per-project choice (project card shows engine badge); default: dsh.
- One shared native skin for both: same chat, tool cards, diff review, checkpoints,
  terminal handoff. Engine differences surface only in Settings and capability
  flags (`AgentCapability`), e.g. session resume (dsh ACP: yes; Claude Code:
  via `--resume` where available).
- Keys are stored once in the native Keystore vault and injected per-engine at
  spawn; the same OpenRouter key can serve both engines without re-entry.
- Claude Code is **not installed by default** — enabling the engine triggers its
  pinned install into the rootfs (keeps first-run setup small and avoids shipping
  a second agent nobody asked for).

## 5b. Long runs: context compaction and aggressive cache clearing (implemented)

Long agent runs die on two things — the context window and the filesystem.
Both are handled natively, before the engine is even launched.

### Context compaction (`ContextCompactor.kt`)

Runs in `MainViewModel.maybeCompactContext()` immediately before each prompt
is handed to the bridge, so the history the engine sees is always compacted.
Three tiers, applied only when estimated usage exceeds 70 % of the budget:

1. **Delete tool output** — `workItems` (tool results/activity detail) are
   stripped from every message outside the newest 6. Tool output is usually
   the bulk of a long session.
2. **Summarize** — everything older than the newest 6 is folded into one
   `⟦Earlier conversation compacted…⟧` message. The summary is produced by
   the *same* provider/profile the chat is using (`ProviderApiClient.summarize`,
   protocol-aware: Anthropic `x-api-key`+`anthropic-version`, OpenAI chat,
   OpenAI responses), with an offline extractive fallback if that call fails.
3. **Hard delete** — if still over budget, the summary is truncated and the
   recent window loses its tool output too.

Recent turns always survive verbatim so the agent never loses the current
thread. The compacted history is persisted (`AppPreferences.saveMessages`),
and both bridges' `buildContextPrompt` keep summary messages even when they
would otherwise be filtered as noise.

Controls: Settings → Diagnostics → **Context compaction** card (toggle,
budget chips 60k/120k/200k/400k, usage bar, "Summarize now", "Prune tool
output", "Delete chat history"), plus a compact meter above the chat with a
one-tap **Compact** action. Tokens saved are accumulated in
`AppPreferences.tokensSavedTotal` and shown in Settings.

### Aggressive cache clearing (`MainViewModel.aggressiveCacheClear`)

One button (Settings → Diagnostics → **Aggressive cache clear**) deletes every
rebuildable artifact: the whole `cacheDir` (runtime output logs, dev-tool logs,
REA job dirs), temp dirs, terminal scrollback, build log, logcat buffer, and
folder-metadata caches. It refuses to run while anything is building or
running, never touches workspace sources, chats, or credentials, and reports
the bytes freed.

## 6. Risks specific to this stack

1. **dsh is developer preview with breaking changes promised.** Mitigation: pinned
   version in the installer, contract tests against the ACP wire, fallback bridge.
2. **Node version.** Current dsh declares Node ≥ 24.9; the rootfs must ship a matching
   arm64 Node build (Ubuntu 20.04 apt won't have it — installer fetches official
   arm64 tarball, as Mobile-Harness already does for Node LTS). Verify glibc 2.31
   compatibility of Node 24 arm64 builds early; if incompatible, move the rootfs to
   Ubuntu 24.04 — decide in the first spike.
3. **dsh's own sandbox (Landlock) likely unavailable under PRoot/Android kernels.**
   Run dsh with sandboxing expectations downgraded explicitly; our `dsh-android-policy`
   plugin + native approvals are the control layer. Never present dsh's sandbox as
   active when the kernel can't support it.
4. **Phantom process killer** now applies to dsh (Node), its tool subprocesses, and
   PRoot simultaneously — the 32-process budget is shared. The `dsh-android-shell`
   parallelism caps are load-bearing, not cosmetic.
5. **Performance:** Node under PRoot ptrace on a phone. The ACP server is long-lived
   (amortizes startup), but first-token latency and memory (Node heap ~200–400 MB)
   need measuring on mid-range devices in the spike.

---

## 7. Delivery slices (revised for this stack)

- **Slice 0 — Spike (go/no-go):** Mobile-Harness fork builds and runs as-is on a
  physical arm64 device; pinned dsh installs and completes a headless turn inside the
  rootfs; `dsh --profile acp` round-trips a session over stdio from Kotlin; Node
  version/glibc question settled; memory + latency measured.
- **Slice 1 — ACP bridge + native skin:** `AcpRuntimeBridge` with structured tool
  cards (ported AndroidHarness chat UI), native approval sheets answering ACP
  permission prompts, session resume across app restarts.
- **Slice 2 — Custom plugins + settings + account:** `dsh-android-shell`,
  `dsh-android-policy`, `dsh-android-account` with native DeepSeek sign-in
  (Custom Tabs + loopback PKCE callback), account card with balance and
  notifications, settings → `settings.yaml`/patch generation, provider/key
  management, pinned-version upgrade flow for dsh.
- **Slice 3 — Full skin + workflow:** editor, diff viewer, checkpoints wired to
  per-session change tracking, preview plugin, skills, GitHub flows; **Claude Code
  optional engine** (on-demand pinned install, hardened `ClaudeRuntimeBridge`,
  per-engine provider filtering and key reuse).
- **Slice 4 — Polish/release:** rebrand, THIRD_PARTY_NOTICES, F-Droid/GitHub release
  pipeline, device support matrix, docs.

**Shipped ahead of the slices** (native side already in the fork, waiting only on
Slice 2's agent registration): unified API-key vault, Qwen token gate, cookie
session gates, **Dev Console + `dsh-android-dev`**, and **context compaction +
aggressive cache clearing** (Section 5b).
