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
import com.meapet.mobile.knowledge.CardSource
import com.meapet.mobile.knowledge.CardStatus
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 旁挂向量「同库表」落位的 JVM 探针（rag-embedding-sidecar-probe 反证实验第 2 行）：
 * 在 KnowledgeDatabase 上**原样**建 dlc-path 将来要用的旁挂表（同库、不动既有表），
 * 对照建表前后的两条检索读路（retrievable 全量 / inDateRange 窗口），并实测
 * 日记三年量级的暴力余弦扫描成本。读数为 host JVM 量级参考，真机读数归 dlc-path。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KnowledgeVecSidecarProbeTest {

    companion object {
        const val DAYS = 1096
        const val EVENTS_PER_DAY = 3
        const val DIM = 1024
        const val READ_ROUNDS = 30
        const val WARMUP_ROUNDS = 3

        const val SIDECAR_DDL =
            "CREATE TABLE IF NOT EXISTS knowledge_vec(" +
                "event_id TEXT NOT NULL PRIMARY KEY, dim INTEGER NOT NULL, vec BLOB NOT NULL)"
    }

    @Before
    fun wipeDb() {
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(KnowledgeDatabase.NAME)
        listOf(
            dbFile,
            java.io.File(dbFile.path + "-wal"),
            java.io.File(dbFile.path + "-shm"),
        ).forEach { it.delete() }
        dbFile.parentFile?.mkdirs()
    }

    private fun openDb() = Room.databaseBuilder(
        RuntimeEnvironment.getApplication(),
        KnowledgeDatabase::class.java,
        KnowledgeDatabase.NAME,
    ).build()

    private fun seedCards(): List<KnowledgeCard> {
        val prose = buildString {
            repeat(20) { append("今天陪主人一起整理了书桌，午后去了公园的海边步道散步，风很舒服。") }
        } // ~800 字
        val eventText = buildString {
            repeat(6) { append("傍晚喂食后玩了一会儿逗猫棒，跳上了窗台看楼下的鸟。") }
        } // ~120 字
        return (0 until DAYS).map { d ->
            KnowledgeCard(
                id = "day-%04d".format(d),
                date = "2024-01-01",
                content = prose,
                summary = "摘要-%04d".format(d),
                events = (0 until EVENTS_PER_DAY).map { k ->
                    KnowledgeEvent(id = "e-%04d-%d".format(d, k), text = eventText)
                },
                source = CardSource.PET_SELF,
                status = CardStatus.ACTIVE,
            )
        }
    }

    private fun floatsToBlob(v: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(DIM * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(v)
        return bb.array()
    }

    private fun blobToFloats(b: ByteArray): FloatArray {
        val fb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(DIM).also { fb.get(it) }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    private suspend fun measureReads(dao: KnowledgeDao, rounds: Int): Double {
        repeat(WARMUP_ROUNDS) {
            dao.allRows()
            dao.activeRowsInRange("2024-01-01", "2024-12-31")
        }
        val t0 = System.nanoTime()
        repeat(rounds) {
            dao.allRows()
            dao.activeRowsInRange("2024-01-01", "2024-12-31")
        }
        return (System.nanoTime() - t0) / 1e6 / rounds
    }

    /** 反证第 2 行：同库加旁挂表前后，两条检索读路对照 + 结果逐条一致。 */
    @Test
    fun sidecarTableDoesNotDisturbKnowledgeReadPaths() = runTest {
        val db = openDb()
        val dao = db.knowledgeDao()
        val cards = seedCards()
        cards.chunked(200).forEach { dao.upsertRows(it.map(KnowledgeCardRow::of)) }

        val baselineMs = measureReads(dao, READ_ROUNDS)
        val baseRows = dao.allRows()

        val sdb = db.openHelper.writableDatabase
        sdb.execSQL(SIDECAR_DDL)
        sdb.beginTransaction()
        try {
            val rng = Random(42)
            val stmt = "INSERT OR REPLACE INTO knowledge_vec(event_id, dim, vec) VALUES(?,?,?)"
            for (card in cards) {
                for (event in card.events) {
                    val v = FloatArray(DIM) { rng.nextFloat() - 0.5f }
                    sdb.execSQL(stmt, arrayOf(event.id, DIM, floatsToBlob(v)))
                }
            }
            sdb.setTransactionSuccessful()
        } finally {
            sdb.endTransaction()
        }

        val afterMs = measureReads(dao, READ_ROUNDS)
        val afterRows = dao.allRows()

        assertEquals(baseRows.size, afterRows.size)
        assertEquals(baseRows.map { it.id }, afterRows.map { it.id })
        assertEquals(DAYS, afterRows.size)
        sdb.query("SELECT COUNT(*) FROM knowledge_vec").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(DAYS * EVENTS_PER_DAY, c.getInt(0))
        }

        println(
            ("[probe] read-path baseline=%.2f ms/round, with-vec-table=%.2f ms/round " +
                "(rows=%d, vec_rows=%d, vec_bytes=%d)").format(
                baselineMs, afterMs, afterRows.size, DAYS * EVENTS_PER_DAY,
                DAYS * EVENTS_PER_DAY * DIM * 4,
            ),
        )
        assertTrue(
            "read path regressed: baseline=%.2f after=%.2f".format(baselineMs, afterMs),
            afterMs < baselineMs * 5 + 10,
        )
        db.close()
    }

    /** 同库表上的暴力余弦：三年量级全量装载 + 扫描打分，top-1 必须是种下的近邻。 */
    @Test
    fun bruteForceScanFindsNearestNeighborAtDiaryScale() = runTest {
        val db = openDb()
        val dao = db.knowledgeDao()
        val cards = seedCards()
        cards.chunked(200).forEach { dao.upsertRows(it.map(KnowledgeCardRow::of)) }

        val sdb = db.openHelper.writableDatabase
        sdb.execSQL(SIDECAR_DDL)
        val rng = Random(7)
        val targets = listOf("e-0007-1", "e-0500-2", "e-1095-0")
        val targetVecs = targets.associateWith { FloatArray(DIM) { rng.nextFloat() - 0.5f } }
        val insert = "INSERT OR REPLACE INTO knowledge_vec(event_id, dim, vec) VALUES(?,?,?)"
        sdb.beginTransaction()
        try {
            for (card in cards) {
                for (event in card.events) {
                    val v = targetVecs[event.id] ?: FloatArray(DIM) { rng.nextFloat() - 0.5f }
                    sdb.execSQL(insert, arrayOf(event.id, DIM, floatsToBlob(v)))
                }
            }
            sdb.setTransactionSuccessful()
        } finally {
            sdb.endTransaction()
        }

        // 装载：全表 BLOB 读出摊平成内存索引
        val tLoad = System.nanoTime()
        val index = HashMap<String, FloatArray>(DAYS * EVENTS_PER_DAY)
        sdb.query("SELECT event_id, vec FROM knowledge_vec").use { c ->
            while (c.moveToNext()) {
                index[c.getString(0)] = blobToFloats(c.getBlob(1))
            }
        }
        val loadMs = (System.nanoTime() - tLoad) / 1e6

        // 扫描：每条查询向量全量暴力点积
        val tScan = System.nanoTime()
        val top1 = HashMap<String, String>()
        for ((id, q) in targetVecs) {
            var bestId = ""
            var best = Float.NEGATIVE_INFINITY
            for ((other, v) in index) {
                val s = dot(q, v)
                if (s > best) {
                    best = s
                    bestId = other
                }
            }
            top1[id] = bestId
        }
        val scanMs = (System.nanoTime() - tScan) / 1e6 / targetVecs.size

        assertEquals(targets.associateWith { it }, top1)
        println(
            "[probe] brute-force at diary scale: load %d vecs = %.1f ms, scan = %.2f ms/query".format(
                index.size, loadMs, scanMs,
            ),
        )
        assertTrue(index.size == DAYS * EVENTS_PER_DAY)
        db.close()
    }
}
