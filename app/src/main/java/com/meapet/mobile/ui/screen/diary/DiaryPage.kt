package com.meapet.mobile.ui.screen.diary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meapet.mobile.R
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
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryPage(
    onBack: () -> Unit,
    /** 「现在写日记」（人裁 2026-11-22）：触发主界面的补记路，本页不自己跑。 */
    onWriteNow: () -> Unit,
    diaryViewModel: DiaryViewModel = viewModel(),
) {
    // 进页刷一遍：当天首次打开时生成器可能刚补记了新篇，VM 是 activity 级的旧实例
    LaunchedEffect(Unit) { diaryViewModel.refresh() }

    val state by diaryViewModel.state.collectAsState()
    val editing = state.editing
    val selected = state.selected
    val ttsPlaying by diaryViewModel.ttsPlaying.collectAsState()
    val writeNowHint by diaryViewModel.writeNowHint.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    UndoSnackbarEffect(
        pending = state.pendingUndo,
        hostState = snackbarHostState,
        onUndo = { diaryViewModel.undo() },
    )

    // 「现在写日记」的一次性回执：Idle/Failed 才有话可说，条子显示完即清
    LaunchedEffect(writeNowHint) {
        val hint = writeNowHint ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(hint)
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
        topBar = {
            when {
                editing != null -> DiaryEditTopBar(
                    enabled = editing.content.isNotBlank(),
                    onCancel = diaryViewModel::cancelEdit,
                    onSave = diaryViewModel::save,
                )

                selected != null -> DiaryDetailTopBar(
                    isPlaying = ttsPlaying,
                    onBack = diaryViewModel::close,
                    onSpeak = diaryViewModel::speak,
                    onStopSpeak = diaryViewModel::stopSpeak,
                    onEdit = diaryViewModel::startEdit,
                    onDelete = diaryViewModel::delete,
                )

                else -> DiaryListTopBar(onBack = onBack, onWriteNow = onWriteNow)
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
                onPrivate = diaryViewModel::updatePrivate,
            )

            selected != null -> DiaryDetail(
                card = selected,
                modifier = Modifier.fillMaxSize().padding(padding),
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
            TextButton(onClick = onWriteNow) {
                Text(stringResource(R.string.diary_write_now))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        ),
    )
}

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
    LazyColumn(modifier = modifier) {
        items(days, key = { it.id }) { card ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(card.id) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = localizedDate(card.date, FormatStyle.MEDIUM),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                val excerpt = card.summary.ifBlank {
                    card.content.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
                }
                if (excerpt.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = excerpt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            HorizontalDivider()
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
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.common_edit),
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.common_delete),
                )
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
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = localizedDate(card.date, FormatStyle.LONG),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        toneLabelRes(card.tone)?.let { res ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(res),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiaryEditTopBar(
    enabled: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    TopAppBar(
        title = { Text(stringResource(R.string.diary_edit_title)) },
        navigationIcon = {
            // 返回箭头即取消：草稿只在编辑态里活着，离开即丢
            IconButton(onClick = onCancel) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.settings_cd_back),
                )
            }
        },
        actions = {
            TextButton(onClick = onSave, enabled = enabled) {
                Text(stringResource(R.string.common_save))
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        ),
    )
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
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = draft.summary,
            onValueChange = onSummary,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.diary_summary_label)) },
            singleLine = true,
        )
        Spacer(Modifier.height(16.dp))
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
                )
                IconButton(onClick = { onRemoveEvent(event.id) }) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.diary_remove_event),
                    )
                }
            }
        }
        TextButton(onClick = onAddEvent) {
            Text(stringResource(R.string.diary_add_event))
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
                    label = {
                        // EDITABLE_TONES 不含 UNKNOWN，标签必在
                        Text(
                            stringResource(toneLabelRes(candidate)!!),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.diary_private),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = stringResource(R.string.diary_private_desc),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = draft.isPrivate, onCheckedChange = onPrivate)
        }
        Spacer(Modifier.height(24.dp))
    }
}
