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

package com.meapet.mobile.music

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 曲库条目：本体就是私有目录 [MusicLibrary.DIRECTORY_NAME] 里那一份文件。 */
@Serializable
data class MusicEntry(
    /** 落盘文件名由它生成（先例 `AttachmentStore.kt:179`）——两份同名源文件因此不会互相覆盖。 */
    val id: String = UUID.randomUUID().toString(),
    /** 展示名取 SAF 元数据，与落盘文件名无关；搜索按它、不按文件名。 */
    val name: String,
    /** 六种白名单扩展名之一，随落盘时确定。 */
    val extension: String,
    val mimeType: String,
    /**
     * 导入时刻（毫秒）：默认序按它（最新在前，人裁 12-04 那条的口径）。
     * 长按排序之后，显示顺序改由元数据列表自身的顺序表达（见 [MusicLibrary.entries]），
     * addedAt 只保留「它是哪一次导入」这个事实，不再决定位置。
     */
    val addedAt: Long = System.currentTimeMillis(),
) {
    val title: String get() = name.substringBeforeLast('.', name)
}

/** 用户自建的盘。它只是对条目的一份映射，不持有任何文件。 */
@Serializable
data class MusicPlaylist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** 一条归属：某个条目在某张盘里。条目 ↔ 盘 多对多（人裁 2026-12-21、12-22 复核）。 */
@Serializable
data class MusicMembership(
    val entryId: String,
    val playlistId: String,
)

/**
 * 曲库的存储与映射层（music-player）。
 *
 * 三条口径来自提案裁定，实现照它写：
 * - **「曲库」不是数据层的一条记录**（人裁 2026-12-22 05:56:38）：它就是私有目录的扫描结果，
 *   没有「内置默认歌单」那个实体，也就没有「改名/删除曲库」这回事；
 * - **删曲库一首 = 删本体**（人裁 2026-12-22 20:24:11）：删那份文件并清它的全部归属；
 * - **删自建盘 = 只解散**（人裁 2026-12-21 16:49:48）：只去这张盘与它的归属，文件与条目都不动。
 *
 * 元数据放一份 JSON（先例 `KnowledgeRepository.kt:354-375` 的 tmp+rename 原子写），
 * 它存的是展示名与归属——条目本体始终是磁盘文件，扫描到才算存在。
 */
class MusicLibrary(private val context: Context) {

    private val dir = File(context.filesDir, DIRECTORY_NAME).apply { mkdirs() }
    private val metaFile = File(dir, META_FILE_NAME)
    private val mutex = ReentrantLock()

    private var cachedEntries: List<MusicEntry>? = null
    private var cachedPlaylists: List<MusicPlaylist> = emptyList()
    private var cachedMemberships: List<MusicMembership> = emptyList()
    private var cachedPlaylistOrders: Map<String, List<String>> = emptyMap()

    fun directory(): File = dir

    /** 曲库 = 目录扫描 ∩ 元数据。文件被外部删掉的条目在这里自然消失（不留悬空记录）。 */
    fun entries(): List<MusicEntry> {
        mutex.withLock {
            cachedEntries?.let { return it }
            val meta = readMeta()
            val live = meta.entries.filter { e -> fileOf(e.id) != null }
            // 未手动排过序 = 默认序「最新在前」（提案裁过的口径）；
            // 排过序之后显示顺序就是元数据列表自身的顺序（人裁 2026-12-24T04:03:18 ③）
            val ordered = if (meta.entriesOrdered) live else live.sortedByDescending { it.addedAt }
            cachedEntries = ordered
            cachedPlaylists = meta.playlists
            cachedMemberships = meta.memberships.filter { m -> ordered.any { it.id == m.entryId } }
            cachedPlaylistOrders = meta.playlistOrders
            return ordered
        }
    }

    fun entry(id: String): MusicEntry? = entries().firstOrNull { it.id == id }

    fun pathOf(entryId: String): String? = fileOf(entryId)?.absolutePath

    /**
     * 盘的顺序＝元数据列表自身的顺序（管理档「增删改排」里那一格「排」要能改，
     * 只按 createdAt 排就没有可改的余地；新建追加在末尾，创建先后即初始顺序）。
     */
    fun playlists(): List<MusicPlaylist> {
        entries() // 保证元数据已加载且归属已剪过
        mutex.withLock { return cachedPlaylists.toList() }
    }

    /** 管理档挪盘：把 [playlistId] 往 [delta] 方向移一格（出界即不动）。 */
    fun movePlaylist(playlistId: String, delta: Int) {
        mutex.withLock {
            val from = cachedPlaylists.indexOfFirst { it.id == playlistId }
            if (from < 0) return
            val to = (from + delta).coerceIn(0, cachedPlaylists.lastIndex)
            if (from == to) return
            val reordered = cachedPlaylists.toMutableList()
            reordered.add(to, reordered.removeAt(from))
            writeMeta(readMeta().let { it.copy(playlists = reordered) })
            cachedPlaylists = reordered
        }
    }

    /**
     * 某张盘里的条目。未排过序 = 默认序「最新在前」；
     * 排过序 = 这张盘自己的那份顺序（人裁 2026-12-24T04:03:18 乙档：每盘各一份、互不影响）。
     */
    fun entriesOf(playlistId: String): List<MusicEntry> {
        val all = entries()
        return mutex.withLock {
            val owned = cachedMemberships.filter { it.playlistId == playlistId }.map { it.entryId }.toSet()
            val members = all.filter { it.id in owned }
            val order = cachedPlaylistOrders[playlistId]
            if (order == null) return@withLock members.sortedByDescending { it.addedAt }
            val byId = members.associateBy { it.id }
            val placed = order.mapNotNull { byId[it] }
            // 排在后头的是「这份序记下来之后才映射进来的」条目：按默认序追加，不让它凭空插到中间
            val placedIds = placed.map { e -> e.id }.toSet()
            val late = members.filter { it.id !in placedIds }.sortedByDescending { it.addedAt }
            return@withLock placed + late
        }
    }

    /** 曲库档长按挪曲：把 [entryId] 往 [delta] 方向移一格（出界即不动）。第一次挪即定下这份序。 */
    fun moveLibraryEntry(entryId: String, delta: Int) {
        val visible = entries()
        mutex.withLock {
            val from = visible.indexOfFirst { it.id == entryId }
            if (from < 0) return
            val to = (from + delta).coerceIn(0, visible.lastIndex)
            if (from == to) return
            val reordered = visible.toMutableList()
            reordered.add(to, reordered.removeAt(from))
            val liveIds = reordered.map { it.id }.toSet()
            writeMeta(
                readMeta().let {
                    // 末尾保留元数据里那些文件已不在的条目（它们不进显示，也不该被这次挪动抹掉）
                    it.copy(
                        entries = reordered + it.entries.filterNot { e -> e.id in liveIds },
                        entriesOrdered = true,
                    )
                }
            )
            cachedEntries = reordered
        }
    }

    /** 盘档长按挪曲：只改这张盘的那份序，别的盘与曲库都不动（乙档）。 */
    fun movePlaylistEntry(playlistId: String, entryId: String, delta: Int) {
        val visible = entriesOf(playlistId)
        mutex.withLock {
            val from = visible.indexOfFirst { it.id == entryId }
            if (from < 0) return
            val to = (from + delta).coerceIn(0, visible.lastIndex)
            if (from == to) return
            val reordered = visible.toMutableList()
            reordered.add(to, reordered.removeAt(from))
            // 整份重写：顺带清掉这份序里已被移出/已删的悬空 id
            val newOrder = reordered.map { it.id }
            writeMeta(readMeta().let { it.copy(playlistOrders = it.playlistOrders + (playlistId to newOrder)) })
            cachedPlaylistOrders = cachedPlaylistOrders + (playlistId to newOrder)
        }
    }

    /**
     * 「添加音乐」在曲库档那一格：SAF 选一份 → 复制进私有目录 → 成为新条目。
     *
     * 原子性（人裁 2026-12-22 20:41:15 那条的派生要求）：写文件失败不得留下半条记录——
     * 先 tmp 写成功、再 rename、最后才追加元数据。
     */
    suspend fun import(uri: Uri): ImportResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        importBlocking(uri)
    }

    private fun importBlocking(uri: Uri): ImportResult {
        val name = displayName(uri) ?: return ImportResult.Failed("读不到文件名")
        val mime = resolveMime(uri, name)
        val extension = extensionOf(name, mime) ?: return ImportResult.Unsupported(mime)
        val declaredSize: Long? = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        } catch (_: Exception) {
            null
        }
        if (declaredSize != null && declaredSize > MAX_IMPORT_BYTES) return ImportResult.TooLarge(declaredSize)

        val entry = MusicEntry(name = name, extension = extension, mimeType = mime ?: "audio/*")
        val target = File(dir, "$ID_PART${entry.id}.$extension")
        val tmp = File(dir, target.name + WRITING_SUFFIX)
        return try {
            dir.mkdirs()
            val ok = context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
                true
            } ?: false
            if (!ok || tmp.length() == 0L) {
                tmp.delete()
                return ImportResult.Failed("复制失败")
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return ImportResult.Failed("落盘失败")
            }
            mutex.withLock {
                // 排过序之后元数据列表自身就是显示序：新条目落在最前，保住「最新在前」这个默认口径
                writeMeta(
                    readMeta().let {
                        it.copy(entries = if (it.entriesOrdered) listOf(entry) + it.entries else it.entries + entry)
                    }
                )
                cachedEntries = null
            }
            ImportResult.Accepted(entry)
        } catch (e: Exception) {
            tmp.delete()
            ImportResult.Failed("复制失败")
        }
    }

    /** 删曲库一首 = 删本体 + 清它的全部归属。 */
    fun deleteEntry(entryId: String): Boolean {
        val file = fileOf(entryId) ?: return false
        if (!file.delete()) return false
        mutex.withLock {
            writeMeta(
                readMeta().let {
                    it.copy(
                        entries = it.entries.filterNot { e -> e.id == entryId },
                        memberships = it.memberships.filterNot { m -> m.entryId == entryId },
                    )
                }
            )
            cachedEntries = null
        }
        return true
    }

    fun createPlaylist(name: String): MusicPlaylist {
        val playlist = MusicPlaylist(name = name.trim().ifEmpty { "未命名" })
        mutex.withLock {
            writeMeta(readMeta().let { it.copy(playlists = it.playlists + playlist) })
            cachedPlaylists = cachedPlaylists + playlist
        }
        return playlist
    }

    /** 只解散：文件与条目都不动（人裁 12-21 16:49:48）。 */
    fun deletePlaylist(playlistId: String) {
        mutex.withLock {
            writeMeta(
                readMeta().let {
                    it.copy(
                        playlists = it.playlists.filterNot { p -> p.id == playlistId },
                        memberships = it.memberships.filterNot { m -> m.playlistId == playlistId },
                    )
                }
            )
            cachedPlaylists = cachedPlaylists.filterNot { it.id == playlistId }
            cachedMemberships = cachedMemberships.filterNot { it.playlistId == playlistId }
        }
    }

    fun renamePlaylist(playlistId: String, name: String) {
        val trimmed = name.trim().ifEmpty { return }
        mutex.withLock {
            writeMeta(
                readMeta().let { m ->
                    m.copy(playlists = m.playlists.map { if (it.id == playlistId) it.copy(name = trimmed) else it })
                }
            )
            cachedPlaylists = cachedPlaylists.map { if (it.id == playlistId) it.copy(name = trimmed) else it }
        }
    }

    /** 把已有条目映射进这张盘（不碰文件系统、不开 SAF）。 */
    fun addMembership(entryId: String, playlistId: String) {
        if (entry(entryId) == null) return
        mutex.withLock {
            val meta = readMeta()
            if (meta.memberships.any { it.entryId == entryId && it.playlistId == playlistId }) return
            writeMeta(meta.copy(memberships = meta.memberships + MusicMembership(entryId, playlistId)))
            cachedMemberships = cachedMemberships + MusicMembership(entryId, playlistId)
        }
    }

    /** 在盘档把某首弄出去：只去掉这一条归属，文件不动。 */
    fun removeMembership(entryId: String, playlistId: String) {
        mutex.withLock {
            writeMeta(
                readMeta().let {
                    it.copy(memberships = it.memberships.filterNot { m -> m.entryId == entryId && m.playlistId == playlistId })
                }
            )
            cachedMemberships = cachedMemberships.filterNot { m -> m.entryId == entryId && m.playlistId == playlistId }
        }
    }

    /** 跨盘搜索：命中展示名，返回条目本身（「全库」在新模型下就是曲库）。 */
    fun search(query: String): List<MusicEntry> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return entries().filter { it.title.contains(q, ignoreCase = true) }
    }

    /** content URI 的展示名（SAF 元数据），拿不到退回路径末段（先例 `AttachmentStore.kt:184-191`）。 */
    private fun displayName(uri: Uri): String? {
        val fromMetadata = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
        return fromMetadata ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveMime(uri: Uri, name: String): String? =
        context.contentResolver.getType(uri) ?: FORMATS.firstOrNull { name.substringAfterLast('.', "").lowercase() == it }
            ?.let { "audio/$it" }

    private fun fileOf(entryId: String): File? =
        dir.listFiles { f -> f.name.startsWith("$ID_PART$entryId.") && !f.name.endsWith(WRITING_SUFFIX) }
            ?.firstOrNull()

    @Serializable
    private data class MusicMeta(
        val entries: List<MusicEntry> = emptyList(),
        val playlists: List<MusicPlaylist> = emptyList(),
        val memberships: List<MusicMembership> = emptyList(),
        /**
         * 曲库档是否被手动排过序（人裁 2026-12-24T04:03:18 ③）。
         * 未排 = 显示序回落 addedAt「最新在前」（提案裁过的默认口径）；
         * 排过 = 显示序就是 entries 列表自身的顺序。
         */
        val entriesOrdered: Boolean = false,
        /** 每盘一份自己的序（人裁 2026-12-24T04:03:18 乙档）：playlistId → entryId 顺序，互不影响。 */
        val playlistOrders: Map<String, List<String>> = emptyMap(),
    )

    private fun readMeta(): MusicMeta = try {
        if (!metaFile.exists()) MusicMeta() else SERIALIZER.decodeFromString(MusicMeta.serializer(), metaFile.readText())
    } catch (e: Exception) {
        // 元数据坏了不牵连条目本体：文件还在就还是曲库，只是归属与展示名回落。
        MusicMeta()
    }

    private fun writeMeta(meta: MusicMeta) {
        val tmp = File(dir, META_FILE_NAME + WRITING_SUFFIX)
        tmp.writeText(SERIALIZER.encodeToString(MusicMeta.serializer(), meta))
        if (!tmp.renameTo(metaFile)) {
            metaFile.delete()
            if (!tmp.renameTo(metaFile)) tmp.delete()
        }
    }

    companion object {
        /** 备份/导入/扫描共用的目录名（MUSIC 类别的磁盘事实源，先例 `AttachmentStore.CHAT_ATTACHMENTS_DIR`）。 */
        const val DIRECTORY_NAME = "music"

        private const val META_FILE_NAME = "meapet_music.json"
        private const val ID_PART = "m"
        private const val WRITING_SUFFIX = ".writing"

        /** 导入封顶（AI 补：防把超大文件整复制进私有目录，先例 AttachmentStore 的读入封顶）。 */
        const val MAX_IMPORT_BYTES = 512L * 1024 * 1024

        /** 六种格式白名单（人裁 2026-12-04：ogg/mp3/m4a/flac/wav，不做 MIDI/MOD；2026-12-24 验收加 opus）。 */
        val FORMATS = listOf("ogg", "mp3", "m4a", "flac", "wav", "opus")

        private val SERIALIZER = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        private fun extensionOf(name: String, mime: String?): String? {
            val fromName = name.substringAfterLast('.', "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
            if (fromName in FORMATS) return fromName
            return when (mime) {
                "audio/ogg", "application/ogg" -> "ogg"
                "audio/mpeg" -> "mp3"
                "audio/mp4", "audio/m4a", "audio/aac" -> "m4a"
                "audio/flac", "audio/x-flac" -> "flac"
                "audio/wav", "audio/x-wav", "audio/vnd.wave" -> "wav"
                else -> null
            }
        }
    }

    sealed interface ImportResult {
        data class Accepted(val entry: MusicEntry) : ImportResult
        data class Unsupported(val mime: String?) : ImportResult
        data class TooLarge(val bytes: Long) : ImportResult
        data class Failed(val reason: String) : ImportResult
    }
}
