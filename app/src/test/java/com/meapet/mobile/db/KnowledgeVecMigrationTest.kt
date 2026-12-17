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

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.meapet.mobile.knowledge.CardSource
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeSerialization
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * knowledge_vec 迁移与 CRUD 的 JVM 钉（dlc-path 第一刀）：
 * 1→2 迁移用**手工按 v1 形状建的库**走真迁移路径（不是空库直接建 v3），
 * 旧行完好 + 新表在 + 旁挂向量四件事（upsert/读/删/replace 语义）全走一遍。
 * 迁移链 1→2→3→4 串行过（tone 列那步在 [KnowledgeToneMigrationTest] 单独钉，
 * 人改埋点两列在 [KnowledgeEditMarksMigrationTest] 单独钉）。
 */
// application 显式裸 Application：阻止 warmUp 抢建共享库（同 KnowledgeEditMarksMigrationTest 的注释）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class KnowledgeVecMigrationTest {

    companion object {
        /** 与 Room v1 生成形状逐列一致的建库 SQL（Room 缺 room_master_table 时会做全实体 schema 校验）。 */
        const val V1_SCHEMA =
            "CREATE TABLE IF NOT EXISTS `knowledge_cards` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, " +
                "`content` TEXT NOT NULL, `summary` TEXT NOT NULL, `events` TEXT NOT NULL, " +
                "`source` TEXT NOT NULL, `origin` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`contentHash` TEXT NOT NULL, `private` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`));" +
                "CREATE INDEX IF NOT EXISTS `index_knowledge_cards_date` ON `knowledge_cards` (`date`);" +
                "CREATE TABLE IF NOT EXISTS `knowledge_meta` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, " +
                "PRIMARY KEY(`key`))"
    }

    @Before
    fun wipeDb() {
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(KnowledgeDatabase.NAME)
        listOf(dbFile, java.io.File(dbFile.path + "-wal"), java.io.File(dbFile.path + "-shm")).forEach {
            it.delete()
        }
        dbFile.parentFile?.mkdirs()
    }

    /** 用 SupportSQLiteOpenHelper 手造一个**真 v1** 库（user_version=1）并种两天记录 + 一条迁移标记。 */
    private fun seedV1Database(): Map<String, KnowledgeCard> {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name(KnowledgeDatabase.NAME)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    for (stmt in V1_SCHEMA.split(";")) {
                        if (stmt.isNotBlank()) db.execSQL(stmt)
                    }
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase

        val cards = listOf(
            KnowledgeCard(
                id = "m1",
                date = "2026-01-01",
                content = "海边的一天",
                summary = "摘要-m1",
                events = listOf(KnowledgeEvent(id = "e-m1", text = "看了海")),
                source = CardSource.PET_SELF,
            ),
            KnowledgeCard(
                id = "m2",
                date = "2026-01-02",
                content = "公园散步",
                events = listOf(KnowledgeEvent(id = "e-m2", text = "去了公园")),
                source = CardSource.PET_SELF,
            ),
        )
        for (card in cards) {
            db.insert(
                "knowledge_cards",
                SQLiteDatabase.CONFLICT_REPLACE,
                ContentValues().apply {
                    put("id", card.id)
                    put("date", card.date)
                    put("content", card.content)
                    put("summary", card.summary)
                    put("events", KnowledgeSerialization.encodeEvents(card.events))
                    put("source", card.source.name)
                    put("origin", card.origin.name)
                    put("status", card.status.name)
                    put("contentHash", card.contentHash)
                    put("private", if (card.private) 1 else 0)
                    put("updatedAt", card.updatedAt)
                },
            )
        }
        db.insert(
            "knowledge_meta",
            SQLiteDatabase.CONFLICT_REPLACE,
            ContentValues().apply {
                put("key", "migrated")
                put("value", "2026-01-01T00:00:00Z")
            },
        )
        // user_version 由 helper 按 Callback(1) 落盘；先核一眼再交出去
        assertEquals(1, db.version)
        db.close()
        return cards.associateBy { it.id }
    }

    /** v1 库 → 逐级迁到头：旧行逐条完好，knowledge_vec 就位且 CRUD 四件事全通。 */
    @Test
    fun migration1ToLatestPreservesRowsAndVecTableWorks() = runTest {
        val seeded = seedV1Database()

        val db = Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            KnowledgeDatabase::class.java,
            KnowledgeDatabase.NAME,
        )
            .addMigrations(
                KnowledgeDatabase.MIGRATION_1_2,
                KnowledgeDatabase.MIGRATION_2_3,
                KnowledgeDatabase.MIGRATION_3_4,
                KnowledgeDatabase.MIGRATION_4_5,
                KnowledgeDatabase.MIGRATION_5_6,
            )
            .build()
        val dao = db.knowledgeDao()

        // 旧行完好
        assertEquals(2, dao.countAll())
        val old = dao.rowById("m1")!!.toCard()
        assertEquals(seeded["m1"]!!.content, old.content)
        assertEquals(listOf("e-m1"), old.events.map { it.id })
        assertEquals(1, dao.migrationMarked())

        // 新表就位（迁移建的，初始为空）+ CRUD 四件事
        assertEquals(0, dao.countVecs())
        val vec = KnowledgeVecRow("e-m1", dim = 4, vec = byteArrayOf(1, 2, 3, 4))
        dao.upsertVecs(listOf(vec))
        val loaded = dao.vecById("e-m1")!!
        assertEquals(4, loaded.dim)
        assertTrue(loaded.vec.contentEquals(byteArrayOf(1, 2, 3, 4)))

        // 同 id 再 upsert = REPLACE（维度变化照收——换模型重嵌时靠它换列语义）
        val replaced = KnowledgeVecRow("e-m1", dim = 1024, vec = ByteArray(1024) { (it % 7).toByte() })
        dao.upsertVecs(listOf(replaced))
        assertEquals(1, dao.countVecs())
        assertEquals(1024, dao.vecById("e-m1")!!.dim)

        dao.upsertVecs(listOf(KnowledgeVecRow("e-m2", dim = 1024, vec = byteArrayOf(9))))
        assertEquals(2, dao.allVecs().size)

        assertEquals(1, dao.deleteVecs(listOf("e-m1", "e-不存在")))
        assertEquals("e-m2", dao.allVecs().single().eventId)
        assertNull(dao.vecById("e-m1"))
        db.close()
    }

    /** 全新安装（空盘）直接建最新版：不需要迁移，实体形状自洽，CRUD 同样通。 */
    @Test
    fun freshInstallCreatesLatestSchema() = runTest {
        val db = Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            KnowledgeDatabase::class.java,
            KnowledgeDatabase.NAME,
        ).build()
        val dao = db.knowledgeDao()
        assertEquals(0, dao.countAll())
        assertEquals(0, dao.countVecs())
        dao.upsertVecs(listOf(KnowledgeVecRow("e-fresh", dim = 2, vec = byteArrayOf(5, 6))))
        assertTrue(dao.vecById("e-fresh")!!.vec.contentEquals(byteArrayOf(5, 6)))
        db.close()
    }
}
