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
@Composable
internal fun PageIntro(
    page: SettingsPage,
    shown: Boolean,
    onDismiss: () -> Unit,
) {
    if (shown) return
    val bodyRes = introBodyFor(page) ?: return // 没有介绍文案的页不弹（如根页/关于页）

    // 点任意处关闭：整屏遮罩 clickable，不做强制引导
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
            .clickable { onDismiss() },
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp)
                .clickable { onDismiss() },
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.page_intro_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(bodyRes),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Text(
                    text = stringResource(R.string.page_intro_dismiss),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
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
