package com.meapet.mobile.live2d

import com.live2d.sdk.cubism.framework.math.CubismMatrix44
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /** T 的三块：横线之上整块算上半身，之下才左右分。 */
    @Test
    fun zoneOfSplitsAsAT() {
        val r = PortraitFit.Rect(0f, 0f, 100f, 100f)
        assertEquals(PortraitFit.TapZone.UPPER, PortraitFit.zoneOf(r, 0.5f, 0.5f, 10f, 10f))
        assertEquals(PortraitFit.TapZone.UPPER, PortraitFit.zoneOf(r, 0.5f, 0.5f, 90f, 10f))
        assertEquals(PortraitFit.TapZone.LOWER_LEFT, PortraitFit.zoneOf(r, 0.5f, 0.5f, 10f, 90f))
        assertEquals(PortraitFit.TapZone.LOWER_RIGHT, PortraitFit.zoneOf(r, 0.5f, 0.5f, 90f, 90f))
    }

    /** 交点挪到哪，线就跟着挪到哪——这是"让用户自己放交点"的全部语义。 */
    @Test
    fun movingTheJunctionMovesBothSplitLines() {
        val r = PortraitFit.Rect(0f, 0f, 100f, 100f)
        // 交点压到很靠下：中上部仍算上半身，左右分界只剩最底下一条
        assertEquals(PortraitFit.TapZone.UPPER, PortraitFit.zoneOf(r, 0.2f, 0.9f, 50f, 50f))
        assertEquals(PortraitFit.TapZone.LOWER_LEFT, PortraitFit.zoneOf(r, 0.2f, 0.9f, 10f, 95f))
        assertEquals(PortraitFit.TapZone.LOWER_RIGHT, PortraitFit.zoneOf(r, 0.2f, 0.9f, 30f, 95f))
    }

    /**
     * 第四片的核心不变量：`place()` 在像素空间的变换，与 `clipAffine()` 喂给 Cubism 投影的
     * 仿射，**必须是同一个变换**。两边不一致就是"画面不动、只有命中框在动"。
     *
     * 断言方式是不变量而不是数值：取基准矩形四个角，各自走"像素变换"与"clip 矩阵变换"两条路，
     * 要求落到同一个屏幕位置。矩阵用的是真的 `CubismMatrix44.transformX/transformY`，
     * 不在测试里再抄一遍近似公式——否则测试只会重复实现里的错。
     */
    @Test
    fun clipAffineIsTheSameTransformAsPlaceForLive2d() {
        val w = 720
        val h = 1600
        val base = PortraitFit.live2dBaseRect(w, h)
        val placements = listOf(
            PortraitFit.Placement(),
            PortraitFit.Placement(dx = 0.1f, dy = -0.05f),
            PortraitFit.Placement(scale = 1.5f),
            PortraitFit.Placement(dx = -0.2f, dy = 0.3f, scale = 0.6f),
        )
        for (p in placements) {
            val placed = PortraitFit.place(base, w, h, p)
            val (s, tx, ty) = PortraitFit.clipAffine(base, w, h, p)
            val m = CubismMatrix44.create()
            m.scale(s, s)
            m.translate(tx, ty)

            val expected = listOf(
                placed.left to placed.top, placed.right to placed.top,
                placed.left to placed.bottom, placed.right to placed.bottom,
            )
            val actual = listOf(
                base.left to base.top, base.right to base.top,
                base.left to base.bottom, base.right to base.bottom,
            ).map { (px, py) ->
                val nx = (px / w) * 2f - 1f
                val ny = 1f - 2f * (py / h)
                ((m.transformX(nx) + 1f) / 2f * w) to ((1f - m.transformY(ny)) / 2f * h)
            }
            for (i in 0..3) {
                assertEquals("第 $i 个角 x（摆位 $p）", expected[i].first, actual[i].first, 0.6f)
                assertEquals("第 $i 个角 y（摆位 $p）", expected[i].second, actual[i].second, 0.6f)
            }
        }
    }

    /** 摆位是恒等时，投影侧不该被改动——否则等于给所有用户凭空加一层浮点误差。 */
    @Test
    fun identityPlacementLeavesClipAffineNeutral() {
        val base = PortraitFit.live2dBaseRect(720, 1600)
        val (s, tx, ty) = PortraitFit.clipAffine(base, 720, 1600, PortraitFit.Placement())
        assertEquals(1f, s, 0f)
        assertEquals(0f, tx, 1e-5f)
        assertEquals(0f, ty, 1e-5f)
    }

    /** 基准矩形与 containRect 是两套东西，别混：Live2D 的框不贴底、也不铺满宽。 */
    @Test
    fun live2dBaseRectIsTheCalibratedOneNotContain() {
        val r = PortraitFit.live2dBaseRect(720, 1600)
        assertEquals(198f, r.left, 1f)     // (1-0.45)/2 × 720
        assertEquals(522f, r.right, 1f)
        assertEquals(272f, r.top, 1f)      // ny=0.66
        assertEquals(1152f, r.bottom, 1f)  // ny=-0.44
        assertTrue(r.bottom < 1600f)       // 不贴屏幕底，与 PNG 的 contain 不同
    }

    /**
     * 摆位的平移必须**不被已有缩放二次乘**。这条钉住"拖动不跟手"的真因。
     *
     * `Live2dManager` 先做 `projection.scale(1.0f, aspect)`（aspect = 720/1600 = 0.45），
     * 再叠摆位。`CubismMatrix44.multiply(a, b)` 的约定是"a 先 b 后"，所以
     * `translateRelative` 会被那句已有的 0.45 乘一次——纵向只走手指的 0.45，
     * 于是画面爬得比手指慢、命中框与模型分家。`translate` 直接写矩阵元素，不受影响。
     */
    @Test
    fun placementTranslateMustNotBeRescaledByTheExistingAspect() {
        val aspect = 720f / 1600f
        val want = 0.2f

        val wrong = CubismMatrix44.create()
        wrong.scale(1f, aspect)
        wrong.translateRelative(0f, want)
        assertEquals(want * aspect, wrong.getTranslateY(), 1e-5f)

        val right = CubismMatrix44.create()
        right.scale(1f, aspect)
        right.translate(0f, want)
        assertEquals(want, right.getTranslateY(), 1e-5f)
    }
}
