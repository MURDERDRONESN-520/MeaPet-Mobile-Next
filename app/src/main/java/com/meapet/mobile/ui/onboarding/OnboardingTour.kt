package com.meapet.mobile.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 引导阶段（与 [com.meapet.mobile.settings.SettingsKeys.ONBOARDING_STAGE] 同值域）。
 * 一段走完记一段，下一段等下次打开先问「要不要继续」。
 */
const val TOUR_STAGE_NOT_STARTED = 0
/** 段1：提供商·介绍。 */
const val TOUR_STAGE_PROVIDER_INTRO_DONE = 1
/** 段2：提供商·教设置 + 语音·介绍。 */
const val TOUR_STAGE_VOICE_INTRO_DONE = 2
/** 段3：语音·教设置 + 识屏·介绍。 */
const val TOUR_STAGE_SCREEN_INTRO_DONE = 3
/** 段4：识屏·教设置 + 对话/外观/数据与备份·介绍。 */
const val TOUR_STAGE_DATA_INTRO_DONE = 4
/** 段5：聊天页三点菜单那几项（compact、位置大小、查看记忆、清除对话、悬浮窗）——全走完。 */
const val TOUR_STAGE_ALL_DONE = 5

/**
 * 引导里的**一步**，同时也就是**要抠出来的那个控件的登记名**：
 * 各界面在自己那步的控件上调 [OnboardingTour.register] 报坐标，遮罩按当前步取坐标。
 *
 * 同一步在不同段里含义不同（[TourCopy.body] 按阶段给不同文案）：
 * 介绍段讲"这一节是什么"，教设置段讲"这一栏该怎么办"。
 */
enum class TourStep {
    NONE,
    /** 聊天页：输入框。 */
    INPUT,
    /** 聊天页：发送键。 */
    SEND,
    /** 等真实报错出现（沿用发送键的高亮，不另画）。 */
    WAIT_ERROR,
    /** 高亮错误气泡：解释为什么错。 */
    ERROR,
    /** 聊天页右上角菜单按钮。 */
    MENU_BUTTON,
    /** 菜单里的「设置」。 */
    MENU_SETTINGS,
    /** 段5：菜单里的「位置大小」——调桌宠的位置与大小。 */
    MENU_PLACEMENT,
    /** 段5：菜单里的「compact」——把旧对话压成前情摘要（等价于输入框里打 /compact）。 */
    MENU_COMPACT,
    /** 段5：菜单里剩下几样（查看记忆、清除对话、悬浮窗）。 */
    MENU_OTHERS,

    /** 设置根页：提供商入口。 */
    SETTINGS_PROVIDER,
    /** 设置根页：语音入口。 */
    SETTINGS_VOICE,
    /** 设置根页：识屏入口。 */
    SETTINGS_SCREEN,
    /** 设置根页：对话入口。 */
    SETTINGS_CHAT,
    /** 设置根页：外观入口。 */
    SETTINGS_APPEARANCE,
    /** 设置根页：数据与备份入口。 */
    SETTINGS_DATA,
    /** 子页顶栏左上角的返回箭头（回设置根页）。 */
    BACK_TO_ROOT,

    /** 提供商页：API Key。 */
    PROVIDER_KEY,
    /** 提供商页：API 地址。 */
    PROVIDER_URL,
    /** 提供商页：模型名。 */
    PROVIDER_MODEL,

    /** 语音页：模型卡。 */
    VOICE_MODEL,
    /** 语音页：主界面/悬浮窗两个开关（介绍时一起框）。 */
    VOICE_SWITCH,
    /** 语音页：主界面语音那一行。 */
    VOICE_MAIN_SWITCH,
    /** 语音页：悬浮窗语音那一行。 */
    VOICE_OVERLAY_SWITCH,
    /** 语音页：语速滑杆。 */
    VOICE_SPEED,
    /** 语音页：单击取诗 + 检索线两张卡。 */
    VOICE_POETRY,

    /** 识屏页：总开关。 */
    SCREEN_MASTER,
    /** 识屏页：无障碍服务状态卡。 */
    SCREEN_SERVICE,
    /** 识屏页：OCR 模型卡 + 图像通道开关。 */
    SCREEN_OCR,
    /** 识屏页：启用识图（云端整屏直发）。 */
    SCREEN_CLOUD,
    /** 识屏页：周期自动档开关。 */
    SCREEN_AUTO,
    /** 识屏页：黑名单入口。 */
    SCREEN_BLACKLIST,

    /** 对话页：System Prompt 卡。 */
    CHAT_PROMPT,
    /** 对话页：记忆卡。 */
    CHAT_MEMORY,
    /** 外观页：AppearanceSection 卡。 */
    APPEARANCE_MAIN,
    /** 外观页：形象卡（内置/导入、画质档、位置大小入口）。 */
    APPEARANCE_PETFORM,
    /** 数据与备份页：常驻加密卡。 */
    DATA_SECURITY,
    /** 数据与备份页：导出/导入卡。 */
    DATA_BACKUP,

    /** 段末卡：这一段到此，下一段下次打开再问。 */
    STAGE_END,
    DONE,
}

/** 这一步怎么交互。 */
enum class TourMode {
    /** 要用户亲手做（打字/点跳转）：触摸穿透，**不给**「下一步」。 */
    ACTION,
    /** 边讲边可以动手：触摸穿透，给「下一步」当出口。 */
    SOFT,
    /** 纯讲解：吞掉点按，点任意处或「下一步」继续。 */
    TEACH,
}

/**
 * 引导的全局状态：走的是哪一段、走到第几步、各步目标控件的屏幕坐标。
 *
 * 坐标一律用 **root 坐标**（`boundsInRoot()`），遮罩也铺在 root 上，两边同一坐标系，
 * 不依赖 density/字体缩放的手工换算。
 */
object OnboardingTour {

    var active by mutableStateOf(false)
        private set

    var step by mutableStateOf(TourStep.NONE)
        private set

    /** 当前这一段走完该把阶段记成几（段末卡文案与落盘值都取它）。 */
    var endStage by mutableStateOf(TOUR_STAGE_PROVIDER_INTRO_DONE)
        private set

    /** 本段步骤总数与当前是第几步（给"第 n/N 步"用）。 */
    var stepTotal by mutableStateOf(0)
        private set

    var stepIndex by mutableStateOf(0)
        private set

    // ── 页面现值快照：文案要按"是否已就位"换话（模型没装好就不能说"下面两档能动了"）──
    /** 语音模型已就绪。 */
    var ttsModelReady by mutableStateOf(false)
        private set

    /** 识屏总开关已打开。 */
    var screenMasterOn by mutableStateOf(false)
        private set

    /** 无障碍（前台检测）服务已启用。 */
    var screenServiceOn by mutableStateOf(false)
        private set

    /** 由设置页把这三项现值喂进来（只在引导激活时才有意义）。 */
    fun reportReadiness(ttsReady: Boolean, screenOn: Boolean, serviceOn: Boolean) {
        if (!active) return
        if (ttsModelReady != ttsReady) ttsModelReady = ttsReady
        if (screenMasterOn != screenOn) screenMasterOn = screenOn
        if (screenServiceOn != serviceOn) screenServiceOn = serviceOn
    }

    private val targets = mutableStateMapOf<TourStep, Rect>()

    /**
     * 每段一条**有序链**（重复的步也照实列，例如段4 里三次「返回根页」）。
     * 推进 = 沿链走一格，不再手写 when 映射，避免加一步要改三处。
     */
    private fun chainFor(stage: Int): List<TourStep> = when (stage) {
        TOUR_STAGE_PROVIDER_INTRO_DONE -> listOf(
            TourStep.INPUT, TourStep.SEND, TourStep.WAIT_ERROR, TourStep.ERROR,
            TourStep.MENU_BUTTON, TourStep.MENU_SETTINGS,
            TourStep.SETTINGS_PROVIDER, TourStep.PROVIDER_KEY, TourStep.PROVIDER_URL, TourStep.PROVIDER_MODEL,
            TourStep.STAGE_END,
        )
        TOUR_STAGE_VOICE_INTRO_DONE -> listOf(
            TourStep.PROVIDER_KEY, TourStep.PROVIDER_URL, TourStep.PROVIDER_MODEL,
            TourStep.BACK_TO_ROOT, TourStep.SETTINGS_VOICE,
            TourStep.VOICE_MODEL, TourStep.VOICE_SWITCH, TourStep.VOICE_SPEED,
            // 取诗与关键词没有自己的设置页，就跟着语音页一起讲（用户 2026-11-05 定的规则）。
            // 先前把它追加在段4 尾巴，等于同一页进两次、同一类事讲两遍——用户报的"重叠"就是这个。
            TourStep.VOICE_POETRY,
            TourStep.STAGE_END,
        )
        TOUR_STAGE_SCREEN_INTRO_DONE -> listOf(
            TourStep.VOICE_MODEL, TourStep.VOICE_MAIN_SWITCH, TourStep.VOICE_OVERLAY_SWITCH, TourStep.VOICE_SPEED,
            TourStep.BACK_TO_ROOT, TourStep.SETTINGS_SCREEN,
            TourStep.SCREEN_MASTER, TourStep.SCREEN_SERVICE, TourStep.SCREEN_CLOUD, TourStep.SCREEN_BLACKLIST,
            TourStep.STAGE_END,
        )
        TOUR_STAGE_DATA_INTRO_DONE -> listOf(
            TourStep.SCREEN_MASTER, TourStep.SCREEN_SERVICE, TourStep.SCREEN_OCR,
            TourStep.SCREEN_CLOUD, TourStep.SCREEN_AUTO, TourStep.SCREEN_BLACKLIST,
            TourStep.BACK_TO_ROOT, TourStep.SETTINGS_CHAT, TourStep.CHAT_PROMPT, TourStep.CHAT_MEMORY,
            TourStep.BACK_TO_ROOT, TourStep.SETTINGS_APPEARANCE, TourStep.APPEARANCE_MAIN,
            // 形象卡就在外观页里，跟着那一页一起讲；不再单开一步重进外观
            TourStep.APPEARANCE_PETFORM,
            TourStep.BACK_TO_ROOT, TourStep.SETTINGS_DATA, TourStep.DATA_SECURITY, TourStep.DATA_BACKUP,
            TourStep.STAGE_END,
        )
        // 段5：聊天页的三点菜单。用户 2026-11-05 的理由——这几项不需要跳出应用，
        // 所以单独成一段放在 4 之后，而不是塞进段4 尾巴。
        // 菜单弹窗是独立窗口、坐标换算不可靠（沿用 MENU_SETTINGS 那手：指菜单按钮），
        // 讲解用 TEACH 吞点推进，不靠弹窗内的坐标。
        // 链首**不放 MENU_BUTTON**：菜单是 Popup（独立窗口），画在引导遮罩之上，
        // 一打开就把讲解卡整块盖住（用户 2026-11-05 报"段5 会被右上角三点菜单遮挡"）。
        // 这一段本来也不需要他动手——两步都是 TEACH，指着那个按钮讲清楚里面有什么就够。
        TOUR_STAGE_ALL_DONE -> listOf(
            TourStep.MENU_PLACEMENT, TourStep.MENU_COMPACT, TourStep.MENU_OTHERS,
            TourStep.STAGE_END,
        )
        else -> listOf(TourStep.STAGE_END)
    }

    private var chain: List<TourStep> = emptyList()
    private var cursor = 0

    /** 由目标控件在 `onGloballyPositioned` 里登记；未激活时不记，省开销。 */
    fun register(at: TourStep, rect: Rect) {
        if (!active) return
        if (targets[at] != rect) targets[at] = rect
    }

    fun targetFor(at: TourStep): Rect? = when (at) {
        // 菜单弹窗在独立窗口里，坐标换算不可靠；这一步沿用菜单按钮的位置，
        // 推进靠"用户真的点了设置"，不靠弹窗里的坐标。
        TourStep.MENU_SETTINGS, TourStep.MENU_PLACEMENT, TourStep.MENU_COMPACT, TourStep.MENU_OTHERS ->
            targets[TourStep.MENU_BUTTON]
        TourStep.WAIT_ERROR -> targets[TourStep.SEND]
        else -> targets[at]
    }

    /** 第一次打开：从头播段1。 */
    fun start() {
        begin(TOUR_STAGE_PROVIDER_INTRO_DONE)
    }

    /**
     * 续播某一段：从**那一段链首**起步。入口不外面传——外面给的步序与那条链对不上时，
     * 静默退回链首会把整段错位，而这一段本来就该从链首开始。
     */
    fun startAt(endStage: Int) {
        begin(endStage)
    }

    private fun begin(stage: Int) {
        targets.clear()
        // 现值快照每次起段都重读：设置页在引导激活的那一刻会把它喂进来
        ttsModelReady = false
        screenMasterOn = false
        screenServiceOn = false
        chain = chainFor(stage)
        endStage = stage
        cursor = 0
        stepTotal = chain.size
        stepIndex = 1
        step = chain.first()
        active = true
    }

    fun advance() {
        if (!active) return
        cursor++
        if (cursor >= chain.size) {
            step = TourStep.DONE
            stop()
            return
        }
        stepIndex = cursor + 1
        step = chain[cursor]
    }

    /**
     * 由"用户真的做了那件事"驱动推进：只有当前正好停在 [at] 这一步才走。
     * 教设置段靠它把开关一勾就过，不用点卡片。
     */
    fun advanceIfAt(at: TourStep) {
        if (active && step == at) advance()
    }

    /** 报错出现了才从「等报错」跳到「解释报错」——别的步骤一概不动。 */
    fun onErrorShown() {
        if (!active) return
        val wait = chain.indexOf(TourStep.WAIT_ERROR)
        val explain = chain.indexOf(TourStep.ERROR)
        if (wait < 0 || explain < 0 || cursor != wait) return
        cursor = explain
        stepIndex = cursor + 1
        step = TourStep.ERROR
    }

    /** 这一步之后就是段末卡——按钮文案该换成「知道了」。 */
    fun leadsToStageEnd(): Boolean = active && cursor == chain.size - 2

    fun stop() {
        active = false
        ttsModelReady = false
        screenMasterOn = false
        screenServiceOn = false
        step = TourStep.NONE
        chain = emptyList()
        cursor = 0
        stepIndex = 0
        stepTotal = 0
        targets.clear()
    }

    /** 仅供测试/重放。 */
    fun resetForTest() {
        stop()
        endStage = TOUR_STAGE_PROVIDER_INTRO_DONE
    }
}

/**
 * 「继续上次的引导」询问——**全屏压暗、不抠任何洞**，只问一句要不要接着走。
 *
 * 触发点由调用方给（用户口径：第二次打开 App 时问一次），这里只管画和回传选择。
 */
@Composable
fun TourResumePrompt(
    stage: Int,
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
                    TourCopy.resumePromptBody(stage),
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
 * （链接取自关于页同一处 `AppInfo.qqGroupUrl`）。下一段做什么由 [OnboardingTour.endStage] 决定。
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
                Text(
                    text = if (OnboardingTour.endStage == TOUR_STAGE_ALL_DONE) "引导走完了" else "这一段先到这儿",
                    style = MaterialTheme.typography.titleMedium
                )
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

/** 文案表：标题按步、正文按（步 × 段）。改文案不用动布局。 */
object TourCopy {
    fun title(step: TourStep, stage: Int): String = when (step) {
        TourStep.INPUT -> "这是说话的地方"
        TourStep.SEND -> "说完点这里发出去"
        TourStep.WAIT_ERROR -> "随便说一句，然后点发送"
        TourStep.ERROR -> "它报错了，这很正常"
        TourStep.MENU_BUTTON -> "先点右上角这个菜单"
        TourStep.MENU_SETTINGS -> "点这里的「设置」"
        TourStep.MENU_PLACEMENT -> "把它摆到不挡字的地方"
        TourStep.MENU_COMPACT -> "对话太长时压一次"
        TourStep.MENU_OTHERS -> "菜单里还有几样"
        TourStep.SETTINGS_PROVIDER -> "点「提供商」"
        TourStep.SETTINGS_VOICE -> "点「语音」"
        TourStep.SETTINGS_SCREEN -> "点「识屏」"
        TourStep.SETTINGS_CHAT -> "点「对话」"
        TourStep.SETTINGS_APPEARANCE -> "点「外观」"
        TourStep.SETTINGS_DATA -> "点「数据与备份」"
        TourStep.BACK_TO_ROOT -> "点左上角返回"
        TourStep.PROVIDER_KEY -> "API Key"
        TourStep.PROVIDER_URL -> "API 地址"
        TourStep.PROVIDER_MODEL -> "模型名"
        TourStep.VOICE_MODEL -> "它说话靠这个模型"
        TourStep.VOICE_SWITCH -> "两处朗读，两个开关"
        TourStep.VOICE_MAIN_SWITCH -> "让主界面出声"
        TourStep.VOICE_OVERLAY_SWITCH -> "让悬浮窗出声"
        TourStep.VOICE_SPEED -> "嫌它说太快就这儿调"
        TourStep.SCREEN_MASTER -> "识屏总开关"
        TourStep.SCREEN_SERVICE -> "凭什么知道你在哪个应用"
        TourStep.SCREEN_OCR -> "画面上的字"
        TourStep.SCREEN_CLOUD -> "把整屏交给模型看"
        TourStep.SCREEN_AUTO -> "启用周期看"
        TourStep.SCREEN_BLACKLIST -> "哪些应用绝对不许看"
        TourStep.CHAT_PROMPT -> "它怎么说话：System Prompt"
        TourStep.CHAT_MEMORY -> "它记得多少"
        TourStep.APPEARANCE_MAIN -> "它的样子"
        TourStep.APPEARANCE_PETFORM -> "换成你自己的形象"
        TourStep.VOICE_POETRY -> "轻触换一句话"
        TourStep.DATA_SECURITY -> "落在手机里的数据"
        TourStep.DATA_BACKUP -> "搬家与备份"
        TourStep.STAGE_END -> "这一段先到这儿"
        else -> ""
    }

    /** 正文按（步 × 段）取——同一步在介绍段与教设置段说的是两件事。 */
    fun body(step: TourStep, stage: Int): String = when (step) {
        // ── 段1 ──
        TourStep.INPUT -> "在下面的输入框里打字，就是和桌宠说话。先随便输一句话。"
        TourStep.SEND -> "右边这个纸飞机按钮会把你的话发出去。点一下试试。"
        TourStep.WAIT_ERROR -> ""
        TourStep.ERROR -> "别担心——现在还没填 API Key，它当然连不上模型。报错里写清了原因，接下来去把它配好就行。"
        TourStep.MENU_BUTTON -> "设置都藏在这个菜单里。点一下打开它。"
        TourStep.MENU_SETTINGS -> "点「设置」，我们去填刚才缺的东西。"
        TourStep.SETTINGS_PROVIDER -> "点「提供商」——用哪个服务商、用哪个模型，都在里面。"

        // ── 提供商三栏：段1 讲概念，段2 讲该填什么 ──
        TourStep.PROVIDER_KEY -> if (stage == TOUR_STAGE_PROVIDER_INTRO_DONE)
            "Key 是服务商发给你的一串密钥，相当于通行证：决定「你被允许调用谁的服务」。"
        else
            "把以 sk- 或 nvapi- 开头的 Key 填进这一栏。"
        TourStep.PROVIDER_URL -> if (stage == TOUR_STAGE_PROVIDER_INTRO_DONE)
            "地址指向提供服务的服务器（通常以 /v1 结尾）。同一个 Key 换个地址，就是换了一家公司。"
        else
            "如果你用的是 DeepSeek，这一栏不需要改。"
        TourStep.PROVIDER_MODEL -> if (stage == TOUR_STAGE_PROVIDER_INTRO_DONE)
            "模型名决定「用这家公司的哪个模型」——地址、Key 都对，模型名写错一样失败。三者缺一不可。"
        else
            "DeepSeek 填 flash；英伟达（NVIDIA）推荐 nvidia/nemotron-3.5-super-vl-120b-a12b。"

        // ── 设置根页各入口 ──
        TourStep.SETTINGS_VOICE -> "点「语音」——桌宠开不开口、说多快，都在这一节。"
        TourStep.SETTINGS_SCREEN -> "点「识屏」——它能不能看见你正在用的应用，在这一节。"
        TourStep.SETTINGS_CHAT -> "点「对话」——它的人设和记性在这里，看一眼就行。"
        TourStep.SETTINGS_APPEARANCE -> "点「外观」——主题、配色、背景壁纸在这里。"
        TourStep.SETTINGS_DATA -> "点「数据与备份」——最后这一节管你的数据怎么留在手机里、怎么搬走。"
        TourStep.BACK_TO_ROOT -> "点左上角这个返回箭头，回到设置首页。"

        // ── 语音：段2 介绍，段3 教设置 ──
        TourStep.VOICE_MODEL -> if (stage == TOUR_STAGE_VOICE_INTRO_DONE)
            "桌宠说话是在本机合成的，声音不出你的手机。要用语音得先把模型取回来：「下载模型」约 72MB，网络不方便就「从本地导入」那个 zip。"
        else if (OnboardingTour.ttsModelReady)
            "模型已经就位，下面两档现在能打开了。"
        else
            "模型还没装好——先点上面的「下载模型」或「从本地导入」。这一步先跳过，装好之后这两档才会亮。"
        TourStep.VOICE_SWITCH -> "主界面朗读聊天页的回复，悬浮窗朗读桌宠气泡的回复——两个开关各管一处。模型还没装好时它们是灰的。"
        TourStep.VOICE_MAIN_SWITCH -> "打开它，聊天页里的回复就会念出来。"
        TourStep.VOICE_OVERLAY_SWITCH -> "打开它，桌宠悬浮窗里的气泡也会念出来。两处可以只开一个。"
        TourStep.VOICE_SPEED -> if (stage == TOUR_STAGE_VOICE_INTRO_DONE)
            "这个滑杆从半速到双倍速，松手就生效。"
        else
            "默认 1.0x。听着太快就往左拖，松手就存下了。"

        // ── 识屏：段3 介绍，段4 教设置 ──
        TourStep.SCREEN_MASTER -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            "这一节管桌宠能不能看见你正在用的应用。默认关——关着的时候它一个字都不读；" +
                "一旦打开，除黑名单里的应用外，前台应用默认可读。"
        else if (OnboardingTour.screenMasterOn)
            "已经打开了，继续下一步。"
        else
            "把它打开。这一步只决定「允不允许读」，具体读哪个应用还得看下面的黑名单。"
        TourStep.SCREEN_SERVICE -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            "它得先知道「现在在哪个应用」，靠的是系统的无障碍服务。这里只报状态和跳转，**不代你开**——得你自己去系统设置里启用。"
        else if (OnboardingTour.screenServiceOn)
            "前台检测已启用，识屏能用。继续下一步。"
        else
            "点「去系统设置启用」，在里面找到「梅尔识屏 · 前台检测」打开，再回到这里——回来这段会自己接着走。" +
                "如果列表里没有这一项：不是从应用商店装的包在 Android 13 及以上默认被「受限设置」挡住，" +
                "先在无障碍页里允许本应用的受限设置（一般在右上角菜单，或长按应用名），开关才会出现。"
        TourStep.SCREEN_OCR -> "读屏有三层：① 只读窗口里的文字（不要模型）；② 文字读空时截屏、在本机识字（PP-OCR，约 15MB，**不上传**）；③ 整屏画面发送给你配置的 API。想用第②层，就在这一节里导入模型再打开「启用图像通道」。"
        TourStep.SCREEN_CLOUD -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            "这一格是**识图的伞开关**：拨开它，下面才会出现「云端识图」与「导入本地识图模型」两枝；" +
                "关掉它，画面既不发出去、也不在本机看。云端那一枝会把整屏画面发送到你配置的 API——" +
                "像素会离开设备，所以默认关着，开不开心都由你定。"
        else
            "打开它，再展开下面的「云端识图」，点「检测识图能力」——它会发一张小测试图问你的模型认不认得出，" +
                "认得出就自动勾上「聊天模型支持识图」。"
        TourStep.SCREEN_AUTO -> "这是个可选档：开着，它会每隔 x±随机秒自己看一眼屏幕并回应你。熄屏时直接跳过，读不到也不吵你。默认关——只有你让它看的时候它才看。"
        TourStep.SCREEN_BLACKLIST -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            "最后一道闸：黑名单。进这里把不想让它看的应用关掉，那些应用里它一个字都不读——任何触发路径都不例外。"
        else
            "点进去，把银行、聊天这类你不想被读的应用关掉。勾着＝可读，取消＝绝对不读。"

        // ── 对话 / 外观 / 数据与备份：只介绍 ──
        TourStep.CHAT_PROMPT -> "这一段写的是「它是谁、该怎么说话」。改这里就能换人设、换语气，也会一并影响到桌宠气泡。"
        TourStep.CHAT_MEMORY -> "记忆决定它记不记得之前聊过什么。开了会占一点上下文，关掉它就只看得见最近几轮。"
        TourStep.APPEARANCE_MAIN -> "主题（浅色/深色/跟随系统）、配色预设、背景壁纸，还有气泡透明度。桌宠本体和界面配色都在这节。"
        TourStep.APPEARANCE_PETFORM ->
            "形象可以换成你自己的：导入一张 PNG 立绘，或导入一个 Live2D 模型 zip——一个包里几套就导几套。" +
                "画质档在导入那一刻定，换档要重新导入一次才见效。选「原画质」不降采样，" +
                "显存扛不住时会加载失败：那时退回内置渲染、这里出一行字说清是谁顶了谁，你选的项不会被改。" +
                "位置和大小不在这一页——在聊天页右上角三点菜单里的「位置大小」，单指拖动、双指捏合。"
        TourStep.MENU_PLACEMENT ->
            "右上角这个菜单点开有一样叫「位置大小」，是调桌宠本身的：进去以后输入框和右上角菜单会暂时让开，" +
                "单指拖动换位置、双指捏合改大小，右下角的叉或返回键退出。" +
                "位置和大小是全局一份、所有形象共用；万一把它拖出屏幕，回设置页「外观 → 形象」点「复位位置与大小」。"
        TourStep.MENU_COMPACT ->
            "菜单里那行 compact 与在输入框里打 /compact 是同一件事：把较早的对话交给模型压成一条「前情摘要」，" +
                "最近几轮原样留着，被替换掉的原文另存一份可回退副本，副本文件名会写在提示里。" +
                "省的是后面每次请求带出去的上下文长度；命令要**整条输入正好是 /compact** 才算，" +
                "句子里出现 compact 这个词照常发出去，不会被当命令吞掉。"
        TourStep.MENU_OTHERS ->
            "同一个菜单里另外几样：「查看记忆」看它记住了什么；「清除对话」清掉当前对话（记忆不会被清）；" +
                "「悬浮窗」把桌宠变成浮在别人应用上的那一颗——那颗直接就能拖、也能双指缩放，" +
                "所以位置和大小那格只管主界面。"
        TourStep.VOICE_POETRY ->
            "这两格是「轻触桌宠换一句话」。随机线从一言的诗词类目取一句、以气泡展示，念不念由上面的悬浮窗语音开关决定；" +
                "检索线是按你填的关键词去网页检索、把资料交给对话模型总结成一句——" +
                "这条会把关键词和检索结果发到你配置的 API 地址，也就是出网，不想出网就别开它。" +
                "任一环失败它会报错并交还分区语音，不会静默换回另一条线。"
        TourStep.DATA_SECURITY -> "常驻加密：聊天、记忆与 API Key 以硬件绑定的密钥落密文（密钥不出芯片，也不额外记口令）。" +
            "壁纸、其余设置项和导出包不在这范围里——导出件仍是明文 JSON 加 zip 口令。" +
            "开着更稳，代价是读写会慢一点，要不要开由你定。"
        TourStep.DATA_BACKUP -> "导出打成一个加密包（设置、对话、记忆、壁纸），换机或重装时导入回来就能接上。没导出的话，卸应用就没有了。"

        TourStep.STAGE_END -> ""
        else -> ""
    }

    /**
     * 这一步怎么交互。
     * - **ACTION**：不点真没法走（打字、点跳转、点返回）——不画「下一步」，免得用户点卡片绕过；
     * - **SOFT**：该动手但也不能卡死（模型没装好、不想开云端识图）——触摸穿透 + 给「下一步」；
     * - **TEACH**：纯讲解——吞掉点按，点任意处继续。
     */
    fun modeOf(step: TourStep, stage: Int): TourMode = when (step) {
        TourStep.INPUT, TourStep.SEND, TourStep.WAIT_ERROR,
        TourStep.MENU_BUTTON, TourStep.MENU_SETTINGS,
        TourStep.SETTINGS_PROVIDER, TourStep.SETTINGS_VOICE, TourStep.SETTINGS_SCREEN,
        TourStep.SETTINGS_CHAT, TourStep.SETTINGS_APPEARANCE, TourStep.SETTINGS_DATA,
        TourStep.BACK_TO_ROOT -> TourMode.ACTION

        TourStep.PROVIDER_KEY, TourStep.PROVIDER_URL, TourStep.PROVIDER_MODEL ->
            if (stage == TOUR_STAGE_PROVIDER_INTRO_DONE) TourMode.TEACH else TourMode.SOFT

        TourStep.VOICE_MAIN_SWITCH, TourStep.VOICE_OVERLAY_SWITCH -> TourMode.SOFT

        // 识屏：段3 只带人认门（吞触摸、点任意处继续）；段4 才要人真开真去授权
        TourStep.SCREEN_MASTER, TourStep.SCREEN_OCR, TourStep.SCREEN_CLOUD,
        TourStep.SCREEN_AUTO, TourStep.SCREEN_BLACKLIST, TourStep.SCREEN_SERVICE ->
            if (stage == TOUR_STAGE_DATA_INTRO_DONE) TourMode.SOFT else TourMode.TEACH

        else -> TourMode.TEACH
    }

    /** 动手步右下角的等待提示：告诉用户「点卡片没用，得你真的点」。 */
    fun waitingHint(step: TourStep): String = when (step) {
        TourStep.INPUT -> "等你输入…"
        TourStep.SEND, TourStep.WAIT_ERROR -> "等你点发送…"
        TourStep.MENU_BUTTON -> "等你点菜单…"
        TourStep.MENU_SETTINGS -> "等你点「设置」…"
        TourStep.SETTINGS_PROVIDER -> "等你点进「提供商」…"
        TourStep.SETTINGS_VOICE -> "等你点进「语音」…"
        TourStep.SETTINGS_SCREEN -> "等你点进「识屏」…"
        TourStep.SETTINGS_CHAT -> "等你点进「对话」…"
        TourStep.SETTINGS_APPEARANCE -> "等你点进「外观」…"
        TourStep.SETTINGS_DATA -> "等你点进「数据与备份」…"
        TourStep.BACK_TO_ROOT -> "等你点左上角返回…"
        else -> "等你操作…"
    }

    /** 「继续引导」问的那一句：下一段是什么。 */
    fun resumePromptBody(stage: Int): String = when (stage) {
        TOUR_STAGE_PROVIDER_INTRO_DONE -> "接着把它配好吗？还剩提供商怎么填，顺带看一眼语音。"
        TOUR_STAGE_VOICE_INTRO_DONE -> "接着走？这次教你把语音真正打开，再看一眼识屏这一节。"
        TOUR_STAGE_SCREEN_INTRO_DONE -> "接着走？这次把识屏配好，末尾还有对话、外观、数据三节要看一眼。"
        TOUR_STAGE_DATA_INTRO_DONE -> "接着走？最后一段不长：聊天页右上角那个三点菜单里还有几样。"
        else -> "接着把它走完。"
    }

    /** 段末卡正文：这一段完了，下一段是什么。 */
    fun stageEndBody(stage: Int): String = when (stage) {
        TOUR_STAGE_PROVIDER_INTRO_DONE ->
            "引导还没结束：先去把 API Key 拿到，下次打开 App 会接着教你怎么填。" +
                "卡住了就来群里问，大家都在这儿。"
        TOUR_STAGE_VOICE_INTRO_DONE ->
            "引导还没结束：先把上面那个语音模型装好，下次打开 App 会接着教你怎么把它打开。" +
                "卡住了就来群里问，大家都在这儿。"
        TOUR_STAGE_SCREEN_INTRO_DONE ->
            "引导还没结束：下次打开 App 会接着把识屏配起来（去系统里开那个服务、把黑名单挑一遍），" +
                "末尾还有对话、外观、数据三节要认个门。卡住了就来群里问。"
        TOUR_STAGE_DATA_INTRO_DONE ->
            "引导还没结束：下次打开 App 会接着讲聊天页右上角那个三点菜单——" +
                "位置大小、查看记忆、清除对话、悬浮窗都在里面，这一段不用离开应用。"
        else ->
            "五段全走完了：能说话、能识屏、知道数据在哪儿，桌宠也摆得正。" +
                "想改哪节就回设置页找它；卡住了就来群里问，大家都在这儿。"
    }
}

/**
 * 把这块控件登记成引导某一步的洞，并在**走到那一步时自动滚进可见区**。
 *
 * 设置页整页是 `verticalScroll`：洞若在折叠线以下（识屏页的云端视觉、周期档、黑名单那几栏），
 * 卡片会被夹到屏幕边缘、框却画在屏外，用户看不出要指哪里——2026-10-30 真机就是撞在这一格。
 * 键值取「洞在不在」而不是 rect：rect 会随滚动每帧变，用它当 key 会和用户的滑动打架。
 */
@Composable
fun Modifier.tourHole(at: TourStep): Modifier {
    val requester = remember(at) { BringIntoViewRequester() }
    val isCurrent = OnboardingTour.active && OnboardingTour.step == at
    // 只用"洞在不在"当布尔键，不拿 rect 当键：rect 每滚一帧都变，拿它当键会和用户自己的滑动打架
    val hasHole = isCurrent && OnboardingTour.targetFor(at) != null
    var scrolled by remember(at) { mutableStateOf(false) }
    LaunchedEffect(isCurrent, hasHole) {
        if (!isCurrent) {
            scrolled = false
        } else if (hasHole && !scrolled) {
            scrolled = true
            runCatching { requester.bringIntoView() }
        }
    }
    return this
        .bringIntoViewRequester(requester)
        .onGloballyPositioned { OnboardingTour.register(at, it.boundsInRoot()) }
}

/**
 * 遮罩 + 圆角镂空 + 提示卡。
 *
 * 口径：**目标控件坐标登记好了才画**——不然会出现"卡片先浮在屏幕中间、框还没就位"。
 * ACTION/SOFT 两步都不拦触摸（要用户真动手），TEACH 吞掉点按并推进。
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
    val stage = OnboardingTour.endStage
    val mode = TourCopy.modeOf(step, stage)
    val letsUserAct = mode != TourMode.TEACH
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
                    text = "第 ${OnboardingTour.stepIndex}/${OnboardingTour.stepTotal} 步 · " +
                        TourCopy.title(step, stage),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                TourCopy.body(step, stage)
                    .takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth()) {
                    TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterStart)) {
                        Text("跳过引导")
                    }
                    if (mode == TourMode.ACTION) {
                        Text(
                            text = TourCopy.waitingHint(step),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    } else {
                        TextButton(
                            onClick = onNext,
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Text(if (OnboardingTour.leadsToStageEnd()) "知道了" else "下一步")
                        }
                    }
                }
            }
        }
    }
}
