package com.meapet.mobile.screen

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.meapet.mobile.app.MeaPetApplication

/**
 * 识屏前台检测 + 读取宿主——无障碍服务。
 *
 * ## 职责（片 2a）
 * - 监听 [AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED]，窗口状态事件自带前台包名，
 *   据此向 [ScreenRecognitionGate] 发布前台快照（黑名单闸据此裁读 / 不读）。
 * - 服务连接时把自身注册进 [ScreenRecognitionController]，供触发通路即时调用
 *   `rootInActiveWindow` 读取当前屏幕文字；解绑/销毁时注销。
 * - 配置已开 `canRetrieveWindowContent`（文本通道读节点），但**仍不申请 `canTakeScreenshot`**——
 *   取帧/像素属片 2b 的图像通道，隐私面继续后行。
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        controller?.attach(this)
        Log.i(TAG, "识屏前台检测服务已连接（已注册进读取编排，片 2a 可读节点文字）")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString()
        val decision = gate?.evaluate(packageName) ?: return
        // 只发布前台快照供闸判定；真正的读取由触发通路经 controller.readScreenText 即时发起，
        // 周期档自动读是片 7。放行分支留一条 debug，证明链路通。
        if (decision == GateDecision.ALLOWED) {
            Log.d(TAG, "闸放行（前台=$packageName），等待即时触发读取")
        }
    }

    override fun onInterrupt() {
        gate?.clear()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        controller?.detach(this)
        gate?.clear()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        controller?.detach(this)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScreenRecService"
    }
}
