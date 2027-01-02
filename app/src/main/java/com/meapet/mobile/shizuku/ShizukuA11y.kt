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

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.meapet.mobile.screen.ScreenRecognitionService
import com.meapet.mobile.stellar.PrivilegedShell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 特权通道的无障碍急救（shizuku-support 第二步）：经 [com.meapet.mobile.stellar.PrivilegedShell]
 * 统一 shell 通道（**Stellar 优先、Shizuku 兜底**，用户指令 2027-01「权限共享」）以 shell 身份
 * 执行 `settings get/put secure`，恢复或补写本应用识屏服务的无障碍启用串。
 *
 * 动机（voice 2026-11-14）：部分 ROM 每次启动应用后要重去设置授权无障碍、或进程结束后权限丢失；
 * 特权服务端常驻，可在启动时救一次。
 *
 * ## 为什么是 settings
 * `enabled_accessibility_services` 的属主是 shell（uid 2000）——两条通道的服务端都以 shell 运行。
 * `newProcess` 收 argv 数组、不过 shell 重解析，冒号分隔的整串作为一个参数传入，无引号/转义问题。
 * 裁决口径（2026-11-26 修订）：**只要特权通道已授权（用户已显式授予特权信任），首次 ABSENT 也主动补齐**——
 * 推翻 2026-11-14 "ABSENT 且旗标缺席绝不代写" 的旧边界（人裁：有授权就主动获取所有需要的权限）。
 * 启动路径结果只进日志、不弹 UI；显式补救入口在识屏设置页「启动无障碍」按钮
 * （原双击菜单项已移走），另 [com.meapet.mobile.screen.ScreenRecognitionController.readScreen]
 * 在用到无障碍却发现服务未连时也会按需补一次。
 *
 * ## 读写口径
 * - **追加式写**：先 get 旧串，缺失才追加本组件；直接覆写会抹掉其它应用的无障碍服务
 *   （2026-11-08 实验亲手犯过，社区有成例），此错绝不重犯。
 * - **回读校验**：put 后重新 get 确认串里真有本组件且总闸为 1，不信任 put 的静默成功。
 * - **健康短路**：[run] 的 attached=true（服务已连上）时直接 [Outcome.ALREADY_ON]，绝不写设置。
 * - **补绑**：串在、总闸在、服务却没绑（ROM 掉绑定的病根）时，先摘本组件再回填触发重绑。
 *   摘除与回填之间的窗里若本进程死掉，串中会暂缺本组件，最坏退回"须手动再开"。
 *
 * ## 依赖面（2027-01 改造后）
 * shell 执行全部委托 [com.meapet.mobile.stellar.PrivilegedShell]：Stellar 走**内嵌**的
 * 无线调试框架（[com.meapet.mobile.stellar.StellarLocal]，vendor 自 roro2239/Stellar，
 * 应用自己持有 ADB 会话），Shizuku 走原
 * [com.meapet.mobile.shizuku.ShizukuShell]（rikka api 13.1.2，服务端 ≥13）。本对象不再
 * 直接持任何 I*Service 类型。[Outcome.SHIZUKU_UNAVAILABLE] 枚举名保留（调用方与测试引用），
 * 语义 = 「特权通道不可用」。
 */
object ShizukuA11y {

    private const val TAG = "ShizukuA11y"

    private const val SETTINGS_NS = "secure"
    private const val KEY_SERVICES = "enabled_accessibility_services"
    private const val KEY_ENABLED = "accessibility_enabled"

    // newProcess/超时常量已移到公共通道（ShizukuShell / StellarLocal，CMD_TIMEOUT_MS）。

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
        if (PrivilegedShell.source(context) == PrivilegedShell.Source.NONE) {
            Log.i(TAG, "急救：特权通道不可用（Stellar/Shizuku 未装/未运行/未授权），放弃")
            return Outcome.SHIZUKU_UNAVAILABLE
        }
        return runBlockingShell(context)
    }

    private suspend fun runBlockingShell(context: Context): Outcome =
        withContext(Dispatchers.IO) {
            val self = ComponentName(context, ScreenRecognitionService::class.java).flattenToString()
            // 通道复查：run() 判定与这里之间可能恰好失效（服务被杀/授权被撤）。
            if (PrivilegedShell.source(context) == PrivilegedShell.Source.NONE) {
                return@withContext shizukuGone("特权通道已失效")
            }
            try {
                val current = settingsGet(context, KEY_SERVICES)
                val joined = appendSelf(current, self)
                val enabledOn = settingsGet(context, KEY_ENABLED)?.trim() == "1"
                Log.i(TAG, "读数：services=${current.orNull()} enabled=$enabledOn")
                when {
                    joined != normalize(current) -> {
                        // 串里没有本组件：首次启用或被 ROM 整串清掉——追加 + 打开总闸
                        settingsPut(context, KEY_SERVICES, joined)
                        if (!enabledOn) settingsPut(context, KEY_ENABLED, "1")
                        verify(context, self, "追加后")
                    }
                    !enabledOn -> {
                        // 串在、总闸没开：只补总闸（最小动作，不碰串）
                        settingsPut(context, KEY_ENABLED, "1")
                        verify(context, self, "补总闸后")
                    }
                    else -> {
                        // 串在、总闸开着、服务却没绑：ROM 掉绑定的病根——摘除再回填触发重绑
                        settingsPut(context, KEY_SERVICES, removeSelf(normalize(current), self))
                        delay(REBIND_GAP_MS)
                        settingsPut(context, KEY_SERVICES, joined)
                        verify(context, self, "补绑后")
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

    // ── shell 调用（统一通道路由 [PrivilegedShell]：Stellar 优先、Shizuku 兜底） ──

    private suspend fun settingsGet(context: Context, key: String): String? =
        PrivilegedShell.execOrNull(context, arrayOf("settings", "get", SETTINGS_NS, key))

    private suspend fun settingsPut(context: Context, key: String, value: String) {
        // settings put 成功时无 stdout；exec 已在非零退出/超时时抛异常，忽略输出即可。
        PrivilegedShell.exec(context, arrayOf("settings", "put", SETTINGS_NS, key, value))
    }

    /** put 后的回读校验：串里真有本组件且总闸为 1 才算成。 */
    private suspend fun verify(context: Context, self: String, stage: String): Outcome {
        val back = settingsGet(context, KEY_SERVICES)
        val enabled = settingsGet(context, KEY_ENABLED)?.trim() == "1"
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
