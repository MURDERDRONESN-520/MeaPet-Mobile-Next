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

package com.meapet.mobile.screen

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.ProviderStore
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.vision.VisionCapability
import com.meapet.mobile.vision.VisionFailure
import com.meapet.mobile.vision.VisionRouter
import com.meapet.mobile.vision.VisionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 识屏编排的分支契约（阶段 3 的回归钉：路由入口切 VisionService.decide 后四路径行为不变）。
 *
 * 桩形：controller 只桩两个读取入口（本地读 / 视觉取帧），ChatService 走真实实现 +
 * FakeHttpClientEngine，VisionService 走真实 decide——钉的是「哪条档位走哪条支、图进不进请求」。
 */
class ScreenAskFlowTest {

    private val dataUrl = "data:image/jpeg;base64,AAAA"

    private fun settings(
        visionEnabled: Boolean = true,
        failCount: Int = 0,
        chatModel: Boolean = false,
        twoModel: Boolean = false,
        visionModel: String = "",
        localVision: Boolean = false,
    ): SettingsManager {
        val sm = mock<SettingsManager>()
        wheneverBlocking { sm.isScreenVisionEnabled() }.thenReturn(visionEnabled)
        wheneverBlocking { sm.getScreenVisionFailCount() }.thenReturn(failCount)
        wheneverBlocking { sm.isScreenVisionChatModel() }.thenReturn(chatModel)
        wheneverBlocking { sm.isScreenVisionTwoModel() }.thenReturn(twoModel)
        wheneverBlocking { sm.getScreenVisionModel() }.thenReturn(visionModel)
        wheneverBlocking { sm.isScreenLocalVisionEnabled() }.thenReturn(localVision)
        whenever(sm.getModel()).thenReturn("chat-model")
        wheneverBlocking { sm.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH) }.thenReturn("你是梅尔")
        wheneverBlocking { sm.getApiUrl() }.thenReturn("https://api.example.com/v1")
        wheneverBlocking { sm.getProtocol() }.thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        wheneverBlocking { sm.getReasoningEffort() }.thenReturn("")
        wheneverBlocking { sm.getTemperature() }.thenReturn(0.8)
        wheneverBlocking { sm.getMaxTokens() }.thenReturn(1024)
        wheneverBlocking { sm.incrementScreenVisionFailCount() }.thenReturn(1)
        return sm
    }

    private fun flow(
        sm: SettingsManager,
        engine: FakeHttpClientEngine,
        read: ScreenRead = ScreenRead.Ok("屏上文字"),
        visionRead: ScreenRead = ScreenRead.Vision(dataUrl, null),
    ): ScreenAskFlow {
        val controller = mock<ScreenRecognitionController>()
        wheneverBlocking { controller.readScreen() }.thenReturn(read)
        wheneverBlocking { controller.readScreenVision() }.thenReturn(visionRead)
        val chatService = ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" }, engine = engine,
                )
            },
            conversationManager = ConversationManager(),
            settingsManager = sm,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = { res, _ -> "«R$res»" },
        )
        val capability = VisionCapability(sm, mock<ProviderStore>(), { false })
        val failure = VisionFailure(sm)
        return ScreenAskFlow(
            controller = controller,
            chatService = chatService,
            // 阶段 5：两模型描述支在 readers/CloudTwoModelReader（原 ChatService.describeImage 迁入），
            // 进门面后由 flow 消费——装配形状与 AppContainer 一致。
            visionService = VisionService(
                capability = capability,
                router = VisionRouter(capability),
                failure = failure,
                cloudTwoModel = com.meapet.mobile.vision.readers.CloudTwoModelReader(
                    clientProvider = {
                        OpenAiCompatibleClient(
                            apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                            text = { res, _ -> "«R$res»" }, engine = engine,
                        )
                    },
                    settingsManager = sm,
                    failure = failure,
                    errorText = { res, _ -> "«R$res»" },
                    language = { com.meapet.mobile.i18n.AiLanguage.ZH },
                ),
            ),
        )
    }

    private fun ok(body: String) = HttpResponse(200, body.encodeToByteArray(), "application/json")
    private val assistantJson = """{"choices":[{"message":{"role":"assistant","content":"看到了"}}]}"""

    private fun userMsg() = ChatMessage(role = ChatRole.user, content = "看看屏幕")

    @Test
    fun `本地档_读文字发送_不带图`() = runTest {
        val engine = FakeHttpClientEngine { ok(assistantJson) }
        val outcome = flow(settings(visionEnabled = false), engine).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("本地支消息应含屏幕文字段：$body", body.contains("【屏幕文字"))
        assertFalse("本地支不该带图：$body", body.contains("image_url"))
        assertEquals(false, (outcome as ScreenAskOutcome.Replied).fellBackLocal)
    }

    @Test
    fun `单模型档_整屏图直发主模型`() = runTest {
        val engine = FakeHttpClientEngine { ok(assistantJson) }
        val outcome = flow(settings(chatModel = true), engine).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("应带整屏图：$body", body.contains("image_url") && body.contains(dataUrl))
        assertTrue("应带画面声明：$body", body.contains("【屏幕画面"))
        assertEquals(1, engine.requests.size)
    }

    @Test
    fun `两模型档_先识图模型描述再交主模型`() = runTest {
        val engine = FakeHttpClientEngine { req ->
            val body = (req.body as RequestBody.Json).content
            if (body.contains("vision-vl")) ok("""{"choices":[{"message":{"role":"assistant","content":"一个聊天界面"}}]}""")
            else ok(assistantJson)
        }
        val outcome = flow(
            settings(twoModel = true, visionModel = "vision-vl"), engine,
        ).askAndSend(userMsg(), "这是什么")
        assertTrue(outcome is ScreenAskOutcome.Replied)
        assertEquals("两模型支应有两次请求", 2, engine.requests.size)
        val describe = (engine.requests[0].body as RequestBody.Json).content
        assertTrue("第一次请求发识图模型且带图：$describe", describe.contains("vision-vl") && describe.contains("image_url"))
        val finalMsg = (engine.requests[1].body as RequestBody.Json).content
        assertTrue("第二次交主模型的应是描述文本：$finalMsg", finalMsg.contains("一个聊天界面") && finalMsg.contains("识图模型描述"))
        assertFalse("主请求不该再带图：$finalMsg", finalMsg.contains("image_url"))
    }

    @Test
    fun `取帧失败_落本地整套且不记失败账`() = runTest {
        val engine = FakeHttpClientEngine { ok(assistantJson) }
        val sm = settings(chatModel = true)
        val outcome = flow(sm, engine, visionRead = ScreenRead.CaptureFailed).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        assertTrue("取帧失败这一次应落本地", (outcome as ScreenAskOutcome.Replied).fellBackLocal)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("落本地后不该带图：$body", body.contains("image_url"))
    }

    @Test
    fun `单模型发送失败_这一次落本地重发`() = runTest {
        // 带图请求一律 500：管道按 DefaultRetryPolicy 重试耗尽后返回失败，
        // ScreenAskFlow 这一次落本地整套重发（不带图）。
        val engine = FakeHttpClientEngine { req ->
            val body = (req.body as RequestBody.Json).content
            if (body.contains("image_url")) HttpResponse(500, """{"error":"boom"}""".encodeToByteArray(), "application/json")
            else ok(assistantJson)
        }
        val outcome = flow(settings(chatModel = true), engine).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        assertTrue("云端失败这一次应落本地", (outcome as ScreenAskOutcome.Replied).fellBackLocal)
        val last = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("本地重发不带图：$last", last.contains("image_url"))
        assertTrue("带图请求失败应记识图失败账（ChatService 内）", engine.requests.count { (it.body as RequestBody.Json).content.contains("image_url") } >= 1)
    }

    @Test
    fun `熔断满_压过探测结论走本地`() = runTest {
        val engine = FakeHttpClientEngine { ok(assistantJson) }
        val outcome = flow(
            settings(chatModel = true, failCount = com.meapet.mobile.vision.VISION_MAX_FAILURES), engine,
        ).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        assertEquals(1, engine.requests.size)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("熔断后不该再试探云端：$body", body.contains("image_url"))
        assertTrue("消息应是本地整套：$body", body.contains("【屏幕文字"))
    }

    // 阶段 5 迁移钉（两模型支从 ChatService.describeImage 迁入 readers/CloudTwoModelReader）：
    // 真机清单里「端到端两次请求」这条已由上面那条钉住，这里钉的是同一条链上的记账语义——
    // 失败/空回复即记一次（与单模型支共用计数）、成功清零、reader 未装配不撞云端。

    @Test
    fun `两模型档_识图模型空回复_这一次落本地并记失败账`() = runTest {
        val engine = FakeHttpClientEngine { req ->
            val body = (req.body as RequestBody.Json).content
            // 识图模型回 200 但正文空：与网络失败同按「这次云端识图失败」处置
            if (body.contains("vision-vl")) ok("""{"choices":[{"message":{"role":"assistant","content":""}}]}""")
            else ok(assistantJson)
        }
        val sm = settings(twoModel = true, visionModel = "vision-vl")
        val outcome = flow(sm, engine).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        assertTrue("描述失败这一次应落本地整套", (outcome as ScreenAskOutcome.Replied).fellBackLocal)
        val last = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("落本地后不该带图：$last", last.contains("image_url"))
        org.mockito.kotlin.verifyBlocking(sm) { incrementScreenVisionFailCount() }
    }

    @Test
    fun `两模型档_描述成功_清零失败计数`() = runTest {
        val engine = FakeHttpClientEngine { req ->
            val body = (req.body as RequestBody.Json).content
            if (body.contains("vision-vl")) ok("""{"choices":[{"message":{"role":"assistant","content":"一个聊天界面"}}]}""")
            else ok(assistantJson)
        }
        val sm = settings(twoModel = true, visionModel = "vision-vl", failCount = 2)
        val outcome = flow(sm, engine).askAndSend(userMsg(), null)
        assertTrue(outcome is ScreenAskOutcome.Replied)
        assertEquals(false, (outcome as ScreenAskOutcome.Replied).fellBackLocal)
        // 清零归描述器（主模型那次请求不带图，不会自己 reset）
        org.mockito.kotlin.verifyBlocking(sm) { resetScreenVisionFailCount() }
    }

    @Test
    fun `两模型描述器未装配_落本地不撞云端`() = runTest {
        val engine = FakeHttpClientEngine { ok(assistantJson) }
        val sm = settings(twoModel = true, visionModel = "vision-vl")
        val controller = mock<ScreenRecognitionController>()
        wheneverBlocking { controller.readScreen() }.thenReturn(ScreenRead.Ok("屏上文字"))
        wheneverBlocking { controller.readScreenVision() }.thenReturn(ScreenRead.Vision(dataUrl, null))
        val capability = VisionCapability(sm, mock<ProviderStore>(), { false })
        val svc = VisionService(capability, VisionRouter(capability), VisionFailure(sm)) // 无 cloudTwoModel
        val outcome = ScreenAskFlow(
            controller = controller,
            chatService = ChatService(
                clientProvider = {
                    OpenAiCompatibleClient(
                        apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                        text = { res, _ -> "«R$res»" }, engine = engine,
                    )
                },
                conversationManager = ConversationManager(),
                settingsManager = sm,
                postProcessScope = CoroutineScope(Dispatchers.Unconfined),
                errorText = { res, _ -> "«R$res»" },
            ),
            visionService = svc,
        ).askAndSend(userMsg(), null)
        assertTrue("缺描述器应落本地而非撞空", outcome is ScreenAskOutcome.Replied)
        assertEquals(1, engine.requests.size)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("消息应是本地整套：$body", body.contains("【屏幕文字"))
    }
}
