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
 * 现在它们的「哪些入口存在」以本表为唯一真值；点击回调仍留在各自 UI
 * （回调是 UI 行为，不塞进数据表）。
 *
 * ## dlc-as-plain-import 步 6：这张表只有内置项
 * 原先分两半——核心项与 `dlcEntries`（靠 DLC 声明包导入才出现、靠装载开关决定显隐）。
 * 后半随「能力靠声明存在」这条要素判死一起剪除，实测连锁是它自己引出的：`dlcEntries` 的
 * **唯一种子**就是小工具声明包，而那五项能力全是复用人已有引擎、本就没有模型可导入
 * （[ToolboxCapabilities] 类注自认）⇒ 它们直接登记进本表、恒在，「导入一个小工具包才出现
 * 菜单项」这条路消失。连带删：`dlcEntries` / `setEnabled` / `markImported` /
 * `registerToolboxCapabilities`、`CapabilityEntry.imported` 与 `resourcePack`、`visibleInUi`，
 * 以及零消费者的执行面六格。
 *
 * 「恒登记进表」不等于「界面恒显示」，也不等于「按了必跑」：小工具组的显隐绑功能开关
 * `TOOLBOX_ENABLED`（人裁 2026-12-15，见 `OverlayMenuWindow.setToolboxAvailable`）；
 * 组在时某项跑不跑看各能力自己的前置条件——模型不在时入口照在、按了各自给回执
 * （`read_aloud_model_not_ready` / `overlay_translate_not_ready` / `asr_need_import` /
 * FPS 的「需要 Shizuku 授权」）。显隐由界面形状决定，跑不跑由能力自己的前置条件决定。
 */
enum class CapabilityKind { SLASH, WIDGET, OVERLAY }

data class CapabilityEntry(
    val id: String,
    val kind: CapabilityKind,
    /** 展示文案的资源 id；`0` = 该入口的文案仍由原 UI 管（slash / widget / 小工具都这样）。 */
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int? = null,
)

object CapabilityRegistry {
    /**
     * 内置入口：原有三处硬编码入口收编于此。只登记「存在」，具体 label/icon 由消费方持有
     * 以免重复资源引用；[CapabilityEntry.labelRes] 留 0 表示该入口的展示仍由原 UI 管（它本就有文案）。
     */
    val coreEntries: List<CapabilityEntry> = listOf(
        // Slash（与 SlashCommand.KNOWN 对齐；id 用命令字面）
        // /memory 已随记忆系统废止（1.8.4）从 SlashCommand.KNOWN/ALL 移除，此处必须同步删——
        // 否则它与 SlashCommand 的表错位，收编就变成两处各自硬编码。
        "/provider", "/model", "/compact", "/clear", "/diary", "/notes", "/affection", "/retry", "/rewind", "/export", "/context",
        "/gomoku", "/xiangqi", "/ludo", "/go", "/chess", "/quit",
    ).map { CapabilityEntry(id = it, kind = CapabilityKind.SLASH, labelRes = 0) } +
        // Widget GAMES 类目
        listOf(CapabilityEntry(id = "widget:games", kind = CapabilityKind.WIDGET, labelRes = 0)) +
        // Overlay 菜单（5 项）：日记/记事本/关系已移出三点菜单改小组件入口（menu-to-widget-entry），
        // overlay:diary/affection/memory 三个 id 无消费方，删除保持名实相符；
        // slash id 不在射程、保留不动。
        listOf(
            "overlay:settings", "overlay:clear",
            "overlay:compact", "overlay:placement", "overlay:window",
        ).map { CapabilityEntry(id = it, kind = CapabilityKind.OVERLAY, labelRes = 0) } +
        // 小工具组（5 项）：dlc-as-plain-import 步 6 内置。原先它们要靠导入 `DLC-Toolbox.zip`
        // 才登记进表、再靠装载开关决定显隐；五项实测全是复用人已有引擎（OCR / TTS / 翻译 / FPS），
        // 本就没有模型可导入 ⇒ 恒登记。文案与点击仍由悬浮菜单按 id 解析（ToolboxCapabilities）。
        ToolboxCapabilities.KNOWN.map {
            CapabilityEntry(id = it, kind = CapabilityKind.OVERLAY, labelRes = 0)
        }

    /** 小工具组：菜单里那一折叠合集的内容来源，恒为五项。 */
    val toolboxEntries: List<CapabilityEntry> =
        coreEntries.filter { it.id in ToolboxCapabilities.KNOWN }

    /** 某 id 是否已登记（内置表不可关，登记即在）。 */
    fun isVisible(id: String): Boolean = coreEntries.any { it.id == id }
}
