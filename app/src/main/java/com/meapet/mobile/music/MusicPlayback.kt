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

package com.meapet.mobile.music

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.meapet.mobile.settings.SettingsKeys
import com.meapet.mobile.ui.MainActivity
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import com.meapet.mobile.core.AppForegroundState
import com.meapet.mobile.keepalive.KeepAliveKind
import com.meapet.mobile.keepalive.PetKeepAlive
import com.meapet.mobile.keepalive.RestartPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * 用户侧失败信号的内容（载体＝Toast：人裁 2026-12-22 20:41:15；**文案分档**：人裁 2026-12-23T00:29:39）。
 *
 * 这里只把「哪一档」传出去，具体措辞在字符串资源里（AI 补、实现时定）——
 * 四格各一条不同判语，不共用一条通用文案。
 */
enum class MusicNotice {
    /** SAF 被取消（没选文件）。 */
    SAF_CANCELLED,

    /** 复制进私有目录失败或空间不足。 */
    IMPORT_FAILED,

    /** 选中的不是那五种格式（白名单外的自然落这一档，不与「复制失败」混一条）。 */
    IMPORT_UNSUPPORTED,

    /** 播放中途 IO/解码错，或当前曲目本体被删。 */
    PLAY_FAILED,
}

/** 播放态快照：音乐页下区与最小组件都消费这一份，不各自持状态（提案「态与模式从内核一处投影」）。 */
data class MusicPlaybackState(
    val currentEntry: MusicEntry? = null,
    val isPlaying: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val mode: MusicPlayMode = MusicPlayMode.SEQUENTIAL,
    val volume: Float = 1f,
    /** 通知按序号递增：UI 侧只在序号变化时弹一次 Toast，不重复弹。 */
    val noticeSeq: Long = 0L,
    val notice: MusicNotice? = null,
) {
    /** 无当前曲目：最小组件置灰不可按、不盲播（人裁 2026-12-21 13:52:43）。 */
    val hasCurrent: Boolean get() = currentEntry != null
}

/**
 * 播放内核（music-player）。
 *
 * 两条实测/裁定决定的形制：
 * 1. **线程契约**（正证实测逼出）：ExoPlayer 有 app-thread 契约，player 必须在创建它的那条线程上访问，
 *    普通后台线程 `build()` 当场抛 `IllegalStateException: Player is accessed on the wrong thread`
 *    （探针 p1 档五格全灭）。本案落的是提案那条实现约束里的**第二个选项**：player 的 app 线程
 *    ＝**主线程**，本类对外所有命令都 post 进主线程 Handler，采样用 `postDelayed` 自续、不阻塞它。
 *    （AI 补的落点理由：下区按人裁「接官方槽位」用 `media3-ui-compose-material3`，那些槽位在 Compose
 *    即 UI 线程上直接读 `Player` —— 若把 player 关在专用 `HandlerThread` 上，UI 一读就撞同一条契约。
 *    探针当年用专用线程是因为它在 `onCreate` 里就 `finish()`、没有 UI 线程可依附，不是本案的形状。
 *    media3 的加载/解码本来就在它自己的线程上，主线程只承担 API 调用，正证的渲染读数也支持这一点。）
 * 2. **焦点不自写**（人裁 2026-12-23T00:29:40「找一个开源实例抄，不建议自行实现」）：照抄
 *    `1kui/MelodyPlayer` 那一串 builder 参数，焦点全交给 media3 自带的 AudioFocusManager，
 *    App 侧不写 `AudioFocusRequest`、不写焦点回调、不自定 duck 系数。取证见状态根
 *    `reference/melodyplayer/2026-12-23-audio-focus/`。
 *
 * player 只在真要播时建（没音乐需求时不白起解码器）。
 */
class MusicPlayback(
    context: Context,
    private val store: MusicStore,
    private val library: MusicLibrary,
    /** 保活机器边界（pet-keepalive M 迁移 12-26）：租户 2「音乐挂机器」的需求登记入口。 */
    private val keepAlive: PetKeepAlive,
) {

    private val appContext = context.applicationContext
    /** player 的全部访问都在这条 handler 上（＝主线程，见类注释的线程契约落点）。 */
    private val h = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private var player: ExoPlayer? = null

    /**
     * 媒体会话：与 player 同建同放（12-04 裁「`MediaSession` 挂同一条通知」）。
     * 服务侧不直接读内核（一读会把内核 lazy 建起来），只经 [MusicNotificationBridge] 取这一份引用，
     * 用它给保活机器那条常驻通知（1002）挂 MediaStyle。`@Volatile`：建/放在内核 app 线程（＝主线程），
     * 桥的镜像订阅在另一条协程上读它。
     */
    @Volatile
    private var mediaSession: MediaSession? = null

    /**
     * 媒体桥的「有可播媒体」真值（M 迁移 12-26 修复）：通知归一后 1002 是唯一常驻通知，
     * 有媒体时换 MediaStyle、媒体清了必须换回机器自述「桌宠在场」。原先只在 releasePlayer
     * 才 publish(null)，而内核 release()/shutdown() 全仓无调用点 → 播过一次音乐后桥永不为
     * null、通知永久停在 MediaStyle。本格在 attachMediaSession 置 true，在「清空媒体」
     * （onBackgroundPlaybackCheck 停播 / onEntryDeleted / releasePlayer）置 false；
     * 暂停与自然播完不清（仍可一键续播，保留媒体卡片）。
     */
    @Volatile
    private var mediaAttached = false
    private var queue: List<MusicEntry> = emptyList()
    private var queueIndex: Int = -1
    private var sampling = false

    private val _state = MutableStateFlow(MusicPlaybackState())
    val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    /**
     * 两个后台播放开关的内存快照（形制同 `SettingsManager` 的 `cachedPrefs`：检查时机是同步的
     * `MainActivity.onStop` 与服务 `onDestroy`，那里不是协程，不能现场 `first()` 读 DataStore）。
     */
    @Volatile
    private var autoStopSnapshot: Boolean = SettingsKeys.Defaults.MUSIC_AUTO_STOP_ON_EXIT

    @Volatile
    private var keepPlayingSnapshot: Boolean = SettingsKeys.Defaults.MUSIC_KEEP_PLAYING_WHEN_LOCKED

    init {
        ioScope.launch { store.autoStopOnExitFlow.collect { autoStopSnapshot = it } }
        ioScope.launch { store.keepPlayingWhenLockedFlow.collect { keepPlayingSnapshot = it } }
        // 两个检查时机（17:28:40）就是这两条状态的翻转本身：
        // App 切到后台那一刻（AppForegroundState 在 onActivityStopped 里翻）与
        // 桌宠在场态翻转那一刻（M 迁移 12-26：输入从 Live2dRenderState.overlayActive 换成
        // 保活注册表——判据「桌宠在不在」回归本意，窗只是当时的其中一种在场形态）。
        // 排除音乐自身的登记：否则这条 demand 会让「后台+窗关+总闸开」误入窗分支（BC3 的反噬）。
        // 判据落在订阅上，不在各入口接线——每个入口只需让系统落进/离开这一格（16:21:59）。
        ioScope.launch {
            combine(AppForegroundState.inForeground, keepAlive.registry.active) { fg, active ->
                fg to (active - PetKeepAlive.MUSIC_CONSUMER).isNotEmpty()
            }.collect { (fg, petPresent) -> onBackgroundPlaybackCheck(fg, petPresent) }
        }
        // 播放态 → 保活机器那条常驻通知（1002）的镜像（标题/是否在播/会话引用）。
        // 这里先按三格去重：250ms 采样只动位置、不动这三格，不能让服务每 250ms 重发一次通知。
        ioScope.launch {
            var last: MusicMediaUi? = null
            _state.collect { s ->
                val ui = if (mediaAttached) {
                    mediaSession?.let { MusicMediaUi(it, s.currentEntry?.title, s.isPlaying) }
                } else null
                if (ui != last) {
                    last = ui
                    MusicNotificationBridge.publish(ui)
                }
            }
        }
    }

    /**
     * UI 侧给一次用户侧信号（哪一档）。
     *
     * 人裁 2026-12-22 20:41:15：导入链路的失败/取消要有用户侧信号、载体＝Toast；
     * 12-23T00:29:39：文案分档。内核自己出错（播放失败）走 listener 递增 seq，
     * UI 侧的「选择被取消」这类不在内核里发生，由页面经这里落进同一条 noticeSeq 通路。
     */
    fun publishNotice(notice: MusicNotice) {
        _state.update { it.copy(noticeSeq = it.noticeSeq + 1, notice = notice) }
    }

    /** 下区接 media3 官方槽位要一份 Player 引用；player 惰性建，没建时槽位不渲染（见 MusicPage）。 */
    fun playerOrNull(): Player? = player

    /** 读上次曲目/档位/音量，回到重启前的那一格。 */
    suspend fun warmUp() {
        val mode = store.playMode()
        val volume = store.volume()
        val (entryId, positionMs) = store.currentTrack()
        val entry = entryId?.let { library.entry(it) }
        _state.update { it.copy(mode = mode, volume = volume, currentEntry = entry, positionMs = positionMs) }
    }

    /** 当前可播队列由 UI 按所在档位喂进来：曲库档＝全部条目、盘档＝该盘映射、搜索档＝命中结果。 */
    fun setQueue(entries: List<MusicEntry>) {
        h.post {
            queue = entries
            val currentId = _state.value.currentEntry?.id
            queueIndex = entries.indexOfFirst { it.id == currentId }
        }
    }

    /** 点列表一行即播。 */
    fun play(entry: MusicEntry) {
        h.post {
            if (queue.none { it.id == entry.id }) queue = queue + entry
            queueIndex = queue.indexOfFirst { it.id == entry.id }
            _state.update { it.copy(currentEntry = entry, positionMs = 0) }
            prepareCurrent(startPositionMs = 0L, play = true)
        }
    }

    fun togglePlay() {
        h.post {
            val p = player
            if (p == null) {
                _state.value.currentEntry?.let { prepareCurrent(currentPosition(), play = true) }
                    ?: queue.firstOrNull()?.let { queueIndex = 0; _state.update { s -> s.copy(currentEntry = it) }; prepareCurrent(0L, play = true) }
                return@post
            }
            if (p.isPlaying) {
                p.pause()
                persistPosition()
            } else if (_state.value.currentEntry != null) {
                p.play()
            }
            publish()
        }
    }

    fun pause() {
        h.post {
            player?.pause()
            persistPosition()
            publish()
        }
    }

    fun next() = h.post { advance(forward = true) }

    fun previous() = h.post { advance(forward = false) }

    /** 拖进度条。 */
    fun seekTo(positionMs: Int) {
        h.post {
            player?.seekTo(positionMs.coerceAtLeast(0).toLong())
            _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0)) }
        }
    }

    /** 快退/快进：增量取 media3 SeekBack/SeekForward 的默认口径（人裁 15:25:21「照抄」，数值取样板默认）。 */
    fun seekByDelta(forward: Boolean) {
        h.post {
            val p = player ?: return@post
            val delta = if (forward) SEEK_DELTA_MS else -SEEK_DELTA_MS
            p.seekTo((p.currentPosition + delta).coerceAtLeast(0L))
            publish()
        }
    }

    /** 单个按钮循环切态（人裁 15:25:21）：读当前档、写下一档、落盘持久化。 */
    suspend fun cycleMode(): MusicPlayMode {
        val mode = store.cyclePlayMode()
        _state.update { it.copy(mode = mode) }
        return mode
    }

    suspend fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        store.setVolume(v)
        _state.update { it.copy(volume = v) }
        h.post { player?.setVolume(v) }
    }

    /**
     * 曲目本体被删（曲库档左滑＝删本体，人裁 2026-12-22 20:24:11）时的收尾：
     * 若删的正是当前播放曲目，须停播并清「当前曲目」态，否则下区与最小组件悬空。
     */
    fun onEntryDeleted(entryId: String) {
        h.post {
            queue = queue.filterNot { it.id == entryId }
            if (_state.value.currentEntry?.id != entryId) return@post
            player?.pause()
            player?.clearMediaItems()
            queueIndex = -1
            // 当前曲目被删＝媒体清空：桥退位，1002 通知换回机器自述「桌宠在场」
            mediaAttached = false
            publishMediaUi()
            _state.update {
                it.copy(
                    currentEntry = null,
                    isPlaying = false,
                    positionMs = 0,
                    durationMs = 0,
                    noticeSeq = it.noticeSeq + 1,
                    notice = MusicNotice.PLAY_FAILED,
                )
            }
            ioScope.launch { store.setCurrentTrack(null, 0) }
        }
    }

    /**
     * 后台播放真值表检查。整张表就是提案甲档那张（12-04 三闸，经 18:09:19 改写）：
     *
     * - App 在前台 → 不判——前台照播（人裁 2026-12-22 16:01:26，无悬浮窗权限/无核心设备也一样）；
     * - 后台 ∧ 悬浮窗挂着（桌宠服务在）→ 按 `keepPlayingWhenLocked`：开→继续播、关→不播
     *   （12-04 真值表第二、三格，18:09:19 明说这两格不变）；
     * - 后台 ∧ 悬浮窗没挂着（服务停）→ 按「自动关音乐」总闸：开→结束音乐（16:21:59 那条状态判据
     *   「桌宠在后台 ∧ 没有悬浮窗 ∧ 该功能已开」的落点）；关→不主动结束播放内核
     *   （18:09:19 裁它是总闸 ⇒ 12-04「硬约束不可覆盖」那一格撤销；19:09:39 裁 β——
     *   「不主动结束」不保证系统不回收，本案不为此常驻媒体前台服务）。
     *
     * 检查时机是两个（17:28:40）：App 切到后台那一刻（MainActivity.onStop）、悬浮窗关闭那一刻
     * （服务 onDestroy）。判据问的是状态，不是「哪个按钮被按」。
     * 进程死了属不需要处理（16:21:59）：OS 直接停，这里没有要接的逻辑、也没有要防的孤儿播放。
     */
    fun onBackgroundPlaybackCheck(inForeground: Boolean, overlayActive: Boolean) {
        if (inForeground) return
        val keepPlaying = if (overlayActive) keepPlayingSnapshot else !autoStopSnapshot
        if (keepPlaying) return
        h.post {
            val p = player ?: return@post
            p.pause()
            p.clearMediaItems()
            persistPosition()
            // 总闸停播＝媒体清空：桥退位，1002 通知换回机器自述「桌宠在场」（迁移后唯一常驻通知
            // 不能永久停在 MediaStyle；mediaAttached 在下次起播的 ensurePlayer 恢复）。
            mediaAttached = false
            publishMediaUi()
            _state.update { it.copy(isPlaying = false) }
        }
    }

    /** 释放内核（服务销毁等场合）。播放状态已落盘，回来照原样续。 */
    fun release() {
        h.post {
            persistPosition()
            releasePlayer()
        }
    }

    fun shutdown() {
        h.post {
            persistPosition()
            releasePlayer()
        }
        // app 线程＝主线程（见类注释），没有要 quit 的专用 looper；释放 player 即是全部收尾。
    }

    private fun prepareCurrent(startPositionMs: Long, play: Boolean) {
        val entry = _state.value.currentEntry ?: return
        // M 迁移（12-26）：曲目真正可播 = 起播意图成立 → 登记音乐在场需求（Background：
        // 播放不需要那张脸）。更新语义下重复起播/切曲不重计。
        keepAlive.acquire(PetKeepAlive.MUSIC_CONSUMER, KeepAliveKind.Background, RestartPolicy.NotSticky)
        val path = library.pathOf(entry.id) ?: run {
            // 元数据还在、文件已不在：本体没的播放必然报错，如实给 PLAY_FAILED 那一格。
            _state.update {
                it.copy(
                    currentEntry = null,
                    isPlaying = false,
                    noticeSeq = it.noticeSeq + 1,
                    notice = MusicNotice.PLAY_FAILED,
                )
            }
            return
        }
        val p = ensurePlayer()
        // 起播＝媒体重新挂上桥（与停播/删曲的 mediaAttached=false 成对）：1002 通知换回 MediaStyle
        mediaAttached = true
        publishMediaUi()
        // 元数据带展示名：通知/锁屏那两侧显示的是条目名，不是落盘的 m<uuid>.ext
        p.setMediaItem(
            MediaItem.Builder()
                .setUri(path)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(entry.title)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                        .build()
                )
                .build()
        )
        p.volume = _state.value.volume
        p.prepare()
        if (startPositionMs > 0) p.seekTo(startPositionMs)
        if (play) p.play()
        publish()
        startSampling()
    }

    private fun advance(forward: Boolean) {
        if (queue.isEmpty()) return
        val mode = _state.value.mode
        queueIndex = when {
            mode == MusicPlayMode.SINGLE_LOOP -> queueIndex
            mode == MusicPlayMode.SHUFFLE -> shuffledNext()
            forward -> if (queueIndex + 1 >= queue.size) {
                if (mode == MusicPlayMode.LIST_LOOP) 0 else queue.size - 1
            } else queueIndex + 1
            else -> if (queueIndex - 1 < 0) {
                if (mode == MusicPlayMode.LIST_LOOP) queue.size - 1 else 0
            } else queueIndex - 1
        }
        val entry = queue.getOrNull(queueIndex) ?: return
        _state.update { it.copy(currentEntry = entry, positionMs = 0) }
        prepareCurrent(0L, play = true)
    }

    private fun shuffledNext(): Int {
        if (queue.size <= 1) return 0
        val candidate = Random.nextInt(queue.size)
        return if (candidate == queueIndex) (candidate + 1) % queue.size else candidate
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val p = ExoPlayer.Builder(appContext)
            // 焦点全交给 media3 自带的 AudioFocusManager：抄来的形制，App 侧不自写 AudioFocusRequest。
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        p.addListener(listener)
        player = p
        attachMediaSession(p)
        return p
    }

    /**
     * `MediaSession` 只包 player、不另起服务（12-04T09:15:33「并入现有前台服务」；β 裁不常驻媒体 FGS）。
     * 会话引用经 [MusicNotificationBridge] 交给 `keepalive.KeepAliveService`，由它挂在 1002 通知上。
     * 会话必须与 player 同线程建（同一条 app-thread 契约）。
     */
    private fun attachMediaSession(p: ExoPlayer) {
        mediaSession?.let { return }
        mediaSession = MediaSession.Builder(appContext, p)
            // 点通知/锁屏卡片回主界面（singleTask，不新开一份）
            .setSessionActivity(
                PendingIntent.getActivity(
                    appContext, 0, Intent(appContext, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()
        publishMediaUi()
    }

    private fun publishMediaUi() {
        val s = _state.value
        val ui = if (mediaAttached) {
            mediaSession?.let { MusicMediaUi(it, s.currentEntry?.title, s.isPlaying) }
        } else null
        MusicNotificationBridge.publish(ui)
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            h.post {
                if (playbackState == Player.STATE_ENDED) {
                    onTrackEnded()
                }
                publish()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            h.post {
                _state.update { it.copy(isPlaying = isPlaying) }
                if (isPlaying) startSampling()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            h.post {
                _state.update {
                    it.copy(
                        isPlaying = false,
                        noticeSeq = it.noticeSeq + 1,
                        notice = MusicNotice.PLAY_FAILED,
                    )
                }
            }
        }
    }

    private fun onTrackEnded() {
        val mode = _state.value.mode
        if (mode == MusicPlayMode.SINGLE_LOOP) {
            // 单曲循环：当前曲从头重播。不能用 advance()——那个档里 queueIndex 原样不动，
            // advance 取 queue[queueIndex] 恰好也是同一首，但它走的是「换曲」那条 prepare，
            // 语义上绕了一圈；这里直接对当前条目从头 prepare，更贴字面。
            prepareCurrent(0L, play = true)
        } else if (mode == MusicPlayMode.LIST_LOOP || mode == MusicPlayMode.SHUFFLE) {
            advance(forward = true)
        } else {
            _state.update { it.copy(isPlaying = false, positionMs = _state.value.durationMs) }
            persistPosition()
        }
    }

    private fun releasePlayer() {
        val p = player ?: return
        mediaSession?.release()
        mediaSession = null
        mediaAttached = false
        MusicNotificationBridge.publish(null)
        // M 迁移（12-26）：内核真正释放（player 死、媒体桥清空）才撤在场需求——
        // 「pause 但内核还持 player」不算释放，需求随内核本体走（成对：prepareCurrent ↔ 这里）。
        keepAlive.release(PetKeepAlive.MUSIC_CONSUMER)
        p.removeListener(listener)
        p.release()
        player = null
        sampling = false
    }

    private fun currentPosition(): Long = player?.currentPosition ?: _state.value.positionMs.toLong()

    private fun publish() {
        val p = player ?: return
        _state.update {
            it.copy(
                isPlaying = p.isPlaying,
                positionMs = p.currentPosition.toInt(),
                durationMs = maxOf(p.duration, 0L).toInt(),
            )
        }
    }

    private fun startSampling() {
        if (sampling) return
        sampling = true
        h.postDelayed(
            object : Runnable {
                override fun run() {
                    val p = player
                    if (p == null || !p.isPlaying) {
                        sampling = false
                        return
                    }
                    publish()
                    h.postDelayed(this, SAMPLE_MS)
                }
            },
            SAMPLE_MS,
        )
    }

    private fun persistPosition() {
        val entry = _state.value.currentEntry ?: return
        val position = currentPosition().toInt()
        ioScope.launch { store.setCurrentTrack(entry.id, position) }
    }

    private companion object {
        const val SAMPLE_MS = 250L
        const val SEEK_DELTA_MS = 5_000L
    }
}
