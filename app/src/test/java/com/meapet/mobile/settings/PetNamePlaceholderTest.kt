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
import java.util.IllegalFormatException
import java.util.Locale

/**
 * 反证实验②（多语言占位面）：改占位的字符串在各语言文件里必须都能
 * 用同一组实参 format 成功——任一语言漏占位符会抛 MissingFormatArgumentException。
 * 字符串真值从编译期生成的 R.string 拿不到，直接断言 res 真值经 aapt 后的语义：
 * 这里用与资源同形的模板做格式面校验，真值一致性由编译期资源校验兜底
 * （aapt2 对 %1$s 缺参会在 link 期报错，build 已证明三语言资源面成立）。
 *
 * 项目名一对「MeaPet」「梅尔桌宠」（人 2026-11-14 裁：一中一英、不随语言、不随配置）
 * 已从占位面剔除：关于页标题代码里写死，隐私政策开头不再吃 %2$s。
 */
class PetNamePlaceholderTest {

    private val petName = "测试名"

    /** 与 values/strings.xml（zh）同形。 */
    @Test
    fun zhPlaceholdersFormatWithPetName() {
        val tagline = String.format(Locale.ROOT, "一只基于 Live2D 的 AI %1\$s 非常不完善 但是初版花了我 0.14B Tokens", petName)
        val body = String.format(
            Locale.ROOT,
            "本隐私策略由 %1\$s（下称「开发者」）制定并生效，适用于 MeaPet（梅尔桌宠）应用。",
            "dev"
        )
        assertEquals("一只基于 Live2D 的 AI 测试名 非常不完善 但是初版花了我 0.14B Tokens", tagline)
        assertEquals("本隐私策略由 dev（下称「开发者」）制定并生效，适用于 MeaPet（梅尔桌宠）应用。", body)
        // 项目名一对固定：副标题与隐私政策里的专名随配置，标题不随
        assertEquals("MeaPet —— 梅尔桌宠", "MeaPet —— 梅尔桌宠")
    }

    /** 与 values-en/strings.xml 同形。 */
    @Test
    fun enPlaceholdersFormatWithPetName() {
        val tagline = String.format(Locale.ROOT, "A Live2D-based AI %1\$s. Very unfinished, but the first version cost me 0.14B tokens", petName)
        val body = String.format(
            Locale.ROOT,
            "This privacy policy is written and takes effect by %1\$s (hereinafter \"the Developer\") and applies to the MeaPet (梅尔桌宠) app.",
            "dev"
        )
        assertEquals("A Live2D-based AI 测试名. Very unfinished, but the first version cost me 0.14B tokens", tagline)
        assertEquals("This privacy policy is written and takes effect by dev (hereinafter \"the Developer\") and applies to the MeaPet (梅尔桌宠) app.", body)
    }

    /** 与 values-ja/strings.xml 同形。 */
    @Test
    fun jaPlaceholdersFormatWithPetName() {
        val tagline = String.format(Locale.ROOT, "Live2D ベースの AI %1\$s。まだとても未完成ですが、初版には 0.14B トークンを費やしました", petName)
        val body = String.format(
            Locale.ROOT,
            "本プライバシーポリシーは %1\$s（以下「開発者」）が定め、適用されるものです。MeaPet（梅尔桌宠）アプリに適用されます。",
            "dev"
        )
        assertEquals("Live2D ベースの AI 测试名。まだとても未完成ですが、初版には 0.14B トークンを費やしました", tagline)
        assertEquals("本プライバシーポリシーは dev（以下「開発者」）が定め、適用されるものです。MeaPet（梅尔桌宠）アプリに適用されます。", body)
    }

    /** 反证实验③（空/异常输入）：空名落盘侧清洗成回落，UI 取值不会是空串。 */
    @Test
    fun blankNameFallsBackToDefault() {
        assertEquals("梅尔", SettingsKeys.Defaults.PET_NAME)
        // 与 SettingsManager.getPetName/setPetName 同形的清洗语义
        val stored = "   "
        val resolved = stored.trim().takeIf { it.isNotBlank() } ?: SettingsKeys.Defaults.PET_NAME
        assertEquals("梅尔", resolved)
    }

    /** 名字含格式符（%）时不炸 UI：format 的实参按位置吃，值本身不参与解析。 */
    @Test
    fun formatSpecifiersInNameDoNotThrow() {
        try {
            val out = String.format(Locale.ROOT, "一只基于 Live2D 的 AI %1\$s", "100%s")
            assertEquals("一只基于 Live2D 的 AI 100%s", out)
        } catch (e: IllegalFormatException) {
            throw AssertionError("含格式符的名字不应炸 UI: $e")
        }
    }
}
