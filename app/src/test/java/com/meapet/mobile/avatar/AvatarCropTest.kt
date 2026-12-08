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
 * 裁剪几何的实数钉子。这一组全是纯函数，所以能在 JVM 上把真数字钉死——
 * 尤其是**竖图**那一支：初版把初始姿态写成 contain（按长边算），100×200 的图进 100 的方框
 * 只有 50 宽，左右各空 25px，取块里就带上了既不属于头像也无处可裁的空白。
 * cover（按短边算）才是这里要的。
 */
class AvatarCropTest {

    private val viewport = 100f

    @Test
    fun portraitImageCoversTheSquareViewport() {
        val t = AvatarCrop.initial(imageWidth = 100, imageHeight = 200, viewportSide = viewport)

        assertEquals("短边贴边 → scale=1.0", 1.0f, t.scale, 0f)
        assertEquals("横轴正好铺满", 0f, t.dx, 0f)
        assertEquals("竖轴居中（上下各出 50）", -50f, t.dy, 0f)

        val square = AvatarCrop.squareInSource(t, imageWidth = 100, imageHeight = 200, viewportSide = 100)
        assertEquals(IntSquare(0, 50, 100), square)
    }

    @Test
    fun landscapeImageCoversToo() {
        val t = AvatarCrop.initial(imageWidth = 300, imageHeight = 100, viewportSide = viewport)
        assertEquals(1.0f, t.scale, 0f)
        assertEquals(-100f, t.dx, 0f)
        assertEquals(0f, t.dy, 0f)
        assertEquals(
            IntSquare(100, 0, 100),
            AvatarCrop.squareInSource(t, imageWidth = 300, imageHeight = 100, viewportSide = 100)
        )
    }

    /** 夹住之后图必须仍然盖满视口：两条轴都不留白边。 */
    @Test
    fun clampKeepsFullCoverage() {
        val wide = AvatarCrop.Transform(scale = 0.2f, dx = -999f, dy = 999f)
        val fixed = AvatarCrop.clamp(wide, imageWidth = 400, imageHeight = 100, viewportSide = viewport)

        // 地板由短边定：100×? 的 100 → 1.0（不是按长边算出来的 0.25）
        assertEquals("缩到比 cover 更小要被顶回来", 1.0f, fixed.scale, 0f)
        assertEquals("横轴有得滑，右缘拖过头夹在右界", -300f, fixed.dx, 0f)
        assertEquals("竖轴刚好铺满，没有可滑的量", 0f, fixed.dy, 0f)
        assertTrue("右缘不露白", fixed.dx + 400 * fixed.scale >= viewport)
        assertTrue("下缘不露白", fixed.dy + 100 * fixed.scale >= viewport)
    }

    /** 放大后再往任何方向拖，都不该把图拖出视口（露白 = 头像里出现空白角）。 */
    @Test
    fun panBeyondEdgesIsClampedBack() {
        val zoomed = AvatarCrop.Transform(scale = 1.5f, dx = 0f, dy = 0f)
        val dragged = AvatarCrop.clamp(
            AvatarCrop.Transform(zoomed.scale, zoomed.dx + 80f, zoomed.dy - 80f),
            imageWidth = 100, imageHeight = 100, viewportSide = viewport
        )
        assertEquals("往右拖过头夹回左界", 0f, dragged.dx, 0f)
        assertEquals("往上拖过头夹到下界", -50f, dragged.dy, 0f)
    }

    /** 取块永远落在图内，且边长 ≥ 1（脏变换也不能把越界留给落地那一步）。 */
    @Test
    fun squareAlwaysInsideTheImage() {
        val t = AvatarCrop.Transform(scale = 3f, dx = -1f, dy = -1f)
        val square = AvatarCrop.squareInSource(t, imageWidth = 7, imageHeight = 5, viewportSide = 100)

        assertTrue("边长夹到短边", square.side <= 5)
        assertTrue(square.side >= 1)
        assertTrue(square.x >= 0 && square.x + square.side <= 7)
        assertTrue(square.y >= 0 && square.y + square.side <= 5)
    }
}
