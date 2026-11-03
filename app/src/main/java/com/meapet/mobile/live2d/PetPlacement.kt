package com.meapet.mobile.live2d

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

    /** 开发者选项「显示触摸 T 字」：命中框与分区线画在屏幕上，所见即命中。 */
    @Volatile
    var showTapZones = false
        private set

    /**
     * 是否处于主界面调位态。
     *
     * 放在这里而不是给 `Live2dDelegate` 加字段，是因为 `MainActivity` 那条旁路观察器
     * 会把每一次触摸（包括点在气泡与输入框上的）都喂给命中判定——调位期间不闸掉，
     * 松手那一下就会顺带触发取诗或分区语音。两边读同一个门闩，不会各记各的。
     */
    @Volatile
    var adjusting = false
        private set

    /**
     *  recomposition 触发器。
     *
     * 值本身走上面的 @Volatile（GL 线程与命中都读那些），这个 tick 只负责让 Compose
     * 覆盖层知道"该重读了"。覆盖层**不自己算几何**，它读的就是命中判定读的同一个对象——
     * 否则这个调试工具本身就成了第二个真值，正是它要防的东西。
     */
    private val _tick = MutableStateFlow(0)
    val tick: StateFlow<Int> = _tick.asStateFlow()

    fun set(offsetX: Float, offsetY: Float, scale: Float, junctionX: Float, junctionY: Float) {
        this.offsetX = offsetX
        this.offsetY = offsetY
        this.scale = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        this.junctionX = junctionX.coerceIn(0f, 1f)
        this.junctionY = junctionY.coerceIn(0f, 1f)
        _tick.update { it + 1 }
    }

    fun setShowTapZones(enabled: Boolean) {
        showTapZones = enabled
        _tick.update { it + 1 }
    }

    fun setAdjusting(on: Boolean) {
        adjusting = on
        _tick.update { it + 1 }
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
