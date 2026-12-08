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

package com.meapet.mobile.screen.ocr

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 一次 DB 后处理的产物：原图像素坐标的轴对齐文本框 + 概率图前景统计。 */
data class DbPost(
    /** 每个框为 `[x0, y0, x1, y1]`（原图像素，已按阅读顺序排序）。 */
    val boxes: List<IntArray>,
    /** 前景像素计数（prob > 阈值）——兼作有字检测的读数。 */
    val probOn: Int,
    val probMax: Float,
    val probMean: Float,
)

/**
 * PP-OCRv4 管线里的**纯计算**部分：det 尺寸、DB 连通域后处理、rec 宽、CTC 解码、字符表构造。
 *
 * 与 [PpOcrEngine] 分开，是为了能脱离 Bitmap / OrtSession 直接单测（本仓无 Robolectric）——
 * 引擎只剩「取像素 + 前后处理调这里 + 跑 session」的薄壳。
 *
 * 这些常数与标签布局是 PP-OCRv4 / RapidOCR 导出模型本身的**客观口径**（非某个实现的私有表达），
 * 值已在参考实现真机校验过；此处按 MeaPet 需要重写。
 */
object PpOcrMath {

    /** det 输入长边上限（越大越准越慢；640 为该参考机型量到的地板）。 */
    const val DET_LIMIT_SIDE = 640

    /** DB 概率图二值化阈值。 */
    const val DET_BIN_TH = 0.3f

    /** 连通域面积下限，低于此丢弃（图标/杂点）。 */
    const val DET_MIN_AREA = 30

    /** rec 固定输入高。 */
    const val REC_H = 48

    /** rec 输入宽下限。 */
    const val REC_MIN_W = 16

    /** rec 输入宽上限（320 会截断长行，640 完整恢复）。 */
    const val REC_MAX_W = 640

    val DET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    val DET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /**
     * det 输入尺寸：长边限 [limitSide] 等比缩放（>1 不放大），宽高各 round 到 32 的倍数、下限 32。
     * 返回 `(rw, rh)`。
     */
    fun detSize(srcW: Int, srcH: Int, limitSide: Int = DET_LIMIT_SIDE): Pair<Int, Int> {
        val scale = min(1f, limitSide.toFloat() / max(srcW, srcH).coerceAtLeast(1))
        val rw = max(32, ((srcW * scale).roundToInt() / 32f).roundToInt() * 32)
        val rh = max(32, ((srcH * scale).roundToInt() / 32f).roundToInt() * 32)
        return rw to rh
    }

    /**
     * DB 概率图后处理：阈值二值化 → 8 邻域连通域（BFS 洪水填充，**无 OpenCV**）→ 面积过滤 →
     * 轴对齐外接框 + unclip 近似 margin → 回原图像素坐标 → 先上后左排序。
     *
     * @param prob 摊平的概率图 `[rh*rw]`（行主序）
     * @param rw,rh det 输入尺寸；srcW,srcH 原图尺寸
     * @return 原图坐标文本框 + 前景统计
     */
    fun dbBoxes(
        prob: FloatArray,
        rw: Int,
        rh: Int,
        srcW: Int,
        srcH: Int,
        binTh: Float = DET_BIN_TH,
        minArea: Int = DET_MIN_AREA,
    ): DbPost {
        val n = rw * rh
        val labels = IntArray(n) { -1 }
        val qx = IntArray(n)
        val qy = IntArray(n)
        val fx = srcW.toFloat() / rw
        val fy = srcH.toFloat() / rh

        val boxes = ArrayList<IntArray>()
        var probMax = -1e9f
        var probSum = 0f
        var probOn = 0
        var label = 0

        for (y in 0 until rh) {
            val rowBase = y * rw
            for (x in 0 until rw) {
                val idx = rowBase + x
                val p = prob[idx]
                if (p > probMax) probMax = p
                probSum += p
                if (p <= binTh || labels[idx] >= 0) continue

                // 新连通域：BFS 洪水填充，顺带记录外接框与面积
                var head = 0
                var tail = 0
                qx[tail] = x; qy[tail] = y; tail++
                labels[idx] = label
                probOn++
                var minX = x; var maxX = x; var minY = y; var maxY = y
                var area = 0
                while (head < tail) {
                    val cx = qx[head]; val cy = qy[head]; head++
                    area++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    val yLo = max(0, cy - 1); val yHi = min(rh - 1, cy + 1)
                    val xLo = max(0, cx - 1); val xHi = min(rw - 1, cx + 1)
                    for (ny in yLo..yHi) {
                        val nb = ny * rw
                        for (nx in xLo..xHi) {
                            val ni = nb + nx
                            if (labels[ni] < 0 && prob[ni] > binTh) {
                                labels[ni] = label
                                probOn++
                                qx[tail] = nx; qy[tail] = ny; tail++
                            }
                        }
                    }
                }
                label++
                if (area < minArea) continue

                // unclip 近似 margin：area·ratio/perimeter（细长按比例扩张更多），替代固定外扩
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                val m = max(2, ((bw * bh * 1.5f) / (2f * (bw + bh))).roundToInt())
                val x0 = max(0, minX - m)
                val y0 = max(0, minY - m)
                val x1 = min(rw - 1, maxX + m)
                val y1 = min(rh - 1, maxY + m)
                val ox0 = (x0 * fx).roundToInt()
                val oy0 = (y0 * fy).roundToInt()
                val ox1 = (x1 * fx).roundToInt()
                val oy1 = (y1 * fy).roundToInt()
                if (ox1 - ox0 < 3 || oy1 - oy0 < 2) continue
                boxes.add(intArrayOf(ox0, oy0, ox1, oy1))
            }
        }

        // 阅读顺序：先上后下，再左后右
        boxes.sortWith(compareBy({ it[1] }, { it[0] }))
        return DbPost(boxes, probOn, probMax, probSum / n)
    }

    /**
     * 整页口径的伪框过滤：丢弃竖直中心落在状态栏带内者（中心 ≤ [skipTopPx] 比底边更稳）
     * 与矮框（高 < [minBoxH]）。二者传 0 = 关。仅对**整屏**截图套用。
     */
    fun filterBoxes(boxes: List<IntArray>, skipTopPx: Int, minBoxH: Int): List<IntArray> {
        if (skipTopPx <= 0 && minBoxH <= 0) return boxes
        return boxes.filter { b ->
            val center = (b[1] + b[3]) / 2
            val height = b[3] - b[1]
            (skipTopPx <= 0 || center > skipTopPx) && (minBoxH <= 0 || height >= minBoxH)
        }
    }

    /** rec 输入宽：按框宽高比缩放到高 [recH]，钳到 `[recMinW, recMaxW]`，再向下取 4 的倍数（rec 卷积 4 下采样）。 */
    fun recWidth(
        boxH: Int,
        boxW: Int,
        recMaxW: Int = REC_MAX_W,
        recH: Int = REC_H,
        recMinW: Int = REC_MIN_W,
    ): Int {
        if (boxH <= 0 || boxW <= 0) return 4
        var w = (recH * (boxW.toFloat() / boxH)).roundToInt()
        if (w < recMinW) w = recMinW
        if (w > recMaxW) w = recMaxW
        w = w and -4            // 向下取 4 的倍数
        return max(4, w)
    }

    /**
     * 构造 CTC 字符表（真机校验过的标签布局）：
     * `index0=blank("")`、`1..N=dict 逐行`、`N+1=" "`（空格附末）。类别数应 == 模型输出 C。
     */
    fun buildCharset(dict: List<String>): Array<String> {
        val nd = dict.size
        return Array(nd + 2) { i ->
            when {
                i == 0 -> ""
                i <= nd -> dict[i - 1]
                else -> " "
            }
        }
    }

    /**
     * CTC 贪心解码：逐时间步 argmax，跳过 blank(0)、塌缩连续重复。
     * @param flat 摊平的 rec 输出 `[t*c]`（行主序 [t][c]）
     */
    fun ctcDecode(flat: FloatArray, t: Int, c: Int, charset: Array<String>): String {
        val sb = StringBuilder()
        var prev = 0
        for (i in 0 until t) {
            val base = i * c
            var best = 0
            var bv = flat[base]
            for (k in 1 until c) {
                val v = flat[base + k]
                if (v > bv) { bv = v; best = k }
            }
            if (best != 0 && best != prev && best < charset.size) {
                sb.append(charset[best])
            }
            prev = best
        }
        return sb.toString()
    }
}
