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

package com.meapet.mobile.client.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 四协议声明驱动的构造/解析单测（非流式 + 工具调用）。 */
class ProtocolAdapterTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun parse(s: String): JsonObject = json.parseToJsonElement(s).jsonObject

    private val sampleMessages = listOf(
        buildJsonObject { put("role", "system"); put("content", "你是助手") },
        buildJsonObject { put("role", "user"); put("content", "你好") },
    )
    private val sampleTools: JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", "get_weather")
                put("description", "查天气")
                put("parameters", buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) })
            })
        })
    }

    @Test
    fun `openai-completions 零回归`() {
        val body = parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, 0.5, 100, sampleTools, "auto"))
        assertEquals("chat/completions", OpenAiCompletionsAdapter.chatPath("m"))
        assertEquals("m", body["model"]?.jsonPrimitive?.content)
        assertEquals(false, body["stream"]?.jsonPrimitive?.content?.toBoolean())
        assertEquals("get_weather", body["tools"]?.jsonArray?.get(0)?.jsonObject?.get("function")?.jsonObject?.get("name")?.jsonPrimitive?.content)
        val resp = """{"choices":[{"message":{"content":"你好呀","tool_calls":[{"id":"c1","function":{"name":"get_weather","arguments":"{}"}}]}}],"usage":{"prompt_tokens":12}}"""
        assertEquals("你好呀", OpenAiCompletionsAdapter.parseContent(resp))
        assertEquals("c1", OpenAiCompletionsAdapter.parseToolCalls(resp).first().id)
        assertEquals(12, OpenAiCompletionsAdapter.parsePromptTokens(resp))
    }

    @Test
    fun `anthropic-messages 按官方一手事实构造`() {
        val body = parse(AnthropicMessagesAdapter.buildBody("claude", sampleMessages, null, 1024, sampleTools, null))
        assertEquals("messages", AnthropicMessagesAdapter.chatPath("claude"))
        assertEquals("x-api-key", AnthropicMessagesAdapter.authHeaders("k").keys.first())
        assertEquals("2023-06-01", AnthropicMessagesAdapter.authHeaders("k")["anthropic-version"])
        assertEquals("claude", body["model"]?.jsonPrimitive?.content)
        assertEquals("1024", body["max_tokens"]?.jsonPrimitive?.content) // 必填
        assertEquals("你是助手", body["system"]?.jsonPrimitive?.content) // system 抽到顶层
        assertEquals("get_weather", body["tools"]?.jsonArray?.get(0)?.jsonObject?.get("name")?.jsonPrimitive?.content)
        assertTrue(body["tools"]?.jsonArray?.get(0)?.jsonObject?.containsKey("input_schema") == true)
        val msgs = body["messages"]?.jsonArray ?: throw AssertionError("missing messages")
        assertEquals("user", msgs[0].jsonObject["role"]?.jsonPrimitive?.content)
        val resp = """{"content":[{"type":"text","text":"你好"},{"type":"tool_use","id":"t1","name":"get_weather","input":{}}],"usage":{"input_tokens":9}}"""
        assertEquals("你好", AnthropicMessagesAdapter.parseContent(resp))
        assertEquals("t1", AnthropicMessagesAdapter.parseToolCalls(resp).first().id)
        assertEquals(9, AnthropicMessagesAdapter.parsePromptTokens(resp))
    }

    @Test
    fun `google-generative-ai 按官方一手事实构造`() {
        val body = parse(GoogleGenerativeAiAdapter.buildBody("gemini-2", sampleMessages, 0.3, 200, sampleTools, null))
        assertEquals("models/gemini-2:generateContent", GoogleGenerativeAiAdapter.chatPath("gemini-2"))
        assertEquals("x-goog-api-key", GoogleGenerativeAiAdapter.authHeaders("k").keys.first())
        assertEquals("你是助手", body["systemInstruction"]?.jsonObject?.get("parts")?.jsonArray?.get(0)?.jsonObject?.get("text")?.jsonPrimitive?.content)
        assertEquals("200", body["generationConfig"]?.jsonObject?.get("maxOutputTokens")?.jsonPrimitive?.content)
        assertEquals("get_weather", body["tools"]?.jsonArray?.get(0)?.jsonObject?.get("functionDeclarations")?.jsonArray?.get(0)?.jsonObject?.get("name")?.jsonPrimitive?.content)
        val resp = """{"candidates":[{"content":{"parts":[{"text":"你好"},{"functionCall":{"name":"get_weather","args":{}}}]}}],"usageMetadata":{"promptTokenCount":7}}"""
        assertEquals("你好", GoogleGenerativeAiAdapter.parseContent(resp))
        assertEquals("get_weather", GoogleGenerativeAiAdapter.parseToolCalls(resp).first().name)
        assertEquals(7, GoogleGenerativeAiAdapter.parsePromptTokens(resp))
    }

    @Test
    fun `openai-responses 按pi-ai语义构造`() {
        val body = parse(OpenAiResponsesAdapter.buildBody("gpt", sampleMessages, null, 8, sampleTools, null))
        assertEquals("responses", OpenAiResponsesAdapter.chatPath("gpt"))
        assertEquals("get_weather", body["tools"]?.jsonArray?.get(0)?.jsonObject?.get("name")?.jsonPrimitive?.content)
        assertEquals("16", body["max_output_tokens"]?.jsonPrimitive?.content) // Responses 拒绝 <16
        val inputs = body["input"]?.jsonArray ?: throw AssertionError("missing input")
        assertEquals("system", inputs[0].jsonObject["role"]?.jsonPrimitive?.content)
        val resp = """{"output":[{"type":"message","content":[{"text":"你好"}]},{"type":"function_call","call_id":"fc1","name":"get_weather","arguments":"{}"}],"usage":{"input_tokens":11}}"""
        assertEquals("你好", OpenAiResponsesAdapter.parseContent(resp))
        assertEquals("fc1", OpenAiResponsesAdapter.parseToolCalls(resp).first().id)
        assertEquals(11, OpenAiResponsesAdapter.parsePromptTokens(resp))
    }

    @Test
    fun `思考档位按中间层wire值映射四协议请求字段`() {
        // openai-completions / z.ai：reasoning_effort
        val oai = parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, null, null, null, null, "medium"))
        assertEquals("medium", oai["reasoning_effort"]?.jsonPrimitive?.content)
        // 空串=不发送
        val oaiOff = parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, null, null, null, null, ""))
        assertTrue(!oaiOff.containsKey("reasoning_effort"))
        // anthropic（AMD NIM 实测口径）：reasoning_effort
        val anth = parse(AnthropicMessagesAdapter.buildBody("m", sampleMessages, null, 100, null, null, "medium"))
        assertEquals("medium", anth["reasoning_effort"]?.jsonPrimitive?.content)
        // google：generationConfig.thinkingConfig.thinkingLevel
        val ggl = parse(GoogleGenerativeAiAdapter.buildBody("m", sampleMessages, null, 100, null, null, "high"))
        assertEquals("high", ggl["generationConfig"]?.jsonObject?.get("thinkingConfig")?.jsonObject?.get("thinkingLevel")?.jsonPrimitive?.content)
        // responses：reasoning.effort
        val rsp = parse(OpenAiResponsesAdapter.buildBody("m", sampleMessages, null, 100, null, null, "low"))
        assertEquals("low", rsp["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.content)
    }

    @Test
    fun `思考内容提取四协议`() {
        // completions: reasoning_content / reasoning
        assertEquals("思考中", OpenAiCompletionsAdapter.parseReasoning(
            """{"choices":[{"message":{"content":"OK","reasoning_content":"思考中"}}]}"""))
        assertEquals("思考中", OpenAiCompletionsAdapter.parseReasoning(
            """{"choices":[{"message":{"content":"OK","reasoning":"思考中"}}]}"""))
        assertTrue(OpenAiCompletionsAdapter.parseReasoning(
            """{"choices":[{"message":{"content":"OK"}}]}""") == null)
        // anthropic: content[].type=thinking 的 thinking
        assertEquals("想", AnthropicMessagesAdapter.parseReasoning(
            """{"content":[{"type":"thinking","thinking":"想"},{"type":"text","text":"OK"}]}"""))
        // google: parts[].thought=true 的 text
        assertEquals("想", GoogleGenerativeAiAdapter.parseReasoning(
            """{"candidates":[{"content":{"parts":[{"text":"想","thought":true},{"text":"OK"}]}}]}"""))
        // responses: output[].type=reasoning 的 summary[].text
        assertEquals("想", OpenAiResponsesAdapter.parseReasoning(
            """{"output":[{"type":"reasoning","summary":[{"text":"想"}]},{"type":"message","content":[{"text":"OK"}]}]}"""))
    }

    @Test
    fun `compat影响请求字段-maxTokensField与thinkingFormat`() {
        val compat = com.meapet.mobile.settings.ProviderCompat(
            maxTokensField = "max_completion_tokens", thinkingFormat = "zai",
        )
        val body = parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, null, 100, null, null, "medium", compat))
        assertEquals("100", body["max_completion_tokens"]?.jsonPrimitive?.content)
        assertTrue(!body.containsKey("max_tokens"))
        assertEquals("enabled", body["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("medium", body["reasoning_effort"]?.jsonPrimitive?.content)
        // qwen 用 enable_thinking 开关
        val qwenCompat = com.meapet.mobile.settings.ProviderCompat(thinkingFormat = "qwen")
        val qwen = parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, null, null, null, null, "low", qwenCompat))
        assertEquals("true", qwen["enable_thinking"]?.jsonPrimitive?.content)
    }

    @Test
    fun `thinkingFormat全量分支字段形状`() {
        fun body(fmt: String, effort: String = "high", extra: com.meapet.mobile.settings.ProviderCompat.() -> com.meapet.mobile.settings.ProviderCompat = { this }) =
            parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, null, 32768, null, null, effort,
                com.meapet.mobile.settings.ProviderCompat(thinkingFormat = fmt).extra()))
        // deepseek：thinking.type
        assertEquals("enabled", body("deepseek")["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        // openrouter/together：端点支持 reasoning_effort 时优先写它（DSH 对齐，nvidia 实测写 reasoning 对象→400）
        assertEquals("high", body("openrouter")["reasoning_effort"]?.jsonPrimitive?.content)
        assertTrue(!body("openrouter").containsKey("reasoning"))
        assertEquals("high", body("together")["reasoning_effort"]?.jsonPrimitive?.content)
        assertTrue(!body("together").containsKey("reasoning"))
        // 端点明确不支持 reasoning_effort 时回落到各家 reasoning 对象开关
        val openrouterNoEffort = body("openrouter") { copy(supportsReasoningEffort = false) }
        assertEquals("true", openrouterNoEffort["reasoning"]?.jsonObject?.get("enabled")?.jsonPrimitive?.content)
        // string-thinking：thinking 字符串
        assertEquals("high", body("string-thinking")["thinking"]?.jsonPrimitive?.content)
        // qwen-chat-template：chat_template_kwargs
        assertEquals("true", body("qwen-chat-template")["chat_template_kwargs"]?.jsonObject?.get("enable_thinking")?.jsonPrimitive?.content)
        // baseten：chat_template_args 的 $var 解析
        val baseten = com.meapet.mobile.settings.ProviderCompat(thinkingFormat = "baseten",
            chatTemplateArgs = kotlinx.serialization.json.buildJsonObject {
                put("enable_thinking", kotlinx.serialization.json.buildJsonObject {
                    put("\$var", kotlinx.serialization.json.JsonPrimitive("thinking.enabled"))
                })
            })
        val b = parse(OpenAiCompletionsAdapter.buildBody("m", sampleMessages, null, 32768, null, null, "high", baseten))
        assertEquals("true", b["chat_template_args"]?.jsonObject?.get("enable_thinking")?.jsonPrimitive?.content)
        // thinkingTokenBudgetField：high=16384 但 ceiling 32768 留 1024 → 16384
        val budgeted = com.meapet.mobile.settings.ProviderCompat(thinkingTokenBudgetField = "thinking_token_budget")
        assertEquals("16384", body("openai", extra = { budgeted })["thinking_token_budget"]?.jsonPrimitive?.content)
    }

    @Test
    fun `注册表按kind返回正确适配器`() {
        ProtocolKind.entries.forEach { kind ->
            assertEquals(kind, ProtocolAdapters.forKind(kind).kind)
        }
        assertEquals(ProtocolKind.OPENAI_COMPLETIONS, ProtocolKind.from(null))
        assertEquals(ProtocolKind.ANTHROPIC_MESSAGES, ProtocolKind.from("anthropic-messages"))
    }

    @Test
    fun `supportsReasoningEffort为false时不发档位字段`() {
        val compat = com.meapet.mobile.settings.ProviderCompat(supportsReasoningEffort = false)
        // OpenAI 标准分支：原本会发 reasoning_effort
        val body = parse(OpenAiCompletionsAdapter.buildBody(
            "m", sampleMessages, null, 100, null, null, effort = "high", compat = compat,
        ))
        assertEquals(null, body["reasoning_effort"])
        // baseten：原本即使 off 也发 "none"
        val bt = com.meapet.mobile.settings.ProviderCompat(
            supportsReasoningEffort = false, thinkingFormat = "baseten",
        )
        val btBody = parse(OpenAiCompletionsAdapter.buildBody(
            "m", sampleMessages, null, 100, null, null, effort = "high", compat = bt,
        ))
        assertEquals(null, btBody["reasoning_effort"])
        // openrouter：reasoning 对象里不应有 effort
        val or = com.meapet.mobile.settings.ProviderCompat(
            supportsReasoningEffort = false, thinkingFormat = "openrouter",
        )
        val orBody = parse(OpenAiCompletionsAdapter.buildBody(
            "m", sampleMessages, null, 100, null, null, effort = "high", compat = or,
        ))
        assertEquals(null, orBody["reasoning"]?.jsonObject?.get("effort"))
        // 未设该字段（null）时照旧发送（零回归）
        val normal = parse(OpenAiCompletionsAdapter.buildBody(
            "m", sampleMessages, null, 100, null, null, effort = "high",
        ))
        assertEquals("high", normal["reasoning_effort"]?.jsonPrimitive?.content)
    }

    @Test
    fun `supportsDeveloperRole为false时system消息保持system`() {
        val compat = com.meapet.mobile.settings.ProviderCompat(supportsDeveloperRole = false)
        val dev = buildJsonObject { put("role", "developer"); put("content", "你是助手") }
        val body = parse(OpenAiCompletionsAdapter.buildBody(
            "m", listOf(dev), null, 100, null, null, compat = compat,
        ))
        assertEquals("system", body["messages"]?.jsonArray?.get(0)?.jsonObject?.get("role")?.jsonPrimitive?.content)
        // 未设时原样透传
        val normal = parse(OpenAiCompletionsAdapter.buildBody("m", listOf(dev), null, 100, null, null))
        assertEquals("developer", normal["messages"]?.jsonArray?.get(0)?.jsonObject?.get("role")?.jsonPrimitive?.content)
    }

    @Test
    fun `工具回灌消息在各协议正确转换`() {
        val toolMsg = buildJsonObject {
            put("role", "tool")
            put("tool_call_id", "call-1")
            put("content", "22度")
            put("name", "get_weather")
        }
        val anth = parse(AnthropicMessagesAdapter.buildBody("c", listOf(toolMsg), null, 100, null, null))
        val aMsg = anth["messages"]?.jsonArray?.get(0)?.jsonObject ?: throw AssertionError()
        assertEquals("user", aMsg["role"]?.jsonPrimitive?.content)
        assertEquals("tool_result", aMsg["content"]?.jsonArray?.get(0)?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("call-1", aMsg["content"]?.jsonArray?.get(0)?.jsonObject?.get("tool_use_id")?.jsonPrimitive?.content)

        val ggl = parse(GoogleGenerativeAiAdapter.buildBody("g", listOf(toolMsg), null, 100, null, null))
        assertEquals("model", ggl["contents"]?.jsonArray?.get(0)?.jsonObject?.get("role")?.jsonPrimitive?.content)
        val fr = ggl["contents"]?.jsonArray?.get(0)?.jsonObject?.get("parts")?.jsonArray?.get(0)?.jsonObject?.get("functionResponse")?.jsonObject
            ?: throw AssertionError("missing functionResponse")
        assertEquals("get_weather", fr["name"]?.jsonPrimitive?.content)

        val oai = parse(OpenAiResponsesAdapter.buildBody("o", listOf(toolMsg), null, 100, null, null))
        assertEquals("function_call_output", oai["input"]?.jsonArray?.get(0)?.jsonObject?.get("type")?.jsonPrimitive?.content)
    }
}
