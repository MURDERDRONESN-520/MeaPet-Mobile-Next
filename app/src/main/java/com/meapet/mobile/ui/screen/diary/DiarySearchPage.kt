package com.meapet.mobile.ui.screen.diary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.knowledge.DiarySearch
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.viewmodel.DiaryViewModel
import kotlinx.coroutines.delay

/**
 * 日记搜索页（diary-search，独立多页面）。
 *
 * 状态机（调研参照 evidence/diary-search/01）：预输入（最近搜索）→ 输入中（边打边搜+防抖）
 * → 结果（计数/高亮）→ 零结果（恢复路径）。从结果点进详情由调用方处理，查询串保留在本页状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiarySearchPage(
    diaryViewModel: DiaryViewModel,
    onBack: () -> Unit,
    /** 打开某条结果后回日记页详情（由 ChatScreen 切页）。 */
    onOpened: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 进页刷一遍：确保区间展开的虚拟空日卡在 days 里（才能按日期搜到空日）
    LaunchedEffect(Unit) { diaryViewModel.refresh() }

    val uiState by diaryViewModel.state.collectAsState()
    val cards = uiState.days
    var query by remember { mutableStateOf("") }
    var debounced by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(listOf<String>()) }

    // 200ms 防抖：本地边打边搜，但防抖避免每个字符都全表扫（调研 100–300ms 口径）
    LaunchedEffect(query) {
        if (query.isBlank()) { debounced = ""; return@LaunchedEffect }
        delay(200)
        debounced = query
    }

    val results = remember(debounced, cards) {
        if (debounced.isBlank()) emptyList() else DiarySearch.search(cards, debounced)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.diary_search_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
        },
    ) { padding ->
        Column(modifier = modifier.fillMaxSize().padding(padding)) {
            // 搜索框本身在打字时不移动（调研硬要求）
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.diary_search_hint)) },
            )

            when {
                query.isBlank() -> {
                    // 预输入态：最近搜索（无历史时不空屏——给示例提示）
                    if (recent.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.diary_search_recent),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        LazyColumn {
                            items(recent, key = { it }) { item ->
                                ListItem(
                                    headlineContent = { Text(item) },
                                    modifier = Modifier.clickable { query = item },
                                    trailingContent = {
                                        TextButton(onClick = { recent = recent - item }) {
                                            Text(stringResource(R.string.common_delete))
                                        }
                                    },
                                )
                                HorizontalDivider()
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.diary_search_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }

                debounced.isBlank() -> { /* 防抖中：保留上一批结果，不清屏 */ }

                results.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.diary_search_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.diary_search_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }

                else -> {
                    Text(
                        text = stringResource(R.string.diary_search_result_count, results.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    LazyColumn {
                        items(results, key = { it.card.id }) { r ->
                            val label = if (r.isIdle) {
                                stringResource(R.string.diary_search_idle_result, r.card.date)
                            } else {
                                r.card.summary.ifBlank {
                                    r.card.content.lineSequence().firstOrNull { it.isNotBlank() } ?: r.card.date
                                }
                            }
                            ListItem(
                                headlineContent = { Text(r.card.date) },
                                supportingContent = { Text(label, maxLines = 2) },
                                modifier = Modifier.clickable {
                                    // 记录最近搜索（真实提交的查询，不是每个字符）
                                    if (debounced !in recent) recent = (listOf(debounced) + recent).take(8)
                                    diaryViewModel.open(r.card.id)
                                    onOpened()
                                },
                                colors = ListItemDefaults.colors(
                                    headlineColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
