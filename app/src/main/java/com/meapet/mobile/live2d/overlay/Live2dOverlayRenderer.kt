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
import com.live2d.sdk.cubism.framework.CubismFramework
import com.live2d.sdk.cubism.framework.math.CubismMatrix44
import com.live2d.sdk.cubism.framework.rendering.android.CubismOffscreenManagerAndroid
import com.live2d.sdk.cubism.framework.rendering.android.CubismShaderAndroid
import com.meapet.mobile.live2d.Live2dModel
import com.meapet.mobile.live2d.Live2dPal
import com.meapet.mobile.live2d.Live2dTextureManager
import com.meapet.mobile.live2d.PetFiles
import com.meapet.mobile.live2d.PetFormReload
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * 悬浮窗 GLSurfaceView 渲染器（Live2D 模型 + 透明背景）。
 *
 * 从 [FloatingLive2dService] 抽出独立，避免 Service 类膨胀。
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
 */
class Live2dOverlayRenderer(
    private val isShuttingDown: () -> Boolean,
    private val onLoadFailed: () -> Unit,
    private val onModelAspect: (Float) -> Unit = {},
    private val contentPadPx: Int = 0,
    /** 边框线宽（px，由服务按密度换算）。 */
    private val boundsThicknessPx: Int = 4,
    private val onContentBox:
        (w: Int, h: Int, centerX: Int, centerY: Int, padPx: Int, units: OverlayContentFit.Units) -> Unit =
        { _, _, _, _, _, _ -> }
) : GLSurfaceView.Renderer {

    private var model: Live2dModel? = null
    private var textureManager: Live2dTextureManager? = null
    private val projection = CubismMatrix44.create()
    private var winWidth = 0
    private var winHeight = 0
    private var modelLoaded = false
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

    private var probe = OverlayCoverageProbe(onResult = ::applyMeasurement)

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
     * 释放模型持有的 native 内存（moc/model）与 renderer。
     * 必须在 GL 线程调用（经 GLSurfaceView.queueEvent），且需在 onPause
     * 释放 EGL 上下文之前入队，保证 renderer 的 GL 删除操作仍有有效上下文。
     */
    fun releaseModel() {
        model?.deleteModel()
        model = null
        modelLoaded = false
    }

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        Log.d(TAG, "Overlay onSurfaceCreated")

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        // Re-initialize shader manager for THIS GL context
        CubismShaderAndroid.getInstance().releaseInvalidShaderProgram()
        CubismShaderAndroid.deleteInstance()

        if (!CubismFramework.isInitialized()) {
            CubismFramework.initialize()
            Log.d(TAG, "CubismFramework initialized for overlay")
        }

        textureManager = Live2dTextureManager()
        // 这里**不**重置探针与内容框：EGL 上下文重建（如切后台）时窗口尺寸没变，
        // 内容框是 clip 单位的量、与 surface 无关，重测反而会在已缩小的窗里量到 frac≈1，
        // 把角色留在缩小后的尺度上。只有换形象才作废（见 onDrawFrame 的 PetFormReload 分支）。
        portrait.reset()
        alphaCompositor.onContextCreated()
        // surface 重建时旧 GL 上下文已销毁（GL 资源随之释放），
        // 但 moc/model 的 native 内存仍需显式释放后再重新加载
        releaseModel()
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

            // 用户切换了形象：释放旧模型/旧立绘纹理，下一帧按新来源重新加载
            if (PetFormReload.consumeOverlay()) {
                releaseModel()
                portrait.reset()
                reportedAspect = null
                // 换形象 = 换几何：旧内容框作废，探针重新量一遍
                fitRect = null
                lastProjection = null
                probe = OverlayCoverageProbe(onResult = ::applyMeasurement)
            }

            // 静态立绘形象：不加载 Cubism，画一张图并把比例报给窗口
            PetFiles.imageFile()?.let { imagePath ->
                portrait.desiredPath = imagePath
                portrait.onFrame(winWidth, winHeight)
                portrait.imageAspect?.let { a ->
                    if (a != reportedAspect) {
                        reportedAspect = a
                        Log.d(TAG, "Overlay 立绘 aspect=$a")
                        onModelAspect(a)
                    }
                }
                // PNG 立绘一路不缩窗：它的 contain 还套着用户摆位（PetPlacement），
                // 窗口尺寸一变摆位分数就换基准，会与摆位叠加漂移。另立工作项再处理。
                // 但边框要画——三指捏的是窗口，与形象是哪一路无关。
                if (showBounds) drawWindowBounds(boundsThicknessPx)
                return
            }

            if (!modelLoaded) {
                loadModel()
                modelLoaded = true
                if (isShuttingDown()) return
            }

            val m = model ?: return
            if (winWidth <= 0 || winHeight <= 0) return
            // 先做空值判断再进离屏，避免中途 return 把离屏目标留在绑定状态
            val core = m.model ?: return
            val mm = m.modelMatrix ?: return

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

            Live2dPal.updateTime()

            // contain 的目标是「内容框」而不是整张画布：画布四周的空白实测占窗面积 68.5%，
            // 窗口已按内容框缩下来了（Service.applyContentBox），这里必须同步换目标，
            // 否则 contain 会把角色跟着窗口一起缩小。
            // 未量测时目标退回整张画布，与改动前的两分支写法逐元素等价（OverlayContentFitTest 钉住）。
            val canvasAspect = if (core.canvasHeight > 0f) core.canvasWidth / core.canvasHeight else 1f
            val rect = fitRect ?: OverlayContentFit.fullCanvas(canvasAspect)
            val absScale = artPxPerUnit
            // proj 计算可能 `?: return`：必须放在 begin() 之前，绑定离屏后不许再提前退出
            val proj = (if (absScale > 0f) OverlayContentFit.fixedScale(winWidth, winHeight, fitRect, absScale)
                        else OverlayContentFit.fit(winWidth, winHeight, rect)) ?: return
            lastProjection = proj

            if (composite) alphaCompositor.begin()

            CubismOffscreenManagerAndroid.getInstance().beginFrameProcess()
            projection.loadIdentity()

            // 统一走 setWidth：CubismModelMatrix.setWidth/scale 都是绝对赋值，
            // 不再按分支换 setHeight，单位约定只有一套，px↔clip 反解才不会错。
            mm.setWidth(2.0f)
            projection.scale(proj.a, proj.b)
            projection.translate(proj.tx, proj.ty)

            m.update()
            // 整幅合成时模型按不透明画进离屏目标，alpha 只在合成那一步乘一次
            m.setRenderingOpacity(if (composite) 1f else currentOpacity)
            m.draw(projection)

            CubismOffscreenManagerAndroid.getInstance().endFrameProcess()
            CubismOffscreenManagerAndroid.getInstance().releaseStaleRenderTextures()
            if (composite) alphaCompositor.end(currentOpacity)
            probe.step(winWidth, winHeight)
            if (showBounds) drawWindowBounds(boundsThicknessPx)
        } catch (e: Exception) {
            Log.e(TAG, "Render error: ${e.message}")
        }
    }

    /**
     * 探针出结果（GL 线程）：像素框 → clip 内容框 + 建议窗尺寸，报给 Service 去缩窗。
     *
     * 这里**不**直接改 fitRect：绘制目标与窗口尺寸必须一起生效，
     * 由 Service 缩完窗后经 [setContentRect] 投回 GL 线程，免得出现「窗已小、目标还大」的中间帧。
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
     */
    fun setDrawTarget(units: OverlayContentFit.Units?, pxPerUnit: Float) {
        if (units != null) fitRect = units
        artPxPerUnit = pxPerUnit.coerceAtLeast(0f)
    }

    private fun loadModel() {
        try {
            val dir = PetFiles.modelDir("live2d/mea_live2d/")
            val fileName = "mea.model3.json"
            val m = Live2dModel(dir)
            val tm = textureManager ?: return
            m.loadAssets(dir, fileName)
            m.bindTextures(tm)
            model = m
            m.canvasAspect?.let { canvas ->
                Log.d(TAG, "Overlay model aspect=${canvas}")
                onModelAspect(canvas)
            }
            Log.d(TAG, "Overlay model loaded successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load overlay model", e)
            // 释放可能已部分构建的模型，并停掉服务——
            // 留着空窗口只会吞触摸且无法关闭
            releaseModel()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                onLoadFailed()
            }
        }
    }

    private companion object {
        const val TAG = "Live2dOverlayRenderer"
    }
}
