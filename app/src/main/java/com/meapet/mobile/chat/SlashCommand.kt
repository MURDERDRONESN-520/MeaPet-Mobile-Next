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

package com.meapet.mobile.chat

import androidx.annotation.StringRes
import com.meapet.mobile.R

/**
 * 聊天输入框里的斜杠命令表 + 判定。
 *
 * **只做精确匹配**（用户 2026-11-05 原话：是「/compact」，不是「*compact*」）：
 * 一句正常聊天里出现 compact 这个词不能被当成命令——那会把用户想说的话吞掉，
 * 而且用户根本不知道为什么这句话没发出去。所以判据是"整条输入就是这条命令"，
 * 不是"输入里含有这个 token"。
 *
 * 大小写放宽（/Compact 也算）：手机键盘首字母自动大写是常态，
 * 这一维放宽不会把任何正常句子变成命令；而子串匹配会。
 *
 * 反过来，以 `/` 开头但不是任何已知命令时，宁当普通话发给模型，
 * 也不静默吞掉——静默吞掉会让人以为应用坏了（isKnownCommand 原判）。
 *
 * 命令不是话：命令提交不发进模型、不入历史，只清掉输入框并执行。
 *
 * 命令名是**字面量、不本地化**（同 /compact 口径，且已定为全英文）；**帮助文案**在
 * 批 E 资源化——[Entry] 只带资源 id，由弹层（唯一消费者）在展示时解析。
 * 所以中文说明配英文命令是有意为之，不是漏迁。
 */
object SlashCommand {

    /** 预览弹层用的一条命令条目（形状对齐 dsh-tui 的 SlashCommand）。 */
    data class Entry(
        val name: String,
        @StringRes val descriptionRes: Int,
        /** 补全回填后提示的参数槽（如「(条数)」）；无参数命令给 null。 */
        @StringRes val argumentHintRes: Int? = null
    )

    /** 压缩当前对话上下文。 */
    const val COMPACT = "/compact"

    /** 管理供应商（multi-provider：打开设置→供应商页）。 */
    const val PROVIDER = "/provider"

    /** 选择当前模型（model-switching：无参开分组列表，/model p/m 直接切换）。 */
    const val MODEL = "/model"

    /** 清空当前对话（与右上角菜单「清空对话」同一动作）。 */
    const val CLEAR = "/clear"

    /** 查看与编辑日记（与右上角菜单「日记」同一动作，同开一页）。 */
    const val DIARY = "/diary"

    /** 查看好感度关系曲线（与右上角菜单「关系」同一动作，同开一页）。 */
    const val AFFECTION = "/affection"

    /** 查看记事本（menu-to-widget-entry：记事本此前没有斜杠入口，人裁 2026-12-06 补上，同 diaryOpenRequest 口径）。 */
    const val NOTES = "/notes"

    /** 重发上一条提问（与失败气泡上的重试同路）。 */
    const val RETRY = "/retry"

    /** 回退：从最近第 N 条提问起撤回（默认 1 条），一并清掉它引发的回复。 */
    const val REWIND = "/rewind"

    /** 导出对话原文：SAF 落一份 JSON（与导出包里聊天类同一形态）。 */
    const val EXPORT = "/export"

    /** 查看当前上下文用量（估算值）。 */
    const val CONTEXT = "/context"

    // 五款棋直接进入（人裁 2026-11-09：不摆组件也想开一局走 /命令）。
    // 命令名一律英文（人 2026-11-15 裁「中文的 /命令改成英文，以符合用户习惯」）：
    // 斜杠命令这一层是「主流 Agent」的键入面，中英混排会让手打的人去猜哪一种写法有效。
    // 说明文案仍是本地化的（开一局五子棋 / Start a game of Gomoku），变的只有命令字面。
    const val GOMOKU = "/gomoku"
    const val XIANGQI = "/xiangqi"
    const val LUDO = "/ludo"
    const val GO = "/go"
    const val CHESS = "/chess"

    /**
     * 退出整个 APP（应用内逃生通道，人 2026-11-19 立）：Activity 结束 + 悬浮服务停掉。
     * 与「缩回悬浮宠」（moveTaskToBack）不是一回事——那只是最小化，进程还活着。
     */
    const val QUIT = "/quit"

    private val KNOWN = listOf(PROVIDER, MODEL, COMPACT, CLEAR, DIARY, NOTES, RETRY, REWIND, EXPORT, CONTEXT, GOMOKU, XIANGQI, LUDO, GO, CHESS, QUIT)

    /**
     * 预览列表：从统一能力注册表过滤出 SLASH 类且可见的命令，按下方 ALL 的顺序展示。
     * 收编（plugin-system）：入口真值在 CapabilityRegistry；这里只保留展示所需文案，
     * 增删入口须先改注册表，避免三处各自硬编码（人裁 2026-11-15「收编三处是必须的」）。
     * 核心命令 locked=true 恒可见——DLC 开关关不掉核心功能。
     */
    private val ALL = listOf(
        Entry(PROVIDER, R.string.slash_desc_provider),
        Entry(MODEL, R.string.slash_desc_model, R.string.slash_hint_model),
        Entry(COMPACT, R.string.slash_desc_compact),
        Entry(CLEAR, R.string.slash_desc_clear),
        Entry(DIARY, R.string.slash_desc_diary),
        Entry(NOTES, R.string.slash_desc_notes),
        Entry(AFFECTION, R.string.slash_desc_affection),
        Entry(RETRY, R.string.slash_desc_retry),
        Entry(REWIND, R.string.slash_desc_rewind, R.string.slash_hint_rewind),
        Entry(EXPORT, R.string.slash_desc_export),
        Entry(CONTEXT, R.string.slash_desc_context),
        Entry(GOMOKU, R.string.slash_desc_gomoku),
        Entry(XIANGQI, R.string.slash_desc_xiangqi),
        Entry(LUDO, R.string.slash_desc_ludo),
        Entry(GO, R.string.slash_desc_go),
        Entry(CHESS, R.string.slash_desc_chess),
        // 退出是兜底命令，列在最末：/q 前缀仍能命中，但不抢常用命令的位置
        Entry(QUIT, R.string.slash_desc_quit),
    )

    val ENTRIES: List<Entry> get() = run {
        val registry = com.meapet.mobile.screen.dlc.CapabilityRegistry
        // 核心项：保留各自文案；DLC 项：从注册表取 labelRes，启用才出现。
        val core = ALL.filter { registry.isVisible(it.name) }
        val dlc = registry.visibleSlashIds()
            .filter { (id, _) -> ALL.none { it.name == id } } // 去重核心项
            // 防御：核心项 labelRes=0 表示文案由原 UI 管，本就不该进预览列表；
            // 若注册表与 ALL 错位残留了这类 id，getString(0) 会崩——直接滤掉。
            .filter { (_, labelRes) -> labelRes != 0 }
            .map { (id, labelRes) -> Entry(id, labelRes) }
        core + dlc
    }

    /**
     * 整条输入（去首尾空白）是不是这条命令的**不带参数**形态。
     * 含空格不算——`/rewind 3` 走参数判据（[rewindCount]），`/compact 多压点` 是普通话。
     */
    fun isBare(input: String, command: String): Boolean =
        input.trim().equals(command, ignoreCase = true)

    /**
     * /rewind 的参数形态：`/rewind [N]` —— 整条输入（可带一个整数参数，正数，
     * 等于"从最近一条起往前数 N 条提问撤回"）。参数非法按 null 处理：
     * 由调用方决定是当普通话发出，还是给出提示。
     */
    fun rewindCount(input: String): Int? {
        val t = input.trim()
        if (!t.startsWith(REWIND, ignoreCase = true)) return null
        val rest = t.substring(REWIND.length).trim()
        if (rest.isEmpty()) return 1
        return rest.toIntOrNull()?.takeIf { it > 0 }
    }

    /** 输入是不是这条命令的有参/无参形态（对 /rewind 含参数）。 */
    fun isKnownCommand(input: String): Boolean {
        val t = input.trim()
        if (!t.startsWith("/")) return false
        if (t.equals(REWIND, ignoreCase = true)) return true
        if (t.startsWith(REWIND, ignoreCase = true) && rewindCount(t) != null) return true
        return KNOWN.any { t.equals(it, ignoreCase = true) }
    }

    /** 预览弹层的触发：输入以 `/` 开头且**尚未出现空格**（还在选命令阶段）。 */
    fun isPreviewShown(input: String): Boolean {
        val t = input.trimStart()
        return t.startsWith("/") && !t.contains(' ')
    }

    /** /model 参数态（含空格）：由 ModelArgPreviewPopup 单独处理，这里只判定形态。 */
    fun isModelArgInput(input: String): Boolean =
        input.trimStart().startsWith(MODEL + " ", ignoreCase = true)

    /** 预览列表按输入前缀过滤（第一版：纯前缀过滤，不做模糊）。 */
    fun previewEntries(input: String): List<Entry> {
        val t = input.trimStart().lowercase()
        if (!t.startsWith("/")) return emptyList()
        return ENTRIES.filter { it.name.lowercase().startsWith(t) }
    }

    /**
     * 输入是不是一条**已知**命令（有无参数各自判据）；
     * 否则一律当普通话发模型——静默吞掉会让人以为应用坏了。
     */
    fun isCompact(input: String): Boolean = isBare(input, COMPACT)
}
