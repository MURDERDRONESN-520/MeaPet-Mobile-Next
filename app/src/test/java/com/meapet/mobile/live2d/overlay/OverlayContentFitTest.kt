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
 * 悬浮窗「内容框铺窗」几何的单测（统一后端 live2d-ayagmi-migration 口径）。
 *
 * 反证实验「缩窗后角色绝对尺寸与位置不变」的纸面半边：
 * 绘制目标从「正方视图」换成「内容框」之后，contain 出来的每单位像素数必须与换之前**恒等**，
 * 且内容中心要落在新窗中心（否则角色会视觉位移）。
 *
 * 数字取自装机探针真实读数（evidence/floating-window-click-range/2026-11-15-coverage-probe-device.md）：
 * 窗 311×436、内容框 [107,24..249,322]。该读数取于「窗口与后端正方视图已对齐」的场合，
 * 旧（SDK 画布矩形 contain）与新（正方视图 contain）两口径在这组数字下 projection 恒等
 * （窗 311×436 时 contain 正方视图得 a=b=2·min(311,436)/622 … 见 legacyBranchesEqualAtAlignedWindow），
 * 所以探针数字直接沿用。
 */
class OverlayContentFitTest {

    private val winW = 311
    private val winH = 436

    /** 旧 SDK 两分支 contain（`setWidth(2)`/`setHeight(2)` + scale）的 projection 分量。 */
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

    /**
     * 旧 SDK 的「画布矩形 contain」已随 SDK 删除，换成后端的「正方视图 contain」。
     * 这条钉住两者在**窗与视图已对齐**的场合恒等——探针那组装机数字正是这种场合，
     * 所以下面所有沿探针数字的断言在新口径下仍然成立。
     */
    @Test
    fun legacyBranchesEqualAtAlignedWindow() {
        val aspect = 311f / 436f
        val (la, lb) = legacy(winW, winH, aspect)
        val got = OverlayContentFit.fit(winW, winH, OverlayContentFit.squareCanvas())!!
        assertEquals("宽分量与旧分支不等", la, got.a, 1e-4f)
        assertEquals("高分量与旧分支不等", lb, got.b, 1e-4f)
        assertEquals("未量测时不该有平移", 0f, got.tx, 1e-6f)
        assertEquals("未量测时不该有平移", 0f, got.ty, 1e-6f)
    }

    @Test
    fun trimKeepsAbsolutePixelScaleWithRealProbeNumbers() {
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.squareCanvas())!!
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
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.squareCanvas())!!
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
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.squareCanvas())!!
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
        assertNull(OverlayContentFit.fit(0, 100, OverlayContentFit.squareCanvas()))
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

    // ── windowUv：统一后端取代 Cubism 投影的那半边几何 ──────────────
    //
    // 旧法把 clip 映进窗口（`projection` 喂给 Cubism 渲染器）；新法把 quad 铺满窗口、
    // 用 UV 裁出窗口覆盖的那片纹理。两条路必须把**同一个 clip 点画到同一个窗口像素**，
    // 否则悬浮窗的探针读数、内容框量测、捏合尺度全部换算法——那是要防的分家。

    /** clip 点 (u,v) 沿 windowUv 落在铺满窗口的 quad 上的窗口像素。 */
    private fun pixelOfClipPoint(
        uv: FloatArray, winW: Int, winH: Int, u: Float, v: Float
    ): Pair<Float, Float> {
        // clip → 后端纹理（与 windowUv 内同一口径：行 0 = 物理顶）
        val tu = (u + 1f) * 0.5f
        val tv = (1f - v) * 0.5f
        // windowUv 顶点顺序：右上、左上、左下、右下
        val uR = uv[0]; val vT = uv[1]; val uL = uv[2]; val vB = uv[5]
        val fx = (tu - uL) / (uR - uL)   // 0=窗左沿，1=窗右沿
        val fy = (tv - vT) / (vB - vT)   // 0=窗上沿，1=窗下沿
        return (fx * winW) to (fy * winH)
    }

    private fun assertSameAsProjection(
        proj: OverlayContentFit.Projection, uv: FloatArray, winW: Int, winH: Int,
        u: Float, v: Float, label: String
    ) {
        val wantX = (proj.a * u + proj.tx + 1f) / 2f * winW
        val wantY = (1f - (proj.b * v + proj.ty)) / 2f * winH
        val (gotX, gotY) = pixelOfClipPoint(uv, winW, winH, u, v)
        assertEquals("$label 的 x 与旧投影不等", wantX, gotX, 0.01f)
        assertEquals("$label 的 y 与旧投影不等", wantY, gotY, 0.01f)
    }

    /** 未量测（正方视图铺窗）：视图四角与中心都该落在旧投影给出的同一像素。 */
    @Test
    fun windowUvMatchesLegacyProjectionOnSquareView() {
        for ((w, h) in listOf(311 to 436, 300 to 436, 600 to 200, 200 to 900)) {
            val proj = OverlayContentFit.fit(w, h, OverlayContentFit.squareCanvas())!!
            val uv = OverlayContentFit.windowUv(proj)
            val points = listOf(
                -1f to 1f, 1f to 1f, -1f to -1f, 1f to -1f, 0f to 0f, -0.5f to 0.3f,
            )
            for ((u, v) in points) assertSameAsProjection(proj, uv, w, h, u, v, "窗 ${w}x$h")
        }
    }

    /** 已量测（内容框铺窗）与绝对尺度两路同样恒等——这两路决定捏合后的观感。 */
    @Test
    fun windowUvMatchesLegacyProjectionAfterTrim() {
        val before = OverlayContentFit.fit(winW, winH, OverlayContentFit.squareCanvas())!!
        val (units, size) = OverlayContentFit.measure(before, winW, winH, 107, 24, 249, 322, 20)!!
        val (newW, newH) = size

        val trimmed = OverlayContentFit.fit(newW, newH, units)!!
        val uvTrimmed = OverlayContentFit.windowUv(trimmed)
        for ((u, v) in listOf(units.cx to units.cy, 0f to 0f, units.cx - units.hhx to units.cy - units.hhy)) {
            assertSameAsProjection(trimmed, uvTrimmed, newW, newH, u, v, "内容框铺窗")
        }

        val unitsAbs = OverlayContentFit.Units(0f, 0f, 0.46f, 0.96f)
        val pxPerUnit = 300f / (2f * unitsAbs.hhy)
        val fixed = OverlayContentFit.fixedScale(100, 200, unitsAbs, pxPerUnit)!!
        val uvFixed = OverlayContentFit.windowUv(fixed)
        for ((u, v) in listOf(0f to 0f, 0.2f to 0.5f, -0.3f to -0.7f)) {
            assertSameAsProjection(fixed, uvFixed, 100, 200, u, v, "绝对尺度")
        }
    }

    /**
     * 正方视图中心恒落纹理中心、且 Y 朝向正确（顶对顶）。
     * 这条不成立角色就会上下颠倒或纵向拉伸——它钉的是 windowUv 里 `(1−v)/2` 那个换算。
     */
    @Test
    fun squareViewMapsToTextureWithCorrectOrientation() {
        val proj = OverlayContentFit.Projection(1f, 1f, 0f, 0f)
        val uv = OverlayContentFit.windowUv(proj)
        // 右上顶点 → clip (u=+1, v=+1) → 纹理 (1, 0)：纹理行 0 = 物理顶
        assertEquals(1f, uv[0], 1e-6f)
        assertEquals(0f, uv[1], 1e-6f)
        // 左下顶点 → clip (u=-1, v=-1) → 纹理 (0, 1)：纹理行 1 = 物理底
        assertEquals(0f, uv[4], 1e-6f)
        assertEquals(1f, uv[5], 1e-6f)
        // 中心点采样落在 quad 中心 = 窗口中心
        val (cx, cy) = pixelOfClipPoint(uv, 311, 436, 0f, 0f)
        assertEquals(311 / 2f, cx, 0.01f)
        assertEquals(436 / 2f, cy, 0.01f)
        // 视图顶边（v=+1）落窗口顶（y=0），不是底
        val (_, topY) = pixelOfClipPoint(uv, 311, 436, 0f, 1f)
        assertEquals(0f, topY, 0.01f)
    }

    /**
     * 越界前提读数：当立绘绝对高（2·pxPerUnit）小于窗口高时，fixedScale 下
     * windowUv 的 v 跨度 = h/(2·pxPerUnit) > 1，UV 越出 [0,1] 是常态。
     *
     * 这正是纹理 wrap 必须保持 CLAMP_TO_EDGE 的原因：越界段要钳到已被
     * zeroTransparentEdge 清零的外圈（透明）。一旦 wrap 退回 GL 默认 REPEAT
     * （如上传时误绑纹理 0），越界段就会折回重复采样同一张立绘，出现多段叠影。
     * 这条测试把「越界是常态、靠 CLAMP 兜底」这个前提固定下来。
     */
    @Test
    fun artShorterThanWindowMakesUvSpanBeyondTexture() {
        val winW = 505
        val winH = 862
        // 立绘绝对高 = 2·pxPerUnit；取 218dp×density2 ≈ 436px（悬浮窗默认高度）
        val pxPerUnit = 218f
        val proj = OverlayContentFit.fixedScale(winW, winH, null, pxPerUnit)!!
        val uv = OverlayContentFit.windowUv(proj)
        // 顶点顺序：右上、左上、左下、右下；uv[1]=顶 V、uv[5]=底 V
        val vTop = uv[1]
        val vBottom = uv[5]
        val span = vBottom - vTop
        assertTrue(
            "立绘(${"%.0f".format(2 * pxPerUnit)}px) 比窗($winH px)矮时 V 应越出 1 个纹理周期，实测跨度=$span",
            span > 1f,
        )
    }
}
