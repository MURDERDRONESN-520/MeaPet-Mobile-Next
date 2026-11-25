package com.meapet.mobile.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.ui.screen.settings.SettingsPage

/**
 * 按页介绍（app-onboarding-debt 人裁 2026-11-24：其余能力进入对应页才触发、且**仅介绍**）。
 *
 * 红线：无任何强制、按页仅一次、点任意处关闭、不承载"开启/同意"、不劝开、不代点。
 * 介绍与页面就近绑定——新功能只需在对应页加一句，不再维护全局段链（那是过时放大器）。
 */
/**
 * 按页介绍触发（app-onboarding-debt 人裁 2026-11-25 人测修正）：进页时若未介绍过，
 * 起手 [OnboardingTour.startPageIntro] 逐控件聚光介绍——**教设置的实质内容保留**
 * （讲清这栏是什么/该填什么），只是形式上不跨启动、不连播、不手把手续播。
 * 按页各一次、按任意处可关的红线由 OnboardingSpotlight 继续守。
 */
@Composable
internal fun PageIntro(
    page: SettingsPage,
    shown: Boolean,
    onStarted: () -> Unit,
) {
    LaunchedEffect(page, shown) {
        if (shown) return@LaunchedEffect
        val steps = introStepsFor(page) ?: return@LaunchedEffect
        OnboardingTour.startPageIntro(steps)
        onStarted()
    }
}

/** 各页逐控件介绍步骤——复用既有 TourStep，控件坐标由各页 tourHole 登记。 */
private fun introStepsFor(page: SettingsPage): List<TourStep>? = when (page) {
    SettingsPage.PROVIDER -> listOf(
        TourStep.PROVIDER_KEY, TourStep.PROVIDER_URL, TourStep.PROVIDER_MODEL,
    )
    SettingsPage.VOICE -> listOf(
        TourStep.VOICE_MODEL, TourStep.VOICE_SWITCH, TourStep.VOICE_SPEED, TourStep.VOICE_POETRY,
    )
    SettingsPage.SCREEN_RECOGNITION -> listOf(
        TourStep.SCREEN_MASTER, TourStep.SCREEN_SERVICE, TourStep.SCREEN_OCR,
        TourStep.SCREEN_CLOUD, TourStep.SCREEN_AUTO, TourStep.SCREEN_BLACKLIST,
    )
    SettingsPage.CHAT -> listOf(TourStep.CHAT_PROMPT, TourStep.CHAT_MEMORY)
    SettingsPage.APPEARANCE -> listOf(TourStep.APPEARANCE_MAIN, TourStep.APPEARANCE_PETFORM)
    SettingsPage.DATA -> listOf(TourStep.DATA_SECURITY, TourStep.DATA_BACKUP)
    SettingsPage.DLC -> listOf(TourStep.MENU_OTHERS) // DLC 页无专属控件，复用菜单项介绍
    else -> null
}

/** 每页一句"这页有什么"——只介绍，不含操作指引、不含"要不要打开 X"。 */
private fun introBodyFor(page: SettingsPage): Int? = when (page) {
    SettingsPage.VOICE -> R.string.page_intro_voice
    SettingsPage.SCREEN_RECOGNITION -> R.string.page_intro_screen
    SettingsPage.CHAT -> R.string.page_intro_chat
    SettingsPage.APPEARANCE -> R.string.page_intro_appearance
    SettingsPage.DATA -> R.string.page_intro_data
    SettingsPage.DLC -> R.string.page_intro_dlc
    else -> null
}
