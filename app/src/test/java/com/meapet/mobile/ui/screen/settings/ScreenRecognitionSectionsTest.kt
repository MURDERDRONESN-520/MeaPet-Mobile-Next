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

package com.meapet.mobile.ui.screen.settings

import com.meapet.mobile.R
import com.meapet.mobile.screen.cloudFlagsAfterLocalOn
import com.meapet.mobile.screen.localVisionActive
import com.meapet.mobile.screen.localVisionAfterCloudOn
import com.meapet.mobile.screen.visionBranchLocks
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.screen.vision.SmolVlmModelState
import com.meapet.mobile.viewmodel.SettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 识屏页重排（人 2026-11-06 给的树）之后，折叠小节的摘要与伞开关语义的钉子。
 *
 * 摘要不是装饰：小节收起时它是那一节唯一的读数面，所以必须**只报现值**——
 * 「已选转发但没填模型」不能显示成"走两模型支"，那等于把没配好的东西报成配好了。
 *
 * L3 资源化（2026-11-11）后摘要文案搬进三语 strings.xml；这里钉的是**选支映射**
 * （哪一态选哪条资源），组串（join/fmt 填参）在组合期由 stringResource 完成。
 */
class ScreenRecognitionSectionsTest {

    private fun state(
        ocr: Boolean = false,
        vision: Boolean = false,
        chat: Boolean = false,
        twoModel: Boolean = false,
        model: String = "",
        localVision: Boolean = false,
        smolVlmReady: Boolean = false,
        auto: Boolean = false,
        interval: Int = SettingsKeys.Defaults.SCREEN_RECOGNITION_INTERVAL_SEC,
        jitter: Int = SettingsKeys.Defaults.SCREEN_RECOGNITION_JITTER_SEC,
    ) = SettingsUiState(
        screenOcrEnabled = ocr,
        screenVisionEnabled = vision,
        screenVisionChatModel = chat,
        screenVisionTwoModel = twoModel,
        screenVisionModel = model,
        screenLocalVisionEnabled = localVision,
        smolVlmModelState = if (smolVlmReady) SmolVlmModelState.Ready else SmolVlmModelState.NotImported,
        screenAutoTriggerEnabled = auto,
        screenRecIntervalSec = interval,
        screenRecJitterSec = jitter,
    )

    @Test
    fun imageChannelSummaryReportsBothSwitches() {
        assertEquals(
            R.string.settings_screen_ocr_off to R.string.settings_screen_vision_off,
            imageChannelSummaryParts(state())
        )
        assertEquals(
            R.string.settings_screen_ocr_on to R.string.settings_screen_vision_off,
            imageChannelSummaryParts(state(ocr = true))
        )
        assertEquals(
            R.string.settings_screen_ocr_off to R.string.settings_screen_vision_on,
            imageChannelSummaryParts(state(vision = true))
        )
    }

    /**
     * 「缺模型」与「开关关掉」是两回事（dlc-as-plain-import 步 2 还原 a8109868 删掉的
     * localSummaryDistinguishesMissingModelFromSwitchOff）：装载轴没了之后，
     * 摘要这一面仍能分辨"模型不在"（not_ready）与"模型在但没开看图"（ready + watch_off），
     * 而 watch_on 只在模型在场且那一格开着时才报——导入了模型不等于自动看图。
     */
    @Test
    fun localSummaryDistinguishesMissingModelFromSwitchOff() {
        assertEquals(
            R.string.settings_screen_local_not_ready to R.string.settings_screen_local_watch_off,
            localVisionSummaryParts(state())
        )
        assertEquals(
            R.string.settings_screen_local_ready to R.string.settings_screen_local_watch_off,
            localVisionSummaryParts(state(smolVlmReady = true))
        )
        assertEquals(
            R.string.settings_screen_local_ready to R.string.settings_screen_local_watch_on,
            localVisionSummaryParts(state(smolVlmReady = true, localVision = true))
        )
    }

    @Test
    fun cloudSummaryNeverClaimsAnUnconfiguredRoute() {
        assertEquals(R.string.settings_screen_cloud_direct, cloudVisionSummaryRes(state(chat = true)))
        assertEquals(
            R.string.settings_screen_cloud_forward_fmt,
            cloudVisionSummaryRes(state(twoModel = true, model = "qwen-vl-max"))
        )
        assertEquals(
            "选了转发却没填模型，必须说出来",
            R.string.settings_screen_cloud_forward_no_model,
            cloudVisionSummaryRes(state(twoModel = true))
        )
        assertEquals(R.string.settings_screen_cloud_none, cloudVisionSummaryRes(state()))
    }

    @Test
    fun autoSummaryGivesTheCadenceOnlyWhenItIsOn() {
        assertEquals(
            "关着就只说关",
            R.string.settings_screen_auto_summary_off,
            autoTriggerSummaryRes(state())
        )
        assertEquals(
            "开着才报节奏（间隔与随机偏移）",
            R.string.settings_screen_auto_summary_fmt,
            autoTriggerSummaryRes(state(auto = true, interval = 150, jitter = 20))
        )
    }

    /**
     * 画面通道**二选一**（人 2026-11-06 裁：选一个自动关对方）。
     * 反向不成立：关掉云端不该顺手把本地打开——那是用户没做过的一次选择。
     */
    @Test
    fun cloudAndLocalAreMutuallyExclusive() {
        assertFalse("开云端 ⇒ 本地自动关", localVisionAfterCloudOn(cloudOn = true, localVision = true))
        assertTrue("关云端 ⇒ 本地保持原样（开着就还开着）",
            localVisionAfterCloudOn(cloudOn = false, localVision = true))
        assertFalse(localVisionAfterCloudOn(cloudOn = false, localVision = false))

        assertEquals(false to false, cloudFlagsAfterLocalOn(localOn = true, chatModel = true, twoModel = false))
        assertEquals(false to false, cloudFlagsAfterLocalOn(localOn = true, chatModel = false, twoModel = true))
        // 关本地不动云端
        assertEquals(true to false, cloudFlagsAfterLocalOn(localOn = false, chatModel = true, twoModel = false))
    }

    /**
     * 锁的方向不对称（人 2026-11-06 指出"自动关对方不存在，因为变灰天然阻止"之后查出的死锁）：
     * 两枝同时为真是改版前的合法状态（老配置、老备份恢复都可能带过来），
     * 双向都锁会把设置页锁死——两枝一起灰、谁也点不动。云端必须留活口。
     */
    @Test
    fun neverLocksBothBranches() {
        assertEquals(false to true, visionBranchLocks(cloudPicked = true, localPicked = false))
        assertEquals(true to false, visionBranchLocks(cloudPicked = false, localPicked = true))
        assertEquals(false to false, visionBranchLocks(cloudPicked = false, localPicked = false))
        // 旧状态 both-on：云端仍可操作（一被操作就把本地关掉），本地锁住
        assertEquals(false to true, visionBranchLocks(cloudPicked = true, localPicked = true))
        assertFalse("任何组合都不许两枝同时锁",
            visionBranchLocks(true, true).first && visionBranchLocks(true, true).second)
    }

    /** 伞开关关掉时，端侧那一路必须也不跑——哪怕它自己那格还开着、模型也导入了。 */
    @Test
    fun umbrellaOffStopsLocalVisionToo() {
        assertTrue(localVisionActive(visionEnabled = true, localVisionEnabled = true))
        assertFalse(localVisionActive(visionEnabled = false, localVisionEnabled = true))
        assertFalse(localVisionActive(visionEnabled = true, localVisionEnabled = false))
        assertFalse(localVisionActive(visionEnabled = false, localVisionEnabled = false))
    }
}
