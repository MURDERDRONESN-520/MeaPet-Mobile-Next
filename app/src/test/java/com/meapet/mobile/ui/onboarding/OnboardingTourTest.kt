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

import com.meapet.mobile.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 引导步骤机：每段一条链、按链推进；只从「等报错」进「解释报错」；
 * 同一步在介绍段与教设置段说的是两件事；跳过即清状态。
 */
class OnboardingTourTest {

    @After
    fun tearDown() = OnboardingTour.resetForTest()

    private fun walkToEnd(): List<TourStep> {
        val seen = mutableListOf(OnboardingTour.step)
        while (OnboardingTour.active && OnboardingTour.step != TourStep.STAGE_END) {
            OnboardingTour.advance()
            seen += OnboardingTour.step
        }
        return seen
    }

    @Test
    fun stageOneChainGoesThroughChatThenProviderPage() {
        OnboardingTour.start()
        val chain = walkToEnd()
        assertEquals(
            listOf(
                TourStep.INPUT, TourStep.SEND, TourStep.WAIT_ERROR, TourStep.ERROR,
                TourStep.MENU_BUTTON, TourStep.MENU_SETTINGS,
                TourStep.SETTINGS_PROVIDER,
                TourStep.PROVIDER_ADD, TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE,
                TourStep.PROVIDER_CARD, TourStep.PROVIDER_KEY,
                TourStep.STAGE_END,
            ),
            chain,
        )
        assertEquals("段1 收尾记阶段 1", TOUR_STAGE_PROVIDER_INTRO_DONE, OnboardingTour.endStage)
        OnboardingTour.advance()
        assertFalse("段末提示之后必须结束", OnboardingTour.active)
    }

    @Test
    fun stageTwoChainEndsWithVoiceIntro() {
        OnboardingTour.startAt(TOUR_STAGE_VOICE_INTRO_DONE)
        assertEquals(
            "多provider流程讲完要退出去认语音这一节",
            listOf(
                TourStep.PROVIDER_ADD, TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE,
                TourStep.PROVIDER_CARD, TourStep.PROVIDER_KEY,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_VOICE,
                TourStep.VOICE_MODEL, TourStep.VOICE_SWITCH, TourStep.VOICE_SPEED,
                // 取诗与关键词没有自己的设置页 ⇒ 跟着语音页一起讲（用户 2026-11-05 定的规则）
                TourStep.VOICE_POETRY,
                TourStep.STAGE_END,
            ),
            walkToEnd(),
        )
    }

    @Test
    fun stageThreeChainEndsWithScreenIntro() {
        OnboardingTour.startAt(TOUR_STAGE_SCREEN_INTRO_DONE)
        assertEquals(
            listOf(
                TourStep.VOICE_MODEL, TourStep.VOICE_MAIN_SWITCH, TourStep.VOICE_OVERLAY_SWITCH, TourStep.VOICE_SPEED,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_SCREEN,
                TourStep.SCREEN_MASTER, TourStep.SCREEN_SERVICE, TourStep.SCREEN_CLOUD, TourStep.SCREEN_BLACKLIST,
                TourStep.STAGE_END,
            ),
            walkToEnd(),
        )
    }

    @Test
    fun stageFourChainWalksAllRemainingPages() {
        OnboardingTour.startAt(TOUR_STAGE_DATA_INTRO_DONE)
        assertEquals(
            listOf(
                TourStep.SCREEN_MASTER, TourStep.SCREEN_SERVICE, TourStep.SCREEN_OCR,
                TourStep.SCREEN_CLOUD, TourStep.SCREEN_AUTO, TourStep.SCREEN_BLACKLIST,
                // 记忆系统已废止（1.8.4），CHAT_MEMORY 从链中移除
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_CHAT, TourStep.CHAT_PROMPT,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_APPEARANCE, TourStep.APPEARANCE_MAIN,
                // 形象卡就在外观页里 ⇒ 跟着那一页一起讲；先前那种"链尾再进一次外观"的写法
                // 会让同一页进两次、同一类事讲两遍（用户 2026-11-05 报的"重叠"）
                TourStep.APPEARANCE_PETFORM,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_DATA, TourStep.DATA_SECURITY, TourStep.DATA_BACKUP,
                TourStep.STAGE_END,
            ),
            walkToEnd(),
        )
        assertEquals("段4 收尾记阶段 4", TOUR_STAGE_DATA_INTRO_DONE, OnboardingTour.endStage)
    }

    @Test
    fun numberingFollowsTheChain() {
        OnboardingTour.startAt(TOUR_STAGE_DATA_INTRO_DONE)
        assertEquals("续播从链首起步", TourStep.SCREEN_MASTER, OnboardingTour.step)
        assertEquals(1, OnboardingTour.stepIndex)
        assertEquals(18, OnboardingTour.stepTotal) // CHAT_MEMORY 废止后段4 共 18 步
        repeat(6) { OnboardingTour.advance() }
        assertEquals(TourStep.BACK_TO_ROOT, OnboardingTour.step)
        assertEquals(7, OnboardingTour.stepIndex)
        // 段4 里「返回根页」出现三次，编号照样一格一格走
        repeat(3) { OnboardingTour.advance() }
        assertEquals(TourStep.BACK_TO_ROOT, OnboardingTour.step)
        assertEquals(10, OnboardingTour.stepIndex)
        // 10 → 13 是外观页那三步（APPEARANCE_MAIN 之后紧跟形象卡）
        repeat(3) { OnboardingTour.advance() }
        assertEquals(TourStep.APPEARANCE_PETFORM, OnboardingTour.step)
        assertEquals(13, OnboardingTour.stepIndex)
        assertEquals("同页连着讲，不该再回头重进一次", false, OnboardingTour.leadsToStageEnd())
        repeat(4) { OnboardingTour.advance() }
        assertEquals(TourStep.DATA_BACKUP, OnboardingTour.step)
        assertTrue("链尾才是倒数第二步", OnboardingTour.leadsToStageEnd())
    }

    @Test
    fun errorOnlyAdvancesFromWaitError() {
        OnboardingTour.start()
        OnboardingTour.onErrorShown()
        assertEquals("还没到等报错那一步，不应被推走", TourStep.INPUT, OnboardingTour.step)

        OnboardingTour.advance()
        OnboardingTour.advance()
        assertEquals(TourStep.WAIT_ERROR, OnboardingTour.step)
        OnboardingTour.onErrorShown()
        assertEquals(TourStep.ERROR, OnboardingTour.step)
    }

    @Test
    fun advanceIfAtOnlyMovesWhenStandingOnThatStep() {
        OnboardingTour.startAt(TOUR_STAGE_DATA_INTRO_DONE)
        OnboardingTour.advanceIfAt(TourStep.VOICE_MAIN_SWITCH)
        assertEquals("不是当前这一步，不该被别的信号推走", TourStep.SCREEN_MASTER, OnboardingTour.step)
        OnboardingTour.advanceIfAt(TourStep.SCREEN_MASTER)
        assertEquals(TourStep.SCREEN_SERVICE, OnboardingTour.step)
    }

    @Test
    fun providerFlowStepsHaveTheirOwnCopy() {
        OnboardingTour.start()
        assertEquals(
            R.string.onboarding_body_provider_add,
            TourCopy.bodyRes(TourStep.PROVIDER_ADD, TOUR_STAGE_PROVIDER_INTRO_DONE),
        )
        assertEquals(
            R.string.onboarding_body_provider_preset,
            TourCopy.bodyRes(TourStep.PROVIDER_PRESET, TOUR_STAGE_VOICE_INTRO_DONE),
        )
        assertEquals(
            R.string.onboarding_body_provider_key_setup,
            TourCopy.bodyRes(TourStep.PROVIDER_KEY, TOUR_STAGE_PROVIDER_INTRO_DONE),
        )

        // 识屏同一步：段3 是"这是什么"，段4 是"把它打开"——教设置段按开关现值分 on/off 两支
        assertEquals(
            R.string.onboarding_body_screen_master_intro,
            TourCopy.bodyRes(TourStep.SCREEN_MASTER, TOUR_STAGE_SCREEN_INTRO_DONE),
        )
        assertEquals(
            R.string.onboarding_body_screen_master_off,
            TourCopy.bodyRes(TourStep.SCREEN_MASTER, TOUR_STAGE_DATA_INTRO_DONE),
        )
    }

    @Test
    fun teachCopyTellsTheTruthAboutCurrentState() {
        OnboardingTour.startAt(TOUR_STAGE_SCREEN_INTRO_DONE)
        assertEquals("模型没装好就别说'下面两档能开'", R.string.onboarding_body_voice_model_not_ready, TourCopy.bodyRes(TourStep.VOICE_MODEL, 3))
        OnboardingTour.reportReadiness(ttsReady = true, screenOn = false, serviceOn = false)
        assertEquals(R.string.onboarding_body_voice_model_ready, TourCopy.bodyRes(TourStep.VOICE_MODEL, 3))

        OnboardingTour.reportReadiness(ttsReady = true, screenOn = true, serviceOn = true)
        assertEquals(R.string.onboarding_body_screen_master_on, TourCopy.bodyRes(TourStep.SCREEN_MASTER, 4))
        assertEquals(R.string.onboarding_body_screen_service_on, TourCopy.bodyRes(TourStep.SCREEN_SERVICE, 4))
    }

    @Test
    fun readinessIsIgnoredWhenTourIsIdle() {
        OnboardingTour.reportReadiness(ttsReady = true, screenOn = true, serviceOn = true)
        assertFalse("引导没激活时不要把现值写进快照", OnboardingTour.ttsModelReady)
    }

    @Test
    fun onlyRealActionStepsHideTheNextButton() {
        assertEquals(TourMode.ACTION, TourCopy.modeOf(TourStep.INPUT, TOUR_STAGE_PROVIDER_INTRO_DONE))
        assertEquals(TourMode.ACTION, TourCopy.modeOf(TourStep.BACK_TO_ROOT, TOUR_STAGE_VOICE_INTRO_DONE))
        assertEquals(TourMode.ACTION, TourCopy.modeOf(TourStep.SETTINGS_SCREEN, TOUR_STAGE_SCREEN_INTRO_DONE))
        assertEquals("新流程每一步都要用户真动手", TourMode.ACTION,
            TourCopy.modeOf(TourStep.PROVIDER_KEY, 1))
        assertEquals("填 Key 也要真打字", TourMode.ACTION, TourCopy.modeOf(TourStep.PROVIDER_KEY, 2))
        assertEquals(TourMode.SOFT, TourCopy.modeOf(TourStep.VOICE_MAIN_SWITCH, 3))
        assertEquals("段3 识屏只认门", TourMode.TEACH, TourCopy.modeOf(TourStep.SCREEN_MASTER, 3))
        assertEquals("段4 识屏要真开", TourMode.SOFT, TourCopy.modeOf(TourStep.SCREEN_MASTER, 4))
        assertEquals(TourMode.TEACH, TourCopy.modeOf(TourStep.DATA_BACKUP, 4))
    }

    @Test
    fun skipClearsEverything() {
        OnboardingTour.start()
        OnboardingTour.advance()
        OnboardingTour.stop()

        assertFalse(OnboardingTour.active)
        assertEquals(TourStep.NONE, OnboardingTour.step)
        assertEquals(0, OnboardingTour.stepTotal)
    }

    @Test
    fun screenGuideCarriesTheTwoNotices() {
        // 告知前置：介绍段第一句就要说到"除黑名单外默认可读"，不能只说"默认关"
        // （这条钉的是「介绍段走专属 intro 文案」这个分支，措辞落在资源里）
        assertEquals(
            R.string.onboarding_body_screen_master_intro,
            TourCopy.bodyRes(TourStep.SCREEN_MASTER, TOUR_STAGE_SCREEN_INTRO_DONE),
        )
        // 授权那一步要说清 Android 13+ 那道闸，否则照引导走的人在系统页里找不到开关
        OnboardingTour.startAt(TOUR_STAGE_DATA_INTRO_DONE)
        OnboardingTour.reportReadiness(ttsReady = false, screenOn = true, serviceOn = false)
        assertEquals(
            R.string.onboarding_body_screen_service_off,
            TourCopy.bodyRes(TourStep.SCREEN_SERVICE, TOUR_STAGE_DATA_INTRO_DONE),
        )
    }

    @Test
    fun everyStageEndTellsWhatsNext() {
        assertEquals(R.string.onboarding_body_stage_end_provider, TourCopy.stageEndBodyRes(TOUR_STAGE_PROVIDER_INTRO_DONE))
        assertEquals(R.string.onboarding_body_stage_end_voice, TourCopy.stageEndBodyRes(TOUR_STAGE_VOICE_INTRO_DONE))
        assertEquals(R.string.onboarding_body_stage_end_screen, TourCopy.stageEndBodyRes(TOUR_STAGE_SCREEN_INTRO_DONE))
        assertEquals(R.string.onboarding_resume_body_screen, TourCopy.resumePromptBodyRes(TOUR_STAGE_SCREEN_INTRO_DONE))
    }

    /**
     * 段5：聊天页的三点菜单。用户 2026-11-05 给的理由是这几项不需要跳出应用，
     * 所以单独成一段放在 4 之后，而不是塞进段4 尾巴。
     *
     * 钉三件事：链就是这五步（含 compact）；收尾记阶段 5（那才是"全走完"）；
     * 弹窗里的项沿用菜单按钮的坐标登记——菜单是独立窗口，坐标换算不可靠（MENU_SETTINGS 早就是这个做法）。
     */
    @Test
    fun stageFiveCoversTheChatPageMenu() {
        OnboardingTour.startAt(TOUR_STAGE_ALL_DONE)
        assertEquals(
            // 链首没有 MENU_BUTTON：菜单是 Popup（独立窗口、画在引导遮罩之上），
            // 一打开就把讲解卡盖住——这一段不需要人动手，所以不要求点开它
            listOf(
                TourStep.MENU_PLACEMENT, TourStep.MENU_COMPACT, TourStep.MENU_OTHERS, TourStep.STAGE_END,
            ),
            walkToEnd(),
        )
        assertEquals("段5 收尾才是全走完", TOUR_STAGE_ALL_DONE, OnboardingTour.endStage)

        // 没登记菜单按钮坐标时，这两步取不到自己的洞——它们借的是 MENU_BUTTON
        OnboardingTour.startAt(TOUR_STAGE_ALL_DONE)
        assertEquals(TourStep.MENU_PLACEMENT, OnboardingTour.step)
        assertTrue("讲解步不该吞掉「下一步」", TourCopy.modeOf(TourStep.MENU_PLACEMENT, TOUR_STAGE_ALL_DONE) == TourMode.TEACH)
        assertEquals(
            // 正文要说到复位退路，否则用户拖出屏幕后不知道去哪找回（措辞落在资源里）
            R.string.onboarding_body_menu_placement,
            TourCopy.bodyRes(TourStep.MENU_PLACEMENT, TOUR_STAGE_ALL_DONE),
        )

        // compact 那步：文案必须同时讲清"命令与菜单是同一件事"和"精确匹配"，
        // 否则用户会以为句子里出现 compact 也会被吞掉（用户 2026-11-05 特意强调过这条判据）
        OnboardingTour.startAt(TOUR_STAGE_ALL_DONE)
        while (OnboardingTour.step != TourStep.MENU_COMPACT) OnboardingTour.advance()
        assertEquals(
            // 资源正文须写明 /compact 是整条输入精确匹配，且提到可回退副本——不留副本这句裁过要做
            R.string.onboarding_body_menu_compact,
            TourCopy.bodyRes(TourStep.MENU_COMPACT, TOUR_STAGE_ALL_DONE),
        )
    }
}
