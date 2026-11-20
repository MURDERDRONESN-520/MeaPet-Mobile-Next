package com.meapet.mobile.knowledge

/**
 * 知识库存储契约（2026-11-18 起两个实现）：
 * - [com.meapet.mobile.knowledge.KnowledgeRepository]：JSON 文件形态（留作原名），迁移读源与既有测试的基座；
 * - [com.meapet.mobile.db.RoomKnowledgeStore]：SQLite（Room）形态，生产接线。
 *
 * 契约要点（两个实现都必须守住，否则上层语义会裂）：
 * - **读的方法碰到磁盘还不认识的数据，必须先把它并进来再回答**（JSON 形态是惰性
 *   `ensureLoadedLocked`，库形态是首访迁移）；
 * - **落盘单位＝天**（v3 人裁 2026-11-16）：一天一条天记录，`date` 是逻辑主键，
 *   事件列表住在天记录里不单独落盘；[saveForDate] 按 `date` 命中整条替换，不看 id；
 * - 软删除是打 [CardStatus.DISCARDED] 标不是物理删——检索面立即消失，历史保留；
 * - [replaceWith] 是导入语义：**先校验后替换**，解不动就原样返回 null 且一个字节都不动；
 *   校验通过后整体替换，返回替换前真正在用的那份，供 [restoreAll] 回滚；
 * - [exportText] 是生成式导出：现算当前版本明文 JSON，不是回读盘上文件字节；
 * - [hasCipherStoredData] 回答的是「盘上的数据是不是密文形态」，**不看钥匙此刻在不在**。
 */
interface KnowledgeStore {

    /** 参与检索的天记录（`DISCARDED` 永不出现；`DRAFT` 只在显式要的时候出现）。 */
    suspend fun retrievable(): List<KnowledgeCard>

    /** 全部天记录（含 `DISCARDED`/`DRAFT`），「全部」列表与补记锚点用。 */
    suspend fun all(): List<KnowledgeCard>

    /** 按 id 查天记录。 */
    suspend fun findById(id: String): KnowledgeCard?

    /**
     * 按日取天记录（日记列表与「补记今天有没有写过」都走它）。
     * `DISCARDED` 的不算存在——同一天废掉重写后，byDate 要看到新的那条。
     */
    suspend fun byDate(isoDate: String): KnowledgeCard?

    /** 时间主路的过滤窗口：`[fromInclusive, toInclusive]`，两端都是 ISO 日期，按日升序。 */
    suspend fun inDateRange(fromInclusive: String, toInclusive: String): List<KnowledgeCard>

    /** 直接落一条（编辑器改写正文、导入整库都走它）；同一 id 是覆盖语义。 */
    suspend fun save(card: KnowledgeCard)

    /**
     * 按日保存：`date` 命中就整条替换（不看 id）。生成器一天只产一条，
     * 重跑/重生成不会把同一天叠成两条；返回被换下的旧记录，供上层判断「今天已有」。
     */
    suspend fun saveForDate(card: KnowledgeCard): KnowledgeCard?

    /** 软删除：打 `DISCARDED` 保留原记录，检索面立即消失，用户可从「全部」里看见。 */
    suspend fun discard(id: String)

    /**
     * 物理删除：行从盘上消失，不留 `DISCARDED` 痕（与 [discard] 相对）。
     * 给「删的是记忆」的删除侧用——存储层不提供还原能力，上层要撤销就得自带快照。
     */
    suspend fun remove(id: String)

    /**
     * 命中埋点：落**事件**上（事件自带 id，按事件定位）。
     * 不 bump 天记录的 `updatedAt`——埋点是检索元数据，不是内容变更。
     */
    suspend fun touchEventHit(eventId: String, nowMs: Long)

    /**
     * 导入用：整体替换，成功返回**被替换掉的原内容**（调用方拿它回滚）。
     * 返回 null = 包内文本解不动，此时什么都没动。
     */
    suspend fun replaceWith(text: String): List<KnowledgeCard>?

    /** 回滚用：把 [replaceWith] 交还原样装回。 */
    suspend fun restoreAll(items: List<KnowledgeCard>)

    /** 启动预热用；任何公共方法都会先惰性加载/迁移，所以这只是提前触发同一逻辑。 */
    suspend fun loadFromDisk()

    /**
     * 导出用：当前天记录清单的**明文 JSON**（磁盘形态与本方法无关）。
     * 没有可导出内容返回 null；密钥打不开当场抛
     * [com.meapet.mobile.security.KeyUnavailableException]。
     */
    suspend fun exportText(): String?

    /** 本店管理的数据在盘上是否处于密文形态（「密钥丢了还有密文」警示用，不看钥匙在不在）。 */
    fun hasCipherStoredData(): Boolean
}
