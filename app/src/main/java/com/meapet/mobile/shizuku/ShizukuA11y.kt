package com.meapet.mobile.shizuku

import android.content.ComponentName
import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import com.meapet.mobile.screen.ScreenRecognitionService
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper

/**
 * Shizuku 通道的无障碍急救（shizuku-support 第二步）：经 [IShizukuService.newProcess]
 * 以 shell 身份执行 `settings get/put secure`，恢复或补写本应用识屏服务的无障碍启用串。
 *
 * 动机（voice 2026-11-14）：部分 ROM 每次启动应用后要重去设置授权无障碍、或进程结束后权限丢失；
 * Shizuku 服务端常驻，可在启动时救一次。
 *
 * ## 为什么是 settings
 * `enabled_accessibility_services` 的属主是 shell（uid 2000）——Shizuku 服务端正以 shell 运行。
 * `newProcess` 收 argv 数组、不过 shell 重解析，冒号分隔的整串作为一个参数传入，无引号/转义问题。
 * 裁决口径：此通道**只在用户显式动作（菜单「启动无障碍」）或 ENABLED_NOT_BOUND 态**动授权串，
 * 绝不代 ABSENT 用户静默开启——写授权串等于替用户翻转一个隐私敏感开关。
 *
 * ## 读写口径
 * - **追加式写**：先 get 旧串，缺失才追加本组件；直接覆写会抹掉其它应用的无障碍服务
 *   （2026-11-08 实验亲手犯过，社区有成例），此错绝不重犯。
 * - **回读校验**：put 后重新 get 确认串里真有本组件且总闸为 1，不信任 put 的静默成功。
 * - **健康短路**：[run] 的 attached=true（服务已连上）时直接 [Outcome.ALREADY_ON]，绝不写设置。
 * - **补绑**：串在、总闸在、服务却没绑（ROM 掉绑定的病根）时，先摘本组件再回填触发重绑。
 *   摘除与回填之间的窗里若本进程死掉，串中会暂缺本组件，最坏退回"须手动再开"。
 *
 * ## 依赖面
 * `dev.rikka.shizuku:api:13.1.2` 传递携带 `dev.rikka.shizuku:aidl:13.1.2`（compile 作用域），
 * `moe.shizuku.server.*` 的 Stub/Proxy 编译期可见、随 APK 打包，不本地持 AIDL 源。
 * [IShizukuService.newProcess] 自 13.1.1 起官方弃用的是便捷入口，直接经 binder transact 是
 * 官方指引的等价路径，13.x 服务端全系支持（设备 13.5.4 patch=5 装机实测可用，见 Z2 证据）；
 * 服务端主版本 ≥13 才走本路。
 */
object ShizukuA11y {

    private const val TAG = "ShizukuA11y"

    private const val SETTINGS_NS = "secure"
    private const val KEY_SERVICES = "enabled_accessibility_services"
    private const val KEY_ENABLED = "accessibility_enabled"

    /** newProcess 是 13.x 基础接口（弃用线在主版本 14）；更老的服务端 AIDL 布局不同，本路不用。 */
    private const val MIN_SERVER_VERSION = 13

    /** 单条命令硬超时：Shizuku 服务端卡死时不许无限挂。 */
    private const val CMD_TIMEOUT_MS = 10_000L

    /** 摘除→回填之间给 AccessibilityManagerService 消化设置的间隔。 */
    private const val REBIND_GAP_MS = 600L

    /** 一次急救的结果。UI 按档给反馈，日志按档留痕。 */
    enum class Outcome {
        /** 串已含本组件且总闸为 1，且已回读确认。 */
        ENABLED,

        /** 服务已连接（健康态），未做任何写入。 */
        ALREADY_ON,

        /** Shizuku 未运行/未授权/版本不支持——本次什么都没做。 */
        SHIZUKU_UNAVAILABLE,

        /** 写入或回读校验失败（理由进 [lastFailureReason]）。 */
        WRITE_FAILED,
    }

    /** 最近一次失败的理由（日志与测试用）。 */
    @Volatile
    var lastFailureReason: String? = null
        private set

    /**
     * 急救入口。shell 交互不占主线程也不占 Default（binder 阻塞），调用方在协程里等结果即可。
     *
     * @param attached 服务当前是否已连接
     * （[com.meapet.mobile.screen.ScreenRecognitionController.isServiceAttached]）。
     */
    suspend fun run(context: Context, attached: Boolean): Outcome {
        lastFailureReason = null
        if (attached) {
            Log.i(TAG, "急救：服务已连接，健康短路，不碰设置")
            return Outcome.ALREADY_ON
        }
        if (ShizukuAuth.state(context) != ShizukuAuth.State.GRANTED) {
            Log.i(TAG, "急救：Shizuku 不可用（未装/未运行/未授权），放弃")
            return Outcome.SHIZUKU_UNAVAILABLE
        }
        return runBlockingShell(context)
    }

    private suspend fun runBlockingShell(context: Context): Outcome =
        withContext(Dispatchers.IO) {
            val self = ComponentName(context, ScreenRecognitionService::class.java).flattenToString()
            try {
                val svc = service() ?: return@withContext shizukuGone("拿不到 IShizukuService")
                val current = settingsGet(svc, KEY_SERVICES)
                val joined = appendSelf(current, self)
                val enabledOn = settingsGet(svc, KEY_ENABLED)?.trim() == "1"
                Log.i(TAG, "读数：services=${current.orNull()} enabled=$enabledOn")
                when {
                    joined != normalize(current) -> {
                        // 串里没有本组件：首次启用或被 ROM 整串清掉——追加 + 打开总闸
                        settingsPut(svc, KEY_SERVICES, joined)
                        if (!enabledOn) settingsPut(svc, KEY_ENABLED, "1")
                        verify(svc, self, "追加后")
                    }
                    !enabledOn -> {
                        // 串在、总闸没开：只补总闸（最小动作，不碰串）
                        settingsPut(svc, KEY_ENABLED, "1")
                        verify(svc, self, "补总闸后")
                    }
                    else -> {
                        // 串在、总闸开着、服务却没绑：ROM 掉绑定的病根——摘除再回填触发重绑
                        settingsPut(svc, KEY_SERVICES, removeSelf(normalize(current), self))
                        Thread.sleep(REBIND_GAP_MS)
                        settingsPut(svc, KEY_SERVICES, joined)
                        verify(svc, self, "补绑后")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "急救失败", e)
                fail("异常：${e.javaClass.simpleName}: ${e.message}")
                Outcome.WRITE_FAILED
            }
        }

    // ── 纯串运算（无 Android 依赖，JVM 可测） ──────────────────────────

    /** 规范化：拆冒号、去空白、滤空元素、保序去重后重拼。null/空串 → 空串。 */
    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val seen = LinkedHashSet<String>()
        for (part in raw.split(':')) {
            val t = part.trim()
            if (t.isNotEmpty()) seen.add(t)
        }
        return seen.joinToString(":")
    }

    /** 本组件在不在规范化串里（大小写不敏感，与 [com.meapet.mobile.screen.ScreenRecognitionAccess] 同口径）。 */
    fun componentIn(norm: String, self: String): Boolean =
        norm.split(':').any { it.equals(self, ignoreCase = true) }

    /** 把本组件追加进旧串（缺失才加）。返回写入目标串。 */
    fun appendSelf(raw: String?, self: String): String {
        val norm = normalize(raw)
        if (componentIn(norm, self)) return norm
        return if (norm.isEmpty()) self else "$norm:$self"
    }

    /** 从规范化串里摘掉本组件（补绑用）。 */
    fun removeSelf(norm: String, self: String): String =
        norm.split(':').filterNot { it.equals(self, ignoreCase = true) }.joinToString(":")

    // ── binder 调用 ──────────────────────────────────────────────────

    private fun service(): IShizukuService? {
        if (!Shizuku.pingBinder()) return null
        if (Shizuku.getVersion() < MIN_SERVER_VERSION) {
            Log.i(TAG, "Shizuku 服务端版本 ${Shizuku.getVersion()} 过老（需 ≥$MIN_SERVER_VERSION），本路不启用")
            return null
        }
        return try {
            val binder = Shizuku.getBinder() ?: return null
            IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
        } catch (e: RemoteException) {
            Log.w(TAG, "拿 IShizukuService 失败", e)
            null
        }
    }

    private fun settingsGet(svc: IShizukuService, key: String): String? =
        exec(svc, arrayOf("settings", "get", SETTINGS_NS, key))
            ?.takeUnless { it == "null" || it.isBlank() }

    private fun settingsPut(svc: IShizukuService, key: String, value: String) {
        val out = exec(svc, arrayOf("settings", "put", SETTINGS_NS, key, value))
        if (out == null) throw IOException("settings put $key 无输出（进程提前退出）")
    }

    /** 跑一条命令，返回 stdout（trim 过）；非零退出/超时/IO 错误抛出。stderr 仅日志。 */
    private fun exec(svc: IShizukuService, cmd: Array<String>): String? =
        kotlinx.coroutines.runBlocking {
            withTimeout(CMD_TIMEOUT_MS) {
                Log.d(TAG, "exec: ${cmd.joinToString(" ")}")
                val proc: IRemoteProcess = svc.newProcess(cmd, null, null)
                try {
                    val err = readAll(proc.errorStream)
                    if (err.isNotBlank()) Log.w(TAG, "exec stderr: ${err.trim()}")
                    val out = readAll(proc.inputStream)
                    val code = proc.waitFor()
                    if (code != 0) throw IOException("${cmd.first()} 退出码 $code")
                    out.trim()
                } finally {
                    runCatching { proc.destroy() }
                }
            }
        }

    /** ParcelFileDescriptor 没有 readText；按 EOF 边界读到文件尾。 */
    private fun readAll(fd: ParcelFileDescriptor): String =
        ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
            input.bufferedReader().readText()
        }

    /** put 后的回读校验：串里真有本组件且总闸为 1 才算成。 */
    private fun verify(svc: IShizukuService, self: String, stage: String): Outcome {
        val back = settingsGet(svc, KEY_SERVICES)
        val enabled = settingsGet(svc, KEY_ENABLED)?.trim() == "1"
        return if (back != null && componentIn(normalize(back), self) && enabled) {
            Log.i(TAG, "$stage 回读通过：services=$back")
            Outcome.ENABLED
        } else {
            fail("$stage 回读不符：services=${back.orNull()} enabled=$enabled")
            Outcome.WRITE_FAILED
        }
    }

    private fun shizukuGone(reason: String): Outcome {
        Log.i(TAG, "Shizuku 中途失效：$reason")
        fail(reason)
        return Outcome.SHIZUKU_UNAVAILABLE
    }

    private fun fail(reason: String) {
        lastFailureReason = reason
    }

    private fun String?.orNull(): String = this ?: "null"
}
