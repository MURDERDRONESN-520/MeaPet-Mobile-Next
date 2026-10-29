package com.meapet.mobile.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/** 片 6′ 四态路由：配置事实决定档位，熔断压过一切云端档。 */
class ScreenRouteTest {

    @Test
    fun visionOff_isOff_regardlessOfOtherFacts() {
        assertEquals(
            ScreenRoute.OFF,
            resolveScreenRoute(false, true, true, "vit", 0),
        )
        assertEquals(
            ScreenRoute.OFF,
            resolveScreenRoute(false, false, false, "", 9),
        )
    }

    @Test
    fun chatModelSupportsVision_isUnimodal() {
        assertEquals(
            ScreenRoute.CLOUD_UNIMODAL,
            resolveScreenRoute(true, true, false, "", 0),
        )
    }

    @Test
    fun unimodalWinsOverTwoModel_whenBothConfigured() {
        assertEquals(
            ScreenRoute.CLOUD_UNIMODAL,
            resolveScreenRoute(true, true, true, "vit", 2),
        )
    }

    @Test
    fun leftoverModelName_alone_doesNotRouteToCloud() {
        // 用户点名：输入框里留着一个旧模型名，不该悄悄把流程切到云端——两模型支只认勾选。
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(true, false, false, "qwen-vl", 0),
        )
    }

    @Test
    fun visionModelConfigured_isTwoModel() {
        assertEquals(
            ScreenRoute.CLOUD_TWO_MODEL,
            resolveScreenRoute(true, false, true, "qwen-vl", 0),
        )
    }

    @Test
    fun noCloudCapability_isLocal() {
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(true, false, false, "", 0),
        )
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(true, false, true, "  ", 0),
        )
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(true, false, true, null, 0),
        )
    }

    @Test
    fun failuresAtThreshold_forceLocal_evenIfCloudConfigured() {
        assertEquals(
            ScreenRoute.LOCAL,
            resolveScreenRoute(true, true, true, "qwen-vl", SCREEN_VISION_MAX_FAILURES),
        )
    }

    @Test
    fun failuresBelowThreshold_keepCloudRoute() {
        assertEquals(
            ScreenRoute.CLOUD_UNIMODAL,
            resolveScreenRoute(true, true, false, "", SCREEN_VISION_MAX_FAILURES - 1),
        )
    }
}
