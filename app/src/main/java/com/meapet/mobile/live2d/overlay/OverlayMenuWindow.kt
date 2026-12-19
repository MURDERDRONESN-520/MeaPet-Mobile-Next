/*
 * Copyright (c) 2026 llz121517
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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.meapet.mobile.R
import kotlin.math.roundToInt

/**
 * 悬浮窗模式下的独立菜单悬浮窗。
 *
 * 平时隐藏，双击人物悬浮窗唤起，无操作 [AUTO_HIDE_MS] 后自动隐藏。
 * 紧凑竖排小面板，贴着人物悬浮窗的侧面（离屏幕较远的一侧）。
 * 图标为黑白线条矢量（运行时按 onSurface 染色，随明暗主题反色）：
 * - 关闭悬浮窗 / 唤起输入 / 锁定·解锁 / 透明度
 *
 * @param context 上下文（Service 即可）
 * @param onCloseOverlay 关闭悬浮窗回调（停止整个前台服务）
 * @param onOpenInput 唤起输入框回调
 * @param isLocked 当前是否处于锁定态（用于切换菜单项图标与文案）
 * @param onToggleLock 点击锁定/解锁项回调（切换锁定态）
 * @param onOpenAlpha 点击透明度项回调（打开透明度调节面板）
 * @param onTriggerScreenRecognition 点击「识屏」项回调（即时读取当前屏幕文字并回应）
 */
@SuppressLint("ViewConstructor")
class OverlayMenuWindow(
    context: Context,
    private val onCloseOverlay: () -> Unit,
    private val onOpenInput: () -> Unit,
    private val isLocked: () -> Boolean,
    private val onToggleLock: () -> Unit,
    private val onOpenAlpha: () -> Unit,
    private val onTriggerScreenRecognition: () -> Unit,
    /** 小工具能力点击分发（id → 动作）。这一组的显隐绑功能开关 `TOOLBOX_ENABLED`（见 [setToolboxAvailable]）。 */
    private val onToolboxAction: (String) -> Unit = {},
    /**
     * 真正关闭菜单时回调（幂等闸之后，每条关闭路径都会走）：服务侧借此取消待执行的
     * pendingShowMenu——快速连击时残留的延迟 show 会在关闭后把菜单拉回，造成随机闪现。
     */
    private val onHidden: () -> Unit = {},
) {
    companion object {
        private const val TAG = "OverlayMenuWindow"

        /** 无操作多少毫秒后自动隐藏。 */
        private const val AUTO_HIDE_MS = 5000L

        /** 与人物悬浮窗之间的间距，dp。 */
        private const val GAP_DP = 4f

        /** 面板圆角半径，dp。 */
        private const val CORNER_RADIUS_DP = 14f

        /** 每行高度，dp。 */
        private const val ITEM_HEIGHT_DP = 34f
    }

    private val ctx: Context = context
    // 菜单文案在构造时解析（i18n L3 批 B3b）：窗口存活期间切语言不会即时刷新，
    // 重开悬浮窗才换——记入人测卡与证据的"构造期取文案"限制。
    private val closeOverlayLabel = ctx.getString(R.string.overlay_menu_close)
    private val openInputLabel = ctx.getString(R.string.overlay_menu_open_input)
    private val lockedLabel = ctx.getString(R.string.overlay_menu_unlock)
    private val unlockedLabel = ctx.getString(R.string.overlay_menu_lock)
    private val alphaLabel = ctx.getString(R.string.overlay_menu_alpha)
    private val screenRecognitionLabel = ctx.getString(R.string.settings_page_screen_recognition)
    private val toolboxLabel = ctx.getString(R.string.overlay_menu_toolbox)
    private val windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val palette = OverlayPalette.resolve(ctx)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val rootView: LinearLayout
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // 不抢焦点但可点击；窗外交互仍可穿透给下层应用
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    /** 全屏透明遮罩：菜单弹出期间点击任意空白处自动关闭。 */
    private val scrimView = View(ctx).apply {
        // 不画任何内容；命中触摸即收起菜单（消费该次触摸，不透传给下层）。
        // 只在 ACTION_UP 收起：原实现对每个 ACTION（DOWN/MOVE/UP…）都 post 一次 hide，
        // 一次点击排 10+ 个 hide（真机日志实测 22:11:50.640 同一毫秒 10 次），
        // 与幂等闸/淡出动画交错是随机闪现的嫌疑源。延迟到分发结束后再移除，避免移除自身窗崩溃。
        setOnTouchListener { _, event ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                mainHandler.post { hide() }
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

    /** 当前锚点（人物悬浮窗矩形）；null 表示尚未定位。 */
    private var anchor: Rect? = null

    /** 是否处于"显示中"状态。 */
    private var showing = false

    /**
     * 是否正在淡出（hide 的 200ms 动画期间 view 仍 attached）。
     * 幂等闸：任一关闭路径（点菜单项/遮罩/自动隐藏/destroy）重复调 hide 时直接返回，
     * 不再 cancel+重播动画——否则每次重复调用都会让菜单"消失两次"地闪一下。
     */
    private var hiding = false

    /** 截屏排除期间是否为摘除而移除了窗口（区别于用户主动 hide 的淡出）。 */
    private var detachedForCapture = false
    /** 摘除前菜单是否显示中——决定截图后是否挂回（用户主动关的不挂回，自动识屏时开着的挂回）。 */
    private var restoreAfterCapture = false

    private val autoHideRunnable = Runnable { hide() }

    /** 锁定行的图标/文案视图引用（点击切换后就地刷新，不关菜单）。 */
    private var lockIconView: ImageView? = null
    private var lockLabelView: TextView? = null

    /** 小工具折叠行与其子项视图（点击就地展开/收起，不关菜单）。 */
    private var toolboxRow: LinearLayout? = null
    private var toolboxExpanded = false
    private val toolboxChildViews = mutableListOf<View>()
    /** 当前可用的小工具 id（开关开 ∧ 模型就绪）；没开启的功能不进菜单。null=未初始化（全显）。 */
    private var toolboxAvailableIds: Set<String>? = null

    init {
        rootView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            // 紧凑圆角卡片（无尾巴），与主界面同源的表面色
            background = GradientDrawable().apply {
                setColor(palette.surfaceVariant.withAlpha(0xF2))
                cornerRadius = dp(CORNER_RADIUS_DP).toFloat()
                setStroke(dp(1), palette.onSurface.withAlpha(0x1A))
            }
            elevation = 8f * density
            setPadding(dp(6), dp(4), dp(6), dp(4))
            // 触摸面板任意处重置自动隐藏定时器（返回 false 让事件继续传给子项）
            setOnTouchListener { _, _ ->
                resetAutoHide()
                false
            }
            addView(menuItemRow(R.drawable.ic_close, closeOverlayLabel) {
                hide()
                onCloseOverlay()
            })
            addView(menuItemRow(R.drawable.ic_overlay_input, openInputLabel) {
                hide()
                onOpenInput()
            })
            // 锁定/解锁：切换后不关菜单，仅就地刷新图标与文案，便于看到状态变化
            val lockRow = menuItemRow(
                if (isLocked()) R.drawable.ic_overlay_unlock else R.drawable.ic_overlay_lock,
                if (isLocked()) lockedLabel else unlockedLabel
            ) {
                onToggleLock()
                refreshLockRow()
                resetAutoHide()
            }
            lockIconView = lockRow.getChildAt(0) as ImageView
            lockLabelView = lockRow.getChildAt(1) as TextView
            addView(lockRow)
            // 透明度：关掉菜单，打开独立的透明度调节面板（滑杆实时调人物透明度）
            addView(menuItemRow(R.drawable.ic_settings_opacity, alphaLabel) {
                hide()
                onOpenAlpha()
            })
            // 识屏：关掉菜单，即时读取当前前台屏幕文字并让桌宠回应
            addView(menuItemRow(R.drawable.ic_settings_screen, screenRecognitionLabel) {
                hide()
                onTriggerScreenRecognition()
            })
            // 小工具：常态折叠合集（人裁 2026-11-26）；这一组的显隐绑功能开关 TOOLBOX_ENABLED
            // （人裁 2026-12-15，见 setToolboxAvailable；五项内置、不靠导入/声明存在）。
            // 点击就地展开/收起子项、不关菜单（与锁定行的就地刷新同范式）。
            toolboxRow = menuItemRow(R.drawable.ic_toolbox, toolboxLabel) {
                toolboxExpanded = !toolboxExpanded
                refreshToolboxChildren()
                resetAutoHide()
            }.also { addView(it) }
        }
        // WRAP_CONTENT 首次布局完才有实测宽高，统一在布局变化时重新定位
        rootView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
    }

    /** 是否已显示在屏幕上。 */
    val isVisible: Boolean get() = rootView.isAttachedToWindow

    /** 在人物悬浮窗侧面显示菜单并启动自动隐藏计时。 */
    fun show(anchorRect: Rect) {
        anchor = anchorRect
        showing = true
        hiding = false   // 重新打开：解除上一次淡出的幂等闸
        resetToolboxChildren()
        // 先加全屏遮罩，再加菜单面板 → 菜单在上，遮罩兜住面板外的点击
        if (!scrimView.isAttachedToWindow) {
            try { windowManager.addView(scrimView, scrimParams) } catch (_: Exception) {}
        }
        // 不播入场动画：曾用 0.85+透明起步 + post 延迟动画，真机出现"缩小淡出后突然变大凝实再消失"
        // 的闪现（入场动画在关闭时序里被重播）。直接设终值，对齐 FA 的"开合无中间态"原则。
        rootView.animate().cancel()
        rootView.scaleX = 1f
        rootView.scaleY = 1f
        rootView.alpha = 1f
        rootView.visibility = View.VISIBLE   // 复位 hide 里设的 INVISIBLE
        if (!isVisible) {
            try { windowManager.addView(rootView, params) } catch (e: Exception) {
                Log.w(TAG, "Failed to show menu window: ${e.message}")
            }
        }
        place()
        resetAutoHide()
    }

    /**
     * 隐藏菜单（同时移除遮罩）：退场播放中心缩放 + 淡出动画，播完再移除窗口。
     *
     * ## ⚠️ 抄这个实现前必读：WindowManager 根 View 淡出后 removeView 会闪一帧
     *
     * 现象：菜单淡出到几乎消失 → **突然满不透明闪一帧** → 消失。真机反复开关可稳定复现。
     *
     * 根因（社区已知坑，非本项目特有）：
     * 1. `ViewPropertyAnimator` 把 alpha=0 写进 View 的**同一次帧回调**里就触发 `withEndAction`，
     *    但那一帧还没上屏（待绘制）。此时紧接 `removeView` → `ViewRootImpl.doDie()` →
     *    `relayoutWindow`/`destroySurface`，会驱动一次**带旧 alpha 的重绘** → 满 alpha 闪一帧。
     * 2. `removeView()`（非 immediate）在无 Activity 归属的 `TYPE_APPLICATION_OVERLAY` 上偶发
     *    "窗体泄漏、系统补救时闪一下"（HintPopupWindow Issue #1 实测）。
     * 3. hackbod（Android 框架作者）权威提示：**不要对 addView 到 WindowManager 的根 View 做 View 动画**——
     *    根 View 是窗口锚点、恒等于窗口大小，会被强制重排/重绘（SO#6839683）。
     *
     * 以下做法**都无效**，别再试（本项目逐一试过并排除）：
     * - 单独 `setVisibility(GONE/INVISIBLE)`：窗口根 View 的 visibility 不影响 surface 合成；
     * - 去掉入场动画 / 加幂等闸 / 清 pendingShowMenu 竞态 / 状态机串行化：这些都只作用于
     *   "是否被 show"，而闪现是**淡出末帧与 removeView 的绘制时序**问题，与 show 无关。
     *
     * 修法（下面 endAction 四步，缺一不可）：
     * 1. 显式 `alpha=0f` + `visibility=INVISIBLE`：钉死终值，防被任何路径重置回满 alpha；
     * 2. `postOnAnimation` 嵌套**两帧**：让 alpha=0 那一帧真正合成上屏；
     * 3. 两帧后才 `removeViewImmediate`：跳过异步退出动画路径，消除窗体泄漏补救闪；
     * 4. `hiding` 闸到真正移除后才释放。
     * 另：`show()` 必须复位 `visibility=VISIBLE`、并 `animate().cancel()` 清残留动画。
     *
     * 终极方案（本实现未采用，供参考）：改用 `LayoutParams.windowAnimations` 让 WMS 做整窗动画，
     * alpha 走 SurfaceControl.Transaction 而非 View 绘制，从结构上无此竞态，但只能整窗、粒度粗。
     *
     * 定位手法：录屏 → ffmpeg 抽帧 → Python 帧差，可见"淡出到 1 → 跳回 14 一帧 → 消失"的曲线。
     */
    fun hide() {
        // 幂等闸：淡出中重复调用直接返回，不 cancel+重播动画（否则菜单"消失两次"地闪）。
        if (hiding) return
        hiding = true
        onHidden()   // 通知服务侧取消 pendingShowMenu（防快速连击时残留 show 拉回菜单）
        mainHandler.removeCallbacks(autoHideRunnable)
        showing = false
        // 遮罩不参与动画，立即移除（它正在拦截触摸）
        if (scrimView.isAttachedToWindow) {
            try { windowManager.removeView(scrimView) } catch (_: Exception) {}
        }
        if (isVisible) {
            rootView.pivotX = rootView.width / 2f
            rootView.pivotY = rootView.height / 2f
            rootView.animate().cancel()
            rootView.animate()
                .scaleX(0.85f).scaleY(0.85f).alpha(0f)
                .setDuration(200)
                .withEndAction {
                    // 下面四步是"消除淡出末帧闪现"的关键，抄走时请原样保留顺序与两帧嵌套：
                    // ① 钉死终值：endAction 触发时 alpha=0 那帧还没上屏，显式再设一次防被重置回满 alpha。
                    rootView.alpha = 0f
                    rootView.visibility = View.INVISIBLE
                    // ② 等两帧：让 alpha=0 的透明帧真正合成上屏（一帧不够，多刷新率/合成滞后需两帧）。
                    rootView.postOnAnimation {
                        rootView.postOnAnimation {
                            // ③ 同步移除：removeViewImmediate 跳过异步退出动画，避免窗体泄漏补救闪。
                            if (rootView.isAttachedToWindow) {
                                try { windowManager.removeViewImmediate(rootView) } catch (_: Exception) {}
                            }
                            // ④ 移除后才释放幂等闸，杜绝淡出中重复 hide 重播动画。
                            hiding = false
                        }
                    }
                }
                .start()
        } else {
            hiding = false   // 菜单 view 没挂上（遮罩可能挂了）：闸立即释放，下次 show 不受阻
        }
    }

    /**
     * 截屏排除：同步摘除菜单 + 遮罩（对齐 FA `detachAllForCapture`）。
     *
     * 关键区别：[hide] 是 200ms 异步淡出动画，动画期间 `rootView` 仍 attached，
     * `takeScreenshot` 会把它拍进源图 → OCR 把菜单文字当屏上正文（翻译实测出现 "xClose floating"）。
     * 这里 `removeViewImmediate` 真拆 surface layer，截屏前必须同步完成。
     * 记录 [restoreAfterCapture]：用户主动关的（showing=false）不挂回，自动识屏时开着的挂回。
     */
    fun detachForCapture() {
        if (detachedForCapture) return
        restoreAfterCapture = showing
        showing = false
        hiding = false   // 同步摘除后淡出动画无意义，释放幂等闸（否则 cancel 后 hiding 卡 true）
        mainHandler.removeCallbacks(autoHideRunnable)
        rootView.animate().cancel()
        if (scrimView.isAttachedToWindow) {
            try { windowManager.removeViewImmediate(scrimView) } catch (_: Exception) {}
        }
        if (rootView.isAttachedToWindow) {
            try { windowManager.removeViewImmediate(rootView) } catch (_: Exception) {}
        }
        detachedForCapture = true
    }

    /** 截屏后复原：仅当摘除前菜单正显示才挂回（不打断用户已主动关闭的菜单）。 */
    fun reattachForCapture() {
        if (!detachedForCapture) return
        detachedForCapture = false
        if (restoreAfterCapture) {
            restoreAfterCapture = false
            anchor?.let { show(it) }
        }
    }

    /** 人物悬浮窗移动后跟随定位。 */
    fun reposition(anchorRect: Rect) {
        anchor = anchorRect
        if (isVisible) place()
    }

    /** 释放窗口（等同 hide 并清除锚点）。 */
    fun destroy() {
        anchor = null
        hide()
    }

    // ================ 定位 ================

    private fun place() {
        val a = anchor ?: return
        // 淡出/截屏摘除期间不再 updateViewLayout：它会打断 alpha/scale 动画，
        // 在部分 ROM 上让菜单"消失后又闪现"。反正马上移除，位置此时无意义。
        if (hiding || detachedForCapture) return
        val w = rootView.width
        val h = rootView.height
        if (w <= 0 || h <= 0) return
        // 中心缩放动画的锚点
        rootView.pivotX = w / 2f
        rootView.pivotY = h / 2f
        val dm = rootView.resources.displayMetrics
        val gap = dp(GAP_DP)

        // 贴着人物侧面：人物偏左 → 面板在右；人物偏右 → 面板在左
        val sideRight = a.centerX() < dm.widthPixels / 2
        params.x = if (sideRight) a.right + gap else a.left - w - gap
        params.x = params.x.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
        // 垂直与人物中心对齐，钳制在屏内
        params.y = (a.centerY() - h / 2).coerceIn(0, (dm.heightPixels - h).coerceAtLeast(0))

        try { windowManager.updateViewLayout(rootView, params) } catch (_: Exception) {}
    }

    private fun resetAutoHide() {
        mainHandler.removeCallbacks(autoHideRunnable)
        mainHandler.postDelayed(autoHideRunnable, AUTO_HIDE_MS)
    }

    /** 依据当前锁定态刷新锁定行的图标与文案。 */
    private fun refreshLockRow() {
        val locked = isLocked()
        lockIconView?.setImageResource(if (locked) R.drawable.ic_overlay_unlock else R.drawable.ic_overlay_lock)
        lockLabelView?.text = if (locked) lockedLabel else unlockedLabel
    }

    /**
     * show() 时收起小工具组（每次开菜单都从折叠态开始）。
     *
     * 这一组**不靠导入、不靠声明**存在（dlc-as-plain-import 步 6：五项能力内置进
     * CapabilityRegistry，「导入声明包 + 拨装载开关」判死）；它的显绑功能开关
     * `TOOLBOX_ENABLED`（人裁 2026-12-15「Toolbox 需要允许是否启用功能」，见 [setToolboxAvailable]）。
     * 开着时恒在，点了跑不跑由各能力自己的前置条件决定，跑不了给回执（见 FloatingLive2dService）。
     */
    private fun resetToolboxChildren() {
        toolboxExpanded = false
        toolboxChildViews.forEach { rootView.removeView(it) }
        toolboxChildViews.clear()
    }

    /**
     * 「小工具」折叠组显隐绑功能开关 `TOOLBOX_ENABLED`（人裁 2026-12-15，与
     * `OverlayInputWindow.setAsrAvailable` 同口径：功能开关关 ⇒ 入口隐藏是合法的）。
     * 关时顺带收起已展开的子项。子项不单独判断——整组在不在由这一处决定。
     */
    fun setToolboxAvailable(available: Boolean) {
        toolboxRow?.visibility = if (available) View.VISIBLE else View.GONE
        if (!available) resetToolboxChildren()
    }

    /**
     * 更新「当前可用的小工具」集合：每项开关开 ∧（依赖模型的）模型已导入才进菜单。
     * 没开启的功能不该显示（人裁 2026-12-15）。若正展开则就地重建子项。
     */
    fun setToolboxItemsAvailable(ids: Set<String>) {
        toolboxAvailableIds = ids
        if (toolboxExpanded) refreshToolboxChildren()
    }

    /** 点击小工具行：就地展开/收起子项（不关菜单，与锁定行同范式）。 */
    private fun refreshToolboxChildren() {
        toolboxChildViews.forEach { rootView.removeView(it) }
        toolboxChildViews.clear()
        if (!toolboxExpanded) return
        // 插在小工具行之后：先找到它的 index
        val row = toolboxRow ?: return
        val rowIndex = rootView.indexOfChild(row)
        com.meapet.mobile.screen.dlc.CapabilityRegistry.toolboxEntries
            .filter { com.meapet.mobile.screen.dlc.ToolboxCapabilities.labelResOf(it.id) != null }
            .filter { id -> toolboxAvailableIds?.contains(id.id) ?: true }
            .forEachIndexed { offset, entry ->
                val label = ctx.getString(com.meapet.mobile.screen.dlc.ToolboxCapabilities.labelResOf(entry.id)!!)
                // 子项无图标（人裁 2026-11-26）：纯文字 + 缩进，视觉上归属小工具行
                val child = menuTextRow(label) {
                    hide()
                    onToolboxAction(entry.id)
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(12)
                }
                rootView.addView(child, rowIndex + 1 + offset)
                toolboxChildViews.add(child)
            }
    }

    // ================ 视图构建 ================

    private fun menuItemRow(iconRes: Int, label: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(8), 0, dp(8), 0)
            // 按压水波纹反馈（行背景，不影响面板卡片背景）
            val outValue = TypedValue()
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            setOnClickListener { onClick() }

            addView(
                ImageView(ctx).apply {
                    setImageResource(iconRes)
                    // 黑白线条矢量按 onSurface 染色，随明暗主题反色保证可读
                    setColorFilter(palette.onSurface)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                },
                LinearLayout.LayoutParams(dp(20), dp(20))
            )
            addView(
                TextView(ctx).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(palette.onSurface)
                    gravity = Gravity.CENTER_VERTICAL
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(8) }
            )
            // MATCH_PARENT：卡片宽度由最宽那一行定，行本身只按文字那么宽的话，
            // 「锁定」「透明度」右边那一段看着是菜单、点上去不响应（用户 2026-11-05 报"依旧有看起来像触摸区的非触摸区"）。
            // 上一轮修的是主界面的下拉菜单，是同一个病形的另一处。
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ITEM_HEIGHT_DP)
            )
        }

    /** 无图标的文字行（小工具子项专用：人裁子菜单不加图标）。 */
    private fun menuTextRow(label: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(8), 0, dp(8), 0)
            val outValue = TypedValue()
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            setOnClickListener { onClick() }
            addView(
                TextView(ctx).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(palette.onSurface)
                    gravity = Gravity.CENTER_VERTICAL
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = dp(28) } // 对齐带图标行的文字起点（20dp 图标 + 8dp 间距）
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(ITEM_HEIGHT_DP)
            )
        }

    private fun dp(v: Number): Int = (v.toFloat() * density).roundToInt()

    /** 替换颜色最高位 alpha 通道。 */
    private fun Int.withAlpha(a: Int): Int = this and 0x00FFFFFF or (a shl 24)
}
