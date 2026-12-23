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

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.meapet.mobile.R
import com.meapet.mobile.dataconv.dataConversionCauseMessage
import com.meapet.mobile.dataconv.isDataConversionFailure
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

class BackupImportTest {

    /** 文案桩（i18n 批E）：inspector/importer 拒绝文案走注入 resolver，断言钉「«R<id>»:args」形。 */
    private fun stubText(res: Int, vararg args: Any?): String = "«R$res»:" + args.joinToString(":")

    private val pw = "口令1".toCharArray()
    private val dir: File = Files.createTempDirectory("import_probe").toFile()
    private val chatText = """[{"role":"user","content":"你好"}]"""

    private fun makePackage(selected: Set<BackupCategory> = BackupCategory.values().toSet()): File {
        val wallpaper = File(dir, "wallpaper_42.jpg").apply { writeBytes(ByteArray(11) { 9 }) }
        val avatar = File(dir, "avatar_42.png").apply { writeBytes(ByteArray(7) { 3 }) }
        // 形象：一套导入的 Live2D（目录 + meta.json），导出会打成一个内嵌 bundle
        val petRoot = File(dir, "pet").apply { mkdirs() }
        File(petRoot, "live2d-7").apply { mkdirs() }
        File(petRoot, "live2d-7/meta.json").writeText("""{"name":"测试形象","type":"live2d"}""")
        File(petRoot, "live2d-7/mea.model3.json").writeText("{}")
        // 聊天附件：落盘文件 <id>.<ext>，导出打成一个内嵌 bundle
        val attachments = File(dir, "chat_attachments").apply { mkdirs() }
        File(attachments, "att-1.jpg").writeBytes(ByteArray(5) { 6 })
        File(attachments, "att-2.txt").writeText("附件正文")
        // 曲库（music-player）：曲目本体 + 元数据 JSON，整个目录打成一个内嵌 bundle
        val music = File(dir, "music").apply { mkdirs() }
        File(music, "m-11111111-1111-1111-1111-111111111111.mp3").writeBytes(ByteArray(9) { 7 })
        File(music, "meapet_music.json").writeText("""{"entries":[],"playlists":[],"memberships":[]}""")
        val items = BackupCollector.collect(
            selected,
            BackupSources(
                settingsPrefs = mutablePreferencesOf().apply {
                    this[stringPreferencesKey("model")] = "导入回来的模型"
                    this[stringPreferencesKey("api_key")] = "sk-SECRET"
                },
                chatText = chatText,
                memoryText = "[]",
                knowledgeText = "[]",
                notesText = "[]",
                wallpaperFile = wallpaper,
                avatarFile = avatar,
                petFormsDir = petRoot,
                selectedPetForm = "live2d:live2d-7",
                cacheDir = dir,
                attachmentFilesDir = attachments,
                musicFilesDir = music,
                searchHistoryText = "[\"历史词\"]",
                knowledgeClearedDate = "2026-12-01",
            )
        )
        val zip = File(dir, "pkg_${System.nanoTime()}.zip")
        FileOutputStream(zip).use { sink ->
            runBlocking { BackupExporter.writeBackup(sink, "口令1".toCharArray(), items, "2026-10-20T040000Z") }
        }
        return zip
    }

    private class FakeApplier : BackupApplier {
        val received = mutableMapOf<BackupCategory, String>()
        val landed = mutableListOf<BackupCategory>()
        val rolledBack = mutableListOf<BackupCategory>()
        var wallpaperName: String? = null
        var wallpaperBytes: ByteArray? = null
        var failOn: BackupCategory? = null

        /** 按类别注入任意异常（转换失败测试用：家族异常要与普通失败分流）。 */
        var failWith: ((BackupCategory) -> Throwable?)? = null

        override suspend fun applySettings(json: String): BackupUndo? = touch(BackupCategory.SETTINGS, json)
        override suspend fun applyCredentials(json: String): BackupUndo? = touch(BackupCategory.CREDENTIALS, json)
        override suspend fun applyLlzApiKey(plainKey: String): BackupUndo? = touch(BackupCategory.CREDENTIALS, plainKey)
        override suspend fun applyChat(text: String): BackupUndo? = touch(BackupCategory.CHAT, text)
        override suspend fun applyMemory(text: String): BackupUndo? = touch(BackupCategory.MEMORY, text)
        override suspend fun applyKnowledge(text: String): BackupUndo? = touch(BackupCategory.KNOWLEDGE, text)
        override suspend fun applyNotes(text: String): BackupUndo? = touch(BackupCategory.NOTES, text)
        override suspend fun applyLocalState(json: String): BackupUndo? = touch(BackupCategory.LOCAL_STATE, json)

        var petBundleBytes: ByteArray? = null

        override suspend fun applyPetForms(bundle: File): BackupUndo? {
            if (failOn == BackupCategory.PET_FORM) throw IllegalStateException("boom-pet")
            petBundleBytes = bundle.readBytes()
            landed += BackupCategory.PET_FORM
            return suspend { rolledBack += BackupCategory.PET_FORM }
        }

        var attachmentsBundleBytes: ByteArray? = null

        override suspend fun applyAttachments(bundle: File): BackupUndo? {
            if (failOn == BackupCategory.ATTACHMENTS) throw IllegalStateException("boom-attachments")
            attachmentsBundleBytes = bundle.readBytes()
            landed += BackupCategory.ATTACHMENTS
            return suspend { rolledBack += BackupCategory.ATTACHMENTS }
        }

        var musicBundleBytes: ByteArray? = null

        override suspend fun applyMusic(bundle: File): BackupUndo? {
            if (failOn == BackupCategory.MUSIC) throw IllegalStateException("boom-music")
            musicBundleBytes = bundle.readBytes()
            landed += BackupCategory.MUSIC
            return suspend { rolledBack += BackupCategory.MUSIC }
        }

        var avatarBytes: ByteArray? = null

        override suspend fun applyAvatar(source: File): BackupUndo? {
            if (failOn == BackupCategory.AVATAR) throw IllegalStateException("boom-avatar")
            avatarBytes = source.readBytes()
            landed += BackupCategory.AVATAR
            return suspend { rolledBack += BackupCategory.AVATAR }
        }

        override suspend fun applyWallpaper(fileName: String, source: File): BackupUndo? {
            if (failOn == BackupCategory.WALLPAPER) throw IllegalStateException("boom-wallpaper")
            wallpaperName = fileName
            wallpaperBytes = source.readBytes()
            landed += BackupCategory.WALLPAPER
            return { rolledBack += BackupCategory.WALLPAPER }
        }

        private fun touch(category: BackupCategory, text: String): BackupUndo? {
            failWith?.invoke(category)?.let { throw it }
            if (failOn == category) throw IllegalStateException("boom-$category")
            received[category] = text
            landed += category
            return { rolledBack += category }
        }
    }

    @Test
    fun roundTrip_exportThenImport_returnsWhatWentIn() {
        val zip = makePackage()
        val applier = FakeApplier()
        val summary = runBlocking { BackupImporter(applier, ::stubText).import(zip, "口令1".toCharArray(), BackupCategory.values().toSet()) }
        assertEquals(BackupCategory.values().toSet(), summary.applied)
        assertEquals(BackupCategory.values().toSet(), applier.landed.toSet())
        assertEquals("2026-10-20T040000Z", summary.createdAt)
        assertEquals(chatText, applier.received[BackupCategory.CHAT])
        assertEquals("[]", applier.received[BackupCategory.MEMORY])
        assertEquals("[]", applier.received[BackupCategory.KNOWLEDGE])
        assertEquals("[]", applier.received[BackupCategory.NOTES])
        // 本地状态（2026-12-07 严格口径）：搜索历史与清除锚点随包走
        val localState = applier.received.getValue(BackupCategory.LOCAL_STATE)
        assertTrue("搜索历史应入包", localState.contains("历史词"))
        assertTrue("清除锚点应入包", localState.contains("2026-12-01"))
        assertTrue(applier.received.getValue(BackupCategory.SETTINGS).contains("导入回来的模型"))
        assertFalse("api_key 不该绕道回来", applier.received.getValue(BackupCategory.SETTINGS).contains("sk-SECRET"))
        assertNotNull("形象 bundle 应落到 applier", applier.petBundleBytes)
        assertTrue(applier.petBundleBytes!!.isNotEmpty())
        assertEquals("wallpaper_42.jpg", applier.wallpaperName)
        assertEquals(11, applier.wallpaperBytes!!.size)
        assertEquals("头像成品应整份落到 applier", 7, applier.avatarBytes!!.size)
        assertNotNull("聊天附件 bundle 应落到 applier", applier.attachmentsBundleBytes)
        assertTrue(applier.attachmentsBundleBytes!!.isNotEmpty())
        assertNotNull("曲库 bundle 应落到 applier", applier.musicBundleBytes)
        assertTrue(applier.musicBundleBytes!!.isNotEmpty())
        // 解出的中间体不留在暂存目录
        assertNull(File(zip.parentFile, "wallpaper_in_wallpaper_42.jpg").takeIf { it.exists() })
    }

    @Test
    fun selection_limitsWhatReachesApplier() {
        val zip = makePackage()
        val applier = FakeApplier()
        val summary = runBlocking {
            BackupImporter(applier, ::stubText).import(zip, "口令1".toCharArray(), setOf(BackupCategory.CHAT))
        }
        assertEquals(setOf(BackupCategory.CHAT), summary.applied)
        assertEquals(setOf(BackupCategory.CHAT), applier.received.keys)
        assertNull(applier.wallpaperName)
    }

    @Test
    fun wrongPassword_failsBeforeAnyApply() {
        val zip = makePackage()
        val applier = FakeApplier()
        try {
            runBlocking { BackupImporter(applier, ::stubText).import(zip, "错口令".toCharArray(), BackupCategory.values().toSet()) }
            fail("错口令竟然走完导入")
        } catch (expected: Exception) {
            assertTrue("错口令应在校验阶段就挂", applier.received.isEmpty())
        }
    }

    @Test
    fun midWayFailure_rollsBackAlreadyAppliedCategories() {
        val zip = makePackage()
        val applier = FakeApplier().apply { failOn = BackupCategory.CHAT }
        try {
            runBlocking { BackupImporter(applier, ::stubText).import(zip, "口令1".toCharArray(), BackupCategory.values().toSet()) }
            fail("注入的失败点竟然没抛")
        } catch (expected: BackupImportException) {
            // 批E：包装文案进资源（backup_import_rolled_back_fmt），断言钉资源 id
            assertTrue(expected.message!!.contains(R.string.backup_import_rolled_back_fmt.toString()))
            // 回灌顺序 settings→memory→knowledge→chat；CHAT 抛错前只有前三类落了地，撤销必须逆序各来一次
            assertEquals(
                listOf(BackupCategory.SETTINGS, BackupCategory.CREDENTIALS, BackupCategory.MEMORY, BackupCategory.KNOWLEDGE, BackupCategory.NOTES),
                applier.landed
            )
            assertEquals(
                listOf(BackupCategory.NOTES, BackupCategory.KNOWLEDGE, BackupCategory.MEMORY, BackupCategory.CREDENTIALS, BackupCategory.SETTINGS),
                applier.rolledBack
            )
            assertFalse(applier.received.containsKey(BackupCategory.CHAT))
        }
    }

    /**
     * 转换失败（家族异常）走同一条整体回滚通道，但 cause 链必须原样保留——
     * 弹窗判据 [com.meapet.mobile.dataconv.isDataConversionFailure] 靠它认出
     * 「这不是普通解不动」。失败注入→备份包回退→复原的落地测试。
     */
    @Test
    fun conversionFailure_keepsCauseThroughRollbackWrapperAndRestoresPriorCategories() {
        val zip = makePackage()
        val applier = FakeApplier().apply {
            failWith = { category ->
                if (category == BackupCategory.CHAT) {
                    com.meapet.mobile.dataconv.FormatTooNewException("会话文件", foundVersion = 9, supported = 2)
                } else null
            }
        }
        try {
            runBlocking { BackupImporter(applier, ::stubText).import(zip, "口令1".toCharArray(), BackupCategory.values().toSet()) }
            fail("转换失败竟然没抛")
        } catch (expected: BackupImportException) {
            assertTrue(
                "弹窗判据必须穿过 BackupImportException 认出家族异常",
                expected.isDataConversionFailure(),
            )
            assertEquals("会话文件 版本 9 比支持的最高版本 2 新", expected.dataConversionCauseMessage())
            // 回灌顺序 settings→memory→knowledge→chat；CHAT 转换失败前前三类已落地，撤销逆序各来一次
            assertEquals(
                listOf(BackupCategory.SETTINGS, BackupCategory.CREDENTIALS, BackupCategory.MEMORY, BackupCategory.KNOWLEDGE, BackupCategory.NOTES),
                applier.landed
            )
            assertEquals(
                listOf(BackupCategory.NOTES, BackupCategory.KNOWLEDGE, BackupCategory.MEMORY, BackupCategory.CREDENTIALS, BackupCategory.SETTINGS),
                applier.rolledBack
            )
            assertFalse(applier.received.containsKey(BackupCategory.CHAT))
        }
    }

    /** 首位（settings）就转换失败：没有已落类别，回滚不得误伤。 */
    @Test
    fun conversionFailureOnFirstCategory_rollsBackNothing() {
        val zip = makePackage()
        val applier = FakeApplier().apply {
            failWith = { category ->
                if (category == BackupCategory.SETTINGS) {
                    com.meapet.mobile.dataconv.MissingStepException("记忆", 2)
                } else null
            }
        }
        try {
            runBlocking { BackupImporter(applier, ::stubText).import(zip, "口令1".toCharArray(), BackupCategory.values().toSet()) }
            fail("转换失败竟然没抛")
        } catch (expected: BackupImportException) {
            assertTrue(expected.isDataConversionFailure())
            assertTrue(applier.landed.isEmpty())
            assertTrue("没有已落类别就不得有回滚动作", applier.rolledBack.isEmpty())
        }
    }

    @Test
    fun tamperedPackage_rejectedByFormatOrSchema() {
        // 手工造三种坏包：未知路径条目 / schema 过新 / manifest 缺该条目
        // "过新"的例子从 chat=2 改成 chat=3：会话条目已升到 2（裸数组→带 dataVersion 的信封），
        // 2 现在是当前版；1 也仍然收（走单向升级链），收旧拒新由 BackupFormat 那条规则保证。
        listOf(
            Triple("files/unknown", 1, true),
            Triple("files/chat", 3, true),
            Triple("files/chat", 1, false),
        ).forEach { (path, schema, registerInManifest) ->
            val zip = File(dir, "bad_${path.replace('/', '_')}_${schema}_${registerInManifest}.zip")
            val manifest = BackupManifest(
                format = BackupFormat.SUPPORTED_FORMAT,
                createdAt = "t",
                entries = if (registerInManifest) listOf(ManifestEntry("chat", schema, 2, path)) else emptyList(),
            )
            FileOutputStream(zip).use { sink ->
                ZipOutputStream(sink, "口令1".toCharArray()).use { zipOut ->
                    zipOut.putNextEntry(entryParams(path, 2))
                    zipOut.write("hi".toByteArray())
                    zipOut.closeEntry()
                    val mb = BackupFormat.encode(manifest).toByteArray(Charsets.UTF_8)
                    zipOut.putNextEntry(entryParams(BackupExporter.MANIFEST_ENTRY, mb.size.toLong()))
                    zipOut.write(mb)
                    zipOut.closeEntry()
                }
            }
            try {
                BackupInspector.inspect(zip, "口令1".toCharArray(), ::stubText)
                fail("坏包竟然通过校验: $path schema=$schema registered=$registerInManifest")
            } catch (expected: ManifestRejectException) {
                assertTrue(expected.message!!.isNotBlank())
            }
        }
    }

    private fun entryParams(path: String, size: Long) = ZipParameters().apply {
        setEncryptFiles(true)
        setEncryptionMethod(EncryptionMethod.AES)
        setAesKeyStrength(AesKeyStrength.KEY_STRENGTH_256)
        setFileNameInZip(path)
        setEntrySize(size)
        setCompressionMethod(CompressionMethod.DEFLATE)
    }

    @Test
    fun manifestOnlyPackage_isValidButAppliesNothing() {
        val zip = File(dir, "empty.zip")
        FileOutputStream(zip).use { sink ->
            runBlocking { BackupExporter.writeBackup(sink, "口令1".toCharArray(), emptyList(), "2026-10-20T041000Z") }
        }
        val contents = BackupInspector.inspect(zip, "口令1".toCharArray(), ::stubText)
        assertEquals(emptySet<BackupCategory>(), contents.categories)
        val applier = FakeApplier()
        val summary = runBlocking {
            BackupImporter(applier, ::stubText).import(zip, "口令1".toCharArray(), BackupCategory.values().toSet())
        }
        assertTrue(summary.applied.isEmpty())
    }

    /**
     * 文本条目的内存闸：manifest 的 `bytes` 与 zip 头里的 `uncompressedSize` 都是包方自报
     * （对账只保证两者互相一致，不保证真实），deflate 对全零正文能压到千倍级，几百 KB 的包
     * 就够解出 GB 级；文本走 `readBytes` 整读进堆，所以这道闸必须按**实际读到的字节**下。
     *
     * 2026-11-05 撤掉的是**整包与二进制条目**的体积校验（形象一个条目就 100 MB 上下，
     * 卡体积等于让用户自己的包导不回自己的机器），文本这道内存闸留着——它管的是堆，不是用户的包。
     */
    @Test
    fun read_rejectsTextEntryExpandingPastTheHeapGuard() {
        val total = 65L * 1024 * 1024
        val zip = File(dir, "expands_past_cap.zip")
        val zeros = ByteArray(1024 * 1024)
        FileOutputStream(zip).use { sink ->
            ZipOutputStream(sink, "口令1".toCharArray()).use { zipOut ->
                zipOut.putNextEntry(entryParams("files/chat", total))
                repeat((total / zeros.size).toInt()) { zipOut.write(zeros) }
                zipOut.closeEntry()
                val mb = BackupFormat.encode(
                    BackupManifest(
                        format = BackupFormat.SUPPORTED_FORMAT,
                        createdAt = "t",
                        entries = listOf(ManifestEntry("chat", 1, total, "files/chat")),
                    )
                ).toByteArray(Charsets.UTF_8)
                zipOut.putNextEntry(entryParams(BackupExporter.MANIFEST_ENTRY, mb.size.toLong()))
                zipOut.write(mb)
                zipOut.closeEntry()
            }
        }
        // 校验阶段只比头与 manifest（两者自洽），放行是预期的；闸落在读正文那一步
        val contents = BackupInspector.inspect(zip, "口令1".toCharArray(), ::stubText)
        try {
            BackupInspector.readText(contents, BackupCategory.CHAT, zip, "口令1".toCharArray(), ::stubText)
            fail("65 MiB 的正文竟然被整读进内存")
        } catch (expected: ManifestRejectException) {
            // 批E：内存闸文案进资源（backup_inspect_oversize_fmt），断言钉资源 id
            assertTrue("说法要讲清这是内存闸：${expected.message}", expected.message!!.contains(R.string.backup_inspect_oversize_fmt.toString()))
        }
    }

    /**
     * 二进制条目不看体积——这条钉的是人裁的那一格：形象类别是**一个条目装整个 `filesDir/pet`**，
     * 原画质一套 8192×2 纹理实测 100 MB 上下，旧的 64 MiB 条目闸会把用户自己的包挡在门外。
     * 它走流式写盘，吃的磁盘不是堆，所以不该有字节上限。
     */
    @Test
    fun extract_writesBinaryEntryLargerThanTheOldCap() {
        val total = 65L * 1024 * 1024
        val zip = File(dir, "big_pet_form.zip")
        val zeros = ByteArray(1024 * 1024)
        FileOutputStream(zip).use { sink ->
            ZipOutputStream(sink, "口令1".toCharArray()).use { zipOut ->
                zipOut.putNextEntry(entryParams("files/pet_form", total))
                repeat((total / zeros.size).toInt()) { zipOut.write(zeros) }
                zipOut.closeEntry()
                val mb = BackupFormat.encode(
                    BackupManifest(
                        format = BackupFormat.SUPPORTED_FORMAT,
                        createdAt = "t",
                        entries = listOf(ManifestEntry("pet_form", 1, total, "files/pet_form")),
                    )
                ).toByteArray(Charsets.UTF_8)
                zipOut.putNextEntry(entryParams(BackupExporter.MANIFEST_ENTRY, mb.size.toLong()))
                zipOut.write(mb)
                zipOut.closeEntry()
            }
        }
        val contents = BackupInspector.inspect(zip, "口令1".toCharArray(), ::stubText)
        val out = File(dir, "big_pet_form_out.zip")
        assertTrue(BackupInspector.extractTo(contents, BackupCategory.PET_FORM, zip, "口令1".toCharArray(), out))
        assertEquals("解出的字节数必须整份到位，不是被截断", total, out.length())
    }
}
