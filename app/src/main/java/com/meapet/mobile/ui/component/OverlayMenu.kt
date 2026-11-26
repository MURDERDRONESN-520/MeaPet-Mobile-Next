package com.meapet.mobile.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.meapet.mobile.R
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.tts.TtsManager

/**
 * 顶部右上角菜单按钮组件。
 *
 * 主界面语音开关开启时，菜单按钮左侧显示喇叭快捷钮：
 * - TTS 播放中图标变为蓝色；
 * - 点击切换「本次会话」的语音（内存标志，重启恢复），静音时立即停止当前朗读。
 *
 * 「清除对话」的二次确认由上层的 Snackbar 负责（见 [com.meapet.mobile.ui.component.ConfirmSnackbarEffect]），
 * 本组件只把点击意图透传出去，不自己弹窗。
 */
@Composable
fun OverlayMenu(
    onSettings: () -> Unit = {},
    onClearConversation: () -> Unit = {},
    onShowMemories: () -> Unit = {},
    /** 进日记页（/diary 的菜单入口，两处同开一页）。 */
    onShowDiary: () -> Unit = {},
    /** 进关系页（/affection 的菜单入口，两处同开一页）。 */
    onShowAffection: () -> Unit = {},
    onToggleOverlay: () -> Unit = {},
    /** 是否提供「悬浮窗」入口（32 位 ARM 无 Live2D 原生核心时隐藏）。 */
    showOverlayEntry: Boolean = true,
    /** 压缩当前对话上下文（/compact 的菜单入口）。 */
    onCompact: () -> Unit = {},
    /** 进主界面调位态（摆位置与大小）。 */
    onAdjustPlacement: () -> Unit = {},
    modifier: Modifier = Modifier,
    /** 菜单按钮的屏幕位置（引导用）。 */
    onMenuButtonBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    /** 菜单里「设置」的位置——**屏幕坐标**（菜单在独立 Popup 窗口里，局部坐标换算不出去）。 */
    onSettingsEntryBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    /** 菜单展开/收起（引导据此推进）。 */
    onExpandedChange: (Boolean) -> Unit = {},
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showPopup by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var anchorHeight by remember { mutableStateOf(0) }
    val animProgress = remember { Animatable(0f) }

    LaunchedEffect(menuExpanded) {
        onExpandedChange(menuExpanded)
        if (menuExpanded) {
            showPopup = true
            animProgress.animateTo(1f, animationSpec = tween(200))
        } else if (showPopup) {
            animProgress.animateTo(0f, animationSpec = tween(200))
            showPopup = false
        }
    }

    // TTS 状态（经 Application 容器；主界面语音开关 + 播放中 + 会话静音）
    val context = androidx.compose.ui.platform.LocalContext.current
    val container = remember(context) { (context.applicationContext as? MeaPetApplication)?.container }
    val mainVoiceOn = if (container != null) {
        container.settingsManager.ttsMainEnabledFlow.collectAsState(initial = false).value
    } else false

    Row(
        modifier = modifier
            .padding(top = 48.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 喇叭快捷钮：仅主界面语音开关开启时显示
        if (mainVoiceOn && container != null) {
            SpeakerButton(container.ttsManager)
        }

        Box(
            modifier = Modifier
                .onGloballyPositioned { anchorHeight = it.size.height }
                .background(
                    color = Color.Black.copy(alpha = 0.25f),
                    shape = RoundedCornerShape(20.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.onGloballyPositioned { onMenuButtonBounds(it.boundsInRoot()) }
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_menu_more),
                    contentDescription = stringResource(R.string.common_more_options),
                    tint = Color.White
                )
            }

            if (showPopup) {
                Popup(
                    onDismissRequest = { menuExpanded = false },
                    alignment = Alignment.TopEnd,
                    offset = IntOffset(x = 0, y = anchorHeight + 8),
                    properties = PopupProperties(focusable = true)
                ) {
                    Surface(
                        modifier = Modifier
                            .widthIn(max = 160.dp)
                            .graphicsLayer {
                                alpha = animProgress.value
                                scaleX = 0.85f + 0.15f * animProgress.value
                                scaleY = 0.85f + 0.15f * animProgress.value
                                transformOrigin = TransformOrigin(1f, 0f) // 右上角锚点缩放
                            },
                        color = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(8.dp),
                        tonalElevation = 2.dp,
                        shadowElevation = 8.dp
                    ) {
                        Column {
                            Box(Modifier.onGloballyPositioned { coords ->
                                val topLeft = coords.localToScreen(androidx.compose.ui.geometry.Offset.Zero)
                                onSettingsEntryBounds(
                                    androidx.compose.ui.geometry.Rect(
                                        offset = topLeft,
                                        size = androidx.compose.ui.geometry.Size(
                                            coords.size.width.toFloat(),
                                            coords.size.height.toFloat(),
                                        ),
                                    )
                                )
                            }) {
                                MenuEntry(stringResource(R.string.settings_page_root), R.drawable.ic_menu_settings) { menuExpanded = false; onSettings() }
                            }
                            HorizontalDivider()
                            MenuEntry(stringResource(R.string.common_clear_chat), R.drawable.ic_menu_clear) { menuExpanded = false; showClearConfirm = true }
                            HorizontalDivider()
                            MenuEntry(stringResource(R.string.common_view_memories), R.drawable.ic_menu_memory) { menuExpanded = false; onShowMemories() }
                            HorizontalDivider()
                            MenuEntry(stringResource(R.string.common_diary), R.drawable.ic_menu_diary) { menuExpanded = false; onShowDiary() }
                            HorizontalDivider()
                            MenuEntry(stringResource(R.string.menu_affection), R.drawable.ic_menu_diary) { menuExpanded = false; onShowAffection() }
                            HorizontalDivider()
                            // 名字就叫 compact：它是输入框里那条 /compact 的菜单入口，
                            // 翻成「压缩上下文」反而对不上用户已经记住的那条命令
                            MenuEntry(stringResource(R.string.menu_compact_context), R.drawable.ic_menu_compact) { menuExpanded = false; onCompact() }
                            HorizontalDivider()
                            MenuEntry(stringResource(R.string.common_adjust_placement), R.drawable.ic_drag) { menuExpanded = false; onAdjustPlacement() }
                            // 悬浮窗只显示 Live2D 模型：缺原生核心时隐藏入口，避免点了没反应
                            if (showOverlayEntry) {
                                HorizontalDivider()
                                MenuEntry(stringResource(R.string.common_overlay), R.drawable.ic_menu_overlay) { menuExpanded = false; onToggleOverlay() }
                            }
                        }
                    }
                }
            }
        }
    }

    // 清除对话二次确认（防误触清空会话历史）
    if (showClearConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.common_clear_chat)) },
            text = { Text(stringResource(R.string.common_clear_chat_confirm_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showClearConfirm = false
                    onClearConversation()
                }) { Text(stringResource(R.string.common_clear), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

/** 菜单项：文本 + 矢量图标（MDI，见 tools/icons.txt）。 */
@Composable
private fun MenuEntry(label: String, iconRes: Int, onClick: () -> Unit) {
    DropdownMenuItem(
        // 撑满菜单宽度：不填的话每一项只按自己文字那么宽，
        // 「设置」这种两字项右边会空出约三分之一，点在空白处不响应（用户 2026-11-04 报"很容易没点到"）。
        // 视觉上是同一条菜单，触摸面就必须一样宽——不然死区看起来就是菜单的一部分。
        modifier = Modifier.fillMaxWidth(),
        text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
        onClick = onClick,
        leadingIcon = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier.padding(0.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}

/** 喇叭快捷钮：播放中变蓝；点击切换本次会话语音（静音立即停止）。 */
@Composable
private fun SpeakerButton(ttsManager: TtsManager) {
    val isPlaying by ttsManager.isPlaying.collectAsState()
    val muted by ttsManager.sessionMuted.collectAsState()

    // 颜色优先级：播放中=主题蓝 > 静音=灰 > 待播=白
    val tint = when {
        isPlaying -> MaterialTheme.colorScheme.primary
        muted -> Color.White.copy(alpha = 0.4f)
        else -> Color.White
    }
    val icon = if (muted && !isPlaying) R.drawable.ic_tts_volume_off
               else R.drawable.ic_tts_volume_on

    Box(
        modifier = Modifier
            .padding(end = 8.dp)
            .background(
                color = Color.Black.copy(alpha = 0.25f),
                shape = RoundedCornerShape(20.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        IconButton(onClick = { ttsManager.toggleSessionMute() }) {
            Icon(
                painter = painterResource(icon),
                contentDescription = if (muted) stringResource(R.string.common_cd_session_voice_enable)
                                    else stringResource(R.string.common_cd_session_voice_disable),
                tint = tint
            )
        }
    }
}
