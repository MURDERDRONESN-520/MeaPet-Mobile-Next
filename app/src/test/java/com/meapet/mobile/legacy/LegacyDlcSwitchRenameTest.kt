/*
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.legacy

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.meapet.mobile.legacy.steps.LegacyDlcSwitchRename
import com.meapet.mobile.settings.appDataStore
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * DLC 装载轴退役的改名迁移（dlc-as-plain-import 步 1）在真 DataStore 上的实测。
 *
 * 要钉死的只有一件事：**老用户拨过的档位不因改名被静默改掉**。
 * 新键查无记录即落默认值，而「用户显式关过」与「从没拨过」在 DataStore 里同是缺席——
 * 只换名等于升级后功能静默停（那正是本次裁定要消除的做法）。
 *
 * 三段放一个用例按序跑：`appDataStore` 是 classloader 级单例，跨用例共用同一份偏好文件；
 * 每段前显式清库、每段新建 SettingsManager（外部 edit 不刷新既有实例的 cachedPrefs）。
 */
@RunWith(RobolectricTestRunner::class)
class LegacyDlcSwitchRenameTest {

    private val ctx by lazy { RuntimeEnvironment.getApplication() }
    private val step = LegacyDlcSwitchRename()

    private fun freshManager(): SettingsManager {
        runBlocking { ctx.appDataStore.edit { it.clear() } }
        val sm = SettingsManager(ctx, null) { AiLanguage.ZH }
        runBlocking { sm.awaitLoaded() }
        return sm
    }

    /** 造「旧版本的用户状态」：只有旧名、没有新名。 */
    private fun seedLegacy(pairs: Map<String, Boolean>) = runBlocking {
        ctx.appDataStore.edit { prefs ->
            for ((name, value) in pairs) prefs[booleanPreferencesKey(name)] = value
        }
    }

    private fun rawHas(name: String): Boolean = runBlocking {
        val key = booleanPreferencesKey(name)
        ctx.appDataStore.data.firstOrNull()?.contains(key) == true
    }

    @Test
    fun `旧名上的显式档位搬进新名且旧名摘掉`() {
        val sm = freshManager()
        // 用户在旧版本把三项都**关掉**过（三项出厂默认都是开）
        seedLegacy(
            mapOf(
                "dlc_asr_enabled" to false,
                "dlc_embedding_enabled" to false,
                "dlc_translation_enabled" to false,
            ),
        )
        runBlocking { step.migrate(LegacyMigrationContext(ctx.filesDir, sm)) }

        // 搬完读到的仍是用户那三下 false，不是默认值 true
        assertFalse("ASR 档位被静默改回默认开", sm.isAsrMainEnabled())
        assertFalse("嵌入档位被静默改回默认开", sm.isEmbeddingEnabled())
        assertFalse("翻译档位被静默改回默认开", sm.isTranslationEnabled())
        // 旧名摘掉：不留脏键
        assertFalse(rawHas("dlc_asr_enabled"))
        assertFalse(rawHas("dlc_embedding_enabled"))
        assertFalse(rawHas("dlc_translation_enabled"))
    }

    @Test
    fun `从没拨过的用户不被写入任何新键`() {
        val sm = freshManager()
        runBlocking { step.migrate(LegacyMigrationContext(ctx.filesDir, sm)) }
        // 缺席仍是缺席：落到各自默认值（三项 true），但磁盘上没有凭空写出的键
        assertTrue(sm.isAsrMainEnabled())
        assertTrue(sm.isEmbeddingEnabled())
        assertTrue(sm.isTranslationEnabled())
        assertFalse(rawHas("asr_main_enabled"))
        assertFalse(rawHas("embedding_enabled"))
        assertFalse(rawHas("translation_enabled"))
    }

    @Test
    fun `幂等：再跑一次不改档位、新名已有值不被旧值覆盖`() {
        val sm = freshManager()
        seedLegacy(mapOf("dlc_asr_enabled" to false))
        runBlocking {
            step.migrate(LegacyMigrationContext(ctx.filesDir, sm))
            // 搬家后用户又拨回开
            sm.setAsrMainEnabled(true)
            // 模拟半途状态：旧名残留 + 新名已有值（中断续传会这样）
            ctx.appDataStore.edit { prefs -> prefs[booleanPreferencesKey("dlc_asr_enabled")] = false }
            step.migrate(LegacyMigrationContext(ctx.filesDir, sm))
        }
        assertTrue("旧值覆盖了搬家后的新值", sm.isAsrMainEnabled())
        assertFalse(rawHas("dlc_asr_enabled"))
    }
}
