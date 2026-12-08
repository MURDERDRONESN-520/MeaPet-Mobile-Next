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

package com.meapet.mobile.ui.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.meapet.mobile.ui.screen.settings.SettingsPage

/**
 * 按页介绍（app-onboarding-debt）：进页时若该页未完成引导，起手 [OnboardingTour.startPageIntro]
 * 逐控件介绍（教设置内容保留），**引导真正结束（走完/跳过）后**才写"已完成"标记——
 * 不在起手时写，避免用户没看完就切走导致标记失真。
 *
 * 红线路：无强制、按页一次、点任意处可关、不承载开启同意。标记存 DataStore，
 * 开发者选项重置会清掉——这两条都要可验证。
 */
@Composable
internal fun PageIntro(
    page: SettingsPage,
    shown: Boolean,
    onComplete: () -> Unit,
) {
    // 本页是否由我这里起手（避免误把默认 API 引导的结束也当成"本页已完成"）
    var startedHere by remember(page) { mutableStateOf(false) }

    LaunchedEffect(page, shown) {
        if (shown) return@LaunchedEffect
        val steps = introStepsFor(page) ?: return@LaunchedEffect
        OnboardingTour.startPageIntro(steps)
        startedHere = true
    }

    // 引导结束（active 由 true 变 false）时才写标记——走完或跳过都算完成
    LaunchedEffect(startedHere, OnboardingTour.active) {
        if (startedHere && !OnboardingTour.active) {
            onComplete()
            startedHere = false
        }
    }
}

/** 各页逐控件介绍步骤——复用既有 TourStep，控件坐标由各页 tourHole 登记。 */
private fun introStepsFor(page: SettingsPage): List<TourStep>? = when (page) {
    SettingsPage.PROVIDER -> listOf(
        TourStep.PROVIDER_ADD, TourStep.PROVIDER_PRESET, TourStep.PROVIDER_CREATE,
        TourStep.PROVIDER_CARD, TourStep.PROVIDER_KEY,
    )
    SettingsPage.VOICE -> listOf(
        TourStep.VOICE_MODEL, TourStep.VOICE_SWITCH, TourStep.VOICE_SPEED, TourStep.VOICE_POETRY,
    )
    SettingsPage.SCREEN_RECOGNITION -> listOf(
        TourStep.SCREEN_MASTER, TourStep.SCREEN_SERVICE, TourStep.SCREEN_OCR,
        TourStep.SCREEN_CLOUD, TourStep.SCREEN_AUTO, TourStep.SCREEN_BLACKLIST,
    )
    // 记忆系统已废止（1.8.4），CHAT_MEMORY 指向的控件已删，勿再登记该步——
    // 无 TourHole 时引导卡不画，表现为点完上一步后「2/2」不出现。
    SettingsPage.CHAT -> listOf(TourStep.CHAT_PROMPT)
    SettingsPage.APPEARANCE -> listOf(TourStep.APPEARANCE_MAIN, TourStep.APPEARANCE_PETFORM)
    SettingsPage.DATA -> listOf(TourStep.DATA_SECURITY, TourStep.DATA_BACKUP)
    SettingsPage.DLC -> listOf(TourStep.MENU_OTHERS) // DLC 页无专属控件，复用菜单项介绍
    else -> null
}
