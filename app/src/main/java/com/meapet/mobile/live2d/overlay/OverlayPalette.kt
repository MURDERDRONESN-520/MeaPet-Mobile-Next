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

package com.meapet.mobile.live2d.overlay

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import com.meapet.mobile.core.isDarkTheme
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.settings.SettingsManager

/**
 * 悬浮窗配色板。
 *
 * 悬浮窗是纯 View 界面（非 Compose），无法直接读取
 * [com.meapet.mobile.ui.theme.MeaPetTheme] 的 ColorScheme。这里读取用户在设置里选的
 * 主题（颜色预设 / 动态取色 / 明暗模式），按 ui/theme/Color.kt 相同的 seed 派生规则
 * 还原菜单、气泡、输入栏用到的几个颜色，保证悬浮窗与主界面观感一致。
 *
 * 动态取色（Material You，Android 12+）：主界面用 `dynamicLight/DarkColorScheme`，
 * 悬浮窗无窗口 token，改读系统动态色资源 `android.R.color.system_accent1_*`
 * （与系统 Material You 色板同源），取 accent1_600（浅）/ accent1_200（深）作 seed；
 * 读不到（部分 ROM 阉割）再回退壁纸主色、最终回退所选预设。
 */
object OverlayPalette {

    /** 各预设 seed 主色，与 ui/theme/Color.kt 的 S_* 常量一一对应。 */
    private val PRESET_SEEDS: Map<String, Int> = mapOf(
        "default" to 0xFF6650A4.toInt(),
        "ocean" to 0xFF006492.toInt(),
        "forest" to 0xFF2E7D32.toInt(),
        "sunset" to 0xFFB85C00.toInt(),
        "rose" to 0xFFB54E6A.toInt(),
        "mono" to 0xFF4A4A4A.toInt(),
        "sky" to 0xFF5B8FA8.toInt(),
        "sage" to 0xFF6B9E7A.toInt(),
        "lilac" to 0xFF9A7FA8.toInt(),
        "terracotta" to 0xFFA87A6A.toInt(),
        "amber" to 0xFFB59A5A.toInt(),
        "steel" to 0xFF6A7A8A.toInt(),
    )

    /** 依据用户主题设置取一套悬浮窗颜色。 */
    fun resolve(context: Context): OverlayColors {
        val app = context.applicationContext
        val settings = (app as? MeaPetApplication)?.container?.settingsManager
            ?: SettingsManager(app)
        val themeMode = settings.getThemeMode()
        val presetId = settings.getColorPreset()
        val dynamicOn = settings.isDynamicColorEnabled()
        val dark = isDarkTheme(context, themeMode)

        // 动态取色（Android 12+）：优先系统动态色资源（与主界面 dynamicColorScheme 同源），
        // 读不到再用壁纸主色近似，最终回退所选预设
        val seed = if (dynamicOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            systemDynamicSeed(context, dark)
                ?: wallpaperSeed(context)
                ?: (PRESET_SEEDS[presetId] ?: PRESET_SEEDS.getValue("default"))
        } else {
            PRESET_SEEDS[presetId] ?: PRESET_SEEDS.getValue("default")
        }

        return if (dark) darkColors(seed) else lightColors(seed)
    }

    /**
     * 系统动态色（Material You）：读 `android.R.color.system_accent1_*`。
     * 浅色取 accent1_600、深色取 accent1_200（与 dynamicColorScheme 的 primary 明度接近）。
     * 返回 null 表示该 ROM 未提供（部分国产 ROM 阉割了动态色资源）。
     */
    @SuppressLint("NewApi")
    private fun systemDynamicSeed(context: Context, dark: Boolean): Int? {
        return try {
            val resId = if (dark) android.R.color.system_accent1_200
                        else android.R.color.system_accent1_600
            context.getColor(resId)
        } catch (_: Exception) {
            null
        }
    }

    /** 壁纸主色（依次取 primary → secondary → tertiary）。仅 API S+ 调用（动态取色分支已检查）。 */
    @SuppressLint("NewApi", "UNNECESSARY_SAFE_CALL")
    private fun wallpaperSeed(context: Context): Int? {
        val wc = try {
            WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (_: Exception) {
            null
        } ?: return null
        return listOf(
            wc.primaryColor?.toArgb(),
            wc.secondaryColor?.toArgb(),
            wc.tertiaryColor?.toArgb(),
        ).firstNotNullOfOrNull { it }
    }

    /** 浅色套（seed 未提亮，对齐 ui/theme/Color.kt 的 lightScheme）。 */
    private fun lightColors(seed: Int): OverlayColors = OverlayColors(
        primary = darken(seed, 0.35f),
        onPrimary = lighten(seed, 0.95f),
        surfaceVariant = lighten(seed, 0.92f),
        onSurfaceVariant = darken(seed, 0.3f),
        onSurface = darken(seed, 0.5f),
    )

    /** 深色套（seed 提亮 50% 后派生，对齐 darkScheme）。 */
    private fun darkColors(seed: Int): OverlayColors {
        val sp = lighten(seed, 0.5f)
        return OverlayColors(
            primary = sp,
            onPrimary = darken(sp, 0.85f),
            surfaceVariant = darken(sp, 0.75f),
            onSurfaceVariant = lighten(sp, 0.4f),
            onSurface = lighten(sp, 0.55f),
        )
    }

    /** 与 Color.kt lighten 一致：c + (1-c)*f。 */
    private fun lighten(c: Int, f: Float): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return Color.rgb(
            (r + (255 - r) * f).toInt(),
            (g + (255 - g) * f).toInt(),
            (b + (255 - b) * f).toInt(),
        )
    }

    /** 与 Color.kt darken 一致：c*(1-f)。 */
    private fun darken(c: Int, f: Float): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return Color.rgb(
            (r * (1 - f)).toInt(),
            (g * (1 - f)).toInt(),
            (b * (1 - f)).toInt(),
        )
    }
}

/**
 * 一套悬浮窗颜色。字段语义对齐 Material3 ColorScheme 的对应色（light / dark）。
 *
 * @param primary 主色：发送按钮、加载指示。
 * @param onPrimary 主色上的文字 / 图标色。
 * @param surfaceVariant 表面变体色：气泡、输入栏、菜单卡片底色。
 * @param onSurfaceVariant 表面变体上的文字色（气泡正文、占位符）。
 * @param onSurface 普通表面文字色（菜单项）。
 */
data class OverlayColors(
    val primary: Int,
    val onPrimary: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val onSurface: Int,
)
