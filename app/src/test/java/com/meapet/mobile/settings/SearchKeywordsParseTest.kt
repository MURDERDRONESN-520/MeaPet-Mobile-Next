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

package com.meapet.mobile.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** 关键词表解析：设置页存原文、生效侧读解析结果，两边共用这一份口径。 */
class SearchKeywordsParseTest {

    @Test
    fun `多种分隔符混用 去空去重`() {
        assertEquals(
            listOf("静夜思", "观沧海", "李白"),
            parseClickPoetryKeywords("静夜思, 观沧海、李白，静夜思\n , ")
        )
    }

    @Test
    fun `全空白解析为空表`() {
        assertEquals(emptyList<String>(), parseClickPoetryKeywords(" , 、 \n "))
    }

    @Test
    fun `默认不设关键词 解析为空表`() {
        assertEquals(
            emptyList<String>(),
            parseClickPoetryKeywords(SettingsKeys.Defaults.CLICK_POETRY_SEARCH_KEYWORDS)
        )
    }
}
