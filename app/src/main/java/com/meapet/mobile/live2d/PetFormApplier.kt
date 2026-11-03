package com.meapet.mobile.live2d

import android.content.Context
import android.util.Log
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

    /** 进程启动时按已存的值定来源（还没有 GL 上下文，不置重载旗）。 */
    fun applyInitialForm(context: Context, form: String) {
        val src = resolve(context, form)
        PetFiles.setSource(src)
        Log.i(TAG, "初始形象：${describe(src)}")
    }

    /** 用户在设置里切换形象：改来源并请求两处重载。 */
    fun apply(context: Context, form: String) {
        val src = resolve(context, form)
        PetFiles.setSource(src)
        PetFormReload.requestForMain()
        PetFormReload.requestForOverlay()
        Log.i(TAG, "切换形象：${describe(src)}")
    }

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

    /**
     * 把"全局偏移 + 当前形象自己的缩放与交点"推到运行时。
     *
     * 启动、切形象、备份恢复都要走这里——否则用户存好的偏移要等他打开设置页才生效。
     * 读取只在这一份，VM 与 Application 不再各写一遍解析 form 键的逻辑。
     */
    fun applyPlacement(context: Context, offsetX: Float, offsetY: Float, form: String) {
        val id = if (form.contains(':')) form.substringAfter(':') else ""
        val mine = if (id.isEmpty()) null else PetFormStore(context).installed().firstOrNull { it.id == id }
        PetPlacement.set(
            PetPlacement.clampOffset(offsetX),
            PetPlacement.clampOffset(offsetY),
            mine?.scale ?: 1f,
            mine?.junctionX ?: PortraitFit.DEFAULT_JUNCTION_X,
            mine?.junctionY ?: PortraitFit.DEFAULT_JUNCTION_Y,
        )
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
 * 这里只放**给用户看的一句话**，不放堆栈：堆栈进日志（`Live2dManager` 已经打了）。
 */
object PetFormLoadFailure {
    private val _reason = MutableStateFlow<String?>(null)

    /** 最近一次加载失败的说法；null = 没有未清算的失败。 */
    val reason: StateFlow<String?> = _reason.asStateFlow()

    /** [dir] 是出问题的模型目录（绝对路径 = 导入的形象，否则是内置）。 */
    fun report(dir: String, error: Throwable) {
        val who = if (dir.startsWith("/")) dir.trimEnd('/').substringAfterLast('/') else "内置模型"
        _reason.value = "形象「$who」在这台机器上加载失败：${error.message ?: error.javaClass.simpleName}。" +
            "已退回内置渲染，设置里选的仍是它——如果这套形象是选了「原画质」导入的，" +
            "换低一档重新导入再试。"
    }

    fun clear() {
        _reason.value = null
    }
}
