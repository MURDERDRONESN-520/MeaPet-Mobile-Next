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

package com.meapet.mobile.live2d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** 表情改名：名称校验、模型键、持久化读写与清除（Robolectric 提供真实文件与 org.json）。 */
@RunWith(RobolectricTestRunner::class)
class PetExpressionAliasesTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun modelKey_maps_dirs_to_id_and_assets_to_builtin() {
        assertEquals("live2d-1704000000000", PetExpressionAliases.modelKey("/data/user/0/app/files/pet/live2d-1704000000000/"))
        assertEquals("live2d-1704000000000", PetExpressionAliases.modelKey("/data/user/0/app/files/pet/live2d-1704000000000"))
        // 内置模型在 assets 里（相对路径）→ builtin
        assertEquals(PetExpressionAliases.BUILTIN_KEY, PetExpressionAliases.modelKey("live2d/mea_live2d"))
    }

    @Test
    fun name_validation_rejects_marker_breaking_chars() {
        assertTrue(PetExpressionAliases.isValidName("微笑"))
        assertTrue(PetExpressionAliases.isValidName("  惊讶  ")) // 两端空白会被 trim
        assertTrue(PetExpressionAliases.isValidName("x".repeat(PetExpressionAliases.MAX_NAME_LEN)))
        assertFalse(PetExpressionAliases.isValidName(""))
        assertFalse(PetExpressionAliases.isValidName("   "))
        assertFalse(PetExpressionAliases.isValidName("x".repeat(PetExpressionAliases.MAX_NAME_LEN + 1)))
        // 会破坏（/名称）标记的字符
        assertFalse(PetExpressionAliases.isValidName("惊/讶"))
        assertFalse(PetExpressionAliases.isValidName("惊／讶"))
        assertFalse(PetExpressionAliases.isValidName("惊(讶"))
        assertFalse(PetExpressionAliases.isValidName("惊）讶"))
        assertFalse(PetExpressionAliases.isValidName("惊\n讶"))
    }

    @Test
    fun displayName_prefers_alias() {
        assertEquals("害羞", PetExpressionAliases.displayName("害羞", "脸红"))
        assertEquals("脸红", PetExpressionAliases.displayName(null, "脸红"))
        assertEquals("脸红", PetExpressionAliases.displayName("   ", "脸红"))
    }

    @Test
    fun set_overwrite_reset_and_per_model_isolation() {
        val key = "live2d-test-${System.nanoTime()}"
        val key2 = "$key-b"
        try {
            PetExpressionAliases.setAlias(context, key, "脸红", "害羞")
            assertEquals(mapOf("脸红" to "害羞"), PetExpressionAliases.aliasesFor(context, key))

            // 再改一次覆盖旧值
            PetExpressionAliases.setAlias(context, key, "脸红", "紧张")
            assertEquals(mapOf("脸红" to "紧张"), PetExpressionAliases.aliasesFor(context, key))

            // 改回原名（或传 null）= 删除条目
            PetExpressionAliases.setAlias(context, key, "脸红", "脸红")
            assertEquals(emptyMap<String, String>(), PetExpressionAliases.aliasesFor(context, key))
            PetExpressionAliases.setAlias(context, key, "惊讶", "吃惊")
            PetExpressionAliases.setAlias(context, key, "惊讶", null)
            assertEquals(emptyMap<String, String>(), PetExpressionAliases.aliasesFor(context, key))

            // 不同模型互不影响
            PetExpressionAliases.setAlias(context, key, "惊讶", "吃惊")
            PetExpressionAliases.setAlias(context, key2, "惊讶", "震惊")
            assertEquals(mapOf("惊讶" to "吃惊"), PetExpressionAliases.aliasesFor(context, key))
            assertEquals(mapOf("惊讶" to "震惊"), PetExpressionAliases.aliasesFor(context, key2))
        } finally {
            runCatching { PetExpressionAliases.setAlias(context, key, "惊讶", null) }
            runCatching { PetExpressionAliases.setAlias(context, key2, "惊讶", null) }
        }
    }
}
