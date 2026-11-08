package com.meapet.mobile.widget

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 主界面内嵌小组件的摆位记录。
 *
 * x/y 是**屏幕比例的绝对中心**（0..1），不是偏移——组件没有"默认位"可参照，
 * 存中心比存增量诚实；量纲与 [com.meapet.mobile.live2d.PetPlacement] 同源：
 * 换分辨率与换机之后同一个值仍成立。scale 是基础尺寸的倍数。
 */
@Serializable
data class WidgetPlacement(
    val id: String,
    val x: Float,
    val y: Float,
    val scale: Float,
)

/**
 * 组件目录：id → 名字与基础尺寸（dp）。
 *
 * 第一批只放时钟与相处时间（人 2026-11-08 定，目的是验证抽屉结构与多组件摆位）；
 * 天气等后续只加条目，不动摆位与持久化的任何机制。
 * 基础尺寸是**摆位包围盒的尺子**——调位界面长按命中就按它乘 scale 现算，不查布局。
 */
object WidgetCatalog {
    const val CLOCK = "clock"
    const val TOGETHER = "together"
    const val LOCATION = "location"
    const val WEATHER = "weather"

    data class Entry(val id: String, val label: String, val baseWidthDp: Float, val baseHeightDp: Float)

    val ENTRIES = listOf(
        Entry(CLOCK, "时钟", 96f, 44f),
        Entry(TOGETHER, "相处时间", 120f, 44f),
        Entry(LOCATION, "地点", 120f, 40f),
        Entry(WEATHER, "天气", 120f, 40f),
    )

    fun byId(id: String): Entry? = ENTRIES.firstOrNull { it.id == id }

    /** 位置轨：中心必须在屏内。脏值（读盘、备份恢复）一律夹回来。 */
    fun clampPos(v: Float): Float = v.coerceIn(0f, 1f)

    /** 缩放轨：0.6 以下字糊到没法读，2.0 以上一块屏塞不下两个组件。 */
    const val MIN_SCALE = 0.6f
    const val MAX_SCALE = 2.0f
    fun clampScale(v: Float): Float = v.coerceIn(MIN_SCALE, MAX_SCALE)

    /**
     * 读盘后的整表消毒：未知 id 丢弃、重复 id 留第一个、坐标与缩放夹轨。
     *
     * 目录是会长的，旧表里出现不认识 id 的唯一诚实处置是忽略——
     * 保留它只会让渲染层多一个必须记得处理的分支。
     */
    fun sanitize(list: List<WidgetPlacement>): List<WidgetPlacement> =
        list.filter { byId(it.id) != null }
            .distinctBy { it.id }
            .map { it.copy(x = clampPos(it.x), y = clampPos(it.y), scale = clampScale(it.scale)) }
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
            WidgetCatalog.sanitize(json.decodeFromString(text))
        } catch (_: Exception) {
            emptyList()
        }
}

/**
 * 像素包围盒：中心 (x·screenW, y·screenH)，尺寸 = 基础 dp × density × scale。
 *
 * 这是命中与绘制的**同一份公式**——WidgetLayer 的 offset/size/graphicsLayer 与
 * 调位界面的长按命中都从它出发，谁也不许另算一次（步一 T 字浮层的教训）。
 */
data class WidgetBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom
}

fun WidgetPlacement.boundsPx(entry: WidgetCatalog.Entry, screenW: Float, screenH: Float, densityPxPerDp: Float): WidgetBounds {
    val bw = entry.baseWidthDp * densityPxPerDp * scale
    val bh = entry.baseHeightDp * densityPxPerDp * scale
    val cx = x * screenW
    val cy = y * screenH
    return WidgetBounds(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
}

/**
 * 长按落在哪个组件上：后添加的（画在上层）先命中。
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
        val entry = WidgetCatalog.byId(p.id) ?: continue
        if (p.boundsPx(entry, screenW, screenH, densityPxPerDp).contains(x, y)) return p.id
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
