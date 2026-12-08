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

import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * 知识库**天记录**——出处《集成化本地AI问答解决方案》§2 三类对象里的**对象①「知识卡」**那一族：
 * 命中才注入、参与检索。
 *
 * 落盘形状是人裁折中（2026-11-16，voice 17:38:56）：检索侧要**事件**作单位，
 * 落盘和展示要**天**作单位 ⇒ **以天落盘、记录里带结构化事件列表**，一份真值两个面：
 * - **天的一面 → 展示**：用户看到的是日记（日期抬头、按日倒序、第一人称散文正文）；
 * - **事件的一面 → 检索**：打分、候选清单、top-k、注入都以**事件**为单位——
 *   天记录经 [toEventUnits] 薄投影成 [EventUnit] 再进三腿，下游不感知天记录的存在。
 *
 * 字段归位（同一裁定）：source/origin/status/contentHash/summary/private 属**天**
 * （一次生成共享）；text/occurredAt/tags/hit 埋点属**事件**——top-k 取的是事件，
 * 埋点跟着事件走。事件列表是**同一生成请求的结构化输出**（性质同 tags 抽取），
 * 不存在运行时对已存内容的再切分；事件不单独落盘，从头到尾只有这一份真值。
 *
 * 另两族（②偏好约束、③环境事实）在 MeaPet 里就是现有 memory 那一族（人已裁后续收成「笔记」，
 * 本次不动）。分层判据只有一句，但它必须写在注入处而不是这里：
 * **常驻的那族不许占检索名额，命中那族不许进常驻提示**。两边都注入就是重复注入。
 *
 * 桌面方案里那张表的 `card_form`/`commands`/`steps`/`target_env`/`runnable`/
 * `applies_to_version`/`screenshot_ref`/`cmd_fingerprint`/`pack_version`/`variant`
 * **一律不请进来**——那些是"命令知识"专用的约束，宠物场景请进来就是白扛一堆校验。
 * `dense` 也不在这张表上：端侧向量属于可选升级（人裁 2026-11-15），落地时走旁挂索引
 * （按事件 id 键），不在默认档留一个永远为空的字段。
 */
@Serializable
data class KnowledgeCard(
    val id: String = UUID.randomUUID().toString(),

    /** 所属日期（ISO `yyyy-MM-dd`）。**落盘单位＝天 ⇒ 这就是主键**：一天一条，唯一（[KnowledgeRepository.saveForDate] 强制）。 */
    val date: String,

    /**
     * 散文正文（第一人称日记）。**展示面**读它：API 一次生成、人可改、展示层不做模板拼装。
     * 检索不读它——检索面在 [events] 上。
     */
    val content: String,

    /**
     * 一行摘要，**上下文侧**的东西（人裁 2026-11-16）：同一次生成请求产出、人可改（全部可改）、
     * **不随人改正文重算**——上下文不能直接回流（会自指），要改就人手改。
     * v3 下检索候选清单吃的是事件文本，不再吃它。
     */
    val summary: String = "",

    /**
     * 结构化事件列表——**检索面的真值**。事件不单独落盘（一天 n 个事件都在天记录里）；
     * 事件要 own id：候选清单回查与 hit 埋点都按事件定位。
     */
    val events: List<KnowledgeEvent> = emptyList(),

    /** 这条属于谁、检索排第几（出处里 `source` 回答的就是这个）。 */
    val source: CardSource = CardSource.PET_SELF,

    /** 这条**怎么来的**（`origin` 回答这个）。与 `source` 不重叠，别拿一个字段答两件事。 */
    val origin: CardOrigin = CardOrigin.DAILY_AUTO,

    val status: CardStatus = CardStatus.ACTIVE,

    /** 归一化正文的哈希，用于判重——同一批素材重复生成同一天时必须撞在这里。 */
    val contentHash: String = "",

    /**
     * 默认关（出处 D29 的字段，人裁 2026-11-16 改判：日记**不整体默认排除出导出**，
     * 改成逐条勾选）。勾上的条目导出时排除——过滤挂在 private 的写路径（编辑 UI）。
     */
    val private: Boolean = false,

    val updatedAt: Long = System.currentTimeMillis(),

    /**
     * 当天基调（affection 预留面，人裁 2026-11-20「一般是尽可能预留」）。与生成同一次
     * 请求的结构化输出（同 tags 抽取形状——红线：不存在运行时对已存内容的再判定）。
     * 现在无人消费，检索面不投影它；预留要赶在数据积累前，晚一天就多一天补不回来的数据。
     */
    val tone: DayTone = DayTone.UNKNOWN,

    /**
     * 当天好感度增减 b（人裁 2026-11-26）：与日记同一次生成产出，整数（如 +3 / −1）；
     * 当前累计值 a 存 SettingsManager，靠 `a = a₀ + Σb` 守恒。手工改某天的 b 时 a 同步 Δ。
     * 缺标/非整数落 0（软契约，不烧重试）——与 tone 同口径。
     */
    val affection: Int = 0,

    /**
     * 正文的人改痕迹埋点（预留面，随展示/编辑外壳刀埋，人裁 2026-11-20）：正文最后被
     * 人改动的时刻（epoch 毫秒），**0 = 正文没被人改过**。生成/预制的落库路径不写它；
     * 人改经 [applyHumanEdit] 才置值——摘要/事件/基调等其余字段的人改不埋这里，
     * 这里答的问题始终是「正文还是不是生成时的那篇」。
     */
    val editedAt: Long = 0L,

    /**
     * 正文的人类改前基准：第一次人改时记下的改前全文，此后不再动。改幅（本字段与
     * [content] 的差异）随时可算，不需要存差值。与 [editedAt] 配对：没改过（editedAt=0）
     * 时保持空；老记录（埋点之前落的）首次人改时以当时的内容补作基准——从那一刻起
     * 改幅仍然完整。生成路径不写它。
     */
    val originalContent: String = "",
) {
    /**
     * 天记录 → 事件单元（检索面投影）。**投影不落盘**：[EventUnit] 只活在检索链路里。
     * 事件列表为空的天投不出任何单元——时间窗问到它等于"没记"
     * （无事日该由日记生产者预制一条「今日无事」事件，见 diary 生产者）。
     */
    fun toEventUnits(): List<EventUnit> = events.map { e ->
        EventUnit(id = e.id, date = date, content = e.text, occurredAt = e.occurredAt, tags = e.tags)
    }
}

/**
 * 天记录内的一个**事件**——检索的真正单位（人裁 2026-11-16：「一天不可能只有一个事件」）。
 * 字段归位：text/occurredAt/tags/hit 埋点都在这里，不重复一份在天记录上。
 */
@Serializable
data class KnowledgeEvent(
    /** 事件 own id：候选清单按前缀回查、hit 埋点按它定位，都落在事件上。 */
    val id: String = UUID.randomUUID().toString(),

    /** 事件文本。长度以事件为基准（人裁 2026-11-16：每个事件 < x，一篇日记 = 事件数 n·x）。 */
    val text: String,

    /** 事件发生时刻（epoch 毫秒）。 */
    val occurredAt: Long = 0L,

    /** 人名 / 地点 / 活动关键词：字面路与别名吃它，多跳探测也按它数独立实体。 */
    val tags: List<String> = emptyList(),

    /** 命中埋点：别名覆盖率那条加固（§6.3 第 2 条）将来要吃这两个数。 */
    val lastHitAt: Long = 0L,
    val hitCount: Int = 0,

    /** 活动大类（affection 预留面，同 [KnowledgeCard.tone] 的裁定与红线）。缺标落 [EventActivity.UNKNOWN]。 */
    val activity: EventActivity = EventActivity.UNKNOWN,
)

/**
 * 事件检索单元——天记录的**检索面**投影，**不落盘、不是真值**。
 * 天与事件的分工在这里兑现：id/文本/tags 来自 [KnowledgeEvent]，date 来自所属天。
 * 三腿、双阈值、注入都只认它，不感知天记录——这样"换存储形状"不牵动检索链路。
 */
data class EventUnit(
    val id: String,
    val date: String,
    val content: String,
    val occurredAt: Long = 0L,
    val tags: List<String> = emptyList(),
)

/** 归属与优先级。 */
@Serializable
enum class CardSource { PET_SELF, USER_CARD, PACK }

/** 来源通道。出处只有 `collected`/`refined`/`pasted`/`seed`，`DAILY_AUTO` 是 MeaPet 新增的那一格。 */
@Serializable
enum class CardOrigin { DAILY_AUTO, COLLECTED, REFINED, PASTED, SEED }

/**
 * 生命周期。出处里 `draft` 不参与检索、只有过人工归档确认门才转 `active`，
 * 且 `fit=confirmed` **任何自动路径不得写**（§9.3 / D25 / D29 五条互相咬合）。
 *
 * **`DAILY_AUTO` 是已裁的改判**（人 2026-11-15 裁 B、2026-11-16 补生成通道）：
 * 这类条目落库即 `ACTIVE`，不进确认门。理由必须跟着这两个枚举值走，不能只留在提案文档里——
 * 那五条禁令的射程是「抓来的、云端返回的、替别人编的」，挡不到这一类：
 * **作者是本应用自己、对象是用户本人、素材只在端侧采集与存储；正文生成一次走 API，
 * 且首次出境前弹窗告知**。
 *
 * **`DISCARDED` 已摘除**（人裁 2026-11-21 选A删）：首发格式生而干净，不背兼容包袱——
 * v1.8.0 出厂树里没有这套机制，不存在携带旧状态的存量数据。删除不是状态：日记页删除＝
 * 同 id 覆写为「今日无事」预制，撤销＝同 id 覆写回快照。`DRAFT` 保留：确认门将来若
 * 启用（pack 导入等路径）仍需要它。
 */
@Serializable
enum class CardStatus { DRAFT, ACTIVE }

/**
 * 天记录的基调，affection 将来吃（预留面，人裁 2026-11-20）。
 * [UNKNOWN] 是「没有标注」不是第五种情绪：旧记录迁移、模型漏给、给了不认识的值都落它，
 * 下游统计要拿它排除，别把「不知道」当「平淡」数进去。
 */
@Serializable
enum class DayTone { POSITIVE, NEUTRAL, LOW, MIXED, UNKNOWN }

/** 事件的活动大类，affection 将来吃（预留面，人裁 2026-11-20）。[UNKNOWN] 同 [DayTone]：没标注≠其他。 */
@Serializable
enum class EventActivity { PLAY, MEAL, HEALTH, OUTING, DAILY, OTHER, UNKNOWN }

/**
 * 归一化正文的判重指纹（[KnowledgeCard.contentHash] 的唯一算法）：trim + 压平空白后 SHA-256。
 * 生成器与预制「今日无事」共用这一个定义——判重要撞得在一起，算法就不许有两份。
 */
internal fun knowledgeContentHash(content: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(content.trim().replace(Regex("\\s+"), " ").toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/**
 * 人改正文的唯一写入口（编辑外壳的保存动作走它）：应用正文变更并埋人改痕迹。
 *
 * 埋点判据是**正文变没变**：没变原样返回（改摘要/事件/基调不算改正文，不动埋点）；
 * 变了则 `editedAt=now`，首次人改（基准还空着）把改前全文记进 `originalContent`，
 * 老记录由此从首次编辑起补齐改幅基准。[contentHash] 是生成版的判重指纹，**永不在
 * 人改路径更新**——同一批素材重复生成仍要撞在同一个指纹上。`updatedAt` 由调用方
 * 随 save 一起 copy，这里不代劳（本函数只答「正文与埋点」这一件事）。
 */
fun applyHumanEdit(card: KnowledgeCard, newContent: String, now: Long): KnowledgeCard {
    if (newContent == card.content) return card
    return card.copy(
        content = newContent,
        editedAt = now,
        originalContent = card.originalContent.ifEmpty { card.content },
    )
}
