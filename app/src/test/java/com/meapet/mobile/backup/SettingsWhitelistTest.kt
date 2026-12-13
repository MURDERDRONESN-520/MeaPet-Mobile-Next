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

package com.meapet.mobile.backup

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.meapet.mobile.settings.BackupExportKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SettingsWhitelistTest {

    // MutablePreferences 的写入口是 operator set（javap 实证：无 put）
    private fun snapshot(): Preferences = mutablePreferencesOf().apply {
        this[stringPreferencesKey("api_url")] = "https://example.test/v1"
        this[stringPreferencesKey("model")] = "某模型"
        this[stringPreferencesKey("protocol")] = "openai-completions"
        this[stringPreferencesKey("reasoning_effort")] = "medium"
        // multi-provider：非 key 配置随设置包走；key 走凭证包
        this[stringPreferencesKey("providers_json")] = "[{\"id\":\"p1\",\"apiUrl\":\"https://example.test/v1\"}]"
        this[stringPreferencesKey("system_prompt")] = "包含\"引号\"与换行\n的长文本"
        this[stringPreferencesKey("theme_mode")] = "dark"
        this[stringPreferencesKey("color_preset")] = "ocean"
        this[stringPreferencesKey("click_poetry_search_keywords")] = "春风,明月"
        this[stringPreferencesKey("avatar")] = "喵"
        this[stringPreferencesKey("update_check_url")] =
            "https://api.github.com/repos/example/my-fork/releases/latest"
        this[intPreferencesKey("max_tokens")] = 4096
        this[intPreferencesKey("context_window_tokens")] = 128000
        this[intPreferencesKey("summary_interval")] = 10
        this[doublePreferencesKey("temperature")] = 0.7
        this[doublePreferencesKey("chat_bubble_alpha")] = 0.85
        this[doublePreferencesKey("wallpaper_blur")] = 0.3
        this[doublePreferencesKey("tts_length_scale")] = 1.25
        // 摆位偏移（2026-11-04 进白名单）。0.1f 是刻意挑的：它是最容易在 Double 上回不来的一类值
        this[floatPreferencesKey("pet_offset_x")] = 0.1f
        this[floatPreferencesKey("pet_offset_y")] = -0.62f
        this[floatPreferencesKey("pet_scale")] = 0.5259f
        this[booleanPreferencesKey("enable_memory")] = true
        this[booleanPreferencesKey("enable_auto_summary")] = false
        this[booleanPreferencesKey("enable_dynamic_color")] = true
        this[booleanPreferencesKey("enable_auto_update_check")] = false
        this[booleanPreferencesKey("enable_click_poetry")] = true
        this[booleanPreferencesKey("enable_click_poetry_search")] = false
        this[booleanPreferencesKey("tts_main_enabled")] = true
        this[booleanPreferencesKey("tts_overlay_enabled")] = false
        // unified-ack-gates：日记生成启用布尔入包（用户定过的偏好，换机不该回出厂默认）
        this[booleanPreferencesKey("enable_diary_generation")] = false
        // daily-opening-story：开场白开关 + 订阅源列表（换行分隔原文）入包
        this[booleanPreferencesKey("enable_daily_opening")] = false
        this[stringPreferencesKey("daily_opening_rss_urls")] =
            "https://example.test/feed\nhttps://example.test/q?a=1,2"
        // beta 后偏好键（2026-11-25 人裁入包）：用户填的偏好，官方拿不到，换机须跟走。
        // 双搜索 key 与 api_key 已按同日裁决单列为「凭证」类别，不在设置包里。
        this[stringPreferencesKey("web_search_provider")] = "anysearch"
        this[stringPreferencesKey("memory_mode")] = "AUTO"
        this[stringPreferencesKey("gomoku_style")] = "BALANCED"
        this[intPreferencesKey("game_ai_pace")] = 2
        this[intPreferencesKey("go_board_size")] = 19
        this[intPreferencesKey("affection")] = 42
        // 敏感/排除键——快照里存在也必须被挡在包外
        this[stringPreferencesKey("api_key")] = "sk-SECRET-勿入包"
        this[stringPreferencesKey("wallpaper_path")] = "/data/user/0/x/files/wallpaper/wallpaper_1.jpg"
        this[booleanPreferencesKey("developer_mode_enabled")] = true
        this[booleanPreferencesKey("click_poetry_privacy_acked")] = true
        this[booleanPreferencesKey("click_poetry_search_privacy_acked")] = true
        this[booleanPreferencesKey("knowledge_cloud_sweep_acked")] = true
        this[booleanPreferencesKey("knowledge_gen_acked")] = true
        // 开场白：告知进度与运行日期都不是偏好，不入包（与既有 *_ACKED 同口径）
        this[booleanPreferencesKey("daily_opening_acked")] = true
        this[stringPreferencesKey("opening_last_date")] = "2026-12-03"
        this[booleanPreferencesKey("first_launch")] = false
        this[intPreferencesKey("exchange_count")] = 7
        this[intPreferencesKey("click_poetry_probability")] = 55
        this[intPreferencesKey("click_poetry_search_probability")] = 44
        // 2026-12-07 严格口径：白名单每个键都给一个值（已有特定值的不覆盖），
        // 让 roundtrip 测试逐键验证「导出→导入=同一份设置」，包括 LONG / STRING_SET 两条新通道。
        BackupExportKeys.STRING.forEach { if (this[stringPreferencesKey(it)] == null) this[stringPreferencesKey(it)] = "s-$it" }
        BackupExportKeys.INT.forEach { if (this[intPreferencesKey(it)] == null) this[intPreferencesKey(it)] = 42 }
        BackupExportKeys.DOUBLE.forEach { if (this[doublePreferencesKey(it)] == null) this[doublePreferencesKey(it)] = 0.5 }
        BackupExportKeys.FLOAT.forEach { if (this[floatPreferencesKey(it)] == null) this[floatPreferencesKey(it)] = 0.25f }
        BackupExportKeys.LONG.forEach { if (this[longPreferencesKey(it)] == null) this[longPreferencesKey(it)] = 123456L }
        BackupExportKeys.STRING_SET.forEach { if (this[stringSetPreferencesKey(it)] == null) this[stringSetPreferencesKey(it)] = setOf("a", "b") }
        BackupExportKeys.BOOL.forEach { if (this[booleanPreferencesKey(it)] == null) this[booleanPreferencesKey(it)] = true }
    }

    @Test
    fun whitelist_matchesTheKeyCountSentinel() {
        assertEquals(SettingsWhitelist.KEY_COUNT, SettingsWhitelist.keys().size)
        assertEquals(
            SettingsWhitelist.KEY_COUNT.toLong(),
            SettingsWhitelist.keys().map { it.name }.distinct().size.toLong()
        )
    }

    /**
     * 2026-12-07 严格口径：仅敏感项（api_key 类、两条取诗隐私确认态）不进设置包——
     * 它们走独立类别、默认不勾选。开发者选项 / 同意态 / 运行进度 / 设备绑定档位此前虽被 G4 排除，
     * 现已按「不能从官方获取即用户数据」全部入包。
     */
    @Test
    fun export_excludesOnlySensitiveKeys() {
        val text = SettingsWhitelist.encodeFrom(snapshot())
        for (forbidden in listOf(
            "api_key", "click_poetry_privacy_acked", "click_poetry_search_privacy_acked",
        )) {
            assertFalse("敏感键泄漏进包: $forbidden", text.contains(forbidden))
        }
        // 此前排除、现按严格口径入包的键必须真的在包里
        for (included in listOf(
            "wallpaper_path", "developer_mode_enabled", "first_launch", "exchange_count",
            "click_poetry_probability", "opening_last_date", "widgets", "first_chat_date", "region",
        )) {
            assertTrue("用户数据应入包: $included", text.contains(included))
        }
        assertTrue(text.contains("https://example.test/v1"))
        assertTrue(text.contains("春风,明月"))
    }

    /**
     * 头像一格存两档：文本档整值进包（那是用户配置），图片档的值是**本机绝对路径**——
     * 原样进包等于把路径交给拿到包的人，还会让新机器指着不存在的文件。
     * 所以导出侧只留 `image:` 标记，全路径由 AVATAR 类别落地后回写。
     */
    @Test
    fun export_dropsDevicePathFromAvatarImageMode() {
        val withPrefix = mutablePreferencesOf().apply {
            this[stringPreferencesKey("avatar")] =
                SettingsWhitelist.IMAGE_PREFIX + "/data/user/0/x/files/avatar/avatar_1793898721.png"
        }
        val textMode = mutablePreferencesOf().apply {
            this[stringPreferencesKey("avatar")] = "喵"
        }

        val imageText = SettingsWhitelist.encodeFrom(withPrefix)
        assertTrue("图片档要留下档位标记: $imageText", imageText.contains(SettingsWhitelist.IMAGE_PREFIX))
        assertFalse("本机路径不该进包: $imageText", imageText.contains("avatar_1793898721"))

        assertTrue("文本档整值进包", SettingsWhitelist.encodeFrom(textMode).contains("喵"))
    }

    /**
     * system_prompt 是「出厂/自定义」两档：出厂变体不入包（缺键 = 出厂跟随语言，
     * 目标机按自己的语言变体取，i18n L4-B）；自定义值整值进包，逐位回来。
     */
    @Test
    fun export_dropsFactoryPersonaKeepsCustom() {
        for (variant in com.meapet.mobile.i18n.PersonaTexts.DEFAULTS.values) {
            val snapshot = mutablePreferencesOf().apply {
                this[stringPreferencesKey("system_prompt")] = variant
            }
            val text = SettingsWhitelist.encodeFrom(snapshot)
            assertFalse("出厂变体不该进包（${variant.take(12)}…）", text.contains("system_prompt"))
        }

        val custom = "你是测试人设，语气随意。"
        val customSnapshot = mutablePreferencesOf().apply {
            this[stringPreferencesKey("system_prompt")] = custom
        }
        val back = SettingsWhitelist.decodeTo(SettingsWhitelist.encodeFrom(customSnapshot))
        assertEquals(custom, back[stringPreferencesKey("system_prompt")])
    }

    @Test
    fun roundtrip_preservesAllWhitelistedValues() {
        val text = SettingsWhitelist.encodeFrom(snapshot())
        val back = SettingsWhitelist.decodeTo(text)
        assertEquals("https://example.test/v1", back[stringPreferencesKey("api_url")])
        assertEquals("包含\"引号\"与换行\n的长文本", back[stringPreferencesKey("system_prompt")])
        assertEquals(4096, back[intPreferencesKey("max_tokens")])
        assertEquals("W 丢了会退回保守默认，症状是新机器上它记不住细节", 128000, back[intPreferencesKey("context_window_tokens")])
        assertEquals(0.7, back[doublePreferencesKey("temperature")]!!, 0.0)
        assertEquals(0.85, back[doublePreferencesKey("chat_bubble_alpha")]!!, 0.0)
        assertEquals(true, back[booleanPreferencesKey("enable_click_poetry")])
        assertTrue("白名单键应全部回得", SettingsWhitelist.keys().all { back.contains(it) })
    }

    /**
     * beta 后偏好键（2026-11-25 人裁）：入包判据是「只有能从官方重新获取的才不进」，
     * 这些用户偏好必须跟人走；三格凭证 key 单列为独立类别，不在设置包里。
     */
    @Test
    fun roundtrip_betaAddedUserSettingsAreIncluded() {
        val text = SettingsWhitelist.encodeFrom(snapshot())
        val back = SettingsWhitelist.decodeTo(text)
        assertEquals("anysearch", back[stringPreferencesKey("web_search_provider")])
        assertEquals("AUTO", back[stringPreferencesKey("memory_mode")])
        assertEquals("BALANCED", back[stringPreferencesKey("gomoku_style")])
        assertEquals(2, back[intPreferencesKey("game_ai_pace")])
        assertEquals(19, back[intPreferencesKey("go_board_size")])
        assertEquals(42, back[intPreferencesKey("affection")])
        // 凭证 key 归「凭证」独立类别，设置包一律不带；复用开关是布尔、归设置包
        assertFalse("api_key 不在设置包", text.contains("sk-SECRET-勿入包"))
    }

    /**
     * 凭证类别（人裁 2026-11-25「所有 Key 单列一个集合，与设置、记忆平级」）：
     * 主 api_key 与 AnySearch key 进凭证包、逐格回读；非凭证键整包拒绝。
     * DeepSeek 已改为布尔复用开关、不进凭证包。
     */
    @Test
    fun credentials_roundtripAndRejectForeignKeys() {
        val creds = mutablePreferencesOf().apply {
            this[stringPreferencesKey("api_key")] = "sk-MAIN"
            this[stringPreferencesKey("web_search_anysearch_key")] = "sk-SEARCH-AS"
            this[stringPreferencesKey("model")] = "不该进凭证包"
        }
        val text = SettingsWhitelist.encodeCredentials(creds)
        val back = SettingsWhitelist.decodeCredentials(text)
        assertEquals("sk-MAIN", back[stringPreferencesKey("api_key")])
        assertEquals("sk-SEARCH-AS", back[stringPreferencesKey("web_search_anysearch_key")])
        assertFalse("非凭证键不进凭证包", text.contains("不该进凭证包"))
        try {
            SettingsWhitelist.decodeCredentials("""{"model":"m"}""")
            fail("凭证包含非凭证键竟然被放行")
        } catch (expected: ManifestRejectException) {
            assertTrue(expected.message!!.contains("model"))
        }
    }

    @Test
    fun decode_nonWhitelistedKey_rejects() {
        val text = """{"api_key":"sk-evil","model":"m"}"""
        try {
            SettingsWhitelist.decodeTo(text)
            fail("非白名单键竟然被放行")
        } catch (expected: ManifestRejectException) {
            assertTrue(expected.message!!.contains("api_key"))
        }
    }

    /**
     * Float 必须**逐位**回来。
     *
     * 走 `primitive.double` 再 `toFloat()` 的那版实现，0.1f 会先被展成
     * 0.10000000149011612 再收窄——不保证落回原值。偏移是每帧累加的量，
     * 一次导入丢一点虽然看不出来，但那是把"导出→导入=同一份设置"这条等式改成近似。
     */
    @Test
    fun floatKeysRoundTripBitForBit() {
        val text = SettingsWhitelist.encodeFrom(snapshot())
        val back = SettingsWhitelist.decodeTo(text)
        val x = back[floatPreferencesKey("pet_offset_x")]
        val y = back[floatPreferencesKey("pet_offset_y")]
        assertEquals(0.1f, x!!, 0f)
        assertEquals(-0.62f, y!!, 0f)
        assertTrue("必须逐位相等，不是近似", x == 0.1f && y == -0.62f)
    }

    /**
     * 每形象校准偏移 `pet_calib_<选中值>_x/_y`（pet-hitbox-debt）是**动态派生键**：
     * 它不进固定清单（哨兵键数不变），但按前缀收进设置包、按前缀放行导入——
     * 与凭证侧 provider_key_<id> 同一形态。
     *
     * 这里钉三件事：派生键往返逐位回来（含负值与 0.1f 这类易失真值）、
     * 哨兵键数不受派生键影响、派生键**不**被 keys() 认成白名单固定键。
     */
    @Test
    fun petCalibDerivedKeys_roundTripAndDoNotInflateSentinel() {
        val withCalib = mutablePreferencesOf().apply {
            // 派生键与固定键混在同一份快照里，验证两条通道在同一包里互不干扰
            this[stringPreferencesKey("model")] = "某模型"
            this[floatPreferencesKey("pet_offset_x")] = 0.1f
            this[floatPreferencesKey("pet_calib_live2d-1700000000000_x")] = 0.1f
            this[floatPreferencesKey("pet_calib_live2d-1700000000000_y")] = -0.062f
            this[floatPreferencesKey("pet_calib_builtin_x")] = 0f
            this[floatPreferencesKey("pet_calib_png-1700000000001_y")] = 0.35f
        }
        val text = SettingsWhitelist.encodeFrom(withCalib)
        val back = SettingsWhitelist.decodeTo(text)
        assertEquals(0.1f, back[floatPreferencesKey("pet_calib_live2d-1700000000000_x")]!!, 0f)
        assertEquals(-0.062f, back[floatPreferencesKey("pet_calib_live2d-1700000000000_y")]!!, 0f)
        assertEquals(0f, back[floatPreferencesKey("pet_calib_builtin_x")]!!, 0f)
        assertEquals(0.35f, back[floatPreferencesKey("pet_calib_png-1700000000001_y")]!!, 0f)

        // 派生键数量再多也不动哨兵：keys() 只映射固定清单
        assertEquals(SettingsWhitelist.KEY_COUNT, SettingsWhitelist.keys().size)
        assertTrue(
            "派生键不该被 keys() 认成固定白名单键",
            SettingsWhitelist.keys().none { it.name.startsWith("pet_calib_") }
        )
    }
}
