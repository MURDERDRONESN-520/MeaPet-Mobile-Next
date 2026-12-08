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

package com.meapet.mobile.opening

import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.test.FakeHttpClientEngine
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertIs

/**
 * 编排层的四条分支（daily-opening-story）：关闭 / 今天已跑 / 成功落历史 / 失败走兜底。
 * 生成器用真 [OpeningGenerator] + [FakeHttpClientEngine]，历史用纯内存 [ConversationManager]，
 * 整条链穿过真实执行路径。
 */
class OpeningControllerTest {

    private val zone = ZoneId.of("UTC")
    private val date = LocalDate.of(2026, 12, 3)

    private fun fakeChatResponse(content: String): String {
        val obj: JsonObject = buildJsonObject {
            putJsonArray("choices") {
                addJsonObject { putJsonObject("message") { put("content", content) } }
            }
        }
        return Json.encodeToString(JsonObject.serializer(), obj)
    }

    private class FakeSource(override val id: String) : OpeningContextSource {
        override suspend fun contribute(date: LocalDate, zone: ZoneId) =
            listOf(OpeningSnippet(id, "素材内容"))
    }

    private fun controller(
        handler: suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse,
        enabled: Boolean = true,
        acked: Boolean = true,
        lastDate: String = "",
        conversationManager: ConversationManager = ConversationManager(),
    ): Triple<OpeningController, FakeHttpClientEngine, ConversationManager> {
        val engine = FakeHttpClientEngine(handler)
        val client = OpenAiCompatibleClient(
            apiKey = "k", baseUrl = "https://example.com/v1",
            text = { res, _ -> "«R$res»" }, engine = engine,
        )
        val ledger = mutableListOf(lastDate)
        val c = OpeningController(
            guard = DailyOpeningRunGuard(
                lastDate = { ledger.single() },
                markRun = { ledger[0] = it },
                today = { date },
            ),
            registry = OpeningSourceRegistry(listOf(FakeSource("todo")), zone = zone),
            generator = OpeningGenerator(
                clientProvider = { client },
                modelProvider = { "story-model" },
                acked = { acked },
                zone = zone,
            ),
            conversationManager = conversationManager,
            enabled = { enabled },
            fallbackSelector = com.meapet.mobile.opening.fallback.ResponseSelector(
                rules = listOf(
                    com.meapet.mobile.opening.fallback.ResponseRule(
                        priority = Int.MAX_VALUE,
                        conditions = emptySet(),
                        group = com.meapet.mobile.opening.fallback.ResponseGroup(1),
                    )
                ),
                store = com.meapet.mobile.opening.fallback.FallbackPickStore.InMemory(),
                linesOf = { listOf("本地兜底喵") },
            ),
            hourProvider = { 9 },
        )
        return Triple(c, engine, conversationManager)
    }

    private fun ok(content: String): suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse =
        { HttpResponse(200, fakeChatResponse(content).encodeToByteArray(), "application/json") }

    @Test
    fun generatedOpeningLandsAsAssistantMessageInHistory() = kotlinx.coroutines.test.runTest {
        val text = "新的一天喵，房租十点要交。"
        val (c, engine, history) = controller(ok(text))

        val outcome = assertIs<OpeningOutcome.Generated>(c.runIfNeeded())
        assertEquals(text, outcome.text)
        assertEquals(1, engine.requests.size)

        val injected = history.getMessages().single()
        assertEquals("角色消息用 assistant，不用 system（人裁 2026-12-02 第二轮）", ChatRole.assistant, injected.role)
        assertEquals(text, injected.content)
        assertTrue("assistant 天然在聊天列表可见", injected.isVisibleInUi)
    }

    @Test
    fun noSubstantiveInputSkipsApiEntirely() = kotlinx.coroutines.test.runTest {
        // 反证（核心）：除日期时间外三路全空 → generator 零调用、本地兜底文本
        val engine = FakeHttpClientEngine(ok("不该被调用"))
        val client = OpenAiCompatibleClient(
            apiKey = "k", baseUrl = "https://example.com/v1",
            text = { res, _ -> "«R$res»" }, engine = engine,
        )
        val history = ConversationManager()
        val dateOnlySource = object : OpeningContextSource {
            override val id: String = "date-time"
            override suspend fun contribute(date: LocalDate, zone: ZoneId) =
                listOf(OpeningSnippet("日期时间", "2026-12-03 星期四"))
        }
        val c = OpeningController(
            guard = DailyOpeningRunGuard(lastDate = { "" }, markRun = { }, today = { date }),
            registry = OpeningSourceRegistry(listOf(dateOnlySource), zone = zone),
            generator = OpeningGenerator(
                clientProvider = { client }, modelProvider = { "story-model" },
                acked = { true }, zone = zone,
            ),
            conversationManager = history,
            enabled = { true },
            fallbackSelector = com.meapet.mobile.opening.fallback.ResponseSelector(
                rules = listOf(
                    com.meapet.mobile.opening.fallback.ResponseRule(
                        priority = Int.MAX_VALUE, conditions = emptySet(),
                        group = com.meapet.mobile.opening.fallback.ResponseGroup(1),
                    )
                ),
                store = com.meapet.mobile.opening.fallback.FallbackPickStore.InMemory(),
                linesOf = { listOf("本地兜底喵") },
            ),
            hourProvider = { 9 },
        )
        val outcome = assertIs<OpeningOutcome.Fallback>(c.runIfNeeded())
        assertEquals("本地兜底喵", outcome.text)
        assertEquals("无实质输入不发请求", 0, engine.requests.size)
        assertEquals("兜底不进历史", 0, history.size)
    }

    @Test
    fun disabledSkipsEverything() = kotlinx.coroutines.test.runTest {
        val (c, engine, history) = controller(ok("任何内容"), enabled = false)
        assertNull("关着什么都不弹", c.runIfNeeded())
        assertEquals("不聚合素材、不发请求", 0, engine.requests.size)
        assertEquals(0, history.size)
    }

    @Test
    fun alreadyRanTodayIsNotRunAgain() = kotlinx.coroutines.test.runTest {
        val (c, engine, history) = controller(ok("任何内容"), lastDate = "2026-12-03")
        assertNull(c.runIfNeeded())
        assertEquals(0, engine.requests.size)
        assertEquals(0, history.size)
    }

    @Test
    fun generationFailureFallsBackWithoutTouchingHistory() = kotlinx.coroutines.test.runTest {
        // 生成失败（这里用「未配置模型」造失败）→ 兜底问好，且兜底不进对话历史
        val engine = FakeHttpClientEngine(ok("任何内容"))
        val client = OpenAiCompatibleClient(
            apiKey = "k", baseUrl = "https://example.com/v1",
            text = { res, _ -> "«R$res»" }, engine = engine,
        )
        val history = ConversationManager()
        val c = OpeningController(
            guard = DailyOpeningRunGuard(
                lastDate = { "" }, markRun = { }, today = { date },
            ),
            registry = OpeningSourceRegistry(listOf(FakeSource("todo")), zone = zone),
            generator = OpeningGenerator(
                clientProvider = { client },
                modelProvider = { "" },
                acked = { true },
                zone = zone,
            ),
            conversationManager = history,
            enabled = { true },
            fallbackSelector = com.meapet.mobile.opening.fallback.ResponseSelector(
                rules = listOf(
                    com.meapet.mobile.opening.fallback.ResponseRule(
                        priority = Int.MAX_VALUE, conditions = emptySet(),
                        group = com.meapet.mobile.opening.fallback.ResponseGroup(1),
                    )
                ),
                store = com.meapet.mobile.opening.fallback.FallbackPickStore.InMemory(),
                linesOf = { listOf("本地兜底喵") },
            ),
            hourProvider = { 9 },
        )

        assertIs<OpeningOutcome.Fallback>(c.runIfNeeded())
        assertEquals("兜底是 UI 兜底，不塞进历史", 0, history.size)
        assertEquals(0, engine.requests.size)
    }

    @Test
    fun unackedGateSurfacesNeedsAckForUnifiedAckPage() = kotlinx.coroutines.test.runTest {
        val (c, engine, history) = controller(ok("任何内容"), acked = false)
        assertIs<OpeningOutcome.NeedsAck>(c.runIfNeeded())
        assertEquals(0, engine.requests.size)
        assertEquals(0, history.size)
    }
}
