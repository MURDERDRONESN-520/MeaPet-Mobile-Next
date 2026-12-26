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

package com.meapet.mobile.vision

import com.meapet.mobile.settings.ProviderStore
import com.meapet.mobile.settings.SettingsManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 统一路由的档位契约（阶段 2/3/4 的回归钉）。
 *
 * 识屏链逐条对照退役前的 `ScreenRouteTest`（四路径行为不变）；
 * 附件链钉闸语义映射（反证 R7）+ 用户指定权（attachment-local-view-choice，人裁 2026-12-20）：
 * 指定本机看（开关开 + VLM 就绪）→ LOCAL，压过目录放行；指定不活跃 → 目录放行直发；两者都没有 → CLOSED。
 */
class VisionRouterTest {

    private fun router(
        visionEnabled: Boolean,
        failCount: Int,
        probeChatModel: Boolean,
        twoModelChecked: Boolean,
        visionModel: String,
        localEnabled: Boolean,
        vlmReady: Boolean,
        catalogAcceptsImage: Boolean = true,
    ): VisionRouter {
        val sm = mock<SettingsManager>()
        wheneverBlocking { sm.isScreenVisionEnabled() }.thenReturn(visionEnabled)
        wheneverBlocking { sm.getScreenVisionFailCount() }.thenReturn(failCount)
        wheneverBlocking { sm.isScreenVisionChatModel() }.thenReturn(probeChatModel)
        wheneverBlocking { sm.isScreenVisionTwoModel() }.thenReturn(twoModelChecked)
        wheneverBlocking { sm.getScreenVisionModel() }.thenReturn(visionModel)
        wheneverBlocking { sm.isScreenLocalVisionEnabled() }.thenReturn(localEnabled)
        val ps = mock<ProviderStore>()
        whenever(ps.supportsImageInput("m")).thenReturn(catalogAcceptsImage)
        wheneverBlocking { sm.getModel() }.thenReturn("m")
        return VisionRouter(VisionCapability(sm, ps, { vlmReady }))
    }

    // ── 识屏链：与退役前 resolveScreenRoute 同形（OFF 折进 LOCAL＝老路径本地整套） ──

    @Test
    fun `识屏_伞关走本地`() {
        assertEquals(VisionDecision.LOCAL, router(false, 0, true, true, "vit", false, false).decide(VisionSource.SCREEN))
    }

    @Test
    fun `识屏_熔断压过云端档`() {
        assertEquals(
            VisionDecision.LOCAL,
            router(true, VISION_MAX_FAILURES, true, true, "qwen-vl", false, false).decide(VisionSource.SCREEN),
        )
    }

    @Test
    fun `识屏_探测通过走单模型`() {
        assertEquals(
            VisionDecision.CLOUD_UNIMODAL,
            router(true, 0, true, false, "", false, false).decide(VisionSource.SCREEN),
        )
    }

    @Test
    fun `识屏_单模型优先于两模型`() {
        assertEquals(
            VisionDecision.CLOUD_UNIMODAL,
            router(true, 0, true, true, "vit", false, false).decide(VisionSource.SCREEN),
        )
    }

    @Test
    fun `识屏_留着的旧模型名不悄悄切云端`() {
        assertEquals(
            VisionDecision.LOCAL,
            router(true, 0, false, false, "qwen-vl", true, true).decide(VisionSource.SCREEN),
        )
    }

    @Test
    fun `识屏_勾选加模型名走两模型`() {
        assertEquals(
            VisionDecision.CLOUD_TWO_MODEL,
            router(true, 0, false, true, "qwen-vl", false, false).decide(VisionSource.SCREEN),
        )
    }

    @Test
    fun `识屏_没有可用云端档走本地`() {
        assertEquals(VisionDecision.LOCAL, router(true, 0, false, false, "", false, false).decide(VisionSource.SCREEN))
        assertEquals(VisionDecision.LOCAL, router(true, 0, false, true, "  ", false, false).decide(VisionSource.SCREEN))
    }

    @Test
    fun `识屏_熔断未满保持云端档`() {
        assertEquals(
            VisionDecision.CLOUD_UNIMODAL,
            router(true, VISION_MAX_FAILURES - 1, true, false, "", false, false).decide(VisionSource.SCREEN),
        )
    }

    // ── 附件链：看不了图才算 CLOSED（local-vlm-image-input 的接法在此钉住） ──

    @Test
    fun `附件_未指定且目录放行走当前模型直发`() {
        assertEquals(
            VisionDecision.CLOUD_UNIMODAL,
            router(false, 0, false, false, "", false, false).decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `附件_指定本机看压过目录放行`() {
        // 人裁 2026-12-20「绑在『启用本地识图』上…同时管识屏和识图」：开关开 + VLM 就绪即指定本机看，
        // 即便目录放行当前模型可看，也落 LOCAL。
        assertEquals(
            VisionDecision.LOCAL,
            router(false, 0, false, false, "", true, true, catalogAcceptsImage = true)
                .decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `附件_指定了但VLM未就绪落目录放行`() {
        // 指定不可兑现（模型没导入）不拦附件：落能力判定，目录放行照旧直发（残留格 1 已裁——该状态 UI 上不可表达）。
        assertEquals(
            VisionDecision.CLOUD_UNIMODAL,
            router(false, 0, false, false, "", true, false, catalogAcceptsImage = true)
                .decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `附件_目录拦但本地VLM在场且用户开本地识图走本地`() {
        assertEquals(
            VisionDecision.LOCAL,
            router(false, 0, false, false, "", true, true, catalogAcceptsImage = false)
                .decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `附件_目录拦且本地识图未开则CLOSED`() {
        assertEquals(
            VisionDecision.CLOSED,
            router(false, 0, false, false, "", false, true, catalogAcceptsImage = false)
                .decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `附件_目录拦但VLM未就绪则CLOSED`() {
        assertEquals(
            VisionDecision.CLOSED,
            router(false, 0, false, false, "", true, false, catalogAcceptsImage = false)
                .decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `附件_不受识屏伞闸与熔断管辖`() {
        // 伞关 + 熔断满也不把附件图拦成 CLOSED——附件链与识屏链是两条判定（旧目录闸语义如此）。
        assertEquals(
            VisionDecision.CLOUD_UNIMODAL,
            router(false, VISION_MAX_FAILURES, false, false, "", false, false)
                .decide(VisionSource.ATTACHMENT),
        )
    }

    @Test
    fun `闸映射_放行是decide不是CLOSED的补集`() {
        // 钉 VM 闸改判后的映射：放行 ⇔ decide != CLOSED。
        val allow = { r: VisionRouter -> r.decide(VisionSource.ATTACHMENT) != VisionDecision.CLOSED }
        assertEquals(true, allow(router(true, 0, false, false, "", true, true)))
        assertEquals(false, allow(router(true, 0, false, false, "", false, false, catalogAcceptsImage = false)))
        // 熔断满也不拦附件（与上一钉互为对照）
        assertEquals(true, allow(router(true, VISION_MAX_FAILURES, true, true, "qwen-vl", false, false)))
    }
}
