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

package com.meapet.mobile.ack

import androidx.datastore.preferences.core.edit
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.settings.appDataStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 更新检查 CHOICE 闸的「已答复」判定口径（unified-ack-gates）在真 DataStore 上的实测：
 * - 全新机器（两键都没写过）→ 未答复 → 统一页出现 CHOICE 闸；
 * - 统一页里答复过（写标记键）→ 已答复；
 * - 老用户（老首启流程只写过 enable_auto_update_check、没有新标记键）→ 天然已答复 → 零打扰。
 *
 * 三段放在一个用例里按序跑：appDataStore 是 `by preferencesDataStore` 的 classloader 级单例，
 * 同一沙箱内跨用例共用同一份偏好文件，拆成两个用例会互相污染（实测踩过）。
 */
@RunWith(RobolectricTestRunner::class)
class UpdateCheckResolvedTest {

    private fun freshClearedManager(): SettingsManager {
        val ctx = RuntimeEnvironment.getApplication()
        runBlocking { ctx.appDataStore.edit { it.clear() } }
        // 每个判定段都新建 manager：SettingsManager 的快照在构造时开始订阅，
        // 直接对 appDataStore 做外部 edit 不会刷新既有实例的 cachedPrefs（实测踩过——
        // 清完再读仍读到上一段写的标记）。
        val sm = SettingsManager(ctx, null) { AiLanguage.ZH }
        runBlocking { sm.awaitLoaded() }
        return sm
    }

    @Test
    fun `已答复判定的三态：未答复-标记答复-老开关键即答复`() {
        // ① 全新机器：两键都没写过 → 未答复 → 启动统一页出现 CHOICE 闸
        val fresh = freshClearedManager()
        runBlocking {
            assertFalse(fresh.isUpdateCheckResolved())
            // ② 统一页里答复过（无论选开启还是不开启都写标记）→ 已答复
            fresh.setUpdateCheckResolved()
            assertTrue(fresh.isUpdateCheckResolved())
        }

        // ③ 老用户路径：只模拟老首启那一次 enable/disable 写入（没有新标记键）
        //    → 判定照旧「已答复」，升级后统一页不打扰老用户
        val legacy = freshClearedManager()
        runBlocking {
            assertFalse(legacy.isUpdateCheckResolved())
            legacy.setEnableAutoUpdateCheck(false)
            assertTrue(legacy.isUpdateCheckResolved())
        }
    }
}
