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

    /**
     * 定点层（人裁 2026-12-12，测试员给出的方法）：读侧请求带 `setPackage(DOCUMENTS_UI_PACKAGE)`，
     * 其余形状与不点名的 OPENABLE 层逐字同形（action、OPENABLE、通配 MIME、EXTRA_MIME_TYPES）。
     *
     * 断的是 `Intent.getPackage()` 而不是 `getComponent()`：`setPackage` 只填 mPackage 这个**解析约束**，
     * mComponent 仍为 null——请求仍是隐式解析，只是候选范围收窄到这一个包。
     * （这条钉错过一次：先写成断 component，Robolectric 实测 `expected:<com.android.documentsui> but was:<null>`。）
     *
     * 正因为保留隐式解析，它解释得通测试员真机反馈「仍然会调用到厂商选择器」：
     * filter/category 仍是硬条件，厂商只要在**同名包内**注册自己的组件，解析就选到它。
     * 我方这条钉的仍然只是发出的形状，不证明落到原生 picker。
     */
    @Test
    fun `定点读侧约束到 documentsui 且其余形状同形`() {
        val i = OpenDocumentInDocumentsUi().createIntent(ctx, arrayOf("application/zip", "image/png"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, i.action)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), i.categories)
        assertEquals("*/*", i.type)
        assertEquals(listOf("application/zip", "image/png"), i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES).orEmpty().toList())
        assertEquals(DOCUMENTS_UI_PACKAGE, i.`package`)
        assertEquals("定点层用的是解析约束，不是显式 component", null, i.component)
    }

    /** 定点层写侧：同样带包约束，建议名透传。 */
    @Test
    fun `定点写侧约束到 documentsui 且建议名透传`() {
        val i = CreateDocumentInDocumentsUi("application/json").createIntent(ctx, "chat.json")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, i.action)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), i.categories)
        assertEquals("application/json", i.type)
        assertEquals("chat.json", i.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals(DOCUMENTS_UI_PACKAGE, i.`package`)
        assertEquals(null, i.component)
    }

    /**
     * 对照钉：不点名的 OPENABLE 层 mPackage 与 mComponent 都为 null——
     * 它和定点层的差别只有 setPackage 这一条；哪天这里非 null，三层链的"回落"就名存实亡。
     */
    @Test
    fun `不点名的 OPENABLE 层既无包约束也无 component`() {
        val open = OpenDocumentOpenable().createIntent(ctx, arrayOf("*/*"))
        assertEquals(null, open.`package`)
        assertEquals(null, open.component)
        val save = CreateDocumentOpenable("*/*").createIntent(ctx, "backup.bin")
        assertEquals(null, save.`package`)
        assertEquals(null, save.component)
    }
}
