/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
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

package com.meapet.mobile.viewmodel

import androidx.lifecycle.viewModelScope
import com.meapet.mobile.R
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.config.AppConfig
import com.meapet.mobile.core.UNDO_WINDOW_MS
import com.meapet.mobile.i18n.AiLanguage
import com.meapet.mobile.core.WallpaperStore
import com.meapet.mobile.screen.GateDecision
import com.meapet.mobile.screen.ForegroundState
import com.meapet.mobile.screen.ScreenRecognitionGate
import com.meapet.mobile.vision.ocr.PpOcrModelManager
import com.meapet.mobile.vision.ocr.PpOcrModelState
import com.meapet.mobile.vision.engine.SmolVlmModelManager
import com.meapet.mobile.vision.engine.SmolVlmModelState
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.tts.TtsManager
import com.meapet.mobile.tts.model.TtsModelManager
import com.meapet.mobile.tts.model.TtsModelState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.stubbing.Answer
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * [SettingsViewModel] 交互测试。
 *
 * 静态依赖（AppInfo）经 [FakeSettingsViewModel]
 * 覆写的 protected 方法隔离（避免单测触碰 DataStore / PackageManager）；
 * `application` mock 为 [MeaPetApplication]，让 `MeaPetApplication.from` 真实执行，
 * `container` 经 doReturn 注入。验证「值有变化才落盘」与输入校验逻辑。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    /**
     * 屏蔽静态依赖的测试替身。
     *
     * `geometry` 是摆位可达带的口子：默认 null = 拿不到几何，走硬轨回退。
     * 必须可注入，因为生产的实现要问 `Live2dDelegate`，而它的构造加载 Cubism 的 JNI，
     * JVM 上没有那个 `.so`（今天就是这么炸的：UnsatisfiedLinkError）。
     *
     * `ioDispatcher` 固定 Unconfined：合并后 VM 的盘操作走 `launch(ioDispatcher)`，
     * 缺省 Dispatchers.IO 会把断言甩到真线程池上变成掷骰子。
     */
    private inner class FakeSettingsViewModel(
        application: MeaPetApplication,
        override val ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined
    ) : SettingsViewModel(application) {
        override fun readAppVersion() = "1.0.0"
        override fun isScreenRecognitionServiceEnabled() = false

        // 生产的实现要问控制器的现场事实，JVM 上没有那台服务
        override fun isScreenRecognitionServiceBound() = false
        var geometry: Pair<com.meapet.mobile.live2d.PortraitFit.Rect, Pair<Int, Int>>? = null
        override fun placementGeometry() = geometry

        /**
         * 派生本体在测试里换结论：这里钉的是「派生完了谁被换上」这条接线，
         * 派生怎么落盘归 `com.meapet.mobile.live2d.PetFormWashTest`（那边真造脏 moc3 目录）。
         * 默认「没什么可清」，不调 `washPetForm` 的用例照旧不受影响。
         */
        var washOutcome: com.meapet.mobile.live2d.PetFormStore.WashOutcome =
            com.meapet.mobile.live2d.PetFormStore.WashOutcome.NothingToWash
        val washCalls = mutableListOf<Pair<String, String>>()
        override suspend fun washSource(
            id: String,
            derivedName: String,
        ): com.meapet.mobile.live2d.PetFormStore.WashOutcome {
            washCalls += id to derivedName
            // 结论若是"成功"，测试替存储侧把那套装进目录：否则切过去会被
            // `PetFormApplier.resolve` 判成"目录不在"而回落内置，测的就是夹具的缺省而不是接线的对错。
            val done = washOutcome as? com.meapet.mobile.live2d.PetFormStore.WashOutcome.Done
            if (done != null) seedForm(done.report.id, done.report.displayName, derivedFrom = id)
            return washOutcome
        }

        /** 删源本体在测试里换结论：只钉"删源后选中态切到补完派生"这条接线，不真跑补完落盘。 */
        var deleteOutcome: com.meapet.mobile.live2d.PetFormStore.DeleteOutcome =
            com.meapet.mobile.live2d.PetFormStore.DeleteOutcome.Deleted(null)
        val deleteCalls = mutableListOf<String>()
        override suspend fun deleteSourceWithDerivative(
            id: String,
        ): com.meapet.mobile.live2d.PetFormStore.DeleteOutcome {
            deleteCalls += id
            return deleteOutcome
        }
    }

    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    /**
     * SettingsManager 替身：**Flow 类型的成员一律给一条空流**。
     *
     * 理由不是省事。这个测试已经第三次因为"VM 新订阅了一条设置流、setUp 没点到它"
     * 而整体挂掉——plain mock 对未 stub 的 Flow 返回 null，`subscribe(null)` 直接 NPE，
     * 四条不相干的用例一起红。加一条流就得改一次 setUp，那是把生产代码的形状抄进测试。
     *
     * 只兜"没点名的"：下面显式 stub 过的那些仍然优先，行为不变。
     */
    private fun newSettingsManagerDouble(): SettingsManager = Mockito.mock(
        SettingsManager::class.java,
        Answer { invocation ->
            if (Flow::class.java.isAssignableFrom(invocation.method.returnType)) {
                emptyFlow<Any>()
            } else if (invocation.method.returnType == SettingsManager.OverlayWinSpec::class.java) {
                // 同上兜底：悬浮窗规格返回「这台机器上还没人定过」= 全 0 + 自动开，
                // 正是服务侧会走量测回填的那一支。
                SettingsManager.OverlayWinSpec(0f, 0f, 0f, 0f, true)
            } else if (invocation.method.returnType == String::class.java) {
                // 同步 getter 的兜底：新加一格设置而忘了点名 stub 时，null 会在 initialState
                // 的非空参数上炸成 NPE，红一整片互不相关的用例（今天第四次撞同一形状）。
                // 空串正是"这台机器上还没人设过这一项"的样子，与出厂默认同一侧。
                ""
            } else {
                org.mockito.Mockito.RETURNS_DEFAULTS.answer(invocation)
            }
        }
    )

    private lateinit var application: MeaPetApplication
    private lateinit var container: AppContainer
    private lateinit var settingsManager: SettingsManager
    private lateinit var ttsModelManager: TtsModelManager
    private lateinit var ppOcrModelManager: PpOcrModelManager
    private lateinit var smolVlmModelManager: SmolVlmModelManager
    private lateinit var embeddingModelManager: com.meapet.mobile.knowledge.embedding.EmbeddingModelManager
    private lateinit var asrModelManager: com.meapet.mobile.asr.AsrModelManager
    private lateinit var translationModelManager: com.meapet.mobile.tts.translation.TranslationModelManager
    private lateinit var musicStore: com.meapet.mobile.music.MusicStore
    private lateinit var screenRecognitionGate: ScreenRecognitionGate

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        application = mock()
        // VM 的用户可见文案经 Application.getString 取资源；mock 上给「分支→资源」桩，
        // 断言钉资源 id 而不是真文案（红线偏离已申报：原钉中文文案的用例改钉此形）。
        Mockito.doAnswer { inv -> "«R${inv.getArgument<Int>(0)}»" }
            .`when`(application).getString(org.mockito.ArgumentMatchers.anyInt())
        // 带参回执的 vararg 匹配：Mockito 5.12 要求 matcher 个数与实参个数一致
        // （实测：1 个 `any()` 配 1 参命中，2 参落空返回 null）。派生回执 4 参、
        // 闸拒绝回执 2 参、派生名/导入名 1 参，逐档补齐而不是赌"单个 any 通吃"。
        for (argc in 1..4) {
            Mockito.doAnswer { inv ->
                val rest = inv.arguments.drop(1).filterNotNull()
                "«R${inv.getArgument<Int>(0)}»" + if (rest.isEmpty()) "" else ":" + rest.joinToString(":")
            }.`when`(application).getString(
                org.mockito.ArgumentMatchers.anyInt(),
                *Array(argc) { org.mockito.ArgumentMatchers.any<Any?>() },
            )
        }
        container = mock()
        settingsManager = newSettingsManagerDouble()
        ttsModelManager = mock()
        ppOcrModelManager = mock()
        smolVlmModelManager = mock()
        embeddingModelManager = mock()
        asrModelManager = mock()
        translationModelManager = mock()
        musicStore = mock()
        screenRecognitionGate = mock()

        // container 经 doReturn 注入（by lazy 属性）
        Mockito.doReturn(container).`when`(application).container
        Mockito.doReturn(settingsManager).`when`(container).settingsManager
        Mockito.doReturn(ttsModelManager).`when`(container).ttsModelManager
        Mockito.doReturn(ppOcrModelManager).`when`(container).ppOcrModelManager
        Mockito.doReturn(smolVlmModelManager).`when`(container).smolVlmModelManager
        Mockito.doReturn(embeddingModelManager).`when`(container).embeddingModelManager
        Mockito.doReturn(asrModelManager).`when`(container).asrModelManager
        Mockito.doReturn(translationModelManager).`when`(container).translationModelManager
        // 音乐两把开关的存储（music-player）：VM 经 container 取它，不 stub 会在构造处 NPE
        Mockito.doReturn(musicStore).`when`(container).musicStore
        whenever(translationModelManager.state).thenReturn(
            kotlinx.coroutines.flow.MutableStateFlow(com.meapet.mobile.tts.translation.TranslationModelState.NotImported)
        )
        Mockito.doReturn(screenRecognitionGate).`when`(container).screenRecognitionGate
        whenever(asrModelManager.state).thenReturn(
            kotlinx.coroutines.flow.MutableStateFlow(com.meapet.mobile.asr.AsrModelState.NotImported)
        )
        Mockito.doReturn(AppConfig.DEFAULT).`when`(container).config
        // 出厂人设按语言取（currentFactoryPrompt → PersonaTexts.DEFAULTS[aiLanguage]）；
        // mock 缺省给 null 会让 map 取键直接炸，桩成中文
        whenever(container.aiLanguage).thenReturn(AiLanguage.ZH)

        // 设置 getter（initialState 同步读取）
        whenever(settingsManager.getApiKey()).thenReturn("")
        whenever(settingsManager.getApiUrl()).thenReturn("https://api.openai.com/v1")
        whenever(settingsManager.getModel()).thenReturn("gpt-4o-mini")
        whenever(settingsManager.currentSelection()).thenReturn(
            com.meapet.mobile.settings.CurrentSelection(
                apiKey = "", apiUrl = "https://api.openai.com/v1", model = "gpt-4o-mini",
                protocol = com.meapet.mobile.client.model.ProtocolKind.OPENAI_COMPLETIONS,
            )
        )
        whenever(settingsManager.getTemperature()).thenReturn(0.7)
        whenever(settingsManager.getMaxTokens()).thenReturn(1024)
        // 合并 abd601c8（自定义搜索第四档）后 initialState 新增读取：mock 缺省返回 null 会 NPE。
        whenever(settingsManager.getWebSearchProvider()).thenReturn(
            com.meapet.mobile.config.WebSearchProviderId.OFF,
        )
        whenever(settingsManager.getWebSearchCustomProtocol()).thenReturn(
            com.meapet.mobile.config.WebSearchProtocol.OPENAI,
        )
        whenever(settingsManager.getWebSearchCustomEndpoint()).thenReturn("")
        whenever(settingsManager.getSystemPrompt()).thenReturn("")
        // 带语言参数的同步 getter（initialState 走的是这个重载，不 stub 会返回 null 触发 NPE）
        whenever(settingsManager.getSystemPrompt(any())).thenReturn("")
        whenever(settingsManager.isMemoryEnabled()).thenReturn(true)
        whenever(settingsManager.getMemoryMode()).thenReturn(com.meapet.mobile.config.MemoryMode.DEFAULT)
        whenever(settingsManager.getGomokuStyle()).thenReturn(com.meapet.mobile.game.GomokuStyle.DEFENSIVE)
        whenever(settingsManager.isAutoSummaryEnabled()).thenReturn(true)
        whenever(settingsManager.getSummaryInterval()).thenReturn(10)
        whenever(settingsManager.isTtsMainEnabled()).thenReturn(false)
        whenever(settingsManager.isTtsOverlayEnabled()).thenReturn(false)
        whenever(settingsManager.getTtsLengthScale()).thenReturn(1.0)
        whenever(settingsManager.getChatBubbleAlpha()).thenReturn(1.0)
        whenever(settingsManager.isShowAvatar()).thenReturn(true)
        whenever(settingsManager.isAutoUpdateCheckEnabled()).thenReturn(true)
        whenever(settingsManager.isClickPoetryEnabled()).thenReturn(false)
        whenever(settingsManager.isClickPoetryPrivacyAcked()).thenReturn(false)
        whenever(settingsManager.isClickPoetrySearchEnabled()).thenReturn(false)
        whenever(settingsManager.isClickPoetrySearchPrivacyAcked()).thenReturn(false)
        whenever(settingsManager.getClickPoetrySearchKeywordsRaw()).thenReturn("静夜思")
        whenever(settingsManager.getClickPoetrySearchProbability()).thenReturn(100)
        whenever(settingsManager.isDeveloperModeEnabled()).thenReturn(false)
        whenever(settingsManager.getClickPoetryProbability()).thenReturn(100)
        whenever(settingsManager.getWallpaperPath()).thenReturn("")
        whenever(settingsManager.getWallpaperBlur()).thenReturn(0.0)
        whenever(settingsManager.getPetForm()).thenReturn("")
        whenever(settingsManager.getPetTextureMaxEdge()).thenReturn(2048)
        // 缩放的全局默认是 1 而不是 0：mock 的 float 默认值 0f 会被 clampScale 抬成 MIN_SCALE，
        // 于是"从 1 起捏"的用例一开场就站在 0.3 上（今天就是这么红的）
        whenever(settingsManager.getPetScale()).thenReturn(1f)
        whenever(settingsManager.isScreenOcrEnabled()).thenReturn(false)
        whenever(settingsManager.isScreenVisionEnabled()).thenReturn(false)
        whenever(settingsManager.isScreenVisionChatModel()).thenReturn(false)
        whenever(settingsManager.getScreenVisionModel()).thenReturn("")
        whenever(settingsManager.getScreenVisionFailCount()).thenReturn(0)
        whenever(settingsManager.isScreenLocalVisionEnabled()).thenReturn(false)
        whenever(settingsManager.isScreenVisionTwoModel()).thenReturn(false)
        whenever(settingsManager.isScreenAutoTriggerEnabled()).thenReturn(false)
        // 联网搜索配置（initialState 同步读取；自定义协议/端点未 stub 时 mock 返回 null）
        whenever(settingsManager.getWebSearchProvider()).thenReturn(
            com.meapet.mobile.config.WebSearchProviderId.OFF
        )
        whenever(settingsManager.getWebSearchCustomProtocol()).thenReturn(
            com.meapet.mobile.config.WebSearchProtocol.OPENAI
        )
        whenever(settingsManager.getWebSearchCustomEndpoint()).thenReturn("")
        whenever(settingsManager.getMcpServers()).thenReturn(emptyList())
        // 在场复活档（self-initiative I7）：initialState 同步读 getter、init 订阅 flow。
        // 返回类型是枚举（对象），mock 缺省给 null 会让 initialState 直接 NPE。
        whenever(settingsManager.getOverlayReviveMode()).thenReturn(
            com.meapet.mobile.keepalive.ReviveMode.DEFAULT
        )
        whenever(settingsManager.overlayReviveModeFlow).thenReturn(
            MutableStateFlow(com.meapet.mobile.keepalive.ReviveMode.DEFAULT)
        )

        // TTS 模型管理器（state 流）
        whenever(ttsModelManager.state).thenReturn(MutableStateFlow(TtsModelState.NotDownloaded))
        // OCR 模型管理器（state 流）+ 识屏闸前台快照流（initialState 与 init 订阅同步读取）
        whenever(ppOcrModelManager.state).thenReturn(MutableStateFlow(PpOcrModelState.NotImported))
        whenever(smolVlmModelManager.state).thenReturn(MutableStateFlow<SmolVlmModelState>(SmolVlmModelState.NotImported))
        whenever(embeddingModelManager.state).thenReturn(
            MutableStateFlow<com.meapet.mobile.knowledge.embedding.EmbeddingModelState>(
                com.meapet.mobile.knowledge.embedding.EmbeddingModelState.NotImported
            )
        )
        whenever(screenRecognitionGate.state).thenReturn(
            MutableStateFlow(ForegroundState(packageName = null, decision = GateDecision.NO_PACKAGE))
        )

        // 全部设置 Flow（init 订阅）
        whenever(settingsManager.apiKeyFlow).thenReturn(MutableStateFlow(""))
        whenever(settingsManager.apiUrlFlow).thenReturn(MutableStateFlow("https://api.openai.com/v1"))
        whenever(settingsManager.modelFlow).thenReturn(MutableStateFlow("gpt-4o-mini"))
        whenever(settingsManager.temperatureFlow).thenReturn(MutableStateFlow(0.7))
        whenever(settingsManager.maxTokensFlow).thenReturn(MutableStateFlow(1024))
        whenever(settingsManager.systemPromptFlow).thenReturn(MutableStateFlow(""))
        whenever(settingsManager.enableMemoryFlow).thenReturn(MutableStateFlow(true))
        whenever(settingsManager.enableAutoSummaryFlow).thenReturn(MutableStateFlow(true))
        whenever(settingsManager.summaryIntervalFlow).thenReturn(MutableStateFlow(10))
        whenever(settingsManager.themeModeFlow).thenReturn(MutableStateFlow("system"))
        whenever(settingsManager.enableDynamicColorFlow).thenReturn(MutableStateFlow(true))
        whenever(settingsManager.colorPresetFlow).thenReturn(MutableStateFlow("default"))
        whenever(settingsManager.ttsMainEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.ttsOverlayEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.ttsLengthScaleFlow).thenReturn(MutableStateFlow(1.0))
        whenever(settingsManager.chatBubbleAlphaFlow).thenReturn(MutableStateFlow(1.0))
        whenever(settingsManager.enableAutoUpdateCheckFlow).thenReturn(MutableStateFlow(true))
        whenever(settingsManager.enableClickPoetryFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.clickPoetryPrivacyAckedFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.enableClickPoetrySearchFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.clickPoetrySearchPrivacyAckedFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.clickPoetrySearchKeywordsFlow).thenReturn(MutableStateFlow("静夜思"))
        whenever(settingsManager.clickPoetrySearchProbabilityFlow).thenReturn(MutableStateFlow(100))
        whenever(settingsManager.developerModeEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.clickPoetryProbabilityFlow).thenReturn(MutableStateFlow(100))
        whenever(settingsManager.wallpaperPathFlow).thenReturn(MutableStateFlow(""))
        whenever(settingsManager.wallpaperBlurFlow).thenReturn(MutableStateFlow(0.0))
        whenever(settingsManager.petFormFlow).thenReturn(MutableStateFlow(""))
        whenever(settingsManager.petTextureMaxEdgeFlow).thenReturn(MutableStateFlow(2048))
        whenever(settingsManager.petScaleFlow).thenReturn(MutableStateFlow(1f))
        whenever(settingsManager.screenOcrEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.screenVisionEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.screenVisionChatModelFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.screenVisionModelFlow).thenReturn(MutableStateFlow(""))
        whenever(settingsManager.screenVisionFailCountFlow).thenReturn(MutableStateFlow(0))
        whenever(settingsManager.screenLocalVisionEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.screenVisionTwoModelFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.screenAutoTriggerEnabledFlow).thenReturn(MutableStateFlow(false))

        // 识屏设置流（init 订阅）
        whenever(settingsManager.screenRecognitionEnabledFlow).thenReturn(MutableStateFlow(false))
        whenever(settingsManager.screenRecognitionIntervalSecFlow).thenReturn(MutableStateFlow(0))
        whenever(settingsManager.screenRecognitionJitterSecFlow).thenReturn(MutableStateFlow(0))
        whenever(settingsManager.screenRecognitionBlacklistFlow).thenReturn(MutableStateFlow(emptySet()))
        whenever(settingsManager.screenRecognitionBlacklistLabelsFlow).thenReturn(MutableStateFlow(emptyMap()))

        // 音乐后台播放两把开关（music-player）：init 订阅 MusicStore 那两条流
        whenever(musicStore.autoStopOnExitFlow).thenReturn(MutableStateFlow(true))
        whenever(musicStore.keepPlayingWhenLockedFlow).thenReturn(MutableStateFlow(false))
    }
    /**
     * 建一台 VM 并登记。
     *
     * VM 的 `viewModelScope` 平时只由 `clear()` 取消，而单测里没人调它（`clear()` 是 internal，也调不到）。
     * 于是 VM 里那十几条 `subscribe(...)` 会一直 Active，攥着已 `resetMain()` 的 Dispatchers.Main；
     * 后面任何一条用例碰到它们订阅的共享流（如 `PetFormLoadFailure.reason`），
     * 派发就炸成 `DispatchException`，红在**别的类**上。2026-11-04 就是这条：
     * 用例只换了一个增删、方法顺序一变，`PetFormLoadFailureTest` 替这里背了锅。
     */
    private val vms = mutableListOf<FakeSettingsViewModel>()
    // 所有 VM 必须经此登记，tearDown 才能先收协程再 resetMain（否则泄漏的订阅协程会让别的测试类背锅）
    private fun newVm(dispatcher: CoroutineDispatcher = Dispatchers.Unconfined): FakeSettingsViewModel =
        FakeSettingsViewModel(application, dispatcher).also { vms += it }

    @After
    fun tearDown() {
        // 先收 VM 再 resetMain：顺序反过来正是要防的那个炸法
        vms.forEach { it.viewModelScope.cancel() }
        vms.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `保存不同 Key 落盘并重建客户端`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        vm.saveApiKey("new-key")
        dispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(settingsManager) { writeCurrentSelection(any()) }
        verify(container).reloadClient()
    }

    @Test
    fun `相同 Key 不重复落盘`() = runTest(dispatcher.scheduler) {
        whenever(settingsManager.getApiKey()).thenReturn("same")
        val vm = newVm()

        vm.saveApiKey("same")
        dispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(settingsManager, never()) { writeCurrentSelection(any()) }
    }

    @Test
    fun `空 API 地址拉取模型报错`() = runTest(dispatcher.scheduler) {
        val vm = newVm()

        vm.fetchModels("key", "")

        assertEquals("«R${R.string.settings_models_need_url}»", vm.state.value.modelsError)
    }

    /**
     * 备份恢复绕过设置页直接换掉整个形象目录，那份列表靠 [com.meapet.mobile.live2d.PetFormsRevision]
     * 递增号重扫。这里只让目录变化、不走设置页的导入/删除，断言拨号之前列表不动、拨号之后跟上。
     */
    @Test
    fun `形象目录被外部改动后拨递增号则列表重扫`() = runTest(dispatcher.scheduler) {
        val filesRoot = java.nio.file.Files.createTempDirectory("mea-pet-forms").toFile()
        try {
            Mockito.doReturn(filesRoot).`when`(application).filesDir
            val petRoot = java.io.File(filesRoot, "pet")
            fun seed(id: String, type: String) {
                val dir = java.io.File(petRoot, id).apply { mkdirs() }
                java.io.File(dir, "meta.json").writeText("""{"name":"$id","type":"$type"}""")
            }
            seed("png-1", "png")

            val vm = newVm()
            dispatcher.scheduler.advanceUntilIdle()
            val ids = { vm.state.value.petForms.map { it.id }.toSet() }
            assertEquals(setOf("png-1"), ids())

            seed("live2d-2", "live2d")
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals("目录自己变了没人拨号，列表就该还是旧的", setOf("png-1"), ids())

            com.meapet.mobile.live2d.PetFormsRevision.bump()
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(setOf("png-1", "live2d-2"), ids())
        } finally {
            filesRoot.deleteRecursively()
        }
    }

    /**
     * 第五片：捏合是**增量**手势，所以缩放按帧累乘、每帧各夹一次。
     *
     * 顶到 [MAX_SCALE] 时多出来的那一段不记账——于是往里收**立刻**能动。
     * 若反过来攒一张"原始倍数"的账，用户得先把多捏的那段退完才有反馈，手感像卡住。
     */
    @Test
    fun `捏合缩放按帧累乘并夹在两端`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        dispatcher.scheduler.advanceUntilIdle()
        vm.beginPetAdjust()

        vm.zoomPetScale(2f)
        assertEquals(2f, vm.state.value.petScale, 0.001f)

        vm.zoomPetScale(2f)
        assertEquals(
            com.meapet.mobile.live2d.PetPlacement.MAX_SCALE,
            vm.state.value.petScale,
            0.001f
        )

        vm.zoomPetScale(1.2f)                     // 已经顶格，再多捏不涨
        assertEquals(com.meapet.mobile.live2d.PetPlacement.MAX_SCALE, vm.state.value.petScale, 0.001f)

        vm.zoomPetScale(0.5f)                     // 但往回缩立刻能动，不用先退掉多捏的那段
        assertTrue(vm.state.value.petScale < com.meapet.mobile.live2d.PetPlacement.MAX_SCALE)

        repeat(4) { vm.zoomPetScale(0.1f) }       // 下限同理
        assertEquals(com.meapet.mobile.live2d.PetPlacement.MIN_SCALE, vm.state.value.petScale, 0.001f)

        // 调位态是个全局门闩，不收掉会把 adjusting/缩放的尾巴留给同 JVM 的下一条用例
        vm.endPetAdjust()
        dispatcher.scheduler.advanceUntilIdle()
        com.meapet.mobile.live2d.PetPlacement.applyFromSettings(0f, 0f, 1f)
    }

    /**
     * 回归（用户 2026-12-17 报「缩放 b 跳变回 a」）：调位草稿态下，摆位 flow 若被
     * DataStore 的任意写入重发射（如保存基准校准），磁盘旧值会覆回草稿。
     *
     * 复现链：位置大小 a=1 → 进调位、缩放到 b=2（草稿，未落盘）→ 保存基准写 DataStore
     * → petScaleFlow 发射磁盘 a → 草稿必须仍是 b；退出调位后订阅恢复、磁盘值才合入。
     */
    @Test
    fun `调位草稿不被摆位flow的磁盘重发射覆回`() = runTest(dispatcher.scheduler) {
        // 初值刻意 ≠ 磁盘旧值 a=1：StateFlow 设相同值不去重发射，得让 flow 真的发出一次 1f
        val scaleFlow = MutableStateFlow(0.3f)
        whenever(settingsManager.petScaleFlow).thenReturn(scaleFlow)
        val offXFlow = MutableStateFlow(0.3f)
        val offYFlow = MutableStateFlow(0.3f)
        whenever(settingsManager.petOffsetXFlow).thenReturn(offXFlow)
        whenever(settingsManager.petOffsetYFlow).thenReturn(offYFlow)
        val vm = newVm()
        dispatcher.scheduler.advanceUntilIdle()

        vm.beginPetAdjust()                              // 草稿起点 a=1
        vm.zoomPetScale(2f)                              // 缩放到 b=2（草稿，未落盘）
        assertEquals(2f, vm.state.value.petScale, 0.001f)

        // 模拟保存基准触发的 DataStore 重发射：磁盘仍是 a=1（草稿还没 commit）
        scaleFlow.value = 1f
        offXFlow.value = 0f
        offYFlow.value = 0f
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("调位态草稿不可被磁盘旧值覆回", 2f, vm.state.value.petScale, 0.001f)

        // 退出调位：草稿落盘、订阅恢复；此时磁盘若发新值才合入
        vm.endPetAdjust()
        dispatcher.scheduler.advanceUntilIdle()
        scaleFlow.value = 1.5f
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("退出调位后订阅恢复", 1.5f, vm.state.value.petScale, 0.001f)

        com.meapet.mobile.live2d.PetPlacement.applyFromSettings(0f, 0f, 1f)
    }

    /**
     * 用户 2026-11-04 报的「向上拖无法到顶」：VM 必须用**可达带**夹拖拽，而不是只有 ±1.0 那条硬轨。
     *
     * 本机几何（720x1600、Live2D 基准框 y[272,1152]、缩放 0.3）的带端是 -0.62，
     * 旧的固定 ±0.4 就是在这里把形象钉在半屏高的地方。
     */
    @Test
    fun `拖拽被可达带夹住而不是硬轨`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        dispatcher.scheduler.advanceUntilIdle()
        // 基准框样本取自退役的手调框（pet-hitbox-debt 收口时退役）：可达带的判据只认
        // "一个身子高的基准矩形"，与它从哪个函数算出来无关。
        vm.geometry = com.meapet.mobile.live2d.PortraitFit.Rect(198f, 272f, 522f, 1152f) to (720 to 1600)
        vm.beginPetAdjust()

        vm.dragPetOffset(0f, -2f)
        val band = com.meapet.mobile.live2d.PortraitFit.offsetBand(
            vm.geometry!!.first, 720, 1600, vm.state.value.petScale
        )
        assertEquals("应停在带端而不是硬轨 -1", band.yMin, vm.state.value.petOffsetY, 0.0001f)
        assertTrue("带端必须比旧轨 -0.4 更靠上（这就是那条 bug）", band.yMin < -0.4f)

        vm.dragPetOffset(0f, 2f)
        assertEquals(band.yMax, vm.state.value.petOffsetY, 0.0001f)

        vm.endPetAdjust()
        dispatcher.scheduler.advanceUntilIdle()
        com.meapet.mobile.live2d.PetPlacement.applyFromSettings(0f, 0f, 1f)
    }

    /** 拿不到几何（GL 还没起）时退回硬轨，不能兜一个假带把用户夹在更小的范围里。 */
    @Test
    fun `没有几何时拖拽退回硬轨`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        dispatcher.scheduler.advanceUntilIdle()
        vm.beginPetAdjust()
        vm.dragPetOffset(0f, -2f)
        assertEquals(-com.meapet.mobile.live2d.PetPlacement.MAX_OFFSET, vm.state.value.petOffsetY, 0.0001f)
        vm.endPetAdjust()
        dispatcher.scheduler.advanceUntilIdle()
        com.meapet.mobile.live2d.PetPlacement.applyFromSettings(0f, 0f, 1f)
    }

    /**
     * 删除模型：`markMutating()` 必须早于 `releaseEngine()`。
     *
     * 若顺序反了，releaseEngine 等待在途合成的窗口里 state 仍是 Ready，新回复会排队合成，
     * 并在模型目录删除期间重建 OfflineTts（静默加载失败/播到已删文件）。
     * 断言方式：记录 releaseEngine 被调用那一刻的 state —— 必须是 Importing（非 Ready）。
     */
    @Test
    fun `删除模型先关 speak 门禁再释放引擎`() = runTest(dispatcher.scheduler) {
        val ttsManager: TtsManager = mock()
        Mockito.doReturn(ttsManager).`when`(container).ttsManager

        val modelState = MutableStateFlow<TtsModelState>(TtsModelState.Ready)
        whenever(ttsModelManager.state).thenReturn(modelState)
        whenever(ttsModelManager.markMutating()).thenAnswer {
            modelState.value = TtsModelState.Importing
        }
        var stateWhenReleased: TtsModelState? = null
        wheneverBlocking { ttsManager.releaseEngine() }.thenAnswer {
            stateWhenReleased = modelState.value
        }

        val vm = newVm()
        vm.deleteTtsModel()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(TtsModelState.Importing, stateWhenReleased)
        verify(ttsModelManager).markMutating()
        verifyBlocking(ttsManager) { releaseEngine() }
        verifyBlocking(ttsModelManager) { deleteModel() }
    }

    /** 下载前同样要先置非就绪再释放旧引擎（模型文件会被逐个替换）。 */
    @Test
    fun `下载模型前先关 speak 门禁并释放引擎`() = runTest(dispatcher.scheduler) {
        val ttsManager: TtsManager = mock()
        Mockito.doReturn(ttsManager).`when`(container).ttsManager

        val modelState = MutableStateFlow<TtsModelState>(TtsModelState.Ready)
        whenever(ttsModelManager.state).thenReturn(modelState)
        whenever(ttsModelManager.markMutating()).thenAnswer {
            modelState.value = TtsModelState.Importing
        }
        var stateWhenReleased: TtsModelState? = null
        wheneverBlocking { ttsManager.releaseEngine() }.thenAnswer {
            stateWhenReleased = modelState.value
        }

        val vm = newVm()
        vm.downloadTtsModel()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(TtsModelState.Importing, stateWhenReleased)
        verify(ttsModelManager).markMutating()
        verifyBlocking(ttsManager) { releaseEngine() }
        verifyBlocking(ttsModelManager) { download(any()) }
    }

    // ── 撤销窗口 ──────────────────────────────────────

    @Test
    fun `恢复默认提示词后可撤销`() = runTest(dispatcher.scheduler) {
        val vm = newVm()

        // 快照取 UI 传入的旧文本（而不是 DataStore：用户常常还没失焦保存）
        vm.resetSystemPrompt("自定义人格")
        dispatcher.scheduler.runCurrent()

        // i18n L4-B：复位 = 删键 = 出厂跟随语言，不是把默认串写回去
        verifyBlocking(settingsManager) { removeSystemPrompt() }
        assertTrue(
            "重置后应留下可撤销快照",
            vm.state.value.pendingUndo is SettingsUndo.ResetPrompt
        )

        vm.undoPending()
        dispatcher.scheduler.advanceUntilIdle()

        // 撤销后写回原值，不能写回默认值
        verifyBlocking(settingsManager) { setSystemPrompt("自定义人格") }
        assertNull(vm.state.value.pendingUndo)
    }

    @Test
    fun `文本已是默认值时恢复默认不产生撤销条`() = runTest(dispatcher.scheduler) {
        val vm = newVm()

        vm.resetSystemPrompt(SettingsKeys.Defaults.SYSTEM_PROMPT)
        dispatcher.scheduler.runCurrent()

        assertNull("默认值没有可撤销的差异", vm.state.value.pendingUndo)
        verifyBlocking(settingsManager, never()) { setSystemPrompt(any()) }
    }

    @Test
    fun `新操作顶掉旧窗口时旧定时器不得提前关闭新窗口`() = runTest(dispatcher.scheduler) {
        val vm = newVm()

        vm.resetSystemPrompt("第一版")
        dispatcher.scheduler.runCurrent()
        val first = vm.state.value.pendingUndo as SettingsUndo.ResetPrompt

        // 旧窗口走了一半，用户又触发一次（换掉了共享槽里的快照）
        dispatcher.scheduler.advanceTimeBy(UNDO_WINDOW_MS / 2)
        dispatcher.scheduler.runCurrent()
        vm.resetSystemPrompt("第二版")
        dispatcher.scheduler.runCurrent()
        val second = vm.state.value.pendingUndo as SettingsUndo.ResetPrompt
        assertEquals("第二版", second.previousPrompt)
        assertTrue("每次操作必须拿到新的代次", first.id != second.id)

        // 越过旧窗口的截止时刻：旧定时器若还在，会把新窗口一起关掉
        dispatcher.scheduler.advanceTimeBy(UNDO_WINDOW_MS / 2 + 100)
        dispatcher.scheduler.runCurrent()
        assertTrue(
            "旧定时器到点不应清算新快照",
            vm.state.value.pendingUndo is SettingsUndo.ResetPrompt
        )

        // 新窗口自己走完才作废
        dispatcher.scheduler.advanceTimeBy(UNDO_WINDOW_MS)
        dispatcher.scheduler.runCurrent()
        assertNull(vm.state.value.pendingUndo)
    }

    @Test
    fun `移除壁纸在撤销窗口内不删文件到期才删`() = runTest(dispatcher.scheduler) {
        val wallpaperStore: WallpaperStore = mock()
        Mockito.doReturn(wallpaperStore).`when`(container).wallpaperStore
        whenever(settingsManager.getWallpaperPath()).thenReturn("/data/user/0/wall.jpg")
        val vm = newVm(dispatcher)

        vm.clearWallpaper()
        dispatcher.scheduler.runCurrent()

        verifyBlocking(settingsManager) { setWallpaperPath("") }
        // 撤销窗口内文件必须保留，否则撤销时无图可恢复
        verify(wallpaperStore, never()).clearAll()

        // 窗口走完：快照作废，此时才真正删文件
        dispatcher.scheduler.advanceTimeBy(UNDO_WINDOW_MS + 1)
        dispatcher.scheduler.runCurrent()

        verify(wallpaperStore).clearAll()
        assertNull(vm.state.value.pendingUndo)
    }

    @Test
    fun `导入新壁纸会作废旧的撤销窗口且不删新图`() = runTest(dispatcher.scheduler) {
        val wallpaperStore: WallpaperStore = mock()
        Mockito.doReturn(wallpaperStore).`when`(container).wallpaperStore
        whenever(settingsManager.getWallpaperPath()).thenReturn("/data/user/0/old.jpg")
        wheneverBlocking { wallpaperStore.importFromContentUri(any()) }
            .thenReturn("/data/user/0/new.jpg")
        val vm = newVm(dispatcher)

        vm.clearWallpaper()
        dispatcher.scheduler.runCurrent()
        assertTrue(vm.state.value.pendingUndo is SettingsUndo.ClearWallpaper)

        vm.importWallpaper(mock())
        dispatcher.scheduler.runCurrent()

        assertNull("导入新图后旧快照必须作废", vm.state.value.pendingUndo)
        verifyBlocking(settingsManager) { setWallpaperPath("/data/user/0/new.jpg") }

        // 窗口到期也不能再 clearAll：那会删掉刚导入的这张
        dispatcher.scheduler.advanceTimeBy(UNDO_WINDOW_MS + 1)
        dispatcher.scheduler.runCurrent()
        verify(wallpaperStore, never()).clearAll()
    }

    /**
     * 立绘 ✎ 弹窗保存校准（pet-hitbox-debt，人裁 2026-12-11：两个输入框填数字）。
     *
     * UI 口径是**屏占比百分数**、存储口径是 fraction；保存必须同时
     * ① 换算后推给运行时对象（命中框当场跟着动）② 落进**当前那套形象**的派生键。
     */
    @Test
    fun `立绘校准保存_百分数换成分_并落到当前形象的派生键`() = runTest(dispatcher.scheduler) {
        whenever(settingsManager.getPetForm()).thenReturn("png:png-123")
        val vm = newVm(dispatcher)

        assertTrue(vm.savePetCalib("5", "-6.2"))
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(0.05f, vm.state.value.petCalibX, 1e-6f)
        assertEquals(-0.062f, vm.state.value.petCalibY, 1e-5f)
        assertEquals(0.05f, com.meapet.mobile.live2d.PetPlacement.calibX, 1e-6f)
        assertEquals(-0.062f, com.meapet.mobile.live2d.PetPlacement.calibY, 1e-5f)
        verifyBlocking(settingsManager) { setPetCalibX("png:png-123", 0.05f) }
        verifyBlocking(settingsManager) { setPetCalibY("png:png-123", -0.062f) }

        // 复位运行时对象，别把校准尾巴留给同 JVM 的下一条用例
        com.meapet.mobile.live2d.PetPlacement.setCalib(0f, 0f)
    }

    /** 非数字一律拒、不落盘、运行时对象不动——UI 靠返回值把弹窗留着给用户改。 */
    @Test
    fun `立绘校准拒绝非数字输入`() = runTest(dispatcher.scheduler) {
        whenever(settingsManager.getPetForm()).thenReturn("")
        val vm = newVm(dispatcher)

        assertFalse(vm.savePetCalib("", "5"))
        assertFalse(vm.savePetCalib("五", "5"))
        assertFalse(vm.savePetCalib("5", "abc"))
        dispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(settingsManager, never()) { setPetCalibX(any(), any()) }
        verifyBlocking(settingsManager, never()) { setPetCalibY(any(), any()) }
        assertEquals(0f, com.meapet.mobile.live2d.PetPlacement.calibX, 0f)
    }

    /** 带 % 手滑（"5%"）与负号（"-5"）都收；越界值按既有硬轨夹住而不是拒。 */
    @Test
    fun `立绘校准容忍负号与百分号并夹住越界`() = runTest(dispatcher.scheduler) {
        whenever(settingsManager.getPetForm()).thenReturn("live2d:live2d-1")
        val vm = newVm(dispatcher)

        // 百分号与负号：5% → 0.05、-5 → -0.05
        assertTrue(vm.savePetCalib("5%", "-5"))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.05f, vm.state.value.petCalibX, 1e-6f)
        assertEquals(-0.05f, vm.state.value.petCalibY, 1e-6f)
        verifyBlocking(settingsManager) { setPetCalibX("live2d:live2d-1", 0.05f) }
        verifyBlocking(settingsManager) { setPetCalibY("live2d:live2d-1", -0.05f) }

        // 越界：夹进 ±1.0 硬轨（与全局摆位同一条 clampOffset），不是拒收
        assertTrue(vm.savePetCalib("999", "-999"))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(1f, vm.state.value.petCalibX, 0f)
        assertEquals(-1f, vm.state.value.petCalibY, 0f)
        verifyBlocking(settingsManager) { setPetCalibX("live2d:live2d-1", 1f) }
        verifyBlocking(settingsManager) { setPetCalibY("live2d:live2d-1", -1f) }
        com.meapet.mobile.live2d.PetPlacement.setCalib(0f, 0f)
    }

    // ── 去水印派生完成后自动切过去（人裁 2026-12-13：「应当自动切，理由是用户期望为自动切」） ──
    //
    // 这一格钉的是**接线**：派生怎么落盘归 `com.meapet.mobile.live2d.PetFormWashTest`（那边真造脏 moc3），
    // 这里要钉的是「派生完了谁被换上」。真机那次误读正是这条接线的缺失造成的：
    // 派生与切换都正常，但切换要 4~8 秒（`pet-form-switch-feedback`），而旧实现刻意不切，
    // 屏幕上仍是带水印的源形象 ⇒ 用户读成「去水印失败」。

    private fun petRootForTest(): java.io.File {
        val filesRoot = java.nio.file.Files.createTempDirectory("mea-pet-wash").toFile()
        Mockito.doReturn(filesRoot).`when`(application).filesDir
        return filesRoot
    }

    /** 造一套已导入形象：形状必须是 `PetFormApplier.resolve` 认得的那一套（meta + mea.model3.json）。 */
    private fun seedForm(id: String, name: String, derivedFrom: String? = null) {
        val dir = java.io.File(com.meapet.mobile.live2d.PetFiles.root(application), id)
        dir.mkdirs()
        java.io.File(dir, "meta.json").writeText(
            buildString {
                append("""{"name":"$name","type":"live2d","edge":1024,"original":true""")
                if (derivedFrom != null) append(""","derivedFrom":"$derivedFrom"""")
                append("}")
            }
        )
        java.io.File(dir, "mea.model3.json").writeText("""{"FileReferences":{"Moc":"mea.moc3"}}""")
        java.io.File(dir, "mea.moc3").writeBytes(byteArrayOf(1, 2, 3, 4))
    }

    private fun washedReport(id: String, reused: Boolean = false) = com.meapet.mobile.live2d.PetFormStore.WashedReport(
        id = id, displayName = "源形象（去水印）", sourceId = "live2d-src",
        hiddenMeshes = 1, changedSlots = 2, bytes = 1024L, reused = reused,
    )

    @Test
    fun `去水印派生成功后自动切到派生那一套`() = runTest(dispatcher.scheduler) {
        val root = petRootForTest()
        try {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            seedForm("live2d-src", "源形象")
            val vm = newVm(dispatcher)
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals("开场列表里只有源形象", listOf("live2d-src"), vm.state.value.petForms.map { it.id })
            // 消费掉别处可能残留的重载旗，保证下面读到的是本次动作置的
            com.meapet.mobile.live2d.PetFormReload.consumeMain()
            com.meapet.mobile.live2d.PetFormReload.consumeOverlay()

            vm.washOutcome = com.meapet.mobile.live2d.PetFormStore.WashOutcome.Done(washedReport("live2d-derived"))
            vm.washPetForm("live2d-src")
            dispatcher.scheduler.advanceUntilIdle()

            assertTrue("切派生必须产生 override（不是回落内置）", com.meapet.mobile.live2d.PetFiles.hasOverride())
            assertEquals(
                "渲染侧用的目录必须是派生那一套",
                java.io.File(root, "pet/live2d-derived").absolutePath + "/",
                com.meapet.mobile.live2d.PetFiles.modelDir("assets/live2d/mea_live2d/"),
            )
            verifyBlocking(settingsManager, Mockito.times(1)) { setPetForm("live2d:live2d-derived") }
            assertTrue("主渲染链要收到重载信号", com.meapet.mobile.live2d.PetFormReload.consumeMain())
            assertTrue("悬浮窗链要收到重载信号", com.meapet.mobile.live2d.PetFormReload.consumeOverlay())
            // 派生名走资源拼接：此测试类没有 Robolectric（setUp 注释的红线），JVM 下
            // JSONObject 是桩、installed() 读不出 meta 的 name，源显示名回退成目录 id。
            // 「源显示名→派生名」这个口径本身归 PetFormWashTest（Robolectric）钉；
            // 这一格钉的是接线：名字确实经 petform_wash_name_fmt 拼出、参数确实传了。
            assertEquals(
                "派生名经资源 + 源显示名拼出",
                listOf("live2d-src" to "«R${R.string.petform_wash_name_fmt}»:live2d-src"),
                vm.washCalls,
            )
            assertTrue(
                "回执必须说「已另存并切到」，否则回执与界面上的形象对不上（那次误读的形状）",
                vm.state.value.petImportMessage?.startsWith("«R${R.string.petform_wash_done_switched_fmt}»") == true,
            )
        } finally {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            root.deleteRecursively()
        }
    }

    @Test
    fun `派生没东西可清、被闸拒绝、失败时都不切过去`() = runTest(dispatcher.scheduler) {
        val root = petRootForTest()
        try {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            seedForm("live2d-src", "源形象")
            val vm = newVm(dispatcher)
            dispatcher.scheduler.advanceUntilIdle()

            vm.washOutcome = com.meapet.mobile.live2d.PetFormStore.WashOutcome.NothingToWash
            vm.washPetForm("live2d-src")
            dispatcher.scheduler.advanceUntilIdle()
            assertTrue(vm.state.value.petImportMessage?.startsWith("«R${R.string.petform_wash_nothing}»") == true)

            vm.washOutcome = com.meapet.mobile.live2d.PetFormStore.WashOutcome.Refused(targets = 9)
            vm.washPetForm("live2d-src")
            dispatcher.scheduler.advanceUntilIdle()
            assertTrue(
                vm.state.value.petImportMessage?.startsWith("«R${R.string.petform_wash_refused_fmt}»") == true
            )

            vm.washOutcome = com.meapet.mobile.live2d.PetFormStore.WashOutcome.Failed(
                com.meapet.mobile.live2d.PetFormStore.WashFailure.LANDING, "rename 失败",
            )
            vm.washPetForm("live2d-src")
            dispatcher.scheduler.advanceUntilIdle()
            assertTrue(
                vm.state.value.petImportMessage?.startsWith("«R${R.string.petform_error_rename_landing}»") == true
            )

            assertEquals("派生本身被调了三次", 3, vm.washCalls.size)
            assertFalse("三种没另存成的结局都不该换掉屏幕上的形象", com.meapet.mobile.live2d.PetFiles.hasOverride())
            verifyBlocking(settingsManager, never()) { setPetForm(any()) }
        } finally {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            root.deleteRecursively()
        }
    }

    @Test
    fun `幂等复用第二次也自动切且回执走 reused 键`() = runTest(dispatcher.scheduler) {
        val root = petRootForTest()
        try {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            seedForm("live2d-src", "源形象")
            val vm = newVm(dispatcher)
            dispatcher.scheduler.advanceUntilIdle()
            com.meapet.mobile.live2d.PetFormReload.consumeMain()
            com.meapet.mobile.live2d.PetFormReload.consumeOverlay()

            // reused=true：没新建，但 report.id 指向已有派生，VM 仍切过去（幂等 = 两次结果一样）
            vm.washOutcome = com.meapet.mobile.live2d.PetFormStore.WashOutcome.Done(
                washedReport("live2d-derived", reused = true),
            )
            vm.washPetForm("live2d-src")
            dispatcher.scheduler.advanceUntilIdle()

            verifyBlocking(settingsManager, Mockito.times(1)) { setPetForm("live2d:live2d-derived") }
            assertTrue(
                "复用回执走 reused 键",
                vm.state.value.petImportMessage?.startsWith("«R${R.string.petform_wash_reused_switched_fmt}»") == true,
            )
        } finally {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            root.deleteRecursively()
        }
    }

    @Test
    fun `删源时若派生被选中则切到补完的派生`() = runTest(dispatcher.scheduler) {
        val root = petRootForTest()
        try {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            seedForm("live2d-derived", "去水印派生") // 补完后的派生（独立、可切）
            // 让 VM 读到的当前选中是源（live2d-src）——删源且源正被选中才触发自动切
            whenever(settingsManager.getPetForm()).thenReturn("live2d:live2d-src")
            whenever(settingsManager.petFormFlow).thenReturn(MutableStateFlow("live2d:live2d-src"))
            val vm = newVm(dispatcher)
            dispatcher.scheduler.advanceUntilIdle()
            com.meapet.mobile.live2d.PetFormReload.consumeMain()
            com.meapet.mobile.live2d.PetFormReload.consumeOverlay()

            vm.deleteOutcome = com.meapet.mobile.live2d.PetFormStore.DeleteOutcome.Deleted("live2d-derived")
            vm.deletePetForm("live2d-src")
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals("删源本体被调一次", listOf("live2d-src"), vm.deleteCalls)
            verifyBlocking(settingsManager, Mockito.times(1)) { setPetForm("live2d:live2d-derived") }
            assertTrue("切到补完派生产生 override", com.meapet.mobile.live2d.PetFiles.hasOverride())
            assertEquals(
                "渲染侧目录指向补完派生",
                java.io.File(root, "pet/live2d-derived").absolutePath + "/",
                com.meapet.mobile.live2d.PetFiles.modelDir("assets/live2d/mea_live2d/"),
            )
        } finally {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            root.deleteRecursively()
        }
    }

    @Test
    fun `删派生无子时仍退回内置`() = runTest(dispatcher.scheduler) {
        val root = petRootForTest()
        try {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            seedForm("live2d-derived", "去水印派生")
            // 当前选中的就是将被删的派生 → 删派生无子 → 退回内置
            whenever(settingsManager.getPetForm()).thenReturn("live2d:live2d-derived")
            whenever(settingsManager.petFormFlow).thenReturn(MutableStateFlow("live2d:live2d-derived"))
            val vm = newVm(dispatcher)
            dispatcher.scheduler.advanceUntilIdle()
            com.meapet.mobile.live2d.PetFormReload.consumeMain()
            com.meapet.mobile.live2d.PetFormReload.consumeOverlay()

            vm.deleteOutcome = com.meapet.mobile.live2d.PetFormStore.DeleteOutcome.Deleted(null)
            vm.deletePetForm("live2d-derived")
            dispatcher.scheduler.advanceUntilIdle()

            verifyBlocking(settingsManager, Mockito.times(1)) { setPetForm("") }
            assertFalse("退回内置无 override", com.meapet.mobile.live2d.PetFiles.hasOverride())
        } finally {
            com.meapet.mobile.live2d.PetFormApplier.resetForTest()
            root.deleteRecursively()
        }
    }

    /**
     * 音乐后台播放的两把开关（music-player）：设置页的读写走 MusicStore，不走 SettingsManager。
     *
     * 钉的是接线：UI 拨开关 ⇒ VM 调 `musicStore.setAutoStopOnExit`/`setKeepPlayingWhenLocked`；
     * 设置页读到的是 MusicStore 那条流的值（出厂默认：总闸开、锁屏继续播关，见 SettingsKeys.Defaults）。
     */
    @Test
    fun `音乐两把开关走 MusicStore 并回读进 UI 状态`() = runTest(dispatcher.scheduler) {
        val vm = newVm()
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue("出厂：自动关音乐开", vm.state.value.musicAutoStopOnExit)
        assertFalse("出厂：锁屏继续播关", vm.state.value.musicKeepPlayingWhenLocked)

        vm.updateMusicAutoStopOnExit(false)
        vm.updateMusicKeepPlayingWhenLocked(true)
        dispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(musicStore) { setAutoStopOnExit(false) }
        verifyBlocking(musicStore) { setKeepPlayingWhenLocked(true) }
        verifyBlocking(settingsManager, never()) { setToolboxEnabled(any()) }
    }
}
