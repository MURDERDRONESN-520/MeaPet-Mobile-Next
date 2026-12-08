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
import com.meapet.mobile.screen.dlcLocalPackLoadedByDefault
import com.meapet.mobile.screen.localOcrEffective
import com.meapet.mobile.screen.ocr.PpOcrModelState
import com.meapet.mobile.screen.localVisionEffective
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
        pack: Boolean = true,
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
        dlcLocalScreenEnabled = pack,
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
        // 包没装载时不许报"已开/未开"：那一格压根没渲染，报它就是报一个看不见的现值
        assertEquals(
            R.string.settings_screen_ocr_not_loaded,
            imageChannelSummaryParts(state(ocr = true, pack = false)).first
        )
    }

    /**
     * 装载闸是**加在旁边的第二道闸**，不许把 11-06 那条与门替换掉：
     * 三道齐了才生效，任一不开都不生效；而关掉包装不许改动 OCR / 本地识图自己的开关值
     * （值保留在 ViewModel 层，这里钉的是判定式本身）。
     */
    @Test
    fun packGateIsAnExtraGateNotAReplacement() {
        assertTrue(localVisionEffective(packLoaded = true, visionEnabled = true, localVisionEnabled = true))
        assertFalse(localVisionEffective(packLoaded = false, visionEnabled = true, localVisionEnabled = true))
        assertFalse(localVisionEffective(packLoaded = true, visionEnabled = false, localVisionEnabled = true))
        assertFalse(localVisionEffective(packLoaded = true, visionEnabled = true, localVisionEnabled = false))

        assertTrue(localOcrEffective(packLoaded = true, ocrEnabled = true))
        assertFalse("包装载了也不许替 OCR 子开关点头", localOcrEffective(packLoaded = true, ocrEnabled = false))
        assertFalse(localOcrEffective(packLoaded = false, ocrEnabled = true))
    }

    /** 从没拨过装载开关的老配置：本地两格任一开着就算已装载，别让人一升级就静默失去在用的功能。 */
    @Test
    fun neverTouchedPackDerivesFromExistingLocalSwitches() {
        assertFalse(dlcLocalPackLoadedByDefault(ocrEnabled = false, localVisionEnabled = false))
        assertTrue(dlcLocalPackLoadedByDefault(ocrEnabled = true, localVisionEnabled = false))
        assertTrue(dlcLocalPackLoadedByDefault(ocrEnabled = false, localVisionEnabled = true))
    }

    /**
     * DLC 页摘要的**两轴不许压成一格**（丙：导入 ≠ 装载）：
     * 拨了开关但资源没进设备，是"已装载 + 待装载"，不是"好了"，也不是"没装"。
     * 压成一轴的话，用户会以为开关一拨模型就到了设备上。
     */
    @Test
    fun dlcPackSummaryKeepsLoadAndImportAxesApart() {
        val none = state(pack = false).copy(ppOcrModelState = PpOcrModelState.NotImported)
        assertEquals(
            R.string.settings_dlc_pack_off to R.string.settings_dlc_pack_res_missing,
            dlcLocalPackSummaryParts(none)
        )
        assertEquals(
            "开关拨了、资源没进来：两轴各说各的",
            R.string.settings_dlc_pack_loaded to R.string.settings_dlc_pack_res_missing,
            dlcLocalPackSummaryParts(none.copy(dlcLocalScreenEnabled = true))
        )
        assertEquals(
            "只导入 OCR 一路也算资源在场——这包是捆绑卖的，缺哪一路由那两格逐条讲",
            R.string.settings_dlc_pack_res_present,
            dlcLocalPackSummaryParts(none.copy(dlcLocalScreenEnabled = true, ppOcrModelState = PpOcrModelState.Ready)).second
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
