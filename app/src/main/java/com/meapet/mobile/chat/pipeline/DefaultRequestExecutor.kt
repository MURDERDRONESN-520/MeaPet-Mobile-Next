/*
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 MuXue
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.asFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * RequestExecutor 默认实现（大模块 1）。
 *
 * 组合四个小模块：Assembler → Transport → Classifier → Observer。
 * 对外只暴露 execute → RequestOutcome（错误一等公民，不抛异常）。
 * 取消：transport 的挂起被取消时，返回 Cancelled（不污染已冻结请求）。
 *
 * 对齐 DSH 的两处扩展：
 * - interceptor waterfall：pre-request / post-classify / request-error 三类 hook 默认直通。
 * - step 内重试：失败走 retryPolicy + ErrorInterceptor，复用同一 FrozenRequest，
 *   不重跑 assemble（等价于 DSH `agent.ts:439-464` 的 step while(true)）。
 */
class DefaultRequestExecutor(
    private val assembler: RequestAssembler,
    private val transport: RequestTransport,
    private val classifier: DefaultResponseClassifier,
    private val observer: RequestObserver,
    private val interceptorChain: DefaultInterceptorChain = DefaultInterceptorChain(),
    private val retryPolicy: RetryPolicy = DefaultRetryPolicy(maxRetries = 0),
) : RequestExecutor {
    /** 最近冻结证据（按 turnId），供重试复用——重试不重新装配（对齐 DSH 冻结证据复用）。 */
    private val lastFrozen = mutableMapOf<String, FrozenRequest>()

    fun lastFrozenFor(turnId: String): FrozenRequest? = lastFrozen[turnId]

    override suspend fun execute(
        protocol: ProtocolKind,
        model: String,
        provider: String,
        apiKey: String,
        baseUrl: String,
        messages: List<JsonObject>,
        temperature: Double?,
        maxTokens: Int?,
        tools: JsonArray?,
        effort: String,
        compat: com.meapet.mobile.settings.ProviderCompat?,
        turnId: String,
        reuse: FrozenRequest?,
        stream: Boolean,
        onPreview: ((String?) -> Unit)?,
    ): RequestOutcome {
        val frozen = reuse ?: assembler.assemble(protocol, model, provider, apiKey, baseUrl, messages,
            temperature, maxTokens, tools, effort, compat, stream).also { lastFrozen[turnId] = it }
        observer.onFrozen(frozen)

        var attempt = 0
        while (true) {
            val start = System.currentTimeMillis()
            val preview = if (stream) onPreview?.let { StreamingTextPreview(it) } else null
            var outcome = try {
                if (stream && frozen.adapter.newStreamDecoder() != null) {
                    val frames = mutableListOf<ResponseFrame>()
                    val response = interceptorChain.interceptRequest(frozen) { req ->
                        transport.stream(req) { frame ->
                            frames.add(frame)
                            if (!frame.isFinal) frame.text?.let { preview?.append(it) }
                        }
                    }
                    val body = response.bodyAsText()
                    classifier.classify(response.statusCode, body) ?: if (frames.lastOrNull()?.isFinal == true) {
                        RequestOutcome.Success(frames.asFlow())
                    } else {
                        classifier.classifyStream(com.meapet.mobile.client.model.StreamProblem.INCOMPLETE)
                    }
                } else {
                    val response = interceptorChain.interceptRequest(frozen) { req -> transport.send(req) }
                    val body = response.bodyAsText()
                    classifier.classify(response.statusCode, body) ?: classifier.success(body)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                RequestOutcome.Cancelled(e.message)
            } catch (e: StreamProtocolException) {
                classifier.classifyStream(e.problem)
            } catch (e: Exception) {
                // 错误一等公民：分类为 Failure 落 attempt 表，异常栈留日志供排错（不进 UI）
                android.util.Log.w("RequestExecutor", "execute failed (stream=$stream)", e)
                classifier.classifyNetwork(e)
            } finally {
                // 成功、失败及自动重试均不遗留上一段草稿；最终回复仍由结果处理器提交。
                preview?.clear()
            }

            // post-classify waterfall：interceptor 可改写 outcome
            outcome = interceptorChain.interceptResponse(outcome)

            val elapsed = System.currentTimeMillis() - start
            observer.onAttempt(turnId, outcome, elapsed)

            val failure = outcome as? RequestOutcome.Failure ?: return outcome
            val byPolicy = retryPolicy.shouldRetry(failure, attempt)
            val byInterceptor = interceptorChain.errorAction(failure, turnId) == ErrorAction.Retry
            if (!byPolicy && !byInterceptor) return outcome

            attempt++
            delay(retryPolicy.backoffMs(attempt))
        }
    }
}
