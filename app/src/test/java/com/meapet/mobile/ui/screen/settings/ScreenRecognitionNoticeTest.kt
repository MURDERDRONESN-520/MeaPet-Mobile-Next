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
import com.meapet.mobile.screen.ScreenRecognitionAccess
import com.meapet.mobile.screen.ScreenRecognitionAccess.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 识屏告知的钉子：用户 2026-10-30 裁掉「跳过引导弹一次告知窗」这一支，理由是
 * **文案已经承担了弹窗的功能**——那么文案就得一直被钉住。改这几句等于改防线，
 * 会让单测红。
 *
 * 2026-11-06 又钉上一层：开关那行的「可读」必须是**现值**而不是许诺。系统那一格开着
 * 而服务没绑上时（`system_server` 每进程服务连接数占满，实测
 * `bindService exceeded max service connection number per process`），旧文案照样写
 * 「已开启：除黑名单外默认可读」，下一屏却报「服务未连接」——两句互相打脸，
 * 而用户按第一句理解自己的设备。
 *
 * 2026-11-15 裁：未启用态的长介绍（含受限设置走法）撤出设置页——设置页不越界，
 * 走法归新手引导；本类不再钉 enable_notice。
 *
 * L3 资源化（2026-11-11）后文案本体搬进三语 strings.xml，这里钉的是**分支映射**：
 * 哪一态给哪条资源。文案内容的增删在资源档评审里把关，选错支当场在这里红。
 */
class ScreenRecognitionNoticeTest {

    @Test
    fun consequenceIsStatedBeforeTheSwitchIsOn() {
        assertEquals(
            "关闭态就要写明后果，不然告知落在拨完之后",
            R.string.settings_screen_master_off,
            screenMasterNoticeRes(false, ServiceState.BOUND)
        )
        assertEquals(R.string.settings_screen_master_off, screenMasterNoticeRes(false, ServiceState.ABSENT))
    }

    /** 三态里只有 BOUND 才许说「可读」。 */
    @Test
    fun readableIsClaimedOnlyWhenTheServiceIsActuallyAttached() {
        assertEquals(R.string.settings_screen_master_bound, screenMasterNoticeRes(true, ServiceState.BOUND))
        assertEquals(
            R.string.settings_screen_master_not_bound,
            screenMasterNoticeRes(true, ServiceState.ENABLED_NOT_BOUND)
        )
        assertEquals(R.string.settings_screen_master_absent, screenMasterNoticeRes(true, ServiceState.ABSENT))
    }

    /** 「开了但绑不上」不能反过来让用户再去开一遍——那一格本来就是开着的。 */
    @Test
    fun enabledButUnboundDoesNotBlameTheUser() {
        // 绑不上时的指引是 bound_notice（重启/重开），不是 enable_notice（去系统设置启用）
        assertEquals(R.string.settings_screen_service_bound_notice, accessibilityBoundNoticeRes())
    }

    /** 三态由两个独立事实合成，服务在场优先（授权串一时读不到不该降级结论）。 */
    @Test
    fun serviceStateCombinesTheTwoFacts() {
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = true, attached = true) ===
            ServiceState.BOUND)
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = false, attached = true) ===
            ServiceState.BOUND)
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = true, attached = false) ===
            ServiceState.ENABLED_NOT_BOUND)
        assertTrue(ScreenRecognitionAccess.stateOf(systemEnabled = false, attached = false) ===
            ServiceState.ABSENT)
    }
}
