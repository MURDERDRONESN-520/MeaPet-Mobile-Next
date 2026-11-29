package com.meapet.mobile.chat.pipeline

/** PromptAssembler 默认实现：人设 + 工具 hint + 记忆段装配（声明 → 装配）。 */
class DefaultPromptAssembler : PromptAssembler {
    override fun assemble(base: String, toolHint: String?, memory: String?): String = buildString {
        append(base)
        toolHint?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
        memory?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
    }

    /**
     * systemUpdates：对比上次已提交的 system，返回需追加的段落。
     * 当前实现：首次返回完整 prompt，后续无新增段落（无增量更新场景）。
     */
    override fun systemUpdates(base: String, previous: String?): List<String> =
        if (previous == null) listOf(base) else emptyList()
}
