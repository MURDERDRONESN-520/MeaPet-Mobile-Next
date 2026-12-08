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

import com.live2d.sdk.cubism.framework.CubismDefaultParameterId
import com.live2d.sdk.cubism.framework.CubismFramework
import com.live2d.sdk.cubism.framework.CubismModelSettingJson
import com.live2d.sdk.cubism.framework.ICubismModelSetting
import com.live2d.sdk.cubism.framework.effect.CubismLook
import com.live2d.sdk.cubism.framework.id.CubismId
import com.live2d.sdk.cubism.framework.math.CubismMatrix44
import com.live2d.sdk.cubism.framework.model.CubismUserModel
import com.live2d.sdk.cubism.framework.motion.ACubismMotion
import com.live2d.sdk.cubism.framework.motion.CubismExpressionUpdater
import com.live2d.sdk.cubism.framework.motion.CubismLookUpdater
import com.live2d.sdk.cubism.framework.motion.CubismMotion
import com.live2d.sdk.cubism.framework.motion.CubismPhysicsUpdater
import com.live2d.sdk.cubism.framework.motion.CubismPoseUpdater
import com.live2d.sdk.cubism.framework.rendering.CubismRenderer
import com.live2d.sdk.cubism.framework.rendering.android.CubismRenderTargetAndroid
import com.live2d.sdk.cubism.framework.rendering.android.CubismRendererAndroid

/**
 * Core Live2D model wrapper extending CubismUserModel.
 * Loads .moc3, textures, motions, physics, pose, and expressions.
 */
class Live2dModel(modelDirName: String) : CubismUserModel() {

    val renderingBuffer = CubismRenderTargetAndroid()
    var motionUpdated = false
        private set

    private val idManager = CubismFramework.getIdManager()
    private val idParamAngleX = idManager.getId(CubismDefaultParameterId.ParameterId.ANGLE_X.id)
    private val idParamAngleY = idManager.getId(CubismDefaultParameterId.ParameterId.ANGLE_Y.id)
    private val idParamAngleZ = idManager.getId(CubismDefaultParameterId.ParameterId.ANGLE_Z.id)
    private val idParamBodyAngleX = idManager.getId(CubismDefaultParameterId.ParameterId.BODY_ANGLE_X.id)
    private val idParamEyeBallX = idManager.getId(CubismDefaultParameterId.ParameterId.EYE_BALL_X.id)
    private val idParamEyeBallY = idManager.getId(CubismDefaultParameterId.ParameterId.EYE_BALL_Y.id)

    private var modelHomeDirectory = modelDirName
    private var modelSetting: ICubismModelSetting? = null

    /** 模型目录（解析时定位）；adopt 失败上报要拿它归因是哪套形象。 */
    val homeDir: String get() = modelHomeDirectory

    /** 触摸视角跟随的拖拽值（由 Live2dManager 每帧设置）。 */
    var dragX = 0.0f
    var dragY = 0.0f

    private val motions = mutableMapOf<String, ACubismMotion>()
    private val expressions = mutableMapOf<String, ACubismMotion>()
    private val eyeBlinkIds = mutableListOf<CubismId>()
    private val lipSyncIds = mutableListOf<CubismId>()

    init {
        mocConsistency = Live2dDefine.MOC_CONSISTENCY_VALIDATION_ENABLE
    }

    /** User-time seconds accumulator */
    private var userTimeSeconds = 0.0f

    /** 启动归因桩：loadAssets 起点时间戳（uptime ms），实测完随桩一并删除 */
    private var tLoadAssets = 0L

    /**
     * 同步全量加载（悬浮窗仍走这条）：CPU 解析 + GL 段一气呵成，调用线程须持有 GL 上下文。
     * 主界面走 A4 拆分：[parseAssets]（IO 线程）→ [attachForRender]（GL 线程）。
     */
    fun loadAssets(dir: String, fileName: String) {
        parseAssets(dir, fileName)
        attachForRender()
    }

    /**
     * A4 CPU 段：读 model3.json/moc3/动作/物理并解析。不碰任何 GL，IO 线程可跑
     * （CubismFramework 须已 initialize——由 onSurfaceCreated 在派发解析前完成）。
     */
    fun parseAssets(dir: String, fileName: String) {
        val t0 = android.os.SystemClock.uptimeMillis()
        modelHomeDirectory = dir
        setupModel("$dir$fileName")
        android.util.Log.d("StartupStub", "loadAssets: setupModel ${android.os.SystemClock.uptimeMillis() - t0} ms")
        tLoadAssets = t0
        Live2dTextureManager.tLoadAssetsStart = t0
    }

    /**
     * A4 GL 段：建 renderer + 纹理上传绑定。blend/masking 的 createRenderTarget 与
     * texImage2D 都要 GL 上下文，只能在 GL 线程跑。
     */
    fun attachForRender() {
        val renderer = CubismRendererAndroid.create(
            Live2dDelegate.getInstance().windowWidth,
            Live2dDelegate.getInstance().windowHeight
        )
        setupRenderer(renderer)
        android.util.Log.d("StartupStub", "loadAssets: renderer-create+setupRenderer ${android.os.SystemClock.uptimeMillis() - tLoadAssets} ms")

        setupTextures()
        android.util.Log.d("StartupStub", "loadAssets: total ${android.os.SystemClock.uptimeMillis() - tLoadAssets} ms")
    }

    /** 画布宽高比（w/h）；模型未加载时为 null。悬浮窗窗口与绘制都要按它走，不能写死。 */
    val canvasAspect: Float?
        get() = model?.let { if (it.canvasHeight > 0f) it.canvasWidth / it.canvasHeight else null }

    fun deleteModel() {
        delete()
    }

    fun update() {
        // 模型未加载时跳过本帧（GL 线程防御，上层已有 try-catch）
        val m = model ?: return

        isUpdated(false)

        val deltaTimeSeconds = Live2dPal.getDeltaTime()
        userTimeSeconds += deltaTimeSeconds

        motionUpdated = false
        m.loadParameters()

        // Auto-start idle motion if nothing is playing
        if (motionManager.isFinished()) {
            startMotion(Live2dDefine.MotionGroup.IDLE, 0, Live2dDefine.Priority.IDLE)
        } else {
            motionUpdated = motionManager.updateMotion(m, deltaTimeSeconds)
        }

        m.saveParameters()
        updateScheduler.onLateUpdate(m, deltaTimeSeconds)

        // 在 model.update() 之前应用视角跟随参数，确保本帧生效
        applyDragLook(dragX, dragY)

        m.update()

        isUpdated(true)
    }

    fun startMotion(group: String, number: Int, priority: Int): Int {
        if (priority == Live2dDefine.Priority.FORCE) {
            motionManager.setReservationPriority(priority)
        } else if (!motionManager.reserveMotion(priority)) {
            if (Live2dDefine.DEBUG_LOG_ENABLE) {
                CubismFramework.coreLogFunction("[APP] cannot start motion.")
            }
            return -1
        }

        val modelSetting = modelSetting ?: return -1
        val fileName = modelSetting.getMotionFileName(group, number)
        val name = "${group}_$number"

        var motion = motions[name] as? CubismMotion

        if (motion == null && fileName.isNotEmpty()) {
            val path = modelHomeDirectory + fileName
            val buffer = Live2dPal.loadFileAsBytes(path)
            val tmp = loadMotion(buffer) as? CubismMotion
            if (tmp != null) {
                motion = tmp
                val fadeIn = modelSetting.getMotionFadeInTimeValue(group, number)
                if (fadeIn != -1.0f) motion.fadeInTime = fadeIn
                val fadeOut = modelSetting.getMotionFadeOutTimeValue(group, number)
                if (fadeOut != -1.0f) motion.fadeOutTime = fadeOut
            }
        }

        if (Live2dDefine.DEBUG_LOG_ENABLE) {
            CubismFramework.coreLogFunction("[APP] start motion: ${group}_$number")
        }

        return motionManager.startMotionPriority(motion, priority)
    }

    fun draw(matrix: CubismMatrix44) {
        if (model == null) {
            try {
                Live2dDelegate.getInstance().activity?.finish()
            } catch (_: Exception) { /* not always in an activity */ }
            return
        }

        // Apply model matrix to the projection matrix
        val mm = modelMatrix ?: return
        CubismMatrix44.multiply(
            mm.array,
            matrix.array,
            matrix.array
        )

        castRenderer<CubismRendererAndroid>().apply {
            setMvpMatrix(matrix)
            drawModel()
        }
    }

    /**
     * 设置渲染器级整体不透明度（0.0~1.0），悬浮窗透明度调节使用。
     *
     * 在 GL 线程每帧调用；透明度经 CubismShaderAndroid 的 u_baseColor 乘进
     * 绘制管线，对所有机型的合成路径统一生效（GLSurfaceView 的 View.setAlpha
     * 在部分机型上不进入 GL Surface 合成，详见 FloatingLive2dService）。
     */
    fun setRenderingOpacity(alpha: Float) {
        castRenderer<CubismRendererAndroid>().setOpacity(alpha)
    }

    /**
     * 根据触摸位置直接设置模型角度和视线参数。
     * 绕过 Cubism Look 系统，更可靠地实现视角跟随。
     *
     * @param dx 归一化触摸 X [-1..1]
     * @param dy 归一化触摸 Y [-1..1]
     */
    fun applyDragLook(dx: Float, dy: Float) {
        val m = model ?: return
        m.setParameterValue(idParamAngleX, dx * 30.0f)
        m.setParameterValue(idParamAngleY, dy * 15.0f)
        m.setParameterValue(idParamEyeBallX, dx)
        m.setParameterValue(idParamEyeBallY, -dy)
    }

    /**
     * (Re-)bind textures using a custom texture manager.
     * Used by the overlay service which has its own GL context and texture manager.
     */
    fun bindTextures(tm: Live2dTextureManager) {
        val ms = modelSetting ?: return
        for (i in 0 until ms.textureCount) {
            val texName = ms.getTextureFileName(i)
            if (texName.isEmpty()) continue
            val texPath = modelHomeDirectory + texName
            val texInfo = tm.createTextureFromPngFile(texPath) ?: continue
            castRenderer<CubismRendererAndroid>().bindTexture(i, texInfo.id)
            castRenderer<CubismRendererAndroid>().isPremultipliedAlpha(Live2dDefine.PREMULTIPLIED_ALPHA_ENABLE)
        }
    }

    // ---- private helpers ----

    @Suppress("UNCHECKED_CAST")
    private fun <T : CubismRenderer> castRenderer(): T = getRenderer() as T

    private fun setupModel(model3JsonPath: String): Boolean {
        var tSection = android.os.SystemClock.uptimeMillis()
        val model3Json = Live2dPal.loadFileAsBytes(model3JsonPath)
        modelSetting = CubismModelSettingJson(model3Json)

        if (modelSetting?.json == null) {
            if (Live2dDefine.DEBUG_LOG_ENABLE) {
                CubismFramework.coreLogFunction("[ERROR] model3.json is not found")
            }
            try {
                Live2dDelegate.getInstance().activity?.finish()
            } catch (_: Exception) { /* overlay mode — no activity to finish */ }
            return false
        }

        // 上面已确认 modelSetting.json 非空；取非空引用避免反复 !!
        val ms = modelSetting ?: return false

        // Load .moc3
        val mocPath = modelHomeDirectory + ms.modelFileName
        if (mocPath.isNotEmpty()) {
            val tRead = android.os.SystemClock.uptimeMillis()
            val buffer = Live2dPal.loadFileAsBytes(mocPath)
            val tMoc = android.os.SystemClock.uptimeMillis()
            loadModel(buffer, mocConsistency)
            android.util.Log.d("StartupStub", "setupModel: moc3 bytes=${buffer.size} read=${tMoc - tRead} load=${android.os.SystemClock.uptimeMillis() - tMoc} ms")
            tSection = android.os.SystemClock.uptimeMillis()
        }

        // Expressions
        val expCount = ms.expressionCount
        if (expCount > 0) {
            for (i in 0 until expCount) {
                val name = ms.getExpressionName(i)
                val path = modelHomeDirectory + ms.getExpressionFileName(i)
                val buffer = Live2dPal.loadFileAsBytes(path)
                loadExpression(buffer)?.let { expressions[name] = it }
            }
            updateScheduler.addUpdatableList(CubismExpressionUpdater(expressionManager))
        }

        // Pose
        val posePath = ms.poseFileName
        if (posePath.isNotEmpty()) {
            val buffer = Live2dPal.loadFileAsBytes(modelHomeDirectory + posePath)
            loadPose(buffer)
        }
        if (pose != null) {
            updateScheduler.addUpdatableList(CubismPoseUpdater(pose))
        }

        // Physics
        val physicsPath = ms.physicsFileName
        if (physicsPath.isNotEmpty()) {
            val buffer = Live2dPal.loadFileAsBytes(modelHomeDirectory + physicsPath)
            loadPhysics(buffer)
        }
        if (physics != null) {
            updateScheduler.addUpdatableList(CubismPhysicsUpdater(physics))
        }

        // UserData
        val userDataPath = ms.userDataFile
        if (userDataPath.isNotEmpty()) {
            val buffer = Live2dPal.loadFileAsBytes(modelHomeDirectory + userDataPath)
            loadUserData(buffer)
        }

        // Look (eye tracking by drag)
        val look = CubismLook.create()
        look.setParameters(
            listOf(
                CubismLook.LookParameterData(idParamAngleX, 30.0f),
                CubismLook.LookParameterData(idParamAngleY, 0.0f, 30.0f),
                CubismLook.LookParameterData(idParamAngleZ, 0.0f, 0.0f, -30.0f),
                CubismLook.LookParameterData(idParamBodyAngleX, 10.0f),
                CubismLook.LookParameterData(idParamEyeBallX, 1.0f),
                CubismLook.LookParameterData(idParamEyeBallY, 0.0f, 1.0f)
            )
        )
        updateScheduler.addUpdatableList(CubismLookUpdater(look, dragManager))

        updateScheduler.sortUpdatableList()

        // Layout
        val layout = mutableMapOf<String, Float>()
        ms.getLayoutMap(layout)
        val mm = modelMatrix ?: return false
        mm.setupFromLayout(layout)

        model?.saveParameters()

        android.util.Log.d("StartupStub", "setupModel: non-moc ${android.os.SystemClock.uptimeMillis() - tSection} ms")
        tSection = android.os.SystemClock.uptimeMillis()

        // Preload motions
        for (i in 0 until ms.motionGroupCount) {
            val group = ms.getMotionGroupName(i)
            preLoadMotionGroup(group)
        }

        // 兜底：json 没给 Idle（VTS 导出常把动作挂在目录里、json 不引用）就扫目录找
        registerIdleFallback()
        android.util.Log.d("StartupStub", "setupModel: motions(idleFallback=${motions.size}) ${android.os.SystemClock.uptimeMillis() - tSection} ms")

        motionManager.stopAllMotions()
        return true
    }

    /**
     * Idle 兜底（用户 2026-10-30 裁：要扫目录）。
     *
     * 三条路，按顺序：
     * 1. json 里已有 `Idle` 组 → 什么都不做（内置模型走这条，行为不变）；
     * 2. 扫模型目录里**未被 json 引用**的 `*.motion3.json`，优先名字带 idle/待机/待機 的，
     *    登记成 `Idle_0..`（VTS 导出的"待机动画/"就靠这条复活）；
     * 3. 还是没有、但 json 有别的动作组 → 借第一组的动作当 Idle，保证"任何带动作的模型都会动"。
     */
    private fun registerIdleFallback() {
        if (motions.keys.any { it.startsWith("${Live2dDefine.MotionGroup.IDLE}_") }) return
        val ms = modelSetting ?: return

        // json 已引用的动作文件（全路径），扫描时排除
        val referenced = mutableSetOf<String>()
        for (g in 0 until ms.motionGroupCount) {
            val group = ms.getMotionGroupName(g)
            for (i in 0 until ms.getMotionCount(group)) {
                val rel = ms.getMotionFileName(group, i)
                if (rel.isNotEmpty()) referenced += modelHomeDirectory + rel
            }
        }

        val candidates = Live2dPal.listFiles(modelHomeDirectory)
            .filter { it.endsWith(".motion3.json", ignoreCase = true) && it !in referenced }
        val idleish = candidates.filter { path ->
            val lower = path.lowercase()
            lower.contains("idle") || path.contains("待机") || path.contains("待機")
        }
        val picked = (idleish.ifEmpty { candidates }).take(4)

        var registered = 0
        for ((i, path) in picked.withIndex()) {
            val tmp = loadMotion(Live2dPal.loadFileAsBytes(path)) as? CubismMotion ?: continue
            tmp.setEffectIds(eyeBlinkIds, lipSyncIds)
            motions["${Live2dDefine.MotionGroup.IDLE}_$i"] = tmp
            registered++
            CubismFramework.coreLogFunction("[APP] Idle 兜底：扫描到动作 $path")
        }
        if (registered > 0) {
            CubismFramework.coreLogFunction("[APP] Idle 兜底：登记 $registered 个扫描动作")
            return
        }

        // 最后一条：借 json 里的第一组
        if (ms.motionGroupCount > 0) {
            val first = ms.getMotionGroupName(0)
            (motions["${first}_0"] as? CubismMotion)?.let {
                motions["${Live2dDefine.MotionGroup.IDLE}_0"] = it
                CubismFramework.coreLogFunction("[APP] Idle 兜底：借第一组动作 $first")
            }
        }
    }

    private fun preLoadMotionGroup(group: String) {
        val ms = modelSetting ?: return
        val count = ms.getMotionCount(group)
        for (i in 0 until count) {
            val name = "${group}_$i"
            val path = ms.getMotionFileName(group, i)
            if (path.isEmpty()) continue

            val fullPath = modelHomeDirectory + path
            val buffer = Live2dPal.loadFileAsBytes(fullPath)
            val tmp = loadMotion(buffer) as? CubismMotion ?: continue

            val fadeIn = ms.getMotionFadeInTimeValue(group, i)
            if (fadeIn != -1.0f) tmp.fadeInTime = fadeIn
            val fadeOut = ms.getMotionFadeOutTimeValue(group, i)
            if (fadeOut != -1.0f) tmp.fadeOutTime = fadeOut
            tmp.setEffectIds(eyeBlinkIds, lipSyncIds)

            motions[name] = tmp
        }
    }

    private fun setupTextures() {
        val modelSetting = modelSetting ?: return
        for (i in 0 until modelSetting.textureCount) {
            val texName = modelSetting.getTextureFileName(i)
            if (texName.isEmpty()) continue

            val texPath = modelHomeDirectory + texName
            val texInfo = Live2dDelegate.getInstance()
                .textureManager
                .createTextureFromPngFile(texPath) ?: continue

            castRenderer<CubismRendererAndroid>().bindTexture(i, texInfo.id)
            castRenderer<CubismRendererAndroid>().isPremultipliedAlpha(Live2dDefine.PREMULTIPLIED_ALPHA_ENABLE)
        }
    }
}
