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

package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.meapet.mobile.R

/**
 * 「关于 → 开源许可」两页的正文：把随包的法律文本**原样**显示出来。
 *
 * 文本取自 `assets/legal/`，而那份 assets 不是手抄的副本——构建时由 `copyLegalDocs`
 * 从仓库的 `LICENSE` / `LICENSES/` / `NOTICE.md` 原样复制（见 `app/build.gradle.kts`）。
 * 所以用户在应用里读到的许可条款，与仓库里那份永远是同一个字节序列；
 * 手抄副本会出现「根文件改了、应用里还在读旧条款」这种最难堪的漂移。
 *
 * 双许可证后，许可正文有两份（根 LICENSE = Apache-2.0、LICENSES/MIT.txt = MIT），
 * 故 [assetPaths] 可给多个路径，逐个渲染、各自可复制；任一路径读不到会单独报错，不假装"没有条款"。
 *
 * 两类法律文本分开渲染：许可证原文保持等宽纯文本原样；NOTICE 是说明文档，
 * 走 [MarkdownText]（复用聊天那套 Markwon——它已在 APK 内，无新依赖、未启用 HtmlPlugin，
 * 来源是随包资产而非外部输入）。[markdown] 控制这一分支。
 * 旧决策「不套 Markdown（Markwon 带 copyleft）」因 Markwon 已在用而失效，2026-11-24 翻案（人裁）。
 */
@Composable
fun LegalDocumentContent(
    assetPaths: List<String>,
    intro: String,
    markdown: Boolean = false,
) {
    val context = LocalContext.current
    val texts = assetPaths.map { path ->
        path to remember(path) {
            runCatching {
                context.assets.open(path).bufferedReader().use { it.readText() }
            }.getOrNull()
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = intro,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        texts.forEach { (path, text) ->
            if (text == null) {
                // 说实话：随包文件没打进来，不去假装"没有第三方组件"
                Text(
                    text = stringResource(R.string.legal_asset_missing_fmt, path),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            } else if (markdown) {
                // NOTICE 是说明文档：标题/列表/表格/强调按 GFM 渲染，仍可长按选中复制。
                MarkdownText(
                    markdown = text,
                    color = MaterialTheme.colorScheme.onSurface,
                    selectable = true,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            } else {
                // 许可证原文，保持等宽纯文本原样，不改排版。
                SelectionContainer {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
            }
        }
    }
}
