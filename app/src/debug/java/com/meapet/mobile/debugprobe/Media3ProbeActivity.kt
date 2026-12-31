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

package com.meapet.mobile.debugprobe

import android.app.Activity
import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import com.meapet.mobile.app.MeaPetApplication
import com.meapet.mobile.chat.ChatMessage
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * music-player 正证探针（2026-12-22，pool 项 `music-player` §2 正证）。
 *
 * 只在 **debug 变体** 存在：源码在 `src/debug/`、依赖是 `debugImplementation`、
 * manifest 条目在 `src/debug/AndroidManifest.xml` ⇒ release 包不含本 Activity、不含 media3。
 *
 * 它证明的是提案 §2 正证那两句的字面对象：
 *   ① Media3 能在本机把这五种格式**真的播出去**（position 实际推进，不是只 prepare 成功）；
 *   ② 播放期间聊天请求与 TTS 发声照跑（无回归）。
 *
 * 读数**落文件、不靠 logcat**（仓内既有教训：「logcat 里没有某行」不等于「事件没发生」）。
 * 读法：`adb shell run-as com.meapet.mobile cat files/probe-reports/<probeId>.txt`。
 *
 * 线程契约（2026-12-22 实测逼出）：ExoPlayer 要求在创建它的那条 app 线程上访问，
 * 普通后台线程直接 build 会抛 `IllegalStateException: Player is accessed on the wrong thread`。
 * ⇒ 探针用专用 HandlerThread，player 的建、备、采样、释放全在那条线程上；
 * 采样用 `postDelayed` 而非阻塞 sleep——阻塞会让 listener 回调永远排不到、`STATE_READY` 永不落。
 * TTS 走主线程 post，聊天走 applicationScope 协程，都不占用 player 线程。
 *
 * 它**不**证明的（如实登记，别当已覆盖）：前台服务 `mediaPlayback` 类型合并（乙档 1）、
 * 锁屏 MediaSession、后台被系统回收多久（β 档）、混音听感与 Live2D 掉帧的主观观感
 * （渲染读数另由主机侧 `dumpsys gfxinfo` 采，见状态根 evidence 的采集命令）。
 */
class Media3ProbeActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val probeId = intent.getStringExtra(EXTRA_PROBE_ID) ?: "probe"
        val concurrency = intent.getStringExtra(EXTRA_CONCURRENCY) ?: "none"
        val perFileMs = intent.getLongExtra(EXTRA_PER_FILE_MS, 4_000L)
        val skipPlay = intent.getBooleanExtra(EXTRA_SKIP_PLAY, false)
        val chatRepeats = intent.getIntExtra(EXTRA_CHAT_REPEATS, 1)
        ProbeSession(applicationContext, probeId, concurrency, perFileMs, skipPlay, chatRepeats).start()
        // translucent + noHistory：探针不挡主界面，主界面继续渲染（渲染读数的采集前提）。
        finish()
    }

    companion object {
        const val EXTRA_PROBE_ID = "probe_id"
        const val EXTRA_CONCURRENCY = "concurrency"
        const val EXTRA_PER_FILE_MS = "per_file_ms"
        const val EXTRA_SKIP_PLAY = "skip_play"
        const val EXTRA_CHAT_REPEATS = "chat_repeats"
        const val AUDIO_DIR = "probe-audio"
        const val REPORT_DIR = "probe-reports"
        const val SAMPLE_MS = 250L
        const val READY_TIMEOUT_MS = 8_000L
        const val TTS_WAIT_MS = 15_000L
        const val CHAT_WAIT_MS = 45_000L
        const val PROBE_CHAT_TEXT = "（探针）并发验证：收到请只回复 OK"
        const val PROBE_TTS_TEXT = "探针并发朗读"
        val FORMATS = setOf("ogg", "mp3", "m4a", "flac", "wav")

        fun reportFile(ctx: Context, probeId: String): File {
            val dir = File(ctx.filesDir, REPORT_DIR)
            dir.mkdirs()
            return File(dir, "$probeId.txt")
        }
    }
}

/** 一次探针会话。player 的全部访问都在 [appThread] 上（media3 的 app-thread 契约）。 */
private class ProbeSession(
    private val ctx: Context,
    private val probeId: String,
    private val concurrency: String,
    private val perFileMs: Long,
    private val skipPlay: Boolean,
    private val chatRepeats: Int,
) {
    private val log = Reporter(Media3ProbeActivity.reportFile(ctx, probeId))
    private val appThread = HandlerThread("media3-probe-app")
    private val h: Handler
    private val main = Handler(Looper.getMainLooper())
    private val container = (ctx.applicationContext as MeaPetApplication).container

    private var files = listOf<File>()
    private var index = 0
    private var player: ExoPlayer? = null

    // 单文件态
    private var readyAtMs = -1L
    private var startedAtMs = 0L
    private var errText: String? = null
    private var tracksText = "<none>"
    private var positions = mutableListOf<Long>()
    private var deadlineMs = 0L

    // 并发计数
    private var ttsStarted = false
    private var ttsPlayingSamples = 0
    private var bothPlayingSamples = 0
    private var musicPlayingSamples = 0
    private var chatStarted = false
    private var chatDoneCount = 0
    private var chatFailCount = 0
    private var chatElapsed = mutableListOf<Long>()
    private var chatRecalled = 0
    private var waitDeadlineMs = 0L

    init {
        appThread.start()
        h = Handler(appThread.looper)
    }

    fun start() {
        log.line("probeId=$probeId concurrency=$concurrency perFileMs=$perFileMs")
        log.line("sdk=${android.os.Build.VERSION.SDK_INT} model=${android.os.Build.MODEL}")
        // TTS 那一格的前置条件读数：没导入模型 / 会话静音 ⇒ 「同时出声」这一格不成立，
        // 但那是置灰来源（没模型），不是播放把 TTS 顶掉的证据。分开记，别混。
        log.line("tts state=${container.ttsModelManager.state.value} sessionMuted=${container.ttsManager.sessionMuted.value}")
        h.post {
            val dir = File(ctx.filesDir, Media3ProbeActivity.AUDIO_DIR)
            files = dir.listFiles { f -> f.isFile && Media3ProbeActivity.FORMATS.contains(f.extension.lowercase()) }
                ?.sortedBy { it.name } ?: emptyList()
            log.line("audioDir=${dir.absolutePath} count=${files.size}")
            if (files.isEmpty()) {
                log.line("FAIL=no-audio-files 先把音频放进 ${Media3ProbeActivity.AUDIO_DIR}")
                appThread.quitSafely()
                return@post
            }
            dumpFrameworkDecoders()
            for (f in files) {
                log.line("sniff file=${f.name} size=${f.length()} extractor=${sniff(f) ?: "<none matched>"}")
            }
            if (skipPlay) {
                // 对照档：完全不建 player，只跑聊天——给「播放中的聊天耗时」一条基线
                log.line("play skipped (chat baseline only) chatRepeats=$chatRepeats")
                startChat()
                beginTailWait()
                return@post
            }
            nextFile()
        }
    }

    // ── 逐个文件 ──

    private fun nextFile() {
        if (index >= files.size) {
            beginTailWait()
            return
        }
        val f = files[index]
        log.line("--- file=${f.name} ext=${f.extension} ---")
        readyAtMs = -1L
        errText = null
        tracksText = "<none>"
        positions = mutableListOf()
        startedAtMs = System.currentTimeMillis()
        deadlineMs = startedAtMs + perFileMs
        val p = try {
            ExoPlayer.Builder(ctx)
                .setRenderersFactory(DefaultRenderersFactory(ctx))
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    /* handleAudioFocus= */ true,
                )
                .build()
        } catch (e: Exception) {
            log.line("BUILD-FAIL ${e.javaClass.simpleName}: ${e.message}")
            index++
            h.post(::nextFile)
            return
        }
        player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && readyAtMs < 0) {
                    readyAtMs = System.currentTimeMillis() - startedAtMs
                    startConcurrencyOnce()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                errText = "${error.errorCodeName}: ${error.message}"
            }

            override fun onTracksChanged(tracks: Tracks) {
                tracksText = tracks.groups.joinToString(";") { g: Tracks.Group ->
                    val ft: Format? = if (g.length > 0) g.getTrackFormat(0) else null
                    "${g.type}:${ft?.sampleMimeType ?: "-"}:${ft?.label ?: "-"}:" +
                        (if (g.isSupported()) "supported" else "unsupported")
                }.ifEmpty { "<empty>" }
            }
        })
        p.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
        p.prepare()
        p.playWhenReady = true
        h.postDelayed(::poll, Media3ProbeActivity.SAMPLE_MS)
    }

    /** 采样必须在 app 线程上、且每次返回 looper——否则回调不投递、READY 永不落。 */
    private fun poll() {
        val p = player ?: return
        val f = files.getOrElse(index) { files.last() }
        val state = p.playbackState
        positions.add(p.currentPosition)
        val playing = state == Player.STATE_READY && p.isPlaying
        if (playing) musicPlayingSamples++
        val ttsPlaying = container.ttsManager.isPlaying.value
        if (ttsPlaying) ttsPlayingSamples++
        if (playing && ttsPlaying) bothPlayingSamples++
        val timedOut = System.currentTimeMillis() > deadlineMs
        val ended = state == Player.STATE_ENDED
        val notReadyInTime = readyAtMs < 0 && System.currentTimeMillis() - startedAtMs > Media3ProbeActivity.READY_TIMEOUT_MS
        if (!ended && !timedOut && !notReadyInTime) {
            h.postDelayed(::poll, Media3ProbeActivity.SAMPLE_MS)
            return
        }
        if (notReadyInTime && errText == null) errText = "no-STATE_READY-within-${Media3ProbeActivity.READY_TIMEOUT_MS}ms"
        val maxPos: Long = positions.maxOrNull() ?: 0L
        val advanced: Long = positions.firstOrNull { it > 0 }?.let { first -> maxPos - first } ?: -1L
        log.line(
            "play file=${f.name} ready=${if (readyAtMs >= 0) "yes@${readyAtMs}ms" else "NO"} " +
                "duration=${p.duration} maxPosition=${maxPos}ms advanced=${advanced}ms " +
                "state=${state} error=${errText ?: "none"} tracks=$tracksText",
        )
        runCatching {
            p.stop()
            p.release()
        }
        player = null
        index++
        h.postDelayed(::nextFile, 300L)
    }

    // ── 并发：TTS 走主线程、聊天走协程 ──

    private fun startConcurrencyOnce() {
        if (!ttsStarted && concurrency.contains("tts")) {
            ttsStarted = true
            main.post { runCatching { container.ttsManager.speakPreview(Media3ProbeActivity.PROBE_TTS_TEXT) } }
        }
        if (!chatStarted && concurrency.contains("chat")) startChat()
    }

    /** 发 [chatRepeats] 轮探针消息，逐轮落耗时；全部 recall，不留痕。 */
    private fun startChat() {
        if (chatStarted) return
        chatStarted = true
        container.applicationScope.launch(Dispatchers.IO) {
            repeat(chatRepeats) { i ->
                val t0 = System.currentTimeMillis()
                // sendMessage 自己返回 Result；外层 try 只兜它可能抛的异常 ⇒ 读数单层
                val r: Result<Pair<ChatMessage, ChatMessage>> = try {
                    container.chatService.sendMessage(Media3ProbeActivity.PROBE_CHAT_TEXT)
                } catch (e: Exception) {
                    Result.failure(e)
                }
                val pair = r.getOrNull()
                chatElapsed.add(System.currentTimeMillis() - t0)
                if (pair != null) chatDoneCount++ else chatFailCount++
                val ids: Set<String> = pair?.let { setOf(it.first.id, it.second.id) } ?: emptySet()
                chatRecalled += if (ids.isEmpty()) 0 else runCatching { container.chatService.recall(ids) }.getOrDefault(0)
                log.line("chat round=${i + 1} result=${if (pair != null) "success" else "failure:${r.exceptionOrNull()?.javaClass?.simpleName}"}")
            }
        }
    }

    /** 收尾：等 TTS 停、等聊天轮数跑完，再落并发读数。 */
    private fun beginTailWait() {
        waitDeadlineMs = System.currentTimeMillis() + Media3ProbeActivity.CHAT_WAIT_MS * chatRepeats
        h.postDelayed(::tailPoll, Media3ProbeActivity.SAMPLE_MS)
    }

    private fun tailPoll() {
        val ttsDone = !container.ttsManager.isPlaying.value
        val chatDone = chatStarted && (chatDoneCount + chatFailCount) >= chatRepeats
        if ((!ttsDone || !chatDone) && System.currentTimeMillis() < waitDeadlineMs) {
            h.postDelayed(::tailPoll, Media3ProbeActivity.SAMPLE_MS)
            return
        }
        log.line("concurrency ttsStarted=$ttsStarted ttsPlayingSamples=$ttsPlayingSamples " +
            "bothPlayingSamples=$bothPlayingSamples musicPlayingSamples=$musicPlayingSamples")
        log.line("chat rounds=$chatRepeats success=$chatDoneCount failure=$chatFailCount " +
            "recalledMessages=$chatRecalled elapsedMs=${chatElapsed.joinToString(",")}")
        log.line("DONE")
        appThread.quitSafely()
    }

    // ── 与 player 无关的两格读数 ──

    /** 框架解码器清单：逐条列「解码器名 → 它支持的 audio MIME」，不猜 MIME 别名。 */
    private fun dumpFrameworkDecoders() {
        @Suppress("DEPRECATION")
        val infos = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        } catch (e: Exception) {
            log.line("mediaCodecList query-failed ${e.javaClass.simpleName}: ${e.message}")
            return
        }
        for (info in infos) {
            if (info.isEncoder) continue
            val audioTypes = info.supportedTypes.filter { it.startsWith("audio/") }
            if (audioTypes.isEmpty()) continue
            log.line("frameworkDecoder ${info.name} types=${audioTypes.joinToString(",")}")
        }
    }

    /**
     * media3 提取器嗅探：谁认得出这份文件。每个 extractor 各开一路输入。
     * `PeekableInputStream` 在 media3 1.11.2 已不存在（对已解析产物 javap 实测），
     * 改用 `FileDataSource` + `DataSpec` + `DefaultExtractorInput`。
     */
    private fun sniff(file: File): String? {
        val uri = Uri.fromFile(file)
        for (extractor: Extractor in DefaultExtractorsFactory().createExtractors()) {
            val ds = FileDataSource()
            try {
                val length = ds.open(DataSpec(uri))
                if (extractor.sniff(DefaultExtractorInput(ds, 0, length))) return extractor.javaClass.simpleName
            } catch (_: Exception) {
                // 该提取器读这份文件失败：继续问下一个
            } finally {
                runCatching { ds.close() }
            }
        }
        return null
    }
}

/** 逐行落盘：中途崩了也要保住已有读数。 */
private class Reporter(private val file: File) {
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
    fun line(text: String) {
        runCatching { file.appendText("${fmt.format(Date())} $text\n") }
    }
}
