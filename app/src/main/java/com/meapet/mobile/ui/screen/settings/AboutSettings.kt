/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 furina315
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
*/

package com.meapet.mobile.ui.screen.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.core.AppInfo
import com.meapet.mobile.ui.component.LinkItem
import com.meapet.mobile.ui.component.rememberLogExport
import com.meapet.mobile.viewmodel.SettingsUiState
import com.meapet.mobile.viewmodel.SettingsViewModel
import com.meapet.mobile.ui.component.MorphingFlowerLoader

// ═══════════════════════════════════════════════════
//  关于：应用信息、版本更新、隐私政策与日志导出
// ═══════════════════════════════════════════════════

/** 关于卡片中的 Live2D 模型来源链接。 */
private const val LIVE2D_MODEL_SOURCE_URL = "https://www.bilibili.com/video/BV1AoX7BXEaN"

/**
 * 应用信息：名称/简介/版本、致谢、外部链接与技术栈。
 *
 * 原先是主界面「更多」菜单里的独立对话框，现并入关于页——版本、更新、隐私政策
 * 同属一个信息域，分散两处会让用户记两个入口。
 */
@Composable
internal fun AppInfoSection(viewModel: SettingsViewModel) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val appVersion = remember(context) {
        // 构建可追溯（llz 316a604）：版本号后附提交短哈希；release 另附构建时间
        val base = AppInfo.readVersion(context)
        val hash = com.meapet.mobile.BuildConfig.GIT_COMMIT_SHORT
        val time = com.meapet.mobile.BuildConfig.BUILD_TIME
        buildString {
            append(base)
            if (hash.isNotBlank() && hash != "nogit") append(" ($hash)")
            if (time.isNotBlank() && time != "dev") append("\n$time")
        }
    }
    val linkStyle = MaterialTheme.typography.bodySmall
    val state by viewModel.state.collectAsState()
    // 连点版本号 5 下解锁开发者选项（Android 惯例彩蛋形状）；解锁后计数无副作用
    var versionTaps by remember { mutableIntStateOf(0) }

    SectionTitle(stringResource(R.string.settings_section_app_info))

    // 项目名只认「MeaPet」和「梅尔桌宠」一对（人 2026-11-14 裁：一中一英，不随语言设置变），
    // 所以不走 strings.xml——那会随 locale 挑文件。写死在代码里。
    Text("MeaPet —— 梅尔桌宠", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(2.dp))
    Text(
        stringResource(R.string.settings_about_tagline, state.petName),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(R.string.settings_summary_about_version, appVersion),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clickable {
            versionTaps++
            if (versionTaps >= 5) {
                versionTaps = 0
                viewModel.enableDeveloperMode()
                android.widget.Toast.makeText(
                    context, context.getString(R.string.settings_about_toast_dev_enabled),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    )

    Spacer(Modifier.height(10.dp))
    HorizontalDivider()
    Spacer(Modifier.height(10.dp))

    Text(
        "又是逢初度，霜轻叶落时。\n11·1 | 十月初六",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(3.dp))
    // 信息行竖排（用户 2027-01 裁：这些信息竖着排下去，原横排 FlowRow 改为 Column，一条一行）。
    // 2026-12-27 增「复制作者电话」——它不是链接，是点击写剪贴板；
    // 2027-01 新增共同维护者 MURDERDRONESN 的 B 站主页（原有条目全部保持不变）。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LinkItem(
            stringResource(R.string.settings_about_link_model_source),
            LIVE2D_MODEL_SOURCE_URL, uriHandler, linkStyle
        )
        LinkItem(
            stringResource(R.string.settings_about_link_author_bilibili),
            AppInfo.authorBilibiliUrl, uriHandler, linkStyle
        )
        LinkItem(
            stringResource(R.string.settings_about_link_author_bilibili_mdr),
            AppInfo.author2BilibiliUrl, uriHandler, linkStyle
        )
        LinkItem(
            stringResource(R.string.settings_about_link_repo),
            AppInfo.gitRepoUrl, uriHandler, linkStyle
        )
        LinkItem(
            stringResource(R.string.settings_about_link_qq),
            AppInfo.qqGroupUrl, uriHandler, linkStyle
        )
        // 复制作者电话（人裁 2026-12-27）：不是链接——点击写入系统剪贴板并 Toast，样式与链接同族
        val phoneText = stringResource(R.string.settings_about_link_author_phone)
        val copyDoneText = stringResource(R.string.toolbox_ocr_copy_done)
        Text(
            phoneText,
            style = linkStyle.copy(
                color = MaterialTheme.colorScheme.primary,
                textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            ),
            modifier = Modifier.clickable {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText("MeaPet author phone", AppInfo.authorPhone)
                )
                android.widget.Toast.makeText(
                    context,
                    copyDoneText,
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            },
        )
    }

    Spacer(Modifier.height(6.dp))
    Text(
        stringResource(R.string.settings_about_tech_stack),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_MUTED_TEXT),
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

/** 更新：启动自动检查开关 + 手动检查。 */
@Composable
internal fun UpdateSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    darkTheme: Boolean
) {
    val uriHandler = LocalUriHandler.current

    SectionTitle(stringResource(R.string.settings_section_update))

    SettingsSwitchRow(
        label = stringResource(R.string.settings_update_auto_check),
        description = stringResource(R.string.settings_update_auto_check_desc),
        checked = state.enableAutoUpdateCheck,
        darkTheme = darkTheme,
        onCheckedChange = { viewModel.updateEnableAutoUpdateCheck(it) }
    )

    // 更新检查地址：用户自填，空着就是不检查。出厂不再替任何人指向仓库。
    var updateUrlText by remember(state.updateCheckUrl) { mutableStateOf(state.updateCheckUrl) }
    OutlinedTextField(
        value = updateUrlText,
        onValueChange = { updateUrlText = it },
        label = { Text(stringResource(R.string.settings_update_url_label)) },
        placeholder = { Text(stringResource(R.string.settings_update_url_placeholder)) },
        supportingText = {
            Text(
                stringResource(R.string.settings_update_url_hint),
                style = MaterialTheme.typography.bodySmall
            )
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .saveOnFocusChange { viewModel.updateUpdateCheckUrl(updateUrlText) },
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedButton(
            onClick = { viewModel.checkForUpdate() },
            enabled = !state.isCheckingUpdate
        ) {
            if (state.isCheckingUpdate) {
                MorphingFlowerLoader(size = 16.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                if (state.isCheckingUpdate) stringResource(R.string.settings_update_checking)
                else stringResource(R.string.settings_update_check_now)
            )
        }
    }

    // 手动检测结果：有更新时额外给一条发布页链接
    state.updateMessage?.let { message ->
        Spacer(Modifier.height(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary
        )
        state.updateReleaseUrl?.let { url ->
            Spacer(Modifier.height(2.dp))
            LinkItem(
                stringResource(R.string.settings_update_open_page),
                url, uriHandler, MaterialTheme.typography.bodySmall
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

/** 隐私与数据：查看隐私政策 + 导出日志。 */
@Composable
internal fun PrivacySection(
    onOpenPrivacyPolicy: () -> Unit
) {
    NavRow(stringResource(R.string.settings_privacy_view_policy), onOpenPrivacyPolicy)

    Spacer(Modifier.height(8.dp))

    // 导出日志（拉起系统分享，发给开发者排查问题）——与错误卡片共用同一模块
    val logExport = rememberLogExport()
    NavRow(
        label = if (logExport.exporting) stringResource(R.string.settings_privacy_exporting_log)
                else stringResource(R.string.settings_privacy_export_log),
        busy = logExport.exporting,
        onClick = logExport.export
    )

    Spacer(Modifier.height(8.dp))
}

/** 开源许可：MIT 全文与第三方声明都读随包的那一份（构建时从仓库根复制）。 */
@Composable
internal fun LegalDocsSection(
    onOpenLicense: () -> Unit,
    onOpenNotice: () -> Unit
) {
    SectionTitle(stringResource(R.string.settings_section_license))
    NavRow(stringResource(R.string.settings_license_apache_full), onOpenLicense)
    Spacer(Modifier.height(8.dp))
    NavRow(stringResource(R.string.settings_page_notice_doc), onOpenNotice)
    Spacer(Modifier.height(8.dp))
}

/**
 * 设置页里那种「一行文字 + 右箭头」的可点行。
 *
 * 抽出来是因为同一段 Surface/Row/箭头在这里写了四遍，而漏改其中一处就会出现
 * "同一个页面里两行长得不一样、点起来手感也不同"。
 */
@Composable
internal fun NavRow(
    label: String,
    onClick: () -> Unit,
    busy: Boolean = false
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy) { onClick() },
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (busy) {
                MorphingFlowerLoader(size = 18.dp)
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = 180f }
                )
            }
        }
    }
}

/** 图标来源署名：MDI 是 Apache 2.0，署名非强制但属良好实践。 */
@Composable
internal fun AttributionSection() {
    SectionTitle(stringResource(R.string.settings_section_icons))
    Text(
        text = stringResource(R.string.settings_icons_attribution),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ALPHA_FAINT_TEXT),
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

// ═══════════════════════════════════════════════════
//  通用子组件
// ═══════════════════════════════════════════════════
