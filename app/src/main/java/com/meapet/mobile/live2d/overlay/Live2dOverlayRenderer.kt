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

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.meapet.mobile.live2d.PetFiles
import com.meapet.mobile.live2d.PetFormReload
import com.meapet.mobile.live2d.PortraitFit
import com.meapet.mobile.live2d.core.PetRenderBackend
import com.meapet.mobile.live2d.core.PetTexturePresenter
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * 悬浮窗 GLSurfaceView 渲染器（Live2D 模型 + 透明背景）。
 *
 * 从 [FloatingLive2dService] 抽出独立，避免 Service 类膨胀。
 * 统一后端（live2d-ayagmi-migration）：模型帧取自 [PetRenderBackend]（与主界面同一个
 * 进程级后端），本类只做悬浮窗自己的事——内容框适配、覆盖探针、alpha 合成、窗口边框。
 * 通过回调解耦：
 * - [isShuttingDown]：GL 线程每帧检查，服务关闭时立刻停止绘制（防竞态崩溃）；
 * - [onLoadFailed]：模型加载失败后由 Service 停掉自身（主线程回调）。
 *
 * @param isShuttingDown 服务是否正在关闭（@Volatile，GL 线程读取）
 * @param onLoadFailed 模型加载失败后的收尾回调（主线程调用）
 * @param onModelAspect 画布宽高比（w/h）——窗口要按它定形状，不能写死 150/218
 * @param contentPadPx 内容框四周留白基数（px，由 8dp 换算）；实际 pad 取 `max(基数, 2×实测振幅)`
 * @param onContentBox 内容框量测完成后的回调（**GL 线程**发出，接收方须自己回主线程）：
 *   建议窗口尺寸（内容框 + 2×pad）、内容中心在旧窗口里的像素位置、换算好的 clip 内容框
 * @param probeEnabled 内容框探针是否启用（overlay-pinch-zoom-gone）：仅首次初始化为 true，
 *   之后三件已回填 spec、窗口/立绘归落盘值与手势，探针不再跑（避免每次开窗 8s 采样期）。
 */
class Live2dOverlayRenderer(
    private val isShuttingDown: () -> Boolean,
    private val onLoadFailed: () -> Unit,
    private val onModelAspect: (Float) -> Unit = {},
    private val contentPadPx: Int = 0,
    /** 边框线宽（px，由服务按密度换算）。 */
    private val boundsThicknessPx: Int = 4,
    /** 编辑模式四角手柄的边长（px，由服务按密度换算）；<=0 = 不画手柄。 */
    private val editHandleSizePx: Int = 0,
    private val probeEnabled: Boolean = true,
    private val onContentBox:
        (w: Int, h: Int, centerX: Int, centerY: Int, padPx: Int, units: OverlayContentFit.Units) -> Unit =
        { _, _, _, _, _, _ -> }
) : GLSurfaceView.Renderer {

    /** 后端帧的 GL 呈现器（本窗口的 EGL 上下文内资源，surface 重建即换）。 */
    private var presenter = PetTexturePresenter()
    private var winWidth = 0
    private var winHeight = 0
    private val portrait = com.meapet.mobile.live2d.PortraitRenderer()
    private var reportedAspect: Float? = null

    /** 绘制目标（clip 单位）；null = 还没量，按整张画布铺窗。GL 线程读写。 */
    private var fitRect: OverlayContentFit.Units? = null

    /** 上一帧实际用的 projection，px→clip 反解要沿它走（layout 平移自动吸收在内）。 */
    private var lastProjection: OverlayContentFit.Projection? = null

    /**
     * 立绘的绝对尺度（每 clip 单位多少像素）。>0 = 按矩形画（窗口只是命中区，可裁可留白）；
     * 0 = 退回 [OverlayContentFit.fit]，内容铺满窗口。由服务按「立绘高 dp」算好投过来。
     */
    @Volatile
    private var artPxPerUnit = 0f

    /**
     * PNG 立绘的绝对高（px），由服务按「立绘高 dp」直接换算投过来
     * （overlay-form-switch-and-png-path）。与 [artPxPerUnit] 分开：PNG 没有 clip 单位空间，
     * 不吃探针换算，dp→px 一步到位。
     */
    @Volatile
    private var pngArtPx = 0f

    private var probe = OverlayCoverageProbe(onResult = ::applyMeasurement)

    /** 首帧请求过后端加载；此后只等终态（成功上屏 / 失败报给 Service）。GL 线程读写。 */
    private var loadRequested = false

    /**
     * 捏合期间画出窗口边框（GL 线程读，主线程经 queueEvent 写）。
     *
     * 窗口本身全透明，不画边框就是在捏一个看不见的框——人提的原话。
     * 两指与三指都显：两指捏的是立绘，那条边正好是「角色长过矩形就会被裁」的裁切线。
     */
    @Volatile
    private var showBounds = false

    /**
     * 边框要按**窗口**的尺寸画，不是按 surface 缓冲的尺寸。
     *
     * 快速缩小窗时缓冲会滞后一两帧：窗已经变小，缓冲还是旧的大尺寸，
     * 按缓冲描边就画到窗口外面去了（人报现场「三指缩小窗口时速度过快会导致部分品红色边框
     * 暂时超出窗口外」）。这里由服务在每次改窗后投来真值，描边再夹进缓冲范围内。
     */
    @Volatile
    private var boundsW = 0

    @Volatile
    private var boundsH = 0

    /** 投递窗口真实尺寸（GL 线程消费）。 */
    fun setBoundsSize(w: Int, h: Int) {
        boundsW = w
        boundsH = h
    }

    /** 设置是否画窗口边框（GL 线程投递）。 */
    fun setShowBounds(show: Boolean) {
        showBounds = show
    }

    @Volatile
    private var showEditHandles = false

    /** 设置是否画编辑模式的四角手柄（GL 线程投递，overlay-edit-mode）。 */
    fun setEditHandles(show: Boolean) {
        showEditHandles = show
    }

    /**
     * 编辑模式的四角手柄：四个白色小方块钉在窗口四角（overlay-edit-mode）。
     * 与 [drawWindowBounds] 同一套 scissor+clear 画法；在边框之后调用，压在线上更醒目。
     */
    private fun drawEditHandles() {
        if (editHandleSizePx <= 0) return
        val w = minOf(if (boundsW > 0) boundsW else winWidth, winWidth)
        val h = minOf(if (boundsH > 0) boundsH else winHeight, winHeight)
        if (w <= 0 || h <= 0) return
        val s = editHandleSizePx.coerceAtMost(minOf(w, h) / 3)
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        // GL 原点在左下：左下、右下、左上、右上
        GLES20.glScissor(0, 0, s, s)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glScissor(w - s, 0, s, s)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glScissor(0, h - s, s, s)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glScissor(w - s, h - s, s, s)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, w, h)
    }

    /**
     * 用「裁剪框 + 清屏」描四条边。
     *
     * **必须开 GL_SCISSOR_TEST**：`glClear` 不受 `glViewport` 限制，只受裁剪框限制。
     * 上一版只换了视口就 clear，四次各刷整张缓冲——结果不是边框而是把窗口涂满品红，
     * 连模型一起洗掉（人报「不是边框，而是品红涂满窗口」）。
     *
     * 必须在 [OverlayCoverageProbe.step] 之后调用——探针读回的是 alpha，
     * 边框要是先进了缓冲，量测会把这几像素的描边当成立绘的一部分。
     */
    private fun drawWindowBounds(thicknessPx: Int) {
        // 窗口真值优先；没投来过（或还没缩窗）就用缓冲尺寸。两值取小，保证不越出缓冲。
        val w = minOf(if (boundsW > 0) boundsW else winWidth, winWidth)
        val h = minOf(if (boundsH > 0) boundsH else winHeight, winHeight)
        if (w <= 0 || h <= 0) return
        val t = thicknessPx.coerceAtLeast(1).coerceAtMost(minOf(w, h) / 2)
        GLES20.glClearColor(1f, 0.42f, 0.84f, 1f)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        // GL 原点在左下；四条带：下、上、左、右
        GLES20.glScissor(0, 0, w, t)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glScissor(0, h - t, w, t)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glScissor(0, 0, t, h)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glScissor(w - t, 0, t, h)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(0, 0, w, h)
    }

    /**
     * 悬浮窗整体不透明度（0.0~1.0）。
     *
     * 主线程写入（透明度滑杆回调），GL 线程在 onDrawFrame 每帧读取。
     * 不透时直接按原样绘制；需要透明度时先由 [alphaCompositor] 把模型画进离屏目标、
     * 再整幅乘 alpha 合成（逐层乘 alpha 会让半透明图层叠加处——嘴部内腔、腮红、
     * 阴影等——比其它部位更实），离屏不可用时才回退到逐层乘 alpha。
     */
    @Volatile
    private var opacity = 1f

    private val alphaCompositor = OverlayAlphaCompositor(TAG)

    /** 设置悬浮窗整体不透明度（0.0~1.0，主线程调用）。 */
    fun setOpacity(alpha: Float) {
        opacity = alpha.coerceIn(0f, 1f)
    }

    /**
     * 释放本窗口的模型帧资源（纹理/program）。
     * 只用于**服务销毁**（[FloatingLive2dService] 在 onPause 前经 GL 线程调用）——
     * 切形象路径绝不能调它：纹理是每帧覆写的上传容器、与模型无关，删掉会把 textureId
     * 置 0，下一帧 upload 绑到默认纹理对象、wrap 退回 GL_REPEAT，导致三段叠影。
     */
    fun releaseModel() {
        presenter.release()
    }

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        Log.d(TAG, "Overlay onSurfaceCreated")

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glEnable(GLES20.GL_BLEND)
        // premultiplied 混合（口径同 Live2dDelegate.onSurfaceCreated，后端帧已预乘）
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        // surface 重建时旧 GL 上下文已销毁（纹理/shader 随之作废），换一份 presenter
        presenter = PetTexturePresenter().also { it.onContextCreated() }
        // 这里**不**重置探针与内容框：EGL 上下文重建（如切后台）时窗口尺寸没变，
        // 内容框是 clip 单位的量、与 surface 无关，重测反而会在已缩小的窗里量到 frac≈1，
        // 把角色留在缩小后的尺度上。只有换形象才作废（见 onDrawFrame 的 PetFormReload 分支）。
        portrait.reset()
        alphaCompositor.onContextCreated()
    }

    override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        winWidth = width
        winHeight = height
        Log.d(TAG, "Overlay onSurfaceChanged: ${width}x$height")
    }

    override fun onDrawFrame(unused: GL10?) {
        try {
            // 服务正在关闭时不执行任何 GL 操作，防止竞态崩溃
            if (isShuttingDown()) return

            // 用户切换了形象：后端按新来源重载，探针重新量一遍。
            // 与主界面 Live2dDelegate 的 consumeMain 分支对齐——**不删 presenter 纹理**：
            // 那是每帧覆写的上传容器、与模型无关。旧实现在此调 presenter.release() 把
            // textureId 置 0，下一帧 upload() 便 glBindTexture(0) 绑到默认纹理对象、wrap
            // 退回 GL 默认 GL_REPEAT；windowUv 的 v 跨度越出 [0,1] 时越界段折回重复采样，
            // 症状即「切形象后进悬浮窗，立绘变成腿脚/全身/上身三段」。主界面不删纹理、
            // 从无此问题，正是这条差异的反证。纹理只在 GL 上下文销毁时由系统回收。
            if (PetFormReload.consumeOverlay()) {
                portrait.reset()
                reportedAspect = null
                // 换形象 = 换几何：旧内容框作废，探针重新量一遍
                fitRect = null
                lastProjection = null
                probe = OverlayCoverageProbe(onResult = ::applyMeasurement)
                loadRequested = false
            }

            // 静态立绘形象：不取后端模型，画一张图并把比例报给窗口
            PetFiles.imageFile()?.let { imagePath ->
                portrait.desiredPath = imagePath
                // overlay-form-switch-and-png-path：PNG 对齐 Live2D 的悬浮窗尺寸语义（人 2026-12-21 裁）。
                // artPxPerUnit > 0 = 立绘按绝对高画、中心钉窗中心、越窗被裁（与 fixedScale 同语义，
                // 两指捏/长按写的那格现在 PNG 也吃）；0 = 兜底随窗 contain。
                // 摆位不参与这一路：摆位不管悬浮窗（2026-11-02 裁）。
                portrait.overlayFixedHeightPx = pngArtPx
                portrait.applyPlacement = false
                portrait.onFrame(winWidth, winHeight)
                portrait.imageAspect?.let { a ->
                    if (a != reportedAspect) {
                        reportedAspect = a
                        Log.d(TAG, "Overlay 立绘 aspect=$a")
                        onModelAspect(a)
                    }
                }
                // 边框要画——三指捏的是窗口，PNG 立绘越窗时它同样是裁切线（11-15 指令）。
                if (showBounds) drawWindowBounds(boundsThicknessPx)
                if (showEditHandles) drawEditHandles()
                return
            }

            // 后端加载只在 IO 线程跑一次（两个前端共享同一后端，旧语义保持）：
            // 首帧请求，就绪前本帧只画壁纸/清屏；终态失败报给 Service 停窗。
            if (!PetRenderBackend.isReady) {
                if (PetRenderBackend.isLoadInFlight()) return
                if (!loadRequested) {
                    loadRequested = true
                    PetRenderBackend.requestLoad()
                    return
                }
                Log.e(TAG, "Backend model not loadable, stopping overlay")
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    onLoadFailed()
                }
                return
            }

            // 窗形按后端探针实测的内容 aspect（含 pad），与离屏纹理形状一致；
            // 旧版用 canvasW/H（3500/6000）会带空白，内容在窗里偏窄。
            val contentAspect = PetRenderBackend.contentAspect ?: 1f
            if (contentAspect != reportedAspect) {
                reportedAspect = contentAspect
                Log.d(TAG, "Overlay content aspect=$contentAspect")
                onModelAspect(contentAspect)
            }
            if (winWidth <= 0 || winHeight <= 0) return

            val currentOpacity = opacity
            // 需要透明度时才按需分配离屏目标（全不透明不占显存）；离屏不可用时保持原路径
            var composite = false
            if (currentOpacity < 1f) {
                alphaCompositor.ensureTarget(winWidth, winHeight)
                composite = alphaCompositor.isReady
            }
            if (!composite) {
                GLES20.glClearColor(0.0f, 0.0f, 0.0f, 0.0f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            }

            // contain 的目标是「内容框」而不是整张画布：画布四周的空白实测占窗面积 68.5%，
            // 窗口已按内容框缩下来了（Service.applyContentBox），这里必须同步换目标，
            // 否则 contain 会把角色跟着窗口一起缩小。
            // 后端离屏纹理是正方形模型视图（与主界面 containRect(…,1f) 画的是同一张），
            // 未量测时目标退回这张正方视图，主界面与悬浮窗对同一纹理的解释一致。
            val rect = fitRect ?: OverlayContentFit.squareCanvas()
            val absScale = artPxPerUnit
            // proj 计算可能 `?: return`：必须放在 begin() 之前，绑定离屏后不许再提前退出
            val proj = (if (absScale > 0f) OverlayContentFit.fixedScale(winWidth, winHeight, fitRect, absScale)
                        else OverlayContentFit.fit(winWidth, winHeight, rect)) ?: return
            lastProjection = proj

            if (composite) alphaCompositor.begin()

            // 模型层：后端出一帧 → quad 铺满窗口，UV 沿 proj 裁出窗口覆盖的纹理区域
            // （与旧「Cubism 投影画模型」等价；探针读回的仍是模型实际落点）
            presenter.renderToWindow(winWidth, winHeight, OverlayContentFit.windowUv(proj))

            if (composite) alphaCompositor.end(currentOpacity)
            // overlay-pinch-zoom-gone：三件已回填 spec 后不再采样（省掉每次开窗 8s 的采样期），
            // measuredUnits 由服务开机即置为满幅离屏框，两指缩放第一帧就能用。
            if (probeEnabled) probe.step(winWidth, winHeight)
            if (showBounds) drawWindowBounds(boundsThicknessPx)
            if (showEditHandles) drawEditHandles()
        } catch (e: Exception) {
            Log.e(TAG, "Render error: ${e.message}")
        }
    }

    /**
     * 探针出结果（GL 线程）：像素框 → clip 内容框 + 建议窗尺寸，报给 Service 去缩窗。
     *
     * 这里**不**直接改 fitRect：绘制目标与窗口尺寸必须一起生效，
     * 由 Service 缩完窗后经 [setDrawTarget] 投回 GL 线程，免得出现「窗已小、目标还大」的中间帧。
     */
    private fun applyMeasurement(m: OverlayCoverageProbe.Measurement) {
        val proj = lastProjection ?: return
        val padPx = maxOf(contentPadPx, 2 * m.amplitudePx)
        val measured = OverlayContentFit.measure(
            proj, m.winWidth, m.winHeight, m.left, m.top, m.right, m.bottom, padPx
        ) ?: return
        val (units, size) = measured
        val cx = m.left + (m.right - m.left + 1) / 2
        val cy = m.top + (m.bottom - m.top + 1) / 2
        Log.d(TAG, "内容框量测完成：窗 ${m.winWidth}x${m.winHeight} → ${size.first}x${size.second} " +
            "pad=$padPx amp=${m.amplitudePx} 内容中心=($cx,$cy) 样本=${m.samples}")
        onContentBox(size.first, size.second, cx, cy, padPx, units)
    }

    /**
     * 绘制目标（由 Service 经 queueEvent 投到 GL 线程）。
     *
     * @param units 内容框（clip 单位）；null = 还没量，按整张画布
     * @param pxPerUnit 立绘绝对尺度；<=0 = 让内容铺满窗口
     * @param pngArtPx PNG 立绘的绝对高（px）；<=0 = PNG 随窗 contain（兜底）
     */
    fun setDrawTarget(units: OverlayContentFit.Units?, pxPerUnit: Float, pngArtPx: Float = 0f) {
        if (units != null) fitRect = units
        artPxPerUnit = pxPerUnit.coerceAtLeast(0f)
        this.pngArtPx = pngArtPx.coerceAtLeast(0f)
    }

    private companion object {
        const val TAG = "Live2dOverlayRenderer"
    }
}
