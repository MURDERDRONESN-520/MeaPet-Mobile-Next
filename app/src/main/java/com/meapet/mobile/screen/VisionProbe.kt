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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.meapet.mobile.R
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.exception.ApiException
import com.meapet.mobile.client.model.ApiRequest
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.vision.VisionEncoder
import java.io.ByteArrayOutputStream
import java.util.Base64

/** 「聊天模型能否识图」的探测结论。 */
sealed interface VisionProbeOutcome {
    /** 认出了测试图里的数字——可走多模态单模型支。 */
    data object Supported : VisionProbeOutcome

    /** 接口通但没认出（或明确不支持多模态）——保持本地分支。 */
    data class Unsupported(val detail: String?) : VisionProbeOutcome

    /** 这次没能判（网络/鉴权/超时）——不改任何配置，可重试。 */
    data class Failed(val message: String) : VisionProbeOutcome
}

/**
 * 识图能力探测题（裁单 46① 的落地）：不靠厂商文档、不靠模型名猜，直接发一张**确定的测试图**问一个
 * 只有真看了图才答得出的问题。
 *
 * 测试图在设备端用 [Canvas] 画（白底黑字「7」），不引二进制资产、不联网取图——探测本身不该引入
 * 额外的隐私面。判分只看纯数字：模型答「图中的数字是 7」也算对。
 */
object VisionProbe {

    /** 测试图里的数字。改这里必须同步改图与判分。 */
    const val EXPECTED = "7"

    /**
     * 探测题（i18n L4-E，#177）：随 AI 语种出题，避免英文会话里夹一句中文指令。
     * 判分只看数字（[isCorrect]），与题干措辞无关。
     */
    fun question(lang: AiLanguage): String = when (lang) {
        AiLanguage.ZH -> "只回答图中的数字，不要解释。"
        AiLanguage.EN -> "Answer only with the number shown in the image; do not explain."
        AiLanguage.JA -> "画像に写っている数字だけを答えてください。説明は不要です。"
    }

    private const val SIZE = 128

    /**
     * 用当前 endpoint + 模型发一次探测。**只做网络与判分**，不改设置——写回由调用方决定
     * （设置页拿到 [VisionProbeOutcome.Supported] 才自动勾选，失败不改配置）。
     *
     * @param text 失败兜底文案的解析（i18n 批 E）：e.message 缺席时的三档兜底
     *   由调用方注入（对象不持 Context）。
     */
    suspend fun probe(
        client: OpenAiCompatibleClient,
        model: String,
        text: (res: Int, args: Array<out Any?>) -> String,
        language: AiLanguage = AiLanguage.ZH,
    ): VisionProbeOutcome {
        val body = ApiRequest.chatCompletion(
            model = model,
            messages = listOf(
                ApiRequest.visionMessage(
                    role = "user",
                    content = listOf(
                        ApiRequest.textContent(question(language)),
                        ApiRequest.imageUrlContent(testImageDataUrl()),
                    ),
                )
            ),
            temperature = 0.0,
            // 给到 256 而不是「答案只要一个数字」的 8：带思考的模型会先把推理写进 reasoning、
            // content 暂空，8 个 token 直接截断会得到空回复（真机 llama.cpp 实测：8→空，256→"7"）。
            maxTokens = 256,
            stream = false,
        )
        return try {
            val parsed = ApiResponse.completion(client.chatCompletion(body))
            val reply = parsed.content.orEmpty()
            when {
                isCorrect(reply) -> VisionProbeOutcome.Supported
                // error-passthrough A5（人 2026-12-18 裁）：正文坏掉/为空/只出思考都是**这次请求坏了**，
                // 一律 Failed——不得塌成 Unsupported 那种能力结论。只有 200 且模型真答了（答错数字）
                // 才是 Unsupported；旧写法 `.orEmpty()` 把空正文判成 Unsupported，等于给模型扣上不识图。
                // 撞 token 上限的半截正文同属「这次请求坏了」（DSH finishError → MAX_TOKENS fail-closed）。
                parsed.outcome != com.meapet.mobile.client.model.CompletionOutcome.HasContent ||
                    parsed.finishReason == com.meapet.mobile.client.model.CompletionFinishReason.MAX_TOKENS ->
                    VisionProbeOutcome.Failed(
                        ApiException.composeMessage(
                            text,
                            ApiException.contentMessageRes(parsed.outcome, parsed.finishReason),
                            emptyArray(),
                            parsed.gatewayDetail,
                        )
                    )
                else -> VisionProbeOutcome.Unsupported(reply.take(40))
            }
        } catch (e: ApiException) {
            // 4xx 里「请求格式被拒」这一类说明该端点不接受多模态输入；鉴权/地址问题不算能力结论。
            when (e.statusCode) {
                400, 415, 422 -> VisionProbeOutcome.Unsupported(e.message)
                401, 403, 404 -> VisionProbeOutcome.Failed(e.message ?: text(R.string.vision_probe_auth_or_url, emptyArray()))
                else -> VisionProbeOutcome.Failed(e.message ?: text(R.string.vision_probe_http_fmt, arrayOf(e.statusCode)))
            }
        } catch (e: Exception) {
            VisionProbeOutcome.Failed(e.message ?: text(R.string.vision_probe_network, emptyArray()))
        }
    }

    /** 判分：回复里只出现一个数字且等于 [EXPECTED] 才算认出。纯函数，可单测。 */
    fun isCorrect(reply: String): Boolean = reply.filter { it.isDigit() } == EXPECTED

    /** 生成测试图的 PNG data URL（设备端绘制，无外部资产）。 */
    fun testImageDataUrl(): String {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = SIZE * 0.75f
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val baseline = SIZE / 2f - (paint.descent() + paint.ascent()) / 2f
            canvas.drawText(EXPECTED, SIZE / 2f, baseline, paint)
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            return VisionEncoder.dataUrl("image/png", Base64.getEncoder().encodeToString(out.toByteArray()))
        } finally {
            bitmap.recycle()
        }
    }
}
