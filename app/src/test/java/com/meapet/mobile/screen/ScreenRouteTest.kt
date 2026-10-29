package com.meapet.mobile.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/** 片 6′ 四态路由：配置事实决定档位，熔断压过一切云端档。 */
class ScreenRouteTest {

    @Test
    fun visionOff_isOff_regardlessOfOtherFacts() {
        assertEquals(
            ScreenRoute.OFF,
            resolveScreenRoute(visionEnabled = false, chatVisionSupports = true, visionModel = "vit", failureCount = 0),
        )
        assertEquals(
            ScreenRoute.OFF,
            resolveScreenRoute(visionEnabled = false, chatVisionSupports = false, visionModel = "", failureCount = 9),
        )
    }

    @Test
    fun chatModelSupportsVision_isUnimodal() {
        assertEquals(
            ScreenRoute.CLOUD_UNIMODAL,
            resolveScreenRoute(visionEnabled = true, chatVisionSupports = true, visionModel = "", failureCount = 0),
        )
    }

    @Test
    fun unimodalWinsOverTwoModel_whenBothConfigured() {
        assertEquals(
            ScreenRoute.CLOUD_UNIMODAL,
            resolveScreenRoute(visionEnabled = true, chatVisionSupports = true, visionModel = "vit", failureCount = 2),
        )
    }

    @Test
    fun visionModelConfigured_isTwoModel() {
        assertEquals(
            ScreenRoute.CLOUD_TWO_MODEL,
            resolveScreenRoute(visionEnabled = true, chatVisionSupports = false, visionModel = "qwen-vl", failureCount = 0),
        )
    }

    @Test
    fun noCloudCapability_isLocal() {
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(visionEnabled = true, chatVisionSupports = false, visionModel = "", failureCount = 0),
        )
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(visionEnabled = true, chatVisionSupports = false, visionModel = "  ", failureCount = 0),
        )
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(visionEnabled = true, chatVisionSupports = false, visionModel = null, failureCount = 0),
        )
    }

    @Test
    fun failuresAtThreshold_forceLocal_evenIfCloudConfigured() {
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(
                visionEnabled = true,
                chatVisionSupports = true,
                visionModel = "qwen-vl",
                failureCount = SCREEN_VISION_MAX_FAILURES,
            ),
        )
    }

    @Test
    fun failuresBelowThreshold_keepCloudRoute() {
        assertEquals(
            ScreenRoute.CLOUD_UNIMODAL,
            resolveScreenRoute(
                visionEnabled = true,
                chatVisionSupports = true,
                visionModel = "",
                failureCount = SCREEN_VISION_MAX_FAILURES - 1,
            ),
        )
    }
}
