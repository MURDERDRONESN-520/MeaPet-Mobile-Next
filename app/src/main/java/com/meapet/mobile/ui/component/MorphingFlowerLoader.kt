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

package com.meapet.mobile.ui.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import kotlin.math.min

/**
 * 一组「鲜花 / 星形 / 圆角多边形」，用于变形轮换（fast-launch-splash）。
 *
 * 取自 md3_flower_loader_ai_guide 指南：8 瓣花、软五边形、12 瓣花、四叶草。
 * 调参口径见指南第五节（innerRadius 越接近 1 越饱满；切换速度在 [MorphingFlowerLoader] 内）。
 */
fun createFlowerAndShapes(): List<RoundedPolygon> {
    val flower8 = RoundedPolygon.star(
        numVerticesPerRadius = 8,
        radius = 1f,
        innerRadius = 0.62f,
        rounding = CornerRounding(0.35f),
        innerRounding = CornerRounding(0.35f)
    )
    val flower12 = RoundedPolygon.star(
        numVerticesPerRadius = 12,
        radius = 1f,
        innerRadius = 0.76f,
        rounding = CornerRounding(0.4f),
        innerRounding = CornerRounding(0.4f)
    )
    val softPentagon = RoundedPolygon(
        numVertices = 5,
        radius = 1f,
        rounding = CornerRounding(0.45f)
    )
    val clover4 = RoundedPolygon.star(
        numVerticesPerRadius = 4,
        radius = 1f,
        innerRadius = 0.45f,
        rounding = CornerRounding(0.5f),
        innerRounding = CornerRounding(0.25f)
    )
    return listOf(flower8, softPentagon, flower12, clover4)
}

/**
 * Material 3 Expressive 风格花朵/多边形变形加载指示器（fast-launch-splash）。
 *
 * 四个形状之间平滑形变 + 持续旋转；颜色默认跟随主题 primary。
 * 依赖 androidx.graphics:graphics-shapes（Morph 对顶点数不同的多边形自动重采样，
 * 四个形状可直接两两成对）。适合短时加载场景；需要精确进度百分比的场景
 * 由调用方另配进度条（SplashActivity 即「变形动画 + 下方进度」的组合用法）。
 */
@Composable
fun MorphingFlowerLoader(
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    shapes: List<RoundedPolygon> = remember { createFlowerAndShapes() }
) {
    val morphs = remember(shapes) {
        shapes.indices.map { i ->
            val start = shapes[i]
            val end = shapes[(i + 1) % shapes.size]
            Morph(start, end)
        }
    }

    val transition = rememberInfiniteTransition(label = "flower_loader")
    val segmentIndex = transition.animateFloat(
        initialValue = 0f,
        targetValue = morphs.size.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = morphs.size * 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "segment"
    ).value

    val rotation = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    ).value

    val activeIndex = segmentIndex.toInt().coerceIn(0, morphs.lastIndex)
    val rawProgress = segmentIndex - activeIndex
    val progress = FastOutSlowInEasing.transform(rawProgress)

    val reusablePath = remember { Path() }

    Canvas(modifier = modifier.size(size)) {
        val radius = min(this.size.width, this.size.height) / 2f
        // 从 cubics 直构 Compose Path（指南原文走 android Path → asComposePath 双份拷贝；
        // 形状 cubics 首尾锚点重合、天然闭合，无需 close）。reusablePath rewind 重建，
        // 每帧零额外分配（除 asCubics 的列表本身）。
        reusablePath.rewind()
        var first = true
        for (cubic in morphs[activeIndex].asCubics(progress)) {
            if (first) {
                reusablePath.moveTo(
                    center.x + cubic.anchor0X * radius,
                    center.y + cubic.anchor0Y * radius
                )
                first = false
            }
            reusablePath.cubicTo(
                center.x + cubic.control0X * radius,
                center.y + cubic.control0Y * radius,
                center.x + cubic.control1X * radius,
                center.y + cubic.control1Y * radius,
                center.x + cubic.anchor1X * radius,
                center.y + cubic.anchor1Y * radius
            )
        }

        rotate(degrees = rotation, pivot = center) {
            drawPath(path = reusablePath, color = color)
        }
    }
}