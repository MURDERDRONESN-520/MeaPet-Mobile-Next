package com.meapet.mobile.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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

/**
 * 知识库功能首次使用时的告知弹窗，一张讲清两件出端的事（人裁 2026-11-16 ⑫：
 * 「知情不是闸……要加弹窗的话就在第一次使用时一起弹」）：
 * - **日记生成**（闸在 [com.meapet.mobile.diary.DiaryGenerator]，未确认不发请求）：
 *   当天素材出端，必须过目才能发；
 * - **检索回退**（[com.meapet.mobile.knowledge.CloudSweepPath]，知情不设闸——
 *   「都已经接受数据发给服务商了，再以此为由是在左右脑互搏」）：
 *   问话与日记条目摘录会发给 API 找相关记忆，这里一并告知。
 * 确认时调用侧两格同写：`setKnowledgeGenAcked()` + `setKnowledgeCloudSweepAcked()`。
 *
 * 触发时机是日记生成第一次需要外发时（补记 NeedsAck），检索回退的告知随这张弹窗送达。
 *
 * 强制告知（人裁 2026-11-21「必须强制告知并强制等待」）：点遮罩、返回键**不再放行**，
 * 过这一关只有两颗按钮——告知本身不可绕过。与 [AutoUpdateOptInDialog] 的差别在
 * 「暂不」仍是合法稳态：不改变任何设置，只是这一轮不生成，下次打开补记还会再问。
 * [onDismiss] 因此只由「暂不」按钮触发。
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
        Card(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 48.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = stringResource(R.string.knowledge_ack_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.knowledge_ack_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.knowledge_ack_dismiss))
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onConfirm) {
                        Text(stringResource(R.string.knowledge_ack_confirm))
                    }
                }
            }
        }
    }
}
