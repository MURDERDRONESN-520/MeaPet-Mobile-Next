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

package com.meapet.mobile.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.meapet.mobile.core.resolveDarkTheme

/**
 * 主题切换时颜色平滑渐变时长（毫秒）。
 *
 * 与 Material You 指南的 400ms tween 口径一致：切换深浅模式或种子色时，
 * 整套语义色角色同步水彩式过渡，避免硬切闪烁。
 */
private const val THEME_COLOR_ANIM_MS = 400

/**
 * MeaPet 主题。
 *
 * @param themeMode "dark" / "light" / "system"(null)
 * @param dynamicColor 是否使用 Material You 动态取色（Android 12+）
 * @param colorPreset 颜色预设 ID（dynamicColor=true 时无效）
 */
@Composable
fun MeaPetTheme(
    themeMode: String? = null,
    dynamicColor: Boolean = true,
    colorPreset: String = "default",
    content: @Composable () -> Unit
) {
    val darkTheme = isDarkTheme(themeMode)

    val baseColorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> {
            val preset = findPreset(colorPreset)
            if (darkTheme) preset.dark else preset.light
        }
    }

    // 切换主题模式 / 种子色时所有核心语义角色平滑过渡，避免整屏硬闪。
    val colorScheme = baseColorScheme.animated()

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = MeaPetShapes,
        content = content
    )
}

/**
 * Compose 场景主题判断。
 *
 * 纯逻辑（[resolveDarkTheme] / 系统夜间检测 / context 版 `isDarkTheme`）位于
 * [com.meapet.mobile.core]，供非 Compose 场景（悬浮窗 Service 等）复用，
 * 避免 live2d 等平台层反向依赖 UI 层（分层约束）。
 */
@Composable
fun isDarkTheme(themeMode: String?): Boolean =
    resolveDarkTheme(themeMode, isSystemInDarkTheme())

/** 单个颜色角色的动画包装，统一使用主题过渡时长。 */
@Composable
private fun animatedRole(
    target: Color,
    spec: AnimationSpec<Color>,
    label: String,
): Color = animateColorAsState(
    targetValue = target,
    animationSpec = spec,
    label = label,
).value

/**
 * 把整个 [ColorScheme] 的语义色角色包装成 400ms 渐变。
 *
 * 覆盖 primary / secondary / tertiary 及其容器、background / surface 系列、
 * outline / error 与反色角色；切换主题时 `MaterialTheme.colorScheme.*` 的
 * 消费方（按钮、卡片、文字、指示器）都会随之平滑过渡。
 */
@Composable
fun ColorScheme.animated(durationMillis: Int = THEME_COLOR_ANIM_MS): ColorScheme {
    val spec = tween<Color>(durationMillis = durationMillis)
    return copy(
        primary = animatedRole(primary, spec, "primary"),
        onPrimary = animatedRole(onPrimary, spec, "onPrimary"),
        primaryContainer = animatedRole(primaryContainer, spec, "primaryContainer"),
        onPrimaryContainer = animatedRole(onPrimaryContainer, spec, "onPrimaryContainer"),
        inversePrimary = animatedRole(inversePrimary, spec, "inversePrimary"),
        secondary = animatedRole(secondary, spec, "secondary"),
        onSecondary = animatedRole(onSecondary, spec, "onSecondary"),
        secondaryContainer = animatedRole(secondaryContainer, spec, "secondaryContainer"),
        onSecondaryContainer = animatedRole(onSecondaryContainer, spec, "onSecondaryContainer"),
        tertiary = animatedRole(tertiary, spec, "tertiary"),
        onTertiary = animatedRole(onTertiary, spec, "onTertiary"),
        tertiaryContainer = animatedRole(tertiaryContainer, spec, "tertiaryContainer"),
        onTertiaryContainer = animatedRole(onTertiaryContainer, spec, "onTertiaryContainer"),
        background = animatedRole(background, spec, "background"),
        onBackground = animatedRole(onBackground, spec, "onBackground"),
        surface = animatedRole(surface, spec, "surface"),
        onSurface = animatedRole(onSurface, spec, "onSurface"),
        surfaceVariant = animatedRole(surfaceVariant, spec, "surfaceVariant"),
        onSurfaceVariant = animatedRole(onSurfaceVariant, spec, "onSurfaceVariant"),
        surfaceTint = animatedRole(surfaceTint, spec, "surfaceTint"),
        inverseSurface = animatedRole(inverseSurface, spec, "inverseSurface"),
        inverseOnSurface = animatedRole(inverseOnSurface, spec, "inverseOnSurface"),
        error = animatedRole(error, spec, "error"),
        onError = animatedRole(onError, spec, "onError"),
        errorContainer = animatedRole(errorContainer, spec, "errorContainer"),
        onErrorContainer = animatedRole(onErrorContainer, spec, "onErrorContainer"),
        outline = animatedRole(outline, spec, "outline"),
        outlineVariant = animatedRole(outlineVariant, spec, "outlineVariant"),
        scrim = animatedRole(scrim, spec, "scrim"),
        surfaceBright = animatedRole(surfaceBright, spec, "surfaceBright"),
        surfaceDim = animatedRole(surfaceDim, spec, "surfaceDim"),
        surfaceContainerLowest = animatedRole(surfaceContainerLowest, spec, "scLowest"),
        surfaceContainerLow = animatedRole(surfaceContainerLow, spec, "scLow"),
        surfaceContainer = animatedRole(surfaceContainer, spec, "sc"),
        surfaceContainerHigh = animatedRole(surfaceContainerHigh, spec, "scHigh"),
        surfaceContainerHighest = animatedRole(surfaceContainerHighest, spec, "scHighest"),
    )
}
