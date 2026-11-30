package com.meapet.mobile.notes

import kotlinx.serialization.Serializable

/**
 * 一条待办/记事（notes-todo）。
 *
 * 完成状态**创建时二选一**（人裁）：[Kind.BOOLEAN] 勾选做了/没做，或 [Kind.FILL] 事后写一段"做了什么"。
 * 一条 note 同时带两种字段，用 [kind] 判别哪个有效——Room 好存、列表可混排（按类型分 tab 是后续增强）。
 *
 * 写入走单入口 [NoteStore.write]：**带 id = 更新已有，不带 = 新建**；不做内容匹配（避免改错条目）。
 */
@Serializable
data class NoteItem(
    /** 唯一标识；新建时由 [newId] 生成，更新时必填。 */
    val id: String,
    /** 记了什么（必填）。 */
    val content: String,
    /** 完成状态类型（创建时二选一，必填）。 */
    val kind: Kind,
    /** 布尔型：是否已完成；仅 [Kind.BOOLEAN] 有效。 */
    val done: Boolean = false,
    /** 开放回填型：事后填的"做了什么"；null=尚未回填。仅 [Kind.FILL] 有效。 */
    val filled: String? = null,
    /** 到点主动触达（选填，null=不提醒）。prompt 注入在请求时比对它。 */
    val remindAt: Long? = null,
    /** 上次已注入 prompt 的时间戳；非 null = 已提醒过，不重复注入（去重，systemUpdates 等价）。 */
    val promptInjectedAt: Long? = null,
    /** 记下的时间（自动，用户不改）。 */
    val createdAt: Long = System.currentTimeMillis(),
    /** 分类（选填，分类检索用）。 */
    val category: String? = null,
) {
    @Serializable
    enum class Kind { BOOLEAN, FILL }

    /** 这条是否已经"做完"（两种类型各自的完成判据）。 */
    val isDone: Boolean get() = when (kind) {
        Kind.BOOLEAN -> done
        Kind.FILL -> !filled.isNullOrBlank()
    }

    companion object {
        fun newId(): String = "n-${System.currentTimeMillis().toString(36)}-${kotlin.random.Random.nextInt(0x7fff).toString(36)}"
    }
}
