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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * widget-appearance-tuning 的反证（JVM 半边，六项中的五项）。
 *
 * 每项对应提案 §2 反证表的一行（真机项「透明度两端可读」另由真机 + tools/contrast_check.py 验，
 * 本文件不冒充）。数据层是纯函数，可直接断言；渲染层读外观由 compose 编译 + 真机验收兜。
 */
class WidgetAppearanceTest {

    private fun placement(
        id: String,
        style: String = WidgetCatalog.defaultStyleOf(id)!!,
        uid: String = "",
        fontSp: Int = 0,
        color: Int = 0,
        alpha: Float = WidgetCatalog.UNSET_BACKGROUND_ALPHA,
        ratio: Float = 0f,
    ) = WidgetPlacement(
        id = id, x = 0.5f, y = 0.5f, scale = 1f, style = style, uid = uid,
        fontSizeSp = fontSp, textColorArgb = color, backgroundAlpha = alpha, boxRatio = ratio,
    )

    /** ① 外观两族按类目声明吃：颜色/透明度全类目，字号/比例只 custom_text（人裁 2026-12-08 收紧）。 */
    @Test
    fun `颜色透明度全类目吃、字号比例只备忘吃`() {
        val ids = listOf(
            WidgetCatalog.CLOCK, WidgetCatalog.WEATHER, WidgetCatalog.CALENDAR,
            WidgetCatalog.DIARY, WidgetCatalog.NOTES, WidgetCatalog.AFFECTION,
            WidgetCatalog.LOCATION, WidgetCatalog.GAMES, WidgetCatalog.CUSTOM_TEXT,
        )
        val textTuning = listOf(WidgetCatalog.CUSTOM_TEXT)
        ids.forEach { id ->
            val raw = placement(id, fontSp = 22, color = 0xFFFF0000.toInt(), alpha = 0.5f, ratio = 2f)
            val out = WidgetCatalog.sanitize(listOf(raw)).single()
            assertEquals("$id 颜色应保留", 0xFFFF0000.toInt(), out.textColorArgb)
            assertEquals("$id 透明度应保留", 0.5f, out.backgroundAlpha, 0f)
            if (id in textTuning) {
                assertEquals("$id 字号应保留", 22, out.fontSizeSp)
                assertEquals("$id 比例应保留", 2f, out.boxRatio, 0f)
            } else {
                assertEquals("$id 字号归零（靠缩放调大小）", 0, out.fontSizeSp)
                assertEquals("$id 比例归零（形状由变体定）", 0f, out.boxRatio, 0f)
            }
        }
    }

    /** ② 旧摆位表升级外观不变：四项外观字段全哨兵，渲染解析成落地前默认值。 */
    @Test
    fun `旧表升级外观逐项不变`() {
        val old = placement(WidgetCatalog.CLOCK)
        val out = WidgetCatalog.sanitize(listOf(old)).single()
        assertEquals(0, out.fontSizeSp)
        assertEquals(0, out.textColorArgb)
        assertEquals(WidgetCatalog.UNSET_BACKGROUND_ALPHA, out.backgroundAlpha, 0f)
        assertEquals(0f, out.boxRatio, 0f)
        // 渲染解析：字号 0→默认档（备忘 14sp），透明度哨兵→0.82f，颜色 0→跟随主题（null 由渲染层判）
        assertEquals(WidgetCatalog.CUSTOM_TEXT_DEFAULT_FONT_SP, WidgetCatalog.resolvedFontSizeSp(out.fontSizeSp))
        assertEquals(WidgetCatalog.DEFAULT_BACKGROUND_ALPHA, WidgetCatalog.resolvedBackgroundAlpha(out.backgroundAlpha), 0f)
    }

    /** ③ 改字号/颜色/透明度不产生「同组件两条」——dedupeKey 不含外观。 */
    @Test
    fun `改外观不产生同组件两条重复`() {
        val base = placement(WidgetCatalog.CLOCK)
        val tuned = base.copy(fontSizeSp = 22, textColorArgb = 0xFF0000FF.toInt(), backgroundAlpha = 0.3f)
        assertEquals("外观不进 dedupeKey", base.dedupeKey, tuned.dedupeKey)
        assertEquals(1, WidgetCatalog.sanitize(listOf(base, tuned)).size)
        assertEquals("key 也不含外观", base.key, tuned.key)
    }

    /** ④ 比例泛化不破几何：面积守恒成立，哨兵 0 保持变体默认形状（几何函数与存储门独立）。 */
    @Test
    fun `比例泛化面积守恒且哨兵保持默认`() {
        val variant = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        val original = baseSizeDpOf(variant, 0f)
        assertEquals(variant.baseWidthDp, original.first, 0f)
        assertEquals(variant.baseHeightDp, original.second, 0f)
        val tuned = baseSizeDpOf(variant, 2f)
        assertEquals("宽高比应为 2:1", 2f, tuned.first / tuned.second, 0.01f)
        assertEquals(
            "面积守恒",
            variant.baseWidthDp * variant.baseHeightDp,
            tuned.first * tuned.second,
            0.01f,
        )
        assertNotEquals("换比例必须真的换形状", original, tuned)
        // 不吃比例的类目：sanitize 归零后 baseSizeDp 就是变体默认形状（见 WidgetModelTest 同名断言）
        val clock = WidgetCatalog.variant(WidgetCatalog.CLOCK, WidgetCatalog.STYLE_DIGITAL)!!
        assertEquals(clock.baseWidthDp * clock.baseHeightDp, baseSizeDpOf(clock, 0f).let { it.first * it.second }, 0.01f)
    }

    /** ⑥ 字号脱离 scale：行数按盒高算，字号由 fontSp 决定；捏合 scale 只改盒不改字号。 */
    @Test
    fun `字号脱离scale且夹轨生效`() {
        val variant = WidgetCatalog.variant(WidgetCatalog.CUSTOM_TEXT, WidgetCatalog.STYLE_DEFAULT)!!
        val small = WidgetCatalog.clampFontSizeStored(10)
        val big = WidgetCatalog.clampFontSizeStored(32)
        assertEquals(10, small)
        assertEquals(32, big)
        assertTrue("字号越大行数越少", customTextMaxLines(variant, big, 0f, 1f) < customTextMaxLines(variant, small, 0f, 1f))
        assertTrue("盒越大行数越多", customTextMaxLines(variant, small, 0f, 2f) > customTextMaxLines(variant, small, 0f, 1f))
        assertEquals("字号哨兵展开成默认档", WidgetCatalog.CUSTOM_TEXT_DEFAULT_FONT_SP, WidgetCatalog.resolvedFontSizeSp(0))
        assertEquals("超大字号夹到上限", WidgetCatalog.CUSTOM_TEXT_MAX_FONT_SP, WidgetCatalog.clampFontSizeStored(999))
    }

    /** 夹轨：颜色任意 32 位合法；透明度合法轨 0..1，负数归「未选」哨兵（0f 是真档不是哨兵）。 */
    @Test
    fun `外观字段夹轨`() {
        assertEquals(0, WidgetCatalog.clampTextColorStored(0))
        assertEquals(Int.MIN_VALUE, WidgetCatalog.clampTextColorStored(Int.MIN_VALUE))
        assertEquals(-1, WidgetCatalog.clampTextColorStored(-1))
        // 0f 是「百分之 0」全透明真档，不再当哨兵（人裁 2026-12-08）
        assertEquals(0f, WidgetCatalog.clampBackgroundAlphaStored(0f), 0f)
        assertEquals("渲染侧 0f 就是全透明", 0f, WidgetCatalog.resolvedBackgroundAlpha(0f), 0f)
        // 负数在合法域里没有语义：一律归「未选」哨兵，渲染成 0.82f
        assertEquals(WidgetCatalog.UNSET_BACKGROUND_ALPHA, WidgetCatalog.clampBackgroundAlphaStored(-1f), 0f)
        assertEquals(WidgetCatalog.UNSET_BACKGROUND_ALPHA, WidgetCatalog.clampBackgroundAlphaStored(-5f), 0f)
        assertEquals("哨兵渲染成落地前的 0.82f",
            WidgetCatalog.DEFAULT_BACKGROUND_ALPHA, WidgetCatalog.resolvedBackgroundAlpha(WidgetCatalog.UNSET_BACKGROUND_ALPHA), 0f)
        assertEquals("下界已是 0f，0.01f 原样保留", 0.01f, WidgetCatalog.clampBackgroundAlphaStored(0.01f), 0f)
        assertEquals(WidgetCatalog.MAX_BACKGROUND_ALPHA, WidgetCatalog.clampBackgroundAlphaStored(5f), 0f)
        assertEquals(0.6f, WidgetCatalog.clampBackgroundAlphaStored(0.6f), 0f)
    }

    /**
     * 序列化键换轨的兼容钉：旧键 `backgroundAlpha` 写的 0.0 意为「未选」，
     * 新键 `backgroundOpacity` 缺失 → 落哨兵 → 老外观不变（该能力未发布过，旧 JSON 脱落即可）。
     */
    @Test
    fun `旧键透明度落哨兵老外观不变`() {
        val legacyJson = """[{"id":"clock","x":0.5,"y":0.5,"scale":1.0,"style":"digital","backgroundAlpha":0.0}]"""
        val out = WidgetJson.decode(legacyJson).single()
        assertEquals(WidgetCatalog.UNSET_BACKGROUND_ALPHA, out.backgroundAlpha, 0f)
        assertEquals("读回即落地前的外观",
            WidgetCatalog.DEFAULT_BACKGROUND_ALPHA, WidgetCatalog.resolvedBackgroundAlpha(out.backgroundAlpha), 0f)
        // 新键写的是真档：0% 落盘读回仍是 0%，不会被误判成未选
        val tuned = placement(WidgetCatalog.CLOCK, alpha = 0f)
        val decoded = WidgetJson.decode(WidgetJson.encode(listOf(tuned))).single()
        assertEquals("0% 全透明往返无损", 0f, decoded.backgroundAlpha, 0f)
    }

    /** JSON 往返：四项外观字段跟着摆位表一起落盘、读回无损（用吃全两族的备忘验）。 */
    @Test
    fun `外观字段随JSON往返无损`() {
        val w = placement(WidgetCatalog.CUSTOM_TEXT, uid = "1", fontSp = 18, color = 0xFF00FF00.toInt(), alpha = 0.4f, ratio = 1.5f)
        val encoded = WidgetJson.encode(listOf(w))
        val decoded = WidgetJson.decode(encoded)
        assertEquals(w, decoded.single())
    }
}
