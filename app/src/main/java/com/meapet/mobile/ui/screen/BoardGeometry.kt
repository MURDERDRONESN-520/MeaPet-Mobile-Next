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

package com.meapet.mobile.ui.screen

import kotlin.math.roundToInt

/**
 * 棋盘几何：像素 ↔ 棋位下标的唯一换算处。
 *
 * 绘制与命中必须共用这里的式子。两处各写一遍迟早分叉——装机第 3 轮「落点在点击位置的右下」
 * 就是命中式在 `roundToInt()` 之外又加了一次 `+0.5f`（round 本身已经含四舍五入），
 * 整盘于是往右下偏半格：正点在交叉线上反而算出下一条线。
 */

/** 交叉点型棋盘（五子/围棋）：边长 [count] 时的边框留白与格距（正方形画布，横竖同值）。 */
fun gridMetrics(widthPx: Float, count: Int): Pair<Float, Float> {
    val margin = widthPx / (count + 1)
    return margin to (widthPx - 2f * margin) / (count - 1)
}

/** 交叉点型：像素 → 最近的交叉点下标。点在线上就算这一条，不往右下挪。 */
fun nearestLineIndex(posPx: Float, marginPx: Float, cellPx: Float, count: Int): Int =
    ((posPx - marginPx) / cellPx).roundToInt().coerceIn(0, count - 1)

/** 交叉点型：下标 → 像素（绘制与命中同一点）。 */
fun linePos(index: Int, marginPx: Float, cellPx: Float): Float = marginPx + index * cellPx

/** 方格型棋盘（国象 8×8、象棋 9×10）：像素 → 所在格下标。 */
fun cellIndex(posPx: Float, cellPx: Float, count: Int): Int =
    (posPx / cellPx).toInt().coerceIn(0, count - 1)

/** 方格型：格下标 → 该格中心像素。 */
fun cellCenter(index: Int, cellPx: Float): Float = (index + 0.5f) * cellPx

/**
 * 圆形棋子命中：在候选中心里挑「不超过 [radiusPx] 且离点击最近」的一枚，返回候选数组下标，无则 -1。
 *
 * 飞行棋一枚棋子只有一格大，按「落在半径内」逐枚比对会让人指不到——先按距离排序，
 * 容差给到格子的一半以上才谈得上手感。
 */
fun nearestHitIndex(
    xs: FloatArray,
    ys: FloatArray,
    posX: Float,
    posY: Float,
    radiusPx: Float,
): Int {
    require(xs.size == ys.size) { "候选中心横纵数量不一致：${xs.size} vs ${ys.size}" }
    var best = -1
    var bestSq = radiusPx * radiusPx
    for (i in xs.indices) {
        val dx = posX - xs[i]
        val dy = posY - ys[i]
        val sq = dx * dx + dy * dy
        if (sq <= bestSq) {
            bestSq = sq
            best = i
        }
    }
    return best
}
