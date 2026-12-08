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

package com.meapet.mobile.opening

import android.util.Log
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 开场白素材的注册表（daily-opening-story）：把「谁注册谁提供输入」落成一条 `List<OpeningContextSource>`。
 *
 * - **并发拉**：各源互不依赖（本地库读 / 网络拉），串行只是把总耗时叠起来。
 * - **单源失败折叠**：异常与超时都折叠成空分组并 `Log.w`——一路 RSS 挂了不该让整批素材为空，
 *   也不该让开场白这一整天失败（失败隔离是人裁 2026-12-02 与日记关系的同款口径）。
 * - **保序**：`awaitAll` 按注册顺序返回，提示词分组稳定，测试可断言。
 *
 * 加新源 = 装配侧 list 加一行 + 新文件；本类与生成器、触发链零改动。
 */
class OpeningSourceRegistry(
    private val sources: List<OpeningContextSource>,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** 单源上限。本地库读远快于此；网络源（RSS）挂在这条线下。 */
    private val perSourceTimeoutMillis: Long = 5_000L,
) {
    suspend fun collect(date: LocalDate): OpeningMaterial = coroutineScope {
        val sections = sources.map { source ->
            async {
                val items = try {
                    withTimeoutOrNull(perSourceTimeoutMillis) { source.contribute(date, zone) }
                        ?: emptyList()
                } catch (e: Exception) {
                    Log.w(TAG, "开场白素材源失败（折叠为空）: ${source.id}", e)
                    emptyList()
                }
                if (items.isEmpty()) emptyList() else items
            }
        }.awaitAll()
        OpeningMaterial(date = date, sections = sections)
    }

    /** 已注册的源 id（排查/设置页展示用）。 */
    fun sourceIds(): List<String> = sources.map { it.id }

    private companion object {
        const val TAG = "OpeningRegistry"
    }
}
