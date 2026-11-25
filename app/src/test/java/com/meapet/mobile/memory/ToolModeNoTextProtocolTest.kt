package com.meapet.mobile.memory

import com.meapet.mobile.config.AppConfig
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * B 组（llz e165004）：工具模式下 buildContext 不注入文本记忆协议，
 * 但人设与相关回忆保留——避免「围栏块」与「工具调用」两套写记忆协议竞争。
 */
class ToolModeNoTextProtocolTest {

    private fun manager(): MemoryManager {
        val settings = mock<SettingsManager>().also {
            whenever(it.isMemoryEnabled()).thenReturn(true)
            whenever(it.getSummaryInterval()).thenReturn(10)
        }
        val repo = mock<MemoryRepository>().also {
            wheneverBlockingRepo(it)
        }
        return MemoryManager(service = mock(), repository = repo, settingsManager = settings, config = AppConfig.DEFAULT)
    }

    private fun wheneverBlockingRepo(repo: MemoryRepository) {
        org.mockito.kotlin.wheneverBlocking { repo.getPersonaFacts(org.mockito.kotlin.any()) }
            .thenReturn(listOf(MemoryItem(id = "p1", content = "喜欢下雨天", type = MemoryType.CORE_TRAIT)))
        org.mockito.kotlin.wheneverBlocking { repo.getRelevant(org.mockito.kotlin.any(), org.mockito.kotlin.any()) }
            .thenReturn(emptyList())
    }

    @Test
    fun `默认模式注入文本协议`() = runTest {
        val ctx = manager().buildContext("你好")

        assertTrue("默认应含协议说明", ctx.stable.contains(MemoryOpsProtocol.instructions().take(12)))
        assertTrue("默认应含协议提醒", ctx.tail.contains(MemoryOpsProtocol.reminder().take(12)))
        assertTrue("人设始终保留", ctx.stable.contains("喜欢下雨天"))
    }

    @Test
    fun `工具模式不注入文本协议但保留人设`() = runTest {
        val ctx = manager().buildContext("你好", includeProtocol = false)

        assertFalse("工具模式不应含协议说明", ctx.stable.contains("【记忆协议】"))
        assertFalse("工具模式不应含协议提醒", ctx.tail.contains("提醒："))
        assertTrue("人设仍要保留", ctx.stable.contains("喜欢下雨天"))
    }
}
