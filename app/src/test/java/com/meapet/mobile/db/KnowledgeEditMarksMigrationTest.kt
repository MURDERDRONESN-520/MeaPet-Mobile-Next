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
 * 3→4 迁移（人改痕迹埋点两列，展示/编辑外壳刀）的 JVM 钉：
 * 用**手工按 v3 形状建的库**（tone 列已在、无 editedAt/originalContent）走真迁移，
 * 旧行完好 + 埋点两列落默认（0 / ''）+ 真实基调原样 + vec 原样 + 新行埋点走得进读得出。
 */
// application 显式裸 Application：isIncludeAndroidResources 开了之后 Robolectric 读真 manifest，
// 默认会实例化 MeaPetApplication，其 warmUp 协程会抢在 wipeDb 前把共享库建到 v6，
// 手造 v3 库即报 "Can't downgrade database from version 6 to 3"（2026-12-17 复现）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class KnowledgeEditMarksMigrationTest {

    companion object {
        /** v3 形状 = v2 的三件套 + tone 迁移加的那列（与 [KnowledgeDatabase.MIGRATION_2_3] 产出一致）。 */
        const val V3_SCHEMA =
            KnowledgeToneMigrationTest.V2_SCHEMA + ";" +
                "ALTER TABLE `knowledge_cards` ADD COLUMN `tone` TEXT NOT NULL DEFAULT 'UNKNOWN'"
    }

    @Before
    fun wipeDb() {
        val dbFile = RuntimeEnvironment.getApplication().getDatabasePath(KnowledgeDatabase.NAME)
        listOf(dbFile, java.io.File(dbFile.path + "-wal"), java.io.File(dbFile.path + "-shm")).forEach {
            it.delete()
        }
        dbFile.parentFile?.mkdirs()
    }

    /** 手造真 v3 库（user_version=3）并种两条记录（一条真实基调）+ 一条 vec。 */
    private fun seedV3Database(): Map<String, String?> {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name(KnowledgeDatabase.NAME)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    for (stmt in V3_SCHEMA.split(";")) {
                        if (stmt.isNotBlank()) db.execSQL(stmt)
                    }
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase

        val cards = listOf(
            // 第二条带真实基调：迁移不许把它冲成 UNKNOWN
            "s1" to null,
            "s2" to DayTone.MIXED.name,
        )
        for ((id, tone) in cards) {
            db.insert(
                "knowledge_cards",
                SQLiteDatabase.CONFLICT_REPLACE,
                ContentValues().apply {
                    put("id", id)
                    put("date", "2026-01-01")
                    put("content", "内容-$id")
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
                    tone?.let { put("tone", it) }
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
        assertEquals(3, db.version)
        db.close()
        return cards.toMap()
    }

    /** v3 库 → 迁移开库：旧行完好、埋点两列落默认、真实基调保住、vec 原样、新行埋点可写。 */
    @Test
    fun migration3To4PreservesRowsAndDefaultsEditMarks() = runTest {
        val seeded = seedV3Database()

        val db = Room.databaseBuilder(
            RuntimeEnvironment.getApplication(),
            KnowledgeDatabase::class.java,
            KnowledgeDatabase.NAME,
        )
            .addMigrations(KnowledgeDatabase.MIGRATION_3_4, KnowledgeDatabase.MIGRATION_4_5, KnowledgeDatabase.MIGRATION_5_6)
            .build()
        val dao = db.knowledgeDao()

        assertEquals(2, dao.countAll())
        for ((id, tone) in seeded) {
            val card = dao.rowById(id)!!.toCard()
            assertEquals("内容-$id", card.content)
            assertEquals("迁移旧行没被人改过，editedAt 必须落 0", 0L, card.editedAt)
            assertEquals("迁移旧行没有改前基准", "", card.originalContent)
            if (tone != null) {
                assertEquals("真实基调不许被迁移冲掉", DayTone.MIXED, card.tone)
            }
        }

        // vec 表是纯加列迁移的旁证：不许碰它
        val vec = dao.vecById("e-s1")!!
        assertEquals(4, vec.dim)
        assertTrue(vec.vec.contentEquals(byteArrayOf(1, 2, 3, 4)))

        // 迁移后的库照常收新行：人改埋点走得进、读得出
        dao.upsertRows(
            listOf(
                KnowledgeCardRow.of(
                    com.meapet.mobile.knowledge.KnowledgeCard(
                        id = "n1",
                        date = "2026-01-02",
                        content = "人改后的正文",
                        summary = "新",
                        events = listOf(KnowledgeEvent(text = "新事件")),
                        editedAt = 1_760_100_000_000,
                        originalContent = "生成版正文",
                    ),
                ),
            ),
        )
        val fresh = dao.rowById("n1")!!.toCard()
        assertEquals(1_760_100_000_000, fresh.editedAt)
        assertEquals("生成版正文", fresh.originalContent)
        db.close()
    }

    /** 全新安装（空盘）直接建 v4：埋点两列在，实体形状自洽。 */
    @Test
    fun freshInstallCreatesV4Schema() = runTest {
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
        assertEquals(0L, card.editedAt)
        assertEquals("", card.originalContent)
        db.close()
    }
}
