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

package com.meapet.mobile.screen.dlc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 统一能力注册表的形状（dlc-as-plain-import 步 6 之后：这张表只有内置项）。
 *
 * 原先它分两半并钉两件事——核心项 locked 不可关、DLC 项两态分离（导入/启用，未导入不可启用）。
 * 后半随「能力靠声明存在」这条要素判死一起剪除，故本文件的断言换成三条：
 * ① 内置入口全登记、登记即在（没有任何开关能关掉入口）；
 * ② 小工具五项恒在——不靠导入声明包、也不靠装载开关，且每一项都能解析出菜单文案；
 * ③ slash 预览与注册表一致：表与 SlashCommand 的表一旦错位，当场少一条或多一条。
 */
class CapabilityRegistryTest {

    @Test
    fun `内置入口全部登记且登记即在`() {
        // slash 17 条（/memory 已废止；/notes 补于 menu-to-widget-entry）+ widget games 1
        // + overlay 5 项 + 小工具 5 项 = 28。
        assertEquals(28, CapabilityRegistry.coreEntries.size)
        assertTrue("内置项必须全部可见", CapabilityRegistry.coreEntries.all { CapabilityRegistry.isVisible(it.id) })

        assertTrue(CapabilityRegistry.isVisible("/quit"))
        assertTrue(CapabilityRegistry.isVisible("widget:games"))
        assertTrue(CapabilityRegistry.isVisible("overlay:settings"))
        // 未登记的 id 仍然判假——表不是「什么都算可见」
        assertFalse(CapabilityRegistry.isVisible("no-such-entry"))
    }

    @Test
    fun `小工具五项内置恒在且都有菜单文案`() {
        assertEquals(ToolboxCapabilities.KNOWN, CapabilityRegistry.toolboxEntries.map { it.id }.toSet())
        ToolboxCapabilities.KNOWN.forEach { id ->
            assertTrue("内置能力 $id 必须在表里", CapabilityRegistry.isVisible(id))
            // 菜单按 labelResOf 解析文案：给不出文案的那一项在菜单里渲不出来（子项只有这一种来源）
            assertNotNull("内置能力 $id 必须有菜单文案", ToolboxCapabilities.labelResOf(id))
        }
    }

    @Test
    fun `菜单移出的三个overlay id已删且slash不受影响`() {
        // menu-to-widget-entry：日记/记事本/关系从三点菜单移出，删三个无消费方 overlay id。
        assertFalse("overlay:diary 已删", CapabilityRegistry.isVisible("overlay:diary"))
        assertFalse("overlay:affection 已删", CapabilityRegistry.isVisible("overlay:affection"))
        assertFalse("overlay:memory 已删", CapabilityRegistry.isVisible("overlay:memory"))
        // 保留的 overlay id 不受影响
        assertTrue(CapabilityRegistry.isVisible("overlay:settings"))
        assertTrue(CapabilityRegistry.isVisible("overlay:compact"))
        // slash 不在射程：/diary /affection 仍可见，ENTRIES 不丢；/notes 补于本次（记事本原本无斜杠入口）
        assertTrue("slash /diary 保留", CapabilityRegistry.isVisible("/diary"))
        assertTrue("slash /affection 保留", CapabilityRegistry.isVisible("/affection"))
        assertTrue("slash /notes 已补", CapabilityRegistry.isVisible("/notes"))
        assertTrue(com.meapet.mobile.chat.SlashCommand.ENTRIES.any { it.name == "/diary" })
        assertTrue(com.meapet.mobile.chat.SlashCommand.ENTRIES.any { it.name == "/affection" })
        assertTrue(com.meapet.mobile.chat.SlashCommand.ENTRIES.any { it.name == "/notes" })
    }

    @Test
    fun `slash 预览与注册表一致`() {
        // 收编生效的现形状：ENTRIES 恰好等于「登记在表里的 SLASH 项」。
        // 表 17 条（/memory 已废止 1.8.4；/notes 补于 menu-to-widget-entry）。
        val tableIds = CapabilityRegistry.coreEntries
            .filter { it.kind == CapabilityKind.SLASH }
            .map { it.id }
        assertEquals(17, tableIds.size)
        assertEquals(tableIds.toSet(), com.meapet.mobile.chat.SlashCommand.ENTRIES.map { it.name }.toSet())
    }
}
