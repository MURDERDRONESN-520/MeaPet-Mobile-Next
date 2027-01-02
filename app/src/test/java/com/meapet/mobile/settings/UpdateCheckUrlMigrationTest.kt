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

package com.meapet.mobile.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.i18n.AiLanguage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 更新检查地址的一次性迁移（2026-12-27 仓库搬家）在真 DataStore 上的实测。
 *
 * 要钉死的只有三件事：
 * ① 旧默认值（出厂当年写进去的）读出来一律是新仓地址——已装机用户的那格恰恰是它；
 * ② 用户自填的第三方地址一个字符不动；
 * ③ 空串（=不检查）不动。
 *
 * 挂在迁移总线不行：总线按存储的旧 versionCode 派发且表外拒，已装机的 27 不可达；
 * 只有读侧解析对谁都成立（见 SettingsManager.resolveUpdateCheckUrl）。
 *
 * `appDataStore` 是 classloader 级单例：每段前显式清库、每段新建 SettingsManager
 * （外部 edit 不刷新既有实例的 cachedPrefs）。
 */
@RunWith(RobolectricTestRunner::class)
class UpdateCheckUrlMigrationTest {

    private val ctx by lazy { RuntimeEnvironment.getApplication() }

    private fun seed(stored: String?) = runBlocking {
        ctx.appDataStore.edit { prefs ->
            prefs.clear()
            if (stored != null) prefs[stringPreferencesKey(SettingsKeys.UPDATE_CHECK_URL)] = stored
        }
    }

    private fun freshManager(): SettingsManager {
        val sm = SettingsManager(ctx, null) { AiLanguage.ZH }
        runBlocking { sm.awaitLoaded() }
        return sm
    }

    @Test
    fun `存储恰等于旧默认时读侧给新仓地址`() {
        seed(SettingsKeys.LEGACY_UPDATE_CHECK_URL)
        val sm = freshManager()
        assertEquals(SettingsKeys.Defaults.UPDATE_CHECK_URL, sm.getUpdateCheckUrl())
        assertEquals(SettingsKeys.Defaults.UPDATE_CHECK_URL, runBlocking { sm.updateCheckUrlFlow.first() })
    }

    @Test
    fun `缺席时落新默认`() {
        seed(null)
        val sm = freshManager()
        assertEquals(SettingsKeys.Defaults.UPDATE_CHECK_URL, sm.getUpdateCheckUrl())
    }

    @Test
    fun `自填的第三方地址与空串（不检查）原样不动`() {
        seed("https://api.github.com/repos/someone/else/releases/latest")
        val sm = freshManager()
        assertEquals("https://api.github.com/repos/someone/else/releases/latest", sm.getUpdateCheckUrl())

        seed("")
        val sm2 = freshManager()
        assertEquals("", sm2.getUpdateCheckUrl())
    }
}
