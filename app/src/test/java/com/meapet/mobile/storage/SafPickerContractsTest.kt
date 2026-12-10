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

import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * SAF 契约形状的反证（saf-picker-openable，人裁 2026-12-10）。
 *
 * 钉的是**我方实际发出的 intent 形状**，不是"厂商机上看什么"——后者要真机（本仓没有 OPPO/ColorOS）。
 * 判据来自 AOSP DocumentsUI 的 `picker.PickActivity` 注册形态：
 * `OPEN_DOCUMENT` / `CREATE_DOCUMENT` 都是 `DEFAULT` + `OPENABLE` + 通配 MIME。
 * filter 声明的 category 是隐式解析硬条件，所以我们必须发带 OPENABLE 的那条，否则形状不同形。
 *
 * 另一半反证是"补它确实改变了 androidx 的默认行为"——同一条测试里把上游契约并排钉出来，
 * 免得将来有人以为 `OpenDocument()` 本来就带 category。
 */
@RunWith(RobolectricTestRunner::class)
class SafPickerContractsTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    /** 上游原样：读侧**不带** category（这是我方原先落到厂商组件的那条形状）。 */
    @Test
    fun `上游 OpenDocument 不带 OPENABLE`() {
        val i = ActivityResultContracts.OpenDocument().createIntent(ctx, arrayOf("*/*"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, i.action)
        assertTrue("上游这条不该有 OPENABLE（有就说明这条反证的前提变了）", !i.categories.orEmpty().contains(Intent.CATEGORY_OPENABLE))
    }

    /** 上游原样：写侧同样不带 category。 */
    @Test
    fun `上游 CreateDocument 不带 OPENABLE`() {
        val i = ActivityResultContracts.CreateDocument("application/json").createIntent(ctx, "a.json")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, i.action)
        assertTrue(!i.categories.orEmpty().contains(Intent.CATEGORY_OPENABLE))
    }

    /** 我方读侧：补了 OPENABLE，其余与上游同形（action、通配 MIME、EXTRA_MIME_TYPES 都在）。 */
    @Test
    fun `我方读侧补 OPENABLE 且其余同形`() {
        val i = OpenDocumentOpenable().createIntent(ctx, arrayOf("application/zip", "image/png"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, i.action)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), i.categories)
        assertEquals("*/*", i.type)
        assertEquals(listOf("application/zip", "image/png"), i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES).orEmpty().toList())
    }

    /** 我方写侧：补了 OPENABLE，建议名与 MIME 照旧透传。 */
    @Test
    fun `我方写侧补 OPENABLE 且建议名透传`() {
        val i = CreateDocumentOpenable("application/json").createIntent(ctx, "chat.json")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, i.action)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), i.categories)
        assertEquals("application/json", i.type)
        assertEquals("chat.json", i.getStringExtra(Intent.EXTRA_TITLE))
    }
}
