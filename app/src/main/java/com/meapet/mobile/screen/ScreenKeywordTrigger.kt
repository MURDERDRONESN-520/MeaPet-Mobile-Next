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

/**
 * 识屏关键词触发判据（片 2a：聊天页「你看\*屏幕上」）。
 *
 * 采用提案原样口径 K2（真机实测精确 53% / 召回 75%，见提案 §2 正证 16）：
 * 「你看」在前，其后任意距离出现「屏幕上」即命中——不要求紧邻，也不加意图词尾闸。
 *
 * 已知边界（提案如实记）：「屏幕上」的**物理屏义**（脏了/亮度/裂纹）与**内容屏义**
 * （写的什么/是什么）在表层同构，任何子集规则都分不开——FP↔FN 只能换、不能同时归零。
 * 因此这一判据是**尽力而为的增强**，不是硬契约：命中后若实际读不到（黑名单/熄屏/未连接/空），
 * 调用方按原句照常发送，不误报成「读到了东西」。更严格的 K4（屏幕上+意图词，83%/83%）
 * 留作后续可调口径，本片按提案原样 K2 落。
 */
object ScreenKeywordTrigger {

    private const val HEAD = "你看"
    private const val TAIL = "屏幕上"

    /** 命中「你看……屏幕上」即为真。空/空白输入返回假。 */
    fun isTrigger(text: String): Boolean {
        val head = text.indexOf(HEAD)
        if (head < 0) return false
        return text.indexOf(TAIL, head + HEAD.length) >= 0
    }
}
