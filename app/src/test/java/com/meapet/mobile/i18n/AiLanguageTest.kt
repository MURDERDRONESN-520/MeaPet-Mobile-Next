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

import org.junit.Assert.assertEquals
import org.junit.Test

class AiLanguageTest {

    @Test
    fun fromTag_mapsPrimarySubcode() {
        assertEquals(AiLanguage.ZH, AiLanguage.fromTag("zh-CN"))
        assertEquals(AiLanguage.ZH, AiLanguage.fromTag("zh-TW"))
        assertEquals(AiLanguage.EN, AiLanguage.fromTag("en-US"))
        assertEquals(AiLanguage.EN, AiLanguage.fromTag("en-GB"))
        assertEquals(AiLanguage.JA, AiLanguage.fromTag("ja-JP"))
    }

    @Test
    fun fromTag_isCaseAndWhitespaceTolerant() {
        assertEquals(AiLanguage.EN, AiLanguage.fromTag(" EN-us "))
        assertEquals(AiLanguage.JA, AiLanguage.fromTag("JA"))
    }

    @Test
    fun fromTag_unknownJunkAndNullFallBackToZh() {
        assertEquals(AiLanguage.ZH, AiLanguage.fromTag("fr-FR"))
        assertEquals(AiLanguage.ZH, AiLanguage.fromTag(""))
        assertEquals(AiLanguage.ZH, AiLanguage.fromTag(null))
    }

    @Test
    fun resolve_systemSentinelUsesProvider() {
        assertEquals(
            AiLanguage.EN,
            AppLangResolver.resolve("system") { "en-US" }
        )
        assertEquals(
            AiLanguage.JA,
            AppLangResolver.resolve("system") { "ja-JP" }
        )
        assertEquals(
            AiLanguage.ZH,
            AppLangResolver.resolve("system") { null }
        )
    }

    @Test
    fun resolve_explicitTagIgnoresProvider() {
        assertEquals(
            AiLanguage.JA,
            AppLangResolver.resolve("ja-JP") { "en-US" }
        )
    }
}
