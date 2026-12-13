/*
 * Copyright (c) 2026 llz121517
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.live2d

/**
 * 渲染常量。官方 SDK 移除后（live2d-ayagmi-migration），这里只留我方自己的：
 * 壁纸模糊曲线、sprite shader 源码。
 */
object Live2dDefine {
    /** 壁纸背景模糊：blur=1 时的屏幕像素 σ（全分辨率下）。 */
    const val MAX_BLUR_SIGMA_PX = 12f

    /**
     * 壁纸背景模糊强度→σ 映射（平方根曲线，感知近似线性）。
     *
     * 人的视觉对模糊强度的感知近似对数（对 σ 的小变化不敏感），线性映射会让低档位
     * 几乎看不出差别——实测前 15% 滑杆无感（5% → 0.6px、15% → 1.8px）。开方曲线把
     * 低档位放大、高档位压缩：5% → 2.7px、15% → 4.7px、50% → 8.5px、100% → 12px，
     * 两端都连续生效。
     *
     * 上限 12px 由 33-tap 高斯内核（±16px）决定：σ=12 时截断半径 3σ=18 略超 16，
     * 但 16px 处权重已衰减到 e^-(16²/2·12²)≈0.4%（覆盖 99.2%），视觉无差。
     * 半分辨率 FBO 里 σ 再减半（≤6），全程可表示、尾部不饱和。
     */
    fun blurToSigma(blur: Float): Float =
        MAX_BLUR_SIGMA_PX * kotlin.math.sqrt(blur.coerceIn(0f, 1f))

    /** 模糊降采样系数：先把壁纸下采样到 1/2 再做高斯（半分辨率坐标系里 σ/半径都可表示）。 */
    const val BLUR_DOWNSAMPLE = 2

    /** Shader source code embedded to avoid external file dependencies */
    object ShaderSource {
        val VERTEX = """
            #version 100
            attribute vec3 position;
            attribute vec2 uv;
            varying vec2 vuv;
            void main(void) {
                gl_Position = vec4(position, 1.0);
                vuv = uv;
            }
        """.trimIndent()

        val FRAGMENT = """
            #version 100
            precision mediump float;
            varying vec2 vuv;
            uniform sampler2D texture;
            uniform vec4 baseColor;
            void main(void) {
                gl_FragColor = texture2D(texture, vuv) * baseColor;
            }
        """.trimIndent()
    }
}
