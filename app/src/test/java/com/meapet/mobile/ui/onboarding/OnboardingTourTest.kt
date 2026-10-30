package com.meapet.mobile.ui.onboarding

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 引导步骤机：顺序推进、只从「等报错」进「解释报错」、跳过即清状态。 */
class OnboardingTourTest {

    @After
    fun tearDown() = OnboardingTour.resetForTest()

    @Test
    fun advancesInOrderAndStopsAtDone() {
        OnboardingTour.start()
        assertEquals(TourStep.INPUT, OnboardingTour.step)

        OnboardingTour.advance()
        assertEquals(TourStep.SEND, OnboardingTour.step)

        OnboardingTour.advance()
        assertEquals(TourStep.WAIT_ERROR, OnboardingTour.step)

        OnboardingTour.advance()
        assertEquals(TourStep.ERROR, OnboardingTour.step)

        // 报错之后不代跳设置：先让用户自己点菜单 → 设置 → 提供商
        OnboardingTour.advance()
        assertEquals(TourStep.MENU_BUTTON, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.MENU_SETTINGS, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.SETTINGS_PROVIDER, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_KEY, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_URL, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_MODEL, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals("提供商之后先是段末提示", TourStep.STAGE_END, OnboardingTour.step)
        OnboardingTour.advance()
        assertFalse("段末提示之后必须结束", OnboardingTour.active)

        // 后段：同一批步骤，另一套文案；讲完三栏还要退出去看语音
        OnboardingTour.startAt(TourStep.PROVIDER_KEY, TOUR_STAGE_VOICE_INTRO_DONE)
        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_URL, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_MODEL, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals("续播讲完三栏先退出提供商页", TourStep.BACK_TO_ROOT, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.SETTINGS_VOICE, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.VOICE_MODEL, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.VOICE_SWITCH, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.VOICE_SPEED, OnboardingTour.step)
        OnboardingTour.advance()
        assertEquals(TourStep.STAGE_END, OnboardingTour.step)
        assertEquals("段2 收尾记的是阶段 2", TOUR_STAGE_VOICE_INTRO_DONE, OnboardingTour.endStage)
        OnboardingTour.advance()
        assertFalse("段末提示之后必须结束", OnboardingTour.active)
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
    fun resumeStartsAtTheGivenStep() {
        OnboardingTour.startAt(TourStep.PROVIDER_KEY, TOUR_STAGE_VOICE_INTRO_DONE)
        assertTrue(OnboardingTour.active)
        assertEquals("续播应直接落到提供商页第一步", TourStep.PROVIDER_KEY, OnboardingTour.step)

        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_URL, OnboardingTour.step)
    }

    @Test
    fun resumeUsesItsOwnCopy_notTheFirstRunCopy() {
        OnboardingTour.start()
        assertFalse("首次引导用原文案", OnboardingTour.resumed)
        assertTrue(TourCopy.body(TourStep.PROVIDER_KEY).contains("通行证"))

        OnboardingTour.stop()
        OnboardingTour.startAt(TourStep.PROVIDER_KEY, TOUR_STAGE_VOICE_INTRO_DONE)
        assertTrue("续播用另一套文案", OnboardingTour.resumed)
        assertTrue(TourCopy.resumeBody(TourStep.PROVIDER_KEY).contains("sk-"))
        assertFalse("两套文案不能混在一起", TourCopy.resumeBody(TourStep.PROVIDER_KEY).contains("通行证"))
    }

    @Test
    fun skipClearsEverything() {
        OnboardingTour.start()
        OnboardingTour.advance()
        OnboardingTour.stop()

        assertFalse(OnboardingTour.active)
        assertEquals(TourStep.NONE, OnboardingTour.step)
    }

    @Test
    fun actionStepsDoNotOfferNextButton() {
        assertTrue(TourCopy.waitsForUserAction(TourStep.INPUT))
        assertTrue(TourCopy.waitsForUserAction(TourStep.SEND))
        assertTrue(TourCopy.waitsForUserAction(TourStep.WAIT_ERROR))
        assertTrue("退出提供商页要用户自己点返回", TourCopy.waitsForUserAction(TourStep.BACK_TO_ROOT))
        assertTrue("进语音页要用户自己点入口", TourCopy.waitsForUserAction(TourStep.SETTINGS_VOICE))
        assertFalse(TourCopy.waitsForUserAction(TourStep.ERROR))
        assertFalse(TourCopy.waitsForUserAction(TourStep.PROVIDER_KEY))
        assertFalse("语音那三步只讲解，不拦手", TourCopy.waitsForUserAction(TourStep.VOICE_MODEL))
    }

    @Test
    fun voiceIntroStepsHaveTheirOwnCopy() {
        assertTrue(TourCopy.body(TourStep.VOICE_MODEL).contains("72MB"))
        assertTrue(TourCopy.body(TourStep.VOICE_SWITCH).contains("灰"))
        assertTrue(TourCopy.stageEndBody(TOUR_STAGE_VOICE_INTRO_DONE).contains("语音模型"))
        assertEquals("续播那一段按 7 小步计", 7, TourCopy.stepTotal(resumed = true))
    }
}
