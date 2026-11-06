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
 * 遮罩是**压暗的同一张图**，不是盖在空处的一层黑：图整片铺开，再用 `ClipOp.Difference`
 * 只在圆外那圈画半透明黑。上一版图只画在圆内、圆外铺黑底，那层黑底下没有可压暗的东西，
 * 看起来就成了实心罩（人 2026-11-06 回执「预览用阴影不是半透明的」）。
 *
 * 几何全在 [AvatarCrop] 那组纯函数里（夹取范围、视口→源图的换算都能脱离 Android 单测），
 * 这里只做手势与绘制。视口边长要等测量才知道，所以存下来给确认按钮换算取块。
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

                // 图先整片铺开（按圆窗坐标算，再整体挪到圆窗在预览区里的位置）——
                // 上一版把图只画在圆里、圆外铺一层黑，结果那层黑罩在下面根本没有图可压暗，
                // 看着就是实心不透明的罩（人 2026-11-06 回执）。现在圆外是"被压暗的同一张图"。
                val circleLeft = (constraints.maxWidth - sidePx) / 2f
                val circleTop = (constraints.maxHeight - sidePx) / 2f

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .pointerInput(source) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                // 必须读**状态当前值**，不能读组合期捕获的 current：一次连续手势里
                                // 每颗事件都拿同一份旧值去乘增量 zoom（≈1.00x），乘出来的结果几乎不动，
                                // 表现就是"捏合没反应"；pan 同理不累加，拖着像橡皮筋。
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
                    // requiredSize 而不是 size：放大后图比预览区大是常态，size() 会被父容器的
                    // max 夹回去，于是画布变成"预览区那么大"而 contentScale 仍按 FillBounds 铺满
                    // ——宽高被夹的比例不同，图就拉伸/挤压了（人 2026-11-06 回执）。
                    // requiredSize 无视父约束，超出的部分由外层 clipToBounds 收掉。
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    (current.dx + circleLeft).roundToInt(),
                                    (current.dy + circleTop).roundToInt()
                                )
                            }
                            .requiredSize(
                                width = with(density) { (source.width * current.scale).toDp() },
                                height = with(density) { (source.height * current.scale).toDp() }
                            )
                    )

                    // 遮罩：半透明黑，用 Difference 剪掉圆窗那一块——圆内亮、圆外暗，
                    // 而圆外那块本来就是同一张图，只是被压暗，不是空的
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val radius = sidePx / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        clipPath(
                            Path().apply {
                                addOval(
                                    Rect(
                                        center.x - radius, center.y - radius,
                                        center.x + radius, center.y + radius
                                    )
                                )
                            },
                            clipOp = ClipOp.Difference
                        ) {
                            drawRect(Color.Black.copy(alpha = SCRIM_ALPHA))
                        }
                    }

                    // 取框描边：**正方形**（= 圆的外切方）且必须显式居中。
                    // 上一版两处都错：形状给了 CircleShape（border 不传 shape 默认就是矩形，那格本该是方），
                    // 又没给 align——内层 Box 默认 TopStart，描边就落在左上角，与正中的亮圆对不上，
                    // 看着像"剪裁与预览不匹配"（人 2026-11-06 回执：红圈与非遮罩部分错位）。
                    // 外层 BoxWithConstraints 的 contentAlignment 只管它自己的孩子，不管孙辈。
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
