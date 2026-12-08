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

import android.os.LocaleList

/**
 * tag → [AiLanguage] 解析（i18n L4，#161）。
 *
 * 输入是 [com.meapet.mobile.ui.i18n.AppLocales.effectiveLanguage] 的返回值：
 * "system" / "zh-CN" / "en-US" / "ja-JP"。**"system" 本身不指任何语种**——
 * 需把系统首 locale 落成具体 tag 后再映射；系统 locale 也认不出时回落 ZH
 * （项目默认语，与旧版全员中文现状一致）。
 *
 * 仅供无 Context 的纯 Kotlin 层（ChatService/MemoryManager/TtsManager 等）经
 * AppContainer 注入的 provider 使用，不反向依赖 UI 包。
 */
object AppLangResolver {

    /**
     * 解析应用语言为 AI 语种。
     *
     * @param effectiveTag AppLocales.effectiveLanguage(context) 的返回值
     * @param systemTagProvider "system" 哨兵时取系统首 locale tag 的出口
     *   （AppContainer 注入 `LocaleList.getDefault()[0].toLanguageTag()`，测试可桩定）
     */
    fun resolve(effectiveTag: String, systemTagProvider: () -> String?): AiLanguage =
        if (effectiveTag == com.meapet.mobile.ui.i18n.AppLocales.SYSTEM) {
            AiLanguage.fromTag(systemTagProvider())
        } else {
            AiLanguage.fromTag(effectiveTag)
        }

    /** 系统首 locale tag；空列表/异常回落 null（再由 fromTag 回落 ZH）。 */
    fun systemTag(): String? = try {
        LocaleList.getDefault().get(0)?.toLanguageTag()
    } catch (_: Exception) {
        null
    }
}
