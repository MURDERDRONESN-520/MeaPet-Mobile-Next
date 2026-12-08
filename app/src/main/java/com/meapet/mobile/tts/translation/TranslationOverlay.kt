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

package com.meapet.mobile.tts.translation

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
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
    }

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var density = context.resources.displayMetrics.density
    /** 已贴出的窗口（clear 时逐个移除，避免残留）。 */
    private val placed = mutableListOf<Pair<TextView, WindowManager.LayoutParams>>()

    /**
     * 屏幕**物理**像素尺寸（含状态栏/刘海）。[screenW]/[screenH] 是 takeScreenshot 取帧位图尺寸，
     * 两者同为「含状态栏的全屏」坐标系，比例才对得上。绝不能用 displayMetrics.widthPixels/heightPixels
     * ——那是本应用窗口的可用区域（被状态下推、不含状态栏），拿它当分子会把译文整体压偏。
     */
    private fun physicalSize(): Pair<Int, Int> {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    /**
     * 一次切好全量框的预算块（物理像素），与 [allBoxes] 下标一一对应。
     * 调用方在逐框翻译循环前调一次；[addOne] 按 idx 取对应预算块。网格中线切分保证块与块不重叠，
     * 每个块是某框"最多能扩到的区域"，不受其它框实际贴出/扩张影响。
     */
    fun prepare(allBoxes: List<IntArray>, screenW: Int, screenH: Int): List<TranslationLayout.LayoutRect> {
        val (pw, ph) = physicalSize()
        val sx = pw.toFloat() / screenW.toFloat()
        val sy = ph.toFloat() / screenH.toFloat()
        return TranslationLayout.partitionBudgets(allBoxes, sx, sy, pw, ph)
    }

    /** 增量贴一块（逐框译完立即贴，不等全部完成——FA runInPlace 同款即时反馈）。 */
    fun addOne(item: TranslatedItem, screenW: Int, screenH: Int, maxRect: TranslationLayout.LayoutRect) {
        val (pw, ph) = physicalSize()
        val sx = pw.toFloat() / screenW.toFloat()
        val sy = ph.toFloat() / screenH.toFloat()
        val box = TranslationLayout.scaleBox(item.box, sx, sy)
        val result = TranslationLayout.fit(
            item.translated, box, maxRect, density,
            minSp = TranslationLayout.MIN_SP, maxSp = TranslationLayout.MAX_SP,
            padding = TranslationLayout.Padding(dp(8), dp(4)),
        )
        val (view, vp) = render(item.translated, result.rect, result.sp)
        placed.add(view to vp)
        try { wm.addView(view, vp) } catch (e: Exception) { Log.w(TAG, "增量贴译文失败", e) }
    }

    /** 贴译文：items 为逐框翻译结果；screenW/H 为取帧时的屏幕像素尺寸。 */
    fun show(items: List<TranslatedItem>, screenW: Int, screenH: Int, animate: Boolean = true) {
        clear()
        if (items.isEmpty()) return
        val (pw, ph) = physicalSize()
        val sx = pw.toFloat() / screenW.toFloat()
        val sy = ph.toFloat() / screenH.toFloat()

        val allBoxes = items.map { it.box }
        val budgets = TranslationLayout.partitionBudgets(allBoxes, sx, sy, pw, ph)
        val clusters = clusterOverlapping(items, sx, sy)
        var delay = 0L
        clusters.forEach { cluster ->
            // 簇并集（取帧坐标）作为贴回原位的 box
            val unionBox = cluster[0].box.copyOf()
            cluster.drop(1).forEach { item ->
                val b = item.box
                unionBox[0] = min(unionBox[0], b[0]); unionBox[1] = min(unionBox[1], b[1])
                unionBox[2] = max(unionBox[2], b[2]); unionBox[3] = max(unionBox[3], b[3])
            }
            // 簇预算 = 成员预算块的并集（各块本就不重叠，并集仍是连续区域）
            val memberIdx = cluster.map { item -> allBoxes.indexOf(item.box) }
            val maxRect = budgets[memberIdx.first()].let { first ->
                memberIdx.drop(1).fold(first) { acc, i -> acc.union(budgets[i]) }
            }
            val unionPx = TranslationLayout.scaleBox(unionBox, sx, sy)
            val joined = cluster.joinToString("\n") { it.translated }
            val result = TranslationLayout.fit(
                joined, unionPx, maxRect, density,
                minSp = TranslationLayout.MIN_SP, maxSp = TranslationLayout.MAX_SP,
                padding = TranslationLayout.Padding(dp(8), dp(4)),
            )
            val (view, viewParams) = render(joined, result.rect, result.sp)
            placed.add(view to viewParams)
            mainHandler.postDelayed({
                try { wm.addView(view, viewParams) } catch (e: Exception) {
                    Log.w(TAG, "贴译文失败", e)
                }
            }, if (animate) delay else 0L)
            delay += STEP_MS
        }
    }

    fun clear() {
        mainHandler.removeCallbacksAndMessages(null)
        placed.forEach { (view, _) -> try { wm.removeView(view) } catch (_: Exception) {} }
        placed.clear()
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

    /**
     * 纯渲染：按 [TranslationLayout.fit] 算出的矩形与字号造 TextView + 窗口参数。
     * 不再自己做 autoSize——尺寸/字号决策全在 [TranslationLayout] 纯函数里。
     * 注意：窗口 flags / gravity / cutout / 坐标口径是前面已修好的状态栏偏移与闪烁基线，一个字都别动。
     */
    private fun render(
        text: String,
        rect: TranslationLayout.LayoutRect,
        sp: Float,
    ): Pair<TextView, WindowManager.LayoutParams> {
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(Color.rgb(20, 20, 20))
            setBackgroundColor(Color.argb(220, 255, 255, 255))
            setPadding(dp(4), dp(2), dp(4), dp(2))
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        }
        val vp = WindowManager.LayoutParams(
            max(dp(40), rect.width), max(dp(14), rect.height),
            rect.left, rect.top,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // OCR 框坐标基于含状态栏的整屏帧（原点=物理屏顶端）。窗口必须 NO_LIMITS + 刘海 ALWAYS，
            // 否则原点被状态下推一个 status_bar_height，译文整体下移（同项目真机结论，见
            // ScreenRecognitionService.showRegionSelect 注释：单 FLAG_LAYOUT_IN_SCREEN 会被状态下推 52px）。
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                // IN_SCREEN 把原点定到物理屏顶端（忽略状态栏装饰），NO_LIMITS 允许越过状态栏/刘海。
                // 两者缺一不可：只加 NO_LIMITS 时本 MIUI 仍把 y 原点留在状态栏下方，译文整体下移 ~状态栏高。
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        return tv to vp
    }

    private fun dp(v: Int): Int = (v * density).toInt()
}
