/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.viewmodel


/**
 * 聊天事件——ViewModel 接收的用户操作。
 */
sealed interface ChatEvent {
    /** 发送消息。 */
    data class SendMessage(val content: String) : ChatEvent

    /**
     * 附件输入（attachment-input）：选文件器回来的 URI，VM 落盘后进待发 chip 行。
     */
    data class AddAttachment(val uri: android.net.Uri) : ChatEvent

    /** 从待发 chip 行移除一个附件（删除待发的那颗 chip，不是删历史）。 */
    data class RemoveAttachment(val refId: String) : ChatEvent

    /** 更新输入框文本。 */
    data class UpdateInput(val text: String) : ChatEvent

    /** 请求跳回聊天页（系统文本气泡入口在非聊天页触发时用）。 */
    data object OpenChat : ChatEvent

    /** 系统文本气泡「和 MeaPet 说说」：跳回聊天页并强制进档2（浮现档有输入框，档1看不到）。 */
    data object OpenChatTier2 : ChatEvent

    /** 清除对话历史。 */
    data object ClearConversation : ChatEvent

    /**
     * 压缩上下文（/compact 与三点菜单里的「compact」都走这里）：
     * 把旧对话压成一条前情摘要替换掉，最近几轮原样留着，被替换的原文留一份可回退副本。
     */
    data object CompactContext : ChatEvent

    /** 清除记忆。 */

    /** 打开记忆查看对话框。 */

    /** 关闭记忆查看对话框。 */

    /** 删除单条记忆。 */


    /** 人工修改一条记忆——内容/类型/重要性可编，id/keywords/访问记录原样保留。 */

    /** 重新发送上一条消息（失败后重试）。 */
    data object RetryLastMessage : ChatEvent

    /** 重发**指定**那条用户消息（失败气泡上的重试；id 由 UI 给，不再"猜最后一条"）。 */
    data class RetryMessage(val id: String) : ChatEvent

    /**
     * 重新生成：挂在最新一条气泡下的按键。
     *
     * 目标是助手回复时，找到它对应的那句提问、丢掉旧回复后重发；
     * 目标本身就是**发送失败的那句提问**时（这一版失败不再回滚，它会留在列表里当最新一条），
     * 「重新生成」就是把这句重发一次——不能往回找上一条提问，那是另一句话。
     */
    data class Regenerate(val messageId: String) : ChatEvent

    /** 撤回一条消息（连同它引发的回复一起从历史与显示里移除）。 */
    data class RecallMessage(val id: String) : ChatEvent

    /** 批量撤回多选模式里选中的若干条。 */
    data class RecallMessages(val ids: List<String>) : ChatEvent

    /**
     * /rewind：从最近第 [fromLast] 条提问起撤回（连同它引发的回复）。
     * fromLast=1 即撤回最近一轮。
     */
    data class Rewind(val fromLast: Int) : ChatEvent

    /** /export：把会话原文经 SAF 写成一份 JSON（用户自选落点）。 */
    data class Export(val uri: android.net.Uri) : ChatEvent

    /**
     * 修改一条消息的正文——**只改，不重发**（用户 2026-11-05 第 6 格）。
     *
     * 提问与回复都能改：改回复的场合是模型说错了、用户想把它纠正成正确说法留在历史里，
     * 那不需要一次新的请求；重发是「重新生成」那一格的事，两件事不搅在一起。
     */
    data class EditMessage(val id: String, val content: String) : ChatEvent

    /** 清除错误。 */
    data object DismissError : ChatEvent

    /**
     * 打断在途生成（cancel-interrupted-transcript，人裁 2026-12-05）：
     * 键盘 Esc 或点击生成中的转圈。半截正文以 interrupted 档保留，提问不标失败。
     */
    data object InterruptTurn : ChatEvent

    /** 打开全屏对局页（组件点按或 /命令，人裁 2026-11-09 两路入口）。 */
    data class OpenGame(val type: com.meapet.mobile.game.GameType) : ChatEvent

    /** 退出对局页（引擎留在宿主里，回来续战）。 */
    data object CloseGame : ChatEvent

    /** 清除记忆信息提示（Snackbar 已显示）。 */
    data object DismissMemoryInfo : ChatEvent

    /** 启动静默检测更新提示已展示。 */
    data object DismissUpdateNotice : ChatEvent

    /** 识屏失败提示（如云端识图失败已回退本地）已展示。 */
    data object DismissNotice : ChatEvent
}
