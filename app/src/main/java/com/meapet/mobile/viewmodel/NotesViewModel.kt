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

    /** 语义检索（不可用/无命中返回空）；UI 与关键词结果并列展示。 */
    suspend fun semanticSearch(query: String): List<Pair<NoteItem, Float>> =
        semanticSearch?.search(query).orEmpty()
}
