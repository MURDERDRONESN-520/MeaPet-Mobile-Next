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
 * 附件图「由谁看」的分流契约（unified-vision-module 阶段 4 + attachment-local-view-choice）：
 * - 未指定本机看（本地识图开关关）且目录放行 → 照旧 image_url 直发，旧行为不回归；
 * - 指定本机看（开关开 + VLM 就绪）→ 压过目录放行，请求里不出现 image_url，
 *   附件换成本机读的 OCR 文字 + VLM 描述两节（人裁 2026-12-20②「OCR 和 VLM 一起」）；
 * - 某条腿缺席（OCR 未导入）→ 只投另一腿，不谎称读过；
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

    private fun settings(localEnabled: Boolean = true): SettingsManager {
        val sm = mock<SettingsManager>()
        whenever(sm.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(sm.getModel()).thenReturn("chat-model")
        whenever(sm.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(sm.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(sm.getReasoningEffort()).thenReturn("")
        whenever(sm.getTemperature()).thenReturn(0.8)
        whenever(sm.getMaxTokens()).thenReturn(1024)
        wheneverBlocking { sm.isScreenLocalVisionEnabled() }.thenReturn(localEnabled)
        return sm
    }

    private fun visionService(catalogAccepts: Boolean, localEnabled: Boolean = true): VisionService {
        val ps = mock<ProviderStore>()
        whenever(ps.supportsImageInput("chat-model")).thenReturn(catalogAccepts)
        val capability = VisionCapability(settings(localEnabled), ps, vlmReadyProvider = { true })
        return VisionService(capability, VisionRouter(capability), VisionFailure(mock()))
    }

    private fun service(
        store: AttachmentStore,
        engine: FakeHttpClientEngine,
        vision: VisionService?,
        describer: LocalImageDescriber?,
        localEnabled: Boolean = true,
        textReader: com.meapet.mobile.vision.LocalTextReader? = null,
    ): ChatService = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test", baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" }, engine = engine,
            )
        },
        conversationManager = ConversationManager(),
        settingsManager = settings(localEnabled),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = { res, _ -> "«R$res»" },
        attachmentStore = store,
        visionService = vision,
        localImageDescriber = describer,
        localTextReader = textReader,
    )

    private fun okResponse() = HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"看到了"}}]}""".encodeToByteArray(),
        contentType = "application/json",
    )

    private fun imageUrlsIn(body: String) = body.contains("image_url")

    // 未指定本机看（本地识图开关关）时，目录放行的附件照旧直发——旧行为不回归。
    // （旧契约「当前模型可看即直发」随人裁 2026-12-20「本地指定在前」换掉：开关开着就不再直发。）
    @Test
    fun `未指定本机看_目录放行照旧image_url直发`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(
            storeWithFiles("att-1.jpg"), engine,
            visionService(catalogAccepts = true, localEnabled = false), null,
            localEnabled = false,
        )
        val result = svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        assertTrue(result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("未指定 + 目录放行应带图：$body", imageUrlsIn(body))
    }

    // 指定本机看（开关开 + VLM 就绪）压过目录放行：即便当前模型可看，也不塞 image_url，换本机看。
    @Test
    fun `指定本机看压过目录放行_不带image_url`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(
            storeWithFiles("att-1.jpg"), engine,
            visionService(catalogAccepts = true, localEnabled = true), // 目录放行 + 指定本机看
            LocalImageDescriber { _ -> "一张猫咪照片" },
        )
        val result = svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        assertTrue(result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("指定了本机看就不该塞图给云端：$body", imageUrlsIn(body))
        assertTrue("应投本机看图结果：$body", body.contains("一张猫咪照片"))
    }

    // 两腿一起投（人裁 2026-12-20②「需要 OCR 和 VLM 一起」）：合并注含读字节 + 看图节。
    @Test
    fun `本机看投OCR加VLM两节`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(
            storeWithFiles("att-1.jpg"), engine,
            visionService(catalogAccepts = false, localEnabled = true),
            LocalImageDescriber { _ -> "一张猫咪照片" },
            textReader = com.meapet.mobile.vision.LocalTextReader { _ -> "菜单\n确认取消" },
        )
        val result = svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        assertTrue(result.isSuccess)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertFalse("LOCAL 档不该塞图：$body", imageUrlsIn(body))
        assertTrue("应含本机读字节：$body", body.contains("本机读字") && body.contains("确认取消"))
        assertTrue("应含本机看图节：$body", body.contains("本机看图结果") && body.contains("一张猫咪照片"))
    }

    // OCR 引擎缺席（未导入）= 只投 VLM 腿，不谎称读过字（降级口径）。
    @Test
    fun `OCR缺席只投VLM腿`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val svc = service(
            storeWithFiles("att-1.jpg"), engine,
            visionService(catalogAccepts = false, localEnabled = true),
            LocalImageDescriber { _ -> "一张猫咪照片" },
            textReader = null, // OCR 腿缺席
        )
        svc.sendMessage(
            ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")),
        )
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("仍投看图腿：$body", body.contains("一张猫咪照片"))
        assertFalse("不该谎称读过字：$body", body.contains("本机读字"))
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

    // memo 按腿分开：OCR 成功腿不重跑，VLM 失败腿（可能是瞬时）下一轮再试补上看图节。
    @Test
    fun `memo分腿_OCR成功不重跑_VLM失败腿下轮重试`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val ocrCalls = AtomicInteger(0)
        val vlmCalls = AtomicInteger(0)
        val store = storeWithFiles("att-1.jpg")
        val svc = ChatService(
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
            visionService = visionService(catalogAccepts = false),
            localImageDescriber = LocalImageDescriber { _ ->
                if (vlmCalls.incrementAndGet() == 1) null else "第二轮回补上的看图"
            },
            localTextReader = com.meapet.mobile.vision.LocalTextReader { _ ->
                ocrCalls.incrementAndGet(); "稳定的读字"
            },
        )
        // 第一轮：VLM 腿失败 → 只投读字节
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "看这张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")))
        val body1 = (engine.requests.first().body as RequestBody.Json).content
        assertTrue("第一轮投读字节：$body1", body1.contains("稳定的读字"))
        assertFalse("第一轮 VLM 失败不该谎称看过：$body1", body1.contains("本机看图结果"))
        // 第二轮：OCR 腿 memo 住不重跑，VLM 腿重试成功 → 两节齐
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "再说下那张"))
        val body2 = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("第二轮两节齐：$body2", body2.contains("本机读字") && body2.contains("第二轮回补上的看图"))
        assertEquals("OCR 腿只该跑一次（memo 住）", 1, ocrCalls.get())
        assertEquals("VLM 腿失败后下一轮重试", 2, vlmCalls.get())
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
