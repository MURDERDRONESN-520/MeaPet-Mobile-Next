package com.meapet.mobile.ui.screen.settings

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
//  外观：背景壁纸、气泡透明度、主题模式与配色预设
// ═══════════════════════════════════════════════════

/** 背景壁纸：当前预览 + 从相册选图 + 恢复默认 + 模糊强度。 */
@Composable
internal fun BackgroundWallpaperSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    SectionTitle(stringResource(R.string.settings_section_wallpaper))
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
            .clip(RoundedCornerShape(12.dp))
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

/** 外观：背景壁纸 + 聊天气泡透明度 + 主题（模式 / 动态颜色 / 颜色预设）。 */
@Composable
internal fun AppearanceSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    // ── 背景壁纸 ──
    BackgroundWallpaperSection(state, viewModel, darkTheme)

    Spacer(Modifier.height(12.dp))

    // ── 聊天气泡 ──
    // 透明度滑杆（0.2~1.0）。用本地 remember 拖动顺滑，松手才落盘（与语速一致）。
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

    Spacer(Modifier.height(12.dp))

    // ── 悬浮窗长宽（dp）──
    // 窗口本来就是矩形，那就直接让人报两个数，而不是给一个「倍数」让他猜最后剩多少空白。
    // 留空或 0 = 交还给自动量测的内容框尺寸；悬浮窗里捏合改完写的也是这一格，两边同一个真值。
    fun fmtDp(v: Float) = if (v > 0f) v.toInt().toString() else ""
    var localWinW by remember { mutableStateOf(fmtDp(state.overlayWinWDp)) }
    var localWinH by remember { mutableStateOf(fmtDp(state.overlayWinHDp)) }
    LaunchedEffect(state.overlayWinWDp, state.overlayWinHDp) {
        val w = fmtDp(state.overlayWinWDp)
        val h = fmtDp(state.overlayWinHDp)
        if (localWinW != w) localWinW = w
        if (localWinH != h) localWinH = h
    }
    Text(
        text = stringResource(R.string.settings_overlay_size_title),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = localWinW,
            onValueChange = { localWinW = it.filter(Char::isDigit).take(3) },
            modifier = Modifier
                .weight(1f)
                .saveOnFocusChange { commitOverlayWinSize(localWinW, localWinH, viewModel) },
            label = { Text(stringResource(R.string.settings_overlay_size_w)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true
        )
        OutlinedTextField(
            value = localWinH,
            onValueChange = { localWinH = it.filter(Char::isDigit).take(3) },
            modifier = Modifier
                .weight(1f)
                .saveOnFocusChange { commitOverlayWinSize(localWinW, localWinH, viewModel) },
            label = { Text(stringResource(R.string.settings_overlay_size_h)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true
        )
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.settings_overlay_size_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        OutlinedButton(
            onClick = {
                localWinW = ""
                localWinH = ""
                viewModel.updateOverlayWinSizeDp(0f, 0f)
            }
        ) {
            Text(stringResource(R.string.settings_overlay_size_auto))
        }
    }

    Spacer(Modifier.height(12.dp))
    SectionTitle(stringResource(R.string.settings_section_theme))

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
    AnimatedVisibility(
        visible = !(state.enableDynamicColor && dynamicColorSupported),
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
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
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(8.dp),
                    tonalElevation = 2.dp,
                    shadowElevation = 8.dp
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
                    color = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = RoundedCornerShape(8.dp),
                    tonalElevation = 2.dp,
                    shadowElevation = 8.dp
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

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable { onSelect(preset.id) }
                        .width(56.dp)
                ) {
                    // 色块圆
                    val borderMod = if (isSelected) {
                        Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    } else {
                        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), CircleShape)
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(preset.seed)
                            .then(borderMod)
                    )
                    Spacer(Modifier.height(4.dp))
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
private fun commitOverlayWinSize(wText: String, hText: String, viewModel: SettingsViewModel) {
    val w = wText.toIntOrNull() ?: 0
    val h = hText.toIntOrNull() ?: 0
    viewModel.updateOverlayWinSizeDp(w.toFloat(), h.toFloat())
}
