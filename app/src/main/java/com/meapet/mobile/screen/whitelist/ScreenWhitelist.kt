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

package com.meapet.mobile.screen.whitelist

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlinx.serialization.json.Json

/**
 * 内置白名单加载（片 3）——形状照 [com.meapet.mobile.tts.g2p.PinyinDict]：
 * 单例、`@Volatile` 幂等 `init`、`assets.open`、任意失败**吞空表绝不崩**（全灰带）。
 *
 * 数据源 `assets/screen_whitelist/entries.json` 随 APK 内置（裁单 23 已裁"内置、不走下载通道"）。
 * 日常覆盖面主要由**灰带**承担（除黑名单外前台默认可读），本表只是"有则更好、改版即退"的预置物。
 */
object ScreenWhitelist {

    private const val TAG = "ScreenWhitelist"
    private const val ENTRIES_PATH = "screen_whitelist/entries.json"

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var byPackage: Map<String, List<WhitelistEntry>> = emptyMap()

    @Volatile
    private var loaded = false

    /** 从 assets 加载条目表，按包名归组。幂等；失败仅记日志、留空表。 */
    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        loaded = true
        byPackage = try {
            val text = context.assets.open(ENTRIES_PATH).use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            }
            val list = json.decodeFromString<List<WhitelistEntry>>(text)
            Log.i(TAG, "白名单加载完成：${list.size} 条")
            list.groupBy { it.pkg }
        } catch (e: Exception) {
            Log.w(TAG, "白名单加载失败，退回全灰带（不影响识屏）", e)
            emptyMap()
        }
    }

    /** 该包名下所有预置条目（同包多形态）；无则空表。 */
    fun entriesFor(pkg: String?): List<WhitelistEntry> =
        if (pkg == null) emptyList() else byPackage[pkg] ?: emptyList()
}
