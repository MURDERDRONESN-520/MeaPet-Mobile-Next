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

import android.content.Context
import com.meapet.mobile.chat.AttachmentKind
import com.meapet.mobile.chat.AttachmentRef
import com.meapet.mobile.chat.AttachmentStore
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationEnvelope
import com.meapet.mobile.chat.ConversationFormat
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.chat.ConversationShards
import com.meapet.mobile.chat.JsonConversationStore
import com.meapet.mobile.knowledge.CardStatus
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeRepository
import com.meapet.mobile.live2d.PetFormStore
import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryRepository
import com.meapet.mobile.notes.InMemoryNoteStore
import com.meapet.mobile.notes.NoteItem
import java.io.File
import java.time.YearMonth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * data-category-clear 的 JVM 反证（逐条钉提案反证表可 JVM 化的部分）：
 * - 清聊天不留孤儿附件文件（活动段 + 归档片两头的引用都级联删）；
 * - 按 kind 清附件的真值源是引用列的 kind，不是落盘扩展名（`photo.jpg` 的 TEXT_DOC 陷阱）；
 * - 清附件保消息：文件没了、消息行与引用还在；
 * - 种类隔离：清一类不串清另一类（store 层路由）；
 * - 清除持久：换新 store 实例读同一目录，数据不得复活（非内存态假清）；
 * - 立绘清空只认已导入（缺 meta 的半成品目录不动）。
 */
class DataCategoryClearTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun attachmentDirStore(): Pair<AttachmentStore, File> {
        val dir = tmp.newFolder()
        val ctx = mock<Context>()
        whenever(ctx.filesDir).thenReturn(dir)
        val store = AttachmentStore(ctx)
        return store to File(dir, AttachmentStore.CHAT_ATTACHMENTS_DIR)
    }

    private fun ref(id: String, kind: AttachmentKind, name: String) =
        AttachmentRef(id = id, kind = kind, fileName = name, mimeType = if (kind == AttachmentKind.IMAGE) "image/jpeg" else "text/plain")

    // ── 清聊天：级联删附件，不留孤儿 ──────────────────────

    @Test
    fun `清聊天必须级联删附件文件不留孤儿`() = runTest {
        val (store, attachDir) = attachmentDirStore()
        File(attachDir, "att-1.jpg").writeBytes(byteArrayOf(1, 2, 3))
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessage(ChatMessage(role = ChatRole.user, content = "看图", attachment = ref("att-1", AttachmentKind.IMAGE, "a.jpg")))
        assertEquals(1, cm.getMessages().size)

        // ChatService.clearAllChatData 的存储语义直测（引用收集→清活动段→删文件）：
        // 引用还活在消息行里时才收得到，先清消息再收就只剩孤儿字节——顺序是这条反证的全部内容。
        val refs = cm.getMessages().mapNotNull { it.attachment }
        cm.replaceAll(emptyList())
        val deleted = store.deleteAttachments(refs)

        assertEquals("按引用删必须真删到文件", 1, deleted)
        assertFalse("孤儿字节不得留下", File(attachDir, "att-1.jpg").exists())
        assertEquals(0, cm.getMessages().size)
    }

    @Test
    fun `清聊天连归档片里的附件一并级联`() = runTest {
        val (store, attachDir) = attachmentDirStore()
        val convDir = tmp.newFolder()
        // 归档片：一条带图片引用的旧消息（时间戳落上月）
        val lastMonth = YearMonth.now().minusMonths(1)
        val oldTs = lastMonth.atDay(15).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        File(attachDir, "att-old.jpg").writeBytes(byteArrayOf(4, 5, 6))
        val archived = ChatMessage(
            role = ChatRole.user, content = "上月的图", id = "att-host", timestamp = oldTs,
            attachment = ref("att-old", AttachmentKind.IMAGE, "old.jpg"),
        )
        File(convDir, ConversationShards.shardName(lastMonth)).writeText(
            ConversationFormat.write(ConversationEnvelope(messages = listOf(archived)))
        )
        val jsonStore = JsonConversationStore(convDir, CoroutineScope(Dispatchers.Unconfined))
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = jsonStore)
        cm.addMessage(ChatMessage(role = ChatRole.user, content = "本月的一句", attachment = ref("att-now", AttachmentKind.IMAGE, "now.jpg")))
        File(attachDir, "att-now.jpg").writeBytes(byteArrayOf(7, 8, 9))

        val refs = (cm.getMessages() + cm.loadArchivedPool()).mapNotNull { it.attachment }
        assertEquals("活动段与归档片两头的引用都要收到", 2, refs.size)
        cm.replaceAll(emptyList())
        cm.clearArchivedShards()
        store.deleteAttachments(refs)

        assertFalse("归档片里的附件不得成孤儿", File(attachDir, "att-old.jpg").exists())
        assertFalse(File(attachDir, "att-now.jpg").exists())
        assertEquals("归档片本体也要收掉，不留空壳", emptyList<YearMonth>(), ConversationShards.archivedMonths(convDir))
    }

    // ── kind 按引用列，不按落盘扩展名 ─────────────────────

    @Test
    fun `按kind清附件读引用列不读扩展名`() = runTest {
        val (store, attachDir) = attachmentDirStore()
        // 陷阱形状：一个叫 photo.jpg 的文本附件——落盘是 <id>.jpg，但 kind=TEXT_DOC（kind 由 MIME 判）。
        File(attachDir, "att-doc.jpg").writeText("这是一份文本正文")
        File(attachDir, "att-img.jpg").writeBytes(byteArrayOf(1, 2))
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        cm.addMessage(ChatMessage(role = ChatRole.user, content = "读文件", attachment = ref("att-doc", AttachmentKind.TEXT_DOC, "photo.jpg")))
        cm.addMessage(ChatMessage(role = ChatRole.user, content = "看图", attachment = ref("att-img", AttachmentKind.IMAGE, "real.jpg")))

        // 清「聊天图片附件」：只删 kind==IMAGE 的引用对应文件——photo.jpg 那个字节不是图片
        val imageRefs = cm.getMessages().mapNotNull { it.attachment }.filter { it.kind == AttachmentKind.IMAGE }
        store.deleteAttachments(imageRefs)
        assertTrue("TEXT_DOC 的落盘扩展名不得骗过 kind 过滤", File(attachDir, "att-doc.jpg").exists())
        assertFalse(File(attachDir, "att-img.jpg").exists())

        // 清「聊天文件附件」才轮得到它
        val docRefs = cm.getMessages().mapNotNull { it.attachment }.filter { it.kind == AttachmentKind.TEXT_DOC }
        assertEquals(1, store.deleteAttachments(docRefs))
        assertFalse(File(attachDir, "att-doc.jpg").exists())
    }

    @Test
    fun `清附件保消息行与引用回落占位`() = runTest {
        val (store, attachDir) = attachmentDirStore()
        File(attachDir, "att-1.jpg").writeBytes(byteArrayOf(1, 2))
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE })
        val host = ChatMessage(role = ChatRole.user, content = "看图", attachment = ref("att-1", AttachmentKind.IMAGE, "a.jpg"))
        cm.addMessage(host)

        store.deleteAttachments(cm.getMessages().mapNotNull { it.attachment })

        val kept = cm.getMessages()
        assertEquals("消息行不删——清的是字节不是历史", 1, kept.size)
        assertNotNull("引用列原样不动（降级靠它给文件名占位）", kept.single().attachment)
        assertEquals("a.jpg", kept.single().attachment!!.fileName)
        // 气泡侧回落：resolvePath 找不到文件 → null → 文件名占位（attachment-input 既有降级）
        val ctx = mock<Context>()
        whenever(ctx.filesDir).thenReturn(attachDir.parentFile!!)
        assertEquals(null, AttachmentStore.resolvePath(ctx, ref("att-1", AttachmentKind.IMAGE, "a.jpg")))
    }

    // ── 种类隔离与清除持久（store 层） ────────────────────

    @Test
    fun `清知识不串清记忆与记事且重启不复活`() = runTest {
        val dir = tmp.newFolder()
        val knowledge = KnowledgeRepository(File(dir, "knowledge"))
        val memory = MemoryRepository(File(dir, "memory"))
        knowledge.save(KnowledgeCard(id = "k1", date = "2026-12-01", content = "日记正文",
            status = CardStatus.ACTIVE, events = listOf(KnowledgeEvent(id = "e-k1", text = "日记正文"))))
        memory.save(MemoryItem(id = "m1", content = "一条记忆"))

        assertEquals(1, knowledge.clearAll())

        // 换新实例读同一目录：清除必须落库，不是只清了内存缓存
        val reopened = KnowledgeRepository(File(dir, "knowledge"))
        assertEquals(0, reopened.all().size)
        // 清除锚点必须随清除落盘——补记靠它不回填已清除时段（真机「清除后反复出现 1 条」的根修）
        assertNotNull("clearAll 必须落清除锚点", reopened.clearedOn())
        assertEquals("种类隔离：清知识不得动记忆", 1, MemoryRepository(File(dir, "memory")).getAll().size)
    }

    @Test
    fun `记事清空计数与落盘`() = runTest {
        val store = InMemoryNoteStore()
        store.write(NoteItem(id = "", content = "买牛奶", kind = NoteItem.Kind.BOOLEAN))
        store.write(NoteItem(id = "", content = "写周报", kind = NoteItem.Kind.BOOLEAN))
        assertEquals(2, store.clearAll())
        assertEquals(0, store.all().size)
        assertEquals(0, store.clearAll()) // 空库再清是 0，不报错
    }

    // ── 立绘清空：只认已导入 ──────────────────────────────

    @Test
    fun `立绘清空只删已导入的目录半成品不动`() {
        val dir = tmp.newFolder()
        val ctx = mock<Context>()
        whenever(ctx.filesDir).thenReturn(dir)
        val store = PetFormStore(ctx)

        val imported = File(dir, "pet/imported-1").apply { mkdirs() }
        File(imported, PetFormStore.META).writeText("""{"name":"一套","type":"live2d"}""")
        val halfBuilt = File(dir, "pet/half-built").apply { mkdirs() } // 缺 meta：installed() 不认，clearAll 也不动

        assertEquals(1, store.installed().size)
        assertEquals(1, store.clearAll())
        assertEquals(0, store.installed().size)
        assertFalse(imported.exists())
        assertTrue("半成品的处置不归数据管理（它本来就不算导入成功）", halfBuilt.exists())
    }

    // ── ChatService 直测：清聊天全链与按 kind 清（走真实入口）──

    private val jpegBytes = byteArrayOf(1, 2, 3, 4)

    private data class ChatKit(
        val service: com.meapet.mobile.chat.ChatService,
        val store: AttachmentStore,
        val attachDir: File,
        val convDir: File,
        val conversationManager: ConversationManager,
    )

    private fun chatKit(): ChatKit {
        val root = tmp.newFolder()
        val ctx = mock<Context>()
        whenever(ctx.filesDir).thenReturn(root)
        val attachStore = AttachmentStore(ctx)
        val convDir = File(root, "conv").apply { mkdirs() }
        val jsonStore = JsonConversationStore(convDir, CoroutineScope(Dispatchers.Unconfined))
        val cm = ConversationManager(contextTokenBudget = { Int.MAX_VALUE }, store = jsonStore)
        val settings = mock<com.meapet.mobile.settings.SettingsManager>()
        val service = com.meapet.mobile.chat.ChatService(
            clientProvider = { error("数据管理路径不发请求") },
            conversationManager = cm,
            settingsManager = settings,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = { res, _ -> "«R$res»" },
            attachmentStore = attachStore,
        )
        return ChatKit(service, attachStore, File(root, AttachmentStore.CHAT_ATTACHMENTS_DIR), convDir, cm)
    }

    private fun seedAttachments(kit: ChatKit, imageIds: List<String>, docIds: List<String>) {
        imageIds.forEach { id -> File(kit.attachDir, "$id.jpg").writeBytes(jpegBytes) }
        docIds.forEach { id -> File(kit.attachDir, "$id.txt").writeText("正文 $id") }
        imageIds.forEach { id ->
            kit.conversationManager.addMessage(
                ChatMessage(role = ChatRole.user, content = "图 $id", attachment = ref(id, AttachmentKind.IMAGE, "$id.jpg"))
            )
        }
        docIds.forEach { id ->
            kit.conversationManager.addMessage(
                ChatMessage(role = ChatRole.user, content = "文 $id", attachment = ref(id, AttachmentKind.TEXT_DOC, "$id.txt"))
            )
        }
    }

    @Test
    fun `清聊天数据后活动消息与附件文件一并消失`() = runTest {
        val kit = chatKit()
        seedAttachments(kit, listOf("img-1", "img-2"), listOf("doc-1"))

        assertEquals(3, kit.service.chatDataCount())
        assertEquals(2, kit.service.attachmentRefCount(AttachmentKind.IMAGE))
        assertEquals(1, kit.service.attachmentRefCount(AttachmentKind.TEXT_DOC))

        assertEquals("按引用级联删掉的落盘文件数", 3, kit.service.clearAllChatData())
        assertEquals(0, kit.service.chatDataCount())
        assertEquals(0, kit.service.attachmentRefCount(AttachmentKind.IMAGE))
        assertTrue("活动段归零", kit.attachDir.listFiles()?.isEmpty() == true)

        // 清除持久（反证「非内存态假清」）：新 store 实例读同一目录。
        // 读盘前先 flush()（ConversationManager 的确定性落盘，MainActivity.onStop 同款）：
        // replaceAll 走 persistAsync = conflate 合并写 + Dispatchers.IO 上的 collector，
        // runTest 的虚拟时钟管不到它；全量回归负载高时 collector 可能还没把「空快照」写下去，
        // 直接 load 读到旧盘（实测 2026-12-13：全量 FAILED expected 0 but was 3、单独复跑通过）。
        kit.conversationManager.flush()
        val reloaded = JsonConversationStore(kit.convDir, CoroutineScope(Dispatchers.Unconfined)).load()
        assertEquals("消息不得从盘上复活", 0, reloaded.size)
    }

    @Test
    fun `清图片附件不动文本附件与消息`() = runTest {
        val kit = chatKit()
        seedAttachments(kit, listOf("img-1"), listOf("doc-1"))

        assertEquals(1, kit.service.clearAttachmentsByKind(AttachmentKind.IMAGE))
        assertFalse(File(kit.attachDir, "img-1.jpg").exists())
        assertTrue("文件附件的字节必须活着", File(kit.attachDir, "doc-1.txt").exists())
        // 消息行与引用都在：历史没被动过
        val messages = kit.conversationManager.getMessages()
        assertEquals(2, messages.size)
        assertTrue(messages.any { it.attachment?.kind == AttachmentKind.TEXT_DOC })
        assertEquals(1, kit.service.attachmentRefCount(AttachmentKind.TEXT_DOC))
        // 读数只数「文件还在」的引用：引用列没动，但文件已删，这一行必须归零
        // （真机实测 2026-12-05：只数引用会让清完的管理行原样显示 1 条）
        assertEquals("清完的读数必须归零", 0, kit.service.attachmentRefCount(AttachmentKind.IMAGE))
    }

    @Test
    fun `按kind清连归档片里的引用一起数到`() = runTest {
        val kit = chatKit()
        seedAttachments(kit, listOf("img-now"), listOf("doc-now"))
        // 归档一片：上月的一条图片消息
        val lastMonth = YearMonth.now().minusMonths(1)
        val oldTs = lastMonth.atDay(10).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        File(kit.attachDir, "img-old.jpg").writeBytes(jpegBytes)
        File(kit.convDir, ConversationShards.shardName(lastMonth)).writeText(
            ConversationFormat.write(
                ConversationEnvelope(
                    messages = listOf(
                        ChatMessage(role = ChatRole.user, content = "上月图", timestamp = oldTs,
                            attachment = ref("img-old", AttachmentKind.IMAGE, "img-old.jpg"))
                    )
                )
            )
        )

        assertEquals("归档引用要数进现存量", 2, kit.service.attachmentRefCount(AttachmentKind.IMAGE))
        assertEquals("活动段与归档段两头的文件都删", 2, kit.service.clearAttachmentsByKind(AttachmentKind.IMAGE))
        assertFalse(File(kit.attachDir, "img-old.jpg").exists())
        assertFalse(File(kit.attachDir, "img-now.jpg").exists())
        assertTrue(File(kit.attachDir, "doc-now.txt").exists())
    }

    @Test
    fun `清聊天连归档片本体一起收掉`() = runTest {
        val kit = chatKit()
        val lastMonth = YearMonth.now().minusMonths(2)
        val oldTs = lastMonth.atDay(3).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        File(kit.convDir, ConversationShards.shardName(lastMonth)).writeText(
            ConversationFormat.write(
                ConversationEnvelope(messages = listOf(
                    ChatMessage(role = ChatRole.user, content = "很久以前", timestamp = oldTs)
                ))
            )
        )
        assertEquals(1, kit.service.chatDataCount())

        kit.service.clearAllChatData()

        assertEquals("归档片本体不得留成空壳", emptyList<YearMonth>(), ConversationShards.archivedMonths(kit.convDir))
        assertEquals(0, kit.service.chatDataCount())
    }

    @Test
    fun `孤儿字节按扩展名归类并可被清除带走`() = runTest {
        // 真机实测形状（2026-12-05）：旧发送路径留下的 chat_attachments/<id>.jpg，
        // 消息行 attachment=None —— 按引用删与按引用数都够不着它，「已清除」在盘上就是假的。
        val kit = chatKit()
        seedAttachments(kit, listOf("img-live"), emptyList())
        File(kit.attachDir, "orphan-1.jpg").writeBytes(jpegBytes)
        File(kit.attachDir, "orphan-2.txt").writeText("孤儿正文")

        assertEquals("孤儿按扩展名数进对应行", 2, kit.service.attachmentRefCount(AttachmentKind.IMAGE))
        assertEquals(1, kit.service.attachmentRefCount(AttachmentKind.TEXT_DOC))

        // 按 kind 清：孤儿归入该行就被删（有引用的引用列优先，这里没有引用可读）
        assertEquals(2, kit.service.clearAttachmentsByKind(AttachmentKind.IMAGE))
        assertFalse(File(kit.attachDir, "orphan-1.jpg").exists())
        assertTrue("另一类的孤儿不受牵连", File(kit.attachDir, "orphan-2.txt").exists())
        assertEquals(0, kit.service.attachmentRefCount(AttachmentKind.IMAGE))

        // 清聊天：目录级归零，剩下的孤儿一并带走
        assertEquals(1, kit.service.clearAllChatData())
        assertTrue("目录不得留孤儿字节", kit.attachDir.listFiles()?.isEmpty() == true)
    }
}
