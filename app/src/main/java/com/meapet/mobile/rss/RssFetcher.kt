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

import android.util.Log
import com.meapet.mobile.client.HttpClientEngine
import com.meapet.mobile.client.HttpMethod
import com.meapet.mobile.client.HttpRequest
import com.prof18.rssparser.RssParser
import com.prof18.rssparser.model.RssChannel

/**
 * RSS 抓取（daily-opening-story 的资讯输入源）：**自己用项目 HttpClientEngine GET 拿 XML 字符串，
 * 再交给 rssparser 解析**——不实现 rssparser 自己的 `XmlFetcher`。
 *
 * 为什么自己发请求（提案 §2 的实现层修正）：
 * - 超时/重试口径与全项目一致（装配侧给短档引擎实例，不与服务 LLM 的 300s 长档共用）；
 * - 单测可以直接喂 FakeHttpClientEngine，不碰库的私有抓取实现；
 * - 解析侧实测过（evidence/daily-opening-story/2026-12-02-rss-library-probe.md）：
 *   `RssParser().parse(xmlString)` 对 RSS2.0 与 Atom 都可用。
 */
class RssFetcher(private val engine: HttpClientEngine) {

    /**
     * @return 解析出的频道；网络失败、非 2xx、解析异常都返回 null（调用侧按「这一源没内容」处理）。
     */
    suspend fun fetchChannel(url: String): RssChannel? {
        val response = try {
            engine.execute(
                HttpRequest(
                    method = HttpMethod.GET,
                    url = url,
                    headers = mapOf("User-Agent" to USER_AGENT, "Accept" to "application/rss+xml, application/xml, text/xml"),
                ),
            )
        } catch (e: Exception) {
            Log.w(TAG, "RSS 抓取失败 url=$url", e)
            return null
        }
        if (response.statusCode !in 200..299) {
            Log.w(TAG, "RSS 抓取非 2xx: ${response.statusCode} url=$url")
            return null
        }
        val xml = response.bodyAsText()
        if (xml.isBlank()) {
            Log.w(TAG, "RSS 响应为空 url=$url")
            return null
        }
        return try {
            RssParser().parse(xml)
        } catch (e: Exception) {
            Log.w(TAG, "RSS 解析失败 url=$url", e)
            null
        }
    }

    private companion object {
        const val TAG = "RssFetcher"
        const val USER_AGENT = "mea-pet-mobile/1.0 (daily-opening-story)"
    }
}
