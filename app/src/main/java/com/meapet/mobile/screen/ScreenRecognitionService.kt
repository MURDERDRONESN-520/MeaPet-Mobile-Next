package com.meapet.mobile.screen

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.meapet.mobile.app.MeaPetApplication

/**
 * 识屏前台检测底座——无障碍服务。
 *
 * ## 本片（片 1）只做「检测 + 闸」，不做「读」
 * - 监听 [AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED]，窗口状态事件自带前台包名，
 *   据此判定当前前台 App；**不申请 `canRetrieveWindowContent`、不申请 `canTakeScreenshot`、
 *   不取任何窗口内容或像素**——隐私面先行，真正的取帧/读节点在片 2 才加。
 * - 事件里**不指定** `packageNames`（配置见 `res/xml/accessibility_screen_recognition.xml`）：
 *   黑名单要在"前台正是被排除的那个 App"时拦得住，就得能收到它的窗口事件；
 *   收到 ≠ 读取，是否读只由 [ScreenRecognitionGate] 裁。
 *
 * ## 总开关关着 = 什么都不做
 * 服务由用户在系统无障碍设置里启用后常驻，但 [ScreenRecognitionGate] 在识屏总开关
 * 关闭时对任何事件都判 `MASTER_OFF`；开关一拨开，闸才可能放行。顺序即"关着 → 亲手拨开 → 才读"。
 */
class ScreenRecognitionService : AccessibilityService() {

    private val gate: ScreenRecognitionGate?
        get() = (applicationContext as? MeaPetApplication)?.container?.screenRecognitionGate

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "识屏前台检测服务已连接（仅检测包名，不读内容）")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString()
        val decision = gate?.evaluate(packageName) ?: return
        // 片 1 无读取动作：放行分支仅留一条 debug，证明链路通；真读在片 2。
        if (decision == GateDecision.ALLOWED) {
            Log.d(TAG, "闸放行（前台=$packageName），本片不读取")
        }
    }

    override fun onInterrupt() {
        gate?.clear()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        gate?.clear()
        return super.onUnbind(intent)
    }

    companion object {
        private const val TAG = "ScreenRecService"
    }
}
