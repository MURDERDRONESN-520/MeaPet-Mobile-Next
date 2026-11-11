package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.meapet.mobile.R
import com.meapet.mobile.content.HitokotoClient
import com.meapet.mobile.content.TavilyClient
import com.meapet.mobile.settings.parseClickPoetryKeywords
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel

/**
 * 古诗词小节（甲档：单源 hitokoto）：开关 + 启用那一刻的一次性告知弹窗。
 *
 * 弹窗形态按人工裁决（2026-10-19 08:03，原话见台账）：保留、**无任何强制**、仅出现一次、
 * 点击任意位置即可关闭——拨开关当场生效，弹窗纯告知不拦路；告知只在首次启用时弹一次
 * （按点击弹会变噪声，等于没有告知）。端点地址直接取 [HitokotoClient.URL] 等常量，
 * UI 层不抄第二份字符串（防两处真值漂移）。
 *
 * 与检索线分节按人工指令（2026-10-19 22:26「需要单独」）：古诗词、任意关键词各自独立小节。
 */
@Composable
internal fun ClickPoetrySection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    var showPrivacyDialog by remember { mutableStateOf(false) }

    SectionTitle(stringResource(R.string.settings_poetry_section))

    SettingsSwitchRow(
        label = stringResource(R.string.settings_poetry_enable),
        checked = state.clickPoetryEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled ->
            viewModel.updateClickPoetryEnabled(enabled)
            if (enabled && !state.clickPoetryPrivacyAcked) {
                viewModel.acknowledgeClickPoetryPrivacy()
                showPrivacyDialog = true
            }
        }
    )

    if (showPrivacyDialog) {
        InfoNoticeDialog(
            title = stringResource(R.string.settings_poetry_dialog_title),
            text = stringResource(R.string.settings_poetry_dialog_body, HitokotoClient.URL)
        ) { showPrivacyDialog = false }
    }
}

/** 任意关键词小节（乙档：Tavily 检索线）：开关 + 关键词表 + 首次启用告知弹窗。 */
@Composable
internal fun ClickPoetrySearchSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    var showSearchPrivacyDialog by remember { mutableStateOf(false) }

    SectionTitle(stringResource(R.string.settings_poetry_search_section))

    SettingsSwitchRow(
        label = stringResource(R.string.settings_poetry_search_enable),
        checked = state.clickPoetrySearchEnabled,
        darkTheme = darkTheme,
        onCheckedChange = { enabled ->
            viewModel.updateClickPoetrySearchEnabled(enabled)
            if (enabled && !state.clickPoetrySearchPrivacyAcked) {
                viewModel.acknowledgeClickPoetrySearchPrivacy()
                showSearchPrivacyDialog = true
            }
        }
    )

    var keywordsText by remember(state.clickPoetrySearchKeywordsRaw) {
        mutableStateOf(state.clickPoetrySearchKeywordsRaw)
    }
    OutlinedTextField(
        value = keywordsText,
        onValueChange = { keywordsText = it },
        label = { Text(stringResource(R.string.settings_poetry_search_keywords_label)) },
        supportingText = {
            val parsed = parseClickPoetryKeywords(keywordsText)
            Text(
                if (parsed.isEmpty()) stringResource(R.string.settings_poetry_search_keywords_empty)
                else stringResource(
                    R.string.settings_poetry_search_keywords_fmt,
                    parsed.size,
                    parsed.take(4).joinToString(stringResource(R.string.common_list_separator))
                ) + if (parsed.size > 4) "…" else "",
                style = MaterialTheme.typography.bodySmall
            )
        },
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange {
                viewModel.updateClickPoetrySearchKeywords(keywordsText)
            },
        minLines = 1,
        maxLines = 3
    )

    if (showSearchPrivacyDialog) {
        InfoNoticeDialog(
            title = stringResource(R.string.settings_poetry_search_dialog_title),
            text = stringResource(R.string.settings_poetry_search_dialog_body, TavilyClient.URL)
        ) { showSearchPrivacyDialog = false }
    }
}

/**
 * 零强制告知弹窗（弹窗通用原则，人工裁决 2026-10-19 08:03）：不承载任何决策，
 * 点遮罩、点正文、返回键都能关——关掉不改变已经生效的开关状态。
 */
@Composable
internal fun InfoNoticeDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onDismiss),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.settings_dialog_tap_to_close),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
