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
import com.meapet.mobile.settings.SettingsManager
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * attachment-input 的链路反证（可 JVM 化的那几条，逐条钉提案反证表）：
 * - 多轮追问能回看图（历史回放重建多 part）；
 * - 附件文件缺失降级 `[附件缺失:…]` 占位、请求照常发；
 * - 投影合并：一轮只出一条 user（防 strict alternation）；
 * - 重试重发整批含附件、文件不被误删；
 * - recall 级联删文件 / 删文本消息不动附件；
 * - TokenEstimate 带图消息计图。
 */
class ChatServiceAttachmentTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    /** 附件落盘目录 = 被测 store 的目录：先造文件，再让 store 认（绕开 content URI，JVM 无 ContentResolver）。 */
    private fun storeWithFiles(vararg names: String): AttachmentStore {
        val ctx = mock<Context>()
        whenever(ctx.filesDir).thenReturn(tmp.root)
        val store = AttachmentStore(ctx)
        names.forEach { File(store.prepareImportDir(), it).writeBytes(JPEG_BYTES) }
        return store
    }

    private val JPEG_BYTES = byteArrayOf(1, 2, 3, 4)
    private val JPEG_B64 = java.util.Base64.getEncoder().encodeToString(JPEG_BYTES) // "AQIDBA=="

    private fun imageRef(id: String, name: String) =
        AttachmentRef(id = id, kind = AttachmentKind.IMAGE, fileName = name, mimeType = "image/jpeg")

    private fun settings(): SettingsManager {
        val sm = mock<SettingsManager>()
        whenever(sm.getSystemPrompt(com.meapet.mobile.i18n.AiLanguage.ZH)).thenReturn("你是梅尔")
        whenever(sm.getModel()).thenReturn("gpt-4o-mini")
        whenever(sm.getApiUrl()).thenReturn("https://api.example.com/v1")
        whenever(sm.getProtocol()).thenReturn(com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS)
        whenever(sm.getReasoningEffort()).thenReturn("")
        whenever(sm.getTemperature()).thenReturn(0.8)
        whenever(sm.getMaxTokens()).thenReturn(1024)
        return sm
    }

    private fun service(
        cm: ConversationManager,
        engine: FakeHttpClientEngine,
        store: AttachmentStore?,
    ) = ChatService(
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
    )

    private fun okResponse() = HttpResponse(
        statusCode = 200,
        body = """{"choices":[{"message":{"role":"assistant","content":"看到了"}}]}""".encodeToByteArray(),
        contentType = "application/json",
    )

    private fun errorResponse() = HttpResponse(
        statusCode = 500,
        body = """{"error":{"message":"boom"}}""".encodeToByteArray(),
        contentType = "application/json",
    )

    /** 请求体 → messages 数组。 */
    private fun messagesOf(body: String): List<JsonObject> =
        json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray.toList().map { it.jsonObject }

    private fun roleOf(msg: JsonObject): String = msg.getValue("role").jsonPrimitive.content

    private fun assertNoConsecutiveUsers(messages: List<JsonObject>) {
        messages.windowed(2).forEach { (a, b) ->
            assertFalse("连续两条 user 会触发 strict alternation：${messages.map(::roleOf)}",
                roleOf(a) == "user" && roleOf(b) == "user")
        }
    }

    /** content 数组里的 image_url part 数。 */
    private fun imagePartCount(messages: List<JsonObject>): Int = messages.sumOf { msg ->
        (msg["content"] as? JsonArray)?.count {
            it.jsonObject.getValue("type").jsonPrimitive.content == "image_url"
        } ?: 0
    }

    @Test
    fun `一轮文本加两附件投影成单条多part的user消息`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val store = storeWithFiles("att-1.jpg", "att-2.jpg")
        val svc = service(ConversationManager(), engine, store)

        val user = ChatMessage(role = ChatRole.user, content = "看这两张图")
        val result = svc.sendMessage(
            user,
            attachments = listOf(imageRef("att-1", "a.jpg"), imageRef("att-2", "b.jpg")),
        )
        assertTrue(result.isSuccess)

        val messages = messagesOf((engine.requests.last().body as RequestBody.Json).content)
        val users = messages.filter { roleOf(it) == "user" }
        assertEquals("一轮只许出一条 user：${messages.map(::roleOf)}", 1, users.size)
        assertEquals("两个附件应是两个 image_url part", 2, imagePartCount(messages))
        val textPart = (users.first()["content"] as JsonArray)
            .first { it.jsonObject.getValue("type").jsonPrimitive.content == "text" }
            .jsonObject.getValue("text").jsonPrimitive.content
        assertTrue("本轮文本应保留", textPart.contains("看这两张图"))
        assertNoConsecutiveUsers(messages)
    }

    @Test
    fun `下一轮追问时历史里的图被回放重建`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val store = storeWithFiles("att-1.jpg")
        val cm = ConversationManager()
        val svc = service(cm, engine, store)

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第一张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")))
        val second = svc.sendMessage(ChatMessage(role = ChatRole.user, content = "再看下那张图"))
        assertTrue(second.isSuccess)

        val messages = messagesOf((engine.requests.last().body as RequestBody.Json).content)
        assertEquals("回放应把上一轮的图再带出去", 1, imagePartCount(messages))
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("回放读的是落盘字节", body.contains(JPEG_B64))
        assertNoConsecutiveUsers(messages)
    }

    @Test
    fun `文本附件正文拼进内容并截断注明`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val store = storeWithFiles()
        File(store.prepareImportDir(), "att-2.txt").writeText("附件正文内容")
        val svc = service(ConversationManager(), engine, store)

        val ref = AttachmentRef(id = "att-2", kind = AttachmentKind.TEXT_DOC,
            fileName = "note.txt", mimeType = "text/plain", truncated = true)
        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "读这个文件"), attachments = listOf(ref))

        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue(body.contains("【附件 note.txt】"))
        assertTrue(body.contains("附件正文内容"))
        assertTrue("截断必须向模型注明", body.contains("正文超长已截断"))
    }

    @Test
    fun `附件文件缺失降级占位文本请求照常发`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val store = storeWithFiles("att-1.jpg")
        val cm = ConversationManager()
        val svc = service(cm, engine, store)

        svc.sendMessage(ChatMessage(role = ChatRole.user, content = "第一张图"),
            attachments = listOf(imageRef("att-1", "a.jpg")))
        File(tmp.root, AttachmentStore.CHAT_ATTACHMENTS_DIR).resolve("att-1.jpg").delete()

        val second = svc.sendMessage(ChatMessage(role = ChatRole.user, content = "再说下图"))
        assertTrue("文件缺失不该让发送失败", second.isSuccess)
        assertEquals("缺图的轮照常请求（降级不是拒发）", 2, engine.requests.size)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("应得到占位文本", body.contains("[附件缺失: a.jpg]"))
        assertEquals("文件没了就不该再有 image_url part", 0, imagePartCount(messagesOf(body)))
    }

    @Test
    fun `重试重发整批含附件且文件未被误删`() = runTest {
        val engine = FakeHttpClientEngine { errorResponse() }
        val store = storeWithFiles("att-1.jpg")
        val cm = ConversationManager()
        val svc = service(cm, engine, store)

        val user = ChatMessage(role = ChatRole.user, content = "看这张图")
        val first = svc.sendMessage(user, attachments = listOf(imageRef("att-1", "a.jpg")))
        assertTrue(first.isFailure)

        val requestsBeforeRetry = engine.requests.size
        val retry = svc.retryMessage(user)
        assertTrue(retry.isFailure) // 端点仍坏，但**请求必须带着整批再来一次**
        // 请求管道对 5XX 有 step 内重试，次数不归本案管；只钉「重试这一次确实发生了」
        assertTrue("重试后请求数必须增加", engine.requests.size > requestsBeforeRetry)
        val body = (engine.requests.last().body as RequestBody.Json).content
        assertTrue("重试必须把图再发一遍", body.contains(JPEG_B64))
        assertTrue("重试必须把本轮文本再发一遍", body.contains("看这张图"))
        assertNoConsecutiveUsers(messagesOf(body))
        assertTrue("重试不级联删文件（图还要用）", store.exists(imageRef("att-1", "a.jpg")))
    }

    @Test
    fun `删附件消息级联删文件_删文本消息不动附件`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val store = storeWithFiles("att-1.jpg")
        val cm = ConversationManager()
        val svc = service(cm, engine, store)

        val user = ChatMessage(role = ChatRole.user, content = "看这张图")
        svc.sendMessage(user, attachments = listOf(imageRef("att-1", "a.jpg")))

        // 只删文本消息：同轮附件消息与文件都该活着（DSH 解耦）
        svc.recall(setOf(user.id))
        assertTrue("删文本不该动附件", store.exists(imageRef("att-1", "a.jpg")))
        assertNotNull(cm.getMessages().firstOrNull { it.attachment != null })

        // 删附件消息：文件级联删，不留孤儿
        assertEquals(1, svc.recall(setOf("att-1")))
        assertFalse("级联删必须落地", store.exists(imageRef("att-1", "a.jpg")))
        assertNull(cm.getMessages().firstOrNull { it.attachment != null })
    }

    @Test
    fun `文本已被删的轮里附件代表本轮发一条不破alternation`() = runTest {
        val engine = FakeHttpClientEngine { okResponse() }
        val store = storeWithFiles("att-1.jpg")
        val cm = ConversationManager()
        val svc = service(cm, engine, store)

        val user = ChatMessage(role = ChatRole.user, content = "看这张图")
        svc.sendMessage(user, attachments = listOf(imageRef("att-1", "a.jpg")))
        svc.recall(setOf(user.id)) // 宿主文本没了，附件消息还在

        val second = svc.sendMessage(ChatMessage(role = ChatRole.user, content = "这图里是什么"))
        assertTrue(second.isSuccess)
        val messages = messagesOf((engine.requests.last().body as RequestBody.Json).content)
        assertNoConsecutiveUsers(messages)
        assertEquals("附件代表其宿主轮发一条（仍带图）", 1, imagePartCount(messages))
    }

    @Test
    fun `带图消息在用量估算里如实变重`() {
        val plain = ChatMessage(role = ChatRole.user, content = "一句话")
        val withImage = plain.copy(attachment = imageRef("att-1", "a.jpg"))
        val withDoc = plain.copy(attachment = AttachmentRef(
            id = "att-2", kind = AttachmentKind.TEXT_DOC, fileName = "n.txt", mimeType = "text/plain"))
        assertTrue("带图必须计入预算",
            TokenEstimate.tokens(withImage) - TokenEstimate.tokens(plain) >= TokenEstimate.IMAGE_TOKEN_ESTIMATE)
        // 文本附件的正文本就是 content 的账（落盘正文进请求时才拼），不另计图片
        assertEquals(TokenEstimate.tokens(withDoc), TokenEstimate.tokens(plain))
    }
}
