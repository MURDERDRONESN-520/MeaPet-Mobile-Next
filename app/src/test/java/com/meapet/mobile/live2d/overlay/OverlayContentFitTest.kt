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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 反证实验「缩窗后角色绝对尺寸与位置不变」的纸面半边：
 * 绘制目标从画布换成内容框之后，contain 出来的每单位像素数必须与换之前**恒等**，
 * 且内容中心要落在新窗中心（否则角色会视觉位移）。
 *
 * 数字取自装机探针真实读数（evidence/floating-window-click-range/2026-11-15-coverage-probe-device.md）：
 * 窗 311×436、canvasAspect 0.714、内容框 [107,24..249,322]。
 */
class OverlayContentFitTest {

    private val canvasAspect = 311f / 436f   // 探针当时窗口与画布比例已对齐
    private val winW = 311
    private val winH = 436

    /** 旧写法（两分支 contain）的 projection 分量，用来钉住「未量测时画面不变」。 */
    private fun legacy(winW: Int, winH: Int, aspect: Float): Pair<Float, Float> {
        val canvasRatio = 1f / aspect
        val displayRatio = winH.toFloat() / winW
        return if (canvasRatio < displayRatio) {
            1f to (winW.toFloat() / winH)                       // setWidth(2) + scale(1, aspect)
        } else {
            // setHeight(2) + scale(1/aspect, 1) 换到 setWidth 单位：a=1/(cr·aspect), b=1/cr
            val cr = canvasRatio
            val a = winH.toFloat() / (cr * winW)
            a to (1f / cr)
        }
    }

    @Test
    fun fullCanvasRectReproducesLegacyContainBothBranches() {
        val cases = listOf(
            Triple(311, 436, 311f / 436f),   // 比例已对齐
            Triple(300, 436, 0.714f),        // 窗比画布窄 → 高受限
            Triple(600, 200, 0.714f),        // 窗很扁 → 宽受限
            Triple(200, 900, 2.5f)           // 横画幅进竖窗
        )
        for ((w, h, aspect) in cases) {
            val got = OverlayContentFit.fit(w, h, OverlayContentFit.fullCanvas(aspect))
            assertNotNull("fit 不该对合法输入返回 null: $w x $h @$aspect", got)
            val (la, lb) = legacy(w, h, aspect)
            assertEquals("宽分量与旧分支不等 w=$w h=$h aspect=$aspect", la, got!!.a, 1e-4f)
            assertEquals("高分量与旧分支不等 w=$w h=$h aspect=$aspect", lb, got.b, 1e-4f)
            assertEquals("未量测时不该有平移", 0f, got.tx, 1e-6f)
            assertEquals("未量测时不该有平移", 0f, got.ty, 1e-6f)
        }
    }

    @Test
    fun trimKeepsAbsolutePixelScaleWithRealProbeNumbers() {
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.fullCanvas(canvasAspect))!!
        val pxPerUnitBefore = before.a * winW / 2f

        val m = OverlayContentFit.measure(
            proj = before, winW = winW, winH = winH,
            left = 107, top = 24, right = 249, bottom = 322, padPx = 20
        )
        assertNotNull(m)
        val (units, size) = m!!
        val (newW, newH) = size
        assertEquals(143 + 40, newW)
        assertEquals(299 + 40, newH)

        val after = OverlayContentFit.fit(newW, newH, units)!!
        val pxPerUnitAfter = after.a * newW / 2f
        // 这就是「角色不跟着窗口一起缩小」的全部内容
        assertEquals(pxPerUnitBefore, pxPerUnitAfter, 0.01f)
        assertEquals(pxPerUnitBefore, after.b * newH / 2f, 0.01f)
    }

    @Test
    fun contentCenterLandsOnNewWindowCenter() {
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.fullCanvas(canvasAspect))!!
        val (units, size) = OverlayContentFit.measure(
            before, winW, winH, 107, 24, 249, 322, 20
        )!!
        val (newW, newH) = size
        val after = OverlayContentFit.fit(newW, newH, units)!!

        // clip 内容中心 → NDC → 新窗像素
        val ndcX = after.a * units.cx + after.tx
        val ndcY = after.b * units.cy + after.ty
        val pxX = (ndcX + 1f) / 2f * newW
        val pxY = (1f - ndcY) / 2f * newH
        assertEquals(newW / 2f, pxX, 0.5f)
        assertEquals(newH / 2f, pxY, 0.5f)

        // px→clip 反解自洽：内容中心在 clip 里应等于旧投影下 NDC 中心的位置
        // 旧窗 x=178.5px → ndc 2·178.5/311-1 = 0.1479；y=173.5px → ndc 1-2·173.5/436 = 0.2041 → /b
        assertEquals(0.1479f, units.cx, 0.005f)
        assertEquals(0.2041f / before.b, units.cy, 0.005f)
    }

    /** clamp 把窗尺寸压回 [100,600]dp 时，contain 只会留更多空白，绝不能反过来裁像素。 */
    @Test
    fun clampedWindowNeverCropsMoreThanMeasured() {
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.fullCanvas(canvasAspect))!!
        val pxPerUnitBefore = before.a * winW / 2f
        val (units, _) = OverlayContentFit.measure(before, winW, winH, 107, 24, 249, 322, 20)!!

        // 故意给一个比内容框还扁的窗（模拟 maxPx 夹过）
        val squeezed = OverlayContentFit.fit(120, 339, units)!!
        assertTrue(
            "缩到极限窗时尺度必须 ≤ 原尺度（contain 不裁）",
            squeezed.a * 120 / 2f <= pxPerUnitBefore + 0.01f
        )
    }

    @Test
    fun degenerateInputsReturnNull() {
        val p = OverlayContentFit.Projection(1f, 1f, 0f, 0f)
        assertNull(OverlayContentFit.fit(0, 100, OverlayContentFit.fullCanvas(1f)))
        assertNull(OverlayContentFit.fit(100, 100, OverlayContentFit.Units(0f, 0f, 0f, 1f)))
        assertNull(OverlayContentFit.measure(p, 0, 436, 10, 10, 20, 20, 8))
        assertNull(OverlayContentFit.measure(p, 311, 436, 200, 200, 100, 100, 8))
    }

    /**
     * 拆开之后要钉住的不变量：**立绘画多大只由 pxPerUnit 决定，与窗口尺寸无关**。
     * 合一的那版做不到这条（窗缩角色就缩），这正是人否掉它的原因。
     */
    @Test
    fun artworkSizeIsIndependentOfWindowSize() {
        val units = OverlayContentFit.Units(cx = 0.15f, cy = 0.29f, hhx = 0.46f, hhy = 0.96f)
        val artHDp = 150f
        val density = 2f
        val artHPx = artHDp * density
        val pxPerUnit = artHPx / (2f * units.hhy)

        for ((w, h) in listOf(178 * 2 to 335 * 2, 100 to 200, 900 to 400)) {
            val proj = OverlayContentFit.fixedScale(w, h, units, pxPerUnit)!!
            val drawnH = 2f * units.hhy * (proj.b * h / 2f)
            assertEquals("窗 ${w}x$h 时立绘仍应画成 $artHPx px 高", artHPx, drawnH, 0.5f)
            // 内容中心恒落窗中心
            val pxX = ((proj.a * units.cx + proj.tx) + 1f) / 2f * w
            val pxY = (1f - (proj.b * units.cy + proj.ty)) / 2f * h
            assertEquals(w / 2f, pxX, 0.5f)
            assertEquals(h / 2f, pxY, 0.5f)
        }
    }

    /** 窗口比立绘小时，超出部分必然落在窗外（= 被裁），这是拆开语义的另一面。 */
    @Test
    fun smallerWindowCropsArtwork() {
        val units = OverlayContentFit.Units(0f, 0f, 0.46f, 0.96f)
        val pxPerUnit = 300f / (2f * units.hhy)   // 立绘高 300px
        val drawnW = 2f * units.hhx * pxPerUnit
        val drawnH = 2f * units.hhy * pxPerUnit
        assertTrue("窗小于立绘时应判定为会裁", drawnH > 200f && drawnW > 100f)
        val proj = OverlayContentFit.fixedScale(100, 200, units, pxPerUnit)!!
        // 尺度不该因为窗小而自动缩（那是 fit 的行为）
        assertEquals(pxPerUnit, proj.a * 100f / 2f, 0.01f)
        assertEquals(pxPerUnit, proj.b * 200f / 2f, 0.01f)
    }
}
