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

package com.meapet.mobile.knowledge.embedding

import android.util.Log
import com.meapet.mobile.knowledge.EventUnit
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeStore
import com.meapet.mobile.knowledge.CardStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * 向量重嵌服务（D5）：**写入与人工编辑后重算向量**，异步分块，写路不等待。
 *
 * 形状由两条已实测的读数定死：
 * - 单事件嵌入 ~0.5s（150 字，int8 真机）→ 重嵌绝不能挂在写路调用线程上，
 *   否则日切落一条卡（~3 事件）用户就吃 1.5s 卡顿；
 * - ORT 默认线程数就是读数基准（第二刀裁定）→ 并发 = 1 单飞（[jobs] 串行），
 *   多路并发只会互相抢核、读数失真，收益为零。
 *
 * 分块 [CHUNK] + 块间 [yield]：一次回填上千事件时，后台线程分批让出调度，
 * 不长时间独占一颗大核。失败的事件跳过不重试（下次写路或回填自然补上），
 * 单条失败不拖垮整批。
 */
class EmbeddingIndexer(
    private val embedder: TextEmbedder,
    private val index: EventVectorIndex,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {

    private val jobs = Mutex()

    /** 单事件写路（save/saveForDate）：发射后不管，见类注释。 */
    fun submitCard(card: KnowledgeCard) = submitUnits(card.toEventUnits())

    /** 批量写路（restoreAll 回滚、导入整库）：同上，一批一个任务。 */
    fun submitCards(cards: List<KnowledgeCard>) = submitUnits(cards.flatMap { it.toEventUnits() })

    private fun submitUnits(units: List<EventUnit>) {
        if (units.isEmpty() || !embedder.ready) return
        scope.launch { embedUnits(units) }
    }

    /**
     * 同步版重嵌（测试与回填共用）：分块嵌入 + 逐块落索引，返回成功条数。
     * 可取消——取消发生在块边界与嵌入调用内部（ONNX run 不响应中断但协程取消
     * 会在下一个 await 点生效），已落盘的块不回滚（派生物，重跑幂等覆盖）。
     */
    suspend fun embedUnits(units: List<EventUnit>): Int = withContext(Dispatchers.Default) {
        if (!embedder.ready || units.isEmpty()) return@withContext 0
        jobs.withLock {
            var done = 0
            for (chunk in units.chunked(CHUNK)) {
                yield()
                // 块内并行：ORT 单次推理只吃满部分核，2 路并行在真机读数下不损单条延迟
                val entries = coroutineScope {
                    chunk.map { unit ->
                        async {
                            unit.content.take(CONTENT_CAP).let { text ->
                                embedder.embed(text)?.let { unit.id to it }
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                index.upsert(entries)
                done += entries.size
            }
            done
        }
    }

    /**
     * 全量回填（包装载后 / 导入整库后）：剪孤儿（内容已不在库里的旧向量）→
     * 补缺失（库里还没有向量的事件）。已是现值的事件零开销跳过，所以
     * 「启动时查漏补缺」这种随手触发是便宜的。
     */
    suspend fun backfillAll(store: KnowledgeStore): Int {
        if (!embedder.ready) return 0
        val units = store.all()
            .filter { it.status == CardStatus.ACTIVE }
            .flatMap { it.toEventUnits() }
        val validIds = units.mapTo(HashSet(units.size)) { it.id }
        val known = index.snapshot()
        val orphans = known.keys.filterNot { it in validIds }
        if (orphans.isNotEmpty()) {
            index.remove(orphans)
            Log.i(TAG, "向量回填剪孤儿 ${orphans.size} 条")
        }
        val missing = units.filter { it.id !in known }
        if (missing.isEmpty()) return 0
        Log.i(TAG, "向量回填开始：缺 ${missing.size} / 库 ${units.size}")
        return embedUnits(missing)
    }

    companion object {
        private const val TAG = "EmbeddingIndexer"

        /** 分块大小：~2s 一批让出调度，回填千事件也不长期独占大核。 */
        private const val CHUNK = 4

        /** 存侧文本截断（字符）：事件文本本身短（人裁「每个事件 < x」），截断是防御不是常态。 */
        private const val CONTENT_CAP = 512
    }
}
