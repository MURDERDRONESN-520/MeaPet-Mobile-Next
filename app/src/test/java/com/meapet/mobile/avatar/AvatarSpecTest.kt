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

package com.meapet.mobile.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 头像两档的编解码与"只允许 1 个字"的判据。
 *
 * 判据必须按**字素**：`👨‍🎓` 在 UTF-16 里是 5 个 code unit（两个代理对夹一个 ZWJ），
 * 按长度判会把用户眼里明明"一个字符"的东西拒掉——那是这一格最容易写错的地方，所以钉住。
 */
class AvatarSpecTest {

    @Test
    fun encodeDecodeRoundTripsBothModes() {
        for (spec in listOf(
            AvatarSpec.Letter(""),
            AvatarSpec.Letter("喵"),
            AvatarSpec.Image("/data/user/0/x/files/avatar/avatar_1793898721.png"),
        )) {
            assertEquals("往返必须原样回来: $spec", spec, AvatarSpec.decode(AvatarSpec.encode(spec)))
        }
    }

    @Test
    fun emptyValueIsTheFactoryLetter() {
        assertEquals(AvatarSpec.Letter(""), AvatarSpec.decode(""))
        assertEquals(AvatarSpec.Default, AvatarSpec.decode(""))
    }

    @Test
    fun singleGraphemeAcceptsCjkAndZwjEmoji() {
        assertTrue(isSingleGrapheme("喵"))
        assertTrue("组合 emoji 在用户眼里就是一个字符", isSingleGrapheme("👨‍🎓"))
        assertTrue("首尾空白不算内容", isSingleGrapheme("  a  "))
        assertTrue("空串合法＝回落出厂 M", isSingleGrapheme(""))
        assertFalse(isSingleGrapheme("ab"))
        assertFalse(isSingleGrapheme("喵呜"))
    }

    /**
     * 组合 emoji（ZWJ 序列）这一格**不在 JVM 上钉**，这是实测出来的决定，不是偷懒：
     * 同一个字符串在两个 JDK 上给出不同答案——命令行那台（JDK 26）把 `👨‍🎓` 数成 3 个字素，
     * Gradle 跑测试用的那台数成 1 个。把它写成断言就是一颗跟着工具链版本漂的 flaky 测试。
     * Android 侧由 ICU 背书，ZWJ 序列恒为 1 个字素；那一格进人测卡，在真机上验。
     */
    @Test
    fun firstGraphemeTakesExactlyOneCluster() {
        assertEquals("喵", firstGrapheme("喵呜"))
        assertEquals("a", firstGrapheme("abc"))
        assertEquals("", firstGrapheme(""))
        assertEquals("ab".take(1), firstGrapheme("ab"))
    }

}
