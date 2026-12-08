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

## Live2D Cubism Framework (Java)

- **Location in this repo:** `app/src/main/java/com/live2d/`
- **Copyright:** Copyright(c) Live2D Inc. All rights reserved.
- **License:** Live2D Open Software License Agreement
- **License text:** `app/src/main/java/com/live2d/LICENSE.md`
- **URL:** https://www.live2d.com/eula/live2d-open-software-license-agreement_en.html

---

## Live2D Cubism Framework Shader Resources

- **Location in this repo:** `app/src/main/assets/com/live2d/`
  (GLSL shader sources under `sdk/cubism/framework/shaders/`)
- **Copyright:** Copyright(c) Live2D Inc. All rights reserved.
- **License:** Live2D Open Software License Agreement
- **License text:** `app/src/main/assets/com/live2d/LICENSE.md`
- **URL:** https://www.live2d.com/eula/live2d-open-software-license-agreement_en.html
- **Notes:** These shader assets ship with the Cubism Java Framework,
  which is part of Live2D Cubism Components and is available under the
  Open Software License (same as the Framework code above). They are
  **not** the sample character models listed under Live2D's Free
  Material License. Only **Cubism Core** is under the Proprietary
  Software License — see the next section.

---

## Live2D Cubism Core (NOT included)

Live2D Cubism Core is **not distributed** in this repository.
It must be downloaded separately from the official Live2D website:

  https://www.live2d.com/download/cubism-sdk/download-java/

Cubism Core is subject to the **Live2D Proprietary Software License
Agreement**, which you must accept directly with Live2D Inc.
when downloading.

  https://www.live2d.com/eula/live2d-proprietary-software-license-agreement_en.html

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
- **Notes:** 36 icons (the MDI entries of `tools/icons.txt`) covering the
  settings screens, main / overlay menus and the input bars, converted from
  Iconify SVG via `tools/svg2vd.py`. Apache 2.0 does not require attribution,
  but credit is given on the in-app About page as good practice.
- **Not MDI:** `ic_menu_compact` (the `/compact` menu entry, added in
  1.8.0) is hand-drawn by this project's maintainer, and so are
  `ic_regenerate` / `ic_copy` (the two quick-action icons under the latest
  assistant reply, added in 1.8.0). They are deliberately listed here so the
  33-icon MDI count above stays honest, and they carry no third-party
  license obligation.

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
| Kotlin stdlib, kotlinx-coroutines, kotlinx-serialization | 2.2.10 / 1.9.0 / 1.7.3 | Apache-2.0 (with the Kotlin runtime's classpath exception) | POM `<licenses>` |
| Ktor client (core, cio, content-negotiation, logging, serialization) | 3.1.0 | Apache-2.0 | POM `<licenses>` |
| Markwon (core, ext-tables, ext-strikethrough, linkify, inline-parser) | 4.6.2 | Apache-2.0 | POM `<licenses>` |
| commonmark-java (+ GFM strikethrough / tables extensions) | transitive via Markwon | **BSD-2-Clause** | `META-INF/LICENSE.txt` inside the jar (two conditions); its POM carries no `<licenses>` block, so the bundled text is the authority |
| okio | transitive via Ktor | Apache-2.0 | POM `<licenses>` |
| **ONNX Runtime Android** | 1.24.3 | **MIT** | POM `<licenses>`; `libonnxruntime.so` is packaged into the APK (since 1.7.2) rather than downloaded at runtime |
| zip4j | 2.11.5 | Apache-2.0 | POM `<licenses>`; used by the encrypted export bundle |
| slf4j-api | 2.0.16 (transitive via Ktor) | MIT | `META-INF/LICENSE.txt` inside the jar (QOS.ch, permission notice) |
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
(`com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.1`, see
`gradle/libs.versions.toml`). It is fetched from JitPack at build time and is
**not distributed** in this repository.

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
