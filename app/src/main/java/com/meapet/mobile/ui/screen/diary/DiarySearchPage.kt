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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.knowledge.DiarySearch
import com.meapet.mobile.knowledge.DiarySearchHistory
import com.meapet.mobile.knowledge.KnowledgeCard
import com.meapet.mobile.settings.DiarySearchHistoryStore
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
    val context = LocalContext.current
    val historyStore = remember { DiarySearchHistoryStore(context) }
    var query by remember { mutableStateOf("") }
    var debounced by remember { mutableStateOf("") }
    // 搜索历史（diary-recent-search）：进页从持久化读出，不再是 remember 空列表
    var recent by remember { mutableStateOf(historyStore.load()) }

    /** 提交查询时记录 query 词（非点结果时），立即落盘。 */
    fun recordQuery(q: String) {
        val next = DiarySearchHistory.record(recent, q)
        recent = next
        historyStore.save(next)
    }

    // 退出即搜索（人裁 2026-12-06）：边打边搜下用户没有「按搜索」动作，IME onSearch 几乎不触发。
    // 离开搜索页（顶栏返回 / 点结果 / 系统返回键——系统返回键由 ChatScreen.BackHandler 直接切页、
    // 绕过本页回调）时，把当前 query 记为一次搜索。用 rememberUpdatedState 拿 dispose 时刻最新值；
    // 从 store 读磁盘现值再 record，避免闭包捕获旧 recent。
    val currentQuery by rememberUpdatedState(query)
    DisposableEffect(Unit) {
        onDispose {
            val q = currentQuery.trim()
            if (q.isNotEmpty()) {
                historyStore.save(DiarySearchHistory.record(historyStore.load(), q))
            }
        }
    }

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
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { recordQuery(query) }),
            )

            when {
                query.isBlank() -> {
                    // 预输入态：搜索历史气泡（diary-recent-search，专有名词范式——
                    // 查询词以气泡记录、点击回填即搜、可单删/全清；不落盘搜索结果）
                    if (recent.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.diary_search_recent),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                recent = emptyList()
                                historyStore.save(emptyList())
                            }) {
                                Text(stringResource(R.string.diary_search_history_clear))
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            recent.forEach { item ->
                                AssistChip(
                                    onClick = {
                                        recordQuery(item) // 复用即最近使用，提到最前；回填触发防抖搜索
                                        query = item
                                    },
                                    label = { Text(item) },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = {
                                                val next = DiarySearchHistory.remove(recent, item)
                                                recent = next
                                                historyStore.save(next)
                                            },
                                            modifier = Modifier.size(20.dp),
                                        ) {
                                            Icon(
                                                Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.diary_search_history_remove),
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    },
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.diary_search_history_sample),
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
                                    // 不在这里记录——离页时 DisposableEffect.onDispose 统一记「退出即搜索」
                                    // （覆盖系统返回键等绕过本回调的路径），避免同一查询写两遍。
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
