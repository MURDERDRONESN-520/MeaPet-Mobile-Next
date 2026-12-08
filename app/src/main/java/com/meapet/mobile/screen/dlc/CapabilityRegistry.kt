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

package com.meapet.mobile.screen.dlc

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

/**
 * 统一能力注册表（plugin-system 人裁「丙+乙」：整表形状 + 三处收编）。
 *
 * ## 收编了哪三处
 * 原先三处入口各自硬编码：`SlashCommand.ENTRIES`、`WidgetCatalog.GAMES`、`OverlayMenuWindow`。
 * 现在它们的「哪些入口存在 / 是否启用」以本表为唯一真值；点击回调仍留在各自 UI
 * （回调是 UI 行为，不塞进数据表）。
 *
 * ## 核心项不可关
 * 人裁 2026-11-25：现有核心入口（清对话/退出/五棋/设置等）`locked=true`，固定启用，
 * 不能被 DLC 开关关掉——否则违反「插件不得改变核心链路默认行为」。
 * 只有 `locked=false` 的 DLC 项才随 `enabled` 显隐。
 *
 * ## 执行面六格（人裁「要」，当前无消费者，留坑）
 * 见 [CapabilityEntry] 的 permissionLevel / reversible / idempotent / dryRunTemplate /
 * auditFields / policyVersion 字段。若将来改口不给桌宠执行权，这六格应剪掉。
 */
enum class CapabilityKind { SLASH, WIDGET, OVERLAY }

/** 写入/删除类能力的确认等级；翻译类 DLC 用 [NONE]。 */
enum class PermissionLevel { NONE, CONFIRM_WRITE, CONFIRM_DELETE }

data class CapabilityEntry(
    val id: String,
    val kind: CapabilityKind,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int? = null,
    /** 核心项固定启用不可关；DLC 项可关。 */
    val locked: Boolean = true,
    /** 当前启用态；locked 项恒为 true。 */
    val enabled: Boolean = true,
    /** 是否已导入资源包（DLC 项；核心项恒 true）。 */
    val imported: Boolean = true,
    /** 按需导入的资源包名；null = 无外部资源。 */
    val resourcePack: String? = null,
    // ── 执行面六格（预留，当前无消费者）──
    val permissionLevel: PermissionLevel = PermissionLevel.NONE,
    val reversible: Boolean = false,
    val idempotent: Boolean = true,
    val dryRunTemplate: String? = null,
    val auditFields: Boolean = false,
    val policyVersion: Int = 0,
) {
    /** 是否在 UI 上可见：已启用且已导入。 */
    val visibleInUi: Boolean get() = enabled && imported
}

object CapabilityRegistry {
    /**
     * 核心项（locked=true）：原有三处硬编码入口收编于此。
     * 这里只登记「存在与启用」，具体 label/icon 由消费方持有以免重复资源引用；
     * [labelRes]/[iconRes] 留 null 表示该核心项的展示仍由原 UI 管（它本就有文案）。
     */
    val coreEntries: List<CapabilityEntry> = listOf(
        // Slash（与 SlashCommand.KNOWN 对齐；id 用命令字面）
        // /memory 已随记忆系统废止（1.8.4）从 SlashCommand.KNOWN/ALL 移除，此处必须同步删——
        // 否则它落进 SlashCommand.ENTRIES 的 dlc 分支拿到 labelRes=0 → getString(0) 崩溃。
        "/provider", "/model", "/compact", "/clear", "/diary", "/notes", "/affection", "/retry", "/rewind", "/export", "/context",
        "/gomoku", "/xiangqi", "/ludo", "/go", "/chess", "/quit",
    ).map { CapabilityEntry(id = it, kind = CapabilityKind.SLASH, labelRes = 0) } +
        // Widget GAMES 类目
        listOf(CapabilityEntry(id = "widget:games", kind = CapabilityKind.WIDGET, labelRes = 0)) +
        // Overlay 菜单（5 项）：日记/记事本/关系已移出三点菜单改小组件入口（menu-to-widget-entry），
        // overlay:diary/affection/memory 三个 id 无消费方（isVisible 只被 slash 表消费），删除保持名实相符；
        // slash id 不在射程、保留不动。
        listOf(
            "overlay:settings", "overlay:clear",
            "overlay:compact", "overlay:placement", "overlay:window",
        ).map { CapabilityEntry(id = it, kind = CapabilityKind.OVERLAY, labelRes = 0) }

    /** 某 id 是否已登记且可见。核心项恒 true（locked）。 */
    fun isVisible(id: String): Boolean =
        coreEntries.firstOrNull { it.id == id }?.visibleInUi
            ?: dlcEntries.firstOrNull { it.id == id }?.visibleInUi
            ?: false

    /** DLC 项（locked=false）：由外部在导入/启用时替换。默认空——当前没有已注册 DLC 能力。 */
    @Volatile
    var dlcEntries: List<CapabilityEntry> = emptyList()

    /** 所有当前可见的 SLASH 类能力（核心 + DLC），供 SlashCommand 生成预览列表。 */
    fun visibleSlashIds(): List<Pair<String, Int>> =
        (coreEntries + dlcEntries)
            .filter { it.kind == CapabilityKind.SLASH && it.visibleInUi }
            .map { it.id to it.labelRes }

    /**
     * 启用一个 DLC 能力（人裁丙两态：导入与启用分离；未导入不能启用）。
     * 返回是否成功；locked 核心项拒绝改动。
     */
    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val idx = dlcEntries.indexOfFirst { it.id == id }
        if (idx < 0) return false // 核心项或未登记项不在此改
        val cur = dlcEntries[idx]
        if (cur.locked) return false
        if (enabled && !cur.imported) return false // 未导入不能启用
        dlcEntries = dlcEntries.toMutableList().also { it[idx] = cur.copy(enabled = enabled) }
        return true
    }

    /** 标记 DLC 能力已导入（启用态不变）。 */
    fun markImported(id: String, imported: Boolean): Boolean {
        val idx = dlcEntries.indexOfFirst { it.id == id }
        if (idx < 0) return false
        val cur = dlcEntries[idx]
        dlcEntries = dlcEntries.toMutableList().also {
            it[idx] = cur.copy(imported = imported, enabled = if (imported) cur.enabled else false)
        }
        return true
    }

    /**
     * 小工具声明包导入时注册能力（toolbox-dlc-pack）。只登记"存在与启用"，label/icon/点击回调
     * 由消费方（悬浮窗小工具菜单）按 id 解析——与本文件核心项的口径一致。
     *
     * 幂等：同一 id 重复注册不产生重复项；已存在则保留原启用态，只确保 imported=true。
     * [ids] 全为 app 侧已知能力 id（未知 id 由调用方 catalog 过滤，不在这里判）。
     */
    fun registerToolboxCapabilities(ids: List<String>) {
        if (ids.isEmpty()) return
        val known = ids.distinct().filter { it.isNotBlank() }
        val existing = dlcEntries.associateBy { it.id }.toMutableMap()
        known.forEach { id ->
            val cur = existing[id]
            existing[id] = if (cur == null) {
                CapabilityEntry(
                    id = id,
                    kind = CapabilityKind.OVERLAY,
                    labelRes = 0,
                    locked = false,
                    enabled = true,
                    imported = true,
                )
            } else {
                cur.copy(imported = true)
            }
        }
        dlcEntries = existing.values.toList()
    }
}
