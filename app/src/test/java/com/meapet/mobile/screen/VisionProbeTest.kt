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

package com.meapet.mobile.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 探测题判分：只有「看了图」才答得出，故答案必须精确对上测试图里的数字。 */
class VisionProbeTest {

    @Test
    fun exactDigit_isCorrect() {
        assertTrue(VisionProbe.isCorrect("7"))
        assertTrue(VisionProbe.isCorrect(" 7\n"))
    }

    @Test
    fun answerWithSurroundingWords_isStillCorrect() {
        assertTrue(VisionProbe.isCorrect("图中的数字是 7。"))
    }

    @Test
    fun wrongDigit_isNotCorrect() {
        assertFalse(VisionProbe.isCorrect("1"))
        assertFalse(VisionProbe.isCorrect("17"))
        assertFalse(VisionProbe.isCorrect("7 或者 8"))
    }

    @Test
    fun refusalOrEmpty_isNotCorrect() {
        assertFalse(VisionProbe.isCorrect(""))
        assertFalse(VisionProbe.isCorrect("抱歉，我看不到图片。"))
    }

    @Test
    fun questionFollowsLanguage() {
        // 题干随 AI 语种出（i18n L4-E，#177），判分仍只看数字
        assertTrue(VisionProbe.question(com.meapet.mobile.i18n.AiLanguage.ZH).contains("数字"))
        assertTrue(VisionProbe.question(com.meapet.mobile.i18n.AiLanguage.EN).contains("number"))
        assertTrue(VisionProbe.question(com.meapet.mobile.i18n.AiLanguage.JA).contains("数字"))
    }
}
