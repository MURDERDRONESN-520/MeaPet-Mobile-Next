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

package com.meapet.mobile.screen.whitelist

import com.meapet.mobile.screen.ScreenNodeSignal

/**
 * 白名单命中判定——全是纯函数（[ScreenNodeSignal] + [WhitelistEntry] 都不触达 Android 运行时），
 * 可在 JVM 单测里用黄金样例钉死。判据信号由 `ScreenTextReader` 与文本通道**同趟**采集，零额外成本。
 */
object WhitelistMatch {

    /**
     * 归一 `viewIdResourceName`：系统给的是 `包名:id/名字`（有时仅 `id/名字`），
     * 判据只比对末段名字。无分隔符时原样返回（trim 后空则 null）。
     */
    fun normalizeId(raw: String?): String? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val slash = s.lastIndexOf('/')
        return if (slash >= 0) s.substring(slash + 1) else s
    }

    /** 判据全空的条目不参与命中/失效（否则永远 0 命中会被误判失效退回灰带）。 */
    fun isMatchWorthy(entry: WhitelistEntry): Boolean =
        entry.matchIds.isNotEmpty() || entry.matchDescPrefixes.isNotEmpty()

    /**
     * 这屏对该条目的命中数＝`signal.resourceIds ∩ entry.matchIds` 的大小
     * ＋ content-desc 以任一 `matchDescPrefixes` 开头的节点数。
     */
    fun hitCount(signal: ScreenNodeSignal, entry: WhitelistEntry): Int {
        val idHits = if (entry.matchIds.isEmpty()) 0 else signal.resourceIds.count { it in entry.matchIds }
        val descHits = if (entry.matchDescPrefixes.isEmpty()) 0 else
            signal.descriptions.count { d -> entry.matchDescPrefixes.any { d.startsWith(it) } }
        return idHits + descHits
    }

    /**
     * 同包多形态里取「命中数最高且 ≥ minHit」的条目；全不达标返回 null（＝走灰带通用路径）。
     * [entries] 应已按包名过滤；命中数相同取表内先出现者（稳定）。
     */
    fun pick(signal: ScreenNodeSignal, entries: List<WhitelistEntry>): WhitelistEntry? {
        var best: WhitelistEntry? = null
        var bestHit = 0
        for (e in entries) {
            if (!isMatchWorthy(e)) continue
            val hit = hitCount(signal, e)
            if (hit >= e.minHit && hit > bestHit) {
                best = e
                bestHit = hit
            }
        }
        return best
    }
}
