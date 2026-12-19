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

import com.meapet.mobile.R
import com.meapet.mobile.client.HttpResponse
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.test.FakeHttpClientEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 探测**结论**的形状（error-passthrough A5，人 2026-12-18 裁）：
 * 「这次请求坏了」不得塌成 Unsupported 那种能力结论——只有 200 且模型真答了（答错数字）
 * 才是 Unsupported；空正文 / 只出思考 / 结构异常一律 Failed。
 *
 * 旧写法 `chatCompletionContent(...).orEmpty()` 让 `isCorrect("")` 为假 ⇒ Unsupported，
 * 一次超时截断就给模型扣上「不支持视觉」，设置页据此自动不勾选云端识图。
 *
 * Robolectric：测试图用 Canvas 现场绘制（VisionProbe 的设计本身），纯 JVM 桩下 Bitmap 是 null。
 * `application = Application::class` 避开 MeaPetApplication.warmUp 抢共享 DB（既有四例同款处置）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class VisionProbeOutcomeTest {

    private fun stubText(res: Int, args: Array<out Any?>): String = "«R$res»:${args.joinToString()}"

    private fun client(body: String, status: Int = 200) = OpenAiCompatibleClient(
        apiKey = "sk-test",
        baseUrl = "https://api.example.com/v1",
        text = ::stubText,
        engine = FakeHttpClientEngine { HttpResponse(status, body.encodeToByteArray(), "application/json") },
    )

    @Test
    fun `空正文判Failed不是Unsupported`() = runTest {
        val outcome = VisionProbe.probe(client("""{"choices":[{"message":{"content":""}}]}"""), "m", ::stubText)
        assertTrue("空正文是请求坏了，不是能力结论: $outcome", outcome is VisionProbeOutcome.Failed)
        assertTrue(
            "判语走空正文类别: " + (outcome as VisionProbeOutcome.Failed).message,
            outcome.message.contains(R.string.api_error_no_content.toString()),
        )
    }

    @Test
    fun `只出思考判Failed带思考判语`() = runTest {
        val outcome = VisionProbe.probe(
            client("""{"choices":[{"message":{"content":"","reasoning_content":"想了但没写完"}}]}"""),
            "m", ::stubText,
        )
        assertTrue("思考被截断是上下文/上限问题: $outcome", outcome is VisionProbeOutcome.Failed)
        assertTrue(
            (outcome as VisionProbeOutcome.Failed).message.contains(R.string.api_error_reasoning_only.toString()),
        )
    }

    @Test
    fun `答错数字才是Unsupported`() = runTest {
        val outcome = VisionProbe.probe(client("""{"choices":[{"message":{"content":"图里是 3"}}]}"""), "m", ::stubText)
        assertTrue("模型真答了但答错——这才是能力结论: $outcome", outcome is VisionProbeOutcome.Unsupported)
    }

    @Test
    fun `撞上限的半截正文判Failed不判Unsupported`() = runTest {
        // DSH fail-closed：finish_reason=length 的半截正文是「这次请求坏了」，不是能力结论——
        // 拿它判 Unsupported 等于给模型扣上「不识图」，而它可能只是 256 预算被思考吃光
        val outcome = VisionProbe.probe(
            client("""{"choices":[{"message":{"content":"图中的数字是","reasoning_content":"看了一下"},"finish_reason":"length"}]}"""),
            "m", ::stubText,
        )
        assertTrue("截断请求不能出能力结论: $outcome", outcome is VisionProbeOutcome.Failed)
        assertTrue(
            (outcome as VisionProbeOutcome.Failed).message.contains(R.string.api_error_max_tokens.toString()),
        )
    }

    @Test
    fun `网关给出原文时拼进Failed`() = runTest {
        val outcome = VisionProbe.probe(
            client("""{"choices":[{"message":{"content":""}}],"error":{"message":"image not supported here"}}"""),
            "m", ::stubText,
        )
        assertTrue(outcome is VisionProbeOutcome.Failed)
        assertTrue("实际=${(outcome as VisionProbeOutcome.Failed).message}", outcome.message.contains("image not supported here"))
    }

    @Test
    fun `4xx 拒格式仍是Unsupported`() = runTest {
        // 端点明确拒绝多模态输入（400/415/422）——这条本来就是能力结论，不动
        val outcome = VisionProbe.probe(
            client("""{"error":{"message":"image_url not supported"}}""", status = 415),
            "m", ::stubText,
        )
        assertTrue(outcome is VisionProbeOutcome.Unsupported)
        // 网关原文带进结论（ApiException.message 已是「判语 + 原文」，桩把它解成一串）
        assertTrue("实际=${(outcome as VisionProbeOutcome.Unsupported).detail}", outcome.detail?.contains("image_url not supported") == true)
    }
}
