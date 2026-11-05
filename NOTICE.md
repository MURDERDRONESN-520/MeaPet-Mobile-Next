# Third-Party Notices

This project includes third-party components distributed under
their respective licenses. These components are NOT covered by
the MIT license of this project.

---

## Project Copyright

This repository is the **community-maintained fork** of MeaPet
(梅尔桌宠) and is the current release line.

- Code written before the fork: **Copyright (c) 2026 llz121517** (original
  MeaPet author; the upstream project is no longer maintained).
- Code written or changed on this release line: **Copyright (c) 2026 FlexiAtom**
  (community edition maintainer).

Both notices are kept in `LICENSE` on purpose. The MIT license the project is
under states that "the above copyright notice and this permission notice shall
be included in all copies", so the fork's authorship is recorded **additively**
rather than by erasing the original line — replacing it would remove a notice
that the license itself requires to be preserved.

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
- **Notes:** 33 icons covering the settings screens, main / overlay
  menus and the input bars, converted from Iconify SVG via
  `tools/svg2vd.py` (see `tools/icons.txt`). Apache 2.0 does not require
  attribution, but credit is given on the in-app About page as good
  practice.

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
| **jlatexmath-android** | 0.2.0 | **GPL-2.0-only** | POM `<licenses>` says `GNU General Public License, version 2`. Pulled in transitively by `markwon:ext-latex`, which is registered in `MarkdownText.kt` (`JLatexMathPlugin.create`), and 77 of its class/font entries are present in the built APK. **See the next section.** |

| slf4j-api | 2.0.16 (transitive via Ktor) | MIT | `META-INF/LICENSE.txt` inside the jar (QOS.ch, permission notice) |

Three artifacts ship as jars that carry no license file, and the local module
cache holds no POM for them, so their terms could not be read from the artifact
here. They are named rather than guessed because they **do** end up in the APK;
check their upstream repositories before each release:

- `com.google.guava:listenablefuture` (1.0, transitive via AndroidX)
- `org.jetbrains:annotations` (13.0 / 23.0.0, transitive via Kotlin)
- `org.jspecify:jspecify` (1.0.0, transitive)

---

## Copyleft component — needs a maintainer decision

`markwon:ext-latex` (chat bubbles render `$$…$$` math) pulls in
**`ru.noties:jlatexmath-android`, whose own POM declares GPL version 2.**
It is compiled into the distributed APK, so this is not a build-time-only
dependency.

This is a pre-existing condition inherited from upstream, not something this
fork introduced — but the fork is the distributor now, and the obligation
attaches to whoever distributes the combined binary. Two honest ways out:

1. **Keep it and comply**: ship the corresponding source for the GPL-2 portion
   alongside the APK (the Markwon LaTeX plugin and jlatexmath-android are both
   open source; point at the exact versions), and stop describing the project
   as plain "MIT" in prose that implies the whole binary is MIT.
2. **Remove it**: drop `markwon-ext-latex` from `app/build.gradle.kts` and the
   `JLatexMathPlugin` registration in `MarkdownText.kt`; `$$…$$` then renders
   as literal text. This deletes the only GPL-2 code in the APK.

Which one to take is a licensing decision for the maintainer; it is recorded
here rather than decided silently.

---

## Bundled data assets

- **Pinyin dictionaries** — `app/src/main/assets/pinyin/zh_pinyin.txt`
  (41,923 单字) and `zh_phrases.txt` (47,111 词组), used by the local TTS
  front-end (`tts/g2p/PinyinDict.kt`).
  Their stated sources, per that file's own documentation: the single-character
  table follows the **kMandarin** reading (part of the Unicode **Unihan**
  database, distributed under the Unicode License), and the phrase table is the
  **pypinyin** dictionary (MIT).
  *Unverified:* no upstream file or copy of the license was kept next to these
  assets; before redistributing, pin the exact upstream revision and drop the
  Unicode License / pypinyin MIT text into this directory.
- **Character voice lines** — `app/src/main/assets/voice/{upper,lower_left,lower_right}/*.wav`
  (26 files, 2.5 MB), played by `live2d/audio/VoicePlayer.kt` as the touch-zone
  voice lines. They arrived with commit `ba3e615` and **their provenance is not
  recorded anywhere in this repository**. Copyright almost certainly belongs to
  whoever produced the 梅尔/梅娅 character work (see the model section above).
  *Action needed*: record the source and permission terms here before shipping
  another release that carries them.
- **Live2D shader fonts** — `assets/org/scilab/forge/jlatexmath/fonts/licences/`
  inside the jlatexmath AAR carry the Knuth License, the `dsrom` license and an
  SIL Open Font License text; they travel with that component.
