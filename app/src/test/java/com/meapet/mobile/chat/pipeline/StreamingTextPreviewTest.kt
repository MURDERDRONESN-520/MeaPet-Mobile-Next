package com.meapet.mobile.chat.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingTextPreviewTest {
    @Test
    fun `围栏在多个增量中拼接时内部记忆协议也不进入预览`() {
        val published = mutableListOf<String?>()
        var nanos = 0L
        val preview = StreamingTextPreview({ published += it }, { nanos })
        listOf("用户可见的答复", "\n``", "` meM", "ory-", "ops\n", "[{\"content\":\"internal\"}]\n```", "结束").forEach {
            preview.append(it)
            nanos += 100_000_000L
        }
        assertEquals(listOf("用户可见的答复"), published)
        preview.clear()
        assertEquals(listOf("用户可见的答复", null), published)
    }

    @Test
    fun `只有记忆协议正文时不发布预览气泡`() {
        val published = mutableListOf<String?>()
        val preview = StreamingTextPreview({ published += it }, { 0L })
        preview.append("```memory-ops\n[]\n```")
        preview.clear()
        assertTrue(published.isEmpty())
    }
}
