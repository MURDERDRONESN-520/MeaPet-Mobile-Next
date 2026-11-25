package com.meapet.mobile.memory

import com.meapet.mobile.config.AppConfig
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.settings.SettingsManager
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MemoryManager 的摘要触发逻辑测试。
 *
 * 重点验证轮数计数器**跨进程存活**——早期版本把计数放在实例字段里，
 * 冷启动即归零，默认 10 轮的间隔实际上永远走不满，摘要一次都不会触发。
 */
class MemoryManagerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /**
     * 用一个变量模拟 DataStore 里的持久计数。
     *
     * [build] 每次返回新的 mock，但共享同一个 [storedCount]——相当于换了进程、
     * 换了 MemoryManager 实例，磁盘上的计数还在。
     */
    private class FakeSettings(private val interval: Int, private val memoryEnabled: Boolean = true) {
        var storedCount = 0

        fun build(): SettingsManager {
            val sm = mock<SettingsManager>()
            whenever(sm.isMemoryEnabled()).thenReturn(memoryEnabled)
            whenever(sm.getSummaryInterval()).thenReturn(interval)
            whenever(sm.getExchangeCount()).thenAnswer { storedCount }
            wheneverBlocking { sm.setExchangeCount(any()) }.thenAnswer {
                storedCount = it.arguments[0] as Int
            }
            return sm
        }
    }

    private fun manager(settings: SettingsManager, service: MemoryService) = MemoryManager(
        service = service,
        repository = MemoryRepository(tmp.newFolder()),
        settingsManager = settings,
        config = AppConfig.DEFAULT
    )

    @Test
    fun summaryTriggersOnlyAfterIntervalReached() = runTest {
        val settings = FakeSettings(interval = 3)
        val service = mock<MemoryService>()
        val mgr = manager(settings.build(), service)

        repeat(2) { mgr.onExchangeComplete(emptyList()) }
        verifyBlocking(service, never()) { summarizeShortTermMemories() }
        assertEquals(2, settings.storedCount)

        mgr.onExchangeComplete(emptyList())
        verifyBlocking(service, times(1)) { summarizeShortTermMemories() }
        assertEquals(0, settings.storedCount, "触发后计数应清零重新攒")
    }

    @Test
    fun exchangeCountSurvivesManagerRecreation() = runTest {
        val settings = FakeSettings(interval = 3)
        val service = mock<MemoryService>()

        // 第一次「启动」聊 2 轮
        repeat(2) { manager(settings.build(), service).onExchangeComplete(emptyList()) }
        verifyBlocking(service, never()) { summarizeShortTermMemories() }

        // 冷启动后再聊 1 轮，应接着数到 3 而不是从头开始
        manager(settings.build(), service).onExchangeComplete(emptyList())
        verifyBlocking(service, times(1)) { summarizeShortTermMemories() }
    }

    @Test
    fun shorteningIntervalTriggersOnNextExchange() = runTest {
        val long = FakeSettings(interval = 10)
        val service = mock<MemoryService>()
        val mgr = manager(long.build(), service)

        repeat(4) { mgr.onExchangeComplete(emptyList()) }
        assertEquals(4, long.storedCount)

        // 用户把间隔从 10 调到 3：已攒的 4 轮应立刻满足，而不是被取模逻辑跳过、再等一整个周期
        val short = FakeSettings(interval = 3).apply { storedCount = long.storedCount }
        manager(short.build(), service).onExchangeComplete(emptyList())
        verifyBlocking(service, times(1)) { summarizeShortTermMemories() }
        assertEquals(0, short.storedCount)
    }

    // ── buildContext ──────────────────────────────────

    private fun contextManager(
        repo: MemoryRepository,
        memoryEnabled: Boolean = true,
        lang: () -> AiLanguage = { AiLanguage.ZH }
    ) = MemoryManager(
        service = mock(),
        repository = repo,
        settingsManager = FakeSettings(interval = 10, memoryEnabled = memoryEnabled).build(),
        language = lang,
        config = AppConfig.DEFAULT
    )

    @Test
    fun stablePartHoldsProtocolAndPersonaFacts() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(MemoryItem(id = "f1", content = "用户叫小明", type = MemoryType.FACTUAL))

        val ctx = contextManager(repo).buildContext("你好")

        assertTrue(ctx.stable.startsWith("【记忆协议】"), "协议说明应在最前")
        assertTrue(ctx.stable.contains("用户叫小明"), "事实应注入稳定段")
        assertFalse(ctx.tail.contains("用户叫小明"), "事实不该同时出现在尾部段")
    }

    @Test
    fun tailPartHoldsRecollectionsAndEndsWithReminder() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(
            MemoryItem(
                id = "m1",
                content = "用户喜欢吃酸的水果",
                type = MemoryType.SHORT_TERM,
                keywords = listOf("水果")
            )
        )

        val ctx = contextManager(repo).buildContext("今天买了点水果")

        assertTrue(ctx.tail.contains("用户喜欢吃酸的水果"), "命中的回忆应进尾部段")
        // 提醒必须是整个请求的最后一段
        assertTrue(ctx.tail.trimEnd().endsWith(MemoryOpsProtocol.reminder()), "收尾提醒应在最末")
    }

    @Test
    fun tailStillCarriesReminderWithoutRecollections() = runTest {
        val ctx = contextManager(MemoryRepository(tmp.newFolder())).buildContext("你好")
        assertEquals(MemoryOpsProtocol.reminder(), ctx.tail)
    }

    @Test
    fun personaFactsAreCappedForInjection() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        val cap = AppConfig.DEFAULT.maxPersonaFacts
        repeat(cap + 5) { i ->
            repo.save(
                MemoryItem(
                    id = "f$i",
                    content = "事实$i",
                    type = MemoryType.FACTUAL,
                    importance = i / 100f
                )
            )
        }

        val stable = contextManager(repo).buildContext("你好").stable

        assertEquals(cap, stable.lines().count { it.startsWith("- [f") }, "注入条数应封顶")
        assertFalse(stable.contains("事实0"), "重要性最低的应被挤出注入")
        assertEquals(cap + 5, repo.getAll().size, "封顶只影响注入，不影响存储")
    }

    @Test
    fun contextFollowsEnglishLanguage() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(MemoryItem(id = "f1", content = "User's name is Xiaoming", type = MemoryType.FACTUAL))
        repo.save(
            MemoryItem(
                id = "m1",
                content = "User likes sour fruit",
                type = MemoryType.SHORT_TERM,
                keywords = listOf("fruit")
            )
        )

        val ctx = contextManager(repo, lang = { AiLanguage.EN }).buildContext("fruit today")

        assertTrue(ctx.stable.startsWith(MemoryOpsProtocol.instructions(AiLanguage.EN)), "英文协议说明应在最前")
        assertTrue(ctx.stable.contains("[User persona]"), "人设段头应英文")
        assertFalse(ctx.stable.contains("【用户人设】"), "英文上下文不该混入中文段头")
        assertFalse(ctx.stable.contains("【记忆协议】"), "英文上下文不该混入中文协议")
        assertTrue(ctx.tail.trimEnd().endsWith(MemoryOpsProtocol.reminder(AiLanguage.EN)), "收尾提醒应英文")
        assertTrue(ctx.tail.contains("[Related memories]"), "回忆段头应英文")
    }

    @Test
    fun contextFollowsJapaneseLanguage() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(MemoryItem(id = "f1", content = "ユーザーの名前は小明", type = MemoryType.FACTUAL))
        repo.save(
            MemoryItem(
                id = "m1",
                content = "ユーザーは酸っぱい果物が好き",
                type = MemoryType.SHORT_TERM,
                keywords = listOf("果物")
            )
        )

        val ctx = contextManager(repo, lang = { AiLanguage.JA }).buildContext("今日も果物を買った")

        assertTrue(ctx.stable.startsWith(MemoryOpsProtocol.instructions(AiLanguage.JA)))
        assertTrue(ctx.stable.contains("【ユーザー人物像】"))
        assertFalse(ctx.stable.contains("【用户人设】"))
        assertFalse(ctx.stable.contains("【记忆协议】"))
        assertTrue(ctx.tail.contains("【関連する記憶】"), "命中回忆段头应日文")
        assertTrue(ctx.tail.contains("ユーザーは酸っぱい果物が好き"))
        assertTrue(ctx.tail.trimEnd().endsWith(MemoryOpsProtocol.reminder(AiLanguage.JA)))
    }

    @Test
    fun personaFactsOnlyGoToStablePartInEveryLanguage() = runTest {
        // 前缀缓存承重：人设事实不进每轮变化的长尾，三语都不得破
        val repo = MemoryRepository(tmp.newFolder())
        repo.save(MemoryItem(id = "f1", content = "用户叫小明", type = MemoryType.FACTUAL))

        val en = contextManager(repo, lang = { AiLanguage.EN }).buildContext("查一下")
        val ja = contextManager(repo, lang = { AiLanguage.JA }).buildContext("調べて")

        assertTrue(en.stable.contains("用户叫小明"))
        assertFalse(en.tail.contains("用户叫小明"))
        assertTrue(ja.stable.contains("用户叫小明"))
        assertFalse(ja.tail.contains("用户叫小明"))
        assertTrue(en.tail.trimEnd().endsWith(MemoryOpsProtocol.reminder(AiLanguage.EN)))
    }

    @Test
    fun contextIsEmptyWhenMemoryDisabled() = runTest {
        val ctx = contextManager(MemoryRepository(tmp.newFolder()), memoryEnabled = false)
            .buildContext("你好")

        assertEquals("", ctx.stable)
        assertEquals("", ctx.tail)
    }

    @Test
    fun nothingHappensWhenMemoryDisabled() = runTest {
        val settings = FakeSettings(interval = 1, memoryEnabled = false)
        val service = mock<MemoryService>()

        manager(settings.build(), service).onExchangeComplete(emptyList())

        verifyBlocking(service, never()) { summarizeShortTermMemories() }
        assertEquals(0, settings.storedCount, "开关关闭时不应计数")
    }

    // ── 人工新增/修改（memory-edit-support 第一步 + 第二步 type/importance 可编）──────────

    @Test
    fun manualAddDefaultsToHighImportanceFactual() = runTest {
        val repo = MemoryRepository(tmp.newFolder())

        val item = contextManager(repo).addMemory("用户青霉素过敏")

        assertEquals(MemoryType.FACTUAL, item.type, "手写记忆默认落事实——persona 通道是唯一不依赖 keywords 的注入路径")
        assertEquals(0.9f, item.importance, "人亲手写的=明示意图，重要性封顶排序时不能被挤掉")
        assertEquals(item, repo.findById(item.id), "save 即 upsert，新增应立刻可读回")
    }

    @Test
    fun manualAddAcceptsTypeAndImportanceOverride() = runTest {
        val repo = MemoryRepository(tmp.newFolder())

        val item = contextManager(repo).addMemory(
            "用户偏好夜聊",
            type = MemoryType.CORE_TRAIT,
            importance = 0.65f
        )

        assertEquals(MemoryType.CORE_TRAIT, item.type)
        assertEquals(0.65f, item.importance)
        assertEquals(item, repo.findById(item.id))
    }

    @Test
    fun manualUpdateChangesContentTypeImportanceKeepsRest() = runTest {
        val repo = MemoryRepository(tmp.newFolder())
        val original = repo.save(
            MemoryItem(
                id = "m1",
                content = "旧",
                type = MemoryType.LONG_TERM,
                importance = 0.3f,
                keywords = listOf("旧词")
            )
        )
        val mgr = contextManager(repo)

        mgr.updateMemory("m1", "新", MemoryType.CORE_TRAIT, 0.85f)
        mgr.updateMemory("不存在", "无视", MemoryType.FACTUAL, 0.9f)

        val after = repo.findById("m1")!!
        assertEquals("新", after.content)
        assertEquals(MemoryType.CORE_TRAIT, after.type, "第二步起 type/importance 可编")
        assertEquals(0.85f, after.importance)
        assertEquals(listOf("旧词"), after.keywords, "keywords 仍不开放人工编辑")
        assertEquals(original.id, after.id)
        assertEquals(original.createdAt, after.createdAt, "id/时间戳/访问记录原样保留")
        assertEquals(original.accessCount, after.accessCount)
        assertEquals(1, repo.getAll().size, "改不存在的 id 不得误新建")
    }

    // ── 撤销：用快照恢复记忆 ──────────────────────────

    private fun managerWithRepository(repository: MemoryRepository) = MemoryManager(
        service = mock(),
        repository = repository,
        settingsManager = FakeSettings(interval = 10).build(),
        config = AppConfig.DEFAULT
    )

    @Test
    fun restoreAllWritesSnapshotBackToRepository() = runTest {
        val repository = mock<MemoryRepository>()
        val items = listOf(
            MemoryItem(id = "m1", content = "喜欢下雨天"),
            MemoryItem(id = "m2", content = "猫叫 Mea"),
        )

        managerWithRepository(repository).restoreAll(items)

        verifyBlocking(repository) { saveAll(items) }
    }

    @Test
    fun restoreAllNoOpOnEmptySnapshot() = runTest {
        val repository = mock<MemoryRepository>()

        managerWithRepository(repository).restoreAll(emptyList())

        // 空快照没有可还原的内容，不该多写一次盘
        verifyBlocking(repository, never()) { saveAll(any()) }
    }

    // ── 工具写入底座：批量落库 + 墓碑 ──────────────────

    @Test
    fun applyToolChangesStoresTombstoneAndTakeClearsIt() = runTest {
        val repository = mock<MemoryRepository>()
        val mgr = managerWithRepository(repository)
        val deleted = MemoryItem(id = "gone", content = "即将被删的记忆")
        val added = MemoryItem(id = "new", content = "新建的记忆")
        val changes = com.meapet.mobile.memory.tools.PendingMemoryChanges(
            upserts = listOf(added),
            deletes = listOf(deleted.id),
            deletedItems = listOf(deleted)
        )

        mgr.applyToolChanges(changes)

        verifyBlocking(repository) { applyChanges(listOf(added), listOf(deleted.id)) }
        assertEquals(listOf(deleted), mgr.takeRecentToolDeletions())
        assertEquals(emptyList(), mgr.takeRecentToolDeletions(), "墓碑取出后应清空")
    }

    @Test
    fun applyToolChangesEmptyIsNoOp() = runTest {
        val repository = mock<MemoryRepository>()
        val mgr = managerWithRepository(repository)

        mgr.applyToolChanges(com.meapet.mobile.memory.tools.PendingMemoryChanges())

        verifyBlocking(repository, never()) { applyChanges(any(), any()) }
    }
}
