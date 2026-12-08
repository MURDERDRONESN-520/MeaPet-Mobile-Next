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
