package com.meapet.mobile.chat

import com.meapet.mobile.R
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.nio.file.Files

/**
 * `/compact` 的压缩语义（用户 2026-11-05 裁：LLM 摘要替换历史 + 留一份可回退副本）。
 *
 * 钉四件事，每一件都是"另一种实现看起来也对"的地方：
 * 1. 摘要必须落在**会被发送的角色**上——存成 system 消息会被组装请求时过滤掉，
 *    等于压了个寂寞，界面还显示着摘要，看起来完全成功；
 * 2. 最近几轮原样保留——全压成一条摘要会让模型丢掉正在延续的语气与指代；
 * 3. 副本真的落盘，且走的是与正式历史同一条写路（常驻加密开着时不能漏明文）；
 * 4. 模型没返回摘要时**什么都不动**——压缩是省 token 的手段，不是拿用户记录去赌。
 */
class ContextCompactTest {

    private fun settings(): SettingsManager = mock<SettingsManager>().also {
        whenever(it.getModel()).thenReturn("gpt-4o-mini")
    }

    /** 桩解析器（JVM 测试无 Context）：只回资源 id——失败文案的分支对错由 id 钉，正文字样归资源值看管。 */
    private fun stubErrorText(res: Int, arg: Any?): String = "«R$res»:$arg"

    private fun service(cm: ConversationManager, reply: String) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test",
                baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" },
                engine = com.meapet.mobile.client.test.FakeHttpClientEngine {
                    HttpResponse(
                        statusCode = 200,
                        body = """{"choices":[{"message":{"role":"assistant","content":"$reply"}}]}"""
                            .encodeToByteArray(),
                        contentType = "application/json"
                    )
                }
            )
        },
        conversationManager = cm,
        memoryManager = null,
        settingsManager = settings(),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = ::stubErrorText
    )

    private fun history(n: Int): List<ChatMessage> = buildList {
        repeat(n) { i ->
            add(
                ChatMessage(
                    role = if (i % 2 == 0) ChatRole.user else ChatRole.assistant,
                    content = "第 $i 句"
                )
            )
        }
    }

    @Test
    fun `短对话不压缩，历史原样`() = runTest {
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(4))

        val result = service(cm, "摘要").compactContext()

        assertTrue("短对话应当拒绝压缩", result.isFailure)
        assertTrue(
            "拒绝的理由要走'还短'那条分支（资源 id 钉分支），不能报成模型错误: " + result.exceptionOrNull()?.message,
            result.exceptionOrNull()!!.message!!.contains(R.string.chat_error_compact_too_short.toString())
        )
        assertEquals(4, cm.size)
    }

    @Test
    fun `压缩后是一条可发送角色的摘要加最近几轮`() = runTest {
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(12))

        val outcome = service(cm, "用户在聊测试，约定了 X").compactContext().getOrThrow()

        val after = cm.getMessages()
        assertEquals("摘要 + 最近 6 条", 7, after.size)
        val summary = after.first()
        assertEquals("摘要挂在 assistant 上——system 角色不会被发给模型", ChatRole.assistant, summary.role)
        assertTrue("摘要要有可辨认的抬头: " + summary.content, summary.content.startsWith("【前情摘要】"))
        assertTrue(
            "摘要必须带 summary 标记——UI 靠它走自己的居中圆角气泡，而不是套一层助手气泡冒充模型在说话",
            summary.summary
        )
        assertTrue("模型给的正文要在里面", summary.content.contains("约定了 X"))
        assertEquals("最近一条原样留着", "第 11 句", after.last().content)
        assertEquals(12 - 6, outcome.replacedCount)
        assertEquals(6, outcome.keptCount)
    }

    @Test
    fun `被替换掉的原文落成可回退副本`() = runTest {
        val dir = Files.createTempDirectory("compact").toFile()
        val store = ConversationStore(dir, CoroutineScope(Dispatchers.Unconfined))
        val cm = ConversationManager(contextBudget = 50, store = store)
        cm.addMessages(history(12))

        val outcome = service(cm, "摘要正文").compactContext().getOrThrow()

        assertNotNull("必须报出副本文件名，否则用户不知道去哪找原文", outcome.copyFile)
        val copy = File(dir, outcome.copyFile!!)
        assertTrue("副本要真在盘上: ${copy.absolutePath}", copy.isFile)

        // 当前历史走的是 persistAsync（合并异步写），测试里按既有口径同步落一次再读回，
        // 否则量到的是"写没写完"的时序，不是压缩的形状
        store.persist(cm.getMessages(), 0)
        val restored = store.load()
        val copyText = runCatching { String(copy.readBytes()) }.getOrDefault("")
        assertTrue("副本里该有被压掉的第 0 句: $copyText", copyText.contains("第 0 句"))
        assertFalse("副本里不该混入保留下来的最近几条: $copyText", copyText.contains("第 11 句"))
        assertEquals("当前历史仍是压缩后的形状", 7, restored.size)
    }

    @Test
    fun `模型没返回摘要时历史一个字都不动`() = runTest {
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(12))
        val before = cm.getMessages().map { it.id }

        val result = service(cm, "").compactContext()

        assertTrue("空摘要应判失败", result.isFailure)
        assertEquals("历史必须原样", before, cm.getMessages().map { it.id })
    }

    @Test
    fun `没配模型名时直接拒绝，不发请求`() = runTest {
        val blank = mock<SettingsManager>().also { whenever(it.getModel()).thenReturn("") }
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(12))
        val svc = ChatService(
            clientProvider = {
                throw AssertionError("没配模型名不该走到发请求")
            },
            conversationManager = cm,
            memoryManager = null,
            settingsManager = blank,
            postProcessScope = CoroutineScope(Dispatchers.Unconfined),
            errorText = ::stubErrorText
        )

        val result = svc.compactContext()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains(R.string.chat_error_compact_no_model.toString()))
    }


    // ── 提示词随 AI 语种（i18n L4-D，#176）────────────────────────

    /** 带语种出口的服务桩；fake 引擎抛出供断言请求体。 */
    private fun engineIn(reply: String) = com.meapet.mobile.client.test.FakeHttpClientEngine {
        HttpResponse(
            statusCode = 200,
            body = """{"choices":[{"message":{"role":"assistant","content":"$reply"}}]}""".encodeToByteArray(),
            contentType = "application/json"
        )
    }

    private fun serviceIn(
        cm: ConversationManager,
        engine: com.meapet.mobile.client.test.FakeHttpClientEngine,
        lang: com.meapet.mobile.i18n.AiLanguage
    ) = ChatService(
        clientProvider = {
            OpenAiCompatibleClient(
                apiKey = "sk-test",
                baseUrl = "https://api.example.com/v1",
                text = { res, _ -> "«R$res»" },
                engine = engine
            )
        },
        conversationManager = cm,
        memoryManager = null,
        settingsManager = settings(),
        postProcessScope = CoroutineScope(Dispatchers.Unconfined),
        errorText = ::stubErrorText,
        language = { lang }
    )

    private fun requestBody(engine: com.meapet.mobile.client.test.FakeHttpClientEngine): String =
        (engine.requests.last().body as com.meapet.mobile.client.RequestBody.Json).content

    @Test
    fun `英文压缩请求用英文指令和英文说话人标签`() = runTest {
        val engine = engineIn("user prefers tests")
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(12))

        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.EN).compactContext().getOrThrow()

        val body = requestBody(engine)
        assertTrue("指令应英文: $body", body.contains("previous recap"))
        assertFalse("不该混入中文指令: $body", body.contains("请把下面这段对话压缩"))
        assertTrue("说话人标签应英文: $body", body.contains("User: 第 0 句"))
        assertTrue("材料围栏三语同形: $body", body.contains("---\\n"))
    }

    @Test
    fun `日文压缩请求用日文指令和日文说话人标签`() = runTest {
        val engine = engineIn("要約済み")
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(12))

        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.JA).compactContext().getOrThrow()

        val body = requestBody(engine)
        assertTrue("指令应日文: $body", body.contains("前情あらすじ"))
        assertFalse("不该混入中文指令: $body", body.contains("请把下面这段对话压缩"))
        assertTrue("说话人标签应日文: $body", body.contains("ユーザー: 第 0 句"))
    }

    @Test
    fun `摘要抬头随语种写入且跨语言可剥离`() = runTest {
        // EN 会话写 EN 抬头；stripSummaryPrefix 对任一语言抬头都能剥——
        // 历史里持久化的是写入当时的抬头，跨语言切换后旧摘要仍要能正确展示
        val engine = engineIn("recap text")
        val cm = ConversationManager(contextBudget = 50)
        cm.addMessages(history(12))
        serviceIn(cm, engine, com.meapet.mobile.i18n.AiLanguage.EN).compactContext().getOrThrow()

        val summary = cm.getMessages().first()
        assertTrue("EN 摘要抬头: " + summary.content, summary.content.startsWith("[Previous recap]\n"))
        assertFalse("摘要不是用户消息", summary.isUser)
        assertEquals("recap text", ChatService.stripSummaryPrefix(summary.content))

        // 旧语言抬头同样可剥，非摘要文本原样返回
        assertEquals("正文", ChatService.stripSummaryPrefix("【前情摘要】\n正文"))
        assertEquals("本文", ChatService.stripSummaryPrefix("【前情あらすじ】\n本文"))
        assertEquals("普通文本原样", ChatService.stripSummaryPrefix("普通文本原样"))
    }
}
