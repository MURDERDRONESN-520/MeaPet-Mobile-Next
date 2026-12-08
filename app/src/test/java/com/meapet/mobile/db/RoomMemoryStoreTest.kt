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

import com.meapet.mobile.memory.MemoryItem
import com.meapet.mobile.memory.MemoryRepository
import com.meapet.mobile.memory.MemorySerialization
import com.meapet.mobile.memory.MemoryType
import com.meapet.mobile.security.CipherFileFormat
import com.meapet.mobile.security.FakeDataKeyProvider
import com.meapet.mobile.security.KeyUnavailableException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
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
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File

/**
 * 记忆库（RoomMemoryStore）的 JVM 单测：读写路语义、淘汰、关键词检索、JSON 迁移、生成式导出。
 *
 * 全部走明文库（factory=null）：加密路在 JVM 上开不了真库（同 [RoomDaoRobolectricTest]
 * 的边界钉子）；密态开库失败的兜底用 [RefusingOpenHelperFactory] 钉（见会话库同款测试）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomMemoryStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun mem(
        id: String,
        content: String = "内容-$id",
        type: MemoryType = MemoryType.SHORT_TERM,
        importance: Float = 0.5f,
        accessCount: Int = 1,
        keywords: List<String> = emptyList(),
        createdAt: Long = 1_700_000_000_000L,
    ) = MemoryItem(
        id = id, content = content, type = type, importance = importance,
        createdAt = createdAt, lastAccessedAt = createdAt, accessCount = accessCount, keywords = keywords,
    )

    private fun buildStore(
        legacyDir: File = tmp.newFolder(),
        maxItems: Int = 500,
        keyBlobFile: File? = null,
        factory: SupportSQLiteOpenHelper.Factory? = null,
    ): RoomMemoryStore = RoomMemoryStore(
        context = RuntimeEnvironment.getApplication(),
        factoryProvider = { factory },
        legacy = MemoryRepository(legacyDir),
        keyBlobFile = keyBlobFile,
        maxItems = maxItems,
    )

    private fun legacyFile(dir: File): File = File(dir, "meapet_memories.json")

    @Before
    fun wipeDb() {
        // Robolectric 的应用目录在测试之间不保证干净；库文件三件套先扫掉再开
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(MemoryDatabase.NAME)
        listOf(dbFile, File(dbFile.path + "-wal"), File(dbFile.path + "-shm")).forEach { it.delete() }
        // Robolectric 的 Room 建库要目录先在
        dbFile.parentFile?.mkdirs()
    }

    // ── 读写路 ────────────────────────────────────────

    @Test
    fun roundTripAndImportanceOrder() = runTest {
        val store = buildStore()
        store.save(mem("m1", content = "海边\n多行\"引号\"🐱", keywords = listOf("海边", "sea")))
        store.save(mem("m2", importance = 0.9f, type = MemoryType.LONG_TERM))
        store.save(mem("m3", importance = 0.1f))

        val reloaded = buildStore().getAll()
        assertEquals(listOf("m2", "m1", "m3"), reloaded.map { it.id })
        val m1 = reloaded.first { it.id == "m1" }
        assertEquals("海边\n多行\"引号\"🐱", m1.content)
        assertEquals(listOf("海边", "sea"), m1.keywords)
    }

    @Test
    fun applyChangesBatchUpsertsAndDeletes() = runTest {
        val store = buildStore()
        store.saveAll(listOf(mem("a"), mem("b"), mem("c")))
        store.applyChanges(
            upserts = listOf(mem("b", content = "改写后的 b")),
            deleteIds = listOf("a", "c"),
        )
        val loaded = store.getAll().map { it.id to it.content }
        assertEquals(listOf("b" to "改写后的 b"), loaded)
    }

    // ── 淘汰 ──────────────────────────────────────────

    @Test
    fun evictionKeepsPermanentAndHighestWeight() = runTest {
        val store = buildStore(maxItems = 3)
        store.saveAll(
            listOf(
                mem("p1", type = MemoryType.FACTUAL, importance = 0.1f),
                mem("p2", type = MemoryType.CORE_TRAIT, importance = 0.1f),
                mem("e1", importance = 0.9f, accessCount = 5),
                mem("e2", importance = 0.5f, accessCount = 5),
                mem("e3", importance = 0.5f, accessCount = 1),
                mem("e4", importance = 0.2f, accessCount = 10),
                mem("e5", importance = 0.1f, accessCount = 1),
            )
        )
        // 事实/特质不进淘汰候选池；可淘汰类按 重要性×访问次数 留前 3（e1/e2/e4）
        assertEquals(setOf("p1", "p2", "e1", "e2", "e4"), store.getAll().map { it.id }.toSet())
    }

    @Test
    fun trimCacheKeepsFloorAndPermanent() = runTest {
        val store = buildStore()
        val bulk = (1..200).map {
            mem("s$it", importance = it / 300f, accessCount = it)
        }
        val permanent = (1..5).map { mem("f$it", type = MemoryType.FACTUAL, importance = 0.1f) }
        store.saveAll(bulk + permanent)

        store.trimCache()

        val stats = store.getStats()
        // 下限 100 与 maxItems/3=166 取大者；事实/特质一条不少
        assertEquals(166, stats.shortTermCount)
        assertEquals(5, stats.factualsCount)
    }

    // ── 人设注入与检索 ────────────────────────────────

    @Test
    fun personaFactsCapAndOrderByCreatedAt() = runTest {
        val store = buildStore()
        store.saveAll(
            listOf(
                mem("f1", type = MemoryType.FACTUAL, importance = 0.5f, createdAt = 3),
                mem("f2", type = MemoryType.FACTUAL, importance = 0.9f, createdAt = 2),
                mem("t1", type = MemoryType.CORE_TRAIT, importance = 0.8f, createdAt = 1),
                mem("t2", type = MemoryType.CORE_TRAIT, importance = 0.4f, createdAt = 4),
                mem("s1", type = MemoryType.SHORT_TERM, importance = 1f, createdAt = 5),
            )
        )
        // 短期记忆不进人设；超 maxCount 按重要性截，随后按 createdAt 升序（注入稳定性）
        val facts = store.getPersonaFacts(maxCount = 2)
        assertEquals(listOf("t1", "f2"), facts.map { it.id })
        // 只影响注入：界面/存储仍是全量
        assertEquals(5, store.getAll().size)
    }

    @Test
    fun getRelevantScoresKeywordsAndStaysPure() = runTest {
        val store = buildStore()
        store.saveAll(
            listOf(
                mem("r1", keywords = listOf("海边", "散步"), importance = 0.8f),
                mem("r2", keywords = listOf("海边"), importance = 0.9f, type = MemoryType.LONG_TERM),
                mem("r3", keywords = listOf("爬山"), importance = 0.9f),
                mem("f1", keywords = listOf("海边"), type = MemoryType.FACTUAL, importance = 1f),
                mem("r4", keywords = emptyList()),
            )
        )
        val relevant = store.getRelevant("今天去海边散步了", maxCount = 5)
        // 纯读不产生副作用：访问计数原地不动；事实（每轮全量注入）与无关键词者不参与
        assertEquals(listOf("r2", "r1"), relevant.map { it.id })
        assertEquals(1, store.findById("r2")?.accessCount)
        // 截条数按得分来：maxCount=1 只留权重最高的 r2
        assertEquals(listOf("r2"), store.getRelevant("今天去海边散步了", maxCount = 1).map { it.id })
    }

    @Test
    fun markAccessedBumpsLruWeight() = runTest {
        val store = buildStore()
        store.save(mem("r1", keywords = listOf("海边")))
        store.markAccessed(listOf("r1", "不存在"))
        val item = requireNotNull(store.findById("r1"))
        assertEquals(2, item.accessCount)
        assertTrue(item.lastAccessedAt >= item.createdAt)
    }

    @Test
    fun searchMatchesContentAndKeywordsCaseInsensitive() = runTest {
        val store = buildStore()
        store.saveAll(
            listOf(
                mem("c1", content = "Sea otter 会仰漂"),
                mem("c2", content = "无关内容", keywords = listOf("Beach")),
                mem("c3", content = "也不相关", keywords = listOf("山")),
            )
        )
        assertEquals(listOf("c1"), store.search("sea").map { it.id })
        assertEquals(listOf("c2"), store.search("BEACH").map { it.id })
        assertTrue(store.search("找不到").isEmpty())
    }

    // ── 导入与回滚 ────────────────────────────────────

    @Test
    fun replaceWithValidInvalidUndo() = runTest {
        val store = buildStore()
        store.save(mem("a1", importance = 0.7f))

        val valid = MemorySerialization.encode(listOf(mem("x1"), mem("x2", importance = 0.3f)))
        val previous = requireNotNull(store.replaceWith(valid))
        assertEquals(listOf("a1"), previous.map { it.id })
        assertEquals(listOf("x1", "x2"), store.getAll().map { it.id })

        // 解不动：原样返回 null 且一个字节都不动
        assertNull(store.replaceWith("]]] 不是 JSON"))
        assertEquals(listOf("x1", "x2"), store.getAll().map { it.id })

        // 回滚：把 replaceWith 交还的那份原样装回
        store.restoreAll(previous)
        assertEquals(listOf("a1"), store.getAll().map { it.id })
    }

    // ── JSON 迁移 ─────────────────────────────────────

    @Test
    fun legacyJsonMigratesAndRenamesIdempotent() = runTest {
        val dir = tmp.newFolder()
        legacyFile(dir).writeText(
            MemorySerialization.encode(listOf(mem("m1", importance = 0.4f), mem("m2", importance = 0.8f)))
        )
        val store = buildStore(legacyDir = dir)
        assertEquals(listOf("m2", "m1"), store.getAll().map { it.id })

        assertFalse(legacyFile(dir).isFile)
        assertTrue(legacyFile(dir).path + ".migrated.bak", File(legacyFile(dir).path + ".migrated.bak").isFile)

        // 幂等：库里有数据就不再迁，二次建库结果一致
        val second = buildStore(legacyDir = dir)
        assertEquals(listOf("m2", "m1"), second.getAll().map { it.id })
    }

    @Test
    fun freshInstallNothingToMigrate() = runTest {
        val store = buildStore(legacyDir = tmp.newFolder())
        assertEquals(0, store.getAll().size)
        assertNull(store.exportText())
    }

    /** 密钥解不开的旧档不得动手：整趟放弃、文件原样、库里保持空，下次启动再试。 */
    @Test
    fun refusedCipherLegacyStaysUntouched() = runTest {
        val dir = tmp.newFolder()
        CipherFileFormat.encodeToFile(
            MemorySerialization.encode(listOf(mem("m1"))).encodeToByteArray(),
            FakeDataKeyProvider(),
            legacyFile(dir),
        )
        val store = buildStore(legacyDir = dir)

        assertEquals(0, store.getAll().size)
        assertTrue(legacyFile(dir).isFile)
        assertFalse(File(legacyFile(dir).path + ".migrated.bak").isFile)
    }

    /** 清库后同名旧档又回到原位：迁移标记必须挡住二次灌入。 */
    @Test
    fun clearDoesNotResurrectMigratedLegacy() = runTest {
        val dir = tmp.newFolder()
        legacyFile(dir).writeText(MemorySerialization.encode(listOf(mem("m1"))))
        val store = buildStore(legacyDir = dir)
        assertEquals(listOf("m1"), store.getAll().map { it.id })
        store.clear()

        legacyFile(dir).writeText(MemorySerialization.encode(listOf(mem("ghost"))))
        assertEquals(0, buildStore(legacyDir = dir).getAll().size)
    }

    // ── 导出与密态判断 ────────────────────────────────

    @Test
    fun exportTextIsGeneratedOrNullWhenEmpty() = runTest {
        val store = buildStore()
        assertNull(store.exportText())
        store.save(mem("m1", content = "导出我"))
        val item = MemorySerialization.decode(requireNotNull(store.exportText())).single()
        assertEquals("m1", item.id)
        assertEquals("导出我", item.content)
    }

    @Test
    fun hasCipherStoredDataFollowsBlobFile() = runTest {
        assertFalse(buildStore().hasCipherStoredData())
        val blob = File(tmp.newFolder(), DbKeyManager.MEMORY_KEY_BLOB_NAME).apply { writeBytes(ByteArray(1)) }
        assertTrue(buildStore(keyBlobFile = blob).hasCipherStoredData())
    }

    /**
     * 拒绝开库（RefusingOpenHelperFactory，密态开库失败的兜底）：读侧返回空、导出拒绝、
     * 导入也抛（现状未动由 BackupImporter 的回滚接住）——不用真 SQLCipher 也能钉住。
     */
    @Test
    fun refusingFactoryReadsEmptyAndRefuses() = runTest {
        val blob = File(tmp.newFolder(), DbKeyManager.MEMORY_KEY_BLOB_NAME).apply { writeBytes(ByteArray(1)) }
        val store = buildStore(
            factory = RefusingOpenHelperFactory("记忆库密态开库不可用（测试桩）"),
            keyBlobFile = blob,
        )
        assertEquals(0, store.getAll().size)
        assertTrue("blob 在盘上就该报有密存数据", store.hasCipherStoredData())
        try {
            store.exportText()
            fail("打不开的库竟然出了导出文本")
        } catch (expected: KeyUnavailableException) {
            assertTrue(expected.message!!.contains("记忆库"))
        }
        assertTrue("打不开的库导入必须抛而不是装作成功", runCatching { store.replaceWith("[]") }.isFailure)
    }

    // ── 重开现估与排空（factoryProvider / quiescedForRekey）──

    /**
     * factoryProvider 每次开库都重新咨询：quiescedForRekey 关连接后，下一次访问按
     * 当时的判据重建。库级转换换形态后工厂判据换路，全靠这一格——判据僵在首开
     * 时刻的话，转换后重开还是旧工厂，整刀白落。
     */
    @Test
    fun afterQuiesceNextOpenReevaluatesFactoryProvider() = runTest {
        var refusing = false
        var consults = 0
        val store = RoomMemoryStore(
            context = RuntimeEnvironment.getApplication(),
            factoryProvider = {
                consults++
                if (refusing) RefusingOpenHelperFactory("记忆库重开测试桩") else null
            },
            legacy = MemoryRepository(tmp.newFolder()),
            keyBlobFile = null,
        )
        store.save(mem("m1"))
        val consultsAfterFirst = consults
        assertTrue(consultsAfterFirst >= 1)

        store.quiescedForRekey { refusing = true }
        assertEquals("拒绝工厂：读侧空", 0, store.getAll().size)
        assertTrue("重开必须重新咨询工厂", consults > consultsAfterFirst)

        // 拒绝工厂那次重开会留下一个废实例，再排空一次换回明路——同迁移器每步一排空的节奏
        store.quiescedForRekey { refusing = false }
        assertEquals(listOf("m1"), store.getAll().map { it.id })
    }

    /**
     * 排空语义：手术持锁期间读路进不来，块结束后才放行——文件手术窗口里没有并发观察者。
     * 读路挂起在锁上时连查询都没发起，所以 isCompleted 断言是确定性的，不赌线程时序。
     */
    @Test
    fun readersWaitWhileQuiesceHolds() = runTest {
        val store = buildStore()
        store.save(mem("m1"))
        val release = CompletableDeferred<Unit>()
        val readDone = CompletableDeferred<Unit>()
        launch { store.quiescedForRekey { release.await() } }
        launch { store.getAll(); readDone.complete(Unit) }
        runCurrent() // 手术先拿锁、卡在 release；读路随后挂到锁外

        assertFalse("手术持锁期间读路必须还没跑完", readDone.isCompleted)

        release.complete(Unit)
        readDone.await()
    }
}
