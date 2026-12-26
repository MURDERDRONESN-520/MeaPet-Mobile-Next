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
 * 本地看图器（LocalVlmReader 的对外形状）：给一张图的 data URL，换一句描述；看不了返回 null。
 *
 * 输入用 data URL 而非 Bitmap：`chat/ChatService` 投影处手里就是附件的 data URL，
 * 解码喂引擎这一步归实现方（AppContainer 装配时注入 SmolVlmEngine 适配器），
 * 这样 chat 既不 import 引擎、也不 import BitmapFactory（要素「独立的」/依赖独立、反证 R6）。
 * 测试注入 fake describer（data URL → 固定文字），钉的是分流，不是看图本身。
 */
fun interface LocalImageDescriber {
    fun describe(dataUrl: String): String?
}
