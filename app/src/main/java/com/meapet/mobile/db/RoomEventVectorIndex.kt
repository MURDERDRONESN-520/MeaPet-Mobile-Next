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

import com.meapet.mobile.knowledge.embedding.EventVectorIndex
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * `knowledge_vec` 表的内存缓存索引（[EventVectorIndex] 的 Room 实现）。
 *
 * 缓存的理由：无窗检索一次查询扫全库候选，逐条 `vecById` 是两千次单行查询——
 * 全量快照一次拉表（2050 行 × 4KB ≈ 8MB）后内存命中。缓存由写侧增量维护
 * （[upsert]/[remove] 同步改表与缓存），回填全量重建时也不失效。
 *
 * 所有表操作经 [RoomKnowledgeStore.vecAccess] 过库互斥（连接重建窗口不得与在途操作并发，
 * 与知识库读写路同一套纪律）；本类自己的 [mutex] 只管缓存的可见性。
 * 向量 BLOB 定为 **小端 float32**：ARM 与 x86 都是小端，直接 memcpy 语义，省一次字节序协商。
 */
class RoomEventVectorIndex(
    private val store: RoomKnowledgeStore,
    override val dim: Int,
) : EventVectorIndex {

    private val mutex = Mutex()

    @Volatile
    private var cache: HashMap<String, FloatArray>? = null

    override suspend fun snapshot(): Map<String, FloatArray> {
        cache?.let { return it }
        return mutex.withLock {
            cache ?: run {
                var loaded = HashMap<String, FloatArray>()
                store.vecAccess { dao ->
                    loaded = HashMap(
                        dao.allVecs()
                            .filter { it.dim == dim }
                            .associate { it.eventId to it.vec.toFloatVector() },
                    )
                }
                cache = loaded
                loaded
            }
        }
    }

    override suspend fun upsert(entries: List<Pair<String, FloatArray>>) {
        if (entries.isEmpty()) return
        mutex.withLock {
            store.vecAccess { dao ->
                dao.upsertVecs(entries.map { KnowledgeVecRow(it.first, dim, it.second.toByteArrayLe()) })
            }
            cache?.let { c -> entries.forEach { (id, v) -> c[id] = v } }
        }
    }

    override suspend fun remove(eventIds: List<String>) {
        if (eventIds.isEmpty()) return
        mutex.withLock {
            store.vecAccess { dao -> dao.deleteVecs(eventIds) }
            cache?.let { c -> eventIds.forEach(c::remove) }
        }
    }

    override suspend fun clearAll() {
        mutex.withLock {
            store.vecAccess { dao -> dao.deleteAllVecs() }
            cache?.clear()
        }
    }
}

/** L2 归一化 float32 向量 ↔ BLOB（小端）。 */
internal fun FloatArray.toByteArrayLe(): ByteArray {
    val bb = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
    bb.asFloatBuffer().put(this)
    return bb.array()
}

internal fun ByteArray.toFloatVector(): FloatArray {
    val buf = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buf.remaining()) { buf.get() }
}
