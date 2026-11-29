package com.meapet.mobile.chat.pipeline

import com.meapet.mobile.client.model.ProtocolKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * RequestExecutor 默认实现（大模块 1）。
 *
 * 组合四个小模块：Assembler → Transport → Classifier → Observer。
 * 对外只暴露 execute → RequestOutcome（错误一等公民，不抛异常）。
 * 取消：transport 的挂起被取消时，返回 Cancelled（不污染已冻结请求）。
 */
class DefaultRequestExecutor(
    private val assembler: RequestAssembler,
    private val transport: RequestTransport,
    private val classifier: DefaultResponseClassifier,
    private val observer: RequestObserver,
) : RequestExecutor {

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
    ): RequestOutcome {
        val frozen = assembler.assemble(protocol, model, provider, apiKey, baseUrl, messages,
            temperature, maxTokens, tools, effort, compat)
        observer.onFrozen(frozen)
        val start = System.currentTimeMillis()
        val outcome = try {
            val response = transport.send(frozen)
            classifier.classify(response.statusCode, response.bodyAsText())
                ?: classifier.success(response.bodyAsText())
        } catch (e: kotlinx.coroutines.CancellationException) {
            RequestOutcome.Cancelled(e.message)
        } catch (e: Exception) {
            classifier.classifyNetwork(e)
        }
        observer.onAttempt(turnId, outcome, System.currentTimeMillis() - start)
        return outcome
    }
}
