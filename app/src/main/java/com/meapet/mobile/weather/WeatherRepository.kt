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

package com.meapet.mobile.weather

import android.util.Log
import com.meapet.mobile.client.KtorHttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 天气读数的进程内快照。
 *
 * [query] 与 [regionLabel] 随地区变更立即换（失败不回退旧地区读数——那是另一个地方的天）；
 * [reading] 只在成功取到新值时换（取文失败保留旧读数，配 TTL 让陈值有明码期限）。
 */
data class WeatherSnapshot(
    val query: String,
    val regionLabel: String,
    val reading: WeatherReading? = null,
    /** 取到当前 query 值的时刻（epoch 毫秒），供陈值判断；没有读数时无意义。 */
    val fetchedAtMillis: Long = 0L,
)

/**
 * 天气数据仓库：地区 → wttr.in 查询串 → 定期刷新的读数。
 *
 * **配对口径**（人 2026-11-08 裁）：地点组件与天气组件共用同一份地区真值，
 * 查询串按真实政区串（街道档含「不选」时落到区县）。查询串与地区名是同步换的
 * 真值——地区一变仓库立刻换 query/label 并作废逻辑挂在新 query 上重取；
 * 读数只有取到才更新，失败保留旧值（显示侧按 TTL 挡太陈的）。
 *
 * TTL 30 分钟按 wttr.in hourly/当前界的常识档——天气正经变化远慢于此，
 * 城市预读的失败成本也压在这一档。
 */
class WeatherRepository(
    private val client: WeatherClient,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "WeatherRepository"
        private const val TTL_MILLIS = 30L * 60_000L
    }

    private val _state = MutableStateFlow(WeatherSnapshot("", ""))
    val state: StateFlow<WeatherSnapshot> = _state.asStateFlow()

    /** 是否正在出网取文（供 UI 选「取文中」档；无地区不触发，恒 false）。 */
    private val _fetching = MutableStateFlow(false)
    val fetching: StateFlow<Boolean> = _fetching.asStateFlow()

    private val mutex = Mutex()
    private var job: Job? = null

    /**
     * 更新地区真值并立即发起一次取文（记录真值时调用；地区未变时完全无感重装）。
     * 本方法**不抛**——出网失败静默保留旧读数（显示侧按 TTL 挡陈值）。
     */
    fun updateQuery(query: String, regionLabel: String) {
        job?.cancel()
        if (query.isBlank()) {
            _state.value = WeatherSnapshot("", "")
            return
        }
        // 地区变了立刻换挂新值并作废旧读数——显示侧不再对着旧地区显示旧值。
        _state.value = WeatherSnapshot(query, regionLabel)
        job = scope.launch { refresh() }
    }

    /** 出网取一次文；同 query 重复调用会无视彼此（并发节流），失败静默。 */
    suspend fun refresh() {
        val snap = _state.value
        if (snap.query.isBlank()) return
        mutex.withLock {
            // 锁内再读一次：并发调用里先到者可能已经换过值——迟到者的 query 已过期。
            val current = _state.value
            if (current.query != snap.query || current.query.isBlank()) return
            _fetching.value = true
            try {
                val reading = client.fetch(current.query)
                if (reading != null) {
                    _state.value = current.copy(
                        reading = reading,
                        fetchedAtMillis = System.currentTimeMillis(),
                    )
                } else {
                    Log.w(TAG, "取文失败，保留旧读数：${current.query}")
                }
            } finally {
                _fetching.value = false
            }
        }
    }

    /** 当前读数是否已过 TTL（供显示层把陈值往「取文中/已陈」档拨）。 */
    fun isStale(snap: WeatherSnapshot, nowMillis: Long): Boolean {
        if (snap.reading == null) return true
        return nowMillis - snap.fetchedAtMillis > TTL_MILLIS
    }
}
