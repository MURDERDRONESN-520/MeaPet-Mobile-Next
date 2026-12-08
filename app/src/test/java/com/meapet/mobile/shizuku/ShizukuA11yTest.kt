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

package com.meapet.mobile.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ShizukuA11y] 纯串运算的钉：授权串是「其它应用共用」的资源，追加/摘除算错一个分隔符
 * 就是把别人的服务抹掉——这里的每个断言都在防那种事故。
 */
class ShizukuA11yTest {

    private val self = "com.meapet.mobile/.screen.ScreenRecognitionService"
    private val other = "com.foo/.BarService"

    @Test
    fun normalize_trimsDropsEmptyDedupsKeepsOrder() {
        assertEquals("a:b", ShizukuA11y.normalize(" a : b : a : "))
        assertEquals("", ShizukuA11y.normalize(null))
        assertEquals("", ShizukuA11y.normalize("  : "))
        assertEquals("a", ShizukuA11y.normalize("a"))
    }

    @Test
    fun appendSelf_addsOnlyWhenMissing() {
        assertEquals(self, ShizukuA11y.appendSelf(null, self))
        assertEquals(self, ShizukuA11y.appendSelf("", self))
        assertEquals("$other:$self", ShizukuA11y.appendSelf(other, self))
        // 已在串里：原样返回规范化结果，绝不重复追加
        assertEquals(other, ShizukuA11y.appendSelf(other, other))
    }

    @Test
    fun appendSelf_matchesCaseInsensitively() {
        // 系统串里的大小写可能与 flattenToString 不同（11-08 实测出现过），按不敏感判在：
        // 串里已有大写形态时按小写形态再来一次追加，应判「已在」原样返回
        assertEquals(self.uppercase(), ShizukuA11y.appendSelf(self.uppercase(), self))
    }

    @Test
    fun removeSelf_removesOnlySelf() {
        assertEquals(other, ShizukuA11y.removeSelf("$other:$self", self))
        assertEquals("", ShizukuA11y.removeSelf(self, self))
        assertEquals(other, ShizukuA11y.removeSelf(other, self))
        assertEquals("a:b", ShizukuA11y.removeSelf("a:$self:b", self))
        // 目标不在串里：原样返回，绝不误伤
        assertEquals("a:$self:b", ShizukuA11y.removeSelf("a:$self:b", "nope"))
    }

    @Test
    fun toggleRoundTrip_restoresOthersIntact() {
        val original = "$other:$self:com.third/.ThirdService"
        val toggled = ShizukuA11y.removeSelf(ShizukuA11y.normalize(original), self)
        assertFalse(ShizukuA11y.componentIn(toggled, self))
        val restored = ShizukuA11y.appendSelf(toggled, self)
        assertEquals(other + ":com.third/.ThirdService:" + self, restored)
    }

    @Test
    fun componentIn_isCaseInsensitive() {
        assertTrue(ShizukuA11y.componentIn(self.uppercase(), self))
        assertTrue(ShizukuA11y.componentIn(self, self))
        assertFalse(ShizukuA11y.componentIn(other, self))
        assertFalse(ShizukuA11y.componentIn("", self))
    }
}
