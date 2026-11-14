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

    /**
     * DLC 页那一格的摘要：本地识字现值 + 本地看图**生效值**。
     *
     * 钉的是搬页之后仍然成立的那条：伞关着就不能报"本机看图已开"。
     * 这一格从识屏页整包搬来（人 2026-11-15 裁乙），搬走的只有入口位置；
     * 若摘要改成直接读 `screenLocalVisionEnabled`，与门就在读数面上被抹掉了。
     */
    @Test
    fun dlcBundleSummaryNeverClaimsVisionWhileUmbrellaIsOff() {
        assertEquals(
            R.string.settings_screen_ocr_off to R.string.settings_screen_local_watch_off,
            dlcLocalBundleSummaryParts(state())
        )
        assertEquals(
            "伞关着，本地识图那格即使开着也不许报已开",
            R.string.settings_screen_local_watch_off,
            dlcLocalBundleSummaryParts(state(localVision = true, smolVlmReady = true)).second
        )
        assertEquals(
            R.string.settings_screen_ocr_on to R.string.settings_screen_local_watch_off,
            dlcLocalBundleSummaryParts(state(ocr = true))
        )
        assertEquals(
            "伞开 + 本地开 + 模型就绪，才升成本机看图已开",
            R.string.settings_screen_local_watch_on,
            dlcLocalBundleSummaryParts(state(vision = true, localVision = true, smolVlmReady = true)).second
        )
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
