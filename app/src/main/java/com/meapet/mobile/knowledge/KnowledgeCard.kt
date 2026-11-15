package com.meapet.mobile.knowledge

import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * 知识库条目——出处《集成化本地AI问答解决方案》§2 三类对象里的**对象①「知识卡」**那一族：
 * 命中才注入、参与检索。
 *
 * 另两族（②偏好约束、③环境事实）在 MeaPet 里就是现有 memory 那一族（人已裁后续收成「笔记」，
 * 本次不动）。分层判据只有一句，但它必须写在注入处而不是这里：
 * **常驻的那族不许占检索名额，命中那族不许进常驻提示**。两边都注入就是重复注入。
 *
 * 桌面方案里那张表的 `card_form`/`commands`/`steps`/`target_env`/`runnable`/
 * `applies_to_version`/`screenshot_ref`/`cmd_fingerprint`/`pack_version`/`variant`
 * **一律不请进来**——那些是"命令知识"专用的约束，宠物场景请进来就是白扛一堆校验。
 * `dense` 也不在这张表上：端侧向量属于可选升级（人裁 2026-11-15），落地时走旁挂索引，
 * 不在默认档留一个永远为空的字段。
 */
@Serializable
data class KnowledgeCard(
    val id: String = UUID.randomUUID().toString(),

    /** 检索与注入用的正文。人工分块口径（§9.1）下它是**唯一可编辑内容**。 */
    val content: String,

    /**
     * 一行摘要。默认档"模型逐条翻候选清单"喂给模型的是它，不是整篇正文——
     * 365 条正文全塞进去会把这次检索调用变成一次长文阅读。
     */
    val summary: String = "",

    /** 所属日期（ISO `yyyy-MM-dd`）。按日条目（日记）的唯一键；非按日条目为 null。 */
    val date: String? = null,

    /** 事件发生时刻（epoch 毫秒）。时间主路按它过滤，`date` 是它的分组键。 */
    val occurredAt: Long = 0L,

    /** 这条属于谁、检索排第几（出处里 `source` 回答的就是这个）。 */
    val source: CardSource = CardSource.PET_SELF,

    /** 这条**怎么来的**（`origin` 回答这个）。与 `source` 不重叠，别拿一个字段答两件事。 */
    val origin: CardOrigin = CardOrigin.DAILY_AUTO,

    val status: CardStatus = CardStatus.ACTIVE,

    /** 人名 / 地点 / 活动关键词：字面路与别名吃它，多跳探测也按它数独立实体。 */
    val tags: List<String> = emptyList(),

    /** 归一化正文的哈希，用于判重——同一批素材重复生成同一天时必须撞在这里。 */
    val contentHash: String = "",

    /** 命中埋点：别名覆盖率那条加固（§6.3 第 2 条）将来要吃这两个数。 */
    val lastHitAt: Long = 0L,
    val hitCount: Int = 0,

    /** 默认关（出处 D29）。宠物事件天然敏感，导出时默认排除——这条在桌宠上比在桌面更重要。 */
    val private: Boolean = false,

    val updatedAt: Long = System.currentTimeMillis(),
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
 * 那五条禁令防的是「抓来的、云端返回的、替别人编的」，射程本来就不该盖到
 * 「本应用自己写的、关于用户本人的、素材只在端侧采集与存储的」当日事件上。
 * 唯一的例外是正文生成那一步走 API 且首次出境前弹窗告知，所以旧表述「全程不出端」已作废。
 */
@Serializable
enum class CardStatus { DRAFT, ACTIVE, DISCARDED }
