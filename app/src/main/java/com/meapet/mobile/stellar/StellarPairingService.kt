/*
 * Copyright (c) 2026 MURDERDRONESN-520
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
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

package com.meapet.mobile.stellar

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.meapet.mobile.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Stellar 配对搜索前台服务（用户指令 2027-01「通知向导跟原版一样」：对齐原版
 * AdbPairingService 的通知行为——搜索中通知带「停止搜索」，发现端口后换成
 * 「输入配对码」通知（RemoteInput），找不到发提示通知）。
 *
 * 为什么要前台服务：搜索期间用户会切去系统「使用配对码配对设备」界面，应用不可见；
 * MIUI 等 ROM 不允许不可见应用访问网络（原版配对页同款警告），FGS（specialUse）
 * 才能稳住这条 mDNS 发现。启动失败（ROM 限制）降级普通通知——搜索照跑，只是存活率低。
 *
 * 生命周期：配对页进入 → start（FGS + 搜索通知）→ 发现端口 → 发输入通知（独立 id，
 * 服务退役后仍在）→ stopSelf；输码提交走 [StellarPairReceiver]（与本服务无关）。
 * 「停止搜索」→ 取消搜索通知 + 发「已停止搜索」+ stopSelf。
 */
class StellarPairingService : Service() {

    companion object {
        private const val TAG = "StellarPairing"
        const val ACTION_START = "com.meapet.mobile.stellar.action.PAIR_START"
        const val ACTION_STOP = "com.meapet.mobile.stellar.action.PAIR_STOP"

        /** 搜索中通知（FGS 挂的就是它；停止/换输入通知时取消）。 */
        private const val NOTIF_SEARCH = 0x57E1140

        /** 输码通知（RemoteInput）——独立 id：服务 stopSelf 时搜索通知被回收，它留下。 */
        private const val NOTIF_INPUT = 0x57E1142

        /** 提示通知（没找到/已停止）。 */
        private const val NOTIF_ALERT = 0x57E1143

        /** 搜索窗口：用户要切去系统配对界面，给足 60 秒（AdbMdns 内部自会反复刷新）。 */
        private const val DISCOVER_TIMEOUT_MS = 60_000L

        fun start(context: android.content.Context) {
            context.startForegroundService(
                Intent(context, StellarPairingService::class.java).setAction(ACTION_START)
            )
        }

        /** 通知动作「停止搜索」用普通 getService 即可（服务在跑就收 onStartCommand，
         * 不在跑就拉起即停；通知点击属前台语境，不受后台启动限制）。 */
        fun stopPendingIntent(context: android.content.Context): PendingIntent =
            PendingIntent.getService(
                context, 1,
                Intent(context, StellarPairingService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** 配对页「停止搜索」按钮：直接发 STOP（UI 点击属前台语境，startService 合法）。 */
        fun requestStop(context: android.content.Context) {
            context.startService(
                Intent(context, StellarPairingService::class.java).setAction(ACTION_STOP)
            )
            Unit
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundCompat()
                beginSearch()
            }
            ACTION_STOP -> {
                StellarLocal.pairSearchState = StellarLocal.PairSearchState.STOPPED
                val nm = notificationManager()
                nm.cancel(NOTIF_SEARCH)
                nm.notify(NOTIF_ALERT, simpleNotification(getString(R.string.settings_stellar_notif_stopped)))
                stopSelf()
            }
            else -> return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    private fun notificationManager() =
        getSystemService(android.app.NotificationManager::class.java)

    private fun startForegroundCompat() {
        StellarLocal.ensurePairingChannel(this)
        val notification = searchingNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIF_SEARCH, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIF_SEARCH, notification)
            }
        } catch (e: Throwable) {
            // ROM 限制起不了 FGS：降级普通通知，搜索照跑（存活率低些）。
            Log.w(TAG, "前台服务启动失败，降级普通通知", e)
            runCatching { notificationManager().notify(NOTIF_SEARCH, notification) }
        }
    }

    private fun beginSearch() {
        StellarLocal.pairSearchState = StellarLocal.PairSearchState.SEARCHING
        notificationManager().notify(NOTIF_SEARCH, searchingNotification())
        scope.launch(Dispatchers.IO) {
            val port = StellarLocal.discoverPairingPortWithTimeout(this@StellarPairingService, DISCOVER_TIMEOUT_MS)
            if (port == null) {
                StellarLocal.pairSearchState = StellarLocal.PairSearchState.NOT_FOUND
                val nm = notificationManager()
                nm.cancel(NOTIF_SEARCH)
                nm.notify(
                    NOTIF_ALERT,
                    simpleNotification(getString(R.string.settings_stellar_notif_notfound)),
                )
                stopSelf()
                return@launch
            }
            Log.i(TAG, "发现配对端口 $port，发输码通知")
            notificationManager().notify(NOTIF_INPUT, codeInputNotification(port))
            StellarLocal.pairSearchState = StellarLocal.PairSearchState.IDLE
            // 搜索使命完成：服务退役（搜索通知随 startForeground 注销被回收，输码通知独立 id 留下）。
            stopSelf()
        }
    }

    /** 搜索中通知：文案 + 「停止搜索」动作（照原版 screenshot 行为）。
     *  通知与 RemoteInput 全走 framework 系（原版 AdbPairingService 同款）——
     *  NotificationCompat 的 addRemoteInput 要 androidx 版 RemoteInput，混用会类型不匹配。 */
    private fun searchingNotification(): Notification {
        val stopAction = Notification.Action.Builder(
            null,
            getString(R.string.settings_stellar_notif_stop),
            stopPendingIntent(this),
        ).build()
        return Notification.Builder(this, StellarLocal.CHANNEL_PAIRING)
            .setSmallIcon(R.drawable.ic_settings_stellar)
            .setContentText(getString(R.string.settings_stellar_notif_searching))
            .addAction(stopAction)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()
    }

    /** 输码通知：RemoteInput 动作 → 提交走 [StellarPairReceiver]（端口进 intent extra）。 */
    private fun codeInputNotification(port: Int): Notification {
        val remoteInput = RemoteInput.Builder(StellarLocal.KEY_PAIR_CODE)
            .setLabel(getString(R.string.settings_stellar_pair_notif_action))
            .build()
        val pendingIntent = PendingIntent.getBroadcast(
            this, port,
            Intent(this, StellarPairReceiver::class.java)
                .setAction(StellarLocal.ACTION_PAIR_REPLY)
                .putExtra(StellarLocal.KEY_PAIR_PORT, port),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val action = Notification.Action.Builder(
            null,
            getString(R.string.settings_stellar_pair_notif_action),
            pendingIntent,
        ).addRemoteInput(remoteInput).build()
        return Notification.Builder(this, StellarLocal.CHANNEL_PAIRING)
            .setSmallIcon(R.drawable.ic_settings_stellar)
            .setContentTitle(getString(R.string.settings_stellar_pair_notif_title))
            .setContentText(getString(R.string.settings_stellar_pair_notif_text))
            .addAction(action)
            .setAutoCancel(true)
            .build()
    }

    private fun simpleNotification(text: String): Notification =
        Notification.Builder(this, StellarLocal.CHANNEL_PAIRING)
            .setSmallIcon(R.drawable.ic_settings_stellar)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
}