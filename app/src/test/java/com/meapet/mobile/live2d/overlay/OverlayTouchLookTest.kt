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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [OverlayTouchLook] 的映射与平滑单测（overlay-touch-follow）。
 *
 * 关键不变量：
 * - 手指在窗口右侧 → dx 正；手指在窗口下方 → dy 负（Y 轴向上为正）；
 * - 映射结果永远落在 [-1,1]；
 * - 窗口/屏幕尺寸非法（0）时返回 (0,0)，不抛。
 */
class OverlayTouchLookTest {

    private val winX = 400; private val winY = 600
    private val winW = 300; private val winH = 400
    private val screenW = 1080; private val screenH = 2400

    @Test
    fun fingerRightOfWindowGivesPositiveDx() {
        val (dx, _) = OverlayTouchLook.mapToLook(
            fingerX = 800f, fingerY = 800f,
            winX = winX, winY = winY, winW = winW, winH = winH,
            screenW = screenW, screenH = screenH,
        )
        assertTrue("手指在窗口右侧应 dx>0，实际 $dx", dx > 0f)
    }

    @Test
    fun fingerBelowWindowGivesNegativeDyYAxisUp() {
        val (_, dy) = OverlayTouchLook.mapToLook(
            fingerX = 550f, fingerY = 1200f,
            winX = winX, winY = winY, winW = winW, winH = winH,
            screenW = screenW, screenH = screenH,
        )
        assertTrue("手指在窗口下方应 dy<0（Y 轴向上为正），实际 $dy", dy < 0f)
    }

    @Test
    fun fingerAtWindowCenterGivesZero() {
        val (dx, dy) = OverlayTouchLook.mapToLook(
            fingerX = winX + winW / 2f, fingerY = winY + winH / 2f,
            winX = winX, winY = winY, winW = winW, winH = winH,
            screenW = screenW, screenH = screenH,
        )
        assertEquals(0f, dx, 1e-3f)
        assertEquals(0f, dy, 1e-3f)
    }

    /**
     * 回归：旧口径 span=窗口半宽（150px），手指挪出窗口就饱和到 ±1（症状「点哪都偏一边」）。
     * 新口径 span=窗口中心到较远屏幕边，两只窗内偏侧位置必须给出**不同且不饱和**的值。
     */
    @Test
    fun fingerPositionsWithinScreenStayUnsaturated() {
        // 窗口在屏幕中央：中心 (540, 1200)
        val wx = 390; val wy = 1000; val ww = 300; val wh = 400
        val (dxIn, _) = OverlayTouchLook.mapToLook(
            fingerX = 600f, fingerY = 1200f, winX = wx, winY = wy, winW = ww, winH = wh,
            screenW = screenW, screenH = screenH,
        )
        val (dxFar, _) = OverlayTouchLook.mapToLook(
            fingerX = 1000f, fingerY = 1200f, winX = wx, winY = wy, winW = ww, winH = wh,
            screenW = screenW, screenH = screenH,
        )
        assertTrue("刚出窗口右缘应小幅正偏移 $dxIn", dxIn > 0f && dxIn < 0.3f)
        assertTrue("屏幕右缘应更大但不越 1 $dxFar", dxFar > dxIn && dxFar <= 1f)
        // 左半边同样连续
        val (dxLeft, _) = OverlayTouchLook.mapToLook(
            fingerX = 100f, fingerY = 1200f, winX = wx, winY = wy, winW = ww, winH = wh,
            screenW = screenW, screenH = screenH,
        )
        assertTrue("屏幕左缘应负且不越 -1 $dxLeft", dxLeft < 0f && dxLeft >= -1f)
    }

    @Test
    fun farFingerClampsToOne() {
        val (dx, dy) = OverlayTouchLook.mapToLook(
            fingerX = 5000f, fingerY = -5000f,
            winX = winX, winY = winY, winW = winW, winH = winH,
            screenW = screenW, screenH = screenH,
        )
        assertEquals(1f, dx, 1e-6f)
        assertEquals(1f, dy, 1e-6f)
    }

    @Test
    fun degenerateSizesReturnZero() {
        val (dx, dy) = OverlayTouchLook.mapToLook(10f, 10f, 0, 0, 0, 0, 0, 0)
        assertEquals(0f, dx, 0f)
        assertEquals(0f, dy, 0f)
    }

    @Test
    fun smoothMovesPartwayTowardTarget() {
        val v = OverlayTouchLook.smooth(current = 0f, target = 1f, alpha = 0.5f)
        assertEquals(0.5f, v, 1e-6f)
        // 永远朝目标靠近、不越过
        assertTrue(OverlayTouchLook.smooth(0.9f, 1f, 0.5f) <= 1f)
        assertTrue(OverlayTouchLook.smooth(-0.9f, -1f, 0.5f) >= -1f)
    }

    @Test
    fun smoothToZeroDecaysTowardZero() {
        val (x, y) = OverlayTouchLook.smoothToZero(1f, -1f, alpha = 0.5f)
        assertEquals(0.5f, x, 1e-6f)
        assertEquals(-0.5f, y, 1e-6f)
    }

    @Test
    fun isRestDetectsSmallRemainder() {
        assertTrue(OverlayTouchLook.isRest(0.001f, -0.001f))
        assertFalse(OverlayTouchLook.isRest(0.2f, 0f))
    }

    @Test
    fun smoothPairUsesSameAlphaOnBothAxes() {
        val (x, y) = OverlayTouchLook.smoothPair(0f to 0f, 1f to -1f, alpha = 0.25f)
        assertEquals(0.25f, x, 1e-6f)
        assertEquals(-0.25f, y, 1e-6f)
    }
}
