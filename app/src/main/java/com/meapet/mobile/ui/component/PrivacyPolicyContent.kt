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

package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R
import com.meapet.mobile.core.AppInfo

// ═══════════════════════════════════════════════════
//  隐私政策版本与日期
// ═══════════════════════════════════════════════════
// 硬编码在此而非 local.properties：修订政策必然改动本文件文案，版本号/日期随代码一起
// 提交，避免放配置里时漏改。
const val PRIVACY_POLICY_VERSION = "1.7"
const val PRIVACY_POLICY_EFFECTIVE_DATE = "2026-07-29"
const val PRIVACY_POLICY_UPDATE_DATE = "2026-12-27"

/**
 * 「数据导出与自动备份」小节：这一节的真值由应用自身的数据通道决定。
 */
@Composable
private fun PrivacyBackupSection(title: String) {
    PrivacySection(title) {
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_1))
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_2))
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_3))
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_4))
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_5))
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_6))
        PrivacyBullet(stringResource(R.string.privacy_backup_bullet_7))
    }
}

/**
 * 共享的隐私政策正文内容（纯内容，不含任何外壳组件）。
 *
 * 供设置页的隐私政策子页使用。本应用不包含任何统计 SDK：
 * 政策声明不采集使用数据，并说明数据导出与自动备份的边界。
 * 开头的「MeaPet（梅尔桌宠）」是项目名（人 2026-11-14 裁：固定一对，不随桌宠名配置、不随语言变）。
 */
@Composable
fun PrivacyPolicyContent() {
    PrivacyPolicyWithoutSdk()
}

/** 隐私政策全文：本应用不包含任何统计 SDK。 */
@Composable
private fun PrivacyPolicyWithoutSdk() {
    PrivacyHeader()

    PrivacySection(stringResource(R.string.privacy_section_overview)) {
        Text(
            stringResource(R.string.privacy_overview_body, AppInfo.devName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    PrivacySection(stringResource(R.string.privacy_section_data_handling)) {
        PrivacyBullet(stringResource(R.string.privacy_data_bullet_1))
        PrivacyBullet(stringResource(R.string.privacy_data_bullet_2))
        PrivacyBullet(stringResource(R.string.privacy_data_bullet_3))
    }

    PrivacySection(stringResource(R.string.privacy_section_screen)) {
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_1))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_2))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_3))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_4))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_5))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_6))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_7))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_8))
        PrivacyBullet(stringResource(R.string.privacy_screen_bullet_9))
    }

    PrivacyBackupSection(stringResource(R.string.privacy_section_backup))

    PrivacySection(stringResource(R.string.privacy_section_rights)) {
        PrivacyBullet(stringResource(R.string.privacy_rights_bullet_1))
    }

    PrivacySection(stringResource(R.string.privacy_section_contact)) {
        Text(
            stringResource(
                R.string.privacy_contact_body,
                AppInfo.devName, AppInfo.gitRepoUrl, AppInfo.contactEmail, AppInfo.authorBilibiliUrl,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // 第一责任人（人裁 2026-12-27，同日措辞更正：原「责任人」）：全文最底下的署名块——这份政策与数据处理由谁负责。
    // 署名随 AppInfo 注入走（与概述主体、联系邮箱同一来源），fork 换维护者时署名跟着换。
    PrivacySection(stringResource(R.string.privacy_section_owner)) {
        Text(
            text = "Signed-off-By: ${AppInfo.devName} <${AppInfo.contactEmail}>",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 隐私政策头部：版本、生效时间与修订时间（共享 [PRIVACY_POLICY_VERSION] 等常量）。
 */
@Composable
private fun PrivacyHeader() {
    Column(
        modifier = Modifier.padding(bottom = 8.dp)
    ) {
        Text(
            stringResource(R.string.privacy_version_fmt, PRIVACY_POLICY_VERSION),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            stringResource(R.string.privacy_effective_fmt, PRIVACY_POLICY_EFFECTIVE_DATE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            stringResource(R.string.privacy_updated_fmt, PRIVACY_POLICY_UPDATE_DATE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 隐私政策小节标题。
 */
@Composable
private fun PrivacySection(
    title: String,
    content: @Composable () -> Unit
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
    )
    content()
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
        modifier = Modifier.padding(top = 12.dp)
    )
}

/**
 * 隐私政策 bullet 条目。
 */
@Composable
private fun PrivacyBullet(text: String) {
    Text(
        text = "• $text",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}
