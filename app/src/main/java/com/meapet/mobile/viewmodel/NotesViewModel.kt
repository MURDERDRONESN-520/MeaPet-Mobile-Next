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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meapet.mobile.notes.NoteItem
import com.meapet.mobile.notes.NoteStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 记事本页的 VM：承载 suspend 写入（Composable 回调不直接碰 store）。 */
class NotesViewModel(
    private val store: NoteStore,
    private val semanticSearch: com.meapet.mobile.notes.NoteSemanticSearch? = null,
) : ViewModel() {
    private val _notes = MutableStateFlow<List<NoteItem>>(emptyList())
    val notes: StateFlow<List<NoteItem>> = _notes.asStateFlow()

    init { reload() }

    fun reload() = viewModelScope.launch { _notes.value = store.all() }

    fun create(content: String, kind: NoteItem.Kind, remindAt: Long?, category: String?) = viewModelScope.launch {
        store.write(NoteItem(id = "", content = content.trim(), kind = kind, remindAt = remindAt, category = category?.takeIf { it.isNotBlank() }))
        reload()
    }

    fun update(note: NoteItem) = viewModelScope.launch { store.write(note); reload() }

    fun toggleBool(note: NoteItem) {
        if (note.kind == NoteItem.Kind.BOOLEAN) update(note.copy(done = !note.done))
    }
    fun fill(note: NoteItem, text: String) = update(note.copy(filled = text))
    fun delete(id: String) = viewModelScope.launch { store.delete(id); reload() }

    suspend fun search(query: String): List<NoteItem> = store.search(query)

    /**
     * 语义检索（不可用/无命中返回空 hits）；UI 与关键词结果并列展示。
     *  A8：路运行时故障不炸这里——照样降级关键词。fault 供 UI 显示，判语在 UI 侧用现成资源拼。
     */
    suspend fun semanticSearchResult(query: String): com.meapet.mobile.notes.NoteSemanticSearch.SearchResult =
        semanticSearch?.search(query)
            ?: com.meapet.mobile.notes.NoteSemanticSearch.SearchResult(emptyList())

    /** 兼容旧调用形状：只要 hits 时沿用；notes 页搜索框已改用 [semanticSearchResult] 取 fault。 */
    suspend fun semanticSearch(query: String): List<Pair<NoteItem, Float>> =
        semanticSearchResult(query).hits
}
