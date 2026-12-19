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
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.meapet.mobile.R
import com.meapet.mobile.settings.SettingsKeys
import kotlin.math.roundToInt

/**
 * 悬浮窗模式下的独立输入框悬浮窗。
 *
 * 菜单点击「唤起输入框」后出现在人物悬浮窗正下方（默认），可拖动到任意
 * 位置（底部小灰条：按住拖曳移动、双击关闭）。紧凑小条，不是主界面那种全宽药丸输入栏。
 * 发送后保持打开，便于连续发送多条消息。
 *
 * ## 焦点与键盘
 *
 * 这是全项目**唯一**需要软键盘的悬浮窗，而「能弹键盘」（窗口可聚焦）
 * 与「不挡着别人」（窗口不占焦点）在窗口层面互斥：只要窗口可聚焦，它
 * 就是 display 的焦点窗口，下层应用既拉不起自己的键盘、也收不到返回键。
 *
 * 因此可聚焦不作为窗口的固定属性，而是按用户意图在两种状态间切换
 * （flag 组合见 [OverlayInputFocus]）：
 *
 * - **默认不可聚焦**：键盘、焦点、返回键全归下层应用。
 * - **点输入框 → 取得 IME 资格**：清掉两个阻塞位并 `updateViewLayout`，
 *   等窗口真正拿到焦点后再弹键盘。
 * - **注意力移开 → 立刻归还**：窗外触摸（`ACTION_OUTSIDE`，直接信号）、
 *   窗口失焦、返回键，任一命中即归还；发送后同样归还，等回复期间不再
 *   占着焦点。
 *
 * @param context 上下文（Service 即可）
 * @param onSend 发送回调（文本已 trim 且非空）
 * @param onClose 关闭回调（隐藏输入框）
 */
@SuppressLint("ViewConstructor")
class OverlayInputWindow(
    context: Context,
    private val onSend: (String) -> Unit,
    private val onClose: () -> Unit,
    /** 占位文案里的桌宠名；空 = 回落资源默认「梅尔」。构造期解析（窗口存活不切语言，同文案口径）。 */
    petName: String = "",
    /** fa-asr：按住说话开始/结束回调；为 null 时不显示麦克风按钮（模型未就绪）。 */
    private val onVoiceStart: (() -> Unit)? = null,
    private val onVoiceStop: (() -> Unit)? = null,
    /** fa-asr：模型导入+装载双闸决定麦克风按钮显隐；变化由 setAsrAvailable 动态同步。 */
    private val asrAvailable: Boolean = (onVoiceStart != null && onVoiceStop != null),
) {
    companion object {
        private const val TAG = "OverlayInputWindow"

        // 底部小灰条（overlay-input-bar-redesign，照 FloatingAssistant PanelDragHandle 做法）
        /** 拖曳起始阈值（px²，9px 的平方）：位移不足不算拖，留给双击判定。 */
        private const val DRAG_SLOP_SQ_PX = 81f
        /** 双击间隔（ms）：两次轻点不超过它算双击关闭。 */
        private const val DOUBLE_TAP_TIMEOUT_MS = 300L
        private const val BAR_VISIBLE_DP = 4f     // 可见条高
        private const val BAR_TOUCH_DP = 20f      // 触摸目标高（放大，免得细条点不中）
        private const val HANDLE_BAR_WIDTH_DP = 120f // 灰条可见条宽（居中，人裁 3 倍于初版 40dp）

        /**
         * 取得焦点后的静默期：期间忽略失焦回调。
         *
         * 切 flag 会让 WM 重算焦点，可能先送来一次「还没聚焦就已失焦」的
         * 抖动回调；不设静默期，它会把刚取得的输入态清掉，键盘一闪即收。
         */
        private const val FOCUS_SETTLE_MS = 300L

        /** 等待窗口焦点回调的兜底上限：超时仍未收到就直接试弹一次键盘。 */
        private const val FOCUS_FALLBACK_MS = 400L

        /** 输入条固定宽度，dp（紧凑但够输入）。 */
        private const val BAR_WIDTH_DP = 300f  // 文本框宽度（人裁 2026-11-27 拓宽输入框 260→300dp）

        /** 圆角半径，dp。 */
        private const val CORNER_RADIUS_DP = 20f

        /** 发送按钮直径，dp（主页 40dp 减 4px ≈ 36dp，适配紧凑输入条）。 */
        private const val SEND_BUTTON_DP = 36

        /** 发送图标边长，dp（与主页一致）。 */
        private const val SEND_ICON_DP = 20

        /** 与人物正下方的间距，dp。 */
        private const val GAP_DP = 8f
    }

    private val ctx: Context = context
    // 构造期解析文案（i18n L3 批 B3b）：窗口存活期间切语言不即时刷新，重开才换。
    // 构造期解析文案（i18n L3 批 B3b）：窗口存活期间切语言不即时刷新，重开才换。
    // 占位里的桌宠名随配置；构造方传空（异常路径）时回落默认「梅尔」，别留出「给  发个消息」。
    private val placeholder = ctx.getString(
        R.string.chat_input_placeholder,
        petName.ifBlank { SettingsKeys.Defaults.PET_NAME }
    )
    private val windowManager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private val palette = OverlayPalette.resolve(ctx)
    private val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val editText: FloatingInputEditText
    private val sendButton: ImageButton
    private val micButton: ImageButton
    private val loadingView: ProgressBar
    private val rootView: View

    private val params = WindowManager.LayoutParams(
        dp(BAR_WIDTH_DP),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // 出生即不可聚焦：只有用户真的要输入时才临时取得 IME 资格（见 [acquireFocus]）
        OverlayInputFocus.flagsFor(engaged = false),
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        // 只留 ADJUST_RESIZE。SOFT_INPUT_STATE_ALWAYS_VISIBLE 会让系统在本窗口每次
        // 获得焦点时自行弹键盘，与这里的显式控制打架，也是键盘被别的应用抢走后又
        // 弹回来的来源之一；键盘一律由 [showIme] 驱动。
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    /** 用户是否正处于输入态（窗口可聚焦、能成为输入法目标）。 */
    private var engaged = false

    /**
     * 最近一次取得焦点的时刻，用于过滤切换 flag 引发的假失焦
     * （见 [FOCUS_SETTLE_MS]）。
     */
    private var engagedAt = 0L

    /** 是否正在等待回复（发送中）。 */
    var isSending: Boolean = false
        private set

    // ----- 拖动状态（左侧抓手拖动） -----
    // 底部小灰条拖曳：记录按下时"手指 ↔ 窗口"的抓握偏移，之后绝对定位（窗口跟着手指 1:1）
    private var grabOffsetX = 0f
    private var grabOffsetY = 0f
    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragMoved = false
    private var lastTapUpMs = 0L

    // 文本选择动作按钮（在小灰条左右，选中文字时出现；同窗口内不抢焦点，避免选中态被清）
    private var cutButton: android.widget.TextView? = null
    private var copyButton: android.widget.TextView? = null
    private var selectionStartSnapshot = -1
    private var selectionEndSnapshot = -1

    init {
        // 透明无下划线的输入框，紧凑单行
        editText = FloatingInputEditText(ctx).apply {
            setHint(placeholder)
            setHintTextColor(palette.onSurfaceVariant.withAlpha(0x99))  // ≈ 60% 透明
            setTextColor(palette.onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = null
            // 不再 setSingleLine：那把框锁成永远一行、只能横向滚，长句读不完。
            // 浮动与封顶在 FloatingInputEditText 里做；imeOptions 仍是 SEND，回车照旧发送。
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendIfPossible()
                    true
                } else {
                    false
                }
            }
            // 输入变化时刷新发送钮可用态（与主页的空输入置灰一致）
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) = refreshSendButton()
            })
            // fa-asr 改革补：选中文字后显示小灰条两侧的剪切/复制按钮（同窗口，不抢焦点）
            onSelectionMenuRequested = { selected -> showSelectionMenu(selected) }
            onSelectionCleared = { hideSelectionButtons() }
        }

        loadingView = ProgressBar(ctx).apply {
            visibility = View.GONE
            indeterminateTintList = ColorStateList.valueOf(palette.primary)
        }

        // 圆形主色发送按钮（MDI send 图标）；尺寸/禁用态与主页 ChatInputBar 一致
        // 初始禁用态在 init 末尾统一刷新（editText/sendButton 均就绪后）
        sendButton = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_send)
            contentDescription = ctx.getString(R.string.overlay_cd_send)
            setOnClickListener { sendIfPossible() }
        }

        // fa-asr：按住说话按钮——无条件创建，显隐由 setAsrAvailable 按 DLC 双闸控制
        micButton = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_mic)
            contentDescription = ctx.getString(R.string.overlay_cd_voice_input)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            // 图标内边距减半（8→4dp）：用户报"输入框距右侧按键一字符空隙"，
            // 图标更贴近文字，右侧视觉空隙收窄
            val pad = dp((SEND_BUTTON_DP - SEND_ICON_DP) / 4)
            setPadding(pad, pad, pad, pad)
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        onVoiceStart?.invoke()
                        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        onVoiceStop?.invoke()
                        true
                    }
                    else -> true
                }
            }
        }

        // 发送区：发送按钮 / 加载指示互换；发送图标约束为 20dp 居中（与主页一致）
        val sendContainer = FrameLayout(ctx).apply {
            addView(
                sendButton,
                FrameLayout.LayoutParams(dp(SEND_BUTTON_DP), dp(SEND_BUTTON_DP))
            )
            addView(
                loadingView,
                FrameLayout.LayoutParams(dp(SEND_BUTTON_DP), dp(SEND_BUTTON_DP), Gravity.CENTER)
            )
        }
        sendButton.scaleType = ImageView.ScaleType.CENTER_INSIDE
        sendButton.setPadding(
            dp((SEND_BUTTON_DP - SEND_ICON_DP) / 4), dp((SEND_BUTTON_DP - SEND_ICON_DP) / 4),
            dp((SEND_BUTTON_DP - SEND_ICON_DP) / 4), dp((SEND_BUTTON_DP - SEND_ICON_DP) / 4)
        )

        // fa-asr 改革：底部小灰条（可见 4dp 浅灰短条 / 触摸目标 20dp），
        // 双击=关闭、按住拖曳=移动。移除原左侧 grip 与右侧 close（见 overlay-input-bar-redesign）。
        // 灰条本身是 20dp 高的 FrameLayout（触摸目标），里面居中放 4dp 可见短条。
        val bar = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(palette.onSurfaceVariant.withAlpha(0x80)) // 半透明中性灰
                cornerRadius = dp(2).toFloat()
            }
        }
        val dragHandle = FrameLayout(ctx).apply {
            contentDescription = ctx.getString(R.string.overlay_cd_drag)
            addView(bar, FrameLayout.LayoutParams(dp(HANDLE_BAR_WIDTH_DP), dp(BAR_VISIBLE_DP), Gravity.CENTER))
            setOnTouchListener { _, event -> handleDrag(event) }
        }

        // 紧凑输入条：抓手 + 输入框 + 发送 + 关闭
        //
        // 根视图负责「用户意图」的采集，这是整套焦点归还机制的入口：
        // 窗口失焦与返回键都不一定可靠（见各自的注释），而窗外触摸通报是直接信号。
        rootView = object : LinearLayout(ctx) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    // 用户点了窗口外的任何地方 → 注意力已移开，立刻归还 IME 资格，
                    // 让那一下点击落到的应用能正常拉起自己的键盘。
                    MotionEvent.ACTION_OUTSIDE -> releaseFocus("touch outside")
                    // 点了输入框 → 取得 IME 资格。发送中 EditText 已禁用，不取得。
                    MotionEvent.ACTION_DOWN ->
                        if (!engaged && !isSending && hitEditText(event.rawX, event.rawY)) {
                            acquireFocus("tap on input")
                        }
                    else -> Unit
                }
                // 必须继续下发：取得/归还焦点是副作用，事件本身还要照常走视图树
                return super.dispatchTouchEvent(event)
            }

            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (hasWindowFocus) {
                    // 焦点真正到手之后才弹键盘。早于此刻调 showSoftInput，请求者还不是
                    // 当前焦点窗口，会被 IMMS 拒绝，并可能让键盘先被收起再被别的应用拉起
                    // ——那正是「键盘闪一下、却仍指向别的应用」的来源。
                    if (engaged) showIme()
                } else if (engaged && SystemClock.uptimeMillis() - engagedAt > FOCUS_SETTLE_MS) {
                    // 失焦即归还。静默期用来滤掉切 flag 时 WM 重算焦点产生的抖动回调。
                    releaseFocus("window focus lost")
                }
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                // 键盘收起按钮发出的返回键：DOWN 一定先落到本窗口，而 UP 会被 IME
                // 自己消费掉收起键盘（或迟到时 engaged 已变）。旧实现只等 UP 才归还焦点，
                // 于是「点软键盘收起按钮」这一次返回被直接丢掉——键盘收了，焦点却仍在悬浮窗。
                // 改在 DOWN 即归还焦点；同一次按键的 UP 也吞掉，避免孤立 UP 落到下层应用。
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_DOWN && engaged) {
                        releaseFocus("back key (down)")
                        return true
                    }
                    if (event.action == KeyEvent.ACTION_UP && !engaged) {
                        // 归还焦点后到来的配对 UP：吞掉，防止下层应用收到孤立 UP
                        return true
                    }
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            // fa-asr 改革：竖向 = 输入行 + 底部小灰条（原两端 grip/close 移除）
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(palette.surfaceVariant.withAlpha(0xF2))
                cornerRadius = dp(CORNER_RADIUS_DP).toFloat()
                setStroke(dp(1), palette.onSurface.withAlpha(0x1A))
            }
            elevation = 8f * density
            // 收紧文本框内边距：上 6→2dp（去掉"距上沿半字符空隙"），其余保持紧凑
            setPadding(dp(6), dp(2), dp(2), dp(2))
            // 输入行（横向）：输入框 + 麦克风 + 发送
            val inputRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(editText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(micButton, LinearLayout.LayoutParams(dp(SEND_BUTTON_DP), dp(SEND_BUTTON_DP)))
                addView(sendContainer, LinearLayout.LayoutParams(dp(SEND_BUTTON_DP), dp(SEND_BUTTON_DP)))
            }
            addView(inputRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // 底部区（FrameLayout）：中间小灰条 + 选中文字时左右浮现剪切/复制按钮
            val bottomBar = FrameLayout(ctx).apply {
                // 小灰条居中（触摸目标 20dp，可见条 4dp）
                addView(dragHandle, FrameLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(BAR_TOUCH_DP), Gravity.CENTER))
                // 左：剪切
                cutButton = android.widget.TextView(ctx).apply {
                    text = ctx.getString(android.R.string.cut)
                    setTextColor(palette.primary)
                    textSize = 13f
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    background = GradientDrawable().apply {
                        setColor(palette.surfaceVariant)
                        cornerRadius = dp(6).toFloat()
                    }
                    visibility = View.GONE
                    setOnClickListener { applySelection(cut = true) }
                }
                // 右：复制
                copyButton = android.widget.TextView(ctx).apply {
                    text = ctx.getString(android.R.string.copy)
                    setTextColor(palette.primary)
                    textSize = 13f
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    background = GradientDrawable().apply {
                        setColor(palette.surfaceVariant)
                        cornerRadius = dp(6).toFloat()
                    }
                    visibility = View.GONE
                    setOnClickListener { applySelection(cut = false) }
                }
                addView(cutButton, FrameLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(BAR_TOUCH_DP), Gravity.START or Gravity.CENTER_VERTICAL))
                addView(copyButton, FrameLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(BAR_TOUCH_DP), Gravity.END or Gravity.CENTER_VERTICAL))
            }
            addView(bottomBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(BAR_TOUCH_DP)))
        }

        // 初始禁用态刷新（此刻 editText 与 sendButton 均已就绪）
        refreshSendButton()
        // fa-asr：麦克风按钮初值（构造后调用方还会按状态流动态 setAsrAvailable）
        setAsrAvailable(asrAvailable)
    }

    /** 是否已显示在屏幕上。 */
    val isVisible: Boolean get() = rootView.isAttachedToWindow

    /** 显示输入框：默认出现在人物正下方，并弹软键盘。 */
    fun show(anchor: Rect) {
        if (isVisible) return
        val dm = ctx.resources.displayMetrics
        // 默认位置：人物正下方（贴近人物，便于连续交流），钳制在屏内
        params.x = anchor.left.coerceIn(0, (dm.widthPixels - params.width).coerceAtLeast(0))
        params.y = (anchor.bottom + dp(GAP_DP)).coerceIn(0, (dm.heightPixels - params.height).coerceAtLeast(0))
        // 菜单里点「唤起输入框」= 用户明确要打字：带着可聚焦 flag 一次 addView 到位，
        // 首次显示不经过 updateViewLayout，也就没有 flag 抖动。
        engaged = true
        engagedAt = SystemClock.uptimeMillis()
        params.flags = OverlayInputFocus.flagsFor(engaged = true)
        try { windowManager.addView(rootView, params) } catch (e: Exception) {
            Log.w(TAG, "Failed to show input window: ${e.message}")
            engaged = false
            return
        }
        // 键盘**不**在这里弹：等窗口真正拿到焦点（[onWindowFocusChanged]）再调
        // showSoftInput，早调会被 IMMS 拒绝。这里只补一个超时兜底，防止焦点回调没来。
        mainHandler.postDelayed({
            if (engaged && isVisible) {
                Log.d(TAG, "focus callback timed out, try ime directly")
                showIme()
            }
        }, FOCUS_FALLBACK_MS)
        Log.d(TAG, "show: attached, awaiting window focus")
    }

    /** 隐藏输入框（收起键盘、归还焦点并移除窗口）。 */
    fun hide() {
        mainHandler.removeCallbacksAndMessages(null)
        hideSelectionButtons()
        engaged = false
        hideIme()
        if (isVisible) {
            try { windowManager.removeView(rootView) } catch (_: Exception) {}
        }
        Log.d(TAG, "hide")
    }

    /** 清空已输入的文字。 */
    fun clearText() {
        editText.setText("")
        refreshSendButton()
    }

    /**
     * 外部文字注入（系统气泡「和 MeaPet 说说」）：仅在输入框为空时写入，返回 true。
     * 已有草稿时返回 false，由调用方决定如何兜底（对齐主界面"保住两头"口径）。
     */
    fun setIfEmpty(text: String): Boolean {
        if (editText.text?.isNotEmpty() == true) return false
        editText.setText(text)
        editText.setSelection(text.length)
        refreshSendButton()
        return true
    }

    /**
     * 切换发送中状态：禁用编辑并显示加载指示；发送后输入框保持打开，以便
     * 连续发送（产品决定）。
     *
     * 发送即归还焦点：等回复期间不再占着 IME 资格，否则用户这时切到别的应用，
     * 那边会拉不起自己的键盘。
     */
    fun setSending(sending: Boolean) {
        isSending = sending
        editText.isEnabled = !sending
        sendButton.isEnabled = !sending
        sendButton.visibility = if (sending) View.GONE else View.VISIBLE
        loadingView.visibility = if (sending) View.VISIBLE else View.GONE
        if (sending) releaseFocus("send started")
        // 回复到达时不自动弹键盘：等待期间用户可能已经切走，替它弹出来会盖在别的应用
        // 上。要继续输入，点一下输入框即可（见 [rootView] 的 dispatchTouchEvent）。
    }

    /**
     * fa-asr：按模型导入 + 装载双闸动态显隐「按住说话」按钮。
     * 用 visibility 切换而非 addView/removeView——避免与输入框焦点、触摸分发打架（同 [setSending] 口径）。
     */
    fun setAsrAvailable(available: Boolean) {
        // 无语音回调的窗（系统气泡注入路径）即便 DLC 就绪也不显示——显示了也点不动
        val show = available && onVoiceStart != null && onVoiceStop != null
        micButton.visibility = if (show) View.VISIBLE else View.GONE
    }

    /**
     * fa-asr：按住说话期间把输入框 hint **整条**换掉（人裁 2026-12-15，asr-press-capture-first-feedback）。
     * 采音期「正在录音」、松手后装载/解码期「识别中」、其余回默认占位（带桌宠名那条）。
     * 变色类反馈已判死——「变色，还全被手指挡住了，不可能看见的」：变色处正是按住的 micButton 本体。
     * 输入框本体照可用（不换 isEnabled、不变暗、不吞点击）；换的只是 hint 文案。
     */
    fun setAsrPhase(phase: com.meapet.mobile.asr.AsrController.State) {
        val next = when (phase) {
            is com.meapet.mobile.asr.AsrController.State.Listening ->
                ctx.getString(R.string.chat_input_recording)
            is com.meapet.mobile.asr.AsrController.State.Recognizing ->
                ctx.getString(R.string.chat_input_recognizing)
            else -> placeholder
        }
        if (editText.hint != next) editText.setHint(next)
    }

    // ================ 内部 ================

    /**
     * 底部小灰条手势：
     * - 按住拖曳 = **绝对定位**：记录按下时"手指 ↔ 窗口"的抓握偏移，之后
     *   `params = 当前手指位置 - grabOffset`，窗口相对手指永远固定、1:1 跟手。
     *   踩坑（2026-11-27 人报"灵敏度超高"）：初版每帧把"相对 DOWN 的累计位移"
     *   直接加到 params 上（params += dx），10 帧走 100px 会累加成 550px——
     *   这就是"用了乘法"的错觉根因。绝对定位从数学上根除。
     * - 双击 = 关闭输入框（人裁：去除关闭按钮后，双击是唯一关闭手势）。
     */
    private fun handleDrag(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStartRawX = event.rawX
                dragStartRawY = event.rawY
                grabOffsetX = event.rawX - params.x
                grabOffsetY = event.rawY - params.y
                dragMoved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - dragStartRawX
                val dy = event.rawY - dragStartRawY
                if (!dragMoved && dx * dx + dy * dy < DRAG_SLOP_SQ_PX) return true
                dragMoved = true
                val dm = ctx.resources.displayMetrics
                // 绝对定位：窗口 = 手指 - 抓握偏移（1:1，无累加、无放大）
                params.x = (event.rawX - grabOffsetX).toInt()
                    .coerceIn(0, (dm.widthPixels - params.width).coerceAtLeast(0))
                params.y = (event.rawY - grabOffsetY).toInt()
                    .coerceIn(0, (dm.heightPixels - params.height).coerceAtLeast(0))
                try { windowManager.updateViewLayout(rootView, params) } catch (_: Exception) {}
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragMoved) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastTapUpMs <= DOUBLE_TAP_TIMEOUT_MS) {
                        onClose()   // 双击关闭
                        lastTapUpMs = 0L
                    } else {
                        lastTapUpMs = now
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
            else -> return false
        }
    }

    /**
     * 取得 IME 资格：清掉两个阻塞位并 `updateViewLayout`。
     * 键盘不在这里弹——窗口焦点到手后由 [onWindowFocusChanged] 触发 [showIme]。
     */
    private fun acquireFocus(reason: String) {
        if (engaged) return
        engaged = true
        engagedAt = SystemClock.uptimeMillis()
        applyFlags()
        Log.d(TAG, "acquire focus ($reason)")
    }

    /** 归还 IME 资格：立刻不可聚焦，把键盘和焦点一并让给下层应用。 */
    private fun releaseFocus(reason: String) {
        if (!engaged) return
        engaged = false
        hideIme()
        editText.clearFocus()
        applyFlags()
        Log.d(TAG, "release focus ($reason)")
    }

    /**
     * 把 [engaged] 落到窗口 flag 上。
     * flag 未变时直接返回：多余的 `updateViewLayout` 会白发一次重排，导致闪烁。
     */
    private fun applyFlags() {
        val flags = OverlayInputFocus.flagsFor(engaged)
        if (params.flags == flags) return
        params.flags = flags
        if (!isVisible) return
        try {
            windowManager.updateViewLayout(rootView, params)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout failed: ${e.message}")
        }
    }

    /**
     * 弹软键盘。
     *
     * 两道前置条件缺一不可：窗口是当前焦点窗口（否则 IMMS 会拒绝），且
     * `requestFocus` 真的把焦点交给了输入框（窗口不可聚焦时它会失败）。
     */
    private fun showIme() {
        if (!isVisible || !engaged) return
        if (!rootView.hasWindowFocus()) {
            Log.d(TAG, "showIme skipped: window holds no focus")
            return
        }
        if (!editText.requestFocus()) {
            Log.d(TAG, "showIme skipped: editText refused focus")
            return
        }
        try {
            imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        } catch (e: Exception) {
            Log.w(TAG, "showSoftInput failed: ${e.message}")
        }
    }

    private fun hideIme() {
        try {
            imm.hideSoftInputFromWindow(editText.windowToken, 0)
        } catch (_: Exception) {}
    }

    /**
     * 触摸点（屏幕坐标）是否落在输入框内。
     * 窗口内坐标不可用：事件可能来自窗口之外。
     */
    private fun hitEditText(rawX: Float, rawY: Float): Boolean {
        if (editText.width == 0 || editText.height == 0) return false
        val loc = IntArray(2)
        editText.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX < loc[0] + editText.width &&
            rawY >= loc[1] && rawY < loc[1] + editText.height
    }

    private fun sendIfPossible() {
        if (isSending) return
        val text = editText.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        onSend(text)
    }

    /**
     * 依据输入框是否为空刷新发送钮的可用态与配色，与主页 ChatInputBar 一致：
     * 可用 = 实色 primary 圆 + onPrimary 图标；禁用 = 40% 透明。
     */
    private fun refreshSendButton() {
        val hasText = !editText.text.isNullOrBlank()
        sendButton.isEnabled = hasText
        val alpha = if (hasText) 1f else 0.4f
        sendButton.background = oval(withAlpha(palette.primary, alpha))
        // 用 imageTintList（SRC_IN 准确上色）而非 setColorFilter（SRC_ATOP 相乘发灰）
        sendButton.imageTintList = ColorStateList.valueOf(withAlpha(palette.onPrimary, alpha))
    }

    /**
     * 选中文字后的动作按钮（fa-asr 改革补）：悬浮窗是 TYPE_APPLICATION_OVERLAY，
     * 系统 ActionMode 浮层挂不到非 Activity 窗口 token →"能选中高亮但不弹菜单"。
     * 早期用 PopupWindow 弹气泡，但 PopupWindow 抢焦点 → EditText 失焦 → 选中态被清，
     * 点复制时复制不到东西。改为在小灰条左右内嵌"剪切/复制"按钮——同窗口 View 树，
     * 不抢焦点，选中态保留；点完隐藏（人裁 2026-11-27）。
     */
    private fun showSelectionMenu(selected: String) {
        if (selected.isEmpty()) return
        val s = editText.selectionStart
        val e = editText.selectionEnd
        if (s == e || s < 0 || e > editText.length()) return
        selectionStartSnapshot = s
        selectionEndSnapshot = e
        cutButton?.visibility = View.VISIBLE
        copyButton?.visibility = View.VISIBLE
    }

    /** 执行剪切/复制：用快照位置（按钮点击可能让 EditText 失焦，实时 selection 不可靠）。 */
    private fun applySelection(cut: Boolean) {
        val s = selectionStartSnapshot
        val e = selectionEndSnapshot
        if (s < 0 || e <= s || e > editText.length()) {
            hideSelectionButtons(); return
        }
        val selected = editText.text?.subSequence(s, e)?.toString().orEmpty()
        val clip = android.content.ClipData.newPlainText("MeaPet selection", selected)
        (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager)?.setPrimaryClip(clip)
        if (cut) {
            editText.text?.delete(s, e)
            editText.setSelection(s)
        }
        hideSelectionButtons()
    }

    private fun hideSelectionButtons() {
        cutButton?.visibility = View.GONE
        copyButton?.visibility = View.GONE
        selectionStartSnapshot = -1
        selectionEndSnapshot = -1
    }

    /** 颜色整体缩放 alpha（0~1），用于禁用态配色。 */
    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (android.graphics.Color.alpha(color) * alpha).roundToInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun oval(color: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            setShape(GradientDrawable.OVAL)
            cornerRadius = dp(SEND_BUTTON_DP).toFloat() / 2f
        }

    private fun dp(v: Number): Int = (v.toFloat() * density).roundToInt()

    private fun Int.withAlpha(a: Int): Int = this and 0x00FFFFFF or (a shl 24)
}

/**
 * 悬浮窗输入框：随内容浮动的多行框（人 2026-11-05 裁「最多 3.5 行」，2026-11-06 补上露顶的账）。
 *
 * 旧版是 `setSingleLine(true)` + 固定 40dp 高，两个毛病长在同一处：一句话折不下只能横向滚，
 * 而 `background = null` 把平台默认内边距一起摘掉之后，首行 line box 顶到 y=0——CJK 走
 * Noto/DroidSansFallback 那类回退字体，**墨迹上沿高于排版用的 `fontMetrics.top`**，
 * 高出那几像素正好没地方去，看着就是"中文顶部被裁"。
 *
 * 量级要说准：14sp 的 line box ≈ 37px，而框是 80px（40dp @320dpi），空隙全在**下面**——
 * 所以"框高 1.5 行、默认滚到底、只剩半行提示"这个形状在代码里撑不住；真被切的是 line box
 * 之上那几个 px 的墨迹，**远小于半行**（半行 ≈ 18px）。治法也不是加高，而是**给上沿留量**：
 * 上下各 [PAD_DP] 内边距，首行不再贴 y=0。
 *
 * 高度：最小整行 + 上下内边距（单行时整条 bar 仍是 40dp 那档外观，与改动前一致），
 * 随内容长高，封顶 [MAX_LINES_FRACTION] 行**文字高**，再多就在框内纵向滚。
 */
private class FloatingInputEditText(context: Context) : EditText(context) {

    /**
     * fa-asr 改革补：选中文字后请求弹出文本选择菜单。
     * 悬浮窗是 TYPE_APPLICATION_OVERLAY，系统 ActionMode 浮层挂不到非 Activity 窗口 token，
     * 所以"能选中高亮但不弹菜单"——改由宿主弹自绘菜单（含 PROCESS_TEXT 项）。
     */
    var onSelectionMenuRequested: ((selectedText: String) -> Unit)? = null
    /** 选中被清空时通知宿主隐藏动作按钮（避免按钮残留）。 */
    var onSelectionCleared: (() -> Unit)? = null

    init {
        maxLines = MAX_LINES_FRACTION.toInt() + 1
        // 关掉字体额外上下留白：includeFontPadding=true 会在 PAD_DP 之上再叠半行留白，
        // 正是"文字距框上沿半字符、下沿近一字符"的来源（人 2026-11-27 报）。
        // 配合 PAD_DP 保留少量防裁切量，CJK 墨迹上沿不会被切。
        includeFontPadding = false
        // 关掉横向滚动 → 按宽度折行。SDK 暴露的是单参版（双参那支是 @hide），
        // 行数由上面的 maxLines 管；不关的话 EditText 仍可能走单行 boring 布局。
        setHorizontallyScrolling(false)
        val pad = (PAD_DP * resources.displayMetrics.density).roundToInt()
        setPadding(paddingLeft, pad, paddingRight, pad)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val limit = (lineHeight * MAX_LINES_FRACTION).roundToInt() + paddingTop + paddingBottom
        if (measuredHeight > limit) setMeasuredDimension(measuredWidth, limit)
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (selStart == selEnd) {
            removeCallbacks(showMenuRunnable)
            onSelectionCleared?.invoke()
            return
        }
        if (onSelectionMenuRequested == null) return
        // 去掉 pending 再 post：拖选过程中 selection 连续变化，只认"停手后"那一次
        removeCallbacks(showMenuRunnable)
        postDelayed(showMenuRunnable, 200L)
    }

    private val showMenuRunnable = Runnable {
        val start = selectionStart
        val end = selectionEnd
        if (start != end && start >= 0 && end <= length()) {
            onSelectionMenuRequested?.invoke(text.subSequence(start, end).toString())
        }
    }

    companion object {
        /** 封顶行数：3.5 是**文字行**的 3.5，多出的半行故意留着——露出下一行的头，让人知道还能滚。 */
        private const val MAX_LINES_FRACTION = 3.5f

        /**
         * 上下内边距（dp）：保留少量防 CJK 墨迹裁切的量即可。
         * 从 10dp 降到 4dp（人 2026-11-27 报空隙过大）；配合 includeFontPadding=false
         * 去掉字体额外留白，文本框变矮。
         */
        private const val PAD_DP = 4f
    }
}
