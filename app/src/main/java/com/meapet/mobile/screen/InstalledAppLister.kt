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

package com.meapet.mobile.screen

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Immutable

/**
 * 黑名单页要展示的「已安装可启动应用」条目。
 *
 * @property packageName 应用包名——黑名单按它精确匹配
 * @property label 应用显示名
 * @property isSelf 是否为本应用自身（识屏黑名单页不列自己）
 */
@Immutable
data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSelf: Boolean,
)

/**
 * 枚举已安装、有启动器入口的应用，供识屏黑名单页逐个排除。
 *
 * 用 MAIN/LAUNCHER 意图查询（配合清单里的 `<queries>`），**不用** `QUERY_ALL_PACKAGES`——
 * 黑名单只需列出用户日常会切到、可能想排除的那批可启动 App，取启动器可见集即够。
 *
 * 需在后台线程调用（`queryIntentActivities` + `loadLabel` 都可能读盘）。
 */
object InstalledAppLister {

    fun listLaunchableApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val self = context.packageName

        val resolved = pm.queryIntentActivities(intent, 0)
        val seen = HashSet<String>(resolved.size)
        val apps = ArrayList<InstalledApp>(resolved.size)
        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg.isBlank() || !seen.add(pkg)) continue
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
            apps += InstalledApp(
                packageName = pkg,
                label = label.ifBlank { pkg },
                isSelf = pkg == self,
            )
        }
        // 自身置顶（页面里会被 filterNot 排除，这里排序只为稳定），其余按显示名折叠排序
        apps.sortWith(compareByDescending<InstalledApp> { it.isSelf }
            .thenBy(CollatorHolder.collator) { it.label })
        return apps
    }

    private object CollatorHolder {
        val collator: java.text.Collator = java.text.Collator.getInstance()
    }
}
