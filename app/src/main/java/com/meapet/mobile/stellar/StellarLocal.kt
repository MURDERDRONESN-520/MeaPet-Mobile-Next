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

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.Observer
import com.meapet.mobile.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.TimeoutCancellationException
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import roro.stellar.manager.adb.AdbClient
import roro.stellar.manager.adb.AdbKey
import roro.stellar.manager.adb.AdbMdns
import roro.stellar.manager.adb.AdbPairingClient
import roro.stellar.manager.adb.PreferenceAdbKeyStore
import roro.stellar.manager.compat.LocalNetwork

/**
 * Stellar 内嵌通道（用户指令 2027-01：整个框架集成进应用，不依赖外部管理器 App）。
 *
 * 底座是原样 vendor 的 Stellar「无线调试框架」（app/src/main/java/roro/stellar/manager/，
 * 见其 README）：本对象在其上做出租会话管理——配对（TLS+SPAKE2，libadb.so）、
 * 连接探测（RSA key 认证 + `id` 验证）、命令执行（退出码标记包裹）、常驻流
 * （getevent -l 逐行）。协议细节全在 vendor 层，这里只管编排与持久化。
 *
 * ## 与旧版（JitPack Stellar-API + 外部管理器）的关系
 * 旧路要用户另装 Stellar 管理器 App 激活服务、应用经 binder 用它的 newProcess；
 * 本路应用自己持有 ADB 会话：配对一次（密钥存本应用 SharedPreferences + AndroidKeyStore），
 * 之后按需连 127.0.0.1/局域网 IP 的无线调试端口直接跑 shell（uid=2000）。
 * 无线调试端口在开关切换/重启后会变——mDNS（_adb-tls-connect._tcp）自动重找。
 *
 * ## 口径
 * - 所有阻塞 socket 调用都在 Dispatchers.IO；超时靠 invokeOnCompletion{close()}
 *   松开阻塞读（与 ShizukuShell 同一套教训）。
 * - [exec] 语义对齐 ShizukuShell.exec：返回 trim 后 stdout；非零退出/超时/连不上抛
 *   IOException（命令本身失败 = [CommandFailedException]，上层据此不做端点重试/通道回退）。
 * - [streamTouch] 语义对齐 ShizukuTouchStream.stream：false=没开起来；true=读到流结束。
 */
object StellarLocal {

    private const val TAG = "StellarLocal"
    private const val PREFS_NAME = "stellar_local"
    private const val KEY_PAIRED = "paired"
    private const val KEY_HOST = "host"
    private const val KEY_PORT = "adb_port"

    /** 退出码标记：命令包成 `cmd 2>&1; echo "MARKER:$?"`，输出里找标记解析退出码。 */
    private const val EXIT_MARKER = "__MEAPET_ADB_EXIT__"

    private const val CMD_TIMEOUT_MS = 10_000L
    private const val ATTEMPT_TIMEOUT_MS = 12_000L
    private const val MDNS_TIMEOUT_MS = 8_000L
    /** 起流路径的 mDNS 等待上限：悬浮窗服务启动时无线调试可能关着，不能让它等 8 秒。 */
    private const val MDNS_TIMEOUT_STREAM_MS = 3_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    enum class State { NOT_PAIRED, NOT_CONNECTED, CONNECTED, ROOT_READY }

    /** 命令本身失败（连上了、非零退出）——与其他 IOException（连不上）区分，避免无谓重试/回退。 */
    class CommandFailedException(message: String) : IOException(message)

    @Volatile private var connectedHost: String? = null
    @Volatile private var lastDetail: String? = null
    @Volatile private var streamClient: AdbClient? = null

    @Volatile private var keyCache: AdbKey? = null

    /** 接收器触发的配对用应用级作用域（进程被广播唤醒后也能跑完）。 */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ── 持久化与状态 ────────────────────────────────────────────────

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** AdbKey 初始化重（AndroidKeyStore + RSA-2048），进程内缓存一份。 */
    @Synchronized
    private fun adbKey(context: Context): AdbKey =
        keyCache ?: AdbKey(PreferenceAdbKeyStore(prefs(context)), "meapet").also { keyCache = it }

    fun isPaired(context: Context): Boolean = prefs(context).getBoolean(KEY_PAIRED, false)

    fun savedHost(context: Context): String? = prefs(context).getString(KEY_HOST, null)

    fun savedPort(context: Context): Int = prefs(context).getInt(KEY_PORT, 0)

    fun state(context: Context): State = when {
        connectedHost != null -> State.CONNECTED
        isRootActivated(context) -> State.ROOT_READY
        isPaired(context) -> State.NOT_CONNECTED
        else -> State.NOT_PAIRED
    }

    /** 最近一次连接/自检的输出（`id` 行；UI 显示用）。 */
    fun detail(): String? = lastDetail

    /** 断开 = 丢弃本进程的会话状态（配对保留）。无线调试关着时 UI 用。 */
    fun disconnect(context: Context) {
        connectedHost = null
        lastDetail = null
        runCatching { streamClient?.close() }
        streamClient = null
    }

    // ── Root 通道（用户指令 2027-01：增加 root 激活，跟原版一样有 Root 这条路） ──

    private const val KEY_ROOT = "root_activated"

    fun isRootActivated(context: Context): Boolean = prefs(context).getBoolean(KEY_ROOT, false)

    fun deactivateRoot(context: Context) {
        prefs(context).edit { remove(KEY_ROOT) }
    }

    /**
     * su 二进制定位：PATH 优先（与原版 EnvironmentUtils.isRooted 同口径），再补常见目录。
     * 只看存在性不够——canExecute 才真能跑。
     */
    private fun findSu(): String? {
        val candidates = buildList {
            System.getenv("PATH")?.split(File.pathSeparatorChar)
                ?.filter { it.isNotEmpty() }
                ?.forEach { add("$it/su") }
            for (dir in listOf(
                "/system/bin", "/system/xbin", "/sbin", "/su/bin",
                "/vendor/bin", "/vendor/xbin", "/odm/bin", "/debug_ramdisk",
            )) add("$dir/su")
        }
        return candidates.firstOrNull { path ->
            runCatching { File(path).let { it.exists() && it.canExecute() } }.getOrDefault(false)
        }
    }

    /**
     * Root 激活：跑 `su -c id`，输出带 uid=0 才算成（期间系统 su 授权弹窗会弹，
     * 用户拒绝/超时都算失败）。成功后置旗标——exec/stream 在 ADB 不可达时走 su。
     */
    suspend fun activateRoot(context: Context): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val su = findSu() ?: throw IOException("未找到 su——设备可能没有 Root")
                val proc = ProcessBuilder(su, "-c", "id").redirectErrorStream(true).start()
                currentCoroutineContext().job.invokeOnCompletion { runCatching { proc.destroy() } }
                val out = withTimeout(ATTEMPT_TIMEOUT_MS) {
                    val text = proc.inputStream.bufferedReader().readText()
                    val code = proc.waitFor()
                    if (code != 0) throw IOException("su 退出码 $code（可能未授权）")
                    text
                }.trim()
                if (!out.contains("uid=0")) {
                    throw IOException("su 输出没有 uid=0：${out.take(120)}")
                }
                prefs(context).edit { putBoolean(KEY_ROOT, true) }
                lastDetail = out
                Log.i(TAG, "Root 激活成功")
                out
            }
        }

    /** su 通道跑命令：`su -c "<buildCommand 产物>"`，退出码标记解析与 ADB 路同款。 */
    private suspend fun suExec(command: String): String {
        val su = findSu() ?: throw IOException("未找到 su")
        return withContext(Dispatchers.IO) {
            val proc = ProcessBuilder(su, "-c", command).redirectErrorStream(true).start()
            currentCoroutineContext().job.invokeOnCompletion { runCatching { proc.destroy() } }
            try {
                withTimeout(CMD_TIMEOUT_MS) {
                    val raw = proc.inputStream.bufferedReader().readText()
                    val suCode = proc.waitFor()
                    val idx = raw.lastIndexOf(EXIT_MARKER)
                    if (idx < 0) {
                        if (suCode != 0) {
                            throw IOException("su 通道失败（退出码 $suCode，可能未授权）：${raw.take(100)}")
                        }
                        throw IOException("输出里没有退出标记（su 通道异常）")
                    }
                    val exit = raw.substring(idx + EXIT_MARKER.length).trim()
                        .takeWhile { it.isDigit() }.toIntOrNull()
                        ?: throw IOException("退出标记解析失败")
                    val stdout = raw.substring(0, idx).trim()
                    if (exit != 0) throw CommandFailedException("命令退出码 $exit")
                    stdout
                }
            } finally {
                runCatching { proc.destroy() }
            }
        }
    }

    /** su 通道常驻流（getevent -l）：语义对齐 streamTouch 的 ADB 路。 */
    private suspend fun suStream(onLine: suspend (String) -> Unit): Boolean {
        val su = findSu() ?: return false
        return withContext(Dispatchers.IO) {
            val proc = try {
                ProcessBuilder(su, "-c", "getevent -l").start()
            } catch (e: Exception) {
                Log.w(TAG, "su getevent 启动失败: ${e.javaClass.simpleName}: ${e.message}")
                return@withContext false
            }
            val job = currentCoroutineContext().job
            job.invokeOnCompletion { runCatching { proc.destroy() } }
            try {
                proc.inputStream.bufferedReader().use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        if (job.isActive == false) break
                        onLine(line)
                        line = reader.readLine()
                    }
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "su getevent 流中断: ${e.javaClass.simpleName}: ${e.message}")
                true
            } finally {
                runCatching { proc.destroy() }
            }
        }
    }

    // ── 主机候选 ────────────────────────────────────────────────────

    /**
     * ADB 端点主机候选：回环优先，再各 site-local IPv4。
     * 无线调试端口绑回环还是绑局域网 IP 随 ROM/版本而异，逐个试最稳。
     */
    private fun hostCandidates(): List<String> = buildList {
        add("127.0.0.1")
        runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress && !it.isLoopbackAddress }
                .mapNotNull { it.hostAddress }
                .forEach { if (it !in this) add(it) }
        }
    }

    // ── 配对 ────────────────────────────────────────────────────────

    /**
     * 与无线调试配对（一次性）：TLS + SPAKE2（libadb.so），配对码来自系统
     * 「使用配对码配对设备」弹窗。端口 = 配对端口（与连接端口不同！）。
     * 成功后保存 paired/host；连接端口留给 [probe]/[execOn] 经 mDNS 或手输发现。
     */
    suspend fun pair(context: Context, host: String, pairPort: Int, code: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching { doPair(context, host.trim(), pairPort, code.trim()) }
        }

    private fun doPair(context: Context, host: String, pairPort: Int, code: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            throw IOException("无线调试配对需要 Android 11 及以上")
        }
        if (code.isEmpty()) throw IOException("配对码不能为空")
        if (pairPort <= 0) throw IOException("配对端口无效")
        // 配对端口可能只绑局域网 IP（部分 ROM）——用户给的 host 先试，再轮候选。
        val hosts = buildList {
            if (host.isNotEmpty()) add(host)
            hostCandidates().forEach { if (it !in this) add(it) }
        }
        var lastError: Exception? = null
        for (h in hosts) {
            try {
                AdbPairingClient(h, pairPort, code, adbKey(context)).use { client ->
                    check(client.start()) { "配对失败：无线调试侧没有完成握手" }
                }
                prefs(context).edit {
                    putBoolean(KEY_PAIRED, true)
                    putString(KEY_HOST, h)
                }
                Log.i(TAG, "配对成功：host=$h port=$pairPort")
                return
            } catch (e: Exception) {
                Log.w(TAG, "配对尝试失败 host=$h: ${e.javaClass.simpleName}: ${e.message}")
                lastError = e
            }
        }
        throw lastError ?: IOException("配对失败")
    }

    /** mDNS 找配对端口（系统「使用配对码配对设备」弹窗打开期间才广播 _adb-tls-pairing）。 */
    suspend fun discoverPairingPort(context: Context): Int? =
        discoverPort(context, AdbMdns.TLS_PAIRING, MDNS_TIMEOUT_MS)

    // ── 通知向导（跟原版一样：mDNS 找配对端口 → 通知中心 RemoteInput 输配对码 → 配对） ──

    const val ACTION_PAIR_REPLY = "com.meapet.mobile.stellar.action.PAIR_REPLY"
    const val KEY_PAIR_CODE = "pair_code"
    const val KEY_PAIR_PORT = "pair_port"

    private const val CHANNEL_PAIRING = "stellar_pairing"
    private const val WIZARD_NOTIF_ID = 0x57E1140
    private const val RESULT_NOTIF_ID = 0x57E1141

    /** 向导的 mDNS 发现窗口：用户要去系统配对界面操作，比常规 8 秒宽裕。 */
    private const val WIZARD_DISCOVER_TIMEOUT_MS = 30_000L

    sealed interface WizardOutcome {
        /** 通知已发出，等用户在通知中心输入配对码。 */
        data class WaitingForCode(val port: Int) : WizardOutcome

        /** 没搜到配对服务（系统配对界面没开 / mDNS 不可用）——UI 提示走手动配对。 */
        object NoPairingService : WizardOutcome
    }

    private fun notificationManager(context: Context): android.app.NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager

    fun ensurePairingChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = notificationManager(context)
        if (nm.getNotificationChannel(CHANNEL_PAIRING) != null) return
        nm.createNotificationChannel(
            android.app.NotificationChannel(
                CHANNEL_PAIRING,
                context.getString(R.string.settings_stellar_pair_notif_title),
                android.app.NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                setShowBadge(false)
            }
        )
    }

    /**
     * 启动向导：mDNS 找配对端口（系统「使用配对码配对设备」界面须开着）→ 发
     * 「输入配对码」通知（RemoteInput，提交走 [StellarPairReceiver]）。
     * 调用方负责先检查通知权限（API 33+，没权限通知发不出/用户看不见）。
     */
    suspend fun startPairWizard(context: Context): WizardOutcome {
        ensurePairingChannel(context)
        // 向导的发现窗口比常规宽裕（用户要去系统配对界面操作），直接走带超时的 discoverPort。
        val port = discoverPort(context, AdbMdns.TLS_PAIRING, WIZARD_DISCOVER_TIMEOUT_MS)
            ?: return WizardOutcome.NoPairingService
        postCodeInputNotification(context, port)
        return WizardOutcome.WaitingForCode(port)
    }

    private fun postCodeInputNotification(context: Context, port: Int) {
        val remoteInput = android.app.RemoteInput.Builder(KEY_PAIR_CODE)
            .setLabel(context.getString(R.string.settings_stellar_pair_notif_action))
            .build()
        // RemoteInput 要求 MUTABLE 的 PendingIntent（S+ 强制）；端口直接进 intent extra，
        // 不靠 prefs 中转（避免竞态）。requestCode 用端口号，天然区分多次向导。
        val pendingIntent = PendingIntent.getBroadcast(
            context, port,
            Intent(context, StellarPairReceiver::class.java)
                .setAction(ACTION_PAIR_REPLY)
                .putExtra(KEY_PAIR_PORT, port),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val action = Notification.Action.Builder(
            null,
            context.getString(R.string.settings_stellar_pair_notif_action),
            pendingIntent,
        ).addRemoteInput(remoteInput).build()
        val notification = Notification.Builder(context, CHANNEL_PAIRING)
            .setSmallIcon(R.drawable.ic_settings_stellar)
            .setContentTitle(context.getString(R.string.settings_stellar_pair_notif_title))
            .setContentText(context.getString(R.string.settings_stellar_pair_notif_text))
            .addAction(action)
            .setAutoCancel(true)
            .build()
        notificationManager(context).notify(WIZARD_NOTIF_ID, notification)
    }

    /**
     * [StellarPairReceiver] 的入口：用向导已发现的端口配对，然后发结果通知。
     * 跑在应用级 scope——UI 不在场、甚至进程被广播唤醒后也能跑完。
     */
    fun completeWizardPairing(context: Context, port: Int, code: String) {
        appScope.launch {
            val result = pair(context, "", port, code)
            val nm = notificationManager(context)
            nm.cancel(WIZARD_NOTIF_ID)
            val text = if (result.isSuccess) {
                context.getString(R.string.settings_stellar_pair_result_ok)
            } else {
                context.getString(
                    R.string.settings_stellar_pair_result_fail_fmt,
                    result.exceptionOrNull()?.message ?: "?",
                )
            }
            nm.notify(
                RESULT_NOTIF_ID,
                Notification.Builder(context, CHANNEL_PAIRING)
                    .setSmallIcon(R.drawable.ic_settings_stellar)
                    .setContentTitle(context.getString(R.string.settings_stellar_pair_notif_title))
                    .setContentText(text)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    // ── 连接探测 ────────────────────────────────────────────────────

    data class ProbeResult(val ok: Boolean, val detail: String)

    /**
     * 连接探测：RSA key 认证 + 跑一条 `id` 验证 shell 真的能用。
     * 端点顺序：已存 (host, port) → mDNS 重发现 → 各候选 host。成功即持久化端口。
     */
    suspend fun probe(context: Context): ProbeResult = withContext(Dispatchers.IO) {
        if (!isPaired(context)) return@withContext ProbeResult(false, "尚未配对")
        val key = adbKey(context)
        val savedPort = savedPort(context)

        if (savedPort > 0) {
            for (h in hostCandidates()) {
                currentCoroutineContext().ensureActive()
                val detail = runCatching { connectAndId(h, savedPort, key) }.getOrNull()
                if (detail != null) return@withContext onConnected(context, h, savedPort, detail)
            }
        }
        val mdnsPort = discoverPort(context, AdbMdns.TLS_CONNECT, MDNS_TIMEOUT_MS)
        if (mdnsPort != null && mdnsPort != savedPort) {
            for (h in hostCandidates()) {
                currentCoroutineContext().ensureActive()
                val detail = runCatching { connectAndId(h, mdnsPort, key) }.getOrNull()
                if (detail != null) return@withContext onConnected(context, h, mdnsPort, detail)
            }
        }
        connectedHost = null
        ProbeResult(false, "连不上：无线调试开着吗？端口变过就再点一次连接（会自动重找）")
    }

    private fun onConnected(context: Context, host: String, port: Int, detail: String): ProbeResult {
        connectedHost = host
        lastDetail = detail
        prefs(context).edit { putString(KEY_HOST, host); putInt(KEY_PORT, port) }
        Log.i(TAG, "连接成功：$host:$port")
        return ProbeResult(true, detail)
    }

    /** 连上并跑 `id`（suspend；超时靠 close 松开阻塞读）。任何一步失败抛异常。 */
    private suspend fun connectAndId(host: String, port: Int, key: AdbKey): String = coroutineScope {
        val client = AdbClient(host, port, key)
        currentCoroutineContext().job.invokeOnCompletion { runCatching { client.close() } }
        withTimeout(ATTEMPT_TIMEOUT_MS) {
            client.connect()
            val sb = StringBuilder()
            client.shellCommand("id") { sb.append(String(it, Charsets.UTF_8)) }
            val out = sb.toString().trim()
            if (out.isEmpty()) throw IOException("认证通过但 id 无输出")
            out
        }
    }

    // ── 命令执行 ────────────────────────────────────────────────────

    /**
     * 跑一条命令（argv 数组，内部做 shell 引用），返回 trim 后 stdout。
     * 非零退出抛 [CommandFailedException]；连不上/超时抛 IOException。
     * 端点策略：已存端口先试（各候选 host）；全失败再 mDNS 重发现一轮。
     */
    suspend fun exec(context: Context, cmd: Array<String>): String =
        withContext(Dispatchers.IO) {
            val rootOn = isRootActivated(context)
            if (!isPaired(context) && !rootOn) {
                throw IOException("Stellar 未配置（未配对且未激活 Root）")
            }
            if (!isPaired(context)) {
                // 只有 Root：直接走 su。
                return@withContext suExec(buildCommand(cmd))
            }
            val key = adbKey(context)
            val command = buildCommand(cmd)
            // exceptionOrNull() 给的是 Throwable?——lastError 同型，末尾直接 throw。
            var lastError: Throwable? = null

            val savedPort = savedPort(context)
            if (savedPort > 0) {
                for (h in hostCandidates()) {
                    currentCoroutineContext().ensureActive()
                    val r = runCatching { execOn(h, savedPort, key, command) }
                    val e = r.exceptionOrNull()
                    if (e == null) return@withContext r.getOrThrow().also { onExecSuccess(context, h, savedPort) }
                    when {
                        e is CommandFailedException -> throw e // 命令本身失败，换端点没意义
                        e is TimeoutCancellationException -> lastError = e
                        e is CancellationException -> throw e // 调用方取消，透传
                        else -> lastError = e
                    }
                }
            }
            val mdnsPort = discoverPort(context, AdbMdns.TLS_CONNECT, MDNS_TIMEOUT_MS)
            if (mdnsPort != null && mdnsPort != savedPort) {
                for (h in hostCandidates()) {
                    currentCoroutineContext().ensureActive()
                    val r = runCatching { execOn(h, mdnsPort, key, command) }
                    val e = r.exceptionOrNull()
                    if (e == null) return@withContext r.getOrThrow().also { onExecSuccess(context, h, mdnsPort) }
                    when {
                        e is CommandFailedException -> throw e
                        e is TimeoutCancellationException -> lastError = e
                        e is CancellationException -> throw e
                        else -> lastError = e
                    }
                }
            }
            connectedHost = null
            // ADB 各路全败：Root 已激活就降级走 su（uid=0，同一套命令与退出码口径）。
            if (rootOn) return@withContext suExec(command)
            throw lastError ?: IOException("Stellar 不可达（未配对或无线调试未开）")
        }

    private fun onExecSuccess(context: Context, host: String, port: Int) {
        connectedHost = host
        if (savedPort(context) != port) prefs(context).edit { putString(KEY_HOST, host); putInt(KEY_PORT, port) }
    }

    /** 单端点执行：连接 + 跑包裹命令 + 解析退出码。阻塞读靠超时 close 松开。 */
    private suspend fun execOn(host: String, port: Int, key: AdbKey, command: String): String =
        kotlinx.coroutines.coroutineScope {
            val client = AdbClient(host, port, key)
            currentCoroutineContext().job.invokeOnCompletion { runCatching { client.close() } }
            withTimeout(CMD_TIMEOUT_MS) {
                client.connect()
                val sb = StringBuilder()
                client.shellCommand(command) { sb.append(String(it, Charsets.UTF_8)) }
                val raw = sb.toString()
                val idx = raw.lastIndexOf(EXIT_MARKER)
                if (idx < 0) throw IOException("输出里没有退出标记（通道异常）")
                val codePart = raw.substring(idx + EXIT_MARKER.length).trim()
                val exit = codePart.takeWhile { it.isDigit() }.toIntOrNull()
                    ?: throw IOException("退出标记解析失败：$codePart")
                val stdout = raw.substring(0, idx).trim()
                if (exit != 0) throw CommandFailedException("命令退出码 $exit")
                stdout
            }
        }

    /** argv → shell 命令串：逐参单引号包裹 + stderr 并入 + 退出码标记。 */
    private fun buildCommand(cmd: Array<String>): String {
        check(cmd.isNotEmpty()) { "空命令" }
        val joined = cmd.joinToString(" ") { arg -> "'" + arg.replace("'", "'\\''") + "'" }
        return "$joined 2>&1; echo \"$EXIT_MARKER:\$?\""
    }

    // ── 常驻流（getevent -l） ───────────────────────────────────────

    /**
     * 开 `getevent -l` 流，逐行喂 [onLine]（suspend，可在回调里切主线程）。
     * 语义对齐 ShizukuTouchStream.stream：false=没开起来；true=流结束（含中途断开）。
     * 调用方取消协程 → close 客户端 → adbd 杀掉 getevent → 流自然结束。
     */
    suspend fun streamTouch(context: Context, onLine: suspend (String) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val rootOn = isRootActivated(context)
            if (!isPaired(context) && !rootOn) return@withContext false
            val key = adbKey(context)
            val client = if (isPaired(context)) openStreamClient(context, key) else null
            if (client == null) {
                // ADB 没开起来（未配对/端点不可达）：Root 已激活就降级走 su 流。
                return@withContext if (rootOn) suStream(onLine) else false
            }

            streamClient = client
            val lines = Channel<String>(Channel.UNLIMITED)
            // chunk 攒行缓冲是**流局部**的（不能用 ThreadLocal：IO 线程池复用会把
            // 上一条流的半行残留带给下一条）。producer 独占整个 shellCommand 调用，
            // 缓冲只被它自己碰，无需加锁。
            val lineBuf = ByteArrayOutputStream()
            val producer = CoroutineScope(Dispatchers.IO).launch {
                try {
                    client.shellCommand("getevent -l") { chunk ->
                        lineBuf.write(chunk)
                        val bytes = lineBuf.toByteArray()
                        var start = 0
                        for (i in bytes.indices) {
                            if (bytes[i] == '\n'.code.toByte()) {
                                val line = String(bytes, start, i - start, Charsets.UTF_8).trimEnd('\r')
                                if (line.isNotEmpty()) lines.trySend(line)
                                start = i + 1
                            }
                        }
                        lineBuf.reset()
                        if (start < bytes.size) lineBuf.write(bytes, start, bytes.size - start)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "getevent 流中断: ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    lines.close()
                }
            }
            val job = currentCoroutineContext().job
            job.invokeOnCompletion {
                runCatching { client.close() }
                producer.cancel()
                streamClient = null
            }
            try {
                for (line in lines) {
                    currentCoroutineContext().ensureActive()
                    onLine(line)
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "getevent 读流异常: ${e.javaClass.simpleName}: ${e.message}")
                true // 流开起来过，中途断——按「流结束」口径，调用方不反复重开
            } finally {
                runCatching { client.close() }
                producer.cancel()
            }
        }

    /** 起流端点：已存端口（短 mDNS 等待，悬浮窗启动时不能久等）→ 失败即 null（上层回退 Shizuku）。 */
    private suspend fun openStreamClient(context: Context, key: AdbKey): AdbClient? {
        val savedPort = savedPort(context)
        if (savedPort > 0) {
            for (h in hostCandidates()) {
                val client = runCatching { connectQuiet(h, savedPort, key) }.getOrNull()
                if (client != null) {
                    connectedHost = h
                    prefs(context).edit { putString(KEY_HOST, h) }
                    return client
                }
            }
        }
        val mdnsPort = discoverPort(context, AdbMdns.TLS_CONNECT, MDNS_TIMEOUT_STREAM_MS)
        if (mdnsPort != null) {
            for (h in hostCandidates()) {
                val client = runCatching { connectQuiet(h, mdnsPort, key) }.getOrNull()
                if (client != null) {
                    connectedHost = h
                    prefs(context).edit { putString(KEY_HOST, h); putInt(KEY_PORT, mdnsPort) }
                    return client
                }
            }
        }
        return null
    }

    /** 连接 + 认证（不跑命令）；失败抛异常由调用方 runCatching 接住。 */
    private fun connectQuiet(host: String, port: Int, key: AdbKey): AdbClient {
        val client = AdbClient(host, port, key)
        try {
            client.connect()
            return client
        } catch (e: Exception) {
            runCatching { client.close() }
            throw e
        }
    }

    /**
     * chunk → 整行入 Channel 的逻辑已内联进 streamTouch 的 producer（缓冲必须流局部）。
     */

    // ── mDNS 发现 ───────────────────────────────────────────────────

    /**
     * mDNS 发现 adb 服务端口（超时返回 null）。serviceType：
     * [AdbMdns.TLS_CONNECT]=无线调试开着就广播；[AdbMdns.TLS_PAIRING]=配对弹窗打开期间广播。
     * AdbMdns 的 observer/onMaxRefresh 都只在主线程回调（内部 mainHandler.post），start 也送主线程。
     *
     * 桥接用 CompletableDeferred（不用 suspendCancellableCoroutine：本地 fun 捕获
     * continuation 的写法在 2.2.10 上出过诡异的 onCancellation 编译错，换最朴素的形态）。
     * 结果送达/超时后都必须停掉发现（destroy = 停 NSD 注册 + 关 executor），否则泄漏。
     */
    private suspend fun discoverPort(context: Context, serviceType: String, timeoutMs: Long): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (!LocalNetwork.hasAccess(context)) return null
        val deferred = CompletableDeferred<Int?>()
        val holder = arrayOfNulls<AdbMdns>(1)
        val finish: (Int?) -> Unit = { port ->
            if (!deferred.isCompleted) {
                holder[0]?.let { mdns -> runCatching { mdns.destroy() } }
                deferred.complete(port)
            }
        }
        val mdns = AdbMdns(
            context = context,
            serviceType = serviceType,
            observer = Observer<Int> { port -> if (port > 0) finish(port) },
            onMaxRefresh = { finish(null) },
        )
        holder[0] = mdns
        mainHandler.post {
            if (deferred.isCompleted) {
                runCatching { mdns.stop() }
                return@post
            }
            runCatching { mdns.start() }.onFailure {
                Log.w(TAG, "mDNS 启动失败: ${it.message}")
                finish(null)
            }
        }
        val found = withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (found == null && !deferred.isCompleted) {
            // 超时：发现还在跑——停掉（finish 之后的迟到回调只会再 destroy 一次，幂等）
            runCatching { mdns.stop() }
        }
        return found
    }
}