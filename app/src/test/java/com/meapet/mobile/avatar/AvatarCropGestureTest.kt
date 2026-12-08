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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 手势累加之后，夹取到底放行了什么、拦住了什么——用真数字跑一遍，不看代码猜。
 *
 * 人 2026-11-06 报的是**不对称**：放大后靠不到左沿/上沿，却能越过右沿/下沿。
 * 这几条把"窗口必须盖在图上"这个不变量与"两端都该能到"一起钉住。
 */
class AvatarCropGestureTest {

    private val side = 600f

    /** 模拟一次连续手势：先放大到 base 的 factor 倍，再按 dx/dy 拖。 */
    private fun gesture(w: Int, h: Int, factor: Float, dragX: Float, dragY: Float): AvatarCrop.Transform {
        val start = AvatarCrop.initial(w, h, side)
        val center = side / 2f
        val zoomed = AvatarCrop.Transform(
            scale = start.scale * factor,
            dx = center - (center - start.dx) * factor,
            dy = center - (center - start.dy) * factor,
        )
        return AvatarCrop.clamp(
            AvatarCrop.Transform(zoomed.scale, zoomed.dx + dragX, zoomed.dy + dragY),
            w, h, side
        )
    }

    /** 不变量：图必须盖满取框（上下左右都不该露白）。 */
    private fun assertCovers(t: AvatarCrop.Transform, w: Int, h: Int, tag: String) {
        assertTrue("$tag 左缘露白 dx=${t.dx}", t.dx <= 0.001f)
        assertTrue("$tag 右缘露白 dx=${t.dx} w·scale=${w * t.scale}", t.dx + w * t.scale >= side - 0.001f)
        assertTrue("$tag 上缘露白 dy=${t.dy}", t.dy <= 0.001f)
        assertTrue("$tag 下缘露白 dy=${t.dy} h·scale=${h * t.scale}", t.dy + h * t.scale >= side - 0.001f)
    }

    @Test
    fun portraitPanLimitsAreSymmetric() {
        val w = 3000
        val h = 4000

        // 往右上拖到极限：窗口应停在图的左沿与上沿（dx=0、dy=0）
        val toTopLeft = gesture(w, h, factor = 2f, dragX = 99_999f, dragY = 99_999f)
        assertEquals("拖到左上极限应夹在 dx=0", 0f, toTopLeft.dx, 0.001f)
        assertEquals("拖到左上极限应夹在 dy=0", 0f, toTopLeft.dy, 0.001f)
        assertCovers(toTopLeft, w, h, "左上极限")

        // 往左下拖到极限：窗口应停在图的右沿与下沿
        val toBottomRight = gesture(w, h, factor = 2f, dragX = -99_999f, dragY = -99_999f)
        assertEquals("右下极限 dx = side - w·scale", side - w * toBottomRight.scale, toBottomRight.dx, 0.001f)
        assertEquals("右下极限 dy = side - h·scale", side - h * toBottomRight.scale, toBottomRight.dy, 0.001f)
        assertCovers(toBottomRight, w, h, "右下极限")
    }

    @Test
    fun landscapeAndSquareBehaveToo() {
        for ((w, h) in listOf(4000 to 3000, 2000 to 2000, 900 to 3000)) {
            for (factor in floatArrayOf(1f, 1.7f, 4f)) {
                for (drag in listOf(
                    99_999f to 99_999f, -99_999f to -99_999f, 99_999f to -99_999f, -99_999f to 99_999f,
                    0f to 0f
                )) {
                    val t = gesture(w, h, factor, drag.first, drag.second)
                    assertCovers(t, w, h, "${w}x$h ×$factor drag=$drag")
                }
            }
        }
    }

    /** 取块永远落在图内，且中心与"窗口中心对应的源点"是同一个点。 */
    @Test
    fun cropSquareCenterMatchesWindowCenter() {
        val t = gesture(3000, 4000, factor = 2.5f, dragX = -420f, dragY = 173f)
        val square = AvatarCrop.squareInSource(t, 3000, 4000, side.toInt())

        // 窗口中心 (side/2, side/2) 对应的源点
        val srcCenterX = (side / 2f - t.dx) / t.scale
        val srcCenterY = (side / 2f - t.dy) / t.scale

        assertEquals("取块中心 x 必须等于窗口中心对应的源点", srcCenterX, square.x + square.side / 2f, 1.5f)
        assertEquals("取块中心 y 必须等于窗口中心对应的源点", srcCenterY, square.y + square.side / 2f, 1.5f)
        assertTrue("取块必须在图内", square.x + square.side <= 4000 && square.y + square.side <= 4000)
    }
}
