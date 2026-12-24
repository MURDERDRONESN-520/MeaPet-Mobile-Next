# Third-Party Notices

This project includes third-party components distributed under
their respective licenses. These components are NOT covered by
the project licenses described below.

---

## Project Copyright（双许可证边界）

This repository is the **community-maintained fork** of MeaPet
(梅尔桌宠) and is the current release line.

Starting from tag `pre-apache-2.0` (the MIT cut-off point), this repository uses
a **per-file dual license**:

- **Apache-2.0** — files whose only copyright holder is **FlexiAtom**
  (community edition maintainer). Each such file carries an
  `SPDX-License-Identifier: Apache-2.0` header.
- **MIT** — files with contributions from anyone else (llz121517 — original
  MeaPet author —, furina315, 白喵喵喵喵, MuXue, …). Each such file carries an
  `SPDX-License-Identifier: MIT` header and lists its actual authors in the
  header.

The boundary is computed from `git log --follow` authors plus `Co-Authored-By`
trailers: **any non-FlexiAtom author keeps the file under MIT**, so that no
other copyright holder's work is relicensed without their consent. The SPDX
line in each source file is the authoritative declaration for that file;
the full text of both licenses is in `LICENSES/MIT.txt` and
`LICENSES/Apache-2.0.txt`. The root `LICENSE` holds the Apache-2.0 text alone
so license-detection tools can identify the project.

Everything at and before `pre-apache-2.0` is MIT. The motivation for the
Apache-2.0 side is its patent-termination and trademark non-grant clauses;
other holders' work is unchanged under MIT.

Authorship notices are recorded **additively** rather than by erasing earlier
lines — both MIT and Apache-2.0 require existing copyright notices to be
preserved in derived works. The same rule applies to the third-party
components listed below, which keep their own licenses.

---

## Ayagami — Live2D-compatible runtime (vendored)

Model rendering no longer uses Live2D's official Cubism SDK. `tools/ayagami-android/`
is a Rust + wgpu JNI bridge that parses and renders Live2D model files
(`.moc3`, `.model3.json`, `.physics3.json`, `.motion3.json`) itself. It was adopted in the
live2d-ayagami-migration commit (`git log --grep='官方 Cubism SDK 全删'`); nothing from
Live2D Inc. is built, linked, or downloaded any more.

- **Upstream:** [AyagamiDev/ayagami](https://github.com/AyagamiDev/ayagami)
- **Vendored in this repo:** `tools/ayagami-android/vendor/ayagami/` and
  `tools/ayagami-android/vendor/ayagami-render/`, version `0.2.0` (workspace
  `version`), copied unmodified — verified 2026-12-10 with `diff -rq` against the
  published `ayagami-0.2.0.crate` / `ayagami-render-0.2.0.crate` from crates.io: **no
  differing files in either `src/`**. The one extra file in our copy,
  `vendor/ayagami-render/index.html`, comes from the upstream git repository (the crate's
  `include` list ships `*.rs`/`*.toml`/`*.wgsl` only); it is upstream's browser demo page,
  not a local addition.
- **Copyright:** Hoshino Lina «lina@lina.yt» — read out of each vendored crate's
  `Cargo.toml` `authors` field
- **License:** **MIT OR Apache-2.0** (upstream declares
  `license = "MIT OR Apache-2.0"`; both full texts are kept with the vendor copy at
  `tools/ayagami-android/vendor/LICENSE-APACHE` and `vendor/LICENSE-MIT`)
- **Our choice:** this repository distributes Ayagami under the **Apache-2.0** side of
  that dual license, matching the project's primary license. Choosing one side does not
  remove the other side's obligations: Apache-2.0 §4 requires preserving the upstream
  copyright notice and the license text, so the vendor directory and both license files
  must travel with every distribution.
- **Notes:** Ayagami is a community clean-room implementation and is **not** affiliated
  with Live2D Inc. It does not link Cubism Core and it is not a substitute licensed by
  Live2D; the previously required proprietary `Live2DCubismCore.aar` is gone from this
  project entirely.

---

## Live2D Cubism (removed — recorded so the history is not lost)

The Live2D Cubism Framework (Java), its GLSL shader resources, and the proprietary
Cubism Core download were part of this project until live2d-ayagami-migration. They are
**no longer present in the source tree, in the build graph, or in any APK built after it**.
Verified 2026-12-10: no `io.live2d` import in app code, no Cubism dependency in
`app/build.gradle.kts`, no `Live2DCubismCoreJNI.so` and no `com/live2d/` assets in the
packaged APK, and no Cubism class reference in its dex.

The character model files the app ships and imports (`.moc3` and friends) are still
Live2D-format **data**; the format itself is not a license obligation here. Copyright of
the model assets is covered by the next section.

---

## Mea (梅尔) Live2D Character Model

The character Live2D model shipped / used by this app is a community work
and is **not** licensed under this project's MIT license.

- **Source:** Bilibili — [Live2D模型分享 - 梅娅]
- **URL:** https://www.bilibili.com/video/BV1AoX7BXEaN
- **Notes:** Copyright remains with the original author(s). Follow the
  terms stated in the original release when redistributing or reusing
  the model assets.

---

## Material Design Icons (Pictogrammers)

Interface icons converted to `VectorDrawable`.

- **Location in this repo:** `app/src/main/res/drawable/ic_*.xml`
- **Copyright:** Copyright (c) Pictogrammers
- **License:** Apache License 2.0
- **URL:** https://pictogrammers.com/library/mdi/
- **License text:** https://www.apache.org/licenses/LICENSE-2.0
- **Notes:** 36 icons (the `mdi/` entries of `tools/icons.txt`, counted 2026-12-25)
  covering the settings screens, main / overlay menus and the input bars,
  converted from Iconify SVG via `tools/svg2vd.py`. Apache 2.0 does not require
  attribution, but credit is given on the in-app About page as good practice.
- **Not MDI:** `ic_menu_compact` (the `/compact` menu entry, added in
  1.8.0) is hand-drawn by this project's maintainer, and so are
  `ic_regenerate` / `ic_copy` (the two quick-action icons under the latest
  assistant reply, added in 1.8.0). Also hand-drawn are `ic_menu_affection`
  (converted from a user-provided SVG, `tools/icons.txt:45`) and `ic_toolbox`
  (a wrench from the maintainer's own `flexiatom-svg-icons` set,
  `tools/icons.txt:69` — the toolbox entry added with the toolbox feature).
  They are deliberately listed here so the 36-icon MDI count above stays
  honest, and they carry no third-party license obligation. (A few more
  `ic_*.xml` drawables — e.g. `ic_launcher_background`, `ic_slider_thumb` /
  `ic_slider_track`, `ic_weather_partly_cloudy` — are internal assets that
  never came from MDI either.)

---

## AOSP DocumentsUI (built-in file picker — design reference only)

The built-in file picker's **interaction semantics** follow AOSP DocumentsUI.

- **Source consulted:** `platform/frameworks/base` → `packages/DocumentsUI`
  (mirror: `platform/packages/apps/DocumentsUI`)
- **License of that source:** Apache License 2.0 — every `.java` file header is
  Apache-2.0 and `Android.bp` records `Android-Apache-2.0`
  (`res/drawable` carries a separate Public Domain entry)
- **License text:** https://www.apache.org/licenses/LICENSE-2.0
- **What was taken:** the interaction model only — roots (primary storage /
  removable volumes), breadcrumb navigation, directory-first listing, hidden-file
  filtering, search box, sort dimensions, single/multi selection, MIME-group
  filtering, and the exclusion of `Android/data` + `Android/obb` (unreachable even
  with all-files access).
- **What was NOT taken:** no source code, resource file, or transliteration of
  DocumentsUI code is distributed in this repository. DocumentsUI is a privileged
  system app (`privileged: true`, `certificate: "platform"`,
  `sdk_version: system_current`) built on the View toolkit, so it cannot be
  compiled into an ordinary APK; this project's UI is Jetpack Compose material3.
  The picker is implemented from scratch in:
  - `app/src/main/java/com/meapet/mobile/storage/FileBrowser.kt`
  - `app/src/main/java/com/meapet/mobile/storage/FilePickerRoots.kt`
  - `app/src/main/java/com/meapet/mobile/ui/component/BuiltinFilePickerPage.kt`
  Because no expression of the Apache-2.0 work is copied, no Apache-2.0 attribution
  obligation is triggered by the current code. This entry is kept so the reference
  is on record, and so the rule binds if a snippet is ever lifted later: **preserve
  its file header and update this section with the source repo, commit, and files.**
- **Rejected sources (license reasons, recorded so they are not re-tried):**
  - Material Files (`zhanghai/MaterialFiles`) — GPL-3.0-or-later
  - Amaze File Manager (`TeamAmaze/AmazeFileManager`) — GPL-3.0-or-later
  Both would place copyleft obligations on this MIT-licensed release line.
  Note: third-party comparison sites list Material Files as "Apache 2.0"; that is
  wrong — its own LICENSE says "either version 3 … or (at your option) any later version".

---

## Bundled runtime libraries

All of the following ship inside the distributed APK. Every license name below
was read out of the artifact itself — the `<licenses>` block of its POM in the
local Gradle module cache, or the `LICENSE` file bundled in its jar — not from
memory. Re-derive the resolved set with:

```
./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath
```

| Component | Version | License | Evidence / note |
|---|---|---|---|
| AndroidX (core, activity, lifecycle, datastore, compose, material3, annotation, …) | per `libs.versions.toml` | Apache-2.0 | POM `<licenses>` |
| Kotlin stdlib（含 kotlinx-coroutines / kotlinx-serialization / kotlinx-io / kotlinx-collections-immutable） | stdlib 2.2.10；coroutines 1.10.2、serialization 1.9.0（MCP SDK 带上来） | Apache-2.0 (with the Kotlin runtime's classpath exception) | POM `<licenses>` |
| Ktor (client core/cio/okhttp/content-negotiation/logging/serialization + `ktor-sse`；MCP SDK 另带 `ktor-server-websockets`/`ktor-server-core` 传递依赖) | 3.2.3 | Apache-2.0 | POM `<licenses>` |
| **MCP Kotlin SDK** (`io.modelcontextprotocol:kotlin-sdk-client-jvm`) | 0.10.0 | Apache-2.0 / MIT 过渡期（见下） | POM `<licenses>` 写 MIT；上游 `LICENSE` 声明正从 MIT 迁移到 Apache-2.0，两者皆可。仅使用客户端 + Streamable HTTP |
| kotlin-logging (`io.github.oshai:kotlin-logging`) | 7.0.14 (transitive via MCP SDK) | Apache-2.0 | POM `<licenses>` |
| Markwon (core, ext-tables, ext-strikethrough, linkify, inline-parser) | 4.6.2 | Apache-2.0 | POM `<licenses>` |
| commonmark-java (+ GFM strikethrough / tables extensions) | transitive via Markwon | **BSD-2-Clause** | `META-INF/LICENSE.txt` inside the jar (two conditions); its POM carries no `<licenses>` block, so the bundled text is the authority |
| okio | transitive via Ktor | Apache-2.0 | POM `<licenses>` |
| **ONNX Runtime Android** | 1.24.3 | **MIT** | POM `<licenses>`; `libonnxruntime.so` is packaged into the APK (since 1.7.2) rather than downloaded at runtime |
| zip4j | 2.11.5 | Apache-2.0 | POM `<licenses>`; used by the encrypted export bundle |
| slf4j-api | 2.0.17 (transitive via Ktor; resolved version re-read from `releaseRuntimeClasspath` on 2026-12-25) | MIT | `META-INF/LICENSE.txt` inside the jar (QOS.ch, permission notice) |
| **jlatexmath-android** | 0.2.0 | **GPL-2.0-or-later WITH the Classpath linking exception** | 上游仓库 `LICENSE` 原文为准（见下一节）；它自己的 **POM 只写了 `GNU General Public License, version 2`**，把 "or later" 和链接例外都丢了。经 `markwon:ext-latex` 传递引入，插件在 `MarkdownText.kt` 里注册（`JLatexMathPlugin.create`），debug 与 release 两个 APK 各含 77 个它的 class/字体条目 |

Three artifacts ship as jars that carry no license file, and the local module
cache holds no POM for them, so their terms could not be read from the artifact
here. They are named rather than guessed because they **do** end up in the APK;
check their upstream repositories before each release:

- `com.google.guava:listenablefuture` (1.0, transitive via AndroidX)
- `org.jetbrains:annotations` (13.0 / 23.0.0, transitive via Kotlin)
- `org.jspecify:jspecify` (1.0.0, transitive)

---


## About jlatexmath-android (chat formula rendering)

`markwon:ext-latex` renders `$$…$$` math through **`ru.noties:jlatexmath-android`**.
This section exists because its license is easy to misread, and I misread it once.

Two sources disagree:

| Source | What it says |
|---|---|
| The POM published to Maven Central (and mirrored in the local Gradle cache) | `GNU General Public License, version 2` — nothing else |
| The repository's own `LICENSE` file, branch `android` | GPL **"either version 2 of the License, or (at your option) any later version"**, **plus** the Classpath linking exception |

The repository text governs; the POM metadata simply under-declares it. The exception,
verbatim from that `LICENSE`:

> Linking this library statically or dynamically with other modules is making a combined
> work based on this library. Thus, the terms and conditions of the GNU General Public
> License cover the whole combination.
>
> As a special exception, the copyright holders of this library give you permission to link
> this library with independent modules to produce an executable, **regardless of the license
> terms of these independent modules**, and to copy and distribute the resulting executable
> **under terms of your choice**, provided that you also meet, for each linked independent
> module, the terms and conditions of the license of that module. An independent module is a
> module which is not derived from or based on this library.

Consequences for this project, stated plainly:

- **This APK may stay MIT.** Our code does not derive from jlatexmath, so it is an
  "independent module", and the exception expressly allows distributing the resulting
  executable under terms of our choice. This also means the project does **not** need to
  relicense to GPL, and does not need to rely on a "mere aggregation" argument — the
  exception grants what that argument would have had to win.
- **What we still owe**: nothing for unmodified use beyond keeping this notice and pointing
  at the source. If we ever **patch** jlatexmath itself, the modified library stays under
  GPL-2.0-or-later (no exception on our side unless we extend it, which the text permits),
  and its corresponding source must be made available.
- Version pinned by the build: `ru.noties:jlatexmath-android:0.2.0`
  (source: https://github.com/noties/jlatexmath-android, branch `android`).
  Its own parent is `opencollab/jlatexmath`; the "LGPL" sometimes cited for it is not what
  these two documents say.
- **Bundled fonts** inside the AAR (`assets/org/scilab/forge/jlatexmath/fonts/licences/`):
  the shipped licence texts are the Knuth License, the `dsrom` free license and an OFL 1.1
  text. None of them is copyleft. The GPL-licensed Greek fonts live in a separate artifact
  (`-font-greek`) which this project does not depend on.

Dropping `ext-latex` would remove this component entirely, at the cost of `$$…$$` rendering
as literal LaTeX source in chat — a product trade-off, not a licensing one.

**Decision (2026-11-05, maintainer): keep it.** With the Classpath exception in force there is
nothing to fix, so formula rendering stays as it is.

---

## Runtime dependencies of the Rust rendering bridge

`libayagami_android.so` statically links a Rust dependency tree that is not part of the
Gradle set above, so it is recorded here. Evidence, not memory — the shipped set was
resolved with:

```
cargo tree --locked -p ayagami-android --target aarch64-linux-android
```

→ **161 entries** (158 third-party crates + the 2 vendored `ayagami` crates + our own
root crate), and each third-party license was read out of *that exact version's*
`Cargo.toml` in the local crates.io registry (all 158 found; nothing guessed).

- **116** declare plain MIT or Apache-2.0 — including the GPU layer itself
  (`wgpu`, `wgpu-core`, `wgpu-hal`, `naga` 29.0.4: **MIT OR Apache-2.0**, the same dual
  license Ayagami uses).
- **37** declare a combination that includes MIT and/or Apache-2.0, and we distribute
  each under that option. The BSD-flavoured ones are the ones worth naming:
  `BSD-3-Clause OR Apache-2.0` — moxcms, pxfm ·
  `BSD-3-Clause OR MIT OR Apache-2.0` — num_enum(+derive) ·
  `BSD-2-Clause OR Apache-2.0 OR MIT` — zerocopy(+derive).
  Also here: `Unlicense OR MIT` (aho-corasick, memchr, byteorder(+lite), jiff(+core),
  termcolor), `MIT OR Apache-2.0 OR Zlib` (glow, raw-window-handle, cursor-icon, zune-*),
  `Zlib OR Apache-2.0 OR MIT` (bytemuck + bytemuck_derive), `Apache-2.0/MIT` (cesu8,
  pollster, rustc-hash), `MIT/Apache-2.0` (jni, json, khronos-egl), `0BSD OR …` (adler2),
  and `dpi` 0.1.2 which is `Apache-2.0 AND MIT` (both apply, both permissive).
- **4 crates carry a condition beyond MIT/Apache** (5 entries in the tree — `foldhash`
  appears at two versions): `foldhash` (Zlib), `libloading` (ISC), `unicode-ident`
  ((MIT OR Apache-2.0) **AND** Unicode-3.0) — keeping their copyright notices is all
  that is required; and `hexf-parse` 0.2.1, which is CC0-1.0 (public domain, nothing owed).
- **No copyleft (GPL / LGPL / MPL) appears anywhere in the Android tree**, so the `.so`
  is compatible with this project's Apache-2.0 side.

**Not shipped on Android:** `Cargo.lock` also pins crates the Android target does not build
— `windows-sys`, `windows-targets`, `windows_*`, `anstyle-wincon`, `r-efi`,
`wgpu-core-deps-apple`, `wgpu-core-deps-emscripten`, and the desktop-only `tiny-skia`
(BSD-3-Clause, reached through wgpu's non-Android paths). They are absent from the 161-crate
Android tree and ship in no APK from this repository.

---

## Bundled data assets

- **China administrative divisions** — `app/src/main/assets/region/pcas.json`
  (31 provinces, 342 cities, 2,978 districts/counties, 41,352 streets/townships;
  code + name, four levels), used by the location setting and the
  location/weather widgets (`region/DivisionTable.kt`).
  **Source:** [modood/Administrative-divisions-of-China](https://github.com/modood/Administrative-divisions-of-China),
  file `dist/pcas-code.json` fetched 2026-11-08 (master), minified verbatim
  (no data changes). **License:** WTFPL, as stated in the upstream README.
- **Pinyin dictionaries** — retired with the old TTS front-end
  (`tts/g2p/PinyinDict.kt` and `app/src/main/assets/pinyin/*` were removed when
  the sherpa-onnx pipeline replaced it). The G2P data obligations now live in
  the "TTS Model Assets & G2P Data" section below.
- **Character voice lines** — `app/src/main/assets/voice/{upper,lower_left,lower_right}/*.ogg`
  (Opus in Ogg container, converted from the original 26 .wav files, 2.5 MB → ~
  a fraction thereof), played by `live2d/audio/VoicePlayer.kt` as the touch-zone
  voice lines. They arrived with commit `ba3e615` and **their provenance is not
  recorded anywhere in this repository**. Copyright almost certainly belongs to
  whoever produced the 梅尔/梅娅 character work (see the model section above).
  *Action needed*: record the source and permission terms here before shipping
  another release that carries them.
- **Live2D shader fonts** — `assets/org/scilab/forge/jlatexmath/fonts/licences/`
  inside the jlatexmath AAR carry the Knuth License, the `dsrom` license and an
  SIL Open Font License text; they travel with that component.

---

## sherpa-onnx / ONNX Runtime in the TTS pipeline

The on-device text-to-speech pipeline uses the **sherpa-onnx** Android AAR
(`com.github.k2-fsa:sherpa-onnx:v1.13.0` — `gradle/libs.versions.toml`
`sherpaOnnx = "v1.13.0"`, line 43; the coordinate at line 102 has no
`.sherpa-onnx` group suffix, which only the v2.x packages use). It is fetched
from JitPack at build time and is **not distributed** in this repository.

- **Project:** https://github.com/k2-fsa/sherpa-onnx
- **License:** Apache License 2.0
- **Notes:** the AAR bundles prebuilt native libraries, including **ONNX Runtime**
  (MIT License, https://github.com/microsoft/onnxruntime). Unlike llz's line —
  which has no screen-recognition stack and therefore dropped its own
  `onnxruntime-android` dependency — this repository **still declares**
  `onnxruntime-android` (1.24.3) because the OCR (PpOcr) and vision (SmolVlm)
  engines need its Java inference API; the duplicate embedded
  `libonnxruntime.so` copies are collapsed at packaging time
  (`packaging.jniLibs.pickFirsts`).

---

## TTS Model Assets & G2P Data (NOT included)

- **Mea VITS2 model weights** — `model.onnx` (~75 MB), together with
  `lexicon.txt` / `tokens.txt` / `fsts/{phone,date,number}.fst`, is packaged as
  `tts-model-v1.zip` (6 files, ~84 MB) and distributed as a separate GitHub
  Release asset. It is **not** in this repository; copyright and licensing of the
  model and voice data remain with the original author(s) — see the release notes.
- **Build-time G2P data** (downloaded by `tools/tts/`, datasets themselves not
  committed):
  - **JMdict** (jmdict-simplified) — © EDRDG, CC BY-SA 4.0
  - **open_jtalk 1.11 dictionary** — © 名古屋工業大学 / NAIST (see `COPYING` in the dictionary package)
  - **CMUdict** (via the `cmudict` package) — BSD-2-Clause
  - **pypinyin** word tables — MIT
  - **`fsts/*.fst`** (rule FSTs for phone/date/number normalization) — Apache-2.0 (sherpa-onnx / icefall model directory)
- **Vendored VITS front-end code** — `tools/tts/vendor/vits_text/` is a copy of MIT-licensed
  VITS / vits-zh implementations; sources and sha256 are recorded in
  `tools/tts/vendor/vits_text/SOURCE.md`.
- **Derived assets shipped inside the APK** — `app/src/main/assets/tts/ja_reading_map.json`
  (derived from JMdict + the open_jtalk dictionary) and
  `app/src/main/assets/tts/en_words.bloom` (derived from the English entries of
  `lexicon.txt`). Redistributing these derived files should respect the data
  licenses listed above.
- Full license breakdown: `tools/tts/README.md` §12.

---

## Retired: Supertonic English TTS model

The Supertone/supertonic English pipeline (BigScience Open RAIL-M, ~263 MB,
`SupertonicEngine.kt` / `SupertonicFrontend.kt`) was adopted on 2026-11 and
**removed on 2026-11-17** when the sherpa-onnx pipeline (en/zh/ja) replaced it
wholesale. Its `LICENSES/OpenRAIL-M.txt` snapshot is likewise no longer
carried. No Supertonic component ships in any build produced after that date.
