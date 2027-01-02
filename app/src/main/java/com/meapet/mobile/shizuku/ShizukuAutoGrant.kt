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

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.meapet.mobile.stellar.PrivilegedShell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 本次纳入 Shizuku 主动获取的运行时权限。
 * 权限字符串写字面量（不引 android.Manifest）——让 [AutoGrantDecider]/[GrantCommands] 保持纯 JVM，单测零 Android 依赖。
 *
 * 两条授予通道，按 [appOp] 有没有值分派：
 * - 有 [appOp]：走 `appops set`（这条权限的授权态本来就是 appop）；
 * - 无 [appOp]：走 `pm grant`（普通 runtime 权限）。
 * 分派不能凭印象——`MANAGE_EXTERNAL_STORAGE` 的 prot 是 `signature|appop|preinstalled`，
 * `pm grant` 会被系统拒：`SecurityException: … is not a changeable permission type`
 * （2026-12-08 Redmi/Android 15 实测，见 evidence），所以它必须落在 appops 一路。
 */
enum class ManagedPermission(val manifestName: String?, val appOp: String? = null) {
    SYSTEM_ALERT_WINDOW(null, "SYSTEM_ALERT_WINDOW"),
    RECORD_AUDIO("android.permission.RECORD_AUDIO"),
    POST_NOTIFICATIONS("android.permission.POST_NOTIFICATIONS"),
    /** 地点「自动定位」的 COARSE 运行时权限（人裁 2026-12-06：自动定位要走 Shizuku 主动获取，缺了先补）。 */
    ACCESS_COARSE_LOCATION("android.permission.ACCESS_COARSE_LOCATION"),
    /** 「所有文件访问权限」（built-in-file-picker）：只能 appops，见上面的通道说明。 */
    MANAGE_EXTERNAL_STORAGE("android.permission.MANAGE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE"),
}

/** 纯决策：缺 + 要用 + 有 Shizuku → TRY_GRANT。零 Android/Shizuku 依赖，JVM 单测直接喂事实。 */
object AutoGrantDecider {
    enum class ShizukuAvailability { GRANTED, UNAVAILABLE }
    enum class Plan { ALREADY, NO_SHIZUKU, TRY_GRANT }

    fun plan(
        permission: ManagedPermission,
        granted: Boolean,
        shizuku: ShizukuAvailability,
        sdk: Int,
    ): Plan = when {
        // API 33（TIRAMISU）以下无 POST_NOTIFICATIONS 运行时权限，视作已授权、不该尝试授予。
        // 此处用字面量 33 而非 Build.VERSION_CODES.TIRAMISU，保持本对象纯 JVM、单测零 Android 依赖。
        permission == ManagedPermission.POST_NOTIFICATIONS && sdk < 33 -> Plan.ALREADY
        // 同理：API 30 以下「所有文件访问权限」这条权限根本不存在，不该尝试 appops。
        // 内置选择器能不能用另由 FilePickerMode 判（它自己也卡 API），这里只保证不误发命令。
        permission == ManagedPermission.MANAGE_EXTERNAL_STORAGE && sdk < 30 -> Plan.ALREADY
        granted -> Plan.ALREADY
        shizuku == ShizukuAvailability.UNAVAILABLE -> Plan.NO_SHIZUKU
        else -> Plan.TRY_GRANT
    }
}

/** 命令构造 + 回读解析（纯函数，逐 token 可断言）。 */
object GrantCommands {

    /** appops 授权态的权限名（与 manifestName 同源：SYSTEM_ALERT_WINDOW 也是 MANAGE_EXTERNAL_STORAGE 的 op 名）。 */
    fun appOpName(permission: ManagedPermission): String = permission.appOp
        ?: error("$permission 没有 appop 通道，不该走 appops 命令")

    fun grant(pkg: String, permission: ManagedPermission): Array<String> = when {
        permission.appOp != null -> arrayOf("appops", "set", pkg, permission.appOp, "allow")
        else -> arrayOf("pm", "grant", pkg, permission.manifestName!!)
    }

    fun verify(pkg: String, permission: ManagedPermission): Array<String> = when {
        permission.appOp != null -> arrayOf("appops", "get", pkg, permission.appOp)
        else -> arrayOf("dumpsys", "package", pkg)
    }

    /**
     * 解析 `dumpsys package <pkg>`：优先只看 "runtime permissions:" 段，找不到该段则全串兜底。
     * 命中形如 `  android.permission.RECORD_AUDIO: granted=true, flags=[...]` 且 granted=true。
     */
    fun parseRuntimeGranted(permission: ManagedPermission, dumpsysOutput: String?): Boolean {
        if (dumpsysOutput.isNullOrBlank()) return false
        val perm = permission.manifestName ?: return false
        val idx = dumpsysOutput.indexOf("runtime permissions:", ignoreCase = true)
        val scope = if (idx >= 0) dumpsysOutput.substring(idx) else dumpsysOutput
        // 用 [ \t]* 而非 \s*：MULTILINE 下 \s 含换行，会跨行吞掉锚点，匹配不精确。
        val re = Regex("""(?im)^[ \t]*${Regex.escape(perm)}[ \t]*:[ \t]*granted[ \t]*=[ \t]*true\b""")
        return re.containsMatchIn(scope)
    }

    /** 解析 `appops get <pkg> SYSTEM_ALERT_WINDOW`：取 `SYSTEM_ALERT_WINDOW: allow; time=...` 的 mode。 */
    fun parseAppOpMode(appopsOutput: String?, op: String): String? {
        if (appopsOutput.isNullOrBlank()) return null
        for (line in appopsOutput.lineSequence()) {
            val idx = line.indexOf("$op:", ignoreCase = true)
            if (idx < 0) continue
            val rest = line.substring(idx + op.length + 1)
            val mode = rest.substringBefore(';').trim().substringBefore(' ').trim()
            if (mode.isNotEmpty()) return mode
        }
        return null
    }

    fun isAllow(mode: String?): Boolean = mode?.equals("allow", ignoreCase = true) == true
}

/**
 * 统一主动获取入口：**缺 + 要用 + 有特权通道（Stellar/Shizuku 任一已授权）→ 补**。
 *
 * [ensure] 在任何结果下都不弹 UI、不请求授权；调用方一律重放原检查点作回退：
 * - 已授权 → [Result.ALREADY_GRANTED] 快路径（零 shell），原检查点自然放行；
 * - 通道不可用 → [Result.SHIZUKU_UNAVAILABLE]（枚举名沿用，语义=特权通道不可用），
 *   回退到原 requestPermissions / 设置页；
 * - 授予后以 shell 回读 + App 进程侧二次核对（shellOk && appOk），两者都真才 [Result.GRANTED]；
 *   ROM 额外拦截导致 appOk 为假时回退原流程，绝不假装成功。
 */
object ShizukuAutoGrant {

    enum class Result { GRANTED, ALREADY_GRANTED, SHIZUKU_UNAVAILABLE, FAILED }

    @Volatile
    var lastFailureReason: String? = null
        private set

    /** 与各检查点同口径的"缺不缺"判定（薄封装）。 */
    fun isGranted(context: Context, permission: ManagedPermission): Boolean = when {
        permission == ManagedPermission.SYSTEM_ALERT_WINDOW -> Settings.canDrawOverlays(context)
        // 「所有文件访问权限」的授权态不在 runtime permissions 里，checkSelfPermission 永远返回 DENIED
        // （prot 是 signature|appop|preinstalled）——只能问 Environment 自己。API 档位与读态异常由
        // FilePickerAccess 一处管（它同样是选路那边的判据），这里不另写一遍。
        permission == ManagedPermission.MANAGE_EXTERNAL_STORAGE ->
            com.meapet.mobile.storage.FilePickerAccess.hasAllFilesAccess()
        else -> ContextCompat.checkSelfPermission(context, permission.manifestName!!) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun ensure(context: Context, permission: ManagedPermission): Result {
        lastFailureReason = null
        // 统一通道路由（用户指令 2027-01「权限共享」）：Stellar 与 Shizuku 都算可用——
        // pm grant/appops 在两种 shell 身份下是同一套命令。
        val availability = if (PrivilegedShell.source(context) != PrivilegedShell.Source.NONE)
            AutoGrantDecider.ShizukuAvailability.GRANTED
        else
            AutoGrantDecider.ShizukuAvailability.UNAVAILABLE

        when (AutoGrantDecider.plan(
            permission, isGranted(context, permission), availability, Build.VERSION.SDK_INT,
        )) {
            AutoGrantDecider.Plan.ALREADY -> return Result.ALREADY_GRANTED
            AutoGrantDecider.Plan.NO_SHIZUKU -> return Result.SHIZUKU_UNAVAILABLE
            AutoGrantDecider.Plan.TRY_GRANT -> Unit
        }

        return withContext(Dispatchers.IO) {
            try {
                val pkg = context.packageName
                // pm grant 成功时 stdout 为空——只信退出码（exec 非零抛异常），不套"无输出即失败"。
                // 通道由 PrivilegedShell 路由（Stellar 优先、Shizuku 兜底）。
                PrivilegedShell.exec(context, GrantCommands.grant(pkg, permission))
                val readback = PrivilegedShell.exec(context, GrantCommands.verify(pkg, permission))
                val shellOk = when {
                    permission.appOp != null -> GrantCommands.isAllow(
                        GrantCommands.parseAppOpMode(readback, GrantCommands.appOpName(permission))
                    )
                    else -> GrantCommands.parseRuntimeGranted(permission, readback)
                }
                // PackageManager 缓存传播：shell 已 allow 但 App 侧可能还没刷新，重试 3 次 ×150ms。
                var appOk = false
                repeat(3) {
                    if (isGranted(context, permission)) {
                        appOk = true
                        return@repeat
                    }
                    delay(150)
                }
                if (shellOk && appOk) Result.GRANTED
                else Result.FAILED.also {
                    lastFailureReason = "shellOk=$shellOk appOk=$appOk readback=${readback.take(200)}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.FAILED.also { lastFailureReason = "${e.javaClass.simpleName}: ${e.message}" }
            }
        }
    }
}
