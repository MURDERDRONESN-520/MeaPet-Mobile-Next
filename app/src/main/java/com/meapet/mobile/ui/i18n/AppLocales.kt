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

package com.meapet.mobile.ui.i18n

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.settings.appDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * 应用语言机制（i18n L2，#159）。
 *
 * 两套真值源，按 API 档分轨：
 * - **API 33+**：系统 per-app locale（[LocaleManager]，清单见 `res/xml/locales_config.xml`）。
 *   系统自持久化、自重建 Activity，DataStore 不参与；空 locale 列表 = 跟随系统。
 * - **<33**：DataStore 的 `app_language` 键（SettingsManager 快照 / [applyBaseContext] 直读），
 *   经 [applyBaseContext] 包 [Configuration] 在 attachBaseContext 阶段生效。
 *
 * **不引 appcompat**（决策 5）：`AppCompatDelegate.setApplicationLocales` 的
 * autoStoreLocales 语义由上面两条轨替代，AppCompat 只为这一个能力不值得整包拉进来。
 */
object AppLocales {

    /** 「跟随系统」哨兵值（与 [SettingsKeys.Defaults.APP_LANGUAGE] 同值，机制侧判等用它）。 */
    const val SYSTEM = "system"

    /**
     * tag 消毒：null / 不在合法集合内的值一律回落「跟随系统」——
     * 与 getPetTextureMaxEdge 的 clamp 同口径，不信存储里的值。
     */
    fun normalizeTag(tag: String?): String =
        if (tag != null && tag in SettingsKeys.APP_LANGUAGE_VALUES) tag else SYSTEM

    /**
     * 当前生效语言。
     *
     * 33+ 读系统 per-app locale（**这里才是真值源**——33+ 上 DataStore 不写、恒 system，
     * 只读 DataStore 会把「系统里已设 en」显示成「跟随系统」）；<33 读 SettingsManager 快照。
     */
    fun effectiveLanguage(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return SYSTEM
            val locales = manager.applicationLocales
            if (locales.isEmpty) return SYSTEM
            return normalizeTag(locales[0].toLanguageTag())
        }
        // <33：经 MeaPetApplication 取 SettingsManager 快照（同 getThemeMode 口径；
        // 快照未就绪时落到「跟随系统」，属展示型读取，由后续重读自愈——同步 getter
        // 已不再阻塞读盘，见 SettingsManager.currentPrefs）。拿不到容器（异常环境）按跟随系统。
        return try {
            val app = context.applicationContext as android.app.Application
            normalizeTag(MeaPetApplication.from(app).settingsManager.getAppLanguage())
        } catch (_: Exception) {
            SYSTEM
        }
    }

    /**
     * attachBaseContext 挂钩（<33 兜底的实际生效点）。
     *
     * 仅 <33 生效：从 `applicationContext` 的 DataStore 直读存储语言（**不摸 AppContainer**——
     * attachBaseContext 阶段 Activity 字段未就绪、container 未必建好），包一层
     * [Context.createConfigurationContext] 把语言带上；值小，runBlocking 读一次可接受
     * （与 MainActivity 既有 getThemeMode 兜底同口径）。
     * 33+ 原样返回：系统已自动应用 per-app locale，再包一层反而把系统值盖回旧数据。
     */
    fun applyBaseContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val tag = try {
            normalizeTag(readStoredTag(base.applicationContext))
        } catch (_: Exception) {
            return base
        }
        if (tag == SYSTEM) return base
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList.forLanguageTags(tag))
        return base.createConfigurationContext(config)
    }

    /**
     * 切换应用语言（仅 API 33+ 生效）。
     *
     * 交给系统：[LocaleManager] 持久化并自动重建 Activity，无需 DataStore 参与；
     * "system" 用空 locale 列表交还控制权。<33 由调用方（SettingsViewModel）落
     * DataStore 后 `activity.recreate()`——落库走 viewModelScope，不在这里阻塞。
     */
    fun setLanguage(activity: ComponentActivity, tag: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val manager = activity.getSystemService(LocaleManager::class.java) ?: return
        manager.applicationLocales =
            if (tag == SYSTEM) LocaleList.getEmptyLocaleList()
            else LocaleList.forLanguageTags(normalizeTag(tag))
    }

    /**
     * attachBaseContext 阶段的直读：DataStore 单例经 `preferencesDataStore` 委托按文件名
     * 全进程共享，与 SettingsManager 用的是同一份，不存在双实例。
     */
    private fun readStoredTag(appContext: Context): String? {
        val prefs = runBlocking { appContext.appDataStore.data.first() }
        return prefs[stringPreferencesKey(SettingsKeys.APP_LANGUAGE)]
    }
}
