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

package com.meapet.mobile.db

import androidx.room.Room
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationEnvelope
import com.meapet.mobile.chat.ConversationFormat
import com.meapet.mobile.chat.ConversationShards
import com.meapet.mobile.chat.JsonConversationStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * 会话库（RoomConversationStore）的 JVM 单测：差分写路、水位归档、JSON 迁移、生成式导出。
 *
 * 全部走明文库（factory=null）：加密路在 JVM 上开不了真库（见 [RoomDaoRobolectricTest]
 * 的边界钉子），所以密态开库的判定不在这里测——加密只进 instrumented。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomConversationStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val nov = YearMonth.of(2026, 11)

    /** 按系统时区构造时间戳（period 列用的是 systemDefault，别引入时区假设）。 */
    private fun ts(month: Int, day: Int): Long =
        LocalDate.of(2026, month, day).atTime(12, 0).atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli()

    private fun msg(id: String, month: Int, day: Int, content: String = "内容-$id", role: ChatRole = ChatRole.user) =
        ChatMessage(role = role, content = content, id = id, timestamp = ts(month, day))

    private fun envelope(messages: List<ChatMessage>, contextStart: Int = 0) =
        ConversationEnvelope(messages = messages, contextStart = contextStart)

    private fun buildStore(
        scope: CoroutineScope,
        nowMonth: () -> YearMonth = { nov },
        writeDispatcher: CoroutineDispatcher = Dispatchers.IO,
        legacyDir: File = tmp.newFolder(),
    ): RoomConversationStore = RoomConversationStore(
        context = RuntimeEnvironment.getApplication(),
        scope = scope,
        factoryProvider = { null },
        legacy = JsonConversationStore(legacyDir, CoroutineScope(Dispatchers.Unconfined)),
        keyBlobFile = null,
        nowMonth = nowMonth,
        writeDispatcher = writeDispatcher,
    )

    @Before
    fun wipeDb() {
        // Robolectric 的应用目录在测试之间不保证干净；库文件三件套先扫掉再开
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(ChatDatabase.NAME)
        listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm")).forEach { it.delete() }
        // Robolectric 的 Room 建库要目录先在
        dbFile.parentFile?.mkdirs()
    }

    // ── 差分写路 ──────────────────────────────────────

    @Test
    fun persistThenReloadRoundTrip() = runTest {
        val dir = tmp.newFolder()
        val store = buildStore(backgroundScope, legacyDir = dir)
        store.persist(envelope(listOf(msg("a", 11, 1), msg("b", 11, 2, role = ChatRole.assistant))))

        val reloaded = buildStore(backgroundScope, legacyDir = dir).loadEnvelope()
        assertEquals(listOf("a", "b"), reloaded.messages.map { it.id })
        assertEquals("内容-b", reloaded.messages.last().content)
    }

    /** 同 id 改写（修改重发 / 失败标记）必须落库——差分比较键不是裸 id。 */
    @Test
    fun sameIdRewritePersists() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("a", 11, 1), msg("b", 11, 2))))
        store.persist(envelope(listOf(msg("a", 11, 1).copy(content = "改后的提问"), msg("b", 11, 2))))
        var loaded = store.loadEnvelope()
        assertEquals("改后的提问", loaded.messages.first { it.id == "a" }.content)

        store.persist(envelope(listOf(msg("a", 11, 1).copy(failed = true), msg("b", 11, 2))))
        loaded = store.loadEnvelope()
        assertTrue(loaded.messages.first { it.id == "a" }.failed)
    }

    @Test
    fun midInsertShiftsSuffixAndKeepsOrder() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("a", 11, 1), msg("c", 11, 3))))
        store.persist(envelope(listOf(msg("a", 11, 1), msg("b", 11, 2), msg("c", 11, 3))))
        assertEquals(listOf("a", "b", "c"), store.loadEnvelope().messages.map { it.id })
    }

    @Test
    fun middleRemovalLeavesGapButOrderSurvivesLaterAppends() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("a", 11, 1), msg("b", 11, 2), msg("c", 11, 3))))
        store.persist(envelope(listOf(msg("a", 11, 1), msg("c", 11, 3))))
        assertEquals(listOf("a", "c"), store.loadEnvelope().messages.map { it.id })
        // 删除留下 seq 空洞后继续追加：尾移算术要能跨洞工作
        store.persist(envelope(listOf(msg("a", 11, 1), msg("c", 11, 3), msg("d", 11, 4))))
        assertEquals(listOf("a", "c", "d"), store.loadEnvelope().messages.map { it.id })
    }

    /** 导入 = replaceAll：整体换血，既有 id 保留新形态、其余全换。 */
    @Test
    fun replaceAllImportSwapsContent() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("a", 11, 1), msg("b", 11, 2), msg("c", 11, 3))))
        store.persist(envelope(listOf(msg("x", 11, 1), msg("a", 11, 1).copy(content = "a-新形态"), msg("y", 11, 3))))
        val loaded = store.loadEnvelope().messages
        assertEquals(listOf("x", "a", "y"), loaded.map { it.id })
        assertEquals("a-新形态", loaded[1].content)
    }

    /** 排队中的旧快照不得倒灌更新的同步写（与 JSON 形态同一回归钉）。 */
    @Test
    fun queuedStaleSnapshotDoesNotOverwriteNewerWrite() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = buildStore(backgroundScope, writeDispatcher = dispatcher)
        store.persistAsync(envelope(listOf(msg("m1", 11, 1))))
        store.persist(envelope(listOf(msg("m1", 11, 1), msg("m2", 11, 2))))
        runCurrent()
        assertEquals(2, store.loadEnvelope().messages.size)
    }

    @Test
    fun clearPersistsEmptyActiveKeepsArchive() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("o1", 10, 1), msg("o2", 10, 2), msg("n1", 11, 1)), contextStart = 2))
        store.loadEnvelope()
        store.persist(ConversationEnvelope(messages = emptyList()))
        assertEquals(0, store.loadEnvelope().messages.size)
        assertEquals(2, store.loadArchivedPool().size)
    }

    // ── 水位归档 ──────────────────────────────────────

    @Test
    fun archiveAtLoadMovesOlderThanMonthIntoWatermark() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("o1", 10, 1), msg("o2", 10, 2), msg("n1", 11, 1)), contextStart = 2))

        val loaded = store.loadEnvelope()
        assertEquals(listOf("n1"), loaded.messages.map { it.id })
        assertEquals(0, loaded.contextStart)
        assertEquals(listOf(YearMonth.of(2026, 10)), store.archivedMonths())
        assertEquals(listOf("o1", "o2"), store.loadArchivedPool().map { it.id })
        assertEquals(listOf("o1", "o2"), store.loadArchived(YearMonth.of(2026, 10))?.messages?.map { it.id })
        assertNull(store.loadArchived(YearMonth.of(2025, 1)))
    }

    @Test
    fun archivedOpsTouchOnlyWatermarkSide() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("o1", 10, 1), msg("o2", 10, 2), msg("n1", 11, 1)), contextStart = 2))
        store.loadEnvelope()

        // 活跃行不归归档段管：水位守卫要接得住误送的 id
        assertEquals(0, store.removeFromShards(setOf("n1")))
        assertFalse(store.editInShard("n1", "不该改到"))
        assertEquals(listOf("n1"), store.loadEnvelope().messages.map { it.id })

        assertEquals(1, store.removeFromShards(setOf("o1")))
        assertEquals(listOf("o2"), store.loadArchivedPool().map { it.id })
        assertTrue(store.editInShard("o2", "改写后的十月"))
        assertEquals("改写后的十月", store.loadArchivedPool().single().content)
    }

    // ── JSON 迁移 ─────────────────────────────────────

    @Test
    fun legacyJsonMigratesIntoDbAndFilesAreRenamed() = runTest {
        val dir = tmp.newFolder()
        File(dir, ConversationShards.ACTIVE_NAME).writeText(
            ConversationFormat.write(envelope(listOf(msg("o1", 10, 1), msg("n1", 11, 1)), contextStart = 1))
        )
        File(dir, ConversationShards.shardName(YearMonth.of(2026, 9))).writeText(
            ConversationFormat.write(envelope(listOf(msg("s1", 9, 1), msg("s2", 9, 2))))
        )
        val store = buildStore(backgroundScope, legacyDir = dir)

        val loaded = store.loadEnvelope()
        assertEquals(listOf("n1"), loaded.messages.map { it.id })
        // 池子由旧到新（与 JSON 形态同口径）：九月片在前，卷进水位的十月 o1 在后
        assertEquals(listOf("s1", "s2", "o1"), store.loadArchivedPool().map { it.id })
        assertEquals(listOf(YearMonth.of(2026, 10), YearMonth.of(2026, 9)), store.archivedMonths())

        assertFalse(File(dir, ConversationShards.ACTIVE_NAME).isFile)
        assertTrue(File(dir, ConversationShards.ACTIVE_NAME + ".migrated.bak").isFile)
        assertFalse(File(dir, ConversationShards.shardName(YearMonth.of(2026, 9))).isFile)

        // 幂等：库里有数据就不再迁，二次加载结果一致
        val second = buildStore(backgroundScope, legacyDir = dir)
        assertEquals(listOf("n1"), second.loadEnvelope().messages.map { it.id })
        assertEquals(3, second.loadArchivedPool().size)
    }

    @Test
    fun corruptLegacyShardIsSkippedButRestMigrates() = runTest {
        val dir = tmp.newFolder()
        File(dir, ConversationShards.ACTIVE_NAME).writeText(
            ConversationFormat.write(envelope(listOf(msg("n1", 11, 1))))
        )
        File(dir, ConversationShards.shardName(YearMonth.of(2026, 9))).writeText("]]] 不是 JSON")
        val store = buildStore(backgroundScope, legacyDir = dir)

        assertEquals(listOf("n1"), store.loadEnvelope().messages.map { it.id })
        assertEquals(0, store.loadArchivedPool().size)
    }

    /** 比应用新的包/文件不得动手：整趟放弃、原文件原样保留。 */
    @Test
    fun tooNewLegacyFileRefusesMigrationAndStaysIntact() = runTest {
        val dir = tmp.newFolder()
        File(dir, ConversationShards.ACTIVE_NAME).writeText("""{"dataVersion":99,"messages":[]}""")
        val store = buildStore(backgroundScope, legacyDir = dir)

        assertEquals(0, store.loadEnvelope().messages.size)
        assertTrue(File(dir, ConversationShards.ACTIVE_NAME).isFile)
        assertNull(store.exportText())
    }

    // ── 10 万行级迁移（sqlite-storage-migration 待测2）──

    /** 大批量构造消息：时间戳落在当月内逐秒铺开，id 全异。 */
    private fun bulkMsg(id: String, month: YearMonth, i: Int) = ChatMessage(
        role = if (i % 2 == 0) ChatRole.assistant else ChatRole.user,
        content = "内容-$id",
        id = id,
        timestamp = month.atDay(1 + (i % 28)).atTime(12, 0).atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli(),
    )

    /**
     * 10 万行级聊天史（11 个归档月 × 9000 ＋ 活跃 1000）整体迁移：量级跑得完、
     * 归档/活跃各归各位。耗时只做冒烟上限断言，精确读数看 MIGRATION_BENCH 输出
     * （机器相关，不当契约）。
     */
    @Test
    fun hundredThousandRowLegacyMigrationCompletes() = runTest {
        val dir = tmp.newFolder()
        val months = listOf(YearMonth.of(2025, 12)) + (1..10).map { YearMonth.of(2026, it) }
        months.forEach { m ->
            val msgs = (1..9000).map { i -> bulkMsg("m-${m.monthValue}-${m.year}-${i}", m, i) }
            File(dir, ConversationShards.shardName(m)).writeText(ConversationFormat.write(envelope(msgs)))
        }
        val active = (1..1000).map { i -> bulkMsg("a-$i", YearMonth.of(2026, 11), i) }
        File(dir, ConversationShards.ACTIVE_NAME).writeText(ConversationFormat.write(envelope(active)))

        val store = buildStore(backgroundScope, legacyDir = dir)
        val t0 = System.nanoTime()
        val loaded = store.loadEnvelope()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000
        println("MIGRATION_BENCH: 100k-row legacy JSON migration took $elapsedMs ms")

        assertTrue("10 万行迁移冒烟上限 30s（实测 $elapsedMs ms）", elapsedMs < 30_000)
        assertEquals(1000, loaded.messages.size)
        assertEquals(99_000, store.loadArchivedPool().size)
        assertEquals(11, store.archivedMonths().size)

        // 迁移完成后再读一遍：正常读路（不再迁移）不能慢得离谱
        val t1 = System.nanoTime()
        buildStore(backgroundScope, legacyDir = dir).loadEnvelope()
        val readMs = (System.nanoTime() - t1) / 1_000_000
        println("MIGRATION_BENCH: post-migration read path took $readMs ms")
        assertTrue("迁移后读路冒烟上限 10s（实测 $readMs ms）", readMs < 10_000)
    }

    /**
     * 中断恢复（JVM 能钉住的那一半）：迁移事务**已提交**、但改名前进程死掉——
     * 旧 JSON 留在原地，下次启动不得重复入库、也不得把留存的旧文件再动一遍。
     * （事务中途死掉由 SQLite 原子回滚保证，JVM 造不出真进程击杀，不在此钉。）
     */
    @Test
    fun migrationCommittedButRenameLost_doesNotDoubleMigrate() = runTest {
        val dir = tmp.newFolder()
        File(dir, ConversationShards.ACTIVE_NAME).writeText(
            ConversationFormat.write(envelope(listOf(msg("n1", 11, 1))))
        )
        File(dir, ConversationShards.shardName(YearMonth.of(2026, 9))).writeText(
            ConversationFormat.write(envelope(listOf(msg("s1", 9, 1))))
        )
        val store = buildStore(backgroundScope, legacyDir = dir)
        store.loadEnvelope() // 迁移提交，旧文件改名 .migrated.bak

        // 模拟「提交后、改名前死掉」：把备份原样放回原名
        listOf(
            ConversationShards.ACTIVE_NAME,
            ConversationShards.shardName(YearMonth.of(2026, 9)),
        ).forEach { name ->
            File(dir, "$name.migrated.bak").copyTo(File(dir, name), overwrite = true)
        }

        val second = buildStore(backgroundScope, legacyDir = dir)
        second.loadEnvelope()
        assertEquals("不重复入库", listOf("s1"), second.loadArchivedPool().map { it.id })
        assertEquals("不重复入库", listOf("n1"), second.loadEnvelope().messages.map { it.id })
        assertTrue("留存的旧文件不被二次改名", File(dir, ConversationShards.ACTIVE_NAME).isFile)
        assertTrue(
            "留存的旧文件不被二次改名",
            File(dir, ConversationShards.shardName(YearMonth.of(2026, 9))).isFile,
        )
    }

    // ── 导出 ──────────────────────────────────────────

    @Test
    fun exportTextIsGeneratedActiveEnvelope() = runTest {
        val store = buildStore(backgroundScope)
        assertNull(store.exportText())
        store.persist(envelope(listOf(msg("o1", 10, 1), msg("o2", 10, 2), msg("n1", 11, 1)), contextStart = 2))
        store.loadEnvelope()

        val text = store.exportText()
        val parsed = store.parseSnapshot(requireNotNull(text))
        assertEquals(listOf("n1"), requireNotNull(parsed).map { it.id })
    }

    @Test
    fun plainDbIsNotCipherStoredData() = runTest {
        val store = buildStore(backgroundScope)
        assertFalse(store.hasCipherStoredData())
    }

    // Room 装配自检：ChatDatabase 能在同一进程里再开一个连接读同一文件
    @Test
    fun secondConnectionSeesCommittedRows() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("a", 11, 1))))
        val direct = Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            ChatDatabase::class.java,
            ChatDatabase.NAME,
        ).build()
        try {
            assertEquals(1, kotlinx.coroutines.runBlocking { direct.chatDao().countAll() })
        } finally {
            direct.close()
        }
    }

    /**
     * 拒绝开库（RefusingOpenHelperFactory，密态开库失败的兜底）：读侧返回空、导出拒绝，
     * 不假空导、不崩——这条在 JVM 上不用真 SQLCipher 也能钉住（拒绝工厂本来就是靠抛错顶住）。
     */
    @Test
    fun refusingFactory_readsEmptyAndExportRefuses() = runTest {
        val store = RoomConversationStore(
            context = RuntimeEnvironment.getApplication(),
            scope = backgroundScope,
            factoryProvider = { RefusingOpenHelperFactory("会话库密态开库不可用（测试桩）") },
            legacy = JsonConversationStore(tmp.newFolder(), CoroutineScope(Dispatchers.Unconfined)),
            keyBlobFile = File(tmp.newFolder(), DbKeyManager.KEY_BLOB_NAME).apply { writeBytes(ByteArray(1)) },
        )
        assertEquals(0, store.loadEnvelope().messages.size)
        assertTrue("blob 在盘上就该报有密存数据", store.hasCipherStoredData())
        try {
            store.exportText()
            org.junit.Assert.fail("打不开的库竟然出了导出文本")
        } catch (expected: com.meapet.mobile.security.KeyUnavailableException) {
            assertTrue(expected.message!!.contains("会话库"))
        }
    }

    // ── 时间窗取历史（messagesBetween）────────────────

    /**
     * 窗口跨水位是常态：素材采集按日取历史，归档段与活跃段都得回来。
     * 前提：先 loadEnvelope 推一次水位（o1 落进归档段），再验证窗照取。
     */
    @Test
    fun messagesBetweenCoversArchivedAndActiveAcrossWatermark() = runTest {
        val store = buildStore(backgroundScope)
        // contextStart=1：o1 在游标之前，loadEnvelope 的机会主义归档才切得动它
        store.persist(envelope(listOf(msg("o1", 10, 3), msg("n1", 11, 5)), contextStart = 1))
        store.loadEnvelope() // 机会主义归档：十月行滚进水位之下

        assertEquals(0, store.loadEnvelope().messages.count { it.id == "o1" }) // 确已归档
        val hit = store.messagesBetween(ts(10, 3), ts(11, 6))
        assertEquals(listOf("o1", "n1"), hit.map { it.id })
        // 只问归档段里的那天，也照取——水位不是这条查询的边界
        assertEquals(listOf("o1"), store.messagesBetween(ts(10, 3), ts(10, 4)).map { it.id })
    }

    /** 半开区间：`from` 含、`to` 不含（逐日窗 `day..day+1` 的契约），月界窗口不漏边。 */
    @Test
    fun messagesBetweenIsHalfOpenAndCrossesMonthBoundary() = runTest {
        val store = buildStore(backgroundScope)
        store.persist(envelope(listOf(msg("a", 10, 31), msg("b", 11, 1))))
        assertEquals(listOf("a", "b"), store.messagesBetween(ts(10, 31), ts(11, 2)).map { it.id })
        // to 排他：11-2 那天的消息不进 [11-1, 11-2)
        store.persist(envelope(listOf(msg("a", 10, 31), msg("b", 11, 1), msg("c", 11, 2))))
        assertEquals(listOf("a", "b"), store.messagesBetween(ts(10, 31), ts(11, 2)).map { it.id })
        // 空窗（from == to）什么都不给
        assertTrue(store.messagesBetween(ts(11, 1), ts(11, 1)).isEmpty())
    }

    // ── 重开现估（factoryProvider / quiescedForRekey）──

    /**
     * factoryProvider 每次开库都重新咨询：quiescedForRekey 关连接后，下一次访问按
     * 当时的判据重建（同记忆库款；会话库的归档月快读 archivedMonths 持锁故意例外，
     * 转换窗口里它宁可给旧缓存也不挡手术）。
     */
    @Test
    fun afterQuiesceNextOpenReevaluatesFactoryProvider() = runTest {
        var refusing = false
        var consults = 0
        val store = RoomConversationStore(
            context = RuntimeEnvironment.getApplication(),
            scope = backgroundScope,
            factoryProvider = {
                consults++
                if (refusing) RefusingOpenHelperFactory("会话库重开测试桩") else null
            },
            legacy = JsonConversationStore(tmp.newFolder(), CoroutineScope(Dispatchers.Unconfined)),
            keyBlobFile = null,
        )
        store.persist(envelope(listOf(msg("a", 11, 1))))
        val consultsAfterFirst = consults
        assertTrue(consultsAfterFirst >= 1)

        store.quiescedForRekey { refusing = true }
        assertTrue("拒绝工厂：读侧空", store.loadEnvelope().messages.isEmpty())
        assertTrue("重开必须重新咨询工厂", consults > consultsAfterFirst)

        // 拒绝工厂那次重开会留下一个废实例，再排空一次换回明路——同迁移器每步一排空的节奏
        store.quiescedForRekey { refusing = false }
        assertEquals(listOf("a"), store.loadEnvelope().messages.map { it.id })
    }
}
