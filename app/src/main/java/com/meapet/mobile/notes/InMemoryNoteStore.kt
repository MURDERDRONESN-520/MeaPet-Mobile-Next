package com.meapet.mobile.notes

/** [NoteStore] 的内存实现（单测 / 未接 Room 时的默认）。 */
class InMemoryNoteStore : NoteStore {
    private val items = LinkedHashMap<String, NoteItem>()
    private val lock = Any()

    override suspend fun write(note: NoteItem): NoteItem = synchronized(lock) {
        require(note.content.isNotBlank()) { "内容必填" }
        val saved = if (note.id.isBlank()) note.copy(id = NoteItem.newId()) else note
        if (note.id.isNotBlank()) {
            require(saved.id in items) { "写已有必须指定已存在的 id：${note.id}" }
        }
        items[saved.id] = saved
        saved
    }

    override suspend fun get(id: String): NoteItem? = synchronized(lock) { items[id] }

    override suspend fun all(): List<NoteItem> = synchronized(lock) {
        items.values.sortedBy { it.createdAt }
    }

    override suspend fun delete(id: String) { synchronized(lock) { items.remove(id) } }

    override suspend fun clearAll(): Int = synchronized(lock) {
        val n = items.size
        items.clear()
        n
    }

    override suspend fun search(query: String): List<NoteItem> {
        val notes = all()
        val docs = notes.map { it.id to listOfNotNull(it.content, it.filled, it.category).joinToString(" ") }
        return com.meapet.mobile.knowledge.TextSearch.search(docs, query).map { notes[it.index] }
    }

    override suspend fun inRange(from: Long, to: Long): List<NoteItem> = all().filter {
        (it.remindAt in from..to) || (it.createdAt in from..to)
    }

    override suspend fun byCategory(category: String): List<NoteItem> = all().filter { it.category == category }

    override suspend fun exportText(): String? = synchronized(lock) {
        if (items.isEmpty()) null else NoteSerialization.encode(items.values.toList())
    }

    override suspend fun replaceWith(text: String): List<NoteItem>? = synchronized(lock) {
        val decoded = try { NoteSerialization.decode(text) } catch (e: Exception) { return@synchronized null }
        val previous = items.values.toList()
        items.clear()
        decoded.forEach { items[it.id] = it }
        previous
    }

    override suspend fun restoreAll(items: List<NoteItem>) = synchronized(lock) {
        this@InMemoryNoteStore.items.clear()
        items.forEach { this@InMemoryNoteStore.items[it.id] = it }
    }
}
