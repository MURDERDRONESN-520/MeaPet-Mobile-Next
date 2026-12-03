package com.meapet.mobile.opening

import android.util.Log
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ConversationManager

/** 一次开场白运行的结局（null = 今天不该运行，什么都不弹）。 */
sealed interface OpeningOutcome {
    /** API 产出的开场白，已作为 assistant 角色消息进对话历史。 */
    data class Generated(val text: String) : OpeningOutcome

    /**
     * 生成失败 → 弹本地兜底问好（人裁 2026-12-02「兜底=简单问好、不静默跳过、不给重试按钮」）。
     * 兜底文案不在这里给：生成器跑在无 Compose 的 applicationScope，文案由 UI 侧 stringResource 落。
     * **不进对话历史**——兜底是 UI 兜底，把它塞进历史会让每次失败都在对话里留下一句重复问候。
     */
    data object Fallback : OpeningOutcome

    /** 运行时闸（enabled && notified）未开 → 交回统一知情页（防御路径，新口径下正常走不到）。 */
    data object NeedsAck : OpeningOutcome
}

/**
 * 开场白的编排：守卫（一天一次）→ 聚合注册源 → 生成 → 落对话历史。
 *
 * 与日记补记的关系（人裁 2026-12-02「共用触发时机、两次独立 API 调用」）：调用侧保证
 * 本方法在日记补记 settle **之后**跑，这样 [YesterdayDiarySource] 读得到刚落库的那张卡；
 * 本方法自己不关心日记的成败（失败隔离）。
 */
class OpeningController(
    private val guard: DailyOpeningRunGuard,
    private val registry: OpeningSourceRegistry,
    private val generator: OpeningGenerator,
    private val conversationManager: ConversationManager,
    /** 功能启用真值（运行时闸）：关着不聚合、不请求。 */
    private val enabled: () -> Boolean,
) {
    suspend fun runIfNeeded(): OpeningOutcome? {
        if (!enabled()) return null
        val date = guard.acquireToday() ?: return null

        val material = registry.collect(date)
        return when (val generation = generator.generate(material)) {
            is OpeningGeneration.Generated -> {
                // 角色消息进历史：assistant 天然 isVisibleInUi（ChatMessage.kt），
                // 于是聊天页看得见、后续对话能引用（人裁 2026-12-02 第二轮：不用 ChatRole.system）。
                conversationManager.addMessage(ChatMessage(role = ChatRole.assistant, content = generation.text))
                OpeningOutcome.Generated(generation.text)
            }

            OpeningGeneration.NeedsAck -> OpeningOutcome.NeedsAck

            is OpeningGeneration.Failed -> {
                Log.w(TAG, "开场白生成失败，走兜底问好", generation.error)
                OpeningOutcome.Fallback
            }
        }
    }

    private companion object {
        const val TAG = "OpeningController"
    }
}
