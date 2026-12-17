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
import com.meapet.mobile.knowledge.DayTone
import com.meapet.mobile.knowledge.EventActivity
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.KnowledgeSerialization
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
 * 2→3 迁移（tone 列，affection 预留面第一块落库）的 JVM 钉：
 * 用**手工按 v2 形状建的库**（knowledge_vec 已在、cards 无 tone 列）走真迁移，
 * 旧行完好 + 旧行 tone 落默认 UNKNOWN + 新写入的行带真实基调 + 事件侧 activity
 * 随 events JSON 的默认值自然就位（无迁移）。
 */
// application 显式裸 Application：阻止 warmUp 抢建共享库（同 KnowledgeEditMarksMigrationTest 的注释）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class KnowledgeToneMigrationTest {

    companion object {
        /** v2 形状 = v1 的两张表 + vec 迁移建的第三张（与 [KnowledgeDatabase.MIGRATION_1_2] 产出逐列一致）。 */
        const val V2_SCHEMA =
            KnowledgeVecMigrationTest.V1_SCHEMA + ";" +
                "CREATE TABLE IF NOT EXISTS `knowledge_vec` " +
                "(`event_id` TEXT NOT NULL, `dim` INTEGER NOT NULL, `vec` BLOB NOT NULL, " +
                "PRIMARY KEY(`event_id`))"
    }

    @Before
    fun wipeDb() {
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(KnowledgeDatabase.NAME)
        listOf(dbFile, java.io.File(dbFile.path + "-wal"), java.io.File(dbFile.path + "-shm")).forEach {
            it.delete()
        }
        dbFile.parentFile?.mkdirs()
    }

    /** 手造真 v2 库（user_version=2）并种两条记录 + 一条 vec。 */
    private fun seedV2Database(): Map<String, String> {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name(KnowledgeDatabase.NAME)
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    for (stmt in V2_SCHEMA.split(";")) {
                        if (stmt.isNotBlank()) db.execSQL(stmt)
                    }
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase

        val cards = listOf(
            "s1" to "海边的一天",
            "s2" to "公园散步",
        )
        for ((id, content) in cards) {
            db.insert(
                "knowledge_cards",
                SQLiteDatabase.CONFLICT_REPLACE,
                ContentValues().apply {
                    put("id", id)
                    put("date", "2026-01-01")
                    put("content", content)
                    put("summary", "摘要-$id")
                    put(
                        "events",
                        KnowledgeSerialization.encodeEvents(
                            listOf(KnowledgeEvent(id = "e-$id", text = "事件-$id")),
                        ),
                    )
                    put("source", CardSource.PET_SELF.name)
                    put("origin", com.meapet.mobile.knowledge.CardOrigin.DAILY_AUTO.name)
                    put("status", com.meapet.mobile.knowledge.CardStatus.ACTIVE.name)
                    put("contentHash", "hash-$id")
                    put("private", 0)
                    put("updatedAt", 1_760_000_000_000)
                },
            )
        }
        db.insert(
            "knowledge_vec",
            SQLiteDatabase.CONFLICT_REPLACE,
            ContentValues().apply {
                put("event_id", "e-s1")
                put("dim", 4)
                put("vec", byteArrayOf(1, 2, 3, 4))
            },
        )
        assertEquals(2, db.version)
        db.close()
        return cards.toMap()
    }

    /** v2 库 → 迁移开库：旧行完好、tone 全落 UNKNOWN、vec 原样、活动分类随 JSON 默认就位。 */
    @Test
    fun migration2To3PreservesRowsAndDefaultsToneToUnknown() = runTest {
        val seeded = seedV2Database()

        val db = Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            KnowledgeDatabase::class.java,
            KnowledgeDatabase.NAME,
        )
            // 版本已到 4：链必须补上 3→4（埋点列那步），否则 v3 落地后无路可走
            .addMigrations(KnowledgeDatabase.MIGRATION_2_3, KnowledgeDatabase.MIGRATION_3_4, KnowledgeDatabase.MIGRATION_4_5, KnowledgeDatabase.MIGRATION_5_6)
            .build()
        val dao = db.knowledgeDao()

        assertEquals(2, dao.countAll())
        for ((id, content) in seeded) {
            val card = dao.rowById(id)!!.toCard()
            assertEquals(content, card.content)
            assertEquals("迁移旧行 tone 必须落 UNKNOWN＝未标注，不许冒充平淡", DayTone.UNKNOWN, card.tone)
            assertEquals(EventActivity.UNKNOWN, card.events.single().activity)
        }

        // vec 表是 2→3 迁移的旁证：纯加列不许碰它
        val vec = dao.vecById("e-s1")!!
        assertEquals(4, vec.dim)
        assertTrue(vec.vec.contentEquals(byteArrayOf(1, 2, 3, 4)))

        // 迁移后的库照常收新行：真实基调/大类走得进、读得出
        dao.upsertRows(
            listOf(
                KnowledgeCardRow.of(
                    com.meapet.mobile.knowledge.KnowledgeCard(
                        id = "n1",
                        date = "2026-01-02",
                        content = "新写的一天",
                        summary = "新",
                        events = listOf(
                            KnowledgeEvent(text = "新事件", activity = EventActivity.PLAY),
                        ),
                        tone = DayTone.MIXED,
                    ),
                ),
            ),
        )
        val fresh = dao.rowById("n1")!!.toCard()
        assertEquals(DayTone.MIXED, fresh.tone)
        assertEquals(EventActivity.PLAY, fresh.events.single().activity)
        db.close()
    }

    /** 全新安装（空盘）直接建最新版：tone 列在，实体形状自洽。 */
    @Test
    fun freshInstallCreatesLatestSchema() = runTest {
        val db = Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            KnowledgeDatabase::class.java,
            KnowledgeDatabase.NAME,
        ).build()
        val dao = db.knowledgeDao()
        assertEquals(0, dao.countAll())
        dao.upsertRows(
            listOf(
                KnowledgeCardRow.of(
                    com.meapet.mobile.knowledge.KnowledgeCard(
                        id = "f1",
                        date = "2026-01-01",
                        content = "全新的一天",
                        summary = "全",
                        events = listOf(KnowledgeEvent(text = "全新事件")),
                    ),
                ),
            ),
        )
        val card = dao.rowById("f1")!!.toCard()
        assertEquals(DayTone.UNKNOWN, card.tone)
        db.close()
    }
}
