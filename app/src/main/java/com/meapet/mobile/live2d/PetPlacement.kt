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
 * 组成：`dx/dy/scale` **三样都是全局一份**（用户 2026-11-03 裁偏移、2026-11-04 裁缩放
 * 「缩放是全局的，没有内置一说」），各自存在设置里，随备份白名单走。
 * 分区交点不在这里：它恒为矩形中心，依附于模型（用户 2026-11-04 裁 A）。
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
     * 调位界面里的「已激活」（用户 2026-11-07 两段式）：进调位界面只是预备态，
     * **长按 Live2D 成功**后才置 true——此后才可拖可捏，且 T 字浮出作「长按成功」的信号。
     * 第一个 ❎ 提交摆位并把它摘掉（回到预备态可再次长按），第二个 ❎ 才退出到主界面。
     *
     * GL 侧不读它——旁路闸门是上面的 `adjusting`，整个调位界面期间都关着；
     * 读它的只有 Compose 覆盖层与 T 字浮层。
     */
    @Volatile
    var adjustArmed = false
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

    fun set(offsetX: Float, offsetY: Float, scale: Float) {
        this.offsetX = offsetX
        this.offsetY = offsetY
        this.scale = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        _tick.update { it + 1 }
    }

    /**
     * 从设置里的三个全局值装配一次。启动、切形象、备份恢复都走这里。
     *
     * 收成一个出口的理由：这三样必须**同帧一起生效**。分三处 set 的话，
     * 中途读到半新半旧的组合，就是"看得见却点不到"那一类 bug 的形状。
     */
    fun applyFromSettings(offsetX: Float, offsetY: Float, scale: Float) {
        set(clampOffset(offsetX), clampOffset(offsetY), scale)
    }

    /**
     * 当前形象的**基准校准**（每形象一份，pet-hitbox-debt，人裁 2026-12-11 落 DataStore 派生键）。
     *
     * 与上面的 offsetX/offsetY 是两回事：那两个是用户把形象"挪到哪"（全局一份、参与绘制），
     * 这两个是"这套立绘的居中基准该往哪补"（只喂基准矩形 = 命中/分区/可达带，不改画面）。
     * 装配时机与全局摆位一致（启动定源、切形象、备份恢复），GL 线程读这里、读不了 DataStore。
     */
    @Volatile
    var calibX = 0f
        private set

    @Volatile
    var calibY = 0f
        private set

    fun setCalib(x: Float, y: Float) {
        calibX = clampOffset(x)
        calibY = clampOffset(y)
        _tick.update { it + 1 }
    }

    /**
     * 几何真值（surface 尺寸 / 内容 aspect）变了、但摆位真值没变时，单独发一次重绘信号。
     *
     * 开发者选项的 T 字覆盖层只在 tick 变化时重绘（TapZoneOverlayView），而它的框读的是
     * Live2dDelegate.hitRect()——后者依赖 windowWidth/Height 与 contentAspect。这两者就绪/变化时
     * 若不发 tick，覆盖层会停在首帧按默认 aspect=1 画出的过宽框（"不实大小"），直到用户旋转
     * 或调一次位置大小（那些会走 set()/setCalib() 顺带 bump）才重画变正常。这里补上这一跳。
     */
    fun bumpGeometry() {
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

    fun setAdjustArmed(on: Boolean) {
        adjustArmed = on
        _tick.update { it + 1 }
    }

    fun placement(): PortraitFit.Placement = PortraitFit.Placement(offsetX, offsetY, scale)

    /**
     * 偏移的**脏值轨**，不是可达范围。真正的可达带由 [PortraitFit.offsetBand] 现算
     * （判据=身子至少留一成屏在画面里当把手）。
     *
     * 这里只兜"设置里进来一个不合理的数"：读盘、写盘、启动应用都过这一手，
     * 而拖拽那一路是带轨 + 硬轨两层各夹一次。
     */
    const val MAX_OFFSET = 1f

    /** 缩到 0.3 以下基本点不着，放大到 3 倍则纹理糊得没法看。 */
    const val MIN_SCALE = 0.3f
    const val MAX_SCALE = 3f

    fun clampOffset(v: Float): Float = v.coerceIn(-MAX_OFFSET, MAX_OFFSET)

    /** 缩放的脏值轨：与可达带无关，任何一路读进来都先过这一手。 */
    fun clampScale(v: Float): Float = v.coerceIn(MIN_SCALE, MAX_SCALE)
}
