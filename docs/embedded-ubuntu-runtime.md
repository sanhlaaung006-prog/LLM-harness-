# Embedded Ubuntu Runtime — Technical Design

How the harness packages and runs a built-in Ubuntu terminal environment inside a single
native APK, in the style of Termux + proot-distro, UserLAnd, and Andronix — and how the
LLM agent executes tools inside it.

---

## 1. How these apps actually work

None of them use root, virtualization, or containers. The recipe is:

1. **A Linux rootfs tarball** (Ubuntu/Debian/Alpine, arm64) is extracted into the app's
   private storage, e.g. `/data/data/<pkg>/files/rootfs/`.
2. **PRoot** — a user-space `ptrace`-based implementation of `chroot` + `mount --bind` —
   launches processes so that they *see* that directory as `/`. It intercepts syscalls and
   rewrites paths; no kernel privileges needed.
3. **Bind mounts** map the real `/proc`, `/dev`, `/sys`, and optionally shared storage
   into the guest.
4. A **terminal emulator view** (VT100/xterm emulation over a pty) gives the user an
   interactive shell in that environment.
5. Everything runs as the **app's own Linux UID**. The "Ubuntu system" is just ordinary
   processes spawned by the app.

Result: real `apt install`, real gcc/clang/python/node/git, no root required. The
trade-offs are ptrace overhead, no systemd/Docker/kernel modules, and Android's process
and lifecycle policies — all addressed below.

---

## 2. The four Android platform constraints that shape everything

### 2.1 W^X: executing binaries from app data (targetSdk ≥ 29)

Since Android 10, SELinux blocks `execve()` of files in app-private data for apps
targeting SDK 29+. Termux historically dodged this by staying on targetSdk 28 — not an
option for Play distribution, and increasingly hostile even sideloaded.

**The compliant pattern (what UserLAnd does):**

- Every binary the *host side* must exec ships inside the APK as a fake native library:
  `jniLibs/arm64-v8a/libproot.so`, `libproot_loader.so`, `libbash_bootstrap.so`, etc.,
  with `extractNativeLibs`/legacy packaging enabled so they land in `nativeLibraryDir`,
  which **remains executable**.
- Binaries *inside the rootfs* (everything apt installs) never need host exec permission:
  PRoot ≥ v5 intercepts the guest's `execve()` and runs guest ELF files through its own
  **loader** (`libproot_loader.so`), mapping them itself. The kernel only ever execs
  binaries from `nativeLibraryDir`.

**Design rule:** the host-exec surface is a small, fixed set of binaries packaged in
jniLibs. The unbounded set of Ubuntu binaries runs via PRoot's loader. This is what makes
a modern-targetSdk single APK possible.

### 2.2 Phantom process killer (Android 12+)

Android 12+ limits apps to **32 child processes**; beyond that (or under memory pressure)
it silently kills "phantom" processes. A parallel `make -j8` or `npm install` can exceed
this instantly.

Mitigations, in order:

- Run sessions under a **foreground service** with a persistent notification.
- Keep a **wake lock** during active agent runs (user-visible toggle).
- Teach the harness to **serialize or cap parallelism** for known build tools
  (`MAKEFLAGS=-j2`, `GRADLE_OPTS`, npm `--maxsockets`-style caps) by default.
- Detect the symptom (children dying with SIGKILL, exit 137) and show a *specific*
  diagnostic, including the opt-in ADB remediation on the user's device:
  `adb shell settings put global settings_enable_monitor_phantom_procs false`
  (and the `device_config` equivalent). Offer it as documented troubleshooting, never a
  required setup step.

### 2.3 Background execution and OEM killers

Long builds must survive the screen turning off. The session lives in a foreground
service (with the appropriate declared service type for the chosen distribution channel),
and the app detects and explains OEM battery-optimization kills (common on heavily
customized OEM ROMs). Runs are checkpointed so a killed build is reported honestly as
`OUTCOME_UNKNOWN`, never assumed complete.

### 2.4 proot is not a security boundary

Everything in the guest runs **as the app's UID**. Guest code can read and write all of
the app's private storage. Consequences:

- Provider API keys live **only** in Keystore-encrypted storage and are decrypted in the
  host process; they are **never** exported into guest env vars, never written into the
  rootfs, and the ciphertext files are excluded from guest bind visibility where possible
  — but assume a hostile guest can read anything the app can.
- Therefore the harness's *real* safety mechanism is the approval/policy layer deciding
  **what commands run at all**, not isolation after the fact. The UI must never claim
  sandboxing.
- `curl | bash`-style supply-chain risk inside the guest is the user's code running as
  the user's app. Make that legible in the first-run disclosure.

---

## 3. Runtime architecture

```mermaid
flowchart TD
    subgraph APK [Native APK - host side, app UID]
        UI[Compose UI: terminal, chat, diff, approvals]
        AC[Agent Controller + Policy Engine]
        TS[Terminal Session Manager - foreground service]
        RM[Rootfs Manager: install, verify, upgrade]
        NL[nativeLibraryDir: libproot.so, loader, busybox]
    end

    subgraph GUEST [Ubuntu rootfs in files/rootfs - same UID, via PRoot]
        SHELL[Interactive bash/zsh sessions - pty]
        HD[harnessd: tiny exec daemon, JSON over UNIX socket]
        TOOLS[apt, git, python, node, compilers, test runners]
        WORK[/home/user/work - project workspaces/]
    end

    UI --> AC
    UI --> TS
    AC --> HD
    TS --> SHELL
    RM --> GUEST
    NL --> GUEST
    AC -. direct file I/O, diffs, checkpoints .-> WORK
```

### Two channels into the guest, by design

1. **Interactive terminal (user-facing).** Classic pty sessions: host forks PRoot with a
   pseudo-terminal, the Compose terminal view renders VT100/xterm output. The user gets a
   real Ubuntu shell, independent of the agent.

2. **`harnessd` (agent-facing).** A small static daemon (Go or Rust, arm64, shipped into
   the rootfs at install time) listening on a UNIX domain socket in app-private tmp.
   The agent's `runtime.exec` goes through it with a structured protocol:

   - request: `{call_id, argv | shell_cmd, cwd, env_overrides, timeout_s, max_output_bytes}`
   - streamed response: stdout/stderr chunks (tagged, ordered), then
     `{exit_code | signal, duration, truncated}`
   - `cancel(call_id)` → process-group kill
   - `status(call_id)` → reconciliation after host process death — this is what makes
     `OUTCOME_UNKNOWN` resolvable instead of guessing.

   A persistent daemon beats spawning `proot ... bash -c` per tool call: ~100ms+ PRoot
   startup amortized away, reliable cancellation by call ID, output limits enforced at
   the source, and exactly one PRoot instance to babysit.

### The workspace super-power of this architecture

Because the rootfs lives in app-private storage **under the same UID**, the host app can
read and write guest files *directly* at
`files/rootfs/home/user/work/<project>` — no sync layer, no SAF, no RPC for file I/O.

- `workspace.read/edit/diff`, checkpoints, and the code editor operate on those paths
  natively from Kotlin (fast, transactional, atomic renames).
- `runtime.exec` sees the same files instantly inside Ubuntu.
- One canonical copy. The dual-writable-mirror problem from the general design simply
  disappears.

Path-safety rules from the main design still apply, with one addition: host-side file
tools must stay within `home/user/work` inside the rootfs and never follow symlinks out
of it (a guest process could plant `work/evil -> /data/data/<pkg>/...`). Resolve against
the real root, not the guest's view.

---

## 4. Rootfs lifecycle

### Acquisition: download on first launch (recommended)

- APK stays ~15–30 MB; Ubuntu Base arm64 tarball is a ~30 MB download, fetched from the
  official source (or a project mirror) over HTTPS with **pinned SHA-256** verification.
- Avoids redistributing Ubuntu inside the APK (sidesteps trademark/redistribution
  questions — the Andronix model) and keeps store listing size sane.
- Bundling in the APK/asset packs remains a fallback for an "offline installer" build.

### Install sequence (first run)

1. Download tarball → verify checksum → extract with bundled busybox/libarchive into
   `files/rootfs/` (tar must be applied with symlink sanitization; never extract with a
   naive extractor that follows `..` or absolute symlinks).
2. Write guest config: `resolv.conf` (Android has no `/etc/resolv.conf` to inherit; use
   well-known public resolvers, user-overridable), `hosts`, locale, non-root default
   user, `~/.bashrc` niceties.
3. Install `harnessd` binary + socket path config.
4. First-boot script inside guest: `apt update`, optional baseline packages
   (`git`, `curl`, `build-essential`, `python3`, `nodejs` — user-selectable profiles, since
   these downloads are large).
5. Record a rootfs manifest (version, checksum, installed profile) for upgrades and
   "factory reset runtime" support.

### PRoot invocation (session template)

```
$NATIVE_LIB_DIR/libproot.so \
  --kill-on-exit \
  -r $FILES/rootfs \
  -b /dev -b /proc -b /sys \
  -b $FILES/rootfs/tmp:/dev/shm \
  -b <optional: /sdcard for user-opted shared storage> \
  -w /home/user \
  /usr/bin/env -i HOME=/home/user TERM=xterm-256color PATH=/usr/sbin:/usr/bin:/sbin:/bin \
  /bin/bash -l
```

(Exact bindings tuned during the spike: `link2symlink` only if hard links fail,
`PROOT_LOADER` pointed at the packaged loader, seccomp workarounds per Android version.)

### Known guest limitations to document honestly

- No systemd; services run via the shell or `harnessd` (e.g. start postgres manually).
- No Docker/containers, no kernel modules, no raw sockets/ping without workarounds.
- ptrace overhead: syscall-heavy workloads (configure scripts, big `npm install`, C/C++
  builds) typically run **2–5× slower** than native; interpreters/JITs are near-native.
- Memory is real: an 8 GB phone compiles medium projects, not Chromium.
- Some packages assume services/udev and need guest-side shims.

---

## 5. Agent integration on top of this runtime

The general harness design (state machine, budgets, approvals, checkpoints) is unchanged;
this backend plugs into `runtime/api` like any other. Specifics:

- **`runtime.exec` policy classes** map naturally here:
  - direct-argv read-only commands (e.g. `rg`, `ls`, `git status`) — allowable by policy;
  - mutating/project commands (`pytest`, `npm test`, `make`) — approval, run via `harnessd`;
  - environment-mutating commands (`apt install`, `pip install`) — separate approval
    class, flagged as **runtime changes** (they outlive the project).
- **Package provisioning as a first-class tool:** `runtime.provision` ("this project
  needs `pytest`") so the agent proposes environment setup declaratively and the user
  approves a visible package list instead of an opaque shell line.
- **Checkpoints cover workspace files only**, not the rootfs. Offer a separate
  "snapshot runtime state" (list of installed packages via `dpkg -l` manifest) so a
  project's environment is reproducible after a runtime reset.
- **Phantom-process-aware execution:** `harnessd` reports child-killed-by-SIGKILL
  distinctly; the agent controller translates that into a user-facing "Android killed the
  build" diagnostic with remediation, rather than letting the model loop on a confusing
  exit 137.
- **Interactive handoff:** any agent-run command can be "opened in terminal" — same
  guest, same cwd — so the user can take over manually. This is a flagship UX advantage
  of the embedded runtime over remote backends.

---

## 6. Packaging and distribution

| Concern | Decision |
|---|---|
| ABI | arm64-v8a only at launch (x86_64 build for emulator/dev convenience). 32-bit excluded. |
| Host-exec binaries | PRoot, loader, busybox, (optionally) a static dropbear/openssh — all as `lib*.so` in jniLibs with legacy packaging/`extractNativeLibs` enabled. |
| Rootfs | Downloaded on first run, checksum-pinned. Not in the APK by default. |
| targetSdk | Current stable; **do not** rely on the targetSdk-28 exec loophole. |
| Terminal emulator | Prefer an Apache/MIT-licensed VT emulator core, or accept GPLv3 app-wide if deriving from Termux's terminal-view. Decide early — this is a licensing fork in the road. |
| Licensing inventory | PRoot (GPL) is invoked as a separate executable — distribute its source/offer per GPL. Keep host app code license-clean of GPL *linking*. |
| Distribution | GitHub releases first (fast iteration, fewer policy constraints). Play later; nothing in this design depends on the exec loophole, so Play is feasible. |

---

## 7. Spike plan (Slice 0 for this backend) — all on physical devices

Devices: at least Android 10, 12/13, and 14/15 units, including one aggressive OEM skin.

1. **Exec proof:** minimal APK, targetSdk current, runs `libproot.so` + loader booting a
   stock Ubuntu Base rootfs to an interactive bash. *Go/no-go gate.*
2. **Toolchain proof:** `apt install build-essential python3 git`, compile hello.c, run
   pytest on a tiny repo, `git clone` over HTTPS.
3. **Process-pressure proof:** `make -j8` on a multi-file C project on Android 12+;
   measure phantom-process kills with and without mitigations.
4. **Lifecycle proof:** start a 10-minute build, turn screen off, switch apps, force a
   host-process kill; verify foreground service keeps the guest alive and `harnessd`
   reconciliation reports the truth after host restart.
5. **Perf baseline:** time `npm install` for a mid-size project and a pytest suite,
   proot vs. reference laptop, to set honest UX expectations (progress copy, warnings).
6. **harnessd prototype:** streamed exec + cancel + reconcile over the UNIX socket from
   Kotlin.

Exit criteria: all six proven, with a written device/OS support matrix and measured
overheads. Then the vertical slice from the main design proceeds on this backend.

---

## 8. What changes in the main design document

- The embedded Ubuntu runtime (**Option C**) becomes the **primary execution backend**;
  remote runner and Termux connector move to optional later backends behind the same
  `runtime/api` contract.
- Workspace model simplifies: canonical project storage is `rootfs/home/user/work`,
  shared by host-side file tools and guest execution. SAF remains import/export only.
- The security posture section inherits §2.4 verbatim: policy and approvals are the
  safety layer; the runtime offers **no** isolation from the app itself.
