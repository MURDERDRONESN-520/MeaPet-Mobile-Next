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
