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

import androidx.annotation.StringRes
import com.meapet.mobile.R
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 主界面内嵌小组件的摆位记录。
 *
 * x/y 是**屏幕比例的绝对中心**（0..1），不是偏移——组件没有"默认位"可参照，
 * 存中心比存增量诚实；量纲与 [com.meapet.mobile.live2d.PetPlacement] 同源：
 * 换分辨率与换机之后同一个值仍成立。scale 是基础尺寸的倍数。
 *
 * style 是**变体样式**（人裁 2026-11-09：同类目可摆多个不同样式，同 (id,style) 唯一）。
 * 空串 [WidgetCatalog.STYLE_UNSPECIFIED] 只是旧 JSON 解码瞬间的哨兵——表进内存前必经
 * [WidgetCatalog.sanitize] 归成真实样式，所以 [key] 永远建立在已解析样式上。
 * id 与 style 的词表都禁含 `:`（key 的分隔符），新增条目时守住这条。
 */
@Serializable
data class WidgetPlacement(
    val id: String,
    val x: Float,
    val y: Float,
    val scale: Float,
    val style: String = WidgetCatalog.STYLE_UNSPECIFIED,
    /**
     * 实例后缀（custom_text 多条并存，人裁 2026-12-04）。
     *
     * 只有 `custom_text` 用得上：它是同类目唯一允许多实例的类目（每条备忘各占一个位置），
     * 而 key 的 "id:style" 形态按构造只能容一条。其余类目 uid 恒空串，key 逐字节不变——
     * 所以 [key]/去重/命中这些走 key 的机制不需要按类目分支。
     * 默认空串是旧 JSON 的解码形态：升级前的摆位表没这个字段，解出来就是空，不产生任何差异。
     * 词表禁含 `:`（key 的分隔符）——[WidgetCatalog.sanitize] 会把带分隔符的值判脏丢弃。
     */
    val uid: String = "",
    /** 自定义文本内容（custom_text 专用，随摆位表一并持久化；其余类目恒空）。 */
    val text: String = "",
    /**
     * 字号（sp，custom_text 专用，人裁 2026-12-06「固定大小会导致超出和过大」）。
     * **0 是「未选」哨兵**（旧 JSON 的解码形态）= [WidgetCatalog.CUSTOM_TEXT_DEFAULT_FONT_SP]；
     * 非 0 时它是渲染字号的**上界**，autoSize 只准往小缩、不许往大撑。其余类目恒 0。
     */
    val fontSizeSp: Int = 0,
    /**
     * 长宽比（宽/高）。**0 同样是「未选」哨兵** = 变体默认比例（老摆位形状不变）；
     * 非 0 时按**面积守恒**重排边长（见 [baseSizeDp]）。【widget-appearance-tuning：泛化为通用外观，
     * 只有类目声明 supportsAppearance 才保留，否则 by sanitize 归零。】
     */
    val boxRatio: Float = 0f,
    /**
     * 文字颜色 ARGB（widget-appearance-tuning，每组件各一份）。
     * **0 是「未选」哨兵** = 跟随 `MaterialTheme.colorScheme.onSurface`（老外观逐字节不变）；
     * 非 0 为 `androidx.compose.ui.graphics.Color.toArgb()` 的值，渲染处还原。
     * 只有类目声明 supportsAppearance 才保留，否则 sanitize 归零。
     */
    val textColorArgb: Int = 0,
    /**
     * 背景透明度（widget-appearance-tuning，每组件各一份，合法轨 0..1）。
     * **[WidgetCatalog.UNSET_BACKGROUND_ALPHA](-1f) 是「未选」哨兵** = 原写死的 0.82f（老外观逐字节不变）；
     * 非哨兵由 [WidgetCatalog.clampBackgroundAlphaStored] 夹轨，0f 是合法的「全透明」档（人裁 2026-12-08）。
     * 只有类目声明 supportsAppearance 才保留，否则 sanitize 归哨兵。
     *
     * 键名随 0f 归真档这件事换轨（[WidgetCatalog.UNSET_BACKGROUND_ALPHA] 的注释说清了为什么不能沿用旧键）。
     */
    @SerialName("backgroundOpacity")
    val backgroundAlpha: Float = WidgetCatalog.UNSET_BACKGROUND_ALPHA,
) {
    /**
     * 实例唯一键：命中/持有/去重全走它，不再走裸 id。
     *
     * 无 uid 时就是 "id:style"（与 custom_text 落地前逐字节一致）；有 uid 时追加第三段。
     * 反过来 [WidgetCatalog.variantByKey] 按前缀认变体，所以 key 永远是变体键的前缀扩展。
     */
    val key: String get() = if (uid.isEmpty()) "$id:$style" else "$id:$style:$uid"

    /** 去重键：与 [key] 同一条口径（同类不同样式互不挡，同一样式且同 uid 才算同一条）。 */
    internal val dedupeKey: Triple<String, String, String> get() = Triple(id, style, uid)
}

/**
 * 组件目录：类目 → 变体两级（人裁 2026-11-09「小组件变体与小组件抽屉改革」）。
 *
 * 基础尺寸是**摆位包围盒的尺子**——调位界面长按命中就按它乘 scale 现算，不查布局；
 * 同一份公式喂绘制（WidgetLayer）与命中（hitWidget），谁也不许另算一次。
 */
object WidgetCatalog {
    const val CLOCK = "clock"
    const val TOGETHER = "together" // 仅旧表迁移输入；迁移后并入 CLOCK 的 STYLE_TOGETHER 样式
    const val LOCATION = "location"
    const val WEATHER = "weather"
    const val CALENDAR = "calendar"
    const val GAMES = "games"
    // 菜单出口迁移（menu-to-widget-entry）：日记/记事本/关系从三点菜单移出，改为桌宠可摆组件入口。
    const val DIARY = "diary"
    const val NOTES = "notes"
    const val AFFECTION = "affection"
    /** 最小音乐组件（music-player，人裁 2026-12-21 13:42:59）：只摆位 + 播放/暂停，无封面、不进页。 */
    const val MUSIC = "music"
    /** 自定义文本（多条并存，人裁 2026-12-04）：同类目唯一允许多实例的类目。 */
    const val CUSTOM_TEXT = "custom_text"

    /** 旧 JSON 缺 style 字段的哨兵值——sanitize 后不会再出现。 */
    const val STYLE_UNSPECIFIED = ""

    const val STYLE_DIGITAL = "digital"
    const val STYLE_DIGITAL_REGION_WEATHER = "digital_region_weather"
    const val STYLE_DIGITAL_TOGETHER = "digital_together"
    const val STYLE_TOGETHER = "together"
    const val STYLE_DIAL = "dial"
    const val STYLE_DIAL_DATE = "dial_date"
    const val STYLE_DIAL_TOGETHER = "dial_together"
    const val STYLE_DATE_TEXT = "date_text"
    const val STYLE_MONTH_GRID = "month_grid"
    const val STYLE_DEFAULT = "default"
    // 天气图标三形态（widget-variant-expansion，人裁 2026-12-04）：图标只认 weatherCode，
    // 文字变体（STYLE_DEFAULT）仍是类目默认——老摆位一条不动。
    const val STYLE_ICON = "icon"
    const val STYLE_ICON_TEMP = "icon_temp"
    const val STYLE_ICON_TEMP_CONDITION = "icon_temp_condition"

    data class Variant(
        val id: String,
        val style: String,
        // 标签只活在前端显示（摆位表只存 id/style/x/y/scale），存资源 id 让文案随系统语言走。
        @StringRes val label: Int,
        val baseWidthDp: Float,
        val baseHeightDp: Float,
    ) {
        val key: String get() = "$id:$style"
    }

    /**
     * 组件类目（widget-appearance-tuning）：外观分两族、声明在类目自身，而不是 sanitize 里逐个判 id——
     * 这是把「备忘专用」泛化成通用能力的关键：新类目要么显式声明吃、要么默认不吃，
     * 不再每加一个类目就改一次 sanitize 门。默认 false（未知/将来类目不动外观，守旧表字节）。
     *
     * - [supportsAppearance] = 吃**文字颜色 / 背景透明度**：全类目（九类目全开）。
     * - [supportsTextTuning] = 吃**字号 / 长宽比**：**只 custom_text**（人裁 2026-12-08）——
     *   字号的目的是字的大小，靠摆位缩放即可达到（备忘字号已脱钩 scale 才需要独立档）；
     *   长宽比应由内容决定（如天气），人手改容易超出盒子。
     */
    data class Category(
        val id: String,
        @StringRes val label: Int,
        val defaultStyle: String,
        val variants: List<Variant>,
        val supportsAppearance: Boolean = false,
        val supportsTextTuning: Boolean = false,
    )

    /** 行序即货架序（人裁：时钟/日历/天气/小游戏/地点）；games 在 mini-games 落地前是空类目。 */
    val CATEGORIES = listOf(
        Category(
            CLOCK, R.string.widget_cat_clock, STYLE_DIGITAL, listOf(
                Variant(CLOCK, STYLE_DIGITAL, R.string.widget_v_clock_digital, 96f, 44f),
                Variant(CLOCK, STYLE_DIGITAL_REGION_WEATHER, R.string.widget_v_clock_digital_region_weather, 140f, 60f),
                Variant(CLOCK, STYLE_DIGITAL_TOGETHER, R.string.widget_v_clock_digital_together, 120f, 60f),
                Variant(CLOCK, STYLE_TOGETHER, R.string.widget_v_clock_together, 120f, 44f),
                Variant(CLOCK, STYLE_DIAL, R.string.widget_v_clock_dial, 88f, 88f),
                Variant(CLOCK, STYLE_DIAL_DATE, R.string.widget_v_clock_dial_date, 88f, 88f),
                Variant(CLOCK, STYLE_DIAL_TOGETHER, R.string.widget_v_clock_dial_together, 88f, 88f),
            ),
            supportsAppearance = true,
        ),
        Category(
            CALENDAR, R.string.widget_cat_calendar, STYLE_DATE_TEXT, listOf(
                Variant(CALENDAR, STYLE_DATE_TEXT, R.string.widget_v_calendar_date_text, 110f, 44f),
                Variant(CALENDAR, STYLE_MONTH_GRID, R.string.widget_v_calendar_month_grid, 150f, 144f),
            ),
            supportsAppearance = true,
        ),
        // 天气：文字变体（默认，老摆位不动）+ 图标三形态（widget-variant-expansion）。
        Category(
            WEATHER, R.string.widget_cat_weather, STYLE_DEFAULT, listOf(
                Variant(WEATHER, STYLE_DEFAULT, R.string.widget_cat_weather, 120f, 40f),
                Variant(WEATHER, STYLE_ICON, R.string.widget_v_weather_icon, 48f, 48f),
                Variant(WEATHER, STYLE_ICON_TEMP, R.string.widget_v_weather_icon_temp, 96f, 48f),
                Variant(WEATHER, STYLE_ICON_TEMP_CONDITION, R.string.widget_v_weather_icon_temp_condition, 150f, 48f),
            ),
            supportsAppearance = true,
        ),
        // style 名与 game.GameType 小写一一对应（点按进对局的映射就靠这条）。
        Category(
            GAMES, R.string.widget_cat_games, "gomoku", listOf(
                Variant(GAMES, "gomoku", R.string.widget_v_games_gomoku, 110f, 44f),
                Variant(GAMES, "xiangqi", R.string.widget_v_games_xiangqi, 110f, 44f),
                Variant(GAMES, "ludo", R.string.widget_v_games_ludo, 110f, 44f),
                Variant(GAMES, "go", R.string.widget_v_games_go, 110f, 44f),
                Variant(GAMES, "chess", R.string.widget_v_games_chess, 110f, 44f),
            ),
            supportsAppearance = true,
        ),
        Category(LOCATION, R.string.widget_cat_location, STYLE_DEFAULT, listOf(Variant(LOCATION, STYLE_DEFAULT, R.string.widget_cat_location, 120f, 40f)), supportsAppearance = true),
        // 三个入口组件（menu-to-widget-entry）：每类目一个默认变体，点按开对应页。
        Category(DIARY, R.string.common_diary, STYLE_DEFAULT, listOf(Variant(DIARY, STYLE_DEFAULT, R.string.widget_v_diary, 96f, 44f)), supportsAppearance = true),
        Category(NOTES, R.string.common_notes, STYLE_DEFAULT, listOf(Variant(NOTES, STYLE_DEFAULT, R.string.widget_v_notes, 96f, 44f)), supportsAppearance = true),
        Category(AFFECTION, R.string.menu_affection, STYLE_DEFAULT, listOf(Variant(AFFECTION, STYLE_DEFAULT, R.string.widget_v_affection, 96f, 44f)), supportsAppearance = true),
        // 最小音乐组件（人裁 2026-12-21）：单变体 48×48；上一轮「非管理操作全在小组件」已撤销，
        // 切歌单/曲库/进度/音量都在音乐页完成，这里只剩播放/暂停一格。
        Category(MUSIC, R.string.widget_cat_music, STYLE_DEFAULT, listOf(Variant(MUSIC, STYLE_DEFAULT, R.string.widget_v_music, 48f, 48f)), supportsAppearance = true),
        // 自定义文本（widget-variant-expansion）：类目只有默认变体，多条靠 uid 区分实例。
        // 两族外观全吃（人裁 2026-12-06 字号四档/比例五档 + 2026-12-08 收紧后仍保文本族）。
        Category(CUSTOM_TEXT, R.string.widget_cat_custom_text, STYLE_DEFAULT, listOf(Variant(CUSTOM_TEXT, STYLE_DEFAULT, R.string.widget_v_custom_text, 140f, 60f)), supportsAppearance = true, supportsTextTuning = true),
    )

    val VARIANTS: List<Variant> = CATEGORIES.flatMap { it.variants }

    fun category(id: String): Category? = CATEGORIES.firstOrNull { it.id == id }

    fun variant(id: String, style: String): Variant? =
        category(id)?.variants?.firstOrNull { it.style == style }

    fun variantByKey(key: String): Variant? = VARIANTS.firstOrNull { it.key == key }

    fun defaultStyleOf(id: String): String? = category(id)?.defaultStyle

    /** unspecified 或未知样式 → 类目默认；类目不存在 → 原样返回（由 sanitize 丢弃）。 */
    fun resolveStyle(id: String, style: String): String =
        if (variant(id, style) != null) style else defaultStyleOf(id) ?: style

    /** 位置轨：中心必须在屏内。脏值（读盘、备份恢复）一律夹回来。 */
    fun clampPos(v: Float): Float = v.coerceIn(0f, 1f)

    /** 缩放轨：0.6 以下字糊到没法读，2.0 以上一块屏塞不下两个组件。 */
    const val MIN_SCALE = 0.6f
    const val MAX_SCALE = 2.0f
    fun clampScale(v: Float): Float = v.coerceIn(MIN_SCALE, MAX_SCALE)

    // ── custom_text 个性化轨（人裁 2026-12-06「固定大小会导致超出和过大，编辑弹窗加字号与长宽比」）──
    /** 未选字号的哨兵 [fontSizeSp]=0 解析成的默认字号（与落地前的 14sp 口径逐字节一致）。 */
    const val CUSTOM_TEXT_DEFAULT_FONT_SP = 14
    const val CUSTOM_TEXT_MIN_FONT_SP = 8
    const val CUSTOM_TEXT_MAX_FONT_SP = 40
    /** 未选比例的哨兵 [boxRatio]=0 → 变体默认形状；非 0 时夹在这段内（0.5:1 到 4:1）。 */
    const val CUSTOM_TEXT_MIN_RATIO = 0.5f
    const val CUSTOM_TEXT_MAX_RATIO = 4f
    /** 编辑弹窗的字号档（人裁四档 chip）：14 即默认档。 */
    val CUSTOM_TEXT_FONT_PRESETS_SP = listOf(10, 14, 22, 32)
    /**
     * 编辑弹窗的比例档（0=自动即变体默认形状）与各自的文案资源。
     * 值与标签同表登记：UI 不许另列一份字面量，否则档位一改标签就静默错位。
     */
    val CUSTOM_TEXT_RATIO_PRESETS: List<Pair<Float, Int>> = listOf(
        0f to R.string.custom_text_edit_ratio_auto,
        0.5f to R.string.custom_text_edit_ratio_1_2,
        1f to R.string.custom_text_edit_ratio_1_1,
        2f to R.string.custom_text_edit_ratio_2_1,
        3f to R.string.custom_text_edit_ratio_3_1,
    )
    /** 备忘文本的内边距（dp，与 WidgetLayer 的 CustomTextContent 同一份口径）。 */
    const val CUSTOM_TEXT_PADDING_HORIZONTAL_DP = 10f
    const val CUSTOM_TEXT_PADDING_VERTICAL_DP = 6f
    /** 行高对字号的倍率：文本框式行数算的就是它，Compose 侧 lineHeight 取同一个值。 */
    const val CUSTOM_TEXT_LINE_HEIGHT_FACTOR = 1.4f

    /**
     * 消毒字号：**哨兵 0 原样保留**（存储口径），负数当未选也归 0，非零值夹进合法轨。
     *
     * 不在这一步把 0 展开成默认值——那会让「读盘即改写」：往返不再无损
     * （`decode(encode(x)) == x` 这条既有测试钉的就是它），老摆位也无辜被写上一份显式值。
     * 默认值只在渲染处解析（[resolvedFontSizeSp]）。
     */
    fun clampFontSizeStored(v: Int): Int =
        if (v <= 0) 0 else v.coerceIn(CUSTOM_TEXT_MIN_FONT_SP, CUSTOM_TEXT_MAX_FONT_SP)

    /** 渲染字号：哨兵 0 → 默认档；其余即上界（autoSize 只准往小缩）。 */
    fun resolvedFontSizeSp(v: Int): Int =
        if (v <= 0) CUSTOM_TEXT_DEFAULT_FONT_SP else v.coerceIn(CUSTOM_TEXT_MIN_FONT_SP, CUSTOM_TEXT_MAX_FONT_SP)

    /** 消毒比例：0 与负数归「未选」（变体默认形状），非零夹轨。同样是存哨兵、渲染处展开。 */
    fun clampRatioStored(v: Float): Float =
        if (v <= 0f) 0f else v.coerceIn(CUSTOM_TEXT_MIN_RATIO, CUSTOM_TEXT_MAX_RATIO)

    // ── 通用外观轨（widget-appearance-tuning，每组件各一份）──
    /** 默认背景透明度——落地前写死的 0.82f；「未选」哨兵解析成它，老外观逐字节不变。 */
    const val DEFAULT_BACKGROUND_ALPHA = 0.82f
    /** 合法轨下界（人裁 2026-12-08：加「百分之 0」全透明档，露出 Live2D/壁纸）。 */
    const val MIN_BACKGROUND_ALPHA = 0f
    const val MAX_BACKGROUND_ALPHA = 1f
    /**
     * 「未选」哨兵。合法轨是 0..1，负数在存储域里没有语义，所以哨兵取 **-1f 而不是 0f**——
     * 0f 归给「全透明」这个真档（人裁 2026-12-08）。
     *
     * 序列化键随这次语义换轨改 [@SerialName]（见 WidgetPlacement.backgroundAlpha）：
     * 旧键 `backgroundAlpha` 写的 `0.0` 意为「未选」，新域里 0 已是真档、二者不可共存；
     * 该能力尚未发布过（只在验收构建里活过一天），旧键经 `ignoreUnknownKeys` 自然脱落 → 落哨兵 → 老外观不变。
     */
    const val UNSET_BACKGROUND_ALPHA = -1f
    /** 颜色哨兵 0 = 跟随主题；非零为 ARGB 整数（Color.toArgb），无需夹轨——任意 32 位都是合法颜色。 */
    fun clampTextColorStored(v: Int): Int = if (v == 0) 0 else v
    /**
     * 背景透明度存储夹轨：负数一律归「未选」哨兵（脏值与哨兵同族，合法域里没有负数）；
     * 非负夹到 0..1，其中 0f 是合法的「全透明」档。同样是存哨兵、渲染处展开。
     */
    fun clampBackgroundAlphaStored(v: Float): Float =
        if (v < 0f) UNSET_BACKGROUND_ALPHA else v.coerceIn(MIN_BACKGROUND_ALPHA, MAX_BACKGROUND_ALPHA)
    /** 渲染背景透明度：哨兵（负数）→ 0.82f 老外观；0f → 全透明。 */
    fun resolvedBackgroundAlpha(v: Float): Float =
        if (v < 0f) DEFAULT_BACKGROUND_ALPHA else v.coerceIn(MIN_BACKGROUND_ALPHA, MAX_BACKGROUND_ALPHA)

    /**
     * 旧表迁移：裸 id `together` 归入时钟的相处样式；缺 style 的补类目默认。
     * **幂等**——迁移一次后的表再迁一次逐字段不变（setWidgets 每次写都过 sanitize，
     * 不幂等会把好表越写越坏）。
     */
    fun migrate(list: List<WidgetPlacement>): List<WidgetPlacement> = list.map { p ->
        when {
            p.id == TOGETHER -> p.copy(id = CLOCK, style = STYLE_TOGETHER)
            p.style == STYLE_UNSPECIFIED -> p.copy(style = defaultStyleOf(p.id) ?: STYLE_UNSPECIFIED)
            else -> p
        }
    }

    /**
     * 读盘后的整表消毒：先迁移旧表，再未知类目丢弃、uid 脏值丢弃、样式归位、
     * 同实例留第一个、坐标与缩放夹轨。
     *
     * 目录是会长的，旧表里出现不认识 id 的唯一诚实处置是忽略——保留它只会让渲染层
     * 多一个必须记得处理的分支。同类不同样式**不互斥**（人裁 2026-11-09），
     * 同一样式且同 uid 才算同一条（custom_text 多条并存，人裁 2026-12-04）。
     * uid 带 key 分隔符 `:` 时判脏整条丢弃——它会让 key 与 variantByKey 的前缀口径分家，
     * 留着比丢更糟（命中/去重都按 key 走）。
     */
    fun sanitize(list: List<WidgetPlacement>): List<WidgetPlacement> =
        migrate(list)
            .filter { category(it.id) != null && !it.uid.contains(':') }
            .map {
                val multiInstance = it.id == CUSTOM_TEXT
                // widget-appearance-tuning：外观吃不吃由**类目声明**决定，不再是 sanitize 里硬编码 id。
                // 两族各自声明（人裁 2026-12-08）：字号/比例只 custom_text 吃，颜色/透明度全类目吃。
                val supportsAppearance = category(it.id)?.supportsAppearance == true
                val supportsTextTuning = category(it.id)?.supportsTextTuning == true
                it.copy(
                    style = resolveStyle(it.id, it.style),
                    x = clampPos(it.x), y = clampPos(it.y), scale = clampScale(it.scale),
                    // uid/text 只有 custom_text 用得上：其余类目归零，
                    // 「同 (id,style) 只容一条」这条既有不变量就不受 uid 影响。
                    uid = if (multiInstance) it.uid else "",
                    text = if (multiInstance) it.text else "",
                    // 字号/比例走 supportsTextTuning，颜色/透明度走 supportsAppearance；
                    // 不吃的一律归零（未选哨兵）——旧表升级与「没开这个能力」逐字节等价。
                    fontSizeSp = if (supportsTextTuning) clampFontSizeStored(it.fontSizeSp) else 0,
                    boxRatio = if (supportsTextTuning) clampRatioStored(it.boxRatio) else 0f,
                    textColorArgb = if (supportsAppearance) clampTextColorStored(it.textColorArgb) else 0,
                    backgroundAlpha = if (supportsAppearance) clampBackgroundAlphaStored(it.backgroundAlpha) else UNSET_BACKGROUND_ALPHA,
                )
            }
            .distinctBy { it.dedupeKey }
}

/**
 * 组件表的 JSON 编解码。坏串回空表——磁盘上一个不认识的形状不是数据，
 * 是"没有组件"，与其崩在启动路径上不如静默归零（下次添加会写回合法表）。
 */
object WidgetJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(list: List<WidgetPlacement>): String = json.encodeToString(list)

    fun decode(text: String): List<WidgetPlacement> =
        try {
            // sanitize 自带 migrate：读盘与写盘两条路都是「迁移+消毒」后的定点
            WidgetCatalog.sanitize(json.decodeFromString(text))
        } catch (_: Exception) {
            emptyList()
        }
}

/**
 * 像素包围盒：中心 (x·screenW, y·screenH)，尺寸 = 变体基础 dp × density × scale。
 *
 * 这是命中与绘制的**同一份公式**——WidgetLayer 的 offset/size/graphicsLayer 与
 * 调位界面的长按命中都从它出发，谁也不许另算一次（步一 T 字浮层的教训）。
 */
data class WidgetBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom
}

/**
 * 变体基础尺寸经**面积守恒**按所选比例重排（dp，宽 to 高）。
 *
 * 面积守恒是人裁（2026-12-06「比例 chip + 面积守恒」）的落点：换比例只换形状，
 * 不把组件凭空放大或缩小（放大/缩小是捏合 scale 的活，两条轨不互相代偿）。
 * 未选比例（哨兵 0）就是变体默认形状——老摆位逐字节不变。
 */
fun baseSizeDpOf(variant: WidgetCatalog.Variant, boxRatio: Float): Pair<Float, Float> {
    val ratio = WidgetCatalog.clampRatioStored(boxRatio)
    if (ratio <= 0f) return Pair(variant.baseWidthDp, variant.baseHeightDp)
    val h = sqrt(variant.baseWidthDp * variant.baseHeightDp / ratio)
    return Pair(h * ratio, h)
}

/**
 * 该实例的基础尺寸（dp）——见 [baseSizeDpOf]。
 *
 * 命中与绘制**必须共用它**：`boundsPx` 与 `WidgetLayer` 的 size 都从这里取，
 * 谁也不许另算一次（步一 T 字浮层那条教训）。
 */
fun WidgetPlacement.baseSizeDp(variant: WidgetCatalog.Variant): Pair<Float, Float> =
    baseSizeDpOf(variant, boxRatio)

/**
 * 给定变体、字号、比例、摆位缩放与系统字体缩放，能放几行文本。
 *
 * 行数由**该实例实际的盒高减内边距**除以**实际行高**得出：字号越大行越少、框越高行越多。
 *
 * 两个乘数都要进来，因为备忘的字只由 chip 定（人裁 2026-12-06「字号脱离 scale」）：
 * - [scale] 乘在**盒子**上（捏合改的是框，不是字）——框捏大就该装更多行；
 * - [fontScale] 乘在**行高**上（`1sp = fontScale dp`，系统「字体大小」设置）——
 *   不把它算进来的话，用户把系统字体调到 1.3 倍，按 dp 算的行数会高估，
 *   实际装不下却仍按原行数排，末尾被省略号吃掉。
 *
 * 注：字号本身跟着系统字体缩放走，这是全应用一致的行为（时钟/天气的字同样缩放），不特殊处理。
 */
fun customTextMaxLines(
    variant: WidgetCatalog.Variant,
    fontSp: Int,
    boxRatio: Float,
    scale: Float = 1f,
    fontScale: Float = 1f,
): Int {
    val (_, baseH) = baseSizeDpOf(variant, boxRatio)
    val usableH = baseH * scale - 2f * WidgetCatalog.CUSTOM_TEXT_PADDING_VERTICAL_DP
    val lineH = WidgetCatalog.resolvedFontSizeSp(fontSp) *
        WidgetCatalog.CUSTOM_TEXT_LINE_HEIGHT_FACTOR * fontScale
    if (usableH <= 0f || lineH <= 0f) return 1
    return max(1, floor(usableH / lineH).toInt())
}

/** 该实例的行数（见 [customTextMaxLines]；[fontScale] 由渲染层从 LocalDensity 供）。 */
fun WidgetPlacement.customTextMaxLines(variant: WidgetCatalog.Variant, fontScale: Float = 1f): Int =
    customTextMaxLines(variant, fontSizeSp, boxRatio, scale, fontScale)

/**
 * 备忘的渲染规格：文本、字号档、行数——一次由纯函数算全。
 *
 * 收成一个是本轮的教训：字号与行数当初分两个参数往渲染层传，
 * 画布那处漏传 `fontSp`（实测 bug「字号选择后保存没有效果」）——
 * 值好好地存在表里，渲染层根本没收到。现在渲染层只接这一个对象，漏传一半做不到。
 */
data class CustomTextSpec(val text: String, val fontSp: Int, val maxLines: Int)

/** 该备忘的实际规格。 */
fun WidgetPlacement.customTextSpec(variant: WidgetCatalog.Variant, fontScale: Float = 1f): CustomTextSpec =
    CustomTextSpec(text, fontSizeSp, customTextMaxLines(variant, fontScale))

/**
 * 货架预览的规格：示例文本 + 未选字号 + 未选比例 + scale=1（拿一条新的就是那个样子）。
 * 行数口径与画布同一条公式，连 fontScale 一起接——预览若按 1.0 算，
 * 系统字体调大的用户会在货架里看到被裁的示例，与画布不一致。
 */
fun customTextPreviewSpec(sampleText: String, variant: WidgetCatalog.Variant, fontScale: Float = 1f): CustomTextSpec =
    CustomTextSpec(sampleText, 0, customTextMaxLines(variant, 0, 0f, 1f, fontScale))

fun WidgetPlacement.boundsPx(variant: WidgetCatalog.Variant, screenW: Float, screenH: Float, densityPxPerDp: Float): WidgetBounds {
    val (baseW, baseH) = baseSizeDp(variant)
    val bw = baseW * densityPxPerDp * scale
    val bh = baseH * densityPxPerDp * scale
    val cx = x * screenW
    val cy = y * screenH
    return WidgetBounds(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
}

/**
 * 长按落在哪个组件上：后添加的（画在上层）先命中；返回**实例键** "id:style"。
 * 没命中任何组件返回 null——调用方再拿 [com.meapet.mobile.live2d.Live2dDelegate.hitRect] 判 Live2D。
 */
fun hitWidget(
    widgets: List<WidgetPlacement>,
    x: Float,
    y: Float,
    screenW: Float,
    screenH: Float,
    densityPxPerDp: Float,
): String? {
    for (p in widgets.asReversed()) {
        val v = WidgetCatalog.variant(p.id, p.style) ?: continue
        if (p.boundsPx(v, screenW, screenH, densityPxPerDp).contains(x, y)) return p.key
    }
    return null
}

/**
 * 相处天数：**首日=第 1 天，自然日差**（人 2026-11-08 裁）。
 *
 * 按系统时区的日历日算，不按 24 小时整除——"相处 128 天"是纪念口径，不是计时口径。
 * 首日来自持久化的 FIRST_CHAT_DATE（/clear 不重置），未落（0/null）时返回 null 由 UI 决定占位。
 */
fun togetherDays(firstTsMillis: Long?, nowMillis: Long): Int? {
    if (firstTsMillis == null || firstTsMillis <= 0L) return null
    val zone = ZoneId.systemDefault()
    val firstDay = Instant.ofEpochMilli(firstTsMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    return ChronoUnit.DAYS.between(firstDay, today).toInt() + 1
}

/**
 * 表盘指针角（度，12 点方向为 0，顺时针）：时针按分钟连续走（6:30=195°），分针整分位。
 * 纯函数——渲染层每分取一次 [java.time.LocalTime.now] 换算。
 */
fun dialHandAngles(t: LocalTime): Pair<Float, Float> {
    val hourDeg = (t.hour % 12) * 30f + t.minute * 0.5f
    val minuteDeg = t.minute * 6f
    return hourDeg to minuteDeg
}

/**
 * 当月网格：周一起始（人裁 2026-11-09），首行前置 null 补位、末行后置 null 补满 7 格。
 * today 只作数据随行（渲染层据此高亮），不从这里读时钟。
 */
fun monthGrid(month: YearMonth, today: LocalDate): List<List<LocalDate?>> {
    val first = month.atDay(1)
    val leading = first.dayOfWeek.value - 1 // 周一起始（人裁 2026-11-09）：周一=1 → 0 空格；周日=7 → 6 空格
    val cells = ArrayList<LocalDate?>(42)
    repeat(leading) { cells.add(null) }
    for (d in 1..month.lengthOfMonth()) cells.add(month.atDay(d))
    while (cells.size % 7 != 0) cells.add(null)
    val rows = cells.chunked(7)
    // today 落在别的月份时不产生幽灵行；落在本月时保证它所在行存在（chunked 已覆盖）
    return rows
}

/** 货架行：类目 + 该类目未摆上的变体；空行（含 games 未落地期）整行不出现。 */
data class ShelfRow(val category: WidgetCatalog.Category, val items: List<WidgetCatalog.Variant>)

/**
 * custom_text 例外恒可拿起（人裁 2026-12-04「每次点按=新增一条」）：
 * 已摆 N 条时抽屉仍显示该瓦片。这条写成显式判据，不靠「uid 后缀让 placement.key
 * 天然不等于变体 key」来碰巧达成——那是巧合不是规则，日后 key 形态一变就静默失效。
 */
fun shelfRows(placed: List<WidgetPlacement>): List<ShelfRow> =
    WidgetCatalog.CATEGORIES
        .map { cat ->
            cat to cat.variants.filter { v ->
                cat.id == WidgetCatalog.CUSTOM_TEXT || placed.none { it.key == v.key }
            }
        }
        .filter { it.second.isNotEmpty() }
        .map { ShelfRow(it.first, it.second) }

/**
 * 抽屉预览缩放：只按高度收进槽位（宽在横滚行里免费），超过槽高缩、不足不放大。
 * 命中盒用 `base × s` 的真实尺寸——**不许**把 graphicsLayer 放到 pointerInput 与 size 之间，
 * 否则 boundsInRoot 与拿起落点公式（PetAdjustLayer）各算一次中心（步一教训的镜像）。
 */
fun previewScaleFor(variant: WidgetCatalog.Variant, slotDp: Float): Float =
    (slotDp / variant.baseHeightDp).coerceAtMost(1f)
