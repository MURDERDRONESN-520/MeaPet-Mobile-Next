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

package com.meapet.mobile.initiative

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.update
import com.meapet.mobile.R
import com.meapet.mobile.chat.ChatMessage
import java.util.concurrent.atomic.AtomicInteger

/**
 * talkNow 的呈现路由（I3 已裁 2026-12-27 人裁，可见性判据）：
 *
 * - **悬浮窗开着** → 直接说：注入窗侧气泡（[com.meapet.mobile.live2d.Live2dRenderState.requestOverlaySpeech]）
 *   + TTS（走悬浮窗语音开关——与识屏自动档出声同口径）；
 * - **App 在前台**（聊天页开着）→ 页内呈现：消息已落历史（I6「消息即普通消息」），
 *   这里只递一次合并重读信号；
 * - **其余状态** → Notification：独立渠道、锁屏可见性 **private**（I3 剩子格已裁，
 *   与 1002 常驻通知实测 PRIVATE 同惯例）。
 *
 * 落历史不在此类——无条件先落（调用侧 [TalkNowInstance]），路由决定的是「额外怎么让人看见」。
 * 判据信号全取现成（窗态 `overlayActive` / 前台态 `AppForegroundState`），不新造。
 * 「App 在前台」对「聊天页开着」是现成信号的近似（设置页开着也算前台——消息落历史不出声，
 * 回聊天页可见；提案决策日志如实记这一格近似）。
 *
 * 权限被拒（反证 7）：`POST_NOTIFICATIONS` 未授予时通知腿降级为「只落历史 + 观测行记 fail」，
 * 不崩、不弹权限请求（请求流归 MainActivity 现值）。
 */
class TalkNowPresenter(
    private val context: Context,
    private val overlayActive: () -> Boolean,
    private val appInForeground: () -> Boolean,
    /** 悬浮窗态的 TTS（装配侧注 `container.ttsManager.speak(msg, Source.OVERLAY)`——开关闸在 TtsManager）。 */
    private val speakOverlay: (ChatMessage) -> Unit,
) {
    private val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val notificationId = java.util.concurrent.atomic.AtomicInteger(1100)

    /**
     * 页内路由信号：App 前台时递增一次。MainActivity 侧 collect 后递
     * `chatViewModel.reloadHistory()`（开场白先例同款——addMessage 不递增 snapshotRevision，
     * 聊天页不会自己重读）。container 不能反向摸 Activity/ViewModel，信号走 StateFlow。
     */
    private val _inAppPresent = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val inAppPresent: kotlinx.coroutines.flow.StateFlow<Long> = _inAppPresent

    /** 呈现一条主动消息；返回观测行用的通道名。 */
    fun present(message: ChatMessage): String {
        val channel = when {
            overlayActive() -> {
                com.meapet.mobile.live2d.Live2dRenderState.requestOverlaySpeech(message.content)
                speakOverlay(message)
                "overlay"
            }
            appInForeground() -> {
                _inAppPresent.update { it + 1 }
                "history"
            }
            else -> notifyChannel(message)
        }
        return channel
    }

    private fun notifyChannel(message: ChatMessage): String {
        if (!hasNotificationPermission()) {
            // 反证 7 的降级格：没权限不硬发（发出去也是静默失败），消息已在历史。
            Log.w(InitiativeKernel.TAG, "present id=${TalkNowInstance.TALK_NOW_ID.value} channel=notification fail:permission")
            return "notification-fail"
        }
        ensureChannel()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(context.getString(R.string.talk_now_notification_title))
            .setContentText(message.content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.content))
            // I3 剩子格已裁 = private：锁屏不显示正文文本（内容与 1002 常驻通知同惯例）。
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            // tap 打开 App（launcher intent，不引用 Activity 类）——I6 关的是「点通知续聊」的
            // 自定义 action；打开 App 看历史接着聊是「消息即普通消息」的天然入口，不是续聊机制。
            .setContentIntent(
                context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
                    android.app.PendingIntent.getActivity(
                        context, 0, launch,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                    )
                },
            )
            .build()
        notifications.notify(notificationId.getAndIncrement(), notification)
        return "notification"
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || channelCreated) return
        channelCreated = true
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.talk_now_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.talk_now_channel_desc)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        notifications.createNotificationChannel(channel)
    }

    private var channelCreated = false

    companion object {
        const val CHANNEL_ID = "talk_now"
    }
}
