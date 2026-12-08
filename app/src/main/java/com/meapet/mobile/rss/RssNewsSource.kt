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

package com.meapet.mobile.rss

import com.meapet.mobile.opening.OpeningContextSource
import com.meapet.mobile.opening.OpeningSnippet
import java.time.LocalDate
import java.time.ZoneId

/**
 * 网络资讯源（daily-opening-story 的第四类注册源）：用户自订的 RSS URL，
 * 启动时拉**当天**条目的标题与摘要喂生成（人裁 2026-12-02）。
 *
 * 单源失败不抛：某个 URL 挂了只是少一条素材，其余 URL 照收——`RssFetcher` 已把失败折成 null，
 * 这里不额外制造异常（注册表的折叠是第二道保险）。
 *
 * 同一天同进程内缓存一次：日切补记与开场白都在启动链上，别为一个 URL 拉两遍。
 * 缓存不落盘——资讯的现值就该是当场拉的，隔夜标题进素材会把旧闻当今天的安排。
 */
class RssNewsSource(
    private val fetcher: RssFetcher,
    private val urls: () -> List<String>,
    /** 每个源最多带几条：源多时不致把素材区塞满标题。 */
    private val maxItemsPerFeed: Int = 5,
    /** 单条摘要长度上限。 */
    private val snippetLimit: Int = 120,
) : OpeningContextSource {

    private var cachedDate: LocalDate? = null
    private var cachedSnippets: List<OpeningSnippet> = emptyList()

    override val id: String = ID

    override suspend fun contribute(date: LocalDate, zone: ZoneId): List<OpeningSnippet> {
        if (cachedDate == date) return cachedSnippets
        val snippets = urls().mapNotNull { url -> fetchFeed(url, date, zone) }.flatten()
        cachedDate = date
        cachedSnippets = snippets
        return snippets
    }

    private suspend fun fetchFeed(url: String, date: LocalDate, zone: ZoneId): List<OpeningSnippet> {
        val channel = fetcher.fetchChannel(url) ?: return emptyList()
        val feedTitle = channel.title?.trim()?.ifBlank { null } ?: url
        return channel.items
            .filter { RssDates.isToday(it.pubDate, date, zone) }
            .take(maxItemsPerFeed)
            .mapNotNull { item ->
                val title = item.title?.trim()?.ifBlank { null } ?: return@mapNotNull null
                val summary = RssDates.plainText(item.description ?: item.content, snippetLimit)
                OpeningSnippet(LABEL, if (summary != null) "$feedTitle：$title（$summary）" else "$feedTitle：$title")
            }
    }

    companion object {
        const val ID = "rss-news"
        const val LABEL = "今天的订阅资讯"
    }
}
