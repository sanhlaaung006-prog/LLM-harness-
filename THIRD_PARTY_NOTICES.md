# Third-Party Notices

This project includes, derives from, or interacts with the following third-party
software. Original copyright notices and license texts are preserved as required.

## Mobile-Harness (fork base)

- Source: https://github.com/techjarves/Mobile-Harness
- License: MIT — Copyright (c) 2026 Mobile Harness Contributors
- Use: the `app/` module is a fork of this project (runtime installer, PRoot
  session management, agent driver framework, project model, UI skeleton).
  The upstream README is preserved at `docs/upstream-mobile-harness-README.md`.

## AndroidHarness

- Source: https://github.com/Sanuu7/AndroidHarness
- License: MIT — Copyright (c) 2026 Sanuu7
- Use: UI and workflow components (code editor, diff viewer, tool cards,
  settings architecture, skills library) are ported into `app/` with
  attribution headers in the affected files.

## DeepSeek Harness (dsh)

- Source: https://github.com/deepseek-ai/deepseek-harness
- License: MIT — Copyright (c) 2026 DeepSeek
- Use: installed at runtime inside the Ubuntu rootfs at a pinned version from
  the `@deepseek-ai/dsh` npm package; extended through its supported profile
  and plugin mechanisms (`dsh-plugins/`, `profiles/`). Not redistributed in
  this repository or inside the APK. "DeepSeek" branding is used only to
  identify the engine, per upstream brand guidelines; this is an independent
  derived product, not an official DeepSeek application.

## Claude Code (optional engine)

- Provided by Anthropic under its own terms; installed by the user at runtime
  inside the Ubuntu rootfs. Not redistributed in this repository or the APK.

## PRoot

- Source: https://github.com/termux/proot (submodule `third_party/proot`)
- License: GPL-2.0-or-later
- Use: compiled and executed as a separate binary (process isolation layer for
  the embedded Linux runtime). Source availability is satisfied via the public
  submodule reference; corresponding sources for shipped binaries are published
  with each release.

## libandroid-shmem

- Source: https://github.com/termux/libandroid-shmem (submodule
  `third_party/libandroid-shmem`)
- License: MIT
- Use: System V shared memory emulation for the PRoot environment.

## talloc

- Source: https://www.samba.org/talloc/ (vendored copy in `third_party/talloc`)
- License: LGPL-3.0-or-later
- Use: dependency of PRoot, dynamically linked within the runtime build.

## Ubuntu rootfs

- Downloaded by the user at first run from official sources; not redistributed
  in the APK or this repository. Package contents are governed by their
  respective licenses within the rootfs.

---

The full MIT license text applying to Mobile-Harness, AndroidHarness,
DeepSeek Harness, and libandroid-shmem:

```
MIT License

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
