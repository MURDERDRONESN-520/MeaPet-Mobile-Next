package com.meapet.mobile.app

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 全局 Application 入口。
 *
 * ## 职责
 * - 初始化 [AppContainer]（唯一依赖容器）；
 * - 注册 [LifecycleManager]；
 * - 提供静态 [instance] 访问入口（谨慎使用，优先通过构造注入）。
 *
 * ## 配置
 * 在 `AndroidManifest.xml` 中声明：
 * ```xml
 * <application android:name=".app.MeaPetApplication" ... />
 * ```
 */
class MeaPetApplication : Application() {

    /** 应用级依赖容器。所有子系统均通过此容器获取。 */
    lateinit var container: AppContainer
        private set

    /**
     * 启动日志捕获用的作用域：与容器无关，保证容器初始化若失败仍能抓到崩溃前的 logcat。
     * Application 与进程同生命周期，无需在 onTerminate 里取消。
     */
    private val startupLogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "MeaPetApplication onCreate")

        // 0) 先把当前 logcat 缓冲固化成一份日志（人裁 2026-12-04）：崩溃现场只留在系统缓冲里，
        //    等用户事后点导出可能已被冲掉；每次冷启动抓一份，导出时打包多次启动的日志。
        //    必须在容器初始化之前发起——越早抓越能保住上一次的崩溃上下文。
        startupLogScope.launch {
            com.meapet.mobile.core.LogExporter.captureStartupLog(applicationContext)
        }

        // 1) 创建依赖容器
        container = AppContainer(this)

        // 2) 形象来源（导入模型要在 GL 起来之前定好）
        com.meapet.mobile.live2d.PetFormApplier.applyInitialForm(this, container.settingsManager.getPetForm())
        // 2b) 摆位也要在 GL 起来之前推好，否则存着的偏移要等用户打开设置页才生效
        com.meapet.mobile.live2d.PetPlacement.applyFromSettings(
            container.settingsManager.getPetOffsetX(),
            container.settingsManager.getPetOffsetY(),
            container.settingsManager.getPetScale()
        )

        // 3) 注册生命周期回调
        registerComponentCallbacks(container.lifecycleManager)

        // 4) 异步预热（加载持久化的记忆数据，不阻塞主线程）
        container.warmUp()

        // 5) 打印启动信息
        Log.i(TAG, "App initialized: config=${container.config}")
    }

    override fun onTerminate() {
        Log.i(TAG, "MeaPetApplication onTerminate")
        super.onTerminate()
    }

    companion object {
        private const val TAG = "MeaPetApp"

        /**
         * 便捷获取容器。
         *
         * 仅在无法通过构造注入的场景使用（如较旧的 Java 组件）。
         */
        fun from(application: Application): AppContainer =
            (application as MeaPetApplication).container
    }
}
