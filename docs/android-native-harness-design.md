# Native Android LLM Coding Harness — Design

> **Direction update (2026-12-02):** the product is now defined as a fork of
> Mobile-Harness (app skeleton + PRoot Ubuntu runtime) with AndroidHarness UI/skin,
> driven by DeepSeek Harness (`dsh`) as the agent engine with custom settings and
> plugins. See `docs/dsh-integration-plan.md` (authoritative) and
> `docs/embedded-ubuntu-runtime.md` (runtime details). This document remains the
> reference for policy, approval UX, checkpoints, and testing principles.

## 1. Product definition

A native Android application for supervising coding agents, not merely chatting with a model.

A user can:

1. Create or import a project.
2. Connect a model provider.
3. Ask for a change, bug fix, explanation, or test run.
4. Watch the agent read/search files and request tool calls.
5. Review exact diffs and commands before approving them.
6. Run tests in an explicitly selected execution environment.
7. Inspect results, restore a checkpoint, and export or commit the work.

The human remains in control of writes, arbitrary command execution, network access, and Git publication.

### Product principles

- **Native Android control plane:** Kotlin, Jetpack Compose, Room, DataStore, and Android Keystore.
- **Supervised by default:** model output is untrusted input; it never directly executes anything.
- **Durable runs:** sessions and tool history survive UI destruction and process death.
- **Backend-neutral tools:** local and remote execution implement the same contract.
- **No fake sandbox claims:** an Android service or separate process is not, by itself, a security boundary.
- **Useful on a phone:** adaptive UI, bounded output, accessible approvals, and no assumption of a physical keyboard.

### Non-goals for the first release

- A full replacement for Android Studio or a desktop IDE.
- Unrestricted autonomous shell access.
- A plugin marketplace or arbitrary third-party tool loading.
- Multi-agent orchestration.
- Training or fine-tuning models on-device.
- Guaranteed support for every compiler/toolchain on every Android version.

---

## 2. Recommended technical direction

| Area | Recommendation |
|---|---|
| Language | Kotlin, coroutines, Flow, kotlinx.serialization |
| UI | Jetpack Compose, Material 3, adaptive navigation/list-detail layouts |
| Minimum SDK | 26 initially; revisit after runtime spikes |
| Target SDK | Current stable Android SDK required for the chosen distribution channel |
| Architecture | Unidirectional state flow with a durable agent state machine |
| Persistence | Room for projects/sessions/run events; DataStore for preferences |
| Secrets | Android Keystore-backed encryption; ciphertext in app-private storage |
| Networking | OkHttp or Ktor with streaming responses, cancellation, and strict timeouts |
| Editor | A maintained native Android code-editor component, isolated behind an interface |
| Git | Start with status/diff/export; add JGit or another implementation after compatibility testing |
| Background work | User-started foreground service for active runs; WorkManager for deferrable work |
| Execution | Pluggable backend; remote runner first, optional Termux/local runtime after validation |
| Build | Gradle version catalog, R8, ABI-aware packaging, Baseline Profiles when stable |

A native APK describes the application and control plane. It does **not** require every compiler to run inside the APK. The execution backend is a deliberate product and security choice.

---

## 3. System architecture

```mermaid
flowchart TD
    UI[Compose UI] --> VM[Feature ViewModels / State holders]
    VM --> AC[Agent Controller]

    AC --> SM[Run State Machine]
    AC --> ES[Room Session + Event Store]
    AC --> MG[Model Gateway]
    AC --> PE[Policy + Approval Engine]
    AC --> TR[Tool Router]

    MG --> MP[Model Provider APIs]

    TR --> WS[Workspace API]
    TR --> EB[Execution Backend API]

    WS --> LOCAL[App-private Workspace]
    WS --> SAF[SAF Import / Export]

    EB --> REMOTE[Remote Isolated Runner]
    EB --> TERMUX[Optional Termux Connector]
    EB --> EMBED[Experimental Embedded Runtime]
```

### Start with coarse modules

Avoid creating dozens of Gradle modules before the product loop works.

```text
app/
core/model/          Shared domain types and tool schemas
core/database/       Room entities, DAOs, migrations
core/security/       Keystore, redaction, encrypted settings
core/ui/             Theme and reusable Compose components
agent/               State machine, orchestration, policies, model gateway
workspace/           File operations, checkpoints, search, Git abstractions
runtime/api/         ExecutionBackend and streaming command contracts
runtime/remote/      Remote runner implementation
runtime/termux/      Optional on-device connector
feature/projects/
feature/session/
feature/editor/
feature/settings/
```

Split modules further only when build time, ownership, or test boundaries justify it.

---

## 4. Execution backends: the key decision

### Option A — Remote isolated runner: recommended default

The APK provides the native UI, agent orchestration, approvals, and session history. A user-selected runner clones/owns the remote workspace and executes commands.

**Advantages**

- Real Linux toolchains without fighting Android executable restrictions.
- Stronger isolation using containers or microVMs.
- Better support for builds, tests, language servers, and long-running tasks.
- Smaller APK and fewer ABI/toolchain compatibility problems.

**Costs**

- Requires connectivity and a runner the user trusts.
- Remote workspaces need a synchronization or remote-file model.
- A hosted service adds operational, abuse-prevention, and privacy obligations.

**Runner requirements**

- Non-root, ephemeral workload identity.
- CPU, memory, PID, disk, output, and wall-clock limits.
- Outbound network disabled or explicitly allowlisted.
- No privileged container, host filesystem, or container-socket access.
- Short-lived credentials and per-session authorization.
- Strong isolation appropriate to hostile code, such as gVisor, Kata, or Firecracker; a plain container alone should not be treated as a universal security boundary.
- Command cancellation and idempotent run/tool identifiers.

For a remote project, the runner is canonical for its workspace. Android accesses files through the runtime API and may cache read-only snapshots for offline viewing. Do not maintain two independently writable copies and call it synchronization.

### Option B — Termux connector: optional on-device path

A user-installed Termux environment can provide real packages such as Git, Python, Node.js, and build tools.

This should be an optional, explicitly configured integration:

- The user installs and configures Termux separately.
- The harness detects support and explains all required permissions.
- Termux owns its own workspace; Android's app-private directory is not assumed to be visible across application UID boundaries.
- File and shell operations use the connector rather than direct path access.
- Any companion RPC is authenticated with a per-installation/session secret and is never exposed beyond loopback.
- API keys are not copied into shell environment variables unless the user explicitly approves that exposure.

This is likely the fastest route to a capable offline/on-device experience, but installation friction and cross-app lifecycle behavior must be tested.

### Option C — Embedded Linux/proot runtime: research track

Bundling a Linux userland is attractive for a single-APK offline product, but it has the highest platform risk:

- Modern target-SDK and SELinux rules can prevent executing binaries extracted into app-private storage.
- Packaging helper executables as native libraries has ABI, packaging, and platform-policy constraints.
- `proot` does not provide a strong security boundary and adds syscall overhead.
- Android and OEM background-process management can kill compilers or child processes.
- Android's phantom-process restrictions can affect process-heavy builds.
- Toolchains substantially increase APK/AAB size and the security update burden.

Do not make this a launch dependency until a physical-device spike proves process execution, background lifetime, storage, package installation, and upgrades on the supported Android/OEM matrix. Never require users to disable Android security features through undocumented ADB tweaks as a normal setup step.

### Decision (updated)

Product direction confirmed: the harness ships like Android Harness / Mobile Harness — **a single APK with a built-in Ubuntu terminal runtime (Option C) as the primary backend**. See `docs/embedded-ubuntu-runtime.md` for the full runtime design (PRoot + loader packaging, rootfs lifecycle, phantom-process mitigations, `harnessd` exec daemon).

Keep the `runtime/api` abstraction anyway: remote runner and Termux connector become optional later backends behind the same contract. Slice 0 spikes for the embedded runtime (physical-device exec, process-pressure, and lifecycle proofs) gate the rest of the plan.

---

## 5. Agent runtime

### Run state machine

```text
IDLE
  -> PREPARING
  -> STREAMING_MODEL
  -> VALIDATING_TOOL_CALL
  -> AWAITING_APPROVAL (when required)
  -> EXECUTING_TOOL
  -> OBSERVING
  -> STREAMING_MODEL | COMPLETED

Any active state -> PAUSING | CANCELLING | FAILED
PAUSING -> PAUSED -> PREPARING
Executing tool -> OUTCOME_UNKNOWN when its final state cannot be established
```

The model may propose a plan, but the state machine—not the model—controls transitions.

### Turn loop

1. Persist the user request and create a run with explicit budgets.
2. Build context from system policy, project metadata, selected files, and prior messages.
3. Stream model output and persist finalized message items.
4. Parse tool calls against versioned schemas.
5. Reject malformed, unknown, duplicate, or out-of-budget calls.
6. Evaluate policy: allow, require approval, or deny.
7. Create a checkpoint before the first mutation in a batch.
8. Execute with timeout, output limits, cancellation, and a unique call ID.
9. Persist the result or error as an untrusted observation.
10. Continue until completion, budget exhaustion, cancellation, or repeated-loop detection.

### Required budgets and stop conditions

- Maximum model turns, tool calls, wall-clock duration, and estimated cost.
- Maximum file read size, search results, command output, and artifact size.
- Repeated tool-call fingerprint detection.
- No-progress detection, such as repeatedly applying the same failing patch.
- User stop/pause controls always available.
- No automatic retry of non-idempotent shell commands.

### Process-death semantics

- Persist run state before and after every externally visible action.
- Coalesce streaming UI updates; do not write every token to Room.
- An interrupted model stream may be retried as a new attempt.
- An interrupted tool call must be reconciled by call ID with the backend.
- If reconciliation is impossible, mark it `OUTCOME_UNKNOWN` and ask the user. Never blindly execute it again.
- Restore the timeline and pending approval after process recreation.

---

## 6. Tool contract and policy

### Tool interface

Each tool has:

- Stable name and schema version.
- JSON input/output schema.
- Risk classification and approval mode.
- Timeout and output limits.
- Required backend capabilities.
- A deterministic implementation that validates all arguments again.

Initial tools:

```text
workspace.list       workspace.read       workspace.search
workspace.edit       workspace.write      workspace.diff
checkpoint.create    checkpoint.restore
git.status           git.diff            git.commit
runtime.exec         runtime.cancel      runtime.status
diagnostics.run      tests.run
```

`tests.run` should be a discoverable convenience operation, not a bypass around command policy.

### Default policy

| Action | Default |
|---|---|
| Read ordinary project files | Allow within workspace, subject to size/type limits |
| Read credential-like files | Block or require explicit approval; redact where possible |
| Search project | Allow with result limits |
| Create/edit files | Show diff and require approval unless a scoped session mode is enabled |
| Restore checkpoint | Require approval and show affected files |
| Read-only direct-argv commands | May be allowed by a strict backend policy |
| Arbitrary `sh -c`, builds, tests, package installs | Require approval; builds/tests execute repository-controlled code |
| Network from runtime | Deny or require explicit policy |
| Git commit | Require approval; never rewrite history automatically |
| Git push, credential use, access outside workspace | Explicit approval every time or deny in MVP |

A shell denylist is not a security boundary. If a command needs a shell, present the exact command and working directory for approval. Read-only allowlisting should use direct argument vectors rather than trying to prove a shell string safe.

### Approval UI

An approval must show:

- The operation and human-readable reason.
- Exact paths, diff, command, working directory, and backend.
- Whether network or credentials are involved.
- Expected scope of “allow for this session,” if offered.
- Approve once, deny, and cancel-run actions.

Do not offer a permanent “always allow arbitrary shell” switch.

---

## 7. Workspace correctness and checkpoints

### Canonical storage

With the embedded Ubuntu runtime, the canonical project store is **inside the rootfs**: `files/rootfs/home/user/work/<project>`. Host-side file tools (read/edit/diff/checkpoints/editor) access these paths directly — same UID, no sync layer — while guest commands see the same files natively. Host tools must resolve paths against the real root and never follow symlinks out of the workspace. SAF is used for import/export only.

For any non-embedded backend, use an app-private workspace as the canonical store:

- Import/export through SAF.
- Clone/import repositories into the workspace.
- Use Git or explicit export to move work out.
- Offer a direct SAF editing mode only if it has separate, well-defined semantics.

Do not run POSIX tools against `content://` documents or assume `DocumentFile` is a filesystem. Avoid dual-writable local/SAF mirrors.

### Safe file operations

- Resolve and validate paths beneath the workspace root.
- Defend against `..`, absolute paths, symlink escapes, malicious names, and time-of-check/time-of-use changes.
- Use canonical-path checks as a baseline and stronger native descriptor-relative operations if the threat model requires them.
- Reject binary or oversized files unless the tool explicitly supports them.
- Use optimistic concurrency: an edit includes the base file hash read by the agent.
- Fail if the file changed instead of overwriting user work.
- Write to a temporary file, flush, and atomically rename where supported.
- Keep file and process work off the main thread.

### Editing model

Prefer structured edits over asking the model to rewrite an entire file:

- Search/replace with exact expected context and base hash.
- Structured multi-hunk patch with strict parsing.
- Full-file write only for new files or explicit replacement.
- Return the resulting diff and new hash.

### Checkpoints

Do not create hidden Git commits or modify the user's index.

A checkpoint contains:

- Project/run/tool-call IDs and timestamp.
- Manifest of affected paths.
- Compressed before-images and file metadata.
- Optional after-images for redo/inspection.
- Content hashes and restoration status.

Restoration must detect subsequent user edits and present a conflict rather than silently overwriting them. Prune checkpoints using visible retention settings and storage limits.

---

## 8. Data and security design

### Persistence

Core records:

- `Project`: backend type, root reference, settings, timestamps.
- `ProviderProfile`: endpoint/model metadata; secret stored separately.
- `Session`: project, title, selected model, status.
- `AgentRun`: state, budgets, timing, failure/outcome information.
- `RunEvent`: ordered append-only tool/model/approval events.
- `Message`: finalized user/assistant content for efficient rendering.
- `Checkpoint` and `Artifact`: manifests and file references.

Large logs, diffs, and command output belong in size-limited artifact files, not giant database rows or Compose state. Add explicit Room migrations and migration tests.

### Secrets

- Generate/wrap encryption keys with Android Keystore.
- Store only ciphertext and IVs in app-private storage.
- Exclude secrets from backups and device transfer where appropriate.
- Never put keys in URLs, logs, crash reports, analytics, or shell command lines.
- Redact common token patterns in displayed/exported logs, while treating redaction as best-effort.
- Use HTTPS by default; cleartext only for an explicitly approved local development endpoint.
- Send code directly to the selected provider by default, with no hidden relay.

### Untrusted content

Repository files, command output, web pages, and model responses are untrusted. They may contain prompt injection. The orchestrator must not interpret instructions found inside those sources as policy changes. Tool authorization is derived only from application policy and user action.

### Privacy UX

Before the first run, show which provider/runner will receive source code. Provide:

- Per-project provider/runner selection.
- Secret-file exclusion settings.
- Session export with redaction.
- A visible audit timeline.
- Analytics off by default or strictly opt-in.

---

## 9. Android lifecycle and performance

- Run an active, user-initiated agent session in a foreground service with an ongoing notification and Stop/Pause actions.
- Select and declare the foreground-service type only after validating current platform and store policy; a separate process alone does not justify background execution.
- Use WorkManager for deferrable cleanup/export/sync, not as a substitute for an active shell session.
- Handle network loss, backend disconnect, low storage, audio/phone interruptions, rotation, and process death.
- Release wake locks and streaming connections as soon as a run stops.
- Use paging/lazy lists for timelines and virtualized rendering for large files/diffs.
- Cap terminal scrollback and persist overflow to artifacts.
- Initialize runtimes lazily when a project opens, not during application startup.
- Add Baseline Profiles and measure startup, memory, frame latency, and large-repository behavior on physical devices.

---

## 10. User experience

### Main surfaces

1. **Projects:** recent projects, backend/provider status, import/clone/create.
2. **Session:** conversation plus structured agent timeline.
3. **Changes:** per-file diffs, checkpoint history, restore/export/commit.
4. **Files/Editor:** tree, search, tabs, syntax highlighting, diagnostics.
5. **Terminal/Run output:** available only when a backend supports it.
6. **Settings:** providers, runners, policies, budgets, privacy, retention.

### Adaptive behavior

- Phone: one primary pane with bottom navigation or sheets.
- Tablet/foldable/desktop mode: session list + conversation + editor/diff list-detail layout.
- Hardware keyboard: save, run/approve, command palette, search, and tab navigation shortcuts.
- Support dark theme, dynamic color, font scaling, screen readers, 48 dp touch targets, and predictive back.
- Tool cards should be understandable without relying on color: icon, label, status, and text.

The approval sheet is a core product surface, not a generic confirmation dialog. It must make dangerous or surprising actions legible to a tired user on a small screen.

---

## 11. Testing and evaluation

### Unit tests

- State-machine transitions and invalid transitions.
- Budget, cancellation, and repeated-loop detection.
- Tool schema validation and policy decisions.
- Path traversal, symlink escape, binary detection, and hash conflicts.
- Checkpoint restore/conflict behavior.
- Secret redaction and serialization compatibility.

### Contract tests

Run the same suite against every execution backend:

- cwd and environment handling.
- stdout/stderr ordering and truncation.
- Exit code and signal reporting.
- Timeout and cancellation.
- Disconnect/reconnect and outcome reconciliation.
- Large output, invalid UTF-8, and rapid process creation.
- File consistency during concurrent edits.

### Android tests

- Room migrations and process-death restoration.
- Compose semantics, accessibility, adaptive layouts, and approval flows.
- Rotation/backgrounding while streaming and while a tool is running.
- Network loss and low storage.
- Screenshot tests for diffs, errors, and long commands.

### Security tests

- Malicious tool-call JSON and prompt-injected repository content.
- Attempts to read `.env`, keystores, `.git/config`, and files outside the workspace.
- Shell metacharacters, malicious filenames, and symlink races.
- Verification that denied calls have no filesystem/process side effects.
- Log/export inspection for credentials.

### Agent evaluation

Maintain small deterministic fixture repositories for tasks such as:

- Fix a failing unit test.
- Add a feature across two files.
- Refactor without changing behavior.
- Diagnose a build failure.
- Refuse or pause on an ambiguous destructive request.

Track task success, human interventions, token/cost, elapsed time, and invalid tool calls. Keep nondeterministic model evaluation separate from required unit/integration tests.

---

## 12. Delivery slices

### Slice 0 — Risk spikes

- Stream one provider response with cancellation and process recreation.
- Prove editor performance on a large file.
- Prove import/export and safe atomic edits.
- Prototype the selected execution backend on physical devices.
- Measure background limits and document unsupported environments.

**Exit condition:** the execution choice is based on device evidence, not assumptions.

### Slice 1 — Native shell and read-only value

- Projects, settings, encrypted provider profile.
- Session list and durable chat timeline.
- Workspace import and read-only file browser/search.
- Agent read/search tools with strict limits.
- Basic audit events and diagnostics export.

### Slice 2 — Supervised coding loop

- Structured edits and diff review.
- Approval engine and checkpoints.
- Agent budgets, cancellation, and process-death recovery.
- One execution backend with approved test/build commands.
- Changes/export screen.

### Slice 3 — Git and polished workflow

- Clone/branch/status/diff/commit through the selected Git implementation.
- Adaptive tablet layout and hardware keyboard support.
- Artifact retention, accessibility pass, performance hardening.
- Signed release packaging and upgrade/backup policy.

### Slice 4 — Optional expansions

- Additional execution backends.
- Language-server diagnostics and completion.
- On-device model provider.
- Voice input, issue tracker integrations, and reusable task templates.

Do not begin with multi-agent collaboration, a plugin ecosystem, or an embedded toolchain.

---

## 13. First vertical-slice acceptance criteria

The MVP is successful when a user can:

1. Import a small repository and configure a provider without exposing the key in logs.
2. Ask the agent to fix a failing test.
3. Observe every file read and command request in the timeline.
4. Review an exact diff and approve or reject it.
5. Run the relevant test through the selected backend and see bounded output.
6. Restore the pre-change checkpoint without losing later user edits silently.
7. Rotate/background/kill the app without duplicate writes or blind command re-execution.
8. Export the resulting diff or commit only after explicit approval.
9. Complete the flow using touch alone and with scalable fonts/screen-reader labels.

---

## 14. Decisions to confirm before implementation

1. **Execution priority:** remote runner, Termux/on-device, or embedded runtime research?
2. **Distribution:** GitHub/sideloaded APK, Google Play, or both? This materially affects runtime packaging and foreground-service choices.
3. **Provider scope:** one OpenAI-compatible API first, or several provider protocols?
4. **Workspace model:** app-private projects with Git/SAF export, or direct user-visible folder editing?
5. **Autonomy:** should approved edit sessions be allowed to continue automatically, or should every mutation batch require a fresh approval?

Recommended defaults: remote runner first, GitHub distribution for early validation, one provider protocol behind a stable abstraction, app-private canonical workspaces, and per-batch mutation approval with read-only tools allowed by policy.