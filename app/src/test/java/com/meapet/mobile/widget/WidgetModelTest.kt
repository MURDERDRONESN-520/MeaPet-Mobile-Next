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

    // ── 备忘字号与长宽比（widget-variant-expansion，人裁 2026-12-06「固定大小会导致超出和过大」）──

    @Test
    fun `字号与比例都往返无损：未选存哨兵 0，非零存原值`() {
        val list = listOf(
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.3f, 0.4f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1"),
            WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "2",
                fontSizeSp = 22, boxRatio = 2f),
        )
        val back = WidgetJson.decode(WidgetJson.encode(list))
        assertEquals(list, back)
        // 哨兵就是哨兵：解码不把 0 展开成默认档（展开了就等于「读盘即改写老摆位」）
        assertEquals(0, back[0].fontSizeSp)
        assertEquals(0f, back[0].boxRatio)
    }

    @Test
    fun `旧 JSON 升级：缺字号与比例字段解出来是哨兵，形状逐字节等于变体默认`() {
        val old = """[{"id":"custom_text","x":0.3,"y":0.4,"scale":1.0,"style":"default","uid":"1","text":"买菜"}]"""
        val clean = WidgetJson.decode(old)
        assertEquals(1, clean.size)
        assertEquals(0, clean[0].fontSizeSp)
        assertEquals(0f, clean[0].boxRatio)
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        assertEquals(Pair(v.baseWidthDp, v.baseHeightDp), clean[0].baseSizeDp(v))
    }

    @Test
    fun `比例重排面积守恒：换形状不放大不缩小`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        val area0 = v.baseWidthDp * v.baseHeightDp
        for (r in listOf(0.5f, 1f, 2f, 3f)) {
            val (w, h) = WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT,
                uid = "1", boxRatio = r).baseSizeDp(v)
            assertEquals("比例 $r 的宽/高", r.toDouble(), (w / h).toDouble(), 1e-4)
            assertEquals("比例 $r 面积不变", area0.toDouble(), (w * h).toDouble(), 1e-3)
        }
    }

    @Test
    fun `消毒夹轨：脏字号脏比例夹回合法轨，负值与 0 同归未选哨兵`() {
        assertEquals(40, WidgetCatalog.clampFontSizeStored(999))
        // 负数不是「一个小字号」，是脏数据：归未选（渲染走默认档），比夹到下限 8 更诚实
        assertEquals(0, WidgetCatalog.clampFontSizeStored(-3))
        assertEquals(0, WidgetCatalog.clampFontSizeStored(0))
        assertEquals(22, WidgetCatalog.clampFontSizeStored(22))
        assertEquals(4f, WidgetCatalog.clampRatioStored(99f), 0f)
        assertEquals(0f, WidgetCatalog.clampRatioStored(-1f), 0f)
        assertEquals(0f, WidgetCatalog.clampRatioStored(0f), 0f)
        // 渲染口径：哨兵 → 默认档（与落地前的 14sp 一致）
        assertEquals(WidgetCatalog.CUSTOM_TEXT_DEFAULT_FONT_SP, WidgetCatalog.resolvedFontSizeSp(0))
        assertEquals(32, WidgetCatalog.resolvedFontSizeSp(32))
    }

    @Test
    fun `非备忘类目吃颜色透明度但不吃字号比例（两族声明，人裁 2026-12-08 收紧）`() {
        // 两族分立：supportsAppearance（颜色/透明度）全类目吃；
        // supportsTextTuning（字号/比例）只 custom_text 吃——字号的目的靠缩放达到，比例该由内容自动调。
        val clean = WidgetCatalog.sanitize(listOf(
            WidgetPlacement(
                WidgetCatalog.CLOCK, 0.2f, 0.2f, 1f, WidgetCatalog.STYLE_DIGITAL,
                fontSizeSp = 30, boxRatio = 3f, textColorArgb = 0xFF00FF00.toInt(), backgroundAlpha = 0.5f,
            ),
        ))
        assertEquals(0, clean[0].fontSizeSp)
        assertEquals(0f, clean[0].boxRatio, 0f)
        assertEquals(0xFF00FF00.toInt(), clean[0].textColorArgb)
        assertEquals(0.5f, clean[0].backgroundAlpha, 0f)
        val v = WidgetCatalog.variant(WidgetCatalog.CLOCK, WidgetCatalog.STYLE_DIGITAL)!!
        assertEquals("比例归零=变体默认形状不变", Pair(v.baseWidthDp, v.baseHeightDp), clean[0].baseSizeDp(v))
    }

    @Test
    fun `命中跟着所选比例走：选三比一后横向命中盒变宽纵向变窄`() {
        // 变体默认 140×60（density 3 → 420×180px），中心 (540,960)：半宽 210、半高 90。
        val plain = listOf(WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1"))
        assertEquals("custom_text:default:1", hitWidget(plain, 540f, 960f - 85f, 1080f, 1920f, 3f))
        assertNull(hitWidget(plain, 540f + 220f, 960f, 1080f, 1920f, 3f))
        // 选 3:1（面积守恒）：h=sqrt(8400/3)≈52.9dp→158.7px、w≈158.7dp→476px，
        // 即半宽 ~238（220px 处由 miss 变 hit）、半高 ~79（85px 处由 hit 变 miss）。
        val wide = listOf(WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT,
            uid = "1", boxRatio = 3f))
        assertEquals("custom_text:default:1", hitWidget(wide, 540f + 220f, 960f, 1080f, 1920f, 3f))
        assertNull(hitWidget(wide, 540f, 960f - 85f, 1080f, 1920f, 3f))
    }

    // ── 文本框式行数（人裁 2026-12-06「选择 1:2 后依然两行——显示设计不适配任意文本」）──

    @Test
    fun `废除两行硬编码：默认盒加默认字号算出来仍是两行，老摆位观感不变`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        // 140×60 盒，可用高 60-12=48；默认字号 14 → 行高 19.6 → floor(48/19.6)=2
        assertEquals(2, customTextMaxLines(v, 0, 0f, 1f))
        assertEquals(2, WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT,
            uid = "1").customTextMaxLines(v))
    }

    @Test
    fun `行数随盒高自适应：1 比 2 竖框行数多于两行，扁框少`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        fun lines(ratio: Float, fontSp: Int) =
            customTextMaxLines(v, fontSp, ratio)
        // 面积守恒下 1:2 的盒高 = sqrt(8400/0.5) ≈ 129.6dp → 可用 117.6 → 14sp 行高 19.6 → 6 行
        assertEquals(6, lines(0.5f, 14))
        assertTrue("1:2 必须比默认两行装得多（这正是「选完比例依然两行」那条反馈的正解）", lines(0.5f, 14) > 2)
        // 2:1 的盒高 ≈ 64.8dp → 可用 52.8 → 2 行
        assertEquals(2, lines(2f, 14))
        // 3:1 的盒高 ≈ 52.9dp → 可用 40.9 → 2 行
        assertEquals(2, lines(3f, 14))
    }

    @Test
    fun `行数随字号反向：字号越大行越少，10sp 在竖框里比 32sp 多`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        val rows = WidgetCatalog.CUSTOM_TEXT_FONT_PRESETS_SP.map { customTextMaxLines(v, it, 0.5f) }
        // 10/14/22/32 四档在 1:2 竖框里：8 / 6 / 3 / 2 行（盒高 129.6、可用 117.6，行高=字号×1.4）
        assertEquals(listOf(8, 6, 3, 2), rows)
        assertTrue("字号递增行数必须递减", rows.windowed(2).all { (a, b) -> a >= b })
    }

    // ── 字号脱离 scale（人裁 2026-12-06「字的显示大小非恒定，这是自定义文本独有的问题」）──

    @Test
    fun `行数随摆位缩放走：捏大框装更多行，捏小装更少`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        // 1:2 竖框盒高 129.6dp：scale=1 → 117.6/19.6 = 6 行
        assertEquals(6, customTextMaxLines(v, 14, 0.5f, scale = 1f))
        // scale=2 → 可用 247.2 → 12 行（框翻倍、行高不变，所以行数翻倍）
        assertEquals(12, customTextMaxLines(v, 14, 0.5f, scale = 2f))
        // scale=0.6（下限）→ 可用 65.8 → 3 行
        assertEquals(3, customTextMaxLines(v, 14, 0.5f, scale = 0.6f))
    }

    @Test
    fun `行数随系统字体缩放反向：字体调大行数变少，否则按 dp 算会高估`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        // 系统「字体大小」1.3 倍时 1sp = 1.3dp：行高 19.6 → 25.5，117.6/25.5 = 4 行（原 6 行会溢出）
        assertEquals(4, customTextMaxLines(v, 14, 0.5f, scale = 1f, fontScale = 1.3f))
        assertEquals(9, customTextMaxLines(v, 14, 0.5f, scale = 2f, fontScale = 1.3f))
        assertTrue("字体调大行数必须变少", customTextMaxLines(v, 14, 0.5f, 1f, 1.3f) < customTextMaxLines(v, 14, 0.5f, 1f, 1f))
    }

    @Test
    fun `同一 chip 字号在不同 scale 的备忘上行数不同但字号档相同：字不随 scale 变`() {
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        val small = WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.3f, 0.3f, 0.6f, WidgetCatalog.STYLE_DEFAULT,
            uid = "1", text = "a", fontSizeSp = 22, boxRatio = 0.5f)
        val big = WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.7f, 0.7f, 2f, WidgetCatalog.STYLE_DEFAULT,
            uid = "2", text = "b", fontSizeSp = 22, boxRatio = 0.5f)
        // 规格里的字号档就是 chip 选的那一个，与 scale 无关——渲染层 fontSize 直接取它，
        // 不再被 graphicsLayer 乘掉（这正是「非恒定」的修点）。
        assertEquals(22, small.customTextSpec(v).fontSp)
        assertEquals(22, big.customTextSpec(v).fontSp)
        // 行数则跟着实际盒高走（1:2 盒高 129.6dp，行高 22×1.4=30.8）：
        // scale=0.6 → 可用 65.8 → 2 行；scale=2.0 → 可用 247.2 → 8 行
        assertEquals(2, small.customTextSpec(v).maxLines)
        assertEquals(8, big.customTextSpec(v).maxLines)
    }

    @Test
    fun `摆位盒像素尺寸仍按 base×density×scale：命中与绘制口径不变`() {
        // 备忘不走 graphicsLayer，但 boundsPx 这条既有真值不许变：
        // 140×60 变体、scale=2、density=3 → 840×360px，中心 (540,960) → 半宽 420。
        val solo = listOf(WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 2f, WidgetCatalog.STYLE_DEFAULT, uid = "1"))
        assertEquals("custom_text:default:1", hitWidget(solo, 540f + 400f, 960f, 1080f, 1920f, 3f))
        assertNull(hitWidget(solo, 540f + 430f, 960f, 1080f, 1920f, 3f))
        // scale=1 时同一处不命中（对照：不是永远命中）
        val plain = listOf(WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.5f, 0.5f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "1"))
        assertNull(hitWidget(plain, 540f + 400f, 960f, 1080f, 1920f, 3f))
    }

    @Test
    fun `规格对象把文本与字号与行数带全：字号不半路丢`() {
        // 人测「字号选择后保存没有效果」的根因是画布那处漏传字号：值在表里、渲染层没收到。
        // 这条钉住纯函数这一环——规格必须带全三样，且字号直接来自该条而不是默认。
        val v = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        val p = WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.4f, 0.4f, 1f, WidgetCatalog.STYLE_DEFAULT,
            uid = "1", text = "买牛奶", fontSizeSp = 22, boxRatio = 0.5f)
        val spec = p.customTextSpec(v)
        assertEquals("买牛奶", spec.text)
        assertEquals(22, spec.fontSp)
        assertEquals(3, spec.maxLines)
        // 预览规格用「未选」，与新增那条落表后的规格一致（新增落表时 fontSizeSp=0）
        val fresh = WidgetPlacement(WidgetCatalog.CUSTOM_TEXT, 0.4f, 0.4f, 1f, WidgetCatalog.STYLE_DEFAULT, uid = "2")
        val preview = customTextPreviewSpec("示例文本", v)
        assertEquals(fresh.customTextSpec(v).maxLines, preview.maxLines)
        assertEquals(0, preview.fontSp)
        // 预览的 fontScale 也接住：系统字体调大时货架示例按同一口径出行数，
        // 否则货架里看着完整、拿到画布上就被裁（两处不一致）。
        assertEquals(
            customTextMaxLines(v, 0, 0f, 1f, 1.3f),
            customTextPreviewSpec("示例文本", v, fontScale = 1.3f).maxLines,
        )
        assertTrue(
            "字体调大后预览行数必须变少",
            customTextPreviewSpec("示例文本", v, fontScale = 1.3f).maxLines < preview.maxLines,
        )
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
            // music 类目是 music-player 新增的货架行（最小组件投影内核那份播放态）
            listOf("clock", "calendar", "weather", "games", "location", "diary", "notes", "affection", "music", "custom_text"),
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
