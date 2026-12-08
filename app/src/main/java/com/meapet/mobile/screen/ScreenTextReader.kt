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

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.meapet.mobile.screen.whitelist.WhitelistMatch

/** 屏幕上一个文本块：内容 + 左上角坐标（用于按视觉顺序粗排）。 */
data class ScreenText(val text: String, val top: Int, val left: Int)

/**
 * 一次节点树遍历的同趟副产物（片 3）：文本块之外，另附白名单**判据信号**——
 * 全部非空 resource-id（已剥前缀归一）与全部非空 contentDescription（供前缀匹配）。
 * 判据与读文本同趟采集、零额外遍历成本（用户裁的形态判定信号来源）。
 */
data class ScreenNodeSignal(
    val texts: List<ScreenText>,
    val resourceIds: Set<String>,
    val descriptions: List<String>,
)

/**
 * 文本通道直读器（片 2a）——从无障碍节点树抽取当前屏幕文字。
 *
 * 只做「读节点里已有的文字」这一件事，不截屏、不 OCR（图像通道属片 2b）。
 * 是否调用本器由 [ScreenRecognitionController] 在总开关 + 黑名单闸 + 熄屏闸之后裁，
 * 本器本身不含隐私判定。
 *
 * 拆成两块是为了可测：
 * - [readFromRoot]：依赖 [AccessibilityNodeInfo] 的薄遍历适配器（真机跑）；
 * - [render]：纯函数（排序 + 去重 + 拼接），用普通 [ScreenText] 列表即可单测。
 */
object ScreenTextReader {

    /** 递归深度上限——防御异常深的树把栈打爆（正常界面远不到）。 */
    private const val MAX_DEPTH = 64

    /**
     * 从根节点遍历，收集所有非空 `text` 与 `contentDescription`。
     * 二者常同时存在时都收（`contentDescription` 往往是控件对文本的另一种表述，
     * 去重交给 [render]）。root 为 null（无活动窗口）返回空列表。
     */
    fun readFromRoot(root: AccessibilityNodeInfo?): List<ScreenText> = readSignalFromRoot(root).texts

    /**
     * 一次遍历同时产出文本块与白名单判据信号（[ScreenNodeSignal]）。
     * resource-id 经 [WhitelistMatch.normalizeId] 归一后去重收集；contentDescription 原样收供前缀匹配。
     */
    fun readSignalFromRoot(root: AccessibilityNodeInfo?): ScreenNodeSignal {
        val acc = Collector()
        walk(root, acc, 0)
        return ScreenNodeSignal(acc.texts, acc.ids, acc.descs)
    }

    private class Collector {
        val texts = ArrayList<ScreenText>()
        val ids = LinkedHashSet<String>()
        val descs = ArrayList<String>()
    }

    private fun walk(node: AccessibilityNodeInfo?, acc: Collector, depth: Int) {
        if (node == null || depth > MAX_DEPTH) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { acc.texts.add(ScreenText(it, rect.top, rect.left)) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { acc.texts.add(ScreenText(it, rect.top, rect.left)); acc.descs.add(it) }
        WhitelistMatch.normalizeId(node.viewIdResourceName?.toString())?.let { acc.ids.add(it) }
        for (i in 0 until node.childCount) {
            walk(node.getChild(i), acc, depth + 1)
        }
    }

    /**
     * 把文本块按视觉顺序（先上后左）粗排、按内容去重（保留首次出现）、换行拼接。
     * 纯函数，便于单测。空输入返回空串。
     */
    fun render(blocks: List<ScreenText>): String {
        if (blocks.isEmpty()) return ""
        val sorted = blocks.sortedWith(compareBy({ it.top }, { it.left }))
        val ordered = LinkedHashSet<String>()
        for (b in sorted) ordered.add(b.text)
        return ordered.joinToString("\n")
    }
}
