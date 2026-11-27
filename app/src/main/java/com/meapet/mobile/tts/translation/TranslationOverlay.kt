package com.meapet.mobile.tts.translation

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/** 一条逐框翻译结果（原文 + 译文 + 原框屏幕坐标 [x1,y1,x2,y2]）。 */
data class TranslatedItem(val text: String, val translated: String, val box: IntArray)

/**
 * 整屏翻译的**译文贴图覆盖层**（对齐 FA CaptureStateRouter.runInPlace 的做法）。
 *
 * 全屏透明、完全 touch 穿透的 TYPE_APPLICATION_OVERLAY；按 OCR 框坐标把译文贴回原位：
 * - 单框（原文行互不重叠）→ 贴回原框；
 * - 多框重叠簇 → 合并成一段、占并集矩形、字号 autoSize 缩到放得下；
 * - 逐块 40ms 形成"依次贴上"观感；clear() 清上一轮。
 *
 * 注意：本层是纯呈现，不持有翻译引擎；翻译由调用方逐框短段完成后喂进来。
 */
class TranslationOverlay(private val context: Context) {

    companion object {
        private const val TAG = "TranslationOverlay"
        private const val STEP_MS = 40L
        private const val MIN_SP = 8f
        private const val MAX_SP = 18f
    }

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var added = false
    private var density = context.resources.displayMetrics.density

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /** 贴译文：items 为逐框翻译结果；screenW/H 为取帧时的屏幕像素尺寸。 */
    fun show(items: List<TranslatedItem>, screenW: Int, screenH: Int, animate: Boolean = true) {
        clear()
        if (items.isEmpty()) return
        val sx = context.resources.displayMetrics.widthPixels.toFloat() / screenW.toFloat()
        val sy = context.resources.displayMetrics.heightPixels.toFloat() / screenH.toFloat()
        ensureAdded()

        val clusters = clusterOverlapping(items, sx, sy)
        var delay = 0L
        clusters.forEach { cluster ->
            val (view, viewParams) = buildClusterView(cluster, sx, sy)
            mainHandler.postDelayed({
                if (!added) return@postDelayed
                try { wm.addView(view, viewParams) } catch (e: Exception) {
                    Log.w(TAG, "贴译文失败", e)
                }
            }, if (animate) delay else 0L)
            delay += STEP_MS
        }
    }

    private fun ensureAdded() {
        if (added) return
        try { wm.addView(root, params); added = true }
        catch (e: Exception) { Log.w(TAG, "浮层添加失败", e) }
    }

    fun clear() {
        mainHandler.removeCallbacksAndMessages(null)
        if (added) {
            try { wm.removeView(root) } catch (_: Exception) {}
            added = false
        }
    }

    /** 重叠框聚成簇（IoU>0.15，照 FA 聚类阈值；单框簇保持独立）。 */
    private fun clusterOverlapping(
        items: List<TranslatedItem>, sx: Float, sy: Float,
    ): List<List<TranslatedItem>> {
        val rects = items.map { item ->
            val b = item.box
            Rect((b[0] * sx).toInt(), (b[1] * sy).toInt(), (b[2] * sx).toInt(), (b[3] * sy).toInt())
        }
        val parent = IntArray(items.size) { it }
        fun find(start: Int): Int {
            var r = start
            while (parent[r] != r) r = parent[r]
            var x = start
            while (parent[x] != x) { val n = parent[x]; parent[x] = r; x = n }
            return r
        }
        for (i in items.indices) for (j in i + 1 until items.size) {
            if (Rect.intersects(rects[i], rects[j])) {
                val inter = Rect(rects[i]); inter.intersect(rects[j])
                val interArea = max(0, inter.width() * inter.height()).toFloat()
                val minArea = min(rects[i].width() * rects[i].height(), rects[j].width() * rects[j].height()).toFloat()
                if (minArea > 0 && interArea / minArea > 0.15f) {
                    val ri = find(i); val rj = find(j)
                    if (ri != rj) parent[max(ri, rj)] = min(ri, rj)
                }
            }
        }
        return items.indices.groupBy { find(it) }.values.map { idxs -> idxs.map { items[it] } }
    }

    private fun buildClusterView(cluster: List<TranslatedItem>, sx: Float, sy: Float): Pair<TextView, WindowManager.LayoutParams> {
        val rects = cluster.map { item ->
            val b = item.box
            Rect((b[0] * sx).toInt(), (b[1] * sy).toInt(), (b[2] * sx).toInt(), (b[3] * sy).toInt())
        }
        val union = Rect(rects.first())
        rects.drop(1).forEach { union.union(it) }
        val text = cluster.joinToString("\n") { it.translated }
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(Color.rgb(20, 20, 20))
            setBackgroundColor(Color.argb(220, 255, 255, 255))
            setPadding(dp(4), dp(2), dp(4), dp(2))
            gravity = Gravity.CENTER_VERTICAL
        }
        // autoSize：从 MAX_SP 往下试，直到文本估算高度放得下并集
        val availH = max(dp(14), union.height())
        var sp = MAX_SP
        while (sp > MIN_SP) {
            val lines = estimateLines(text, union.width(), sp * density)
            if (lines * sp * density * 1.2f <= availH) break
            sp -= 1f
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        val vp = WindowManager.LayoutParams(
            max(dp(40), union.width()), availH,
            union.left, union.top,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        return tv to vp
    }

    /** 粗估行数（按平均字宽折行），够 autoSize 用；不追求精确。 */
    private fun estimateLines(text: String, widthPx: Int, textSizePx: Float): Int {
        val avgChar = max(1f, textSizePx * 0.9f)
        val perLine = max(1, (widthPx / avgChar).toInt())
        return text.split('\n').sumOf { max(1, (it.length + perLine - 1) / perLine) }
    }

    private fun dp(v: Int): Int = (v * density).toInt()
}
