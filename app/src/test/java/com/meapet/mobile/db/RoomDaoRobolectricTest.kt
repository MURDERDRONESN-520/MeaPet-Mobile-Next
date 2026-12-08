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

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 存储迁移待测 3：Robolectric 下 Room DAO 单测可行性。
 *
 * 正测回答「DAO 全套操作在 JVM 测试里走不走得通」（含中文、时间窗、改删）；
 * 反测回答「加密路能不能进 JVM 测试」——预期 SQLCipher 原生库加载失败，
 * 这条边界决定迁移后的测试策略：DAO 逻辑进 JVM，加密开库只进 instrumented。
 */
@Entity(tableName = "t3")
data class T3Row(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val ts: Long,
)

@Dao
interface T3Dao {
    @Insert
    fun insert(row: T3Row): Long

    @Query("SELECT COUNT(*) FROM t3")
    fun count(): Int

    @Query("SELECT * FROM t3 WHERE ts BETWEEN :from AND :to ORDER BY ts LIMIT 180")
    fun range(from: Long, to: Long): List<T3Row>

    @Query("SELECT * FROM t3 ORDER BY ts DESC LIMIT 1")
    fun last(): T3Row?

    @Query("UPDATE t3 SET content = :content WHERE id = :id")
    fun updateContent(id: Long, content: String): Int

    @Query("DELETE FROM t3 WHERE id = :id")
    fun deleteById(id: Long): Int
}

@Database(entities = [T3Row::class], version = 1, exportSchema = false)
abstract class T3Db : RoomDatabase() {
    abstract fun dao(): T3Dao
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomDaoRobolectricTest {

    private fun buildDb(name: String): T3Db =
        Room.databaseBuilder(
            RuntimeEnvironment.getApplication() as Context,
            T3Db::class.java,
            name,
        )
            .allowMainThreadQueries()
            .build()

    @Test
    fun daoCrudUnderRobolectric() {
        val db = buildDb("t3_robolectric.db")
        try {
            val dao = db.dao()
            val now = System.currentTimeMillis()
            val id1 = dao.insert(T3Row(content = "你好，桌宠——Robolectric 探针", ts = now))
            dao.insert(T3Row(content = "earlier row", ts = now - 1_000))
            assertEquals(2, dao.count())
            assertEquals(1, dao.range(now - 500, now).size)
            assertEquals(1, dao.updateContent(id1, "改过的正文"))
            assertEquals("改过的正文", dao.last()?.content)
            assertEquals(1, dao.deleteById(id1))
            assertEquals(1, dao.count())
        } finally {
            db.close()
        }
    }

    /**
     * 加密路的 JVM 边界，实测结论钉成测试（2026-11-18）：
     * Robolectric 会拦截 System.loadLibrary 让它假成功，但真开连接时
     * `SQLiteConnection.nativeOpen` 抛 UnsatisfiedLinkError——bionic 链接的
     * Android .so 在 glibc 桌面 JVM 上加载不了真干活。本测试钉住这个边界：
     * 真开库失败（UnsatisfiedLinkError）即通过；哪天真开库居然成功，
     * 当场挂出重评测试策略（那意味着加密路能进 JVM 单测，是好消息）。
     */
    @Test
    fun sqlCipherCannotReallyOpenOnJvm() {
        val loadError = runCatching { System.loadLibrary("sqlcipher") }.exceptionOrNull()
        val openError = runCatching {
            val db = Room.databaseBuilder(
                RuntimeEnvironment.getApplication() as Context,
                T3Db::class.java,
                "t3_enc_jvm.db",
            )
                .openHelperFactory(SupportOpenHelperFactory("probe-jvm-key".toByteArray()))
                .allowMainThreadQueries()
                .build()
            try {
                db.dao().count()
            } finally {
                db.close()
            }
        }.exceptionOrNull()
        if (openError == null) {
            throw AssertionError(
                "SQLCipher 在 JVM/Robolectric 下真开库成功了（loadLibrary ${if (loadError == null) "假成功" else "也成功"}）" +
                    "——边界已变，重评 JVM 测试策略：加密路可进单测"
            )
        }
        assertEquals("真开库的失败必须是 UnsatisfiedLinkError（别的失败说明探针本身坏了）",
            "java.lang.UnsatisfiedLinkError", openError.javaClass.name)
        println("T3-BOUNDARY: loadLibrary=${if (loadError == null) "假成功(Robolectric 拦截)" else "抛错"}; 真开库 → $openError")
    }
}
