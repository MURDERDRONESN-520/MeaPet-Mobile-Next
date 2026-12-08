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

import android.opengl.GLES20
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 悬浮窗内容框探针：读回 surface 的 alpha 通道，量出「真正有像素的矩形」。
 *
 * 为什么必须读回而不是按画布比例推算：窗口已按画布比例塑形（`applyModelAspect`），
 * contain 之后画布铺满窗口，可**画布本身**在角色四周留了多少空白只有像素知道
 * （内置模型实测只占宽 46.0%、高 68.6%）。
 *
 * 只在模型加载后的采样期跑（约 10 次回读，跨 ~2s 待机），采满即出结果并停止；
 * 逐帧报瞬时框、末尾报并集框，两者的差就是待机振幅——它决定 pad 要留多宽才不裁动作。
 */
class OverlayCoverageProbe(
    private val startFrame: Int = 20,
    private val endFrame: Int = 140,
    private val every: Int = 12,
    private val alphaThreshold: Int = 8,
    private val onResult: (Measurement) -> Unit = {}
) {
    /** 内容框（窗口像素，左上原点闭区间）与采样期窗口尺寸。 */
    data class Measurement(
        val winWidth: Int,
        val winHeight: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        /** 并集框与瞬时最小框的差（px），待机/呼吸的振幅上界。 */
        val amplitudePx: Int,
        val samples: Int
    )

    private var buf: ByteBuffer? = null
    private var frame = 0
    private var lastW = 0
    private var lastH = 0
    private var unionL = Int.MAX_VALUE
    private var unionR = -1
    private var unionT = Int.MAX_VALUE
    private var unionB = -1
    private var minInstW = Int.MAX_VALUE
    private var minInstH = Int.MAX_VALUE
    private var maxInstW = -1
    private var maxInstH = -1
    private var samples = 0
    private var done = false

    /** 在 onDrawFrame 末尾（绘制之后、swap 之前）调用。 */
    fun step(width: Int, height: Int) {
        if (done || width <= 0 || height <= 0) return
        // 采样期窗口会被 applyModelAspect 改尺寸（300→311 实测发生过），
        // 并集框混在两套像素坐标上没有意义：尺寸一变就清空重采。
        if (width != lastW || height != lastH) {
            lastW = width; lastH = height
            frame = 0
            samples = 0
            unionL = Int.MAX_VALUE; unionR = -1; unionT = Int.MAX_VALUE; unionB = -1
            minInstW = Int.MAX_VALUE; minInstH = Int.MAX_VALUE
            maxInstW = -1; maxInstH = -1
        }
        frame++
        if (frame < startFrame) return
        if (frame > endFrame) {
            finish(width, height)
            return
        }
        if ((frame - startFrame) % every != 0) return

        val need = width * height * 4
        val pixels = buf?.takeIf { it.capacity() == need } ?: ByteBuffer.allocateDirect(need)
            .order(ByteOrder.nativeOrder()).also { buf = it }
        pixels.clear()
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        pixels.rewind()
        val arr = ByteArray(need)
        pixels.get(arr)

        var l = Int.MAX_VALUE; var r = -1; var t = Int.MAX_VALUE; var b = -1
        var idx = 3 // alpha 通道
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (arr[idx].toInt() and 0xFF >= alphaThreshold) {
                    val glY = height - 1 - y // GL 原点在左下，换成屏幕 y 向下
                    if (x < l) l = x
                    if (x > r) r = x
                    if (glY < t) t = glY
                    if (glY > b) b = glY
                }
                idx += 4
            }
        }
        if (r < 0) return
        if (l < unionL) unionL = l
        if (r > unionR) unionR = r
        if (t < unionT) unionT = t
        if (b > unionB) unionB = b
        val instW = r - l + 1
        val instH = b - t + 1
        if (instW < minInstW) minInstW = instW
        if (instH < minInstH) minInstH = instH
        if (instW > maxInstW) maxInstW = instW
        if (instH > maxInstH) maxInstH = instH
        samples++
    }

    private fun finish(width: Int, height: Int) {
        done = true
        if (unionR < 0 || samples < 2) {
            Log.d(TAG, "window=${width}x$height samples=$samples EMPTY（全透明或样本不足，跳过缩窗）")
            return
        }
        val unionW = unionR - unionL + 1
        val unionH = unionB - unionT + 1
        // 振幅 = 并集框 − 瞬时最小框（同轴同量相比）。
        // 拿「窗口尺寸 − 内容框」当振幅会把 68.5% 的死区本身算进 pad，缩窗反而变成扩窗。
        val amp = maxOf(unionW - minInstW, unionH - minInstH)
        Log.d(TAG, "window=${width}x$height samples=$samples union=[$unionL,$unionT..$unionR,$unionB] " +
            "size=${unionW}x$unionH frac=${"%.3f".format(unionW.toFloat() / width)}x${"%.3f".format(unionH.toFloat() / height)} " +
            "inst=${minInstW}..$maxInstW x ${minInstH}..$maxInstH amp=$amp")
        onResult(Measurement(width, height, unionL, unionT, unionR, unionB, amp, samples))
    }

    private companion object {
        const val TAG = "OverlayProbe"
    }
}
