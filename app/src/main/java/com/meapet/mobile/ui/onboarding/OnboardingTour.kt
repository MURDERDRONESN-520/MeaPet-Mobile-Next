package com.meapet.mobile.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 首次使用引导的**步骤**。一条连续走完，不拆成多个弹窗。
 *
 * 顺序（用户 2026-10-29 定的第一段）：输入框 → 发送键 → 真实报错 → 提供商页三个字段。
 * 每步做三件事：把目标控件从遮罩里「抠」出来、给一句说明、需要动手的步骤**真的让用户动手**。
 */
/** 引导内容版本：改了步骤就 +1，老用户会重看一遍。 */
const val ONBOARDING_TOUR_VERSION = 1

enum class TourStep {
    NONE,
    /** 高亮输入框：这是你说话的地方。 */
    INPUT,
    /** 高亮发送键：点它发出去。 */
    SEND,
    /** 等真实报错出现（沿用发送键的高亮，不另画）。 */
    WAIT_ERROR,
    /** 高亮错误气泡：解释为什么错。 */
    ERROR,
    /** 提供商页：API Key。 */
    PROVIDER_KEY,
    /** 提供商页：API 地址。 */
    PROVIDER_URL,
    /** 提供商页：模型名。 */
    PROVIDER_MODEL,
    DONE,
}

/**
 * 引导的全局状态：步骤 + 各步骤目标控件的屏幕坐标（由各界面自己在布局时登记）。
 *
 * 坐标一律用 **root 坐标**（`boundsInRoot()`），遮罩也铺在 root 上，两边同一坐标系，
 * 不依赖 density/字体缩放的手工换算。
 */
object OnboardingTour {

    var active by mutableStateOf(false)
        private set

    var step by mutableStateOf(TourStep.NONE)
        private set

    /** 这次是不是「继续上次的引导」——决定用哪一套文案（两套不混合显示）。 */
    var resumed by mutableStateOf(false)
        private set

    private val targets = mutableStateMapOf<TourStep, Rect>()

    /** 由目标控件在 `onGloballyPositioned` 里登记；未激活时不记，省开销。 */
    fun register(at: TourStep, rect: Rect) {
        if (!active) return
        if (targets[at] != rect) targets[at] = rect
    }

    fun targetFor(at: TourStep): Rect? = when (at) {
        TourStep.WAIT_ERROR -> targets[TourStep.SEND]
        else -> targets[at]
    }

    fun start() {
        targets.clear()
        step = TourStep.INPUT
        resumed = false
        active = true
    }

    /** 从指定一步续播（如"继续引导"直接进提供商页）——用续播那套文案。 */
    fun startAt(at: TourStep) {
        targets.clear()
        step = at
        resumed = true
        active = true
    }

    /** 进入下一步；走到尽头即结束。 */
    fun advance() {
        step = when (step) {
            TourStep.INPUT -> TourStep.SEND
            TourStep.SEND -> TourStep.WAIT_ERROR
            TourStep.WAIT_ERROR -> TourStep.ERROR
            TourStep.ERROR -> TourStep.PROVIDER_KEY
            TourStep.PROVIDER_KEY -> TourStep.PROVIDER_URL
            TourStep.PROVIDER_URL -> TourStep.PROVIDER_MODEL
            else -> TourStep.DONE
        }
        if (step == TourStep.DONE) stop()
    }

    /** 报错出现了才从「等报错」进入解释步。 */
    fun onErrorShown() {
        if (active && step == TourStep.WAIT_ERROR) step = TourStep.ERROR
    }

    fun stop() {
        active = false
        step = TourStep.NONE
        resumed = false
        targets.clear()
    }

    /** 仅供测试/重放。 */
    fun resetForTest() {
        active = false
        step = TourStep.NONE
        targets.clear()
    }
}

/**
 * 「继续上次的引导」询问——**全屏压暗、不抠任何洞**，只问一句要不要接着走。
 *
 * 触发点由调用方给（用户口径：第二次打开 App 时问一次），这里只管画和回传选择。
 * 选「继续」→ 直接续播到提供商页；选「不用了」→ 记为已完成，不再打扰。
 */
@Composable
fun TourResumePrompt(
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .pointerInput(Unit) { detectTapGestures { } } // 遮罩吞掉点按，避免误触底层
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text("上次的引导还没走完", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "接着把它配好吗？只剩提供商页那三步。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("不用了") }
                    TextButton(onClick = onContinue, modifier = Modifier.weight(1f)) { Text("继续引导") }
                }
            }
        }
    }
}

/** 每一步的文案。集中在这里，改文案不用动布局。 */
object TourCopy {
    fun title(step: TourStep): String = when (step) {
        TourStep.INPUT -> "这是说话的地方"
        TourStep.SEND -> "说完点这里发出去"
        TourStep.WAIT_ERROR -> "随便说一句，然后点发送"
        TourStep.ERROR -> "它报错了，这很正常"
        TourStep.PROVIDER_KEY -> "第一件事：API Key"
        TourStep.PROVIDER_URL -> "第二件事：API 地址"
        TourStep.PROVIDER_MODEL -> "第三件事：模型名"
        else -> ""
    }

    fun body(step: TourStep): String = when (step) {
        TourStep.INPUT -> "在下面的输入框里打字，就是和桌宠说话。先随便输一句话。"
        TourStep.SEND -> "右边这个纸飞机按钮会把你的话发出去。点一下试试。"
        TourStep.WAIT_ERROR -> ""
        TourStep.ERROR -> "别担心——现在还没填 API Key，它当然连不上模型。报错里写清了原因，接下来去把它配好就行。"
        TourStep.PROVIDER_KEY -> "Key 是服务商发给你的一串密钥，相当于通行证：决定「你被允许调用谁的服务」。"
        TourStep.PROVIDER_URL -> "地址指向提供服务的服务器（通常以 /v1 结尾）。同一个 Key 换个地址，就是换了一家公司。"
        TourStep.PROVIDER_MODEL -> "模型名决定「用这家公司的哪个模型」——地址、Key 都对，模型名写错一样失败。三者缺一不可。"
        else -> ""
    }

    /**
     * **续播**那一次的文案——与首次引导是两套不同的内容（用户明确要求"不融、不在一屏里显示"）：
     * 首次讲概念，续播直接讲「这一栏该填什么」。
     */
    fun resumeBody(step: TourStep): String = when (step) {
        TourStep.PROVIDER_KEY -> "把以 sk- 或 nvapi- 开头的 Key 填进这一栏。"
        TourStep.PROVIDER_URL -> "如果你用的是 DeepSeek，这一栏不需要改。"
        TourStep.PROVIDER_MODEL -> "DeepSeek 填 flash；英伟达（NVIDIA）推荐 nvidia/nemotron-3.5-super-vl-120b-a12b。"
        else -> body(step)
    }

    /** 需要用户亲手做的步骤（不画"下一步"，靠真实操作推进）。 */
    fun waitsForUserAction(step: TourStep): Boolean =
        step == TourStep.INPUT || step == TourStep.SEND || step == TourStep.WAIT_ERROR

    fun stepIndex(step: TourStep): Int = when (step) {
        TourStep.INPUT, TourStep.SEND, TourStep.WAIT_ERROR, TourStep.ERROR -> 1
        TourStep.PROVIDER_KEY -> 2
        TourStep.PROVIDER_URL -> 3
        TourStep.PROVIDER_MODEL -> 4
        else -> 1
    }

    const val STEP_TOTAL = 4
}

/**
 * 遮罩 + 圆角镂空 + 提示卡。
 *
 * 交互口径：
 * - **要动手的步骤**（输入/发送/等报错）不拦触摸：遮罩纯绘制，事件照常落到下面的控件上；
 * - **讲解步骤**吞掉点按并推进——既防误触，也给一个"点任意处继续"的出口。
 */
@Composable
fun OnboardingSpotlight(
    step: TourStep,
    onNext: () -> Unit,
    onSkip: () -> Unit,
) {
    val density = LocalDensity.current
    val holeRadius = with(density) { 16.dp.toPx() }
    val strokeWidth = with(density) { 2.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val letsUserAct = TourCopy.waitsForUserAction(step)
    val hole = OnboardingTour.targetFor(step)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (letsUserAct) Modifier
                else Modifier.pointerInput(step) { detectTapGestures { onNext() } }
            )
    ) {
        val screenHeightPx = with(density) { maxHeight.toPx() }
        val screenWidthPx = with(density) { maxWidth.toPx() }

        Canvas(Modifier.fillMaxSize()) {
            val rect = hole ?: return@Canvas
            val dim = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                addRoundRect(RoundRect(rect, CornerRadius(holeRadius)))
            }
            drawPath(dim, Color.Black.copy(alpha = 0.62f))
            drawRoundRect(
                color = accent,
                topLeft = rect.topLeft,
                size = rect.size,
                cornerRadius = CornerRadius(holeRadius),
                style = Stroke(width = strokeWidth),
            )
        }

        // 提示卡：卡片实际尺寸由它自己量出来（文案长短差异很大），再据此夹进屏幕——
        // 先按"最小值"占位测量，量到真实尺寸后重排，保证任何位置都不出屏。
        val gap = with(density) { 18.dp.toPx() }
        val edge = with(density) { 12.dp.toPx() }
        var cardSize by remember { mutableStateOf(IntSize.Zero) }
        // 卡片最宽只能到「屏幕宽 - 两侧边距」：这块屏幕本身可能就是 360dp，
        // 若仍按 360dp 上限，任何非零的 x 偏移都会把右缘顶出屏幕。
        val maxCardWidth = (maxWidth - 24.dp).coerceAtMost(360.dp)
        val cardW = if (cardSize.width > 0) cardSize.width.toFloat() else with(density) { maxCardWidth.toPx() }
        val cardH = if (cardSize.height > 0) cardSize.height.toFloat() else with(density) { 160.dp.toPx() }

        val below = (hole?.bottom ?: 0f) + gap
        val above = (hole?.top ?: 0f) - cardH - gap
        val y = when {
            hole == null -> (screenHeightPx - cardH) / 2f
            below + cardH <= screenHeightPx - edge -> below          // 下方放得下
            above >= edge -> above                                    // 否则放上方
            else -> (screenHeightPx - cardH - edge).coerceAtLeast(edge) // 都放不下就贴底
        }.coerceIn(edge, (screenHeightPx - cardH - edge).coerceAtLeast(edge))

        val x = ((hole?.left ?: edge)).coerceIn(
            edge,
            (screenWidthPx - cardW - edge).coerceAtLeast(edge),
        )

        Surface(
            modifier = Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .widthIn(max = maxCardWidth)
                .heightIn(max = (maxHeight - 24.dp).coerceAtLeast(120.dp))
                .onGloballyPositioned { cardSize = it.size },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                Text(
                    text = "第 ${TourCopy.stepIndex(step)}/${TourCopy.STEP_TOTAL} 步 · ${TourCopy.title(step)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                (if (OnboardingTour.resumed) TourCopy.resumeBody(step) else TourCopy.body(step))
                    .takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth()) {
                    TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterStart)) {
                        Text("跳过引导")
                    }
                    if (!letsUserAct) {
                        TextButton(onClick = onNext, modifier = Modifier.align(Alignment.CenterEnd)) {
                            Text(if (step == TourStep.PROVIDER_MODEL) "知道了" else "下一步")
                        }
                    } else {
                        Text(
                            text = when (step) {
                                TourStep.INPUT -> "等你输入…"
                                else -> "等你点发送…"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }
            }
        }
    }
}
