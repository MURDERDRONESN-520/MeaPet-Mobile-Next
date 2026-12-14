/*
 * Copyright (c) 2026 llz121517
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.meapet.mobile.backup

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 退役备份键的导入口径（merge-mea-pet-mobile-n：新手引导整套删除）。
 *
 * `decodeTo` 对**不认识的键**是整包拒绝——这对「新包进旧版」是有意的严格，
 * 但「旧包进新版」不能受害：1.10.0 及更早的导出包里带着 `onboarding_stage` /
 * `onboarding_open_count`，那两个键已随引导连根删。若按未知键处理，
 * 用户手上的真实备份包在新版本上就导不进来。
 *
 * 钉住两件事：① 旧包带退役键 → 导入成功且那些键不写回；② 别的未知键仍然整包拒——
 * 宽容只给登记过的退役键，不给任意脏键。
 */
class RetiredSettingsKeysImportTest {

    private fun legacyPackageJson(): String =
        """{"model":"某模型","onboarding_stage":2,"onboarding_open_count":5,"pet_texture_max_edge":2048}"""

    @Test
    fun 旧备份包带退役引导键仍可导入且不写回() {
        val back = SettingsWhitelist.decodeTo(legacyPackageJson())
        // 正常键照常落回
        assertEquals("某模型", back[stringPreferencesKey("model")])
        assertEquals(2048, back[intPreferencesKey("pet_texture_max_edge")]!!.toInt())
        // 退役键不写回：既不写 DataStore，也不被 keys() 认成白名单
        assertNull(back[intPreferencesKey("onboarding_stage")])
        assertNull(back[intPreferencesKey("onboarding_open_count")])
    }

    @Test
    fun 旧导出包带退役DLC装载键仍可导入且不写回() {
        // dlc-as-plain-import 步 1：三条改名键的旧名进 RETIRED_KEYS；
        // 步 2：无新名的装载键 dlc_local_screen_enabled 也登记在此；
        // 步 6：toolbox 两键（能力内置、不留开关）同样登记——1.10 前后的包同时带这几条。
        // 用户在用值由 SettingsManager.migrateDlcKeyNames() 搬进新名；旧包里的旧名只需不炸导入。
        val legacy = """{"model":"某模型","dlc_asr_enabled":false,"dlc_embedding_enabled":false,""" +
            """"dlc_translation_enabled":false,"dlc_local_screen_enabled":false,""" +
            """"dlc_toolbox_imported":true,"dlc_toolbox_enabled":false}"""
        val back = SettingsWhitelist.decodeTo(legacy)
        assertEquals("某模型", back[stringPreferencesKey("model")])
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_asr_enabled")])
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_embedding_enabled")])
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_translation_enabled")])
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_local_screen_enabled")])
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_toolbox_imported")])
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_toolbox_enabled")])
    }

    /**
     * 1.10 那个包带旧装载键、也带 OCR 子开关（后者仍在白名单）：
     * 导入后 OCR 照落、装载键缺席——升级后这一路的开关只剩子开关自己，旧包不把它带回来。
     */
    @Test
    fun 旧包的OCR子开关照导入而装载键不落回() {
        val legacy = """{"model":"某模型","dlc_local_screen_enabled":false,"screen_ocr_enabled":true}"""
        val back = SettingsWhitelist.decodeTo(legacy)
        assertEquals(
            "OCR 子开关在白名单，必须落回",
            true, back[androidx.datastore.preferences.core.booleanPreferencesKey("screen_ocr_enabled")],
        )
        assertNull(back[androidx.datastore.preferences.core.booleanPreferencesKey("dlc_local_screen_enabled")])
    }

    @Test
    fun 未登记的未知键仍然整包拒收() {
        val dirty = """{"model":"某模型","some_future_key":1}"""
        try {
            SettingsWhitelist.decodeTo(dirty)
            org.junit.Assert.fail("未登记的未知键竟然被放行")
        } catch (expected: ManifestRejectException) {
            // 预期：宽容只覆盖 RETIRED_KEYS，不放开任意脏键
        }
    }
}
