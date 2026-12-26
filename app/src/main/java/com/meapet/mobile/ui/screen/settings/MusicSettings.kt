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

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.meapet.mobile.R
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 后台播放的两把开关（music-player）。
 *
 * 落点：人裁 2026-12-23T00:30:16「『自动关音乐功能』的 UI 落到设置页」——不进音乐页。
 * `keepPlayingWhenLocked` 与之同页（人裁只说「同落设置页还是分处不同页未指定，属实现形状」，
 * 这里取同页：两把开关管的是同一条真值表，分两处会被读成两套规则）。
 *
 * 说明行给的是**现值后果**（开关各自的判据），不是介绍：
 * - 自动关音乐＝后台播放总闸（人裁 2026-12-22 18:09:19）——开＝「桌宠在后台 ∧ 没有悬浮窗」
 *   那一格结束播放（16:21:59 的状态判据）；
 * - 关＝不主动结束播放内核；能否真的持续属系统行为，我方不接管（19:09:39 裁 β），
 *   所以文案不许诺「一定继续播」。
 */
@Composable
internal fun MusicSection(state: SettingsUiState, viewModel: SettingsViewModel, darkTheme: Boolean) {
    SettingsSwitchRow(
        label = stringResource(R.string.settings_music_auto_stop),
        description = stringResource(
            if (state.musicAutoStopOnExit) R.string.settings_music_auto_stop_on
            else R.string.settings_music_auto_stop_off
        ),
        checked = state.musicAutoStopOnExit,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateMusicAutoStopOnExit(it) },
    )
    SettingsSwitchRow(
        label = stringResource(R.string.settings_music_keep_playing),
        description = stringResource(
            if (state.musicKeepPlayingWhenLocked) R.string.settings_music_keep_playing_on
            else R.string.settings_music_keep_playing_off
        ),
        checked = state.musicKeepPlayingWhenLocked,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateMusicKeepPlayingWhenLocked(it) },
    )
}

/** 设置根页入口的摘要：两把开关都在时读总闸那一把的状态。 */
internal fun musicSummaryRes(autoStop: Boolean): Int =
    if (autoStop) R.string.settings_summary_music_auto else R.string.settings_summary_music_manual
