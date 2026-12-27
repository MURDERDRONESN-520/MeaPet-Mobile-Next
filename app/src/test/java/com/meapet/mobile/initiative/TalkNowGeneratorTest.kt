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

package com.meapet.mobile.initiative

import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.model.ProtocolKind
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.opening.OpeningMaterial
import com.meapet.mobile.opening.OpeningSnippet
import com.meapet.mobile.settings.ProviderCompat
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.test.assertIs

/**
 * talkNow 生成器的 JVM 单测（照 OpeningGeneratorTest 形状：不 mock client 本体，
 * 用 [FakeHttpClientEngine] 构造真 [OpenAiCompatibleClient]，闸与契约校验穿过真实路径）。
 *
 * 钉的是人裁 2026-12-27「参数完全复用当前选择」（实现仍是独立模块）：生成器不得自带
 * temperature / max_tokens / 档位 / compat，请求形制必须与聊天侧同源。
 * 真机反证背景：自带 0.9/512/无档位/无 compat 的形制在推理模型上 21 次请求全
 * `ReasoningOnly, finish=MAX_TOKENS`（evidence/self-initiative-system/2026-12-27-m2-generator-reasoningonly.md）。
 */
class TalkNowGeneratorTest {

    private val material = OpeningMaterial(
        date = LocalDate.of(2026, 12, 28),
        sections = listOf(listOf(OpeningSnippet("刚才的聊天", "用户：台风到哪了\n助手：已到浙闽沿海喵"))),
    )

    private fun fakeChatResponse(content: String): String {
        val obj: JsonObject = buildJsonObject {
            putJsonArray("choices") {
                addJsonObject { putJsonObject("message") { put("content", content) } }
            }
        }
        return Json.encodeToString(JsonObject.serializer(), obj)
    }

    private fun ok(content: String): suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse =
        { HttpResponse(200, fakeChatResponse(content).encodeToByteArray(), "application/json") }

    private class Env(
        val engine: FakeHttpClientEngine,
        val gen: TalkNowGenerator,
    )

    private fun env(
        handler: suspend (com.meapet.mobile.client.HttpRequest) -> HttpResponse,
        acked: Boolean = true,
        temperature: Double = 0.7,
        maxTokens: Int = 4096,
        effort: String = "low",
        compat: ProviderCompat? = ProviderCompat(
            supportsReasoningEffort = false,
            maxTokensField = "max_tokens",
            thinkingFormat = "deepseek",
        ),
    ): Env {
        val engine = FakeHttpClientEngine(handler)
        val client = OpenAiCompatibleClient(
            apiKey = "k", baseUrl = "https://example.com/v1",
            text = { res, _ -> "«R$res»" }, engine = engine,
            protocol = ProtocolKind.OPENAI_COMPLETIONS,
        )
        return Env(
            engine,
            TalkNowGenerator(
                clientProvider = { client },
                modelProvider = { "chat-model" },
                acked = { acked },
                language = { AiLanguage.ZH },
                protocolProvider = { ProtocolKind.OPENAI_COMPLETIONS },
                temperatureProvider = { temperature },
                maxTokensProvider = { maxTokens },
                effortProvider = { effort },
                compatProvider = { compat },
            ),
        )
    }

    private fun bodyOf(index: Int = 0, engine: FakeHttpClientEngine): JsonObject {
        val json = assertIs<RequestBody.Json>(engine.requests[index].body, "请求体必须是 JSON")
        return Json.parseToJsonElement(json.content).jsonObject
    }

    private fun number(body: JsonObject, key: String): Double =
        body.getValue(key).jsonPrimitive.content.toDouble()

    @Test
    fun `温度与上限来自当前选择 - 自带旧值不再复现`() = runTest {
        val e = env(ok("台风快到浙闽了喵，主人收衣服了吗。"), temperature = 0.7, maxTokens = 4096)
        assertIs<TalkNowGeneration.Generated>(e.gen.generate(material))
        val body = bodyOf(engine = e.engine)
        assertEquals(0.7, number(body, "temperature"), 1e-9)
        assertEquals(4096.0, number(body, "max_tokens"), 1e-9)
        assertFalse("旧自带温度 0.9 不得复现", number(body, "temperature") == 0.9)
        assertFalse("旧自带上限 512 不得复现", number(body, "max_tokens") == 512.0)
    }

    @Test
    fun `档位与 compat 同源 - 不支持 effort 的端点写各家思考开关`() = runTest {
        val e = env(ok("说一句"), effort = "low")
        assertIs<TalkNowGeneration.Generated>(e.gen.generate(material))
        val body = bodyOf(engine = e.engine)
        // compat.thinkingFormat=deepseek 且 supportsReasoningEffort=false：档位值不发、开关照写
        // （ProtocolAdapter.kt deepseek 分支）——这正是聊天页能出正文、旧 talkNow 全灭的分界。
        assertEquals("enabled", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        assertFalse("supportsReasoningEffort=false 的端点不得下发档位字段", body.containsKey("reasoning_effort"))
    }

    @Test
    fun `effort 空即 off - 开关写 disabled 且不发档位`() = runTest {
        val e = env(ok("说一句"), effort = "")
        assertIs<TalkNowGeneration.Generated>(e.gen.generate(material))
        val body = bodyOf(engine = e.engine)
        assertEquals("disabled", body.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        assertFalse(body.containsKey("reasoning_effort"))
    }

    @Test
    fun `改设置即生效 - 上限随供应者读数变`() = runTest {
        val a = env(ok("说一句"), maxTokens = 1024)
        assertIs<TalkNowGeneration.Generated>(a.gen.generate(material))
        val b = env(ok("说一句"), maxTokens = 8192)
        assertIs<TalkNowGeneration.Generated>(b.gen.generate(material))
        assertEquals(1024.0, number(bodyOf(engine = a.engine), "max_tokens"), 1e-9)
        assertEquals(8192.0, number(bodyOf(engine = b.engine), "max_tokens"), 1e-9)
    }

    @Test
    fun `闸未开不发请求 - 与开场白同口径`() = runTest {
        val e = env(ok("任何内容"), acked = false)
        assertIs<TalkNowGeneration.NeedsAck>(e.gen.generate(material))
        assertEquals(0, e.engine.requests.size)
    }

    @Test
    fun `真机形状 - 只出思考且撞上限时三次耗尽走 Failed`() = runTest {
        // 真机读数形状（outcome=ReasoningOnly、finish=MAX_TOKENS）；重试保持 MAX_ATTEMPTS=3（人裁第四问）。
        val engine = FakeHttpClientEngine {
            HttpResponse(
                200,
                """{"choices":[{"message":{"content":"","reasoning_content":"想了很久"},"finish_reason":"length"}]}"""
                    .encodeToByteArray(),
                "application/json",
            )
        }
        val client = OpenAiCompatibleClient(
            apiKey = "k", baseUrl = "https://example.com/v1",
            text = { res, _ -> "«R$res»" }, engine = engine,
            protocol = ProtocolKind.OPENAI_COMPLETIONS,
        )
        val gen = TalkNowGenerator(
            clientProvider = { client }, modelProvider = { "chat-model" }, acked = { true },
            language = { AiLanguage.ZH }, protocolProvider = { ProtocolKind.OPENAI_COMPLETIONS },
            temperatureProvider = { 0.7 }, maxTokensProvider = { 4096 },
            effortProvider = { "" }, compatProvider = { null },
        )
        assertIs<TalkNowGeneration.Failed>(gen.generate(material))
        assertEquals("MAX_ATTEMPTS=3 保持不变", 3, engine.requests.size)
    }

    @Test
    fun `正文超契约上限 - 重试语义与开场白一致`() = runTest {
        // 契约上限 = TEXT_LIMIT*2 = 320（TalkNowGenerator.validate）；越界即重试耗尽。
        val e = env(ok("字".repeat(321)))
        assertIs<TalkNowGeneration.Failed>(e.gen.generate(material))
        assertEquals(3, e.engine.requests.size)
    }
}
