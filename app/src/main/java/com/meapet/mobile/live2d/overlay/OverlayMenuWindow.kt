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
 * @param onEnableAccessibility 点击「启动无障碍」项回调（经 Shizuku 代启/补绑识屏无障碍服务）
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
    private val onEnableAccessibility: () -> Unit,
    private val onScreenTranslate: () -> Unit = {},
    /** 小工具行是否可见（读 settingsManager 的 imported && enabled；显隐在 show() 时动态判）。 */
    private val toolboxVisible: () -> Boolean = { false },
    /** 小工具能力点击分发（id → 动作）。 */
    private val onToolboxAction: (String) -> Unit = {},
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
    private val screenTranslateLabel = ctx.getString(R.string.overlay_menu_screen_translate)
    private val enableA11yLabel = ctx.getString(R.string.overlay_menu_enable_accessibility)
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
        // 延迟到触摸分发结束后再移除，避免在事件分发中移除自身窗口导致崩溃。
        setOnTouchListener { _, _ ->
            mainHandler.post { hide() }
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

    /** 是否处于"显示中"状态（入场动画为 post 延迟执行，用此标记避免被 hide 打断后仍播放）。 */
    private var showing = false

    private val autoHideRunnable = Runnable { hide() }

    /** 锁定行的图标/文案视图引用（点击切换后就地刷新，不关菜单）。 */
    private var lockIconView: ImageView? = null
    private var lockLabelView: TextView? = null

    /** 小工具折叠行与其子项视图（点击就地展开/收起，不关菜单）。 */
    private var toolboxRow: LinearLayout? = null
    private var toolboxExpanded = false
    private val toolboxChildViews = mutableListOf<View>()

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
            // 整屏翻译：关掉菜单，截图取文→端侧翻译→气泡展示译文（fa-screen-translate）
            addView(menuItemRow(R.drawable.ic_settings_voice, screenTranslateLabel) {
                hide()
                onScreenTranslate()
            })
            // 启动无障碍：关掉菜单，经 Shizuku 代启/补绑识屏无障碍服务（Shizuku 不可用与否由回调给气泡反馈）
            addView(menuItemRow(R.drawable.ic_settings_screen, enableA11yLabel) {
                hide()
                onEnableAccessibility()
            })
            // 小工具：常态折叠合集（人裁 2026-11-26）。显隐在 show() 时按两态动态判；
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
        refreshToolboxVisibility()
        // 先加全屏遮罩，再加菜单面板 → 菜单在上，遮罩兜住面板外的点击
        if (!scrimView.isAttachedToWindow) {
            try { windowManager.addView(scrimView, scrimParams) } catch (_: Exception) {}
        }
        if (!isVisible) {
            // 入场初值：0.85 中心缩放 + 透明（对齐关于卡片动画）
            rootView.scaleX = 0.85f
            rootView.scaleY = 0.85f
            rootView.alpha = 0f
            try { windowManager.addView(rootView, params) } catch (e: Exception) {
                Log.w(TAG, "Failed to show menu window: ${e.message}")
            }
        }
        place()
        // 等布局完成拿到真实宽高（pivot 居中）再播入场动画
        rootView.post {
            if (showing && rootView.isAttachedToWindow) {
                rootView.pivotX = rootView.width / 2f
                rootView.pivotY = rootView.height / 2f
                rootView.animate().cancel()
                rootView.animate()
                    .scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(200)
                    .start()
            }
        }
        resetAutoHide()
    }

    /** 隐藏菜单（同时移除遮罩）：退场播放中心缩放 + 淡出动画，播完再移除窗口。 */
    fun hide() {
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
                    if (rootView.isAttachedToWindow) {
                        try { windowManager.removeView(rootView) } catch (_: Exception) {}
                    }
                }
                .start()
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
     * show() 时按两态决定小工具行显隐：导入 + 启用 + 有可见能力才出现（能力两态）。
     * 显隐动态判（真值在 DataStore/能力表，构造时未必就绪），且收起展开态。
     */
    private fun refreshToolboxVisibility() {
        val row = toolboxRow ?: return
        toolboxExpanded = false
        toolboxChildViews.forEach { rootView.removeView(it) }
        toolboxChildViews.clear()
        val visible = com.meapet.mobile.screen.dlc.CapabilityRegistry.dlcEntries
            .any { it.visibleInUi && com.meapet.mobile.screen.dlc.ToolboxCapabilities.labelResOf(it.id) != null }
        row.visibility = if (toolboxVisible() && visible) View.VISIBLE else View.GONE
    }

    /** 点击小工具行：就地展开/收起子项（不关菜单，与锁定行同范式）。 */
    private fun refreshToolboxChildren() {
        toolboxChildViews.forEach { rootView.removeView(it) }
        toolboxChildViews.clear()
        if (!toolboxExpanded) return
        // 插在小工具行之后：先找到它的 index
        val row = toolboxRow ?: return
        val rowIndex = rootView.indexOfChild(row)
        com.meapet.mobile.screen.dlc.CapabilityRegistry.dlcEntries
            .filter { it.visibleInUi && com.meapet.mobile.screen.dlc.ToolboxCapabilities.labelResOf(it.id) != null }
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
