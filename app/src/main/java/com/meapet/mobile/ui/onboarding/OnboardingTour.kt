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

package com.meapet.mobile.ui.onboarding

import androidx.annotation.StringRes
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
import kotlinx.coroutines.delay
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import kotlin.math.roundToInt

/**
 * 引导阶段（与 [com.meapet.mobile.settings.SettingsKeys.ONBOARDING_STAGE] 同值域）。
 * 一段走完记一段，下一段等下次打开先问「要不要继续」。
 */
const val TOUR_STAGE_NOT_STARTED = 0
/** 段1：供应商·介绍。 */
const val TOUR_STAGE_PROVIDER_INTRO_DONE = 1
/** 段2：供应商·教设置 + 语音·介绍。 */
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

    /** 设置根页：供应商入口。 */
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

    /** 供应商页：点「添加服务」（多 provider 流程第一步）。 */
    PROVIDER_ADD,
    /** 在添加弹窗里选内置供应商预设（英伟达：列表要上划才看得到）。 */
    PROVIDER_PRESET,
    /** 在添加弹窗里点「创建」。 */
    PROVIDER_CREATE,
    /** 打开刚建好的英伟达供应商卡。 */
    PROVIDER_CARD,
    /** 在编辑弹窗里填 API Key（最后一步）。 */
    PROVIDER_KEY,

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
    /** 外观页：壁纸与背景卡（页首卡；人 2026-11-15 裁五卡后挂页首）。 */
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

/** 引导归属的页面上下文：Spotlight 只能由归属方挂载，避免双层遮罩与坐标错位。 */
enum class TourSurface { CHAT, SETTINGS }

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

    /** 当前引导归属的页面上下文（Spotlight 挂载点据此判断，防双层遮罩/错位）。 */
    var surface by mutableStateOf(TourSurface.CHAT)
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
        // 人裁 2026-11-25 人测修正：恢复 INPUT→SEND→WAIT_ERROR→ERROR「输入并触发真实报错」那段
        // （提案原文就要求「含真实报错那一眼」，此前收窄时误删）。默认引导仍是首启一次、不跨启动续播。
        TOUR_STAGE_PROVIDER_INTRO_DONE -> listOf(
            TourStep.INPUT, TourStep.SEND, TourStep.WAIT_ERROR, TourStep.ERROR,
            TourStep.MENU_BUTTON, TourStep.MENU_SETTINGS,
            TourStep.SETTINGS_PROVIDER,
            TourStep.PROVIDER_ADD, TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE,
            TourStep.PROVIDER_CARD, TourStep.PROVIDER_KEY,
            TourStep.STAGE_END,
        )
        TOUR_STAGE_VOICE_INTRO_DONE -> listOf(
            TourStep.PROVIDER_ADD, TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE,
            TourStep.PROVIDER_CARD, TourStep.PROVIDER_KEY,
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
            // 记忆系统已废止（1.8.4），CHAT_MEMORY 原指向的设置控件已删，从链中移除。
            TourStep.BACK_TO_ROOT, TourStep.SETTINGS_CHAT, TourStep.CHAT_PROMPT,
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
        // 添加/编辑弹窗是 AlertDialog（独立 window），内部坐标不可靠：
        // 选预设与创建沿用「添加服务」按钮；填 Key 沿用刚打开的供应商卡。
        TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE -> targets[TourStep.PROVIDER_ADD]
        TourStep.PROVIDER_KEY -> targets[TourStep.PROVIDER_CARD] ?: targets[TourStep.PROVIDER_ADD]
        else -> targets[at]
    }

    /** 第一次打开：从头播段1。 */
    fun start() {
        surface = TourSurface.CHAT
        begin(TOUR_STAGE_PROVIDER_INTRO_DONE)
    }

    /**
     * 续播某一段：从**那一段链首**起步。入口不外面传——外面给的步序与那条链对不上时，
     * 静默退回链首会把整段错位，而这一段本来就该从链首开始。
     */
    fun startAt(endStage: Int) {
        surface = TourSurface.CHAT
        begin(endStage)
    }

    /**
     * 按页介绍起手（app-onboarding-debt 人裁 2026-11-25）：传入该页自己的控件步骤列表，
     * 逐控件聚光介绍（教设置内容保留），走完即止——不跨启动、不连播、不手把手续播。
     */
    fun startPageIntro(steps: List<TourStep>) {
        if (steps.isEmpty()) return
        surface = TourSurface.SETTINGS
        targets.clear()
        ttsModelReady = false
        screenMasterOn = false
        screenServiceOn = false
        chain = steps
        endStage = TOUR_STAGE_ALL_DONE // 按页介绍不推进段号
        cursor = 0
        stepTotal = chain.size
        stepIndex = 1
        step = chain.first()
        active = true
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
                Text(stringResource(R.string.onboarding_resume_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(TourCopy.resumePromptBodyRes(stage)),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.onboarding_resume_dismiss))
                    }
                    TextButton(onClick = onContinue, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.onboarding_resume_continue))
                    }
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
                    // 走完与否共用同一张卡；「这一段先到这儿」与段末步标题是同一句话，复用一条资源
                    text = stringResource(
                        if (OnboardingTour.endStage == TOUR_STAGE_ALL_DONE) R.string.onboarding_stage_end_done_title
                        else R.string.onboarding_title_stage_end
                    ),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(TourCopy.stageEndBodyRes(OnboardingTour.endStage)),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(com.meapet.mobile.core.AppInfo.qqGroupUrl) } },
                        modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.onboarding_join_group)) }
                    TextButton(onClick = onDone, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.common_got_it))
                    }
                }
            }
        }
    }
}

/**
 * 文案表：标题按步、正文按（步 × 段）。改文案不用动布局。
 *
 * L3 资源化后本表只**选资源**（@StringRes Int，null=无文案），组合期由调用方
 * `stringResource` 解析成串；文案本体在三语 strings.xml，键名 `onboarding_*`。
 */
object TourCopy {
    @StringRes
    fun titleRes(step: TourStep, stage: Int): Int? = when (step) {
        TourStep.INPUT -> R.string.onboarding_title_input
        TourStep.SEND -> R.string.onboarding_title_send
        TourStep.WAIT_ERROR -> R.string.onboarding_title_wait_error
        TourStep.ERROR -> R.string.onboarding_title_error
        TourStep.MENU_BUTTON -> R.string.onboarding_title_menu_button
        TourStep.MENU_SETTINGS -> R.string.onboarding_title_menu_settings
        TourStep.MENU_PLACEMENT -> R.string.onboarding_title_menu_placement
        TourStep.MENU_COMPACT -> R.string.onboarding_title_menu_compact
        TourStep.MENU_OTHERS -> R.string.onboarding_title_menu_others
        TourStep.SETTINGS_PROVIDER -> R.string.onboarding_title_settings_provider
        TourStep.SETTINGS_VOICE -> R.string.onboarding_title_settings_voice
        TourStep.SETTINGS_SCREEN -> R.string.onboarding_title_settings_screen
        TourStep.SETTINGS_CHAT -> R.string.onboarding_title_settings_chat
        TourStep.SETTINGS_APPEARANCE -> R.string.onboarding_title_settings_appearance
        TourStep.SETTINGS_DATA -> R.string.onboarding_title_settings_data
        TourStep.BACK_TO_ROOT -> R.string.onboarding_title_back_to_root
        TourStep.PROVIDER_ADD -> R.string.onboarding_title_provider_add
        TourStep.PROVIDER_PRESET -> R.string.onboarding_title_provider_preset
        TourStep.PROVIDER_CREATE -> R.string.onboarding_title_provider_create
        TourStep.PROVIDER_CARD -> R.string.onboarding_title_provider_card
        TourStep.PROVIDER_KEY -> R.string.onboarding_title_provider_key
        TourStep.VOICE_MODEL -> R.string.onboarding_title_voice_model
        TourStep.VOICE_SWITCH -> R.string.onboarding_title_voice_switch
        TourStep.VOICE_MAIN_SWITCH -> R.string.onboarding_title_voice_main_switch
        TourStep.VOICE_OVERLAY_SWITCH -> R.string.onboarding_title_voice_overlay_switch
        TourStep.VOICE_SPEED -> R.string.onboarding_title_voice_speed
        TourStep.SCREEN_MASTER -> R.string.onboarding_title_screen_master
        TourStep.SCREEN_SERVICE -> R.string.onboarding_title_screen_service
        TourStep.SCREEN_OCR -> R.string.onboarding_title_screen_ocr
        TourStep.SCREEN_CLOUD -> R.string.onboarding_title_screen_cloud
        TourStep.SCREEN_AUTO -> R.string.onboarding_title_screen_auto
        TourStep.SCREEN_BLACKLIST -> R.string.onboarding_title_screen_blacklist
        TourStep.CHAT_PROMPT -> R.string.onboarding_title_chat_prompt
        TourStep.CHAT_MEMORY -> R.string.onboarding_title_chat_memory
        TourStep.APPEARANCE_MAIN -> R.string.onboarding_title_appearance_main
        TourStep.APPEARANCE_PETFORM -> R.string.onboarding_title_appearance_petform
        TourStep.VOICE_POETRY -> R.string.onboarding_title_voice_poetry
        TourStep.DATA_SECURITY -> R.string.onboarding_title_data_security
        TourStep.DATA_BACKUP -> R.string.onboarding_title_data_backup
        TourStep.STAGE_END -> R.string.onboarding_title_stage_end
        else -> null
    }

    /** 正文按（步 × 段）取——同一步在介绍段与教设置段说的是两件事。null=这一步没有正文。 */
    @StringRes
    fun bodyRes(step: TourStep, stage: Int): Int? = when (step) {
        // ── 段1 ──
        TourStep.INPUT -> R.string.onboarding_body_input
        TourStep.SEND -> R.string.onboarding_body_send
        TourStep.WAIT_ERROR -> null
        TourStep.ERROR -> R.string.onboarding_body_error
        TourStep.MENU_BUTTON -> R.string.onboarding_body_menu_button
        TourStep.MENU_SETTINGS -> R.string.onboarding_body_menu_settings
        TourStep.SETTINGS_PROVIDER -> R.string.onboarding_body_settings_provider

        // ── 供应商页：多 provider 流程（选内置 → 创建 → 开卡 → 填 Key）──
        TourStep.PROVIDER_ADD -> R.string.onboarding_body_provider_add
        TourStep.PROVIDER_PRESET -> R.string.onboarding_body_provider_preset
        TourStep.PROVIDER_CREATE -> R.string.onboarding_body_provider_create
        TourStep.PROVIDER_CARD -> R.string.onboarding_body_provider_card
        TourStep.PROVIDER_KEY -> R.string.onboarding_body_provider_key_setup

        // ── 设置根页各入口 ──
        TourStep.SETTINGS_VOICE -> R.string.onboarding_body_settings_voice
        TourStep.SETTINGS_SCREEN -> R.string.onboarding_body_settings_screen
        TourStep.SETTINGS_CHAT -> R.string.onboarding_body_settings_chat
        TourStep.SETTINGS_APPEARANCE -> R.string.onboarding_body_settings_appearance
        TourStep.SETTINGS_DATA -> R.string.onboarding_body_settings_data
        TourStep.BACK_TO_ROOT -> R.string.onboarding_body_back_to_root

        // ── 语音：段2 介绍，段3 教设置 ──
        TourStep.VOICE_MODEL -> if (stage == TOUR_STAGE_VOICE_INTRO_DONE)
            R.string.onboarding_body_voice_model_intro
        else if (OnboardingTour.ttsModelReady)
            R.string.onboarding_body_voice_model_ready
        else
            R.string.onboarding_body_voice_model_not_ready
        TourStep.VOICE_SWITCH -> R.string.onboarding_body_voice_switch
        TourStep.VOICE_MAIN_SWITCH -> R.string.onboarding_body_voice_main_switch
        TourStep.VOICE_OVERLAY_SWITCH -> R.string.onboarding_body_voice_overlay_switch
        TourStep.VOICE_SPEED -> if (stage == TOUR_STAGE_VOICE_INTRO_DONE)
            R.string.onboarding_body_voice_speed_intro
        else
            R.string.onboarding_body_voice_speed_setup

        // ── 识屏：段3 介绍，段4 教设置 ──
        TourStep.SCREEN_MASTER -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            R.string.onboarding_body_screen_master_intro
        else if (OnboardingTour.screenMasterOn)
            R.string.onboarding_body_screen_master_on
        else
            R.string.onboarding_body_screen_master_off
        TourStep.SCREEN_SERVICE -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            R.string.onboarding_body_screen_service_intro
        else if (OnboardingTour.screenServiceOn)
            R.string.onboarding_body_screen_service_on
        else
            R.string.onboarding_body_screen_service_off
        TourStep.SCREEN_OCR -> R.string.onboarding_body_screen_ocr
        TourStep.SCREEN_CLOUD -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            R.string.onboarding_body_screen_cloud_intro
        else
            R.string.onboarding_body_screen_cloud_setup
        TourStep.SCREEN_AUTO -> R.string.onboarding_body_screen_auto
        TourStep.SCREEN_BLACKLIST -> if (stage == TOUR_STAGE_SCREEN_INTRO_DONE)
            R.string.onboarding_body_screen_blacklist_intro
        else
            R.string.onboarding_body_screen_blacklist_setup

        // ── 对话 / 外观 / 数据与备份：只介绍 ──
        TourStep.CHAT_PROMPT -> R.string.onboarding_body_chat_prompt
        TourStep.CHAT_MEMORY -> R.string.onboarding_body_chat_memory
        TourStep.APPEARANCE_MAIN -> R.string.onboarding_body_appearance_main
        TourStep.APPEARANCE_PETFORM -> R.string.onboarding_body_appearance_petform
        TourStep.MENU_PLACEMENT -> R.string.onboarding_body_menu_placement
        TourStep.MENU_COMPACT -> R.string.onboarding_body_menu_compact
        TourStep.MENU_OTHERS -> R.string.onboarding_body_menu_others
        TourStep.VOICE_POETRY -> R.string.onboarding_body_voice_poetry
        TourStep.DATA_SECURITY -> R.string.onboarding_body_data_security
        TourStep.DATA_BACKUP -> R.string.onboarding_body_data_backup

        TourStep.STAGE_END -> null
        else -> null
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

        // 新流程每一步都要用户真动手（点/上划选/填），触摸穿透且不给「下一步」，
        // 由 advanceIfAt 在各操作回调里驱动推进。
        TourStep.PROVIDER_ADD, TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE,
        TourStep.PROVIDER_CARD, TourStep.PROVIDER_KEY -> TourMode.ACTION

        TourStep.VOICE_MAIN_SWITCH, TourStep.VOICE_OVERLAY_SWITCH -> TourMode.SOFT

        // 识屏：段3 只带人认门（吞触摸、点任意处继续）；段4 才要人真开真去授权
        TourStep.SCREEN_MASTER, TourStep.SCREEN_OCR, TourStep.SCREEN_CLOUD,
        TourStep.SCREEN_AUTO, TourStep.SCREEN_BLACKLIST, TourStep.SCREEN_SERVICE ->
            if (stage == TOUR_STAGE_DATA_INTRO_DONE) TourMode.SOFT else TourMode.TEACH

        else -> TourMode.TEACH
    }

    /** 动手步右下角的等待提示：告诉用户「点卡片没用，得你真的点」。 */
    @StringRes
    fun waitingHintRes(step: TourStep): Int = when (step) {
        TourStep.INPUT -> R.string.onboarding_hint_input
        TourStep.SEND, TourStep.WAIT_ERROR -> R.string.onboarding_hint_send
        TourStep.MENU_BUTTON -> R.string.onboarding_hint_menu_button
        TourStep.MENU_SETTINGS -> R.string.onboarding_hint_menu_settings
        TourStep.SETTINGS_PROVIDER -> R.string.onboarding_hint_settings_provider
        TourStep.SETTINGS_VOICE -> R.string.onboarding_hint_settings_voice
        TourStep.SETTINGS_SCREEN -> R.string.onboarding_hint_settings_screen
        TourStep.SETTINGS_CHAT -> R.string.onboarding_hint_settings_chat
        TourStep.SETTINGS_APPEARANCE -> R.string.onboarding_hint_settings_appearance
        TourStep.SETTINGS_DATA -> R.string.onboarding_hint_settings_data
        TourStep.BACK_TO_ROOT -> R.string.onboarding_hint_back_to_root
        else -> R.string.onboarding_hint_default
    }

    /** 「继续引导」问的那一句：下一段是什么。 */
    @StringRes
    fun resumePromptBodyRes(stage: Int): Int = when (stage) {
        TOUR_STAGE_PROVIDER_INTRO_DONE -> R.string.onboarding_resume_body_provider
        TOUR_STAGE_VOICE_INTRO_DONE -> R.string.onboarding_resume_body_voice
        TOUR_STAGE_SCREEN_INTRO_DONE -> R.string.onboarding_resume_body_screen
        TOUR_STAGE_DATA_INTRO_DONE -> R.string.onboarding_resume_body_data
        else -> R.string.onboarding_resume_body_default
    }

    /** 段末卡正文：这一段完了，下一段是什么。 */
    @StringRes
    fun stageEndBodyRes(stage: Int): Int = when (stage) {
        TOUR_STAGE_PROVIDER_INTRO_DONE -> R.string.onboarding_body_stage_end_provider
        TOUR_STAGE_VOICE_INTRO_DONE -> R.string.onboarding_body_stage_end_voice
        TOUR_STAGE_SCREEN_INTRO_DONE -> R.string.onboarding_body_stage_end_screen
        TOUR_STAGE_DATA_INTRO_DONE -> R.string.onboarding_body_stage_end_data
        else -> R.string.onboarding_body_stage_end_all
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
    // 不用 Dialog 承载：Dialog window 会拦截触摸，ACTION 步无法穿透到下层控件。
    // 供应商页等业务弹窗改为同 window 内的 Compose overlay（见 ProviderPage），
    // 本 Spotlight 挂在 Scaffold 外层，z-order 天然高于它们，坐标同系、触摸可穿透。
    SpotlightContent(step, onNext, onSkip)
}

@Composable
private fun SpotlightContent(
    step: TourStep,
    onNext: () -> Unit,
    onSkip: () -> Unit,
) {
    // 供应商按页引导最后一步（5/5 填 Key）：此前只靠"填了 Key"推进，
    // 用户若已在别处填过、或干脆不填，卡片就永久卡住不消失（缺消失触发）。
    // 补 5 秒兜底：进入该步 5 秒后自动推进结束。step 变化会取消旧计时，
    // 用户提前填 Key 正常推进后不会重复触发。
    LaunchedEffect(step) {
        if (step == TourStep.PROVIDER_KEY) {
            delay(5_000)
            OnboardingTour.advanceIfAt(TourStep.PROVIDER_KEY)
        }
    }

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
            .background(androidx.compose.ui.graphics.Color.Transparent)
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
                    text = stringResource(R.string.onboarding_step_counter, OnboardingTour.stepIndex, OnboardingTour.stepTotal) +
                        TourCopy.titleRes(step, stage)?.let { stringResource(it) }.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                TourCopy.bodyRes(step, stage)?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(it), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth()) {
                    TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterStart)) {
                        Text(stringResource(R.string.onboarding_skip))
                    }
                    if (mode == TourMode.ACTION) {
                        Text(
                            text = stringResource(TourCopy.waitingHintRes(step)),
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
                            Text(
                                stringResource(
                                    if (OnboardingTour.leadsToStageEnd()) R.string.common_got_it else R.string.onboarding_next
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
