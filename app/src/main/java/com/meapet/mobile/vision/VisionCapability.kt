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

/**
 * 统一能力判定：把散在四处的真值源收进这一处读（人裁 2026-12-19）。
 *
 * 两套「模型能不能吃图」的语义**如实保留、不合并**（反证 R1：目录「未知不拦」vs 探测「未证实不走」）：
 * - 识屏链用探测结论 [chatModelSupportsScreenVision]（`VisionProbe` 落盘的勾选）；
 * - 附件链用目录声明 [currentModelAcceptsImageByCatalog]（provider 目录 `inputImage`，未知放行）。
 */
class VisionCapability(
    private val settingsManager: SettingsManager,
    private val providerStore: ProviderStore?,
    /** 本地 VLM 引擎就绪与否（AppContainer 懒建引擎，null = 未导入/构建失败）。 */
    private val vlmReadyProvider: () -> Boolean,
) {

    /** 识屏伞开关「启用识图」（同时管云端与本地两路）。 */
    fun screenVisionEnabled(): Boolean = settingsManager.isScreenVisionEnabled()

    /** 云端识图累计失败次数（熔断计数，两支共用——反证 R2）。 */
    fun cloudFailureCount(): Int = settingsManager.getScreenVisionFailCount()

    /** 探测结论：聊天模型自身能否识图（识屏单模型支的真值源）。 */
    fun chatModelSupportsScreenVision(): Boolean = settingsManager.isScreenVisionChatModel()

    /** 两模型支：只听勾选 + 模型名非空白（输入框留着的旧模型名不悄悄切云端，ScreenRoute.kt:92 语义）。 */
    fun twoModelSelected(): Boolean =
        settingsManager.isScreenVisionTwoModel() && settingsManager.getScreenVisionModel().isNotBlank()

    /**
     * 本地识图开关（用户意愿）——同时管识屏与聊天附件两条链（人裁 2026-12-20）。
     * 「就绪 → LOCAL」判的就是用户已开启本机看这一情形（人裁 2026-12-19）；
     * 附件链上它即「这颗附件指定由本机看」的载体（attachment-local-view-choice）。
     */
    fun localVisionEnabled(): Boolean = settingsManager.isScreenLocalVisionEnabled()

    fun vlmReady(): Boolean = vlmReadyProvider()

    /** 附件闸真值源：provider 目录 `inputImage`，目录里没有这个模型默认放行。 */
    fun currentModelAcceptsImageByCatalog(): Boolean =
        providerStore?.supportsImageInput(settingsManager.getModel()) ?: true
}
