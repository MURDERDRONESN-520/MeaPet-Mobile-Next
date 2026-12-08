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

import com.meapet.mobile.client.HttpRequest
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.test.FakeHttpClientEngine
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 资讯源的端到端形状（daily-opening-story）：FakeEngine 喂 RSS XML → 只留当天条目 →
 * 产出带来源名的片段；坏源不炸整批。
 *
 * 必须 Robolectric：rssparser 6.1.1 的 Android 变体用 android.xmlpull 工厂（探针实测纯 JVM 直接 NPE）。
 */
@RunWith(RobolectricTestRunner::class)
class RssNewsSourceTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 3)

    private val feedXml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0">
          <channel>
            <title>示例源</title>
            <item>
              <title>今天的头条</title>
              <description>&lt;p&gt;头条的&lt;b&gt;摘要&lt;/b&gt;&lt;/p&gt;</description>
              <pubDate>Thu, 03 Dec 2026 01:30:00 GMT</pubDate>
            </item>
            <item>
              <title>昨天的旧闻</title>
              <pubDate>Wed, 02 Dec 2026 10:00:00 GMT</pubDate>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    private fun engineReturning(status: Int, body: String) = FakeHttpClientEngine { _: HttpRequest ->
        HttpResponse(status, body.encodeToByteArray(), "application/rss+xml")
    }

    @Test
    fun `只留当天条目并带上来源与摘要`() = runTest {
        val source = RssNewsSource(
            fetcher = RssFetcher(engineReturning(200, feedXml)),
            urls = { listOf("https://example.test/feed") },
        )
        val snippets = source.contribute(today, zone)
        assertEquals(1, snippets.size)
        assertEquals(RssNewsSource.LABEL, snippets.first().label)
        assertTrue("实际=${snippets.first().text}", snippets.first().text.contains("示例源：今天的头条"))
        assertTrue("摘要应已剥标签", snippets.first().text.contains("头条的 摘要"))
        assertTrue("旧闻不该进素材", !snippets.first().text.contains("旧闻"))
    }

    @Test
    fun `坏源返回空而不抛——其余源照收`() = runTest {
        val source = RssNewsSource(
            fetcher = RssFetcher(
                FakeHttpClientEngine { req: HttpRequest ->
                    if (req.url.contains("broken")) HttpResponse(500, ByteArray(0), null)
                    else HttpResponse(200, feedXml.encodeToByteArray(), "application/rss+xml")
                },
            ),
            urls = { listOf("https://broken.test/feed", "https://example.test/feed") },
        )
        val snippets = source.contribute(today, zone)
        assertEquals("坏源不该贡献，也不该带走好源", 1, snippets.size)
    }

    @Test
    fun `同一天同进程只拉一次`() = runTest {
        val engine = engineReturning(200, feedXml)
        val source = RssNewsSource(fetcher = RssFetcher(engine), urls = { listOf("https://example.test/feed") })
        source.contribute(today, zone)
        source.contribute(today, zone)
        assertEquals("缓存没生效：拉了两遍", 1, engine.requests.size)
        // 换一天就该重拉（资讯的现值必须当场取）
        source.contribute(today.plusDays(1), zone)
        assertEquals(2, engine.requests.size)
    }
}
