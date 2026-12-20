/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

package com.meapet.mobile.vision

/**
 * 本机读字器（OCR 腿的对外形状，attachment-local-view-choice 人裁 2026-12-20②：
 * 「OCR 随本地识图绑定的，需要 OCR 和 VLM 一起」）：给一张图的 data URL，换识别出的文字；读不了返回 null。
 *
 * 与 [LocalImageDescriber] 同一接缝理由（反证 R6）：`chat/ChatService` 投影处手里就是附件的 data URL，
 * 解码喂引擎这一步归实现方（AppContainer 装配时由 OcrReader 实现本接缝），
 * chat 既不 import 引擎、也不 import BitmapFactory。
 * 测试注入 fake reader（data URL → 固定文字），钉的是两腿投法，不是 OCR 本身。
 */
fun interface LocalTextReader {
    fun readText(dataUrl: String): String?
}
