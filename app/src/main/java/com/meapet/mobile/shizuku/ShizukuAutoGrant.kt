package com.meapet.mobile.shizuku

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 本次纳入 Shizuku 主动获取的三项运行时权限。
 * 权限字符串写字面量（不引 android.Manifest）——让 [AutoGrantDecider]/[GrantCommands] 保持纯 JVM，单测零 Android 依赖。
 * - [SYSTEM_ALERT_WINDOW] 走 appops（Settings.canDrawOverlays 读的就是它）；
 * - 另两项走 pm grant。
 */
enum class ManagedPermission(val manifestName: String?) {
    SYSTEM_ALERT_WINDOW(null),
    RECORD_AUDIO("android.permission.RECORD_AUDIO"),
    POST_NOTIFICATIONS("android.permission.POST_NOTIFICATIONS"),
    /** 地点「自动定位」的 COARSE 运行时权限（人裁 2026-12-06：自动定位要走 Shizuku 主动获取，缺了先补）。 */
    ACCESS_COARSE_LOCATION("android.permission.ACCESS_COARSE_LOCATION"),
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
        granted -> Plan.ALREADY
        shizuku == ShizukuAvailability.UNAVAILABLE -> Plan.NO_SHIZUKU
        else -> Plan.TRY_GRANT
    }
}

/** 命令构造 + 回读解析（纯函数，逐 token 可断言）。 */
object GrantCommands {
    private const val OP_ALERT_WINDOW = "SYSTEM_ALERT_WINDOW"

    fun grant(pkg: String, permission: ManagedPermission): Array<String> = when (permission) {
        ManagedPermission.SYSTEM_ALERT_WINDOW -> arrayOf("appops", "set", pkg, OP_ALERT_WINDOW, "allow")
        else -> arrayOf("pm", "grant", pkg, permission.manifestName!!)
    }

    fun verify(pkg: String, permission: ManagedPermission): Array<String> = when (permission) {
        ManagedPermission.SYSTEM_ALERT_WINDOW -> arrayOf("appops", "get", pkg, OP_ALERT_WINDOW)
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
 * 统一主动获取入口：**缺 + 要用 + 有 Shizuku → 补**。
 *
 * [ensure] 在任何结果下都不弹 UI、不请求 Shizuku 授权；调用方一律重放原检查点作回退：
 * - 已授权 → [Result.ALREADY_GRANTED] 快路径（零 shell），原检查点自然放行；
 * - Shizuku 不可用 → [Result.SHIZUKU_UNAVAILABLE]，回退到原 requestPermissions / 设置页；
 * - 授予后以 shell 回读 + App 进程侧二次核对（shellOk && appOk），两者都真才 [Result.GRANTED]；
 *   ROM 额外拦截导致 appOk 为假时回退原流程，绝不假装成功。
 */
object ShizukuAutoGrant {

    enum class Result { GRANTED, ALREADY_GRANTED, SHIZUKU_UNAVAILABLE, FAILED }

    @Volatile
    var lastFailureReason: String? = null
        private set

    /** 与各检查点同口径的"缺不缺"判定（薄封装）。 */
    fun isGranted(context: Context, permission: ManagedPermission): Boolean = when (permission) {
        ManagedPermission.SYSTEM_ALERT_WINDOW -> Settings.canDrawOverlays(context)
        else -> ContextCompat.checkSelfPermission(context, permission.manifestName!!) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun ensure(context: Context, permission: ManagedPermission): Result {
        lastFailureReason = null
        val availability = if (ShizukuAuth.state(context) == ShizukuAuth.State.GRANTED)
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

        val svc = ShizukuShell.service()
            ?: return Result.SHIZUKU_UNAVAILABLE.also { lastFailureReason = "service()=null" }

        return withContext(Dispatchers.IO) {
            try {
                val pkg = context.packageName
                // pm grant 成功时 stdout 为空——只信退出码（exec 非零抛异常），不套"无输出即失败"。
                ShizukuShell.exec(svc, GrantCommands.grant(pkg, permission))
                val readback = ShizukuShell.exec(svc, GrantCommands.verify(pkg, permission))
                val shellOk = when (permission) {
                    ManagedPermission.SYSTEM_ALERT_WINDOW ->
                        GrantCommands.isAllow(GrantCommands.parseAppOpMode(readback, "SYSTEM_ALERT_WINDOW"))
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
