package com.meapet.mobile.diary

import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.memory.MemoryRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 日记素材采集器（第一版两路：聊天历史 + 记忆）。
 *
 * - **聊天路**：活动历史 + 归档片全量扫，按日过滤。「清除对话＝清屏不清历史」的裁定
 *   在这里兑现成素材语义：被清屏的、被归档的段落照样是那天发生过的事。
 *   识屏注入消息（injected）按裁定**需要含**——「日记的作用就是把动辄几百行的信息
 *   总结为大概的事件」（voice 03:33:40）；识屏文本与交互流水的独立两路留给素材路⑤。
 * - **记忆路**：当天**形成**的记忆条目（`createdAt` 落在当天）。上个月形成、今天才被
 *   想起的不是今天的事；今天形成的短期记忆是。
 * - **不进素材的三类**：system 消息（不是对话）、发送失败（桌宠没收到，没经历过）、
 *   /compact 摘要（它讲的是更早的天，挂在哪天就冒充哪天的事）。
 *
 * 采集是**忠实取证**，不做重要度筛选——「不能含有不重要的」管的是日记成品，
 * 由生成请求的指示把关（voice 03:33:40）；素材这边筛错了就永远找不回来。
 */
class DiaryMaterialCollector(
    private val conversationManager: ConversationManager?,
    private val memoryRepository: MemoryRepository?,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    /** 取集一天的素材。两个来源都可以缺（没接的路线照空算，不抛）。 */
    suspend fun collect(day: LocalDate): DiaryMaterial {
        val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        val chat = conversationManager?.let { cm ->
            (cm.getMessages() + cm.loadArchivedPool())
                .distinctBy { it.id }
                .filter { it.timestamp >= from && it.timestamp < to && isMaterial(it) }
                .sortedBy { it.timestamp }
                // fromUser＝主人亲口：injected 消息在会话里也是 user 角色，
                // 但那是应用替用户塞的屏上内容，不是主人说的话，得在这里拆开
                .map { DiaryChatEntry(it.timestamp, it.isUser && !it.injected, it.injected, it.content) }
        }.orEmpty()

        val memories = memoryRepository?.getAll()
            ?.filter { it.createdAt >= from && it.createdAt < to }
            ?.sortedBy { it.createdAt }
            ?.map { it.content }
            .orEmpty()

        return DiaryMaterial(day, chat, memories)
    }

    /**
     * 最早有素材的那天（两源全空 = null）。空库补写的初始化起点从它定起——
     * 「只此一次的初始化」要从最早的历史补起，光靠逐日 collect 探不到头在哪。
     */
    suspend fun firstMaterialDay(): LocalDate? {
        val chatEarliest = conversationManager?.let { cm ->
            (cm.getMessages() + cm.loadArchivedPool())
                .distinctBy { it.id }
                .filter(::isMaterial)
                .minOfOrNull { it.timestamp }
        }
        val memoryEarliest = memoryRepository?.getAll()?.minOfOrNull { it.createdAt }
        val earliest = listOfNotNull(chatEarliest, memoryEarliest).minOrNull() ?: return null
        return Instant.ofEpochMilli(earliest).atZone(zone).toLocalDate()
    }

    private fun isMaterial(m: ChatMessage): Boolean = when {
        m.role == ChatRole.system -> false
        m.failed -> false
        m.summary -> false
        else -> true
    }
}
