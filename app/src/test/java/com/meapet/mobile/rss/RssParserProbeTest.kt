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

import com.prof18.rssparser.RssParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * daily-opening-story 选型探针：rssparser 6.1.1 能否零网络解析
 * RSS 2.0 与 Atom 字符串，并拿到「当天条目」所需的标题/摘要/链接/发布时间。
 *
 * 必须跑在 Robolectric 下：6.1.1 的 Android 变体用 AndroidXmlParser
 * （android.xmlpull.v1.XmlPullParserFactory），纯 JVM 单测里工厂为 null 直接 NPE——
 * 这正说明它解析走 Android 平台实现，JVM 变体才用别的实现。真机运行天然可用。
 */
@RunWith(RobolectricTestRunner::class)
class RssParserProbeTest {

    private val rss20 = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0">
          <channel>
            <title>示例博客</title>
            <link>https://example.com</link>
            <description>一个示例源</description>
            <item>
              <title>今天的头条</title>
              <link>https://example.com/today</link>
              <description>头条的摘要内容</description>
              <pubDate>Tue, 02 Dec 2026 08:30:00 GMT</pubDate>
              <guid>https://example.com/today</guid>
            </item>
            <item>
              <title>昨天的旧闻</title>
              <link>https://example.com/yesterday</link>
              <pubDate>Mon, 01 Dec 2026 08:30:00 GMT</pubDate>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private val atom = """
        <?xml version="1.0" encoding="utf-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <title>示例 Atom 源</title>
          <link href="https://example.org/feed" rel="self"/>
          <link href="https://example.org" rel="alternate"/>
          <updated>2026-12-02T09:00:00Z</updated>
          <entry>
            <title>Atom 今日条目</title>
            <link href="https://example.org/posts/1" rel="alternate"/>
            <summary>Atom 摘要</summary>
            <updated>2026-12-02T09:00:00Z</updated>
            <id>urn:uuid:1</id>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun `RSS2 字符串解析拿到标题摘要链接发布时间`() = runTest {
        val channel = RssParser().parse(rss20)
        assertEquals("示例博客", channel.title)
        assertEquals(2, channel.items.size)
        val first = channel.items.first()
        assertEquals("今天的头条", first.title)
        assertEquals("https://example.com/today", first.link)
        assertEquals("头条的摘要内容", first.description)
        // 6.1.1 的 pubDate 是原始 String（RFC 1123），调用方自己按「今天」过滤当天条目
        assertEquals("Tue, 02 Dec 2026 08:30:00 GMT", first.pubDate)
    }

    @Test
    fun `Atom 字符串解析同样可用`() = runTest {
        val channel = RssParser().parse(atom)
        assertEquals("示例 Atom 源", channel.title)
        assertEquals(1, channel.items.size)
        val entry = channel.items.first()
        assertEquals("Atom 今日条目", entry.title)
        // Atom 正文摘要落在 description/content
        assertTrue("实际=${entry.description}", entry.description?.contains("Atom 摘要") == true)
    }
}
