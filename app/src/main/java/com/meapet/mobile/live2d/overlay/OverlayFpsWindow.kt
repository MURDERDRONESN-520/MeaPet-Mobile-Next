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

package com.meapet.mobile.live2d.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * fps-overlay-dlc 的**透明 FPS 读数窗**：品红数字显示前台应用实时帧率，可拖曳。
 *
 * - 纯常驻窗、不播淡出动画（规避 WindowManager 根 View 淡出后 removeView 的闪帧坑，
 *   见 OverlayMenuWindow.hide() 的注释）；关闭走 removeViewImmediate 同步移除。
 * - 拖曳用 grabOffset 绝对定位（params = raw - grabOffset，1:1 跟手，同 OverlayInputWindow 小灰条）；
 *   一旦用户拖过，桌宠移动不再强行 reposition（userDragged 标志）。
 * - 截屏识屏前必须 detachForCapture 同步真摘，否则 FPS 数字被 OCR 读回正文。
 */
@SuppressLint("ViewConstructor")
class OverlayFpsWindow(context: Context) {

    companion object {
        private const val TAG = "OverlayFpsWindow"
        private const val GAP_DP = 4f
        private const val TEXT_SP = 20f
        /** 品红：在多数壁纸上都醒目，且不与主题色混。 */
        private const val TEXT_COLOR = 0xFFFF00FF.toInt()
    }

    private val ctx: Context = context
    private val windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())

    private var anchor: Rect? = null
    private var userDragged = false
    private var detachedForCapture = false
    /** 摘除前是否正显示——决定截图后是否挂回（用户主动关的不挂回）。 */
    private var restoreAfterCapture = false

    private var grabOffsetX = 0f
    private var grabOffsetY = 0f

    private val label = TextView(ctx).apply {
        text = "-- FPS"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
        setTextColor(TEXT_COLOR)
        // 不加背景卡片：透明窗，只有品红数字浮在屏上
        setShadowLayer(dp(2).toFloat(), 0f, 0f, Color.BLACK)
        gravity = Gravity.CENTER
    }

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // 不抢焦点；可拖曳 → NOT_TOUCH_MODAL（窗外交互穿透给下层）
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    init {
        // 1:1 跟手拖曳（绝对定位，不用增量 dx——增量会随累计位移越拖越快）
        label.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    grabOffsetX = event.rawX - params.x
                    grabOffsetY = event.rawY - params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    userDragged = true
                    params.x = (event.rawX - grabOffsetX).toInt()
                    params.y = (event.rawY - grabOffsetY).toInt()
                    try { windowManager.updateViewLayout(v, params) } catch (_: Exception) {}
                    true
                }
                else -> false
            }
        }
        label.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
    }

    val isVisible: Boolean get() = label.isAttachedToWindow

    /** 在人物悬浮窗侧面首次显示；已显示则只更新读数。 */
    fun show(anchorRect: Rect) {
        anchor = anchorRect
        restoreAfterCapture = true
        if (!isVisible) {
            try { windowManager.addView(label, params) } catch (e: Exception) {
                Log.w(TAG, "addView failed: ${e.message}")
            }
        }
        place()
    }

    /** 更新读数文字（周期采样调用，主线程）。 */
    fun update(text: String) {
        label.text = text
    }

    /** 桌宠移动跟随定位；用户已手动拖过时不再抢位置。 */
    fun reposition(anchorRect: Rect) {
        anchor = anchorRect
        if (isVisible && !userDragged) place()
    }

    /** 关闭：同步真摘，不播淡出动画。 */
    fun destroy() {
        anchor = null
        restoreAfterCapture = false
        if (isVisible) {
            try { windowManager.removeViewImmediate(label) } catch (_: Exception) {}
        }
    }

    /** 截屏前同步摘除（对齐 FA detachAllForCapture），防数字被 OCR 读回。 */
    fun detachForCapture() {
        if (detachedForCapture) return
        restoreAfterCapture = isVisible
        detachedForCapture = true
        if (isVisible) {
            try { windowManager.removeViewImmediate(label) } catch (_: Exception) {}
        }
    }

    /** 截屏后按摘除前显示态挂回。 */
    fun reattachForCapture() {
        if (!detachedForCapture) return
        detachedForCapture = false
        if (restoreAfterCapture) {
            restoreAfterCapture = false
            if (!isVisible) {
                try { windowManager.addView(label, params) } catch (e: Exception) {
                    Log.w(TAG, "reattach addView failed: ${e.message}")
                }
            }
        }
    }

    private fun place() {
        val a = anchor ?: return
        if (userDragged) return
        val w = label.width
        val h = label.height
        if (w <= 0 || h <= 0) return
        val dm = ctx.resources.displayMetrics
        val gap = dp(GAP_DP)
        val sideRight = a.centerX() < dm.widthPixels / 2
        params.x = if (sideRight) a.right + gap else a.left - w - gap
        params.x = params.x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        params.y = (a.centerY() - h / 2).coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))
        try { windowManager.updateViewLayout(label, params) } catch (_: Exception) {}
    }

    private fun dp(v: Number): Int = (v.toFloat() * density).roundToInt()
}
