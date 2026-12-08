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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * 「当天的条目」过滤与摘要去 HTML（daily-opening-story）。
 *
 * 纯 JVM 可测：pubDate 是原始 String，过滤是我们自己写的解析，不碰 rssparser 的 Android 解析器
 * （解析侧的实测在 RssParserProbeTest / RssNewsSourceTest，那两处才需要 Robolectric）。
 */
class RssDatesTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 3)

    @Test
    fun `RFC1123 按目标时区判定当天`() {
        // 同一 UTC 瞬间在不同时区落到不同的天——这条量的是「以本地日为准」：
        // UTC 还在 12-02 晚上，+08 已经跨到 12-03 凌晨，按本地日它就是今天的条目
        assertEquals(
            LocalDate.of(2026, 12, 3),
            RssDates.dateOf("Thu, 03 Dec 2026 01:30:00 GMT", zone),
        )
        assertEquals(
            "UTC 12-02 20:00 在 +08 是 12-03 04:00",
            LocalDate.of(2026, 12, 3),
            RssDates.dateOf("Wed, 02 Dec 2026 20:00:00 GMT", zone),
        )
        assertEquals(
            "UTC 12-02 上午在 +08 仍是 12-02",
            LocalDate.of(2026, 12, 2),
            RssDates.dateOf("Wed, 02 Dec 2026 10:00:00 GMT", zone),
        )
        assertEquals("带时区的 RFC1123", LocalDate.of(2026, 12, 3), RssDates.dateOf("Thu, 03 Dec 2026 09:00:00 +0800", zone))
    }

    @Test
    fun `ISO offset 与纯日期同样可判`() {
        assertEquals(today, RssDates.dateOf("2026-12-03T09:00:00Z", zone))
        assertEquals(today, RssDates.dateOf("2026-12-03T09:00:00+08:00", zone))
        assertEquals(today, RssDates.dateOf("2026-12-03T09:00:00", zone))
        assertEquals(today, RssDates.dateOf("2026-12-03", zone))
    }

    @Test
    fun `认不出的时间串判 null 即该条被丢弃`() {
        assertNull(RssDates.dateOf(null, zone))
        assertNull(RssDates.dateOf("", zone))
        assertNull(RssDates.dateOf("上周某天的某个时候", zone))
        assertNull(RssDates.dateOf("not-a-date", zone))
        assertEquals(false, RssDates.isToday("Wed, 02 Dec 2026 10:00:00 GMT", today, zone))
        assertEquals(true, RssDates.isToday("Thu, 03 Dec 2026 01:30:00 GMT", today, zone))
    }

    @Test
    fun `摘要剥标签解实体压成单行并按上限截断`() {
        assertEquals(
            "标题里的 & 号与 <尖括号> 都在",
            RssDates.plainText("<p>标题里的 &amp; 号与 &lt;尖括号&gt; 都在</p>", 120),
        )
        assertEquals("一行 空白", RssDates.plainText("一行\n\n  空白&nbsp;", 120))
        assertEquals("abcde…", RssDates.plainText("abcdefg", 5))
        assertNull("纯标签没有正文", RssDates.plainText("<br/><span></span>", 120))
    }
}
