/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.memory

import android.util.Log
import com.meapet.mobile.i18n.AiLanguage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 模型 ↔ 应用的"记忆协议"。
 *
 * 大模型每轮回复末尾可附带一个 fenced JSON 块（语言标记 [FENCE_LANG]），
 * 声明本轮要创建/更新/删除哪些记忆。该块对用户不可见，解析后从可见回复中剥离。
 *
 * ## 容错原则
 * 记忆创建是锦上添花，绝不能因为解析失败影响正常聊天：
 * - 块缺失/格式错误 → 静默跳过，`ops` 为空，可见回复不受影响；
 * - 单条 op 字段不全（如 update 缺 targetId）→ 只丢弃这一条，其余正常处理；
 * - 剥离块后可见文本为空白 → 保守回退：整段原文当可见回复（不确定是不是真的记忆块时优先保聊天内容，不瞎猜）。
 */
object MemoryOpsProtocol {

    private const val TAG = "MemoryOpsProtocol"

    /** fenced 块的语言标记：` ```memory-ops ` */
    const val FENCE_LANG = "memory-ops"

    private val json = Json { ignoreUnknownKeys = true }

    /** 围栏符号。 */
    private const val FENCE = "```"

    /**
     * 起始围栏 ```memory-ops（允许围栏与语言标记之间有空格）。
     *
     * 注意：**必须锚定「最后一个起始围栏」再往后找收尾**，不能用
     * `Regex("```memory-ops...```").findAll().last()` 去匹配整块——若正文里先提到了
     * ```memory-ops（模型常这么干），那种写法的首个匹配会一路懒惰匹配到真正代码块的
     * 开头围栏就收尾，捕获组里装的是散文，且剩余文本不再含完整起始围栏导致没有第二个
     * 匹配，最终必然解析失败。
     */
    private val openFenceRegex = Regex("$FENCE[ \\t]*$FENCE_LANG", RegexOption.IGNORE_CASE)

    sealed interface MemoryOp {
        data class Create(
            val type: MemoryType,
            val content: String,
            val importance: Float,
            val keywords: List<String>
        ) : MemoryOp

        data class Update(
            val targetId: String,
            val type: MemoryType,
            val content: String,
            val importance: Float,
            val keywords: List<String>
        ) : MemoryOp

        data class Delete(val targetId: String) : MemoryOp
    }

    /**
     * @property visibleReply 剥离协议块后的可见回复
     * @property ops 解析出的记忆操作
     * @property rawBlock 协议块原文（含围栏），供组装下一轮请求时贴回历史；
     *   未找到块、块未闭合或回退为整段原文时为 null
     */
    data class ParseResult(
        val visibleReply: String,
        val ops: List<MemoryOp>,
        val rawBlock: String? = null
    )

    /**
     * 协议说明文本，拼入 system prompt（仅记忆开关开启时调用）。
     *
     * 措辞对模型的记录意愿与关键词质量影响极大，这里是踩过坑才写成现在这样的：
     * 1. 早期「闲聊寒暄通常不需要记」+ 举例全是姓名生日 → SHORT_TERM 几乎不产出。
     *    反过来「只要提到具体的人/事/物就至少记 1 条」又会把废话也记满。
     *    现在用「以后还能用到」作软门槛：拿不准时仍可记 SHORT_TERM，但不要见字就记。
     * 2. 用户的人设 prompt 往往带「日常 10-25 字 / 极简」这类字数与风格约束（默认人设就有），
     *    模型会把它一并套用到这个代码块上，于是能省则省。必须显式豁免。
     * 3. 说明写在 system prompt 靠前的位置，离生成点远。[reminder] 会在记忆上下文的末尾
     *    再顶一句，紧邻对话历史，命中率明显更高。
     * 4. keywords 若写成「从 content 里摘几个字」（如「用户喜欢炸鸡」→ 用户、炸鸡），
     *    检索几乎捞不到相关话题；要写成用户以后聊到这件事时会说出口的查找词。
     * 5. 模型会把**自己台词里的邀请/提议**写成用户已发生的事实
     *    （你说「一起去食堂吗」→ 记成「用户今天和你去了食堂」）。
     *    必须强调：只记用户自述或已确认的内容，禁止把助手提议当事实。
     *
     * i18n L4-D（#176）：随 AI 语种三语化。**协议层的承重件一律不随语言变**——
     * 围栏字面 [FENCE_LANG]、op/type/targetId/importance/keywords 等 ASCII 键名与枚举值
     * 在三种变体里逐字同形（[parseType] 只认 `MemoryType.valueOf`），变体只翻措辞与示例内容。
     * zh 变体与迁移前逐字节一致（存量装机零感知）。
     */
    fun instructions(lang: AiLanguage = AiLanguage.ZH): String = when (lang) {
        AiLanguage.ZH -> """
            【记忆协议】
            你必须在每轮回复的最后附加一个 ```$FENCE_LANG 块，声明要创建/更新/删除哪些记忆。
            它不展示给用户，正文里绝不要提及；它也**不属于你的台词**——人设的字数上限与语气要求
            一概不适用，不要为了回复简短而省略它。

            ```$FENCE_LANG
            [{"op":"create","type":"SHORT_TERM","content":"主人这周在赶毕业论文，压力很大","importance":0.5,"keywords":["毕业论文","赶论文","论文","学业压力"]}]
            ```

            - op: create（默认）/ update / delete，后两者需 targetId，引用下文【用户人设】【相关回忆】里的 id
            - type: SHORT_TERM（最近经历、状态、在忙的事、提到的人/地点）
              / CORE_TRAIT（稳定的性格与喜好厌恶）/ FACTUAL（姓名、生日、职业等客观事实）
              合理选择 type
            - content 写清主语（「主人说明天要去面试」而非「要去面试」）；importance 取 0~1
            - keywords 是**查找词**（3~8 个）：用户以后聊到相关话题时会说出口、用来把这条记忆捞回来的词。
              要覆盖具体事物 + 相关话题/类别（如「主人喜欢炸鸡」→ 炸鸡、喜欢、喜好、食物），
              别只从 content 机械摘词，也别塞「主人」「用户」「记忆」「对话」这类对检索无用的词

            只能记用户侧、且明确说过/确认过的信息；禁止记猜测与可能，也禁止记你自己的回答/邀请/提议
            （你说「一起去食堂吗」≠ 用户去了食堂；用户没答应前不要记成计划）。
            优先记以后还能用到的：稳定偏好、身份事实、未完结的事、用户自己提出的计划、重要情绪与关系。
            一说完就没用的闲聊、重复已知内容、纯寒暄，通常不必记，
            也不要整轮空着；[] 只适合纯问候或用户整轮都在问你、且没有自述信息时。
            发现记错或过时的信息，用 update / delete 修正，不要重复创建。
        """.trimIndent()
        AiLanguage.EN -> """
            [Memory protocol]
            At the end of every reply you must append a ```$FENCE_LANG block declaring which memories to create/update/delete.
            It is never shown to the user and must not be mentioned in the visible text; it is also **not part of your lines** —
            your persona's length caps and tone rules do not apply to it. Never skip it to keep the reply short.

            ```$FENCE_LANG
            [{"op":"create","type":"SHORT_TERM","content":"Master is rushing his graduation thesis this week, under heavy pressure","importance":0.5,"keywords":["graduation thesis","rushing the thesis","thesis","academic pressure"]}]
            ```

            - op: create (default) / update / delete — the latter two need targetId, referencing ids
              in [User persona] and [Related memories] below
            - type: SHORT_TERM (recent events, current states, what is in progress, people/places mentioned)
              / CORE_TRAIT (stable personality, likes and dislikes) / FACTUAL (objective facts like name, birthday, occupation)
              choose the type that fits
            - content must name its subject ("Master says he has an interview tomorrow", not "has an interview tomorrow"); importance is 0~1
            - keywords are **lookup words** (3~8): the words the user would actually say when bringing the topic up
              again later, used to retrieve this memory. Cover the concrete thing plus related topics/categories
              (e.g. "Master loves fried chicken" → fried chicken, loves, taste, food);
              do not just mechanically copy words out of content, and do not stuff in useless-for-retrieval words
              like "Master", "user", "memory", "conversation"

            Record only user-side information that was explicitly stated/confirmed; never record guesses or maybes,
            and never record your own answers/invitations/proposals as facts
            (your "shall we go to the canteen together" ≠ the user went to the canteen; do not record it as a plan
            before the user agrees). Prefer what will still be useful later: stable preferences, identity facts,
            unfinished business, plans the user proposed themselves, important emotions and relationships.
            Small talk that is useless the moment it is said, repeats of known content, and pure pleasantries usually
            need no memory — but do not leave the turn empty either; [] fits only pure greetings or turns where the
            user was entirely asking you questions and stated nothing. If something recorded is wrong or outdated,
            fix it with update / delete instead of creating duplicates.
        """.trimIndent()
        AiLanguage.JA -> """
            【記憶プロトコル】
            毎回の返答の最後に必ず ```$FENCE_LANG ブロックを付け、作成/更新/削除する記憶を宣言すること。
            このブロックはユーザーには表示されないので本文で言及してはならない。**あなたの台詞にも属さない**——
            人設の字数上限や口調の指定は一切適用されない。返答を短くするために省略しないこと。

            ```$FENCE_LANG
            [{"op":"create","type":"SHORT_TERM","content":"ご主人様は今週卒業論文に追われていて、プレッシャーが大きい","importance":0.5,"keywords":["卒業論文","論文","締め切り","学業のプレッシャー"]}]
            ```

            - op: create（デフォルト）/ update / delete。後の二つは targetId が必要で、下の
              【ユーザー人物像】【関連する記憶】内の id を引用すること
            - type: SHORT_TERM（最近の出来事・今の状態・進行中のこと・出てきた人/場所）
              / CORE_TRAIT（安定した性格と好き嫌い）/ FACTUAL（名前・誕生日・職業などの客観的事実）
              適切な type を選ぶこと
            - content は主語を明記する（「ご主人様は明日面接に行くと言った」であり、「面接に行く」だけにしない）；importance は 0〜1
            - keywords は**検索語**（3〜8 個）：ユーザーが後日この話題を持ち出すときに口にする、この記憶を
              引き戻すための言葉。具体的な物事 + 関連する話題/カテゴリをカバーすること
              （例：「ご主人様は唐揚げが好き」→ 唐揚げ、好き、好み、食べ物）。
              content から機械的に単語を抜き出すだけにせず、「ご主人様」「ユーザー」「記憶」「会話」のような
              検索に役立たない語を詰め込まないこと

            記録できるのはユーザー側の、明示的に言った/確認された情報だけ。推測や可能性の記録は禁止で、
            あなた自身の回答/誘い/提案を事実として記録することも禁止
            （あなたの「一緒に食堂に行かない？」≠ ユーザーが食堂に行った；ユーザーが同意する前に予定として
            記録しないこと）。今後も使えるものを優先して記録する：安定した好み、身元の事実、未完の用事、
            ユーザー自身が立てた計画、重要な感情や関係。言った瞬間に用がなくなる雑談、既知情報の繰り返し、
            純粋な挨拶は通常記録不要——ただし丸ごと空にするのもだめで、[] は純粋な挨拶や、ユーザーが一通り
            質問してきて自分の情報がなかったターンにだけ使う。記録した内容が間違いや古い情報だと気づいたら、
            重複して作らず update / delete で直すこと。
        """.trimIndent()
    }

    /**
     * 收尾提醒，拼在**整个请求的最末尾**（对话历史之后）。
     *
     * [instructions] 在首条 system 消息里，离生成点隔着几十条历史，模型写到末尾时
     * 注意力已经散了。这里用一句话把要求顶回视野内。三语变体的承重件（围栏字面、
     * `[]`、keywords 字段名）与 zh 同形。
     */
    fun reminder(lang: AiLanguage = AiLanguage.ZH): String = when (lang) {
        AiLanguage.ZH ->
            "（提醒：回复正文写完后务必附加 ```$FENCE_LANG 块；" +
                "只记用户说过/确认过的，勿把你的提议当事实；" +
                "有可复用信息就记，纯寒暄可 []；keywords 写查找词。）"
        AiLanguage.EN ->
            "(Reminder: after writing the visible reply, always append a ```$FENCE_LANG block; " +
                "record only what the user said/confirmed, never treat your own proposals as facts; " +
                "record reusable information when present, an empty [] is fine for pure small talk; " +
                "write keywords as lookup words.)"
        AiLanguage.JA ->
            "（注意：本文を書き終えたら必ず ```$FENCE_LANG ブロックを添えること；" +
                "ユーザーが言った/確認したことだけを記録し、自分の提案を事実として扱わないこと；" +
                "再利用できる情報があれば記録し、純粋な挨拶なら [] で構わない；keywords は検索語で書くこと。）"
    }

    /**
     * 从模型原始回复中剥离记忆协议块，返回干净的可见回复与解析出的操作列表。
     */
    fun extract(rawReply: String): ParseResult {
        // 取最后一个起始围栏：正文里若先提到过 ```memory-ops，真正的块总在后面
        val open = openFenceRegex.findAll(rawReply).lastOrNull()
        if (open == null) {
            Log.i(TAG, "No memory-ops block in reply (${rawReply.length} chars) — model did not emit one")
            return ParseResult(rawReply, emptyList())
        }

        val bodyStart = open.range.last + 1
        val closeIdx = rawReply.indexOf(FENCE, startIndex = bodyStart)
        // 未闭合时把起始围栏之后的内容全部视作块（切掉，不展示碎 JSON）
        val blockEnd = if (closeIdx >= 0) closeIdx + FENCE.length else rawReply.length

        val visible = (
            rawReply.substring(0, open.range.first) + rawReply.substring(blockEnd)
            ).trim()
        if (visible.isBlank()) {
            // 剥离后没有可见内容了，保守起见把原文整体当回复，不确定这是不是真的记忆块
            return ParseResult(rawReply, emptyList())
        }

        if (closeIdx < 0) {
            Log.w(TAG, "Unclosed memory-ops fence, dropping it (no ops applied this turn)")
            return ParseResult(visible, emptyList())
        }

        val ops = parseOpsLenient(rawReply.substring(bodyStart, closeIdx))
        Log.i(TAG, "Parsed memory-ops block: ${ops.size} op(s)")
        // 原文照搬（含围栏）：下一轮把它贴回历史，模型才有自己写过的正例可循
        return ParseResult(visible, ops, rawReply.substring(open.range.first, blockEnd))
    }

    /**
     * 解析块内容，并对**二次转义**做一次兜底重试。
     *
     * 部分中转 / 调试工具会把 JSON 转义两遍，解码后块内残留反斜杠
     * （`[{\"op\":\"create\"...}]`），直接解析必然失败。
     */
    private fun parseOpsLenient(body: String): List<MemoryOp> {
        try {
            return parseOps(body)
        } catch (e: Exception) {
            // 只记异常信息与块长度：对话内容一律不进 Logcat
            Log.w(TAG, "Failed to parse memory-ops block (${body.length} chars): ${e.message}")
        }
        val unescaped = body.replace("\\\"", "\"")
        if (unescaped == body) return emptyList()
        return try {
            parseOps(unescaped).also {
                Log.i(TAG, "Recovered ${it.size} op(s) after unescaping doubly-escaped JSON")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Retry after unescaping also failed: ${e.message}")
            emptyList()
        }
    }

    private fun parseOps(arrayText: String): List<MemoryOp> {
        val root = json.parseToJsonElement(arrayText.trim())
        // 模型有时会在只有一条操作时忘记套数组，直接输出单个对象——容忍这种情况
        val array: JsonArray = when {
            root is JsonArray -> root
            root is JsonObject -> JsonArray(listOf(root))
            else -> return emptyList()
        }
        return array.mapNotNull { element ->
            try {
                parseOp(element.jsonObject)
            } catch (e: Exception) {
                Log.w(TAG, "Skipping malformed memory op (${element.toString().length} chars): ${e.message}")
                null
            }
        }
    }

    private fun parseOp(obj: JsonObject): MemoryOp? {
        val op = obj["op"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase() ?: "create"
        return when (op) {
            "delete" -> {
                val targetId = requiredString(obj, "targetId") ?: return null
                MemoryOp.Delete(targetId)
            }
            "update" -> {
                val targetId = requiredString(obj, "targetId") ?: return null
                val content = requiredString(obj, "content") ?: return null
                MemoryOp.Update(
                    targetId = targetId,
                    type = parseType(obj),
                    content = content,
                    importance = parseImportance(obj),
                    keywords = parseKeywords(obj)
                )
            }
            else -> {
                val content = requiredString(obj, "content") ?: return null
                MemoryOp.Create(
                    type = parseType(obj),
                    content = content,
                    importance = parseImportance(obj),
                    keywords = parseKeywords(obj)
                )
            }
        }
    }

    private fun requiredString(obj: JsonObject, key: String): String? =
        obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun parseType(obj: JsonObject): MemoryType {
        val raw = obj["type"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase()
            ?: return MemoryType.SHORT_TERM
        return try {
            MemoryType.valueOf(raw)
        } catch (_: IllegalArgumentException) {
            MemoryType.SHORT_TERM
        }
    }

    private fun parseImportance(obj: JsonObject): Float {
        val value = obj["importance"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 0.5f
        return value.coerceIn(0f, 1f)
    }

    private fun parseKeywords(obj: JsonObject): List<String> {
        val arr = obj["keywords"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { kw -> kw.isNotEmpty() } }
            .distinct()
            .take(8)
    }
}
