package com.meapet.mobile.chat.pipeline

/** 只积累有限的可见草稿；完成回复仍由独立的结果聚合器处理。 */
internal class StreamingTextPreview(
    private val publish: (String?) -> Unit,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val buffer = StringBuilder()
    private var previous: String? = null
    private var lastPublishedAt: Long? = null
    private var fenced = false

    fun append(delta: String) {
        if (fenced || buffer.length >= MAX_PREVIEW_CHARS || delta.isEmpty()) return
        buffer.append(delta, 0, minOf(delta.length, MAX_PREVIEW_CHARS - buffer.length))
        val now = nowNanos()
        if (lastPublishedAt?.let { now - it < UPDATE_INTERVAL_NANOS } == true) return

        val text = buffer.toString()
        val fenceStart = memoryFence.find(text)?.range?.first
        if (fenceStart != null) fenced = true
        // 暂扣可能被下一个增量补全的围栏，防止中间状态短暂显示内部记忆块。
        val end = fenceStart ?: partialMemoryFenceStart(text)
        val visible = text.substring(0, end).trimEnd().takeIf(String::isNotBlank)
        if (visible != previous) {
            previous = visible
            lastPublishedAt = now
            publish(visible)
        }
    }

    fun clear() {
        if (previous != null) publish(null)
    }

    private fun partialMemoryFenceStart(text: String): Int {
        val fenceStart = text.lastIndexOf("```")
        if (fenceStart >= 0) {
            val tail = text.substring(fenceStart + 3).trimStart(' ', '\t')
            if ("memory-ops".startsWith(tail, ignoreCase = true)) return fenceStart
        }
        return when {
            text.endsWith("``") -> text.length - 2
            text.endsWith('`') -> text.length - 1
            else -> text.length
        }
    }

    private companion object {
        val memoryFence = Regex("```[ \\t]*memory-ops", RegexOption.IGNORE_CASE)
        const val MAX_PREVIEW_CHARS = 24_000
        const val UPDATE_INTERVAL_NANOS = 48_000_000L
    }
}
