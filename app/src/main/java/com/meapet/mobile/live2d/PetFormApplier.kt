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

package com.meapet.mobile.live2d

import android.content.Context
import android.util.Log
import com.meapet.mobile.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 切形象：把 `pet_form` 落成 [PetFiles] 的来源 override，并让两处渲染各自重建模型。
 *
 * GL 资源只能在 GL 线程释放，所以这里只**置旗**，由各自的渲染循环在下一帧消费
 * （主界面 [Live2dDelegate.run]、悬浮窗 [com.meapet.mobile.live2d.overlay.Live2dOverlayRenderer]）。
 */
object PetFormApplier {
    private const val TAG = "PetFormApplier"

    /**
     * 本次进程的形象来源是否已按真值定过（pet-form-cold-start-fix）。
     *
     * `PetFiles.source` 的初值是 Builtin，而定源（[applyInitialForm]）要等 DataStore 快照就绪、
     * 在 IO 协程里跑——GL 首帧若先于它排模型解析，读到的就是那个没定过的初值，
     * 症状正是「选了非内置立绘、冷启动加载的却是内置」。
     * 两条消费链（主界面与悬浮窗都经统一后端 `PetRenderBackend.requestLoad`）排解析前
     * 先 [awaitInitialFormApplied]，把「GL 起来之前定好」这条时序从"靠 onCreate 抢跑"
     * 换成"靠信号显式对齐"。
     */
    private var initialApplied = CompletableDeferred<Unit>()

    /** 定源未完成时挂起等待；完成后立即返回。预热失败路径由 applyInitialForm 的兜底完成。 */
    suspend fun awaitInitialFormApplied() {
        initialApplied.await()
    }

    /** 仅测试用：重置单例的定源状态，让时序契约测试之间不互相污染。 */
    internal fun resetForTest() {
        initialApplied = CompletableDeferred<Unit>()
        PetFiles.setSource(PetFiles.Source.Builtin)
    }

    /** 进程启动时按已存的值定来源（还没有 GL 上下文，不置重载旗）。 */
    fun applyInitialForm(context: Context, form: String) {
        // complete 放 finally：initialApplied 是两条 GL 链的硬闸，
        // 定源若抛异常（快照/文件读取意外）也必须放行——否则首帧永久等下去，
        // 立绘干脆不加载，比原来「定成内置」更糟。失败时按当前值（内置）放行，等同改动前。
        try {
            val src = resolve(context, form)
            PetFiles.setSource(src)
            Log.i(TAG, "初始形象：${describe(src)}")
        } finally {
            initialApplied.complete(Unit)
        }
    }

    /** 用户在设置里切换形象：改来源并请求两处重载。 */
    fun apply(context: Context, form: String) {
        val src = resolve(context, form)
        PetFiles.setSource(src)
        PetFormReload.requestForMain()
        PetFormReload.requestForOverlay()
        Log.i(TAG, "切换形象：${describe(src)}")
    }

    /** 形象键（""/\"live2d:id\"/\"png:id\"）→ 来源（表情预览等只读场景用）。 */
    fun resolveSource(context: Context, form: String): PetFiles.Source = resolve(context, form)

    private fun resolve(context: Context, form: String): PetFiles.Source {
        val store = PetFormStore(context)
        val id = when {
            form.startsWith("live2d:") -> form.removePrefix("live2d:")
            form.startsWith("png:") -> form.removePrefix("png:")
            else -> return PetFiles.Source.Builtin
        }
        val dir = store.dirOf(id)
        if (!dir.isDirectory || !java.io.File(dir, PetFormStore.META).isFile) return PetFiles.Source.Builtin
        return if (form.startsWith("png:")) {
            val img = java.io.File(dir, PetFormStore.IMAGE)
            if (img.isFile) PetFiles.Source.Png(img.absolutePath) else PetFiles.Source.Builtin
        } else {
            // 前缀与内容不符（比如 PNG 目录被当成 live2d:）一律回落内置，不留空白形象
            val model = java.io.File(dir, "mea.model3.json")
            if (model.isFile) PetFiles.Source.Live2d(dir.absolutePath) else PetFiles.Source.Builtin
        }
    }

    private fun describe(src: PetFiles.Source): String = when (src) {
        is PetFiles.Source.Builtin -> "内置"
        is PetFiles.Source.Live2d -> "Live2D ${java.io.File(src.dir).name}"
        is PetFiles.Source.Png -> "图片 ${java.io.File(src.file).parentFile?.name}"
    }
}

/** 两个渲染循环各自消费的"重建模型"旗标。 */
object PetFormReload {
    @Volatile private var main = false
    @Volatile private var overlay = false

    fun requestForMain() { main = true }
    fun requestForOverlay() { overlay = true }
    fun consumeMain(): Boolean = main.also { main = false }
    fun consumeOverlay(): Boolean = overlay.also { overlay = false }
}

/**
 * 形象目录被设置页以外的路径改动时递增（目前只有备份的恢复与回滚）。
 *
 * 设置页那份列表是目录的一次性快照，本进程内只有它自己的导入/删除动作会重建；
 * 备份绕过它直接换掉整个目录，不拨这一下就会一直显示改动前的清单。
 */
object PetFormsRevision {
    private val _value = MutableStateFlow(0)

    /** 当前递增号，订阅方据此重扫目录。 */
    val value: StateFlow<Int> = _value

    fun bump() {
        _value.update { it + 1 }
    }
}

/**
 * 形象**加载失败**的可见性。
 *
 * 有了「原画质」这一档之后，"这台机器扛不住这个纹理尺寸"是预期结局之一。
 * 静默退回内置会让人以为形象坏了或 App 有 bug，而真相只是档位选高了——
 * 所以渲染侧只负责把原因写到这里，由设置页原样讲给用户。
 *
 * 存活期是**选中态**，不是"下一次加载成功"：选中那套加载不动时，屏幕上跑的是内置，
 * 而设置里选的仍是它——这句话要一直挂着才解释得清"为什么看着不像我选的那个"。
 * 渲染侧加载成功时不清（回落内置正是一次成功加载，清了就是"一闪而逝"，2026-11-05 真机所见）；
 * 换形象、导入、删除、备份回灌这些**改变选中**的动作才清它。
 *
 * 这里只放**给用户看的一句话**，不放堆栈：堆栈进日志（`PetRenderBackend` 已经打了）。
 */
object PetFormLoadFailure {
    private val _reason = MutableStateFlow<String?>(null)

    /** 最近一次加载失败的说法；null = 没有未清算的失败。 */
    val reason: StateFlow<String?> = _reason.asStateFlow()

    /**
     * 文案解析出口（i18n L3 批 B3b）：对象单例不持 Context，由 AppContainer 启动时注入。
     * 未注入（JVM 单测外的极端早调用）时静默不报——异常本身已由 PetRenderBackend 打进日志。
     */
    @Volatile
    var resolve: ((res: Int, args: Array<out Any?>) -> String)? = null

    /** [dir] 是出问题的模型目录（绝对路径 = 导入的形象，否则是内置）。 */
    fun report(dir: String, error: Throwable) {
        val r = resolve ?: return
        val who = if (dir.startsWith("/")) {
            dir.trimEnd('/').substringAfterLast('/')
        } else {
            r(R.string.petform_fail_builtin_name, emptyArray())
        }
        // 归因不能写成单因。探针包实测到 Cubism 对坏 moc3 抛的是 NullPointerException
        // （`getDrawableCount() on a null object reference`），而旧文案只给"换低一档重导"这一条建议，
        // 于是"文件坏了"被说成"显存不够"——换档重导一百次也还是坏的。
        // 异常原文留着（它是真有用的诊断信息，OOM 与坏文件在原文里分得开），但归因改成条件式两条。
        // 堆栈另有一份在 logcat（PetRenderBackend 已经打了）。
        _reason.value = r(
            R.string.petform_fail_fmt,
            arrayOf(who, error.message ?: error.javaClass.simpleName)
        )
    }

    fun clear() {
        _reason.value = null
    }
}
