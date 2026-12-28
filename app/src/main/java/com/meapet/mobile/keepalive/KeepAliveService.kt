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

package com.meapet.mobile.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.meapet.mobile.R
import com.meapet.mobile.asr.RecordingActiveBridge
import com.meapet.mobile.music.MusicMediaUi
import com.meapet.mobile.music.MusicNotificationBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 桌宠保活机器本体（pet-keepalive-system；状态根 working/pet-keepalive-system.md）。
 *
 * M 迁移（12-26，推导稿已批准）落定后的身份：这台机器（FGS 及其通知、boot/闹钟链、媒体/录音
 * 类型豁免）是进程里**唯一的常驻前台服务**。窗侧 `startForeground` 已退役——第十五层
 * 「搬出即独立行为本身」+ 第十六层「通知的必要性是保活」的字面执行：常驻通知随机器走，
 * 通知文本就是机器的自述，不做呈现细则。
 *
 * 通知归一：1002/channel `pet_keepalive` 是唯一常驻通知。播放内核建着媒体时，这条通知换
 * MediaStyle＋三播控按钮（12-04「同一条通知」先例延续，只换宿主）——构建逻辑从
 * `FloatingLive2dService` 逐行搬入；两个桥（[MusicNotificationBridge]/[RecordingActiveBridge]）
 * 是机器与租户内核之间的中立格，机器常驻、不 lazy 拉任何重内核。
 *
 * 类型仲裁（推导稿「集中声明」段）：manifest 声明 `specialUse|microphone|mediaPlayback` 三值，
 * 运行时按桥的现值 re-call `startForeground`——媒体在→+mediaPlayback、录音在→+microphone。
 * 集中式的理由：FGS 是进程级语义，机器一条 re-call 抬全进程；成败归反证 5 实测，不预设成功
 * （若零帧回归走 BC4 后备「窗侧按需自持 microphone」）。
 *
 * 判红⑤（反证 1 实测 12-25，Redmi/HyperOS）定案的落码保持：**本服务不持有闹钟链**。
 * 实测 boot 路径 `startForeground()` 被 ActivityManager 连拒（bg restriction）——旧版 log
 * 自称 `fg=true` 是假象；服务实际只是 service 优先级，MIUI SmartPower 按 idle 撤服（+78s）。
 * 现语义：
 * - 在场基线 = [PetKeepAlive] 手里的闹钟链；本服务起不成、被撤，都不影响链；
 * - `onDestroy` 只收尾服务自身，**不撤链**（撤链的唯一出口是 release 把注册集清空）；
 * - log 如实：startForeground 被拒就记被拒，不自称前台。
 *
 * START_NOT_STICKY（机器自身）：反证 1 终态——复活只靠 BOOT，闹钟不能冷启已死进程；被硬拉起
 * 只会留下没有消费者的空壳。registry 的 `restart` 槽是纯声明字段（M 迁移裁定）。
 */
class KeepAliveService : Service() {

    /** 桥订阅用的作用域（与窗侧 serviceScope 同形制），onDestroy 统一取消。 */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 媒体格现值（只由 [observeMusicMedia] 写）；null = 播放内核没建着媒体。 */
    private var mediaUi: MusicMediaUi? = null

    /** 录音格现值（只由 [observeRecording] 写）；类型仲裁输入。 */
    private var recordingActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // I7 入场门（2026-12-29 档1 判红后补）：系统按 `start-requested` 重发 crashed service
        // 时直接进 onCreate，绕过 App 侧复活裁决。注册表空 = 没有真实在场需求，
        // 起机器只会在通知栏留下 1002 常驻通知（原实现 onCreate 无条件 refreshForeground，
        // 空注册表检查却排在 onStartCommand，通知已经发出去了）。空注册表直接 stopSelf。
        val registry = (applicationContext as? com.meapet.mobile.app.MeaPetApplication)
            ?.container?.keepAliveRegistry
        if (registry == null || !registry.hasAny()) {
            Log.w(TAG, "onCreate dropped: empty registry（系统重发服务？无真实在场需求）")
            stopSelf()
            return
        }
        createNotificationChannel()
        refreshForeground()
        observeMusicMedia()
        observeRecording()
        Log.d(TAG, "service up（前台性见上一行 log；链在 PetKeepAlive，不随本服务）")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val registry = (applicationContext as? com.meapet.mobile.app.MeaPetApplication)?.container?.keepAliveRegistry
        if (registry == null || !registry.hasAny()) {
            // 无需求的起服务 = 空壳，立刻停；不留假在场
            Log.w(TAG, "start requested with empty registry, stopping")
            stopSelf()
            return START_NOT_STICKY
        }
        refreshForeground()
        registry.demandsSnapshot().forEach { (id, demand) ->
            Log.d(TAG, "demand id=${id.value} kind=${demand.kind} restart=${demand.restart}")
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // 撤服 ≠ 撤链（判红⑤）：系统 idle 撤服不动在场基线；链只在 release 清空注册集时撤。
        serviceScope.cancel()
        Log.d(TAG, "service down（链未撤：在场基线仍由闹钟链承载）")
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.keepalive_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(R.string.keepalive_channel_desc) }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        // M 迁移（12-26）：窗侧 channel "live2d_overlay" 退役——旧装机残留的这条通知渠道
        // 在此删除一次（channel 不随代码退役自动消失，用户侧会看到孤儿渠道）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).deleteNotificationChannel(LEGACY_OVERLAY_CHANNEL_ID)
        }
    }

    /**
     * 通知构建（M 迁移自 `FloatingLive2dService` 语义逐行搬入）。媒体在 → MediaStyle 那条；
     * 没有媒体 → 机器自述（keepalive 三语四键，文本宣告的是桌宠在场，不是窗）。
     */
    private fun createNotification(): Notification {
        mediaUi?.let { return createMediaNotification(it) }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.keepalive_notification_title))
                .setContentText(getString(R.string.keepalive_notification_text))
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle(getString(R.string.keepalive_notification_title))
                .setContentText(getString(R.string.keepalive_notification_text))
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .build()
        }
    }

    /**
     * 媒体态那条通知（M 迁移自窗侧逐行搬入）：MediaStyle 由 media3 的 helper 挂到会话（实测字节码：
     * 它把 `MediaSession` 的平台 token 注入 `Notification.MediaStyle`），播控按钮走本仓现成的
     * BroadcastReceiver 形制（[com.meapet.mobile.music.MusicControlReceiver]）——media3 自带的
     * `DefaultActionFactory` 只认 `MediaSessionService`，本案按 β 裁不建那个服务，故按钮
     * PendingIntent 自己发（request 码 9101–9103 沿用窗侧现值）。
     */
    private fun createMediaNotification(ui: MusicMediaUi): Notification {
        fun action(requestCode: Int, icon: Int, label: String, intentAction: String) =
            androidx.core.app.NotificationCompat.Action(
                icon,
                label,
                PendingIntent.getBroadcast(
                    this,
                    requestCode,
                    Intent(this, com.meapet.mobile.music.MusicControlReceiver::class.java).setAction(intentAction),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        return androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(ui.trackTitle ?: getString(R.string.app_name))
            .setContentText(getString(R.string.music_overlay_playing))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                action(
                    9101, android.R.drawable.ic_media_previous,
                    getString(R.string.music_action_previous),
                    com.meapet.mobile.music.MusicControlReceiver.ACTION_PREVIOUS,
                )
            )
            .addAction(
                action(
                    9102,
                    if (ui.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    getString(R.string.music_action_play_pause),
                    com.meapet.mobile.music.MusicControlReceiver.ACTION_PLAY_PAUSE,
                )
            )
            .addAction(
                action(
                    9103, android.R.drawable.ic_media_next,
                    getString(R.string.music_action_next),
                    com.meapet.mobile.music.MusicControlReceiver.ACTION_NEXT,
                )
            )
            .setStyle(
                ui.session?.let {
                    androidx.media3.session.MediaStyleNotificationHelper.MediaStyle(it).setShowActionsInCompactView(0, 1, 2)
                }
            )
            .build()
    }

    /**
     * 类型仲裁（推导稿「集中声明」段）：specialUse 恒在（桌宠在场是机器的本用），
     * 媒体在 +mediaPlayback、录音在 +microphone。manifest 声明的三值是这里的上限——
     * API 34 起 `startForeground` 传入的 types 须 ⊆ manifest 声明值。
     */
    private fun currentTypesMask(): Int {
        var mask = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (mediaUi != null) mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (recordingActive) mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return mask
    }

    /**
     * 转前台 + 按桥现值声明类型（起服务与桥变更共用这一条出口，re-call 语义）。
     *
     * 实测（v28 反证 1 轮，12-25 23:17）：AOSP14+/HyperOS 上 startForeground 调用**不抛**
     * 但 ActivityManager 侧照样拒（logcat 可见 "Service.startForeground() not allowed due to
     * bg restriction" ×3）——API 层 onSuccess ≠ 前台成立。措辞如实：只记调用未抛；
     * 前台性判定以系统侧 ActivityManager log 为准（反证 3/5 的观测面在系统侧）。
     */
    private fun refreshForeground() {
        val notification: Notification = createNotification()
        val types = currentTypesMask()
        val call = runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, types)
            } else {
                // <34（HyperOS 2 本机是 36，此路只是 minSdk 26 兜底）：类型由 manifest 声明值生效，
                // 无三参重载可传；三值权限行本身带 tools:targetApi=34，旧系统不查。
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        call.onSuccess {
            Log.d(TAG, "startForeground 调用未抛 types=$types（前台性以 ActivityManager 侧 log 为准）")
        }.onFailure { Log.w(TAG, "startForeground 调用抛错 types=$types: ${it::class.simpleName} ${it.message}") }
    }

    /**
     * 订阅「播放内核 → 本机器这条前台通知」的桥（M 迁移自窗侧逐行搬入；12-04T09:15:33 裁
     * 「并入现有前台服务、`MediaSession` 挂同一条通知」）。有媒体时这条通知换 MediaStyle＋播控
     * 按钮，媒体没了换回普通通知。
     *
     * 机器**不读** `container.musicPlayback`——那个 lazy 一读就把播放内核整个建起来
     * （DataStore 订阅也白建），而本服务常驻；它订阅的中立桥在没有音乐功能被用过时恒为 null。
     */
    private fun observeMusicMedia() {
        serviceScope.launch {
            MusicNotificationBridge.media.collect { ui ->
                if (ui == mediaUi) return@collect
                mediaUi = ui
                runCatching { refreshForeground() }
                    .onFailure { Log.w(TAG, "前台通知媒体态更新失败：${it.message}") }
            }
        }
    }

    /**
     * 订阅「采音 → 本机器类型仲裁」的桥（录音态入机器，推导稿「集中声明」段的运行时输入）。
     * 录音在→microphone 进 types，采音收尾→退掉。桥变更引起的 re-call 成败归反证 5 读数。
     */
    private fun observeRecording() {
        serviceScope.launch {
            RecordingActiveBridge.recording.collect { active ->
                if (active == recordingActive) return@collect
                recordingActive = active
                runCatching { refreshForeground() }
                    .onFailure { Log.w(TAG, "前台通知录音态更新失败：${it.message}") }
            }
        }
    }

    companion object {
        const val TAG = "KeepAliveService"
        /** 迁移后唯一常驻通知（窗侧 1001 已退役，channel 在 onCreate 删除）。 */
        private const val NOTIFICATION_ID = 1002
        private const val CHANNEL_ID = "pet_keepalive"
        /** 窗侧旧 channel（FloatingLive2dService 退役后由机器删除残留）。 */
        private const val LEGACY_OVERLAY_CHANNEL_ID = "live2d_overlay"

        /** 注册集非空时由 [PetKeepAlive] 调用（起机器的唯一入口）。被拒如实 log 不崩。 */
        fun startIfNeeded(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, KeepAliveService::class.java))
            }.onFailure { Log.w(TAG, "startIfNeeded 被拒：${it::class.simpleName} ${it.message}") }
        }
    }
}
