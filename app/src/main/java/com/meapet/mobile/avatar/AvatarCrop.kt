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

package com.meapet.mobile.avatar


import kotlin.math.max

/** 源图上的正方形取区块（像素坐标，边长恒 ≥ 1）。 */
data class IntSquare(val x: Int, val y: Int, val side: Int)

/**
 * 头像裁剪的**纯几何**：图片在视口下平移缩放，视口中央那块正方形就是最终头像。
 *
 * 为什么固定选框、动图：这样"强制正方形"由视口保证（用户不可能拉出一个非方的结果），
 * 而圆形遮罩只需画在视口上——遮罩外的角在实际显示处本来也是被圆容器裁掉的，
 * 所以预览所见即最终所见（人 2026-11-06 裁）。
 *
 * 坐标口径：视图坐标 `p_view = p_source * scale + d`。
 */
object AvatarCrop {

    data class Transform(val scale: Float, val dx: Float, val dy: Float)

    /**
     * 初始姿态：整图**盖住**正方形视口（短边贴边）、居中。
     *
     * 是 cover 不是 contain：取块就是视口那一块，图没盖满时方框里会出现空白边，
     * 那些空白既不属于头像也无处可裁。contain 只在长边相等时才盖满，
     * 竖图（如 100×200 进 100 的框）按 contain 算只有 50 宽，左右各空 25px。
     */
    fun initial(imageWidth: Int, imageHeight: Int, viewportSide: Float): Transform {
        require(imageWidth > 0 && imageHeight > 0 && viewportSide > 0f)
        val scale = viewportSide / minOf(imageWidth, imageHeight)
        return Transform(
            scale = scale,
            dx = (viewportSide - imageWidth * scale) / 2f,
            dy = (viewportSide - imageHeight * scale) / 2f,
        )
    }

    /**
     * 夹住一次变换：图必须**盖满**视口（否则头像里会出现空白边），且不许缩到比 cover 更小。
     * 视口是正方形，所以两条轴的地板同一个 scale——地板由**短边**定。
     */
    fun clamp(transform: Transform, imageWidth: Int, imageHeight: Int, viewportSide: Float): Transform {
        val minScale = viewportSide / minOf(imageWidth, imageHeight).toFloat()
        val scale = max(transform.scale, minScale)
        val maxX = viewportSide - imageWidth * scale     // ≤ 0
        val maxY = viewportSide - imageHeight * scale
        return Transform(
            scale = scale,
            dx = transform.dx.coerceIn(maxX, 0f),
            dy = transform.dy.coerceIn(maxY, 0f),
        )
    }

    /**
     * 视口那块正方形映回源图的像素矩形。
     *
     * 结果必须落在图内：浮点缩放取整时可能差出 1px，所以边长夹到 `min(源图尺寸)`，
     * 起点再夹一次，保证 `x + side ≤ imageWidth`。
     */
    fun squareInSource(transform: Transform, imageWidth: Int, imageHeight: Int, viewportSide: Int): IntSquare {
        val side = minOf(
            (viewportSide / transform.scale).toInt(),
            imageWidth,
            imageHeight,
        ).coerceAtLeast(1)
        val x = (-transform.dx / transform.scale).toInt().coerceIn(0, imageWidth - side)
        val y = (-transform.dy / transform.scale).toInt().coerceIn(0, imageHeight - side)
        return IntSquare(x, y, side)
    }
}
