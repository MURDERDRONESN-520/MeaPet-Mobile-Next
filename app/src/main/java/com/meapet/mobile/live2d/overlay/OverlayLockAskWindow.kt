/*
 * Copyright (c) 2026 FlexiAtom
 *
 * SPDX-License-Identifier: MIT
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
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

package com.meapet.mobile.live2d.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.meapet.mobile.R

/**
 * 「要锁定悬浮窗吗？」询问窗（overlay-touch-lock）：连续 5 次轻触悬浮窗后弹出。
 *
 * 形态照 [OverlayMenuWindow] 的范式：全屏透明遮罩 + 小卡片，纯 View 体系。
 * - 点遮罩任意处 = 取消（遮罩消费该次触摸，不透传给下层应用）；
 * - 卡片窗可聚焦：返回键 = 取消；
 * - 12 秒无操作自动消失（不锁定）。
 *
 * 本窗只负责「问」，落库（setOverlayTouchLocked）与重建窗口由 [FloatingLive2dService] 做。
 */
class OverlayLockAskWindow(
    private val ctx: Context,
    private val onLock: () -> Unit,
    private val onCancel: () -> Unit,
) {
    companion object {
        private const val CORNER_RADIUS_DP = 16
        private const val ASK_TIMEOUT_MS = 12_000L
    }

    private val windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val palette = OverlayPalette.resolve(ctx)
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * density).toInt()

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // 可聚焦：返回键能取消询问；窗内触摸由卡片自己消费
        0,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /** 全屏透明遮罩：点任意空白处取消询问（与菜单窗同一范式，UP 才收起）。 */
    private val scrimView = View(ctx).apply {
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                mainHandler.post {
                    hide()
                    onCancel()
                }
            }
            true
        }
    }

    private val scrimParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private val autoHideRunnable = Runnable { hide() }

    private val card: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(palette.surfaceVariant.withAlpha(0xF2))
            cornerRadius = dp(CORNER_RADIUS_DP).toFloat()
            setStroke(dp(1), palette.onSurface.withAlpha(0x1A))
        }
        elevation = 8f * density
        setPadding(dp(16), dp(14), dp(16), dp(8))
        isFocusableInTouchMode = true
        setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.actionMasked == MotionEvent.ACTION_UP) {
                hide()
                onCancel()
                true
            } else {
                false
            }
        }

        addView(TextView(ctx).apply {
            text = ctx.getString(R.string.overlay_ask_lock_text)
            setTextColor(palette.onSurface)
            textSize = 14f
            maxWidth = dp(264)
            setLineSpacing(0f, 1.2f)
        })

        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
            addView(actionButton(ctx.getString(R.string.overlay_ask_lock_cancel), primary = false) {
                hide()
                onCancel()
            })
            addView(actionButton(ctx.getString(R.string.overlay_ask_lock_confirm), primary = true) {
                hide()
                onLock()
            })
        })
    }

    /** 文字按钮：主按钮填色、次按钮透明底。 */
    private fun actionButton(label: String, primary: Boolean, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            text = label
            textSize = 14f
            isClickable = true
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                if (primary) {
                    setColor(palette.primary)
                } else {
                    setColor(0)
                    setStroke(dp(1), palette.onSurface.withAlpha(0x33))
                }
            }
            setTextColor(if (primary) palette.onPrimary else palette.onSurface)
            setOnClickListener { onClick() }
        }
    }

    /** 是否正在显示。 */
    val isVisible: Boolean get() = card.isAttachedToWindow

    /** 在人物悬浮窗上方显示询问（上方放不下就放下面），并启动自动消失计时。 */
    fun show(anchor: Rect) {
        mainHandler.removeCallbacks(autoHideRunnable)
        if (!scrimView.isAttachedToWindow) {
            try { windowManager.addView(scrimView, scrimParams) } catch (_: Exception) {}
        }
        if (!isVisible) {
            try { windowManager.addView(card, params) } catch (_: Exception) { return }
        }
        place(anchor)
        card.requestFocus()
        mainHandler.postDelayed(autoHideRunnable, ASK_TIMEOUT_MS)
    }

    /** 按锚点定位：水平居中、优先放锚点上方；放不下翻到下方；再夹回屏幕内。 */
    private fun place(anchor: Rect) {
        val dm = ctx.resources.displayMetrics
        card.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val cw = card.measuredWidth
        val ch = card.measuredHeight
        var x = anchor.centerX() - cw / 2
        var y = anchor.top - ch - dp(8)
        if (y < 0) y = (anchor.bottom + dp(8)).coerceAtMost(dm.heightPixels - ch)
        x = x.coerceIn(0, (dm.widthPixels - cw).coerceAtLeast(0))
        y = y.coerceIn(0, (dm.heightPixels - ch).coerceAtLeast(0))
        params.x = x
        params.y = y
        runCatching { windowManager.updateViewLayout(card, params) }
    }

    /** 收起并移除两个窗口（幂等：重复调用安全）。 */
    fun hide() {
        mainHandler.removeCallbacks(autoHideRunnable)
        if (card.isAttachedToWindow) {
            try { windowManager.removeView(card) } catch (_: Exception) {}
        }
        if (scrimView.isAttachedToWindow) {
            try { windowManager.removeView(scrimView) } catch (_: Exception) {}
        }
    }

    /** 换 alpha 通道（与菜单/气泡窗同一份私有定义）。 */
    private fun Int.withAlpha(a: Int): Int = this and 0x00FFFFFF or (a shl 24)
}