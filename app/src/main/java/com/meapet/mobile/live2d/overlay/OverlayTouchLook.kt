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

package com.meapet.mobile.live2d.overlay

import kotlin.math.abs

/**
 * 悬浮窗「跟随手指」的坐标映射（纯逻辑，JVM 可测，零 Android 依赖）。
 *
 * ## 口径（2026-12-19 定）
 * 悬浮窗 LayoutParams 的 gravity 是 `TOP | START`，所以 `params.x/y` 就是窗口左上角到
 * 屏幕左上角的像素偏移（见 [FloatingLive2dService.createFloatingWindow]）。窗口中心是
 * `(x + w/2, y + h/2)`。手指相对**窗口中心**的方位决定视线方向：
 *
 * - `dx = (fingerX - centerX) / spanX`：手指在窗口右侧为正；
 * - `dy = (fingerY - centerY) / spanY`：注意 **Y 轴向上为正**（Live2D 的 ParamAngleY /
 *   ParamEyeBallY 都是「正 = 向上」），而 Android 屏幕坐标向下增大，所以这里取负号。
 *
 * spanX / spanY 取「窗口半宽/半高」与屏幕半宽/半高的较小者——手指离窗口越远，方向越饱和
 * （贴到 ±1 为止）。最后经 [smooth] 做一阶指数平滑，避免手指一跳姿态就硬切。
 *
 * 单位：全部是屏幕像素（px），与 MotionEvent.getRawX/Y、getevent 的 ABS_MT_POSITION 同口径。
 */
object OverlayTouchLook {

    /** 默认平滑系数：越大越跟手、越小越软。0.35 在 60Hz 下约 5 帧到 90%。 */
    const val DEFAULT_SMOOTHING = 0.35f

    /** 把像素坐标映射到 [-1,1] 的视线偏移。返回 (dx, dy)，dy 已翻成「向上为正」。 */
    fun mapToLook(
        fingerX: Float,
        fingerY: Float,
        winX: Int,
        winY: Int,
        winW: Int,
        winH: Int,
        screenW: Int,
        screenH: Int,
    ): Pair<Float, Float> {
        if (winW <= 0 || winH <= 0 || screenW <= 0 || screenH <= 0) return 0f to 0f
        val centerX = winX + winW / 2f
        val centerY = winY + winH / 2f
        // 归一化跨度：取「窗口半径」与「屏幕半径」的较小者，窗口越大对应越灵敏的范围越宽。
        val spanX = minOf(winW / 2f, screenW / 2f).coerceAtLeast(1f)
        val spanY = minOf(winH / 2f, screenH / 2f).coerceAtLeast(1f)
        val dx = ((fingerX - centerX) / spanX).coerceIn(-1f, 1f)
        val dy = (-(fingerY - centerY) / spanY).coerceIn(-1f, 1f)
        return dx to dy
    }

    /**
     * 一阶指数平滑：`current + (target - current) * alpha`。
     *
     * @param alpha 0..1；1 = 立即到目标（不平滑），0 = 不动
     */
    fun smooth(current: Float, target: Float, alpha: Float = DEFAULT_SMOOTHING): Float {
        val a = alpha.coerceIn(0f, 1f)
        return current + (target - current) * a
    }

    /**
     * 松手回中：目标为 0。只用同一个平滑函数即可——调用方在 [smoothToZero] 里
     * 多跑几次直到 abs < 阈值，或者直接在下一帧继续调 [smooth]。
     */
    fun smoothToZero(currentX: Float, currentY: Float, alpha: Float = DEFAULT_SMOOTHING): Pair<Float, Float> =
        smooth(currentX, 0f, alpha) to smooth(currentY, 0f, alpha)

    /** 判定「已回到静止」的阈值：两个轴都小于它就算归中完毕（避免无限追浮点尾巴）。 */
    const val REST_EPSILON = 0.01f

    fun isRest(x: Float, y: Float): Boolean =
        abs(x) < REST_EPSILON && abs(y) < REST_EPSILON

    /** 两个 float 用同一 [smooth] 同时推进。 */
    fun smoothPair(
        current: Pair<Float, Float>,
        target: Pair<Float, Float>,
        alpha: Float = DEFAULT_SMOOTHING,
    ): Pair<Float, Float> = smooth(current.first, target.first, alpha) to smooth(current.second, target.second, alpha)
}
