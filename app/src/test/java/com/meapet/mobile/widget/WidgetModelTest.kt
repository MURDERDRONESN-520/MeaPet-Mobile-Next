package com.meapet.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * 组件模型的纯函数测试：JSON 往返、迁移、消毒、相处天数、变体命中、月历网格、表盘指针、货架行。
 * 全 JVM，无 Android 依赖——`togetherDays` 用固定毫秒戳进、整数天数出。
 */
class WidgetModelTest {

    @Test
    fun `菜单移出的三类入口组件已注册`() {
        // menu-to-widget-entry：日记/记事本/关系从三点菜单移出，改为桌宠可摆组件。
        for (id in listOf(WidgetCatalog.DIARY, WidgetCatalog.NOTES, WidgetCatalog.AFFECTION)) {
            assertTrue("$id 类目已注册", WidgetCatalog.category(id) != null)
            assertEquals(WidgetCatalog.STYLE_DEFAULT, WidgetCatalog.defaultStyleOf(id))
            assertTrue("$id 默认变体可命中", WidgetCatalog.variant(id, WidgetCatalog.STYLE_DEFAULT) != null)
        }
    }

    @Test
    fun `JSON 往返无损`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.2f, 0.3f, 1.0f, WidgetCatalog.STYLE_DIGITAL),
            WidgetPlacement(WidgetCatalog.CLOCK, 0.8f, 0.9f, 1.5f, WidgetCatalog.STYLE_DIAL_DATE),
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
            WidgetPlacement("不存在", 0.5f, 0.5f, 1f),
            WidgetPlacement(WidgetCatalog.TOGETHER, 0.5f, 0.5f, 0.1f),
        )
        val clean = WidgetCatalog.sanitize(dirty)
        // 两条 CLOCK 同归 digital 样式 → 去重留第一个；together 迁移成 clock:together 不与之互斥
        assertEquals(2, clean.size)
        assertEquals(WidgetCatalog.CLOCK, clean[0].id)
        assertEquals(WidgetCatalog.STYLE_DIGITAL, clean[0].style)
        // 1.7 夹回上轨 1.0，-0.4 夹回下轨 0.0，9 夹回 MAX_SCALE
        assertEquals(1f, clean[0].x)
        assertEquals(0f, clean[0].y)
        assertEquals(WidgetCatalog.MAX_SCALE, clean[0].scale)
        assertEquals(WidgetCatalog.MIN_SCALE, clean[1].scale)
    }

    // ── 变体迁移（人裁 2026-11-09：现有组件并入对应行变体，旧表无损）──

    @Test
    fun `旧表迁移：together 归入 clock 的 together 样式，位置与缩放不动`() {
        val legacy = listOf(WidgetPlacement(WidgetCatalog.TOGETHER, 0.42f, 0.31f, 1.3f))
        val migrated = WidgetCatalog.migrate(legacy)
        assertEquals(1, migrated.size)
        assertEquals(WidgetCatalog.CLOCK, migrated[0].id)
        assertEquals(WidgetCatalog.STYLE_TOGETHER, migrated[0].style)
        assertEquals(0.42f, migrated[0].x)
        assertEquals(0.31f, migrated[0].y)
        assertEquals(1.3f, migrated[0].scale)
    }

    @Test
    fun `旧表 clock+together 共存 → 迁移后两实例并存`() {
        // 真机升级场景：四件都摆着。clock 与 together 落到同类不同样式，必须都活下来
        val legacy = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.1f, 0.1f, 1f),
            WidgetPlacement(WidgetCatalog.TOGETHER, 0.6f, 0.15f, 1f),
            WidgetPlacement(WidgetCatalog.LOCATION, 0.7f, 0.25f, 1f),
            WidgetPlacement(WidgetCatalog.WEATHER, 0.1f, 0.2f, 1f),
        )
        val clean = WidgetCatalog.sanitize(legacy)
        assertEquals(4, clean.size)
        assertEquals(
            listOf("clock:digital", "clock:together", "location:default", "weather:default"),
            clean.map { it.key }
        )
    }

    @Test
    fun `迁移幂等：新表再迁一遍逐字段不变`() {
        val legacy = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.2f, 0.3f, 1.1f),
            WidgetPlacement(WidgetCatalog.TOGETHER, 0.4f, 0.5f, 0.9f),
            WidgetPlacement(WidgetCatalog.WEATHER, 0.6f, 0.7f, 1f),
        )
        val once = WidgetCatalog.sanitize(legacy)
        val twice = WidgetCatalog.sanitize(once)
        assertEquals(once, twice)
        // 写盘路径每次过 sanitize——不幂等会把好表越写越坏
        assertEquals(once, WidgetCatalog.migrate(once))
    }

    @Test
    fun `缺 style 补类目默认：weather 与 location 各归各家`() {
        val clean = WidgetCatalog.sanitize(
            listOf(
                WidgetPlacement(WidgetCatalog.WEATHER, 0.5f, 0.5f, 1f),
                WidgetPlacement(WidgetCatalog.LOCATION, 0.5f, 0.6f, 1f),
            )
        )
        assertEquals(WidgetCatalog.STYLE_DEFAULT, clean[0].style)
        assertEquals(WidgetCatalog.STYLE_DEFAULT, clean[1].style)
    }

    @Test
    fun `未知 style 归默认，未知 id 仍丢弃`() {
        val clean = WidgetCatalog.sanitize(
            listOf(
                WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, "花样样式"),
                WidgetPlacement("不存在", 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIGITAL),
            )
        )
        assertEquals(1, clean.size)
        assertEquals(WidgetCatalog.STYLE_DIGITAL, clean[0].style)
    }

    @Test
    fun `同类不同 style 不互斥，同 (id,style) 留第一个`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_DIAL),
            WidgetPlacement(WidgetCatalog.CLOCK, 0.8f, 0.8f, 1f, WidgetCatalog.STYLE_DIAL_DATE),
            WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIAL),
        )
        val clean = WidgetCatalog.sanitize(list)
        assertEquals(2, clean.size)
        assertEquals(0.2f, clean[0].x) // 同键重复留第一个
    }

    // ── custom_text 多条并存（widget-variant-expansion，人裁 2026-12-04）──

    @Test
    fun `同 id 同 style 不同 uid 的备忘三条并存互不挤掉`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1", text = "买菜"),
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.4f, 0.4f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "2", text = "喝水"),
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.6f, 0.6f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "3", text = "跑步"),
        )
        val clean = WidgetCatalog.sanitize(list)
        assertEquals("三条都在——uid 后缀没生效就会只剩一条", 3, clean.size)
        assertEquals(listOf("custom_text:default:1", "custom_text:default:2", "custom_text:default:3"), clean.map { it.key })
        assertEquals(listOf("买菜", "喝水", "跑步"), clean.map { it.text })
    }

    @Test
    fun `同 uid 重复才去重，uid 带冒号整条判脏丢弃`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1", text = "a"),
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.9f, 0.9f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1", text = "b"),
            // uid 带 key 分隔符：key 与 variantByKey 的前缀口径会分家，留着比丢更糟
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "a:b", text = "脏"),
        )
        val clean = WidgetCatalog.sanitize(list)
        assertEquals(1, clean.size)
        assertEquals("a", clean[0].text) // 同 uid 留第一个
    }

    @Test
    fun `旧 widgets JSON 升级无损：缺 uid 与 text 字段解出来 key 逐字节不变、非备忘两字段归零`() {
        // 升级前落盘的形态：只有 id/x/y/scale/style
        val legacyJson = """[{"id":"clock","x":0.2,"y":0.3,"scale":1.0,"style":"digital"},""" +
            """{"id":"weather","x":0.8,"y":0.9,"scale":1.5,"style":"default"}]"""
        val decoded = WidgetJson.decode(legacyJson)
        assertEquals(2, decoded.size)
        assertEquals("clock:digital", decoded[0].key)
        assertEquals("weather:default", decoded[1].key)
        assertEquals("", decoded[0].uid)
        assertEquals("", decoded[0].text)
        // 写盘往返同样不带 uid/text 值差异（encodeDefaults 恒写字段，但值就是空串）
        val roundTripped = WidgetJson.decode(WidgetJson.encode(decoded))
        assertEquals(decoded, roundTripped)
    }

    @Test
    fun `非备忘类目带脏 uid 或 text：sanitize 归零，既有「同 (id,style) 只容一条」不变量不受影响`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_DIGITAL, uid = "1", text = "偷渡"),
            WidgetPlacement(WidgetCatalog.CLOCK, 0.8f, 0.8f, 1f, WidgetCatalog.STYLE_DIGITAL, uid = "2", text = "偷渡"),
        )
        val clean = WidgetCatalog.sanitize(list)
        assertEquals("clock 仍只容一条：它的 uid 恒空，key 形态没变", 1, clean.size)
        assertEquals("clock:digital", clean[0].key)
        assertEquals("", clean[0].uid)
        assertEquals("", clean[0].text)
    }

    @Test
    fun `备忘 JSON 往返无损：uid 与 text 都带得回来`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.3f, 0.4f, 1.2f, WidgetCatalog.STYLE_DEFAULT, uid = "7", text = "带冒号 : 也算普通字符"),
        )
        assertEquals(list, WidgetJson.decode(WidgetJson.encode(list)))
    }

    // ── 命中 ──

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
            WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIGITAL),
            WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_TOGETHER),
        )
        // 同一中心：后画（在上层）的先命中，返回实例键
        assertEquals(
            "clock:together",
            hitWidget(list, 540f, 960f, 1080f, 1920f, 3f)
        )
        // 屏幕角落谁都不沾
        assertNull(hitWidget(list, 10f, 10f, 1080f, 1920f, 3f))
        // 数字时钟单独摆位：96dp×3=288px 宽、44dp×3=132px 高，中心 (540,960)；
        // 半宽内命中，越界不命中
        val solo = listOf(WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIGITAL))
        assertEquals("clock:digital", hitWidget(solo, 540f - 140f, 960f, 1080f, 1920f, 3f))
        assertNull(hitWidget(solo, 540f + 200f, 960f, 1080f, 1920f, 3f))
        // scale=2 时包围盒翻倍：200px 处从 miss 变 hit
        val big = listOf(WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 2f, WidgetCatalog.STYLE_DIGITAL))
        assertEquals("clock:digital", hitWidget(big, 540f + 200f, 960f, 1080f, 1920f, 3f))
    }

    @Test
    fun `长按命中按样式尺寸：dial 88 见方与 digital 96×44 各自命中`() {
        val dial = listOf(WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIAL))
        // 88dp×3=264px 见方：中心上方 120px（digital 的 66px 半高外）仍在表盘盒内
        assertEquals("clock:dial", hitWidget(dial, 540f, 960f - 120f, 1080f, 1920f, 3f))
        val digital = listOf(WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIGITAL))
        assertNull(hitWidget(digital, 540f, 960f - 120f, 1080f, 1920f, 3f))
    }

    // ── 表盘指针（人裁：12 刻度+时分针，时针按分钟连续走）──

    @Test
    fun `指针角度：三点整时针朝90度、六点半朝195度、分针整分位`() {
        assertEquals(90f to 0f, dialHandAngles(LocalTime.of(3, 0)))
        assertEquals(195f to 180f, dialHandAngles(LocalTime.of(6, 30)))
        assertEquals(347.5f to 210f, dialHandAngles(LocalTime.of(11, 35)))
        // 12 小时制回绕：21:00 与 9:00 同角
        assertEquals(dialHandAngles(LocalTime.of(9, 0)), dialHandAngles(LocalTime.of(21, 0)))
    }

    // ── 月历网格（人裁：标今日、周一起始）──

    @Test
    fun `月历网格 2026-11：周一开头，首行前置空位，末行补满七格`() {
        val grid = monthGrid(YearMonth.of(2026, 11), today = LocalDate.of(2026, 11, 9))
        // 2026-11-01 是周日 → 周一起始首行前 6 格空
        assertEquals(6, grid[0].takeWhile { it == null }.count())
        assertEquals(7, grid[0].size)
        assertEquals(1, grid[0][6]!!.dayOfMonth)
        assertTrue(grid.all { it.size == 7 })
        // 30 天全出现且不重不漏
        val days = grid.flatten().filterNotNull()
        assertEquals(30, days.size)
        assertEquals(30, days.distinct().size)
        assertEquals(30, days.last().dayOfMonth)
    }

    @Test
    fun `月历跨年与闰二月：2028-02 有 29 日，网格不产幽灵日`() {
        val leap = monthGrid(YearMonth.of(2028, 2), today = LocalDate.of(2028, 2, 29)).flatten().filterNotNull()
        assertEquals(29, leap.size)
        assertEquals(LocalDate.of(2028, 2, 29), leap.last())
        // today 在别月：不新增行、不标记任何人
        val other = monthGrid(YearMonth.of(2026, 12), today = LocalDate.of(2027, 1, 1))
        assertTrue(other.flatten().none { it == LocalDate.of(2027, 1, 1) })
        assertEquals(31, other.flatten().count { it != null })
    }

    // ── 货架行（人裁：行=类目，已摆样式移出，空行不出现）──

    @Test
    fun `货架行：时钟行列未摆样式，已摆的移出`() {
        val placed = listOf(
            WidgetPlacement(WidgetCatalog.CLOCK, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DIGITAL),
            WidgetPlacement(WidgetCatalog.CALENDAR, 0.5f, 0.6f, 1f, WidgetCatalog.STYLE_DATE_TEXT),
        )
        val rows = shelfRows(placed)
        assertEquals(
            listOf("clock", "calendar", "weather", "games", "location", "diary", "notes", "affection", "custom_text"),
            rows.map { it.category.id }
        )
        // 时钟行 7 减 1；日历行 2 减 1；games 行 5 款全部可拿（#137 游戏本体已做）
        assertEquals(6, rows[0].items.size)
        assertTrue(rows[0].items.none { it.style == WidgetCatalog.STYLE_DIGITAL })
        assertEquals(1, rows[1].items.size)
        assertEquals(WidgetCatalog.STYLE_MONTH_GRID, rows[1].items[0].style)
        assertEquals(5, rows[3].items.size)
    }

    /** custom_text 例外恒可拿起（人裁 2026-12-04「每次点按=新增一条」）：已摆 N 条，该行仍在。 */
    @Test
    fun `已摆三条备忘后货架该类目仍在且其余类目照旧消失`() {
        val placed = listOf(
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1", text = "买菜"),
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.4f, 0.4f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "2", text = "喝水"),
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.6f, 0.6f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "3", text = "跑步"),
            WidgetPlacement(WidgetCatalog.WEATHER, 0.8f, 0.8f, 1f, WidgetCatalog.STYLE_DEFAULT),
        )
        val rows = shelfRows(placed)
        val customRow = rows.first { it.category.id == WidgetCatalog.CUSTOM_TEXT }
        assertEquals("已摆三条仍要能再拿一条", 1, customRow.items.size)
        // 天气已摆 default 一条：该样式从货架消失，另三个图标形态仍可拿（同类不同样式不互斥）
        val weatherRow = rows.first { it.category.id == WidgetCatalog.WEATHER }
        assertEquals(listOf(WidgetCatalog.STYLE_ICON, WidgetCatalog.STYLE_ICON_TEMP, WidgetCatalog.STYLE_ICON_TEMP_CONDITION),
            weatherRow.items.map { it.style })
    }

    // ── 天气图标三形态（widget-variant-expansion）──

    @Test
    fun `天气类目四个变体且默认仍是文字`() {
        val cat = WidgetCatalog.category(WidgetCatalog.WEATHER)!!
        assertEquals(4, cat.variants.size)
        // 类目默认仍是文字变体：升级前落盘的老摆位一条不动（sanitize 归位也不改它）
        assertEquals(WidgetCatalog.STYLE_DEFAULT, cat.defaultStyle)
        assertEquals(48f to 48f, cat.variants.first { it.style == WidgetCatalog.STYLE_ICON }.sizes())
        assertEquals(96f to 48f, cat.variants.first { it.style == WidgetCatalog.STYLE_ICON_TEMP }.sizes())
        assertEquals(150f to 48f, cat.variants.first { it.style == WidgetCatalog.STYLE_ICON_TEMP_CONDITION }.sizes())
    }

    @Test
    fun `天气图标变体可命中且摆位互不挤掉`() {
        val placed = listOf(
            WidgetPlacement(WidgetCatalog.WEATHER, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_ICON),
            WidgetPlacement(WidgetCatalog.WEATHER, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_ICON_TEMP),
            WidgetPlacement(WidgetCatalog.WEATHER, 0.8f, 0.8f, 1f, WidgetCatalog.STYLE_ICON_TEMP_CONDITION),
        )
        val clean = WidgetCatalog.sanitize(placed)
        assertEquals(3, clean.size)
        assertEquals(
            listOf("weather:icon", "weather:icon_temp", "weather:icon_temp_condition"),
            clean.map { it.key },
        )
        // 变体键反向可查（拿起落点走 variantByKey）
        assertEquals(WidgetCatalog.STYLE_ICON_TEMP, WidgetCatalog.variantByKey("weather:icon_temp")?.style)
        // 未知样式仍归类目默认（文字），不会归到某个图标形态
        assertEquals(WidgetCatalog.STYLE_DEFAULT, WidgetCatalog.resolveStyle(WidgetCatalog.WEATHER, "乱写的样式"))
    }

    private fun WidgetCatalog.Variant.sizes(): Pair<Float, Float> = baseWidthDp to baseHeightDp

    @Test
    fun `预览缩放：只按槽高收，小件不放大`() {
        val grid = WidgetCatalog.variant(WidgetCatalog.CALENDAR, WidgetCatalog.STYLE_MONTH_GRID)!!
        assertEquals(96f / 144f, previewScaleFor(grid, 96f), 1e-5f)
        val digital = WidgetCatalog.variant(WidgetCatalog.CLOCK, WidgetCatalog.STYLE_DIGITAL)!!
        assertEquals(1f, previewScaleFor(digital, 96f), 1e-5f)
    }

    /** 用本地时区构造「今天 + dayOffset 天的 hour 点」，避免测试依赖运行机器时区。 */
    private fun togetherAnchor(dayOffset: Long, hour: Int): Long {
        val zone = java.time.ZoneId.systemDefault()
        val base = LocalDate.now(zone).plusDays(dayOffset).atTime(hour, 30)
        return base.atZone(zone).toInstant().toEpochMilli()
    }

    private fun assertEquals(expected: Float, actual: Float, tolerance: Float) {
        org.junit.Assert.assertEquals(expected, actual, tolerance)
    }
}
