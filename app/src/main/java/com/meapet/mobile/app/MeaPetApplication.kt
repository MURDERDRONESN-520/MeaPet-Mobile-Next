/*
 * Copyright (c) 2026 llz121517
 * Copyright (c) 2026 FlexiAtom
 * Copyright (c) 2026 白喵喵喵喵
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

        // -1) 崩溃捕获（crash-stack-trace-activity，人裁 2026-12-17）：常开、把 Java 堆栈写进
        //     cache/logs 留存链路并当场拉起只读崩溃页。放在容器初始化之前——捕获越早越能兜住
        //     初始化期崩溃；handler 内部把默认 handler 复位为旧的，不循环崩。
        com.meapet.mobile.core.CrashHandler.install(this)

        // 0) 先把当前 logcat 缓冲固化成一份日志（人裁 2026-12-04）：崩溃现场只留在系统缓冲里，
        //    等用户事后点导出可能已被冲掉；每次冷启动抓一份，导出时打包多次启动的日志。
        //    必须在容器初始化之前发起——越早抓越能保住上一次的崩溃上下文。
        startupLogScope.launch {
            com.meapet.mobile.core.LogExporter.captureStartupLog(applicationContext)
        }

        // 1) 创建依赖容器
        container = AppContainer(this)

        // 1.5) 进程级 application context 注入（2027-01-02 修复「选模型重启后原模型渲染不出来」）：
        // Live2dDelegate 的 appContext 原本只在 Activity onStart / 悬浮窗服务 attach 时赋值——
        // splash（fast-launch-splash）在 MainActivity 之前请求模型加载时 appContext 为 null，
        // 导入形象（绝对路径）经 loadFileAsBytes 读到空字节 → JSON 解析炸 → 回落内置，
        // 且本进程内 PetFiles 来源被永久切成内置（重启亦然，故「无论怎么样」）。
        // Application 阶段注入后，splash / 悬浮窗服务 / 保活 boot 等一切无 Activity 的
        // 加载链都有 context 可用。getInstance() 是轻量懒单例（构造仅持对象），无启动开销。
        com.meapet.mobile.live2d.Live2dDelegate.getInstance().attachContext(this)

        // 7z/rar 导入要物化临时文件：java.io.tmpdir 在 Android 上不可靠（可能指向不可写位置），
        // 显式指定应用 cache 目录（本仓临时文件一律放 cacheDir 的惯例，见 BackupService 等）。
        com.meapet.mobile.core.ArchiveStream.tempDir = cacheDir

        // 2) 形象来源 + 摆位：定源前要等 DataStore 快照就绪（pet-form-cold-start-fix）。
        //    原来在这条主线程同步读 getPetForm()/摆位 getter——此时 warmUp 的 IO 预热还没跑完，
        //    读到空快照的默认值：pet_form=""→resolve 定成内置，选了非内置立绘也要手动切一次才恢复；
        //    摆位同理，存着的偏移要等用户打开设置页才生效。
        //    挪进 IO 协程、awaitLoaded 之后再定源（对齐 SettingsManager.awaitLoaded 先例：
        //    启动期判定型读取不能靠同步 getter）。仍保持「导入模型要在 GL 起来之前定好」——
        //    PetFormApplier.initialApplied 信号，GL 首帧排模型解析（kickLoad→loadLoop）前先 gate 它，
        //    定源未就绪时首帧只画壁纸/立绘（A3），不会先闪内置再换。
        container.applicationScope.launch(Dispatchers.IO) {
            val sm = container.settingsManager
            sm.awaitLoaded()
            runCatching {
                com.meapet.mobile.live2d.PetPlacement.applyFromSettings(
                    sm.getPetOffsetX(), sm.getPetOffsetY(), sm.getPetScale()
                )
                // 每形象校准（pet-hitbox-debt）按当前选中的那套装配。放在定源之后读同一个
                // getPetForm()，与切形象/备份恢复走的是同一口径（SettingsViewModel.applyPetCalib）。
                val form = sm.getPetForm()
                com.meapet.mobile.live2d.PetPlacement.setCalib(
                    sm.getPetCalibX(form), sm.getPetCalibY(form)
                )
            }.onFailure { Log.w(TAG, "摆位定源失败（回落当前默认）", it) }
            // 形象定源跑在最后：applyInitialForm 内部 finally 保证 initialApplied 必 complete，
            // 两条 GL 链不会因这条协程出意外而永久等待立绘（那比原来「定成内置」更糟）。
            com.meapet.mobile.live2d.PetFormApplier.applyInitialForm(applicationContext, sm.getPetForm())
        }

        // 3) 注册生命周期回调
        registerComponentCallbacks(container.lifecycleManager)
        // 前后台读数（music-player 后台播放真值表要「App 在不在前台」这一格）：
        // 数所有 Activity，透明气泡入口在前台时也算前台。
        registerActivityLifecycleCallbacks(com.meapet.mobile.core.AppForegroundState)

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
