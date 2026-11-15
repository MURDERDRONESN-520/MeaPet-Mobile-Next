package com.meapet.mobile.knowledge

import android.util.Log
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.model.ApiRequest
import com.meapet.mobile.client.model.ApiResponse
import com.meapet.mobile.i18n.AiLanguage
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 知识库检索器：**时间主路 + 语义副路**，两路合并后交 [RetrievalPolicy] 定档。
 *
 * 语义路在默认档的实现不是 BM25 凑数，而是人已裁的那条——「语义这个辅助也必须要有，
 * **哪怕上 Agent 挨个翻也要实现**」（理由指向出处 §6.3 的反面教材：同类产品只做字面命中，
 * 换个说法就散）。所以这里把候选清单（日期 + 一行摘要）交给模型逐条翻，要回相关的 id。
 *
 * 这条在桌宠上成立、在桌面那种几万张卡上不成立，差别全在量级：日记一年 365 条，
 * 摘要一行 ≈ 20 字，整张清单一次调用喂得下；[MAX_SWEEP_CANDIDATES] 就是这条换算的显式上界。
 *
 * 本地升级档（端侧 dense，人裁「默认不装、显式升级才启用」）不在这个类里：
 * 它应当是 [RetrievalPolicy.timeHits] 之外另一个 `semanticHits` 的实现，
 * 而不是往默认档表上加一个永远为空的向量字段。
 *
 * @param clientProvider 每次现取（配置变更重建 client 后立即生效；返回 null = 语义路整条不可用）
 * @param modelProvider 当前用户配的模型名，同样每轮现取——写死等于换 Key 后还在用旧模型
 * @param today 时间基准，单测注入固定日期用
 */
class KnowledgeRetriever(
    private val repository: KnowledgeRepository,
    private val clientProvider: () -> OpenAiCompatibleClient?,
    private val modelProvider: () -> String,
    private val language: () -> AiLanguage = { AiLanguage.ZH },
    private val today: () -> LocalDate = { LocalDate.now() },
) {

    /** 一次检索的结论：命中条目 + 走哪条路 + 时间窗口短语（供注入块与人看的解释）。 */
    data class Outcome(
        val hits: List<RetrievalPolicy.Hit>,
        val route: RetrievalPolicy.Route,
        val timePhrase: String? = null,
    ) {
        val isEmpty: Boolean get() = hits.isEmpty()
    }

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun retrieve(question: String): Outcome {
        val day = today()
        val all = repository.retrievable()
        if (all.isEmpty()) return Outcome(emptyList(), RetrievalPolicy.Route.EMPTY_LIBRARY)

        val timeHits = RetrievalPolicy.timeHits(question, day) { from, to ->
            all.filter { card -> card.date != null && card.date!! >= from && card.date!! <= to }
        }
        val phrase = timeHits.firstOrNull()?.phrase

        // 时间路已经框定窗口时不再花一次语义调用：确定的东西不需要让模型再翻一遍。
        val semanticHits = if (timeHits.isNotEmpty()) emptyList() else sweep(question, all)

        val merged = RetrievalPolicy.merge(timeHits, semanticHits)
        return Outcome(merged, RetrievalPolicy.route(merged, hasCandidates = true), phrase)
    }

    /**
     * 语义路：模型逐条翻候选清单。
     *
     * 结构化输出契约（#1）在 API 侧就是 JSON mode：锁 schema、**校验失败重试 2 次**。
     * 这里对契约有一处**刻意的偏离**并且要写明：出处那条是"失败转人工"，
     * 而检索失败不该找人——翻不出来就是翻不出来，退化成无语义命中，由 [RetrievalPolicy.route]
     * 走澄清。把"转人工"照搬过来等于让一次召回失败变成弹窗。
     */
    private suspend fun sweep(question: String, all: List<KnowledgeCard>): List<RetrievalPolicy.Hit> {
        val client = clientProvider() ?: return emptyList()
        val candidates = all.sortedWith(
            compareByDescending<KnowledgeCard> { it.date }.thenByDescending { it.occurredAt }
        ).take(MAX_SWEEP_CANDIDATES)
        if (candidates.isEmpty()) return emptyList()
        val validIds = candidates.map { it.id }.toSet()
        val listing = candidates.joinToString("\n") { card ->
            "${card.id.take(8)} | ${card.date ?: "-"} | ${card.summary.ifBlank { card.content.take(40) }}"
        }

        repeat(MAX_ATTEMPTS) { attempt ->
            val raw = try {
                val body = ApiRequest.chatCompletion(
                    model = modelProvider(),
                    messages = listOf(
                        ApiRequest.textMessage("system", systemPrompt()),
                        ApiRequest.textMessage("user", userPrompt(question, listing)),
                    ),
                    temperature = 0.0,
                    maxTokens = 300,
                )
                ApiResponse.chatCompletionContent(client.chatCompletion(body))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Semantic sweep request failed (attempt ${attempt + 1})", e)
                null
            } ?: return emptyList()

            val picks = parse(raw)
            if (picks != null) {
                return picks
                    .filter { it.id.length == 8 && it.score in 0f..1f }
                    .mapNotNull { pick ->
                        // 模型会截 id 省事，所以按前缀回查——但**回查不到就丢掉**，
                        // 不能拿一个不存在的 id 去注进上下文
                        val card = candidates.firstOrNull { it.id.startsWith(pick.id) } ?: return@mapNotNull null
                        RetrievalPolicy.Hit(cardId = card.id, score = pick.score, via = RetrievalPolicy.Via.SEMANTIC)
                    }
            }
            Log.w(TAG, "Semantic sweep output invalid (attempt ${attempt + 1}/$MAX_ATTEMPTS)")
        }
        return emptyList()
    }

    /** 解析失败返回 null 触发重试；单条 pick 不合法不连累整批。 */
    private fun parse(raw: String): List<Pick>? = try {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        json.decodeFromString(SweepResult.serializer(), trimmed).picks
    } catch (e: Exception) {
        null
    }

    private fun systemPrompt(): String = when (language()) {
        AiLanguage.EN -> SWEEP_SYSTEM_EN
        AiLanguage.JA -> SWEEP_SYSTEM_JA
        AiLanguage.ZH -> SWEEP_SYSTEM_ZH
    }

    private fun userPrompt(question: String, listing: String): String = buildString {
        appendLine("用户的问题：$question")
        appendLine("候选条目（id | 日期 | 摘要）：")
        append(listing)
        append("\n\n只输出 JSON：{\"picks\":[{\"id\":\"前8位\",\"score\":0.0到1.0}]}，无相关条目时 picks 为空数组。")
    }

    @Serializable
    private data class Pick(val id: String = "", val score: Float = 0f)

    @Serializable
    private data class SweepResult(val picks: List<Pick> = emptyList())

    private companion object {
        private const val TAG = "KnowledgeRetriever"

        /**
         * 一次翻多少条。365 条按日摘要 ≈ 7k 字，本参数把它压到 [MAX_SWEEP_CANDIDATES] 条内；
         * **超出部分只能靠时间路命中**，这是默认档的已知上界，不是 bug——要翻更旧的历史
         * 要么走时间路，要么等本地 dense 档。标定实测前这个数是拍的。
         */
        private const val MAX_SWEEP_CANDIDATES = 180

        /** #1 结构化输出契约：校验失败重试 2 次（共 3 次尝试）。 */
        private const val MAX_ATTEMPTS = 3

        private const val SWEEP_SYSTEM_ZH =
            "你在帮一个桌宠翻它自己的日记。逐条看候选清单，只挑真能回答用户问题的条目，" +
                "并给出这条能回答该问题的把握（0.0~1.0）。" +
                "宁缺毋滥：不确定就不选。不要编造清单里没有的 id，不要输出解释。"
        private const val SWEEP_SYSTEM_EN =
            "You are flipping through a desktop pet's own diary. Go through the candidates one by one and " +
                "return only the entries that actually answer the user's question, with a confidence 0.0~1.0. " +
                "Prefer missing over guessing: if unsure, leave it out. Never invent ids; no explanation."
        private const val SWEEP_SYSTEM_JA =
            "あなたはデスクトップペット自身の日誌をめくっています。候補を1件ずつ確かめ、" +
                "ユーザーの質問に実際に答えられる項目だけを 0.0~1.0 の確信度とともに返してください。" +
                "迷ったら選ばない。候補にない id を作らない。説明は出力しない。"
    }
}
