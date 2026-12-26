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

package com.meapet.mobile.widget

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dehaze
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meapet.mobile.R
import com.meapet.mobile.weather.WeatherIconKind
import com.meapet.mobile.weather.weatherIconOf
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 主界面内嵌小组件的渲染层。
 *
 * **坐标空间**：与 [com.meapet.mobile.live2d.PetPlacement] 同族——存屏幕比例，
 * 画的时候现乘。这层铺满整屏、自己不做布局协商，每个组件按 (x,y) 中心绝对定位；
 * 调位界面里的命中包围盒用同一份公式（中心 × 变体基础尺寸 × scale）现算，
 * 不向布局系统要坐标——那会成为第二个真值。
 *
 * **层级**：调用方把它放在白区层**之前**（z 序在下），档2 的白区与渐变
 * 自然盖住组件——「与 Live2D 同处理」（人 2026-11-08 裁）在渲染侧就是这一句话。
 *
 * **外观**（widget-appearance-tuning，每组件各一份）：字号/文字颜色/背景透明度/长宽比随
 * 每条 `WidgetPlacement` 存，渲染时解析成 [WidgetAppearanceSpec] 经 [LocalWidgetAppearance] 下发。
 * 未选哨兵（字号 0 / 颜色 0 / 透明度 -1f）展开成落地前的默认值，老用户外观逐字节不变。
 */

/**
 * 一条组件实例的**已解析**外观（渲染真值，哨兵已展开）。
 *
 * - [fontSp]：0 表示「跟随类目原设计字号」，非 0 是用户选的字号档（覆盖）。
 *   备忘的哨兵 0 在 [WidgetPlacement.customTextSpec] 解析成 14sp，与这里口径一致。
 * - [textColor]：null = 跟随主题 `onSurface`；非 null 是用户选的 ARGB 颜色。
 * - [backgroundAlpha]：已解析的背景透明度（0..1，默认 0.82；0 = 全透明）。
 */
data class WidgetAppearanceSpec(
    val fontSp: Int,
    val textColor: Color?,
    val backgroundAlpha: Float,
)

/** 无外观覆盖（货架预览/调位预览用；保持落地前的默认观感）。 */
private val DefaultAppearance = WidgetAppearanceSpec(0, null, WidgetCatalog.DEFAULT_BACKGROUND_ALPHA)

/** 各组件自己的外观经它下发，内部 Content 不必逐个加参数。 */
private val LocalWidgetAppearance = staticCompositionLocalOf { DefaultAppearance }

/** 该实例的外观规格：哨兵展开，颜色 ARGB→Color。 */
private fun WidgetPlacement.appearanceSpec(): WidgetAppearanceSpec = WidgetAppearanceSpec(
    fontSp = fontSizeSp,
    textColor = if (textColorArgb == 0) null else Color(textColorArgb),
    backgroundAlpha = WidgetCatalog.resolvedBackgroundAlpha(backgroundAlpha),
)

/**
 * 基础 sp（类目设计字号）经用户档位覆盖：0=保持基础，非 0=用用户档。
 *
 * 这样备忘的 14sp 默认与「字号脱离 scale」口径不变，其余类目也只在用户显式选了字号时才变——
 * 一条公式覆盖所有类目，不给每个 Text 另造开关。
 */
@Composable
private fun Int.widgetFont(): TextUnit {
    val override = LocalWidgetAppearance.current.fontSp
    return if (override == 0) this.sp else override.sp
}

@Composable
private fun widgetTextColor(): Color =
    LocalWidgetAppearance.current.textColor ?: MaterialTheme.colorScheme.onSurface

@Composable
fun WidgetLayer(
    placements: List<WidgetPlacement>,
    firstChatDate: Long,
    modifier: Modifier = Modifier,
    showFrames: Boolean = false,
    heldKey: String? = null,
    regionLabel: String? = null,
    weather: com.meapet.mobile.weather.WeatherSnapshot? = null,
    /** 记事本待办落日集合（calendar-notes-linkage）：月格日历在对应日期数字下标黄字「待办」；null=无记事本入口、不显示标贴。 */
    todoDays: Set<LocalDate>? = null,
    /** 游戏瓦片点按回调，参数=变体 style 名（与 GameType lowercase 名对应）；null=不响应点击。 */
    onGameClick: ((String) -> Unit)? = null,
    /** 入口组件点按回调（menu-to-widget-entry），参数=类目 id（diary/notes/affection）；null=不响应。 */
    onWidgetOpen: ((String) -> Unit)? = null,
    /**
     * 播放态快照（music-player 最小组件）：null=不消费（货架/调位预览）。
     * 与音乐页下区同源——都投影 `MusicPlayback.state` 那一份，组件不另持状态。
     */
    musicState: com.meapet.mobile.music.MusicPlaybackState? = null,
    /** 音乐组件点按＝播放/暂停（人裁 2026-12-21 13:42:59）；null=不响应（调位态、预览）。 */
    onMusicToggle: (() -> Unit)? = null,
    /**
     * 月格日历日期点按回调（widget-calendar-todo-popup）：参数=点中的日期，原地弹待办区（不跳页）。
     * null=不响应（调位模式、或无记事本入口）——与 onWidgetOpen 同一让位口径。
     * 无默认值：漏传编译不过，杜绝「点了没反应」那类断链。
     */
    onDateClick: ((LocalDate) -> Unit)?,
) {
    if (placements.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        val fontScale = density.fontScale
        for (p in placements) {
            val variant = WidgetCatalog.variant(p.id, p.style) ?: continue
            // 基础尺寸走 baseSizeDp：custom_text 选了长宽比就是重排后的那对，
            // 其余类目原样返回变体默认。这条与 boundsPx/hitWidget 是同一份真值。
            val (baseWDp, baseHDp) = p.baseSizeDp(variant)
            // 备忘的字只由 chip 定（人裁 2026-12-06「字号脱离 scale」）：
            // 它不走 graphicsLayer——那条把整层连字一起乘，同一个 chip 字号在不同备忘上
            // 能差 3.3 倍（scale 轨 0.6..2.0），就是「字的显示大小非恒定」。
            // 改成把 scale 乘进 dp 盒子：框随捏合变、字不变、行数按缩放后的盒现算。
            // 其余类目维持 graphicsLayer 等比缩放（它们的字号是设计常量，跟着放大才是原语义）。
            val isCustomText = p.id == WidgetCatalog.CUSTOM_TEXT
            val boxWDp = if (isCustomText) baseWDp * p.scale else baseWDp
            val boxHDp = if (isCustomText) baseHDp * p.scale else baseHDp
            val boxW = with(density) { boxWDp.dp.roundToPx() }
            val boxH = with(density) { boxHDp.dp.roundToPx() }
            val cx = (p.x * screenW).toInt()
            val cy = (p.y * screenH).toInt()
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    // 偏移用的是实际盒尺寸：与 boundsPx（base×density×scale）同一份真值，
                    // 谁也不许另算一次（步一 T 字浮层那条教训）。
                    .offset { IntOffset(cx - boxW / 2, cy - boxH / 2) }
                    .size(width = boxWDp.dp, height = boxHDp.dp)
                    .then(
                        if (isCustomText) Modifier
                        else Modifier.graphicsLayer {
                            scaleX = p.scale
                            scaleY = p.scale
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                        }
                    )
            ) {
                WidgetContent(
                    p.id,
                    p.style,
                    firstChatDate,
                    held = showFrames && heldKey == p.key,
                    regionLabel = regionLabel,
                    weather = weather,
                    todoDays = todoDays,
                    // widget-appearance-tuning：每组件外观下发；调位态也显示真实外观（只是点击让位），
                    // 只有货架预览（不传 appearance，走默认值）才是默认外观。
                    appearance = p.appearanceSpec(),
                    // 备忘规格整份转交（见 CustomTextSpec）；其余类目不消费。
                    customText = if (isCustomText) p.customTextSpec(variant, fontScale) else null,
                    // 调位模式下点击让位给调位手势：
                    onGameClick = if (showFrames) null else onGameClick,
                    onWidgetOpen = if (showFrames) null else onWidgetOpen,
                    onDateClick = if (showFrames) null else onDateClick,
                    musicState = musicState,
                    onMusicToggle = if (showFrames) null else onMusicToggle,
                )
            }
        }
    }
}

/** 组件形态唯一真值：画布与抽屉共用（人 2026-11-08 裁：抽屉里原形态展示，全程形态不变）。 */
@Composable
fun WidgetContent(
    id: String,
    style: String,
    firstChatDate: Long,
    held: Boolean,
    regionLabel: String? = null,
    weather: com.meapet.mobile.weather.WeatherSnapshot? = null,
    todoDays: Set<LocalDate>? = null,
    /** 该实例外观（widget-appearance-tuning）；默认=落地前观感，货架/调位预览不传。 */
    appearance: WidgetAppearanceSpec = DefaultAppearance,
    /**
     * 备忘的渲染规格（custom_text 专用，**无默认值**）。
     *
     * 不给默认值是故意的：字号与行数当初分两个参数传，画布那处漏传了字号，
     * 值好好存在表里、渲染层根本没收到（人测「字号选择后保存没有效果」）。
     * 合成一份且不带默认，漏传编译不过。非备忘类目传 null。
     */
    customText: CustomTextSpec?,
    onGameClick: ((String) -> Unit)? = null,
    onWidgetOpen: ((String) -> Unit)? = null,
    /** 月格日期点按（widget-calendar-todo-popup）；无默认值，漏传编译不过。调位/预览传 null。 */
    onDateClick: ((LocalDate) -> Unit)?,
    /** 播放态（最小音乐组件）；null=货架/调位预览，按空态画（置灰）。 */
    musicState: com.meapet.mobile.music.MusicPlaybackState? = null,
    /** 音乐组件点按＝播放/暂停；null=不响应。 */
    onMusicToggle: (() -> Unit)? = null,
) {
    val resolved = WidgetCatalog.resolveStyle(id, style)
    CompositionLocalProvider(
        LocalWidgetAppearance provides appearance,
        // 颜色覆盖走 LocalContentColor：Compose 的 Text 默认就取它，故未显式给 color 的正文
        // 全部跟随用户选色；显式给了 color 的（占位灰、黄字待办、onPrimary 反色）保持语义不变。
        LocalContentColor provides (appearance.textColor ?: MaterialTheme.colorScheme.onSurface),
    ) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        // widget-appearance-tuning：底色 alpha 由该实例外观决定（哨兵已展开成 0.82f）。
        color = MaterialTheme.colorScheme.surface.copy(alpha = appearance.backgroundAlpha),
        tonalElevation = 1.dp,
        // 持有反馈=红虚线包围盒，与 Live2D 命中框同款（人 2026-11-08 裁：
        // 灰细框恒亮既像常驻 UI 又易被当成组件的一部分，废）。
        // 描边画在本组件的 Surface 上，外层的盒子尺寸就是它的尺寸——
        // 走 graphicsLayer 的类目由那条把框连字一起放大，备忘则由外层 dp 盒直接放大（scale 已乘进盒），
        // 两条路下描边都与 hitWidget 的包围盒同一形状。
        modifier = if (held) {
            Modifier.drawBehind {
                drawRect(
                    color = HeldOutlineColor,
                    style = Stroke(
                        width = 3.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 9.dp.toPx())),
                    ),
                )
            }
        } else {
            Modifier
        },
    ) {
        when (id) {
            WidgetCatalog.CLOCK -> when (resolved) {
                WidgetCatalog.STYLE_DIGITAL -> ClockContent()
                WidgetCatalog.STYLE_DIGITAL_REGION_WEATHER -> TwoLineClock(
                    bottom = { RegionWeatherLine(regionLabel, weather) },
                )
                WidgetCatalog.STYLE_DIGITAL_TOGETHER -> TwoLineClock(
                    bottom = { TogetherLine(firstChatDate) },
                )
                WidgetCatalog.STYLE_TOGETHER -> TogetherContent(firstChatDate)
                WidgetCatalog.STYLE_DIAL -> DialClockContent(showDate = false, showTogether = false)
                WidgetCatalog.STYLE_DIAL_DATE -> DialClockContent(showDate = true, showTogether = false)
                WidgetCatalog.STYLE_DIAL_TOGETHER -> DialClockContent(showDate = false, showTogether = true, firstChatDate = firstChatDate)
            }
            WidgetCatalog.CALENDAR -> when (resolved) {
                WidgetCatalog.STYLE_MONTH_GRID -> CalendarGridContent(todoDays, onDateClick)
                else -> CalendarDateTextContent()
            }
            WidgetCatalog.LOCATION -> LocationContent(regionLabel)
            WidgetCatalog.WEATHER -> WeatherContent(resolved, weather)
            WidgetCatalog.GAMES -> GameTileContent(resolved, onGameClick)
            WidgetCatalog.DIARY, WidgetCatalog.NOTES, WidgetCatalog.AFFECTION ->
                EntryTileContent(id, onWidgetOpen)
            WidgetCatalog.MUSIC -> MusicTileContent(
                isPlaying = musicState?.isPlaying == true,
                hasCurrent = musicState?.hasCurrent == true,
                onToggle = onMusicToggle,
            )
            // 非空是调用方的构造保证（customText 参数无默认值）：
            // 这里炸比兜一个空规格更诚实——兜住就等于把接线错藏进渲染里。
            WidgetCatalog.CUSTOM_TEXT -> CustomTextContent(requireNotNull(customText) {
                "custom_text 必须带 CustomTextSpec（字号/行数由 WidgetPlacement.customTextSpec 现算）"
            })
        }
    }
    } // CompositionLocalProvider
}

/**
 * 游戏瓦片：「游戏名 ▶」单行，点按进对局页。
 * 点击只在真实界面上生效——调位模式（held）下手势归调位层，瓦片不吃。
 */
@Composable
private fun GameTileContent(style: String, onGameClick: ((String) -> Unit)?) {
    val label = WidgetCatalog.variant(WidgetCatalog.GAMES, style)?.label ?: R.string.widget_game_fallback
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clickable(enabled = onGameClick != null, onClick = { onGameClick?.invoke(style) })
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(label) + " ▶",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * 入口瓦片（menu-to-widget-entry）：日记/记事本/关系从三点菜单移出后的桌宠可摆入口。
 * 点按开对应页；调位模式下 onWidgetOpen=null（让位给调位手势），瓦片不吃点击。
 */
@Composable
private fun EntryTileContent(categoryId: String, onWidgetOpen: ((String) -> Unit)?) {
    // 图标与三点菜单被砍三项时用的同源（ic_menu_diary / ic_menu_memory / ic_menu_affection）——
    // 出口搬到组件上，视觉身份跟着搬（人裁 2026-12-06「用它们原本的图标」）。
    val label: Int
    val icon: Int
    when (categoryId) {
        WidgetCatalog.DIARY -> { label = R.string.common_diary; icon = R.drawable.ic_menu_diary }
        WidgetCatalog.NOTES -> { label = R.string.common_notes; icon = R.drawable.ic_menu_memory }
        WidgetCatalog.AFFECTION -> { label = R.string.menu_affection; icon = R.drawable.ic_menu_affection }
        else -> { label = R.string.widget_game_fallback; icon = R.drawable.ic_menu_more }
    }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clickable(enabled = onWidgetOpen != null, onClick = { onWidgetOpen?.invoke(categoryId) })
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(label),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * 最小音乐组件（music-player，人裁 2026-12-21 13:42:59 ＋ 13:52:43）。
 *
 * 只有摆位（含尺寸/外观，消费 widget-appearance-tuning 产出）＋ 播放/暂停一格：
 * 不含封面、不显示曲目名、点它不进音乐页（进页入口在主界面菜单）。
 *
 * **空态＝置灰不可按**：还没有当前曲目时整格按下去没反应，也不盲播——
 * 置灰的来源是「还没选过歌单/曲目」这一合法前置（同「没导入模型/没启用功能」那类合法灰）。
 * 货架预览与调位态传 musicState=null / onMusicToggle=null，都按这一格画。
 */
@Composable
private fun MusicTileContent(isPlaying: Boolean, hasCurrent: Boolean, onToggle: (() -> Unit)?) {
    val enabled = hasCurrent && onToggle != null
    val tint = if (hasCurrent) LocalContentColor.current
    else LocalContentColor.current.copy(alpha = 0.35f)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(enabled = enabled, onClick = { onToggle?.invoke() }),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
            // 一格两态，无障碍描述就是「播放或暂停」这条（与通知栏那三枚按钮同源文案）
            contentDescription = stringResource(R.string.music_action_play_pause),
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * 自定义文本（widget-variant-expansion，人裁 2026-12-04）。
 *
 * **文本框式**（人裁 2026-12-06「选择 1:2 之后依然是两行——显示设计不适配任意文本」）：
 * 行数由该实例的盒高与字号现算（[WidgetPlacement.customTextMaxLines]），旧的 `maxLines = 2` 废除；
 * **不做 autoSize 缩字**——字号是用户在编辑弹窗里选定的，系统不许擅自缩它，
 * 装不下的部分走 Ellipsis，不谎称文本到此为止。
 * 顶左对齐同文本框：行数自适应后若还居中，一行的备忘会飘在框正中，看着像占位不像内容。
 * 空文本显占位不谎称（同相处行「未落首日」口径）。
 */
@Composable
private fun CustomTextContent(spec: CustomTextSpec) {
    val text = spec.text
    val font = WidgetCatalog.resolvedFontSizeSp(spec.fontSp).sp
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = WidgetCatalog.CUSTOM_TEXT_PADDING_HORIZONTAL_DP.dp,
                vertical = WidgetCatalog.CUSTOM_TEXT_PADDING_VERTICAL_DP.dp,
            ),
        contentAlignment = Alignment.TopStart,
    ) {
        Text(
            text = text.ifBlank { stringResource(R.string.custom_text_placeholder) },
            fontSize = font,
            lineHeight = (font.value * WidgetCatalog.CUSTOM_TEXT_LINE_HEIGHT_FACTOR).sp,
            maxLines = spec.maxLines,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
            color = if (text.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 与 TapZoneOverlayView 命中框同色——"所见即命中"在组件上的延伸。 */
private val HeldOutlineColor = Color(0xCCFF3D00)

/** 分钟一跳的当前时间：数字时钟文本与表盘指针共用这一个心跳。 */
@Composable
private fun rememberNowMinute(): LocalTime {
    var now by remember { mutableStateOf(LocalTime.now(ZoneId.systemDefault())) }
    LaunchedEffect(Unit) {
        while (true) {
            // 睡到下一个整分边界再刷（+1ms 防 now % 60000 == 0 时 delay(0) 空转）——
            // 组件显示精度就是分钟，多醒的每一次都是白耗电
            delay(60_000L - System.currentTimeMillis() % 60_000L + 1)
            now = LocalTime.now(ZoneId.systemDefault())
        }
    }
    return now
}

private val minuteFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun ClockContent() {
    Text(
        text = rememberNowMinute().format(minuteFormatter),
        fontSize = 20.widgetFont(),
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxSize(),
    )
}

/** 两行组合变体（人裁 2026-11-09）：上=时钟，下=指定行。 */
@Composable
private fun TwoLineClock(bottom: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = rememberNowMinute().format(minuteFormatter),
            fontSize = 18.widgetFont(),
            fontWeight = FontWeight.Medium,
        )
        bottom()
    }
}

/** 相处文本：未落首日=占位不谎称（口径见 WidgetModel）；资源解析留在组合现场。 */
@Composable
private fun togetherText(firstChatDate: Long): String =
    togetherDays(firstChatDate.takeIf { it > 0L }, System.currentTimeMillis())
        ?.let { stringResource(R.string.widget_together_days_fmt, it) }
        ?: stringResource(R.string.widget_together_placeholder)

/** 相处一行：未落首日=占位不谎称（口径见 WidgetModel）。
 *  autoSize 缩字：en/ja 文案比 zh 长一倍多，定字号会溢出组件（人测 2026-11-12）。 */
@Composable
private fun TogetherLine(firstChatDate: Long, fontSize: Int = 12) {
    // widget-appearance-tuning：用户选了字号就覆盖设计档；autoSize 只准往小缩（口径不变）。
    val effectiveSp = LocalWidgetAppearance.current.fontSp.takeIf { it != 0 } ?: fontSize
    Text(
        text = togetherText(firstChatDate),
        fontSize = effectiveSp.sp,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = effectiveSp.sp),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun TogetherContent(firstChatDate: Long) {
    Text(
        text = togetherText(firstChatDate),
        fontSize = 16.widgetFont(),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 16.sp),
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxSize(),
    )
}

/** 天气三态文本：未设地区/在途或陈旧/真值——两行变体与独立天气组件共用一份口径。
 *  占位与陈旧态走资源；读数里的 tempC/condition 来自天气 API 的原文（外部内容，不随应用内语言翻）。 */
@Composable
fun weatherDisplayText(snapshot: com.meapet.mobile.weather.WeatherSnapshot?, nowMillis: Long): String {
    val s = snapshot?.takeIf { it.query.isNotBlank() }
        ?: return stringResource(R.string.widget_weather_placeholder)
    val stale = s.reading == null || nowMillis - s.fetchedAtMillis > WEATHER_STALE_MILLIS
    return if (stale) stringResource(R.string.widget_weather_stale) else "${s.reading!!.tempC}° ${s.reading!!.condition}"
}

@Composable
private fun RegionWeatherLine(regionLabel: String?, weather: com.meapet.mobile.weather.WeatherSnapshot?) {
    val region = regionLabel?.takeIf { it.isNotBlank() } ?: stringResource(R.string.widget_location_placeholder)
    Text(
        text = "$region · ${weatherDisplayText(weather, System.currentTimeMillis())}",
        fontSize = 12.widgetFont(),
        maxLines = 1,
    )
}

/** 未设置地区只显示占位符——不乱猜个「北京」装样子（人 2026-11-08 裁：未设置=占位）。 */
@Composable
private fun LocationContent(regionLabel: String?) {
    Text(
        text = regionLabel?.takeIf { it.isNotBlank() } ?: stringResource(R.string.widget_location_placeholder),
        fontSize = 16.widgetFont(),
        maxLines = 1,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxSize(),
    )
}

/**
 * 天气组件的四种形态（widget-variant-expansion）：
 * `default`=温度+现象文字（老摆位，一条不动）；`icon` / `icon_temp` / `icon_temp_condition`
 * 按 weatherCode 出图标（映射见 WeatherIcon.kt）。
 *
 * 占位口径与 [weatherDisplayText] 同源：未设地区、没有读数、读数过 TTL 都走占位——
 * 图标变体同样不拿别处天、不猜个晴天装样子。
 */
@Composable
private fun WeatherContent(style: String, snapshot: com.meapet.mobile.weather.WeatherSnapshot?) {
    if (style == WidgetCatalog.STYLE_DEFAULT) {
        Text(
            text = weatherDisplayText(snapshot, System.currentTimeMillis()),
            fontSize = 16.widgetFont(),
            maxLines = 1,
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .fillMaxSize(),
        )
        return
    }
    val now = System.currentTimeMillis()
    val snap = snapshot?.takeIf { it.query.isNotBlank() }
    val stale = snap == null || snap.reading == null || now - snap.fetchedAtMillis > WEATHER_STALE_MILLIS
    if (stale) {
        // 占位落在图标位上仍是文字：图标只在真知道天是什么的时候才画
        Text(
            text = weatherDisplayText(snapshot, now),
            fontSize = 14.widgetFont(),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .fillMaxSize(),
        )
        return
    }
    val reading = snap!!.reading!!
    val kind = weatherIconOf(reading.weatherCode)
    val temp = "${reading.tempC}°"
    val a11y = "$temp ${reading.condition}"
    when (style) {
        WidgetCatalog.STYLE_ICON -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            WeatherIcon(kind, modifier = Modifier.size(32.dp), contentDescription = a11y)
        }
        WidgetCatalog.STYLE_ICON_TEMP -> Row(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            WeatherIcon(kind, modifier = Modifier.size(26.dp), contentDescription = null)
            Text(
                text = temp,
                fontSize = 20.widgetFont(),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 20.sp),
            )
        }
        else -> Row(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
        ) {
            WeatherIcon(kind, modifier = Modifier.size(26.dp), contentDescription = null)
            Text(
                text = "$temp ${reading.condition}",
                fontSize = 14.widgetFont(),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 14.sp),
            )
        }
    }
}

/**
 * 天气图标：现成 Material Icons 1.7.8（形状逐枚核对过 sources jar 的 pathData）——
 * SUNNY=WbSunny（太阳+光芒）、CLOUDY=Cloud（整朵云，119 Cloudy 与 122 Overcast 共用）、
 * FOG=Dehaze（三横纹，官方这一族图标本就是横纹视障带）、RAIN=WaterDrop（一滴水，
 * Material 里唯一「在下雨」的单形）、SNOW=AcUnit（雪花）、THUNDER=Thunderstorm（云+两道闪电）、
 * UNKNOWN=QuestionMark。唯一的例外是 PARTLY_CLOUDY：1.7.8 没有这一枚（aar 实测 filled 族无此名），
 * 走 painterResource 用用户自绘的 VectorDrawable。
 */
@Composable
private fun WeatherIcon(kind: WeatherIconKind, modifier: Modifier = Modifier, contentDescription: String? = null) {
    if (kind == WeatherIconKind.PARTLY_CLOUDY) {
        Icon(painter = painterResource(R.drawable.ic_weather_partly_cloudy), contentDescription = contentDescription, modifier = modifier)
        return
    }
    Icon(imageVector = materialWeatherIcon(kind), contentDescription = contentDescription, modifier = modifier)
}

private fun materialWeatherIcon(kind: WeatherIconKind): ImageVector = when (kind) {
    WeatherIconKind.SUNNY -> Icons.Filled.WbSunny
    WeatherIconKind.CLOUDY -> Icons.Filled.Cloud
    WeatherIconKind.FOG -> Icons.Filled.Dehaze
    WeatherIconKind.RAIN -> Icons.Filled.WaterDrop
    WeatherIconKind.SNOW -> Icons.Filled.AcUnit
    WeatherIconKind.THUNDER -> Icons.Filled.Thunderstorm
    // UNKNOWN 与 PARTLY_CLOUDY 都到不了这行（后者上面已 return），QuestionMark 作编译器兜底
    else -> Icons.Filled.QuestionMark
}

private const val WEATHER_STALE_MILLIS = 30L * 60_000L

// ── 表盘时钟（人裁 2026-11-09：12 刻度+时分针；日期/相处变体按 r/2 弧交点摆字）──

/**
 * 表盘：Canvas 只画几何（圈/刻度/指针/装饰弧），月日与相处文字用布局叠在交点上——
 * 文字走 Canvas drawText 要自己管字体度量与缩放，布局 Text 随 graphicsLayer 一起缩更诚实。
 *
 * 交点构造（人原话）：圆心 O、半径 r；以 O 为心 r/2 作弧——
 * 日期变体交 3-9 连线于 A(左)/B(右)，A 显月、B 显日，正方形框装饰；
 * 相处变体交 O→6 点连线于正下方 r/2 处，显「相处 N 天」。
 */
@Composable
private fun DialClockContent(showDate: Boolean, showTogether: Boolean, firstChatDate: Long = 0L) {
    val now = rememberNowMinute()
    val (hourDeg, minuteDeg) = remember(now) { dialHandAngles(now) }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val faint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    // 内容半径（dp）：88dp 基础尺寸留 8dp 边距 → r=36dp；交点在 r/2=18dp 处
    val radiusDp = 36f
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(88.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension / 2f - 8.dp.toPx()
            drawCircle(color = faint, center = c, radius = r, style = Stroke(width = 2.dp.toPx()))
            // 装饰弧：r/2 整圈淡线——人给的构造线，交点即字位
            if (showDate || showTogether) {
                drawCircle(color = faint.copy(alpha = 0.25f), center = c, radius = r / 2f, style = Stroke(width = 1.dp.toPx()))
            }
            for (i in 0 until 12) {
                val a = Math.toRadians(i * 30.0)
                val outer = Offset(c.x + r * 0.98f * kotlin.math.sin(a).toFloat(), c.y - r * 0.98f * kotlin.math.cos(a).toFloat())
                val inner = Offset(c.x + r * 0.86f * kotlin.math.sin(a).toFloat(), c.y - r * 0.86f * kotlin.math.cos(a).toFloat())
                drawLine(onSurface, inner, outer, strokeWidth = 2.dp.toPx())
            }
            fun hand(deg: Float, len: Float, width: Float) {
                val a = Math.toRadians(deg.toDouble())
                drawLine(
                    color = onSurface,
                    start = c,
                    end = Offset(c.x + len * kotlin.math.sin(a).toFloat(), c.y - len * kotlin.math.cos(a).toFloat()),
                    strokeWidth = width,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
            hand(hourDeg, r * 0.55f, 4.dp.toPx())
            hand(minuteDeg, r * 0.82f, 2.5.dp.toPx())
            drawCircle(onSurface, radius = 2.5.dp.toPx(), center = c)
        }
        if (showDate) {
            val today = LocalDate.now(ZoneId.systemDefault())
            SquareDateCell(text = today.monthValue.toString(), modifier = Modifier.offset(x = (-radiusDp / 2).dp))
            SquareDateCell(text = today.dayOfMonth.toString(), modifier = Modifier.offset(x = (radiusDp / 2).dp))
        }
        if (showTogether) {
            Text(
                text = togetherText(firstChatDate),
                fontSize = 9.widgetFont(),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = 9.sp),
                modifier = Modifier.offset(y = (radiusDp / 2).dp),
            )
        }
    }
}

/** 月/日正方形框装饰字位（人裁：月日都用正方形框）。方框 18dp 容下 9sp 文本（行高显式 12sp）——
 *  与日历表同病同修：size 强约束小于文本行高的盒会裁字下缘（人测 2026-11-09）。 */
@Composable
private fun SquareDateCell(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(18.dp)
            .border(1.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), RoundedCornerShape(3.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 9.widgetFont(),
            lineHeight = 12.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

// ── 日历（人裁 2026-11-09：x月x日 与当月表；标今日、周一起始）──

@Composable
private fun CalendarDateTextContent() {
    // 日期格式随 UI 语种（i18n L4-E，#177）：三语各一种形状，不跟 JVM 默认 locale 漂
    val pattern = stringResource(R.string.widget_calendar_date_pattern)
    val formatter = remember(pattern) { DateTimeFormatter.ofPattern(pattern, Locale.CHINA) }
    Text(
        text = LocalDate.now(ZoneId.systemDefault()).format(formatter),
        fontSize = 18.widgetFont(),
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxSize(),
    )
}

/** 待办标贴色（calendar-notes-linkage）：与 NotesPage.kt:387 黄字 0xFFFF9800 同色。 */
private val TodoMarkColor = Color(0xFFFF9800)

@Composable
private fun CalendarGridContent(todoDays: Set<LocalDate>?, onDateClick: ((LocalDate) -> Unit)?) {
    rememberNowMinute() // 借分钟心跳跨日翻新（日历只按日变化，分钟粒度足够）
    val today = LocalDate.now(ZoneId.systemDefault())
    val weeks = remember(today) { monthGrid(YearMonth.from(today), today) }
    val weekdays = stringArrayResource(R.array.widget_weekdays)
    val highlight = MaterialTheme.colorScheme.primary
    // 人测 2026-11-09 裁字修复：格高 18dp > 文本行高（8–9sp 含字体内边距 ≈13–15dp），
    // 且不再用 size() 覆盖 weight 的等分宽——Text 被强约束进行高小于的盒里会裁掉下缘。
    Column(
        modifier = Modifier
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .fillMaxSize(),
    ) {
        Row(Modifier.fillMaxWidth()) {
            for (w in weekdays) {
                Text(
                    text = w,
                    fontSize = 8.widgetFont(),
                    lineHeight = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        for (week in weeks) {
            Row(Modifier.fillMaxWidth()) {
                for (day in week) {
                    val isToday = day != null && day == today
                    // calendar-notes-linkage：noteStore 口径与 NotesPage.kt:215 一致（remindAt 落日、含已完成）。
                    val hasTodo = day != null && todoDays?.contains(day) == true
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(18.dp)
                            // widget-calendar-todo-popup：任何日期都点得（含无待办），点击原地弹待办区；
                            // 补位空格（day=null）与调位态（onDateClick=null）不响应。
                            .then(if (day != null && onDateClick != null) Modifier.clickable { onDateClick(day) } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isToday) {
                            Box(
                                modifier = Modifier.size(16.dp).background(
                                    highlight.copy(alpha = 0.85f),
                                    RoundedCornerShape(4.dp), // 人裁 2026-12-06：今日格底色圆→圆角方形
                                ),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (hasTodo) {
                                    // 今日格彩底上「待办」用 onPrimary（同 NotesPage 彩底换色先例）。
                                    // 收紧两行行高（数字 8sp+待办 6sp=14sp < 16dp 底）以缩小间距，
                                    // 仍留余量不裁字下缘（2026-11-09 教训）。
                                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center) {
                                        Text(day!!.dayOfMonth.toString(), fontSize = 7.widgetFont(), lineHeight = 8.sp,
                                            maxLines = 1, color = MaterialTheme.colorScheme.onPrimary, textAlign = TextAlign.Center)
                                        Text("待办", fontSize = 6.widgetFont(), lineHeight = 6.sp,
                                            color = MaterialTheme.colorScheme.onPrimary, textAlign = TextAlign.Center,
                                            overflow = TextOverflow.Visible, // 取消裁剪：字形超出 lineHeight 盒也不裁下缘
                                            modifier = Modifier.offset(y = (-2).dp)) // 上移紧贴数字，压缩两行视觉空隙
                                    }
                                } else {
                                    Text(
                                        text = day!!.dayOfMonth.toString(),
                                        fontSize = 8.widgetFont(),
                                        lineHeight = 10.sp,
                                        maxLines = 1,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        } else if (day != null) {
                            if (hasTodo) {
                                // 收紧两行行高（8sp+6sp=14sp < 18dp 格高）缩小间距；无待办分支保持原样（逐字节一致）。
                                Column(horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center) {
                                    Text(day.dayOfMonth.toString(), fontSize = 8.widgetFont(), lineHeight = 8.sp,
                                        maxLines = 1, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
                                    Text("待办", fontSize = 6.widgetFont(), lineHeight = 6.sp,
                                        color = TodoMarkColor, textAlign = TextAlign.Center,
                                        overflow = TextOverflow.Visible, // 取消裁剪：字形超出 lineHeight 盒也不裁下缘
                                        modifier = Modifier.offset(y = (-2).dp)) // 上移紧贴数字，压缩两行视觉空隙
                                }
                            } else {
                                Text(
                                    text = day.dayOfMonth.toString(),
                                    fontSize = 8.widgetFont(),
                                    lineHeight = 10.sp,
                                    maxLines = 1,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
