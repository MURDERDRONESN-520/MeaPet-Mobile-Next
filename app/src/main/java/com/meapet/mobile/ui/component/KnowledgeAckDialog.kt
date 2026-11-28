package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.meapet.mobile.R
import com.meapet.mobile.ui.InitPageScaffold

/**
 * 知识库功能首次使用时的告知弹窗（人裁 2026-11-16 ⑫：「知情不是闸……要加弹窗的话就在第一次使用时一起弹」）：
 * - **日记生成**（闸在 [com.meapet.mobile.diary.DiaryGenerator]，未确认不发请求）：当天素材出端，必须过目才能发；
 * - **检索回退**（[com.meapet.mobile.knowledge.CloudSweepPath]，知情不设闸）：问话与日记条目摘录会发给 API 找相关记忆，一并告知。
 * 确认时调用侧两格同写：`setKnowledgeGenAcked()` + `setKnowledgeCloudSweepAcked()`。
 *
 * 强制告知（人裁 2026-11-21）：点遮罩、返回键不放行，只有两颗按钮；「暂不」是合法稳态
 * （这一轮不生成，下次补记再问），[onDismiss] 只由「暂不」触发。
 *
 * 形态：本弹窗是**运行期**触发（用户在主界面点"写日记"也会弹），故保留 Dialog 容器，
 * 内容用 InitPageScaffold 对齐全屏页视觉。与启动期独占全屏页（首启/升级/迁移）区分。
 */
@Composable
fun KnowledgeAckDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        InitPageScaffold(
            title = stringResource(R.string.knowledge_ack_title),
            body = {
                Text(
                    text = stringResource(R.string.knowledge_ack_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            actions = {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.knowledge_ack_dismiss))
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onConfirm) {
                        Text(stringResource(R.string.knowledge_ack_confirm))
                    }
                }
            },
        )
    }
}
