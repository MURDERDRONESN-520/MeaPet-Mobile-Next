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

package com.meapet.mobile.shizuku

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [AutoGrantDecider] 纯决策的钉：缺 + 要用 + 有 Shizuku → TRY_GRANT；其余都走快路径。
 * 决策错一格就是「该补的没补」或「不该补的乱补特权」，直接喂事实，零 Android/Shizuku 依赖。
 */
class ShizukuAutoGrantTest {

    private val granted = AutoGrantDecider.ShizukuAvailability.GRANTED
    private val unavailable = AutoGrantDecider.ShizukuAvailability.UNAVAILABLE

    @Test
    fun plan_alreadyGranted_isAlready() {
        for (p in ManagedPermission.entries) {
            assertEquals(
                "$p 已授权应 ALREADY",
                AutoGrantDecider.Plan.ALREADY,
                AutoGrantDecider.plan(p, granted = true, shizuku = granted, sdk = 34),
            )
        }
    }

    @Test
    fun plan_missingButNoShizuku_isNoShizuku() {
        for (p in ManagedPermission.entries) {
            assertEquals(
                "$p 缺但 Shizuku 不可用应 NO_SHIZUKU",
                AutoGrantDecider.Plan.NO_SHIZUKU,
                AutoGrantDecider.plan(p, granted = false, shizuku = unavailable, sdk = 34),
            )
        }
    }

    @Test
    fun plan_missingAndShizukuGranted_isTryGrant() {
        assertEquals(
            AutoGrantDecider.Plan.TRY_GRANT,
            AutoGrantDecider.plan(ManagedPermission.SYSTEM_ALERT_WINDOW, false, granted, 34),
        )
        assertEquals(
            AutoGrantDecider.Plan.TRY_GRANT,
            AutoGrantDecider.plan(ManagedPermission.RECORD_AUDIO, false, granted, 34),
        )
        assertEquals(
            AutoGrantDecider.Plan.TRY_GRANT,
            AutoGrantDecider.plan(ManagedPermission.POST_NOTIFICATIONS, false, granted, 33),
        )
        // 地点自动定位的 COARSE（人裁 2026-12-06：缺了先补，不走裸系统框）
        assertEquals(
            AutoGrantDecider.Plan.TRY_GRANT,
            AutoGrantDecider.plan(ManagedPermission.ACCESS_COARSE_LOCATION, false, granted, 34),
        )
        // 「所有文件访问权限」也是主动获取项（人裁 2026-12-08：勾选即申请，不是跳设置）
        assertEquals(
            AutoGrantDecider.Plan.TRY_GRANT,
            AutoGrantDecider.plan(ManagedPermission.MANAGE_EXTERNAL_STORAGE, false, granted, 34),
        )
    }

    /** API 30 以下这条权限不存在——不该发 appops 命令（与 FilePickerMode 卡 API 同一口径）。 */
    @Test
    fun plan_manageExternalStorage_below30_isAlwaysAlready() {
        for (sdk in listOf(26, 29)) {
            assertEquals(
                "API $sdk 没有这条权限，不该 TRY_GRANT",
                AutoGrantDecider.Plan.ALREADY,
                AutoGrantDecider.plan(ManagedPermission.MANAGE_EXTERNAL_STORAGE, false, granted, sdk),
            )
            assertEquals(
                "API $sdk 且无 Shizuku 也不该 NO_SHIZUKU（没得可补）",
                AutoGrantDecider.Plan.ALREADY,
                AutoGrantDecider.plan(ManagedPermission.MANAGE_EXTERNAL_STORAGE, false, unavailable, sdk),
            )
        }
        assertEquals(
            "30 起恢复 TRY_GRANT",
            AutoGrantDecider.Plan.TRY_GRANT,
            AutoGrantDecider.plan(ManagedPermission.MANAGE_EXTERNAL_STORAGE, false, granted, 30),
        )
    }

    @Test
    fun plan_postNotifications_below33_isAlwaysAlready() {
        // API 33 以下无 POST_NOTIFICATIONS 运行时权限——即便 Shizuku 不可用也 ALREADY，不该尝试授予
        assertEquals(
            AutoGrantDecider.Plan.ALREADY,
            AutoGrantDecider.plan(ManagedPermission.POST_NOTIFICATIONS, false, unavailable, 32),
        )
        assertEquals(
            AutoGrantDecider.Plan.ALREADY,
            AutoGrantDecider.plan(ManagedPermission.POST_NOTIFICATIONS, false, granted, 32),
        )
        // 33 起恢复 TRY_GRANT（上面 plan_missingAndShizukuGranted_isTryGrant 已测）
    }
}
