package com.meapet.mobile.shizuku

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 命令构造与回读解析的钉：参数顺序错一位就是给错误包名/权限授予，解析错就会误判成功。 */
class GrantCommandsTest {

    private val pkg = "com.meapet.mobile"

    @Test
    fun grant_commands_exactTokens() {
        assertArrayEquals(
            arrayOf("appops", "set", pkg, "SYSTEM_ALERT_WINDOW", "allow"),
            GrantCommands.grant(pkg, ManagedPermission.SYSTEM_ALERT_WINDOW),
        )
        assertArrayEquals(
            arrayOf("pm", "grant", pkg, "android.permission.RECORD_AUDIO"),
            GrantCommands.grant(pkg, ManagedPermission.RECORD_AUDIO),
        )
        assertArrayEquals(
            arrayOf("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS"),
            GrantCommands.grant(pkg, ManagedPermission.POST_NOTIFICATIONS),
        )
        // 地点自动定位的 COARSE（人裁 2026-12-06：缺了先补）——走 pm grant，同 RECORD_AUDIO 一路
        assertArrayEquals(
            arrayOf("pm", "grant", pkg, "android.permission.ACCESS_COARSE_LOCATION"),
            GrantCommands.grant(pkg, ManagedPermission.ACCESS_COARSE_LOCATION),
        )
    }

    @Test
    fun verify_commands_exactTokens() {
        assertArrayEquals(
            arrayOf("appops", "get", pkg, "SYSTEM_ALERT_WINDOW"),
            GrantCommands.verify(pkg, ManagedPermission.SYSTEM_ALERT_WINDOW),
        )
        assertArrayEquals(
            arrayOf("dumpsys", "package", pkg),
            GrantCommands.verify(pkg, ManagedPermission.RECORD_AUDIO),
        )
        assertArrayEquals(
            arrayOf("dumpsys", "package", pkg),
            GrantCommands.verify(pkg, ManagedPermission.POST_NOTIFICATIONS),
        )
    }

    @Test
    fun parseRuntimeGranted_trueFalseMissingAndCase() {
        val dump = """
            Package [$pkg]
            runtime permissions:
                  android.permission.RECORD_AUDIO: granted=true, flags=[USER_SET]
                  android.permission.POST_NOTIFICATIONS: granted=false, flags=[]
        """.trimIndent()
        assertTrue(GrantCommands.parseRuntimeGranted(ManagedPermission.RECORD_AUDIO, dump))
        assertFalse(GrantCommands.parseRuntimeGranted(ManagedPermission.POST_NOTIFICATIONS, dump))
        // 大写权限名也应该命中（(?i)）
        assertTrue(
            GrantCommands.parseRuntimeGranted(
                ManagedPermission.RECORD_AUDIO,
                "  ANDROID.PERMISSION.RECORD_AUDIO: granted=true",
            )
        )
    }

    @Test
    fun parseRuntimeGranted_outsideRuntimeSectionFallback() {
        // 没有 "runtime permissions:" 段时全串兜底，仍能命中 granted=true
        assertTrue(
            GrantCommands.parseRuntimeGranted(
                ManagedPermission.RECORD_AUDIO,
                "  android.permission.RECORD_AUDIO: granted=true, flags=[]",
            )
        )
    }

    @Test
    fun parseRuntimeGranted_nullAndBlank_isFalse() {
        assertFalse(GrantCommands.parseRuntimeGranted(ManagedPermission.RECORD_AUDIO, null))
        assertFalse(GrantCommands.parseRuntimeGranted(ManagedPermission.RECORD_AUDIO, "   "))
    }

    @Test
    fun parseAppOpMode_andIsAllow() {
        val out = "SYSTEM_ALERT_WINDOW: allow; time=+1h15m ago\n" +
            "  CAMERA: ignore; time=+2h ago\n"
        assertEquals("allow", GrantCommands.parseAppOpMode(out, "SYSTEM_ALERT_WINDOW"))
        assertTrue(GrantCommands.isAllow(GrantCommands.parseAppOpMode(out, "SYSTEM_ALERT_WINDOW")))
        assertFalse(GrantCommands.isAllow(GrantCommands.parseAppOpMode(out, "CAMERA")))
        assertNull(GrantCommands.parseAppOpMode("No operations.", "SYSTEM_ALERT_WINDOW"))
        assertTrue(GrantCommands.isAllow("ALLOW")) // 大小写不敏感
        assertFalse(GrantCommands.isAllow(null))
        assertFalse(GrantCommands.isAllow("default"))
    }
}
