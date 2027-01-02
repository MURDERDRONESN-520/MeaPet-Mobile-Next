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

package com.meapet.mobile.live2d.core

import android.content.Context
import android.util.Log
import com.meapet.mobile.live2d.AyagamiBridge
import com.meapet.mobile.live2d.Live2dRenderState
import com.meapet.mobile.live2d.Live2dPal
import com.meapet.mobile.live2d.PetExpressionAliases
import com.meapet.mobile.live2d.PetFiles
import com.meapet.mobile.live2d.PetExpressions
import com.meapet.mobile.live2d.PetFormApplier
import com.meapet.mobile.live2d.PetFormLoadFailure
import com.meapet.mobile.live2d.PetFormReload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.PI
import kotlin.math.sin

/**
 * 统一渲染后端（live2d-ayagmi-migration，2026-12-09 裁决）：
 * 主界面与悬浮窗都只从这一个模块拿画面。
 *
 * 为什么要收成一个：
 * - JNI 侧的模型实例是进程级单例（tools/ayagami-android/src/lib.rs 的 `INSTANCE`），
 *   两处各自加载会互相覆盖同一份模型——共享后端是硬约束；
 * - 「拓展新渲染能力（表情/多动作/新后端）」只需要改这一处，两个前端不动。
 *
 * 后端负责：模型来源解析（内置 assets / 用户导入）、后台加载与失败回落（沿用
 * Live2dManager 的 A4 语义）、每帧向消费方吐 RGBA。
 * 前端各自负责：GL 纹理上传（[PetTexturePresenter]）、窗口布局、摆位、探针。
 *
 * 线程口径：加载在 IO 线程（JNI loadModel 是 CPU/解析活，与 EGL 无关）；
 * [renderFrame] 在各自的 GL 线程调用，JNI 内部由 Rust Mutex 串行化。
 */
object PetRenderBackend {
    private const val TAG = "PetRenderBackend"

    /**
     * 呼吸周期（秒）。取 Cubism SDK `CubismBreath` 的默认值 3.234s —— 内置模型的
     * `idle_motion.motion3.json` 也是这个量级，视觉上两条线的呼吸节奏一致。
     */
    private const val BREATH_PERIOD = 3.234f

    /** 程序化眨眼：固定周期内挑一个起点合眼，起点随低频正弦漂移，避免秒表式机械感。 */
    private const val BLINK_PERIOD = 4.0f
    private const val BLINK_START_MIN = 1.0f
    private const val BLINK_START_MAX = 2.4f
    private const val BLINK_DURATION = 0.18f

    private const val TAU = 2f * PI.toFloat()

    private const val MODEL_DIR_NAME = "live2d/mea_live2d"
    private const val MODEL_JSON_NAME = "mea.model3.json"

    /**
     * 离屏边长。**必须 ≥ 内容上屏高度**，否则糊（画质主因，用户 2026-12-10 装机确认）。
     *
     * 几何：内容 aspect 0.4977（探针 view=[-0.4514,-0.9266,0.4514,0.8875]），
     * `fit_transform` 取 s=min(2/Δu,2/Δv)=1.1024 → 内容在离屏里满高、宽占 49.8%
     * （1664 里 ≈ 828×1664）。主界面 720×1600 当前摆位（scale 3）quad=1654、内容 823×1654：
     * - 1024² → 内容 510×1024 被 **1.62× 放大**上屏 → 糊（改像素 alpha 语义救不了，
     *   糊来自「把小位图放大」这一步本身，不是位图里的像素）；
     * - 1664² → 内容 828×1664 ≈ 上屏 823×1654 **1:1** → 清晰。
     * 代价：帧 56ms（1024 时 35ms）+ 每 clip set 一份 1664² mask。旧选型「768→720 近 1:1」
     * 只看了离屏→屏幕的宽，漏了内容满高与放大比，是错的。详见 evidence/live2d-display-quality-fix。
     *
     * **已知限制**：1664 按当前机型（720×1600）与当前摆位定；换机型或用户调小 scale 时
     * 偏大（白付帧成本），调大 scale 时偏小（重新出现放大）。通用解应算 window×placement
     * 的实际内容高，待另议。
     */
    const val FRAME_EDGE = 1664

    /** 同帧去重窗口（ms）：两窗 vsync 偏差远小于此、一个帧周期远大于此。 */
    const val DEDUP_WINDOW_MS = 8L

    /** Rust 侧内容视图外扩比例（与 lib.rs pad=0.08 必须一致）。 */
    const val CONTENT_PAD = 0.08f

    /**
     * 离屏渲染尺寸（正方形时代的遗留名已废，真尺寸 = [frameW]×[frameH]）。
     * 未加载时退回 512×512。
     */
    @Volatile
    var frameWidth = 512
        private set

    @Volatile
    var frameHeight = 512
        private set

    /** 内容 aspect（content bbox 的 w/h）；未加载为 null。 */
    @Volatile
    var contentAspect: Float? = null
        private set

    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val loadLock = Any()
    private var loadInFlight = false
    private var loadQueued = false
    private var loadJob: Job? = null

    /** 模型是否已在 JNI 侧就绪（IO 写、GL 读）。 */
    @Volatile
    private var loaded = false

    /** 模型加载起始时刻，renderFrame 的 relative 秒从这里起算。 */
    @Volatile
    private var startTimeNanos = 0L

    /**
     * 待机兜底开关：由 [parseAndLoad] 按「选中动作的曲线实际驱动了哪些参数」决定。
     *
     * 默认两条都开 —— 没有待机动作时必须自己驱动，宁可多驱动一次也不要静默不动。
     */
    @Volatile
    private var needBreathFallback = true

    @Volatile
    private var needBlinkFallback = true

    /**
     * `setParam` 被拒的参数 id（模型没有该参数时 JNI 返回 false）。
     * 只记一次，避免 60fps 刷屏；换模型后重开一轮（[parseAndLoad] 清空）。
     */
    private val warnedParams = java.util.Collections.synchronizedSet(HashSet<String>())

    /** 画布宽高比（w/h），加载 model3.json 时记录；未加载为 null。悬浮窗定窗形用。 */
    @Volatile
    var canvasAspect: Float? = null
        private set

    /** 当前帧像素是否就绪可渲染。 */
    val isReady: Boolean get() = loaded

    /**
     * 当前形象可用表情名（**显示名**：有改名用改名，否则原名；见 [PetExpressionAliases]）。
     *
     * ChatService 每轮拼系统提示词时读（IO 线程）；主界面按钮订阅
     * [Live2dRenderState.expressions]（StateFlow 同值写入）。换模型整体替换。
     */
    @Volatile
    var expressionNames: List<String> = emptyList()
        private set

    /** 显示名 → 原名（JNI 按原名装载/触发；触发时按它映射回去）。 */
    @Volatile
    private var expressionDisplayToOriginal: Map<String, String> = emptyMap()

    /** 最近一次成功装载到 JNI 的表情原名列表（改名后重算显示名用）。 */
    @Volatile
    private var loadedExpressionOriginals: List<String> = emptyList()

    /** 是否正在加载（含排队重载）。前端据此决定"等一等"还是"判失败"。 */
    fun isLoadInFlight(): Boolean = synchronized(loadLock) { loadInFlight }

    /**
     * 排一次模型加载（GL 线程或主线程都可调）。
     * 在途时再来请求：当轮结果作废，完成后按**当前**来源重跑（切形象/回落内置）。
     */
    fun requestLoad() {
        synchronized(loadLock) {
            if (loadInFlight) {
                loadQueued = true
                return
            }
            loadInFlight = true
            loadJob = loadScope.launch { loadLoop() }
        }
    }

    /** 等在途加载结束（销毁路径用，语义同旧 Live2dManager.joinLoad）。 */
    fun joinLoad() {
        val job = synchronized(loadLock) { loadJob } ?: return
        runBlocking { job.join() }
    }

    private suspend fun loadLoop() {
        // 排加载前先等本进程定源完成（pet-form-cold-start-fix）：
        // PetFiles.source 初值是内置，定源要等 DataStore 快照就绪。
        // 抢在定源前读 source 会闪内置再换。
        PetFormApplier.awaitInitialFormApplied()
        while (true) {
            val dir = PetFiles.modelDir(MODEL_DIR_NAME)
            Log.d(TAG, "Loading model from: $dir")
            val parsed = runCatching { parseAndLoad(dir) }
            val retry: Boolean
            synchronized(loadLock) {
                retry = loadQueued
                loadQueued = false
                if (!retry) loadInFlight = false
            }
            if (parsed.isSuccess && !retry) {
                loaded = true
                startTimeNanos = System.nanoTime()
                Log.i(TAG, "Model ready: dir=$dir")
                return
            }
            if (parsed.isFailure) {
                val e = parsed.exceptionOrNull()!!
                Log.e(TAG, "Failed to load model", e)
                // retry 轮的失败已过期（来源已被换掉），不报不落
                if (!retry) {
                    PetFormLoadFailure.report(dir, e)
                    // 导入的形象加载不动时退回内置，但**不改用户设置的键**（同旧 Manager 语义）
                    if (PetFiles.hasOverride()) {
                        PetFiles.setSource(PetFiles.Source.Builtin)
                        PetFormReload.requestForMain()
                        PetFormReload.requestForOverlay()
                    }
                }
            }
            if (!retry) return
        }
    }

    /** 读 model3.json → FileReferences 解析 moc/贴图 → JNI loadModel/loadMotion。 */
    private fun parseAndLoad(dir: String) {
        // 性能成分分解（pet-form-load-latency §2）：三段 uptime 计时，只读、不改加载逻辑。
        // T0=进入 → T1=读盘完(json/moc/tex/motion) → T2=JNI loadModel 完(含 Rust 解码/探针/mip)。
        // 探针段在 Rust 内，要单独测须改 vendor，另格处理；这里先把 Java 能判死的两段拆开。
        val tEnter = android.os.SystemClock.uptimeMillis()
        // 表情列表先清空：本轮加载失败时不能留着上一个模型的旧名单（提示词/按钮都读它）
        expressionNames = emptyList()
        expressionDisplayToOriginal = emptyMap()
        loadedExpressionOriginals = emptyList()
        Live2dRenderState.setExpressions(emptyList())
        val normalized = if (dir.endsWith("/")) dir else "$dir/"
        fun read(rel: String): ByteArray = Live2dPal.loadFileAsBytes(normalized + rel)

        val json = org.json.JSONObject(read(MODEL_JSON_NAME).decodeToString())
        val refs = json.getJSONObject("FileReferences")
        val mocName = refs.getString("Moc")
        val texNames = refs.getJSONArray("Textures").let { arr ->
            (0 until arr.length()).map { arr.getString(it) }
        }
        val mocBytes = read(mocName)
        val texBytes = texNames.map { read(it) }.toTypedArray()
        val tDiskDone = android.os.SystemClock.uptimeMillis()
        val loadResult = AyagamiBridge.loadModel(mocBytes, texBytes)
        val tJniDone = android.os.SystemClock.uptimeMillis()
        // 把 Rust 侧四段计时（jnicopy/wgpu/decode/probe）从 loadResult 提取出来一起打，
        // 一条 LATENCY 日志即拿到「读盘 / JNI传输 / wgpu device / 解码mip / 探针」全程分解。
        val rustMs = Regex("(jnicopy_ms=\\d+|wgpu_ms=\\d+|decode_ms=\\d+|probe_ms=\\d+)")
            .findAll(loadResult).joinToString(" ") { it.value }
        Log.i(TAG, "LATENCY dir=$dir 读盘_ms=${tDiskDone - tEnter} JNI_loadModel_ms=${tJniDone - tDiskDone} $rustMs tex=${texBytes.size}")
        check(loadResult.startsWith("OK:")) { "loadModel: $loadResult" }
        canvasAspect = Regex("canvasW=([0-9.]+)").find(loadResult)?.groupValues?.get(1)?.toFloatOrNull()
            ?.let { w -> Regex("canvasH=([0-9.]+)").find(loadResult)?.groupValues?.get(1)?.toFloatOrNull()?.let { w / it } }

        // 后端探针实测的内容视图（clip 坐标，已含 8% 边距）：决定离屏形状与主界面/悬浮窗的
        // 绘制基准。旧版离屏是 512² 正方形 + IDENTITY，内容只占 41.8%宽×84%高（实测），
        // 65% 像素白付帧成本还被放大 → 模糊。现在按内容 aspect 定制非正方离屏、内容满幅。
        val view = Regex("view=\\[([-\\d.]+),([-\\d.]+),([-\\d.]+),([-\\d.]+)\\]")
            .find(loadResult)?.groupValues?.let { g ->
                floatArrayOf(g[1].toFloat(), g[2].toFloat(), g[3].toFloat(), g[4].toFloat())
            }
        // 离屏仍是正方形（Rust 等比 contain 让内容长边贴满、短边透明），只是边长从
        // 512 提到 768：实测 512²≈22-35ms、768²≈35ms、1024²≈40ms 掉帧，768 是
        // 帧预算内可用的最大分辨率。旧版 512² 里内容只占 35% 像素（41.8%宽×84%高），
        // 768² + 等比 contain 让内容有效像素 ×(768/430)²≈3.2 倍 → 消除模糊。
        frameWidth = FRAME_EDGE; frameHeight = FRAME_EDGE
        if (view != null && view[2] > view[0] && view[3] > view[1]) {
            contentAspect = (view[2] - view[0]) / (view[3] - view[1])
        } else {
            contentAspect = 1f
        }
        Log.i(TAG, "content view=${view?.contentToString()} aspect=$contentAspect frame=${frameWidth}x${frameHeight}")

        // ── 待机动作：只认 Motions.Idle ──
        // 旧实现是「Idle 组优先，否则取目录里第一个 *.motion3.json」。后者对 VTube Studio
        // 导出的模型是灾难：VTS 的 model3.json 只有 Groups、没有 Motions（呼吸/眨眼由 VTS
        // 运行时自己算），于是随手抓到的「第一个文件」被当成待机动作。实测樱花miku 抓到的是
        // Scene1.motion3.json —— 7 条曲线，目标是 Param16/45/63/70/89/90/126 这种无名参数，
        // 既不含 ParamBreath 也不含 ParamEyeLOpen，于是「不呼吸、不眨眼」，而日志只显示
        // motion=Scene1，看不出是哪一步错了。
        // 现在：非 Idle 组一律不加载，缺什么由 [applyIdleFallback] 用程序补齐。
        warnedParams.clear()
        val motionsObj = refs.optJSONObject("Motions")
        val idleGroup = motionsObj?.keys()?.asSequence()?.firstOrNull { it.equals("Idle", ignoreCase = true) }
        val motionName = idleGroup?.let { group ->
            motionsObj.optJSONArray(group)?.optJSONObject(0)?.optString("File")?.takeIf { it.isNotBlank() }
        }

        var breathFromMotion = false
        var blinkFromMotion = false
        if (motionName != null) {
            val text = read(motionName).decodeToString()
            // 曲线真正驱动了哪些参数 —— 有 motion 不等于它管呼吸
            val curveIds: Set<String> = runCatching {
                val curves = org.json.JSONObject(text).optJSONArray("Curves")
                if (curves == null) emptySet() else buildSet {
                    for (i in 0 until curves.length()) {
                        curves.optJSONObject(i)?.optString("Id")?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }.getOrDefault(emptySet())
            breathFromMotion = "ParamBreath" in curveIds
            blinkFromMotion = "ParamEyeLOpen" in curveIds || "ParamEyeROpen" in curveIds

            // 动作加载失败**不**连坐模型：一条坏 motion3 不该把形象一起拖死（旧实现用 check 抛错，
            // 结果整模型退回内置）
            val r = runCatching { AyagamiBridge.loadMotion(text) }
                .getOrElse { "FAIL: ${it.message ?: it.javaClass.simpleName}" }
            if (r.startsWith("OK:")) {
                Log.i(
                    TAG,
                    "motion=$motionName group=$idleGroup curves=${curveIds.size} " +
                        "breath=$breathFromMotion blink=$blinkFromMotion"
                )
            } else {
                Log.w(TAG, "loadMotion 失败，改用程序化待机：$r")
                breathFromMotion = false
                blinkFromMotion = false
            }
        } else {
            val groups = motionsObj?.keys()?.asSequence()?.toList()
            Log.w(
                TAG,
                "model3.json 无 Motions.Idle" +
                    (if (groups == null) "（无 Motions 段）" else "（现有组：$groups）") +
                    "；改用程序化呼吸 + 眨眼"
            )
        }
        needBreathFallback = !breathFromMotion
        needBlinkFallback = !blinkFromMotion

        // ── 物理（physics3.json）──
        // 衣服、头发、裙摆、尾巴的摆动全靠它。旧实现从不读 FileReferences.Physics，
        // 模型自带物理也没用，静态得像木偶。顺带解释一个容易误判的现象：内置模型"看着会晃"，
        // 那份晃动其实是 idle_motion 里烘死的曲线（91 条曲线里就有 Param18/33/37 这些物理输出
        // 参数），不是物理在跑。
        val physicsName = refs.optString("Physics").takeIf { it.isNotBlank() }
        if (physicsName != null) {
            val r = runCatching { AyagamiBridge.loadPhysics(read(physicsName).decodeToString()) }
                .getOrElse { "FAIL: ${it.message ?: it.javaClass.simpleName}" }
            if (r.startsWith("OK:")) Log.i(TAG, "physics=$physicsName $r")
            else Log.w(TAG, "loadPhysics 失败，模型将无物理摆动：$r")
        } else {
            Log.w(TAG, "model3.json 无 FileReferences.Physics，模型无物理摆动")
        }

        // ── 表情（exp3.json）──
        // model3 声明 + 目录扫描两路（见 PetExpressions）；单条坏文件/缺文件跳过不连坐模型。
        loadExpressions(dir, refs) { rel -> read(rel) }
        Log.i(TAG, "loadModel $loadResult motion=$motionName")
    }

    /**
     * 渲染一帧 RGBA（[frameWidth]×[frameHeight]，内容满幅）。GL 线程调用。
     * @return 像素（frameWidth*frameHeight*4），模型未就绪时 null。
     */
    /**
     * 帧输出缓冲（perf: buffer-reuse）：双缓冲交替复用，避免每帧新分配 ~10 MB
     * 字节数组造成持续 GC 压力。主界面与悬浮窗两条 GL 线程并发调用时，原子计数器
     * 保证双方各拿不同槽位——写入与上传互不踩踏（无撕裂）。
     */
    @Volatile private var frameBuf0: ByteArray? = null

    @Volatile private var frameBuf1: ByteArray? = null

    private val frameTick = java.util.concurrent.atomic.AtomicLong(0)

    /**
     * 同帧去重缓存（perf: dual-window-dedup）：主界面与悬浮窗同开时两条 GL 线程
     * 每帧各调一次——不去重的话 GPU 会把同一模型渲染两遍（本机实测异步流水线
     * 因此长期跟不上、输出旧帧跳帧）。[DEDUP_WINDOW_MS] 窗口内第二个调用方直接
     * 复用上一次渲染结果（不走 JNI），渲染与回读负载减半。8ms 覆盖两线程 vsync
     * 的自然偏差，又远小于一个帧周期，不牺牲新鲜度。
     */
    private class CachedFrame(val buf: ByteArray, val atMs: Long)

    @Volatile private var cachedFrame: CachedFrame? = null

    fun renderFrame(): ByteArray? {
        if (!loaded) return null
        val w = frameWidth; val h = frameHeight
        val need = w * h * 4
        val now = android.os.SystemClock.uptimeMillis()
        cachedFrame?.let { c ->
            if (c.buf.size == need && now - c.atMs <= DEDUP_WINDOW_MS) return c.buf
        }
        val relative = (System.nanoTime() - startTimeNanos) / 1_000_000_000f
        // 待机兜底必须在取帧之前写参数，否则这一帧用的还是上一帧的姿态
        applyIdleFallback(relative)
        return try {
            val useSecond = (frameTick.getAndIncrement() and 1L) == 1L
            // 尺寸变化（换形象等）时重建对应槽；并发下的重复分配良性（各用各的局部引用）
            var buf = if (useSecond) frameBuf1 else frameBuf0
            if (buf == null || buf.size != need) {
                buf = ByteArray(need)
                if (useSecond) frameBuf1 = buf else frameBuf0 = buf
            }
            AyagamiBridge.renderFrame(relative, w, h, buf)
            // 缓存须在像素写完后才可见（@Volatile 写建立 happens-before，
            // 命中方读到的必是完整帧）
            cachedFrame = CachedFrame(buf, android.os.SystemClock.uptimeMillis())
            buf
        } catch (t: Throwable) {
            Log.e(TAG, "renderFrame failed", t)
            null
        }
    }

    /**
     * 视线连带（语义见 [AyagamiBridge.setLook]）。任意线程可调。
     *
     * 失败要可见：模型缺 `ParamAngleX/Y` 或 `ParamEyeBallX/Y` 时 JNI 返回 false，
     * 旧实现这里套着 runCatching 静默吞掉，"不跟手"就只剩人工试模型一条排查路。
     *
     * @param fromOverlay true = 调用方是悬浮窗的视线泵（悬浮窗激活时主界面的触摸**不该**覆盖它）
     */
    fun setLook(dx: Float, dy: Float, fromOverlay: Boolean = false) {
        // 悬浮窗在屏时，主界面那条触摸观察器照收全屏事件（点哪都可能算一次「触摸跟随」），
        // 会拿它的坐标覆盖悬浮窗正在推的视线 → 表现「视线被别人乱拽」。
        // 口径：悬浮窗激活期间，主界面的 setLook 一律不加（悬浮窗的泵是唯一来源）。
        if (!fromOverlay && Live2dRenderState.overlayActive.value) return
        val ok = runCatching { AyagamiBridge.setLook(dx, dy) }.getOrDefault(false)
        if (!ok && warnedParams.add("setLook")) {
            Log.w(TAG, "setLook 部分参数被拒——该模型可能缺 ParamAngleX/Y 或 ParamEyeBallX/Y")
        }
    }

    // ── 程序化待机 ──────────────────────────────────────

    /**
     * 每帧补写待机参数（渲染前调用，GL 线程）。
     *
     * 只写 motion **没有**驱动的参数：带 Idle 的模型（如内置梅尔，其曲线含 `ParamBreath`
     * 与 `ParamEyeLOpen`）完全不受影响，因此不会与 motion 抢同一参数——也就不依赖 JNI 侧
     * 「外部 override 与 motion 求值谁先谁后」这个尚未确认的顺序。
     *
     * 主界面与悬浮窗各有一个 GL 线程，可能并发进来；写入值只取决于 t，重复写同值无害。
     */
    private fun applyIdleFallback(t: Float) {
        if (needBreathFallback) {
            setParamLogged("ParamBreath", 0.5f + 0.5f * sin(TAU * t / BREATH_PERIOD))
        }
        if (needBlinkFallback) {
            val v = blinkValue(t)
            setParamLogged("ParamEyeLOpen", v)
            setParamLogged("ParamEyeROpen", v)
        }
    }

    /**
     * 无状态眨眼曲线：1 = 睁眼，0 = 闭眼。
     *
     * 每 [BLINK_PERIOD] 秒眨一次，起点在 [BLINK_START_MIN]..[BLINK_START_MAX] 之间随低频
     * 正弦缓慢漂移。不用随机数是为了免掉可变状态（两个 GL 线程共享），观感上也看不出死节拍。
     */
    private fun blinkValue(t: Float): Float {
        val phase = t % BLINK_PERIOD
        val drift = 0.5f + 0.5f * sin(t * 0.37f)
        val start = BLINK_START_MIN + (BLINK_START_MAX - BLINK_START_MIN) * drift
        val half = BLINK_DURATION / 2f
        return when {
            phase < start -> 1f
            phase < start + half -> 1f - (phase - start) / half
            phase < start + BLINK_DURATION -> (phase - start - half) / half
            else -> 1f
        }
    }

    // ── 表情 ──────────────────────────────────────────────

    /**
     * 识别并加载当前形象的表情定义（exp3.json）。
     *
     * 两路来源：[PetExpressions.fromRefs]（model3 声明，数组/map 两种写法）+
     * [PetExpressions.scanDir]（目录扫 *.exp3.json）。去水印派生形象目录只有差异文件——
     * 散装 exp3 留在源目录，照 meta.json 的 derivedFrom 回源目录合并扫描（前缀 ../<源id>/）。
     *
     * 每条文件读取/解析失败只跳过该条并记日志（同「坏 motion 不连坐模型」口径）；
     * 上限 [PetExpressions.MAX_FILES] 条 / [PetExpressions.MAX_FILE_BYTES] 字节。
     */
    private fun loadExpressions(
        dir: String,
        refs: org.json.JSONObject,
        read: (String) -> ByteArray,
    ) {
        // 发现逻辑与设置页共用一份（model3 声明 + 目录扫描 + 去水印派生回源）
        val found = PetExpressions.discover(
            if (dir.startsWith("/")) java.io.File(dir) else null,
            refs,
        )

        // 清掉上轮（含 loadModel 新实例里的空表）残留，再逐条装载
        runCatching { AyagamiBridge.clearExpressions() }
        val names = ArrayList<String>()
        for ((name, rel) in found.entries.take(PetExpressions.MAX_FILES)) {
            val bytes = runCatching { read(rel) }
                .getOrElse { e ->
                    Log.w(TAG, "表情文件读取失败，跳过：$name ($rel)：${e.message ?: e.javaClass.simpleName}")
                    null
                } ?: continue
            if (bytes.isEmpty()) {
                Log.w(TAG, "表情文件为空，跳过：$name ($rel)")
                continue
            }
            if (bytes.size > PetExpressions.MAX_FILE_BYTES) {
                Log.w(TAG, "表情文件过大（${bytes.size} 字节），跳过：$name ($rel)")
                continue
            }
            val text = bytes.decodeToString().removePrefix("\uFEFF")
            val r = runCatching { AyagamiBridge.loadExpression(name, text) }
                .getOrElse { "FAIL: ${it.message ?: it.javaClass.simpleName}" }
            if (r.startsWith("OK:")) names += name
            else Log.w(TAG, "表情解析失败，跳过：$name ($rel)：$r")
        }
        loadedExpressionOriginals = names
        refreshExpressionNames()
        val shown = expressionNames
        if (shown.isEmpty()) Log.i(TAG, "expressions=0（当前形象无表情文件）")
        else Log.i(TAG, "expressions=${shown.size} ${shown.joinToString(",")}")
    }

    /**
     * 按 [PetExpressionAliases] 把已装载的原名列表算成显示名（提示词/按钮/回复解析都用显示名），
     * 并记 显示名→原名 映射。设置页改名后直接调用即可生效，不必重载模型。
     *
     * 改名撞车（两条表情同名）时后者退回原名，保证显示名唯一、标记解析无歧义。
     */
    @Synchronized
    fun refreshExpressionNames() {
        val originals = loadedExpressionOriginals
        if (originals.isEmpty()) {
            expressionDisplayToOriginal = emptyMap()
            expressionNames = emptyList()
            Live2dRenderState.setExpressions(emptyList())
            return
        }
        val ctx = com.meapet.mobile.live2d.Live2dDelegate.getInstance().appContext
        val aliases = if (ctx != null) {
            val key = PetFiles.currentLive2dDir()
                ?.let { PetExpressionAliases.modelKey(it) }
                ?: PetExpressionAliases.BUILTIN_KEY
            PetExpressionAliases.aliasesFor(ctx, key)
        } else emptyMap()
        val display = ArrayList<String>(originals.size)
        val map = LinkedHashMap<String, String>()
        val used = HashSet<String>()
        for (orig in originals) {
            val want = PetExpressionAliases.displayName(aliases[orig], orig)
            val shown = when {
                used.add(want) -> want
                used.add(orig) -> orig
                else -> orig
            }
            display += shown
            map[shown] = orig
        }
        expressionDisplayToOriginal = map
        expressionNames = display
        Live2dRenderState.setExpressions(display)
    }

    /**
     * 触发表情（主界面按钮 / 模型回复里的 （/名称） 标记 / 设置页预览共用）。
     *
     * 入参是**显示名**（改过名就是改名），内部映射回原名喂给 JNI。
     * 3 秒后自动淡出；期间再次触发（无论新旧表情）由 JNI 侧把旧表情转入淡出并淡入新表情
     * （「优先执行下一个指令」）。任意线程可调（JNI 侧互斥串行）。
     * @return 名字在当前形象表情列表里并已触发为 true
     */
    fun triggerExpression(name: String): Boolean {
        if (!loaded) return false
        val original = expressionDisplayToOriginal[name] ?: name
        val ok = runCatching { AyagamiBridge.setExpression(original) }.getOrDefault(false)
        if (!ok) Log.w(TAG, "表情触发被拒（未加载或名字未知）：$name")
        return ok
    }

    /** `setParam` 失败按 id 只记一次（模型缺该参数时 JNI 返回 false）。 */
    private fun setParamLogged(id: String, value: Float) {
        val ok = runCatching { AyagamiBridge.setParam(id, value) }.getOrDefault(false)
        if (!ok && warnedParams.add(id)) {
            Log.w(TAG, "setParam 被拒，模型无此参数：$id")
        }
    }

    /** 预热模型文件到内存缓存（IO 线程；语义同旧 prewarmModel）。 */
    fun prewarm(context: Context) {
        if (!PetFiles.hasOverride()) Live2dPal.prewarmDirectory(context, MODEL_DIR_NAME)
    }
}
