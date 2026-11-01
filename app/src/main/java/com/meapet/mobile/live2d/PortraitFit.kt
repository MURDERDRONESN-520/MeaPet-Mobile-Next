package com.meapet.mobile.live2d

/**
 * 立绘的「画在哪」与「点到哪算点到」共用这一个几何。
 *
 * 抽成纯函数的理由：命中判定与 GL 绘制必须逐像素一致，否则会出现
 * "看得见的地方点不出反应、图外空白反而触发取诗"。两处都调这里，改规则只改一处。
 */
object PortraitFit {

    /** 屏幕坐标系（y 向下）里的一个矩形。 */
    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * contain：长边铺满、短边留白，**底部对齐、水平居中**。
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
}
