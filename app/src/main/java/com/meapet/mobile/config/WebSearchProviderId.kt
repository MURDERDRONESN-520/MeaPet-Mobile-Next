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

package com.meapet.mobile.config

/**
 * 联网搜索档位（人裁 2026-11-26：三档滑条，一个控件说清全部）。
 *
 * - [OFF]：不装联网工具，一个请求都不发；
 * - [DEEPSEEK]：走 DeepSeek 服务端搜索，复用主 LLM 的 key——所以主模型必须是 DeepSeek 的，且会花钱；
 * - [ANYSEARCH]：AnySearch 匿名搜索，免 key；可选的高级项里能填自己的 key。
 *
 * 不再有「自动」档：它要么匹配聊天端点、要么失败回退 AnySearch，两处都退化成别的档，
 * 三档滑条上是多余的第四选项。旧值 `auto` 的存档回落 [OFF]（宁可不联网，也不猜用户意图）。
 */
enum class WebSearchProviderId(val id: String) {
    OFF("off"),
    DEEPSEEK("deepseek"),
    ANYSEARCH("anysearch");

    companion object {
        fun parse(raw: String?): WebSearchProviderId =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: OFF
    }
}
