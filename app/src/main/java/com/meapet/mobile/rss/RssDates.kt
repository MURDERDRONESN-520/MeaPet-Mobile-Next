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

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * RSS 的日期与正文工具。
 *
 * rssparser 6.1.1 的 `pubDate` 是**原始 String**（探针实测：RFC 1123 原文照抄，库不做解析），
 * 所以「只要当天的条目」这条过滤得自己写。各家源的写法不统一，依次试四种格式：
 * RFC 1123（RSS 传统）→ ISO offset（Atom 常见，含 `Z`）→ ISO local → 纯日期。
 *
 * **解析不动就丢弃该条**：让旧闻冒充今天的新闻是内容级错误（模型会把上周的事当今天安排提），
 * 而漏掉一条只是素材变薄——两害相权取其轻。
 */
internal object RssDates {

    /** 原始时间串 → 该串所表示的本地日期；认不出返回 null。 */
    fun dateOf(raw: String?, zone: ZoneId): LocalDate? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty()) return null
        runCatching {
            ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).withZoneSameInstant(zone).toLocalDate()
        }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(text).atZoneSameInstant(zone).toLocalDate() }.getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(text).atZone(zone).toLocalDate() }.getOrNull()?.let { return it }
        return runCatching { LocalDate.parse(text) }.getOrNull()
    }

    fun isToday(raw: String?, today: LocalDate, zone: ZoneId): Boolean = dateOf(raw, zone) == today

    /**
     * 摘要去 HTML：剥标签、解几个常见实体、压成单行空白，然后按 [limit] 截断。
     * 摘要进提示词是纯文本素材，标签和实体会挤占字数并干扰模型读句子。
     */
    fun plainText(raw: String?, limit: Int): String? {
        val stripped = (raw ?: "")
            .replace(Regex("<[^>]*>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (stripped.isEmpty()) return null
        return if (stripped.length <= limit) stripped else stripped.take(limit) + "…"
    }
}
