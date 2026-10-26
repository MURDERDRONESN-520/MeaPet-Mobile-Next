package com.meapet.mobile.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** 屏幕上一个文本块：内容 + 左上角坐标（用于按视觉顺序粗排）。 */
data class ScreenText(val text: String, val top: Int, val left: Int)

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
    fun readFromRoot(root: AccessibilityNodeInfo?): List<ScreenText> {
        val out = ArrayList<ScreenText>()
        walk(root, out, 0)
        return out
    }

    private fun walk(node: AccessibilityNodeInfo?, out: MutableList<ScreenText>, depth: Int) {
        if (node == null || depth > MAX_DEPTH) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { out.add(ScreenText(it, rect.top, rect.left)) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { out.add(ScreenText(it, rect.top, rect.left)) }
        for (i in 0 until node.childCount) {
            walk(node.getChild(i), out, depth + 1)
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
