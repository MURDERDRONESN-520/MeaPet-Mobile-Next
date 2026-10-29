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

        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_KEY, OnboardingTour.step)

        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_URL, OnboardingTour.step)

        OnboardingTour.advance()
        assertEquals(TourStep.PROVIDER_MODEL, OnboardingTour.step)

        OnboardingTour.advance()
        assertFalse("最后一步之后必须结束", OnboardingTour.active)
        assertEquals(TourStep.NONE, OnboardingTour.step)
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
        assertFalse(TourCopy.waitsForUserAction(TourStep.ERROR))
        assertFalse(TourCopy.waitsForUserAction(TourStep.PROVIDER_KEY))
    }
}
