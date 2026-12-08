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

package com.meapet.mobile.ui.screen.diary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
import com.meapet.mobile.diary.DiaryBackfill
import com.meapet.mobile.knowledge.DayTone
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.ui.component.AppSnackbarHost
import com.meapet.mobile.ui.component.UndoSnackbarEffect
import com.meapet.mobile.viewmodel.DiaryEditDraft
import com.meapet.mobile.viewmodel.DiaryViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** 编辑器里可选的四档基调；[DayTone.UNKNOWN] 是「没标注」，不进选择、也不显示徽标。 */
private val EDITABLE_TONES = listOf(DayTone.POSITIVE, DayTone.NEUTRAL, DayTone.LOW, DayTone.MIXED)

/** 详情正文最大宽度：宽屏上不让一行拉成整屏（MD3 阅读列 ≈640dp 量级）。 */
private val DIARY_READ_MAX_WIDTH = 640.dp

private fun toneLabelRes(tone: DayTone): Int? = when (tone) {
    DayTone.POSITIVE -> R.string.diary_tone_positive
    DayTone.NEUTRAL -> R.string.diary_tone_neutral
    DayTone.LOW -> R.string.diary_tone_low
    DayTone.MIXED -> R.string.diary_tone_mixed
    DayTone.UNKNOWN -> null
}

/** ISO `yyyy-MM-dd` → 本地化日期；解析不动（老数据手改坏等）原样回落。 */
private fun localizedDate(isoDate: String, style: FormatStyle): String = try {
    LocalDate.parse(isoDate).format(DateTimeFormatter.ofLocalizedDate(style))
} catch (_: Exception) {
    isoDate
}

/**
 * 日记展示壳：列表 / 详情 / 编辑 三态一页（编辑压在详情上、详情压在列表上）。
 *
 * 三态全由 [DiaryViewModel] 的状态决定——AnimatedContent 切走本页时组合销毁，
 * 选中与编辑草稿都在 VM 里存活，回来不丢。删除走撤销条（软删立即生效，条子只管反悔）。
 *
 * **外观档二（2026-11-22）**：一律 M3 组件形态——列表项 [ListItem]、基调 [AssistChip]、
 * 输入 [OutlinedTextField]、私密行 [ListItem]+`toggleable`、顶栏动作用 [IconButton]。
 * 「现在写日记」放顶栏动作位而非 FAB：删除后回列表时撤销条贴底，FAB 会与它叠在一起、
 * 并把列表压出两套底缝（池项 diary-ui-md3 §1.5 口径调整 A）。
 * 编辑态的「保存/取消」确认位在底部 [BottomAppBar]（同项 #E14）：顶栏只留标题与返回
 * 箭头（返回=取消，同义冗余），MD3 表单的终结动作标准位在底栏。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryPage(
    onBack: () -> Unit,
    /** 「现在写日记」（人裁 2026-11-22）：触发主界面的补记路，本页不自己跑。 */
    onWriteNow: () -> Unit,
    /** 进入独立搜索页（diary-search 多页面入口）。 */
    onOpenSearch: () -> Unit = {},
    diaryViewModel: DiaryViewModel,
) {
    // 进页刷一遍：当天首次打开时生成器可能刚补记了新篇，VM 是 activity 级的旧实例
    LaunchedEffect(Unit) { diaryViewModel.refresh() }

    val state by diaryViewModel.state.collectAsState()
    val editing = state.editing
    val selected = state.selected
    val ttsPlaying by diaryViewModel.ttsPlaying.collectAsState()
    val writeNowHint by diaryViewModel.writeNowHint.collectAsState()
    // 生成开关（unified-ack-gates）：关掉时「现在写日记」置灰（运行时闸本就不发请求，置灰只是眼前可见）
    val generationEnabled by diaryViewModel.generationEnabled.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    UndoSnackbarEffect(
        pending = state.pendingUndo,
        hostState = snackbarHostState,
        onUndo = { diaryViewModel.undo() },
    )

    // 「现在写日记」的一次性回执：Idle/Failed 才有话可说，条子显示完即清。
    // duration 给 Long：这句要人读完才知道下一步，MD3 对带动作/需阅读的提示推荐 Long。
    LaunchedEffect(writeNowHint) {
        val hint = writeNowHint ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(hint, duration = SnackbarDuration.Long)
        diaryViewModel.consumeWriteNowHint()
    }

    // 内层返回优先于 ChatScreen 的整页返回（Compose 后注册者优先）：编辑态回详情、
    // 详情态回列表；列表态不拦截，交给外层回聊天页。否则系统返回键会把编辑草稿
    // 连同人一起甩回聊天页，跳过中间两层。
    BackHandler(enabled = selected != null && editing == null) { diaryViewModel.close() }
    BackHandler(enabled = editing != null) { diaryViewModel.cancelEdit() }

    Scaffold(
        modifier = Modifier.imePadding(),
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        bottomBar = {
            // #E14：编辑态才有底栏；撤销条由 Scaffold 抬到其上方，互不压
            if (editing != null) {
                DiaryEditBottomBar(
                    enabled = editing.content.isNotBlank(),
                    onCancel = diaryViewModel::cancelEdit,
                    onSave = diaryViewModel::save,
                )
            }
        },
        topBar = {
            when {
                editing != null -> DiaryEditTopBar(onCancel = diaryViewModel::cancelEdit)

                selected != null -> DiaryDetailTopBar(
                    isPlaying = ttsPlaying,
                    onBack = diaryViewModel::close,
                    onSpeak = diaryViewModel::speak,
                    onStopSpeak = diaryViewModel::stopSpeak,
                    onEdit = diaryViewModel::startEdit,
                    onDelete = diaryViewModel::delete,
                )

                else -> DiaryListTopBar(
                    onBack = onBack,
                    onWriteNow = onWriteNow,
                    writeNowEnabled = generationEnabled,
                    onOpenSearch = onOpenSearch,
                )
            }
        },
    ) { padding ->
        when {
            editing != null -> DiaryEditor(
                draft = editing,
                modifier = Modifier.fillMaxSize().padding(padding),
                onContent = diaryViewModel::updateContent,
                onSummary = diaryViewModel::updateSummary,
                onEventText = diaryViewModel::updateEventText,
                onAddEvent = diaryViewModel::addEvent,
                onRemoveEvent = diaryViewModel::removeEvent,
                onTone = diaryViewModel::updateTone,
                onAffection = diaryViewModel::updateAffection,
                onPrivate = diaryViewModel::updatePrivate,
            )

            selected != null -> DiaryDetail(
                card = selected,
                modifier = Modifier.fillMaxSize().padding(padding),
                onToneClick = diaryViewModel::startEdit,
            )

            else -> DiaryList(
                days = state.days,
                modifier = Modifier.fillMaxSize().padding(padding),
                onOpen = diaryViewModel::open,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryListTopBar(
    onBack: () -> Unit,
    onWriteNow: () -> Unit,
    /** 日记生成关闭时「现在写日记」置灰（unified-ack-gates）。 */
    writeNowEnabled: Boolean,
    onOpenSearch: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.common_diary)) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.settings_cd_back),
                )
            }
        },
        actions = {
            // 搜索入口：整条可点的独立搜索页入口（不是顶栏角落孤零零图标——调研最该避免的形态）
            IconButton(onClick = onOpenSearch) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = stringResource(R.string.diary_search_entry),
                )
            }
            // MD3 动作槽只放 IconButton（池项 #A1）：文字版「现在写日记」降为图标，
            // contentDescription 仍念原文，读屏不丢这个词
            IconButton(onClick = onWriteNow, enabled = writeNowEnabled) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.diary_write_now),
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        ),
    )
}

/** 日记列表的一行：有内容的天，或连续的空日区间（共 N 天，展开后逐日列出）。 */
internal sealed interface DiaryRow {
    data class Day(val card: KnowledgeCard) : DiaryRow
    data class IdleRange(
        val key: String,
        val days: List<KnowledgeCard>, // 按日期倒序，都是 isIdle
        val start: String, // 较早那天
        val end: String,   // 较晚那天
    ) : DiaryRow
    /** 展开中的加载反馈：给用户明确"正在展开，不是卡死"（等一帧后才真正铺开逐日行）。 */
    data class Loading(val key: String, val count: Int) : DiaryRow
}

/**
 * 把按日倒序的 days 折叠成行：连续空日合成一个 [DiaryRow.IdleRange]，其余原样成 [DiaryRow.Day]。
 * 今天即使空也**不**折叠——"今天空"本身是信息（参照 daylight-calendar show_empty_today）。
 */
internal fun foldDiaryRows(days: List<KnowledgeCard>, today: String): List<DiaryRow> {
    val out = mutableListOf<DiaryRow>()
    var pending = mutableListOf<KnowledgeCard>()
    fun flush() {
        if (pending.isEmpty()) return
        val range = DiaryRow.IdleRange(
            key = "idle:${pending.first().date}:${pending.last().date}",
            days = pending.toList(),
            start = pending.last().date, // pending 倒序，last 是较早
            end = pending.first().date,
        )
        out += range
        pending = mutableListOf()
    }
    for (card in days) {
        if (DiaryBackfill.isIdle(card) && card.date != today) {
            pending += card
        } else {
            flush()
            out += DiaryRow.Day(card)
        }
    }
    flush()
    return out
}

/** 单日行（有内容的天，或空日展开后的逐日项）——列表与展开态共用同一形状。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryDayRow(card: KnowledgeCard, onOpen: (String) -> Unit) {
    val excerpt = card.summary.ifBlank {
        card.content.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
    }
    ListItem(
        headlineContent = {
            Text(text = localizedDate(card.date, FormatStyle.MEDIUM), style = MaterialTheme.typography.titleSmall)
        },
        supportingContent = if (excerpt.isNotBlank()) {
            { Text(text = excerpt, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        } else null,
        modifier = Modifier.clickable { onOpen(card.id) },
        colors = ListItemDefaults.colors(headlineColor = MaterialTheme.colorScheme.onSurfaceVariant),
    )
    HorizontalDivider()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryList(
    days: List<KnowledgeCard>,
    modifier: Modifier = Modifier,
    onOpen: (String) -> Unit,
) {
    if (days.isEmpty()) {
        // 空态：补记当天首次打开自动跑；手动入口在顶栏「现在写日记」，这里不重复放按钮
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.diary_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    // 空日合并：连续"今日无事"压成一行带计数，今天即使空也单独显示（参照 daylight-calendar）。
    // 展开态用 key 集合——一次可展开多个区间，展开中的区间不自动收起（用户在补录时不能被折叠走）。
    val rows = foldDiaryRows(days, LocalDate.now().toString())
    var expanded by remember { mutableStateOf(setOf<String>()) }
    // 交互反馈：点击展开先标 pending → 显示「正在展开 N 天」→ awaitFrame 让反馈画出来 → 再真正展开。
    // 否则同步展开 364 行会占满主线程，用户看到的是"点了没反应"（误判卡死）。
    var pendingExpand by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingExpand) {
        val key = pendingExpand ?: return@LaunchedEffect
        // 让「正在展开」至少可见约 200ms——一帧（16ms）人眼看不见，等于没告诉用户。
        // 用动画时间做节流，期间不阻塞主线程（展开本身仍在这一帧后同步完成）。
        kotlinx.coroutines.delay(200)
        expanded = expanded + key
        pendingExpand = null
    }

    // 把展开的区间平铺成独立 LazyColumn item——只组合可见行，不再一个 item 塞 364 个（根治卡顿）。
    val displayRows = buildList {
        rows.forEach { row ->
            if (row is DiaryRow.IdleRange && row.key in expanded) {
                add(row)
                row.days.forEach { add(DiaryRow.Day(it)) } // 逐日独立行，懒加载
            } else if (row is DiaryRow.IdleRange && row.key == pendingExpand) {
                add(row)
                add(DiaryRow.Loading(row.key, row.days.size))
            } else {
                add(row)
            }
        }
    }

    LazyColumn(modifier = modifier) {
        items(displayRows, key = { row ->
            when (row) {
                is DiaryRow.Day -> "day:" + row.card.id
                is DiaryRow.IdleRange -> "range:" + row.key
                is DiaryRow.Loading -> "loading:" + row.key
            }
        }) { row ->
            when (row) {
                is DiaryRow.Day -> DiaryDayRow(row.card, onOpen)
                is DiaryRow.IdleRange -> {
                    val isOpen = row.key in expanded
                    ListItem(
                        headlineContent = {
                            Text(
                                // 标签按内容命名（NN/g information scent），不是裸箭头
                                text = stringResource(
                                    R.string.diary_idle_range,
                                    localizedDate(row.start, FormatStyle.SHORT),
                                    localizedDate(row.end, FormatStyle.SHORT),
                                    row.days.size,
                                ),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = stringResource(
                                    when {
                                        row.key == pendingExpand -> R.string.diary_idle_loading
                                        isOpen -> R.string.diary_idle_collapse
                                        else -> R.string.diary_idle_expand
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                        modifier = Modifier.clickable {
                            if (isOpen) {
                                expanded = expanded - row.key
                            } else if (row.key != pendingExpand) {
                                pendingExpand = row.key // 收起是同步的（少），展开走异步反馈（多）
                            }
                        },
                        colors = ListItemDefaults.colors(
                            headlineColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                    HorizontalDivider()
                }
                is DiaryRow.Loading -> {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = stringResource(R.string.diary_idle_loading_detail, row.count),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryDetailTopBar(
    isPlaying: Boolean,
    onBack: () -> Unit,
    onSpeak: () -> Unit,
    onStopSpeak: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(stringResource(R.string.common_diary)) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.settings_cd_back),
                )
            }
        },
        actions = {
            IconButton(onClick = if (isPlaying) onStopSpeak else onSpeak) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = stringResource(
                        if (isPlaying) R.string.diary_stop_reading else R.string.diary_read_aloud
                    ),
                )
            }
            // 编辑保留独立图标位：基调 chip 只在有条目标注时出现，而自动生成可能落
            // UNKNOWN（DiaryGenerator.toneOf 的既定回落），chip 不是处处可达的编辑入口
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.common_edit),
                )
            }
            // 删除降权进 ⋮（池项 §1.5 口径调整 B）：破坏性动作与朗读/编辑同排太顺手，
            // ⋮ 多一层点开距离；撤销条行为不变
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.common_more_options),
                )
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.common_delete)) },
                        leadingIcon = {
                            Icon(imageVector = Icons.Filled.Delete, contentDescription = null)
                        },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        ),
    )
}

@Composable
private fun DiaryDetail(
    card: KnowledgeCard,
    modifier: Modifier = Modifier,
    onToneClick: () -> Unit,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
    ) {
        // 阅读列（池项 #C7）：手机 360dp 全宽不受影响，宽屏/平板封顶 640dp 居中
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = DIARY_READ_MAX_WIDTH)
                .align(Alignment.CenterHorizontally)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = localizedDate(card.date, FormatStyle.LONG),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            toneLabelRes(card.tone)?.let { res ->
                Spacer(Modifier.height(4.dp))
                // 基调升 AssistChip（池项 #C8）：可点直达编辑改基调；UNKNOWN 是
                // 「没标注」不是第五种情绪，不显示 chip（KnowledgeCard 既有裁定）
                AssistChip(
                    onClick = onToneClick,
                    label = { Text(stringResource(res)) },
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = card.content,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryEditTopBar(
    onCancel: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.diary_edit_title)) },
        navigationIcon = {
            // 返回箭头即取消：草稿只在编辑态里活着，离开即丢；保存/取消的确认位在底栏
            IconButton(onClick = onCancel) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.settings_cd_back),
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        ),
    )
}

/** 编辑态底栏（池项 #E14）：MD3 表单终结动作的标准位，取消靠左、保存靠右。 */
@Composable
private fun DiaryEditBottomBar(
    enabled: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    BottomAppBar {
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.common_cancel))
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = onSave, enabled = enabled) {
            Text(stringResource(R.string.common_save))
        }
    }
}

/** 编辑页：正文/摘要/事件条目/基调四选/私密开关（照 MemoryEditorDialog 的最小行形状，不做 dialog）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiaryEditor(
    draft: DiaryEditDraft,
    modifier: Modifier = Modifier,
    onContent: (String) -> Unit,
    onSummary: (String) -> Unit,
    onEventText: (String, String) -> Unit,
    onAddEvent: () -> Unit,
    onRemoveEvent: (String) -> Unit,
    onTone: (DayTone) -> Unit,
    onAffection: (String) -> Unit,
    onPrivate: (Boolean) -> Unit,
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = draft.content,
            onValueChange = onContent,
            modifier = Modifier.fillMaxWidth(),
            minLines = 6,
            // 钉 extraSmall=4dp（池项 #D10/待测①）：主题无自定义 Shapes，显式钉死防将来漂移；
            // 颜色一律不传，吃 OutlinedTextFieldDefaults 的主题默认
            shape = MaterialTheme.shapes.extraSmall,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = draft.summary,
            onValueChange = onSummary,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.diary_summary_label)) },
            singleLine = true,
            shape = MaterialTheme.shapes.extraSmall,
        )
        Spacer(Modifier.height(16.dp))
        // 事件组收进 tonal 容器（池项 #D11）：子框与摘要外框从此不同权
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    text = stringResource(R.string.diary_events_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                draft.events.forEach { event ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = event.text,
                            onValueChange = { onEventText(event.id, it) },
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.extraSmall,
                        )
                        IconButton(onClick = { onRemoveEvent(event.id) }) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.diary_remove_event),
                            )
                        }
                    }
                }
                FilledTonalButton(onClick = onAddEvent) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.diary_add_event))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.diary_tone_label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EDITABLE_TONES.forEach { candidate ->
                FilterChip(
                    selected = candidate == draft.tone,
                    onClick = { onTone(candidate) },
                    // M3 1.4 不会自动画选中对勾（池项 #D12，已核 ChipContent 只收 leadingIcon）
                    leadingIcon = if (candidate == draft.tone) {
                        {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        }
                    } else {
                        null
                    },
                    label = {
                        // EDITABLE_TONES 不含 UNKNOWN，标签必在
                        Text(
                            stringResource(toneLabelRes(candidate)!!),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        // 好感度增减 b（人裁 2026-11-26，可人工追溯修改）：当前值 a 在别处显示，
        // 这里改的是"这一天的贡献"，保存时 VM 按 Δ 同步 a（不级联重算）。
        OutlinedTextField(
            // 存原始输入串：允许 "-" / "+" / 空这些中间态，绝不即时 toInt 规范化
            // （那会吃掉负号、把空框强制写 0）。只在保存时解析成整数，解析不出落 0。
            value = draft.affection,
            onValueChange = onAffection,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.diary_affection_label)) },
            supportingText = { Text(stringResource(R.string.diary_affection_desc)) },
            singleLine = true,
            // 文本键盘：Number 键盘在部分 ROM 不显示负号，这里要能输 "-3"。
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            shape = MaterialTheme.shapes.extraSmall,
        )
        Spacer(Modifier.height(12.dp))
        // 私密行升 ListItem+toggleable（池项 #D13/#E13）：整行可点、命中≥48dp，
        // 子 Switch 清语义免得读两遍
        ListItem(
            headlineContent = { Text(stringResource(R.string.diary_private)) },
            supportingContent = { Text(stringResource(R.string.diary_private_desc)) },
            trailingContent = {
                Switch(
                    checked = draft.isPrivate,
                    onCheckedChange = null,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            },
            modifier = Modifier.toggleable(
                value = draft.isPrivate,
                role = Role.Switch,
                onValueChange = onPrivate,
            ),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        Spacer(Modifier.height(24.dp))
    }
}
