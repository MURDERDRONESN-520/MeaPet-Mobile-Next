/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.app

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import com.meapet.mobile.BuildConfig
import com.meapet.mobile.R
import com.meapet.mobile.client.KtorHttpClientEngine
import com.meapet.mobile.client.OpenAiCompatibleClient
import com.meapet.mobile.content.ClickPoetryFetcher
import com.meapet.mobile.content.ClickPoetryLine
import com.meapet.mobile.content.ClickPoetrySummarizer
import com.meapet.mobile.backup.AppBackupApplier
import com.meapet.mobile.backup.BackupService
import com.meapet.mobile.chat.ChatMessage
import com.meapet.mobile.chat.ChatRole
import com.meapet.mobile.chat.ChatService
import com.meapet.mobile.chat.ConversationManager
import com.meapet.mobile.chat.ConversationStore
import com.meapet.mobile.config.AppConfig
import com.meapet.mobile.core.AppInfo
import com.meapet.mobile.core.LifecycleManager
import com.meapet.mobile.core.WallpaperStore
import com.meapet.mobile.live2d.Live2dDelegate
import com.meapet.mobile.legacy.LegacyMigration
import com.meapet.mobile.memory.MemoryStore
import com.meapet.mobile.screen.ScreenAskFlow
import com.meapet.mobile.vision.engine.SmolVlmEngine
import com.meapet.mobile.vision.engine.SmolVlmModelManager
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.screen.ScreenRecognitionController
import com.meapet.mobile.screen.ScreenRecognitionGate
import com.meapet.mobile.vision.ocr.PpOcrEngine
import com.meapet.mobile.vision.ocr.PpOcrModelManager
import com.meapet.mobile.screen.whitelist.EntryHealth
import com.meapet.mobile.knowledge.embedding.EmbeddingEngine
import com.meapet.mobile.knowledge.embedding.EmbeddingIndexer
import com.meapet.mobile.knowledge.embedding.EmbeddingModelManager
import com.meapet.mobile.knowledge.embedding.EventVectorIndex
import com.meapet.mobile.knowledge.embedding.ReembeddingKnowledgeStore
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.TtsManager
import com.meapet.mobile.tts.audio.TtsAudioPlayer
import com.meapet.mobile.tts.engine.SherpaTtsEngine
import com.meapet.mobile.tts.engine.TtsEngine
import com.meapet.mobile.tts.model.TtsModelManager
import com.meapet.mobile.tts.text.EnglishBloomIndex
import com.meapet.mobile.tts.text.JaReadingMapLoader
import com.meapet.mobile.tts.text.TtsTextNormalizer
import com.meapet.mobile.update.UpdateChecker
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * 应用依赖容器（手动 DI / 服务定位器）。
 *
 * ## 职责
 * - 创建并持有所有子系统实例；
 * - 保证初始化顺序（Settings → Client → Memory → Chat）；
 * - 提供 [reloadClient] 等方法在运行时切换配置（如 API Key 变更）。
 *
 * ## 使用方式
 * ```kotlin
 * // 在 Application.onCreate 中初始化
 * val container = AppContainer(context)
 *
 * // 在 Activity / ViewModel 中获取
 * val chatService = container.chatService
 * ```
 *
 * ## 低耦合设计
 * - 各子系统之间仅通过接口/服务类交互，不直接依赖具体实现；
 * - 容器是唯一知道"谁依赖谁"的地方。
 *
 * @param context Application Context（非 Activity，防止泄漏）
 * @param config 全局配置，不传则使用 [AppConfig.DEFAULT]
 */
class AppContainer(
    private val context: Context,
    val config: AppConfig = AppConfig.fromBuildConfig(
        ttsModelBaseUrl = BuildConfig.TTS_MODEL_BASE_URL,
        appVersion = BuildConfig.VERSION_NAME
    )
) {
    /** 供应用内呈现通道取资源串（如 M3 周期识屏在无窗宿主时取提问文案）。 */
    val appContext: Context get() = context

    companion object {
        private const val TAG = "AppContainer"

        /** 点击取诗单发请求的连接/整体/socket 超时（毫秒），短档，独立于 LLM 的 300s。 */
        private const val CLICK_POETRY_REQUEST_TIMEOUT_MS = 8_000L

        /** 检索线报错提示里失败理由的截断长度（理由全文进日志，气泡只给短的一截）。 */
        private const val ERROR_REASON_MAX_CHARS = 60

        /**
         * 启动后等多久才判「服务真没绑上」：健康态下 system_server 会在进程起来的头几秒重绑
         * 无障碍服务；等过这个宽限窗还不在场，才认为是 ROM 掉了绑定、值得 Shizuku 去救。
         */
        private const val A11Y_RESCUE_GRACE_MS = 10_000L
    }

    init {
        // 对象单例不持 Context，文案解析从这里注入（i18n L3 批 B3b/E）
        val resolver = { res: Int, args: Array<out Any?> -> context.getString(res, *args) }
        com.meapet.mobile.live2d.PetFormLoadFailure.resolve = resolver
        com.meapet.mobile.security.CipherFileFormat.resolve = resolver
        com.meapet.mobile.security.ValueCipher.resolve = resolver
    }
    /**
     * 常驻加密密钥档（封形 A）。首次触碰才生成/读取——出厂默认关，
     * 没开过加密的机器不经历任何 Keystore 动作。UI 用 [com.meapet.mobile.security.DataKeyProvider.keyExists]
     * 判"密钥还在不在场"，据此决定给不给重置通道。
     */
    val atRestDataKeyProvider: com.meapet.mobile.security.KeystoreDataKeyProvider by lazy {
        com.meapet.mobile.security.KeystoreDataKeyProvider()
    }

    /** 总开关的迁移编排（设置页触发；标记文件放 cacheDir——丢了只少一条续传提示，文件自描述足以收敛）。 */
    val atRestMigrator: com.meapet.mobile.security.AtRestMigrator by lazy {
        val chatDbFile = context.getDatabasePath(com.meapet.mobile.db.ChatDatabase.NAME)
        val memoryDbFile = context.getDatabasePath(com.meapet.mobile.db.MemoryDatabase.NAME)
        val knowledgeDbFile = context.getDatabasePath(com.meapet.mobile.db.KnowledgeDatabase.NAME)
        // 库级转换的独占窗口：按路径分派到各库自己的互斥（会话/记忆/知识三库各一把）
        val dbGate = com.meapet.mobile.security.DbRekeyGate { dbFile, block ->
            when (dbFile.canonicalPath) {
                chatDbFile.canonicalPath -> roomConversationStore.quiescedForRekey(block)
                memoryDbFile.canonicalPath -> roomMemoryStore.quiescedForRekey(block)
                knowledgeDbFile.canonicalPath -> roomKnowledgeStore.quiescedForRekey(block)
                else -> error("未登记的库文件，拒绝无闸转换：${dbFile.path}")
            }
        }
        com.meapet.mobile.security.AtRestMigrator(
            dir = File(context.cacheDir, "security"),
            chatFile = File(context.filesDir, "meapet_conversation.json"),
            memoryFile = File(context.filesDir, "meapet_memories.json"),
            apiKeySettings = settingsManager,
            crypto = atRestCrypto,
            text = { res, args -> context.getString(res, *args) },
            chatDbFile = chatDbFile,
            chatDbKeyFile = File(requireNotNull(chatDbFile.parentFile), com.meapet.mobile.db.DbKeyManager.KEY_BLOB_NAME),
            memoryDbFile = memoryDbFile,
            memoryDbKeyFile = File(requireNotNull(memoryDbFile.parentFile), com.meapet.mobile.db.DbKeyManager.MEMORY_KEY_BLOB_NAME),
            knowledgeDbFile = knowledgeDbFile,
            knowledgeDbKeyFile = File(requireNotNull(knowledgeDbFile.parentFile), com.meapet.mobile.db.DbKeyManager.KNOWLEDGE_KEY_BLOB_NAME),
            dbGate = dbGate,
            dbConverter = com.meapet.mobile.db.SqlCipherDbRekeyConverter(atRestDataKeyProvider),
        )
    }

    /**
     * 三库共用的开库工厂现估（每次开/重开库时调用）：库头优先——库体在就看头 16 字节
     * （明文魔数 = 明态开，否则密态开，截断/损坏也按密态试）；库不在/空按
     * `blob 在 || 开关开` 决定建库形态。要密而钥不可得 → [com.meapet.mobile.db.RefusingOpenHelperFactory]。
     */
    private fun dbOpenHelperFactory(
        dbFile: File,
        keyBlobFile: File,
        dbLabel: String,
    ): androidx.sqlite.db.SupportSQLiteOpenHelper.Factory? {
        val wantCipher = when {
            com.meapet.mobile.security.DbForms.isCipherish(dbFile) -> true
            com.meapet.mobile.security.DbForms.isPlaintext(dbFile) -> false
            else -> keyBlobFile.isFile || atRestCrypto.enabled
        }
        if (!wantCipher) return null
        return runCatching {
            System.loadLibrary("sqlcipher")
            val passphrase = com.meapet.mobile.db.DbKeyManager(keyBlobFile, atRestDataKeyProvider)
                .getOrCreatePassphrase()
            net.zetetic.database.sqlcipher.SupportOpenHelperFactory(passphrase)
        }.getOrElse { e ->
            Log.w(TAG, "$dbLabel cipher open unavailable; using refusing factory", e)
            com.meapet.mobile.db.RefusingOpenHelperFactory(
                "$dbLabel 密态开库不可用：${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    /** 设置管理器（值级 API Key 编解码在此接线；开关位仍归 DataStore 自己）。 */
    /** 应用私有目录（备份装配等处要用，避免把 Context 外泄给调用方）。 */
    val filesDir: File get() = context.filesDir

    /** 应用缓存目录（导形象包这类临时产物落这里）。 */
    val cacheDir: File get() = context.cacheDir

    /**
     * 当前 AI 语种（i18n L4，#161）：提示词/协议/人设变体与回复语言指令的语种键。
     * 每次取值现解析（per-app locale 33+ 可被系统设置随时改），不缓存。
     */
    val aiLanguage: com.meapet.mobile.i18n.AiLanguage
        get() = com.meapet.mobile.i18n.AppLangResolver.resolve(
            com.meapet.mobile.ui.i18n.AppLocales.effectiveLanguage(context)
        ) { com.meapet.mobile.i18n.AppLangResolver.systemTag() }

    val settingsManager: SettingsManager by lazy {
        SettingsManager(context, atRestDataKeyProvider) { aiLanguage }
    }

    /** 内置模型 catalog（models.dev 5 字段裁剪）：供应商页采纳模型时按 id 预填元数据。 */
    val modelCatalog: com.meapet.mobile.settings.ModelCatalog by lazy {
        com.meapet.mobile.settings.ModelCatalog(context)
    }

    /** 多 provider 存储（multi-provider）：并存的配置、key 派生键、老配置迁移。 */
    val providerStore: com.meapet.mobile.settings.ProviderStore by lazy {
        com.meapet.mobile.settings.ProviderStore(context)
    }

    /** 文件级常驻加密接缝：开关关（出厂态）时行为与明文时代逐字节一致。导出线也用它做解密读。 */
    val atRestCrypto: com.meapet.mobile.security.AtRestCrypto by lazy {
        com.meapet.mobile.security.AtRestCrypto.providerBacked(
            enabled = { settingsManager.isAtRestEncryptionEnabled() },
            provider = atRestDataKeyProvider,
        )
    }

    /**
     * 点击取诗（hitokoto）：独立 KtorHttpClientEngine 实例，超时压到短档，
     * 不与服务 LLM 长回复的 apiClient 共用（同一 client 无法同时服务 5 分钟 LLM 与 8 秒取文）。
     */
    val clickPoetryFetcher: ClickPoetryFetcher by lazy {
        ClickPoetryFetcher(
            engine = KtorHttpClientEngine(
                connectTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS,
                requestTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS,
                socketTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS
            ),
            resolveText = { res, args -> context.getString(res, *args) },
            logger = { Log.w("ClickPoetry", it) }
        )
    }

    /**
     * 天气仓库（对齐点击取诗的短档引擎）：wttr.in 读数 30 分钟 TTL、失败保留旧值。
     * 单例挂容器——主界面 WidgetLayer、显示层都从这拿同一份快照，不另建。
     */
    val weatherRepository: com.meapet.mobile.weather.WeatherRepository by lazy {
        com.meapet.mobile.weather.WeatherRepository(
            client = com.meapet.mobile.weather.WeatherClient(
                KtorHttpClientEngine(
                    connectTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS,
                    requestTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS,
                    socketTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS
                ),
                language = { aiLanguage },
            ),
            scope = applicationScope,
        )
    }

    /**
     * 检索线命中后的一次性 LLM 总结（人工裁决 2026-10-18：「像 PC 一样过下 LLM
     * 总结成不超过 60 的一句」）。复用 [apiClient]（300s 长档引擎）——总结本就是
     * 一次对话请求，与 3s 短档的取文 client 各走各的；超时由 Summarizer 自封。
     */
    val clickPoetrySummarizer: ClickPoetrySummarizer by lazy {
        ClickPoetrySummarizer(
            clientProvider = { apiClient },
            modelProvider = { settingsManager.getModel() },
            resolveText = { res, args -> context.getString(res, *args) },
            language = { aiLanguage },
            logger = { Log.w("ClickPoetrySummary", it) }
        )
    }

    /** OpenAI 兼容 HTTP 客户端。可通过 [reloadClient] 在运行时重建。 */
    val apiClient: OpenAiCompatibleClient
        get() = _apiClient ?: synchronized(clientLock) {
            _apiClient ?: createClient().also { _apiClient = it }
        }

    /**
     * 会话历史持久化存储（SQLite/Room 形态；旧 JSON 由库侧首访自动迁移）。
     *
     * 开库形态跟盘走（库头定形态，blob 供钥，读侧不问开关，与文件形态的
     * 「看文件自己」同一哲学）；工厂每次开/重开时现估，加密开关库级转换后按新形态重建。
     * 密钥不在场 → [com.meapet.mobile.db.RefusingOpenHelperFactory]：开库即明确异常，
     * 加载按空信封处置、写如实失败，盘上数据原样保留。
     */
    private val roomConversationStore: com.meapet.mobile.db.RoomConversationStore by lazy {
        val dbFile = context.getDatabasePath(com.meapet.mobile.db.ChatDatabase.NAME)
        val keyBlobFile = File(requireNotNull(dbFile.parentFile), com.meapet.mobile.db.DbKeyManager.KEY_BLOB_NAME)
        com.meapet.mobile.db.RoomConversationStore(
            context = context,
            scope = applicationScope,
            factoryProvider = { dbOpenHelperFactory(dbFile, keyBlobFile, "会话库") },
            legacy = com.meapet.mobile.chat.JsonConversationStore(context.filesDir, applicationScope, atRestCrypto),
            keyBlobFile = keyBlobFile,
        )
    }

    val conversationStore: ConversationStore get() = roomConversationStore

    /** 会话历史管理器。 */
    val conversationManager: ConversationManager by lazy {
        ConversationManager(
            // 预算单位是 token 不是条数（照 DeepSeek Harness），且每轮现取：
            // W 与 O 都是设置项，改完下一轮生效，不等重启。
            // 校验在写入侧（SettingsManager.setContextWindowTokens），所以这里理论上
            // 拿不到 Rejected；真拿到了（老盘/手改文件）就退回兜底值，
            // 而不是让会话发不出请求——预算算不出来是设置问题，不该演变成聊天故障。
            contextTokenBudget = {
                val w = settingsManager.getContextWindowTokens()
                val o = settingsManager.getMaxTokens()
                (com.meapet.mobile.chat.ContextBudget.thresholdTokens(w, o)
                    as? com.meapet.mobile.chat.ContextBudget.Verdict.Ok)?.thresholdTokens
                    ?: com.meapet.mobile.chat.ConversationManager.DEFAULT_TOKEN_BUDGET
            },
            store = conversationStore
        )
    }

    /**
     * 记忆持久化存储（SQLite/Room 形态；旧 JSON 由库侧首访自动迁移）。
     *
     * 开库形态跟盘走，与 [roomConversationStore] 同一套（库头定形态，blob 供钥，读侧
     * 不问开关；工厂每次开/重开时现估）。记忆库有自己的 blob 档（两库不共钥）。
     * 密钥不在场 → [com.meapet.mobile.db.RefusingOpenHelperFactory]：开库即明确异常，
     * 读按空处置、写如实失败，盘上数据原样保留。
     */
    private val roomMemoryStore: com.meapet.mobile.db.RoomMemoryStore by lazy {
        val dbFile = context.getDatabasePath(com.meapet.mobile.db.MemoryDatabase.NAME)
        val keyBlobFile = File(requireNotNull(dbFile.parentFile), com.meapet.mobile.db.DbKeyManager.MEMORY_KEY_BLOB_NAME)
        com.meapet.mobile.db.RoomMemoryStore(
            context = context,
            factoryProvider = { dbOpenHelperFactory(dbFile, keyBlobFile, "记忆库") },
            legacy = com.meapet.mobile.memory.MemoryRepository(
                context.filesDir,
                maxItems = config.maxMemoryItems,
                crypto = atRestCrypto,
            ),
            keyBlobFile = keyBlobFile,
            maxItems = config.maxMemoryItems,
        )
    }

    val memoryStore: MemoryStore get() = roomMemoryStore

    /** 记事本（notes-todo）：独立库 + 独立 key blob，形态跟盘走（同记忆库口径）。 */
    val noteStore: com.meapet.mobile.notes.NoteStore by lazy {
        val dbFile = context.getDatabasePath(com.meapet.mobile.db.NoteDatabase.NAME)
        val keyBlobFile = File(requireNotNull(dbFile.parentFile), com.meapet.mobile.db.DbKeyManager.NOTES_KEY_BLOB_NAME)
        com.meapet.mobile.db.RoomNoteStore(
            context = context,
            factoryProvider = { dbOpenHelperFactory(dbFile, keyBlobFile, "记事本库") },
        )
    }

    /** 到点提醒注入器（给 AI 看的）：请求时由 ChatService 调用。 */
    val noteReminder: com.meapet.mobile.notes.NoteReminder by lazy {
        com.meapet.mobile.notes.NoteReminder(noteStore)
    }

    /**
     * 知识库条目存储器——**JSON 文件形态**，2026-11-18 起降为迁移读源与测试基座，
     * 不再直接接消费方（消费方持 [knowledgeStore]）。
     */
    val knowledgeRepository: com.meapet.mobile.knowledge.KnowledgeRepository by lazy {
        com.meapet.mobile.knowledge.KnowledgeRepository(
            dir = File(context.filesDir, "knowledge"),
            crypto = atRestCrypto,
        )
    }

    /**
     * 知识持久化存储（SQLite/Room 形态；旧 JSON 由库侧首访自动迁移）。
     * 开库形态跟盘走，形状照 [roomMemoryStore] 同一套（库头定形态，blob 供钥，
     * 工厂每次开/重开时现估）；密钥不在场 → [com.meapet.mobile.db.RefusingOpenHelperFactory]，
     * 读按空处置、写如实失败，盘上数据原样保留。知识库**不做淘汰**（人裁：历史事件不删）。
     */
    private val roomKnowledgeStore: com.meapet.mobile.db.RoomKnowledgeStore by lazy {
        val dbFile = context.getDatabasePath(com.meapet.mobile.db.KnowledgeDatabase.NAME)
        val keyBlobFile = File(requireNotNull(dbFile.parentFile), com.meapet.mobile.db.DbKeyManager.KNOWLEDGE_KEY_BLOB_NAME)
        com.meapet.mobile.db.RoomKnowledgeStore(
            context = context,
            factoryProvider = { dbOpenHelperFactory(dbFile, keyBlobFile, "知识库") },
            legacy = knowledgeRepository,
            keyBlobFile = keyBlobFile,
        )
    }

    val knowledgeStore: com.meapet.mobile.knowledge.KnowledgeStore get() = reembeddingKnowledgeStore

    /** 空日区间（存储层轻量表，不落完整卡）。UI 显示与补录物化走这里。 */
    suspend fun idleDayRanges(): List<Pair<String, String>> = roomKnowledgeStore.idleRanges()

    /** 用户补录空日：从未事区间移除该日并建卡（区间拆段）。 */
    suspend fun materializeIdleDay(card: com.meapet.mobile.knowledge.KnowledgeCard): Boolean =
        roomKnowledgeStore.materializeIdleDay(card)

    /** DEBUG 诊断：Room 活连接直读区间/卡真值（外部 pull 库读不到 WAL 最新提交）。 */
    suspend fun dumpIdleStateDebug(tag: String) {
        if (com.meapet.mobile.BuildConfig.DEBUG) roomKnowledgeStore.dumpDebugState(tag)
    }

    /**
     * 写路重嵌挂点（D5）：真库外包一层 [ReembeddingKnowledgeStore]，写方法完成后异步重嵌
     * 受影响事件——调用侧语义与直连真库完全一致。模型未装载时重嵌是空操作直通。
     */
    private val reembeddingKnowledgeStore: com.meapet.mobile.knowledge.KnowledgeStore by lazy {
        ReembeddingKnowledgeStore(roomKnowledgeStore, embeddingIndexer)
    }

    /**
     * 知识库检索编排（时间路 + 字面路 + 语义路）。
     *
     * 语义路是"一个接口两个实现"：**端侧嵌入是主路**（检索器只跑第一条 available 的语义路，
     * 所以嵌入排在前、装了就不该再白跑云端），云端逐条翻是回退。回退默认开
     * （人裁「回退要真能用，挂着当装饰等于默认档没有语义」）；首次告知的设置键在设置步骤接入
     * ——接入前库是空的（日记生产者还没落地），检索器在 EMPTY_LIBRARY 就短路返回，一条都不外发。
     */
    /** 语义路（端侧 embedding 主路 + 云端回退）——知识与记事本共用同一条语义能力。 */
    val semanticPaths: List<com.meapet.mobile.knowledge.SemanticPath> by lazy {
        listOf(
            com.meapet.mobile.knowledge.LocalEmbeddingPath(
                embedder = embeddingEngine,
                vecs = eventVectorIndex,
                enabled = { settingsManager.isEmbeddingEnabled() },
            ),
            com.meapet.mobile.knowledge.CloudSweepPath(
                clientProvider = { apiClient },
                modelProvider = { settingsManager.getModel() },
            ),
        )
    }

    val knowledgeRetriever: com.meapet.mobile.knowledge.KnowledgeRetriever by lazy {
        com.meapet.mobile.knowledge.KnowledgeRetriever(
            repository = knowledgeStore,
            semanticPaths = semanticPaths,
        )
    }

    /** 记事本语义检索（复用同一条语义路）。 */
    val noteSemanticSearch: com.meapet.mobile.notes.NoteSemanticSearch by lazy {
        com.meapet.mobile.notes.NoteSemanticSearch(noteStore, semanticPaths)
    }

    /**
     * 桌宠出口话落痕（素材路⑤改判后的唯一新增存储，人裁 2026-11-20）：
     * 取诗等主体交互里桌宠说的话，气泡不落盘，只有这里接得住。
     */
    val petUtteranceLog: com.meapet.mobile.diary.PetUtteranceLog by lazy {
        com.meapet.mobile.diary.PetUtteranceLog(context.filesDir, crypto = atRestCrypto)
    }

    /**
     * 日记素材采集器（素材路⑤改判定形，人裁 2026-11-20：收录判据＝交互落在「桌宠主体」
     * 还是「桌面部件」）。三路：聊天（主人亲口+桌宠回复，injected 原始屏文本退场）、
     * 当天形成的记忆、出口话（取诗）。
     */
    val diaryMaterialCollector: com.meapet.mobile.diary.DiaryMaterialCollector by lazy {
        com.meapet.mobile.diary.DiaryMaterialCollector(
            conversationManager = conversationManager,
            memoryStore = memoryStore,
            utteranceLog = petUtteranceLog,
        )
    }

    /**
     * 日记生成器：运行时闸直读 [SettingsManager]（闸在生成器不在调用侧，谁绕过装配都要撞上它）：
     * **功能启用 && 告知已处理** 才发请求（unified-ack-gates：enabled/notified 两个布尔各管各的，
     * 运行时口径是二者的与；关功能 = 不发请求，告知没处理过 = 不发请求）。
     * 模型暂复用聊天模型（⑮ 残角待人裁，换模型不动生成器）。
     */
    val diaryGenerator: com.meapet.mobile.diary.DiaryGenerator by lazy {
        com.meapet.mobile.diary.DiaryGenerator(
            clientProvider = { apiClient },
            modelProvider = { settingsManager.getModel() },
            acked = {
                settingsManager.isDiaryGenerationEnabled() && settingsManager.isKnowledgeGenAcked()
            },
            // 当前好感度 a 注入提示词，让 LLM 判 b 时体现边际递减（人裁 2026-11-26）。
            affectionProvider = { settingsManager.getAffection() },
            language = { aiLanguage },
        )
    }

    /**
     * 日切补记触发器：当天首次打开把「上一次总结到现在」补齐。
     * [com.meapet.mobile.diary.DiaryBackfillOutcome.NeedsAck] 由调用侧（MainActivity）接弹窗，
     * 确认落 [SettingsManager.setKnowledgeGenAcked] 后重跑。
     */
    val diaryBackfill: com.meapet.mobile.diary.DiaryBackfill by lazy {
        com.meapet.mobile.diary.DiaryBackfill(
            collector = diaryMaterialCollector,
            generator = diaryGenerator,
            repository = knowledgeStore,
            // 守恒：每天生成的 b 计入当前值 a（人裁 2026-11-26）。
            onAffectionDelta = { delta -> settingsManager.adjustAffection(delta) },
        )
    }

    // ── 每日开场白（daily-opening-story）──────────────
    /**
     * RSS 抓取引擎：与取诗/天气同为短档，不与服务 LLM 的 300s 长档 apiClient 共用。
     * 抓取与解析的分工见 [com.meapet.mobile.rss.RssFetcher]（自己发请求、库只解析）。
     */
    private val rssFetcher: com.meapet.mobile.rss.RssFetcher by lazy {
        com.meapet.mobile.rss.RssFetcher(
            engine = KtorHttpClientEngine(
                connectTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS,
                requestTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS,
                socketTimeoutMillis = CLICK_POETRY_REQUEST_TIMEOUT_MS
            )
        )
    }

    /**
     * 开场白素材注册表（人裁 2026-12-02「谁注册就把什么作为 LLM 输入，源数量任意多」）：
     * 首批四源。加新源 = 这里的 list 加一行 + 新文件，Registry / 生成器 / 触发链零改动。
     */
    val openingRegistry: com.meapet.mobile.opening.OpeningSourceRegistry by lazy {
        com.meapet.mobile.opening.OpeningSourceRegistry(
            listOf(
                com.meapet.mobile.opening.DateTimeSource(),
                com.meapet.mobile.opening.TodayTodosSource(store = noteStore),
                com.meapet.mobile.opening.YesterdayDiarySource(store = knowledgeStore),
                com.meapet.mobile.rss.RssNewsSource(
                    fetcher = rssFetcher,
                    urls = { settingsManager.getDailyOpeningRssUrls() },
                ),
                // self-initiative M2（I2 已裁）：近因聊天素材源——注册进同一聚合，
                // 天然两消费者（开场白 + talkNow）；聚合文件零改动（反证 4/5 钉）。
                // 边界信号 = talkNow 的 AppLaunch 时间戳（进程内存态，跨场降级只影响近因格）。
                com.meapet.mobile.opening.ChatRecencySource(
                    conversationManager = conversationManager,
                    lastBoundaryMs = { talkNowLaunchBoundaryMs },
                ),
            )
        )
    }

    /**
     * 开场白生成器：运行时闸与日记同款口径——**功能启用 && 告知已处理** 才发请求
     * （闸在生成器不在调用侧）。模型暂复用聊天模型（与日记生成器同一残角）。
     */
    val openingGenerator: com.meapet.mobile.opening.OpeningGenerator by lazy {
        com.meapet.mobile.opening.OpeningGenerator(
            clientProvider = { apiClient },
            modelProvider = { settingsManager.getModel() },
            acked = {
                settingsManager.isDailyOpeningEnabled() && settingsManager.isDailyOpeningAcked()
            },
            language = { aiLanguage },
        )
    }

    /** 「每天只跑一次」守卫：日期在发起生成**前**落盘，失败/崩溃都不当天重跑（不双花 API）。 */
    val openingRunGuard: com.meapet.mobile.opening.DailyOpeningRunGuard by lazy {
        com.meapet.mobile.opening.DailyOpeningRunGuard(
            lastDate = { settingsManager.getOpeningLastDate() },
            markRun = { date -> settingsManager.setOpeningLastDate(date) },
        )
    }

    /**
     * 兜底选句持久化（dynamic-opening-fallback）：接 SettingsManager 的 `opening_fallback_pick` 键，
     * 与 opening_last_date 同口径——应用态运行进度，不进备份白名单。
     */
    private val fallbackPickStore: com.meapet.mobile.opening.fallback.FallbackPickStore by lazy {
        object : com.meapet.mobile.opening.fallback.FallbackPickStore {
            override fun load(): com.meapet.mobile.opening.fallback.PickState =
                com.meapet.mobile.opening.fallback.PickStateCodec.decode(
                    settingsManager.getOpeningFallbackPick()
                )

            override fun save(state: com.meapet.mobile.opening.fallback.PickState) {
                applicationScope.launch {
                    settingsManager.setOpeningFallbackPick(
                        com.meapet.mobile.opening.fallback.PickStateCodec.encode(state)
                    )
                }
            }
        }
    }

    /** 兜底响应选择器：规则表 + 独立 opening_fallbacks.xml 文案 + DataStore 选句状态。 */
    val openingFallbackSelector: com.meapet.mobile.opening.fallback.ResponseSelector by lazy {
        com.meapet.mobile.opening.fallback.ResponseSelector(
            rules = com.meapet.mobile.opening.fallback.DefaultRules.DEFAULT_RULES,
            store = fallbackPickStore,
            linesOf = { resId -> context.resources.getStringArray(resId).toList() },
        )
    }

    /**
     * 开场白编排：守卫 → 聚合注册源 → 判定实质输入 → 生成/本地兜底 → 以 assistant 角色消息进对话历史。
     * 调用侧（MainActivity）保证它在日记补记 **之后**跑，这样昨天那条读得到刚落库的日记。
     */
    val openingController: com.meapet.mobile.opening.OpeningController by lazy {
        com.meapet.mobile.opening.OpeningController(
            guard = openingRunGuard,
            registry = openingRegistry,
            generator = openingGenerator,
            conversationManager = conversationManager,
            enabled = { settingsManager.isDailyOpeningEnabled() },
            fallbackSelector = openingFallbackSelector,
        )
    }

    /**
     * M4 启动期前置门（非发起判据）：人裁 2026-12-02「日记先生成落库，开场白后生成并把刚落库的
     * 日记作为『昨天的回归』」。门由 MainActivity 拥有，在日记补记 settle + 统一页/升级页门控
     * 全过之后 [signalOpeningReady]；[DailyOpeningInstance] 只 await，内核与实例都不认识 UI 状态。
     */
    private val openingReady = CompletableDeferred<Unit>()
    fun awaitOpeningReady(): Deferred<Unit> = openingReady
    fun signalOpeningReady() {
        openingReady.complete(Unit)
    }

    /** M4 开场白结局单向投递通道（UI 只消费结局更新 openingStory / showAckPage，不指挥发起）。 */
    private val openingOutcomeChannel =
        Channel<com.meapet.mobile.opening.OpeningOutcome>(Channel.UNLIMITED)
    val openingOutcomes: kotlinx.coroutines.channels.ReceiveChannel<com.meapet.mobile.opening.OpeningOutcome>
        get() = openingOutcomeChannel

    /**
     * 知情闸注册表（unified-ack-gates，人裁 2026-12-02「这都需要注册」「统一页统一的目的是
     * 首开一次性展示，避免反复打扰用户」）：每条出端功能一个闸 = enabled 布尔 + notified 布尔。
     * 统一页只展示「启动可见 && enabled && 没告知过」的闸；做出选择即 notified，**一生一次、永不再问**
     * （旧「暂不→下次再问」轴作废）。默认关闭的功能首开不出现；设置页拨开关不弹窗、只落 enabled，
     * 告知在下次启动的统一页。新出端功能 = 在这里加一行，不再自建弹窗。
     */
    val ackRegistry: com.meapet.mobile.ack.AckRegistry by lazy {
        com.meapet.mobile.ack.AckRegistry(
            listOf(
                // 日记生成：enabled 出厂开 → 新装首开必出现；老用户 notified 已写 → 不出现。
                // 告知与云端寻找回退两格同写对齐人裁 2026-11-16「一起弹」。
                // 运行时闸仍在 DiaryGenerator：notified 未写不发请求（统一页在选择前补记不跑）。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.DIARY,
                    titleRes = com.meapet.mobile.R.string.knowledge_ack_title,
                    bodyRes = com.meapet.mobile.R.string.knowledge_ack_body,
                    disableRes = com.meapet.mobile.R.string.common_disable,
                    enableRes = com.meapet.mobile.R.string.common_enable,
                    enabled = { settingsManager.isDiaryGenerationEnabled() },
                    notified = { settingsManager.isKnowledgeGenAcked() },
                    onDecision = { accepted ->
                        settingsManager.setDiaryGenerationEnabled(accepted)
                        settingsManager.setKnowledgeGenAcked()
                        settingsManager.setKnowledgeCloudSweepAcked()
                    },
                ),
                // 点击取诗（hitokoto 随机线）：出厂关闭 → 首开不出现；设置页拨开关不弹窗，
                // 下次启动统一页出现这条告知（选不开启=关掉，选开启=知情后继续）。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.POETRY,
                    titleRes = com.meapet.mobile.R.string.settings_poetry_dialog_title,
                    bodyRes = com.meapet.mobile.R.string.settings_poetry_dialog_body,
                    bodyArgs = listOf(com.meapet.mobile.content.HitokotoClient.URL),
                    disableRes = com.meapet.mobile.R.string.common_disable,
                    enableRes = com.meapet.mobile.R.string.common_enable,
                    enabled = { settingsManager.isClickPoetryEnabled() },
                    notified = { settingsManager.isClickPoetryPrivacyAcked() },
                    onDecision = { accepted ->
                        settingsManager.setClickPoetryEnabled(accepted)
                        settingsManager.setClickPoetryPrivacyAcked()
                    },
                ),
                // 检索线（Tavily）：同上。运行时双闸口径不变（isClickPoetrySearchLive 读
                // enabled && acked）——告知没处理过就不外发关键词，安全口径不随注册制放宽。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.POETRY_SEARCH,
                    titleRes = com.meapet.mobile.R.string.settings_poetry_search_dialog_title,
                    bodyRes = com.meapet.mobile.R.string.settings_poetry_search_dialog_body,
                    bodyArgs = listOf(com.meapet.mobile.content.TavilyClient.URL),
                    disableRes = com.meapet.mobile.R.string.common_disable,
                    enableRes = com.meapet.mobile.R.string.common_enable,
                    enabled = { settingsManager.isClickPoetrySearchEnabled() },
                    notified = { settingsManager.isClickPoetrySearchPrivacyAcked() },
                    onDecision = { accepted ->
                        settingsManager.setClickPoetrySearchEnabled(accepted)
                        settingsManager.setClickPoetrySearchPrivacyAcked()
                    },
                ),
                // 备份「包里有什么」：恒不在启动页出现（startupVisible=false）——
                // 正文含「口令是你唯一的密钥、没有找回途径」，必须落在导出当场才起作用。
                // 注册它的意义：全部出端告知在一处可枚举、文案只此一份 id；动作侧 DataSettings 照旧告知。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.BACKUP,
                    titleRes = com.meapet.mobile.R.string.settings_data_what_inside_title,
                    bodyRes = com.meapet.mobile.R.string.settings_data_what_inside_body,
                    bodyArgs = listOf(com.meapet.mobile.backup.SettingsWhitelist.KEY_COUNT),
                    disableRes = com.meapet.mobile.R.string.common_disable,
                    enableRes = com.meapet.mobile.R.string.common_enable,
                    startupVisible = false,
                    enabled = { true },
                    notified = { settingsManager.isBackupNoticeAcked() },
                    onDecision = { _ -> settingsManager.setBackupNoticeAcked() },
                ),
                // 更新检查 opt-in：enabled 出厂开（默认档），notified=「答复过没有」——
                // 老首启必经一次 enable/disable 写入 → 老用户天然已答复，统一页零打扰（实测钉死）。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.UPDATE_CHECK,
                    titleRes = com.meapet.mobile.R.string.auto_update_opt_in_title,
                    bodyRes = com.meapet.mobile.R.string.auto_update_opt_in_body,
                    disableRes = com.meapet.mobile.R.string.auto_update_opt_in_disable,
                    enableRes = com.meapet.mobile.R.string.auto_update_opt_in_enable,
                    enabled = { settingsManager.isAutoUpdateCheckEnabled() },
                    notified = { settingsManager.isUpdateCheckResolved() },
                    onDecision = { accepted ->
                        settingsManager.setEnableAutoUpdateCheck(accepted)
                        settingsManager.setUpdateCheckResolved()
                    },
                ),
                // 每日开场白（daily-opening-story）：enabled 出厂开（人裁 2026-12-03）→ 新装首开必出现；
                // 老用户升级后 notified 未写 → 出现一次，选完永不再问。运行时闸在 OpeningGenerator
                // （enabled && acked 才发请求），注册制只管谁展示、何时确认。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.DAILY_OPENING,
                    titleRes = com.meapet.mobile.R.string.daily_opening_ack_title,
                    bodyRes = com.meapet.mobile.R.string.daily_opening_ack_body,
                    disableRes = com.meapet.mobile.R.string.common_disable,
                    enableRes = com.meapet.mobile.R.string.common_enable,
                    enabled = { settingsManager.isDailyOpeningEnabled() },
                    notified = { settingsManager.isDailyOpeningAcked() },
                    onDecision = { accepted ->
                        settingsManager.setDailyOpeningEnabled(accepted)
                        settingsManager.setDailyOpeningAcked()
                    },
                ),
                // 主动说点什么（self-initiative M2，I4 已裁 2026-12-27：出厂默认开 + AckGate 知情）：
                // 新装首开必出现；老用户升级后 notified 未写 → 出现一次，选完永不再问。
                // 运行时闸在 TalkNowGenerator（enabled && acked 才发请求），注册制只管谁展示、何时确认。
                com.meapet.mobile.ack.AckGate(
                    id = com.meapet.mobile.ack.AckGate.TALK_NOW,
                    titleRes = com.meapet.mobile.R.string.talk_now_ack_title,
                    bodyRes = com.meapet.mobile.R.string.talk_now_ack_body,
                    disableRes = com.meapet.mobile.R.string.common_disable,
                    enableRes = com.meapet.mobile.R.string.common_enable,
                    enabled = { settingsManager.isTalkNowEnabled() },
                    notified = { settingsManager.isTalkNowAcked() },
                    onDecision = { accepted ->
                        settingsManager.setTalkNowEnabled(accepted)
                        settingsManager.setTalkNowAcked()
                    },
                ),
            )
        )
    }

    /** 聊天服务（核心业务逻辑）。 */
    val chatService: ChatService by lazy {
        ChatService(
            clientProvider = { apiClient },
            conversationManager = conversationManager,
            settingsManager = settingsManager,
            postProcessScope = applicationScope,
            errorText = { res, args ->
                context.getString(res, *args)
            },
            language = { aiLanguage },
            knowledgeRetriever = knowledgeRetriever,
            config = config,
            // 统一工具注册表（llz tool-mode）：web 工具（独立开关）+ 记忆工具（记忆开启时）。
            // 关闭全部工具时传 null，不传 tools，行为与工具模式引进前逐字节一致。
            toolRegistry = buildToolRegistry(),
            providerStore = providerStore,
            // session-event-sourcing：append-only 事件日志真相源（RoomConversationStore 实现）
            sessionEventStore = roomConversationStore,
            // notes-todo：到点提醒注入（请求时判定，去重由 NoteReminder 承担）
            noteReminder = noteReminder,
            // attachment-input：聊天附件落盘存取（filesDir/chat_attachments）
            attachmentStore = attachmentStore,
            // unified-vision-module 阶段 4/5：附件投影分流问统一模块；
            // LOCAL 档本机看两腿（人裁 2026-12-20②「OCR 随本地识图绑定」）：看图走 visionService.localVlm
            // （LocalImageDescriber 接缝），读字走 ocrReader（它实现 LocalTextReader 接缝）。
            visionService = visionService,
            localImageDescriber = visionService.localVlm,
            localTextReader = ocrReader,
        )
    }

    /**
     * 桌宠保活系统（pet-keepalive-system）：与 initiativeKernel 平级的顶层系统（第十三层裁定），
     * 声明序紧随 [chatService] = 层级裁定的字面落地（仅次于聊天系统）。互不引用、
     * 消费者侧单向依赖（自发起 → 保活）。契约 = acquire/release（注册制，第十七层推导稿落码）。
     */
    val petKeepAlive: com.meapet.mobile.keepalive.PetKeepAlive by lazy {
        com.meapet.mobile.keepalive.PetKeepAlive(context)
    }

    /** 唤醒接收器侧的注册表入口（lazy 构建无副作用：起机器只发生在 acquire）。 */
    val keepAliveRegistry: com.meapet.mobile.keepalive.KeepAliveRegistry
        get() = petKeepAlive.registry

    /**
     * 桌宠自发起系统内核（self-initiative-system M1，A0/A5）：与 [petKeepAlive] 并列的第二顶层
     * 系统（A5 装配序 = 层级裁定的字面落地：chatService 之后两兄弟）。薄内核——注册表 + 闸链 +
     * 观测，无实例参数。依赖单向：本系统 → 保活（kernel 不引用保活；在场需求的 acquire/release
     * 接线在 warmUp 与 /quit）。
     * chat-busy 判据 = 现成 `ChatService.isTurnActive`（A4 已裁死，第十二层 17:29:45）；
     * 熄屏判据复用 `ScreenCaptureGuard.isInteractive` 先例（A4 第 2 位）。
     */
    val initiativeKernel: com.meapet.mobile.initiative.InitiativeKernel by lazy {
        com.meapet.mobile.initiative.InitiativeKernel(
            chatBusy = { chatService.isTurnActive },
            isScreenInteractive = { com.meapet.mobile.screen.ScreenCaptureGuard.isInteractive(context) },
            scope = applicationScope,
        )
    }

    /** 周期模块（A1 触发侧模范）：归属内核，挂 applicationScope——不挂 Activity / Service（第四层）。 */
    val initiativePacer: com.meapet.mobile.initiative.InitiativePacer get() = initiativeKernel.pacer

    /** M1 空实例（观测用，无用户可见产出；开关格 = I4 真裁格，M2 接线时裁，见 KDoc）。 */
    val noopInitiative: com.meapet.mobile.initiative.NoopInstance by lazy {
        com.meapet.mobile.initiative.NoopInstance(initiativeKernel).also { initiativeKernel.register(it) }
    }

    /**
     * talkNow 实例（self-initiative M2；A3 分槽形状的接线组装体，I1–I5 取值 2026-12-27 已裁）。
     * lazy 内 register 进内核；节拍在 warmUp 里 schedule（30min±5min 实时读设置）。
     */
    val talkNowInitiative: com.meapet.mobile.initiative.TalkNowInstance by lazy {
        com.meapet.mobile.initiative.TalkNowInstance(
            kernel = initiativeKernel,
            scope = applicationScope,
            registry = openingRegistry,
            generator = talkNowGenerator,
            conversationManager = conversationManager,
            presenter = talkNowPresenter,
            beatClock = initiativeBeatClock,
            settings = com.meapet.mobile.initiative.TalkNowInstance.TalkNowSettings(
                enabled = { settingsManager.isTalkNowEnabled() },
                onLaunch = { settingsManager.isTalkNowOnLaunch() },
                dailyCap = { settingsManager.getTalkNowDailyCap() },
                openingEnabled = { settingsManager.isDailyOpeningEnabled() },
                intervalSec = { settingsManager.getTalkNowIntervalSec() },
                jitterSec = { settingsManager.getTalkNowJitterSec() },
            ),
        ).also { initiativeKernel.register(it) }
    }

    /**
     * 周期识屏实例（self-initiative M3 收编；`FloatingLive2dService.startAutoScreenLoop` 退役）。
     * 节拍由 [initiativePacer] 供、熄屏由内核 InteractiveGate 拦、在途由 pacer 单拍在途吸收；
     * 呈现仍走 `FloatingLive2dService.runAutoScreenOnce` 通道（宿主退化为呈现宿主）。
     * 开关与参数现读既有设置键，注册进内核即成为周期模块第二个真实消费者。
     */
    val cycleScreenInstance: com.meapet.mobile.initiative.CycleScreenInstance by lazy {
        com.meapet.mobile.initiative.CycleScreenInstance(
            kernel = initiativeKernel,
            settings = com.meapet.mobile.initiative.CycleScreenInstance.CycleScreenSettings(
                enabled = { settingsManager.isScreenAutoTriggerEnabled() },
                intervalSec = { settingsManager.getScreenRecognitionIntervalSec() },
                jitterSec = { settingsManager.getScreenRecognitionJitterSec() },
            ),
            onBeatAction = {
                com.meapet.mobile.live2d.overlay.FloatingLive2dService.runAutoScreenOnce(this)
            },
        ).also { initiativeKernel.register(it) }
    }

    /**
     * 每日开场白实例（self-initiative M4 收编；`MainActivity` 直调退役）。
     * 纯事件型（AppLaunch），素材/生成模块 [openingRegistry] / [openingGenerator] /
     * [openingFallbackSelector] 的第二消费者（第一为 [talkNowInitiative]）；
     * 守卫、NeedsAck、BeatClock 记账全留实例私有，结局单向投递给 UI。
     */
    val dailyOpeningInstance: com.meapet.mobile.initiative.DailyOpeningInstance by lazy {
        com.meapet.mobile.initiative.DailyOpeningInstance(
            kernel = initiativeKernel,
            controller = openingController,
            enabled = { settingsManager.isDailyOpeningEnabled() },
            awaitReady = ::awaitOpeningReady,
            beatClock = initiativeBeatClock,
            scope = applicationScope,
            onOutcome = { openingOutcomeChannel.trySend(it) },
        ).also { initiativeKernel.register(it) }
    }

    /**
     * talkNow 生成器（生成侧二段形制的成员；闸 = enabled && acked，同开场白口径）。
     * 参数完全复用「当前选择」（人裁 2026-12-27）：temperature / max_tokens / protocol /
     * 档位 / compat 全部现读聊天侧同源，与 ChatService 主聊天与 compact 摘要同一取法
     * （档位走 resolveEffortWire 校验、compat 走 compatFor）。
     */
    val talkNowGenerator: com.meapet.mobile.initiative.TalkNowGenerator by lazy {
        com.meapet.mobile.initiative.TalkNowGenerator(
            clientProvider = { apiClient },
            modelProvider = { settingsManager.getModel() },
            acked = { settingsManager.isTalkNowEnabled() && settingsManager.isTalkNowAcked() },
            language = { aiLanguage },
            protocolProvider = { settingsManager.getProtocol() },
            temperatureProvider = { settingsManager.getTemperature() },
            maxTokensProvider = { settingsManager.getMaxTokens() },
            effortProvider = {
                val model = settingsManager.getModel()
                val wire = settingsManager.getReasoningEffort()
                val providerId = providerStore.providerForModel(model)?.id
                if (providerId == null) wire
                else com.meapet.mobile.chat.ChatService.resolveEffortWire(wire, providerStore.effortsFor(providerId, model).values)
            },
            compatProvider = { providerStore.compatFor(settingsManager.getModel()) },
        )
    }

    val talkNowPresenter: com.meapet.mobile.initiative.TalkNowPresenter by lazy {
        com.meapet.mobile.initiative.TalkNowPresenter(
            context = context,
            overlayActive = { com.meapet.mobile.live2d.Live2dRenderState.overlayActive.value },
            appInForeground = { com.meapet.mobile.core.AppForegroundState.inForeground.value },
            speakOverlay = { msg ->
                ttsManager.speak(msg, com.meapet.mobile.tts.TtsManager.Source.OVERLAY)
            },
        )
    }

    /** 共享「上次主动出声」时间戳（I5 装配落点：talkNow 的 MinGap 读它，开场白出声时 mark）。 */
    val initiativeBeatClock = com.meapet.mobile.initiative.InitiativeBeatClock()

    /**
     * 上次 AppLaunch 的时刻（ChatRecencySource 的事件边界信号；进程内存态）。
     * MainActivity 在 onCreate（冷启）与 onNewIntent（热启）两路经 [noteAppLaunchForInitiative] 落它。
     */
    @Volatile
    var talkNowLaunchBoundaryMs: Long? = null
        private set

    /** App 启动事件进自发起系统：记近因边界 + 派发 AppLaunch（A3 事件型触发的入口）。 */
    fun noteAppLaunchForInitiative() {
        talkNowLaunchBoundaryMs = System.currentTimeMillis()
        // 不在这里立常驻在场需求（免检判据已剔除，2026-12-28 真机反证裁定）：
        // 「用户亲手点开 App 照常在场」等于「恒复活」——开机后桌面会以 MAIN/LAUNCHER 拉起
        // MainActivity，任何档位都会被这条免检架空。在场判据只有一格：复活档 + 上次窗在旗标，
        // 由 [reconcileInitiativePresence] 统一裁决，AppLaunch 只管事件派发。
        // touch lazy 保证实例已注册——warmUp 还没跑到时 dispatch 才不会没人接（lazy 构建不读设置值）。
        talkNowInitiative
        dailyOpeningInstance
        initiativeKernel.dispatch(com.meapet.mobile.initiative.InitiativeEvent.AppLaunch)
    }

    /**
     * 按当前设置重排 talkNow 节拍（实例自带 [com.meapet.mobile.initiative.BeatSpec] 现读，
     * 内核只按 id 重排、不认设置键；改设置即生效）。
     */
    fun rescheduleTalkNowBeat() {
        initiativeKernel.reschedule(com.meapet.mobile.initiative.TalkNowInstance.TALK_NOW_ID)
    }

    /** talkNow 自己的参数订阅：改周期/抖动只重排它自己的拍，与在场需求无关。 */
    private suspend fun observeTalkNowParams() {
        combine(
            settingsManager.talkNowIntervalSecFlow,
            settingsManager.talkNowJitterSecFlow,
        ) { x, p -> x to p }
            .distinctUntilChanged()
            .collect { rescheduleTalkNowBeat() }
    }

    /** 周期识屏自己的参数订阅：改周期/抖动只重排它自己的拍，与在场需求无关。 */
    private suspend fun observeCycleScreenParams() {
        combine(
            settingsManager.screenRecognitionIntervalSecFlow,
            settingsManager.screenRecognitionJitterSecFlow,
        ) { x, p -> x to p }
            .distinctUntilChanged()
            .collect { initiativeKernel.reschedule(com.meapet.mobile.initiative.CycleScreenInstance.CYCLE_SCREEN_ID) }
    }

    // ── 自发起在场（I7 复活仲裁的装配面）──────────────────

    /**
     * 自发起在场是否已在本进程立起（内存态，同保活注册表——随进程生死、不残留）。
     *
     * 只记 [PetKeepAlive.INITIATIVE_CONSUMER] 这一个消费者声明是否立起，与实例节拍无关。
     * BOOT 抢跑的那一发 acquire（判红④保生存）**不算立起**：它只抬进程优先级；
     * 补起还是撤除由 [reconcileInitiativePresence] 按复活档裁决——「先抢生存、后 reconcile」。
     */
    @Volatile
    private var initiativePresenceArmed: Boolean = false

    /**
     * 复活裁决是否已落定（null = 未裁）。接收器侧 [shouldGrabBootSurvival] 同步读它：
     * 判红④要的是「BOOT 到达即同步 acquire 赶在 LMK 之前」，这一发不能等 DataStore 快照；
     * 若裁决已经落定且判「不复活」，BOOT 广播晚到时就不该再抢跑立起在场。
     */
    @Volatile
    private var revivalDecided: Boolean? = null

    /** 接收器侧同步问：BOOT 这一拍该不该抢跑 acquire（无磁盘 IO，不拖 `onReceive`）。 */
    fun shouldGrabBootSurvival(): Boolean = revivalDecided != false

    /**
     * 立起自发起在场 = **只** acquire [PetKeepAlive.INITIATIVE_CONSUMER]。
     *
     * 节拍与在场需求完全无关：实例注册即上线、按自身开关与闸链运行，不由此函数排程；
     * 这里只是保活注册表的一个消费者声明，由 [reconcileInitiativePresence] 按复活档裁决。
     */
    private fun ensureInitiativePresence() {
        if (initiativePresenceArmed) return
        initiativePresenceArmed = true
        petKeepAlive.acquire(
            com.meapet.mobile.keepalive.PetKeepAlive.INITIATIVE_CONSUMER,
            com.meapet.mobile.keepalive.KeepAliveKind.Background,
            com.meapet.mobile.keepalive.RestartPolicy.Sticky,
        )
    }

    /**
     * 撤除自发起在场 = **只** release [PetKeepAlive.INITIATIVE_CONSUMER]（不碰任何实例节拍）。
     *
     * 含 BOOT 抢跑那一发——`release` 对不存在的声明本身静默，两处调用点幂等重叠。
     * 注册表空 → `PetKeepAlive` 回调自动撤闹钟链、停保活机器、1002 常驻通知消失；
     * 实例节拍照进程生命周期与自身开关运行，不因「不复活」连坐停摆。
     */
    private fun disarmInitiativePresence(reason: String) {
        initiativePresenceArmed = false
        petKeepAlive.release(com.meapet.mobile.keepalive.PetKeepAlive.INITIATIVE_CONSUMER)
        Log.i(TAG, "自发起在场撤除：$reason")
    }

    /**
     * 在场复活裁决（I7，人裁 2026-12-28 三档 + 2026-12-28 真机反证更正）。
     *
     * **唯一判据 = 复活档 + 上次窗在旗标**（[ReviveMode.shouldRevive]），不设任何免检：
     * 2026-12-28 真机实测旧实现把「用户点开 App」当免检，开机时桌面以 MAIN/LAUNCHER
     * 拉起 MainActivity（比 BOOT_COMPLETED 早 1.03s）就把档2架空了——「用户亲手点开 App
     * 照常在场」等于「恒复活」。故删去该免检，在场判据只此一格。
     *
     * 跑在 warmUp 的 `awaitLoaded()` 之后——判据要读两格持久事实，快照没就绪读不到真值；
     * 绝不跑在 `onReceive` 同步段（判红④：boot 冷启 cached 态 adj 905、LMK 在 onReceive 后 ~28ms 下刀）。
     * 抢跑 acquire 由 `onBootWakeup` 同步承担，这里按裁决补全或撤除（「先抢生存、后 reconcile」）。
     *
     * 射程（人裁「连同悬浮窗本体一起重开」）：档 OVERLAY 且旗标真时，
     * [ReviveMode.shouldReopenOverlay] 为真 → acquire `WINDOW_CONSUMER` + 起窗宿主。
     * 陷阱规避：档 OVERLAY 的判据是旗标本身——被系统杀不自动等于复活，没有悬浮窗时不复活，
     * 不滑进「无窗也复活」的纯复活档；出厂旗标假＝没开过窗的人第一次 BOOT 不复活。
     */
    private suspend fun reconcileInitiativePresence() {
        val mode = settingsManager.getOverlayReviveMode()
        val lastPresent = settingsManager.isOverlayLastPresent()
        val revive = mode.shouldRevive(lastPresent)
        val reopen = mode.shouldReopenOverlay(lastPresent)
        revivalDecided = revive
        Log.i(TAG, "在场复活裁决：mode=$mode lastPresent=$lastPresent → revive=$revive reopenWindow=$reopen")
        if (!revive) {
            disarmInitiativePresence("复活档=$mode 且上次窗在=$lastPresent（不复活）")
            return
        }
        ensureInitiativePresence()
        if (reopen) reopenOverlayForRevive()
    }

    /**
     * 复活射程（人裁 2026-12-28「连同悬浮窗本体一起重开」）：BOOT 复活时把悬浮窗服务重新开起来。
     *
     * 先 acquire [PetKeepAlive.WINDOW_CONSUMER] 再起窗宿主——与 `MainActivity.startOverlayAndGoBack`
     * 同一口径，注册表如实记着「窗在」。权限缺失时不抢这一次：服务 `onCreate` 自己会 stopSelf
     * 并留一行 log，我们不该在它起不来的前提下先立一条窗在场声明。
     */
    private fun reopenOverlayForRevive() {
        if (!android.provider.Settings.canDrawOverlays(context)) {
            Log.w(TAG, "复活重开窗跳过：悬浮窗权限不在（canDrawOverlays=false）")
            return
        }
        if (com.meapet.mobile.live2d.Live2dRenderState.overlayActive.value) return
        petKeepAlive.acquire(
            com.meapet.mobile.keepalive.PetKeepAlive.WINDOW_CONSUMER,
            com.meapet.mobile.keepalive.KeepAliveKind.WithWindow,
            com.meapet.mobile.keepalive.RestartPolicy.NotSticky,
        )
        com.meapet.mobile.live2d.overlay.FloatingLive2dService.start(context)
        Log.i(TAG, "复活重开窗：悬浮窗服务已起（BOOT 复活射程，人裁 2026-12-28）")
    }

    /** 旗标写入串行闸：加窗落真与关窗落假不得并发交错，否则后到的写入可能被先发的协程覆写。 */
    private val overlayFlagMutex = Mutex()

    /**
     * 落「上次窗在」旗标（I7 复活判据的输入格，人裁 2026-12-28）。
     *
     * 所有出口统一走这一个写入口：窗宿主（加窗成功真 / 三击关窗假 / 菜单关窗假）、
     * 主界面开关关窗、权限页开关关窗、`/quit`。`onDestroy` 不调它——服务被系统杀时
     * onDestroy 也照跑，在那儿落假会把「意外」写成「真退出」。
     *
     * **落假 = 明确退出**：除了旗标落假，还须撤掉自发起在场（[disarmInitiativePresence]）。
     * 2026-12-29 真机判红：档2 复活后主动关窗，旗标确实落假、窗也撤了，却仍持
     * `INITIATIVE_CONSUMER` + 两条节拍 + 闹钟链 + 1002 常驻通知——「明确退出」成了只关窗、
     * 不退出在场（与 `/quit` 的全撤不对称）。落假时一并撤，才对得上「明确退出后不复活」。
     * fire-and-forget + Mutex 串行：不挡关窗路径，且并发写入按到序落盘；写失败只留一行 log。
     */
    fun markOverlayLastPresent(present: Boolean) {
        applicationScope.launch {
            overlayFlagMutex.withLock {
                runCatching { settingsManager.setOverlayLastPresent(present) }
                    .onFailure { Log.w(TAG, "窗在旗标写入失败 present=$present: ${it.message}") }
                if (!present) {
                    // 档3（ALWAYS = 任何情况都复活 = 恒保活）：关窗只落旗标，不撤自发起在场。
                    // 恒保活是档3 的定义本身——关窗撤保活会让「恒」出现例外；窗本体由关窗方
                    // release(WINDOW_CONSUMER) 正常撤掉，注册表里只剩 INITIATIVE_CONSUMER，
                    // 保活机器、1002、闹钟链与两条节拍照常在。
                    // 档1/档2 则仍一并撤在场（明确退出后不复活）。/quit 由 ChatScreen 独立全撤。
                    if (settingsManager.getOverlayReviveMode() == com.meapet.mobile.keepalive.ReviveMode.ALWAYS) {
                        Log.i(TAG, "明确退出落假：档3 恒保活，只落旗标、不撤在场")
                    } else {
                        disarmInitiativePresence("明确退出：主动关窗 /quit（旗标落假，一并撤在场）")
                    }
                }
            }
        }
    }

    /** 本地 VLM 描述器（readers/LocalVlmReader）：引擎懒取仍走 [smolVlmEngine]
     *  （模型未导入返回 null，描述器据此返回 null，调用方如实说明，不替用户加载权重）。 */
    val localVlmReader: com.meapet.mobile.vision.readers.LocalVlmReader by lazy {
        com.meapet.mobile.vision.readers.LocalVlmReader { smolVlmEngine }
    }

    /** 端侧 OCR 读字器（readers/OcrReader）：引擎懒取仍走 [ppOcrEngine]。 */
    val ocrReader: com.meapet.mobile.vision.readers.OcrReader by lazy {
        com.meapet.mobile.vision.readers.OcrReader { ppOcrEngine }
    }

    /** 云端两模型描述器（readers/CloudTwoModelReader，原 ChatService.describeImage 迁入）。 */
    val cloudTwoModelReader: com.meapet.mobile.vision.readers.CloudTwoModelReader by lazy {
        com.meapet.mobile.vision.readers.CloudTwoModelReader(
            clientProvider = { apiClient },
            settingsManager = settingsManager,
            failure = visionFailure,
            errorText = { res, args -> context.getString(res, *args) },
            language = { aiLanguage },
        )
    }

    /** 熔断计数的唯一实例（识屏编排/两模型 reader/ChatService 共用同一 SettingsManager 真值源）。 */
    val visionFailure: com.meapet.mobile.vision.VisionFailure by lazy {
        com.meapet.mobile.vision.VisionFailure(settingsManager)
    }

    /** 聊天附件落盘存取（attachment-input）：选图器 URI → 私有目录复制/压缩。 */
    val attachmentStore: com.meapet.mobile.chat.AttachmentStore by lazy {
        com.meapet.mobile.chat.AttachmentStore(context)
    }

    // ── 音乐（music-player）────────────────────────────
    /** 曲库存储与映射层：私有目录扫描＝曲库档，歌单是条目 ↔ 盘 的多对多映射。 */
    val musicLibrary: com.meapet.mobile.music.MusicLibrary by lazy {
        com.meapet.mobile.music.MusicLibrary(context)
    }

    /** 音乐侧六个设置键的读写（键名真值在 SettingsKeys，是否进包在 BackupExportKeys）。 */
    val musicStore: com.meapet.mobile.music.MusicStore by lazy {
        com.meapet.mobile.music.MusicStore(context)
    }

    /**
     * 播放内核：常驻在容器上，被音乐页、悬浮窗、最小组件三头消费同一实例
     * （形制同 [ttsManager] / [chatService]——跨页共享的东西落 container，不落 VM）。
     * 保活需求登记经 [petKeepAlive]（M 迁移 12-26）；声明序 petKeepAlive 在前，依赖顺。
     */
    val musicPlayback: com.meapet.mobile.music.MusicPlayback by lazy {
        com.meapet.mobile.music.MusicPlayback(context, musicStore, musicLibrary, petKeepAlive)
    }

    /**
     * 构建一次会话的工具注册表。
     * - web 工具：仅当独立开关打开时挂（llz 7f96bd2，不受记忆模式门控）；
     */
    private fun buildToolRegistry(): com.meapet.mobile.chat.tools.ToolRegistry? {
        val tools = mutableListOf<com.meapet.mobile.chat.tools.Tool>()
        val hooks = mutableListOf<com.meapet.mobile.chat.tools.TurnScoped>()

        // 四档滑条：OFF 不装工具；DEEPSEEK/ANYSEARCH 各装一对工具；CUSTOM 只装 web_search。
        val webMode = settingsManager.getWebSearchProvider()
        if (webMode != com.meapet.mobile.config.WebSearchProviderId.OFF) {
            val (chatBaseUrl, chatApiKey) = settingsManager.getApiConnection()
            val factory = com.meapet.mobile.search.WebToolFactory(
                com.meapet.mobile.client.JsonHttpClient(
                    KtorHttpClientEngine(
                        connectTimeoutMillis = 15_000,
                        requestTimeoutMillis = 15_000,
                        socketTimeoutMillis = 15_000
                    )
                )
            )
            tools += factory.create(
                mode = webMode,
                chatBaseUrl = chatBaseUrl,
                chatApiKey = chatApiKey,
                anySearchKey = settingsManager.getWebSearchAnySearchKey(),
                customProtocol = settingsManager.getWebSearchCustomProtocol(),
                customEndpoint = settingsManager.getWebSearchCustomEndpoint(),
                customKey = settingsManager.getWebSearchCustomKey(),
            )
        }

        // 记事本工具（notes-todo 双主体之 AI 侧）：始终挂载。
        tools += com.meapet.mobile.notes.tools.NoteToolExecutor(noteStore).asTools()

        if (tools.isEmpty()) return null
        // MCP 工具是动态快照：注册表每轮现取，服务器刷新/断开不影响 ChatService 单例。
        return com.meapet.mobile.chat.tools.ToolRegistry(
            tools = tools,
            turnHooks = hooks,
            dynamicTools = { mcpManager.currentTools() },
        )
    }

    /**
     * MCP（Model Context Protocol）服务器管理器：设置页里配的远程工具服务器，
     * 握手后把 `tools/list` 包成模型可调用的工具。
     *
     * 与 web/记事本工具不同，MCP 工具是**运行时**发现的，所以不进 [buildToolRegistry]
     * 的固定列表，而是作为动态来源挂进同一个注册表。
     */
    val mcpManager: com.meapet.mobile.mcp.McpManager by lazy {
        com.meapet.mobile.mcp.McpManager(
            settings = settingsManager,
            scope = applicationScope,
            clientVersion = readAppVersion(),
        )
    }

    /** 应用级协程作用域（用于非 UI 的后台任务）。 */
    val applicationScope: CoroutineScope by lazy {
        CoroutineScope(Dispatchers.Default + SupervisorJob())
    }

    /** 上下文容量提供者（手动值 > 探测缓存 > 兜底），llz 9b08e9d。 */
    val contextCapacity: com.meapet.mobile.client.ContextCapacityProvider by lazy {
        com.meapet.mobile.client.ContextCapacityProvider(
            settingsManager = settingsManager,
            clientFactory = { apiClient },
            scope = applicationScope,
            providerStore = providerStore
        )
    }

    /** 版本更新检测（独立 HTTP 引擎，不与用户 API Key 绑定）。 */
    val updateChecker: UpdateChecker by lazy {
        UpdateChecker(
            currentVersionProvider = { readAppVersion() },
            text = { res, args -> context.getString(res, *args) },
        )
    }

    /** 主界面背景壁纸导入与清理（相册 URI → filesDir）。 */
    val wallpaperStore: WallpaperStore by lazy {
        WallpaperStore(context)
    }

    /** 助手头像（图片档）的取图、裁剪落地与清理。 */
    val avatarStore: com.meapet.mobile.avatar.AvatarStore by lazy {
        com.meapet.mobile.avatar.AvatarStore(context)
    }

    /**
     * 识屏「读 / 不读」闸（总开关 + 黑名单）。
     *
     * 由 [com.meapet.mobile.screen.ScreenRecognitionService] 在窗口状态事件里发布前台快照，
     * 由识屏设置页观察；判据同步读 [settingsManager] 内存快照。
     */
    val screenRecognitionGate: ScreenRecognitionGate by lazy {
        ScreenRecognitionGate(settingsManager)
    }

    /**
     * 识屏即时读取编排（片 2a 文本通道 + 片 2b 图像通道 + 片 3 白名单预置物分流）。
     *
     * 由触发通路（聊天页关键词、悬浮「识屏」菜单）调用 [com.meapet.mobile.screen.ScreenRecognitionController.readScreen]
     * 读一次屏幕（文字通道直读；图像通道经子开关与有字检测裁）；服务由
     * [com.meapet.mobile.screen.ScreenRecognitionService] 在连接时自行注册。
     */
    val screenRecognitionController: ScreenRecognitionController by lazy {
        ScreenRecognitionController(
            context, screenRecognitionGate, settingsManager, entryHealth,
            ocrReader = ocrReader,
            localVlmReader = localVlmReader,
        )
    }

    /** 白名单条目失效计数（进程内存，跨调用共享；重启自然清零）。 */
    val entryHealth: EntryHealth by lazy { EntryHealth() }

    /**
     * 识屏「读 → 组装 → 发送」编排（片 6′）：两条触发通路共用，按
     * [com.meapet.mobile.vision.VisionService.decide]（识图模块）分流到本地分支或云端视觉分支。
     */
    val screenAskFlow: ScreenAskFlow by lazy {
        ScreenAskFlow(screenRecognitionController, chatService, visionService)
    }

    /**
     * 统一识图模块（unified-vision-module）：能力判定 / 路由 / 编码 / 失败记账的统一门面。
     * 阶段 2 并联运行——识屏与附件的现有调用方尚未切过来（阶段 3/4 切）。
     * `vlmReady` 只查模型文件是否齐备，**不触发**引擎构建（判定不该替用户加载权重）。
     */
    val visionService: com.meapet.mobile.vision.VisionService by lazy {
        val capability = com.meapet.mobile.vision.VisionCapability(
            settingsManager = settingsManager,
            providerStore = providerStore,
            vlmReadyProvider = { smolVlmModelManager.isModelReady() },
        )
        com.meapet.mobile.vision.VisionService(
            capability = capability,
            router = com.meapet.mobile.vision.VisionRouter(capability),
            failure = visionFailure,
            // 阶段 5：readers 进门面——看画面两支（本地 VLM / 云端两模型）都经统一入口。
            localVlm = localVlmReader,
            cloudTwoModel = cloudTwoModelReader,
        )
    }

    /** OCR 模型（det/rec/字典三件）本地导入与状态（不打进 APK、不下载）。 */
    val ppOcrModelManager: PpOcrModelManager by lazy {
        PpOcrModelManager(context)
    }

    private val ocrEngineLock = Any()

    @Volatile
    private var _ppOcrEngine: PpOcrEngine? = null

    /**
     * 端侧 PP-OCRv4 引擎：三件模型齐备时懒建（首次识别才读 det+rec 权重）；缺模型返回 null，
     * 调用方据此跳过图像通道——绝不崩（对齐参考工厂的保守降级）。
     */
    val ppOcrEngine: PpOcrEngine?
        get() {
            if (!ppOcrModelManager.isModelReady()) return null
            return _ppOcrEngine ?: synchronized(ocrEngineLock) {
                _ppOcrEngine ?: runCatching {
                    PpOcrEngine(ppOcrModelManager, skipTopPx = statusBarHeightPx())
                }.onFailure { Log.w(TAG, "OCR 引擎构建失败", it) }.getOrNull()?.also { _ppOcrEngine = it }
            }
        }

    /** 本地识图模型（SmolVLM2 三件套 + 词表）的本地导入与状态（不打进 APK、不下载）。 */
    val smolVlmModelManager: SmolVlmModelManager by lazy {
        SmolVlmModelManager(context)
    }

    /** fa-asr 端侧识别模型（Paraformer + Silero VAD）的本地导入与状态（DLC 包、不打进 APK、不下载）。 */
    val asrModelManager: com.meapet.mobile.asr.AsrModelManager by lazy {
        com.meapet.mobile.asr.AsrModelManager(context)
    }

    /** fa-screen-translate 端侧翻译模型（Hy-MT3 q4f16 ONNX）的本地导入与状态。 */
    val translationModelManager: com.meapet.mobile.tts.translation.TranslationModelManager by lazy {
        com.meapet.mobile.tts.translation.TranslationModelManager(context)
    }

    /** 语义嵌入模型（Qwen3-Embedding int8 + 词表）的本地导入与状态（本地导入、不打进 APK、不下载）。 */
    val embeddingModelManager: EmbeddingModelManager by lazy {
        EmbeddingModelManager(context)
    }

    /**
     * 嵌入引擎：模型未装载时 [EmbeddingEngine.isReady] 为 false，构造本身零资源
     * （session/tokenizer 都在首次 embed 时才懒建），所以不做可空懒建那套。
     */
    val embeddingEngine: EmbeddingEngine by lazy {
        EmbeddingEngine(embeddingModelManager)
    }

    /** 事件向量索引（knowledge_vec 旁挂表 + 内存快照）。 */
    val eventVectorIndex: EventVectorIndex by lazy {
        com.meapet.mobile.db.RoomEventVectorIndex(roomKnowledgeStore, EmbeddingEngine.EMBED_DIM)
    }

    /** 向量重嵌服务（写路 D5 异步重嵌 + 装载/导入后的全量回填）。 */
    val embeddingIndexer: EmbeddingIndexer by lazy {
        EmbeddingIndexer(embeddingEngine, eventVectorIndex, applicationScope)
    }

    /** 重新导入/删除嵌入模型前释放旧引擎（session/native 内存），下次 embed 按新模型重建。 */
    fun releaseEmbeddingEngine() {
        embeddingEngine.close()
    }

    private val smolVlmLock = Any()

    @Volatile
    private var _smolVlmEngine: SmolVlmEngine? = null

    /** 端侧识图引擎：四件齐备时懒建（首次识别才读权重）；缺模型返回 null，调用方据此跳过。 */
    val smolVlmEngine: SmolVlmEngine?
        get() {
            if (!smolVlmModelManager.isModelReady()) return null
            return _smolVlmEngine ?: synchronized(smolVlmLock) {
                _smolVlmEngine ?: runCatching {
                    SmolVlmEngine(smolVlmModelManager)
                }.onFailure { Log.w(TAG, "识图引擎构建失败", it) }.getOrNull()?.also { _smolVlmEngine = it }
            }
        }

    /** 重新导入/删除模型前释放旧引擎。 */
    fun releaseSmolVlmEngine() {
        synchronized(smolVlmLock) {
            _smolVlmEngine?.close()
            _smolVlmEngine = null
        }
    }

    /** 重新导入模型前释放旧引擎（session/native 内存），下次访问按新模型重建。 */
    fun releaseOcrEngine() {
        synchronized(ocrEngineLock) {
            _ppOcrEngine?.close()
            _ppOcrEngine = null
        }
    }

    /** 系统状态栏像素高；取不到返回 0（=不启用伪框过滤）。 */
    private fun statusBarHeightPx(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    /** 数据导出/导入的 SAF 暂存层（口令不过这里）。 */
    val backupService: BackupService by lazy {
        BackupService(context)
    }

    /**
     * 造一个把导入条目落到真实存储的执行体。
     *
     * 不是 lazy 单例：暂存格由调用方（BackupService）按次给出，装的是那一次导入的
     * 旧图副本。设置类落地后热刷一次 [reloadClient]——否则换完包还拿着旧 Base URL。
     */
    fun newBackupApplier(stashDir: File): AppBackupApplier = AppBackupApplier(
        settings = settingsManager,
        conversationStore = conversationStore,
        conversationManager = conversationManager,
        memory = memoryStore,
        knowledge = knowledgeStore,
        noteStore = noteStore,
        wallpaper = wallpaperStore,
        avatar = avatarStore,
        stashDir = stashDir,
        petRoot = File(context.filesDir, com.meapet.mobile.live2d.PetFiles.ROOT_DIR),
        chatAttachmentsDir = File(context.filesDir, com.meapet.mobile.chat.AttachmentStore.CHAT_ATTACHMENTS_DIR),
        musicDir = File(context.filesDir, com.meapet.mobile.music.MusicLibrary.DIRECTORY_NAME),
        onPetFormChanged = {
            // 备份换掉的正是「选中的那套」，上一套的加载失败说明到此到期（见 PetFormLoadFailure）。
            com.meapet.mobile.live2d.PetFormLoadFailure.clear()
            com.meapet.mobile.live2d.PetFormApplier.apply(context, settingsManager.getPetForm())
            // 校准跟着形象走（pet-hitbox-debt）：包里的 pet_calib_<选中值> 已随设置导入落盘，
            // 这里按新选中的那套装配进运行时对象，否则新形象用的还是上一套的补偿值。
            val form = settingsManager.getPetForm()
            com.meapet.mobile.live2d.PetPlacement.setCalib(
                settingsManager.getPetCalibX(form), settingsManager.getPetCalibY(form)
            )
            com.meapet.mobile.live2d.PetFormsRevision.bump()
        },
        onSettingsChanged = {
            reloadClient()
            // 设置（端点/模型/Key）变更后容量缓存失效并后台重探（llz 9b08e9d）
            contextCapacity.refresh()
        },
        runImportConversion = { text -> runImportConversion(text) },
        applyLocalStateHook = { patch ->
            // 2026-12-07 严格口径：搜索历史与清除锚点随包走，且「包里没有某项」不动当前状态。
            val history = com.meapet.mobile.settings.DiarySearchHistoryStore(context)
            val oldSearch = history.exportRaw()
            val oldCleared = knowledgeStore.clearedOn()?.toString()
            patch["search_history"]?.let { history.importRaw(it) }
            patch["knowledge_cleared"]?.let { day -> knowledgeStore.setClearedOn(java.time.LocalDate.parse(day)) }
            suspend {
                patch["search_history"]?.let { history.importRaw(oldSearch) }
                patch["knowledge_cleared"]?.let {
                    knowledgeStore.setClearedOn(oldCleared?.let { d -> java.time.LocalDate.parse(d) })
                }
            }
        }
    )

    /** 生命周期管理器。 */
    val lifecycleManager: LifecycleManager by lazy {
        LifecycleManager(
            trimMemoryCallback = { level ->
                // 只做日志，不在这里调 suspend 函数（系统回调可能在任何线程触发，
                // 且此时各 lazy 组件可能尚未初始化，容易导致崩溃）
                // TRIM_MEMORY_MODERATE/COMPLETE 从 API 34 起不再下发，改用仍有效的 BACKGROUND 档
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                    Log.i(TAG, "系统内存紧张（level=$level），由各组件自行在下次操作时清理")
                }
            }
        )
    }

    // ── TTS 语音 ──────────────────────────────────────

    /** TTS 模型包（model.onnx + lexicon + tokens + fsts）下载与状态管理。 */
    val ttsModelManager: TtsModelManager by lazy {
        TtsModelManager(context)
    }

    /** sherpa-onnx 合成引擎（懒加载 75MB 模型 + 8.9MB lexicon）。 */
    private val sherpaTtsEngine: TtsEngine by lazy {
        SherpaTtsEngine(ttsModelManager)
    }

    /**
     * 文本归一化：拉丁小写 + 英文 OOV 逐字母兜底 + 日语上下文改写。
     * 两个资产（ja_reading_map.json / en_words.bloom）都在首次合成（IO 线程）时懒加载。
     */
    private val ttsTextNormalizer: TtsTextNormalizer by lazy {
        val bloom = lazy { EnglishBloomIndex.load(context) }
        TtsTextNormalizer(
            mapProvider = { JaReadingMapLoader.load(context) },
            knownEnglishWord = { word -> bloom.value.mightContain(word) },
        )
    }

    /** TTS 门面：开关判断、归一化、整段合成播放。 */
    val ttsManager: TtsManager by lazy {
        TtsManager(
            settingsManager = settingsManager,
            modelManager = ttsModelManager,
            engine = sherpaTtsEngine,
            normalizer = ttsTextNormalizer,
            player = TtsAudioPlayer(),
            scope = applicationScope,
        ).also { wireVoiceMutex() }
    }

    /**
     * 接线触摸语音 ↔ TTS 互斥（经 Live2dDelegate 的进程级 hook，避免包间反向依赖）：
     * - 触摸语音触发时若 TTS 在播，先停 TTS；
     * - TTS 开始播放时停掉未完触摸语音。
     */
    private fun wireVoiceMutex() {
        // 触摸语音触发时若 TTS 在播，先停 TTS
        com.meapet.mobile.live2d.Live2dDelegate.ttsPlayingChecker = { ttsManager.isPlaying.value }
        com.meapet.mobile.live2d.Live2dDelegate.ttsStopper = { ttsManager.stop() }
        // TTS 开始播放时停掉未完的触摸语音
        TtsManager.onPlaybackStart = {
            com.meapet.mobile.live2d.Live2dDelegate.getInstance().stopTouchVoices()
        }
    }

    // ── 点击取诗 ──────────────────────────────────────

    /**
     * 检索线是否**生效**（桌面 `participating_sources` 双闸同形）：开关 + 已确认告知 +
     * 关键词表非空。手改存储把 enabled 拧成 true 而没点过告知不算生效——不许外发关键词。
     * 告知的统一页口径（unified-ack-gates）不放宽这一运行时判定：拨开关到统一页处理之间不发。
     */
    private fun isClickPoetrySearchLive(): Boolean =
        settingsManager.isClickPoetrySearchEnabled() &&
            settingsManager.isClickPoetrySearchPrivacyAcked() &&
            settingsManager.getClickPoetrySearchKeywords().isNotEmpty()

    /**
     * 单击取诗门控：两线各自掷签、检索优先（人工裁决 2026-10-18，修复共享概率把
     * 随机线实际命中率挤成 0 的问题）——检索线生效且有独立概率（开发者选项，
     * 0=从不，100=每次）则先掷它；不中再掷随机线（原有概率）。两签皆不中=NONE。
     * 同步读内存快照，任意线程可调；悬浮窗与主界面共用这一道闸。
     *
     * 注意口径：检索线**掷签不中**不等于"检索失败"——那只是本发没选中检索线，
     * 随机线仍可命中；而检索线被选中后取文失败不回退随机线，交还分区语音并报错。
     *
     * 随机线同样吃告知（unified-ack-gates）：告知没处理过不发——旧「拨开关当场弹窗确认」
     * 作废后，这一运行时判定是唯一保证「用户先看过告知」的闸。
     */
    fun clickPoetryGate(): ClickPoetryLine {
        if (isClickPoetrySearchLive() && ClickPoetryFetcher.rollHits(
                settingsManager.getClickPoetrySearchProbability(),
                kotlin.random.Random.nextInt(100)
            )
        ) {
            return ClickPoetryLine.SEARCH
        }
        if (settingsManager.isClickPoetryEnabled() && settingsManager.isClickPoetryPrivacyAcked() &&
            ClickPoetryFetcher.rollHits(
                settingsManager.getClickPoetryProbability(),
                kotlin.random.Random.nextInt(100)
            )
        ) {
            return ClickPoetryLine.RANDOM
        }
        return ClickPoetryLine.NONE
    }

    /**
     * 接线主界面单击取诗（对齐悬浮窗/桌面语义）：点一下桌宠，命中门控即异步出网取诗，
     * 诗句经 [PetTapMessages.emit] 走既有 tap 消息通路（聊天页系统气泡），
     * 并按主界面语音开关朗读。命中时本次轻触不再触发分区语音。
     *
     * 失败档统一（人工裁决 2026-10-18）：检索线出网/超时/检索没有可用文本，或命中后
     * **模型总结未成功**——都交还分区语音（[Live2dDelegate.triggerZoneFeedback]）
     * 并气泡报错，不静默念检索原文。线程口径见该方法注释。
     * MainActivity.onCreate 调用；重复调用幂等（只是覆盖 hook）。
     */
    fun wireMainScreenClickPoetry() {
        com.meapet.mobile.live2d.Live2dDelegate.clickPoetryTapHandler = { x, y ->
            when (clickPoetryGate()) {
                ClickPoetryLine.NONE -> false
                ClickPoetryLine.RANDOM -> {
                    applicationScope.launch {
                        val line = clickPoetryFetcher.fetch() ?: return@launch
                        com.meapet.mobile.live2d.PetTapMessages.emit(line)
                        ttsManager.speak(
                            ChatMessage(role = ChatRole.assistant, content = line),
                            TtsManager.Source.MAIN
                        )
                    }
                    true
                }
                ClickPoetryLine.SEARCH -> {
                    val keywords = settingsManager.getClickPoetrySearchKeywords()
                    applicationScope.launch {
                        val search = clickPoetryFetcher.fetchCrawler(keywords)
                        // 命中≠结束：还要过一次性 LLM 总结成 ≤60 字那一句（人工裁决 2026-10-18）
                        val outcome = if (search.ok) {
                            clickPoetrySummarizer.summarize(checkNotNull(search.line))
                        } else {
                            search
                        }
                        val line = outcome.line
                        if (line != null) {
                            com.meapet.mobile.live2d.PetTapMessages.emit(line)
                            ttsManager.speak(
                                ChatMessage(role = ChatRole.assistant, content = line),
                                TtsManager.Source.MAIN
                            )
                        } else {
                            com.meapet.mobile.live2d.Live2dDelegate.getInstance()
                                .triggerZoneFeedback(x, y)
                            com.meapet.mobile.live2d.PetTapMessages.emit(
                                context.getString(
                                    R.string.poetry_search_line_failed,
                                    outcome.failureReason?.take(ERROR_REASON_MAX_CHARS).orEmpty()
                                )
                            )
                        }
                    }
                    true
                }
            }
        }
    }

    /**
     * 旧记忆 → 日记一次性迁移（记忆系统整套废止）。
     * 调用方必须在升级备份闸放行后调；迁移成功清空记忆表并写完成标记（防重复）。
     * @return 迁移的日记天数；0 = 无数据或已迁移过。
     */
    suspend fun migrateMemoryToDiary(): Int {
        val migration = com.meapet.mobile.diary.MemoryToDiaryMigration(memoryStore, knowledgeStore)
        val days = migration.migrate()
        memoryStore.clear() // 迁移成功后清空记忆库（备份已在手；库文件保留空壳供旧包导入再迁移）
        return days
    }

    /** 统一转换总线（独立模块拼装）。 */
    private val conversionBus: com.meapet.mobile.conversion.ConversionBus by lazy {
        com.meapet.mobile.conversion.ConversionBus(
            executor = com.meapet.mobile.conversion.ConversionExecutorImpl(
                context = context,
                settingsManager = settingsManager,
                ttsModelManager = ttsModelManager,
                migrateMemoryToDiary = { migrateMemoryToDiary() },
                migrateImportedMemory = { text ->
                    com.meapet.mobile.diary.MemoryToDiaryMigration(memoryStore, knowledgeStore).migrateFrom(text)
                },
            ),
            progress = conversionProgress,
        )
    }
    private val conversionProgress by lazy {
        com.meapet.mobile.conversion.ConversionProgressStore(context)
    }

    /**
     * 启动转换入口（备份闸放行后调用）：判断当前 tag → 查静态表 → 挨个执行 → 收口写版本号。
     * @return 实际执行的步骤数
     */
    @Volatile
    private var startupConversionRan = false

    /**
     * 导入路径的转换入口：旧备份包的 MEMORY 条目经总线转成日记。
     * 不写版本号（包即原件）；导入记忆只需 MEMORY_TO_DIARY 一步。
     */
    suspend fun runImportConversion(memoryText: String): Int {
        val tag = com.meapet.mobile.conversion.ConversionTag.V1_8_3 // 导入源为含旧记忆的格式
        // 导入是新数据：重置 MEMORY_TO_DIARY 的进度，确保对新包重新执行（升级标记不能挡导入）
        conversionProgress.resetStep(com.meapet.mobile.conversion.ConversionStepId.MEMORY_TO_DIARY)
        return conversionBus.run(tag, com.meapet.mobile.conversion.ConversionContext(importedMemoryText = memoryText))
    }

    suspend fun runStartupConversion(sourceVersionCode: Int): Int {
        if (startupConversionRan) return 0 // 防重入：多个 LaunchedEffect 可能同时触发
        startupConversionRan = true
        val tag = com.meapet.mobile.conversion.TagResolver.fromVersionCode(sourceVersionCode)
            ?: return 0 // 表外版本：不猜、不静默降级
        val executed = conversionBus.run(tag)
        settingsManager.setLastSeenVersionCode(com.meapet.mobile.core.AppInfo.readVersionCode(context))
        return executed
    }

    // ── 启动预热 ──────────────────────────────────────

    /**
     * 启动预热任务。[warmUp] 调用后完成记忆 + 知识 + 会话历史的磁盘加载；
     * ViewModel 可 `join()` 等待加载完成后刷新 UI。
     * 未调用 warmUp 时为已完成的空 Job（各仓库有惰性加载兜底，不会丢数据）。
     */
    @Volatile
    var warmUpJob: Job = Job().apply { complete() }
        private set

    /** 启动时异步加载持久化的记忆与会话历史（不阻塞主线程）。 */
    fun warmUp() {
        warmUpJob = applicationScope.launch(Dispatchers.IO) {
            // 等 DataStore 快照就绪再做任何依赖设置的事（llz b097c07 同类修复）：
            // 否则冷启动早期懒建的 apiClient 拿到空 API Key → 首次请求 401，
            // 且容量探测的 401 会被负缓存。丢弃可能用空 Key 建好的客户端，保证首次请求正确。
            settingsManager.awaitLoaded()
            reloadClient()
            // 自发起在场裁决（self-initiative M1/A5 + I7）：awaitLoaded 之后按复活档 + 上次窗在
            // 旗标统一裁决——判据只此一格，不设「用户点开 App」免检。
            // boot 路径的同步抢跑 acquire 在 KeepAliveBootReceiver → PetKeepAlive.onBootWakeup
            // （判红④：acquire 赶在这条异步之前，先抢生存）；补全/撤除/连窗重开都在这条快照就绪
            // 之后做（后 reconcile）。/quit 全撤见 ChatScreen。DEBUG 骨架 SKELETON 随 M1 退役。
            // 实例自治、注册即上线（微服务思想）：与在场复活裁决完全无关——进程活着则各实例
            // 按自身开关/闸链/节拍规格运行；复活档只裁决保活注册表里的 INITIATIVE_CONSUMER。
            // 增减实例 = 加一处 lazy 注册 + 此处 touch 一行 + 自身参数订阅，不动内核与其它实例。
            launch {
                noopInitiative
                talkNowInitiative
                cycleScreenInstance
                dailyOpeningInstance
                initiativeKernel.start()
                launch { observeTalkNowParams() }
                launch { observeCycleScreenParams() }
            }
            launch { reconcileInitiativePresence() }
            // MCP 服务器连接与工具发现：配置为空时只是订阅一次空列表，不产生网络请求。
            mcpManager.start()
            // 首次启动后台探测上下文容量（失败降级兜底；手填值优先，不覆盖）
            contextCapacity.refreshIfNeeded()
            listOf(
                launch { memoryStore.loadFromDisk() },
                launch { knowledgeStore.loadFromDisk() },
                launch { conversationManager.restore(conversationStore.loadEnvelope()) },
                // 播放内核预热：一是把上次曲目/档位/音量读回状态（冷启动不丢那一格），
                // 二是让后台播放真值表的订阅从启动即成立（内核 init 里的 combine 订阅
                // 要有人读 lazy 才建起来；悬浮窗侧只走 MusicNotificationBridge，不建内核）。
                launch { runCatching { musicPlayback.warmUp() }.onFailure { Log.w(TAG, "音乐状态预热失败（数据不受损）", it) } },
                // 嵌入包在位且装载开关开时查漏补缺（装载后没跑完的回填、新写入缺的向量都补上）；
                // 全是现值时零嵌入开销。开关关 = 包整体惰性（回填算的是派生物，没有读者就不烧 CPU），
                // 剪枝补缺自愈：拨回开后下次 warmUp 照常补。可取消：块间 yield，随进程退出自然终止
                launch {
                    if (!settingsManager.isEmbeddingEnabled()) return@launch
                    runCatching { embeddingIndexer.backfillAll(knowledgeStore) }
                        .onFailure { Log.w(TAG, "向量回填失败（数据不受损，下次启动再补）", it) }
                },
                // 版本迁移已统一到转换总线（runStartupConversion，挂升级备份闸后）；
                // LegacyMigration 的 TTS steps 由总线按 tag 选择执行，不再在 warmUp 独立全跑（避免重复）。
                // Live2D 模型文件预读到内存缓存：模型加载在 GL 线程同步执行，
                // asset 读取是最大耗时（阻塞主线程 onPause 数秒）。预热后 GL 线程
                // 只做解析 + GL 上传，启动/切前后台不再长时间卡顿。
                // 32 位 ARM 无原生核心时跳过预热：没必要为不存在的模型占内存
                launch {
                    if (!com.meapet.mobile.live2d.Live2dSupport.isAvailable) return@launch
                    // prewarmModel 按 PetFiles.hasOverride 决定要不要预热内置 assets：
                    // 定源没跑过时读到内置初值会白预热（选了非内置的用户 assets 用不上）。
                    // 等定源完成再判（pet-form-cold-start-fix 同一信号）。
                    com.meapet.mobile.live2d.PetFormApplier.awaitInitialFormApplied()
                    runCatching {
                        com.meapet.mobile.live2d.core.PetRenderBackend.prewarm(context)
                    }.onFailure { Log.w(TAG, "Live2D 模型预热失败", it) }
                },
                // 壁纸解码预热（A2）：IO 线程按目标尺寸解码+裁剪+缩放，
                // GL 线程首帧只做纹理上传。GLSurfaceView 全屏 MATCH_PARENT，
                // displayMetrics 即 onSurfaceChanged 的 w/h 口径。
                launch {
                    runCatching {
                        val path = settingsManager.getWallpaperPath().ifBlank { null } ?: return@launch
                        val dm = context.resources.displayMetrics
                        Live2dDelegate.getInstance().wallpaper.prewarm(path, dm.widthPixels, dm.heightPixels)
                    }.onFailure { Log.w(TAG, "壁纸预热失败", it) }
                }
            ).joinAll()
        }
        // Shizuku 无障碍急救（voice 2026-11-14 立，2026-11-26 扩边界）：
        // 等 [A11Y_RESCUE_GRACE_MS] 宽限窗后，只要 Shizuku 已 GRANTED（用户已显式授予特权信任），
        // 就主动补齐本组件需要的无障碍能力——包括首次 ABSENT（系统串里没有本组件）。
        // run() 内部自带 Shizuku 状态检查（未授权/未运行直接 SHIZUKU_UNAVAILABLE），健康态
        // （attached=true）内部 ALREADY_ON 短路，故这里一次调用覆盖三档，不碰用户没授权的机器。
        // 推翻 2026-11-14 "ABSENT 且旗标缺席绝不代写" 的旧边界（人裁 2026-11-26：有 Shizuku
        // 授权就主动获取所有需要的权限）。结果只进日志——启动路径不弹任何 UI。
        applicationScope.launch(Dispatchers.IO) {
            runCatching {
                delay(A11Y_RESCUE_GRACE_MS)
                val attached = screenRecognitionController.isServiceAttached
                val tri = ScreenRecognitionAccess.stateOf(context, attached)
                if (tri == ScreenRecognitionAccess.ServiceState.BOUND) {
                    Log.i(TAG, "无障碍急救：健康态无需（tri=$tri attached=$attached）")
                } else {
                    val outcome = com.meapet.mobile.shizuku.ShizukuA11y.run(context, attached)
                    Log.i(TAG, "无障碍急救（Shizuku, tri=$tri）：outcome=$outcome reason=${com.meapet.mobile.shizuku.ShizukuA11y.lastFailureReason}")
                }
                // 启动静默补全权限的循环已废除（人裁 2026-12-31：「Shizuku 授权后应用自动把所有
                // 权限打开，极其不正确」）——改为 Shizuku 授权完成后检测到缺失权限时弹卡片问
                // 是否一键激活（MainActivity.checkShizukuGrantOffer），不激活就什么都不动；
                // 各按需检查点（ensureThen 等）的「缺 + 要用 + 有 → 补」照旧保留。
            }.onFailure { Log.w(TAG, "无障碍急救失败", it) }
        }
    }

    /** 从 PackageManager 读取当前 versionName（统一实现见 [AppInfo]）。 */
    fun readAppVersion(): String = AppInfo.readVersion(context)

    // ── 运行时热替换 ──────────────────────────────────

    /**
     * 在 API Key 或 Base URL 变更后重建 HTTP 客户端。
     *
     * 旧客户端引擎会被关闭；[ChatService]、[MemoryService] 通过 provider
     * 在下次请求时拿到新的 [apiClient]，无需重建服务实例。
     */
    fun reloadClient() {
        val old: OpenAiCompatibleClient?
        synchronized(clientLock) {
            old = _apiClient
            _apiClient = null
        }
        old?.close()
        Log.i(TAG, "API client invalidated, will be rebuilt on next request")
    }

    /**
     * 清除所有记忆数据。
     */
    suspend fun clearAllMemories() {
        memoryStore.clear()
    }

    /**
     * 复位所有状态（清除对话 + 记忆）。
     */
    suspend fun resetAll() {
        conversationManager.clear()
        memoryStore.clear()
    }

    // ── 内部可变缓存（用于 reload） ──

    private val clientLock = Any()

    @Volatile
    private var _apiClient: OpenAiCompatibleClient? = null

    private fun createClient(): OpenAiCompatibleClient {
        // 老三键是「当前选择」的兼容层/统一接口（multi-provider 切换时镜像写回），
        // 下游只读这三个键——新 provider 系统不在这里分叉。
        val apiKey = settingsManager.getApiKey()
        val baseUrl = settingsManager.getApiUrl()
        val protocol = settingsManager.getProtocol()
        // 401 排查口径（2027-01-02）：只记端点/协议/key 长度，绝不记 key 内容。
        // keyLen=0 → key 没存上（保存链路问题）；keyLen>0 仍 401 → key 发出去了但被拒
        //（key 本身错/过期）；protocol 与端点不匹配 → 镜像错配（如 anthropic 头打 OpenAI 端点）。
        Log.i(TAG, "createClient: url=$baseUrl protocol=$protocol keyLen=${apiKey.length}")
        return OpenAiCompatibleClient(
            apiKey = apiKey,
            baseUrl = baseUrl,
            text = { res, args -> context.getString(res, *args) },
            engine = KtorHttpClientEngine(),
            protocol = protocol,
        )
    }
}
