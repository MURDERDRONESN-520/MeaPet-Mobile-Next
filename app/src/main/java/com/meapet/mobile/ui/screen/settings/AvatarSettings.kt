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

package com.meapet.mobile.ui.screen.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.meapet.mobile.R
import com.meapet.mobile.avatar.AvatarCrop
import com.meapet.mobile.avatar.AvatarSpec
import com.meapet.mobile.ui.component.rememberAvatarBitmap
import com.meapet.mobile.ui.component.filePickerHost
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel
import kotlin.math.roundToInt

/**
 * 「外观 → 头像」子页（人 2026-11-06 裁的两档）。
 *
 * 两档互斥：文本档是那 1 个字素（空=出厂 `M`），图片档是裁好的正方形 PNG。
 * 预览画 56dp 的圆（实际显示 28dp）——圆就是聊天列表那颗容器的形状，这里不另画遮罩。
 */
@Composable
internal fun AvatarSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    val pickImage = filePickerHost(viewModel.useBuiltinFilePicker()) { uri ->
        // ViewModel 自己起协程（解码在 IO），这里不再套一层 launch
        uri?.let { target -> viewModel.pickAvatarImage(target) }
    }

    val spec = AvatarSpec.decode(state.avatar)
    val isImage = spec is AvatarSpec.Image

    SectionTitle(stringResource(R.string.settings_nav_avatar))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_avatar_show),
        checked = state.showAvatar,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateShowAvatar(it) }
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        AvatarPreview(spec = spec, size = 56.dp)
        Spacer(modifier = Modifier.size(16.dp))
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = !isImage, onClick = { viewModel.useTextAvatar() })
                Text(stringResource(R.string.settings_avatar_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.size(8.dp))
                RadioButton(
                    selected = isImage,
                    // 选「图片」必须先有一张图：没有图就没有可裁的东西，直接开选图器
                    onClick = { pickImage.open(listOf("image/*")) }
                )
                Text(stringResource(R.string.settings_avatar_image), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    Spacer(modifier = Modifier.height(8.dp))
    if (isImage) {
        OutlinedButton(onClick = { pickImage.open(listOf("image/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_avatar_change_image))
        }
    } else {
        val letter = (spec as? AvatarSpec.Letter)?.text.orEmpty()
        TextField(
            value = letter,
            onValueChange = { viewModel.updateAvatarLetter(it) },
            label = { Text(stringResource(R.string.settings_avatar_letter_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = stringResource(R.string.settings_avatar_letter_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }

    state.avatarMessage?.let { message ->
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .clickable { viewModel.dismissAvatarMessage() }
        )
    }

    // 裁剪是「选完图」之后的一次性态：原图挂在 state 上，界面出现即开始裁，落地或取消即清
    state.avatarCropSource?.let { source ->
        AvatarCropDialog(source = source, viewModel = viewModel)
    }
}

/** 头像预览圆点（与聊天列表那颗同一套画法，只是更大）。 */
@Composable
private fun AvatarPreview(spec: AvatarSpec, size: Dp) {
    val letter = (spec as? AvatarSpec.Letter)?.text?.trim()?.takeIf { it.isNotEmpty() } ?: "M"
    val image = (spec as? AvatarSpec.Image)?.path.let { rememberAvatarBitmap(it) }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.settings_avatar_cd_preview),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = letter,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

/**
 * 裁剪界面：**固定取景框 + 单一变换**（成熟裁剪器都是这个形状——AOSP/CanHub 的
 * `CropImageView` 用一个 imageMatrix 做唯一真值，`fixTranslate` 保证图盖住框，取块走逆矩阵；
 * Compose 侧的库则把那个矩阵交给 `graphicsLayer`）。
 *
 * 口径只有一条：`view = source·scale + (dx, dy)`，其中
 *   · 布局盒 = 位图按 `baseScale = side / 长边` 摆的**不超过取景框**的盒子（不参与任何缩放语义）；
 *   · `graphicsLayer` 的 origin 钉在左上角，scaleX/Y = `scale / baseScale`，translation = `(dx, dy)`；
 *   · 于是绘制结果 = `source·baseScale·(scale/baseScale) + (dx, dy)` = 模型那条式子，
 *     [AvatarCrop.squareInSource] 反过来的就是画在框里的那一块，两者不可能错开。
 *
 * 为什么之前会错开：前两版都让**布局参与变换**（`offset` + `size`/`requiredSize`）。布局盒会被
 * 父约束改写入，而 contentScale 又按改写后的盒子铺满——画出来的位置与模型不是同一个坐标系，
 * 表现就是"靠不到左上沿、能越过右下沿、剪裁与预览不匹配"（人 2026-11-06 三连回执）。
 * 夹取与取块本身是对的，`AvatarCropGestureTest` 45 组手势全过，坏的只有渲染那一侧。
 *
 * 遮罩与描边都画在取景框这一层里：洞的圆心就是框中心，四角压暗的仍是同一张图
 * （角属于取块，只是显示处会被圆容器裁掉——人裁的"强制正方形 + 遮罩只是预览"）。
 */
@Composable
private fun AvatarCropDialog(source: Bitmap, viewModel: SettingsViewModel) {
    val density = LocalDensity.current
    var viewportPx by remember { mutableFloatStateOf(0f) }
    var transform by remember(source) { mutableStateOf<AvatarCrop.Transform?>(null) }
    val bitmap = remember(source) { source.asImageBitmap() }

    AlertDialog(
        onDismissRequest = { viewModel.cancelAvatarCrop() },
        title = { Text(stringResource(R.string.settings_avatar_crop_title)) },
        text = {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp),
                contentAlignment = Alignment.Center
            ) {
                val side = min(maxWidth, maxHeight) * VIEWPORT_FRACTION
                val sidePx = with(density) { side.toPx() }
                viewportPx = sidePx
                val current = transform
                    ?: AvatarCrop.initial(source.width, source.height, sidePx).also { transform = it }
                val baseScale = sidePx / maxOf(source.width, source.height)
                val userZoom = current.scale / baseScale

                // 取景框：居中由布局摆位，内部坐标就是裁剪坐标，只此一层
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(side)
                        .clipToBounds()
                        .pointerInput(source, sidePx) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                // 读状态当前值：每颗事件都拿组合期捕获的旧值乘增量 zoom（≈1.00x），
                                // 结果捏合几乎不动、pan 也不累加
                                val t = transform ?: return@detectTransformGestures
                                val center = sidePx / 2f
                                val scaled = AvatarCrop.Transform(
                                    scale = t.scale * zoom,
                                    dx = center - (center - t.dx) * zoom + pan.x,
                                    dy = center - (center - t.dy) * zoom + pan.y,
                                )
                                transform = AvatarCrop.clamp(scaled, source.width, source.height, sidePx)
                            }
                        }
                ) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .size(
                                width = with(density) { (source.width * baseScale).toDp() },
                                height = with(density) { (source.height * baseScale).toDp() }
                            )
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(0f, 0f)
                                scaleX = userZoom
                                scaleY = userZoom
                                translationX = current.dx
                                translationY = current.dy
                            }
                    )

                    // 遮罩：洞 = 框的内切圆；洞外压暗的是同一张图的四个角
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val radius = size.minDimension / 2f
                        val hole = Offset(size.width / 2f, size.height / 2f)
                        clipPath(
                            Path().apply {
                                addOval(
                                    Rect(
                                        hole.x - radius, hole.y - radius,
                                        hole.x + radius, hole.y + radius
                                    )
                                )
                            },
                            clipOp = ClipOp.Difference
                        ) {
                            drawRect(Color.Black.copy(alpha = SCRIM_ALPHA))
                        }
                    }

                    // 取框描边：这一层的边界就是 squareInSource 的边界
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f))
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = viewportPx > 0f && transform != null,
                onClick = {
                    val t = transform ?: return@TextButton
                    viewModel.saveAvatarCrop(
                        AvatarCrop.squareInSource(t, source.width, source.height, viewportPx.roundToInt())
                    )
                }
            ) { Text(stringResource(R.string.settings_avatar_crop_use)) }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.cancelAvatarCrop() }) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** 取框占可用区的比例。 */
private const val VIEWPORT_FRACTION = 0.8f

/** 圆外遮罩的不透明度：压得住但不吞图——圆外仍认得出是什么。 */
private const val SCRIM_ALPHA = 0.55f
