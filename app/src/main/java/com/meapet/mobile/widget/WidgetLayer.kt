package com.meapet.mobile.widget

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 主界面内嵌小组件的渲染层。
 *
 * **坐标空间**：与 [com.meapet.mobile.live2d.PetPlacement] 同族——存屏幕比例，
 * 画的时候现乘。这层铺满整屏、自己不做布局协商，每个组件按 (x,y) 中心绝对定位；
 * 调位界面里的命中包围盒用同一份公式（中心 × 基础尺寸 × scale）现算，
 * 不向布局系统要坐标——那会成为第二个真值。
 *
 * **层级**：调用方把它放在白区层**之前**（z 序在下），档2 的白区与渐变
 * 自然盖住组件——「与 Live2D 同处理」（人 2026-11-08 裁）在渲染侧就是这一句话。
 */
@Composable
fun WidgetLayer(
    placements: List<WidgetPlacement>,
    firstChatDate: Long,
    modifier: Modifier = Modifier,
    showFrames: Boolean = false,
    heldId: String? = null,
    regionLabel: String? = null,
    weather: com.meapet.mobile.weather.WeatherSnapshot? = null,
) {
    if (placements.isEmpty()) return
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenW = constraints.maxWidth.toFloat()
        val screenH = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        for (p in placements) {
            val entry = WidgetCatalog.byId(p.id) ?: continue
            val baseW = with(density) { entry.baseWidthDp.dp.roundToPx() }
            val baseH = with(density) { entry.baseHeightDp.dp.roundToPx() }
            val cx = (p.x * screenW).toInt()
            val cy = (p.y * screenH).toInt()
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(cx - baseW / 2, cy - baseH / 2) }
                    .size(width = entry.baseWidthDp.dp, height = entry.baseHeightDp.dp)
                    .graphicsLayer {
                        scaleX = p.scale
                        scaleY = p.scale
                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                    }
            ) {
                WidgetContent(
                    p.id,
                    firstChatDate,
                    held = showFrames && heldId == p.id,
                    regionLabel = regionLabel,
                    weather = weather,
                )
            }
        }
    }
}

/** 组件形态唯一真值：画布与抽屉共用（人 2026-11-08 裁：抽屉里原形态展示，全程形态不变）。 */
@Composable
fun WidgetContent(
    id: String,
    firstChatDate: Long,
    held: Boolean,
    regionLabel: String? = null,
    weather: com.meapet.mobile.weather.WeatherSnapshot? = null,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
        tonalElevation = 1.dp,
        // 持有反馈=红虚线包围盒，与 Live2D 命中框同款（人 2026-11-08 裁：
        // 灰细框恒亮既像常驻 UI 又易被当成组件的一部分，废）。
        // 画在 graphicsLayer 之内：框随 scale 缩放，与 hitWidget 的包围盒同一形状。
        modifier = if (held) {
            Modifier.drawBehind {
                drawRect(
                    color = HeldOutlineColor,
                    style = Stroke(
                        width = 3.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 9.dp.toPx())),
                    ),
                )
            }
        } else {
            Modifier
        },
    ) {
        when (id) {
            WidgetCatalog.CLOCK -> ClockContent()
            WidgetCatalog.TOGETHER -> TogetherContent(firstChatDate)
            WidgetCatalog.LOCATION -> LocationContent(regionLabel)
            WidgetCatalog.WEATHER -> WeatherContent(weather)
        }
    }
}

/** 与 TapZoneOverlayView 命中框同色——"所见即命中"在组件上的延伸。 */
private val HeldOutlineColor = Color(0xCCFF3D00)

@Composable
private fun ClockContent() {
    Text(
        text = rememberMinuteText(),
        fontSize = 20.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxSize(),
    )
}

@Composable
private fun TogetherContent(firstChatDate: Long) {
    Text(
        // 未落首日=还没第一条真实对话：占位不谎称（口径见 WidgetModel）
        text = togetherDays(firstChatDate.takeIf { it > 0L }, System.currentTimeMillis())
            ?.let { "相处 $it 天" } ?: "相处 —",
        fontSize = 16.sp,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxSize(),
    )
}

/** 未设置地区只显示占位符——不乱猜个「北京」装样子（人 2026-11-08 裁：未设置=占位）。 */
@Composable
private fun LocationContent(regionLabel: String?) {
    Text(
        text = regionLabel?.takeIf { it.isNotBlank() } ?: "地点 —",
        fontSize = 16.sp,
        maxLines = 1,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxSize(),
    )
}

/** 天气：温度 + 现象一行；未设地区/没有读数占位，不拿别处天气装样子。 */
@Composable
private fun WeatherContent(snapshot: com.meapet.mobile.weather.WeatherSnapshot?) {
    val snapshot = snapshot?.takeIf { it.query.isNotBlank() }
    val stale = remember(snapshot) {
        snapshot == null || (snapshot.reading != null &&
            System.currentTimeMillis() - snapshot.fetchedAtMillis > WEATHER_STALE_MILLIS)
    }
    Text(
        text = when {
            snapshot == null -> "天气 —"
            stale -> "天气 …"
            else -> "${snapshot.reading!!.tempC}° ${snapshot.reading!!.condition}"
        },
        fontSize = 16.sp,
        maxLines = 1,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxSize(),
    )
}

private const val WEATHER_STALE_MILLIS = 30L * 60_000L

/**
 * 分钟一跳的 HH:mm。
 *
 * 睡到**下一个整分边界**再刷，而不是每秒轮询——时钟组件的显示精度就是分钟，
 * 多醒的每一次都是白耗电；+1ms 是防 `now % 60000 == 0` 时 delay(0) 空转。
 */
@Composable
private fun rememberMinuteText(): String {
    var text by remember { mutableStateOf(formatMinute()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L - System.currentTimeMillis() % 60_000L + 1)
            text = formatMinute()
        }
    }
    return text
}

private val minuteFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun formatMinute(): String =
    LocalTime.now(ZoneId.systemDefault()).format(minuteFormatter)
