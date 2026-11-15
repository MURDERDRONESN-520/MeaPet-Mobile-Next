package com.meapet.mobile.chat

import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 会话文件的**单向升级链**（照 Minecraft Java 的存档管理形状）。
 *
 * 三条最容易写歪的地方都在这里钉住：
 * - 升级前必须留档，且留的是**原样字节**（密文模式下备份也得是密的）；
 * - "文件比应用新"与"文件坏了"是两件事——前者原样留着拒载，后者才进 `.corrupt`；
 * - 升级结果要落盘，否则下次启动又重升一遍，"单向"就成了空话。
 */
class ConversationUpgradeTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val legacyV1 = """[{"role":"user","content":"旧时代的第一句"},{"role":"assistant","content":"喵"}]"""

    private fun conversationFile(dir: File) = File(dir, "meapet_conversation.json")

    @Test
    fun v1UpgradesToEnvelopeOnLoadAndBackupsOriginal() = runTest {
        val dir = tmp.newFolder()
        conversationFile(dir).writeText(legacyV1)

        val loaded = ConversationStore(dir, backgroundScope).load()
        assertEquals(2, loaded.size, "旧格式要读得出内容，不是升完就空")
        assertEquals("旧时代的第一句", loaded.first().content)

        val backup = File(dir, "meapet_conversation.json.v1.bak")
        assertEquals(legacyV1, backup.readText(), "留档必须是升级前的原样字节")
        assertTrue(conversationFile(dir).readText().contains("\"dataVersion\":2"), "升级结果要写回，单向")

        // 第二次启动走正常读，不再重复留档
        val before = backup.lastModified()
        ConversationStore(dir, backgroundScope).load()
        assertEquals(before, backup.lastModified(), "已是当前版本就不该再跑升级")
    }

    @Test
    fun newerFileIsRefusedWithoutTouchingDisk() = runTest {
        val dir = tmp.newFolder()
        val future = """{"dataVersion":99,"messages":[{"role":"user","content":"来自未来"}]}"""
        conversationFile(dir).writeText(future)

        val loaded = ConversationStore(dir, backgroundScope).load()

        assertEquals(emptyList(), loaded, "读不懂新版本只能返回空，绝不能猜")
        assertEquals(future, conversationFile(dir).readText(), "拒载不许动文件——它不是坏文件")
        assertFalse(File(dir, "meapet_conversation.json.corrupt").exists(), "把新数据挪进 .corrupt 等于毁掉它")
        assertFalse(File(dir, "meapet_conversation.json.v99.bak").exists())
    }

    @Test
    fun envelopeRoundTripKeepsEveryField() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir, backgroundScope)
        val messages = listOf(
            ChatMessage(role = ChatRole.user, content = "带标记的注入", injected = true),
            ChatMessage(role = ChatRole.assistant, content = "前情摘要", summary = true),
            ChatMessage(role = ChatRole.user, content = "没送达的那句", failed = true),
            ChatMessage(role = ChatRole.assistant, content = "带记忆协议", memoryOpsBlock = "```memory\n[]\n```"),
        )
        store.persist(messages, 0)

        assertEquals(messages, ConversationStore(dir, backgroundScope).load())
    }

    @Test
    fun corruptedJsonStillGoesToCorruptChannel() = runTest {
        val dir = tmp.newFolder()
        conversationFile(dir).writeText("{这不是会话文件")

        assertEquals(emptyList(), ConversationStore(dir, backgroundScope).load())

        assertTrue(File(dir, "meapet_conversation.json.corrupt").exists(), "真坏了才走 .corrupt")
        assertFalse(File(dir, "meapet_conversation.json.v1.bak").exists())
    }

    @Test
    fun importAcceptsV1AndV2AndRejectsNewer() = runTest {
        val store = ConversationStore(tmp.newFolder(), backgroundScope)

        assertEquals(2, store.parseSnapshot(legacyV1)?.size, "v1 包走同一条升级链导入")
        val v2 = ConversationFormat.write(ConversationEnvelope(messages = listOf(ChatMessage(role = ChatRole.user, content = "x"))))
        assertEquals(1, store.parseSnapshot(v2)?.size)
        assertNull(store.parseSnapshot("""{"dataVersion":99,"messages":[]}"""), "过新的包整类拒绝")
        assertNull(store.parseSnapshot("""{"messages":[]}"""), "缺 dataVersion 的信封不猜版本")
    }

    /**
     * 游标是持久化状态的一部分。丢掉它的后果不是报错而是账单：
     * 下次启动按游标 0 组装上下文，第一次请求就把全量历史发给模型。
     */
    @Test
    fun contextStartRoundTripsAndNeverShrinksHistory() = runTest {
        val dir = tmp.newFolder()
        val writer = ConversationManager(contextBudget = 6, contextBatch = 4, store = ConversationStore(dir, backgroundScope))
        repeat(20) { writer.addMessage(ChatMessage(role = ChatRole.user, content = "m$it")) }
        val start = writer.contextStartPosition
        val sent = writer.contextWindow().size
        assertEquals(20, writer.size, "越预算也不该少历史")
        assertTrue(sent <= 6, "窗口按预算收，实际=$sent")

        val reader = ConversationStore(dir, backgroundScope).loadEnvelope()
        assertEquals(start, reader.contextStart, "游标必须原样回来")
        assertEquals(20, reader.messages.size)

        val reopened = ConversationManager(contextBudget = 6, contextBatch = 4)
        reopened.restore(reader)
        assertEquals(start, reopened.contextStartPosition, "restore 不该平移游标")
        assertEquals(sent, reopened.contextWindow().size)
    }

    @Test
    fun formatReadReportsWhereItCameFrom() {
        val fromV1 = ConversationFormat.read(legacyV1)
        assertEquals(1, fromV1.fromVersion)
        assertTrue(fromV1.needsWriteBack)

        val current = ConversationFormat.read(
            ConversationFormat.write(ConversationEnvelope(messages = listOf(ChatMessage(role = ChatRole.user, content = "x"))))
        )
        assertEquals(ConversationFormat.CURRENT_VERSION, current.fromVersion)
        assertFalse(current.needsWriteBack)
    }

    @Test
    fun tooNewThrowsWithTheVersionItFound() {
        try {
            ConversationFormat.read("""{"dataVersion":7,"messages":[]}""")
            kotlin.test.fail("过新版本必须抛 ConversationTooNewException")
        } catch (expected: ConversationTooNewException) {
            assertEquals(7, expected.foundVersion, "提示里要带上它实际看到的版本号，否则用户无法判断该升到哪")
        }
    }

    @Test
    fun compactCopyIsAlsoAnEnvelopeSoItStaysReadable() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir, backgroundScope)
        val name = assertNotNull(store.writeCompactCopy(listOf(ChatMessage(role = ChatRole.user, content = "被压掉的原文")), "20261116-0101"))
        val copy = File(dir, name)

        assertTrue(copy.readText().contains("\"dataVersion\":2"), "副本与正式历史共用一条写路，格式也必须一致")
        assertEquals(1, ConversationStore(dir, backgroundScope).parseSnapshot(copy.readText())?.size, "副本要按同一口径读得回来")
    }
}
