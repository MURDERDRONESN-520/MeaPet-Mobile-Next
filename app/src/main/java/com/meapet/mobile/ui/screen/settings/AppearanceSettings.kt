/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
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

package com.meapet.mobile.ui.screen.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.ui.theme.THEME_PRESETS
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ═══════════════════════════════════════════════════
//  外观：壁纸与背景、形象、悬浮窗窗口、桌宠外观、主题
//  （五卡卡序人 2026-11-15 裁；各卡标题由 SettingsCard 出）
// ═══════════════════════════════════════════════════

/** 桌宠名：从对话页的人设区挪进外观（人 2026-11-15 裁）——名字属于桌宠，不属于 prompt。 */
@Composable
internal fun PetNameSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel
) {
    var petName by remember(state.petName) { mutableStateOf(state.petName) }
    OutlinedTextField(
        value = petName,
        onValueChange = { petName = it },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange { viewModel.savePetName(petName) },
        label = { Text(stringResource(R.string.settings_pet_name_label)) },
        supportingText = { Text(stringResource(R.string.settings_pet_name_desc)) },
        singleLine = true
    )
}

/**
 * 悬浮窗窗口：窗口长宽比在前、启用自动在后（卡序人 2026-11-15 裁）。
 *
 * 这一节只管**形状**。大小是连续量，数字框给不出手感，交回悬浮窗里的手势：
 * 两指捏立绘、三指捏窗口。比例预填的是量测到的立绘外接框，所以一进来就有数、不是空框。
 */
@Composable
internal fun OverlayWindowSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    val ratioW = state.overlayRatioW.toInt().coerceAtLeast(0).toString()
    val ratioH = state.overlayRatioH.toInt().coerceAtLeast(0).toString()
    var localRatioW by remember { mutableStateOf(ratioW) }
    var localRatioH by remember { mutableStateOf(ratioH) }
    LaunchedEffect(ratioW, ratioH) {
        if (localRatioW != ratioW) localRatioW = ratioW
        if (localRatioH != ratioH) localRatioH = ratioH
    }
    Text(
        text = stringResource(R.string.settings_overlay_ratio_title),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = localRatioW,
            onValueChange = { localRatioW = it.filter(Char::isDigit).take(3) },
            modifier = Modifier
                .weight(1f)
                .saveOnFocusChange { commitOverlayRatio(localRatioW, localRatioH, viewModel) },
            label = { Text(stringResource(R.string.settings_overlay_ratio_w)) },
            enabled = !state.overlayWinAuto,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true
        )
        OutlinedTextField(
            value = localRatioH,
            onValueChange = { localRatioH = it.filter(Char::isDigit).take(3) },
            modifier = Modifier
                .weight(1f)
                .saveOnFocusChange { commitOverlayRatio(localRatioW, localRatioH, viewModel) },
            label = { Text(stringResource(R.string.settings_overlay_ratio_h)) },
            enabled = !state.overlayWinAuto,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true
        )
    }

    Spacer(Modifier.height(12.dp))

    // 自动开关不给说明（人 2026-11-15 裁：介绍不进设置页）——
    // 自动量测时下面两框变灰，本身就是状态提示
    SettingsSwitchRow(
        label = stringResource(R.string.settings_overlay_auto),
        checked = state.overlayWinAuto,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateOverlayWinAuto(it) }
    )

    // 跟随手指：手指在屏幕任意位置移动时模型转头看过去。
    // 说明只给状态提示（需 Shizuku 授权读触摸），介绍归 README。
    SettingsSwitchRow(
        label = stringResource(R.string.settings_overlay_touch_follow),
        description = stringResource(R.string.settings_overlay_touch_follow_desc),
        checked = state.overlayTouchFollow,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateOverlayTouchFollow(it) }
    )

    // 触摸穿透锁定（overlay-touch-lock）：锁定后窗口带 FLAG_NOT_TOUCHABLE，
    // 完全不响应触摸、点击直接映射到窗下应用；解锁也在这里（锁定后窗上没有任何入口）。
    // 悬浮窗上连续 5 次轻触也会弹询问，确认后落到同一格。
    SettingsSwitchRow(
        label = stringResource(R.string.settings_overlay_touch_locked),
        description = stringResource(R.string.settings_overlay_touch_locked_desc),
        checked = state.overlayTouchLocked,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateOverlayTouchLocked(it) }
    )
}

/**
 * 壁纸与背景：预览 + 选图/恢复默认 + 模糊强度，附聊天气泡与命令预览两条透明度滑杆
 * （人 2026-11-15 裁的四格一卡：壁纸选择、背景模糊、气泡透明度、斜杠预览透明度）。
 * 标题由所在卡的 SettingsCard 出。
 */
@Composable
internal fun BackgroundWallpaperSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    Text(
        text = stringResource(R.string.settings_wallpaper_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
        modifier = Modifier.padding(bottom = 8.dp)
    )

    // 相册选图（PickVisualMedia，免权限；activity-compose 已内置）
    val pickMedia = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { viewModel.importWallpaper(it) }
    }

    // ── 模糊强度（本地拖动状态）──
    // 仅在有壁纸时启用。用本地 remember 拖动顺滑，松手才落盘（与语速/透明度一致）。
    // 先于预览声明，让预览在拖动时实时跟随。
    val blur = state.wallpaperBlur.toFloat().coerceIn(0f, 1f)
    var localBlur by remember { mutableStateOf(blur) }
    LaunchedEffect(state.wallpaperBlur) {
        if (localBlur != state.wallpaperBlur.toFloat()) {
            localBlur = state.wallpaperBlur.toFloat()
        }
    }

    // 源缩略图（未模糊）：路径不变就复用，避免随滑杆拖动反复解码原图
    var sourceThumb by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(state.wallpaperPath) {
        sourceThumb = if (state.wallpaperPath.isBlank()) null
        else withContext(Dispatchers.IO) { decodeThumbnail(state.wallpaperPath, 480) }
    }

    // 实时预览：模糊强度（localBlur）变化即在 IO 线程重算；0 = 直接显示源图。
    // σ 与 GL 渲染同源：blur→σ = 12·√blur（见 Live2dDefine.blurToSigma），再按
    // 「缩略图宽 / 屏幕宽」等比换算，保证预览模糊观感与主界面一致。
    val screenWidthPx = with(LocalDensity.current) {
        LocalConfiguration.current.screenWidthDp.dp.toPx()
    }
    val preview by produceState<Bitmap?>(initialValue = sourceThumb, sourceThumb, localBlur) {
        val src = sourceThumb
        value = if (src == null || localBlur <= 0.001f) src
        else withContext(Dispatchers.IO) {
            val sigma = com.meapet.mobile.live2d.Live2dDefine.blurToSigma(localBlur) *
                src.width / screenWidthPx
            gaussianBlurBitmap(src, sigma)
        }
    }

    // 预览盒纵横比（宽 / 高）：竖图源也按盒子比例做 cover 裁剪，不溢出盒高、不叠到下方按钮。
    // 竖图放大到宽度填满盒宽后高度远超盒高，需按比例约束（aspectRatio 锁形状），
    // 再让 Image 在盒内居中铺满并裁掉超出的上/下部分。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = ALPHA_CARD_BG)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = preview
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = stringResource(R.string.settings_wallpaper_cd_current),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(PREVIEW_ASPECT_RATIO)
                    .align(Alignment.Center),
                contentScale = ContentScale.Crop
            )
        } else {
            Text(
                text = stringResource(R.string.settings_wallpaper_default_bg),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT)
            )
        }
    }

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                pickMedia.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.settings_wallpaper_pick))
        }
        OutlinedButton(
            // 立即切纯色，撤销条由设置页统一显示
            onClick = { viewModel.clearWallpaper() },
            enabled = state.wallpaperPath.isNotBlank(),
            modifier = Modifier.weight(1f)
        ) {
            Text(stringResource(R.string.settings_reset_default))
        }
    }

    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(
            R.string.settings_wallpaper_blur_fmt,
            kotlin.math.round(localBlur * 100).toInt()
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
            alpha = if (state.wallpaperPath.isNotBlank()) 1f else 0.5f
        )
    )
    Slider(
        value = localBlur,
        onValueChange = { localBlur = it },
        onValueChangeFinished = {
            viewModel.updateWallpaperBlur(localBlur.toDouble())
        },
        valueRange = WALLPAPER_BLUR_RANGE,
        steps = WALLPAPER_BLUR_STEPS,
        enabled = state.wallpaperPath.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
    )

    Spacer(Modifier.height(12.dp))

    // ── 聊天气泡透明度（0.2~1.0；人 2026-11-15 裁归壁纸与背景卡）──
    // 用本地 remember 拖动顺滑，松手才落盘（与语速一致）。
    val alpha = state.chatBubbleAlpha.toFloat().coerceIn(0.2f, 1.0f)
    var localAlpha by remember { mutableStateOf(alpha) }
    LaunchedEffect(state.chatBubbleAlpha) {
        if (localAlpha != state.chatBubbleAlpha.toFloat()) {
            localAlpha = state.chatBubbleAlpha.toFloat()
        }
    }

    Text(
        text = stringResource(R.string.settings_bubble_alpha_fmt, (localAlpha * 100).toInt()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Slider(
        value = localAlpha,
        onValueChange = { localAlpha = it },
        onValueChangeFinished = {
            viewModel.updateChatBubbleAlpha(localAlpha.toDouble())
        },
        valueRange = CHAT_BUBBLE_ALPHA_RANGE,
        steps = CHAT_BUBBLE_ALPHA_STEPS,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
    )

    Spacer(Modifier.height(8.dp))

    // ── 斜杠命令预览弹层 ──
    // 装机实测：0.96 的底色会让底下那屏聊天文字透成残影压在读表上，所以给一条独立滑杆，
    // 默认 1.0（干净）；想透一点由自己往下滑，下限 0.6 再低就读不清命令了。
    val slashAlpha = state.slashPreviewAlpha.toFloat().coerceIn(0.6f, 1.0f)
    var localSlashAlpha by remember { mutableStateOf(slashAlpha) }
    LaunchedEffect(state.slashPreviewAlpha) {
        if (localSlashAlpha != state.slashPreviewAlpha.toFloat()) {
            localSlashAlpha = state.slashPreviewAlpha.toFloat()
        }
    }
    Text(
        text = stringResource(R.string.settings_slash_alpha_fmt, (localSlashAlpha * 100).toInt()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Slider(
        value = localSlashAlpha,
        onValueChange = { localSlashAlpha = it },
        onValueChangeFinished = { viewModel.updateSlashPreviewAlpha(localSlashAlpha.toDouble()) },
        valueRange = SLASH_PREVIEW_ALPHA_RANGE,
        steps = SLASH_PREVIEW_ALPHA_STEPS,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme))
    )
}

/** 按 maxDim 限制采样解码缩略图。 */
private fun decodeThumbnail(path: String, maxDim: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    })
}

/**
 * 可分离高斯模糊（CPU，两遍同轴，约 3σ 截断）。
 *
 * 仅在 IO 线程调用（随滑杆拖动时也会触发，保持 480px 缩略图尺度、单遍 O(n) 成本）。
 * 内核 tap 数随 σ 自适应（与 GL 33-tap / σ≤16px 的口径一致）；σ≤0.6 时截断半径不足
 * 1 像素，直接返回原图避免画质损失与多余开销。
 */
private fun gaussianBlurBitmap(src: Bitmap, sigma: Float): Bitmap {
    val w = src.width
    val h = src.height
    if (sigma <= 0.6f) return src

    val sigmaC = sigma.coerceIn(0.6f, 16f)
    val radius = (sigmaC * 3f).toInt().coerceIn(1, 33)
    val half = radius.coerceAtMost(33)

    // 预计算 (2*half+1)-tap 高斯权重（对称），并归一化
    val weights = FloatArray(2 * half + 1)
    var sum = 0f
    val twoSigma2 = 2f * sigmaC * sigmaC
    for (i in -half..half) {
        val wgt = kotlin.math.exp(-(i * i) / twoSigma2)
        weights[i + half] = wgt
        sum += wgt
    }
    for (i in weights.indices) weights[i] /= sum

    val srcPx = IntArray(w * h)
    src.getPixels(srcPx, 0, w, 0, 0, w, h)

    // 第 1 遍：水平模糊
    val tmp = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) {
            var r = 0f; var g = 0f; var b = 0f; var a = 0f
            for (i in -half..half) {
                val px = srcPx[row + (x + i).coerceIn(0, w - 1)]
                val wt = weights[i + half]
                a += ((px ushr 24) and 0xFF) * wt
                r += ((px ushr 16) and 0xFF) * wt
                g += ((px ushr 8) and 0xFF) * wt
                b += (px and 0xFF) * wt
            }
            tmp[row + x] = ((a.toInt() and 0xFF) shl 24) or
                ((r.toInt() and 0xFF) shl 16) or
                ((g.toInt() and 0xFF) shl 8) or
                (b.toInt() and 0xFF)
        }
    }

    // 第 2 遍：垂直模糊，直接写入结果
    val outPx = IntArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            var r = 0f; var g = 0f; var b = 0f; var a = 0f
            for (i in -half..half) {
                val px = tmp[(y + i).coerceIn(0, h - 1) * w + x]
                val wt = weights[i + half]
                a += ((px ushr 24) and 0xFF) * wt
                r += ((px ushr 16) and 0xFF) * wt
                g += ((px ushr 8) and 0xFF) * wt
                b += (px and 0xFF) * wt
            }
            outPx[y * w + x] = ((a.toInt() and 0xFF) shl 24) or
                ((r.toInt() and 0xFF) shl 16) or
                ((g.toInt() and 0xFF) shl 8) or
                (b.toInt() and 0xFF)
        }
    }

    return Bitmap.createBitmap(outPx, w, h, Bitmap.Config.ARGB_8888)
}

/** 主题：主题模式 + 语言 + 动态颜色 / 配色预设。标题由所在卡的 SettingsCard 出。 */
@Composable
internal fun ThemeSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    // ── 主题模式 ──
    ThemeModeSelector(
        current = state.themeMode,
        onSelect = { viewModel.updateThemeMode(it) }
    )

    Spacer(Modifier.height(12.dp))

    // ── 语言（i18n L2 试点：行标签与「跟随系统」走 stringResource，切语言立即可见）──
    // 端名词（简体中文 / English / 日本語）恒定不译——语言选择器自身语言恒定是主流做法。
    // 进本节先重读一次现值：33+ 真值在系统侧，用户可能从系统设置改过应用语言；
    // VM 跨 recreate 存活，不重读会一直显示旧档。
    LaunchedEffect(Unit) { viewModel.refreshAppLanguage() }
    val hostActivity = LocalContext.current as ComponentActivity
    LanguageSelector(
        current = state.appLanguage,
        onSelect = { viewModel.updateAppLanguage(it, hostActivity) }
    )

    Spacer(Modifier.height(12.dp))

    // ── 动态颜色开关 ──
    val dynamicColorSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    SettingsSwitchRow(
        label = stringResource(R.string.settings_dynamic_color),
        description = if (dynamicColorSupported) stringResource(R.string.settings_dynamic_color_desc)
                      else stringResource(R.string.settings_dynamic_color_unsupported),
        checked = state.enableDynamicColor && dynamicColorSupported,
        darkTheme = darkTheme,
        onCheckedChange = { if (dynamicColorSupported) viewModel.updateEnableDynamicColor(it) },
        enabled = dynamicColorSupported
    )

    // ── 颜色预设选择区（关闭动态颜色时展开） ──
    SettingsExpandableContent(visible = !(state.enableDynamicColor && dynamicColorSupported)) {
        ColorPresetSelector(
            currentPreset = state.colorPreset,
            onSelect = { viewModel.updateColorPreset(it) }
        )
    }
}

@Composable
private fun ThemeModeSelector(
    current: String,
    onSelect: (String) -> Unit
) {
    // 档名走 stringResource（i18n L3 批 A）；「跟随系统」复用语言选择器的同键串
    val followSystem = stringResource(R.string.app_language_follow_system)
    val options = listOf(
        "system" to followSystem,
        "light" to stringResource(R.string.settings_theme_mode_light),
        "dark" to stringResource(R.string.settings_theme_mode_dark),
    )
    var expanded by remember { mutableStateOf(false) }
    var showPopup by remember { mutableStateOf(false) }
    var boxWidthPx by remember { mutableStateOf(0) }
    var boxHeightPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val animProgress = remember { Animatable(0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            showPopup = true
            animProgress.animateTo(1f, animationSpec = tween(200))
        } else if (showPopup) {
            animProgress.animateTo(0f, animationSpec = tween(200))
            showPopup = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                boxWidthPx = it.size.width
                boxHeightPx = it.size.height
            }
    ) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == current }?.second ?: followSystem,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.settings_theme_mode_label)) },
            trailingIcon = {
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp
                                  else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null
                )
            },
            modifier = Modifier.fillMaxWidth()
        )

        // 透明点击层——避免与 OutlinedTextField 的内部触摸处理冲突
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { expanded = !expanded }
        )

        if (showPopup) {
            val popupWidth = with(density) { boxWidthPx.toDp().coerceAtLeast(160.dp) }
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(x = 0, y = boxHeightPx + 4),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    modifier = Modifier
                        .width(popupWidth)
                        .graphicsLayer {
                            alpha = animProgress.value
                            scaleX = 0.95f + 0.05f * animProgress.value
                            scaleY = 0.95f + 0.05f * animProgress.value
                            transformOrigin = TransformOrigin(0f, 0f)
                        },
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    // MD3 菜单规范（M3 指南 1.2：悬浮菜单用 surfaceContainerHigh）：
                    // 小圆角 + 色调高度表达层级、不用投影（M3 菜单无 drop shadow）。
                    shape = MaterialTheme.shapes.extraSmall,
                    tonalElevation = 1.dp,
                    shadowElevation = 0.dp
                ) {
                    Column {
                        options.forEach { (value, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { onSelect(value); expanded = false }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 语言选择器（i18n L2 试点）。
 *
 * 与 ThemeModeSelector 同一形态（OutlinedTextField + Popup 下拉），但改动最小化：
 * 不泛化 ThemeModeSelector（它是 private 且只有一处调用，泛化要动主题节的行为），
 * 而是复刻一份、按语言语义填参。
 *
 * **端名词不翻译**（跟随系统那一条除外）：简体中文 / English / 日本語 恒定原文，
 * 语言选择器自身语言恒定是主流做法——切到日文后下拉里仍然看得懂「English」。
 * 行标签与「跟随系统」档走 stringResource（R.string.settings_language /
 * app_language_follow_system），是 L2 唯一的 stringResource 试点：装机切语言后
 * 这一行立即可见变化，用来回填反证表。
 */
@Composable
private fun LanguageSelector(
    current: String,
    onSelect: (String) -> Unit
) {
    // 档名：端名词硬编码原文；「跟随系统」随语言切换（stringResource 试点）
    // 档名：端名词硬编码原文；「跟随系统」随语言切换（stringResource 试点）
    val followSystem = stringResource(R.string.app_language_follow_system)
    val options = listOf(
        "system" to followSystem,
        "zh-CN" to "简体中文",
        "en-US" to "English",
        "ja-JP" to "日本語",
    )
    var expanded by remember { mutableStateOf(false) }
    var showPopup by remember { mutableStateOf(false) }
    var boxWidthPx by remember { mutableStateOf(0) }
    var boxHeightPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val animProgress = remember { Animatable(0f) }

    LaunchedEffect(expanded) {
        if (expanded) {
            showPopup = true
            animProgress.animateTo(1f, animationSpec = tween(200))
        } else if (showPopup) {
            animProgress.animateTo(0f, animationSpec = tween(200))
            showPopup = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                boxWidthPx = it.size.width
                boxHeightPx = it.size.height
            }
    ) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == current }?.second ?: followSystem,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.settings_language)) },
            trailingIcon = {
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp
                                  else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null
                )
            },
            modifier = Modifier.fillMaxWidth()
        )

        // 透明点击层——避免与 OutlinedTextField 的内部触摸处理冲突（与主题模式同款）
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { expanded = !expanded }
        )

        if (showPopup) {
            val popupWidth = with(density) { boxWidthPx.toDp().coerceAtLeast(160.dp) }
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(x = 0, y = boxHeightPx + 4),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Surface(
                    modifier = Modifier
                        .width(popupWidth)
                        .graphicsLayer {
                            alpha = animProgress.value
                            scaleX = 0.95f + 0.05f * animProgress.value
                            scaleY = 0.95f + 0.05f * animProgress.value
                            transformOrigin = TransformOrigin(0f, 0f)
                        },
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    // MD3 菜单规范（M3 指南 1.2：悬浮菜单用 surfaceContainerHigh）：
                    // 小圆角 + 色调高度表达层级、不用投影（M3 菜单无 drop shadow）。
                    shape = MaterialTheme.shapes.extraSmall,
                    tonalElevation = 1.dp,
                    shadowElevation = 0.dp
                ) {
                    Column {
                        options.forEach { (value, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { onSelect(value); expanded = false }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 颜色预设选择区——色块网格。
 */@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPresetSelector(
    currentPreset: String,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            stringResource(R.string.settings_color_presets),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            THEME_PRESETS.forEach { preset ->
                val isSelected = preset.id == currentPreset
                // 选中态微交互（M3 指南 7.1）：边框宽度 / 颜色渐变 + 色块弹簧放大。
                val borderWidth by animateDpAsState(
                    targetValue = if (isSelected) 3.dp else 1.dp,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "presetBorderWidth"
                )
                val borderColor by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.primary
                                  else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    animationSpec = tween(200),
                    label = "presetBorderColor"
                )
                val scale by animateFloatAsState(
                    // 放大控制在 1.08×（40dp → ~43dp），保证不会压到下方名称标签。
                    targetValue = if (isSelected) 1.08f else 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "presetScale"
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onSelect(preset.id) }
                        .width(56.dp)
                ) {
                    // 色块圆
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .clip(CircleShape)
                            .background(preset.seed)
                            .border(borderWidth, borderColor, CircleShape)
                    )
                    // 与放大后的色块保持安全距离（缩放是图形层，不占布局高度）。
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(preset.nameRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 悬浮窗长宽输入框的落盘：只认数字，越界由 SettingsManager 夹，空/0 = 交回自动量测。
 *
 * 两个框一起写：只改一边时另一边沿用当前文本值，避免出现「宽已改、高被清零」这种半提交。
 */
private fun commitOverlayRatio(wText: String, hText: String, viewModel: SettingsViewModel) {
    val w = wText.toIntOrNull() ?: 0
    val h = hText.toIntOrNull() ?: 0
    if (w <= 0 || h <= 0) return
    viewModel.updateOverlayRatio(w.toFloat(), h.toFloat())
}
