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

package com.meapet.mobile.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.R
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.core.UndoableAction
import com.meapet.mobile.core.undoWindowMs
import com.meapet.mobile.diary.DiaryBackfillOutcome
import com.meapet.mobile.knowledge.CardStatus
import com.meapet.mobile.knowledge.DayTone
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.knowledge.KnowledgeEvent
import com.meapet.mobile.knowledge.applyHumanEdit
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 编辑页一条事件的草稿：`id` 对回原事件（保留 tags 等不进编辑器的字段），新增的现生成。 */
data class DiaryEventDraft(
    val id: String,
    val text: String,
)

/** 编辑页唯一的状态源：save 时整体落地，取消即丢弃。 */
data class DiaryEditDraft(
    val id: String,
    val date: String,
    val content: String,
    val summary: String,
    val events: List<DiaryEventDraft>,
    val tone: DayTone,
    /**
     * 当天好感度增减 b 的**原始输入串**（人裁 2026-11-26）。
     * 必须存字符串而非 Int：用户在输入 "-" / "" / "+" 这些中间态时，
     * 若即时 toIntOrNull() 落 0 会吃掉负号、空框被强制写 0。只在保存时解析成整数。
     */
    val affection: String,
    val isPrivate: Boolean,
)

data class DiaryUiState(
    /** 可检索的天记录（ACTIVE），按日倒序；不滤 private——它只挂导出。 */
    val days: List<KnowledgeCard> = emptyList(),
    val selectedId: String? = null,
    val editing: DiaryEditDraft? = null,
    val pendingUndo: DiaryUndo? = null,
) {
    /** 从 days 按 id 现取：save/delete 后自动跟着新值走，不用另发一条"选中变了"。 */
    val selected: KnowledgeCard? get() = days.firstOrNull { it.id == selectedId }
}

/** 日记页可撤销的破坏性操作（目前只有删除；删除是覆写不是软删，快照仅用于回滚）。 */
sealed interface DiaryUndo : UndoableAction {
    data class Deleted(
        override val id: Long,
        override val deadlineMs: Long,
        override val message: String,
        override val undoLabel: String,
        val snapshot: KnowledgeCard,
    ) : DiaryUndo
}

/**
 * 日记展示壳的 ViewModel：列表 / 详情 / 编辑三态共用一份 [DiaryUiState]。
 *
 * 页面由 AnimatedContent 挂在 Activity 作用域，切走即销毁组合——选中与编辑草稿
 * 存在这里，回来不丢。数据面走 [com.meapet.mobile.knowledge.KnowledgeStore] 的
 * 重嵌包装形态（container.knowledgeStore）：人改的事件文本经重嵌挂点自动更新向量。
 */
class DiaryViewModel(application: Application) : AndroidViewModel(application) {

    private val container = MeaPetApplication.from(application)
    private val knowledgeStore = container.knowledgeStore
    private val ttsManager get() = container.ttsManager

    /** 好感度守恒（人裁 2026-11-26）：改卡时按 b 的增量同步当前值 a，饱和加法在 Manager 里。 */
    private suspend fun adjustAffection(delta: Int) {
        if (delta != 0) container.settingsManager.adjustAffection(delta)
    }

    private val _state = MutableStateFlow(DiaryUiState())
    val state: StateFlow<DiaryUiState> = _state.asStateFlow()

    /** 朗读按钮的播放态（直接透出 TtsManager 的流，页面只管收集）。 */
    val ttsPlaying: StateFlow<Boolean> get() = ttsManager.isPlaying

    /** 「现在写日记」的一次性回执（字符串已就地解析，条子直接显示）；null = 无话可说。 */
    private val _writeNowHint = MutableStateFlow<String?>(null)
    val writeNowHint: StateFlow<String?> = _writeNowHint.asStateFlow()

    /**
     * 日记生成是否启用（unified-ack-gates：AckGate.DIARY 的 enabled 真值）。
     * 关掉时日记页顶栏的「现在写日记」置灰——运行时闸（AppContainer.diaryGenerator）本就
     * 不发请求，置灰只是眼前可见，不是闸本体。
     */
    val generationEnabled: StateFlow<Boolean> =
        container.settingsManager.enableDiaryGenerationFlow.stateIn(
            viewModelScope, SharingStarted.WhileSubscribed(5_000), true,
        )

    private var undoSeq = 0L
    private var undoTimer: Job? = null
    private val undoWindow: Long by lazy { undoWindowMs(getApplication()) }

    init {
        refresh()
    }

    /** 从库里拉一遍可检索的天记录并按日倒序。ISO 定长日期字典序即时间序。 */
    fun refresh() {
        viewModelScope.launch {
            // 真实卡 + 空日区间的虚拟卡（区间只存 start/end，不落完整卡——真省存储）。
            // 虚拟卡 id 用 idle: 前缀，content 复用预制字面，UI 的 foldDiaryRows 照旧识别合并。
            val real = knowledgeStore.retrievable()
            val virtual: List<com.meapet.mobile.knowledge.KnowledgeCard> =
                container.idleDayRanges().flatMap { (start, end) ->
                    generateSequence(java.time.LocalDate.parse(start)) { it.plusDays(1) }
                        .takeWhile { !it.isAfter(java.time.LocalDate.parse(end)) }
                        .map { d ->
                            com.meapet.mobile.knowledge.KnowledgeCard(
                                id = "idle:$d",
                                date = d.toString(),
                                content = com.meapet.mobile.diary.DiaryBackfill.IDLE_PROSE,
                                summary = com.meapet.mobile.diary.DiaryBackfill.IDLE_SUMMARY,
                            )
                        }.toList()
                }
            val days = (real + virtual).sortedByDescending { it.date }
            _state.update { it.copy(days = days) }
            // DEBUG 诊断：Room 活连接直读真值（解决"UI 两段 vs pull 库一段"的读库可信度问题）
            container.dumpIdleStateDebug("refresh@${System.currentTimeMillis()}")
        }
    }

    /** 条子显示完（或页面丢弃）后清掉，一次性语义。 */
    fun consumeWriteNowHint() {
        _writeNowHint.value = null
    }

    /**
     * 「现在写日记」跑完的回执（主界面跑批，收场叫这里）：列表刷新 + Idle/Failed 的
     * 短提示。Done 由强等待弹窗收场、NeedsAck 由确认弹窗接手，都无话可说。
     */
    fun onWriteNowFinished(outcome: DiaryBackfillOutcome) {
        refresh()
        _writeNowHint.value = when (outcome) {
            is DiaryBackfillOutcome.Idle -> text(R.string.diary_write_now_uptodate)
            is DiaryBackfillOutcome.Failed -> text(R.string.diary_write_now_failed)
            DiaryBackfillOutcome.NeedsAck -> null
            is DiaryBackfillOutcome.Done -> null
        }
    }

    /** 打开详情；设置里开了「默认朗读」就顺手把整篇读出来。 */
    fun open(id: String) {
        val card = _state.value.days.firstOrNull { it.id == id } ?: return
        _state.update { it.copy(selectedId = id) }
        viewModelScope.launch {
            if (container.settingsManager.isTtsDiaryAutoRead()) {
                ttsManager.speakLongText(card.content, stripParentheses = true)
            }
        }
    }

    /** 回列表：停掉还在播的朗读——读的是详情页那篇，人走了别继续。 */
    fun close() {
        ttsManager.stop()
        _state.update { it.copy(selectedId = null) }
    }

    fun startEdit() {
        val card = _state.value.selected ?: return
        ttsManager.stop()
        _state.update {
            it.copy(
                editing = DiaryEditDraft(
                    id = card.id,
                    date = card.date,
                    content = card.content,
                    summary = card.summary,
                    events = card.events.map { e -> DiaryEventDraft(e.id, e.text) },
                    tone = card.tone,
                    affection = card.affection.toString(),
                    isPrivate = card.private,
                ),
            )
        }
    }

    fun cancelEdit() {
        _state.update { it.copy(editing = null) }
    }

    fun updateContent(value: String) = updateEditing { it.copy(content = value) }

    fun updateSummary(value: String) = updateEditing { it.copy(summary = value) }

    fun updateTone(value: DayTone) = updateEditing { it.copy(tone = value) }
    fun updateAffection(value: String) = updateEditing { it.copy(affection = value) }

    fun updatePrivate(value: Boolean) = updateEditing { it.copy(isPrivate = value) }

    fun updateEventText(eventId: String, value: String) = updateEditing { draft ->
        draft.copy(events = draft.events.map { if (it.id == eventId) it.copy(text = value) else it })
    }

    fun addEvent() = updateEditing { draft ->
        draft.copy(events = draft.events + DiaryEventDraft(UUID.randomUUID().toString(), ""))
    }

    fun removeEvent(eventId: String) = updateEditing { draft ->
        draft.copy(events = draft.events.filterNot { it.id == eventId })
    }

    /**
     * 保存编辑：正文走 [applyHumanEdit]（变了才埋人改痕迹），其余字段直接覆盖；
     * 空文本的事件行落盘前丢弃——空事件进检索面是噪音。
     */
    fun save() {
        val draft = _state.value.editing ?: return
        val original = _state.value.days.firstOrNull { it.id == draft.id } ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val card = applyHumanEdit(original, draft.content, now)
                .copy(
                    summary = draft.summary.trim(),
                    events = draft.events
                        .map { e ->
                            // 原 id 对回原事件保留 tags/occurredAt/hit 埋点；新增的按缺省起
                            original.events.firstOrNull { it.id == e.id }
                                ?.copy(text = e.text.trim())
                                ?: KnowledgeEvent(id = e.id, text = e.text.trim())
                        }
                        .filter { it.text.isNotBlank() },
                    tone = draft.tone,
                    affection = draft.affection.trim().toIntOrNull() ?: 0,
                    private = draft.isPrivate,
                    updatedAt = now,
                )
            // 守恒（人裁 2026-11-26）：改某天 b 时 a 同步 Δ=b_new−b_old，O(1) 不级联重算。
            // 虚拟空日的 original 是 b=0，补录即 Δ=b_new。
            adjustAffection(card.affection - original.affection)
            if (original.id.startsWith("idle:")) {
                // 虚拟空日首次补录：从未事区间移除该日（拆段）并真正建卡——这一步才落存储。
                // 强制 editedAt=now：即使正文恰好没改（content 仍是"今日无事。"）也要标记为
                // 已触碰，否则下次冷启动 compactIdleCardsIntoRanges 会把它当空卡回收、
                // 区间重叠写回（真机踩过：补录后冷启动计数从 364 变 368）。
                container.materializeIdleDay(
                    card.copy(id = java.util.UUID.randomUUID().toString(), editedAt = now)
                )
            } else {
                knowledgeStore.save(card)
            }
            _state.update { it.copy(editing = null) }
            refresh()
        }
    }

    /**
     * 删除当天日记＝原地覆写成「今日无事」（人裁 2026-11-20）：删的是记忆，原内容
     * 覆写即毁、不留盘，还原能力只有撤销窗口里的内存快照（窗口过快照弃，不设恢复
     * 入口）；记录身份随天位不随内容——覆写沿用原 id，同一天永远同一身份，列表
     * 马上回到"天天都有记录"的形状。
     */
    fun delete() {
        val card = _state.value.selected ?: return
        viewModelScope.launch {
            val replacement = container.diaryBackfill.idleDayRecord(LocalDate.parse(card.date))
                .copy(id = card.id)
            // 守恒：删掉这张卡，它的 b 随之消失 ⇒ a -= b（人裁 2026-11-26）。
            adjustAffection(-card.affection)
            knowledgeStore.save(replacement)
            ttsManager.stop()
            _state.update { it.copy(selectedId = null) }
            refresh()
            beginUndo(
                DiaryUndo.Deleted(
                    id = ++undoSeq,
                    deadlineMs = SystemClock.elapsedRealtime() + undoWindow,
                    message = text(R.string.diary_deleted_fmt, localizedDate(card.date)),
                    undoLabel = text(R.string.common_undo),
                    snapshot = card,
                ),
            )
        }
    }

    /**
     * 撤销删除：快照原样装回（含人改痕迹）。顶替沿用原 id，同 id 覆写即同时完成
     * 「撤掉顶替」，窗口内同日永远只有一行。
     */
    fun undo() {
        val undo = _state.value.pendingUndo as? DiaryUndo.Deleted ?: return
        undoTimer?.cancel()
        _state.update { it.copy(pendingUndo = null) }
        viewModelScope.launch {
            // 守恒：撤销删除＝把快照的 b 装回 ⇒ a += b（人裁 2026-11-26）。
            adjustAffection(undo.snapshot.affection)
            knowledgeStore.save(undo.snapshot.copy(status = CardStatus.ACTIVE))
            refresh()
        }
    }

    /** 详情页朗读按钮：整篇读出（长文分段链播）。 */
    fun speak() {
        val card = _state.value.selected ?: return
        ttsManager.speakLongText(card.content, stripParentheses = true)
    }

    fun stopSpeak() {
        ttsManager.stop()
    }

    private inline fun updateEditing(transform: (DiaryEditDraft) -> DiaryEditDraft) {
        _state.update { s -> s.editing?.let { s.copy(editing = transform(it)) } ?: s }
    }

    private fun beginUndo(undo: DiaryUndo) {
        undoTimer?.cancel()
        _state.update { it.copy(pendingUndo = undo) }
        undoTimer = viewModelScope.launch {
            delay((undo.deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
            // 只结算自己这一代：期间可能已被更新的操作顶掉
            if (_state.value.pendingUndo?.id == undo.id) {
                _state.update { it.copy(pendingUndo = null) }
            }
        }
    }

    /** 用户可见回执统一走 Application 的资源（per-app locale 在 AppLocales 里已接好）。 */
    private fun text(res: Int, vararg args: Any?): String =
        if (args.isEmpty()) getApplication<Application>().getString(res)
        else getApplication<Application>().getString(res, *args)

    private fun localizedDate(isoDate: String): String = try {
        LocalDate.parse(isoDate).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
    } catch (_: Exception) {
        isoDate
    }
}
