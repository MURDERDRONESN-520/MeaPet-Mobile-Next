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

package com.meapet.mobile.screen

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.HardwareBuffer
import android.os.Build
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.meapet.mobile.app.MeaPetApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * 识屏前台检测 + 读取宿主——无障碍服务。
 *
 * ## 职责（片 2a）
 * - 监听 [AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED]，窗口状态事件自带前台包名，
 *   据此向 [ScreenRecognitionGate] 发布前台快照（黑名单闸据此裁读 / 不读）。**自家窗事件不发布**——
 *   否则 Activity/弹层抢焦会把「当前前台」污染成本包，令黑名单 App 躲浮层后逃检。
 * - 服务连接时把自身注册进 [ScreenRecognitionController]，供触发通路即时调用
 *   `rootInActiveWindow` 读取当前屏幕文字、[takeScreenshot] 取整屏位图；解绑/销毁时注销。
 * - 配置已开 `canRetrieveWindowContent`（文本通道读节点）、`canTakeScreenshot`（图像通道取帧，片 2b）
 *   与 `flagReportViewIds`／`flagIncludeNotImportantViews`（节点自报 resource-id、且不剪掉通用容器布局，
 *   白名单判据的前提：前者不开则 `getViewIdResourceName()` 一律返 null，后者不开则包裹层整片不见）。
 *   取帧属更大的隐私面（读像素），故受**独立子开关**约束——是否真取由 controller 按闸与子开关裁，
 *   本服务只提供 `takeScreenshot` 这一能力入口（它是唯一能调用系统截图的宿主）。
 * - 事件里**不指定** `packageNames`（配置见 `res/xml/accessibility_screen_recognition.xml`）：
 *   黑名单要在"前台正是被排除的那个 App"时拦得住，就得能收到它的窗口事件；
 *   收到 ≠ 读取，是否读只由 [ScreenRecognitionGate] 裁。
 *
 * ## 总开关关着 = 什么都不做
 * 服务由用户在系统无障碍设置里启用后常驻，但 [ScreenRecognitionGate] 在识屏总开关
 * 关闭时对任何事件都判 `MASTER_OFF`；开关一拨开，闸才可能放行。顺序即"关着 → 亲手拨开 → 才读"。
 * 读取**只由即时触发发起**（菜单 / 关键词），窗口事件本身不自动读（周期档是片 7）。
 */
class ScreenRecognitionService : AccessibilityService() {

    private val gate: ScreenRecognitionGate?
        get() = (applicationContext as? MeaPetApplication)?.container?.screenRecognitionGate

    private val controller: ScreenRecognitionController?
        get() = (applicationContext as? MeaPetApplication)?.container?.screenRecognitionController
    /** 截图回调与 HardwareBuffer→位图转换都跑在这个后台线程上，避免占住主线程。懒建，服务销毁时收。 */
    @Volatile
    private var captureExecutorField: ExecutorService? = null

    private fun captureExecutor(): ExecutorService =
        captureExecutorField ?: synchronized(this) {
            captureExecutorField ?: Executors.newSingleThreadExecutor().also { captureExecutorField = it }
        }

    /** 串行化取帧：个别 ROM 对 takeScreenshot 过频会限流报错，同一时刻只留一趟。 */
    private val captureMutex = Mutex()

    /** 全屏框选层（小工具 OCR 复制）：仅框选期间存在，松手/取消即移除。 */
    @Volatile
    private var regionSelectView: RegionSelectView? = null

    /**
     * 弹出全屏框选层（模态、吃全部触摸）。必须主线程调用。
     * 窗参照原项目真机结论：TYPE_ACCESSIBILITY_OVERLAY + FLAG_LAYOUT_NO_LIMITS +
     * cutoutMode=ALWAYS，使视图 px = 截屏 px（单 FLAG_LAYOUT_IN_SCREEN 会被状态下推 52px 致错位）。
     */
    fun showRegionSelect(hintText: String, listener: RegionSelectView.Listener) {
        hideRegionSelect()
        val view = RegionSelectView(this, hintText, listener)
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        try {
            wm.addView(view, lp)
            regionSelectView = view
        } catch (e: Exception) {
            Log.w(TAG, "框选层添加失败: ${e.message}")
        }
    }

    /** 收起框选层（不存在则忽略）。必须主线程调用。 */
    fun hideRegionSelect() {
        regionSelectView?.let { view ->
            try {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeViewImmediate(view)
            } catch (_: Exception) {
            }
            regionSelectView = null
        }
    }

    /**
     * 截取整屏并返回**软件** ARGB_8888 位图（调用方负责 `recycle()`）。
     *
     * - 仅 API 30+（`takeScreenshot` 引入版本）；低版本返回 null，调用方据此跳过图像通道。
     * - `ScreenshotResult` 的 `HardwareBuffer` 不能直接 `getPixels`，须 `wrapHardwareBuffer(...)`
     *   再 `copy(ARGB_8888)` 落成可读写像素的软位图，随后 `close()` 掉硬件缓冲。
     * - 带超时兜底（部分 ROM 不回调）与失败降级：任何异常/超时/受保护窗口一律返回 null，
     *   不抛——识屏取帧失败绝不影响主流程。
     * - **自窗排除**（片 2b 修订）：OCR 现无条件取整屏帧，`takeScreenshot` 会把自家常驻悬浮窗
     *   （人物 GL 窗 / 气泡＝历史回复文字）拍进源图→被 OCR 误读成屏上文字，气泡更形成反馈回路污染。
     *   故截屏前经 [controller] 上的 [SelfCaptureShield] 在**主线程**摘除/透明化自家浮层，留
     *   [SETTLE_MS] 沉降等 SurfaceFlinger 拆层落到显示管线，再截；截完 `finally` 复原。
     */
    suspend fun captureScreenBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val shield = controller?.captureShield
        return try {
            captureMutex.withLock {
                var hidden = false
                if (shield != null) {
                    // 摘窗必须在添加这些窗的线程（同进程主 looper）上同步完成后，截屏前才有干净的一帧。
                    withContext(Dispatchers.Main) { shield.onHide() }
                    hidden = true
                    delay(SETTLE_MS)
                }
                try {
                    withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
                        suspendCancellableCoroutine { cont ->
                            takeScreenshot(
                                DISPLAY_ID,
                                captureExecutor(),
                                object : AccessibilityService.TakeScreenshotCallback {
                                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                                        cont.resume(toSoftwareBitmap(result))
                                    }

                                    override fun onFailure(errorCode: Int) {
                                        Log.w(TAG, "takeScreenshot 失败 code=$errorCode")
                                        cont.resume(null)
                                    }
                                }
                            )
                        }
                    } ?: run {
                        Log.w(TAG, "takeScreenshot 超时")
                        null
                    }
                } finally {
                    // 复原必须跑完：即便上层 scope 取消，也不能把气泡留在摘除态 / 人物留在透明。
                    if (hidden) withContext(NonCancellable + Dispatchers.Main) { shield?.onRestore() }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "takeScreenshot 异常：${e.message}")
            null
        }
    }

    /** HardwareBuffer→可 `getPixels` 的 ARGB_8888 软位图；失败返回 null。 */
    private fun toSoftwareBitmap(
        result: AccessibilityService.ScreenshotResult
    ): Bitmap? {
        val hb: HardwareBuffer = result.hardwareBuffer ?: run {
            Log.w(TAG, "takeScreenshot 返回空 hardwareBuffer")
            return null
        }
        return try {
            Bitmap.wrapHardwareBuffer(hb, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, true)
        } catch (e: Throwable) {
            Log.w(TAG, "HardwareBuffer→位图转换失败：${e.javaClass.simpleName}: ${e.message}")
            null
        } finally {
            try { hb.close() } catch (_: Exception) {}
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        controller?.attach(this)
        // 既往在场旗标置位（voice 2026-11-14 修订）：服务真在场=系统串里必在，是「用户启用过」
        // 的权威时刻。此后 ROM 清掉授权串时，启动急救才可据此代写恢复（旗标缺席的 ABSENT 仍绝不写）。
        (applicationContext as? MeaPetApplication)?.container?.let { container ->
            container.applicationScope.launch {
                container.settingsManager.setScreenA11yEverEnabled(true)
            }
        }
        Log.i(TAG, "识屏前台检测服务已连接（已注册进读取编排，片 2a 可读节点文字）")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val eventPkg = event.packageName?.toString()
        // 自家 Activity/输入弹层抢焦同样发 WINDOW_STATE_CHANGED——若让它写进快照会把「当前前台」污染成
        // com.meapet.mobile，令黑名单里的 App 躲在我们浮层后借这帧快照逃过闸。自包事件直接吞掉、不发布。
        if (eventPkg == packageName) return
        val decision = gate?.evaluate(eventPkg) ?: return
        // 只发布前台快照供闸判定；真正的读取由触发通路经 controller.readScreen 即时发起，
        // 周期档自动读是片 7。放行分支留一条 debug，证明链路通。
        if (decision == GateDecision.ALLOWED) {
            Log.d(TAG, "闸放行（前台=$eventPkg），等待即时触发读取")
        }
    }

    override fun onInterrupt() {
        gate?.clear()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        controller?.detach(this)
        gate?.clear()
        // 消歧（voice 2026-11-14 修订）：解绑时系统串里本组件还在 = 只是掉绑，保旗标；
        // 串里没了 = 用户在系统设置里亲手关了（或整串被 ROM 清）——按用户关闭清旗标，
        // 此后启动急救不再代写，尊重「关闭」这一动作。
        val container = (applicationContext as? MeaPetApplication)?.container
        if (container != null) {
            val stillEnabled = runCatching { ScreenRecognitionAccess.isServiceEnabled(this) }.getOrDefault(false)
            if (!stillEnabled) {
                container.applicationScope.launch {
                    container.settingsManager.setScreenA11yEverEnabled(false)
                }
                Log.i(TAG, "onUnbind：系统串已无本组件，清既往在场旗标")
            } else {
                Log.i(TAG, "onUnbind：系统串仍含本组件（掉绑），保旗标")
            }
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hideRegionSelect()
        controller?.detach(this)
        captureExecutorField?.shutdownNow()
        captureExecutorField = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScreenRecService"

        /** 主屏。 */
        private const val DISPLAY_ID = 0

        /** takeScreenshot 回调超时上限：个别 ROM 不回调时避免永久挂起。 */
        private const val CAPTURE_TIMEOUT_MS = 3000L

        /**
         * 摘窗后、真正截屏前的沉降等待：`removeViewImmediate`/透明化的拆层事务提交到 SurfaceFlinger
         * 是异步的，需给它时间落到显示管线，否则截到的那一帧仍可能残留自家人物/气泡。60Hz 下一帧
         * ~16ms，200ms 覆盖 ~12 帧（含连续渲染的 GL 透明帧），足够拆层生效；只在截屏前发生。
         */
        private const val SETTLE_MS = 200L
    }
}

/**
 * 截屏自窗排除钩子：由悬浮窗宿主（[com.meapet.mobile.live2d.overlay.FloatingLive2dService]）实现并注册进
 * [ScreenRecognitionController.captureShield]，取帧前后在**主线程**成对调用。
 *
 * 目的——OCR 会把自家常驻浮层拍进源图被误读成文字，须在 `takeScreenshot` 前把这些浮层从显示管线摘掉：
 * - 承载文字的普通 View 浮层（气泡）→ 真摘 `removeViewImmediate`（置 INVISIBLE 不消解 surface layer、实测仍被拍进）；
 * - 人物 GLSurfaceView → 走全透明而非摘窗：摘了会丢 EGL 上下文、复原触发整模型重载且闪白帧，
 *   透明只让那一层出透明像素、透出底下真正页面，既排除自窗又不担重载代价。
 */
interface SelfCaptureShield {
    /** 截屏前（主线程同步调用）：摘除/透明化自家浮层。 */
    fun onHide()

    /** 截屏后（主线程调用）：复原浮层。 */
    fun onRestore()
}
