/*
 * Copyright (c) 2026 llz121517
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.core

import android.content.Context
import android.content.res.Configuration

/**
 * 主题解析纯逻辑（非 Compose 场景，含悬浮窗 Service / 工具类）。
 *
 * 放在 core（基础设施层）而非 ui.theme，避免 live2d.overlay 等平台层
 * 反向依赖 UI 层（分层约束）；Compose 场景的薄封装见
 * [com.meapet.mobile.ui.theme.isDarkTheme]。
 */

/** 解析主题模式是否深色；"system"（或空）时使用传入的系统深色值。 */
fun resolveDarkTheme(themeMode: String?, systemDark: Boolean): Boolean = when (themeMode) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}

/** Android 系统当前是否夜间模式（基于 context 配置）。 */
fun isSystemNight(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

/** 基于 context 解析主题模式是否深色（Service / 工具类使用）。 */
fun isDarkTheme(context: Context, themeMode: String?): Boolean =
    resolveDarkTheme(themeMode, isSystemNight(context))
