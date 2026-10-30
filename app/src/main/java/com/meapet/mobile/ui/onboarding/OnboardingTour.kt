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
import androidx.compose.ui.platform.LocalUriHandler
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
/**
 * 引导阶段（与 [com.meapet.mobile.settings.SettingsKeys.ONBOARDING_STAGE] 同值域）。
 * 一段走完记一段，下一段等下次打开先问「要不要继续」。
 */
const val TOUR_STAGE_NOT_STARTED = 0
/** 段1：提供商·介绍。 */
const val TOUR_STAGE_PROVIDER_INTRO_DONE = 1
/** 段2：提供商·教设置 + 语音·介绍。 */
const val TOUR_STAGE_VOICE_INTRO_DONE = 2
/** 段3：语音·教设置 + 识屏·介绍（尚未实现）。 */
const val TOUR_STAGE_SCREEN_INTRO_DONE = 3
/** 全走完，或用户主动跳过/拒绝——不再打扰。 */
const val TOUR_STAGE_ALL_DONE = 4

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
    /** 高亮右上角菜单按钮：让用户自己点开（不代跳设置）。 */
    MENU_BUTTON,
    /** 高亮菜单里的「设置」：让用户自己点。 */
    MENU_SETTINGS,
    /** 高亮设置根页的「提供商」：让用户自己点进去。 */
    SETTINGS_PROVIDER,
    /** 提供商页：API Key。 */
    PROVIDER_KEY,
    /** 提供商页：API 地址。 */
    PROVIDER_URL,
    /** 提供商页：模型名。 */
    PROVIDER_MODEL,
    /** 段2：让用户自己点左上角返回，退出提供商页。 */
    BACK_TO_ROOT,
    /** 段2：高亮设置根页的「语音」，让用户自己点进去。 */
    SETTINGS_VOICE,
    /** 语音页：模型卡（获取语音模型）。 */
    VOICE_MODEL,
    /** 语音页：主界面/悬浮窗两个朗读开关。 */
    VOICE_SWITCH,
    /** 语音页：语速滑杆。 */
    VOICE_SPEED,
    /** 段末提示：引导还没结束（下一步该干什么 + QQ 群）。 */
    STAGE_END,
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

    /** 走完这一段该把阶段记成几（段末卡文案与落盘值都取它）。 */
    var endStage by mutableStateOf(TOUR_STAGE_PROVIDER_INTRO_DONE)
        private set

    private val targets = mutableStateMapOf<TourStep, Rect>()

    /** 由目标控件在 `onGloballyPositioned` 里登记；未激活时不记，省开销。 */
    fun register(at: TourStep, rect: Rect) {
        if (!active) return
        if (targets[at] != rect) targets[at] = rect
    }

    fun targetFor(at: TourStep): Rect? = when (at) {
        TourStep.WAIT_ERROR -> targets[TourStep.SEND]
        // 菜单弹窗在独立窗口里，坐标换算不可靠；这一步沿用菜单按钮的位置，
        // 推进靠"用户真的点了设置"，不靠弹窗里的坐标。
        TourStep.MENU_SETTINGS -> targets[TourStep.MENU_BUTTON]
        else -> targets[at]
    }

    fun start() {
        targets.clear()
        step = TourStep.INPUT
        resumed = false
        endStage = TOUR_STAGE_PROVIDER_INTRO_DONE
        active = true
    }

    /** 从指定一步续播（如"继续引导"直接进提供商页）——用续播那套文案。 */
    fun startAt(at: TourStep, endStage: Int) {
        targets.clear()
        step = at
        resumed = true
        this.endStage = endStage
        active = true
    }

    /**
     * 进入下一步。**前段本身是完整的**（输入框→发送→报错→提供商页三步，用原文案），
     * 走完才算前段结束；后段要等下一次打开、先问「要不要继续」，再用另一套文案重讲这三栏，
     * 讲完顺带把语音这一节介绍一遍。
     */
    fun advance() {
        step = when (step) {
            TourStep.INPUT -> TourStep.SEND
            TourStep.SEND -> TourStep.WAIT_ERROR
            TourStep.WAIT_ERROR -> TourStep.ERROR
            TourStep.ERROR -> TourStep.MENU_BUTTON
            TourStep.MENU_BUTTON -> TourStep.MENU_SETTINGS
            TourStep.MENU_SETTINGS -> TourStep.SETTINGS_PROVIDER
            TourStep.SETTINGS_PROVIDER -> TourStep.PROVIDER_KEY
            TourStep.PROVIDER_KEY -> TourStep.PROVIDER_URL
            TourStep.PROVIDER_URL -> TourStep.PROVIDER_MODEL
            // 续播那一次讲完三栏还不算完，接着退出去看语音；首次那一段到这儿就收尾
            TourStep.PROVIDER_MODEL ->
                if (resumed) TourStep.BACK_TO_ROOT else TourStep.STAGE_END
            TourStep.BACK_TO_ROOT -> TourStep.SETTINGS_VOICE
            TourStep.SETTINGS_VOICE -> TourStep.VOICE_MODEL
            TourStep.VOICE_MODEL -> TourStep.VOICE_SWITCH
            TourStep.VOICE_SWITCH -> TourStep.VOICE_SPEED
            TourStep.VOICE_SPEED -> TourStep.STAGE_END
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
        resumed = false
        endStage = TOUR_STAGE_PROVIDER_INTRO_DONE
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
                    "接着把它配好吗？还剩提供商怎么填，顺带看一眼语音。",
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

/**
 * 一段走完时的收尾卡：说明**引导还没结束**、下一步该做什么，并给出交流群入口
 * （链接取自关于页同一处 `AppInfo.qqGroupUrl`）。下一段做什么由 [stage] 决定。
 */
@Composable
fun StageEndCard(onDone: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text("这一段先到这儿", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    TourCopy.stageEndBody(OnboardingTour.endStage),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(com.meapet.mobile.core.AppInfo.qqGroupUrl) } },
                        modifier = Modifier.weight(1f)
                    ) { Text("加入交流群") }
                    TextButton(onClick = onDone, modifier = Modifier.weight(1f)) { Text("知道了") }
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
        TourStep.MENU_BUTTON -> "先点右上角这个菜单"
        TourStep.MENU_SETTINGS -> "点这里的「设置」"
        TourStep.SETTINGS_PROVIDER -> "再点「提供商」"
        TourStep.STAGE_END -> "这一段先到这儿"
        TourStep.PROVIDER_KEY -> "第一件事：API Key"
        TourStep.PROVIDER_URL -> "第二件事：API 地址"
        TourStep.PROVIDER_MODEL -> "第三件事：模型名"
        TourStep.BACK_TO_ROOT -> "填完点左上角返回"
        TourStep.SETTINGS_VOICE -> "点「语音」"
        TourStep.VOICE_MODEL -> "它说话靠这个模型"
        TourStep.VOICE_SWITCH -> "两处朗读，两个开关"
        TourStep.VOICE_SPEED -> "嫌它说太快就这儿调"
        else -> ""
    }

    fun body(step: TourStep): String = when (step) {
        TourStep.INPUT -> "在下面的输入框里打字，就是和桌宠说话。先随便输一句话。"
        TourStep.SEND -> "右边这个纸飞机按钮会把你的话发出去。点一下试试。"
        TourStep.WAIT_ERROR -> ""
        TourStep.ERROR -> "别担心——现在还没填 API Key，它当然连不上模型。报错里写清了原因，接下来去把它配好就行。"
        TourStep.MENU_BUTTON -> "设置都藏在这个菜单里。点一下打开它。"
        TourStep.MENU_SETTINGS -> "点「设置」，我们去填刚才缺的东西。"
        TourStep.SETTINGS_PROVIDER -> "点「提供商」——用哪个服务商、用哪个模型，都在里面。"
        TourStep.STAGE_END -> "这一段的引导先到这儿，还没结束：先去把 Key 拿到，下次打开始会接着教你怎么填。"
        TourStep.PROVIDER_KEY -> "Key 是服务商发给你的一串密钥，相当于通行证：决定「你被允许调用谁的服务」。"
        TourStep.PROVIDER_URL -> "地址指向提供服务的服务器（通常以 /v1 结尾）。同一个 Key 换个地址，就是换了一家公司。"
        TourStep.PROVIDER_MODEL -> "模型名决定「用这家公司的哪个模型」——地址、Key 都对，模型名写错一样失败。三者缺一不可。"
        TourStep.BACK_TO_ROOT -> "点左上角这个返回箭头，回到设置首页。"
        TourStep.SETTINGS_VOICE -> "点「语音」——桌宠开不开口、说多快，都在这一节。"
        TourStep.VOICE_MODEL -> "桌宠说话是在本机合成的，声音不出你的手机。要用语音得先把模型取回来：「下载模型」约 72MB，网络不方便就「从本地导入」那个 zip。"
        TourStep.VOICE_SWITCH -> "主界面朗读聊天页的回复，悬浮窗朗读桌宠气泡的回复——两个开关各管一处。模型还没装好时它们是灰的。"
        TourStep.VOICE_SPEED -> "这个滑杆从半速到双倍速，松手就生效。"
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

    /** 段末卡正文：这一段完了，下一段是什么。 */
    fun stageEndBody(stage: Int): String = when (stage) {
        TOUR_STAGE_PROVIDER_INTRO_DONE ->
            "引导还没结束：先去把 API Key 拿到，下次打开 App 会接着教你怎么填。" +
                "卡住了就来群里问，大家都在这儿。"
        TOUR_STAGE_VOICE_INTRO_DONE ->
            "引导还没结束：先把上面那个语音模型装好，下次打开 App 会接着教你怎么把它打开。" +
                "卡住了就来群里问，大家都在这儿。"
        else ->
            "引导还没结束，下次打开 App 会接着来。卡住了就来群里问，大家都在这儿。"
    }

    /** 需要用户亲手做的步骤（不画"下一步"，靠真实操作推进）。 */
    fun waitsForUserAction(step: TourStep): Boolean =
        step == TourStep.INPUT || step == TourStep.SEND || step == TourStep.WAIT_ERROR ||
            step == TourStep.MENU_BUTTON || step == TourStep.MENU_SETTINGS ||
            step == TourStep.SETTINGS_PROVIDER || step == TourStep.BACK_TO_ROOT ||
            step == TourStep.SETTINGS_VOICE

    /** 这一步之后就是段末卡——按钮文案该换成「知道了」。 */
    fun leadsToStageEnd(step: TourStep, resumed: Boolean): Boolean =
        step == TourStep.VOICE_SPEED || (step == TourStep.PROVIDER_MODEL && !resumed)

    /** 动手步右下角的等待提示：告诉用户「点它没用，得你真的点」。 */
    fun waitingHint(step: TourStep): String = when (step) {
        TourStep.INPUT -> "等你输入…"
        TourStep.SEND, TourStep.WAIT_ERROR -> "等你点发送…"
        TourStep.MENU_BUTTON -> "等你点菜单…"
        TourStep.MENU_SETTINGS -> "等你点「设置」…"
        TourStep.SETTINGS_PROVIDER -> "等你点进「提供商」…"
        TourStep.BACK_TO_ROOT -> "等你点左上角返回…"
        TourStep.SETTINGS_VOICE -> "等你点进「语音」…"
        else -> "等你操作…"
    }

    /** 段1 与段2 的步骤数不同，编号要按这一次走的那条链算。 */
    fun stepIndex(step: TourStep, resumed: Boolean): Int = if (resumed) when (step) {
        TourStep.PROVIDER_KEY -> 1
        TourStep.PROVIDER_URL -> 2
        TourStep.PROVIDER_MODEL -> 3
        TourStep.BACK_TO_ROOT, TourStep.SETTINGS_VOICE -> 4
        TourStep.VOICE_MODEL -> 5
        TourStep.VOICE_SWITCH -> 6
        TourStep.VOICE_SPEED, TourStep.STAGE_END -> 7
        else -> 1
    } else when (step) {
        TourStep.INPUT, TourStep.SEND, TourStep.WAIT_ERROR -> 1
        TourStep.ERROR -> 2
        TourStep.MENU_BUTTON, TourStep.MENU_SETTINGS, TourStep.SETTINGS_PROVIDER -> 3
        TourStep.PROVIDER_KEY -> 4
        TourStep.PROVIDER_URL -> 5
        TourStep.PROVIDER_MODEL, TourStep.STAGE_END -> 6
        else -> 1
    }

    fun stepTotal(resumed: Boolean): Int = if (resumed) RESUME_STEP_TOTAL else STEP_TOTAL

    /** 首次那一段（段1）。 */
    const val STEP_TOTAL = 6

    /** 续播那一段（段2：三栏 → 退提供商 → 语音三眼）。 */
    const val RESUME_STEP_TOTAL = 7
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

        // 目标控件还没登记坐标（页面还在组合）→ 这一帧什么都不画，等它就位
        if (hole != null) Surface(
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
                    text = "第 ${TourCopy.stepIndex(step, OnboardingTour.resumed)}/${TourCopy.stepTotal(OnboardingTour.resumed)} 步 · ${TourCopy.title(step)}",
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
                            Text(if (TourCopy.leadsToStageEnd(step, OnboardingTour.resumed)) "知道了" else "下一步")
                        }
                    } else {
                        Text(
                            text = TourCopy.waitingHint(step),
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
