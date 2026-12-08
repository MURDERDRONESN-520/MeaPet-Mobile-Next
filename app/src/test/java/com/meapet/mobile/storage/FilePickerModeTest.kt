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

package com.meapet.mobile.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * built-in-file-picker 的选路反证（人裁 2026-12-07）。
 *
 * 钉的是**决策表**：开关 × 本机 API × 授权态 → 走哪条路。
 * 这块是纯函数（判定注入），所以不需要 Robolectric——也正因为它是注入的，
 * 才测得到「API 不够」「没授权」这两态在 JVM 上成立（Robolectric 4.18 没有
 * isExternalStorageManager 的开关位，真读态归真机）。
 */
class FilePickerModeTest {

    private val api30 = FilePickerMode.MIN_API_ALL_FILES_ACCESS

    @Test
    fun `开关开且API与授权都齐才走内置`() {
        assertEquals(FilePickerRoute.BUILTIN, FilePickerMode.decide(enabled = true, apiLevel = api30, hasAllFilesAccess = true))
        assertEquals(FilePickerRoute.BUILTIN, FilePickerMode.decide(enabled = true, apiLevel = 36, hasAllFilesAccess = true))
    }

    /** 默认（开关关）一字不改地走 SAF——这是「SAF 本身设计足够优秀、不撤它」的代码形状。 */
    @Test
    fun `开关关永远走SAF`() {
        for (api in listOf(26, 29, api30, 33, 36)) {
            for (granted in listOf(true, false)) {
                assertEquals(
                    "api=$api granted=$granted 时开关关应走 SAF",
                    FilePickerRoute.SAF,
                    FilePickerMode.decide(enabled = false, apiLevel = api, hasAllFilesAccess = granted),
                )
            }
        }
    }

    /** 开了开关但本机 API < 30：内置路不存在，退 SAF 而非卡在缺权限。 */
    @Test
    fun `API不够时内置路不存在退SAF`() {
        for (api in listOf(26, 27, 28, 29)) {
            assertEquals(
                "api=$api 应退 SAF",
                FilePickerRoute.SAF,
                FilePickerMode.decide(enabled = true, apiLevel = api, hasAllFilesAccess = true),
            )
            assertFalse("api=$api 不该被当成支持该权限", FilePickerAccess.supported(api))
        }
        assertTrue("API 30 起该权限存在", FilePickerAccess.supported(api30))
    }

    /** 授权没到手（用户在设置页拒了或还没开）：退 SAF，功能不硬拦。 */
    @Test
    fun `未授权时退SAF不硬拦`() {
        assertEquals(
            FilePickerRoute.SAF,
            FilePickerMode.decide(enabled = true, apiLevel = 36, hasAllFilesAccess = false),
        )
    }

    @Test
    fun `内置可用性判据是API与授权同时成立`() {
        assertTrue(FilePickerMode.builtinUsable(api30, true))
        assertFalse(FilePickerMode.builtinUsable(api30, false))
        assertFalse(FilePickerMode.builtinUsable(29, true))
        assertFalse(FilePickerMode.builtinUsable(29, false))
    }
}
