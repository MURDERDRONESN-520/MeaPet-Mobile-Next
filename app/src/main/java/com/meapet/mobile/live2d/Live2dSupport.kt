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

package com.meapet.mobile.live2d

import android.util.Log

/**
 * Live2D 原生核心可用性判定。
 *
 * ## 为什么需要
 * 统一后端（Ayagami JNI，live2d-ayagmi-migration）的可用性探测。
 * 官方 SDK 的 Core AAR 缺 `armeabi-v7a` 时 v7a 设备会 `UnsatisfiedLinkError` 闪退，
 * 所以历史上先探测再启动。现在 Ayagami 库覆盖 v7a/v8a，探测保留作为 dlopen 失败
 * （异常 ROM / 缺库）的兜底：失败就整体降级为「无 Live2D」模式（背景退回纯色/壁纸、
 * 无模型、无触摸语音、不提供悬浮窗），聊天等其余功能完全不受影响。
 *
 * ## 生命周期
 * [isAvailable] 只探测一次并缓存（`lazy`），探测本身不产生副作用；成功时后续
 * [AyagamiBridge] 的 `System.loadLibrary` 复用系统已加载的库。
 *
 * 统一后端的源码、版本与许可证见 `tools/ayagami-android/README.md` 与 `NOTICE.md`。
 */
object Live2dSupport {

    private const val TAG = "Live2dSupport"

    /** 统一后端的 JNI 库名（live2d-ayagmi-migration：随 jniLibs 打包，v7a/v8a 都有）。 */
    internal const val CORE_LIBRARY = "ayagami_android"

    /**
     * 尝试加载 Live2D 原生库。
     *
     * 抽成带注入参数的纯函数，便于在 JVM 单测里验证「加载失败 → 返回 false」这条分支
     * （真机之外没法让 `System.loadLibrary` 可控地失败）。
     *
     * @param load 实际加载动作；抛 [LinkageError] 视为不可用
     * @return 加载成功为 true
     */
    internal fun probe(load: () -> Unit): Boolean = try {
        load()
        true
    } catch (e: LinkageError) {
        // UnsatisfiedLinkError（本 ABI 无 .so）及其它链接错误：按不可用处理，不上抛
        false
    } catch (e: SecurityException) {
        // 少数 ROM 会以安全异常拒绝 dlopen；同样只降级，不让启动失败
        false
    }

    /**
     * 本设备/本构建是否可用 Live2D。
     *
     * false 时所有 Live2D 入口都应跳过：不排模型加载、不提供悬浮窗，
     * 但背景壁纸与聊天功能保持可用。
     */
    val isAvailable: Boolean by lazy {
        val loaded = probe { System.loadLibrary(CORE_LIBRARY) }
        if (loaded) {
            Log.d(TAG, "Live2D native core available")
        } else {
            Log.w(
                TAG,
                "Live2D native core NOT available for this ABI ($CORE_LIBRARY); " +
                    "degrading to wallpaper-only background"
            )
        }
        loaded
    }

    /** 是否因缺少原生库而处于降级模式（供 UI 提示与悬浮窗入口判断）。 */
    val isDegraded: Boolean get() = !isAvailable
}
