package com.meapet.mobile.memory.tools

import com.meapet.mobile.memory.MemoryItem

/**
 * 一个 turn 内工具产生的记忆变更（暂存后一次落库）。
 *
 * 由工具执行器累积、整个 turn 成功后交给 `MemoryManager.applyToolChanges`；失败/取消
 * 直接丢弃，不落库。`deletedItems` 是**删除前**的条目快照，作为 UI 撤销的墓碑。
 */
data class PendingMemoryChanges(
    val upserts: List<MemoryItem> = emptyList(),
    val deletes: List<String> = emptyList(),
    val deletedItems: List<MemoryItem> = emptyList()
) {
    val isEmpty: Boolean get() = upserts.isEmpty() && deletes.isEmpty()
}
