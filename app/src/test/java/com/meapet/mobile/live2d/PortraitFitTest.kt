package com.meapet.mobile.live2d

import org.junit.Assert.assertEquals
import org.junit.Test

/** 立绘 contain 几何：绘制与命中共用，钉住"底部对齐、水平居中、长边铺满"。 */
class PortraitFitTest {

    @Test
    fun tallImageFillsWidthAndSitsOnBottom() {
        // 1200x1800（0.667）铺进 720x1600：按宽度算 720 宽、1080 高，贴底
        val r = PortraitFit.containRect(720, 1600, 2f / 3f)
        assertEquals(0f, r.left, 0.5f)
        assertEquals(720f, r.right, 0.5f)
        assertEquals(1080f, r.bottom - r.top, 1f)
        assertEquals(1600f, r.bottom, 0.5f)
    }

    @Test
    fun wideImageFillsWidthAndStaysCentered() {
        // 2:1 的横幅：宽铺满、高 360、水平居中、贴底
        val r = PortraitFit.containRect(720, 1600, 2f)
        assertEquals(0f, r.left, 0.5f)
        assertEquals(720f, r.right, 0.5f)
        assertEquals(360f, r.bottom - r.top, 1f)
        assertEquals(1240f, r.top, 1f)
        assertEquals(1600f, r.bottom, 0.5f)
    }

    @Test
    fun degenerateInputsDoNotExplode() {
        assertEquals(PortraitFit.Rect(0f, 0f, 0f, 0f), PortraitFit.containRect(0, 0, 1f))
        assertEquals(PortraitFit.Rect(0f, 0f, 0f, 0f), PortraitFit.containRect(720, 1600, 0f))
    }
}
