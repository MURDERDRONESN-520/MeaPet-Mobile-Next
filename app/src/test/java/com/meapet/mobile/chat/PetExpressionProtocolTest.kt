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

package com.meapet.mobile.chat

import com.meapet.mobile.i18n.AiLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 表情标记协议：提示词注入内容与 （/名称） 解析（纯 JVM，无 Android 依赖）。 */
class PetExpressionProtocolTest {

    @Test
    fun describe_returns_null_when_model_has_no_expressions() {
        assertNull(PetExpressionProtocol.describe(AiLanguage.ZH, emptyList()))
        assertNull(PetExpressionProtocol.describe(AiLanguage.EN, emptyList()))
        assertNull(PetExpressionProtocol.describe(AiLanguage.JA, emptyList()))
    }

    @Test
    fun describe_lists_every_name_and_teaches_marker_syntax() {
        val names = listOf("惊讶", "脸红")
        for (lang in AiLanguage.values()) {
            val p = PetExpressionProtocol.describe(lang, names)!!
            assertTrue(p.contains("惊讶") && p.contains("脸红"))
            assertTrue("提示词要示范 （/ 标记写法", p.contains("（/"))
        }
        // 中文按顿号分隔，英文按逗号
        assertTrue(PetExpressionProtocol.describe(AiLanguage.ZH, names)!!.contains("惊讶、脸红"))
        assertTrue(PetExpressionProtocol.describe(AiLanguage.EN, names)!!.contains("惊讶, 脸红"))
    }

    @Test
    fun extract_matches_both_widths_and_exact_names_only() {
        val names = listOf("惊讶", "脸红")
        assertEquals(listOf("惊讶"), PetExpressionProtocol.extractNames("（/惊讶）真的吗？", names))
        assertEquals(listOf("脸红"), PetExpressionProtocol.extractNames("(/脸红)", names))
        assertEquals(
            listOf("惊讶", "脸红"),
            PetExpressionProtocol.extractNames("（/惊讶）然后（/脸红）", names),
        )
        // 括号内空白（全角/半角）容忍
        assertEquals(listOf("惊讶"), PetExpressionProtocol.extractNames("（ / 惊讶 ）", names))
        assertEquals(listOf("惊讶"), PetExpressionProtocol.extractNames("(/  惊讶）", names))
        // 未知名字 / 普通文本 / 跨行 → 不触发
        assertEquals(emptyList<String>(), PetExpressionProtocol.extractNames("（/不存在）", names))
        assertEquals(emptyList<String>(), PetExpressionProtocol.extractNames("只是普通的一句话", names))
        assertEquals(emptyList<String>(), PetExpressionProtocol.extractNames("（/惊\n讶）", names))
        // 模型没有表情名时一律不认
        assertEquals(emptyList<String>(), PetExpressionProtocol.extractNames("（/惊讶）", emptyList()))
        // 带有表情名的普通括号文本（没有 /）不触发
        assertEquals(emptyList<String>(), PetExpressionProtocol.extractNames("（惊讶）", names))
    }
}
