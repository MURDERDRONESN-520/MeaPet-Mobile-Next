package com.meapet.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 组件模型的纯函数测试：JSON 往返、消毒、相处天数。
 * 全 JVM，无 Android 依赖——`togetherDays` 用固定毫秒戳进、整数天数出。
 */
class WidgetModelTest {

    @Test
    fun `JSON 往返无损`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.2f, 0.3f, 1.0f),
            WidgetPlacement(WidgetCatalog.TOGETHER, 0.8f, 0.9f, 1.5f),
        )
        assertEquals(list, WidgetJson.decode(WidgetJson.encode(list)))
    }

    @Test
    fun `坏串回空表而不是崩`() {
        assertTrue(WidgetJson.decode("not json at all").isEmpty())
        assertTrue(WidgetJson.decode("").isEmpty())
        assertTrue(WidgetJson.decode("""{"object":"不是列表"}""").isEmpty())
    }

    @Test
    fun `未知 id 丢弃、重复留第一个、脏值夹轨`() {
        val dirty = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 1.7f, -0.4f, 9f),
            WidgetPlacement(WidgetCatalog.CLOCK, 0.1f, 0.1f, 1f),
            WidgetPlacement("weather", 0.5f, 0.5f, 1f),
            WidgetPlacement(WidgetCatalog.TOGETHER, 0.5f, 0.5f, 0.1f),
        )
        val clean = WidgetCatalog.sanitize(dirty)
        assertEquals(2, clean.size)
        assertEquals(WidgetCatalog.CLOCK, clean[0].id)
        // 1.7 夹回上轨 1.0，-0.4 夹回下轨 0.0，9 夹回 MAX_SCALE
        assertEquals(1f, clean[0].x)
        assertEquals(0f, clean[0].y)
        assertEquals(WidgetCatalog.MAX_SCALE, clean[0].scale)
        assertEquals(WidgetCatalog.MIN_SCALE, clean[1].scale)
    }

    @Test
    fun `首日算第1天`() {
        val t = 1_700_000_000_000L // 任取一个同一时刻
        assertEquals(1, togetherDays(t, t))
    }

    @Test
    fun `跨自然日按日历差进位而非24小时整除`() {
        // 取某天 23:00 与次日 01:00：相隔 2 小时但跨了日历日 → 第 2 天
        val first = togetherAnchor(dayOffset = 0, hour = 23)
        val next = togetherAnchor(dayOffset = 1, hour = 1)
        assertEquals(2, togetherDays(first, next))
    }

    @Test
    fun `未落首日返回 null 由 UI 决定占位`() {
        assertNull(togetherDays(null, 1L))
        assertNull(togetherDays(0L, 1L))
    }

    @Test
    fun `长按命中：后画的先命中，框外不命中，缩放跟着 scale`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f),
            WidgetPlacement(WidgetCatalog.TOGETHER, 0.5f, 0.5f, 1f),
        )
        // 同一中心：TOGETHER 后画（在上层），先命中
        assertEquals(
            WidgetCatalog.TOGETHER,
            hitWidget(list, 540f, 960f, 1080f, 1920f, 3f)
        )
        // 屏幕角落谁都不沾
        assertNull(hitWidget(list, 10f, 10f, 1080f, 1920f, 3f))
        // 时钟单独摆位：120dp×3=360px 宽、44dp×3=132px 高，中心 (540,960)；
        // 半宽内命中，越界不命中
        val solo = listOf(WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f))
        assertEquals(WidgetCatalog.CLOCK, hitWidget(solo, 540f - 140f, 960f, 1080f, 1920f, 3f))
        assertNull(hitWidget(solo, 540f + 200f, 960f, 1080f, 1920f, 3f))
        // scale=2 时包围盒翻倍：200px 处从 miss 变 hit
        val big = listOf(WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 2f))
        assertEquals(WidgetCatalog.CLOCK, hitWidget(big, 540f + 200f, 960f, 1080f, 1920f, 3f))
    }

    /** 用本地时区构造「今天 + dayOffset 天的 hour 点」，避免测试依赖运行机器时区。 */
    private fun togetherAnchor(dayOffset: Long, hour: Int): Long {
        val zone = java.time.ZoneId.systemDefault()
        val base = java.time.LocalDate.now(zone).plusDays(dayOffset).atTime(hour, 30)
        return base.atZone(zone).toInstant().toEpochMilli()
    }
}
