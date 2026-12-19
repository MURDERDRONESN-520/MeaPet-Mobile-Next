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

package com.meapet.mobile.knowledge

import android.util.Log
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.client.model.ApiRequest
import com.meapet.mobile.client.model.ApiResponse
import java.util.Locale

/**
 * 语义检索路——**主路是端侧嵌入，云端逐条翻只是回退**（人 2026-11-16 裁：
 * 「检索靠 embedding 明显更优，云端挨个看才是回退」）。
 *
 * 所以这里刻意做成"一个接口两个实现 + 一个可用性开关"，而不是把某一种调用焊进检索器：
 * 回退实现先跑通，主路实现等嵌入模型作为 DLC 包进来（裁定 1：默认不装、不下载、不占常驻内存）。
 */
interface SemanticPath {

    /** 当前能不能用。**不可用不是错误**，是档位——默认档本来就没有端侧嵌入。 */
    val available: Boolean

    /**
     * 给候选打分。**分数必须归一化到 0..1**，否则 [RetrievalPolicy] 那对阈值没有意义。
     *
     * 语义边界（error-passthrough A8，人裁 2026-12-18）：
     * - 不可用 = 档位，返回空，不抛；
     * - 翻完了但真没有相关条目 = 设计内降级，返回空，不抛；
     * - **可用却运行时失败**（请求断了、契约重试耗尽、嵌入算不出向量）= 被吞的真问题，
     *   抛 [SemanticSearchFailure] 带原因。塌成与上两者同形的空列表就是被吞症状本身。
     *
     * @param question 用户原话（多轮改写 #3 之后的那句，不在本层做改写）
     * @param candidates 候选事件单元（天记录的检索面投影，见 [EventUnit]）
     * @throws SemanticSearchFailure 本路可用但这次运行时失败了
     */
    suspend fun score(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit>
}

/**
 * 语义路运行时故障的**类别**（error-passthrough A8）。判据：报告的对象是「本该有却没有的」——
 * 用户主动选的档位（没装嵌入、没配 Key）与「翻完真无条目」都不在此列。
 */
data class SemanticSearchFault(
    val kind: Kind,
    /** 契约类的解析类别（[com.meapet.mobile.client.model.CompletionOutcome]）；网络/嵌入类为 null。 */
    val outcome: com.meapet.mobile.client.model.CompletionOutcome? = null,
    /** 可拼进判语的详情（网关原文或内部事实）；缺席是事实，不编。 */
    val detail: String? = null,
    /**
     * 端点明确应答的 HTTP 状态码（sweep-http-status-kind，人裁 2026-12-19「把类别说准」）。
     *
     * null = 请求没到端点（传输层断）；非 null = 端点回了非 2xx，此时判语按
     * [com.meapet.mobile.client.exception.ApiException.baseMessageRes] 那套现成状态码映射取，
     * 429 就说「请求过于频繁，请稍后再试」，不再笼统说「出网请求失败」。
     * 只影响**说法**，不影响重试行为——429 不撞第二次（同一裁定）。
     */
    val status: Int? = null,
) {
    enum class Kind {
        /** 路在，请求断了（网络/连接层异常，不烧重试）。 */
        NETWORK,

        /** 请求到了但输出不可用，且契约重试耗尽。 */
        CONTRACT,

        /** 嵌了模型却算不出向量（前向失败或查询维与索引维不一致）。 */
        EMBED,
        ;

        /** 类别 → 基础判语资源 id（与 ApiException.baseMessageRes 同口径：层内无 Context，只映射 id）。 */
        fun baseMessageRes(): Int = when (this) {
            NETWORK -> com.meapet.mobile.R.string.knowledge_search_failed_network
            CONTRACT -> com.meapet.mobile.R.string.knowledge_search_failed_contract
            EMBED -> com.meapet.mobile.R.string.knowledge_search_failed_embed
        }
    }
}

/**
 * 语义路运行时失败的携带者（错误一等公民）：[SemanticPath.score] 抛出，
 * 由 [KnowledgeRetriever] 捕获后放进 `Outcome.fault` ——检索继续、失败不蒸发。
 */
class SemanticSearchFailure(val fault: SemanticSearchFault) : RuntimeException(fault.kind.name)

/**
 * 回退路：把候选清单交云端模型逐条翻（人裁「语义这个辅助也必须要有，哪怕上 Agent 挨个翻也要实现」）。
 *
 * **为什么在这里用云端，要说准**：判据是能力匹配，不是嫌疑。云端的优势在 Agent 型任务
 * （多步、工具、生成），而"语义相似度"这个细分上 embedding 明显更优——所以主路是端侧嵌入，
 * 这里只是没装嵌入时把同一件事交给云端做一遍。它不是"更好的方案"，是"够用的方案"。
 *
 * 因此这条**默认开**（回退要真能用，挂着当装饰等于默认档没有语义）。保留**首次告知**，
 * 告知与日记生成是同一条注册闸（unified-ack-gates：AckGate.DIARY，统一知情页展示），
 * 确认时两格同写——人裁 2026-11-16 ⑫：
 * 「知情不是闸，因为都已经接受数据发给服务商了，再以此为由是在左右脑互搏，
 * 要加弹窗的话就在第一次使用时一起弹」。代价确实存在：每次检索一次外发、一份延迟；
 * 告知是知情，不是闸，别把两者混成一个开关。
 *
 * 发的是**事件文本前 40 字**，不是整篇：候选一多全塞进去这次检索就变成一次长文阅读。
 * 结构化输出契约（#1）：锁 schema、校验失败重试 2 次；
 * 对契约有一处**写明理由的偏离**——出处那条是"失败转人工"，而检索失败不该弹窗找人，
 * 翻不出来不拦对话：失败带因上报（[SemanticSearchFailure] → [KnowledgeRetriever] 的 fault），
 * 由消费方决定呈现，聊天侧走现成错误卡（人裁 2026-12-18「复用正常消息的报错弹窗」）。
 */
class CloudSweepPath(
    private val clientProvider: () -> OpenAiCompatibleClient?,
    private val modelProvider: () -> String,
    private val enabled: () -> Boolean = { true },
    private val maxCandidates: Int = MAX_CANDIDATES,
) : SemanticPath {

    override val available: Boolean get() = enabled() && clientProvider() != null

    override suspend fun score(
        question: String,
        candidates: List<EventUnit>,
    ): List<RetrievalPolicy.Hit> {
        if (!available || candidates.isEmpty()) return emptyList()
        val client = clientProvider() ?: return emptyList()
        val batch = candidates.take(maxCandidates)
        val listing = batch.joinToString("\n") { unit ->
            "${unit.id.take(ID_PREFIX_LEN)} | ${unit.date} | " +
                unit.content.take(SNIPPET_LEN)
        }

        for (attempt in 1..MAX_ATTEMPTS) {
            val parsed = try {
                val body = ApiRequest.chatCompletion(
                    model = modelProvider(),
                    messages = listOf(
                        ApiRequest.textMessage("system", SYSTEM_PROMPT),
                        ApiRequest.textMessage("user", userPrompt(question, listing)),
                    ),
                    temperature = 0.0,
                    maxTokens = 300,
                )
                ApiResponse.completion(client.chatCompletion(body))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.meapet.mobile.client.exception.ApiException) {
                // 端点明确回了非 2xx：带状态码上报，判语按状态码说准（429 →「请求过于频繁，请稍后再试」）。
                // 不重试——429 是服务端明确拒绝，客户端不该反复撞（人裁 2026-12-19）。
                Log.w(TAG, "Cloud sweep request rejected (HTTP ${e.statusCode})", e)
                throw SemanticSearchFailure(
                    SemanticSearchFault(
                        SemanticSearchFault.Kind.NETWORK,
                        detail = e.message,
                        status = e.statusCode,
                    ),
                )
            } catch (e: Exception) {
                // 请求没到端点（传输层断）：直接放弃，不烧掉剩下的重试次数。
                // 断不是档位也不是无命中，带因上报（A8：此前这里只留一句 Log.w 就空手而归）。
                Log.w(TAG, "Cloud sweep request failed", e)
                throw SemanticSearchFailure(
                    SemanticSearchFault(SemanticSearchFault.Kind.NETWORK, detail = e.message),
                )
            }

            val picks = parsed.content?.let { parse(it) }
            if (picks != null) return picks.mapNotNull { pick ->
                // 模型会拿前缀省事，所以按前缀回查；**回查不到就丢掉**——
                // 拿一个不存在的 id 注进上下文，比少注一条严重得多
                val unit = batch.firstOrNull { it.id.startsWith(pick.id) } ?: return@mapNotNull null
                if (pick.score !in 0f..1f) return@mapNotNull null
                RetrievalPolicy.Hit(unit.id, pick.score, RetrievalPolicy.Via.SEMANTIC)
            }
            // error-passthrough A8：旧日志只有一句 "output unusable"——空正文、只出思考、
            // 结构坏、网关自己有说 error.message，全塌成同一句。类别与网关原文进日志，
            // 末次连同 fault 一起带上去（UI 侧复用现成错误卡，人裁 2026-12-18）。
            val fault = SemanticSearchFault(
                SemanticSearchFault.Kind.CONTRACT,
                outcome = parsed.outcome,
                detail = parsed.gatewayDetail,
            )
            Log.w(
                TAG,
                "Cloud sweep output unusable (attempt $attempt/$MAX_ATTEMPTS, " +
                    "outcome=${parsed.outcome}" +
                    (parsed.gatewayDetail?.let { ", gateway: $it" } ?: "") + ")",
            )
            if (attempt == MAX_ATTEMPTS) throw SemanticSearchFailure(fault)
        }
        return emptyList()
    }

    private fun userPrompt(question: String, listing: String): String = buildString {
        appendLine("用户的问题：$question")
        appendLine("候选条目（id | 日期 | 摘要）：")
        appendLine(listing)
        append("只输出 JSON：{\"picks\":[{\"id\":\"前8位\",\"score\":0.0到1.0}]}，无相关条目时 picks 为空数组。")
    }

    private fun parse(raw: String): List<Pick>? = try {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        json.decodeFromString(SweepResult.serializer(), trimmed).picks.filter { it.id.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    @kotlinx.serialization.Serializable
    private data class Pick(val id: String = "", val score: Float = 0f)

    @kotlinx.serialization.Serializable
    private data class SweepResult(val picks: List<Pick> = emptyList())

    private companion object {
        private const val TAG = "CloudSweepPath"
        private const val MAX_CANDIDATES = 180
        private const val ID_PREFIX_LEN = 8
        private const val SNIPPET_LEN = 40
        private const val MAX_ATTEMPTS = 3
        private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        private const val SYSTEM_PROMPT =
            "你在帮一个桌宠翻它自己的日记。逐条看候选清单，只挑真能回答用户问题的条目，" +
                "并给出这条能回答该问题的把握（0.0~1.0）。宁缺毋滥：不确定就不选。" +
                "不要编造清单里没有的 id，不要输出解释。"
    }
}

/**
 * 主路：端侧嵌入（Qwen3-Embedding-0.6B int8，rag-embedding-dlc-path 落地）。
 *
 * 模型走 DLC 可选升级包（默认不装、不下载、不占常驻内存，裁定 1）：模型在 = 主路在，
 * 不在 = 本条 `available` 为 false，检索器落到云端回退——**缺席不是错误，是档位**。
 * 在场但这次算不出向量（前向失败 / 查询维与索引维不符）= 运行时失败，抛 [SemanticSearchFailure]
 * （A8，人裁 2026-12-18：被吞点两处都治）。
 * sparse 腿（别名、专名、字符 n-gram）与 [LexicalPath] 是同一条，不重复实现。
 *
 * 分数契约（[SemanticPath.score] 归一化 0..1）：嵌入向量恒 L2 归一化，点积即 cosine ∈ [-1,1]，
 * **clamp 到 [0,1]**——负相关＝无关＝0，不给"方向相反"发一个负分去污染融合。
 * 真实读数（探针 + 第二刀真机）：真命中的 cosine 量级 ~0.5–0.6、无关 ~0.3——
 * 绝对值偏低是 Qwen3-Embedding 家族的形状（判别力在相对差 0.3 那一档，不在绝对值），
 * 0.8/0.6 起步双阈值在 dense 读数下偏低哪些档，归 rag-threshold-calibration 重标，这里不动。
 *
 * 指令感知（ragflow EmbedRequest{Query bool} 同形）：**查询侧**带 instruct 前缀（模型官方
 * 用法：告诉它"这是日记检索"）、**被存侧不带**（存的时候不知道将来会被什么问题命中）。
 * 向量落在旁挂表（D5 派生物），写后重嵌由 [com.meapet.mobile.knowledge.embedding.EmbeddingIndexer] 管。
 */
class LocalEmbeddingPath(
    private val embedder: com.meapet.mobile.knowledge.embedding.TextEmbedder,
    private val vecs: com.meapet.mobile.knowledge.embedding.EventVectorIndex,
    private val enabled: () -> Boolean = { true },
) : SemanticPath {

    override val available: Boolean get() = enabled() && embedder.ready

    override suspend fun score(
        question: String,
        candidates: List<EventUnit>,
    ): List<RetrievalPolicy.Hit> {
        if (!available || candidates.isEmpty()) return emptyList()
        // 「ready」是本路的档位承诺：ready=true 却算不出向量，不是没命中，是本路这次坏了
        // （前向失败或模型换过导致查询维与索引维对不上）。此前这里塌成空列表，与"真无命中"同形。
        val query = embedder.embed(QUERY_INSTRUCT + question) ?: throw SemanticSearchFailure(
            SemanticSearchFault(
                SemanticSearchFault.Kind.EMBED,
                detail = "嵌入前向未产出向量（模型就绪但推理失败）",
            )
        )
        if (query.size != vecs.dim) throw SemanticSearchFailure(
            SemanticSearchFault(
                SemanticSearchFault.Kind.EMBED,
                detail = "查询向量 ${query.size} 维与索引 ${vecs.dim} 维不一致（模型换过，旧向量不可信）",
            )
        )
        val snapshot = vecs.snapshot()
        return candidates.mapNotNull { unit ->
            val vec = snapshot[unit.id] ?: return@mapNotNull null
            if (vec.size != query.size) return@mapNotNull null
            var dot = 0f
            for (i in query.indices) dot += query[i] * vec[i]
            val s = dot.coerceIn(0f, 1f)
            if (s <= 0f) null else RetrievalPolicy.Hit(unit.id, s, RetrievalPolicy.Via.SEMANTIC)
        }.sortedByDescending { it.score }
    }

    companion object {
        /**
         * 查询侧 instruct 前缀：与探针/第二刀读数同文——哨兵分数（0.595 vs 0.292）就是
         * 在这个前缀下测出来的，换措辞等于换基准，标定读数全部作废。
         * internal：标定装置（JVM/androidTest）直配对采样必须用同一份前缀。
         */
        internal const val QUERY_INSTRUCT =
            "Instruct: 给定一个用户的问题，从该用户的日记条目中找出能回答该问题的相关日记\nQuery:"
    }
}

/**
 * 字面 / 标签 / 别名路——**常驻的另一条腿**，端侧零依赖、零出端。
 *
 * 出处 §6.3 的立场是 dense 不可省、sparse 兜技术串。宠物内容里的"技术串"对应物
 * 就是人名、地名、活动名与别名表，所以这条腿在桌宠上的分量比在桌面命令库里更重。
 *
 * 它**不是**人先前否掉的那个东西：被否的是"默认档只靠字面凑数、没有语义"，
 * 不是字面腿本身——双路融合里它本来就该在。
 */
object LexicalPath {

    /** 标签精确命中的分量；事件文本重合度只作弱信号。 */
    const val TAG_WEIGHT = 0.6f
    const val TEXT_WEIGHT = 0.4f

    /** 归一化后的字面分。两个都是 0 时返回 0，不给"谁都没命中"发一个安慰分。 */
    fun score(question: String, unit: EventUnit): Float {
        val q = normalize(question)
        if (q.isEmpty()) return 0f

        val tagHit = unit.tags.map { normalize(it) }
            .filter { it.isNotEmpty() }
            .maxOfOrNull { tag -> if (q.contains(tag)) 1f else overlap(q, tag) } ?: 0f

        val text = normalize(unit.content)
        val textHit = if (text.isEmpty()) 0f else overlap(q, text)

        return (tagHit * TAG_WEIGHT + textHit * TEXT_WEIGHT).coerceIn(0f, 1f)
    }

    fun hits(question: String, candidates: List<EventUnit>): List<RetrievalPolicy.Hit> =
        candidates.map { unit -> unit to score(question, unit) }
            .filter { it.second > 0f }
            .sortedByDescending { it.second }
            .map { RetrievalPolicy.Hit(it.first.id, it.second, RetrievalPolicy.Via.LEXICAL) }

    /**
     * 字符 2-gram 重合度（对 query 取比例，即"问话里的字有多少出现在这条里"）。
     *
     * 选 n-gram 而不是分词：本仓没有任何中文分词器，为一个打分腿引一个分词依赖
     * 是把简单问题做重。代价是"海边"与"海岸"这类跨词重合会算进分母——
     * 所以这条只作弱信号，权重压在标签之下。
     */
    private fun overlap(a: String, b: String): Float {
        if (a.length < 2 || b.isEmpty()) return if (a == b) 1f else 0f
        val grams = b.windowed(2).toSet()
        if (grams.isEmpty()) return 0f
        val hits = a.windowed(2).count { grams.contains(it) }
        return hits.toFloat() / (a.length - 1).coerceAtLeast(1)
    }

    /** 去空白与常见标点、转小写。不做繁简与全半角折叠：那是另一条债，别混在这里悄悄还。 */
    private fun normalize(s: String): String =
        s.lowercase(Locale.ROOT).filterNot { it.isWhitespace() || it in PUNCT }

    private val PUNCT = setOf(
        ',', '.', '!', '?', ';', ':', '，', '。', '！', '？', '；', '：',
        '、', '「', '」', '『', '』', '（', '）', '(', ')', '"', '\'', '“', '”',
    )
}
