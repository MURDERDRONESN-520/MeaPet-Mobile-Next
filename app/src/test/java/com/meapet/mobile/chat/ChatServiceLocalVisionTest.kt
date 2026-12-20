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

package com.meapet.mobile.chat

import android.content.Context
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.RequestBody
import com.meapet.mobile.client.test.FakeHttpClientEngine
import com.meapet.mobile.settings.ProviderStore
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.vision.LocalImageDescriber
import com.meapet.mobile.vision.VisionCapability
import com.meapet.mobile.vision.VisionFailure
import com.meapet.mobile.vision.VisionRouter
import com.meapet.mobile.vision.VisionService
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 附件图「由谁看」的分流契约（unified-vision-module 阶段 4）：
 * - 当前模型可看（decide 非 LOCAL）→ 照旧 image_url 直发，旧行为不回归；
 * - 本机看（decide=LOCAL）→ 请求里不出现 image_url，附件换成本机描述文本；
 * - 本机看的结果按附件 id 记忆——历史回放不逐轮重跑推理。
 */
class ChatServiceLocalVisionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val JPEG_BYTES = byteArrayOf(1, 2, 3, 4)

    private fun storeWithFiles(vararg names: String): AttachmentStore {
        val ctx = mock<Context>()
        whenever(ctx.filesDir).thenReturn(tmp.root)
        val store = AttachmentStore(ctx)
        names.forEach { File(store.prepareImportDir(), it).writeBytes(JPEG_BYTES) }
        return store
    }

    private fun imageRef(id: String, name: String) =
        AttachmentRef(id = id, kind = AttachmentKind.IMAGE, fileName = name, mimeType = "image/jpeg")

    private fun settings(): SettingsManager {
        val sm = mock<SettingsManager>()
        whenever(sm.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(sm.getModel()).thenReturn("chat-model")
        whenever(sm.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(sm.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(sm.getReasoningEffort()).thenReturn("")
        whenever(sm.getTemperature()).thenReturn(0.8)
        whenever(sm.getMaxTokens()).thenReturn(1024)
        wheneverBlocking { sm.isScreenLocalVisionEnabled() }.thenReturn(true)
        return sm
    }

    private fun visionService(catalogAccepts: Boolean): VisionService {
        val ps = mock<ProviderStore>()
        whenever(ps.supportsImageInput("chat-model")).thenReturn(catalogAccepts)
        val capability = VisionCapability(settings(), ps, vlmReadyProvider = { true })
        return VisionService(capability, VisionRouter(capability), VisionFailure(mock()))
    }

    private fun service(
        store: AttachmentStore,
        engine: FakeHttpClientEngine,
        vision: VisionService?,
        describer: LocalImageDescriber?,
    ): ChatService = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine,
            )
        },
        conversationManager = ConversationManager(),
        settingsManager = settings(),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
        attachmentStore = store,
        visionService = vision,
        localImageDescriber = describer,
    )

    private fun okResponse() = HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"看到了"}}]}""".encodeToByteArray(),
        contentType = "application/json",
    )

    private fun imageUrlsIn(body: String) = body.contains("image_url")

    @Test
    fun `当前模型可看_附件照旧image_url直发`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(storeWithFiles("att-1.jpg"), engine, visionService(catalogAccepts = true), null)
        val result = svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        assertTrue(result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("非 LOCAL 档应带图：$body", imageUrlsIn(body))
    }

    @Test
    fun `本机看_请求不带image_url且附件换成本机描述`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val described = AtomicInteger(0)
        val svc = service(
            storeWithFiles("att-1.jpg"), engine,
            visionService(catalogAccepts = false), // 当前模型不吃图 + 本地识图开 + VLM 就绪 → LOCAL
            LocalImageDescriber { _ -> described.incrementAndGet(); "一张猫咪照片" },
        )
        val result = svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        assertTrue(result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("LOCAL 档不该把图塞给当前模型：$body", imageUrlsIn(body))
        assertTrue("应拼本机看图结果：$body", body.contains("一张猫咪照片"))
        assertTrue("应注明仅作内容：$body", body.contains("仅作内容"))
    }

    @Test
    fun `本机看结果按附件记忆_历史回放不逐轮重推理`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val calls = AtomicInteger(0)
        val store = storeWithFiles("att-1.jpg")
        val cm = ConversationManager()
        val svc = ChatService(
            clientProvider = {
                OpenAiCompatibleClient(
                    apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                    text = { res, _ -> "«R$res»" }, engine = engine,
                )
            },
            conversationManager = cm,
            settingsManager = settings(),
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = { res, _ -> "«R$res»" },
            attachmentStore = store,
            visionService = visionService(catalogAccepts = false),
            localImageDescriber = LocalImageDescriber { _ -> calls.incrementAndGet(); "同一张猫图" },
        )
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第一张"),
            attachments = listOf(imageRef("att-1", "a.jpg")))
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "再说下那张"))
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第三问"))

        assertEquals("同一张图只该推理一次", 1, calls.get())
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("回放轮仍带记忆里的描述：$body", body.contains("同一张猫图"))
    }

    @Test
    fun `本机看失败_如实说明没看懂`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(
            storeWithFiles("att-1.jpg"), engine,
            visionService(catalogAccepts = false),
            LocalImageDescriber { _ -> null }, // 本机看不了
        )
        val result = svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        assertTrue(result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("必须明说没看懂：$body", body.contains("没能看懂这张图"))
        assertFalse("看不懂的也不该塞原图：$body", imageUrlsIn(body))
    }

    @Test
    fun `旧调用方_visionService缺席保持直发`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(storeWithFiles("att-1.jpg"), engine, vision = null, describer = null)
        svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("不注入模块时行为与引进前一致：$body", imageUrlsIn(body))
    }
}
