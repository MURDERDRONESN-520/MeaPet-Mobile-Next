package com.meapet.mobile.live2d

/**
 * 立绘的「画在哪」与「点到哪算点到」共用同一套几何。
 *
 * 抽成纯函数的理由：命中判定与绘制必须逐像素一致，否则会出现
 * "看得见的地方点不出反应、图外空白反而触发取诗"。
 *
 * 但**基准矩形每种形态各一个**，不是一条公式通吃：
 * - PNG 立绘的基准是 [containRect]（贴底最大内接框）；
 * - Live2D 的基准是 [Live2dDelegate] 里那个手调归一化矩形——它近似的是
 *   `Live2dManager` 的 Cubism 投影把模型画到哪，**根本不经过 containRect**。
 * 两者共用同一份 [Placement]，改规则只改 [place] 一处。
 */
object PortraitFit {

    /** 屏幕坐标系（y 向下）里的一个矩形。 */
    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * 用户的摆位。
     *
     * @param dx 水平平移，**占屏幕宽的比例**（正=向右）；0 = 不挪
     * @param dy 垂直平移，**占屏幕高的比例**（正=向下）；0 = 不挪
     * @param scale 基准框的放大倍数；1 = 原样
     *
     * 用屏幕比例而不是像素，是为了与分辨率无关——换机（备份带过去）后同一个值仍然成立。
     */
    data class Placement(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f)

    /** 分区 T 的默认交点：矩形自身中心。 */
    const val DEFAULT_JUNCTION_X = 0.5f
    const val DEFAULT_JUNCTION_Y = 0.5f

    /**
     * contain：长边铺满、短边留白，**底部对齐、水平居中**。这是 PNG 立绘的基准框。
     *
     * @param w 表面宽（px）
     * @param h 表面高（px）
     * @param aspect 图片宽高比（w/h）
     */
    fun containRect(w: Int, h: Int, aspect: Float): Rect {
        if (w <= 0 || h <= 0 || aspect <= 0f) return Rect(0f, 0f, 0f, 0f)
        var targetH = h.toFloat()
        var targetW = h * aspect
        if (targetW > w) {
            targetW = w.toFloat()
            targetH = w / aspect
        }
        val left = (w - targetW) * 0.5f
        val bottom = h.toFloat()
        return Rect(left, bottom - targetH, left + targetW, bottom)
    }

    /**
     * 把摆位作用到**任意基准矩形**上。
     *
     * 缩放锚在**底边中心**而不是几何中心：角色的脚在这里，放大时脚不漂、
     * 不会一半沉到屏幕外。默认 [Placement] 是恒等变换。
     */
    fun place(base: Rect, w: Int, h: Int, p: Placement): Rect {
        val bw = base.right - base.left
        val bh = base.bottom - base.top
        if (bw <= 0f || bh <= 0f || w <= 0 || h <= 0) return base
        val nw = bw * p.scale
        val nh = bh * p.scale
        val anchorX = (base.left + base.right) * 0.5f + p.dx * w
        val anchorY = base.bottom + p.dy * h
        return Rect(anchorX - nw * 0.5f, anchorY - nh, anchorX + nw * 0.5f, anchorY)
    }

    /**
     * 交点从**相对矩形**的归一坐标换算到屏幕坐标。
     *
     * 存相对量而不是存屏幕坐标，是为了让它跟着模型走：
     * 拖动或缩放之后分区线仍切在身体的同一个位置上。
     * 默认 (0.5, 0.5) = 矩形中心——不同比例的形象中点本来就不同，
     * 那个"漂"是分区语义在正常工作，不是不稳定（用户 2026-11-03 裁）。
     */
    fun junctionPoint(rect: Rect, rx: Float, ry: Float): Pair<Float, Float> {
        val x = rect.left + rx * (rect.right - rect.left)
        val y = rect.top + ry * (rect.bottom - rect.top)
        return x to y
    }

    /** 分区语音的三块：一横在上、竖分在下，合起来是个 T。 */
    enum class TapZone { UPPER, LOWER_LEFT, LOWER_RIGHT }

    /**
     * 落在 T 的哪一块。交点由**摆位后的矩形**推出，所以模型一动，分区跟着动。
     *
     * 这是纯函数：命中判定只认它，不再各自散着写 nx/ny 比较——
     * 免得日后分区规则又要改三个地方（今天已经为这事修过两轮）。
     */
    fun zoneOf(rect: Rect, junctionX: Float, junctionY: Float, x: Float, y: Float): TapZone {
        val (jx, jy) = junctionPoint(rect, junctionX, junctionY)
        return if (y < jy) TapZone.UPPER
        else if (x < jx) TapZone.LOWER_LEFT
        else TapZone.LOWER_RIGHT
    }
}
