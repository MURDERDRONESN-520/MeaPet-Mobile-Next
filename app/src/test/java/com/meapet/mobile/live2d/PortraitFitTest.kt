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
        // 基准框本身退化时 place 原样返回，不造出负尺寸框
        assertEquals(PortraitFit.Rect(0f, 0f, 0f, 0f), PortraitFit.place(PortraitFit.Rect(0f, 0f, 0f, 0f), 720, 1600, PortraitFit.Placement(scale = 2f)))
    }

    @Test
    fun defaultPlacementIsIdentity() {
        val base = PortraitFit.containRect(720, 1600, 2f / 3f)
        val p = PortraitFit.place(base, 720, 1600, PortraitFit.Placement())
        assertEquals(base, p)
    }

    /** 偏移存的是屏幕比例而不是像素——换分辨率后同一个值仍要给出同样的相对位置。 */
    @Test
    fun offsetsAreScreenProportional() {
        val base = PortraitFit.containRect(720, 1600, 2f / 3f)
        val p = PortraitFit.place(base, 720, 1600, PortraitFit.Placement(dx = 0.1f, dy = -0.05f))
        assertEquals(72f, p.left - base.left, 0.5f)      // 0.1 × 720
        assertEquals(-80f, p.top - base.top, 0.5f)       // -0.05 × 1600
        assertEquals(0f, (p.right - p.left) - (base.right - base.left), 0.5f)  // 尺寸不变
    }

    /** 缩放锚在底边中心：脚不漂，往上长。 */
    @Test
    fun scaleAnchorsAtBottomCenter() {
        val base = PortraitFit.containRect(720, 1600, 2f / 3f)   // y[520,1600] 宽 720
        val p = PortraitFit.place(base, 720, 1600, PortraitFit.Placement(scale = 2f))
        assertEquals(1600f, p.bottom, 0.5f)                      // 脚还在原地
        assertEquals(2160f, p.bottom - p.top, 1f)                // 高翻倍，向上长
        assertEquals(-560f, p.top, 1f)
        assertEquals(360f, (p.left + p.right) * 0.5f, 0.5f)      // 水平中心不变
        assertEquals(1440f, p.right - p.left, 1f)
    }

    @Test
    fun junctionDefaultsToRectCenter() {
        val r = PortraitFit.Rect(0f, 520f, 720f, 1600f)
        val (x, y) = PortraitFit.junctionPoint(
            r,
            PortraitFit.DEFAULT_JUNCTION_X,
            PortraitFit.DEFAULT_JUNCTION_Y
        )
        assertEquals(360f, x, 0.5f)
        assertEquals(1060f, y, 0.5f)
    }

    /**
     * 这条是本项的核心判据：交点存相对量，所以**拖动与缩放之后它跟着模型走**。
     *
     * 反面对照是今天的实现——交点钉在屏幕中心（y=800），模型一往上拖，
     * 分区线不动，最后整个形象都落到线以下，每次点击都成"下半身"。
     */
    @Test
    fun junctionTravelsWithTheModel() {
        val base = PortraitFit.Rect(0f, 520f, 720f, 1600f)
        val before = PortraitFit.junctionPoint(base, 0.5f, 0.5f)
        assertEquals(1060f, before.second, 0.5f)

        // 往上拖 10% 屏高（160px）
        val moved = PortraitFit.place(base, 720, 1600, PortraitFit.Placement(dy = -0.1f))
        val after = PortraitFit.junctionPoint(moved, 0.5f, 0.5f)
        assertEquals(900f, after.second, 0.5f)                   // 跟着上移 160px
        assertEquals(-160f, after.second - before.second, 0.5f)

        // 再放大一倍：交点仍落在身体的同一相对位置
        val grown = PortraitFit.place(base, 720, 1600, PortraitFit.Placement(scale = 2f))
        val grownJ = PortraitFit.junctionPoint(grown, 0.5f, 0.5f)
        assertEquals(520f, grownJ.second, 0.5f)
    }
}
