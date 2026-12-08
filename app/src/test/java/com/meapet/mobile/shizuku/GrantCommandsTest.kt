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
            arrayOf("appops", "get", pkg, "MANAGE_EXTERNAL_STORAGE"),
            GrantCommands.verify(pkg, ManagedPermission.MANAGE_EXTERNAL_STORAGE),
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

    /**
     * 「所有文件访问权限」必须走 appops，不能被 pm grant 那一路顺走。
     * 实测依据（2026-12-08，Redmi / Android 15）：
     * `pm grant <pkg> android.permission.MANAGE_EXTERNAL_STORAGE` →
     * `SecurityException: … is not a changeable permission type`（prot 是 signature|appop|preinstalled）。
     */
    @Test
    fun manageExternalStorage走appops不走pmGrant() {
        assertArrayEquals(
            arrayOf("appops", "set", pkg, "MANAGE_EXTERNAL_STORAGE", "allow"),
            GrantCommands.grant(pkg, ManagedPermission.MANAGE_EXTERNAL_STORAGE),
        )
        assertEquals("MANAGE_EXTERNAL_STORAGE", GrantCommands.appOpName(ManagedPermission.MANAGE_EXTERNAL_STORAGE))
        // 没有 appop 通道的权限问它是错用——当场炸，不静默生成错误命令
        runCatching { GrantCommands.appOpName(ManagedPermission.RECORD_AUDIO) }
            .onSuccess { error("无 appop 通道的权限不该返回 op 名，返回了就会被拿去发 appops 命令") }
    }

    /** appops 回读解析对 MANAGE 这条同样成立（真机实际输出形状）。 */
    @Test
    fun parseAppOpMode_manageExternalStorage() {
        val out = "MANAGE_EXTERNAL_STORAGE: allow; time=+2m3s ago\n  CAMERA: default; flags=[=1000]"
        assertEquals("allow", GrantCommands.parseAppOpMode(out, "MANAGE_EXTERNAL_STORAGE"))
        assertTrue(GrantCommands.isAllow(GrantCommands.parseAppOpMode(out, "MANAGE_EXTERNAL_STORAGE")))
        assertFalse("未授予时是 default / No operations. —— 不能误判成已授权",
            GrantCommands.isAllow(GrantCommands.parseAppOpMode("MANAGE_EXTERNAL_STORAGE: default", "MANAGE_EXTERNAL_STORAGE")))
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
