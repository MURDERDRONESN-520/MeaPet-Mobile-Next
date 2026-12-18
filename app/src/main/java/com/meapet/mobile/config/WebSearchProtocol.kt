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
 * 自定义搜索服务的**鉴权协议族**（不是搜索语义）。
 *
 * 两种协议都走同一套纯搜索接口（`POST {base}/search`、`POST {base}/fetch`），
 * 区别只在凭证头和版本头：
 * - [OPENAI]：`Authorization: Bearer <key>`；
 * - [ANTHROPIC]：`x-api-key: <key>` + `anthropic-version: 2023-06-01`。
 *
 * 旧值/未知值回落 [OPENAI]：OpenAI 兼容网关更常见，至少鉴权形状是对的。
 */
enum class WebSearchProtocol(val id: String) {
    OPENAI("openai"),
    ANTHROPIC("anthropic");

    companion object {
        fun parse(raw: String?): WebSearchProtocol =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: OPENAI
    }
}
