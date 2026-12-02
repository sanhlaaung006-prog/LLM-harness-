# LLM Harness for Android

A native Android coding harness: Jetpack Compose UI + a built-in Ubuntu (PRoot)
terminal runtime, driven by **DeepSeek Harness (`dsh`)** as the primary agent engine —
with custom settings and plugins — and **Claude Code** as an optional second engine.

- **DeepSeek Harness engine (primary):** account sign-in (browser PKCE) or API keys
  (DeepSeek native, OpenRouter, or any compatible provider route).
- **Claude Code engine (optional):** API-key based (Anthropic key or
  Anthropic-compatible gateways such as OpenRouter/routers), Claude account OAuth
  where available.
- **Built-in Linux runtime:** Ubuntu arm64 rootfs under PRoot, no root required,
  with bash, git, node, python via apt.
- **Native supervision:** streaming chat with tool cards, diff review, approvals,
  checkpoints, project files and terminal — on the phone.

## Status

Early development (Slice 0: fork import + scaffolding). Builds are not yet
guaranteed green. See the design docs:

| Doc | Contents |
|---|---|
| [`docs/dsh-integration-plan.md`](docs/dsh-integration-plan.md) | Authoritative integration plan: engines, ACP bridge, account sign-in, plugin pack |
| [`docs/embedded-ubuntu-runtime.md`](docs/embedded-ubuntu-runtime.md) | PRoot/Ubuntu runtime design, Android platform constraints |
| [`docs/android-native-harness-design.md`](docs/android-native-harness-design.md) | Policy, approvals, checkpoints, testing principles |

## Repository layout

```text
app/              Android application (forked from techjarves/Mobile-Harness, MIT)
dsh-plugins/      Custom DeepSeek Harness plugin pack (dsh-android-*)
profiles/         dsh profile templates shipped as app assets
third_party/      PRoot + libandroid-shmem (submodules), talloc
docs/             Design documents + upstream references
```

## Building

JDK 17 and the Android SDK are required.

```bash
git submodule update --init
./gradlew :app:assembleDebug
```

Debug APKs are also produced by the GitHub Actions workflow on push.

## Provenance and licenses

This project derives from and reuses MIT-licensed work:

- [techjarves/Mobile-Harness](https://github.com/techjarves/Mobile-Harness) — app
  skeleton, PRoot runtime installer, agent driver framework (fork base).
- [Sanuu7/AndroidHarness](https://github.com/Sanuu7/AndroidHarness) — UI and
  workflow patterns being ported (editor, diff viewer, tool cards, skills).
- [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness) —
  the agent engine, installed at a pinned version at runtime.

See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). This repository's own code
is licensed under [Apache-2.0](LICENSE). "DeepSeek" is a trademark of its owner;
this is an independent derived product, not an official DeepSeek app.
