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

package com.meapet.mobile.ui.screen.settings

import com.meapet.mobile.viewmodel.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 设置本地编辑态的「脏字段」语义（llz 2faf81d 同类修复）：
 * 备份导入在页面背后替换设置时，未编辑字段跟随新值、用户正在编辑的字段保持不动，
 * 且离开页面只写回 dirty 字段，避免把旧副本盖到刚导入的新值上。
 */
class SettingsLocalStateTest {

    private fun state(
        apiKey: String = "old-key",
        model: String = "old-model",
        apiUrl: String = "old-url",
        webSearchCustomEndpoint: String = "",
    ) = SettingsUiState(
        apiKey = apiKey,
        model = model,
        apiUrl = apiUrl,
        webSearchCustomEndpoint = webSearchCustomEndpoint,
    )

    @Test
    fun `未编辑字段跟随导入后的新 state`() {
        val local = SettingsLocalState(state())
        local.syncFrom(state(apiKey = "imported-key", model = "imported-model"), "")

        assertEquals("imported-key", local.apiKey)
        assertEquals("imported-model", local.model)
    }

    @Test
    fun `用户编辑过的字段不被导入覆盖`() {
        val local = SettingsLocalState(state())
        local.updateApiKey("user-typing")

        local.syncFrom(state(apiKey = "imported-key"), "")

        assertEquals("user-typing", local.apiKey)
    }

    @Test
    fun `initWebSearchKeys 不置脏，仍可被外部同步`() {
        val local = SettingsLocalState(state())
        local.initWebSearchKeys(anySearchKey = "")

        local.syncFrom(state(), anySearchKey = "imported-any")

        assertEquals("imported-any", local.webSearchAnySearchKey)
    }

    @Test
    fun `编辑过的 AnySearch key 不被外部同步覆盖`() {
        val local = SettingsLocalState(state())
        local.updateAnySearchKey("user-key")

        local.syncFrom(state(), anySearchKey = "imported-any")

        assertEquals("user-key", local.webSearchAnySearchKey)
    }

    @Test
    fun `自定义档配置未编辑时跟随导入_编辑后不被覆盖`() {
        val local = SettingsLocalState(state())
        local.syncFrom(
            state(webSearchCustomEndpoint = "https://imported.search/v1"),
            anySearchKey = "",
            customKey = "imported-key",
        )

        assertEquals("https://imported.search/v1", local.webSearchCustomEndpoint)
        assertEquals("imported-key", local.webSearchCustomKey)

        local.updateCustomEndpoint("https://user.search/v1")
        local.updateCustomKey("user-key")
        local.syncFrom(
            state(webSearchCustomEndpoint = "https://imported.search/v1"),
            anySearchKey = "",
            customKey = "imported-key",
        )

        assertEquals("https://user.search/v1", local.webSearchCustomEndpoint)
        assertEquals("user-key", local.webSearchCustomKey)
    }
}
