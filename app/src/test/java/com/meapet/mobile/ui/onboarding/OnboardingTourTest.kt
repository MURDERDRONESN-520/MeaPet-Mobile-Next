package com.meapet.mobile.ui.onboarding

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                TourStep.SETTINGS_PROVIDER, TourStep.PROVIDER_KEY, TourStep.PROVIDER_URL, TourStep.PROVIDER_MODEL,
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
            "提供商三栏讲完要退出去认语音这一节",
            listOf(
                TourStep.PROVIDER_KEY, TourStep.PROVIDER_URL, TourStep.PROVIDER_MODEL,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_VOICE,
                TourStep.VOICE_MODEL, TourStep.VOICE_SWITCH, TourStep.VOICE_SPEED,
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
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_CHAT, TourStep.CHAT_PROMPT, TourStep.CHAT_MEMORY,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_APPEARANCE, TourStep.APPEARANCE_MAIN,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_DATA, TourStep.DATA_SECURITY, TourStep.DATA_BACKUP,
                // 追加在段末（用户 2026-11-04 定的规则：不跳出、一次性走完的追加即可）：
                // 插在链中间会让上次走到段4 半路的人回来时跳过一步。
                // 代价是语音页与外观页各要再进一次——链里本来就有三次 BACK_TO_ROOT，同形。
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_VOICE, TourStep.VOICE_POETRY,
                TourStep.BACK_TO_ROOT, TourStep.SETTINGS_APPEARANCE, TourStep.APPEARANCE_PETFORM,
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
        assertEquals(24, OnboardingTour.stepTotal)
        repeat(6) { OnboardingTour.advance() }
        assertEquals(TourStep.BACK_TO_ROOT, OnboardingTour.step)
        assertEquals(7, OnboardingTour.stepIndex)
        // 段4 里「返回根页」出现三次，编号照样一格一格走
        repeat(4) { OnboardingTour.advance() }
        assertEquals(TourStep.BACK_TO_ROOT, OnboardingTour.step)
        assertEquals(11, OnboardingTour.stepIndex)
        assertEquals("倒数第二步才换成「知道了」", false, OnboardingTour.leadsToStageEnd())
        repeat(6) { OnboardingTour.advance() }
        assertEquals(TourStep.DATA_BACKUP, OnboardingTour.step)
        // 段末追加的两节把"倒数第二步"往后推了——DATA_BACKUP 现在不再是收尾前一步
        assertEquals("链尾追加后这里不该再是倒数第二步", false, OnboardingTour.leadsToStageEnd())
        repeat(6) { OnboardingTour.advance() }
        assertEquals(TourStep.APPEARANCE_PETFORM, OnboardingTour.step)
        assertTrue("新链尾才是倒数第二步", OnboardingTour.leadsToStageEnd())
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
    fun sameStepSaysDifferentThingsPerStage() {
        OnboardingTour.start()
        assertTrue(
            "段1 讲概念",
            TourCopy.body(TourStep.PROVIDER_KEY, TOUR_STAGE_PROVIDER_INTRO_DONE).contains("通行证")
        )
        assertTrue(
            "段2 讲该填什么",
            TourCopy.body(TourStep.PROVIDER_KEY, TOUR_STAGE_VOICE_INTRO_DONE).contains("sk-")
        )
        assertFalse("两套文案不能混在一起", TourCopy.body(TourStep.PROVIDER_KEY, TOUR_STAGE_VOICE_INTRO_DONE).contains("通行证"))

        // 识屏同一步：段3 是"这是什么"，段4 是"把它打开"
        assertTrue(
            TourCopy.body(TourStep.SCREEN_MASTER, TOUR_STAGE_SCREEN_INTRO_DONE).contains("默认关")
        )
        assertTrue(
            TourCopy.body(TourStep.SCREEN_MASTER, TOUR_STAGE_DATA_INTRO_DONE).contains("把它打开")
        )
    }

    @Test
    fun teachCopyTellsTheTruthAboutCurrentState() {
        OnboardingTour.startAt(TOUR_STAGE_SCREEN_INTRO_DONE)
        assertTrue("模型没装好就别说'下面两档能开'", TourCopy.body(TourStep.VOICE_MODEL, 3).contains("还没装好"))
        OnboardingTour.reportReadiness(ttsReady = true, screenOn = false, serviceOn = false)
        assertTrue(TourCopy.body(TourStep.VOICE_MODEL, 3).contains("已经就位"))

        OnboardingTour.reportReadiness(ttsReady = true, screenOn = true, serviceOn = true)
        assertTrue(TourCopy.body(TourStep.SCREEN_MASTER, 4).contains("已经打开"))
        assertTrue(TourCopy.body(TourStep.SCREEN_SERVICE, 4).contains("已启用"))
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
        assertEquals("段1 那三栏只讲解，不让打字", TourMode.TEACH, TourCopy.modeOf(TourStep.PROVIDER_KEY, 1))
        assertEquals("段2 要用户真把 Key 填进去", TourMode.SOFT, TourCopy.modeOf(TourStep.PROVIDER_KEY, 2))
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
        assertTrue(
            TourCopy.body(TourStep.SCREEN_MASTER, TOUR_STAGE_SCREEN_INTRO_DONE).contains("除黑名单"),
        )
        // 授权那一步要说清 Android 13+ 那道闸，否则照引导走的人在系统页里找不到开关
        OnboardingTour.startAt(TOUR_STAGE_DATA_INTRO_DONE)
        OnboardingTour.reportReadiness(ttsReady = false, screenOn = true, serviceOn = false)
        assertTrue(TourCopy.body(TourStep.SCREEN_SERVICE, TOUR_STAGE_DATA_INTRO_DONE).contains("受限设置"))
    }

    @Test
    fun everyStageEndTellsWhatsNext() {
        assertTrue(TourCopy.stageEndBody(TOUR_STAGE_PROVIDER_INTRO_DONE).contains("API Key"))
        assertTrue(TourCopy.stageEndBody(TOUR_STAGE_VOICE_INTRO_DONE).contains("语音模型"))
        assertTrue(TourCopy.stageEndBody(TOUR_STAGE_SCREEN_INTRO_DONE).contains("识屏"))
        assertTrue(TourCopy.resumePromptBody(TOUR_STAGE_SCREEN_INTRO_DONE).contains("识屏"))
    }

    /**
     * 段5：聊天页的三点菜单。用户 2026-11-05 给的理由是这几项不需要跳出应用，
     * 所以单独成一段放在 4 之后，而不是塞进段4 尾巴。
     *
     * 钉三件事：链就是这四步；收尾记阶段 5（那才是"全走完"）；
     * 弹窗里的项沿用菜单按钮的坐标登记——菜单是独立窗口，坐标换算不可靠（MENU_SETTINGS 早就是这个做法）。
     */
    @Test
    fun stageFiveCoversTheChatPageMenu() {
        OnboardingTour.startAt(TOUR_STAGE_ALL_DONE)
        assertEquals(
            listOf(
                TourStep.MENU_BUTTON, TourStep.MENU_PLACEMENT, TourStep.MENU_OTHERS, TourStep.STAGE_END,
            ),
            walkToEnd(),
        )
        assertEquals("段5 收尾才是全走完", TOUR_STAGE_ALL_DONE, OnboardingTour.endStage)

        // 没登记菜单按钮坐标时，这两步取不到自己的洞——它们借的是 MENU_BUTTON
        OnboardingTour.startAt(TOUR_STAGE_ALL_DONE)
        assertEquals(TourStep.MENU_BUTTON, OnboardingTour.step)
        assertTrue("讲解步不该吞掉「下一步」", TourCopy.modeOf(TourStep.MENU_PLACEMENT, TOUR_STAGE_ALL_DONE) == TourMode.TEACH)
        assertTrue(
            "正文要说到复位退路，否则用户拖出屏幕后不知道去哪找回",
            TourCopy.body(TourStep.MENU_PLACEMENT, TOUR_STAGE_ALL_DONE).contains("复位位置与大小")
        )
    }
}
