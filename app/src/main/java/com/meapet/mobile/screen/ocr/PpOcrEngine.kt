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

package com.meapet.mobile.screen.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.util.Log
import java.nio.FloatBuffer

/** 一个 OCR 文字框及其识别文本（逐框翻译+贴图的输入）。 */
data class OcrItem(
    val text: String,
    /** [x1, y1, x2, y2] 像素坐标（原图尺寸）。 */
    val box: IntArray,
)

/** 一页 OCR 的结果。 */
data class OcrPageResult(
    /** 识别出的文本行（已按阅读顺序）。 */
    val lines: List<String>,
    /** 逐框文字+坐标（与 lines 一一对应，供逐框翻译+贴图回原位）。 */
    val items: List<OcrItem> = emptyList(),
    /** det 是否检到前景（有字检测）：框非空即 true。子开关开时据此决定是否继续 rec。 */
    val hasText: Boolean,
    /** det 前景像素计数（诊断/量测用）。 */
    val probOn: Int,
    /** 过滤后实际送 rec 的框数。 */
    val boxCount: Int,
    val detPreMs: Long,
    val detInferMs: Long,
    val dbMs: Long,
    val recMs: Long,
    val ctcMs: Long,
    /** 取帧位图的实际尺寸（OCR 框坐标以此为准，贴图换算须用这个而非屏幕尺寸）。 */
    val srcW: Int = 0,
    val srcH: Int = 0,
)

/**
 * PP-OCRv4 端到端引擎（det + rec，纯 Kotlin + ONNX Runtime，**不引 OpenCV**）。
 *
 * 链路：det 预处理（限边 640、round 到 32）→ det 推理 → DB 概率图后处理（连通域→轴对齐框）→
 * 每框裁缩放到高 48 → rec 推理 → CTC 贪心解码。前后处理的客观口径见 [PpOcrMath]。
 *
 * session 懒加载（首次识别才读权重），用后需 [close] 释放 native 内存。口径限制（首切片，故意保守）：
 * 文本框为**轴对齐外接矩形 + unclip 近似 margin**，不做 polygon unclip、不处理旋转文本——会影响
 * 倾斜/密集文本准确率，但足以产出正确管线并端侧出字。
 *
 * 通道序：det 走 RGB（ch0=R）、rec 走 BGR（ch0=B，RapidOCR rec 以 cv2 导出）——这是两套导出图的
 * 既有事实，写反会静默低召回。
 *
 * @param skipTopPx 状态栏像素高：>0 时丢弃中心落在状态栏带内的伪框（整屏截图把时钟/通知也拍进来）。
 * @param minBoxH 框高下限：>0 时丢弃更矮的框（图标/杂点）。
 */
class PpOcrEngine(
    private val modelManager: PpOcrModelManager,
    private val skipTopPx: Int = 0,
    private val minBoxH: Int = 0,
    private val threads: Int = 2,
) {

    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val sessionLock = Any()

    private var det: OrtSession? = null
    private var rec: OrtSession? = null
    private var detInput = ""
    private var detOutput = ""
    private var recInput = ""
    private var recOutput = ""

    private val charset: Array<String> by lazy { PpOcrMath.buildCharset(modelManager.readDict()) }

    /** 懒加载 det + rec session，记 I/O 名（不硬编码 `sigmoid_0.tmp_0` 之类版本相关名）。 */
    private fun ensureLoaded() {
        synchronized(sessionLock) {
            if (det != null && rec != null) return
            modelManager.ensureNativeLoaded()
            if (det == null) {
                val s = open(modelManager.modelFile("ch_PP-OCRv4_det_infer.onnx").absolutePath)
                det = s
                detInput = s.inputNames.first()
                detOutput = s.outputNames.first()
            }
            if (rec == null) {
                val s = open(modelManager.modelFile("ch_PP-OCRv4_rec_infer.onnx").absolutePath)
                rec = s
                recInput = s.inputNames.first()
                recOutput = s.outputNames.first()
            }
            Log.i(TAG, "PP-OCRv4 引擎就绪 det=$detInput/$detOutput rec=$recInput/$recOutput charset=${charset.size}")
        }
    }

    private fun open(path: String): OrtSession {
        val opts = OrtSession.SessionOptions()
        opts.setIntraOpNumThreads(threads)
        return try {
            env.createSession(path, opts)
        } finally {
            try { opts.close() } catch (_: Exception) {}
        }
    }

    /**
     * 端到端识别一张**整屏**位图。调用方负责 `bitmap.recycle()`（本函数不自回收传入图）。
     * 缺模型/推理异常一律降级为空结果、绝不抛（对齐保守回退：识屏失败不影响主流程）。
     */
    /**
     * @param skipTopOverride 覆盖构造时的 [skipTopPx]。框选裁剪图传 0——选区图没有状态栏，
     *   沿用整屏的 skipTopPx 会把选区顶部的文字框当状态栏伪框过滤掉（真机 detBoxes=1 boxes=0）。
     *   用局部参数而非改字段，避免与整屏识屏并发调用串值。
     */
    fun recognize(src: Bitmap, skipTopOverride: Int? = null): OcrPageResult {
        val effectiveSkipTop = skipTopOverride ?: skipTopPx
        var detPre = 0L; var detInfer = 0L; var db = 0L; var recT = 0L; var ctcT = 0L
        try {
            ensureLoaded()
            val srcW = src.width
            val srcH = src.height
            val (rw, rh) = PpOcrMath.detSize(srcW, srcH)

            var t = System.nanoTime()
            val detIn = buildDetInput(src, rw, rh)
            detPre = ms(t)

            t = System.nanoTime()
            val prob = runDet(detIn, rw, rh)
            detInfer = ms(t)

            t = System.nanoTime()
            val post = PpOcrMath.dbBoxes(prob, rw, rh, srcW, srcH)
            db = ms(t)
            val boxes = PpOcrMath.filterBoxes(post.boxes, effectiveSkipTop, minBoxH)

            val lines = ArrayList<String>()
            val items = ArrayList<OcrItem>()
            if (boxes.isNotEmpty()) {
                for (b in boxes) {
                    t = System.nanoTime()
                    val recIn = buildRecInput(src, b)
                    val recW = PpOcrMath.recWidth(b[3] - b[1], b[2] - b[0])
                    val out = runRec(recIn, recW)
                    recT += ms(t)

                    t = System.nanoTime()
                    val line = PpOcrMath.ctcDecode(out.flat, out.t, out.c, charsetFor(out.c))
                    ctcT += ms(t)
                    if (line.isNotBlank()) {
                        lines.add(line)
                        items.add(OcrItem(line, b.copyOf()))
                    }
                }
            }

            Log.d(TAG, "OCR det_pre=${detPre}ms det=${detInfer}ms db=${db}ms rec=${recT}ms ctc=${ctcT}ms " +
                "detBoxes=${post.boxes.size} boxes=${boxes.size} lines=${lines.size} probOn=${post.probOn}")
            return OcrPageResult(lines, items, boxes.isNotEmpty(), post.probOn, boxes.size, detPre, detInfer, db, recT, ctcT, src.width, src.height)
        } catch (e: Throwable) {
            Log.w(TAG, "OCR 识别失败，降级空结果：${e.javaClass.simpleName}: ${e.message}")
            return OcrPageResult(emptyList(), emptyList(), false, 0, 0, detPre, detInfer, db, recT, ctcT)
        }
    }

    private fun ms(start: Long): Long = (System.nanoTime() - start) / 1_000_000L

    // ---- det ----

    /** det 输入：整屏缩到 (rw,rh) 后取 RGB、/255、减均值除标准差；行主序展平 [3, rh, rw]（ch0=R）。 */
    private fun buildDetInput(src: Bitmap, rw: Int, rh: Int): FloatArray {
        val scaled = Bitmap.createScaledBitmap(src, rw, rh, true)
        val n = rw * rh
        val px = IntArray(n)
        scaled.getPixels(px, 0, rw, 0, 0, rw, rh)
        if (scaled !== src) scaled.recycle()
        val out = FloatArray(3 * n)
        for (i in 0 until n) {
            val c = px[i]
            out[i] = (((c shr 16 and 0xFF) / 255f) - PpOcrMath.DET_MEAN[0]) / PpOcrMath.DET_STD[0]
            out[n + i] = (((c shr 8 and 0xFF) / 255f) - PpOcrMath.DET_MEAN[1]) / PpOcrMath.DET_STD[1]
            out[2 * n + i] = (((c and 0xFF) / 255f) - PpOcrMath.DET_MEAN[2]) / PpOcrMath.DET_STD[2]
        }
        return out
    }

    private fun runDet(input: FloatArray, rw: Int, rh: Int): FloatArray {
        val shape = longArrayOf(1, 3, rh.toLong(), rw.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            det!!.run(mapOf(detInput to tensor)).use { res ->
                val v = (res.get(detOutput).orElse(null) as? OnnxTensor) ?: error("det 输出缺失: $detOutput")
                val n = rw * rh
                val out = FloatArray(n)
                val buf = v.floatBuffer
                buf.rewind()
                buf.get(out)
                return out
            }
        }
    }

    // ---- rec ----

    /** rec 输入：按框裁切缩到 (recW,48) 后取 BGR、(v/127.5)-1；行主序展平 [3, 48, recW]（ch0=B）。 */
    private fun buildRecInput(src: Bitmap, box: IntArray): FloatArray {
        val x0 = maxOf(0, box[0])
        val y0 = maxOf(0, box[1])
        val x1 = minOf(src.width, box[2])
        val y1 = minOf(src.height, box[3])
        val bw = maxOf(1, x1 - x0)
        val bh = maxOf(1, y1 - y0)
        val recW = PpOcrMath.recWidth(bh, bw)
        val crop = Bitmap.createBitmap(src, x0, y0, bw, bh)
        val scaled = Bitmap.createScaledBitmap(crop, recW, PpOcrMath.REC_H, true)
        val n = recW * PpOcrMath.REC_H
        val px = IntArray(n)
        scaled.getPixels(px, 0, recW, 0, 0, recW, PpOcrMath.REC_H)
        if (scaled !== crop && scaled !== src) scaled.recycle()
        if (crop !== src) crop.recycle()
        val out = FloatArray(3 * n)
        for (i in 0 until n) {
            val c = px[i]
            val r = ((c shr 16 and 0xFF) / 127.5f) - 1f
            val g = ((c shr 8 and 0xFF) / 127.5f) - 1f
            val b = ((c and 0xFF) / 127.5f) - 1f
            out[i] = b
            out[n + i] = g
            out[2 * n + i] = r
        }
        return out
    }

    private class RecOutput(val flat: FloatArray, val t: Int, val c: Int)

    private fun runRec(input: FloatArray, recW: Int): RecOutput {
        val shape = longArrayOf(1, 3, PpOcrMath.REC_H.toLong(), recW.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            rec!!.run(mapOf(recInput to tensor)).use { res ->
                val v = (res.get(recOutput).orElse(null) as? OnnxTensor) ?: error("rec 输出缺失: $recOutput")
                val s = v.info.shape          // [1, T, C]
                val t = s[1].toInt()
                val c = s[2].toInt()
                val out = FloatArray(t * c)
                val buf = v.floatBuffer
                buf.rewind()
                buf.get(out)
                return RecOutput(out, t, c)
            }
        }
    }

    /**
     * 取与模型类别数 [c] 对齐的字符表。正常 `charset.size == c`（6625）。
     * 不符时告警并按 c 截断/补空串——防御换版后 blank/尾部布局漂移导致越界崩。
     */
    private fun charsetFor(c: Int): Array<String> {
        val base = charset
        if (base.size == c) return base
        Log.w(TAG, "字符表大小 ${base.size} != 模型类别 $c，按 $c 重映射（请核对模型/字典版本）")
        val out = arrayOfNulls<String>(c)
        val n = minOf(base.size, c)
        for (i in 0 until n) out[i] = base[i]
        for (i in n until c) out[i] = ""
        @Suppress("UNCHECKED_CAST")
        return out as Array<String>
    }

    /** 释放 det/rec session 与 native 内存。 */
    fun close() = synchronized(sessionLock) {
        det?.let { try { it.close() } catch (e: Exception) { Log.w(TAG, "关闭 det session 异常", e) } }
        rec?.let { try { it.close() } catch (e: Exception) { Log.w(TAG, "关闭 rec session 异常", e) } }
        det = null
        rec = null
    }

    companion object {
        private const val TAG = "PpOcrEngine"
    }
}
