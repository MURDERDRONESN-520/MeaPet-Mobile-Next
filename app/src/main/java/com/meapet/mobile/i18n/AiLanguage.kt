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

package com.meapet.mobile.i18n

/**
 * AI 链路语言（i18n L4，#161）：提示词/协议/人设变体与回复语言指令的语种键。
 *
 * 与 UI 语言（AppLocales 的 tag）是两层：tag 回落「跟随系统」，AI 侧需要一个
 * **具体语种**才能选变体——所以 tag → 枚举的解析独立成 [AppLangResolver]。
 */
enum class AiLanguage {
    ZH, EN, JA;

    /**
     * wttr.in 的现象语种档（i18n L4-E，#177）。wttr.in 用 `zh-cn` / `en` / `ja` 三档，
     * 与语言 tag 的写法不同（无国家码、小写），不能拿 `tag` 直接拼。
     */
    val wttrLang: String
        get() = when (this) {
            ZH -> "zh-cn"
            EN -> "en"
            JA -> "ja"
        }

    companion object {
        /** 语言 tag（zh-CN / en-US / ja-JP 等）→ 枚举；只看主子码，未知回落 ZH（项目默认语）。 */
        fun fromTag(tag: String?): AiLanguage {
            val t = tag?.trim()?.lowercase() ?: return ZH
            val primary = t.substringBefore('-')
            return when (primary) {
                "zh" -> ZH
                "en" -> EN
                "ja" -> JA
                else -> ZH
            }
        }
    }
}
