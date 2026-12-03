package com.meapet.mobile.screen.dlc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * plugin-system 三处收编的反证：入口真值在 CapabilityRegistry，
 * 核心项 locked 不可关、DLC 项两态分离（导入/启用）、改一处 enable 同步到 SlashCommand.ENTRIES。
 */
class CapabilityRegistryTest {

    @Test
    fun `核心项全部登记且锁定不可关`() {
        // 三处核心入口：slash 16 条（/memory 已随记忆系统废止）+ widget games + overlay 8 项 = 25
        assertTrue(CapabilityRegistry.coreEntries.size == 25)
        assertTrue(CapabilityRegistry.coreEntries.all { it.locked })
        assertTrue(CapabilityRegistry.coreEntries.all { it.enabled && it.imported })
        assertTrue(CapabilityRegistry.coreEntries.all { it.visibleInUi })

        // 核心项不可通过 setEnabled 关掉
        assertFalse(CapabilityRegistry.setEnabled("/quit", false))
        assertTrue(CapabilityRegistry.isVisible("/quit"))
        assertFalse(CapabilityRegistry.setEnabled("widget:games", false))
        assertTrue(CapabilityRegistry.isVisible("widget:games"))
        assertFalse(CapabilityRegistry.setEnabled("overlay:settings", false))
        assertTrue(CapabilityRegistry.isVisible("overlay:settings"))
    }

    @Test
    fun `DLC 项两态分离_未导入不可启用`() {
        val dlc = CapabilityEntry(
            id = "dlc:translate", kind = CapabilityKind.SLASH,
            labelRes = 0, locked = false, imported = false, enabled = false,
            resourcePack = "translate-pack"
        )
        CapabilityRegistry.dlcEntries = listOf(dlc)

        assertFalse("未导入不能启用", CapabilityRegistry.setEnabled("dlc:translate", true))
        assertFalse(CapabilityRegistry.isVisible("dlc:translate"))

        assertTrue(CapabilityRegistry.markImported("dlc:translate", true))
        assertTrue("已导入", CapabilityRegistry.dlcEntries.first().imported)
        assertFalse("已导入但未启用仍不可见", CapabilityRegistry.isVisible("dlc:translate"))

        assertTrue(CapabilityRegistry.setEnabled("dlc:translate", true))
        assertTrue("已导入且启用才可见", CapabilityRegistry.isVisible("dlc:translate"))

        CapabilityRegistry.markImported("dlc:translate", false)
        assertFalse("卸载后自动禁用", CapabilityRegistry.isVisible("dlc:translate"))

        // 还原，避免污染其它测试
        CapabilityRegistry.dlcEntries = emptyList()
    }

    @Test
    fun `小工具声明包注册_可见且幂等`() {
        CapabilityRegistry.dlcEntries = emptyList()
        CapabilityRegistry.registerToolboxCapabilities(listOf(ToolboxCapabilities.OCR_COPY))

        assertTrue("导入即注册且可见", CapabilityRegistry.isVisible(ToolboxCapabilities.OCR_COPY))
        val entry = CapabilityRegistry.dlcEntries.first { it.id == ToolboxCapabilities.OCR_COPY }
        assertTrue(entry.imported && entry.enabled && !entry.locked)

        // 幂等：重复注册不重复、不重置用户已关闭的开关
        CapabilityRegistry.setEnabled(ToolboxCapabilities.OCR_COPY, false)
        CapabilityRegistry.registerToolboxCapabilities(listOf(ToolboxCapabilities.OCR_COPY))
        assertEquals(1, CapabilityRegistry.dlcEntries.count { it.id == ToolboxCapabilities.OCR_COPY })
        assertFalse("重复注册保留用户关闭态", CapabilityRegistry.isVisible(ToolboxCapabilities.OCR_COPY))

        CapabilityRegistry.dlcEntries = emptyList()
    }

    @Test
    fun `小工具未知id被过滤`() {
        assertEquals(
            listOf(ToolboxCapabilities.OCR_COPY),
            ToolboxCapabilities.filterKnown(listOf(ToolboxCapabilities.OCR_COPY, "toolbox:unknown", "", "toolbox:ocr-copy"))
        )
        CapabilityRegistry.dlcEntries = emptyList()
        CapabilityRegistry.registerToolboxCapabilities(ToolboxCapabilities.filterKnown(listOf("toolbox:unknown")))
        assertTrue("未知 id 不注册", CapabilityRegistry.dlcEntries.isEmpty())
    }

    @Test
    fun `收编生效_改注册表 enable 同步到 SlashCommand ENTRIES`() {
        val before = com.meapet.mobile.chat.SlashCommand.ENTRIES.map { it.name }
        assertEquals(16, before.size) // /memory 已废止（1.8.4），核心 slash 16 条

        // 注册一个 SLASH 类 DLC 项并启用：ENTRIES 应同步多一条。
        // DLC 项必须带真实文案 id：labelRes=0 在 SlashCommand.ENTRIES 被防御过滤
        // （核心项文案由原 UI 管，错位残留会 getString(0) 崩——1.8.4 修复）。
        CapabilityRegistry.dlcEntries = listOf(
            CapabilityEntry(id = "/translate", kind = CapabilityKind.SLASH,
                labelRes = com.meapet.mobile.R.string.app_name,
                locked = false, imported = true, enabled = false, resourcePack = "translate-pack")
        )
        val disabled = com.meapet.mobile.chat.SlashCommand.ENTRIES.map { it.name }
        assertFalse("未启用的 DLC slash 不进 ENTRIES", disabled.contains("/translate"))

        CapabilityRegistry.setEnabled("/translate", true)
        val enabled = com.meapet.mobile.chat.SlashCommand.ENTRIES.map { it.name }
        assertTrue("启用后同步进 ENTRIES", enabled.contains("/translate"))

        // 还原
        CapabilityRegistry.dlcEntries = emptyList()
        assertEquals(before, com.meapet.mobile.chat.SlashCommand.ENTRIES.map { it.name })
    }
}
