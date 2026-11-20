package com.meapet.mobile.db

import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.meapet.mobile.knowledge.CardStatus
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeRepository
import com.meapet.mobile.knowledge.KnowledgeRetriever
import com.meapet.mobile.knowledge.KnowledgeSerialization
import com.meapet.mobile.knowledge.RetrievalPolicy
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.FakeDataKeyProvider
import com.meapet.mobile.security.KeyUnavailableException
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 知识库（RoomKnowledgeStore）的 JVM 单测：天记录读写路、事件埋点、软删除、
 * 按日替换、JSON 迁移、生成式导出。
 *
 * 全部走明文库（factory=null）：加密路在 JVM 上开不了真库（同 [RoomDaoRobolectricTest]
 * 的边界钉子）；密态开库失败的兜底用 [RefusingOpenHelperFactory] 钉（同会话/记忆库款）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomKnowledgeStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun card(
        id: String,
        date: String = "2026-11-17",
        content: String = "正文-$id",
        status: CardStatus = CardStatus.ACTIVE,
        events: List<KnowledgeEvent> = listOf(KnowledgeEvent(id = "e-$id", text = "事件-$id")),
    ) = KnowledgeCard(
        id = id,
        date = date,
        content = content,
        events = events,
        status = status,
    )

    private fun buildStore(
        legacyDir: File = tmp.newFolder(),
        keyBlobFile: File? = null,
        factory: SupportSQLiteOpenHelper.Factory? = null,
    ): RoomKnowledgeStore = RoomKnowledgeStore(
        context = RuntimeEnvironment.getApplication(),
        factoryProvider = { factory },
        legacy = KnowledgeRepository(legacyDir),
        keyBlobFile = keyBlobFile,
    )

    private fun legacyFile(dir: File): File = File(dir, "meapet_knowledge.json")

    @Before
    fun wipeDb() {
        // Robolectric 的应用目录在测试之间不保证干净；库文件三件套先扫掉再开
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(KnowledgeDatabase.NAME)
        listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm")).forEach { it.delete() }
        // Robolectric 的 Room 建库要目录先在
        dbFile.parentFile?.mkdirs()
    }

    // ── 读写路 ────────────────────────────────────────

    /** 事件列表是行内 JSON 列：round-trip 连引号换行 emoji 与 tags 一起验。 */
    @Test
    fun roundTripKeepsEventsTagsAndProse() = runTest {
        val store = buildStore()
        store.save(
            KnowledgeCard(
                id = "c1",
                date = "2026-11-11",
                content = "海边\n多行\"引号\"🐱",
                summary = "一行摘要",
                events = listOf(
                    KnowledgeEvent(id = "e-sea", text = "主人带我去看了海", tags = listOf("海边", "sea")),
                    KnowledgeEvent(id = "e-park", text = "傍晚去了公园", occurredAt = 1_700_000_000_000L),
                ),
            )
        )

        val reloaded = buildStore().findById("c1")!!
        assertEquals("海边\n多行\"引号\"🐱", reloaded.content)
        assertEquals("一行摘要", reloaded.summary)
        assertEquals(2, reloaded.events.size)
        val sea = reloaded.events.first { it.id == "e-sea" }
        assertEquals("主人带我去看了海", sea.text)
        assertEquals(listOf("海边", "sea"), sea.tags)
        assertEquals(1_700_000_000_000L, reloaded.events.first { it.id == "e-park" }.occurredAt)
    }

    // ── 按日替换与软删除 ──────────────────────────────

    @Test
    fun saveForDateReplacesSameDayRegardlessOfIdOrStatus() = runTest {
        val store = buildStore()
        store.save(card("v1", date = "2026-11-11", content = "第一版"))

        // 同日不同 id：按日整条替换（不看 id），换下的旧记录交还
        val previous = requireNotNull(store.saveForDate(card("v2", date = "2026-11-11", content = "重生成")))
        assertEquals("v1", previous.id)
        assertEquals(listOf("v2"), store.all().map { it.id })

        // 空日没有旧记录
        assertNull(store.saveForDate(card("v3", date = "2026-11-12")))

        // 按日匹配不看状态：废掉的旧记录也算"今天已有"，照样整条替换
        store.save(card("gone", date = "2026-11-13", status = CardStatus.DISCARDED))
        val prevDiscarded = requireNotNull(store.saveForDate(card("fresh", date = "2026-11-13")))
        assertEquals("gone", prevDiscarded.id)
        assertEquals(CardStatus.DISCARDED, prevDiscarded.status)
        assertEquals(setOf("v2", "v3", "fresh"), store.all().map { it.id }.toSet())
    }

    /** JSON 形态允许同日不同 id 并存（save 按 id 覆盖）：date 列不能设唯一，按日取看的是状态。 */
    @Test
    fun byDateSkipsDiscardedAndToleratesDuplicateDates() = runTest {
        val store = buildStore()
        store.save(card("kept", date = "2026-11-11"))
        store.save(card("dead", date = "2026-11-11", status = CardStatus.DISCARDED))
        assertEquals("kept", store.byDate("2026-11-11")?.id)
        assertNull(store.byDate("2026-11-99"))
    }

    @Test
    fun discardIsSoftDeleteAndRetrievalSeesOnlyActive() = runTest {
        val store = buildStore()
        store.save(card("a"))
        store.save(card("b", status = CardStatus.DRAFT))
        store.save(card("c", status = CardStatus.DISCARDED))
        assertEquals(listOf("a"), store.retrievable().map { it.id })
        assertEquals(setOf("a", "b", "c"), store.all().map { it.id }.toSet())

        // 软删除：只打标不物理删——历史保留，检索面立即消失
        store.discard("a")
        assertEquals(0, store.retrievable().size)
        assertEquals(3, store.all().size)
        assertEquals(CardStatus.DISCARDED, store.findById("a")?.status)

        // 找不到的 id 静默跳过
        store.discard("不存在")
        assertEquals(3, store.all().size)
    }

    /** 物理删除与软删的分界：行从盘上消失，all() 不留 DISCARDED 痕，重开库也回不来。 */
    @Test
    fun removeIsPhysicalDeleteNoDiscardedTrace() = runTest {
        val store = buildStore()
        store.save(card("a"))
        store.save(card("b"))
        store.remove("a")
        assertEquals(listOf("b"), store.retrievable().map { it.id })
        assertEquals(listOf("b"), store.all().map { it.id })
        assertNull(store.findById("a"))

        // 换个实例重开同一库文件：行真没了，不是缓存
        assertEquals(listOf("b"), buildStore().all().map { it.id })

        // 找不到的 id 静默跳过
        store.remove("不存在")
        assertEquals(listOf("b"), store.all().map { it.id })
    }

    /** 时间主路的过滤窗口：两端都含、按日升序、废掉的不出现。 */
    @Test
    fun dateRangeIsInclusiveAndSorted() = runTest {
        val store = buildStore()
        store.save(card("a", date = "2026-11-09"))
        store.save(card("b", date = "2026-11-10"))
        store.save(card("c", date = "2026-11-15"))
        store.save(card("d", date = "2026-11-16"))
        store.save(card("e", date = "2026-11-10", status = CardStatus.DISCARDED))
        assertEquals(
            listOf("b", "c"),
            store.inDateRange("2026-11-10", "2026-11-15").map { it.id },
        )
    }

    // ── 命中埋点 ──────────────────────────────────────

    /** 埋点落事件上并持久化；天记录的 updatedAt 原地不动（埋点是检索元数据不是内容变更）。 */
    @Test
    fun hitCountingLandsOnEventAndKeepsUpdatedAt() = runTest {
        val store = buildStore()
        store.save(
            KnowledgeCard(
                id = "c1",
                date = "2026-11-11",
                content = "正文",
                events = listOf(
                    KnowledgeEvent(id = "e-1", text = "看了海"),
                    KnowledgeEvent(id = "e-2", text = "去了公园"),
                ),
            )
        )
        val before = requireNotNull(store.findById("c1"))
        store.touchEventHit("e-1", 123L)

        val after = buildStore().findById("c1")!!
        val hit = after.events.first { it.id == "e-1" }
        assertEquals(1, hit.hitCount)
        assertEquals(123L, hit.lastHitAt)
        assertEquals(0, after.events.first { it.id == "e-2" }.hitCount)
        assertEquals("埋点不 bump 天记录 updatedAt", before.updatedAt, after.updatedAt)

        // 找不到的事件静默跳过
        store.touchEventHit("不存在", 456L)
        assertEquals(1, buildStore().findById("c1")!!.events.first { it.id == "e-1" }.hitCount)
    }

    // ── 导入与回滚 ────────────────────────────────────

    @Test
    fun replaceWithValidInvalidUndo() = runTest {
        val store = buildStore()
        store.save(card("a1", date = "2026-11-01"))

        val valid = KnowledgeSerialization.encode(
            listOf(card("x1", date = "2026-11-02"), card("x2", date = "2026-11-03"))
        )
        val previous = requireNotNull(store.replaceWith(valid))
        assertEquals(listOf("a1"), previous.map { it.id })
        assertEquals(setOf("x1", "x2"), store.all().map { it.id }.toSet())

        // 解不动：原样返回 null 且一个字节都不动
        assertNull(store.replaceWith("]]] 不是 JSON"))
        assertEquals(setOf("x1", "x2"), store.all().map { it.id }.toSet())

        // 回滚：把 replaceWith 交还的那份原样装回
        store.restoreAll(previous)
        assertEquals(listOf("a1"), store.all().map { it.id })
    }

    // ── JSON 迁移 ─────────────────────────────────────

    @Test
    fun legacyJsonMigratesAndRenamesIdempotent() = runTest {
        val dir = tmp.newFolder()
        legacyFile(dir).writeText(
            KnowledgeSerialization.encode(listOf(card("m1", date = "2026-11-01"), card("m2", date = "2026-11-02")))
        )
        val store = buildStore(legacyDir = dir)
        assertEquals(setOf("m1", "m2"), store.all().map { it.id }.toSet())

        assertFalse(legacyFile(dir).isFile)
        assertTrue(legacyFile(dir).path + ".migrated.bak", File(legacyFile(dir).path + ".migrated.bak").isFile)

        // 幂等：库里有数据就不再迁，二次建库结果一致
        val second = buildStore(legacyDir = dir)
        assertEquals(setOf("m1", "m2"), second.all().map { it.id }.toSet())
    }

    @Test
    fun freshInstallNothingToMigrate() = runTest {
        val store = buildStore(legacyDir = tmp.newFolder())
        assertEquals(0, store.all().size)
        assertNull(store.exportText())
    }

    /** 密钥解不开的旧档不得动手：整趟放弃、文件原样、库里保持空，下次启动再试。 */
    @Test
    fun refusedCipherLegacyStaysUntouched() = runTest {
        val dir = tmp.newFolder()
        CipherFileFormat.encodeToFile(
            KnowledgeSerialization.encode(listOf(card("m1"))).encodeToByteArray(),
            FakeDataKeyProvider(),
            legacyFile(dir),
        )
        val store = buildStore(legacyDir = dir)

        assertEquals(0, store.all().size)
        assertTrue(legacyFile(dir).isFile)
        assertFalse(File(legacyFile(dir).path + ".migrated.bak").isFile)
    }

    // ── 导出与密态判断 ────────────────────────────────

    @Test
    fun exportTextIsGeneratedOrNullWhenEmpty() = runTest {
        val store = buildStore()
        assertNull(store.exportText())
        store.save(card("m1", content = "导出我"))
        val decoded = KnowledgeSerialization.decode(requireNotNull(store.exportText()))
        assertEquals(1, decoded.size)
        assertEquals("m1", decoded.single().id)
        assertEquals("导出我", decoded.single().content)
    }

    @Test
    fun hasCipherStoredDataFollowsBlobFile() = runTest {
        assertFalse(buildStore().hasCipherStoredData())
        val blob = File(tmp.newFolder(), DbKeyManager.KNOWLEDGE_KEY_BLOB_NAME).apply { writeBytes(ByteArray(1)) }
        assertTrue(buildStore(keyBlobFile = blob).hasCipherStoredData())
    }

    /**
     * 拒绝开库（RefusingOpenHelperFactory，密态开库失败的兜底）：读侧返回空、导出拒绝、
     * 导入也抛（现状未动由 BackupImporter 的回滚接住）——不用真 SQLCipher 也能钉住。
     */
    @Test
    fun refusingFactoryReadsEmptyAndRefuses() = runTest {
        val blob = File(tmp.newFolder(), DbKeyManager.KNOWLEDGE_KEY_BLOB_NAME).apply { writeBytes(ByteArray(1)) }
        val store = buildStore(
            factory = RefusingOpenHelperFactory("知识库密态开库不可用（测试桩）"),
            keyBlobFile = blob,
        )
        assertEquals(0, store.all().size)
        assertTrue("blob 在盘上就该报有密存数据", store.hasCipherStoredData())
        try {
            store.exportText()
            fail("打不开的库竟然出了导出文本")
        } catch (expected: KeyUnavailableException) {
            assertTrue(expected.message!!.contains("知识库"))
        }
        assertTrue("打不开的库导入必须抛而不是装作成功", runCatching { store.replaceWith("[]") }.isFailure)
    }

    // ── 检索器下推（时间窗走库内谓词）─────────────────

    private val today = LocalDate.of(2026, 11, 18)

    /** 有窗的提问把日期谓词下推进库（Room 的 inDateRange）：窗外日子不参战，窗内短路段直通注入。 */
    @Test
    fun retrieverWindowPushdownOverRoom() = runTest {
        val store = buildStore()
        store.save(card("in", date = "2026-11-17", events = listOf(KnowledgeEvent(id = "e-in", text = "看了海"))))
        store.save(card("out", date = "2026-11-10", events = listOf(KnowledgeEvent(id = "e-out", text = "去了公园"))))

        val outcome = KnowledgeRetriever(store, emptyList()) { today }.retrieve("昨天干了啥")

        assertEquals(RetrievalPolicy.Route.INJECT, outcome.route)
        assertEquals(listOf("e-in"), outcome.hits.map { it.eventId })
        assertEquals("昨天", outcome.timePhrase)
    }

    /** 窗里没记 ≠ 库空：两个出口不同——库空 EMPTY_LIBRARY，有库但窗内无记录 NO_ENTRY_IN_WINDOW。 */
    @Test
    fun retrieverDistinguishesEmptyLibraryFromEmptyWindow() = runTest {
        assertEquals(
            RetrievalPolicy.Route.EMPTY_LIBRARY,
            KnowledgeRetriever(buildStore(), emptyList()) { today }.retrieve("昨天干了啥").route,
        )

        val store = buildStore()
        store.save(card("other", date = "2026-11-10"))
        assertEquals(
            RetrievalPolicy.Route.NO_ENTRY_IN_WINDOW,
            KnowledgeRetriever(store, emptyList()) { today }.retrieve("昨天干了啥").route,
        )
    }

    // ── 重开现估（factoryProvider / quiescedForRekey）──

    /**
     * factoryProvider 每次开库都重新咨询：quiescedForRekey 关连接后，下一次访问按
     * 当时的判据重建（同记忆库款；知识库无 JSON 步，库级转换就是它的整步）。
     */
    @Test
    fun afterQuiesceNextOpenReevaluatesFactoryProvider() = runTest {
        var refusing = false
        var consults = 0
        val store = RoomKnowledgeStore(
            context = RuntimeEnvironment.getApplication(),
            factoryProvider = {
                consults++
                if (refusing) RefusingOpenHelperFactory("知识库重开测试桩") else null
            },
            legacy = KnowledgeRepository(tmp.newFolder()),
            keyBlobFile = null,
        )
        store.save(card("c1"))
        val consultsAfterFirst = consults
        assertTrue(consultsAfterFirst >= 1)

        store.quiescedForRekey { refusing = true }
        assertTrue("拒绝工厂：读侧空", store.all().isEmpty())
        assertTrue("重开必须重新咨询工厂", consults > consultsAfterFirst)

        // 拒绝工厂那次重开会留下一个废实例，再排空一次换回明路——同迁移器每步一排空的节奏
        store.quiescedForRekey { refusing = false }
        assertEquals(listOf("c1"), store.all().map { it.id })
    }
}
