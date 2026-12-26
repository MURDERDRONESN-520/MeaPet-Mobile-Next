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

package com.meapet.mobile.backup

import com.meapet.mobile.R
import java.io.File

/** 一次落地的撤销动作（null = 该类原本无内容，撤销即"清成没有"由实现侧自己决定）。 */
typealias BackupUndo = suspend () -> Unit

/**
 * 落地动作由装配层实现——导入核心只认这个接口，不认 SettingsManager/各 Store，
 * 这样"校验→回灌→失败整体回滚"的编排在 JVM 单测里能真跑（假 applier 注入失败点）。
 *
 * 返回非 null 即表示已改动现状、需要在失败时被撤销。
 */
interface BackupApplier {
    suspend fun applySettings(json: String): BackupUndo?
    /** 凭证三格（独立类别）：单独回灌，与设置包彻底隔离。 */
    suspend fun applyCredentials(json: String): BackupUndo?

    /**
     * llz 包 api_key 回灌：llz 包里是**明文**，本仓存储侧按加密态读（getApiKey 解密），
     * 直接写明文会被当密文解失败→Key 丢失。故走这里按当前加密态落盘（复用 setApiKey）。
     */
    suspend fun applyLlzApiKey(plainKey: String): BackupUndo?
    suspend fun applyChat(text: String): BackupUndo?
    suspend fun applyMemory(text: String): BackupUndo?
    suspend fun applyKnowledge(text: String): BackupUndo?
    suspend fun applyNotes(text: String): BackupUndo?

    /** 本地状态（搜索历史 + 知识库清除锚点）：从 JSON 条目回灌到各自的独立存储。 */
    suspend fun applyLocalState(json: String): BackupUndo?

    /** 壁纸按包内记录的现名落地；实现侧决定最终路径与生效方式。 */
    suspend fun applyWallpaper(fileName: String, source: File): BackupUndo?

    /** 形象：整目录替换（bundle 里含各套模型与导出时选中的键）。 */
    suspend fun applyPetForms(bundle: File): BackupUndo?

    /** 头像成品：装进 `filesDir/avatar` 并把 `avatar` 设回 `image:<新路径>`。 */
    suspend fun applyAvatar(source: File): BackupUndo?

    /** 聊天附件（attachment-input）：整个 `filesDir/chat_attachments` 目录替换（bundle 里是全部落盘文件）。 */
    suspend fun applyAttachments(bundle: File): BackupUndo?

    /** 曲库（music-player）：整个 `filesDir/music` 目录替换（bundle 里是曲目本体与元数据 JSON）。 */
    suspend fun applyMusic(bundle: File): BackupUndo?
}

/** 导入结果：实际回灌的类别与字节数（UI 文案用）。 */
data class BackupImportSummary(
    val applied: Set<BackupCategory>,
    val bytes: Long,
    val createdAt: String,
)

class BackupImportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 导入编排：**先全量校验、后逐类回灌、任一步抛就按 applied 逆序整体回滚**。
 *
 * 校验阶段不碰现状（inspect 只读包），所以"包本身不合格"根本走不到回滚那一步；
 * 回滚只覆盖回灌中途失败（磁盘满、权限、第三方文件坏）。回滚动作自己也失败时
 * 不再继续回滚其余类别——那需要人介入，异常链里把两边都带上。
 */
class BackupImporter(
    private val applier: BackupApplier,
    private val text: (res: Int, args: Array<out Any?>) -> String,
) {

    /** 固定顺序：设置最先（它决定后续热刷读到什么），壁纸最后（唯一动文件的）。 */
    private val order = listOf(
        BackupCategory.SETTINGS,
        // 凭证紧跟设置：先让 Base URL 等热刷就位，再写 key（key 回灌后也要热刷一次）
        BackupCategory.CREDENTIALS,
        BackupCategory.MEMORY,
        BackupCategory.KNOWLEDGE,
        BackupCategory.NOTES,
        BackupCategory.CHAT,
        BackupCategory.WALLPAPER,
        BackupCategory.PET_FORM,
        BackupCategory.AVATAR,
        // 聊天附件殿后：与 CHAT 各自独立勾选（消息条目与文件条目是两回事），回滚逆序互不牵连
        BackupCategory.ATTACHMENTS,
        // 曲库紧随附件：同为「整目录 bundle 替换」，与其余类别无依赖
        BackupCategory.MUSIC,
        // 本地状态最末：与其余类别无依赖，殿后不动既有回滚顺序断言
        BackupCategory.LOCAL_STATE,
    )

    suspend fun import(
        stageFile: File,
        password: CharArray,
        selected: Set<BackupCategory>,
    ): BackupImportSummary {
        val contents = BackupInspector.inspect(stageFile, password, text)
        // 跨来源映射：识别源格式 → 各文本条目转规范化 JSON 后交 applier（回灌侧零改动）
        val source = BackupContentMapper.detect(contents.manifest)
        // llz 包把 api_key 塞在 settings 里：若用户勾了 settings 且包里有 key，
        // 隐式补一个 CREDENTIALS 回灌（包内无此条目，故单独取 settings 原文提取）。
        // llz 包把明文 api_key 塞在 settings 里：提取明文走 applyLlzApiKey（按本仓加密态落盘），
        // 不能走 applyCredentials(decodeCredentials 期望本仓包里的密文值，写明文会被当密文解失败）。
        val llzApiKey = if (
            source == BackupContentMapper.Source.LLZ_1_9_0 &&
            BackupCategory.SETTINGS in selected &&
            contents.perCategory.containsKey(BackupCategory.SETTINGS)
        ) {
            BackupContentMapper.extractLlzApiKey(
                BackupInspector.readText(contents, BackupCategory.SETTINGS, stageFile, password, text).orEmpty()
            )
        } else null
        val plan = buildList {
            order.forEach { category ->
                if (category in selected && contents.perCategory.containsKey(category)) add(category)
            }
            if (llzApiKey != null && BackupCategory.CREDENTIALS !in this) add(BackupCategory.CREDENTIALS)
        }
        val undos = mutableListOf<Pair<BackupCategory, BackupUndo>>()
        val tempFiles = mutableListOf<File>()
        var bytes = 0L
        try {
            plan.forEach { category ->
                val (path, header) = contents.perCategory[category]
                    ?: ("" to null) // 隐式 CREDENTIALS（从 llz settings 提取）无包内条目
                fun mappedText(): String {
                    val raw = BackupInspector.readText(contents, category, stageFile, password, text).orEmpty()
                    return BackupContentMapper.map(source, category, raw) ?: raw
                }
                val undo = when (category) {
                    BackupCategory.SETTINGS ->
                        applier.applySettings(mappedText())
                    BackupCategory.CREDENTIALS ->
                        if (llzApiKey != null) applier.applyLlzApiKey(llzApiKey) else applier.applyCredentials(mappedText())
                    BackupCategory.CHAT ->
                        applier.applyChat(mappedText())
                    BackupCategory.MEMORY ->
                        applier.applyMemory(mappedText())
                    BackupCategory.KNOWLEDGE ->
                        applier.applyKnowledge(mappedText())
                    BackupCategory.NOTES ->
                        applier.applyNotes(mappedText())
                    BackupCategory.LOCAL_STATE ->
                        applier.applyLocalState(mappedText())
                    BackupCategory.PET_FORM -> {
                        val out = File(stageFile.parentFile, "pet_forms_in.zip")
                        tempFiles += out
                        if (!BackupInspector.extractTo(contents, category, stageFile, password, out)) {
                            throw BackupImportException("形象条解出失败: $path")
                        }
                        applier.applyPetForms(out)
                    }
                    BackupCategory.WALLPAPER -> {
                        val name = path.substringAfterLast('/')
                        val out = File(stageFile.parentFile, "wallpaper_in_$name")
                        // 先登记再解：解到一半失败（超限、写盘错）也要被 finally 收走
                        tempFiles += out
                        if (!BackupInspector.extractTo(contents, category, stageFile, password, out)) {
                            throw BackupImportException("壁纸条目解出失败: $path")
                        }
                        applier.applyWallpaper(name, out)
                    }
                    BackupCategory.AVATAR -> {
                        val out = File(stageFile.parentFile, "avatar_in_" + path.substringAfterLast('/'))
                        tempFiles += out
                        if (!BackupInspector.extractTo(contents, category, stageFile, password, out)) {
                            throw BackupImportException("头像条目解出失败: $path")
                        }
                        applier.applyAvatar(out)
                    }
                    BackupCategory.ATTACHMENTS -> {
                        val out = File(stageFile.parentFile, "chat_attachments_in.zip")
                        tempFiles += out
                        if (!BackupInspector.extractTo(contents, category, stageFile, password, out)) {
                            throw BackupImportException("聊天附件条解出失败: $path")
                        }
                        applier.applyAttachments(out)
                    }
                    BackupCategory.MUSIC -> {
                        val out = File(stageFile.parentFile, "music_in.zip")
                        tempFiles += out
                        if (!BackupInspector.extractTo(contents, category, stageFile, password, out)) {
                            throw BackupImportException("曲库条解出失败: $path")
                        }
                        applier.applyMusic(out)
                    }
                }
                if (undo != null) undos += category to undo
                if (header != null) bytes += header.uncompressedSize
            }
        } catch (t: Throwable) {
            val rollbackError = runRollback(undos)
            throw BackupImportException(
                text(R.string.backup_import_rolled_back_fmt, arrayOf(undos.size)),
                if (rollbackError != null) t.apply { addSuppressed(rollbackError) } else t
            )
        } finally {
            // 解出来的壁纸中间体只服务于这一次落地（成功=实现侧已搬走，失败=已回滚）
            tempFiles.forEach { runCatching { it.delete() } }
        }
        return BackupImportSummary(plan.toSet(), bytes, contents.createdAt)
    }

    private suspend fun runRollback(undos: List<Pair<BackupCategory, BackupUndo>>): Throwable? {
        var first: Throwable? = null
        undos.asReversed().forEach { (_, undo) ->
            runCatching { undo() }.onFailure { if (first == null) first = it }
        }
        return first
    }
}
