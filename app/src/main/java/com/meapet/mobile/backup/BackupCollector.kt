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

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.settings.BackupExportKeys
import java.io.File

/**
 * 导出采集的四路源。由装配层（AppContainer/设置页）填，采集层不认识任何 Manager 类型——
 * 这样这一层能在 JVM 单测里跑（不依赖 Android）。缺位的源传 null，对应类别不进包。
 *
 * [chatText] / [memoryText] / [knowledgeText] 都是**生成式**导出：装配层从存储
 * （SQLite）现解出当前版本的明文 JSON，存储形态（库/文件）与本层无关；解不开当场抛，
 * 包不落盘。常驻加密的解密发生在各自存储的导出里，本层不再经手任何密文。
 */
data class BackupSources(
    val settingsPrefs: Preferences? = null,
    /** 会话导出文本（当前版本信封明文 JSON）；没有可导内容为 null。 */
    val chatText: String? = null,
    /** 记忆导出文本（当前版本记忆清单明文 JSON）；没有可导内容为 null。 */
    val memoryText: String? = null,
    /** 知识库导出文本（当前版本天记录清单明文 JSON）；没有可导内容为 null。 */
    val knowledgeText: String? = null,
    /** 记事本导出文本（当前版本记事清单明文 JSON）；没有可导内容为 null。 */
    val notesText: String? = null,
    val wallpaperFile: File? = null,
    /** 助手头像成品（图片档才有）；与壁纸同为"当前生效的那一份"。 */
    val avatarFile: File? = null,
    /** 形象目录（`filesDir/pet`）；没有导入过形象时为 null。 */
    val petFormsDir: File? = null,
    /** 导出时选中的形象键（`live2d:<id>` / `png:<id>`），随 bundle 一起带走。 */
    val selectedPetForm: String? = null,
    /** 打内嵌 bundle 的临时目录（通常 cacheDir）；缺省时不导形象。 */
    val cacheDir: File? = null,
    /** 聊天附件目录（`filesDir/chat_attachments`）；没有附件时为 null 或空目录。 */
    val attachmentFilesDir: File? = null,
    /** 曲库目录（`filesDir/music`）；没有导入过曲目时为 null 或空目录（music-player）。 */
    val musicFilesDir: File? = null,
    /** 日记搜索历史的编码原文（DiarySearchHistory.encode）；没有为 null。 */
    val searchHistoryText: String? = null,
    /** 知识库清除锚点（ISO 日期）；没清过为 null。 */
    val knowledgeClearedDate: String? = null,
)

/**
 * 选中的类别 → 待写出的条目列表。
 *
 * 口径：聊天、记忆与知识都是**生成式**（存储现解的当前版本 JSON，见 [BackupSources.chatText] /
 * [BackupSources.memoryText] / [BackupSources.knowledgeText]）；壁纸按**磁盘现名**入包
 * （人工裁决 2026-10-20），现名先安全化再进 zipPath，写出层还会再兜一道越界检查。
 */
object BackupCollector {

    /** 磁盘现名安全化：只留路径最后一段，字符集收窄，长度截断，空名给兜底。 */
    fun sanitizeWallpaperName(diskName: String): String {
        val leaf = diskName.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf.replace(Regex("""[^A-Za-z0-9._-]"""), "_").trimStart('.')
        return if (cleaned.isBlank()) "wallpaper.jpg" else cleaned.take(96)
    }

    fun collect(selected: Set<BackupCategory>, sources: BackupSources): List<BackupItem> {
        val items = mutableListOf<BackupItem>()
        if (BackupCategory.SETTINGS in selected || BackupCategory.CREDENTIALS in selected) {
            // 设置与凭证同源（同一份 DataStore 快照），但分成两个独立条目、各自勾选：
            // 凭证三格已从设置白名单撤出，只会进 credentials 条目。
            val prefs = sources.settingsPrefs
            if (prefs != null) {
                if (BackupCategory.SETTINGS in selected) {
                    items += BackupItem.Text(
                        BackupExporter.pathFor(BackupCategory.SETTINGS),
                        SettingsWhitelist.encodeFrom(prefs)
                    )
                }
                if (BackupCategory.CREDENTIALS in selected) {
                    items += BackupItem.Text(
                        BackupExporter.pathFor(BackupCategory.CREDENTIALS),
                        SettingsWhitelist.encodeCredentials(prefs)
                    )
                }
            }
        }
        if (BackupCategory.CHAT in selected) {
            sources.chatText?.takeIf { it.isNotBlank() }?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.CHAT), it)
            }
        }
        if (BackupCategory.MEMORY in selected) {
            sources.memoryText?.takeIf { it.isNotBlank() }?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.MEMORY), it)
            }
        }
        if (BackupCategory.KNOWLEDGE in selected) {
            sources.knowledgeText?.takeIf { it.isNotBlank() }?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.KNOWLEDGE), it)
            }
        }
        if (BackupCategory.NOTES in selected) {
            sources.notesText?.takeIf { it.isNotBlank() }?.let {
                items += BackupItem.Text(BackupExporter.pathFor(BackupCategory.NOTES), it)
            }
        }
        if (BackupCategory.LOCAL_STATE in selected) {
            // 搜索历史与清除锚点都是用户产生、官方拿不到的数据——严格口径下随包走。
            // 两项都空时不产生条目（避免空壳包）。
            val local = kotlinx.serialization.json.buildJsonObject {
                sources.searchHistoryText?.let { put("search_history", kotlinx.serialization.json.JsonPrimitive(it)) }
                sources.knowledgeClearedDate?.let { put("knowledge_cleared", kotlinx.serialization.json.JsonPrimitive(it)) }
            }
            if (local.isNotEmpty()) {
                items += BackupItem.Text(
                    BackupExporter.pathFor(BackupCategory.LOCAL_STATE),
                    local.toString(),
                )
            }
        }
        if (BackupCategory.PET_FORM in selected) {
            val dir = sources.petFormsDir?.takeIf { it.isDirectory }
            val cache = sources.cacheDir
            if (dir != null && cache != null) {
                val bundle = File(cache, "pet_forms_export_${System.currentTimeMillis()}.zip")
                if (PetFormsBundle.build(dir, sources.selectedPetForm, bundle)) {
                    items += BackupItem.FileSource(
                        BackupExporter.pathFor(BackupCategory.PET_FORM) + "/pet_forms.zip", bundle
                    )
                }
            }
        }
        if (BackupCategory.ATTACHMENTS in selected) {
            val dir = sources.attachmentFilesDir?.takeIf { it.isDirectory }
            val cache = sources.cacheDir
            if (dir != null && cache != null) {
                val bundle = File(cache, "chat_attachments_export_${System.currentTimeMillis()}.zip")
                if (AttachmentBundle.build(dir, bundle)) {
                    items += BackupItem.FileSource(
                        BackupExporter.pathFor(BackupCategory.ATTACHMENTS) + "/chat_attachments.zip", bundle
                    )
                }
            }
        }
        if (BackupCategory.MUSIC in selected) {
            val dir = sources.musicFilesDir?.takeIf { it.isDirectory }
            val cache = sources.cacheDir
            if (dir != null && cache != null) {
                val bundle = File(cache, "music_export_${System.currentTimeMillis()}.zip")
                if (com.meapet.mobile.music.MusicBundle.build(dir, bundle)) {
                    items += BackupItem.FileSource(
                        BackupExporter.pathFor(BackupCategory.MUSIC) + "/music.zip", bundle
                    )
                }
            }
        }
        if (BackupCategory.WALLPAPER in selected) {
            sources.wallpaperFile?.backupOrNull()?.let {
                items += BackupItem.FileSource(
                    BackupExporter.wallpaperEntryPath(sanitizeWallpaperName(it.name)), it
                )
            }
        }
        if (BackupCategory.AVATAR in selected) {
            sources.avatarFile?.backupOrNull()?.let {
                // 落地名由 AvatarStore 生成（avatar_<毫秒>.png），不含用户输入，不必再安全化
                items += BackupItem.FileSource(BackupExporter.avatarEntryPath(it.name), it)
            }
        }
        return items
    }

    /** 读侧统一口径：不可读（不存在/不是文件/零字节损坏）就当这一类没有内容。 */
    private fun File.backupOrNull(): File? = takeIf { it.isFile && it.length() > 0L }

    /**
     * 哪些类别**现在**有东西可导：只按存在性判，不读正文、不加密——
     * 给设置页那四行勾选做"本机这一类还没有东西"的提示用，判据与 [collect] 一致。
     */
    fun availableCategories(sources: BackupSources): Set<BackupCategory> {
        val available = mutableSetOf<BackupCategory>()
        if (sources.settingsPrefs != null) available += BackupCategory.SETTINGS
        // 凭证有内容才提示可导：固定三格 + 动态派生键（provider_key_ / mcp_token_）任一非空。
        val prefs = sources.settingsPrefs
        if (prefs != null) {
            val hasFixed = BackupExportKeys.CREDENTIALS.any {
                !prefs[stringPreferencesKey(it)].isNullOrBlank()
            }
            val hasDynamic = prefs.asMap().keys.any { key ->
                key.name.startsWith(com.meapet.mobile.settings.ProviderStore.KEY_PREFIX) ||
                    key.name.startsWith(com.meapet.mobile.settings.SettingsKeys.MCP_TOKEN_PREFIX)
            }
            if (hasFixed || hasDynamic) available += BackupCategory.CREDENTIALS
        }
        if (sources.chatText?.isNotBlank() == true) available += BackupCategory.CHAT
        if (sources.memoryText?.isNotBlank() == true) available += BackupCategory.MEMORY
        if (sources.knowledgeText?.isNotBlank() == true) available += BackupCategory.KNOWLEDGE
        if (sources.notesText?.isNotBlank() == true) available += BackupCategory.NOTES
        if (sources.wallpaperFile?.backupOrNull() != null) available += BackupCategory.WALLPAPER
        if (sources.avatarFile?.backupOrNull() != null) available += BackupCategory.AVATAR
        if (sources.petFormsDir?.listFiles { f -> f.isDirectory && File(f, "meta.json").isFile }?.isNotEmpty() == true) {
            available += BackupCategory.PET_FORM
        }
        if (sources.attachmentFilesDir?.listFiles { f -> f.isFile }?.isNotEmpty() == true) {
            available += BackupCategory.ATTACHMENTS
        }
        if (sources.musicFilesDir?.listFiles { f -> f.isFile }?.isNotEmpty() == true) {
            available += BackupCategory.MUSIC
        }
        return available
    }
}
