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

/** 云端识图累计失败达到这个数就不再逐次试探云端，彻底转本地。 */
const val VISION_MAX_FAILURES = 3

/**
 * 统一路由：回答「这台机器、这个模型，这张图由谁看」。
 *
 * 人裁 2026-12-19：
 * - 真值源**按当前模型能力判**，不按 provider 目录声明判（目录声明降为附件链的一项输入）；
 * - 「画面通道二选一」裁的是**不能同时选择两个**——UI 层做勾选联动（互斥三 helper 留在设置层），
 *   这里只保证**产出的档位单值互斥**，不重判互斥、不并行两档；
 * - 「本地 VLM 就绪 → LOCAL」判的就是「用户开启了本地识图」这一情形：用户选择是判定前提，
 *   就绪态不越权替用户开通道。
 */
class VisionRouter(private val capability: VisionCapability) {

    fun decide(source: VisionSource): VisionDecision = when (source) {
        VisionSource.SCREEN -> decideScreen()
        VisionSource.ATTACHMENT -> decideAttachment()
    }

    /**
     * 识屏链：档位与退役前的 `resolveScreenRoute` 逐条同形（OFF 档由调用方的读/不读闸承担，
     * 这里把「没启用识图」折进 LOCAL——它正是老路径的本地整套）。
     */
    private fun decideScreen(): VisionDecision {
        if (!capability.screenVisionEnabled()) return VisionDecision.LOCAL
        if (capability.cloudFailureCount() >= VISION_MAX_FAILURES) return VisionDecision.LOCAL
        if (capability.chatModelSupportsScreenVision()) return VisionDecision.CLOUD_UNIMODAL
        if (capability.twoModelSelected()) return VisionDecision.CLOUD_TWO_MODEL
        return VisionDecision.LOCAL
    }

    /**
     * 附件链：看不了图才算 CLOSED。**用户指定在前**（attachment-local-view-choice，人裁 2026-12-20
     * 「绑在『启用本地识图』上不就解决了，同时管识屏和识图」）：开着本地识图 = 已指定「我的附件图由本机看」，
     * 指定可兑现（VLM 就绪）即 LOCAL，压过目录放行；指定不活跃（没开或模型不在场）落能力判定——
     * 目录放行 → 直发当前模型；两边都看不了才 CLOSED。
     */
    private fun decideAttachment(): VisionDecision {
        if (capability.localVisionEnabled() && capability.vlmReady()) return VisionDecision.LOCAL
        if (capability.currentModelAcceptsImageByCatalog()) return VisionDecision.CLOUD_UNIMODAL
        return VisionDecision.CLOSED
    }
}
