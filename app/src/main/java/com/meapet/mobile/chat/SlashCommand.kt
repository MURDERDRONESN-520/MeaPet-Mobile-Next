package com.meapet.mobile.chat

/**
 * 聊天输入框里的斜杠命令。
 *
 * **只做精确匹配**（用户 2026-11-05 原话：是「/compact」，不是「*compact*」）：
 * 一句正常聊天里出现 compact 这个词不能被当成命令——那会把用户想说的话吞掉，
 * 而且用户根本不知道为什么这句话没发出去。所以判据是"整条输入就是这条命令"，
 * 不是"输入里含有这个 token"。
 *
 * 大小写放宽（/Compact 也算）：手机键盘首字母自动大写是常态，
 * 这一维放宽不会把任何正常句子变成命令；而子串匹配会。
 */
object SlashCommand {

    /** 压缩当前对话上下文。 */
    const val COMPACT = "/compact"

    private val KNOWN = listOf(COMPACT)

    /** 整条输入（去首尾空白）是否正好是这条命令。 */
    fun matches(input: String, command: String): Boolean =
        input.trim().equals(command, ignoreCase = true)

    fun isCompact(input: String): Boolean = matches(input, COMPACT)

    /**
     * 是不是一条**已知**命令。用来把"打错了的命令"和"正常句子"分开：
     * 以 `/` 开头但不是任何已知命令时，宁可当普通话发给模型，也不要静默吞掉——
     * 静默吞掉会让人以为应用坏了。
     */
    fun isKnownCommand(input: String): Boolean {
        val t = input.trim()
        return t.startsWith("/") && KNOWN.any { t.equals(it, ignoreCase = true) }
    }
}
