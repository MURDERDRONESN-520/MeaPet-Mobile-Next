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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaTextsTest {

    @Test
    fun defaults_coverAllLanguages() {
        for (lang in AiLanguage.entries) {
            val text = PersonaTexts.DEFAULTS.getValue(lang)
            assertTrue("变体不能是空的: $lang", text.isNotBlank())
        }
    }

    /** zh 变体必须字节级等于既有出厂值——存量装机的读数不能因为 L4-B 变一个字。 */
    @Test
    fun zhVariant_equalsLegacyFactoryValue() {
        assertEquals(
            com.meapet.mobile.settings.SettingsKeys.Defaults.SYSTEM_PROMPT,
            PersonaTexts.DEFAULTS.getValue(AiLanguage.ZH)
        )
    }

    /** 十条承重条款（MemoryOpsProtocol 的人设豁免引用的就是这套上限），三变体逐条在场。 */
    @Test
    fun loadBearingClauses_presentInAllVariants() {
        for ((lang, text) in PersonaTexts.DEFAULTS) {
            when (lang) {
                AiLanguage.ZH -> {
                    assertTrue(text.contains("句尾必带喵"))
                    assertTrue(text.contains("10-25字"))
                    assertTrue(text.contains("禁感叹号"))
                    assertTrue(text.contains("对用户唯一亲密称呼为主人"))
                    assertTrue(text.contains("对话示例"))
                }
                AiLanguage.EN -> {
                    assertTrue(text.contains("nya"))
                    assertTrue(text.contains("10-25 words"))
                    assertTrue(text.contains("no exclamation marks"))
                    assertTrue(text.contains("only intimate way"))
                    assertTrue(text.contains("Dialogue examples"))
                }
                AiLanguage.JA -> {
                    assertTrue(text.contains("にゃ"))
                    assertTrue(text.contains("10〜25字"))
                    assertTrue(text.contains("感嘆符"))
                    assertTrue(text.contains("唯一の親密な呼び方"))
                    assertTrue(text.contains("会話例"))
                }
            }
        }
    }

    /** 键缺席 = 出厂跟随语言。 */
    @Test
    fun resolve_absentKey_followsLanguage() {
        assertEquals(PersonaTexts.DEFAULTS.getValue(AiLanguage.ZH), PersonaTexts.resolve(null, AiLanguage.ZH))
        assertEquals(PersonaTexts.DEFAULTS.getValue(AiLanguage.EN), PersonaTexts.resolve(null, AiLanguage.EN))
        assertEquals(PersonaTexts.DEFAULTS.getValue(AiLanguage.JA), PersonaTexts.resolve(null, AiLanguage.JA))
    }

    /** 自定义值永远原样（人裁「用户自定义的人设永远原样尊重」），不随语言变。 */
    @Test
    fun resolve_customValue_stableAcrossLanguages() {
        val custom = "你是测试人设，语气随意。"
        for (lang in AiLanguage.entries) {
            assertEquals(custom, PersonaTexts.resolve(custom, lang))
        }
    }

    /** 与任一变体等值的存量盘值按出厂处理——旧版复位把 zh 变体落过盘，切语言不能还念旧值。 */
    @Test
    fun resolve_factoryVariantOnDisk_normalizedToCurrentLanguage() {
        for ((lang, variant) in PersonaTexts.DEFAULTS) {
            assertEquals(
                "盘上的 ${lang.name} 变体切语言后应按出厂解析",
                PersonaTexts.DEFAULTS.getValue(AiLanguage.EN),
                PersonaTexts.resolve(variant, AiLanguage.EN)
            )
        }
    }

    @Test
    fun isFactoryVariant_matchesAllVariantsAndRejectsCustom() {
        for (variant in PersonaTexts.DEFAULTS.values) {
            assertTrue(PersonaTexts.isFactoryVariant(variant))
        }
        assertFalse(PersonaTexts.isFactoryVariant("自定义人设"))
        assertFalse(PersonaTexts.isFactoryVariant(""))
    }
}
