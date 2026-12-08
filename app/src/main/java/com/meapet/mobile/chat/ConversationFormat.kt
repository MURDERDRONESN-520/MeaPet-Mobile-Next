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

import com.meapet.mobile.dataconv.ConversionStep
import com.meapet.mobile.dataconv.DataConversion
import com.meapet.mobile.dataconv.DataConversionException
import com.meapet.mobile.dataconv.DataFormatRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 会话文件的信封。v1 是裸的 `List<ChatMessage>` 数组，没有任何自我描述；
 * v2 起版本写在**数据本身**里（照 Minecraft Java 的 `dataVersion`），
 * 文件自己说自己是几版，不靠外部清单猜。
 */
@Serializable
data class ConversationEnvelope(
    val dataVersion: Int = ConversationFormat.CURRENT_VERSION,
    /**
     * **上下文起点游标**：从这里往后的消息才发给模型。
     *
     * 它是"发多少"的唯一答案，与"留多少"无关——历史是追加式的，只有人的显式删除会减少它。
     * 游标按批前进（见 `ConversationManager.contextBatch`），这是服务端 prefix cache 唯一的来源：
     * 每轮前进一格的话，前缀每轮都变，缓存全程不命中。
     */
    val contextStart: Int = 0,
    /**
     * **压缩边界**：`/compact` 生成的那条摘要在历史里的 id。
     *
     * 摘要**插在它收拢的那段原文之后、还在上下文里的原文之前**——所以人在列表里从上往下看到的是
     * 三段：被压缩的历史（人可翻、AI 不发）→ 摘要（AI 发、人默认折叠）→ 仍在上下文里的消息（两边都看）。
     * 边界以下不再发给模型；下一次 `/compact` 把边界往前推，**上一段摘要就落到历史那一侧**
     * （人仍翻得到，模型不再带），所以不需要"摘要的摘要"那种再收拢策略。
     *
     * 存 id 而不是存下标：多选删除会让下标整体平移，而 id 找不到时自然退化成"没有边界"。
     */
    val compactSummaryId: String? = null,
    /**
     * 显示锚点：**这条之后**的消息才出现在聊天列表里。null = 从头显示。
     *
     * 它是"清除对话＝清屏"的落点：清屏只移动这个锚点，历史与上下文都不动。
     * 锚点必须是 id 而不是下标——归档切走一段、多选删除几条，都会让下标平移，
     * 而"接着上次的位置"不该因为一次删除就跳到别的地方。
     * 锚点指向的消息找不到时（已被归档或删掉）退化成"从当前片头显示"，
     * 这是可接受的退化：宁可多看见几条，不要看不见正在说的这句。
     */
    val displayAfterId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
)

/**
 * 会话文件比应用新——**拒载，不静默按默认读**。
 *
 * 这条不是保守，是静默降级的后果比拒载严重：`ignoreUnknownKeys` 会把不认识的字段整个丢掉，
 * 于是游标归零，而"游标 0"在语义上等于"把全量历史一次发给模型"。
 * 用户看到的是没报错、成本当场炸、且没有任何地方说明为什么。
 * MC 打开比自已新的世界时选的是拒绝并提示升级，我们照它。
 */
class ConversationTooNewException(val foundVersion: Int) :
    DataConversionException(
        "会话文件版本 $foundVersion 比本应用支持的最高版本 ${ConversationFormat.CURRENT_VERSION} 新，请升级应用后再打开"
    )

/**
 * 会话文件格式与**单向升级链**。
 *
 * 为什么是升级链而不是永久兼容读：兼容读要把 `if (version < n)` 散写进每一个读取点，
 * 等于把同一笔债分摊给所有读者，漏写一处就是静默错读。MC Java 的存档管理走的是另一条：
 * 打开旧世界时跑一条**逐版本前进的单向步骤链**，升级前留一份原始备份，升级后写回新格式，
 * 从此不再认旧格式。这里照这个形状做，`steps` 就是那条链。
 *
 * 每一步只做一件事，且 `from`/`to` 必须相邻——链上出现跳号时宁可当场报错，
 * 也不要"看起来升上去了其实中间那步没跑"。
 */
object ConversationFormat {

    /** v1：裸数组，无版本字段。 */
    const val LEGACY_VERSION = 1

    /** 当前写侧版本（登记表收口，见 [DataFormatRegistry]）。 */
    const val CURRENT_VERSION = DataFormatRegistry.CHAT

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val steps = listOf(
        // v1 的整个文件就是消息数组；包进信封即可，没有别的语义要翻
        DataConversion.wrapIntoEnvelope("messages", to = 2),
    )

    /** 读出来的结果。[fromVersion] 低于当前版本时调用方要把升级结果写回——单向。 */
    class ReadResult(val envelope: ConversationEnvelope, val fromVersion: Int) {
        val needsWriteBack: Boolean get() = fromVersion < CURRENT_VERSION
    }

    /**
     * 解析并升级（判定与推进收在全 app 唯一入口 [DataConversion]，这里只带会话自己的链与信封）。
     *
     * @throws ConversationTooNewException 文件版本比应用新
     * @throws Exception 文本压根不是 JSON（调用方按损坏文件处置，与"太新"是两件事）
     */
    fun read(text: String): ReadResult {
        val element = json.parseToJsonElement(text)
        // 留档与"要不要写回"判断的是**来路**，所以源版本必须在链跑之前扣下来：
        // 跑完再读拿到的永远是当前版本，升级就变成静默的、也不会有备份。
        val fromVersion = DataConversion.detectVersion(element, "会话文件", LEGACY_VERSION)
        if (fromVersion > CURRENT_VERSION) throw ConversationTooNewException(fromVersion)
        val upgraded = DataConversion.forward("会话文件", steps, CURRENT_VERSION, fromVersion, element)
        val envelope = json.decodeFromJsonElement(ConversationEnvelope.serializer(), upgraded)
        return ReadResult(envelope, fromVersion)
    }

    fun write(envelope: ConversationEnvelope): String =
        json.encodeToString(ConversationEnvelope.serializer(), envelope)
}
