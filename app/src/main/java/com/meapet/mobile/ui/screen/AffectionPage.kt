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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.knowledge.KnowledgeCard
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 好感度关系页（人裁 2026-11-26）：当前值 a + 每日 b 的折线图。
 *
 * 数据来源：范围取 `KnowledgeStore.inDateRange`（真实卡），每张卡的 `affection` 就是那天的 b；
 * 空档日不落卡 ⇒ 图上不显示（"没生成"≠"没变化"）。当前值 a 从 SettingsManager 读，
 * 是 `a₀ + Σb` 的累计真值。跨度三档：7 天 / 这个月 / 今年。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AffectionPage(
    days: List<KnowledgeCard>,
    affection: Int,
    onBack: () -> Unit,
) {
    var span by remember { mutableStateOf(AffectionSpan.WEEK) }
    val today = remember { LocalDate.now() }
    val points = remember(days, span, today) {
        val from = when (span) {
            AffectionSpan.WEEK -> today.minusDays(6)
            AffectionSpan.MONTH -> today.withDayOfMonth(1)
            AffectionSpan.YEAR -> today.withDayOfYear(1)
        }
        days.filter { it.date >= from.toString() && it.date <= today.toString() }
            .map { LocalDate.parse(it.date) to it.affection }
            .sortedBy { it.first }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.affection_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_cd_back),
                        )
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) {
            Text(
                text = stringResource(R.string.affection_current_fmt, affection),
                style = MaterialTheme.typography.headlineMedium,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AffectionSpan.entries.forEach { s ->
                    FilterChip(
                        selected = span == s,
                        onClick = { span = s },
                        label = { Text(stringResource(s.labelRes())) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            if (points.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.affection_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                AffectionChart(points = points)
            }
        }
    }
}

private enum class AffectionSpan {
    WEEK, MONTH, YEAR;

    fun labelRes(): Int = when (this) {
        WEEK -> R.string.affection_span_week
        MONTH -> R.string.affection_span_month
        YEAR -> R.string.affection_span_year
    }
}

/** 折线图：x 按日期线性分布（空档日跳过、不占 x 位），y 是当日 b。 */
@Composable
private fun AffectionChart(points: List<Pair<LocalDate, Int>>) {
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val dateFmt = remember { DateTimeFormatter.ofPattern("M/d") }
    Canvas(Modifier.fillMaxWidth().height(240.dp)) {
        val w = size.width
        val h = size.height
        val padL = 36f
        val padR = 12f
        val padT = 16f
        val padB = 32f
        val plotW = w - padL - padR
        val plotH = h - padT - padB
        val maxB = points.maxOf { it.second }.coerceAtLeast(1)
        val minB = points.minOf { it.second }.coerceAtMost(0)
        val range = (maxB - minB).coerceAtLeast(1)
        fun xOf(i: Int) = padL + if (points.size == 1) plotW / 2 else plotW * i / (points.size - 1)
        fun yOf(b: Int) = padT + plotH - ((b - minB).toFloat() / range) * plotH

        // 零线
        val zeroY = yOf(0)
        drawLine(gridColor, Offset(padL, zeroY), Offset(w - padR, zeroY), strokeWidth = 1f)

        // 折线
        val path = Path()
        points.forEachIndexed { i, (_, b) ->
            val x = xOf(i); val y = yOf(b)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(width = 3f))

        // 点 + 日期标签（稀疏显示，避免挤）
        val labelEvery = (points.size / 6).coerceAtLeast(1)
        points.forEachIndexed { i, (date, b) ->
            val x = xOf(i); val y = yOf(b)
            drawCircle(dotColor, radius = 5f, center = Offset(x, y))
            if (i % labelEvery == 0 || i == points.lastIndex) {
                drawLine(gridColor, Offset(x, h - padB), Offset(x, h - padB + 4f), strokeWidth = 1f)
                // 文字绘制需要 TextMeasurer，这里用 Canvas 之外的简化：仅画刻度线，日期在下方 Text 行补
            }
        }
    }
    // 日期范围一行（Canvas 内 drawText 需要 measurer，移到正文更稳）
    Text(
        text = points.first().first.format(dateFmt) + " — " + points.last().first.format(dateFmt),
        style = MaterialTheme.typography.labelSmall,
        color = labelColor,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )
}
