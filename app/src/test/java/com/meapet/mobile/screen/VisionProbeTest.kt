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
}
