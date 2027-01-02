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

package com.meapet.mobile.live2d

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live2D 渲染协调状态（主界面 Activity GL 线程 ↔ 悬浮窗 Service GL 线程共享）。
 *
 * 两个 GLSurfaceView（[com.meapet.mobile.ui.MainActivity] 与
 * [com.meapet.mobile.live2d.overlay.FloatingLive2dService]）并发使用同一个
 * [com.meapet.mobile.live2d.core.PetRenderBackend]（Ayagami 进程级 JNI 单例）。
 * 通过本对象的一组状态协调两条 GL 线程与后端的生命周期。
 *
 * 用 **StateFlow** 替代裸 `@Volatile` 布尔：读取线程安全（GL 线程 / 主线程均安全），
 * 且可被订阅观察。写入统一经 setter，语义与原先 `@Volatile var` 一致。
 *
 * ## 线程安全边界
 * StateFlow 保证**单值读取**线程安全。
 * 两条 GL 线程互斥的最终保障仍是 `GLSurfaceView.onPause()` 阻塞主线程的时序契约。
 *
 * ## 字段语义（与原 FloatingLive2dService.companion 一致）
 * - [overlayActive] 悬浮窗是否当前激活。
 * - [isRunning] Service 是否存活（onCreate → onDestroy 之间）。
 * - [pendingSharedDispose] MainActivity 销毁时因 Service 仍在运行而跳过了共享单例的
 *   全局 dispose，置位后由 Service onDestroy 收尾。
 */
object Live2dRenderState {

    private val _overlayActive = MutableStateFlow(false)

    /** 悬浮窗是否当前激活。 */
    val overlayActive: StateFlow<Boolean> = _overlayActive.asStateFlow()

    private val _isRunning = MutableStateFlow(false)

    /** Service 是否存活（onCreate → onDestroy 之间）。 */
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _pendingSharedDispose = MutableStateFlow(false)

    /** MainActivity 销毁时置位，交由 Service onDestroy 收尾全局 dispose。 */
    val pendingSharedDispose: StateFlow<Boolean> = _pendingSharedDispose.asStateFlow()

    private val _shuttingDown = MutableStateFlow(false)

    /** 悬浮窗服务是否正在关闭（GL 线程每帧检查，防止服务销毁期间继续绘制）。 */
    val shuttingDown: StateFlow<Boolean> = _shuttingDown.asStateFlow()

    private val _expressions = MutableStateFlow<List<String>>(emptyList())

    /**
     * 当前形象可用表情名（模型加载时由 PetRenderBackend 扫描 model3 声明 + 目录 exp3 文件后写入；
     * 换模型时整体替换）。主界面左下角按钮据此显隐/列菜单。
     */
    val expressions: StateFlow<List<String>> = _expressions.asStateFlow()

    /** 更新可用表情名（仅 PetRenderBackend 加载路径调用）。 */
    fun setExpressions(names: List<String>) {
        _expressions.value = names
    }

    private val _overlayTalkRequest = MutableStateFlow<String?>(null)

    /**
     * 系统文本气泡「和 MeaPet 说说」在悬浮窗存在时，文字改注入悬浮窗输入框。
     * 同进程 object 共享，不新造跨组件通道；Service 侧消费后 [takeOverlayTalkRequest] 清空。
     */
    val overlayTalkRequest: StateFlow<String?> = _overlayTalkRequest.asStateFlow()

    /** 写一条悬浮窗输入框注入请求（只由 TalkToMeaActivity 在判服务在跑后调用）。 */
    fun requestOverlayTalk(text: String) {
        _overlayTalkRequest.value = text
    }

    /** 取出并清空请求（一次性消费，防 Service 重组/重复 collect 再注入一次）。 */
    @Synchronized
    fun takeOverlayTalkRequest(): String? {
        val t = _overlayTalkRequest.value
        if (t != null) _overlayTalkRequest.value = null
        return t
    }

    private val _overlaySpeechRequest = MutableStateFlow<String?>(null)

    /**
     * 自发起系统（talkNow，I3 路由「悬浮窗开着 = 直接说」）的气泡注入请求：
     * 内容已是落库的普通消息，这里只管让窗侧把它显示成人物旁的气泡。
     * 与 [overlayTalkRequest] 同形制（同进程 object 共享、一次性消费），但语义不同：
     * 那条往输入框带草稿等用户发送，这条直接呈现、不进输入框。
     */
    val overlaySpeechRequest: StateFlow<String?> = _overlaySpeechRequest.asStateFlow()

    /** 写一条悬浮窗气泡呈现请求（TalkNowPresenter 在判窗激活后调用）。 */
    fun requestOverlaySpeech(text: String) {
        _overlaySpeechRequest.value = text
    }

    /** 取出并清空气泡呈现请求（一次性消费，同 takeOverlayTalkRequest 口径）。 */
    @Synchronized
    fun takeOverlaySpeechRequest(): String? {
        val t = _overlaySpeechRequest.value
        if (t != null) _overlaySpeechRequest.value = null
        return t
    }

    /** 设置悬浮窗激活状态。 */
    fun setOverlayActive(active: Boolean) {
        _overlayActive.value = active
    }

    /** 标记 Service 运行状态。仅由 FloatingLive2dService 自身调用。 */
    fun setRunning(running: Boolean) {
        _isRunning.value = running
    }

    /** 置位/清除「MainActivity 已销毁、全局 dispose 交由 Service 收尾」标记。 */
    fun setPendingSharedDispose(value: Boolean) {
        _pendingSharedDispose.value = value
    }

    /** 标记悬浮窗服务开始/结束关闭。仅由 FloatingLive2dService 自身调用。 */
    fun setShuttingDown(value: Boolean) {
        _shuttingDown.value = value
    }

}
