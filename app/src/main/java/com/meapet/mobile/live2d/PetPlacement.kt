package com.meapet.mobile.live2d

/**
 * 当前生效的摆位。设置页写入，绘制与命中都读这里。
 *
 * 做成运行时对象而不是让两边各自去读设置，有两个理由：
 * - GL 线程读不了 DataStore；
 * - 绘制与命中必须拿到**同一帧的同一组值**，分两次读就可能一个新一旧——
 *   那正是"看得见却点不到"的成因。
 *
 * 组成：`dx/dy` 是**全局**的（用户 2026-11-03 裁，一套位置对所有形象通用）；
 * `scale` 与交点是**每套形象自己的**（存在它的 meta.json 里，随备份 bundle 走）。
 */
object PetPlacement {
    @Volatile
    var offsetX = 0f
        private set

    @Volatile
    var offsetY = 0f
        private set

    @Volatile
    var scale = 1f
        private set

    @Volatile
    var junctionX = PortraitFit.DEFAULT_JUNCTION_X
        private set

    @Volatile
    var junctionY = PortraitFit.DEFAULT_JUNCTION_Y
        private set

    fun set(offsetX: Float, offsetY: Float, scale: Float, junctionX: Float, junctionY: Float) {
        this.offsetX = offsetX
        this.offsetY = offsetY
        this.scale = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        this.junctionX = junctionX.coerceIn(0f, 1f)
        this.junctionY = junctionY.coerceIn(0f, 1f)
    }

    /** 切回内置形象：位置与大小一律回默认。 */
    fun reset() {
        set(0f, 0f, 1f, PortraitFit.DEFAULT_JUNCTION_X, PortraitFit.DEFAULT_JUNCTION_Y)
    }

    fun placement(): PortraitFit.Placement = PortraitFit.Placement(offsetX, offsetY, scale)

    /** 再往外拖就完全看不见自己了——留 20% 的屏宽/屏高当把手。 */
    const val MAX_OFFSET = 0.4f

    /** 缩到 0.3 以下基本点不着，放大到 3 倍则纹理糊得没法看。 */
    const val MIN_SCALE = 0.3f
    const val MAX_SCALE = 3f

    fun clampOffset(v: Float): Float = v.coerceIn(-MAX_OFFSET, MAX_OFFSET)
}
