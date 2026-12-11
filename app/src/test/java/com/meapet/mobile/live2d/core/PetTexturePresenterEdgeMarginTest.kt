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

package com.meapet.mobile.live2d.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * overlay-stray-line 修复的不变量：离屏上传缓冲四边各 margin 行/列清零、内部一个字节不动。
 *
 * 钉的是「悬浮窗 windowUv 的越界带 clamp 到的必然是透明」这条语义的实现层前提；
 * 机制本身的实测证据在状态根 evidence/overlay-stray-line/2026-12-11-root-cause-clamp.md。
 */
class PetTexturePresenterEdgeMarginTest {

    private fun fillFrame(w: Int, h: Int): ByteArray {
        val buf = ByteArray(w * h * 4)
        for (i in buf.indices) buf[i] = (i % 251 + 1).toByte() // 全非零、可区分
        return buf
    }

    @Test
    fun allFourEdgesZeroedInsideUntouched() {
        val w = 16; val h = 12; val m = 4
        val original = fillFrame(w, h)
        val pixels = original.copyOf()
        PetTexturePresenter.zeroTransparentEdge(pixels, w, h, m)

        // 四边 m 行/列必须全零
        for (y in 0 until m) {
            for (x in 0 until w) {
                assertEquals("top row $y col $x", 0, pixels[(y * w + x) * 4].toInt())
                assertEquals("top row $y col $x a", 0, pixels[(y * w + x) * 4 + 3].toInt())
            }
        }
        for (y in h - m until h) {
            for (x in 0 until w) {
                assertEquals("bottom row $y col $x", 0, pixels[(y * w + x) * 4].toInt())
            }
        }
        for (y in m until h - m) {
            for (x in 0 until m) {
                assertEquals("left col $x row $y", 0, pixels[(y * w + x) * 4].toInt())
            }
            for (x in w - m until w) {
                assertEquals("right col $x row $y", 0, pixels[(y * w + x) * 4].toInt())
            }
        }
        // 内部逐字节不动
        for (y in m until h - m) {
            for (x in m until w - m) {
                val i = (y * w + x) * 4
                for (c in 0 until 4) {
                    assertEquals("inner ($x,$y) c$c", original[i + c].toInt(), pixels[i + c].toInt())
                }
            }
        }
    }

    @Test
    fun marginLargerThanHalfFrameClampsToHalf() {
        // 不许把整帧清成透明：margin 至多取 min(w,h)/2
        val w = 8; val h = 8
        val original = fillFrame(w, h)
        val pixels = original.copyOf()
        PetTexturePresenter.zeroTransparentEdge(pixels, w, h, 100)
        val center = (4 * w + 4) * 4
        assertEquals("中心像素必须存活", original[center].toInt(), pixels[center].toInt())
    }

    @Test
    fun sizeMismatchFailsFast() {
        val pixels = ByteArray(7 * 7 * 4)
        try {
            PetTexturePresenter.zeroTransparentEdge(pixels, 8, 8, 4)
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // 口径错配必须当场炸，不许静默处理错误尺寸
        }
    }
}
