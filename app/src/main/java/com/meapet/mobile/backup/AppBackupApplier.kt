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

import com.meapet.mobile.avatar.AvatarSpec
import com.meapet.mobile.avatar.AvatarStore
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.chat.ConversationStore
import com.meapet.mobile.core.WallpaperStore
import com.meapet.mobile.knowledge.KnowledgeStore
import com.meapet.mobile.memory.MemoryStore
import com.meapet.mobile.notes.NoteStore
import com.meapet.mobile.settings.SettingsManager
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 把导入条目落到真实存储的装配实现。依赖**具体对象注入**而非 AppContainer，
 * 这样 backup 包不认识 app 包，且单测可以只喂它需要的两三个依赖。
 *
 * 每类落地都自带撤销：
 * - 设置：editForImport 同一次调用里拿到"事务前快照"，撤销按快照逐键回写
 *   （原本不存在的键是**删掉**，不是写空值）。撤销后照样热刷一次。
 * - 聊天/记忆：先解得动才换内存与磁盘；解不动直接抛，现状一点不碰。
 *   撤销用替换前真正在用的那份内容，而不是"清空"。
 * - 壁纸：旧那张先整份存进 [stashDir] 再让新的一张进目录（installLocally 会把目录
 *   清成恒一张，等于换下来的旧图当场就没了，所以必须先留副本）。撤销是副本装回。
 */
class AppBackupApplier(
    private val settings: SettingsManager,
    private val conversationStore: ConversationStore,
    private val conversationManager: ConversationManager,
    private val memory: MemoryStore,
    private val knowledge: KnowledgeStore,
    private val noteStore: NoteStore,
    private val wallpaper: WallpaperStore,
    /** 头像成品目录（`filesDir/avatar`）。与壁纸同形，但生效要回写 `avatar` 那一格。 */
    private val avatar: AvatarStore,
    private val stashDir: File,
    /** 形象根目录（`filesDir/pet`）：整目录替换，旧的先挪进 [stashDir]。 */
    private val petRoot: File,
    /** 聊天附件目录（`filesDir/chat_attachments`）：整目录替换（attachment-input），旧的先挪进 [stashDir]。 */
    private val chatAttachmentsDir: File,
    /** 曲库目录（`filesDir/music`）：整目录替换（music-player），旧的先挪进 [stashDir]。 */
    private val musicDir: File,
    /** 形象换过之后的热刷钩子（装配层接 PetFormApplier.apply）。 */
    private val onPetFormChanged: () -> Unit = {},
    /** 设置类热刷钩子（装配层传 AppContainer::reloadClient；导入不需要它时会误留旧 Base URL）。 */
    private val onSettingsChanged: () -> Unit = {},
    /** 导入路径的转换总线入口：旧记忆文本 → 经总线转日记（带包内文本）。 */
    private val runImportConversion: suspend (String) -> Unit = { _ -> },
    /**
     * 本地状态（搜索历史 + 知识库清除锚点）回灌钩子。装配层实现具体存储读写并自带撤销。
     * 传 Map 而非两个可空值——「包里没有这一项」必须表示"不动当前设备状态"，
     * 不能被误读成"清掉它"；撤销由装配层按改前快照逐项回写。
     */
    private val applyLocalStateHook: suspend (Map<String, String>) -> BackupUndo? = { _ -> null },
) : BackupApplier {

    override suspend fun applyLocalState(json: String): BackupUndo? {
        val patch = kotlinx.serialization.json.Json.parseToJsonElement(json).jsonObject
            .mapNotNull { (name, element) -> element.jsonPrimitive.contentOrNull?.let { name to it } }
            .toMap()
        if (patch.isEmpty()) return null
        return applyLocalStateHook(patch)
    }

    override suspend fun applySettings(json: String): BackupUndo? {
        val patch = SettingsWhitelist.decodeTo(json)
        if (patch.asMap().isEmpty()) return null
        val before = settings.editForImport { SettingsWhitelist.writeInto(it, patch) }
        onSettingsChanged()
        val touched = patch.asMap().keys.toList()
        return suspend {
            settings.editForImport { target ->
                touched.forEach { key -> SettingsWhitelist.writeOne(target, key, before[key]) }
            }
            onSettingsChanged()
        }
    }

    override suspend fun applyCredentials(json: String): BackupUndo? {
        val patch = SettingsWhitelist.decodeCredentials(json)
        if (patch.asMap().isEmpty()) return null
        val before = settings.editForImport { SettingsWhitelist.writeInto(it, patch) }
        onSettingsChanged()
        val touched = patch.asMap().keys.toList()
        return suspend {
            settings.editForImport { target ->
                touched.forEach { key -> SettingsWhitelist.writeOne(target, key, before[key]) }
            }
            onSettingsChanged()
        }
    }

    override suspend fun applyLlzApiKey(plainKey: String): BackupUndo? {
        if (plainKey.isBlank()) return null
        // 明文 key 走闸门整体写（读全当前选择、只改 key）；回滚用 raw 写回（避免二次加密）
        val beforeRaw = settings.peekApiKeyRawStored()
        settings.writeCurrentSelection(settings.currentSelection().copy(apiKey = plainKey))
        onSettingsChanged()
        return suspend {
            settings.rewriteApiKeyStored { beforeRaw }
            onSettingsChanged()
        }
    }

    override suspend fun applyChat(text: String): BackupUndo? {
        val parsed = conversationStore.parseSnapshot(text)
            ?: throw BackupImportException("会话内容不可解析，拒绝回灌")
        val before = conversationManager.getMessages()
        conversationManager.replaceAll(parsed)
        return suspend { conversationManager.replaceAll(before) }
    }

    override suspend fun applyMemory(text: String): BackupUndo? {
        // 记忆系统已废止：旧备份包里的 MEMORY 条目经**统一转换总线**转成日记
        // （判断 tag→查表→执行，与覆盖升级共用中段；不写版本号，包即原件）。
        // 撤销语义：记下迁移前受影响的那些天的日记，回滚时还原（整库日记快照）。
        val before = knowledge.all()
        try {
            runImportConversion(text)
        } catch (e: Exception) {
            throw BackupImportException("旧记忆内容不可解析，无法转为日记")
        }
        return suspend { knowledge.restoreAll(before) }
    }

    override suspend fun applyKnowledge(text: String): BackupUndo? {
        val before = knowledge.replaceWith(text)
            ?: throw BackupImportException("知识库内容不可解析，拒绝回灌")
        return suspend { knowledge.restoreAll(before) }
    }

    override suspend fun applyNotes(text: String): BackupUndo? {
        val before = noteStore.replaceWith(text)
            ?: throw BackupImportException("记事内容不可解析，拒绝回灌")
        return suspend { noteStore.restoreAll(before) }
    }

    override suspend fun applyPetForms(bundle: File): BackupUndo? {
        val before = settings.getPetForm()
        val stash = File(stashDir, "pet_prev_${System.currentTimeMillis()}")

        // 先把现状整份挪走（同盘 rename，原子），再往里解——解到一半失败也能原样挪回
        if (petRoot.exists() && !petRoot.renameTo(stash)) {
            throw BackupImportException("暂存旧形象失败")
        }
        try {
            petRoot.mkdirs()
            PetFormsBundle.restore(bundle, petRoot)
            // 选中键跟着包走；但它指向的形象必须真的在（否则回落内置，不留空形象）
            val selected = PetFormsBundle.readSelected(bundle)
            settings.setPetForm(
                if (selected != null && PetFormsBundle.exists(petRoot, selected)) selected else ""
            )
            onPetFormChanged()
        } catch (t: Throwable) {
            petRoot.deleteRecursively()
            if (stash.exists()) stash.renameTo(petRoot)
            throw t
        }

        return suspend {
            petRoot.deleteRecursively()
            if (stash.exists()) stash.renameTo(petRoot)
            settings.setPetForm(before)
            onPetFormChanged()
        }
    }

    /**
     * 聊天附件目录落地：形状照形象那支（现状整份挪进 [stashDir]，解新的，失败/撤销原样挪回）。
     * 文件按 `<id>.<ext>` 落地，历史消息里的 `AttachmentRef.id` 靠文件名认回，无需回写任何设置格。
     */
    override suspend fun applyAttachments(bundle: File): BackupUndo? {
        val stash = File(stashDir, "chat_attachments_prev_${System.currentTimeMillis()}")
        if (chatAttachmentsDir.exists() && !chatAttachmentsDir.renameTo(stash)) {
            throw BackupImportException("暂存旧聊天附件失败")
        }
        try {
            chatAttachmentsDir.mkdirs()
            AttachmentBundle.restore(bundle, chatAttachmentsDir)
        } catch (t: Throwable) {
            chatAttachmentsDir.deleteRecursively()
            if (stash.exists()) stash.renameTo(chatAttachmentsDir)
            throw t
        }
        return suspend {
            chatAttachmentsDir.deleteRecursively()
            if (stash.exists()) stash.renameTo(chatAttachmentsDir)
        }
    }

    /**
     * 曲库目录落地：形状照聊天附件那支（现状整份挪进 [stashDir]，解新的，失败/撤销原样挪回）。
     * bundle 里是曲目本体与元数据 JSON（`MusicBundle`），条目 id 是 uuid、包内不变，
     * 故设置侧的 `music_current_entry` 认回的仍是同一首；无需回写任何设置格。
     */
    override suspend fun applyMusic(bundle: File): BackupUndo? {
        val stash = File(stashDir, "music_prev_${System.currentTimeMillis()}")
        if (musicDir.exists() && !musicDir.renameTo(stash)) {
            throw BackupImportException("暂存旧曲库失败")
        }
        try {
            musicDir.mkdirs()
            com.meapet.mobile.music.MusicBundle.restore(bundle, musicDir)
        } catch (t: Throwable) {
            musicDir.deleteRecursively()
            if (stash.exists()) stash.renameTo(musicDir)
            throw t
        }
        return suspend {
            musicDir.deleteRecursively()
            if (stash.exists()) stash.renameTo(musicDir)
        }
    }

    override suspend fun applyWallpaper(fileName: String, source: File): BackupUndo? {
        val oldFile = wallpaper.backupFileFor(settings.getWallpaperPath())
        val stash = oldFile?.let { prev ->
            File(stashDir, "wallpaper_prev_${prev.name}").also {
                prev.copyTo(it, overwrite = true)
            }
        }
        val newPath = wallpaper.installLocally(source, BackupCollector.sanitizeWallpaperName(fileName))
            ?: run {
                stash?.delete()
                throw BackupImportException("壁纸落地失败: $fileName")
            }
        settings.setWallpaperPath(newPath)
        val landed = File(newPath)
        return suspend {
            landed.delete()
            val restored = stash?.takeIf { it.isFile }?.let {
                wallpaper.installLocally(it, it.name.removePrefix("wallpaper_prev_"))
            }
            settings.setWallpaperPath(restored ?: "")
            stash?.delete()
        }
    }

    /**
     * 头像成品落地：形状照壁纸那支（旧图先存进 [stashDir]，装新的，撤销装回旧的），
     * 差别在**生效方式**——头像的档位与内容合并在 `avatar` 这一格里，所以落地之后必须把
     * `image:<新路径>` 回写进去；导出侧那份只带 `image:` 标记、不带路径，正是由这一格补齐。
     */
    override suspend fun applyAvatar(source: File): BackupUndo? {
        val prevValue = settings.getAvatar()
        val prevPath = (AvatarSpec.decode(prevValue) as? AvatarSpec.Image)?.path
        val oldFile = avatar.backupFileFor(prevPath)
        val stash = oldFile?.let { prev ->
            File(stashDir, "avatar_prev_${prev.name}").also { prev.copyTo(it, overwrite = true) }
        }
        val newPath = avatar.installLocally(source)
            ?: run {
                stash?.delete()
                throw BackupImportException("头像落地失败: ${source.name}")
            }
        settings.setAvatar(SettingsWhitelist.IMAGE_PREFIX + newPath)
        val landed = File(newPath)
        return suspend {
            landed.delete()
            val restored = stash?.takeIf { it.isFile }?.let { avatar.installLocally(it) }
            settings.setAvatar(
                if (restored != null) SettingsWhitelist.IMAGE_PREFIX + restored else prevValue
            )
            stash?.delete()
        }
    }
}
