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

package com.meapet.mobile.settings

import androidx.datastore.preferences.core.edit
import com.meapet.mobile.settings.appDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * attachment-input 图片闸的真值源（人裁 2026-12-03 修正：入口恒开，
 * 选回来的这一颗若是图片、模型声明不吃图才拦在落盘前）。
 * 钉 [ProviderStore.supportsImageInput] 的三态：显式声明照收、目录里没有的模型（自定义端点）默认放行。
 */
@RunWith(RobolectricTestRunner::class)
class ProviderStoreImageInputTest {

    @Test
    fun `声明与默认三态：可图-不可图-目录外放行`() {
        val ctx = RuntimeEnvironment.getApplication()
        runBlocking { ctx.appDataStore.edit { it.clear() } }
        val store = ProviderStore(ctx)
        runBlocking {
            store.saveProviders(
                listOf(
                    ProviderConfig(
                        id = "p1",
                        models = listOf(
                            ProviderModel(id = "vision-model", inputImage = true),
                            ProviderModel(id = "text-only", inputImage = false),
                        ),
                    )
                )
            )
            // providersCache 由 init 的 flow collect 异步刷新（内存快照），等它就位
            withContext(Dispatchers.IO) {
                val deadline = System.currentTimeMillis() + 5_000
                while (store.providersSnapshot().isEmpty() && System.currentTimeMillis() < deadline) {
                    delay(20)
                }
            }
        }
        assertTrue("声明吃图的模型放行", store.supportsImageInput("vision-model"))
        assertFalse("声明不吃图的模型必须拦（图片闸真值）", store.supportsImageInput("text-only"))
        assertTrue("目录里没有的模型（自定义端点）默认放行，未知不拦", store.supportsImageInput("unknown-model"))
    }
}
