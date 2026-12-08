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

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * 存储迁移探针（sqlite-storage-migration 待测 1）：SQLCipher × Room 集成是否走得通。
 *
 * 只回答四个问题，不预留任何"将来用"的形状：
 * 1. SupportOpenHelperFactory 挂进 Room 后能不能开库；
 * 2. 中文内容写入读出是否完好；
 * 3. 落盘文件头是否已不是明文 SQLite 魔数（真加密，不是摆设）；
 * 4. 错口令开既有库是否在查询时失败（惰性开库语义）。
 */
@Entity(tableName = "probe")
data class ProbeRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val ts: Long,
)

@Dao
interface ProbeDao {
    @Insert
    fun insert(row: ProbeRow): Long

    @Query("SELECT COUNT(*) FROM probe")
    fun count(): Int

    @Query("SELECT * FROM probe WHERE ts BETWEEN :from AND :to ORDER BY ts LIMIT 180")
    fun range(from: Long, to: Long): List<ProbeRow>
}

@Database(entities = [ProbeRow::class], version = 1, exportSchema = false)
abstract class ProbeDb : RoomDatabase() {
    abstract fun dao(): ProbeDao
}

class SqlCipherRoomProbeTest {

    private fun freshDbFile(name: String): File {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val f = ctx.getDatabasePath(name)
        f.parentFile?.mkdirs()
        f.delete()
        File(f.path + "-wal").delete()
        File(f.path + "-shm").delete()
        return f
    }

    @Test
    fun encryptedOpenWriteRead() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("probe_enc.db")
        val passphrase = "probe-passphrase-not-a-production-key".toByteArray()
        val db = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            ProbeDb::class.java,
            file.name,
        )
            .openHelperFactory(SupportOpenHelperFactory(passphrase))
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.dao()
            val now = System.currentTimeMillis()
            dao.insert(ProbeRow(content = "你好，桌宠——加密库探针", ts = now))
            dao.insert(ProbeRow(content = "earlier row", ts = now - 1_000))
            assertEquals(2, dao.count())
            val hit = dao.range(now - 500, now)
            assertEquals(1, hit.size)
            assertEquals("你好，桌宠——加密库探针", hit[0].content)
        } finally {
            db.close()
        }
        FileInputStream(file).use { ins ->
            val head = ByteArray(16)
            assertEquals(16, ins.read(head))
            val headText = String(head, Charsets.US_ASCII)
            assertFalse("文件头仍是明文 SQLite 魔数——没有加密：$headText", headText.startsWith("SQLite format 3"))
        }
        file.delete()
    }

    @Test
    fun wrongPassphraseRejected() {
        System.loadLibrary("sqlcipher")
        val file = freshDbFile("probe_wrongkey.db")
        val good = "probe-good-key".toByteArray()
        val bad = "probe-bad-key".toByteArray()
        Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            ProbeDb::class.java,
            file.name,
        )
            .openHelperFactory(SupportOpenHelperFactory(good))
            .allowMainThreadQueries()
            .build()
            .let { seeded ->
                seeded.dao().insert(ProbeRow(content = "seed", ts = 1))
                seeded.close()
            }
        val db = Room.databaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            ProbeDb::class.java,
            file.name,
        )
            .openHelperFactory(SupportOpenHelperFactory(bad))
            .allowMainThreadQueries()
            .build()
        try {
            val error = runCatching { db.dao().count() }.exceptionOrNull()
            assertNotNull("错口令开既有库应在查询时报错（惰性开库）", error)
        } finally {
            db.close()
            file.delete()
        }
    }
}
