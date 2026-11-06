package com.meapet.mobile.ui.screen.settings

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.meapet.mobile.avatar.AvatarCrop
import com.meapet.mobile.avatar.AvatarSpec
import com.meapet.mobile.ui.component.rememberAvatarBitmap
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
internal fun AvatarSection(state: SettingsUiState, viewModel: SettingsViewModel) {
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        // ViewModel 自己起协程（解码在 IO），这里不再套一层 launch
        uri?.let { target -> viewModel.pickAvatarImage(target) }
    }

    val spec = AvatarSpec.decode(state.avatar)
    val isImage = spec is AvatarSpec.Image

    SectionTitle("助手头像")
    Row(verticalAlignment = Alignment.CenterVertically) {
        AvatarPreview(spec = spec, size = 56.dp)
        Spacer(modifier = Modifier.size(16.dp))
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = !isImage, onClick = { viewModel.useTextAvatar() })
                Text("文本", style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.size(8.dp))
                RadioButton(
                    selected = isImage,
                    // 选「图片」必须先有一张图：没有图就没有可裁的东西，直接开选图器
                    onClick = { pickImage.launch(arrayOf("image/*")) }
                )
                Text("图片", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    Spacer(modifier = Modifier.height(8.dp))
    if (isImage) {
        OutlinedButton(onClick = { pickImage.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("换一张图")
        }
    } else {
        val letter = (spec as? AvatarSpec.Letter)?.text.orEmpty()
        TextField(
            value = letter,
            onValueChange = { viewModel.updateAvatarLetter(it) },
            label = { Text("头像文字（只留 1 个字）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "留空就是出厂的 M。汉字、字母、emoji 都各算一个字。",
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
                contentDescription = "头像预览",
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
 * 裁剪界面：**固定正方形取框 + 圆形遮罩预览**，用户动的是图（拖动 + 捏合缩放），不是框。
 *
 * 为什么锁框不锁图：这样「强制正方形」由视口保证，用户不可能拉出一个非方的结果；而圆外的角
 * 在实际显示处本来就被圆容器裁掉，所以遮罩只是把最终效果提前给你看——预览所见即最终所见
 * （人 2026-11-06 的原话）。
 *
 * **只允许一层坐标系**：圆窗自己那层。图、遮罩的洞、取框、`squareInSource` 全按它算。
 * 前两版把图按"整片预览区"摆位（自己算 circleLeft/circleTop）、取块按"圆窗"算，两处各算一次中心，
 * 任何一次重组或尺寸不一致都会让它们悄悄错开——就是人回执的"剪裁与预览不匹配、红圈与遮罩错位"。
 * 现在圆窗与洞都由 `align(Alignment.Center)` 交给布局摆位，同一个中心点不再算两遍。
 *
 * 遮罩压暗的是**同一张图**而不是空处：图整片画在圆窗里，圆窗外的部分由这层半透明黑盖暗，
 * 所以四个角"看得见但不属于最终圆"，与取块（外切方）说的是同一件事。
 */
@Composable
private fun AvatarCropDialog(source: Bitmap, viewModel: SettingsViewModel) {
    val density = LocalDensity.current
    var viewportPx by remember { mutableFloatStateOf(0f) }
    var transform by remember(source) { mutableStateOf<AvatarCrop.Transform?>(null) }
    val bitmap = remember(source) { source.asImageBitmap() }

    AlertDialog(
        onDismissRequest = { viewModel.cancelAvatarCrop() },
        title = { Text("裁成正方形") },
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

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .pointerInput(source, sidePx) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                // 读**状态当前值**，不读组合期捕获的 current：一次连续手势里每颗事件
                                // 都拿同一份旧值乘增量 zoom（≈1.00x），结果捏合几乎不动、pan 不累加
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
                    // 圆窗：居中由布局给，内部坐标就是裁剪坐标
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(side)
                            .clipToBounds()
                    ) {
                        // requiredSize 而不是 size：放大后图比圆窗大是常态，size() 会被父 max 夹回去，
                        // 画布退化成"圆窗那么大"而 FillBounds 仍铺满，两轴被夹的比例不同就拉伸
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .offset { IntOffset(current.dx.roundToInt(), current.dy.roundToInt()) }
                                .requiredSize(
                                    width = with(density) { (source.width * current.scale).toDp() },
                                    height = with(density) { (source.height * current.scale).toDp() }
                                )
                        )
                    }

                    // 遮罩：洞的圆心 = 预览区中心 = 圆窗中心（同一个点由 align(Center) 保证，不再算两遍）
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val radius = sidePx / 2f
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

                    // 取框描边：外切正方形，同样 align(Center)——它标的就是 squareInSource 那一块
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(side)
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
            ) { Text("使用这张") }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.cancelAvatarCrop() }) { Text("取消") }
        },
    )
}

/** 取框占可用区的比例。 */
private const val VIEWPORT_FRACTION = 0.8f

/** 圆外遮罩的不透明度：压得住但不吞图——圆外仍认得出是什么。 */
private const val SCRIM_ALPHA = 0.55f
