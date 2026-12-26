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

import android.app.Application
import android.net.Uri
import com.meapet.mobile.R
import com.meapet.mobile.app.AppContainer
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.chat.AttachmentRef
import com.meapet.mobile.chat.AttachmentKind
import com.meapet.mobile.chat.AttachmentStore
import com.meapet.mobile.settings.ProviderStore
import com.meapet.mobile.settings.SettingsManager
import com.meapet.mobile.vision.VisionCapability
import com.meapet.mobile.vision.VisionFailure
import com.meapet.mobile.vision.VisionRouter
import com.meapet.mobile.vision.VisionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.kotlin.wheneverBlocking

/**
 * 附件图片闸的新契约（unified-vision-module 阶段 4，人裁「decide != CLOSED」）：
 * 拦不拦不再直接问 provider 目录，而是问统一识图模块——
 * 目录拦但本机 VLM 在场（且用户开了本地识图）也要放行；谁都看不了才拦。
 *
 * 旧三条钉（AttachmentStoreImageGateTest）钉的仍是 `ingest` 内部「allowImage 怎么执行」；
 * 这里钉的是 VM 给它的 allowImage **取值**换了判据。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatAttachmentGateTest {

    private val dispatcher: TestDispatcher = StandardTestDispatcher()

    private lateinit var application: MeaPetApplication
    private lateinit var container: AppContainer
    private lateinit var attachmentStore: AttachmentStore
    private lateinit var settingsManager: SettingsManager
    private lateinit var uri: Uri

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        application = mock()
        container = mock()
        attachmentStore = mock()
        settingsManager = mock()
        uri = mock()
        // AppContainer 属性为 by lazy，whenever(getter) 会拿到 null；一律 doReturn 直接设定
        // （桩集合仿 ChatViewModelTest：VM 的 init 会消费这些口子）
        Mockito.doReturn(attachmentStore).`when`(container).attachmentStore
        Mockito.doReturn(Job().apply { complete() }).`when`(container).warmUpJob
        Mockito.doReturn(mock<com.meapet.mobile.chat.ChatService>()).`when`(container).chatService
        Mockito.doReturn(mock<com.meapet.mobile.update.UpdateChecker>()).`when`(container).updateChecker
        Mockito.doReturn(mock<com.meapet.mobile.tts.TtsManager>()).`when`(container).ttsManager
        Mockito.doReturn(settingsManager).`when`(container).settingsManager
        Mockito.doReturn(com.meapet.mobile.chat.ConversationManager()).`when`(container).conversationManager
        // 空地址 = 不自动检查：init 里的 update 链（ChatViewModel:333）不会真跑
        whenever(settingsManager.getUpdateCheckUrl()).thenReturn("")
        // init 尾部的 restoreGame（ChatViewModel:1213）读存档：空串 = 无存档可恢复
        whenever(settingsManager.getGameState()).thenReturn("")
        wheneverBlocking { settingsManager.setGameState(anyOrNull()) }.then { }
        Mockito.doReturn(container).`when`(application).container
        Mockito.doAnswer { inv -> "«R${inv.getArgument<Int>(0)}»" }
            .`when`(application).getString(org.mockito.ArgumentMatchers.anyInt())
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun vision(catalogAccepts: Boolean, localVision: Boolean, vlmReady: Boolean): VisionService {
        val sm = mock<SettingsManager>()
        wheneverBlocking { sm.isScreenLocalVisionEnabled() }.thenReturn(localVision)
        whenever(sm.getModel()).thenReturn("m")
        val ps = mock<ProviderStore>()
        whenever(ps.supportsImageInput("m")).thenReturn(catalogAccepts)
        val capability = VisionCapability(sm, ps, { vlmReady })
        return VisionService(capability, VisionRouter(capability), VisionFailure(sm))
    }

    private fun wireVision(vision: VisionService) {
        Mockito.doReturn(vision).`when`(container).visionService
    }

    private fun accepted(ref: AttachmentRef) =
        wheneverBlocking { attachmentStore.ingest(any(), any()) }.thenReturn(AttachmentStore.Ingest.Accepted(ref))

    private val ref = AttachmentRef(id = "att-1", kind = AttachmentKind.IMAGE, fileName = "a.jpg", mimeType = "image/jpeg")

    @Test
    fun `目录拦但本机VLM在场也放行_ingest带allowImage=true`() = runTest(dispatcher.scheduler) {
        wireVision(vision(catalogAccepts = false, localVision = true, vlmReady = true))
        accepted(ref)
        val vm = ChatViewModel(application as Application)
        vm.onEvent(ChatEvent.AddAttachment(uri))
        advanceUntilIdle()
        verifyBlocking(attachmentStore) { ingest(uri, true) }
        assertTrue("放行的 chip 应进待发区", vm.state.value.pendingAttachments.contains(ref))
    }

    @Test
    fun `目录拦且本机看不了_ingest带allowImage=false`() = runTest(dispatcher.scheduler) {
        wireVision(vision(catalogAccepts = false, localVision = false, vlmReady = true))
        // primitive Boolean 参数不能用 argThat（拆箱 NPE）：用 eq() 精确匹配
        wheneverBlocking { attachmentStore.ingest(any(), eq(false)) }
            .thenReturn(AttachmentStore.Ingest.ImageBlocked)
        val vm = ChatViewModel(application as Application)
        vm.onEvent(ChatEvent.AddAttachment(uri))
        advanceUntilIdle()
        verifyBlocking(attachmentStore) { ingest(uri, false) }
        assertEquals("拦下应报「模型不支持」notice", "«R${R.string.chat_attach_model_unsupported}»", vm.state.value.notice)
    }
}
