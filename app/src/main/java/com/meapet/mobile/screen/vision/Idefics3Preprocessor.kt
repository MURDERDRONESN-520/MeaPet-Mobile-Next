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

package com.meapet.mobile.screen.vision

import android.graphics.Bitmap
import android.util.Log

/**
 * SmolVLM2（Idefics3 架构）视觉塔的输入预处理——**逐行对齐** HF `Idefics3ImageProcessorPil`：
 *
 * 1. 先把长边压到 `longestEdge`（2048）以内，保持长宽比；
 * 2. 再按 `maxImageSize`（512）把宽高**向上取整到 512 的整数倍**（视界编码器只吃整块）；
 * 3. 按 512×512 切块，**块在前、整图缩略在后**（`split_images` 把 global 追加在末尾）；
 * 4. `/255` 后按 mean=std=0.5 归一化到 [-1,1]；
 * 5. `pixel_attention_mask` 全 1（每块都补齐成 512×512，无零填充）。
 *
 * 真机读数依据：720×1600 截图 → 2048 长边不变 → 1024×2048 → 4 行 2 列 = 8 块 + 1 整图 = 9 帧，
 * `pixel_values (1,9,3,512,512)`、`pixel_attention_mask (1,9,512,512)`。
 *
 * 这里只做**几何与数值**，不做模型调用；几何部分是纯函数（[computeGrid]），可脱离 Android 单测。
 */
object Idefics3Preprocessor {

    private const val TAG = "Idefics3Pre"

    const val MAX_IMAGE_SIZE = 512
    const val LONGEST_EDGE = 2048

    /** 一次预处理的结果：按帧展开的像素（`numFrames * 3 * 512 * 512`）与切块布局。 */
    class Input(val pixels: FloatArray, val numFrames: Int, val rows: Int, val cols: Int)

    /** 切块布局：预处理后的宽高与行列数。纯数据，便于单测。 */
    data class Grid(val width: Int, val height: Int, val rows: Int, val cols: Int) {
        val frames: Int get() = rows * cols + 1
    }

    /**
     * 复刻 `resize(longest_edge)` + `resize_for_vision_encoder(max_image_size)` 的几何。
     *
     * 注意第二步用的是**取整后的宽度**反算高度（HF 原实现如此），不是原始长宽比逐次乘。
     */
    fun computeGrid(srcWidth: Int, srcHeight: Int, longestEdge: Int = LONGEST_EDGE, maxImageSize: Int = MAX_IMAGE_SIZE): Grid {
        // 第一步是「长边**拉到** 2048」——小图也会被放大（HF 实测：300×400 → 13 帧，
        // 即 1536×2048、4 行 3 列 + 整图），不是「只缩不放」。
        val longest = maxOf(srcWidth, srcHeight)
        val ratio = longestEdge.toFloat() / longest
        var w = (srcWidth * ratio).toInt().coerceAtLeast(1)
        var h = (srcHeight * ratio).toInt().coerceAtLeast(1)
        val aspect = w.toFloat() / h
        if (w >= h) {
            w = ceilDiv(w, maxImageSize) * maxImageSize
            h = (w / aspect).toInt().coerceAtLeast(1)
            h = ceilDiv(h, maxImageSize) * maxImageSize
        } else {
            h = ceilDiv(h, maxImageSize) * maxImageSize
            w = (h * aspect).toInt().coerceAtLeast(1)
            w = ceilDiv(w, maxImageSize) * maxImageSize
        }
        return Grid(width = w, height = h, rows = h / maxImageSize, cols = w / maxImageSize)
    }

    /**
     * 把整屏位图变成视觉塔的输入张量。
     *
     * [split]=true 走 HF 的切块路线（N 块 + 整图，见 [computeGrid]）；
     * [split]=false 只出一帧：整图直接缩到 512×512（**不保比例**，与 HF 非切块分支一致）。
     *
     * **默认单帧**——真机实测：9 帧那次推理把进程 RSS 顶到 542MB，被 lowmemorykiller 直接杀掉；
     * 单帧把 logits 从 123MB 压到 18MB、视觉从 9 块压到 1 块，且描述质量并不更差
     * （字面细节由 OCR 负责，这里只要"画面是什么"）。
     */
    fun preprocess(
        bitmap: Bitmap,
        split: Boolean = false,
        longestEdge: Int = LONGEST_EDGE,
        maxImageSize: Int = MAX_IMAGE_SIZE,
    ): Input {
        if (!split) {
            val px = IntArray(maxImageSize * maxImageSize)
            val scaled = if (bitmap.width == maxImageSize && bitmap.height == maxImageSize) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, maxImageSize, maxImageSize, true)
            }
            try {
                scaled.getPixels(px, 0, maxImageSize, 0, 0, maxImageSize, maxImageSize)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
            val out = FloatArray(3 * maxImageSize * maxImageSize)
            writeFrame(out, 0, px, maxImageSize)
            return Input(out, 1, 0, 0)
        }
        val grid = computeGrid(bitmap.width, bitmap.height, longestEdge, maxImageSize)
        val scaled = if (bitmap.width == grid.width && bitmap.height == grid.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, grid.width, grid.height, true)
        }
        val frames = grid.frames
        val out = FloatArray(frames * 3 * maxImageSize * maxImageSize)
        try {
            val tilePixels = IntArray(maxImageSize * maxImageSize)
            var frame = 0
            for (r in 0 until grid.rows) {
                for (c in 0 until grid.cols) {
                    scaled.getPixels(tilePixels, 0, maxImageSize, c * maxImageSize, r * maxImageSize, maxImageSize, maxImageSize)
                    writeFrame(out, frame++, tilePixels, maxImageSize)
                }
            }
            // 整图缩略：最后一帧，直接拉伸到 512×512（不保比例，与 HF 一致）
            val global = if (scaled.width == maxImageSize && scaled.height == maxImageSize) {
                scaled
            } else {
                Bitmap.createScaledBitmap(scaled, maxImageSize, maxImageSize, true)
            }
            try {
                global.getPixels(tilePixels, 0, maxImageSize, 0, 0, maxImageSize, maxImageSize)
                writeFrame(out, frame, tilePixels, maxImageSize)
            } finally {
                if (global !== scaled) global.recycle()
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        Log.i(TAG, "预处理完成 ${grid.rows}x${grid.cols} 块 + 整图 = $frames 帧")
        return Input(out, frames, grid.rows, grid.cols)
    }

    /** 单帧写进 CHW 布局并归一化。 */
    private fun writeFrame(dst: FloatArray, frame: Int, argb: IntArray, size: Int) {
        val plane = size * size
        val base = frame * 3 * plane
        for (i in 0 until plane) {
            val px = argb[i]
            dst[base + i] = (((px shr 16) and 0xFF) / 255f - 0.5f) / 0.5f
            dst[base + plane + i] = (((px shr 8) and 0xFF) / 255f - 0.5f) / 0.5f
            dst[base + 2 * plane + i] = ((px and 0xFF) / 255f - 0.5f) / 0.5f
        }
    }

    private fun ceilDiv(v: Int, d: Int): Int = (v + d - 1) / d
}
