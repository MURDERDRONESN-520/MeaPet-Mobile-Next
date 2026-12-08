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

package com.meapet.mobile.notes

/**
 * 到点提醒的 prompt 注入（notes-todo「给 AI 看的」一面）。
 *
 * 判定口径（人裁）：**请求时**用当前时间比对 note.remindAt，取「到点了 AND 未完成 AND 尚未注入过」的 note
 * （"当天到期但未提过"的兜底也在这里——只要到点且没注入过就算，不限制当天，避免跨天漏提醒）。
 * 注入后回写 [NoteItem.promptInjectedAt] 去重，不会每轮对话重复提醒同一条。
 *
 * 不注入全量待办——那是 daily-opening-story 的生成素材，职责分开。
 */
class NoteReminder(private val store: NoteStore) {

    /** 取到点未做且未提醒过的 note（不写状态）。 */
    suspend fun due(now: Long = System.currentTimeMillis()): List<NoteItem> =
        store.all().filter { note ->
            !note.isDone && note.remindAt != null && note.remindAt!! <= now && note.promptInjectedAt == null
        }

    /**
     * 生成要注入 system prompt 的文本；**并回写注入时间**（调用方在请求构造时调一次）。
     * @return 空串 = 本轮无到点提醒，不注入。
     */
    suspend fun inject(now: Long = System.currentTimeMillis()): String {
        val due = due(now)
        if (due.isEmpty()) return ""
        due.forEach { note -> store.write(note.copy(promptInjectedAt = now)) }
        return buildString {
            appendLine("【待办提醒】以下是到点未完成的事项，请在回复中自然地提醒用户：")
            due.forEach { n ->
                appendLine("- ${n.content}" + (n.category?.let { "（$it）" } ?: ""))
            }
        }.trim()
    }
}
