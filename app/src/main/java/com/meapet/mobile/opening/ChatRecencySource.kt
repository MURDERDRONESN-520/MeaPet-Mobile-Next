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

package com.meapet.mobile.opening

import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import java.time.LocalDate
import java.time.ZoneId

/**
 * 近期聊天上下文素材源（self-initiative A2 接入位，I2 已裁 2026-12-27「照着人脑做」）。
 *
 * 新鲜度 = **三重窗**（提案 A2 全文在册）：
 * 1. 最近 [maxMessages] 条（人脑工作记忆 4±1 组块带；按消息条数近似「约三轮问答」，
 *    与 ChatService 上下文摘要的刻度一致）；
 * 2. 距最后一轮 ≤ [maxAgeMs]（行业会话锚 30min + 遗忘曲线 58%→44% 区间）；
 * 3. 未跨事件边界——边界信号现取 = [lastBoundaryMs]（AppLaunch 回归，由消费侧在事件到达时记录）：
 *    最后一轮早于上次 AppLaunch 的不采（那段聊完用户已经「换场」过；Zacks 事件分割理论：
 *    概念边界的截断效力强于时间流逝）。
 *
 * **越界不删除、只降级**：不采的旧内容退出近因素材层，仍留在对话历史与既有 memory/knowledge
 * 系统——本类不写任何状态、不兼任事件级长时层。
 *
 * 语义级话题切换检测登记不取（过度设计候选，反证 6 实测暴露缺口再议）。
 *
 * 注册进 [OpeningSourceRegistry] 即天然两消费者：开场白 + talkNow（反证 4/5 钉「聚合文件零改动」）。
 * 归 opening 包 = 素材层模块成员，与 DateTimeSource/TodayTodosSource 同列；消费侧（initiative）
 * 通过注入的边界供应者与时钟接进来，不反向依赖。
 */
class ChatRecencySource(
    private val conversationManager: ConversationManager,
    /** 轮数窗（按消息条数近似）。默认 6 条 = 3 对 user+assistant（4±1 组块带内）。 */
    private val maxMessages: Int = 6,
    /** 时间窗：距最后一轮不得超过它。默认 30min（I2 三重窗的时间格）。 */
    private val maxAgeMs: Long = 30L * 60_000L,
    /** 事件边界供应者：上次 AppLaunch 的时刻（epoch 毫秒；null = 本进程内没发生过）。
     *  最后一轮早于它的整段不采。注入供应者让消费侧掌握边界，本类不订阅事件。 */
    private val lastBoundaryMs: () -> Long? = { null },
    /** 可注入时钟（单测钉死）。 */
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    /** 单条进素材的截断上限：近因是「提示」不是「整段转录」，过长会吃掉生成侧预算。 */
    private val perMessageChars: Int = 200,
) : OpeningContextSource {

    override val id = "chat_recency"

    override suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet> {
        val messages = conversationManager.getMessages()
            .filter { it.role == ChatRole.user || it.role == ChatRole.assistant }
            // injected（识屏塞入的屏幕文本）、summary（/compact 摘要）、failed（没送达的）、
            // streaming 中的都不算「聊过的话」。
            .filter { !it.injected && !it.summary && !it.failed && !it.isStreaming }
            .takeLast(maxMessages)
        if (messages.isEmpty()) return emptyList()

        val last = messages.last().timestamp
        val now = nowMs()
        // 时间窗：超过窗口的近因已降级——不采（降级 ≠ 删除：历史与 memory 层仍在）。
        if (now - last > maxAgeMs) return emptyList()
        // 事件边界：最后一轮早于上次 AppLaunch 的不采（用户换过场，这段不再是「刚才」）。
        lastBoundaryMs()?.let { boundary -> if (last < boundary) return emptyList() }

        val rendered = messages.mapNotNull { m ->
            val who = if (m.role == ChatRole.user) "用户" else "桌宠"
            val text = m.content.trim().replace('\n', ' ').take(perMessageChars)
            if (text.isEmpty()) null else "$who：$text"
        }
        if (rendered.isEmpty()) return emptyList()
        return listOf(OpeningSnippet(label = "刚才的聊天", text = rendered.joinToString("；")))
    }
}
