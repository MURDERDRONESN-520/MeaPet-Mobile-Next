/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.chat

import com.meapet.mobile.i18n.AiLanguage
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 当前时间上下文。
 *
 * 模型本身没有时钟，用户问「现在几点 / 今天星期几」时只能瞎猜或者说自己不知道。
 * 每轮请求把设备当前时间拼进 system prompt，模型即可如实回答。
 *
 * 时间随每轮请求变化，因此**不写入会话历史**；也不放在首条 system 消息里，
 * 而是与相关回忆一起压到对话历史之后的尾部消息中——否则它每轮一变，
 * 排在它后面的协议说明与全部历史就都无法命中服务端的 prefix cache。
 *
 * i18n L4-C（#175）：星期名与标签按 AI 语种出文（en 走英文星期名，
 * ja 走「（日本語の曜日）」）。数字日期与时区段是跨语言约定俗成，不译。
 */
object TimeContext {

    // 每语言一个 formatter（懒建，纯 JVM 无 Context）
    private val formatters: Map<AiLanguage, DateTimeFormatter> = mapOf(
        AiLanguage.ZH to DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEEE", Locale.CHINA),
        AiLanguage.EN to DateTimeFormatter.ofPattern("yyyy-MM-dd hh:mm a EEEE", Locale.ENGLISH),
        AiLanguage.JA to DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEEE", Locale.JAPAN),
    )

    private fun header(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "【当前时间】"
        AiLanguage.EN -> "[Current time] "
        AiLanguage.JA -> "【現在時刻】"
    }

    /**
     * 生成时间说明文本。
     *
     * @param now 当前时间（含时区），默认取设备时钟与系统时区；测试可注入固定值
     * @param lang AI 语种（i18n L4-C），决定星期名与标签语言
     */
    fun describe(now: ZonedDateTime = ZonedDateTime.now(), lang: AiLanguage = AiLanguage.ZH): String {
        // 同时给出时区 id 与 UTC 偏移：模型换算跨时区问题时用得上
        val offset = now.offset.id.let { if (it == "Z") "+00:00" else it }
        return "${header(lang)}${now.format(formatters.getValue(lang))}（${now.zone.id}，UTC$offset）"
    }
}
