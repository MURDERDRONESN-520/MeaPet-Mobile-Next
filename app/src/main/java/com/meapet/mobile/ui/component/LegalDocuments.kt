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
 * 从仓库根的 `LICENSE` / `NOTICE.md` 原样复制（见 `app/build.gradle.kts`）。
 * 所以用户在应用里读到的许可条款，与仓库里那份永远是同一个字节序列；
 * 手抄副本会出现「根文件改了、应用里还在读旧条款」这种最难堪的漂移。
 *
 * 不套 Markdown 渲染器：NOTICE 里的表格在等宽纯文本下仍读得通，而渲染要么再引一套排版，
 * 要么把聊天里那套 Markwon 拖进来（它正带着待裁的那件 copyleft 组件），都不值。
 */
@Composable
fun LegalDocumentContent(assetPath: String, intro: String) {
    val context = LocalContext.current
    val text = remember(assetPath) {
        runCatching {
            context.assets.open(assetPath).bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = intro,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        if (text == null) {
            // 说实话：随包文件没打进来，不去假装"没有第三方组件"
            Text(
                text = stringResource(R.string.legal_asset_missing_fmt, assetPath),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        } else {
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
