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

package com.meapet.mobile.chat

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * 图片闸按「这一颗」判（人裁 2026-12-03 修正）：text-only 模型也收文本附件，
 * 入口恒开；只有选回来的**这一颗是图片**且模型不吃图才拦，且判在落盘之前（不留孤儿）。
 */
@RunWith(RobolectricTestRunner::class)
class AttachmentStoreImageGateTest {

    @Test
    fun `图片被拦：allowImage为false时不落盘、不留孤儿`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val store = AttachmentStore(ctx)
        val before = store.allFiles().size
        val uri = Uri.parse("content://test/pic.png")
        shadowOf(ctx.contentResolver).registerInputStream(uri, "fake-image-bytes".byteInputStream())

        val result = store.ingest(uri, allowImage = false)

        assertTrue("图片必须被拦", result is AttachmentStore.Ingest.ImageBlocked)
        assertEquals("闸在落盘前，不能留孤儿文件", before, store.allFiles().size)
    }

    @Test
    fun `文本不受闸：allowImage为false时文本附件照收`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val store = AttachmentStore(ctx)
        val uri = Uri.parse("content://test/note.txt")
        shadowOf(ctx.contentResolver).registerInputStream(uri, "hello text-only".byteInputStream())

        val result = store.ingest(uri, allowImage = false)

        assertTrue("text-only 模型收的正是文本", result is AttachmentStore.Ingest.Accepted)
        val ref = (result as AttachmentStore.Ingest.Accepted).ref
        assertEquals("hello text-only", store.textContent(ref))
        assertEquals(1, store.allFiles().size)
    }

    @Test
    fun `放行时图片照常落盘：allowImage为true`() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        val store = AttachmentStore(ctx)
        val before = store.allFiles().size
        val uri = Uri.parse("content://test/pic.png")
        shadowOf(ctx.contentResolver).registerInputStream(uri, "fake-image-bytes".byteInputStream())

        val result = store.ingest(uri, allowImage = true)

        assertTrue("支持图片的模型照常收", result is AttachmentStore.Ingest.Accepted)
        assertEquals(before + 1, store.allFiles().size)
    }
}
