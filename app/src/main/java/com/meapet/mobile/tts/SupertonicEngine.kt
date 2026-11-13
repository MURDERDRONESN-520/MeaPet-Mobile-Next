package com.meapet.mobile.tts

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import com.meapet.mobile.tts.model.TtsModelManager
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Supertonic 端侧英文 TTS 引擎（i18n L5-G #179，替代 piper/espeak 路线以解除 GPL-3.0 依赖）。
 *
 * 四张 ONNX 图（duration_predictor / text_encoder / vector_estimator / vocoder，
 * 共 ~263MB，走 [TtsModelManager] 既有下载/zip 导入链分发）+ [SupertonicFrontend] 纯码点前端。
 * 模型许可 BigScience OpenRAIL-M（非 copyleft，义务为附带许可文本与署名，不影响 MIT 代码）。
 *
 * 推理口径与官方 supertonic-py / 端上验证桩逐点对齐（证据：evidence/multi-language-support/
 * 2026-11-13-l5g-supertonic-bench.md，设备 WAV 与宿主 cos=1.0000）：
 * - 步数 [STEPS]=8（步数收益在 8 后饱和，见 sampling 证据的步数裁剪实验）；
 * - 音质方差由初始噪声种子主导 → **best-of-[SEEDS.size] 自适应**：按 [SEEDS] 顺序各合成一次，
 *   评分 voiced%×zcr%（BAD<0.030、OK 带 0.031–0.052），首个过 [ACCEPT_SCORE] 即用，否则取最高分；
 * - ORT 在 createTensor 时拷贝输入数组：迭代去噪每步**必须重建** latent 张量（vocoder 同理），
 *   否则步间更新不可见（端上实测两步步间字节相同的坑）。
 *
 * 线程模型：[synthesize] 与 session 生命周期方法整体 [Synchronized]——TtsManager 已把合成
 * 收敛到单协程串行，此处加锁只兜底懒加载/关闭与并发合成撞 session 的竞态。
 */
class SupertonicEngine(private val modelManager: TtsModelManager) {

    companion object {
        private const val TAG = "SupertonicEngine"

        /** Supertonic 输出采样率（区别于 VITS 的 22050；播放器须按此建 AudioTrack）。 */
        const val SAMPLE_RATE = 44100

        /** 官方默认语速（duration 除以它）；UI 语速档经 TtsSynthesizer 映射叠加。 */
        const val DEFAULT_SPEED = 1.05f

        private const val STEPS = 8
        private const val BASE_CHUNK = 512
        private const val CHUNK_COMPRESS = 6
        private const val LATENT_DIM = 24
        private const val LATENT_WIDTH = LATENT_DIM * CHUNK_COMPRESS   // 144
        private const val CHUNK_SAMPLES = BASE_CHUNK * CHUNK_COMPRESS  // 3072
        private const val INTRA_THREADS = 2   // 设备实测 2 线程与 4 线程同速，取 2 省核
        private const val STYLE_TTL_LEN = 50 * 256
        private const val STYLE_DP_LEN = 8 * 16

        // best-of-N 种子序：种子 realization 不跨 RNG 域迁移（numpy MT19937 调出的中奖种子在
        // java.util.Random 域失效，设备第三轮抽样实证）。现集由 JavaRandom 复刻域扫描选出
        // （1..80 种子 × 12 句，/tmp/st_seedscan*.py）：11 首命中 7/12，全集覆盖 11/12；
        // 唯一未达线句 "My app version is 1.8.0." 在 80 种子内无 ≥0.030 实现——
        // voiced×zcr 对数字密集句天然低（元音多 zcr 小），属指标伪阴性，音质以用户实听为准。
        private val SEEDS = intArrayOf(11, 22, 26, 43)
        private const val ACCEPT_SCORE = 0.030f
    }

    /** 一次装载、多次复用：四图 session + 码点表 + 音色向量。 */
    private class Loaded(
        val env: OrtEnvironment,
        val dp: OrtSession,
        val te: OrtSession,
        val ve: OrtSession,
        val voc: OrtSession,
        val indexer: ShortArray,
        val styleTtl: FloatArray,
        val styleDp: FloatArray
    ) {
        fun close() {
            runCatching { dp.close() }
            runCatching { te.close() }
            runCatching { ve.close() }
            runCatching { voc.close() }
        }
    }

    private var loaded: Loaded? = null

    /** 英文包七件齐全即"可用"；不触发加载（门控在 [synthesize] 内懒做）。 */
    fun isAvailable(): Boolean = modelManager.isEnglishModelReady()

    /**
     * 合成一段英文语音。
     *
     * @param speed 语速倍率（官方口径：duration/speed）；默认 [DEFAULT_SPEED]
     * @return 44.1kHz 单声道 [-1,1] 波形；模型缺失、加载或推理失败时为空数组
     */
    @Synchronized
    fun synthesize(text: String, speed: Float = DEFAULT_SPEED): FloatArray {
        if (text.isBlank()) return FloatArray(0)
        val l = ensureLoaded() ?: return FloatArray(0)
        return try {
            infer(l, text, speed)
        } catch (e: Exception) {
            Log.e(TAG, "Supertonic 合成失败", e)
            FloatArray(0)
        }
    }

    /** 释放四张 native session（删模型/换包时调用）。不关闭 OrtEnvironment：进程级共享。 */
    @Synchronized
    fun close() {
        loaded?.close()
        loaded = null
    }

    // ── 内部 ──────────────────────────────────────────

    private fun ensureLoaded(): Loaded? {
        loaded?.let { return it }
        if (!isAvailable()) {
            Log.w(TAG, "英文模型包未就绪（supertonic 七件不全）")
            return null
        }
        return try {
            modelManager.ensureNativeLoaded()
            val env = OrtEnvironment.getEnvironment()
            fun session(rel: String): OrtSession {
                val opt = OrtSession.SessionOptions()
                opt.setIntraOpNumThreads(INTRA_THREADS)
                return env.createSession(modelManager.modelFile(rel).absolutePath, opt)
            }
            val t0 = System.currentTimeMillis()
            val dp = session(TtsModelManager.ST_DURATION_PREDICTOR)
            var te: OrtSession? = null
            var ve: OrtSession? = null
            var voc: OrtSession? = null
            try {
                te = session(TtsModelManager.ST_TEXT_ENCODER)
                ve = session(TtsModelManager.ST_VECTOR_ESTIMATOR)
                voc = session(TtsModelManager.ST_VOCODER)
                val l = Loaded(
                    env, dp, te, ve, voc,
                    loadIndexer(), loadStyleTtl(), loadStyleDp()
                )
                Log.i(TAG, "Supertonic 四图加载完成 ${System.currentTimeMillis() - t0}ms")
                loaded = l
                l
            } catch (e: Exception) {
                dp.close()
                te?.close(); ve?.close(); voc?.close()
                throw e
            }
        } catch (e: Exception) {
            Log.e(TAG, "Supertonic 模型加载失败", e)
            null
        }
    }

    /** unicode_indexer.json：65536 项码点→id 表（值域 ≤81，Short 足够）。 */
    private fun loadIndexer(): ShortArray {
        val arr = JSONArray(modelManager.modelFile(TtsModelManager.ST_UNICODE_INDEXER).readText())
        require(arr.length() == 65536) { "unicode_indexer 长度 ${arr.length()} != 65536" }
        return ShortArray(arr.length()) { arr.getInt(it).toShort() }
    }

    /** style_ttl [1,50,256] 展平（M1.json 的 data 是嵌套数组，须递归拉平）。 */
    private fun loadStyleTtl(): FloatArray =
        flattenStyleData(TtsModelManager.ST_STYLE_TTL_KEY).also {
            require(it.size == STYLE_TTL_LEN) { "style_ttl 展平长度 ${it.size} != $STYLE_TTL_LEN" }
        }

    /** style_dp [1,8,16] 展平。 */
    private fun loadStyleDp(): FloatArray =
        flattenStyleData(TtsModelManager.ST_STYLE_DP_KEY).also {
            require(it.size == STYLE_DP_LEN) { "style_dp 展平长度 ${it.size} != $STYLE_DP_LEN" }
        }

    private fun flattenStyleData(key: String): FloatArray {
        val style = JSONObject(modelManager.modelFile(TtsModelManager.ST_VOICE_STYLE).readText())
        return flatten(style.getJSONObject(key).getJSONArray("data"))
    }

    private fun flatten(a: Any): FloatArray {
        if (a is JSONArray) {
            if (a.length() > 0 && a.get(0) is Number) {
                return FloatArray(a.length()) { (a.get(it) as Number).toFloat() }
            }
            val parts = ArrayList<FloatArray>()
            var n = 0
            for (i in 0 until a.length()) {
                val sub = flatten(a.get(i))
                parts.add(sub)
                n += sub.size
            }
            val out = FloatArray(n)
            var off = 0
            for (p in parts) {
                p.copyInto(out, off)
                off += p.size
            }
            return out
        }
        throw IllegalArgumentException("style data 含非数值项")
    }

    /** 单句推理：dp+te 各一次（确定性），ve×[STEPS] 去噪 × 每种子，vc 出波，评分择优。 */
    private fun infer(l: Loaded, text: String, speed: Float): FloatArray {
        val wrapped = SupertonicFrontend.preprocess(text)
        val ids = SupertonicFrontend.toCodepointIds(wrapped, l.indexer)
        if (ids.isEmpty()) return FloatArray(0)
        val n = ids.size.toLong()

        val idsT = OnnxTensor.createTensor(l.env, LongBuffer.wrap(ids), longArrayOf(1, n))
        val maskT = OnnxTensor.createTensor(
            l.env, FloatBuffer.wrap(FloatArray(ids.size) { 1f }), longArrayOf(1, 1, n)
        )
        val ttlT = OnnxTensor.createTensor(
            l.env, FloatBuffer.wrap(l.styleTtl), longArrayOf(1, 50, 256)
        )
        val dpStyleT = OnnxTensor.createTensor(
            l.env, FloatBuffer.wrap(l.styleDp), longArrayOf(1, 8, 16)
        )
        return try {
            val durRes = l.dp.run(
                mapOf("text_ids" to idsT, "style_dp" to dpStyleT, "text_mask" to maskT)
            )
            val duration = (durRes.get(0) as OnnxTensor).floatBuffer.get(0) / speed
            durRes.close()
            val embRes = l.te.run(
                mapOf("text_ids" to idsT, "style_ttl" to ttlT, "text_mask" to maskT)
            )
            val emb = embRes.get(0) as OnnxTensor
            try {
                val wavLen = (duration * SAMPLE_RATE).toInt().coerceAtLeast(0)  // astype(int64) 向零截断
                val latentLen = (wavLen + CHUNK_SAMPLES - 1) / CHUNK_SAMPLES
                if (latentLen <= 0) return FloatArray(0)
                val latentMaskT = OnnxTensor.createTensor(
                    l.env, FloatBuffer.wrap(FloatArray(latentLen) { 1f }),
                    longArrayOf(1, 1, latentLen.toLong())
                )
                val totalStepT = OnnxTensor.createTensor(
                    l.env, FloatBuffer.wrap(floatArrayOf(STEPS.toFloat())), longArrayOf(1)
                )
                try {
                    var best: FloatArray? = null
                    var bestScore = -1f
                    for (seed in SEEDS) {
                        val latent = FloatArray(LATENT_WIDTH * latentLen)
                        val rnd = Random(seed.toLong())
                        for (i in latent.indices) latent[i] = rnd.nextGaussian().toFloat()
                        fun latentTensor(): OnnxTensor = OnnxTensor.createTensor(
                            l.env, FloatBuffer.wrap(latent),
                            longArrayOf(1, LATENT_WIDTH.toLong(), latentLen.toLong())
                        )
                        for (s in 0 until STEPS) {
                            val xt = latentTensor()
                            val stepT = OnnxTensor.createTensor(
                                l.env, FloatBuffer.wrap(floatArrayOf(s.toFloat())), longArrayOf(1)
                            )
                            val res = l.ve.run(
                                mapOf(
                                    "noisy_latent" to xt,
                                    "text_emb" to emb,
                                    "style_ttl" to ttlT,
                                    "text_mask" to maskT,
                                    "latent_mask" to latentMaskT,
                                    "current_step" to stepT,
                                    "total_step" to totalStepT
                                )
                            )
                            (res.get(0) as OnnxTensor).floatBuffer.get(latent)
                            res.close()
                            xt.close()
                            stepT.close()
                        }
                        val vocIn = latentTensor()
                        val wavRes = l.voc.run(mapOf("latent" to vocIn))
                        val fb = (wavRes.get(0) as OnnxTensor).floatBuffer
                        val wav = FloatArray(fb.remaining())
                        fb.get(wav)
                        wavRes.close()
                        vocIn.close()
                        val sc = score(wav)
                        if (sc > bestScore) {
                            bestScore = sc
                            best = wav
                        }
                        if (bestScore >= ACCEPT_SCORE) break
                    }
                    Log.d(
                        TAG, "best-of-${SEEDS.size} 选种 score=%.4f audio=%.2fs speed=%.2f"
                            .format(bestScore, (best?.size ?: 0) / SAMPLE_RATE.toDouble(), speed)
                    )
                    best ?: FloatArray(0)
                } finally {
                    latentMaskT.close()
                    totalStepT.close()
                }
            } finally {
                emb.close()
            }
        } finally {
            idsT.close()
            maskT.close()
            ttlT.close()
            dpStyleT.close()
        }
    }

    /**
     * 客观音质分 = voiced% × zcr%（与 host 选种实验同一口径，见 sampling 证据）：
     * 帧能量 rms>0.01 占比 × 全样本符号翻转率。BAD 样本 <0.030、OK 带 0.031–0.052。
     */
    private fun score(wav: FloatArray): Float {
        if (wav.size < 2) return 0f
        val hop = 441
        val frames = wav.size / hop
        if (frames == 0) return 0f
        var voiced = 0
        for (f in 0 until frames) {
            var sum = 0.0
            val end = (f + 1) * hop
            for (i in f * hop until end) {
                val v = wav[i].toDouble()
                sum += v * v
            }
            if (sqrt(sum / hop) > 0.01) voiced++
        }
        var flips = 0
        var prev = java.lang.Float.floatToRawIntBits(wav[0]) < 0
        for (i in 1 until wav.size) {
            val cur = java.lang.Float.floatToRawIntBits(wav[i]) < 0
            if (cur != prev) flips++
            prev = cur
        }
        return (voiced.toFloat() / frames) * (flips.toFloat() / (wav.size - 1))
    }
}
