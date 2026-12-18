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
 * 联网搜索档位（人裁 2026-11-26 三档滑条；2026-12-14 加自定义档成四档）。
 *
 * - [OFF]：不装联网工具，一个请求都不发；
 * - [DEEPSEEK]：走 DeepSeek 服务端搜索，复用主 LLM 的 key——所以主模型必须是 DeepSeek 的，且会花钱；
 * - [ANYSEARCH]：AnySearch 匿名搜索，免 key；可选的高级项里能填自己的 key；
 * - [CUSTOM]：用户自己的纯搜索服务（`/search` + `/fetch`），端点、Key、鉴权协议单独配置。
 *
 * 自定义端点从 DeepSeek/AnySearch 里独立出来：那两个档回到纯官方端点，
 * 想换服务就切到 [CUSTOM]，不再往单个 provider 上挂半套自定义。
 *
 * 不再有「自动」档：它要么匹配聊天端点、要么失败回退 AnySearch，两处都退化成别的档。
 * 旧值 `auto` 的存档回落 [OFF]（宁可不联网，也不猜用户意图）。
 */
enum class WebSearchProviderId(val id: String) {
    OFF("off"),
    DEEPSEEK("deepseek"),
    ANYSEARCH("anysearch"),
    CUSTOM("custom");

    companion object {
        fun parse(raw: String?): WebSearchProviderId =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: OFF
    }
}
