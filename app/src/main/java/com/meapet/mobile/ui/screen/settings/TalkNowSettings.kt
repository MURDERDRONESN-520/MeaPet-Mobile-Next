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

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 「主动说点什么」设置卡（self-initiative-system M2，I1/I4/I5 取值 2026-12-27 已裁）：
 *
 * - 开关 = `talk_now_enabled`（出厂开；介绍归统一知情页那条告知，拨开关不弹窗——同开场白口径）；
 * - 叠用开关 = `talk_now_on_launch`（I1「AppLaunch 必须存在且可选」，默认开）；
 * - 两条滑杆 = 周期 x / 随机偏移 P（I1 出厂 30min±5min；改设置即生效——VM 侧写完后
 *   `rescheduleTalkNowBeat()` 重排，A1 的 schedule 签名不为此改动）；
 * - 上限滑杆 = `talk_now_daily_cap`（I5 人裁「日上限要可由用户设置」，默认 3；0 = 不出声）。
 *   最小间隔 10min 是实例常量不建键（I5 原话只对上限要求可调）。
 */
@Composable
internal fun TalkNowSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SectionTitle(stringResource(R.string.settings_talk_now_title))
    SettingsSwitchRow(
        label = stringResource(R.string.settings_talk_now_enable),
        description = stringResource(
            if (state.talkNowEnabled) R.string.settings_talk_now_on
            else R.string.settings_talk_now_off
        ),
        checked = state.talkNowEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateTalkNowEnabled(enabled) },
    )
    SettingsSwitchRow(
        label = stringResource(R.string.settings_talk_now_onlaunch),
        description = stringResource(
            if (state.talkNowOnLaunch) R.string.settings_talk_now_onlaunch_on
            else R.string.settings_talk_now_onlaunch_off
        ),
        checked = state.talkNowOnLaunch,
        darkTheme = darkTheme,
        onCheckedChange = { enabled -> viewModel.updateTalkNowOnLaunch(enabled) },
    )

    // 三条滑杆同屏召回滑杆的 draft 形制：拖动只改本地草稿，松手才落库（VM 落库后重排节拍）。
    val interval = state.talkNowIntervalSec.toFloat().coerceIn(TALK_NOW_INTERVAL_RANGE)
    var intervalDraft by remember(state.talkNowIntervalSec) { mutableStateOf(interval) }
    Text(
        text = stringResource(R.string.settings_talk_now_interval_fmt, intervalDraft.toInt()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Slider(
        value = intervalDraft,
        onValueChange = { intervalDraft = it },
        onValueChangeFinished = { viewModel.updateTalkNowIntervalSec(intervalDraft.toInt()) },
        valueRange = TALK_NOW_INTERVAL_RANGE,
        steps = TALK_NOW_INTERVAL_STEPS,
        enabled = !LocalInputsBlocked.current,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme)),
    )
    Spacer(Modifier.height(6.dp))

    val jitter = state.talkNowJitterSec.toFloat().coerceIn(TALK_NOW_JITTER_RANGE)
    var jitterDraft by remember(state.talkNowJitterSec) { mutableStateOf(jitter) }
    Text(
        text = stringResource(R.string.settings_talk_now_jitter_fmt, jitterDraft.toInt()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Slider(
        value = jitterDraft,
        onValueChange = { jitterDraft = it },
        onValueChangeFinished = { viewModel.updateTalkNowJitterSec(jitterDraft.toInt()) },
        valueRange = TALK_NOW_JITTER_RANGE,
        steps = TALK_NOW_JITTER_STEPS,
        enabled = !LocalInputsBlocked.current,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme)),
    )
    Spacer(Modifier.height(6.dp))

    val cap = state.talkNowDailyCap.toFloat().coerceIn(TALK_NOW_CAP_RANGE)
    var capDraft by remember(state.talkNowDailyCap) { mutableStateOf(cap) }
    Text(
        text = stringResource(R.string.settings_talk_now_cap_fmt, capDraft.toInt()),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Slider(
        value = capDraft,
        onValueChange = { capDraft = it },
        onValueChangeFinished = { viewModel.updateTalkNowDailyCap(capDraft.toInt()) },
        valueRange = TALK_NOW_CAP_RANGE,
        steps = TALK_NOW_CAP_STEPS,
        enabled = !LocalInputsBlocked.current,
        modifier = Modifier.fillMaxWidth(),
        colors = SliderDefaults.colors(inactiveTrackColor = sliderTrackColor(darkTheme)),
    )
}
