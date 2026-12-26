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

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.vision.VisionDecision
import com.meapet.mobile.vision.VisionService
import com.meapet.mobile.vision.VisionSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 一次「识屏并发送」的结果。 */
sealed interface ScreenAskOutcome {
    /** 已发出并拿到回复。[fellBackLocal]＝云端失败后这一次落到了本地整套。 */
    data class Replied(
        val userMessage: ChatMessage,
        val assistant: ChatMessage,
        val fellBackLocal: Boolean,
    ) : ScreenAskOutcome

    /** 没读成（闸拒/空屏/取帧失败已回退仍空）——调用方按原句或提示自行处理。 */
    data class NotRead(val read: ScreenRead) : ScreenAskOutcome

    /** 读到了但发送失败。 */
    data class Failed(val error: Throwable) : ScreenAskOutcome
}

/**
 * 识屏触发后的「读 → 组装 → 发送」编排（片 6′），两条触发通路（聊天页关键词、悬浮菜单）共用。
 *
 * 路由由 [VisionService.decide]（识图模块统一入口）决定：
 * - `LOCAL` ⇒ 本地分支（读节点 + 可选 OCR），消息用 [ScreenRecognitionController.buildScreenMessage]
 * - `CLOUD_UNIMODAL` ⇒ 整屏图 + 文本一次发给主模型（图只活这一轮）
 * - `CLOUD_TWO_MODEL` ⇒ 识图模型先出描述，再把描述交给主模型
 *
 * 「没启用识图」在统一判定里也归 LOCAL（与老 `ScreenRoute.OFF` 走同一条本地整套路径），
 * 读/不读的隐私闸仍由 [ScreenRecognitionController] 的 precheck 承担——路由不管隐私面。
 *
 * 云端失败的处理是**这一次**落本地并提出重发；三次熔断由失败计数 + 路由负责，不在这里判。
 */
class ScreenAskFlow(
    private val controller: ScreenRecognitionController,
    private val chatService: ChatService,
    private val visionService: VisionService,
) {

    suspend fun askAndSend(userMessage: ChatMessage, ask: String?): ScreenAskOutcome =
        when (visionService.decide(VisionSource.SCREEN)) {
            VisionDecision.CLOUD_UNIMODAL -> cloudSingle(userMessage, ask)
            VisionDecision.CLOUD_TWO_MODEL -> cloudTwoModel(userMessage, ask)
            VisionDecision.LOCAL, VisionDecision.OCR_ONLY, VisionDecision.CLOSED ->
                local(userMessage, ask, fellBack = false)
        }

    private suspend fun local(userMessage: ChatMessage, ask: String?, fellBack: Boolean): ScreenAskOutcome {
        val read = readScreen()
        if (read !is ScreenRead.Ok) return ScreenAskOutcome.NotRead(read)
        val msg = userMessage.copy(
            content = ScreenRecognitionController.buildScreenMessage(read.text, ask),
            injected = true,
        )
        return chatService.sendMessage(msg).fold(
            onSuccess = { (u, a) -> ScreenAskOutcome.Replied(u, a, fellBack) },
            onFailure = { ScreenAskOutcome.Failed(it) },
        )
    }

    private suspend fun cloudSingle(userMessage: ChatMessage, ask: String?): ScreenAskOutcome {
        val read = readScreenVision()
        // 取帧失败不算"云端拒绝"——直接落本地，不记失败次数（那是设备/系统问题）。
        if (read == ScreenRead.CaptureFailed) return local(userMessage, ask, fellBack = true)
        if (read !is ScreenRead.Vision) return ScreenAskOutcome.NotRead(read)

        val msg = userMessage.copy(
            content = ScreenRecognitionController.buildVisionMessage(ask, read.sceneNote),
            injected = true,
        )
        return chatService.sendMessage(msg, read.dataUrl).fold(
            onSuccess = { (u, a) -> ScreenAskOutcome.Replied(u, a, fellBackLocal = false) },
            onFailure = {
                // 这一次落本地整套重发；失败计数已在 ChatService 里 +1。
                local(userMessage, ask, fellBack = true)
            },
        )
    }

    private suspend fun cloudTwoModel(userMessage: ChatMessage, ask: String?): ScreenAskOutcome {
        val read = readScreenVision()
        if (read == ScreenRead.CaptureFailed) return local(userMessage, ask, fellBack = true)
        if (read !is ScreenRead.Vision) return ScreenAskOutcome.NotRead(read)

        // 两模型描述支已迁 vision/readers/CloudTwoModelReader（阶段 5）；未装配（旧容器）落本地。
        val reader = visionService.cloudTwoModel ?: return local(userMessage, ask, fellBack = true)
        val described = reader.describe(read.dataUrl, ask)
        val description = described.getOrElse { return local(userMessage, ask, fellBack = true) }
        val msg = userMessage.copy(
            content = ScreenRecognitionController.buildVisionDescriptionMessage(description, ask, read.sceneNote),
            injected = true,
        )
        return chatService.sendMessage(msg).fold(
            onSuccess = { (u, a) -> ScreenAskOutcome.Replied(u, a, fellBackLocal = false) },
            onFailure = { ScreenAskOutcome.Failed(it) },
        )
    }

    private suspend fun readScreen(): ScreenRead = withContext(Dispatchers.Default) { controller.readScreen() }

    private suspend fun readScreenVision(): ScreenRead =
        withContext(Dispatchers.Default) { controller.readScreenVision() }
}
